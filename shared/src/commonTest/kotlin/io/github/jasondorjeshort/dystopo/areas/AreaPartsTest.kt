package io.github.jasondorjeshort.dystopo.areas

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * T417 (ADR 0074): a large area cut into parts for the public vector source's cap ([AreaParts]). T461 (the want's
 * specification §8): the cap asked of the act's fetch, the parts the area's own, a held part lacking nothing.
 */
class AreaPartsTest {
    /** A ring around Rainier (public), [halfDeg] degrees each way, at [maxZoom] (elevation to [demMaxZoom]). */
    private fun manifest(halfDeg: Double, maxZoom: Int = 14, demMaxZoom: Int? = null, minZoom: Int = 8): AreaManifest {
        val lat = 46.853
        val lon = -121.76
        val area = AreaOfInterest(
            AreaShape.Polygon(listOf(listOf(AreaPoint(lat - halfDeg, lon - halfDeg), AreaPoint(lat - halfDeg, lon + halfDeg), AreaPoint(lat + halfDeg * 0.7, lon + halfDeg * 0.4), AreaPoint(lat + halfDeg, lon - halfDeg)))),
            minZoom, maxZoom, "rainier", demMaxZoom,
        )
        return AreaManifest(area.id, "rainier", area, AreaManifest.STATUS_READY, AreaManifest.tileItems(area, area.demZooms(), area.osmZooms()))
    }

    private fun AreaOfInterest.demZooms(): IntRange = minZoom..demTop

    @Test
    fun withinTheCapIsOnePart() {
        val m = manifest(0.1)
        assertFalse(AreaParts.needed(m))
        val p = AreaParts.of(m)
        assertEquals(1, p.count)
        assertEquals(m.json(), p.manifest(m, 0).json())
        assertEquals(0, p.partOf(14, 2700, 5700))
    }

    @Test
    fun eachPartIsWithinTheCapAndTheyCoverTheWholeOnce() {
        val m = manifest(0.6, demMaxZoom = 10)
        assertTrue(AreaParts.needed(m), "${m.vectorTileCount} vector tiles")
        val p = AreaParts.of(m)
        assertTrue(p.count >= 3, "${m.vectorTileCount} vector tiles in ${p.count} parts")
        val parts = (0 until p.count).map { p.manifest(m, it) }
        for ((k, part) in parts.withIndex()) {
            assertTrue(part.vectorTileCount <= AreaParts.PART_TILES, "part $k: ${part.vectorTileCount} tiles")
            assertTrue(part.vectorBytes <= AreaParts.PART_BYTES, "part $k: ${part.vectorBytes} bytes")
            assertTrue(part.vectorTileCount > 0, "part $k has vector tiles")
            assertEquals(p.tiles(k), part.vectorTileCount)
            assertFalse(AreaLimit.overDirectCap(part.vectorTileCount.toLong()))
        }
        // The union is the whole and no tile is in two parts: per route and zoom, every tile in exactly one part, the one partOf names.
        for (item in m.items.filterIsInstance<TilesItem>()) for ((z, set) in item.tiles) {
            val sets = parts.map { it.tiles(item.route)?.tiles?.get(z) }
            assertEquals(set.size, sets.sumOf { it?.size ?: 0 }, "${item.route} z$z")
            for ((x, y) in set.tiles()) {
                val holders = sets.indices.filter { sets[it]?.contains(x, y) == true }
                assertEquals(listOf(p.partOf(z, x, y)), holders, "${item.route} $z/$x/$y")
            }
        }
        assertEquals(m.tileCount, parts.sumOf { it.tileCount })
    }

    @Test
    fun theCutIsStable() {
        val a = AreaParts.of(manifest(0.6))
        val b = AreaParts.of(manifest(0.6))
        assertEquals(a.count, b.count)
        assertEquals(a.json(), b.json())
        for (k in 0 until a.count) assertEquals(a.manifest(manifest(0.6), k).json(), b.manifest(manifest(0.6), k).json())
    }

    @Test
    fun aSmallerLimitGivesMoreRowMajorParts() {
        val m = manifest(0.1, demMaxZoom = 9)
        val p = AreaParts.cut(m, 60, Long.MAX_VALUE)
        assertTrue(p.count > 2, "${m.vectorTileCount} tiles at 60 a part: ${p.count}")
        for (k in 0 until p.count) assertTrue(p.manifest(m, k).vectorTileCount <= 60 || p.rectangles(k).all { it[0] == it[2] }, "part $k")
        // Row-major: the first part holds the range's top-left corner, the last its bottom-right.
        assertEquals(0, p.partOf(p.zoom, p.x0, p.y0))
        assertEquals(p.count - 1, p.partOf(p.zoom, p.x1, p.y1))
        // A deeper elevation tile goes with its ancestor; a shallower one with its top-left descendant.
        assertEquals(p.partOf(p.zoom, p.x1, p.y1), p.partOf(p.zoom + 1, p.x1 * 2 + 1, p.y1 * 2 + 1))
        assertEquals(p.partOf(p.zoom, (p.x0 shr 1) shl 1, (p.y0 shr 1) shl 1), p.partOf(p.zoom - 1, p.x0 shr 1, p.y0 shr 1))
        // Held parts: none, some, all.
        assertFalse(p.held(p.zoom, p.x0, p.y0, 0))
        assertTrue(p.held(p.zoom, p.x0, p.y0, 1))
        assertFalse(p.held(p.zoom, p.x1, p.y1, p.count - 1))
        assertTrue(p.held(p.zoom, p.x1, p.y1, p.count))
    }

    @Test
    fun theBytesEstimateAloneCanSplit() {
        // Low zooms only: few tiles, but 800 kB each by the estimate.
        val m = manifest(4.0, maxZoom = 8, minZoom = 5)
        val p = AreaParts.cut(m, AreaParts.PART_TILES, 2_000_000)
        assertTrue(p.count > 1)
        for (k in 0 until p.count) {
            val part = p.manifest(m, k)
            assertTrue(part.vectorBytes <= 2_000_000 || p.rectangles(k).all { it[0] == it[2] }, "part $k: ${part.vectorBytes}")
        }
    }

    private fun cells(m: AreaManifest) = Cells.ofItems("s", m.items.filterIsInstance<TilesItem>())

    /**
     * T461: over the cap by the difference, with two parts held, the act's parts are the area's own (equal to [AreaParts.of]'s);
     * the held parts lack nothing (zero: saved with no tap), the next lacks all of its own, and the shares partition the fetch,
     * none over the cap. Holding all but the last part brings the act under the cap: one part.
     */
    @Test
    fun overTheCapByTheDifferenceThePartsAreTheAreasOwnAndAHeldPartLacksNothing() {
        val m = manifest(0.9, demMaxZoom = 10)
        val whole = cells(m)
        val p = AreaParts.of(m)
        assertTrue(p.count >= 4, "${m.vectorTileCount} vector tiles in ${p.count} parts")
        val held = Cells.union(cells(p.manifest(m, 0)), cells(p.manifest(m, 1)))
        val fetch = Cells.minus(whole, held)
        assertTrue(AreaParts.neededFor(fetch), "${AreaParts.vectorTiles(fetch)} vector tiles")
        val act = AreaParts.ofAct(m, fetch)
        assertEquals(p.json(), act.json())
        assertTrue(act.lacks(fetch, 0).isEmpty)
        assertEquals(0L, act.lackingTiles(fetch, 0))
        assertEquals(0L, act.lackingTiles(fetch, 1))
        assertEquals(p.tiles(2).toLong(), act.lackingTiles(fetch, 2))
        assertEquals(cells(p.manifest(m, 2)), act.lacks(fetch, 2))
        assertEquals(2, act.firstLacking(fetch))
        assertEquals(2, act.firstLacking(fetch, 1))
        assertEquals(act.count, act.firstLacking(CellSet.EMPTY))
        assertEquals(fetch, Cells.union((0 until act.count).map { act.lacks(fetch, it) }))
        for (k in 0 until act.count) {
            val share = act.lacks(fetch, k)
            assertFalse(AreaParts.neededFor(share), "part $k: ${AreaParts.vectorTiles(share)} tiles")
            assertTrue(AreaParts.vectorTiles(share) <= AreaParts.PART_TILES)
        }
        // A part's edge crosses cells: some cell of the whole is shared by two parts' shares, its mask cut.
        val shares = (0 until act.count).map { act.lacks(whole, it) }
        assertTrue(shares.indices.any { i -> (i + 1 until shares.size).any { j -> shares[i].walk().any { c -> shares[j].mask(c.key) != 0L } } })
        // Under the cap by the difference: one part, all the fetch.
        val rest = Cells.minus(whole, Cells.union((0 until p.count - 1).map { cells(p.manifest(m, it)) }))
        assertFalse(AreaParts.neededFor(rest))
        assertEquals(1, AreaParts.ofAct(m, rest).count)
        assertEquals(rest, AreaParts.ofAct(m, rest).lacks(rest, 0))
        assertEquals(p.tiles(p.count - 1).toLong(), AreaParts.vectorTiles(rest))
    }
}
