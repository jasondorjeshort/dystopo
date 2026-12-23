package io.github.jasondorjeshort.dystopo.routing

import io.github.jasondorjeshort.dystopo.dem.Terrarium
import io.github.jasondorjeshort.dystopo.geo.WebMercator
import io.github.jasondorjeshort.dystopo.gpx.TrackStats
import io.github.jasondorjeshort.dystopo.mvt.Feature
import io.github.jasondorjeshort.dystopo.mvt.Geometry
import io.github.jasondorjeshort.dystopo.mvt.Layer
import io.github.jasondorjeshort.dystopo.mvt.TilePoint
import io.github.jasondorjeshort.dystopo.mvt.Value
import io.github.jasondorjeshort.dystopo.mvt.VectorTile
import io.github.jasondorjeshort.dystopo.pmtiles.ByteSink
import io.github.jasondorjeshort.dystopo.pmtiles.TileIds
import io.github.jasondorjeshort.dystopo.tiles.ArgbImage
import io.github.jasondorjeshort.dystopo.tiles.ImageDecoder
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * T456 (ADR 0049 C, proposal 0081): the routing graph built one z11 partition at a time. The network is [RainierRoutingTest]'s
 * Paradise fixture written into vector tiles, as a pack or an area holds it; Paradise to Panorama Point crosses the z11 row
 * border at about 46.7988 N and the Sunrise path lies one z11 column east, so the fixture spans three partitions.
 */
class PartitionedGraphBuildTest {
    private val rainier = RainierRoutingTest()

    private fun props(a: WayAttrs): Map<String, Value> {
        val m = LinkedHashMap<String, Value>()
        val (cls, sub) = when (a.cls) {
            WayClass.PATH -> "path" to "path"
            WayClass.FOOTWAY -> "path" to "footway"
            else -> a.cls.label to null
        }
        m["class"] = Value.StringValue(cls)
        sub?.let { m["subclass"] = Value.StringValue(it) }
        a.name?.let { m["name"] = Value.StringValue(it) }
        m["surface"] = Value.StringValue(if (a.surface == Surface.PAVED) "paved" else "unpaved")
        return m
    }

    /**
     * [lines] written into tiles of zoom [z] over their boxes (every tile carries the whole line; the builder clips). With
     * [jitter], each tile moves its copy by a few units of its own (up to [jitter] of 4096 a side, deterministic per tile), as
     * two real tiles simplify one line differently, so the two sides of a border are cut a few centimetres apart.
     */
    private fun tilesOf(lines: List<WayLine>, z: Int, jitter: Int = 0): Map<Long, ByteArray> {
        val features = HashMap<Long, ArrayList<Feature>>()
        for (l in lines) {
            val xs = DoubleArray(l.lons.size) { WebMercator.lonToX(l.lons[it], z) * 4096 }
            val ys = DoubleArray(l.lats.size) { WebMercator.latToY(l.lats[it], z) * 4096 }
            for (ty in floor(ys.min() / 4096).toInt()..floor(ys.max() / 4096).toInt()) for (tx in floor(xs.min() / 4096).toInt()..floor(xs.max() / 4096).toInt()) {
                val jx = if (jitter == 0) 0 else ((tx * 7919 + ty * 104729) % (2 * jitter + 1)) - jitter
                val jy = if (jitter == 0) 0 else ((tx * 104729 + ty * 7919) % (2 * jitter + 1)) - jitter
                val pts = xs.indices.map { TilePoint((xs[it] - tx * 4096.0).roundToInt() + jx, (ys[it] - ty * 4096.0).roundToInt() + jy) }
                features.getOrPut(TileIds.fromZxy(z, tx, ty)) { ArrayList() } += Feature(null, props(l.attrs), Geometry.Lines(listOf(pts)))
            }
        }
        return features.mapValues { (_, f) -> VectorTile(listOf(Layer("transportation", f, 4096))).encode() }
    }

    private val midLat = 46.85

    private fun onePass(tiles: Map<Long, ByteArray>, z: Int = 14): RoutingGraph =
        RoutingGraphBuilder(rainier.cone, "idw").build(z, tiles.keys, midLat, "paradise", "fixture", 0L) { tz, tx, ty -> tiles[TileIds.fromZxy(tz, tx, ty)] }

    private fun partitioned(
        tiles: Map<Long, ByteArray>, staging: GraphStaging = MemoryGraphStaging(), stopAfter: Int = Int.MAX_VALUE, fingerprint: String = "fixture",
    ): Pair<PartitionedGraphBuild.Result, ByteArray> {
        val out = ArrayList<ByteArray>()
        val input = PartitionedGraphBuild.Input(14, tiles.keys.sorted(), midLat, GraphSource("paradise", fingerprint, "idw", 14, 0L, drive = true)) { tz, tx, ty -> tiles[TileIds.fromZxy(tz, tx, ty)] }
        val r = PartitionedGraphBuild(rainier.cone, "idw").build(input, staging, ByteSink { out += it }, stopAfter)
        return r to out.fold(ByteArray(0)) { a, b -> a + b }
    }

    private fun found(r: RouteResult): PlannedRoute {
        assertIs<RouteResult.Found>(r, "expected a route, got $r")
        return r.plan
    }

    private fun paradiseToPanorama(router: Router) = found(router.route(46.7864, -121.7366, 46.8024, -121.7289, TravelMode.HIKE))

    /** The farthest any point of [a] lies from [b]'s line, both ways (metres, at the points). */
    private fun hausdorffM(a: PlannedRoute, b: PlannedRoute): Double {
        fun one(p: PlannedRoute, q: PlannedRoute) = p.route.points.maxOf { x -> q.route.points.minOf { y -> TrackStats.distanceM(x.lat, x.lon, y.lat, y.lon) } }
        return maxOf(one(a, b), one(b, a))
    }

    @Test
    fun theHilbertCurveKeepsEachPartitionsTilesTogether() {
        // Every z14 tile of a 3 by 3 block of z11 tiles: each partition's 64 ids are consecutive, so the partitions in the
        // order of their first id read the tiles in the one pass's order.
        val ids = ArrayList<Long>()
        for (y in 722 * 8 - 8 until 722 * 8 + 16) for (x in 331 * 8 - 8 until 331 * 8 + 16) ids += TileIds.fromZxy(14, x, y)
        assertTrue(PartitionedGraphBuild.onePassOrder(14, ids))
        val parts = PartitionedGraphBuild.partitions(14, ids)
        assertEquals(9, parts.size)
        assertTrue(parts.all { it.ids.size == 64 })
        assertEquals(ids.sorted(), parts.flatMap { it.ids })
    }

    @Test
    fun theOneBuildByPartitionsIsTheOnePassFile() {
        for (jitter in listOf(0, 1)) {
            val tiles = tilesOf(rainier.lines(), 14, jitter)
            assertTrue(PartitionedGraphBuild.partitions(14, tiles.keys).size >= 3, "the fixture spans partitions")
            val whole = onePass(tiles)
            val expected = GraphTileFile.encode(whole)
            val (r, bytes) = partitioned(tiles)
            assertTrue(r.complete)
            assertTrue(r.onePassOrder)
            assertTrue(r.reports.sumOf { it.joins } > 0, "lines cross the partitions' borders")
            assertEquals(0, r.reports.sumOf { it.interiorJoins })
            assertEquals(expected.size, bytes.size, "jitter $jitter")
            assertContentEquals(expected, bytes, "jitter $jitter: the partitioned file is the one pass's, byte for byte")
            // So the golden route is the one pass's: Paradise to Panorama Point across the row border.
            val a = paradiseToPanorama(TileRouter(TiledGraph(listOf(GraphTileFile.open(expected)))))
            val b = paradiseToPanorama(TileRouter(TiledGraph(listOf(GraphTileFile.open(bytes)))))
            assertEquals(a.route.points, b.route.points)
            assertEquals(a.distanceM, b.distanceM)
            assertEquals(a.ascentM, b.ascentM)
            // The component summary is the one pass's too: Sunrise, a partition away, is refused at once.
            val sunrise = TileRouter(TiledGraph(listOf(GraphTileFile.open(bytes)))).route(46.7864, -121.7366, 46.9180, -121.6400)
            assertIs<RouteResult.Failed>(sunrise)
            assertEquals(RouteFailure.NOT_CONNECTED, sunrise.reason)
        }
    }

    @Test
    fun aRoadCutApartAtAPartitionEdgeJoinsAsInTheOnePass() {
        // T524: BorderJoinTest's road cut 1.5 m apart, its border here the edge between two z11 partitions: the later one's
        // border join pairs its cut end with the earlier one's from the band (Seed.cut), so the file is the one pass's.
        val f = BorderJoinFixture()
        val tiles = f.pair(f.props("tertiary"), f.props("tertiary"))
        val parts = PartitionedGraphBuild.partitions(14, tiles.keys)
        assertEquals(2, parts.size, "the border is a partition edge")
        val builder = RoutingGraphBuilder()
        val whole = builder.build(14, tiles.keys, midLat, "paradise", "fixture", 0L) { tz, tx, ty -> tiles[TileIds.fromZxy(tz, tx, ty)] }
        assertEquals(1, builder.stats!!.borderEnds!!["joins"])
        val out = ArrayList<ByteArray>()
        val input = PartitionedGraphBuild.Input(14, tiles.keys.sorted(), midLat, GraphSource("paradise", "fixture", "", 14, 0L, drive = true)) { tz, tx, ty -> tiles[TileIds.fromZxy(tz, tx, ty)] }
        val r = PartitionedGraphBuild().build(input, MemoryGraphStaging(), ByteSink { out += it })
        assertTrue(r.complete)
        assertEquals(1, r.reports.sumOf { it.joins }, "the later partition used the earlier one's end")
        val bytes = out.fold(ByteArray(0)) { a, b -> a + b }
        assertContentEquals(GraphTileFile.encode(whole), bytes, "the partitioned file is the one pass's, byte for byte")
        val g = GraphTileFile.open(bytes).whole()
        val across = f.across(g, TravelMode.DRIVE)
        assertIs<RouteResult.Found>(across, "across the partition edge: $across")
        assertTrue(across.plan.distanceM < 1.02 * f.straightM())
    }

    @Test
    fun anInterruptedBuildResumesAfterItsLastPartition() {
        val tiles = tilesOf(rainier.lines(), 14, 1)
        val (_, expected) = partitioned(tiles)
        val staging = MemoryGraphStaging()
        val (first, nothing) = partitioned(tiles, staging, stopAfter = 1)
        assertFalse(first.complete)
        assertEquals(0, nothing.size)
        assertEquals(2, staging.size, "the key and one partition")
        val (second, bytes) = partitioned(tiles, staging)
        assertTrue(second.complete)
        assertEquals(1, second.resumedFrom)
        assertEquals(second.partitions - 1, second.builtThisRun)
        assertContentEquals(expected, bytes)
        // Another build's staging is not resumed: it starts over.
        val other = tilesOf(rainier.lines().dropLast(1), 14, 1)
        val (third, _) = partitioned(other, staging, fingerprint = "fixture without the spur")
        assertEquals(0, third.resumedFrom)
    }

    @Test
    fun partitionsBuiltApartGiveTheSameBytesInEitherOrderAndRouteAcrossTheirBorder() {
        val tiles = tilesOf(rainier.lines(), 14, 1)
        val parts = PartitionedGraphBuild.partitions(14, tiles.keys).filter { it.x == 331 && it.y in 721..722 }
        assertEquals(2, parts.size, "Paradise's row and Panorama Point's")
        fun build(p: PartitionedGraphBuild.Partition) = PartitionedGraphBuild(rainier.cone, "idw")
            .partition(14, p.x, p.y, p.ids, "part-${p.x}-${p.y}", "fixture:${p.x}/${p.y}") { tz, tx, ty -> tiles[TileIds.fromZxy(tz, tx, ty)] }
        val ab = parts.map { build(it) }
        val ba = parts.reversed().map { build(it) }.reversed()
        for (i in parts.indices) assertContentEquals(ab[i].file, ba[i].file, "partition ${parts[i].x}/${parts[i].y}")
        // Two files, two sources: the router joins them by the tolerant twin.
        val apart = paradiseToPanorama(TileRouter(TiledGraph(ab.map { GraphTileFile.open(it.file) })))
        val one = paradiseToPanorama(TileRouter(TiledGraph(listOf(GraphTileFile.open(GraphTileFile.encode(onePass(tiles)))))))
        assertTrue(abs(apart.distanceM - one.distanceM) <= 0.005 * one.distanceM, "${apart.distanceM} against ${one.distanceM}")
        println("T456 apart: ${apart.distanceM} m, ${apart.edges} edges, ${apart.route.points.size} points; one pass: ${one.distanceM} m, ${one.edges} edges, ${one.route.points.size} points")
        assertEquals(one.edges, apart.edges, "the same edges")
        assertEquals(one.via.map { it.first }, apart.via.map { it.first })
        // A twin a few centimetres from its node adds that point to the line at each crossing joined by the tolerance.
        assertTrue(apart.route.points.size - one.route.points.size in 0..2, "${apart.route.points.size} points against ${one.route.points.size}")
        assertTrue(hausdorffM(one, apart) <= GraphPieces.JOIN_M, "the same line within the join: ${hausdorffM(one, apart)} m")
        // The twins across the border: every border node has one within the join, none ambiguous.
        val stats = PartitionedGraphBuild.twinStats(ab.map { pc -> pc.tile!!.graph to setOf(RoutingGraphBuilder.tileKey(pc.x, pc.y)) }, PartitionedGraphBuild.ZOOM)
        assertTrue(stats.borderNodes > 0, stats.json().toString())
        assertEquals(0, stats.none, stats.json().toString())
        assertEquals(0, stats.ambiguous, stats.json().toString())
        assertTrue(stats.borderNodes > stats.exact, "jittered tiles cut some crossings apart: ${stats.json()}")
    }

    @Test
    fun aRoadCutTwoToThreeMetresApartAtABlocksEdgeJoinsAtLoadAsTheOneBuildJoinsIt() {
        // T577 (ADR 0089 item 11): the build over both sides joins a road's two cut ends within 3 m (T524). Pieces built apart
        // join any two nodes within 2 m, and past that a road's own two ends only.
        class Case(val why: String, val rightY: Int, val gap: ClosedRange<Double>, val left: Map<String, Value>, val right: Map<String, Value>, val within3m: Int, val lost: Int, val extraRight: List<Pair<Map<String, Value>, List<Pair<Int, Int>>>> = emptyList())
        val f = BorderJoinFixture()
        val road = f.props("tertiary")
        val far = f.rightY + 3
        val cases = listOf(
            Case("1.5 m", f.rightY, 1.4..1.6, road, road, 0, 0),
            Case("2.7 m, one road", far, 2.1..2.9, road, road, 2, 0),
            Case("2.7 m, another road's end nearer", far, 2.1..2.9, road, road, 2, 1, listOf(f.props("minor") to listOf(-100 to 2091, 2900 to 2091))),
            Case("2.7 m, another class", far, 2.1..2.9, road, f.props("minor"), 0, 2),
            Case("2.7 m, another name", far, 2.1..2.9, f.props("tertiary", "A Road"), f.props("tertiary", "B Road"), 0, 2),
            Case("4 m", f.rightY + 6, 3.5..4.5, road, road, 0, 0),
        )
        for (c in cases) {
            assertTrue(f.gapM(c.rightY) in c.gap, "${c.why}: ${f.gapM(c.rightY)} m")
            val tiles = f.pair(c.left, c.right, rightY = c.rightY, extraRight = c.extraRight)
            val toY = f.rightAt(2000.0, c.rightY)
            val pieces = PartitionedGraphBuild.partitions(14, tiles.keys).map { p ->
                PartitionedGraphBuild().partition(14, p.x, p.y, p.ids, "piece", "p1-${p.x}-${p.y}") { tz, tx, ty -> tiles[TileIds.fromZxy(tz, tx, ty)] }
            }
            val stats = PartitionedGraphBuild.twinStats(pieces.map { it.tile!!.graph to setOf(RoutingGraphBuilder.tileKey(it.x, it.y)) }, PartitionedGraphBuild.ZOOM)
            assertEquals(c.within3m, stats.within3m, "${c.why}: ${stats.json()}")
            assertEquals(c.lost, stats.lost, "${c.why}: ${stats.json()}")
            assertEquals(c.lost, stats.lostAt.size, c.why)
            val files = TiledGraph(emptyList(), files = pieces.map { p -> PieceFile(p.x, p.y) { o, n -> p.file.copyOfRange(o.toInt(), minOf(p.file.size.toLong(), o + n).toInt()) } })
            val one = f.build(RoutingGraphBuilder(), tiles)
            for (mode in listOf(TravelMode.DRIVE, TravelMode.HIKE)) {
                val whole = f.across(one, mode, toY)
                val r = f.across(files, mode, toY)
                assertEquals(whole is RouteResult.Found, r is RouteResult.Found, "${c.why}, $mode: one graph $whole, pieces $r")
                assertEquals(c.gap.endInclusive < 2 || c.within3m > 0, r is RouteResult.Found, "${c.why}, $mode")
            }
        }
    }

    /** The two blocks of [tiles] built apart and routed on together; [key] begins each fingerprint: a routing piece's "p1-", or a pack's. */
    private fun apart(tiles: Map<Long, ByteArray>, key: String = "p1-"): TiledGraph =
        if (key == "p1-") TiledGraph(emptyList(), files = pieceFiles(tiles, key).map { (p, b) -> PieceFile(p.first, p.second) { o, n -> b.copyOfRange(o.toInt(), minOf(b.size.toLong(), o + n).toInt()) } })
        else TiledGraph(pieceFiles(tiles, key).map { GraphTileFile.open(it.second) })

    private fun pieceFiles(tiles: Map<Long, ByteArray>, key: String) = PartitionedGraphBuild.partitions(14, tiles.keys).map { p ->
        (p.x to p.y) to PartitionedGraphBuild().partition(14, p.x, p.y, p.ids, "file", "$key${p.x}-${p.y}") { tz, tx, ty -> tiles[TileIds.fromZxy(tz, tx, ty)] }.file
    }

    @Test
    fun aDeadEndShortOfTheBorderJoinsNoOtherBlocksRoadBesideIt() {
        // T577: the western block's road is cut at the border; in the eastern one a road ends 0.4 m short of it, 1.8 m from the cut,
        // and never meets it (London, a minor road beside a footway). The eastern copy of the western road lies far off.
        val f = BorderJoinFixture()
        val deadEnd = listOf(1 to 2101, 2900 to 2201)
        val toY = 2101 + 100.0 * 1999 / 2899
        fun tiles(cls: String) = f.pair(f.props("tertiary"), f.props("tertiary"), rightY = 3000, extraRight = listOf(f.props(cls) to deadEnd))
        for (mode in listOf(TravelMode.DRIVE, TravelMode.HIKE)) {
            assertIs<RouteResult.Failed>(f.across(f.build(RoutingGraphBuilder(), tiles("minor")), mode, toY), "$mode, one graph")
            assertIs<RouteResult.Failed>(f.across(apart(tiles("minor")), mode, toY), "$mode, pieces")
            // Two packs, clipped each its own way, join as they always have.
            assertIs<RouteResult.Found>(f.across(apart(tiles("minor"), "pack-"), mode, toY), "$mode, packs")
            // One class and name: the two may be one road.
            assertIs<RouteResult.Found>(f.across(apart(tiles("tertiary")), mode, toY), "$mode, one road")
        }
    }

    @Test
    fun aWayThatChangesClassAtTheBorderStillJoins() {
        // Cut at the border itself (1.5 m apart), or within the build's 1 m snap of the other end though short of the border.
        val f = BorderJoinFixture()
        assertIs<RouteResult.Found>(f.across(apart(f.pair(f.props("tertiary"), f.props("minor"))), TravelMode.HIKE), "both cut at the border")
        val near = f.pair(f.props("tertiary"), f.props("tertiary"), rightY = 3000, extraRight = listOf(f.props("minor") to listOf(2 to 2097, 2900 to 2197)))
        assertIs<RouteResult.Found>(f.across(apart(near), TravelMode.HIKE, 2097 + 100.0 * 1998 / 2898), "0.8 m inside the border")
    }

    @Test
    fun noJoinBetweenLevelsNorToAJunctionNorToAnEndAlreadyJoined() {
        val f = BorderJoinFixture()
        val road = f.props("tertiary")
        val bridge = linkedMapOf<String, Value>("class" to Value.StringValue("tertiary"), "brunnel" to Value.StringValue("bridge"))
        val far = f.rightY + 3 // 2.7 m apart: the cut ends' join, which the plain road makes
        assertIs<RouteResult.Found>(f.across(apart(f.pair(road, road, rightY = far)), TravelMode.DRIVE, f.rightAt(2000.0, far)))
        val cases = listOf(
            Triple("another level, 1.5 m", f.pair(bridge, road), f.rightY),
            Triple("another level, 2.7 m", f.pair(bridge, road, rightY = far), far),
            // A second road starts at the eastern cut: that node has two edges.
            Triple("two edges, 2.7 m", f.pair(road, road, rightY = far, extraRight = listOf(road to listOf(0 to 2103, 2900 to 1500))), far),
            // Another western road's cut lies 0.7 m from the eastern one, on its other side: those two are one road.
            Triple("already joined, 2.7 m", f.pair(road, road, rightY = far, extraLeft = listOf(road to listOf(1096 to 2105, 4196 to 2105))), far),
        )
        for ((why, tiles, rightY) in cases) for (mode in listOf(TravelMode.DRIVE, TravelMode.HIKE)) {
            val toY = f.rightAt(2000.0, rightY)
            assertIs<RouteResult.Failed>(f.across(f.build(RoutingGraphBuilder(), tiles), mode, toY), "$why, $mode, one graph")
            assertIs<RouteResult.Failed>(f.across(apart(tiles), mode, toY), "$why, $mode, pieces")
        }
    }

    @Test
    fun aPiecesHeightsAreItsOwnTilesAlone() {
        // Heights rising to the east and the south; a tile's bytes name it, the decoder paints it.
        val px = 331; val py = 722; val z = 13; val size = 16
        fun ele(gx: Double, gy: Double) = 1000 + (gx - px * 4 * size) + 2 * (gy - py * 4 * size)
        val decoder = ImageDecoder { b ->
            val (tx, ty) = b.decodeToString().split(' ').map { it.toInt() }
            ArgbImage(size, size, IntArray(size * size) { Terrarium.encode(ele(tx * size + it % size + 0.5, ty * size + it / size + 0.5).toFloat()) })
        }
        val asked = HashSet<Pair<Int, Int>>()
        val own = PartitionedGraphBuild.ownHeights(px, py, z, decoder, size) { tz, x, y -> assertEquals(z, tz); asked += x to y; "$x $y".encodeToByteArray() }
        fun at(fx: Double, fy: Double) = own.elevation(WebMercator.yToLat(py + fy, 11), WebMercator.xToLon(px + fx, 11))
        val across = 4.0 * size
        // Inside, across its own tiles' borders too, as the whole elevation gives it.
        for ((fx, fy) in listOf(0.5 to 0.5, 0.25 to 0.75, 0.3 to 0.61)) assertEquals(1000 + fx * across + 2 * fy * across, at(fx, fy), 0.02)
        // On the four edges and past them, where a cut road's end lies: the edge pixel's height, half a pixel in.
        assertEquals(1000 + 0.5 + across, at(0.0, 0.5), 0.02)
        assertEquals(1000 + across - 0.5 + across, at(1.0, 0.5), 0.02)
        assertEquals(1000 + across / 2 + 1, at(0.5, 0.0), 0.02)
        assertEquals(1000 + across / 2 + 2 * (across - 0.5), at(0.5, 1.0), 0.02)
        assertEquals(1000 + across - 0.5 + 2 * (across - 0.5), at(1.0000001, 1.0000001), 0.02)
        assertTrue(asked.isNotEmpty())
        assertTrue(asked.all { (x, y) -> x shr 2 == px && y shr 2 == py }, "$asked")
        // A tile that is not held is no height, not a neighbour's.
        assertTrue(PartitionedGraphBuild.ownHeights(px, py, z, decoder, size) { _, _, _ -> null }.elevation(WebMercator.yToLat(py + 0.5, 11), WebMercator.xToLon(px + 0.5, 11)).isNaN())
    }

    @Test
    fun aZ13PieceCutToTheSquaresNoZ14TileCoversJoinsAtTheSeamWithNoByteChange() {
        val z14 = tilesOf(rainier.lines(), 14, 1)
        val z13 = tilesOf(rainier.lines(), 13, 1)
        val px = 331; val py = 722 // Paradise's partition, south of the row border
        val own14 = PartitionedGraphBuild.partitions(14, z14.keys).single { it.x == px && it.y == py }.ids
        // A Full want holds the z14 tiles of the partition's western half; a Less want holds the rest at z13.
        val seamX = WebMercator.lonToX(-121.7290, 14).toInt() + 1 // the z14 column border at -121.7285
        val held = own14.filter { TileIds.toZxy(it).x < seamX }
        assertTrue(held.isNotEmpty() && held.size < own14.size)
        val ids13 = z13.keys.filter { val t = TileIds.toZxy(it); t.x shr 2 == px && t.y shr 2 == py }
        val build = PartitionedGraphBuild(rainier.cone, "idw")
        val full = build.partition(14, px, py, held, "part-z14", "fixture:z14") { tz, tx, ty -> z14[TileIds.fromZxy(tz, tx, ty)] }
        val less = build.cutPiece(px, py, ids13, held.toSet(), "part-z13", "fixture:z13cut") { tz, tx, ty -> z13[TileIds.fromZxy(tz, tx, ty)] }
        val lessFile = GraphTileFile.open(less.file)
        assertEquals(14, lessFile.source.zoom, "the cut piece's borders are z14's")
        assertEquals(GraphTiler.ZOOM, lessFile.tileZoom)
        assertNotNull(less.tile)
        // No line of the cut piece lies on a square a z14 tile holds.
        val heldKeys = held.map { val t = TileIds.toZxy(it); RoutingGraphBuilder.tileKey(t.x, t.y) }.toSet()
        val g = less.tile!!.graph
        for (e in 0 until g.edgeCount) for (k in 0 until g.pointCount(e) - 1) {
            val lat = (g.pointLatE6(e, k) + g.pointLatE6(e, k + 1)) / 2e6
            val lon = (g.pointLonE6(e, k) + g.pointLonE6(e, k + 1)) / 2e6
            val key = RoutingGraphBuilder.tileKey(floor(WebMercator.lonToX(lon, 14)).toInt(), floor(WebMercator.latToY(lat, 14)).toInt())
            assertFalse(key in heldKeys, "edge $e runs over a held z14 square")
        }
        // The seam: the z14 piece's nodes on it find the z13 piece's within the join, and a route crosses it.
        val cover14 = heldKeys
        val cover13 = HashSet<Long>()
        for (id in ids13) { val t = TileIds.toZxy(id); for (j in 0..1) for (i in 0..1) { val k = RoutingGraphBuilder.tileKey(2 * t.x + i, 2 * t.y + j); if (k !in heldKeys) cover13 += k } }
        val seam = PartitionedGraphBuild.twinStats(listOf(full.tile!!.graph to cover14, g to cover13), 14)
        assertTrue(seam.borderNodes > 0, seam.json().toString())
        assertEquals(0, seam.none, seam.json().toString())
        val router = TileRouter(TiledGraph(listOf(GraphTileFile.open(full.file), lessFile)))
        val r = found(router.route(46.7864, -121.7366, 46.7989, -121.7227, TravelMode.HIKE)) // the trailhead (z14) to the Golden Gate junction (z13)
        assertTrue(r.distanceM > 400, "${r.distanceM}")
    }
}
