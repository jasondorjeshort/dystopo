package io.github.jasondorjeshort.dystopo.server

import com.sun.net.httpserver.HttpServer
import io.github.jasondorjeshort.dystopo.areas.TileHash
import io.github.jasondorjeshort.dystopo.dem.Terrarium
import io.github.jasondorjeshort.dystopo.geo.WebMercator
import io.github.jasondorjeshort.dystopo.mvt.Feature
import io.github.jasondorjeshort.dystopo.mvt.Geometry
import io.github.jasondorjeshort.dystopo.mvt.Layer
import io.github.jasondorjeshort.dystopo.mvt.TilePoint
import io.github.jasondorjeshort.dystopo.mvt.Value
import io.github.jasondorjeshort.dystopo.mvt.VectorTile
import io.github.jasondorjeshort.dystopo.pmtiles.ByteSink
import io.github.jasondorjeshort.dystopo.pmtiles.MemoryTileStaging
import io.github.jasondorjeshort.dystopo.pmtiles.MiniJson
import io.github.jasondorjeshort.dystopo.pmtiles.PmtilesWriter
import io.github.jasondorjeshort.dystopo.pmtiles.TileIds
import io.github.jasondorjeshort.dystopo.pmtiles.TileType
import io.github.jasondorjeshort.dystopo.routing.GraphTileFile
import io.github.jasondorjeshort.dystopo.routing.PartitionedGraphBuild
import io.github.jasondorjeshort.dystopo.routing.PieceKey
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.InetSocketAddress
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import java.time.Duration
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import javax.imageio.ImageIO
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/** T582: the server's routing pieces over a synthetic pack: two whole z11 squares (the west one holds Paradise, Mount Rainier) and one z14 column of a third. */
class PieceRoutesTest {
    private val dir: File = Files.createTempDirectory("piece-routes").toFile()

    @AfterTest
    fun cleanUp() {
        dir.deleteRecursively()
    }

    private val px = WebMercator.lonToX(-121.735, 11).toInt()
    private val py = WebMercator.latToY(46.79, 11).toInt()
    private val vector = File(dir, "t-outdoors.pmtiles")
    private val dem = File(dir, "t-dem.pmtiles")
    private val pieces = File(dir, "t-outdoors-pieces")

    private fun write(file: File, type: TileType, z: Int, columns: Int, metadata: String, tile: (Int, Int) -> ByteArray) {
        val n = 1 shl (z - 11)
        val x0 = px * n; val y0 = py * n
        val w = PmtilesWriter(type, staging = MemoryTileStaging())
        for (y in y0 until y0 + n) for (x in x0 until x0 + columns) w.addTile(z, x, y, tile(x, y))
        val west = WebMercator.xToLon(x0.toDouble(), z); val east = WebMercator.xToLon((x0 + columns).toDouble(), z)
        val north = WebMercator.yToLat(y0.toDouble(), z); val south = WebMercator.yToLat((y0 + n).toDouble(), z)
        file.outputStream().buffered().use { os ->
            w.finish(ByteSink { os.write(it) }, metadata, west, south, east, north, centerZoom = z, minZoom = z, maxZoom = z, centerLon = (west + east) / 2, centerLat = (south + north) / 2)
        }
    }

    /** Every z14 tile has a road across it and a path down it, so the network is one; [name] is the road's. */
    private fun pack(name: String = "Road", note: String = "") {
        fun line(cls: String, name: String, vararg p: Pair<Int, Int>) = Feature(
            null, mapOf("class" to Value.StringValue(cls), "name" to Value.StringValue(name)), Geometry.Lines(listOf(p.map { TilePoint(it.first, it.second) })),
        )
        write(vector, TileType.MVT, 14, 17, """{"dystopo:profile":"outdoors","dystopo:profile_version":"3","note":"$note"}""") { x, y ->
            VectorTile(listOf(Layer("transportation", listOf(
                line("minor", "$name $y", 0 to 2048, 2048 to 2048 + x % 7 * 40, 4096 to 2048),
                line("path", "Trail $x", 2048 to 0, 2048 to 2048 + x % 7 * 40, 2048 to 4096),
            )))).encode()
        }
        write(dem, TileType.PNG, 13, 9, "{}") { x, y ->
            val img = BufferedImage(256, 256, BufferedImage.TYPE_INT_RGB)
            for (j in 0 until 256) for (i in 0 until 256) img.setRGB(i, j, Terrarium.encode(1600f + (x % 8) * 20 + (y % 8) * 10 + i / 4f))
            ByteArrayOutputStream().also { ImageIO.write(img, "png", it) }.toByteArray()
        }
    }

    private fun PieceStore.settle(): PieceStore {
        val end = System.nanoTime() + 60_000_000_000
        while (!idle()) { check(System.nanoTime() < end) { "still building: ${status()}" }; Thread.sleep(10) }
        return this
    }

    private fun key(x: Int) = PieceStore.Pack(vector, dem).key(x, py)!!
    private fun names() = pieces.list().orEmpty().sorted()

    /** What a phone does (ADR 0089 item 11), through `shared` alone: tiles as fetched, their hashes, the key, the piece. */
    private fun phonePiece(x: Int, y: Int, get: (String) -> ByteArray): Pair<String, ByteArray> {
        val map = PieceKey.tiles(x, y, 14).associate { (tx, ty) -> TileIds.fromZxy(14, tx, ty) to get("/osm/14/$tx/$ty.pbf") }
        val heights = PieceKey.tiles(x, y, 13).associateWith { (tx, ty) -> get("/dem/13/$tx/$ty.png") }
        val key = PieceKey.of(x, y, 14, { tx, ty -> TileHash.map(map.getValue(TileIds.fromZxy(14, tx, ty))) }, 13, { tx, ty -> TileHash.elevation(heights.getValue(tx to ty)) }, openMapTiles = false)
        val sampler = PartitionedGraphBuild.ownHeights(x, y, 13, demDecoder) { _, tx, ty -> heights[tx to ty] }
        return key to PartitionedGraphBuild(sampler).partition(14, x, y, map.keys.toList(), "piece-$x-$y", key, openMapTiles = false) { z, tx, ty -> map[TileIds.fromZxy(z, tx, ty)] }.file
    }

    /** T578a: the app's `RoutePiecesTest.thePhonesKeyIsTheServersForTheSameTiles` has the same tiles and this literal: change both or neither. */
    @Test
    fun theKeyOfTheSharedBlock() {
        pack()
        assertEquals("p1-892fb9ab75559069844475cbc8f4cc28", key(px))
    }

    @Test
    fun aPhoneWithTheSameTilesGetsItsOwnPiece() {
        pack()
        val live = LiveTiles(listOf(dem), listOf(vector), cacheRoot = File(dir, "cache"), outDir = dir, threads = 1,
            generateDem = { error("no live terrain in this test") }, fetchOfm = { error("no network in this test") })
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/", live.handler(File(dir, "glyphs"), File(dir, "index.html")) { "http://127.0.0.1" })
        server.start()
        try {
            val client = HttpClient.newHttpClient()
            val base = "http://127.0.0.1:${server.address.port}"
            fun get(path: String) = client.send(HttpRequest.newBuilder(URI(base + path)).build(), HttpResponse.BodyHandlers.ofByteArray())
            fun json(r: HttpResponse<ByteArray>) = MiniJson.parseObject(r.body().decodeToString())
            val (key, own) = phonePiece(px, py) { p -> get(p).also { assertEquals(200, it.statusCode(), p) }.body() }

            val first = get("/route/piece?x=$px&y=$py&key=$key")
            assertEquals(202, first.statusCode())
            assertEquals("building", json(first)["state"])
            assertEquals("no-store", first.headers().firstValue("Cache-Control").get())
            assertTrue(first.headers().firstValue("Retry-After").get().toInt() >= 1)
            PieceRoutes.pieces(live).settle()
            val ready = get("/route/piece?x=$px&y=$py&key=$key")
            assertEquals(200, ready.statusCode())
            assertEquals("application/octet-stream", ready.headers().firstValue("Content-Type").get())
            assertContentEquals(own, ready.body())
            assertEquals("private, max-age=31536000, immutable", ready.headers().firstValue("Cache-Control").get())
            assertTrue(GraphTileFile.open(ready.body()).let { it.source.fingerprint == key && it.edgeCount > 0 && it.source.drive })

            for (other in listOf("p1-" + "0".repeat(32), "p2-a-later-form", key(px + 1))) {
                val r = get("/route/piece?x=$px&y=$py&key=$other")
                assertEquals(404, r.statusCode())
                assertEquals("no-store", r.headers().firstValue("Cache-Control").get())
                assertEquals(listOf("none", "key", listOf(key)), json(r).let { listOf(it["state"], it["why"], it["have"]) })
            }
            val away = get("/route/piece?x=${px - 1}&y=$py&key=$key")
            assertEquals(404, away.statusCode())
            assertEquals(listOf<Any?>("none", "outside", emptyList<Any?>()), json(away).let { listOf(it["state"], it["why"], it["have"]) })
            for (bad in listOf("", "?x=$px&y=$py", "?x=2048&y=0&key=$key", "?x=a&y=0&key=$key", "?x=$px&y=$py&key=../$key")) assertEquals(400, get("/route/piece$bad").statusCode(), bad)
            assertEquals(405, client.send(HttpRequest.newBuilder(URI("$base/route/piece")).POST(HttpRequest.BodyPublishers.noBody()).build(), HttpResponse.BodyHandlers.discarding()).statusCode())
            // An unknown route's 404 has no `state`: how a phone tells a server from before T582.
            assertEquals(null, json(get("/route/pieces"))["state"])
            assertEquals(1, PieceRoutes.pieces(live).status()["built"])
            assertTrue("\"pieces\"" in get("/route/status").body().decodeToString())
        } finally {
            server.stop(0)
        }
    }

    /** A map built here from the public tiles (T66's profile): the job ends without waiting, and its whole square gets a piece under the public schema's key. */
    @Test
    fun aBuildIsFollowedByItsPieces() {
        val road = VectorTile(listOf(Layer("transportation", listOf(Feature(null, mapOf("class" to Value.StringValue("minor")), Geometry.Lines(listOf(listOf(TilePoint(0, 2048), TilePoint(4096, 2048))))))))).encode()
        val png = ByteArrayOutputStream().also { out ->
            ImageIO.write(BufferedImage(256, 256, BufferedImage.TYPE_INT_RGB).apply { for (j in 0 until 256) for (i in 0 until 256) setRGB(i, j, Terrarium.encode(1600f)) }, "png", out)
        }.toByteArray()
        val live = LiveTiles(emptyList(), emptyList(), cacheRoot = File(dir, "cache"), outDir = dir, threads = 2,
            generateDem = { LiveTiles.LiveDem(png, listOf("copernicus")) }, fetchOfm = { road }, ofmTileJson = { """{"tiles":["https://tiles.example/planet/build1/{z}/{x}/{y}.pbf"]}""" })
        val e = 1e-6
        val box = listOf(WebMercator.xToLon(px.toDouble(), 11) + e, WebMercator.yToLat(py + 1.0, 11) + e, WebMercator.xToLon(px + 1.0, 11) - e, WebMercator.yToLat(py.toDouble(), 11) - e)
        val job = live.builds.submit(mapOf("name" to "b", "bbox" to box.joinToString(","), "minZoom" to "11", "maxZoom" to "14"))
        val end = System.nanoTime() + 60_000_000_000
        while (job.active) { check(System.nanoTime() < end) { "still building: ${job.json()}" }; Thread.sleep(20) }
        assertEquals("done", job.json()["status"], job.json().toString())
        val store = PieceRoutes.pieces(live).settle()
        val key = assertIs<PieceStore.Answer.None>(store.ask(px, py, "p1-" + "0".repeat(32))).have.single()
        val archive = GraphTileFile.open(assertIs<PieceStore.Answer.Ready>(store.ask(px, py, key)).bytes)
        assertTrue(archive.source.drive && archive.edgeCount > 0)
        assertEquals(1, store.status()["built"])
        val (hash, height) = TileHash.map(road) to TileHash.elevation(png)
        assertEquals(PieceKey.of(px, py, 14, { _, _ -> hash }, 13, { _, _ -> height }), key)
    }

    @Test
    fun asksNeverWaitAreJoinedAndHaveALimit() {
        pack()
        val held = CountDownLatch(1)
        val started = CountDownLatch(1)
        val store = PieceStore(dir, maxQueued = 1, beforeBuild = { _, _ -> started.countDown(); held.await(60, TimeUnit.SECONDS) })
        try {
            assertIs<PieceStore.Answer.Building>(store.ask(px, py, key(px)))
            assertTrue(started.await(60, TimeUnit.SECONDS))
            repeat(20) { assertEquals(0, assertIs<PieceStore.Answer.Building>(store.ask(px, py, key(px))).ahead) }
            repeat(20) { assertEquals(1, assertIs<PieceStore.Answer.Building>(store.ask(px + 1, py, key(px + 1))).ahead) }
            assertEquals(1, assertIs<PieceStore.Answer.Busy>(store.ask(px + 2, py, key(px + 2))).queued)
            assertIs<PieceStore.Answer.None>(store.ask(px, py, key(px + 1)))
        } finally {
            held.countDown()
        }
        assertEquals(2, store.settle().status()["built"])
        // The square the pack holds a column of: no pass builds it, an ask with its key does.
        assertIs<PieceStore.Answer.Building>(store.ask(px + 2, py, key(px + 2)))
        store.settle()
        assertIs<PieceStore.Answer.Ready>(store.ask(px + 2, py, key(px + 2)))
    }

    @Test
    fun thePassBuildsWholeSquaresAndARestartFindsThem() {
        pack()
        PieceStore(dir).apply { fill() }.settle()
        assertEquals(listOf("$px-$py-${key(px)}.idx", "${px + 1}-$py-${key(px + 1)}.idx", PieceStore.MARK).sorted(), names())
        val again = PieceStore(dir, beforeBuild = { _, _ -> error("built again") })
        assertIs<PieceStore.Answer.Ready>(again.ask(px, py, key(px)))
        again.fill()
        assertEquals(0, again.settle().status()["built"])
        // A piece deleted by hand comes back with the next pass; a folder whose pack is gone goes, but nothing else in it.
        assertTrue(File(pieces, "$px-$py-${key(px)}.idx").delete())
        PieceStore(dir).apply { fill() }.settle()
        assertEquals(3, names().size)
        val foreign = File(dir, "gone-outdoors-pieces").apply { mkdirs() }.resolve("notes.txt").apply { writeText("mine") }
        vector.delete()
        PieceStore(dir).apply { fill() }.settle()
        assertFalse(pieces.exists())
        assertTrue(foreign.isFile)
    }

    @Test
    fun whatAKillLeavesIsNeverServed() {
        pack()
        val key = key(px)
        PieceStore(dir).apply { ask(px, py, key) }.settle()
        val file = File(pieces, "$px-$py-$key.idx")
        val whole = file.readBytes()
        assertTrue(file.delete())
        // Killed while writing: half a piece under the temporary name, of this process id (a container's is always the same) and of a dead one.
        val parts = listOf(ProcessHandle.current().pid(), 999_999_999L).map { File(pieces, "${file.name}.$it-1.part").apply { writeBytes(whole.copyOf(whole.size / 2)) } }
        val store = PieceStore(dir)
        assertIs<PieceStore.Answer.Building>(store.ask(px, py, key))
        assertContentEquals(whole, assertIs<PieceStore.Answer.Ready>(store.settle().ask(px, py, key)).bytes)
        store.fill()
        store.settle()
        assertTrue(parts.none { it.exists() }, names().toString())
        // A file cut short or damaged by the disk is built again, not served.
        for (bad in listOf(whole.copyOf(whole.size - 9), whole.copyOf().also { it[whole.size / 2] = (it[whole.size / 2] + 1).toByte() })) {
            file.writeBytes(bad)
            assertIs<PieceStore.Answer.Building>(store.ask(px, py, key))
            assertContentEquals(whole, assertIs<PieceStore.Answer.Ready>(store.settle().ask(px, py, key)).bytes)
        }
    }

    @Test
    fun aPackReplacedOrDeletedUnderABuild() {
        pack()
        val old = key(px)
        var then: (() -> Unit)? = { pack("Highway") }
        val store = PieceStore(dir, beforeRename = { then?.invoke(); then = null })
        assertIs<PieceStore.Answer.Building>(store.ask(px, py, old))
        store.settle()
        assertEquals(emptyList(), names())
        val new = key(px)
        assertNotEquals(old, new)
        assertEquals(listOf(new), assertIs<PieceStore.Answer.None>(store.ask(px, py, old)).have)
        assertIs<PieceStore.Answer.Building>(store.ask(px, py, new))
        assertIs<PieceStore.Answer.Ready>(store.settle().ask(px, py, new))
        // Replaced again: the old piece still answers a phone that has the old tiles, until the new one takes its place.
        pack("Lane")
        assertIs<PieceStore.Answer.Ready>(store.ask(px, py, new))
        store.fill()
        store.settle()
        assertIs<PieceStore.Answer.None>(store.ask(px, py, new))
        assertEquals(3, names().size)
        pack("Street")
        then = { vector.delete() }
        assertIs<PieceStore.Answer.Building>(store.ask(px, py, key(px)))
        store.settle()
        assertTrue(assertIs<PieceStore.Answer.None>(store.ask(px, py, new)).have.isEmpty())
    }

    @Test
    fun aFailedBuildSaysSoUntilTheNextPass() {
        pack()
        var broken = true
        val store = PieceStore(dir, beforeBuild = { _, _ -> if (broken) throw OutOfMemoryError("test") })
        store.ask(px, py, key(px))
        assertEquals("test", assertIs<PieceStore.Answer.Failed>(store.settle().ask(px, py, key(px))).error)
        store.fill()
        store.settle()
        assertFalse(PieceStore.MARK in names())
        broken = false
        store.fill()
        assertIs<PieceStore.Answer.Ready>(store.settle().ask(px, py, key(px)))
        assertTrue(PieceStore.MARK in names())
    }

    /** Junk keys from many clients at once: two squares are hashed, every other ask is told to come back, and a map tile is still served by the few threads there are. */
    @Test
    fun junkAsksLeaveTheServerItsThreads() {
        pack()
        val held = CountDownLatch(1)
        val hashed = AtomicInteger()
        val live = LiveTiles(listOf(dem), listOf(vector), cacheRoot = File(dir, "cache"), outDir = dir, threads = 1,
            generateDem = { error("no live terrain in this test") }, fetchOfm = { error("no network in this test") })
        val store = PieceStore(dir, beforeHash = { hashed.incrementAndGet(); held.await(60, TimeUnit.SECONDS) })
        PieceRoutes.use(store)
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val threads = Executors.newFixedThreadPool(4)
        server.executor = threads
        server.createContext("/", live.handler(File(dir, "glyphs"), File(dir, "index.html")) { "http://127.0.0.1" })
        server.start()
        try {
            val client = HttpClient.newHttpClient()
            val base = "http://127.0.0.1:${server.address.port}"
            val junk = (0 until 30).map { i ->
                client.sendAsync(HttpRequest.newBuilder(URI("$base/route/piece?x=${px + i % 3}&y=$py&key=junk$i")).build(), HttpResponse.BodyHandlers.ofString())
            }
            val end = System.nanoTime() + 30_000_000_000
            while (junk.count { it.isDone } < 30 - PieceStore.MAX_HASHING) { check(System.nanoTime() < end) { "asks wait: ${junk.count { it.isDone }} answered" }; Thread.sleep(10) }
            assertTrue(junk.filter { it.isDone }.all { it.get().statusCode() == 202 && it.get().headers().firstValue("Retry-After").get() == "2" })
            assertEquals(200, client.send(HttpRequest.newBuilder(URI("$base/osm/14/${px * 8}/${py * 8}.pbf")).timeout(Duration.ofSeconds(20)).build(), HttpResponse.BodyHandlers.discarding()).statusCode())
            assertEquals(PieceStore.MAX_HASHING, hashed.get())
            held.countDown()
            assertEquals(PieceStore.MAX_HASHING, junk.map { it.get(60, TimeUnit.SECONDS).statusCode() }.count { it == 404 })
            assertEquals(0, store.settle().status()["built"])
        } finally {
            held.countDown()
            server.stop(0)
            threads.shutdownNow()
        }
    }

    @Test
    fun theSwitches() {
        pack()
        val off = PieceStore(dir).apply { enabled = false; fill() }.settle()
        assertIs<PieceStore.Answer.Off>(off.ask(px, py, key(px)))
        assertFalse(pieces.exists())
        // Graph passes off: nothing by itself, a piece when it is asked for, and what a gone pack left still goes.
        val gone = File(dir, "gone-outdoors-pieces").apply { mkdirs() }
        File(gone, "1-2-p1-${"0".repeat(32)}.idx").writeText("x")
        val asked = PieceStore(dir, passes = { false }).apply { fill() }.settle()
        assertFalse(gone.exists() || pieces.exists())
        assertIs<PieceStore.Answer.Building>(asked.ask(px, py, key(px)))
        assertIs<PieceStore.Answer.Ready>(asked.settle().ask(px, py, key(px)))
    }

    @Test
    fun thePassWaitsForABuildAndAnAskDoesNot() {
        pack()
        val store = PieceStore(dir)
        store.builds.incrementAndGet()
        store.fill()
        store.ask(px, py, key(px))
        val end = System.nanoTime() + 60_000_000_000
        while (store.ask(px, py, key(px)) !is PieceStore.Answer.Ready) { check(System.nanoTime() < end); Thread.sleep(10) }
        Thread.sleep(300)
        assertEquals(1, store.status()["built"])
        assertFalse(store.idle())
        store.builds.decrementAndGet()
        assertEquals(2, store.settle().status()["built"])
    }

    @Test
    fun aMarkedPackIsNotReadAgainUntilAVersionChanges() {
        pack()
        PieceStore(dir).apply { fill() }.settle()
        val mark = File(pieces, PieceStore.MARK)
        val text = mark.readText()
        val part = File(pieces, "1-2-x.idx.999999999-1.part").apply { writeText("half") }
        val again = PieceStore(dir, beforeHash = { error("hashed again") })
        for (x in px..px + 2) assertEquals(listOf(key(x)), assertIs<PieceStore.Answer.None>(again.ask(x, py, "junk")).have)
        again.fill()
        again.settle()
        assertFalse(part.exists(), "a part file in a finished pack's folder")
        assertEquals(text, mark.readText())
        // The tile hash's version, then the key's layout: the pass reads everything again and writes its own mark.
        for ((now, before) in listOf(" h${TileHash.VERSION} " to " h0 ", " ${PieceKey.PREFIX} " to " p0- ")) {
            assertTrue(now in text)
            mark.writeText(text.replaceFirst(now, before).replace(key(px), "p1-" + "0".repeat(32)))
            val store = PieceStore(dir).apply { fill() }.settle()
            assertEquals(text, mark.readText(), before)
            assertIs<PieceStore.Answer.Ready>(store.ask(px, py, key(px)))
        }
    }

    /** Other tiles under the same size and time: no ask can see it before the tiles are read, but none stays at "building". */
    @Test
    fun aPackChangedUnderTheSameSizeAndTime() {
        // The note keeps the tiles out of the archive's first 16 KB, which an open reader remembers.
        val note = kotlin.random.Random(1).nextBytes(30_000).joinToString("") { "%02x".format(it) }
        pack("Road", note)
        val old = key(px)
        PieceStore(dir).apply { fill() }.settle()
        File(pieces, "$px-$py-$old.idx").delete() // the mark counts it, and is put right below: only the key is wrong then
        File(pieces, PieceStore.MARK).let { m -> m.writeText(m.readText().replaceFirst("\n2\n", "\n1\n")) }
        val store = PieceStore(dir, beforeHash = { assertFalse(File(pieces, PieceStore.MARK).exists(), "a marked pack was hashed") })
        assertEquals(listOf(old), assertIs<PieceStore.Answer.None>(store.ask(px, py, "junk")).have)
        val stamps = listOf(vector, dem).map { it.length() to it.lastModified() }
        pack("Path", note)
        for ((f, s) in listOf(vector, dem).zip(stamps)) f.setLastModified(s.second)
        assertEquals(stamps, listOf(vector, dem).map { it.length() to it.lastModified() })
        assertIs<PieceStore.Answer.Building>(store.ask(px, py, old))
        assertEquals(listOf(key(px)), assertIs<PieceStore.Answer.None>(store.settle().ask(px, py, old)).have)
        assertNotEquals(old, key(px))
    }
}
