package io.github.jasondorjeshort.dystopo.app.search

import io.github.jasondorjeshort.dystopo.pmtiles.TileIds
import io.github.jasondorjeshort.dystopo.search.MultiPackSearch
import io.github.jasondorjeshort.dystopo.search.PlaceKind
import io.github.jasondorjeshort.dystopo.search.SearchEntry
import io.github.jasondorjeshort.dystopo.search.SearchIndex
import io.github.jasondorjeshort.dystopo.search.SearchSource
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * T439: search reads the map viewed earlier, the online map's vector tiles the tile cache keeps. [CacheTiles.present] picks the
 * tiles out of the cache's keys (the online map's `osm` route under each source's prefixes, z6 to z14, the areas' own tiles
 * left to their index), and the fingerprint changes with a tile viewed since and with one evicted.
 */
class CacheTilesTest {
    private val pre = listOf("srv/osm", "srv/osm@old")

    @Test
    fun theOnlineMapsVectorTilesAtTheNamesZoomsAreRead() {
        val keys = sequenceOf(
            "srv/osm/12/656/1430.pbf", // read
            "srv/osm@old/12/656/1430.pbf", // the same tile at a pinned version: once
            "srv/osm@old/14/2625/5722.pbf", // read
            "srv/osm/5/5/11.pbf", // coarser than z6
            "srv/osm/15/5250/11444.pbf", // deeper than z14
            "srv/dem/12/656/1430.png", // elevation
            "srv/osmx/12/1/1.pbf", // another route that starts alike
            "srv/osm/12/656/1430.pbf.part", // not a tile
            "other/osm/12/656/1431.pbf", // another source not in use
            "srv/osm/12/9999/1.pbf", // outside the zoom's range
        )
        val p = CacheTiles.present(keys, pre)
        assertEquals(setOf(12, 14), p.keys)
        assertEquals(setOf(TileIds.fromZxy(12, 656, 1430)), p[12])
        assertEquals(setOf(TileIds.fromZxy(14, 2625, 5722)), p[14])
    }

    @Test
    fun anAreasOwnTilesAreLeftToItsIndex() {
        val keys = sequenceOf("srv/osm/12/656/1430.pbf", "srv/osm/12/657/1430.pbf")
        val p = CacheTiles.present(keys, pre) { z, x, _ -> z == 12 && x == 656 }
        assertEquals(setOf(TileIds.fromZxy(12, 657, 1430)), p[12])
    }

    @Test
    fun theFingerprintChangesWithATileViewedSinceAndOneEvicted() {
        val one = CacheTiles.present(sequenceOf("srv/osm/12/656/1430.pbf"), pre)
        val two = CacheTiles.present(sequenceOf("srv/osm/12/656/1430.pbf", "srv/osm/12/657/1430.pbf"), pre)
        val other = CacheTiles.present(sequenceOf("srv/osm/12/657/1430.pbf"), pre)
        val f1 = CacheTiles.fingerprint(pre, one)
        assertEquals(f1, CacheTiles.fingerprint(pre, CacheTiles.present(sequenceOf("srv/osm/12/656/1430.pbf"), pre)))
        assertNotEquals(f1, CacheTiles.fingerprint(pre, two)) // viewed since
        assertNotEquals(CacheTiles.fingerprint(pre, two), CacheTiles.fingerprint(pre, other)) // one evicted
        assertNotEquals(f1, CacheTiles.fingerprint(listOf("srv/osm@new"), one)) // a new version of the source
    }

    @Test
    fun theMiddleLatitudeIsTheDeepestZoomsRows() {
        // z14 rows around 46.8 N (Rainier): the middle of the rows read.
        val p = mapOf(14 to listOf(TileIds.fromZxy(14, 2651, 5775), TileIds.fromZxy(14, 2651, 5777)))
        val lat = CacheTiles.midLat(p)
        assertTrue(lat > 46.7 && lat < 46.9, "midLat $lat")
        assertEquals(0.0, CacheTiles.midLat(emptyMap()))
    }

    @Test
    fun aPlaceAnAreaAndTheCacheBothHoldIsListedOnce() {
        // The cache's index is one more index to MultiPackSearch: a place it shares with an area is listed once.
        fun idx(file: String, lat: Double) = SearchIndex.of(
            listOf(SearchEntry("Tipsoo Lake", null, PlaceKind.LAKE, -121.519, lat, 100, 12, null)), SearchSource(file, "f", listOf(12), 0),
        )
        val hits = MultiPackSearch.search(listOf("Paradise tiles" to idx("a", 46.8697), CacheTiles.NAME to idx("c", 46.8698)), "Tipsoo", 46.87, -121.52)
        assertEquals(1, hits.size)
    }
}
