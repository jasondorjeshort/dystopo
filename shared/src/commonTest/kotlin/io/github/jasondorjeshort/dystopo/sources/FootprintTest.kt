package io.github.jasondorjeshort.dystopo.sources

import io.github.jasondorjeshort.dystopo.areas.TileSet
import io.github.jasondorjeshort.dystopo.geo.WebMercator
import kotlin.math.floor
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** T446 (ADR 0079 item 8): the footprint text form and the shipped masks. Public places only (`areas.json`). */
class FootprintTest {
    private fun sample(): TileSet = TileSet(10).apply {
        addRow(5, 10, 12); addRow(5, 20, 20)
        addRow(6, 10, 12); addRow(6, 20, 20)
        addRow(7, 11, 11)
        addRow(9, 0, 1023)
    }

    @Test
    fun textRoundTripsAndJoinsEqualRowsIntoBands() {
        val text = Footprint.encode("synthetic", "2026-12-03", "https://example.org/list", sample())
        val body = text.lines().filter { it.isNotEmpty() && !it.startsWith("#") }
        assertEquals(listOf("5 2 10 3 7 1", "7 1 11 1", "9 1 0 1024"), body)
        val f = Footprint.parse(text)
        assertEquals(sample().rows(), f.tiles.rows())
        assertEquals("synthetic", f.source)
        assertEquals("2026-12-03", f.built)
        assertEquals("https://example.org/list", f.catalogue)
        assertEquals(text, f.encode())
        assertEquals(text, Footprint.parse(text.replace("\n", "\r\n")).encode())
    }

    @Test
    fun malformedTextIsRefused() {
        val good = Footprint.encode("s", "2026-12-03", "u", sample())
        assertFailsWith<IllegalArgumentException> { Footprint.parse(good.replace("# format: 1", "# format: 2")) }
        assertFailsWith<IllegalArgumentException> { Footprint.parse(good.replace("# source: s\n", "")) }
        assertFailsWith<IllegalArgumentException> { Footprint.parse(good.replace("7 1 11 1", "7 1 11")) }
        assertFailsWith<IllegalArgumentException> { Footprint.parse(good.replace("7 1 11 1", "4 1 11 1")) } // out of order
        assertFailsWith<IllegalArgumentException> { Footprint.parse(good.replace("5 2 10 3 7 1", "5 2 10 3 0 1")) } // touching spans
        assertFailsWith<IllegalArgumentException> { Footprint.parse(good.replace("9 1 0 1024", "9 1 0 1025")) } // past the world
        assertFailsWith<IllegalArgumentException> { Footprint.parse(good.replace("# tiles: ", "# tiles: 1")) }
    }

    @Test
    fun touchesAtEveryZoom() {
        val f = Footprint("s", "2026-12-03", "u", sample())
        assertTrue(f.touches(10, 11, 7))
        assertFalse(f.touches(10, 12, 7))
        assertTrue(f.touches(14, 11 * 16 + 15, 7 * 16 + 3)) // a child
        assertFalse(f.touches(14, 13 * 16, 5 * 16))
        assertTrue(f.touches(8, 2, 1)) // a parent holding 8..11 x 4..7
        assertFalse(f.touches(8, 4, 1)) // 16..19 x 4..7
        assertTrue(f.touches(0, 0, 0))
    }

    private fun tileHolding(f: Footprint, lon: Double, lat: Double): Boolean =
        f.touches(10, floor(WebMercator.lonToX(lon, 10)).toInt(), floor(WebMercator.latToY(lat, 10)).toInt())

    @Test
    fun shippedMasksHoldTheTilesOnEachSourcesEdge() {
        // A tile known to hold data on each source's edge is inside its mask (a fixed source's mask only excludes).
        val swiss = assertNotNull(Footprints.byId("swissalti3d"))
        assertTrue(swiss.covers(7.6586, 45.9763), "matterhorn's summit, on the Italian border")
        assertTrue(tileHolding(swiss, 7.62, 45.95) && tileHolding(swiss, 7.70, 46.00), "matterhorn's box corners")
        assertTrue(swiss.covers(7.9625, 46.5367), "jungfrau")
        assertFalse(swiss.covers(12.6947, 47.0742), "grossglockner is Austria's")
        val usgs = assertNotNull(Footprints.byId("3dep"))
        for ((lon, lat) in listOf(-121.86 to 46.78, -121.66 to 46.93)) assertTrue(usgs.covers(lon, lat), "rainier's box corner")
        assertTrue(usgs.covers(-114.05, 49.08) && usgs.covers(-113.8, 48.92), "glacier-waterton, on the Canadian border")
        assertTrue(usgs.covers(-155.47, 19.82), "mauna-kea")
        assertFalse(usgs.covers(7.6586, 45.9763), "not the Alps")
        val cop = assertNotNull(Footprints.byId("copernicus"))
        assertTrue(cop.covers(179.95, -16.8) && cop.covers(-179.95, -16.8), "taveuni, both sides of 180")
        assertTrue(cop.covers(15.6, 78.2), "svalbard")
        assertFalse(cop.covers(-140.0, 10.0), "the open Pacific at 10N 140W has no tile")
    }

    @Test
    fun everyShippedMaskIsNamedByTheRegistryAndNamesItself() {
        val named = SourceRegistry.builtIn.sources.flatMap { s -> s.dem?.products.orEmpty().mapNotNull { it.footprint } }.toSet()
        assertEquals(named, Footprints.ids.toSet(), "each product's footprint is shipped, and each shipped mask is named")
        for (id in Footprints.ids) {
            val f = Footprints.byId(id)!!
            assertEquals(id, f.source)
            assertEquals(Footprint.Z, f.z)
            assertTrue(Regex("[0-9]{4}-[0-9]{2}-[0-9]{2}").matches(f.built), f.built)
            assertTrue(f.catalogue.startsWith("https://"), f.catalogue)
            assertTrue(Footprints.bytes(id)!! <= 60_000, "$id within the 60 kB budget")
        }
        assertTrue(Footprints.ids.sumOf { Footprints.bytes(it)!! } <= 400_000, "every mask within 400 kB")
    }
}
