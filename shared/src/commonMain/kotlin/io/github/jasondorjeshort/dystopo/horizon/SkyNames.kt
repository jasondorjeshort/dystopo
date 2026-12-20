package io.github.jasondorjeshort.dystopo.horizon

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToLong

/**
 * T514: how many peak names the sky views show (the idea of 2026-12-02; T515 puts it on a setting, until then [DEFAULT]).
 * Each level is a score floor and a set of name places: Fewer is Normal's names above [SkyNames.FEWER_FLOOR], More adds
 * names on stacked places with leader lines to Normal's, so Fewer is within Normal and Normal within More in every frame.
 */
enum class NameLevel(val key: String) {
    FEWER("fewer"),
    NORMAL("normal"),
    MORE("more");

    companion object {
        val DEFAULT = NORMAL
        fun of(key: String?): NameLevel? = entries.firstOrNull { it.key == key }
    }
}

/**
 * T514: the sky views' peak names by a stable rule (finding `docs/findings/2026-12-07-sky-view-names-churn-on-pan-and-a-stable-rule.md`,
 * after Been, Daiches and Yap's active ranges): which peaks are named, where each name stands against its mark, and from
 * which zoom on, worked out once for a place over the whole circle; a frame only filters ([Layout.onLens], [Layout.onRim]).
 * No collision test per frame and no placing again after a gesture, so what is named and where does not change as the view
 * pans, and zooming in adds names and takes none away.
 *
 * **Score** ([terms]): `S = 3.0 Rn + 1.5 Pn + 1.5 Hn + 2.0 Dn`, absolute (nothing normalised over the candidates): the slant
 * distance `d / cos(angle)`, the apparent relief `atan(prom / slant)` with `Rn = ln(1 + relief / 0.25°) / ln 17`, `Pn`
 * [HorizonLabels]' prominence term, `Hn = (clearance + 0.5°) / 2°` (continuous across the out-of-sight edge), `Dn = 1 /
 * (1 + slant / 3 km)`, each clamped to 0..1. Sticky ([rank]): a name keeps its last score while the new one is within
 * [STICKY_SCORE]; ties by [key] (name and node), never by distance.
 *
 * **Layout** ([layout]): the dominant name first, then the closest (exempt from the mark gap), then by score, at most
 * [MAX_CANDIDATES]. Each takes, of its places (beside and above its mark, fixed in dp, the screen's up), the one with the
 * least zoom `s` from which its name and leader overlap no earlier name, mark or leader ([MARGIN_DP] between names) and no
 * earlier mark is within [GAP_DP]; the last layout's place is kept while within [KEEP_PLACE] of the best. Through the
 * Panorama's lens ([Space.Lens]) the layout space is the local angles `(Δbearing cos(mean el), Δel)` and the screen `k`
 * times it (`k` the lens's px per degree at the centre), so each pair is an interval in `k`; a name is shown when `k >= s`
 * and any of it meets the view (T529: its mark may be past the edge, so a name slides off). The round plot ([Space.Rim]) has one scale: a name is laid out or not; in its Phone
 * orientation the plot turns under upright names, so a pair is tested at every turn within [TURN_ARC_DEG] of the layout's
 * and the view lays out again (the last layout kept) only when the plot has turned past that.
 */
object SkyNames {
    // ---- The score (the finding's prototype) ----
    const val W_RELIEF = 3.0
    const val W_PROMINENCE = 1.5
    const val W_CLEARANCE = 1.5
    const val W_DISTANCE = 2.0
    const val RELIEF_STEP_DEG = 0.25
    const val RELIEF_FULL = 16.0
    const val CLEARANCE_FROM_DEG = -0.5
    const val CLEARANCE_SPAN_DEG = 2.0
    const val SLANT_SCALE_M = 3000.0

    /** A name keeps its last score while the new one is within this. */
    const val STICKY_SCORE = 0.4

    /** The dominant name is kept unless another peak is higher by more than this (metres; [PeakRim.labels]). */
    const val DOMINANT_KEEP_M = 20.0

    /** The closest name is kept unless another is nearer by this share and [CLOSEST_KEEP_M]. */
    const val CLOSEST_KEEP_SHARE = 0.10
    const val CLOSEST_KEEP_M = 50.0

    /** The layout's cost bound: the dominant, the closest and the best of the rest up to this many. */
    const val MAX_CANDIDATES = 300

    // ---- The layout ----
    /** Between two names' plates, dp (each plate already stands [PAD_DP] round its text). T514 round 2: 3 dp named 2.73
     *  a frame at Mont Blanc, 1 dp 3.22 with no overlap (devtool sky-names). */
    const val MARGIN_DP = 1.0

    /** No earlier name's mark within this of a name's mark (the closest exempt), dp; the same at every level. */
    const val GAP_DP = 12.0

    /** The last layout's place is kept while its least zoom is within this factor of the best place's. */
    const val KEEP_PLACE = 1.25

    /** A name of the last layout keeps its least zoom while the new one is within this factor of it (the hysteresis). */
    const val KEEP_LEAST = 1.5


    /** The lens's departure from the local angles for a pair 90 degrees apart, degrees (1 - cos of the bearing apart scales it). */
    const val LENS_SLACK_DEG = 4.0

    /** The round plot in its Phone orientation: a layout holds for turns within this of the turn it was made at, degrees. */
    const val TURN_ARC_DEG = 30.0
    private const val TURN_SAMPLE_DEG = 2.5

    /** A name's plate stands this far round its text, dp (as [HorizonLabels.place]'s boxes). */
    const val PAD_DP = 2.0

    /** The score floors: Fewer names Normal's names from this score up (the dominant always); Normal and More every candidate. */
    const val FEWER_FLOOR = 4.0
    const val NORMAL_FLOOR = 0.0
    const val MORE_FLOOR = 0.0

    /** More's stacked places: this many more steps above the mark, and rows beside it this many rows up, with leader lines. */
    const val MORE_STEPS = 2
    const val MORE_ROWS = 2

    private const val DEG = PI / 180
    private const val INF = Double.POSITIVE_INFINITY

    private fun clamp01(v: Double) = v.coerceIn(0.0, 1.0)
    private fun log2(v: Double) = ln(v) / ln(2.0)

    /** A peak's key: its name and node to 1e-4 degrees (about 10 m). */
    fun key(name: String, lat: Double, lon: Double): String = "$name@${(lat * 1e4).roundToLong()},${(lon * 1e4).roundToLong()}"

    /** The score's terms and sum. */
    class Terms(val rn: Double, val pn: Double, val hn: Double, val dn: Double, val score: Double, val slantM: Double, val reliefDeg: Double)

    fun terms(l: HorizonLabel): Terms {
        val c = cos(l.angleDeg * DEG).coerceAtLeast(0.05)
        val slant = max(l.distanceM, 1.0) / c
        val prom = max(l.promM ?: 0.0, 0.0)
        val relief = atan(prom / slant) / DEG
        val rn = clamp01(ln(1 + relief / RELIEF_STEP_DEG) / ln(1 + RELIEF_FULL))
        val pn = clamp01(log2(1 + prom / HorizonLabels.PROMINENCE_STEP_M) / log2(1 + HorizonLabels.PROMINENCE_FULL_M / HorizonLabels.PROMINENCE_STEP_M))
        val hn = clamp01((min(l.clearanceDeg, 90.0) - CLEARANCE_FROM_DEG) / CLEARANCE_SPAN_DEG)
        val dn = 1 / (1 + slant / SLANT_SCALE_M)
        return Terms(rn, pn, hn, dn, W_RELIEF * rn + W_PROMINENCE * pn + W_CLEARANCE * hn + W_DISTANCE * dn, slant, relief)
    }

    /**
     * [labels] scored ([terms]) and ranked, highest first, ties by [HorizonLabel.key]; a name of [prev] keeps its last score
     * while the new one is within [STICKY_SCORE]. As [HorizonLabels.Scored]: `an` holds `Rn` and `en` 0.
     */
    fun rank(labels: List<HorizonLabel>, prev: State? = null): List<HorizonLabels.Scored> = labels.map { l ->
        val t = terms(l)
        val was = prev?.scores?.get(l.key)
        val s = if (was != null && abs(t.score - was) <= STICKY_SCORE) was else t.score
        HorizonLabels.Scored(l, t.dn, t.hn, t.rn, t.pn, 0.0, s)
    }.sortedWith(compareByDescending<HorizonLabels.Scored> { it.score }.thenBy { it.label.key })

    /** What one layout leaves for the next: the scores, the places, the candidates, the dominant and the closest, by key. */
    class State(
        val scores: Map<String, Double> = emptyMap(), val places: Map<String, Int> = emptyMap(), val candidates: Set<String> = emptySet(),
        val dominant: String? = null, val closest: String? = null,
        /** Normal's names' least zooms and their order. */
        val least: Map<String, Double> = emptyMap(), val order: List<String> = emptyList(),
    )

    /** Where the names are laid out. */
    sealed class Space {
        /**
         * The Panorama's lens: marks at bearing and elevation, the screen [kMin] (the widest view) to [kMax] (the narrowest)
         * px per degree times the local angles; [of] from the plot's width.
         */
        class Lens(val kMin: Double, val kMax: Double) : Space() {
            companion object {
                fun k(widthPx: Double, fovDeg: Double): Double = PanoramaAim.focal(widthPx, fovDeg) * DEG
                fun of(widthPx: Double, minFovDeg: Double = PanoramaAim.MIN_FOV_DEG, maxFovDeg: Double = PanoramaAim.MAX_FOV_DEG): Lens =
                    Lens(k(widthPx, maxFovDeg), k(widthPx, minFovDeg))
            }
        }

        /**
         * The round plot on [geometry] (turned as it was drawn when laid out): marks where the plot puts them, names beside
         * and toward the centre, keeping off [blocked] (the ring labels). [arcDeg] (the Phone orientation, [TURN_ARC_DEG]):
         * the plot turns under upright names, so every turn within that of the layout's is tested; the view lays out again
         * past it (keeping the last layout's names and places).
         */
        class Rim(val geometry: RimGeometry, val arcDeg: Double = 0.0, val blocked: List<RimBox> = emptyList()) : Space()
    }

    /**
     * A name laid out: its [scored] entry, its [order], its [place] (an index, kept by the next layout), its text's
     * baseline centre ([x], [y]), its plate [box] and its [leader] (from the mark to the plate), all relative to its mark
     * (px); [leastK] the zoom (px per degree) from which it shows on the lens (0 on the round plot); [extra] More's.
     */
    class Name(
        val scored: HorizonLabels.Scored, val order: Int, val place: Int, val x: Double, val y: Double, val box: RimBox, val leader: List<RimPt>?,
        val leastK: Double, val extra: Boolean,
    ) {
        val label: HorizonLabel get() = scored.label

        /** Shown at [k] px per degree (the lens; always on the round plot). */
        fun shownAt(k: Double): Boolean = leastK <= k * (1 + 1e-9)

        /** As [HorizonLabels.Placed] with its mark at [m] on a view at [dp]. */
        fun at(m: RimPt, dp: Double): HorizonLabels.Placed = HorizonLabels.Placed(
            scored, m.x + x, m.y + y, RimBox(box.left + m.x, box.top + m.y, box.right + m.x, box.bottom + m.y), 0.0,
            leader?.map { RimPt(it.x + m.x, it.y + m.y) }, HorizonLabels.markBox(label, m, dp),
        )

        /**
         * T529: whether any of this name with its mark at [m] (on the view or past its edge) is on [lens]'s view: its plate,
         * its triangle ([HorizonLabels.markBox]) or its leader. No allocation for a name wholly off.
         */
        fun meetsView(m: RimPt, lens: LensView): Boolean {
            val w = lens.width
            val h = lens.height
            fun meets(l: Double, t: Double, r: Double, b: Double) = l < w && r > 0 && t < h && b > 0
            if (meets(box.left + m.x, box.top + m.y, box.right + m.x, box.bottom + m.y)) return true
            // The leader runs from the mark to the plate, and the triangle stands round the mark: past the hull of the
            // plate and the triangle neither can meet the view (the cheap test for a name far off).
            val t = 10 * lens.dp
            if (!meets(min(box.left, -t) + m.x, min(box.top, -t) + m.y, max(box.right, t) + m.x, max(box.bottom, t) + m.y)) return false
            val mb = HorizonLabels.markBox(label, m, lens.dp)
            if (meets(mb.left, mb.top, mb.right, mb.bottom)) return true
            val ld = leader ?: return false
            return RimBox(0.0, 0.0, w, h).crosses(ld.map { RimPt(it.x + m.x, it.y + m.y) })
        }
    }

    /**
     * One layout: the [names] of [level] (each with its least zoom), [state] for the next, [considered] the candidates
     * tried, [noRoom] those of Normal's with no place in the zoom range, [ms] its time.
     */
    class Layout(val level: NameLevel, val names: List<Name>, val state: State, val considered: Int, val noRoom: Int, val ms: Double, val space: Space) {
        /**
         * The names shown on [lens] (its zoom reached, its name, triangle or leader meeting the view, [meetsView]) with their
         * marks. T529: a mark past the view's edge keeps its name while any of it is on the view, so a name slides off the
         * edge at its fixed offset (the drawer clips it) instead of vanishing whole the frame its triangle crosses the edge;
         * behind the viewer it is gone.
         */
        fun onLens(lens: LensView): List<Pair<Name, RimPt>> {
            val k = lens.pxPerDegAtCentre
            return names.mapNotNull { n ->
                if (!n.shownAt(k)) null
                else lens.project(n.label.angleDeg, n.label.bearingDeg)?.takeIf { n.meetsView(it, lens) }?.let { n to it }
            }
        }

        /** The names on the round plot [g] (turned as it is drawn) with their marks. */
        fun onRim(g: RimGeometry): List<Pair<Name, RimPt>> = names.map { n -> n to g.at(n.label.angleDeg, n.label.bearingDeg) }

        val keys: List<String> get() = names.map { it.label.key }

        companion object {
            /** No names (a view whose place has no layout yet: the marks stand, nothing is named). */
            val NONE = Layout(NameLevel.DEFAULT, emptyList(), State(), 0, 0, 0.0, Space.Lens(1.0, 1.0))
        }
    }

    // ---- Places ----

    /** A place for a name round its mark: its [index], baseline centre, plate and leader (relative to the mark, px). */
    class Place(val index: Int, val x: Double, val y: Double, val box: RimBox, val leader: List<RimPt>?, val leaderBox: RimBox?)

    private fun nearest(b: RimBox) = RimPt(0.0.coerceIn(b.left, b.right), 0.0.coerceIn(b.top, b.bottom))

    /**
     * The places for a name [w] px wide in [text] at [dp], [u] the unit way "up" from its mark (the screen's up, or toward
     * the round plot's centre): four steps along it and one beside it either side (Normal's, [HorizonLabels.place]'s
     * geometry), nearest first; with [more] also [MORE_STEPS] further steps and the side places [MORE_ROWS] rows up.
     */
    fun places(w: Double, text: PanoramaText, dp: Double, u: RimPt, more: Boolean): List<Place> {
        val pad = PAD_DP * dp
        val tipY = -8.5 * dp // the triangle's tip above the mark (T468's leaders start there)
        fun at(i: Int, x: Double, y: Double): Place {
            val box = RimBox(x - w / 2 - pad, y + text.ascent - pad, x + w / 2 + pad, y + text.descent + pad)
            val n = nearest(box)
            val far = hypot(n.x, n.y) > HorizonLabels.LEADER_DP * dp
            val leader = if (far) listOf(RimPt(0.0, 0.0), n) else null
            val lb = if (far) RimBox(min(0.0, n.x) - dp, min(tipY, n.y) - dp, max(0.0, n.x) + dp, max(tipY, n.y) + dp) else null
            return Place(i, x, y, box, leader, lb)
        }
        fun dist(p: Place) = nearest(p.box).let { hypot(it.x, it.y) }
        fun step(i: Int, s: Int): Place {
            val d = (HorizonLabels.FIRST_STEP_DP + HorizonLabels.STEP_DP * s) * dp
            return at(i, u.x * d, u.y * d + 4 * dp)
        }
        val halfW = w / 2 + pad
        val halfH = (text.descent - text.ascent) / 2 + pad
        val off = halfW * abs(u.y) + halfH * abs(u.x) + HorizonLabels.SIDE_GAP_DP * dp
        fun side(i: Int, k: Double, row: Int): Place {
            val rise = row * (2 * halfH + MARGIN_DP * dp)
            val cx = u.x * (HorizonLabels.SIDE_INWARD_DP * dp + rise) - u.y * off * k
            val cy = u.y * (HorizonLabels.SIDE_INWARD_DP * dp + rise) + u.x * off * k
            return at(i, cx, cy - (text.ascent + text.descent) / 2)
        }
        val normal = ((0 until HorizonLabels.STEPS).map { step(it, it) } + listOf(side(HorizonLabels.STEPS, 1.0, 0), side(HorizonLabels.STEPS + 1, -1.0, 0))).sortedBy(::dist)
        if (!more) return normal
        var i = HorizonLabels.STEPS + 2
        val extra = ArrayList<Place>()
        for (s in 0 until MORE_STEPS) extra += step(i++, HorizonLabels.STEPS + s)
        for (r in 1..MORE_ROWS) for (k in listOf(1.0, -1.0)) extra += side(i++, k, r)
        return normal + extra.sortedBy(::dist)
    }

    // ---- The layout ----

    private class Elem(val box: RimBox, val text: Boolean)

    /** A name placed: its layout position ([px], [py]: degrees on the lens, px on the round plot), its parts, its least zoom. */
    private class Item(val name: Name, val px: Double, val py: Double, val elems: List<Elem>, val s: Double)

    /** The closest candidate, the last layout's kept unless another is nearer by [CLOSEST_KEEP_SHARE] and [CLOSEST_KEEP_M]. */
    fun closestOf(ranked: List<HorizonLabels.Scored>, prev: State?): HorizonLabel? {
        val c = ranked.minWithOrNull(compareBy<HorizonLabels.Scored> { it.label.distanceM }.thenBy { it.label.key })?.label ?: return null
        val was = prev?.closest?.let { k -> ranked.firstOrNull { it.label.key == k }?.label } ?: return c
        return if (c.distanceM < was.distanceM * (1 - CLOSEST_KEEP_SHARE) && c.distanceM < was.distanceM - CLOSEST_KEEP_M) c else was
    }

    /**
     * The layout of [ranked] ([rank]) in [space], names measured by [text] at [dp] px per dp, for [level]; [prev] the
     * last layout's state at this place. Normal is always laid out; Fewer filters it, More adds to it (names Normal found no
     * room for, on [MORE_STEPS] and [MORE_ROWS] stacked places), so the levels nest in every frame.
     *
     * The hysteresis: the dominant, the closest, then the last layout's names in its order, then the newcomers by score; a
     * name of the last layout keeps its place while that place is within [KEEP_PLACE] of the best, and keeps its least zoom
     * while the new one is within [KEEP_LEAST] of it, so a finer sweep step, the online names landing or a small move add
     * names and take none away at the same zoom.
     */
    fun layout(ranked: List<HorizonLabels.Scored>, space: Space, text: PanoramaText, dp: Double, level: NameLevel = NameLevel.DEFAULT, prev: State? = null): Layout {
        val t0 = kotlin.time.TimeSource.Monotonic.markNow()
        val closest = closestOf(ranked, prev)
        val dominant = ranked.firstOrNull { it.label.dominant }?.label
        val before = prev?.order.orEmpty().withIndex().associate { (i, k) -> k to i }
        val ordered = ranked.sortedWith(
            compareByDescending<HorizonLabels.Scored> { it.label == dominant }.thenByDescending { it.label == closest }
                .thenBy { before[it.label.key] ?: Int.MAX_VALUE },
        ).take(MAX_CANDIDATES)
        val items = ArrayList<Item>()
        val widths = HashMap<String, Double>()
        var noRoom = 0
        fun pos(l: HorizonLabel): Pair<Double, Double> = when (space) {
            is Space.Lens -> l.bearingDeg to l.angleDeg
            is Space.Rim -> space.geometry.at(l.angleDeg, l.bearingDeg).let { it.x to it.y }
        }
        fun up(l: HorizonLabel, at: Pair<Double, Double>): RimPt = when (space) {
            is Space.Rim -> space.geometry.away(RimPt(at.first, at.second), l.angleDeg, l.bearingDeg)
            else -> RimPt(0.0, -1.0)
        }
        fun tryPlace(s: HorizonLabels.Scored, order: Int, more: Boolean): Boolean {
            val l = s.label
            // One the last layout had no room for stays out while its score holds (the sticky band, [rank]): a small move
            // shifts its neighbours' least zooms a little, which must not let it in. Not on the turning round plot: there a
            // layout is made again at another turn, where the ring labels that kept a name out stand elsewhere.
            if (!more && !(space is Space.Rim && space.arcDeg > 0) && prev != null && l != dominant && l != closest && l.key in prev.candidates && l.key !in prev.places && prev.scores[l.key] == s.score) return false
            val at = pos(l)
            val w = widths.getOrPut(l.name) { text.width(l.name) }
            val mark = HorizonLabels.markBox(l, RimPt(0.0, 0.0), dp)
            val forced = l == dominant
            val exempt = forced || l == closest
            val gap = GAP_DP * dp
            var best: Place? = null
            var bestS = INF
            val scales = HashMap<Int, Double>()
            val all = places(w, text, dp, up(l, at), more)
            for (p in all) {
                if (p.box.overlaps(mark)) continue
                val elems = listOfNotNull(Elem(p.box, true), Elem(mark, false), p.leaderBox?.let { Elem(it, false) })
                var need = if (space is Space.Rim) rimBlocked(space, elems, at) else 0.0
                if (need < INF) for (i in items) {
                    need = max(need, conflict(space, i, elems, at, exempt, gap, dp))
                    if (need >= INF) break
                }
                scales[p.index] = need
                if (need < bestS) { bestS = need; best = p }
            }
            if (forced && best == null) best = all.firstOrNull { !it.box.overlaps(mark) } ?: all.first()
            if (forced) bestS = 0.0
            // The last layout's place, while within KEEP_PLACE of the best; its least zoom while within KEEP_LEAST.
            val wasPlace = prev?.places?.get(l.key)
            if (wasPlace != null) {
                val ks = scales[wasPlace]
                if (ks != null && ks < INF && (forced || ks <= bestS * KEEP_PLACE + 1e-9)) {
                    best = all.first { it.index == wasPlace }
                    if (!forced) bestS = ks
                }
            }
            val ok = best != null && when (space) {
                // Past the narrowest view a name shows at none: one of the last layout stays in it to KEEP_PLACE past that.
                is Space.Lens -> bestS <= space.kMax * (if (wasPlace != null) KEEP_PLACE else 1.0)
                is Space.Rim -> bestS <= 0.0
            }
            if (!ok) return false
            val p = best!!
            val n = Name(s, order, p.index, p.x, p.y, p.box, p.leader, if (space is Space.Lens) max(bestS, 0.0) else 0.0, more)
            items += Item(n, at.first, at.second, listOfNotNull(Elem(p.box, true), Elem(mark, false), p.leaderBox?.let { Elem(it, false) }), max(bestS, 0.0))
            return true
        }
        for ((i, s) in ordered.withIndex()) {
            val forced = s.label == dominant || s.label == closest
            if (!forced && s.score < NORMAL_FLOOR) continue
            if (!tryPlace(s, i, false)) noRoom++
        }
        // More: one more pass in the same order over the stacked places: a name may move to one that shows it from a clearly
        // wider view (never a narrower one); the names with no room try them. (The same pass over Normal's own places,
        // tried in T514's second round, moved no name at the three test places.) Each name is
        // tested against every other at its current least zoom, so a pair clears from the later of the two whichever moved last.
        fun relax(more: Boolean) {
            val at = items.withIndex().associate { (j, it) -> it.name.label.key to j }
            val gapM = GAP_DP * dp
            for ((i, s) in ordered.withIndex()) {
                val j = at[s.label.key]
                if (j == null) {
                    if (s.score >= (if (more) MORE_FLOOR else NORMAL_FLOOR)) tryPlace(s, i, more)
                    continue
                }
                val it = items[j]
                if (space !is Space.Lens || s.label == dominant || it.s <= space.kMin) continue
                val l = s.label
                val exempt = l == closest
                val mark = HorizonLabels.markBox(l, RimPt(0.0, 0.0), dp)
                var best: Place? = null
                var bestS = it.s
                for (p in places(widths.getValue(l.name), text, dp, up(l, it.px to it.py), more)) {
                    if (p.box.overlaps(mark)) continue
                    val elems = listOfNotNull(Elem(p.box, true), Elem(mark, false), p.leaderBox?.let { Elem(it, false) })
                    var need = 0.0
                    for ((m, o) in items.withIndex()) if (m != j) {
                        need = max(need, conflict(space, o, elems, it.px to it.py, exempt, gapM, dp))
                        if (need >= bestS) break
                    }
                    // A new place only when it shows the name from a clearly wider view.
                    if (need < bestS && (p.index == it.name.place || need * KEEP_PLACE < bestS)) { bestS = need; best = p }
                }
                val p = best ?: continue
                val n = it.name
                val ks = max(bestS, 0.0)
                items[j] = Item(
                    Name(n.scored, n.order, p.index, p.x, p.y, p.box, p.leader, ks, n.extra),
                    it.px, it.py, listOfNotNull(Elem(p.box, true), Elem(mark, false), p.leaderBox?.let { Elem(it, false) }), ks,
                )
            }
        }
        val normal = items.map { it.name }
        if (level == NameLevel.MORE) relax(true)
        val all = items.map { it.name }
        val names = when (level) {
            NameLevel.FEWER -> all.filter { it.label == dominant || it.scored.score >= FEWER_FLOOR }
            NameLevel.NORMAL -> all.filter { !it.extra }
            NameLevel.MORE -> all
        }
        // The state keeps Normal's names and least zooms (More is laid out again after them each time, so the levels nest).
        val state = State(
            ranked.associate { it.label.key to it.score }, all.associate { it.label.key to it.place }, ranked.map { it.label.key }.toSet(),
            dominant?.key, closest?.key, normal.associate { it.label.key to it.leastK }, normal.sortedBy { it.order }.map { it.label.key },
        )
        return Layout(level, names.sortedBy { it.order }, state, ordered.size, noRoom, t0.elapsedNow().inWholeMicroseconds / 1000.0, space)
    }

    /** The turns tested on the round plot (radians from its layout's turn). */
    private fun turns(space: Space.Rim): DoubleArray {
        if (space.arcDeg <= 0) return doubleArrayOf(0.0)
        val n = kotlin.math.ceil(space.arcDeg / TURN_SAMPLE_DEG).toInt()
        return DoubleArray(2 * n + 1) { (it - n) * space.arcDeg / n * DEG }
    }

    /** [at] on the round plot turned by [t] radians more (the plot's turn is clockwise: a bearing moves the other way). */
    private fun turned(space: Space.Rim, at: Pair<Double, Double>, t: Double): Pair<Double, Double> {
        if (t == 0.0) return at
        val g = space.geometry
        val dx = at.first - g.cx
        val dy = at.second - g.cy
        val c = cos(t)
        val sn = kotlin.math.sin(t)
        return (g.cx + dx * c + dy * sn) to (g.cy - dx * sn + dy * c)
    }

    /** The round plot's fixed boxes ([Space.Rim.blocked]) against a name at [at], at each turn tested: 0 when clear, else infinite. */
    private fun rimBlocked(space: Space.Rim, elems: List<Elem>, at: Pair<Double, Double>): Double {
        if (space.blocked.isEmpty()) return 0.0
        for (t in turns(space)) {
            val p = turned(space, at, t)
            for (e in elems) if (e.text) {
                val b = RimBox(e.box.left + p.first, e.box.top + p.second, e.box.right + p.first, e.box.bottom + p.second)
                if (space.blocked.any { it.overlaps(b) }) return INF
            }
        }
        return 0.0
    }

    /** The k (a < k v < b) as an interval, or an empty one. */
    private fun solve(v: Double, a: Double, b: Double): Pair<Double, Double> = when {
        v > 0 -> a / v to b / v
        v < 0 -> b / v to a / v
        a < 0 && 0 < b -> -INF to INF
        else -> INF to -INF
    }

    /**
     * As [solve], with [v] known within [e] either way: the hull of the intervals over that range (the lens's departure
     * from the local angles, [LENS_SLACK_DEG]).
     */
    private fun solve(v: Double, e: Double, a: Double, b: Double): Pair<Double, Double> {
        if (e <= 0) return solve(v, a, b)
        var lo = INF
        var hi = -INF
        val vs = if ((v - e) * (v + e) <= 0) doubleArrayOf(v - e, v + e, 0.0) else doubleArrayOf(v - e, v + e)
        for (x in vs) {
            val (l, h) = solve(x, a, b)
            if (l < h) { lo = min(lo, l); hi = max(hi, h) }
        }
        return lo to hi
    }

    /**
     * The least zoom from which a name with parts [elems] at [at] clears the earlier [i] (0 when it always does; infinite
     * when never): its gap ([GAP_DP], unless [exempt]) and each pair of parts of which one is a name.
     */
    private fun conflict(space: Space, i: Item, elems: List<Elem>, at: Pair<Double, Double>, exempt: Boolean, gap: Double, dp: Double): Double {
        val vx: Double
        val vy: Double
        var db = 0.0
        if (space is Space.Lens) {
            db = ((at.first - i.px) % 360 + 540) % 360 - 180
            vx = db * cos((at.second + i.py) / 2 * DEG)
            vy = -(at.second - i.py)
        } else {
            vx = at.first - i.px
            vy = at.second - i.py
        }
        val r = hypot(vx, vy)
        val margin = MARGIN_DP * dp
        when (space) {
            is Space.Lens -> {
                // Cheap: a pair this far apart clears at the widest view.
                if (r * space.kMin > 2000 * dp) return 0.0
                // The lens bends what the local angles keep straight, more the farther apart the pair (a tilted view's
                // horizon curves): the offset is taken as known only within this.
                val slack = LENS_SLACK_DEG * (1 - cos(min(abs(db), 90.0) * DEG))
                var need = 0.0
                if (!exempt) {
                    if (r == 0.0) return INF
                    val g = gap / r
                    if (g > max(i.s, space.kMin)) need = g
                }
                for (a in i.elems) for (b in elems) {
                    if (!a.text && !b.text) continue
                    val m = if (a.text && b.text) margin else 0.0
                    val (xl, xh) = solve(vx, slack, a.box.left - m - b.box.right, a.box.right + m - b.box.left)
                    val (yl, yh) = solve(vy, slack, a.box.top - m - b.box.bottom, a.box.bottom + m - b.box.top)
                    val lo = maxOf(xl, yl, i.s, space.kMin)
                    val hi = min(xh, yh)
                    if (lo < hi) need = max(need, hi)
                    if (need >= INF) return INF
                }
                return need
            }
            is Space.Rim -> {
                if (!exempt && r < gap) return INF
                if (r > 2000 * dp) return 0.0
                for (t in turns(space)) {
                    // The pair's offset turned with the plot; the names stay upright.
                    val c = cos(t)
                    val sn = kotlin.math.sin(t)
                    val tx = vx * c + vy * sn
                    val ty = -vx * sn + vy * c
                    for (a in i.elems) for (b in elems) {
                        if (!a.text && !b.text) continue
                        val m = if (a.text && b.text) margin else 0.0
                        if (tx > a.box.left - m - b.box.right && tx < a.box.right + m - b.box.left && ty > a.box.top - m - b.box.bottom && ty < a.box.bottom + m - b.box.top) return INF
                    }
                }
                return 0.0
            }
        }
    }
}
