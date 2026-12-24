package io.github.jasondorjeshort.dystopo.dem

import io.github.jasondorjeshort.dystopo.geo.WebMercator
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
