package io.github.jasondorjeshort.dystopo.routing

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
