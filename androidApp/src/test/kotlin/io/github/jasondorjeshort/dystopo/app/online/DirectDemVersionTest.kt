package io.github.jasondorjeshort.dystopo.app.online

import io.github.jasondorjeshort.dystopo.areas.AreaOfInterest
import io.github.jasondorjeshort.dystopo.areas.AreaPins
import io.github.jasondorjeshort.dystopo.areas.AreaPoint
import io.github.jasondorjeshort.dystopo.areas.AreaShape
import io.github.jasondorjeshort.dystopo.areas.TileCover
import io.github.jasondorjeshort.dystopo.geo.WebMercator
import java.io.File
import java.nio.file.Files
import kotlin.math.floor
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * T398: the phone's readers render a view's DEM to z12 and a download's to z14 and name both as a content version, so what an older build kept
 * (z12 data copied past z12, unversioned keys) is migrated by the fetcher's T74/T95 rules (ADR 0033): unpinned tiles and
 * what was made from them go when the version is first learnt, an area's are served at their own version until its
 * Update, and the area reads older than its source. The real [OnlineFetcher] and [TileCache] over a fake `direct://sources`.
 */
class DirectDemVersionTest {
    private companion object {
        const val V = "z12d14"
    }

    private val dir: File = Files.createTempDirectory("direct-dem-version").toFile()
    private val versionFile = File(dir.parentFile, "${dir.name}-versions.json")
    private var now = 1_000_000L

    @AfterTest
    fun cleanup() {
        dir.deleteRecursively()
        versionFile.delete()
    }

    @Test
    fun viewsRenderToZ12DownloadsToZ14AndTheVersionNamesBoth() {
        assertEquals(12, DirectSources.DEFAULT_MAX_ZOOM, "the owner, 2026-11-29: coarse first, sharpen after (T404)")
        assertEquals(14, DirectSources.DEFAULT_DOWNLOAD_MAX_ZOOM, "the owner, 2026-11-29: z14 for downloads")
        assertEquals(V, DirectSources.demVersionFor(DirectSources.DEFAULT_MAX_ZOOM, DirectSources.DEFAULT_DOWNLOAD_MAX_ZOOM))
        assertEquals("z12d15", DirectSources.demVersionFor(12, 15))
    }

    @Test
    fun aViewsCopyIsMarkedWithItsSourceZoomAndStillDecodes() {
        val argb = IntArray(4 * 4) { i -> 0xFF000000.toInt() or (128 shl 16) or (i shl 8) }
        val png = io.github.jasondorjeshort.dystopo.app.options.FastPng.encode(argb, 4, 4)
        assertNull(DirectSources.synthesizedFrom(png), "a tile rendered from the sources carries no mark")
        val marked = DirectSources.markSynthesized(png, 12)
        assertEquals(12, DirectSources.synthesizedFrom(marked))
        val decoder = io.github.jasondorjeshort.dystopo.png.PngDecoder(io.github.jasondorjeshort.dystopo.png.Inflate.zlib)
        assertEquals(decoder.decode(png).argb().toList(), decoder.decode(marked).argb().toList(), "the private chunk is skipped by a PNG reader")
        // A z13 copied from z12 is not a z14 download's; a z15 copied from z14 is; a rendered z14 is.
        assertTrue(DirectSources.coarserThanDownload(13, marked, 14))
        assertTrue(DirectSources.coarserThanDownload(15, marked, 14))
        assertFalse(DirectSources.coarserThanDownload(15, DirectSources.markSynthesized(png, 14), 14))
        assertFalse(DirectSources.coarserThanDownload(14, png, 14))
    }

    @Test
    fun anAreaTheReadersFilledBeforeTheVersionReadsOlderInItsElevation() {
        val key = DirectSources.KEY
        assertEquals(listOf("dem"), DirectSources.unversionedDemOlder(key, mapOf("dem" to "", "osm" to ""), mapOf("dem" to V)))
        assertEquals(emptyList(), DirectSources.unversionedDemOlder(key, mapOf("dem" to V, "osm" to ""), mapOf("dem" to V)), "fetched at this version")
        assertEquals(emptyList(), DirectSources.unversionedDemOlder(key, mapOf("dem" to ""), emptyMap()), "the version not learnt yet")
        assertEquals(emptyList(), DirectSources.unversionedDemOlder(key, mapOf("osm" to ""), mapOf("dem" to V)), "no elevation recorded")
        assertEquals(emptyList(), DirectSources.unversionedDemOlder("http___10.0.2.2_8775", mapOf("dem" to ""), mapOf("dem" to "v.1")), "a server's are T95's")
    }

    /** `direct://sources` as the phone's readers answer it: `version` names [demVersion]; a tile's body is its path and version. */
    private class Readers(var demVersion: String?) {
        var tileCalls = 0
        fun get(url: String): HttpReply {
            val path = url.removePrefix("${DirectSources.SERVER}/")
            if (path == "version") return demVersion?.let { HttpReply(200, "{\"dem\":\"$it\"}".toByteArray()) } ?: HttpReply(404, ByteArray(0))
            tileCalls++
            return HttpReply(200, "$path@${demVersion.orEmpty()}".toByteArray())
        }
    }

    private class Pins(val cover: Map<Int, io.github.jasondorjeshort.dystopo.areas.TileSet>, var versions: Map<String, Map<String, String>>) : VersionPins {
        override fun pins() = AreaPins(listOf(cover), listOf(versions))
    }

    // Paradise to Panorama Point (public), 300 m each side, full detail.
    private val area = AreaOfInterest(AreaShape.Corridor(listOf(AreaPoint(46.7859, -121.7356), AreaPoint(46.8016, -121.7355), AreaPoint(46.8037, -121.7268)), 300.0), 8, 15)
    private val inArea = TileCover.of(area, 14).tiles().first()
    private val elsewhere = floor(WebMercator.lonToX(6.86, 14)).toInt() to floor(WebMercator.latToY(45.83, 14)).toInt() // Mont Blanc

    @Test
    fun anOlderBuildsTilesAreMigratedWhenTheVersionIsFirstLearnt() {
        val cache = TileCache(dir, 1L shl 24) { now }.apply { keep = { false } }
        val key = DirectSources.KEY
        val (x, y) = inArea
        val (ox, oy) = elsewhere
        // What v0.1.46 left: the area's z14 tile (z12 copied deeper), a browsed one elsewhere and a contour tile made from it.
        cache.put("$key/dem/14/$x/$y.png", "old area".toByteArray())
        cache.put("$key/dem/14/$ox/$oy.png", "old browsed".toByteArray())
        cache.put("$key/contours-v2-ft-512/14/$ox/$oy.pbf", byteArrayOf(1))
        val readers = Readers(V)
        val f = OnlineFetcher(DirectSources.SERVER, cache, readers::get, clock = { now }, versionFile = versionFile)
        // The area recorded "" (the readers had no `version` then).
        f.pins = Pins(AreaPins.cover(area), mapOf(key to mapOf("dem" to "", "osm" to "")))

        // The first request learns the version: the area's tile is still served (its own version), the browsed one is fetched again.
        val inside = f.get("dem", "14/$x/$y.png")
        assertIs<Fetch.Hit>(inside)
        assertEquals("old area", String(inside.bytes), "served at the version it was fetched at until the area's Update")
        assertEquals(V, f.version("dem"))
        val out = f.get("dem", "14/$ox/$oy.png")
        assertIs<Fetch.Hit>(out)
        assertEquals("dem/14/$ox/$oy.png@$V", String(out.bytes), "the old copy went; made again")
        assertFalse(cache.contains("$key/dem/14/$ox/$oy.png"))
        assertFalse(cache.contains("$key/contours-v2-ft-512/14/$ox/$oy.pbf"), "made from the old DEM")
        assertTrue(cache.contains("$key/dem@$V/14/$ox/$oy.png"), "keyed with the version, as DirectSources.demKey")
        assertTrue(cache.contains("$key/dem/14/$x/$y.png"), "the area's kept")
        assertTrue(f.derivedPrefix("contours-v2-ft-512").endsWith("@$V"))

        // An Update asks fresh: the area's tile from the readers.
        val fresh = f.get("dem", "14/$x/$y.png", fresh = true)
        assertIs<Fetch.Hit>(fresh)
        assertEquals("dem/14/$x/$y.png@$V", String(fresh.bytes))

        // The version is kept across a restart: a new fetcher starts keyed with it (no second migration, no reload).
        val again = OnlineFetcher(DirectSources.SERVER, cache, readers::get, clock = { now }, versionFile = versionFile)
        assertEquals(V, again.version("dem"))
        assertEquals(0L, again.sourceList.first().versionChanges.get())
    }

    @Test
    fun withoutAVersionTheKeysStayAsBefore() {
        val cache = TileCache(dir, 1L shl 24) { now }.apply { keep = { false } }
        val f = OnlineFetcher(DirectSources.SERVER, cache, Readers(null)::get, clock = { now })
        f.get("dem", "12/660/1440.png")
        assertNull(f.version("dem"))
        assertTrue(cache.contains("${DirectSources.KEY}/dem/12/660/1440.png"))
    }
}
