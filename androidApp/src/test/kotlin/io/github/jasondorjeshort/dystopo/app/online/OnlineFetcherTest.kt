package io.github.jasondorjeshort.dystopo.app.online

import io.github.jasondorjeshort.dystopo.areas.MapSchema
import io.github.jasondorjeshort.dystopo.pmtiles.MiniJson
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.GZIPOutputStream
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class OnlineFetcherTest {
    private val dir: File = Files.createTempDirectory("fetcher").toFile()
    private var now = 1_000_000L
    private val calls = AtomicInteger()

    @AfterTest
    fun cleanup() {
        dir.deleteRecursively()
    }

    /** A fake server without `/version` (an older server): [handler] answers each tile URL (or throws). */
    private fun fetcher(handler: (String) -> HttpReply) =
        OnlineFetcher("http://10.0.2.2:8765", TileCache(dir, 1 shl 20) { now }, { url ->
            if (url.endsWith("/version")) HttpReply(404, ByteArray(0)) else { calls.incrementAndGet(); handler(url) }
        }, clock = { now })

    @Test
    fun fetchesOnceThenServesFromTheCache() {
        val f = fetcher { url -> HttpReply(200, url.toByteArray()) }
        val first = assertIs<Fetch.Hit>(f.get("dem", "12/1/2.png"))
        assertEquals(false, first.cached)
        assertContentEquals("http://10.0.2.2:8765/dem/12/1/2.png".toByteArray(), first.bytes)
        val second = assertIs<Fetch.Hit>(f.get("dem", "12/1/2.png"))
        assertEquals(true, second.cached)
        assertEquals(1, calls.get())
        assertEquals("online", f.state)
        assertTrue(File(dir, "10.0.2.2_8765/dem/12/1/2.png").isFile, "cached under the server's key")
    }

    @Test
    fun notFoundIsRememberedForAWhile() {
        val f = fetcher { HttpReply(404, ByteArray(0)) }
        assertIs<Fetch.Missing>(f.get("dem", "6/0/0.png"))
        assertIs<Fetch.Missing>(f.get("dem", "6/0/0.png"))
        assertEquals(1, calls.get(), "second lookup answered by the negative cache")
        now += 11 * 60_000L
        assertIs<Fetch.Missing>(f.get("dem", "6/0/0.png"))
        assertEquals(2, calls.get(), "asked again after the TTL")
    }

    /** T573a: what the source itself refuses is told from an outage, whatever stands in between answers for it. */
    @Test
    fun aRefusalIsToldFromAnOutage() {
        fun reached(answer: () -> HttpReply) = assertIs<Fetch.Unavailable>(fetcher { answer() }.get("dem", "9/1/1.png")).reached
        for (status in listOf(400, 401, 403, 500)) assertTrue(reached { HttpReply(status, ByteArray(0)) }, "$status")
        for (status in listOf(408, 429, 502, 503, 504)) assertFalse(reached { HttpReply(status, ByteArray(0)) }, "$status")
        assertFalse(reached { throw IOException("timeout") })
    }

    @Test
    fun aViewChangeRetriesOldNegativeEntriesOnly() {
        var status = 404
        val f = fetcher { HttpReply(status, byteArrayOf(1)) }
        assertIs<Fetch.Missing>(f.get("dem", "9/1/1.png"))
        status = 200
        // Moments later (same view, a small pan): still remembered, no new request.
        now += 5_000L
        assertEquals(0, f.retryNegative())
        assertIs<Fetch.Missing>(f.get("dem", "9/1/1.png"))
        assertEquals(1, calls.get())
        // Later, the view changes: the 404 is forgotten and the tile is asked for again.
        now += 15_000L
        assertEquals(1, f.retryNegative())
        assertIs<Fetch.Hit>(f.get("dem", "9/1/1.png"))
        assertEquals(2, calls.get())
    }

    @Test
    fun unreachableServerBacksOffAndRecovers() {
        var up = false
        val f = fetcher { if (up) HttpReply(200, byteArrayOf(7)) else throw ConnectFailed("connection refused") }
        assertIs<Fetch.Unavailable>(f.get("dem", "8/1/1.png"))
        assertEquals("offline", f.state)
        // Other tiles fail fast without touching the network during the backoff.
        repeat(20) { assertIs<Fetch.Unavailable>(f.get("dem", "8/1/${it + 2}.png")) }
        assertEquals(1, calls.get())
        assertEquals(20L, f.backoffSkips.get())
        now += 6_000 // past the first 5 s backoff
        up = true
        assertIs<Fetch.Hit>(f.get("dem", "8/1/2.png"))
        assertEquals("online", f.state)
        assertEquals(1, f.generation, "one offline-to-online transition")
    }

    /** T628: one connect among many that takes too long is that tile's loss: what waits for the same server goes out. */
    @Test
    fun oneSlowConnectFailsNoOtherTile() {
        val f = fetcher { url -> if (url.endsWith("/3.png")) { now += 3_000; throw ConnectFailed("connect timed out") } else HttpReply(200, byteArrayOf(7)) }
        val got = (1..36).map { f.get("dem", "15/1/$it.png") }
        assertEquals(listOf(3), got.indices.filter { got[it] !is Fetch.Hit }.map { it + 1 })
        assertEquals(36, calls.get())
        assertEquals(0L, f.backoffSkips.get())
        assertEquals(0L, assertIs<Fetch.Unavailable>(got[2]).awayMs, "no connection, and no mark")
        assertEquals("online", f.state)
    }

    /** T628: a block's request that broke off may be made again at once, one that timed out or was refused may not; a view's is remembered as ever. */
    @Test
    fun aBlocksRequestThatBrokeOffIsNotRemembered() {
        for ((why, times) in listOf(java.io.IOException("unexpected end of stream") to 2, java.net.SocketTimeoutException("Read timed out") to 1, null to 1)) {
            val f = fetcher { if (why != null) throw why else HttpReply(500, ByteArray(0)) }
            val from = calls.get()
            repeat(2) { assertIs<Fetch.Unavailable>(f.getForBlock("10.0.2.2_8765", "dem", "9/1/1.png")) }
            assertEquals(times, calls.get() - from, "$why")
            val then = calls.get()
            repeat(2) { f.get("dem", "9/1/2.png") }
            assertEquals(1, calls.get() - then, "a view, $why")
        }
    }

    /** T628: a second connect in a row that fails marks the server as down; an answer between them does not let them add up. */
    @Test
    fun twoFailedConnectsInARowMarkTheServer() {
        var up = true
        val f = fetcher { if (up) HttpReply(200, byteArrayOf(7)) else throw ConnectFailed("connection refused") }
        var n = 0
        fun ask(works: Boolean): Fetch { up = works; return f.get("dem", "9/1/${++n}.png") }
        ask(true)
        repeat(3) { ask(false); assertIs<Fetch.Hit>(ask(true)) }
        assertEquals(0L, assertIs<Fetch.Unavailable>(ask(false)).awayMs)
        val second = assertIs<Fetch.Unavailable>(ask(false))
        assertEquals(listOf<Any?>(5_000L, true), listOf(second.awayMs, second.asked))
        now += 2_000
        val asked = calls.get()
        val skipped = assertIs<Fetch.Unavailable>(ask(true))
        assertEquals(listOf<Any?>(3_000L, false, asked), listOf(skipped.awayMs, skipped.asked, calls.get()), "nobody was asked, and how long the mark lasts")
        assertEquals("offline", f.state)
    }

    /** T628: without a network a view waits for as many connects as before the rule: one, where nothing answered lately. */
    @Test
    fun anOfflinePhoneWaitsNoLonger() {
        for (answered in listOf(false, true)) {
            var up = answered
            val f = fetcher { if (up) HttpReply(200, byteArrayOf(7)) else { now += 3_000; throw ConnectFailed("connect timed out") } }
            f.get("dem", "9/1/${if (answered) 1 else 2}.png")
            up = false
            if (answered) now += OnlineFetcher.FRESH_MS + 1 else now += 6_000
            val (at, asked) = now to calls.get()
            repeat(36) { assertFalse(f.get("dem", "9/2/$it.png") is Fetch.Hit) }
            assertEquals(listOf<Any>(3_000L, 1), listOf<Any>(now - at, calls.get() - asked), "answered once: $answered")
        }
    }

    /**
     * T628: what failed behind a drawn tile for want of the server comes after its mark, without the map's asking; a tile asked for in vain
     * three times more is given up.
     */
    @Test
    fun aFetchBehindIsAskedForAgainAfterTheMark() {
        for (forGood in listOf(false, true)) {
            val from = now
            val f = fetcher { if (forGood || now - from < 2_000) throw ConnectFailed("connection refused") else HttpReply(200, byteArrayOf(7)) }
            val again = BehindAgain<Pair<String, Int>>()
            val landed = ArrayList<String>()
            val givenUp = ArrayList<String>()
            val tries = HashMap<String, Int>()
            fun start(path: String, n: Int) {
                tries.merge(path, 1, Int::plus)
                val got = f.get("dem", path)
                if (got is Fetch.Hit) landed += path
                else if (again.add(now, assertIs<Fetch.Unavailable>(got).awayMs!!, n, path to n + 1) == null) givenUp += path
            }
            val paths = (1..24).map { "15/${if (forGood) 2 else 1}/$it.png" }
            paths.forEach { start(it, 0) }
            assertEquals(24, again.size, "all wait, and none holds a thread")
            assertEquals(emptyList(), again.due(now + 5_000), "not while the mark lasts")
            while (again.size > 0 && now - from < 300_000) { now += 250; again.due(now).forEach { (path, n) -> start(path, n) } }
            assertEquals(if (forGood) emptyList<String>() to paths else paths to emptyList(), landed.sortedBy(paths::indexOf) to givenUp.sortedBy(paths::indexOf))
            assertEquals(setOf(if (forGood) 1 + BehindAgain.MOST else 2), tries.values.toSet())
            assertTrue(now - from <= if (forGood) 40_000 else 6_000, "${now - from} ms")
        }
    }

    /**
     * T391 (the closing sweep of wave 49, `features-sky` peaks-tiles): the probe's failures count among the errors and apart
     * from them, so a reader can tell the probe loop's tries from its own work's.
     */
    @Test
    fun theProbesFailuresAreCountedApart() {
        val f = fetcher { throw ConnectFailed("connection refused") }
        assertEquals(null, f.probe())
        assertEquals(1L, f.errors.get())
        assertEquals(1L, f.probeFailures.get())
        assertIs<Fetch.Unavailable>(f.get("dem", "8/1/1.png")) // in the backoff the probe started: no try, no error
        now += 6_000
        assertIs<Fetch.Unavailable>(f.get("dem", "8/1/2.png")) // a tile's own try
        assertEquals(2L, f.errors.get())
        assertEquals(1L, f.probeFailures.get(), "a tile's failure is not the probe's")
        assertEquals(1L, f.json()["probeFailures"])
    }

    @Test
    fun cachedTilesStillServeWhileOffline() {
        var up = true
        val f = fetcher { if (up) HttpReply(200, byteArrayOf(1)) else throw ConnectFailed("network unreachable") }
        assertIs<Fetch.Hit>(f.get("osm", "10/5/5.pbf"))
        up = false
        assertIs<Fetch.Unavailable>(f.get("osm", "10/5/6.pbf"))
        val hit = assertIs<Fetch.Hit>(f.get("osm", "10/5/5.pbf"))
        assertTrue(hit.cached)
    }

    @Test
    fun aReadFailureOnlyBlocksThatTile() {
        val f = fetcher { url -> if (url.endsWith("bad.png")) throw IOException("read timed out") else HttpReply(200, byteArrayOf(2)) }
        assertIs<Fetch.Unavailable>(f.get("dem", "9/bad.png"))
        assertIs<Fetch.Unavailable>(f.get("dem", "9/bad.png"))
        assertEquals(1, calls.get(), "the failed tile waits out its short TTL")
        assertIs<Fetch.Hit>(f.get("dem", "9/good.png"))
        assertEquals("online", f.state)
        now += 31_000
        assertIs<Fetch.Unavailable>(f.get("dem", "9/bad.png"))
        assertEquals(3, calls.get())
    }

    @Test
    fun concurrentRequestsForOneTileShareAFetch() {
        val release = CountDownLatch(1)
        val f = fetcher {
            release.await(5, TimeUnit.SECONDS)
            HttpReply(200, byteArrayOf(9))
        }
        val pool = Executors.newFixedThreadPool(4)
        val results = (1..4).map { pool.submit<Fetch> { f.get("dem", "10/1/1.png") } }
        Thread.sleep(200)
        release.countDown()
        results.forEach { assertIs<Fetch.Hit>(it.get(5, TimeUnit.SECONDS)) }
        pool.shutdown()
        assertEquals(1, calls.get())
    }

    @Test
    fun gzippedVectorTilesAreInflated() {
        val raw = "vector tile".toByteArray()
        val gz = ByteArrayOutputStream().also { o -> GZIPOutputStream(o).use { it.write(raw) } }.toByteArray()
        val f = fetcher { HttpReply(200, gz) }
        val hit = assertIs<Fetch.Hit>(f.get("osm", "3/1/1.pbf", OnlineFetcher::gunzipIfNeeded))
        assertContentEquals(raw, hit.bytes)
        assertContentEquals(raw, OnlineFetcher.gunzipIfNeeded(raw), "plain bytes pass through")
    }

    @Test
    fun serverKeysArePathSafe() {
        assertEquals("10.0.2.2_8765", OnlineFetcher.keyFor("http://10.0.2.2:8765/"))
        assertEquals("tiles.example.org_dystopo", OnlineFetcher.keyFor("https://tiles.example.org/dystopo"))
    }

    // ---- T74 ----

    /** A server with `/version`: [versions] is what it answers now; tiles are their URL plus the DEM version. */
    private class VersionedServer(var versions: Map<String, String>) {
        val versionCalls = AtomicInteger()
        val tileCalls = AtomicInteger()
        var header = true
        fun get(url: String): HttpReply = when {
            url.endsWith("/version") -> {
                versionCalls.incrementAndGet()
                HttpReply(200, versions.entries.joinToString(",", "{", "}") { "\"${it.key}\":\"${it.value}\"" }.toByteArray())
            }
            else -> {
                tileCalls.incrementAndGet()
                val v = versions[if ("/osm/" in url) "osm" else "dem"] ?: ""
                HttpReply(200, "$url@$v".toByteArray(), if (header) mapOf("x-dystopo-version" to v) else emptyMap())
            }
        }
    }

    @Test
    fun aChangedServerDemIsSeenAtTheNextCheckWithoutClearingTheCache() {
        val server = VersionedServer(mapOf("dem" to "best-v2.aaaa1111", "osm" to "b1.0"))
        val cache = TileCache(dir, 1 shl 20) { now }
        val f = OnlineFetcher("http://10.0.2.2:9120", cache, server::get, clock = { now }, versionFile = File(dir.parentFile, "${dir.name}-versions.json"))
        val changes = AtomicInteger()
        f.onVersionChange = { changes.incrementAndGet() }
        val a = assertIs<Fetch.Hit>(f.get("dem", "12/1/2.png"))
        assertTrue(a.bytes.decodeToString().endsWith("@best-v2.aaaa1111"))
        assertTrue(File(dir, "10.0.2.2_9120/dem@best-v2.aaaa1111/12/1/2.png").isFile, "keyed on the content version")
        f.get("osm", "12/1/2.pbf")
        // A contour tile made on the phone from this DEM.
        cache.put("${f.derivedPrefix("contours-v2-ft-512")}/12/1/2.pbf", byteArrayOf(1))
        assertTrue(assertIs<Fetch.Hit>(f.get("dem", "12/1/2.png")).cached)
        // The server's DEM changes; within the check interval the cached tile is still served...
        server.versions = mapOf("dem" to "best-v2.bbbb2222", "osm" to "b1.0")
        now += 5_000
        assertTrue(assertIs<Fetch.Hit>(f.get("dem", "12/1/2.png")).cached)
        // ...and at the first tile request after it, the new version is seen and the tile fetched again.
        now += OnlineFetcher.VERSION_CHECK_MS
        val b = assertIs<Fetch.Hit>(f.get("dem", "12/1/2.png"))
        assertEquals(false, b.cached)
        assertTrue(b.bytes.decodeToString().endsWith("@best-v2.bbbb2222"))
        assertEquals(2, changes.get(), "once when first learnt, once for the change")
        assertFalse(File(dir, "10.0.2.2_9120/dem@best-v2.aaaa1111/12/1/2.png").exists(), "old DEM tiles dropped")
        assertFalse(File(dir, "10.0.2.2_9120/contours-v2-ft-512@best-v2.aaaa1111/12/1/2.pbf").exists(), "contours made from the old DEM dropped")
        assertTrue(File(dir, "10.0.2.2_9120/osm@b1.0/12/1/2.pbf").isFile, "other routes untouched")
        // A new fetcher (a restart, offline) finds the versions and the cached tile.
        val offline = OnlineFetcher("http://10.0.2.2:9120", cache, { throw ConnectFailed("offline") }, clock = { now }, versionFile = File(dir.parentFile, "${dir.name}-versions.json"))
        assertTrue(assertIs<Fetch.Hit>(offline.get("dem", "12/1/2.png")).cached)
        File(dir.parentFile, "${dir.name}-versions.json").delete()
    }

    @Test
    fun aTileHeaderWithANewVersionSwitchesAtOnce() {
        val server = VersionedServer(mapOf("dem" to "v.1"))
        val f = OnlineFetcher("http://h:1", TileCache(dir, 1 shl 20) { now }, server::get, clock = { now })
        f.get("dem", "9/1/1.png")
        server.versions = mapOf("dem" to "v.2")
        f.get("dem", "9/1/2.png") // a tile not cached yet: its header names v.2
        assertEquals("v.2", f.version("dem"))
        assertEquals(false, assertIs<Fetch.Hit>(f.get("dem", "9/1/1.png")).cached)
    }

    @Test
    fun anUnversionedSourceKeepsTheOldKeysAndIsNotAskedAgainSoon() {
        val f = fetcher { HttpReply(200, byteArrayOf(1)) }
        f.get("dem", "8/1/1.png")
        now += OnlineFetcher.VERSION_CHECK_MS * 2
        f.get("dem", "8/1/2.png")
        assertEquals(1L, f.versionChecks.get())
        assertTrue(File(dir, "10.0.2.2_8765/dem/8/1/1.png").isFile)
    }

    @Test
    fun anEmptyGlyphRangeIsAMissNotCached() {
        val f = fetcher { HttpReply(200, ByteArray(0)) }
        assertIs<Fetch.Missing>(f.get("glyphs", "Noto%20Sans%20Regular/5120-5375.pbf"))
        assertEquals(1L, f.emptyAsMissing.get())
        assertFalse(File(dir, "10.0.2.2_8765/glyphs/Noto%20Sans%20Regular/5120-5375.pbf").exists())
        // An empty vector tile is open ocean: content, cached.
        assertIs<Fetch.Hit>(f.get("osm", "14/1/1.pbf"))
    }

    @Test
    fun aTileComesFromTheFirstSourceThatHasIt() {
        val f = OnlineFetcher(listOf("http://a:1", "http://b:2"), TileCache(dir, 1 shl 20) { now }, { url ->
            when {
                url.endsWith("/version") -> HttpReply(404, ByteArray(0))
                url.startsWith("http://a:1/") && url.contains("/9/") -> HttpReply(404, ByteArray(0))
                url.startsWith("http://a:1/") -> HttpReply(200, "a".toByteArray())
                else -> HttpReply(200, "b".toByteArray())
            }
        }, clock = { now })
        assertEquals("a", assertIs<Fetch.Hit>(f.get("dem", "10/1/1.png")).bytes.decodeToString())
        assertEquals("b", assertIs<Fetch.Hit>(f.get("dem", "9/1/1.png")).bytes.decodeToString())
        assertTrue(File(dir, "b_2/dem/9/1/1.png").isFile)
        assertEquals("b", assertIs<Fetch.Hit>(f.get("dem", "9/1/1.png")).bytes.decodeToString())
        assertEquals("http://a:1", f.server)
        assertEquals(2, (f.json()["sources"] as List<*>).size)
    }

    // ---- T564 ----

    @Test
    fun aTileForABlockIsGivenBackAndNotStored() { // T572a
        var version = "v1"
        val cache = TileCache(dir, 1 shl 20) { now }
        val f = OnlineFetcher("http://10.0.2.2:8765", cache, { url ->
            when {
                url.endsWith("/version") -> HttpReply(200, "{\"osm\":\"$version\"}".toByteArray())
                url.endsWith("/9.pbf") -> HttpReply(404, ByteArray(0))
                else -> { calls.incrementAndGet(); HttpReply(200, byteArrayOf(7), mapOf("x-dystopo-version" to version, "x-dystopo-schema" to MapSchema.OUTDOORS.key)) }
            }
        }, clock = { now })
        val marks = Marks()
        f.schemas = marks
        val hit = assertIs<Fetch.Hit>(f.getForBlock("10.0.2.2_8765", "osm", "14/3/4.pbf"))
        assertContentEquals(byteArrayOf(7), hit.bytes)
        assertEquals(listOf<Any?>(false, "10.0.2.2_8765/osm@v1", MapSchema.OUTDOORS), listOf(hit.cached, hit.copy, hit.schema))
        assertEquals(0, cache.size)
        assertTrue(marks.seen.isEmpty())
        // The version moved on: the answer says so.
        version = "v2"
        assertEquals("10.0.2.2_8765/osm@v2", assertIs<Fetch.Hit>(f.getForBlock("10.0.2.2_8765", "osm", "14/3/5.pbf")).copy)
        assertIs<Fetch.Missing>(f.getForBlock("10.0.2.2_8765", "osm", "14/3/9.pbf"))
        assertIs<Fetch.Unavailable>(f.getForBlock("another", "osm", "14/3/4.pbf"))
        // One a view has stored is not asked again.
        assertIs<Fetch.Hit>(f.get("osm", "14/3/6.pbf"))
        assertEquals(1, cache.size)
        val before = calls.get()
        val there = assertIs<Fetch.Hit>(f.getForBlock("10.0.2.2_8765", "osm", "14/3/6.pbf"))
        assertEquals(listOf<Any?>(true, "10.0.2.2_8765/osm@v2", MapSchema.OUTDOORS), listOf(there.cached, there.copy, there.schema))
        assertEquals(before, calls.get())
    }

    private class Marks : SchemaMarks {
        val seen = LinkedHashMap<String, MapSchema>()
        override fun mark(tileKey: String, schema: MapSchema) { seen[tileKey] = schema }
        override fun schemaOf(tileKey: String) = seen[tileKey]
    }

    @Test
    fun aMapTilesSchemaIsKeptBesideItAndNeverInItsKey() {
        val said = mapOf("14/1/1" to "outdoors", "14/1/2" to "mixed", "14/1/3" to "public", "14/1/4" to "a word of a newer server")
        val f = fetcher { url ->
            val path = url.substringAfter("/osm/").substringAfter("/dem/").substringBeforeLast('.')
            HttpReply(200, byteArrayOf(1), said[path]?.let { mapOf("x-dystopo-schema" to it) } ?: emptyMap())
        }
        val marks = Marks()
        f.schemas = marks
        for (y in 1..5) f.get("osm", "14/1/$y.pbf") // 5: an older server says nothing
        f.get("dem", "14/1/1.png")
        val k = "10.0.2.2_8765/osm/14/1"
        assertEquals(
            mapOf("$k/1.pbf" to MapSchema.OUTDOORS, "$k/2.pbf" to MapSchema.MIXED, "$k/3.pbf" to MapSchema.PUBLIC, "$k/4.pbf" to MapSchema.UNKNOWN, "$k/5.pbf" to MapSchema.UNKNOWN),
            marks.seen.toMap(),
        )
        assertTrue(File(dir, "$k/1.pbf").isFile, "the key is the one of the release before")
        assertEquals("outdoors", f.servedAt("osm", "14/1/1.pbf")!!["schema"])
        marks.seen.clear()
        f.get("osm", "14/1/1.pbf")
        assertTrue(marks.seen.isEmpty(), "a tile from the cache is not marked again")
    }

    @Test
    fun twoAddressesOfOneServerGiveOneIdAndAnOlderServerIsItsAddress() {
        val id = "0123456789abcdef0123456789abcdef"
        val file = File(dir.parentFile, "${dir.name}-ids.json")
        val cache = TileCache(dir, 1 shl 20) { now }
        fun at(url: String, server: VersionedServer) = OnlineFetcher(url, cache, server::get, clock = { now }, versionFile = file)
        try {
            // the file as the release before wrote it
            file.writeText("""{"old.example":{"dem":"v.0"}}""")
            val server = VersionedServer(mapOf("dem" to "v.1", "server" to id))
            val home = at("http://10.0.2.2:9120", server)
            assertNull(home.serverId("10.0.2.2_9120"), "not asked yet")
            home.get("dem", "9/1/1.png")
            assertEquals(id, home.serverId("10.0.2.2_9120"))
            assertNull(home.version("server"), "an identity is no content version")
            val away = at("https://maps.example.org", server)
            away.get("dem", "9/1/1.png")
            assertEquals(listOf(id, id), listOf("10.0.2.2_9120", "maps.example.org").map { away.serverId(it) })
            assertTrue(File(dir, "maps.example.org/dem@v.1/9/1/1.png").isFile, "keys stay by address")
            // kept over a restart, offline; the other addresses' versions as they were
            val later = OnlineFetcher("http://10.0.2.2:9120", cache, { throw ConnectFailed("offline") }, clock = { now }, versionFile = file)
            assertEquals(id, later.serverId("maps.example.org"))
            val all = MiniJson.parseObject(file.readText())
            assertEquals(mapOf("dem" to "v.0"), all["old.example"])
            assertEquals(mapOf("dem" to "v.1"), all["10.0.2.2_9120"])
            // an older server at that address, then another one: each check says who is there now
            server.versions = mapOf("dem" to "v.1")
            home.checkVersions()
            assertNull(home.serverId("10.0.2.2_9120"))
            server.versions = mapOf("dem" to "v.1", "server" to "not an identity!")
            home.checkVersions()
            assertNull(home.serverId("10.0.2.2_9120"))
            assertEquals(id, at("http://10.0.2.2:9120", server).serverId("maps.example.org"), "the other address keeps its own")
        } finally {
            file.delete()
        }
    }

    @Test
    fun aSaveOfTheVersionsThatFailsKeepsTheOldFileAndGoesOn() {
        val file = File(dir.parentFile, "${dir.name}-save.json")
        val tmp = File(file.path + io.github.jasondorjeshort.dystopo.app.storage.ReplaceFile.TMP_SUFFIX)
        try {
            val server = VersionedServer(mapOf("dem" to "v.1", "server" to "0123456789abcdef0123456789abcdef"))
            val f = OnlineFetcher("http://10.0.2.2:9120", TileCache(dir, 1 shl 20) { now }, server::get, clock = { now }, versionFile = file)
            f.checkVersions()
            val before = file.readText()
            assertTrue("0123456789abcdef0123456789abcdef" in before && "v.1" in before, before)
            f.renameVersions = { _, _ -> throw java.io.IOException("refused") }
            server.versions = mapOf("dem" to "v.2", "server" to "fedcba9876543210fedcba9876543210")
            f.checkVersions()
            assertEquals(before, file.readText(), "the old file whole")
            assertEquals("v.2", f.version("dem"), "the caller goes on")
            assertEquals("fedcba9876543210fedcba9876543210", f.serverId("10.0.2.2_9120"))
            f.renameVersions = io.github.jasondorjeshort.dystopo.app.storage.ReplaceFile::atomicRename
            server.versions = mapOf("dem" to "v.3", "server" to "fedcba9876543210fedcba9876543210")
            f.checkVersions()
            assertTrue("v.3" in file.readText() && "fedcba9876543210" in file.readText(), "the next change saves all of it")
        } finally {
            file.delete()
            tmp.delete()
        }
    }

    /** T583a: a server on this machine that writes [answer] to every request and, when [hangs], leaves the connection open. */
    private fun <T> served(answer: String, hangs: Boolean = false, use: (String) -> T): T {
        val server = java.net.ServerSocket(0, 8, java.net.InetAddress.getLoopbackAddress())
        val open = java.util.Collections.synchronizedList(ArrayList<java.net.Socket>())
        Thread {
            while (true) {
                val s = runCatching { server.accept() }.getOrNull() ?: break
                open += s
                runCatching {
                    val from = s.getInputStream().bufferedReader()
                    while (from.readLine().orEmpty().isNotEmpty()) { /* the request's head */ }
                    s.getOutputStream().run { write(answer.toByteArray()); flush() }
                    if (!hangs) s.close()
                }
            }
        }.apply { isDaemon = true }.start()
        try { return use("http://127.0.0.1:${server.localPort}/route/piece") } finally { server.close(); open.forEach { runCatching { it.close() } } }
    }

    private fun PieceCall.answer(): HttpReply = reply.get(20, TimeUnit.SECONDS)
    private fun PieceCall.failure(): Throwable? = kotlin.test.assertFailsWith<java.util.concurrent.ExecutionException> { answer() }.cause

    @Test
    fun anAskForAPieceKeepsWhatARefusalSays() {
        val get = UrlConnectionPieceGet()
        val body = "{\"state\": \"none\"}"
        served("HTTP/1.0 404 Not Found\r\nContent-Length: ${body.length}\r\n\r\n$body") { url ->
            val r = get.ask(url, 5_000).answer()
            assertEquals(Triple(404, body, emptyMap<String, String>()), Triple(r.status, r.body.decodeToString(), r.headers))
            assertEquals(0, UrlConnectionGet().get(url).body.size, "a tile's request keeps no error's body, as before")
        }
        served("HTTP/1.0 202 Accepted\r\nRetry-After: 2\r\nContent-Length: 2\r\n\r\n{}") { url ->
            val r = get.ask(url, 5_000).answer()
            assertEquals(Triple(202, "{}", mapOf("retry-after" to "2")), Triple(r.status, r.body.decodeToString(), r.headers))
        }
        served("HTTP/1.0 302 Found\r\nLocation: http://127.0.0.1:1/x\r\nContent-Length: 0\r\n\r\n") { url -> assertEquals(302, get.ask(url, 5_000).answer().status, "not followed") }
    }

    @Test
    fun anAskForAPieceEndsWhereTheAnswerDoesNotCome() {
        val get = UrlConnectionPieceGet()
        served("HTTP/1.0 200 OK\r\nContent-Length: 50\r\n\r\nhalf") { url -> assertIs<IOException>(get.ask(url, 5_000).failure()) }
        served("HTTP/1.0 200 OK\r\nContent-Length: ${UrlConnectionPieceGet.MOST_BYTES + 1}\r\n\r\nx") { url -> assertEquals(0, get.ask(url, 5_000).answer().body.size, "longer than any piece: not read") }
        served("", hangs = true) { url ->
            val c = get.ask(url, 300)
            assertIs<IOException>(c.failure())
            assertFalse(c.heard())
        }
        served("HTTP/1.0 200 OK\r\nContent-Length: 50\r\n\r\nhalf", hangs = true) { url ->
            val c = get.ask(url, 300)
            assertIs<IOException>(c.failure())
            assertTrue(c.heard())
        }
        served("", hangs = true) { url ->
            val c = get.ask(url, 10_000)
            Thread.sleep(200)
            val t0 = System.nanoTime()
            c.close()
            assertTrue((System.nanoTime() - t0) / 1_000_000 < 2_000, "the caller does not wait for the end")
        }
        assertIs<ConnectFailed>(served("") { it }.let { gone -> get.ask(gone, 5_000).failure() }, "nobody listens there any more")
        assertIs<IOException>(get.ask("http://8.8.8.8/route/piece", 5_000).failure(), "plain http leaves the home network never")
    }

    /** T583a: the server goes after it took the connection: Java connects once more by itself, and is refused only while it waits for the answer. */
    @Test
    fun aServerThatGoesBeforeItsAnswerIsOneThatIsNotThere() {
        val server = goesAfterItLetIn()
        assertIs<ConnectFailed>(UrlConnectionPieceGet().ask("http://127.0.0.1:${server.localPort}/route/piece", 5_000).failure())
    }

    /** T628: and so for a tile, whose server is marked down by that: a phone's open connections end first when a server goes. */
    @Test
    fun aTilesServerThatGoesBeforeItsAnswerIsOneThatIsNotThere() {
        val server = goesAfterItLetIn()
        assertFailsWith<ConnectFailed> { UrlConnectionGet().get("http://127.0.0.1:${server.localPort}/dem/8/1/1.png") }
    }

    /** T628: the words as the phone gives them; a timeout of the answer itself is the tile's trouble, not the server's end. */
    @Test
    fun aConnectThatFailedWhileTheAnswerWasWaitedForIsKnownByItsWords() {
        assertTrue(UrlConnectionGet.foundNobody(java.net.ConnectException("Failed to connect to /10.0.2.2:59943")))
        assertTrue(UrlConnectionGet.foundNobody(java.net.SocketTimeoutException("failed to connect to /10.0.2.2 (port 59943) from /10.0.2.15 (port 53900) after 3000ms")))
        for (m in listOf("timeout", "Read timed out", null)) assertFalse(UrlConnectionGet.foundNobody(java.net.SocketTimeoutException(m)), "$m")
        assertFalse(UrlConnectionGet.foundNobody(java.io.IOException("unexpected end of stream")))
    }

    /** A server that takes one connection, closes its port, reads the request and hangs up. */
    private fun goesAfterItLetIn(): java.net.ServerSocket {
        val server = java.net.ServerSocket(0, 8, java.net.InetAddress.getLoopbackAddress())
        Thread {
            runCatching {
                val s = server.accept()
                server.close()
                s.getInputStream().read(ByteArray(8_192))
                s.close()
            }
        }.apply { isDaemon = true }.start()
        return server
    }
}
