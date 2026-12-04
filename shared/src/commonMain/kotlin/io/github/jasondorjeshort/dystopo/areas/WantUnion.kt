package io.github.jasondorjeshort.dystopo.areas

import io.github.jasondorjeshort.dystopo.geo.WebMercator
import io.github.jasondorjeshort.dystopo.packs.PackBounds
import kotlin.math.ceil
import kotlin.math.floor

/**
 * T444 (ADR 0079 item 2; the want's specification §6): the union of the wants' masks over T443's cells ([Cells]) and the two
 * differences, pure. "Extending, shrinking, changing a depth and removing a want are one act: recompute the union, fetch
 * wanted minus held, release held minus wanted."
 *
 * A want's masks ([cellsOf]) come from [TileCover] per layer and zoom with the manifest's margin, exactly the tiles
 * [AreaManifest.tileItems] lists for its area: the elevation (route `dem`) at [AreaOfInterest.demZooms] from the source's
 * lowest zoom, none for the peak form ([WantDepths.of]); the map (route `osm`) at [AreaOfInterest.osmZooms]. While an edit
 * runs the held shape and triple ([Want.holding]) are wanted too. The wanted set ([wanted]) is the union over every want with
 * `keep` and no pack, an opaque want giving its box (every route, as the pins hold it), less the packs' coverage ([packCells]:
 * the tiles wholly inside a pack's header box at its zooms, an estimate at plan time; the fetch's own rule stays the truth).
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
    /** The cells [area] asks: its elevation when [elevation], its map under [mapRoute]. */
    fun cellsOf(area: AreaOfInterest, elevation: Boolean, mapRoute: String = AreaManifest.ROUTE_OSM): CellSet {
        val b = CellSet.Builder()
        val covers = HashMap<Int, TileSet>() // a zoom both layers need is filled once, as AreaManifest.tileItems does
        fun cover(z: Int) = covers.getOrPut(z) { TileCover.of(area, z, margin) }
        if (elevation) for (z in area.demZooms(demMinZoom, demMaxZoom)) b.add(source, AreaManifest.ROUTE_DEM, cover(z))
        area.osmZooms(osmMaxZoom)?.let { zs -> for (z in zs) b.add(source, mapRoute, cover(z)) }
        return b.build()
    }

    /** The cells [w] asks: none unless `keep`, none for a pack's own want (spec §5), an opaque want's box, else its area and what it holds. */
    fun cellsOf(w: Want): CellSet {
        if (!w.flags.keep || w.pack != null) return CellSet.EMPTY
        if (w.isOpaque) return w.pinBox()?.let { cellsOf(it, elevation = true) } ?: CellSet.EMPTY
        val area = w.area ?: return CellSet.EMPTY
        val mapRoute = if (w.viewOnly) viewRoute else AreaManifest.ROUTE_OSM
        val now = cellsOf(area, w.depths?.elevationMax != null, mapRoute)
        val held = w.holding ?: return now
        return Cells.union(now, cellsOf(held.area(w.name), !WantDepths.isPeakForm(held.zooms), mapRoute))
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

    /** What the store wants: the union of every want's cells less the packs' coverage. */
    fun wanted(wants: List<Want>): CellSet =
        Cells.minus(Cells.union(wants.map { cellsOf(it) }), Cells.union(wants.filter { it.pack != null }.map { packCells(it) }))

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
        val fetchVectorTiles: Long get() = fetch.routes.filter { it.second == AreaManifest.ROUTE_OSM }.sumOf { (s, r) -> fetch.zooms(s, r).sumOf { z -> fetch.tiles(s, r, z).size.toLong() } }

        fun json(): Map<String, Any?> = linkedMapOf(
            "wantedBefore" to counts(wantedBefore), "wantedAfter" to counts(wantedAfter),
            "fetch" to counts(fetch) + ("bytes" to fetchBytes) + ("vectorTiles" to fetchVectorTiles),
            "release" to counts(release) + ("bytes" to releaseBytes),
        )
    }

    companion object {
        /** The cache route of a sky view's kept read (T403), until T444b. */
        const val ROUTE_PEAKS = "peaks"

        /** The tiles of both sets. */
        fun intersect(a: CellSet, b: CellSet): CellSet = Cells.minus(a, Cells.minus(a, b))

        fun counts(s: CellSet): Map<String, Any?> = linkedMapOf("cells" to s.size, "tiles" to s.tileCount)

        /** The tiles of zoom [z] wholly inside [box] (none when it is narrower than a tile). */
        fun inside(box: PackBounds, z: Int): TileSet {
            val t = TileSet(z)
            val x0 = ceil(WebMercator.lonToX(box.minLon, z)).toInt()
            val x1 = floor(WebMercator.lonToX(box.maxLon, z)).toInt() - 1
            val y0 = ceil(WebMercator.latToY(box.maxLat, z)).toInt()
            val y1 = floor(WebMercator.latToY(box.minLat, z)).toInt() - 1
            if (x0 > x1) return t
            for (y in y0..y1) t.addRow(y, x0, x1)
            return t
        }
    }
}
