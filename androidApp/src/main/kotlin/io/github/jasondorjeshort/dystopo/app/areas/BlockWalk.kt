package io.github.jasondorjeshort.dystopo.app.areas

import io.github.jasondorjeshort.dystopo.app.blocks.BlockGather
import io.github.jasondorjeshort.dystopo.app.blocks.BlockGather.State
import io.github.jasondorjeshort.dystopo.app.blocks.BlockStore
import io.github.jasondorjeshort.dystopo.app.blocks.ext
import io.github.jasondorjeshort.dystopo.app.online.BothStores
import io.github.jasondorjeshort.dystopo.app.online.steady
import io.github.jasondorjeshort.dystopo.areas.BlockKey
import io.github.jasondorjeshort.dystopo.areas.BlockTiles
import io.github.jasondorjeshort.dystopo.areas.BlockWant
import io.github.jasondorjeshort.dystopo.areas.CellBlocks
import io.github.jasondorjeshort.dystopo.areas.CellKey
import io.github.jasondorjeshort.dystopo.areas.CellProgress
import io.github.jasondorjeshort.dystopo.areas.CellRecord
import io.github.jasondorjeshort.dystopo.areas.CellSet
import io.github.jasondorjeshort.dystopo.areas.CellState
import io.github.jasondorjeshort.dystopo.areas.CellStatus
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread

/**
 * T572a (ADR 0089): a download's walk over the blocks its cells lie in, [BlockGather.MAX_OPEN] at once. The plan and the memory of
 * what is whole stay by cell ([CellStatus], the ledger); what is fetched is written by block.
 *
 * - A block with a wanted tile not on the phone is gathered whole, what a map answers of it too (ADR 0089).
 * - One whose tiles are all there and lie loose is gathered as well, without a request, so a finished area is in blocks alone. Where
 *   a map or another copy answers it, it is left as it is.
 * - A cell is told as whole once every block of it was looked at and [have] has all its wanted tiles: by what the stores hold then,
 *   never by what an answer said.
 */
internal class BlockWalk(
    private val gather: BlockGather,
    private val store: BlockStore,
    private val held: BothStores,
    /** The source of the cells' keys. */
    private val source: String,
    /** The copy the source gives now of a layer ([BlockGather]'s own). */
    private val copyOf: (io.github.jasondorjeshort.dystopo.areas.BlockLayer) -> String,
    /**
     * Phones nearby, asked before the source as they always were. A phone does not say whose tiles it gives, nor of which version, so
     * they never fill up a block of the source's: a block is one phone's where it has every tile of it, else the source's own.
     */
    private val peers: List<BlockGather.From> = emptyList(),
    /** The tiles of a cell nobody need be asked for: on the phone at the source's version, or in a map. */
    private val have: (CellKey) -> Long,
    /** Asked before each block: no further one. */
    private val halted: () -> Boolean,
    /** A cell whose tiles are all there. */
    private val whole: (CellStatus) -> Unit = {}, // told once a walk, however often its blocks are looked at
) {
    /** One block to look at: what is wanted of it, and of that what is not on the phone. */
    class Block(val want: BlockWant, val missing: BlockTiles)

    /** The tiles that did not come, by block; a block looked at again and whole leaves. */
    val lacks: MutableMap<BlockKey, BlockTiles> = ConcurrentHashMap()

    /** Loose copies are left beside a block that holds their tiles, or were not safely replaced. */
    @Volatile var looseLeft = false
        private set

    /** The phone is full: nothing more is fetched, and what the disk refused is not held. */
    @Volatile var full = false
        private set

    private val told: MutableSet<CellKey> = ConcurrentHashMap.newKeySet()

    /** How many blocks ended how. */
    val ends = ConcurrentHashMap<State, AtomicInteger>()

    /** Blocks filled by a phone nearby. */
    val fromPeers = AtomicInteger()

    /** Looks at [blocks] in their order; returns when none is open. What was thrown in one is thrown here, the others staged. */
    fun run(blocks: List<Block>, walked: Collection<CellStatus>) {
        val cells = walked.associateBy { it.key }
        fun of(b: Block) = CellBlocks.cellsOf(b.want.key, source, b.want.tiles).mapNotNull { cells[it.key] }
        val left = HashMap<CellKey, AtomicInteger>()
        for (b in blocks) for (c in of(b)) left.getOrPut(c.key) { AtomicInteger() }.incrementAndGet()
        val next = blocks.iterator()
        val error = AtomicReference<Throwable>()
        fun take(): Block? = synchronized(next) { if (error.get() != null || full || halted() || !next.hasNext()) null else next.next() }
        (1..minOf(BlockGather.MAX_OPEN, blocks.size)).map {
            thread(name = "area-blocks", isDaemon = true) {
                try {
                    while (true) {
                        val b = take() ?: break
                        look(b)
                        for (c in of(b)) if (left.getValue(c.key).decrementAndGet() == 0 && c.wanted and have(c.key).inv() == 0L && told.add(c.key)) whole(c)
                    }
                } catch (e: Throwable) {
                    if (error.compareAndSet(null, e)) gather.stop()
                }
            }
        }.forEach { it.join() }
        error.get()?.let { throw it }
    }

    /** What of [tiles] the phone has of [copy], in either store. */
    private fun there(copy: String, key: BlockKey, tiles: BlockTiles, loose: Boolean): BlockTiles = held.steady { thereNow(copy, key, tiles, loose) }

    private fun thereNow(copy: String, key: BlockKey, tiles: BlockTiles, loose: Boolean): BlockTiles {
        val inBlocks = tiles - (tiles - held.inBlocks(copy, key))
        val rest = tiles - inBlocks
        if (!loose || rest.count == 0) return inBlocks
        val ask = ArrayList<Triple<Int, Int, Int>>()
        BlockTiles.forEach(key, key.holds) { z, x, y -> if (rest.has(BlockTiles.index(key, z, x, y))) ask += Triple(z, x, y) }
        val has = held.loose.hasEach(copy, ask, key.layer.ext)
        return ask.foldIndexed(inBlocks) { i, t, (z, x, y) -> if (has[i]) t.plus(BlockTiles.index(key, z, x, y)) else t }
    }

    private fun look(b: Block) {
        val key = b.want.key
        val tiles = b.want.tiles
        val copy = copyOf(key.layer)
        val mine = there(copy, key, tiles, loose = true)
        if (b.missing.count == 0 && (tiles - mine).count > 0) return // in a map, or under another copy
        val aside = ArrayList<BlockStore.Held>()
        if (b.missing.count > 0 && mine.count == 0) for (p in peers) {
            val e = gather.gather(b.want, p)
            if (ended(e)) return
            if ((tiles - there(p.copyOf(key.layer), key, tiles, loose = false)).count == 0) {
                fromPeers.incrementAndGet()
                lacks.remove(key)
                return
            }
            if (e.fetched > 0 && e.state == State.STAGED) e.held?.let { aside += it }
        }
        val e = gather.gather(b.want)
        if (ended(e)) return
        if (e.lacks.count > 0) lacks[key] = e.lacks else lacks.remove(key)
        // What a phone gave of a block that is the source's now is there twice.
        if (aside.isNotEmpty() && (tiles - there(copyOf(key.layer), key, tiles, loose = false)).count == 0) store.delete(aside.map { it.id })
    }

    /** Counts [e]; true where the run stops with it. */
    private fun ended(e: BlockGather.End): Boolean {
        ends.getOrPut(e.state) { AtomicInteger() }.incrementAndGet()
        if (e.looseLeft) looseLeft = true
        if (e.state == State.FULL || e.state == State.FAILED) {
            full = true
            gather.stop()
        }
        return full || e.state == State.STOPPED
    }

    companion object {
        /**
         * The blocks a run looks at: those a cell of [walked] lies in, each with all that [all] wants of it but the cells held back and
         * not walked, which are asked for no more. The trunk first and then the blocks row by row ([CellBlocks.of]); [byPlan]: in the
         * order [walked] has its deepest cells, an automatic refresh's.
         */
        fun plan(all: List<CellStatus>, walked: List<CellStatus>, byPlan: Boolean): List<Block> {
            if (walked.isEmpty()) return emptyList()
            fun set(cells: Sequence<Pair<CellKey, Long>>) = CellSet.Builder().also { b -> for ((k, m) in cells) if (m != 0L) b.add(k, m) }.build()
            val going = walked.mapTo(HashSet()) { it.key }
            val rank = HashMap<BlockKey, Pair<Int, Int>>() // the deepest zoom of its walked cells, and the first of those
            CellBlocks.of(set(walked.asSequence().map { it.key to it.wanted })).forEach { rank[it.key] = -1 to 0 }
            for ((i, c) in walked.withIndex()) for (k in CellBlocks.blocksOf(c.key)) rank.computeIfPresent(k) { _, r -> if (c.key.z > r.first) c.key.z to i else r }
            val missing = CellBlocks.of(set(walked.asSequence().map { it.key to it.missing })).associate { it.key to it.tiles }
            val near = all.asSequence().filter { it.key in going || it.state != CellState.HELD_BACK && CellBlocks.blocksOf(it.key).any(rank::containsKey) }
            val blocks = CellBlocks.of(set(near.map { it.key to it.wanted })).filter { it.key in rank }.map { Block(it, missing[it.key] ?: BlockTiles()) }
            return if (byPlan) blocks.sortedBy { rank.getValue(it.want.key).second } else blocks
        }
    }
}

/**
 * T572a: the records a run writes in the cell ledger. While that is still being built ([known] false) nothing says how old a tile on
 * the phone is, so only a cell this run fetched for is walked and recorded, once the ledger is [ready]; its build dates the others,
 * and what came meanwhile too when the run ends first.
 */
internal class RunRecords(private val ready: () -> Boolean, private val append: (CellRecord) -> Unit) {
    val known: Boolean = ready()
    private val late = ArrayList<CellRecord>()

    fun walked(cells: List<CellStatus>): List<CellStatus> = if (known) cells else cells.filter { it.missing != 0L }

    /** [c], whose tiles are all there now. */
    fun whole(c: CellStatus, version: String, at: Long) {
        if (known || c.missing != 0L) add(CellProgress.completed(c.key, version, at))
    }

    fun add(r: CellRecord) {
        synchronized(late) { late += r }
        flush()
    }

    fun flush() = synchronized(late) {
        if (ready()) {
            late.forEach(append)
            late.clear()
        }
    }
}
