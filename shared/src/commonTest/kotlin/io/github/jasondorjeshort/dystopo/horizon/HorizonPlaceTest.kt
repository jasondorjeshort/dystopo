package io.github.jasondorjeshort.dystopo.horizon

import io.github.jasondorjeshort.dystopo.gpx.TrackStats
import io.github.jasondorjeshort.dystopo.render.ContourUnits
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** T317: the Horizon view's point source and its place line (fix, 40 m, 12 km SSE in both units, named). */
class HorizonPlaceTest {
    // Paradise on Rainier (a public place in areas.json).
    private val lat = 46.786
    private val lon = -121.735

    /** The point [m] metres from Paradise toward [deg] (flat-earth step; good to a few metres at these distances). */
    private fun toward(m: Double, deg: Double): Pair<Double, Double> {
        val r = deg * PI / 180
        return (lat + m * cos(r) / 111_195.0) to (lon + m * sin(r) / (111_195.0 * cos(lat * PI / 180)))
    }

    @Test
    fun theFixIsYourLocation() {
        val l = HorizonPlace.line(null, lat, lon, ContourUnits.METERS)
        assertEquals("Your location", l.text)
        assertFalse(l.moved)
        assertEquals("here", l.kind)
        // No fix at all: still the phone's own view.
        assertEquals("Your location", HorizonPlace.line(null, null, null, ContourUnits.FEET).text)
        assertNull(l.note)
    }

    @Test
    fun aCoarseOrOldFixSaysSoAtTheFix() {
        // T429: the fix's note stands in for "Your location"; a chosen point's line is unchanged by it.
        val l = HorizonPlace.line(null, lat, lon, ContourUnits.METERS, "Approximate position, ±3 km")
        assertEquals("Approximate position, ±3 km", l.text)
        assertEquals("Approximate position, ±3 km", l.note)
        assertFalse(l.moved)
        assertEquals("here", l.kind)
        val (plat, plon) = toward(12_000.0, 157.5)
        val moved = HorizonPlace.line(HorizonPoint(plat, plon), lat, lon, ContourUnits.METERS, "Last fix 1 h ago")
        assertTrue(moved.moved)
        assertNull(moved.note)
    }

    @Test
    fun fortyMetresAwayIsStillYourLocation() {
        val (pLat, pLon) = toward(40.0, 90.0)
        val l = HorizonPlace.line(HorizonPoint(pLat, pLon), lat, lon, ContourUnits.METERS)
        assertEquals("Your location", l.text)
        assertFalse(l.moved, "within ${HorizonPlace.HERE_M} m it is not tinted as moved")
        assertTrue(l.distanceM!! in 35.0..45.0)
        // 60 m is not.
        val (fLat, fLon) = toward(60.0, 90.0)
        val far = HorizonPlace.line(HorizonPoint(fLat, fLon), lat, lon, ContourUnits.METERS)
        assertEquals("46.79, -121.73", far.text) // T531: the place alone, no distance or direction from the phone
        assertTrue(far.moved)
    }

    @Test
    fun twelveKilometresSseIsThePlaceAlone() {
        // T531 (ADR 0085 section 4, "No 'of you', coarse place"): coordinates to two decimals, in either unit, wherever the fix is.
        val (pLat, pLon) = toward(12_000.0, 157.5)
        val p = HorizonPoint(pLat, pLon)
        val metric = HorizonPlace.line(p, lat, lon, ContourUnits.METERS)
        assertEquals("46.69, -121.67", metric.text)
        assertTrue(metric.moved)
        assertEquals("coords", metric.kind)
        assertNull(metric.bearingDeg)
        assertEquals(12_000.0, metric.distanceM!!, 50.0) // kept for the debug routes
        assertEquals(metric.text, HorizonPlace.line(p, lat, lon, ContourUnits.FEET).text)
        // From the point's own place it is "Your location"; from 12 km further the line is unchanged.
        assertEquals("Your location", HorizonPlace.line(p, pLat, pLon, ContourUnits.METERS).text)
        val (bLat, bLon) = toward(-12_000.0, 157.5)
        assertEquals(metric.text, HorizonPlace.line(p, bLat, bLon, ContourUnits.METERS).text)
        // A name held offline within 5 km: "Near <name>".
        val held = listOf(ViewLocationPlaceLine.Named("Far Peak", pLat + 0.1, pLon), ViewLocationPlaceLine.Named("Near Peak", pLat + 0.02, pLon))
        assertEquals("Near Near Peak", HorizonPlace.line(p, lat, lon, ContourUnits.METERS, held = held).text)
    }

    @Test
    fun aNamedFeature() {
        // Mount Rainier's summit from Paradise: about 7 km NNE.
        val summit = HorizonPoint(46.8529, -121.7604, "Mount Rainier")
        val d = TrackStats.distanceM(lat, lon, summit.lat, summit.lon)
        val l = HorizonPlace.line(summit, lat, lon, ContourUnits.METERS)
        assertEquals("At Mount Rainier", l.text) // T531: no distance or direction from the phone
        assertEquals("named", l.kind)
        assertTrue(l.moved)
        assertEquals(d, l.distanceM!!, 1e-6)
        // Without a fix: the name alone; nameless and without a fix: the coordinates.
        assertEquals("At Mount Rainier", HorizonPlace.line(summit, null, null, ContourUnits.METERS).text)
        val bare = HorizonPlace.line(HorizonPoint(46.853, -121.76), null, null, ContourUnits.METERS)
        assertEquals("46.85, -121.76", bare.text)
        assertEquals("coords", bare.kind)
        assertNull(bare.distanceM)
        // Standing on the named feature is your location.
        assertEquals("Your location", HorizonPlace.line(summit, summit.lat, summit.lon, ContourUnits.METERS).text)
    }

    @Test
    fun thePointSource() {
        assertEquals(lat to lon, HorizonPlace.source(null, lat, lon))
        assertNull(HorizonPlace.source(null, null, null))
        assertEquals(46.85 to -121.76, HorizonPlace.source(HorizonPoint(46.85, -121.76), lat, lon))
        assertEquals(46.85 to -121.76, HorizonPlace.source(HorizonPoint(46.85, -121.76), null, null))
        // At a chosen point the satellites do not draw and their button is muted; T531: the flights draw there; the rest as set.
        val all = HorizonLayers.DEFAULT
        assertEquals(HorizonLayers(satellites = false, peaks = true, sun = true, flights = true), HorizonPlace.layers(all, true))
        assertEquals(all, HorizonPlace.layers(all, false))
        assertEquals(HorizonLayers(false, false, true, true), HorizonPlace.layers(HorizonLayers(true, false, true, true), true))
        assertEquals(setOf(HorizonLayer.SATELLITES), HorizonPlace.disabled(true))
        assertEquals(mapOf(HorizonLayer.SATELLITES to HorizonPlace.HERE_ONLY), HorizonPlace.layersOff(true))
        assertTrue(HorizonPlace.disabled(false).isEmpty())
        assertEquals("N", HorizonPlace.compass16(359.0))
        assertEquals("SSE", HorizonPlace.compass16(157.5))
        assertEquals("NNW", HorizonPlace.compass16(340.0))
    }

    // T321: the switch's rule, and the place line from a peak's "View from here".

    @Test
    fun theSwitchOpensAtTheMapsSelection() {
        val marker = HorizonPoint(46.8529, -121.7604, "Mount Rainier")
        // Nothing selected: the fix.
        assertEquals(SwitchFrom.FIX, HorizonPlace.switchFrom(longPressOpen = false, searchMarker = null))
        // A long-press card open: its point, whether or not a search marker stands too (the card is the newer choice).
        assertEquals(SwitchFrom.LONG_PRESS, HorizonPlace.switchFrom(longPressOpen = true, searchMarker = null))
        assertEquals(SwitchFrom.LONG_PRESS, HorizonPlace.switchFrom(longPressOpen = true, searchMarker = marker))
        // The card closed again (Cancel, an action, or the switch itself): back to the marker if one stands, else the fix.
        assertEquals(SwitchFrom.SEARCH, HorizonPlace.switchFrom(longPressOpen = false, searchMarker = marker))
        assertEquals(SwitchFrom.FIX, HorizonPlace.switchFrom(longPressOpen = false, searchMarker = null))
        assertEquals(listOf("longPress", "search", "kept", "fix"), SwitchFrom.entries.map { it.key })
    }

    // T510: the kept place in the switch's order: the card, a search chosen after the place was kept, the kept place, the fix.
    @Test
    fun theSwitchReopensAtTheKeptPlace() {
        val marker = HorizonPoint(46.8529, -121.7604, "Mount Rainier")
        val kept = HorizonPoint(46.8496, -121.7123, "Little Tahoma", 3394.0)
        // 1. An open long-press card wins over everything.
        assertEquals(SwitchFrom.LONG_PRESS, HorizonPlace.switchFrom(true, marker, kept, searchNewer = true))
        assertEquals(SwitchFrom.LONG_PRESS, HorizonPlace.switchFrom(true, null, kept, searchNewer = false))
        // 2. A search result chosen after the place was kept.
        assertEquals(SwitchFrom.SEARCH, HorizonPlace.switchFrom(false, marker, kept, searchNewer = true))
        // 3. The kept place, over a search marker older than it.
        assertEquals(SwitchFrom.KEPT, HorizonPlace.switchFrom(false, marker, kept, searchNewer = false))
        assertEquals(SwitchFrom.KEPT, HorizonPlace.switchFrom(false, null, kept, searchNewer = false))
        // 4. The fix, with nothing kept and nothing selected; with nothing kept a marker wins as before, however old.
        assertEquals(SwitchFrom.FIX, HorizonPlace.switchFrom(false, null, null, searchNewer = false))
        assertEquals(SwitchFrom.SEARCH, HorizonPlace.switchFrom(false, marker, null, searchNewer = false))
    }

    @Test
    fun viewFromAPeak() {
        // Little Tahoma, a peak the Horizon view lists from Paradise (coordinates rounded): the view stands on it, named.
        val peak = io.github.jasondorjeshort.dystopo.dem.Peak("Little Tahoma", "peak", 46.8496, -121.7123, 3394.0)
        val p = HorizonPlace.pointOf(peak)
        // T469: with its tag, so the summit rule's tag branch applies.
        assertEquals(HorizonPoint(46.8496, -121.7123, "Little Tahoma", 3394.0), p)
        assertEquals(io.github.jasondorjeshort.dystopo.dem.SummitRule(3394.0, "Little Tahoma"), HorizonPlace.summitRule(p))
        val l = HorizonPlace.line(p, lat, lon, ContourUnits.METERS)
        assertEquals("named", l.kind)
        assertTrue(l.moved)
        assertEquals("At Little Tahoma", l.text)
        assertEquals(TrackStats.distanceM(lat, lon, p.lat, p.lon), l.distanceM!!, 1e-6)
        assertEquals("At Little Tahoma", HorizonPlace.line(p, lat, lon, ContourUnits.FEET).text)
        // A hop from one peak to another names the new one.
        val summit = HorizonPlace.pointOf(io.github.jasondorjeshort.dystopo.dem.Peak("Mount Rainier", "peak", 46.8529, -121.7604, 4392.0))
        assertEquals("At Mount Rainier", HorizonPlace.line(summit, lat, lon, ContourUnits.METERS).text)
    }

    // ---- T326: the switch for three views ----

    private val summit = HorizonPoint(46.8529, -121.7604, "Mount Rainier")

    @Test
    fun theMapToThePanoramaOpensAtTheMapsSelection() {
        val map = SkyState(SkyView.MAP, null, null)
        assertEquals(SwitchAction.OPEN_AT_SELECTION, HorizonPlace.switchAction(SkyView.MAP, SkyView.PANORAMA))
        // With a selection (a long-press card or a search marker, as switchFrom picks it): the view stands there.
        assertEquals(SkyState(SkyView.PANORAMA, summit, null), HorizonPlace.switched(map, SkyView.PANORAMA, summit))
        // With none: at the fix.
        assertEquals(SkyState(SkyView.PANORAMA, null, null), HorizonPlace.switched(map, SkyView.PANORAMA, null))
        // The Horizon segment by the same rule.
        assertEquals(SkyState(SkyView.HORIZON, summit, null), HorizonPlace.switched(map, SkyView.HORIZON, summit))
    }

    @Test
    fun betweenTheSkyViewsThePlaceAndThePickStay() {
        val horizon = SkyState(SkyView.HORIZON, summit, "Little Tahoma@1023")
        assertEquals(SwitchAction.KEEP_PLACE, HorizonPlace.switchAction(SkyView.HORIZON, SkyView.PANORAMA))
        // The map's selection is not read again: a different one passed in changes nothing.
        val pano = HorizonPlace.switched(horizon, SkyView.PANORAMA, HorizonPoint(1.0, 2.0))
        assertEquals(SkyState(SkyView.PANORAMA, summit, "Little Tahoma@1023"), pano)
        assertEquals(horizon, HorizonPlace.switched(pano, SkyView.HORIZON, null))
        // At the fix with a pick, the same.
        val atFix = SkyState(SkyView.PANORAMA, null, "Mount Rainier@3470")
        assertEquals(atFix.copy(view = SkyView.HORIZON), HorizonPlace.switched(atFix, SkyView.HORIZON, summit))
    }

    @Test
    fun theMapSegmentKeepsThePlaceAndLetsThePickGo() {
        for (v in listOf(SkyView.HORIZON, SkyView.PANORAMA, SkyView.LIST)) {
            assertEquals(SwitchAction.CLOSE, HorizonPlace.switchAction(v, SkyView.MAP))
            // T510: the place is kept on CLOSE (the map marks it, the switch reopens there); the pick goes.
            assertEquals(SkyState(SkyView.MAP, summit, null), HorizonPlace.switched(SkyState(v, summit, "Mount Rainier@3470"), SkyView.MAP, null))
            assertEquals(SkyState(SkyView.MAP, null, null), HorizonPlace.switched(SkyState(v, null, "Mount Rainier@3470"), SkyView.MAP, summit))
            // And the switch from the map then reopens at the kept place (switchFrom's KEPT, passed as the selection).
            val kept = HorizonPlace.switched(SkyState(v, summit, null), SkyView.MAP, null)
            assertEquals(SkyState(SkyView.HORIZON, summit, null), HorizonPlace.switched(kept, SkyView.HORIZON, kept.point))
            // An opening at the fix (the Settings row, the weak-signal line, debug open=1) lets the kept place go; Back keeps it.
            val at = ViewLocationSource.At(summit, ViewVia.LONG_PRESS)
            assertEquals(ViewLocationSource.Here, ViewLocationRule.after(at, ViewEvent.OPEN_AT_FIX))
            assertEquals(at, ViewLocationRule.after(at, ViewEvent.SYSTEM_BACK))
            // The segment already shown does nothing.
            assertEquals(SwitchAction.NONE, HorizonPlace.switchAction(v, v))
            val s = SkyState(v, summit, "Mount Rainier@3470")
            assertEquals(s, HorizonPlace.switched(s, v, null))
        }
        assertEquals(SwitchAction.NONE, HorizonPlace.switchAction(SkyView.MAP, SkyView.MAP))
        assertEquals(listOf("Map", "Horizon", "Panorama", "List"), SkyView.entries.map { it.label }) // T344: the fourth
        assertEquals(SkyView.PANORAMA, SkyView.of("panorama"))
        assertNull(SkyView.of("camera"))
    }

    @Test
    fun theOpeningsBearing() {
        // A picked peak wins, at the fix or elsewhere, over a heading.
        assertEquals(347.0, HorizonPlace.openingBearing(347.0, atFix = true, headingDeg = 170.0))
        assertEquals(12.5, HorizonPlace.openingBearing(372.5, atFix = false, headingDeg = null))
        // At the fix with a heading: the heading.
        assertEquals(170.0, HorizonPlace.openingBearing(null, atFix = true, headingDeg = 170.0))
        assertEquals(350.0, HorizonPlace.openingBearing(null, atFix = true, headingDeg = -10.0))
        // Neither: north; a heading away from the fix is not the view's direction.
        assertEquals(0.0, HorizonPlace.openingBearing(null, atFix = true, headingDeg = null))
        assertEquals(0.0, HorizonPlace.openingBearing(null, atFix = false, headingDeg = 170.0))
        // The pick's bearing from its key.
        assertEquals(347.0, HorizonPlace.bearingOfKey("Mount Rainier@3470")!!, 1e-9)
        assertEquals(0.5, HorizonPlace.bearingOfKey("A@B@5")!!, 1e-9)
        assertNull(HorizonPlace.bearingOfKey(null))
        assertNull(HorizonPlace.bearingOfKey("no bearing"))
    }

    // T344: the List view, the switch's fourth segment, keeps the place and a pick between the sky views as they do, opens
    // at the map's selection from the map, and "Map" lets go.
    @Test
    fun theListIsASkyViewLikeTheOthers() {
        assertEquals(SkyView.LIST, SkyView.of("list"))
        assertEquals(SwitchAction.OPEN_AT_SELECTION, HorizonPlace.switchAction(SkyView.MAP, SkyView.LIST))
        assertEquals(SkyState(SkyView.LIST, summit, null), HorizonPlace.switched(SkyState(SkyView.MAP, null, null), SkyView.LIST, summit))
        for (v in listOf(SkyView.HORIZON, SkyView.PANORAMA)) {
            assertEquals(SwitchAction.KEEP_PLACE, HorizonPlace.switchAction(v, SkyView.LIST))
            assertEquals(SwitchAction.KEEP_PLACE, HorizonPlace.switchAction(SkyView.LIST, v))
            val s = SkyState(v, summit, "Mount Rainier@3470")
            assertEquals(s.copy(view = SkyView.LIST), HorizonPlace.switched(s, SkyView.LIST, null))
        }
        assertEquals(SwitchAction.CLOSE, HorizonPlace.switchAction(SkyView.LIST, SkyView.MAP))
        assertEquals(SwitchAction.NONE, HorizonPlace.switchAction(SkyView.LIST, SkyView.LIST))
    }
    // end T344
}
