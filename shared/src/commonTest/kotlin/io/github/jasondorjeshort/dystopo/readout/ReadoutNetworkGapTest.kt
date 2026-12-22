package io.github.jasondorjeshort.dystopo.readout

import io.github.jasondorjeshort.dystopo.model.Activity
import io.github.jasondorjeshort.dystopo.store.LocationFix
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * T536 (idea 2026-12-13): a GPS gap ([ReadoutFault.GAP]) is between two GPS fixes. With no GPS a network position came
 * every 20 s and each wrote "GPS lost for 20 s". Fixes near Paradise (a public place); elapsed time made up beside them.
 */
class ReadoutNetworkGapTest {
    private val e0 = 5_000_000L

    private fun ReadoutEstimator.fix(sAt: Int, source: String) {
        val (lat, lon) = ReadoutSim.latLon(0.0, 0.0)
        val network = source == "network" || source == "passive"
        onFix(LocationFix(lat, lon, if (network) null else 1650.0, ReadoutSim.T0 + sAt * 1000L, accuracyM = if (network) 38.0 else 5.0, source = source), elapsedMs = e0 + sAt * 1000L)
    }

    private fun ReadoutEstimator.gaps(sAt: Int): List<ReadoutFault> =
        readout(ReadoutSim.T0 + sAt * 1000L, e0 + sAt * 1000L).recent.filter { it.kind == ReadoutFault.GAP }

    @Test
    fun networkFixesEvery20sWithNoGpsAreNoGaps() {
        for (source in listOf("network", "passive")) {
            val est = ReadoutEstimator(Activity.FOOT)
            for (s in 0..540 step 20) {
                est.fix(s, source)
                assertEquals(emptyList(), est.gaps(s), "$source, at the fix at $s s")
                assertEquals(emptyList(), est.gaps(s + 18), "$source, 18 s after the fix at $s s")
            }
            // The values still dim in the network's own gap, as before.
            assertEquals(ReadoutReason.NO_FIX, est.readout(ReadoutSim.T0 + 558_000L, e0 + 558_000L).dimReason)
        }
    }

    @Test
    fun aHoleOf20sBetweenGpsFixesIsOneGap() {
        // `debug` is an injected fix standing in for a GPS one.
        for (source in listOf("gps", "debug")) {
            val est = ReadoutEstimator(Activity.FOOT)
            for (s in 0..10) est.fix(s, source)
            for (s in 30..35) est.fix(s, source)
            val gap = est.gaps(35).single()
            assertEquals(20_000L, gap.lengthMs)
            assertEquals(e0 + 10_000L, gap.atElapsedMs)
            assertTrue(!gap.ongoing)
        }
    }

    @Test
    fun gpsLostThenNetworkPositionsIsOneOngoingGap() {
        val est = ReadoutEstimator(Activity.FOOT)
        for (s in 0..10) est.fix(s, "gps")
        for (s in 30..190 step 20) {
            est.fix(s, "network")
            for (at in listOf(s, s + 18)) {
                val gap = est.gaps(at).single()
                assertTrue(gap.ongoing, "at $at s")
                assertEquals(e0 + 10_000L, gap.atElapsedMs, "from the last GPS fix, at $at s")
                assertEquals((at - 10) * 1000L, gap.lengthMs)
            }
        }
        // The next GPS fix ends it: one gap of the whole outage, not of the time since the last network fix.
        est.fix(200, "gps")
        val ended = est.gaps(200).single()
        assertTrue(!ended.ongoing)
        assertEquals(190_000L, ended.lengthMs)
    }

    @Test
    fun theFirstGpsFixAfterNetworkOnesEndsNoGap() {
        val est = ReadoutEstimator(Activity.FOOT)
        for (s in 0..60 step 20) est.fix(s, "network")
        est.fix(78, "gps")
        assertEquals(emptyList(), est.gaps(78), "GPS had never come, so it was not lost")
    }
}
