package io.github.jasondorjeshort.dystopo.app.areas

import io.github.jasondorjeshort.dystopo.app.DystopoApp
import io.github.jasondorjeshort.dystopo.app.blocks.BlockStore
import io.github.jasondorjeshort.dystopo.app.online.OnlineService
import io.github.jasondorjeshort.dystopo.areas.BlockSet

// T576
/**
 * T576 (ADR 0089, ADR 0031): Storage's "Maps no saved area uses": the downloaded [blocks] that no area on the list may use, and the [bytes] their
 * Remove frees. An older area may use all that its download may have brought ([WantedBlocks.most]): what it holds beyond its blocks goes with its own
 * Remove and is not in here, so the figure may be less than what is really unused. A map file's blocks are never in it; another phone's are (T586).
 */
internal class UnusedMaps(val blocks: BlockSet, val bytes: Long) {
    val line: String get() = "Maps no saved area uses: ${OfflineMapList.sizeText(bytes)}"
    val question: String get() = "Remove ${OfflineMapList.sizeText(bytes)} of maps no saved area uses?"

    companion object {
        fun done(bytes: Long): String = "Removed ${OfflineMapList.sizeText(bytes)} of maps no saved area used"
        const val NONE = "Every map here is used by a saved area now"
    }
}

/** T576: the [UnusedMaps] in [store]; null for none, or where nobody can say: the list is not read whole, or an act still frees ([open]). Looks into the files to be cut: not for a thread that draws. */
internal fun unusedMaps(store: BlockStore, state: ListState, wants: WantedBlocks, open: Boolean): UnusedMaps? {
    val all = state.known?.takeIf { state.mayRelease && !open } ?: return null
    val gone = BlockSet.of(store.all().filter { isFreed(it, null) }.map { it.key }).minus(wants.most(all))
    return freedBytes(store, gone, all).takeIf { it > 0L }?.let { UnusedMaps(gone, it) }
}

/** T576: [unusedMaps], counted again only when the areas or the blocks changed (Storage asks every two seconds). */
internal class UnusedCount {
    @Volatile private var memo: Pair<List<Any>, UnusedMaps?>? = null

    fun of(store: BlockStore, state: ListState, wants: WantedBlocks, open: Boolean): UnusedMaps? {
        val from = listOf(open, state.mayRelease, wants.now().generation, store.changes) // before the count: a change during it is counted next time
        memo?.takeIf { it.first == from }?.let { return it.second }
        return unusedMaps(store, state, wants, open).also { memo = from to it }
    }
}

private val unusedCount = UnusedCount()

/** T576: [unusedMaps] of this phone. */
internal fun Areas.unusedMaps(): UnusedMaps? =
    unusedCount.of(OnlineService.get(DystopoApp.instance).blocks, listState(), wantedBlocks, open = AreaLoop.isReleasing || removals.isNotEmpty() || lowerings.isNotEmpty())

/** T576: frees what [u] counted and nothing else, less what an area wants by now; the bytes that went. Not on the UI thread. */
internal fun Areas.removeUnused(u: UnusedMaps): Long = freedOf(OnlineService.get(DystopoApp.instance).blocks, u) { AreaLoop.freeUnused(it) }

/** T576: the bytes of the blocks [u] counted that [free] took from [store]. */
internal fun freedOf(store: BlockStore, u: UnusedMaps, free: (BlockSet) -> Unit): Long {
    fun named() = store.all().filter { isFreed(it, null) && u.blocks.shallowest(it.key) != null }.sumOf { it.bytes }
    val before = named()
    free(u.blocks)
    return (before - named()).coerceAtLeast(0L)
}
// end T576
