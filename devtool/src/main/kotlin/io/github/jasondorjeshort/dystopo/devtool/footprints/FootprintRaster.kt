package io.github.jasondorjeshort.dystopo.devtool.footprints

import io.github.jasondorjeshort.dystopo.areas.AreaPoint
import io.github.jasondorjeshort.dystopo.areas.TileCover
import io.github.jasondorjeshort.dystopo.areas.TileSet
import io.github.jasondorjeshort.dystopo.geo.WebMercator
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** A box in degrees, west to east and south to north (never across the antimeridian). */
data class DegreeBox(val west: Double, val south: Double, val east: Double, val north: Double)

/**
 * T446 (ADR 0079 item 8): the rasteriser from a provider's catalogue geometry to a footprint's tile rows ([TileSet]),
 * shared by every reader (T446c's and T447's too). Every function over-states, never under-states: a tile is in when
 * any part of the geometry may lie in it, because the mask is a gate that excludes.
 */
object FootprintRaster {
    /**
     * The tiles of zoom [z] that each box touches: x from the tile holding the west edge to the one holding the east edge,
     * half-open (an edge that falls exactly on a tile edge does not take the next tile), the same for y; latitudes clamp
     * to Web Mercator's range. One-degree cells (Copernicus, 3DEP) go through here.
     */
    fun boxes(boxes: Iterable<DegreeBox>, z: Int): TileSet {
        val t = TileSet(z)
        val n = (1 shl z) - 1
        for (b in boxes) {
            val x0 = floor(WebMercator.lonToX(b.west, z)).toInt().coerceIn(0, n)
            val x1 = (ceil(WebMercator.lonToX(b.east, z)).toInt() - 1).coerceIn(x0, n)
            val y0 = floor(WebMercator.latToY(b.north, z)).toInt().coerceIn(0, n)
            val y1 = (ceil(WebMercator.latToY(b.south, z)).toInt() - 1).coerceIn(y0, n)
            for (y in y0..y1) t.addRow(y, x0, x1)
        }
        return t
    }

    /**
     * The tiles of zoom [z] that polygons touch ([TileCover.polygon] with no buffer: a tile is in when an edge touches it or
     * its centre is inside by even-odd; rings in GeoJSON order, none across the antimeridian).
     */
    fun polygons(rings: List<List<AreaPoint>>, z: Int): TileSet = TileCover.polygon(rings, 0.0, z)

    /**
     * The buffer of a mask: [tiles] whole tiles on every side ([TileSet.dilate]), the simplest form that holds data a
     * provider fills past its outline (swissALTI3D's 1 km tiles across the border). The alternative, a buffer in metres
     * on the polygon before rasterising (`TileCover.polygon`'s `bufferM`), reaches the same tiles at z10 within a tile.
     */
    fun buffer(set: TileSet, tiles: Int): TileSet = set.dilate(tiles)

    /** The tiles of [set] inside [box]'s tiles ([boxes] of the one box): a provider's stated extent cuts the mask. */
    fun clip(set: TileSet, box: DegreeBox): TileSet {
        val b = boxes(listOf(box), set.z).rows()
        val out = TileSet(set.z)
        if (b.isEmpty()) return out
        val y0 = b.first()[0]
        val y1 = b.last()[0]
        val x0 = b.first()[1]
        val x1 = b.first()[2]
        set.forEachRow { y, a, c -> if (y in y0..y1) out.addRow(y, max(a, x0), min(c, x1)) }
        return out
    }

    /**
     * How far the mask reaches past the geometry it was built from, in km: per tile the farthest of a 5 by 5 grid of points
     * on it from [truth], the largest over the tiles ([Overstatement.maxKm]), and the tiles whose centre lies outside
     * ([Overstatement.tilesOutside]). A sample, so the true maximum may be a little larger (at most a fifth of a tile).
     */
    fun overstatement(set: TileSet, truth: Truth): Overstatement {
        var maxKm = 0.0
        var outside = 0
        val steps = 4
        set.forEachRow { y, x0, x1 ->
            for (x in x0..x1) {
                var tileMax = 0.0
                for (i in 0..steps) for (j in 0..steps) {
                    val lon = WebMercator.xToLon(x + i.toDouble() / steps, set.z)
                    val lat = WebMercator.yToLat(y + j.toDouble() / steps, set.z)
                    tileMax = max(tileMax, truth.distanceKm(lon, lat))
                }
                maxKm = max(maxKm, tileMax)
                if (truth.distanceKm(WebMercator.xToLon(x + 0.5, set.z), WebMercator.yToLat(y + 0.5, set.z)) > 0) outside++
            }
        }
        return Overstatement(maxKm, outside)
    }

    data class Overstatement(val maxKm: Double, val tilesOutside: Int)

    /** km per degree of latitude, and of longitude at the equator (WGS84 mean figures; a report figure, not a geodesic). */
    const val KM_PER_DEG_LAT = 110.574
    const val KM_PER_DEG_LON = 111.320

    /** Distance in km from ([lon], [lat]) to [b], 0 inside, on a local flat projection at [lat]. */
    fun distanceToBoxKm(lon: Double, lat: Double, b: DegreeBox): Double {
        val dx = max(max(b.west - lon, 0.0), lon - b.east) * KM_PER_DEG_LON * cos(lat * PI / 180)
        val dy = max(max(b.south - lat, 0.0), lat - b.north) * KM_PER_DEG_LAT
        return sqrt(dx * dx + dy * dy)
    }
}

/** The geometry a mask was built from, as a distance: 0 inside, else km to the nearest part of it. */
fun interface Truth {
    fun distanceKm(lon: Double, lat: Double): Double
}

/** One-degree cells keyed by their south-west corner as a [Truth]; a point more than two cells from every cell reads 999 km. */
class CellTruth(cells: Iterable<DegreeBox>) : Truth {
    private val keys: Set<Long> = cells.map { key(floor(it.south).toInt(), floor(it.west).toInt()) }.toSet()

    private fun key(lat: Int, lon: Int) = lat.toLong() * 1000 + lon

    override fun distanceKm(lon: Double, lat: Double): Double {
        val la = floor(lat).toInt()
        val lo = floor(lon).toInt()
        if (key(la, lo) in keys) return 0.0
        var best = 999.0
        for (dy in -2..2) for (dx in -2..2) {
            if (key(la + dy, lo + dx) !in keys) continue
            val b = DegreeBox((lo + dx).toDouble(), (la + dy).toDouble(), (lo + dx + 1).toDouble(), (la + dy + 1).toDouble())
            best = min(best, FootprintRaster.distanceToBoxKm(lon, lat, b))
        }
        return best
    }
}

/**
 * Polygons ([rings] by even-odd, as [FootprintRaster.polygons] reads them) cut by [box] as a [Truth]. Outside, the
 * distance is the larger of the distances to the rings' edges and to the box, a lower bound of the distance to their
 * intersection (exact where the box holds the polygons, as swissALTI3D's does).
 */
class PolygonTruth(private val rings: List<List<AreaPoint>>, private val box: DegreeBox?) : Truth {
    private fun inside(lon: Double, lat: Double): Boolean {
        var odd = false
        for (r in rings) {
            var j = r.size - 1
            for (i in r.indices) {
                val a = r[i]
                val b = r[j]
                if ((a.lat > lat) != (b.lat > lat) && lon < a.lon + (lat - a.lat) / (b.lat - a.lat) * (b.lon - a.lon)) odd = !odd
                j = i
            }
        }
        return odd
    }

    private fun edgeKm(lon: Double, lat: Double): Double {
        val kx = FootprintRaster.KM_PER_DEG_LON * cos(lat * PI / 180)
        val ky = FootprintRaster.KM_PER_DEG_LAT
        var best = Double.MAX_VALUE
        for (r in rings) for (i in 0 until r.size - 1) {
            val ax = (r[i].lon - lon) * kx
            val ay = (r[i].lat - lat) * ky
            val bx = (r[i + 1].lon - lon) * kx
            val by = (r[i + 1].lat - lat) * ky
            val dx = bx - ax
            val dy = by - ay
            val l2 = dx * dx + dy * dy
            val t = if (l2 == 0.0) 0.0 else ((-ax * dx - ay * dy) / l2).coerceIn(0.0, 1.0)
            val px = ax + t * dx
            val py = ay + t * dy
            best = min(best, sqrt(px * px + py * py))
        }
        return best
    }

    override fun distanceKm(lon: Double, lat: Double): Double {
        val boxKm = box?.let { FootprintRaster.distanceToBoxKm(lon, lat, it) } ?: 0.0
        val polyKm = if (inside(lon, lat)) 0.0 else edgeKm(lon, lat)
        return max(boxKm, polyKm)
    }
}
