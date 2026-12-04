package io.github.jasondorjeshort.dystopo.routing

import io.github.jasondorjeshort.dystopo.areas.AreaManifest
import io.github.jasondorjeshort.dystopo.areas.AreaOfInterest
import io.github.jasondorjeshort.dystopo.areas.AreaPoint
import io.github.jasondorjeshort.dystopo.areas.AreaShape
import io.github.jasondorjeshort.dystopo.areas.TileCover
import io.github.jasondorjeshort.dystopo.boundaries.Country
import io.github.jasondorjeshort.dystopo.packs.Sha256
import kotlin.math.PI
import kotlin.math.cos

/**
 * T434 (ADR 0073, "Its data, the roads rows"; ADR 0075): layer B's data and its state, the pure part the phone and T448's route
 * card read.
 *
 * - **A roads row** is the z7 major-roads tiles of one country ([roadsArea]: the country's bundled polygon at [ZOOM] alone, its
 *   simplification tolerance as the buffer, no elevation), kept as an area of its own, shared by every area in that country.
 *   An area download brings the rows of the countries its shape touches ([countriesTouching]); an area held from before offers
 *   them ([Offer]), fetched only on a tap.
 * - **The B file**, [FILE_NAME], is one phone-wide graph built by [RoutingGraphBuilder]'s coarse mode from every z7 tile the
 *   phone's areas hold, rebuilt when [fingerprint] (the tiles present and the versions they were fetched at) changes.
 * - **Its state** ([Status]) is what `GET /route/status` `roads` reports and the route card's Get offer (T448) draws: one of
 *   [HELD], [BUILDING], [MISSING], [REFUSED], [ERROR], with the rows held, the rows offered and the size a Get would fetch.
 */
object RoadsLayer {
    /** The zoom of the roads rows and of B ([RoutingGraphBuilder.COARSE_ZOOM]). */
    const val ZOOM = RoutingGraphBuilder.COARSE_ZOOM

    /** The B file's name (in the app's routing folder). */
    const val FILE_NAME = "roads-z7-graph.idx"

    /** B is built and current: long routes may use it. */
    const val HELD = "held"
    /** B is being measured, waiting for the heap guard, or built (also: its file is being read). */
    const val BUILDING = "building"
    /** The phone holds no z7 roads tile: nothing to build (the card offers Get). */
    const val MISSING = "missing"
    /** The heap guard refused B's build (ADR 0073, Refusals: lifted by a retry or `POST /route/build?roads=1&force=1`). */
    const val REFUSED = "roads_refused"
    /** The build failed (its `error` says why). */
    const val ERROR = "error"
    /** Tiles held but nothing built yet this session (the first long route, or a download that added tiles, builds it). */
    const val STALE = "stale"

    val STATES = listOf(HELD, BUILDING, MISSING, REFUSED, ERROR, STALE)

    /** A country whose roads row the phone lacks while an area it holds touches it: what Get fetches. */
    data class Offer(val country: String, val name: String, val tiles: Int, val bytes: Long) {
        fun json(): Map<String, Any?> = linkedMapOf("country" to country, "name" to name, "tiles" to tiles, "bytes" to bytes)
    }

    /**
     * B's state for `GET /route/status` `roads` and the route card (T448): [state] one of [STATES]; [rows] the countries whose row
     * is held (whole or in part); [offers] the rows a Get would fetch and [getBytes] their sum (null when none is offered);
     * [tiles] the z7 tiles present; the build's figures when one ran; [needBytes] the estimate a refusal could not fit.
     */
    data class Status(
        val state: String,
        val tiles: Int = 0,
        val rows: List<String> = emptyList(),
        val offers: List<Offer> = emptyList(),
        val nodes: Int? = null,
        val edges: Int? = null,
        val fileBytes: Long? = null,
        val buildMs: Long? = null,
        val loadMs: Long? = null,
        val peakHeapBytes: Long? = null,
        val heapStartBytes: Long? = null,
        val estimateBytes: Long? = null,
        val needBytes: Long? = null,
        val fingerprint: String? = null,
        val builtFingerprint: String? = null,
        val error: String? = null,
    ) {
        /** What a Get of every offered row would fetch, about; null when nothing is offered. */
        val getBytes: Long? get() = offers.takeIf { it.isNotEmpty() }?.sumOf { it.bytes }

        /** Whether a long route may use B now. */
        val held: Boolean get() = state == HELD

        fun json(): Map<String, Any?> = linkedMapOf(
            "state" to state, "held" to held, "tiles" to tiles, "rows" to rows, "offers" to offers.map { it.json() }, "getBytes" to getBytes,
            "nodes" to nodes, "edges" to edges, "fileBytes" to fileBytes, "buildMs" to buildMs, "loadMs" to loadMs,
            "peakHeapBytes" to peakHeapBytes, "heapStartBytes" to heapStartBytes, "estimateBytes" to estimateBytes, "needBytes" to needBytes,
            "fingerprint" to fingerprint, "builtFingerprint" to builtFingerprint, "error" to error,
        )
    }

    /** Country [c]'s roads row: its rings at [ZOOM] alone, named by the country, its tolerance as the buffer; null as no area can hold it. */
    fun roadsArea(c: Country): AreaOfInterest? = try {
        AreaOfInterest(AreaShape.Polygon(c.rings.map { AreaOfInterest.openRing(it) }, c.toleranceM), ZOOM, ZOOM, c.name)
    } catch (e: IllegalArgumentException) {
        null
    }

    /** Whether [a] is at the roads rows' zooms ([ZOOM] alone): such an area feeds B and never layer A (ADR 0075). */
    fun roadsOnly(a: AreaOfInterest): Boolean = a.minZoom == ZOOM && a.maxZoom == ZOOM

    /**
     * The margin of a roads row's manifest: none. A row is the country's tiles alone (the neighbour's row holds the rest); one tile
     * of margin, as other areas take, made the United States 525 tiles instead of 331 and two downloads instead of one.
     */
    const val MARGIN = 0

    /** The z7 tiles of [area]'s manifest ([MARGIN]), and their estimated bytes. */
    fun estimate(area: AreaOfInterest): Pair<Int, Long> {
        val n = TileCover.of(area, ZOOM, MARGIN).size
        return n to n * AreaManifest.estimate(AreaManifest.ROUTE_OSM, ZOOM)
    }

    /**
     * B's fingerprint: the z7 tile ids present ([tiles], any order) and the content versions they were fetched at ([versions],
     * one string per holding). Pure: the same tiles at the same versions give the same fingerprint.
     */
    fun fingerprint(tiles: Collection<Long>, versions: Collection<String>): String {
        val text = "z$ZOOM|" + tiles.sorted().joinToString(",") + "|" + versions.sorted().joinToString(";")
        return "roads:${tiles.size}:" + Sha256.hex(text.encodeToByteArray()).take(16)
    }

    // ---- The countries an area's shape touches ----

    /**
     * The countries of [countries] that [area]'s shape touches (its buffer included, about): a point of the shape inside one, a
     * point of one inside the shape, or an edge of each crossing. In [countries]' order. Pure.
     */
    fun countriesTouching(area: AreaOfInterest, countries: List<Country>): List<Country> {
        val shape = Outline.of(area)
        return countries.filter { c -> boxesMeet(shape, c) && touches(shape, c) }
    }

    /**
     * An area's outline for [countriesTouching]: [points] (its vertices, and for a buffer eight points around each at that
     * distance), [edges] (closed rings for a polygon or a box; the line for a corridor) and [closed] (an inside to test).
     */
    private class Outline(val points: List<AreaPoint>, val edges: List<List<AreaPoint>>, val closed: Boolean, val west: Double, val south: Double, val east: Double, val north: Double) {
        companion object {
            fun of(area: AreaOfInterest): Outline {
                val b = area.bounds
                return when (val s = area.shape) {
                    is AreaShape.Box -> {
                        val ring = listOf(AreaPoint(s.south, s.west), AreaPoint(s.south, s.east), AreaPoint(s.north, s.east), AreaPoint(s.north, s.west))
                        Outline(ring, listOf(ring + ring.first()), true, b.minLon, b.minLat, b.maxLon, b.maxLat)
                    }
                    is AreaShape.Corridor -> Outline(grown(s.points, s.bufferM), listOf(s.points), false, b.minLon, b.minLat, b.maxLon, b.maxLat)
                    is AreaShape.Polygon -> Outline(grown(s.rings.flatten(), s.bufferM), s.rings.map { it + it.first() }, true, b.minLon, b.minLat, b.maxLon, b.maxLat)
                }
            }

            /** [pts], and with a buffer eight points around each (thinned to about [MAX_GROWN] vertices first). */
            private fun grown(pts: List<AreaPoint>, bufferM: Double): List<AreaPoint> {
                if (bufferM <= 0.0) return pts
                val step = maxOf(1, pts.size / MAX_GROWN)
                val out = ArrayList<AreaPoint>(pts.size + pts.size / step * 8)
                out += pts
                for (i in pts.indices step step) {
                    val p = pts[i]
                    val dLat = bufferM / M_PER_DEG
                    val dLon = bufferM / (M_PER_DEG * cos(p.lat.coerceIn(-85.0, 85.0) * PI / 180))
                    for (k in 0 until 8) {
                        val a = k * PI / 4
                        out += AreaPoint((p.lat + dLat * kotlin.math.sin(a)).coerceIn(-85.05, 85.05), (p.lon + dLon * cos(a)).coerceIn(-180.0, 180.0))
                    }
                }
                return out
            }
        }
    }

    private const val MAX_GROWN = 512
    private const val M_PER_DEG = 111_195.0

    /** Whether the outline's box and the country's (which may run across the antimeridian) meet. */
    private fun boxesMeet(o: Outline, c: Country): Boolean {
        if (o.north < c.south || o.south > c.north) return false
        return if (c.crossesAntimeridian) o.east >= c.west || o.west <= c.east else o.east >= c.west && o.west <= c.east
    }

    private fun insideCountry(c: Country, p: AreaPoint): Boolean {
        var inside = false
        for (ring in c.rings) if (io.github.jasondorjeshort.dystopo.areas.PolygonRings.contains(ring, p.lat, p.lon)) inside = !inside
        return inside
    }

    private fun insideOutline(o: Outline, p: AreaPoint): Boolean {
        if (!o.closed) return false
        if (p.lat < o.south || p.lat > o.north || p.lon < o.west || p.lon > o.east) return false
        var inside = false
        for (ring in o.edges) if (io.github.jasondorjeshort.dystopo.areas.PolygonRings.contains(ring.dropLast(1), p.lat, p.lon)) inside = !inside
        return inside
    }

    private fun touches(o: Outline, c: Country): Boolean {
        if (o.points.any { insideCountry(c, it) }) return true
        // The country's segments within the outline's box: a vertex inside the shape, or an edge crossing one of the shape's.
        for (ring in c.rings) {
            val n = ring.size
            for (i in 0 until n) {
                val a = ring[i]
                val b = ring[(i + 1) % n]
                if (maxOf(a.lat, b.lat) < o.south || minOf(a.lat, b.lat) > o.north || maxOf(a.lon, b.lon) < o.west || minOf(a.lon, b.lon) > o.east) continue
                if (insideOutline(o, a)) return true
                for (e in o.edges) for (k in 0 until e.size - 1) if (cross(a, b, e[k], e[k + 1])) return true
            }
        }
        return false
    }

    /** Whether segments [a]-[b] and [c]-[d] cross or touch (longitude as x, latitude as y). */
    private fun cross(a: AreaPoint, b: AreaPoint, c: AreaPoint, d: AreaPoint): Boolean {
        fun orient(p: AreaPoint, q: AreaPoint, r: AreaPoint): Double = (q.lon - p.lon) * (r.lat - p.lat) - (q.lat - p.lat) * (r.lon - p.lon)
        val d1 = orient(c, d, a)
        val d2 = orient(c, d, b)
        val d3 = orient(a, b, c)
        val d4 = orient(a, b, d)
        if (((d1 > 0 && d2 < 0) || (d1 < 0 && d2 > 0)) && ((d3 > 0 && d4 < 0) || (d3 < 0 && d4 > 0))) return true
        fun on(p: AreaPoint, q: AreaPoint, r: AreaPoint) = minOf(p.lon, q.lon) <= r.lon && r.lon <= maxOf(p.lon, q.lon) && minOf(p.lat, q.lat) <= r.lat && r.lat <= maxOf(p.lat, q.lat)
        return (d1 == 0.0 && on(c, d, a)) || (d2 == 0.0 && on(c, d, b)) || (d3 == 0.0 && on(a, b, c)) || (d4 == 0.0 && on(a, b, d))
    }
}
