package io.github.jasondorjeshort.dystopo.dem

import io.github.jasondorjeshort.dystopo.geo.WebMercator
import io.github.jasondorjeshort.dystopo.tiles.DemPyramid
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * T568: elevation tiles held to unlike depths side by side (a downloaded area ends at the edge of its tiles, not at a box as
 * a map does), read as one surface. Where a tile of zoom z has a neighbour that is not held at z, its cells fade over [bandM]
 * metres into what the zoom above gives there, which is what is drawn past the border. The zoom above fades the same way at its
 * own borders. The weight is [EdgeBlend]'s smoothstep of the distance to the nearest neighbour not held, so it depends on the
 * place and on [has] alone: any two tiles or windows give the same value at the same place.
 *
 * [has] says whether tile z/x/y is held (true also for one nobody looked for: too far off to matter), [load] gives its cells
 * (NaN where it has none; null when it cannot after all). [minZoom]..[maxZoom]: the zooms read. For one request on one thread
 * ([load] is what keeps decoded tiles over requests). [MergedTile] blends maps at their boxes; this one never sees a box.
 */
class DepthBlend(
    val minZoom: Int,
    val maxZoom: Int,
    private val bandM: Double = EdgeBlend.BAND_M,
    private val has: (z: Int, x: Int, y: Int) -> Boolean,
    private val load: (z: Int, x: Int, y: Int) -> FloatArray?,
) {
    private val upTo = arrayOfNulls<DemPyramid>(maxZoom + 1)
    private val faded = HashMap<Triple<Int, Int, Int>, FloatArray>()

    /** The surface read to zoom [z] at the deepest; deeper windows are interpolated from it. */
    private fun upTo(z: Int): DemPyramid = upTo[z] ?: Handoff().let { h -> DemPyramid(minZoom, z, h, CACHE_TILES) { tz, tx, ty -> tile(tz, tx, ty)?.let(h::put) } }.also { upTo[z] = it }

    /** The surface, for what samples a pyramid. */
    val pyramid: DemPyramid get() = upTo(maxZoom)

    /** Tile z/x/y's cells: its own, faded near a neighbour that is not held; null when it is not held. */
    fun tile(z: Int, x: Int, y: Int): FloatArray? {
        if (!has(z, x, y)) return null
        faded[Triple(z, x, y)]?.let { return it }
        val own = load(z, x, y) ?: return null
        val open = openAround(z, x, y)
        if (open == 0 || z <= minZoom) return own
        val under = upTo(z - 1).window(z, x * TILE, y * TILE, TILE, TILE).values
        val out = own.copyOf()
        val row = DoubleArray(TILE)
        for (j in 0 until TILE) {
            weights(open, z, y, (j + 0.5) / TILE, 0.0, 1.0, row)
            for (i in 0 until TILE) {
                val w = row[i]
                val k = j * TILE + i
                // No cell of its own: the pyramid fills it from the zoom above. None above: its own stands.
                if (w < 1.0 && !own[k].isNaN() && !under[k].isNaN()) out[k] = (under[k] + w * (own[k] - under[k])).toFloat()
            }
        }
        faded[Triple(z, x, y)] = out
        return out
    }

    /** The neighbours of tile z/x/y that are not held, a bit each ([DX], [DY]); past the world's edge there is none. */
    private fun openAround(z: Int, x: Int, y: Int): Int {
        val n = 1 shl z
        var open = 0
        for (k in DX.indices) {
            val nx = x + DX[k]
            val ny = y + DY[k]
            if (nx in 0 until n && ny in 0 until n && !has(z, nx, ny)) open = open or (1 shl k)
        }
        return open
    }

    /**
     * The weight of a tile of zoom [z], row [y] with the neighbours [open] not held, along the line [fy] down it (0..1), at [out]'s
     * cells, whose centres are spread from [fx0] over [span] of its width: 0 at the border, 1 from [bandM] inside.
     */
    private fun weights(open: Int, z: Int, y: Int, fy: Double, fx0: Double, span: Double, out: DoubleArray) {
        val tileM = EdgeBlend.M_PER_DEG * 360.0 / (1 shl z) * EdgeBlend.cosLat(WebMercator.yToLat(y + fy, z))
        for (i in out.indices) {
            val fx = fx0 + span * (i + 0.5) / out.size
            var best = Double.MAX_VALUE
            for (k in DX.indices) {
                if (open and (1 shl k) == 0) continue
                val dx = if (DX[k] < 0) fx else if (DX[k] > 0) 1 - fx else 0.0
                val dy = if (DY[k] < 0) fy else if (DY[k] > 0) 1 - fy else 0.0
                best = min(best, dx * dx + dy * dy)
            }
            out[i] = if (best == Double.MAX_VALUE || bandM <= 0) 1.0 else EdgeBlend.smooth(sqrt(best) * tileM / bandM)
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
        val out = ArrayList<Depth>()
        val rem = FloatArray(size * size).also { it.fill(1f) }
        val row = DoubleArray(size)
        for (k in min(z, maxZoom) downTo minZoom) {
            val up = z - k
            val tx = x shr up
            val ty = y shr up
            if (!has(k, tx, ty)) continue
            val open = if (k == minZoom) 0 else openAround(k, tx, ty)
            val share = FloatArray(size * size)
            var given = 0f
            var left = 0f
            val span = 1.0 / (1 shl up)
            for (j in 0 until size) {
                if (open != 0) weights(open, k, ty, (y - (ty shl up) + (j + 0.5) / size) * span, (x - (tx shl up)) * span, span, row)
                for (i in 0 until size) {
                    val p = j * size + i
                    val part = if (open == 0) rem[p] else rem[p] * row[i].toFloat()
                    share[p] = part
                    rem[p] -= part
                    given = max(given, part)
                    left = max(left, rem[p])
                }
            }
            if (given > 0f) out += Depth(k, share)
            if (left <= 0f) break
        }
        if (out.isEmpty()) return out
        // Nothing wider is held where a depth fades out: the last one keeps the rest, as [tile] keeps its own cells there.
        out.last().share!!.let { s -> for (p in s.indices) s[p] += rem[p] }
        return if (out.size == 1) listOf(Depth(out[0].zoom, null)) else out
    }

    companion object {
        private const val TILE = 256

        /** Tiles a pyramid of one zoom keeps: more than a window reads; [load] keeps the decoded ones. */
        private const val CACHE_TILES = 32
        private val DX = intArrayOf(-1, 0, 1, -1, 1, -1, 0, 1)
        private val DY = intArrayOf(-1, -1, -1, 0, 0, 1, 1, 1)
    }
}
