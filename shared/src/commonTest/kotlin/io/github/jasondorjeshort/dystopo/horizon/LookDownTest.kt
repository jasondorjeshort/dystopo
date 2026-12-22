package io.github.jasondorjeshort.dystopo.horizon

import io.github.jasondorjeshort.dystopo.aircraft.AircraftFetch
import io.github.jasondorjeshort.dystopo.aircraft.AircraftGeo
import io.github.jasondorjeshort.dystopo.aircraft.AircraftNow
import io.github.jasondorjeshort.dystopo.aircraft.AircraftPoll
import io.github.jasondorjeshort.dystopo.aircraft.AircraftReport
import io.github.jasondorjeshort.dystopo.aircraft.AircraftRules
import io.github.jasondorjeshort.dystopo.aircraft.AircraftTracker
import io.github.jasondorjeshort.dystopo.dem.Horizon
import io.github.jasondorjeshort.dystopo.dem.Peak
import io.github.jasondorjeshort.dystopo.dem.TerrainFixture
import io.github.jasondorjeshort.dystopo.dem.Viewshed
import io.github.jasondorjeshort.dystopo.geo.WebMercator
import io.github.jasondorjeshort.dystopo.model.Activity
import io.github.jasondorjeshort.dystopo.nav.Sun
import kotlin.math.hypot
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * T408: the Horizon view looking down from the air: the flip, the plot turned over, the windows of a sweep aloft, the cache's
 * rules, and a peak below the level placed at its computed depression angle. T499: flights and the sun below the level, a
 * muted button's reason, Overhead mirrored.
 */
class LookDownTest {
    private companion object {
        const val T0 = 1_000_000L
    }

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
    fun lookingDownMutesSatellitesAloneAndEachMutedButtonSaysWhy() {
        // T499 (the owner, 2026-12-07): flights below you and the sun below the level are real; satellites are the sky above.
        val all = HorizonLayers.DEFAULT
        assertEquals(HorizonLayers(satellites = false, peaks = true, sun = true, flights = true), HorizonPlace.layers(all, moved = false, down = true))
        assertEquals(setOf(HorizonLayer.SATELLITES), HorizonPlace.disabled(false, down = true))
        assertEquals(all, HorizonPlace.layers(all, moved = false), "up and at the fix, as before")
        // At a chosen point looking down: Satellites muted, the sun and (T531) the flights still drawn.
        assertEquals(HorizonLayers(satellites = false, peaks = true, sun = true, flights = true), HorizonPlace.layers(all, moved = true, down = true))
        assertEquals(setOf(HorizonLayer.SATELLITES), HorizonPlace.disabled(true, down = true))
        // A setting off stays off; muting never turns a layer on.
        assertFalse(HorizonPlace.layers(all.copy(flights = false, sun = false), moved = false, down = true).let { it.flights || it.sun })
        // A reason per case, and none for a button that is not muted.
        assertEquals("Satellites show only when looking up.", HorizonPlace.reason(HorizonLayer.SATELLITES, moved = false, down = true))
        assertEquals("Satellites show only at your location: they are the ones your phone hears.", HorizonPlace.reason(HorizonLayer.SATELLITES, moved = true))
        assertNull(HorizonPlace.reason(HorizonLayer.FLIGHTS, moved = true, down = true), "T531: flights draw at a chosen point")
        assertEquals(
            "Satellites show only when looking up. Satellites show only at your location: they are the ones your phone hears.",
            HorizonPlace.reason(HorizonLayer.SATELLITES, moved = true, down = true), "both cases, both sentences",
        )
        assertNull(HorizonPlace.reason(HorizonLayer.FLIGHTS, moved = false, down = true), "flights are not muted looking down")
        assertNull(HorizonPlace.reason(HorizonLayer.SATELLITES, moved = false, down = false))
        for (l in listOf(HorizonLayer.PEAKS, HorizonLayer.SUN, HorizonLayer.TOWNS)) assertNull(HorizonPlace.reason(l, moved = true, down = true))
        // Every muted button has its reason, and only those: the route's `disabled`.
        for (moved in listOf(false, true)) for (down in listOf(false, true)) {
            assertEquals(HorizonPlace.disabled(moved, down), HorizonPlace.reasons(moved, down).keys, "moved $moved, down $down")
        }
    }

    // --- T499: flights below the level ---

    /** [hex] [distanceM] along the ground toward [bearing] from the point, [altM] above EGM2008 (the undulation 0). */
    private fun report(hex: String, bearing: Double, distanceM: Double, altM: Double): AircraftReport {
        val (la, lo) = AircraftGeo.move(lat, lon, bearing, distanceM)
        return AircraftReport(hex, hex.uppercase(), null, null, null, la, lo, altM / AircraftRules.FEET_TO_M, null, false, 0.0, 0.0, 0.0, 0.0)
    }

    private fun now(reports: List<AircraftReport>): List<AircraftNow> {
        val t = AircraftTracker()
        t.onFetch(AircraftFetch.Ok(AircraftPoll(T0, reports), 100, null), T0, 0.0)
        return t.view(T0, null, null)
    }

    @Test
    fun anAircraftBelowIsShownAndOneBehindARidgeSeenFromAboveIsHidden() {
        // A cone 4,392 m high 20 km north over flat ground at sea level; the eye at 6,000 m. From up here the skyline is the
        // land's far edge (about -2.5° at 200 km), so the profile alone cannot say the cone hides what flies low behind it.
        val f = TerrainFixture(lat, lon) { e, n -> (4392.0 * (1 - hypot(e, n - 20_000.0) / 8000.0)).coerceAtLeast(0.0) }
        val terrain = f.terrain(Horizon.windowsAloft(lat, lon, 12, LookDown.RANGE_M))
        val altM = 6000.0
        val profile = Horizon.sweep(terrain, lat, lon, rangeM = LookDown.RANGE_M, observerHeightM = LookDown.heightAboveGround(altM, 0.0))
        assertTrue(profile.distanceAt(0.0) > 100_000.0, "the skyline to the north is the far edge, not the cone: ${profile.distanceAt(0.0)} m")
        val v = now(
            listOf(
                report("behind", 0.0, 30_000.0, 500.0), // low, 10 km beyond the cone: the cone stands in its line of sight
                report("below", 180.0, 20_000.0, 2000.0), // over the flat ground to the south: in sight
                report("above", 90.0, 30_000.0, 9000.0), // above the level: the looking-up view's
                report("under", 270.0, 3_000.0, 1000.0), // nearly straight down: 59° below
            ),
        )
        val eye = HorizonFlights.Eye.of(profile)
        assertEquals(altM, eye.heightM, 1e-6, "the eye is the altitude: the ground plus the height above it")
        val down = HorizonFlights.of(v, eye, profile, SkyRange.ALL, T0, down = true, terrain = terrain)
        assertEquals(listOf("under", "below", "behind"), down.map { it.hex }, "below the level only, closest first")
        val behind = down.first { it.hex == "behind" }
        val below = down.first { it.hex == "below" }
        assertTrue(behind.elevationDeg < 0 && below.elevationDeg < 0, "both below the level: ${behind.elevationDeg}, ${below.elevationDeg}")
        assertTrue(behind.hidden && behind.hollow, "behind the cone seen from above: hollow")
        assertFalse(below.hidden || below.hollow, "nothing between it and the eye: solid")
        assertFalse(down.first { it.hex == "under" }.hidden)
        // The profile's own test (the looking-up rule) misses the cone: below the skyline but nearer than the far edge.
        assertFalse(HorizonFlights.hiddenByTerrain(profile, behind.bearingDeg, behind.elevationDeg, behind.distanceM))
        assertTrue(HorizonFlights.hiddenOver(terrain, profile, behind.bearingDeg, behind.elevationDeg, behind.distanceM))
        // Looking up the layer keeps every aircraft as before (the one above the level among them).
        assertEquals(setOf("under", "below", "behind", "above"), HorizonFlights.of(v, eye, profile, SkyRange.ALL, T0).map { it.hex }.toSet())
        // Overhead mirrored: 45° and more below the level looking down.
        assertEquals(listOf("under"), HorizonFlights.of(v, eye, profile, SkyRange.OVERHEAD, T0, down = true, terrain = terrain).map { it.hex })
        assertTrue(SkyRange.OVERHEAD.admits(-45.0, 1e6, down = true) && !SkyRange.OVERHEAD.admits(-44.9, 0.0, down = true))
        assertFalse(SkyRange.OVERHEAD.admits(60.0, 0.0, down = true), "above the level is not overhead looking down")
        assertTrue(SkyRange.OVERHEAD.admits(60.0, 0.0), "looking up, as before")
        // Placed on the flipped plot inside the rim, toward its bearing: south down the plot.
        val rim = RimGeometry(0.0, 0.0, 100.0, 0.0, 1.0, down = true, beyondDeg = LookDown.BEYOND_MARGIN_DEG)
        val p = rim.at(below.elevationDeg, below.bearingDeg)
        assertTrue(p.y > 0 && kotlin.math.abs(p.x) < 1.0 && sqrt(p.x * p.x + p.y * p.y) < 100.0, "inside the rim, south: $p")
    }

    // --- T499: the sun below the level ---

    @Test
    fun theSunBelowTheLevelIsDrawnUntilItPassesTheLandsEdge() {
        // From the air the land's edge stands about 3° below the level: the sun just set over a flat horizon is still in view.
        assertEquals(SunBelow.ABOVE, HorizonPlace.sunBelow(12.0, -3.0), "above the level: the looking-up view's (a line says so)")
        assertEquals(SunBelow.ABOVE, HorizonPlace.sunBelow(0.0, -3.0))
        assertEquals(SunBelow.SHOWN, HorizonPlace.sunBelow(-2.0, -3.0))
        assertEquals(SunBelow.SHOWN, HorizonPlace.sunBelow(-3.4, -3.0), "its upper limb still over the edge")
        assertEquals(SunBelow.UNDER, HorizonPlace.sunBelow(-3.6, -3.0), "under the land's edge: night up here too")
        assertEquals(SunBelow.UNDER, HorizonPlace.sunBelow(-1.0, 4.0), "on a valley floor the land stands above the level")
        assertEquals(SunBelow.SHOWN, HorizonPlace.sunBelow(-0.3, null), "no skyline: the level is the edge")
        // The day's path below the level at Mount Rainier's latitude on 2026-12-15: two runs, the sunset's and the sunrise's.
        val day = Sun.day(lat, lon, 2026, 12, 15)
        val path = HorizonPlace.sunPathBelow(lat, lon, day.noonMs, { -3.0 })
        assertTrue(path.size >= 20, "every minute through 5 degrees, twice: ${path.size}")
        assertTrue(path.all { it.altitudeDeg in -4.0..1.0 }, "within a degree of the edge and of the level")
        assertTrue(path.all { it.clear == (it.altitudeDeg >= -3.0) })
        val breaks = path.zipWithNext().count { (a, b) -> b.timeMs - a.timeMs > HorizonPlace.SUN_BELOW_STEP_MS }
        assertEquals(1, breaks, "the morning run, then the evening's")
        val sunset = day.sunsetMs!!
        val evening = path.filter { it.timeMs > day.noonMs }
        assertTrue(evening.first().timeMs < sunset && evening.last().timeMs > sunset, "the evening run spans the flat sunset")
        assertTrue(evening.all { it.azimuthDeg in 200.0..260.0 }, "toward the southwest in December")
        // Ten minutes after the flat sunset the sun stands below the level and in view from the air.
        val after = Sun.position(lat, lon, sunset + 10 * 60_000L)
        assertTrue(after.apparentAltitudeDeg < 0)
        assertEquals(SunBelow.SHOWN, HorizonPlace.sunBelow(after.apparentAltitudeDeg, -3.0), "at ${after.apparentAltitudeDeg}°")
        // On a valley floor (the land 5° up all round) nothing of the sun's path lies below the level and over the edge.
        assertEquals(emptyList(), HorizonPlace.sunPathBelow(lat, lon, day.noonMs, { 5.0 }))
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
