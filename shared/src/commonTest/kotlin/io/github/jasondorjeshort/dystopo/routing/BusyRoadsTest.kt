package io.github.jasondorjeshort.dystopo.routing

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * T526 (idea 2026-12-10, its Plan item 3; B6): "Busy roads", Avoid, Balanced (the default, T525's weights) or Prefer, on
 * hike's and bike's busy road classes (trunk, primary, secondary, tertiary): Avoid doubles each one's excess over 1.0,
 * Prefer halves it; every other class and a weight of 1.0 or less stays, nothing opens or closes, and the heuristic's floor
 * ([CostModel.minWeight]) holds. Valleys from [BikeValley] (flat, so only the class weights decide).
 */
class BusyRoadsTest {
    private val trunk = WayAttrs(WayClass.TRUNK, Surface.PAVED)

    private fun model(mode: TravelMode, busy: BusyRoads) = CostModel(mode, pace = null, busy = busy)

    @Test
    fun theArithmetic() {
        assertEquals(2.6, model(TravelMode.HIKE, BusyRoads.AVOID).classWeight(WayClass.TRUNK), 1e-9)
        assertEquals(1.8, model(TravelMode.HIKE, BusyRoads.BALANCED).classWeight(WayClass.TRUNK), 1e-9)
        assertEquals(1.4, model(TravelMode.HIKE, BusyRoads.PREFER).classWeight(WayClass.TRUNK), 1e-9)
        assertEquals(1.3, model(TravelMode.BIKE, BusyRoads.AVOID).classWeight(WayClass.TRUNK), 1e-9)
        assertEquals(1.075, model(TravelMode.BIKE, BusyRoads.PREFER).classWeight(WayClass.TRUNK), 1e-9)
        assertEquals(1.6, model(TravelMode.BIKE, BusyRoads.AVOID).classWeight(WayClass.PRIMARY), 1e-9)
        assertEquals(1.15, model(TravelMode.HIKE, BusyRoads.PREFER).classWeight(WayClass.TERTIARY), 1e-9)
        assertEquals(1.9, model(TravelMode.HIKE, BusyRoads.AVOID).classWeight(WayClass.SECONDARY), 1e-9)
        for (b in BusyRoads.entries) {
            // Only the busy roads move: a bike's footway (2.0) and path, a walker's minor road and track keep their weights.
            for (mode in listOf(TravelMode.HIKE, TravelMode.BIKE)) for (c in WayClass.entries - BusyRoads.ROADS) {
                assertEquals(model(mode, BusyRoads.BALANCED).classWeight(c), model(mode, b).classWeight(c), "$mode $c $b")
            }
            assertEquals(0.9, model(TravelMode.BIKE, b).classWeight(WayClass.CYCLEWAY), 1e-9, "a weight under 1.0 stays ($b)")
            assertEquals(1.0, model(TravelMode.BIKE, b).classWeight(WayClass.MINOR), 1e-9)
            assertEquals(1.0, model(TravelMode.HIKE, b).classWeight(WayClass.PATH), 1e-9)
            assertTrue(model(TravelMode.HIKE, b).classWeight(WayClass.MOTORWAY).isInfinite(), "closed stays closed ($b)")
            assertTrue(model(TravelMode.BIKE, b).classWeight(WayClass.MOTORWAY).isInfinite())
        }
        // Each level keeps the busy roads' order among themselves: the scaling is monotone.
        for (mode in listOf(TravelMode.HIKE, TravelMode.BIKE)) for (b in BusyRoads.entries) {
            val base = BusyRoads.ROADS.sortedBy { model(mode, BusyRoads.BALANCED).classWeight(it) }
            val w = base.map { model(mode, b).classWeight(it) }
            assertEquals(w.sorted(), w, "$mode $b keeps the order")
        }
    }

    @Test
    fun drivesIgnoreIt() {
        for (b in BusyRoads.entries) for (c in WayClass.entries) {
            assertEquals(CostModel(TravelMode.DRIVE).classWeight(c), CostModel(TravelMode.DRIVE, busy = b).classWeight(c), "$c $b")
        }
    }

    @Test
    fun theHeuristicStaysAdmissibleUnderEveryLevel() {
        // minWeight is the A* heuristic's factor: it must not exceed any class's weight, and Prefer must not lower it below the
        // floor the search was proved with (1.0 on foot, the cycleway's 0.9 by bike).
        for (mode in listOf(TravelMode.HIKE, TravelMode.BIKE)) for (b in BusyRoads.entries) {
            val m = model(mode, b)
            for (c in WayClass.entries) assertTrue(m.minWeight <= m.classWeight(c), "$mode $b: minWeight ${m.minWeight} over $c's ${m.classWeight(c)}")
            assertEquals(model(mode, BusyRoads.BALANCED).minWeight, m.minWeight, 1e-12, "$mode $b")
        }
        assertEquals(1.0, model(TravelMode.HIKE, BusyRoads.PREFER).minWeight, 1e-12)
        assertEquals(0.9, model(TravelMode.BIKE, BusyRoads.PREFER).minWeight, 1e-12)
    }

    @Test
    fun theSameEdgesAreUsableUnderEveryLevel() {
        for (origin in listOf(0.0 to 0.0, BikeValley.FRANCE)) for (cls in WayClass.entries) {
            val g = BikeValley.graph(20.0, WayAttrs(cls, Surface.PAVED), 22.0, 0.0, origin = origin)
            for (mode in listOf(TravelMode.HIKE, TravelMode.BIKE)) for (e in 0 until g.edgeCount) {
                val want = CostModel(mode).usable(g, e)
                for (b in BusyRoads.entries) assertEquals(want, CostModel(mode, busy = b).usable(g, e), "$cls $mode $b at $origin")
            }
        }
    }

    private fun walked(p: PlannedRoute): Set<WayClass> = p.metersByClass.filterValues { it > 1.0 }.keys

    private fun plan(g: RoutingGraph, valleyKm: Double, mode: TravelMode, busy: BusyRoads): PlannedRoute {
        val r = TileRouter(WholeGraph(g), busy = busy).route(0.0, 0.0, 0.0, BikeValley.bLon(valleyKm), mode, Router.DEFAULT_SNAP_M, "Route")
        assertIs<RouteResult.Found>(r, "$mode $busy: $r")
        return r.plan
    }

    @Test
    fun aWalkChangesPlanWithTheLevel() {
        // 20 km of trunk against 27 km of track, flat. Balanced: 20,000 x 1.8 = 36,000 against 27,000 x 1.1 = 29,700, the
        // track. Prefer: 20,000 x 1.4 = 28,000 against 29,700, the trunk. Avoid: 52,000 against 29,700, the track.
        val g = BikeValley.graph(20.0, trunk, 27.0, 0.0, up = BikeValley.track, down = BikeValley.track)
        assertEquals(setOf(WayClass.TRACK), walked(plan(g, 20.0, TravelMode.HIKE, BusyRoads.BALANCED)))
        assertEquals(setOf(WayClass.TRACK), walked(plan(g, 20.0, TravelMode.HIKE, BusyRoads.AVOID)))
        val prefer = plan(g, 20.0, TravelMode.HIKE, BusyRoads.PREFER)
        assertEquals(setOf(WayClass.TRUNK), walked(prefer))
        assertEquals(BusyRoads.PREFER, prefer.busy)
        assertEquals("prefer", prefer.json()["busy"])
    }

    @Test
    fun aRideChangesPlanWithTheLevel() {
        // 20 km of trunk against 22 km of minor road: Balanced 23,000 against 22,000, the minor road; Prefer 21,500, the trunk.
        val near = BikeValley.graph(20.0, trunk, 22.0, 0.0, up = BikeValley.minorPaved, down = BikeValley.minorPaved)
        assertEquals(setOf(WayClass.MINOR), walked(plan(near, 20.0, TravelMode.BIKE, BusyRoads.BALANCED)))
        assertEquals(setOf(WayClass.TRUNK), walked(plan(near, 20.0, TravelMode.BIKE, BusyRoads.PREFER)))
        // Against 24 km: Balanced 23,000, the trunk; Avoid 26,000 against 24,000, the minor road.
        val far = BikeValley.graph(20.0, trunk, 24.0, 0.0, up = BikeValley.minorPaved, down = BikeValley.minorPaved)
        assertEquals(setOf(WayClass.TRUNK), walked(plan(far, 20.0, TravelMode.BIKE, BusyRoads.BALANCED)))
        assertEquals(setOf(WayClass.MINOR), walked(plan(far, 20.0, TravelMode.BIKE, BusyRoads.AVOID)))
    }

    @Test
    fun aDrivePlanSaysNoLevelAndTheKeysRead() {
        val g = BikeValley.graph(20.0, trunk, 27.0, 0.0, up = BikeValley.minorPaved, down = BikeValley.minorPaved)
        val r = TileRouter(WholeGraph(g), busy = BusyRoads.AVOID).route(0.0, 0.0, 0.0, BikeValley.bLon(20.0), TravelMode.DRIVE, Router.DEFAULT_SNAP_M, "Drive")
        if (r is RouteResult.Found) {
            assertNull(r.plan.busy)
            assertNull(r.plan.json()["busy"])
        }
        assertEquals(BusyRoads.BALANCED, BusyRoads.DEFAULT)
        assertEquals(BusyRoads.PREFER, BusyRoads.of(" Prefer "))
        assertNull(BusyRoads.of("never"))
        assertEquals(BusyRoads.BALANCED, BusyRoads.read("never"))
        assertEquals(listOf("avoid", "balanced", "prefer"), BusyRoads.entries.map { it.key })
    }
}
