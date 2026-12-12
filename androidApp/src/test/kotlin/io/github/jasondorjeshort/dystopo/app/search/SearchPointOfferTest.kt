package io.github.jasondorjeshort.dystopo.app.search

import io.github.jasondorjeshort.dystopo.packs.PackBounds
import io.github.jasondorjeshort.dystopo.render.ContourUnits
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * T414: a chosen search result offers "Download around <name>" only while it is in or near the view ([pointNear]); far from
 * it, a row says where it is ([awayLine]) with Show and Clear.
 */
class SearchPointOfferTest {
    /** A z12-ish view around Paradise on Mount Rainier. */
    private val paradise = PackBounds(-121.80, 46.75, -121.68, 46.82)

    @Test
    fun aPointInOrJustOutsideTheViewIsNear() {
        assertTrue(pointNear(paradise, 46.786, -121.735), "in the view")
        assertTrue(pointNear(paradise, 46.84, -121.74), "just past the top edge, within half the view's height")
        assertTrue(pointNear(paradise, 46.78, -121.65), "just past the east edge")
        assertFalse(pointNear(paradise, 46.88, -121.760), "past the summit, more than half a view height north")
        assertFalse(pointNear(paradise, 45.832, 6.865), "Mont Blanc, another continent")
        assertTrue(pointNear(null, 45.832, 6.865), "no view read yet: the offer as before")
    }

    @Test
    fun aViewAcrossTheAntimeridianReadsAcrossIt() {
        val dateLine = PackBounds(179.0, -17.0, -179.0, -16.0) // west 179 E, east 179 W
        assertTrue(pointNear(dateLine, -16.5, 179.9))
        assertTrue(pointNear(dateLine, -16.5, -179.5))
        assertFalse(pointNear(dateLine, -16.5, 170.0))
        assertTrue(pointNear(PackBounds(-180.0, -85.0, 180.0, 85.0), 45.8, 6.9), "the whole world in view")
    }

    @Test
    fun theOfferNamesThePointAndTheFarRowSaysHowFar() {
        assertEquals("Download around Paradise", aroundLine("Paradise"))
        assertEquals("7912 km away", awayLine(7_912_000.0, ContourUnits.METERS))
        assertEquals("4916 mi away", awayLine(7_912_000.0, ContourUnits.FEET))
        val d = distanceFromView(paradise, 45.832, 6.865)!!
        assertTrue(d > 8_000_000 && d < 9_000_000, "Paradise to Mont Blanc, over 8,000 km: $d")
        assertEquals(null, distanceFromView(null, 45.832, 6.865))
        assertEquals("Show", SHOW)
        assertEquals("Clear", CLEAR)
    }

    @Test
    fun aHeldCircleShowsTheMutedLineInTheOffersPlace() { // T475
        assertEquals(SearchUi.Offer.HELD, offerOf(chosen = true, open = false, near = true, held = true))
        assertEquals(SearchUi.Offer.AROUND, offerOf(chosen = true, open = false, near = true, held = false))
        assertEquals(SearchUi.Offer.AROUND, offerOf(chosen = true, open = false, near = true, held = null))
        assertEquals(SearchUi.Offer.FAR, offerOf(chosen = true, open = false, near = false, held = true))
        assertEquals(null, offerOf(chosen = true, open = true, near = true, held = true))
        assertEquals(null, offerOf(chosen = false, open = false, near = true, held = true))
        assertEquals("Already on this phone", AROUND_HELD)
    }
}
