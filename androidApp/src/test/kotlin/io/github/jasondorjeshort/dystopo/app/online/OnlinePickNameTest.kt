package io.github.jasondorjeshort.dystopo.app.online

import io.github.jasondorjeshort.dystopo.app.DecodedTiles
import io.github.jasondorjeshort.dystopo.app.ElevationLooks
import io.github.jasondorjeshort.dystopo.app.HeldTiles
import io.github.jasondorjeshort.dystopo.app.PickedElevation
import io.github.jasondorjeshort.dystopo.app.PickedTile
import io.github.jasondorjeshort.dystopo.app.areas.CachedRows
import io.github.jasondorjeshort.dystopo.packs.Holdings
import io.github.jasondorjeshort.dystopo.packs.VectorProfile
import io.github.jasondorjeshort.dystopo.tiles.ArgbImage
import io.github.jasondorjeshort.dystopo.tiles.ContourTileOptions
import io.github.jasondorjeshort.dystopo.tiles.ImageDecoder
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** T568: a tile made with fetched elevation is kept under the name the next ask looks for: the real fetcher, cache and door over a made-up server. */
class OnlinePickNameTest {
    private val dir: File = Files.createTempDirectory("pick-name").toFile()

    @AfterTest
    fun cleanup() {
        dir.deleteRecursively()
    }

    // On Rainier (a public place in areas.json).
    private val x = 2650
    private val y = 5776

    /** [announced]: at `/version`; [headed]: in each tile's header, so the first tile fetched tells it. */
    private fun keptAndFound(announced: String?, headed: String?) {
        val root = File(dir, "$announced-$headed").apply { mkdirs() }
        val cache = TileCache(root, 1 shl 20)
        var fetched = 0
        val http = HttpGet { url ->
            if (url.endsWith("/version")) announced?.let { HttpReply(200, "{\"dem\":\"$it\"}".toByteArray()) } ?: HttpReply(404, ByteArray(0))
            else HttpReply(200, url.toByteArray(), headed?.let { mapOf(OnlineFetcher.VERSION_HEADER.lowercase() to it) }.orEmpty()).also { fetched++ }
        }
        val fetcher = OnlineFetcher("http://10.0.2.2:8775", cache, http)
        fetcher.pins = VersionPins.None
        val reader: HeldReader = LooseTiles(cache, { CachedRows() }) { SchemaMarks.None }
        val holding = Holdings.Holding(
            "cache", Holdings.Kind.CACHE, Holdings.Stored(0, 14), Holdings.Stored(0, 15), VectorProfile.OPENMAPTILES,
            cells = { role, z, x, y -> role == Holdings.Role.DEM && fetcher.hasCached("dem", "$z/$x/$y.png") },
        )
        val held = HeldTiles(
            emptyList(), { emptyList() }, { holding }, { route, path -> fetcher.cachedOnly(route, path) }, sourceSet = true,
            readCopy = { copy, z, x, y, ext -> reader.read(copy, z, x, y, ext) },
            onlineReads = { route, path -> fetcher.servedAt(route, path)?.get("key")?.toString()?.removeSuffix("/$path") },
        )
        val looks = ElevationLooks({ 8 }, { z, x, y -> held.find(Holdings.Role.DEM, z, x, y) }, { h -> reader.size(h.copy, h.z, h.x, h.y, "png") }, { null }, { 0L }, { false }) { _, _, _ -> ContourTileOptions() }
        val look = { looks.of(listOf(PickedElevation.Window(14, x * 256 - 4, y * 256 - 4, 264, halo = 4))) }
        fun ask() = look().let { e -> PickedTile(e, e.lacking.isNotEmpty(), 8, DecodedTiles(ImageDecoder { ArgbImage(256, 256, IntArray(256 * 256)) }), looks::storedName, look, { it.lacking.isNotEmpty() }, { true }) }

        val first = ask()
        assertTrue(first.asks)
        first.surfaceOnline(held, { _, _, _ -> false }) { z, x, y -> (fetcher.get("dem", "$z/$x/$y.png") as? Fetch.Hit)?.bytes }.pyramid.window(14, x * 256 - 4, y * 256 - 4, 264, 264)
        assertEquals(9, fetched, "the tile and its ring")
        val kept = assertNotNull(first.keepAs(), "kept: announced $announced, in the header $headed")
        val second = ask()
        assertEquals(kept, second.name, "found by the next ask")
        assertEquals(false, second.asks)
    }

    @Test
    fun aTileMadeWithFetchedElevationIsFoundByTheNextAsk() {
        keptAndFound(null, null)
        keptAndFound("v.1", "v.1")
        keptAndFound(null, "v.1")
    }
}
