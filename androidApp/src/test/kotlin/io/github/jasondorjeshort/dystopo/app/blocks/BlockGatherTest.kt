package io.github.jasondorjeshort.dystopo.app.blocks

import io.github.jasondorjeshort.dystopo.app.areas.CachedRows
import io.github.jasondorjeshort.dystopo.app.blocks.BlockGather.State
import io.github.jasondorjeshort.dystopo.app.online.BothStores
import io.github.jasondorjeshort.dystopo.app.online.Fetch
import io.github.jasondorjeshort.dystopo.app.online.LooseTiles
import io.github.jasondorjeshort.dystopo.app.online.SchemaMarks
import io.github.jasondorjeshort.dystopo.app.online.TileCache
import io.github.jasondorjeshort.dystopo.app.storage.ReplaceFile
import io.github.jasondorjeshort.dystopo.areas.AreaAsk
import io.github.jasondorjeshort.dystopo.areas.AreaOfInterest
import io.github.jasondorjeshort.dystopo.areas.AreaShape
import io.github.jasondorjeshort.dystopo.areas.BlockContent
import io.github.jasondorjeshort.dystopo.areas.BlockKey
import io.github.jasondorjeshort.dystopo.areas.BlockLayer
import io.github.jasondorjeshort.dystopo.areas.BlockMeta
import io.github.jasondorjeshort.dystopo.areas.BlockPick
import io.github.jasondorjeshort.dystopo.areas.BlockSet
import io.github.jasondorjeshort.dystopo.areas.BlockTile
import io.github.jasondorjeshort.dystopo.areas.BlockTiles
import io.github.jasondorjeshort.dystopo.areas.BlockVersion
import io.github.jasondorjeshort.dystopo.areas.BlockWant
import io.github.jasondorjeshort.dystopo.areas.Blocks
import io.github.jasondorjeshort.dystopo.areas.MapSchema
import io.github.jasondorjeshort.dystopo.geo.WebMercator
import io.github.jasondorjeshort.dystopo.mvt.Layer
import io.github.jasondorjeshort.dystopo.mvt.VectorTile
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** T572a: a block from its first tile to its file, stopped and failing at every step. Mount Rainier, public. */
class BlockGatherTest {
    private val dirs = ArrayList<File>()
    private val worlds = ArrayList<World>()

    @AfterTest
    fun cleanup() {
        worlds.forEach { it.store.close() }
        dirs.forEach { it.deleteRecursively() }
    }

    private val dem = BlockKey(BlockLayer.ELEVATION, 13, 1320, 2880)
    private val map = BlockKey(BlockLayer.MAP, 11, 330, 720)

    /** What the areas want over the z11 square of both blocks, to these depths. */
    private fun list(mapDepth: Int = 14, demDepth: Int = 15): BlockSet = Blocks.wanted(
        listOf(AreaAsk(AreaOfInterest(AreaShape.Box(WebMercator.xToLon(330.2, 11), WebMercator.yToLat(720.8, 11), WebMercator.xToLon(330.8, 11), WebMercator.yToLat(720.2, 11)), 8, 14), mapDepth, demDepth)),
    )

    /** One phone and one source. */
    private inner class World {
        val dir: File = Files.createTempDirectory("gather").toFile().also { dirs += it }
        val root = File(dir, "blocks")
        var onStep: (String, File) -> Unit = { _, _ -> }
        val cache = TileCache(File(dir, "tiles"), 1L shl 26)
        private val marks = object : SchemaMarks {
            override fun mark(tileKey: String, schema: MapSchema) {}
            override fun schemaOf(tileKey: String) = if ("/osm" in tileKey) MapSchema.OUTDOORS else null
        }
        private val loose = LooseTiles(cache, { CachedRows().also { r -> cache.forEachKey { r.add(it) } } }) { marks }
        val store = BlockStore(
            root,
            rename = { from, to -> onStep("RENAME", from); ReplaceFile.atomicRename(from, to); onStep("RENAMED", to) },
            syncFolder = { onStep("FOLDER_SYNC", it) },
            step = { s, f -> onStep(s.name, f) },
        )
        val held = BothStores(store, loose)

        var wanted: BlockSet? = list()
        @Volatile var version = "v1"
        var schema = MapSchema.OUTDOORS
        val asked = CopyOnWriteArrayList<BlockGather.Tile>()
        val none: MutableSet<Triple<Int, Int, Int>> = ConcurrentHashMap.newKeySet()
        val failing: MutableSet<Triple<Int, Int, Int>> = ConcurrentHashMap.newKeySet()

        /** Before the answer to a tile. */
        var onAsk: (BlockGather.Tile) -> Unit = {}
        var dropLoose: (List<String>) -> Unit = { l -> l.forEach { cache.remove(it) } }
        var room = 1L shl 40

        var takes: (BlockGather.Tile, BlockTile) -> Boolean = { _, _ -> true }

        /** The source's bytes for a tile, taken as a download takes them ([asTile]). */
        var body: ((BlockGather.Tile) -> ByteArray)? = null
        var before: (BlockKey) -> Unit = {}

        fun copyOf(layer: BlockLayer) = "s/${layer.route}" + if (version.isEmpty()) "" else "@$version"

        fun gather() = BlockGather(
            store, held, { BlockGather.Wanted(wanted) }, { copyOf(it) },
            fetch = { tiles, answer -> for (t in tiles) if (!answer(t, answerTo(t))) break },
            dropLoose = { dropLoose(it) }, room = { room }, now = { 5_000 }, takes = { t, b -> takes(t, b) }, before = { before(it) },
        )

        private fun answerTo(t: BlockGather.Tile): Fetch {
            asked += t
            onAsk(t)
            body?.let { return asTile(t.key.layer, Fetch.Hit(it(t), cached = false, source = "s", copy = copyOf(t.key.layer), schema = schema.takeIf { t.key.layer == BlockLayer.MAP })) }
            val at = Triple(t.z, t.x, t.y)
            val copy = copyOf(t.key.layer)
            return when (at) {
                in failing -> Fetch.Unavailable("no answer")
                in none -> Fetch.Missing
                else -> Fetch.Hit(bytes(copy, t.z, t.x, t.y), cached = false, source = "s", copy = copy, schema = schema.takeIf { t.key.layer == BlockLayer.MAP })
            }
        }

        fun putLoose(copy: String, tiles: List<Triple<Int, Int, Int>>) = tiles.forEach { (z, x, y) -> cache.put(name(copy, z, x, y), bytes(copy, z, x, y)) }

        /** Every tile that another start of the app would find, read from the disk as it is now. */
        fun restart(): Map<String, ByteArray?> {
            val copy = Files.createTempDirectory("gather-restart").toFile()
            try {
                val at = File(copy, "blocks")
                if (root.exists()) root.copyRecursively(at)
                return BlockStore(at).use { s ->
                    val both = BothStores(s, loose)
                    val keys = ArrayList<String>()
                    both.forEachKey(listOf("s/osm", "s/dem")) { keys += it }
                    keys.associateWith { k -> k.split('/').let { p -> both.tile("${p[0]}/${p[1]}", p[2].toInt(), p[3].toInt(), p[4].substringBefore('.').toInt(), k.substringAfterLast('.')) } }
                        .filterValues { it != null }.mapValues { it.value!!.bytes }
                }
            } finally {
                copy.deleteRecursively()
            }
        }
    }

    private fun world(set: World.() -> Unit = {}) = World().also { worlds += it }.also(set)

    private fun name(copy: String, z: Int, x: Int, y: Int) = "$copy/$z/$x/$y.${if ("/dem" in copy) "png" else "pbf"}"
    private fun bytes(copy: String, z: Int, x: Int, y: Int) = "tile ${name(copy, z, x, y)}".toByteArray()
    private fun tiles(key: BlockKey, depth: Int = key.deepest) = ArrayList<Triple<Int, Int, Int>>().also { l -> BlockTiles.forEach(key, depth) { z, x, y -> l += Triple(z, x, y) } }
    private fun want(key: BlockKey, depth: Int = key.deepest) = BlockWant(key, BlockTiles.whole(key, depth))
    private fun content(key: BlockKey, meta: BlockMeta, tiles: List<Triple<Int, Int, Int>>, at: Long = 10, rank: Int? = if (key.layer == BlockLayer.MAP) null else 15) = BlockContent(
        key, meta, at, tiles.associate { (z, x, y) -> BlockTiles.index(key, z, x, y) to BlockTile(bytes("${meta.dataset}@${meta.version.name}", z, x, y), if (key.layer == BlockLayer.MAP) MapSchema.OUTDOORS else MapSchema.UNKNOWN) }, rank,
    )

    private fun World.whole(key: BlockKey, copy: String, depth: Int = key.deepest) {
        val there = restart()
        for ((z, x, y) in tiles(key, depth)) assertContentEquals(bytes(copy, z, x, y), there[name(copy, z, x, y)], "$copy $z/$x/$y")
    }

    @Test
    fun aBlockIsFilledFromThePhoneAndTheRestIsFetched() {
        for (key in listOf(dem, map)) {
            val w = world()
            val copy = "s/${key.layer.route}@v1"
            val all = tiles(key)
            w.putLoose(copy, all.take(4))
            w.store.stage(content(key, BlockGather.metaOf(copy), all.subList(4, 9)))
            w.none += all.last()
            val end = w.gather().gather(want(key))
            assertEquals(State.COMMITTED, end.state, end.why)
            assertEquals(all.drop(9), w.asked.map { Triple(it.z, it.x, it.y) })
            assertEquals(all.size - 10, end.fetched)
            assertFalse(end.looseLeft)
            assertEquals(0, w.cache.size, "the loose ones went")
            assertEquals(emptyList(), w.store.staged(key))
            assertEquals(listOf(key.deepest), w.store.copies(key).map { it.copy.depth })
            val there = w.restart()
            for ((z, x, y) in all.dropLast(1)) assertContentEquals(bytes(copy, z, x, y), there[name(copy, z, x, y)])
            assertTrue(name(copy, all.last().first, all.last().second, all.last().third) in there, "that the source has none is held too")
            assertEquals(State.HELD, w.gather().gather(want(key)).state)
        }
        // A trunk tile is a block of one.
        val z9 = BlockKey(BlockLayer.MAP, 9, 82, 180)
        val w = world()
        assertEquals(State.COMMITTED, w.gather().gather(want(z9)).state)
        w.whole(z9, "s/osm@v1")
    }

    /**
     * The line this rests on: at every moment each fetched tile is in a store that a restart reads, but for the open blocks'. A block
     * is made of loose tiles, staged ones and fetched ones, over a saved one of an older version; each step fails once, at its first,
     * second and third time, and before each step and after the end the disk is read as another start would read it.
     */
    @Test
    fun whateverStepFailsEachTileIsInAStoreThatARestartReads() {
        for (key in listOf(dem, map)) for (failing in listOf("WRITE", "SYNC", "RENAME", "RENAMED", "FOLDER_SYNC", "READ_BACK", "DELETE")) for (nth in 1..3) {
            val what = "$key, $failing number $nth"
            val copy = "s/${key.layer.route}@v1"
            val old = "s/${key.layer.route}@v0"
            val all = tiles(key)
            val w = world()
            w.store.commit(content(key, BlockGather.metaOf(old), all))
            w.store.stage(content(key, BlockGather.metaOf(copy), all.subList(3, 8)))
            w.putLoose(copy, all.take(3))
            val before = all.take(8).map { (z, x, y) -> name(copy, z, x, y) }
            fun check(at: String) {
                val there = w.restart()
                for (k in before) assertNotNull(there[k], "$what: $k is lost $at")
                fun has(c: String) = all.all { (z, x, y) -> there[name(c, z, x, y)] != null }
                assertTrue(has(old) || has(copy), "$what: neither version is whole $at")
            }
            var n = 0
            w.onStep = { step, file ->
                check("before $step")
                if (step == failing && ++n == nth) {
                    if (step == "WRITE") file.writeBytes(file.readBytes().let { it.copyOf(it.size / 2) })
                    // After the rename the bytes on the disk are not those written; at any other step the disk says no.
                    if (step == "RENAMED") file.writeBytes(file.readBytes().also { it[it.size - 1] = (it[it.size - 1] + 1).toByte() }) else throw IOException("$step fails")
                }
            }
            val end = w.gather().gather(want(key))
            w.onStep = { _, _ -> }
            assertTrue(end.state == State.COMMITTED || end.state == State.STAGED, "$what: ${end.state} ${end.why}")
            check("at the end")
            val there = w.restart()
            for ((z, x, y) in all) assertContentEquals(bytes(copy, z, x, y), there[name(copy, z, x, y)], "$what: fetched and lost")
            // Another run completes it and asks the source nothing.
            w.asked.clear()
            val again = w.gather().gather(want(key))
            assertTrue(again.state == State.COMMITTED || again.state == State.HELD, "$what: then ${again.state} ${again.why}")
            assertEquals(emptyList(), w.asked.toList(), what)
            assertEquals(key.deepest, w.store.copies(key).first { it.copyName == copy }.copy.depth, what)
            w.whole(key, copy)
        }
    }

    @Test
    fun aDiskThatNeverWritesLosesNothingThatWasThere() {
        for (failing in listOf("WRITE", "SYNC", "RENAME", "READ_BACK")) {
            val w = world()
            w.putLoose("s/dem@v1", tiles(dem).take(5))
            w.onStep = { step, _ -> if (step == failing) throw IOException("$step fails") }
            val end = w.gather().gather(want(dem))
            assertEquals(State.FAILED, end.state, failing)
            assertNotNull(end.why)
            assertTrue(end.looseLeft)
            w.onStep = { _, _ -> }
            assertEquals(tiles(dem).take(5).map { (z, x, y) -> name("s/dem@v1", z, x, y) }.toSet(), w.restart().keys, failing)
        }
    }

    @Test
    fun aStopStagesWhatIsOpen() {
        val w = world()
        val g = w.gather()
        w.onAsk = { if (w.asked.size == 6) g.stop() }
        val end = g.gather(want(dem))
        assertEquals(listOf<Any?>(State.STAGED, 6, 0), listOf(end.state, end.fetched, g.open))
        g.awaitClosed()
        assertEquals(6, w.restart().size, "the one under way when it stopped too")
        assertEquals(State.STOPPED, g.gather(want(map)).state)
        w.onAsk = {}
        w.asked.clear()
        assertEquals(State.COMMITTED, w.gather().gather(want(dem)).state)
        assertEquals(15, w.asked.size)
        // A fetch that throws stages too.
        val x = world()
        x.onAsk = { if (x.asked.size == 4) throw IllegalStateException("stopped") }
        assertTrue(runCatching { x.gather().gather(want(dem)) }.exceptionOrNull() is IllegalStateException)
        assertEquals(3, x.restart().size)
    }

    @Test
    fun aKillTakesAtMostTheOpenBlocks() {
        val w = world()
        val keys = (0..4).map { BlockKey(BlockLayer.ELEVATION, 13, 1320 + it % 4, 2880 + it / 4) }
        assertEquals(State.COMMITTED, w.gather().gather(want(keys[4])).state)
        val go = CountDownLatch(1)
        w.onAsk = { go.await(30, TimeUnit.SECONDS) }
        w.asked.clear()
        val g = w.gather()
        val ends = ConcurrentHashMap<BlockKey, State>()
        val threads = keys.take(4).map { k -> thread { ends[k] = g.gather(want(k)).state } }
        val until = System.nanoTime() + 20_000_000_000
        while (w.asked.size < BlockGather.MAX_OPEN && System.nanoTime() < until) Thread.sleep(5)
        Thread.sleep(100)
        assertEquals(BlockGather.MAX_OPEN, g.open, "the fourth waits")
        assertEquals(BlockGather.MAX_OPEN, w.asked.map { it.key }.toSet().size)
        assertEquals(21, w.restart().size, "what was saved is there; the open ones are not")
        go.countDown()
        threads.forEach { it.join(30_000) }
        assertEquals(keys.take(4).associateWith { State.COMMITTED }, ends.toMap())
        assertEquals(5 * 21, w.restart().size)
    }

    @Test
    fun aKillBeforeTheLooseOnesGo() {
        val w = world()
        w.putLoose("s/dem@v1", tiles(dem).take(5))
        w.dropLoose = { throw IllegalStateException("killed") }
        val end = w.gather().gather(want(dem))
        assertEquals(State.COMMITTED, end.state)
        assertTrue(end.looseLeft, "so the area is not in blocks alone")
        assertEquals(5, w.cache.size)
        w.whole(dem, "s/dem@v1")
        w.asked.clear()
        // The next run finds the block and both copies: the loose ones go, once the block's name is known to be on the disk.
        w.dropLoose = { l -> l.forEach { w.cache.remove(it) } }
        w.onStep = { step, _ -> if (step == "FOLDER_SYNC") throw IOException("no sync") }
        w.gather().gather(want(dem)).let { assertEquals(listOf<Any>(State.HELD, true, 5), listOf(it.state, it.looseLeft, w.cache.size)) }
        w.onStep = { _, _ -> }
        w.gather().gather(want(dem)).let { assertEquals(listOf<Any>(State.HELD, false, 0), listOf(it.state, it.looseLeft, w.cache.size)) }
        assertEquals(emptyList(), w.asked.toList())
        w.whole(dem, "s/dem@v1")
    }

    /** Beside a saved block only the loose copies with the same bytes go, with a version or without. */
    @Test
    fun aLooseCopyThatDiffersFromTheBlocksStays() = listOf("" to "s/dem", "v1" to "s/dem@v1").forEach { (v, copy) ->
        val w = world { version = v }
        val c = content(dem, BlockGather.metaOf(copy), tiles(dem))
        w.store.commit(c)
        for ((z, x, y) in tiles(dem).take(5)) w.cache.put(name(copy, z, x, y), c.tiles.getValue(BlockTiles.index(dem, z, x, y)).bytes!!)
        val newer = tiles(dem)[2].let { (z, x, y) -> name(copy, z, x, y) }
        w.cache.put(newer, byteArrayOf(1, 2, 3))
        val end = w.gather().gather(want(dem))
        assertEquals(listOf<Any>(State.HELD, true), listOf(end.state, end.looseLeft))
        assertEquals(listOf(newer), ArrayList<String>().also { l -> w.cache.forEachKey { l += it } }.toList())
        assertEquals(emptyList(), w.asked.toList())
    }

    @Test
    fun withoutAFolderSyncNoLooseTileGoes() {
        val w = world()
        val old = w.store.commit(content(dem, BlockGather.metaOf("s/dem@v0"), tiles(dem)))
        w.store.stage(content(dem, BlockGather.metaOf("s/dem@v1"), tiles(dem).subList(5, 7)))
        w.putLoose("s/dem@v1", tiles(dem).take(5))
        w.onStep = { step, _ -> if (step == "FOLDER_SYNC") throw IOException("no sync") }
        val end = w.gather().gather(want(dem))
        assertEquals(State.COMMITTED, end.state)
        assertTrue(end.looseLeft)
        assertEquals(5, w.cache.size)
        assertEquals(1, w.store.staged(dem).size)
        assertTrue(w.store.copies(dem).any { it.id == old.id })
        // The power goes, and with it the new name.
        assertTrue(File(w.root, end.held!!.id).delete())
        val there = w.restart()
        for ((z, x, y) in tiles(dem).take(7)) assertNotNull(there[name("s/dem@v1", z, x, y)])
        for ((z, x, y) in tiles(dem)) assertNotNull(there[name("s/dem@v0", z, x, y)])
    }

    @Test
    fun aBlockThatDoesNotReadBackKeepsTheLooseOnes() {
        val w = world()
        w.putLoose("s/dem@v1", tiles(dem).take(5))
        w.onStep = { step, f -> if (step == "RENAMED") f.writeBytes(f.readBytes().also { it[it.size - 1] = (it[it.size - 1] + 1).toByte() }) }
        val end = w.gather().gather(want(dem))
        assertEquals(State.FAILED, end.state)
        assertTrue(end.looseLeft)
        assertEquals(5, w.cache.size)
        assertEquals(emptyList(), w.store.copies(dem).map { it.id } + w.store.staged(dem).map { it.id }, "no such file is held")
    }

    @Test
    fun aFullDiskStagesAndStops() {
        val w = world()
        val g = w.gather()
        var other: BlockGather.End? = null
        w.onAsk = {
            if (w.asked.size == 3) {
                w.room = BlockGather.MIN_ROOM - 1
                thread { other = g.gather(want(map)) }.join(30_000)
            }
        }
        val end = g.gather(want(dem))
        assertEquals(State.FULL, other?.state)
        assertEquals(State.STAGED, end.state)
        assertTrue(g.full)
        assertEquals(3, w.restart().size)
        assertEquals(State.FULL, g.gather(want(map)).state)
        assertEquals(3, w.asked.size, "nothing is asked for that has no room")
        // There is room again.
        w.room = 1L shl 40
        w.onAsk = {}
        assertEquals(State.COMMITTED, w.gather().gather(want(dem)).state)
        assertEquals(21, w.asked.size)
    }

    @Test
    fun anUnreadableListCommitsNothing() {
        val w = world { wanted = null }
        w.store.commit(content(dem, BlockGather.metaOf("s/dem@v0"), tiles(dem)))
        assertEquals(State.STAGED, w.gather().gather(want(dem)).state)
        assertEquals(42, w.restart().size, "the older one stays")
        w.wanted = list()
        w.asked.clear()
        assertEquals(State.COMMITTED, w.gather().gather(want(dem)).state)
        assertEquals(emptyList(), w.asked.toList())
        assertEquals(21, w.restart().size)
    }

    @Test
    fun whatNoAreaWantsAnyMoreIsNotKept() {
        // Removed while it came, while it was written, and while it was staged.
        val came = world()
        came.onAsk = { came.wanted = BlockSet.EMPTY }
        assertEquals(State.DROPPED, came.gather().gather(want(dem)).state)
        assertEquals(emptyMap(), came.restart())
        val written = world()
        written.putLoose("s/dem@v1", tiles(dem).take(2))
        written.onStep = { step, _ -> if (step == "WRITE") written.wanted = BlockSet.EMPTY }
        assertEquals(State.DROPPED, written.gather().gather(want(dem)).state)
        assertEquals(2, written.restart().size, "the loose ones are the cache's to evict")
        val staged = world()
        staged.failing += tiles(dem).last()
        staged.onStep = { step, _ -> if (step == "WRITE") staged.wanted = BlockSet.EMPTY }
        assertEquals(State.DROPPED, staged.gather().gather(want(dem)).state)
        assertEquals(emptyMap(), staged.restart())
    }

    @Test
    fun aLowerRankOfTheSameSourceReplaces() {
        // Less detail cut the older block to z13 and it kept its rank of 15; the new one has 13.
        val w = world { wanted = list(demDepth = 13) }
        w.store.commit(content(dem, BlockGather.metaOf("s/dem@v0"), tiles(dem, 13), rank = 15))
        assertEquals(State.COMMITTED, w.gather().gather(want(dem, 13)).state)
        assertEquals(listOf("s/dem@v1" to 13), w.store.copies(dem).map { it.copyName to it.copy.rank })
        // A server that lost its own map gives the public one.
        val m = world { schema = MapSchema.PUBLIC }
        m.store.commit(content(map, BlockGather.metaOf("s/osm@v0"), tiles(map)))
        assertEquals(State.COMMITTED, m.gather().gather(want(map)).state)
        assertEquals(listOf("s/osm@v1" to BlockPick.RANK_PUBLIC), m.store.copies(map).map { it.copyName to it.copy.rank })
    }

    @Test
    fun anOlderDateOfTheSameSourceReplaces() {
        val w = world()
        w.store.commit(content(dem, BlockMeta.of("s/dem", BlockVersion("v0", 9_000_000_000_000)), tiles(dem), at = 9_000_000_000_000))
        assertEquals(State.COMMITTED, w.gather().gather(want(dem)).state)
        assertEquals(listOf("s/dem@v1"), w.store.copies(dem).map { it.copyName })
        // Another source's stays.
        val x = world()
        x.store.commit(content(dem, BlockGather.metaOf("t/dem@v9"), tiles(dem)))
        assertEquals(State.COMMITTED, x.gather().gather(want(dem)).state)
        assertEquals(setOf("s/dem@v1", "t/dem@v9"), x.store.copies(dem).map { it.copyName }.toSet())
    }

    @Test
    fun theShallowerAreaStagesAndFetchesNoMore() {
        val w = world()
        assertEquals(State.STAGED, w.gather().gather(want(dem, 14)).state, "another area wants it to z15")
        assertEquals(5, w.asked.size)
        assertEquals(State.STAGED, w.gather().gather(want(dem, 14)).state)
        assertEquals(5, w.asked.size)
        assertEquals(State.COMMITTED, w.gather().gather(want(dem)).state)
        assertEquals(21, w.asked.size)
        // The deeper area went: what was kept aside is saved with no request.
        val x = world()
        x.gather().gather(want(dem, 14))
        x.wanted = list(demDepth = 14)
        assertEquals(State.COMMITTED, x.gather().gather(want(dem, 14)).state)
        assertEquals(5, x.asked.size)
        assertEquals(listOf(14), x.store.copies(dem).map { it.copy.depth })
    }

    @Test
    fun wholeLevelsAreSavedAndTheRestIsKeptAside() {
        val w = world { wanted = list(demDepth = 14) }
        val some = tiles(dem).filter { it.first == 15 }.take(3)
        w.putLoose("s/dem@v1", some.take(1))
        val want = BlockWant(dem, some.fold(BlockTiles.whole(dem, 14)) { t, (z, x, y) -> t.plus(BlockTiles.index(dem, z, x, y)) })
        assertEquals(State.COMMITTED, w.gather().gather(want).state)
        assertEquals(listOf(14), w.store.copies(dem).map { it.copy.depth })
        assertEquals(8, w.restart().size)
        assertEquals(0, w.cache.size)
        w.asked.clear()
        val files = w.store.all().map { it.id }
        assertEquals(State.HELD, w.gather().gather(want).state)
        assertEquals(files, w.store.all().map { it.id }, "nothing is written again")
        assertEquals(emptyList(), w.asked.toList())
        assertEquals(8, w.restart().size)
    }

    @Test
    fun aFailedTileLeavesNoBlockOpen() {
        val w = world()
        w.failing += tiles(dem)[7]
        val g = w.gather()
        val end = g.gather(want(dem))
        assertEquals(listOf<Any?>(State.STAGED, 20, 1, "no answer", 0), listOf(end.state, end.fetched, end.failed, end.why, g.open))
        assertEquals(20, w.restart().size)
        w.failing.clear()
        w.asked.clear()
        assertEquals(State.COMMITTED, g.gather(want(dem)).state)
        assertEquals(listOf(tiles(dem)[7]), w.asked.map { Triple(it.z, it.x, it.y) })
    }

    @Test
    fun aNewerCommitFreesOlderStagedTiles() {
        val w = world()
        w.store.stage(content(dem, BlockGather.metaOf("s/dem@v0"), tiles(dem).take(9)))
        w.store.stage(content(dem, BlockGather.metaOf("t/dem@v0"), tiles(dem).take(2)))
        assertEquals(State.COMMITTED, w.gather().gather(want(dem)).state)
        assertEquals(21, w.asked.size)
        assertEquals(listOf("t/dem@v0"), w.store.staged(dem).map { it.copyName }, "another source's are not its to free")
    }

    /** An area cut inside this block has its deeper tiles kept aside and nowhere else: another version's commit is no reason to take them. */
    @Test
    fun aCommitAtAnotherVersionKeepsTilesItDoesNotHold() {
        val lost = ArrayList<String>()
        for (key in listOf(dem, map)) for (version in listOf("v0", "v2")) {
            val copy = "s/${key.layer.route}@$version"
            val top = key.deepest - 1
            val deep = tiles(key).filter { it.first == key.deepest }.take(6)
            val w = world { wanted = list(mapDepth = 13, demDepth = 14) }
            w.store.stage(content(key, BlockGather.metaOf(copy), deep + tiles(key, top).take(2)))
            assertEquals(State.COMMITTED, w.gather().gather(want(key, top)).state)
            val there = w.restart()
            deep.filter { (z, x, y) -> there[name(copy, z, x, y)] == null }.mapTo(lost) { "$copy $it" }
            // Once each of its tiles is in the new block or kept aside at the new version, it goes.
            val x = world { wanted = list(mapDepth = 13, demDepth = 14) }
            x.store.stage(content(key, BlockGather.metaOf(copy), deep + tiles(key, top).take(2)))
            val all = BlockWant(key, deep.fold(BlockTiles.whole(key, top)) { t, (z, tx, ty) -> t.plus(BlockTiles.index(key, z, tx, ty)) })
            assertEquals(State.COMMITTED, x.gather().gather(all).state)
            assertEquals(listOf("s/${key.layer.route}@v1"), x.store.staged(key).map { it.copyName })
            assertEquals(6, x.store.staged(key).single().let { x.store.tilesOf(it).count })
        }
        assertEquals(emptyList(), lost.toList())
    }

    private val png = byteArrayOf(0x89.toByte(), 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a, 1, 2, 3, 0, 0, 0, 0, 0x49, 0x45, 0x4e, 0x44, 0xae.toByte(), 0x42, 0x60, 0x82.toByte())
    private val mvt = VectorTile(listOf(Layer("water", emptyList()), Layer("transportation", emptyList()))).encode()
    private val page = "<!DOCTYPE html><html><head><title>Sign in</title></head><body>Sign in to this network</body></html>".toByteArray()

    /** A page in place of a tile, or a tile cut short, says nothing of what the source has. */
    @Test
    fun anAnswerThatIsNoTileIsAFailure() {
        val taken = ArrayList<String>()
        for (key in listOf(dem, map)) for ((what, bad) in listOf("a page" to page, "a part" to (if (key == dem) png else mvt).let { it.copyOf(it.size - 3) })) {
            val good = if (key == dem) png else mvt
            val at = tiles(key)[7]
            val w = world { body = { t -> if (Triple(t.z, t.x, t.y) == at) bad else good } }
            val end = w.gather().gather(want(key))
            val copy = "s/${key.layer.route}@v1"
            if (listOf<Any>(end.state, end.failed) != listOf<Any>(State.STAGED, 1) || w.held.has(copy, at.first, at.second, at.third, key.layer.ext)) taken += "$copy, $what: ${end.state}, ${end.failed} failed"
            w.asked.clear()
            w.body = { good }
            w.gather().gather(want(key))
            if (w.asked.map { Triple(it.z, it.x, it.y) } != listOf(at)) taken += "$copy, $what: not asked for again"
        }
        assertEquals(emptyList(), taken.toList())
    }

    @Test
    fun aTileIsToldFromItsFirstByteToItsLast() {
        assertTrue(isTile(BlockLayer.ELEVATION, png))
        assertTrue(isTile(BlockLayer.ELEVATION, png + byteArrayOf(0, 1, 2)), "what follows the end of a picture is no part of it")
        for (bad in listOf(page, mvt, ByteArray(0), png.copyOf(8), png.copyOf(png.size - 1), png.copyOfRange(1, png.size), png.copyOf(png.size - 1) + byteArrayOf(0, 1, 2))) assertFalse(isTile(BlockLayer.ELEVATION, bad), "${bad.size}")
        assertTrue(isTile(BlockLayer.MAP, mvt))
        assertTrue(isTile(BlockLayer.MAP, ByteArray(0)), "open sea")
        assertTrue(isTile(BlockLayer.MAP, byteArrayOf(0x1f, 0x8b.toByte(), 8, 0)), "packed")
        for (bad in listOf(page, png, "{\"error\": \"busy\"}".toByteArray(), "Not found".toByteArray(), mvt.copyOf(mvt.size - 1), byteArrayOf(0x1a), byteArrayOf(0x1a, 5, 1))) assertFalse(isTile(BlockLayer.MAP, bad), "${bad.size}")
    }

    @Test
    fun aSourceThatMovesOnStartsTheBlockAgain() {
        val w = world()
        w.onAsk = { if (w.asked.size == 8) w.version = "v2" }
        val end = w.gather().gather(want(dem))
        assertEquals(State.COMMITTED, end.state)
        assertEquals(21 + 7, w.asked.size, "the first tile of the new version is not asked again")
        assertEquals(listOf("s/dem@v2"), w.store.copies(dem).map { it.copyName })
        assertEquals(emptyList(), w.store.staged(dem))
        w.whole(dem, "s/dem@v2")
        // One that moves on again and again is left, with everything that came kept.
        val x = world()
        x.onAsk = { x.version = "v${x.asked.size / 4}" }
        val left = x.gather().gather(want(dem))
        assertEquals(State.STAGED, left.state)
        assertNotEquals(0, left.fetched)
        assertEquals(left.fetched, x.restart().size)
        assertNull(x.store.copies(dem).firstOrNull())
    }

    /** T578b: a route's piece is of the tiles there are now: that is noted before a file with others is written, saved or aside. */
    @Test
    fun whatTheTilesGaveIsNotedBeforeTheyChange() {
        val order = ArrayList<String>()
        val w = world { before = { order += "noted $it" }; store.onChange = { order += "changed ${it.key}" } }
        w.gather().gather(want(dem))
        w.failing += Triple(14, 2640, 5760)
        w.gather().gather(want(map))
        assertEquals(listOf("noted $dem", "changed $dem", "noted $map", "changed $map"), order.distinct())
    }

    /** T573a: the plan looks at each file for itself: what two of them have together is made one, without a request. */
    @Test
    fun twoFilesThatHaveItAllTogetherAreMadeOne() {
        val w = world()
        // Each has a damaged tile, another one.
        for (bad in listOf(3, 9)) {
            val h = w.store.commit(content(dem, BlockGather.metaOf("s/dem@v1"), tiles(dem)))
            w.store.close()
            val text = tiles(dem)[bad].let { (z, x, y) -> bytes("s/dem@v1", z, x, y) }
            val f = File(w.root, h.id)
            val at = f.readBytes().let { b -> (0..b.size - text.size).first { i -> text.indices.all { b[i + it] == text[it] } } }
            f.writeBytes(f.readBytes().also { it[at]++ })
            assertNull(w.store.content(h))
        }
        assertEquals(setOf<Int?>(13, 14), w.store.copies(dem).map { it.copy.depth }.toSet())
        assertEquals(State.COMMITTED, w.gather().gather(want(dem)).state)
        assertEquals(emptyList(), w.asked.toList())
        assertEquals(listOf<Int?>(15), w.store.copies(dem).map { it.copy.depth })
        w.whole(dem, "s/dem@v1")
    }

    /** T573a: where the source names no version the new copy has the old one's name: all of it is asked for, but what a stop kept aside since. */
    @Test
    fun aRefreshFromASourceWithoutVersionsAsksAnew() {
        val w = world { version = "" }
        w.store.commit(content(dem, BlockGather.metaOf("s/dem"), tiles(dem)))
        w.putLoose("s/dem", tiles(dem).take(2))
        assertEquals(State.HELD, w.gather().gather(want(dem)).state)
        val g = w.gather()
        w.onAsk = { if (w.asked.size == 6) g.stop() }
        assertEquals(State.STAGED, g.gather(want(dem), since = 1_000).state)
        assertTrue(w.asked.all { it.fresh })
        assertEquals(1, w.store.files(dem).count { !it.staged }, "what is held stays until all of the new one is there")
        w.onAsk = {}
        val end = w.gather().gather(want(dem), since = 1_000)
        assertEquals(State.COMMITTED, end.state, end.why)
        assertEquals(21, w.asked.size, "none is asked for twice")
        assertEquals(listOf(5_000L), w.store.files(dem).map { it.fetchedAtMs })
        // The next one asks anew again.
        w.gather().gather(want(dem), since = 6_000)
        assertEquals(42, w.asked.size)
        // What an older refresh left aside does not make the tiles of this one older: they are not asked for again after a stop.
        val x = world { version = "" }
        x.store.commit(content(dem, BlockGather.metaOf("s/dem"), tiles(dem)))
        x.store.stage(content(dem, BlockGather.metaOf("s/dem"), tiles(dem).takeLast(4), at = 500))
        val h = x.gather()
        x.onAsk = { if (x.asked.size == 6) h.stop() }
        h.gather(want(dem), since = 1_000)
        x.onAsk = {}
        assertEquals(State.COMMITTED, x.gather().gather(want(dem), since = 1_000).state)
        assertEquals(21, x.asked.size)
        assertEquals(emptyList(), x.store.staged(dem).map { it.id })
    }

    /** T398: a view's tile made from a coarser zoom is not good enough for a download. */
    @Test
    fun aViewsCoarseCopyIsAskedForAnew() {
        val coarse = Triple(15, 5280, 11520)
        val w = world {
            putLoose("s/dem@v1", tiles(dem))
            takes = { t, _ -> Triple(t.z, t.x, t.y) != coarse }
        }
        val e = w.gather().gather(want(dem))
        assertEquals(State.COMMITTED, e.state)
        assertEquals(listOf(coarse), w.asked.map { Triple(it.z, it.x, it.y) })
        w.whole(dem, "s/dem@v1")
    }

    /** The same where the source has none: the view's copy is all there is of that tile, and stays. */
    @Test
    fun aLooseCopyOfATileTheSourceHasNotStays() {
        val coarse = Triple(15, 5280, 11520)
        val w = world {
            putLoose("s/dem@v1", tiles(dem))
            takes = { t, _ -> Triple(t.z, t.x, t.y) != coarse }
            none += coarse
        }
        val left = name("s/dem@v1", coarse.first, coarse.second, coarse.third)
        for (state in listOf(State.COMMITTED, State.HELD)) {
            val e = w.gather().gather(want(dem))
            assertEquals(listOf<Any>(state, true), listOf(e.state, e.looseLeft))
            assertEquals(listOf(left), ArrayList<String>().also { l -> w.cache.forEachKey { l += it } }.toList())
        }
    }
}
