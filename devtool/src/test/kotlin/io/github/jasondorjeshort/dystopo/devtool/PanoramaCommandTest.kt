package io.github.jasondorjeshort.dystopo.devtool

import io.github.jasondorjeshort.dystopo.dem.ElevationGrid
import io.github.jasondorjeshort.dystopo.dem.Horizon
import io.github.jasondorjeshort.dystopo.dem.Peak
import io.github.jasondorjeshort.dystopo.dem.Terrain
import io.github.jasondorjeshort.dystopo.geo.MercatorWindow
import io.github.jasondorjeshort.dystopo.geo.WebMercator
import io.github.jasondorjeshort.dystopo.horizon.HorizonLabels
import io.github.jasondorjeshort.dystopo.horizon.LayeredSkyline
import io.github.jasondorjeshort.dystopo.horizon.PanoramaAim
import io.github.jasondorjeshort.dystopo.horizon.PeakRim
import io.github.jasondorjeshort.dystopo.horizon.PhoneAttitude
import io.github.jasondorjeshort.dystopo.horizon.GroundClass
import io.github.jasondorjeshort.dystopo.horizon.SkyGround
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * T322: the Panorama golden (`goldens/panorama/`): synthetic ridges at 2, 8, 20 and 36 km north of a point at 45 N,
 * 0.5 E, four named, swept at 3, 10, 30 and 40 km and drawn through a 60 degree lens looking north, 4 degrees up.
 */
object PanoramaGolden {
    const val FILE = "panorama/synthetic-ridges-b0-t4-f60.png"
    const val LAT = 45.0
    const val LON = 0.5
    const val RANGE_M = 40_000.0

    private fun cone(e: Double, n: Double, ce: Double, cn: Double, h: Double, rad: Double) = max(0.0, h * (1 - sqrt((e - ce) * (e - ce) + (n - cn) * (n - cn)) / rad))

    /** Ground metres [e] east and [n] north of the point. */
    fun heightAt(e: Double, n: Double): Double =
        800.0 + cone(e, n, -600.0, 2000.0, 260.0, 900.0) + cone(e, n, 2500.0, 8000.0, 900.0, 3000.0) + cone(e, n, -4000.0, 8500.0, 700.0, 2500.0) +
            cone(e, n, 3000.0, 20_000.0, 1900.0, 6000.0) + cone(e, n, -9000.0, 21_000.0, 1500.0, 5000.0) + cone(e, n, -1000.0, 36_000.0, 3200.0, 9000.0)

    private fun latLon(e: Double, n: Double): Pair<Double, Double> {
        val mpp = WebMercator.metersPerPixel(LAT, 20)
        val gx = WebMercator.lonToX(LON, 20) * 256 + e / mpp
        val gy = WebMercator.latToY(LAT, 20) * 256 - n / mpp
        return WebMercator.yToLat(gy / 256, 20) to WebMercator.xToLon(gx / 256, 20)
    }

    val peaks: List<Peak> = listOf(
        Triple("Near Knoll", -600.0, 2000.0), Triple("East Cone", 2500.0, 8000.0), Triple("West Cone", -4000.0, 8500.0),
        Triple("Tall Dome", 3000.0, 20_000.0), Triple("Far Summit", -1000.0, 36_000.0),
    ).map { (name, e, n) -> latLon(e, n).let { (la, lo) -> Peak(name, "peak", la, lo, heightAt(e, n)) } }

    fun terrain(): Terrain = Terrain.read(Horizon.windowsAround(LAT, LON, 12, RANGE_M)) { w: MercatorWindow ->
        val z = w.zoom
        val m = WebMercator.metersPerPixel(LAT, z)
        val cx = WebMercator.lonToX(LON, z) * 256
        val cy = WebMercator.latToY(LAT, z) * 256
        ElevationGrid(w.width, w.height, m, FloatArray(w.width * w.height) { k ->
            heightAt((w.x0 + k % w.width + 0.5 - cx) * m, -(w.y0 + k / w.width + 0.5 - cy) * m).toFloat()
        })
    }

    /** T329: the same view rolled 20 degrees (a Follow aim): the level line, the tape and the names upright on a rolled lens. */
    const val ROLLED_FILE = "panorama/synthetic-ridges-b0-t4-r20-f60.png"
    const val ROLLED_DEG = 20.0

    fun render(fov: Double = 60.0, rollDeg: Double? = null): PanoramaRender.Drawn {
        val terrain = terrain()
        val skyline = LayeredSkyline.sweep(terrain, LAT, LON, LayeredSkyline.ranges(RANGE_M), 0.5, 1.7)
        val ranked = io.github.jasondorjeshort.dystopo.horizon.SkyNames.rank(PeakRim.labels(PanoramaRender.peakViews(terrain, skyline, peaks)))
        val aim = if (rollDeg == null) PanoramaAim(0.0, 4.0, fov) else PanoramaAim.follow(0.0, 4.0, rollDeg, fov)
        return PanoramaRender.draw(aim, 540.0, 540.0, 1.5, skyline, ranked)
    }

    /** The text's boxes, 2 px wider each side: where the comparison is loose (fonts differ a little by machine). */
    fun mask(d: PanoramaRender.Drawn): BooleanArray {
        val w = d.image.width
        val m = BooleanArray(w * d.image.height)
        for (b in d.textBoxes) for (y in max(0, floor(b.top).toInt() - 2) until minOf(d.image.height, b.bottom.toInt() + 3)) for (x in max(0, floor(b.left).toInt() - 2) until minOf(w, b.right.toInt() + 3)) m[y * w + x] = true
        return m
    }
}

class PanoramaCommandTest {
    /**
     * T545: `--water` on the synthetic scene: the record leaves every skyline bit for bit as it was (the hash `panorama`
     * prints), is kept on the view range's sweep alone, and a lake 3.4 km out toward 27 degrees (clear of the knoll), seen
     * from 200 m up and across
     * the 3 km range, is drawn as quads after its layers' fills; without spans the picture is the golden's.
     */
    @Test
    fun waterIsDrawnFromTheRecordAndTheSkylineStaysTheSame() {
        val terrain = PanoramaGolden.terrain()
        val ranges = LayeredSkyline.ranges(PanoramaGolden.RANGE_M)
        // From 200 m up (a lake seen from 1.7 m at 3 km is a few hundredths of a degree tall).
        val plain = LayeredSkyline.sweep(terrain, PanoramaGolden.LAT, PanoramaGolden.LON, ranges, 0.5, 200.0)
        val kept = LayeredSkyline.sweep(terrain, PanoramaGolden.LAT, PanoramaGolden.LON, ranges, 0.5, 200.0, record = true)
        assertEquals(PanoramaWater.skylineHash(listOf(plain)), PanoramaWater.skylineHash(listOf(kept)))
        assertTrue(plain.ground == null && kept.ground != null && kept.profiles.dropLast(1).all { it.ground == null })
        val m = WebMercator.metersPerPixel(PanoramaGolden.LAT, 0, 1)
        val x0 = WebMercator.lonToX(PanoramaGolden.LON, 0)
        val y0 = WebMercator.latToY(PanoramaGolden.LAT, 0)
        val lake = SkyGround.Classes { x, y, _ ->
            val e = (x - x0) * m
            val n = -(y - y0) * m
            if (kotlin.math.hypot(e - 1500, n - 3000) <= 400) GroundClass.LAKE else null
        }
        val spans = SkyGround.spans(kept.ground!!, lake)
        assertTrue(spans.spans.isNotEmpty() && spans.spans.all { it.cls == GroundClass.LAKE })
        assertTrue(spans.spans.all { it.bin * 0.5 in 18.0..36.0 }, "the lake's bearings: ${spans.spans.map { it.bin * 0.5 }.distinct()}")
        val ranked = io.github.jasondorjeshort.dystopo.horizon.SkyNames.rank(PeakRim.labels(PanoramaRender.peakViews(terrain, kept, PanoramaGolden.peaks)))
        val aim = PanoramaAim(0.0, 4.0, 60.0)
        val with = PanoramaRender.draw(aim, 540.0, 540.0, 1.5, kept, ranked, ground = spans)
        val without = PanoramaRender.draw(aim, 540.0, 540.0, 1.5, kept, ranked)
        val quads = with.scene.ground!!
        assertTrue(quads.count > 0)
        // Each after the fill of the nearest range at or past its first distance (the lake's near shore is about 2.95 km out).
        assertTrue((0 until quads.count).all { q -> quads.layer[q] == ranges.indexOfFirst { spans.spans[quads.span[q]].distanceM <= it } })
        assertEquals(setOf(0, 1), (0 until quads.count).map { quads.layer[it] }.toSet())
        fun bluish(img: BufferedImage): Int {
            var n = 0
            for (y in 0 until img.height) for (x in 0 until img.width) {
                val c = img.getRGB(x, y)
                if ((c and 0xff) - ((c shr 16) and 0xff) > 25 && ((c shr 8) and 0xff) > 0x70) n++
            }
            return n
        }
        assertTrue(bluish(with.image) > bluish(without.image), "water drawn: ${bluish(with.image)} against ${bluish(without.image)}")
        assertEquals(null, without.scene.ground)
    }

    /** T604: an observer standing in a lake 400 m round: the water runs to the picture's bottom edge, at the level and tilted down. */
    @Test
    fun t604WaterUnderTheViewerIsDrawnToTheBottomEdge() {
        val terrain = PanoramaGolden.terrain()
        val kept = LayeredSkyline.sweep(terrain, PanoramaGolden.LAT, PanoramaGolden.LON, LayeredSkyline.ranges(PanoramaGolden.RANGE_M), 0.5, 1.7, record = true)
        val m = WebMercator.metersPerPixel(PanoramaGolden.LAT, 0, 1)
        val x0 = WebMercator.lonToX(PanoramaGolden.LON, 0)
        val y0 = WebMercator.latToY(PanoramaGolden.LAT, 0)
        val spans = SkyGround.spans(kept.ground!!, { x, y, _ -> if (kotlin.math.hypot((x - x0) * m, (y - y0) * m) <= 400) GroundClass.LAKE else null })
        assertEquals(720, spans.spans.count { it.lowDeg == -90.0 })
        for (aim in listOf(PanoramaAim(0.0, 0.0, 60.0), PanoramaAim(0.0, -40.0, 60.0), PanoramaAim.follow(0.0, -20.0, 30.0, 60.0))) {
            val img = PanoramaRender.draw(aim, 540.0, 540.0, 1.5, kept, emptyList(), ground = spans).image
            for (x in listOf(5, 135, 270, 400)) {
                val c = img.getRGB(x, 538)
                assertTrue((c and 0xff) - ((c shr 16) and 0xff) > 25, "tilt ${aim.tiltDeg} roll ${aim.rollDeg}: blue at $x, got ${Integer.toHexString(c)}")
            }
        }
    }

    private val strict = Tolerance(maxMeanAbs = 0.25, pixelThreshold = 12, maxDifferingFraction = 0.002)
    private val labels = Tolerance(maxMeanAbs = 12.0, pixelThreshold = 12, maxDifferingFraction = 0.30)

    @Test
    fun theSyntheticPanoramaMatchesItsGolden() {
        val d = PanoramaGolden.render()
        val actual = d.image
        val expected = javaClass.getResourceAsStream("/goldens/${PanoramaGolden.FILE}")?.use { ImageIO.read(it) }
            ?: fail("no golden goldens/${PanoramaGolden.FILE}; actual at ${write(actual, "actual")}. Run ./gradlew updateGoldens and view it.")
        if (expected.width != actual.width || expected.height != actual.height) fail("size ${actual.width}x${actual.height}, golden ${expected.width}x${expected.height}")
        val diff = ImageDiff(expected, actual, PanoramaGolden.mask(d), 12)
        if (!diff.outside.within(strict) || !diff.inside.within(labels)) {
            write(actual, "actual")
            fail(
                "panorama differs from goldens/${PanoramaGolden.FILE}:\n  outside text: ${diff.outside.describe(strict)}\n  text: ${diff.inside.describe(labels)}\n" +
                    "  ${write(diff.diffImage(), "diff")}\nIf the change is intended, run ./gradlew updateGoldens, view the new image, and commit it.",
            )
        }
    }

    @Test
    fun theNamesStandOnTheViewAndANarrowerViewSpreadsThem() {
        val wide = PanoramaGolden.render(60.0)
        val names = wide.placed.map { it.label.name }
        assertTrue("Far Summit" in names && "Near Knoll" in names, "named: $names")
        // T514: a name's mark stands on the view (its text may run off an edge, clipped).
        for (p in wide.placed) assertTrue(p.mark.left < 540 && p.mark.right > 0 && p.mark.top < 540 && p.mark.bottom > 0, "${p.label.name} on the view")
        // The same names at 45 degrees stand farther apart on the screen, and none is lost zooming in (T514).
        val narrow = PanoramaGolden.render(45.0)
        val a = wide.placed.associateBy { it.label.name }
        val b = narrow.placed.associateBy { it.label.name }
        val both = a.keys.intersect(b.keys).toList()
        assertTrue(both.size >= 2, "named at both: $both")
        fun spread(m: Map<String, HorizonLabels.Placed>) = both.maxOf { m[it]!!.x } - both.minOf { m[it]!!.x }
        assertTrue(spread(b) > spread(a))
        assertTrue(both.size == a.size, "zooming in keeps every name: ${a.keys} to ${b.keys}")
        assertEquals(LayeredSkyline.ranges(40_000.0), listOf(3_000.0, 10_000.0, 30_000.0, 40_000.0))
    }

    @Test
    fun aTargetBehindGetsItsEdgeArrowAndLineAndTheSceneIsCheap() {
        val terrain = PanoramaGolden.terrain()
        val skyline = LayeredSkyline.sweep(terrain, 45.0, 0.5, LayeredSkyline.ranges(40_000.0), 0.5, 1.7)
        val d = PanoramaRender.draw(PanoramaAim(0.0, 4.0, 60.0), 540.0, 405.0, 1.5, skyline, emptyList(), Triple("Sun", 10.0, 200.0))
        val a = d.arrow ?: fail("no arrow for a target behind")
        assertEquals("Sun, 160° left", a.text)
        assertTrue(a.x < 540.0 / 2)
        assertEquals(null, PanoramaRender.draw(PanoramaAim(0.0, 4.0, 60.0), 540.0, 405.0, 1.5, skyline, emptyList(), Triple("Ahead", 2.0, 5.0)).arrow)
        val cost = PanoramaRender.sceneCost(d, builds = 5)
        assertTrue(cost.frameMs < 200, "scene ${cost.frameMs} ms")
    }

    @Test
    fun theRolledPanoramaMatchesItsGolden() {
        val d = PanoramaGolden.render(rollDeg = PanoramaGolden.ROLLED_DEG)
        val file = PanoramaGolden.ROLLED_FILE
        val actual = d.image
        val expected = javaClass.getResourceAsStream("/goldens/$file")?.use { ImageIO.read(it) }
            ?: fail("no golden goldens/$file; actual at ${write(actual, "actual", file)}. Run ./gradlew updateGoldens and view it.")
        if (expected.width != actual.width || expected.height != actual.height) fail("size ${actual.width}x${actual.height}, golden ${expected.width}x${expected.height}")
        val diff = ImageDiff(expected, actual, PanoramaGolden.mask(d), 12)
        if (!diff.outside.within(strict) || !diff.inside.within(labels)) {
            write(actual, "actual", file)
            fail(
                "rolled panorama differs from goldens/$file:\n  outside text: ${diff.outside.describe(strict)}\n  text: ${diff.inside.describe(labels)}\n" +
                    "  ${write(diff.diffImage(), "diff", file)}\nIf the change is intended, run ./gradlew updateGoldens, view the new image, and commit it.",
            )
        }
        // The level line is rolled: it rises to the right by tan 20.
        val l = d.scene.level ?: fail("no level line")
        val slope = (l[3] - l[1]) / (l[2] - l[0])
        assertTrue(kotlin.math.abs(slope + kotlin.math.tan(PanoramaGolden.ROLLED_DEG * kotlin.math.PI / 180)) < 1e-6, "slope $slope")
        assertTrue(d.placed.isNotEmpty(), "names placed on the rolled lens")
    }

    @Test
    fun anAttitudeOnItsSideGivesTheUprightAim() {
        // A phone on its side (turned anticlockwise) with the display turned 90: the aim is level, roll 0.
        val q = PhoneAttitude.quatOf(0.0, 4.0, 0.0, 90)
        val aim = PanoramaAim.follow(PhoneAttitude.axes(q, 90), 60.0)
        assertTrue(kotlin.math.abs(aim.rollDeg) < 1e-9 && kotlin.math.abs(aim.tiltDeg - 4.0) < 1e-9 && kotlin.math.abs(PanoramaAim.signedDeg(aim.bearingDeg)) < 1e-9, "$aim")
    }

    private fun write(image: BufferedImage, kind: String, file: String = PanoramaGolden.FILE): String {
        val f = File(Goldens.diffDir.absoluteFile, file.replace('/', '-').removeSuffix(".png") + "-$kind.png")
        f.parentFile.mkdirs()
        ImageIO.write(image, "png", f)
        return f.path
    }
}
