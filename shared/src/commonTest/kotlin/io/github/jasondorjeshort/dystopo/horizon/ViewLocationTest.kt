package io.github.jasondorjeshort.dystopo.horizon

import kotlin.math.PI
import kotlin.math.cos
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** T510: the current view's source, where its mark stands, and its lifetime. */
class ViewLocationTest {
    // Paradise on Rainier (a public place in areas.json).
    private val lat = 46.786
    private val lon = -121.735

    /** The point [m] metres north of Paradise (flat-earth step; good to a few metres at these distances). */
    private fun north(m: Double) = HorizonPoint(lat + m / 111_195.0, lon)

    private fun east(m: Double) = HorizonPoint(lat, lon + m / (111_195.0 * cos(lat * PI / 180)))

    @Test
    fun hereFollowsAMovedFix() {
        val first = ViewLocationRule.mark(ViewSource.Here, lat, lon)!!
        assertEquals(ViewMarkAt(lat, lon, true, "here", null), first)
        // The fix moves 500 m: the mark moves with it.
        val moved = north(500.0)
        val second = ViewLocationRule.mark(ViewSource.Here, moved.lat, moved.lon)!!
        assertEquals(moved.lat, second.lat)
        assertEquals(moved.lon, second.lon)
        assertTrue(second.atFix)
        // With no fix, no mark.
        assertNull(ViewLocationRule.mark(ViewSource.Here, null, null))
        assertNull(ViewLocationRule.mark(ViewSource.Here, lat, null))
        assertNull(ViewLocationRule.point(ViewSource.Here))
    }

    @Test
    fun aPointInsideHereMIsStoredAsHere() {
        assertEquals(ViewSource.Here, ViewLocationRule.chosen(north(40.0), ViewVia.LONG_PRESS, lat, lon))
        assertEquals(ViewSource.Here, ViewLocationRule.chosen(east(49.0), ViewVia.SEARCH, lat, lon))
        assertEquals(ViewSource.Here, ViewLocationRule.chosen(HorizonPoint(lat, lon, "Paradise"), ViewVia.DEBUG, lat, lon)) // a name is not a height
        // Past 50 m: a fixed place.
        val far = east(60.0)
        assertEquals(ViewSource.At(far, ViewVia.LONG_PRESS), ViewLocationRule.chosen(far, ViewVia.LONG_PRESS, lat, lon))
        // A height of its own keeps it a place even where you stand: a peak's tag, an altitude in the air.
        val peak = north(10.0).copy(name = "Pinnacle", tagM = 1900.0)
        assertEquals(ViewSource.At(peak, ViewVia.PEAK), ViewLocationRule.chosen(peak, ViewVia.PEAK, lat, lon))
        val aloft = north(0.0).copy(altM = 4000.0)
        assertEquals(ViewSource.At(aloft, ViewVia.DEBUG), ViewLocationRule.chosen(aloft, ViewVia.DEBUG, lat, lon))
        // No fix to compare with: a fixed place.
        val near = north(5.0)
        assertEquals(ViewSource.At(near, ViewVia.LONG_PRESS), ViewLocationRule.chosen(near, ViewVia.LONG_PRESS, null, null))
    }

    @Test
    fun atStaysPut() {
        val summit = HorizonPoint(46.8529, -121.7604, "Mount Rainier", 4392.0)
        val at = ViewSource.At(summit, ViewVia.PEAK)
        val m1 = ViewLocationRule.mark(at, lat, lon)!!
        val moved = north(500.0)
        val m2 = ViewLocationRule.mark(at, moved.lat, moved.lon)!!
        assertEquals(ViewMarkAt(summit.lat, summit.lon, false, "at", "peak"), m1)
        assertEquals(m1, m2)
        // Without a fix too: the place is drawn.
        assertEquals(m1, ViewLocationRule.mark(at, null, null))
        assertEquals(summit, ViewLocationRule.point(at))
        assertEquals(listOf("longPress", "search", "peak", "kept", "debug"), ViewVia.entries.map { it.key })
    }

    @Test
    fun theMapAndBackKeepThePlaceBackToHereLetsItGo() {
        val at = ViewSource.At(HorizonPoint(46.8529, -121.7604, "Mount Rainier"), ViewVia.LONG_PRESS)
        assertEquals(at, ViewLocationRule.after(at, ViewEvent.SWITCH_TO_MAP))
        assertEquals(at, ViewLocationRule.after(at, ViewEvent.SYSTEM_BACK))
        for (e in listOf(ViewEvent.BACK_TO_HERE, ViewEvent.OPEN_AT_FIX, ViewEvent.DEBUG_CLOSE)) assertEquals(ViewSource.Here, ViewLocationRule.after(at, e), e.name)
        for (e in ViewEvent.entries) assertEquals(ViewSource.Here, ViewLocationRule.after(ViewSource.Here, e), e.name)
    }
}
