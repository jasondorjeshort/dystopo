package io.github.jasondorjeshort.dystopo.dem

import io.github.jasondorjeshort.dystopo.geo.WebMercator
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * T437 (finding 2026-12-02-peak-marks-float-above-the-drawn-skyline): a synthetic cone (slope 0.6) due north at 40 and
 * 80 km, read through the Horizon view's layers at 100 km (z14 near, z10 to 60 km, z9 beyond: the coarse far layer).
 * The swept skyline stays within 0.02 degrees of a reference march of 0.1 percent steps (without the refinement), and a
 * peak listed 100 m above the cone's top with its node 150 m off is drawn at the swept skyline's maximum.
 */
class SkylineMarkTest {
    private val deg = PI / 180
    private val lat0 = 46.0
    private val lon0 = -121.0
    private val rangeM = 100_000.0
    private val top = 3000.0
    private val slope = 0.6
    private val step = 0.05

    private fun cone(northM: Double, eastM: Double = 0.0) = TerrainFixture(lat0, lon0) { e, n ->
        max(0.0, top - slope * hypot(e - eastM, n - northM))
    }

    private fun terrain(f: TerrainFixture): Terrain = f.terrain(Horizon.windowsTo(lat0, lon0, 14, rangeM))

    /** The point [east], [north] metres from the observer as the fixture places it (its grid's scale), lat to lon. */
    private fun latLon(f: TerrainFixture, east: Double, north: Double): Pair<Double, Double> {
        val (gx, gy) = f.at(14, east, north)
        return WebMercator.yToLat(gy / 256, 14) to WebMercator.xToLon(gx / 256, 14)
    }

    /** The reference: a march of 0.1 percent steps with no refinement toward [bearingDeg], degrees. */
    private fun reference(t: Terrain, bearingDeg: Double): Double {
        val mpp = WebMercator.metersPerPixel(lat0, t.zoom, t.tileSize)
        val m = RayMarch(t, rangeM, 0.001, refine = false)
        val ground = t.elevationAt(lat0, lon0)
        val b = bearingDeg * deg
        return atan(m.maxTangent(t.gx(lon0), t.gy(lat0), ground, sin(b), cos(b), 1 / mpp, mpp)) / deg
    }

    private fun check(distanceM: Double) {
        val f = cone(distanceM)
        val t = terrain(f)
        val p = Horizon.sweep(t, lat0, lon0, stepDeg = step, rangeM = rangeM)
        val old = Horizon.sweep(t, lat0, lon0, stepDeg = step, rangeM = rangeM, refine = false)
        val window = max(Viewshed.SNAP_MIN_DEG, atan(Viewshed.SNAP_LATERAL_M / distanceM) / deg)
        val bins = (-(window / step).toInt()..(window / step).toInt()).map { ((it + p.size) % p.size) }
        var worst = 0.0
        var worstOld = 0.0
        for (i in bins) {
            val ref = reference(t, p.bearingDeg(i))
            worst = max(worst, abs(ref - p.angleDeg[i]))
            worstOld = max(worstOld, ref - old.angleDeg[i])
        }
        assertTrue(worst <= 0.02, "at ${distanceM / 1000} km the skyline is $worst degrees off the reference (unrefined: $worstOld)")
        // The cone's top is not stepped over: the bin through it within 0.02 degrees of the reference.
        val refTop = reference(t, 0.0)
        assertEquals(refTop, p.angleDeg[0], 0.02, "top at ${distanceM / 1000} km (unrefined ${old.angleDeg[0]})")

        // A tag 100 m high and a node 150 m east of the top: the mark at the skyline's maximum.
        val (lat, lon) = latLon(f, 150.0, distanceM)
        val v = Viewshed.peaks(t, p, listOf(Peak("Cone", "volcano", lat, lon, top + 100.0))).single()
        val drawnMax = bins.maxOf { p.angleDeg[it] }
        val maxBin = bins.maxBy { p.angleDeg[it] }
        assertTrue(v.snapped, "the mark snaps to the skyline")
        assertTrue(v.skyline)
        assertEquals(drawnMax, v.markAngleDeg, 0.01, "the mark at the drawn skyline's maximum")
        assertEquals(p.bearingDeg(maxBin).let { if (it > 180) it - 360 else it }, v.markBearingDeg.let { if (it > 180) it - 360 else it }, 1e-9)
        assertEquals(refTop, v.markAngleDeg, 0.02, "the mark at the reference's top")
        // The node's height and bearing stay the text's (the tag, or the DEM at the node where the tag is 150 m off it,
        // Viewshed.peaks' rule); the mark moved off them onto the top.
        assertEquals(top + 100.0, v.peak.eleM)
        println("T437 cone at ${distanceM / 1000} km: skyline off the reference by at most $worst (unrefined $worstOld); top ${p.angleDeg[0]} against ${refTop} (unrefined ${old.angleDeg[0]}); mark ${v.markAngleDeg} at ${v.markBearingDeg}, the node's ${v.angleDeg} at ${v.bearingDeg}")
        assertTrue(abs(v.bearingDeg - 0.0) > 0.05 && abs(v.markBearingDeg) < step + 1e-9, "bearing ${v.bearingDeg} moved to ${v.markBearingDeg}")
    }

    @Test
    fun aConeAt40KmIsDrawnOnItsTopAndItsMarkStandsThere() = check(40_000.0)

    @Test
    fun aConeAt80KmUnderTheCoarseFarLayer() = check(80_000.0)

    /**
     * Two peaks snapping to one maximum (the Grandes Jorasses' points within 300 m): the higher listed one, standing on
     * the top, keeps it (T468: the one whose distance matches the top's ground); the other, which peeks over beside it,
     * is drawn on the line at its own bearing, never above it (before T468 it kept its own angle, above the line).
     */
    @Test
    fun twoPeaksOnOneTopTheHigherListedKeepsIt() {
        val d = 40_000.0
        val f = cone(d)
        val t = terrain(f)
        val p = Horizon.sweep(t, lat0, lon0, stepDeg = step, rangeM = rangeM)
        val (aLat, aLon) = latLon(f, 100.0, d)
        val (bLat, bLon) = latLon(f, -150.0, d + 100)
        val views = Viewshed.peaks(t, p, listOf(Peak("Lower Point", "peak", bLat, bLon, top - 20.0), Peak("Main Point", "peak", aLat, aLon, top + 40.0)))
        val main = views.single { it.peak.name == "Main Point" }
        val lower = views.single { it.peak.name == "Lower Point" }
        assertTrue(main.snapped)
        val window = (-(1.0 / step).toInt()..(1.0 / step).toInt()).map { (it + p.size) % p.size }
        assertEquals(window.maxOf { p.angleDeg[it] }, main.markAngleDeg, 1e-9, "on the top")
        assertTrue(lower.visible, "the lower point peeks over beside the top")
        assertEquals(lower.bearingDeg, lower.markBearingDeg, 1e-12, "the lower listed point at its own bearing")
        assertEquals(p.angleAt(lower.bearingDeg), lower.markAngleDeg, 1e-9, "on the line there")
        assertTrue(lower.angleDeg > lower.markAngleDeg, "below its own (listed) angle, which stands above the line")
    }

    /** A peak in front of a higher far ridge (the skyline's highest ground far behind it) keeps its own angle. */
    @Test
    fun aPeakBelowAFarSkylineIsNotMoved() {
        val f = TerrainFixture(lat0, lon0) { e, n -> max(0.0, 150.0 - slope * hypot(e, n - 5000.0)) + max(0.0, 3000.0 - slope * hypot(e, n - 60_000.0)) }
        val t = terrain(f)
        val p = Horizon.sweep(t, lat0, lon0, stepDeg = step, rangeM = rangeM)
        val (lat, lon) = latLon(f, 0.0, 5000.0)
        val v = Viewshed.peaks(t, p, listOf(Peak("Knob", "peak", lat, lon, 150.0))).single()
        assertTrue(p.angleAt(0.0) > v.angleDeg + 0.5, "the far cone stands above the knob")
        assertFalse(v.snapped)
        assertEquals(v.angleDeg, v.markAngleDeg, 1e-12)
    }
}
