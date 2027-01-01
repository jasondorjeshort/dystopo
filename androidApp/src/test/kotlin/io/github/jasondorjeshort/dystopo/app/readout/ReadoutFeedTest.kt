package io.github.jasondorjeshort.dystopo.app.readout

import io.github.jasondorjeshort.dystopo.app.readout.ReadoutFeed.From
import io.github.jasondorjeshort.dystopo.store.LocationFix
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** T632a: which fixes the readout takes from the map's, the recorder's and navigation's listeners ([ReadoutFeed]). */
class ReadoutFeedTest {
    private fun fix(n: Int, elapsed: Boolean = true) =
        LocationFix(46.786, -121.735, 1600.0 + n, 1_786_000_000_000L + n * 1000, 5.0, "gps", elapsedMs = if (elapsed) 50_000L + n * 1000 else null)

    /** One listener's call, as `LiveReadout` makes it. */
    private fun ReadoutFeed.bring(from: From, fix: LocationFix, onScreen: Boolean) = wanted(from) && take(from, fix, onScreen)

    @Test
    fun withNobodyAskingTheServicesFeedNothing() {
        val f = ReadoutFeed()
        for (n in 1..600) for (from in listOf(From.RECORDER, From.NAVIGATION)) assertFalse(f.bring(from, fix(n), onScreen = false))
        assertEquals(0L, f.count(ReadoutFeed.FED_SCREEN_OFF))
        assertEquals(1200L, f.count("notAsked"))
        // The map's own fixes are taken as ever.
        assertTrue(f.bring(From.MAP, fix(601), onScreen = true))
        assertEquals(0L, f.count(ReadoutFeed.FED_SCREEN_OFF))
    }

    @Test
    fun withTheAppInFrontAFixAllThreeHearCountsOnce() {
        val f = ReadoutFeed().apply { ask(HeightReason.DEBUG, true) }
        val orders = listOf(
            listOf(From.MAP, From.RECORDER, From.NAVIGATION), listOf(From.NAVIGATION, From.RECORDER, From.MAP), listOf(From.RECORDER, From.MAP, From.NAVIGATION),
        )
        for (n in 1..300) {
            val taken = orders[n % 3].count { from ->
                // The recorder may have moved the fix's own time (`TrackTimes`): it is the same fix.
                val own = if (from == From.RECORDER) fix(n).copy(time = fix(n).time + 7) else fix(n)
                f.bring(from, own, onScreen = true)
            }
            assertEquals(1, taken, "fix $n")
        }
        assertEquals(300L, From.entries.sumOf { f.count("fed.${it.code}") })
        assertEquals(600L, From.entries.sumOf { f.count("duplicates.${it.code}") })
    }

    @Test
    fun aListenerAFewFixesBehindBringsNothingNew() {
        val f = ReadoutFeed().apply { ask(HeightReason.CALL_OUTS, true) }
        for (n in 1..10) assertTrue(f.bring(From.RECORDER, fix(n), onScreen = false))
        // Back in front: the map shows the recorder's last fix again, and its own listener starts.
        for (n in 6..10) assertFalse(f.bring(From.MAP, fix(n), onScreen = true))
        assertTrue(f.bring(From.MAP, fix(11), onScreen = true))
        assertEquals(10L, f.count(ReadoutFeed.FED_SCREEN_OFF))
    }

    @Test
    fun aFixWithNoElapsedStampIsToldByItsTimeAndPlace() {
        val f = ReadoutFeed().apply { ask(HeightReason.DEBUG, true) }
        assertTrue(f.bring(From.MAP, fix(1, elapsed = false), onScreen = true))
        assertFalse(f.bring(From.NAVIGATION, fix(1, elapsed = false), onScreen = true))
        assertTrue(f.bring(From.MAP, fix(2, elapsed = false), onScreen = true))
    }

    @Test
    fun itRunsWhileAnyReasonAsks() {
        val f = ReadoutFeed()
        f.ask(HeightReason.DEBUG, true)
        f.ask(HeightReason.CALL_OUTS, true)
        f.ask(HeightReason.DEBUG, false)
        assertTrue(f.asked)
        assertEquals(listOf("callOuts"), f.reasons)
        f.ask(HeightReason.CALL_OUTS, false)
        assertFalse(f.bring(From.RECORDER, fix(1), onScreen = false))
    }

    @Test
    fun aResetForgetsTheFixesAndNotWhoAsks() {
        val f = ReadoutFeed().apply { ask(HeightReason.DEBUG, true) }
        f.bring(From.RECORDER, fix(1), onScreen = false)
        f.reset()
        assertEquals(0L, f.count(ReadoutFeed.FED_SCREEN_OFF))
        assertTrue(f.bring(From.RECORDER, fix(1), onScreen = false))
    }
}
