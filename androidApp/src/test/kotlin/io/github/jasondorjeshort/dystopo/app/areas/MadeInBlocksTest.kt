package io.github.jasondorjeshort.dystopo.app.areas

import io.github.jasondorjeshort.dystopo.app.blocks.BlockStore
import io.github.jasondorjeshort.dystopo.app.online.BothStores
import io.github.jasondorjeshort.dystopo.app.online.LooseTiles
import io.github.jasondorjeshort.dystopo.app.online.SchemaMarks
import io.github.jasondorjeshort.dystopo.app.online.TileCache
import io.github.jasondorjeshort.dystopo.areas.AreaOfInterest
import io.github.jasondorjeshort.dystopo.areas.AreaPins
import io.github.jasondorjeshort.dystopo.areas.AreaShape
import io.github.jasondorjeshort.dystopo.areas.BlockLayer
import io.github.jasondorjeshort.dystopo.areas.Blocks
import io.github.jasondorjeshort.dystopo.areas.MapSchema
import io.github.jasondorjeshort.dystopo.areas.TileSet
import io.github.jasondorjeshort.dystopo.areas.WantStore
import io.github.jasondorjeshort.dystopo.geo.WebMercator
import io.github.jasondorjeshort.dystopo.pmtiles.MiniJson
import java.io.File
import java.nio.file.Files
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * T576: an area that this app made ([Areas.Record.madeInBlocks]) is in blocks alone once it is whole, whatever a map view left loose around it;
 * one that an older app may have fetched anything for waits for all of its whole cells, as before. Mount Rainier's south side, public.
 */
class MadeInBlocksTest {
    private val dir: File = Files.createTempDirectory("made-in-blocks").toFile()
    private val cache = TileCache(File(dir, "tiles"), 1L shl 26)
    private val store = BlockStore(File(dir, "blocks"))
    private val marks = object : SchemaMarks {
        override fun mark(tileKey: String, schema: MapSchema) = Unit
        override fun schemaOf(tileKey: String): MapSchema? = null
    }
    private val held = BothStores(store, LooseTiles(cache, { CachedRows().also { r -> cache.forEachKey { r.add(it) } } }) { marks })

    @AfterTest
    fun cleanup() {
        store.close()
        dir.deleteRecursively()
    }

    private data class At(val layer: BlockLayer, val z: Int, val x: Int, val y: Int)

    /** From [x0], [y0] to [x1], [y1] in squares of zoom 11. */
    private fun area(x0: Double = 330.4, y0: Double = 720.4, x1: Double = 330.6, y1: Double = 720.6, top: Int = 14) =
        AreaOfInterest(AreaShape.Box(WebMercator.xToLon(x0, 11), WebMercator.yToLat(y1, 11), WebMercator.xToLon(x1, 11), WebMercator.yToLat(y0, 11)), 8, top, "Paradise", 13.takeIf { it < top })

    private fun rec(a: AreaOfInterest = area(), made: Boolean = true, state: String = "done") = Areas.Record(a.id, "Paradise", a, 500, state = state, source = "s", madeInBlocks = made)

    private fun copy(l: BlockLayer) = if (l == BlockLayer.MAP) "s/osm@v1" else "s/dem@20261201T000000"
    private fun key(t: At) = "${copy(t.layer)}/${t.z}/${t.x}/${t.y}.${if (t.layer == BlockLayer.MAP) "pbf" else "png"}"
    private fun put(tiles: Collection<At>) = tiles.forEach { cache.put(key(it), byteArrayOf(1, it.z.toByte())) }
    private fun there(tiles: Collection<At>): Int { val all = HashSet<String>(); cache.forEachKey { all += it }; return tiles.count { key(it) in all } }

    private fun mark(r: Areas.Record): Boolean {
        val w = WantedBlocks { listOf(r) }
        val c = AreaCopies(r, BlockLayer.entries.associate { it.route to listOf(copy(it)) }, held, { Areas.pinCover(r.area) }, { emptyList() }, { null }, r.state == "done")
        return blocksOnlyAfter(r, looseLeft = false) { c.anyLoose { w.mayLieLoose(r, it) } }
    }

    /** The first and the last tile of each zoom that a download of an older app takes for [r]: those the loop asks for too, or those beside them. */
    private fun tiles(r: Areas.Record, asked: Boolean): List<At> {
        val own = Blocks.wanted(listOfNotNull(keptAsk(r)), Blocks.ELEVATION_TOP)
        val w = WantedBlocks { listOf(r) }
        val out = ArrayList<At>()
        for (layer in BlockLayer.entries) {
            val sets: Map<Int, TileSet> = own.tileSets(layer, (0..layer.deepest).toSet())
            for ((z, all) in w.takesAtMost(r, layer)) {
                val some = ArrayList<At>()
                all.forEachRow { y, x0, x1 -> for (x in x0..x1) if ((sets[z]?.contains(x, y) == true) == asked) some += At(layer, z, x, y) }
                out += listOfNotNull(some.firstOrNull(), some.lastOrNull()).distinct()
            }
        }
        return out
    }

    @Test
    fun whatAViewLeftAroundItHoldsNothingBack() {
        val ring = tiles(rec(), asked = false)
        assertTrue(ring.any { it.layer == BlockLayer.MAP } && ring.any { it.layer == BlockLayer.ELEVATION }, "$ring")
        put(ring)
        assertTrue(mark(rec()), "made by this app")
        assertFalse(mark(rec(made = false)), "an older app may have fetched them for it")
        // An update, and more of the map looked at in between, leave it so.
        assertTrue(mark(rec().copy(blocksOnly = true)))
        // One tile alone is enough for the older one, wherever it lies.
        for (t in ring) {
            cache.clear()
            put(listOf(t))
            assertTrue(mark(rec()), "$t")
            assertFalse(mark(rec(made = false)), "$t")
        }
    }

    /** What the area asks for and only a loose tile has is its own, whoever fetched it. */
    @Test
    fun aLooseTileThatItAsksForHoldsTheMarkBack() {
        val own = tiles(rec(), asked = true)
        assertTrue(own.size > 10)
        for (t in own) {
            cache.clear()
            put(listOf(t))
            for (made in listOf(true, false)) assertFalse(mark(rec(made = made)), "$t, $made")
        }
        cache.clear()
        for (state in listOf("partial", "pending", "failed")) assertFalse(mark(rec(state = state)), "not while it is $state")
    }

    /** An older area's loose tiles beside and under a new one: the new one's mark lets go of none of them while the older one is on the list. */
    @Test
    fun anOlderAreasTilesStayItsOwn() {
        val old = rec(area(331.3, 720.3, 331.8, 720.8), made = false)
        val new = rec()
        val its = tiles(old, asked = true) + tiles(old, asked = false)
        val ownOfNew = Blocks.wanted(listOfNotNull(keptAsk(new)), Blocks.ELEVATION_TOP).let { w -> BlockLayer.entries.associateWith { w.tileSets(it, (0..it.deepest).toSet()) } }
        val beside = its.filter { ownOfNew.getValue(it.layer)[it.z]?.contains(it.x, it.y) != true }
        val cells = WantedBlocks { listOf(new) }
        assertTrue(beside.any { cells.takesAtMost(new, it.layer)[it.z]?.contains(it.x, it.y) == true }, "some lie in the new area's whole cells")
        put(beside)
        assertTrue(mark(new))
        assertFalse(mark(old))
        fun keep(vararg r: Areas.Record) {
            val pins = AreaPins(r.map { Areas.pinCover(it.area) }, inBlocks = r.map { it.needsNoLoose })
            cache.keep = { pins.isPinned(it) }
            cache.resize(0)
        }
        keep(old, new.copy(blocksOnly = true))
        assertEquals(beside.size, there(beside), "with no room at all every one is there")
        keep(new.copy(blocksOnly = true))
        assertEquals(0, there(beside), "once the older one is removed they are viewed tiles like any other")
    }

    /** Only the first record of an area says it: one there already, even with nothing of it fetched as far as it knows, may be an older app's. */
    @Test
    fun onlyTheFirstRecordSaysIt() {
        val a = area()
        val new = askedRecord(null, a, "Paradise", "s", 7L)
        assertTrue(new.madeInBlocks && AreaDownload.neverStarted(new))
        // An app killed before its first tile was written down, one that failed there, one with half of it, one finished.
        val older = listOf("pending", "downloading", "failed", "cancelled", "partial", "done").map { new.copy(state = it, madeInBlocks = false) }
        assertTrue(AreaDownload.neverStarted(older.first()))
        for (r in older) assertFalse(askedRecord(r, a, "Paradise", "s", 8L).madeInBlocks, r.state)
        for (r in older) assertTrue(askedRecord(r.copy(madeInBlocks = true), a, "Paradise", "s", 8L, tripId = "t").madeInBlocks, r.state)
        val raise = Areas.Record.Raise(8, 12, 11, deferred = true)
        for (made in listOf(true, false)) assertEquals(made, askedRecord(rec(made = made).copy(raise = raise), a, "Paradise", "s", 8L).madeInBlocks, "more detail")
    }

    /** Every other maker of a record (a map file, a phone nearby, the peak names, the fixtures) leaves it out. */
    @Test
    fun nobodyElseSaysIt() {
        val at = File("src/main/kotlin").walk().filter { it.extension == "kt" && "madeInBlocks = true" in it.readText() }.map { it.name }.toList().sorted()
        assertEquals(listOf("LoopParts.kt", "RoadsRows.kt"), at)
    }

    @Test
    fun anEditLeavesItAsItWas() {
        for (made in listOf(true, false)) for (state in listOf("done", "partial")) for (to in listOf(area(x1 = 331.6), area(330.45, 720.45, 330.55, 720.55), area(top = 13))) for (lacks in listOf(true, false)) for (raise in listOf(true, false)) {
            val r = rec(made = made, state = state)
            assertEquals(made, AreaEdit(r, to) { lacks }.record(r, "Paradise", raise).madeInBlocks, "$state ${to.id} $lacks $raise")
        }
    }

    private fun again(r: Areas.Record) = Areas.Record.parse(MiniJson.parseObject(MiniJson.encode(r.json())))

    /** Saved with the record before its first tile, it is there after a kill; written only when set. */
    @Test
    fun itOutlivesAKillAndIsWrittenOnlyWhenSet() {
        assertFalse("madeInBlocks" in rec(made = false).json())
        assertEquals(true, rec().json()["madeInBlocks"])
        val new = askedRecord(null, area(), "Paradise", "s", 7L)
        assertTrue(again(new).madeInBlocks)
        val book = WantBook(Random(3))
        assertTrue(book.sync(listOf(new)))
        val back = WantBook(Random(4)).adopt(WantStore.decode(book.store.encode())).single()
        assertTrue(back.madeInBlocks && AreaDownload.neverStarted(back))
    }

    /** An older app that touches the area writes it without: from then on it is an older area for good. */
    @Test
    fun anOlderAppsSaveTakesItAway() {
        for (r in listOf(rec(), rec(state = "partial"), rec(state = "pending"))) {
            val back = Areas.Record.parse(MiniJson.parseObject(MiniJson.encode(V055.Record.parse(MiniJson.parseObject(MiniJson.encode(r.json()))).json())))
            assertFalse(back.madeInBlocks, r.state)
            assertFalse(askedRecord(back, back.area, "Paradise", "s", 8L).madeInBlocks, r.state)
        }
        // With the want store, whose keys an app does not know it keeps where nothing changes: a record it changed is written as it knows it.
        val book = WantBook(Random(5))
        book.sync(listOf(rec(state = "pending")))
        book.sync(listOf(rec(made = false, state = "downloading")))
        assertFalse(WantBook(Random(6)).adopt(WantStore.decode(book.store.encode())).single().madeInBlocks)
    }

    /** What an older app saved in parts, and what this one cannot read, is never taken for its own work. */
    @Test
    fun partsAndUnreadableRecordsAreOlder() {
        val m = MiniJson.parseObject(MiniJson.encode(rec(state = "partial").json()))
        assertFalse(Areas.Record.parse(m + ("parts" to mapOf("count" to 3, "saved" to 1))).madeInBlocks)
        assertFalse(Areas.Record.parse(m + ("version" to 99)).madeInBlocks)
        assertFalse(askedRecord(Areas.Record.parse(m + ("parts" to mapOf("count" to 3, "saved" to 3))), area(), "Paradise", "s", 8L).madeInBlocks)
    }
}
