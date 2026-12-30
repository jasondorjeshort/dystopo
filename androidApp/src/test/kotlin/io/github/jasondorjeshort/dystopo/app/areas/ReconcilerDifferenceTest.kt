package io.github.jasondorjeshort.dystopo.app.areas

import io.github.jasondorjeshort.dystopo.app.blocks.BlockStore
import io.github.jasondorjeshort.dystopo.app.blocks.ext
import io.github.jasondorjeshort.dystopo.app.online.BothStores
import io.github.jasondorjeshort.dystopo.app.online.Fetch
import io.github.jasondorjeshort.dystopo.app.online.LooseTiles
import io.github.jasondorjeshort.dystopo.app.online.OnlineFetcher
import io.github.jasondorjeshort.dystopo.app.online.SchemaMarks
import io.github.jasondorjeshort.dystopo.app.online.TileCache
import io.github.jasondorjeshort.dystopo.app.online.UrlConnectionBlocksAsk
import io.github.jasondorjeshort.dystopo.app.online.VersionPins
import io.github.jasondorjeshort.dystopo.areas.AreaAsk
import io.github.jasondorjeshort.dystopo.areas.AreaOfInterest
import io.github.jasondorjeshort.dystopo.areas.AreaShape
import io.github.jasondorjeshort.dystopo.areas.Ask
import io.github.jasondorjeshort.dystopo.areas.BlockClock
import io.github.jasondorjeshort.dystopo.areas.BlockContent
import io.github.jasondorjeshort.dystopo.areas.BlockKey
import io.github.jasondorjeshort.dystopo.areas.BlockLayer
import io.github.jasondorjeshort.dystopo.areas.BlockMeta
import io.github.jasondorjeshort.dystopo.areas.BlockTile
import io.github.jasondorjeshort.dystopo.areas.BlockTiles
import io.github.jasondorjeshort.dystopo.areas.BlockVersion
import io.github.jasondorjeshort.dystopo.areas.Blocks
import io.github.jasondorjeshort.dystopo.areas.HashBy
import io.github.jasondorjeshort.dystopo.areas.MapSchema
import io.github.jasondorjeshort.dystopo.areas.RefreshAllowance
import io.github.jasondorjeshort.dystopo.areas.TileHash
import io.github.jasondorjeshort.dystopo.areas.Want
import io.github.jasondorjeshort.dystopo.areas.WantFlags
import io.github.jasondorjeshort.dystopo.areas.ZoomTriple
import io.github.jasondorjeshort.dystopo.geo.WebMercator
import io.github.jasondorjeshort.dystopo.pmtiles.MiniJson
import java.io.Closeable
import java.io.File
import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.file.Files
import kotlin.concurrent.thread
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * T583b: what a refresh asks of a server that says at `/blocks` what changed: the loop with its real store, gatherer, source and fetcher, against a
 * server on this machine's own loopback. The area lies in one map block of 85 tiles, under a trunk of three. Mount Rainier, public.
 */
class ReconcilerDifferenceTest {
    private val dir: File = Files.createTempDirectory("difference").toFile()
    private val open = ArrayList<AutoCloseable>()

    @AfterTest
    fun cleanup() {
        open.forEach { it.close() }
        dir.deleteRecursively()
    }

    private class Reply(val status: Int, val body: ByteArray = ByteArray(0), val headers: Map<String, String> = emptyMap(), val delayMs: Long = 0L)

    /** The server: its tiles, what it lists of them, and all that it was asked. */
    private class Server : Closeable {
        /** The route-wide version, and the block's own. */
        @Volatile var version = "1"
        @Volatile var group: String? = "g1"
        @Volatile var dataMs: Long? = 1_000L
        @Volatile var schema = "outdoors"

        /** What tiles have become, by `osm/z/x/y`; the others are as they were. */
        val changed = java.util.concurrent.ConcurrentHashMap<String, String>()

        /** The tiles that are not held there: a block with one of them is unknown. */
        val unknown: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()

        /** Tiles that the source has none of, and those that are answered so though the listing has them. */
        val none: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()
        val denied: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()

        /** Those of [denied] are answered with no bytes, not with a 404. */
        @Volatile var deniedAsEmpty = false

        /** Blocks, as `z/x/y`, that are listed as of an older date. */
        val older: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()

        /** So many asks more say "pending" of every deep block. */
        @Volatile var pending = 0

        /** Another answer to the asks of `/blocks`, by the number of the ask; null: the true one. */
        @Volatile var instead: (Int, String) -> Reply? = { _, _ -> null }

        /** Before a tile is given. */
        @Volatile var before: (Int) -> Unit = {}
        val tiles: MutableList<String> = java.util.Collections.synchronizedList(ArrayList())
        val listings: MutableList<String> = java.util.Collections.synchronizedList(ArrayList())
        val blocks: MutableList<String> = java.util.Collections.synchronizedList(ArrayList())

        /** The names in the last POST. */
        @Volatile var named: List<String> = emptyList()

        private val socket = ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"))
        val url = "http://127.0.0.1:${socket.localPort}"

        init {
            thread(isDaemon = true) {
                while (!socket.isClosed) {
                    val c = runCatching { socket.accept() }.getOrNull() ?: break
                    thread(isDaemon = true) { runCatching { c.use(::answer) } }
                }
            }
        }

        override fun close() = socket.close()

        fun forget() { tiles.clear(); listings.clear(); blocks.clear() }

        /** The bytes of `osm/z/x/y` now. */
        fun tile(name: String): ByteArray {
            if (name in none) return ByteArray(0)
            val text = "$name ${changed[name] ?: ""}".toByteArray()
            return if (name.startsWith("dem/")) PNG_HEAD + text + PNG_END else byteArrayOf(0x1a, text.size.toByte()) + text // one layer of a vector tile, whatever is in it
        }

        private fun answer(c: Socket) {
            val input = c.getInputStream().buffered()
            val (method, target) = (line(input) ?: return).split(' ')
            var length = 0
            while (true) {
                val h = line(input) ?: break
                if (h.isEmpty()) break
                if (h.lowercase().startsWith("content-length:")) length = h.substringAfter(':').trim().toInt()
            }
            val body = ByteArray(length)
            var n = 0
            while (n < length) n += input.read(body, n, length - n).also { if (it < 0) return }
            val r = try { reply(method, target, body.decodeToString()) } catch (e: Exception) { Reply(500, "$e".toByteArray()) }
            if (r.delayMs > 0) Thread.sleep(r.delayMs)
            val head = "HTTP/1.1 ${r.status} X\r\nContent-Length: ${r.body.size}\r\nConnection: close\r\n" + r.headers.entries.joinToString("") { "${it.key}: ${it.value}\r\n" } + "\r\n"
            c.getOutputStream().apply { write(head.toByteArray() + r.body); flush() }
        }

        private fun line(input: InputStream): String? {
            val sb = StringBuilder()
            while (true) {
                val b = input.read()
                if (b < 0) return null
                if (b == '\n'.code) return sb.toString().trimEnd('\r')
                sb.append(b.toChar())
            }
        }

        private fun reply(method: String, target: String, body: String): Reply {
            val path = target.substringBefore('?').trim('/')
            val route = path.substringBefore('/')
            return when {
                path == "version" -> Reply(200, MiniJson.encode(mapOf("osm" to version, "dem" to version)).toByteArray())
                route == "blocks" -> {
                    if (method == "POST") {
                        listings += body
                        named = (MiniJson.parseObject(body)["blocks"] as List<*>).map { it as String }
                    } else blocks += target
                    val depth = (if (method == "POST") MiniJson.parseObject(body)["depth"] as Number else target.substringAfter("depth=").toInt()).toInt()
                    val layer = BlockLayer.entries.first { it.route == if (method == "POST") MiniJson.parseObject(body)["layer"] else path.split('/')[1] }
                    if (depth !in layer.root..layer.deepest) Reply(400) else instead(listings.size + blocks.size, method) ?: Reply(200, MiniJson.encode(if (method == "POST") listing(MiniJson.parseObject(body)) else block(target)).toByteArray())
                }
                else -> {
                    val name = path.substringBefore('.')
                    before(tiles.size)
                    tiles += name
                    val headers = mapOf("X-Dystopo-Version" to version, "X-Dystopo-Schema" to schema)
                    if (name !in denied) Reply(200, tile(name), headers) else if (deniedAsEmpty) Reply(200, headers = headers) else Reply(404)
                }
            }
        }

        private fun tilesOf(key: BlockKey, depth: Int) = ArrayList<String>().also { l -> BlockTiles.forEach(key, minOf(depth, key.deepest)) { z, x, y -> l += "${key.layer.route}/$z/$x/$y" } }
        private fun hash(layer: BlockLayer, name: String): ByteArray? = tile(name).takeIf { it.isNotEmpty() }?.let { TileHash.of(layer, it) }
        private fun hex(b: ByteArray) = b.joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }
        private fun keyOf(layer: BlockLayer, name: String) = name.split('/').map { it.toInt() }.let { (z, x, y) -> BlockKey(layer, z, x, y) }

        private fun listing(ask: Map<String, Any?>): Map<String, Any?> {
            val layer = BlockLayer.entries.first { it.route == ask["layer"] }
            val depth = (ask["depth"] as Number).toInt()
            val hashes = LinkedHashMap<String, String>()
            val not = ArrayList<String>()
            val later = ArrayList<String>()
            val wait = pending > 0
            if (wait) pending--
            for (name in named) {
                val key = keyOf(layer, name)
                val all = tilesOf(key, depth)
                if (wait && !key.isTrunk) later += name else if (all.any { it in unknown }) not += name else hashes[name] = hex(TileHash.block(all.map { hash(layer, it) }))
            }
            // The trunk's own group is always known.
            val old = hashes.filterKeys { it in older }
            val trunk = hashes.filterKeys { !keyOf(layer, it).isTrunk } - old.keys
            return linkedMapOf(
                "layer" to layer.route, "depth" to depth,
                "groups" to listOf(
                    linkedMapOf("version" to group, "dataMs" to dataMs, "hashes" to trunk, "unknown" to not, "pending" to later),
                    linkedMapOf("version" to "trunk", "dataMs" to null, "hashes" to hashes - trunk.keys - old.keys, "unknown" to emptyList<String>(), "pending" to emptyList<String>()),
                    linkedMapOf("version" to "g0", "dataMs" to 1L, "hashes" to old, "unknown" to emptyList<String>(), "pending" to emptyList<String>()),
                ),
            ) + if (later.isEmpty()) emptyMap() else mapOf("retryAfterS" to 5)
        }

        private fun block(target: String): Map<String, Any?> {
            val p = target.substringBefore('?').trim('/').split('/')
            val layer = BlockLayer.entries.first { it.route == p[1] }
            val key = BlockKey(layer, p[2].toInt(), p[3].toInt(), p[4].toInt())
            val depth = target.substringAfter("depth=").toInt()
            val (not, held) = tilesOf(key, depth).partition { it in unknown }
            fun short(n: String) = n.substringAfter('/')
            return linkedMapOf(
                "layer" to layer.route, "block" to "${p[2]}/${p[3]}/${p[4]}", "depth" to depth, "version" to group, "dataMs" to dataMs,
                "hash" to if (not.isEmpty()) hex(TileHash.block(held.map { hash(layer, it) })) else null,
                "tiles" to held.mapNotNull { n -> hash(layer, n)?.let { short(n) to hex(it) } }.toMap(), "none" to held.filter { tile(it).isEmpty() }.map(::short), "unknown" to not.map(::short),
            )
        }
    }

    /** A phone with one finished area, all of it as [server] has it at version 1; [dem]: of elevation instead of the map, at z13 to z15; [wide]: in two blocks beside each other. */
    private inner class Phone(val server: Server, val dem: Boolean = false, val wide: Boolean = false, val at: File = File(dir, "p${open.size}").also { it.mkdirs() }, fill: Boolean = true) : LoopAreas {
        var clock = BlockClock.WRITTEN_MS + 1_000_000_000L
        var waited = 0L
        var waiting: () -> Unit = {}

        /** Called at each step of the store. */
        var hook: (String) -> Unit = {}
        val store = BlockStore(File(at, "blocks"), step = { s, _ -> hook(s.name) }, clock = { BlockClock(clock, BlockClock.WRITTEN_MS) }).also { open += it }
        private val marks = object : SchemaMarks {
            private val of = java.util.concurrent.ConcurrentHashMap<String, MapSchema>()
            override fun mark(tileKey: String, schema: MapSchema) { of[tileKey] = schema }
            override fun schemaOf(tileKey: String): MapSchema? = of[tileKey]
        }
        private val cache = TileCache(File(at, "tiles"), 1L shl 28) { clock }
        private val held = BothStores(store, LooseTiles(cache, { CachedRows().also { r -> cache.forEachKey { r.add(it) } } }) { marks })
        val fetcher = OnlineFetcher(server.url, cache, clock = { clock }).also { f ->
            f.pins = VersionPins.None
            f.schemas = marks
            f.held = held
            f.blocksAsk = UrlConnectionBlocksAsk(2_000, 1_000)
        }
        val ledger = BlockLedger(File(at, "blocks.ledger"))
        val asks = Asks(File(at, "asks.json"), now = { clock })
        val ends = ArrayList<Reconciler.Ended>()
        override val lock = Any()

        private val ask: AreaAsk = run {
            // In the middle of a z11 square, or of a z13 one: no margin reaches beyond it.
            val z = if (dem) 13 else 11
            val (x, y) = if (dem) 1326.4 to 2888.4 else (if (wide) 331.9 else 331.4) to 722.4
            val shape = AreaShape.Box(WebMercator.xToLon(x, z), WebMercator.yToLat(y + 0.02, z), WebMercator.xToLon(if (wide) x + 0.2 else x + 0.02, z), WebMercator.yToLat(y, z))
            if (dem) AreaAsk(AreaOfInterest(shape, 7, 7), 7, 15) else AreaAsk(AreaOfInterest(shape, 8, 14), 14, null)
        }
        private val area = LoopArea(Want("a", "a", 1L, listOf(Ask.USER), ask.area.shape, ZoomTriple.of(ask.area), flags = WantFlags(keep = true)), ask, done = true)
        override fun list() = LoopAreas.Listing(listOf(area), 1L)
        override fun setCancelled(id: String, on: Boolean) = false
        override fun began(area: LoopArea, tap: Asks.Tap?, cause: Reconciler.Cause) = true
        override fun ended(area: LoopArea, end: Reconciler.Ended) { ends += end }
        private val phone get() = this
        private val saves = object : ReleaseList<List<LoopArea>> {
            override val lock get() = phone.lock
            override fun list() = listOf(area)
            override fun put(list: List<LoopArea>, beside: List<LoopArea>?) = Unit
            override fun has(list: List<LoopArea>, record: String) = list.any { it.id == record }
            override val nextCount = 2L
            override fun save() = Unit
            override fun saved() = ReleaseList.Saved(setOf("a"), 1L)
            override val saveBytes = 100L
            override fun wanted(list: List<LoopArea>) = Blocks.wanted(listOf(ask), Blocks.ELEVATION_TOP)
            override fun wanted(list: List<LoopArea>, record: String) = wanted(list)
        }
        private var queued: Runnable? = null
        private val loop = Reconciler(
            store, held, this, ReleaseLog(File(at, "releases"), saves, now = { clock }), asks, ledger, { OnlineSource(fetcher, { true }, drop = { _, _ -> }) }, dropLoose = { l -> l.forEach(cache::remove) },
            day = object : LoopDay {
                override fun allowance() = RefreshAllowance(false, null, 0L)
                override fun reached() = false
                override fun count(bytes: Long) = Unit
            },
            now = { clock }, parallel = 1, wait = { waited += it; waiting() }, execute = { queued = it },
        )
        val wanted = Blocks.wanted(listOf(ask), Blocks.ELEVATION_TOP)

        /** The one block that is no trunk tile, of the layer the test is about; the western one of two. */
        val key: BlockKey = wanted.walk().map { it.first }.filter { !it.isTrunk && it.layer == if (dem) BlockLayer.ELEVATION else BlockLayer.MAP }.minBy { it.x }
        val route = key.layer.route
        val deep = BlockTiles.whole(key, key.deepest).count

        /** All tiles that the area asks for. */
        val all = wanted.walk().sumOf { (k, d) -> BlockTiles.whole(k, d).count }

        init {
            if (fill) {
                refresh()
                assertEquals(all, server.tiles.size, "the first download")
                assertHolds("1")
                server.forget()
            }
        }

        /** The user's Update, once the phone knows what the server's version is. */
        fun refresh(): Reconciler.Ended {
            clock += 3_600_000L
            fetcher.checkVersions()
            ends.clear()
            assertTrue(loop.tap("a"))
            loop.wake("test", Reconciler.Waker.JOB)
            while (queued != null) queued!!.also { queued = null }.run()
            return ends.first { it.tap != null }
        }

        /** The map's own view asks for the block's tile [i], once the phone knows the server's version: it lies loose then. */
        fun view(i: Int) {
            clock += 3_600_000L
            fetcher.checkVersions()
            assertTrue(fetcher.get(route, names()[i].substringAfter('/') + "." + key.layer.ext, fresh = true) is Fetch.Hit)
        }

        fun cancel() = loop.cancel("a")

        /** What the area's row goes by. */
        fun standing() = assertNotNull(loop.standing("a"))

        fun block() = store.files(key).single { !it.staged }
        fun names(of: BlockKey = key) = ArrayList<String>().also { l -> BlockTiles.forEach(of) { z, x, y -> l += "$route/$z/$x/$y" } }

        /** The block is whole, of the server's route-wide [version], and has the very bytes of the server; [but]: the tiles that have others. */
        fun assertHolds(version: String, but: Set<String> = emptySet()) {
            val b = block()
            assertEquals(version, b.meta.version.name)
            val tiles = assertNotNull(store.content(b)).tiles
            for ((i, n) in names().withIndex()) assertEquals(n in but, !(tiles.getValue(i).bytes ?: ByteArray(0)).contentEquals(server.tile(n)), n)
        }

        fun assertNoFailedRun() {
            for ((k, _) in wanted.walk()) assertEquals(0, ledger.of(k, "${fetcher.sourceList.first().key}/${k.layer.route}").failedRuns, "$k")
        }
    }

    private fun server() = Server().also { open += it }

    /** The next version of the whole server; [tiles] of the phone's block are others. */
    private fun Server.moves(p: Phone, vararg tiles: Int) {
        version = "${version.toInt() + 1}"
        for (i in tiles) changed[p.names()[i]] = "at $version"
    }

    private fun Phone.assertAsked(tiles: Collection<String>, listings: Int, blocks: Int) {
        assertEquals(tiles.sorted(), server.tiles.sorted(), "tiles")
        assertEquals(listOf(listings, blocks), listOf(server.listings.size, server.blocks.size), "listings, and blocks' tiles")
    }

    @Test
    fun oneTileChangedIsAllThatIsFetched() {
        val s = server()
        val p = Phone(s)
        assertEquals(listOf(88, 85), listOf(p.all, p.deep))
        assertEquals(BlockGroup("g1", 1_000L), BlockGroup.of(p.block().meta), "said at the download")
        s.moves(p, 40)
        s.group = "g2"
        s.dataMs = 2_000L
        val end = p.refresh()
        p.assertAsked(listOf(p.names()[40]), 1, 1)
        assertEquals(listOf(1, 0, 4), listOf(end.fetched, end.left, end.replaced))
        p.assertHolds("2")
        assertEquals(BlockGroup("g2", 2_000L), BlockGroup.of(p.block().meta))
        val tiles = p.store.content(p.block())!!.tiles.values
        assertTrue(tiles.all { it.hashBy == HashBy.PHONE && it.hash.contentEquals(TileHash.of(BlockLayer.MAP, it.bytes!!)) }, "the hashes are the phone's own")
        s.forget()
        p.refresh()
        p.assertAsked(emptyList(), 0, 0)
    }

    /** The shallower tiles are blocks of one, and are asked for first: an answer to them that is no good one would make the pass fetch all. */
    @Test
    fun aShallowerTileThatChangedIsFetchedBesideTheOne() {
        for (known in listOf(true, false)) {
            val s = server()
            val p = Phone(s)
            val above = p.wanted.walk().map { it.first }.filter { it.isTrunk }.flatMap(p::names).toList()
            assertEquals(3, above.size)
            s.moves(p, 40)
            if (known) s.changed[above[2]] = "at 2" else s.unknown += above[2]
            s.group = "g2"
            s.dataMs = 2_000L
            p.refresh()
            p.assertAsked(listOf(above[2], p.names()[40]), 1, 2)
            p.assertHolds("2")
        }
    }

    @Test
    fun nothingChangedFetchesNothing() {
        val s = server()
        val p = Phone(s)
        s.moves(p)
        val before = p.block().fetchedAtMs
        p.refresh()
        p.assertAsked(emptyList(), 1, 0)
        p.assertHolds("2")
        assertTrue(p.block().fetchedAtMs > before)
    }

    @Test
    fun aTileThatTheSourceHasNoLongerAndOneThatIsNew() {
        val s = server()
        s.none += "osm/14/2650/5778"
        val p = Phone(s)
        assertTrue("osm/14/2650/5778" in p.names())
        s.moves(p)
        s.none.clear()
        s.none += "osm/14/2651/5778"
        p.refresh()
        p.assertAsked(listOf("osm/14/2650/5778", "osm/14/2651/5778"), 1, 1)
        p.assertHolds("2")
    }

    @Test
    fun unknownOfTheSameVersionIsKeptWithoutAnAsk() {
        val s = server()
        val p = Phone(s)
        s.moves(p)
        s.unknown += p.names()[7]
        val before = p.block()
        val end = p.refresh()
        p.assertAsked(emptyList(), 1, 0)
        assertEquals(0, end.left)
        p.assertHolds("2")
        assertEquals(before.fetchedAtMs + 1, p.block().fetchedAtMs, "it is no newer than it was")
        assertEquals(BlockGroup.of(before.meta), BlockGroup.of(p.block().meta))
    }

    @Test
    fun unknownOfAnotherVersionAsksForWhatIsUnknownOrDiffers() {
        for (date in listOf(1_000L, 5_000L, null)) {
            val s = server()
            val p = Phone(s)
            s.moves(p, 3)
            s.unknown += listOf(p.names()[7], p.names()[80])
            s.group = "g2"
            s.dataMs = date
            p.refresh()
            p.assertAsked(listOf(3, 7, 80).map { p.names()[it] }, 1, 1)
            p.assertHolds("2")
            assertEquals(BlockGroup("g2", date), BlockGroup.of(p.block().meta))
            // Its version is known now.
            s.moves(p)
            s.forget()
            p.refresh()
            p.assertAsked(emptyList(), 1, 0)
        }
    }

    @Test
    fun whatIsOfAnOlderDateIsKeptFrom() {
        for (known in listOf(false, true)) {
            val s = server()
            val p = Phone(s)
            s.moves(p, 3)
            if (!known) s.unknown += p.names()[7]
            s.group = "g0"
            s.dataMs = 999L
            for (again in 1..2) {
                s.forget()
                val end = p.refresh()
                p.assertAsked(emptyList(), 1, 0)
                assertEquals(listOf(Reconciler.Reason.DONE, 0), listOf(end.reason, end.left), "no tap waits for it")
                p.assertHolds("1", but = setOf(p.names()[3]))
                assertEquals(0, p.standing().newer, "the row promises nothing that this server has not got")
                assertTrue(BlockLedger(File(p.at, "blocks.ledger")).isKept(p.key, "${p.fetcher.sourceList.first().key}/osm", BlockVersion("2")), "nor after a restart")
            }
            // The next time it does not answer: that makes what it has no newer.
            s.instead = { _, _ -> Reply(500) }
            s.forget()
            p.refresh()
            p.assertAsked(emptyList(), 1, 0)
            p.assertHolds("1", but = setOf(p.names()[3]))
            assertEquals(0, p.standing().newer)
            s.instead = { _, _ -> null }
            p.assertNoFailedRun()
            // Another version of the server: nobody knows yet.
            s.moves(p)
            s.group = "g3"
            s.dataMs = 3_000L
            p.clock += 3_600_000L
            p.fetcher.checkVersions()
            assertEquals(4, p.standing().newer, "the block and the trunk's three")
            p.refresh()
            p.assertHolds("3")
            assertEquals(0, p.standing().newer)
        }
    }

    /** One tile that the map's view fetched meanwhile takes nothing from what is known of the block: older tiles do not come in its place later. */
    @Test
    fun aTileOfTheViewLeavesTheBlockItsVersion() {
        for (unknown in listOf(false, true)) {
            val s = server()
            val p = Phone(s)
            s.moves(p)
            if (unknown) s.unknown += p.names()[7] else { s.group = "g2"; s.dataMs = 2_000L }
            p.view(5)
            s.forget()
            assertEquals(0, p.refresh().fetched)
            p.assertAsked(emptyList(), 1, 0)
            p.assertHolds("2")
            assertEquals(if (unknown) BlockGroup("g1", 1_000L) else BlockGroup("g2", 2_000L), BlockGroup.of(p.block().meta), "unknown: $unknown")
            s.assertOlderIsNotFetched(p)
        }
    }

    /** What the view fetched is not what the listing speaks of: the block keeps the version it had. */
    @Test
    fun aTileOfTheViewThatWasNotListedIsNoneOfTheListedVersion() {
        val s = server()
        val p = Phone(s)
        s.moves(p, 5)
        p.view(5)
        val seen = s.tile(p.names()[5])
        s.changed.clear()
        s.group = "g2"
        s.dataMs = 2_000L
        s.forget()
        p.refresh()
        p.assertAsked(emptyList(), 1, 0)
        assertContentEquals(seen, p.store.content(p.block())!!.tiles.getValue(5).bytes)
        assertEquals(BlockGroup("g1", 1_000L), BlockGroup.of(p.block().meta))
    }

    /** All that a stopped pass lacked came by the view: nothing is asked, the listing neither. */
    @Test
    fun aBlockWhollyOnThePhoneKeepsItsVersion() {
        val s = server()
        val p = Phone(s)
        s.moves(p, 3, 60)
        s.group = "g2"
        s.dataMs = 2_000L
        s.before = { p.cancel() }
        assertEquals(Reconciler.Reason.CANCELLED, p.refresh().reason)
        s.before = {}
        assertEquals("1", p.block().meta.version.name)
        for (i in p.names().indices) p.view(i)
        s.forget()
        p.refresh()
        assertEquals(emptyList(), s.tiles.filter { it in p.names() })
        p.assertHolds("2")
        assertNotNull(BlockGroup.of(p.block().meta))
        s.assertOlderIsNotFetched(p)
    }

    private fun Server.assertOlderIsNotFetched(p: Phone) {
        moves(p, 3)
        group = "g0"
        dataMs = 999L
        unknown.clear()
        forget()
        val before = p.block().meta.raw
        p.refresh()
        p.assertAsked(emptyList(), 1, 0)
        assertEquals(before, p.block().meta.raw)
    }

    @Test
    fun withoutAVersionItIsKeptAndAskedForAtTheNextRefresh() {
        val s = server()
        val p = Phone(s)
        s.moves(p, 3)
        s.unknown += p.names()[7]
        s.group = null
        s.dataMs = null
        assertEquals(0, p.refresh().left)
        p.assertAsked(emptyList(), 1, 0)
        p.assertHolds("1", but = setOf(p.names()[3]))
        assertEquals(0, p.standing().newer)
        s.forget()
        s.group = "g2"
        p.refresh()
        p.assertAsked(listOf(p.names()[3], p.names()[7]), 1, 1)
        p.assertHolds("2")
    }

    @Test
    fun pendingIsAskedThreeTimesMoreAndThenKept() {
        val s = server()
        val p = Phone(s)
        s.moves(p, 3)
        s.pending = 100
        val end = p.refresh()
        p.assertAsked(emptyList(), 4, 0)
        assertEquals(listOf(p.key.let { "${it.z}/${it.x}/${it.y}" }), s.named, "only what is pending is asked for again")
        assertEquals(15_000L, p.waited)
        assertEquals(listOf(Reconciler.Reason.DONE, 0), listOf(end.reason, end.left))
        p.assertHolds("1", but = setOf(p.names()[3]))
        p.assertNoFailedRun()
        assertEquals(1, p.standing().newer, "the server may have it soon")

        s.pending = 2
        s.forget()
        p.refresh()
        p.assertAsked(listOf(p.names()[3]), 3, 1)
        p.assertHolds("2")
    }

    /** Whatever is no good answer: the refresh of today, no failed run, and one ask of the listing in the pass. */
    @Test
    fun withoutAGoodAnswerAllIsFetched() {
        fun json(text: String) = Reply(200, text.toByteArray())
        val foreign = { s: Server -> json("""{"layer": "osm", "depth": 14, "groups": [{"version": "g2", "dataMs": 1, "hashes": {"${s.named.last()}": "02a98a54574d7972ffa85563bcf82414"}, "unknown": [], "pending": []}]}""") }
        val bad = listOf<Pair<String, (Server) -> Reply>>(
            "an older server" to { _ -> Reply(404, "not found".toByteArray()) }, "500" to { _ -> Reply(500) }, "503" to { _ -> Reply(503) }, "429" to { _ -> Reply(429) },
            "a 429 that says to wait long" to { _ -> Reply(429, headers = mapOf("Retry-After" to "3600")) }, "no JSON" to { _ -> json("<html>sign in</html>") }, "nothing" to { _ -> json("") },
            "other JSON" to { _ -> json("{}") }, "a list" to { _ -> json("[1]") }, "another layer" to { _ -> json("""{"layer": "dem", "depth": 14, "groups": []}""") }, "another hash" to foreign,
            "a redirect" to { _ -> Reply(302, headers = mapOf("Location" to "http://127.0.0.1:1/")) }, "a timeout" to { _ -> Reply(200, delayMs = 3_000L) },
        )
        for ((what, answer) in bad) {
            val s = server()
            val p = Phone(s)
            s.moves(p, 3)
            s.instead = { _, _ -> answer(s) }
            val end = p.refresh()
            assertEquals(listOf(p.all, 1, 0), listOf(s.tiles.size, s.listings.size, s.blocks.size), what)
            assertEquals(listOf(Reconciler.Reason.DONE, 0, 0), listOf(end.reason, end.left, end.failed), what)
            p.assertHolds("2")
            p.assertNoFailedRun()
            assertNull(BlockGroup.of(p.block().meta), what)
        }
    }

    @Test
    fun aTooManyIsWaitedOutOnce() {
        val s = server()
        val p = Phone(s)
        s.moves(p, 3)
        s.instead = { n, _ -> if (n == 1) Reply(429, headers = mapOf("Retry-After" to "2")) else null }
        p.refresh()
        p.assertAsked(listOf(p.names()[3]), 2, 1)
        assertEquals(2_000L, p.waited)
        p.assertHolds("2")

        s.forget()
        s.moves(p, 3)
        s.instead = { _, _ -> Reply(429, headers = mapOf("Retry-After" to "2")) }
        p.refresh()
        assertEquals(listOf(p.all, 2, 0), listOf(s.tiles.size, s.listings.size, s.blocks.size))
        p.assertHolds("3")
    }

    @Test
    fun aStopEndsTheWaitOfATooMany() {
        for (method in listOf("POST", "GET")) {
            val s = server()
            val p = Phone(s)
            s.moves(p, 3)
            s.instead = { _, m -> if (m == method) Reply(429, headers = mapOf("Retry-After" to "10")) else null }
            p.waiting = { p.cancel() }
            assertEquals(Reconciler.Reason.CANCELLED, p.refresh().reason, method)
            assertEquals(250L, p.waited, method)
            p.assertAsked(emptyList(), 1, if (method == "GET") 1 else 0)
            p.assertHolds("1", but = setOf(p.names()[3]))
        }
    }

    /** An answer that fails in the middle of a pass takes nothing from what was heard before: of two blocks the one that is older at the server stays. */
    @Test
    fun aFailedAskLeavesWhatWasHeard() {
        for (olderIsFirst in listOf(false, true)) {
            val s = server()
            val p = Phone(s, wide = true)
            val (older, other) = listOf(p.key, p.key.copy(x = p.key.x + 1)).let { if (olderIsFirst) it else it.reversed() }
            s.moves(p)
            for (k in listOf(older, other)) s.changed[p.names(k)[3]] = "at 2"
            s.older += "${older.z}/${older.x}/${older.y}"
            s.instead = { _, method -> if (method == "GET") Reply(500) else null }
            p.refresh()
            assertEquals(listOf(1, 1), listOf(s.listings.size, s.blocks.size))
            assertEquals(p.names(other).sorted(), s.tiles.sorted(), "whole, and nothing of the other")
            assertEquals(listOf("1", "2"), listOf(older, other).map { k -> p.store.files(k).single { !it.staged }.meta.version.name })
            assertEquals(0, p.standing().newer)
        }
    }

    /** One newer tile of the view does not make a whole block of elevation young again. */
    @Test
    fun elevationThatIsUnchangedKeepsItsDate() {
        val s = server()
        val p = Phone(s, dem = true)
        s.moves(p)
        s.unknown += p.names()[7]
        val before = p.block().fetchedAtMs
        p.view(5)
        s.forget()
        p.refresh()
        p.assertAsked(emptyList(), 2, 0)
        p.assertHolds("2")
        assertEquals(before + 1, p.block().fetchedAtMs)
    }

    @Test
    fun aBadAnswerForTheTilesOfABlockFetchesItWhole() {
        val s = server()
        val p = Phone(s)
        s.moves(p, 3)
        s.instead = { _, method -> if (method == "GET") Reply(500) else null }
        p.refresh()
        assertEquals(listOf(1, 1), listOf(s.listings.size, s.blocks.size))
        assertTrue(s.tiles.containsAll(p.names()), "the block whole")
        p.assertHolds("2")
        p.assertNoFailedRun()
    }

    /** As one from an app before this, or of a time when the server could not be asked. */
    @Test
    fun aBlockWithoutAVersionOfItsOwnIsLookedAtOnce() {
        val s = server()
        s.instead = { _, _ -> Reply(404) }
        val p = Phone(s)
        assertNull(BlockGroup.of(p.block().meta))
        s.instead = { _, _ -> null }
        s.moves(p)
        s.unknown += listOf(p.names()[7], p.names()[8])
        p.refresh()
        p.assertAsked(listOf(p.names()[7], p.names()[8]), 1, 1)
        p.assertHolds("2")
        s.forget()
        s.moves(p)
        p.refresh()
        p.assertAsked(emptyList(), 1, 0)
        p.assertHolds("3")
    }

    @Test
    fun aBlockThatIsWorthMoreThanTheServersIsNotAskedFor() {
        val s = server()
        s.schema = "public"
        val p = Phone(s)
        val tiles = p.names().withIndex().associate { (i, n) -> i to BlockTile(s.tile(n), MapSchema.OUTDOORS) }
        p.store.commit(BlockContent(p.key, BlockMeta.of("other/osm", BlockVersion("1")), p.clock, tiles))
        s.moves(p, 3)
        p.refresh()
        p.assertAsked(emptyList(), 1, 0)
        assertEquals(3, s.named.size, "only the trunk is asked for: ${s.named}")
        assertEquals(2, p.store.files(p.key).size)
    }

    @Test
    fun aServerThatMovesOnInTheMiddleIsFollowedWhole() {
        val s = server()
        val p = Phone(s)
        s.moves(p, 3, 60)
        s.before = { if (it == 1) s.moves(p, 5) }
        p.refresh()
        p.assertHolds("3")
        assertTrue(s.tiles.containsAll(p.names()), "nothing says that what was equal at 2 is so at 3")
    }

    @Test
    fun aListedTileThatIsNotGivenLeavesTheBlock() {
        for (empty in listOf(false, true)) {
            val s = server()
            val p = Phone(s)
            s.moves(p, 3, 9)
            s.denied += p.names()[9]
            s.deniedAsEmpty = empty
            val end = p.refresh()
            val b = p.block()
            assertEquals("1", b.meta.version.name, "empty: $empty")
            assertTrue(p.store.content(b)!!.tiles.values.all { it.bytes!!.isNotEmpty() }, "all that it had, empty: $empty")
            assertEquals(1, end.left, "it is still to come, empty: $empty")
        }
    }

    @Test
    fun elevationIsFetchedWholeOnceItIsOldAndNobodyCanSay() {
        val s = server()
        val p = Phone(s, dem = true)
        assertEquals(21, p.deep)
        s.moves(p)
        s.unknown += p.names()[7]
        p.refresh()
        p.assertAsked(emptyList(), 2, 0) // a layer each
        p.assertHolds("2")
        p.clock += 366L * 24 * 3600 * 1000
        s.moves(p)
        s.forget()
        p.refresh()
        p.assertAsked(p.names(), 2, 0)
        p.assertHolds("3")
    }

    /** At every step of the store a copy of its folder, as a kill leaves it, has the block whole: as it was, or as it is to be. */
    @Test
    fun aKillAtAnyStepLeavesAWholeBlock() {
        val s = server()
        val p = Phone(s)
        val old = p.names().map(s::tile)
        s.moves(p, 3, 60)
        val new = p.names().map(s::tile)
        val copies = ArrayList<File>()
        fun freeze() { copies += File(dir, "k${copies.size}").also { File(p.at, "blocks").copyRecursively(it) } }
        s.before = { freeze() }
        p.hook = { freeze() }
        p.refresh()
        p.hook = {}
        p.assertHolds("2")
        assertTrue(copies.size > 5, "${copies.size}")
        for ((n, at) in copies.withIndex()) BlockStore(at, clock = { BlockClock(p.clock, BlockClock.WRITTEN_MS) }).use { store ->
            val files = store.files(p.key).filter { !it.staged }
            assertTrue(files.isNotEmpty(), "step $n")
            for (f in files) {
                val tiles = assertNotNull(store.content(f), "step $n").tiles
                val want = if (f.meta.version.name == "1") old else new
                for ((i, w) in want.withIndex()) assertContentEquals(w, tiles.getValue(i).bytes, "step $n, tile $i of ${f.meta.version.name}")
            }
        }
    }

    // ---- The parts ----

    private fun of(version: String?, dataMs: Long?, hash: Int? = null, pending: Boolean = false) = BlockListing.Of(BlockGroup(version, dataMs), hash?.let(::h), pending)
    private fun h(n: Int, first: Int = TileHash.VERSION) = ByteArray(16) { if (it == 0) first.toByte() else n.toByte() }

    @Test
    fun eachRuleByItself() {
        val stored = BlockGroup("a", 10L)
        fun rule(l: BlockListing.Of, s: BlockGroup? = stored, old: Boolean = false, own: ByteArray? = h(1)) = Refresh.compare(l, s, old) { own }
        assertEquals(Refresh.SAME, rule(of("b", 20L, 1)))
        assertEquals(Refresh.SAME, rule(of("b", 5L, 1)), "the same tiles are no older")
        assertEquals(Refresh.TILES, rule(of("b", 20L, 2)))
        assertEquals(Refresh.KEEP, rule(of("b", 5L, 2)))
        assertEquals(Refresh.WHOLE, rule(of("b", 20L, 2), own = null))
        assertEquals(Refresh.WHOLE, rule(of("b", 20L, 2), own = h(2, first = 9)))
        assertEquals(Refresh.UNCHANGED, rule(of("a", 10L)))
        assertEquals(Refresh.WHOLE, rule(of("a", 10L), old = true))
        for (date in listOf(10L, 11L, null)) assertEquals(Refresh.TILES, rule(of("b", date)), "$date")
        assertEquals(Refresh.KEEP, rule(of("b", 9L)))
        assertEquals(Refresh.TILES, rule(of("b", 9L), s = null))
        assertEquals(Refresh.TILES, rule(of("b", 9L), s = BlockGroup("a", null)))
        assertEquals(Refresh.KEEP, rule(of(null, null)))
        assertEquals(Refresh.KEEP, rule(of("b", 20L, pending = true)))
    }

    @Test
    fun whatAListingLeavesOutOrNamesNewlyIsUnknown() {
        val keys = (1..4).map { BlockKey(BlockLayer.MAP, 11, it, 1) }
        val hex = "01" + "0a".repeat(15)
        val got = assertNotNull(
            BlockListing.read(
                BlockLayer.MAP, 14, keys,
                """{"layer":"osm","depth":14,"new":1,"groups":[{"version":"v","dataMs":null,"hashes":{"11/1/1":"$hex","11/9/9":"$hex"},"unknown":[],"pending":["11/2/1"],"moved":["11/3/1"],"note":"x"}],"retryAfterS":900}""".toByteArray(),
            ),
        )
        assertEquals(keys.toSet(), got.blocks.keys)
        assertContentEquals(h(10), got.blocks.getValue(keys[0]).hash)
        assertTrue(got.blocks.getValue(keys[1]).pending)
        for (k in keys.drop(2)) got.blocks.getValue(k).let { assertNull(it.hash); assertTrue(!it.pending) }
        assertEquals(listOf("v", null), keys.drop(2).map { got.blocks.getValue(it).group.version })
        assertEquals(BlockListing.MOST_RETRY_MS, got.retryAfterMs)
    }

    @Test
    fun aGroupIsKeptInTheRecordAndReadBack() {
        for (g in listOf(BlockGroup("v", 7L), BlockGroup("v", null))) assertEquals(g, BlockGroup.of(BlockMeta.parse(BlockMeta.of("d", record = g.record()).raw)))
        assertNull(BlockGroup.of(BlockMeta.of("d", record = BlockGroup(null, 7L).record())))
        assertNull(BlockGroup.of(BlockMeta.of("d", record = mapOf("group" to "else"))))
    }

    private companion object {
        private fun bytesOf(vararg b: Int) = ByteArray(b.size) { b[it].toByte() }
        val PNG_HEAD = bytesOf(0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a)
        val PNG_END = bytesOf(0, 0, 0, 0, 0x49, 0x45, 0x4e, 0x44, 0xae, 0x42, 0x60, 0x82)
    }
}
