package io.github.jasondorjeshort.dystopo.app.areas

import io.github.jasondorjeshort.dystopo.app.blocks.BlockGather
import io.github.jasondorjeshort.dystopo.app.blocks.BlockStore
import io.github.jasondorjeshort.dystopo.app.blocks.ext
import io.github.jasondorjeshort.dystopo.app.online.BothStores
import io.github.jasondorjeshort.dystopo.app.online.LooseTiles
import io.github.jasondorjeshort.dystopo.app.online.SchemaMarks
import io.github.jasondorjeshort.dystopo.app.online.TileCache
import io.github.jasondorjeshort.dystopo.areas.AreaOfInterest
import io.github.jasondorjeshort.dystopo.areas.AreaShape
import io.github.jasondorjeshort.dystopo.areas.BlockClock
import io.github.jasondorjeshort.dystopo.areas.BlockContent
import io.github.jasondorjeshort.dystopo.areas.BlockKey
import io.github.jasondorjeshort.dystopo.areas.BlockLayer
import io.github.jasondorjeshort.dystopo.areas.BlockTile
import io.github.jasondorjeshort.dystopo.areas.BlockTiles
import io.github.jasondorjeshort.dystopo.areas.MapSchema
import io.github.jasondorjeshort.dystopo.packs.PackBounds
import io.github.jasondorjeshort.dystopo.pmtiles.MiniJson
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** T573a: how an area stands by its blocks ([AreaStandings]), beside the download of before: what its row goes by. Mount Rainier, public. */
class AreaStandingTest {
    private val dir: File = Files.createTempDirectory("standing").toFile()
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

    private val rainier = PackBounds(-121.86, 46.78, -121.66, 46.93)
    private val bonneville = PackBounds(-113.95, 40.70, -113.80, 40.80)

    private fun record(top: Int = 12, blocksOnly: Boolean = true, box: PackBounds = rainier): Areas.Record {
        val area = AreaOfInterest(AreaShape.Box(box.minLon, box.minLat, box.maxLon, box.maxLat), 8, top, "Rainier", top)
        return Areas.Record(area.id, "Rainier", area, 500, state = "done", source = "s", blocksOnly = blocksOnly)
    }

    private var list = listOf(record())
    private var offered = mapOf(BlockLayer.MAP to "s/osm@v1", BlockLayer.ELEVATION to "s/dem@d1")
    private var pending = emptySet<String>()
    private var maps: AreaStandings.Maps? = null
    private var clock = BlockClock.WRITTEN_MS + 1_000_000L * 1000
    private val wanted = WantedBlocks { list }
    private val standings = AreaStandings(
        store, held, wanted, { offered }, { maps }, { _, layer -> listOf("s/${layer.route}@${if (layer == BlockLayer.MAP) "v1" else "d1"}") }, { it in pending }, now = { clock += 10_000; clock },
    ).also { store.warm() }

    private fun tiles(key: BlockKey, depth: Int) = (0 until BlockTiles.whole(key, depth).count).associateWith { BlockTile(byteArrayOf(1, 2, it.toByte()), if (key.layer == BlockLayer.MAP) MapSchema.OUTDOORS else MapSchema.UNKNOWN) }

    /** All that a download of [r] takes, but what [without] names. */
    private fun fill(r: Areas.Record, without: (BlockKey) -> Boolean = { false }) {
        for ((k, depth) in wanted.asks(r).walk()) if (!without(k)) store.commit(BlockContent(k, BlockGather.metaOf("s/${k.layer.route}@${if (k.layer == BlockLayer.MAP) "v1" else "d1"}"), clock, tiles(k, depth)))
    }

    private fun units(r: Areas.Record, layer: BlockLayer) = wanted.asks(r).walk().count { it.first.layer == layer }

    @Test
    fun anAreaStandsByItsBlocks() {
        val r = list.single()
        fill(r)
        val met = assertNotNull(standings.of(r))
        assertEquals(listOf<Any?>(true, 0, 0, 0, emptySet<BlockLayer>(), 1.0, 100.0), listOf(met.speaks, met.missing, met.lacking, met.newer, met.newerIn, met.share, met.percentDone))
        assertEquals(emptyList(), outdatedBy(met))
        // A newer map: its blocks, and none of the elevation's. All of it is on the phone still.
        offered = offered + (BlockLayer.MAP to "s/osm@v2")
        val old = standings.of(r)!!
        assertEquals(listOf<Any?>(units(r, BlockLayer.MAP), 0, setOf(BlockLayer.MAP), 1.0), listOf(old.newer, old.missing, old.newerIn, old.share))
        assertEquals(listOf("osm"), outdatedBy(old))
        val elevation = wanted.asks(r).walk().filter { it.first.layer == BlockLayer.ELEVATION }.sumOf { (k, d) -> BlockTiles.whole(k, d).count }
        assertEquals(elevation * 100.0 / old.tiles, old.percentDone)
        // A block gone: some of it is missing, and what is kept aside of that is here.
        offered = offered + (BlockLayer.MAP to "s/osm@v1")
        val gone = store.all().first { !it.key.isTrunk }
        val n = store.tilesOf(gone).count
        assertTrue(store.delete(gone.id))
        assertEquals(listOf<Any>(1, 1, 0, met.tiles - n), standings.of(r)!!.let { listOf(it.missing, it.lacking, it.newer, it.tilesHeld) })
        store.stage(BlockContent(gone.key, gone.meta, clock, tiles(gone.key, 12).filterKeys { it < n - 1 }))
        assertEquals(listOf<Any>(1, 1, met.tiles - 1), standings.of(r)!!.let { listOf(it.missing, it.lacking, it.tilesHeld) })
        assertEquals(MiniJson.parseObject(MiniJson.encode(met.json()))["missing"].toString(), "0")
    }

    /** What one area lacks at its own detail is what its row says, not what another wants of the same ground. */
    @Test
    fun aNeighbourWithMoreDetailTakesNothingFromIt() {
        val r = list.single()
        fill(r)
        list = list + record(top = 14).copy(state = "downloading", blocksOnly = false)
        assertEquals(listOf(0, 0), standings.of(r)!!.let { listOf(it.missing, it.newer) })
    }

    @Test
    fun whereTheBlocksCannotSayItTheRecordDoes() {
        val r = list.single()
        fill(r)
        assertNull(standings.of(r.copy(blocksOnly = false)), "tiles may lie loose")
        assertNull(standings.of(r.copy(pack = "rainier")))
        pending = setOf(r.id)
        assertNull(standings.of(r), "the mover still has it to pass")
        pending = emptySet()
        for (x in listOf(
            r.copy(pinned = false), r.copy(state = "downloading"), r.copy(state = "partial"), r.copy(raise = Areas.Record.Raise(8, 12, 12, deferred = true)),
            r.copy(parts = Areas.Record.Parts(3, 1)), r.copy(parts = Areas.Record.Parts(3, 1, updating = true)),
        )) assertFalse(standings.of(x)!!.speaks, "$x")
        // A source that does not say its versions: what is missing is known, what is newer is not.
        offered = offered - BlockLayer.MAP
        assertEquals(listOf<Any?>(true, null, 0), standings.of(r)!!.let { listOf(it.speaks, it.newerIn, it.missing) })
        assertNull(outdatedBy(standings.of(r)))
        // Nor of a block that came before the source named any.
        offered = offered + (BlockLayer.MAP to "s/osm@v1")
        assertEquals(emptySet(), standings.of(r)!!.newerIn)
        val old = store.all().first { it.layer == BlockLayer.MAP && !it.key.isTrunk }
        store.delete(old.id)
        store.commit(BlockContent(old.key, BlockGather.metaOf("s/osm"), clock, tiles(old.key, 12)))
        assertEquals(listOf<Any?>(true, null, 0), standings.of(r)!!.let { listOf(it.speaks, it.newerIn, it.missing) })
        val unread = AreaStandings(BlockStore(File(dir, "other")), held, wanted, { offered }, { null }, { _, _ -> emptyList() }, { false })
        assertNull(unread.of(r), "the files are not listed yet")
    }

    /** What an older app fetched beside a map has holes where the map answered. Its row says so once the map is gone. */
    @Test
    fun aRemovedMapMakesItsAreaSpeak() {
        val r = record(blocksOnly = false).copy(moved = true)
        list = listOf(r)
        val byMap = wanted.asks(r).walk().map { it.first }.filter { it.layer == BlockLayer.MAP && !it.isTrunk }.toSet()
        fill(r, without = { it in byMap })
        assertNull(standings.of(r), "its record speaks while the map is there")
        assertEquals(emptyList(), leftByMap(list, bonneville), "another map than the one over it")
        for (x in listOf(r.copy(state = "partial"), r.copy(pack = "rainier"), r.copy(blocksOnly = true))) assertEquals(emptyList(), leftByMap(listOf(x), rainier))
        assertEquals(listOf(r.id), leftByMap(list, rainier))
        // The mark lasts, and is not there for the others.
        val left = Areas.Record.parse(MiniJson.parseObject(MiniJson.encode(r.copy(byBlocks = true).json())))
        assertTrue(left.byBlocks)
        assertFalse("byBlocks" in r.json())
        list = listOf(left)
        // Still mounted, as between the mark and the removal: nothing is missing.
        maps = object : AreaStandings.Maps {
            override val id = "m"
            override fun stores(layer: BlockLayer, z: Int, x: Int, y: Int, ground: PackBounds) = layer == BlockLayer.MAP && BlockKey.of(layer, z, x, y) in byMap
        }
        assertEquals(listOf<Any>(true, 0), standings.of(left)!!.let { listOf(it.speaks, it.missing) })
        maps = null
        val s = standings.of(left)!!
        assertEquals(listOf<Any?>(true, byMap.size, byMap.size, null), listOf(s.speaks, s.missing, s.lacking, s.newerIn))
        assertTrue(s.share!! < 1.0)
        // A tile that lies loose is on the phone.
        val key = byMap.first()
        BlockTiles.forEach(key, 12) { z, x, y -> cache.put("s/osm@v1/$z/$x/$y.${key.layer.ext}", byteArrayOf(1)) }
        clock += 3_600_000
        assertEquals(listOf(byMap.size, byMap.size - 1), standings.of(left)!!.let { listOf(it.missing, it.lacking) })
    }
}
