package io.github.jasondorjeshort.dystopo.app.search

import io.github.jasondorjeshort.dystopo.app.online.OnlineService
import io.github.jasondorjeshort.dystopo.app.online.OnlineTiles
import io.github.jasondorjeshort.dystopo.app.routing.ROUTE_NO_MAP
import io.github.jasondorjeshort.dystopo.app.routing.ROUTE_TILES_ONLY
import io.github.jasondorjeshort.dystopo.app.routing.routeSentence
import io.github.jasondorjeshort.dystopo.packs.PackBounds
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * T255: whether search and routes can answer at a place ([MapCoverage]): an offline map's vector archive covers it, only map
 * tiles draw there, or nothing; the reason codes and sentences of the search box, `GET /search` and the route card.
 */
class MapCoverageTest {
    /** A box around Mount Rainier, as a pack's vector archive covers it. */
    private val rainier = PackBounds(-121.95, 46.7, -121.55, 47.0)

    @Test
    fun aVectorArchivesBoxComesFirst() {
        assertTrue(MapCoverage.inside(listOf(rainier), 46.786, -121.735)) // Paradise
        assertTrue(MapCoverage.inside(listOf(rainier), 46.7, -121.95), "edges count")
        assertFalse(MapCoverage.inside(listOf(rainier), 45.833, 6.865)) // Mont Blanc
        assertFalse(MapCoverage.inside(emptyList(), 46.786, -121.735))
        // Inside a vector archive the view's source does not matter.
        for (s in listOf(OnlineTiles.PACK, OnlineService.ONLINE, OnlineService.CACHED, OnlineTiles.WIDER, OnlineTiles.NONE)) {
            assertEquals(MapCoverage.VECTOR, MapCoverage.of(true, s), s)
        }
    }

    @Test
    fun outsideEveryVectorArchiveTheSourceSaysTilesOrNothing() {
        // A terrain-only pack, a tile from the network, viewed earlier or kept by a map-only download, cut from a wider zoom.
        for (s in listOf(OnlineTiles.PACK, OnlineService.ONLINE, OnlineService.CACHED, OnlineTiles.WIDER)) {
            assertEquals(MapCoverage.TILES_ONLY, MapCoverage.of(false, s), s)
        }
        assertEquals(MapCoverage.NO_MAP, MapCoverage.of(false, OnlineTiles.NONE))
    }

    @Test
    fun theSearchReasonAndSentence() {
        assertEquals("found", MapCoverage.searchReason(MapCoverage.VECTOR, 3))
        assertNull(MapCoverage.searchSentence(MapCoverage.VECTOR, 3))
        assertEquals("no-match", MapCoverage.searchReason(MapCoverage.VECTOR, 0))
        assertEquals("No places match", MapCoverage.searchSentence(MapCoverage.VECTOR, 0))
        // Hits of a map elsewhere: the reason still says that nothing here is searched, the box lets them speak (T639).
        assertEquals("tiles-only", MapCoverage.searchReason(MapCoverage.TILES_ONLY, 2))
        assertEquals("Search needs an offline map or a downloaded area here; this view has map tiles only", MapCoverage.searchSentence(MapCoverage.TILES_ONLY, 0)) // T377
        assertNull(MapCoverage.searchSentence(MapCoverage.TILES_ONLY, 2))
        assertEquals("no-map", MapCoverage.searchReason(MapCoverage.NO_MAP, 0))
        assertEquals("No map data here to search", MapCoverage.searchSentence(MapCoverage.NO_MAP, 0))
    }

    @Test
    fun aRouteNeedsAVectorArchiveAtBothEnds() {
        assertEquals(MapCoverage.VECTOR, MapCoverage.ofRoute(MapCoverage.VECTOR, MapCoverage.VECTOR))
        assertEquals(MapCoverage.TILES_ONLY, MapCoverage.ofRoute(MapCoverage.VECTOR, MapCoverage.TILES_ONLY))
        assertEquals(MapCoverage.TILES_ONLY, MapCoverage.ofRoute(MapCoverage.NO_MAP, MapCoverage.TILES_ONLY))
        assertEquals(MapCoverage.NO_MAP, MapCoverage.ofRoute(MapCoverage.NO_MAP, MapCoverage.VECTOR))
        assertEquals("Routes need an offline map or a downloaded area here; this view has map tiles only", routeSentence(MapCoverage.TILES_ONLY))
        assertEquals("Routes need an offline map or a downloaded area here", routeSentence(MapCoverage.NO_MAP))
        assertEquals(ROUTE_TILES_ONLY, routeSentence(MapCoverage.TILES_ONLY))
        assertEquals(ROUTE_NO_MAP, routeSentence(MapCoverage.NO_MAP))
        assertEquals(listOf("vector", "tiles-only", "no-map", "looking"), MapCoverage.entries.map { it.code })
    }

    @Test
    fun anEndInAnAreaKeptAsTilesRoutes() {
        // T432 (ADR 0073, layer A): the area's graph or an end disc covers it.
        assertEquals(MapCoverage.VECTOR, MapCoverage.forRoute(MapCoverage.TILES_ONLY, areaCovers = true))
        assertEquals(MapCoverage.TILES_ONLY, MapCoverage.forRoute(MapCoverage.TILES_ONLY, areaCovers = false))
        assertEquals(MapCoverage.NO_MAP, MapCoverage.forRoute(MapCoverage.NO_MAP, areaCovers = false))
        assertEquals(MapCoverage.VECTOR, MapCoverage.ofRoute(MapCoverage.forRoute(MapCoverage.TILES_ONLY, true), MapCoverage.VECTOR))
        assertEquals(
            "This end is in a part of the map too dense to route on this phone now; move the end or try again",
            io.github.jasondorjeshort.dystopo.app.routing.DISC_TOO_DENSE,
        )
        // T578a: a map whose tiles end above z11 has no road network: "map tiles only", unless an area holds the place.
        assertEquals(MapCoverage.TILES_ONLY, MapCoverage.forRoute(MapCoverage.VECTOR, areaCovers = false, roads = false))
        assertEquals(MapCoverage.VECTOR, MapCoverage.forRoute(MapCoverage.VECTOR, areaCovers = true, roads = false))
        assertEquals(MapCoverage.VECTOR, MapCoverage.forRoute(MapCoverage.VECTOR, areaCovers = false))
        // An area of 396 z14 tiles (the rainier-park box) is one graph on a 512 MB heap; a 12,144-tile Alpine box is not.
        val heap = 512L shl 20
        assertEquals(false, io.github.jasondorjeshort.dystopo.app.routing.AreaRouting.likelyTooLarge(396, heap))
        assertEquals(true, io.github.jasondorjeshort.dystopo.app.routing.AreaRouting.likelyTooLarge(12_144, heap))
    }

    @Test
    fun endsOnDiscsThatDoNotJoinSayTheAreaIsTooLargeNotThatNoRoadJoinsThem() {
        // T432 (the verifier's FIX): a disc at either end and the ends not on one disc: the phone's limit, its own line.
        val ar = io.github.jasondorjeshort.dystopo.app.routing.AreaRouting
        assertTrue(ar.discsApart(listOf("disc" to "a", "disc" to "b")), "two discs that did not join")
        assertTrue(ar.discsApart(listOf("disc" to "a", "area" to null)), "a disc and the other end elsewhere")
        assertTrue(ar.discsApart(listOf("pack" to null, "disc" to "a")))
        assertFalse(ar.discsApart(listOf("disc" to "u", "disc" to "u")), "one joined disc: a missing path is the roads'")
        assertFalse(ar.discsApart(listOf("area" to null, "area" to null)))
        assertFalse(ar.discsApart(listOf("pack" to null, "area" to null)))
        assertEquals("discs-apart", ar.DISCS_APART_REASON)
        val line = io.github.jasondorjeshort.dystopo.app.routing.DISCS_APART
        assertTrue(line.startsWith("This area is too large to route across on this phone") && "connects" !in line, line)
    }
}
