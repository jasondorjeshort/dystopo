package io.github.jasondorjeshort.dystopo.areas

import io.github.jasondorjeshort.dystopo.boundaries.Countries
import io.github.jasondorjeshort.dystopo.boundaries.Region
import io.github.jasondorjeshort.dystopo.boundaries.Regions
import io.github.jasondorjeshort.dystopo.packs.PackBounds
import io.github.jasondorjeshort.dystopo.routing.RoadsRow
import kotlin.math.abs

/**
 * T462 (ADR 0079 item 7 and its amendment of 2026-12-05; the pure parts of T445, T445b and T447b): the polygon editor's rules,
 * pure. T575: the app's editor of a saved area asks [namedOf] alone; its figures and refusals are by blocks (the app's `AreaEdit.kt`). T574 took the vehicle rule out (a pack or tiles):
 * every shape downloads as an area of tiles (ADR 0089 item 12). Every reason here is a value the app turns into its own words (ADR 0031); none is a string.
 *
 * - **An edit's size** ([editSize]): what the edit adds (the edited want's own fetch, [WantUnion.fetchOf]: its cells less the
 *   packs' whole cells, less every held cell) and what it frees (held cells the store wanted before and wants no more, so a
 *   cell another want or a pack still holds is never counted), each in bytes by [WantUnion.bytes].
 * - **The refusals** ([refusal]): an edit of a trip's corridor, a country or a state, a roads row, a pack's own want, a want
 *   this build reads only opaquely (it needs a newer app), or a want downloading or being removed, is refused with a
 *   [Refusal] (reason first, the trip or the place for the sentence).
 * - **A state as a want** ([stateArea]; the coordinator's choice: a state is written as a country is, a polygon of its outline
 *   with the outline's tolerance as the buffer, no `region` kind this wave): the polygon, and its size from T447's mask
 *   ([Region.mask]), which is used for the size and the overreach only.
 */
object EditRules {
    /** A country or a state, as found in a shape ([namedOf]) or made into one ([stateArea]). */
    data class Named(val kind: Kind, val id: String, val name: String) {
        enum class Kind(val key: String) { COUNTRY("country"), STATE("state") }

        fun json(): Map<String, Any?> = linkedMapOf("kind" to kind.key, "id" to id, "name" to name)
    }

    /**
     * The country ([Countries]) or state ([Regions]) [shape] is the outline of, written as a country is (a polygon of the open
     * rings with the outline's tolerance as `bufferM`: the app's `countryArea`, [io.github.jasondorjeshort.dystopo.routing.RoadsLayer.roadsArea],
     * [stateArea]); null for any other shape. The rings are compared point by point within 1e-6 degrees (a want's shape is
     * stored at 7 decimals), after a match of the buffer and the box, so a drawn polygon costs no ring decoding.
     */
    fun namedOf(shape: AreaShape): Named? {
        if (shape !is AreaShape.Polygon) return null
        val all = shape.rings.flatten()
        val w = all.minOf { it.lon }
        val e = all.maxOf { it.lon }
        val s = all.minOf { it.lat }
        val n = all.maxOf { it.lat }
        for (c in Countries.all) {
            if (c.toleranceM != shape.bufferM || !near(c.south, s) || !near(c.north, n)) continue
            val boxOk = if (c.crossesAntimeridian) w <= -180 + EPS && e >= 180 - EPS else near(c.west, w) && near(c.east, e)
            if (boxOk && sameRings(c.rings, shape.rings)) return Named(Named.Kind.COUNTRY, c.code, c.name)
        }
        if (Regions.toleranceM == shape.bufferM) {
            for ((r, b) in regionBoxes) {
                if (near(b.minLon, w) && near(b.minLat, s) && near(b.maxLon, e) && near(b.maxLat, n) && sameRings(r.rings, shape.rings)) {
                    return Named(Named.Kind.STATE, r.id, r.name)
                }
            }
        }
        return null
    }

    /** Every region's rings' box, made once on the first shape with the regions' buffer (it decodes every outline). */
    private val regionBoxes: List<Pair<Region, PackBounds>> by lazy {
        Regions.all.map { r ->
            val p = r.rings.flatten()
            r to PackBounds(p.minOf { it.lon }, p.minOf { it.lat }, p.maxOf { it.lon }, p.maxOf { it.lat })
        }
    }

    private const val EPS = 1e-6

    private fun near(a: Double, b: Double) = abs(a - b) <= EPS

    /** [closed] (rings as the boundaries files hold them) against [open] (a polygon's), point by point. */
    private fun sameRings(closed: List<List<AreaPoint>>, open: List<List<AreaPoint>>): Boolean {
        if (closed.size != open.size) return false
        for (i in closed.indices) {
            val a = AreaOfInterest.openRing(closed[i])
            val b = open[i]
            if (a.size != b.size) return false
            for (k in a.indices) if (!near(a[k].lat, b[k].lat) || !near(a[k].lon, b[k].lon)) return false
        }
        return true
    }

    /** Why an edit of a want is refused, in the order [refusal] asks. The words are the app's (T445b). */
    enum class RefusalReason(val key: String) {
        /** The want is read opaquely (a record or a want from a newer build): it needs a newer app. */
        NEEDS_NEWER_APP("needsNewerApp"),

        /** A pack's own want (a catalog or a built map): the app offers to draw an area inside it. */
        PACK("pack"),

        /** A trip's corridor ([Refusal.tripId]): it changes with the trip's route. */
        TRIP_CORRIDOR("tripCorridor"),

        /** A country's roads row (T434): it is the country's, at the roads' zoom. */
        ROADS_ROW("roadsRow"),

        /** A country or a state picked by name ([Refusal.named]): draw a new area to change part of it. */
        NAMED_REGION("namedRegion"),

        /** The want is being removed. */
        REMOVING("removing"),

        /** The want is downloading (the app offers Cancel download). */
        DOWNLOADING("downloading"),
    }

    /** One refusal: its [reason], the trip of a corridor ([tripId]), the country or state of a named region or a roads row ([named]). */
    data class Refusal(val reason: RefusalReason, val tripId: String? = null, val named: Named? = null) {
        fun json(): Map<String, Any?> = linkedMapOf("reason" to reason.key, "tripId" to tripId, "named" to named?.json())
    }

    /**
     * Whether Edit shape on [w] is refused, and why; null when the editor may open on it. Asked in [RefusalReason]'s order, the
     * lasting reasons before the passing ones (a country downloading is refused as a country, which cancelling would not
     * change). [downloading] and [removing] are the app's facts (a running download job, a removal under way); downloading
     * defaults to the want's `progress.state`.
     */
    fun refusal(w: Want, downloading: Boolean = w.progress["state"] == STATE_DOWNLOADING, removing: Boolean = false): Refusal? {
        if (w.isOpaque) return Refusal(RefusalReason.NEEDS_NEWER_APP)
        if (w.pack != null) return Refusal(RefusalReason.PACK)
        w.tripId?.let { return Refusal(RefusalReason.TRIP_CORRIDOR, tripId = it) }
        val area = w.area
        val roadsCountry = area?.let { a -> w.contentId?.let { RoadsRow.countryOf(it, a, w.name) } }
        if (roadsCountry != null || w.roadsAskedOnly) {
            return Refusal(RefusalReason.ROADS_ROW, named = roadsCountry?.let { Named(Named.Kind.COUNTRY, it.code, it.name) })
        }
        w.shape?.let { namedOf(it) }?.let { return Refusal(RefusalReason.NAMED_REGION, named = it) }
        if (removing) return Refusal(RefusalReason.REMOVING)
        if (downloading) return Refusal(RefusalReason.DOWNLOADING)
        return null
    }

    /** A want's `progress.state` while it downloads (the app's `AreaDownload`). */
    const val STATE_DOWNLOADING = "downloading"

    /**
     * An edit's size: [fetch], the cells the edited want lacks ([addsBytes]), and [free], the held cells no want asks after the
     * edit ([freesBytes]); estimates by [WantUnion.bytes].
     */
    class EditSize(val fetch: CellSet, val free: CellSet, val addsBytes: Long, val freesBytes: Long) {
        /** For a debug route (`GET /areas/picker`'s `adds` and `frees`, T445b). */
        fun json(): Map<String, Any?> = linkedMapOf(
            "adds" to addsBytes, "frees" to freesBytes, "fetch" to WantUnion.counts(fetch), "free" to WantUnion.counts(free),
        )
    }

    /**
     * What editing want [localId] of [wants] to [target]'s shape and triple adds and frees, against [held] (the cells the store
     * holds, the ledger's). The want is taken as completed at [target] (no `holding`: the confirm bar shows where the edit
     * ends). Adds: the edited want's own fetch ([WantUnion.fetchOf]: its cells less the packs' whole cells, less every held
     * cell), so a pack-backed want grown fetches tiles for the added cells only. Frees: held cells the store wanted before and
     * wants no more ([WantUnion.diff]'s release), so a cell another want or the edited want still asks is never counted.
     * Throws [IllegalArgumentException] when no want has [localId].
     */
    fun editSize(union: WantUnion, wants: List<Want>, localId: String, target: AreaOfInterest, held: CellSet): EditSize {
        val w = wants.firstOrNull { it.id == localId } ?: throw IllegalArgumentException("no want $localId")
        val edited = w.copy(shape = target.shape, zooms = ZoomTriple.of(target), holding = null, storedContentId = target.id)
        val after = wants.map { if (it.id == localId) edited else it }
        val fetch = union.fetchOf(edited, after, held)
        val free = Cells.minus(WantUnion.intersect(held, union.wanted(wants)), union.wanted(after))
        return EditSize(fetch, free, union.bytes(fetch), union.bytes(free))
    }

    /**
     * A state's want form and its size from T447's mask: [area] the polygon of the outline (the open rings, [Regions.toleranceM]
     * as the buffer, named by the region, at the detail's zooms; an `a` content id, readable by v0.1.54 peers and the server);
     * per route and zoom the tiles the mask gives ([tiles]), their estimated bytes ([bytes]), and the vector tiles and bytes
     * alone ([vectorTiles], [vectorBytes]: what the direct-mode cap counts, [AreaLimit.overDirectCap]).
     */
    class StateArea(
        val named: Named,
        val area: AreaOfInterest,
        val demTiles: Map<Int, Long>,
        val osmTiles: Map<Int, Long>,
    ) {
        val tiles: Long get() = demTiles.values.sum() + osmTiles.values.sum()
        val vectorTiles: Long get() = osmTiles.values.sum()
        val vectorBytes: Long get() = osmTiles.entries.sumOf { (z, n) -> n * AreaManifest.estimate(AreaManifest.ROUTE_OSM, z) }
        val bytes: Long get() = vectorBytes + demTiles.entries.sumOf { (z, n) -> n * AreaManifest.estimate(AreaManifest.ROUTE_DEM, z) }

        fun json(): Map<String, Any?> = linkedMapOf(
            "named" to named.json(), "id" to area.id, "bufferM" to (area.shape as AreaShape.Polygon).bufferM, "rings" to (area.shape as AreaShape.Polygon).rings.size,
            "tiles" to tiles, "bytes" to bytes, "vectorTiles" to vectorTiles, "vectorBytes" to vectorBytes, "dem" to demTiles, "osm" to osmTiles,
        )
    }

    /**
     * [region] as a want at [detail] ([StateArea]); null when no area can hold its outline (a point past 85.05 degrees, as the
     * app's `countryArea` answers). [demMinZoom] and [demMaxZoom] are the elevation source's zooms ([WantUnion]'s parameters).
     *
     * The size: the mask's tiles at its zoom (z11, [Regions.z]; the region's full-resolution outline grown by
     * [Regions.bufferTiles]); at a shallower zoom their ancestors, at a deeper one four tiles under each per zoom. It is a little
     * high where the buffer reaches past the border (T447 measured the overreach), and stands in for the manifest's margin.
     */
    fun stateArea(region: Region, detail: AreaDetail, demMinZoom: Int, demMaxZoom: Int = DetailChange.DEM_MAX_ZOOM): StateArea? {
        val area = try {
            AreaOfInterest(AreaShape.Polygon(region.rings.map { AreaOfInterest.openRing(it) }, Regions.toleranceM), detail.minZoom, detail.maxZoom, region.name, detail.demMaxZoom)
        } catch (e: IllegalArgumentException) {
            return null
        }
        val mask = region.mask.tiles
        val counts = HashMap<Int, Long>()
        fun count(z: Int): Long = counts.getOrPut(z) {
            if (z <= mask.z) mask.ancestors(mask.z - z).size.toLong() else mask.size.toLong() shl (2 * (z - mask.z))
        }
        val dem = area.demZooms(demMinZoom, demMaxZoom).associateWith { count(it) }
        val osm = area.osmZooms()?.associateWith { count(it) }.orEmpty()
        return StateArea(Named(Named.Kind.STATE, region.id, region.name), area, dem, osm)
    }
}
