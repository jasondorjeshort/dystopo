package io.github.jasondorjeshort.dystopo.app.routing

import io.github.jasondorjeshort.dystopo.app.online.HeapGuard
import io.github.jasondorjeshort.dystopo.geo.WebMercator
import io.github.jasondorjeshort.dystopo.mvt.Feature
import io.github.jasondorjeshort.dystopo.mvt.Geometry
import io.github.jasondorjeshort.dystopo.mvt.Layer
import io.github.jasondorjeshort.dystopo.mvt.TilePoint
import io.github.jasondorjeshort.dystopo.mvt.Value
import io.github.jasondorjeshort.dystopo.mvt.VectorTile
import io.github.jasondorjeshort.dystopo.pmtiles.TileIds
import io.github.jasondorjeshort.dystopo.routing.GraphSource
import io.github.jasondorjeshort.dystopo.routing.GraphTileFile
import io.github.jasondorjeshort.dystopo.routing.PartitionedGraphBuild
import io.github.jasondorjeshort.dystopo.routing.RouteResult
import io.github.jasondorjeshort.dystopo.routing.RoutingGraphBuilder
import io.github.jasondorjeshort.dystopo.routing.TileRouter
import io.github.jasondorjeshort.dystopo.routing.TiledGraph
import io.github.jasondorjeshort.dystopo.routing.TravelMode
import java.io.File
import java.nio.file.Files
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * T472: an area's graph built by partitions on the phone ([AreaGraphFiles], [AreaGraphStaging]) and read on demand. A synthetic
 * road network near Paradise (public) written into z14 tiles over five z11 partitions, one of them dense: one pass's estimate
 * is refused where the densest partition's is admitted, the build by partitions writes the file through its staging, the file
 * opens for ranged reads and a drive and a hike route across the partitions on it, and both ends of such a route take `area`.
 */
class AreaGraphStagingTest {
    private val dir: File = Files.createTempDirectory("t472").toFile()

    @AfterTest
    fun cleanUp() { dir.deleteRecursively() }

    private fun props(cls: String, name: String): Map<String, Value> =
        linkedMapOf("class" to Value.StringValue(cls), "name" to Value.StringValue(name), "surface" to Value.StringValue("paved"))

    /** Each line (lat, lon points) written whole into every z14 tile its box touches; the builder clips. */
    private fun tilesOf(lines: List<Pair<List<Pair<Double, Double>>, Map<String, Value>>>, z: Int = 14): Map<Long, ByteArray> {
        val features = HashMap<Long, ArrayList<Feature>>()
        for ((pts, p) in lines) {
            val xs = DoubleArray(pts.size) { WebMercator.lonToX(pts[it].second, z) * 4096 }
            val ys = DoubleArray(pts.size) { WebMercator.latToY(pts[it].first, z) * 4096 }
            for (ty in floor(ys.min() / 4096).toInt()..floor(ys.max() / 4096).toInt()) for (tx in floor(xs.min() / 4096).toInt()..floor(xs.max() / 4096).toInt()) {
                val tp = xs.indices.map { TilePoint((xs[it] - tx * 4096.0).roundToInt(), (ys[it] - ty * 4096.0).roundToInt()) }
                features.getOrPut(TileIds.fromZxy(z, tx, ty)) { ArrayList() } += Feature(null, p, Geometry.Lines(listOf(tp)))
            }
        }
        return features.mapValues { (_, f) -> VectorTile(listOf(Layer("transportation", f, 4096))).encode() }
    }

    /**
     * A road west to east along 46.79 N across three z11 columns (-121.95 to -121.40), a road north to south crossing it, and in
     * the westernmost partition a dense zigzag path (2,400 points) joined to the road: that partition is the densest.
     */
    private val tiles: Map<Long, ByteArray> by lazy {
        val road = (0..110).map { 46.79 to -121.95 + it * 0.005 }
        val cross = (0..40).map { 46.70 + it * 0.005 to -121.60 }
        val zig = (0 until 2_400).map { k -> (46.791 + (k % 2) * 0.0004) to (-121.94 + k * 0.00005) }
        tilesOf(listOf(road to props("tertiary", "Main road"), cross to props("tertiary", "Cross road"), (listOf(46.79 to -121.94) + zig) to props("path", "Zigzag")))
    }

    private val read = { z: Int, x: Int, y: Int -> tiles[TileIds.fromZxy(z, x, y)] }
    private val ids: List<Long> get() = tiles.keys.sorted()
    private fun input(builtAt: Long = 1L) =
        PartitionedGraphBuild.Input(14, ids, 46.79, GraphSource("area-graph.idx", "fixture-fp", "", 14, builtAt, drive = true), read = read)

    @Test
    fun aRefusedOnePassEstimateLeadsToAPartitionedBuildAndBothEndsRouteOnTheArea() {
        val sizes = AreaGraphFiles.measure(14, ids, perPart = 64, read = read)
        assertEquals(5, sizes.parts.size, "five z11 partitions: three along the road, two more on the cross road")
        val densest = assertNotNull(sizes.densest)
        assertEquals(sizes.parts.minOf { it.x }, densest.x, "the zigzag's partition is the densest")
        val whole = sizes.whole.estimateBytes
        val part = sizes.densestEstimateBytes
        assertTrue(whole > part, "one pass asks more than the densest partition: $whole vs $part")
        // A heap whose room (less the guard's reserve) lies between the two: one pass can never fit, the partition can.
        val room = (whole + part) / 2
        val heap = room + HeapGuard.RESERVE_MIN_BYTES
        assertTrue(heap / 8 <= HeapGuard.RESERVE_MIN_BYTES)
        assertTrue(AreaRouting.cannotFit(whole, heap), "one pass refused without a wait")
        assertFalse(AreaRouting.cannotFit(part, heap), "the densest partition fits")
        val guard = { w: Long -> HeapGuard.admitWeight("area", w, { room }, {}, {}, { 0L }, waitMs = 0) }
        assertTrue(guard(whole).refused)
        assertTrue(guard(part).admitted)

        // The build by partitions, through a staging file, into the graph file; the staging goes when the file is whole.
        val file = File(dir, "a-graph.idx")
        val staging = AreaGraphFiles.stagingFor(file, "a|v|1:2:3")
        val r = AreaGraphFiles.build(PartitionedGraphBuild(), input(), file, staging)
        assertTrue(r.complete)
        assertEquals(5, r.partitions)
        assertTrue(file.isFile)
        assertFalse(staging.exists(), "the staging is deleted once the file is whole")
        assertFalse(File(file.path + ".tmp").exists())

        // Opened for ranged reads (the header only), the route crosses the partitions on it.
        val (archive, source) = AreaGraphFiles.open(file)
        source.use {
            assertEquals("fixture-fp", archive.source.fingerprint)
            val router = TileRouter(TiledGraph(listOf(archive)))
            val drive = assertIs<RouteResult.Found>(router.route(46.79, -121.94, 46.79, -121.42, TravelMode.DRIVE))
            assertTrue(drive.plan.distanceM > 38_000, "the drive runs the length of the road: ${drive.plan.distanceM}")
            val hike = assertIs<RouteResult.Found>(router.route(46.70, -121.60, 46.79, -121.94, TravelMode.HIKE))
            assertTrue(hike.plan.distanceM > 25_000)
        }
        // Both ends of such a route take the area's graph once it is open (the selection's rule after the plan's wait).
        assertEquals("area" to null, AreaRouting.endLayer(ready = true, status = "ready"))
        assertEquals(listOf("area", "area"), listOf(true, true).map { AreaRouting.endLayer(it, "ready").first })
    }

    @Test
    fun theFileIsTheOnePassFile() {
        val file = File(dir, "b-graph.idx")
        AreaGraphFiles.build(PartitionedGraphBuild(), input(), file, AreaGraphFiles.stagingFor(file, "b"))
        val g = RoutingGraphBuilder().build(14, ids, 46.79, "area-graph.idx", "fixture-fp", 1L, read = read)
        assertContentEquals(GraphTileFile.encode(g), file.readBytes(), "the one pass's bytes")
    }

    @Test
    fun aBuildStoppedMidwayResumesFromItsStagingAndAKeyChangeStartsAgain() {
        val file = File(dir, "c-graph.idx")
        val staging = AreaGraphFiles.stagingFor(file, "c|1")
        class Kill : Exception()
        try {
            AreaGraphFiles.build(PartitionedGraphBuild(), input(), file, staging, onStart = { i, _ -> if (i == 2) throw Kill() })
            error("not stopped")
        } catch (_: Kill) {}
        assertFalse(file.exists())
        assertTrue(staging.isFile, "the staging is kept")
        AreaGraphStaging(staging).use { assertEquals(3, it.size, "the key and two partitions") }
        // A torn last record (a kill while writing it) is dropped when the staging opens.
        staging.appendBytes(byteArrayOf(0, 0, 1, 0, 9, 9))
        AreaGraphStaging(staging).use { assertEquals(3, it.size); assertEquals(6L, it.dropped) }
        val starts = ArrayList<Int>()
        val r = AreaGraphFiles.build(PartitionedGraphBuild(), input(), file, staging, onStart = { i, _ -> starts += i })
        assertEquals(2, r.resumedFrom)
        assertEquals((2 until r.partitions).toList(), starts, "only the partitions not staged are built")
        val whole = File(dir, "c2-graph.idx")
        AreaGraphFiles.build(PartitionedGraphBuild(), input(), whole, AreaGraphFiles.stagingFor(whole, "c2"))
        assertContentEquals(whole.readBytes(), file.readBytes(), "the resumed file is the uninterrupted one")
        // The fingerprint changed (tiles added mid-download): a new staging, the old one deleted.
        val old = AreaGraphFiles.stagingFor(file, "c|1")
        old.writeBytes(byteArrayOf(1))
        val next = AreaGraphFiles.stagingFor(file, "c|2")
        assertTrue(next.name != old.name)
        assertEquals("c", AreaGraphFiles.stagingArea(next))
        assertNull(AreaGraphFiles.stagingArea(file))
        assertEquals(1, AreaGraphFiles.discardStagings(file, next))
        assertFalse(old.exists())
    }

    @Test
    fun anEndWhoseGraphIsNotOpenTakesADiscWithItsReason() {
        assertEquals("disc" to "refused", AreaRouting.endLayer(false, "refused"))
        assertEquals("disc" to "error", AreaRouting.endLayer(false, "error"))
        for (s in listOf("queued", "loading", "measuring", "waiting", "building")) assertEquals("disc" to "building", AreaRouting.endLayer(false, s), s)
    }

    @Test
    fun theSettleLimitOnAnAreaIsHeldUnderTheHeapGuard() {
        assertEquals(AreaRouting.AREA_MAX_SETTLED, AreaRouting.areaMaxSettled(1L shl 40), "a free heap: the limit set from the measurements")
        assertEquals(RoutePlanner.MAX_SETTLED, AreaRouting.areaMaxSettled(1L shl 20), "never under a pack's")
        val mid = (RoutePlanner.MAX_SETTLED + AreaRouting.AREA_MAX_SETTLED) / 2
        assertEquals(mid, AreaRouting.areaMaxSettled(mid * AreaRouting.SEARCH_BYTES_PER_SETTLE), "what the heap free holds")
        assertTrue(AreaRouting.AREA_MAX_SETTLED > RoutePlanner.MAX_SETTLED)
    }

    @Test
    fun anAreaReadAtZ11OrDeeperIsNeverOnDiscsBySize() {
        val heap = 576L shl 20
        assertFalse(AreaRouting.nearEndsBySize(14, 24_266, heap), "the 3 degree box at z14 builds by partitions")
        assertTrue(AreaRouting.nearEndsBySize(10, 24_266, heap), "read above z11, one pass's estimate as before")
        assertFalse(AreaRouting.nearEndsBySize(10, 396, heap))
    }
}
