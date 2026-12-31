package io.github.jasondorjeshort.dystopo.app.firstrun

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * T106 (a T95 follow-up): the first-run card (no pack) gives the bottom of the map to a trip card, the Routes list, a
 * planned route's card or navigation; after a relaunch with no pack it covered an open trip's card.
 */
class FirstRunCardYieldTest {
    @Test
    fun theCardYieldsToTheCardsBelowIt() {
        assertFalse(cardsOwnTheBottom(trip = false, routePhase = "idle", navigating = false))
        assertTrue(cardsOwnTheBottom(trip = true, routePhase = "idle", navigating = false))
        assertTrue(cardsOwnTheBottom(trip = false, routePhase = "planned", navigating = false))
        assertTrue(cardsOwnTheBottom(trip = false, routePhase = "waitingForEnd", navigating = false))
        assertTrue(cardsOwnTheBottom(trip = false, routePhase = "idle", navigating = true))
    }

    /** T590b: the card's own reading is newer than the map's message, or older: the card is up only while both say that no map is held. */
    @Test
    fun theCardIsUpOnlyWhileBothReadingsSayNoMap() {
        for (m in MapMessage.entries.filter { it.firstRun }) {
            assertTrue(noMapStill(m, noPack = true), m.code) // a start with no map, and after the last one is removed
            assertFalse(noMapStill(m, noPack = false), m.code) // the first map has just become whole
        }
        for (m in MapMessage.entries.filter { !it.firstRun } + null) for (noPack in listOf(true, false)) assertFalse(noMapStill(m, noPack))
    }
}
