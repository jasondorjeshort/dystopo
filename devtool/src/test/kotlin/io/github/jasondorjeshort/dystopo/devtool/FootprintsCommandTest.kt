package io.github.jasondorjeshort.dystopo.devtool

import com.github.ajalt.clikt.testing.test
import io.github.jasondorjeshort.dystopo.areas.TileSet
import io.github.jasondorjeshort.dystopo.server.Caches
import io.github.jasondorjeshort.dystopo.devtool.footprints.CatalogueHttp
import io.github.jasondorjeshort.dystopo.devtool.footprints.CopernicusTileList
import io.github.jasondorjeshort.dystopo.devtool.footprints.DegreeBox
import io.github.jasondorjeshort.dystopo.devtool.footprints.FootprintRaster
import io.github.jasondorjeshort.dystopo.devtool.footprints.CellTruth
import io.github.jasondorjeshort.dystopo.devtool.footprints.Snapshot
import io.github.jasondorjeshort.dystopo.devtool.footprints.SwissAltiCollection
import io.github.jasondorjeshort.dystopo.devtool.footprints.ThreeDepPrefixes
import io.github.jasondorjeshort.dystopo.geo.WebMercator
import io.github.jasondorjeshort.dystopo.pmtiles.MiniJson
import io.github.jasondorjeshort.dystopo.sources.Footprint
import java.nio.file.Files
import java.time.Instant
import kotlin.math.floor
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** T446: the footprint readers over synthetic catalogue fixtures (no network), the rasteriser and the snapshot. */
class FootprintsCommandTest {
    private fun tileOf(lon: Double, lat: Double, z: Int = 10) =
        floor(WebMercator.lonToX(lon, z)).toInt() to floor(WebMercator.latToY(lat, z)).toInt()

    @Test
    fun boxesHoldEveryPointOfEveryBoxAndRoundOutwardOnly() {
        val rnd = Random(446)
        val boxes = (0 until 40).map {
            val w = rnd.nextInt(-180, 179).toDouble()
            val s = rnd.nextInt(-84, 84).toDouble()
            DegreeBox(w, s, w + 1, s + 1)
        }
        val set = FootprintRaster.boxes(boxes, 10)
        for (b in boxes) repeat(200) {
            val lon = b.west + rnd.nextDouble() * (b.east - b.west)
            val lat = b.south + rnd.nextDouble() * (b.north - b.south)
            val (x, y) = tileOf(lon, lat)
            assertTrue(set.contains(x, y), "a point of $b is outside its tiles")
        }
        // Rounding out reaches at most one tile past each edge: every tile touches some box.
        val o = FootprintRaster.overstatement(set, CellTruth(boxes))
        assertTrue(o.maxKm < 60, "overstatement ${o.maxKm} km is more than a z10 tile's diagonal")
        // An edge on a tile edge (lon 45 is x 640 at z10) takes no tile beyond it.
        val edge = FootprintRaster.boxes(listOf(DegreeBox(44.0, 10.0, 45.0, 11.0)), 10)
        assertTrue(edge.contains(639, tileOf(44.5, 10.5).second))
        assertFalse(edge.contains(640, tileOf(44.5, 10.5).second))
    }

    @Test
    fun copernicusListReadsCellsBySouthWestCorner() {
        val text = "Copernicus_DSM_COG_10_N46_00_E007_00_DEM\r\nCopernicus_DSM_COG_10_S17_00_W180_00_DEM\nnot a tile\n\n"
        val (cells, skipped) = CopernicusTileList.cells(text)
        assertEquals(listOf(DegreeBox(7.0, 46.0, 8.0, 47.0), DegreeBox(-180.0, -17.0, -179.0, -16.0)), cells)
        assertEquals(1, skipped)
        val built = CopernicusTileList.build(listOf(text.toByteArray()), 10)
        val (x, y) = tileOf(7.5, 46.5)
        assertTrue(built.tiles.contains(x, y))
        assertEquals(2, built.counts["cells"])
    }

    private fun page(prefixes: List<String>, token: String?) = buildString {
        append("<?xml version=\"1.0\" encoding=\"UTF-8\"?><ListBucketResult><Name>bucket</Name>")
        append("<Prefix>${ThreeDepPrefixes.PREFIX}</Prefix><IsTruncated>${token != null}</IsTruncated>")
        token?.let { append("<NextContinuationToken>$it</NextContinuationToken>") }
        for (p in prefixes) append("<CommonPrefixes><Prefix>${ThreeDepPrefixes.PREFIX}$p/</Prefix></CommonPrefixes>")
        append("</ListBucketResult>")
    }

    @Test
    fun threeDepPagesByTokenAndReadsCellsByNorthWestCorner() {
        val pages = listOf(page(listOf("n47w122", "n20w156"), "abc+/="), page(listOf("n14e145", "s15w171", "metadata"), null))
        val asked = ArrayList<String>()
        val http = object : CatalogueHttp {
            override fun get(url: String): ByteArray = pages[asked.size].toByteArray().also { asked += url }
        }
        val got = ThreeDepPrefixes.fetch(http)
        assertEquals(2, got.size)
        assertEquals(ThreeDepPrefixes.catalogue, asked[0])
        assertEquals(ThreeDepPrefixes.catalogue + "&continuation-token=abc%2B%2F%3D", asked[1])
        assertEquals(DegreeBox(-122.0, 46.0, -121.0, 47.0), ThreeDepPrefixes.cell("n47w122"))
        assertEquals(DegreeBox(145.0, 13.0, 146.0, 14.0), ThreeDepPrefixes.cell("n14e145"))
        assertEquals(DegreeBox(-171.0, -16.0, -170.0, -15.0), ThreeDepPrefixes.cell("s15w171"))
        assertNull(ThreeDepPrefixes.cell("metadata"))
        val built = ThreeDepPrefixes.build(got.map { it.second }, 10)
        assertEquals(4, built.counts["cells"])
        assertEquals(1, built.counts["skippedPrefixes"])
        val (x, y) = tileOf(-121.5, 46.5)
        assertTrue(built.tiles.contains(x, y))
    }

    @Test
    fun swissMaskIsTheOutlineGrownByATileAndCutByTheExtent() {
        val collection = """{"id":"synthetic","extent":{"spatial":{"bbox":[[6.0,45.8,10.5,47.8]]},"temporal":{"interval":[[null,null]]}}}"""
        assertEquals(DegreeBox(6.0, 45.8, 10.5, 47.8), SwissAltiCollection.extent(collection))
        val built = SwissAltiCollection.build(listOf(collection.toByteArray()), 10)
        val (bx0, by0) = tileOf(6.0, 47.8)
        val (bx1, by1) = tileOf(10.5, 45.8)
        built.tiles.forEachRow { y, x0, x1 -> assertTrue(y in by0..by1 && x0 >= bx0 && x1 <= bx1, "a tile outside the extent") }
        // A point just across the southern border (into Italy, inside the extent) is held by the buffer.
        val (x, y) = tileOf(7.66, 45.95)
        assertTrue(built.tiles.contains(x, y))
        assertTrue(built.tiles.size > built.counts["outlineTiles"] as Int)
    }

    @Test
    fun snapshotRoundTripsAndTheTextIsStable() {
        val root = Files.createTempDirectory("footprints").toFile()
        try {
            val at = Instant.parse("2026-12-03T10:00:00Z")
            Snapshot.write(root, "copernicus", listOf("https://example.org/list" to "Copernicus_DSM_COG_10_N00_00_E006_00_DEM\n".toByteArray()), at)
            val s = Snapshot.read(root, "copernicus")!!
            assertEquals("2026-12-03", s.built)
            assertEquals(listOf("https://example.org/list"), s.urls)
            val built = CopernicusTileList.build(s.parts(), 10)
            val text = Footprint.encode("copernicus", s.built, CopernicusTileList.catalogue, built.tiles)
            val again = Footprint.parse(text)
            assertEquals(built.tiles.rows(), again.tiles.rows())
            assertEquals(text, again.encode())
            assertNull(Snapshot.read(root, "3dep"))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun clipKeepsOnlyTheBoxTiles() {
        val set = TileSet(10).apply { addRow(100, 0, 1023) }
        val box = DegreeBox(0.0, WebMercator.yToLat(100.5, 10), 10.0, WebMercator.yToLat(100.4, 10))
        val clipped = FootprintRaster.clip(set, box)
        assertEquals(listOf(listOf(100, 512, 540)), clipped.rows())
    }

    @Test
    fun checkWithNoSnapshotSaysSoAndIsNotUpToDate() {
        // A fresh clone: no catalogue snapshot in the cache. upToDate stays false, and noSnapshot says why (not a stale mask).
        val cache = Files.createTempDirectory("footprints-cache").toFile()
        val before = Caches.root
        try {
            Caches.root = cache
            val r = FootprintsCommand().test(listOf("--check", "--source", "swissalti3d"))
            val report = MiniJson.parseObject(r.stdout)
            assertEquals(false, report["upToDate"])
            val row = (report["sources"] as List<*>).single() as Map<*, *>
            assertEquals(true, row["noSnapshot"])
            assertEquals(null, row["error"])
            // With a snapshot (a synthetic collection), noSnapshot is false and the check compares.
            val collection = """{"extent":{"spatial":{"bbox":[[6.0,45.8,10.5,47.8]]}}}"""
            Snapshot.write(cache, "swissalti3d", listOf(SwissAltiCollection.catalogue to collection.toByteArray()), Instant.parse("2026-12-03T10:00:00Z"))
            val row2 = (MiniJson.parseObject(FootprintsCommand().test(listOf("--check", "--source", "swissalti3d")).stdout)["sources"] as List<*>).single() as Map<*, *>
            assertEquals(false, row2["noSnapshot"])
        } finally {
            Caches.root = before
            cache.deleteRecursively()
        }
    }
}
