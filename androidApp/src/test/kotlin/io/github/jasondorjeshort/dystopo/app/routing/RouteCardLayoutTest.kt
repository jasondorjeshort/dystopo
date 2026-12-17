package io.github.jasondorjeshort.dystopo.app.routing

import io.github.jasondorjeshort.dystopo.render.ContourUnits
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** T479: the route card's compact and expanded rules and the left column's fold ([RouteCardLayout]). */
class RouteCardLayoutTest {
    private fun ids(phase: String, compact: Boolean, naming: Boolean = false) =
        RouteCardLayout.actions(CardActions.of(phase, canTryCrow = false, naming = naming), phase, compact, naming).map { it.id }

    @Test
    fun aRouteAndAPlanOpenCompactTheOtherPhasesDrawWhole() {
        assertTrue(RouteCardLayout.compact("route", expanded = false))
        assertTrue(RouteCardLayout.compact("planning", expanded = false))
        assertFalse(RouteCardLayout.compact("route", expanded = true))
        for (p in listOf("idle", "start", "pickStart", "waitingFix", "noLocation", "failed")) assertFalse(RouteCardLayout.compact(p, expanded = false), p)
    }

    @Test
    fun openDirectionsKeepTheCardExpanded() {
        assertFalse(RouteCardLayout.compact("route", expanded = false, directionsOpen = true))
        assertFalse(RouteCardLayout.compact("route", expanded = false, naming = true)) // the name field keeps the whole card
    }

    @Test
    fun compactKeepsGoSaveAndClearAndOffersMore() {
        assertEquals(listOf("go", "save", "clear", "cardMore"), ids("route", compact = true)) // T517: Clear visible, Fit behind More
        assertEquals(listOf("cancel", "cardMore"), ids("planning", compact = true))
    }

    @Test
    fun expandedShowsTheRestAndLessBeforeTheOverflow() {
        assertEquals(listOf("go", "save", "fit", "clear", "cardLess", "more"), ids("route", compact = false))
        assertEquals(listOf("cancel", "cardLess"), ids("planning", compact = false))
    }

    @Test
    fun theNameFieldAndTheShortPhasesKeepTheirActions() {
        assertEquals(listOf("saveNamed", "cancelName"), ids("route", compact = true, naming = true))
        assertEquals(listOf("cancel"), ids("failed", compact = false))
        assertEquals(emptyList(), ids("idle", compact = false))
    }

    @Test
    fun oneApproximateLineOnlyForARouteWithCaveats() {
        assertNull(RouteCardLayout.approximateLine(emptyList()))
        assertEquals("Approximate between the detailed ends", RouteCardLayout.approximateLine(listOf("a", "b")))
        assertEquals("a b", RouteCardLayout.approximateHelp(listOf("a", "b"), ContourUnits.METERS))
        assertEquals("In between, major roads from a coarse map: distance and time are approximate.", RouteCardLayout.approximateHelp(emptyList(), ContourUnits.METERS))
    }

    @Test
    fun aDragPastTheThresholdExpandsOrFolds() {
        assertTrue(RouteCardLayout.afterDrag(false, -RouteCardLayout.DRAG_DP))
        assertFalse(RouteCardLayout.afterDrag(true, RouteCardLayout.DRAG_DP))
        assertFalse(RouteCardLayout.afterDrag(false, -RouteCardLayout.DRAG_DP / 2))
        assertTrue(RouteCardLayout.afterDrag(true, RouteCardLayout.DRAG_DP / 2))
    }

    @Test
    fun theColumnFoldsWhileACardShowsAndNotWhileNavigating() {
        assertTrue(RouteCardLayout.foldsColumn("route", navigating = false))
        assertTrue(RouteCardLayout.foldsColumn("planning", navigating = false))
        assertTrue(RouteCardLayout.foldsColumn("start", navigating = false))
        assertFalse(RouteCardLayout.foldsColumn("idle", navigating = false))
        assertFalse(RouteCardLayout.foldsColumn("route", navigating = true))
    }
}
