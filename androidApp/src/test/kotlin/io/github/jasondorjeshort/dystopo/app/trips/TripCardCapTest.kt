package io.github.jasondorjeshort.dystopo.app.trips

import kotlin.test.Test
import kotlin.test.assertEquals

/** T538: the trip card's greatest height under the top row ([tripCardCap]), on an upright phone of 411 by 914 dp. */
class TripCardCapTest {
    @Test
    fun theCardStaysUnderTheChipsBelowTheTopRow() {
        // The credit line takes 148 dp, the top row ends at 100, the chips under it at 180; 8 dp between.
        assertEquals(914f - 148f - 180f - 8f, tripCardCap(914f, 148f, 24f, 100f, 180f, 0f, least = 120f), 0.01f)
    }

    @Test
    fun theScaleBarsLineStaysOverTheCardWhileThereIsRoom() {
        assertEquals(914f - 148f - 240f - 8f, tripCardCap(914f, 148f, 24f, 100f, 180f, 240f, least = 120f), 0.01f)
        // On its side: no room for the line, room enough under the chips.
        assertEquals(127f, tripCardCap(411f, 160f, 24f, 76f, 116f, 180f, least = 120f), 0.01f)
    }

    @Test
    fun theChipsYieldWhereTheCardWouldKeepLessThanItsLeast() {
        // A phone on its side: 143 dp under the top row, 63 under the chips. The chips' room goes to the card.
        assertEquals(143f, tripCardCap(411f, 160f, 24f, 100f, 180f, 0f, least = 120f), 0.01f)
    }

    @Test
    fun theCardKeepsItsLeastButNeverPassesTheStatusBar() {
        // 42 dp under the top row: the card keeps its header row and two lines, over the top row's lower edge.
        assertEquals(120f, tripCardCap(310f, 160f, 24f, 100f, 100f, 0f, least = 120f), 0.01f)
        // A window with less than that under the status bar: what there is.
        assertEquals(96f, tripCardCap(280f, 160f, 24f, 100f, 100f, 0f, least = 120f), 0.01f)
        assertEquals(0f, tripCardCap(100f, 160f, 24f, 100f, 100f, 0f, least = 120f), 0.01f)
    }

    @Test
    fun chipsThatEndAboveTheTopRowTakeNothing() {
        assertEquals(658f, tripCardCap(914f, 148f, 24f, 100f, 0f, 0f, least = 120f), 0.01f)
    }
}
