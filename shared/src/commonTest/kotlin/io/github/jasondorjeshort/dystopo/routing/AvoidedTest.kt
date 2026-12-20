package io.github.jasondorjeshort.dystopo.routing

import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * T480: the route card's "Avoids <road>" finder ([Avoided]) on T484's valley against a pass ([BikeValley]): the bike climbs
 * the pass because the valley's road is closed to it; the finder reports the closed road when the lifted route costs
 * under [Avoided.THRESHOLD] of the chosen one's, and nothing otherwise. T525: trunk roads are open to bikes and walkers
 * outside the countries [TrunkAccess] closes, so the closed road here is a motorway, or a trunk road in France.
 */
class AvoidedTest {
    private val motorway = WayAttrs(WayClass.MOTORWAY, Surface.PAVED)
    private val trunk = WayAttrs(WayClass.TRUNK, Surface.PAVED)

    /**
     * The route between points 1 % along the pass's legs from A and from B: an end placed on A or B itself may snap onto
     * the valley's closed edge, from which a bike cannot leave.
     */
    private fun plan(
        g: RoutingGraph, valleyKm: Double, passKm: Double = 80.0, mode: TravelMode = TravelMode.BIKE, origin: Pair<Double, Double> = 0.0 to 0.0,
    ): Pair<TileRouter, PlannedRoute> {
        val router = TileRouter(WholeGraph(g))
        val half = valleyKm / 2
        val leg = passKm / 2
        val sLat = sqrt(leg * leg - half * half) * 1000 / BikeValley.M_PER_DEG
        val sLon = BikeValley.bLon(half)
        val b = BikeValley.bLon(valleyKm)
        val (lat0, lon0) = origin
        val r = router.route(lat0 + sLat * 0.01, lon0 + sLon * 0.01, lat0 + sLat * 0.01, lon0 + b + (sLon - b) * 0.01, mode)
        assertIs<RouteResult.Found>(r, "expected a route, got $r")
        return router to r.plan
    }

    @Test
    fun aClosedMotorwayFarCheaperIsFound() {
        // T484's case (a) with a motorway: a 40 km valley against an 80 km pass with 3,000 m of climb (cost 120,000
        // against 40,000 lifted).
        val (router, chosen) = plan(BikeValley.graph(40.0, motorway, 80.0, 3000.0), 40.0)
        assertTrue((chosen.metersByClass[WayClass.MOTORWAY] ?: 0.0) < 1.0, "the bike takes the pass: ${chosen.metersByClass}")
        val c = Avoided.find(router, chosen)
        assertEquals("found", c.outcome, c.toString())
        val a = assertNotNull(c.avoided)
        assertEquals(WayClass.MOTORWAY, a.wayClass)
        assertEquals("motorway", a.reason)
        assertEquals(40_000.0, a.closedM, 200.0)
        assertEquals(38_400.0, a.savedM, 500.0)
        assertEquals(0.35, a.ratio, 0.03)
        assertTrue(a.costSaved > 70_000, "cost saved ${a.costSaved}")
        assertEquals("Avoids a motorway (closed to bikes here)", a.line(TravelMode.BIKE))
        assertTrue(c.settled <= c.budget, "settled ${c.settled} of ${c.budget}")
    }

    @Test
    fun aTrunkClosedByItsCountryIsFound() {
        // T525: the trunk valley in France, where a trunk road is closed to bikes and walkers by default.
        for (mode in listOf(TravelMode.BIKE, TravelMode.HIKE)) {
            val (router, chosen) = plan(BikeValley.graph(40.0, trunk, 80.0, 3000.0, origin = BikeValley.FRANCE), 40.0, mode = mode, origin = BikeValley.FRANCE)
            assertTrue((chosen.metersByClass[WayClass.TRUNK] ?: 0.0) < 1.0, "$mode takes the pass: ${chosen.metersByClass}")
            val c = Avoided.find(router, chosen)
            assertEquals("found", c.outcome, "$mode: $c")
            val a = assertNotNull(c.avoided)
            assertEquals("trunk", a.reason)
            assertEquals("Avoids a trunk road (closed to ${Avoided.who(mode)} here)", a.line(mode))
        }
    }

    @Test
    fun anOpenTrunkIsTakenAndNeverReported() {
        // T525: the same valley on the equator, where a trunk road is open: the bike takes it, nothing is "avoided".
        val (router, chosen) = plan(BikeValley.graph(40.0, trunk, 80.0, 3000.0), 40.0)
        assertTrue((chosen.metersByClass[WayClass.TRUNK] ?: 0.0) > 30_000, "the bike takes the trunk: ${chosen.metersByClass}")
        val c = Avoided.find(router, chosen)
        assertNull(c.avoided, c.toString())
    }

    @Test
    fun theRoadIsNamedByTheLookupWhereTheGraphHasNoName() {
        val (router, chosen) = plan(BikeValley.graph(40.0, motorway, 80.0, 3000.0), 40.0)
        var asked: WayClass? = null
        val names = RoadNameLookup { _, _, _, cls -> asked = cls; RoadName(null, "I 5") }
        val a = assertNotNull(Avoided.find(router, chosen, names).avoided)
        assertEquals(WayClass.MOTORWAY, asked)
        assertEquals("I 5", a.road)
        assertEquals("Avoids I 5 (closed to bikes here)", a.line(TravelMode.BIKE))
        assertEquals("Avoids I 5 (closed to walkers here)", a.line(TravelMode.HIKE))
    }

    @Test
    fun aTrunkNotMuchCheaperIsAboveTheThreshold() {
        // A flat 80 km pass road (40 km minor at 1.0, 40 km track at 1.1: 84,000) against a 70 km motorway lifted to 1.0
        // (70,000): 83 %, over 70 %.
        val (router, chosen) = plan(BikeValley.graph(70.0, motorway, 80.0, 0.0), 70.0)
        val c = Avoided.find(router, chosen)
        assertEquals("above", c.outcome, c.toString())
        assertNull(c.avoided)
        assertEquals(0.86, c.ratio!!, 0.03)
        // The same pair under a threshold of 90 % is found: the threshold is the only thing that held it back.
        assertEquals("found", Avoided.find(router, chosen, threshold = 0.90).outcome)
    }

    @Test
    fun anOpenPrimaryIsNeverReported() {
        // T484's case (b): a 60 km primary valley (the bike takes it since T525). Open, so nothing is "avoided".
        val (router, chosen) = plan(BikeValley.graph(60.0, WayAttrs(WayClass.PRIMARY, Surface.PAVED), 80.0, 3000.0), 60.0)
        val c = Avoided.find(router, chosen)
        assertEquals("open", c.outcome, c.toString())
        assertNull(c.avoided)
    }

    @Test
    fun aFallbackRouteIsSkipped() {
        val (router, chosen) = plan(BikeValley.graph(40.0, motorway, 80.0, 3000.0), 40.0)
        val joined = chosen.copy(layers = listOf(LayerSpan(RouteLayer.DETAIL, 0, chosen.route.points.size - 1, chosen.distanceM)))
        assertEquals("skipped-joined", Avoided.find(router, joined).outcome)
        assertNull(Avoided.find(router, joined).avoided)
        assertEquals("skipped-overlay", Avoided.find(router, chosen.copy(memory = chosen.memory + ("overlayTiles" to 3))).outcome)
        assertEquals("skipped-no-search", Avoided.find(router, chosen.copy(memory = emptyMap())).outcome)
    }

    @Test
    fun theBudgetStopsTheSecondSearchAndReportsNothing() {
        val (router, chosen) = plan(BikeValley.graph(40.0, motorway, 80.0, 3000.0), 40.0)
        val c = Avoided.find(router, chosen.copy(expanded = 2))
        assertEquals("budget", c.outcome, c.toString())
        assertNull(c.avoided)
        assertEquals(2, c.budget)
    }

    @Test
    fun theLiftChangesOnlyTheClosures() {
        val open = CostModel(TravelMode.BIKE)
        val lifted = CostModel(TravelMode.BIKE, lift = true)
        for ((g, closed) in listOf(
            BikeValley.graph(40.0, motorway, 80.0, 3000.0) to WayClass.MOTORWAY,
            BikeValley.graph(40.0, trunk, 80.0, 3000.0, origin = BikeValley.FRANCE) to WayClass.TRUNK,
            BikeValley.graph(40.0, trunk, 80.0, 3000.0) to null, // T525: an open trunk is not a closure
        )) for (e in 0 until g.edgeCount) {
            if (g.wayClass(e) == closed) {
                assertTrue(open.weight(g, e).isInfinite())
                assertEquals(CostModel.LIFTED_WEIGHT, lifted.weight(g, e))
                assertEquals(closed?.label, open.closedHere(g, e))
            } else {
                assertEquals(open.weight(g, e), lifted.weight(g, e))
                assertNull(open.closedHere(g, e))
            }
        }
        // A drive keeps its class closures (paths, tracks are open to it); only a road closed to cars by its tag is lifted.
        val drive = CostModel(TravelMode.DRIVE, lift = true)
        assertEquals(1.0, drive.flagWeight(WayAttrs.MOTOR_NO))
        assertTrue(CostModel(TravelMode.DRIVE).flagWeight(WayAttrs.MOTOR_NO).isInfinite())
    }
}
