package io.github.jasondorjeshort.dystopo.app.areas

import io.github.jasondorjeshort.dystopo.app.blocks.BlockStore
import io.github.jasondorjeshort.dystopo.areas.BlockSet

// T576
/** T576: the blocks that no saved area uses, and their bytes. */
internal class UnusedMaps(val blocks: BlockSet, val bytes: Long) {
    val line: String get() = ""
    val question: String get() = ""
}

/** T576: the [UnusedMaps] in [store]; null for none, or where nobody can say. */
internal fun unusedMaps(store: BlockStore, state: ListState, wants: WantedBlocks, open: Boolean): UnusedMaps? = null
// end T576
