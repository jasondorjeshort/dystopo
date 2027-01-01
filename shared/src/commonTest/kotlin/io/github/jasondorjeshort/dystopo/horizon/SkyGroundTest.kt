package io.github.jasondorjeshort.dystopo.horizon

import io.github.jasondorjeshort.dystopo.dem.GroundRecord
import io.github.jasondorjeshort.dystopo.dem.Horizon
import io.github.jasondorjeshort.dystopo.dem.HorizonProfile
import io.github.jasondorjeshort.dystopo.dem.Terrain
import io.github.jasondorjeshort.dystopo.dem.TerrainFixture
import io.github.jasondorjeshort.dystopo.geo.WebMercator
import io.github.jasondorjeshort.dystopo.mvt.Feature
import io.github.jasondorjeshort.dystopo.mvt.Geometry
import io.github.jasondorjeshort.dystopo.mvt.Layer
import io.github.jasondorjeshort.dystopo.mvt.Polygon
import io.github.jasondorjeshort.dystopo.mvt.TilePoint
import io.github.jasondorjeshort.dystopo.mvt.Value
import io.github.jasondorjeshort.dystopo.mvt.VectorTile
import io.github.jasondorjeshort.dystopo.style.DefaultOsmStyle
import io.github.jasondorjeshort.dystopo.style.StyleLayer
import kotlin.math.PI
import kotlin.math.atan
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * T545 (ADR 0087): the record of the visible ground ([GroundRecord]) and its spans ([SkyGround]) on synthetic terrain whose
 * answer is known: a lake in sight, a lake behind a ridge, a lake below a summit, the sea at 0 m, the sea without data
 * and the two joined along one ray, a dry lake; the profile bit for bit the same with the record and without; the table's
 * colours the map style's.
 */
class SkyGroundTest {
    private val deg = PI / 180
    private val lat = 46.0
    private val lon = -121.0
    private val zoom = 12

    /** A terrain of one window at [zoom] reaching [rangeM] around the point. */
    private fun terrain(f: TerrainFixture, rangeM: Double): Terrain =
        f.terrain(listOf(f.window(zoom, (rangeM / f.mpp(zoom)).roundToInt() + 4) to Double.POSITIVE_INFINITY))

    /** Ground metres east and north of the fixture's point for a world point ([x], [y]). */
    private fun metres(x: Double, y: Double): Pair<Double, Double> {
        val m = WebMercator.metersPerPixel(lat, 0, 1)
        return (x - WebMercator.lonToX(lon, 0)) * m to -(y - WebMercator.latToY(lat, 0)) * m
    }

    /** Classes from a function of ground metres east and north. */
    private fun classes(at: (Double, Double) -> GroundClass?) = SkyGround.Classes { x, y, _ -> metres(x, y).let { (e, n) -> at(e, n) } }

    private fun disc(ce: Double, cn: Double, r: Double): (Double, Double) -> Boolean = { e, n -> hypot(e - ce, n - cn) <= r }

    private fun sweep(f: TerrainFixture, rangeM: Double, eye: Double = 1.7, record: Boolean = true, stepDeg: Double = 1.0): HorizonProfile =
        Horizon.sweep(terrain(f, rangeM), lat, lon, stepDeg, rangeM, eye, record = record)

    private fun spansIn(s: SkyGround.Spans, bin: Int, cls: GroundClass? = null) = s.spans.filter { it.bin == bin && (cls == null || it.cls == cls) }

    /** Every bin's rises rise in distance and in tangent: one step function (two tangents a float apart may tie). */
    private fun assertMonotone(r: GroundRecord) {
        for (b in 0 until r.bins) for (i in 1 until r.rises(b)) {
            assertTrue(r.riseDistanceM(b, i) > r.riseDistanceM(b, i - 1), "bin $b rise $i distance")
            assertTrue(r.riseTangent(b, i) >= r.riseTangent(b, i - 1), "bin $b rise $i tangent")
        }
    }

    @Test
    fun aLakeInSightIsASpanAtItsDistance() {
        // Flat ground at 100 m; a lake 400 m across, its centre 2.5 km east, its surface flat at 100 m.
        val f = TerrainFixture(lat, lon) { _, _ -> 100.0 }
        val p = sweep(f, 6000.0)
        val r = assertNotNull(p.ground)
        assertMonotone(r)
        val lake = disc(2500.0, 0.0, 400.0)
        val s = SkyGround.spans(r, classes { e, n -> if (lake(e, n)) GroundClass.LAKE else null })
        val east = spansIn(s, 90, GroundClass.LAKE)
        assertEquals(1, east.size, "one lake span toward the east")
        val span = east.single()
        // From the shore at 2.1 km to the far shore at 2.9 km (a 2 percent step: 40 to 60 m).
        assertEquals(2100.0, span.distanceM, 60.0)
        assertEquals(2900.0, span.farM, 60.0)
        fun angle(d: Double) = atan((100.0 - Horizon.dropM(d) - 101.7) / d) / deg
        assertEquals(angle(2100.0), span.lowDeg, 0.002)
        assertEquals(angle(2900.0), span.highDeg, 0.002)
        assertTrue(span.lowDeg < span.highDeg)
        assertTrue(spansIn(s, 270).isEmpty(), "nothing west")
        assertEquals(GroundClass.LAKE, s.risesByClass.keys.single())
        // The scene: quads looking east, none looking west.
        val skyline = LayeredSkyline(listOf(6000.0), listOf(p), listOf(0L))
        val east60 = PanoramaScene.groundQuads(PanoramaAim(90.0, -2.0, 60.0).lens(540.0, 540.0, 1.5), s, skyline.rangesM)
        assertTrue(east60.count > 0, "quads looking east")
        assertEquals(0, PanoramaScene.groundQuads(PanoramaAim(270.0, -2.0, 60.0).lens(540.0, 540.0, 1.5), s, skyline.rangesM).count)
        // The reference march agrees.
        val bins = IntArray(r.bins) { it }
        val ref = SkyGround.reference(terrain(f, 6000.0), r, 6000.0, bins, classes { e, n -> if (lake(e, n)) GroundClass.LAKE else null })
        val a = SkyGround.agree(s, ref, bins, WebMercator.metersPerPixel(lat, zoom), 0.01)
        // The record's edges each sit up to one 2 percent step off the reference's (some 50 m of the lake's 800).
        assertTrue(a.share > 0.93, "agreement ${a.share}")
        assertEquals(0, a.binsOff, "bins off: ${a.offBins}")
    }

    @Test
    fun aRidgeHidesTheLakeBehindIt() {
        // A ridge 1 km east, 200 m high; the lake 3 km east on ground at 100 m.
        val f = TerrainFixture(lat, lon) { e, _ -> 100.0 + 200 * exp(-((e - 1000) / 150).let { it * it }) }
        val r = assertNotNull(sweep(f, 6000.0).ground)
        val lake = disc(3000.0, 0.0, 400.0)
        val s = SkyGround.spans(r, classes { e, n -> if (lake(e, n)) GroundClass.LAKE else null })
        assertTrue(spansIn(s, 90).isEmpty(), "the lake is behind the ridge")
        assertTrue(s.spans.isEmpty())
        // Without the ridge it is seen.
        val flat = TerrainFixture(lat, lon) { _, _ -> 100.0 }
        val s2 = SkyGround.spans(assertNotNull(sweep(flat, 6000.0).ground), classes { e, n -> if (lake(e, n)) GroundClass.LAKE else null })
        assertTrue(spansIn(s2, 90, GroundClass.LAKE).isNotEmpty())
    }

    @Test
    fun aLakeBelowASummitIsSeenFromTheTop() {
        // A cone 1,000 m high, 3 km round, standing on ground at 0 m; a lake 5 km north at 0 m. The eye on a 30 m
        // lookout (the bilinear read at the point lies below the cone's sharp top cells).
        val f = TerrainFixture(lat, lon) { e, n -> max(0.0, 1000 * (1 - hypot(e, n) / 3000)) }
        val p = sweep(f, 8000.0, eye = 30.0)
        val lake = disc(0.0, 5000.0, 500.0)
        val s = SkyGround.spans(assertNotNull(p.ground), classes { e, n -> if (lake(e, n)) GroundClass.LAKE else null })
        val north = spansIn(s, 0, GroundClass.LAKE)
        assertEquals(1, north.size)
        assertTrue(north.single().highDeg < 0, "below the level: ${north.single().highDeg}")
        assertEquals(4500.0, north.single().distanceM, 100.0)
        // No lake south.
        assertTrue(spansIn(s, 180).isEmpty())
    }

    /** A coast: ground at 50 m sloping east to the sea at 2 km (1 in 40); the sea at 0 m, from [nanFromM] on without data (NaN). */
    private fun coast(nanFromM: Double = Double.POSITIVE_INFINITY) = TerrainFixture(lat, lon) { e, _ ->
        when {
            e < 0 -> 50.0
            e < 2000 -> 50.0 * (2000 - e) / 2000
            e >= nanFromM -> Double.NaN
            else -> 0.0
        }
    }

    // The ocean polygon from a cell past the shore (where the bilinear read no longer blends in the bluff's foot).
    private val ocean = classes { e, _ -> if (e >= 2030) GroundClass.OCEAN else null }

    @Test
    fun theSeaAt0mIsAnOceanSpanFromItsData() {
        val r = assertNotNull(sweep(coast(), 8000.0).ground)
        assertEquals(0, r.totalCandidates)
        val s = SkyGround.spans(r, ocean)
        val east = spansIn(s, 90, GroundClass.OCEAN)
        assertEquals(1, east.size)
        assertEquals(2000.0, east.single().distanceM, 60.0)
        assertTrue(s.oceanRises > 0)
        assertEquals(s.oceanRises, s.oceanRisesAt0, "every sea rise at 0 m")
        assertEquals(0, s.oceanCandidates)
        assertEquals(1.0, s.oceanDataShare)
    }

    @Test
    fun theSeaWithoutDataIsMergedInAt0mUnderTheOcean() {
        // NaN from the shore at 2 km on: the sweep's profile never sees it, the record keeps candidates.
        val p = sweep(coast(nanFromM = 2000.0), 8000.0)
        val r = assertNotNull(p.ground)
        assertTrue(r.candidates(90) > 0, "candidates toward the sea")
        val s = SkyGround.spans(r, ocean)
        val east = spansIn(s, 90, GroundClass.OCEAN)
        assertEquals(1, east.size)
        assertTrue(east.single().farM > 7000, "the sea reaches far: ${east.single().farM}")
        assertTrue(s.oceanCandidates > 0)
        assertEquals(0, s.oceanRises)
        // Not under an ocean polygon: dropped, no data stays no data.
        val none = SkyGround.spans(r, classes { _, _ -> null })
        assertTrue(none.spans.isEmpty())
        assertTrue(none.candidatesDropped > 0)
        assertEquals(0, none.candidatesMerged)
    }

    @Test
    fun theSeaAt0mAndWithoutDataJoinInOneSpan() {
        // The sea at 0 m from 2 km to 4 km, then no data: one span along the ray, no step where the data ends.
        val r = assertNotNull(sweep(coast(nanFromM = 4000.0), 8000.0).ground)
        val s = SkyGround.spans(r, ocean)
        val east = spansIn(s, 90, GroundClass.OCEAN)
        assertEquals(1, east.size, "one span: ${east.map { it.distanceM to it.farM }}")
        val span = east.single()
        assertEquals(2000.0, span.distanceM, 60.0)
        assertTrue(span.farM > 7000)
        assertTrue(s.oceanRises > 0 && s.oceanCandidates > 0, "both kinds: ${s.oceanRises}, ${s.oceanCandidates}")
        assertEquals(s.oceanRises, s.oceanRisesAt0)
        // Its top is the 0 m sea's angle at its far end, as if the data had gone on.
        val far = span.farM
        assertEquals(atan((0 - Horizon.dropM(far) - r.eyeM) / far) / deg, span.highDeg, 1e-4)
        // The same with the data going on: the same far angle within a step (there the sweep climbs past the last sample
        // to the range's end, T437; no climb is made over no data).
        val all = spansIn(SkyGround.spans(assertNotNull(sweep(coast(), 8000.0).ground), ocean), 90, GroundClass.OCEAN).single()
        assertEquals(all.lowDeg, span.lowDeg, 1e-9)
        assertTrue(all.highDeg >= span.highDeg && all.highDeg - span.highDeg < 0.01, "${all.highDeg} against ${span.highDeg}")
    }

    @Test
    fun theProfileIsBitForBitTheSameWithTheRecord() {
        val ridge = TerrainFixture(lat, lon) { e, n -> 100.0 + 400 * exp(-((e - 1500) / 200).let { it * it }) + 300 * exp(-((n + 2500) / 300).let { it * it }) }
        for ((name, f) in listOf("ridge" to ridge, "ocean" to coast(nanFromM = 4000.0), "summit" to TerrainFixture(lat, lon) { e, n -> max(0.0, 1000 * (1 - hypot(e, n) / 3000)) })) {
            for (step in listOf(1.0, 0.5)) {
                val off = sweep(f, 8000.0, record = false, stepDeg = step)
                val on = sweep(f, 8000.0, record = true, stepDeg = step)
                assertNull(off.ground)
                assertNotNull(on.ground)
                assertContentEquals(off.angleDeg, on.angleDeg, "$name angle")
                assertContentEquals(off.distanceM, on.distanceM, "$name distance")
                assertContentEquals(off.reachedM, on.reachedM, "$name reached")
                assertEquals(off.samples, on.samples, "$name steps")
                assertEquals(off.bearingsWithoutData, on.bearingsWithoutData, "$name empty")
                assertEquals(off.groundM, on.groundM)
                assertMonotone(on.ground!!)
                // The record's last rise in a bin is the profile's highest ground.
                val r = on.ground!!
                for (b in 0 until r.bins) if (r.rises(b) > 0) {
                    assertEquals(on.distanceM[b], r.riseDistanceM(b, r.rises(b) - 1).toDouble(), on.distanceM[b] * 1e-6 + 1e-3, "$name bin $b")
                }
            }
        }
    }

    /** A tile of the `water` layer holding [features] (rings in ground metres around the point), whatever tile is asked. */
    private fun tiles(features: List<Pair<Map<String, Value>, List<Pair<Double, Double>>>>): (Int, Int, Int) -> ByteArray? = { z, x, y ->
        val m = WebMercator.metersPerPixel(lat, 0, 1)
        val x0 = WebMercator.lonToX(lon, 0)
        val y0 = WebMercator.latToY(lat, 0)
        val n = (1 shl z).toDouble()
        val fs = features.map { (props, ring) ->
            val pts = ring.map { (e, nn) -> TilePoint((((x0 + e / m) * n - x) * 4096).roundToInt(), (((y0 - nn / m) * n - y) * 4096).roundToInt()) }
            Feature(null, props, Geometry.Polygons(listOf(Polygon(pts))))
        }
        VectorTile(listOf(Layer("water", fs))).encode()
    }

    private fun square(ce: Double, cn: Double, half: Double) = listOf(ce - half to cn - half, ce + half to cn - half, ce + half to cn + half, ce - half to cn + half)

    @Test
    fun aDryLakeReadsAsLandAndTheTilesClassTheRest() {
        // T551: flat ground at 0 m, so the ocean square south lies at the sea's level (ocean far from 0 m is land).
        val f = TerrainFixture(lat, lon) { _, _ -> 0.0 }
        val p = sweep(f, 6000.0)
        val src = tiles(
            listOf(
                mapOf("class" to Value.StringValue("lake")) to square(2500.0, 0.0, 300.0), // east
                mapOf("class" to Value.StringValue("lake"), "intermittent" to Value.IntValue(1)) to square(-2500.0, 0.0, 300.0), // west, dry
                mapOf("class" to Value.StringValue("swimming_pool")) to square(0.0, 2500.0, 300.0), // north, unknown
                mapOf("class" to Value.StringValue("ocean")) to square(0.0, -2500.0, 300.0), // south
            ),
        )
        val tc = TileClasses(src, lat, 6000.0)
        val s = SkyGround.spans(assertNotNull(p.ground), tc)
        assertEquals(GroundClass.LAKE, spansIn(s, 90).single().cls)
        assertTrue(spansIn(s, 270).isEmpty(), "the dry lake is land")
        assertTrue(spansIn(s, 0).isEmpty(), "an unknown class is land")
        assertEquals(GroundClass.OCEAN, spansIn(s, 180).single().cls)
        assertTrue((tc.featureClasses["water:intermittent"] ?: 0) > 0)
        assertTrue((tc.featureClasses["water:swimming_pool"] ?: 0) > 0)
        assertEquals(12, tc.zoomFor(1000.0))
        assertTrue(tc.tilesRead > 0)
        assertEquals(0L, tc.lookupsWithoutTile)
        // No class source: no spans, every lookup counted as without a tile.
        val none = TileClasses({ _, _, _ -> null }, lat, 6000.0)
        assertTrue(SkyGround.spans(p.ground!!, none).spans.isEmpty())
        assertEquals(none.lookups, none.lookupsWithoutTile)
    }

    @Test
    fun theZoomsFollowTheNamesRead() {
        val tc = TileClasses({ _, _, _ -> null }, 47.0, 100_000.0)
        assertEquals(12, tc.zoomFor(20_000.0))
        assertEquals(11, tc.zoomFor(40_000.0))
        assertEquals(10, tc.zoomFor(90_000.0))
        assertEquals(listOf(12, 11, 10), tc.bands().map { it.first })
    }

    @Test
    fun theTableHoldsTheMapStylesColours() {
        val layers = DefaultOsmStyle.style.layers.associateBy { it.id }
        assertEquals(GroundClass.entries.toSet(), SkyGround.TABLE.keys)
        for ((cls, tint) in SkyGround.TABLE) {
            val fill = layers[tint.styleLayer] as? StyleLayer.Fill ?: error("no fill ${tint.styleLayer} for $cls")
            assertEquals(fill.color.argb and 0xFFFFFF, tint.rgb, "$cls colour")
            assertEquals(fill.opacity.at(12.0), tint.opacity, 1e-9, "$cls opacity")
        }
        assertTrue(GroundClass.entries.filter { it.water }.all { SkyGround.TABLE[it]!!.styleLayer == "water" })
    }

    @Test
    fun landCoverIsReadOnlyWhenAskedAndWaterWins() {
        val src: (Int, Int, Int) -> ByteArray? = { z, x, y ->
            val base = tiles(listOf(mapOf("class" to Value.StringValue("lake")) to square(2500.0, 0.0, 300.0)))(z, x, y)!!
            val water = VectorTile.decode(base).layer("water")!!
            val m = WebMercator.metersPerPixel(lat, 0, 1)
            val n = (1 shl z).toDouble()
            val pts = square(2500.0, 0.0, 1500.0).map { (e, nn) ->
                TilePoint((((WebMercator.lonToX(lon, 0) + e / m) * n - x) * 4096).roundToInt(), (((WebMercator.latToY(lat, 0) - nn / m) * n - y) * 4096).roundToInt())
            }
            VectorTile(listOf(water, Layer("landcover", listOf(Feature(null, mapOf("class" to Value.StringValue("wood")), Geometry.Polygons(listOf(Polygon(pts)))))))).encode()
        }
        val r = assertNotNull(sweep(TerrainFixture(lat, lon) { _, _ -> 100.0 }, 6000.0).ground)
        val water = SkyGround.spans(r, TileClasses(src, lat, 6000.0))
        assertEquals(setOf(GroundClass.LAKE), water.spans.map { it.cls }.toSet())
        val all = SkyGround.spans(r, TileClasses(src, lat, 6000.0, landCover = true))
        val east = spansIn(all, 90).map { it.cls }
        assertEquals(listOf(GroundClass.WOOD, GroundClass.LAKE, GroundClass.WOOD), east, "wood, the lake over it, wood")
    }

    @Test
    fun aCrestClimbedDropsTheRisesItHides() {
        // A narrow crest between two steps far out, on rising ground: the climb must leave one monotone step function.
        val f = TerrainFixture(lat, lon) { e, n -> 100.0 + 0.01 * hypot(e, n) + 300 * exp(-((e - 5003) / 20).let { it * it }) }
        val p = sweep(f, 8000.0)
        val r = assertNotNull(p.ground)
        assertMonotone(r)
        val b = 90
        assertEquals(p.distanceM[b], r.riseDistanceM(b, r.rises(b) - 1).toDouble(), 1e-3 + p.distanceM[b] * 1e-6)
        assertEquals(kotlin.math.tan(p.angleDeg[b] * deg), r.riseTangent(b, r.rises(b) - 1).toDouble(), 1e-6)
    }

    // ---- T546: any water since the sample before (ADR 0087, Deferred) ----

    /** Ground rising from 100 m faster than the earth curves away (all of it in sight to 8 km), with an optional ridge 500 m high [ridgeEastM] east. */
    private fun rising(ridgeEastM: Double? = null) = TerrainFixture(lat, lon) { e, n ->
        100.0 + 0.01 * hypot(e, n) + 1e-6 * (e * e + n * n) + (ridgeEastM?.let { 500 * exp(-((e - it) / 150).let { d -> d * d }) } ?: 0.0)
    }

    @Test
    fun aLakeBetweenTheRaysAndTheStepsIsHitByTheBinsItMeets() {
        // A lake 40 m along the ray and 30 m across, 5 km east, between the rays of bins 89 and 90 (87 m apart there). T551:
        // seen from 1,000 m up, looking down on it (water above the eye's level is not seen, [SkyGround.waterSeen]).
        val r = assertNotNull(sweep(rising(), 8000.0, eye = 1000.0).ground)
        val src = tiles(listOf(mapOf("class" to Value.StringValue("lake")) to listOf(4980.0 to 25.0, 5020.0 to 25.0, 5020.0 to 55.0, 4980.0 to 55.0)))
        val point = TileClasses(src, lat, 8000.0)
        val before = SkyGround.spans(r, point, along = false)
        assertTrue(before.spans.isEmpty(), "no ray's point falls in it")
        val tc = TileClasses(src, lat, 8000.0)
        val after = SkyGround.spans(r, tc)
        assertEquals(setOf(89, 90), after.spans.map { it.bin }.toSet(), "the two bins whose ground meets it")
        for (sp in after.spans) {
            assertEquals(GroundClass.LAKE, sp.cls)
            assertTrue(sp.distanceM in 4980.0..5150.0, "the rise past it: ${sp.distanceM}")
        }
        assertTrue(after.alongHits >= 2)
        assertTrue(tc.waterFound >= 2)
        assertTrue(tc.shapes.any { it.hits > 0 }, "the shape counts as touched")
    }

    @Test
    fun aLakeBehindARidgeStaysHiddenWithTheLookupSinceTheSampleBefore() {
        val r = assertNotNull(sweep(rising(ridgeEastM = 3000.0), 8000.0).ground)
        val src = tiles(listOf(mapOf("class" to Value.StringValue("lake")) to square(5000.0, 0.0, 200.0)))
        val s = SkyGround.spans(r, TileClasses(src, lat, 8000.0))
        assertTrue(spansIn(s, 90).isEmpty(), "behind the ridge")
    }

    // ---- T551: water only where it is seen ----

    @Test
    fun aLakeAtTheFootOfASlopeBehindARidgeGivesNoSpan() {
        // Flat ground at 100 m; a ridge 2 km east, 300 m high; behind it the valley floor and a lake from 3,700 m to 3,980 m
        // east, out of sight; at 4 km a wall rising to 1,500 m, seen over the ridge. The wall's first rise stands for the step
        // since the sample before it, which lies in the lake: hidden ground, so the lake gives no span.
        val f = TerrainFixture(lat, lon) { e, _ -> 100.0 + 300 * exp(-((e - 2000) / 150).let { it * it }) + if (e >= 4000) 1400.0 else 0.0 }
        val r = assertNotNull(sweep(f, 8000.0).ground)
        val lakeRing = listOf(3700.0 to -300.0, 3980.0 to -300.0, 3980.0 to 300.0, 3700.0 to 300.0)
        val src = tiles(listOf(mapOf("class" to Value.StringValue("lake")) to lakeRing))
        // The case is the one T546's lookup got wrong: the wall's first rise past the ridge has its sample before in the lake.
        val b = 90
        val first = (0 until r.rises(b)).map { r.riseDistanceM(b, it).toDouble() }.first { it > 3000 }
        val before = SkyGround.sampleBeforeM(r, first)
        assertTrue(before in 3700.0..3980.0, "the sample before the wall's first rise ($first) lies in the lake: $before")
        assertTrue((0 until r.rises(b)).none { r.riseDistanceM(b, it).toDouble() in 2300.0..first - 1 }, "nothing seen between the ridge and the wall")
        val s = SkyGround.spans(r, TileClasses(src, lat, 8000.0))
        assertTrue(s.spans.isEmpty(), "no span: ${s.spans.map { it.bin to it.distanceM }}")
        assertTrue(s.alongSkippedHidden > 0)
        // Without the ridge the lake is in sight and a span.
        val open = TerrainFixture(lat, lon) { e, _ -> 100.0 + if (e >= 4000) 1400.0 else 0.0 }
        val seen = SkyGround.spans(assertNotNull(sweep(open, 8000.0).ground), TileClasses(src, lat, 8000.0))
        assertTrue(spansIn(seen, b, GroundClass.LAKE).isNotEmpty(), "in sight without the ridge")
        // The reference agrees: nothing behind the ridge.
        val ref = SkyGround.reference(terrain(f, 8000.0), r, 8000.0, intArrayOf(b), TileClasses(src, lat, 8000.0))
        assertTrue(ref.spans.isEmpty())
    }

    @Test
    fun anOceanPolygonOverASeaStackGivesNoSpanAboveTheTolerance() {
        // The coast's sea at 0 m, a stack 60 m high and 150 m round at 3 km east, the ocean polygon over all of it.
        val f = TerrainFixture(lat, lon) { e, n ->
            val sea = when {
                e < 0 -> 50.0
                e < 2000 -> 50.0 * (2000 - e) / 2000
                else -> 0.0
            }
            max(sea, 60.0 * (1 - hypot(e - 3000, n) / 150))
        }
        val r = assertNotNull(sweep(f, 8000.0).ground)
        val s = SkyGround.spans(r, ocean)
        assertTrue(s.oceanAboveTolerance > 0, "the stack's rises are read as ocean, then land")
        // Every ocean span ends within the tolerance of 0 m, at its far end and at its top.
        for (sp in s.spans) {
            assertEquals(GroundClass.OCEAN, sp.cls)
            assertTrue(r.heightM(sp.farM, kotlin.math.tan(sp.highDeg * deg)) <= SkyGround.SEA_LEVEL_TOLERANCE_M + 1e-3, "span ${sp.bin} to ${sp.farM} m")
        }
        // Toward the stack the sea is a span up to its foot, the stack none.
        val east = spansIn(s, 90, GroundClass.OCEAN)
        assertEquals(1, east.size, "${east.map { it.distanceM to it.farM }}")
        assertTrue(east.single().farM < 2860, "the sea ends at the stack's foot: ${east.single().farM}")
        // The sea beside the stack stays: bins well clear of it reach the sea horizon past it.
        assertTrue(spansIn(s, 80, GroundClass.OCEAN).single().farM > 7000)
        assertEquals(s.oceanRises, s.oceanRisesAt0 + s.oceanAboveTolerance)
        assertEquals(s.oceanRises, s.oceanByHeight.sum())
        // The reference holds the same rule.
        val ref = SkyGround.reference(terrain(f, 8000.0), r, 8000.0, intArrayOf(90), ocean)
        assertTrue(ref.spans.all { it.farM < 2860 }, "${ref.spans.map { it.distanceM to it.farM }}")
    }

    @Test
    fun waterIsSeenOnlyBelowTheLineOverTheRiseBefore() {
        val r = assertNotNull(sweep(rising(), 8000.0).ground)
        val out = DoubleArray(2)
        fun t(h: Double, s: Double) = (h - Horizon.dropM(s, r.k) - r.eyeM) / s
        // Looking up at a lip 50 m above the eye at 4 km, the slope beyond rising on: no water past the lip is seen.
        val up = r.eyeM + 50
        assertTrue(!SkyGround.waterSeen(r, 4000.0, t(up, 4000.0), 4080.0, t(up + 40, 4080.0), out))
        // Looking down from 500 m above both: seen from the rise before on.
        val down = r.eyeM - 500
        assertTrue(SkyGround.waterSeen(r, 4000.0, t(down, 4000.0), 4080.0, t(down + 1, 4080.0), out))
        assertEquals(4000.0, out[0], 1e-6)
        assertEquals(4080.0, out[1], 1e-6)
        // Looking down at ground that falls away (the far rise lower, yet higher in angle): only past where the line over
        // the rise before meets the far rise's level.
        val tFar = t(down - 5, 4080.0) + 1e-3
        val far = r.heightM(4080.0, tFar)
        assertTrue(far < down)
        assertTrue(SkyGround.waterSeen(r, 4000.0, t(down, 4000.0), 4080.0, tFar, out))
        val meet = out[0]
        assertTrue(meet > 4000.0 && meet < 4080.0, "from $meet")
        assertEquals(4080.0, out[1], 1e-6)
        assertEquals(t(down, 4000.0), t(far, meet), 1e-9, "the far level meets the line there")
    }

    @Test
    fun theSampleBeforeIsOneStepBack() {
        val r = assertNotNull(sweep(rising(), 8000.0).ground)
        // Past 50 cells a step is 2 percent of the distance; nearer, a cell.
        assertEquals(5000.0 / 1.02, SkyGround.sampleBeforeM(r, 5000.0), 1e-9)
        assertEquals(100.0 - r.minStepM, SkyGround.sampleBeforeM(r, 100.0), 1e-9)
    }

    // ---- T604: the ground from the observer's feet to the first rise ----

    private val allBins = IntArray(360) { it }

    private fun flat(h: Double) = TerrainFixture(lat, lon) { _, _ -> h }

    /** Spans and reference of [f] with [c], the reference checked to hold the same first span toward [bin]. */
    private fun both(f: TerrainFixture, c: SkyGround.Classes, bin: Int, agrees: Boolean = true): SkyGround.Spans {
        val r = assertNotNull(sweep(f, 6000.0).ground)
        val s = SkyGround.spans(r, c)
        val ref = SkyGround.reference(terrain(f, 6000.0), r, 6000.0, allBins, c)
        val a = spansIn(s, bin).firstOrNull()
        val b = spansIn(ref, bin).firstOrNull()
        assertEquals(a?.cls, b?.cls, "the reference's class toward $bin")
        if (a != null && b != null) assertEquals(a.lowDeg, b.lowDeg, 0.5, "the reference's low angle toward $bin")
        if (agrees) assertEquals(0, SkyGround.agree(s, ref, allBins, r.minStepM).binsOff)
        return s
    }

    @Test
    fun t604AViewerOnTheSeaSeesWaterFromStraightDown() {
        val s = both(flat(0.0), classes { _, _ -> GroundClass.OCEAN }, 90)
        assertEquals(360, s.spans.size, "one span a bin")
        for (sp in s.spans) {
            assertEquals(GroundClass.OCEAN, sp.cls)
            assertEquals(-90.0, sp.lowDeg, 1e-9)
            assertTrue(sp.highDeg < 0 && sp.highDeg > -0.1, "to the sea's horizon: ${sp.highDeg}")
        }
    }

    @Test
    fun t604AViewerInALakeSeesItFromStraightDownToItsShore() {
        val lake = disc(0.0, 0.0, 1000.0)
        val s = both(flat(100.0), classes { e, n -> if (lake(e, n)) GroundClass.LAKE else null }, 90)
        val east = spansIn(s, 90).single()
        assertEquals(-90.0, east.lowDeg, 1e-9)
        assertEquals(1000.0, east.farM, 30.0)
        // A lake that ends within the first cell ends at its shore (8 m out).
        val small = disc(0.0, 0.0, 8.0)
        val pond = spansIn(both(flat(100.0), classes { e, n -> if (small(e, n)) GroundClass.POND else null }, 90), 90).single()
        assertEquals(-90.0, pond.lowDeg, 1e-9)
        assertEquals(atan(-1.7 / 8) / deg, pond.highDeg, 0.1)
    }

    @Test
    fun t604OnABeachTheWaterBeginsAtItsShore() {
        val s = both(flat(1.0), classes { e, _ -> if (e >= 5) GroundClass.OCEAN else null }, 90)
        val east = spansIn(s, 90).single()
        assertEquals(atan(-1.7 / 5) / deg, east.lowDeg, 0.1)
        assertEquals(5.0, east.distanceM, 0.1)
        assertTrue(spansIn(s, 270).isEmpty(), "land behind")
    }

    @Test
    fun t604OnLandWithNoWaterNearNothingChanges() {
        assertTrue(both(flat(100.0), classes { _, _ -> null }, 90).spans.isEmpty())
        // A lake from 500 m on: its low angle the rise before it, as before.
        val s = both(flat(100.0), classes { e, _ -> if (e >= 500) GroundClass.LAKE else null }, 90)
        assertEquals(atan(-1.7 / 500) / deg, spansIn(s, 90).single().lowDeg, 0.02)
        // Water only between two ends of land, inside the first cell: land.
        assertTrue(spansIn(both(flat(100.0), classes { e, _ -> if (e in 8.0..14.0) GroundClass.POND else null }, 90), 90).isEmpty())
    }

    @Test
    fun t604ASeaRockIsLandDownToTheSeasHeight() {
        // A rock 10 m high whose east side falls 0.6 m a metre to the sea under the viewer, the ocean polygon over all of it.
        val f = TerrainFixture(lat, lon) { e, _ -> if (e < 0) 10.0 else max(0.0, 10 - 0.6 * e) }
        // The rock's edge lies inside the first cell, where the reference's finer steps see another slope: no count of bins.
        val s = both(f, classes { _, _ -> GroundClass.OCEAN }, 90, agrees = false)
        val sp = spansIn(s, 90).single()
        assertTrue(sp.lowDeg > -60, "the rock under the viewer is land: ${sp.lowDeg}")
        assertTrue(sp.distanceM in 5.0..24.0, "the sea begins at the rock's foot: ${sp.distanceM}")
        assertTrue(spansIn(s, 270).isEmpty(), "the rock itself is land")
    }

    // ---- T623: no water above the eye's level ----

    /** Flat ground at 100 m; a slope from 2,000 m to a bench at 300 m (2,400 to 2,900 m east), a wall behind it. */
    private fun bench() = TerrainFixture(lat, lon) { e, _ ->
        when {
            e < 2000 -> 100.0
            e < 2400 -> 100.0 + (e - 2000) / 2
            e < 2900 -> 300.0
            else -> 300.0 + (e - 2900)
        }
    }

    private val benchLake = classes { e, n -> if (e in 2370.0..2900.0 && n in -400.0..400.0) GroundClass.LAKE else null }

    @Test
    fun t623ALakeOnABenchAboveTheViewerGivesNoSpan() {
        val r = assertNotNull(sweep(bench(), 6000.0).ground)
        assertTrue((0 until r.rises(90)).any { r.riseDistanceM(90, it) in 2370f..2900f }, "a rise stands in the lake")
        val s = SkyGround.spans(r, benchLake)
        assertTrue(s.spans.isEmpty(), "no water above the eye: ${s.spans.map { Triple(it.bin, it.lowDeg, it.highDeg) }}")
        assertTrue(s.aboveEye > 0, "counted")
        assertEquals(s.aboveEye, s.waterByHeightOverEye.last(), "all more than 50 m above the eye")
        assertTrue(SkyGround.reference(terrain(bench(), 6000.0), r, 6000.0, allBins, benchLake).spans.isEmpty(), "nor in the reference")
    }

    @Test
    fun t623TheSameLakeFromAboveItIsASpan() {
        val r = assertNotNull(sweep(bench(), 6000.0, eye = 500.0).ground)
        val sp = spansIn(SkyGround.spans(r, benchLake), 90, GroundClass.LAKE).single()
        assertTrue(sp.highDeg < 0)
        assertEquals(2370.0, sp.distanceM, 60.0)
        assertEquals(2900.0, sp.farM, 60.0)
    }

    @Test
    fun t623ANarrowLakeBelowTheEyeEndsAtTheWaterNotAtTheFarBank() {
        // The eye 50 m above flat ground; a lake 30 m wide just before a bank that rises 1 in 1 past the eye's level.
        val r0 = assertNotNull(sweep(flat(100.0), 6000.0, eye = 50.0).ground)
        // It lies between two of the sweep's samples (60 m apart there), so no sample falls in it.
        val k = (0 until r0.rises(90)).first { r0.riseDistanceM(90, it) > 3000 }
        val before = r0.riseDistanceM(90, k).toDouble()
        val f = TerrainFixture(lat, lon) { e, _ -> if (e < before + 30) 100.0 else 100.0 + 6 * (e - before - 30) }
        val r = assertNotNull(sweep(f, 6000.0, eye = 50.0).ground)
        val src = tiles(listOf(mapOf("class" to Value.StringValue("lake")) to listOf(before + 2 to -200.0, before + 28 to -200.0, before + 28 to 200.0, before + 2 to 200.0)))
        val s = SkyGround.spans(r, TileClasses(src, lat, 6000.0))
        val sp = spansIn(s, 90, GroundClass.LAKE).single()
        assertTrue(sp.highDeg < 0, "below the eye's level: ${sp.highDeg}")
        assertEquals(atan(-50.0 / before) / deg, sp.highDeg, 0.06)
        assertTrue(sp.highDeg > sp.lowDeg)
        assertTrue(s.alongCut > 0, "counted")
        assertEquals(0, s.aboveEye)
    }

    @Test
    fun t623ALakeWhoseFarEdgeReadsAboveTheEyeIsKeptUpToTheLevel() {
        // The eye 20 m above a lake whose polygon runs on over the far bank's foot: one sample on the lake, the next on the
        // bank well above the eye, still in the polygon. The water between them is seen up to the level.
        val f = TerrainFixture(lat, lon) { e, _ -> if (e < 1000) 100.0 else 100.0 + 3 * (e - 1000) }
        val r = assertNotNull(sweep(f, 6000.0, eye = 20.0).ground)
        val s = SkyGround.spans(r, classes { e, n -> if (e in 300.0..1150.0 && n in -400.0..400.0) GroundClass.LAKE else null })
        val sp = spansIn(s, 90, GroundClass.LAKE).single()
        assertTrue(sp.highDeg <= 0 && sp.highDeg > -0.05, "up to the level: ${sp.highDeg}")
        assertTrue(s.aboveEye > 0, "the bank's later rises in the polygon are land")
    }

    @Test
    fun t623AViewerOnALakesShoreKeepsTheLakeTheElevationReadsAboveTheEye() {
        // The lake from 40 m out, its elevation read as rising: 100 m at the viewer's shore, 1.5 m above the eye at the far one.
        val eye = 1.7
        val f = TerrainFixture(lat, lon) { e, _ -> if (e < 40) 100.0 else 100.0 + minOf(1.0, (e - 40) / 1460) * (eye + 1.5) }
        val r = assertNotNull(sweep(f, 6000.0, eye).ground)
        val lake = classes { e, n -> if (e in 40.0..1500.0 && n in -700.0..700.0) GroundClass.LAKE else null }
        val s = SkyGround.spans(r, lake)
        val sp = spansIn(s, 90, GroundClass.LAKE).single()
        assertEquals(0, s.aboveEye)
        assertEquals(1500.0, sp.farM, 40.0)
        // Kept, and drawn up to the eye's level at most.
        assertTrue(sp.highDeg <= 0 && sp.highDeg > -0.05, "up to the level: ${sp.highDeg}")
    }
}
