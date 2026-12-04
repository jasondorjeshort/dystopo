package io.github.jasondorjeshort.dystopo.routing

import io.github.jasondorjeshort.dystopo.geo.WebMercator
import io.github.jasondorjeshort.dystopo.pmtiles.TileIds
import kotlin.math.floor
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * T435 (ADR 0073, The join): [JoinedRouter] on synthetic networks near the equator (0.001 degree is about 111 m). Two
 * detailed maps each hold one z10 tile (about 39 km square): the start's from longitude 0 to 0.3516, the end's from 1.0547
 * to 1.4063; between them a major-roads layer B along latitude 0.2. Each map has a motorway as two one-way carriageways
 * 33 m apart (eastbound at 0.2, westbound at 0.2003), the critic's divided-highway case.
 */
class JoinedRouterTest {
    private val drive = GraphSource("a", "fp", "", 14, 0, drive = true)
    private val minor = WayAttrs(WayClass.MINOR, Surface.PAVED)
    private val motorway = WayAttrs(WayClass.MOTORWAY, Surface.PAVED, flags = WayAttrs.ONEWAY)
    private val bMotorway = WayAttrs(WayClass.MOTORWAY, Surface.PAVED)

    private fun graph(vararg lines: WayLine, source: GraphSource = drive) = RoutingGraphBuilder().build(lines.toList(), source)

    private fun tile(lat: Double, lon: Double): Long =
        TileIds.fromZxy(10, floor(WebMercator.lonToX(lon, 10)).toInt(), floor(WebMercator.latToY(lat, 10)).toInt())

    /** The start's map: a minor road from (0.1, 0.1) north to both carriageways, which run to the tile's east edge. */
    private fun startMap(withMotorway: Boolean = true): DetailLayer {
        val g = if (withMotorway) graph(
            WayLine.of(minor, 0.1 to 0.1, 0.2 to 0.1),
            WayLine.of(minor, 0.2 to 0.1, 0.2003 to 0.1),
            WayLine.of(motorway, 0.2 to 0.05, 0.2 to 0.1, 0.2 to 0.3514),
            WayLine.of(motorway, 0.2003 to 0.3514, 0.2003 to 0.1, 0.2003 to 0.05),
        ) else graph(WayLine.of(minor, 0.1 to 0.1, 0.1 to 0.3514), WayLine.of(minor, 0.1 to 0.1, 0.12 to 0.1))
        return DetailLayer("start", WholeGraph(g), 10, listOf(tile(0.1, 0.1)))
    }

    /** The end's map: both carriageways from its west edge to 1.3, a minor road from them south to (0.1, 1.3). */
    private fun endMap(): DetailLayer {
        val g = graph(
            WayLine.of(motorway, 0.2 to 1.0549, 0.2 to 1.3),
            WayLine.of(motorway, 0.2003 to 1.3, 0.2003 to 1.0549),
            WayLine.of(minor, 0.2003 to 1.3, 0.2 to 1.3, 0.1 to 1.3),
        )
        return DetailLayer("end", WholeGraph(g), 10, listOf(tile(0.1, 1.2)))
    }

    /** B: one motorway along latitude 0.2 from longitude 0 to 1.5, with a junction at 0.7 and a spur north from it. */
    private fun roads(): RoutingGraph = graph(
        WayLine.of(bMotorway, 0.2 to 0.0, 0.2 to 0.7),
        WayLine.of(bMotorway, 0.2 to 0.7, 0.2 to 1.5),
        WayLine.of(bMotorway, 0.2 to 0.7, 0.6 to 0.7),
        source = GraphSource("roads-z7-graph.idx", "b", "", 7, 0, drive = true),
    )

    private fun found(r: RouteResult): PlannedRoute {
        assertIs<RouteResult.Found>(r, "expected a route, got $r")
        return r.plan
    }

    @Test
    fun joinsTwoMapsAcrossTheMajorRoads() {
        val plan = found(JoinedRouter(listOf(startMap(), endMap()), roads()).route(0.1, 0.1, 0.1, 1.3, TravelMode.DRIVE))
        val join = assertNotNull(plan.join)
        assertFalse(join.straight)
        assertFalse(join.bUTurn)
        assertEquals(listOf("out", "in"), join.handovers.map { it.side })
        // Out of the start's map on the eastbound carriageway, never the westbound one (its heading is 180 degrees off B's way east).
        val out = join.handovers[0]
        assertEquals(WayClass.MOTORWAY, out.aClass)
        assertEquals(0.2, out.aLat, 1e-4)
        assertTrue(out.lengthM <= JoinedRouter.CONNECTOR_M && out.angleDeg!! < 5.0, "out: $out")
        // Into the end's map onto the eastbound carriageway (the westbound one leaves west, against B's way).
        assertEquals(0.2, join.handovers[1].aLat, 1e-4)
        // A, B, A in that order (connectors of a few metres between), and B is the stretch between the maps.
        val order = plan.layers.map { it.layer }.filter { it != RouteLayer.CONNECTOR }
        assertEquals(listOf(RouteLayer.DETAIL, RouteLayer.ROADS, RouteLayer.DETAIL), order)
        val km = plan.metersByLayer.mapValues { it.value / 1000 }
        assertEquals(78.2, km.getValue(RouteLayer.ROADS), 1.0) // 0.3516 to 1.0547 degrees
        // From (0.1, 0.1): 11.1 km north, 27.8 east to the edge, 78.2 on B, 27.5 on in the end's map, 11.1 south.
        assertEquals(155.7, plan.distanceM / 1000, 1.5)
        assertTrue(plan.timeS > 0)
        // B is never travelled inside a map: no B point in either map's tile.
        for (i in plan.route.points.indices) if (plan.layerAt(i) == RouteLayer.ROADS) {
            val p = plan.route.points[i]
            assertTrue(p.lon >= 0.3515 && p.lon <= 1.0548, "B point inside a map: $p")
        }
    }

    @Test
    fun spansCoverThePointsInOrder() {
        val plan = found(JoinedRouter(listOf(startMap(), endMap()), roads()).route(0.1, 0.1, 0.1, 1.3, TravelMode.DRIVE))
        assertEquals(0, plan.layers.first().first)
        assertEquals(plan.route.points.size - 1, plan.layers.last().last)
        for (k in 1 until plan.layers.size) assertEquals(plan.layers[k - 1].last, plan.layers[k].first)
        assertEquals(plan.distanceM, plan.layers.sumOf { it.distanceM }, 1.0)
        val json = plan.json()
        assertTrue(json.containsKey("layers") && json.containsKey("join") && json.containsKey("metersByLayer"))
        assertEquals(RouteLayer.DETAIL, plan.layerAt(0))
        assertEquals(RouteLayer.DETAIL, plan.layerAt(plan.route.points.size - 1))
    }

    @Test
    fun straightConnectorWhenAMapHasNoMajorRoadNearB() {
        // The start's map holds a minor road only, 11 km south of B: no transition, so the named fallback.
        val plan = found(JoinedRouter(listOf(startMap(withMotorway = false), endMap()), roads()).route(0.1, 0.1, 0.1, 1.3, TravelMode.DRIVE))
        val join = assertNotNull(plan.join)
        assertTrue(join.straight && join.straightRetry)
        val out = join.handovers.first { it.side == "out" }
        assertTrue(out.straight)
        assertNull(out.angleDeg)
        assertEquals(11.1, out.lengthM / 1000, 0.3)
        assertTrue(plan.layers.any { it.layer == RouteLayer.STRAIGHT })
        assertFalse(join.handovers.first { it.side == "in" }.straight)
    }

    @Test
    fun oneMapHoldingBothEndsRoutesAlone() {
        val plan = found(JoinedRouter(listOf(startMap(), endMap()), roads()).route(0.1, 0.1, 0.2, 0.3, TravelMode.DRIVE))
        assertNull(plan.join)
        assertTrue(plan.layers.isEmpty())
        assertEquals(RouteLayer.DETAIL, plan.layerAt(3))
        assertFalse(plan.json().containsKey("layers"))
    }

    @Test
    fun noRoadsLayerIsItsOwnFailure() {
        val r = JoinedRouter(listOf(startMap(), endMap()), null).route(0.1, 0.1, 0.1, 1.3, TravelMode.DRIVE)
        assertIs<RouteResult.Failed>(r)
        assertEquals(RouteFailure.ROADS_MISSING, r.reason)
        // Only drives cross between maps.
        val hike = JoinedRouter(listOf(startMap(), endMap()), roads()).route(0.1, 0.1, 0.1, 1.3, TravelMode.HIKE)
        assertIs<RouteResult.Failed>(hike)
        assertEquals(RouteFailure.NOT_CONNECTED, hike.reason)
    }

    @Test
    fun anEndOnNoMapIsOffTheNetwork() {
        val r = JoinedRouter(listOf(startMap(), endMap()), roads()).route(0.1, 0.1, 0.2, 0.8, TravelMode.DRIVE)
        assertIs<RouteResult.Failed>(r)
        assertEquals(RouteFailure.END_OFF_NETWORK, r.reason)
    }

    @Test
    fun angleIsTheSmallerWayRound() {
        assertEquals(10.0, JoinedRouter.angle(355.0, 5.0), 1e-9)
        assertEquals(180.0, JoinedRouter.angle(90.0, 270.0), 1e-9)
        assertEquals(90.0, JoinedRouter.angle(0.0, 90.0), 1e-9)
    }
}
