package io.github.jasondorjeshort.dystopo.app.areas

import io.github.jasondorjeshort.dystopo.app.blocks.BlockGather
import io.github.jasondorjeshort.dystopo.app.blocks.BlockStore
import io.github.jasondorjeshort.dystopo.app.blocks.MoveCounts
import io.github.jasondorjeshort.dystopo.app.blocks.ext
import io.github.jasondorjeshort.dystopo.app.online.BothStores
import io.github.jasondorjeshort.dystopo.app.online.LooseTiles
import io.github.jasondorjeshort.dystopo.app.online.SchemaMarks
import io.github.jasondorjeshort.dystopo.app.online.TileCache
import io.github.jasondorjeshort.dystopo.areas.AreaAsk
import io.github.jasondorjeshort.dystopo.areas.AreaManifest
import io.github.jasondorjeshort.dystopo.areas.AreaOfInterest
import io.github.jasondorjeshort.dystopo.areas.AreaShape
import io.github.jasondorjeshort.dystopo.areas.BlockClock
import io.github.jasondorjeshort.dystopo.areas.BlockContent
import io.github.jasondorjeshort.dystopo.areas.BlockKey
import io.github.jasondorjeshort.dystopo.areas.BlockLayer
import io.github.jasondorjeshort.dystopo.areas.BlockPlan
import io.github.jasondorjeshort.dystopo.areas.BlockSet
import io.github.jasondorjeshort.dystopo.areas.BlockTile
import io.github.jasondorjeshort.dystopo.areas.BlockTiles
import io.github.jasondorjeshort.dystopo.areas.BlockVersion
import io.github.jasondorjeshort.dystopo.areas.SourceOffer
import io.github.jasondorjeshort.dystopo.areas.MapSchema
import io.github.jasondorjeshort.dystopo.areas.OwnGround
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
        val area = AreaOfInterest(AreaShape.Box(box.minLon, box.minLat, box.maxLon, box.maxLat), 8, top, "Rainier")
        return Areas.Record(area.id, "Rainier", area, 500, state = "done", source = "s", blocksOnly = blocksOnly)
    }

    private var list = listOf(record())
    private var offered = mapOf(BlockLayer.MAP to "s/osm@v1", BlockLayer.ELEVATION to "s/dem@d1")
    private var pending = emptySet<String>()
    private var maps: AreaStandings.Maps? = null
    private var clock = BlockClock.WRITTEN_MS + 1_000_000L * 1000
    /** T636: how long a count takes, by the test's own clock: by the PC's, a count of over half a second on a busy one rested past the next look, 10 s on. */
    private var tookMs = 0L
    private var ns = 0L
    private val wanted = WantedBlocks { list }
    private val standings = AreaStandings(
        store, held, wanted, { offered }, { maps }, { _, layer -> listOf("s/${layer.route}@${if (layer == BlockLayer.MAP) "v1" else "d1"}") }, { it in pending }, now = { clock += 10_000; clock }, nanos = { ns += tookMs * 1_000_000; ns },
    ).also { store.warm() }

    private fun tiles(key: BlockKey, depth: Int) = (0 until BlockTiles.whole(key, depth).count).associateWith { BlockTile(byteArrayOf(1, 2, it.toByte()), if (key.layer == BlockLayer.MAP) MapSchema.OUTDOORS else MapSchema.UNKNOWN) }

    /** All that a download of [r] takes, but what [without] names. */
    private fun fill(r: Areas.Record, without: (BlockKey) -> Boolean = { false }) {
        for ((k, depth) in wanted.asks(r).walk()) if (!without(k)) store.commit(BlockContent(k, BlockGather.metaOf("s/${k.layer.route}@${if (k.layer == BlockLayer.MAP) "v1" else "d1"}"), clock, tiles(k, depth)))
    }

    private fun ground(r: Areas.Record) = OwnGround(AreaAsk.of(r.area))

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
        val gone = store.all().first { !it.key.isTrunk && ground(r).tiles(it.key, 12) == BlockTiles.whole(it.key, 12) }
        val n = store.tilesOf(gone).count
        assertTrue(store.delete(gone.id))
        assertEquals(listOf<Any>(1, 1, 0, met.tiles - n), standings.of(r)!!.let { listOf(it.missing, it.lacking, it.newer, it.tilesHeld) })
        store.stage(BlockContent(gone.key, gone.meta, clock, tiles(gone.key, 12).filterKeys { it < n - 1 }))
        assertEquals(listOf<Any>(1, 1, met.tiles - 1), standings.of(r)!!.let { listOf(it.missing, it.lacking, it.tilesHeld) })
        assertEquals(MiniJson.parseObject(MiniJson.encode(met.json()))["missing"].toString(), "0")
    }

    /** T618: what the pass that finished an area counted is known at once, and counted all the same. */
    @Test
    fun aFinishedPassSaysHowItStands() {
        val r = list.single()
        fill(r)
        val s = AreaStanding(7, 0, 0, 0, 0, 100L, 100L, 100L, emptySet(), true)
        standings.finished(r, s)
        assertEquals(listOf<Any?>(true, 7, CountMemo.Due.CHANGED), standings.known(r).let { listOf(it.known, it.standing?.blocks, it.due) })
        val counted = standings.of(r)!!
        assertTrue(counted.blocks != 7)
        standings.finished(r, s)
        assertEquals(counted.blocks, standings.known(r).standing?.blocks, "not in the place of a count")
        assertEquals(false, standings.known(r.copy(state = "partial")).known)
    }

    /** T618: what is known without a count, and what makes it old. */
    @Test
    fun whatIsKnownIsNotCounted() {
        val r = list.single()
        fun known(x: Areas.Record = r) = standings.known(x).let { listOf(it.known, it.standing?.missing, it.due) }
        assertEquals(listOf<Any?>(false, null, CountMemo.Due.NOW), known())
        fill(r)
        standings.of(r)
        assertEquals(listOf<Any?>(true, 0, CountMemo.Due.NO), known())
        // Blocks that go, as with another area, and come.
        val gone = store.all().first { !it.key.isTrunk && ground(r).tiles(it.key, 12).count > 0 }
        store.delete(gone.id)
        assertEquals(listOf<Any?>(true, 0, CountMemo.Due.CHANGED), known())
        assertEquals(1, standings.of(r)!!.missing)
        assertEquals(listOf<Any?>(true, 1, CountMemo.Due.NO), known())
        store.commit(BlockContent(gone.key, gone.meta, clock, tiles(gone.key, 12)))
        assertEquals(listOf<Any?>(true, 1, CountMemo.Due.CHANGED), known())
        standings.of(r)
        assertEquals(listOf<Any?>(true, 0, CountMemo.Due.CHANGED), known(r.copy(pinned = !r.pinned)), "shown until the new one is there")
        // Another state, shape, version or source, or a newer version there: not of this area any more.
        for (x in listOf(r.copy(state = "downloading"), r.copy(area = record(top = 11).area), r.copy(source = "t"), r.copy(versions = mapOf("s" to mapOf("osm" to "v2")))))
            assertEquals(listOf<Any?>(false, null, CountMemo.Due.NOW), known(x), "$x")
        offered = offered + (BlockLayer.MAP to "s/osm@v2")
        assertEquals(listOf<Any?>(false, null, CountMemo.Due.NOW), known())
        assertEquals(listOf<Any?>(true, null, CountMemo.Due.NO), known(r.copy(blocksOnly = false)), "its record says it")
    }

    /** T636: a count that took long is shown for twenty times as long though blocks come, and is due and made anew after that; at once where the area is another. */
    @Test
    fun aSlowCountRestsAndIsMadeAnew() {
        val r = list.single()
        fill(r)
        tookMs = 1_100 // it rests for 22 s, and each look is 10 s on
        assertEquals(0, standings.of(r)!!.missing)
        store.delete(store.all().first { !it.key.isTrunk && ground(r).tiles(it.key, 12).count > 0 }.id)
        assertEquals(listOf<Any?>(0, CountMemo.Due.NO), standings.known(r).let { listOf(it.standing?.missing, it.due) }, "10 s on")
        assertEquals(1, standings.of(r.copy(state = "partial"))!!.missing, "its download ended: counted at once")
        tookMs = 0
        assertEquals(1, standings.of(r)!!.missing)
        store.delete(store.all().first { !it.key.isTrunk && ground(r).tiles(it.key, 12).count > 0 }.id)
        tookMs = 1_100
        assertEquals(2, standings.of(r)!!.missing, "a quick one does not rest")
        store.delete(store.all().first { !it.key.isTrunk && ground(r).tiles(it.key, 12).count > 0 }.id)
        assertEquals(listOf(2, 2, 3), List(3) { standings.of(r)!!.missing }, "10, 20 and 30 s on")
    }

    /** T573b: the public host counts map tiles and their bytes: what is left of them is what the row's taps are made of. */
    @Test
    fun theMapTilesLeftAreCounted() {
        val r = list.single()
        val map = wanted.asks(r).walk().filter { it.first.layer == BlockLayer.MAP }.toList()
        fun n(of: List<Pair<BlockKey, Int>>) = of.sumOf { (k, d) -> BlockTiles.whole(k, d).count.toLong() }
        fun bytes(of: List<Pair<BlockKey, Int>>) = of.sumOf { (k, d) -> (k.z..d).sumOf { z -> (1L shl 2 * (z - k.z)) * AreaManifest.estimate(AreaManifest.ROUTE_OSM, z) } }
        fun left() = standings.of(r)!!.let { it.mapLeft to it.mapBytesLeft }
        assertEquals(n(map) to bytes(map), left(), "all of it, and of the map alone")
        val (key, depth) = map.first { !it.first.isTrunk && ground(r).tiles(it.first, 12) == BlockTiles.whole(it.first, 12) }
        fill(r, without = { it == key })
        assertEquals(n(listOf(key to depth)), left().first)
        assertTrue(left().second in 1 until bytes(listOf(key to depth)), "by the size of the tiles that came")
        // What is kept aside of a block is not fetched again.
        store.stage(BlockContent(key, BlockGather.metaOf("s/osm@v1"), clock, tiles(key, depth).filterKeys { it < 5 }))
        assertEquals(n(listOf(key to depth)) - 5, left().first)
        store.commit(BlockContent(key, BlockGather.metaOf("s/osm@v1"), clock, tiles(key, depth)))
        assertEquals(0L to 0L, left())
        offered = offered + (BlockLayer.MAP to "s/osm@v2")
        assertEquals(n(map), left().first, "a newer map, and nothing of the elevation")
        assertEquals(map.sumOf { (k, _) -> store.sizeOf(k) }.toDouble(), left().second.toDouble(), 2.0, "T619: as large as the older ones that they replace")
        // At the edges too, where nobody misses them.
        offered = offered + (BlockLayer.MAP to "s/osm@v1")
        val edge = map.first { ground(r).tiles(it.first, it.second).count == 0 }
        store.delete(store.files(edge.first).map { it.id })
        assertEquals(listOf<Any>(0, n(listOf(edge))), standings.of(r)!!.let { listOf(it.missing, it.mapLeft) })
        assertEquals(n(listOf(edge)), (standings.of(r)!!.json()["mapLeft"] as Number?)?.toLong())
    }

    /** T573b: the share the row names and the tiles its taps are for are parts of one count, edges and overview too, however thin the area is. */
    @Test
    fun theShareAndTheTapsCountTheSameTiles() {
        val strip = record(top = 14, box = PackBounds(-121.95, 46.850, -121.55, 46.852))
        list = listOf(strip)
        val own = wanted.asks(strip)
        val all = BlockLayer.entries.sumOf { own.tiles(it) }
        assertTrue(ground(strip).let { g -> own.walk().sumOf { (k, d) -> g.tiles(k, d).count.toLong() } } < all / 3, "its own tiles are a small part of its blocks'")
        fun share() = savedPart(own) { layer, z, y, x0, x1 ->
            SpanList().also { held.spans("s/${layer.route}@${if (layer == BlockLayer.MAP) "v1" else "d1"}", layer.ext, z, y, x0, x1, it) }.unionLength()
        }
        assertEquals(0.0, share())
        val map = own.walk().map { it.first }.filter { it.layer == BlockLayer.MAP && !it.isTrunk }.toList()
        for (without in listOf(map.toSet(), map.take(map.size / 2).toSet(), setOf(map.first()))) {
            fill(strip, without = { it in without && store.files(it).isEmpty() })
            assertEquals((all - standings.of(strip)!!.mapLeft).toDouble() / all, share()!!, 1e-9)
        }
        fill(strip)
        assertEquals(1.0 to 0L, share() to standings.of(strip)!!.mapLeft)
        assertNull(savedPart(BlockSet.EMPTY) { _, _, _, _, _ -> 0L })
    }

    /**
     * T573b: of six whole map blocks four came, each tile half as large as the estimate has it, so what the other two still take is half of
     * theirs: of one block 60,000 + 4 times 25,000 + 80 times 10,000 = 960,000. So too where a block lies in two files, the newer one without
     * its z14: a tile that both have counts once.
     */
    @Test
    fun theBytesLeftByHand() {
        fun half(key: BlockKey, depth: Int): Map<Int, BlockTile> {
            val out = HashMap<Int, BlockTile>()
            BlockTiles.forEach(key, depth) { z, x, y ->
                val i = BlockTiles.index(key, z, x, y)
                val bytes = ByteArray(if (z == 11) 30_000 else if (z == 12) 12_500 else 5_000)
                bytes[0] = i.toByte() // equal tiles of a block are stored once
                out[i] = BlockTile(bytes, MapSchema.OUTDOORS)
            }
            return out
        }
        val keys = (0 until 6).map { BlockKey(BlockLayer.MAP, 11, 330 + it, 720) }
        val plan = BlockPlan(BlockSet.of(keys), 1L, clock, copies = { k -> store.copies(k).map { it.copy } }, offer = { null }, builtMs = BlockClock.WRITTEN_MS)
        for (files in 1..2) {
            for (k in keys.take(4)) store.commit(BlockContent(k, BlockGather.metaOf("s/osm@v1"), clock, half(k, if (files == 1) 14 else 13)))
            assertEquals(files, store.files(keys.first()).size)
            val s = AreaStanding.of(BlockSet.of(keys), plan, { _, _ -> 0 }, { false }, { BlockTiles.whole(it.key, it.depth) }, { true }, speaks = true, size = store::sizeOf)
            assertEquals(listOf<Any>(6, 2, 170L), listOf<Any>(s.blocks, s.missing, s.mapLeft))
            assertEquals(4.0 / 6, s.saved!!, 1e-9, "T618")
            assertEquals(960_000.0, s.mapBytesLeft.toDouble(), 20_000.0, "$files files a block")
            assertEquals(s.mapBytesLeft, s.bytesLeft, "T619: nothing of the elevation is lacking")
        }
    }

    /** T618: what a download shows beside [savedPart]'s count is over the same tiles, so never more: an edge that lacks nothing of the area's own is no whole block. */
    @Test
    fun whatIsSavedCountsWholeBlocks() {
        val keys = (0 until 4).map { BlockKey(BlockLayer.MAP, 11, 330 + it, 720) }
        val one = BlockTiles.whole(keys.first(), 14).let { BlockTiles().plus(0) }
        val plan = BlockPlan(BlockSet.of(keys), 1L, clock, copies = { emptyList() }, offer = { null }, builtMs = BlockClock.WRITTEN_MS)
        val s = AreaStanding.of(BlockSet.of(keys), plan, { n, all -> if (n.key == keys[0]) minOf(1, all.count) else 0 }, { false }, { one }, { true }, speaks = true)
        assertEquals(1, s.edges)
        val n = BlockTiles.whole(keys[0], keys[0].let { BlockSet.of(keys).depth(it)!! }).count
        assertEquals(1.0 / (4 * n), s.saved!!, 1e-9)
        assertTrue(s.share!! > s.saved!!, "${s.share}")
    }

    /** T573b: once some hundred map tiles have come, what the rest takes goes by how large those were; before, by the estimate. */
    @Test
    fun theBytesLeftGoByTheTilesThatCame() {
        val r = record(top = 14, box = PackBounds(-122.0, 46.6, -121.3, 47.0))
        list = listOf(r)
        val map = wanted.asks(r).walk().filter { it.first.layer == BlockLayer.MAP && !it.first.isTrunk }.toList()
        fun estimate(of: List<Pair<BlockKey, Int>>) = of.sumOf { (k, d) -> (k.z..d).sumOf { z -> (1L shl 2 * (z - k.z)) * AreaManifest.estimate(AreaManifest.ROUTE_OSM, z) } }
        assertTrue(map.size > 9, "${map.size}")
        fill(r, without = { k -> k.layer == BlockLayer.MAP && !k.isTrunk && k != map.first().first })
        assertEquals(estimate(map.drop(1)), standings.of(r)!!.mapBytesLeft, "85 tiles say nothing yet")
        val left = map.takeLast(2)
        fill(r, without = { k -> left.any { it.first == k } })
        val came = wanted.asks(r).walk().filter { it.first.layer == BlockLayer.MAP && it !in left }.toList()
        val size = came.sumOf { (k, _) -> store.sizeOf(k) }.toDouble() / estimate(came)
        val s = standings.of(r)!!
        assertEquals(estimate(left) * size, s.mapBytesLeft.toDouble(), 2.0)
        assertTrue(s.mapBytesLeft < estimate(left) / 10)
        assertEquals(left.sumOf { (k, d) -> BlockTiles.whole(k, d).count.toLong() }, s.mapLeft)
    }

    /** T619: the count after a move: a finished area is as large as what the phone has; one that lacks blocks, those on top; one that cannot be counted is left. */
    @Test
    fun theCountAfterAMoveAddsWhatIsLacking() {
        val r = list.single()
        fun size() = MoveCounts.sizeOf(r, held = { blockBytes(store, wanted.of(it)) { _, _ -> true } }, planned = { x, held -> plannedBytes(held, standings.of(x)) })!!
        var lost: BlockKey? = null
        fill(r, without = { k -> lost == null && (!k.isTrunk).also { if (it) lost = k } })
        val part = size()
        val left = standings.of(r)!!.bytesLeft
        assertTrue(left > 0 && part.bytes > 0)
        assertEquals(part.bytes + left, part.planned)
        fill(r)
        size().let { assertEquals(it.bytes, it.planned); assertTrue(it.bytes > part.bytes) }
        assertNull(MoveCounts.sizeOf(r, { null }, { _, _ -> error("nothing to plan") }))
        assertEquals(5L, plannedBytes(5L, null), "how it stands is not known")
    }

    /** T619: elevation goes by the area's own tiles too, from a hundred on; and what is newer at the source takes the place of what is here. */
    @Test
    fun theElevationLeftGoesByTheTilesThatCame() {
        val keys = (0 until 9).map { BlockKey(BlockLayer.ELEVATION, 13, 1330 + it, 2880) }
        fun tiles(key: BlockKey): Map<Int, BlockTile> = HashMap<Int, BlockTile>().also { out ->
            BlockTiles.forEach(key, 15) { z, x, y -> BlockTiles.index(key, z, x, y).let { i -> out[i] = BlockTile(ByteArray(80_000).also { b -> b[0] = i.toByte() }, MapSchema.UNKNOWN) } }
        }
        fun count(plan: BlockPlan) = AreaStanding.of(BlockSet.of(keys), plan, { _, _ -> 0 }, { false }, { BlockTiles.whole(it.key, it.depth) }, { true }, speaks = true, size = store::sizeOf)
        fun plan(now: String?) = BlockPlan(BlockSet.of(keys), 1L, clock, copies = { k -> store.copies(k).map { it.copy } }, offer = { now?.let { v -> SourceOffer("s/dem", BlockVersion(v)) } }, builtMs = BlockClock.WRITTEN_MS)
        fun commit(some: List<BlockKey>) = some.forEach { store.commit(BlockContent(it, BlockGather.metaOf("s/dem@v1"), clock, tiles(it))) }
        commit(keys.take(4))
        assertEquals(5 * 21 * 160_000L, count(plan("v1")).bytesLeft, "84 tiles say nothing yet")
        commit(keys.take(7))
        assertEquals(2 * 21 * 80_000.0, count(plan("v1")).bytesLeft.toDouble(), 10_000.0)
        count(plan("v2")).let {
            assertEquals(7, it.newer)
            assertEquals(2 * 21 * 80_000.0, it.bytesLeft.toDouble(), 20_000.0, "the newer ones take the old ones' room")
        }
        commit(keys)
        assertEquals(0L, count(plan("v1")).bytesLeft)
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

    /** An older app fetched the tiles the area reaches and no more of a square: the row does not know of the rest. */
    @Test
    fun whatLacksOnlyInTheMarginIsNotMissing() {
        val r = list.single()
        val asks = wanted.asks(r)
        fun its(k: BlockKey) = ground(r).tiles(k, asks.depth(k)!!)
        val margin = asks.walk().map { it.first }.filter { its(it).count == 0 }.toSet()
        assertTrue(margin.any { it.layer == BlockLayer.MAP && !it.isTrunk } && margin.any { it.layer == BlockLayer.ELEVATION }, "$margin")
        fill(r, without = { it in margin })
        fun got() = standings.of(r)!!.let { listOf<Any?>(it.speaks, it.missing, it.lacking, it.newer, it.share, it.percentDone, it.edges) }
        assertEquals(listOf<Any?>(true, 0, 0, 0, 1.0, 100.0, margin.size), got())
        val part = store.all().first { !it.key.isTrunk && its(it.key).count < BlockTiles.whole(it.key, 12).count }
        val mine = its(part.key)
        assertTrue(store.delete(part.id))
        store.stage(BlockContent(part.key, part.meta, clock, tiles(part.key, 12).filterKeys { mine.has(it) }))
        assertEquals(listOf<Any?>(true, 0, 0, 0, 1.0, 100.0, margin.size + 1), got())
        // One tile that it does reach.
        store.delete(store.staged(part.key).map { it.id })
        store.stage(BlockContent(part.key, part.meta, clock, tiles(part.key, 12).filterKeys { it == 0 }))
        val s = standings.of(r)!!
        assertEquals(listOf(1, 1, margin.size), listOf(s.missing, s.lacking, s.edges))
        assertTrue(s.share!! < 1.0)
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
        val its = byMap.filter { ground(left).tiles(it, 12).count > 0 }
        assertEquals(listOf<Any?>(true, its.size, its.size, byMap.size - its.size, null), listOf(s.speaks, s.missing, s.lacking, s.edges, s.newerIn))
        assertTrue(s.share!! < 1.0)
        // A tile that lies loose is on the phone.
        val key = its.first()
        BlockTiles.forEach(key, 12) { z, x, y -> cache.put("s/osm@v1/$z/$x/$y.${key.layer.ext}", byteArrayOf(1)) }
        clock += 3_600_000
        assertEquals(listOf(its.size, its.size - 1), standings.of(left)!!.let { listOf(it.missing, it.lacking) })
    }
}
