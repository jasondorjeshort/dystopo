package io.github.jasondorjeshort.dystopo.app.areas

import io.github.jasondorjeshort.dystopo.app.blocks.BlockStore
import io.github.jasondorjeshort.dystopo.app.horizon.OnlinePeaks
import io.github.jasondorjeshort.dystopo.app.online.OnlineService
import io.github.jasondorjeshort.dystopo.app.packs.FileAreas
import io.github.jasondorjeshort.dystopo.app.packs.MapFiles
import io.github.jasondorjeshort.dystopo.areas.BlockFile
import io.github.jasondorjeshort.dystopo.areas.BlockOrigin
import io.github.jasondorjeshort.dystopo.areas.BlockSet
import io.github.jasondorjeshort.dystopo.areas.BlockTiles
import io.github.jasondorjeshort.dystopo.areas.Blocks
import io.github.jasondorjeshort.dystopo.areas.ReleaseAct

// T576
/**
 * T576 (ADR 0089, ADR 0031): what the Remove of an area does to the bytes on the phone: [frees] go; [shared] stay, as other saved areas use them,
 * and [ofFile], which a map file brought, and [beside], which no other area's outline asks for: one beside it may have brought whole cells and be all
 * there is of them, so they stay until that one goes ([WantedBlocks.outgrown]). [unreadable]: the list of areas cannot be read whole, so nobody can say what another one wants and every
 * block stays. T585: [file]: what becomes of the opened file whose place the area was to take.
 */
internal class RemoveFigure(val frees: Long, val shared: Long, val ofFile: Long, val unreadable: Boolean = false, val beside: Long = 0L, val file: String? = null) {
    /** "Frees 40 MB. 120 MB stays: other saved areas use it." */
    val line: String get() = when {
        unreadable -> "The list of saved areas could not be read, so the map stays on the phone."
        frees <= 0L && shared <= 0L && ofFile <= 0L && beside <= 0L -> "Frees nothing: none of it is on this phone."
        else -> listOfNotNull(
            if (frees > 0L) "Frees ${OfflineMapList.sizeText(frees)}." else "Frees nothing.",
            if (shared > 0L) "${OfflineMapList.sizeText(shared)} stays: other saved areas use it." else null,
            if (beside > 0L) "${OfflineMapList.sizeText(beside)} stays: it goes when a saved area beside it is removed." else null,
            if (ofFile > 0L) "${OfflineMapList.sizeText(ofFile)} stays: it belongs to a map file." else null,
        ).joinToString(" ")
    }.let { if (file == null) it else "$it $file" }

    fun with(file: String?) = RemoveFigure(frees, shared, ofFile, unreadable, beside, file)

    fun json(): Map<String, Any?> = linkedMapOf("frees" to frees, "shared" to shared, "ofFile" to ofFile, "beside" to beside, "unreadable" to unreadable, "line" to line)

    companion object {
        const val WORKING = "Working out what it frees..."
        const val UNKNOWN = "What it frees could not be worked out."
        fun question(name: String) = "Remove $name?"
    }
}

/**
 * T576: the [RemoveFigure] of [r]'s blocks in [store]: what the act itself would let go by the [list] as it is now ([letsGo]) and what the same plan
 * deletes of it ([releaseActs]). A block that [r] asks for, or that its whole cells may have brought where it is not [holdsBlocksAlone], and that is
 * not let go stays and is counted as staying, whoever keeps it.
 * Looks into the files to be cut: not for a thread that draws.
 */
internal fun blocksAtRemove(store: BlockStore, list: ReleaseList<List<Areas.Record>>, r: Areas.Record): RemoveFigure {
    val (after, gone, own) = synchronized(list.lock) {
        val before = list.list() ?: return RemoveFigure(0L, 0L, 0L, unreadable = true)
        val after = before.filter { it.id != r.id }
        Triple(after, list.letsGo(before, after, r.id, ReleaseLog.Kind.REMOVE), if (r.holdsBlocksAlone) Blocks.wanted(listOfNotNull(keptAsk(r)), Blocks.ELEVATION_TOP) else list.wanted(before, r.id))
    }
    val act = releaseActs(gone, after)
    var frees = 0L
    var shared = 0L
    var ofFile = 0L
    var beside = 0L
    val others = Blocks.wanted(after.mapNotNull(::keptAsk), Blocks.ELEVATION_TOP)
    for (h in store.all()) {
        if (h.isTrunkFile) continue
        val asked = own.depth(h.key)
        val does = if (isFreed(h, null) && gone.shallowest(h.key) != null) act(h) else ReleaseAct.Keep
        val cut = if (does is ReleaseAct.Cut) cutBytes(store, h, does.depth) else 0L
        frees += if (does == ReleaseAct.Delete) h.bytes else cut
        if (asked == null || does == ReleaseAct.Delete) continue
        // Of a cut file that it asks for whole, all that is left stays, the file's index with it.
        val bytes = if (does is ReleaseAct.Cut && asked >= does.depth) h.bytes - cut else store.bytesOf(h, to = asked)
        if (h.meta.origin == BlockOrigin.FILE) ofFile += bytes else {
            val to = others.depth(h.key)
            val used = if (h.meta.origin != BlockOrigin.SOURCE || to != null && to >= minOf(asked, (does as? ReleaseAct.Cut)?.depth ?: asked)) bytes else if (to == null) 0L else minOf(bytes, store.bytesOf(h, to = to))
            shared += used
            beside += bytes - used
        }
    }
    return RemoveFigure(frees, shared, ofFile, beside = beside)
}

/** T576: what goes of [h] when it is cut to zoom [depth]: the tiles below, each with its entry in the file's index. */
internal fun cutBytes(store: BlockStore, h: BlockStore.Held, depth: Int): Long {
    val tiles = store.bytesOf(h, depth + 1)
    return if (tiles >= h.bytes) tiles else tiles + (store.tilesOf(h) - BlockTiles.whole(h.key, depth)).count.toLong() * BlockFile.ENTRY_BYTES
}

/**
 * T576: [blocksAtRemove] of [r] with its loose tiles, by the same question that [remove] asks of each. Waits for the count of the tiles on the
 * phone: not for a thread that draws. Not in it: tiles of an older version that nobody holds once it is gone.
 */
internal fun Areas.removeFigure(r: Areas.Record): RemoveFigure =
    figureOf(r).with(MapFiles.files.all().firstOrNull { it.updating == r.id }?.let { OfflineMapList.fileComesBack(it, MapFiles.files.lostShare(it).keys) }) // T585

private fun Areas.figureOf(r: Areas.Record): RemoveFigure {
    val service = OnlineService.get(io.github.jasondorjeshort.dystopo.app.DystopoApp.instance)
    if (FileAreas.isMount(r.pack)) return fileAtRemove(service.blocks, releaseList, r, MapFiles.files.copiesBytes(r.id)) // T585
    val f = blocksAtRemove(service.blocks, releaseList, r)
    if (f.unreadable) return f
    val items = itemsAtRemove(r, manifest(r.id), ::manifestOf) ?: return f
    val cache = service.cache
    cache.awaitReady("the figure of a Remove")
    val byPrefix = byPrefixOf(items, r)
    val stays = keptAtRemove(if (peakNames(r)) OnlinePeaks.heldWithout(r) else null) { k -> pinnedByOthers(r.id).isPinned(k) }
    val (goes, left) = looseAtRemove(cache, byPrefix, stays)
    return RemoveFigure(f.frees + goes, f.shared + left, f.ofFile, beside = f.beside)
}

/** T585: the same of a file's area: its blocks and the [copies] of its files. What another area wants of the ground stays, as that area's. */
internal fun fileAtRemove(store: BlockStore, list: ReleaseList<List<Areas.Record>>, r: Areas.Record, copies: Long): RemoveFigure {
    val after = list.list()?.filter { it.id != r.id } ?: return RemoveFigure(0L, 0L, 0L, unreadable = true)
    val mine = store.all().filter { it.meta.owner == r.id }
    val act = releaseActs(BlockSet.of(mine.filter { !it.isTrunkFile }.map { it.key }), after)
    var frees = copies
    var shared = 0L
    for (h in mine) {
        val goes = if (h.isTrunkFile) h.bytes else when (val does = act(h)) {
            ReleaseAct.Keep -> 0L
            ReleaseAct.Delete -> h.bytes
            is ReleaseAct.Cut -> cutBytes(store, h, does.depth)
        }
        frees += goes
        shared += h.bytes - goes
    }
    return RemoveFigure(frees, shared, 0L)
}

/** T576: the bytes of the loose tiles [byPrefix] of an area that its Remove deletes ([clearLeft]), and of those that stay. */
internal fun looseAtRemove(cache: io.github.jasondorjeshort.dystopo.app.online.TileCache, byPrefix: Map<String, io.github.jasondorjeshort.dystopo.areas.TilesItem>, stays: (String) -> Boolean): Pair<Long, Long> {
    val goes = cache.bytesWhere(pinned = null, matches = removalMatcher(byPrefix, stays))
    return goes to cache.bytesWhere(pinned = null, matches = removalMatcher(byPrefix) { false }) - goes
}

/** T576: what the figure of [id] on the list [all] is made from: while this is the same, so is the figure, and it is not worked out again. A download's progress is not in it. */
internal fun figureFrom(all: List<Areas.Record>, id: String): List<Any?> = all.map { listOf(it.id, it.area, it.source, it.state, it.pinned, it.blocksOnly, it.moved, it.raise, it.opaque != null) } + listOf(id)

/** T576: how long the question's figure rests before the blocks are looked at again. */
internal const val FIGURE_PAUSE_MS = 5_000L

/**
 * T576: the figure of an open question, worked out by [work] and shown; again after a [pause] when the blocks on the phone changed ([changes]) since it was
 * begun, as while a download writes. Runs until it is cancelled: the question is closed.
 */
internal suspend fun followFigure(changes: () -> Long, work: suspend () -> String, pause: suspend () -> Unit = { kotlinx.coroutines.delay(FIGURE_PAUSE_MS) }, show: (String) -> Unit) {
    while (true) {
        val at = changes() // before the work: a change during it is seen next time
        show(work())
        do pause() while (changes() == at)
    }
}
// end T576
