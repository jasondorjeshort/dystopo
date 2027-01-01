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
 *   rise, its class and first distance). T604: the ground nearer than a bin's first rise has its class too ([near]).
 * - **Water only below the eye** (T623): water the eye looks up at is land ([EYE_TOLERANCE_M]).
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

        /**
         * T546 (ADR 0087, Deferred: "any water since the sample before"): the class of any water that meets the convex
         * quadrilateral [quad] (four world points, x and y in turn: the ground a rise at [distanceM] stands for), null for
         * none. The default finds none (a source of points only).
         */
        fun waterIn(quad: DoubleArray, distanceM: Double): GroundClass? = null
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
        /** T546: the rises read as land at their point that water since the sample before made water ([spans]' `along`). */
        val alongHits: Int = 0,
        /** T546: the lookups of water since the sample before made ([Classes.waterIn]). */
        val alongLookups: Int = 0,
        /**
         * T551: the rises read as ocean (at their point or since the sample before) whose ground lies more than
         * [SEA_LEVEL_TOLERANCE_M] from 0 m: rock under the ocean polygon (a sea stack, a cliff the polygon covers), read as land.
         */
        val oceanAboveTolerance: Int = 0,
        /**
         * T551: the rises read as ocean, as data, before the tolerance, by their ground's distance from 0 m in metres: one
         * count for each bucket of [OCEAN_HEIGHT_EDGES_M] (below its first edge, between each two, at or above its last).
         */
        val oceanByHeight: IntArray = IntArray(OCEAN_HEIGHT_EDGES_M.size + 1),
        /**
         * T551: the rises read as land whose stretch since the sample before the ray did not see (that sample hidden, or no
         * water there could clear the line of sight: [waterSeen]), looked up at their point only.
         */
        val alongSkippedHidden: Int = 0,
        /** T623: the rises read as water at their own point whose ground lies more than [EYE_TOLERANCE_M] above the eye: read as land. */
        val aboveEye: Int = 0,
        /** T623: the rises whose water, found since the sample before, was cut below the rise (its far bank stands above the water). */
        val alongCut: Int = 0,
        /**
         * T623: the rises read as water at their own point, before the rule, by their ground's height above the eye: one count
         * for each bucket of [EYE_HEIGHT_EDGES_M] (at or below the eye, between each two edges, above the last).
         */
        val waterByHeightOverEye: IntArray = IntArray(EYE_HEIGHT_EDGES_M.size + 1),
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

    /**
     * A rise of the ocean class whose ground lies within this of 0 m counts as the sea read as data (`oceanRisesAt0`).
     * T551: and only such a rise is ocean; one farther from 0 m is land (rock the ocean polygon covers: Haystack Rock at
     * `cannon-beach`, fjord walls at `fiordland`). From the DEM's sea samples (`devtool panorama --water`, `sea.byHeightM`):
     * at `cannon-beach`, `table-mountain` and `fiordland` 99.8, 98.8 and 96.5 percent of the ocean rises lie within 2 m of
     * 0 m (cannon-beach's sea reads 1 to 2 m), the next metre holds 0.06 to 0.16 percent, and the rest spread over 3 to
     * more than 50 m (rock, most at fiordland): the sea's reading ends at 2 m.
     */
    const val SEA_LEVEL_TOLERANCE_M = 2.0

    /** T551: the edges (metres from 0 m) of [Spans.oceanByHeight]'s buckets. */
    val OCEAN_HEIGHT_EDGES_M = doubleArrayOf(1.0, 2.0, 3.0, 5.0, 10.0, 20.0, 50.0)

    private fun heightBucket(h: Double): Int {
        val a = abs(h)
        var k = 0
        while (k < OCEAN_HEIGHT_EDGES_M.size && a >= OCEAN_HEIGHT_EDGES_M[k]) k++
        return k
    }

    /**
     * T623: a rise whose own point is water is land when its ground lies more than this above the eye: a level sheet of
     * water is never seen from below it. The tolerance is for the elevation data's error at a lake's shore. Measured at
     * `lake-louise` (`devtool panorama --water`, `aboveEye.byHeightM`; the viewer beside the lake): of the lake's 40 rises
     * above the eye 33 read up to 2 m above it, one the next metre and 6 from 3 to 10 m. What the tolerance keeps is drawn up
     * to the eye's level only ([topOf]), so no water stands above the level whatever the error.
     */
    const val EYE_TOLERANCE_M = 2.0

    /** T623: the edges (metres above the eye) of [Spans.waterByHeightOverEye]'s buckets. */
    val EYE_HEIGHT_EDGES_M = doubleArrayOf(0.0, 0.5, 1.0, 2.0, 3.0, 5.0, 10.0, 50.0)

    private fun eyeBucket(over: Double): Int {
        var k = 0
        while (k < EYE_HEIGHT_EDGES_M.size && over > EYE_HEIGHT_EDGES_M[k]) k++
        return k
    }

    /** Whether ground [h] metres high holds no water for an eye at [eyeM]: more than [EYE_TOLERANCE_M] above it (T623). */
    private fun overEye(h: Double, eyeM: Double): Boolean = h > eyeM + EYE_TOLERANCE_M

    /** What [cls] at ground [h] metres high is under the height rules: T551's for the ocean, T623's for all water; null for land. */
    private fun held(cls: GroundClass?, h: Double, eyeM: Double): GroundClass? = when {
        cls == null || !cls.water -> cls
        cls == GroundClass.OCEAN && abs(h) > SEA_LEVEL_TOLERANCE_M -> null
        overEye(h, eyeM) -> null
        else -> cls
    }

    /**
     * T623: the tangent a class is seen up to at a rise ([s] m, tangent [t]): the rise's own, but water the elevation reads
     * above the eye (within [EYE_TOLERANCE_M]) only up to the eye's level.
     */
    private fun topOf(record: GroundRecord, cls: GroundClass?, s: Double, t: Double): Double =
        if (cls?.water != true || record.heightM(s, t) <= record.eyeM) t else min(t, -Horizon.dropM(s, record.k) / s)

    /**
     * T623: whether the ground between two successive samples, [s0] below the eye and [s] above it, still reads [cls] where
     * it passes the eye's height (taken as straight between them): then the water is seen up to the level, though the second
     * sample's own point is over the tolerance (a lake's polygon over the foot of its far bank).
     */
    private fun levelIn(record: GroundRecord, classes: Classes, bin: Int, s0: Double, t0: Double, s: Double, t: Double, cls: GroundClass): Boolean {
        val h0 = record.heightM(s0, t0)
        if (h0 > record.eyeM || s0 < sampleBeforeM(record, s) * 0.999 - 1) return false
        val x = s0 + (s - s0) * (record.eyeM - h0) / (record.heightM(s, t) - h0)
        return classes.classAt(record.x(bin, x), record.y(bin, x), x) == cls
    }

    /**
     * T623: the tangent of the highest water that [waterSeen] admits between [a0] and [a1] metres: water at the lower of the
     * two rises' heights [hmin], at its farthest there (or at its own horizon, where nearer).
     */
    private fun waterTop(record: GroundRecord, hmin: Double, a0: Double, a1: Double): Double {
        val c = Horizon.dropM(1.0, record.k)
        val x = (if (c > 0) kotlin.math.sqrt(max(0.0, record.eyeM - hmin) / c) else a1).coerceIn(a0, a1)
        return (hmin - record.eyeM) / x - c * x
    }

    /**
     * T604: the ground from the observer's feet to a bin's first rise. [feet] its class straight down (null: land); where the
     * first rise's class is another, [shoreM] is where the one ends ([shoreT] its tangent); equal classes leave [shoreM] 0.
     */
    private class Near(val feet: GroundClass?, val shoreM: Double, val shoreT: Double)

    /** The halvings of the stretch to the first rise that find its shore: a cell of 30 m to half a millimetre. */
    private const val SHORE_HALVINGS = 16

    /**
     * T604: the stretch from the observer's feet to the first rise of [bin] ([s] m, tangent [t], class [cls] under the height
     * rules). Its height is taken as straight between [GroundRecord.groundM] and the rise's (the sweep's own view of the
     * ground between two samples), and a class along it is held to the same height rules ([held]). The same class at both
     * ends runs through; land at both ends stays land; else the stretch is halved on the class at the feet to find where
     * that one ends.
     */
    private fun near(record: GroundRecord, classes: Classes, bin: Int, s: Double, t: Double, cls: GroundClass?): Near {
        val h1 = record.heightM(s, t)
        fun h(x: Double) = record.groundM + (h1 - record.groundM) * x / s
        fun at(x: Double) = held(classes.classAt(record.x(bin, x), record.y(bin, x), x), h(x), record.eyeM)
        val feet = at(0.0)
        if (feet == cls) return Near(feet, 0.0, Double.NEGATIVE_INFINITY)
        var lo = 0.0
        var hi = s
        repeat(SHORE_HALVINGS) {
            val mid = (lo + hi) / 2
            if (at(mid) == feet) lo = mid else hi = mid
        }
        return Near(feet, hi, min(t, (h(hi) - Horizon.dropM(hi, record.k) - record.eyeM) / hi))
    }

    private const val DEG = PI / 180

    /**
     * The ground a rise at [s] metres stands for begins at the sweep's sample before it: the sweep steps by
     * [Horizon.STEP_GROWTH] of the distance, at least [GroundRecord.minStepM] (a skip or a crest climb aside, which only
     * moves the sample before nearer).
     */
    fun sampleBeforeM(record: GroundRecord, s: Double): Double {
        val grown = s / (1 + Horizon.STEP_GROWTH)
        return if (grown * Horizon.STEP_GROWTH >= record.minStepM) grown else max(0.0, s - record.minStepM)
    }

    /**
     * T551: where, between the rise before ([s0] m, tangent [t0]) and the rise at [s] (tangent [t]), water could be seen:
     * water lies no higher than the land on either side of it (the lower of the two rises' heights, `hmin`), and is seen
     * only where it would rise above the line of sight over [s0] (tangent [t0]), i.e. where
     * `hmin - eye - drop(x) - t0 x > 0`. Above the eye's level (looking up at a lip) no such water is seen; looking down it is
     * seen from just past [s0] on. Writes the stretch's ends (metres) into [out] and returns true, or false for none.
     */
    fun waterSeen(record: GroundRecord, s0: Double, t0: Double, s: Double, t: Double, out: DoubleArray): Boolean {
        val hmin = min(record.heightM(s0, t0), record.heightM(s, t))
        // g(x) = a - t0 x - c x^2 (concave): positive between its roots.
        val a = hmin - record.eyeM
        // T623: never from below, however thin the sliver a float's rounding would leave.
        if (a > 0) return false
        val c = Horizon.dropM(1.0, record.k)
        var lo: Double
        var hi: Double
        if (c <= 0.0) {
            when {
                t0 > 0 -> { lo = Double.NEGATIVE_INFINITY; hi = a / t0 }
                t0 < 0 -> { lo = a / t0; hi = Double.POSITIVE_INFINITY }
                else -> return false
            }
        } else {
            // The roots of c x^2 + t0 x - a = 0, in the form that keeps its precision when c is tiny.
            val d = t0 * t0 + 4 * c * a
            if (d <= 0) return false
            val q = -0.5 * (t0 + (if (t0 >= 0) 1.0 else -1.0) * kotlin.math.sqrt(d))
            val r1 = q / c
            val r2 = if (q != 0.0) -a / q else -r1
            lo = min(r1, r2)
            hi = max(r1, r2)
        }
        lo = max(lo, s0)
        hi = min(hi, s)
        if (hi <= lo) return false
        out[0] = lo
        out[1] = hi
        return true
    }

    /**
     * The spans of [record] with classes from [classes] (ADR 0087 items 4 and 5). T546 (ADR 0087, Deferred, the narrow-water
     * trigger fired at T545): with [along] (on by default), a rise its own point reads as land (or land cover) is water when
     * any water meets the ground it stands for: from the sweep's sample before it ([sampleBeforeM]) to the rise, across its
     * bin ([Classes.waterIn]), so water narrower than a step, or than the bins' spacing, is hit in every bin that crosses it.
     *
     * T551 (ADR 0087 items 4 and 5: water only on ground a ray sees): that stretch is read only when the ray saw it, that is
     * when the sample before the rise was a rise too (the rise before lies one step back: the ground rose into view at both
     * ends, and between two samples the sweep takes it as straight), and of it only where water could be seen ([waterSeen]:
     * water lies no higher than the land either side of it, so a tarn behind a lip above the eye's level is hidden even when
     * the slope beyond it rises into view). When the sample before lay below the running maximum
     * (behind a ridge, or skipped as below it), the line of sight meets the ground somewhere in that step, at a point the
     * record cannot place (it keeps no hidden sample's height), so the rise is looked up at its own point only: the stretch
     * may be all hidden ground (a lake at the foot of the slope that rises into view). And a rise read as ocean is ocean only
     * within [SEA_LEVEL_TOLERANCE_M] of 0 m; rock the ocean polygon covers (a sea stack) is land.
     *
     * T604: the ground from the observer's feet to the first rise (one elevation cell out) is classed by its two ends
     * ([near]): water from straight down (-90 degrees) where the observer stands in or over water, its shore found between
     * the ends where only one is water. A bin whose first samples have no data keeps its first rise's own angle.
     *
     * T623: a rise whose own point is water more than [EYE_TOLERANCE_M] above the eye is land ([Spans.aboveEye]), the first
     * one too, and its step is not looked up: looking up at a lake on a bench shows its lip, not its surface. Only where the
     * sample before was water below the eye and the ground between is still that water at the eye's height ([levelIn]) is
     * the span kept, up to the level. Water found
     * along the step is below the eye by [waterSeen]; its span ends at the height where that water is seen ([waterTop]), not
     * at the rise, which may be a far bank above the eye ([Spans.alongCut]). Every water class follows the rule, rivers too:
     * a river falling steeply toward the viewer could be seen from below, and is left out with the rest.
     */
    fun spans(record: GroundRecord, classes: Classes, along: Boolean = true): Spans {
        val started = TimeSource.Monotonic.markNow()
        val out = ArrayList<Span>()
        val byClass = HashMap<GroundClass, Int>()
        var hidden = 0
        var merged = 0
        var dropped = 0
        var oceanRises = 0
        var oceanAt0 = 0
        var oceanCandidates = 0
        var alongHits = 0
        var alongLookups = 0
        var alongSkipped = 0
        var oceanAbove = 0
        var aboveEye = 0
        var alongCut = 0
        val overEyeBy = IntArray(EYE_HEIGHT_EDGES_M.size + 1)
        val oceanByHeight = IntArray(OCEAN_HEIGHT_EDGES_M.size + 1)
        val quad = DoubleArray(8)
        val seen = DoubleArray(2)
        val half = PI / record.bins
        for (bin in 0 until record.bins) {
            val n = record.rises(bin)
            val m = record.candidates(bin)
            // The bin's direction in world units per metre (the record's x and y, without a sine and cosine a lookup).
            val a = bin * 2 * PI / record.bins
            val ux = sin(a) * record.unitsPerM
            val uy = -cos(a) * record.unitsPerM
            // T546: the bin's two edges, likewise.
            val lx = sin(a - half) * record.unitsPerM
            val ly = -cos(a - half) * record.unitsPerM
            val rx = sin(a + half) * record.unitsPerM
            val ry = -cos(a + half) * record.unitsPerM
            var i = 0
            var j = 0
            var best = Double.NEGATIVE_INFINITY
            var prevT = Double.NaN
            var prevS = 0.0
            var prevWater = false
            var cur: GroundClass? = null
            var lowT = 0.0
            var highT = 0.0
            var firstD = 0.0
            var lastD = 0.0
            fun close() {
                val c = cur ?: return
                // T623: water wholly above the eye's level (inside the tolerance) holds no angle.
                if (highT >= lowT) out += Span(bin, atan(lowT) / DEG, atan(highT) / DEG, c, firstD, lastD)
                cur = null
            }
            while (i < n || j < m) {
                val takeRise = j >= m || (i < n && record.riseDistanceM(bin, i) <= record.candidateDistanceM(bin, j))
                val s: Double
                val t: Double
                val cls: GroundClass?
                // The tangent the class is seen up to: the rise's, or less (T623).
                var top: Double
                var fromStep = false
                if (takeRise) {
                    s = record.riseDistanceM(bin, i).toDouble()
                    t = record.riseTangent(bin, i).toDouble()
                    i++
                    // Behind a candidate merged before it (rises among themselves only rise; two a float apart may tie).
                    if (t < best) { hidden++; continue }
                    var c = classes.classAt(record.x0 + ux * s, record.y0 + uy * s, s)
                    var fromAlong = false
                    top = t
                    val h = record.heightM(s, t)
                    val high = c?.water == true && overEye(h, record.eyeM)
                    if (c?.water == true) overEyeBy[eyeBucket(h - record.eyeM)]++
                    // The first rise's stretch, from the observer's feet, is [near]'s (T604).
                    if (along && !prevT.isNaN() && (c == null || !c.water)) {
                        val s0 = sampleBeforeM(record, s)
                        // T551: the stretch since the sample before was seen only when that sample was the rise before,
                        // and only where water no higher than the land at either end could clear the line over it.
                        if (prevS < s0 * 0.999 - 1) {
                            alongSkipped++
                        } else if (!prevWater) {
                            if (!waterSeen(record, prevS, prevT, s, t, seen)) {
                                alongSkipped++
                            } else {
                                // T546: any water in the stretch, across the bin; not when the rise before was water already
                                // (the water it stands for runs on into this step: its far shore, not narrow water).
                                val a0 = seen[0]
                                val a1 = seen[1]
                                quad[0] = record.x0 + lx * a0; quad[1] = record.y0 + ly * a0
                                quad[2] = record.x0 + rx * a0; quad[3] = record.y0 + ry * a0
                                quad[4] = record.x0 + rx * a1; quad[5] = record.y0 + ry * a1
                                quad[6] = record.x0 + lx * a1; quad[7] = record.y0 + ly * a1
                                alongLookups++
                                classes.waterIn(quad, s)?.let { w ->
                                    c = w
                                    fromAlong = true
                                    top = min(t, waterTop(record, min(record.heightM(prevS, prevT), h), a0, a1))
                                }
                            }
                        }
                    }
                    if (c == GroundClass.OCEAN) {
                        oceanRises++
                        oceanByHeight[heightBucket(h)]++
                        // T551: ocean only near 0 m; rock under the ocean polygon is land.
                        if (abs(h) <= SEA_LEVEL_TOLERANCE_M) oceanAt0++ else { c = null; oceanAbove++; fromAlong = false }
                    }
                    if (high && c != null && !(prevWater && levelIn(record, classes, bin, prevS, prevT, s, t, c))) { c = null; aboveEye++ }
                    fromStep = fromAlong
                    if (fromAlong) alongHits++ else top = topOf(record, c, s, t)
                    cls = c
                } else {
                    s = record.candidateDistanceM(bin, j).toDouble()
                    t = record.candidateTangent(bin, j).toDouble()
                    j++
                    if (t <= best) { dropped++; continue }
                    if (classes.classAt(record.x0 + ux * s, record.y0 + uy * s, s) != GroundClass.OCEAN || overEye(0.0, record.eyeM)) { dropped++; continue }
                    cls = GroundClass.OCEAN
                    top = topOf(record, cls, s, t)
                    merged++
                    oceanCandidates++
                }
                best = t
                prevS = s
                prevWater = cls?.water == true
                if (cls != null) byClass[cls] = (byClass[cls] ?: 0) + 1
                // T604: the ground nearer than the first rise; not across samples without data.
                val first = if (prevT.isNaN() && s <= record.minStepM * 1.001) near(record, classes, bin, s, t, cls) else null
                if (first?.feet != null && first.shoreM > 0) {
                    out += Span(bin, -90.0, atan(topOf(record, first.feet, first.shoreM, first.shoreT)) / DEG, first.feet, 0.0, first.shoreM)
                }
                if (cls != null && cls == cur) {
                    highT = max(highT, top)
                    lastD = s
                } else {
                    close()
                    if (cls != null) {
                        cur = cls
                        lowT = first?.shoreT ?: if (prevT.isNaN()) t else prevT
                        highT = top
                        firstD = first?.shoreM ?: s
                        lastD = s
                    }
                }
                // T623: the bank above the water is land; the next rise's water starts a span of its own.
                if (fromStep && top < t) { alongCut++; close() }
                prevT = t
            }
            close()
        }
        val ms = started.elapsedNow().inWholeMicroseconds / 1000.0
        return Spans(
            record.stepDeg, record.bins, out, record.totalRises, hidden, merged, dropped, byClass, oceanRises, oceanAt0, oceanCandidates, ms,
            alongHits = alongHits, alongLookups = alongLookups, oceanAboveTolerance = oceanAbove, oceanByHeight = oceanByHeight,
            alongSkippedHidden = alongSkipped, aboveEye = aboveEye, alongCut = alongCut, waterByHeightOverEye = overEyeBy,
        )
    }

    /** The step growth of the [reference] march: a sample every 0.1 percent of the distance (the record's sweep: 2 percent). */
    const val REFERENCE_GROWTH = 0.001

    /**
     * The brute-force reference for [bins] of [record]: each bin marched again over [terrain] from the record's observer in
     * steps of [growth] of the distance (at least an eighth of a cell of the first layer, from one cell out), with no skipping, no crest climb and no
     * early exit before the ground could no longer be seen; every sample with data above the running maximum is looked up
     * in [classes], and a sample without data counts as ground at 0 m (raising the maximum) only where [classes] says
     * ocean. The same rules for spans as [spans]: the ground nearer than one cell only raises the maximum and takes its class
     * from its two ends (T604, [near]), and water above the eye is land (T623). Slow (some 5,000 samples a ray to 100 km); `devtool panorama --reference`.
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
        var aboveEye = 0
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
                if (highT >= lowT) out += Span(bin, atan(lowT) / DEG, atan(highT) / DEG, c, firstD, lastD)
                cur = null
            }
            // In steps down to an eighth of a cell (the crest climb's finest), so the reference is finer than the record near
            // too; the ground nearer than the sweep's first sample (one cell) only raises the maximum (T604: its class is [near]'s).
            val minStep = mpp / 8
            var s = minStep
            var gap = false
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
                    var cls = classes.classAt(record.x(bin, s), record.y(bin, s), s)
                    if (nan && (cls != GroundClass.OCEAN || overEye(0.0, record.eyeM))) { gap = true; s += step; continue }
                    // T551: as [spans], ocean only within the tolerance of 0 m.
                    var rock = false
                    if (cls == GroundClass.OCEAN && !nan && abs(v) > SEA_LEVEL_TOLERANCE_M) { cls = null; rock = true }
                    // T623: as [spans], no water above the eye.
                    if (cls?.water == true && overEye(if (nan) 0.0 else v, record.eyeM)) { cls = null; aboveEye++ }
                    val top = topOf(record, cls, s, t)
                    rises++
                    trace += s
                    trace += t
                    if (rock) oceanRises++
                    if (cls == GroundClass.OCEAN) {
                        if (nan) oceanNaN++ else {
                            oceanRises++
                            oceanAt0++
                        }
                    }
                    best = t
                    if (cls != null) byClass[cls] = (byClass[cls] ?: 0) + 1
                    val first = if (prevT.isNaN() && !gap) near(record, classes, bin, s, t, cls) else null
                    if (first?.feet != null && first.shoreM > 0) {
                        out += Span(bin, -90.0, atan(topOf(record, first.feet, first.shoreM, first.shoreT)) / DEG, first.feet, 0.0, first.shoreM)
                    }
                    if (cls != null && cls == cur) {
                        highT = max(highT, top)
                        lastD = s
                    } else {
                        close()
                        if (cls != null) {
                            cur = cls
                            lowT = first?.shoreT ?: if (prevT.isNaN()) t else prevT
                            highT = top
                            firstD = first?.shoreM ?: s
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
        return Spans(record.stepDeg, record.bins, out, rises, 0, oceanNaN, 0, byClass, oceanRises, oceanAt0, oceanNaN, ms, seen, aboveEye = aboveEye)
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

        /**
         * T546: whether this shape meets the convex quadrilateral [q] (four points in tile units, x and y in turn; a quad
         * of no width is a segment): a corner of [q] inside it, or one of its edges inside [q] or crossing one of [q]'s.
         */
        internal fun meets(q: DoubleArray): Boolean {
            var qx0 = q[0]; var qx1 = q[0]; var qy0 = q[1]; var qy1 = q[1]
            for (i in 1 until 4) {
                qx0 = min(qx0, q[2 * i]); qx1 = max(qx1, q[2 * i]); qy0 = min(qy0, q[2 * i + 1]); qy1 = max(qy1, q[2 * i + 1])
            }
            if (qx1 < minX || qx0 > maxX || qy1 < minY || qy0 > maxY) return false
            for (i in 0 until 4) if (contains(q[2 * i], q[2 * i + 1])) return true
            val bands = bandStart.size - 1
            fun band(y: Double) = ((y - minY) / (maxY - minY + 1e-9) * bands).toInt().coerceIn(0, bands - 1)
            for (k in band(max(qy0, minY))..band(min(qy1, maxY))) {
                for (b in bandStart[k] until bandStart[k + 1]) {
                    val e = 4 * bandEdges[b]
                    val x0 = edges[e]; val y0 = edges[e + 1]; val x1 = edges[e + 2]; val y1 = edges[e + 3]
                    if (max(x0, x1) < qx0 || min(x0, x1) > qx1 || max(y0, y1) < qy0 || min(y0, y1) > qy1) continue
                    if (insideQuad(q, x0, y0)) return true
                    for (i in 0 until 4) {
                        val j = (i + 1) % 4
                        if (crosses(x0, y0, x1, y1, q[2 * i], q[2 * i + 1], q[2 * j], q[2 * j + 1])) return true
                    }
                }
            }
            return false
        }
    }

    /**
     * A tile's shapes, and T546's index: a [GRID] by [GRID] grid over the tile, each cell listing (in order, water first)
     * the shapes whose box reaches into it, so a lookup reads only the shapes near it.
     */
    private class Tile(val shapes: List<Shape>) {
        val grid: Array<IntArray>
        val stamp = IntArray(shapes.size)
        var stampNow = 0

        init {
            val lists = Array(GRID * GRID) { ArrayList<Int>() }
            for ((k, sh) in shapes.withIndex()) {
                val e = sh.extent.toDouble()
                for (gy in cell(sh.minY / e)..cell(sh.maxY / e)) for (gx in cell(sh.minX / e)..cell(sh.maxX / e)) lists[gy * GRID + gx] += k
            }
            grid = Array(GRID * GRID) { lists[it].toIntArray() }
        }

        companion object {
            const val GRID = 16
            fun cell(u: Double): Int = floor(u * GRID).toInt().coerceIn(0, GRID - 1)
        }
    }

    /** T546: lookups of water since the sample before ([waterIn]) and those that found water. */
    var waterLookups = 0L
        private set
    var waterFound = 0L
        private set

    /**
     * T546 (ADR 0087, Deferred): the class of the first water shape that meets [quad] (four world points) in the tiles it
     * reaches at [distanceM]'s zoom ([zoomFor]; tiles carry a buffer, so a shape cut at a tile's edge is met from both);
     * every shape it meets counts a hit.
     */
    override fun waterIn(quad: DoubleArray, distanceM: Double): GroundClass? {
        waterLookups++
        val z = zoomFor(distanceM)
        val n = 1 shl z
        var fx0 = Double.POSITIVE_INFINITY; var fx1 = Double.NEGATIVE_INFINITY; var fy0 = Double.POSITIVE_INFINITY; var fy1 = Double.NEGATIVE_INFINITY
        for (i in 0 until 4) {
            fx0 = min(fx0, quad[2 * i] * n); fx1 = max(fx1, quad[2 * i] * n)
            fy0 = min(fy0, quad[2 * i + 1] * n); fy1 = max(fy1, quad[2 * i + 1] * n)
        }
        val q = local
        var found: GroundClass? = null
        for (ty in max(0, floor(fy0).toInt())..min(n - 1, floor(fy1).toInt())) {
            for (txRaw in floor(fx0).toInt()..floor(fx1).toInt()) {
                val tile = tile(z, txRaw.mod(n), ty) ?: continue
                // T546: the shapes in the grid cells the quad's box reaches, each once.
                val stampNow = ++tile.stampNow
                for (gy in Tile.cell(fy0 - ty)..Tile.cell(fy1 - ty)) for (gx in Tile.cell(fx0 - txRaw)..Tile.cell(fx1 - txRaw)) for (k in tile.grid[gy * Tile.GRID + gx]) {
                    if (tile.stamp[k] == stampNow) continue
                    tile.stamp[k] = stampNow
                    val s = tile.shapes[k]
                    if (!s.cls.water) continue
                    val e = s.extent.toDouble()
                    for (i in 0 until 4) {
                        q[2 * i] = (quad[2 * i] * n - txRaw) * e
                        q[2 * i + 1] = (quad[2 * i + 1] * n - ty) * e
                    }
                    if (s.meets(q)) {
                        // Every shape met is touched (a lake cut at a tile's edge is a shape in each tile); the first gives the class.
                        s.hits++
                        if (found == null) found = s.cls
                    }
                }
            }
        }
        if (found != null) waterFound++
        return found
    }

    private val local = DoubleArray(8)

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
        for (k in tile.grid[Tile.cell(v) * Tile.GRID + Tile.cell(u)]) { // T546: the shapes of the point's grid cell
            val s = tile.shapes[k]
            if (s.contains(u * s.extent, v * s.extent)) { s.hits++; return s }
        }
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

/** T546: whether ([px], [py]) lies inside or on the convex quadrilateral [q] (either winding; a quad of no width holds only its line). */
private fun insideQuad(q: DoubleArray, px: Double, py: Double): Boolean {
    var pos = false
    var neg = false
    for (i in 0 until 4) {
        val j = (i + 1) % 4
        val c = (q[2 * j] - q[2 * i]) * (py - q[2 * i + 1]) - (q[2 * j + 1] - q[2 * i + 1]) * (px - q[2 * i])
        if (c > 0) pos = true else if (c < 0) neg = true
        if (pos && neg) return false
    }
    return true
}

/** T546: whether segments a ([ax0], [ay0] to [ax1], [ay1]) and b meet (touching counts). */
private fun crosses(ax0: Double, ay0: Double, ax1: Double, ay1: Double, bx0: Double, by0: Double, bx1: Double, by1: Double): Boolean {
    fun orient(px: Double, py: Double, qx: Double, qy: Double, rx: Double, ry: Double): Int {
        val v = (qx - px) * (ry - py) - (qy - py) * (rx - px)
        return if (v > 0) 1 else if (v < 0) -1 else 0
    }
    fun on(px: Double, py: Double, qx: Double, qy: Double, rx: Double, ry: Double) =
        rx >= min(px, qx) && rx <= max(px, qx) && ry >= min(py, qy) && ry <= max(py, qy)
    val o1 = orient(ax0, ay0, ax1, ay1, bx0, by0)
    val o2 = orient(ax0, ay0, ax1, ay1, bx1, by1)
    val o3 = orient(bx0, by0, bx1, by1, ax0, ay0)
    val o4 = orient(bx0, by0, bx1, by1, ax1, ay1)
    if (o1 != o2 && o3 != o4) return true
    return (o1 == 0 && on(ax0, ay0, ax1, ay1, bx0, by0)) || (o2 == 0 && on(ax0, ay0, ax1, ay1, bx1, by1)) ||
        (o3 == 0 && on(bx0, by0, bx1, by1, ax0, ay0)) || (o4 == 0 && on(bx0, by0, bx1, by1, ax1, ay1))
}
