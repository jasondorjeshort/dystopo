package io.github.jasondorjeshort.dystopo.app.blocks

import io.github.jasondorjeshort.dystopo.app.DystopoApp
import io.github.jasondorjeshort.dystopo.app.areas.AreaCopies
import io.github.jasondorjeshort.dystopo.app.areas.AreaDownload
import io.github.jasondorjeshort.dystopo.app.areas.AreaLoop
import io.github.jasondorjeshort.dystopo.app.areas.Areas
import io.github.jasondorjeshort.dystopo.app.areas.SpanList
import io.github.jasondorjeshort.dystopo.app.areas.WantedBlocks
import io.github.jasondorjeshort.dystopo.app.online.BothStores
import io.github.jasondorjeshort.dystopo.app.online.HeldReader
import io.github.jasondorjeshort.dystopo.areas.BlockContent
import io.github.jasondorjeshort.dystopo.areas.BlockKey
import io.github.jasondorjeshort.dystopo.areas.BlockLayer
import io.github.jasondorjeshort.dystopo.areas.BlockTile
import io.github.jasondorjeshort.dystopo.areas.BlockTiles
import io.github.jasondorjeshort.dystopo.areas.CellBlocks
import io.github.jasondorjeshort.dystopo.areas.CellKey
import io.github.jasondorjeshort.dystopo.areas.CellRecord
import io.github.jasondorjeshort.dystopo.areas.Cells
import io.github.jasondorjeshort.dystopo.areas.MapSchema
import io.github.jasondorjeshort.dystopo.areas.TileSet
import io.github.jasondorjeshort.dystopo.packs.HeldPart
import io.github.jasondorjeshort.dystopo.routing.RoadsLayer
import java.io.ByteArrayInputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.util.EnumMap
import java.util.zip.CRC32
import java.util.zip.GZIPInputStream

/**
 * T572b (ADR 0089): what the areas on a phone hold as loose tiles, from before the blocks, moves into blocks: in the background, a
 * block at a time, resumed from what still lies loose. Nothing is fetched and nothing goes before what replaces it was read back.
 */
object BlockMigration {
    /** The mover's areas still ahead. */
    internal val ahead = MoveAhead({ AreaLoop.wake("moved") }) { id -> AreaDownload.job?.let { it.running && it.id == id } == true }

    /** This process's one mover ([BlockMoveDriver]); null before the first screen. */
    @Volatile internal var driver: BlockMoveDriver? = null
        private set

    /** Asked at the first screen, of the launch's `pending` stage: a thread of its own does the rest. */
    @Synchronized
    fun start(app: DystopoApp) {
        (driver ?: BlockMoveDriver(app, ahead).also { driver = it }).start()
    }

    /**
     * Whether a mover of this process is running, or paused and sure to go on without the user, and still has area [areaId] to pass.
     * Whoever would fetch for the area by itself waits that long; a tap does not. See [MoveAhead] for when it is false.
     *
     * False is always safe: a download then takes the area's loose tiles into its blocks itself and asks for none of them
     * ([BlockGather]), and the mover gives way to it as to any download.
     */
    fun pending(areaId: String): Boolean = ahead.pending(areaId)
}

/**
 * T572b: the areas a mover still has to pass, for [BlockMigration.pending]: empty but while one goes on ([during]). So nobody waits for
 * one that did not start (no screen, a refused notification, the day's hour used up, a low battery), that ended, or that gave up.
 *
 * A pause of the mover's own (a download, a navigation, a recording) stays inside [during] only if it goes on by itself afterwards.
 * An area whose own download runs is not ahead, however the mover stands: **the mover gives way**, or each would wait for the other.
 *
 * [passed] is called whenever an area is no longer ahead: whoever waited for it goes on.
 */
internal class MoveAhead(private val passed: () -> Unit = {}, private val downloads: (areaId: String) -> Boolean) {
    @Volatile private var areas: Set<String> = emptySet()

    fun pending(areaId: String): Boolean = areaId in areas && !downloads(areaId)

    /** Runs [move] over the areas [ids]; it calls what it is given as it has passed one. However it ends, none is ahead then. */
    fun during(ids: Collection<String>, move: (passed: (String) -> Unit) -> Unit) {
        areas = ids.toSet()
        try {
            move { areas = areas - it; passed() }
        } finally {
            areas = emptySet()
            passed()
        }
    }
}

/** An area whose loose tiles move: its record, the copies it [reads] by route ([Areas.copiesOf]), and its [AreaCopies] over any others. */
internal class MovingArea(
    val r: Areas.Record,
    val reads: Map<String, List<String>>,
    /** The ledger's records of a cell; it is loaded before anything moves. */
    private val records: (CellKey) -> List<CellRecord>,
    /** The tiles it asks for ([Areas.pinCover]); made once, it is many. */
    cover: () -> Map<Int, TileSet>,
    /** The tiles of a layer that its download takes ([WantedBlocks.takes]): fewer. */
    private val takes: (BlockLayer) -> Map<Int, TileSet>,
    /** The same at most ([WantedBlocks.takesAtMost]): what is loose beside these was only viewed. */
    private val takesAtMost: (BlockLayer) -> Map<Int, TileSet>,
    private val over: (Areas.Record, Map<String, List<String>>, () -> Map<Int, TileSet>) -> AreaCopies,
) {
    private val cover by lazy(cover)
    private val made = HashMap<Pair<String, List<String>>, AreaCopies>()

    /** What of the area lies under the copies [names] of [layer]. Kept: its cover is many tiles. */
    private fun copies(layer: BlockLayer, names: List<String>) = made.getOrPut(layer.route to names) { over(r, reads + (layer.route to names)) { cover } }

    /**
     * The loose tiles of [copy] in [key] that are the area's ([AreaCopies.looseTilesOf]). Under a copy it does not read (the source moved
     * on while the area was fetched, or no source is set now) only those of a cell that a download fetched at that version.
     */
    fun own(copy: String, key: BlockKey, names: List<String>): BlockTiles {
        val t = copies(key.layer, names).looseTilesOf(copy, key)
        if (t.count == 0 || copy in reads[key.layer.route].orEmpty()) return t
        var some = BlockTiles()
        BlockTiles.forEach(key, key.holds) { z, x, y -> BlockTiles.index(key, z, x, y).let { i -> if (t.has(i) && dated(copy, key.layer, z, x, y)) some = some.plus(i) } }
        return some
    }

    /** Whether any of its loose tiles in [blocks] is one its download takes: until that is in a block, the area is not in blocks alone. */
    fun lacksLoose(blocks: Collection<BlockKey>, names: List<String>): Boolean {
        val at = BlockLayer.entries.associateWith(takesAtMost)
        return blocks.any { key ->
            val tiles = at.getValue(key.layer)
            names.any { copy ->
                val t = own(copy, key, names)
                var some = false
                if (t.count > 0) BlockTiles.forEach(key, key.holds) { z, x, y -> if (t.has(BlockTiles.index(key, z, x, y)) && tiles[z]?.contains(x, y) == true) some = true }
                some
            }
        }
    }

    private fun dated(copy: String, layer: BlockLayer, z: Int, x: Int, y: Int): Boolean {
        val version = copy.substringAfter('@', "")
        return records(Cells.keyOf(copy.substringBefore('/'), layer.route, z, x, y)).any { it.version == version && it.fetchedAtMs > 0 }
    }

    /** Its part of [copy] in [key], as the area reads it now. */
    fun part(copy: String, key: BlockKey, names: List<String>): HeldPart? = copies(key.layer, names).partsOf(key).firstOrNull { it.copy.id == copy }

    /** What lies loose where the area asks: the blocks and trunk tiles that is in, and [sum], another for any other tiles or another rule whose they are. */
    class Rest(val blocks: Set<BlockKey>, val sum: Long)

    /** The deepest zoom the area asks of [layer]; -1 for none, as a roads row has no elevation. */
    private fun top(layer: BlockLayer): Int = r.area.let { a ->
        if (layer == BlockLayer.MAP) a.maxZoom else if (a.demTop < a.minZoom || RoadsLayer.roadsOnly(a)) -1 else a.demMaxZoom ?: a.maxZoom
    }

    /** [Rest] among the loose tiles of [names], whoever fetched them. It reads the index's rows alone. */
    fun rest(loose: HeldReader, names: Collection<String>): Rest {
        val blocks = LinkedHashSet<BlockKey>()
        var sum = listOf(r.state, r.raise != null, if (r.heldInPart) 1 else null, r.area.id, r.source, r.versions).toString().fold(FNV) { h, c -> (h xor c.code.toLong()) * FNV_PRIME }
        fun add(n: Int) { sum = (sum xor n.toLong()) * FNV_PRIME }
        val spans = SpanList()
        for (layer in BlockLayer.entries) for (copy in (reads[layer.route].orEmpty() + names.filter { it.substringAfter('/').substringBefore('@') == layer.route }).distinct().sorted()) {
            for ((z, tiles) in cover.entries.sortedBy { it.key }) if (z <= minOf(top(layer), layer.holds)) tiles.forEachRow { y, x0, x1 ->
                spans.clear()
                loose.spans(copy, layer.ext, z, y, x0, x1, spans)
                spans.forEach { a, b ->
                    add(copy.hashCode()); add(z); add(y); add(a); add(b)
                    var x = a
                    while (x <= b) {
                        val key = BlockKey.of(layer, z, x, y) ?: break
                        blocks += key
                        x = (key.x + 1) shl (z - key.z)
                    }
                }
            }
        }
        return Rest(blocks, sum)
    }

    /**
     * Whether blocks hold every tile a download of the area takes from the zooms a square counts from, by the rule of the chip
     * ([AreaCopies.byTiles]) and as it reads the area once that is marked: under the copies the area reads, nothing loose. Only then does
     * the chip say the same by its tiles as by its outline. A trunk tile that is missing is asked for all the same.
     */
    fun inBlocksWhole(): Boolean {
        val marked = over(r.copy(blocksOnly = true), reads) { cover }
        val want = HashMap<BlockKey, BlockTiles>()
        for (layer in BlockLayer.entries) for ((z, tiles) in takes(layer)) if (z in maxOf(r.area.minZoom, BlockLayer.MAP.root)..minOf(top(layer), layer.deepest)) tiles.forEachRow { y, x0, x1 ->
            for (x in x0..x1) BlockKey.of(layer, z, x, y)?.let { k -> want[k] = (want[k] ?: BlockTiles()).plus(BlockTiles.index(k, z, x, y)) }
        }
        return want.all { (k, t) -> AreaCopies.lacking(marked.partsOf(k), t).count == 0 }
    }

    private companion object {
        const val FNV = -0x340d631b7bdddcdbL
        const val FNV_PRIME = 0x100000001b3L
    }
}

/**
 * T572b: moves one block's loose tiles into its file, for every area on it at once. The order is [BlockGather]'s: write, sync the file
 * and its folder, read back, ask the areas again, and only then the loose tiles go, each compared with the block once more. A stop
 * anywhere leaves every tile in the one place or in both, and the next [move] goes on from what lies loose.
 *
 * Not [BlockGather] itself: that takes what was only viewed too, and frees the other versions of the block. Here each copy keeps its
 * own file, and one goes only when the same copy's new file has every tile of it.
 *
 * What stays loose stays the area's: a tile that cannot be read, is no whole tile, or was made for a view from a coarser zoom. The area's
 * next download fetches it. A tile the area lacks is not taken for one the source has none of, though its cell was fetched whole: an
 * older app left out what a map on the phone had, and that map may be gone. The block is kept aside, and the tile is asked for once.
 */
internal class BlockMover(
    private val store: BlockStore,
    private val held: BothStores,
    /** What all areas want at this moment. */
    private val wanted: () -> WantedBlocks.Now,
    /** Every copy there is a loose tile of, `<source>/<route>[@<version>]`; those of other routes are left out here. */
    private val looseCopies: () -> Collection<String>,
    /** Deletes a loose tile by its key. */
    private val remove: (String) -> Unit,
    /** Whether the index and the ledger are read: until then nobody can say whose a tile is, or its schema. */
    private val sure: () -> Boolean,
    /** Whether a download runs: it goes first. */
    private val giveWay: () -> Boolean = { false },
    /** Whether a view made this elevation tile from a coarser zoom than a download has. */
    private val coarse: (copy: String, z: Int, bytes: ByteArray) -> Boolean = { _, _, _ -> false },
    private val room: () -> Long = { store.root.absoluteFile.let { f -> generateSequence(f) { it.parentFile }.first { it.exists() }.usableSpace } },
) {
    enum class State {
        /** No loose tile here can move. */
        NOTHING,

        /** In a saved block. */
        COMMITTED,

        /** Kept aside: the block lacks a tile its areas want. */
        STAGED,

        /** Written, but the folder could not be synced: the loose tiles stay as well. */
        UNSYNCED,

        /** What was written did not read back: it is gone again and the loose tiles are as they were. */
        BAD,

        /** The areas changed, or a download began: as it was, to be looked at again. */
        AGAIN,

        /** Nobody can say what the areas want or whose the tiles are. */
        UNSURE,

        /** Too little room, or the disk refused the write. */
        FULL,
    }

    /** Why a tile stays loose. */
    enum class Left { UNREADABLE, DAMAGED, COARSE, DIFFERS, UNSYNCED }

    /** What became of one copy's loose tiles in a block: how many went, and how many stay for which reason. */
    class End(val copy: String, val state: State, val moved: Int = 0, val left: Map<Left, Int> = emptyMap(), val held: BlockStore.Held? = null, val why: String? = null)

    /** Moves what [areas] have loose in [key]: an end for each copy that had anything; none when there is nothing to do. */
    fun move(key: BlockKey, areas: List<MovingArea>): List<End> {
        val now = wanted()
        val most = now.most
        if (!sure() || most == null) return listOf(End("", State.UNSURE))
        val depth = most.depth(key) ?: return emptyList() // nobody wants it: a removal deletes what is loose
        val route = key.layer.route
        val names = (areas.flatMap { it.reads[route].orEmpty() } + looseCopies().filter { routeOf(it) == route }).distinct()
        val ends = ArrayList<End>()
        for (copy in names) {
            val one = One(key, copy, areas, names, now, depth)
            val end = one.move()
            if (end.state != State.NOTHING || end.moved > 0 || end.left.isNotEmpty()) ends += end
            if (end.state == State.FULL || end.state == State.AGAIN || end.state == State.UNSURE) break
        }
        return ends
    }

    private fun routeOf(copy: String) = copy.substringAfter('/').substringBefore('@')

    /** One copy in one block. */
    private inner class One(val key: BlockKey, val copy: String, val areas: List<MovingArea>, val names: List<String>, val now: WantedBlocks.Now, val most: Int) {
        val layer = key.layer
        val meta = BlockGather.metaOf(copy)
        val left = EnumMap<Left, Int>(Left::class.java)
        var moved = 0

        fun end(state: State, held: BlockStore.Held? = null, why: String? = null) = End(copy, state, moved, left.toMap(), held, why)
        fun stays(why: Left) { left.merge(why, 1, Int::plus) }

        fun move(): End {
            val take = HashMap(twins())
            val own = areas.fold(BlockTiles()) { t, a -> t + a.own(copy, key, names) }
            forEach(own) { z, x, y, i -> if (i !in take) loose(z, x, y)?.let { take[i] = it } }
            if (take.isEmpty()) return end(State.NOTHING)
            if (room() < BlockGather.MIN_ROOM) return end(State.FULL, why = "too little room")

            // As the areas read it now, so that no pick changes: without a version the oldest date names the block (`HeldBlock.of`).
            val parts = areas.mapNotNull { it.part(copy, key, names) }
            // T583b: whatever else its record says of where the tiles come from.
            val mine = held.files(copy, key).filter { it.meta.origin == meta.origin && it.meta.owner == null && it.meta.version == meta.version }
            val dates = parts.map { it.copy.fetchedAtMs }.ifEmpty { mine.map { it.fetchedAtMs } }
            val at = (if (meta.version.name == null) dates.minOrNull() else dates.maxOrNull()) ?: 0
            // A trunk tile cannot tell how good its source is: the deepest any of its areas asked, as they are read together.
            val trunk = (parts.map { it.copy.rank } + mine.map { it.copy.rank }).maxOrNull() ?: 0

            val all = HashMap(take)
            for (h in mine) forEach(store.tilesOf(h)) { z, x, y, i -> if (all[i]?.bytes == null) (store.tile(h, z, x, y) as? TileAnswer.Here)?.let { all[i] = it.tile } }
            val whole = tilesOf(all.keys).depth(key)
            val enough = now.commits?.depth(key)
            fun content(tiles: Map<Int, BlockTile>): BlockContent {
                if (layer == BlockLayer.MAP) return BlockContent(key, meta, at, tiles)
                return BlockContent(key, meta, at, tiles, if (key.isTrunk) trunk else CellBlocks.elevationRank(key, tilesOf(tiles.keys).depth(key), trunk))
            }
            if (whole == null || enough == null || whole < enough) return write(content(take), take.keys) { c, safe -> store.stage(c, safe) }

            // A file is read to the depth its name says: what lies deeper is kept aside, first.
            val levels = BlockTiles.whole(key, whole)
            val (main, deeper) = take.entries.partition { levels.has(it.key) }.let { (a, b) -> a.associate { it.toPair() } to b.associate { it.toPair() } }
            if (deeper.isNotEmpty()) write(content(deeper), deeper.keys) { c, safe -> store.stage(c, safe) }.let { if (it.state != State.STAGED || main.isEmpty()) return it }
            val saved = all.filterKeys { levels.has(it) }
            val done = tilesOf(saved.keys)
            val older = mine.filter { (store.tilesOf(it) - done).count == 0 }.map { it.id }
            return write(content(saved), main.keys) { c, safe -> store.commit(c, older, safe) }
        }

        /**
         * The loose tiles that a file of this copy has already: a kill came before they went, or an older app fetched them again. One goes
         * when its bytes are the file's and the file's name is known to be on the disk; one that differs stays, as no date says which is
         * right. One the file has as "the source has none" is given back, to be written into it.
         */
        private fun twins(): Map<Int, BlockTile> {
            val files = held.files(copy, key)
            if (files.isEmpty()) return emptyMap()
            val secured = HashMap<String, Boolean>()
            val over = HashMap<Int, BlockTile>()
            forEach(looseOf(files.fold(BlockTiles()) { a, h -> a + store.tilesOf(h) })) { z, x, y, i ->
                val there = files.filter { store.tilesOf(it).has(i) }.mapNotNull { h -> (store.tile(h, z, x, y) as? TileAnswer.Here)?.let { h to it.tile } }
                val (h, tile) = there.firstOrNull { it.second.bytes != null } ?: there.firstOrNull() ?: return@forEach // no file can read it: found damaged, it is the area's own again
                val mine = read(z, x, y)
                if (tile.bytes == null || mine == null) loose(z, x, y)?.let { over[i] = it }
                else if (!same(tile.bytes, mine)) stays(Left.DIFFERS)
                else if (!secured.getOrPut(h.id) { store.secured(h) }) stays(Left.UNSYNCED)
                else drop(z, x, y)
            }
            return over
        }

        private fun looseOf(tiles: BlockTiles): BlockTiles {
            val ask = ArrayList<Triple<Int, Int, Int>>()
            forEach(tiles) { z, x, y, _ -> ask += Triple(z, x, y) }
            val has = if (ask.isEmpty()) return BlockTiles() else held.loose.hasEach(copy, ask, layer.ext)
            return ask.foldIndexed(BlockTiles()) { n, t, (z, x, y) -> if (has[n]) t.plus(BlockTiles.index(key, z, x, y)) else t }
        }

        private fun read(z: Int, x: Int, y: Int): ByteArray? = held.loose.read(copy, z, x, y, layer.ext)

        private fun drop(z: Int, x: Int, y: Int) {
            remove("$copy/$z/$x/$y.${layer.ext}")
            moved++
        }

        /** The loose tile as a block holds it; null, and counted, when it is not to be moved. One whose file is gone is only not there. */
        private fun loose(z: Int, x: Int, y: Int): BlockTile? {
            val b = read(z, x, y)
            val why = when {
                b == null -> if (held.loose.onDisk(copy, z, x, y, layer.ext)) Left.UNREADABLE else return null
                !sound(layer, b) -> Left.DAMAGED
                layer == BlockLayer.ELEVATION && coarse(copy, z, b) -> Left.COARSE
                else -> return sourceTile(layer, b, held.loose.schema(copy, z, x, y, layer.ext) ?: MapSchema.UNKNOWN)
            }
            stays(why)
            return null
        }

        /** Writes [c] with [put]; the loose tiles [from] go once it is on the disk, read back and still wanted. */
        private fun write(c: BlockContent, from: Set<Int>, put: (BlockContent, (BlockStore.Held) -> Boolean) -> BlockStore.Held): End {
            var asked = false
            var no: State? = null
            val new = try {
                put(c) { h ->
                    asked = true
                    no = refusal(h, c)
                    if (no == null) forEach(tilesOf(from)) { z, x, y, i -> read(z, x, y)?.let { if (same(it, c.tiles.getValue(i).bytes)) drop(z, x, y) else stays(Left.DIFFERS) } }
                    no == null
                }
            } catch (e: IOException) {
                return end(State.FULL, why = e.message)
            }
            no?.let { why ->
                store.delete(new.id)
                return end(why, why = if (why == State.BAD) "a saved file could not be read back" else null)
            }
            if (asked) return end(if (new.staged) State.STAGED else State.COMMITTED, new)
            repeat(from.size) { stays(Left.UNSYNCED) } // a power cut may take the file back: nothing went
            return end(State.UNSYNCED, new)
        }

        /** Why nothing may go for the new file [h]; null when it may. */
        private fun refusal(h: BlockStore.Held, c: BlockContent): State? {
            val back = store.content(h)?.tiles ?: return State.BAD
            if (c.tiles.any { (i, t) -> back[i].let { it == null || !same(it.bytes, t.bytes) } }) return State.BAD
            val again = wanted()
            val as0 = again.most?.depth(key) == most && again.commits?.depth(key) == now.commits?.depth(key)
            return if (as0 && !giveWay()) null else State.AGAIN
        }

        private fun forEach(tiles: BlockTiles, f: (z: Int, x: Int, y: Int, index: Int) -> Unit) {
            if (tiles.count > 0) BlockTiles.forEach(key, key.holds) { z, x, y -> BlockTiles.index(key, z, x, y).let { if (tiles.has(it)) f(z, x, y, it) } }
        }
    }

    private fun tilesOf(indexes: Collection<Int>) = indexes.fold(BlockTiles()) { t, i -> t.plus(i) }

    private fun same(a: ByteArray?, b: ByteArray?) = if (a == null || b == null) a == null && b == null else a.contentEquals(b)

    companion object {
        private const val IEND = 0x49454e44

        /**
         * Whether [bytes] are a tile of [layer], whole: [isTile], and what the format says of its own bytes. A stop of an older app, or
         * a power cut, may have left a file cut short or ended in zeros: in a block's file it would get a checksum that calls it good.
         */
        fun sound(layer: BlockLayer, bytes: ByteArray): Boolean = isTile(layer, bytes) && when {
            layer == BlockLayer.ELEVATION -> chunksAreWhole(bytes)
            bytes.size > 1 && bytes[0] == 0x1f.toByte() && bytes[1] == 0x8b.toByte() ->
                try {
                    isTile(layer, GZIPInputStream(ByteArrayInputStream(bytes)).use { it.readBytes() }) // to its trailer: a checksum and the length
                } catch (e: IOException) {
                    false
                }
            else -> true
        }

        /** Whether a PNG's chunks follow one another to the closing one, each with the checksum it was written with; what lies behind that is no part of it. */
        private fun chunksAreWhole(png: ByteArray): Boolean {
            val b = ByteBuffer.wrap(png)
            var at = 8
            while (at + 12 <= png.size) {
                val n = b.getInt(at)
                if (n < 0 || n > png.size - at - 12) return false
                val crc = CRC32().apply { update(png, at + 4, n + 4) }
                if (crc.value.toInt() != b.getInt(at + 8 + n)) return false
                if (b.getInt(at + 4) == IEND) return true
                at += 12 + n
            }
            return false
        }
    }
}
