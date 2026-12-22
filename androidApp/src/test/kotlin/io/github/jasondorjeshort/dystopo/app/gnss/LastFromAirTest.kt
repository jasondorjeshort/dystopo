package io.github.jasondorjeshort.dystopo.app.gnss

import io.github.jasondorjeshort.dystopo.horizon.HorizonProfile
import io.github.jasondorjeshort.dystopo.horizon.LookDown
import io.github.jasondorjeshort.dystopo.horizon.SweepPacing
import kotlin.math.max
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame

/** T534: the horizon from the air that stands in ([lastFromAir]) holds to 50 km and 2 minutes, and an open view never blanks. */
class LastFromAirTest {
    private val unsafe = Class.forName("sun.misc.Unsafe").getDeclaredField("theUnsafe").apply { isAccessible = true }.get(null)

    private fun <T> bare(c: Class<T>): T = c.cast(unsafe.javaClass.getMethod("allocateInstance", Class::class.java).invoke(unsafe, c))

    /** A horizon from the air by its place and last use alone (its constructor reads Android's clock, which a unit test does not have). */
    private fun horizon(lat: Double, lon: Double, usedMs: Long): Gnss.HorizonState {
        val h = bare(Gnss.HorizonState::class.java)
        fun set(name: String, v: Any) = Gnss.HorizonState::class.java.getDeclaredField(name).apply { isAccessible = true }.set(h, v)
        set("lat", lat)
        set("lon", lon)
        set("aloft", true)
        set("profile", bare(HorizonProfile::class.java))
        h.usedMs = usedMs
        return h
    }

    /** A place [km] north of 46.0, -121.0 (a degree of latitude: 111.2 km). */
    private fun north(km: Double) = 46.0 + km / 111.195

    @Test
    fun withinBothLimitsItStandsInAndItsAgeIsRenewed() {
        val h = horizon(46.0, -121.0, 1_000L)
        assertSame(h, lastFromAir(listOf(h), north(15.9), -121.0, null, 4_000L))
        assertEquals(4_000L, h.usedMs)
    }

    @Test
    fun landSwept75KmAwayNeverStandsIn() {
        val h = horizon(46.0, -121.0, 1_000L)
        assertNull(lastFromAir(listOf(h), north(74.9), -121.0, null, 4_000L))
        assertEquals(1_000L, h.usedMs, "not used: its age is not renewed")
    }

    @Test
    fun landLastUsed125SecondsAgoNeverStandsIn() {
        assertNull(lastFromAir(listOf(horizon(46.0, -121.0, 1_000L)), north(15.9), -121.0, null, 126_000L))
    }

    @Test
    fun aFarOneDoesNotHideANearOne() {
        val far = horizon(north(74.9), -121.0, 1_000L)
        val near = horizon(46.0, -121.0, 1_000L)
        assertSame(near, lastFromAir(listOf(far, near), 46.0, -121.0, null, 4_000L))
    }

    @Test
    fun anOpenViewStandingStillKeepsItThroughASweepOf172Seconds() {
        val h = horizon(46.0, -121.0, 0L)
        for (s in 1L..172L) assertNotNull(lastFromAir(listOf(h), 46.0, -121.0, null, s * 1_000), "second $s")
    }

    /**
     * The view open for half an hour at 250 m/s, 10 km up, asking each second, its sweeps paced as `Gnss.drain` paces them: how
     * many seconds had no horizon to draw. A sweep is of the place its ask had when it started.
     */
    private fun blanks(sweepS: Int): Int {
        val kept = ArrayList<Gnss.HorizonState>().apply { add(horizon(46.0, -121.0, 0L)) }
        val threshold = LookDown.moveThresholdM(10_000.0) / 1000
        val every = max(sweepS, (SweepPacing.intervalMs(sweepS * 1_000L, true) / 1_000).toInt())
        var startedS = -every
        var sweepingKm: Double? = null
        var newestKm = 0.0
        var blank = 0
        for (s in 0..1_800) {
            val km = s * 0.25
            sweepingKm?.let {
                if (s - startedS >= sweepS) {
                    kept.add(0, horizon(north(it), -121.0, s * 1_000L))
                    while (kept.size > 3) kept.removeAt(kept.size - 1)
                    newestKm = it
                    sweepingKm = null
                }
            }
            if (km - newestKm < threshold) {
                kept[0].usedMs = s * 1_000L
                continue
            }
            if (lastFromAir(kept, north(km), -121.0, null, s * 1_000L) == null) blank++
            if (sweepingKm == null && s - startedS >= every) {
                startedS = s
                sweepingKm = km
            }
        }
        return blank
    }

    @Test
    fun anOpenViewMovingAt250MetresASecondNeverBlanks() {
        for (sweepS in listOf(1, 5, 20, 60, 90)) assertEquals(0, blanks(sweepS), "sweeps of $sweepS s")
    }
}
