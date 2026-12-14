package io.github.jasondorjeshort.dystopo.app.camera

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat

/**
 * T497 (ADR 0083 item 7): the camera permission for the Panorama's backdrop and the QR scanner, one helper. A stored
 * "asked" flag tells a permission never asked from one refused for good (the system's rationale flag is false for both);
 * the state is read again whenever it matters (a tap, the screen's resume, `GET /panorama`).
 *
 * - [State.GRANTED]; [State.UNASKED] never asked; [State.DENIED] refused once (the system's dialog can be shown again);
 *   [State.BLOCKED] refused for good (the system shows no dialog; only its settings can grant it).
 */
object CameraPermission {
    /** The permission's state as `GET /panorama` `backdrop.permission` names it. */
    enum class State(val key: String) { GRANTED("granted"), DENIED("denied"), BLOCKED("blocked"), UNASKED("unasked") }

    // The words (ADR 0031: built and shown in the task's report; no other product named).
    /** The sentence before the system's dialog (the owner's item 7 answer, verbatim). */
    const val SENTENCE = "Dystopo uses the camera to show the view behind the names. The view stays on this phone unless you save or share a picture."
    const val CONTINUE = "Continue"
    const val NOT_NOW = "Not now"

    /** The line for a permission refused for good, with [OPEN_SETTINGS]. */
    const val BLOCKED_LINE = "Camera access is off for Dystopo. You can turn it on in the phone's settings."
    const val OPEN_SETTINGS = "Open settings"

    private const val PREFS = "camera"
    private const val KEY_ASKED = "asked"

    fun granted(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

    /** Whether the system's dialog has been asked for before (the stored flag). */
    fun asked(context: Context): Boolean = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_ASKED, false)

    fun markAsked(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_ASKED, true).apply()
    }

    /** The state now; [activity] reads the system's rationale flag (without one, a refusal reads as [State.DENIED]). */
    fun state(context: Context, activity: Activity?): State = when {
        granted(context) -> State.GRANTED
        !asked(context) -> State.UNASKED
        activity == null || ActivityCompat.shouldShowRequestPermissionRationale(activity, Manifest.permission.CAMERA) -> State.DENIED
        else -> State.BLOCKED
    }

    /** The system's settings page for this app (where a permission refused for good is turned on). */
    fun settingsIntent(context: Context): Intent =
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    /** The `adb` line that grants it on a test device (`GET /panorama` `backdrop.error` names it when blocked). */
    fun grantLine(context: Context): String = "adb shell pm grant ${context.packageName} ${Manifest.permission.CAMERA}"

    /**
     * The system's dialog as a call: marks the flag asked and shows it; [onResult] gets whether it was granted. Compose,
     * remembered by the caller's place in the tree.
     */
    @Composable
    fun rememberAsk(context: Context, onResult: (Boolean) -> Unit): () -> Unit {
        val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission(), onResult)
        return {
            markAsked(context)
            launcher.launch(Manifest.permission.CAMERA)
        }
    }
}
