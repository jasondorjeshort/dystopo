package io.github.jasondorjeshort.dystopo.app

import io.github.jasondorjeshort.dystopo.areas.AreaPins
import io.github.jasondorjeshort.dystopo.areas.BlockKey
import io.github.jasondorjeshort.dystopo.areas.BlockLayer
import io.github.jasondorjeshort.dystopo.areas.CellKey
import io.github.jasondorjeshort.dystopo.packs.HeldBlock
import io.github.jasondorjeshort.dystopo.packs.Holdings
import java.util.concurrent.ConcurrentHashMap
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
 * Two numbers tell a reader when to look again. [generation] grows with every change of what the areas and maps hold: "look at
 * the blocks you drew". [generationOf] is one block's: a number given once and never again, new whenever the block's answer
 * changes (another order, a tile that came or went, one stored again under its copy's name), so what is made from the block is
 * kept in memory under (block, number); a download elsewhere does not turn it over. Outside both: browsed tiles, which are in no
 * block. A block asked for after [KEEP] others gets a new number though nothing changed, and numbers start again with the app, so
 * what is kept for long is kept under [HeldBlock.id].
 *
 * T620: [groundOf] is a third number, of one z11 square: what lies on it may be another only when that number is, also for blocks forgotten
 * since. Who kept an answer over many squares asks again only where it moved.
 *
 * While the tile cache's index loads ([loading]) every key of every area is told in turn: [generation] then moves, and a pick is
 * worked out again, at most once in [LOAD_MS] (what the index lacks a pick looks for on the disk, so it is right before).
 */
class HeldPicks(
    private val areas: () -> List<Holdings.Holding>,
    private val loading: () -> Boolean = { false },
    private val clock: () -> Long = System::currentTimeMillis,
    /** Whether the tile cache's entry belongs to a downloaded area (a browsed tile changes no pick). */
    private val counts: (String) -> Boolean,
) {
    /** The open maps ([PackSet.holdings]), set by each tile service as it opens. */
    @Volatile var maps: List<Holdings.Holding> = emptyList()

    private class Now(val maps: List<Holdings.Holding>, val areas: List<Holdings.Holding>, val all: List<Holdings.Holding>)

    @Volatile private var now = Now(emptyList(), emptyList(), emptyList())

    /** [touched] counts what may have changed the block, [stored] the tiles put under an area's name; [kept] was worked out at those counts. */
    private class Entry {
        val touched = AtomicLong()
        val stored = AtomicLong()
        @Volatile var kept: Kept? = null
    }

    private class Kept(val seen: Long, val stored: Long, val of: Now, val at: Long, val block: HeldBlock, val generation: Long)

    private val entries = object : LinkedHashMap<BlockKey, Entry>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<BlockKey, Entry>?) = size > KEEP
    }

    private val changes = AtomicLong()

    /** T620, for [groundOf]: the changes on each tile's ground, at z11 or its own zoom if that is less; and those that may be anywhere. */
    private val grounds = ConcurrentHashMap<Triple<Int, Int, Int>, AtomicLong>()
    private val everywhere = AtomicLong()

    /** A tile went while the index loads: a pick may still name it until [generation] moves for that. */
    @Volatile private var wentLoading = false
    private val numbers = AtomicLong()

    /** Keys the index's load told of since [changes] last moved for them, at [movedAt]. */
    @Volatile private var pending = false
    @Volatile private var movedAt = 0L

    val generation: Long get() {
        if (pending) synchronized(changes) {
            val now = clock()
            if (pending && (!loading() || now - movedAt !in 0 until LOAD_MS)) {
                pending = false
                movedAt = now
                if (wentLoading) { wentLoading = false; everywhere.incrementAndGet() }
                changes.incrementAndGet()
            }
        }
        return changes.get()
    }

    /** Picks worked out and picks answered from what was kept, and the time the first took (`GET /holdings` `picks`). */
    val made = Timing(keepRecent = 12)
    val reused = AtomicLong()

    private fun now(): Now {
        val m = maps
        val a = areas()
        now.let { if (it.maps === m && it.areas === a) return it }
        return synchronized(this) {
            now.takeIf { it.maps === m && it.areas === a } ?: Now(m, a, m + a).also { now = it; everywhere.incrementAndGet(); changes.incrementAndGet() }
        }
    }

    /** The maps and areas whose copies are picked from. */
    val holdings: List<Holdings.Holding> get() = now().all

    private fun kept(key: BlockKey): Kept {
        val n = now()
        val e = synchronized(entries) { entries.getOrPut(key) { Entry() } }
        val at = generation
        fun good(): Kept? = e.kept?.takeIf { it.of === n && (it.seen == e.touched.get() || it.at == at && it.stored == e.stored.get() && loading()) }
        good()?.let { reused.incrementAndGet(); return it }
        return synchronized(e) {
            good() ?: run {
                val seen = e.touched.get() // before the tiles are read: a change meanwhile makes the next ask work it out again
                val stored = e.stored.get()
                val started = System.nanoTime()
                val b = Holdings.block(key, n.all)
                made.add((System.nanoTime() - started) / 1e6, mapOf("block" to key.toString()))
                val old = e.kept
                Kept(seen, stored, n, at, b, if (old != null && old.stored == stored && old.block.id == b.id) old.generation else numbers.incrementAndGet()).also { e.kept = it }
            }
        }
    }

    /** What the phone holds of [key], the pick first. Any thread but the UI's. */
    fun block(key: BlockKey): HeldBlock = kept(key).block

    /** The number of [key]'s answer now: another whenever the answer is another (see the class), never [generation]'s. */
    fun generationOf(key: BlockKey): Long = kept(key).generation

    /**
     * T620: another number whenever a map or elevation tile over z11 square [x]/[y] may have come or gone, or the maps and areas changed. Read it before
     * the blocks: an answer from them holds while the number does. Any thread but the UI's.
     */
    fun groundOf(x: Int, y: Int): Long {
        now()
        generation // a load's changes counted by now
        return everywhere.get() + (LEAST_ZOOM..SQUARE).sumOf { z -> grounds[Triple(z, x shr (SQUARE - z), y shr (SQUARE - z))]?.get() ?: 0L }
    }

    /** What may have changed [key], after its entry was touched and before [generation] moves. */
    private fun moved(key: BlockKey) {
        val up = maxOf(0, key.z - SQUARE)
        if (key.z >= LEAST_ZOOM) grounds.getOrPut(Triple(key.z - up, key.x shr up, key.y shr up)) { AtomicLong() }.incrementAndGet()
    }

    private val rewrittenCount = AtomicLong()

    /**
     * T569: how often a tile an area held was stored again under its copy's name, or went: what no area's versions or state tell,
     * and unlike [generation] not moved by a tile that is new, the index's load or an area's new name.
     */
    val rewritten: Long get() = rewrittenCount.get()

    /** The key last told as new: [stored] hears of it next, under the same lock. */
    private var landed: String? = null

    /** The tile cache's hook (`TileCache.onIndex`): under its lock, so nothing is worked out here. */
    fun indexChanged(key: String, present: Boolean) {
        val b = blockOf(key) ?: return
        landed = key.takeIf { present }
        if (!present && !loading() && counts(key)) rewrittenCount.incrementAndGet()
        synchronized(entries) { entries[b] }?.touched?.incrementAndGet() // before [generation] moves, for whoever looks again because it did
        moved(b)
        if (!present && loading()) wentLoading = true
        if (loading()) pending = true else if (counts(key)) changes.incrementAndGet()
    }

    /** The tile cache's other hook (`TileCache.onPut`): a tile was stored, perhaps again under the name of one held before. */
    fun stored(key: String) {
        val b = blockOf(key) ?: return
        val new = landed == key
        landed = null
        if (!counts(key)) return
        if (!new) rewrittenCount.incrementAndGet()
        synchronized(entries) { entries[b] }?.let { it.stored.incrementAndGet(); it.touched.incrementAndGet() }
        moved(b)
        changes.incrementAndGet()
    }

    /**
     * T572a: the block store's hook, under no lock: a file of [key] came or went under an area's copy. [again]: a tile it held is
     * now other bytes or went; else the same tiles only lie elsewhere, or new ones came.
     */
    fun blockChanged(key: BlockKey, again: Boolean) {
        if (again) rewrittenCount.incrementAndGet()
        synchronized(entries) { entries[key] }?.let { if (again) it.stored.incrementAndGet(); it.touched.incrementAndGet() }
        moved(key)
        changes.incrementAndGet()
    }

    private fun blockOf(key: String): BlockKey? {
        val layer = when (key.substringAfter('/').substringBefore('/').substringBefore('@')) {
            BlockLayer.MAP.route -> BlockLayer.MAP
            BlockLayer.ELEVATION.route -> BlockLayer.ELEVATION
            else -> return null
        }
        val (z, x, y) = AreaPins.tileOf(key) ?: return null
        return BlockKey.of(layer, z, x, y)
    }

    /**
     * The cell records' hook (`CellLedger.onRecord`, under its lock): a tile's schema and a cell's fetch date come a moment after
     * the tile, and both rank the copy.
     */
    fun recordChanged(cell: CellKey) {
        val layer = BlockLayer.entries.firstOrNull { it.route == cell.route } ?: return
        val step = if (cell.z in layer.root..layer.holds) 1 shl (cell.z - layer.root) else 1 // tiles a side of one block here
        for (y in 0 until cell.side step step) for (x in 0 until cell.side step step) {
            val b = BlockKey.of(layer, cell.z, (cell.cx shl cell.shift) + x, (cell.cy shl cell.shift) + y) ?: continue
            synchronized(entries) { entries[b] }?.touched?.incrementAndGet()
            moved(b)
        }
        changes.incrementAndGet()
    }

    /** Works every pick out again: what the copies are judged by became known (the cells' records, read after the tiles' index). */
    fun reconsider() {
        synchronized(entries) { entries.values.forEach { it.touched.incrementAndGet() } }
        everywhere.incrementAndGet()
        changes.incrementAndGet()
    }

    fun json(): Map<String, Any?> = linkedMapOf(
        "generation" to generation, "kept" to synchronized(entries) { entries.size }, "reused" to reused.get(), "made" to made.json(),
    )

    private companion object {
        /** While the index loads, the least time between two moves of [generation]. */
        const val LOAD_MS = 1_000L

        /** Blocks kept: a screen draws some twenty of each layer. */
        const val KEEP = 2048

        /** The zoom of [groundOf]'s squares, a map block's, and the shallowest tile that counts on one (`PickedTiles.LEAST_HEIGHT_ZOOM`). */
        const val SQUARE = 11
        const val LEAST_ZOOM = 10
    }
}
