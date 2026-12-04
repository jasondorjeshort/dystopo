package io.github.jasondorjeshort.dystopo.areas

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** T443: the cell key, the masks, a cover to cells and back, the union and the two differences, the walk's order. */
class CellsTest {
    private val src = "10.0.2.2_8765"
    private val dem = AreaManifest.ROUTE_DEM
    private val osm = AreaManifest.ROUTE_OSM

    @Test
    fun keyAtTheZ10Boundary() {
        // z9: every tile its own cell, a one-bit mask.
        val k9 = Cells.keyOf(src, osm, 9, 81, 179)
        assertEquals(CellKey(src, osm, 9, 81, 179), k9)
        assertEquals(1, k9.side)
        assertEquals(1L, k9.wholeMask)
        assertEquals(1L, Cells.bit(k9, 81, 179))
        assertEquals(CellKey(src, dem, 9, 81, 179), Cells.keyOf(src, dem, 9, 81, 179))
        // z10: vector 8 by 8, DEM 4 by 4.
        val v10 = Cells.keyOf(src, osm, 10, 163, 359)
        assertEquals(CellKey(src, osm, 10, 20, 44), v10)
        assertEquals(8, v10.side)
        assertEquals(-1L, v10.wholeMask)
        assertEquals(1L shl (7 * 8 + 3), Cells.bit(v10, 163, 359)) // row 359 mod 8 = 7, column 163 mod 8 = 3
        val d10 = Cells.keyOf(src, dem, 10, 163, 359)
        assertEquals(CellKey(src, dem, 10, 40, 89), d10)
        assertEquals(4, d10.side)
        assertEquals(0xFFFFL, d10.wholeMask)
        assertEquals(1L shl (3 * 4 + 3), Cells.bit(d10, 163, 359))
        // Any route other than the DEM counts as vector.
        assertEquals(Cells.VECTOR_SHIFT, Cells.shift("contours-m", 12))
        assertEquals(0, Cells.shift(dem, 0))
    }

    @Test
    fun theVersionIsNotPartOfTheKey() {
        val k = Cells.keyOf(src, dem, 13, 1000, 2000)
        val a = CellRecord(k, "best-v2.aaaa", 1L)
        val b = CellRecord(k, "best-v2.bbbb", 2L)
        assertEquals(a.key, b.key)
        assertFalse(a.id == b.id)
    }

    @Test
    fun masksAtAnAreasEdge() {
        // Tiles x 5..10, y 3..4 at z12 (vector, 8 by 8): cells 0 and 1 of row 0, each partial.
        val t = TileSet(12).apply { addRow(3, 5, 10); addRow(4, 5, 10) }
        val cells = Cells.of(src, osm, t)
        assertEquals(2, cells.size)
        assertEquals(12L, cells.tileCount)
        val left = cells.mask(CellKey(src, osm, 12, 0, 0))
        val right = cells.mask(CellKey(src, osm, 12, 1, 0))
        // Left cell: columns 5..7 of rows 3 and 4.
        assertEquals((0b111L shl (3 * 8 + 5)) or (0b111L shl (4 * 8 + 5)), left)
        // Right cell: columns 0..2 (x 8..10) of rows 3 and 4.
        assertEquals((0b111L shl (3 * 8)) or (0b111L shl (4 * 8)), right)
        cells.forEach { assertFalse(it.whole) }
        // A whole DEM cell inside a larger cover is whole; its neighbours at the edge are not.
        val d = TileSet(13).apply { for (y in 3..8) addRow(y, 3, 8) } // x, y 3..8: cell 1 (4..7) whole
        val dc = Cells.of(src, dem, d)
        assertEquals(9, dc.size)
        assertEquals(0xFFFFL, dc.mask(CellKey(src, dem, 13, 1, 1)))
        assertEquals(1L shl 15, dc.mask(CellKey(src, dem, 13, 0, 0))) // the tile 3,3 alone: row 3, column 3
        assertEquals(1, dc.walk().count { it.whole })
    }

    @Test
    fun aCoverToCellsAndBack() {
        for (seed in 1..30) {
            val r = Random(seed)
            val z = 8 + r.nextInt(8)
            val n = 1 shl z
            val t = TileSet(z)
            repeat(40) {
                val y = r.nextInt(n)
                val x0 = r.nextInt(n)
                t.addRow(y, x0, minOf(n - 1, x0 + r.nextInt(20)))
            }
            for (route in listOf(dem, osm)) {
                val cells = Cells.of(src, route, t)
                assertEquals(t.size.toLong(), cells.tileCount, "seed $seed $route")
                assertEquals(t.rows(), cells.tiles(src, route, z).rows(), "seed $seed $route")
                for ((x, y) in t.tiles().take(50)) assertTrue(cells.containsTile(src, route, z, x, y))
            }
        }
    }

    @Test
    fun anAreasCoverIncludesTilesBelowZ10AsTheirOwnCells() {
        val area = AreaOfInterest(AreaShape.Box(-121.86, 46.78, -121.66, 46.93), 6, 12)
        val items = AreaManifest.tileItems(area, 6..12, 8..12)
        val cells = Cells.ofItems(src, items)
        for (item in items) for ((z, t) in item.tiles) {
            assertEquals(t.rows(), cells.tiles(src, item.route, z).rows())
            if (z < Cells.MIN_CELL_ZOOM) assertEquals(t.size, cells.walk().count { it.key.z == z && it.key.route == item.route })
        }
        assertEquals(items.sumOf { it.count.toLong() }, cells.tileCount)
    }

    @Test
    fun unionAndBothDifferences() {
        val a = TileSet(12).apply { addRow(10, 0, 9); addRow(11, 0, 9) }
        val b = TileSet(12).apply { addRow(11, 5, 14); addRow(12, 5, 14) }
        val low = TileSet(8).apply { add(40, 89) } // below z10, its own cell
        val wanted = Cells.union(Cells.of(src, osm, a), Cells.of(src, osm, low))
        val held = Cells.union(Cells.of(src, osm, b), Cells.of(src, dem, a))
        val u = Cells.union(wanted, held)
        val expectU = TileSet(12).apply { addRow(10, 0, 9); addRow(11, 0, 14); addRow(12, 5, 14) }
        assertEquals(expectU.rows(), u.tiles(src, osm, 12).rows())
        assertEquals(a.rows(), u.tiles(src, dem, 12).rows()) // another route stays its own
        assertTrue(u.containsTile(src, osm, 8, 40, 89))
        assertEquals(expectU.size + a.size + 1L, u.tileCount)

        val fetch = Cells.minus(wanted, held) // wanted minus held
        val expectFetch = TileSet(12).apply { addRow(10, 0, 9); addRow(11, 0, 4) }
        assertEquals(expectFetch.rows(), fetch.tiles(src, osm, 12).rows())
        assertTrue(fetch.containsTile(src, osm, 8, 40, 89))
        assertTrue(fetch.tiles(src, dem, 12).size == 0)

        val release = Cells.minus(held, wanted) // held minus wanted
        val expectRelease = TileSet(12).apply { addRow(11, 10, 14); addRow(12, 5, 14) }
        assertEquals(expectRelease.rows(), release.tiles(src, osm, 12).rows())
        assertEquals(a.rows(), release.tiles(src, dem, 12).rows())
        assertFalse(release.containsTile(src, osm, 8, 40, 89))

        // The algebra's laws on random sets: |A u B| = |A| + |B - A|; (A - B) and (B - A) and the intersection partition the union.
        for (seed in 1..20) {
            val r = Random(seed)
            fun rand(): CellSet {
                val b2 = CellSet.Builder()
                for (route in listOf(dem, osm)) for (z in listOf(9, 11)) {
                    val t = TileSet(z)
                    repeat(30) { val y = r.nextInt(64); val x = r.nextInt(64); t.addRow(y, x, x + r.nextInt(6)) }
                    b2.add(src, route, t)
                }
                return b2.build()
            }
            val x = rand()
            val y = rand()
            val xy = Cells.union(x, y)
            assertEquals(xy, Cells.union(y, x))
            assertEquals(xy.tileCount, x.tileCount + Cells.minus(y, x).tileCount)
            assertEquals(CellSet.EMPTY, Cells.minus(x, xy))
            assertEquals(x, Cells.union(x, x))
            val inter = Cells.minus(x, Cells.minus(x, y))
            assertEquals(xy, Cells.union(Cells.minus(x, y), Cells.minus(y, x), inter))
            assertEquals(xy.tileCount, Cells.minus(x, y).tileCount + Cells.minus(y, x).tileCount + inter.tileCount)
        }
    }

    @Test
    fun theWalkIsShallowFirstThenOneSpatialOrder() {
        val area = AreaOfInterest(AreaShape.Box(6.78, 45.8, 6.95, 45.93), 8, 14)
        val cells = Cells.ofItems(src, AreaManifest.tileItems(area, 6..14, 8..14))
        val keys = cells.walk().map { it.key }.toList()
        assertEquals(keys.sortedWith(Cells.ORDER), keys)
        assertEquals(keys.map { it.z }.sorted(), keys.map { it.z }) // shallow zooms first
        // Within a zoom and route, rows top to bottom, each left to right; the position is one number.
        for ((_, g) in keys.groupBy { it.z to it.route }) {
            val pos = g.map { Cells.position(it.cx, it.cy) }
            assertEquals(pos.sorted(), pos)
            for (k in g) {
                val p = Cells.position(k.cx, k.cy)
                assertEquals(k.cx, Cells.cxOf(p))
                assertEquals(k.cy, Cells.cyOf(p))
            }
        }
        // The same cells built in another order walk the same.
        val shuffled = CellSet.Builder().apply { cells.walk().toList().shuffled(Random(3)).forEach { add(it) } }.build()
        assertEquals(keys, shuffled.walk().map { it.key }.toList())
    }
}
