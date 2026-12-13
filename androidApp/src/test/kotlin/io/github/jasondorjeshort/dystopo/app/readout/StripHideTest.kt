package io.github.jasondorjeshort.dystopo.app.readout

import io.github.jasondorjeshort.dystopo.model.Activity
import io.github.jasondorjeshort.dystopo.model.ActivityProfile
import io.github.jasondorjeshort.dystopo.readout.ReadoutEstimator
import io.github.jasondorjeshort.dystopo.readout.ReadoutOptions
import io.github.jasondorjeshort.dystopo.store.LocationFix
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * T485: the readout bar steps aside while a route card is open and the phone is not moving ([StripHide]), and the moving
 * test it reads is the estimator's still-or-moving decision ([ReadoutEstimator.isMoving], the speed's dash's hysteresis).
 */
class StripHideTest {
    @Test
    fun hiddenOnlyWithACardOpenAndThePhoneAtRest() {
        assertEquals(StripLayout.ROUTE_PLANNING, StripHide.reason(routeCardOpen = true, moving = false))
        assertNull(StripHide.reason(routeCardOpen = true, moving = true))
        assertNull(StripHide.reason(routeCardOpen = false, moving = false))
        assertNull(StripHide.reason(routeCardOpen = false, moving = true))
    }

    private fun fixes(e: ReadoutEstimator, from: Long, n: Int, speed: Double, lat0: Double): Long {
        var t = from
        repeat(n) { i ->
            val lat = lat0 + i * speed / 111_320.0
            e.onFix(LocationFix(lat, -121.7366, 1650.0, t, accuracyM = 5.0, speedMps = speed, courseDeg = 0.0))
            t += 1000
        }
        return t
    }

    @Test
    fun movingFollowsTheStillRulesHysteresisOnFoot() {
        val a = Activity.FOOT
        val e = ReadoutEstimator(ActivityProfile.of(a), ReadoutOptions.defaults(a))
        var t = fixes(e, 1_000_000L, 6, 0.0, 46.7864)
        assertFalse(e.isMoving, "at rest")
        t = fixes(e, t, 6, 0.4, 46.7864) // between stop (0.3) and go (0.5): still from rest
        assertFalse(e.isMoving, "0.4 m/s from rest")
        t = fixes(e, t, 6, 1.4, 46.7865) // a walk
        assertTrue(e.isMoving, "walking")
        t = fixes(e, t, 6, 0.4, 46.7866) // between the two: moving holds
        assertTrue(e.isMoving, "0.4 m/s while moving")
        fixes(e, t, 6, 0.0, 46.7867)
        assertFalse(e.isMoving, "stopped again")
    }
}
