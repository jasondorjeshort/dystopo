package io.github.jasondorjeshort.dystopo.horizon

import io.github.jasondorjeshort.dystopo.dem.Horizon
import io.github.jasondorjeshort.dystopo.dem.ObserverGround
import io.github.jasondorjeshort.dystopo.dem.Peak
import io.github.jasondorjeshort.dystopo.dem.SummitRule
import io.github.jasondorjeshort.dystopo.dem.TerrainFixture
import io.github.jasondorjeshort.dystopo.dem.Viewshed
import io.github.jasondorjeshort.dystopo.geo.WebMercator
import kotlin.math.PI
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.sqrt
import kotlin.math.tan
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * T469 (finding 2026-11-29, Next 2's leftovers): the Panorama at a chosen point stands under T397's summit rule as the
 * Horizon view does ([LayeredSkyline.sweep] with a [SummitRule], over the Panorama's own read, `Viewshed.plan`), every
 * layer on one ground, and the observer's own feature is no peak in view, with T468's tie rule unchanged for the rest.
 * "View from here" passes the picked peak's tag (`HorizonPlace.pointOf`, `HorizonPlaceTest`).
 */
class PanoramaSummitTest {
    private val lat0 = 46.0
    private val lon0 = -121.0
    private val zoom = 14

    private fun latLon(f: TerrainFixture, east: Double, north: Double): Pair<Double, Double> {
        val (gx, gy) = f.at(zoom, east, north)
        return WebMercator.yToLat(gy / 256, zoom) to WebMercator.xToLon(gx / 256, zoom)
    }

    /** A cone 2,000 m high, its sides at 35 degrees, its apex on the centre of the z14 cell one cell east of the point. */
    private val cone: TerrainFixture = run {
        val mpp = WebMercator.metersPerPixel(lat0, zoom)
        val gx = WebMercator.lonToX(lon0, zoom) * 256
        val gy = WebMercator.latToY(lat0, zoom) * 256
        val ae = (floor(gx) + 1.5 - gx) * mpp
        val an = -(floor(gy) + 0.5 - gy) * mpp
        TerrainFixture(lat0, lon0) { e, n -> max(0.0, 2000.0 - tan(35 * PI / 180) * sqrt((e - ae) * (e - ae) + (n - an) * (n - an))) }
    }

    @Test
    fun thePanoramaAtAChosenPointStandsWhereTheHorizonViewStands() {
        val rangeM = 12_000.0
        // The Panorama's read (PanoramaData: the viewshed's plan) and the Horizon view's (Horizon.terrainAround at z14).
        val pano = Viewshed.terrain(Viewshed.plan(lat0, lon0, rangeM)) { cone.grid(it) }
        val horizonT = cone.terrain(Horizon.windowsTo(lat0, lon0, zoom, rangeM))
        val ranges = LayeredSkyline.ranges(rangeM)
        assertEquals(listOf(3_000.0, 10_000.0, 12_000.0), ranges)
        val point = HorizonPoint(lat0, lon0, "Cone", 2010.0)
        val rule = HorizonPlace.summitRule(point)
        val on = LayeredSkyline.sweep(pano, lat0, lon0, ranges, 1.0, Viewshed.EYE_HEIGHT_M, rule)
        val off = LayeredSkyline.sweep(pano, lat0, lon0, ranges, 1.0, Viewshed.EYE_HEIGHT_M)
        val horizon = Horizon.sweep(horizonT, lat0, lon0, rangeM = rangeM, observerHeightM = Viewshed.EYE_HEIGHT_M, summit = rule)
        // Every layer stands on the tag (within 50 m of the DEM top), as the Horizon view does at the same point.
        for (p in on.profiles) {
            assertEquals(ObserverGround.TAG, p.observer.chosenBy)
            assertEquals(2010.0, p.groundM, 1e-9)
            assertEquals(rule, p.summit)
        }
        assertEquals(ObserverGround.TAG, horizon.observer.chosenBy)
        assertTrue(kotlin.math.abs(on.outer.groundM - horizon.groundM) <= 2.0, "Panorama ${on.outer.groundM} against Horizon ${horizon.groundM}")
        // Off (the fix): the bilinear ground, metres under the top, as before T469.
        for (p in off.profiles) {
            assertEquals(ObserverGround.BILINEAR, p.observer.chosenBy)
            assertNull(p.summit)
            assertTrue(p.groundM < 1997.0, "bilinear ${p.groundM}")
        }
        // No tag: the local top, above the bilinear ground.
        val top = LayeredSkyline.sweep(pano, lat0, lon0, ranges, 1.0, Viewshed.EYE_HEIGHT_M, SummitRule(name = "Cone"))
        assertEquals(ObserverGround.LOCAL_TOP, top.outer.observer.chosenBy)
        assertTrue(top.outer.groundM > off.outer.groundM, "${top.outer.groundM} over ${off.outer.groundM}")
        assertTrue(top.profiles.all { it.groundM == top.outer.groundM }, "one ground for every layer")
    }

    /** SkylineTieTest's ridge: flat ground at 1000 m, a near summit (2000 m) 5 km north and a far one (2030 m) 400 m behind it. */
    private val ridge = TerrainFixture(lat0, lon0) { e, n ->
        maxOf(1000.0, 2000.0 - 0.6 * hypot(e, n - 5000.0), 2030.0 - 0.6 * hypot(e, n - 5400.0))
    }

    @Test
    fun theObserversOwnFeatureLeavesThePanoramaAndTheTieStands() {
        val rangeM = 30_000.0
        val t = ridge.terrain(Horizon.windowsTo(lat0, lon0, zoom, rangeM))
        val (oLat, oLon) = latLon(ridge, 0.0, 6.0)
        val (nLat, nLon) = latLon(ridge, 0.0, 5000.0)
        val (fLat, fLon) = latLon(ridge, 0.0, 5400.0)
        val peaks = listOf(
            Peak("Base Knoll", "peak", oLat, oLon, 1001.0), // the observer's own feature, 6 m off
            Peak("Near Summit", "peak", nLat, nLon, 2015.0),
            Peak("Far Summit", "peak", fLat, fLon, 2075.0),
        )
        fun views(rule: SummitRule?): List<io.github.jasondorjeshort.dystopo.dem.PeakView> =
            Viewshed.peaks(t, LayeredSkyline.sweep(t, lat0, lon0, LayeredSkyline.ranges(rangeM), 0.1, Viewshed.EYE_HEIGHT_M, rule).outer, peaks)
        val off = views(null)
        val on = views(HorizonPlace.summitRule(HorizonPoint(lat0, lon0, "Base Knoll"))) // no tag: flat ground, the same eye
        assertTrue(off.any { it.peak.name == "Base Knoll" }, "at the fix (no rule) the knoll is listed as before")
        assertEquals(listOf("Near Summit", "Far Summit"), on.map { it.peak.name }, "under the rule its own feature is not a peak in view")
        // T468's tie: the near summit keeps the ridge's mark, the far one is hidden, with the rule as without it.
        for (v in listOf(off, on)) {
            val near = v.single { it.peak.name == "Near Summit" }
            val far = v.single { it.peak.name == "Far Summit" }
            assertTrue(near.snapped && near.visible && near.skyline, "the near summit keeps the mark")
            assertFalse(far.visible || far.snapped, "the far summit is hidden")
        }
        assertEquals(off.single { it.peak.name == "Near Summit" }.markAngleDeg, on.single { it.peak.name == "Near Summit" }.markAngleDeg, 1e-9)
    }
}
