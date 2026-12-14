package io.github.jasondorjeshort.dystopo.app.camera

import android.content.Context
import android.util.Log
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.UseCase
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner

/**
 * T497 (ADR 0083 decision 2): the app's one camera owner, used by the Panorama's backdrop ([CameraBackdrop]) and the QR
 * scanner (`share/QrScanner.kt`). Each binds and unbinds its own use cases through it and never all of them (no
 * `unbindAll()`), so one cannot take the other's away. Main thread throughout, as CameraX asks.
 */
object CameraOwner {
    private const val TAG = "Dystopo"

    /** The provider once it is ready (null before the first [bind]). */
    @Volatile var provider: ProcessCameraProvider? = null
        private set

    /**
     * Binds [useCases] to [owner]'s lifecycle on the first camera [selectors] names that the phone has (main thread); then
     * [onBound] with the camera, or [onError] with why not.
     */
    fun bind(
        context: Context, owner: LifecycleOwner, selectors: List<CameraSelector>, vararg useCases: UseCase,
        onBound: (Camera, CameraSelector) -> Unit, onError: (String) -> Unit,
    ) {
        val future = ProcessCameraProvider.getInstance(context)
        future.addListener({
            try {
                val p = future.get()
                provider = p
                val selector = selectors.firstOrNull { p.hasCamera(it) } ?: return@addListener onError("no camera")
                onBound(p.bindToLifecycle(owner, selector, *useCases), selector)
            } catch (e: Exception) {
                Log.w(TAG, "camera bind failed", e)
                onError(e.message ?: e.javaClass.simpleName)
            }
        }, ContextCompat.getMainExecutor(context))
    }

    /** Unbinds [useCases] alone (main thread); the other owner's stay bound. */
    fun unbind(vararg useCases: UseCase) {
        val p = provider ?: return
        runCatching { p.unbind(*useCases) }.onFailure { Log.w(TAG, "camera unbind failed", it) }
    }

    /** Whether [useCase] is bound now, as the provider says (never a flag of ours; main thread). */
    fun isBound(useCase: UseCase?): Boolean = useCase != null && provider?.isBound(useCase) == true
}
