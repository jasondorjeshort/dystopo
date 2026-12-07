package io.github.jasondorjeshort.dystopo.app.areas

import io.github.jasondorjeshort.dystopo.areas.AreaManifest
import io.github.jasondorjeshort.dystopo.areas.CellFreshness
import io.github.jasondorjeshort.dystopo.areas.CellKey
import io.github.jasondorjeshort.dystopo.areas.CellLedgerView
import io.github.jasondorjeshort.dystopo.areas.CellProgress
import io.github.jasondorjeshort.dystopo.areas.Cells
import io.github.jasondorjeshort.dystopo.areas.TileSet
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * T467: the walk by cell (T443b) skips a tile a map on the phone holds through the cell's held mask, so it never reaches
 * `fetchTile` and its `inPacks` count; the walk counts those tiles itself ([heldWithPacks], [packTiles]). A tile a map holds is
 * never among a cell's missing tiles (never fetched), a tile the cache holds is not counted as a map's, and reading the cells again
 * counts nothing twice.
 */
class AreaDownloadPacksTest {
    private val z = 14
    private val cx = 1329 // a z14 elevation cell near Rainier: 4 by 4 tiles
    private val cy = 2890
    private val x0 = cx shl Cells.DEM_SHIFT
    private val y0 = cy shl Cells.DEM_SHIFT
    private val key = CellKey("src", AreaManifest.ROUTE_DEM, z, cx, cy)

    private fun wantedCell() = Cells.of("src", AreaManifest.ROUTE_DEM, TileSet(z).apply { for (x in x0 until x0 + 4) for (y in y0 until y0 + 4) add(x, y) })

    /** The cache holds the cell's first tile; a map holds its west half (8 tiles, the cached one among them). */
    private val cached: (CellKey) -> Long? = { k -> if (k.route == AreaManifest.ROUTE_DEM) Cells.bit(k, x0, y0) else null }
    private val westHalf: (CellKey, Int, Int) -> Boolean = { _, x, _ -> x < x0 + 2 }

    @Test
    fun aMapsTilesAreHeldNeverFetchedAndCountedOnce() {
        val packs = HashMap<CellKey, Long>()
        val wanted = wantedCell()
        val p = CellProgress(wanted, heldWithPacks(cached, westHalf, anyPack = true, packs = packs), CellLedgerView.EMPTY, CellFreshness())
        val statuses = p.statuses().toList()
        assertEquals(1, statuses.size)
        assertEquals(7, packTiles(statuses, packs), "the map's 8 tiles less the one the cache holds")
        val fetch = p.toFetch().toList()
        assertEquals(8, fetch.single().missingTiles, "16 wanted, 1 cached, 7 the map's")
        Cells.forEachTile(key, fetch.single().missing) { x, _ -> assertTrue(x >= x0 + 2, "a tile the map holds is never fetched: $x") }
        // the walk reads its standing more than once (Retry, the start, the loop): the count stays the cells', not the reads'
        p.statuses().toList()
        p.toFetch().toList()
        assertEquals(7, packTiles(p.statuses().toList(), packs))
    }

    @Test
    fun noMapNoRouteOrAWholeCachedCellCountsNone() {
        val packs = HashMap<CellKey, Long>()
        val none = CellProgress(wantedCell(), heldWithPacks(cached, westHalf, anyPack = false, packs = packs), CellLedgerView.EMPTY, CellFreshness())
        assertEquals(15, none.toFetch().single().missingTiles)
        assertEquals(0, packTiles(none.statuses().toList(), packs))
        val unknownRoute = CellProgress(wantedCell(), heldWithPacks({ null }, westHalf, anyPack = true, packs = packs), CellLedgerView.EMPTY, CellFreshness())
        assertEquals(16, unknownRoute.toFetch().single().missingTiles, "a route the walk does not fetch holds nothing")
        assertEquals(0, packTiles(unknownRoute.statuses().toList(), packs))
        val whole = CellProgress(wantedCell(), heldWithPacks({ k -> k.wholeMask }, westHalf, anyPack = true, packs = packs), CellLedgerView.EMPTY, CellFreshness())
        assertEquals(0, packTiles(whole.statuses().toList(), packs), "a cell the cache holds whole asks no map")
    }
}
