package io.github.jasondorjeshort.dystopo.readout

import io.github.jasondorjeshort.dystopo.model.Activity
import io.github.jasondorjeshort.dystopo.store.LocationFix
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * T477: each input's clock checked at its arrival ([SourceClock]), driven as the phone's `Barometer` and `LiveReadout`
 * drive it, with the estimator behind (idea 2026-12-10: a pressure sensor stamping its events about 1,289 s behind
 * elapsed realtime restarted the readout once a second). Fixes near Paradise (a public place); elapsed time made up.
 */
class SourceClockTest {
    private val wall0 = 1_795_000_000_000L
    private val e0 = 5_000_000L
    private val behind = 1_289_000L
    private val source = "pressure:sensor"

    /** The phone: device fixes on the readout's clock (T385), barometer events stamped [sensorOffMs] off elapsed realtime. */
    private inner class Phone(var sensorOffMs: Long = 0L, val checked: Boolean = true) {
        val clock = ReadoutClock()
        val src = SourceClock(source)
        val est = ReadoutEstimator(Activity.FOOT)
        private var version = 0

        fun el(s: Double) = e0 + (s * 1000).toLong()

        fun deviceFix(s: Double, ele: Double = 1650.0) {
            val now = el(s + 0.3)
            val t = clock.deviceFix(el(s), now, wall0 + now - e0)
            val (lat, lon) = ReadoutSim.latLon(0.0, 0.0)
            est.onFix(LocationFix(lat, lon, ele, t, accuracyM = 5.0, speedMps = 0.0, verticalAccuracyM = 6.0), elapsedMs = now)
        }

        /** A batch of barometer events taken at [times] (true elapsed seconds), delivered together at [arriveS]. */
        fun batch(times: List<Double>, arriveS: Double, hPa: Double = 830.0) {
            val arrival = el(arriveS)
            for (s in times) {
                val stamp = el(s) - sensorOffMs
                val at = if (checked) src.stamp(stamp, arrival) else stamp
                if (checked && src.version != version) {
                    version = src.version
                    est.onSourceClock(source, src.behindMs, arrival)
                }
                if (clock.known) est.onPressure(PressureSample(clock.at(at), hPa, PressureSampleSource.SENSOR), arrival)
            }
        }

        fun read(s: Double) = est.readout(clock.at(el(s)), el(s))
    }

    /** One fix a second; the barometer's samples once a second, batched by four (the sensor hub's 4 s), for [range]. */
    private fun Phone.walk(range: IntRange) {
        for (i in range) {
            deviceFix(i.toDouble())
            if (i % 4 == 3) batch((i - 3..i).map { it + 0.5 }, i + 0.9)
        }
    }

    @Test
    fun aPressureStream1289SecondsBehindLearnsItsOffsetAndNeverRestarts() {
        val p = Phone(sensorOffMs = behind)
        p.walk(0..300)
        val r = p.read(300.0)
        assertEquals(0L, r.counters["clockResets"] ?: 0L, "no restart")
        assertEquals(0L, r.counters["clockBacksHeld"] ?: 0L)
        val learned = assertNotNull(p.src.behindMs, "an offset learned")
        assertTrue(abs(learned - behind) <= 4_000, "learned $learned, about $behind (plus the batch's lag)")
        assertEquals(learned, p.est.sourceClockOffsets[source])
        assertEquals(1L, r.counters["sourceClocks"])
        assertTrue((r.counters["pressureSamples"] ?: 0L) >= 290, "the samples are used")
        assertEquals(0L, p.src.relearns)
        assertTrue(p.src.atArrival <= SourceClock.LEARN, "only the learning samples taken at arrival: ${p.src.atArrival}")
        // The note is in the record once, with its source and offset, and no restart.
        val notes = p.est.readout(p.clock.at(p.el(10.0)), p.el(10.0)).recent.filter { it.kind == ReadoutFault.SOURCE_CLOCK }
        assertEquals(1, notes.size)
        assertEquals(source, notes.single().source)
        assertEquals(learned, notes.single().offsetMs)
        assertTrue(r.recent.none { it.kind == ReadoutFault.RESTART })
        assertEquals(ValueState.SHOWN, r.elevation.state)
    }

    @Test
    fun withoutTheCheckTheSameStreamRestartsOverAndOver() {
        val p = Phone(sensorOffMs = behind, checked = false)
        p.walk(0..120)
        assertTrue((p.read(120.0).counters["clockResets"] ?: 0L) >= 25, "the idea's repeat: a restart at each batch")
    }

    @Test
    fun aSensorOnTheRightClockKeepsItsStampsAndLearnsNoOffset() {
        val p = Phone()
        p.walk(0..120)
        assertEquals(0L, p.src.behindMs)
        assertEquals(0L, p.src.atArrival)
        assertEquals(0L, p.src.relearns)
        val r = p.read(120.0)
        assertEquals(0L, r.counters["sourceClocks"])
        assertEquals(0L, r.counters["clockResets"])
        assertTrue(p.est.sourceClockOffsets.isEmpty())
        assertTrue(r.recent.none { it.kind == ReadoutFault.SOURCE_CLOCK })
    }

    @Test
    fun genuinelyBackwardFixesStillRestart() {
        // Replayed fixes run again from ten minutes back (their own times, as `injectedFix` keeps them).
        val est = ReadoutEstimator(Activity.FOOT)
        val (lat, lon) = ReadoutSim.latLon(0.0, 0.0)
        var n = 0L
        fun fix(t: Long) = est.onFix(LocationFix(lat, lon, 1650.0, t, accuracyM = 5.0, speedMps = 0.0, verticalAccuracyM = 6.0), elapsedMs = e0 + 1000 * n++)
        for (i in 0..60) fix(wall0 + i * 1000L)
        for (i in 0..30) fix(wall0 - 600_000L + i * 1000L)
        val r = est.readout(wall0 - 570_000L, e0 + 1000 * n)
        assertEquals(1L, r.counters["clockResets"])
        val restart = r.recent.single { it.kind == ReadoutFault.RESTART }
        assertEquals(ReadoutFault.CAUSE_CLOCK, restart.cause)
        assertEquals("fix", restart.source)
        assertNull(restart.offsetMs)
    }

    @Test
    fun aSourceWithAKnownOffsetRestartsTheReadoutAtMostOnce() {
        // The offset known, but samples still reach the estimator uncorrected (a path the check missed): one restart, then held.
        val p = Phone(sensorOffMs = behind, checked = false)
        p.walk(0..10)
        val before = p.read(10.0).counters["clockResets"] ?: 0L
        assertTrue(before >= 1, "unknown, it restarts as before")
        p.est.onSourceClock(source, behind, p.el(10.0))
        p.walk(11..120)
        val r = p.read(120.0)
        assertEquals(before + 1, r.counters["clockResets"], "one more, for the known offset")
        assertTrue((r.counters["clockBacksHeld"] ?: 0L) >= 25, "the rest held")
        val restarts = r.recent.filter { it.kind == ReadoutFault.RESTART && it.offsetMs != null }
        assertTrue(restarts.size <= 1)
        restarts.forEach { assertEquals(source, it.source); assertEquals(behind, it.offsetMs) }
    }

    @Test
    fun aClockThatShiftsLaterIsLearnedAgainWithoutARestart() {
        val p = Phone()
        p.walk(0..60)
        assertEquals(0L, p.src.behindMs)
        // The sensor's base moves 1,289 s back mid-walk: a few samples at arrival, then the new offset.
        p.sensorOffMs = behind
        p.walk(61..200)
        assertEquals(1L, p.src.relearns)
        assertTrue(abs(p.src.behindMs!! - behind) <= 4_000)
        assertEquals(0L, p.read(200.0).counters["clockResets"])
    }

    @Test
    fun theMedianAndTheSteadyRule() {
        assertEquals(3L, SourceClock.median(listOf(5L, 1L, 3L, 4L, 2L)))
        assertEquals(0L, SourceClock.steady(4_000L), "a batch's lag is not an offset")
        assertEquals(0L, SourceClock.steady(-2_000L))
        assertEquals(behind, SourceClock.steady(behind))
        assertEquals(-90_000L, SourceClock.steady(-90_000L))
        val c = SourceClock(source)
        // Never stamped after its arrival.
        repeat(SourceClock.LEARN) { c.stamp(10_000L + it * 1000, 9_000L + it * 1000) }
        assertTrue(c.stamp(20_000L, 19_000L) <= 19_000L)
        assertTrue(c.dumpLine().startsWith("source=pressure:sensor behindMs=0 "))
    }
}
