package io.github.jasondorjeshort.dystopo.routing

import io.github.jasondorjeshort.dystopo.gpx.ProfileSample
import io.github.jasondorjeshort.dystopo.gpx.TrackStats
import io.github.jasondorjeshort.dystopo.model.Route
import io.github.jasondorjeshort.dystopo.model.RoutePoint
import io.github.jasondorjeshort.dystopo.model.TrackPoint
import io.github.jasondorjeshort.dystopo.model.UuidGenerator
import io.github.jasondorjeshort.dystopo.render.ContourUnits
import io.github.jasondorjeshort.dystopo.render.UnitFormat
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/**
 * How the route is travelled; picks the [CostModel]. Hiking (and biking) first, [DRIVE] (T73) a full second mode
 * (ADR 0032): what drive does and does not do is said once, in [Router.DRIVE_NOTICE]. [CROW] (T108): a straight line
 * between the points ([Crow]), no graph and no trail; its line under the mode picker is [CROW_NOTICE]. T256: [label] is
 * the stored value (ADR 0033: `crow` stays `crow`), [display] the word people read ("Line" for crow).
 */
enum class TravelMode(val label: String, val display: String) {
    HIKE("hike", "Hike"), BIKE("bike", "Bike"), DRIVE("drive", "Drive"), CROW("crow", "Line");

    companion object {
        fun of(label: String?): TravelMode? = entries.firstOrNull { it.label == label?.lowercase() }

        /** The modes the pickers offer, in their order (the route card, the trip card, the server's message). */
        val labels: String get() = entries.dropLast(1).joinToString(", ") { it.label } + " or " + entries.last().label

        /**
         * T108 (ADR 0033 Decision 3): how a stored mode is named on a card: a known mode by its word in lower case
         * ([display]; T256: crow is "line"); a mode this build does not know (a newer Dystopo's, synced here) plainly as
         * itself, marked as unknown, never as hike.
         */
        fun labelOf(mode: String?): String = of(mode)?.display?.lowercase() ?: "${mode?.trim()?.ifEmpty { null } ?: "no mode"} (unknown mode)"

        /** T108: true for a mode this build can plan and edit; false for a newer Dystopo's (shown and followed, not edited). */
        fun known(mode: String?): Boolean = of(mode) != null

        /** T108: why a trip in a mode this build does not know is not edited here (it is shown and can be followed). */
        fun unknownModeMessage(mode: String?): String =
            "this route's mode \"${mode ?: ""}\" is from a newer Dystopo: update this app to edit it (it can still be shown and followed)"

        /** T108: the one line under the mode picker when crow is chosen. T256 (ADR 0031: listed): reworded for "Line". */
        const val CROW_NOTICE = "A Line route is the shortest line between the points, not a path to walk."
    }
}

/**
 * Edge cost for one [mode], in "equivalent flat metres":
 * `length x class weight x surface weight x difficulty weight + slope penalty`.
 *
 * Hike (T525, the bike-weights survey and the owner's Plan of 2026-12-14): paths and footways 1.0, tracks,
 * bridleways and steps 1.1, cycleways 1.2, minor roads 1.2, service roads and tertiary 1.3, secondary 1.45, primary
 * 1.6, trunk 1.8; surface does not matter; SAC grades from demanding mountain hiking up cost 1.2, 1.6, 2.5, 4; informal
 * 1.3 and poorly visible trails 1.5. Slope: each metre of ascent costs 8 m (Naismith: 600 m of climb is an hour, like
 * 5 km on the flat), plus extra on average grades over 25 % up and 15 % down. (Before T525: minor 1.6, service 1.4,
 * tertiary 2.5, secondary 4, primary 6, trunk closed.)
 *
 * Bike (T525): cycleways 0.9, minor roads 1.0, tertiary 1.05, tracks and service roads 1.1, secondary 1.15, trunk
 * 1.15, primary 1.3, paths 1.6, bridleways 1.8, footways 2.0, steps 25; unpaved 1.3; SAC 2 and up 1.5, 3 up 3, 4 up
 * 10. Slope: 12 m per metre of ascent, plus extra over 8 % up and 12 % down. (Before T525: tertiary 1.2, secondary
 * 1.6, primary 2.5, trunk closed.)
 *
 * The class weights are one table per mode ([classWeight]), the open-country value of each class, so a setting can
 * scale each class's excess over 1.0 in one place (T526: [busy], below). Motorways are closed to hike and bike; trunk roads are open
 * except where their country's default closes them to bikes and walkers ([TrunkAccess], read per edge at its `from`
 * node by [weight]); hike and bike close exactly the same edges, so both read the foot component labels
 * ([RoutingGraph.footComponent]). Private access costs 5x in both modes (passable, but only when nothing else goes).
 * Hike and bike ignore one-ways and motor access.
 *
 * Drive (T73): travel time, as metres at [DRIVE_REF_KMH]: `length x DRIVE_REF_KMH / speed`, with the
 * edge's tagged `maxspeed` (clamped to 5..[DRIVE_REF_KMH]) or the class speed ([driveSpeedKmh]:
 * motorway 105, trunk 85, primary 75, secondary 65, tertiary 55, minor 40, service 15 (T108; 20 before), track 15 km/h);
 * unpaved 1.25x. Paths, footways, cycleways, bridleways and steps are closed, so are lines whose
 * motor access is no or private; one-ways only the way they go ([allows]); `destination` roads only at
 * a route's ends (the router's destination zones). No slope penalty.
 *
 * T164: [pace], the user's own fitted curve for hike or bike ([PaceFit]; by default [PaceFits.active], which only the
 * phone sets, from its tracks), replaces Naismith and the fixed slope penalty when there is one: [timeS], [edgeTimeS]
 * and [pathTimeS] time the walk on the fitted curve, and [slopePenalty] becomes the fit's extra time over the flat
 * time, as equivalent flat metres at the fit's flat speed (never negative, so the A* heuristic stays admissible). The
 * class, surface and SAC weights are kept. [fitted] says which ("your pace" or the standard estimate).
 *
 * T284 (ADR 0063): a drive's [metric]: [DriveMetric.TIME] (the above) or [DriveMetric.FUEL], where an edge costs its fuel
 * ([FuelModel.edgeJ], direction-aware: ascent and descent swap) over [FuelModel.divisorJPerM], so a cost is "equivalent
 * metres at the most economical flat speed", the potential's factor is [FuelModel.minCostPerM] ([minWeight]) and a turn
 * costs its idle and the energy to regain speed ([turnCost]). Hike and bike ignore the metric. Under every metric a
 * route's time stays the sum of its edges' times ([edgeTimeS]) and its turn seconds; [fuelJ] prices any route's fuel
 * (its `fuelIndex`) with [fuel].
 *
 * T526: [busy], "Busy roads" ([BusyRoads]): the busy road classes' weights (trunk, primary, secondary, tertiary) on hike
 * and bike with their excess over 1.0 doubled (Avoid), as above (Balanced, the default) or halved (Prefer); every other
 * class keeps its weight, a closed class stays closed, so the same edges are usable, [minWeight] is unchanged and the A*
 * heuristic stays admissible. Drives ignore it. Under Avoid hike's trunk is 2.6 and bike's 1.3; under Prefer 1.4 and 1.075.
 *
 * T286: a drive on a bridge or in a tunnel climbs and descends only the straight grade between the edge's two ends
 * ([climbM], [dropM]), not the terrain under or over it, in its fuel, its `fuelIndex` and its reported ascent; least
 * time and quick do not read the climb.
 */
class CostModel(
    val mode: TravelMode,
    val pace: PaceFit? = PaceFits.active[mode]?.takeIf { it.mode == mode && mode in PaceFits.FITTED },
    /** T284: what a drive is optimised for (hike and bike: ignored). */
    val metric: DriveMetric = DriveMetric.TIME,
    /** T284: the car whose fuel [DriveMetric.FUEL] costs and [fuelJ] reports. */
    val fuel: FuelModel = FuelModel.DEFAULT,
    /**
     * T480: the mode's closures lifted ([Avoided]): for hike and bike motorways and the trunk roads of a closed country
     * (T525, [trunkClosed]) cost [LIFTED_WEIGHT] (an ordinary open road), for a drive the lines closed to cars by their access tag ([WayAttrs.MOTOR_NO]) cost as their
     * class; nothing else changes. [closedHere] says which edges the mode's own model closes.
     */
    val lift: Boolean = false,
    /** T526: how hike and bike weigh busy roads ([BusyRoads.scale] on [classWeight]); drives ignore it. */
    val busy: BusyRoads = BusyRoads.DEFAULT,
) {
    /** T284: true for a drive optimised for fuel. */
    val byFuel: Boolean get() = mode == TravelMode.DRIVE && metric == DriveMetric.FUEL

    /** T164: true when this model times routes on the user's fitted pace ([pace]). */
    val fitted: Boolean get() = pace != null

    fun classWeight(c: WayClass): Double = when (mode) {
        TravelMode.DRIVE -> driveSpeedKmh(c).let { if (it > 0) DRIVE_REF_KMH / it else Double.POSITIVE_INFINITY }
        TravelMode.HIKE, TravelMode.CROW -> busy.scale(c, when (c) { // T108: crow never searches the graph; hike's weights if asked; T526: busy
            WayClass.PATH, WayClass.FOOTWAY -> 1.0
            WayClass.TRACK, WayClass.BRIDLEWAY, WayClass.STEPS -> 1.1
            WayClass.CYCLEWAY -> 1.2
            WayClass.MINOR -> 1.2
            WayClass.SERVICE -> 1.3
            WayClass.TERTIARY -> 1.3
            WayClass.SECONDARY -> 1.45
            WayClass.PRIMARY -> 1.6
            WayClass.TRUNK -> 1.8 // T525: open, except in a closed country ([weight], [TrunkAccess])
            WayClass.MOTORWAY -> if (lift) LIFTED_WEIGHT else Double.POSITIVE_INFINITY
        })
        TravelMode.BIKE -> busy.scale(c, when (c) { // T526: busy
            WayClass.CYCLEWAY -> 0.9
            WayClass.MINOR -> 1.0
            WayClass.TERTIARY -> 1.05
            WayClass.TRACK, WayClass.SERVICE -> 1.1
            WayClass.SECONDARY -> 1.15
            WayClass.TRUNK -> 1.15 // T525: open, except in a closed country ([weight], [TrunkAccess])
            WayClass.PRIMARY -> 1.3
            WayClass.PATH -> 1.6
            WayClass.BRIDLEWAY -> 1.8
            WayClass.FOOTWAY -> 2.0
            WayClass.STEPS -> 25.0
            WayClass.MOTORWAY -> if (lift) LIFTED_WEIGHT else Double.POSITIVE_INFINITY
        })
    }

    /**
     * T525: whether edge [e] of [g] is a trunk road closed to this hike or bike model by its country's default
     * ([TrunkAccess], at the edge's `from` node, so the search, the builder's component labels and [closedHere] agree on
     * each edge); false for every other edge and for a drive.
     */
    fun trunkClosed(g: RoutingGraph, e: Int): Boolean =
        mode != TravelMode.DRIVE && g.wayClass(e) == WayClass.TRUNK &&
            g.edgeFrom[e].let { n -> TrunkAccess.closedAt(g.nodeLat[n] / 1e6, g.nodeLon[n] / 1e6) }

    fun surfaceWeight(s: Surface): Double = when {
        s != Surface.UNPAVED -> 1.0
        mode == TravelMode.BIKE -> 1.3
        mode == TravelMode.DRIVE -> 1.25
        else -> 1.0
    }

    fun sacWeight(sac: Int): Double = when (mode) {
        TravelMode.DRIVE -> 1.0
        TravelMode.HIKE, TravelMode.CROW -> when {
            sac <= 2 -> 1.0
            sac == 3 -> 1.2
            sac == 4 -> 1.6
            sac == 5 -> 2.5
            else -> 4.0
        }
        TravelMode.BIKE -> when {
            sac <= 1 -> 1.0
            sac == 2 -> 1.5
            sac == 3 -> 3.0
            else -> 10.0
        }
    }

    fun flagWeight(flags: Int): Double {
        if (mode == TravelMode.DRIVE) return if (flags and WayAttrs.MOTOR_NO != 0 && !lift) Double.POSITIVE_INFINITY else 1.0
        var w = 1.0
        if (flags and WayAttrs.PRIVATE != 0) w *= 5.0
        if (flags and WayAttrs.INFORMAL != 0) w *= if (mode == TravelMode.HIKE || mode == TravelMode.CROW) 1.3 else 1.5
        if (flags and WayAttrs.POOR_VISIBILITY != 0) w *= 1.5
        return w
    }

    /** The multiplier on edge [e]'s length; infinite when this mode may not use the edge at all. */
    fun weight(g: RoutingGraph, e: Int): Double {
        val c = if (mode == TravelMode.DRIVE) {
            val cls = g.wayClass(e)
            if (driveSpeedKmh(cls) <= 0) return Double.POSITIVE_INFINITY
            DRIVE_REF_KMH / speedKmh(g, e)
        } else if (trunkClosed(g, e)) {
            if (lift) LIFTED_WEIGHT else return Double.POSITIVE_INFINITY
        } else classWeight(g.wayClass(e))
        return c * surfaceWeight(g.surface(e)) * sacWeight(g.sac(e)) * flagWeight(g.flags(e))
    }

    /**
     * T480: why the mode's own model (not lifted) closes edge [e] by a closure [lift] lifts: `motorway` on hike and bike,
     * `trunk` there only in a closed country (T525, [trunkClosed]), `closed-to-cars` on a drive; null when the edge is not
     * closed that way (open, or closed by its class on a drive, which [lift] keeps closed).
     */
    fun closedHere(g: RoutingGraph, e: Int): String? = when (mode) {
        TravelMode.DRIVE -> if (g.flags(e) and WayAttrs.MOTOR_NO != 0 && driveSpeedKmh(g.wayClass(e)) > 0) CLOSED_TO_CARS else null
        else -> when (g.wayClass(e)) {
            WayClass.TRUNK -> if (trunkClosed(g, e)) "trunk" else null
            WayClass.MOTORWAY -> "motorway"
            else -> null
        }
    }

    /** Whether this mode may use edge [e] at all (in some direction): a finite [weight]. */
    fun usable(g: RoutingGraph, e: Int): Boolean = !weight(g, e).isInfinite()

    /**
     * Whether edge [e] may be travelled from its `from` node to its `to` node ([forward]) or back: drive
     * mode keeps to one-ways (T73); hiking and cycling go both ways.
     */
    fun allows(g: RoutingGraph, e: Int, forward: Boolean): Boolean {
        if (mode != TravelMode.DRIVE) return true
        val f = g.flags(e)
        return if (forward) f and WayAttrs.ONEWAY_REVERSE == 0 else f and WayAttrs.ONEWAY == 0
    }

    /** T73: the speed drive mode assumes on edge [e], km/h: its tagged limit, else the class speed. */
    fun speedKmh(g: RoutingGraph, e: Int): Double {
        val tagged = g.speedKmh(e)
        return if (tagged > 0) tagged.toDouble().coerceIn(5.0, DRIVE_REF_KMH) else driveSpeedKmh(g.wayClass(e))
    }

    /**
     * T73: seconds to drive [metres] of edge [e] ([speedKmh]; unpaved slower). T164: for hike and bike, the time over
     * that share of the edge travelled [forward] (from its `from` node) or back, with its share of the climb: on the
     * fitted curve with a [pace], else Naismith ([timeS]).
     */
    fun edgeTimeS(g: RoutingGraph, e: Int, metres: Double, forward: Boolean = true): Double {
        if (mode == TravelMode.DRIVE) return metres / (speedKmh(g, e) / 3.6) * surfaceWeight(g.surface(e))
        val len = g.edgeLength[e].toDouble()
        val part = if (len > 0) (metres / len).coerceIn(0.0, 1.0) else 0.0
        val up = (if (forward) g.edgeAscent[e] else g.edgeDescent[e]) * part
        val down = (if (forward) g.edgeDescent[e] else g.edgeAscent[e]) * part
        return timeS(metres, up, down)
    }

    /**
     * T281 (ADR 0062, ADR 0063): [seconds] spent at a junction (a turn, [TurnCost]) as search cost, the way an edge's
     * time is: drive costs are metres at [DRIVE_REF_KMH], so a second is that many metres. The one place the conversion
     * is made, so another drive metric can price a second its own way.
     */
    fun secondsCost(seconds: Double): Double = seconds * DRIVE_REF_KMH / 3.6

    /**
     * T284 (ADR 0063 Decision 4): a turn of [seconds] onto edge [outEdge] of [g] as search cost: [secondsCost] under time;
     * under fuel the turn's fuel ([FuelModel.turnJ]: idle over the seconds plus regaining the out-edge's speed, never
     * negative, nothing for a turn of no seconds) over [FuelModel.divisorJPerM].
     */
    fun turnCost(seconds: Double, g: RoutingGraph, outEdge: Int): Double =
        if (byFuel) turnFuelJ(seconds, g, outEdge) / fuel.divisorJPerM else secondsCost(seconds)

    /** T284: [FuelModel.turnJ] of a turn of [seconds] onto edge [outEdge] of [g] (at its drive speed, unpaved slower). */
    fun turnFuelJ(seconds: Double, g: RoutingGraph, outEdge: Int): Double = fuel.turnJ(seconds, driveMps(g, outEdge))

    /** T284: the speed a car drives edge [e] at, m/s: [speedKmh], slower on unpaved ([surfaceWeight]), as [edgeTimeS] times it. */
    fun driveMps(g: RoutingGraph, e: Int): Double = speedKmh(g, e) / 3.6 / surfaceWeight(g.surface(e))

    /**
     * T284: the fuel of [metres] of edge [e] with [up] of climb and [down] of descent ([FuelModel.edgeJ], timed by
     * [edgeTimeS], its class's unsteadiness and its surface factor), joules.
     */
    fun fuelJ(g: RoutingGraph, e: Int, metres: Double, up: Double, down: Double): Double =
        fuel.edgeJ(metres, edgeTimeS(g, e, metres), up, down, fuel.unsteadiness(g.wayClass(e)), fuel.surfaceFactor(g.surface(e)))

    /** T284: [fuelJ] of edge [e] from fraction [f0] to [f1] of its length (the direction of travel from the order). */
    fun fuelJ(g: RoutingGraph, e: Int, f0: Double, f1: Double): Double {
        val part = abs(f1 - f0)
        if (part == 0.0) return 0.0
        return fuelJ(g, e, g.edgeLength[e] * part, climbM(g, e, f0, f1), dropM(g, e, f0, f1))
    }

    /**
     * T286: the rise of edge [e] of [g] from its `from` node to its `to` node when a drive reads it on the straight grade:
     * a drive on a bridge or a tunnel ([RoutingGraph.brunnel]). NaN otherwise (or when a height is unknown), where the
     * stored [RoutingGraph.edgeAscent] and [RoutingGraph.edgeDescent] (the terrain sampled along the line at build) apply.
     * The stored figures of a tunnel climb the ground above it and those of a bridge descend into the valley it spans; a
     * road on a bridge or in a tunnel does neither. Hike and bike keep the stored figures.
     *
     * The straight grade runs between the marked line's two ends, its portals: a marked line is cut into several edges
     * wherever it crosses a z14 tile border of the pack (T89: a node of [RoutingGraph.nodeLevel] bridge or tunnel) or its
     * way is split, and every such inner node's height is the terrain's above it (the Mont Blanc tunnel is ten edges, its
     * inner nodes up to 3,517 m). So [portal] walks the marked chain from each end of [e] to the first node that an
     * unmarked edge touches, and [e] takes its length's share of the rise between those two heights. The walk stays in
     * [g] (one graph tile, or the whole graph): a chain cut at the tile's own border, or branching inside the bridge or
     * tunnel, ends there at the terrain's height, a known coarseness (rare: a z11 graph tile is about 13 km across here).
     */
    fun straightRise(g: RoutingGraph, e: Int): Double {
        if (mode != TravelMode.DRIVE || g.brunnel(e) == 0 || g.nodeEle.isEmpty()) return Double.NaN
        val back = portal(g, e, g.edgeFrom[e])
        val ahead = portal(g, e, g.edgeTo[e])
        val len = g.edgeLength[e].toDouble()
        val chain = back.second + len + ahead.second
        return if (chain > 0) (ahead.first - back.first) * len / chain else 0.0
    }

    /**
     * T286: walking the marked chain from node [v] away from edge [e] of [g]: the first node an unmarked edge touches (a
     * portal), else where the chain ends or branches; its height and the metres walked to it. Edges of no length (a
     * level's join at a cut) are passed over.
     */
    private fun portal(g: RoutingGraph, e: Int, v: Int): Pair<Double, Double> {
        val adjStart = g.adjStart
        val adjEdge = g.adjEdge
        var node = v
        var prev = e
        var walked = 0.0
        var steps = 0
        while (steps++ < MAX_PORTAL_STEPS) {
            var next = -1
            var nextCount = 0
            var open = false
            for (i in adjStart[node] until adjStart[node + 1]) {
                val e2 = adjEdge[i] shr 1
                if (e2 == prev || g.edgeLength[e2] <= 0f) continue
                if (g.brunnel(e2) == 0) { open = true; break }
                next = e2
                nextCount++
            }
            if (open || nextCount != 1) break
            walked += g.edgeLength[next]
            node = if (g.edgeFrom[next] == node) g.edgeTo[next] else g.edgeFrom[next]
            prev = next
            if (node == v) break
        }
        return g.nodeEle[node].toDouble() to walked
    }

    /**
     * T286: the climb of edge [e] of [g] travelled from fraction [f0] to [f1] of its length: the stored ascent (or descent,
     * travelled back) in proportion, or for a drive on a bridge or tunnel the rise from end to end on the straight grade
     * ([straightRise]) when positive. Every drive cost, its `fuelIndex` and its reported ascent read it.
     */
    fun climbM(g: RoutingGraph, e: Int, f0: Double, f1: Double): Double {
        val r = straightRise(g, e)
        if (!r.isNaN()) return max(0.0, r * (f1 - f0))
        return (if (f1 > f0) g.edgeAscent[e] else g.edgeDescent[e]) * abs(f1 - f0)
    }

    /** T286: the descent of edge [e] of [g] from fraction [f0] to [f1], as [climbM] reads the climb. */
    fun dropM(g: RoutingGraph, e: Int, f0: Double, f1: Double): Double {
        val r = straightRise(g, e)
        if (!r.isNaN()) return max(0.0, -r * (f1 - f0))
        return (if (f1 > f0) g.edgeDescent[e] else g.edgeAscent[e]) * abs(f1 - f0)
    }

    /**
     * The search cost of edge [e] of [g] from fraction [f0] to [f1] of its length (T284: moved here from the router, which
     * calls it for base pieces): infinite where this mode may not go that way; else `length x weight + slope penalty`,
     * or under fuel the part's fuel over [FuelModel.divisorJPerM].
     */
    fun partCost(g: RoutingGraph, e: Int, f0: Double, f1: Double): Double {
        val part = abs(f1 - f0)
        if (part == 0.0) return 0.0
        val fwd = f1 > f0
        if (!allows(g, e, fwd)) return Double.POSITIVE_INFINITY
        val w = weight(g, e)
        if (w.isInfinite()) return Double.POSITIVE_INFINITY
        val len = g.edgeLength[e] * part
        val up = climbM(g, e, f0, f1)
        val down = dropM(g, e, f0, f1)
        if (byFuel) return fuelJ(g, e, len, up, down) / fuel.divisorJPerM
        return len * w + slopePenalty(len, up, down)
    }

    /**
     * The smallest [weight] any edge can have: the A* heuristic's factor (keeps it admissible). T284: under fuel the least
     * cost per metre ([FuelModel.minCostPerM]). T526: read from the scaled table, so every [busy] level keeps it a floor
     * (no level moves a weight of 1.0 or less, nor any class but the busy roads, whose weights stay over 1.0).
     */
    val minWeight: Double get() = if (byFuel) fuel.minCostPerM else if (mode == TravelMode.DRIVE) 1.0 else WayClass.entries.minOf { classWeight(it) }

    /** Penalty in equivalent metres for climbing [ascentM] and descending [descentM] over [lengthM]. */
    fun slopePenalty(lengthM: Double, ascentM: Double, descentM: Double): Double {
        if (lengthM <= 0) return 0.0
        val up = ascentM / lengthM
        val down = descentM / lengthM
        pace?.let { p -> return ((p.timeS(lengthM, ascentM, descentM) - lengthM / p.flatMps) * p.flatMps).coerceAtLeast(0.0) } // T164
        return when (mode) {
            TravelMode.HIKE, TravelMode.CROW -> 8 * ascentM + ascentM * max(0.0, up - 0.25) * 20 + descentM * max(0.0, down - 0.15) * 10
            TravelMode.BIKE -> 12 * ascentM + ascentM * max(0.0, up - 0.08) * 80 + descentM * max(0.0, down - 0.12) * 30
            TravelMode.DRIVE -> 0.0
        }
    }

    /**
     * Moving time in seconds from distance and ascent alone (the trip summary's model, [RouteSummary]).
     * Hike: Naismith's rule, 5 km/h plus an hour per 600 m of ascent. Bike: 16 km/h plus an hour per
     * 500 m of ascent (a touring pace; descents are not credited). Drive: [DRIVE_SUMMARY_KMH], used only
     * for a drive leg without a router time (straight or imported; T89): a routed drive leg keeps the
     * router's own sum of each road's time ([edgeTimeS]) and the summary adds those up. Crow (T108): Naismith over the
     * straight line, a lower bound for anyone walking it (a crow route is not a path to walk). T164: with a [pace],
     * Naismith's form with the fit's flat pace and climb rate ([PaceFit.timeS]).
     */
    fun timeS(distanceM: Double, ascentM: Double): Double = pace?.timeS(distanceM, ascentM) ?: when (mode) {
        TravelMode.HIKE, TravelMode.CROW -> distanceM / 5000.0 * 3600 + ascentM / 600.0 * 3600
        TravelMode.BIKE -> distanceM / 16000.0 * 3600 + ascentM / 500.0 * 3600
        TravelMode.DRIVE -> distanceM / (DRIVE_SUMMARY_KMH * 1000.0) * 3600
    }

    /**
     * T164: [timeS] when the descent is known too: on the fitted curve ([PaceFit.timeS], climbing and descending parts
     * at the stretch's mean grade) with a [pace]; Naismith ignores descent, so without one this is [timeS].
     */
    fun timeS(distanceM: Double, ascentM: Double, descentM: Double): Double =
        pace?.timeS(distanceM, ascentM.coerceAtLeast(0.0), descentM.coerceAtLeast(0.0)) ?: timeS(distanceM, ascentM)

    /**
     * T164: the time along a line with heights ([points]), as the trip summary and the router report it: on the fitted
     * curve piece by piece ([PaceFit.pathTimeS], the pieces the fit was measured on) with a [pace]; else [timeS] of
     * [distanceM] and [ascentM] (the caller's own measure of the line, so routes without a fit keep their numbers).
     */
    fun pathTimeS(points: List<TrackPoint>, distanceM: Double, ascentM: Double): Double =
        pace?.takeIf { points.size >= 2 }?.pathTimeS(points) ?: timeS(distanceM, ascentM)

    companion object {
        /** Drive costs are metres at this speed; also the largest speed drive mode assumes. */
        const val DRIVE_REF_KMH = 130.0

        /** The average speed a drive route's summary assumes on legs the router did not plan (straight or imported; T89). */
        const val DRIVE_SUMMARY_KMH = 45.0

        /** T286: the most edges [straightRise]'s walk to a bridge's or tunnel's portal takes (the Mont Blanc tunnel: ten). */
        const val MAX_PORTAL_STEPS = 64

        /** T480: what a lifted closure costs on hike and bike ([lift]): an ordinary open road's weight. */
        const val LIFTED_WEIGHT = 1.0

        /** T480: [closedHere]'s reason for a line closed to cars by its access tag. */
        const val CLOSED_TO_CARS = "closed-to-cars"

        /** T73: the speed drive mode assumes on an untagged line of class [c], km/h; 0 when cars may not use it. */
        fun driveSpeedKmh(c: WayClass): Double = when (c) {
            WayClass.MOTORWAY -> 105.0
            WayClass.TRUNK -> 85.0
            WayClass.PRIMARY -> 75.0
            WayClass.SECONDARY -> 65.0
            WayClass.TERTIARY -> 55.0
            WayClass.MINOR -> 40.0
            // T108: 15, not 20: at 20 a parking lot inside a hairpin (Sunrise Point on Sunrise Park Road: 73 m of lot
            // against 205 m of road, both 13 s) was as fast as the road and the drive cut through it; parking aisles and
            // driveways are slower than 20 (the packs do not say which service road is one).
            WayClass.SERVICE -> 15.0
            WayClass.TRACK -> 15.0
            WayClass.PATH, WayClass.FOOTWAY, WayClass.CYCLEWAY, WayClass.BRIDLEWAY, WayClass.STEPS -> 0.0
        }
    }
}

/** Why no route was found. */
enum class RouteFailure(val code: String) {
    EMPTY_GRAPH("empty_graph"),
    START_OFF_NETWORK("start_off_network"),
    END_OFF_NETWORK("end_off_network"),
    NOT_CONNECTED("not_connected"),
    /** T73: drive mode on a pack built before its road data (one-ways, motor access, speed limits). */
    DRIVE_UNSUPPORTED("drive_unsupported"),
    /** T77: the server a [RemoteRouter] asked did not answer or could not plan. */
    REMOTE_UNAVAILABLE("remote_unavailable"),
    /** T89: the search settled [TileRouter.maxSettled] nodes without finding a route (a budget, not proof there is none). */
    SEARCH_LIMIT("search_limit"),
    /**
     * T435 (ADR 0073): the ends lie on different detailed maps and the phone holds no major-roads layer (B) to join them
     * (the card's "Long routes need the major roads between here and there"; T448 words it).
     */
    ROADS_MISSING("roads_missing"),
}

/**
 * T435 (ADR 0073, Navigation on B): the layer a stretch of a route was planned on. [DETAIL] is layer A (a pack's graph, an
 * area's or an end disc: full detail, one-ways kept); [ROADS] is layer B (the z7 major roads: approximate, undirected);
 * [CONNECTOR] a join's short hop between them (at most [JoinedRouter.CONNECTOR_M]); [EDGE] a map-edge transition's
 * connector, from where a secondary-or-larger road leaves a map's held tiles to B (at most [JoinedRouter.EDGE_CONNECTOR_M]);
 * [STRAIGHT] the named fallback, a
 * straight line from a detailed map to the nearest major road (up to [JoinedRouter.STRAIGHT_MAX_M]). [key] is what JSON
 * and saved trips carry.
 */
enum class RouteLayer(val key: String) {
    DETAIL("a"),
    ROADS("b"),
    CONNECTOR("connector"),
    /** The coordinator's ruling on ADR 0073's 2a trigger: a connector of up to 5 km from where a road leaves a map to B. */
    EDGE("edge"),
    STRAIGHT("straight");

    /** Whether this stretch is approximate (drawn dashed; T448): anything but [DETAIL]. */
    val approximate: Boolean get() = this != DETAIL

    companion object {
        fun of(key: String?): RouteLayer? = entries.firstOrNull { it.key == key }
    }
}

/**
 * T435: a run of a route's points on one [layer]: points [first] to [last] of [PlannedRoute.route] inclusive (a span's last
 * point is the next span's first), [distanceM] along them. A route's spans cover its points in order.
 */
data class LayerSpan(val layer: RouteLayer, val first: Int, val last: Int, val distanceM: Double) {
    fun json(): Map<String, Any?> = linkedMapOf("layer" to layer.key, "first" to first, "last" to last, "distanceM" to PlannedRoute.r1(distanceM))
}

/** A route found by [Router]: the [Route] (T24 model) and its numbers. */
data class PlannedRoute(
    val route: Route,
    val mode: TravelMode,
    /** Along the route's points (as T24's stats measure it). */
    val distanceM: Double,
    /** From the graph's DEM samples along each edge; null when the graph has no elevation. */
    val ascentM: Double?,
    val descentM: Double?,
    /** [CostModel.timeS]: Naismith for hiking; for driving the sum of each road's time ([CostModel.edgeTimeS]). */
    val timeS: Double,
    /** T24's profile sampling ([TrackStats.profile]) of the route's points. */
    val profile: List<ProfileSample>,
    val cost: Double,
    val edges: Int,
    val start: EdgeSnap,
    val end: EdgeSnap,
    /** Nodes A* settled. */
    val expanded: Int,
    val metersByClass: Map<WayClass, Double>,
    /**
     * T49: the named ways along the route in travel order, consecutive edges of one name merged, with the
     * metres on each (stretches under [Router.MIN_VIA_M] left out; T87: on hike and bike routes, roads under
     * [Router.MIN_VIA_ROAD_M]): the trails a route follows.
     */
    val via: List<Pair<String, Double>> = emptyList(),
    /**
     * T76: what the search held: `tiles` (graph tiles it read), `graphBytes` ([RoutingGraph.approxBytes]
     * of those tiles), `searchBytes` and `searchNodes` (its own per-node arrays).
     */
    val memory: Map<String, Any?> = emptyMap(),
    /** T102: the turn directions along [route]'s points ([Directions]); empty when the router has no graph to read them from. */
    val instructions: List<Instruction> = emptyList(),
    /** T164: the user's fitted pace [timeS] came from ([CostModel.pace]); null for the standard estimate. */
    val pace: PaceFit? = null,
    /**
     * T276: of [metersByClass], the metres on ways that carry an OSM `sac_scale` grade (a hiking trail, whatever its class:
     * the paved trails at Paradise are footways); read by [TripKinds.guess]. Empty when the router knows no grades.
     */
    val gradedMetersByClass: Map<WayClass, Double> = emptyMap(),
    /**
     * T282 (ADR 0062 Decision 7): on a drive planned on the drive search, the turns it paid for (those of more than zero
     * seconds) and their seconds, which [timeS] includes; null on hike, bike and crow routes and on a drive planned on
     * the node search (Quicker planning).
     */
    val turns: Int? = null,
    val turnCostS: Double? = null,
    /** T284 (ADR 0063): on a drive, the metric its [cost] is in (Quicker planning: time); null on hike, bike and crow. */
    val metric: DriveMetric? = null,
    /**
     * T284 (ADR 0063 Decision 7): on a drive, its fuel in the model's joules ([CostModel.fuelJ] of every edge plus the fuel
     * of the turns it paid for), whatever it was planned for: for comparing routes only, never shown as litres. A drive on
     * the node search (Quicker planning) counts its edges only, as its time counts no turns. Null off drive routes.
     */
    val fuelIndex: Double? = null,
    /**
     * T290: on a drive planned by a router that keeps them ([TileRouter.keepTrace]), what [TileRouter.price] needs to
     * price it edge by edge and turn by turn; null otherwise (by default, a restored or a server's plan). Not in [json].
     */
    val trace: RouteTrace? = null,
    /**
     * T435 (ADR 0073): the layer of each stretch of [route]'s points, in order ([LayerSpan]); empty for a route planned on
     * one detailed map alone (every point [RouteLayer.DETAIL]), which is every route but a joined one.
     */
    val layers: List<LayerSpan> = emptyList(),
    /** T435: how a joined route ([JoinedRouter]) crossed between its layers; null for any other route. */
    val join: RouteJoin? = null,
    /** T480: the closed road a much cheaper route of the same ends would use ([Avoided.find]); null when none was found or none was asked. */
    val avoided: Avoided? = null,
    /** T480: on a plan with the mode's closures lifted ([CostModel.lift]), the closed stretches it used, in travel order. Not in [json]. */
    val closedRuns: List<ClosedRun> = emptyList(),
    /**
     * T502: the trails' `sac_scale` grades, poor visibility and informal metres along the route, and their stretches in route
     * order ([TrailGrades], from the step loop); [TrailGrades.NONE] on a drive, a line, a server's or a restored route.
     */
    val grades: TrailGrades = TrailGrades.NONE,
    /**
     * T526: on a hike or bike route, the Busy roads level it was planned under ([CostModel.busy]; a server's plan: the level
     * its reply names, null from a server before T526); null on a drive, a line and a restored route.
     */
    val busy: BusyRoads? = null,
) {
    /** T435: the layer of point [i] of [route] (a point shared by two spans reads as the later one's). */
    fun layerAt(i: Int): RouteLayer = layers.lastOrNull { i >= it.first && i <= it.last }?.layer ?: RouteLayer.DETAIL

    /** T435: metres on each layer (empty for a route on one detailed map). */
    val metersByLayer: Map<RouteLayer, Double> get() = layers.groupBy { it.layer }.mapValues { (_, l) -> l.sumOf { it.distanceM } }

    fun json(profileSamples: Boolean = true): Map<String, Any?> = linkedMapOf(
        "id" to route.id, "name" to route.name, "mode" to mode.label,
        "distanceM" to r1(distanceM), "ascentM" to ascentM?.let(::r1), "descentM" to descentM?.let(::r1),
        "timeS" to timeS.roundToLong(), "time" to hm(timeS),
        "points" to route.points.size, "edges" to edges, "expanded" to expanded, "cost" to r1(cost),
        "metric" to metric?.key, // T284: what cost is in (drive routes; null otherwise)
        "start" to snapJson(start), "end" to snapJson(end),
        "metersByClass" to metersByClass.entries.sortedByDescending { it.value }.associate { it.key.label to r1(it.value) },
        "gradedMetersByClass" to gradedMetersByClass.entries.sortedByDescending { it.value }.associate { it.key.label to r1(it.value) }, // T276
        "via" to via.map { (n, m) -> linkedMapOf("name" to n, "distanceM" to r1(m)) }, // T49: trail names
        "bearingDeg" to if (mode == TravelMode.CROW && route.points.size >= 2) route.points.let { Crow.bearingDeg(it.first().lat, it.first().lon, it.last().lat, it.last().lon) } else null, // T108
        "memory" to memory.ifEmpty { null }, // T76
        "instructions" to Directions.cued(instructions).map { it.json(mode) }, // T102; T116: texts with the default level's "then" cues
        "profile" to if (profileSamples) profile.map { listOf(r1(it.distanceM), it.eleM?.let(::r1)) } else null,
    ).also { m ->
        pace?.let { m["pace"] = it.json() } // T164: only when the time is the user's own
        if (turnCostS != null) { m["turns"] = turns; m["turnCostS"] = r1(turnCostS) } // T282: drive routes on the drive search only
        if (metric == null) m.remove("metric")
        fuelIndex?.let { m["fuelIndex"] = it.roundToLong() } // T284: drive routes, joules of the model's car
        if (layers.isNotEmpty()) { // T435: a joined route's layers
            m["layers"] = layers.map { it.json() }
            m["metersByLayer"] = metersByLayer.entries.associate { it.key.key to r1(it.value) }
        }
        join?.let { m["join"] = it.json() }
        avoided?.let { m["avoided"] = it.json() } // T480
        if (mode == TravelMode.HIKE || mode == TravelMode.BIKE) m["grades"] = grades.json() // T502: on foot and on a bike
        busy?.let { m["busy"] = it.key } // T526: the Busy roads level a hike or bike plan was made under
    }

    companion object {
        fun r1(v: Double) = (v * 10).roundToLong() / 10.0
        fun hm(s: Double): String {
            val m = (s / 60).roundToInt()
            return "${m / 60}:${(m % 60).toString().padStart(2, '0')}"
        }

        fun snapJson(s: EdgeSnap): Map<String, Any?> = linkedMapOf(
            "lat" to (s.lat * 1e6).roundToLong() / 1e6, "lon" to (s.lon * 1e6).roundToLong() / 1e6,
            "distanceM" to r1(s.distanceM), "edge" to s.edge,
        )
    }
}

sealed class RouteResult {
    data class Found(val plan: PlannedRoute) : RouteResult()

    data class Failed(val reason: RouteFailure, val message: String, val details: Map<String, Any?> = emptyMap()) : RouteResult() {
        fun json(): Map<String, Any?> = linkedMapOf("error" to reason.code, "message" to message) + details
    }
}


/**
 * T578b: where a route that finds no way stops: of the part of the network searched whole, the start's ([fromStart]) or the
 * end's, the node nearest the [other] end.
 */
internal class StopPlace(private val fromStart: Boolean, private val other: EdgeSnap) {
    private var graph: RoutingGraph? = null
    private var node = -1
    var distanceM = Double.POSITIVE_INFINITY
        private set

    fun offer(g: RoutingGraph, n: Int) {
        val m = TrackStats.distanceM(g.nodeLat[n] / 1e6, g.nodeLon[n] / 1e6, other.lat, other.lon)
        if (m < distanceM) { distanceM = m; graph = g; node = n }
    }

    /** The name of a road or trail there, null when it has none. */
    fun road(): String? = graph?.let { g -> (g.adjStart[node] until g.adjStart[node + 1]).firstNotNullOfOrNull { g.name(g.adjEdge[it] shr 1) } }

    /** For [RouteResult.Failed.details]: the place, its road, how far the other end is from it, and whose part it is. */
    fun details(): Map<String, Any?> = graph?.let { g ->
        linkedMapOf("stopLat" to g.nodeLat[node] / 1e6, "stopLon" to g.nodeLon[node] / 1e6, "stopRoad" to road(), "stopM" to PlannedRoute.r1(distanceM), "stopSide" to if (fromStart) "start" else "end")
    }.orEmpty()
}

/**
 * Plans routes (T45; an interface since T76, PLANNING › Routing). [TileRouter] is the offline
 * implementation, A* over graph tiles; a remote router or a hierarchy for long routes (T77) is
 * another implementation of the same two calls. `Router(graph)` routes on one in-memory graph.
 */
interface Router {
    /**
     * A route from ([fromLat], [fromLon]) to ([toLat], [toLon]) in [mode]. Both ends snap onto the
     * nearest line within [maxSnapM]; the route starts and ends at those snapped points, mid-edge.
     */
    fun route(
        fromLat: Double, fromLon: Double, toLat: Double, toLon: Double,
        mode: TravelMode = TravelMode.HIKE,
        maxSnapM: Double = DEFAULT_SNAP_M,
        name: String = "Route",
        ids: UuidGenerator = UuidGenerator(),
    ): RouteResult

    /** The nearest point on any line within [maxDistanceM], with the line's name and class; null when none is that close. */
    fun nearest(lat: Double, lon: Double, maxDistanceM: Double): EdgeSnap?

    /** [nearest] among the lines [mode] may use (T73: drive mode only roads open to cars, in graphs with the road data). */
    fun nearest(lat: Double, lon: Double, maxDistanceM: Double, mode: TravelMode): EdgeSnap? = nearest(lat, lon, maxDistanceM)

    /** T102: the graph's junctions, for turn directions along any line on it ([Directions]); null without a graph (a remote router). */
    val junctions: JunctionSource? get() = null

    companion object {
        /** How far a tapped point may be from the nearest trail or road. */
        const val DEFAULT_SNAP_M = 300.0
        /** T89: the default settle budget of one search ([TileRouter.maxSettled]; the statewide 570 km drive in full settled 0.5 to 1.2 million). */
        const val DEFAULT_MAX_SETTLED = 1_500_000
        /**
         * T281 (ADR 0062 Decision 6): a drive search ([DriveSearch]) settles directed-edge states, not junctions; its limit is
         * [TileRouter.maxSettled] times this: the directed drive edges per drive node measured on the public packs (`devtool
         * route build`'s `driveStates`: 1.99 on rainier, 2.01 on montblanc), rounded up to the next half for denser
         * networks. On the phone's 600,000 that is 1.5 million states, about 44 MB at 26 bytes a state and 8 a node
         * (the node search's 42 bytes a junction made it 25 MB).
         */
        const val DRIVE_STATES_PER_JUNCTION = 2.5
        /** How far an off-network failure looks for the nearest line, to say how far it is. */
        const val FAR_SEARCH_M = 10_000.0
        const val PROFILE_SAMPLES = 100
        /** T49: named stretches shorter than this are left out of [PlannedRoute.via] (a crossing, a junction stub). */
        const val MIN_VIA_M = 30.0
        /**
         * T87: on a hike or bike route a named road (service and up) needs this much to be in [PlannedRoute.via]: a
         * trail that crosses or briefly follows a road (a parking lot access, a bridge on the park road) does not
         * make the road one of the trails the route follows. Drive routes keep [MIN_VIA_M].
         */
        const val MIN_VIA_ROAD_M = 100.0

        /**
         * What drive mode does and does not do, in one sentence and one place (ADR 0032): the route card, the trip card,
         * the browser's trip card (the server's `notice`) and every drive route's description say this.
         */
        const val DRIVE_NOTICE = "Drive routes are planned offline from the roads in the maps, with their one-way streets " +
            "and speed limits; they do not know turn restrictions, traffic or seasonal closures."

        fun km(m: Double) = (m / 100).roundToLong() / 10.0
    }
}

/**
 * T282 (ADR 0063 Decision 1): how a drive is planned, one choice: the phone's "Plan drives for" (a synced setting),
 * devtool `route --prefer` and the server's `prefer=`, each stored or sent as [key]. [TIME] (the default) is the drive
 * search with its turn seconds ([DriveSearch], [TurnTable.DRIVE]); [QUICK] the node search, blind to turns
 * ([TileRouter.driveTurns] off; T281's `--no-turns` and `turns=0` are its aliases). A key this build does not know
 * reads as [DEFAULT] ([read]). T284: [FUEL], least fuel ([metric]); T285: the phone's third value.
 */
enum class DrivePreference(val key: String, val turns: Boolean, val metric: DriveMetric = DriveMetric.TIME) {
    TIME("time", true),
    QUICK("quick", false),
    /** T284 (ADR 0063): least fuel, on the drive search with [DriveMetric.FUEL]; there is no quick form of it. */
    FUEL("fuel", true, DriveMetric.FUEL);

    companion object {
        val DEFAULT = TIME

        /** The preference named [key] (any case, trimmed), or null for one this build does not know. */
        fun of(key: String?): DrivePreference? = key?.trim()?.lowercase()?.let { k -> entries.firstOrNull { it.key == k } }

        /** [of], with an unknown or missing key read as [DEFAULT]. */
        fun read(key: String?): DrivePreference = of(key) ?: DEFAULT
    }
}

/**
 * T526 (idea 2026-12-10, its Plan item 3; the survey's "Avoid busy roads"; ADR 0044: practice splits, so a setting): "Busy
 * roads" for hike and bike, one choice: the phone's synced setting (`busyRoads`), devtool `route --busy` and the server's
 * `busy=`, each stored or sent as [key]. [BALANCED] (the default) plans on T525's weights; [AVOID] doubles the excess over
 * 1.0 of each busy road class ([ROADS]: trunk, primary, secondary, tertiary) and [PREFER] halves it ([scale], read by
 * [CostModel.classWeight]). Nothing opens or closes, and every other class keeps its weight: scaled too, bike's footway
 * (2.0), path and steps would move the other way (Prefer took a ride from the road onto 6.4 km of footway at Paradise, Avoid
 * onto the road), so the setting would read backwards. The heuristic's floor ([CostModel.minWeight]) holds under every
 * level. A key this build does not know reads as [DEFAULT] ([read]); drives ignore it.
 */
enum class BusyRoads(val key: String, val excess: Double) {
    AVOID("avoid", 2.0),
    BALANCED("balanced", 1.0),
    PREFER("prefer", 0.5);

    /**
     * Class [c]'s weight [w] under this level: a busy road's ([ROADS]) with its excess over 1.0 times [excess]; any other
     * class's, a weight of 1.0 or less, or a closed (infinite) one, unchanged.
     */
    fun scale(c: WayClass, w: Double): Double = if (c in ROADS && w > 1.0 && w.isFinite()) 1.0 + (w - 1.0) * excess else w

    companion object {
        val DEFAULT = BALANCED

        /** The busy road classes the levels scale (motorways are closed to hike and bike; minor and service roads are quiet). */
        val ROADS: Set<WayClass> = setOf(WayClass.TRUNK, WayClass.PRIMARY, WayClass.SECONDARY, WayClass.TERTIARY)

        /** The level named [key] (any case, trimmed), or null for one this build does not know. */
        fun of(key: String?): BusyRoads? = key?.trim()?.lowercase()?.let { k -> entries.firstOrNull { it.key == k } }

        /** [of], with an unknown or missing key read as [DEFAULT]. */
        fun read(key: String?): BusyRoads = of(key) ?: DEFAULT
    }
}

/** A [TileRouter] over one in-memory graph (no tiles): tests, tools, and the T60 editor's single-graph callers. */
fun Router(graph: RoutingGraph): Router = TileRouter(WholeGraph(graph))

/**
 * Bidirectional A* over graph tiles (T76; T45's unidirectional A* before). Tiles come from [tiles]
 * as the search reaches them, so a route reads only the tiles around it, and boundary nodes join
 * the pieces of neighbouring tiles and of other packs ([GraphPiece.twin]), so a route crosses pack
 * borders.
 *
 * Both searches run on the same reduced edge costs: with h_t(v) the great-circle distance to the end
 * and h_s(v) from the start, both times the cost model's smallest weight, the forward search keys a
 * node by d_f(v) + p(v) and the backward one by d_r(v) - p(v), where p = (h_t - h_s) / 2 (the
 * average potentials of Goldberg and Harrelson, consistent for both). The search stops once the two
 * smallest keys add up to the best start-to-end cost found, so the route is optimal for the
 * [CostModel], like the unidirectional search was. Costs are direction aware (ascent one way is
 * descent the other); the backward search prices each edge in the direction of travel. Ends on
 * separate networks fail before any search when the graph's component summary tells them apart
 * (T89: [RoutingGraph.footComponent]; conclusive within one graph file, and across files when either
 * end's part of the network stays inside its pack); otherwise when either search runs out of nodes,
 * which takes as long as the smaller of the two networks.
 *
 * T281 (ADR 0062): a drive runs on [DriveSearch] instead, the same scheme over directed-edge states so it can price its
 * turns ([turns]); [driveTurns] off keeps a drive on this node search.
 */
class TileRouter(
    val tiles: GraphPieces,
    /** T77: the long-drive overlay; drives of [DriveOverlay.MIN_DISTANCE_M] or more search it between their end areas. */
    val overlay: DriveOverlay? = null,
    /**
     * T89: a search (the overlay's and the full fallback alike) that settles this many nodes stops and fails with
     * [RouteFailure.SEARCH_LIMIT], so an unreachable or very long route costs a bounded amount of time and memory
     * (about 42 bytes of search state per node: 1.5 million nodes is about 63 MB). T281: a drive search on edge states
     * stops at this times [Router.DRIVE_STATES_PER_JUNCTION] states (26 bytes each, plus 8 per node of the pieces it
     * touches), with the same message.
     */
    val maxSettled: Int = Router.DEFAULT_MAX_SETTLED,
    /**
     * T102 (from T101): the units of the distances and heights written into route descriptions and failure messages
     * ([UnitFormat]); the phone passes the units preference, the server and the devtool keep metres. The numbers in
     * the results and the failures' details stay metres.
     */
    val units: ContourUnits = ContourUnits.METERS,
    /**
     * T281 (ADR 0062): whether a drive pays for its turns, on the drive search ([DriveSearch]); off, a drive is planned on
     * the node search, faster and blind to turns (the owner, 2026-11-14: "the fastest search should remain an option").
     * Hike and bike always use the node search. T282: [DrivePreference.QUICK] ("Quicker planning"). Through the
     * [overlay] the node search pays the cells' shortcut costs, which hold the turns inside each far cell (the cells are
     * built once, with [TurnTable.DRIVE], not a second time without turns), so a quick drive of
     * [DriveOverlay.MIN_DISTANCE_M] or more pays the turns in its far cells and none near its ends: its cost lies between
     * the node search's and the drive search's in full, and its time (edges only) does not show them. Accepted (T282).
     */
    val driveTurns: Boolean = true,
    /**
     * T281: the turn function of the drive search ([TurnTable.DRIVE] by default; tests pass their own table). T283: its
     * side, when not given, is looked up per search at the route's start ([TurnCost.at]).
     */
    val turns: TurnCost = TurnCost(),
    /** T281: drives whose ends are at least this far apart (great circle) go through the [overlay] ([DriveOverlay.MIN_DISTANCE_M] by default). */
    val minDistanceM: Double = DriveOverlay.MIN_DISTANCE_M,
    /**
     * T284 (ADR 0063): what a drive is optimised for ([DrivePreference.metric]): least time, or least fuel on the drive
     * search with fuel costs, fuel turn costs and the [overlay]'s fuel cells. A constructor property, so the [Router]
     * interface is unchanged; there is no quick form of least fuel ([driveTurns] must stay on).
     */
    val metric: DriveMetric = DriveMetric.TIME,
    /**
     * T290: whether a drive's plan keeps its steps ([PlannedRoute.trace]) so [price] can give its cost table later. Off by
     * default: a plan that does not ask pays nothing (devtool's `--breakdown` and the phone's debug build turn it on).
     */
    val keepTrace: Boolean = false,
    /**
     * T476: where a plan's turn directions find the names the graph lacks ([RoadNames] over the held vector tiles): asked
     * once per plan, so each route (a reroute too) gets its own lookup and its own bound on tile reads; null: the graph's
     * names alone.
     */
    val roadNames: (() -> RoadNameLookup?)? = null,
    /**
     * T480: plan with the mode's closures lifted ([CostModel.lift]) and [maxSettled] a hard stop (a search past it fails with
     * [RouteFailure.SEARCH_LIMIT] even with a route in hand), as [Avoided.find]'s second search does ([lifted]).
     */
    val liftClosures: Boolean = false,
    /**
     * T526: how a hike or bike plan weighs busy roads ([CostModel.busy]), passed to its cost model as [metric] is: [route],
     * a loop's legs ([leg], [LoopPlanner]) and the avoided-road check's search ([lifted]). Drives ignore it.
     */
    val busy: BusyRoads = BusyRoads.DEFAULT,
    /** T578b: takes down the tiles still to be built that each [route] came to; null: nobody asks. */
    val met: MetGaps? = null,
) : Router, JunctionSource {
    init {
        require(metric == DriveMetric.TIME || driveTurns) { "least fuel has no quick form: it plans on the drive search" }
    }

    /** T290: the drive preference this router plans with ([driveTurns] and [metric]). */
    val preference: DrivePreference get() = if (!driveTurns) DrivePreference.QUICK else if (metric == DriveMetric.FUEL) DrivePreference.FUEL else DrivePreference.TIME

    private fun d(m: Double) = UnitFormat.distance(m, units)

    /**
     * T480: this router with the mode's closures lifted ([liftClosures]), no overlay, no kept trace and no name lookup, its
     * searches stopped at [budget] settled nodes (a drive search on edge states at [budget] states).
     */
    fun lifted(budget: Int, mode: TravelMode): TileRouter = TileRouter(
        tiles, null,
        maxSettled = if (mode == TravelMode.DRIVE && driveTurns) ceil(budget / Router.DRIVE_STATES_PER_JUNCTION).toInt().coerceAtLeast(1) else budget.coerceAtLeast(1),
        units = units, driveTurns = driveTurns, turns = turns, minDistanceM = minDistanceM, metric = metric, liftClosures = true,
        busy = busy, // T526: the lifted search prices as the plan it is compared with
    )

    /** [UnitFormat.distance] in this router's [units] (T281: the drive search's messages). */
    internal fun distanceText(m: Double) = d(m)

    override val junctions: JunctionSource get() = this

    /**
     * T102: the ways at the node at exactly ([lonE6], [latE6]) in every piece that has one there (tile cuts and pack
     * borders: the twins' ways together), each with its bearing over [Directions.BEARING_M] and whether [mode] may
     * leave along it; null when no piece has a node there. Drive reads only graphs with the road data.
     */
    override fun junction(lonE6: Int, latE6: Int, mode: TravelMode): List<Branch>? {
        val model = CostModel(mode)
        val box = TiledGraph.around(latE6 / E6, lonE6 / E6, 1.0)
        var found = false
        val out = ArrayList<Branch>()
        for ((x, y) in tiles.tilesIn(box[0], box[1], box[2], box[3])) for (p in tiles.pieces(x, y)) {
            if (mode == TravelMode.DRIVE && !p.graph.source.drive) continue
            for (n in p.nodesAt(lonE6, latE6)) {
                found = true
                val g = p.graph
                for (i in g.adjStart[n] until g.adjStart[n + 1]) out += branch(g, n, g.adjEdge[i], model)
            }
        }
        if (!found) return null
        // Parallel copies of one way (overlapping packs; twins of one graph file share a cut edge's ends).
        return out.distinctBy { listOf(it.nextLonE6, it.nextLatE6, it.name, it.wayClass, it.level) }
    }

    /** Edge `a shr 1` leaving node [n] (`a and 1 == 0`: [n] is its from node), seen from [n]. */
    private fun branch(g: RoutingGraph, n: Int, a: Int, model: CostModel): Branch {
        val e = a shr 1
        val atFrom = a and 1 == 0
        val last = g.pointCount(e) - 1
        val step = if (atFrom) 1 else -1
        var k = if (atFrom) 1 else last - 1
        val lat0 = g.nodeLat[n] / E6
        val lon0 = g.nodeLon[n] / E6
        var plat = lat0
        var plon = lon0
        var d = 0.0
        while (true) {
            val lat = g.pointLatE6(e, k) / E6
            val lon = g.pointLonE6(e, k) / E6
            d += TrackStats.distanceM(plat, plon, lat, lon)
            plat = lat; plon = lon
            if (d >= Directions.BEARING_M || k == (if (atFrom) last else 0)) break
            k += step
        }
        val next = if (atFrom) 1 else last - 1
        return Branch(
            TrackStats.bearingDeg(lat0, lon0, plat, plon), g.pointLonE6(e, next), g.pointLatE6(e, next), g.name(e), g.wayClass(e),
            model.usable(g, e) && model.allows(g, e, atFrom), if (model.mode == TravelMode.DRIVE) model.speedKmh(g, e) else 0.0, g.nodeLevel[n].toInt(),
        )
    }

    /** A snapped end: the piece it lies in and the snap on that piece's graph. */
    internal class End(val piece: GraphPiece, val snap: EdgeSnap)

    /** One traversal of edge [e] of [piece] from fraction [f0] to [f1] of its length. */
    internal class Step(val piece: GraphPiece, val e: Int, val f0: Double, val f1: Double)

    /**
     * The pieces one route has asked for, each tile looked up once: the search holds these objects
     * whatever the shared cache evicts meanwhile, so a node is never met again in a reloaded copy.
     */
    internal class View(
        val tiles: GraphPieces, val overlay: DriveOverlay? = null, val detail: Set<Long> = emptySet(),
        /** T284: whose overlay cells this view reads (the metric's own cells; quick reads the time cells). */
        val metric: DriveMetric = DriveMetric.TIME,
    ) {
        private val memo = HashMap<Long, List<GraphPiece>>()
        /** T89: level-2 pieces by level-2 tile (one object for all the graph tiles inside), null where level 2 does not apply. */
        private val memo2 = HashMap<Long, GraphPiece?>()
        /** T89: level-2 tiles holding an end area (searched through level 1 or in full). */
        private val detail2: Set<Long> = if (overlay == null || !overlay.level2) emptySet() else {
            val step = overlay.tileZoom - overlay.level2Zoom
            detail.mapTo(HashSet()) { k -> tileKey((k and 0xFFFFFFFFL).toInt() shr step, (k shr 32).toInt() shr step) }
        }
        var overlayTiles = 0
            private set
        var level2Tiles = 0
            private set

        fun pieces(x: Int, y: Int): List<GraphPiece> = tileKey(x, y).let { k ->
            memo.getOrPut(k) {
                // T77: away from the ends a tile one pack alone covers is searched through its overlay.
                if (overlay == null || k in detail) return@getOrPut tiles.pieces(x, y)
                level2(x, y)?.let { return@getOrPut listOf(it) } // T89: whole z8 cells far from both ends
                level1(x, y)?.let { overlayTiles++; return@getOrPut listOf(it) }
                tiles.pieces(x, y)
            }
        }

        /** The level-1 overlay piece of graph tile ([x], [y]), when one pack alone has it. */
        fun level1(x: Int, y: Int): GraphPiece? {
            val o = overlay ?: return null
            val src = tiles.sources(x, y)
            return if (src == null) o.piece(x, y, tiles.pieces(x, y), metric)
            else if (src.size == 1) o.piece(x, y, src[0].first, src[0].second, metric) { tiles.piece(src[0].first, x, y) }
            else null
        }

        /**
         * T89: the level-2 piece covering graph tile ([x], [y]): its level-2 tile holds no end area, every graph
         * tile in it comes from one and the same graph file, and that file's level-2 cell is cached or on file.
         */
        private fun level2(x: Int, y: Int): GraphPiece? {
            val o = overlay ?: return null
            if (!o.level2) return null
            val step = o.tileZoom - o.level2Zoom
            val x2 = x shr step
            val y2 = y shr step
            val k2 = tileKey(x2, y2)
            if (k2 in detail2) return null
            return memo2.getOrPut(k2) {
                var only: Pair<Int, GraphSource>? = null
                for (dy in 0 until (1 shl step)) for (dx in 0 until (1 shl step)) {
                    val src = tiles.sources((x2 shl step) + dx, (y2 shl step) + dy) ?: return@getOrPut null
                    if (tiles.lacks((x2 shl step) + dx, (y2 shl step) + dy)) return@getOrPut null // T578b: a cell round a gap would hide it ([MetGaps])
                    if (src.isEmpty()) continue
                    if (src.size != 1) return@getOrPut null
                    if (only == null) only = src[0] else if (only.second != src[0].second) return@getOrPut null
                }
                val (index, source) = only ?: return@getOrPut null
                o.piece2(x2, y2, index, source, metric) { sx, sy -> level1(sx, sy) }?.also { level2Tiles++ }
            }
        }
    }

    override fun route(
        fromLat: Double, fromLon: Double, toLat: Double, toLon: Double,
        mode: TravelMode, maxSnapM: Double, name: String, ids: UuidGenerator,
    ): RouteResult {
        met?.begin() // T578b
        // T108: crow is a straight line, never a search (no heights here: the editor and the phone pass their DEM to Crow).
        if (mode == TravelMode.CROW) return RouteResult.Found(Crow.plan(fromLat, fromLon, toLat, toLon, null, name, ids, units))
        if (tiles.isEmpty) return RouteResult.Failed(RouteFailure.EMPTY_GRAPH, "the map has no trails or roads to route on")
        val model = CostModel(mode, metric = if (mode == TravelMode.DRIVE) metric else DriveMetric.TIME, lift = liftClosures, busy = busy) // T284; T480; T526
        val long = overlay != null && mode == TravelMode.DRIVE &&
            TrackStats.distanceM(fromLat, fromLon, toLat, toLon) >= minDistanceM
        if (long) {
            // T77: the tiles around both ends in full, the rest through the overlay; if that finds nothing, everything in full.
            val near = maxOf(DriveOverlay.DETAIL_M, maxSnapM * 2)
            val detail = HashSet<Long>()
            for ((lat, lon) in listOf(fromLat to fromLon, toLat to toLon)) {
                val b = TiledGraph.around(lat, lon, near)
                for ((x, y) in tiles.tilesIn(b[0], b[1], b[2], b[3])) detail += tileKey(x, y)
            }
            val r = route(View(tiles, overlay, detail, model.metric), model, fromLat, fromLon, toLat, toLon, mode, maxSnapM, name, ids)
            // T89: a component-summary refusal is final; only a search the overlay could not carry is repeated in full (within the budget).
            // T578b: what it met stands: the one in full may end at its limit before it comes that far.
            if (r !is RouteResult.Failed || r.reason != RouteFailure.NOT_CONNECTED || r.details["componentSummary"] == true) return r
        }
        return route(View(tiles), model, fromLat, fromLon, toLat, toLon, mode, maxSnapM, name, ids)
    }

    private fun route(
        view: View, model: CostModel, fromLat: Double, fromLon: Double, toLat: Double, toLon: Double,
        mode: TravelMode, maxSnapM: Double, name: String, ids: UuidGenerator,
    ): RouteResult {
        // T73: drive mode snaps only onto roads cars may use, in graphs built with the road data.
        val accept: ((GraphPiece, Int) -> Boolean)? = if (mode == TravelMode.DRIVE) { p, e -> p.graph.source.drive && model.usable(p.graph, e) } else null
        val s = snap(view, fromLat, fromLon, maxSnapM, accept) ?: return offNetwork(view, model, RouteFailure.START_OFF_NETWORK, "start", fromLat, fromLon, maxSnapM)
        val t = snap(view, toLat, toLon, maxSnapM, accept) ?: return offNetwork(view, model, RouteFailure.END_OFF_NETWORK, "end", toLat, toLon, maxSnapM)
        separate(model, s, t)?.let { return it }
        // T290: the side a kept trace prices its turns for (the one the drive search uses; null: no trace kept).
        val traceSide = if (keepTrace && mode == TravelMode.DRIVE) turns.side ?: DrivingSides.at(fromLat, fromLon) else null
        // T281: a drive pays for its turns on the edge-state search unless the fast node search is asked for.
        // T283: the driving side looked up once, at the route's start ([DrivingSides]).
        // T284: under fuel the turn function prices its seconds through the fuel model ([CostModel.turnCost]).
        if (mode == TravelMode.DRIVE && driveTurns) {
            val tc = if (model.byFuel) TurnCost(turns.table, turns.side, model) else turns
            return DriveSearch(this, view, model, s, t, tc.at(fromLat, fromLon), maxSettled, (maxSettled * Router.DRIVE_STATES_PER_JUNCTION).toLong(), traceSide).run(name, ids)
        }
        return Search(view, model, s, t, traceSide).run(name, ids)
    }

    /** T578b: a node settled in direction [d] at cost [c], with the tiles [near] it: those still to be built are met there. [other]: the end the search has yet to reach, [least] the least cost of a metre. */
    internal fun noteGaps(near: List<Pair<Int, Int>>, d: Int, c: Double, least: Double, lonE6: Int, latE6: Int, other: EdgeSnap) {
        if (met == null || near.size < 2) return // alone, it is the node's own
        for ((x, y) in near) if (tiles.lacks(x, y)) met.note(d, x, y, latE6 / E6, lonE6 / E6, c, least, other.lat, other.lon)
    }

    /** T290: the trace a plan keeps ([keepTrace]): the search's [steps] as run made them, its ends and its view's end areas. */
    internal fun trace(view: View, steps: List<Step>, s: End, t: End, side: DrivingSide?): RouteTrace? =
        side?.let { RouteTrace(this, steps, s, t, if (view.overlay != null) view.detail else null, preference, it) }

    /**
     * T290: the cost table of [plan], a drive this router planned while keeping its steps ([keepTrace]), under
     * [preference]. Under the plan's own preference its own steps are priced as the search priced them (an overlay
     * shortcut as one summed row, a border crossing as an unpriced row), so the sums are the plan's `timeS`,
     * `turnCostS`, `cost` and `fuelIndex`. Under another preference its base edges are priced in full (the overlay's
     * cells are per metric), the turns as that preference's search prices them, none under [DrivePreference.QUICK].
     * Throws [IllegalArgumentException] for a plan without a trace ([RoutePrice.unavailableReason]) or another router's.
     */
    fun price(plan: PlannedRoute, preference: DrivePreference? = null): RoutePrice {
        val tr = requireNotNull(plan.trace) { RoutePrice.unavailableReason(plan) ?: "no trace" }
        require(tr.router === this) { "the plan was made by another router" }
        val pref = preference ?: tr.preference
        if (pref == tr.preference) {
            val view = if (tr.detail != null) View(tiles, overlay, tr.detail, pref.metric) else View(tiles)
            return pricer(view, pref, tr.s, tr.t, tr.side).price(tr.steps, pref)
        }
        val base = ArrayList<Step>(tr.steps.size)
        for (st in tr.steps) {
            val o = st.piece.overlay
            if (o == null) base += st
            else for ((p, e, fwd) in o.expand(st.e)) base += if (fwd) Step(p, e, 0.0, 1.0) else Step(p, e, 1.0, 0.0)
        }
        return pricer(View(tiles), pref, tr.s, tr.t, tr.side).price(base, pref)
    }

    /**
     * T290: the cost table of a drive along [points], a line that lies on the graph's own geometry (one `devtool route
     * --gpx` wrote from this graph), under [preference]: walked node to node from its first point to its last, each edge
     * the one whose points the line's next points are (within [toleranceM]). Any other line is refused at the first point
     * that leaves the geometry: a free-hand line needs map matching ([TrackMatch] snaps single points, not a chain of
     * edges), a follow-up.
     */
    fun priceLine(points: List<Pair<Double, Double>>, preference: DrivePreference = this.preference, toleranceM: Double = LINE_TOLERANCE_M): LinePrice {
        if (points.size < 2) return LinePrice.Refused("a line needs at least two points", 0, points.firstOrNull()?.first, points.firstOrNull()?.second)
        val view = View(tiles)
        val model = CostModel(TravelMode.DRIVE, metric = preference.metric)
        val accept: (GraphPiece, Int) -> Boolean = { p, e -> p.graph.source.drive && model.usable(p.graph, e) }
        fun refused(i: Int, why: String) = LinePrice.Refused("point $i of ${points.size} $why: only a line on this graph's own geometry " +
            "(as route --gpx writes it) can be priced; a free-hand line needs map matching", i, points[i].first, points[i].second)
        val (aLat, aLon) = points.first()
        val (bLat, bLon) = points.last()
        val s = snap(view, aLat, aLon, toleranceM, accept) ?: return refused(0, "is not on a road open to cars")
        val t = snap(view, bLat, bLon, toleranceM, accept) ?: return refused(points.size - 1, "is not on a road open to cars")
        val search = pricer(view, preference, s, t, turns.side ?: DrivingSides.at(aLat, aLon))
        val (steps, bad) = search.walk(points, toleranceM)
        if (steps == null) return refused(bad, "leaves the road network's geometry")
        return LinePrice.Priced(search.price(steps, preference), steps.size)
    }

    /** T290: a drive search that only prices (never runs) under [preference], with its turn function as [route] makes it. */
    private fun pricer(view: View, preference: DrivePreference, s: End, t: End, side: DrivingSide): DriveSearch {
        val model = CostModel(TravelMode.DRIVE, metric = preference.metric)
        val tc = when {
            !preference.turns -> TurnCost(TurnTable.ZERO)
            model.byFuel -> TurnCost(turns.table, side, model)
            else -> TurnCost(turns.table, side, turns.model)
        }
        return DriveSearch(this, view, model, s, t, tc, maxSettled, (maxSettled * Router.DRIVE_STATES_PER_JUNCTION).toLong())
    }

    /**
     * T89: the component summary's answer when it is conclusive: the two ends lie on parts of one graph
     * file's network that no line [model] may use joins, and either the network is that one file or one
     * of the two parts never reaches the edge of its pack (so no other pack can join them). Null otherwise.
     */
    private fun separate(model: CostModel, s: End, t: End): RouteResult.Failed? {
        val gs = s.piece.graph
        val gt = t.piece.graph
        if (gs.source != gt.source) return null
        val cs = gs.components(model.mode) ?: return null
        val ct = gt.components(model.mode) ?: return null
        if (!model.usable(gs, s.snap.edge) || !model.usable(gt, t.snap.edge)) return null
        val a = cs[gs.edgeFrom[s.snap.edge]]
        val b = ct[gt.edgeFrom[t.snap.edge]]
        if (a shr 1 == b shr 1) return null
        val bothOpen = a and 1 == 1 && b and 1 == 1
        if (bothOpen && tiles.fileCount != 1) return null
        // T578b: the part that ends in this graph, or the start's: where it comes closest to the other end
        val fromStart = bothOpen || a and 1 == 0
        val stop = if (fromStart) stopOf(s.piece, a shr 1, model.mode, StopPlace(true, t.snap)) else stopOf(t.piece, b shr 1, model.mode, StopPlace(false, s.snap))
        val inside = if (stop == null) "" else
            "; the ${if (fromStart) "start" else "end"}'s part " + (stop.road()?.let { "ends on $it" } ?: "ends") + ", ${d(stop.distanceM)} from the ${if (fromStart) "end" else "start"}"
        return RouteResult.Failed(
            RouteFailure.NOT_CONNECTED,
            if (model.mode == TravelMode.DRIVE) {
                "no road open to cars connects start and end: they are on separate road networks of the maps " +
                    "(the graph's component summary$inside; drive mode only knows the roads in the maps)"
            } else {
                "no trail connects start and end: they are on separate networks (the graph's component summary$inside)"
            },
            linkedMapOf<String, Any?>("componentSummary" to true, "expanded" to 0) + stop?.details().orEmpty(),
        )
    }

    /**
     * T578b: [stop] offered every node of the part labelled [part], from the tile [p] on over the sides of its file's tiles; null when
     * the part lies in more than [MAX_STOP_TILES] of them: too much to read for a sentence.
     */
    private fun stopOf(p: GraphPiece, part: Int, mode: TravelMode, stop: StopPlace): StopPlace? {
        val seen = hashSetOf(p.x to p.y)
        val open = ArrayDeque(listOf(p))
        var read = 0
        while (open.isNotEmpty()) {
            val q = open.removeFirst()
            val of = q.graph.components(mode) ?: continue
            var here = false
            for (n in of.indices) if (of[n] shr 1 == part) { here = true; stop.offer(q.graph, n) }
            if (!here) continue
            if (++read > MAX_STOP_TILES) return null
            for (at in listOf(q.x + 1 to q.y, q.x - 1 to q.y, q.x to q.y + 1, q.x to q.y - 1)) {
                if (seen.add(at)) tiles.pieces(at.first, at.second).firstOrNull { it.graph.source == p.graph.source }?.let { open += it }
            }
        }
        return stop
    }

    override fun nearest(lat: Double, lon: Double, maxDistanceM: Double): EdgeSnap? = snap(View(tiles), lat, lon, maxDistanceM)?.let { e ->
        e.snap.copy(name = e.piece.graph.name(e.snap.edge), wayClass = e.piece.graph.wayClass(e.snap.edge), ele = TrackMatch.eleAt(e.piece.graph, e.snap)) // T164: ele
    }

    override fun nearest(lat: Double, lon: Double, maxDistanceM: Double, mode: TravelMode): EdgeSnap? {
        if (mode != TravelMode.DRIVE) return nearest(lat, lon, maxDistanceM)
        val model = CostModel(mode)
        return snap(View(tiles), lat, lon, maxDistanceM) { p, e -> p.graph.source.drive && model.usable(p.graph, e) }?.let { e ->
            e.snap.copy(name = e.piece.graph.name(e.snap.edge), wayClass = e.piece.graph.wayClass(e.snap.edge), ele = TrackMatch.eleAt(e.piece.graph, e.snap)) // T164
        }
    }

    /** The nearest point within [maxM] on an edge [accept] takes (any edge when null). */
    private fun snap(view: View, lat: Double, lon: Double, maxM: Double, accept: ((GraphPiece, Int) -> Boolean)? = null): End? {
        val box = TiledGraph.around(lat, lon, maxM)
        var best: End? = null
        for ((x, y) in tiles.tilesIn(box[0], box[1], box[2], box[3])) {
            for (p in view.pieces(x, y)) {
                val s = (if (accept == null) p.graph.nearest(lat, lon, maxM) else p.graph.nearest(lat, lon, maxM) { e -> accept(p, e) }) ?: continue
                if (best == null || s.distanceM < best.snap.distanceM) best = End(p, s)
            }
        }
        return best
    }

    private fun offNetwork(view: View, model: CostModel, reason: RouteFailure, which: String, lat: Double, lon: Double, maxSnapM: Double): RouteResult.Failed {
        if (model.mode == TravelMode.DRIVE) {
            // A pack built before the drive data is here: say so instead of "no road" (its roads cannot be trusted for cars).
            val old = snap(view, lat, lon, maxSnapM) { p, _ -> !p.graph.source.drive }
            if (old != null) return driveUnsupported(old.piece.graph.source.file)
            val nearest = snap(view, lat, lon, Router.FAR_SEARCH_M) { p, e -> p.graph.source.drive && model.usable(p.graph, e) }?.snap?.distanceM
            val where = if (nearest == null) "none within ${d(Router.FAR_SEARCH_M)}" else "the nearest is ${d(nearest)} away"
            return RouteResult.Failed(
                reason, "no road open to cars within ${d(maxSnapM)} of the $which point ($where)",
                linkedMapOf("maxSnapM" to maxSnapM, "nearestM" to nearest?.let { PlannedRoute.r1(it) }),
            )
        }
        val nearest = snap(view, lat, lon, Router.FAR_SEARCH_M)?.snap?.distanceM
        val where = if (nearest == null) "none within ${d(Router.FAR_SEARCH_M)}" else "the nearest is ${d(nearest)} away"
        return RouteResult.Failed(
            reason, "no trail or road within ${d(maxSnapM)} of the $which point ($where)",
            linkedMapOf("maxSnapM" to maxSnapM, "nearestM" to nearest?.let { PlannedRoute.r1(it) }),
        )
    }

    private fun driveUnsupported(file: String) = RouteResult.Failed(
        RouteFailure.DRIVE_UNSUPPORTED,
        "drive mode needs a map built with road data (one-way streets, roads closed to cars, speed limits); " +
            "$file was built before it. Download or build the map again to drive here; hiking and cycling work as before",
        linkedMapOf("file" to file),
    )

    internal fun stepCost(model: CostModel, p: GraphPiece, e: Int, f0: Double, f1: Double): Double {
        // T77: a shortcut is only ever travelled whole and forwards (the ends lie in tiles searched in full).
        p.overlay?.let { o -> return if (f0 == 0.0 && f1 == 1.0) o.cost(e) else Double.POSITIVE_INFINITY }
        return model.partCost(p.graph, e, f0, f1)
    }

    /**
     * One search. Nodes have dense ids: 0 is the start, 1 the end, and each piece the search touches
     * gets a block of ids (its base plus the node's index in the piece). Per node and direction: the
     * best cost, the parent and how it was reached ([via]: `edge * 2 + reversed` for an edge
     * travelled from the parent, -1 for a step to a twin, -2/-3 for the partial edge of an end).
     */
    private inner class Search(
        val view: View, val model: CostModel, val s: End, val t: End, val traceSide: DrivingSide? = null,
        /** T504: a loop's later legs' factor on each edge's cost ([EdgeFactor]); null (A to B): costs unchanged. */
        val edgeFactor: EdgeFactor? = null,
    ) {
        private val pieces = ArrayList<GraphPiece>()
        private val bases = IntList()
        private val baseOf = HashMap<GraphPiece, Int>()
        private var size = 2
        private var cap = 0
        private var dist = arrayOf(DoubleArray(0), DoubleArray(0))
        private var parent = arrayOf(IntArray(0), IntArray(0))
        private var via = arrayOf(IntArray(0), IntArray(0))
        private var closed = arrayOf(BooleanArray(0), BooleanArray(0))
        private var pot = DoubleArray(0)
        private val heaps = arrayOf(Heap(), Heap())
        private val networkM = DoubleArray(2)
        private val hw = model.minWeight
        private val st = TrackStats.distanceM(s.snap.lat, s.snap.lon, t.snap.lat, t.snap.lon)
        private val drive = model.mode == TravelMode.DRIVE
        /** T73: `destination` edges drive mode may use (those joined to an end through other destination edges), by [key]. */
        private val destOk = HashSet<Long>()
        var expanded = 0

        init {
            grow(2)
            pot[START] = hw * st / 2
            pot[GOAL] = -hw * st / 2
            if (drive) { destinationZone(s); destinationZone(t) }
        }

        private fun key(p: GraphPiece, i: Int): Long = (base(p).toLong() shl 32) or (i.toLong() and 0xFFFFFFFFL)

        /** [stepCost], and for drive mode infinite on a `destination` edge outside the ends' zones. */
        private fun cost(p: GraphPiece, e: Int, f0: Double, f1: Double): Double {
            if (drive && p.graph.flags(e) and WayAttrs.MOTOR_DESTINATION != 0 && key(p, e) !in destOk) return Double.POSITIVE_INFINITY
            val c = stepCost(model, p, e, f0, f1)
            // T504: a loop's later legs pay more on the edges its earlier legs used; a factor of 1 or more keeps the potentials admissible.
            return if (edgeFactor == null || p.overlay != null) c else c * edgeFactor.factor(p.graph, e)
        }

        /**
         * T73: `motor_access=destination` roads are for reaching a place on them, so a drive route may use
         * them at its start and its end only: when an end lies on one, every destination edge joined to it
         * through other destination edges (up to [MAX_DESTINATION_EDGES]) is usable; any other is not.
         */
        private fun destinationZone(end: End) {
            val g0 = end.piece.graph
            val e0 = end.snap.edge
            if (g0.flags(e0) and WayAttrs.MOTOR_DESTINATION == 0) return
            destOk += key(end.piece, e0)
            val queue = ArrayDeque<Pair<GraphPiece, Int>>()
            val seen = HashSet<Long>()
            queue.addLast(end.piece to g0.edgeFrom[e0]); queue.addLast(end.piece to g0.edgeTo[e0])
            var added = 0
            while (queue.isNotEmpty() && added < MAX_DESTINATION_EDGES) {
                val (p, n) = queue.removeFirst()
                if (!seen.add(key(p, n))) continue
                val g = p.graph
                for (i in g.adjStart[n] until g.adjStart[n + 1]) {
                    val e = g.adjEdge[i] shr 1
                    if (g.flags(e) and WayAttrs.MOTOR_DESTINATION == 0 || !model.usable(g, e)) continue
                    if (destOk.add(key(p, e))) {
                        added++
                        queue.addLast(p to g.edgeFrom[e]); queue.addLast(p to g.edgeTo[e])
                    }
                }
                if (p.boundary[n]) {
                    for (q in neighbourPieces(g.nodeLon[n], g.nodeLat[n])) {
                        if (q === p || !q.graph.source.drive) continue
                        val lq = q.twinOf(p, n)
                        if (lq >= 0) queue.addLast(q to lq)
                    }
                }
            }
        }

        private fun grow(n: Int) {
            if (n <= cap) return
            val c = maxOf(n, cap * 2, 64)
            for (d in 0..1) {
                val old = cap
                dist[d] = dist[d].copyOf(c).also { it.fill(Double.POSITIVE_INFINITY, old, c) }
                parent[d] = parent[d].copyOf(c).also { it.fill(-1, old, c) }
                via[d] = via[d].copyOf(c)
                closed[d] = closed[d].copyOf(c)
            }
            pot = pot.copyOf(c).also { it.fill(Double.NaN, cap, c) }
            cap = c
        }

        /** The id block of [p], added on first touch. */
        fun base(p: GraphPiece): Int = baseOf.getOrPut(p) {
            val b = size
            size += p.graph.nodeCount
            grow(size)
            pieces += p
            bases.add(b)
            b
        }

        /** Index into [pieces] of node [v] (not the start or end). */
        private fun pieceIndex(v: Int): Int {
            var lo = 0
            var hi = bases.size - 1
            while (lo < hi) {
                val mid = (lo + hi + 1) / 2
                if (bases[mid] <= v) lo = mid else hi = mid - 1
            }
            return lo
        }

        private fun potential(v: Int): Double {
            val p = pot[v]
            if (!p.isNaN()) return p
            val pi = pieceIndex(v)
            val g = pieces[pi].graph
            val n = v - bases[pi]
            val lat = g.nodeLat[n] / E6
            val lon = g.nodeLon[n] / E6
            val toEnd = TrackStats.distanceM(lat, lon, t.snap.lat, t.snap.lon)
            val fromStart = TrackStats.distanceM(s.snap.lat, s.snap.lon, lat, lon)
            return (hw * (toEnd - fromStart) / 2).also { pot[v] = it }
        }

        private var mu = Double.POSITIVE_INFINITY
        private var meet = -1
        private var direct = false

        /** Offers cost [c] for node [v] in direction [d] (0 forward, 1 backward), reached from [from] by [how]. */
        private fun relax(d: Int, v: Int, c: Double, from: Int, how: Int) {
            if (closed[d][v] || c >= dist[d][v]) return
            dist[d][v] = c
            parent[d][v] = from
            via[d][v] = how
            heaps[d].push(if (d == 0) c + potential(v) else c - potential(v), v)
            val other = dist[1 - d][v]
            if (other < Double.POSITIVE_INFINITY && c + other < mu) {
                mu = c + other
                meet = v
                direct = false
            }
        }

        private fun expandEnd(d: Int) {
            val e = if (d == 0) s else t
            val b = base(e.piece)
            val g = e.piece.graph
            val f = e.snap.fraction
            val edge = e.snap.edge
            // Forward: from the start along its edge to either end. Backward: from either end of the end's edge to the end.
            if (d == 0) {
                relax(0, b + g.edgeFrom[edge], cost(e.piece, edge, f, 0.0), START, -2)
                relax(0, b + g.edgeTo[edge], cost(e.piece, edge, f, 1.0), START, -3)
            } else {
                relax(1, b + g.edgeFrom[edge], cost(e.piece, edge, 0.0, f), GOAL, -2)
                relax(1, b + g.edgeTo[edge], cost(e.piece, edge, 1.0, f), GOAL, -3)
            }
            closed[d][if (d == 0) START else GOAL] = true
        }

        private fun expand(d: Int, u: Int) {
            val pi = pieceIndex(u)
            val p = pieces[pi]
            val g = p.graph
            val b = bases[pi]
            val lu = u - b
            val du = dist[d][u]
            for (i in g.adjStart[lu] until g.adjStart[lu + 1]) {
                val a = g.adjEdge[i]
                val e = a shr 1
                val atFrom = a and 1 == 0 // u is the edge's `from` node
                val v = b + if (atFrom) g.edgeTo[e] else g.edgeFrom[e]
                // Travel order is u -> v forward and v -> u backward.
                val rev = if (d == 0) !atFrom else atFrom
                val c = if (rev) cost(p, e, 1.0, 0.0) else cost(p, e, 0.0, 1.0)
                if (c < Double.POSITIVE_INFINITY) networkM[d] += g.edgeLength[e] / 2.0
                if (closed[d][v]) continue
                relax(d, v, du + c, u, e * 2 + if (rev) 1 else 0)
            }
            if (p.boundary[lu]) {
                val lon = g.nodeLon[lu]
                val lat = g.nodeLat[lu]
                for (q in neighbourPieces(lon, lat, d, du)) {
                    if (q === p || (drive && !q.graph.source.drive)) continue
                    val lq = q.twinOf(p, lu) // T89: same level only
                    if (lq >= 0) relax(d, base(q) + lq, du, u, -1)
                }
            }
        }

        /** Pieces of every tile within [GraphPieces.JOIN_M] of the point. T578b: settled in direction [d] (-1: not settled) at cost [c], it meets those that lack theirs ([MetGaps]). */
        private fun neighbourPieces(lonE6: Int, latE6: Int, d: Int = -1, c: Double = 0.0): List<GraphPiece> {
            val box = TiledGraph.around(latE6 / E6, lonE6 / E6, GraphPieces.JOIN_M * 2)
            val tl = tiles.tilesIn(box[0], box[1], box[2], box[3])
            val near = if (tl.size == 1) view.pieces(tl[0].first, tl[0].second) else tl.flatMap { (x, y) -> view.pieces(x, y) }
            if (d >= 0) noteGaps(tl, d, c, hw, lonE6, latE6, if (d == 0) t.snap else s.snap) // T578d: once they are read: one that cannot be is missing too
            return near
        }

        fun run(name: String, ids: UuidGenerator): RouteResult {
            if (s.piece === t.piece && s.snap.edge == t.snap.edge) {
                mu = cost(s.piece, s.snap.edge, s.snap.fraction, t.snap.fraction)
                direct = mu < Double.POSITIVE_INFINITY // a one-way travelled backwards is not direct (T73)
            }
            dist[0][START] = 0.0
            dist[1][GOAL] = 0.0
            expandEnd(0)
            expandEnd(1)
            expanded = 2
            var exhausted = -1
            while (true) {
                val f = heaps[0]
                val r = heaps[1]
                if (f.size == 0 || r.size == 0) {
                    exhausted = if (f.size == 0) 0 else 1
                    break
                }
                if (f.peekKey() + r.peekKey() >= mu) break
                if (expanded >= maxSettled && (mu == Double.POSITIVE_INFINITY || model.lift)) {
                    // T89: the budget: fail plainly instead of searching on through every pack. T480: a lifted search's is hard.
                    met?.limit() // T578b
                    return RouteResult.Failed(
                        RouteFailure.SEARCH_LIMIT,
                        "no route found within the search limit ($maxSettled junctions settled, ${d(networkM[0])} of " +
                            (if (drive) "road" else "trail and road") + " around the start and ${d(networkM[1])} around the end); " +
                            "the ends may not be connected in the maps",
                        linkedMapOf("expanded" to expanded, "maxSettled" to maxSettled),
                    )
                }
                val d = if (f.size <= r.size) 0 else 1
                val u = heaps[d].pop()
                if (closed[d][u]) continue
                closed[d][u] = true
                expanded++
                expand(d, u)
            }
            if (mu == Double.POSITIVE_INFINITY) {
                met?.apart(exhausted) // T578b
                val stop = StopPlace(exhausted == 0, if (exhausted == 0) t.snap else s.snap) // T578b
                for (i in pieces.indices) for (n in 0 until pieces[i].graph.nodeCount) if (closed[exhausted][bases[i] + n]) stop.offer(pieces[i].graph, n)
                val startKm = Router.km(networkM[0])
                val endKm = Router.km(networkM[1])
                val (sAt, eAt) = if (exhausted == 0) d(networkM[0]) to "at least ${d(networkM[1])}" else "at least ${d(networkM[0])}" to d(networkM[1])
                return RouteResult.Failed(
                    RouteFailure.NOT_CONNECTED,
                    if (drive) {
                        "no road open to cars connects start and end (one-way streets and roads closed to cars count; " +
                            "drive mode only knows the roads in the maps): $sAt of road reachable from the start, $eAt to the end"
                    } else {
                        "no trail connects start and end: they are on separate networks " +
                            "($sAt of trail and road around the start, $eAt around the end)"
                    },
                    linkedMapOf<String, Any?>("startNetworkKm" to startKm, "endNetworkKm" to endKm, "exhausted" to if (exhausted == 0) "start" else "end", "expanded" to expanded) + stop.details(),
                )
            }
            met?.found(mu) // T578b
            val steps = ArrayList<Step>()
            if (direct) {
                steps += Step(s.piece, s.snap.edge, s.snap.fraction, t.snap.fraction)
            } else {
                var v = meet
                while (v != START) { step(0, v)?.let { steps += it }; v = parent[0][v] }
                steps.reverse()
                v = meet
                while (v != GOAL) { step(1, v)?.let { steps += it }; v = parent[1][v] }
            }
            val memory = linkedMapOf<String, Any?>(
                "tiles" to pieces.size, "graphBytes" to pieces.sumOf { it.graph.approxBytes() },
                "searchBytes" to cap.toLong() * SEARCH_BYTES_PER_NODE, "searchNodes" to size,
            )
            if (view.overlay != null) {
                memory["overlayTiles"] = view.overlayTiles // T77
                if (view.overlay.level2) memory["level2Tiles"] = view.level2Tiles // T89: z8 cells the search used
            }
            val expandedSteps = ArrayList<Step>(steps.size)
            for (st in steps) {
                val o = st.piece.overlay
                if (o == null) expandedSteps += st
                else for ((p, e, fwd) in o.expand(st.e)) expandedSteps += if (fwd) Step(p, e, 0.0, 1.0) else Step(p, e, 1.0, 0.0)
            }
            val kept = expandedSteps.filter { it.f0 != it.f1 }
            planSteps = kept // T504: a loop's leg joins its steps to the others'
            return RouteResult.Found(plan(model, kept, mu, s, t, expanded, name, ids, memory, trace = trace(view, steps, s, t, traceSide)))
        }

        /** T504: the found route's steps, in travel order (empty until [run] finds one). */
        var planSteps: List<Step> = emptyList()
            private set

        /** The step that reached [v] in direction [d], in travel order; null for a twin. */
        private fun step(d: Int, v: Int): Step? {
            val how = via[d][v]
            if (how == -1) return null
            val end = if (d == 0) s else t
            if (how == -2 || how == -3) {
                val f = end.snap.fraction
                val tip = if (how == -2) 0.0 else 1.0
                return if (d == 0) Step(end.piece, end.snap.edge, f, tip) else Step(end.piece, end.snap.edge, tip, f)
            }
            val p = pieces[pieceIndex(v)]
            val e = how shr 1
            return if (how and 1 == 1) Step(p, e, 1.0, 0.0) else Step(p, e, 0.0, 1.0)
        }
    }

    internal fun plan(
        model: CostModel, steps: List<Step>, cost: Double, s: End, t: End, expanded: Int, name: String, ids: UuidGenerator,
        memory: Map<String, Any?>,
        /** T282: a drive search's turn seconds (added to the drive's time) and their count; null [turns] for the node search. */
        turnS: Double = 0.0,
        turns: Int? = null,
        /** T284: the fuel of those turns ([CostModel.turnFuelJ]), joules; part of the drive's `fuelIndex`. */
        turnFuelJ: Double = 0.0,
        /** T290: the steps kept for [price] ([keepTrace]); null when not asked for. */
        trace: RouteTrace? = null,
        /** T435: each step's layer (a joined route); null: every step on one detailed map, no [PlannedRoute.layers]. */
        layerOf: ((Step) -> RouteLayer)? = null,
        /** T435: where the turn directions read junctions (a joined route: its two detailed maps, never B). */
        junctionSource: JunctionSource = this,
        /** T435: a joined route's join report. */
        join: RouteJoin? = null,
        /** T476: the names of the ways the graph leaves unnamed, for the turn directions ([roadNames]'s, one per plan). */
        names: RoadNameLookup? = roadNames?.invoke(),
    ): PlannedRoute {
        val pts = ArrayList<RoutePoint>()
        var ascent = 0.0
        var descent = 0.0
        val byClass = LinkedHashMap<WayClass, Double>()
        val graded = LinkedHashMap<WayClass, Double>() // T276: metres with a sac_scale grade
        val runs = ArrayList<Pair<String?, Double>>() // T49: consecutive stretches by way name
        val runRoadM = ArrayList<Double>() // T87: metres of each run on roads (service and up)
        var driveS = 0.0 // T73
        var fuelJ = 0.0 // T284
        val spanLayer = ArrayList<RouteLayer>() // T435: per span, its layer and first point
        val closed = ArrayList<ClosedRun>() // T480: a lifted plan's closed stretches
        var prevClosed = false
        val spanFirst = IntList()
        val grades = if (model.mode == TravelMode.DRIVE) null else TrailGrades.Builder() // T502: per step, in travel order
        for (st in steps) {
            if (layerOf != null) {
                val l = layerOf(st)
                if (spanLayer.isEmpty() || spanLayer.last() != l) { spanLayer += l; spanFirst.add(maxOf(0, pts.size - 1)) }
            }
            val g = st.piece.graph
            val nm = g.name(st.e)
            val metres = g.edgeLength[st.e] * abs(st.f1 - st.f0)
            if (model.mode == TravelMode.DRIVE) { driveS += model.edgeTimeS(g, st.e, metres.toDouble()); fuelJ += model.fuelJ(g, st.e, st.f0, st.f1) }
            if (runs.isNotEmpty() && runs.last().first == nm) runs[runs.size - 1] = nm to runs.last().second + metres else { runs += nm to metres; runRoadM += 0.0 }
            if (g.wayClass(st.e).code >= WayClass.SERVICE.code) runRoadM[runRoadM.size - 1] += metres.toDouble()
            val part = abs(st.f1 - st.f0)
            if (model.lift) { // T480: consecutive closed steps of one road make one run
                val why = model.closedHere(g, st.e)
                if (why != null) {
                    val run = ClosedRun.of(nm, g.wayClass(st.e), why, metres.toDouble(), subPoints(g, st.e, st.f0, st.f1))
                    val last = closed.lastOrNull()
                    if (prevClosed && last != null && last.sameRoad(run)) closed[closed.size - 1] = last.join(run) else closed += run
                }
                prevClosed = why != null
            }
            ascent += model.climbM(g, st.e, st.f0, st.f1) // T286: a drive's bridge or tunnel on its straight grade
            descent += model.dropM(g, st.e, st.f0, st.f1)
            byClass[g.wayClass(st.e)] = (byClass[g.wayClass(st.e)] ?: 0.0) + g.edgeLength[st.e] * part
            if (g.sac(st.e) > 0) graded[g.wayClass(st.e)] = (graded[g.wayClass(st.e)] ?: 0.0) + g.edgeLength[st.e] * part // T276
            val firstPt = maxOf(0, pts.size - 1) // T502: the step's first point (shared with the step before)
            for (p in subPoints(g, st.e, st.f0, st.f1)) {
                val last = pts.lastOrNull()
                if (last != null && last.lat == p.lat && last.lon == p.lon) continue
                pts += p
            }
            grades?.add(g.sac(st.e), g.flags(st.e), g.edgeLength[st.e] * part, firstPt, maxOf(0, pts.size - 1)) // T502
        }
        if (pts.isEmpty()) pts += RoutePoint(s.snap.lat, s.snap.lon)
        if (pts.size == 1) pts += pts[0]
        val layers = if (layerOf == null) emptyList() else spanLayer.indices.map { i ->
            val first = spanFirst[i]
            val last = if (i + 1 < spanLayer.size) spanFirst[i + 1] else pts.size - 1
            var m = 0.0
            for (k in first until last) m += TrackStats.distanceM(pts[k].lat, pts[k].lon, pts[k + 1].lat, pts[k + 1].lon)
            LayerSpan(spanLayer[i], first, last, m)
        }
        val track = listOf(pts.map { TrackPoint(it.lat, it.lon, it.ele) })
        val distance = TrackStats.of(track).distanceM
        val hasEle = pts.any { it.ele != null }
        // T164: a fitted pace times the route's points piece by piece (as the trip summary does); else Naismith as before.
        val time = if (model.mode == TravelMode.DRIVE) driveS + turnS else model.pathTimeS(if (hasEle) track[0] else emptyList(), distance, if (hasEle) ascent else 0.0)
        fun minVia(i: Int) = if (model.mode != TravelMode.DRIVE && runRoadM[i] * 2 > runs[i].second) Router.MIN_VIA_ROAD_M else Router.MIN_VIA_M
        val via = runs.filterIndexed { i, it -> it.first != null && it.second >= minVia(i) }.map { it.first!! to it.second }
            .fold(ArrayList<Pair<String, Double>>()) { acc, r -> if (acc.isNotEmpty() && acc.last().first == r.first) acc[acc.size - 1] = r.first to acc.last().second + r.second else acc += r; acc }
        val desc = d(distance) + (if (hasEle) ", +${UnitFormat.elevation(ascent, units)} / -${UnitFormat.elevation(descent, units)}" else "") +
            ", about ${PlannedRoute.hm(time)}" + (if (via.isNotEmpty()) " via " + via.take(3).joinToString(", ") { it.first } else "") +
            " (${model.mode.label}; planned offline by Dystopo)" + if (model.mode == TravelMode.DRIVE) " " + Router.DRIVE_NOTICE else "" // ADR 0032
        val route = Route(ids.next(), name, pts, description = desc, type = model.mode.label)
        fun named(e: End) = e.snap.copy(name = e.piece.graph.name(e.snap.edge), wayClass = e.piece.graph.wayClass(e.snap.edge))
        return PlannedRoute(
            route, model.mode, distance, if (hasEle) ascent else null, if (hasEle) descent else null, time,
            TrackStats.profile(track, Router.PROFILE_SAMPLES), cost, steps.size, named(s), named(t), expanded, byClass, via, memory,
            Directions.of(pts, model.mode, junctionSource, names = names), // T102; T435: a joined route's own junctions; T476: names
            model.pace, // T164
            graded, // T276
            turns, if (turns != null) turnS else null, // T282
            if (model.mode == TravelMode.DRIVE) model.metric else null, if (model.mode == TravelMode.DRIVE) fuelJ + turnFuelJ else null, // T284
            trace, // T290
            layers, join, // T435
            closedRuns = closed, // T480
            grades = grades?.build() ?: TrailGrades.NONE, // T502
            busy = model.busy.takeIf { model.mode == TravelMode.HIKE || model.mode == TravelMode.BIKE }, // T526
        )
    }

    /** The points of edge [e] between fractions [f0] and [f1] of its length, in travel order, ends interpolated (T290: also [RoutePriceBuilder]'s). */
    internal fun subPoints(g: RoutingGraph, e: Int, f0: Double, f1: Double): List<RoutePoint> {
        val cum = g.cumulative(e)
        val total = cum.last()
        val n = cum.size
        fun at(d: Double): RoutePoint {
            var k = 0
            while (k < n - 2 && cum[k + 1] < d) k++
            val span = cum[k + 1] - cum[k]
            val f = if (span > 0) ((d - cum[k]) / span).coerceIn(0.0, 1.0) else 0.0
            val lat = (g.pointLatE6(e, k) + f * (g.pointLatE6(e, k + 1) - g.pointLatE6(e, k))) / E6
            val lon = (g.pointLonE6(e, k) + f * (g.pointLonE6(e, k + 1) - g.pointLonE6(e, k))) / E6
            val a = g.pointEle(e, k)
            val b = g.pointEle(e, k + 1)
            val ele = when {
                a.isNaN() && b.isNaN() -> null
                a.isNaN() -> b.toDouble()
                b.isNaN() -> a.toDouble()
                else -> a + f * (b - a)
            }
            return RoutePoint(lat, lon, ele?.let { (it * 10).roundToLong() / 10.0 })
        }
        fun point(k: Int) = RoutePoint(
            g.pointLatE6(e, k) / E6, g.pointLonE6(e, k) / E6, g.pointEle(e, k).takeUnless { it.isNaN() }?.toDouble(),
        )
        val d0 = f0 * total
        val d1 = f1 * total
        val out = ArrayList<RoutePoint>()
        out += if (f0 == 0.0) point(0) else if (f0 == 1.0) point(n - 1) else at(d0)
        if (d0 < d1) {
            for (k in 0 until n) if (cum[k] > d0 && cum[k] < d1) out += point(k)
        } else {
            for (k in n - 1 downTo 0) if (cum[k] < d0 && cum[k] > d1) out += point(k)
        }
        out += if (f1 == 0.0) point(0) else if (f1 == 1.0) point(n - 1) else at(d1)
        return out
    }

    // T504: a loop's legs ([LoopPlanner]).
    /**
     * One leg of a loop: the search's [result], and when found its [steps] and snapped ends ([s], [t]) so [joinLegs] can
     * plan the legs as one route; [model] the leg's cost model.
     */
    internal class Leg(val result: RouteResult, val model: CostModel, val steps: List<Step> = emptyList(), val s: End? = null, val t: End? = null) {
        val plan: PlannedRoute? get() = (result as? RouteResult.Found)?.plan
    }

    /**
     * T504: a hike or bike route on the node search, as [route] plans it with no overlay (the same snap, the component
     * summary, [maxSettled] and its [RouteFailure.SEARCH_LIMIT]), each edge's cost times [edgeFactor] (null: exactly
     * [route]'s costs). [LoopPlanner]'s later legs pass the edges the earlier ones used.
     */
    internal fun leg(
        fromLat: Double, fromLon: Double, toLat: Double, toLon: Double, mode: TravelMode, maxSnapM: Double,
        edgeFactor: EdgeFactor?, name: String, ids: UuidGenerator,
    ): Leg {
        require(mode == TravelMode.HIKE || mode == TravelMode.BIKE) { "a loop plans on foot or by bike, not ${mode.label}" }
        val model = CostModel(mode, lift = liftClosures, busy = busy) // T526
        if (tiles.isEmpty) return Leg(RouteResult.Failed(RouteFailure.EMPTY_GRAPH, "the map has no trails or roads to route on"), model)
        val view = View(tiles)
        val s = snap(view, fromLat, fromLon, maxSnapM) ?: return Leg(offNetwork(view, model, RouteFailure.START_OFF_NETWORK, "start", fromLat, fromLon, maxSnapM), model)
        val t = snap(view, toLat, toLon, maxSnapM) ?: return Leg(offNetwork(view, model, RouteFailure.END_OFF_NETWORK, "end", toLat, toLon, maxSnapM), model)
        separate(model, s, t)?.let { return Leg(it, model) }
        val search = Search(view, model, s, t, null, edgeFactor)
        val r = search.run(name, ids)
        return if (r is RouteResult.Found) Leg(r, model, search.planSteps, s, t) else Leg(r, model)
    }

    /**
     * T504: found [legs], end to end, planned as one route (one [plan] over their steps: points, climb, time, via names,
     * directions and grades as for any route). Its `cost` is the legs' sum as their searches priced them (with the reuse
     * factor), `expanded` their settles summed; `memory` holds the largest leg's figures (the legs search one at a time).
     */
    internal fun joinLegs(legs: List<Leg>, name: String, ids: UuidGenerator): PlannedRoute {
        val plans = legs.map { requireNotNull(it.plan) { "a leg without a route" } }
        fun max(key: String): Long = plans.maxOf { (it.memory[key] as? Number)?.toLong() ?: 0L }
        val memory = linkedMapOf<String, Any?>(
            "tiles" to max("tiles").toInt(), "graphBytes" to max("graphBytes"), "searchBytes" to max("searchBytes"),
            "searchNodes" to max("searchNodes").toInt(), "legs" to plans.size, "legSettled" to plans.map { it.expanded },
        )
        return plan(legs[0].model, legs.flatMap { it.steps }, plans.sumOf { it.cost }, legs.first().s!!, legs.last().t!!, plans.sumOf { it.expanded }, name, ids, memory)
    }
    // end T504

    /** A binary min-heap of (priority, node) with lazy deletion (stale entries are skipped by the caller). */
    private class Heap {
        private var pri = DoubleArray(256)
        private var node = IntArray(256)
        var size = 0
            private set

        fun peekKey(): Double = pri[0]

        fun push(p: Double, v: Int) {
            if (size == pri.size) { pri = pri.copyOf(size * 2); node = node.copyOf(size * 2) }
            var i = size++
            while (i > 0) {
                val parent = (i - 1) / 2
                if (pri[parent] <= p) break
                pri[i] = pri[parent]; node[i] = node[parent]
                i = parent
            }
            pri[i] = p; node[i] = v
        }

        fun pop(): Int {
            val top = node[0]
            size--
            if (size > 0) {
                val p = pri[size]
                val v = node[size]
                var i = 0
                while (true) {
                    var c = 2 * i + 1
                    if (c >= size) break
                    if (c + 1 < size && pri[c + 1] < pri[c]) c++
                    if (pri[c] >= p) break
                    pri[i] = pri[c]; node[i] = node[c]
                    i = c
                }
                pri[i] = p; node[i] = v
            }
            return top
        }
    }

    private companion object {
        const val START = 0
        const val GOAL = 1
        const val E6 = 1e6
        /** Two directions of cost (8), parent (4), how (4) and closed (1), plus the potential (8). */
        const val SEARCH_BYTES_PER_NODE = 42L

        fun tileKey(x: Int, y: Int): Long = (y.toLong() shl 32) or (x.toLong() and 0xFFFFFFFFL)
        /** T73: how many `destination` edges one end's zone may hold (a gated area's streets, a long private drive). */
        const val MAX_DESTINATION_EDGES = 5000
        /** T290: how far a point of a line [priceLine] prices may lie from the graph's own (a GPX's decimals). */
        const val LINE_TOLERANCE_M = 0.5
        /** T578b: how many graph tiles a failure reads, at most, to say where a part of the network ends (some 100 km by 100 km). */
        const val MAX_STOP_TILES = 64
    }
}

// T504: the router's optional per-edge hook (a loop's reuse factor).
/**
 * A factor on each edge's cost for one search ([TileRouter.leg]): 1 leaves an edge as the cost model prices it; a factor
 * must be 1 or more, so the search's potentials stay admissible and the route stays optimal for the factored costs. The
 * router asks it for every edge it prices, with the edge's graph ([EdgeKey] names an edge across searches).
 */
fun interface EdgeFactor {
    fun factor(g: RoutingGraph, e: Int): Double
}

/**
 * T504: a key for edge [e] of [g] that is the same in every search over the same graph file (a piece object may be a
 * reloaded copy): its two end nodes' coordinates, its point count and its length.
 */
object EdgeKey {
    fun of(g: RoutingGraph, e: Int): Long {
        val a = g.edgeFrom[e]
        val b = g.edgeTo[e]
        var h = 1469598103934665603L
        for (v in intArrayOf(g.nodeLon[a], g.nodeLat[a], g.nodeLon[b], g.nodeLat[b], g.pointCount(e), g.edgeLength[e].toBits())) {
            h = (h xor v.toLong()) * 1099511628211L
        }
        return h
    }
}
// end T504
