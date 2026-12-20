package io.github.jasondorjeshort.dystopo.horizon

import io.github.jasondorjeshort.dystopo.dem.GroundRecord
import io.github.jasondorjeshort.dystopo.dem.Horizon
import io.github.jasondorjeshort.dystopo.dem.Terrain
import io.github.jasondorjeshort.dystopo.dem.Viewshed
import io.github.jasondorjeshort.dystopo.geo.WebMercator
import io.github.jasondorjeshort.dystopo.mvt.Feature
import io.github.jasondorjeshort.dystopo.mvt.Geometry
import io.github.jasondorjeshort.dystopo.mvt.MvtDecoder
import io.github.jasondorjeshort.dystopo.mvt.TilePoint
import io.github.jasondorjeshort.dystopo.mvt.Value
import io.github.jasondorjeshort.dystopo.search.LayerFilter
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.time.TimeSource

/**
 * T545 (ADR 0087 items 4 and 5): what class of ground a sky view sees, attached after the sweep. The water classes
 * ([water]) are drawn by default; the land-cover classes only under the debug switch `classes=all`. Bare land has no
 * class (null).
 */
enum class GroundClass(val key: String, val water: Boolean) {
    OCEAN("ocean", true), LAKE("lake", true), RIVER("river", true), POND("pond", true),
    WOOD("wood", false), WETLAND("wetland", false), ROCK("rock", false), GLACIER("glacier", false),
}

/**
 * T545 (ADR 0087): the visible ground of a sweep's [GroundRecord] classed and merged into spans, the class-to-colour
 * table, the class source from the vector tiles the names read already reads ([TileClasses]) and a brute-force
 * reference ([reference]) to check the spans against.
 *
 * - **Classes after the sweep** ([spans]): one lookup per rise at its ground point; the record's candidates (samples
 *   without data whose ground at 0 m would have been seen) under an ocean polygon are merged in as rises at 0 m, the later
 *   rises they cover dropped, the rest dropped (they stay no data).
 * - **Spans**: consecutive rises of one class merge into a [Span] (its bin, its angles from the rise before to its last
 *   rise, its class and first distance). The ground nearer than a bin's first rise is land.
 * - **The table** ([TABLE]): each class's colour and opacity, the map style's fills (`style/DefaultOsmStyle.kt`: `water`,
 *   `wood`, `wetland`, `rock`, `glacier`), guarded by `SkyGroundTest`'s parity check.
 */
object SkyGround {
    /** A class's colour on the map ([rgb], 0xRRGGBB, at [opacity] over the land) and the style layer it comes from. */
    class Tint(val styleLayer: String, val rgb: Int, val opacity: Double)

    /** The class-to-colour table: data, the map style's colours (`DefaultOsmStyle`'s fills of the same name). */
    val TABLE: Map<GroundClass, Tint> = linkedMapOf(
        GroundClass.OCEAN to Tint("water", 0xa5cbe9, 1.0),
        GroundClass.LAKE to Tint("water", 0xa5cbe9, 1.0),
        GroundClass.RIVER to Tint("water", 0xa5cbe9, 1.0),
        GroundClass.POND to Tint("water", 0xa5cbe9, 1.0),
        GroundClass.WOOD to Tint("wood", 0x7fb069, 0.30),
        GroundClass.WETLAND to Tint("wetland", 0x8fc1b5, 0.35),
        GroundClass.ROCK to Tint("rock", 0xd9d4cc, 0.25),
        GroundClass.GLACIER to Tint("glacier", 0xeef6ff, 0.65),
    )

    /**
     * The class of a `water` feature: `class` ocean, lake, river or pond; `intermittent` water (a dry lake much of the
     * year) and unknown classes (the public schema's `dock`, `swimming_pool`) read as land (null).
     */
    fun waterClass(cls: String?, intermittent: Boolean): GroundClass? = if (intermittent) null else when (cls) {
        "ocean" -> GroundClass.OCEAN
        "lake" -> GroundClass.LAKE
        "river" -> GroundClass.RIVER
        "pond" -> GroundClass.POND
        else -> null
    }

    /** The class of a `landcover` feature as the map's fills group them (`wood`/`forest`, `wetland`, `rock`/`sand`, `ice`); the rest land. */
    fun landClass(cls: String?): GroundClass? = when (cls) {
        "wood", "forest" -> GroundClass.WOOD
        "wetland" -> GroundClass.WETLAND
        "rock", "sand" -> GroundClass.ROCK
        "ice" -> GroundClass.GLACIER
        else -> null
    }

    /** Where the classes come from: the class at world point ([x], [y]) (Web Mercator, 0 to 1) [distanceM] from the observer, null for land. */
    fun interface Classes {
        fun classAt(x: Double, y: Double, distanceM: Double): GroundClass?
    }

    /**
     * One span: in [bin] of the record, the ground seen from [lowDeg] to [highDeg] (apparent elevation) is [cls], its
     * nearest rise [distanceM] out and its farthest [farM].
     */
    class Span(val bin: Int, val lowDeg: Double, val highDeg: Double, val cls: GroundClass, val distanceM: Double, val farM: Double)

    /**
     * The spans of a record ([stepDeg] its bins' step) and what attaching them counted: rises looked up, candidates merged
     * (under an ocean polygon) and dropped, rises by class, the ocean seen as data ([oceanRises], [oceanRisesAt0]: within
     * [SEA_LEVEL_TOLERANCE_M] of 0 m) and as no data ([oceanCandidates]), and the time the lookups and the merge took.
     */
    class Spans(
        val stepDeg: Double, val bins: Int, val spans: List<Span>, val rises: Int, val risesHidden: Int,
        val candidatesMerged: Int, val candidatesDropped: Int, val risesByClass: Map<GroundClass, Int>,
        val oceanRises: Int, val oceanRisesAt0: Int, val oceanCandidates: Int, val lookupMs: Double,
        /** The [reference]'s own rises per bin (distance, tangent pairs, nearest first), for [agree]'s tolerance; null otherwise. */
        val seen: Map<Int, DoubleArray>? = null,
    ) {
        /** The share of the sea samples in sight that came as data, not NaN (ADR 0087's prediction: at least 0.9 by the sea). */
        val oceanDataShare: Double? get() = (oceanRises + oceanCandidates).takeIf { it > 0 }?.let { oceanRises.toDouble() / it }

        fun bearingDeg(bin: Int): Double = bin * stepDeg

        /**
         * Each span's four corners as unit directions (east, north, up; 12 numbers a span: low at the bin's left edge, low
         * at its right, high at its right, high at its left), computed once: the scene rotates them on every frame.
         */
        val directions: DoubleArray by lazy {
            val d = DoubleArray(12 * spans.size)
            for ((k, s) in spans.withIndex()) {
                val a0 = (s.bin - 0.5) * stepDeg * DEG
                val a1 = (s.bin + 0.5) * stepDeg * DEG
                val lo = s.lowDeg * DEG
                val hi = s.highDeg * DEG
                var o = 12 * k
                for ((el, az) in arrayOf(lo to a0, lo to a1, hi to a1, hi to a0)) {
                    d[o++] = cos(el) * sin(az)
                    d[o++] = cos(el) * cos(az)
                    d[o++] = sin(el)
                }
            }
            d
        }
    }

    /** A rise of the ocean class whose ground lies within this of 0 m counts as the sea read as data (`oceanRisesAt0`). */
    const val SEA_LEVEL_TOLERANCE_M = 2.0

    private const val DEG = PI / 180

    /** The spans of [record] with classes from [classes] (ADR 0087 items 4 and 5). */
    fun spans(record: GroundRecord, classes: Classes): Spans {
        val started = TimeSource.Monotonic.markNow()
        val out = ArrayList<Span>()
        val byClass = HashMap<GroundClass, Int>()
        var hidden = 0
        var merged = 0
        var dropped = 0
        var oceanRises = 0
        var oceanAt0 = 0
        var oceanCandidates = 0
        for (bin in 0 until record.bins) {
            val n = record.rises(bin)
            val m = record.candidates(bin)
            // The bin's direction in world units per metre (the record's x and y, without a sine and cosine a lookup).
            val ux = sin(bin * 2 * PI / record.bins) * record.unitsPerM
            val uy = -cos(bin * 2 * PI / record.bins) * record.unitsPerM
            var i = 0
            var j = 0
            var best = Double.NEGATIVE_INFINITY
            var prevT = Double.NaN
            var cur: GroundClass? = null
            var lowT = 0.0
            var highT = 0.0
            var firstD = 0.0
            var lastD = 0.0
            fun close() {
                val c = cur ?: return
                out += Span(bin, atan(lowT) / DEG, atan(highT) / DEG, c, firstD, lastD)
                cur = null
            }
            while (i < n || j < m) {
                val takeRise = j >= m || (i < n && record.riseDistanceM(bin, i) <= record.candidateDistanceM(bin, j))
                val s: Double
                val t: Double
                val cls: GroundClass?
                if (takeRise) {
                    s = record.riseDistanceM(bin, i).toDouble()
                    t = record.riseTangent(bin, i).toDouble()
                    i++
                    // Behind a candidate merged before it (rises among themselves only rise; two a float apart may tie).
                    if (t < best) { hidden++; continue }
                    cls = classes.classAt(record.x0 + ux * s, record.y0 + uy * s, s)
                    if (cls == GroundClass.OCEAN) {
                        oceanRises++
                        if (abs(record.heightM(s, t)) <= SEA_LEVEL_TOLERANCE_M) oceanAt0++
                    }
                } else {
                    s = record.candidateDistanceM(bin, j).toDouble()
                    t = record.candidateTangent(bin, j).toDouble()
                    j++
                    if (t <= best) { dropped++; continue }
                    if (classes.classAt(record.x0 + ux * s, record.y0 + uy * s, s) != GroundClass.OCEAN) { dropped++; continue }
                    cls = GroundClass.OCEAN
                    merged++
                    oceanCandidates++
                }
                best = t
                if (cls != null) byClass[cls] = (byClass[cls] ?: 0) + 1
                if (cls != null && cls == cur) {
                    highT = t
                    lastD = s
                } else {
                    close()
                    if (cls != null) {
                        cur = cls
                        lowT = if (prevT.isNaN()) t else prevT
                        highT = t
                        firstD = s
                        lastD = s
                    }
                }
                prevT = t
            }
            close()
        }
        val ms = started.elapsedNow().inWholeMicroseconds / 1000.0
        return Spans(
            record.stepDeg, record.bins, out, record.totalRises, hidden, merged, dropped, byClass, oceanRises, oceanAt0, oceanCandidates, ms,
        )
    }

    /** The step growth of the [reference] march: a sample every 0.1 percent of the distance (the record's sweep: 2 percent). */
    const val REFERENCE_GROWTH = 0.001

    /**
     * The brute-force reference for [bins] of [record]: each bin marched again over [terrain] from the record's observer in
     * steps of [growth] of the distance (at least an eighth of a cell of the first layer, from one cell out), with no skipping, no crest climb and no
     * early exit before the ground could no longer be seen; every sample with data above the running maximum is looked up
     * in [classes], and a sample without data counts as ground at 0 m (raising the maximum) only where [classes] says
     * ocean. The same rule for spans as [spans]. Slow (some 5,000 samples a ray to 100 km); `devtool panorama --reference`.
     */
    fun reference(terrain: Terrain, record: GroundRecord, rangeM: Double, bins: IntArray, classes: Classes, growth: Double = REFERENCE_GROWTH): Spans {
        val started = TimeSource.Monotonic.markNow()
        val mpp = WebMercator.metersPerPixel(record.lat, terrain.zoom, terrain.tileSize)
        val gx = terrain.gx(record.lon)
        val gy = terrain.gy(record.lat)
        val top = max(terrain.maxElevation, 0.0) - record.eyeM
        val out = ArrayList<Span>()
        val byClass = HashMap<GroundClass, Int>()
        var rises = 0
        var oceanRises = 0
        var oceanAt0 = 0
        var oceanNaN = 0
        val seen = HashMap<Int, DoubleArray>()
        for (bin in bins) {
            val trace = ArrayList<Double>()
            val b = bin * 2 * PI / record.bins
            val east = sin(b)
            val north = cos(b)
            var best = Double.NEGATIVE_INFINITY
            var prevT = Double.NaN
            var cur: GroundClass? = null
            var lowT = 0.0
            var highT = 0.0
            var firstD = 0.0
            var lastD = 0.0
            fun close() {
                val c = cur ?: return
                out += Span(bin, atan(lowT) / DEG, atan(highT) / DEG, c, firstD, lastD)
                cur = null
            }
            // In steps down to an eighth of a cell (the crest climb's finest), so the reference is finer than the record near
            // too; the ground nearer than the sweep's first sample (one cell) only raises the maximum: it is land to both.
            val minStep = mpp / 8
            var s = minStep
            while (s <= rangeM) {
                val drop = Horizon.dropM(s, record.k)
                if ((top - drop) / s <= best) break
                val v = terrain.sample(gx + east * s / mpp, gy - north * s / mpp, s / mpp)
                if (v == Terrain.OUTSIDE) break
                val step = max(minStep, s * growth)
                val nan = v.isNaN()
                val t = ((if (nan) 0.0 else v) - drop - record.eyeM) / s
                if (s < mpp * 0.999) {
                    if (!nan && t > best) best = t
                    s += max(minStep, s * growth)
                    continue
                }
                if (t > best) {
                    val cls = classes.classAt(record.x(bin, s), record.y(bin, s), s)
                    if (nan && cls != GroundClass.OCEAN) { s += step; continue }
                    rises++
                    trace += s
                    trace += t
                    if (cls == GroundClass.OCEAN) {
                        if (nan) oceanNaN++ else {
                            oceanRises++
                            if (abs(v) <= SEA_LEVEL_TOLERANCE_M) oceanAt0++
                        }
                    }
                    best = t
                    if (cls != null) byClass[cls] = (byClass[cls] ?: 0) + 1
                    if (cls != null && cls == cur) {
                        highT = t
                        lastD = s
                    } else {
                        close()
                        if (cls != null) {
                            cur = cls
                            lowT = if (prevT.isNaN()) t else prevT
                            highT = t
                            firstD = s
                            lastD = s
                        }
                    }
                    prevT = t
                }
                s += step
            }
            close()
            seen[bin] = trace.toDoubleArray()
        }
        val ms = started.elapsedNow().inWholeMicroseconds / 1000.0
        return Spans(record.stepDeg, record.bins, out, rises, 0, oceanNaN, 0, byClass, oceanRises, oceanAt0, oceanNaN, ms, seen)
    }

    /**
     * How [spans] agree with [reference] over [bins]: the angle (degrees) each holds of a class, and the angle where both
     * hold the same class ([Agreement.sameDeg]). A bin agrees when the angle held differently (what either holds that the
     * other does not hold of the same class) is at most [fixedDeg] plus, at each edge of each of the reference's spans in
     * it, the angle the reference's ground rises through within one of the record's steps ([growth] of the distance, at
     * least [minStepM], the sweep's first step: a cell of its finest layer) either side of the edge: the record samples every step, so an edge may move by a step (a span's first rise stands
     * for the ground since the rise before), and water less deep along the ray than a step may be stepped over (narrow
     * water, ADR 0087's named risk). [Agreement.binsOff] counts the bins that do not.
     */
    class Agreement(
        val bins: Int, val referenceDeg: Double, val spansDeg: Double, val sameDeg: Double, val binsOff: Int, val fixedDeg: Double,
        val binsWithClassReferenceOnly: Int, val binsWithClassSpansOnly: Int, val offBins: List<Int>,
    ) {
        /** The angle held alike over the larger of the two totals (1 when neither holds any). */
        val share: Double get() = max(referenceDeg, spansDeg).let { if (it <= 0) 1.0 else sameDeg / it }
    }

    fun agree(
        spans: Spans, reference: Spans, bins: IntArray, minStepM: Double, fixedDeg: Double = 0.01, growth: Double = Horizon.STEP_GROWTH,
    ): Agreement {
        val a = spans.spans.groupBy { it.bin }
        val r = reference.spans.groupBy { it.bin }
        var refDeg = 0.0
        var spDeg = 0.0
        var same = 0.0
        val off = ArrayList<Int>()
        var refOnly = 0
        var spOnly = 0
        for (bin in bins) {
            val sa = a[bin].orEmpty()
            val sr = r[bin].orEmpty()
            val da = sa.sumOf { it.highDeg - it.lowDeg }
            val dr = sr.sumOf { it.highDeg - it.lowDeg }
            var both = 0.0
            for (x in sa) for (y in sr) if (x.cls == y.cls) both += max(0.0, min(x.highDeg, y.highDeg) - max(x.lowDeg, y.lowDeg))
            refDeg += dr
            spDeg += da
            same += both
            val trace = reference.seen?.get(bin)
            // The reference's angle seen up to distance x: its last rise at or before x (the first one's before it).
            fun angleTo(x: Double): Double {
                if (trace == null || trace.isEmpty()) return 0.0
                var k = 0
                while (k + 2 < trace.size && trace[k + 2] <= x) k += 2
                return atan(trace[k + 1]) / DEG
            }
            fun edge(d: Double): Double = max(minStepM, d * growth).let { st -> angleTo(d + st) - angleTo(d - st) }
            val tol = fixedDeg + sr.sumOf { edge(it.distanceM) + edge(it.farM) }
            if (da + dr - 2 * both > tol) off += bin
            if (sr.isNotEmpty() && sa.isEmpty()) refOnly++
            if (sa.isNotEmpty() && sr.isEmpty()) spOnly++
        }
        return Agreement(bins.size, refDeg, spDeg, same, off.size, fixedDeg, refOnly, spOnly, off)
    }
}

/**
 * T545 (ADR 0087 items 4 and 6): the classes from the vector tiles the names read already reads ([tiles], a pack's or the
 * online map's `tile(z, x, y)`, null where none): the `water` layer, and `landcover` only with [landCover] (the debug
 * switch `classes=all`), each looked up at the zoom the names read reads at that distance ([zoomFor]: z12 to
 * [Viewshed.peakBandM] of z12, z11 to that of z11, down to [coarsest] beyond, as [Viewshed.readPeaks] reads). A tile is
 * read and decoded on its first lookup and kept. A point is looked up in its own tile only (tiles carry a buffer); water
 * is looked up before land cover.
 */
class TileClasses(
    private val tiles: (Int, Int, Int) -> ByteArray?,
    val lat: Double,
    val rangeM: Double,
    val landCover: Boolean = false,
    val coarsest: Int = Viewshed.peakZoom(lat, rangeM),
    val finest: Int = 12,
) : SkyGround.Classes {
    /** One polygon of a tile with a class: its bounding box and edges in tile units, indexed by rows for the even-odd test. */
    class Shape internal constructor(
        val cls: GroundClass, val z: Int, val x: Int, val y: Int, val extent: Int,
        val minX: Double, val minY: Double, val maxX: Double, val maxY: Double,
        private val edges: DoubleArray, private val bandStart: IntArray, private val bandEdges: IntArray,
    ) {
        /** Lookups that met this shape. */
        var hits = 0
            internal set

        /** The box's smaller side, tile units of [extent] a tile. */
        val minSide: Double get() = min(maxX - minX, maxY - minY)

        /** The box's smaller side in metres at latitude [lat]. */
        fun minSideM(lat: Double): Double = minSide / extent * WebMercator.metersPerPixel(lat, z, 1)

        internal fun contains(px: Double, py: Double): Boolean {
            if (px < minX || px > maxX || py < minY || py > maxY) return false
            val bands = bandStart.size - 1
            val k = ((py - minY) / (maxY - minY + 1e-9) * bands).toInt().coerceIn(0, bands - 1)
            var inside = false
            for (q in bandStart[k] until bandStart[k + 1]) {
                val e = 4 * bandEdges[q]
                val x0 = edges[e]; val y0 = edges[e + 1]; val x1 = edges[e + 2]; val y1 = edges[e + 3]
                if ((y0 > py) != (y1 > py) && px < (x1 - x0) * (py - y0) / (y1 - y0) + x0) inside = !inside
            }
            return inside
        }
    }

    private class Tile(val shapes: List<Shape>)

    private val cache = HashMap<Long, Tile?>()

    // The last tile looked up (a ray's rises mostly fall in one tile after another).
    private var lastKey = -1L
    private var lastTile: Tile? = null

    /** Tiles read with data, tiles asked for that the source did not have, their bytes, the reads' ms and the decoding's ms. */
    var tilesRead = 0
        private set
    var tilesMissing = 0
        private set
    var bytesRead = 0L
        private set
    var readMs = 0.0
        private set
    var decodeMs = 0.0
        private set

    /** Lookups made, and those whose tile the source did not have (classed as land). */
    var lookups = 0L
        private set
    var lookupsWithoutTile = 0L
        private set

    /** Features decoded by layer and class (`water:lake`, `water:intermittent`, `landcover:wood`...): unknown classes show here. */
    val featureClasses = LinkedHashMap<String, Int>()

    /** Every shape decoded so far (for the devtool's water-in-sight count). */
    val shapes: List<Shape> get() = cache.values.filterNotNull().flatMap { it.shapes }

    /** The zoom the names read reads at [distanceM]: the finest whose band reaches it, else [coarsest]. */
    fun zoomFor(distanceM: Double): Int {
        for (z in max(finest, coarsest) downTo coarsest + 1) if (distanceM <= Viewshed.peakBandM(lat, z)) return z
        return coarsest
    }

    /** The zooms read with their bands' outer edges, metres (the last to [rangeM]). */
    fun bands(): List<Pair<Int, Double>> = (max(finest, coarsest) downTo coarsest).map { z -> z to if (z == coarsest) rangeM else min(rangeM, Viewshed.peakBandM(lat, z)) }

    override fun classAt(x: Double, y: Double, distanceM: Double): GroundClass? = shapeAt(x, y, distanceM)?.cls

    /** The shape at world point ([x], [y]) read at [distanceM]'s zoom, or null for land. */
    fun shapeAt(x: Double, y: Double, distanceM: Double): Shape? = shapeAtZoom(x, y, zoomFor(distanceM))

    fun shapeAtZoom(x: Double, y: Double, z: Int): Shape? {
        lookups++
        val n = 1 shl z
        val fx = x * n
        val fy = y * n
        val ty = floor(fy).toInt()
        if (ty < 0 || ty >= n) return null
        val txRaw = floor(fx).toInt()
        val tx = txRaw.mod(n)
        val tile = tile(z, tx, ty)
        if (tile == null) { lookupsWithoutTile++; return null }
        val u = fx - txRaw
        val v = fy - ty
        for (s in tile.shapes) if (s.contains(u * s.extent, v * s.extent)) { s.hits++; return s }
        return null
    }

    private fun tile(z: Int, x: Int, y: Int): Tile? {
        val key = (z.toLong() shl 50) or (x.toLong() shl 25) or y.toLong()
        if (key == lastKey) return lastTile
        val t = if (cache.containsKey(key)) cache[key] else load(z, x, y, key)
        lastKey = key
        lastTile = t
        return t
    }

    private fun load(z: Int, x: Int, y: Int, key: Long): Tile? {
        val read = TimeSource.Monotonic.markNow()
        val bytes = tiles(z, x, y)
        readMs += read.elapsedNow().inWholeMicroseconds / 1000.0
        if (bytes == null || bytes.isEmpty()) {
            tilesMissing++
            cache[key] = null
            return null
        }
        val started = TimeSource.Monotonic.markNow()
        tilesRead++
        bytesRead += bytes.size
        val layers = if (landCover) setOf("water", "landcover") else setOf("water")
        val decoded = runCatching { MvtDecoder.decode(LayerFilter.filter(bytes, layers)) }.getOrNull()
        val shapes = ArrayList<Shape>()
        decoded?.layer("water")?.let { l ->
            for (f in l.features) {
                val raw = text(f, "class")
                val intermittent = flag(f, "intermittent")
                count("water:" + if (intermittent) "intermittent" else (raw ?: "none"))
                val cls = SkyGround.waterClass(raw, intermittent) ?: continue
                shapesOf(f, cls, z, x, y, l.extent, shapes)
            }
        }
        if (landCover) decoded?.layer("landcover")?.let { l ->
            for (f in l.features) {
                val raw = text(f, "class")
                count("landcover:" + (raw ?: "none"))
                val cls = SkyGround.landClass(raw) ?: continue
                shapesOf(f, cls, z, x, y, l.extent, shapes)
            }
        }
        val t = Tile(shapes)
        cache[key] = t
        decodeMs += started.elapsedNow().inWholeMicroseconds / 1000.0
        return t
    }

    private fun count(k: String) { featureClasses[k] = (featureClasses[k] ?: 0) + 1 }

    private fun shapesOf(f: Feature, cls: GroundClass, z: Int, x: Int, y: Int, extent: Int, into: MutableList<Shape>) {
        val g = f.geometry as? Geometry.Polygons ?: return
        for (p in g.polygons) {
            val rings: List<List<TilePoint>> = listOf(p.exterior) + p.interiors
            var edgeCount = 0
            for (r in rings) if (r.size >= 3) edgeCount += r.size
            if (edgeCount == 0) continue
            val edges = DoubleArray(4 * edgeCount)
            var minX = Double.MAX_VALUE; var minY = Double.MAX_VALUE; var maxX = -Double.MAX_VALUE; var maxY = -Double.MAX_VALUE
            var e = 0
            for (r in rings) {
                if (r.size < 3) continue
                for (i in r.indices) {
                    val a = r[i]
                    val b = r[(i + 1) % r.size]
                    edges[e++] = a.x.toDouble(); edges[e++] = a.y.toDouble(); edges[e++] = b.x.toDouble(); edges[e++] = b.y.toDouble()
                    minX = min(minX, a.x.toDouble()); maxX = max(maxX, a.x.toDouble()); minY = min(minY, a.y.toDouble()); maxY = max(maxY, a.y.toDouble())
                }
            }
            // Rows of the box, each listing the edges that reach into it: a point's even-odd count reads only its row.
            val bands = (edgeCount / 8).coerceIn(1, 1024)
            val span = maxY - minY + 1e-9
            val counts = IntArray(bands + 1)
            fun rows(k: Int): IntRange {
                val y0 = min(edges[4 * k + 1], edges[4 * k + 3])
                val y1 = max(edges[4 * k + 1], edges[4 * k + 3])
                return ((y0 - minY) / span * bands).toInt().coerceIn(0, bands - 1)..((y1 - minY) / span * bands).toInt().coerceIn(0, bands - 1)
            }
            for (k in 0 until edgeCount) for (b in rows(k)) counts[b + 1]++
            for (b in 0 until bands) counts[b + 1] += counts[b]
            val fill = counts.copyOf()
            val list = IntArray(counts[bands])
            for (k in 0 until edgeCount) for (b in rows(k)) list[fill[b]++] = k
            into += Shape(cls, z, x, y, extent, minX, minY, maxX, maxY, edges, counts, list)
        }
    }

    private fun text(f: Feature, key: String): String? = (f.properties[key] as? Value.StringValue)?.value?.takeIf { it.isNotEmpty() }

    private fun flag(f: Feature, key: String): Boolean = when (val v = f.properties[key]) {
        null -> false
        is Value.BoolValue -> v.value
        is Value.StringValue -> v.value == "1" || v.value == "yes" || v.value == "true"
        else -> (v.asDouble() ?: 0.0) != 0.0
    }
}
