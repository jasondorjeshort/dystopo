package io.github.jasondorjeshort.dystopo.horizon

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** T415: when a view following a moving fix sweeps its skyline again. */
class SweepPacingTest {
    @Test
    fun theThresholdGrowsWithTheNearestRidgeBetweenTheFloorAndTheCap() {
        assertEquals(100.0, SweepPacing.moveThresholdM(null))
        assertEquals(100.0, SweepPacing.moveThresholdM(2_000.0), "a ridge 2 km off: the floor")
        val at30 = SweepPacing.moveThresholdM(30_000.0)
        assertTrue(at30 in 520.0..530.0, "a ridge 30 km off turns 1 degree in about 524 m: $at30")
        assertEquals(1_000.0, SweepPacing.moveThresholdM(200_000.0), "the cap")
    }

    @Test
    fun theNearestRidgeIsALowQuantileNotOneRock() {
        val d = DoubleArray(360) { 20_000.0 }
        d[0] = 50.0 // one rock on one bearing
        d[1] = 0.0 // no ridge on this bearing
        assertEquals(20_000.0, SweepPacing.nearestRidgeM(d))
        for (i in 0 until 90) d[i] = 3_000.0 // a quarter of the circle close by
        assertEquals(3_000.0, SweepPacing.nearestRidgeM(d))
        assertNull(SweepPacing.nearestRidgeM(DoubleArray(360)))
    }

    @Test
    fun theIntervalAdaptsToTheSweepTimeAndNeverFallsUnderASecond() {
        assertEquals(1_000L, SweepPacing.intervalMs(null, false))
        assertEquals(1_000L, SweepPacing.intervalMs(200L, false))
        assertEquals(3_000L, SweepPacing.intervalMs(2_000L, false))
        assertEquals(5_000L, SweepPacing.intervalMs(200L, true), "while Flying on time, every few seconds")
        assertEquals(6_000L, SweepPacing.intervalMs(4_000L, true))
    }

    @Test
    fun aSweepWaitsOutTheIntervalFromTheLastStart() {
        assertEquals(0L, SweepPacing.waitMs(10_000L, null, 1_000L))
        assertEquals(400L, SweepPacing.waitMs(10_600L, 10_000L, 1_000L))
        assertEquals(0L, SweepPacing.waitMs(12_000L, 10_000L, 1_000L))
    }

    @Test
    fun aFixAt250MetresASecondSweepsOnTimeNotPerFix() {
        // One fix a second for a minute at 250 m/s with Flying picked, each sweep taking 800 ms: the sweeps the pacing allows.
        var lastStart: Long? = null
        var sweeps = 0
        for (s in 0 until 60) {
            val now = s * 1_000L
            if (SweepPacing.waitMs(now, lastStart, SweepPacing.intervalMs(800L, true)) == 0L) {
                lastStart = now
                sweeps++
            }
        }
        assertEquals(12, sweeps, "one every 5 s, where 100 m alone would sweep on every fix")
    }
}
