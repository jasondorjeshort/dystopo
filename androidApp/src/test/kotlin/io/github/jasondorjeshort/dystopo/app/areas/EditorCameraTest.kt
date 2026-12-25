package io.github.jasondorjeshort.dystopo.app.areas

import io.github.jasondorjeshort.dystopo.areas.AreaOfInterest
import io.github.jasondorjeshort.dystopo.areas.AreaPoint
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** T574: the editor opens on what the user saw, and the camera goes out until that shape's handles are in reach above the card. */
class EditorCameraTest {
    private val d = 2.625f
    private val phone = Pane(411 * d, 891 * d, d)
    private val top = 150 * d
    private val bottom = 130 * d
    private fun band(p: Pane) = viewBand(p.w, p.h, top, p.density)

    private fun open(now: EditorCamera, p: Pane = phone): Opening? =
        opening(now.corners(seenBand(p, top, bottom), p), now.zoom, now.bearing, p, band(p), 1.0) { now.corners(band(p), p) }

    private fun assertInReach(o: Opening, now: EditorCamera, p: Pane = phone) {
        val (l, t, r, b) = band(p)
        for (c in o.ring) {
            val (x, y) = (o.camera ?: now).toPx(c, p)
            assertTrue(x >= l - 0.5 && x <= r + 0.5 && y >= t - 0.5 && y <= b + 0.5, "$c at $x, $y outside ${band(p).toList()}")
        }
    }

    @Test
    fun aPointGoesToTheScreenAndBack() {
        for (bearing in listOf(0.0, 40.0, 270.0)) {
            val c = EditorCamera(46.853, -121.76, 11.0, bearing)
            val (x, y) = c.toPx(AreaPoint(46.9, -121.7), phone)
            val p = c.fromPx(x, y, phone)
            assertEquals(46.9, p.lat, 1e-9)
            assertEquals(-121.7, p.lon, 1e-9)
        }
        // East is at the top of a map turned to 90 degrees, and right of the middle on one with north up.
        assertTrue(EditorCamera(46.853, -121.76, 11.0, 90.0).toPx(AreaPoint(46.853, -121.7), phone).second < phone.h / 2 - 1)
        assertTrue(EditorCamera(46.853, -121.76, 11.0).toPx(AreaPoint(46.853, -121.7), phone).first > phone.w / 2 + 1)
    }

    @Test
    fun whatTheUserSawIsBetweenTheTopControlsAndTheBottomBar() {
        fun dp(topDp: Float, bottomDp: Float) = seenBand(phone, topDp * d, bottomDp * d).map { Math.round(it / d) }
        assertEquals(listOf(0, 150, 411, 761), dp(150f, 130f))
        assertEquals(listOf(0, 0, 411, 891), dp(0f, 0f))
        val open = dp(600f, 700f) // tall cards open at both ends give way
        assertTrue(open[3] - open[1] > 891 * 0.4, "$open")
    }

    @Test
    fun theShapeIsWhatTheUserSawAndItsHandlesAreInReach() {
        for (bearing in listOf(0.0, 40.0, 200.0)) for (zoom in listOf(5.0, 10.0, 11.0, 12.0, 15.5)) {
            val now = EditorCamera(46.853, -121.76, zoom, bearing)
            val o = assertNotNull(open(now))
            val saw = now.corners(floatArrayOf(0f, 150 * d, 411 * d, 761 * d), phone)
            o.ring.zip(saw).forEach { (a, b) -> assertEquals(b.lat, a.lat, 1e-9); assertEquals(b.lon, a.lon, 1e-9) }
            assertInReach(o, now)
            val c = assertNotNull(o.camera)
            assertEquals(bearing, c.bearing, "the map is not turned")
            assertEquals(zoom - 1.12, c.zoom, 0.01, "as little further out as shows it all")
        }
    }

    @Test
    fun aWindowOnItsSideOpensTheSame() {
        val side = Pane(891 * d, 411 * d, d)
        val now = EditorCamera(46.853, -121.76, 11.0)
        val o = assertNotNull(open(now, side))
        assertInReach(o, now, side)
        assertEquals(0.0, now.toPx(o.ring[0], side).first, 0.5)
        assertEquals(side.w.toDouble(), now.toPx(o.ring[2], side).first, 0.5)
    }

    @Test
    fun whereTheMapGoesNoFurtherOutTheLargestShapeThatFits() {
        val now = EditorCamera(20.0, 0.0, 1.5)
        val o = assertNotNull(open(now))
        assertInReach(o, now)
        val c = assertNotNull(o.camera)
        assertEquals(1.0, c.zoom, 1e-9)
        val (_, t, _, b) = band(phone)
        val ys = o.ring.map { c.toPx(it, phone).second }
        assertEquals((b - t).toDouble(), ys.max() - ys.min(), 1.0, "all the height there is")
        assertTrue(o.ring.all { it.lat <= AreaOfInterest.MAX_LAT && it.lat >= -AreaOfInterest.MAX_LAT })
        // Near the south edge at a wide zoom the camera cannot put the shape above the card: it stays, on the part in reach.
        val south = EditorCamera(-75.0, 0.0, 2.5)
        val s = assertNotNull(open(south))
        assertNull(s.camera)
        assertInReach(s, south)
    }

    @Test
    fun theCameraNeverGoesCloserForAViewAndDoesForACircle() {
        val now = EditorCamera(46.853, -121.76, 11.0)
        val small = now.corners(floatArrayOf(150 * d, 200 * d, 260 * d, 300 * d), phone)
        assertEquals(11.0, cameraFor(small, 0.0, phone, band(phone), 1.0, 11.0).zoom)
        assertTrue(cameraFor(small, 0.0, phone, band(phone), 1.0, 16.0).zoom > 12.0)
        // A country too wide for the screen: as far out as the map goes, never a world shorter than the screen.
        val wide = listOf(AreaPoint(41.0, -170.0), AreaPoint(41.0, 170.0), AreaPoint(81.0, 170.0), AreaPoint(81.0, -170.0))
        assertEquals(1.0, cameraFor(wide, 0.0, phone, band(phone), 1.0, 16.0).zoom)
        val tablet = Pane(800 * d, 1280 * d, d)
        assertEquals(1.32, cameraFor(wide, 0.0, tablet, band(tablet), 1.0, 16.0).zoom, 0.01)
    }

    @Test
    fun aViewAcrossThe180thMeridianIsRefused() = assertNull(open(EditorCamera(-17.0, 179.95, 9.0)))
}
