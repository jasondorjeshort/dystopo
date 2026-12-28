package io.github.jasondorjeshort.dystopo.areas

import io.github.jasondorjeshort.dystopo.geo.WebMercator
import io.github.jasondorjeshort.dystopo.packs.PackBounds
import io.github.jasondorjeshort.dystopo.routing.RoadsLayer
import kotlin.math.ceil
import kotlin.math.floor

/**
 * T444 (ADR 0079 item 2; the want's specification §6): the union of the wants' masks over T443's cells ([Cells]) and the two
 * differences, pure. "Extending, shrinking, changing a depth and removing a want are one act: recompute the union, fetch
 * wanted minus held, release held minus wanted."
 *
 * A want's masks ([cellsOf]) come from [TileCover] per layer and zoom with the manifest's margin, the tiles
 * [AreaManifest.tileItems] lists for its area, each cell they reach then taken whole ([wholeCells]): the elevation (route
 * `dem`) at [AreaOfInterest.demZooms] from the source's lowest zoom, none for the peak form and the roads form
 * ([WantDepths.of]); the map (route `osm`) at [AreaOfInterest.osmZooms]. The margin is [margin] tiles, and none for the roads
 * form (T444h: z7 alone, a roads row or a "Main roads only" area, whose manifest takes [RoadsLayer.MARGIN]:
 * `AreaDownload.localManifest`). While an edit runs the held shape and triple ([Want.holding]) are wanted too, each form at
 * its own margin.
 *
 * T466 (ADR 0079 item 2 as amended after T456, the owner: "Deepest needs to win", whole cells): a want asks whole cells. Any
 * tile of a cell its cover reaches (margin included) makes the whole cell wanted, in every layer and route (elevation 4 by 4,
 * the map and a view's route 8 by 8; below z10 a cell is one tile, so the roads form's z7 and a map's z8 and z9 are as
 * before). So the union, [fetchOf], [diff] and [bytes] count whole cells, and a download grows to whole cells at its edges
 * (a z14 cell is one z11 tile, about 15 km on a side at mid-latitudes). A cell asked at two depths is held at the deeper:
 * the union ORs the wants' cells per zoom, so a cell any want asks at z14 is held at z14 whole, and a z11 partition (one z14
 * cell) is never part z14 and part z13. A want's cells are no longer its manifest's tiles exactly: the phone's walk and store
 * (T443b, T444c) read these cells, not the manifest; the manifest's tiles, what a peer serves and a stub's box pins, are
 * [coverOf]. A pack's coverage ([packCells]) is not rounded: it is what the pack holds, and the subtraction per whole cell
 * ([lessWholeCells], T461) is unchanged.
 *
 * The wanted set ([wanted]) is the union over every want with `keep` and no pack, an opaque want giving its box (every
 * route, as the pins hold it), each want less the packs' coverage ([packCells]: the tiles wholly inside a pack's header box
 * at its zooms, an estimate at plan time; the fetch's own rule stays the truth), which is never subtracted from the roads form's cells (T444h: a roads row keeps every z7 tile of its country,
 * a map's too, `AreaDownload.fetchTile`; B reads the rows' tiles alone).
 *
 * T461 (ADR 0079's amendment of 2026-12-05: "a pack subtracts from a want per whole cell"): the coverage takes a want's cell
 * whole or not at all ([lessWholeCells]). A cell drops out of a want when the packs cover every tile the want asks of it;
 * a cell the pack's edge crosses is planned whole, its tiles inside the pack too, so no cell is half the pack's and half
 * fetched. Below z10 a cell is one tile, so there the rule is per tile, as before. One want's act is [fetchOf]: its cells
 * less the packs' whole cells, less what the store holds for it or any other want.
 *
 * A want names no source: [source] is the fetch's, the cells' key. The source's lowest elevation zoom ([demMinZoom]) and the
 * route a want asked only by sky views is held under ([viewRoute], `peaks` since T403, until T444b files them under `osm`)
 * are parameters here, not facts this knows. Tiles below z10 are their own cells ([Cells.MIN_CELL_ZOOM]).
 */
class WantUnion(
    val source: String,
    val demMinZoom: Int,
    val viewRoute: String = ROUTE_PEAKS,
    val demMaxZoom: Int = DetailChange.DEM_MAX_ZOOM,
    val osmMaxZoom: Int = AreaManifest.OSM_MAX_ZOOM,
    val margin: Int = 1,
) {
    /** The margin of [area]'s manifest: none for the roads form (T444h, [RoadsLayer.MARGIN]), else [margin]. */
    fun marginOf(area: AreaOfInterest): Int = if (RoadsLayer.roadsOnly(area)) RoadsLayer.MARGIN else margin

    /**
     * The cells [area] asks: its elevation when [elevation], its map under [mapRoute], the cover at its manifest's margin
     * ([marginOf]) rounded up to whole cells ([wholeCells], T466).
     */
    fun cellsOf(area: AreaOfInterest, elevation: Boolean, mapRoute: String = AreaManifest.ROUTE_OSM): CellSet = wholeCells(coverOf(area, elevation, mapRoute))

    /**
     * T466: the tiles [area]'s cover reaches before they are rounded to whole cells, its manifest's tiles exactly
     * ([AreaManifest.tileItems]): what a peer serves for it and what a stub's box pins in a downgraded build. Not what is wanted.
     */
    fun coverOf(area: AreaOfInterest, elevation: Boolean, mapRoute: String = AreaManifest.ROUTE_OSM): CellSet {
        val b = CellSet.Builder()
        val covers = HashMap<Int, TileSet>() // a zoom both layers need is filled once, as AreaManifest.tileItems does
        val m = marginOf(area)
        fun cover(z: Int) = covers.getOrPut(z) { TileCover.of(area, z, m) }
        if (elevation) for (z in area.demZooms(demMinZoom, demMaxZoom)) b.add(source, AreaManifest.ROUTE_DEM, cover(z))
        area.osmZooms(osmMaxZoom)?.let { zs -> for (z in zs) b.add(source, mapRoute, cover(z)) }
        return b.build()
    }

    /** The cells [w] asks: none unless `keep`, none for a pack's own want (spec §5), an opaque want's box, else its area and what it holds. */
    fun cellsOf(w: Want): CellSet = Cells.union(split(w).toList())

    /** T466: the tiles [w]'s cover reaches before whole cells ([coverOf]; the same wants and forms as [cellsOf]). */
    fun coverOf(w: Want): CellSet = Cells.union(split(w, whole = false).toList())

    /**
     * [w]'s cells in two: those the packs' coverage is subtracted from, and those of the roads form it never is (T444h), the
     * want's current form and its held one each by its own form; whole cells unless not [whole] (T466).
     */
    private fun split(w: Want, whole: Boolean = true): Pair<CellSet, CellSet> {
        if (!w.flags.keep || w.pack != null) return CellSet.EMPTY to CellSet.EMPTY
        fun of(a: AreaOfInterest, elevation: Boolean, route: String) = if (whole) cellsOf(a, elevation, route) else coverOf(a, elevation, route)
        if (w.isOpaque) return (w.pinBox()?.let { of(it, true, AreaManifest.ROUTE_OSM) } ?: CellSet.EMPTY) to CellSet.EMPTY
        val area = w.area ?: return CellSet.EMPTY to CellSet.EMPTY
        val mapRoute = if (w.viewOnly) viewRoute else AreaManifest.ROUTE_OSM
        val maps = ArrayList<CellSet>(2)
        val roads = ArrayList<CellSet>(2)
        fun add(a: AreaOfInterest, t: ZoomTriple) = (if (WantDepths.isRoadsForm(t)) roads else maps).add(of(a, WantDepths.of(t).elevationMax != null, mapRoute))
        add(area, w.zooms!!)
        w.holding?.let { add(it.area(w.name), it.zooms) }
        return Cells.union(maps) to Cells.union(roads)
    }

    /**
     * A pack's coverage (spec §5): the tiles wholly inside its box at its depths' zooms, elevation and map; empty for a pack
     * switched off, which reads nothing. A released pack still draws, so it still covers.
     */
    fun packCells(w: Want): CellSet {
        if (w.pack == null || w.flags.off) return CellSet.EMPTY
        val d = w.depths ?: return CellSet.EMPTY
        val b = CellSet.Builder()
        val box = w.bounds
        d.elevationMax?.let { top -> for (z in demMinZoom..minOf(top, demMaxZoom)) b.add(source, AreaManifest.ROUTE_DEM, inside(box, z)) }
        if (d.mapMin != null && d.mapMax != null) for (z in d.mapMin..minOf(d.mapMax, osmMaxZoom)) b.add(source, AreaManifest.ROUTE_OSM, inside(box, z))
        return b.build()
    }

    /**
     * T461: the packs' coverage among [wants] as tile rectangles per route and zoom (what [packCells] holds, never made into
     * cells: a country's pack to z15 is millions of tiles, and a want asks of it only the cells it has).
     */
    private class PackCover(private val rects: Map<Pair<String, Int>, List<IntArray>>) {
        val isEmpty: Boolean get() = rects.isEmpty()

        /** The tiles of cell [key] the packs cover, as its mask. */
        fun mask(key: CellKey): Long {
            val rs = rects[key.route to key.z] ?: return 0L
            val s = key.shift
            val side = 1 shl s
            val bx = key.cx shl s
            val by = key.cy shl s
            var m = 0L
            for (r in rs) {
                val x0 = maxOf(r[0], bx)
                val x1 = minOf(r[2], bx + side - 1)
                val y0 = maxOf(r[1], by)
                val y1 = minOf(r[3], by + side - 1)
                if (x0 > x1 || y0 > y1) continue
                val run = ((1L shl (x1 - x0 + 1)) - 1) shl (x0 - bx)
                for (y in y0..y1) m = m or (run shl ((y - by) * side))
            }
            return m
        }
    }

    private fun packCover(wants: List<Want>): PackCover {
        val rects = HashMap<Pair<String, Int>, MutableList<IntArray>>()
        for (w in wants) {
            if (w.pack == null || w.flags.off) continue
            val d = w.depths ?: continue
            val box = w.bounds
            fun add(route: String, z: Int) { insideRange(box, z)?.let { rects.getOrPut(route to z) { ArrayList() } += it } }
            d.elevationMax?.let { top -> for (z in demMinZoom..minOf(top, demMaxZoom)) add(AreaManifest.ROUTE_DEM, z) }
            if (d.mapMin != null && d.mapMax != null) for (z in d.mapMin..minOf(d.mapMax, osmMaxZoom)) add(AreaManifest.ROUTE_OSM, z)
        }
        return PackCover(rects)
    }

    /**
     * What the store wants: the union of every want's cells, each less the packs' whole cells ([lessWholeCells], T461), which
     * the roads form keeps (T444h).
     */
    fun wanted(wants: List<Want>): CellSet {
        val cover = packCover(wants)
        return Cells.union(wants.map { asked(it, cover) }.filter { !it.isEmpty })
    }

    /**
     * T461: what [w]'s act fetches. Its cells ([cellsOf]) less the cells the packs among [wants] cover whole for it
     * ([lessWholeCells]; never the roads form's, T444h), less [held]: what the store holds already, for [w] or for any other
     * want (no cell belongs to a want, ADR 0079 item 2). A want half inside a pack fetches the cells outside it, and those its
     * edge crosses, whole.
     */
    fun fetchOf(w: Want, wants: List<Want>, held: CellSet): CellSet = Cells.minus(asked(w, packCover(wants)), held)

    /** [w]'s cells less the whole cells [cover] holds for it, the roads form's kept whole (T444h). */
    private fun asked(w: Want, cover: PackCover): CellSet {
        val (maps, roads) = split(w)
        val kept = if (cover.isEmpty) maps else lessWholeCells(maps, cover::mask)
        return if (roads.isEmpty) kept else Cells.union(kept, roads)
    }

    /**
     * One act (spec §6, `WantUnion.diff(before, after, held)`): [Diff.fetch] is wanted after minus [held]; [Diff.release] is
     * what [held] had of the wanted before and the wanted after has not (a tile never wanted is a browsed tile already).
     */
    fun diff(before: List<Want>, after: List<Want>, held: CellSet): Diff {
        val wb = wanted(before)
        val wa = wanted(after)
        val fetch = Cells.minus(wa, held)
        val release = Cells.minus(intersect(held, wb), wa)
        return Diff(wb, wa, fetch, release, bytes(fetch), bytes(release))
    }

    /** The estimated bytes of [cells]: tiles times [AreaManifest.estimate] per route and zoom (a view's tiles are vector tiles). */
    fun bytes(cells: CellSet): Long {
        var total = 0L
        cells.forEach { c -> total += c.tiles * AreaManifest.estimate(if (c.key.route == viewRoute) AreaManifest.ROUTE_OSM else c.key.route, c.key.z) }
        return total
    }

    /** One act's sets and their estimates. */
    class Diff(val wantedBefore: CellSet, val wantedAfter: CellSet, val fetch: CellSet, val release: CellSet, val fetchBytes: Long, val releaseBytes: Long) {
        /** The vector tiles of the fetch: what the public vector source's cap counts (ADR 0074, spec §8). */
        val fetchVectorTiles: Long get() = vectorTiles(fetch)

        /** T461: the act is over the direct-mode cap by its fetch's own vector tiles or bytes, not by the whole want. */
        val overCap: Boolean get() = AreaLimit.overDirectCap(fetchVectorTiles) || vectorBytes(fetch) > AreaLimit.DIRECT_MAX_BYTES

        fun json(): Map<String, Any?> = linkedMapOf(
            "wantedBefore" to counts(wantedBefore), "wantedAfter" to counts(wantedAfter),
            "fetch" to counts(fetch) + ("bytes" to fetchBytes) + ("vectorTiles" to fetchVectorTiles) + ("overCap" to overCap),
            "release" to counts(release) + ("bytes" to releaseBytes),
        )
    }

    companion object {
        /** The cache route of a sky view's kept read (T403), until T444b. */
        const val ROUTE_PEAKS = "peaks"

        /** T461: the vector tiles of an act's [fetch]: every route but the elevation's (a view's tiles are the public vector source's too). */
        fun vectorTiles(fetch: CellSet): Long {
            var n = 0L
            fetch.forEach { c -> if (c.key.route != AreaManifest.ROUTE_DEM) n += c.tiles }
            return n
        }

        /** T461: the estimated bytes of [fetch]'s vector tiles ([AreaManifest.estimate] of the vector route per zoom). */
        fun vectorBytes(fetch: CellSet): Long {
            var n = 0L
            fetch.forEach { c -> if (c.key.route != AreaManifest.ROUTE_DEM) n += c.tiles * AreaManifest.estimate(AreaManifest.ROUTE_OSM, c.key.z) }
            return n
        }

        /** The tiles of both sets. */
        fun intersect(a: CellSet, b: CellSet): CellSet = Cells.minus(a, Cells.minus(a, b))

        fun counts(s: CellSet): Map<String, Any?> = linkedMapOf("cells" to s.size, "tiles" to s.tileCount)

        /**
         * T466: [cells] with every cell held whole (its mask [CellKey.wholeMask]): a cell any tile of a cover reaches is asked
         * whole (ADR 0079 item 2 as amended after T456). Below [Cells.MIN_CELL_ZOOM] a cell is one tile, so nothing changes.
         */
        fun wholeCells(cells: CellSet): CellSet {
            var changed = false
            val groups = cells.groupList().map { g ->
                val whole = Cells.wholeMask(Cells.shift(g.route, g.z))
                if (g.masks.all { it == whole }) g
                else { changed = true; CellSet.Group(g.source, g.route, g.z, g.positions, LongArray(g.positions.size) { whole }) }
            }
            return if (changed) CellSet.of(groups) else cells
        }

        /**
         * T461: [cells] less every cell all of whose tiles [cover] holds; a cell with a tile outside it is kept with its whole
         * mask (a pack takes a want's cell whole or not at all).
         */
        fun lessWholeCells(cells: CellSet, cover: CellSet): CellSet = if (cover.isEmpty) cells else lessWholeCells(cells, cover::mask)

        /** [lessWholeCells] with the cover's mask of a cell given by [cover]. */
        fun lessWholeCells(cells: CellSet, cover: (CellKey) -> Long): CellSet {
            if (cells.isEmpty) return cells
            val b = CellSet.Builder()
            var dropped = false
            cells.forEach { c -> if (c.mask and cover(c.key).inv() != 0L) b.add(c) else dropped = true }
            return if (dropped) b.build() else cells
        }

        /** The tiles of zoom [z] wholly inside [box] (none when it is narrower than a tile). */
        fun inside(box: PackBounds, z: Int): TileSet {
            val t = TileSet(z)
            val r = insideRange(box, z) ?: return t
            for (y in r[1]..r[3]) t.addRow(y, r[0], r[2])
            return t
        }

        /** The range of [inside] as `[x0, y0, x1, y1]` (inclusive); null when empty. */
        private fun insideRange(box: PackBounds, z: Int): IntArray? {
            val x0 = ceil(WebMercator.lonToX(box.minLon, z)).toInt()
            val x1 = floor(WebMercator.lonToX(box.maxLon, z)).toInt() - 1
            val y0 = ceil(WebMercator.latToY(box.maxLat, z)).toInt()
            val y1 = floor(WebMercator.latToY(box.minLat, z)).toInt() - 1
            return if (x0 > x1 || y0 > y1) null else intArrayOf(x0, y0, x1, y1)
        }
    }
}
