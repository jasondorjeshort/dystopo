package io.github.jasondorjeshort.dystopo.app.areas

import io.github.jasondorjeshort.dystopo.app.blocks.BlockStore
import io.github.jasondorjeshort.dystopo.app.online.DirectSources
import io.github.jasondorjeshort.dystopo.app.online.OnlineTiles
import io.github.jasondorjeshort.dystopo.areas.AreaLimit
import io.github.jasondorjeshort.dystopo.areas.AreaManifest
import io.github.jasondorjeshort.dystopo.areas.AreaPins
import io.github.jasondorjeshort.dystopo.areas.BlockLayer
import io.github.jasondorjeshort.dystopo.areas.BlockOrigin
import io.github.jasondorjeshort.dystopo.areas.BlockPlan
import io.github.jasondorjeshort.dystopo.areas.BlockRelease
import io.github.jasondorjeshort.dystopo.areas.BlockSet
import io.github.jasondorjeshort.dystopo.areas.BlockTiles
import io.github.jasondorjeshort.dystopo.areas.Blocks
import io.github.jasondorjeshort.dystopo.areas.CellBlocks
import io.github.jasondorjeshort.dystopo.areas.Cells
import io.github.jasondorjeshort.dystopo.areas.ReleaseAct
import io.github.jasondorjeshort.dystopo.areas.TileSet

/**
 * T572a: the area list as it was read: [records], once it is [ready]; [partlyRead]: a file of it could not be read, so areas may be
 * missing; [unreadable]: how many entries say no more than that they are there.
 */
internal class ListState(private val records: List<Areas.Record>, private val ready: Boolean, private val partlyRead: Boolean, private val unreadable: Int) {
    /** The areas, to say what is wanted; null while some may be missing. */
    val known: List<Areas.Record>? get() = records.takeIf { ready && !partlyRead }

    /** Whether what no known area wants may go: not while an area is there of which nobody can say what it wants. */
    val mayRelease: Boolean get() = ready && !partlyRead && unreadable == 0
}

/**
 * T572a (ADR 0089 item 7): what the areas on the list want, in the blocks and trunk tiles their downloads write: what a commit is
 * asked against and what a Remove leaves. Made anew only when an area comes, goes or changes its shape or detail; a download's
 * progress does not count. Takes only its own lock.
 */
internal class WantedBlocks(
    /** The areas now; null while they cannot be read. */
    private val records: () -> List<Areas.Record>?,
) {
    /**
     * [commits]: how deep each block is wanted, where an area near the public source's cap counts for what its download takes.
     * [most]: the same with every cell whole, and all that the loop asks for ([Blocks.wanted], T573a): more than any download brought: what is
     * not in it, nobody wants. Both null when the list cannot be read. [generation] is the list's.
     */
    class Now(val commits: BlockSet?, val most: BlockSet?, val generation: Long)

    private class Kept(val from: Any, val ask: CellBlocks.Ask, val most: CellBlocks.Ask, loops: () -> BlockSet) {
        /** All that a download of the area may have brought. */
        val reach: BlockSet by lazy(LazyThreadSafetyMode.NONE) { CellBlocks.wanted(listOf(most)).plus(loops()) }
    }

    private val kept = HashMap<String, Kept>()
    private var last: Pair<Any, Now>? = null
    private var generation = 0L

    @Synchronized
    fun now(): Now {
        val all = records()?.filter { it.pack == null && !Areas.peakNames(it) } ?: return Now(null, null, generation)
        val from = all.map(::keyOf)
        last?.takeIf { it.first == from }?.let { return it.second }
        kept.keys.retainAll(all.mapTo(HashSet()) { it.id })
        val asks = all.map(::askOf)
        val whole = CellBlocks.wanted(asks.map { it.most })
        generation++
        return Now(if (asks.all { it.ask.whole }) whole else CellBlocks.wanted(asks.map { it.ask }), whole.plus(loops(all)), generation).also { last = from to it }
    }

    /** What [r] alone wants at most. */
    fun of(r: Areas.Record): BlockSet = most(listOf(r))

    /**
     * T573a: what the areas [of] want at most, whether or not they are on the list: by it a release is written down. An older download brought whole
     * cells, which reach further than the blocks the loop asks for: what no entry names would stay for good.
     */
    @Synchronized
    fun most(of: List<Areas.Record>): BlockSet = of.filter { it.pack == null && !Areas.peakNames(it) }.fold(BlockSet.EMPTY) { all, r -> all.plus(askOf(r).reach) }

    // T575
    /**
     * The blocks that the loop asks for by the area [record] of [before] and by none of [after], the list once its shape is changed or it is gone (T576). Of
     * one that is gone and may hold whole cells itself, all that it may have brought: no other entry names what lies beyond its blocks. Another area that is not
     * [holdsBlocksAlone] counts for all it may have brought ([most]), perhaps the only copy: what it holds beyond its blocks goes with its own Remove. Any
     * other counts for its blocks: a block that is there only as part of a whole cell goes, for the loop neither reads that by it nor asks for it. Its size
     * in the list is too large by that block until it is counted again, which a Remove does at once ([countedAnew]).
     */
    @Synchronized
    fun outgrown(before: List<Areas.Record>, after: List<Areas.Record>, record: String): BlockSet {
        val there = before.mapTo(HashSet()) { it.id }
        val (old, exact) = after.partition { it.id in there && it.id != record && !it.holdsBlocksAlone }
        val its = before.filter { it.id == record }
        val gone = after.none { it.id == record || it.id !in there } // else it is edited, under its id or a new one
        return (if (gone && its.any { !it.holdsBlocksAlone }) most(its) else loops(its)).minus(loops(exact).plus(most(old)))
    }
    // end T575

    private fun loops(records: List<Areas.Record>): BlockSet = Blocks.wanted(records.mapNotNull(::keptAsk), Blocks.ELEVATION_TOP)

    /** T573a: what a download of [r] alone takes, as [Now.commits] counts it. */
    @Synchronized
    fun asks(r: Areas.Record): BlockSet = if (r.pack != null || Areas.peakNames(r)) BlockSet.EMPTY else CellBlocks.wanted(listOf(askOf(r).ask))

    /**
     * T572b: the tiles of [layer] that a download of [r] takes: the cells it reaches whole, or near the public source's cap only those it
     * planned. Fewer than [Areas.pinCover], which rounds the elevation to the map's larger cells and begins at z0: what lies there above
     * the area's own zooms came with a view.
     */
    @Synchronized
    fun takes(r: Areas.Record, layer: BlockLayer): Map<Int, TileSet> = tilesOf(r, askOf(r).ask, layer)

    /** T572b: the same with every cell whole, near the cap too: a part of an area in parts may take them so. No download takes more. */
    @Synchronized
    fun takesAtMost(r: Areas.Record, layer: BlockLayer): Map<Int, TileSet> = tilesOf(r, askOf(r).most, layer)

    /**
     * T576: the tiles of [layer] of which a loose one may be [r]'s own. Of an area that this app made ([Areas.Record.madeInBlocks]) those that the loop
     * asks for, block by block: beside them only a view leaves any. An older app took whole cells, and there each may be the only copy.
     */
    fun mayLieLoose(r: Areas.Record, layer: BlockLayer): Map<Int, TileSet> {
        val most = takesAtMost(r, layer)
        return if (r.madeInBlocks) loops(listOf(r)).tileSets(layer, most.keys) else most
    }

    private fun tilesOf(r: Areas.Record, ask: CellBlocks.Ask, layer: BlockLayer): Map<Int, TileSet> {
        val top = if (layer == BlockLayer.MAP) layer.deepest else minOf(ask.demTop ?: -1, layer.deepest)
        // As [AreaDownload.zooms] has it. The public source's elevation begins deeper, at z8; a loose tile of z6 or z7 there counts all the same.
        val from = if (layer == BlockLayer.MAP) r.area.minZoom else OnlineTiles.DEM_MIN_ZOOM
        val tiles = ask.tiles.filterKeys { it in from..top }
        return if (ask.whole) wholeCellCover(tiles, if (layer == BlockLayer.MAP) Cells.VECTOR_SHIFT else Cells.DEM_SHIFT) else tiles
    }

    private fun keyOf(r: Areas.Record) = listOf(r.id, r.area, r.opaque != null, r.source == DirectSources.SERVER)

    private fun askOf(r: Areas.Record): Kept {
        val from = keyOf(r)
        return kept[r.id]?.takeIf { it.from == from } ?: made(r, from).also { kept[r.id] = it }
    }

    private fun made(r: Areas.Record, from: Any): Kept {
        val a = if (r.opaque != null) opaquePinArea(r.area, AreaDownload.heapTiles()) else r.area
        val tiles = AreaPins.cover(a)
        val demTop = if (r.opaque != null) a.maxZoom else a.demTop.takeIf { it >= a.minZoom && !io.github.jasondorjeshort.dystopo.routing.RoadsLayer.roadsOnly(a) }
        val most = CellBlocks.Ask(tiles, demTop)
        // As [walkCellsOf] decides it, for the area in one piece; its parts may take whole cells, and what they bring beyond this is kept aside.
        val whole = r.source != DirectSources.SERVER || CellBlocks.mapTiles(tiles, maxOf(a.minZoom, 8)) <= AreaLimit.DIRECT_MAX_TILES
        return Kept(from, if (whole) most else CellBlocks.Ask(tiles, demTop, whole = false), most) { loops(listOf(r)) }
    }
}

/**
 * T576: whether this area holds no block but those that the loop asks for by it: this app made it, it is whole, and nothing an older app fetched was moved into
 * its blocks. Whoever cannot say all three may hold whole cells.
 */
internal val Areas.Record.holdsBlocksAlone: Boolean get() = madeInBlocks && blocksOnly && !moved

/**
 * T572a: deletes or cuts what [release] names in [store] and no area wants now, the staged files with the others; how many tiles went.
 * [plan] is asked again for every few files, and those are deleted under [lock], the area list's: an area is on the list before its
 * download looks at what is held, so nothing it saw goes. A cut is a long write and made without the lock; before the whole file goes
 * the plan is asked once more. A kill leaves files that nothing wants and no budget evicts: they go by the entry that names them ([ReleaseLog]).
 * Only the sources' files and other phones', and (T573a) those of the file area [owner] that the release is for.
 */
internal fun freeBlocks(store: BlockStore, release: BlockRelease, plan: () -> BlockPlan, lock: Any, only: (BlockStore.Held) -> Boolean = { true }, onChunk: (deleted: Int, total: Int) -> Unit = { _, _ -> }, owner: String? = null): Int {
    val files = store.all().filter { isFreed(it, owner) && release.blocks.shallowest(it.key) != null && only(it) }
    if (files.isEmpty()) return 0
    // What the file lists, the damaged tiles too: they go with the rest, and a file that has only them below the cut is not cut yet ([isLeft]).
    fun deeper(h: BlockStore.Held, depth: Int) = ((store.listed(h) ?: BlockTiles()) - BlockTiles.whole(h.key, depth)).count
    val first = plan()
    val total = files.sumOf { h -> when (val act = first.act(release, h.key, h.copy)) { ReleaseAct.Keep -> 0; ReleaseAct.Delete -> store.tilesOf(h).count; is ReleaseAct.Cut -> deeper(h, act.depth) } }
    var deleted = 0
    onChunk(0, total)
    for (part in files.chunked(FREE_FILES)) {
        val cuts = ArrayList<Pair<BlockStore.Held, ReleaseAct.Cut>>()
        synchronized(lock) {
            val now = plan()
            val gone = part.filter { h ->
                val act = now.act(release, h.key, h.copy)
                if (act is ReleaseAct.Cut) cuts += h to act
                act == ReleaseAct.Delete
            }.associate { it.id to store.tilesOf(it).count }
            deleted += store.delete(gone.keys).sumOf { gone.getValue(it) }
        }
        for ((h, act) in cuts) {
            val n = deeper(h, act.depth)
            // What a download put down of a block, nothing of it above the cut: no shorter file is written, this one goes.
            if (h.staged && store.listed(h)?.let { (it - (it - BlockTiles.whole(h.key, act.depth))).count } == 0) {
                synchronized(lock) { if (plan().act(release, h.key, h.copy) == act && store.delete(h.id)) deleted += n }
                continue
            }
            if (n == 0) continue
            // T573a: a kill between the two left the shorter file beside this one: once it reads back whole and its name is on the disk, this only has to go.
            val stays = store.tilesOf(h).let { it - (it - BlockTiles.whole(h.key, act.depth)) }
            if (store.files(h.key).any { it.id != h.id && it.staged == h.staged && it.meta == h.meta && it.fetchedAtMs >= h.fetchedAtMs && it.copy.depth == act.depth && (stays - store.tilesOf(it)).count == 0 && store.content(it) != null && store.secured(it) }) {
                synchronized(lock) { if (plan().act(release, h.key, h.copy) == act && store.delete(h.id)) deleted += n }
                continue
            }
            // Deleted here, under the lock, and not by the store after it.
            store.cut(h, act.depth) { synchronized(lock) { (plan().act(release, h.key, h.copy) == act).also { if (it) store.delete(h.id) } } }?.let { deleted += n }
        }
        onChunk(deleted, total)
    }
    return deleted
}

/**
 * T573a: whether [act] still has something to do on [h]. A file that is no whole block down to any zoom does not say in its name how deep it
 * goes, so it reads as to be cut also after the cut: its tiles say. One that cannot be read is not done with.
 */
internal fun isLeft(store: BlockStore, h: BlockStore.Held, act: ReleaseAct): Boolean = when (act) {
    ReleaseAct.Keep -> false
    ReleaseAct.Delete -> true
    is ReleaseAct.Cut -> h.copy.depth != null || store.listed(h).let { it == null || h.staged && it.count == 0 || (it - BlockTiles.whole(h.key, act.depth)).count > 0 }
}

/** T573a: whether a release for the file area [owner] (null: for none) may free [h] at all: a source's file, one another phone sent (T586), or one of that area's. */
internal fun isFreed(h: BlockStore.Held, owner: String?): Boolean = !h.isTrunkFile && (h.meta.origin == BlockOrigin.SOURCE || h.meta.origin == BlockOrigin.PEER || owner != null && h.meta.owner == owner)

/** The files asked and deleted while the area list is held: the longest that holds it is one folder's sync a few files. */
private const val FREE_FILES = 8

/**
 * T615: the estimated bytes ([AreaManifest.estimate]) of the tiles that [store] has of what [set] names and [own] does not, each once however many
 * files have it: the whole cells an older app fetched reach further than the blocks an area asks for, and [blockBytes] counts them.
 */
internal fun besideBytes(store: BlockStore, own: BlockSet, set: BlockSet, copies: (BlockLayer, String) -> Boolean): Long =
    store.all().filter { !it.isTrunkFile && set.depth(it.key) != null && copies(it.layer, it.copyName) }.groupBy { it.key }.entries.sumOf { (key, files) ->
        val from = own.depth(key) ?: -1
        val to = set.depth(key)!!
        if (to <= from) return@sumOf 0L
        val there = files.fold(BlockTiles()) { t, h -> t + store.tilesOf(h) }
        var n = 0L
        BlockTiles.forEach(key, to) { z, x, y -> if (z > from && there.has(BlockTiles.index(key, z, x, y))) n += AreaManifest.estimate(key.layer.route, z) }
        n
    }

/** T572a: the bytes [store] has of what [set] names, of the copies [copies]. */
internal fun blockBytes(store: BlockStore, set: BlockSet, copies: (BlockLayer, String) -> Boolean): Long =
    store.all().filter { !it.isTrunkFile }.sumOf { h ->
        val to = set.depth(h.key) ?: return@sumOf 0L
        if (copies(h.layer, h.copyName)) store.bytesOf(h, to = to) else 0L
    }
