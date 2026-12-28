package io.github.jasondorjeshort.dystopo.app.areas

import io.github.jasondorjeshort.dystopo.app.blocks.BlockStore
import io.github.jasondorjeshort.dystopo.app.online.Between
import io.github.jasondorjeshort.dystopo.app.online.BothStores
import io.github.jasondorjeshort.dystopo.app.online.HeldReader
import io.github.jasondorjeshort.dystopo.app.online.LooseTiles
import io.github.jasondorjeshort.dystopo.app.online.SchemaMarks
import io.github.jasondorjeshort.dystopo.app.online.TileCache
import io.github.jasondorjeshort.dystopo.areas.AreaOfInterest
import io.github.jasondorjeshort.dystopo.areas.AreaPins
import io.github.jasondorjeshort.dystopo.areas.AreaShape
import io.github.jasondorjeshort.dystopo.areas.BlockContent
import io.github.jasondorjeshort.dystopo.areas.BlockCopy
import io.github.jasondorjeshort.dystopo.areas.BlockKey
import io.github.jasondorjeshort.dystopo.areas.BlockLayer
import io.github.jasondorjeshort.dystopo.areas.BlockMeta
import io.github.jasondorjeshort.dystopo.areas.BlockPick
import io.github.jasondorjeshort.dystopo.areas.BlockTile
import io.github.jasondorjeshort.dystopo.areas.BlockTiles
import io.github.jasondorjeshort.dystopo.areas.BlockVersion
import io.github.jasondorjeshort.dystopo.areas.CellKey
import io.github.jasondorjeshort.dystopo.areas.CellRecord
import io.github.jasondorjeshort.dystopo.areas.Cells
import io.github.jasondorjeshort.dystopo.areas.MapSchema
import io.github.jasondorjeshort.dystopo.areas.OwnGround
import io.github.jasondorjeshort.dystopo.areas.TileSet
import io.github.jasondorjeshort.dystopo.geo.WebMercator
import io.github.jasondorjeshort.dystopo.packs.HeldBlock
import io.github.jasondorjeshort.dystopo.packs.HeldHere
import io.github.jasondorjeshort.dystopo.packs.HeldPart
import io.github.jasondorjeshort.dystopo.packs.PackBounds
import io.github.jasondorjeshort.dystopo.packs.PackPrecedence
import io.github.jasondorjeshort.dystopo.pmtiles.MiniJson
import java.io.File
import java.nio.file.Files
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** T572a: whose a loose tile inside an area is, and what an area holds of tiles in either store ([AreaCopies]). Mount Rainier's south side, public. */
class LooseTilesOfAreaTest {
    private val dir: File = Files.createTempDirectory("loose-of-area").toFile()
    private val cache = TileCache(File(dir, "tiles"), 1L shl 26)
    private val store = BlockStore(File(dir, "blocks"))
    private val schemas = HashMap<String, MapSchema>()
    private val marks = object : SchemaMarks {
        override fun mark(tileKey: String, schema: MapSchema) { schemas[tileKey] = schema }
        override fun schemaOf(tileKey: String) = if ("/osm" in tileKey) schemas[tileKey] ?: MapSchema.UNKNOWN else null
    }
    private val held = BothStores(store, LooseTiles(cache, { CachedRows().also { r -> cache.forEachKey { r.add(it) } } }) { marks })
    private val dates = HashMap<Pair<CellKey, String>, Long>()

    @AfterTest
    fun cleanup() {
        store.close()
        dir.deleteRecursively()
    }

    private val block = BlockKey(BlockLayer.MAP, 11, 330, 720)
    private val osm = "s/osm@v1"
    private val dem = "s/dem@20261201T000000"

    /** The box of [block], a little inside its edges. */
    private val box = PackBounds(
        WebMercator.xToLon(330.001, 11), WebMercator.yToLat(720.999, 11), WebMercator.xToLon(330.999, 11), WebMercator.yToLat(720.001, 11),
    )

    private fun record(top: Int = 14, demTop: Int? = null, state: String = "partial", blocksOnly: Boolean = false): Areas.Record {
        val area = AreaOfInterest(AreaShape.Box(box.minLon, box.minLat, box.maxLon, box.maxLat), 8, top, "Paradise", demTop)
        return Areas.Record(area.id, "Paradise", area, 500, state = state, source = "s", blocksOnly = blocksOnly)
    }

    private val demKeys = listOf(BlockKey(BlockLayer.ELEVATION, 13, 1320, 2880), BlockKey(BlockLayer.ELEVATION, 13, 1323, 2883), BlockKey(BlockLayer.ELEVATION, 12, 660, 1440))
    private val trunk = BlockKey(BlockLayer.MAP, 9, 82, 180)

    private fun copies(r: Areas.Record, osm: List<String> = listOf(this.osm), dem: List<String> = listOf(this.dem), ledger: Boolean = true, log: FetchedLog? = null, reader: BothStores = held) = AreaCopies(
        r, mapOf("osm" to osm, "dem" to dem), reader, { AreaPins.cover(r.area) },
        { c -> if (!ledger) null else dates.filterKeys { it.first == c }.map { (k, at) -> CellRecord(c, k.second, at) } },
        { log }, r.state == "done" || r.heldInPart,
    )

    private fun put(copy: String, z: Int, x: Int, y: Int, schema: MapSchema? = MapSchema.OUTDOORS) {
        val key = "$copy/$z/$x/$y.${if ("/dem" in copy) "png" else "pbf"}"
        cache.put(key, byteArrayOf(z.toByte(), x.toByte(), y.toByte()))
        if (schema != null && "/osm" in copy) schemas[key] = schema
    }

    private fun fill(copy: String, key: BlockKey, depth: Int = key.deepest, schema: MapSchema? = MapSchema.OUTDOORS) = BlockTiles.forEach(key, depth) { z, x, y -> put(copy, z, x, y, schema) }

    private fun fetched(copy: String, z: Int, x: Int, y: Int, at: Long) {
        dates[Cells.keyOf(copy.substringBefore('/'), copy.substringAfter('/').substringBefore('@'), z, x, y) to copy.substringAfter('@', "")] = at
    }

    /** T573b: an area that an older app saved in parts has the blocks of its first part whole, before the mover came to it and after. */
    @Test
    fun anAreaInPartsHasItsFirstBlockWhole() {
        val next = BlockKey(BlockLayer.MAP, 11, 331, 720)
        val east = WebMercator.xToLon(331.999, 11)
        val area = AreaOfInterest(AreaShape.Box(box.minLon, box.minLat, east, box.maxLat), 8, 14, "Paradise", 13)
        val r = Areas.Record(area.id, "Paradise", area, 500, state = "partial", source = "s", heldInPart = true)
        fill(osm, block)
        fill(osm, next, 13)
        val heights = (1320..1323).flatMap { x -> (2880..2883).map { y -> BlockKey(BlockLayer.ELEVATION, 13, x, y) } }
        for (k in heights) fill(dem, k, 13)
        val list = listOf(r)
        var changes = 0L
        fun whole(): Set<io.github.jasondorjeshort.dystopo.app.routing.Square> {
            val c = copies(r)
            return io.github.jasondorjeshort.dystopo.app.search.WholeBlocks({ k -> HeldBlock.of(k, c.partsOf(k)) }, { changes }, { list }).of(r, wait = true).squares
        }
        val first = setOf(io.github.jasondorjeshort.dystopo.app.routing.Square(330, 720))
        assertEquals(first, whole())
        for ((k, depth) in listOf(block to 14, next to 13) + heights.map { it to 13 }) {
            val route = if (k.layer == BlockLayer.MAP) osm else dem
            val tiles = tilesOf(BlockTiles.whole(k, depth), k)
            val (dataset, version) = route.split('@')
            val content = BlockContent(k, BlockMeta.of(dataset, BlockVersion(version)), 7, tiles.associate { (z, x, y) -> BlockTiles.index(k, z, x, y) to BlockTile(byteArrayOf(1), if (k.layer == BlockLayer.MAP) MapSchema.OUTDOORS else MapSchema.UNKNOWN) })
            if (k == next) store.stage(content) else store.commit(content)
            for ((z, x, y) in tiles) cache.remove("$route/$z/$x/$y.${if (k.layer == BlockLayer.MAP) "pbf" else "png"}")
            changes++
            assertEquals(first, whole(), "$k moved")
        }
    }

    private fun tilesOf(t: BlockTiles, key: BlockKey = block) = ArrayList<Triple<Int, Int, Int>>().also { l -> BlockTiles.forEach(key, key.holds) { z, x, y -> if (t.has(BlockTiles.index(key, z, x, y))) l += Triple(z, x, y) } }.toSet()

    @Test
    fun aPausedAreasTilesAreItsOwn() {
        // Its download got the z11 to z13 of the block and stopped; two z14s were only looked at, one of them in no fetched cell.
        fill(osm, block, 13)
        for ((z, x, y) in tilesOf(BlockTiles.whole(block, 13))) fetched(osm, z, x, y, 1_000)
        put(osm, 14, 2640, 5760)
        put(osm, 14, 2647, 5767)
        val r = record()
        val c = copies(r)
        assertEquals(tilesOf(BlockTiles.whole(block, 13)), tilesOf(c.looseTilesOf(osm, block)), "the two that were viewed are not its")
        assertEquals(BlockTiles.whole(block, 13), c.partsOf(block).single().tiles)
        assertEquals(1_000, c.partsOf(block).single().copy.fetchedAtMs)
        assertFalse(c.holding().cells!!(io.github.jasondorjeshort.dystopo.packs.Holdings.Role.VECTOR, 14, 2640, 5760))
        assertTrue(c.holding().cells!!(io.github.jasondorjeshort.dystopo.packs.Holdings.Role.VECTOR, 13, 1320, 2880))
        // The one its log names is its own.
        val log = FetchedLog().apply { add("osm", 14, 2640, 5760, 3) }
        assertEquals(tilesOf(BlockTiles.whole(block, 13)) + Triple(14, 2640, 5760), tilesOf(copies(r, log = log).looseTilesOf(osm, block)))
        // While the ledger cannot say, all of them, as before.
        assertEquals(tilesOf(BlockTiles.whole(block, 13)) + Triple(14, 2640, 5760) + Triple(14, 2647, 5767), tilesOf(copies(r, ledger = false).looseTilesOf(osm, block)))
        // A block that is there whole is its own with no date anywhere; so is a trunk tile.
        dates.clear()
        assertEquals(BlockTiles(), copies(r).looseTilesOf(osm, block))
        fill(osm, block)
        assertEquals(BlockTiles.whole(block, 14), copies(r).looseTilesOf(osm, block))
        put(osm, 9, 82, 180)
        assertEquals(1, copies(r).looseTilesOf(osm, trunk).count)
    }

    /** T573b: the parts an older app saved may have come before the ledger knew any date: what is there is the area's all the same. */
    @Test
    fun whatAnOlderAppSavedInPartsIsItsOwn() {
        fill(osm, block, 13)
        assertEquals(BlockTiles(), copies(record()).looseTilesOf(osm, block), "viewed, for all that anybody knows")
        val r = record().copy(heldInPart = true)
        assertEquals(BlockTiles.whole(block, 13), copies(r).looseTilesOf(osm, block))
        assertEquals(BlockTiles.whole(block, 13), copies(r).partsOf(block).single().tiles)
        assertEquals(BlockTiles(), copies(r.copy(blocksOnly = true)).looseTilesOf(osm, block))
    }

    @Test
    fun anAreaInBlocksHasNoLooseTile() {
        fill(osm, block)
        for ((z, x, y) in tilesOf(BlockTiles.whole(block, 14))) fetched(osm, z, x, y, 1_000)
        for (state in listOf("done", "partial")) {
            val c = copies(record(state = state, blocksOnly = true))
            assertEquals(BlockTiles(), c.looseTilesOf(osm, block), state)
            assertEquals(emptyList(), c.partsOf(block), state)
        }
        store.commit(BlockContent(block, BlockMeta.of("s/osm", BlockVersion("v1")), 7, tilesOf(BlockTiles.whole(block, 12)).associate { (z, x, y) -> BlockTiles.index(block, z, x, y) to BlockTile(byteArrayOf(1), MapSchema.OUTDOORS) }))
        val p = copies(record(state = "done", blocksOnly = true)).partsOf(block).single()
        assertEquals(BlockTiles.whole(block, 12), p.tiles)
        assertEquals(listOf<Any?>(12, BlockPick.RANK_OUTDOORS, 7L), listOf(p.copy.depth, p.copy.rank, p.copy.fetchedAtMs))
        // One without the mark has both, as one copy.
        assertEquals(BlockTiles.whole(block, 14), copies(record(state = "done")).partsOf(block).single().tiles)
    }

    @Test
    fun anUnfinishedAreaRanksByWhatItHas() {
        // Asked to z14, and only z13 came: a copy whole to z14 is better, whatever this one was asked for.
        val key = demKeys[0]
        put(dem, 13, 1320, 2880)
        fetched(dem, 13, 1320, 2880, 1_000)
        val p = copies(record()).partsOf(key).single()
        assertEquals(listOf<Any?>(13, 13), listOf(p.copy.depth, p.copy.rank))
        val whole = HeldPart(BlockCopy("t/dem@a", "t/dem", 14, 14, BlockVersion("a"), 1), BlockTiles.whole(key, 14), setOf("map"))
        assertEquals("t/dem@a", HeldBlock.of(key, listOf(p, whole)).pick!!.copy.id)
        // The rank of the map is of its own tiles: a public tile that was only viewed does not take the mark away.
        fill(osm, block, 13)
        for ((z, x, y) in tilesOf(BlockTiles.whole(block, 13))) fetched(osm, z, x, y, 1_000)
        put(osm, 14, 2640, 5760, MapSchema.PUBLIC)
        assertEquals(BlockPick.RANK_OUTDOORS, copies(record()).partsOf(block).single().copy.rank)
    }

    /** What an area held of [key] before T572a (`Areas.areaHolding` at 0d9f4ff2e), over the loose tiles. */
    private fun before(r: Areas.Record, held: HeldReader, copies: List<String>, key: BlockKey): List<HeldPart> {
        val a = r.area
        val cover: Map<Int, TileSet> = AreaPins.cover(a)
        val elevation = key.layer == BlockLayer.ELEVATION
        val ext = if (elevation) "png" else "pbf"
        val mine = ArrayList<Triple<Int, Int, Int>>()
        BlockTiles.forEach(key, minOf(key.holds, a.maxZoom)) { z, x, y -> if ((!elevation || z <= (a.demMaxZoom ?: a.maxZoom)) && cover[z]?.contains(x, y) == true) mine += Triple(z, x, y) }
        return copies.mapNotNull { copy ->
            val has = held.hasEach(copy, mine, ext)
            val there = mine.filterIndexed { i, _ -> has[i] }
            val (z, x, y) = there.lastOrNull() ?: return@mapNotNull null
            val tiles = there.fold(BlockTiles()) { t, (tz, tx, ty) -> t.plus(BlockTiles.index(key, tz, tx, ty)) }
            val version = copy.substringAfter('@', "")
            val at = dates[Cells.keyOf(copy.substringBefore('/'), key.layer.route, z, x, y) to version]
            val rank = if (elevation) a.demMaxZoom ?: a.maxZoom else BlockPick.schemaRank(key) { tz, tx, ty -> held.schema(copy, tz, tx, ty, ext) }
            HeldPart(BlockCopy(copy, copy.substringBefore('@'), tiles.depth(key), rank, BlockVersion(version.ifEmpty { null }, PackPrecedence.versionMs(version)), at?.takeIf { it > 0 } ?: r.createdAt), tiles, setOf("area:${r.id}"))
        }
    }

    /**
     * An area finished before T572a, some of its tiles gone and others only viewed, in several copies with and without dates and
     * marks: the same parts, so the same pick, and the same tiles by the same copies. Route pieces and search shards are named by
     * the content of the tiles the picks give, so each stays the one it was.
     */
    @Test
    fun aFinishedOldAreaKeepsEveryPick() {
        val osms = listOf(osm, "s/osm@v2", "s/osm")
        val dems = listOf(dem, "s/dem")
        var parts = 0
        for (seed in 1..12) {
            val rnd = Random(seed)
            cache.clear()
            schemas.clear()
            dates.clear()
            val r = record(top = if (seed % 2 == 0) 14 else 15, demTop = if (seed % 3 == 0) 13 else null, state = "done")
            for (key in demKeys + block + trunk) for (copy in if (key.layer == BlockLayer.MAP) osms else dems) {
                val share = listOf(0.0, 0.3, 0.9, 1.0).random(rnd)
                BlockTiles.forEach(key, key.holds) { z, x, y ->
                    if (rnd.nextDouble() < share) put(copy, z, x, y, listOf(MapSchema.OUTDOORS, MapSchema.OUTDOORS, MapSchema.PUBLIC, null).random(rnd))
                    if (rnd.nextInt(3) == 0) fetched(copy, z, x, y, rnd.nextLong(0, 5_000))
                }
            }
            val now = copies(r, osms, dems)
            for (key in demKeys + block + trunk) {
                val was = HeldBlock.of(key, before(r, held.loose, if (key.layer == BlockLayer.MAP) osms else dems, key))
                val block = HeldBlock.of(key, now.partsOf(key))
                assertEquals(was.id, block.id, "seed $seed $key")
                assertEquals(was.parts.map { it.copy to it.tiles }, block.parts.map { it.copy to it.tiles }, "seed $seed $key")
                parts += was.parts.size
                val ext = if (key.layer == BlockLayer.MAP) "pbf" else "png"
                BlockTiles.forEach(key, key.holds) { z, x, y ->
                    fun tile(b: HeldBlock, from: HeldReader) = b.holders(z, x, y).firstOrNull()?.let { from.hash(it.copy.id, z, x, y, ext)?.toList() }
                    assertEquals(tile(was, held.loose), tile(block, held), "seed $seed $z/$x/$y")
                }
            }
        }
        assertTrue(parts > 60, "$parts parts compared")
    }

    @Test
    fun aMissingBlockIsNotHeldForTheChip() {
        val top = 13
        fun chip(): HeldHere.Verdict {
            val r = record(top = top)
            val h = copies(r).holding()
            val here = HeldHere.Holding("Paradise", HeldHere.Kind.AREA, box, top, top, routing = false, cells = AreaCopies.byTiles(h, OwnGround(r.area), top, wide = false))
            return HeldHere.held(box, HeldHere.Ask("less", routing = false), listOf(here)).verdict
        }
        assertEquals(HeldHere.Verdict.NOTHING, chip())
        fill(osm, block, top)
        assertEquals(HeldHere.Verdict.NOTHING, chip(), "the map without the elevation under it")
        for (y in 2880..2883) for (x in 1320..1323) if (x != 1322 || y != 2881) put(dem, 13, x, y)
        assertEquals(HeldHere.Verdict.PART, chip(), "one elevation block is missing")
        put(dem, 13, 1322, 2881)
        assertEquals(HeldHere.Verdict.ALL, chip())
    }

    /** The area at Full detail as the chip takes it (`Areas.holdings`), all of it in blocks; one that lacks a map tile of [without] is kept aside. */
    private fun fullDetail(vararg without: Triple<Int, Int, Int>): HeldHere.Holding {
        fun content(key: BlockKey, set: String, version: String, tiles: Set<Triple<Int, Int, Int>>) =
            BlockContent(key, BlockMeta.of(set, BlockVersion(version)), 7, tiles.associate { (z, x, y) -> BlockTiles.index(key, z, x, y) to BlockTile(byteArrayOf(1), MapSchema.OUTDOORS) })
        content(block, "s/osm", "v1", tilesOf(BlockTiles.whole(block, 14)) - without.toSet()).let { if (without.isEmpty()) store.commit(it) else store.stage(it) }
        for (z in 11..13) for (y in (720 shl (z - 11)) until (721 shl (z - 11))) for (x in (330 shl (z - 11)) until (331 shl (z - 11))) {
            val key = BlockKey(BlockLayer.ELEVATION, z, x, y)
            store.commit(content(key, "s/dem", "20261201T000000", tilesOf(BlockTiles.whole(key, key.deepest), key)))
        }
        val r = record(top = 15, state = "done", blocksOnly = true)
        return TiledAreas().holding(copies(r).holding(), r.area, whole = true, held.changes)
    }

    /** Full detail asks to z15, where no source has a map tile: held is the map to its deepest level, z14, and the elevation to z15. */
    @Test
    fun fullDetailIsHeldWithTheMapToItsDeepestLevel() {
        val here = fullDetail()
        assertTrue(here.cells!!(14, 2640, 5760), "the map's deepest level")
        assertTrue(here.cells!!(15, 5280, 11520), "past it, by the map tile above")
        assertTrue(here.cells!!(11, 330, 720), "the whole square")
        assertEquals(HeldHere.Verdict.ALL, HeldHere.held(box, HeldHere.Ask("full", routing = false), listOf(here)).verdict)
    }

    /** One map tile of the deepest level is missing: the area is not held there, nor in any square above it; beside it, it is. */
    @Test
    fun fullDetailIsNotHeldWhereATileOfTheDeepestLevelIsMissing() {
        val here = fullDetail(without = arrayOf(Triple(14, 2643, 5762)))
        for ((z, x, y) in listOf(Triple(11, 330, 720), Triple(12, 660, 1440), Triple(13, 1321, 2881), Triple(14, 2643, 5762), Triple(15, 5286, 11524)))
            assertFalse(here.cells!!(z, x, y), "$z/$x/$y")
        assertTrue(here.cells!!(14, 2642, 5762), "the tile beside it")
        val held = HeldHere.held(box, HeldHere.Ask("full", routing = false), listOf(here))
        assertEquals(HeldHere.Verdict.PART, held.verdict)
        assertEquals(63.0 / 64, held.shareAtDetail)
    }

    @Test
    fun theMarkIsWrittenOnlyWhenSetAndAnOlderAppDropsIt() {
        val plain = record()
        assertFalse("blocksOnly" in plain.json())
        assertFalse(Areas.Record.parse(MiniJson.parseObject(MiniJson.encode(plain.json()))).blocksOnly)
        val marked = record(state = "done", blocksOnly = true)
        val text = MiniJson.encode(marked.json())
        assertTrue(Areas.Record.parse(MiniJson.parseObject(text)).blocksOnly)
        // v0.1.55 reads the record and writes it again with a download of its own, which makes loose tiles.
        val older = MiniJson.encode(V055.Record.parse(MiniJson.parseObject(text)).json())
        val back = Areas.Record.parse(MiniJson.parseObject(older))
        assertFalse(back.blocksOnly)
        fill(osm, block)
        fun evicted(r: Areas.Record): Int {
            val pins = AreaPins(listOf(AreaPins.cover(r.area)), inBlocks = listOf(r.blocksOnly))
            cache.keep = { pins.isPinned(it) }
            cache.resize(0)
            return 85 - cache.keyCount(osm)
        }
        assertEquals(0, evicted(back), "none of its loose tiles goes")
        assertEquals(BlockTiles.whole(block, 14), copies(back).looseTilesOf(osm, block))
        assertEquals(85, evicted(marked), "what is loose inside an area in blocks was only viewed")
    }

    @Test
    fun theMarkOutlivesARestartAndAChangeOfDetail() {
        val book = WantBook(Random(3))
        val marked = record(top = 13, state = "done", blocksOnly = true)
        assertTrue(book.sync(listOf(marked)))
        val again = WantBook(Random(4)).adopt(io.github.jasondorjeshort.dystopo.areas.WantStore.decode(book.store.encode()))
        assertTrue(again.single().blocksOnly)
        val raised = marked.area.withZooms(8, 14, null)
        val more = marked.copy(id = raised.id, area = raised, raise = Areas.Record.Raise.of(marked.area, false))
        assertTrue(Areas.Record.parse(MiniJson.parseObject(MiniJson.encode(more.json()))).blocksOnly)
        assertFalse(WantBook(Random(5)).let { b -> b.sync(listOf(record(state = "done"))); WantBook(Random(6)).adopt(b.store) }.single().blocksOnly)
    }

    /** A download moves its tiles into a block while a pick is made: the area holds them all through. */
    @Test
    fun aTileThatMovesMeanwhileIsStillTheAreas() {
        val between = Between(held.loose)
        val c = copies(record(), reader = BothStores(store, between))
        fun content(depth: Int) = BlockContent(block, BlockMeta.of("s/osm", BlockVersion("v1")), 7, tilesOf(BlockTiles.whole(block, depth)).associate { (z, x, y) -> BlockTiles.index(block, z, x, y) to BlockTile(byteArrayOf(1), MapSchema.OUTDOORS) })
        fun moves(depth: Int) {
            store.delete(store.all().map { it.id })
            fill(osm, block)
            between.then = { store.commit(content(depth)); for ((z, x, y) in tilesOf(BlockTiles.whole(block, depth))) cache.remove("$osm/$z/$x/$y.pbf") }
        }
        moves(14)
        val parts = c.partsOf(block)
        val holding = c.holding()
        moves(14)
        val holds = holding.cells!!(io.github.jasondorjeshort.dystopo.packs.Holdings.Role.VECTOR, 11, 330, 720)
        // Its root alone moves: the rest is the area's because the block is there whole.
        moves(11)
        val loose = c.looseTilesOf(osm, block)
        assertEquals(listOf<Any?>(BlockTiles.whole(block, 14), true, BlockTiles.whole(block, 14) - BlockTiles.whole(block, 11)), listOf(parts.singleOrNull()?.tiles, holds, loose))
    }

    private fun TileCache.keyCount(copy: String): Int { var n = 0; forEachKey { if (it.startsWith("$copy/")) n++ }; return n }

    private fun takesOf(r: Areas.Record): (BlockLayer) -> Map<Int, TileSet> = WantedBlocks { listOf(r) }.let { w -> { w.takesAtMost(r, it) } }

    /**
     * The area asks for its elevation in the map's cells of 8 by 8, and its download takes cells of 4 by 4. What lies loose between the
     * two was only viewed and does not hold the mark back; what the download takes does, wherever in its cells it is.
     */
    @Test
    fun elevationBesideWhatADownloadTakesIsNoLooseTile() {
        val a = AreaOfInterest(AreaShape.Box(WebMercator.xToLon(330.3, 11), WebMercator.yToLat(720.35, 11), WebMercator.xToLon(330.35, 11), WebMercator.yToLat(720.3, 11)), 8, 14, "Paradise", null)
        val r = Areas.Record(a.id, "Paradise", a, 500, state = "done", source = "s")
        val c = AreaCopies(r, mapOf("osm" to listOf(osm), "dem" to listOf(dem)), held, { Areas.pinCover(a) }, { emptyList() }, { null }, true)
        fun marked(copy: String, z: Int, x: Int, y: Int): Boolean {
            put(copy, z, x, y)
            assertTrue(Areas.pinCover(a).getValue(z).contains(x, y), "$z/$x/$y is asked for")
            return blocksOnlyAfter(r, looseLeft = false) { c.anyLoose(takesOf(r)) }.also { cache.remove("$copy/$z/$x/$y.${if (copy == dem) "png" else "pbf"}") }
        }
        assertTrue(marked(dem, 13, 1324, 2880), "beside its cells")
        assertTrue(marked(dem, 14, 2644, 5760))
        assertFalse(marked(dem, 13, 1323, 2883), "the far corner of its cell")
        assertFalse(marked(dem, 14, 2643, 5763))
        assertFalse(marked(osm, 14, 2644, 5760), "a map tile there is taken")
        assertFalse(marked(osm, 14, 2642, 5762))
    }

    /** The area pins from z0 on and its download begins at z8, the elevation at z6. What lies above that is loose from any view. */
    @Test
    fun overviewTilesOfAViewAreNoLooseTilesOfTheArea() {
        val done = record(state = "done")
        fun mark(r: Areas.Record = done) = blocksOnlyAfter(r, looseLeft = false) { copies(r).anyLoose(takesOf(r)) }
        for (z in 0..7) put(osm, z, 330 shr (11 - z), 720 shr (11 - z))
        for (z in 0..5) put(dem, z, 330 shr (11 - z), 720 shr (11 - z))
        for (z in 0..7) assertTrue(AreaPins.cover(done.area).getValue(z).contains(330 shr (11 - z), 720 shr (11 - z)), "z$z is asked for")
        assertTrue(mark())
        for ((copy, z) in listOf(osm to 8, dem to 6, dem to 7, dem to 8)) {
            put(copy, z, 330 shr (11 - z), 720 shr (11 - z))
            assertFalse(mark(), "$copy z$z")
            cache.remove("$copy/$z/${330 shr (11 - z)}/${720 shr (11 - z)}.${if (copy == dem) "png" else "pbf"}")
        }
        // A roads row is z7 alone, and that is its own.
        val a = done.area.withZooms(7, 7)
        assertFalse(mark(Areas.Record(a.id, "Roads", a, 500, state = "done", source = "s")))
    }

    /** The mark says that no loose tile is the area's: a run sets it only where none lies in the area at all. */
    @Test
    fun noMarkWhileALooseTileIsWanted() {
        val done = record(state = "done")
        fun mark(r: Areas.Record, looseLeft: Boolean = false) = blocksOnlyAfter(r, looseLeft) { copies(r).anyLoose(takesOf(r)) }
        assertTrue(mark(done), "nothing is loose")
        put(osm, 14, 2640, 5760)
        assertFalse(mark(done), "an old area's tile, or one that was viewed")
        cache.remove("$osm/14/2640/5760.pbf")
        put(dem, 13, 1320, 2880)
        assertFalse(mark(done), "its elevation too")
        cache.remove("$dem/13/1320/2880.png")
        put(dem, 15, 5280, 11520)
        put("s/osm@v0", 14, 2640, 5760)
        put(osm, 14, 100, 100)
        assertTrue(mark(done), "what it does not ask for, and a copy it does not read")
        // A run that did not end whole sets none, and keeps the one there is while it lost nothing.
        assertFalse(mark(done.copy(state = "partial")))
        assertTrue(mark(done.copy(state = "partial", blocksOnly = true)))
        assertFalse(mark(done.copy(state = "partial", blocksOnly = true), looseLeft = true), "a loose tile may be the only copy")
    }

    /**
     * An area in blocks alone, then an older app put over this one, which sees no block and downloads the area again; then this one. The
     * older app writes the record without the mark, so every tile it brought stays the area's and is not evicted.
     */
    @Test
    fun afterAnOlderAppFilledIt() {
        val marked = record(state = "done", blocksOnly = true)
        store.commit(BlockContent(block, BlockMeta.of("s/osm", BlockVersion("v1")), 7, mapOf(0 to BlockTile(byteArrayOf(1), MapSchema.OUTDOORS))))
        val older = Areas.Record.parse(MiniJson.parseObject(MiniJson.encode(V055.Record.parse(MiniJson.parseObject(MiniJson.encode(marked.json()))).json())))
        fill("s/osm@v2", block)
        val c = copies(older, osm = listOf("s/osm@v2", osm))
        assertEquals(BlockTiles.whole(block, 14), c.looseTilesOf("s/osm@v2", block))
        assertFalse(blocksOnlyAfter(older, looseLeft = false) { c.anyLoose(takesOf(older)) })
        val pins = AreaPins(listOf(AreaPins.cover(older.area)), inBlocks = listOf(older.blocksOnly))
        cache.keep = { pins.isPinned(it) }
        cache.resize(0)
        assertEquals(85, cache.keyCount("s/osm@v2"), "with no room at all every one is there")
    }
}
