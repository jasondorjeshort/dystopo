package io.github.jasondorjeshort.dystopo.areas

import io.github.jasondorjeshort.dystopo.mvt.Geometry
import io.github.jasondorjeshort.dystopo.mvt.VectorTile
import io.github.jasondorjeshort.dystopo.tiles.ArgbImage
import io.github.jasondorjeshort.dystopo.tiles.ContourTileOptions
import io.github.jasondorjeshort.dystopo.tiles.ContourTiles
import io.github.jasondorjeshort.dystopo.tiles.DemPyramid
import io.github.jasondorjeshort.dystopo.tiles.ElevationImageDecoder
import io.github.jasondorjeshort.dystopo.tiles.HillshadeMode
import io.github.jasondorjeshort.dystopo.tiles.ShadeOptions
import io.github.jasondorjeshort.dystopo.tiles.ShadeTiles
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * T573a: why one z15 tile of margin is enough ([Blocks.wanted]). Contours, shade and cliff ticks look past the edge of a tile; over an
 * area's own ground they must be made from the elevation the area holds as they would be from all the elevation there is.
 */
class OwnTerrainTest {
    /** Sloping ground, a little higher in every deeper zoom, so a value says which level it was read from. */
    private object Slope : ElevationImageDecoder {
        private const val U0 = 0.1617
        private const val V0 = 0.3522

        override fun elevations(bytes: ByteArray, width: Int, height: Int): FloatArray {
            val (z, x, y) = bytes.decodeToString().split("/").map { it.toInt() }
            val world = width.toDouble() * (1 shl z)
            return FloatArray(width * height) { i ->
                val u = (x.toDouble() * width + i % width + 0.5) / world
                val v = (y.toDouble() * height + i / width + 0.5) / world
                (3.2e6 * (u - U0) + 1.1e6 * (v - V0) + 500.0 + 0.37 * z).toFloat()
            }
        }

        override fun decode(bytes: ByteArray): ArgbImage = throw UnsupportedOperationException("elevations only")
    }

    private fun pyramid(top: Int, depth: Int, has: (z: Int, x: Int, y: Int) -> Boolean) =
        DemPyramid(top, depth, Slope) { z, x, y -> if (has(z, x, y)) "$z/$x/$y".encodeToByteArray() else null }

    /** The elevation that [set] holds. */
    private fun of(set: BlockSet, top: Int, depth: Int) = pyramid(top, depth) { z, x, y -> BlockKey.of(BlockLayer.ELEVATION, z, x, y)?.let { set.has(it, z) } ?: false }

    /** Around Rainier (public), small: its edge is what counts. */
    private fun area(r: Random): AreaOfInterest = RandomAreas.point(r).let { p ->
        when (r.nextInt(3)) {
            0 -> AreaOfInterest.around(p, 500.0 + r.nextDouble() * 2_000)
            1 -> AreaOfInterest(AreaShape.Box(p.lon, p.lat, p.lon + 0.01 + r.nextDouble() * 0.04, p.lat + 0.01 + r.nextDouble() * 0.03), 8, 15)
            else -> AreaOfInterest(AreaShape.Corridor(listOf(p, AreaPoint(p.lat + 0.03, p.lon + 0.05)), 300.0), 8, 15)
        }
    }

    /** The own z15 tiles of [area] over which [held] gives another ground than [all] does, at the zooms contours, shade and ticks read. */
    private fun faults(area: AreaOfInterest, held: DemPyramid, all: DemPyramid, r: Random): List<String> {
        val own = TileCover.of(area, 15)
        val edge = own.tiles().filter { (x, y) -> (-1..1).any { dy -> (-1..1).any { dx -> !own.contains(x + dx, y + dy) } } }.shuffled(r).take(20)
        val out = ArrayList<String>()
        for ((x, y) in edge) for (s in 7..min(15, all.maxZoom + 1)) {
            val side = 256.0 / (1 shl (15 - s)) // cells across the tile
            // Every cell whose square of four centres lies partly over the tile: a line crosses the ground between those. The ticks look 3 cells to the side.
            val more = if (s >= 12) 3 else 0
            fun from(t: Int) = floor(t * side - 0.5).toInt() - more
            fun to(t: Int) = ceil((t + 1) * side - 0.5).toInt() + more
            val (w, h) = (to(x) - from(x) + 1) to (to(y) - from(y) + 1)
            val a = held.window(s, from(x), from(y), w, h).values
            val b = all.window(s, from(x), from(y), w, h).values
            if (b.any { it.isNaN() } || !a.contentEquals(b)) out += "z$s over 15/$x/$y"
        }
        return out
    }

    @Test
    fun theGroundOfAnAreaIsMadeOfItsOwnElevation() {
        var bare = 0
        RandomAreas.property(8) { r ->
            val shape = area(r)
            for (d in AreaDetail.MAPS) {
                val area = shape.at(d)
                val top = if (r.nextBoolean()) Blocks.TRUNK_TOP else Blocks.ELEVATION_TOP
                val all = pyramid(top, area.demTop) { _, _, _ -> true }
                assertEquals(emptyList(), faults(area, of(Blocks.wanted(listOf(AreaAsk.of(area)), top), top, area.demTop), all, r), "$d of $area")
                // Without the margin it is not so.
                val own = TileCover.of(area, 15)
                val roots = own.ancestors(2)
                bare += faults(area, pyramid(top, area.demTop) { z, x, y -> if (z > 13) roots.contains(x shr (z - 13), y shr (z - 13)) else own.ancestors(15 - z).contains(x, y) }, all, r).size
            }
        }
        assertTrue(bare > 0)
    }

    /** No tile that the shape touches is left out for what lacks beside it: over the area's own ground it has every line, and its shade. */
    @Test
    fun aTileTheShapeTouchesHasItsLinesAndItsShade() {
        var lines = 0
        var shaded = 0
        RandomAreas.property(4) { r ->
            val shape = area(r)
            for (d in AreaDetail.MAPS) {
                val area = shape.at(d)
                val held = of(Blocks.wanted(listOf(AreaAsk.of(area))), Blocks.TRUNK_TOP, area.demTop)
                val all = pyramid(Blocks.TRUNK_TOP, area.demTop) { _, _, _ -> true }
                val own = TileCover.of(area, 15)
                // As the phone reads its sources, and as it reads a map.
                val options = ContourTileOptions(sampleAtDemZoom = area.demTop.takeIf { r.nextBoolean() })
                for (z in 8..16) for ((x, y) in if (z <= 15) TileCover.of(area, z).tiles().shuffled(r).take(2) else own.tiles().shuffled(r).take(2).map { (u, v) -> 2 * u + r.nextInt(2) to 2 * v + r.nextInt(2) }) {
                    val made = ContourTiles.generate(held, z, x, y, options)
                    val plan = ContourTiles.plan(z, x, y, options)
                    val grid = ContourTiles.sample(all, plan)
                    val drawn = VectorTile.decode(made.bytes).layer("contours")!!.features
                    // The own z15 tiles in it, or the one it lies in.
                    val step = if (z <= 15) 1.0 / (1 shl (15 - z)) else 2.0
                    val overs = if (z > 15) listOf((x shr (z - 15)) to (y shr (z - 15))) else own.tiles().filter { (u, v) -> u shr (15 - z) == x && v shr (15 - z) == y }.shuffled(r).take(12)
                    for ((u, v) in overs) {
                        // Its square, in parts of the tile.
                        val x0 = max(0.0, u * step - x)
                        val y0 = max(0.0, v * step - y)
                        val x1 = min(1.0, (u + 1) * step - x)
                        val y1 = min(1.0, (v + 1) * step - y)
                        // The heights of the cells whose centres lie in it: each level between them crosses it.
                        fun cells(from: Double, to: Double) = ceil(from * plan.gridTileSize - 0.5).toInt() + plan.halo..floor(to * plan.gridTileSize - 0.5).toInt() + plan.halo
                        var low = Float.MAX_VALUE
                        var high = -Float.MAX_VALUE
                        for (j in cells(y0, y1)) for (i in cells(x0, x1)) grid.values[j * plan.windowSize + i].let { low = min(low, it); high = max(high, it) }
                        val feet = made.spec.interval
                        for (k in ceil(low / 0.3048 / feet + 0.01).toInt()..floor(high / 0.3048 / feet - 0.01).toInt()) {
                            val at = drawn.filter { it.properties.getValue("ele").asDouble() == k * feet }.flatMap { (it.geometry as Geometry.Lines).lines }
                            assertTrue(
                                at.any { l -> l.zipWithNext().any { (a, b) -> TileCover.rectSegmentDistance(x0 * 4096, y0 * 4096, x1 * 4096, y1 * 4096, a.x.toDouble(), a.y.toDouble(), b.x.toDouble(), b.y.toDouble()) <= 6.0 } },
                                "$d, $z/$x/$y: no line at ${k * feet} ft over 15/$u/$v of $area",
                            )
                            lines++
                        }
                    }
                    val light = ShadeOptions(HillshadeMode.entries.first { it != HillshadeMode.OFF })
                    val mine = ShadeTiles.generate(held, z, x, y, light)
                    val full = ShadeTiles.generate(all, z, x, y, light)
                    for ((u, v) in overs) {
                        val i = ((max(0.0, u * step - x) + min(1.0, (u + 1) * step - x)) / 2 * full.size).toInt()
                        val j = ((max(0.0, v * step - y) + min(1.0, (v + 1) * step - y)) / 2 * full.size).toInt()
                        if (full.argb[j * full.size + i] == 0) continue
                        assertTrue(mine.argb[j * full.size + i] != 0, "$d, $z/$x/$y: no shade over 15/$u/$v of $area")
                        shaded++
                    }
                }
            }
        }
        assertTrue(lines > 100 && shaded > 100, "$lines lines, $shaded points shaded")
    }
}
