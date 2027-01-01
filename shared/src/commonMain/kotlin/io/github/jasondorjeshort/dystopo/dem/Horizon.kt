package io.github.jasondorjeshort.dystopo.dem

import io.github.jasondorjeshort.dystopo.geo.MercatorWindow
import io.github.jasondorjeshort.dystopo.geo.WebMercator
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.tan

/**
 * One elevation grid placed on the Web Mercator world (T181): [grid] holds the cells of [window] (cell (i, j) centred
 * on global pixel `x0 + i + 0.5`, `y0 + j + 0.5` at the window's zoom). A [Terrain] uses the layer for samples up to
 * [untilPx] from the point a ray starts at, in pixels of the terrain's reference zoom (its first layer's): the finest
 * layer near, coarser ones farther out.
 */
class TerrainLayer(val window: MercatorWindow, val grid: ElevationGrid, val untilPx: Double = Double.POSITIVE_INFINITY) {
    init {
        require(grid.width == window.width && grid.height == window.height) {
            "grid ${grid.width}x${grid.height} does not match window ${window.width}x${window.height}"
        }
        require(untilPx > 0) { "untilPx must be positive" }
    }

    /** Highest elevation in the layer (NaN ignored); negative infinity when it has no data. */
    val maxElevation: Double = grid.max().toDouble()

    /**
     * True when the layer has no cell without data: only then may a ray skip across its blocks (where a cell has no
     * data a sample falls back to a coarser layer, which the block maxima do not bound).
     */
    internal val skippable: Boolean = grid.values.none { it.isNaN() }

    /**
     * Block maxima for skipping (built on first use): level `L` (index `L - 1`, up to [SKIP_LEVELS]) holds, per block of
     * `2^L` by `2^L` cells, the highest cell within one cell of the block (a bilinear sample in the block reads its
     * neighbours too).
     */
    internal val maxLevels: Array<FloatArray> by lazy {
        val w = grid.width
        val h = grid.height
        val v = grid.values
        var level = FloatArray(w * h) { k ->
            val x = k % w
            val y = k / w
            var m = Float.NEGATIVE_INFINITY
            for (j in maxOf(0, y - 1)..minOf(h - 1, y + 1)) for (i in maxOf(0, x - 1)..minOf(w - 1, x + 1)) {
                val e = v[j * w + i]
                if (e > m) m = e
            }
            m
        }
        var lw = w
        var lh = h
        val out = ArrayList<FloatArray>()
        for (l in 1..SKIP_LEVELS) {
            val nw = (lw + 1) / 2
            val nh = (lh + 1) / 2
            val prev = level
            val pw = lw
            val ph = lh
            level = FloatArray(nw * nh) { k ->
                val x = 2 * (k % nw)
                val y = 2 * (k / nw)
                var m = prev[y * pw + x]
                if (x + 1 < pw && prev[y * pw + x + 1] > m) m = prev[y * pw + x + 1]
                if (y + 1 < ph) {
                    if (prev[(y + 1) * pw + x] > m) m = prev[(y + 1) * pw + x]
                    if (x + 1 < pw && prev[(y + 1) * pw + x + 1] > m) m = prev[(y + 1) * pw + x + 1]
                }
                m
            }
            out += level
            lw = nw
            lh = nh
        }
        out.toTypedArray()
    }

    internal companion object {
        /** Block levels for skipping: up to 64 cells a side. */
        const val SKIP_LEVELS = 6
    }

    /**
     * Bilinear elevation at global pixel ([gx], [gy]) of zoom [refZoom]: [Terrain.OUTSIDE] when the point is not
     * between this layer's cell centres, NaN when one of the four cells has no data.
     */
    internal fun sample(gx: Double, gy: Double, refZoom: Int): Double {
        val shift = window.zoom - refZoom
        val scale = if (shift >= 0) (1L shl shift).toDouble() else 1.0 / (1L shl -shift)
        return at(gx * scale - window.x0 - 0.5, gy * scale - window.y0 - 0.5)
    }

    /** Bilinear elevation at fractional cell ([px], [py]) of [grid]; [Terrain.OUTSIDE] off the cell centres. */
    internal fun at(px: Double, py: Double): Double {
        val w = grid.width
        if (px < 0 || py < 0 || px > w - 1 || py > grid.height - 1) return Terrain.OUTSIDE
        val x0 = floor(px).toInt().coerceAtMost(w - 2).coerceAtLeast(0)
        val y0 = floor(py).toInt().coerceAtMost(grid.height - 2).coerceAtLeast(0)
        val fx = px - x0
        val fy = py - y0
        val v = grid.values
        val k = y0 * w + x0
        if (w == 1 || grid.height == 1) return v[k].toDouble()
        val a = v[k]
        val b = v[k + 1]
        val c = v[k + w]
        val d = v[k + w + 1]
        val top = a + (b - a) * fx
        val bottom = c + (d - c) * fx
        return top + (bottom - top) * fy // NaN in, NaN out
    }
}

/**
 * Terrain around a point or a window for marching rays over (T181): [layers] finest first, each used up to its
 * [TerrainLayer.untilPx] from the ray's start, then the next. Coordinates are global pixels at [zoom] (the first
 * layer's). A sample falls back to the next coarser layer where a finer one is outside or has no data there.
 * The same global cell always gives the same value whichever windows the layers were cut from, so two tiles
 * marching over the same ground agree cell for cell.
 */
class Terrain(val layers: List<TerrainLayer>) {
    init {
        require(layers.isNotEmpty()) { "a terrain needs at least one layer" }
        require(layers.all { it.window.tileSize == layers[0].window.tileSize }) { "layers must share a tile size" }
    }

    /** The reference zoom: global pixel coordinates of every call are at this zoom. */
    val zoom: Int get() = layers[0].window.zoom

    val tileSize: Int get() = layers[0].window.tileSize

    /** Highest elevation in any layer: no sample can be higher (the rays' early exit). */
    val maxElevation: Double = layers.maxOf { it.maxElevation }

    // Per layer, for the inner loop of every ray: the scale from reference pixels, the offset to cell coordinates, the band.
    private val count = layers.size
    private val layerArray = layers.toTypedArray()
    private val scale = DoubleArray(count) {
        val shift = layers[it].window.zoom - layers[0].window.zoom
        if (shift >= 0) (1L shl shift).toDouble() else 1.0 / (1L shl -shift)
    }
    private val offsetX = DoubleArray(count) { layers[it].window.x0 + 0.5 }
    private val offsetY = DoubleArray(count) { layers[it].window.y0 + 0.5 }
    private val until = DoubleArray(count) { layers[it].untilPx }

    /**
     * Elevation at global pixel ([gx], [gy]) for a sample [distancePx] (reference pixels) from the ray's start:
     * the finest layer whose band reaches that far and has data there; NaN when the layers that cover it have no
     * data, [OUTSIDE] when none covers it.
     */
    fun sample(gx: Double, gy: Double, distancePx: Double = 0.0): Double {
        var covered = false
        for (i in 0 until count) {
            if (distancePx > until[i]) continue
            val v = layerArray[i].at(gx * scale[i] - offsetX[i], gy * scale[i] - offsetY[i])
            if (v == OUTSIDE) continue
            covered = true
            if (!v.isNaN()) return v
        }
        return if (covered) Double.NaN else OUTSIDE
    }

    /**
     * Into [out], for skipping: the layer a sample at global pixel ([gx], [gy]) [distancePx] out would read, its block
     * at [level] there ([TerrainLayer.maxLevels]): the block's highest elevation (`out[0]`) and how far (reference
     * pixels) a ray along the unit pixel direction ([dx], [dy]) stays in that block, in the layer and in its band
     * (`out[1]`). False when that layer cannot be skipped (cells without data) or no layer covers the point.
     */
    internal fun block(gx: Double, gy: Double, distancePx: Double, dx: Double, dy: Double, level: Int, out: DoubleArray): Boolean {
        for (i in 0 until count) {
            if (distancePx > until[i]) continue
            val layer = layerArray[i]
            val w = layer.grid.width
            val h = layer.grid.height
            val px = gx * scale[i] - offsetX[i]
            val py = gy * scale[i] - offsetY[i]
            if (px < 0 || py < 0 || px > w - 1 || py > h - 1) continue
            if (!layer.skippable || w < 2 || h < 2) return false
            val size = 1 shl level
            val bx = floor(px).toInt().coerceIn(0, w - 2) shr level
            val by = floor(py).toInt().coerceIn(0, h - 2) shr level
            val lw = (w + size - 1) shr level
            out[0] = layer.maxLevels[level - 1][by * lw + bx].toDouble()
            // Layer pixels per reference pixel along the ray; the exit through the block's sides, the layer's last
            // cell centres and the band's end, whichever comes first.
            val ux = dx * scale[i]
            val uy = dy * scale[i]
            fun exit(p: Double, u: Double, lo: Double, hi: Double): Double = when {
                u > 1e-12 -> (hi - p) / u
                u < -1e-12 -> (lo - p) / u
                else -> Double.POSITIVE_INFINITY
            }
            val bx0 = (bx shl level).toDouble()
            val by0 = (by shl level).toDouble()
            out[1] = minOf(
                minOf(exit(px, ux, bx0, bx0 + size), exit(py, uy, by0, by0 + size)),
                minOf(exit(px, ux, 0.0, (w - 1).toDouble()), exit(py, uy, 0.0, (h - 1).toDouble())),
                until[i] - distancePx,
            )
            return true
        }
        return false
    }

    /**
     * T437: the cell size, reference pixels, of the layer a sample [distancePx] (reference pixels) from the ray's start
     * reads first: the finest whose band reaches that far.
     */
    fun cellPx(distancePx: Double): Double {
        for (i in 0 until count) if (distancePx <= until[i]) return 1 / scale[i]
        return 1 / scale[count - 1]
    }

    /** Global pixel x at [zoom] of longitude [lon]. */
    fun gx(lon: Double): Double = WebMercator.lonToX(lon, zoom) * tileSize

    /** Global pixel y at [zoom] of latitude [lat]. */
    fun gy(lat: Double): Double = WebMercator.latToY(lat, zoom) * tileSize

    /**
     * How far (reference pixels) a ray from ([gx], [gy]) along the unit pixel direction ([dx], [dy]) stays between some
     * layer's cell centres: where the data ends that way.
     */
    fun exitPx(gx: Double, gy: Double, dx: Double, dy: Double): Double {
        var best = 0.0
        for (layer in layers) {
            val w = layer.window
            val shift = w.zoom - zoom
            val scale = if (shift >= 0) (1L shl shift).toDouble() else 1.0 / (1L shl -shift)
            val x0 = (w.x0 + 0.5) / scale
            val x1 = (w.x0 + w.width - 0.5) / scale
            val y0 = (w.y0 + 0.5) / scale
            val y1 = (w.y0 + w.height - 0.5) / scale
            if (gx < x0 || gx > x1 || gy < y0 || gy > y1) continue
            val tx = if (dx > 1e-12) (x1 - gx) / dx else if (dx < -1e-12) (x0 - gx) / dx else Double.POSITIVE_INFINITY
            val ty = if (dy > 1e-12) (y1 - gy) / dy else if (dy < -1e-12) (y0 - gy) / dy else Double.POSITIVE_INFINITY
            best = maxOf(best, minOf(tx, ty))
        }
        return best
    }

    /** Ground elevation at a point (the finest layer); NaN without data. */
    fun elevationAt(lat: Double, lon: Double): Double = sample(gx(lon), gy(lat)).let { if (it == OUTSIDE) Double.NaN else it }

    companion object {
        /** [sample]'s answer for a point no layer covers. */
        const val OUTSIDE = Double.NEGATIVE_INFINITY

        /**
         * A terrain from the [windows] a plan asks for (each with its band, [Horizon.windowsAround] or
         * `CastShadow.windowsFor`), each read by [read]: `DemPyramid::window` on the phone, an elevation source in
         * devtool.
         */
        fun read(windows: List<Pair<MercatorWindow, Double>>, read: (MercatorWindow) -> ElevationGrid): Terrain =
            Terrain(windows.map { (w, until) -> TerrainLayer(w, read(w), until) })
    }
}

/**
 * Rays over a [Terrain] (T181): from a start point at an eye elevation, the highest apparent elevation angle of the
 * ground along a horizontal direction, with Earth's curvature and terrestrial refraction (coefficient [k]): a sample
 * `s` metres out at elevation `h` is seen at tangent `(h - s²(1 - k)/2R - eye) / s`. Steps start at one cell and grow
 * by [growth] of the distance (a step of 2 percent: 200 m at 10 km, where a coarse layer's cells are 50 m or more),
 * up to [rangeM]. One instance per thread ([steps], [distanceM] and [reachedM] are the last ray's).
 *
 * T437 (finding 2026-12-02-peak-marks-float-above-the-drawn-skyline): with [refine] a crest the steps stepped over is
 * searched for. Between the two neighbours of a sample higher than both (a crest among the samples) whose tangent comes
 * within [Horizon.REFINE_SLOPE] times half the bracket over its distance of the best so far, every cell is sampled at the
 * layer's cell size ([Terrain.cellPx]), then halves of a cell either side of the highest down to an eighth, so the
 * summit between two 1.6 km steps at 80 km is found to within some 15 m along the ray. The skyline
 * sweep ([Horizon.sweep]) refines; the cast shadow, the route's shade and the sight-line and peak rays do not (off by
 * default here).
 */
class RayMarch(
    val terrain: Terrain,
    val rangeM: Double = Horizon.DEFAULT_RANGE_M,
    val growth: Double = Horizon.STEP_GROWTH,
    val k: Double = Horizon.REFRACTION_K,
    val refine: Boolean = false,
) {
    init {
        require(rangeM > 0) { "rangeM must be positive" }
        require(growth >= 0) { "growth must be >= 0" }
    }

    private val curvature = (1 - k) / (2 * Horizon.EARTH_RADIUS_M)

    /** Samples taken (with data), over every ray so far. */
    var steps = 0L

    /** Distance (m) of the last ray's highest sample; 0 when it had none. */
    var distanceM = 0.0
        private set

    /** Blocks skipped (the ground in them stood below the ray's line), over every ray so far. */
    var skips = 0L

    /** T437: samples taken refining crests ([refine]), over every ray so far (counted in [steps] too). */
    var refined = 0L

    /** T437: crests refined, over every ray so far. */
    var crests = 0L

    // T437: the last climb's answer (no allocation per crest).
    private var climbS = 0.0
    private var climbT = Double.NEGATIVE_INFINITY

    private val block = DoubleArray(2)

    /** Distance (m) of the last ray's farthest sample with data (an early exit stops short of the data's end: [coverageM] has that). */
    var reachedM = 0.0
        private set

    /**
     * The highest tangent of the elevation angle along the ray from global pixel ([gx], [gy]) at [eyeM] metres,
     * toward the horizontal unit direction ([east], [north]), with [pxPerM] reference pixels per metre at the start
     * and a first (and smallest) step of [minStepM]. Stops early once the tangent reaches [stopTan] (a cast shadow
     * needs no more), or once no sample farther out could beat the larger of the best so far and [floorTan] (the
     * ground's highest point, lowered by the curvature, would be seen below it). Negative infinity when the ray had
     * no sample with data.
     *
     * Blocks of ground lying wholly below the line the ray must beat ([TerrainLayer.maxLevels], 64 down to 4 cells a
     * side) are skipped without sampling: no sample in them could raise the answer. The result depends only on the
     * start, the direction and the terrain's values, so two windows over the same ground still agree cell for cell.
     */
    fun maxTangent(
        gx: Double, gy: Double, eyeM: Double, east: Double, north: Double, pxPerM: Double, minStepM: Double,
        stopTan: Double = Double.POSITIVE_INFINITY, floorTan: Double = Double.NEGATIVE_INFINITY, rangeM: Double = this.rangeM,
        /** T545 (ADR 0087 item 1): the bin of a [GroundRecord] open for this ray, written at each rise; null (the default) writes nothing. */
        record: GroundRecord? = null,
    ): Double {
        val dz = terrain.maxElevation - eyeM
        val stepX = east * pxPerM
        val stepY = -north * pxPerM
        var best = Double.NEGATIVE_INFINITY
        var bestS = 0.0
        var reached = 0.0
        var s = minStepM
        var n = 0L
        var skipped = 0L
        // T437: the last two samples with data (a crest among them is refined); NaN after a gap or a skip.
        var s1 = Double.NaN
        var t1 = Double.NEGATIVE_INFINITY
        var s0 = Double.NaN
        var t0 = Double.NEGATIVE_INFINITY
        var stopped = false
        march@ while (s <= rangeM) {
            val line = max(best, floorTan)
            if ((dz - curvature * s * s) / s <= line) break
            val px = gx + stepX * s
            val py = gy + stepY * s
            if (line > Double.NEGATIVE_INFINITY) {
                var level = TerrainLayer.SKIP_LEVELS
                while (level >= 2) {
                    if (!terrain.block(px, py, s * pxPerM, east, -north, level, block)) break
                    val exitM = block[1] / pxPerM
                    if (exitM > minStepM * 0.5) {
                        // The line the ground must clear, eye + line*s + curvature*s^2, is convex in s: its lowest
                        // point over the block is at an end or at its vertex.
                        val sEnd = s + exitM
                        var floorLine = minOf(eyeM + line * s + curvature * s * s, eyeM + line * sEnd + curvature * sEnd * sEnd)
                        val vertex = -line / (2 * curvature)
                        if (vertex > s && vertex < sEnd) floorLine = minOf(floorLine, eyeM + line * vertex + curvature * vertex * vertex)
                        if (block[0] < floorLine) {
                            skipped++
                            // T437: the last sample may be a crest whose top lies before the block.
                            if (refine && !s1.isNaN() && t1 > t0 && crest(gx, gy, eyeM, stepX, stepY, pxPerM, s0, s1, t1, s, best)) {
                                best = climbT
                                bestS = climbS
                                record?.climb(climbS, climbT)
                                if (best >= stopTan) { stopped = true; break@march }
                            }
                            s1 = Double.NaN
                            s0 = Double.NaN
                            s = sEnd + 0.01 // past the side, so a ray going west or north lands in the next block
                            continue@march
                        }
                    }
                    level -= 2
                }
            }
            val v = terrain.sample(px, py, s * pxPerM)
            if (v == Terrain.OUTSIDE) break
            if (!v.isNaN()) {
                n++
                reached = s
                val t = (v - curvature * s * s - eyeM) / s
                if (t > best) {
                    best = t
                    bestS = s
                    record?.rise(s, t)
                    if (best >= stopTan) { stopped = true; break }
                }
                // T437: the sample before this one is a crest among the samples: climb to its top between its neighbours.
                if (refine && !s1.isNaN() && t1 >= t && t1 > t0 && crest(gx, gy, eyeM, stepX, stepY, pxPerM, s0, s1, t1, s, best)) {
                    best = climbT
                    bestS = climbS
                    record?.climb(climbS, climbT)
                    if (best >= stopTan) { stopped = true; break }
                }
                s0 = s1
                t0 = t1
                s1 = s
                t1 = t
            } else {
                // T545 (ADR 0087 item 1): no data here; kept as a candidate when the ground at 0 m would be seen (the sea
                // beyond the tiles, merged in after the sweep only where an ocean polygon lies under it).
                if (record != null) {
                    val t = (-curvature * s * s - eyeM) / s
                    if (t > best) record.candidate(s, t)
                }
                s1 = Double.NaN
                s0 = Double.NaN
            }
            s += max(minStepM, s * growth)
        }
        // T437: the last sample with data may be a crest whose top lies past it (the early exit, the range's end).
        if (refine && !stopped && !s1.isNaN() && t1 > t0) {
            val hi = minOf(rangeM, s1 + max(minStepM, s1 * growth))
            if (crest(gx, gy, eyeM, stepX, stepY, pxPerM, s0, s1, t1, hi, best)) {
                best = climbT
                bestS = climbS
                record?.climb(climbS, climbT)
            }
        }
        steps += n
        skips += skipped
        distanceM = bestS
        reachedM = reached
        return best
    }

    /**
     * T437: the crest at [s1] (tangent [t1]) between the samples at [s0] (NaN: none, a step before) and [hi]: when it comes
     * within [Horizon.REFINE_SLOPE] times half the bracket over [s1] of [best], every cell between the two is sampled at the
     * layer's cell size, then halves of a cell either side of the highest down to an eighth, staying strictly between them. True (and [climbS], [climbT] set) when it
     * found a tangent above [best].
     */
    private fun crest(
        gx: Double, gy: Double, eyeM: Double, stepX: Double, stepY: Double, pxPerM: Double,
        s0: Double, s1: Double, t1: Double, hi: Double, best: Double,
    ): Boolean {
        val lo = if (s0.isNaN()) max(0.0, s1 - (hi - s1)) else s0
        if (t1 + Horizon.REFINE_SLOPE * (hi - lo) / 2 / s1 < best) return false
        crests++
        val cellM = terrain.cellPx(s1 * pxPerM) / pxPerM
        var sc = s1
        var tc = t1
        var taken = 0L
        // Every cell between the neighbours (a crest's ground can hold several bumps a step apart), then halves of a
        // cell either side of the highest, down to an eighth.
        var h = cellM
        var sn = lo + h
        while (sn < hi) {
            if (abs(sn - s1) > h / 2) {
                val v = terrain.sample(gx + stepX * sn, gy + stepY * sn, sn * pxPerM)
                taken++
                if (v != Terrain.OUTSIDE && !v.isNaN()) {
                    val tn = (v - curvature * sn * sn - eyeM) / sn
                    if (tn > tc) { sc = sn; tc = tn }
                }
            }
            sn += h
        }
        val hMin = cellM / 8
        h /= 2
        while (h >= hMin) {
            val base = sc
            for (d in doubleArrayOf(-h, h)) {
                val sq = base + d
                if (sq <= lo || sq >= hi) continue
                val v = terrain.sample(gx + stepX * sq, gy + stepY * sq, sq * pxPerM)
                taken++
                if (v == Terrain.OUTSIDE || v.isNaN()) continue
                val tn = (v - curvature * sq * sq - eyeM) / sq
                if (tn > tc) { sc = sq; tc = tn }
            }
            h /= 2
        }
        refined += taken
        steps += taken
        if (tc <= best) return false
        climbS = sc
        climbT = tc
        return true
    }

    /** How far (m, at most [rangeM]) the terrain's layers reach along the ray from ([gx], [gy]) toward ([east], [north]). */
    fun coverageM(gx: Double, gy: Double, east: Double, north: Double, pxPerM: Double, rangeM: Double = this.rangeM): Double =
        minOf(rangeM, terrain.exitPx(gx, gy, east, -north) / pxPerM)
}

/**
 * The horizon seen from a point, one bin per bearing (T181): [angleDeg] is the highest apparent elevation angle of the
 * terrain toward bearing `i * stepDeg` (clockwise from true north; negative from a summit, whose horizon dips below
 * level), [distanceM] how far away that highest ground is, [reachedM] how far the data reached along that bearing
 * (less than [rangeM] where the terrain's layers end). Bearings without any data are flat (angle 0, distance 0) and
 * counted in [bearingsWithoutData].
 */
class HorizonProfile(
    val lat: Double,
    val lon: Double,
    /** Ground elevation at the point, metres (EGM2008). */
    val groundM: Double,
    val observerHeightM: Double,
    val stepDeg: Double,
    val rangeM: Double,
    val angleDeg: DoubleArray,
    val distanceM: DoubleArray,
    val reachedM: DoubleArray,
    /** Samples taken over all bearings. */
    val samples: Long,
    val bearingsWithoutData: Int,
    /** T397: how [groundM] was chosen (the bilinear value unless [summit] lifted it). */
    val observer: ObserverGround = ObserverGround.bilinear(groundM),
    /** T397: the summit rule the sweep stood under (null: off, the default); [Viewshed.peaks] leaves its own feature out. */
    val summit: SummitRule? = null,
    /** T545 (ADR 0087 item 1): the visible ground the sweep saw, when it was asked for ([Horizon.sweep]'s `record`); null otherwise. */
    val ground: GroundRecord? = null,
) {
    val size: Int get() = angleDeg.size

    /**
     * T397: the bearings whose highest ground lies within [withinM] of the observer and above level: a viewpoint standing
     * under ground a step away (the finding of 2026-11-29: 51 at Gibraltar Rock over z12 data). Callers pass two fine cells.
     */
    fun bearingsRisingWithin(withinM: Double): Int = angleDeg.indices.count { distanceM[it] > 0 && distanceM[it] <= withinM && angleDeg[it] > 0 }

    fun bearingDeg(i: Int): Double = i * stepDeg

    /** The horizon angle toward any [bearingDeg], linear between the two nearest bins. */
    fun angleAt(bearingDeg: Double): Double {
        val b = ((bearingDeg % 360) + 360) % 360 / stepDeg
        val i = floor(b).toInt() % size
        val f = b - floor(b)
        return angleDeg[i] + (angleDeg[(i + 1) % size] - angleDeg[i]) * f
    }

    /** Distance of the highest ground toward [bearingDeg] (the nearest bin). */
    fun distanceAt(bearingDeg: Double): Double = distanceM[(((bearingDeg % 360) + 360) % 360 / stepDeg).roundToInt() % size]

    /** Index of the highest bin. */
    val highest: Int get() = angleDeg.indices.maxBy { angleDeg[it] }
}

/**
 * T545 (ADR 0087 item 1): the ground a sweep saw, one bin per bearing of its [HorizonProfile] ([bins] of them): each rise
 * of the ray's running maximum, nearest first, as its distance (m) and tangent, two floats ([rises], [riseDistanceM],
 * [riseTangent]). A crest the sweep climbed ([RayMarch.refine]) is inserted at its own distance and the later rises it
 * covers are dropped, so a bin's rises are one step function rising in both distance and tangent: the ground seen
 * between the rise before and a rise is the ground the rise stands for. Ground skipped or left behind by the early exit
 * lay below the maximum, so nothing seen is missing. [candidates]: the samples without data whose ground at 0 m would
 * have been seen then (the sea beyond the tiles, where the sweep reads NaN), in their own list; they never raise the
 * maximum. No class is read here; `horizon/SkyGround` attaches classes after the tiles are read.
 *
 * [eyeM] and [k] are the sweep's (a rise's height is `t s + drop(s) + eye`); the ground point of a rise is where the sweep
 * sampled it, [x] and [y] in Web Mercator world units (0 to 1) from the observer ([lat], [lon]) at the sweep's scale.
 * T604: [groundM] is the ground's height under the observer (the sweep's own, [HorizonProfile.groundM]), for the ground
 * nearer than a bin's first rise.
 * Written by one sweep in bin order ([begin], [end]); read-only after.
 */
class GroundRecord internal constructor(
    val bins: Int, val eyeM: Double, val k: Double, val lat: Double, val lon: Double, zoom: Int, tileSize: Int, val groundM: Double,
) {
    // Room for 64 rises a bin before growing (a summit's or a raised eye's bins hold some 40 to 310 at 100 km).
    private var dist = FloatArray(maxOf(1024, 64 * bins))
    private var tan = FloatArray(maxOf(1024, 64 * bins))
    private var size = 0
    private val starts = IntArray(bins + 1)
    private var cDist = FloatArray(64)
    private var cTan = FloatArray(64)
    private var cSize = 0
    private val cStarts = IntArray(bins + 1)
    private var open = -1
    private var next = 0

    /** The observer in world units, and world units per metre at the observer (the sweep's own scale). */
    val x0: Double = WebMercator.lonToX(lon, 0)
    val y0: Double = WebMercator.latToY(lat, 0)
    val unitsPerM: Double = 1.0 / (WebMercator.metersPerPixel(lat, zoom, tileSize) * (1L shl zoom) * tileSize)

    /** T546: the sweep's first (and smallest) step, metres (a cell of its finest layer); its steps grow by [Horizon.STEP_GROWTH]. */
    val minStepM: Double = WebMercator.metersPerPixel(lat, zoom, tileSize)

    val stepDeg: Double get() = 360.0 / bins

    internal fun begin(bin: Int) {
        check(bin == next && open < 0) { "bins are written in order" }
        open = bin
        starts[bin] = size
        cStarts[bin] = cSize
    }

    internal fun end() {
        starts[open + 1] = size
        cStarts[open + 1] = cSize
        next = open + 1
        open = -1
    }

    internal fun rise(s: Double, t: Double) {
        if (size == dist.size) { dist = dist.copyOf(size * 2); tan = tan.copyOf(size * 2) }
        dist[size] = s.toFloat()
        tan[size] = t.toFloat()
        size++
    }

    /** A crest climbed to ([s], [t]) above every rise so far: the rises past [s] it hides are dropped, then it is added. */
    internal fun climb(s: Double, t: Double) {
        val from = starts[open]
        val sf = s.toFloat()
        while (size > from && dist[size - 1] > sf) size--
        rise(s, t)
    }

    internal fun candidate(s: Double, t: Double) {
        if (cSize == cDist.size) { cDist = cDist.copyOf(cSize * 2); cTan = cTan.copyOf(cSize * 2) }
        cDist[cSize] = s.toFloat()
        cTan[cSize] = t.toFloat()
        cSize++
    }

    fun rises(bin: Int): Int = starts[bin + 1] - starts[bin]
    fun riseDistanceM(bin: Int, i: Int): Float = dist[starts[bin] + i]
    fun riseTangent(bin: Int, i: Int): Float = tan[starts[bin] + i]

    fun candidates(bin: Int): Int = cStarts[bin + 1] - cStarts[bin]
    fun candidateDistanceM(bin: Int, i: Int): Float = cDist[cStarts[bin] + i]
    fun candidateTangent(bin: Int, i: Int): Float = cTan[cStarts[bin] + i]

    val totalRises: Int get() = size
    val totalCandidates: Int get() = cSize
    val maxRises: Int get() = (0 until bins).maxOfOrNull { rises(it) } ?: 0

    /** The bytes the entries hold (8 a rise or candidate; the arrays' spare room and the bin index left out). */
    val bytes: Long get() = 8L * (size + cSize)

    /** Bearing of [bin], degrees true (the sweep's). */
    fun bearingDeg(bin: Int): Double = bin * 360.0 / bins

    /** The ground's height (m) a rise or candidate of tangent [t] at [s] metres stands for. */
    fun heightM(s: Double, t: Double): Double = t * s + Horizon.dropM(s, k) + eyeM

    /** World x (0 to 1, Web Mercator) of the ground [s] metres out along [bin], where the sweep sampled it. */
    fun x(bin: Int, s: Double): Double = x0 + sin(bin * 2 * PI / bins) * s * unitsPerM

    /** World y (0 to 1, Web Mercator, down) of the ground [s] metres out along [bin]. */
    fun y(bin: Int, s: Double): Double = y0 - cos(bin * 2 * PI / bins) * s * unitsPerM
}

/**
 * T397: a viewpoint the user chose stands on the summit, not below a cell metres away (finding of 2026-11-29: the
 * bilinear DEM at an OSM node lies metres under the summit, 14.6 m at Gibraltar Rock over z12 data, so the land a
 * step away rose 30 degrees and the summit's own node stood near the zenith). Opt-in: [Horizon.sweep] and
 * [Viewshed.compute] take one, null (off) by default; the sun line and turn-back clock, the sight line, the Panorama's
 * fix and the phone's own position never pass one. The observer's position never moves, only its ground rises
 * ([Horizon.observerGround]): to the highest of the bilinear value, the DEM's highest cell within one fine cell (at
 * least [MIN_RADIUS_M]) when that cell is a local top, and [tagM] (a named summit's tagged height) when it lies within
 * [TAG_WITHIN_M] of the DEM there. [name] is the observer's own feature: [Viewshed.peaks] never lists it (the same name
 * within [SELF_NAME_M]), nor anything within two fine cells.
 */
data class SummitRule(val tagM: Double? = null, val name: String? = null) {
    companion object {
        /** The search radius's floor, metres (one fine cell when wider): the summit tops of the finding lay 4 to 21 m from the nodes. */
        const val MIN_RADIUS_M = 20.0

        /** A tag farther than this from the DEM (metres) is taken for wrong or for another point, and not stood on. */
        const val TAG_WITHIN_M = 50.0

        /** A peak of the observer's own name within this (metres) is its own feature (`Viewshed.readPeaks` merges a name within 200 m). */
        const val SELF_NAME_M = 200.0
    }
}

/**
 * T397: the observer's ground ([groundM]) and how it was chosen ([chosenBy]: [BILINEAR], [LOCAL_TOP] or [TAG]), with the
 * bilinear value at the point ([bilinearM]), the local top found ([topM] at [topDistanceM] toward [topBearingDeg]; null for none) and the tag
 * passed ([tagM]).
 */
class ObserverGround(
    val groundM: Double,
    val chosenBy: String,
    val bilinearM: Double,
    val topM: Double? = null,
    val topDistanceM: Double? = null,
    val topBearingDeg: Double? = null,
    val tagM: Double? = null,
) {
    fun json(): Map<String, Any?> = linkedMapOf(
        "groundM" to round1(groundM), "chosenBy" to chosenBy, "bilinearM" to round1(bilinearM),
        "topM" to topM?.let(::round1), "topDistanceM" to topDistanceM?.let(::round1),
        "topBearingDeg" to topBearingDeg?.let(::round1), "tagM" to tagM,
    )

    companion object {
        const val BILINEAR = "bilinear"
        const val LOCAL_TOP = "localTop"
        const val TAG = "tag"

        fun bilinear(groundM: Double): ObserverGround = ObserverGround(groundM, BILINEAR, groundM)

        private fun round1(v: Double) = kotlin.math.round(v * 10) / 10
    }
}

/**
 * The terrain horizon around a point (T181), written once for the sun-and-shade point answer and the viewshed
 * (T182): from a point, for bearings every `stepDeg`, the highest apparent elevation angle of the ground with the
 * distance it comes from, over a [Terrain] of a fine layer near and a coarser one out to the range, with Earth's
 * curvature and refraction coefficient [REFRACTION_K] (0.13, the standard terrestrial value).
 *
 * What T182 calls: [windowsAround] for the windows to read around a point (a fine window [NEAR_CELLS] cells out, a
 * window [COARSE_ZOOMS] zooms coarser out to the range), [terrainAround] to read them (`DemPyramid::window` on the
 * phone), then [sweep] for the [HorizonProfile]. For a visibility test along one bearing (is the ground at distance d
 * seen?), [RayMarch.maxTangent] over the same terrain gives the highest tangent between the point and any distance
 * (`rangeM` = d), the test being the target's own tangent against it; [dropM] is the curvature term both use.
 */
object Horizon {
    /** Terrestrial refraction coefficient: the line of sight curves down with 0.13 of Earth's curvature. */
    const val REFRACTION_K = 0.13

    /** Mean Earth radius, metres. */
    const val EARTH_RADIUS_M = 6_371_000.0

    /** Bearing step of a sweep, degrees. */
    const val DEFAULT_STEP_DEG = 1.0

    /**
     * How far out a ray looks, metres. 30 km: a 3,000 m relief at that distance stands 5.7 degrees above level, and
     * the curvature drop there (61 m) is already part of the answer.
     */
    const val DEFAULT_RANGE_M = 30_000.0

    /**
     * T194 (T188's follow-up): below this apparent sun altitude, degrees, a cast-shadow ray looks at most
     * [LOW_SUN_RANGE_M] toward the sun (`CastShadow.rangeFor`). From about 7.6 degrees down the relief rule asks for the
     * whole [DEFAULT_RANGE_M], so a sun tile's coarse window toward a low sun grows to some 200k cells, which made a
     * phone tile take over a second (T188).
     */
    const val LOW_SUN_DEG = 5.0

    /**
     * T194: how far a ray toward a sun below [LOW_SUN_DEG] looks, metres. Measured with `devtool shade --reference` on
     * Rainier (T194's report): against the reference march, 30, 20 and 15 km left the same cells wrong at 3.9 and 1.7
     * degrees with the sun south-west, and 15 km lit 0.26 percent more cells than 30 km 25 km west of the summit with a
     * 2.2 degree sun behind it (0.16 percent at 20 km). A z14 tile reads some 40 percent fewer cells (278k to 169k at
     * 3.9 degrees) and took 1.0 s on the emulator against 1.4 to 1.8 s uncapped (1.7 degrees: 1.05 against 1.14 to
     * 1.38 s); the rays' samples stay the same, so the march, most of a low-sun tile, is not what it cuts. Ground that
     * shades a cell from farther away stands over 1,300 m above it at a 5 degree sun.
     */
    const val LOW_SUN_RANGE_M = 15_000.0

    /** A ray's step grows by this share of its distance (after a first run of one-cell steps). */
    const val STEP_GROWTH = 0.02

    /**
     * T437: a crest among a ray's samples is climbed ([RayMarch.refine]) when its tangent comes within this slope times
     * half its bracket (over its distance) of the best so far: ground rising at most 1 in 1 between the samples could
     * stand that much higher than the higher of them.
     */
    const val REFINE_SLOPE = 1.0

    /**
     * The fine layer is used this many of its cells out from a ray's start; the coarse layer beyond. Measured on
     * Rainier at z13 (T181): against a reference march (40 km, steps of 0.5 percent, a coarse layer 2 zooms down,
     * 128 near cells), 64 near cells left 0.67 percent of the cells sunlit that the reference shades, 128 left
     * 0.19 percent; the step's growth (1, 2 or 4 percent: 0.65, 0.67, 0.77) and the range (30 or 40 km: equal)
     * mattered far less.
     */
    const val NEAR_CELLS = 128

    /** The coarse layer is this many zooms coarser than the fine one (8 times the cell). */
    const val COARSE_ZOOMS = 3

    /** Eye height of a standing person, metres (the point answer and the viewshed). */
    const val EYE_HEIGHT_M = 1.7

    private const val DEG = PI / 180

    /** How far the line of sight drops below the level at the start over [distanceM]: curvature less refraction. */
    fun dropM(distanceM: Double, k: Double = REFRACTION_K): Double = distanceM * distanceM * (1 - k) / (2 * EARTH_RADIUS_M)

    /**
     * The windows a sweep from ([lat], [lon]) needs, each with its band ([TerrainLayer.untilPx]): the fine one at
     * [zoom] reaching [NEAR_CELLS] cells (plus two) around the point, and when [COARSE_ZOOMS] coarser exists, one
     * around the point out to [rangeM].
     */
    fun windowsAround(lat: Double, lon: Double, zoom: Int, rangeM: Double = DEFAULT_RANGE_M, tileSize: Int = 256, coarseZooms: Int = COARSE_ZOOMS): List<Pair<MercatorWindow, Double>> {
        val gx = WebMercator.lonToX(lon, zoom) * tileSize
        val gy = WebMercator.latToY(lat, zoom) * tileSize
        val out = ArrayList<Pair<MercatorWindow, Double>>()
        fun square(z: Int, radiusPx: Int): MercatorWindow {
            val scale = 1.0 / (1L shl (zoom - z))
            val cx = floor(gx * scale).toInt()
            val cy = floor(gy * scale).toInt()
            return MercatorWindow(z, cx - radiusPx, cy - radiusPx, 2 * radiusPx + 1, 2 * radiusPx + 1, tileSize)
        }
        val coarse = if (coarseZooms > 0) zoom - coarseZooms else -1
        out += square(zoom, NEAR_CELLS + 2) to (if (coarse >= 0) NEAR_CELLS.toDouble() else Double.POSITIVE_INFINITY)
        if (coarse >= 0) {
            val mpp = WebMercator.metersPerPixel(lat, coarse, tileSize)
            out += square(coarse, ceil(rangeM / mpp).toInt() + 2) to Double.POSITIVE_INFINITY
        }
        return out
    }

    /** T408: aloft, the middle layer reaches this far, metres (peaks within it are tested over cells some 100 m wide). */
    const val ALOFT_MID_M = 60_000.0

    /** T408: aloft, a window above the fine one is at most this many cells from its centre to its edge (about 1,300 a side). */
    const val ALOFT_HALF_CELLS = 640

    /**
     * T408: the windows a sweep from the air needs (the Horizon view looking down): [windowsAround]'s fine window at [zoom],
     * then a middle one at least [COARSE_ZOOMS] coarser out to [ALOFT_MID_M], then a coarse one out to [rangeM] (200 km);
     * each above the fine one at the finest zoom whose half side stays within [ALOFT_HALF_CELLS] cells, so a read stays
     * under some 1,300 by 1,300 cells a window whatever the range (z8 for 200 km at 47 degrees north). A layer that would
     * be no coarser than the one before it is left out.
     */
    fun windowsAloft(lat: Double, lon: Double, zoom: Int, rangeM: Double, tileSize: Int = 256): List<Pair<MercatorWindow, Double>> {
        val gx = WebMercator.lonToX(lon, zoom) * tileSize
        val gy = WebMercator.latToY(lat, zoom) * tileSize
        fun square(z: Int, radiusPx: Int): MercatorWindow {
            val scale = 1.0 / (1L shl (zoom - z))
            val cx = floor(gx * scale).toInt()
            val cy = floor(gy * scale).toInt()
            return MercatorWindow(z, cx - radiusPx, cy - radiusPx, 2 * radiusPx + 1, 2 * radiusPx + 1, tileSize)
        }
        fun zoomFor(reachM: Double, finest: Int): Int {
            var z = finest
            while (z > 0 && reachM / WebMercator.metersPerPixel(lat, z, tileSize) > ALOFT_HALF_CELLS) z--
            return z
        }
        val refMpp = WebMercator.metersPerPixel(lat, zoom, tileSize)
        val midZ = zoomFor(minOf(ALOFT_MID_M, rangeM), zoom - COARSE_ZOOMS).coerceAtLeast(0)
        val farZ = zoomFor(rangeM, midZ)
        val mid = midZ < zoom && rangeM > NEAR_CELLS * refMpp
        val far = mid && farZ < midZ && rangeM > ALOFT_MID_M
        val out = ArrayList<Pair<MercatorWindow, Double>>()
        out += square(zoom, NEAR_CELLS + 2) to (if (mid) NEAR_CELLS.toDouble() else Double.POSITIVE_INFINITY)
        if (mid) {
            val reach = if (far) ALOFT_MID_M else rangeM
            out += square(midZ, ceil(reach / WebMercator.metersPerPixel(lat, midZ, tileSize)).toInt() + 2) to (if (far) reach / refMpp else Double.POSITIVE_INFINITY)
        }
        if (far) out += square(farZ, ceil(rangeM / WebMercator.metersPerPixel(lat, farZ, tileSize)).toInt() + 2) to Double.POSITIVE_INFINITY
        return out
    }

    /**
     * T430 (ADR 0077: the Horizon view reads the Panorama's range): the windows a sweep on the ground out to [rangeM] needs.
     * To [DEFAULT_RANGE_M] they are [windowsAround]'s (fine, then one window [COARSE_ZOOMS] coarser); farther (the `viewRange`
     * setting's 100 km) [windowsAloft]'s layering, so no window passes some 1,300 cells a side whatever the range: at 47 degrees
     * north from z14, z10 to 60 km and z9 to 100 km (about 2.3 million cells against a single z11 window's 15 million).
     */
    fun windowsTo(lat: Double, lon: Double, zoom: Int, rangeM: Double, tileSize: Int = 256): List<Pair<MercatorWindow, Double>> =
        if (rangeM <= DEFAULT_RANGE_M) windowsAround(lat, lon, zoom, rangeM, tileSize) else windowsAloft(lat, lon, zoom, rangeM, tileSize)

    /** The terrain of [windowsAround], each window read by [read]. */
    fun terrainAround(lat: Double, lon: Double, zoom: Int, rangeM: Double = DEFAULT_RANGE_M, tileSize: Int = 256, coarseZooms: Int = COARSE_ZOOMS, read: (MercatorWindow) -> ElevationGrid): Terrain =
        Terrain.read(windowsAround(lat, lon, zoom, rangeM, tileSize, coarseZooms), read)

    /**
     * T397: the observer's ground at ([lat], [lon]) over [terrain] under [summit] ([SummitRule]; null: the bilinear value,
     * as before). Throws when the terrain has no data at the point itself.
     *
     * The local top is read from the finest layer: its highest cell whose centre lies within the radius (one fine cell,
     * at least [SummitRule.MIN_RADIUS_M]), taken only when no neighbour of it is higher (on a slope the highest cell in
     * the disc sits on its uphill edge, with higher ground beyond it, so the ground stays the bilinear value). The tag
     * is taken when it lies within [SummitRule.TAG_WITHIN_M] of the higher of the bilinear value and the top. The ground
     * only rises: the highest of the three.
     */
    fun observerGround(terrain: Terrain, lat: Double, lon: Double, summit: SummitRule?): ObserverGround {
        val gx = terrain.gx(lon)
        val gy = terrain.gy(lat)
        val ground = terrain.sample(gx, gy)
        require(ground != Terrain.OUTSIDE && !ground.isNaN()) { "no elevation at $lat, $lon" }
        if (summit == null) return ObserverGround.bilinear(ground)
        val layer = terrain.layers[0]
        val w = layer.grid.width
        val h = layer.grid.height
        val v = layer.grid.values
        val mpp = WebMercator.metersPerPixel(lat, terrain.zoom, terrain.tileSize)
        val radiusPx = max(SummitRule.MIN_RADIUS_M, mpp) / mpp
        // The point in the layer's cell coordinates (cell (i, j) centred at (i, j)).
        val px = gx - layer.window.x0 - 0.5
        val py = gy - layer.window.y0 - 0.5
        var top = Float.NEGATIVE_INFINITY
        var ti = -1
        var tj = -1
        for (j in maxOf(0, floor(py - radiusPx).toInt())..minOf(h - 1, ceil(py + radiusPx).toInt())) {
            for (i in maxOf(0, floor(px - radiusPx).toInt())..minOf(w - 1, ceil(px + radiusPx).toInt())) {
                val e = v[j * w + i]
                if (e.isNaN() || e <= top) continue
                val dx = i - px
                val dy = j - py
                if (dx * dx + dy * dy > radiusPx * radiusPx) continue
                top = e
                ti = i
                tj = j
            }
        }
        var isTop = ti >= 0
        if (isTop) {
            loop@ for (j in tj - 1..tj + 1) for (i in ti - 1..ti + 1) {
                if (i == ti && j == tj) continue
                if (i < 0 || j < 0 || i >= w || j >= h) { isTop = false; break@loop } // the edge of the data: cannot tell
                val e = v[j * w + i]
                if (!e.isNaN() && e > top) { isTop = false; break@loop }
            }
        }
        val topM = if (isTop) top.toDouble() else null
        val topDistanceM = if (isTop) kotlin.math.hypot(ti - px, tj - py) * mpp else null
        val topBearingDeg = if (isTop) ((kotlin.math.atan2(ti - px, -(tj - py)) * 180 / PI) + 360) % 360 else null
        val dem = max(ground, topM ?: ground)
        val tag = summit.tagM?.takeIf { kotlin.math.abs(it - dem) <= SummitRule.TAG_WITHIN_M }
        return when {
            tag != null && tag > dem -> ObserverGround(tag, ObserverGround.TAG, ground, topM, topDistanceM, topBearingDeg, summit.tagM)
            topM != null && topM > ground -> ObserverGround(topM, ObserverGround.LOCAL_TOP, ground, topM, topDistanceM, topBearingDeg, summit.tagM)
            else -> ObserverGround(ground, ObserverGround.BILINEAR, ground, topM, topDistanceM, topBearingDeg, summit.tagM)
        }
    }

    /**
     * The horizon from ([lat], [lon]) at [observerHeightM] above the ground: one ray per bearing every [stepDeg]
     * (360 / [stepDeg] bins, so the step should divide 360), each out to [rangeM] over [terrain] ([RayMarch]).
     * T397: [summit] (opt-in, null by default) raises the ground a chosen viewpoint stands on ([observerGround]).
     * T437: [refine] (on by default) climbs each crest the steps stepped over ([RayMarch.refine]); off, the march as before
     * (devtool `panorama --no-refine` measures the difference). Throws when the terrain has no data at the point itself.
     * T545 (ADR 0087 item 1): [record] (off by default) also keeps the visible ground ([HorizonProfile.ground], a
     * [GroundRecord]); the profile itself is bit for bit the same either way.
     */
    fun sweep(
        terrain: Terrain, lat: Double, lon: Double, stepDeg: Double = DEFAULT_STEP_DEG, rangeM: Double = DEFAULT_RANGE_M,
        observerHeightM: Double = 0.0, k: Double = REFRACTION_K, summit: SummitRule? = null, refine: Boolean = true,
        record: Boolean = false,
    ): HorizonProfile {
        require(stepDeg > 0 && stepDeg <= 90) { "stepDeg must be in (0, 90]" }
        val n = (360 / stepDeg).roundToInt()
        val gx = terrain.gx(lon)
        val gy = terrain.gy(lat)
        val observer = observerGround(terrain, lat, lon, summit)
        val ground = observer.groundM
        val eye = ground + observerHeightM
        val mpp = WebMercator.metersPerPixel(lat, terrain.zoom, terrain.tileSize)
        val march = RayMarch(terrain, rangeM, STEP_GROWTH, k, refine)
        val angle = DoubleArray(n)
        val dist = DoubleArray(n)
        val reached = DoubleArray(n)
        val seen = if (record) GroundRecord(n, eye, k, lat, lon, terrain.zoom, terrain.tileSize, ground) else null
        var empty = 0
        for (i in 0 until n) {
            val b = i * 360.0 / n * DEG
            seen?.begin(i)
            val t = march.maxTangent(gx, gy, eye, sin(b), cos(b), 1 / mpp, mpp, record = seen)
            seen?.end()
            if (t == Double.NEGATIVE_INFINITY) {
                empty++
                reached[i] = march.coverageM(gx, gy, sin(b), cos(b), 1 / mpp)
                continue
            }
            angle[i] = atan(t) / DEG
            dist[i] = march.distanceM
            reached[i] = march.coverageM(gx, gy, sin(b), cos(b), 1 / mpp)
        }
        return HorizonProfile(lat, lon, observer.groundM, observerHeightM, 360.0 / n, rangeM, angle, dist, reached, march.steps, empty, observer, summit, seen)
    }

    /** Tangent of an elevation angle in degrees. */
    internal fun tanDeg(deg: Double): Double = tan(deg * DEG)
}
