package io.github.jasondorjeshort.dystopo.boundaries

import io.github.jasondorjeshort.dystopo.areas.AreaPoint
import io.github.jasondorjeshort.dystopo.areas.TileSet
import io.github.jasondorjeshort.dystopo.sources.Footprint

/** One part of a region's outline as a box in degrees, west to east and south to north, never across the antimeridian. */
data class RegionPart(val west: Double, val south: Double, val east: Double, val north: Double)

/**
 * T447 (ADR 0079 item 11): one named region, a state or province (Natural Earth admin 1 at 1:10m), shipped as a mask of
 * tiles to download and a simplified outline to draw.
 *
 * - [id] is the stable key a want's `region` shape names (T451, wired by T447b): Natural Earth's `iso_3166_2` (`US-WA`)
 *   when that field is well formed (two capital letters, a hyphen, one to three capitals or digits) and no other row of
 *   the admin 1 table carries the same code; otherwise Natural Earth's own `adm1_code` (`PHL-2648`), which is never
 *   empty and unique in the table. Uniqueness is judged over the whole table, not the shipped rows, so an id does not
 *   change when the area threshold moves; a code that later becomes unique in a newer Natural Earth release would change
 *   its row's id, which the build's report counts (`idFallbacks`). Ids are compared ignoring case ([Regions.byId]).
 * - [country] is the row's `adm0_a3`, the key of [Countries] (`Countries.byCode`); [name] is `name`, the one text a user
 *   sees (a row without one is not shipped); [type] is `type_en` (State, Province, Autonomous Province...), for a detail
 *   line, empty where Natural Earth has none.
 * - [rings]: the outline, closed rings in GeoJSON order and inside by even-odd as [Country.rings] are, simplified to the
 *   file's `toleranceM` ([Regions.toleranceM]); for drawing only. No ring crosses the antimeridian (Natural Earth cuts
 *   its polygons at 180).
 * - [parts]: a region that crosses the antimeridian (Chukotka, Alaska's Aleutians) is two parts: when the smallest box
 *   of its rings runs across 180 (the widest gap between the rings' longitudes is not the one across 180, as
 *   `devtool countries` computes a country's box), the rings east of that gap, ending near 180, are the first part and
 *   the rest, from -180, the second; every other region is one part (Antarctica's ring runs round the pole and is
 *   one). Each part is a box that never crosses 180; the parts share the region's id, name and mask, whose tiles simply
 *   lie at both ends of the x range. The alternative, two regions with ids of their own, would make a want name half
 *   of Alaska.
 * - [mask]: the tiles of zoom [Regions.z] the region's full-resolution polygons touch, grown by [Regions.bufferTiles]
 *   whole tiles ([TileSet.dilate]), as a [Footprint] (`source` the id): what a download of the region fetches. It holds
 *   the outline wherever a tile is wider than the outline's tolerance, which is everywhere but the far north and the
 *   Antarctic coast past Web Mercator's 85 degrees (the build reports the points left outside).
 */
class Region internal constructor(
    val id: String,
    val country: String,
    val name: String,
    val type: String,
    private val encodedRings: List<String>,
    private val maskField: String,
    private val z: Int,
    private val ringScale: Double,
    private val version: String,
    private val table: String,
) {
    val rings: List<List<AreaPoint>> by lazy { encodedRings.map { RingCodec.decode(it, ringScale) } }

    val parts: List<RegionPart> by lazy { Regions.parts(rings) }

    val crossesAntimeridian: Boolean get() = parts.size > 1

    val mask: Footprint by lazy { Footprint(id, version, table, Regions.decodeMask(maskField, z)) }

    /** Vertices over all rings, closing points not counted. */
    val vertexCount: Int get() = rings.sumOf { it.size - 1 }

    internal val folded: List<String> by lazy { listOf(TextFold.fold(name), id.lowercase()) }

    override fun toString(): String = "Region($id, $name)"
}

/**
 * T447: the named regions bundled with the app (`resources/boundaries/regions.txt`, written by `devtool footprints
 * --regions --write` from Natural Earth's admin 1 states and provinces at 1:10m; embedded by `:shared:generateSourcesJson`
 * as `RegionsData`). Credit: the registry's `natural-earth` entry ([REGISTRY_ID]). Which countries' states ship is the
 * build's rule (every admin 1 unit of a country whose area passes the file's `thresholdKm2`, raised from 300,000 km2
 * until the masks and the outlines each fit 400 kB); countries themselves are [Countries], not repeated here.
 *
 * The text, format 1: header lines `# key: value` (`format`, `source`, `version`, `table`, `z`, `bufferTiles`,
 * `toleranceM`, `ringScale`, `thresholdKm2`, `countries`, `regions`; other `#` lines are comments), then one line per
 * region, tab-separated: `id`, `country`, `name`, `type`, the rings (space-separated, [RingCodec]'s text on a grid of
 * `ringScale` units a degree, [RING_SCALE]), the mask (its
 * [Footprint] bands, `y n x0 len [gap len]...`, joined by `,`). The mask is the line's last field, so a size count
 * splits there.
 */
object Regions {
    const val REGISTRY_ID = "natural-earth"
    const val FORMAT = 1

    /** The outlines' grid, units a degree (1e-3 degrees, about 111 m, far inside the outlines' tolerance). */
    const val RING_SCALE = 1000.0

    private class Parsed(val header: Map<String, String>, val regions: List<Region>)

    private val parsed: Parsed by lazy { read(RegionsData.TEXT) }

    /** Every bundled region, in the file's order (by country code, then by folded name). */
    val all: List<Region> get() = parsed.regions

    /** The masks' zoom (the file's `z`). */
    val z: Int get() = parsed.header.getValue("z").toInt()

    /** Whole tiles the masks are grown by (`bufferTiles`). */
    val bufferTiles: Int get() = parsed.header.getValue("bufferTiles").toInt()

    /** How far an outline may lie from Natural Earth's, in metres (`toleranceM`). */
    val toleranceM: Double get() = parsed.header.getValue("toleranceM").toDouble()

    /** The country area, km2, a country must pass for its states to ship (`thresholdKm2`). */
    val thresholdKm2: Double get() = parsed.header.getValue("thresholdKm2").toDouble()

    /** The header's value for [key], or null. */
    fun header(key: String): String? = parsed.header[key]

    private val byIds: Map<String, Region> by lazy { all.associateBy { it.id.uppercase() } }

    /** The region whose [Region.id] is [id], any case; null when none. */
    fun byId(id: String): Region? = byIds[id.trim().uppercase()]

    /** The regions of the country [code] (`adm0_a3`, or anything `Countries.byCode` reads), in the file's order. */
    fun ofCountry(code: String): List<Region> {
        val key = Countries.byCode(code)?.code ?: code.trim().uppercase()
        return all.filter { it.country == key }
    }

    /**
     * Regions matching [text] in [Region.name] or [Region.id], ignoring case and accents ([TextFold]): an exact id first,
     * then names starting with the text, then names containing it, each group by name. Blank text finds nothing.
     */
    fun find(text: String, among: List<Region> = all): List<Region> {
        val q = TextFold.fold(text.trim())
        if (q.isEmpty()) return emptyList()
        fun rank(r: Region): Int = when {
            r.id.lowercase() == q -> 0
            r.folded[0].startsWith(q) -> 1
            r.folded.any { q in it } -> 2
            else -> 3
        }
        return among.map { it to rank(it) }.filter { it.second < 3 }.sortedWith(compareBy({ it.second }, { it.first.name }, { it.first.id })).map { it.first }
    }

    /** Reads the text form (the object comment); throws [IllegalArgumentException] on a malformed line. */
    fun parse(text: String): List<Region> = read(text).regions

    private fun read(text: String): Parsed {
        val header = HashMap<String, String>()
        val lines = ArrayList<List<String>>()
        for (raw in text.lineSequence()) {
            val line = raw.trimEnd('\r')
            if (line.isEmpty()) continue
            if (line.startsWith("#")) {
                val c = line.indexOf(": ")
                if (c > 2) header.putIfAbsent(line.substring(1, c).trim(), line.substring(c + 2).trim())
                continue
            }
            val f = line.split('\t')
            require(f.size == 6) { "a region line has 6 fields, got ${f.size}: ${line.take(40)}" }
            lines += f
        }
        require(header["format"] == FORMAT.toString()) { "regions format ${header["format"]}, this build reads $FORMAT" }
        val z = header["z"]?.toIntOrNull()?.takeIf { it in 0..20 } ?: throw IllegalArgumentException("regions z: ${header["z"]}")
        val version = header["version"] ?: ""
        val table = header["table"] ?: ""
        val scale = header["ringScale"]?.toDoubleOrNull() ?: RING_SCALE
        val regions = lines.map { f ->
            Region(f[0], f[1], f[2], f[3], f[4].split(' ').filter { it.isNotEmpty() }, f[5], z, scale, version, table)
        }
        return Parsed(header, regions)
    }

    /** One region's line (the object comment), without its newline; [rings] are written on the [RING_SCALE] grid. */
    fun line(id: String, country: String, name: String, type: String, rings: List<List<AreaPoint>>, mask: TileSet): String {
        require(id.isNotEmpty() && country.isNotEmpty() && name.isNotEmpty()) { "a region's id, country and name are never empty: '$id'" }
        for (s in listOf(id, country, name, type)) require('\t' !in s && '\n' !in s) { "a region field holds a tab or newline: '$s'" }
        return listOf(id, country, name, type, rings.joinToString(" ") { RingCodec.encode(it, RING_SCALE) }, maskField(mask)).joinToString("\t")
    }

    /** The mask field of a line: [Footprint]'s bands joined by `,`. */
    fun maskField(mask: TileSet): String = Footprint.encodeBands(mask).joinToString(",")

    /** The tiles of a mask field at zoom [z]. */
    fun decodeMask(field: String, z: Int): TileSet {
        val bands = field.split(',').filter { it.isNotEmpty() }.map { b ->
            b.split(' ').map { it.toIntOrNull() ?: throw IllegalArgumentException("region mask: '$it' is not a number") }.toIntArray()
        }
        return Footprint.decodeBands(bands, z)
    }

    /** The parts of an outline (see [Region.parts]). */
    fun parts(rings: List<List<AreaPoint>>): List<RegionPart> {
        if (rings.isEmpty()) return emptyList()
        // The rings' longitude spans merged, then the widest gap between them: when it is wider than the gap across 180,
        // the smallest box runs across the antimeridian and the rings east of that gap are the part that ends near 180.
        val spans = rings.map { r -> doubleArrayOf(r.minOf { it.lon }, r.maxOf { it.lon }) }.sortedBy { it[0] }
        val merged = ArrayList<DoubleArray>()
        for (s in spans) {
            val last = merged.lastOrNull()
            if (last != null && s[0] <= last[1]) last[1] = maxOf(last[1], s[1]) else merged += s.copyOf()
        }
        var gapAt = -1
        var widest = merged.first()[0] + 360 - merged.last()[1]
        for (i in 0 until merged.size - 1) {
            val g = merged[i + 1][0] - merged[i][1]
            if (g > widest) { widest = g; gapAt = i }
        }
        val groups = if (gapAt < 0) listOf(rings) else {
            val cut = merged[gapAt + 1][0]
            rings.partition { r -> r.minOf { it.lon } >= cut }.toList()
        }
        return groups.map { g ->
            RegionPart(g.minOf { r -> r.minOf { it.lon } }, g.minOf { r -> r.minOf { it.lat } }, g.maxOf { r -> r.maxOf { it.lon } }, g.maxOf { r -> r.maxOf { it.lat } })
        }
    }
}
