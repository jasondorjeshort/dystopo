package io.github.jasondorjeshort.dystopo.app.online

import io.github.jasondorjeshort.dystopo.app.areas.CachedRows
import io.github.jasondorjeshort.dystopo.app.areas.SpanList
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
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** T565a: the one door to a held tile. */
class HeldReaderTest {
    private val dir: File = Files.createTempDirectory("held").toFile()

    @AfterTest
    fun cleanup() {
        dir.deleteRecursively()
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
}
