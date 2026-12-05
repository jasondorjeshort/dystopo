package io.github.jasondorjeshort.dystopo.areas

import io.github.jasondorjeshort.dystopo.boundaries.Countries
import io.github.jasondorjeshort.dystopo.boundaries.Region
import io.github.jasondorjeshort.dystopo.boundaries.Regions
import io.github.jasondorjeshort.dystopo.geo.WebMercator
import io.github.jasondorjeshort.dystopo.packs.PackBounds
import io.github.jasondorjeshort.dystopo.routing.RoadsRow
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.sin

/**
 * T462 (ADR 0079 item 7 and its amendment of 2026-12-05; the pure parts of T445, T445b and T447b): the polygon editor's rules,
 * pure. Nothing in the app calls them until T445 (the vehicle rule), T445b (adds, frees, refusals), T445c (a circle's fill) and
 * T447b (a state's polygon). Every reason here is a value the app turns into its own words (ADR 0031); none is a string.
 *
 * - **The vehicle rule** ([vehicle]): at Download, a shape is fetched as one server pack of its box ("Pack behind the want",
 *   the owner, 2026-12-05) when a server is configured, the detail is full, the shape was drawn (a rectangle, a polygon or a
 *   circle; never a country or a state picked by name, which is always tiles, an `a` id), its box is within the server's pack
 *   limits ([PackLimits], numbers passed in), and the shape fills at least [MIN_FILL] of its box ([fill]; the coordinator's
 *   starting figure, which T445's report measures against real shapes). Anything else is tiles, with the reason
 *   ([TilesBecause]). No server is tiles.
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
    /** The coordinator's starting figure (wave 55, round 2): a drawn shape filling at least half its box may be a pack. */
    const val MIN_FILL = 0.5

    /**
     * The server's limits for one pack build, as numbers the caller reads from its server (the vehicle rule never fetches
     * them). Today's server (`serverlib/.../BuildRoutes.kt`, `submit`, and `GET /build`'s `limits`): [maxSpanDeg] a side of
     * the box, `DYSTOPO_BUILD_MAX_SPAN_DEG`, default 3 degrees (`maxSpanDegrees`); [maxTiles] a job, DEM and vector tiles
     * together, `DYSTOPO_BUILD_MAX_TILES`, default 20,000 (`maxTiles`). The pack is built at [minZoom] to [maxZoom] (z8 to
     * z14, the app's `RegionDownload.DEFAULT_MIN_ZOOM` and `DEFAULT_MAX_ZOOM`; vector tiles stop at [osmMaxZoom]), and the
     * tiles are counted as the server counts them ([packTiles]). The app's copies of the defaults are
     * `RegionDownload.MAX_SPAN_DEG` and `TILE_LIMIT`.
     *
     * Not these limits: ADR 0074's direct-mode cap (3,000 vector tiles and 50 MB a download, [AreaLimit.DIRECT_MAX_TILES],
     * [AreaLimit.DIRECT_MAX_BYTES]) is the public vector source's, for tiles without a server, where a large area is saved
     * in parts each started by a tap ([AreaParts]); a server has its own limits, these.
     */
    data class PackLimits(
        val maxSpanDeg: Double = DEFAULT_MAX_SPAN_DEG,
        val maxTiles: Long = DEFAULT_MAX_TILES,
        val minZoom: Int = 8,
        val maxZoom: Int = 14,
        val osmMaxZoom: Int = AreaManifest.OSM_MAX_ZOOM,
    ) {
        fun json(): Map<String, Any?> = linkedMapOf("maxSpanDeg" to maxSpanDeg, "maxTiles" to maxTiles, "minZoom" to minZoom, "maxZoom" to maxZoom)

        companion object {
            /** The server's default `DYSTOPO_BUILD_MAX_SPAN_DEG`. */
            const val DEFAULT_MAX_SPAN_DEG = 3.0

            /** The server's default `DYSTOPO_BUILD_MAX_TILES`, DEM and vector tiles together. */
            const val DEFAULT_MAX_TILES = 20_000L
        }
    }

    /** How a shape is fetched: one server pack of its box, or tiles. */
    enum class Vehicle(val key: String) { PACK("pack"), TILES("tiles") }

    /** Why a shape is tiles, in the order [vehicle] asks (the first that holds is the one given). */
    enum class TilesBecause(val key: String) {
        /** No server is configured: direct mode fetches tiles from the public sources. */
        NO_SERVER("noServer"),

        /** A country or a state picked by name: always tiles (ADR 0079's amendment of 2026-12-05). */
        NAMED_REGION("namedRegion"),

        /** Not the full detail: a pack is built at the full detail's zooms alone. */
        NOT_FULL_DETAIL("notFullDetail"),

        /** A corridor along a line (a trip's): not a drawn rectangle, polygon or circle. */
        NOT_DRAWN("notDrawn"),

        /** The box is wider or taller than the server's [PackLimits.maxSpanDeg]. */
        BOX_TOO_WIDE("boxTooWide"),

        /** The box needs more than the server's [PackLimits.maxTiles] tiles. */
        BOX_TOO_MANY_TILES("boxTooManyTiles"),

        /** The shape fills less than [MIN_FILL] of its box (a thin or diagonal shape: a pack would fetch mostly elsewhere). */
        THIN("thin"),
    }

    /**
     * The rule's answer: [vehicle], why tiles ([because], null for a pack), the shape's [fill] of its [box], and the tiles a pack
     * of the box would take ([packTiles], counted as the server counts them; 0 with no server).
     */
    class VehicleChoice(val vehicle: Vehicle, val because: TilesBecause?, val fill: Double, val box: PackBounds, val packTiles: Long) {
        val isPack: Boolean get() = vehicle == Vehicle.PACK

        /** For a debug route (`GET /areas/picker`'s `vehicle` and `fill`, T445). */
        fun json(): Map<String, Any?> = linkedMapOf(
            "vehicle" to vehicle.key, "because" to because?.key, "fill" to round3(fill), "box" to box.toList(), "packTiles" to packTiles,
        )
    }

    /**
     * The vehicle rule for [area] (the editor's shape at its detail). [limits] are the server's pack limits, null when no server
     * is configured (always tiles). [named] says the shape is a country or a state picked by name; by default it is found
     * from the shape ([namedOf]). [minFill] is [MIN_FILL] unless a measurement moves it.
     */
    fun vehicle(area: AreaOfInterest, limits: PackLimits?, named: Boolean = namedOf(area.shape) != null, minFill: Double = MIN_FILL): VehicleChoice {
        val box = area.bounds
        val f = fill(area.shape)
        fun tiles(why: TilesBecause, n: Long = 0L) = VehicleChoice(Vehicle.TILES, why, f, box, n)
        if (limits == null) return tiles(TilesBecause.NO_SERVER)
        if (named) return tiles(TilesBecause.NAMED_REGION)
        if (AreaDetail.of(area) != AreaDetail.FULL) return tiles(TilesBecause.NOT_FULL_DETAIL)
        val s = area.shape
        if (s is AreaShape.Corridor && s.points.size > 1) return tiles(TilesBecause.NOT_DRAWN)
        if (box.maxLon - box.minLon > limits.maxSpanDeg || box.maxLat - box.minLat > limits.maxSpanDeg) return tiles(TilesBecause.BOX_TOO_WIDE)
        val n = packTiles(box, limits)
        if (n > limits.maxTiles) return tiles(TilesBecause.BOX_TOO_MANY_TILES, n)
        if (f < minFill) return tiles(TilesBecause.THIN, n)
        return VehicleChoice(Vehicle.PACK, null, f, box, n)
    }

    /**
     * The tiles a pack build of [box] writes at [limits]' zooms, as the server counts them (`BuildRoutes.submit`'s
     * `countTiles`, the app's `RegionDownload.tileCount`): per zoom the tile range the box touches, once for the elevation and
     * once more for the vector tiles up to [PackLimits.osmMaxZoom].
     */
    fun packTiles(box: PackBounds, limits: PackLimits): Long {
        fun count(z: Int): Long {
            val n = 1 shl z
            val x0 = floor(WebMercator.lonToX(box.minLon, z)).toInt().coerceIn(0, n - 1)
            val x1 = floor(WebMercator.lonToX(box.maxLon, z)).toInt().coerceIn(0, n - 1)
            val y0 = floor(WebMercator.latToY(box.maxLat, z)).toInt().coerceIn(0, n - 1)
            val y1 = floor(WebMercator.latToY(box.minLat, z)).toInt().coerceIn(0, n - 1)
            return (x1 - x0 + 1).toLong() * (y1 - y0 + 1)
        }
        var total = 0L
        for (z in limits.minZoom..limits.maxZoom) {
            val c = count(z)
            total += c
            if (z <= limits.osmMaxZoom) total += c
        }
        return total
    }

    /**
     * How much of its box ([AreaOfInterest.bounds]) [shape] fills, 0 to 1, by area on the sphere: a box 1; a polygon its rings'
     * area by even-odd ([PolygonRings.areaM2]), grown by a buffer as perimeter times buffer plus the buffer's disc (exact for
     * a convex polygon, a little high otherwise); a circle (a one-point corridor) its disc; a corridor along a line its length
     * times twice the buffer plus the disc (a little high where it bends). The box of a circle or a buffered shape is grown at
     * its poleward edge's latitude, so a circle fills a little under pi / 4.
     */
    fun fill(shape: AreaShape): Double {
        val box = AreaOfInterest(shape, 0, 0).bounds
        val m2 = when (shape) {
            is AreaShape.Box -> return 1.0
            is AreaShape.Polygon -> {
                val b = shape.bufferM
                val inner = PolygonRings.areaM2(shape.rings)
                if (b <= 0.0) inner else inner + shape.rings.sumOf { Polyline.lengthM(it + it.first()) } * b + PI * b * b
            }
            is AreaShape.Corridor -> {
                val b = shape.bufferM
                PI * b * b + 2 * b * Polyline.lengthM(shape.points)
            }
        }
        // The rings' area is on [PolygonRings]' sphere; a corridor's buffer is grown into degrees on the web sphere
        // ([AreaOfInterest.M_PER_DEG]), so its box is measured there (else a circle would fill more than pi / 4).
        val boxM2 = boxAreaM2(box, if (shape is AreaShape.Corridor) WEB_R else SPHERE_R)
        if (boxM2 <= 0.0) return 0.0
        return (m2 / boxM2).coerceIn(0.0, 1.0)
    }

    /** The area of [box] on a sphere of radius [r] ([PolygonRings]' by default), in square metres. */
    fun boxAreaM2(box: PackBounds, r: Double = SPHERE_R): Double =
        r * r * (box.maxLon - box.minLon) * PI / 180 * (sin(box.maxLat * PI / 180) - sin(box.minLat * PI / 180))

    /** [PolygonRings]' sphere, metres. */
    private const val SPHERE_R = 6371008.8

    /** The web tiles' sphere, metres ([AreaOfInterest.M_PER_DEG]). */
    private const val WEB_R = 6378137.0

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

    private fun round3(d: Double) = kotlin.math.round(d * 1000) / 1000
}
