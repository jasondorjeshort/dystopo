package io.github.jasondorjeshort.dystopo.app.nav

import io.github.jasondorjeshort.dystopo.app.routing.CardBands
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** T518: the navigation card's place by the window's shape ([NavCardSide]). */
class NavCardSideTest {
    // A Pixel 6 class phone: 411 by 914 dp (the sweep's emulator).
    private val narrow = 411f
    private val long = 914f

    @Test
    fun portraitIsUnchanged() {
        for (scale in listOf(1f, 1.3f, 2f)) {
            val p = NavCardSide.place(narrow, long, scale)
            assertEquals(NavCardSide.TOP, p.side)
            assertEquals(narrow - 16f, p.widthDp, "upright the card spans the window less 8 dp each side")
            assertNull(p.share)
        }
        // A wide upright window (a tablet): at most 520 dp, as before.
        assertEquals(520f, NavCardSide.place(800f, 1280f, 1f).widthDp)
        // A square window is not wider than tall.
        assertEquals(NavCardSide.TOP, NavCardSide.side(600f, 600f))
    }

    @Test
    fun portraitBandIsTheOldOne() {
        for ((left, right) in listOf(60f to 0f, 60f to 140f, 0f to 200f)) {
            assertEquals(CardBands.navBand(long, 84f, 40f, left, right), NavCardSide.band(NavCardSide.TOP, long, 84f, 40f, left, right))
        }
    }

    @Test
    fun landscapeAtTheStartSideWithinTheShare() {
        for (scale in listOf(1f, 2f)) {
            val p = NavCardSide.place(long, narrow, scale)
            assertEquals(NavCardSide.START, p.side, "font scale $scale")
            assertTrue(p.widthDp >= NavCardSide.MIN_DP, "at least ${NavCardSide.MIN_DP} dp at $scale: ${p.widthDp}")
            assertTrue(p.widthDp <= long * NavCardSide.MAX_SHARE + 0.01f, "at most ${NavCardSide.MAX_SHARE} at $scale: ${p.widthDp}")
        }
        assertEquals(long * 0.35f, NavCardSide.place(long, narrow, 1f).widthDp, 0.01f)
        assertEquals(long * NavCardSide.SHARE_AT_2, NavCardSide.place(long, narrow, 2f).widthDp, 0.01f)
        assertEquals(long * NavCardSide.SHARE_AT_2, NavCardSide.place(long, narrow, 3f).widthDp, 0.01f) // no wider past 2.0
        // Halfway between 1.0 and 2.0, halfway between the shares; below 1.0, the 1.0 share.
        assertEquals((NavCardSide.SHARE + NavCardSide.SHARE_AT_2) / 2, NavCardSide.share(1.5f), 0.0001f)
        assertEquals(NavCardSide.SHARE, NavCardSide.share(0.85f))
    }

    @Test
    fun theFloorAndTheCap() {
        // A small phone on its side, 640 dp: 35% is 224, so the 280 dp floor holds (under 45%, 288).
        assertEquals(280f, NavCardSide.startWidthDp(640f, 1f))
        // Narrower still, 560 dp: 280 would be 50%, so the 45% cap wins and the map keeps the rest.
        assertEquals(560f * NavCardSide.MAX_SHARE, NavCardSide.startWidthDp(560f, 1f), 0.01f)
        // A tablet on its side, 1280 dp: the share alone.
        assertEquals(1280f * 0.35f, NavCardSide.startWidthDp(1280f, 1f), 0.01f)
    }

    @Test
    fun landscapeBandStopsAboveTheMapRowOnly() {
        // At the start side the right-hand chips stand beside the card, so only the left-hand map row counts.
        val band = NavCardSide.band(NavCardSide.START, narrow, 84f, 40f, 70f, 160f)
        assertEquals(narrow - 84f - 40f - 70f, band)
        assertTrue(84f + band + 70f <= narrow - 40f, "the band ends above the left-hand map row")
        assertTrue(band > NavCardSide.band(NavCardSide.TOP, narrow, 84f, 40f, 70f, 160f), "upright the taller right stack would cut it")
        assertEquals(0f, NavCardSide.band(NavCardSide.START, 150f, 84f, 40f, 70f, 0f), "never below 0")
    }

    @Test
    fun cameraInset() {
        assertEquals(0, NavCardSide.cameraInsetPx(NavCardSide.TOP, 1000f, 21f, 2400))
        assertEquals(0, NavCardSide.cameraInsetPx(NavCardSide.START, null, 21f, 2400))
        assertEquals(882, NavCardSide.cameraInsetPx(NavCardSide.START, 861f, 21f, 2400))
        assertEquals(1200, NavCardSide.cameraInsetPx(NavCardSide.START, 1500f, 21f, 2400), "never past half the map")
    }
}
