package io.github.jasondorjeshort.dystopo.app

import io.github.jasondorjeshort.dystopo.areas.AreaPins
import io.github.jasondorjeshort.dystopo.areas.BlockKey
import io.github.jasondorjeshort.dystopo.areas.BlockLayer
import io.github.jasondorjeshort.dystopo.areas.CellKey
import io.github.jasondorjeshort.dystopo.packs.HeldBlock
import io.github.jasondorjeshort.dystopo.packs.Holdings
import java.util.concurrent.atomic.AtomicLong

/**
 * T565b (ADR 0089 item 5): which copy of a map or elevation block the phone uses, kept a block at a time. Every reader asks
 * here ([block], over `OnlineService.get().picks`) and reads the tile from [HeldBlock.holders] in their order: a copy named
 * `map:<name>...` is an offline map's archive, any other a copy of the held reader's (`HeldReader`).
 *
 * A pick is worked out on the first ask (at most 85 lookups a copy: an archive's directory, the tile cache's index; no tile is
 * read) and kept until a tile of the block comes or goes ([indexChanged]) or the maps or areas themselves change. Nothing is
 * worked out where a tile lands, so a running download costs the map only the blocks it draws.
 *
 * [generation] grows with every change of what an area or a map holds; [generationOf] is the value at which one block's answer
 * last changed, the key for whatever is made from that block: a download elsewhere does not turn it over. [HeldBlock.id] is
 * the same as a name that holds over a restart.
 */
class HeldPicks(
    private val areas: () -> List<Holdings.Holding>,
    /** Whether the tile cache's entry belongs to a downloaded area (a browsed tile changes no pick). */
    private val counts: (String) -> Boolean,
) {
    /** The open maps ([PackSet.holdings]), set by each tile service as it opens. */
    @Volatile var maps: List<Holdings.Holding> = emptyList()

    private class Now(val maps: List<Holdings.Holding>, val areas: List<Holdings.Holding>, val all: List<Holdings.Holding>)

    @Volatile private var now = Now(emptyList(), emptyList(), emptyList())

    /** [touched] counts what may have changed the block; [seen] is the count [block] was worked out at, from [of]. */
    private class Entry {
        val touched = AtomicLong()
        @Volatile var kept: Kept? = null
    }

    private class Kept(val seen: Long, val of: Now, val block: HeldBlock, val generation: Long)

    private val entries = object : LinkedHashMap<BlockKey, Entry>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<BlockKey, Entry>?) = size > KEEP
    }

    private val changes = AtomicLong()
    val generation: Long get() = changes.get()

    /** Picks worked out and picks answered from what was kept, and the time the first took (`GET /holdings` `picks`). */
    val made = Timing(keepRecent = 12)
    val reused = AtomicLong()

    private fun now(): Now {
        val m = maps
        val a = areas()
        now.let { if (it.maps === m && it.areas === a) return it }
        return synchronized(this) {
            now.takeIf { it.maps === m && it.areas === a } ?: Now(m, a, m + a).also { changes.incrementAndGet(); now = it }
        }
    }

    /** The maps and areas whose copies are picked from. */
    val holdings: List<Holdings.Holding> get() = now().all

    private fun kept(key: BlockKey): Kept {
        val n = now()
        val e = synchronized(entries) { entries.getOrPut(key) { Entry() } }
        fun good(): Kept? = e.kept?.takeIf { it.seen == e.touched.get() && it.of === n }
        good()?.let { reused.incrementAndGet(); return it }
        return synchronized(e) {
            good() ?: run {
                val seen = e.touched.get() // before the tiles are read: a change meanwhile makes the next ask work it out again
                val at = generation
                val started = System.nanoTime()
                val b = Holdings.block(key, n.all)
                made.add((System.nanoTime() - started) / 1e6, mapOf("block" to key.toString()))
                val old = e.kept
                Kept(seen, n, b, if (old != null && old.block.id == b.id) old.generation else at).also { e.kept = it }
            }
        }
    }

    /** What the phone holds of [key], the pick first. Any thread but the UI's. */
    fun block(key: BlockKey): HeldBlock = kept(key).block

    /** [generation] when the answer for [key] last changed (or, for one not asked for in a while, now). */
    fun generationOf(key: BlockKey): Long = kept(key).generation

    /** The tile cache's hook (`TileCache.onIndex`): under its lock, so nothing is worked out here. */
    fun indexChanged(key: String, @Suppress("UNUSED_PARAMETER") present: Boolean) {
        val layer = when (key.substringAfter('/').substringBefore('/').substringBefore('@')) {
            BlockLayer.MAP.route -> BlockLayer.MAP
            BlockLayer.ELEVATION.route -> BlockLayer.ELEVATION
            else -> return
        }
        val (z, x, y) = AreaPins.tileOf(key) ?: return
        val b = BlockKey.of(layer, z, x, y) ?: return
        if (counts(key)) changes.incrementAndGet()
        synchronized(entries) { entries[b] }?.touched?.incrementAndGet()
    }

    /**
     * The cell records' hook (`CellLedger.onRecord`, under its lock): a tile's schema and a cell's fetch date come a moment after
     * the tile, and both rank the copy.
     */
    fun recordChanged(cell: CellKey) {
        val layer = BlockLayer.entries.firstOrNull { it.route == cell.route } ?: return
        val step = if (cell.z in layer.root..layer.holds) 1 shl (cell.z - layer.root) else 1 // tiles a side of one block here
        for (y in 0 until cell.side step step) for (x in 0 until cell.side step step) {
            val b = BlockKey.of(layer, cell.z, (cell.cx shl cell.shift) + x, (cell.cy shl cell.shift) + y) ?: return
            synchronized(entries) { entries[b] }?.touched?.incrementAndGet()
        }
    }

    /** Works every pick out again: what the copies are judged by became known (the cells' records, read after the tiles' index). */
    fun reconsider() {
        changes.incrementAndGet()
        synchronized(entries) { entries.values.forEach { it.touched.incrementAndGet() } }
    }

    fun json(): Map<String, Any?> = linkedMapOf(
        "generation" to generation, "kept" to synchronized(entries) { entries.size }, "reused" to reused.get(), "made" to made.json(),
    )

    private companion object {
        /** Blocks kept: a screen draws some twenty of each layer. */
        const val KEEP = 2048
    }
}
