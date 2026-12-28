package io.github.jasondorjeshort.dystopo.app.blocks

import io.github.jasondorjeshort.dystopo.app.areas.AreaCopies
import io.github.jasondorjeshort.dystopo.app.areas.Areas
import io.github.jasondorjeshort.dystopo.app.areas.CachedRows
import io.github.jasondorjeshort.dystopo.app.areas.OfflineMapList
import io.github.jasondorjeshort.dystopo.app.areas.TiledAreas
import io.github.jasondorjeshort.dystopo.app.areas.WantBook
import io.github.jasondorjeshort.dystopo.app.areas.WantedBlocks
import io.github.jasondorjeshort.dystopo.app.areas.areaFetch
import io.github.jasondorjeshort.dystopo.app.areas.askedOf
import io.github.jasondorjeshort.dystopo.app.areas.besideBytes
import io.github.jasondorjeshort.dystopo.app.areas.blockBytes
import io.github.jasondorjeshort.dystopo.app.areas.blocksOnlyAfter
import io.github.jasondorjeshort.dystopo.app.areas.START_NOT_SAVED
import io.github.jasondorjeshort.dystopo.app.areas.movedAtDownload
import io.github.jasondorjeshort.dystopo.app.blocks.BlockMover.Left
import io.github.jasondorjeshort.dystopo.app.blocks.BlockMover.State
import io.github.jasondorjeshort.dystopo.app.online.Between
import io.github.jasondorjeshort.dystopo.app.online.BothStores
import io.github.jasondorjeshort.dystopo.app.online.CellLedger
import io.github.jasondorjeshort.dystopo.app.online.Fetch
import io.github.jasondorjeshort.dystopo.app.online.LooseTiles
import io.github.jasondorjeshort.dystopo.app.online.TileCache
import io.github.jasondorjeshort.dystopo.app.options.FastPng
import io.github.jasondorjeshort.dystopo.app.routing.AreaRouting
import io.github.jasondorjeshort.dystopo.app.search.AreaTiles
import io.github.jasondorjeshort.dystopo.app.storage.ReplaceFile
import io.github.jasondorjeshort.dystopo.areas.AreaManifest
import io.github.jasondorjeshort.dystopo.areas.AreaOfInterest
import io.github.jasondorjeshort.dystopo.areas.AreaPins
import io.github.jasondorjeshort.dystopo.areas.AreaShape
import io.github.jasondorjeshort.dystopo.areas.BlockContent
import io.github.jasondorjeshort.dystopo.areas.BlockKey
import io.github.jasondorjeshort.dystopo.areas.BlockLayer
import io.github.jasondorjeshort.dystopo.areas.BlockPick
import io.github.jasondorjeshort.dystopo.areas.BlockTile
import io.github.jasondorjeshort.dystopo.areas.BlockTiles
import io.github.jasondorjeshort.dystopo.areas.BlockWant
import io.github.jasondorjeshort.dystopo.areas.CellRecord
import io.github.jasondorjeshort.dystopo.areas.Cells
import io.github.jasondorjeshort.dystopo.areas.MapSchema
import io.github.jasondorjeshort.dystopo.areas.TileCover
import io.github.jasondorjeshort.dystopo.areas.TileSet
import io.github.jasondorjeshort.dystopo.areas.WantStore
import io.github.jasondorjeshort.dystopo.geo.WebMercator
import io.github.jasondorjeshort.dystopo.packs.HeldBlock
import io.github.jasondorjeshort.dystopo.packs.HeldHere
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicBoolean
import java.util.zip.GZIPOutputStream
import kotlin.concurrent.thread
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNotSame
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** T572b: an area's loose tiles become a block, and none is lost whatever happens in the middle. Mount Rainier's south side, public. */
class BlockMigrationTest {
    private val phones = ArrayList<Phone>()

    @AfterTest
    fun cleanup() {
        phones.forEach { it.close() }
        phones.forEach { it.dir.deleteRecursively() }
    }

    private val map = BlockKey(BlockLayer.MAP, 11, 330, 720)
    private val dem = BlockKey(BlockLayer.ELEVATION, 13, 1321, 2881)
    private val mapTrunk = BlockKey(BlockLayer.MAP, 9, 82, 180)
    private val demTrunk = BlockKey(BlockLayer.ELEVATION, 12, 660, 1440)
    private val osm1 = "s/osm@v1"
    private val dem1 = "s/dem@v1"
    private fun copyOf(key: BlockKey) = if (key.layer == BlockLayer.MAP) osm1 else dem1

    /** An area over a part of the z11 square of [map], in its tile units. */
    private fun area(top: Int = 14, demTop: Int? = null, state: String = "done", from: Double = 0.001, to: Double = 0.999): Areas.Record {
        val a = AreaOfInterest(AreaShape.Box(WebMercator.xToLon(330 + from, 11), WebMercator.yToLat(720 + to, 11), WebMercator.xToLon(330 + to, 11), WebMercator.yToLat(720 + from, 11)), 8, top, "Paradise", demTop)
        return Areas.Record(a.id, "Paradise", a, 500, state = state, source = "s")
    }

    /** A phone's files under [dir], opened as a start of the app opens them: the tile cache, the ledger beside it, the blocks. */
    private inner class Phone(val dir: File = Files.createTempDirectory("block-move").toFile()) {
        /** Before each step of a write, and after each loose tile that went. */
        var onStep: (String, File) -> Unit = { _, _ -> }
        var syncs = 0
        val cache = TileCache(File(dir, "online/tiles").apply { mkdirs() }, 1L shl 28, snapshot = true, bootId = { "boot" }, clock = { NOW }).also {
            it.keep = { true }
            it.syncWrites = false
            it.awaitReady()
        }
        val ledger = CellLedger(File(dir, "online/tiles.cells"), clock = { NOW })
        val store = BlockStore(
            File(dir, "no_backup/blocks"),
            rename = { from, to -> onStep("RENAME", from); ReplaceFile.atomicRename(from, to); onStep("RENAMED", to) },
            syncFolder = { syncs++; onStep("FOLDER_SYNC", it) },
            step = { s, f -> onStep(s.name, f) },
        )
        val held = BothStores(store, LooseTiles(cache, { CachedRows().also { r -> cache.forEachKey { r.add(it) } } }) { ledger })

        init {
            phones += this
            cache.snapshotHooks += ledger
            cache.onIndex += held.unlessMoved(ledger::indexChanged)
            held.follow(ledger::indexChanged) { _, _ -> }
            ledger.load({ cache.generation }, 0) { between, tile, other -> cache.forEachTile(between, tile, other) }
            check(ledger.ready)
        }

        var list: List<Areas.Record>? = listOf(area())
        var osm = listOf(osm1)
        var demCopies = listOf(dem1)
        var download = false
        var sure = true
        var room = 1L shl 40
        var coarse: (String, Int, ByteArray) -> Boolean = { _, _, _ -> false }
        private val wants = WantedBlocks { list }

        fun copies(r: Areas.Record, c: Map<String, List<String>> = mapOf("osm" to osm, "dem" to demCopies), cover: () -> Map<Int, TileSet> = { coverOf(r) }) =
            AreaCopies(r, c, held, cover, { ledger.records(it) }, { null }, r.state == "done" || r.heldInPart)

        /** The tiles alone, or as a download walks them ([wholeCells]). */
        var wholeCells = false
        fun coverOf(r: Areas.Record) = if (wholeCells) Areas.pinCover(r.area) else AreaPins.cover(r.area)

        private fun names() = HashSet<String>().also { s -> cache.forEachKey { k -> s += k.split('/').let { "${it[0]}/${it[1]}" } } }.sorted()
        /** The tiles of [layer] a download takes: with [wholeCells] fewer of the elevation than the area pins. */
        fun takes(r: Areas.Record, layer: BlockLayer) = if (wholeCells) wants.takes(r, layer) else coverOf(r)
        private fun takesAtMost(r: Areas.Record): (BlockLayer) -> Map<Int, TileSet> = { if (wholeCells) wants.takesAtMost(r, it) else coverOf(r) }
        fun moving(r: Areas.Record): MovingArea = moving(r) { takes(r, it) }
        fun moving(r: Areas.Record, takes: (BlockLayer) -> Map<Int, TileSet>): MovingArea =
            MovingArea(r, mapOf("osm" to osm, "dem" to demCopies), { ledger.records(it) }, { coverOf(r) }, takes, takesAtMost(r)) { of, c, cover -> copies(of, c, cover) }
        private fun mover() = BlockMover(
            store, held, { wants.now() }, ::names, { cache.remove(it); onStep("REMOVED", File(it)) }, { sure }, { download }, { c, z, b -> coarse(c, z, b) }, { room },
        )

        fun move(key: BlockKey): List<BlockMover.End> = mover().move(key, list.orEmpty().map { moving(it) })

        // One walk over all areas, as at an opening.
        val ahead = MoveAhead { false }
        /** The areas the user asked for that a trip joined. */
        var users = emptySet<String>()
        var saves = true
        var looked = 0
        var next: (Int, Int) -> Boolean = { _, _ -> true }
        private fun change(id: String, f: (Areas.Record) -> Areas.Record) { list = list?.map { if (it.id == id) f(it) else it } }

        fun pass(): BlockMovePass.Stop {
            looked = 0
            return BlockMovePass(
                { list }, { moving(it) }, held, store, names(), mover(), MoveNotes(File(dir, "no_backup/blocks-move.json")), ahead,
                begin = { ids -> if (saves) ids.forEach { id -> change(id) { it.copy(moved = true) } }; onStep("SAVED", dir); saves },
                mark = { id -> change(id) { r -> r.copy(blocksOnly = blocksOnlyAfter(r, looseLeft = false) { copies(r).anyLoose(takesAtMost(r)) }) } },
                next = { done, of -> next(done, of).also { if (it) looked++ } }, isTrips = { it.tripId != null && it.id !in users },
            ).run()
        }

        val notes get() = MoveNotes(File(dir, "no_backup/blocks-move.json"))

        /** What a pass, an edit or the walk's end counts for [r]: its listed tiles that lie loose, and what the blocks have for it. */
        fun size(r: Areas.Record): MoveCounts.Size {
            val listed = AreaPins.cover(r.area, margin = 0)
            val loose = cache.bytesWhere(pinned = null) { k -> AreaPins.tileOf(k)!!.let { (z, x, y) -> z >= r.area.minZoom && listed[z]?.contains(x, y) == true } }
            val own = askedOf(r.area, r.source)
            return MoveCounts.Size(loose + blockBytes(store, wants.of(r)) { _, _ -> true }, areaFetch(own, null).bytes + besideBytes(store, own, wants.of(r)) { _, _ -> true })
        }

        var writes = 0
        /** The count after a walk; [during]: what happens while an area is counted. */
        fun count(quiet: () -> Boolean = { true }, wait: () -> Boolean = { true }, disk: Boolean = true, during: (Areas.Record) -> Unit = {}): Int {
            store.all() // listed before the walk, as the driver has it: the listing itself counts as a change
            return MoveCounts(
                notes, { list }, { store.changes }, { r -> size(r).also { during(r) } }, quiet, wait,
            ) { r, s, still ->
                val n = MoveCounts.sized(list!!.firstOrNull { it.id == r.id }, r, s, still)
                if (n != null && n != r) { writes++; change(r.id) { n } }
                if (n == null) MoveCounts.Wrote.CHANGED else if (disk) MoveCounts.Wrote.DONE else MoveCounts.Wrote.UNSAVED
            }.run()
        }

        /** What the areas' tiles of [key] are known by. */
        fun id(key: BlockKey) = HeldBlock.of(key, list!!.flatMap { copies(it).partsOf(key) }).id

        fun put(copy: String, t: Triple<Int, Int, Int>, bytes: ByteArray = bytes(copy, t)) {
            cache.put(name(copy, t), bytes)
            if ("/osm" in copy) ledger.mark(name(copy, t), MapSchema.OUTDOORS)
        }

        fun fetched(copy: String, tiles: List<Triple<Int, Int, Int>>, at: Long = 1_000) = tiles.map { cell(copy, it) }.distinct().forEach { ledger.append(CellRecord(it, copy.substringAfter('@', ""), at)) }

        /** Loose tiles as a download left them. */
        fun fill(copy: String, tiles: List<Triple<Int, Int, Int>>, at: Long = 1_000) {
            tiles.forEach { put(copy, it) }
            fetched(copy, tiles, at)
        }

        /** The index and the ledger on the disk, as after the app was away for a while. */
        fun settle() = apply {
            cache.saveSnapshot("test", force = true)
            ledger.flush(sync = true)
        }

        fun loose(): Set<String> = HashSet<String>().also { s -> cache.forEachKey { s += it } }
        fun saved(key: BlockKey) = store.files(key).filter { !it.staged }

        /** The files as they are at this moment, which is what a kill leaves, opened again. */
        fun killed(): Phone {
            val to = Files.createTempDirectory("block-move").toFile()
            dir.copyRecursively(to, overwrite = true) { _, _ -> OnErrorAction.SKIP }
            return Phone(to).also { it.list = list; it.osm = osm; it.demCopies = demCopies; it.wholeCells = wholeCells }
        }

        fun close() {
            store.close()
            ledger.close()
            cache.simulateKill()
        }
    }

    private fun cell(copy: String, t: Triple<Int, Int, Int>) = Cells.keyOf(copy.substringBefore('/'), copy.substringAfter('/').substringBefore('@'), t.first, t.second, t.third)
    private fun name(copy: String, t: Triple<Int, Int, Int>) = "$copy/${t.first}/${t.second}/${t.third}.${if ("/dem" in copy) "png" else "pbf"}"
    private fun tiles(key: BlockKey, depth: Int = key.deepest) = ArrayList<Triple<Int, Int, Int>>().also { l -> BlockTiles.forEach(key, depth) { z, x, y -> l += Triple(z, x, y) } }

    /** A tile's bytes, each its own: a picture, or a map tile of one layer, packed at every other. */
    private fun bytes(copy: String, t: Triple<Int, Int, Int>): ByteArray {
        val n = name(copy, t)
        if ("/dem" in copy) return FastPng.encode(IntArray(16) { n.hashCode() * (it + 1) }, 4, 4)
        val text = n.toByteArray()
        val raw = byteArrayOf(0x1a, text.size.toByte()) + text
        return if ((t.second + t.third) % 2 == 0) raw else zipped(raw)
    }

    private fun zipped(raw: ByteArray) = ByteArrayOutputStream().also { o -> GZIPOutputStream(o).use { it.write(raw) } }.toByteArray()

    private fun content(copy: String, key: BlockKey, tiles: List<Triple<Int, Int, Int>>, at: Long = 1_000, none: List<Triple<Int, Int, Int>> = emptyList()): BlockContent {
        val all = tiles.associate { BlockTiles.index(key, it.first, it.second, it.third) to sourceTile(key.layer, bytes(copy, it), MapSchema.OUTDOORS) } +
            none.associate { BlockTiles.index(key, it.first, it.second, it.third) to BlockTile.NONE }
        return BlockContent(key, BlockGather.metaOf(copy), at, all, if (key.layer == BlockLayer.MAP) null else key.deepest)
    }

    private fun Phone.allThere(copy: String, tiles: List<Triple<Int, Int, Int>>, at: String = "") = tiles.forEach { t ->
        assertContentEquals(bytes(copy, t), held.read(copy, t.first, t.second, t.third, if ("/dem" in copy) "png" else "pbf"), "${name(copy, t)} $at")
    }

    @Test
    fun aFinishedAreaMovesWhole() {
        for ((key, depth, rank) in listOf(Triple(map, 14, BlockPick.RANK_OUTDOORS), Triple(dem, 14, 14), Triple(mapTrunk, 9, BlockPick.RANK_OUTDOORS), Triple(demTrunk, 12, 14))) {
            val p = Phone()
            val copy = copyOf(key)
            val all = tiles(key, depth)
            p.fill(copy, all)
            val id = p.id(key)
            val end = p.move(key).single()
            assertEquals(listOf<Any?>(copy, State.COMMITTED, all.size, emptyMap<Left, Int>()), listOf(end.copy, end.state, end.moved, end.left), "$key")
            assertEquals(emptySet(), p.loose(), "$key")
            p.allThere(copy, all)
            val file = p.store.files(key).single()
            assertEquals(listOf<Any?>(false, depth, rank, 1_000L, "v1"), listOf(file.staged, file.copy.depth, file.copy.rank, file.fetchedAtMs, file.meta.version.name), "$key")
            assertEquals(id, p.id(key), "what is made from it stays")
            if (key.layer == BlockLayer.MAP) for (t in all) assertEquals(MapSchema.OUTDOORS, p.held.schema(copy, t.first, t.second, t.third, "pbf"))
            for (t in all) assertEquals(listOf(1_000L), p.ledger.records(cell(copy, t)).map { it.fetchedAtMs }, "the ledger keeps the cell")
            assertEquals(emptyList(), p.move(key), "nothing is left to do")
        }
    }

    /** What the source has none of and what an older app left out, as a map on the phone had it, look the same: neither is written down as none. */
    @Test
    fun aHoleIsAskedLater() {
        for ((key, depth) in listOf(map to 14, dem to 14)) {
            val p = Phone()
            val copy = copyOf(key)
            val all = tiles(key, depth)
            val hole = all[3]
            p.fill(copy, all - hole)
            val id = p.id(key)
            val end = p.move(key).single()
            assertEquals(State.STAGED, end.state, "$key")
            assertEquals(all.size - 1, end.moved)
            assertEquals(emptySet(), p.loose())
            assertEquals(id, p.id(key))
            p.allThere(copy, all - hole)
            assertFalse(p.held.has(copy, hole.first, hole.second, hole.third, key.layer.ext), "$key: the next download asks for it")
            // It came after all.
            p.fill(copy, listOf(hole))
            assertEquals(State.COMMITTED, p.move(key).single().state)
            assertEquals(listOf(false), p.store.files(key).map { it.staged })
            p.allThere(copy, all)
        }
    }

    /** The source moved on in the middle of a run, twice: the area reads neither version now, and both were fetched for it. */
    @Test
    fun noTileLosesItsPin() {
        val p = Phone()
        p.osm = listOf("s/osm@v3", "s/osm")
        val upper = tiles(map, 13)
        val z14 = tiles(map) - upper.toSet()
        val viewed = upper.takeLast(16)
        p.fill("s/osm@v2", upper)
        p.fill(osm1, z14)
        viewed.forEach { p.put(osm1, it) }
        val ends = p.move(map)
        assertEquals(mapOf("s/osm@v2" to upper.size, osm1 to z14.size), ends.associate { it.copy to it.moved })
        assertEquals(viewed.map { name(osm1, it) }.toSet(), p.loose(), "what was only viewed stays")
        p.allThere("s/osm@v2", upper)
        p.allThere(osm1, z14 + viewed)
        assertEquals(z14.size, p.held.inBlocks(osm1, map).count)
    }

    @Test
    fun aPausedAreaKeepsWhatWasOnlyViewed() {
        val p = Phone()
        p.list = listOf(area(state = "partial"))
        val got = tiles(map, 13)
        val viewed = listOf(Triple(14, 2640, 5760), Triple(14, 2647, 5767))
        p.fill(osm1, got)
        viewed.forEach { p.put(osm1, it) }
        val id = p.id(map)
        val end = p.move(map).single()
        assertEquals(listOf<Any?>(State.STAGED, got.size), listOf(end.state, end.moved))
        assertEquals(viewed.map { name(osm1, it) }.toSet(), p.loose())
        assertEquals(id, p.id(map))
        p.allThere(osm1, got + viewed)
    }

    @Test
    fun twoAreasShareOneFile() {
        for (copy in listOf(osm1, "s/osm")) {
            val p = Phone()
            p.osm = listOf(copy)
            p.list = listOf(area(), area(top = 13, from = 0.1, to = 0.3))
            p.fill(copy, tiles(map, 13), at = 2_000)
            p.fill(copy, tiles(map) - tiles(map, 13).toSet(), at = 1_000)
            val id = p.id(map)
            val end = p.move(map).single()
            assertEquals(listOf<Any?>(State.COMMITTED, 85), listOf(end.state, end.moved))
            assertEquals(1, p.store.all().size)
            assertEquals(id, p.id(map), copy)
            p.allThere(copy, tiles(map))
        }
    }

    @Test
    fun theIdStays() {
        for (key in listOf(map, dem)) for (missing in listOf(0, 2)) for (state in listOf("done", "partial")) for (copy in listOf("s/${key.layer.route}", copyOf(key))) {
            val p = Phone()
            p.osm = listOf("s/osm", osm1)
            p.demCopies = listOf("s/dem", dem1)
            p.list = listOf(area(state = state))
            val some = tiles(key, 14).drop(missing)
            some.groupBy { it.first }.forEach { (z, t) -> p.fill(copy, t, at = 100L * z) }
            val id = p.id(key)
            assertTrue(id.isNotEmpty())
            p.move(key)
            assertEquals(emptySet(), p.loose())
            assertEquals(id, p.id(key), "$copy, $missing missing, $state")
        }
    }

    /** The one case where it does not: a name without a version, a file there already. The tiles are the same. */
    @Test
    fun aVersionlessDateMayMove() {
        val p = Phone()
        p.osm = listOf("s/osm")
        p.store.commit(content("s/osm", map, tiles(map, 13), at = 500))
        p.fill("s/osm", tiles(map) - tiles(map, 13).toSet(), at = 1_000)
        val end = p.move(map).single()
        assertEquals(State.COMMITTED, end.state)
        assertEquals(listOf(501L), p.store.files(map).map { it.fetchedAtMs })
        p.allThere("s/osm", tiles(map))
    }

    @Test
    fun aSharedTrunkTileTakesTheDeepest() {
        val p = Phone()
        p.list = listOf(area(top = 13), area(top = 15, from = 0.1, to = 0.6))
        p.fill(dem1, tiles(demTrunk))
        fun rank() = HeldBlock.of(demTrunk, p.list!!.flatMap { p.copies(it).partsOf(demTrunk) }).pick!!.copy.rank
        assertEquals(15, rank())
        assertEquals(15, p.move(demTrunk).single().held!!.copy.rank)
        assertEquals(15, rank())
    }

    @Test
    fun aRimBlockRanksByWhatItHas() {
        val p = Phone()
        val some = tiles(dem, 14).dropLast(1)
        p.fill(dem1, some)
        assertEquals(State.STAGED, p.move(dem).single().state)
        assertEquals(13, p.copies(area()).partsOf(dem).single().copy.rank)
        p.allThere(dem1, some)
    }

    /**
     * The disk as it is before each step of the write and after each loose tile that went, opened as another start would open it: every
     * tile is held with the bytes it had, its cell is still known as fetched, and another run ends as this one would have.
     */
    @Test
    fun aKillAnywhereLosesNothing() {
        for ((key, missing) in listOf(dem to 0, dem to 1, map to 0)) {
            val p = Phone()
            val copy = copyOf(key)
            val all = tiles(key, 14).drop(missing)
            p.fill(copy, all)
            // What a stopped download had kept aside already.
            if (key == map) p.store.stage(content(copy, key, all.takeLast(4)))
            p.settle()
            val id = p.id(key)
            var removed = 0
            val at = ArrayList<String>()
            p.onStep = { step, _ ->
                if (step != "REMOVED" || key == dem || ++removed % 12 == 0 || removed == all.size) {
                    at += step
                    val what = "$key without $missing, killed at ${at.size} $step"
                    val q = p.killed()
                    q.allThere(copy, all, what)
                    for (t in all) assertEquals(listOf(1_000L), q.ledger.records(cell(copy, t)).map { it.fetchedAtMs }, what)
                    q.move(key)
                    assertEquals(emptySet(), q.loose(), what)
                    q.allThere(copy, all, what)
                    assertEquals(id, q.id(key), what)
                    assertEquals(if (missing > 0) 0 else 1, q.saved(key).size, what)
                    assertEquals(q.store.all().size, q.dir.walk().count { "no_backup" in it.path && it.isFile }, "$what: no file is left over")
                    q.close()
                }
            }
            p.move(key)
            assertTrue(at.containsAll(listOf("WRITE", "SYNC", "RENAME", "RENAMED", "FOLDER_SYNC", "READ_BACK", "REMOVED")), "$at")
            assertEquals(emptySet(), p.loose())
        }
    }

    @Test
    fun aReaderFindsEveryTileAllThroughAMove() {
        for ((key, copy) in listOf(map to osm1, map to "s/osm", dem to dem1)) {
            val all = tiles(key, 14)
            fun phone() = Phone().also { p ->
                p.osm = listOf(osm1, "s/osm")
                p.fill(copy, all)
                if (key == map) p.store.stage(content(copy, key, all.takeLast(4)))
            }
            // At every step.
            val p = phone()
            val id = p.id(key)
            var steps = 0
            p.onStep = { step, _ ->
                steps++
                p.allThere(copy, all, "at $step")
                assertEquals(id, p.id(key), "$copy at $step")
            }
            p.move(key)
            assertTrue(steps > all.size, "$steps steps")
            assertEquals(emptySet(), p.loose())
            // From another thread, as fast as it can.
            val q = phone()
            val lost = ConcurrentLinkedQueue<String>()
            val done = AtomicBoolean()
            var rounds = 0
            val reader = thread {
                while (!done.get() || rounds == 0) {
                    for (t in all) if (q.held.read(copy, t.first, t.second, t.third, key.layer.ext) == null) lost += name(copy, t)
                    if (q.id(key) != id) lost += "another id"
                    rounds++
                }
            }
            q.move(key)
            done.set(true)
            reader.join()
            assertEquals(emptyList(), lost.toList(), "$copy, $rounds rounds")
        }
        // The whole move between a reader's look in the blocks and its look among the loose tiles.
        for (t in tiles(dem, 14)) {
            val p = Phone()
            p.fill(dem1, tiles(dem, 14))
            val between = Between(p.held.loose)
            var end: State? = null
            between.then = { end = p.move(dem).single().state }
            assertContentEquals(bytes(dem1, t), BothStores(p.store, between).read(dem1, t.first, t.second, t.third, "png"), name(dem1, t))
            assertEquals(State.COMMITTED, end)
        }
    }

    @Test
    fun aFullDiskStops() {
        for (failing in listOf("", "WRITE", "SYNC", "RENAME")) {
            val p = Phone()
            p.fill(dem1, tiles(dem, 14))
            if (failing == "") p.room = 1L shl 20 else p.onStep = { s, _ -> if (s == failing) throw IOException("no space left") }
            val end = p.move(dem).single()
            assertEquals(listOf<Any?>(State.FULL, 0), listOf(end.state, end.moved), failing)
            assertNotNull(end.why)
            assertEquals(5, p.loose().size)
            assertEquals(emptyList(), p.store.all())
            p.allThere(dem1, tiles(dem, 14))
        }
    }

    @Test
    fun anUnsyncedFolderKeepsTheLoose() {
        val p = Phone()
        val all = tiles(dem, 14)
        p.fill(dem1, all)
        p.settle()
        p.onStep = { s, _ -> if (s == "FOLDER_SYNC") throw IOException("no sync") }
        val end = p.move(dem).single()
        assertEquals(listOf<Any?>(State.UNSYNCED, 0, mapOf(Left.UNSYNCED to 5)), listOf(end.state, end.moved, end.left))
        assertEquals(5, p.loose().size)
        val again = p.move(dem).single()
        assertEquals(listOf<Any?>(State.NOTHING, 0, mapOf(Left.UNSYNCED to 5)), listOf(again.state, again.moved, again.left))
        assertEquals(5, p.loose().size)
        assertEquals(1, p.store.all().size)
        // Another start, and a disk that syncs.
        val q = p.killed()
        assertEquals(listOf<Any?>(State.NOTHING, 5), q.move(dem).single().let { listOf(it.state, it.moved) })
        assertTrue(q.syncs > 0)
        assertEquals(emptySet(), q.loose())
        q.allThere(dem1, all)
    }

    @Test
    fun aBadFileGoes() {
        val p = Phone()
        p.fill(dem1, tiles(dem, 14))
        val faults = listOf<(String, File) -> Unit>(
            { s, f -> if (s == "RENAMED") f.writeBytes(f.readBytes().also { it[it.size - 1] = (it[it.size - 1] + 1).toByte() }) },
            { s, _ -> if (s == "READ_BACK") throw IOException("the disk says no") },
        )
        for (f in faults) {
            p.onStep = f
            val end = p.move(dem).single()
            assertEquals(listOf<Any?>(State.BAD, 0), listOf(end.state, end.moved))
            assertEquals(5, p.loose().size)
            assertEquals(emptyList(), p.store.all())
        }
        p.onStep = { _, _ -> }
        assertEquals(State.COMMITTED, p.move(dem).single().state)
        p.allThere(dem1, tiles(dem, 14))
    }

    @Test
    fun aDamagedTileStaysLoose() {
        val page = "<html><body>Sign in to the network</body></html>".toByteArray()
        fun ends(b: ByteArray) = b.copyOf(b.size - 10) + ByteArray(10)
        val t = Triple(12, 660, 1440)
        val raw = byteArrayOf(0x1a, 40) + ByteArray(40) { it.toByte() }
        val png = bytes(dem1, Triple(14, 2642, 5762))
        val maps = listOf(zipped(raw).let { it.copyOf(it.size / 2) }, ends(zipped(raw)), zipped(raw).also { it[14] = (it[14] + 1).toByte() }, raw.copyOf(20), page, zipped(page))
        val pictures = listOf(png.copyOf(png.size / 2), ends(png), png.copyOf().also { it[45] = (it[45] + 1).toByte() }, page)
        for ((key, tile, list) in listOf(Triple(map, t, maps), Triple(dem, Triple(14, 2642, 5762), pictures))) for ((n, b) in list.withIndex()) {
            val p = Phone()
            val copy = copyOf(key)
            val all = tiles(key, 14)
            p.fill(copy, all)
            p.put(copy, tile, b)
            val end = p.move(key).single()
            assertEquals(listOf<Any?>(State.STAGED, all.size - 1, mapOf(Left.DAMAGED to 1)), listOf(end.state, end.moved, end.left), "$key $n")
            assertEquals(setOf(name(copy, tile)), p.loose())
            assertContentEquals(b, p.cache.get(name(copy, tile)))
            p.allThere(copy, all - tile)
        }
        // What lies behind the closing chunk is no part of the picture.
        Phone().let { p ->
            p.fill(dem1, tiles(dem, 14))
            p.put(dem1, Triple(14, 2642, 5762), png + ByteArray(7) { 9 })
            assertEquals(State.COMMITTED, p.move(dem).single().state)
            assertContentEquals(png + ByteArray(7) { 9 }, p.held.read(dem1, 14, 2642, 5762, "png"))
        }
        // A view's copy of a coarser zoom is a whole picture, and no download's.
        val p = Phone()
        p.fill(dem1, tiles(dem, 14))
        p.coarse = { _, z, b -> z == 14 && b.contentEquals(png) }
        assertEquals(mapOf(Left.COARSE to 1), p.move(dem).single().left)
        assertEquals(setOf(name(dem1, Triple(14, 2642, 5762))), p.loose())
    }

    @Test
    fun aGoneFileIsTakenOff() {
        val p = Phone()
        val all = tiles(dem, 14)
        p.fill(dem1, all)
        assertTrue(File(p.cache.dir, name(dem1, all[2])).delete())
        val end = p.move(dem).single()
        assertEquals(listOf<Any?>(State.STAGED, 4, emptyMap<Left, Int>()), listOf(end.state, end.moved, end.left))
        assertEquals(emptySet(), p.loose())
    }

    @Test
    fun anEqualTwinGoes() {
        val p = Phone()
        p.list = listOf(area(state = "partial"))
        val all = tiles(map)
        val file = p.store.commit(content(osm1, map, all))
        all.take(3).forEach { p.put(osm1, it) } // no date: it does not matter who fetched it
        p.onStep = { s, _ -> if (s == "FOLDER_SYNC") throw IOException("no sync") }
        assertEquals(mapOf(Left.UNSYNCED to 3), p.move(map).single().left)
        assertEquals(3, p.loose().size, "a power cut may still take the file back")
        p.onStep = { _, _ -> }
        val end = p.move(map).single()
        assertEquals(listOf<Any?>(State.NOTHING, 3, emptyMap<Left, Int>()), listOf(end.state, end.moved, end.left))
        assertEquals(emptySet(), p.loose())
        assertEquals(listOf(file.id), p.store.all().map { it.id }, "nothing was written")
        p.allThere(osm1, all)
    }

    @Test
    fun aDifferentTwinStays() {
        for (copy in listOf(osm1, "s/osm")) {
            val p = Phone()
            p.osm = listOf(copy)
            val all = tiles(map)
            p.store.commit(content(copy, map, all))
            val other = bytes("s/osm@v9", all[1])
            p.fill(copy, listOf(all[0]))
            p.put(copy, all[1], other)
            val end = p.move(map).single()
            assertEquals(listOf<Any?>(State.NOTHING, 1, mapOf(Left.DIFFERS to 1)), listOf(end.state, end.moved, end.left), copy)
            assertContentEquals(other, p.cache.get(name(copy, all[1])))
            p.allThere(copy, all)
        }
    }

    @Test
    fun aTileOverNoneIsTaken() {
        for (staged in listOf(false, true)) {
            val p = Phone()
            val all = tiles(map)
            val none = all[1]
            val c = content(osm1, map, if (staged) all.drop(10) else all - none, none = listOf(none))
            if (staged) p.store.stage(c) else p.store.commit(c)
            // Not a tile: the file keeps what it says.
            p.put(osm1, none, "<html>".toByteArray())
            assertEquals(listOf<Any?>(State.NOTHING, mapOf(Left.DAMAGED to 1)), p.move(map).single().let { listOf(it.state, it.left) })
            p.fill(osm1, listOf(none))
            val end = p.move(map).single()
            assertEquals(listOf<Any?>(if (staged) State.STAGED else State.COMMITTED, 1), listOf(end.state, end.moved))
            assertEquals(1, p.store.all().size)
            assertEquals(emptySet(), p.loose())
            p.allThere(osm1, if (staged) all.drop(10) + none else all)
        }
    }

    @Test
    fun aRemovedAreaLeavesNoFile() {
        val p = Phone()
        p.fill(dem1, tiles(dem, 14))
        val was = p.list
        for (now in listOf<List<Areas.Record>?>(emptyList(), null)) {
            p.list = was
            p.onStep = { s, _ -> if (s == "FOLDER_SYNC") p.list = now }
            val end = p.move(dem).single()
            assertEquals(listOf<Any?>(State.AGAIN, 0), listOf(end.state, end.moved))
            assertEquals(emptyList(), p.store.all())
            assertEquals(5, p.loose().size, "the removal deletes them, not this")
        }
        p.onStep = { _, _ -> }
        p.list = emptyList()
        assertEquals(emptyList(), p.move(dem), "gone before it began")
        assertEquals(5, p.loose().size)
    }

    @Test
    fun aShallowerWishIsAskedAgain() {
        val p = Phone()
        p.fill(osm1, tiles(map))
        p.onStep = { s, _ -> if (s == "FOLDER_SYNC") p.list = listOf(area(top = 12)) }
        assertEquals(State.AGAIN, p.move(map).single().state)
        assertEquals(emptyList(), p.store.all())
        assertEquals(85, p.loose().size)
        p.onStep = { _, _ -> }
        val end = p.move(map).single()
        assertEquals(listOf<Any?>(State.COMMITTED, 5, 12), listOf(end.state, end.moved, end.held?.copy?.depth))
        assertEquals(80, p.loose().size)
    }

    @Test
    fun aDownloadGoesFirst() {
        val p = Phone()
        p.fill(dem1, tiles(dem, 14))
        p.onStep = { s, _ -> if (s == "FOLDER_SYNC") p.download = true }
        assertEquals(State.AGAIN, p.move(dem).single().state)
        assertEquals(emptyList(), p.store.all())
        assertEquals(5, p.loose().size)
    }

    @Test
    fun anOlderVersionFreesNoNewer() {
        for ((there, comes) in listOf("s/dem@v2" to dem1, dem1 to "s/dem@v2")) {
            val p = Phone()
            p.demCopies = listOf("s/dem@v2", dem1)
            val all = tiles(dem, 14)
            p.store.commit(content(there, dem, all, at = 3_000))
            p.fill(comes, all)
            assertEquals(State.COMMITTED, p.move(dem).single().state)
            assertEquals(setOf(there, comes), p.saved(dem).map { it.copyName }.toSet())
            p.allThere(there, all)
            p.allThere(comes, all)
        }
    }

    /** A view stored a tile again while the file was written: the new one is not deleted for the old. */
    @Test
    fun aTileThatChangedMeanwhileStays() {
        val p = Phone()
        val all = tiles(dem, 14)
        val newer = bytes("s/dem@v9", all[1])
        p.fill(dem1, all)
        p.onStep = { s, _ -> if (s == "FOLDER_SYNC") p.cache.put(name(dem1, all[1]), newer) }
        val end = p.move(dem).single()
        assertEquals(listOf<Any?>(State.COMMITTED, 4, mapOf(Left.DIFFERS to 1)), listOf(end.state, end.moved, end.left))
        assertContentEquals(newer, p.cache.get(name(dem1, all[1])))
    }

    /** An older app took map tiles of z15 for some areas: a block is whole without them, and they are kept. */
    @Test
    fun whatLiesDeeperIsKeptAside() {
        val p = Phone()
        p.list = listOf(area(top = 15))
        val deep = listOf(Triple(15, 5280, 11520), Triple(15, 5281, 11520))
        p.fill(osm1, tiles(map) + deep)
        val end = p.move(map).single()
        assertEquals(listOf<Any?>(State.COMMITTED, 87, 14), listOf(end.state, end.moved, end.held?.copy?.depth))
        assertEquals(emptySet(), p.loose())
        assertEquals(listOf(false, true), p.store.files(map).map { it.staged })
        p.allThere(osm1, tiles(map) + deep)
    }

    @Test
    fun nothingMovesUnsure() {
        val p = Phone()
        p.fill(dem1, tiles(dem, 14))
        p.sure = false
        assertEquals(State.UNSURE, p.move(dem).single().state)
        p.sure = true
        p.list = null
        assertEquals(State.UNSURE, p.move(dem).single().state)
        assertEquals(5, p.loose().size)
        assertEquals(emptyList(), p.store.all())
    }

    /** Whoever fetches by itself waits for an area only while a mover will come to it: not before, not after, and never for one that waits for it. */
    @Test
    fun pendingOnlyWhileAMoverGoesOn() {
        var downloading: String? = null
        val a = MoveAhead { it == downloading }
        fun now() = listOf("a", "b", "c").filter { a.pending(it) }
        assertEquals(emptyList(), now(), "none runs")
        a.during(listOf("a", "b")) { passed ->
            assertEquals(listOf("a", "b"), now())
            passed("a")
            assertEquals(listOf("b"), now())
            // The mover pauses for the download of another area, and goes on after it: b's own refresh waits.
            downloading = "a"
            assertEquals(listOf("b"), now())
            // It pauses for b's download: that one does not wait for the mover.
            downloading = "b"
            assertEquals(emptyList(), now())
            downloading = null
            assertEquals(listOf("b"), now())
        }
        assertEquals(emptyList(), now(), "it ended with b not passed")
        runCatching { a.during(listOf("a")) { throw IOException("gave up") } }
        assertEquals(emptyList(), now())
        assertFalse(BlockMigration.ahead.pending("a"), "no mover runs in this process")
    }

    /** Whoever waits for the mover hears of each area it has passed, and of its end; the area is no longer ahead by then. */
    @Test
    fun whoWaitsHearsThatAnAreaWasPassed() {
        val heard = ArrayList<List<String>>()
        lateinit var a: MoveAhead
        a = MoveAhead({ heard += listOf("a", "b").filter { a.pending(it) } }) { false }
        a.during(listOf("a", "b")) { passed -> passed("a") }
        assertEquals(listOf(listOf("b"), emptyList()), heard.toList())
        runCatching { a.during(listOf("a")) { throw IOException("gave up") } }
        assertEquals(3, heard.size)
    }

    /** With no mover the area's download moves its tiles, and asks the source only for what is on the phone in no place. */
    @Test
    fun aDownloadTakesTheLooseTilesItself() {
        for ((key, copy) in listOf(map to osm1, dem to dem1)) {
            val p = Phone()
            val all = tiles(key)
            p.list = listOf(area(top = 15))
            p.fill(copy, all.drop(1))
            val asked = ArrayList<Triple<Int, Int, Int>>()
            val want = WantedBlocks { p.list }
            val end = BlockGather(
                p.store, p.held, { want.now().let { BlockGather.Wanted(it.commits, it.generation) } }, { copy },
                fetch = { tiles, answer -> for (t in tiles) { asked += Triple(t.z, t.x, t.y); answer(t, Fetch.Hit(bytes(copy, asked.last()), cached = false, source = "s", copy = copy, schema = MapSchema.OUTDOORS)) } },
                dropLoose = { l -> l.forEach { p.cache.remove(it) } }, room = { 1L shl 40 }, now = { NOW },
            ).gather(BlockWant(key, BlockTiles.whole(key, key.deepest)))
            assertEquals(BlockGather.State.COMMITTED, end.state, end.why)
            assertEquals(listOf(all[0]), asked.toList(), "$key")
            assertEquals(emptySet(), p.loose())
            p.allThere(copy, all)
            assertEquals(emptyList(), p.move(key), "nothing is left for the mover")
        }
    }

    @Test
    fun theRecordKeepsThatItMoved() {
        val r = area()
        assertFalse("moved" in r.json())
        val back = Areas.Record.parse(io.github.jasondorjeshort.dystopo.pmtiles.MiniJson.parseObject(io.github.jasondorjeshort.dystopo.pmtiles.MiniJson.encode(r.copy(moved = true).json())))
        assertTrue(back.moved)
    }

    // ---- One walk over all areas ----

    private fun all(z: Int, set: TileSet) = ArrayList<Triple<Int, Int, Int>>().also { l -> set.forEachRow { y, x0, x1 -> for (x in x0..x1) l += Triple(z, x, y) } }.toSet()

    /** Every tile a download of [r] takes, as an app before the blocks left them. */
    private fun Phone.downloaded(r: Areas.Record, without: Set<Triple<Int, Int, Int>> = emptySet(), mapTop: Int = 14) {
        for (layer in BlockLayer.entries) for ((z, set) in takes(r, layer)) if (z >= r.area.minZoom) {
            val t = (all(z, set) - without).toList()
            if (z <= if (layer == BlockLayer.MAP) mapTop else r.area.demTop) fill(if (layer == BlockLayer.MAP) osm1 else dem1, t)
        }
    }

    /** A small area: a part of one z13 square. */
    private fun small(top: Int = 14, at: Double = 0.3, state: String = "done") = area(top = top, state = state, from = at, to = at + 0.05)

    @Test
    fun aWalkMovesAllAndMarks() {
        val p = Phone()
        p.wholeCells = true
        val r = small(top = 15)
        p.list = listOf(r, small(at = 0.5))
        p.list!!.forEach { p.downloaded(it) }
        val was = p.loose()
        assertEquals(BlockMovePass.Stop.DONE, p.pass())
        assertEquals(emptySet(), p.loose())
        was.forEach { k -> assertNotNull(k.split('/').let { (s, c, z, x, y) -> p.held.read("$s/$c", z.toInt(), x.toInt(), y.substringBefore('.').toInt(), y.substringAfter('.')) }, k) }
        assertTrue(p.looked < p.store.all().size + 1, "a block of two areas is looked at once: ${p.looked}")
        p.list!!.forEach { assertTrue(it.moved && it.blocksOnly, "$it") }
        // The area pins more elevation than its download takes; asked for all of that, no area would ever get its mark.
        assertTrue(p.moving(r).inBlocksWhole())
        assertFalse(p.moving(r) { p.coverOf(r) }.inBlocksWhole())
        // The chip says of the marked area by its tiles what it said by its outline, at the zooms it asks at.
        val m = p.list!![0]
        assertFalse(Areas.byOutline(m))
        val held = p.chip(m).cells!!
        for (z in 13..15) TileCover.of(m.area, z).forEachRow { y, x0, x1 -> for (x in x0..x1) assertTrue(held(z, x, y), "$z/$x/$y") }
        assertEquals(BlockMovePass.Stop.NOTHING, p.pass())
    }

    /**
     * T573b: an area that an older app saved in parts, the app killed again and again while its tiles are moved. At every start each tile is
     * there, the row says the share it said before the first one moved, and the walk ends as it would have.
     */
    @Test
    fun anAreaInPartsKeepsItsShareUnderKills() {
        val r = small().let { a -> Areas.Record.parse(a.copy(state = "partial").json() + ("parts" to mapOf("count" to 3, "saved" to 1, "started" to false, "updating" to false))) }
        fun Phone.asked() = BlockLayer.entries.flatMap { l -> takes(r, l).filterKeys { it >= r.area.minZoom && (l == BlockLayer.MAP || it <= r.area.demTop) }.flatMap { (z, set) -> all(z, set).map { (if (l == BlockLayer.MAP) osm1 else dem1) to it } } }
        fun Phone.says(): String {
            val asked = asked()
            val here = asked.count { (c, t) -> held.has(c, t.first, t.second, t.third, if (c == dem1) "png" else "pbf") }
            return OfflineMapList.rows(OfflineMapList.Inputs(records = list!!, coverage = mapOf(r.id to here.toDouble() / asked.size))).single().state
        }
        val p = Phone()
        p.list = listOf(r)
        // Every third tile is not here yet, and the ledger has no date of the others.
        val here = p.asked().filterIndexed { i, _ -> i % 3 != 0 }
        here.forEach { (c, t) -> p.put(c, t) }
        p.settle()
        val says = p.says()
        assertTrue(says.matches(Regex("6\\d% saved")), says)
        fun Phone.check(at: String) {
            here.groupBy({ it.first }, { it.second }).forEach { (c, t) -> allThere(c, t, at) }
            assertEquals(says, says(), at)
        }
        var n = 0
        p.onStep = { step, _ ->
            if (++n % 5 == 1) {
                val q = p.killed()
                q.check("killed at $n $step")
                var steps = 0
                q.onStep = { again, _ -> if (++steps == n % 7 + 1) q.killed().let { x -> x.check("killed at $n $step, then at $again"); x.close() } }
                q.pass()
                assertEquals(emptySet(), q.loose(), "$n $step")
                q.check("walked again after $n $step")
                q.close()
            }
        }
        assertEquals(BlockMovePass.Stop.DONE, p.pass())
        assertTrue(n > 10, "$n")
        assertEquals(emptySet(), p.loose())
        p.check("at the end")
        assertTrue(p.list!!.single().let { it.moved && it.heldInPart && it.state == "partial" }, "${p.list}")
    }

    /** What the chip counts of the marked area [r], as `Areas.holdings` has it. */
    private fun Phone.chip(r: Areas.Record, kept: TiledAreas = TiledAreas(), h: io.github.jasondorjeshort.dystopo.packs.Holdings.Holding = copies(r).holding()) = kept.holding(h, r.area, r.blocksOnly, held.changes)

    /**
     * In a wide view the chip counts a square by the ground the area has in it. At the area's edge a square is mostly ground no download took,
     * and above the blocks nothing lies at its own zoom that says anything; still a whole area reads as held to its edge, as by its outline.
     */
    @Test
    fun aWholeAreaIsHeldInWideViewsToItsEdge() {
        val p = Phone()
        p.wholeCells = true
        p.list = listOf(area(top = 15, from = 0.3, to = 0.6))
        p.downloaded(p.list!!.single())
        p.pass()
        val m = p.list!!.single()
        assertTrue(m.blocksOnly)
        assertFalse(p.held.has(dem1, 15, 5292, 11532, "png"), "in the z12 square at its edge, and never downloaded")
        fun check(zooms: Iterable<Int>, but: (Int, Int, Int) -> Boolean = { _, _, _ -> false }) {
            val held = p.chip(m).cells!!
            for (z in zooms) TileCover.of(m.area, z).forEachRow { y, x0, x1 ->
                for (x in x0..x1) assertEquals(!but(z, x, y), held(z, x, y), "$z/$x/$y")
                assertFalse(held(z, x1 + 1, y), "$z/${x1 + 1}/$y: beside it")
            }
        }
        check(8..15)
        for (cells in listOf(1, 4, 16)) assertEquals(HeldHere.Verdict.ALL, HeldHere.held(m.area.bounds, HeldHere.Ask("full", routing = false), listOf(p.chip(m)), cells).verdict, "in $cells squares")
        // One of its blocks is gone: every square over it says so, the one beside it does not.
        p.store.delete(p.store.files(dem).map { it.id })
        check(8..13) { z, x, y -> dem.x shr (13 - z) == x && dem.y shr (13 - z) == y }
        // Of one that is not finished a wide view says nothing, as before.
        assertFalse(p.chip(m.copy(state = "partial", blocksOnly = false)).cells!!(10, 165, 360))
    }

    /** The chip asks once a second: what it looked up of an area in blocks is kept until something changes on the phone. */
    @Test
    fun theChipLooksAgainOnlyAfterAChange() {
        val p = Phone()
        p.list = listOf(area())
        p.downloaded(p.list!!.single())
        p.pass()
        val m = p.list!!.single()
        assertTrue(m.blocksOnly)
        val kept = TiledAreas()
        val h = p.copies(m).holding()
        val first = p.chip(m, kept, h)
        assertTrue(first.cells!!(13, dem.x, dem.y))
        assertSame(first, p.chip(m, kept, h))
        val file = p.saved(dem).single()
        val at = File(p.store.root, file.id)
        p.store.close()
        at.writeBytes(at.readBytes().also { it[it.size - 1] = (it[it.size - 1] + 1).toByte() })
        assertSame(first, p.chip(m, kept, h), "nobody has read it yet")
        assertEquals(TileAnswer.Unreadable, p.store.tile(file, 14, dem.x * 2 + 1, dem.y * 2 + 1))
        val then = p.chip(m, kept, h)
        assertNotSame(first, then)
        assertFalse(then.cells!!(13, dem.x, dem.y))
        assertTrue(then.cells!!(13, dem.x + 1, dem.y))
        assertNotSame(p.chip(m.copy(blocksOnly = false), kept, h), p.chip(m.copy(blocksOnly = false), kept, h), "loose tiles come and go untold")
    }

    /** The user sees of it what they saw before, until their next Update asks for the tile that is missing. */
    @Test
    fun aFinishedAreaWithAHoleKeepsItsRowAndChip() {
        for (layer in BlockLayer.entries) {
            val p = Phone()
            p.wholeCells = true
            val r = small()
            p.list = listOf(r)
            p.downloaded(r)
            val hole = p.takes(r, layer).getValue(14).let { s -> var t: Triple<Int, Int, Int>? = null; s.forEachRow { y, x0, _ -> t = Triple(14, x0, y) }; t!! }
            p.cache.remove(name(if (layer == BlockLayer.MAP) osm1 else dem1, hole))
            fun row() = OfflineMapList.rows(OfflineMapList.Inputs(records = p.list!!, coverage = mapOf(r.id to 1.0))).single()
            val before = row()
            assertTrue(Areas.byOutline(r))
            assertEquals(BlockMovePass.Stop.DONE, p.pass())
            assertEquals(emptySet(), p.loose())
            assertEquals(1, p.store.all().count { it.staged }, "the block that lacks the tile")
            assertEquals(listOf(r.copy(moved = true)), p.list, "no mark")
            assertTrue(Areas.byOutline(p.list!!.single()), "the chip takes it at its outline")
            assertEquals(before, row())
            assertFalse(p.held.has(if (layer == BlockLayer.MAP) osm1 else dem1, hole.first, hole.second, hole.third, layer.ext))
            assertEquals(BlockMovePass.Stop.NOTHING, p.pass(), "nothing is looked at again")
        }
    }

    /**
     * Elevation that was only viewed, in the ring the area pins and its download does not take. In a block the area wants it is kept aside
     * with it; in one it does not want it stays loose, as does one that cannot move at all. The area gets its mark either way.
     */
    @Test
    fun elevationViewedBesideTheAreaDoesNotHoldTheMarkBack() {
        for ((z, coarse) in listOf(14 to false, 13 to false, 14 to true)) {
            val p = Phone()
            p.wholeCells = true
            val r = small()
            p.list = listOf(r)
            p.downloaded(r)
            val beside = (all(z, p.coverOf(r).getValue(z)) - all(z, p.takes(r, BlockLayer.ELEVATION).getValue(z))).first()
            p.put(dem1, beside)
            if (coarse) p.coarse = { _, _, b -> b.contentEquals(bytes(dem1, beside)) }
            assertEquals(BlockMovePass.Stop.DONE, p.pass())
            assertEquals(if (z == 14 && !coarse) emptySet() else setOf(name(dem1, beside)), p.loose())
            p.allThere(dem1, listOf(beside))
            assertEquals(listOf(r.copy(moved = true, blocksOnly = true)), p.list, "z$z $coarse")
            assertEquals(BlockMovePass.Stop.NOTHING, p.pass())
        }
    }

    /** Overview tiles of a view above the area's zooms: they go with it where they can, and one that cannot does not hold the mark back. */
    @Test
    fun overviewTilesDoNotHoldTheMarkBack() {
        val p = Phone()
        p.wholeCells = true
        p.list = listOf(small())
        p.downloaded(p.list!!.single())
        val at = (0..7).map { z -> Triple(z, 330 shr (11 - z), 720 shr (11 - z)) }
        at.forEach { p.put(osm1, it, if (it.first == 3) "<html>".toByteArray() else bytes(osm1, it)) }
        assertEquals(BlockMovePass.Stop.DONE, p.pass())
        assertEquals(setOf(name(osm1, at[3])), p.loose())
        p.allThere(osm1, at - at[3])
        assertTrue(p.list!!.single().blocksOnly)
    }

    /**
     * A finished area in blocks, an older app over it that saves the list and downloads the area again, then this one: every tile lies in
     * both places. The walk takes the loose one of each pair, writes nothing, and the mark is back.
     */
    @Test
    fun whatAnOlderAppFetchedAgainGoes() {
        val p = Phone()
        p.wholeCells = true
        p.list = listOf(small())
        p.downloaded(p.list!!.single())
        val all = p.loose()
        p.pass()
        val marked = p.list!!
        assertTrue(marked.single().blocksOnly)
        val files = p.store.all().map { it.id }.toSet()
        p.list = marked.map { it.copy(moved = false, blocksOnly = false) }
        p.downloaded(p.list!!.single())
        assertEquals(all, p.loose())
        assertEquals(BlockMovePass.Stop.DONE, p.pass())
        assertEquals(emptySet(), p.loose())
        assertEquals(files, p.store.all().map { it.id }.toSet())
        assertEquals(marked, p.list)
        assertEquals(BlockMovePass.Stop.NOTHING, p.pass())
    }

    /**
     * One the area's download takes does, though blocks have a tile for each place and the area does not read the copy it is of: with the mark
     * the area would no longer keep it.
     */
    @Test
    fun aLooseTileTheAreaNeedsHoldsTheMarkBack() {
        for (layer in BlockLayer.entries) {
            val p = Phone()
            p.wholeCells = true
            p.list = listOf(small())
            p.downloaded(p.list!!.single())
            p.pass()
            assertTrue(p.list!!.single().blocksOnly)
            // As an app before the blocks left it whose download met a newer version: one tile, fetched for the area, and no whole one.
            p.list = p.list!!.map { it.copy(blocksOnly = false) }
            val t = p.takes(small(), layer).getValue(14).let { s -> var f: Triple<Int, Int, Int>? = null; s.forEachRow { y, x0, _ -> f = Triple(14, x0, y) }; f!! }
            val newer = if (layer == BlockLayer.MAP) "s/osm@v2" else "s/dem@v2"
            p.put(newer, t, "<html>".toByteArray())
            p.fetched(newer, listOf(t))
            assertTrue(p.moving(p.list!!.single()).inBlocksWhole())
            assertEquals(BlockMovePass.Stop.DONE, p.pass())
            assertEquals(setOf(name(newer, t)), p.loose(), "$layer")
            assertFalse(p.list!!.single().blocksOnly, "$layer: it may be the only copy at that version")
        }
    }

    /** Blocks of a copy the area does not read are not its own for the chip, so they give no mark: with it the area would read as missing them. */
    @Test
    fun blocksOfACopyItDoesNotReadGiveNoMark() {
        val p = Phone()
        p.wholeCells = true
        p.list = listOf(small())
        p.downloaded(p.list!!.single())
        // The z14 of the map came at another version, by a source that moved on.
        val z14 = p.loose().filter { it.startsWith("$osm1/14/") }.map { k -> k.split('/').let { (_, _, z, x, y) -> Triple(z.toInt(), x.toInt(), y.substringBefore('.').toInt()) } }
        z14.forEach { p.cache.remove(name(osm1, it)) }
        p.fill("s/osm@v2", z14)
        assertEquals(BlockMovePass.Stop.DONE, p.pass())
        assertEquals(emptySet(), p.loose(), "it moved all the same")
        val r = p.list!!.single()
        assertFalse(r.blocksOnly)
        assertFalse(p.moving(r).inBlocksWhole())
        assertTrue(Areas.byOutline(r), "the chip takes it at its outline, as before")
        // Once the area reads that version too, both say it is whole.
        p.osm = listOf(osm1, "s/osm@v2")
        assertTrue(p.moving(r).inBlocksWhole())
        assertTrue(p.chip(r.copy(blocksOnly = true)).cells!!(13, dem.x, dem.y))
    }

    /** A download of an area that an app before the blocks made takes the loose tiles itself, and the mover may never look at it again. */
    @Test
    fun aDownloadBeforeTheFirstWalkSaysThatTilesMoved() {
        val old = small()
        val saved = ArrayList<String>()
        fun moved(r: Areas.Record?, disk: Boolean = true) = movedAtDownload(r) { saved += it; disk }
        assertTrue(moved(old), "never walked, and may have loose tiles")
        assertEquals(listOf(old.id), saved)
        // It is on the disk already, or there is nothing to say: no save, so none that fails.
        assertTrue(moved(old.copy(moved = true, blocksOnly = true), disk = false))
        assertFalse(moved(old.copy(blocksOnly = true), disk = false), "made in blocks by this app")
        assertFalse(moved(null, disk = false), "a new area")
        assertFalse(moved(old.copy(madeInBlocks = true), disk = false), "one that this app made and did not finish") // T576
        assertEquals(1, saved.size)
    }

    /** A disk that does not take the mark: the download does not start. */
    @Test
    fun aDownloadWhoseMarkIsNotSavedDoesNotStart() {
        val e = assertFailsWith<IllegalStateException> { movedAtDownload(small()) { false } }
        assertEquals(START_NOT_SAVED, e.message)
    }

    /** [Areas] saves the mark and only then lets anybody read it. */
    @Test
    fun theMarkOfMovingIsOnTheDiskBeforeItIsRead() {
        val mark = java.io.File("src/main/kotlin/io/github/jasondorjeshort/dystopo/app/areas/Areas.kt").readText().substringAfter("internal fun markMoved(").substringBefore("\n    }\n")
        assertTrue(mark.indexOf("write(") in 0 until mark.indexOf("if (!saved) return false"), mark)
        assertTrue(mark.indexOf("if (!saved) return false") < mark.indexOf("records.putAll("), mark)
        assertTrue(mark.indexOf("records.putAll(") < mark.indexOf("changed(save = false)"), mark)
    }

    /** Open sea is a map tile of no bytes. The cache writes it as one byte; in a block it is held and empty. */
    @Test
    fun anEmptyMapTileMoves() {
        val p = Phone()
        p.fill(osm1, tiles(map))
        val sea = tiles(map).last()
        p.put(osm1, sea, ByteArray(0))
        val end = p.move(map).single()
        assertEquals(listOf<Any?>(State.COMMITTED, 85, emptyMap<Left, Int>()), listOf(end.state, end.moved, end.left), end.why)
        assertEquals(emptySet(), p.loose())
        assertTrue(p.held.has(osm1, sea.first, sea.second, sea.third, "pbf"))
        assertContentEquals(ByteArray(0), p.held.read(osm1, sea.first, sea.second, sea.third, "pbf"))
        assertEquals(BlockTiles.whole(map, 14), p.held.inBlocks(osm1, map))
        assertEquals(emptyList(), p.move(map), "nothing is left to do")
    }

    /** A walk that ends between an area's last block and its mark leaves a finished area with nothing loose and no mark. */
    @Test
    fun aMarkThatWasMissedComesLater() {
        val p = Phone()
        p.wholeCells = true
        p.list = listOf(small())
        p.downloaded(p.list!!.single())
        p.pass()
        p.list = p.list!!.map { it.copy(blocksOnly = false) }
        assertTrue(File(p.dir, "no_backup/blocks-move.json").delete())
        assertEquals(BlockMovePass.Stop.DONE, p.pass())
        assertEquals(0, p.looked)
        assertTrue(p.list!!.single().blocksOnly)
    }

    /** T573c: whose an area is its asks say, not the trip its record names. */
    @Test
    fun theUsersAreaMovesThoughATripJoinedIt() {
        val p = Phone()
        val r = area().copy(tripId = "t")
        p.fill(osm1, tiles(map))
        p.list = listOf(r)
        p.users = setOf(r.id)
        assertTrue(BlockMovePass.moves(r) { false })
        assertEquals(BlockMovePass.Stop.DONE, p.pass())
        assertTrue(p.loose().size < 85, "${p.loose().size}")
    }

    @Test
    fun whatIsNotMoved() {
        val r = area()
        val not = mapOf(
            "a map file's" to r.copy(pack = "rainier"), "may be cleared" to r.copy(pinned = false), "a trip's corridor" to r.copy(tripId = "t"), "in blocks" to r.copy(blocksOnly = true),
            "made by this app, what is loose there was viewed" to r.copy(madeInBlocks = true),
            "of a newer app" to r.copy(opaque = Areas.Record.Opaque(emptyMap(), "a newer version")),
        )
        for ((what, n) in not) {
            assertFalse(BlockMovePass.moves(n) { it.tripId != null }, what)
            val p = Phone()
            p.fill(osm1, tiles(map))
            p.list = listOf(n)
            assertEquals(BlockMovePass.Stop.NOTHING, p.pass(), what)
            assertEquals(85, p.loose().size, what)
            assertEquals(listOf(n), p.list, what)
            // With an area over the same ground its tiles move all the same.
            if (what != "of a newer app") {
                p.list = listOf(n, small())
                p.pass()
                assertTrue(p.loose().size < 85, what)
            }
        }
        // An entry of the list that says nothing may be an area over any of these.
        val p = Phone()
        p.fill(osm1, tiles(map))
        p.list = null
        assertEquals(BlockMovePass.Stop.UNSURE, p.pass())
        assertEquals(85, p.loose().size)
    }

    @Test
    fun aRoadsRowMoves() {
        val p = Phone()
        val a = AreaOfInterest(area().area.shape, 7, 7, "A country")
        p.list = listOf(Areas.Record(a.id, "A country", a, 500, state = "done", source = "s"))
        val z7 = listOf(Triple(7, 20, 45))
        p.fill(osm1, z7)
        p.put(dem1, z7[0]) // only viewed: the row has no elevation
        assertEquals(BlockMovePass.Stop.DONE, p.pass())
        assertEquals(setOf(name(dem1, z7[0])), p.loose())
        p.allThere(osm1, z7)
        assertEquals(1, p.saved(BlockKey(BlockLayer.MAP, 7, 20, 45)).size)
        assertEquals(1, p.looked, "the elevation is not the row's: no block to look at")
    }

    /** Kept on the disk before the first tile goes; where it cannot be, none goes. */
    @Test
    fun movedIsSavedFirst() {
        val p = Phone()
        p.list = listOf(small())
        p.downloaded(p.list!!.single())
        val was = p.loose()
        p.saves = false
        assertEquals(BlockMovePass.Stop.UNSAVED, p.pass())
        assertEquals(was, p.loose())
        p.saves = true
        val at = ArrayList<String>()
        p.onStep = { s, _ -> at += s; if (s == "REMOVED") assertTrue(p.list!!.single().moved) }
        p.pass()
        assertEquals("SAVED", at.first())
        assertTrue("REMOVED" in at)
        // It lives on in the want store, which the app writes the areas to.
        val book = WantBook(kotlin.random.Random(1)).also { it.sync(p.list!!) }
        assertTrue(WantBook(kotlin.random.Random(2)).adopt(io.github.jasondorjeshort.dystopo.areas.WantStore.decode(book.store.encode())).single().moved)
        // An older app that saved the area dropped it: it comes back, though nothing is loose.
        p.list = p.list!!.map { it.copy(moved = false, blocksOnly = false) }
        p.pass()
        assertTrue(p.list!!.single().moved)
    }

    @Test
    fun anUnchangedRestIsNotLookedAt() {
        val p = Phone()
        p.list = listOf(area(state = "partial"))
        p.fill(osm1, tiles(map, 13))
        val viewed = listOf(Triple(14, 2640, 5760), Triple(14, 2647, 5767))
        viewed.forEach { p.put(osm1, it) }
        assertEquals(BlockMovePass.Stop.DONE, p.pass())
        assertEquals(1, p.looked)
        assertEquals(viewed.map { name(osm1, it) }.toSet(), p.loose())
        assertEquals(BlockMovePass.Stop.NOTHING, p.pass())
        assertEquals(0, p.looked)
        // At another start as well, until something comes or the area is another.
        val q = p.settle().killed()
        assertEquals(BlockMovePass.Stop.NOTHING, q.pass())
        q.fill(osm1, listOf(Triple(14, 2641, 5760)))
        assertEquals(BlockMovePass.Stop.DONE, q.pass())
        assertEquals(1, q.looked)
        q.list = q.list!!.map { it.copy(state = "done") }
        assertEquals(BlockMovePass.Stop.DONE, q.pass())
        assertEquals(emptySet(), q.loose())
        // What another start may do better is looked at again: here the folder could not be synced.
        val r = Phone()
        r.fill(dem1, tiles(dem, 14))
        r.onStep = { s, _ -> if (s == "FOLDER_SYNC") throw IOException("no sync") }
        assertEquals(BlockMovePass.Stop.DONE, r.pass())
        assertEquals(5, r.loose().size)
        r.onStep = { _, _ -> }
        assertEquals(BlockMovePass.Stop.DONE, r.pass())
        assertEquals(emptySet(), r.loose())
    }

    /** What waits for the mover waits no longer than it goes on, however it ends. */
    @Test
    fun pendingEnds() {
        fun phone() = Phone().also { p ->
            p.list = listOf(small(), small(at = 3.3), area(top = 13, from = 0.9, to = 0.95).copy(blocksOnly = true))
            p.list!!.take(2).forEach { r -> p.downloaded(r) }
        }
        fun Phone.waiting() = list!!.map { ahead.pending(it.id) }
        val p = phone()
        assertEquals(listOf(false, false, false), p.waiting())
        val seen = ArrayList<List<Boolean>>()
        p.next = { _, _ -> seen += p.waiting(); true }
        p.cache.put(name(osm1, Triple(14, 2642, 5762)), "<html>".toByteArray()) // one that stays for good holds nobody up
        assertEquals(BlockMovePass.Stop.DONE, p.pass())
        assertEquals(listOf(true, true, false), seen.first())
        assertTrue(listOf(false, true, false) in seen || listOf(true, false, false) in seen, "one is passed before the other: ${seen.distinct()}")
        assertEquals(listOf(false, false, false), p.waiting())
        // Stopped, given up, or thrown.
        val ends = listOf<Pair<BlockMovePass.Stop?, (Phone) -> Unit>>(
            BlockMovePass.Stop.STOPPED to { q -> q.next = { done, _ -> done < 2 } },
            BlockMovePass.Stop.FULL to { q -> q.room = 0 },
            BlockMovePass.Stop.UNSURE to { q -> q.sure = false },
            null to { q -> q.next = { _, _ -> throw IllegalStateException("a defect") } },
        )
        for ((stop, how) in ends) {
            val q = phone()
            how(q)
            assertEquals(stop, runCatching { q.pass() }.getOrNull())
            assertEquals(listOf(false, false, false), q.waiting(), "$stop")
            assertFalse(q.loose().isEmpty())
        }
    }

    /** The list as it is at each block: an area removed, or finished by a download the walk waited for. */
    @Test
    fun theWalkFollowsTheList() {
        val p = Phone()
        p.list = listOf(small(), small(at = 0.7))
        p.list!!.forEach { r -> p.downloaded(r) }
        val gone = p.list!![0]
        var still: Boolean? = null
        p.next = { done, _ ->
            if (done == 1) p.list = p.list!!.filter { it.id != gone.id }
            if (done == 2) still = p.ahead.pending(gone.id)
            true
        }
        assertEquals(BlockMovePass.Stop.DONE, p.pass())
        assertEquals(false, still, "it is no longer waited for from the next block on")
        assertFalse(p.ahead.pending(gone.id))
        assertFalse(p.loose().isEmpty(), "the removal deletes them, not this")
        // A block whose area changes under it every time is left for the next opening, not tried for ever.
        val q = Phone()
        q.fill(dem1, tiles(dem, 14))
        q.onStep = { s, _ -> if (s == "FOLDER_SYNC") q.download = true }
        assertEquals(BlockMovePass.Stop.DONE, q.pass())
        assertEquals(BlockMovePass.TRIES, q.looked)
        assertEquals(5, q.loose().size)
        assertFalse(q.list!!.single().blocksOnly)
        q.download = false
        q.onStep = { _, _ -> }
        q.pass()
        assertEquals(emptySet(), q.loose())
    }

    // ---- T615: the sizes after a walk ----

    /** A phone with finished areas an older app fetched in whole cells, at [at] in the square, each with a size that app wrote. */
    private fun older(vararg at: Double) = Phone().also { p ->
        p.wholeCells = true
        p.list = at.map { small(at = it).copy(bytes = 7, estimateBytes = 7) }
        p.list!!.forEach { p.downloaded(it) }
    }

    private fun Phone.sizes() = list!!.map { it.bytes }

    /** The area's own pass counts in the middle of the move: too little, and nobody but the walk's end counts again. */
    @Test
    fun aPassInTheMiddleOfTheMoveIsCountedOver() {
        val p = older(0.3)
        val id = p.list!!.single().id
        p.next = { done, of ->
            if (done == of / 2) p.list = p.list!!.map { r -> p.size(r).let { r.copy(bytes = it.bytes, estimateBytes = it.planned) } }
            true
        }
        assertEquals(BlockMovePass.Stop.DONE, p.pass())
        val held = p.store.all().sumOf { it.bytes }
        val middle = p.sizes().single()
        assertTrue(middle in 8 until held, "the pass counted $middle of $held")
        assertEquals(setOf(id), p.notes.owed())
        assertEquals(1, p.count())
        assertEquals(listOf(held), p.sizes())
        assertEquals(emptySet(), p.notes.owed())
        // Nothing is counted at any later start.
        val q = p.settle().killed()
        assertEquals(BlockMovePass.Stop.NOTHING, q.pass())
        assertEquals(0, q.count { error("counted") })
    }

    /** A kill in the walk, between its end and the count, or in the count: the next start counts, and only what is left. */
    @Test
    fun aKillBeforeTheCountIsMadeGood() {
        val p = older(0.3, 3.3)
        p.next = { done, _ -> done < 3 }
        assertEquals(BlockMovePass.Stop.STOPPED, p.pass())
        assertTrue(p.notes.owed().isNotEmpty())
        val q = p.settle().killed()
        assertEquals(BlockMovePass.Stop.DONE, q.pass())
        val r = q.settle().killed()
        assertEquals(BlockMovePass.Stop.NOTHING, r.pass())
        var asked = 0
        assertEquals(1, r.count(wait = { asked++ == 0 }))
        assertEquals(1, r.sizes().count { it == 7L })
        assertEquals(0, r.count(disk = false), "what the disk did not take is still to count")
        assertEquals(1, r.notes.owed().size)
        val s = r.killed()
        assertEquals(1, s.count())
        assertEquals(s.list!!.map { s.size(it).bytes }, s.sizes())
        assertEquals(emptySet(), s.notes.owed())
    }

    // ---- T617: what was made from the tiles, after the count ----

    /** The list as the next start reads it from the disk. */
    private fun Phone.reread() { list = WantBook().adopt(WantStore.decode(WantBook().also { it.sync(list!!) }.store.encode())) }

    private fun owed(r: Areas.Record, mark: String) =
        AreaRouting.graphNeeded(listOf(r), mapOf(r.id to AreaRouting.GraphFiles(true, AreaRouting.BuildMark(mark, AreaRouting.BuildMark.BUILT, AreaRouting.GRAPH_FORMAT)))).map { it.why }

    /** The count writes another size, and the graph and the search are as current as before it: one built before, one that is being built, one built after; also at the next start. */
    @Test
    fun aCountMakesNothingStale() {
        val p = older(0.3)
        val before = p.list!!.single()
        val mark = "${before.id}||0:7:null" // as v0.1.60 wrote it
        val building = AreaRouting.AreaState(before, File("a-graph.idx"))
        val search = AreaTiles.searchKey(before)
        assertEquals(BlockMovePass.Stop.DONE, p.pass())
        assertEquals(1, p.count())
        repeat(2) { start ->
            val r = p.list!!.single()
            assertTrue(r.bytes > 7, "${r.bytes}")
            assertEquals(p.size(r).bytes, r.bytes)
            assertEquals(emptyList(), owed(r, mark), "start $start")
            assertEquals(building.stamp, AreaRouting.stampOf(r))
            assertEquals(search, AreaTiles.searchKey(r))
            assertEquals(listOf("stale"), owed(r, "${before.id}||0:6:null"), "what was stale stays stale")
            // Other tiles under the same count, versions and time, and a count after that.
            val other = r.copy(bytes = r.bytes + 1)
            assertEquals(listOf("stale"), owed(other, mark))
            assertNotEquals(search, AreaTiles.searchKey(other))
            val again = MoveCounts.sized(other, other, MoveCounts.Size(99, 99)) { true }!!
            assertEquals(99, again.bytes)
            assertEquals(AreaRouting.stampOf(other), AreaRouting.stampOf(again))
            // Counted twice, and back at the first size.
            for (n in listOf(99L, 7L)) assertEquals(mark, AreaRouting.stampOf(MoveCounts.sized(r, r, MoveCounts.Size(n, n)) { true }!!))
            p.reread()
        }
    }

    /** The routes' work and the count end in either order: the mark the work leaves is current, now, at the next start, and after one more count. */
    @Test
    fun theGraphIsCurrentWhicheverEndsLast() {
        for (routesLast in listOf(false, true)) for (begunBefore in listOf(true, false)) {
            if (!routesLast && !begunBefore) continue // it cannot end before the count and begin after it
            val p = older(0.3)
            fun work() = AreaRouting.AreaState(p.list!!.single(), File("a-graph.idx"))
            assertEquals(BlockMovePass.Stop.DONE, p.pass())
            val early = work()
            var mark = if (routesLast) null else early.stamp
            assertEquals(1, p.count())
            if (mark == null) mark = (if (begunBefore) early else work()).stamp
            val why = "routes last $routesLast, begun before the count $begunBefore"
            assertTrue(p.sizes().single() > 7)
            assertEquals(emptyList(), owed(p.list!!.single(), mark), why)
            p.reread()
            val r = p.list!!.single()
            assertEquals(emptyList(), owed(r, mark), why)
            assertEquals(emptyList(), owed(MoveCounts.sized(r, r, MoveCounts.Size(99, 99)) { true }!!, mark), why)
        }
        // Counted by the app before T617, which kept no key: a mark written after that count holds the new bytes and stays, one from before it is stale until a route looks.
        val old = older(0.3).list!!.single()
        val counted = old.copy(bytes = 50)
        val now = MoveCounts.sized(counted, counted, MoveCounts.Size(60, 60)) { true }!!
        for (r in listOf(counted, now)) {
            assertEquals(emptyList(), owed(r, "${old.id}||0:50:null"))
            assertEquals(listOf("stale"), owed(r, AreaRouting.stampOf(old)))
        }
    }

    /** Killed between the walk and the count, or after it: the next start counts what is left, and the graph's mark holds at each. */
    @Test
    fun aKillAroundTheCountLeavesTheGraphCurrent() {
        val p = older(0.3)
        val mark = AreaRouting.stampOf(p.list!!.single())
        assertEquals(BlockMovePass.Stop.DONE, p.pass())
        val q = p.settle().killed().also { it.reread() }
        assertEquals(emptyList(), owed(q.list!!.single(), mark))
        // The record is written and the note that it is paid is not.
        assertEquals(0, q.count(disk = false))
        val r = q.settle().killed().also { it.reread() }
        assertEquals(1, r.notes.owed().size)
        assertEquals(1, r.count())
        assertEquals(emptyList(), owed(r.list!!.single(), mark))
        assertTrue(r.sizes().single() > 7)
    }

    /** Removed while it is counted, it does not come back; changed, it is counted again as it is now, or left where that never ends. */
    @Test
    fun aCountNeverGoesOverANewerRecord() {
        val p = older(0.3, 3.3)
        assertEquals(BlockMovePass.Stop.DONE, p.pass())
        val (a, b) = p.list!!.map { it.id }
        var n = 0
        assertEquals(1, p.count { r ->
            if (r.id == a) {
                p.list = p.list!!.filter { it.id != a }
            } else if (n++ == 0) {
                p.list = p.list!!.map { it.copy(name = "Another", bytes = 9) }
            }
        })
        assertEquals(listOf(b to "Another"), p.list!!.map { it.id to it.name })
        assertEquals(2, n)
        assertEquals(p.size(p.list!!.single()).bytes, p.sizes().single())
        assertEquals(emptySet(), p.notes.owed())
        // A block that comes or goes, or another at work who counts at his own end.
        for (how in listOf("block", "work")) {
            val q = older(0.3)
            q.pass()
            var busy = false
            n = 0
            assertEquals(0, q.count(quiet = { !busy }) {
                n++
                busy = how == "work"
                if (!busy) q.store.delete(q.store.all().first { !it.isTrunkFile }.id)
            })
            assertEquals(MoveCounts.TRIES, n)
            assertEquals(listOf(7L), q.sizes(), how)
            assertEquals(1, q.notes.owed().size)
        }
    }

    /** An area nothing went into a block for is not counted, and one whose size is right is not written. */
    @Test
    fun onlyWhatMovedIsCounted() {
        val p = older(0.3)
        val still = small(at = 3.3).copy(bytes = 5, blocksOnly = true)
        p.list = p.list!! + still
        p.room = 0
        assertEquals(BlockMovePass.Stop.FULL, p.pass())
        assertEquals(emptySet(), p.notes.owed(), "nothing went into a block")
        p.room = 1L shl 40
        assertEquals(BlockMovePass.Stop.DONE, p.pass())
        p.list = p.list!!.map { r -> if (r.id == still.id) r else p.size(r).let { r.copy(bytes = it.bytes, estimateBytes = it.planned) } }
        assertEquals(1, p.count())
        assertEquals(0, p.writes)
        assertEquals(5L, p.list!!.last().bytes)
    }

    /** The estimate is of the ground the size is of: the whole cells an older app fetched are in both, once. */
    @Test
    fun theEstimateCountsTheSameGround() {
        val p = older(0.3)
        val r = p.list!!.single()
        val asked = areaFetch(askedOf(r.area, r.source), null).bytes
        assertEquals(asked, p.size(r).planned, "nothing is in blocks yet")
        assertEquals(BlockMovePass.Stop.DONE, p.pass())
        val planned = p.size(r).planned
        assertTrue(planned > asked * 5 / 4, "$planned beside $asked")
        val keys = p.store.all().groupBy { it.key }
        fun BlockTiles.estimate(key: BlockKey) = ArrayList<Long>().also { l -> BlockTiles.forEach(key, key.holds) { z, x, y -> if (has(BlockTiles.index(key, z, x, y))) l += AreaManifest.estimate(key.layer.route, z) } }.sum()
        val held = keys.entries.sumOf { (k, f) -> f.fold(BlockTiles()) { t, h -> t + p.store.tilesOf(h) }.estimate(k) }
        assertTrue(planned >= held, "$planned of $held held")
        assertTrue(planned - held < asked / 4, "what is asked for and not held is little: $planned, $held, $asked")
    }

    /** The driver counts after the walk, before it says that it is done; which areas, the walk wrote down before their first tile went. */
    @Test
    fun theDriverCountsAtTheEnd() {
        val drive = File("src/main/kotlin/io/github/jasondorjeshort/dystopo/app/blocks/BlockMoveWork.kt").readText().substringAfter("BlockMovePass.Stop.NOTHING, BlockMovePass.Stop.DONE ->")
        assertTrue(drive.indexOf("count(service)") in 0 until drive.indexOf("over(\"done\", null)"))
        val p = older(0.3)
        p.onStep = { s, _ -> if (s == "REMOVED") assertEquals(setOf(p.list!!.single().id), p.notes.owed()) }
        assertEquals(BlockMovePass.Stop.DONE, p.pass())
        assertEquals(emptySet(), p.loose())
    }

    @Test
    fun theDaysHourIsKept() {
        val dir = Files.createTempDirectory("notes").toFile()
        try {
            val f = File(dir, "a/blocks-move.json")
            val n = MoveNotes(f)
            n.spend("2026-12-25", 1_000)
            n.spend("2026-12-25", 500)
            n.rest("a", -7L)
            n.rest("b", 8L)
            val again = MoveNotes(f)
            assertEquals(listOf(1_500L, 0L), listOf(again.spent("2026-12-25"), again.spent("2026-12-26")))
            assertEquals(listOf<Long?>(-7L, 8L, null), listOf(again.rest("a"), again.rest("b"), again.rest("c")))
            again.keep(setOf("b"))
            again.spend("2026-12-26", 3)
            assertEquals(listOf<Long?>(null, 8L, 3L), MoveNotes(f).let { listOf(it.rest("a"), it.rest("b"), it.spent("2026-12-26")) })
            f.writeText("{")
            assertEquals(0L, MoveNotes(f).spent("2026-12-26"))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun theGate() {
        val hour = MoveGate.DAY_MS
        assertEquals(MoveGate.Go, MoveGate.turn(onScreen = true, notified = false, spentMs = 2 * hour, busy = null))
        assertEquals(MoveGate.Go, MoveGate.turn(onScreen = false, notified = true, spentMs = hour - 1, busy = null))
        assertTrue(MoveGate.turn(onScreen = false, notified = true, spentMs = hour, busy = null) is MoveGate.Stop)
        assertTrue(MoveGate.turn(onScreen = false, notified = false, spentMs = 0, busy = null) is MoveGate.Stop, "whoever else has a notification")
        assertTrue(MoveGate.turn(onScreen = false, notified = false, spentMs = 0, busy = "a download") is MoveGate.Stop, "it does not go on by itself")
        for (screen in listOf(true, false)) assertEquals(MoveGate.Wait("a recording"), MoveGate.turn(screen, notified = true, spentMs = 0, busy = "a recording"))
        // The notification: from the screen, for enough blocks, and not over a mover that waits.
        assertTrue(MoveGate.notifies(onScreen = true, notified = false, refused = false, left = 20))
        assertFalse(MoveGate.notifies(onScreen = true, notified = false, refused = false, left = 19))
        assertFalse(MoveGate.notifies(onScreen = false, notified = false, refused = false, left = 500))
        assertFalse(MoveGate.notifies(onScreen = true, notified = false, refused = true, left = 500))
        assertFalse(MoveGate.notifies(onScreen = true, notified = true, refused = false, left = 500))
        assertTrue(MoveGate.holds(moving = true, waitedMs = 29_000))
        assertFalse(MoveGate.holds(moving = true, waitedMs = 30_000))
        assertFalse(MoveGate.holds(moving = false, waitedMs = 0))
        // On the screen half the time is the map's.
        assertEquals(listOf(40L, 0L, 5_000L), listOf(MoveGate.restMs(true, 40), MoveGate.restMs(false, 40), MoveGate.restMs(true, 60_000)))
    }

    @Test
    fun theWords() {
        assertEquals("Tidying offline maps", MOVE_TITLE)
        assertEquals("123 of 456 pieces. Nothing is downloaded.", moveText(123, 456))
        assertEquals("0 of 5,000 pieces. Nothing is downloaded.", moveText(-1, 5_000))
        assertEquals("1,204 of 1,204 pieces. Nothing is downloaded.", moveText(1_300, 1_204))
    }

    private companion object {
        const val NOW = 1_000_000L
    }
}
