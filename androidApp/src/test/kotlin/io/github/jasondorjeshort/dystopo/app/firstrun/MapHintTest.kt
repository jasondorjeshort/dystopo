package io.github.jasondorjeshort.dystopo.app.firstrun

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * T418: the outside line's place ([hintBottomPx], [hintOverlaps]) and its words. A window 1080 x 2400 px (the sweep's
 * Pixel 6 upright), the notice's columns 21 to 901 px (the position column kept clear at the right).
 */
class MapHintTest {
    private val h = 2400f
    private val left = 21f
    private val right = 901f
    private val floor = 2250f
    private val gap = 16f

    @Test
    fun standsAboveTheHighestLowControlInItsColumns() {
        val switch = floatArrayOf(21f, 2180f, 400f, 2250f)
        val credit = floatArrayOf(420f, 2190f, 1060f, 2250f)
        val strip = floatArrayOf(21f, 2080f, 880f, 2170f)
        val scale = floatArrayOf(21f, 2010f, 300f, 2070f)
        assertEquals(2010f - gap, hintBottomPx(h, left, right, floor, listOf(switch, credit, strip, scale), gap))
    }

    @Test
    fun ignoresTheTopBlockAndThePositionColumn() {
        val search = floatArrayOf(21f, 120f, 900f, 260f) // the top block: never what it stands on
        val position = floatArrayOf(950f, 1700f, 1060f, 1830f) // right of its columns
        val strip = floatArrayOf(21f, 2080f, 880f, 2170f)
        assertEquals(2080f - gap, hintBottomPx(h, left, right, floor, listOf(search, position, strip), gap))
    }

    @Test
    fun withNothingBelowItStandsOnTheFloor() {
        assertEquals(floor - gap, hintBottomPx(h, left, right, floor, emptyList(), gap))
        // An empty rectangle (a control measured at nothing) is not counted.
        assertEquals(floor - gap, hintBottomPx(h, left, right, floor, listOf(floatArrayOf(21f, 1500f, 21f, 1500f)), gap))
    }

    @Test
    fun overlapsNameWhatTheLineMeets() {
        val hint = floatArrayOf(100f, 1900f, 800f, 2000f)
        val others = mapOf(
            "readoutStrip" to floatArrayOf(21f, 2000f, 880f, 2100f), // touching edges do not meet
            "scaleBar" to floatArrayOf(21f, 1950f, 300f, 2010f),
            "searchBox" to floatArrayOf(21f, 120f, 900f, 260f),
        )
        assertEquals(listOf("scaleBar"), hintOverlaps(hint, others))
        assertTrue(hintOverlaps(hint, others - "scaleBar").isEmpty())
    }

    @Test
    fun theOwnersWords() {
        assertEquals("No offline map here", OUTSIDE_TEXT)
        assertEquals("Offline maps", OUTSIDE_ACTION)
    }

    @Test
    fun theLineOnlyWhereNothingDrawsButTheOverview() {
        // The chip's source words (OnlineView.source): the overview, nothing, or terrain cut from a wider zoom is blank; a map
        // tile the phone or the network serves is not.
        assertTrue(MapMessage.blank("world"))
        assertTrue(MapMessage.blank("none"))
        assertTrue(MapMessage.blank("wider")) // no map tile, only terrain cut from a coarser one
        for (drawn in listOf("cached", "online", "pack", "area")) kotlin.test.assertFalse(MapMessage.blank(drawn), drawn)
    }
}
