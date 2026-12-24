package io.github.jasondorjeshort.dystopo.app.search

import io.github.jasondorjeshort.dystopo.app.areas.Areas
import io.github.jasondorjeshort.dystopo.app.horizon.OnlinePeaks
import io.github.jasondorjeshort.dystopo.areas.AreaOfInterest
import io.github.jasondorjeshort.dystopo.areas.AreaShape
import io.github.jasondorjeshort.dystopo.pmtiles.TileIds
import io.github.jasondorjeshort.dystopo.search.PlaceKind
import io.github.jasondorjeshort.dystopo.search.SearchEntry
import io.github.jasondorjeshort.dystopo.search.SearchIndex
import io.github.jasondorjeshort.dystopo.search.SearchSource
import io.github.jasondorjeshort.dystopo.search.TileListSource
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * T405 (v0.1.47 broke search: "we can't get an index done without running out of memory"): every downloaded area's place
 * index was refused by the heap guard, so search found nothing. A small full-detail area inside a large medium-detail one
 * (public stand-ins; the sizes are the phone's, in tiles and bytes).
 */
class AreaIndexMemoryTest {
    private val mb = 1L shl 20

    /** The phone's spare heap for a build (512 MB heap: the guard's limit read 323 to 357 MB in the owner's log). */
    private val limit = 330 * mb

    private val present = mapOf(10 to listOf(TileIds.fromZxy(10, 165, 357)), 12 to listOf(TileIds.fromZxy(12, 660, 1430)), 14 to listOf(TileIds.fromZxy(14, 2642, 5722)))

    private fun fingerprint(id: String, versions: Map<String, Map<String, String>>, names: Set<String>?) =
        TileListSource.fingerprintOf("$id:${AreaTiles.versionsKeyOf(versions, names)}", present)

    /** T405; T580: an old index is told by it to be of the area's tiles of now. */
    @Test
    fun anElevationOnlyChangeIsNoChangeOfThePlaces() {
        val id = "a0123456789abcdef"
        // What v0.1.46 recorded for an area its own readers filled, and the index key it wrote (every content name).
        val v46 = mapOf("sources" to mapOf("dem" to "", "osm" to ""))
        val built46 = fingerprint(id, v46, null)
        assertEquals("tiles-v1:$id:sources=dem@,osm@:", built46.substringBefore("10="))
        val updated = mapOf("sources" to mapOf("dem" to "z12d14", "osm" to ""))
        val scanNow = fingerprint(id, updated, AreaTiles.VECTOR_NAMES)
        for (built in listOf(built46, fingerprint(id, v46, AreaTiles.VECTOR_NAMES), fingerprint(id, updated, null))) assertTrue(AreaTiles.sameTiles(built, scanNow), "$built vs $scanNow")
        // The vector tiles' version counts, and the tiles present: one more, or one less.
        assertFalse(AreaTiles.sameTiles(built46, fingerprint(id, mapOf("sources" to mapOf("dem" to "", "osm" to "2026-11")), AreaTiles.VECTOR_NAMES)))
        for (ids in listOf(present.getValue(14) + TileIds.fromZxy(14, 2643, 5722), emptyList())) {
            assertFalse(AreaTiles.sameTiles(built46, TileListSource.fingerprintOf("$id:sources=osm@", present + (14 to ids))), "$ids")
        }
    }

    @Test
    fun theOwnersAreasFitByTheirTilesBytes() {
        // Before T405 each tile weighed 192 KB: the phone's areas of about 2,300 and 3,300 tiles at the scanned zooms were
        // estimated at 667 and 932 MB (the log's figures) and refused against about 330 MB, whatever their tiles held.
        val old = { tiles: Long -> PlaceSearch.estimateBytes(tiles * (192L shl 10)) }
        assertTrue(old(3_300) > limit && old(2_300) > limit)
        // By their bytes (rural vector tiles about 5 KB, urban about 200 KB, T405's measure) they fit with room to spare.
        assertTrue(PlaceSearch.estimateBytes(3_300L * 5_000) < 50 * mb)
        assertTrue(PlaceSearch.estimateBytes(22_000L * 8_000) < limit, "the full-detail area of about 22,000 tiles")
        // Dense tiles still weigh: 2,000 urban tiles are refused rather than run out of memory (T405: 0.8 of the bytes kept).
        assertTrue(PlaceSearch.estimateBytes(2_000L * 207_000) > limit)
    }

    @Test
    fun aLargeAreaIsIndexedAtFewerZoomsRatherThanNot() {
        // A very large medium-detail area: z14 holds most of its tiles.
        val bytes = mapOf(10 to 3_100L * 20_000, 12 to 47_000L * 10_000, 14 to 740_000L * 5_000)
        val at = { zs: List<Int> -> zs.sumOf { bytes.getValue(it) } }
        assertTrue(PlaceSearch.estimateBytes(at(listOf(10, 12, 14))) > limit)
        assertEquals(listOf(listOf(10)), PlaceSearch.fewerZoomsThatFit(listOf(10, 12, 14), at, limit))
        // With a larger heap z10 and z12 come first; nothing fits a tiny one.
        assertEquals(listOf(listOf(10, 12), listOf(10)), PlaceSearch.fewerZoomsThatFit(listOf(14, 10, 12), at, 1_000 * mb))
        assertEquals(emptyList(), PlaceSearch.fewerZoomsThatFit(listOf(10, 12, 14), at, 10 * mb))
        // An area that fits whole is never offered fewer zooms (the full build is asked first); one zoom has nothing to drop.
        assertEquals(emptyList(), PlaceSearch.fewerZoomsThatFit(listOf(14), at, 100_000 * mb))
        assertEquals("Larger places only in West: too big to index them all", areaFewerZoomsLine("West"))
    }

    /** T580: what is asked of the heap before an index is read whole, against what it takes: many places of few or of new words, short names and long. */
    @Test
    fun anIndexTakesNoMoreOfTheHeapThanIsAskedForIt() {
        val rnd = kotlin.random.Random(580)
        fun word(n: Int) = buildString { repeat(n) { append('a' + rnd.nextInt(26)) } }
        val known = List(3_000) { word(4 + rnd.nextInt(6)) }
        fun ratio(name: () -> String, ele: Boolean): Double {
            val idx = SearchIndex.of(List(20_000) { SearchEntry(name(), null, PlaceKind.LAKE, -121.0 + rnd.nextDouble(), 46.0 + rnd.nextDouble(), 40, 12, if (ele) 1200 else null) }, SearchSource("t", "f", listOf(10, 12, 14), 0))
            val bytes = idx.encode().size
            return (idx.heapBytes + 2.0 * bytes) / bytes
        }
        val ratios = listOf(
            "known words" to ratio({ "${known.random(rnd)} ${known.random(rnd)}" }, true), "new words" to ratio({ "${word(7)} ${word(5)}" }, false),
            "short" to ratio({ word(4) }, false), "long" to ratio({ List(5) { word(8) }.joinToString(" ") }, false),
        )
        println("T580-weight $ratios")
        assertTrue(ratios.all { it.second <= PlaceSearch.OLD_WEIGHT }, "$ratios")
    }

    @Test
    fun theSmallAreaInsideTheLargeOneComesFirstAndAPeakNamesRowIsNoArea() {
        fun record(id: String, a: AreaOfInterest) = Areas.Record(id = id, name = id, area = a, createdAt = 0, state = "done")
        // Mont Blanc's massif inside a box over the Alps (public stand-ins), and a kept peak names read at the summit.
        val large = record("large", AreaOfInterest(AreaShape.Box(5.0, 43.5, 16.0, 48.0), 8, 14, demMaxZoom = 13))
        val small = record("small", AreaOfInterest(AreaShape.Box(6.80, 45.80, 6.92, 45.88), 8, 15))
        val peaks = record("peaks", OnlinePeaks.areaFor(45.8326, 6.8652, 30_000.0, 8))
        assertTrue(OnlinePeaks.isPeakRecord(peaks) && !OnlinePeaks.isPeakRecord(small) && !OnlinePeaks.isPeakRecord(large))
        val areas = listOf(large, peaks, small).filter { AreaTiles.keptAsTiles(it) && !OnlinePeaks.isPeakRecord(it) }
        assertEquals(listOf("small", "large"), PlaceSearch.smallestFirst(areas) { it.area.bounds }.map { it.id })
        assertNotEquals(large.id, PlaceSearch.smallestFirst(areas) { it.area.bounds }.first().id)
    }
}
