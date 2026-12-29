package io.github.jasondorjeshort.dystopo.app.areas

import io.github.jasondorjeshort.dystopo.app.blocks.BlockStore
import io.github.jasondorjeshort.dystopo.app.online.BothStores
import io.github.jasondorjeshort.dystopo.app.online.LooseTiles
import io.github.jasondorjeshort.dystopo.app.online.SchemaMarks
import io.github.jasondorjeshort.dystopo.app.online.TileCache
import io.github.jasondorjeshort.dystopo.areas.AreaOfInterest
import io.github.jasondorjeshort.dystopo.areas.AreaPins
import io.github.jasondorjeshort.dystopo.areas.AreaShape
import io.github.jasondorjeshort.dystopo.areas.BlockContent
import io.github.jasondorjeshort.dystopo.areas.BlockKey
import io.github.jasondorjeshort.dystopo.areas.BlockLayer
import io.github.jasondorjeshort.dystopo.areas.BlockMeta
import io.github.jasondorjeshort.dystopo.areas.BlockTile
import io.github.jasondorjeshort.dystopo.areas.BlockTiles
import io.github.jasondorjeshort.dystopo.areas.BlockVersion
import io.github.jasondorjeshort.dystopo.areas.Blocks
import io.github.jasondorjeshort.dystopo.areas.MapSchema
import io.github.jasondorjeshort.dystopo.areas.TileSet
import io.github.jasondorjeshort.dystopo.areas.TilesItem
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

    /**
     * A view may leave a tile that the area asks for loose under another name of the source (before it had said its version, or an older one), and a
     * download never takes it up: where a saved block has the tile, it does not hold the mark back. Of an older area it does.
     */
    @Test
    fun aViewedTileThatABlockHasHoldsNothingBack() {
        val r = rec()
        val at = tiles(r, asked = true).first { it.layer == BlockLayer.MAP && it.z >= 11 }
        val key = BlockKey.of(at.layer, at.z, at.x, at.y)!!
        val i = BlockTiles.index(key, at.z, at.x, at.y)
        val names = listOf("s/osm", "s/osm@v0", "s/osm@v1")
        fun marked(r: Areas.Record): Boolean {
            val w = WantedBlocks { listOf(r) }
            val c = AreaCopies(r, mapOf("osm" to names, "dem" to listOf(copy(BlockLayer.ELEVATION))), held, { Areas.pinCover(r.area) }, { emptyList() }, { null }, true)
            return blocksOnlyAfter(r, looseLeft = false) { c.anyLoose { w.mayLieLoose(r, it) } }
        }
        fun block(bytes: ByteArray?, version: String = "v1") = BlockContent(key, BlockMeta.of("s/osm", BlockVersion(version)), 10, mapOf(i to BlockTile(bytes, MapSchema.OUTDOORS)))
        fun save(bytes: ByteArray?) = store.commit(block(bytes))
        for (name in names) {
            cache.clear()
            cache.put("$name/${at.z}/${at.x}/${at.y}.pbf", byteArrayOf(1))
            store.delete(store.all().map { it.id })
            assertFalse(marked(r), "$name: it is the only one")
            save(null)
            assertFalse(marked(r), "$name: the block says that the source has none, and there is one")
            store.delete(store.all().map { it.id })
            save(byteArrayOf(2))
            assertTrue(marked(r), name)
            assertFalse(marked(r.copy(madeInBlocks = false)), "$name, an older area")
            store.delete(store.all().map { it.id })
            store.stage(block(byteArrayOf(2)))
            assertFalse(marked(r), "$name: a block kept aside is not saved yet")
            store.delete(store.all().map { it.id })
            store.commit(block(byteArrayOf(2), "v0"))
            assertTrue(marked(r), "$name: an older block has it")
        }
    }

    /** The figure's loose tiles and the ones that go are the same, by one and the same pins: under a new area over it, in blocks alone or not yet. */
    @Test
    fun theFigureOfAnOlderAreasLooseTilesIsWhatGoes() {
        val old = rec(area(330.3, 720.3, 331.8, 720.8), made = false)
        val own = tiles(old, asked = true) + tiles(old, asked = false)
        val byPrefix = BlockLayer.entries.associate { l -> copy(l) to TilesItem(l.route, if (l == BlockLayer.MAP) "pbf" else "png", "", Areas.pinCover(old.area), 0) }
        for (only in listOf(true, false)) {
            val new = rec().copy(blocksOnly = only)
            val all = listOf(old, new)
            val pins = Areas.PinInputs(all.map { it.id }, all.map { Areas.pinCover(it.area) }, all.map { emptyMap() }, all.map { it.area.demMaxZoom }, all.map { false }, all.map { it.needsNoLoose })
            val after = pins.without(old.id)
            cache.clear()
            put(own)
            val had = cache.bytesWhere(pinned = null) { true }
            val (goes, stays) = looseAtRemove(cache, byPrefix, after::isPinned)
            assertEquals(had, goes + stays)
            // The act asks the pins that are made of the list once the area is off it.
            val made = AreaPins(listOf(Areas.pinCover(new.area)), listOf(emptyMap()), listOf(new.area.demMaxZoom), listOf(false), inBlocks = listOf(new.needsNoLoose))
            clearLeft(cache, byPrefix, null, made::isPinned)
            assertEquals(stays, cache.bytesWhere(pinned = null) { true }, "in blocks alone: $only")
            assertEquals(only, stays == 0L, "in blocks alone it holds no loose tile")
        }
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
        val otherId = older.last().copy(id = "an earlier release's")
        assertFalse(askedRecord(recordFor(listOf(otherId), a), a, "Paradise", "s", 8L).madeInBlocks, "the same ground under another id")
        val raise = Areas.Record.Raise(8, 12, 11, deferred = true)
        for (made in listOf(true, false)) assertEquals(made, askedRecord(rec(made = made).copy(raise = raise), a, "Paradise", "s", 8L).madeInBlocks, "more detail")
    }

    /**
     * Every other maker of a record (a map file, the peak names, the fixtures) leaves it out, but for T618's [ManyBlocks], which writes its areas as
     * blocks and nothing else. T586: an area from another phone is made here and comes in blocks alone, so it says it.
     */
    @Test
    fun nobodyElseSaysIt() {
        val at = File("src/main/kotlin").walk().filter { it.extension == "kt" && "madeInBlocks = true" in it.readText() }.map { it.name }.toList().sorted()
        assertEquals(listOf("LoopParts.kt", "ManyBlocks.kt", "PeerTransfers.kt", "RoadsRows.kt"), at)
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
