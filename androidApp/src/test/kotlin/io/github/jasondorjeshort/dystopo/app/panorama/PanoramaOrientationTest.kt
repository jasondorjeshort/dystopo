package io.github.jasondorjeshort.dystopo.app.panorama

import android.content.pm.ActivityInfo
import kotlin.test.Test
import kotlin.test.assertEquals

/** T426: the Panorama's orientation request and what leaving it puts back. */
class PanoramaOrientationTest {
    @Test
    fun followsTheSensorWhateverTheLock() {
        // The sensor's orientation: wide held sideways (either way), upright held upright; the rotation lock not consulted.
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_SENSOR, PanoramaOrientation.WIDE)
    }

    @Test
    fun leavingPutsBackTheRequestBefore() {
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED, PanoramaOrientation.restoreTo(ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED))
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT, PanoramaOrientation.restoreTo(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT))
        // A request left wide (a re-entry before the dispose ran) goes back to the system's choice, never stays wide.
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED, PanoramaOrientation.restoreTo(PanoramaOrientation.WIDE))
    }
}
