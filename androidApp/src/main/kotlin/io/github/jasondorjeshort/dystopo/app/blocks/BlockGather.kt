package io.github.jasondorjeshort.dystopo.app.blocks

import io.github.jasondorjeshort.dystopo.app.areas.blockHash
import io.github.jasondorjeshort.dystopo.app.areas.hashed
import io.github.jasondorjeshort.dystopo.app.online.BothStores
import io.github.jasondorjeshort.dystopo.app.online.Fetch
import io.github.jasondorjeshort.dystopo.app.online.OnlineFetcher
import io.github.jasondorjeshort.dystopo.areas.BlockContent
import io.github.jasondorjeshort.dystopo.areas.BlockCopy
import io.github.jasondorjeshort.dystopo.areas.BlockKey
import io.github.jasondorjeshort.dystopo.areas.BlockLayer
import io.github.jasondorjeshort.dystopo.areas.BlockMeta
import io.github.jasondorjeshort.dystopo.areas.BlockOrigin
import io.github.jasondorjeshort.dystopo.areas.BlockPlan
import io.github.jasondorjeshort.dystopo.areas.BlockSet
import io.github.jasondorjeshort.dystopo.areas.BlockTile
import io.github.jasondorjeshort.dystopo.areas.BlockTiles
import io.github.jasondorjeshort.dystopo.areas.BlockVersion
import io.github.jasondorjeshort.dystopo.areas.BlockWant
import io.github.jasondorjeshort.dystopo.areas.CellBlocks
import io.github.jasondorjeshort.dystopo.areas.CommitAct
import io.github.jasondorjeshort.dystopo.areas.MapSchema
import io.github.jasondorjeshort.dystopo.areas.SourceOffer
import io.github.jasondorjeshort.dystopo.areas.WorseNote
import io.github.jasondorjeshort.dystopo.packs.PackPrecedence
import io.github.jasondorjeshort.dystopo.pmtiles.Compression
import io.github.jasondorjeshort.dystopo.pmtiles.TileType
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Semaphore

/** How the tiles of a layer are named on the phone. */
internal val BlockLayer.ext: String get() = if (this == BlockLayer.MAP) "pbf" else "png"

/** A tile as a source gave it, for a block. */
internal fun sourceTile(layer: BlockLayer, bytes: ByteArray, schema: MapSchema): BlockTile = BlockTile(
    bytes, if (layer == BlockLayer.MAP) schema else MapSchema.UNKNOWN, type = if (layer == BlockLayer.MAP) TileType.MVT else TileType.PNG,
    compression = if (bytes.size > 1 && bytes[0] == 0x1f.toByte() && bytes[1] == 0x8b.toByte()) Compression.GZIP else Compression.NONE,
)

/**
 * T572a: whether [bytes] are a tile of [layer]'s kind from the first byte to the last: a page a proxy answers with is none, nor is a
 * body cut short. Nothing is decoded: an elevation picture is known by its head and its closing chunk, whatever follows that, a map tile by its layers
 * following one another to its end. An empty map tile is one, open sea; one still packed is taken as it is.
 */
internal fun isTile(layer: BlockLayer, bytes: ByteArray): Boolean = when (layer) {
    BlockLayer.ELEVATION -> bytes.size > PNG_HEAD.size + PNG_END.size && PNG_HEAD.indices.all { bytes[it] == PNG_HEAD[it] } &&
        (bytes.size - PNG_END.size downTo PNG_HEAD.size + 1).any { at -> PNG_END.indices.all { bytes[at + it] == PNG_END[it] } } // the last bytes as a rule
    BlockLayer.MAP -> bytes.size > 1 && bytes[0] == 0x1f.toByte() && bytes[1] == 0x8b.toByte() || layersFill(bytes)
}

private fun bytesOf(vararg b: Int) = ByteArray(b.size) { b[it].toByte() }
private val PNG_HEAD = bytesOf(0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a)
private val PNG_END = bytesOf(0, 0, 0, 0, 0x49, 0x45, 0x4e, 0x44, 0xae, 0x42, 0x60, 0x82)

/** Whether [bytes] are a vector tile's fields (its layers are field 3, extensions have 16 and up), the last one ending with them. */
private fun layersFill(bytes: ByteArray): Boolean {
    var at = 0L
    fun number(): Long? {
        var n = 0L
        for (shift in 0..63 step 7) {
            if (at >= bytes.size) return null
            val b = bytes[at.toInt()].toLong()
            at++
            n = n or ((b and 0x7f) shl shift)
            if (b >= 0) return n
        }
        return null
    }
    while (at < bytes.size) {
        val tag = number() ?: return false
        val field = tag ushr 3
        val kind = (tag and 7).toInt()
        if (if (field == 3L) kind != 2 else field < 16) return false
        when (kind) {
            0 -> number() ?: return false
            1 -> at += 8
            2 -> {
                val length = number()?.takeIf { it in 0..bytes.size } ?: return false
                at += length
            }
            5 -> at += 4
            else -> return false
        }
    }
    return at == bytes.size.toLong()
}

/**
 * [f], a source's answer to a download that asked for a tile of [layer], where its bytes are no tile: a failure, so the tile is asked
 * for again, now and in the next runs. That a source has none is only what the source says itself ([Fetch.Missing]).
 */
internal fun asTile(layer: BlockLayer, f: Fetch): Fetch = if (f is Fetch.Hit && !isTile(layer, f.bytes)) Fetch.Unavailable("the answer is no tile") else f

/**
 * T572a (ADR 0089): one block of a download from its first tile to its file. [gather] takes what the phone holds of the block, asks
 * [fetch] for the rest, and saves it whole ([BlockStore.commit]) or, stopped or short of a tile, aside ([BlockStore.stage]).
 *
 * **At every moment each fetched tile is in a store that a restart reads**, but for those of the at most [MAX_OPEN] blocks open in
 * memory. So nothing is deleted before what replaces it is written, its folder is on the disk, and it was read back; and when any
 * of that fails, what was there stays, and what was fetched is staged.
 *
 * A block is of one copy: one source's tiles at one version. Which blocks, which source and when to go on is the caller's; it calls
 * [gather] on as many threads as it likes, one a block. Its [fetch] may answer on any thread, several at once.
 */
internal class BlockGather(
    private val store: BlockStore,
    private val held: BothStores,
    /** What all areas want at this moment. */
    private val wanted: () -> Wanted,
    /** The copy the source gives now of a layer: `<source>/<route>[@<version>]`. */
    private val copyOf: (BlockLayer) -> String,
    /**
     * Asks the source for each tile and gives every answer to the function it is handed, until that says false; then what is under way
     * ends and is given too. Returns when nothing is.
     */
    private val fetch: (List<Tile>, (Tile, Fetch) -> Boolean) -> Unit,
    /** Deletes loose tiles by their keys. */
    private val dropLoose: (List<String>) -> Unit,
    /** The deepest elevation the source has: the rank of its trunk tiles. */
    private val elevationDeepest: () -> Int = { BlockLayer.ELEVATION.deepest },
    /** When a loose tile was fetched; null when nothing says. */
    private val dateOf: (Tile) -> Long? = { null },
    private val room: () -> Long = { store.root.absoluteFile.let { f -> generateSequence(f) { it.parentFile }.first { it.exists() }.usableSpace } },
    private val now: () -> Long = System::currentTimeMillis,
    /** Whether a loose tile of the phone is good enough for a download: one made for a view from a coarser zoom is not. */
    private val takes: (Tile, BlockTile) -> Boolean = { _, _ -> true },
    /** Called before a file with tiles of the block is written: what is made from the ones there now is noted first (T578b). */
    private val before: (BlockKey) -> Unit = {},
    /**
     * T573a: what becomes of a block that is complete, against every copy held of it. Null, for a download that plans by cell: judged by
     * the source's own copies alone, which it replaces whatever they are worth.
     */
    private val judge: ((BlockKey, BlockCopy) -> CommitAct)? = null,
) {
    /** Who the tiles of a block are asked from, when it is not the download's own source ([copyOf], [fetch]). */
    class From(val copyOf: (BlockLayer) -> String, val fetch: (List<Tile>, (Tile, Fetch) -> Boolean) -> Unit)

    private val own = From(copyOf, fetch)

    /**
     * T583b: what the source's listing said of a block before it is gathered: of its copy [copy], under which it is then saved with [record] in its
     * dataset record. [tiles] are those of the block held now that need not be fetched, [atMs] their date; [keeps]: it is the block's, whatever else the
     * phone has of it. [hash] is what the listing gave for all its tiles to [depth], null where it did not; [old] the record of the block held now.
     */
    class Known(
        val copy: String, val record: Map<String, Any?> = emptyMap(), val tiles: Map<Int, BlockTile> = emptyMap(), val atMs: Long = 0L,
        val keeps: Boolean = false, val hash: ByteArray? = null, val depth: Int = 0, val old: Map<String, Any?> = emptyMap(),
    )

    /** The area list as blocks, null when it cannot be read; [generation] is the list's. */
    class Wanted(val blocks: BlockSet?, val generation: Long = 0)

    /** One tile of [copy] in block [key]. [fresh] (T573a): asked of the source although the phone has one of that name. */
    data class Tile(val key: BlockKey, val copy: String, val z: Int, val x: Int, val y: Int, val fresh: Boolean = false) {
        val path: String get() = "$z/$x/$y.${key.layer.ext}"
        val index: Int get() = BlockTiles.index(key, z, x, y)
    }

    enum class State {
        /** Nothing to do: a saved block has it all. */
        HELD,

        /** Saved. */
        COMMITTED,

        /** Kept aside: stopped, a tile failed, a deeper area wants more of it, or the area list cannot be read. */
        STAGED,

        /** No area wants it any more, or (T573a) what is held is better ([End.note]). */
        DROPPED,

        /** Not opened: the download is stopped. */
        STOPPED,

        /** Not opened: the phone is full. */
        FULL,

        /** What was fetched could not be written; the tiles that were on the phone are as they were. */
        FAILED,
    }

    /**
     * What became of a block. [fetched] tiles came over the network and [failed] did not come, [lacks] which; [looseLeft]: loose copies
     * of its tiles are still there, so the area is not in blocks alone. [note]: it came whole and is worse than what is held.
     */
    class End(val state: State, val held: BlockStore.Held? = null, val fetched: Int = 0, val failed: Int = 0, val looseLeft: Boolean = false, val why: String? = null, val lacks: BlockTiles = BlockTiles(), val note: WorseNote? = null)

    /** A block in memory. */
    private class Open(val key: BlockKey, val copy: String, val since: Long = 0L) {
        val tiles: MutableMap<Int, BlockTile> = ConcurrentHashMap()

        /** When each part of it was fetched. */
        val dates = ArrayList<Long>()

        /** T583b: what was known of it before, and whether a tile lay on the phone: nothing says then that the listing was made of that one. */
        var known: Known? = null
        var phone = false

        /**
         * For [BlockMeta.record], saved with [tiles]: a tile the source gave since, or none at all from elsewhere, shows that the listing was of this
         * copy, and so does its hash. Else it keeps what the block before it had, whose date is no later than what this one holds.
         */
        fun record(tiles: Map<Int, BlockTile>): Map<String, Any?> {
            val k = known ?: return emptyMap()
            if (fetched > 0) return k.record
            val listed = !phone || k.hash != null && BlockContent(key, metaOf(copy), 0L, tiles).hashed(k.depth)?.let(::blockHash).contentEquals(k.hash)
            return if (listed && k.record.isNotEmpty()) k.record else k.old
        }
        var fetched = 0
        var failed = 0
        var lacks = BlockTiles()
        var why: String? = null

        fun failed(index: Int, why: String) {
            failed++
            lacks = lacks.plus(index)
            this.why = why
        }
    }

    private val slots = Semaphore(MAX_OPEN)
    private val opens = ConcurrentHashMap<Pair<String, BlockKey>, Open>()

    /** The bytes of the largest block written, for [need]. */
    @Volatile private var largest = 0L

    @Volatile var stopped = false
        private set

    /** Stopped because the phone is full. */
    @Volatile var full = false
        private set

    /** The blocks in memory now. */
    val open: Int get() = opens.size

    init {
        held.open = { copy, key, i -> opens[copy to key]?.tiles?.get(i) }
    }

    /** Opens no more blocks; the open ones are staged by their [gather]s when the tiles under way have come. */
    fun stop() {
        stopped = true
    }

    /** Waits until no block is open: after [stop], everything fetched is in a store. */
    fun awaitClosed() {
        slots.acquireUninterruptibly(MAX_OPEN)
        slots.release(MAX_OPEN)
    }

    /** Room for every open block and one more. */
    private fun need(): Long = maxOf(MIN_ROOM, (opens.size + 2) * maxOf(MIN_ROOM / (MAX_OPEN + 1), 2 * largest))

    /**
     * Gathers one block [from] whom it is asked; waits while [MAX_OPEN] are open. Two calls at once must not be of one block.
     *
     * T573a: [since] is for the refresh of a block from a source that names no version, where the new copy has the old one's name: only
     * what a stop kept aside since then is taken from the phone, and all else is asked of the source. 0: whatever the phone has.
     *
     * T583b: [known] counts only while the source still gives the copy it speaks of; else the block is fetched whole.
     */
    fun gather(want: BlockWant, from: From = own, since: Long = 0L, known: Known? = null): End {
        slots.acquireUninterruptibly()
        try {
            return gathered(want, from, since, known)
        } finally {
            slots.release()
        }
    }

    private fun gathered(want: BlockWant, from: From, since: Long, known: Known?): End {
        val key = want.key
        var copy = from.copyOf(key.layer)
        var carried: Open? = null // what came of the next version already
        var fetched = 0
        var round = 0
        while (true) {
            val anew = since > 0L && '@' !in copy
            val block = carried ?: Open(key, copy, if (anew) since else 0L)
            val deep = wanted().blocks?.depth(key)
            val ask = want.tiles + (deep?.let { BlockTiles.whole(key, it) } ?: BlockTiles())
            if (carried == null) {
                if (!anew && inOne(key, copy, ask)) return End(State.HELD, fetched = fetched, looseLeft = doubled(key, copy))
                if (stopped) return End(if (full) State.FULL else State.STOPPED, fetched = fetched)
                if (room() < need()) {
                    full = true
                    stop()
                    return End(State.FULL, fetched = fetched)
                }
            }
            var next: Open? = null
            check(opens.putIfAbsent(copy to key, block) == null) { "$key is open already" }
            try {
                fromPhone(block, ask)
                if (carried == null && !anew && known?.copy == copy) take(block, known, ask)
                val missing = ArrayList<Tile>()
                BlockTiles.forEach(key, key.holds) { z, x, y -> Tile(key, copy, z, x, y, fresh = anew).let { if (want.tiles.has(it.index) && it.index !in block.tiles) missing += it } }
                val asked = HashSet<Int>()
                if (missing.isNotEmpty() && !stopped) try {
                    from.fetch(missing) { t, f ->
                        synchronized(block) {
                            asked += t.index
                            when (f) {
                                is Fetch.Hit -> {
                                    val tile = sourceTile(key.layer, f.bytes, f.schema ?: MapSchema.UNKNOWN)
                                    val of = if (f.copy == null || f.copy == copy) block else next ?: Open(key, f.copy).also { next = it }
                                    // A third version within one block: that tile is of neither, and is asked again.
                                    if (f.copy != null && f.copy != of.copy) block.failed(t.index, "the source changed") else {
                                        of.tiles[t.index] = tile
                                        of.dates += now()
                                        if (!f.cached) { of.fetched++; fetched++ } else of.phone = true
                                    }
                                }
                                // Said of the version the source has now.
                                Fetch.Missing -> {
                                    val c = from.copyOf(key.layer)
                                    if (c != copy) next = next ?: Open(key, c) else {
                                        block.tiles[t.index] = BlockTile.NONE
                                        block.dates += now()
                                    }
                                }
                                is Fetch.Unavailable -> block.failed(t.index, f.reason)
                            }
                            !stopped && next == null
                        }
                    }
                } catch (e: Throwable) {
                    stage(block)
                    next?.let { stage(it) }
                    throw e
                }
                val moved = next
                if (moved == null) {
                    val end = if (block.failed == 0 && missing.all { it.index in asked }) close(block) else stage(block)
                    return End(end.state, end.held, fetched, block.failed, end.looseLeft, end.why ?: block.why, block.lacks, end.note)
                }
                // The source moved on: this is kept as it is under the old version, and the block starts again under the new one.
                val old = stage(block)
                if (round == RESTARTS || stopped) {
                    val end = if (moved.tiles.isEmpty()) old else stage(moved)
                    return End(end.state, end.held, fetched, block.failed, old.looseLeft || end.looseLeft, end.why ?: "the source changed", if (stopped) block.lacks else want.tiles - moved.tiles.keys.fold(BlockTiles()) { a, i -> a.plus(i) })
                }
                carried = moved
                copy = moved.copy
                round++
            } finally {
                opens.remove(copy to key, block)
                opens.remove(block.copy to key, block)
            }
        }
    }

    /** Whether one saved file of [copy] has all of [tiles]: the plan looks at each file for itself (T573a), so two that have them are made one. */
    private fun inOne(key: BlockKey, copy: String, tiles: BlockTiles): Boolean = held.files(copy, key).any { !it.staged && (tiles - store.tilesOf(it)).count == 0 }

    /** What the saved blocks have of [copy]. */
    private fun saved(key: BlockKey, copy: String): BlockTiles = held.files(copy, key).filter { !it.staged }.fold(BlockTiles()) { a, h -> a + store.tilesOf(h) }

    /** Every tile of [ask] the phone has, read. */
    private fun fromPhone(block: Open, ask: BlockTiles) {
        if (block.since > 0L) return keptSince(block, ask)
        val files = held.files(block.copy, block.key)
        val inFiles = held.inBlocks(block.copy, block.key)
        BlockTiles.forEach(block.key, block.key.holds) { z, x, y ->
            val t = Tile(block.key, block.copy, z, x, y)
            if (!ask.has(t.index) || t.index in block.tiles) return@forEach
            val tile = held.tile(block.copy, z, x, y, block.key.layer.ext) ?: return@forEach
            if (!inFiles.has(t.index) && !takes(t, tile)) return@forEach
            block.tiles[t.index] = tile
            block.phone = true
            val at = if (inFiles.has(t.index)) files.firstOrNull { store.tilesOf(it).has(t.index) }?.fetchedAtMs else dateOf(t)
            if (at != null) synchronized(block) { block.dates += at }
        }
    }

    /** T583b: the tiles of [known] that nothing newer of the copy is there for. */
    private fun take(block: Open, known: Known, ask: BlockTiles) {
        block.known = known
        val tiles = known.tiles.filterKeys { ask.has(it) && it !in block.tiles }
        block.tiles += tiles
        if (known.keeps) block.dates.clear()
        if (known.keeps || tiles.isNotEmpty()) block.dates += known.atMs
    }

    /** What of [ask] a stop kept aside of this refresh ([gather]): fetched at [Open.since] or later. */
    private fun keptSince(block: Open, ask: BlockTiles) {
        for (h in store.staged(block.key)) if (h.copyName == block.copy && h.fetchedAtMs >= block.since) {
            val tiles = store.content(h)?.tiles.orEmpty().filterKeys { ask.has(it) && it !in block.tiles }
            block.tiles += tiles
            if (tiles.isNotEmpty()) block.dates += h.fetchedAtMs
        }
    }

    /** [saved]: for its own file, with what the listing said; what is kept aside goes by its copy alone. */
    private fun content(block: Open, tiles: Map<Int, BlockTile>, saved: Boolean = false): BlockContent {
        val key = block.key
        val meta = metaOf(block.copy).let { m -> (if (saved) block.record(tiles) else emptyMap()).takeIf { it.isNotEmpty() }?.let { BlockMeta.of(m.dataset, m.version, record = it) } ?: m }
        // Tiles moved from one store to another are no newer for it; without a version the oldest names the block (`HeldBlock.of`).
        val at = (if (meta.version.name == null) block.dates.minOrNull() else block.dates.maxOrNull()) ?: now()
        val c = BlockContent(key, meta, at, tiles)
        return if (key.layer == BlockLayer.MAP) c else BlockContent(key, meta, at, tiles, CellBlocks.elevationRank(key, c.depth, elevationDeepest()))
    }

    /** A block with every tile its area wants: saved, or what the plan says. */
    private fun close(block: Open): End {
        val key = block.key
        val meta = metaOf(block.copy)
        judge?.let { return judged(block, it) }
        val list = wanted()
        // Only the source's own: another source's or a file's copy of the block is not judged here (T573a).
        val older = store.files(key).filter { !it.staged && it.meta.origin == BlockOrigin.SOURCE && it.meta.dataset == meta.dataset }.map { it.copy }
        val plan = BlockPlan(list.blocks, list.generation, now(), copies = { older }, offer = { SourceOffer(meta.dataset, meta.version) })
        val whole = content(block, block.tiles)
        val arrived = BlockCopy("arrived", meta.dataset, whole.depth, whole.rank, meta.version, whole.fetchedAtMs)
        return when (val act = plan.commit(key, arrived, older.map { it.id }.toSet())) {
            is CommitAct.Commit -> commit(block, act.depth ?: key.holds, act.frees.map { it.id })
            CommitAct.Wait, CommitAct.Incomplete -> stage(block)
            CommitAct.Unwanted, is CommitAct.Worse -> End(State.DROPPED)
        }
    }

    /** T573a: [close] by what [judge] says. */
    private fun judged(block: Open, judge: (BlockKey, BlockCopy) -> CommitAct): End {
        val key = block.key
        val meta = metaOf(block.copy)
        val whole = content(block, block.tiles)
        return when (val act = judge(key, BlockCopy("arrived", meta.dataset, whole.depth, whole.rank, meta.version, whole.fetchedAtMs))) {
            is CommitAct.Commit -> commit(block, act.depth ?: key.holds, act.frees.map { it.id })
            CommitAct.Wait, CommitAct.Incomplete -> stage(block)
            CommitAct.Unwanted -> End(State.DROPPED)
            is CommitAct.Worse -> {
                // What a stop had kept aside of it is not wanted either.
                store.delete(store.staged(key).filter { h -> h.copyName == block.copy && (store.tilesOf(h) - whole.held).count == 0 }.map { it.id })
                End(State.DROPPED, why = "what is held is better", note = act.note)
            }
        }
    }

    private fun commit(block: Open, depth: Int, older: List<String>): End {
        val key = block.key
        val levels = BlockTiles.whole(key, depth)
        val (main, rest) = block.tiles.entries.partition { levels.has(it.key) }.let { (a, b) -> a.associate { it.toPair() } to b.associate { it.toPair() } }
        // A file is read to the depth its name says: what lies deeper is kept aside, before the staged file it may come from goes.
        val aside = if (rest.isEmpty()) null else stage(block, rest)
        if (aside?.state == State.FAILED) return stage(block)
        val meta = metaOf(block.copy)
        val done = main.keys.fold(BlockTiles()) { a, i -> a.plus(i) }
        // Only the tiles kept aside are more than what is saved: it is not written again for them.
        if (block.since == 0L && inOne(key, block.copy, done)) return End(State.HELD, looseLeft = doubled(key, block.copy))
        // A staged file goes when every tile of it is in the new block, whatever its version: an area cut inside this block has its
        // deeper tiles nowhere else. An older version's goes too where the rest is in what was just kept aside.
        val apart = if (aside?.held?.let(store::secured) == true) rest.keys.fold(BlockTiles()) { a, i -> a.plus(i) } else BlockTiles()
        val staged = store.staged(key).filter {
            it.meta.dataset == meta.dataset && it.meta.origin == BlockOrigin.SOURCE && (store.tilesOf(it) - done).let { left -> if (it.meta.version == meta.version) left else left - apart }.count == 0
        }
        var after = After.NOT_ASKED
        // T583b: a block that was compared keeps the hashes made for that, and those of what came, for the next time.
        val whole = if (main.values.none { it.hash != null }) main else try { main.mapValues { (_, t) -> t.hashed(key.layer) } } catch (_: RuntimeException) { main }
        before(key)
        val new = try {
            store.commit(content(block, whole, saved = true), older + staged.map { it.id }) { h -> checked(h, main).also { after = it } == After.GOOD }
        } catch (e: IOException) {
            return stage(block, why = e.message)
        }
        largest = maxOf(largest, new.bytes)
        return when (after) {
            After.UNREADABLE -> {
                store.delete(new.id)
                stage(block, why = "a saved file could not be read back")
            }
            After.UNWANTED -> End(State.DROPPED).also { store.delete(new.id) }
            // Without the folder's sync a power cut may take the file back: nothing went.
            After.NOT_ASKED, After.GOOD -> End(State.COMMITTED, new, looseLeft = aside?.looseLeft == true || anyLoose(block, main.keys))
        }
    }

    private enum class After { NOT_ASKED, UNREADABLE, UNWANTED, GOOD }

    /** The file [h] is on the disk: read back, still wanted, then the loose copies of its tiles go. */
    private fun checked(h: BlockStore.Held, tiles: Map<Int, BlockTile>): After {
        val back = store.content(h)?.tiles ?: return After.UNREADABLE
        if (tiles.any { (i, t) -> back[i].let { it == null || !same(it.bytes, t.bytes) } }) return After.UNREADABLE
        // A Remove may have passed since the plan was asked. A list that cannot be read says nothing.
        if (wanted().blocks?.let { it.depth(h.key) == null } == true) return After.UNWANTED
        // Where the source has none, a loose copy a view got is all there is of the tile: it stays, as in [doubled].
        loose(h.key, h.copyName, tiles.filterValues { it.bytes != null }.keys).takeIf { it.isNotEmpty() }?.let { l -> runCatching { dropLoose(l) } }
        return After.GOOD
    }

    /**
     * The loose copies of tiles a saved block of [copy] has go, once its name is on the disk: a kill came between the two, or the
     * folder could not be synced then. Only the same bytes go: one that differs stays loose, and so does one of a tile the block says
     * the source has not (T572b has the same rule). Whether any is left.
     */
    private fun doubled(key: BlockKey, copy: String): Boolean {
        val files = held.files(copy, key).filter { !it.staged }
        val double = loose(key, copy, (0 until BlockTiles.whole(key, key.holds).count).toSet())
        if (double.isEmpty()) return false
        val secured = HashMap<String, Boolean>()
        val go = double.filter { k ->
            val (z, x, y) = OnlineFetcher.tileOfPath(k.substring(copy.length + 1)) ?: return@filter false
            val h = files.firstOrNull { store.tilesOf(it).has(BlockTiles.index(key, z, x, y)) } ?: return@filter false
            val b = (store.tile(h, z, x, y) as? TileAnswer.Here)?.tile?.bytes ?: return@filter false
            same(b, held.loose.read(copy, z, x, y, key.layer.ext)) && secured.getOrPut(h.id) { store.secured(h) }
        }
        if (go.isNotEmpty()) runCatching { dropLoose(go) }
        return loose(key, copy, (0 until BlockTiles.whole(key, key.holds).count).toSet()).isNotEmpty()
    }

    private fun same(a: ByteArray?, b: ByteArray?) = if (a == null || b == null) a == null && b == null else a.contentEquals(b)

    /** Keeps [tiles] of an unfinished block aside, those a saved block has left out. */
    private fun stage(block: Open, tiles: Map<Int, BlockTile> = block.tiles, why: String? = null): End {
        val key = block.key
        if (wanted().blocks?.let { it.depth(key) == null } == true) return End(State.DROPPED, why = why)
        val saved = if (block.since > 0L) BlockTiles() else saved(key, block.copy)
        val keep = tiles.filterKeys { !saved.has(it) }
        val left = { anyLoose(block, tiles.keys) }
        val there = store.staged(key).filter { it.copyName == block.copy && (block.since == 0L || it.fetchedAtMs >= block.since) }
        val missing = keep.keys.fold(BlockTiles()) { a, i -> a.plus(i) } - there.fold(BlockTiles()) { a, h -> a + store.tilesOf(h) }
        if (missing.count == 0) return End(State.STAGED, there.firstOrNull(), looseLeft = left(), why = why)
        var failed = why
        before(key)
        repeat(2) {
            var after = After.NOT_ASKED
            val new = try {
                store.stage(content(block, keep), { h -> checked(h, keep).also { after = it } == After.GOOD }, block.since)
            } catch (e: IOException) {
                failed = e.message
                return@repeat
            }
            when (after) {
                After.UNREADABLE -> {
                    store.delete(new.id)
                    failed = "a saved file could not be read back"
                }
                After.UNWANTED -> return End(State.DROPPED, why = why).also { store.delete(new.id) }
                After.NOT_ASKED, After.GOOD -> return End(State.STAGED, new, looseLeft = left(), why = why)
            }
        }
        return End(State.FAILED, looseLeft = left(), why = failed)
    }

    /** The keys of the loose copies there are of [tiles]. */
    private fun loose(key: BlockKey, copy: String, tiles: Set<Int>): List<String> {
        val all = ArrayList<Triple<Int, Int, Int>>()
        BlockTiles.forEach(key, key.holds) { z, x, y -> if (BlockTiles.index(key, z, x, y) in tiles) all += Triple(z, x, y) }
        val has = held.loose.hasEach(copy, all, key.layer.ext)
        return all.filterIndexed { i, _ -> has[i] }.map { (z, x, y) -> "$copy/$z/$x/$y.${key.layer.ext}" }
    }

    private fun anyLoose(block: Open, tiles: Set<Int>) = loose(block.key, block.copy, tiles).isNotEmpty()

    companion object {
        /** Blocks in memory at once. */
        const val MAX_OPEN = 3

        /** How often a block starts again because the source moved on. */
        const val RESTARTS = 2

        /** The least room asked before a block opens. */
        const val MIN_ROOM = 64L shl 20

        /** The record of the files of [copy], `<source>/<route>[@<version>]`: one delivery, one folder. */
        fun metaOf(copy: String): BlockMeta {
            val version = copy.substringAfter('@', "").ifEmpty { null }
            return BlockMeta.of(copy.substringBefore('@'), if (version == null) BlockVersion() else BlockVersion(version, PackPrecedence.versionMs(version)))
        }
    }
}
