package io.github.jasondorjeshort.dystopo.server

import com.sun.net.httpserver.HttpServer
import io.github.jasondorjeshort.dystopo.areas.BlockKey
import io.github.jasondorjeshort.dystopo.areas.BlockLayer
import io.github.jasondorjeshort.dystopo.areas.BlockTiles
import io.github.jasondorjeshort.dystopo.areas.TileHash
import io.github.jasondorjeshort.dystopo.dem.Terrarium
import io.github.jasondorjeshort.dystopo.geo.TileId
import io.github.jasondorjeshort.dystopo.geo.WebMercator
import io.github.jasondorjeshort.dystopo.mvt.Feature
import io.github.jasondorjeshort.dystopo.mvt.Geometry
import io.github.jasondorjeshort.dystopo.mvt.Layer
import io.github.jasondorjeshort.dystopo.mvt.TilePoint
import io.github.jasondorjeshort.dystopo.mvt.Value
import io.github.jasondorjeshort.dystopo.mvt.VectorTile
import io.github.jasondorjeshort.dystopo.pmtiles.ByteSink
import io.github.jasondorjeshort.dystopo.pmtiles.MiniJson
import io.github.jasondorjeshort.dystopo.pmtiles.PmtilesWriter
import io.github.jasondorjeshort.dystopo.pmtiles.TileType
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.InetSocketAddress
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.time.Instant
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import javax.imageio.ImageIO
import kotlin.concurrent.thread
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** T581: the server's listing of content hashes: what it says, that it fetches and renders nothing, and whose answer it is. */
class BlockHashesTest {
    private val dir: File = Files.createTempDirectory("block-hashes-test").toFile()
    private val renders = AtomicInteger()
    private val fetches = AtomicInteger()
    private val tileJsons = AtomicInteger()
    private var server: HttpServer? = null

    @AfterTest
    fun cleanUp() {
        server?.stop(0)
        dir.deleteRecursively()
    }

    /** What the stand-in for the public host answers; null: it has no such tile. */
    private var host: (String) -> ByteArray? = { url -> tile(url.hashCode()) }
    private var height: (TileId) -> Float = { 1000f }

    private fun live(dem: List<File> = emptyList(), osm: List<File> = emptyList()) = LiveTiles(
        dem, osm, cacheRoot = File(dir, "cache"), outDir = File(dir, "out"), threads = 2,
        generateDem = { renders.incrementAndGet(); LiveTiles.LiveDem(png(height(it)), listOf("copernicus")) },
        fetchOfm = { fetches.incrementAndGet(); host(it) },
        ofmTileJson = { tileJsons.incrementAndGet(); """{"tiles":["https://tiles.example/planet/${BUILD}/{z}/{x}/{y}.pbf"]}""" },
    )

    private fun line(n: Int, id: Long = 1) = Feature(id, mapOf("class" to Value.StringValue("path")), Geometry.Lines(listOf(listOf(TilePoint(0, 0), TilePoint(n and 0xFFF, 7)))))
    private fun tile(n: Int, id: Long = 1): ByteArray = VectorTile(listOf(Layer("transportation", features = listOf(line(n, id), line(n + 1, id + 1))))).encode()
    private fun png(base: Float): ByteArray {
        val img = BufferedImage(8, 8, BufferedImage.TYPE_INT_RGB)
        for (j in 0 until 8) for (i in 0 until 8) img.setRGB(i, j, Terrarium.encode(base + i * 2f + j))
        return ByteArrayOutputStream().also { ImageIO.write(img, "png", it) }.toByteArray()
    }

    /** A pack of whole [blocks] with their box as bounds; [content] gives a tile's bytes, null leaves it out. */
    private fun pack(name: String, blocks: List<BlockKey>, metadata: String = "{}", inset: Double = 0.0, content: (TileId) -> ByteArray?): File {
        val w = PmtilesWriter(if (blocks[0].layer == BlockLayer.MAP) TileType.MVT else TileType.PNG)
        for (k in blocks) BlockTiles.forEach(k) { z, x, y -> content(TileId(z, x, y))?.let { w.addTile(z, x, y, it) } }
        val file = File(dir, "out/$name.pmtiles").also { it.parentFile.mkdirs() }
        val part = File(dir, "$name.part")
        val z = blocks[0].z
        part.outputStream().buffered().use { os ->
            w.finish(
                ByteSink { os.write(it) }, metadata,
                WebMercator.xToLon(blocks.minOf { it.x }.toDouble(), z) + inset, WebMercator.yToLat(blocks.maxOf { it.y } + 1.0, z) + inset,
                WebMercator.xToLon(blocks.maxOf { it.x } + 1.0, z) - inset, WebMercator.yToLat(blocks.minOf { it.y }.toDouble(), z) - inset,
                minZoom = z, maxZoom = blocks[0].deepest,
            )
        }
        for (i in 0 until 200) { // on Windows a reader holds it for a moment
            try { Files.move(part.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING); return file } catch (_: java.io.IOException) { Thread.sleep(5) }
        }
        error("could not replace $file")
    }

    private class Answer(val version: String?, val dataMs: Long?, val hash: String?, val state: String)

    @Suppress("UNCHECKED_CAST")
    private fun read(listing: Map<String, Any?>): Map<String, Answer> = (listing["groups"] as List<Map<String, Any?>>).flatMap { g ->
        fun of(hash: String?, state: String) = Answer(g["version"] as String?, g["dataMs"] as Long?, hash, state)
        (g["hashes"] as Map<String, String>).map { (k, h) -> k to of(h, "known") } +
            (g["unknown"] as List<String>).map { it to of(null, "unknown") } + (g["pending"] as List<String>).map { it to of(null, "pending") }
    }.toMap()

    /** Asks until nothing is pending. */
    private fun LiveTiles.settled(blocks: List<BlockKey>, depth: Int = blocks[0].layer.deepest): Map<String, Any?> {
        repeat(200) { blockHashes.listing(blocks[0].layer, depth, blocks).let { if ("retryAfterS" !in it) return it } }
        error("still pending")
    }

    private fun LiveTiles.one(k: BlockKey, depth: Int = k.layer.deepest): Answer = read(settled(listOf(k), depth)).values.single()

    private val a = BlockKey(BlockLayer.MAP, 11, 327, 715)
    private val far = BlockKey(BlockLayer.MAP, 11, 1062, 729)
    private val high = BlockKey(BlockLayer.ELEVATION, 13, 1310, 2862)

    @Test
    fun anEmptyCacheIsAskedWithoutFetchingOrRendering() {
        val lt = live()
        val map = (0 until 400).map { BlockKey(BlockLayer.MAP, 11, 300 + it % 20, 700 + it / 20) } + BlockKey(BlockLayer.MAP, 8, 40, 89)
        val heights = (0 until 400).map { BlockKey(BlockLayer.ELEVATION, 13, 1300 + it % 20, 2800 + it / 20) } + BlockKey(BlockLayer.ELEVATION, 5, 5, 11)
        assertTrue(read(lt.settled(map)).values.all { it.state == "unknown" && it.version == null }, "the build is not known, and is not asked for")
        assertTrue(read(lt.settled(heights)).values.all { it.state == "unknown" })
        assertEquals(LiveTiles.CACHE_VERSION, read(lt.settled(heights))["13/1300/2800"]!!.version)
        for (k in listOf(a, high)) {
            val one = lt.blockHashes.block(k, k.deepest)
            assertEquals(BlockTiles.whole(k, k.deepest).count, (one["unknown"] as List<*>).size)
            assertNull(one["hash"])
        }
        lt.blockHashes.help()
        assertEquals(listOf(0, 0, 0), listOf(fetches.get(), renders.get(), tileJsons.get()), "fetches, renders, TileJSON requests")
        // Once the server knows its build (a phone asked /version), unknown ground has a version and a date.
        lt.osmVersion(resolve = true)
        val said = lt.one(a)
        assertEquals(BUILD to Instant.parse("2026-01-01T08:00:01Z").toEpochMilli(), said.version to said.dataMs)
        assertEquals("unknown", said.state)
        assertEquals(0, fetches.get())
    }

    @Test
    fun theHashesAreThoseOfTheTilesTheRoutesServe() {
        val ice = Feature(9, mapOf("class" to Value.StringValue("ice")), Geometry.Lines(listOf(listOf(TilePoint(1, 1), TilePoint(2, 2)))))
        host = { url -> if ("/14/" in url) null else VectorTile(listOf(Layer("landcover", features = listOf(line(url.hashCode()), ice)))).encode() }
        // The pack lacks one tile inside its box: the route gives the public one there.
        val hole = TileId(13, a.x * 4 + 1, a.y * 4)
        val lt = live(
            osm = listOf(pack("a", listOf(a)) { t -> if (t == hole) null else tile(t.hashCode()) }),
            dem = listOf(pack("h", listOf(high)) { t -> if (t.z == 15) null else png(t.x.toFloat()) }),
        )
        val blocks = listOf(a, far, BlockKey(BlockLayer.MAP, 9, 81, 178), high, BlockKey(BlockLayer.ELEVATION, 10, 163, 357))
        for (k in blocks) {
            val served = ArrayList<ByteArray?>()
            BlockTiles.forEach(k) { z, x, y -> served += if (k.layer == BlockLayer.MAP) lt.osm(z, x, y)!!.bytes else lt.dem(z, x, y)!!.bytes }
            val outside = fetches.get() + renders.get()
            val listed = lt.one(k)
            val tiles = lt.blockHashes.block(k, k.deepest)
            @Suppress("UNCHECKED_CAST") val hashes = tiles["tiles"] as Map<String, String>
            var i = 0
            BlockTiles.forEach(k) { z, x, y ->
                val bytes = served[i++]!!
                if (bytes.isEmpty()) assertTrue("$z/$x/$y" in tiles["none"] as List<*>)
                else assertEquals(TileHash.of(k.layer, bytes).joinToString("") { "%02x".format(it) }, hashes["$z/$x/$y"], "$k $z/$x/$y")
            }
            assertEquals("known", listed.state, "$k")
            assertEquals(listed.hash, tiles["hash"])
            assertEquals(emptyList<String>(), tiles["unknown"])
            assertEquals(outside, fetches.get() + renders.get())
        }
        assertEquals(64, (lt.blockHashes.block(far, 14)["none"] as List<*>).size, "the host has no z14 there")
        assertNotEquals(lt.one(high, 13).hash, lt.one(high, 14).hash)
        assertNotEquals(lt.one(high, 14).version, lt.one(high, 15).version, "its z15 is rendered, its z14 the pack's")
        // A rendered tile dropped by the cache and made again with other content is another block.
        val before = lt.one(high).hash
        val t = TileId(15, high.x * 4, high.y * 4)
        height = { 2000f }
        lt.liveCache.remove(listOf("${LiveTiles.CACHE_VERSION}/${t.z}/${t.x}/${t.y}.png"))
        lt.liveDemAsync(t.z, t.x, t.y).join()
        assertNotEquals(before, lt.one(high).hash)
    }

    @Test
    fun aMergedEdgeIsUnknownAndItsWholeTilesAreNot() {
        val lt = live(osm = listOf(pack("inset", listOf(a), inset = 0.001) { tile(it.hashCode()) }))
        BlockTiles.forEach(a) { z, x, y -> lt.osm(z, x, y) } // all of it held, merged where the box cuts
        val said = lt.one(a)
        assertEquals("unknown", said.state)
        assertTrue(said.version!!.startsWith("$BUILD."))
        val one = lt.blockHashes.block(a, 14)
        assertEquals(36, (one["tiles"] as Map<*, *>).keys.count { "$it".startsWith("14/") }, "the inner 6 by 6 of 8 by 8")
        assertNull(one["hash"])
        assertEquals(85, (one["tiles"] as Map<*, *>).size + (one["unknown"] as List<*>).size)
    }

    @Test
    fun twoPacksOfOneExtractAreOneContentAndAPackElsewhereChangesNothing() {
        val meta = """{"planetiler:osm:osmosisreplicationtime":"2026-10-24T20:20:51Z"}"""
        val first = pack("first", listOf(a), meta) { tile(it.hashCode()) }
        val lt = live(osm = listOf(first))
        val said = lt.one(a)
        assertEquals(Instant.parse("2026-10-24T20:20:51Z").toEpochMilli(), said.dataMs)
        val whole = lt.settled(listOf(a))
        val hashed = lt.blockHashes.json()["tilesHashed"]

        lt.addPack(pack("elsewhere", listOf(far), """{"dystopo:source_build":"20261220_080001_pt"}""") { tile(3) })
        assertEquals(whole, lt.settled(listOf(a)), "the whole answer")
        assertEquals(hashed, lt.blockHashes.json()["tilesHashed"], "and nothing worked out again")
        assertEquals(Instant.parse("2026-12-20T08:00:01Z").toEpochMilli(), lt.one(far).dataMs)
        assertEquals(lt.one(far).dataMs, lt.dataMs(BlockLayer.MAP), "the layer's date is the latest")
        assertNull(lt.dataMs(BlockLayer.ELEVATION))

        // Another build of the same extract: other ids, another file.
        val other = live(osm = listOf(pack("second", listOf(a), meta) { tile(it.hashCode(), id = 500) })).one(a)
        assertEquals(said.hash, other.hash)
        assertNotEquals(said.version, other.version)
        assertEquals(0, fetches.get())
    }

    @Test
    fun aReplacedOrDeletedPackIsNeverHalfRead() {
        fun write(n: Int) = pack("swap", listOf(a)) { tile(n) }
        fun hash(n: Int) = TileHash.block(List(85) { TileHash.map(tile(n)) }).joinToString("") { "%02x".format(it) }
        val lt = live(osm = listOf(write(1)))
        assertEquals(hash(1), lt.one(a).hash)
        val stop = AtomicBoolean()
        val seen = java.util.concurrent.ConcurrentHashMap<String, String>()
        val wrong = java.util.concurrent.ConcurrentLinkedQueue<String>()
        val askers = List(3) {
            thread {
                while (!stop.get()) {
                    val x = read(lt.blockHashes.listing(BlockLayer.MAP, 14, listOf(a))).values.single()
                    val h = x.hash ?: continue
                    if (h != hash(1) && h != hash(2)) wrong += "a mixed block"
                    seen.putIfAbsent(x.version!!, h)?.let { if (it != h) wrong += "one version, two hashes" }
                }
            }
        }
        for (n in listOf(2, 1, 2, 1, 2)) {
            val f = write(n)
            Thread.sleep(30)
            lt.addPack(f)
            assertEquals(hash(n), lt.one(a).hash, "after the new pack was opened")
        }
        stop.set(true)
        askers.forEach { it.join() }
        assertEquals(emptyList(), wrong.toList())
        // Replaced and not yet opened, then gone: nothing is known of its ground.
        write(1)
        assertEquals("unknown", lt.one(a).state)
        File(dir, "out/swap.pmtiles").delete()
        assertEquals("unknown", lt.one(a).state)
        assertEquals(85, (lt.blockHashes.block(a, 14)["unknown"] as List<*>).size)
    }

    @Test
    fun aRestartKeepsTheHashesAndACutFileOnlyLosesItsEnd() {
        val p = pack("kept", listOf(a, a.copy(x = a.x + 1))) { tile(it.hashCode()) }
        val both = listOf(a, a.copy(x = a.x + 1))
        val said = live(osm = listOf(p)).settled(both)
        val again = live(osm = listOf(p))
        assertEquals(said, again.settled(both))
        assertEquals(0L, again.blockHashes.json()["tilesHashed"])
        val file = File(dir, "cache/hashes").walkTopDown().single { it.name.startsWith("osm-") }
        file.writeBytes(file.readBytes().let { it.copyOf(it.size - 3) })
        val third = live(osm = listOf(p))
        assertEquals(said, third.settled(both))
        assertEquals(85L, third.blockHashes.json()["tilesHashed"], "one block again")
        assertEquals(said, live(osm = listOf(p)).let { l -> l.settled(both).also { assertEquals(0L, l.blockHashes.json()["tilesHashed"]) } })
    }

    @Test
    fun aTileThatCannotBeReadIsUnknownAndTriedAgainLater() {
        val lt = live()
        BlockTiles.forEach(a) { z, x, y -> lt.osm(z, x, y) }
        val hashes = BlockHashes(lt, File(dir, "other"), retryMs = 1_500)
        fun ask() = read(hashes.listing(BlockLayer.MAP, 14, listOf(a))).values.single()
        val held = lt.ofmFile(BUILD, TileId(14, a.x * 8 + 3, a.y * 8 + 3))
        // Windows refuses to read a file another handle has locked, other systems one without the right to.
        java.io.RandomAccessFile(held, "rw").use { f ->
            f.channel.lock().use {
                held.setReadable(false)
                if (runCatching { held.readBytes() }.isSuccess) return // run by an administrator elsewhere: nothing to see
                repeat(3) { assertEquals("unknown", ask().state) }
                val one = hashes.block(a, 14)
                assertEquals(listOf("14/${a.x * 8 + 3}/${a.y * 8 + 3}"), one["unknown"], "that tile alone")
                assertNull(one["hash"])
            }
        }
        held.setReadable(true)
        val until = System.nanoTime() + 30_000_000_000
        while (ask().state != "known") { assertTrue(System.nanoTime() < until, "never tried again"); Thread.sleep(100) }
    }

    @Test
    fun theWholeWorldAskedKeepsNothing() {
        val lt = live(osm = listOf(pack("a", listOf(a)) { tile(it.hashCode()) }))
        lt.osmVersion(resolve = true)
        lt.settled(listOf(a))
        for (row in 0 until 8) lt.blockHashes.listing(BlockLayer.MAP, 14, (0 until 2048).map { BlockKey(BlockLayer.MAP, 11, it, row) })
        assertEquals(1, lt.blockHashes.json()["inMemory"])
        assertEquals("known", lt.one(a).state)
        // Neighbours of one version share a file; another version has its own.
        val b = BlockKey(BlockLayer.MAP, 11, a.x + 1, a.y)
        val wide = live(osm = listOf(pack("wide", listOf(a, b)) { tile(it.hashCode()) }, pack("far", listOf(far)) { tile(it.hashCode()) }))
        wide.settled(listOf(a, b, far))
        assertEquals(3, File(dir, "cache/hashes").walkTopDown().count { it.name.endsWith(".bin") })
    }

    @Test
    fun aStateOfBlocksAnswersAtOnceAndWarmInUnderTwoSeconds() {
        // To z12, 6,570 tiles, so that the first pass takes a second; a warm answer reads no tile, whatever the depth.
        val blocks = (0 until 1314).map { BlockKey(BlockLayer.MAP, 11, 300 + it % 36, 700 + it / 36) }
        val p = pack("state", blocks) { if (it.z > 12) null else tile(it.x + it.y) }
        val lt = live(osm = listOf(p))
        fun timed(lt: LiveTiles): Pair<Map<String, Any?>, Double> = System.nanoTime().let { t -> lt.blockHashes.listing(BlockLayer.MAP, 12, blocks) to (System.nanoTime() - t) / 1e9 }
        val (first, firstS) = timed(lt)
        assertEquals(blocks.size, read(first).size)
        assertTrue(firstS < 20, "the first answer took $firstS s") // two seconds of waiting; loose for a busy machine
        val all = lt.settled(blocks, 12)
        assertTrue(read(all).values.all { it.state == "known" })
        for (l in listOf(lt, live(osm = listOf(p)))) { // and by a server started again
            val (warm, warmS) = timed(l)
            assertEquals(all, warm)
            assertTrue(warmS < 2, "warm took $warmS s")
        }
    }

    @Test
    fun theRoutesAndTheirLimits() {
        val lt = live(osm = listOf(pack("a", listOf(a)) { tile(it.hashCode()) }))
        val s = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 16).also { server = it }
        s.createContext("/", lt.handler(File(dir, "glyphs")) { "http://127.0.0.1" })
        s.executor = java.util.concurrent.Executors.newFixedThreadPool(8) { r -> Thread(r).apply { isDaemon = true } }
        s.start()
        val client = HttpClient.newHttpClient()
        fun send(method: String, path: String, body: String? = null): Pair<Int, Map<String, Any?>> {
            val r = client.send(
                HttpRequest.newBuilder(URI("http://127.0.0.1:${s.address.port}$path")).method(method, body?.let { HttpRequest.BodyPublishers.ofString(it) } ?: HttpRequest.BodyPublishers.noBody()).build(),
                HttpResponse.BodyHandlers.ofString(),
            )
            return r.statusCode() to MiniJson.parseObject(r.body())
        }
        val (ok, said) = send("POST", "/blocks", """{"layer":"osm","blocks":["11/327/715","8/40/89","11/327/715"]}""")
        assertEquals(200, ok)
        assertEquals(setOf("11/327/715", "8/40/89"), read(said).keys)
        val one = send("GET", "/blocks/osm/11/327/715?depth=12").second
        assertEquals(5, (one["tiles"] as Map<*, *>).size)
        assertEquals(14 to 14, (send("GET", "/blocks/osm/8/40/89").second["depth"] as Number).toInt() to (said["depth"] as Number).toInt(), "as asked, for a trunk tile too")
        assertEquals(12, (one["depth"] as Number).toInt())
        assertNotNull(one["hash"])
        assertEquals(4096, (send("GET", "/blocks").second["maxBlocks"] as Number).toInt())
        val many = (0..4096).joinToString(",") { "\"11/${it % 2048}/${it / 2048}\"" }
        assertEquals(413, send("POST", "/blocks", """{"layer":"osm","blocks":[$many]}""").first)
        assertEquals(413, send("POST", "/blocks", "x".repeat(200_000)).first)
        for (bad in listOf("", "[]", "[".repeat(100_000), """{"layer":"osm"}""", """{"layer":"contours","blocks":[]}""", """{"layer":"osm","depth":15,"blocks":[]}""", """{"layer":"osm","blocks":["12/1/1"]}""", """{"layer":"osm","blocks":["11/9999/1"]}""", """{"layer":"osm","blocks":[7]}""")) {
            assertEquals(400, send("POST", "/blocks", bad).first, bad)
        }
        assertEquals(400, send("GET", "/blocks/osm/11/327").first)
        assertEquals(405, send("DELETE", "/blocks").first)
        assertEquals(0, fetches.get() + renders.get() + tileJsons.get())

        // Many at once: each answered or told to come back, and a tile is served meanwhile.
        fun raw(path: String) = HttpRequest.newBuilder(URI("http://127.0.0.1:${s.address.port}$path")).build()
        val flood = List(60) { client.sendAsync(raw("/blocks/osm/11/327/715"), HttpResponse.BodyHandlers.ofString()) }
        assertEquals(200, client.send(raw("/osm/14/${a.x * 8}/${a.y * 8}.pbf"), HttpResponse.BodyHandlers.ofByteArray()).statusCode())
        assertTrue(flood.map { it.join().statusCode() }.toSet().let { 200 in it && (it - 200 - 429).isEmpty() })
        lt.blockHashes.working.acquire(BlockHashes.MAX_WORKING)
        try {
            val r = client.send(raw("/blocks/osm/11/327/715"), HttpResponse.BodyHandlers.ofString())
            assertEquals(429, r.statusCode())
            assertEquals("${BlockHashes.BUSY_RETRY_S}", r.headers().firstValue("Retry-After").orElse(null))
            assertEquals(429, (MiniJson.parseObject(r.body())["status"] as Number).toInt())
            assertEquals(429, send("POST", "/blocks", """{"layer":"osm","blocks":["11/327/715"]}""").first)
            assertEquals(200, client.send(raw("/osm/14/${a.x * 8}/${a.y * 8}.pbf"), HttpResponse.BodyHandlers.ofByteArray()).statusCode())
        } finally {
            lt.blockHashes.working.release(BlockHashes.MAX_WORKING)
        }
        assertEquals(200, send("GET", "/blocks/osm/11/327/715").first)
    }

    /** T598, with a wait of an hour, so that no slow machine decides it: whoever is in line gets the place, whoever is not has an answer. */
    @Test
    fun aFifthAskWaitsForAPlaceAndAFullLineIsToldAtOnce() {
        val hashes = BlockHashes(live(osm = listOf(pack("a", listOf(a)) { tile(it.hashCode()) })), File(dir, "line"), busyWaitMs = 3_600_000)
        fun ask() = java.util.concurrent.CompletableFuture.supplyAsync { runCatching { hashes.block(a, 14)["hash"] } }
        hashes.working.acquire(BlockHashes.MAX_WORKING)
        val fifth = ask()
        val until = System.nanoTime() + 60_000_000_000
        while (hashes.working.queueLength == 0) { assertTrue(System.nanoTime() < until && !fifth.isDone, "the fifth did not wait"); Thread.sleep(1) }
        hashes.inLine.acquire(BlockHashes.MAX_IN_LINE - 1)
        val over = ask().get(60, java.util.concurrent.TimeUnit.SECONDS) // every place and the whole line are still taken
        assertTrue("busy" in over.exceptionOrNull()!!.message!!)
        assertTrue(!fifth.isDone)
        hashes.working.release(BlockHashes.MAX_WORKING)
        assertNotNull(fifth.get(60, java.util.concurrent.TimeUnit.SECONDS).getOrThrow())
    }

    /** T599: the one worker is held up by the lock of the map's pack, which this thread has, so the second job waits in the queue. */
    @Test
    fun aBlockReadWhileItsJobWaitsLeavesTheJobInPlace() {
        val lt = live(osm = listOf(pack("a", listOf(a)) { tile(it.hashCode()) }))
        BlockTiles.forEach(high) { z, x, y -> lt.liveDemAsync(z, x, y).join() }
        val hashes = BlockHashes(lt, File(dir, "waits"), waitMs = 0, workers = 1)
        fun ask(k: BlockKey) = read(hashes.listing(k.layer, k.deepest, listOf(k))).values.single()
        val hash = synchronized(lt.packs(BlockLayer.MAP).single()) {
            assertEquals("pending", ask(a).state)
            assertEquals("pending", ask(high).state)
            assertEquals(1, hashes.json()["queued"])
            val read = hashes.block(high, high.deepest)["hash"] as String
            assertEquals(read, ask(high).hash, "known by the read")
            hashes.rendered(TileId(high.z, high.x, high.y))
            assertEquals("pending", ask(high).state)
            assertEquals(1, hashes.json()["queued"], "one job for the block")
            read
        }
        val until = System.nanoTime() + 60_000_000_000
        while (ask(high).state == "pending") { assertTrue(System.nanoTime() < until, "still pending"); Thread.sleep(1) }
        assertEquals(hash, ask(high).hash)
    }

    private companion object {
        const val BUILD = "20260101_080001_pt"
    }
}
