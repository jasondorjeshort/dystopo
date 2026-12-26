package io.github.jasondorjeshort.dystopo.app.areas

import io.github.jasondorjeshort.dystopo.app.blocks.BlockStore
import io.github.jasondorjeshort.dystopo.app.horizon.OnlinePeaks
import io.github.jasondorjeshort.dystopo.app.online.OnlineService
import io.github.jasondorjeshort.dystopo.areas.BlockFile
import io.github.jasondorjeshort.dystopo.areas.BlockOrigin
import io.github.jasondorjeshort.dystopo.areas.BlockTiles
import io.github.jasondorjeshort.dystopo.areas.Blocks
import io.github.jasondorjeshort.dystopo.areas.ReleaseAct

// T576
/**
 * T576 (ADR 0089, ADR 0031): what the Remove of an area does to the bytes on the phone: [frees] go; [shared] stay, as other saved areas use them,
 * and [ofFile], which a map file brought. [unreadable]: the list of areas cannot be read whole, so nobody can say what another one wants and every
 * block stays.
 */
internal class RemoveFigure(val frees: Long, val shared: Long, val ofFile: Long, val unreadable: Boolean = false) {
    /** "Frees 40 MB. 120 MB stays: other saved areas use it." */
    val line: String get() = when {
        unreadable -> "The list of saved areas could not be read, so the map stays on the phone."
        frees <= 0L && shared <= 0L && ofFile <= 0L -> "Frees nothing: none of it is on this phone."
        else -> listOfNotNull(
            if (frees > 0L) "Frees ${OfflineMapList.sizeText(frees)}." else "Frees nothing.",
            if (shared > 0L) "${OfflineMapList.sizeText(shared)} stays: other saved areas use it." else null,
            if (ofFile > 0L) "${OfflineMapList.sizeText(ofFile)} stays: it belongs to a map file." else null,
        ).joinToString(" ")
    }

    fun json(): Map<String, Any?> = linkedMapOf("frees" to frees, "shared" to shared, "ofFile" to ofFile, "unreadable" to unreadable, "line" to line)

    companion object {
        const val WORKING = "Working out what it frees..."
        const val UNKNOWN = "What it frees could not be worked out."
        fun question(name: String) = "Remove $name?"
    }
}

/**
 * T576: the [RemoveFigure] of [r]'s blocks in [store]: what the act itself would let go by the [list] as it is now ([letsGo]) and what the same plan
 * deletes of it ([releaseActs]). A block that [r] asks for and that is not let go stays and is counted as staying, whoever keeps it.
 * Looks into the files to be cut: not for a thread that draws.
 */
internal fun blocksAtRemove(store: BlockStore, list: ReleaseList<List<Areas.Record>>, r: Areas.Record): RemoveFigure {
    val (after, gone) = synchronized(list.lock) {
        val before = list.list() ?: return RemoveFigure(0L, 0L, 0L, unreadable = true)
        before.filter { it.id != r.id }.let { it to list.letsGo(before, it, r.id, ReleaseLog.Kind.REMOVE) }
    }
    val act = releaseActs(gone, after)
    val own = Blocks.wanted(listOfNotNull(keptAsk(r)), Blocks.ELEVATION_TOP)
    var frees = 0L
    var shared = 0L
    var ofFile = 0L
    for (h in store.all()) {
        if (h.isTrunkFile) continue
        val asked = own.depth(h.key)
        val does = if (isFreed(h, null) && gone.shallowest(h.key) != null) act(h) else ReleaseAct.Keep
        val cut = if (does is ReleaseAct.Cut) cutBytes(store, h, does.depth) else 0L
        frees += if (does == ReleaseAct.Delete) h.bytes else cut
        if (asked == null || does == ReleaseAct.Delete) continue
        // Of a cut file that it asks for whole, all that is left stays, the file's index with it.
        val bytes = if (does is ReleaseAct.Cut && asked >= does.depth) h.bytes - cut else store.bytesOf(h, to = asked)
        if (h.meta.origin == BlockOrigin.FILE) ofFile += bytes else shared += bytes
    }
    return RemoveFigure(frees, shared, ofFile)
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
internal fun Areas.removeFigure(r: Areas.Record): RemoveFigure {
    val service = OnlineService.get(io.github.jasondorjeshort.dystopo.app.DystopoApp.instance)
    val f = blocksAtRemove(service.blocks, releaseList, r)
    if (f.unreadable) return f
    val items = itemsAtRemove(r, manifest(r.id), ::manifestOf) ?: return f
    val cache = service.cache
    cache.awaitReady("the figure of a Remove")
    val byPrefix = byPrefixOf(items, r)
    val stays = keptAtRemove(if (peakNames(r)) OnlinePeaks.heldWithout(r) else null) { k -> pinnedByOthers(r.id).isPinned(k) }
    val all = cache.bytesWhere(pinned = null, matches = removalMatcher(byPrefix) { false })
    val goes = cache.bytesWhere(pinned = null, matches = removalMatcher(byPrefix, stays))
    return RemoveFigure(f.frees + goes, f.shared + all - goes, f.ofFile)
}
// end T576
