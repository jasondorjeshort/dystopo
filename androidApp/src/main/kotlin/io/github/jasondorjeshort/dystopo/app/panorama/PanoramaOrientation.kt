package io.github.jasondorjeshort.dystopo.app.panorama

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ActivityInfo
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import io.github.jasondorjeshort.dystopo.app.gnss.GnssUi
import io.github.jasondorjeshort.dystopo.horizon.PanoramaAim
import kotlinx.coroutines.delay
import androidx.compose.ui.platform.LocalContext

/**
 * T426: the Panorama always wide when held sideways. The owner, 2026-12-02: with auto-rotate off the Panorama should still
 * lay itself out with the screen's long side horizontal ("pano mode"). While the Panorama is on screen the activity asks
 * for [ActivityInfo.SCREEN_ORIENTATION_SENSOR]: the display follows the phone as held, whatever the rotation lock, so held
 * sideways (either way) the view is wide with its labels upright, and held upright it stays as it was (portrait). Chosen
 * over sensor landscape (wide even held upright), tried first on the emulator: held upright that drew the view on its
 * side to the user, and the heading sensor's direction (the top edge's level part plus the back's, `NavDevice`) then took
 * in the phone's side edge (about 45 degrees off), so Drag openings read 20 to 26 degrees off while the compass settled.
 * Leaving the Panorama (Map, Horizon, List, Back, closing) puts back the request the activity had before, so the rest of
 * the app keeps the system's rotation. No setting (ADR 0044: one practice asked for, nothing split).
 *
 * The activity handles orientation and size changes itself (`configChanges` in the manifest), so the change re-lays out
 * the Compose tree without recreating the activity; nothing of the view's state is lost. The lens and the compass follow
 * the display's rotation already: Follow's attitude goes through the display rotation (`PanoramaFollow.displayRotation`,
 * `PhoneAttitude.quatOf`) and the heading sensor uses it (`NavDevice`).
 */
object PanoramaOrientation {
    /** The request while the Panorama is up: the sensor's, the rotation lock not consulted. */
    const val WIDE = ActivityInfo.SCREEN_ORIENTATION_SENSOR

    /** The request the activity had before the Panorama asked for [WIDE] (null: not asking now). */
    @Volatile var previous: Int? = null
        private set

    /** The activity last held (for the debug route's reading). */
    @Volatile private var held: java.lang.ref.WeakReference<Activity>? = null

    /** Whether the Panorama holds the activity wide now (`GET /panorama` `orientation`). */
    val holding: Boolean get() = previous != null

    /** The request to put back on leaving: the one before, unless it was [WIDE] itself (then the system's choice). */
    fun restoreTo(before: Int): Int = if (before == WIDE) ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED else before

    /** A name for a requested orientation, for the debug route. */
    fun name(o: Int?): String? = when (o) {
        null -> null
        ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED -> "unspecified"
        ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE -> "sensorLandscape"
        ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE -> "landscape"
        ActivityInfo.SCREEN_ORIENTATION_PORTRAIT -> "portrait"
        ActivityInfo.SCREEN_ORIENTATION_USER -> "user"
        ActivityInfo.SCREEN_ORIENTATION_SENSOR -> "sensor"
        else -> o.toString()
    }

    /**
     * The request held while composed; put back on dispose. When the display turns while the view is open (the phone held
     * sideways), the opening's compass bearing is read again once the compass settled ([PanoramaUi.rotatedHeading]).
     */
    @Composable
    fun Hold() {
        val activity = LocalContext.current.findActivity() ?: return
        val orientation = LocalConfiguration.current.orientation
        val first = remember { intArrayOf(orientation) }
        LaunchedEffect(orientation) {
            if (orientation == first[0]) return@LaunchedEffect
            first[0] = orientation
            // The compass settles: at least ROTATED_SETTLE_MS, then until two readings 300 ms apart agree within 0.3 degrees
            // (at most 6 s; on the emulator the compass took about 4 s to come within a degree); the readings between the phone turning and the display following took in the wrong edge.
            delay(PanoramaUi.ROTATED_SETTLE_MS)
            var last = GnssUi.headingDeg()
            val until = android.os.SystemClock.elapsedRealtime() + 6_000
            while (android.os.SystemClock.elapsedRealtime() < until) {
                delay(300)
                val now = GnssUi.headingDeg()
                if (now != null && last != null && kotlin.math.abs(PanoramaAim.wrapDeg(now - last + 180.0) - 180.0) < 0.3) break
                last = now
            }
            GnssUi.headingDeg()?.let { PanoramaUi.rotatedHeading(it) }
        }
        DisposableEffect(activity) {
            val before = activity.requestedOrientation
            previous = before
            held = java.lang.ref.WeakReference(activity)
            activity.requestedOrientation = WIDE
            onDispose {
                activity.requestedOrientation = restoreTo(before)
                previous = null
            }
        }
    }

    /** The debug route's fields. */
    fun json(): Map<String, Any?> = held?.get().let { activity -> linkedMapOf(
        "holding" to holding,
        "requested" to name(activity?.requestedOrientation),
        "previous" to name(previous),
        "displayRotationDeg" to runCatching { @Suppress("DEPRECATION") activity!!.windowManager.defaultDisplay.rotation * 90 }.getOrNull(),
    ) }

    private tailrec fun Context.findActivity(): Activity? = when (this) {
        is Activity -> this
        is ContextWrapper -> baseContext.findActivity()
        else -> null
    }
}
