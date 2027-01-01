package io.github.jasondorjeshort.dystopo.app.search

import io.github.jasondorjeshort.dystopo.app.routing.ROUTE_TILES_ONLY
import io.github.jasondorjeshort.dystopo.app.routing.routeSentence
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * T377: search has a coverage of its own. Inside an area kept as tiles (a downloaded area with no pack) search reads the
 * area's index, so it is searchable, while a route there still reads the shared [MapCoverage] and keeps saying that routes
 * need an offline map.
 */
class SearchCoverageTest {
    @Test
    fun searchAndTheRouteDifferInsideAnAreaKeptAsTiles() {
        // The chip's source inside such an area: its kept tiles.
        val route = MapCoverage.of(false, io.github.jasondorjeshort.dystopo.app.online.OnlineService.CACHED)
        assertEquals(MapCoverage.TILES_ONLY, route)
        val search = MapCoverage.forSearch(route, areaCovers = true)
        assertEquals(MapCoverage.VECTOR, search)
        assertEquals("found", MapCoverage.searchReason(search, 3))
        assertNull(MapCoverage.searchSentence(search, 3))
        // The route's answer is unchanged: both ends inside the area, the card's line and reason as before.
        assertEquals(MapCoverage.TILES_ONLY, MapCoverage.ofRoute(route, route))
        assertEquals("tiles-only", MapCoverage.ofRoute(route, route).code)
        assertEquals(ROUTE_TILES_ONLY, routeSentence(MapCoverage.ofRoute(route, route)))
    }

    @Test
    fun outsideAnAreaSearchReadsAsTheRouteDoes() {
        for (c in MapCoverage.entries) assertEquals(c, MapCoverage.forSearch(c, areaCovers = false))
        assertEquals(MapCoverage.VECTOR, MapCoverage.forSearch(MapCoverage.NO_MAP, areaCovers = true))
        assertEquals(SEARCH_TILES_ONLY, MapCoverage.searchSentence(MapCoverage.TILES_ONLY, 0))
    }

    /** T620: while a downloaded area over the view is being looked at, the box does not say that there are map tiles only, nor offers a map. */
    @Test
    fun anAreaStillLookedAtIsNoMapTilesOnly() {
        for (c in listOf(MapCoverage.TILES_ONLY, MapCoverage.NO_MAP)) {
            val search = MapCoverage.forSearch(c, areaCovers = false, looking = true)
            assertEquals("looking", search.code)
            assertEquals(SEARCH_LOOKING, MapCoverage.searchSentence(search, 0))
            assertEquals(MapCoverage.VECTOR, MapCoverage.forSearch(c, areaCovers = true, looking = true), "a smaller area is known to have it")
        }
        assertEquals(MapCoverage.VECTOR, MapCoverage.forSearch(MapCoverage.VECTOR, areaCovers = false, looking = true))
    }

    /** T639: results speak for themselves: no word of a missing map above them; that an area is still looked at stays, as more may come. */
    @Test
    fun aMissingMapIsNotNamedAboveResults() {
        assertNull(MapCoverage.searchSentence(MapCoverage.TILES_ONLY, 3))
        assertNull(MapCoverage.searchSentence(MapCoverage.NO_MAP, 3))
        assertEquals(SEARCH_LOOKING, MapCoverage.searchSentence(MapCoverage.LOOKING, 3))
        assertEquals(SEARCH_TILES_ONLY, MapCoverage.searchSentence(MapCoverage.TILES_ONLY, 0))
        assertEquals(SEARCH_NO_MAP, MapCoverage.searchSentence(MapCoverage.NO_MAP, 0))
        assertEquals(SEARCH_LOOKING, MapCoverage.searchSentence(MapCoverage.LOOKING, 0))
    }

    /**
     * T391 (the closing sweep of wave 49, `features` search-tiles): with the pack off and the server unreachable the source
     * word at a place inside an area kept as tiles was `none`, so a route there read `no-map`; the area makes it `tiles-only`
     * whatever the network, and the card says routes need an offline map because the area has map tiles only.
     */
    @Test
    fun anAreaKeptAsTilesIsTilesOnlyForARouteWhateverTheNetwork() {
        val none = io.github.jasondorjeshort.dystopo.app.online.OnlineTiles.NONE
        val online = io.github.jasondorjeshort.dystopo.app.online.OnlineService.ONLINE
        val offline = MapCoverage.ofPlace(false, areaHolds = { true }, none)
        val reachable = MapCoverage.ofPlace(false, areaHolds = { true }, online)
        assertEquals(MapCoverage.TILES_ONLY, offline)
        assertEquals(offline, reachable, "the same answer with and without the network")
        assertEquals("tiles-only", MapCoverage.ofRoute(offline, offline).code)
        assertEquals(ROUTE_TILES_ONLY, routeSentence(MapCoverage.ofRoute(offline, offline)))
        // Outside any area nothing changes; a vector archive still wins; the area is asked only where nothing is there.
        assertEquals(MapCoverage.NO_MAP, MapCoverage.ofPlace(false, areaHolds = { false }, none))
        assertEquals(MapCoverage.VECTOR, MapCoverage.ofPlace(true, areaHolds = { true }, none))
        var asked = 0
        assertEquals(MapCoverage.TILES_ONLY, MapCoverage.ofPlace(false, areaHolds = { asked++; false }, online))
        assertEquals(0, asked, "a place with a source word does not ask the areas")
    }

    @Test
    fun whileTheAreaIsIndexed() {
        assertEquals("indexing", MapCoverage.searchReason(MapCoverage.VECTOR, 0, indexing = true))
        assertEquals("found", MapCoverage.searchReason(MapCoverage.VECTOR, 2, indexing = true))
        assertEquals("tiles-only", MapCoverage.searchReason(MapCoverage.TILES_ONLY, 0, indexing = true))
        assertEquals("Indexing places in Paradise 40%", areaIndexingLine("Paradise", 40, 100))
        assertEquals("Indexing places in Paradise...", areaIndexingLine("Paradise", 0, 0))
    }
}
