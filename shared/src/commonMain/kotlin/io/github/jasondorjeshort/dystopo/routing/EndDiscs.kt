package io.github.jasondorjeshort.dystopo.routing

import io.github.jasondorjeshort.dystopo.geo.WebMercator
import io.github.jasondorjeshort.dystopo.gpx.TrackStats
import io.github.jasondorjeshort.dystopo.mvt.Geometry
import io.github.jasondorjeshort.dystopo.mvt.MvtDecoder
import io.github.jasondorjeshort.dystopo.pmtiles.TileIds
import io.github.jasondorjeshort.dystopo.search.LayerFilter
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/**
 * T432 (ADR 0073, layer A): the end discs. Where an area kept as tiles is too large for one graph on the phone (its A does
 * not fit the heap), a route's end gets a graph of the area's deepest-zoom tiles within a radius of it, built at route time:
 * R = [START_M], halved down to [MIN_M] while its build does not fit, doubled up to [MAX_M] while it reaches no
 * primary-or-larger road ([TileStats.major]). A disc that does not fit at [MIN_M] is refused ([DiscPlan.refused]: the card's
 * "too dense" sentence). Pure: the tiles held, their reads and the heap limit come in as functions, so the sizing is tested
 * offline and the phone and `devtool route area` share it.
 */
object EndDiscs {
    const val START_M = 5_000.0
    const val MIN_M = 1_000.0
    const val MAX_M = 40_000.0

    /** Discs kept built at once, least recently used dropped first (ADR 0073: an LRU of four inside the routing cache budget). */
    const val KEEP = 4

    /** What one tile adds to a disc: its routable vertices (the heap estimate grows with them) and whether it holds a primary-or-larger road. */
    data class TileStats(val vertices: Long, val major: Boolean) {
        companion object {
            val EMPTY = TileStats(0, false)

            /** One tile's [TileStats] from its MVT bytes (null or undecodable: [EMPTY]), as [RoutingGraphBuilder] reads it. */
            fun of(bytes: ByteArray?, openMapTiles: Boolean = true): TileStats {
                if (bytes == null) return EMPTY
                return try {
                    var n = 0L
                    var major = false
                    for (layer in MvtDecoder.decode(LayerFilter.filter(bytes, setOf(RoutingGraphBuilder.LAYER))).layers) {
                        if (layer.name != RoutingGraphBuilder.LAYER) continue
                        for (f in layer.features) {
                            val g = f.geometry as? Geometry.Lines ?: continue
                            val a = WayAttrs.of(f.properties, openMapTiles) ?: continue
                            if (a.cls.code >= WayClass.PRIMARY.code) major = true
                            for (line in g.lines) n += line.size
                        }
                    }
                    TileStats(n, major)
                } catch (e: IllegalArgumentException) {
                    EMPTY
                }
            }
        }
    }

    /** One size tried: its radius, the tiles held within it, their vertices, the build's estimate, whether it fit and reached a major road. */
    data class Step(val radiusM: Double, val tiles: Int, val vertices: Long, val estimateBytes: Long, val fits: Boolean, val major: Boolean) {
        fun json(): Map<String, Any?> = linkedMapOf(
            "radiusM" to radiusM, "tiles" to tiles, "vertices" to vertices, "estimateBytes" to estimateBytes, "fits" to fits, "major" to major,
        )
    }

    /**
     * The disc chosen around ([lat], [lon]): [radiusM] and its [tiles] (ids at [zoom]), or [refused] when even [MIN_M] does not
     * fit. [steps] lists every size tried, in order.
     */
    data class DiscPlan(
        val lat: Double, val lon: Double, val zoom: Int, val radiusM: Double, val tiles: List<Long>, val vertices: Long,
        val estimateBytes: Long, val major: Boolean, val refused: Boolean, val steps: List<Step>,
    ) {
        fun json(): Map<String, Any?> = linkedMapOf(
            "lat" to lat, "lon" to lon, "zoom" to zoom, "radiusM" to radiusM, "tiles" to tiles.size, "vertices" to vertices,
            "estimateBytes" to estimateBytes, "major" to major, "refused" to refused, "steps" to steps.map { it.json() },
        )
    }

    /** The heap a disc of [vertices] routable vertices may take to build ([RoutingGraphBuilder.estimatePeakBytes]). */
    fun estimateBytes(vertices: Long): Long = RoutingGraphBuilder.estimatePeakBytes(vertices)

    /** Tile ids at [z] whose square comes within [radiusM] of ([lat], [lon]) and that [held] says are there, in id order. */
    fun tilesWithin(lat: Double, lon: Double, radiusM: Double, z: Int, held: (Int, Int) -> Boolean): List<Long> {
        val n = 1 shl z
        val dLat = radiusM / 111_195.0
        val dLon = radiusM / (111_195.0 * max(0.01, cos(lat * PI / 180)))
        val x0 = floor(WebMercator.lonToX(lon - dLon, z)).toInt().coerceIn(0, n - 1)
        val x1 = floor(WebMercator.lonToX(lon + dLon, z)).toInt().coerceIn(0, n - 1)
        val y0 = floor(WebMercator.latToY((lat + dLat).coerceAtMost(85.0), z)).toInt().coerceIn(0, n - 1)
        val y1 = floor(WebMercator.latToY((lat - dLat).coerceAtLeast(-85.0), z)).toInt().coerceIn(0, n - 1)
        val out = ArrayList<Long>()
        for (y in y0..y1) for (x in x0..x1) {
            if (!held(x, y)) continue
            if (distanceToTileM(lat, lon, z, x, y) <= radiusM) out += TileIds.fromZxy(z, x, y)
        }
        return out.sorted()
    }

    /** Metres from ([lat], [lon]) to the nearest point of tile [z]/[x]/[y] (0 inside it). */
    fun distanceToTileM(lat: Double, lon: Double, z: Int, x: Int, y: Int): Double {
        val west = WebMercator.xToLon(x.toDouble(), z)
        val east = WebMercator.xToLon(x + 1.0, z)
        val north = WebMercator.yToLat(y.toDouble(), z)
        val south = WebMercator.yToLat(y + 1.0, z)
        val clat = lat.coerceIn(south, north)
        val clon = lon.coerceIn(west, east)
        return TrackStats.distanceM(lat, lon, clat, clon)
    }

    /**
     * Sizes the disc around ([lat], [lon]) at zoom [z] (ADR 0073): R = [START_M], halved (to [MIN_M] at least) while
     * [fits] refuses its estimate; then doubled (to [MAX_M] at most) while it reaches no major road and the larger disc fits.
     * [held] says which tiles the area holds; [stats] reads one (called at most once per tile; the caller may cache).
     */
    fun plan(lat: Double, lon: Double, z: Int, held: (Int, Int) -> Boolean, stats: (Int, Int) -> TileStats, fits: (Long) -> Boolean): DiscPlan {
        val memo = HashMap<Long, TileStats>()
        fun statsOf(id: Long): TileStats = memo.getOrPut(id) { val t = TileIds.toZxy(id); stats(t.x, t.y) }
        val steps = ArrayList<Step>()
        fun step(r: Double): Pair<Step, List<Long>> {
            val ids = tilesWithin(lat, lon, r, z, held)
            var v = 0L
            var major = false
            for (id in ids) { val s = statsOf(id); v += s.vertices; major = major || s.major }
            val est = estimateBytes(v)
            return Step(r, ids.size, v, est, fits(est), major).also { steps += it } to ids
        }
        var r = START_M
        var (cur, ids) = step(r)
        while (!cur.fits) {
            if (r <= MIN_M) return DiscPlan(lat, lon, z, r, emptyList(), cur.vertices, cur.estimateBytes, cur.major, true, steps)
            r = max(MIN_M, r / 2)
            step(r).let { cur = it.first; ids = it.second }
        }
        while (!cur.major && r < MAX_M) {
            val (next, nextIds) = step(min(MAX_M, r * 2))
            if (!next.fits) break
            r = next.radiusM; cur = next; ids = nextIds
        }
        return DiscPlan(lat, lon, z, r, ids, cur.vertices, cur.estimateBytes, cur.major, false, steps)
    }

    /**
     * Two discs' tiles as one graph when they overlap or touch ([a] and [b] share a tile or a tile border) and the union's
     * estimate [fits]: the route then runs on one network. Null when they stay apart.
     */
    fun union(a: DiscPlan, b: DiscPlan, statsOf: (Long) -> TileStats, fits: (Long) -> Boolean): List<Long>? {
        if (a.refused || b.refused) return null
        val sa = a.tiles.toHashSet()
        val keys = a.tiles.mapTo(HashSet()) { val t = TileIds.toZxy(it); key(t.x, t.y) }
        val touch = b.tiles.any { id ->
            val t = TileIds.toZxy(id)
            (-1..1).any { dy -> (-1..1).any { dx -> key(t.x + dx, t.y + dy) in keys } }
        }
        if (!touch) return null
        val all = (sa + b.tiles).sorted()
        return all.takeIf { fits(estimateBytes(it.sumOf { id -> statsOf(id).vertices })) }
    }

    /**
     * T432, the measure of the junctions across tile borders: the graph's dead ends (nodes with one edge) within [toleranceM]
     * of a border of zoom [z] between two tiles both in [present] (tile keys `x shl 32 or y`), against every node there.
     * Lines that cross a border join when their pieces snap; a dead end on an inner border is a junction that did not.
     */
    fun borderDeadEnds(g: RoutingGraph, z: Int, present: Set<Long>, toleranceM: Double = 1.0): Map<String, Any?> {
        val degree = IntArray(g.nodeCount)
        for (e in 0 until g.edgeCount) { degree[g.edgeFrom[e]]++; degree[g.edgeTo[e]]++ }
        var onBorder = 0
        var dead = 0
        val samples = ArrayList<List<Double>>()
        for (n in 0 until g.nodeCount) {
            val lat = g.nodeLat[n] / 1e6
            val lon = g.nodeLon[n] / 1e6
            val fx = WebMercator.lonToX(lon, z)
            val fy = WebMercator.latToY(lat, z)
            val tileM = WebMercator.EARTH_CIRCUMFERENCE_M * cos(lat * PI / 180) / (1L shl z)
            val dx = min(fx - floor(fx), floor(fx) + 1 - fx) * tileM
            val dy = min(fy - floor(fy), floor(fy) + 1 - fy) * tileM
            if (min(dx, dy) > toleranceM) continue
            // Inner border: the tiles on both sides of it are present.
            val tx = floor(fx).toInt(); val ty = floor(fy).toInt()
            val ox = if (fx - tx < 0.5) -1 else 1
            val oy = if (fy - ty < 0.5) -1 else 1
            val other = if (dx <= dy) key(tx + ox, ty) else key(tx, ty + oy)
            if (key(tx, ty) !in present || other !in present) continue
            onBorder++
            if (degree[n] == 1) { dead++; if (samples.size < 5) samples += listOf(lat, lon) }
        }
        return linkedMapOf("innerBorderNodes" to onBorder, "deadEnds" to dead, "deadEndShare" to if (onBorder == 0) 0.0 else dead.toDouble() / onBorder, "samples" to samples)
    }

    fun key(x: Int, y: Int): Long = (x.toLong() shl 32) or (y.toLong() and 0xFFFFFFFFL)
}
