package io.github.jasondorjeshort.dystopo.dem

import io.github.jasondorjeshort.dystopo.geo.WebMercator
import kotlin.math.hypot
import kotlin.math.max
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * T468 (finding 2026-12-02-peak-marks-float-above-the-drawn-skyline, Addendum; the owner's report of 2026-12-05 from a
 * private place, here a synthetic ridge): a nearer, slightly lower summit 5 km away is the skyline and a higher one 400 m
 * behind it is just out of sight. Before T468 both snapped to the near top, the higher listed took it and the near
 * summit's mark floated above the ridge; now the near summit keeps the mark, the far one is hidden, and no mark stands
 * above the drawn line.
 */
class SkylineTieTest {
    private val lat0 = 46.0
    private val lon0 = -121.0
    private val rangeM = 30_000.0
    private val slope = 0.6

    /** Flat ground at 1000 m, a near summit (2000 m) 5 km north and a far one (2030 m) 400 m behind it. */
    private val ridge = TerrainFixture(lat0, lon0) { e, n ->
        maxOf(1000.0, 2000.0 - slope * hypot(e, n - 5000.0), 2030.0 - slope * hypot(e, n - 5400.0))
    }

    private fun latLon(f: TerrainFixture, east: Double, north: Double): Pair<Double, Double> {
        val (gx, gy) = f.at(14, east, north)
        return WebMercator.yToLat(gy / 256, 14) to WebMercator.xToLon(gx / 256, 14)
    }

    private fun terrain(f: TerrainFixture): Terrain = f.terrain(Horizon.windowsTo(lat0, lon0, 14, rangeM))

    /** No mark of [views] stands above [p]'s line as drawn at the mark's bearing. */
    private fun assertNoneAbove(p: HorizonProfile, views: List<PeakView>, case: String) {
        for (v in views) {
            val line = p.angleAt(v.markBearingDeg)
            assertTrue(v.markAngleDeg <= line + 1e-9, "$case: ${v.peak.name}'s mark ${v.markAngleDeg} at ${v.markBearingDeg} stands above the line's $line")
        }
    }

    /** The drawn line's highest bin within [w] degrees of [bearing]. */
    private fun topWithin(p: HorizonProfile, bearing: Double, w: Double): Double =
        (kotlin.math.ceil((bearing - w) / p.stepDeg).toInt()..kotlin.math.floor((bearing + w) / p.stepDeg).toInt()).maxOf { p.angleDeg[it.mod(p.size)] }

    private fun twoSummits(step: Double): Triple<HorizonProfile, PeakView, PeakView> {
        val t = terrain(ridge)
        val p = Horizon.sweep(t, lat0, lon0, stepDeg = step, rangeM = rangeM)
        val (nLat, nLon) = latLon(ridge, 0.0, 5000.0)
        val (fLat, fLon) = latLon(ridge, 0.0, 5400.0)
        // The tags: the near summit's 15 m above its DEM top (so its own angle stands above the drawn ridge), the far
        // one's 45 m above its own, so the tag alone clears the near summit.
        val views = Viewshed.peaks(t, p, listOf(Peak("Near Summit", "peak", nLat, nLon, 2015.0), Peak("Far Summit", "peak", fLat, fLon, 2075.0)))
        return Triple(p, views.single { it.peak.name == "Near Summit" }, views.single { it.peak.name == "Far Summit" })
    }

    private fun checkTwoSummits(step: Double) {
        val (p, near, far) = twoSummits(step)
        assertTrue(far.angleDeg > topWithin(p, 0.0, 1.0) - 0.05, "the far summit's tag puts it about level with the ridge (${far.angleDeg})")
        assertTrue(near.snapped && near.visible && near.skyline, "the near summit keeps the ridge's mark at $step degree bins")
        assertEquals(topWithin(p, 0.0, 1.0), near.markAngleDeg, 1e-9, "on the drawn ridge's top")
        assertTrue(near.angleDeg > near.markAngleDeg, "its own angle (the tag) stands above the ridge: the mark does not")
        assertFalse(far.visible, "the far summit, behind the ridge by its DEM, is hidden")
        assertFalse(far.snapped)
        assertFalse(far.skyline)
        assertTrue(far.clearanceDeg < 0 && far.clearanceDeg >= io.github.jasondorjeshort.dystopo.horizon.PeakRim.hiddenLimitDeg(far.distanceM),
            "just out of sight (${far.clearanceDeg})")
        assertNoneAbove(p, listOf(near, far), "two summits at $step")
        // The text keeps the listed heights.
        assertEquals(2015.0, near.eleM)
        assertEquals(2075.0, far.eleM)
    }

    @Test
    fun theNearSummitKeepsTheMarkAndTheFarOneIsHiddenAtTheHorizonViewsBins() = checkTwoSummits(Horizon.DEFAULT_STEP_DEG)

    @Test
    fun theNearSummitKeepsTheMarkAndTheFarOneIsHiddenAtThePanoramasBins() = checkTwoSummits(0.1)

    // The rule itself, on a drawn line made by hand (0.5 degree bins): the near top at bearing 0, 5 km out.
    private fun line(): HorizonProfile {
        val n = 720
        val angle = DoubleArray(n) { 2.0 }
        val dist = DoubleArray(n) { 20_000.0 }
        angle[0] = 11.27; dist[0] = 5000.0
        angle[1] = 11.0; dist[1] = 5000.0
        angle[n - 1] = 11.0; dist[n - 1] = 5000.0
        return HorizonProfile(lat0, lon0, 1000.0, 1.7, 0.5, rangeM, angle, dist, DoubleArray(n) { rangeM }, 0, 0)
    }

    private fun view(name: String, d: Double, bearing: Double, angle: Double, ele: Double, demClearance: Double) = PeakView(
        Peak(name, "peak", 0.0, 0.0, ele), d, bearing, "N", ele, false, angle, visible = true, clearanceDeg = 0.02, skyline = true,
        demClearanceDeg = demClearance,
    )

    @Test
    fun theTieGoesToThePeakStandingWhereTheGroundIs() {
        val p = line()
        val near = view("Near Summit", 5000.0, 0.1, 11.46, 2015.0, 0.0)
        val far = view("Far Summit", 5400.0, 0.15, 11.40, 2075.0, -0.3)
        val out = Viewshed.snapMarks(listOf(far, near), p)
        val n = out.single { it.peak.name == "Near Summit" }
        val f = out.single { it.peak.name == "Far Summit" }
        assertTrue(n.snapped)
        assertEquals(0.0, n.markBearingDeg, 1e-9)
        assertEquals(11.27, n.markAngleDeg, 1e-9)
        assertFalse(f.visible, "the loser stands behind the ridge: hidden")
        assertEquals(-0.3, f.clearanceDeg, 1e-9)
        assertTrue(f.markAngleDeg <= p.angleAt(f.markBearingDeg) + 1e-9)
    }

    @Test
    fun aLoserThatPeeksOverIsDrawnOnTheLineAtItsOwnBearing() {
        val p = line()
        val near = view("Near Summit", 5000.0, 0.1, 11.46, 2015.0, 0.0)
        val far = view("Far Summit", 5400.0, 0.15, 11.40, 2075.0, 0.01)
        val f = Viewshed.snapMarks(listOf(far, near), p).single { it.peak.name == "Far Summit" }
        assertTrue(f.visible)
        assertEquals(0.15, f.markBearingDeg, 1e-9, "its own bearing")
        assertEquals(p.angleAt(0.15), f.markAngleDeg, 1e-9, "on the line there, not at its own 11.40")
    }

    @Test
    fun aPeakThatSnapsNowhereNeverStandsAboveTheLine() {
        // Its ground is not the line's (a far ridge drawn 20 km out at 2 degrees): its own bearing, capped at the line.
        val p = line()
        val v = view("Lone Point", 9000.0, 90.0, 2.4, 1500.0, 0.05)
        val out = Viewshed.snapMarks(listOf(v), p).single()
        assertFalse(out.snapped)
        assertEquals(2.0, out.markAngleDeg, 1e-9)
        // And a hidden peak keeps its own angle where that is below the line.
        val hidden = v.copy(visible = false, clearanceDeg = -0.2, angleDeg = 1.5, markAngleDeg = 1.5)
        assertEquals(1.5, Viewshed.snapMarks(listOf(hidden), p).single().markAngleDeg, 1e-9)
    }

    @Test
    fun noMarkAboveTheDrawnLineOverTheSyntheticCases() {
        // The two summits, a cone with a tag 100 m high and its node 150 m off, the far-ridge knob, and two points on
        // one top (SkylineMarkTest's cases), each at the Horizon view's bins and the Panorama's.
        val cone = TerrainFixture(lat0, lon0) { e, n -> max(0.0, 3000.0 - slope * hypot(e, n - 20_000.0)) }
        val knob = TerrainFixture(lat0, lon0) { e, n -> max(0.0, 150.0 - slope * hypot(e, n - 5000.0)) + max(0.0, 3000.0 - slope * hypot(e, n - 25_000.0)) }
        val cases = listOf(
            "ridge" to (ridge to listOf(Triple("Near Summit", 0.0 to 5000.0, 2015.0), Triple("Far Summit", 0.0 to 5400.0, 2075.0), Triple("Shoulder", 300.0 to 5200.0, 1900.0))),
            "cone" to (cone to listOf(Triple("Cone", 150.0 to 20_000.0, 3100.0), Triple("Lower Point", -150.0 to 20_100.0, 2980.0), Triple("Main Point", 100.0 to 20_000.0, 3040.0))),
            "knob" to (knob to listOf(Triple("Knob", 0.0 to 5000.0, 150.0), Triple("Far Cone", 0.0 to 25_000.0, 3000.0))),
        )
        for ((name, c) in cases) {
            val (f, peaks) = c
            val t = terrain(f)
            for (step in listOf(Horizon.DEFAULT_STEP_DEG, 0.5, 0.1)) {
                val p = Horizon.sweep(t, lat0, lon0, stepDeg = step, rangeM = rangeM)
                val views = Viewshed.peaks(t, p, peaks.map { (n, en, ele) -> latLon(f, en.first, en.second).let { (la, lo) -> Peak(n, "peak", la, lo, ele) } })
                assertEquals(peaks.size, views.size)
                assertNoneAbove(p, views, "$name at $step")
            }
        }
    }
}
