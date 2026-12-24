package io.github.jasondorjeshort.dystopo.server

import com.sun.net.httpserver.HttpServer
import io.github.jasondorjeshort.dystopo.areas.BlockKey
import io.github.jasondorjeshort.dystopo.areas.BlockLayer
import io.github.jasondorjeshort.dystopo.areas.BlockTiles
import io.github.jasondorjeshort.dystopo.dem.Terrarium
import io.github.jasondorjeshort.dystopo.geo.TileId
import io.github.jasondorjeshort.dystopo.pmtiles.MiniJson
import io.github.jasondorjeshort.dystopo.style.AssetManifest
import io.github.jasondorjeshort.dystopo.sync.Bundle
import io.github.jasondorjeshort.dystopo.sync.Delete
import io.github.jasondorjeshort.dystopo.sync.EntityKind
import io.github.jasondorjeshort.dystopo.sync.Hlc
import io.github.jasondorjeshort.dystopo.sync.Op
import io.github.jasondorjeshort.dystopo.sync.VersionVector
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.InetSocketAddress
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.GZIPOutputStream
import javax.imageio.ImageIO
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** T74: the live server's content versions, asset manifest, strict glyph and units answers, derived cache and caps. */
class LiveCacheTest {
    private val dir: File = Files.createTempDirectory("live-cache-test").toFile()
    private val servers = ArrayList<HttpServer>()
    private val client = HttpClient.newHttpClient()

    @AfterTest
    fun cleanUp() {
        servers.forEach { it.stop(0) }
        dir.deleteRecursively()
    }

    private fun slopePng(base: Float): ByteArray {
        val img = BufferedImage(256, 256, BufferedImage.TYPE_INT_RGB)
        for (j in 0 until 256) for (i in 0 until 256) img.setRGB(i, j, Terrarium.encode(base + i * 2f + j))
        return ByteArrayOutputStream().also { ImageIO.write(img, "png", it) }.toByteArray()
    }

    private fun live(renders: AtomicInteger = AtomicInteger(), caps: LiveTiles.CacheCaps = LiveTiles.CacheCaps(), tileRoot: File = File(dir, "tiles")) = LiveTiles(
        emptyList(), emptyList(), cacheRoot = File(dir, "cache"), outDir = File(dir, "out"), threads = 2,
        generateDem = { renders.incrementAndGet(); LiveTiles.LiveDem(slopePng(1000f), listOf("copernicus")) },
        fetchOfm = { null },
        ofmTileJson = { """{"tiles":["https://tiles.example/planet/20260101_001/{z}/{x}/{y}.pbf"]}""" },
        tileCacheRoot = tileRoot, caps = caps,
    )

    private fun serve(live: LiveTiles, glyphs: File): String {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 16)
        server.createContext("/", live.handler(glyphs) { "http://127.0.0.1:${server.address.port}" })
        server.start()
        servers += server
        return "http://127.0.0.1:${server.address.port}"
    }

    private fun get(url: String): HttpResponse<ByteArray> = client.send(HttpRequest.newBuilder(URI(url)).GET().build(), HttpResponse.BodyHandlers.ofByteArray())

    private fun glyphDir(): File = File(dir, "glyphs").apply {
        File(this, "Noto Sans Regular").mkdirs()
        File(this, "Noto Sans Regular/0-255.pbf").writeBytes(LiveTiles.emptyGlyphRange("Noto Sans Regular", "0-255") + byteArrayOf(0x12, 0))
        File(this, "Noto Sans Regular/256-511.pbf").writeBytes(ByteArray(0)) // an empty file is not a range
    }

    @Test
    fun glyphsAreARangeFileOrA404NeverAnEmpty200() {
        val base = serve(live(), glyphDir())
        val real = get("$base/glyphs/Noto%20Sans%20Regular/0-255.pbf")
        assertEquals(200, real.statusCode())
        assertTrue(real.body().isNotEmpty())
        // A range the server has no file for (or an empty file): a valid PBF with no glyphs, never zero bytes.
        for (range in listOf("256-511", "5120-5375")) {
            val r = get("$base/glyphs/Noto%20Sans%20Regular/$range.pbf")
            assertEquals(200, r.statusCode())
            assertTrue(r.body().isNotEmpty(), range)
        }
        assertEquals(404, get("$base/glyphs/Noto%20Sans%20Regular/99999999999999-1.pbf").statusCode())
        assertEquals(404, get("$base/glyphs/Some%20Other%20Font/0-255.pbf").statusCode())
    }

    @Test
    fun unknownUnitsAreA400() {
        val base = serve(live(), glyphDir())
        assertEquals(400, get("$base/style.json?units=furlongs").statusCode())
        assertEquals(400, get("$base/contours/12/655/1431.pbf?units=parsecs").statusCode())
        assertEquals(400, get("$base/live/units?units=x").statusCode())
        assertEquals(200, get("$base/style.json?units=m").statusCode())
    }

    @Test
    fun versionsAndTheAssetManifest() {
        val lt = live()
        val base = serve(lt, glyphDir())
        val v = MiniJson.parseObject(get("$base/version").body().decodeToString())
        assertTrue((v["dem"] as String).startsWith(LiveTiles.CACHE_VERSION + "."))
        assertEquals("20260101_001.${(v["osm"] as String).substringAfter('.')}", v["osm"])
        val dem = get("$base/dem/12/655/1431.png")
        assertEquals(v["dem"], dem.headers().firstValue(LiveTiles.VERSION_HEADER).orElse(null))
        val m = AssetManifest.parse(get("$base${AssetManifest.ROUTE}").body().decodeToString())
        assertEquals(v["assets"], m.version)
        assertEquals(listOf("glyphs/Noto Sans Regular/0-255.pbf") + io.github.jasondorjeshort.dystopo.style.Sprites.FILES.map { "sprites/$it" }.sorted(), m.files.map { it.path })
        val sprite = m.files.first { it.path == "sprites/sprite.png" }
        assertEquals(LiveTiles.sha256(get("$base${sprite.url}").body()), sprite.sha256)
        // A changed sprite sheet changes the manifest (after its 30 s memo; a new server instance here).
        File(dir, "out/sprite.png").appendBytes(byteArrayOf(0))
        val again = serve(live(), File(dir, "glyphs"))
        assertNotEquals(m.version, AssetManifest.parse(get("$again${AssetManifest.ROUTE}").body().decodeToString()).version)
    }

    @Test
    fun aNewPackChangesTheDemVersion() {
        val lt = live()
        val before = lt.demVersion
        val pack = File(dir, "out/extra-dem.pmtiles")
        pack.parentFile.mkdirs()
        val w = io.github.jasondorjeshort.dystopo.pmtiles.PmtilesWriter(io.github.jasondorjeshort.dystopo.pmtiles.TileType.PNG, staging = io.github.jasondorjeshort.dystopo.pmtiles.MemoryTileStaging())
        w.addTile(10, 163, 357, slopePng(10f))
        pack.outputStream().buffered().use { os ->
            w.finish(io.github.jasondorjeshort.dystopo.pmtiles.ByteSink { os.write(it) }, "{}", -122.0, 46.0, -121.0, 47.0, centerZoom = 10, minZoom = 10, maxZoom = 10, centerLon = -121.5, centerLat = 46.5)
        }
        lt.addPack(pack)
        assertNotEquals(before, lt.demVersion)
    }

    @Test
    fun contoursAndShadeComeFromTheDerivedCacheAndStoresStayUnderTheirCaps() {
        val renders = AtomicInteger()
        val caps = LiveTiles.CacheCaps(liveMb = 1, openfreemapMb = 1, derivedMb = 1)
        val lt = live(renders, caps)
        val first = lt.contours(12, 655, 1431)!!
        val n = renders.get()
        val warm = lt.contours(12, 655, 1431)!!
        assertEquals(LiveTiles.DERIVED_CACHE, warm.source)
        assertTrue(first.bytes.contentEquals(warm.bytes))
        assertEquals(n, renders.get())
        lt.shade(12, 655, 1431, mapOf("hillshade" to "multi"))
        assertEquals(LiveTiles.DERIVED_CACHE, lt.shade(12, 655, 1431, mapOf("hillshade" to "multi"))!!.source)
        // Another interval is another key.
        assertNotEquals(LiveTiles.DERIVED_CACHE, lt.contours(12, 655, 1431, query = mapOf("interval" to "100"))!!.source)
        // Many live tiles: the live store stays under 1 MB.
        for (x in 600 until 640) lt.dem(12, x, 1431)
        val deadline = System.currentTimeMillis() + 10_000
        while (!lt.liveCache.indexed && System.currentTimeMillis() < deadline) Thread.sleep(10)
        val cap = lt.liveCache.bytes / 2 // the fake tiles compress well: a cap below 1 MB to see eviction
        lt.liveCache.resize(cap)
        for (x in 640 until 660) lt.dem(12, x, 1431)
        assertTrue(lt.liveCache.bytes <= cap, "live cache ${lt.liveCache.bytes} over $cap")
        assertTrue(lt.liveCache.evictions.get() > 0)
        val onDisk = File(dir, "tiles/live").walkTopDown().filter { it.isFile }.sumOf { it.length() }
        assertEquals(lt.liveCache.bytes, onDisk)
        val stats = lt.stats()
        @Suppress("UNCHECKED_CAST")
        val c = stats["caches"] as Map<String, Map<String, Any?>>
        assertEquals(cap, c.getValue("live")["maxBytes"])
        assertEquals(1024L * 1024, c.getValue("derived")["maxBytes"])
        assertNotNull(c.getValue("derived")["hits"])
    }

    // ---- T598: the public map's build changes under a running server ----

    /** A stand-in for the public host, and the clock of the servers that ask it. */
    private inner class PublicHost(@Volatile var build: String) {
        @Volatile var now = System.currentTimeMillis()

        /** Requests for the TileJSON; and what is asked before each answer, to break it. */
        val asks = AtomicInteger()
        @Volatile var answer: () -> String = { json(build) }

        /** Runs before a tile is answered. */
        @Volatile var beforeTile: (String) -> Unit = {}

        fun json(b: String) = """{"tiles":["https://tiles.example/planet/$b/{z}/{x}/{y}.pbf"]}"""
        fun content(b: String) = "tile of $b".toByteArray()

        fun server() = LiveTiles(
            emptyList(), emptyList(), cacheRoot = File(dir, "cache"), outDir = File(dir, "out"), threads = 2,
            generateDem = { error("no elevation here") },
            fetchOfm = { url -> beforeTile(url); content(url.substringAfter("/planet/").substringBefore('/')) },
            ofmTileJson = { asks.incrementAndGet(); answer() }, clock = { now },
        )

        fun later(hours: Double) { now += (hours * 3600_000).toLong() }
    }

    private fun until(what: String, f: () -> Boolean) {
        val end = System.nanoTime() + 20_000_000_000
        while (!f()) { assertTrue(System.nanoTime() < end, what); Thread.sleep(5) }
    }

    /** The build of `/version`, of a tile's header and what the tile holds. */
    private fun version(base: String) = (MiniJson.parseObject(get("$base/version").body().decodeToString())["osm"] as String).substringBefore('.')
    private fun tile(base: String, path: String) = get("$base/osm/$path.pbf").let { r -> r.headers().firstValue(LiveTiles.VERSION_HEADER).get().substringBefore('.') to r.body().decodeToString() }
    @Suppress("UNCHECKED_CAST")
    private fun group(lt: LiveTiles, k: BlockKey): Map<String, Any?> {
        repeat(200) { lt.blockHashes.listing(k.layer, k.layer.deepest, listOf(k)).let { if ("retryAfterS" !in it) return (it["groups"] as List<Map<String, Any?>>).single() } }
        error("still pending")
    }
    @Suppress("UNCHECKED_CAST")
    private fun problem(lt: LiveTiles) = ((lt.stats()["openfreemap"] as Map<String, Any?>)["tileJson"] as Map<String, Any?>)["problem"]

    private val b1 = "20260101_080001_pt"
    private val b2 = "20260108_080001_pt"
    private val b3 = "20260115_080001_pt"

    @Test
    fun aRunningServerFollowsANewBuildAndAFailedReadChangesNothing() {
        val host = PublicHost(b1)
        val lt = host.server()
        val base = serve(lt, glyphDir())
        val trunk = BlockKey(BlockLayer.MAP, 8, 40, 89)
        val fresh = { b: String -> b to host.content(b).decodeToString() }
        assertEquals(b1, version(base))
        assertEquals(fresh(b1), tile(base, "8/40/89"))
        val before = group(lt, trunk)
        assertEquals(b1, before["version"])
        // Another build the same day: nobody asks.
        host.build = b2
        host.later(23.0)
        repeat(20) { version(base); tile(base, "8/40/89"); group(lt, trunk) }
        assertEquals(1, host.asks.get())
        // A day old: the ask that finds it so is answered from what is held; those after it get the new build.
        host.later(2.0)
        assertEquals(fresh(b1), tile(base, "8/40/89"))
        until("the new build was never read") { lt.osmVersion()!!.startsWith(b2) }
        assertEquals(b2, version(base))
        val unknown = group(lt, trunk)
        assertEquals(b2 to listOf("8/40/89"), unknown["version"] to unknown["unknown"], "the new build's tile is not here yet")
        assertEquals(fresh(b2), tile(base, "8/40/89"))
        assertEquals(fresh(b2), tile(base, "14/2616/5720"))
        val after = group(lt, trunk)
        assertNotEquals((before["hashes"] as Map<*, *>)["8/40/89"], assertNotNull((after["hashes"] as Map<*, *>)["8/40/89"]))
        assertTrue(File(dir, "cache/openfreemap/$b1/8/40/89.pbf").isFile, "the old build's tiles stay until the cap needs their room")
        repeat(50) { version(base); tile(base, "8/40/89"); group(lt, trunk) }
        repeat(3) { assertEquals(b2, version(serve(host.server(), glyphDir()))) }
        assertEquals(2, host.asks.get(), "one request a day, whatever is asked or started again")

        // Failed, cut and unusable answers: what is held stays, in memory and on disk, and the next request is an hour away.
        val kept = File(dir, "cache/openfreemap/planet.json").readText()
        host.build = b3
        host.later(25.0)
        val answers = listOf<() -> String>({ throw java.io.IOException("connection reset") }, { host.json(b3).dropLast(30) }, { "{}" }, { "" })
        for ((i, bad) in answers.withIndex()) {
            host.answer = bad
            assertEquals(b2, version(base))
            until("no request ${i + 3}") { version(base); host.asks.get() == i + 3 && problem(lt) != null }
            repeat(20) { assertEquals(b2, version(base)); assertEquals(fresh(b2), tile(base, "8/40/89")); assertEquals(b2, group(lt, trunk)["version"]) }
            assertEquals(b2, version(serve(host.server(), glyphDir())), "nor does a restart ask")
            assertEquals(i + 3, host.asks.get())
            assertEquals(kept, File(dir, "cache/openfreemap/planet.json").readText())
            host.later(1.1)
        }
        host.answer = { host.json(host.build) }
        until("the good answer was not taken") { lt.osmVersion(resolve = true)!!.startsWith(b3) }
        assertEquals(fresh(b3), tile(base, "8/40/89"))
        assertNull(problem(lt))
        assertEquals(7, host.asks.get())
    }

    @Test
    fun aTileOnItsWayIsAnsweredAndKeptAsTheBuildItWasAskedOf() {
        val host = PublicHost(b1)
        val lt = host.server()
        version(serve(lt, glyphDir()))
        val asked = CountDownLatch(1)
        val go = CountDownLatch(1)
        host.beforeTile = { url -> if (b1 in url) { asked.countDown(); go.await() } }
        val old = java.util.concurrent.CompletableFuture.supplyAsync { lt.osm(12, 655, 1430)!! }
        asked.await()
        host.build = b2
        host.later(25.0)
        until("the new build was never read") { lt.heldBuild() == b2 }
        val new = java.util.concurrent.CompletableFuture.supplyAsync { lt.osm(12, 655, 1430)!! }.get(20, java.util.concurrent.TimeUnit.SECONDS) // does not wait for the old one
        assertFalse(old.isDone)
        go.countDown()
        for ((b, t) in listOf(b1 to old.join(), b2 to new)) {
            assertEquals(b, t.build)
            assertEquals(host.content(b).decodeToString(), t.bytes.decodeToString())
            assertEquals(host.content(b).decodeToString(), File(dir, "cache/openfreemap/$b/12/655/1430.pbf").readText())
        }
        // Many tiles of one build, for an archive: they stay of it.
        val from = lt.planet()
        host.build = b3
        host.later(25.0)
        until("the third build was never read") { lt.heldBuild() == b3 }
        assertEquals(b2, lt.openFreeMap(12, 656, 1430, from).build)
        assertEquals(b3, lt.osm(12, 656, 1430)!!.build)
    }

    @Test
    fun hashesAskedWhileTheBuildChangesAreEachOfOneBuild() {
        val host = PublicHost(b1)
        val lt = host.server()
        val k = BlockKey(BlockLayer.MAP, 11, 327, 715)
        val from = lt.planet()
        host.build = b2
        host.later(25.0)
        lt.planet()
        until("the new build was never read") { lt.osmVersion()!!.startsWith(b2) }
        BlockTiles.forEach(k) { z, x, y -> lt.openFreeMap(z, x, y, from); lt.osm(z, x, y) }
        val seen = java.util.concurrent.ConcurrentHashMap.newKeySet<Pair<Any?, Any?>>()
        repeat(6) { n ->
            host.build = if (n % 2 == 0) b1 else b2
            host.later(25.0)
            val hashes = BlockHashes(lt, File(dir, "hashes-$n"), waitMs = 60_000) // knows nothing yet; never answers "pending"
            val askers = List(3) {
                kotlin.concurrent.thread {
                    do {
                        val built = lt.osmVersion()!!.startsWith(host.build)
                        @Suppress("UNCHECKED_CAST")
                        for (g in hashes.listing(BlockLayer.MAP, 14, listOf(k))["groups"] as List<Map<String, Any?>>) (g["hashes"] as Map<*, *>).values.forEach { seen += g["version"] to it }
                    } while (!built)
                }
            }
            askers.forEach { it.join() }
        }
        assertEquals(setOf<Any?>(b1, b2), seen.map { it.first }.toSet())
        assertEquals(2, seen.size, "one hash for each build")
    }

    @Test
    fun theHashesListingNeverBeginsToUseThePublicHostAndFollowsItOnce() {
        val host = PublicHost(b1)
        val trunk = BlockKey(BlockLayer.MAP, 8, 40, 89)
        val lt = host.server()
        repeat(3) { assertNull(group(lt, trunk)["version"]); lt.blockHashes.help(); lt.info(); lt.stats(); host.later(30.0) }
        assertEquals(0, host.asks.get(), "a server that never used the public map")
        lt.osmVersion(resolve = true)
        host.build = b2
        host.later(24.0 * 30)
        repeat(20) { lt.info(); lt.stats(); lt.osmVersion() }
        assertEquals(1, host.asks.get(), "an idle server")
        // Started again a month later and asked for hashes only: the kept build at once, then the new one.
        val again = host.server()
        assertEquals(b1, group(again, trunk)["version"])
        until("the new build was never read") { again.osmVersion()?.startsWith(b2) == true }
        assertEquals(b2, group(again, trunk)["version"])
        assertEquals(2, host.asks.get())
    }

    @Test
    fun withNoBuildHeldAFailureIsTriedAgainSoonButNotAtEveryAsk() {
        val host = PublicHost(b1)
        host.answer = { throw java.io.IOException("no route to host") }
        val base = serve(host.server(), glyphDir())
        fun osm() = MiniJson.parseObject(get("$base/version").body().decodeToString())["osm"]
        for (n in 1..3) {
            repeat(10) { assertNull(osm()); assertEquals(500, get("$base/osm/12/655/1430.pbf").statusCode()) }
            assertEquals(n, host.asks.get())
            host.now += (LiveTiles.PLANET_FIRST_WAIT_MS shl (n - 1)) + 1
        }
        host.answer = { host.json(b1) }
        assertTrue((osm() as String).startsWith(b1))
        // A copy cut by a crash is not a build held: it is read again, not believed for a day.
        File(dir, "cache/openfreemap/planet.json").writeText(host.json(b1).take(20))
        assertEquals(b1, version(serve(host.server(), glyphDir())))
        assertEquals(5, host.asks.get())
    }

    /** T599: a server whose work the test runs: [pool] says when. */
    private inner class Worked(pool: Executor) {
        val renders = AtomicInteger()
        val fetches = AtomicInteger()
        var render: () -> LiveTiles.LiveDem = { LiveTiles.LiveDem(slopePng(1000f), listOf("copernicus")) }
        var fetch: () -> ByteArray? = { byteArrayOf(1, 2, 3) }
        val lt = LiveTiles(
            emptyList(), emptyList(), cacheRoot = File(dir, "cache"), outDir = File(dir, "out"),
            generateDem = { renders.incrementAndGet(); render() }, fetchOfm = { fetches.incrementAndGet(); fetch() },
            ofmTileJson = { """{"tiles":["https://tiles.example/planet/20260101_001/{z}/{x}/{y}.pbf"]}""" },
            demPool = pool, ofmPool = pool,
        )
        val demFile = lt.demFile(TileId(12, 655, 1431))

        fun dem() = lt.liveDemAsync(12, 655, 1431)
        fun osm() = lt.openFreeMap(12, 655, 1430)
        fun nothingHeld() = assertEquals(mapOf("dem" to 0, "osm" to 0), lt.stats()["inflight"], "still in the maps")
    }

    /** T599: the pool runs the work on the asker's thread, so it is always done before the asker goes on. */
    private val atOnce = Executor { it.run() }

    @Test
    fun anElevationTileMadeInAnInstantIsMadeAgainOnceEvicted() {
        val w = Worked(atOnce)
        assertFalse(w.dem().join().cached)
        w.nothingHeld()
        assertTrue(w.dem().join().cached, "from the disk")
        w.lt.liveCache.remove(listOf("${LiveTiles.CACHE_VERSION}/12/655/1431.png"))
        assertFalse(w.demFile.exists())
        w.render = { throw java.io.IOException("no data now") }
        assertFails { w.dem().join() }
        w.nothingHeld()
        val other = slopePng(2000f)
        w.render = { LiveTiles.LiveDem(other, listOf("copernicus")) }
        assertTrue(other.contentEquals(w.dem().join().png), "the tile as it is made now")
        assertTrue(other.contentEquals(w.demFile.readBytes()))
        assertEquals(3, w.renders.get())
        w.nothingHeld()
    }

    @Test
    fun aPublicTileThatFailedInAnInstantIsFetchedAtTheNextAsk() {
        val w = Worked(atOnce)
        w.fetch = { throw java.io.IOException("connection reset") }
        assertEquals("connection reset", assertFails { w.osm() }.message)
        w.nothingHeld()
        w.fetch = { byteArrayOf(4, 5) }
        assertEquals(listOf<Byte>(4, 5), w.osm().bytes.toList())
        w.nothingHeld()
        assertTrue(w.osm().cached)
        assertEquals(2, w.fetches.get())
    }

    @Test
    fun manyAsksForOneTileAreOnePieceOfWork() {
        val work = LinkedBlockingQueue<Runnable>()
        val w = Worked { work.put(it) }
        val tiles = List(8) { w.dem() }
        assertEquals(1, work.size)
        assertTrue(tiles.none { it.isDone })
        work.take().run()
        assertTrue(tiles.all { it.isDone && !it.join().cached })
        assertEquals(1, w.renders.get())
        val asks = List(8) { CompletableFuture.supplyAsync({ w.osm().bytes.toList() }, { kotlin.concurrent.thread(isDaemon = true) { it.run() } }) }
        until("the asks were not answered") { work.poll()?.run(); asks.all { it.isDone } } // one that came late finds the tile kept
        assertTrue(asks.all { it.join() == listOf<Byte>(1, 2, 3) })
        assertEquals(1, w.fetches.get())
        w.nothingHeld()
    }

    @Test
    fun aTileThePoolDoesNotTakeIsAskedForAgain() {
        var closed = true
        val w = Worked { if (closed) throw RejectedExecutionException("closed") else it.run() }
        repeat(2) { assertFails { w.dem().join() }; assertFails { w.osm() } }
        w.nothingHeld()
        closed = false
        assertFalse(w.dem().join().cached)
        assertFalse(w.osm().cached)
    }

    @Test
    fun pushesAreCappedBeforeTheyInflate() {
        // 8 MiB of zeros inflates past a 1 MiB cap: refused with 413 without inflating it all.
        val zeros = ByteArrayOutputStream().also { o -> GZIPOutputStream(o).use { g -> val b = ByteArray(1 shl 20); repeat(8) { g.write(b) } } }.toByteArray()
        val r = SyncRoutes.checkPush(zeros, maxInflated = 1L shl 20)
        assertTrue(r is SyncRoutes.PushCheck.Refused && r.status == 413, "$r")
        assertEquals(400, (SyncRoutes.checkPush(byteArrayOf(0x1f, 0x8b.toByte(), 1, 2, 3)) as SyncRoutes.PushCheck.Refused).status)
        val ok = Bundle("dev", VersionVector.EMPTY, VersionVector.EMPTY, emptyList()).encode()
        val gz = ByteArrayOutputStream().also { o -> GZIPOutputStream(o).use { it.write(ok) } }.toByteArray()
        val checked = SyncRoutes.checkPush(gz)
        assertTrue(checked is SyncRoutes.PushCheck.Ok && checked.raw.contentEquals(ok))
        assertTrue(SyncRoutes.checkPush(ok) is SyncRoutes.PushCheck.Ok)
        assertFalse(SyncRoutes.checkPush(ok, maxInflated = 4) is SyncRoutes.PushCheck.Ok)
    }

    @Test
    fun pushesAreCappedAtOneHundredThousandOperations() {
        // T92: the T74 operation cap at its real value. 100,000 operations (the largest page a pull hands out) pass,
        // one more is a 413 that says to push in pages; both well under the 64 MiB inflate cap, so the count decides.
        val device = "5b8e2f0a-6c1d-4f3e-9a7b-2d4c6e8f0a1b"
        fun bundle(n: Int): ByteArray {
            val ops = List(n) { i -> Op(Hlc(1_760_000_000_000L + i / 1000, i % 1000, device), Delete(EntityKind.ROUTE, "r$i")) }
            val raw = Bundle(device, VersionVector.EMPTY, VersionVector.EMPTY, ops).encode()
            return ByteArrayOutputStream().also { o -> GZIPOutputStream(o).use { it.write(raw) } }.toByteArray()
        }
        assertEquals(100_000, SyncRoutes.MAX_PUSH_OPS)
        val atCap = SyncRoutes.checkPush(bundle(SyncRoutes.MAX_PUSH_OPS))
        assertTrue(atCap is SyncRoutes.PushCheck.Ok && atCap.ops == 100_000, "$atCap")
        val over = SyncRoutes.checkPush(bundle(SyncRoutes.MAX_PUSH_OPS + 1))
        assertTrue(over is SyncRoutes.PushCheck.Refused && over.status == 413 && "100001 operations" in over.message && "pages" in over.message, "$over")
    }
}
