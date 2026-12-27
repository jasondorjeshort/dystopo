package io.github.jasondorjeshort.dystopo.app.areas

import io.github.jasondorjeshort.dystopo.areas.BlockKey
import io.github.jasondorjeshort.dystopo.areas.BlockLayer
import io.github.jasondorjeshort.dystopo.areas.BlockOrigin
import io.github.jasondorjeshort.dystopo.packs.PackBounds
import io.github.jasondorjeshort.dystopo.packs.PackPrecedence
import kotlin.test.Test
import kotlin.test.assertEquals

/** T573a: what the mounted maps save an area ([LoopMaps]); over Mount Rainier. */
class LoopMapsTest {
    private val key = BlockKey(BlockLayer.MAP, 11, 331, 721)
    private val block = PackPrecedence.tileBounds(key.z, key.x, key.y)
    private val middle = (block.minLon + block.maxLon) / 2

    /** A map of the west half of the block, to z13. */
    private class West(private val middle: Double, private val to: Int = 13) : AreaStandings.Maps {
        override var id: Any = Any()
        var asked = 0
        override fun stores(layer: BlockLayer, z: Int, x: Int, y: Int, ground: PackBounds): Boolean {
            asked++
            val t = PackPrecedence.tileBounds(z, x, y)
            // Its part on the ground lies in the map.
            return layer == BlockLayer.MAP && z <= to && (minOf(t.maxLon, ground.maxLon) <= middle || t.minLon >= ground.maxLon || t.maxLon <= ground.minLon)
        }
    }

    private fun ground(from: Double, to: Double) = PackBounds(block.minLon + (block.maxLon - block.minLon) * from, block.minLat, block.minLon + (block.maxLon - block.minLon) * to, block.maxLat)
    private fun depths(maps: AreaStandings.Maps?, vararg grounds: PackBounds, of: BlockKey = key): List<Int?> = LoopMaps({ maps }, { grounds.toList() }).copies(of).map { it.depth }

    @Test
    fun aBlockAtAMapsRimIsFetched() {
        val west = ground(0.1, 0.4)
        val both = ground(0.1, 0.9)
        assertEquals(listOf(13), depths(West(middle), west), "all of the area's part lies in the map")
        assertEquals(emptyList(), depths(West(middle), both), "half of it does not")
        assertEquals(emptyList(), depths(West(middle), west, both), "one area needs the rest")
        assertEquals(emptyList(), depths(West(middle), west, of = key.copy(layer = BlockLayer.ELEVATION)))
        assertEquals(emptyList(), depths(null, west))
        assertEquals(emptyList(), depths(West(middle)), "no area is near")
        assertEquals(BlockOrigin.PACK, LoopMaps({ West(middle) }, { listOf(west) }).copies(key).single().origin)
    }

    /** It looks once, until the maps or the areas are others. */
    @Test
    fun whatItFoundIsKept() {
        val maps = West(middle)
        var grounds = listOf(ground(0.1, 0.4))
        val m = LoopMaps({ maps }, { grounds })
        m.copies(key)
        val n = maps.asked
        assertEquals(listOf(13), m.copies(key).map { it.depth })
        assertEquals(n, maps.asked)
        grounds = listOf(ground(0.1, 0.9))
        assertEquals(emptyList(), m.copies(key))
        grounds = listOf(ground(0.1, 0.4))
        maps.id = Any()
        val k = maps.asked
        assertEquals(listOf(13), m.copies(key).map { it.depth })
        assertEquals(true, maps.asked > k)
    }
}
