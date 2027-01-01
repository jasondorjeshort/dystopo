package io.github.jasondorjeshort.dystopo.app.online

import io.github.jasondorjeshort.dystopo.app.ElevationLooks
import io.github.jasondorjeshort.dystopo.app.areas.CachedRows
import io.github.jasondorjeshort.dystopo.app.areas.SpanList
import io.github.jasondorjeshort.dystopo.app.blocks.BlockGather
import io.github.jasondorjeshort.dystopo.app.blocks.BlockStore
import io.github.jasondorjeshort.dystopo.areas.BlockContent
import io.github.jasondorjeshort.dystopo.areas.BlockKey
import io.github.jasondorjeshort.dystopo.areas.BlockLayer
import io.github.jasondorjeshort.dystopo.areas.BlockMeta
import io.github.jasondorjeshort.dystopo.areas.BlockTile
import io.github.jasondorjeshort.dystopo.areas.BlockTiles
import io.github.jasondorjeshort.dystopo.areas.BlockVersion
import io.github.jasondorjeshort.dystopo.areas.CellKey
import io.github.jasondorjeshort.dystopo.areas.Cells
import io.github.jasondorjeshort.dystopo.areas.MapSchema
import io.github.jasondorjeshort.dystopo.areas.TileHash
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Does [then] once: after a reader missed in the blocks, and before it looks among the loose tiles. */
internal class Between(private val of: HeldReader) : HeldReader by of {
    var then: (() -> Unit)? = null
    private fun now() = then?.let { then = null; it() }
    override fun read(copy: String, z: Int, x: Int, y: Int, ext: String): ByteArray? { now(); return of.read(copy, z, x, y, ext) }
    override fun read(copy: String, path: String): ByteArray? { now(); return of.read(copy, path) }
    override fun has(copy: String, z: Int, x: Int, y: Int, ext: String): Boolean { now(); return of.has(copy, z, x, y, ext) }
    override fun has(copy: String, path: String): Boolean { now(); return of.has(copy, path) }
    override fun hasEach(copy: String, tiles: List<Triple<Int, Int, Int>>, ext: String): BooleanArray { now(); return of.hasEach(copy, tiles, ext) }
    override fun size(copy: String, z: Int, x: Int, y: Int, ext: String): Long? { now(); return of.size(copy, z, x, y, ext) }
    override fun stamp(copy: String, z: Int, x: Int, y: Int, ext: String): String? { now(); return of.stamp(copy, z, x, y, ext) }
    override fun onDisk(copy: String, z: Int, x: Int, y: Int, ext: String): Boolean { now(); return of.onDisk(copy, z, x, y, ext) }
    override fun schema(copy: String, z: Int, x: Int, y: Int, ext: String): MapSchema? { now(); return of.schema(copy, z, x, y, ext) }
    override fun schema(copy: String, path: String): MapSchema? { now(); return of.schema(copy, path) }
    override fun hash(copy: String, z: Int, x: Int, y: Int, ext: String): ByteArray? { now(); return of.hash(copy, z, x, y, ext) }
    override fun mask(copy: String, ext: String, key: CellKey): Long { now(); return of.mask(copy, ext, key) }
    override fun forEachKey(copies: List<String>, f: (String) -> Unit) { now(); of.forEachKey(copies, f) }
}

/** T565a: the one door to a held tile. */
class HeldReaderTest {
    private val dir: File = Files.createTempDirectory("held").toFile()

    @AfterTest
    fun cleanup() {
        dir.deleteRecursively()
        root.deleteRecursively()
    }

    private val cache = TileCache(dir, 1 shl 20)
    private val marks = object : SchemaMarks {
        override fun mark(tileKey: String, schema: MapSchema) {}
        override fun schemaOf(tileKey: String) = if ("/osm" in tileKey) (if (tileKey.endsWith("/14/9/9.pbf")) MapSchema.OUTDOORS else MapSchema.UNKNOWN) else null
    }
    private val loose: HeldReader = LooseTiles(cache, { CachedRows().also { r -> cache.forEachKey { r.add(it) } } }) { marks }

    @Test
    fun aLooseTileIsReadUnderItsCopyByNumbersOrByPath() {
        cache.put("s/osm@v1/14/9/9.pbf", byteArrayOf(1, 2, 3))
        cache.put("s/osm@v1/14/9/10.pbf", ByteArray(0)) // open ocean
        cache.put("s/dem/12/3/4.png", byteArrayOf(4))
        cache.put("s/peaks/12/3/4.pbf", byteArrayOf(5))
        cache.put("s/glyphs/Noto Sans/0-255.pbf", byteArrayOf(6))
        assertContentEquals(byteArrayOf(1, 2, 3), loose.read("s/osm@v1", 14, 9, 9, "pbf"))
        assertContentEquals(byteArrayOf(1, 2, 3), loose.read("s/osm@v1", "14/9/9.pbf"))
        assertContentEquals(ByteArray(0), loose.read("s/osm@v1", 14, 9, 10, "pbf"), "held, and empty")
        assertContentEquals(byteArrayOf(6), loose.read("s/glyphs", "Noto Sans/0-255.pbf"), "a glyph range is no tile, and the cache has it")
        assertNull(loose.read("s/osm", 14, 9, 9, "pbf"), "another version is another copy")
        assertTrue(loose.has("s/dem", 12, 3, 4, "png") && loose.has("s/dem", "12/3/4.png"))
        assertFalse(loose.has("s/dem", 12, 3, 5, "png") || loose.has("s/dem@v1", "12/3/4.png"))
        assertEquals(listOf(3L, null), listOf(loose.size("s/osm@v1", 14, 9, 9, "pbf"), loose.size("s/osm@v1", 14, 9, 11, "pbf")))
        assertEquals(MapSchema.OUTDOORS, loose.schema("s/osm@v1", 14, 9, 9, "pbf"))
        assertEquals(MapSchema.UNKNOWN, loose.schema("s/osm@v1", "14/9/10.pbf"))
        assertNull(loose.schema("s/dem", 12, 3, 4, "png"))
        assertContentEquals(TileHash.map(byteArrayOf(1, 2, 3)), loose.hash("s/osm@v1", 14, 9, 9, "pbf"))
        assertContentEquals(TileHash.elevation(byteArrayOf(4)), loose.hash("s/dem", 12, 3, 4, "png"))
        assertNull(loose.hash("s/dem", 12, 3, 5, "png"), "not held")
        assertNull(loose.hash("s/peaks", 12, 3, 4, "pbf"), "neither a map nor an elevation tile")
    }

    /** T638: the block store's "the source has none" is held, so nothing asks for it, and is told from a tile without a read. */
    @Test
    fun aNoteIsHeldAndHasNoStampNorSizeNorBytes() {
        val key = BlockKey(BlockLayer.ELEVATION, 13, 1284, 2856)
        BlockStore(File(root, "noted")).use { store ->
            val tiles = HashMap<Int, BlockTile>()
            BlockTiles.forEach(key) { z, x, y -> tiles[BlockTiles.index(key, z, x, y)] = if (z == 14) BlockTile.NONE else BlockTile(byteArrayOf(1, 2, 3)) }
            store.commit(BlockContent(key, BlockMeta.of("s/dem", BlockVersion("1")), 5, tiles))
            val held = BothStores(store, loose)
            fun of(z: Int) = (z - 13).let { d -> Triple(z, 1284 shl d, 2856 shl d) }.let { (a, x, y) ->
                listOf<Any?>(held.has("s/dem@1", a, x, y, "png"), held.stamp("s/dem@1", a, x, y, "png") != null, held.size("s/dem@1", a, x, y, "png"), held.read("s/dem@1", a, x, y, "png")?.size)
            }
            assertEquals(listOf(listOf<Any?>(true, true, 3L, 3), listOf(true, false, null, null), listOf<Any?>(true, true, 3L, 3)), listOf(of(13), of(14), of(15)))
            // What is remembered of a file goes with it: another fetch's tiles have their own stamps, and a tile noted before has one.
            fun stamps() = (13..14).map { z -> held.stamp("s/dem@1", z, 1284 shl (z - 13), 2856 shl (z - 13), "png") }
            val was = stamps()
            BlockTiles.forEach(key) { z, x, y -> tiles[BlockTiles.index(key, z, x, y)] = BlockTile(byteArrayOf(4, 5, z.toByte())) }
            store.commit(BlockContent(key, BlockMeta.of("s/dem", BlockVersion("1")), 6, tiles))
            assertTrue(stamps().let { now -> null !in now && now[0] != was[0] }, "$was, ${stamps()}")
        }
    }

    @Test
    fun aBlocksTilesAskedAtOnceAreThoseAskedOneByOne() {
        for (x in 8..11) cache.put("s/osm@v1/14/$x/9.pbf", byteArrayOf(1))
        val tiles = (7..12).flatMap { x -> listOf(Triple(14, x, 9), Triple(14, x, 10), Triple(13, x, 4)) }
        // The same over a cache whose walk is held at its first file: one the index does not know yet is looked for.
        val go = java.util.concurrent.CountDownLatch(1)
        val walking = TileCache(dir, 1 shl 20, walkHook = { go.await(30, java.util.concurrent.TimeUnit.SECONDS) })
        for (l in listOf(loose, LooseTiles(walking, { CachedRows() }) { marks })) {
            for (copy in listOf("s/osm@v1", "s/osm", "none/osm")) {
                assertContentEquals(BooleanArray(tiles.size) { i -> tiles[i].let { (z, x, y) -> l.has(copy, z, x, y, "pbf") } }, l.hasEach(copy, tiles, "pbf"), copy)
            }
            assertEquals(4, l.hasEach("s/osm@v1", tiles, "pbf").count { it })
        }
        go.countDown()
    }

    @Test
    fun squaresRowsAndKeysAreOfTheCopiesAsked() {
        for (x in listOf(8, 9, 12)) cache.put("s/osm@v1/14/$x/9.pbf", byteArrayOf(1))
        cache.put("s/osm/14/10/9.pbf", byteArrayOf(1))
        cache.put("t/osm/14/8/9.pbf", byteArrayOf(1))
        val key = CellKey("s", "osm", 14, 8 shr Cells.shift("osm", 14), 9 shr Cells.shift("osm", 14))
        val held = ArrayList<Pair<Int, Int>>()
        Cells.forEachTile(key, loose.mask("s/osm@v1", "pbf", key)) { x, y -> held += x to y }
        assertEquals(setOf(8 to 9, 9 to 9, 12 to 9), held.toSet())
        assertEquals(0L, loose.mask("s/osm@v2", "pbf", key))
        val row = SpanList()
        loose.spans("s/osm@v1", "pbf", 14, 9, 9, 20, row)
        assertEquals(2L, row.unionLength(), "clipped to the box")
        loose.spans("s/osm", "pbf", 14, 9, 9, 20, row)
        assertEquals(3L, row.unionLength(), "added to what was there")
        val keys = ArrayList<String>()
        loose.forEachKey(listOf("s/osm@v1", "t/osm")) { keys += it }
        assertEquals(setOf("s/osm@v1/14/8/9.pbf", "s/osm@v1/14/9/9.pbf", "s/osm@v1/14/12/9.pbf", "t/osm/14/8/9.pbf"), keys.toSet())
        assertEquals(4, keys.size)
    }

    // ---- T572a: blocks and loose tiles behind the one door ----

    private val root: File = Files.createTempDirectory("held-blocks").toFile()
    private val block = BlockKey(BlockLayer.MAP, 11, 330, 720)
    private val v1 = BlockMeta.of("s/osm", BlockVersion("v1"))
    private fun at(z: Int, x: Int, y: Int, key: BlockKey = block) = BlockTiles.index(key, z, x, y)

    /** Loose z11 and one z14 of [block]; the z12s and one tile the source has none of in a block; two z13s staged, one of them also loose. */
    private fun both(store: BlockStore = BlockStore(root)): BothStores {
        cache.put("s/osm@v1/11/330/720.pbf", byteArrayOf(11))
        cache.put("s/osm@v1/14/2640/5760.pbf", byteArrayOf(14))
        cache.put("s/osm@v1/13/1320/2880.pbf", byteArrayOf(13))
        cache.put("s/glyphs/Noto Sans/0-255.pbf", byteArrayOf(6))
        store.commit(
            BlockContent(
                block, v1, 5,
                mapOf(
                    at(11, 330, 720) to BlockTile(byteArrayOf(1), MapSchema.OUTDOORS), at(12, 660, 1440) to BlockTile(byteArrayOf(12, 0), MapSchema.OUTDOORS),
                    at(12, 661, 1440) to BlockTile(ByteArray(0)), at(12, 660, 1441) to BlockTile.NONE, at(12, 661, 1441) to BlockTile(byteArrayOf(12, 3), MapSchema.PUBLIC),
                ),
            ),
        )
        store.stage(BlockContent(block, v1, 6, mapOf(at(13, 1320, 2880) to BlockTile(byteArrayOf(3)), at(13, 1321, 2880) to BlockTile(byteArrayOf(4)))))
        return BothStores(store, loose)
    }

    @Test
    fun aCopyHalfInEachStoreIsReadAsOne() = BlockStore(root).use { store ->
        val b = both(store)
        fun read(z: Int, x: Int, y: Int) = b.read("s/osm@v1", z, x, y, "pbf")?.toList().also { assertEquals(it, b.read("s/osm@v1", "$z/$x/$y.pbf")?.toList()) }
        assertEquals(listOf<Byte>(1), read(11, 330, 720), "the block before the loose tile")
        assertEquals(listOf<Byte>(12, 0), read(12, 660, 1440))
        assertEquals(emptyList<Byte>(), read(12, 661, 1440), "held, and empty")
        assertEquals(null, read(12, 660, 1441), "the source has none")
        assertEquals(listOf<Byte>(3), read(13, 1320, 2880), "staged before loose")
        assertEquals(listOf<Byte>(4), read(13, 1321, 2880))
        assertEquals(listOf<Byte>(14), read(14, 2640, 5760))
        assertEquals(null, read(14, 2641, 5760))
        assertNull(b.read("s/osm@v2", 12, 660, 1440, "pbf"), "another version is another copy")
        assertNull(b.read("s/osm", 12, 660, 1440, "pbf"))
        assertNull(b.read("s/osm@v1", 12, 660, 1440, "png"))
        // What is no tile's path is the loose store's.
        assertContentEquals(byteArrayOf(6), b.read("s/glyphs", "Noto Sans/0-255.pbf"))
        assertTrue(b.has("s/glyphs", "Noto Sans/0-255.pbf"))

        val tiles = ArrayList<Triple<Int, Int, Int>>().also { l -> BlockTiles.forEach(block) { z, x, y -> l += Triple(z, x, y) } } + Triple(10, 165, 360)
        val held = tiles.filter { (z, x, y) -> b.has("s/osm@v1", z, x, y, "pbf") }
        assertEquals(8, held.size, "the one the source has none of is held")
        assertEquals(held, tiles.filter { (z, x, y) -> b.has("s/osm@v1", "$z/$x/$y.pbf") })
        assertEquals(held, tiles.zip(b.hasEach("s/osm@v1", tiles, "pbf").toList()).filter { it.second }.map { it.first })
        assertEquals(listOf(2L, 0L, null, 1L, 1L), listOf(Triple(12, 660, 1440), Triple(12, 661, 1440), Triple(12, 660, 1441), Triple(13, 1321, 2880), Triple(14, 2640, 5760)).map { (z, x, y) -> b.size("s/osm@v1", z, x, y, "pbf") })
        assertEquals(listOf<Any?>(MapSchema.OUTDOORS, MapSchema.PUBLIC, MapSchema.UNKNOWN), listOf(b.schema("s/osm@v1", 12, 660, 1440, "pbf"), b.schema("s/osm@v1", "12/661/1441.pbf"), b.schema("s/osm@v1", 14, 2640, 5760, "pbf")))
        assertContentEquals(TileHash.map(byteArrayOf(12, 0)), b.hash("s/osm@v1", 12, 660, 1440, "pbf"))
        assertContentEquals(TileHash.map(byteArrayOf(14)), b.hash("s/osm@v1", 14, 2640, 5760, "pbf"))
    }

    @Test
    fun squaresRowsAndKeysAreOfBothStores() = BlockStore(root).use { store ->
        val b = both(store)
        fun of(z: Int, x: Int, y: Int) = Cells.keyOf("s", "osm", z, x, y).let { c -> ArrayList<Pair<Int, Int>>().also { out -> Cells.forEachTile(c, b.mask("s/osm@v1", "pbf", c)) { tx, ty -> out += tx to ty } }.toSet() }
        assertEquals(setOf(660 to 1440, 661 to 1440, 660 to 1441, 661 to 1441), of(12, 660, 1440))
        assertEquals(setOf(1320 to 2880, 1321 to 2880), of(13, 1320, 2880))
        assertEquals(setOf(2640 to 5760), of(14, 2640, 5760))
        val row = SpanList()
        b.spans("s/osm@v1", "pbf", 13, 2880, 1000, 2000, row)
        assertEquals(2L, row.unionLength(), "one in both counts once")
        row.clear()
        b.spans("s/osm@v1", "pbf", 12, 1440, 661, 700, row)
        assertEquals(1L, row.unionLength(), "clipped to the box")
        val keys = ArrayList<String>()
        b.forEachKey(listOf("s/osm@v1")) { keys += it }
        assertEquals(8, keys.size)
        assertEquals(8, keys.toSet().size)
        assertTrue("s/osm@v1/13/1321/2880.pbf" in keys && "s/osm@v1/14/2640/5760.pbf" in keys)
    }

    @Test
    fun aTileThatMovedIntoABlockIsNotLostAndOneThatWentWithItIs() = BlockStore(root).use { store ->
        val b = both(store)
        val ledger = ArrayList<Pair<String, Boolean>>()
        val picks = ArrayList<Pair<BlockKey, Boolean>>()
        cache.forEachKey { } // the cache's index is whole, so what comes is what changes
        cache.onIndex += b.unlessMoved { key, present -> ledger += key to present }
        b.follow({ key, present -> ledger += key to present }) { key, again -> picks += key to again }
        cache.remove("s/osm@v1/13/1320/2880.pbf") // staged too
        assertEquals(emptyList(), ledger)
        cache.remove("s/osm@v1/14/2640/5760.pbf")
        assertEquals(listOf("s/osm@v1/14/2640/5760.pbf" to false), ledger)
        ledger.clear()
        // The block goes; its root is loose too, so that tile is still held.
        store.delete(store.files(block).first { !it.staged }.id)
        assertEquals(setOf(660 to 1440, 661 to 1440, 660 to 1441, 661 to 1441).map { (x, y) -> "s/osm@v1/12/$x/$y.pbf" to false }.toSet(), ledger.toSet())
        assertEquals(listOf(block to true), picks)
        ledger.clear()
        picks.clear()
        store.commit(BlockContent(block, v1, 9, mapOf(at(11, 330, 720) to BlockTile(byteArrayOf(11)))))
        assertEquals(listOf("s/osm@v1/11/330/720.pbf" to true), ledger)
        assertEquals(listOf(block to false), picks)
    }

    @Test
    fun anOpenBlockAnswers() = BlockStore(root).use { store ->
        val b = BothStores(store, loose)
        cache.put("s/osm@v1/11/330/720.pbf", byteArrayOf(11))
        b.open = { copy, key, i -> if (copy == "s/osm@v1" && key == block) mapOf(at(11, 330, 720) to BlockTile(byteArrayOf(1)), at(12, 660, 1440) to BlockTile(byteArrayOf(2)), at(12, 661, 1440) to BlockTile.NONE)[i] else null }
        assertContentEquals(byteArrayOf(1), b.read("s/osm@v1", 11, 330, 720, "pbf"), "before the loose one")
        assertContentEquals(byteArrayOf(2), b.read("s/osm@v1", "12/660/1440.pbf"))
        assertNull(b.read("s/osm@v1", 12, 661, 1440, "pbf"))
        assertNull(b.read("s/osm@v2", 12, 660, 1440, "pbf"))
        // It is not held: a restart does not find it.
        assertFalse(b.has("s/osm@v1", 12, 660, 1440, "pbf") || b.has("s/osm@v1", "12/660/1440.pbf"))
        assertNull(b.tile("s/osm@v1", 12, 660, 1440, "pbf"))
    }

    private val root11 = Triple(11, 330, 720)
    private fun one(copy: String, byte: Int) = BlockContent(block, BlockGather.metaOf(copy), 5, mapOf(at(11, 330, 720) to BlockTile(byteArrayOf(byte.toByte()), MapSchema.OUTDOORS)))

    /** A tile goes from the loose ones into a block after a reader missed it there and before it looks among the loose: every answer has it. */
    @Test
    fun aTileThatMovesIntoABlockMeanwhileIsFound() {
        val copy = "s/osm@v1"
        val (z, x, y) = root11
        val cell = Cells.keyOf("s", "osm", z, x, y)
        val looks = linkedMapOf<String, (BothStores) -> Any?>(
            "read" to { it.read(copy, z, x, y, "pbf")?.toList() }, "read by path" to { it.read(copy, "$z/$x/$y.pbf")?.toList() }, "tile" to { it.tile(copy, z, x, y, "pbf")?.bytes?.toList() },
            "has" to { it.has(copy, z, x, y, "pbf") }, "has by path" to { it.has(copy, "$z/$x/$y.pbf") }, "hasEach" to { it.hasEach(copy, listOf(root11), "pbf").toList() },
            "size" to { it.size(copy, z, x, y, "pbf") }, "stamp" to { it.stamp(copy, z, x, y, "pbf") }, "onDisk" to { it.onDisk(copy, z, x, y, "pbf") }, "maskOnDisk" to { it.maskOnDisk(copy, "pbf", cell) },
            "mask" to { it.mask(copy, "pbf", cell) }, "schema" to { it.schema(copy, z, x, y, "pbf") }, "schema by path" to { it.schema(copy, "$z/$x/$y.pbf") }, "hash" to { it.hash(copy, z, x, y, "pbf")?.toList() },
            "forEachKey" to { b -> ArrayList<String>().also { l -> b.forEachKey(listOf(copy)) { l += it } }.filter { "/11/330/" in it } },
        )
        val wrong = ArrayList<String>()
        for ((name, look) in looks) for (empty in listOf(true, false)) BlockStore(File(root, "$name$empty")).use { store ->
            if (!empty) store.commit(BlockContent(BlockKey(BlockLayer.MAP, 11, 331, 720), v1, 5, mapOf(0 to BlockTile(byteArrayOf(5), MapSchema.OUTDOORS))))
            cache.put("$copy/$z/$x/$y.pbf", byteArrayOf(11))
            val between = Between(loose)
            val b = BothStores(store, between)
            var moved = false
            between.then = { store.commit(one(copy, 11)); cache.remove("$copy/$z/$x/$y.pbf"); moved = true }
            val found = look(b)
            assertTrue(moved, "$name: the loose tiles are asked")
            if (found != look(b)) wrong += "$name, ${if (empty) "the first block" else "another block"}: $found"
        }
        assertEquals(emptyList(), wrong.toList())
    }

    /** Does [then] once, after a reader missed under one name and before it looks under the next. */
    private class BetweenNames(private val of: HeldReader) : HeldReader by of {
        var then: (() -> Unit)? = null
        private fun now() = then?.let { then = null; it() }
        override fun read(copy: String, path: String): ByteArray? = of.read(copy, path).also { if (it == null) now() }
        override fun has(copy: String, path: String): Boolean = of.has(copy, path).also { if (!it) now() }
    }

    /** An update saves the block at the new version and frees the old one's while a reader is between the two names. */
    @Test
    fun aTileWhoseVersionMovesOnMeanwhileIsFound() = BlockStore(root).use { store ->
        val f = OnlineFetcher(listOf("http://a:1", "http://b:2"), cache, { throw ConnectFailed("offline") })
        val between = BetweenNames(BothStores(store, loose))
        f.held = between
        val path = "11/330/720.pbf"
        val looks = linkedMapOf<String, () -> Any?>(
            "get" to { (f.get("osm", path) as? Fetch.Hit)?.bytes?.toList() }, "cachedOnly" to { f.cachedOnly("osm", path)?.toList() },
            "hasCached" to { f.hasCached("osm", path).takeIf { it } }, "servedAt" to { f.servedAt("osm", path)?.get("key") },
        )
        val lost = ArrayList<String>()
        for ((name, look) in looks) {
            val old = store.commit(one("b_2/osm", 1))
            between.then = { store.commit(one("a_1/osm", 2)); store.delete(old.id) }
            if (look() == null) lost += name
            assertNull(between.then, "$name: it moved")
            store.delete(store.all().map { it.id })
        }
        assertEquals(emptyList(), lost.toList())
    }

    /** The file a reader has on its list goes before it is read: its tile is found where it went, and nothing is taken for damaged. */
    @Test
    fun aFileThatGoesBeforeItIsReadIsNoDamage() {
        val meta = BlockGather.metaOf("s/osm@v1")
        fun later(f: () -> Unit) = f
        val moves = linkedMapOf<String, (BlockStore) -> () -> Unit>(
            "staged to saved" to { s -> s.stage(one("s/osm@v1", 11)).let { old -> later { s.commit(one("s/osm@v1", 11)); s.delete(old.id) } } },
            "joined to another" to { s -> s.stage(one("s/osm@v1", 11)).let { _ -> later { s.stage(BlockContent(block, meta, 6, mapOf(at(13, 1320, 2880) to BlockTile(byteArrayOf(3))))) } } },
            "cut" to { s ->
                val all = HashMap<Int, BlockTile>()
                BlockTiles.forEach(block, 12) { z, x, y -> all[at(z, x, y)] = BlockTile(byteArrayOf(11), MapSchema.OUTDOORS) }
                s.commit(BlockContent(block, meta, 6, all)).let { old -> later { assertNotNull(s.cut(old, 11)) } }
            },
        )
        val lost = ArrayList<String>()
        for ((name, start) in moves) BlockStore(File(root, name)).use { store ->
            val move = start(store)
            var moved = false
            store.onRead = { store.onRead = null; move(); moved = true }
            if (BothStores(store, loose).read("s/osm@v1", 11, 330, 720, "pbf")?.toList() != listOf<Byte>(11)) lost += name
            assertTrue(moved, name)
            val t = store.trouble()
            assertEquals(listOf(emptyList(), emptyList(), emptyList()), listOf(t.aside, t.suspect, t.damagedTiles), name)
        }
        assertEquals(emptyList(), lost.toList())
    }

    @Test
    fun aReaderLooksAgainOnlyWhenSomethingMovedAndTwiceAtMost() {
        var looks = 0
        assertNull(settled({ 7L }) { looks++; null as String? })
        assertEquals(1, looks, "nothing moved: one look")
        var moved = 0L
        looks = 0
        assertNull(settled({ moved }) { looks++; moved++; null as String? })
        assertEquals(1 + LOOKS_AGAIN, looks, "it moves all the time")
        looks = 0
        assertEquals("here", settled({ moved }) { if (++looks == 2) "here" else { moved++; null } })
        assertEquals(2, looks)
    }

    /** A store that knows tiles by their numbers alone, as the block store does. */
    private class Numbered(val tiles: Map<String, ByteArray>) : HeldReader {
        override fun read(copy: String, z: Int, x: Int, y: Int, ext: String) = tiles["$copy $z $x $y"]
        override fun has(copy: String, z: Int, x: Int, y: Int, ext: String) = "$copy $z $x $y" in tiles
        override fun size(copy: String, z: Int, x: Int, y: Int, ext: String) = read(copy, z, x, y, ext)?.size?.toLong()
        override fun schema(copy: String, z: Int, x: Int, y: Int, ext: String) = if (has(copy, z, x, y, ext)) MapSchema.OUTDOORS else null
        override fun hash(copy: String, z: Int, x: Int, y: Int, ext: String): ByteArray? = null
        override fun mask(copy: String, ext: String, key: CellKey) = 0L
        override fun spans(copy: String, ext: String, z: Int, y: Int, x0: Int, x1: Int, out: SpanList) {}
        override fun forEachKey(copies: List<String>, f: (String) -> Unit) {}
    }

    @Test
    fun theFetcherFindsWhatAnotherStoreHoldsWithNoNetwork() {
        val f = OnlineFetcher("http://10.0.2.2:8765", cache, { throw ConnectFailed("offline") })
        f.held = Numbered(mapOf("10.0.2.2_8765/osm 14 9 9" to byteArrayOf(7)))
        val hit = assertIs<Fetch.Hit>(f.get("osm", "14/9/9.pbf"))
        assertTrue(hit.cached)
        assertContentEquals(byteArrayOf(7), hit.bytes)
        assertContentEquals(byteArrayOf(7), f.cachedOnly("osm", "14/9/9.pbf"))
        assertTrue(f.hasCached("osm", "14/9/9.pbf"))
        assertFalse(f.hasCached("osm", "14/9/10.pbf"))
        val at = f.servedAt("osm", "14/9/9.pbf")!!
        assertEquals(listOf("10.0.2.2_8765/osm/14/9/9.pbf", "outdoors", true), listOf(at["key"], at["schema"], at["current"]))
        assertNull(f.servedAt("osm", "14/9/10.pbf"))
        assertNull(f.cachedOnly("glyphs", "Noto Sans/0-255.pbf"), "no tile's path: not held there")
    }

    // ---- T572a: what a made picture is named by, and what a download takes for held ----

    private val dem = BlockKey(BlockLayer.ELEVATION, 13, 1320, 2880)

    private fun saved(name: String, byte: Int): BlockStore = BlockStore(File(root, name)).also {
        it.commit(BlockContent(dem, BlockMeta.of("s/dem", BlockVersion("v1")), 5, mapOf(0 to BlockTile(ByteArray(40) { byte.toByte() })), 13))
    }

    /** Two blocks with a tile of one size and other bytes: a picture made from the one must not be shown over the other. */
    @Test
    fun aBlocksTileIsNamedByItsChecksum() {
        val names = listOf(1, 2, 1).mapIndexed { i, b -> saved("stamp$i", b).use { s -> BothStores(s, loose).stamp("s/dem@v1", 13, 1320, 2880, "png") } }.map { assertNotNull(it) }
        assertNotEquals(names[0], names[1], "the same size, other bytes")
        assertEquals(names[0], names[2], "the same bytes are the same tile wherever they lie")
        assertNotEquals(ElevationLooks.storedName("s/dem@v1", names[0]), ElevationLooks.storedName("s/dem@v1", names[1]))
        cache.put("s/dem@v1/13/1320/2880.png", ByteArray(40) { 1 })
        assertEquals("40", loose.stamp("s/dem@v1", 13, 1320, 2880, "png"))
        assertTrue(names[0].startsWith("c"), "never a loose tile's size: ${names[0]}")
        assertNull(loose.stamp("s/dem@v1", 13, 1320, 2881, "png"))
    }

    /** The name and the bytes are of one holder: once the block's tile is found damaged, both are the loose one's. */
    @Test
    fun aDamagedTileGivesItsNameUpToTheLooseOne() = saved("damaged", 1).use { store ->
        val b = BothStores(store, loose)
        cache.put("s/dem@v1/13/1320/2880.png", ByteArray(40) { 7 })
        assertTrue(b.stamp("s/dem@v1", 13, 1320, 2880, "png")!!.startsWith("c"))
        store.close()
        val file = File(root, "damaged").walkTopDown().single { it.isFile }
        java.io.RandomAccessFile(file, "rw").use { f -> f.seek(file.length() - 1); val v = f.read(); f.seek(file.length() - 1); f.write(v xor 1) }
        assertContentEquals(ByteArray(40) { 7 }, b.read("s/dem@v1", 13, 1320, 2880, "png"))
        assertEquals("40", b.stamp("s/dem@v1", 13, 1320, 2880, "png"))
    }

    /** T593: a removal took the tile out of the index, it was stored again, and then the removal deleted the file. */
    @Test
    fun aLooseTileWhoseFileWentIsAskedForAgain() = BlockStore(root).use { store ->
        val b = both(store)
        cache.forEachKey { }
        val gone = "s/osm@v1/14/2640/5760.pbf"
        assertTrue(File(dir, gone).delete())
        assertTrue(b.has("s/osm@v1", 14, 2640, 5760, "pbf"), "the index still names it")
        val key = Cells.keyOf("s", "osm", 14, 2640, 5760)
        assertNotEquals(0L, b.mask("s/osm@v1", "pbf", key))
        assertEquals(0L, b.maskOnDisk("s/osm@v1", "pbf", key), "a download asks for it")
        assertFalse(b.onDisk("s/osm@v1", 14, 2640, 5760, "pbf"))
        assertTrue(File(dir, "s/osm@v1/13/1320/2880.pbf").delete())
        val z13 = Cells.keyOf("s", "osm", 13, 1320, 2880)
        assertEquals(b.mask("s/osm@v1", "pbf", z13), b.maskOnDisk("s/osm@v1", "pbf", z13), "both are in a staged file")
    }

    /** T565a: the phone's own renders are looked for by their whole key. */
    @Test
    fun aTileInABlockIsFoundByItsWholeKey() = saved("key", 1).use { store ->
        val b = BothStores(store, loose)
        assertTrue(b.hasKey("s/dem@v1/13/1320/2880.png"))
        assertEquals(40, b.readKey("s/dem@v1/13/1320/2880.png")?.size)
        assertFalse(b.hasKey("s/dem@v1/13/1321/2880.png") || b.hasKey("s/dem/13/1320/2880.png"))
        cache.put("s/dem@v1/13/1321/2880.png", ByteArray(3))
        assertEquals(3, b.readKey("s/dem@v1/13/1321/2880.png")?.size)
    }

    /** T612: what a cold start's report reads: the first read of all, and the first that gave a tile, by numbers or by path. */
    @Test
    fun theFirstReadAndTheFirstTileAreKept() = saved("first", 1).use { store ->
        val b = BothStores(store, loose)
        assertNull(b.read("s/dem@v1", "13/1321/2880.png"))
        assertEquals(listOf<Any?>("s/dem@v1/13/1321/2880.png", false, null), listOf(b.firstRead?.tile, b.firstRead?.found, b.firstTile))
        assertNotNull(b.read("s/dem@v1", "13/1320/2880.png"))
        b.read("s/dem@v1", 13, 1320, 2880, "png")
        assertEquals(listOf<Any?>("s/dem@v1/13/1320/2880.png", true, Thread.currentThread().name), listOf(b.firstTile?.tile, b.firstTile?.found, b.firstTile?.thread))
        assertEquals("s/dem@v1/13/1321/2880.png", b.firstRead?.tile)
    }
}
