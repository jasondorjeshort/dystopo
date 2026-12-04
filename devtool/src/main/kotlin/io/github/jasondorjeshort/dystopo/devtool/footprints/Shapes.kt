package io.github.jasondorjeshort.dystopo.devtool.footprints

import io.github.jasondorjeshort.dystopo.areas.AreaPoint
import io.github.jasondorjeshort.dystopo.areas.TileSet
import io.github.jasondorjeshort.dystopo.boundaries.Countries
import kotlin.math.max
import kotlin.math.min

/** One polygon: its outer ring, then its holes (GeoJSON order, inside by even-odd within the polygon alone). */
typealias Polygon = List<List<AreaPoint>>

/**
 * T446c: what the growing sources' readers share over [FootprintRaster]: a union of polygons that may overlap (project
 * outlines, grid squares), the cut of a mask by a country's outline grown by whole tiles, a grid square of a projection
 * as a ring in degrees, and the share of a country a mask covers (the `fixed` rule of ADR 0079 item 8, amended
 * 2026-12-03: `fixed` only at 99 percent or more).
 */
object Shapes {
    /**
     * The tiles of [polygons], each rasterised alone and the results joined: two polygons that overlap stay inside
     * (even-odd across all rings at once would read their overlap as a hole and could drop a tile no edge touches).
     */
    fun union(polygons: Iterable<Polygon>, z: Int): TileSet {
        val t = TileSet(z)
        for (p in polygons) FootprintRaster.polygons(p, z).forEachRow { y, x0, x1 -> t.addRow(y, x0, x1) }
        return t
    }

    /** The tiles in both [a] and [b] (same zoom). */
    fun intersect(a: TileSet, b: TileSet): TileSet {
        require(a.z == b.z) { "masks of zoom ${a.z} and ${b.z}" }
        val spans = HashMap<Int, ArrayList<Int>>()
        b.forEachRow { y, x0, x1 -> spans.getOrPut(y) { ArrayList() }.apply { add(x0); add(x1) } }
        val out = TileSet(a.z)
        a.forEachRow { y, x0, x1 ->
            val s = spans[y] ?: return@forEachRow
            var i = 0
            while (i < s.size) {
                val lo = max(x0, s[i])
                val hi = min(x1, s[i + 1])
                if (lo <= hi) out.addRow(y, lo, hi)
                i += 2
            }
        }
        return out
    }

    /**
     * The square from ([x0], [y0]) to ([x1], [y1]) in a projection's metres (x east, y north) as a closed ring in degrees,
     * counter-clockwise, each edge cut into [steps] parts so a curved edge stays within a few hundred metres of the true
     * one; [inverse] maps (easting, northing) to (lat, lon).
     */
    fun projectedSquare(x0: Double, y0: Double, x1: Double, y1: Double, steps: Int, inverse: (Double, Double) -> Pair<Double, Double>): List<AreaPoint> {
        val pts = ArrayList<AreaPoint>(4 * steps + 1)
        fun at(x: Double, y: Double) { val (lat, lon) = inverse(x, y); pts += AreaPoint(lat, lon) }
        for (i in 0 until steps) at(x0 + (x1 - x0) * i / steps, y0)
        for (i in 0 until steps) at(x1, y0 + (y1 - y0) * i / steps)
        for (i in 0 until steps) at(x1 - (x1 - x0) * i / steps, y1)
        for (i in 0 until steps) at(x0, y1 - (y1 - y0) * i / steps)
        pts += pts.first()
        return pts
    }

    /** The bundled outlines of the countries [codes] (`Countries`, Natural Earth 1:50m), every ring. */
    fun countryRings(codes: List<String>): List<List<AreaPoint>> =
        codes.flatMap { code -> (Countries.byCode(code) ?: error("no bundled country $code")).rings }

    /** The tiles of zoom [z] the countries [codes] touch (their outlines, no buffer). */
    fun countryMask(codes: List<String>, z: Int): TileSet = FootprintRaster.polygons(countryRings(codes), z)

    /**
     * [tiles] cut by the countries [codes] grown by [bufferTiles] whole tiles: the catalogue's geometry kept only near
     * the country, since these providers' data ends at their border (or is masked there by the source) while their
     * grids and project outlines reach past it.
     */
    fun cutByCountry(tiles: TileSet, codes: List<String>, bufferTiles: Int): TileSet =
        intersect(tiles, FootprintRaster.buffer(countryMask(codes, tiles.z), bufferTiles))

    /** The share 99 percent or more of which makes a source `fixed` (ADR 0079 item 8 as amended 2026-12-03). */
    const val FIXED_SHARE = 0.99

    /**
     * The `fixed` rule's figures for a mask [tiles] over the countries [codes]: the country's tiles, the share of them in
     * the mask (0 to 1, rounded to 4 places) and `fixed` or `ongoing`, as report fields.
     */
    fun countryShare(tiles: TileSet, codes: List<String>): Map<String, Any?> {
        val country = countryMask(codes, tiles.z)
        val held = intersect(tiles, country).size
        val share = if (country.size == 0) 0.0 else held.toDouble() / country.size
        return linkedMapOf(
            "country" to codes, "countryTiles" to country.size, "countryTilesHeld" to held,
            "countryShare" to Math.round(share * 10_000) / 10_000.0,
            "lifecycleByRule" to if (share >= FIXED_SHARE) "fixed" else "ongoing",
        )
    }
}

/**
 * Polygons that may overlap ([Polygon]s, each by even-odd within itself) as a [Truth]: 0 inside any, else the km to the
 * nearest edge of any. Each polygon's box prunes the search, so a mask of several hundred project outlines is measured
 * in seconds.
 */
class PolygonsTruth(polygons: List<Polygon>) : Truth {
    private class Part(val truth: PolygonTruth, val box: DegreeBox)

    private val parts = polygons.filter { p -> p.isNotEmpty() && p[0].size >= 4 }.map { p ->
        val pts = p[0]
        Part(PolygonTruth(p, null), DegreeBox(pts.minOf { it.lon }, pts.minOf { it.lat }, pts.maxOf { it.lon }, pts.maxOf { it.lat }))
    }

    override fun distanceKm(lon: Double, lat: Double): Double {
        val order = parts.map { it to FootprintRaster.distanceToBoxKm(lon, lat, it.box) }.sortedBy { it.second }
        var best = Double.MAX_VALUE
        for ((part, boxKm) in order) {
            if (boxKm > best) break
            best = min(best, part.truth.distanceKm(lon, lat))
            if (best == 0.0) break
        }
        return if (best == Double.MAX_VALUE) 999.0 else best
    }
}

/** The intersection of several geometries as a [Truth]: the largest of their distances, a lower bound of the true one. */
class AllOf(private vararg val truths: Truth) : Truth {
    override fun distanceKm(lon: Double, lat: Double): Double = truths.maxOf { it.distanceKm(lon, lat) }
}
