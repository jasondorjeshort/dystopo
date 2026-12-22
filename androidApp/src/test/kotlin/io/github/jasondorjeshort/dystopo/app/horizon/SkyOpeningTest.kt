package io.github.jasondorjeshort.dystopo.app.horizon

import io.github.jasondorjeshort.dystopo.app.gnss.Gnss
import io.github.jasondorjeshort.dystopo.app.panorama.PanoramaData
import io.github.jasondorjeshort.dystopo.app.panorama.standsAt
import io.github.jasondorjeshort.dystopo.dem.HorizonProfile
import io.github.jasondorjeshort.dystopo.horizon.HorizonPoint
import io.github.jasondorjeshort.dystopo.horizon.SkyView
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * T534 (the owner, 2026-12-22): a sky view opened again after a move draws nothing of the last place: not its skyline while the
 * new one's names are read ([HorizonUi.settle]), not its names over the new land, not its place in the Panorama.
 */
class SkyOpeningTest {
    private val unsafe = Class.forName("sun.misc.Unsafe").getDeclaredField("theUnsafe").apply { isAccessible = true }.get(null)

    private fun <T> bare(c: Class<T>): T = c.cast(unsafe.javaClass.getMethod("allocateInstance", Class::class.java).invoke(unsafe, c))

    private fun set(o: Any, name: String, v: Any?) = o.javaClass.getDeclaredField(name).apply { isAccessible = true }.set(o, v)

    /** A followed horizon last seen at [seenMs] (its constructor reads Android's clock, which a unit test does not have). */
    private fun horizon(seenMs: Long, aloft: Boolean = false): Gnss.HorizonState = bare(Gnss.HorizonState::class.java).also {
        set(it, "profile", bare(HorizonProfile::class.java))
        set(it, "aloft", aloft)
        it.follow = true
        it.seenMs = seenMs
    }

    private fun peaksOf(h: Gnss.HorizonState) = HorizonData.Peaks(h, emptyList(), emptyList(), emptyList(), 1, null, 0)

    private fun hold(field: String, v: Any?) = set(HorizonData, field, v)

    @BeforeTest
    @AfterTest
    fun clear() {
        hold("peaks", null)
        hold("before", null)
        hold("peaksPending", null)
        SkyOpening.closed()
        SkyOpening.afresh(0L)
        HorizonUi.markOpened(SkyView.HORIZON, 0L)
    }

    @Test
    fun theLastSkylineStaysForTheNextNamesWhileOpenAndNotAcrossAnOpening() {
        val old = horizon(1_000L)
        val fresh = horizon(5_000L)
        hold("peaks", peaksOf(old))
        hold("peaksPending", fresh) // its names are being read
        HorizonUi.settle(old, true)
        assertSame(old, HorizonUi.settle(fresh, true).first, "open: the skyline and its names swap together")
        HorizonUi.markOpened(SkyView.HORIZON, 4_000L)
        val (h, names) = HorizonUi.settle(fresh, true)
        assertSame(fresh, h, "opened again: its own land at once")
        assertNull(names, "and no names until its own are read")
    }

    @Test
    fun theLastNamesFromTheAirNeverStandOverTheNewLand() {
        val old = horizon(1_000L, aloft = true)
        val fresh = horizon(5_000L, aloft = true)
        val names = peaksOf(old)
        hold("peaks", names)
        hold("peaksPending", fresh)
        assertSame(names, HorizonData.peaksFor(fresh), "open: they stand in")
        HorizonUi.markOpened(SkyView.HORIZON, 4_000L)
        assertNull(HorizonData.peaksFor(fresh), "opened again: none")
    }

    @Test
    fun theLastNamesLaidOutNeverStandAcrossAnOpening() {
        val old = peaksOf(horizon(1_000L))
        val fresh = peaksOf(horizon(5_000L))
        assertTrue(HorizonData.rimStands(old, true, fresh, true))
        HorizonUi.markOpened(SkyView.HORIZON, 4_000L)
        assertFalse(HorizonData.rimStands(old, true, fresh, true))
        assertTrue(HorizonData.rimStands(old, true, old, true), "not moved: the same peaks' layout stands")
    }

    @Test
    fun thePanoramaAndTheListGoOnFollowingOnePlace() {
        fun since(v: SkyView, ms: Long): Long { SkyOpening.opened(v, ms); return SkyOpening.panoramaMs }
        SkyOpening.closed()
        assertEquals(1L, since(SkyView.PANORAMA, 1L), "from the map")
        assertEquals(1L, since(SkyView.LIST, 2L), "the List over the Panorama's place")
        assertEquals(1L, since(SkyView.PANORAMA, 3L), "and back")
        since(SkyView.HORIZON, 4L)
        assertEquals(4L, SkyOpening.horizonMs)
        assertEquals(5L, since(SkyView.PANORAMA, 5L), "from the Horizon view")
        SkyOpening.closed()
        assertEquals(6L, since(SkyView.LIST, 6L), "from the map")
    }

    /** The app brought back, a place chosen, "Back to here": with no new composition, what was drawn before stands in no more. */
    @Test
    fun openedAgainInPlaceNothingDrawnBeforeStandsIn() {
        val old = horizon(1_000L, aloft = true)
        val fresh = horizon(5_000L, aloft = true)
        hold("peaks", peaksOf(old))
        hold("peaksPending", fresh)
        HorizonUi.settle(old, true)
        SkyOpening.afresh(4_000L)
        assertFalse(SkyOpening.drew(old), "the horizon")
        assertNull(HorizonData.peaksFor(fresh), "its names")
        assertFalse(HorizonData.rimStands(peaksOf(old), true, peaksOf(fresh), true), "its names laid out")
        assertSame(fresh, HorizonUi.settle(fresh, true).first, "its skyline")
        assertEquals(4_000L, SkyOpening.panoramaMs, "the Panorama's place")
    }

    @Test
    fun anotherPlaceIsAnOpeningAndAnotherHeightIsNot() {
        val a = HorizonPoint(46.8, -121.7)
        assertTrue(SkyOpening.elsewhere(null, a), "chosen")
        assertTrue(SkyOpening.elsewhere(a, null), "Back to here")
        assertTrue(SkyOpening.elsewhere(a, HorizonPoint(46.9, -121.7)), "a peak's View from here")
        assertFalse(SkyOpening.elsewhere(a, a.copy(altM = 5_000.0)))
        assertFalse(SkyOpening.elsewhere(null, null))
    }

    /** Back in the app the first fix is the one from before leaving: drawn there is not drawn since the opening. */
    @Test
    fun aFixFromBeforeLeavingDoesNotCount() {
        assertFalse(SkyOpening.fixCounts(100_000L, 160_000L), "a minute before")
        assertTrue(SkyOpening.fixCounts(159_000L, 160_000L), "a second before, as from the map")
        assertTrue(SkyOpening.fixCounts(161_000L, 160_000L), "after")
        assertTrue(SkyOpening.fixCounts(null, 160_000L), "at a chosen place")
    }

    /** Before its land is swept a place answers within 100 m; at another height not at all. */
    @Test
    fun aPlaceAnswersAnOpeningOnlyWhereItStands() {
        val p = bare(PanoramaData.Place::class.java)
        set(p, "lat", 46.0)
        set(p, "lon", -121.0)
        set(p, "skylines", java.util.concurrent.ConcurrentHashMap<Double, Any>())
        assertTrue(p.standsAt(46.0, -121.0, null), "not moved")
        assertTrue(p.standsAt(46.0008, -121.0, null), "89 m on")
        assertFalse(p.standsAt(46.0328, -121.0, null), "3.6 km on")
        assertFalse(p.standsAt(46.0, -121.0, 5_000.0), "now in the air")
    }
}
