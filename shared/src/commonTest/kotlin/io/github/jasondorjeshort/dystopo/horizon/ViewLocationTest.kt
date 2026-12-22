package io.github.jasondorjeshort.dystopo.horizon

import kotlin.math.PI
import kotlin.math.cos
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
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
        val first = ViewLocationRule.mark(ViewLocationSource.Here, lat, lon)!!
        assertEquals(ViewLocationMark(lat, lon, true, "here", null), first)
        // The fix moves 500 m: the mark moves with it.
        val moved = north(500.0)
        val second = ViewLocationRule.mark(ViewLocationSource.Here, moved.lat, moved.lon)!!
        assertEquals(moved.lat, second.lat)
        assertEquals(moved.lon, second.lon)
        assertTrue(second.atFix)
        // With no fix, no mark.
        assertNull(ViewLocationRule.mark(ViewLocationSource.Here, null, null))
        assertNull(ViewLocationRule.mark(ViewLocationSource.Here, lat, null))
        assertNull(ViewLocationRule.point(ViewLocationSource.Here))
    }

    @Test
    fun aPointInsideHereMIsStoredAsHere() {
        assertEquals(ViewLocationSource.Here, ViewLocationRule.chosen(north(40.0), ViewVia.LONG_PRESS, lat, lon))
        assertEquals(ViewLocationSource.Here, ViewLocationRule.chosen(east(49.0), ViewVia.SEARCH, lat, lon))
        assertEquals(ViewLocationSource.Here, ViewLocationRule.chosen(HorizonPoint(lat, lon, "Paradise"), ViewVia.DEBUG, lat, lon)) // a name is not a height
        // Past 50 m: a fixed place.
        val far = east(60.0)
        assertEquals(ViewLocationSource.At(far, ViewVia.LONG_PRESS), ViewLocationRule.chosen(far, ViewVia.LONG_PRESS, lat, lon))
        // A height of its own keeps it a place even where you stand: a peak's tag, an altitude in the air.
        val peak = north(10.0).copy(name = "Pinnacle", tagM = 1900.0)
        assertEquals(ViewLocationSource.At(peak, ViewVia.PEAK), ViewLocationRule.chosen(peak, ViewVia.PEAK, lat, lon))
        val aloft = north(0.0).copy(altM = 4000.0)
        assertEquals(ViewLocationSource.At(aloft, ViewVia.DEBUG), ViewLocationRule.chosen(aloft, ViewVia.DEBUG, lat, lon))
        // No fix to compare with: a fixed place.
        val near = north(5.0)
        assertEquals(ViewLocationSource.At(near, ViewVia.LONG_PRESS), ViewLocationRule.chosen(near, ViewVia.LONG_PRESS, null, null))
    }

    @Test
    fun atStaysPut() {
        val summit = HorizonPoint(46.8529, -121.7604, "Mount Rainier", 4392.0)
        val at = ViewLocationSource.At(summit, ViewVia.PEAK)
        val m1 = ViewLocationRule.mark(at, lat, lon)!!
        val moved = north(500.0)
        val m2 = ViewLocationRule.mark(at, moved.lat, moved.lon)!!
        assertEquals(ViewLocationMark(summit.lat, summit.lon, false, "at", "peak"), m1)
        assertEquals(m1, m2)
        // Without a fix too: the place is drawn.
        assertEquals(m1, ViewLocationRule.mark(at, null, null))
        assertEquals(summit, ViewLocationRule.point(at))
        assertEquals(listOf("longPress", "search", "peak", "kept", "debug"), ViewVia.entries.map { it.key })
    }

    @Test
    fun theMapAndBackKeepThePlaceBackToHereLetsItGo() {
        val at = ViewLocationSource.At(HorizonPoint(46.8529, -121.7604, "Mount Rainier"), ViewVia.LONG_PRESS)
        assertEquals(at, ViewLocationRule.after(at, ViewEvent.SWITCH_TO_MAP))
        assertEquals(at, ViewLocationRule.after(at, ViewEvent.SYSTEM_BACK))
        for (e in listOf(ViewEvent.BACK_TO_HERE, ViewEvent.OPEN_AT_FIX, ViewEvent.DEBUG_CLOSE)) assertEquals(ViewLocationSource.Here, ViewLocationRule.after(at, e), e.name)
        for (e in ViewEvent.entries) assertEquals(ViewLocationSource.Here, ViewLocationRule.after(ViewLocationSource.Here, e), e.name)
    }

    // ---- T531: the resolver (ADR 0085 stage 1), with and without ground ----

    private val eye = io.github.jasondorjeshort.dystopo.dem.Horizon.EYE_HEIGHT_M
    private val fix = FixIn(lat, lon, altM = 1650.0)
    private val rainier = HorizonPoint(46.8529, -121.7604, "Mount Rainier", 4392.0)

    private fun resolve(source: ViewLocationSource, height: Height? = null, ground: Double? = null, down: Boolean = false, flying: Boolean = false, f: FixIn? = fix) =
        ViewLocationResolver.resolve(source, height, f, down, flying, ground)

    @Test
    fun hereOnFootAndInTheAir() {
        // On foot: the fix's place, on the ground at eye height (no altitude: the sweep stands on the ground).
        val foot = resolve(ViewLocationSource.Here, ground = 1647.0)!!
        assertEquals(Height.Ground, foot.height)
        assertTrue(foot.atFix)
        assertEquals("here", foot.source)
        assertNull(foot.altM)
        assertEquals(1647.0 + eye, foot.inEffectM!!, 1e-9)
        assertEquals(foot.inEffectM!!, foot.eyeM, 1e-9)
        assertFalse(foot.aloft)
        assertNull(foot.summit, "no summit rule at the phone's own place")
        assertNull(foot.asOfMs)
        // Without ground: the height is unknown and the eye stands at sea level plus eye height.
        val bare = resolve(ViewLocationSource.Here)!!
        assertTrue(bare.heightUnknown)
        assertEquals(eye, bare.eyeM, 1e-9)
        // Flying (or looking down): the fix's altitude.
        val air = resolve(ViewLocationSource.Here, ground = 600.0, f = fix.copy(altM = 3000.0), flying = true)!!
        assertEquals(Height.FromSource, air.height)
        assertEquals(3000.0, air.altM)
        assertEquals(3000.0, air.eyeM)
        assertTrue(air.aloft)
        assertEquals(Height.FromSource, resolve(ViewLocationSource.Here, down = true)!!.height)
        // T532: a GPS altitude under the ground plus eye height stands at eye height, where the sweeps stand it
        // (LookDown.heightAboveGround), so the flights' eye and the terrain's are one.
        for (alt in listOf(560.0, 600.0, 601.0)) {
            val low = resolve(ViewLocationSource.Here, ground = 600.0, f = fix.copy(altM = alt), flying = true)!!
            assertTrue(low.clamped, "$alt")
            assertNull(low.altM)
            assertEquals(600.0 + LookDown.heightAboveGround(alt, 600.0), low.eyeM, 1e-9)
            assertFalse(low.aloft)
        }
        assertFalse(air.clamped)
        assertEquals(650.0, resolve(ViewLocationSource.Here, ground = 600.0, f = fix.copy(altM = 650.0), flying = true)!!.eyeM)
        // Without a ground, an altitude is still one (aloft by default); without a fix, nothing.
        assertTrue(resolve(ViewLocationSource.Here, f = fix.copy(altM = 3000.0), flying = true)!!.aloft)
        assertNull(resolve(ViewLocationSource.Here, f = null))
    }

    @Test
    fun atANamedPeakWithAndWithoutGround() {
        val at = ViewLocationSource.At(rainier, ViewVia.PEAK)
        // With ground: on the summit at eye height under the summit rule; the phone's fix plays no part.
        val g = resolve(at, ground = 4392.0)!!
        assertEquals(46.8529, g.lat)
        assertEquals(-121.7604, g.lon)
        assertFalse(g.atFix)
        assertEquals("at", g.source)
        assertEquals("peak", g.via)
        assertEquals("Mount Rainier", g.name)
        assertEquals(Height.Ground, g.height)
        assertNull(g.altM)
        assertEquals(4392.0 + eye, g.eyeM, 1e-9)
        assertEquals(io.github.jasondorjeshort.dystopo.dem.SummitRule(4392.0, "Mount Rainier"), g.summit)
        assertEquals(g, resolve(at, ground = 4392.0, f = null), "the same with no fix at all")
        assertEquals(g, resolve(at, ground = 4392.0, flying = true, down = true), "the activity does not lift a chosen point")
        // Without ground: the place stands, its height unknown; the eye at sea level plus eye height.
        val n = resolve(at)!!
        assertTrue(n.heightUnknown)
        assertNull(n.groundM)
        assertEquals(eye, n.eyeM, 1e-9)
        assertFalse(n.aloft)
        // Satellites off with their reason, flights on (ADR 0085 line 40).
        assertEquals(mapOf(HorizonLayer.SATELLITES to HorizonPlace.HERE_ONLY), ViewLocationResolver.layersOff(g, down = false))
        assertTrue(ViewLocationResolver.layersOff(resolve(ViewLocationSource.Here, ground = 1647.0), down = false).isEmpty())
        assertEquals(setOf(HorizonLayer.SATELLITES), ViewLocationResolver.layersOff(foot(), down = true).keys)
    }

    private fun foot() = resolve(ViewLocationSource.Here, ground = 1647.0)

    @Test
    fun heightsAtAChosenPoint() {
        val meadow = ViewLocationSource.At(north(1500.0), ViewVia.LONG_PRESS)
        // Above ground: needs the ground; with none it waits (no altitude, no summit rule, height unknown).
        val agl = resolve(meadow, Height.AboveGround(300.0), ground = 1700.0)!!
        assertEquals(2000.0, agl.altM)
        assertTrue(agl.aloft, "300 m above ground is in the air")
        val waits = resolve(meadow, Height.AboveGround(300.0))!!
        assertTrue(waits.waits)
        assertNull(waits.altM)
        assertTrue(waits.heightUnknown)
        assertNull(waits.summit)
        assertFalse(resolve(meadow, Height.AboveGround(100.0), ground = 1700.0)!!.aloft)
        // Above sea: as given over the ground, and with no ground known; under the ground clamped to eye height.
        assertEquals(5000.0, resolve(meadow, Height.AboveSea(5000.0), ground = 1700.0)!!.altM)
        assertEquals(5000.0, resolve(meadow, Height.AboveSea(5000.0))!!.eyeM)
        val under = resolve(meadow, Height.AboveSea(1000.0), ground = 1700.0)!!
        assertTrue(under.clamped)
        assertNull(under.altM)
        assertEquals(1700.0 + eye, under.inEffectM!!, 1e-9)
        // A debug altitude on the point is its default height (as `altM=` stood it before).
        val aloft = ViewLocationSource.At(north(1500.0).copy(altM = 4000.0), ViewVia.DEBUG)
        assertEquals(Height.AboveSea(4000.0), ViewLocationResolver.defaultHeight(aloft, down = false, flying = false))
        assertEquals(4000.0, resolve(aloft, ground = 1700.0)!!.altM)
        assertEquals(Height.Ground, ViewLocationResolver.defaultHeight(meadow, down = true, flying = true))
    }

    @Test
    fun heightsParse() {
        assertEquals(Height.Ground, Height.parse("ground"))
        assertEquals(Height.AboveGround(300.0), Height.parse("agl:300"))
        assertEquals(Height.AboveSea(-12.5), Height.parse("MSL:-12.5"))
        for (bad in listOf(null, "", "agl", "agl:", "agl:-5", "msl:x", "fl:350", "msl:NaN")) assertNull(Height.parse(bad), "$bad")
        assertEquals(listOf("ground", "agl", "msl", "source"), listOf(Height.Ground, Height.AboveGround(1.0), Height.AboveSea(1.0), Height.FromSource).map { it.key })
    }
}
