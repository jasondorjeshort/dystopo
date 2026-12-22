package io.github.jasondorjeshort.dystopo.app.gnss

import io.github.jasondorjeshort.dystopo.dem.HorizonProfile
import io.github.jasondorjeshort.dystopo.horizon.LookDown
import io.github.jasondorjeshort.dystopo.horizon.SweepPacing
import kotlin.math.max
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame

/**
 * T534: the horizons that stand in ([lastFromAir], [lastFollowedNear]) hold to 50 km and 2 minutes and to the view's opening: one
 * opened again after a move has none, and one that stays open never blanks.
 */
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
        h.seenMs = usedMs
        h.follow = true
        return h
    }

    private fun lastFromAir(kept: List<Gnss.HorizonState>, lat: Double, nowMs: Long, sinceMs: Long = 0L) = lastFromAir(kept, lat, -121.0, null, nowMs, sinceMs)

    /** A place [km] north of 46.0, -121.0 (a degree of latitude: 111.2 km). */
    private fun north(km: Double) = 46.0 + km / 111.195

    @Test
    fun withinBothLimitsItStandsInAndItsAgeIsRenewed() {
        val h = horizon(46.0, -121.0, 1_000L)
        assertSame(h, lastFromAir(listOf(h), north(15.9), 4_000L))
        assertEquals(4_000L, h.usedMs)
    }

    @Test
    fun landSwept75KmAwayNeverStandsIn() {
        val h = horizon(46.0, -121.0, 1_000L)
        assertNull(lastFromAir(listOf(h), north(74.9), 4_000L))
        assertEquals(1_000L, h.usedMs, "not used: its age is not renewed")
    }

    @Test
    fun landLastUsed125SecondsAgoNeverStandsIn() {
        assertNull(lastFromAir(listOf(horizon(46.0, -121.0, 1_000L)), north(15.9), 126_000L))
    }

    @Test
    fun aFarOneDoesNotHideANearOne() {
        val far = horizon(north(74.9), -121.0, 1_000L)
        val near = horizon(46.0, -121.0, 1_000L)
        assertSame(near, lastFromAir(listOf(far, near), 46.0, 4_000L))
    }

    /** Drawn at 1 s, the view closed, opened again at 4 s 3.6 km on: nothing stands in, from the air or on the ground. */
    @Test
    fun openedAgainAfterAMoveNothingStandsIn() {
        val h = horizon(46.0, -121.0, 1_000L)
        assertNull(lastFromAir(listOf(h), north(3.6), 4_000L, sinceMs = 4_000L))
        assertNull(lastFollowedNear(listOf(h), north(3.6), -121.0, null, null, false, 4_000L, 4_000L))
        assertEquals(1_000L, h.usedMs, "not used")
    }

    /** Read again where it stands (a map opened): its own land stays, whenever it was drawn. */
    @Test
    fun thePlacesOwnLandStandsInAcrossAnOpening() {
        val h = horizon(46.0, -121.0, 1_000L)
        assertSame(h, lastFromAir(listOf(h), north(0.05), 4_000L, sinceMs = 4_000L))
    }

    /** Drawn since the opening it stands in as the phone moves, and each use keeps it. */
    @Test
    fun drawnSinceTheOpeningItStandsInWhileThePhoneMoves() {
        val h = horizon(46.0, -121.0, 4_000L)
        for (s in 5L..20L) {
            assertSame(h, lastFollowedNear(listOf(h), north(s * 0.2), -121.0, null, null, false, s * 1_000, 4_000L), "second $s")
            assertSame(h, lastFromAir(listOf(h), north(s * 0.2), s * 1_000, sinceMs = 4_000L), "second $s")
        }
    }

    /** A sweep the view asked for before it was closed lands after it was opened elsewhere: made late, asked for early. */
    @Test
    fun aSweepAskedForBeforeTheOpeningNeverStandsIn() {
        val h = horizon(46.0, -121.0, 6_000L)
        h.seenMs = 3_000L
        assertNull(lastFromAir(listOf(h), north(3.6), 6_500L, sinceMs = 4_000L))
        assertNull(lastFollowedNear(listOf(h), north(3.6), -121.0, null, null, false, 6_500L, 4_000L))
    }

    @Test
    fun anOpenViewStandingStillKeepsItThroughASweepOf172Seconds() {
        val h = horizon(46.0, -121.0, 0L)
        for (s in 1L..172L) assertNotNull(lastFromAir(listOf(h), 46.0, s * 1_000), "second $s")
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
            if (lastFromAir(kept, north(km), s * 1_000L) == null) blank++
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
