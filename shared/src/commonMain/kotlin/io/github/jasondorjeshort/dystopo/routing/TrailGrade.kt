package io.github.jasondorjeshort.dystopo.routing

import io.github.jasondorjeshort.dystopo.render.ContourUnits
import io.github.jasondorjeshort.dystopo.render.UnitFormat

/**
 * T502 (idea 2026-12-11): one stretch of a route on one trail grade and the same two flags, in route order: OSM `sac_scale`
 * as [WayAttrs.sac] ([sac] 0 none, 1 hiking .. 6 difficult alpine hiking), [poorlyVisible] (`trail_visibility` bad or
 * worse, [WayAttrs.POOR_VISIBILITY]) and [informal] (`informal=yes`, [WayAttrs.INFORMAL]); points [first] to [last] of
 * [PlannedRoute.route] inclusive, starting [fromM] along the route, [distanceM] long (both by the graph's edge lengths, as
 * [PlannedRoute.metersByClass] measures).
 */
data class GradeStretch(
    val sac: Int,
    val poorlyVisible: Boolean,
    val informal: Boolean,
    val first: Int,
    val last: Int,
    val fromM: Double,
    val distanceM: Double,
) {
    fun json(): Map<String, Any?> = linkedMapOf(
        "grade" to TrailGrades.gradeKey(sac), "sac" to sac, "poorlyVisible" to poorlyVisible, "informal" to informal,
        "first" to first, "last" to last, "fromM" to PlannedRoute.r1(fromM), "distanceM" to PlannedRoute.r1(distanceM),
    )
}

/**
 * T502: what a route's trails are graded and flagged, from the router's step loop ([Builder], in [Router.plan]): metres at
 * each `sac_scale` grade ([metersBySac], keys 1 to 6), metres poorly visible and informal, and the [stretches] carrying a
 * grade or a flag, in route order. Empty ([NONE]) on drive and crow-flies routes, on a server's or a restored route, and
 * on a route whose trails carry neither. On a bike the figures are kept (the JSON's, `devtool route`), but the words
 * ([TrailGradeText]) name no grade: `sac_scale` is a walker's scale, not `mtb:scale`.
 */
data class TrailGrades(
    val metersBySac: Map<Int, Double>,
    val poorlyVisibleM: Double,
    val informalM: Double,
    val stretches: List<GradeStretch>,
) {
    /** The highest grade along the route (0: none graded). */
    val maxSac: Int get() = metersBySac.filterValues { it > 0 }.keys.maxOrNull() ?: 0

    val isEmpty: Boolean get() = stretches.isEmpty()

    /** `PlannedRoute.json()` `grades`: the highest grade, metres by grade (highest first), the two flags' metres, the stretches. */
    fun json(): Map<String, Any?> = linkedMapOf(
        "maxGrade" to if (maxSac > 0) gradeKey(maxSac) else null,
        "metersByGrade" to metersBySac.entries.sortedByDescending { it.key }.associate { gradeKey(it.key) to PlannedRoute.r1(it.value) },
        "poorlyVisibleM" to PlannedRoute.r1(poorlyVisibleM), "informalM" to PlannedRoute.r1(informalM),
        "stretches" to stretches.map { it.json() },
    )

    /**
     * Gathers a route's steps in travel order ([add] each), merging consecutive steps of one grade and the same flags into
     * one stretch.
     */
    class Builder {
        private val bySac = LinkedHashMap<Int, Double>()
        private var poorM = 0.0
        private var informalM = 0.0
        private var alongM = 0.0
        private val out = ArrayList<GradeStretch>()
        private var prevKey = -1

        /** One step: its grade ([WayAttrs.sac]) and flags ([WayAttrs.flags]), [metres] long, over points [first] to [last]. */
        fun add(sac: Int, flags: Int, metres: Double, first: Int, last: Int) {
            val poor = flags and WayAttrs.POOR_VISIBILITY != 0
            val informal = flags and WayAttrs.INFORMAL != 0
            val s = sac.coerceIn(0, 6)
            if (s > 0) bySac[s] = (bySac[s] ?: 0.0) + metres
            if (poor) poorM += metres
            if (informal) informalM += metres
            val key = s * 4 + (if (poor) 2 else 0) + (if (informal) 1 else 0)
            if (key != 0) {
                val l = out.lastOrNull()
                if (key == prevKey && l != null) out[out.size - 1] = l.copy(last = last, distanceM = l.distanceM + metres)
                else out += GradeStretch(s, poor, informal, first, last, alongM, metres)
            }
            prevKey = key
            alongM += metres
        }

        fun build(): TrailGrades = if (out.isEmpty()) NONE else TrailGrades(bySac.entries.sortedBy { it.key }.associate { it.key to it.value }, poorM, informalM, out.toList())
    }

    companion object {
        val NONE = TrailGrades(emptyMap(), 0.0, 0.0, emptyList())

        /** "T1" .. "T6" ([sac] 1 to 6); null for no grade. */
        fun gradeKey(sac: Int): String? = if (sac in 1..6) "T$sac" else null
    }
}

/**
 * T502: the route card's grade line and its sheet, in words (the survey of 2026-12-13; ADR 0031, the owner adjusts them):
 * OSM's names with the T number, the card line from [CARD_FROM] on foot (where [CostModel.sacWeight] starts pricing a hike),
 * "poorly visible" and "informal" metres on foot and on a bike, no grade on a bike (a different scale), nothing on a drive
 * or a line.
 */
object TrailGradeText {
    /** The lowest grade the card line names on foot (T3, demanding mountain hiking). */
    const val CARD_FROM = 3

    /** Under the sheet. */
    const val HELP = "This shows the trail's mapped technical grade, not a rating of safety or conditions. Check the route yourself before you go."

    /** Beside the poorly visible metres in the sheet. */
    const val POORLY_VISIBLE_HELP = "Path hard to see in places"

    /** Beside the informal metres in the sheet. */
    const val INFORMAL_HELP = "Not an official, maintained trail."

    /** The sheet's title. */
    const val TITLE = "Trail grade"

    /** Less than this rounds to nothing on the card ("0 m"): a snapped end's sliver. */
    private const val MIN_M = 1.0

    /** OSM's `sac_scale` names in words, 1 to 6. */
    private val NAMES = listOf("hiking", "mountain hiking", "demanding mountain hiking", "alpine hiking", "demanding alpine hiking", "difficult alpine hiking")

    /** "alpine hiking (T4)" for [sac] 1 to 6. */
    fun words(sac: Int): String = "${NAMES[sac.coerceIn(1, 6) - 1]} (T${sac.coerceIn(1, 6)})"

    /** Whether [mode] names grades: on foot only (hike; a line follows no trail, a drive no trail grade). */
    fun namesGrades(mode: TravelMode): Boolean = mode == TravelMode.HIKE

    /** Whether [mode] shows anything at all: on foot and on a bike. */
    fun applies(mode: TravelMode): Boolean = mode == TravelMode.HIKE || mode == TravelMode.BIKE

    /**
     * The card's line: "1.4 km of alpine hiking (T4), 300 m poorly visible, 120 m informal": on foot each grade from
     * [CARD_FROM] up with its metres, highest first ("110 m of alpine hiking (T4), 1.99 km of demanding mountain hiking
     * (T3)": the highest alone would hide the long stretch under it), then the two flags' metres; null when there is none
     * of these (every grade under T3 on foot, any grade on a bike, a drive, a line).
     */
    fun cardLine(g: TrailGrades, mode: TravelMode, units: ContourUnits): String? {
        if (!applies(mode)) return null
        val parts = ArrayList<String>()
        if (namesGrades(mode)) for ((sac, m) in g.metersBySac.entries.sortedByDescending { it.key }) {
            if (sac >= CARD_FROM && m >= MIN_M) parts += "${UnitFormat.distance(m, units)} of ${words(sac)}"
        }
        if (g.poorlyVisibleM >= MIN_M) parts += "${UnitFormat.distance(g.poorlyVisibleM, units)} poorly visible"
        if (g.informalM >= MIN_M) parts += "${UnitFormat.distance(g.informalM, units)} informal"
        return parts.takeIf { it.isNotEmpty() }?.joinToString(", ")
    }

    /**
     * The sheet's totals, one line each: "Alpine hiking (T4): 1.4 km" for each grade on foot, highest first (T1 and T2
     * too: only here), "Poorly visible: 300 m. Path hard to see in places", "Informal: 120 m. Not an official, maintained
     * trail."
     */
    fun totals(g: TrailGrades, mode: TravelMode, units: ContourUnits): List<String> {
        if (!applies(mode)) return emptyList()
        val out = ArrayList<String>()
        if (namesGrades(mode)) for ((sac, m) in g.metersBySac.entries.sortedByDescending { it.key }) {
            if (m >= MIN_M) out += "${capital(words(sac))}: ${UnitFormat.distance(m, units)}"
        }
        if (g.poorlyVisibleM >= MIN_M) out += "Poorly visible: ${UnitFormat.distance(g.poorlyVisibleM, units)}. $POORLY_VISIBLE_HELP"
        if (g.informalM >= MIN_M) out += "Informal: ${UnitFormat.distance(g.informalM, units)}. $INFORMAL_HELP"
        return out
    }

    /**
     * The stretches the sheet lists in route order ([row] each): on foot every graded or flagged one; on a bike only the
     * flagged ones, their grade dropped (so two flagged stretches that met where the grade changed are one).
     */
    fun shownStretches(g: TrailGrades, mode: TravelMode): List<GradeStretch> = when {
        !applies(mode) -> emptyList()
        namesGrades(mode) -> g.stretches.filter { it.distanceM >= MIN_M }
        else -> g.stretches.filter { it.poorlyVisible || it.informal }.map { it.copy(sac = 0) }
            .fold(ArrayList<GradeStretch>()) { acc, s ->
                val l = acc.lastOrNull()
                if (l != null && l.last == s.first && l.poorlyVisible == s.poorlyVisible && l.informal == s.informal) acc[acc.size - 1] = l.copy(last = s.last, distanceM = l.distanceM + s.distanceM)
                else acc += s
                acc
            }.filter { it.distanceM >= MIN_M }
    }

    /**
     * One stretch: "At 1.42 km: 350 m of alpine hiking (T4), poorly visible" (on a bike, or ungraded: "At 1.42 km: 350 m
     * poorly visible, informal").
     */
    fun row(s: GradeStretch, mode: TravelMode, units: ContourUnits): String {
        val flags = listOfNotNull("poorly visible".takeIf { s.poorlyVisible }, "informal".takeIf { s.informal })
        val head = "At ${UnitFormat.distance(s.fromM, units)}: ${UnitFormat.distance(s.distanceM, units)}"
        return if (namesGrades(mode) && s.sac > 0) "$head of ${words(s.sac)}" + flags.joinToString("") { ", $it" }
        else "$head " + flags.joinToString(", ")
    }

    /** `GET /route` `card.grade` and `devtool route` `gradeText`: the card line, the sheet's totals and rows, its help. */
    fun json(g: TrailGrades, mode: TravelMode, units: ContourUnits): Map<String, Any?> = linkedMapOf(
        "line" to cardLine(g, mode, units),
        "totals" to totals(g, mode, units),
        "rows" to shownStretches(g, mode).map { row(it, mode, units) },
        "help" to HELP,
    )

    private fun capital(s: String) = s.replaceFirstChar { it.uppercaseChar() }
}
