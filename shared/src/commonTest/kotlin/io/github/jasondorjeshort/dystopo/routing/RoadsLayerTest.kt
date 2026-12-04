package io.github.jasondorjeshort.dystopo.routing

import io.github.jasondorjeshort.dystopo.areas.AreaOfInterest
import io.github.jasondorjeshort.dystopo.areas.AreaPoint
import io.github.jasondorjeshort.dystopo.areas.AreaShape
import io.github.jasondorjeshort.dystopo.boundaries.Countries
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** T434 (ADR 0073, the roads rows): the countries an area touches, the rows' areas, B's fingerprint and its status. */
class RoadsLayerTest {
    private fun ring(vararg p: Pair<Double, Double>) = p.map { (lat, lon) -> AreaPoint(lat, lon) }
    private fun polygon(vararg p: Pair<Double, Double>) = AreaOfInterest(AreaShape.Polygon(listOf(ring(*p))), 8, 14)
    private fun codes(a: AreaOfInterest) = RoadsLayer.countriesTouching(a, Countries.all).map { it.code }

    @Test
    fun aRainierAreaTouchesTheUnitedStatesAlone() {
        val paradise = polygon(46.781 to -121.752, 46.781 to -121.718, 46.797 to -121.718, 46.797 to -121.752)
        assertEquals(listOf("USA"), codes(paradise))
    }

    @Test
    fun anAreaAcrossTheBorderAtGlacierAndWatertonTouchesBoth() {
        val glacier = polygon(48.7 to -114.2, 48.7 to -113.6, 49.2 to -113.6, 49.2 to -114.2)
        assertEquals(setOf("USA", "CAN"), codes(glacier).toSet())
    }

    @Test
    fun aDiscWithItsBufferReachesTheNeighbourAtMontBlanc() {
        // Chamonix side of Mont Blanc: a point in France whose 20 km disc crosses into Italy and Switzerland.
        val disc = AreaOfInterest(AreaShape.Corridor(listOf(AreaPoint(45.92, 6.87)), 20_000.0), 8, 14)
        val c = codes(disc).toSet()
        assertTrue("FRA" in c && "ITA" in c && "CHE" in c, "touches $c")
        // The same point with a small buffer stays in France.
        assertEquals(listOf("FRA"), codes(AreaOfInterest(AreaShape.Corridor(listOf(AreaPoint(45.92, 6.87)), 50.0), 8, 14)))
    }

    @Test
    fun anAreaHoldingASmallCountryWholeTouchesIt() {
        // A box around Liechtenstein and beyond: no point of the box is inside it; its vertices are inside the box.
        val box = AreaOfInterest(AreaShape.Box(9.3, 46.9, 9.8, 47.4), 8, 14)
        assertTrue("LIE" in codes(box), "touches ${codes(box)}")
    }

    @Test
    fun theRoadsRowIsTheCountryAtZoomSevenAloneAndStable() {
        val us = Countries.byCode("USA")!!
        val a = assertNotNull(RoadsLayer.roadsArea(us))
        assertEquals(7, a.minZoom)
        assertEquals(7, a.maxZoom)
        assertTrue(RoadsLayer.roadsOnly(a))
        assertEquals(us.name, a.name)
        assertEquals(a.id, RoadsLayer.roadsArea(us)!!.id, "the same row for the same country")
        assertFalse(RoadsLayer.roadsOnly(a.withZooms(8, 13)))
        assertNull(RoadsLayer.roadsArea(Countries.byCode("ATA")!!), "no area holds Antarctica")
        val (tiles, bytes) = RoadsLayer.estimate(a)
        // The contiguous states alone are 264 tiles at z7 (ADR 0073); Alaska and Hawaii add the rest (331 on 2026-12-03), no margin.
        assertTrue(tiles in 264..400, "$tiles tiles")
        assertTrue(bytes in 26_000_000L..45_000_000L, "$bytes bytes: one download within the public source's 50 MB (a part's 45 MB)")
    }

    @Test
    fun theFingerprintNamesTheTilesAndTheirVersions() {
        val a = RoadsLayer.fingerprint(listOf(3L, 1L, 2L), listOf("osm@1"))
        assertEquals(a, RoadsLayer.fingerprint(listOf(1L, 2L, 3L), listOf("osm@1")), "order does not count")
        assertNotEquals(a, RoadsLayer.fingerprint(listOf(1L, 2L), listOf("osm@1")), "a tile gone")
        assertNotEquals(a, RoadsLayer.fingerprint(listOf(1L, 2L, 3L), listOf("osm@2")), "a version moved")
        assertTrue(a.startsWith("roads:3:"))
    }

    @Test
    fun theStatusSaysWhatAGetWouldFetch() {
        val s = RoadsLayer.Status(RoadsLayer.MISSING, offers = listOf(RoadsLayer.Offer("USA", "United States of America", 300, 36_000_000L), RoadsLayer.Offer("CAN", "Canada", 400, 48_000_000L)))
        assertEquals(84_000_000L, s.getBytes)
        assertFalse(s.held)
        val j = s.json()
        assertEquals("missing", j["state"])
        assertEquals(84_000_000L, j["getBytes"])
        assertNull(RoadsLayer.Status(RoadsLayer.HELD).getBytes)
        assertTrue(RoadsLayer.Status(RoadsLayer.HELD).held)
        assertTrue(RoadsLayer.REFUSED == "roads_refused")
    }
}
