package io.github.jasondorjeshort.dystopo.app.areas

import io.github.jasondorjeshort.dystopo.app.blocks.BlockStore

// T576
/** T576: what the Remove of an area does to the bytes on the phone. */
internal class RemoveFigure(val frees: Long, val shared: Long, val ofFile: Long, val unreadable: Boolean = false) {
    val line: String get() = ""
}

/** T576: the [RemoveFigure] of [r]'s blocks in [store]. */
internal fun blocksAtRemove(store: BlockStore, list: ReleaseList<List<Areas.Record>>, r: Areas.Record): RemoveFigure = RemoveFigure(0L, 0L, 0L)
// end T576
