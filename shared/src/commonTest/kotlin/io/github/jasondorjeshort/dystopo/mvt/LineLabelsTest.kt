package io.github.jasondorjeshort.dystopo.mvt

import io.github.jasondorjeshort.dystopo.search.LayerFilter
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** T601: one horizontal label for a lake's name line, wherever the tile edges and the tiles' buffers cut it. */
class LineLabelsTest {
    private val e = 4096
    private fun pts(vararg xy: Int) = List(xy.size / 2) { TilePoint(xy[2 * it], xy[2 * it + 1]) }
    private fun s(v: String): Value = Value.StringValue(v)
    private val name = mapOf("class" to s("lake"), "name" to s("Test Lake"))
    private fun lake(vararg lines: List<TilePoint>) = Feature(7, name, Geometry.Lines(lines.toList()))
    private fun tile(vararg f: Feature) = VectorTile(listOf(Layer("water", emptyList()), Layer(LineLabels.LAYER, f.toList())))

    /** [line] (units of the whole map, 4096 a tile) as tile ([tx], [ty]) carries it: cut one tile's width outside the tile, as public tiles are. */
    private fun inTile(line: List<TilePoint>, tx: Int, ty: Int): Feature? {
        val cut = clip(line, tx * e, ty * e)
        return if (cut.isEmpty()) null else lake(*cut.toTypedArray())
    }

    private fun clip(line: List<TilePoint>, ox: Int, oy: Int): List<List<TilePoint>> {
        val lo = -e.toDouble()
        val hi = 2.0 * e
        val out = ArrayList<List<TilePoint>>()
        var piece = ArrayList<TilePoint>()
        for (i in 1 until line.size) {
            val ax = (line[i - 1].x - ox).toDouble(); val ay = (line[i - 1].y - oy).toDouble()
            val bx = (line[i].x - ox).toDouble(); val by = (line[i].y - oy).toDouble()
            var t0 = 0.0
            var t1 = 1.0
            for ((p, q) in listOf(ax - bx to ax - lo, bx - ax to hi - ax, ay - by to ay - lo, by - ay to hi - ay)) {
                if (p == 0.0) { if (q < 0) t0 = 2.0 } else if (p < 0) t0 = maxOf(t0, q / p) else t1 = minOf(t1, q / p)
            }
            if (t0 > t1) continue
            fun at(t: Double) = TilePoint((ax + (bx - ax) * t).roundToInt(), (ay + (by - ay) * t).roundToInt())
            if (piece.isEmpty() || piece.last() != at(t0)) { if (piece.size > 1) out += piece; piece = arrayListOf(at(t0)) }
            if (at(t1) != piece.last()) piece += at(t1)
        }
        if (piece.size > 1) out += piece
        return out
    }

    /** The labels all the tiles around [line] draw, in map units. */
    private fun labels(line: List<TilePoint>): List<TilePoint> {
        val tiles = line.flatMap { p -> (-2..2).flatMap { dx -> (-2..2).map { dy -> floor(p.x / e.toDouble()).toInt() + dx to floor(p.y / e.toDouble()).toInt() + dy } } }.distinct()
        return tiles.mapNotNull { (tx, ty) ->
            val f = inTile(line, tx, ty) ?: return@mapNotNull null
            LineLabels.point(f.geometry as Geometry.Lines, e)?.takeIf { LineLabels.inTile(it, e) }?.let { TilePoint(it.x + tx * e, it.y + ty * e) }
        }
    }

    @Test
    fun aShortLineIsLabelledAtItsMiddle() {
        assertEquals(TilePoint(1500, 1000), LineLabels.point(pts(1000, 1000, 2000, 1000), e))
        // Along the line, not between its ends: 300 + 900 units, the middle 600 along.
        assertEquals(TilePoint(1300, 1300), LineLabels.point(pts(1000, 1000, 1000, 1300, 1900, 1300), e))
        assertNull(LineLabels.point(pts(5, 5), e))
    }

    @Test
    fun aLakeAcrossATileEdgeIsNamedOnce() {
        assertEquals(listOf(TilePoint(4096, 2000)), labels(pts(3000, 2000, 5192, 2000)))
        assertEquals(listOf(TilePoint(4096, 4096)), labels(pts(3096, 3096, 5096, 5096)))
    }

    @Test
    fun aLineCutInEveryTileIsNamedOnceOneTileFromItsStart() {
        // Five tiles long: every tile that holds a piece holds a cut one; two of them hold the middle of their own piece.
        val got = labels(pts(1000, 2000, 1000 + 5 * e, 2000))
        assertEquals(listOf(TilePoint(1000 + e, 2000)), got)
        // The same lake drawn the other way counts from its other end.
        assertEquals(listOf(TilePoint(1000 + 4 * e, 2000)), labels(pts(1000 + 5 * e, 2000, 1000, 2000)))
    }

    @Test
    fun everyLengthAndPlaceGivesOneLabel() {
        // A bent line of many lengths slid across the grid, the lengths around one, two and three tiles among them.
        for (len in listOf(300, 2500, 4096, 6000, 8100, 8192, 8300, 12288, 16000)) for (off in 0 until 4096 step 512) {
            val line = pts(off, off / 2, off + len / 3, off / 2 + 400, off + len / 2, off / 2 - 300, off + len, off / 2 + 700)
            assertEquals(1, labels(line).size, "length $len from $off: ${labels(line)}")
        }
    }

    @Test
    fun theServedTileCarriesPointsForLines() {
        val point = Feature(8, mapOf("name" to s("Pond")), Geometry.Points(pts(10, 10)))
        val raw = VectorTile(listOf(
            Layer("water", listOf(Feature(1, mapOf("class" to s("lake")), Geometry.Lines(listOf(pts(0, 0, 9, 9)))))),
            Layer(LineLabels.LAYER, listOf(lake(pts(1000, 1000, 2000, 1000)), point, lake(pts(3000, 100, 6000, 100)))),
            Layer("place", listOf(Feature(2, name, Geometry.Points(pts(5, 5))))),
        ))
        val served = VectorTile.decode(LineLabels.asPoints(raw.encode()))
        assertEquals(setOf("water", "place", LineLabels.LAYER), served.layers.map { it.name }.toSet())
        assertEquals(3, served.layers.size)
        assertEquals(raw.layer("water"), served.layer("water"), "other layers' lines stay")
        // The second lake's middle lies in the next tile, which names it.
        val names = assertNotNull(served.layer(LineLabels.LAYER)).features
        assertEquals(listOf(Feature(7, name, Geometry.Points(pts(1500, 1000))), point), names)
    }

    @Test
    fun aTileWithNoLineIsServedAsItIs() {
        val points = tile(Feature(8, name, Geometry.Points(pts(10, 10)))).encode()
        assertSame(points, LineLabels.asPoints(points))
        val none = VectorTile(listOf(Layer("water", emptyList()))).encode()
        assertSame(none, LineLabels.asPoints(none))
        val bad = tile(lake(pts(1000, 1000, 2000, 1000))).encode().let { it.copyOf(it.size - 3) }
        assertSame(bad, LineLabels.asPoints(bad))
        // Done twice is done once.
        val once = LineLabels.asPoints(tile(lake(pts(1000, 1000, 2000, 1000))).encode())
        assertSame(once, LineLabels.asPoints(once))
    }

    @Test
    fun aTileCutFromAWiderZoomNamesTheLakeOnce() {
        // The lake's line crosses all four children, whose buffer is 64 units: a point per child would name it up to four times.
        val wide = tile(lake(pts(600, 600, 3600, 3400))).encode()
        val children = (0..1).flatMap { dx -> (0..1).map { dy -> VectorTile.decode(MvtOverzoom.cut(wide, 1, dx, dy)) } }
        val points = children.flatMap { t -> t.layer(LineLabels.LAYER)?.features.orEmpty() }
        assertTrue(points.all { it.geometry is Geometry.Points }, points.joinToString())
        val owned = points.count { f -> (f.geometry as Geometry.Points).points.any { LineLabels.inTile(it, e) } }
        assertEquals(1, owned)
    }

    @Test
    fun layersCanBeLeftOut() {
        val t = VectorTile(listOf(Layer("a", listOf(lake(pts(0, 0, 9, 9)))), Layer("b", emptyList())))
        assertEquals(listOf("b"), VectorTile.decode(LayerFilter.without(t.encode(), setOf("a"))).layers.map { it.name })
        assertContentEquals(t.encode(), LayerFilter.without(t.encode(), setOf("c")))
    }
}
