package io.github.jasondorjeshort.dystopo.app

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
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

    @Test
    fun onItsSideTheLineIsFramedBesideTheChrome() {
        // T422: a 2,400 x 1,080 px window: Search and the online column on the left to 600 px, the settings row on the right
        // from 1,860 px, the card's top 650 px above the bottom, a 60 px status bar.
        val chrome = listOf(floatArrayOf(21f, 90f, 600f, 180f), floatArrayOf(150f, 200f, 570f, 368f), floatArrayOf(1860f, 95f, 2370f, 180f))
        val p = FitPadding.beside(chrome, 2400, 1080, 60, 650, d)!!
        assertContentEquals(intArrayOf(600 + 42, 60 + 42, 2400 - 1860 + 42, 650 + 42), p)
        // Upright, or with no room between the columns, there is none.
        assertTrue(FitPadding.beside(chrome, 1080, 2400, 60, 650, d) == null)
        assertTrue(FitPadding.beside(listOf(floatArrayOf(0f, 0f, 1150f, 100f), floatArrayOf(1250f, 0f, 2400f, 100f)), 2400, 1080, 60, 650, d) == null)
    }

    @Test
    fun aLinePassingTheControlsKeepsBesideThem() {
        // T422: font scale 2.0 upright: the readout strip on the left (21 to 447 px wide, 575 to 1,080 px down) and the
        // position button on the right (922 to 1,048) reach into a frame from 759 to 1,179 px down a 1,080 px wide map.
        val pad = intArrayOf(105, 759, 105, 1221)
        val strip = floatArrayOf(21f, 575f, 447f, 1080f)
        val button = floatArrayOf(922f, 1080f, 1048f, 1200f)
        // Both sides leave 1,080 - 489 - 200 = 391 px, under the 420 px frame: the strip, reaching further in, is cleared.
        assertContentEquals(intArrayOf(447 + 42, 759, 105, 1221), FitPadding.clearSides(pad, listOf(strip, button), 1080, 2400, d))
        // A control above the frame is left alone; none in it changes nothing.
        assertContentEquals(pad, FitPadding.clearSides(pad, listOf(floatArrayOf(21f, 300f, 447f, 700f)), 1080, 2400, d))
        // On a wide map both sides are cleared.
        assertContentEquals(intArrayOf(489, 759, 2400 - 2274 + 42, 1221), FitPadding.clearSides(pad, listOf(strip, floatArrayOf(2274f, 1080f, 2390f, 1200f)), 2400, 2400, d))
    }

    @Test
    fun fitFoldsAnExpandedCardOnlyWhenItLeavesTooLittleMap() {
        // T485, from route-fit at font scale 2.0 (2.625 px per dp, a 2220 px map): the chips end at 265 px.
        val d = 2.625f
        // The expanded card's top at 596 px from the window's top (1624 px from the bottom): a 271 px band, under 160 dp.
        assertEquals(2220 - 1624 - 265 - 84, FitPadding.freeBandPx(265, 1624, 2220, d))
        assertTrue(FitPadding.foldCardFirst(cardCompact = false, chromeBottomPx = 265, cardTopPx = 1624, mapHeightPx = 2220, density = d))
        // The same card compact (its top at 1361 px): nothing to fold; an expanded card at phone width leaves room.
        assertFalse(FitPadding.foldCardFirst(cardCompact = true, chromeBottomPx = 265, cardTopPx = 1624, mapHeightPx = 2220, density = d))
        assertFalse(FitPadding.foldCardFirst(cardCompact = false, chromeBottomPx = 265, cardTopPx = 900, mapHeightPx = 2220, density = d))
        // No map measured yet: fit as before.
        assertFalse(FitPadding.foldCardFirst(cardCompact = false, chromeBottomPx = 265, cardTopPx = 1624, mapHeightPx = 0, density = d))
    }

    @Test
    fun onItsSideTheLineClearsTheNavigationCardOnTheSideItStands() {
        // T541: a 1,600 x 720 dp window at 1.5 px per dp, the navigation card open at the start side (8 dp in, 560 dp wide).
        val d = 1.5f
        val none = emptyList<FloatArray>()
        val pad = FitPadding.of(chromeBottomPx = 300, cardTopPx = 300, mapHeightPx = 1080, density = d)
        assertContentEquals(intArrayOf(60, 324, 60, 324), pad) // the top's chrome alone: the frame starts under the card
        val card = floatArrayOf(12f, 126f, 852f, 700f)
        assertContentEquals(intArrayOf(852 + 24, 324, 60, 324), FitPadding.clearCard(pad, card, none, 2400, 1080, d))
        // At the other side (a mirrored layout) the right is padded instead.
        assertContentEquals(intArrayOf(60, 324, 852 + 24, 324), FitPadding.clearCard(pad, floatArrayOf(1548f, 126f, 2388f, 700f), none, 2400, 1080, d))
        // A card that ends above the frame, one already cleared, or none changes nothing.
        assertContentEquals(pad, FitPadding.clearCard(pad, floatArrayOf(12f, 126f, 852f, 320f), none, 2400, 1080, d))
        val clear = intArrayOf(900, 80, 500, 324)
        assertContentEquals(clear, FitPadding.clearCard(clear, card, none, 2400, 1080, d))
        assertContentEquals(pad, FitPadding.clearCard(pad, null, none, 2400, 1080, d))
    }

    @Test
    fun besideTheCardTheOtherSideGivesWayBeforeTheFrameIsASliver() {
        // T541: 2.625 px per dp, a 1,500 px wide window: the card to 700 px and a 500 px pad at the right leave under 420 px.
        val none = emptyList<FloatArray>()
        val card = floatArrayOf(21f, 221f, 700f, 800f)
        val p = FitPadding.clearCard(intArrayOf(105, 105, 500, 300), card, none, 1500, 1080, d)
        assertContentEquals(intArrayOf(742, 105, 1500 - 742 - 420, 300), p)
        // Read on the emulator at font scale 2.0 and a large display size (3.25 px per dp), where the frame stood under the
        // card: past it at the left, and at the right past the Waypoint chip (from 1,729 px) as far as 160 dp allow.
        val chips = listOf(floatArrayOf(1773f, 117f, 2361f, 247f), floatArrayOf(1729f, 267f, 2374f, 391f), floatArrayOf(26f, 104f, 741f, 236f))
        assertContentEquals(
            intArrayOf(1162 + 52, 130, 2400 - 1214 - 520, 430),
            FitPadding.clearCard(intArrayOf(130, 130, 130, 430), floatArrayOf(154f, 273f, 1162f, 784f), chips, 2400, 1080, 3.25f),
        )
        // With room for both, the chips are cleared by the whole margin; ones above the frame do not count.
        assertContentEquals(intArrayOf(742, 105, 2400 - 1900 + 42, 300), FitPadding.clearCard(intArrayOf(105, 105, 105, 300), card, listOf(floatArrayOf(1900f, 200f, 2380f, 300f), floatArrayOf(1500f, 0f, 2380f, 100f)), 2400, 1080, d))
        // No room beside it even at the least side padding: as it was.
        assertContentEquals(intArrayOf(105, 105, 500, 300), FitPadding.clearCard(intArrayOf(105, 105, 500, 300), floatArrayOf(21f, 221f, 1000f, 800f), none, 1500, 1080, d))
    }

    @Test
    fun uprightTheCardAcrossTheTopLeavesTheFitAsItWas() {
        // T541: the card is in the top's chrome upright; where the top gave way over it (font scale 2.0) the sides stay.
        val none = emptyList<FloatArray>()
        val pad = FitPadding.of(1300, 800, 2200, d)
        assertContentEquals(pad, FitPadding.clearCard(pad, floatArrayOf(21f, 221f, 1059f, 1300f), none, 1080, 2200, d))
    }
}
