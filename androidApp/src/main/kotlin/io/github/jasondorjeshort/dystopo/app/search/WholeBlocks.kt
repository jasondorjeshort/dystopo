package io.github.jasondorjeshort.dystopo.app.search

import io.github.jasondorjeshort.dystopo.app.areas.AreaDownload
import io.github.jasondorjeshort.dystopo.app.areas.Areas
import io.github.jasondorjeshort.dystopo.app.routing.AreaGraphFiles
import io.github.jasondorjeshort.dystopo.app.routing.PickedTiles
import io.github.jasondorjeshort.dystopo.app.routing.Square
import io.github.jasondorjeshort.dystopo.areas.AreaAsk
import io.github.jasondorjeshort.dystopo.areas.AreaOfInterest
import io.github.jasondorjeshort.dystopo.areas.BlockKey
import io.github.jasondorjeshort.dystopo.areas.BlockLayer
import io.github.jasondorjeshort.dystopo.areas.TileCover
import io.github.jasondorjeshort.dystopo.areas.TileSet
import io.github.jasondorjeshort.dystopo.packs.HeldBlock
import io.github.jasondorjeshort.dystopo.routing.PartitionedGraphBuild
import io.github.jasondorjeshort.dystopo.routing.PieceKey
import io.github.jasondorjeshort.dystopo.routing.RoutingGraphBuilder
import java.util.concurrent.ConcurrentHashMap

/**
 * T573b: an area that is not finished counts for routes and for the search of places block by block: where a map block is **whole**.
 * That is measured against what the area asks of the block: each map tile that its shape reaches there, at z14 or the area's own depth, and
 * each height tile over them that a road is given ([PieceKey.MAX_HEIGHT_ZOOM] or less), is held by whoever on the phone. So a block that the area's edge or a
 * map file's edge cuts is as usable as a finished area's. Where it is not whole the area's own copy counts for nothing ([missing],
 * [without]); what a map or a finished area holds there counts as ever.
 *
 * [unfinished] gives the same list while nothing in it changed. No tile is read, only what is held ([block]); an answer stays while [generation]
 * does. Any thread; on the UI's, [of] answers what was last known and looks [behind].
 */
class WholeBlocks(
    private val block: (BlockKey) -> HeldBlock, private val generation: () -> Long, private val unfinished: () -> List<Areas.Record>,
    private val clock: () -> Long = System::currentTimeMillis, private val behind: (() -> Unit) -> Unit = { it() },
) {
    /** The whole blocks of an area, and a [name] that is another when they are. */
    class Blocks(val squares: Set<Square>) {
        val name: String = "${squares.size}-" + AreaGraphFiles.hash(squares.sortedWith(compareBy({ it.x }, { it.y })).joinToString(" ") { "${it.x}/${it.y}" })
    }

    private class Ask(val id: String, val area: AreaOfInterest) {
        val holder = "area:$id"
        private val depths = AreaAsk.of(area)
        val top: Int = depths.mapDepth?.let { minOf(it, RoutingGraphBuilder.MAX_ZOOM) } ?: -1
        val heights: Int? = depths.elevationDepth?.let { minOf(it, PieceKey.MAX_HEIGHT_ZOOM) }?.takeIf { it >= PickedTiles.LEAST_HEIGHT_ZOOM }
        private val own by lazy { TileCover.of(area, top) }
        private val wide by lazy { TileCover.of(area, top, margin = 1) }
        private val asked = ConcurrentHashMap<Square, List<Pair<Int, Int>>>()

        /** The map tiles it asks of a block: those of its shape; of a block that only the margin of one tile reaches, those. */
        fun asked(s: Square): List<Pair<Int, Int>> = if (top < ROOT) emptyList() else asked.getOrPut(s) {
            val all = PieceKey.tiles(s.x, s.y, top)
            all.filter { (x, y) -> own.contains(x, y) }.ifEmpty { all.filter { (x, y) -> wide.contains(x, y) } }
        }

        val squares: Set<Square> by lazy {
            val out = LinkedHashSet<Square>()
            val up = top - ROOT
            if (up >= 0) wide.forEachRow { y, x0, x1 -> for (x in (x0 shr up)..(x1 shr up)) out += Square(x, y shr up) }
            out
        }
    }

    private var from: List<Areas.Record>? = null
    private var kept: List<Ask> = emptyList()

    private fun asks(): List<Ask> {
        val now = unfinished()
        return synchronized(this) {
            if (now !== from) {
                val old = kept.associateBy { it.id }
                val next = now.map { r -> old[r.id]?.takeIf { it.area == r.area } ?: Ask(r.id, r.area) }
                if (next != kept) kept = next
                from = now
            }
            kept
        }
    }

    private class Known(val generation: Long, val asks: List<Ask>) {
        val missing = ConcurrentHashMap<Square, Set<String>>()
    }

    @Volatile private var known = Known(-1, emptyList())

    private fun whole(a: Ask, s: Square): Boolean {
        val tiles = a.asked(s)
        if (tiles.isEmpty()) return false
        val b = block(BlockKey(BlockLayer.MAP, ROOT, s.x, s.y))
        if (tiles.any { (x, y) -> b.holders(a.top, x, y).isEmpty() }) return false
        val hz = a.heights ?: return true
        val up = a.top - hz
        val over = HashSet<Pair<Int, Int>>()
        for ((x, y) in tiles) if (up >= 0) over += (x shr up) to (y shr up) else for (dy in 0 until (1 shl -up)) for (dx in 0 until (1 shl -up)) over += (x shl -up) + dx to (y shl -up) + dy
        return over.all { (x, y) -> block(HeldBlock.keyOver(BlockLayer.ELEVATION, hz, x, y)).holders(hz, x, y).isNotEmpty() }
    }

    /** The unfinished areas, as a copy names its holders, that ask something of block [s] and have it not whole. */
    fun missing(s: Square): Set<String> {
        if (STUB) return emptySet()
        val at = generation() // before anything is looked at: a change meanwhile makes the next ask look again
        val asks = asks()
        if (asks.isEmpty()) return emptySet()
        val k = known.takeIf { it.generation == at && it.asks === asks } ?: Known(at, asks).also { known = it }
        return k.missing.getOrPut(s) { asks.filter { it.asked(s).isNotEmpty() && !whole(it, s) }.mapTo(HashSet()) { it.holder } }
    }

    /** [b] without what is an unfinished area's alone, where that has the block not whole. */
    fun without(b: HeldBlock): HeldBlock = if (b.key.layer != BlockLayer.MAP || b.key.z != ROOT) b else without(b, missing(Square(b.key.x, b.key.y)))

    private class Last(val area: AreaOfInterest, val generation: Long, val at: Long, val took: Long, val blocks: Blocks)

    private val last = ConcurrentHashMap<String, Last>()
    private val looking = ConcurrentHashMap.newKeySet<String>()

    /** The blocks that unfinished area [r] has whole. While tiles come they are looked for again every [EVERY_MS] at most, and in a tenth of the time. */
    fun of(r: Areas.Record, wait: Boolean = !AreaDownload.onMainThread()): Blocks {
        val l = last[r.id]?.takeIf { it.area == r.area }
        if (l != null && (l.generation == generation() || clock() - l.at in 0 until maxOf(EVERY_MS, REST * l.took))) return l.blocks
        if (wait) return look(r)
        if (looking.add(r.id)) behind { try { look(r) } finally { looking -= r.id } }
        return l?.blocks ?: NONE
    }

    private fun look(r: Areas.Record): Blocks {
        val at = generation()
        val began = clock()
        val a = asks().firstOrNull { it.id == r.id && it.area == r.area } ?: Ask(r.id, r.area)
        val b = Blocks(if (STUB) a.squares else a.squares.filterTo(LinkedHashSet()) { whole(a, it) })
        last[r.id] = Last(r.area, at, clock(), clock() - began, b)
        if (last.size > MOST) last.keys.retainAll(unfinished().mapTo(HashSet()) { it.id })
        return b
    }

    companion object {
        /** Until the next commit: the tests before the code. */
        private const val STUB = true
        const val ROOT = PartitionedGraphBuild.ZOOM
        const val EVERY_MS = 5_000L
        private const val REST = 10L
        private const val MOST = 64
        private val NONE = Blocks(emptySet())

        /** Pure: [b] without the parts that only [holders] hold. */
        fun without(b: HeldBlock, holders: Set<String>): HeldBlock {
            if (holders.isEmpty()) return b
            val parts = b.parts.filterNot { it.holders.isNotEmpty() && holders.containsAll(it.holders) }
            return if (parts.size == b.parts.size) b else HeldBlock(b.key, parts, null)
        }

        /** Pure: of [tiles] by zoom those in the blocks [squares], above z11 those over one of them. */
        fun cut(tiles: Map<Int, TileSet>, squares: Set<Square>): Map<Int, TileSet> {
            if (STUB) return tiles
            val out = LinkedHashMap<Int, TileSet>()
            for ((z, set) in tiles) {
                val cut = TileSet(z)
                val up = z - ROOT
                val over = if (up >= 0) emptySet() else squares.mapTo(HashSet()) { (it.x shr -up) to (it.y shr -up) }
                set.forEachRow { y, x0, x1 ->
                    if (up < 0) for (x in x0..x1) { if (x to y in over) cut.addRow(y, x, x) }
                    else for (sx in (x0 shr up)..(x1 shr up)) if (Square(sx, y shr up) in squares) cut.addRow(y, maxOf(x0, sx shl up), minOf(x1, (sx + 1 shl up) - 1))
                }
                if (cut.size > 0) out[z] = cut
            }
            return out
        }
    }
}
