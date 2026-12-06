package io.github.jasondorjeshort.dystopo.areas

import io.github.jasondorjeshort.dystopo.boundaries.Countries
import io.github.jasondorjeshort.dystopo.geo.WebMercator
import io.github.jasondorjeshort.dystopo.packs.PackBounds
import io.github.jasondorjeshort.dystopo.routing.RoadsLayer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * T444 (the want's specification §6; ADR 0079 items 2 and 4): the union over T443's cells and the two differences. Two
 * overlapping wants at `rainier`: removing one fetches nothing and releases exactly the tiles outside the other; a pack
 * takes a want's cell whole or not at all (T461: a want half inside a pack fetches the cells outside it); an edit holds
 * before it releases (a cancel keeps both sets, a revert and a refused budget release the new alone, a second edit keeps
 * the first original). T466: a want asks whole cells, and a cell asked at two depths is held at the deeper.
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
        // The want's masks are its manifest's tiles (the manifest's margin, the source's lowest elevation zoom), each cell
        // they reach taken whole (T466).
        val manifest = Cells.ofItems(src, AreaManifest.tileItems(west, west.demZooms(6, 15), west.osmZooms()))
        assertEquals(WantUnion.wholeCells(manifest), u.cellsOf(a))
        assertTrue(u.cellsOf(a).tileCount > manifest.tileCount)
        // `keep` false asks nothing.
        assertEquals(u.cellsOf(b), u.wanted(listOf(a.copy(flags = WantFlags(keep = false)), b)))
    }

    private fun pack(id: String, name: String, box: PackBounds, depths: WantDepths) =
        Want(id, name, 0L, listOf(Ask.USER), AreaShape.Box(box.minLon, box.minLat, box.maxLon, box.maxLat), storedDepths = depths, pack = name)

    /**
     * T461 (ADR 0079's amendment of 2026-12-05): a pack takes a want's cell whole or not at all. A pack's box smaller than any
     * cell of the want around it covers tiles but no cell, so it takes nothing; a want wholly inside a pack fetches nothing.
     */
    @Test
    fun aPackTakesAWantsCellWholeOrNotAtAll() {
        val a = want("w0000000000000001", west)
        val box = PackBounds(-121.82, 46.82, -121.76, 46.88)
        val small = pack("w0000000000000009", "rainier-z13", box, WantDepths(13, 0, 13))
        assertTrue(u.packCells(small).tileCount > 0, "the box holds whole tiles (from z13)")
        assertTrue(WantUnion.inside(box, 13).size > 0)
        // A z13 cell is a z10 tile (0.35 degrees) and z8 and z9 tiles are wider still: no cell of the want is the pack's whole.
        val d = u.diff(emptyList(), listOf(a, small), CellSet.EMPTY)
        assertEquals(u.cellsOf(a), d.fetch)
        assertEquals(u.cellsOf(a), u.fetchOf(a, listOf(a, small), CellSet.EMPTY))
        // A want wholly inside a pack holding every zoom it asks fetches nothing.
        val big = pack("w0000000000000010", "cascades", PackBounds(-135.0, 35.0, -105.0, 60.0), WantDepths(DetailChange.DEM_MAX_ZOOM, 0, AreaManifest.OSM_MAX_ZOOM))
        assertTrue(u.fetchOf(a, listOf(a, big), CellSet.EMPTY).isEmpty)
        assertEquals(0L, u.diff(emptyList(), listOf(a, big), CellSet.EMPTY).fetchBytes)
        // A map switched off covers nothing.
        assertEquals(u.cellsOf(a), u.wanted(listOf(a, big.copy(flags = WantFlags(off = true)))))
    }

    /** T461: a want half inside a pack fetches the cells outside it, and the cells its edge crosses whole, never split. */
    @Test
    fun aWantHalfInsideAPackFetchesOnlyTheCellsOutsideIt() {
        val a = want("w0000000000000001", west) // -121.86 to -121.74
        // The box's east edge at -121.80: the want's z14 cells (z11 tiles, 0.18 degrees) west of -121.816 lie inside it.
        val half = pack("w0000000000000009", "west-half", PackBounds(-125.0, 44.0, -121.80, 49.0), WantDepths(13, 0, 14))
        val own = u.cellsOf(a)
        val cover = u.packCells(half)
        val fetch = u.fetchOf(a, listOf(a, half), CellSet.EMPTY)
        assertEquals(u.diff(emptyList(), listOf(a, half), CellSet.EMPTY).fetch, fetch)
        assertEquals(u.wanted(listOf(a, half)), fetch)
        var dropped = 0
        var crossed = 0
        own.forEach { c ->
            val inside = c.mask and cover.mask(c.key)
            if (inside == c.mask) {
                assertEquals(0L, fetch.mask(c.key), "${c.key}: every tile the want asks is the pack's")
                dropped++
            } else {
                assertEquals(c.mask, fetch.mask(c.key), "${c.key} is fetched whole")
                if (inside != 0L) crossed++
            }
        }
        assertTrue(dropped > 0, "cells inside the pack")
        assertTrue(crossed > 0, "cells the pack's edge crosses")
        assertEquals(fetch, WantUnion.intersect(fetch, own))
        assertTrue(fetch.tileCount < own.tileCount)
        assertTrue(own.tiles(src, AreaManifest.ROUTE_OSM, 14).size > fetch.tiles(src, AreaManifest.ROUTE_OSM, 14).size, "z14 cells inside go")
        // Deeper than the pack (elevation past z13) is fetched whole.
        assertEquals(own.tiles(src, AreaManifest.ROUTE_DEM, 14).size, fetch.tiles(src, AreaManifest.ROUTE_DEM, 14).size)
        // The east half (east of the box, and with a tile east of -121.80) is all fetched.
        assertTrue(fetch.tiles(src, AreaManifest.ROUTE_OSM, 14).tiles().any { (x, _) -> io.github.jasondorjeshort.dystopo.geo.WebMercator.xToLon(x.toDouble(), 14) > -121.76 })
    }

    /** T461: a want's fetch leaves what the store already holds, for it or for another want. */
    @Test
    fun aWantsFetchLeavesWhatTheStoreHoldsForAnotherWant() {
        val a = want("w0000000000000001", west)
        val b = want("w0000000000000002", east)
        val held = u.wanted(listOf(a))
        val f = u.fetchOf(b, listOf(a, b), held)
        assertEquals(Cells.minus(u.cellsOf(b), u.cellsOf(a)), f)
        assertTrue(WantUnion.intersect(f, u.cellsOf(a)).isEmpty)
        assertFalse(f.isEmpty)
        val d = u.diff(listOf(a), listOf(a, b), held)
        assertEquals(d.fetch, f)
        assertFalse(d.overCap)
        assertTrue(u.fetchOf(b, listOf(a, b), Cells.union(held, u.cellsOf(b))).isEmpty)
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
        assertEquals(Cells.ofItems(src, AreaManifest.tileItems(rowArea, null, rowArea.osmZooms(), margin = RoadsLayer.MARGIN)), cells) // z7: a tile is its own cell (T466)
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
        // T461, from the act's side: the row's fetch beside the pack is every tile it lacks, none taken by the pack.
        assertEquals(cells, u.fetchOf(row, listOf(row, pack), CellSet.EMPTY))
        assertEquals(cells, u.diff(emptyList(), listOf(row, pack), CellSet.EMPTY).fetch)
        val heldTwo = CellSet.Builder().also { hb -> cells.tiles(src, AreaManifest.ROUTE_OSM, RoadsLayer.ZOOM).tiles().take(2).forEach { (x, y) -> hb.add(Cells.keyOf(src, AreaManifest.ROUTE_OSM, RoadsLayer.ZOOM, x, y), Cells.bit(Cells.keyOf(src, AreaManifest.ROUTE_OSM, RoadsLayer.ZOOM, x, y), x, y)) } }.build()
        assertEquals(2L, u.fetchOf(row, listOf(row, map, pack), heldTwo).tileCount)
        assertEquals(Cells.minus(cells, heldTwo), u.fetchOf(row, listOf(row, map, pack), heldTwo))
        // An edit from the roads form to a map detail holds the row's tiles, each form at its own margin.
        val raised = row.edited(rowArea.withZooms(7, 8))
        assertEquals(Cells.union(cells, u.cellsOf(rowArea.withZooms(7, 8), true)), u.cellsOf(raised))
    }

    /** The cells of [area]'s cover per zoom before T466: its manifest's tiles exactly, not rounded to whole cells. */
    private fun tileCells(area: AreaOfInterest, elevation: Boolean): CellSet {
        val b = CellSet.Builder()
        val m = u.marginOf(area)
        if (elevation) for (z in area.demZooms(6, DetailChange.DEM_MAX_ZOOM)) b.add(src, AreaManifest.ROUTE_DEM, TileCover.of(area, z, m))
        area.osmZooms()?.let { zs -> for (z in zs) b.add(src, AreaManifest.ROUTE_OSM, TileCover.of(area, z, m)) }
        return b.build()
    }

    /** A 20 m disc at the centre of tile [x], [y] at [z]. */
    private fun dot(z: Int, x: Int, y: Int, name: String) =
        AreaOfInterest.around(AreaPoint(WebMercator.yToLat(y + 0.5, z), WebMercator.xToLon(x + 0.5, z)), 20.0, name = name)

    /**
     * T466 (ADR 0079 item 2 as amended after T456): a want whose cover reaches one tile of a cell asks the whole cell, in each
     * layer: the elevation (4 by 4), the map (8 by 8), a view's route and the roads form (z7, a tile its own cell). A 20 m disc
     * at the centre of the last tile of a z14 cell, with the manifest's margin of one tile, reaches four tiles of its own cell
     * and one of the cell diagonally past it (and two of each other neighbour), so four cells are asked whole at z14.
     */
    @Test
    fun aWantWhoseCoverReachesOneTileOfACellAsksTheWholeCell() {
        val z = 14
        val cell = Cells.keyOf(src, AreaManifest.ROUTE_OSM, z, (WebMercator.lonToX(-121.76, z)).toInt(), (WebMercator.latToY(46.85, z)).toInt())
        val x = cell.cx * 8 + 7
        val y = cell.cy * 8 + 7
        val area = dot(z, x, y, "corner").at(AreaDetail.FULL)
        val w = want("w0000000000000021", area)
        val own = u.cellsOf(w)
        // The cover reaches exactly one tile of the cell diagonally past it.
        val diagonal = CellKey(src, AreaManifest.ROUTE_OSM, z, cell.cx + 1, cell.cy + 1)
        val reached = tileCells(area, elevation = true)
        assertEquals(1, reached.mask(diagonal).countOneBits())
        assertEquals(diagonal.wholeMask, own.mask(diagonal), "the map's cell reached by one tile is asked whole")
        assertEquals(4, own.tiles(src, AreaManifest.ROUTE_OSM, z).size / 64)
        // The elevation: z14's 4 by 4 cell holding tile x + 1, y + 1 (the cover's one tile there) is whole too.
        val demKey = Cells.keyOf(src, AreaManifest.ROUTE_DEM, z, x + 1, y + 1)
        assertEquals(1, reached.mask(demKey).countOneBits())
        assertEquals(0xFFFFL, own.mask(demKey))
        // Every cell of every layer is whole, at every zoom, and holds every tile the cover reached.
        own.forEach { c -> assertTrue(c.whole, "${c.key} whole") }
        assertEquals(reached, WantUnion.intersect(own, reached))
        assertEquals(WantUnion.wholeCells(reached), own)
        // A view's route, the same rule.
        val view = want("w0000000000000022", dot(12, x shr 2, y shr 2, "view").withZooms(10, 12, 0), Ask.view(Ask.VIEW_HORIZON))
        val viewCells = u.cellsOf(view)
        assertEquals(listOf(src to WantUnion.ROUTE_PEAKS), viewCells.routes)
        viewCells.forEach { c -> assertTrue(c.whole && c.tiles == 64, "${c.key} whole") }
        // The roads form: z7, a tile its own cell, so whole cells change nothing there.
        val roads = want("w0000000000000023", area.at(AreaDetail.ROADS))
        val roadCells = u.cellsOf(roads)
        assertEquals(listOf(RoadsLayer.ZOOM), roadCells.zooms(src, AreaManifest.ROUTE_OSM))
        roadCells.forEach { c -> assertTrue(c.whole && c.tiles == 1) }
        assertEquals(tileCells(area.at(AreaDetail.ROADS), elevation = false), roadCells)
        // Below z10 (the map's z8 and z9) a tile is its own cell: those zooms ask the cover's tiles.
        for (zz in 8..9) assertEquals(reached.tiles(src, AreaManifest.ROUTE_OSM, zz).size, own.tiles(src, AreaManifest.ROUTE_OSM, zz).size)
        // The act counts whole cells: a want's fetch from nothing is its whole cells, and its estimate is theirs.
        val d = u.diff(emptyList(), listOf(w), CellSet.EMPTY)
        assertEquals(own, d.fetch)
        assertEquals(u.bytes(own), d.fetchBytes)
        assertTrue(d.fetchBytes > u.bytes(reached))
    }

    /**
     * T466 (the owner: "Deepest needs to win"): two wants over one cell at different depths hold it at the deeper. A "Less" want
     * (map to z13) around a "Full" disc (map to z14, elevation to z15): the z14 cell under the disc is held whole at z14, the
     * elevation to z15; removing the Full want releases every z14 and z15 cell whole and keeps the z13 ones; and a z11
     * partition (one z14 map cell) is never half held.
     */
    @Test
    fun twoWantsAtDifferentDepthsOverOneCellHoldItAtTheDeeper() {
        val less = want("w0000000000000031", west.at(AreaDetail.LESS))
        val full = want("w0000000000000032", AreaOfInterest.around(AreaPoint(46.85, -121.80), 500.0, name = "full").at(AreaDetail.FULL))
        val both = u.wanted(listOf(less, full))
        assertTrue(u.cellsOf(less).zooms(src, AreaManifest.ROUTE_OSM).max() == 13)
        val z14 = Cells.keyOf(src, AreaManifest.ROUTE_OSM, 14, WebMercator.lonToX(-121.80, 14).toInt(), WebMercator.latToY(46.85, 14).toInt())
        assertEquals(z14.wholeMask, both.mask(z14), "held at the deeper, whole")
        assertEquals(0L, u.wanted(listOf(less)).mask(z14))
        val dem15 = Cells.keyOf(src, AreaManifest.ROUTE_DEM, 15, WebMercator.lonToX(-121.80, 15).toInt(), WebMercator.latToY(46.85, 15).toInt())
        assertEquals(0xFFFFL, both.mask(dem15))
        // The z13 cell under both is held once, whole (the masks OR).
        val z13 = Cells.keyOf(src, AreaManifest.ROUTE_OSM, 13, WebMercator.lonToX(-121.80, 13).toInt(), WebMercator.latToY(46.85, 13).toInt())
        assertEquals(z13.wholeMask, both.mask(z13))
        assertEquals(Cells.union(u.cellsOf(less), u.cellsOf(full)), both)
        // Each z14 map cell wanted is whole: no z11 partition is part z14 and part z13.
        both.forEach { c -> assertTrue(c.whole, "${c.key}") }
        // Dropping the deeper want releases its deeper cells whole and keeps the shallower ones.
        val d = u.diff(listOf(less, full), listOf(less), both)
        assertTrue(d.fetch.isEmpty)
        assertEquals(z14.wholeMask, d.release.mask(z14))
        assertEquals(0L, d.release.mask(z13))
        assertTrue(d.release.zooms(src, AreaManifest.ROUTE_OSM).all { it == 14 })
        d.release.forEach { c -> assertTrue(c.whole) }
    }

    /**
     * T466's growth table: tiles and estimated bytes ([WantUnion.bytes]) of public shapes at each detail before (the
     * manifest's tiles) and after (whole cells). Printed as JSON lines (`growth {...}`) for the task's report; asserted only
     * that the after set holds the before set, every cell whole, and that the roads form does not grow.
     */
    @Test
    fun growthTable() {
        val rainier = AreaPoint(46.8523, -121.7603)
        val shapes = listOf(
            AreaOfInterest.around(rainier, 5_000.0, name = "rainier-5km-circle"),
            AreaOfInterest(AreaShape.Box(-121.92, 46.74, -121.45, 47.00), 8, 15, "rainier-park"),
            AreaOfInterest(AreaShape.Box(-112.20, 36.03, -112.03, 36.15), 8, 15, "grand-canyon"),
            // Colorado's public bounds as a polygon (a state-sized shape).
            AreaOfInterest(AreaShape.Polygon(listOf(ring(36.993, -109.060, 41.003, -102.042))), 8, 15, "colorado"),
        )
        for (a in shapes) for (d in AreaDetail.entries) row(a.name!!, d.key, a.at(d))
        val usa = RoadsLayer.roadsArea(Countries.byCode("USA")!!)!!
        row("usa-main-roads", AreaDetail.ROADS.key, usa)
    }

    private fun row(shape: String, detail: String, area: AreaOfInterest) {
        val w = want("w0000000000000041", area)
        val elevation = WantDepths.of(w.zooms!!).elevationMax != null
        val before = tileCells(area, elevation)
        val after = u.cellsOf(w)
        assertEquals(before, WantUnion.intersect(after, before), "$shape $detail holds its manifest's tiles")
        after.forEach { c -> assertTrue(c.whole) }
        if (detail == AreaDetail.ROADS.key) assertEquals(before, after)
        val bb = u.bytes(before)
        val ba = u.bytes(after)
        println(
            "growth {\"shape\":\"$shape\",\"detail\":\"$detail\",\"tilesBefore\":${before.tileCount},\"tilesAfter\":${after.tileCount}," +
                "\"cells\":${after.size},\"bytesBefore\":$bb,\"bytesAfter\":$ba,\"growth\":${if (bb == 0L) 0.0 else (ba * 1000 / bb) / 1000.0}}",
        )
    }
}
