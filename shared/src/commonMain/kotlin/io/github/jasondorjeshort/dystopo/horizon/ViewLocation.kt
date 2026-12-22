package io.github.jasondorjeshort.dystopo.horizon

import io.github.jasondorjeshort.dystopo.gpx.TrackStats

/**
 * T510: how a fixed place became the sky views' ([ViewLocationSource.At]); [key] as `GET /horizon` `marker.via` reports it: the
 * long-press card's "Sky from here" (or the switch with the card open), a search result's marker through the switch, a
 * picked peak's "View from here", the switch reopening at the kept place, a debug route.
 */
enum class ViewVia(val key: String) { LONG_PRESS("longPress"), SEARCH("search"), PEAK("peak"), KEPT("kept"), DEBUG("debug") }

/**
 * T510: where the sky views (Horizon, Panorama, List) look from, and so where the map's current-view mark stands: a closed
 * type, so each later source is a further case, not a new holder (the app's one holder is `app/horizon/ViewLocationHolder.kt`).
 *
 * - [Here], the default: the views and the mark follow the phone's fix as it moves (the owner, 2026-12-13: "When we are on
 *   'here' it's going to follow us when we move, right?").
 * - [At]: a fixed place, chosen [via] one of the ways in.
 *
 * Later cases (not built): a point moving along a route or a recorded flight under a cursor (`Along(track, cursor)`: the
 * mark at the cursor, a height from the track), a live flight (`Aboard(hex)`: the aircraft's position, height and course,
 * the first source with a facing of its own), a typed position (an [At] with a `typed` via).
 */
sealed interface ViewLocationSource {
    /** `here` or `at`, as `GET /horizon` `marker.source` reports it. */
    val key: String

    data object Here : ViewLocationSource {
        override val key = "here"
    }

    data class At(val point: HorizonPoint, val via: ViewVia) : ViewLocationSource {
        override val key = "at"
    }
}

/** T510: where the current-view mark stands ([ViewLocationRule.mark]): at [lat], [lon]; [atFix] when the source is [ViewLocationSource.Here]. */
data class ViewLocationMark(val lat: Double, val lon: Double, val atFix: Boolean, val source: String, val via: String?)

/** T510: what happens to the views' place ([ViewLocationRule.after]). */
enum class ViewEvent {
    /** The switch's "Map": the place is kept (the owner, 2026-12-13). */
    SWITCH_TO_MAP,

    /** System Back in a sky view: to the map, the place kept (the owner, 2026-12-13). */
    SYSTEM_BACK,

    /** "Back to here", in a view or on the mark's card: the place let go. */
    BACK_TO_HERE,

    /** An opening at the fix: the Settings row, the weak-signal line, the help's `show`, debug `open=1`. */
    OPEN_AT_FIX,

    /** Debug `open=0`: closes and lets go, so a tour step starts clean. */
    DEBUG_CLOSE,
}

/**
 * T510: the current view's place and its lifetime, pure (`ViewLocationTest`). A kept place is never let go by itself (no timer,
 * no distance): only by "Back to here", an opening at the fix, or the process ending (it is held in memory only).
 */
object ViewLocationRule {
    /**
     * The source a place [point] chosen [via] one of the ways in is stored as, with the fix at [fixLat], [fixLon] (null without
     * one): within [HorizonPlace.HERE_M] of the fix and with no height of its own (no tagged height, no altitude) it is the fix
     * itself, [ViewLocationSource.Here], so a point picked where you stand follows you instead of staying behind; else [ViewLocationSource.At].
     */
    fun chosen(point: HorizonPoint, via: ViewVia, fixLat: Double?, fixLon: Double?): ViewLocationSource {
        val ownHeight = point.tagM != null || point.altM != null
        if (!ownHeight && fixLat != null && fixLon != null && TrackStats.distanceM(fixLat, fixLon, point.lat, point.lon) <= HorizonPlace.HERE_M) return ViewLocationSource.Here
        return ViewLocationSource.At(point, via)
    }

    /** The point a source stands on (null: the fix), as `HorizonUi.point` reads it. */
    fun point(source: ViewLocationSource): HorizonPoint? = (source as? ViewLocationSource.At)?.point

    /** Where the mark stands for [source] with the fix at [fixLat], [fixLon]: [ViewLocationSource.Here] on the fix (none without one), [ViewLocationSource.At] at its point. */
    fun mark(source: ViewLocationSource, fixLat: Double?, fixLon: Double?): ViewLocationMark? = when (source) {
        ViewLocationSource.Here -> if (fixLat != null && fixLon != null) ViewLocationMark(fixLat, fixLon, true, source.key, null) else null
        is ViewLocationSource.At -> ViewLocationMark(source.point.lat, source.point.lon, false, source.key, source.via.key)
    }

    /** The source after [event]: kept on the way back to the map, let go by "Back to here" and by an opening at the fix. */
    fun after(source: ViewLocationSource, event: ViewEvent): ViewLocationSource = when (event) {
        ViewEvent.SWITCH_TO_MAP, ViewEvent.SYSTEM_BACK -> source
        ViewEvent.BACK_TO_HERE, ViewEvent.OPEN_AT_FIX, ViewEvent.DEBUG_CLOSE -> ViewLocationSource.Here
    }
}

/**
 * T531 (ADR 0085 stage 1, rule 4): the height the view location stands at. [key] as `GET /viewlocation` `height.mode`
 * reports it and `POST /viewlocation?height=` takes it ([parse]: `ground`, `agl:<m>`, `msl:<m>`).
 *
 * - [Ground]: on the ground at eye height; at a chosen named peak under the summit rule.
 * - [AboveGround]: [m] metres above the ground (needs the ground: with none known it waits, [ViewFix.waits]).
 * - [AboveSea]: [m] metres above sea level (EGM2008); under the ground it is clamped to eye height ([ViewFix.clamped]).
 * - [FromSource]: the source's own altitude: at `Here` the fix's (while Flying or looking down), at `At` a debug `altM`.
 *
 * No control users see in stage 1 (ADR 0085): the defaults ([ViewLocationResolver.defaultHeight]) and the debug route set it.
 */
sealed interface Height {
    val key: String

    data object Ground : Height {
        override val key = "ground"
    }

    data class AboveGround(val m: Double) : Height {
        override val key = "agl"
    }

    data class AboveSea(val m: Double) : Height {
        override val key = "msl"
    }

    data object FromSource : Height {
        override val key = "source"
    }

    companion object {
        /** `ground`, `agl:<m>` or `msl:<m>` (metres; a finite number), else null. */
        fun parse(s: String?): Height? {
            val t = s?.trim()?.lowercase() ?: return null
            if (t == "ground") return Ground
            val m = t.substringAfter(':', "").toDoubleOrNull()?.takeIf { it.isFinite() } ?: return null
            return when (t.substringBefore(':')) {
                "agl" -> if (m >= 0) AboveGround(m) else null
                "msl" -> AboveSea(m)
                else -> null
            }
        }
    }
}

/** T531: the phone's fix as the resolver reads it: its place, its altitude above sea level (null: none), its geoid undulation. */
data class FixIn(val lat: Double, val lon: Double, val altM: Double? = null, val undulationM: Double? = null)

/**
 * T531 (ADR 0085 stage 1): the resolved view location, what every sky view and its layers stand at.
 *
 * [lat], [lon] the place; [source] and [via] its source's keys, [atFix] when it is the phone's fix (`Here`); [name] a
 * chosen feature's name; [height] the height in force (set, or the default for the source). [altM] the altitude the
 * views sweep from (metres above sea level, EGM2008), null to stand on the ground at eye height. [groundM] the ground at
 * the place (null where no terrain is held). [inEffectM] the eye's height above sea level in effect (null while the ground
 * is unknown on the ground, or an [Height.AboveGround] waits for it). [eyeM] the eye for the sky layers ([inEffectM], else
 * sea level plus eye height: rule 1 of the amendment, "the line saying the height is unknown"). [aloft] 300 m or more
 * above the ground ([LookDown.aloft]). [clamped] an [Height.AboveSea] or (T532) a [Height.FromSource]
 * altitude under the ground stood at eye height; [waits] an
 * [Height.AboveGround] with no ground known. [summit] the summit rule the views sweep under (a chosen point on the ground).
 * [asOfMs] a moving source's own position time; null for `Here` and `At` (rule 2).
 */
data class ViewFix(
    val lat: Double, val lon: Double, val source: String, val via: String?, val atFix: Boolean, val name: String?,
    val height: Height, val altM: Double?, val groundM: Double?, val inEffectM: Double?, val eyeM: Double,
    val aloft: Boolean, val clamped: Boolean, val waits: Boolean,
    val summit: io.github.jasondorjeshort.dystopo.dem.SummitRule?, val asOfMs: Long? = null,
) {
    /** Whether the height in effect is unknown (no ground held and no altitude): the place line says so. */
    val heightUnknown: Boolean get() = inEffectM == null
}

/**
 * T531 (ADR 0085 stage 1, rules 4 and 5): the pure resolver from a [ViewLocationSource] and a [Height] to a [ViewFix]. Its
 * inputs are the source and height, the fix ([FixIn]: position, altitude, undulation), the activity and the look-down
 * override as `HorizonUi.altitudeFor` read them ([down], [flying]), and the ground at the place ([groundM], nullable).
 * No clock, no app state: a later source case (ADR 0085's `Following`) adds a branch, not a parameter.
 */
object ViewLocationResolver {
    private val EYE = io.github.jasondorjeshort.dystopo.dem.Horizon.EYE_HEIGHT_M

    /**
     * The height a source stands at with none set (rule 4): `Here` the fix's altitude while Flying or looking down
     * ([Height.FromSource]), else the ground at eye height (as before T531); `At` a debug altitude when the point carries one
     * ([HorizonPoint.altM], as [Height.AboveSea]), else [Height.Ground] (the summit rule on a named peak).
     */
    fun defaultHeight(source: ViewLocationSource, down: Boolean, flying: Boolean): Height = when (source) {
        ViewLocationSource.Here -> if (down || flying) Height.FromSource else Height.Ground
        is ViewLocationSource.At -> source.point.altM?.let { Height.AboveSea(it) } ?: Height.Ground
    }

    /**
     * The view location for [source] at [height] (null: [defaultHeight]) with the fix [fix] and the ground [groundM] at the
     * place; null at `Here` without a fix.
     */
    fun resolve(source: ViewLocationSource, height: Height?, fix: FixIn?, down: Boolean, flying: Boolean, groundM: Double?): ViewFix? {
        val (lat, lon) = when (source) {
            ViewLocationSource.Here -> (fix ?: return null).let { it.lat to it.lon }
            is ViewLocationSource.At -> source.point.lat to source.point.lon
        }
        val at = source as? ViewLocationSource.At
        val h = height ?: defaultHeight(source, down, flying)
        val ground = groundM?.takeIf { it.isFinite() }
        var clamped = false
        var waits = false
        // The altitude the views sweep from (null: on the ground at eye height).
        val altM: Double? = when (h) {
            Height.Ground -> null
            // T532: an altitude under the ground plus eye height (a GPS error, the geoid) stands at eye height, as the sweeps
            // do (LookDown.heightAboveGround), so the flights' eye and the terrain's agree.
            Height.FromSource -> (if (at != null) at.point.altM else fix?.altM).let { a ->
                if (a != null && ground != null && a < ground + EYE) { clamped = true; null } else a
            }
            is Height.AboveGround -> if (ground == null) { waits = true; null } else ground + maxOf(h.m, EYE).also { clamped = h.m < EYE }
            is Height.AboveSea -> if (ground != null && h.m < ground + EYE) { clamped = true; null } else h.m
        }
        val inEffect = altM ?: if (waits) null else ground?.plus(EYE)
        val aloft = altM != null && (if (ground != null) LookDown.aloft(altM - ground) else true)
        val summit = if (at != null && altM == null && !waits) HorizonPlace.summitRule(at.point) else null
        return ViewFix(
            lat, lon, source.key, at?.via?.key, at == null, at?.point?.name, h, altM, ground, inEffect, inEffect ?: EYE,
            aloft, clamped, waits, summit,
        )
    }

    /** The layers off at [fix] with their reasons ([HorizonPlace.layersOff]), [down] the view looking down. */
    fun layersOff(fix: ViewFix?, down: Boolean): Map<HorizonLayer, String> = HorizonPlace.layersOff(fix?.atFix == false, down)
}
