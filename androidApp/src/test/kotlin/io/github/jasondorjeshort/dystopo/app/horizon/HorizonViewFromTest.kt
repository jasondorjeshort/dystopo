package io.github.jasondorjeshort.dystopo.app.horizon

import io.github.jasondorjeshort.dystopo.app.gnss.Gnss
import io.github.jasondorjeshort.dystopo.dem.Peak
import io.github.jasondorjeshort.dystopo.dem.PeakView
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * T542: `POST /horizon?viewFrom=` and `select=` name a peak of the horizon the view stands on ([HorizonRoutes.candidate]),
 * the one `GET /horizon` lists, not of the horizon whose peaks were read last: back at the fix from a chosen place the
 * fix's peaks are the kept ones before the place's, and the place's may lack the peak the view lists.
 */
class HorizonViewFromTest {
    private fun peak(name: String, lat: Double, lon: Double) =
        PeakView(Peak(name, "peak", lat, lon, null), 1_000.0, 0.0, "N", 2_000.0, false, 5.0, true, 1.0, true)

    /** A horizon by identity only (its constructor reads Android's clock, which a unit test does not have). */
    private fun horizon(): Gnss.HorizonState {
        val f = Class.forName("sun.misc.Unsafe").getDeclaredField("theUnsafe").apply { isAccessible = true }.get(null)
        return f.javaClass.getMethod("allocateInstance", Class::class.java).invoke(f, Gnss.HorizonState::class.java) as Gnss.HorizonState
    }

    private fun peaksOf(h: Gnss.HorizonState, vararg p: PeakView) = HorizonData.Peaks(h, p.toList(), p.toList(), emptyList(), 1, null, 0)

    private fun hold(field: String, p: HorizonData.Peaks?) =
        HorizonData::class.java.getDeclaredField(field).apply { isAccessible = true }.set(HorizonData, p)

    @AfterTest
    fun clear() {
        hold("peaks", null)
        hold("before", null)
    }

    @Test
    fun thePeakIsLookedUpInTheHorizonTheViewStandsOn() {
        val fix = horizon()
        val place = horizon()
        hold("before", peaksOf(fix, peak("Mount Rainier", 46.8529, -121.7603), peak("Panorama Point", 46.8020, -121.7270)))
        hold("peaks", peaksOf(place, peak("Panorama Point", 46.8020, -121.7270)))
        assertEquals("Mount Rainier", HorizonRoutes.candidate("mount rainier", fix)?.peak?.name, "listed at the fix: found there")
        assertNull(HorizonRoutes.candidate("Mount Rainier", place), "not a candidate of the place's view")
        assertEquals("Panorama Point", HorizonRoutes.candidate("Panorama Point", place)?.peak?.name)
        assertNull(HorizonRoutes.candidate("Mount Rainier", null), "no horizon: none")
    }
}
