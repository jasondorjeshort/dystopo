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
    fun theJoinCrossesARoadCutAtABlocksEdgeInRoutingPieces() {
        // T577: the start's map as two routing pieces; its road to B is cut at their border with the ends [apart] metres apart.
        val edge = 0.17578125 // the z11 border 1025
        val primary = WayAttrs(WayClass.PRIMARY, Surface.PAVED, name = "Main Road")
        fun piece(x: Int, vararg lines: WayLine): GraphTileArchive {
            val g = graph(*lines, source = GraphSource("piece-$x", "p1-$x", "", 14, 0, drive = true))
            return GraphTileFile.open(GraphTileFile.encode(g))
        }
        fun plan(apart: Double): RouteResult {
            val lat = 0.2 + apart / 111_195
            val west = piece(1024, WayLine.of(minor, 0.1 to 0.1, 0.2 to 0.1), WayLine.of(primary, 0.2 to 0.1, 0.2 to edge))
            val east = piece(1025, WayLine.of(primary, lat to edge, lat to 0.3514))
            val map = DetailLayer("start", TiledGraph(listOf(west, east)), 10, listOf(tile(0.1, 0.1)))
            return JoinedRouter(listOf(map, endMap()), roads(), straightMaxM = 0.0).route(0.1, 0.1, 0.1, 1.3, TravelMode.DRIVE)
        }
        for (apart in listOf(0.0, 1.5, 2.7)) assertEquals(listOf("out", "in"), assertNotNull(found(plan(apart)).join).handovers.map { it.side }, "$apart m")
        assertIs<RouteResult.Failed>(plan(3.6), "3.6 m apart is no join")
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
    fun anEndOnNoMapJoinsBByANamedStraightLine() {
        // T465 (ADR 0073 as amended 2026-12-05): the end at (0.25, 0.8) lies on no map, 5.6 km north of B: a straight line from B.
        val plan = found(JoinedRouter(listOf(startMap(), endMap()), roads()).route(0.1, 0.1, 0.25, 0.8, TravelMode.DRIVE))
        val join = assertNotNull(plan.join)
        assertEquals("start", join.startMap)
        assertEquals(JoinedRouter.NO_MAP, join.endMap)
        assertTrue(join.straight)
        val `in` = join.handovers.single { it.side == "in" }
        assertTrue(`in`.straight)
        assertEquals(5.6, `in`.lengthM / 1000, 0.2)
        assertEquals(0.25, `in`.aLat, 1e-6)
        assertEquals(listOf(RouteLayer.DETAIL, RouteLayer.ROADS, RouteLayer.STRAIGHT), plan.layers.map { it.layer }.filter { it != RouteLayer.CONNECTOR })
        val last = plan.route.points.last()
        assertEquals(0.25, last.lat, 1e-5)
        assertEquals(0.8, last.lon, 1e-5)
        // The start on no map, the other way round.
        val back = found(JoinedRouter(listOf(startMap(), endMap()), roads()).route(0.25, 0.8, 0.1, 0.1, TravelMode.DRIVE))
        assertEquals(JoinedRouter.NO_MAP, back.join!!.startMap)
        assertEquals(RouteLayer.STRAIGHT, back.layers.first().layer)
        // Both ends on no map: B alone between two straight lines.
        val both = found(JoinedRouter(listOf(startMap(), endMap()), roads()).route(0.25, 0.45, 0.25, 0.95, TravelMode.DRIVE))
        assertEquals(listOf(RouteLayer.STRAIGHT, RouteLayer.ROADS, RouteLayer.STRAIGHT), both.layers.map { it.layer })
    }

    @Test
    fun anEndOnNoMapIsOffTheNetworkWithoutBOrBeyondTheStraightReach() {
        val none = JoinedRouter(listOf(startMap(), endMap()), null).route(0.1, 0.1, 0.25, 0.8, TravelMode.DRIVE)
        assertIs<RouteResult.Failed>(none)
        assertEquals(RouteFailure.END_OFF_NETWORK, none.reason, "with no B the card offers the roads")
        // 0.7 degrees (78 km) north of B: past the 40 km reach.
        val far = JoinedRouter(listOf(startMap(), endMap()), roads()).route(0.1, 0.1, 0.9, 1.2, TravelMode.DRIVE)
        assertIs<RouteResult.Failed>(far)
        assertEquals(RouteFailure.END_OFF_NETWORK, far.reason)
        assertTrue(far.message.contains("no downloaded map"), far.message)
        // A hike never crosses on B.
        val hike = JoinedRouter(listOf(startMap(), endMap()), roads()).route(0.1, 0.1, 0.25, 0.8, TravelMode.HIKE)
        assertIs<RouteResult.Failed>(hike)
        assertEquals(RouteFailure.END_OFF_NETWORK, hike.reason)
        // An end inside a map with no road near it stays off the network (the map holds it).
        val inMap = JoinedRouter(listOf(startMap(), endMap()), roads()).route(0.1, 0.1, 0.05, 1.1, TravelMode.DRIVE)
        assertIs<RouteResult.Failed>(inMap)
        assertEquals(RouteFailure.END_OFF_NETWORK, inMap.reason)
    }

    // ---- T435's ruling on ADR 0073's 2a trigger: the map-edge transition ----

    private val secondary = WayAttrs(WayClass.SECONDARY, Surface.PAVED)

    /** The start tile's east edge (longitude of tile x 513 at z10). */
    private val eastEdge = WebMercator.xToLon(513.0, 10)

    /** A start map with no primary road: a minor road north from (0.1, 0.1) to [lat], then a secondary road east to [toLon]. */
    private fun edgeMap(lat: Double, toLon: Double, vararg more: WayLine): DetailLayer {
        val g = graph(WayLine.of(minor, 0.1 to 0.1, lat to 0.1), WayLine.of(secondary, lat to 0.1, lat to toLon), *more)
        return DetailLayer("start", WholeGraph(g), 10, listOf(tile(0.1, 0.1)))
    }

    @Test
    fun edgeTransitionTakenWhereASecondaryRoadLeavesTheMap() {
        // The secondary road leaves the map's east edge at latitude 0.18, 2.2 km south of B.
        val plan = found(JoinedRouter(listOf(edgeMap(0.18, eastEdge - 1e-6), endMap()), roads()).route(0.1, 0.1, 0.1, 1.3, TravelMode.DRIVE))
        val join = assertNotNull(plan.join)
        assertFalse(join.straight)
        val out = join.handovers.first { it.side == "out" }
        assertTrue(out.edge)
        assertEquals(RouteLayer.EDGE, out.kind)
        assertEquals(WayClass.SECONDARY, out.aClass)
        assertEquals(2.2, out.lengthM / 1000, 0.1)
        assertTrue(out.angleDeg!! <= JoinedRouter.MAX_ANGLE_DEG)
        assertEquals(listOf(2.2), join.edgeM.map { kotlin.math.round(it / 100) / 10 })
        assertTrue(plan.layers.any { it.layer == RouteLayer.EDGE })
        assertTrue(RouteLayer.EDGE.approximate)
        assertTrue(plan.json().let { (it["join"] as Map<*, *>)["edgeM"] != null })
    }

    @Test
    fun edgeTransitionRefusedForItsHeading() {
        // The nearest B is the south end of a branch running north-west, away from the road's heading east (92 degrees):
        // refused, and nothing else leaves the map toward B, so no route.
        val b = graph(
            WayLine.of(bMotorway, 0.2 to 0.0, 0.2 to 0.7),
            WayLine.of(bMotorway, 0.2 to 0.7, 0.2 to 1.5),
            WayLine.of(bMotorway, 0.18 to 0.37, 0.4 to 0.362, 0.4 to 0.7, 0.2 to 0.7),
            source = GraphSource("roads-z7-graph.idx", "b", "", 7, 0, drive = true),
        )
        val r = JoinedRouter(listOf(edgeMap(0.18, eastEdge - 1e-6), endMap()), b).route(0.1, 0.1, 0.1, 1.3, TravelMode.DRIVE)
        if (r is RouteResult.Found) assertTrue(r.plan.join!!.edgeM.isEmpty(), "no edge transition: ${r.plan.join}")
        else assertEquals(RouteFailure.NOT_CONNECTED, (r as RouteResult.Failed).reason)
    }

    @Test
    fun edgeTransitionRefusedBeyondFiveKilometres() {
        // Leaving at latitude 0.15: B is 5.6 km away, past the 5 km reach; the named straight fallback takes it instead.
        val plan = found(JoinedRouter(listOf(edgeMap(0.15, eastEdge - 1e-6), endMap()), roads()).route(0.1, 0.1, 0.1, 1.3, TravelMode.DRIVE))
        val join = assertNotNull(plan.join)
        assertTrue(join.edgeM.isEmpty())
        assertTrue(join.straight)
    }

    @Test
    fun deadEndInsideTheMapIsNeverAnEdge() {
        // The secondary road ends 1.3 km inside the map (2.6 km from B): not a road leaving the map. Only a minor road leaves
        // (east at latitude 0.1), so the route takes the named straight fallback from it, never an edge connector.
        val plan = found(JoinedRouter(listOf(edgeMap(0.18, 0.34, WayLine.of(minor, 0.1 to 0.1, 0.1 to eastEdge - 1e-6)), endMap()), roads())
            .route(0.1, 0.1, 0.1, 1.3, TravelMode.DRIVE))
        val join = assertNotNull(plan.join)
        assertTrue(join.edgeM.isEmpty())
        assertTrue(join.straight)
        assertTrue(join.handovers.first { it.side == "out" }.aLat < 0.11)
    }

    @Test
    fun angleIsTheSmallerWayRound() {
        assertEquals(10.0, JoinedRouter.angle(355.0, 5.0), 1e-9)
        assertEquals(180.0, JoinedRouter.angle(90.0, 270.0), 1e-9)
        assertEquals(90.0, JoinedRouter.angle(0.0, 90.0), 1e-9)
    }
}
