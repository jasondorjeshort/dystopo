package io.github.jasondorjeshort.dystopo.routing

import io.github.jasondorjeshort.dystopo.mvt.Feature
import io.github.jasondorjeshort.dystopo.mvt.Geometry
import io.github.jasondorjeshort.dystopo.mvt.Layer
import io.github.jasondorjeshort.dystopo.mvt.TilePoint
import io.github.jasondorjeshort.dystopo.mvt.Value
import io.github.jasondorjeshort.dystopo.mvt.VectorTile
import io.github.jasondorjeshort.dystopo.pmtiles.TileIds
import io.github.jasondorjeshort.dystopo.search.TileListSource
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.round
import kotlin.math.tan
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * T432 (ADR 0073, layer A): a graph built from tiles held elsewhere (an area kept as tiles, OpenMapTiles schema) routes
 * across its tile borders as a pack's does; the end discs' sizing (halve while it does not fit, to a 1 km floor and then
 * refused; double while no primary-or-larger road, to 40 km) and their union.
 */
class TileAreaRoutingTest {
    private val extent = 4096
    private val lat = 46.79

    private fun tileXy(lon: Double, lat: Double): Pair<Double, Double> {
        val n = 1 shl 14
        val r = lat * PI / 180
        return (lon + 180) / 360 * n to (1 - ln(tan(r) + 1 / cos(r)) / PI) / 2 * n
    }

    private fun s(vararg kv: Pair<String, String>): Map<String, Value> = kv.associate { (k, v) -> k to Value.StringValue(v) }

    /** z14 tiles of an OpenMapTiles-schema area: every line in every tile (tiles repeat a buffer; the builder clips). */
    private fun tiles(lines: List<Pair<Map<String, Value>, List<Pair<Double, Double>>>>, cols: IntRange, rows: IntRange): Map<Long, ByteArray> {
        val out = HashMap<Long, ByteArray>()
        for (y in rows) for (x in cols) {
            val fs = lines.map { (props, pts) ->
                Feature(null, props, Geometry.Lines(listOf(pts.map { (la, lo) ->
                    val (fx, fy) = tileXy(lo, la)
                    TilePoint(round((fx - x) * extent).toInt(), round((fy - y) * extent).toInt())
                })))
            }
            out[TileIds.fromZxy(14, x, y)] = VectorTile(listOf(Layer("transportation", fs, extent))).encode()
        }
        return out
    }

    private val x0 = tileXy(-121.80, lat).first.toInt()
    private val y0 = tileXy(-121.80, lat).second.toInt()

    private fun lonOf(x: Double) = x / (1 shl 14) * 360 - 180
    private fun latOf(y: Double): Double = kotlin.math.atan(kotlin.math.sinh(PI * (1 - 2 * y / (1 shl 14)))) * 180 / PI

    @Test
    fun anAreaGraphRoutesAcrossItsTileBorders() {
        // A minor road east-west across four tiles, and a path branching off it in the third.
        val west = lonOf(x0 + 0.05)
        val east = lonOf(x0 + 3.95)
        val midLon = lonOf(x0 + 2.5)
        val la = latOf(y0 + 0.6)
        val lines = listOf(
            s("class" to "minor") to listOf(la to west, la + 0.0001 to (west + east) / 2, la to east),
            s("class" to "path") to listOf(la + 0.00005 to midLon, la + 0.003 to midLon),
        )
        val held = tiles(lines, x0..x0 + 3, y0..y0)
        val src = TileListSource("area-1:osm@x", 14, 14, lat, mapOf(14 to held.keys.toList())) { z, x, y -> held[TileIds.fromZxy(z, x, y)] }
        val builder = RoutingGraphBuilder()
        val g = builder.build(src, "area-1-graph.idx")
        assertEquals(src.fingerprint, g.source.fingerprint)
        assertTrue(g.source.drive, "an OpenMapTiles area is drive capable")
        assertEquals(4, builder.stats!!.tiles)
        val present = held.keys.map { val t = TileIds.toZxy(it); EndDiscs.key(t.x, t.y) }.toSet()
        val border = EndDiscs.borderDeadEnds(g, 14, present)
        assertEquals(0, border["deadEnds"], "every border crossing joined: $border")
        assertTrue((border["innerBorderNodes"] as Int) >= 3, "the road crosses three inner borders: $border")
        val r = TileRouter(TiledGraph(listOf(GraphTileFile.open(GraphTileFile.encode(g))))).route(la, west + 0.0005, la, east - 0.0005, TravelMode.DRIVE)
        assertIs<RouteResult.Found>(r, "drive across the borders: $r")
        val hike = TileRouter(TiledGraph(listOf(GraphTileFile.open(GraphTileFile.encode(g))))).route(la, west + 0.0005, la + 0.0029, midLon, TravelMode.HIKE)
        assertIs<RouteResult.Found>(hike, "hike onto the path: $hike")
    }

    @Test
    fun aDiscOfSomeTilesBuildsAndMeasures() {
        val lines = listOf(s("class" to "primary") to listOf(latOf(y0 + 0.5) to lonOf(x0 + 0.1), latOf(y0 + 0.5) to lonOf(x0 + 1.9)))
        val held = tiles(lines, x0..x0 + 1, y0..y0)
        val ids = held.keys.sorted()
        val size = RoutingGraphBuilder.measureTiles(14, ids) { z, x, y -> held[TileIds.fromZxy(z, x, y)] }
        assertEquals(2, size.tiles)
        assertTrue(size.vertices > 0)
        val one = RoutingGraphBuilder().build(14, listOf(ids[0]), lat, "disc", "disc-v1") { z, x, y -> held[TileIds.fromZxy(z, x, y)] }
        assertTrue(one.edgeCount >= 1)
        assertTrue(EndDiscs.TileStats.of(held[ids[0]]).major)
        assertEquals(EndDiscs.TileStats.EMPTY, EndDiscs.TileStats.of(null))
    }

    // ---- The disc's sizing ----

    private val cLat = 46.80
    private val cLon = -121.75
    private val z = 14
    private val all: (Int, Int) -> Boolean = { _, _ -> true }

    /** Tiles at [z] whose centre lies within [m] of the disc's centre. */
    private fun near(x: Int, y: Int, m: Double): Boolean = EndDiscs.distanceToTileM(cLat, cLon, z, x, y) <= m

    @Test
    fun aDiscThatFitsAndReachesAMajorRoadStaysAtFiveKm() {
        val p = EndDiscs.plan(cLat, cLon, z, all, { x, y -> EndDiscs.TileStats(100, near(x, y, 1.0)) }, { true })
        assertEquals(EndDiscs.START_M, p.radiusM)
        assertTrue(!p.refused && p.major && p.tiles.isNotEmpty())
        assertEquals(1, p.steps.size)
    }

    @Test
    fun aDiscThatDoesNotFitHalvesToTheFloorThenIsRefused() {
        val stats: (Int, Int) -> EndDiscs.TileStats = { _, _ -> EndDiscs.TileStats(10_000, true) }
        // Fits only below some count of tiles: 2.5 km fits, 5 km does not.
        val limitAt = { r: Double -> EndDiscs.estimateBytes(EndDiscs.tilesWithin(cLat, cLon, r, z, all).size * 10_000L) }
        val p = EndDiscs.plan(cLat, cLon, z, all, stats) { it <= limitAt(2_500.0) }
        assertEquals(2_500.0, p.radiusM)
        assertEquals(listOf(5_000.0, 2_500.0), p.steps.map { it.radiusM })
        val refused = EndDiscs.plan(cLat, cLon, z, all, stats) { false }
        assertTrue(refused.refused)
        assertEquals(listOf(5_000.0, 2_500.0, 1_250.0, 1_000.0), refused.steps.map { it.radiusM })
        assertTrue(refused.tiles.isEmpty())
    }

    @Test
    fun aDiscWithNoMajorRoadDoublesUntilItReachesOne() {
        // The nearest primary road is 15 km away: 5, 10, 20 km.
        val p = EndDiscs.plan(cLat, cLon, z, all, { x, y -> EndDiscs.TileStats(10, !near(x, y, 15_000.0)) }, { true })
        assertEquals(20_000.0, p.radiusM)
        assertTrue(p.major)
        // None at all: it stops at 40 km.
        val none = EndDiscs.plan(cLat, cLon, z, all, { _, _ -> EndDiscs.TileStats(10, false) }, { true })
        assertEquals(EndDiscs.MAX_M, none.radiusM)
        assertTrue(!none.major && !none.refused)
        // Growing stops at the size that last fit.
        val capped = EndDiscs.plan(cLat, cLon, z, all, { _, _ -> EndDiscs.TileStats(10, false) }) { it <= EndDiscs.estimateBytes(EndDiscs.tilesWithin(cLat, cLon, 10_000.0, z, all).size * 10L) }
        assertEquals(10_000.0, capped.radiusM)
    }

    @Test
    fun discsOnlyHoldTilesTheAreaHolds() {
        val (cx, cy) = tileXy(cLon, cLat)
        val p = EndDiscs.plan(cLat, cLon, z, { x, _ -> x <= cx.toInt() }, { _, _ -> EndDiscs.TileStats(1, true) }, { true })
        assertTrue(p.tiles.all { TileIds.toZxy(it).x <= cx.toInt() })
        assertTrue(p.tiles.any { TileIds.toZxy(it).y == cy.toInt() })
    }

    @Test
    fun twoDiscsThatTouchAreOneNetwork() {
        val stats = { _: Long -> EndDiscs.TileStats(1, true) }
        val a = EndDiscs.plan(cLat, cLon, z, all, { _, _ -> stats(0) }, { true })
        val b = EndDiscs.plan(cLat, cLon + 0.12, z, all, { _, _ -> stats(0) }, { true }) // about 9 km east: the 5 km discs touch
        val u = assertNotNull(EndDiscs.union(a, b, stats) { true })
        assertTrue(u.size < a.tiles.size + b.tiles.size)
        val far = EndDiscs.plan(cLat, cLon + 0.5, z, all, { _, _ -> stats(0) }, { true })
        assertNull(EndDiscs.union(a, far, stats) { true })
        assertNull(EndDiscs.union(a, b, stats) { false }, "a union that does not fit stays two discs")
    }
}
