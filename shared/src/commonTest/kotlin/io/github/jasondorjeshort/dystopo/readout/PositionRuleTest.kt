package io.github.jasondorjeshort.dystopo.readout

import io.github.jasondorjeshort.dystopo.render.ContourUnits
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** T429: one position for every view ([PositionRule]): newest wins, GPS precedence for 10 s, the estimate excluded, the notes. */
class PositionRuleTest {
    // Public places only (areas.json): Mount Rainier's Paradise and Chamonix under Mont Blanc.
    private val rainier = 46.786 to -121.736
    private val montblanc = 45.923 to 6.869
    private val now = 10_000_000L
    private val hour = 3_600_000L

    private fun fix(
        at: Pair<Double, Double>, kind: FixKind, ageMs: Long, listener: String = "map", accuracyM: Double? = 5.0,
        injected: Boolean = false, speed: Double? = null, course: Double? = null,
    ) = PositionFix(at.first, at.second, kind, listener, accuracyM, now - ageMs, now, injected, speed, course)

    @Test
    fun aStaleGpsFixLosesToAFreshNetworkFix() {
        // The owner's case: after landing no GPS fix came; the GNSS listener's last one is an hour old and far away.
        val gps = fix(rainier, FixKind.GPS, hour, listener = "gnss")
        val net = fix(montblanc, FixKind.NETWORK, 500, accuracyM = 3000.0)
        val c = PositionRule.choose(listOf(gps, net), now, injecting = false)
        assertSame(net, c.chosen)
        assertEquals(PositionRule.Reason.OLDER, c.rejected.single().reason)
    }

    @Test
    fun aFreshGpsFixBeatsANewerNetworkFix() {
        val gps = fix(rainier, FixKind.GPS, 4_000)
        val net = fix(montblanc, FixKind.NETWORK, 100, accuracyM = 30.0)
        val c = PositionRule.choose(listOf(net, gps), now, injecting = false)
        assertSame(gps, c.chosen)
        assertEquals(PositionRule.Reason.GPS_PRECEDENCE, c.rejected.single().reason)
    }

    @Test
    fun gpsPrecedenceEndsAtTheWindow() {
        val gps = fix(rainier, FixKind.GPS, PositionRule.GPS_PRECEDENCE_MS)
        val net = fix(montblanc, FixKind.NETWORK, 100)
        assertSame(net, PositionRule.choose(listOf(gps, net), now, injecting = false).chosen)
        val young = fix(rainier, FixKind.GPS, PositionRule.GPS_PRECEDENCE_MS - 1)
        assertSame(young, PositionRule.choose(listOf(young, net), now, injecting = false).chosen)
    }

    @Test
    fun aNewerNetworkFixWinsOnlyByItsOwnTimeNotItsArrival() {
        // A network fix that arrived last but was taken before the GPS fix does not win.
        val gps = fix(rainier, FixKind.GPS, 20_000)
        val net = PositionFix(montblanc.first, montblanc.second, FixKind.NETWORK, "map", 100.0, now - 30_000, now + 1, false)
        assertSame(gps, PositionRule.choose(listOf(gps, net), now, injecting = false).chosen)
    }

    @Test
    fun theNewestOfTwoGpsListenersWins() {
        val map = fix(rainier, FixKind.GPS, 1_500, listener = "map")
        val gnss = fix(rainier.first + 0.001 to rainier.second, FixKind.GPS, 500, listener = "gnss")
        assertSame(gnss, PositionRule.choose(listOf(map, gnss), now, injecting = false).chosen)
    }

    @Test
    fun theEstimateIsNeverChosen() {
        val est = fix(rainier, FixKind.ESTIMATE, 0, listener = "estimate")
        val c = PositionRule.choose(listOf(est), now, injecting = false)
        assertNull(c.chosen)
        assertEquals(PositionRule.Reason.ESTIMATE, c.rejected.single().reason)
        val old = fix(montblanc, FixKind.NETWORK, hour)
        assertSame(old, PositionRule.choose(listOf(est, old), now, injecting = false).chosen)
    }

    @Test
    fun injectedFixesFollowTheSameRuleAndDeviceFixesWait() {
        val device = fix(rainier, FixKind.GPS, 0, listener = "gnss")
        val gpsOld = fix(rainier, FixKind.GPS, hour, listener = "inject", injected = true)
        val net = fix(montblanc, FixKind.NETWORK, 0, listener = "inject", accuracyM = 3000.0, injected = true)
        val c = PositionRule.choose(listOf(device, gpsOld, net), now, injecting = true)
        assertSame(net, c.chosen)
        assertEquals(PositionRule.Reason.INJECTING, c.rejected.first { it.fix === device }.reason)
        assertEquals(PositionRule.Reason.OLDER, c.rejected.first { it.fix === gpsOld }.reason)
        // A fresh injected GPS fix brings it back to GPS.
        val gpsNew = fix(rainier, FixKind.GPS, 0, listener = "inject", injected = true)
        assertSame(gpsNew, PositionRule.choose(listOf(device, gpsOld, net, gpsNew), now, injecting = true).chosen)
        // An injected fix with no provider stands in for a GPS fix.
        val debug = fix(rainier, FixKind.INJECTED, 2_000, listener = "inject", injected = true)
        assertSame(debug, PositionRule.choose(listOf(net, debug), now, injecting = true).chosen)
    }

    @Test
    fun aNetworkFixIsNeverMovedAhead() {
        assertFalse(PositionRule.movesAhead(FixKind.NETWORK))
        assertFalse(PositionRule.movesAhead(FixKind.PASSIVE))
        assertFalse(PositionRule.movesAhead(FixKind.ESTIMATE))
        val net = fix(montblanc, FixKind.NETWORK, 3_000, speed = 230.0, course = 90.0)
        assertFalse(net.ahead(now, flying = true).moved)
        val gps = fix(rainier, FixKind.GPS, 3_000, speed = 230.0, course = 90.0)
        assertTrue(gps.ahead(now, flying = true).moved)
        assertFalse(gps.ahead(now, flying = false).moved)
    }

    @Test
    fun kindsFromProviders() {
        assertEquals(FixKind.GPS, FixKind.of("gps", "map"))
        assertEquals(FixKind.NETWORK, FixKind.of("network", "recorder"))
        assertEquals(FixKind.PASSIVE, FixKind.of("passive", "map"))
        assertEquals(FixKind.INJECTED, FixKind.of("dystopo-debug", "inject"))
        assertEquals(FixKind.RECORDER, FixKind.of("fused", "recorder"))
        assertEquals(FixKind.ESTIMATE, FixKind.of("gps", "map", estimate = true))
    }

    @Test
    fun theAges() {
        val f = fix(rainier, FixKind.GPS, 90_000)
        assertEquals(90_000, f.ageMs(now))
        assertEquals(0, fix(rainier, FixKind.GPS, -5).ageMs(now))
    }

    @Test
    fun theNotes() {
        val m = ContourUnits.METERS
        assertNull(PositionRule.note(fix(rainier, FixKind.GPS, 2_000), now, m))
        assertEquals("Approximate position, ±3 km", PositionRule.note(fix(montblanc, FixKind.NETWORK, 500, accuracyM = 3000.0), now, m))
        assertEquals("Approximate position, ±2 mi", PositionRule.note(fix(montblanc, FixKind.NETWORK, 500, accuracyM = 3000.0), now, ContourUnits.FEET))
        assertEquals("Approximate position", PositionRule.note(fix(montblanc, FixKind.NETWORK, 500, accuracyM = null), now, m))
        // A network fix as fine as a GPS one is not "approximate".
        assertNull(PositionRule.note(fix(montblanc, FixKind.NETWORK, 500, accuracyM = 20.0), now, m))
        assertEquals("Last fix 1 h ago", PositionRule.note(fix(rainier, FixKind.GPS, hour), now, m))
        assertEquals("Last fix 2 min ago", PositionRule.note(fix(rainier, FixKind.GPS, 150_000), now, m))
        assertEquals("Approximate position, ±350 m, 5 min ago", PositionRule.note(fix(montblanc, FixKind.NETWORK, 300_000, accuracyM = 347.0), now, m))
    }

    @Test
    fun accuracyRounding() {
        val m = ContourUnits.METERS
        val ft = ContourUnits.FEET
        assertEquals("10 m", PositionRule.accuracy(3.0, m))
        assertEquals("150 m", PositionRule.accuracy(148.0, m))
        assertEquals("1 km", PositionRule.accuracy(999.0, m))
        assertEquals("12 km", PositionRule.accuracy(12_300.0, m))
        assertEquals("490 ft", PositionRule.accuracy(150.0, ft))
        assertEquals("0.3 mi", PositionRule.accuracy(500.0, ft))
        assertEquals("1 mi", PositionRule.accuracy(1_600.0, ft))
    }
}
