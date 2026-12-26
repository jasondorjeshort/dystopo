package io.github.jasondorjeshort.dystopo.areas

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * T369: the public vector source's cap on one download, 3,000 vector tiles and 50 MB ([AreaLimit]). T461 (the want's
 * specification §8): an act is over it by its fetch, not by the whole want.
 */
class DirectCapTest {
    @Test
    fun threeThousandVectorTilesIsTheLastAllowed() {
        assertFalse(AreaLimit.overDirectCap(2_999))
        assertFalse(AreaLimit.overDirectCap(3_000))
        assertTrue(AreaLimit.overDirectCap(3_001))
    }

    @Test
    fun fiftyMegabytesStopsTheDownload() {
        assertFalse(AreaLimit.directBytesReached(49_999_999))
        assertTrue(AreaLimit.directBytesReached(50_000_000))
        assertTrue(AreaLimit.directBytesReached(50_000_001))
        // Room for the six tiles on their way: with 200 kB tiles it stops at 48.8 MB fetched, so the last six land under 50 MB.
        assertFalse(AreaLimit.directBytesReached(48_700_000, 200_000, 6))
        assertTrue(AreaLimit.directBytesReached(48_800_000, 200_000, 6))
    }

    /** T573b: what a tap is good for is spent by the tiles or by their size, whichever is sooner. */
    @Test
    fun aFetchTakesSoManyTaps() {
        fun taps(tiles: Long, bytes: Long) = AreaLimit.taps(tiles, bytes).let { it.count to it.byBytes }
        assertEquals(0 to false, taps(0, 0))
        assertEquals(1 to false, taps(1, 20_000))
        assertEquals(1 to false, taps(3_000, 50_000_000))
        assertEquals(2 to false, taps(3_001, 50_000_000))
        assertEquals(2 to true, taps(3_000, 50_000_001))
        assertEquals(3 to false, taps(6_042, 140_000_000), "both say three: the tiles")
        assertEquals(4 to true, taps(6_042, 160_000_000))
    }

    @Test
    fun theManifestCountsItsVectorTilesApart() {
        // Rainier's public box (areas.json), elevation z8 to z15 and vector z8 to z14: only the vector tiles are the cap's.
        val area = AreaOfInterest(
            AreaShape.Polygon(listOf(listOf(AreaPoint(46.78, -121.86), AreaPoint(46.78, -121.66), AreaPoint(46.93, -121.66), AreaPoint(46.93, -121.86)))),
            8, 15, "rainier",
        )
        val items = AreaManifest.tileItems(area, 8..15, 8..14)
        val m = AreaManifest(area.id, "rainier", area, AreaManifest.STATUS_READY, items)
        val osm = items.single { it.route == AreaManifest.ROUTE_OSM }
        assertEquals(osm.count, m.vectorTileCount)
        assertEquals(osm.bytes, m.vectorBytes)
        assertTrue(m.vectorTileCount < m.tileCount, "the elevation tiles are not counted")
        assertFalse(AreaLimit.overDirectCap(m.vectorTileCount.toLong()), "Rainier's box is well inside the cap: ${m.vectorTileCount}")
        assertEquals(0, AreaManifest(area.id, "x", area, AreaManifest.STATUS_READY, emptyList()).vectorTileCount)
    }

    /** A box around Rainier (public), [s] to [n] and [w] to [e], at 8 to 14 (elevation to z15). */
    private fun box(s: Double, w: Double, n: Double, e: Double) =
        AreaOfInterest(AreaShape.Polygon(listOf(listOf(AreaPoint(s, w), AreaPoint(s, e), AreaPoint(n, e), AreaPoint(n, w)))), 8, 14, "rainier wide")

    private fun manifest(a: AreaOfInterest, demMinZoom: Int) =
        AreaManifest(a.id, a.name!!, a, AreaManifest.STATUS_READY, AreaManifest.tileItems(a, a.demZooms(demMinZoom, DetailChange.DEM_MAX_ZOOM), a.osmZooms()))

    /**
     * T461: a want grown by a strip is over the cap whole and under it by the difference, so the act is one download (one
     * part, all it lacks); the same shape with nothing held is over it, cut as [AreaParts.of] cuts the area.
     */
    @Test
    fun aWantOverTheCapWholeIsOneActWhenItsDifferenceIsUnder() {
        val src = "10.0.2.2_8765"
        val u = WantUnion(src, demMinZoom = 6)
        val before = box(46.35, -122.36, 47.35, -121.16)
        val after = box(46.35, -122.36, 47.35, -121.06) // a strip about 7.6 km wide added on the east
        val w0 = Want("w0000000000000001", "rainier wide", 0L, listOf(Ask.USER), before.shape, ZoomTriple.of(before))
        val w1 = w0.edited(after)
        val m = manifest(after, 6)
        // T466: the want's cells are its manifest's tiles taken in whole cells.
        assertEquals(WantUnion.wholeCells(Cells.ofItems(src, m.items.filterIsInstance<TilesItem>())), u.cellsOf(w1.completed()), "the want's cells are its manifest's whole cells")
        assertTrue(AreaParts.needed(m), "the whole: ${m.vectorTileCount} vector tiles")
        assertTrue(AreaParts.neededFor(u.cellsOf(w1.completed())))
        val d = u.diff(listOf(w0), listOf(w1), u.cellsOf(w0))
        assertFalse(d.overCap, "the act: ${d.fetchVectorTiles} vector tiles, ${AreaParts.vectorBytes(d.fetch)} bytes")
        assertTrue(d.fetchVectorTiles in 1..AreaLimit.DIRECT_MAX_TILES)
        val act = AreaParts.ofAct(m, d.fetch)
        assertEquals(1, act.count)
        assertEquals(d.fetch, act.lacks(d.fetch, 0))
        assertEquals(d.fetchVectorTiles, act.lackingTiles(d.fetch, 0))
        // Nothing held: the act is the whole, over the cap, and its parts are the area's own.
        val fresh = u.diff(emptyList(), listOf(w1.completed()), CellSet.EMPTY)
        assertTrue(fresh.overCap)
        // T466: the act fetches the manifest's tiles' whole cells, more than the manifest counts.
        assertEquals(AreaParts.vectorTiles(u.cellsOf(w1.completed())), fresh.fetchVectorTiles)
        assertTrue(fresh.fetchVectorTiles > m.vectorTileCount.toLong())
        assertTrue(AreaParts.vectorBytes(fresh.fetch) > m.vectorBytes)
        assertEquals(AreaParts.of(m).json(), AreaParts.ofAct(m, fresh.fetch).json())
        // The bytes alone also count: few tiles of 800 kB each (z5 and z6) pass 50 MB.
        val low = CellSet.Builder().add(src, AreaManifest.ROUTE_OSM, TileCover.of(before, 6, 8)).build()
        assertTrue(AreaParts.vectorTiles(low) <= AreaLimit.DIRECT_MAX_TILES)
        assertTrue(AreaParts.neededFor(low), "${AreaParts.vectorTiles(low)} z6 tiles, ${AreaParts.vectorBytes(low)} bytes")
        // Elevation is not under the cap.
        val dem = CellSet.Builder().add(src, AreaManifest.ROUTE_DEM, TileCover.of(after, 14, 1)).build()
        assertEquals(0L, AreaParts.vectorTiles(dem))
        assertFalse(AreaParts.neededFor(dem))
    }
}
