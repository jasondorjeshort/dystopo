package io.github.jasondorjeshort.dystopo.devtool.footprints

import io.github.jasondorjeshort.dystopo.areas.AreaPoint
import io.github.jasondorjeshort.dystopo.areas.TileSet
import io.github.jasondorjeshort.dystopo.boundaries.Countries
import io.github.jasondorjeshort.dystopo.boundaries.RingCodec
import io.github.jasondorjeshort.dystopo.boundaries.Regions
import io.github.jasondorjeshort.dystopo.devtool.CountriesCommand
import io.github.jasondorjeshort.dystopo.areas.Polyline
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max

/**
 * T447 (ADR 0079 item 11): the named regions (`shared/.../boundaries/Regions.kt`, `resources/boundaries/regions.txt`)
 * built from Natural Earth's admin 1 ([NaturalEarthAdmin1]) by `devtool footprints --regions`.
 *
 * - **Which states ship:** every admin 1 row of a country (`adm0_a3`, the bundled [Countries]) whose area, measured on
 *   its bundled 1:50m outline ([CountriesCommand.areaKm2]), passes [THRESHOLD_KM2]; a smaller country is itself a
 *   download the size of a state. When the masks or the outlines pass their budget ([MASK_BUDGET], [OUTLINE_BUDGET],
 *   uncompressed bytes of the file counted apart: a line's last field is its mask, everything else, header included,
 *   is outline), the smallest country is left out, then the next, until both fit ([fit]); the file's `thresholdKm2` is
 *   then the area of the largest country left out. A row without a name (seven in 5.1.2, unnamed remnants, five of them
 *   in countries past the threshold) has nothing to show in a list and is left out.
 * - **The mask:** the tiles the full-resolution polygons touch ([Shapes.union]) grown by [BUFFER_TILES] whole tiles.
 * - **The outline:** every ring simplified by Douglas-Peucker at one tolerance for every region, [TOLERANCE_M] (5 km),
 *   the rings that collapse below it left out of the drawing ([outline]), on a 1e-3 degree grid
 *   ([Regions.RING_SCALE]); the file's `toleranceM` is the largest measured distance of a source vertex from its outline
 *   plus 80 m for the grid. Measured before choosing (all 73 countries, outlines only): 1 km on the 1e-5 grid
 *   1.70 MB; 2 km 721 kB, 3 km 557 kB, 4 km 461 kB, 5 km 398 kB, 8 km 292 kB on the 1e-3 grid; 5 km is the finest
 *   that fits every country, about two pixels at z6. The alternatives: a tolerance relative to the region's size
 *   (0.5 percent of its box's diagonal: 912 kB, Rhode Island as fine as Texas is coarse) or a vertex budget per region
 *   as the countries have.
 * - **The zoom:** [ZOOMS] are built and each is fitted to the budgets by the threshold; [choose] ships the one whose
 *   overreach (the farthest a mask tile reaches past the state, [FootprintRaster.overstatement]) is the smaller at the
 *   [MEASURED] states. The alternative, the zoom that keeps more countries, would ship z10 with every country past
 *   300,000 km2 at about twice the overreach.
 */
object RegionMasks {
    const val THRESHOLD_KM2 = 300_000.0
    const val MASK_BUDGET = 400_000
    const val OUTLINE_BUDGET = 400_000
    const val BUFFER_TILES = 1
    const val TOLERANCE_M = 5000.0
    val ZOOMS = listOf(10, 11)

    /** The states whose overreach the report measures (task T447): Washington, Texas, Rhode Island. */
    val MEASURED = listOf("US-WA", "US-TX", "US-RI")

    /** One admin 1 row prepared: its id, its source polygons (split at 180), its outline and the outline's deviation. */
    class Prepared(val row: NaturalEarthAdmin1.Row, val id: String, val polygons: List<Polygon>, val rings: List<List<AreaPoint>>, val deviationM: Double, val droppedRings: Int)

    /** A region's line at one zoom, and its two sizes (bytes with the newline counted on the outline side). */
    class Line(val prepared: Prepared, val text: String, val mask: TileSet) {
        val maskBytes: Int = text.substring(text.lastIndexOf('\t') + 1).toByteArray().size
        val outlineBytes: Int = text.toByteArray().size + 1 - maskBytes
    }

    /** The countries' areas in km2 from the bundled outlines, by `adm0_a3`. */
    fun countryAreas(): Map<String, Double> = Countries.all.associate { it.code to CountriesCommand.areaKm2(it.rings) }

    /** The polygons of a row with every ring cut at the antimeridian (a no-op on Natural Earth's own data), and the count cut. */
    fun sourcePolygons(row: NaturalEarthAdmin1.Row): Pair<List<Polygon>, Int> {
        var cuts = 0
        val out = row.polygons.map { p ->
            p.flatMap { r ->
                val pieces = CountriesCommand.splitAtAntimeridian(CountriesCommand.densifyPolarEdges(r))
                if (pieces.size != 1) cuts++
                pieces
            }
        }
        return out to cuts
    }

    /**
     * The outline of [polygons] at [toleranceM]: each ring simplified by Douglas-Peucker (`Polyline.simplify`), a ring
     * that collapses below the tolerance (an islet, a sliver) left out of the outline (the mask still holds it), except
     * that a region whose every ring collapses keeps its largest as a triangle ([CountriesCommand.simplifyRing]); on the
     * [Regions.RING_SCALE] grid, outer rings counter-clockwise, holes clockwise. Returns the rings, the largest distance of
     * a kept ring's source vertex from it in metres, and the rings left out.
     */
    fun outline(polygons: List<Polygon>, toleranceM: Double): Triple<List<List<AreaPoint>>, Double, Int> {
        var worst = 0.0
        var dropped = 0
        val out = ArrayList<List<AreaPoint>>()
        fun add(ring: List<AreaPoint>, kept: List<AreaPoint>, outer: Boolean) {
            val q = ArrayList<AreaPoint>()
            for (pt in CountriesCommand.densifyLongEdges(kept)) {
                val v = AreaPoint(RingCodec.quantize(pt.lat, Regions.RING_SCALE) / Regions.RING_SCALE, RingCodec.quantize(pt.lon, Regions.RING_SCALE) / Regions.RING_SCALE)
                if (q.isEmpty() || q.last() != v) q += v
            }
            if (q.first() != q.last()) q += q.first()
            val a = CountriesCommand.signedArea(q)
            if (q.size < 4 || a == 0.0) { dropped++; return }
            worst = max(worst, CountriesCommand.deviationM(ring, kept))
            out += if ((a > 0) == outer) q else q.asReversed().toList()
        }
        for (p in polygons) for ((i, ring) in p.withIndex()) {
            val kept = Polyline.simplify(ring, toleranceM)
            if (kept.size < 4) { dropped++; continue }
            add(ring, kept, i == 0)
        }
        if (out.isEmpty()) {
            val largest = polygons.map { it.first() }.maxBy { abs(CountriesCommand.signedArea(it)) }
            dropped--
            add(largest, CountriesCommand.simplifyRing(largest, toleranceM), true)
        }
        return Triple(out, worst, dropped)
    }

    fun prepare(row: NaturalEarthAdmin1.Row, id: String, toleranceM: Double = TOLERANCE_M): Prepared {
        val (polygons, _) = sourcePolygons(row)
        val (rings, worst, dropped) = outline(polygons, toleranceM)
        return Prepared(row, id, polygons, rings, worst, dropped)
    }

    fun mask(polygons: List<Polygon>, z: Int): TileSet = FootprintRaster.buffer(Shapes.union(polygons, z), BUFFER_TILES)

    fun line(p: Prepared, z: Int): Line {
        val m = mask(p.polygons, z)
        return Line(p, Regions.line(p.id, p.row.country, p.row.name, p.row.type, p.rings, m), m)
    }

    /** The result of fitting one zoom's lines to the budgets. */
    class Fit(val z: Int, val kept: List<String>, val leftOut: List<String>, val thresholdKm2: Double, val lines: List<Line>, val maskBytes: Long, val outlineBytes: Long)

    /**
     * Drops the smallest countries of [candidates] (codes with their areas, all past [THRESHOLD_KM2]) until the masks and
     * the outlines of the rest fit; [headerBytes] counts on the outline side.
     */
    fun fit(z: Int, candidates: Map<String, Double>, lines: Map<String, List<Line>>, headerBytes: Int): Fit {
        val order = candidates.entries.sortedWith(compareBy({ it.value }, { it.key })).map { it.key }
        var from = 0
        fun sums(codes: List<String>) = codes.sumOf { c -> lines[c].orEmpty().sumOf { it.maskBytes.toLong() } } to
            (headerBytes + codes.sumOf { c -> lines[c].orEmpty().sumOf { it.outlineBytes.toLong() } })
        while (from < order.size) {
            val (m, o) = sums(order.subList(from, order.size))
            if (m <= MASK_BUDGET && o <= OUTLINE_BUDGET) break
            from++
        }
        val kept = order.subList(from, order.size)
        val left = order.subList(0, from)
        val threshold = if (left.isEmpty()) THRESHOLD_KM2 else ceil(candidates.getValue(left.last()))
        val (m, o) = sums(kept)
        return Fit(z, kept.sorted(), left.reversed(), threshold, kept.flatMap { lines[it].orEmpty() }, m, o)
    }

    /** The zoom to ship ([RegionMasks]' KDoc): the smaller overreach, each zoom fitted to the budgets by the threshold. */
    fun choose(fits: List<Fit>, overreachKm: Map<Int, Double>): Fit =
        fits.filter { it.kept.isNotEmpty() }.minWithOrNull(compareBy<Fit>({ overreachKm[it.z] ?: Double.MAX_VALUE }, { it.z })) ?: fits.first()

    /** The file's header lines (each ending in a newline). */
    fun header(version: String?, z: Int, toleranceM: Double, thresholdKm2: Double, countries: Int, regions: Int): String = buildString {
        append("# Dystopo's named regions (T447, ADR 0079 item 11), written by `devtool footprints --regions --write`; do not edit.\n")
        append("# Fields, tab-separated: id, country (adm0_a3), name, type (type_en), rings (RingCodec), mask (footprint bands joined by commas).\n")
        append("# format: ").append(Regions.FORMAT).append('\n')
        append("# source: Natural Earth 1:10m Cultural Vectors, Admin 1 - States, Provinces (public domain; naturalearthdata.com)\n")
        append("# version: ").append(version ?: "unknown").append('\n')
        append("# table: ").append(NaturalEarthAdmin1.TABLE).append('\n')
        append("# z: ").append(z).append('\n')
        append("# bufferTiles: ").append(BUFFER_TILES).append('\n')
        append("# toleranceM: ").append(num(toleranceM)).append('\n')
        append("# ringScale: ").append(num(Regions.RING_SCALE)).append('\n')
        append("# thresholdKm2: ").append(num(thresholdKm2)).append('\n')
        append("# countries: ").append(countries).append('\n')
        append("# regions: ").append(regions).append('\n')
    }

    /** Points every 0.01 degree along every edge of [rings] that lie outside [mask]'s tiles (0 when the mask holds the outline). */
    fun outlineOutsideMask(rings: List<List<AreaPoint>>, mask: io.github.jasondorjeshort.dystopo.sources.Footprint): Int {
        var n = 0
        for (r in rings) for (i in 1 until r.size) {
            val a = r[i - 1]
            val b = r[i]
            val steps = max(1, ceil(max(abs(b.lat - a.lat), abs(b.lon - a.lon)) / 0.01).toInt())
            for (k in 0 until steps) {
                val t = k.toDouble() / steps
                if (!mask.covers(a.lon + (b.lon - a.lon) * t, a.lat + (b.lat - a.lat) * t)) n++
            }
        }
        return n
    }

    /** The stored tolerance: the largest measured deviation plus 80 m for the grid (half a 1e-3 degree cell's diagonal), whole metres. */
    fun storedTolerance(lines: List<Line>): Double = ceil(lines.maxOfOrNull { it.prepared.deviationM } ?: 0.0) + 80.0

    private fun num(v: Double): String = if (v == Math.floor(v)) v.toLong().toString() else v.toString()
}
