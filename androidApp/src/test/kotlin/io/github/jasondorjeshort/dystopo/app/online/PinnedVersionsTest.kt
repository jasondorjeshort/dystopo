package io.github.jasondorjeshort.dystopo.app.online

import io.github.jasondorjeshort.dystopo.areas.AreaOfInterest
import io.github.jasondorjeshort.dystopo.areas.AreaPins
import io.github.jasondorjeshort.dystopo.areas.AreaPoint
import io.github.jasondorjeshort.dystopo.areas.AreaShape
import io.github.jasondorjeshort.dystopo.areas.TileCover
import io.github.jasondorjeshort.dystopo.geo.WebMercator
import java.io.File
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.floor
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * T95 (the critic's blocking objection to ADR 0027): a pinned area's tiles survive a change of the source's content
 * version and are served at the version they were fetched at, offline and online, until the area is refreshed; then
 * what no pin holds any more goes. The real [OnlineFetcher] and [TileCache] over a fake versioned server.
 */
class PinnedVersionsTest {
    private val dir: File = Files.createTempDirectory("pinned-versions").toFile()
    private val versionFile = File(dir.parentFile, "${dir.name}-versions.json")
    private var now = 1_000_000L

    @AfterTest
    fun cleanup() {
        dir.deleteRecursively()
        versionFile.delete()
    }

    /** A server with `/version`; a tile's body is its URL plus the version it was made at. */
    private class Server(var versions: Map<String, String>) {
        val tileCalls = AtomicInteger()
        fun get(url: String): HttpReply = when {
            url.endsWith("/version") -> HttpReply(200, versions.entries.joinToString(",", "{", "}") { "\"${it.key}\":\"${it.value}\"" }.toByteArray())
            else -> {
                tileCalls.incrementAndGet()
                val v = versions[if ("/osm/" in url) "osm" else "dem"] ?: ""
                HttpReply(200, "$url@$v".toByteArray(), mapOf("x-dystopo-version" to v))
            }
        }
    }

    /** The phone's areas, reduced to one corridor: its cover and the versions it recorded (what [adopt] fills in). */
    private class Pins(val cover: Map<Int, io.github.jasondorjeshort.dystopo.areas.TileSet>) : VersionPins {
        var versions: Map<String, Map<String, String>> = emptyMap()
        var pinned = true
        val adopted = ArrayList<String>()
        override fun pins() = if (pinned) AreaPins(listOf(cover), listOf(versions)) else AreaPins.NONE
        override fun adopt(source: String, name: String, old: String) {
            if (!pinned || versions[source]?.containsKey(name) == true) return
            versions = versions + (source to (versions[source].orEmpty() + (name to old)))
            adopted += "$source/$name@$old"
        }
    }

    // Paradise to Panorama Point (public), 300 m each side.
    private val area = AreaOfInterest(AreaShape.Corridor(listOf(AreaPoint(46.7859, -121.7356), AreaPoint(46.8016, -121.7355), AreaPoint(46.8037, -121.7268)), 300.0), 8, 15)
    private val inArea = TileCover.of(area, 12).tiles().first()
    private val elsewhere = floor(WebMercator.lonToX(6.86, 12)).toInt() to floor(WebMercator.latToY(45.83, 12)).toInt() // Mont Blanc

    private fun file(key: String) = File(dir, key)

    @Test
    fun aPinnedAreaKeepsItsTilesThroughAVersionChangeAndIsServedAtItsVersion() {
        val server = Server(mapOf("dem" to "v.1", "osm" to "o.1"))
        val cache = TileCache(dir, 1L shl 24) { now }.apply { keep = { false } }
        val f = OnlineFetcher("http://10.0.2.2:8775", cache, server::get, clock = { now }, versionFile = versionFile)
        val pins = Pins(AreaPins.cover(area))
        f.pins = pins
        val src = f.serverKey
        val (x, y) = inArea
        val (ox, oy) = elsewhere
        f.get("dem", "12/$x/$y.png", fresh = true)
        f.get("osm", "12/$x/$y.pbf", fresh = true)
        f.get("dem", "12/$ox/$oy.png")
        cache.put("${f.derivedPrefix("contours-v2-ft-512")}/12/$x/$y.pbf", byteArrayOf(1)) // made on the phone from v.1
        pins.versions = f.currentVersions() // the download completed: the area records what it holds
        assertEquals(mapOf(src to mapOf("dem" to "v.1", "osm" to "o.1")), pins.versions)

        // The server builds a pack and picks up a new planet: both versions move on.
        server.versions = mapOf("dem" to "v.2", "osm" to "o.2")
        now += OnlineFetcher.VERSION_CHECK_MS
        f.checkVersions()
        assertEquals("v.2", f.version("dem"))
        assertTrue(file("$src/dem@v.1/12/$x/$y.png").isFile, "the area's DEM tile is kept at its version")
        assertTrue(file("$src/osm@o.1/12/$x/$y.pbf").isFile, "the area's vector tile is kept at its version")
        assertFalse(file("$src/dem@v.1/12/$ox/$oy.png").exists(), "a tile outside every pinned area goes as before")
        assertFalse(file("$src/contours-v2-ft-512@v.1/12/$x/$y.pbf").exists(), "tiles made from the old DEM go (made again from the kept DEM)")
        assertEquals(2L, f.pinnedKept.get())
        assertEquals(emptyList(), pins.adopted, "an area that recorded its versions adopts nothing")

        // Offline after a restart: the area's tiles are found at the version it holds.
        val offline = OnlineFetcher("http://10.0.2.2:8775", cache, { throw ConnectFailed("offline") }, clock = { now }, versionFile = versionFile)
        offline.pins = pins
        assertEquals("v.2", offline.version("dem"), "the new version was saved")
        val dem = assertIs<Fetch.Hit>(offline.get("dem", "12/$x/$y.png"))
        assertTrue(dem.cached && dem.bytes.decodeToString().endsWith("@v.1"))
        assertIs<Fetch.Hit>(offline.get("osm", "12/$x/$y.pbf"))
        assertIs<Fetch.Unavailable>(offline.get("dem", "12/$ox/$oy.png"))
        assertEquals(2L, offline.pinnedHits.get())

        // Online too, the area is served at its own version (no data spent) until it is refreshed...
        val calls = server.tileCalls.get()
        assertTrue(assertIs<Fetch.Hit>(f.get("dem", "12/$x/$y.png")).bytes.decodeToString().endsWith("@v.1"))
        assertEquals(calls, server.tileCalls.get())
        // ...which asks for the current version only (a download again, or the prefetch ahead on the route).
        val fresh = assertIs<Fetch.Hit>(f.get("dem", "12/$x/$y.png", fresh = true))
        assertFalse(fresh.cached)
        assertTrue(fresh.bytes.decodeToString().endsWith("@v.2"))
        assertTrue(assertIs<Fetch.Hit>(f.get("dem", "12/$x/$y.png")).bytes.decodeToString().endsWith("@v.2"), "the current version first once there")
        f.get("osm", "12/$x/$y.pbf", fresh = true)

        // The refresh completed: the area records v.2, and what no pin holds any more goes.
        pins.versions = f.currentVersions()
        assertEquals(2, f.dropUnheld())
        assertFalse(file("$src/dem@v.1/12/$x/$y.png").exists())
        assertFalse(file("$src/osm@o.1/12/$x/$y.pbf").exists())
        assertTrue(file("$src/dem@v.2/12/$x/$y.png").isFile)
        assertTrue(file("$src/osm@o.2/12/$x/$y.pbf").isFile)
    }

    @Test
    fun anAreaFromBeforeT95TakesTheOldVersionAtTheFirstChange() {
        val server = Server(mapOf("dem" to "v.1", "osm" to "o.1"))
        val cache = TileCache(dir, 1L shl 24) { now }.apply { keep = { false } }
        val f = OnlineFetcher("http://h:1", cache, server::get, clock = { now })
        val pins = Pins(AreaPins.cover(area)) // pinned, but no versions recorded
        f.pins = pins
        val (x, y) = inArea
        f.get("dem", "12/$x/$y.png")
        server.versions = mapOf("dem" to "v.2", "osm" to "o.1")
        now += OnlineFetcher.VERSION_CHECK_MS
        f.checkVersions()
        assertEquals(listOf("h_1/dem@v.1"), pins.adopted)
        assertTrue(file("h_1/dem@v.1/12/$x/$y.png").isFile, "kept: the area took the version its tiles were fetched at")
        assertTrue(assertIs<Fetch.Hit>(f.get("dem", "12/$x/$y.png")).bytes.decodeToString().endsWith("@v.1"))
    }

    @Test
    fun unpinnedTilesOfAnOldVersionGoAtTheChangeAndAfterAnUnpin() {
        val server = Server(mapOf("dem" to "v.1"))
        val cache = TileCache(dir, 1L shl 24) { now }.apply { keep = { false } }
        val f = OnlineFetcher("http://h:1", cache, server::get, clock = { now })
        val pins = Pins(AreaPins.cover(area))
        f.pins = pins
        val (x, y) = inArea
        f.get("dem", "12/$x/$y.png")
        pins.versions = f.currentVersions()
        server.versions = mapOf("dem" to "v.2")
        now += OnlineFetcher.VERSION_CHECK_MS
        f.checkVersions()
        assertTrue(file("h_1/dem@v.1/12/$x/$y.png").isFile)
        // Unpinned: nothing reaches the v.1 tile any more (lookups try only what pins hold), so it goes.
        pins.pinned = false
        assertEquals(1, f.dropUnheld())
        assertFalse(file("h_1/dem@v.1/12/$x/$y.png").exists())
        assertEquals(0, f.dropUnheld(), "nothing left to drop")
    }

    @Test
    fun aSourceWithoutVersionsIsLeftAlone() {
        val cache = TileCache(dir, 1L shl 24) { now }.apply { keep = { false } }
        val f = OnlineFetcher("http://h:1", cache, { url -> if (url.endsWith("/version")) HttpReply(404, ByteArray(0)) else HttpReply(200, byteArrayOf(1)) }, clock = { now })
        f.pins = Pins(AreaPins.cover(area))
        val (x, y) = inArea
        f.get("dem", "12/$x/$y.png")
        assertEquals(mapOf("h_1" to mapOf("dem" to "", "osm" to "")), f.currentVersions())
        assertEquals(0, f.dropUnheld())
        assertTrue(file("h_1/dem/12/$x/$y.png").isFile)
    }

    // T443c
    /** T443c: the ledger's records the pins read (the phone's per-cell view, [OnlineFetcher.newestHeld]). */
    private class Ledger {
        val records = HashMap<io.github.jasondorjeshort.dystopo.areas.CellKey, MutableList<io.github.jasondorjeshort.dystopo.areas.CellRecord>>()
        fun whole(key: io.github.jasondorjeshort.dystopo.areas.CellKey, version: String, at: Long) {
            records.getOrPut(key) { ArrayList() }.apply { removeAll { it.version == version }; add(io.github.jasondorjeshort.dystopo.areas.CellRecord(key, version, at)) }
        }
        val view = io.github.jasondorjeshort.dystopo.areas.CellVersionView { key -> OnlineFetcher.newestHeld(key, records[key].orEmpty()) }
    }

    /** Two covers of one area, held at two versions (an area and the corridor over it), read through the ledger's view. */
    private class TwoPins(val cover: Map<Int, io.github.jasondorjeshort.dystopo.areas.TileSet>, val ledger: Ledger) : VersionPins {
        var versions = listOf<Map<String, Map<String, String>>>(emptyMap(), emptyMap())
        override fun pins() = AreaPins(listOf(cover, cover), versions, cells = ledger.view)
        override fun adopt(source: String, name: String, old: String) {}
    }

    @Test
    fun aTileIsServedAtTheNewestVersionItsCellWasMadeWholeAt() {
        val server = Server(mapOf("dem" to "v.1"))
        val cache = TileCache(dir, 1L shl 24) { now }.apply { keep = { false } }
        val f = OnlineFetcher("http://h:1", cache, server::get, clock = { now })
        val ledger = Ledger()
        val pins = TwoPins(AreaPins.cover(area), ledger)
        f.pins = pins
        val src = f.serverKey
        val (x, y) = inArea
        val cell = io.github.jasondorjeshort.dystopo.areas.Cells.keyOf(src, "dem", 12, x, y)
        f.get("dem", "12/$x/$y.png", fresh = true)
        pins.versions = listOf(f.currentVersions(), f.currentVersions())
        ledger.whole(cell, "v.1", 100)
        server.versions = mapOf("dem" to "v.2")
        now += OnlineFetcher.VERSION_CHECK_MS
        f.checkVersions()
        f.get("dem", "12/$x/$y.png", fresh = true) // one cover refreshed it: its cell made whole at v.2 later
        pins.versions = listOf(mapOf(src to mapOf("dem" to "v.1")), f.currentVersions())
        ledger.whole(cell, "v.2", 200)
        server.versions = mapOf("dem" to "v.3") // the source moves on again: both kept by the covers
        now += OnlineFetcher.VERSION_CHECK_MS
        f.checkVersions()
        assertTrue(file("$src/dem@v.1/12/$x/$y.png").isFile)
        assertTrue(file("$src/dem@v.2/12/$x/$y.png").isFile)
        val offline = OnlineFetcher("http://h:1", cache, { throw ConnectFailed("offline") }, clock = { now })
        offline.pins = pins
        // The ledger's newer version first (the covers alone list v.1 first).
        assertTrue(assertIs<Fetch.Hit>(offline.get("dem", "12/$x/$y.png")).bytes.decodeToString().endsWith("@v.2"))
        assertTrue(offline.cachedOnly("dem", "12/$x/$y.png")!!.decodeToString().endsWith("@v.2"))
        assertEquals("v.2", offline.servedAt("dem", "12/$x/$y.png")?.get("version"))
        // The cell made whole at v.1 after v.2 (a pack's area fetched again from an older copy): v.1 is the newest.
        ledger.whole(cell, "v.1", 300)
        assertTrue(assertIs<Fetch.Hit>(offline.get("dem", "12/$x/$y.png")).bytes.decodeToString().endsWith("@v.1"))
    }

    @Test
    fun dropUnheldFreesACellsOlderVersionOnlyOnceTheCellIsWholeAtANewerOne() {
        val server = Server(mapOf("osm" to "o.1"))
        val cache = TileCache(dir, 1L shl 24) { now }.apply { keep = { false } }
        val f = OnlineFetcher("http://h:1", cache, server::get, clock = { now })
        val ledger = Ledger()
        val pins = TwoPins(AreaPins.cover(area), ledger)
        f.pins = pins
        val src = f.serverKey
        val tiles = TileCover.of(area, 14).tiles().map { it.first to it.second }
        val (ax, ay) = tiles.first()
        val (bx, by) = tiles.first { (x, y) -> io.github.jasondorjeshort.dystopo.areas.Cells.keyOf(src, "osm", 14, x, y) != io.github.jasondorjeshort.dystopo.areas.Cells.keyOf(src, "osm", 14, ax, ay) }
        val a = io.github.jasondorjeshort.dystopo.areas.Cells.keyOf(src, "osm", 14, ax, ay)
        val b = io.github.jasondorjeshort.dystopo.areas.Cells.keyOf(src, "osm", 14, bx, by)
        for ((x, y) in listOf(ax to ay, bx to by)) f.get("osm", "14/$x/$y.pbf", fresh = true)
        ledger.whole(a, "o.1", 100)
        ledger.whole(b, "o.1", 100)
        pins.versions = listOf(f.currentVersions(), f.currentVersions())
        server.versions = mapOf("osm" to "o.2")
        now += OnlineFetcher.VERSION_CHECK_MS
        f.checkVersions()
        // An Update cut short at half: cell a refreshed (made whole at o.2), cell b not; the area still records o.1.
        f.get("osm", "14/$ax/$ay.pbf", fresh = true)
        ledger.whole(a, "o.2", 200)
        assertEquals("o.2", f.servedAt("osm", "14/$ax/$ay.pbf")?.get("version"))
        assertEquals("o.1", f.servedAt("osm", "14/$bx/$by.pbf")?.get("version"))
        assertEquals(true, f.servedAt("osm", "14/$ax/$ay.pbf")?.get("current"))
        assertEquals(1, f.dropUnheld(), "cell a's o.1 tile goes, cell b's stays")
        assertFalse(file("$src/osm@o.1/14/$ax/$ay.pbf").exists())
        assertTrue(file("$src/osm@o.1/14/$bx/$by.pbf").isFile)
        assertTrue(assertIs<Fetch.Hit>(f.get("osm", "14/$bx/$by.pbf")).bytes.decodeToString().endsWith("@o.1"), "the unrefreshed cell is served at its version")
        // A tie (the ledger's first build dates both versions by the area): both kept.
        f.get("osm", "14/$bx/$by.pbf", fresh = true)
        ledger.whole(b, "o.2", 100)
        assertEquals(0, f.dropUnheld())
        assertTrue(file("$src/osm@o.1/14/$bx/$by.pbf").isFile)
        // The Update completes: b made whole at o.2 later, the area records o.2; b's o.1 tile goes.
        ledger.whole(b, "o.2", 300)
        pins.versions = listOf(f.currentVersions(), f.currentVersions())
        assertEquals(1, f.dropUnheld())
        assertFalse(file("$src/osm@o.1/14/$bx/$by.pbf").exists())
    }

    @Test
    fun theNewestHeldKeepsTheNewestAndItsTiesAndNothingRemovedOrNeverWhole() {
        val k = io.github.jasondorjeshort.dystopo.areas.CellKey("s", "osm", 14, 1, 2)
        fun r(v: String, at: Long, removed: Boolean = false) = io.github.jasondorjeshort.dystopo.areas.CellRecord(k, v, at, removed = removed)
        assertEquals(null, OnlineFetcher.newestHeld(k, emptyList()))
        assertEquals(null, OnlineFetcher.newestHeld(k, listOf(r("a", 0))), "never made whole (a held-back cell)")
        assertEquals(listOf("b"), OnlineFetcher.newestHeld(k, listOf(r("a", 1), r("b", 2)))?.versions)
        assertEquals(listOf("a", "b"), OnlineFetcher.newestHeld(k, listOf(r("b", 2), r("a", 2)))?.versions)
        assertEquals(listOf("a"), OnlineFetcher.newestHeld(k, listOf(r("a", 1), r("b", 2, removed = true)))?.versions)
        assertEquals(Triple(14, 3, 4), OnlineFetcher.tileOfPath("14/3/4.pbf"))
        assertEquals(null, OnlineFetcher.tileOfPath("glyphs/0-255.pbf"))
    }
    // end T443c
}
