package io.github.jasondorjeshort.dystopo.dem

import io.github.jasondorjeshort.dystopo.geo.WebMercator
import io.github.jasondorjeshort.dystopo.packs.PackBounds
import kotlin.math.abs
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** T568: [DepthBlend], elevation tiles held to unlike depths side by side: no step at the border, one value a place. */
class DepthBlendTest {
    // On Rainier (a public place in areas.json): a block of 2 x 2 tiles of z14 is held, all of z13 and up.
    private val x0 = 2650
    private val y0 = 5776
    private fun held(z: Int, x: Int, y: Int) = z <= 13 || z == 14 && x in x0..x0 + 1 && y in y0..y0 + 1

    /** Each zoom another survey, 20 m apart, so a border shows. */
    private fun cells(z: Int, x: Int, y: Int) = FloatArray(256 * 256) { k ->
        val lon = WebMercator.xToLon(x + (k % 256 + 0.5) / 256, z)
        val lat = WebMercator.yToLat(y + (k / 256 + 0.5) / 256, z)
        (1500 + 300 * sin(lon * 40) * sin(lat * 50) + 20 * (z - 13)).toFloat()
    }

    private fun blend(bandM: Double = EdgeBlend.BAND_M, has: (Int, Int, Int) -> Boolean = ::held) = DepthBlend(8, 15, bandM, has) { z, x, y -> cells(z, x, y).takeIf { held(z, x, y) } }

    /** The greatest step between two cells side by side along row [y] (px of z14) around the block's west border. */
    private fun step(b: DepthBlend, y: Int = y0 * 256 + 100): Float {
        val g = b.pyramid.window(14, x0 * 256 - 8, y, 16, 1).values
        return (1 until 16).maxOf { abs(g[it] - g[it - 1]) }
    }

    @Test
    fun theStepAtTheBorderIsGone() {
        assertTrue(step(blend(bandM = 0.0)) > 15f, "without the band the 20 m step stands")
        assertTrue(step(blend()) < 3f, "${step(blend())}")
    }

    @Test
    fun itsOwnValueFromTheBandOnAndTheZoomAboveAtTheBorder() {
        val b = blend()
        val own = cells(14, x0, y0)
        val t = b.tile(14, x0, y0)!!
        // A z14 tile is 1.67 km wide here: the band is 46 cells.
        assertEquals(own[128 * 256 + 128], t[128 * 256 + 128])
        assertEquals(own[255 * 256 + 255], t[255 * 256 + 255], "toward the held neighbours nothing fades")
        val above = b.pyramid.window(14, x0 * 256 - 1, y0 * 256 + 128, 1, 1).values[0]
        assertTrue(abs(t[128 * 256] - above) < 3f, "${t[128 * 256]} beside $above")
        assertNull(b.tile(14, x0 - 1, y0))
    }

    @Test
    fun aWindowAcrossTheBorderIsTheTwoTilesSideBySide() {
        for (z in listOf(14, 15)) {
            val x = x0 shl (z - 14)
            val y = (y0 shl (z - 14)) * 256 + 20
            val across = blend().pyramid.window(z, x * 256 - 64, y, 128, 32).values
            val west = blend().pyramid.window(z, x * 256 - 64, y, 64, 32).values
            val east = blend().pyramid.window(z, x * 256, y, 64, 32).values
            for (j in 0 until 32) for (i in 0 until 128) assertEquals(if (i < 64) west[j * 64 + i] else east[j * 64 + i - 64], across[j * 128 + i], "z$z cell $i,$j")
        }
    }

    @Test
    fun withEveryNeighbourHeldATileIsItsOwn() {
        val own = cells(14, x0, y0)
        val b = DepthBlend(8, 15, has = { _, _, _ -> true }) { _, _, _ -> own }
        assertSame(own, b.tile(14, x0, y0))
    }

    @Test
    fun whereNothingWiderIsHeldATileKeepsItsCells() {
        val b = DepthBlend(8, 15, has = { z, x, y -> z == 14 && x == x0 && y == y0 }) { z, x, y -> cells(z, x, y) }
        assertContentEquals(cells(14, x0, y0), b.tile(14, x0, y0))
        assertEquals(listOf(14), b.depths(14, x0, y0, 64).map { it.zoom })
    }

    // ---- a map's tile cut at the map's box ----

    /** The map's box ends in the middle of tile x0's width; the map holds z14 to there, all of z13 and up is held whole. */
    private val box = PackBounds(-125.0, 40.0, WebMercator.xToLon(x0 + 0.5, 14), 50.0)
    private fun inBox(z: Int, x: Int) = z <= 13 || z == 14 && x <= x0
    private fun cutBlend() = DepthBlend(8, 15, has = { z, x, _ -> inBox(z, x) }, cut = { z, x, _ -> box.takeIf { z == 14 && x == x0 } }) { z, x, y -> cells(z, x, y) }

    @Test
    fun aCutTileFadesAtTheBoxAndIsTheZoomAbovePastIt() {
        val t = cutBlend().tile(14, x0, y0)!!
        val own = cells(14, x0, y0)
        val above = DepthBlend(8, 13, has = { _, _, _ -> true }) { z, x, y -> cells(z, x, y) }.pyramid.window(14, x0 * 256, y0 * 256, 256, 256).values
        for (j in listOf(0, 100, 255)) {
            for (i in 0 until 80) assertEquals(own[j * 256 + i], t[j * 256 + i], 0.01f, "inside, cell $i")
            for (i in 128 until 256) assertEquals(above[j * 256 + i], t[j * 256 + i], 0.01f, "past the box, cell $i")
            for (i in 1 until 256) assertTrue(abs(t[j * 256 + i] - t[j * 256 + i - 1]) < 3f, "a step at cell $i")
        }
        // Every window has the same ground there, the tile beside it included.
        val y = y0 * 256 + 20
        val across = cutBlend().pyramid.window(14, x0 * 256 + 100, y, 200, 8).values
        val west = cutBlend().pyramid.window(14, x0 * 256 + 100, y, 60, 8).values
        val east = cutBlend().pyramid.window(14, x0 * 256 + 160, y, 140, 8).values
        for (j in 0 until 8) for (i in 0 until 200) assertEquals(if (i < 60) west[j * 60 + i] else east[j * 140 + i - 60], across[j * 200 + i], 0.01f, "cell $i,$j")
        val d = cutBlend().depths(14, x0, y0, 64)
        assertEquals(listOf(14, 13), d.map { it.zoom })
        assertEquals(1f, d[0].share!![10 * 64 + 5])
        assertEquals(0f, d[0].share!![10 * 64 + 40], "past the box the shade is the other depth's")
        for (p in 0 until 64 * 64) assertEquals(1f, d[0].share!![p] + d[1].share!![p], 1e-4f)
    }

    /** The map alone, cut at the box on every zoom: past it its deepest cells stand, not its widest. */
    @Test
    fun aCutTileKeepsItsCellsPastTheBoxWhereNobodyElseHoldsTheGround() {
        fun west(z: Int, x: Int) = WebMercator.xToLon(x.toDouble(), z) < box.maxLon
        val b = DepthBlend(8, 15, has = { z, x, _ -> z <= 14 && west(z, x) }, cut = { z, x, _ -> box.takeIf { west(z, x) && !west(z, x + 1) } }) { z, x, y -> cells(z, x, y) }
        val own = cells(14, x0, y0)
        val t = b.tile(14, x0, y0)!!
        // To 300 m from the tile's east edge, where the map's z14 ends.
        for (j in listOf(0, 128)) for (i in (0 until 80) + (128 until 205)) assertEquals(own[j * 256 + i], t[j * 256 + i], 0.01f, "cell $i")
        val d = b.depths(14, x0, y0, 64)
        assertEquals(14, d[0].zoom)
        for (i in listOf(5, 40)) assertEquals(1f, d[0].share?.get(10 * 64 + i) ?: 1f, 1e-4f, "pixel $i is drawn for the map's own depth")
        for (p in 0 until 64 * 64) assertTrue(abs(d.sumOf { (it.share?.get(p) ?: 1f).toDouble() } - 1) < 1e-4)
    }

    // ---- other borders than a west one ----

    @Test
    fun theStepAtANorthSouthBorderIsGone() {
        fun step(b: DepthBlend) = b.pyramid.window(14, x0 * 256 + 256, y0 * 256 - 8, 1, 16).values.let { g -> (1 until 16).maxOf { abs(g[it] - g[it - 1]) } }
        assertTrue(step(blend(bandM = 0.0)) > 15f)
        assertTrue(step(blend()) < 3f, "${step(blend())}")
        val shares = blend().depths(14, x0, y0, 64)[0].share!!
        assertTrue(shares[63] < 0.02f, "at the north border")
        assertEquals(1f, shares[63 * 64 + 63], "at the held tile south of it")
    }

    @Test
    fun whereThreeDepthsMeetEveryWindowHasOneSurface() {
        // Round the corner of z14 tile cx/y0: south-west z14, north-west z13, east z12.
        val cx = x0 + 2
        val has = { z: Int, x: Int, y: Int -> z <= 12 || z == 13 && x < cx / 2 || z == 14 && x < cx && y >= y0 }
        fun corner(bandM: Double = EdgeBlend.BAND_M) = DepthBlend(8, 15, bandM, has) { z, x, y -> cells(z, x, y) }
        val n = 32
        fun window(b: DepthBlend) = b.pyramid.window(14, cx * 256 - n / 2, y0 * 256 - n / 2, n, n).values
        fun step(g: FloatArray) = (0 until n).maxOf { j -> (0 until n).maxOf { i -> maxOf(if (i > 0) abs(g[j * n + i] - g[j * n + i - 1]) else 0f, if (j > 0) abs(g[j * n + i] - g[(j - 1) * n + i]) else 0f) } }
        assertTrue(step(window(corner(0.0))) > 30f, "40 m between z14 and z12")
        val all = window(corner())
        assertTrue(step(all) < 4f, "${step(all)}")
        for (qy in 0..1) for (qx in 0..1) {
            val h = n / 2
            val part = corner().pyramid.window(14, cx * 256 - h + qx * h, y0 * 256 - h + qy * h, h, h).values
            for (j in 0 until h) for (i in 0 until h) assertEquals(all[(qy * h + j) * n + qx * h + i], part[j * h + i], "quarter $qx,$qy cell $i,$j")
        }
        val d = corner().depths(14, cx - 1, y0, 64)
        assertEquals(listOf(14, 13, 12), d.map { it.zoom })
        for (p in 0 until 64 * 64) assertTrue(abs(d.sumOf { it.share!![p].toDouble() } - 1) < 1e-5)
        assertTrue(d[2].share!![63] > 0.9f, "at the corner the widest, which is what is drawn past it")
    }

    @Test
    fun theSharesFollowTheDepthsAndAreOneInAll() {
        val b = blend()
        val edge = b.depths(14, x0, y0, 64)
        assertEquals(listOf(14, 13), edge.map { it.zoom })
        for (p in 0 until 64 * 64) assertTrue(abs(edge.sumOf { it.share!![p].toDouble() } - 1) < 1e-5)
        assertTrue(edge[0].share!![32 * 64] < 0.02f, "at the border the depth of the tile beside it")
        assertEquals(1f, edge[0].share!![32 * 64 + 32])
        assertEquals(listOf(13), b.depths(14, x0 - 1, y0, 64).map { it.zoom }, "outside: one depth")
        assertNull(b.depths(14, x0 - 1, y0, 64)[0].share)
        // Past the deepest zoom: the tile in the middle of a held one has that depth alone, one at its border both.
        assertEquals(listOf(14), b.depths(16, x0 * 4 + 2, y0 * 4 + 2, 64).map { it.zoom })
        assertEquals(listOf(14, 13), b.depths(16, x0 * 4, y0 * 4 + 2, 64).map { it.zoom })
    }
}
