package io.github.jasondorjeshort.dystopo.horizon

import io.github.jasondorjeshort.dystopo.dem.Horizon
import io.github.jasondorjeshort.dystopo.dem.Peak
import io.github.jasondorjeshort.dystopo.dem.TerrainFixture
import io.github.jasondorjeshort.dystopo.dem.Viewshed
import io.github.jasondorjeshort.dystopo.geo.WebMercator
import io.github.jasondorjeshort.dystopo.model.Activity
import kotlin.math.hypot
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * T408: the Horizon view looking down from the air: the flip, the plot turned over, the windows of a sweep aloft, the cache's
 * rules, and a peak below the level placed at its computed depression angle.
 */
class LookDownTest {
    // Mount Rainier's latitude (a public place in areas.json); the terrain is synthetic.
    private val lat = 46.853
    private val lon = -121.76

    @Test
    fun theViewLooksDownWhileFlyingUnlessTheToggleSaysOtherwise() {
        assertTrue(LookDown.down(Activity.AIR, null))
        assertFalse(LookDown.down(Activity.FOOT, null))
        assertFalse(LookDown.down(Activity.AIR, false), "the session's toggle wins")
        assertTrue(LookDown.down(Activity.FOOT, true), "a hiker on a summit looks down too")
    }

    @Test
    fun thePlotTurnsOverTheCentreTheNadir() {
        assertEquals(1.0, LookDown.plotFraction(0.0, true))
        assertEquals(0.0, LookDown.plotFraction(-90.0, true))
        assertEquals(1.0, LookDown.plotFraction(12.0, true), "above the level sits on the rim")
        assertEquals((90 - 8.1) / 90, LookDown.plotFraction(-8.1, true), 1e-12)
        assertEquals((90 - 8.1) / 90, LookDown.plotFraction(8.1, false), 1e-12, "up, as before")
        assertEquals(1.0, LookDown.plotFraction(-8.1, false))
        // The label geometry flips with it: north at the top, the mark toward the centre by its depression.
        val rim = RimGeometry(100.0, 100.0, 90.0, 0.0, 1.0, down = true)
        val p = rim.at(-30.0, 0.0)
        assertEquals(100.0, p.x, 1e-9)
        assertEquals(100.0 - 60.0, p.y, 1e-9)
        assertEquals(100.0 + 60.0, rim.at(-30.0, 90.0).x, 1e-9, "east to the right, as on the map below")
        assertEquals("−30°", LookDown.ringLabel(30.0, true))
        assertEquals("30°", LookDown.ringLabel(30.0, false))
    }

    @Test
    fun lookingDownShowsThePeaksAlone() {
        val all = HorizonLayers.DEFAULT
        assertEquals(HorizonLayers(satellites = false, peaks = true, sun = false, flights = false), HorizonPlace.layers(all, moved = false, down = true))
        assertEquals(setOf(HorizonLayer.SATELLITES, HorizonLayer.SUN, HorizonLayer.FLIGHTS), HorizonPlace.disabled(false, down = true))
        assertEquals(all, HorizonPlace.layers(all, moved = false), "up and at the fix, as before")
    }

    @Test
    fun theCacheIsKeyedByHeightWithAMoveThresholdThatGrows() {
        assertEquals(100.0, LookDown.moveThresholdM(null))
        assertEquals(100.0, LookDown.moveThresholdM(50.0), "on foot")
        assertEquals(3000.0, LookDown.moveThresholdM(10_000.0), 1e-9, "aloft: 12 s at 250 m/s, not 0.4 s")
        assertTrue(LookDown.sameHeight(null, null))
        assertFalse(LookDown.sameHeight(null, 10_000.0))
        assertTrue(LookDown.sameHeight(10_000.0, 10_400.0, 9_000.0))
        assertFalse(LookDown.sameHeight(10_000.0, 11_000.0, 9_000.0))
        assertTrue(LookDown.sameHeight(1500.0, 1520.0, 2.0), "GPS jitter on foot")
        assertFalse(LookDown.aloft(120.0))
        assertTrue(LookDown.aloft(5_000.0))
        assertEquals(Horizon.EYE_HEIGHT_M, LookDown.heightAboveGround(1000.0, 1200.0), "never under the ground")
    }

    @Test
    fun aSweepAloftReadsThreeWindowsOfBoundedSize() {
        val ws = Horizon.windowsAloft(lat, lon, 12, LookDown.RANGE_M)
        assertEquals(3, ws.size)
        val (fine, mid, far) = ws
        assertEquals(12, fine.first.zoom)
        assertEquals(Horizon.NEAR_CELLS.toDouble(), fine.second)
        assertTrue(mid.first.zoom <= 9 && far.first.zoom < mid.first.zoom, "zooms ${ws.map { it.first.zoom }}")
        assertEquals(Double.POSITIVE_INFINITY, far.second)
        for ((w, _) in ws.drop(1)) assertTrue(w.width <= 2 * (Horizon.ALOFT_HALF_CELLS + 2) + 1, "window ${w.zoom}: ${w.width}")
        // The far window reaches the range: its half side in metres at least 200 km.
        assertTrue((far.first.width / 2) * WebMercator.metersPerPixel(lat, far.first.zoom) >= LookDown.RANGE_M)
        // The middle band ends at 60 km, in the fine zoom's pixels.
        assertEquals(Horizon.ALOFT_MID_M / WebMercator.metersPerPixel(lat, 12), mid.second, 1e-6)
    }

    @Test
    fun aPeakBelowIsPlacedAtItsComputedDepressionAngle() {
        // A cone 4,392 m high 40 km north of the point over flat ground at sea level; the eye at 10,000 m.
        val f = TerrainFixture(lat, lon) { e, n -> (4392.0 * (1 - hypot(e, n - 40_000.0) / 8000.0)).coerceAtLeast(0.0) }
        val zoom = 12
        val terrain = f.terrain(Horizon.windowsAloft(lat, lon, zoom, LookDown.RANGE_M))
        val altM = 10_000.0
        val ground = terrain.elevationAt(lat, lon)
        assertEquals(0.0, ground, 1e-6)
        val profile = Horizon.sweep(terrain, lat, lon, rangeM = LookDown.RANGE_M, observerHeightM = LookDown.heightAboveGround(altM, ground))
        // The skyline toward the east is the flat ground at the range's end: below the level by the eye's height and the drop.
        val flatEdge = LookDown.angleDeg(altM, 0.0, profile.distanceAt(90.0))
        assertTrue(profile.angleAt(90.0) < 0, "the skyline from 10 km up lies below the level")
        assertEquals(flatEdge, profile.angleAt(90.0), 0.05)
        val z = 20
        val (x, y) = f.at(z, 0.0, 40_000.0)
        val peak = Peak("Test Summit", "volcano", WebMercator.yToLat(y / 256, z), WebMercator.xToLon(x / 256, z), 4392.0)
        val v = Viewshed.peaks(terrain, profile, listOf(peak)).single()
        val expected = LookDown.angleDeg(altM, 4392.0, v.distanceM)
        assertEquals(expected, v.angleDeg, 1e-6, "the angle is the tag's over the curvature less refraction")
        assertEquals(-8.14, v.angleDeg, 0.1, "5,608 m below the eye over 40 km, plus curvature less refraction")
        assertTrue(v.visible, "nothing between stands above the line of sight")
        assertTrue(PeakRim.isCandidate(v))
        // From the air nothing stands on the skyline: the highest in sight is the dominant name.
        assertFalse(v.skyline)
        assertTrue(PeakRim.labels(listOf(v), aloft = true).single().dominant)
        assertFalse(PeakRim.labels(listOf(v)).single().dominant, "on foot, as before")
        // Placed on the flipped plot at its depression, toward north.
        val rim = RimGeometry(0.0, 0.0, 100.0, 0.0, 1.0, down = true)
        val p = rim.mark(v.angleDeg, v.bearingDeg)
        assertEquals(100.0 * (90 + v.angleDeg) / 90, sqrt(p.x * p.x + p.y * p.y), 1e-6)
        assertTrue(p.y < 0 && kotlin.math.abs(p.x) < 1.0, "north, up the plot")
    }

    @Test
    fun theRimStandsPastTheLevelAtTheLowestSkylinePlusTheMargin() {
        // T424: from a summit the skyline lies below the level all round: the rim at its lowest less the margin, rounded up.
        val summit = doubleArrayOf(-1.2, -3.6, -2.0, -0.5)
        assertEquals(7.0, LookDown.beyondDeg(summit, down = false), "3.6 + 3, rounded up")
        assertEquals(LookDown.BEYOND_MARGIN_DEG, LookDown.beyondDeg(summit, down = true), "looking down nothing stands above the level")
        // On a valley floor the skyline stands above the level: up the margin alone; looking down it reaches the highest.
        val valley = doubleArrayOf(4.0, 12.5, 2.0)
        assertEquals(LookDown.BEYOND_MARGIN_DEG, LookDown.beyondDeg(valley, down = false))
        assertEquals(16.0, LookDown.beyondDeg(valley, down = true))
        assertEquals(LookDown.BEYOND_MARGIN_DEG, LookDown.beyondDeg(null, down = false), "no skyline yet: the margin")
        assertEquals(LookDown.BEYOND_MAX_DEG, LookDown.beyondDeg(doubleArrayOf(-60.0), down = false), "capped")
        // The plot: the rim at -beyond, the level a ring inside it, the zenith still the centre.
        assertEquals(1.0, LookDown.plotFraction(-7.0, false, 7.0))
        assertEquals(90.0 / 97.0, LookDown.plotFraction(0.0, false, 7.0), 1e-12)
        assertEquals(0.0, LookDown.plotFraction(90.0, false, 7.0))
        assertTrue(LookDown.plotFraction(-3.6, false, 7.0) < 1.0, "the lowest skyline inside the rim, not on it")
        assertEquals(1.0, LookDown.plotFraction(-20.0, false, 7.0), "past the rim sits on it")
        // Looking down the rim stands above the level.
        assertEquals(1.0, LookDown.plotFraction(16.0, true, 16.0))
        assertEquals(90.0 / 106.0, LookDown.plotFraction(0.0, true, 16.0), 1e-12)
        assertEquals(0.0, LookDown.plotFraction(-90.0, true, 16.0))
        assertEquals("−7°", LookDown.rimLabel(7.0, false))
        assertEquals("+16°", LookDown.rimLabel(16.0, true))
        // A peak below the level is placed inside the rim, below the level ring.
        val rim = RimGeometry(0.0, 0.0, 100.0, 0.0, 1.0, beyondDeg = 7.0)
        val p = rim.mark(-2.0, 0.0)
        assertEquals(100.0 * 92.0 / 97.0, -p.y, 1e-9)
    }
}
