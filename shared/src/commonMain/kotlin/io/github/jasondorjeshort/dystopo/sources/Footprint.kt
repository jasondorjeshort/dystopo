package io.github.jasondorjeshort.dystopo.sources

import io.github.jasondorjeshort.dystopo.areas.TileSet
import io.github.jasondorjeshort.dystopo.geo.WebMercator
import kotlin.math.floor

/**
 * T446 (ADR 0079 item 8): where one elevation product has data, as the XYZ tiles of zoom [z] (10, [Z]) it touches, held
 * as a [TileSet] (rows `[y, x0, x1]`). A mask over-states and never under-states: a tile is in when any of the
 * provider's data may lie in it, so a gate that excludes by it (T446b, `fixed` sources only) never drops data.
 *
 * [source] is the mask's id (the registry product's `footprint`), [built] the UTC date of the catalogue read it was built
 * from (`YYYY-MM-DD`), [catalogue] the URL read. Shipped as `resources/footprints/<id>.txt`, written by
 * `devtool footprints`, embedded by `:shared:generateSourcesJson` and read through [Footprints].
 *
 * The text ([encode], [parse]), format 1: header lines `# key: value` (`format`, `source`, `built`, `catalogue`, `z`,
 * `tiles`, `rows`; other `#` lines are comments), then one line per band of consecutive tile rows that hold the same
 * spans: `y n x0 len [gap len]...`, the band's first row `y`, its row count `n`, the first span's first x `x0` and its
 * length `len` in tiles, then for each further span the empty tiles `gap` since the previous span's last x and its
 * `len`; decimal numbers separated by single spaces, bands in rising y. A band and a delta are what keep a world mask
 * (Copernicus) inside the 60 kB budget a source.
 */
class Footprint(val source: String, val built: String, val catalogue: String, val tiles: TileSet) {
    val z: Int get() = tiles.z

    /** Per tile row its spans as `[x0, x1, x0, x1, ...]`, sorted; a lookup is a binary search. */
    private val index: Map<Int, IntArray> = HashMap<Int, IntArray>().also { m ->
        val acc = HashMap<Int, ArrayList<Int>>()
        tiles.forEachRow { y, x0, x1 -> acc.getOrPut(y) { ArrayList() }.apply { add(x0); add(x1) } }
        for ((y, l) in acc) m[y] = l.toIntArray()
    }

    /** True when some tile of row [y] from [x0] to [x1] (inclusive) is in the mask. */
    private fun rowTouches(y: Int, x0: Int, x1: Int): Boolean {
        val a = index[y] ?: return false
        var lo = 0
        var hi = a.size / 2
        while (lo < hi) { // the first span ending at or after x0
            val m = (lo + hi) ushr 1
            if (a[2 * m + 1] < x0) lo = m + 1 else hi = m
        }
        return lo < a.size / 2 && a[2 * lo] <= x1
    }

    /** True when tile [tz]/[x]/[y] holds or overlaps a tile of the mask, at any zoom. */
    fun touches(tz: Int, x: Int, y: Int): Boolean {
        if (tz >= z) {
            val s = tz - z
            return rowTouches(y shr s, x shr s, x shr s)
        }
        val s = z - tz
        val x0 = x shl s
        val x1 = ((x + 1) shl s) - 1
        for (row in (y shl s)..(((y + 1) shl s) - 1)) if (rowTouches(row, x0, x1)) return true
        return false
    }

    /** True when the point ([lon], [lat]) in degrees lies in a tile of the mask. */
    fun covers(lon: Double, lat: Double): Boolean {
        val n = (1 shl z) - 1
        val x = floor(WebMercator.lonToX(lon, z)).toInt().coerceIn(0, n)
        val y = floor(WebMercator.latToY(lat, z)).toInt().coerceIn(0, n)
        return rowTouches(y, x, x)
    }

    /** The text form (the class comment); [parse] reads it back to the same rows. */
    fun encode(): String = encode(source, built, catalogue, tiles)

    companion object {
        /** The zoom of every shipped mask (ADR 0079 item 8). */
        const val Z = 10

        const val FORMAT = 1

        /** The text form of a mask (the class comment). */
        fun encode(source: String, built: String, catalogue: String, tiles: TileSet): String {
            val sb = StringBuilder()
            sb.append("# Dystopo elevation footprint (ADR 0079 item 8), written by `devtool footprints`; do not edit.\n")
            sb.append("# format: ").append(FORMAT).append('\n')
            sb.append("# source: ").append(source).append('\n')
            sb.append("# built: ").append(built).append('\n')
            sb.append("# catalogue: ").append(catalogue).append('\n')
            sb.append("# z: ").append(tiles.z).append('\n')
            sb.append("# tiles: ").append(tiles.size).append('\n')
            sb.append("# rows: ").append(tiles.rowCount).append('\n')
            for (b in encodeBands(tiles)) sb.append(b).append('\n')
            return sb.toString()
        }

        /**
         * The body of the text form: one string per band of consecutive rows with the same spans, `y n x0 len [gap len]...`,
         * in rising y (the class comment). T447's regions store each region's mask as these bands.
         */
        internal fun encodeBands(tiles: TileSet): List<String> {
            val out = ArrayList<String>()
            // Each row's spans as the line's tail, then rows with equal tails joined into bands.
            val tails = sortedMapOf<Int, StringBuilder>()
            val lastX = HashMap<Int, Int>()
            tiles.forEachRow { y, x0, x1 ->
                val t = tails.getOrPut(y) { StringBuilder() }
                val prev = lastX[y]
                if (prev == null) t.append(x0) else t.append(' ').append(x0 - prev - 1)
                t.append(' ').append(x1 - x0 + 1)
                lastX[y] = x1
            }
            var bandY = -1
            var bandN = 0
            var bandTail = ""
            fun flush() {
                if (bandN > 0) out.add("$bandY $bandN $bandTail")
            }
            for ((y, t) in tails) {
                val tail = t.toString()
                if (bandN > 0 && y == bandY + bandN && tail == bandTail) {
                    bandN++
                } else {
                    flush()
                    bandY = y
                    bandN = 1
                    bandTail = tail
                }
            }
            flush()
            return out
        }

        /** Reads the text form; throws [IllegalArgumentException] on a malformed line or a missing header key. */
        fun parse(text: String): Footprint {
            val header = HashMap<String, String>()
            val bands = ArrayList<IntArray>()
            for ((i, raw) in text.lineSequence().withIndex()) {
                val line = raw.trimEnd('\r')
                if (line.isEmpty()) continue
                if (line.startsWith("#")) {
                    val c = line.indexOf(": ")
                    if (c > 2) header.putIfAbsent(line.substring(1, c).trim(), line.substring(c + 2).trim())
                    continue
                }
                val f = line.split(' ').map { it.toIntOrNull() ?: throw IllegalArgumentException("footprint line ${i + 1}: '$it' is not a number") }
                require(f.size >= 4 && f.size % 2 == 0) { "footprint line ${i + 1}: y n x0 len [gap len]..." }
                bands += f.toIntArray()
            }
            fun need(k: String) = header[k] ?: throw IllegalArgumentException("footprint header has no '$k'")
            require(need("format") == FORMAT.toString()) { "footprint format ${header["format"]}, this build reads $FORMAT" }
            val z = need("z").toIntOrNull()?.takeIf { it in 0..20 } ?: throw IllegalArgumentException("footprint z: ${header["z"]}")
            val tiles = decodeBands(bands, z)
            header["tiles"]?.let { require(it == tiles.size.toString()) { "footprint header says $it tiles, the rows hold ${tiles.size}" } }
            header["rows"]?.let { require(it == tiles.rowCount.toString()) { "footprint header says $it rows, the body holds ${tiles.rowCount}" } }
            return Footprint(need("source"), need("built"), need("catalogue"), tiles)
        }

        /** The rows of [bands] (each band's numbers, [encodeBands]' form) at zoom [z]; throws on a band out of order or range. */
        internal fun decodeBands(bands: List<IntArray>, z: Int): TileSet {
            val max = (1 shl z) - 1
            val tiles = TileSet(z)
            var lastY = -1
            for (b in bands) {
                require(b.size >= 4 && b.size % 2 == 0) { "footprint band: y n x0 len [gap len]..." }
                val y0 = b[0]
                val n = b[1]
                require(y0 > lastY && n >= 1 && y0 + n - 1 <= max) { "footprint band at y $y0: rows out of order or outside z$z" }
                lastY = y0 + n - 1
                var x = -1
                var k = 2
                while (k < b.size) {
                    val start = if (k == 2) b[k] else x + b[k] + 1
                    val len = b[k + 1]
                    require(len >= 1 && (k == 2 || b[k] >= 1) && start >= 0 && start + len - 1 <= max) { "footprint band at y $y0: span outside z$z or touching the previous one" }
                    for (y in y0 until y0 + n) tiles.addRow(y, start, start + len - 1)
                    x = start + len - 1
                    k += 2
                }
            }
            return tiles
        }
    }
}

/** T446: the masks shipped with the app (`resources/footprints/<id>.txt`, embedded by `:shared:generateSourcesJson`). */
object Footprints {
    /** Every shipped mask by id (its file name without `.txt`), parsed once. */
    val all: Map<String, Footprint> by lazy { FootprintsData.TEXTS.mapValues { Footprint.parse(it.value) } }

    fun byId(id: String): Footprint? = all[id]

    /** The shipped text's size in bytes (UTF-8; the files are ASCII), the figure the budget counts. */
    fun bytes(id: String): Int? = FootprintsData.TEXTS[id]?.encodeToByteArray()?.size

    /** The ids shipped, sorted. */
    val ids: List<String> get() = FootprintsData.TEXTS.keys.sorted()
}
