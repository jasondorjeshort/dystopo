package io.github.jasondorjeshort.dystopo.app.settings

import io.github.jasondorjeshort.dystopo.app.settings.BackgroundWork.AreaRoutes
import io.github.jasondorjeshort.dystopo.app.settings.BackgroundWork.Cache
import io.github.jasondorjeshort.dystopo.app.settings.BackgroundWork.Downloads
import io.github.jasondorjeshort.dystopo.app.settings.BackgroundWork.SearchIndex
import io.github.jasondorjeshort.dystopo.app.settings.BackgroundWork.Snapshot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** T478: the "Background work" lines (the row's, the Settings list's, the dump's), from the figures the app keeps. Pure. */
class BackgroundWorkTest {
    @Test
    fun theRowsRoutesLine() {
        assertEquals("Routes: ready", BackgroundWork.routesLine(BackgroundWork.READY))
        assertEquals("Routes: building 40 %", BackgroundWork.routesLine(BackgroundWork.BUILDING, 4, 10))
        assertEquals("Routes: building 0 %", BackgroundWork.routesLine(BackgroundWork.BUILDING, 0, 0), "measuring: no pieces counted yet")
        assertEquals("Routes: building 99 %", BackgroundWork.routesLine(BackgroundWork.BUILDING, 199, 200), "rounded down: 100 % only when done")
        assertEquals("Routes: building 40 %, paused until Dystopo is open", BackgroundWork.routesLine(BackgroundWork.PAUSED, 4, 10))
        assertEquals("Routes: not built", BackgroundWork.routesLine(BackgroundWork.NOT_BUILT))
        assertEquals("Routes: cancelled", BackgroundWork.routesLine(BackgroundWork.CANCELLED))
        assertEquals("Routes: not built", BackgroundWork.routesLine("refused"), "any other word reads not built")
    }

    @Test
    fun theListsRoutesLine() {
        val ready = AreaRoutes("a", "Rainier", BackgroundWork.READY)
        assertEquals("Routes: no offline areas", BackgroundWork.routesSummary(emptyList()))
        assertEquals("Routes: ready for Rainier", BackgroundWork.routesSummary(listOf(ready)))
        assertEquals("Routes: not built for Rainier", BackgroundWork.routesSummary(listOf(ready.copy(state = BackgroundWork.NOT_BUILT))))
        assertEquals("Routes: cancelled for Rainier", BackgroundWork.routesSummary(listOf(ready.copy(state = BackgroundWork.CANCELLED))))
        val building = AreaRoutes("b", "Mont Blanc", BackgroundWork.BUILDING, 3, 12)
        assertEquals("Routes: building 25 % for Mont Blanc (1 more area)", BackgroundWork.routesSummary(listOf(ready, building)))
        assertEquals("Routes: building 25 % for Mont Blanc, paused until Dystopo is open", BackgroundWork.routesSummary(listOf(building.copy(state = BackgroundWork.PAUSED))))
        val notBuilt = AreaRoutes("c", "Bonneville", BackgroundWork.NOT_BUILT)
        assertEquals("Routes: ready for 2 areas, not built for 1", BackgroundWork.routesSummary(listOf(ready, notBuilt, ready.copy(id = "d"))))
        assertEquals("Routes: not built for 2 areas, cancelled for 1", BackgroundWork.routesSummary(listOf(notBuilt, notBuilt.copy(id = "e"), ready.copy(state = BackgroundWork.CANCELLED))))
    }

    @Test
    fun theOtherLines() {
        assertEquals("Search index: no maps to search", BackgroundWork.searchLine(emptyList()))
        assertEquals("Search index: ready", BackgroundWork.searchLine(listOf(SearchIndex("ready"), SearchIndex("ready"))))
        assertEquals("Search index: building 40 %", BackgroundWork.searchLine(listOf(SearchIndex("ready"), SearchIndex("building", 40, 100))))
        assertEquals("Search index: ready for 1 of 2 maps", BackgroundWork.searchLine(listOf(SearchIndex("ready"), SearchIndex("idle"))))
        assertEquals("Search index: built at the first search", BackgroundWork.searchLine(listOf(SearchIndex("idle"))))
        assertEquals("Search index: not built (not enough memory)", BackgroundWork.searchLine(listOf(SearchIndex("refused"))))
        assertEquals("Downloads: none", BackgroundWork.downloadsLine(Downloads()))
        assertEquals("Downloads: Rainier 40 %, 2 waiting", BackgroundWork.downloadsLine(Downloads("Rainier", 40, areasWaiting = 1, packsWaiting = 1)))
        assertEquals("Downloads: 1 map downloading", BackgroundWork.downloadsLine(Downloads(packsRunning = 1)))
        assertEquals("Tile cache upkeep: starts with the map", BackgroundWork.cacheLine(Cache(false, false, 500)))
        assertEquals("Tile cache upkeep: waiting while the map tiles are counted", BackgroundWork.cacheLine(Cache(true, true, 500)))
        assertEquals("Tile cache upkeep: no check yet (500 MB budget)", BackgroundWork.cacheLine(Cache(true, false, 500)))
        assertEquals("Tile cache upkeep: within the 500 MB budget", BackgroundWork.cacheLine(Cache(true, false, 500, lastAt = 1_000L, now = 2_000L)))
        val trimmed = Cache(true, false, 500, lastAt = 0L, steps = 3, usedAfterBytes = 120L shl 20, now = 5 * 60_000L)
        assertEquals("Tile cache upkeep: last trimmed 5 min ago, to 120 MB of 500 MB", BackgroundWork.cacheLine(trimmed))
        assertEquals("Tile cache upkeep: last trimmed 5 min ago, to 120 MB of 500 MB; the rest is on screen or kept", BackgroundWork.cacheLine(trimmed.copy(fits = false)))
        assertEquals(listOf("just now", "59 min ago", "3 h ago", "2 days ago"), listOf(30_000L, 59 * 60_000L, 3 * 3_600_000L, 49 * 3_600_000L).map { BackgroundWork.ago(it) })
    }

    @Test
    fun theDumpsAndTheJsonsFigures() {
        val s = Snapshot(
            listOf(AreaRoutes("a", "Rainier", BackgroundWork.BUILDING, 3, 12), AreaRoutes("b", "Mont Blanc", BackgroundWork.NOT_BUILT)),
            listOf(SearchIndex("ready")), Downloads(), Cache(true, false, 500, runs = 2),
        )
        assertEquals(
            listOf("Routes: building 25 % for Rainier (1 more area)", "Search index: ready", "Downloads: none", "Tile cache upkeep: no check yet (500 MB budget)"),
            BackgroundWork.lines(s),
        )
        val dump = BackgroundWork.dumpLines(s)
        assertTrue("routes area=1 state=building percent=25 done=3 of=12" in dump, dump.toString())
        assertTrue("routes area=2 state=not-built percent=0 done=0 of=0" in dump, dump.toString())
        assertTrue(dump.none { "Mont Blanc" in it && !it.startsWith("line ") }, "names only in the list's lines, which the dump's scrub reads")
        assertTrue(dump.none { Regex("\\d\\.\\d").containsMatchIn(it) }, "whole numbers only: no decimal for the scrub to read as a place")
        val j = BackgroundWork.json(s)
        @Suppress("UNCHECKED_CAST") val routes = j["routes"] as List<Map<String, Any?>>
        assertEquals(listOf("building", "not-built"), routes.map { it["state"] })
        assertEquals("Routes: building 25 %", routes[0]["line"])
    }
}
