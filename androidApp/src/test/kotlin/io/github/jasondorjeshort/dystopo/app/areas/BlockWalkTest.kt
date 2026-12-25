package io.github.jasondorjeshort.dystopo.app.areas

import io.github.jasondorjeshort.dystopo.app.blocks.BlockGather
import io.github.jasondorjeshort.dystopo.app.blocks.BlockGather.State
import io.github.jasondorjeshort.dystopo.app.blocks.BlockStore
import io.github.jasondorjeshort.dystopo.app.online.BothStores
import io.github.jasondorjeshort.dystopo.app.online.Fetch
import io.github.jasondorjeshort.dystopo.app.online.LooseTiles
import io.github.jasondorjeshort.dystopo.app.online.SchemaMarks
import io.github.jasondorjeshort.dystopo.app.online.TileCache
import io.github.jasondorjeshort.dystopo.app.storage.ReplaceFile
import io.github.jasondorjeshort.dystopo.areas.AreaAsk
import io.github.jasondorjeshort.dystopo.areas.AreaOfInterest
import io.github.jasondorjeshort.dystopo.areas.AreaShape
import io.github.jasondorjeshort.dystopo.areas.BlockKey
import io.github.jasondorjeshort.dystopo.areas.BlockLayer
import io.github.jasondorjeshort.dystopo.areas.BlockSet
import io.github.jasondorjeshort.dystopo.areas.BlockTiles
import io.github.jasondorjeshort.dystopo.areas.Blocks
import io.github.jasondorjeshort.dystopo.areas.CellFreshness
import io.github.jasondorjeshort.dystopo.areas.CellKey
import io.github.jasondorjeshort.dystopo.areas.CellLedgerView
import io.github.jasondorjeshort.dystopo.areas.CellProgress
import io.github.jasondorjeshort.dystopo.areas.CellRecord
import io.github.jasondorjeshort.dystopo.areas.CellSet
import io.github.jasondorjeshort.dystopo.areas.CellState
import io.github.jasondorjeshort.dystopo.areas.CellStatus
import io.github.jasondorjeshort.dystopo.areas.Cells
import io.github.jasondorjeshort.dystopo.areas.HeldTiles
import io.github.jasondorjeshort.dystopo.areas.MapSchema
import io.github.jasondorjeshort.dystopo.geo.WebMercator
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** T572a: a download's walk over its blocks ([BlockWalk]), its cells and its records. Mount Rainier, public. */
class BlockWalkTest {
    private val dir: File = Files.createTempDirectory("block-walk").toFile()
    private val stores = ArrayList<BlockStore>()

    @AfterTest
    fun cleanup() {
        stores.forEach { it.close() }
        dir.deleteRecursively()
    }

    private val map = BlockKey(BlockLayer.MAP, 11, 330, 720)
    private val dem = BlockKey(BlockLayer.ELEVATION, 13, 1320, 2880)
    private val dem2 = BlockKey(BlockLayer.ELEVATION, 13, 1321, 2880)
    private val trunk = BlockKey(BlockLayer.MAP, 9, 82, 180)

    private fun triples(key: BlockKey) = ArrayList<Triple<Int, Int, Int>>().also { l -> BlockTiles.forEach(key, key.deepest) { z, x, y -> l += Triple(z, x, y) } }

    /** One phone, its source and a phone nearby. */
    private inner class World(vararg keys: BlockKey) {
        var disk = true
        val store = BlockStore(File(dir, "blocks${stores.size}"), rename = { a, b -> if (disk) ReplaceFile.atomicRename(a, b) else throw IOException("no space left") }, syncFolder = {}).also { stores += it }
        val cache = TileCache(File(dir, "tiles${stores.size}"), 1L shl 26)
        val held = BothStores(store, LooseTiles(cache, { CachedRows().also { r -> cache.forEachKey { r.add(it) } } }) { SchemaMarks.None })
        val wantedTiles = keys.associateWith { triples(it) }

        /** The list's one area: the z11 square of the blocks to its depths. */
        val areas: BlockSet = Blocks.wanted(
            listOf(AreaAsk(AreaOfInterest(AreaShape.Box(WebMercator.xToLon(330.2, 11), WebMercator.yToLat(720.8, 11), WebMercator.xToLon(330.8, 11), WebMercator.yToLat(720.2, 11)), 8, 14), 14, 15)),
        )
        val cells: CellSet = CellSet.Builder().also { b ->
            for ((k, l) in wantedTiles) for ((z, x, y) in l) Cells.keyOf("s", k.layer.route, z, x, y).let { c -> b.add(c, Cells.bit(c, x, y)) }
        }.build()
        val inMap = ConcurrentHashMap<CellKey, Long>()
        val ledger = ConcurrentHashMap<CellKey, CellRecord>()
        val asked = CopyOnWriteArrayList<BlockGather.Tile>()
        val failing: MutableSet<Triple<Int, Int, Int>> = ConcurrentHashMap.newKeySet()

        /** What the phone nearby has; null: none is there. */
        var nearby: ((Triple<Int, Int, Int>) -> Boolean)? = null
        val askedNearby = CopyOnWriteArrayList<BlockGather.Tile>()
        var halt: () -> Boolean = { false }
        val whole = CopyOnWriteArrayList<CellStatus>()

        fun have(k: CellKey): Long = held.maskOnDisk("s/${k.route}@v1", if (k.route == "osm") "pbf" else "png", k) or held.maskOnDisk("p/${k.route}", if (k.route == "osm") "pbf" else "png", k) or (inMap[k] ?: 0L)
        fun statuses(known: Boolean = true) = CellProgress(cells, HeldTiles(::have), if (known) CellLedgerView { k -> listOfNotNull(ledger[k]) } else CellLedgerView.EMPTY, CellFreshness(mapOf("osm" to "v1", "dem" to "v1"))).statuses().toList()

        private fun bytes(t: BlockGather.Tile) = "${t.copy.substringAfter('/').substringBefore('@')} ${t.path}".toByteArray()

        fun walk(): BlockWalk {
            val gather = BlockGather(
                store, held, { BlockGather.Wanted(areas) }, { "s/${it.route}@v1" },
                fetch = { tiles, answer ->
                    for (t in tiles) {
                        asked += t
                        if (!answer(t, if (Triple(t.z, t.x, t.y) in failing) Fetch.Unavailable("no answer") else Fetch.Hit(bytes(t), cached = false, source = "s", copy = t.copy, schema = MapSchema.OUTDOORS))) break
                    }
                },
                dropLoose = { l -> l.forEach { cache.remove(it) } }, room = { 1L shl 40 }, now = { 5_000 },
            )
            val peer = BlockGather.From({ "p/${it.route}" }) { tiles, answer ->
                for (t in tiles) {
                    askedNearby += t
                    val has = nearby!!(Triple(t.z, t.x, t.y))
                    if (!answer(t, if (has) Fetch.Hit(bytes(t), cached = false, source = "p", copy = t.copy) else Fetch.Unavailable("not on that phone")) || !has) break
                }
            }
            return BlockWalk(gather, store, held, "s", { "s/${it.route}@v1" }, if (nearby == null) emptyList() else listOf(peer), ::have, { halt() }, { whole += it })
        }

        /** One run, as [AreaDownload] makes it. */
        fun run(known: Boolean = true): BlockWalk {
            val all = statuses(known)
            val walked = all.filter { it.state == CellState.ABSENT || it.state == CellState.STALE }
            return walk().also { w -> w.run(BlockWalk.plan(all, walked, byPlan = false), walked) }
        }

        fun putLoose(tiles: List<Triple<Int, Int, Int>>, route: String) = tiles.forEach { (z, x, y) ->
            val ext = if (route == "osm") "pbf" else "png"
            cache.put("s/$route@v1/$z/$x/$y.$ext", "$route $z/$x/$y.$ext".toByteArray())
        }
        fun looseKeys() = ArrayList<String>().also { l -> cache.forEachKey { l += it } }
        fun files(key: BlockKey) = store.files(key).map { it.copyName to it.staged }
    }

    private fun ask(l: List<BlockGather.Tile>) = l.map { Triple(it.z, it.x, it.y) }

    @Test
    fun theTrunkComesFirstAndEachBlockOnce() {
        val w = World(dem2, map, trunk, dem)
        assertEquals(listOf(trunk, map, dem, dem2), BlockWalk.plan(w.statuses(), w.statuses(), byPlan = false).map { it.want.key })
        val r = w.run()
        assertEquals(1 + 85 + 21 + 21, w.asked.size)
        assertEquals(w.asked.size, w.asked.toSet().size)
        assertEquals(4, r.ends.getValue(State.COMMITTED).get())
        assertEquals(w.cells.walk().map { it.key }.toSet(), w.whole.map { it.key }.toSet())
        assertEquals(w.whole.size, w.whole.map { it.key }.toSet().size, "each cell is told once")
        assertTrue(r.lacks.isEmpty() && !r.full && !r.looseLeft)
        // An automatic refresh goes by its plan.
        val byPlan = w.statuses().sortedBy { it.key.route != "dem" }
        assertEquals(dem, BlockWalk.plan(byPlan, byPlan, byPlan = true).first().want.key)
    }

    /** One part in a block, one aside, one loose: another run asks for nothing and leaves all of it in blocks. */
    @Test
    fun whatIsOnThePhoneIsNotAskedForAgain() {
        val w = World(map, dem, dem2)
        w.failing += Triple(15, 5284, 11520) // of dem2
        w.putLoose(triples(dem), "dem")
        assertEquals(setOf(dem2), w.run().lacks.keys)
        w.failing.clear()
        w.putLoose(listOf(Triple(15, 5284, 11520)), "dem")
        assertEquals(listOf("s/dem@v1" to true), w.files(dem2))
        w.asked.clear()
        w.whole.clear()
        w.ledger.clear() // nothing says what is whole
        val r = w.run()
        assertEquals(emptyList(), ask(w.asked))
        assertEquals(emptyList(), w.looseKeys())
        for (k in listOf(map, dem, dem2)) assertEquals(false, w.files(k).single().second, "$k")
        assertEquals(w.cells.size, w.whole.size)
        assertFalse(r.looseLeft)
    }

    /** The ledger is being built: the walk is the same, by what the stores hold, and says only what it knows. */
    @Test
    fun aRunWhileTheLedgerIsBuiltWalksByBlock() {
        val w = World(map, dem, dem2)
        w.putLoose(triples(dem).filter { it.first < 15 }, "dem")
        w.putLoose(triples(map), "osm")
        var ready = false
        val written = ArrayList<CellRecord>()
        val records = RunRecords({ ready }) { written += it }
        val walked = records.walked(w.statuses(known = false).filter { it.state == CellState.ABSENT })
        assertTrue(walked.none { it.key.route == "osm" }, "the build dates what was there")
        val walk = w.walk()
        walk.run(BlockWalk.plan(w.statuses(known = false), walked, byPlan = false), walked)
        w.whole.forEach { records.whole(it, "v1", 9) }
        assertEquals((triples(dem).filter { it.first == 15 } + triples(dem2)).toSet(), ask(w.asked).toSet())
        assertEquals(emptyList(), written, "kept until the ledger is ready")
        ready = true
        records.flush()
        assertEquals(walked.map { it.key }.toSet(), written.map { it.key }.toSet())
        assertTrue(written.all { it.version == "v1" && it.fetchedAtMs == 9L && it.failures == 0 })
        records.flush()
        assertEquals(walked.size, written.size, "once")
    }

    @Test
    fun aTileThatFailedIsAskedForOnceMoreAndTheRestIsNot() {
        val w = World(map)
        val bad = Triple(13, 1321, 2881)
        w.failing += bad
        val walked = w.statuses()
        val blocks = BlockWalk.plan(walked, walked, byPlan = false)
        val walk = w.walk()
        walk.run(blocks, walked)
        assertEquals(1, walk.lacks.getValue(map).count)
        assertEquals(setOf("s/osm@v1" to true), w.files(map).toSet(), "aside")
        assertFalse(w.whole.any { it.key == Cells.keyOf("s", "osm", 13, 1321, 2881) })
        w.failing.clear()
        w.asked.clear()
        walk.run(blocks, walked)
        assertEquals(listOf(bad), ask(w.asked))
        assertTrue(walk.lacks.isEmpty())
        assertEquals(listOf("s/osm@v1" to false), w.files(map))
        assertTrue(w.whole.any { it.key == Cells.keyOf("s", "osm", 13, 1321, 2881) })
        assertEquals(w.cells.size, w.whole.size, "each cell is told once, the retry of its block notwithstanding")
    }

    /** The disk takes neither the block nor what is kept aside: the run stops there, says so, and nothing of it counts as held. */
    @Test
    fun aDiskThatRefusesEverythingStopsTheRun() {
        val w = World(dem, dem2, map)
        w.disk = false
        w.putLoose(listOf(Triple(13, 1320, 2880)), "dem")
        val r = w.run()
        assertTrue(r.full)
        assertTrue(r.ends.getValue(State.FAILED).get() in 1..BlockGather.MAX_OPEN)
        assertEquals(emptyList(), w.whole, "no cell is recorded")
        assertEquals(emptyList(), w.store.all().map { it.id })
        assertEquals(listOf("s/dem@v1/13/1320/2880.png"), w.looseKeys(), "what was on the phone stays")
        assertEquals("The phone is full. The download goes on when there is room.", stalledLine(r.full))
        assertEquals(RESUME_STALLED, stalledLine(false))
        // With room again the next run has it all.
        w.disk = true
        w.run()
        assertEquals(w.cells.size, w.whole.size)
    }

    @Test
    fun aCellHeldBackIsNotAskedForWithItsBlock() {
        val w = World(dem)
        val z15 = Cells.keyOf("s", "dem", 15, 5280, 11520)
        w.ledger[z15] = CellRecord(z15, "v1", 0L, failures = CellProgress.HOLD_BACK_RUNS)
        w.run()
        assertEquals(triples(dem).filter { it.first < 15 }.toSet(), ask(w.asked).toSet())
        assertEquals(listOf("s/dem@v1" to true), w.files(dem), "aside until it is whole")
        assertFalse(w.whole.any { it.key == z15 })
    }

    /** ADR 0089: a block a map has all of is left alone; one it has a part of is fetched whole. */
    @Test
    fun aBlockIsTheMapsOrIsWhole() {
        val w = World(dem, dem2)
        for ((z, x, y) in triples(dem) + triples(dem2).filter { it.first < 15 }) Cells.keyOf("s", "dem", z, x, y).let { c -> w.inMap.merge(c, Cells.bit(c, x, y)) { a, b -> a or b } }
        w.run()
        assertEquals(triples(dem2).toSet(), ask(w.asked).toSet())
        assertEquals(emptyList(), w.files(dem))
        assertEquals(listOf("s/dem@v1" to false), w.files(dem2))
        assertEquals(w.cells.size, w.whole.size)
    }

    /** A phone does not say whose tiles it has: its tiles and the source's are never in one block. */
    @Test
    fun aPhoneNearbyGivesABlockOrNone() {
        val w = World(map, dem, dem2)
        val lacking = Triple(15, 5284, 11520)
        w.nearby = { it != lacking }
        w.putLoose(listOf(Triple(11, 330, 720)), "osm")
        val r = w.run()
        assertEquals(1, r.fromPeers.get())
        assertEquals(listOf("p/dem" to false), w.files(dem), "all from the phone")
        assertEquals(listOf("s/dem@v1" to false), w.files(dem2), "the source's own, and the phone's part is not kept beside it")
        assertEquals(listOf("s/osm@v1" to false), w.files(map), "what the source gave a part of is the source's")
        assertTrue(ask(w.askedNearby).none { it.first == 11 })
        assertEquals((triples(dem2) + triples(map).drop(1)).toSet(), ask(w.asked).toSet())
        assertEquals(w.cells.size, w.whole.size)
        // With the source away the phone's part of a block is kept.
        val alone = World(dem2)
        alone.nearby = { it != lacking }
        alone.failing += triples(dem2)
        alone.run()
        assertEquals(listOf("p/dem" to true), alone.files(dem2))
        assertEquals(emptyList(), alone.whole.filter { it.key.z == 15 })
    }

    /** A stop: no further block, and no cell is whole before its last block. */
    @Test
    fun aStopIsBetweenBlocksAndTellsNoCellTooEarly() {
        val w = World(dem, dem2) // the cells of z13 and z14 lie over both, one of z15 in each
        val walked = w.statuses()
        val first = BlockWalk.plan(walked, walked, byPlan = false).take(1)
        w.walk().run(first, walked)
        assertEquals(21, w.asked.size)
        assertEquals(listOf(Cells.keyOf("s", "dem", 15, 5280, 11520)), w.whole.map { it.key }, "the other tiles of those over both are not there")
        w.whole.clear()
        w.halt = { true }
        w.walk().run(BlockWalk.plan(walked, walked, byPlan = false), walked)
        assertEquals(21, w.asked.size, "stopped")
        assertEquals(emptyList(), w.whole)
        w.halt = { false }
        w.walk().run(BlockWalk.plan(walked, walked, byPlan = false), walked)
        assertEquals(w.cells.size, w.whole.size)
    }

    /** What is thrown in one block ends the run, and the others are in a store. */
    @Test
    fun anErrorInOneBlockLeavesNothingOpen() {
        val w = World(dem, dem2, map)
        w.halt = { if (w.asked.size > 20) throw IllegalStateException("broken") else false }
        assertFailsWith<IllegalStateException> { w.run() }
        val there = w.store.all().sumOf { w.store.tilesOf(it).count }
        assertEquals(w.asked.size, there, "each tile that came")
    }
}
