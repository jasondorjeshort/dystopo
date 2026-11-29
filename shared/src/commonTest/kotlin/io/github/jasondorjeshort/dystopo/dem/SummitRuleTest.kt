package io.github.jasondorjeshort.dystopo.dem

import io.github.jasondorjeshort.dystopo.geo.WebMercator
import io.github.jasondorjeshort.dystopo.horizon.HorizonPlace
import io.github.jasondorjeshort.dystopo.horizon.HorizonPoint
import kotlin.math.PI
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.sqrt
import kotlin.math.tan
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * T397: the summit rule ([SummitRule], [Horizon.observerGround]): a chosen viewpoint one cell off a summit stands on its
 * top, a point on a slope keeps its ground, a tag near the DEM is stood on, and the observer's own feature is no peak in
 * view. The rule is opt-in: the existing tests, unchanged, are the proof that the default is off.
 */
class SummitRuleTest {
    private val zoom = 14
    private val lat0 = 46.0
    private val lon0 = -121.0
    private val mpp = WebMercator.metersPerPixel(lat0, zoom)

    /** Metres east and north of the fixture's point to the centre of the z14 cell one cell east of the point's own cell. */
    private val apex: Pair<Double, Double> = run {
        val gx = WebMercator.lonToX(lon0, zoom) * 256
        val gy = WebMercator.latToY(lat0, zoom) * 256
        (floor(gx) + 1.5 - gx) * mpp to -(floor(gy) + 0.5 - gy) * mpp
    }

    /** A cone 2,000 m high, its sides at 35 degrees, its apex on a cell centre about one cell east of the point. */
    private val cone = TerrainFixture(lat0, lon0) { e, n ->
        val de = e - apex.first
        val dn = n - apex.second
        max(0.0, 2000.0 - tan(35 * PI / 180) * sqrt(de * de + dn * dn))
    }

    /** A uniform slope of 30 degrees rising toward the east. */
    private val slope = TerrainFixture(lat0, lon0) { e, _ -> 1000.0 + tan(30 * PI / 180) * e }

    private fun terrain(f: TerrainFixture) = f.terrain(listOf(f.window(zoom, 300) to Double.POSITIVE_INFINITY))

    /** Lat, lon of a point [east], [north] metres from the fixture's point. */
    private fun latLon(east: Double, north: Double): Pair<Double, Double> {
        val z = 20
        val m = WebMercator.metersPerPixel(lat0, z)
        val x = WebMercator.lonToX(lon0, z) * 256 + east / m
        val y = WebMercator.latToY(lat0, z) * 256 - north / m
        return WebMercator.yToLat(y / 256, z) to WebMercator.xToLon(x / 256, z)
    }

    @Test
    fun aPointOneCellOffAConeStandsOnItsTop() {
        val t = terrain(cone)
        val off = Horizon.sweep(t, lat0, lon0, rangeM = 1500.0, observerHeightM = Horizon.EYE_HEIGHT_M)
        val on = Horizon.sweep(t, lat0, lon0, rangeM = 1500.0, observerHeightM = Horizon.EYE_HEIGHT_M, summit = SummitRule())
        // Off: the bilinear ground, metres under the top, and the cone's side a step away rising above the eye.
        assertEquals(ObserverGround.BILINEAR, off.observer.chosenBy)
        assertTrue(off.groundM < 1997.0, "bilinear ${off.groundM}")
        assertTrue(off.bearingsRisingWithin(2 * mpp) > 0, "the baseline sees the slope rise a step away")
        assertNull(off.summit)
        // On: the top, its position unchanged, and no bearing's highest ground within two cells stands above level.
        assertEquals(ObserverGround.LOCAL_TOP, on.observer.chosenBy)
        assertEquals(2000.0, on.groundM, 0.01)
        assertEquals(off.groundM, on.observer.bilinearM, 1e-9)
        assertEquals(lat0, on.lat)
        assertEquals(lon0, on.lon)
        assertEquals(0, on.bearingsRisingWithin(2 * mpp))
        for (i in 0 until on.size) if (on.distanceM[i] <= 2 * mpp) assertTrue(on.angleDeg[i] <= 0.0, "bearing $i: ${on.angleDeg[i]} at ${on.distanceM[i]} m")
        assertTrue(on.observer.topDistanceM!! in 0.5 * mpp..1.6 * mpp, "top ${on.observer.topDistanceM} m away")
    }

    @Test
    fun aPointOnAUniformSlopeKeepsItsGround() {
        val t = terrain(slope)
        val off = Horizon.sweep(t, lat0, lon0, rangeM = 1000.0)
        val on = Horizon.sweep(t, lat0, lon0, rangeM = 1000.0, summit = SummitRule())
        assertEquals(ObserverGround.BILINEAR, on.observer.chosenBy)
        assertNull(on.observer.topM, "the disc's highest cell has higher ground beyond it: no local top")
        assertEquals(off.groundM, on.groundM, 1.0)
        assertEquals(1000.0, on.groundM, 1.0)
        // A tag passed on a slope is still stood on only when within 50 m of the DEM.
        assertEquals(1000.0, Horizon.observerGround(t, lat0, lon0, SummitRule(tagM = 1100.0)).groundM, 1.0)
    }

    @Test
    fun aTagNearTheDemIsStoodOnAndAFarOneIsNot() {
        val t = terrain(cone)
        val tagged = Horizon.observerGround(t, lat0, lon0, SummitRule(tagM = 2012.0, name = "Cone"))
        assertEquals(ObserverGround.TAG, tagged.chosenBy)
        assertEquals(2012.0, tagged.groundM, 1e-9)
        assertEquals(2000.0, tagged.topM!!, 0.01)
        val far = Horizon.observerGround(t, lat0, lon0, SummitRule(tagM = 2080.0))
        assertEquals(ObserverGround.LOCAL_TOP, far.chosenBy)
        assertEquals(2000.0, far.groundM, 0.01)
        // A tag under the DEM never lowers the ground.
        val low = Horizon.observerGround(t, lat0, lon0, SummitRule(tagM = 1980.0))
        assertEquals(2000.0, low.groundM, 0.01)
        // Off: the bilinear value whatever the tag would have said.
        assertEquals(ObserverGround.BILINEAR, Horizon.observerGround(t, lat0, lon0, null).chosenBy)
    }

    @Test
    fun theObserversOwnFeatureIsNoPeakInView() {
        val t = terrain(cone)
        val (aLat, aLon) = latLon(apex.first, apex.second)
        val (nLat, nLon) = latLon(0.0, 150.0)
        val (fLat, fLon) = latLon(0.0, -900.0)
        val peaks = listOf(
            Peak("Cone", "peak", aLat, aLon, 2000.0), // its own feature, one cell off
            Peak("Cone", "peak", nLat, nLon, null), // the same name 150 m away: still its own
            Peak("Shoulder", "peak", nLat, nLon, null), // another name there: listed
            Peak("Far Knob", "peak", fLat, fLon, null),
        )
        val off = Horizon.sweep(t, lat0, lon0, rangeM = 1500.0, observerHeightM = Horizon.EYE_HEIGHT_M)
        val on = Horizon.sweep(t, lat0, lon0, rangeM = 1500.0, observerHeightM = Horizon.EYE_HEIGHT_M, summit = SummitRule(name = "Cone"))
        assertEquals(listOf("Cone", "Cone", "Shoulder", "Far Knob").sorted(), Viewshed.peaks(t, off, peaks).map { it.peak.name }.sorted())
        assertEquals(listOf("Shoulder", "Far Knob"), Viewshed.peaks(t, on, peaks).map { it.peak.name })
        // Unnamed rule: anything within two fine cells is its own.
        assertEquals(listOf("Cone", "Shoulder", "Far Knob"), Viewshed.peaks(t, Horizon.sweep(t, lat0, lon0, rangeM = 1500.0, summit = SummitRule()), peaks).map { it.peak.name })
    }

    @Test
    fun theViewshedStandsOnTheTopAndSeesMoreOfIt() {
        val plan = Viewshed.plan(lat0, lon0, 2000.0)
        val t = Viewshed.terrain(plan) { cone.grid(it) }
        val off = Viewshed.compute(t, plan)
        val on = Viewshed.compute(t, plan, summit = SummitRule())
        assertEquals(ObserverGround.BILINEAR, off.observer.chosenBy)
        assertEquals(ObserverGround.LOCAL_TOP, on.observer.chosenBy)
        assertTrue(on.groundM > off.groundM, "${on.groundM} over ${off.groundM}")
        assertEquals(on.groundM, on.horizon.groundM)
        assertEquals(0, on.nearRingBearings)
        assertTrue(on.seenWithinPct(300.0) > off.seenWithinPct(300.0), "seen ${on.seenWithinPct(300.0)} % against ${off.seenWithinPct(300.0)} %")
        assertEquals("localTop", (on.json()["observer"] as Map<*, *>)["chosenBy"])
    }

    @Test
    fun aChosenPointCarriesTheRuleAndTheFixDoesNot() {
        assertNull(HorizonPlace.summitRule(null))
        assertEquals(SummitRule(null, null), HorizonPlace.summitRule(HorizonPoint(46.85, -121.76)))
        assertEquals(SummitRule(4392.0, "Columbia Crest"), HorizonPlace.summitRule(HorizonPoint(46.8529, -121.7604, "Columbia Crest", 4392.0)))
    }
}
