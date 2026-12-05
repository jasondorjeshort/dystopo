package io.github.jasondorjeshort.dystopo.areas

import io.github.jasondorjeshort.dystopo.boundaries.Countries
import io.github.jasondorjeshort.dystopo.packs.PackBounds
import io.github.jasondorjeshort.dystopo.routing.RoadsLayer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * T444 (the want's specification §6; ADR 0079 items 2 and 4): the union over T443's cells and the two differences. Two
 * overlapping wants at `rainier`: removing one fetches nothing and releases exactly the tiles outside the other; a pack's
 * box inside a want leaves the fetch; an edit holds before it releases (a cancel keeps both sets, a revert and a refused
 * budget release the new alone, a second edit keeps the first original).
 */
class WantUnionTest {
    private val src = "10.0.2.2_8765"
    private val u = WantUnion(src, demMinZoom = 6)
    private val west = AreaOfInterest(AreaShape.Polygon(listOf(ring(46.78, -121.86, 46.93, -121.74))), 8, 14, "Rainier west")
    private val east = AreaOfInterest(AreaShape.Polygon(listOf(ring(46.80, -121.78, 46.92, -121.66))), 8, 14, "Rainier east")
    private val south = AreaOfInterest(AreaShape.Polygon(listOf(ring(46.74, -121.84, 46.80, -121.70))), 8, 14, "Rainier south")

    private fun ring(s: Double, w: Double, n: Double, e: Double) = listOf(AreaPoint(s, w), AreaPoint(s, e), AreaPoint(n, e), AreaPoint(n, w))

    private fun want(id: String, a: AreaOfInterest, ask: Ask = Ask.USER) = Want(id, a.name ?: id, 0L, listOf(ask), a.shape, ZoomTriple.of(a))

    @Test
    fun removingOneOfTwoOverlappingWantsFetchesNothingAndReleasesTheTilesOutsideTheOther() {
        val a = want("w0000000000000001", west)
        val b = want("w0000000000000002", east)
        val held = u.wanted(listOf(a, b))
        assertEquals(Cells.union(u.cellsOf(a), u.cellsOf(b)), held)
        val d = u.diff(listOf(a, b), listOf(b), held)
        assertTrue(d.fetch.isEmpty)
        assertEquals(0L, d.fetchBytes)
        assertEquals(Cells.minus(u.cellsOf(a), u.cellsOf(b)), d.release)
        assertFalse(d.release.isEmpty)
        // A shared tile is neither fetched nor released, and nothing of the kept want is released.
        assertTrue(WantUnion.intersect(d.release, u.cellsOf(b)).isEmpty)
        // The want's masks are its manifest's tiles exactly (the manifest's margin, the source's lowest elevation zoom).
        assertEquals(Cells.ofItems(src, AreaManifest.tileItems(west, west.demZooms(6, 15), west.osmZooms())), u.cellsOf(a))
        // `keep` false asks nothing.
        assertEquals(u.cellsOf(b), u.wanted(listOf(a.copy(flags = WantFlags(keep = false)), b)))
    }

    @Test
    fun aPacksBoxInsideAWantLeavesTheFetch() {
        val a = want("w0000000000000001", west)
        val box = PackBounds(-121.82, 46.82, -121.76, 46.88)
        val pack = Want("w0000000000000009", "rainier-z13", 0L, listOf(Ask.USER), AreaShape.Box(box.minLon, box.minLat, box.maxLon, box.maxLat), storedDepths = WantDepths(13, 0, 13), pack = "rainier-z13")
        val d = u.diff(emptyList(), listOf(a, pack), CellSet.EMPTY)
        assertEquals(Cells.minus(u.cellsOf(a), u.packCells(pack)), d.fetch)
        assertTrue(d.fetch.tileCount < u.cellsOf(a).tileCount)
        for (z in 8..13) {
            val inside = WantUnion.inside(box, z)
            assertTrue(inside.size > 0 || z < 13, "z$z: a box 0.06 degrees wide holds whole tiles from z13")
            for ((x, y) in inside.tiles()) {
                assertFalse(d.fetch.containsTile(src, AreaManifest.ROUTE_OSM, z, x, y), "osm z$z $x/$y lies inside the pack")
                assertFalse(d.fetch.containsTile(src, AreaManifest.ROUTE_DEM, z, x, y), "dem z$z $x/$y lies inside the pack")
            }
        }
        // A tile the box only crosses is still fetched, and z14 (deeper than the pack) is fetched whole.
        val z = 13
        val corner = Pair(kotlin.math.floor(io.github.jasondorjeshort.dystopo.geo.WebMercator.lonToX(box.minLon, z)).toInt(), kotlin.math.floor(io.github.jasondorjeshort.dystopo.geo.WebMercator.latToY(box.maxLat, z)).toInt())
        assertTrue(d.fetch.containsTile(src, AreaManifest.ROUTE_OSM, z, corner.first, corner.second))
        assertEquals(u.cellsOf(a).tiles(src, AreaManifest.ROUTE_OSM, 14).size, d.fetch.tiles(src, AreaManifest.ROUTE_OSM, 14).size)
        // A map switched off covers nothing.
        assertEquals(u.cellsOf(a), u.wanted(listOf(a, pack.copy(flags = WantFlags(off = true)))))
    }

    @Test
    fun aCancelKeepsBothSets() {
        val w0 = want("w0000000000000001", west)
        val w1 = w0.edited(east) // the edit, holding the old
        assertEquals(Cells.union(u.cellsOf(west, true), u.cellsOf(east, true)), u.wanted(listOf(w1)))
        val held = u.cellsOf(w0)
        val cancelled = u.diff(listOf(w1), listOf(w1), held) // a cancel leaves the holding set
        assertTrue(cancelled.release.isEmpty)
        assertEquals(Cells.minus(u.cellsOf(east, true), u.cellsOf(west, true)), cancelled.fetch) // resume offered: the rest of the new
        // Completion releases the difference.
        val done = u.diff(listOf(w1), listOf(w1.completed()), Cells.union(held, u.cellsOf(east, true)))
        assertEquals(Cells.minus(u.cellsOf(west, true), u.cellsOf(east, true)), done.release)
        assertTrue(done.fetch.isEmpty)
    }

    @Test
    fun aRevertAndARefusedBudgetReleaseTheNewAlone() {
        val w0 = want("w0000000000000001", west)
        val w1 = w0.edited(east)
        val old = u.cellsOf(west, true)
        val newOnly = Cells.minus(u.cellsOf(east, true), old)
        // Part of the new fetched (its zooms to z13), then reverted.
        val fetched = CellSet.Builder().also { b -> newOnly.forEach { c -> if (c.key.z <= 13) b.add(c) } }.build()
        assertFalse(fetched.isEmpty)
        val held = Cells.union(old, fetched)
        val revert = u.diff(listOf(w1), listOf(w1.reverted()), held)
        assertEquals(fetched, revert.release)
        assertTrue(WantUnion.intersect(revert.release, old).isEmpty) // nothing held before is released
        assertTrue(revert.fetch.isEmpty)
        // Refused by the budget before any fetch: reverted at once, nothing released, nothing fetched.
        val refused = u.diff(listOf(w1), listOf(w1.reverted()), old)
        assertTrue(refused.release.isEmpty)
        assertTrue(refused.fetch.isEmpty)
    }

    @Test
    fun aSecondEditKeepsTheFirstOriginal() {
        val w0 = want("w0000000000000001", west)
        val w1 = w0.edited(east)
        val w2 = w1.edited(south)
        assertEquals(w1.holding, w2.holding)
        assertEquals(west.id, w2.heldArea?.id)
        assertEquals(Cells.union(u.cellsOf(west, true), u.cellsOf(south, true)), u.wanted(listOf(w2)))
        val held = Cells.union(u.cellsOf(west, true), u.cellsOf(east, true)) // the first edit fetched whole
        val d = u.diff(listOf(w1), listOf(w2), held)
        assertEquals(Cells.minus(Cells.minus(u.cellsOf(east, true), u.cellsOf(west, true)), u.cellsOf(south, true)), d.release)
        assertEquals(Cells.minus(u.cellsOf(south, true), held), d.fetch)
    }

    @Test
    fun aViewOnlyWantIsHeldUnderItsRouteWithNoElevation() {
        val read = AreaOfInterest.around(AreaPoint(46.862, -121.761), 10_000.0, 10, 12).withZooms(10, 12, 0)
        val v = want("w0000000000000005", read, Ask.view(Ask.VIEW_HORIZON))
        val cells = u.cellsOf(v)
        assertEquals(listOf(src to WantUnion.ROUTE_PEAKS), cells.routes)
        assertEquals(listOf(10, 11, 12), cells.zooms(src, WantUnion.ROUTE_PEAKS))
        // Asked by the user too, it is the map's.
        assertEquals(listOf(src to AreaManifest.ROUTE_OSM), u.cellsOf(v.withAsk(Ask.USER)).routes)
    }

    /**
     * T444h: a roads-only want (z7 alone: a country's roads row, T434; a "Main roads only" area, T449) asks its manifest's tiles,
     * with no margin (`RoadsLayer.MARGIN`) and no elevation, and no pack's coverage is taken from it: a roads row keeps every z7
     * tile of its country, a map's too (`AreaDownload.fetchTile`). Switzerland is 4 tiles at z7, 16 with a margin of one.
     */
    @Test
    fun aRoadsOnlyWantAsksItsManifestsTilesAndNoPackIsSubtracted() {
        val ch = Countries.byCode("CHE")!!
        val rowArea = RoadsLayer.roadsArea(ch)!!
        val row = want("w0000000000000011", rowArea, Ask.roads())
        assertTrue(row.roadsOnly)
        val cells = u.cellsOf(row)
        val (manifestTiles, _) = RoadsLayer.estimate(rowArea)
        assertEquals(manifestTiles.toLong(), cells.tileCount)
        assertEquals(4, manifestTiles)
        assertEquals(listOf(src to AreaManifest.ROUTE_OSM), cells.routes) // no elevation
        assertEquals(listOf(RoadsLayer.ZOOM), cells.zooms(src, AreaManifest.ROUTE_OSM))
        assertEquals(Cells.ofItems(src, AreaManifest.tileItems(rowArea, null, rowArea.osmZooms(), margin = RoadsLayer.MARGIN)), cells)
        assertEquals(16, TileCover.of(rowArea, RoadsLayer.ZOOM, 1).size) // what margin 1 asked before
        // A "Main roads only" area at Rainier: the same rule over the user's shape.
        val rainierRoads = want("w0000000000000012", west.at(AreaDetail.ROADS))
        assertTrue(rainierRoads.roadsOnly)
        assertEquals(TileCover.of(west, RoadsLayer.ZOOM, 0).size.toLong(), u.cellsOf(rainierRoads).tileCount)
        assertEquals(null, rainierRoads.depths?.elevationMax)
        // A pack over the Alps, to z14: the row keeps every tile; a map want over Switzerland at z5 to z7 loses its z7 tiles inside the box.
        val alps = PackBounds(0.0, 40.0, 20.0, 52.0)
        val pack = Want("w0000000000000013", "alps", 0L, listOf(Ask.USER), AreaShape.Box(alps.minLon, alps.minLat, alps.maxLon, alps.maxLat), storedDepths = WantDepths(13, 0, 14), pack = "alps")
        assertTrue(WantUnion.intersect(u.packCells(pack), cells).tileCount == cells.tileCount, "the pack covers every tile of the row")
        assertEquals(cells, u.wanted(listOf(row, pack)))
        val map = want("w0000000000000014", AreaOfInterest(AreaShape.Box(5.97, 45.83, 10.49, 47.81), 5, 7, "Switzerland, overview", 0))
        assertFalse(map.roadsOnly)
        val both = u.wanted(listOf(row, map, pack))
        assertTrue(WantUnion.intersect(both, cells) == cells, "the row's tiles stay wanted beside a map want the pack covers")
        assertTrue(u.wanted(listOf(map, pack)).tileCount < u.cellsOf(map).tileCount, "the map want's own tiles inside the pack are subtracted")
        // An edit from the roads form to a map detail holds the row's tiles, each form at its own margin.
        val raised = row.edited(rowArea.withZooms(7, 8))
        assertEquals(Cells.union(cells, u.cellsOf(rowArea.withZooms(7, 8), true)), u.cellsOf(raised))
    }
}
