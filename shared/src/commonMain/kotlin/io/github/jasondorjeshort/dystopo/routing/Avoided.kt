package io.github.jasondorjeshort.dystopo.routing

import io.github.jasondorjeshort.dystopo.gpx.TrackStats
import io.github.jasondorjeshort.dystopo.model.RoutePoint
import kotlin.math.roundToLong

/**
 * T480: one stretch of a lifted plan ([CostModel.lift]) on a way the mode's own model closes ([CostModel.closedHere]): its
 * graph [name] (null when the graph has none), [wayClass], [reason], [metres], and the point and bearing at its longest
 * step's middle, where [Avoided.find] asks the road-name lookup.
 */
data class ClosedRun(
    val name: String?, val wayClass: WayClass, val reason: String, val metres: Double,
    val lat: Double, val lon: Double, val bearingDeg: Double, val longestStepM: Double,
) {
    /** Whether [o] is the same road (name and reason) and so continues this run. */
    fun sameRoad(o: ClosedRun): Boolean = name == o.name && reason == o.reason

    /** This run and [o] after it as one, its probe point on the longer step. */
    fun join(o: ClosedRun): ClosedRun = (if (o.longestStepM > longestStepM) o else this).copy(metres = metres + o.metres)

    companion object {
        /** One step's run over [points] (the step's points in travel order). */
        fun of(name: String?, wayClass: WayClass, reason: String, metres: Double, points: List<RoutePoint>): ClosedRun {
            val i = (points.size / 2 - 1).coerceIn(0, maxOf(0, points.size - 2))
            val a = points[i]
            val b = points.getOrElse(i + 1) { a }
            return ClosedRun(name, wayClass, reason, metres, (a.lat + b.lat) / 2, (a.lon + b.lon) / 2, TrackStats.bearingDeg(a.lat, a.lon, b.lat, b.lon), metres)
        }
    }
}

/**
 * T480 (idea 2026-12-10, the first pass): the road a route avoided because its mode may not use it, for the route card's
 * line "Avoids <road> (closed to bikes here)". The closures are the class ones only: motorways for hike and bike, and
 * trunk roads where their country closes them to bikes and walkers (T525, [TrunkAccess]; open elsewhere, so never
 * reported there), lines closed to cars by their access tag for a drive; private ways (passable at 5x) and heavily
 * weighted open roads are not reported.
 *
 * [find] routes the same ends once more with the closures lifted ([TileRouter.lifted], the lifted class at
 * [CostModel.LIFTED_WEIGHT]) and reports the closed road that route uses when its cost, by the mode's own measure (the
 * router's sum: length times weights plus the climb cost), is under [THRESHOLD] of the chosen route's: the road with the
 * most metres on it ([name] or [ref] from the graph or the road-name lookup, else its class), [reason], [closedM] on it,
 * [savedM] and [costSaved] against the chosen route. The second search stops at the first one's settle count (its
 * budget) and then reports nothing.
 */
data class Avoided(
    val name: String?,
    val ref: String?,
    val wayClass: WayClass,
    /** [CostModel.closedHere]'s reason: `trunk`, `motorway` or `closed-to-cars`. */
    val reason: String,
    val closedM: Double,
    val savedM: Double,
    val costSaved: Double,
    /** The lifted route's cost over the chosen one's. */
    val ratio: Double,
) {
    /** What the card calls the road: its name, else its number, else its class ("a trunk road"). */
    val road: String get() = name ?: ref ?: classPhrase(wayClass, reason)

    /** The card's line: "Avoids Highway 410 (closed to bikes here)". */
    fun line(mode: TravelMode): String = "Avoids $road (closed to ${who(mode)} here)"

    fun json(): Map<String, Any?> = linkedMapOf(
        "road" to road, "name" to name, "ref" to ref, "class" to wayClass.label, "reason" to reason,
        "closedM" to r1(closedM), "savedM" to r1(savedM), "costSaved" to r1(costSaved), "ratio" to r3(ratio),
    )

    companion object {
        /**
         * The share of the chosen route's cost under which a lifted route's closed road is reported (T480: 70 % by the
         * idea's Plan, the coordinator's to set from the sample routes' counts).
         */
        const val THRESHOLD = 0.70

        /** A closed stretch shorter than this is a crossing or a snap's sliver, not a road the route would follow. */
        const val MIN_CLOSED_M = 100.0

        fun who(mode: TravelMode): String = when (mode) {
            TravelMode.BIKE -> "bikes"
            TravelMode.DRIVE -> "cars"
            else -> "walkers"
        }

        fun classPhrase(c: WayClass, reason: String): String = when {
            reason == CostModel.CLOSED_TO_CARS -> "a road closed to cars"
            c == WayClass.MOTORWAY -> "a motorway"
            else -> "a trunk road"
        }

        /**
         * Why [plan] gets no second search, or null when it may: a line (crow), a route the router did not plan on its own
         * graph (a server's, a restored one: no search figures), a joined route (layers or a join), a drive planned over
         * the long-drive overlay. The app adds its own (an end on a disc, a reroute never asks).
         */
        fun skip(plan: PlannedRoute): String? = when {
            plan.mode == TravelMode.CROW -> "crow"
            plan.join != null || plan.layers.isNotEmpty() -> "joined"
            plan.memory["overlayTiles"] != null -> "overlay"
            plan.memory["tiles"] == null || plan.expanded <= 0 -> "no-search"
            else -> null
        }

        /**
         * Looks for the closed road [chosen] avoided, on [router] (the router that planned it, or one over the same graphs):
         * the lifted search from the chosen route's own snapped ends, stopped at [chosen]'s settle count. [names] names a
         * road the graph leaves unnamed (T476's lookup). [clock] gives milliseconds for [Check.ms]. [budgetFactor] scales the
         * budget for a measurement (devtool's `--avoided-budget`); the card's finder keeps 1.
         */
        fun find(
            router: TileRouter, chosen: PlannedRoute, names: RoadNameLookup? = null, threshold: Double = THRESHOLD,
            clock: () -> Long = { 0L }, budgetFactor: Double = 1.0,
        ): Check {
            val t0 = clock()
            val budget = (chosen.expanded * budgetFactor).toInt()
            fun done(outcome: String, ratio: Double? = null, settled: Int = 0, avoided: Avoided? = null) =
                Check(outcome, avoided, ratio, settled, budget, clock() - t0, threshold)
            skip(chosen)?.let { return done("skipped-$it") }
            val lifted = router.lifted(budget, chosen.mode)
            val r = lifted.route(chosen.start.lat, chosen.start.lon, chosen.end.lat, chosen.end.lon, chosen.mode, SNAP_M, "Lifted")
            if (r !is RouteResult.Found) {
                val f = r as RouteResult.Failed
                return done(if (f.reason == RouteFailure.SEARCH_LIMIT) "budget" else "failed", settled = (f.details["expanded"] as? Number)?.toInt() ?: 0)
            }
            val p = r.plan
            val ratio = if (chosen.cost > 0) p.cost / chosen.cost else 1.0
            // The road with the most metres on it, its runs summed by name (unnamed runs by reason).
            val byRoad = p.closedRuns.groupBy { (it.name ?: "") + "|" + it.reason }
            val best = byRoad.values.maxByOrNull { runs -> runs.sumOf { it.metres } }
            val closedM = best?.sumOf { it.metres } ?: 0.0
            if (best == null || closedM < MIN_CLOSED_M) return done("open", ratio, p.expanded)
            if (ratio >= threshold) return done("above", ratio, p.expanded)
            val probe = best.maxByOrNull { it.longestStepM }!!
            val looked = if (probe.name == null) names?.let { runCatching { it.at(probe.lat, probe.lon, probe.bearingDeg, probe.wayClass) }.getOrNull() } else null
            val a = Avoided(
                probe.name ?: looked?.name, looked?.ref, probe.wayClass, probe.reason, closedM,
                chosen.distanceM - p.distanceM, chosen.cost - p.cost, ratio,
            )
            return done("found", ratio, p.expanded, a)
        }

        /** How far the lifted search's ends may snap from the chosen route's own snapped ends (they lie on its edges). */
        const val SNAP_M = 25.0

        private fun r1(v: Double) = (v * 10).roundToLong() / 10.0
        private fun r3(v: Double) = (v * 1000).roundToLong() / 1000.0
    }

    /**
     * One [find]: its [outcome] (`found`, `above` the [threshold], `open`: the lifted route uses no closed road, `budget`:
     * stopped at [budget] settles, `failed`, or `skipped-<why>` from [skip]), the [avoided] road when found, the cost
     * [ratio], the nodes it [settled], and [ms].
     */
    data class Check(
        val outcome: String, val avoided: Avoided?, val ratio: Double?, val settled: Int, val budget: Int, val ms: Long,
        val threshold: Double = THRESHOLD,
    ) {
        fun json(): Map<String, Any?> = linkedMapOf(
            "outcome" to outcome, "ratio" to ratio?.let(::r3), "threshold" to threshold, "settled" to settled, "budget" to budget, "ms" to ms,
            "avoided" to avoided?.json(),
        )
    }
}
