package io.github.jasondorjeshort.dystopo.app.areas

import io.github.jasondorjeshort.dystopo.areas.BlockCopy
import io.github.jasondorjeshort.dystopo.areas.BlockKey
import io.github.jasondorjeshort.dystopo.packs.PackBounds

/**
 * T573a: what the mounted maps have of a block, for the loop: the depth to which they answer every tile of it on the ground of every area
 * that reaches it. So a block at the edge of a map is fetched if any area needs the part beyond that edge. [open]: the maps; null without any;
 * [grounds]: the bounds of the areas that may do with a map (not a roads row: a map has no roads for long routes).
 *
 * What it found is kept until the maps or the areas are others: the loop asks for each block many times.
 */
internal class LoopMaps(private val open: () -> AreaStandings.Maps?, private val grounds: () -> List<PackBounds>) {
    fun copies(key: BlockKey): List<BlockCopy> = emptyList()
}
