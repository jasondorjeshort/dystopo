package io.github.jasondorjeshort.dystopo.dem

import io.github.jasondorjeshort.dystopo.geo.WebMercator
import io.github.jasondorjeshort.dystopo.packs.PackBounds
import io.github.jasondorjeshort.dystopo.tiles.DemPyramid
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * T568: elevation tiles held to unlike depths side by side (a downloaded area ends at the edge of its tiles, a map at its box),
 * read as one surface. Ground not held at zoom z is a gap of that zoom: a tile that is not held, or the part of a map's tile past
 * the map's box ([cut]). Near a gap the cells of zoom z fade over [bandM] metres into what the zoom above gives there, which is what
 * is drawn past the border; the zoom above fades the same way at its own gaps. The weight is [EdgeBlend]'s smoothstep of the
 * distance to the nearest gap, so it depends on the place and on what is held alone: any two tiles or windows give the same
 * value at the same place.
 *
 * Past its box a map's tile still has cells, better than nothing: where no zoom holds a place they are read as if held
 * ([past]), with the share the zooms leave ([sumTile]), so ground beside a map that nobody else holds is not made coarser.
 *
 * [has] says whether tile z/x/y is held (true also for one nobody looked for: too far off to matter), [cut] the box that cuts a
 * held one (null: none, whole), [load] gives its cells (NaN where it has none; null when it cannot after all).
 * [minZoom]..[maxZoom]: the zooms read. For one request on one thread ([load] is what keeps decoded tiles over requests).
 * [MergedTile] blends maps alone at their boxes; the two agree outside the bands.
 */
class DepthBlend(
    val minZoom: Int,
    val maxZoom: Int,
    private val bandM: Double = EdgeBlend.BAND_M,
    private val has: (z: Int, x: Int, y: Int) -> Boolean,
    private val cut: ((z: Int, x: Int, y: Int) -> PackBounds?)? = null,
    private val load: (z: Int, x: Int, y: Int) -> FloatArray?,
) {
    /** The same tiles with nothing cut: what is read where no zoom holds a place. */
    private val past: DepthBlend? = if (cut == null || minZoom >= 0) null else DepthBlend(minZoom, maxZoom, bandM, has, null, load)
    private val made = HashMap<String, FloatArray>()
    private val upTo = HashMap<String, DemPyramid>()

    /** The tiles [tile] gives to zoom [z] at the deepest, by [kind], as a pyramid; deeper windows are interpolated from it. */
    private fun upTo(kind: String, z: Int, tile: (Int, Int, Int) -> FloatArray?): DemPyramid =
        upTo.getOrPut("$kind$z") { Handoff().let { h -> DemPyramid(minZoom, z, h, CACHE_TILES) { tz, tx, ty -> tile(tz, tx, ty)?.let(h::put) } } }

    /** The surface, for what samples a pyramid. */
    val pyramid: DemPyramid get() = upTo("", maxZoom, ::tile)

    /** Tile z/x/y's cells: its own, faded near a gap; null when it is not held. */
    fun tile(z: Int, x: Int, y: Int): FloatArray? {
        val p = past ?: return faded(z, x, y)
        made["$z/$x/$y"]?.let { return it }
        val sum = sumTile(z, x, y, shares = false) ?: return null
        val held = sumTile(z, x, y, shares = true) ?: return null
        val rest = p.pyramid.window(z, x * TILE, y * TILE, TILE, TILE).values
        val out = FloatArray(TILE * TILE) { k ->
            val c = held[k]
            when {
                c >= ALL -> sum[k] / c
                !rest[k].isNaN() -> sum[k] + (1 - c) * rest[k]
                c > 0 -> sum[k] / c
                else -> Float.NaN
            }
        }
        made["$z/$x/$y"] = out
        return out
    }

    /** [tile] where no box cuts: the cells that have nothing wider under them stand. */
    private fun faded(z: Int, x: Int, y: Int): FloatArray? {
        if (!has(z, x, y)) return null
        made["$z/$x/$y"]?.let { return it }
        val own = load(z, x, y) ?: return null
        val gaps = gaps(z, x, y)
        if (gaps.isEmpty() || z <= minZoom) return own
        val under = upTo("", z - 1, ::faded).window(z, x * TILE, y * TILE, TILE, TILE).values
        val out = own.copyOf()
        val row = DoubleArray(TILE)
        for (j in 0 until TILE) {
            weights(gaps, z, y, (j + 0.5) / TILE, 0.0, 1.0, row)
            for (i in 0 until TILE) {
                val w = row[i]
                val k = j * TILE + i
                // No cell of its own: the pyramid fills it from the zoom above. None above: its own stands.
                if (w < 1.0 && !own[k].isNaN() && !under[k].isNaN()) out[k] = (under[k] + w * (own[k] - under[k])).toFloat()
            }
        }
        made["$z/$x/$y"] = out
        return out
    }

    /**
     * For tile z/x/y, zoom z and the wider ones added up: each one's share of the cell times its elevation, or ([shares]) the
     * shares alone, 1 where the zooms hold the place and less where all of them have a gap near.
     */
    private fun sumTile(z: Int, x: Int, y: Int, shares: Boolean): FloatArray? {
        if (!has(z, x, y)) return null
        val kind = if (shares) "share " else "sum "
        made["$kind$z/$x/$y"]?.let { return it }
        val own = load(z, x, y) ?: return null
        val under = if (z > minZoom) upTo(kind, z - 1) { a, b, c -> sumTile(a, b, c, shares) }.window(z, x * TILE, y * TILE, TILE, TILE).values else null
        val gaps = gaps(z, x, y)
        val row = DoubleArray(TILE)
        val out = FloatArray(TILE * TILE)
        for (j in 0 until TILE) {
            weights(gaps, z, y, (j + 0.5) / TILE, 0.0, 1.0, row)
            for (i in 0 until TILE) {
                val k = j * TILE + i
                val u = under?.get(k)?.takeUnless { it.isNaN() } ?: 0f
                out[k] = if (own[k].isNaN()) u else (row[i] * (if (shares) 1f else own[k]) + (1 - row[i]) * u).toFloat()
            }
        }
        made["$kind$z/$x/$y"] = out
        return out
    }

    /** Ground not held at a tile's zoom, in widths of that tile from its corner. */
    private class Gap(val x0: Double, val y0: Double, val x1: Double, val y1: Double)

    /** The gaps in tile z/x/y and the eight round it; past the world's edge there is none. */
    private fun gaps(z: Int, x: Int, y: Int): List<Gap> {
        val n = 1 shl z
        val out = ArrayList<Gap>()
        for (dy in 0..0) for (dx in -1..1) {
            if (x + dx !in 0 until n || y + dy !in 0 until n) continue
            val x0 = dx.toDouble()
            val y0 = dy.toDouble()
            if (!has(z, x + dx, y + dy)) {
                out += Gap(x0, y0, x0 + 1, y0 + 1)
                continue
            }
            val b = cut?.invoke(z, x + dx, y + dy)?.takeIf { cut!!.invoke(z - 1, (x + dx) shr 1, (y + dy) shr 1) != null } ?: continue
            val west = (WebMercator.lonToX(b.minLon, z) - x).coerceIn(x0, x0 + 1)
            val east = (WebMercator.lonToX(b.maxLon, z) - x).coerceIn(x0, x0 + 1)
            val north = (WebMercator.latToY(b.maxLat, z) - y).coerceIn(y0, y0 + 1)
            val south = (WebMercator.latToY(b.minLat, z) - y).coerceIn(y0, y0 + 1)
            if (west > x0) out += Gap(x0, y0, west, y0 + 1)
            if (east < x0 + 1) out += Gap(east, y0, x0 + 1, y0 + 1)
            if (north > y0) out += Gap(x0, y0, x0 + 1, north)
            if (south < y0 + 1) out += Gap(x0, south, x0 + 1, y0 + 1)
        }
        return out
    }

    /**
     * The weight of a tile of zoom [z], row [y] with [gaps] near, along the line [fy] down it (0..1), at [out]'s cells, whose
     * centres are spread from [fx0] over [span] of its width: 0 in a gap and at its edge, 1 from [bandM] off.
     */
    private fun weights(gaps: List<Gap>, z: Int, y: Int, fy: Double, fx0: Double, span: Double, out: DoubleArray) {
        val tileM = EdgeBlend.M_PER_DEG * 360.0 / (1 shl z) * EdgeBlend.cosLat(WebMercator.yToLat(y + fy, z))
        for (i in out.indices) {
            val fx = fx0 + span * (i + 0.5) / out.size
            var best = Double.MAX_VALUE
            for (g in gaps) {
                val dx = max(0.0, max(g.x0 - fx, fx - g.x1))
                val dy = max(0.0, max(g.y0 - fy, fy - g.y1))
                best = min(best, dx * dx + dy * dy)
            }
            out[i] = when {
                best <= 0.0 -> 0.0
                best == Double.MAX_VALUE || bandM <= 0 -> 1.0
                else -> EdgeBlend.smooth(sqrt(best) * tileM / bandM)
            }
        }
    }

    /** A depth held under a tile and its share of each pixel (null: all of every pixel). */
    class Depth(val zoom: Int, val share: FloatArray?)

    /**
     * The depths the surface has under the [size] x [size] pixels of tile z/x/y, the deepest first, with their shares: 1 in all
     * at every pixel, by the weights of [tile]. A raster whose look depends on the depth it is drawn for (a shade tile's
     * sample zoom and its exaggeration) is drawn once for each and mixed ([MergedTile.mix]), so it matches the tiles beside it,
     * each drawn for its own depth. Empty where nothing is held.
     */
    fun depths(z: Int, x: Int, y: Int, size: Int): List<Depth> {
        val (byZoom, rem) = shares(z, x, y, size)
        if (rem.any { it > 0f }) {
            // Where the zooms leave a part: as with nothing cut, and there the widest that holds the tile keeps it, as [faded] keeps its cells.
            if (past != null) for (d in past.depths(z, x, y, size)) {
                val into = byZoom.getOrPut(d.zoom) { FloatArray(size * size) }
                for (p in rem.indices) into[p] += rem[p] * (d.share?.get(p) ?: 1f)
            } else byZoom.entries.lastOrNull()?.value?.let { s -> for (p in s.indices) s[p] += rem[p] }
        }
        val out = byZoom.entries.filter { e -> e.value.any { it > 0f } }.sortedByDescending { it.key }
        return if (out.size == 1) listOf(Depth(out[0].key, null)) else out.map { Depth(it.key, it.value) }
    }

    /** Each zoom's share of the pixels, the deepest first, and what they leave. */
    private fun shares(z: Int, x: Int, y: Int, size: Int): Pair<LinkedHashMap<Int, FloatArray>, FloatArray> {
        val out = LinkedHashMap<Int, FloatArray>()
        val rem = FloatArray(size * size).also { it.fill(1f) }
        val row = DoubleArray(size)
        for (k in min(z, maxZoom) downTo minZoom) {
            val up = z - k
            val tx = x shr up
            val ty = y shr up
            if (!has(k, tx, ty)) continue
            val gaps = if (k == minZoom && past == null) emptyList() else gaps(k, tx, ty)
            val share = FloatArray(size * size)
            var left = 0f
            val span = 1.0 / (1 shl up)
            for (j in 0 until size) {
                weights(gaps, k, ty, (y - (ty shl up) + (j + 0.5) / size) * span, (x - (tx shl up)) * span, span, row)
                for (i in 0 until size) {
                    val p = j * size + i
                    val part = rem[p] * row[i].toFloat()
                    share[p] = part
                    rem[p] -= part
                    left = max(left, rem[p])
                }
            }
            out[k] = share
            if (left <= 0f) break
        }
        return out to rem
    }

    companion object {
        private const val TILE = 256

        /** A share this near 1 is all of a cell. */
        private const val ALL = 0.99999f

        /** Tiles a pyramid of one zoom keeps: more than a window reads; [load] keeps the decoded ones. */
        private const val CACHE_TILES = 32
    }
}
