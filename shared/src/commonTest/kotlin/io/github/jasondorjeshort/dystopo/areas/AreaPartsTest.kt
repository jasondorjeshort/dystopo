package io.github.jasondorjeshort.dystopo.areas

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** T417 (ADR 0074): a large area cut into parts for the public vector source's cap ([AreaParts]). */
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
}
