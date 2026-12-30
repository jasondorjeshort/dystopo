package io.github.jasondorjeshort.dystopo.routing

import io.github.jasondorjeshort.dystopo.geo.WebMercator
import io.github.jasondorjeshort.dystopo.gpx.TrackStats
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

    // ---- T578d: the pieces a joined drive lacks ----

    /**
     * Two maps of z11 blocks, each block a piece of its own, and what is [built] of them: the start's map holds columns 1024 and 1025,
     * the end's 1030 and 1031, both rows 1022 (north) and 1023; their borders lie at longitudes 0.1758 and 1.2305 and at latitude 0.1758.
     */
    private inner class Blocks(starts: List<WayLine>, ends: List<WayLine>, private val b: RoutingGraph = roads()) {
        private val files = listOf(starts, ends).flatMap { GraphTiler.split(graph(*it.toTypedArray())) }.associate { t ->
            val bytes = GraphTileFile.encode(GraphSource("piece-${t.x}-${t.y}", "p1-${t.x}-${t.y}", "", 14, 0L, drive = true), GraphTiler.ZOOM, listOf(t))
            (t.x to t.y) to PieceFile(t.x, t.y) { offset, length -> bytes.copyOfRange(offset.toInt().coerceAtMost(bytes.size), minOf(bytes.size.toLong(), offset + length).toInt()) }
        }
        val built = files.keys.toMutableSet()
        val met = MetGaps()

        /** Built, but answered by nobody yet: it does not hang together with the pieces at its end. */
        val apart = HashSet<Pair<Int, Int>>()
        private fun map(name: String, columns: IntRange): DetailLayer = DetailLayer(name, TiledGraph(
            emptyList(), find = { x, y -> files[x to y]?.takeIf { x in columns && (x to y) in built - apart } }, lacking = { x, y -> (x to y) in files && ((x to y) !in built || (x to y) in apart) },
        ), 11, (built - apart).filter { it.first in columns }.map { TileIds.fromZxy(11, it.first, it.second) }) // the ground of the pieces that answer, as on the phone
        fun route(toLon: Double = 1.3, met: MetGaps? = this.met, fits: (Long) -> Boolean = { true }, hoping: (RouteResult) -> Boolean = { true }, back: Boolean = false) =
            JoinedRouter(listOf(map("start", 1024..1025), map("end", 1030..1031)), b, met = met, fits = fits, hoping = hoping).route(0.1, if (back) toLon else 0.1, 0.1, if (back) 0.1 else toLon, TravelMode.DRIVE)

        /** The bytes of the pieces of the end's map, as their files' headers have them. */
        fun endBytes(): Long = built.filter { it.first >= 1030 }.sumOf { files.getValue(it).archive!!.entries.sumOf { e -> e.length.toLong() } }
        fun gaps() = met.gaps.map { it.x to it.y }
        fun hoped() = met.hope?.tiles

        /** Planned, what it met built, planned again, until it meets none: the pieces of each round and the last route. */
        fun rounds(toLon: Double = 1.3): Pair<List<List<Pair<Int, Int>>>, PlannedRoute> {
            val out = ArrayList<List<Pair<Int, Int>>>()
            while (true) {
                val r = route(toLon)
                if (gaps().isEmpty()) return out to found(r)
                assertTrue(out.size < 8 && gaps().none { it in built }, "round ${out.size}: ${gaps()}")
                out += gaps()
                built += gaps()
            }
        }
    }

    /** From (0.1, 0.1) east through the south-east block and north to the motorway; or round by the two northern ones, further. */
    private val starts = listOf(
        WayLine.of(minor, 0.1 to 0.1, 0.1 to 0.2, 0.2 to 0.2),
        WayLine.of(minor, 0.1 to 0.1, 0.3 to 0.1, 0.3 to 0.2, 0.2 to 0.2),
        WayLine.of(bMotorway, 0.2 to 0.2, 0.2 to 0.3514),
    )

    /** The motorway ends in the north-west block. From there south and east to (0.1, 1.3); or on by the north-east block and back, further. */
    private val ends = listOf(
        WayLine.of(bMotorway, 0.2 to 1.0549, 0.2 to 1.15),
        WayLine.of(minor, 0.2 to 1.15, 0.1 to 1.15, 0.1 to 1.3),
        WayLine.of(minor, 0.2 to 1.15, 0.2 to 1.4, 0.1 to 1.4, 0.1 to 1.3),
    )

    /** The case on the phone: the end's map has exits, and none of them leads to the end while two pieces are missing. */
    @Test
    fun exitsThatLeadNowhereForWantOfPiecesAreNoLastWord() {
        val w = Blocks(starts, ends)
        val whole = found(w.route())
        w.built -= setOf(1030 to 1023, 1031 to 1022)
        val r = assertIs<RouteResult.Failed>(w.route())
        assertEquals(RouteFailure.NOT_CONNECTED, r.reason)
        assertTrue((r.details["exits"] as Int) > 0 && (r.details["entries"] as Int) > 0, "$r")
        assertEquals(setOf(1030 to 1023, 1031 to 1022), w.gaps().toSet(), "what the roads to the end run into")
        for (g in w.met.gaps) assertTrue(g.bound <= whole.cost, "$g is bound over ${whole.cost}")
        val (rounds, plan) = w.rounds()
        assertEquals(1, rounds.size)
        assertEquals(whole.cost, plan.cost, 1e-6)
    }

    /** The search runs on over the end's map, so what it met there is asked for as what it met at the start is, in the one round. */
    @Test
    fun aPieceOfTheEndsMapThatTheSearchMetIsAskedFor() {
        val w = Blocks(starts, ends)
        val whole = found(w.route())
        w.built -= setOf(1025 to 1023, 1030 to 1023, 1031 to 1022)
        assertIs<RouteResult.Failed>(w.route())
        assertEquals(setOf(1025 to 1023, 1030 to 1023, 1031 to 1022), w.gaps().toSet())
        w.built += w.gaps()
        assertEquals(whole.cost, found(w.route()).cost, 1e-6)
        assertEquals(emptyList(), w.gaps())
    }

    @Test
    fun aDetourAtEitherEndMeetsThePieceThatWouldShortenIt() {
        for (hole in listOf(1025 to 1023, 1030 to 1023)) {
            val w = Blocks(starts, ends)
            val whole = found(w.route())
            assertEquals(emptyList(), w.gaps())
            w.built -= hole
            val round = found(w.route())
            assertTrue(round.distanceM > whole.distanceM + 10_000, "$hole: ${round.distanceM} m, ${whole.distanceM} m with it")
            assertEquals(listOf(hole), w.gaps())
            assertTrue(w.met.gaps.single().bound <= whole.cost, "never bound over the route it makes: ${w.met.gaps}, ${whole.cost}")
            assertEquals(listOf(listOf(hole)) to whole.cost, w.rounds().let { it.first to it.second.cost })
        }
    }

    /** T578e: no way from the start came to the piece, so the search did not meet it; the way there could be runs over it. */
    @Test
    fun aPieceOfTheEndsMapThatTheSearchDidNotMeetIsAskedForWhereABetterWayRunsOverIt() {
        val b = graph(
            WayLine.of(bMotorway, 0.2 to 0.0, 0.2 to 1.0), WayLine.of(bMotorway, 0.2 to 1.0, 0.2 to 1.06),
            WayLine.of(bMotorway, 0.2 to 1.0, 0.36 to 1.0, 0.36 to 1.24), WayLine.of(bMotorway, 0.36 to 1.24, 0.34 to 1.24),
            source = GraphSource("roads-z7-graph.idx", "b", "", 7, 0, drive = true),
        )
        val w = Blocks(starts, listOf(
            WayLine.of(bMotorway, 0.2 to 1.0549, 0.2 to 1.06),
            WayLine.of(minor, 0.2 to 1.06, 0.34 to 1.06, 0.34 to 1.08, 0.02 to 1.08, 0.02 to 1.1, 0.1 to 1.1),
            WayLine.of(bMotorway, 0.3514 to 1.24, 0.1 to 1.24, 0.1 to 1.1),
        ), b)
        val whole = found(w.route(1.1))
        val hole = 1031 to 1022
        w.built -= hole
        val near = found(w.route(1.1))
        assertTrue(near.cost > whole.cost * 1.05, "${near.cost} against ${whole.cost}")
        val exit = near.join!!.handovers.single { it.side == "in" }
        assertTrue(TrackStats.distanceM(exit.aLat, exit.aLon, 0.1, 1.1) < MetGaps.toTile(0.1, 1.1, hole.first, hole.second), "the hole lies beyond the exit taken")
        assertEquals(emptyList(), w.gaps())
        assertEquals(listOf(hole), w.hoped())
        assertTrue(w.met.hope!!.cost!! < near.cost)
        assertEquals(near.expanded, found(w.route(1.1, met = null)).expanded, "the answer is that of the search without it")
        w.built += hole
        assertEquals(whole.cost, found(w.route(1.1)).cost, 1e-6)
        assertNull(w.hoped(), "every piece is there: nothing is looked for")
    }

    /** T578e: the pieces of the way there could be, and no others; none where the route is as good as any over them. */
    @Test
    fun onlyThePiecesOfABetterWayAreHopedFor() {
        val w = Blocks(starts, ends)
        val whole = found(w.route())
        w.built -= setOf(1025 to 1023, 1030 to 1023)
        val round = found(w.route())
        assertTrue(round.cost > whole.cost)
        assertEquals(setOf(1025 to 1023, 1030 to 1023), w.hoped()!!.toSet())
        w.built += w.hoped()!!
        w.built -= 1031 to 1022
        assertEquals(whole.cost, found(w.route()).cost, 1e-6)
        assertEquals(emptyList(), w.hoped(), "the ways round are dearer: ${w.gaps()}")
        assertNull(w.met.hope!!.cost)
    }

    /** T578e: nothing that could be built leads there: then no piece is worth asking for, though the search met one. */
    @Test
    fun aDriveThatNoPieceCanJoinHopesForNone() {
        val w = Blocks(starts, listOf(WayLine.of(minor, 0.1 to 1.3, 0.1 to 1.35)), graph(WayLine.of(bMotorway, 0.2 to 0.36, 0.2 to 0.9), source = GraphSource("roads-z7-graph.idx", "b", "", 7, 0, drive = true)))
        w.built -= 1025 to 1023
        assertIs<RouteResult.Failed>(w.route())
        assertEquals(listOf(1025 to 1023), w.gaps())
        assertEquals(emptyList(), w.hoped())
    }

    /** T578e: a piece that is built and does not hang together with an end's yet is no wall: the way there could be runs over it to the one still to be built. */
    @Test
    fun aPieceThatStandsApartIsNoWall() {
        val w = Blocks(listOf(WayLine.of(minor, 0.1 to 0.1, 0.1 to 0.2, 0.2 to 0.2), WayLine.of(bMotorway, 0.2 to 0.2, 0.2 to 0.3514)), ends)
        w.built -= 1025 to 1023
        w.apart += 1025 to 1022
        assertTrue(found(w.route()).join!!.straight, "no road out of the one block that is there")
        assertTrue((1025 to 1023) in w.hoped()!!, "${w.hoped()}")
    }

    /** T578e: no way hoped for, and still a piece helps: [r] is no answer to leave the asking at, and with [built] the drive is there. */
    private fun assertNotRuledOut(r: RouteResult, met: MetGaps, piece: Pair<Int, Int>, built: () -> RouteResult) {
        assertTrue(r is RouteResult.Failed || (r as RouteResult.Found).plan.join!!.straight, "$r")
        assertEquals(emptyList(), met.hope!!.tiles)
        assertTrue(piece in met.gaps.map { it.x to it.y }, "${met.gaps}")
        assertFalse(met.hope!!.none(r), "a piece that was met may still help")
        val then = built()
        assertIs<RouteResult.Found>(then, "$then")
    }

    /** T578e, T613: an end no major road reaches takes a straight line, which the second search does not draw: the piece missing at the other end is met all the same. Both ways round. */
    @Test
    fun aPieceIsNotRuledOutWhereTheOtherEndNeedsAStraightLine() {
        val hole = setOf(1025 to 1022, 1025 to 1023)
        for (back in listOf(false, true)) {
            val w = Blocks(listOf(WayLine.of(minor, 0.1 to 0.1, 0.1 to 0.2, 0.2 to 0.2), WayLine.of(bMotorway, 0.2 to 0.2, 0.2 to 0.3514)), listOf(WayLine.of(minor, 0.1 to 1.0549, 0.1 to 1.35)))
            w.built -= hole
            assertNotRuledOut(w.route(back = back), w.met, 1025 to 1023) { w.built += hole; w.route(back = back, met = null) }
            assertEquals(listOf(if (back) "out" else "in"), straightSides(found(w.route(back = back, met = null))), "the end's own line stays, the other end's goes")
        }
    }

    /** T578e: the missing block's road meets the major roads beyond its border, within 150 m of it or 2 km on: no major road runs over the block, and the second search finds no way out of it. */
    @Test
    fun aPieceIsNotRuledOutWhoseRoadMeetsTheMajorRoadsOutsideIt() {
        for (west in listOf(0.3525, 0.37)) {
            val w = Blocks(listOf(WayLine.of(minor, 0.1 to 0.1, 0.1 to 0.2, 0.2 to 0.2), WayLine.of(bMotorway, 0.2 to 0.2, 0.2 to eastEdge - 1e-6)), ends, graph(WayLine.of(bMotorway, 0.2 to west, 0.2 to 0.7), WayLine.of(bMotorway, 0.2 to 0.7, 0.2 to 1.5), source = GraphSource("roads-z7-graph.idx", "b", "", 7, 0, drive = true)))
            w.built -= setOf(1025 to 1022, 1025 to 1023)
            assertNotRuledOut(w.route(), w.met, 1025 to 1023) { w.built += setOf(1025 to 1022, 1025 to 1023); w.route(met = null) }
            assertFalse(found(w.route(met = null)).join!!.straight, "from $west")
        }
    }

    /** T578e: who plans may know that no piece helps this answer: then the second search is not made. */
    @Test
    fun noWayIsLookedForWhereNoneIsWanted() {
        val w = Blocks(starts, ends)
        w.built -= 1025 to 1023
        var asked = 0
        val all = found(w.route(fits = { asked++; true }))
        val with = asked
        asked = 0
        assertEquals(all.cost, found(w.route(fits = { asked++; true }, hoping = { false })).cost)
        assertTrue(asked < with, "$asked of $with")
        assertEquals(emptyList(), w.hoped())
    }

    /** Wherever the memory ends, the drive is a failed one and asks for no pieces; each piece of the end's map is asked for before it is read, one by one (T578e). */
    @Test
    fun aDriveThatDoesNotFitTheMemoryIsAFailedOneAndTheNextIsPlanned() {
        val w = Blocks(starts, ends)
        val whole = found(w.route())
        val asked = ArrayList<Long>()
        assertEquals(whole.cost, found(w.route(fits = { asked += it; true })).cost, 1e-6)
        assertTrue(asked.size >= 4, "a piece at each end, the end's map and the arrays: $asked")
        assertTrue(asked.all { it > 0 })
        val end = (w.endBytes() * JoinedRouter.HEAP_PER_FILE_BYTE).toLong()
        val parts = asked.filter { it < end - 4 } // the arrays are larger here
        assertTrue(parts.size >= 4 && parts.sum() >= end - 4, "the end's map: $end in $asked")
        w.built -= 1025 to 1023
        asked.clear()
        val round = found(w.route(fits = { asked += it; true }, hoping = { false }))
        assertEquals(listOf(1025 to 1023), w.gaps())
        // T578e: the search for the way there could be asks too, and a no ends that one alone.
        var k = 0
        assertEquals(round.cost, found(w.route(fits = { k++ < asked.size })).cost)
        assertTrue(k > asked.size, "it asks for its arrays: $k")
        assertNull(w.hoped())
        assertEquals(listOf(1025 to 1023), w.gaps(), "what the first one met is still known")
        for (n in asked.indices) {
            var k = 0
            val r = assertIs<RouteResult.Failed>(w.route(fits = { k++ < n }), "question $n")
            assertEquals(RouteFailure.SEARCH_LIMIT to JoinedRouter.NO_MEMORY, r.reason to r.details["reason"])
            assertEquals(n + 1, k, "nothing is searched after the first no")
            assertEquals(emptyList(), w.gaps())
        }
    }

    @Test
    fun aDriveWithEveryPieceAsksForNoneAndSearchesNoMore() {
        val w = Blocks(starts, ends)
        val plain = found(w.route(met = null))
        val with = found(w.route())
        assertEquals(emptyList(), w.gaps())
        assertEquals(plain.expanded to plain.memory["searchNodes"], with.expanded to with.memory["searchNodes"])
    }

    /** What is missing at either end is noted by the one search there is: it looks at no more junctions for that and keeps nothing for them. */
    @Test
    fun notingThePiecesThatAreMissingCostsTheSearchNothing() {
        for (hole in listOf(1025 to 1023, 1030 to 1023)) {
            val w = Blocks(starts, ends)
            w.built -= hole
            val plain = found(w.route(met = null))
            val with = found(w.route())
            assertEquals(listOf(hole), w.gaps())
            assertEquals(plain.expanded to plain.memory, with.expanded to with.memory)
        }
    }

    // ---- T613: areas in blocks that touch are one map on the phone ----

    /** An area: its lines, on the z14 tiles from ([south], [west]) to ([north], [east]), which are about 0.022 degrees square here. */
    private class Area(val south: Double, val west: Double, val north: Double, val east: Double, vararg val lines: WayLine) {
        val tiles: List<Long> get() {
            fun x(lon: Double) = floor(WebMercator.lonToX(lon, 14)).toInt()
            fun y(lat: Double) = floor(WebMercator.latToY(lat, 14)).toInt()
            return (x(west)..x(east)).flatMap { x -> (y(north)..y(south)).map { y -> TileIds.fromZxy(14, x, y) } }
        }
    }

    /** [areas] as the phone holds them, in routing pieces: each a map of its own ([apart], as up to v0.1.60), or all one map, as blocks that touch make it. */
    private inner class Phone(private val b: RoutingGraph, private vararg val areas: Area) {
        private val files = GraphTiler.split(graph(*areas.flatMap { it.lines.toList() }.toTypedArray())).associate { t ->
            val bytes = GraphTileFile.encode(GraphSource("piece-${t.x}-${t.y}", "p1-${t.x}-${t.y}", "", 14, 0L, drive = true), GraphTiler.ZOOM, listOf(t))
            (t.x to t.y) to PieceFile(t.x, t.y) { offset, length -> bytes.copyOfRange(offset.toInt().coerceAtMost(bytes.size), minOf(bytes.size.toLong(), offset + length).toInt()) }
        }
        val built = files.keys.toMutableSet()

        private fun pieces(of: Set<Pair<Int, Int>>) = TiledGraph(
            emptyList(), find = { x, y -> files[x to y]?.takeIf { (x to y) in of && (x to y) in built } }, lacking = { x, y -> (x to y) in of && (x to y) in files && (x to y) !in built },
        )

        private fun blocks(a: Area) = a.tiles.map { TileIds.toZxy(it) }.map { (it.x shr 3) to (it.y shr 3) }.toSet()

        fun route(from: Pair<Double, Double>, to: Pair<Double, Double>, apart: Boolean = false, maxSettled: Int = Router.DEFAULT_MAX_SETTLED, met: MetGaps? = null, fits: (Long) -> Boolean = { true }): RouteResult {
            val maps = if (apart) areas.mapIndexed { i, a -> DetailLayer("area $i", pieces(blocks(a)), 14, a.tiles) }
            else listOf(DetailLayer("area 0", pieces(files.keys), 14, areas.flatMap { it.tiles }))
            return JoinedRouter(maps, b, maxSettled = maxSettled, met = met, fits = fits).route(from.first, from.second, to.first, to.second, TravelMode.DRIVE)
        }
    }

    private val oneway = WayAttrs(WayClass.MINOR, Surface.PAVED, flags = WayAttrs.ONEWAY)

    /** The start: a minor road north to the motorway, which leaves the area east and west. Block 1024. */
    private val startArea = Area(0.09, 0.045, 0.15, 0.13, WayLine.of(minor, 0.1 to 0.09, 0.15 to 0.09), WayLine.of(bMotorway, 0.15 to 0.04396, 0.15 to 0.09, 0.15 to 0.13182))
    private val start = 0.1 to 0.09

    /** An area on a branch of the major roads that ends in it. Block 1025. */
    private val branchArea = Area(0.135, 0.22, 0.15, 0.26, WayLine.of(bMotorway, 0.1538 to 0.24, 0.14 to 0.24), WayLine.of(minor, 0.14 to 0.24, 0.14 to 0.25))

    /** The end: minor roads alone, one of them to the west edge, some 17 km south of the major roads. Block 1026. */
    private fun islandArea(vararg lines: WayLine) = Area(0.001, 0.396, 0.043, 0.439, *lines)
    private val island = islandArea(WayLine.of(minor, 0.02 to 0.39552, 0.02 to 0.42), WayLine.of(minor, 0.02 to 0.42, 0.03 to 0.42))
    private val end = 0.03 to 0.42

    /** B: through the start's area, then along latitude 0.17 past the others, with the branch. */
    private fun northRoads() = graph(
        WayLine.of(bMotorway, 0.15 to 0.0, 0.15 to 0.16, 0.17 to 0.16, 0.17 to 0.24), WayLine.of(bMotorway, 0.17 to 0.24, 0.17 to 0.6), WayLine.of(bMotorway, 0.17 to 0.24, 0.14 to 0.24),
        source = GraphSource("roads-z7-graph.idx", "b", "", 7, 0, drive = true),
    )

    private fun straightSides(p: PlannedRoute) = p.join!!.handovers.filter { it.straight }.map { it.side }

    /** The red of the sweep of 2026-12-27: US 12 to Paradise with a third area beside them. The branch's exits led nowhere, and the end got no straight line. */
    @Test
    fun anEndNoMajorRoadReachesIsJoinedByAStraightLineBesideOtherAreasToo() {
        val w = Phone(northRoads(), startArea, branchArea, island)
        val apart = found(w.route(start, end, apart = true))
        assertEquals(listOf("in"), straightSides(apart))
        val one = found(w.route(start, end))
        assertEquals(listOf("in"), straightSides(one))
        assertEquals(apart.distanceM, one.distanceM, 0.5)
        assertEquals(apart.cost, one.cost, 1e-3)
        assertEquals(apart.layers.map { it.layer }, one.layers.map { it.layer })
    }

    /** The start has no such fault: the ways out are counted as the search comes to them, so those of other areas never were. */
    @Test
    fun aStartNoMajorRoadReachesIsJoinedByAStraightLineBesideOtherAreasToo() {
        val w = Phone(northRoads(), startArea, branchArea, island)
        val apart = found(w.route(end, start, apart = true))
        val one = found(w.route(end, start))
        assertEquals(listOf("out") to listOf("out"), straightSides(apart) to straightSides(one))
        assertEquals(apart.cost, one.cost, 1e-3)
        // Its road to the major roads is one-way, towards the start: there is no way out by it.
        val primary = WayAttrs(WayClass.PRIMARY, Surface.PAVED, flags = WayAttrs.ONEWAY)
        val inward = Area(0.09, 0.396, 0.15, 0.439, WayLine.of(primary, 0.15 to 0.39552, 0.15 to 0.42), WayLine.of(primary, 0.15 to 0.42, 0.1 to 0.42), WayLine.of(minor, 0.1 to 0.42, 0.1 to 0.4394))
        val v = Phone(eastRoads(), startArea, branchArea, inward)
        assertEquals(listOf("out"), straightSides(found(v.route(0.1 to 0.42, start))))
        assertEquals(emptyList(), straightSides(found(v.route(start, 0.1 to 0.42))), "that way it is open")
    }

    /** [northRoads] with a second branch, to the west edge of an area at latitude 0.15 in block 1026. */
    private fun eastRoads() = graph(
        WayLine.of(bMotorway, 0.15 to 0.0, 0.15 to 0.16, 0.17 to 0.16, 0.17 to 0.24), WayLine.of(bMotorway, 0.17 to 0.24, 0.17 to 0.37), WayLine.of(bMotorway, 0.17 to 0.24, 0.14 to 0.24),
        WayLine.of(bMotorway, 0.17 to 0.37, 0.15 to 0.38, 0.15 to 0.42),
        source = GraphSource("roads-z7-graph.idx", "b", "", 7, 0, drive = true),
    )

    /** The walk from the end goes against the one-ways: a road that only leaves the end brings nobody to it, and one that leads to it does. */
    @Test
    fun theRoadsToTheEndAreFollowedAgainstTheirDirection() {
        val primary = WayAttrs(WayClass.PRIMARY, Surface.PAVED)
        fun east(link: WayLine) = Area(0.09, 0.396, 0.15, 0.439, WayLine.of(primary, 0.15 to 0.39552, 0.15 to 0.42), link, WayLine.of(minor, 0.1 to 0.42, 0.1 to 0.4394))
        val to = 0.1 to 0.42
        val leads = found(Phone(eastRoads(), startArea, branchArea, east(WayLine.of(oneway, 0.15 to 0.42, 0.1 to 0.42))).route(start, to))
        assertEquals(emptyList(), straightSides(leads))
        assertFalse(leads.join!!.straightRetry)
        val leaves = found(Phone(eastRoads(), startArea, branchArea, east(WayLine.of(oneway, 0.1 to 0.42, 0.15 to 0.42))).route(start, to))
        assertEquals(listOf("in"), straightSides(leaves))
    }

    /** Where the end's roads run into a block whose piece is still to be built, nobody knows yet that no major road reaches them. */
    @Test
    fun noStraightLineWhileTheRoadsToTheEndRunIntoAMissingPiece() {
        val beside = Area(0.001, 0.33, 0.043, 0.35, WayLine.of(minor, 0.02 to 0.332, 0.02 to 0.39552))
        val held = Area(0.001, 0.352, 0.043, 0.395)
        val w = Phone(northRoads(), startArea, branchArea, island, beside, held)
        assertEquals(listOf("in"), straightSides(found(w.route(start, end))))
        w.built -= 1025 to 1023
        val met = MetGaps()
        val r = assertIs<RouteResult.Failed>(w.route(start, end, met = met))
        assertEquals(RouteFailure.NOT_CONNECTED, r.reason)
        assertEquals("missing", r.details["endRoads"])
        assertTrue((1025 to 1023) in met.gaps.map { it.x to it.y }, "T578e: the walk from the end met it, so it is asked for: ${met.gaps}")
        assertEquals("no route across the major roads joins the two ends", r.message, "one map is not named twice")
    }

    /** At its bound, or with no memory to be had, the walk says so, and the answer is the one there was. */
    @Test
    fun aWalkFromTheEndThatIsCutShortAllowsNoStraightLine() {
        val w = Phone(northRoads(), startArea, branchArea, island)
        val long = islandArea(WayLine.of(minor, 0.02 to 0.39552, 0.02 to 0.42), *(0 until 60).map { WayLine.of(minor, 0.02 + it * 3e-4 to 0.42, 0.0203 + it * 3e-4 to 0.42) }.toTypedArray(),
            *(1 until 60).map { WayLine.of(minor, 0.02 + it * 3e-4 to 0.42, 0.02 + it * 3e-4 to 0.4205) }.toTypedArray())
        val r = assertIs<RouteResult.Failed>(Phone(northRoads(), startArea, branchArea, long).route(start, 0.037 to 0.42, maxSettled = 30))
        assertEquals("limit", r.details["endRoads"])
        var asked = 0
        found(w.route(start, end, fits = { asked++; true }))
        val ends = (0 until asked).map { n -> var k = 0; assertIs<RouteResult.Failed>(w.route(start, end, fits = { k++ != n }), "question $n") }
        val walks = ends.filter { it.reason == RouteFailure.NOT_CONNECTED }
        assertTrue(walks.isNotEmpty() && walks.all { it.details["endRoads"] == "memory" }, "$ends")
        assertTrue((ends - walks.toSet()).all { JoinedRouter.short(it) }, "$ends")
    }

    /** A drive on past a third area, which lies on the major road between the two ends: its ground is not the ends' map, and the major roads go on through it. */
    @Test
    fun aThirdAreaOnTheMajorRoadDoesNotCloseIt() {
        val b = graph(WayLine.of(bMotorway, 0.15 to 0.0, 0.15 to 0.18, 0.15 to 0.3, 0.15 to 0.6), WayLine.of(bMotorway, 0.15 to 0.18, 0.2 to 0.18), WayLine.of(bMotorway, 0.15 to 0.3, 0.2 to 0.3), source = GraphSource("roads-z7-graph.idx", "b", "", 7, 0, drive = true))
        val between = Area(0.135, 0.22, 0.15, 0.26, WayLine.of(bMotorway, 0.15 to 0.21974, 0.15 to 0.26366))
        val east = Area(0.09, 0.396, 0.15, 0.439, WayLine.of(bMotorway, 0.15 to 0.39552, 0.15 to 0.42, 0.15 to 0.43944), WayLine.of(minor, 0.15 to 0.42, 0.1 to 0.42))
        val w = Phone(b, startArea, between, east)
        for ((from, to) in listOf(start to (0.1 to 0.42), (0.1 to 0.42) to start)) {
            val apart = found(w.route(from, to, apart = true))
            assertEquals(emptyList(), straightSides(apart))
            val one = found(w.route(from, to))
            assertEquals(emptyList(), straightSides(one))
            assertEquals(apart.cost, one.cost, 1e-3)
        }
    }
}
