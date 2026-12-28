package io.github.jasondorjeshort.dystopo.app.areas

import io.github.jasondorjeshort.dystopo.app.HeldTiles
import io.github.jasondorjeshort.dystopo.areas.AreaAsk
import io.github.jasondorjeshort.dystopo.areas.AreaOfInterest
import io.github.jasondorjeshort.dystopo.areas.AreaPoint
import io.github.jasondorjeshort.dystopo.areas.AreaShape
import io.github.jasondorjeshort.dystopo.areas.BlockKey
import io.github.jasondorjeshort.dystopo.areas.BlockLayer
import io.github.jasondorjeshort.dystopo.areas.BlockOrigin
import io.github.jasondorjeshort.dystopo.areas.BlockPlan
import io.github.jasondorjeshort.dystopo.areas.BlockSet
import io.github.jasondorjeshort.dystopo.areas.BlockTiles
import io.github.jasondorjeshort.dystopo.areas.Blocks
import io.github.jasondorjeshort.dystopo.areas.OwnGround
import io.github.jasondorjeshort.dystopo.packs.Holdings
import io.github.jasondorjeshort.dystopo.packs.PackBounds
import io.github.jasondorjeshort.dystopo.packs.PackCoverage
import io.github.jasondorjeshort.dystopo.packs.PackPrecedence
import io.github.jasondorjeshort.dystopo.packs.VectorProfile
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** T573a: what the mounted maps save an area ([LoopMaps]), by the rule that the app asks them by ([MountedMaps], [HeldTiles.mapStores]); over Mount Rainier. */
class LoopMapsTest {
    private val key = BlockKey(BlockLayer.MAP, 11, 331, 721)
    private val block = PackPrecedence.tileBounds(key.z, key.x, key.y)

    /** A map of [box] to zoom [to], its elevation from z8; [elevation] false: it has none. */
    private fun map(box: PackBounds, to: Int = 14, elevation: Boolean = true, id: Any = "m"): AreaStandings.Maps {
        val m = Holdings.Holding("m", Holdings.Kind.MAP, Holdings.Stored(0, to, box), if (elevation) Holdings.Stored(8, to, box) else null, VectorProfile.OPENMAPTILES)
        return MountedMaps(HeldTiles(listOf(m), { emptyList() }, { null }, { _, _ -> null }, true), id, listOfNotNull(BlockLayer.MAP to box, if (elevation) BlockLayer.ELEVATION to box else null))
    }

    private fun part(from: Double, to: Double) = PackBounds(block.minLon + (block.maxLon - block.minLon) * from, block.minLat, block.minLon + (block.maxLon - block.minLon) * to, block.maxLat)
    private fun depths(maps: AreaStandings.Maps?, vararg grounds: PackBounds, of: BlockKey = key): List<Int?> = LoopMaps({ maps }, { grounds.toList() }).copies(of).map { it.depth }

    /** ADR 0089 item 3: a block is asked for whole, also where the area itself ends inside the map, so that a route does not end at the map's box. */
    @Test
    fun aBlockAtAMapsRimIsFetched() {
        val west = part(0.1, 0.4)
        val both = part(0.1, 0.9)
        assertEquals(listOf(13), depths(map(part(-0.1, 1.1), 13), west), "the map has the whole block")
        assertEquals(listOf(13), depths(map(part(-0.1, 1.1), 13), west, both))
        val half = map(part(-0.1, 0.5), 13)
        assertEquals(listOf(11), depths(half, west), "it has the area's part of the wide tile, and no tile of the east half")
        assertEquals(emptyList(), depths(half, both), "the area leaves the map")
        assertEquals(emptyList(), depths(half, west, both), "one area needs the rest")
        assertEquals(emptyList(), depths(map(part(-0.1, 1.1), 13, elevation = false), west, of = key.copy(layer = BlockLayer.ELEVATION)))
        assertEquals(emptyList(), depths(null, west))
        assertEquals(emptyList(), depths(map(part(-0.1, 1.1))), "no area at all")
        assertEquals(BlockOrigin.PACK, LoopMaps({ map(part(-0.1, 1.1)) }, { listOf(west) }).copies(key).single().origin)
    }

    /** It looks once, until the maps or the areas are others. */
    @Test
    fun whatItFoundIsKept() {
        val real = map(part(-0.1, 1.1), 13)
        val maps = object : AreaStandings.Maps {
            override var id: Any = Any()
            var asked = 0
            override fun stores(layer: BlockLayer, z: Int, x: Int, y: Int, ground: PackBounds): Boolean = real.stores(layer, z, x, y, ground).also { asked++ }
        }
        var grounds = listOf(part(0.1, 0.4))
        val m = LoopMaps({ maps }, { grounds })
        m.copies(key)
        val n = maps.asked
        assertEquals(listOf(13), m.copies(key).map { it.depth })
        assertEquals(n, maps.asked)
        grounds = listOf(part(0.1, 1.9)) // it leaves the map, but not in a tile of this block
        assertEquals(listOf(13), m.copies(key).map { it.depth })
        assertTrue(maps.asked > n)
        maps.id = Any()
        val k = maps.asked
        assertEquals(listOf(13), m.copies(key).map { it.depth })
        assertTrue(maps.asked > k)
    }

    // T611
    private val box = PackBounds(-121.95, 46.68, -121.45, 46.98)

    private fun area(shape: AreaShape, map: Int, elevation: Int) = AreaOfInterest(shape, 8, maxOf(map, elevation), "T611", demMaxZoom = elevation.takeIf { it < map })
    private fun circle(lat: Double, lon: Double) = AreaShape.Corridor(listOf(AreaPoint(lat, lon)), 5000.0)
    private fun wanted(a: AreaOfInterest): BlockSet = Blocks.wanted(listOf(AreaAsk.of(a)), Blocks.ELEVATION_TOP)

    private fun loop(a: AreaOfInterest) = LoopMaps({ map(box) }, { listOf(a.bounds) })
    private fun LoopMaps.meets(k: BlockKey, depth: Int) = copies(k).any { it.completeTo(depth) }

    /**
     * The sweep's circles on the Rainier map. A reaches the block 11/330/721, which the map's box cuts; the elevation under the block beside that one
     * lies up to two squares from the circle, and there the map has all sixteen. The blocks of S lie whole in the box: only z6 and z7, which no map has, are left.
     */
    @Test
    fun whatTwoCirclesOnTheMapStillAskFor() {
        fun asked(a: AreaOfInterest) = loop(a).let { m -> wanted(a).walk().filter { (k, d) -> !m.meets(k, d) }.toList() }
        fun tiles(of: List<Pair<BlockKey, Int>>) = of.sumOf { (k, d) -> BlockTiles.whole(k, d).count }
        val a = area(circle(46.853, -121.76), 13, 13)
        val s = area(circle(46.860, -121.640), 13, 13)
        assertEquals(listOf(92, 96), listOf(a, s).map { tiles(wanted(it).walk().toList()) })
        assertEquals(emptyList(), asked(a).filter { (k, _) -> k.layer == BlockLayer.ELEVATION && k.z == 13 && k.x == 1321 }, "the map has them whole")
        assertEquals(29, tiles(asked(a)))
        assertEquals(listOf(6, 7), asked(s).map { it.first.z })
        assertTrue(asked(s).all { it.first.layer == BlockLayer.ELEVATION })
    }

    /** Whatever the shape and wherever it lies: an area asks for nothing that the map has whole, and is met by nothing that the map lacks. */
    @Test
    fun anAreaAsksForWhatTheMapLacksAndForNoMore() {
        val shapes = LinkedHashMap<String, AreaShape>()
        for ((where, lon) in listOf("inside" to -121.70, "at the rim" to -121.90, "across" to -121.95, "beside" to -122.03, "one block off" to -122.20)) {
            shapes["circle $where"] = circle(46.853, lon)
            shapes["rectangle $where"] = AreaShape.Box(lon - 0.05, 46.80, lon + 0.05, 46.88)
            shapes["corridor $where"] = AreaShape.Corridor(listOf(AreaPoint(46.78, lon - 0.04), AreaPoint(46.84, lon), AreaPoint(46.90, lon + 0.03)), 800.0)
        }
        var far = 0
        for ((what, shape) in shapes) for ((map, elevation) in listOf(12 to 12, 13 to 13, 14 to 13, 14 to 14, 14 to 15)) {
            val a = area(shape, map, elevation)
            val own = wanted(a)
            val loop = loop(a)
            val ground = OwnGround(a)
            var unmet = 0
            var lacking = 0
            for ((k, depth) in own.walk()) {
                val at = "$what, z$map and z$elevation: $k to z$depth"
                val whole = ArrayList<Boolean>()
                BlockTiles.forEach(k, depth) { z, x, y ->
                    whole += z in (if (k.layer == BlockLayer.MAP) 0 else 8)..14 && PackPrecedence.contains(PackCoverage("m", 0, 14, box), z, x, y, Holdings.Role.of(k.layer).zooms)
                }
                val met = loop.meets(k, depth)
                if (whole.all { it }) {
                    assertTrue(met, "$at: the map has it whole")
                    if (!a.bounds.touches(PackPrecedence.tileBounds(k.z, k.x, k.y))) far++
                }
                if (!met) {
                    unmet++
                    if (ground.tiles(k, depth).count > 0) lacking++
                    continue
                }
                var i = 0
                BlockTiles.forEach(k, depth) { z, x, y ->
                    val t = PackPrecedence.tileBounds(z, x, y)
                    val g = a.bounds
                    val part = g.touches(t) && maxOf(g.minLon, t.minLon) >= box.minLon && minOf(g.maxLon, t.maxLon) <= box.maxLon && maxOf(g.minLat, t.minLat) >= box.minLat && minOf(g.maxLat, t.maxLat) <= box.maxLat
                    assertTrue(whole[i++] || part && z <= 14, "$at: $z/$x/$y is not all in the map")
                }
            }
            // The row counts by the same copies: whole only where the loop asks for nothing of the area's own ground.
            val plan = BlockPlan(own, 1L, 1_000L, copies = loop::copies, offer = { null })
            val s = AreaStanding.of(own, plan, { _, _ -> 0 }, { false }, { ground.tiles(it.key, it.depth) }, { true }, speaks = true)
            assertEquals(listOf(lacking, unmet - lacking, lacking == 0), listOf(s.lacking, s.edges, s.share == 1.0), what)
        }
        assertTrue(far > 0, "squares off the areas are among them")
    }

    /** A map has no roads for long routes: a roads row's z7 tile far from every area is not met by one. */
    @Test
    fun aMapMeetsNoRoadsRowFarFromTheAreas() {
        val wide = map(PackBounds(-130.0, 35.0, -90.0, 52.0))
        val rainier = PackBounds(-121.80, 46.80, -121.70, 46.90)
        assertEquals(emptyList(), depths(wide, rainier, of = BlockKey(BlockLayer.MAP, 7, 28, 45)))
        assertEquals(emptyList(), depths(wide, of = BlockKey(BlockLayer.ELEVATION, 13, 1321, 2885)), "without an area nothing is met")
    }
    // end T611
}
