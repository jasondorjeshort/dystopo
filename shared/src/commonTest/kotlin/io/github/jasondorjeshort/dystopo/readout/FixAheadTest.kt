package io.github.jasondorjeshort.dystopo.readout

import io.github.jasondorjeshort.dystopo.geo.Geodesic
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** T409: a fix moved up to now under Flying ([FixAhead]), and the fix-age summary ([FixAgeStats]). */
class FixAheadTest {
    // A point south of Mount Rainier, flying east at 230 m/s (the fixture's line).
    private val lat = 46.80
    private val lon = -121.80

    @Test
    fun threeSecondsAtAirlinerSpeedIsAbout690Metres() {
        val a = FixAhead.of(lat, lon, 230.0, 90.0, 3000, flying = true)
        assertTrue(a.moved)
        assertEquals(FixAhead.Reason.MOVED, a.reason)
        assertEquals(690.0, a.distanceM, 1e-9)
        assertEquals(690.0, Geodesic.distanceM(lat, lon, a.lat, a.lon), 0.5)
        assertTrue(a.lon > lon, "east")
        assertTrue(abs(a.lat - lat) < 1e-4, "along the parallel's tangent: ${a.lat}")
        assertFalse(a.capped)
    }

    @Test
    fun theCourseIsFollowed() {
        val north = FixAhead.of(lat, lon, 100.0, 0.0, 2000, flying = true)
        assertEquals(200.0, Geodesic.distanceM(lat, lon, north.lat, north.lon), 0.5)
        assertTrue(north.lat > lat && abs(north.lon - lon) < 1e-9)
        val sw = FixAhead.of(lat, lon, 100.0, 225.0, 2000, flying = true)
        assertTrue(sw.lat < lat && sw.lon < lon)
        assertEquals(225.0, (Geodesic.initialBearingDeg(lat, lon, sw.lat, sw.lon) + 360) % 360, 0.01)
    }

    @Test
    fun theAgeIsCappedAtTenSeconds() {
        val a = FixAhead.of(lat, lon, 230.0, 90.0, 25_000, flying = true)
        assertTrue(a.moved && a.capped)
        assertEquals(FixAhead.MAX_AGE_MS, a.usedMs)
        assertEquals(25_000, a.ageMs)
        assertEquals(2300.0, a.distanceM, 1e-9)
    }

    @Test
    fun notMovedOffFlyingBelowTheFloorOrWithoutInputs() {
        fun reason(speed: Double?, course: Double?, age: Long, flying: Boolean = true) =
            FixAhead.of(lat, lon, speed, course, age, flying).also { assertFalse(it.moved); assertEquals(lat, it.lat); assertEquals(lon, it.lon); assertEquals(0.0, it.distanceM) }.reason
        assertEquals(FixAhead.Reason.NOT_FLYING, reason(230.0, 90.0, 3000, flying = false))
        assertEquals(FixAhead.Reason.NO_SPEED, reason(null, 90.0, 3000))
        assertEquals(FixAhead.Reason.NO_SPEED, reason(Double.NaN, 90.0, 3000))
        assertEquals(FixAhead.Reason.SLOW, reason(FixAhead.SPEED_FLOOR_MPS - 0.1, 90.0, 3000))
        assertEquals(FixAhead.Reason.NO_COURSE, reason(230.0, null, 3000))
        assertEquals(FixAhead.Reason.NO_AGE, reason(230.0, 90.0, 0))
        assertEquals(FixAhead.Reason.NO_AGE, reason(230.0, 90.0, -500))
        assertTrue(FixAhead.of(lat, lon, FixAhead.SPEED_FLOOR_MPS, 90.0, 1000, true).moved, "the floor itself moves")
    }

    @Test
    fun acrossTheAntimeridianTheLongitudeStaysInRange() {
        val a = FixAhead.of(0.0, 179.999, 250.0, 90.0, 4000, flying = true)
        assertTrue(a.moved)
        assertTrue(a.lon in -180.0..180.0 && a.lon < 0, "${a.lon}")
    }

    @Test
    fun fixAgeSummary() {
        assertEquals(mapOf("n" to 0, "medianMs" to null, "p90Ms" to null, "maxMs" to null), FixAgeStats.summary(emptyList()))
        val s = FixAgeStats.summary(listOf(900L, 100, 300, 200, 500, 400, 700, 600, 800, 1000, 0))
        assertEquals(11, s["n"])
        assertEquals(500L, s["medianMs"])
        assertEquals(900L, s["p90Ms"])
        assertEquals(1000L, s["maxMs"])
    }
}
