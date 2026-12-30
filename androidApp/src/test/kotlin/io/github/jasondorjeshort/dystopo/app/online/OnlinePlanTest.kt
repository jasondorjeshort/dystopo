package io.github.jasondorjeshort.dystopo.app.online

import io.github.jasondorjeshort.dystopo.app.AppSettings
import io.github.jasondorjeshort.dystopo.tiles.ContourTiles
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class OnlinePlanTest {
    @Test
    fun demTilesForAContourTileCoverItsWindow() {
        // A z12 contour tile: 512 px at its DEM zoom plus a halo, so it needs a 3x3 (or 2x2) block of 256-px tiles.
        val plan = ContourTiles.plan(12, 2130, 1453)
        val tiles = OnlineTiles.demTilesFor(plan.sampleZoom, plan.windowX, plan.windowY, plan.windowSize)
        assertTrue(tiles.all { it.first == plan.sampleZoom.coerceIn(OnlineTiles.DEM_MIN_ZOOM, OnlineTiles.DEM_MAX_ZOOM) })
        assertTrue(tiles.size in 4..9, "got ${tiles.size}")
        val xs = tiles.map { it.second }
        assertTrue(plan.windowX / 256 in xs && (plan.windowX + plan.windowSize - 1) / 256 in xs)
    }

    @Test
    fun deepWindowsReadTheDeepestServerZoom() {
        // z17 pixels map onto z15 tiles (overzoom): a 512-px window is under one or two z15 tiles per axis.
        val tiles = OnlineTiles.demTilesFor(17, 1024 * 4, 1024 * 4, 512)
        assertTrue(tiles.all { it.first == 15 })
        assertEquals(listOf(Triple(15, 4, 4)), tiles)
        // z4 windows average z6.
        assertTrue(OnlineTiles.demTilesFor(4, 0, 0, 256).all { it.first == 6 })
        assertEquals(16, OnlineTiles.demTilesFor(4, 0, 0, 256).size)
        // T87: with no server the phone's sources start at z8, so a z8 contour tile's z7 window reads z8 tiles.
        val z7 = OnlineTiles.demTilesFor(7, 20 * 256, 44 * 256, 136, minZoom = DirectSources.DEM_MIN_ZOOM)
        assertTrue(z7.all { it.first == 8 })
        assertEquals(listOf(Triple(8, 40, 88), Triple(8, 41, 88), Triple(8, 40, 89), Triple(8, 41, 89)), z7)
    }

    @Test
    fun serverSettingIsNormalized() {
        assertEquals("", AppSettings.normalizeServer("  "))
        assertEquals("http://10.0.2.2:8765", AppSettings.normalizeServer("http://10.0.2.2:8765/"))
        assertEquals("https://tiles.example.org/dystopo", AppSettings.normalizeServer("https://tiles.example.org/dystopo"))
        assertNull(AppSettings.normalizeServer("ftp://x"))
        assertNull(AppSettings.normalizeServer("10.0.2.2:8765"))
        assertNull(AppSettings.normalizeServer("http://x/\"><script>"))
    }
}
