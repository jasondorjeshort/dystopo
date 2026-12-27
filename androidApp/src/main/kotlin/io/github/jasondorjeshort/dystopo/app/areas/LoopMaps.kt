package io.github.jasondorjeshort.dystopo.app.areas

import io.github.jasondorjeshort.dystopo.areas.BlockCopy
import io.github.jasondorjeshort.dystopo.areas.BlockKey
import io.github.jasondorjeshort.dystopo.areas.BlockLayer
import io.github.jasondorjeshort.dystopo.areas.BlockOrigin
import io.github.jasondorjeshort.dystopo.packs.PackBounds
import io.github.jasondorjeshort.dystopo.packs.PackPrecedence
import java.util.concurrent.ConcurrentHashMap

/**
 * T573a: what the mounted maps have of a block, for the loop: the depth to which they answer every tile of it on the ground of every area
 * that reaches it, or lies within a block of it, as the maps' own rule has it (`HeldTiles.mapStores`): the tile whole, or as much of it as lies on
 * that ground; a tile beside the ground must be whole. So a block at the edge of a map is fetched if the map cuts any tile of it that an area needs,
 * or one beside the area. T611: the elevation squares under a z11 square lie up to three from the area that asks for it; the map answers those that
 * it has whole. [open]: the maps; null without any; [grounds]: the bounds of the areas that may do with a map (not a roads row: a map has no roads
 * for long routes, so a square of the map's far from every area is none that a map answers).
 *
 * What it found is kept until the maps or the areas are others: the loop asks for each block many times.
 */
internal class LoopMaps(private val open: () -> AreaStandings.Maps?, private val grounds: () -> List<PackBounds>) {
    private class Known(val from: Any, val at: ConcurrentHashMap<BlockKey, List<BlockCopy>> = ConcurrentHashMap())

    @Volatile private var known: Known? = null

    fun copies(key: BlockKey): List<BlockCopy> {
        val maps = open() ?: return emptyList()
        val all = grounds()
        val from = maps.id to all
        val k = known?.takeIf { it.from == from } ?: Known(from).also { known = it }
        return k.at.getOrPut(key) { look(maps, all, key) }
    }

    private fun look(maps: AreaStandings.Maps, all: List<PackBounds>, key: BlockKey): List<BlockCopy> {
        val block = PackPrecedence.tileBounds(key.z, key.x, key.y)
        val w = block.maxLon - block.minLon
        val h = block.maxLat - block.minLat
        // Beyond an area's edge lies its margin: at most a block further.
        val near = all.filter { it.touches(block) }.ifEmpty { all.filter { it.touches(PackBounds(block.minLon - w, block.minLat - h, block.maxLon + w, block.maxLat + h)) } }
            .ifEmpty { if (key.layer == BlockLayer.ELEVATION && all.isNotEmpty()) listOf(block) else return emptyList() } // T611: whole, or not at all
        var depth: Int? = null
        for (z in key.z..key.deepest) {
            val n = z - key.z
            val side = 1 shl n
            if (!(0 until side * side).all { i -> near.all { maps.stores(key.layer, z, (key.x shl n) + i % side, (key.y shl n) + i / side, it) } }) break
            depth = z
        }
        return listOfNotNull(depth?.let { BlockCopy(Reconciler.HOST, Reconciler.HOST, it, 0, origin = BlockOrigin.PACK) })
    }
}
