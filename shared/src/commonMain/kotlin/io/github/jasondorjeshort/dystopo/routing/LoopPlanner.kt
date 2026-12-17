package io.github.jasondorjeshort.dystopo.routing

import io.github.jasondorjeshort.dystopo.model.UuidGenerator
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToLong
import kotlin.math.sin

/**
 * T504 (idea 2026-12-11, "A loop from here", pass 1): round trips from a start for a target distance or time, on the
 * graph already on the phone, by the known round-trip method. For each heading (three, 120 degrees apart: 0, 120, 240;
 * then 60, 180, 300 while fewer than [COUNT] distinct loops are kept), a circle through the start whose perimeter is the
 * target lies on that side of it; the two other corners of the equilateral triangle in it are the waypoints w1 and w2,
 * each snapped to the nearest line within half the radius (at least [Router.DEFAULT_SNAP_M]). The loop is routed start
 * to w1 to w2 to start ([TileRouter.leg]), each later leg pricing the edges the earlier legs used at [reuseFactor] times
 * their cost ([EdgeFactor]), so it comes back another way where one exists. A heading whose loop misses the target by
 * more than [TOLERANCE] is tried again with the circle scaled by target over result (at most [ATTEMPTS] tries).
 *
 * A loop is kept when its length (its time, for a time target) is within [TOLERANCE] of the target and under
 * [MAX_REUSED] of its length is travelled twice ([Candidate.reusedM]); a kept loop that shares more than
 * [MAX_OVERLAP] of the shorter one's length with a loop already chosen is not distinct and is dropped. The loops are
 * ranked by exposure (the idea's Use: line): least ground over 30 degrees along it first ([ExposureAlong], when a DEM is
 * given), then the nearest to the target; without a DEM by nearness alone.
 *
 * Each loop is one [PlannedRoute] with the start as both ends ([TileRouter.joinLegs]). Loops plan on foot and by bike.
 */
class LoopPlanner(
    val router: TileRouter,
    /** The pack's DEM read at [ExposureParams.zoom] for the exposure ranking; null: ranked by nearness to the target. */
    val dem: ElevationSampler? = null,
    val reuseFactor: Double = REUSE_FACTOR,
    val clock: () -> Long = { 0L },
) {
    init {
        require(reuseFactor >= 1.0) { "the reuse factor must be 1 or more" }
    }

    /** What a loop should come to: a distance in metres or a time in seconds. */
    sealed class Target {
        abstract val value: Double
        abstract val key: String
        data class Distance(override val value: Double) : Target() { override val key get() = "distanceM" }
        data class Time(override val value: Double) : Target() { override val key get() = "timeS" }
    }

    /**
     * One loop tried: its [heading], [attempt] and circle [perimeterM], the snapped waypoints, and either its [plan] or
     * the [failure] that stopped it. [reusedM]: metres of the loop on ground it had already travelled (a stretch of an
     * edge counted once per time over); [ratio]: the loop's measure over the target; [over30M] its ground over 30
     * degrees (null without a DEM); [kept] by the rules above, else [why] not.
     */
    class Candidate(
        val heading: Double, val attempt: Int, val perimeterM: Double, val waypoints: List<Pair<Double, Double>>,
        val plan: PlannedRoute?, val failure: String?, val reusedM: Double, val ratio: Double?,
        internal val edgeMetres: Map<Long, Double> = emptyMap(),
    ) {
        var exposure: ExposureResult? = null
            internal set
        var kept: Boolean = false
            internal set
        var why: String? = null
            internal set
        var rank: Int? = null
            internal set

        val reusedShare: Double? get() = plan?.let { if (it.distanceM > 0) reusedM / it.distanceM else 0.0 }
        val over30M: Double? get() = exposure?.over30?.distanceM

        fun json(): Map<String, Any?> = linkedMapOf(
            "rank" to rank, "heading" to heading, "attempt" to attempt, "perimeterM" to r1(perimeterM),
            "waypoints" to waypoints.map { listOf(r6(it.first), r6(it.second)) },
            "distanceM" to plan?.let { r1(it.distanceM) }, "timeS" to plan?.let { it.timeS.roundToLong() },
            "ascentM" to plan?.ascentM?.let(::r1), "descentM" to plan?.descentM?.let(::r1),
            "reusedM" to plan?.let { r1(reusedM) }, "reusedShare" to reusedShare?.let(::r3), "ratio" to ratio?.let(::r3),
            "exposure" to exposure?.let { e ->
                linkedMapOf("over30M" to r1(e.over30.distanceM), "over35M" to r1(e.verySteep.distanceM), "ridgeM" to r1(e.ridge.distanceM), "noDataM" to r1(e.noData.distanceM))
            },
            "via" to plan?.via?.map { it.first }, "settled" to plan?.expanded, "memory" to plan?.memory,
            "kept" to kept, "why" to why, "failure" to failure,
        )
    }

    /**
     * The [loops] chosen (at most [COUNT], ranked), every loop [tried] in order, and the figures of the whole search:
     * settles summed and the largest leg's, the largest leg's search and graph bytes, milliseconds.
     */
    class Result(
        val target: Target, val mode: TravelMode, val start: EdgeSnap?, val loops: List<Candidate>, val tried: List<Candidate>,
        val failure: String?, val ms: Long,
    ) {
        private val legs: List<Int> get() = tried.flatMap { c -> (c.plan?.memory?.get("legSettled") as? List<*>)?.map { (it as Number).toInt() } ?: emptyList() }
        val settledTotal: Long get() = tried.sumOf { (it.plan?.expanded ?: 0).toLong() }
        val peakLegSettled: Int get() = legs.maxOrNull() ?: 0
        val peakSearchBytes: Long get() = tried.maxOfOrNull { (it.plan?.memory?.get("searchBytes") as? Number)?.toLong() ?: 0L } ?: 0L
        val peakGraphBytes: Long get() = tried.maxOfOrNull { (it.plan?.memory?.get("graphBytes") as? Number)?.toLong() ?: 0L } ?: 0L

        fun json(): Map<String, Any?> = linkedMapOf(
            "target" to linkedMapOf(target.key to r1(target.value)), "mode" to mode.label,
            "start" to start?.let { listOf(r6(it.lat), r6(it.lon)) }, "failure" to failure,
            "count" to loops.size, "loops" to loops.map { it.json() },
            "tried" to tried.map { c ->
                linkedMapOf(
                    "heading" to c.heading, "attempt" to c.attempt, "perimeterM" to r1(c.perimeterM), "distanceM" to c.plan?.let { r1(it.distanceM) },
                    "timeS" to c.plan?.let { it.timeS.roundToLong() }, "ratio" to c.ratio?.let(::r3), "reusedShare" to c.reusedShare?.let(::r3),
                    "kept" to c.kept, "rank" to c.rank, "why" to c.why, "failure" to c.failure,
                )
            },
            "memory" to linkedMapOf(
                "searches" to legs.size, "settledTotal" to settledTotal, "peakLegSettled" to peakLegSettled,
                "peakSearchBytes" to peakSearchBytes, "peakGraphBytes" to peakGraphBytes,
            ),
            "ms" to ms,
        )
    }

    /** Up to [COUNT] loops from ([lat], [lon]) in [mode] for [target]. */
    fun plan(lat: Double, lon: Double, mode: TravelMode, target: Target, name: String = "Loop", ids: UuidGenerator = UuidGenerator()): Result {
        val t0 = clock()
        require(target.value > 0) { "the target must be more than zero" }
        if (mode != TravelMode.HIKE && mode != TravelMode.BIKE) return Result(target, mode, null, emptyList(), emptyList(), "loops plan on foot or by bike", clock() - t0)
        val start = router.nearest(lat, lon, Router.DEFAULT_SNAP_M, mode)
            ?: return Result(target, mode, null, emptyList(), emptyList(), "no trail or road within ${Router.DEFAULT_SNAP_M.toInt()} m of the start", clock() - t0)
        val model = CostModel(mode)
        // A time target's first circle: the distance the mode covers on the flat in that time (a climb makes it shorter after).
        val perimeter0 = when (target) {
            is Target.Distance -> target.value
            is Target.Time -> target.value / model.timeS(1000.0, 0.0) * 1000.0
        }
        val tried = ArrayList<Candidate>()
        val chosen = ArrayList<Candidate>()
        var n = 0
        for (round in HEADINGS) {
            val pool = ArrayList<Candidate>()
            for (h in round) {
                var p = perimeter0
                val mine = ArrayList<Candidate>()
                for (attempt in 1..ATTEMPTS) {
                    val c = loop(start, h, attempt, p, mode, target, "$name ${++n}", ids)
                    tried += c
                    mine += c
                    val ratio = c.ratio ?: break
                    judge(c)
                    if (abs(ratio - 1) <= TOLERANCE) break
                    p *= (1 / ratio).coerceIn(0.5, 2.0)
                }
                // One loop a heading: its kept try nearest the target.
                val best = mine.filter { it.kept }.minByOrNull { abs(it.ratio!! - 1) } ?: continue
                for (c in mine) if (c.kept && c !== best) { c.kept = false; c.why = "another-try-nearer" }
                best.exposure = dem?.let { ExposureAlong.find(best.plan!!.route.points, it, model) }
                pool += best
            }
            choose(pool, chosen)
            if (chosen.size >= COUNT) break
        }
        chosen.forEachIndexed { i, c -> c.rank = i + 1 }
        return Result(target, mode, start, chosen.toList(), tried, if (chosen.isEmpty()) "no loop within ${(TOLERANCE * 100).toInt()} % of the target" else null, clock() - t0)
    }

    /** Marks [c] kept or says why not. */
    private fun judge(c: Candidate) {
        val ratio = c.ratio ?: return
        val share = c.reusedShare ?: return
        c.why = when {
            abs(ratio - 1) > TOLERANCE -> if (ratio > 1) "long" else "short"
            share >= MAX_REUSED -> "reused"
            else -> null
        }
        c.kept = c.why == null
    }

    /**
     * Adds to [chosen] the loops of [pool] (one per heading of a round), ranked by exposure then nearness, each distinct
     * from those already chosen, until [COUNT]; then ranks all chosen together (a second round's loop may rank first).
     */
    private fun choose(pool: List<Candidate>, chosen: MutableList<Candidate>) {
        val order = compareBy<Candidate>({ it.over30M ?: 0.0 }, { abs(it.ratio!! - 1) })
        for (c in pool.sortedWith(order)) {
            if (chosen.size >= COUNT) { c.kept = false; c.why = "enough"; continue }
            val same = chosen.firstOrNull { overlap(it, c) > MAX_OVERLAP }
            if (same != null) { c.kept = false; c.why = "same-as-heading-${same.heading.toInt()}"; continue }
            chosen += c
        }
        chosen.sortWith(order)
    }

    /** The two loops' shared length over the shorter's: edge by edge, the smaller of the two metres on it. */
    internal fun overlap(a: Candidate, b: Candidate): Double {
        val ta = a.edgeMetres.values.sum()
        val tb = b.edgeMetres.values.sum()
        if (ta <= 0 || tb <= 0) return 0.0
        var shared = 0.0
        for ((k, m) in a.edgeMetres) b.edgeMetres[k]?.let { shared += min(m, it) }
        return shared / min(ta, tb)
    }

    /** One loop on heading [h] (degrees) with a circle of [perimeterM]. */
    private fun loop(start: EdgeSnap, h: Double, attempt: Int, perimeterM: Double, mode: TravelMode, target: Target, name: String, ids: UuidGenerator): Candidate {
        val r = perimeterM / (2 * PI)
        val hr = h * PI / 180
        val (cLat, cLon) = RidgeRule.offset(start.lat, start.lon, r * sin(hr), r * cos(hr))
        // The start lies at bearing h + 180 from the centre; the waypoints a third and two thirds of the way round.
        val snapM = max(Router.DEFAULT_SNAP_M, r / 2)
        val wps = ArrayList<Pair<Double, Double>>()
        val used = Coverage()
        val legs = ArrayList<TileRouter.Leg>()
        val factor = EdgeFactor { g, e -> if (used.has(EdgeKey.of(g, e))) reuseFactor else 1.0 }
        fun add(leg: TileRouter.Leg) {
            for (st in leg.steps) used.add(EdgeKey.of(st.piece.graph, st.e), st.f0, st.f1, st.piece.graph.edgeLength[st.e].toDouble())
            legs += leg
        }
        for (k in 1..2) {
            val b = (h + 180 + 120 * k) * PI / 180
            val (wLat, wLon) = RidgeRule.offset(cLat, cLon, r * sin(b), r * cos(b))
            val (aLat, aLon) = legs.lastOrNull()?.t?.snap?.let { it.lat to it.lon } ?: (start.lat to start.lon)
            // The waypoint where it falls, else nearer the start along the same line: the first that snaps and is reachable.
            var why = "no line within ${snapM.roundToLong()} m"
            var leg: TileRouter.Leg? = null
            for (f in WAYPOINT_FALLBACK) {
                val w = router.nearest(start.lat + f * (wLat - start.lat), start.lon + f * (wLon - start.lon), snapM, mode) ?: continue
                val l = router.leg(aLat, aLon, w.lat, w.lon, mode, LEG_SNAP_M, if (k == 1) null else factor, "$name leg $k", ids)
                if (l.plan != null) { leg = l; wps += w.lat to w.lon; break }
                why = (l.result as RouteResult.Failed).reason.code
            }
            if (leg == null) return Candidate(h, attempt, perimeterM, wps, null, "waypoint $k: $why", 0.0, null)
            add(leg)
        }
        val (aLat, aLon) = legs.last().t!!.snap.let { it.lat to it.lon }
        val back = router.leg(aLat, aLon, start.lat, start.lon, mode, LEG_SNAP_M, factor, "$name leg 3", ids)
        if (back.plan == null) return Candidate(h, attempt, perimeterM, wps, null, "leg 3: ${(back.result as RouteResult.Failed).reason.code}", 0.0, null)
        add(back)
        val plan = router.joinLegs(legs, name, ids)
        val measure = when (target) {
            is Target.Distance -> plan.distanceM
            is Target.Time -> plan.timeS
        }
        return Candidate(h, attempt, perimeterM, wps, plan, null, used.reusedM, measure / target.value, used.metres)
    }

    /**
     * The stretches of each edge a loop has travelled (fractions of its length, merged), so a second pass over a stretch
     * counts as reused once per time over.
     */
    internal class Coverage {
        private val spans = HashMap<Long, MutableList<DoubleArray>>()
        /** Metres on each edge, every pass counted ([overlap]'s figures). */
        val metres = HashMap<Long, Double>()
        var reusedM = 0.0
            private set

        fun has(key: Long): Boolean = key in spans

        /** One pass over fractions [f0] to [f1] of edge [key], [lengthM] long. */
        fun add(key: Long, f0: Double, f1: Double, lengthM: Double) {
            val lo = min(f0, f1)
            val hi = max(f0, f1)
            if (hi <= lo) return
            metres[key] = (metres[key] ?: 0.0) + (hi - lo) * lengthM
            val list = spans.getOrPut(key) { ArrayList() }
            var over = 0.0
            for (s in list) over += max(0.0, min(hi, s[1]) - max(lo, s[0]))
            reusedM += over * lengthM
            // Merge into the covered spans (disjoint, so the overlap above counts each covered part once).
            var a = lo
            var b = hi
            val keep = ArrayList<DoubleArray>()
            for (s in list) if (s[1] < a || s[0] > b) keep += s else { a = min(a, s[0]); b = max(b, s[1]) }
            keep += doubleArrayOf(a, b)
            list.clear(); list.addAll(keep)
        }
    }

    companion object {
        /** How many loops are offered. */
        const val COUNT = 3
        /** A loop's length (or time) within this share of the target is kept (the idea's Plan: 20 %). */
        const val TOLERANCE = 0.20
        /** A loop with this share of its length travelled twice or more is not kept (the Plan: a third). */
        const val MAX_REUSED = 1.0 / 3
        /**
         * The later legs' factor on an edge already used: high enough that a way back of up to about three times the
         * reused stretch's cost wins over going back the same way, low enough that a short spur to the trailhead is
         * still taken twice where nothing else reaches it.
         */
        const val REUSE_FACTOR = 3.0
        /** Two loops sharing more than this share of the shorter one's length are the same loop. */
        const val MAX_OVERLAP = 0.5
        /** Tries per heading (the first circle, then rescaled by target over result). */
        const val ATTEMPTS = 3
        /** The headings, a first round and a second while fewer than [COUNT] distinct loops are kept. */
        val HEADINGS: List<List<Double>> = listOf(listOf(0.0, 120.0, 240.0), listOf(60.0, 180.0, 300.0))
        /**
         * Where a waypoint is looked for, as a share of the way from the start to its place on the circle: there first,
         * then nearer the start (a waypoint on a glacier or a lake, or on a line no trail joins to the start's).
         */
        val WAYPOINT_FALLBACK: List<Double> = listOf(1.0, 0.75, 0.5)
        /** A leg's ends are points already on lines (the snapped start, waypoints and leg ends). */
        const val LEG_SNAP_M = 5.0

        private fun r1(v: Double) = (v * 10).roundToLong() / 10.0
        private fun r3(v: Double) = (v * 1000).roundToLong() / 1000.0
        private fun r6(v: Double) = (v * 1e6).roundToLong() / 1e6
    }
}
