package io.github.jasondorjeshort.dystopo.app

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertTrue

/** T122: a route or trip fit clears the chrome at the top of the map and the card at the bottom ([FitPadding]). */
class FitPaddingTest {
    private val d = 2.625f // a Pixel 6

    @Test
    fun clearsTheChipsAndTheCard() {
        // The Routes chip's bottom at 600 px, the route card's top 900 px above the map's bottom, a 2,200 px map.
        val p = FitPadding.of(chromeBottomPx = 600, cardTopPx = 900, mapHeightPx = 2200, density = d)
        assertContentEquals(intArrayOf(105, 600 + 42, 105, 900 + 42), p)
        assertTrue(p[1] >= 600)
    }

    @Test
    fun nothingMeasuredYetKeepsTheOldTop() {
        assertContentEquals(intArrayOf(105, 252, 105, 42), FitPadding.of(0, 0, 2200, d))
    }

    @Test
    fun theTopGivesWayBeforeTheFrameIsASliver() {
        // Font scale 2.0 with the tracks list open: the chrome reaches 1,300 px and the card 800 px of a 2,200 px map.
        val p = FitPadding.of(1300, 800, 2200, d)
        val frame = 2200 - p[1] - p[3]
        assertTrue(frame >= (FitPadding.MIN_FRAME_DP * d).toInt(), "frame $frame")
        assertContentEquals(intArrayOf(105, 2200 - 842 - 420, 105, 842), p)
        // Taller still: the top stops at the status bar and the bottom gives way too, never below 0.
        val q = FitPadding.of(2000, 2000, 2200, d)
        assertTrue(q[1] == (FitPadding.MIN_TOP_DP * d).toInt() && q[3] >= 0 && 2200 - q[1] - q[3] >= (FitPadding.MIN_FRAME_DP * d).toInt(), q.toList().toString())
    }

    @Test
    fun onePointOrAShortLineIsFramedAtStreetLevel() {
        // T422: one point on Rainier's flank widens to 400 m each way, about its centre.
        val b = minSpanBox(-121.76, 46.85, -121.76, 46.85, 400.0)
        val nsM = (b[3] - b[1]) * 111_320.0
        val ewM = (b[2] - b[0]) * 111_320.0 * kotlin.math.cos(Math.toRadians(46.85))
        assertTrue(kotlin.math.abs(nsM - 400) < 1 && kotlin.math.abs(ewM - 400) < 1, "$nsM x $ewM")
        assertTrue(kotlin.math.abs((b[0] + b[2]) / 2 + 121.76) < 1e-9 && kotlin.math.abs((b[1] + b[3]) / 2 - 46.85) < 1e-9)
        // A long line is left alone.
        assertContentEquals(listOf(6.80, 45.80, 6.90, 45.90), minSpanBox(6.80, 45.80, 6.90, 45.90, 400.0))
        // Long east to west but one latitude: only the north-south span widens.
        val flat = minSpanBox(6.80, 45.80, 6.90, 45.80, 400.0)
        assertTrue(flat[0] == 6.80 && flat[2] == 6.90 && flat[3] > flat[1])
    }

    @Test
    fun aShortLineAtTheSeamStaysOneBox() {
        // T422: a point at the antimeridian widens past 180 in the east, never below -180 in the west.
        val b = minSpanBox(-180.0, -16.0, -180.0, -16.0, 400.0)
        assertTrue(b[0] >= -180.0 && b[2] > 180.0 && b[2] - b[0] < 0.01, b.toString())
        val c = minSpanBox(179.9999, -16.0, 180.0001, -16.0, 400.0)
        assertTrue(c[0] < 180.0 && c[2] > 180.0, c.toString())
    }
}
