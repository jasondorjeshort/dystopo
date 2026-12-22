package io.github.jasondorjeshort.dystopo.horizon

import io.github.jasondorjeshort.dystopo.dem.Horizon
import io.github.jasondorjeshort.dystopo.dem.TerrainFixture
import io.github.jasondorjeshort.dystopo.render.ContourUnits
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * T532 (ADR 0085 stage 2): the Panorama and the Sky list at the view location's height ([PanoramaReach]): the Horizon
 * view's land and skyline from the air, the near land while the far window is read, how often a cruise sweeps, and which
 * kept place answers. Synthetic ground.
 */
class PanoramaHeightSweepTest {
    private val lat0 = 46.0
    private val lon0 = -121.0
    private val zoom = 14

    /** Flat ground at 500 m, a ring of ridges 2,000 m high 40 km out and one 3,000 m high 150 km out. */
    private val rings = TerrainFixture(lat0, lon0) { e, n ->
        val r = hypot(e, n)
        max(500.0, max(2000.0 - abs(r - 40_000.0) / 4, 3000.0 - abs(r - 150_000.0) / 10))
    }

    @Test
    fun fromTheAirThePanoramaStandsAndReachesAsTheHorizonView() {
        val alt = 10_000.0
        val height = LookDown.heightAboveGround(alt, 500.0)
        assertTrue(LookDown.aloft(height))
        val windows = PanoramaReach.windows(lat0, lon0, zoom)
        assertEquals(Horizon.windowsAloft(lat0, lon0, zoom, LookDown.RANGE_M), windows)
        val whole = rings.terrain(windows)
        val pano = LayeredSkyline.sweep(whole, lat0, lon0, LayeredSkyline.ranges(LookDown.RANGE_M), 1.0, height, record = true)
        val horizon = Horizon.sweep(whole, lat0, lon0, rangeM = LookDown.RANGE_M, observerHeightM = height, record = true)
        // One eye and one skyline, bearing for bearing.
        assertEquals(alt, pano.outer.groundM + pano.outer.observerHeightM, 1.0)
        assertEquals(horizon.groundM, pano.outer.groundM)
        for (i in 0 until horizon.size) assertEquals(horizon.angleDeg[i], pano.outer.angleDeg[i], 1e-9)
        // The record of the visible ground is kept on the reach's sweep (T546's water reads it).
        assertEquals(horizon.ground!!.totalRises, pano.ground!!.totalRises)
        assertTrue(pano.ground!!.totalRises > 0)
        assertTrue(pano.outer.angleDeg.max() < 0, "from 10,000 m all the land lies below the level")
        // The near land alone (the cap): the first windows of the same read, so no cell is read twice, and a skyline that
        // stands lower: the ridge 150 km out is not drawn yet.
        val nearWindows = PanoramaReach.nearWindows(lat0, lon0, zoom)
        assertEquals(windows.dropLast(1).map { it.first }, nearWindows.map { it.first })
        val near = LayeredSkyline.sweep(rings.terrain(nearWindows), lat0, lon0, LayeredSkyline.ranges(PanoramaReach.NEAR_LAND_M), 1.0, height)
        assertTrue(near.outer.distanceM.max() <= PanoramaReach.NEAR_LAND_M * 1.01)
        assertTrue(pano.outer.distanceM.min() > PanoramaReach.NEAR_LAND_M)
        for (i in 0 until horizon.size) assertTrue(near.outer.angleDeg[i] < pano.outer.angleDeg[i] - 2, "bearing $i")
    }

    /** Places made in [minutes] at [speed] m/s and [heightM] above the ground, a fix a second, each place taking [sweepMs]. */
    private fun places(heightM: Double, speed: Double, sweepMs: Long, minutes: Int): List<Long> {
        val made = ArrayList<Long>()
        var at = 0.0
        for (t in 0L until minutes * 60_000L step 1_000L) {
            val x = speed * t / 1000
            val waited = made.isEmpty() || SweepPacing.waitMs(t, made.last(), PanoramaReach.intervalMs(sweepMs, true, heightM)) == 0L
            if (made.isEmpty() || (waited && x - at > PanoramaReach.moveThresholdM(heightM, 5_000.0))) {
                made += t
                at = x
            }
        }
        return made
    }

    @Test
    fun aCruiseSweepsAtMostFiveTimesAMinute() {
        // 10,000 m above the sea over ground from the sea to 4,000 m; the sweep quick or slow.
        for (ground in listOf(0.0, 1_000.0, 2_500.0, 4_000.0)) for (speed in listOf(200.0, 230.0, 250.0, 280.0)) for (ms in listOf(500L, 4_000L, 9_000L)) {
            val made = places(10_000.0 - ground, speed, ms, 10)
            for (from in made) {
                val n = made.count { it >= from && it < from + 60_000 }
                assertTrue(n <= 5, "$n in a minute over $ground m at $speed m/s, $ms ms a sweep")
            }
            assertTrue(made.size >= 30, "it still follows: ${made.size} in 10 min")
        }
        // The height's own distance, not the ridge's: 3 km at 10,000 m, where the ground's rule caps at 1 km.
        assertEquals(3_000.0, PanoramaReach.moveThresholdM(10_000.0, 150_000.0), 1e-6)
        assertEquals(SweepPacing.CAP_M, PanoramaReach.moveThresholdM(null, 150_000.0))
        assertEquals(SweepPacing.moveThresholdM(5_000.0), PanoramaReach.moveThresholdM(100.0, 5_000.0), "under 300 m the ridge's")
        // The pace: 12 s from 6,000 m up, Flying's 5 s low, none on the ground.
        assertEquals(12_000L, PanoramaReach.paceMs(9_000.0))
        assertEquals(8_000L, PanoramaReach.paceMs(4_000.0))
        assertEquals(5_000L, PanoramaReach.paceMs(300.0))
        assertEquals(0L, PanoramaReach.paceMs(1.7))
        assertEquals(SweepPacing.intervalMs(800L, false), PanoramaReach.intervalMs(800L, false, null))
    }

    @Test
    fun whichKeptPlaceAnswers() {
        // Two heights the user set, inside the fix's old band, keep two places (ADR 0085 rule 6).
        assertFalse(PanoramaReach.sameHeight(3_000.0, 3_050.0, 2_500.0, exact = true))
        assertTrue(PanoramaReach.sameHeight(3_000.0, 3_000.0, 2_500.0, exact = true))
        assertTrue(PanoramaReach.sameHeight(3_000.0, 3_050.0, 2_500.0, exact = false), "the fix's altitude wavers")
        assertFalse(PanoramaReach.sameHeight(3_000.0, 3_200.0, 2_500.0, exact = false))
        for (exact in listOf(true, false)) {
            assertTrue(PanoramaReach.sameHeight(null, null, null, exact))
            assertFalse(PanoramaReach.sameHeight(null, 3_000.0, null, exact))
        }
        // The near land alone never takes over from the whole.
        assertTrue(PanoramaReach.replaces(complete = true, capped = false, shownCapped = false))
        assertFalse(PanoramaReach.replaces(complete = true, capped = true, shownCapped = false))
        assertTrue(PanoramaReach.replaces(complete = true, capped = true, shownCapped = true))
        assertFalse(PanoramaReach.replaces(complete = false, capped = false, shownCapped = true))
    }

    @Test
    fun theStepsOfAPlaceDrawnOnceComplete() {
        // As it comes: coarse first. Behind the place drawn: one sweep, the finest, as long as it keeps the record.
        assertEquals(listOf(1.0, 0.5), PanoramaReach.steps(listOf(1.0, 0.5), behind = false, have = emptyList()))
        assertEquals(listOf(0.5), PanoramaReach.steps(listOf(1.0, 0.5), behind = true, have = emptyList()))
        assertEquals(listOf(0.5), PanoramaReach.steps(listOf(1.0, 0.5), behind = false, have = listOf(0.5)), "not swept coarser afterwards")
        assertEquals(listOf(1.0, 0.1), PanoramaReach.steps(listOf(1.0, 0.1), behind = true, have = emptyList()), "0.1 degree keeps no record")
        assertEquals(emptyList(), PanoramaReach.steps(emptyList(), behind = true, have = emptyList()))
        // The far window has the rest of the cap, and a cached read's time when the near land took it all.
        assertEquals(PanoramaReach.CAP_MS - 1_000, PanoramaReach.farWaitMs(1_000))
        assertEquals(PanoramaReach.FAR_LEAST_MS, PanoramaReach.farWaitMs(50_000))
    }

    @Test
    fun theLineSaysHowFarTheLandIsDrawn() {
        val km = ViewLocationPlaceLine.landTo(PanoramaReach.NEAR_LAND_M, ContourUnits.METERS)
        assertTrue(km.startsWith("Land drawn to 60") && km.endsWith(" km"), km)
        val mi = ViewLocationPlaceLine.landTo(PanoramaReach.NEAR_LAND_M, ContourUnits.FEET)
        assertTrue(mi.startsWith("Land drawn to 37") && mi.endsWith(" mi"), mi)
        val p = HorizonPoint(46.8529, -121.7604, "Mount Rainier")
        val fix = ViewLocationResolver.resolve(ViewLocationSource.At(p, ViewVia.DEBUG), Height.AboveSea(6_000.0), null, down = false, flying = false, groundM = 4_390.0)!!
        fun line(landM: Double?) = ViewLocationPlaceLine.line(fix, p, emptyList(), ContourUnits.METERS, null, 0L, landM = landM).text
        assertEquals("At Mount Rainier · 6000 m above sea level · $km", line(PanoramaReach.NEAR_LAND_M))
        assertEquals("At Mount Rainier · 6000 m above sea level", line(null))
    }
}
