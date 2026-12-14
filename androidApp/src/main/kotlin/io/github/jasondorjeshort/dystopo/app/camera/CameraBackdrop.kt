package io.github.jasondorjeshort.dystopo.app.camera

import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.TotalCaptureResult
import android.os.Handler
import android.os.Looper
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.camera2.interop.Camera2Interop
import androidx.camera.core.CameraSelector
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.viewinterop.AndroidView
import io.github.jasondorjeshort.dystopo.app.AppSettings
import io.github.jasondorjeshort.dystopo.app.objectStateOf
import io.github.jasondorjeshort.dystopo.horizon.CameraLens
import java.util.concurrent.atomic.AtomicLong

/**
 * T497 (ADR 0083 pass 1): the Panorama's backdrop, the binder and its state. The main camera's preview at zoom 1, on a
 * stream of the sensor's own aspect, fitted whole in the plot's box ([PreviewView]'s fit, black where the shapes differ),
 * bound through [CameraOwner] only while the screen asks ([CameraBackdropView]'s `live`: following, the backdrop on,
 * the Panorama the top view, the activity started). A frame counter rides on the session ([frames]); [stream] and the
 * bound camera's [characteristics] give the field of view ([fov], [CameraLens]). Debug: a still in place of the camera
 * ([still], `POST /panorama?backdrop=<file>`), drawn by the same fit. The freeze holds the frame shown ([hold]).
 *
 * The one experimental opt-in (`Camera2CameraInfo` for the bound camera's id, `Camera2Interop` for the frame counter)
 * stays in this file, on two helpers (`countFrames`, `cameraIdOf`; ADR 0083 decision 2).
 */
object CameraBackdrop {
    /** The per-device value (`AppSettings.PANORAMA_CAMERA`: off by default, remembered, not synced), as Compose state. */
    private var onState by objectStateOf<Boolean?>(null)
    var on: Boolean
        get() = onState ?: AppSettings.PANORAMA_CAMERA.value
        set(v) {
            if (v != AppSettings.PANORAMA_CAMERA.value) AppSettings.set(AppSettings.PANORAMA_CAMERA, v)
            onState = v
        }

    /** A still in place of the camera (debug): its picture, the angle across its width (degrees) and its file. */
    class Still(val bitmap: ImageBitmap, val acrossDeg: Double, val file: String)

    var still by objectStateOf<Still?>(null)

    /** `backdropFov=` on the live camera: the angle across the stream's width (sensor orientation), the source `override`. */
    var overrideAcrossDeg by objectStateOf<Double?>(null)

    /** The live stream's size (the sensor's orientation) and its turn to the display, once bound. */
    data class Stream(val width: Int, val height: Int, val rotationDeg: Int)

    var stream by objectStateOf<Stream?>(null)
    var characteristics by objectStateOf<CameraCharacteristicsReader.Read?>(null)

    @Volatile var cameraId: String? = null
        private set
    val frames = AtomicLong()
    @Volatile var error: String? = null
    @Volatile var binds = 0
        private set
    @Volatile var unbinds = 0
        private set

    /** The backdrop's use case while it exists (its `bound` is the provider's [CameraOwner.isBound]). */
    @Volatile var preview: Preview? = null
        private set

    /** Whether a frame is held (the freeze), and the frame (null for the still: it holds itself). */
    var frozen by objectStateOf(false)
        private set
    var frozenFrame by objectStateOf<ImageBitmap?>(null)
        private set

    private var view: PreviewView? = null
    private val main by lazy { Handler(Looper.getMainLooper()) }

    /** Holds the frame shown now, or lets it go (main thread). */
    fun hold(on: Boolean) {
        frozenFrame = if (on && still == null) runCatching { view?.bitmap?.asImageBitmap() }.getOrNull() else null
        frozen = on
    }

    /** The size the image shows at on the display (px of its own), or null with no stream and no still. */
    fun shown(): Pair<Int, Int>? = still?.let { it.bitmap.width to it.bitmap.height }
        ?: stream?.let { CameraLens.shown(it.width, it.height, it.rotationDeg) }

    /** The image's field of view as shown (across the display's width, then down), or null. */
    fun fov(): CameraLens.Fov? {
        still?.let { s ->
            val (w, h) = s.bitmap.width to s.bitmap.height
            return CameraLens.Fov(s.acrossDeg, CameraLens.angleFor(h.toDouble(), w.toDouble(), s.acrossDeg), CameraLens.Source.OVERRIDE)
        }
        val s = stream ?: return null
        val f = CameraLens.fov(s.width, s.height, characteristics?.lens, overrideAcrossDeg)
        return if (CameraLens.turned(s.rotationDeg)) f.turned() else f
    }

    /** The sensor's own field of view as shown (its whole active array), or null. */
    fun sensorFov(): CameraLens.Fov? {
        val s = stream ?: return null
        val f = CameraLens.sensorFov(characteristics?.lens) ?: return null
        return if (CameraLens.turned(s.rotationDeg)) f.turned() else f
    }

    /** The image fitted in a box [boxW] by [boxH] px, or null. */
    fun image(boxW: Double, boxH: Double): CameraLens.Rect? =
        shown()?.takeIf { boxW > 0 && boxH > 0 }?.let { (w, h) -> CameraLens.fit(boxW, boxH, w.toDouble(), h.toDouble()) }

    /** The drawing's field of view across a box [boxW] by [boxH] px: the lens is the image's. */
    fun boxFovDeg(boxW: Double, boxH: Double): Double? {
        val img = image(boxW, boxH) ?: return null
        val f = fov() ?: return null
        return CameraLens.boxFovDeg(boxW, img, f.acrossDeg)
    }

    internal val counter = object : CameraCaptureSession.CaptureCallback() {
        override fun onCaptureCompleted(session: CameraCaptureSession, request: CaptureRequest, result: TotalCaptureResult) {
            if (frames.incrementAndGet() == 1L || stream == null) main.post { readStream() }
        }
    }

    private fun readStream() {
        val p = preview ?: return
        p.resolutionInfo?.let { r -> Stream(r.resolution.width, r.resolution.height, r.rotationDegrees).takeIf { it != stream }?.let { stream = it } }
    }

    /** The display's rotation as the constant CameraX takes (lint: one of the four `Surface.ROTATION_*`). */
private fun surfaceRotation(rotation: Int): Int = when (rotation) {
    android.view.Surface.ROTATION_90 -> android.view.Surface.ROTATION_90
    android.view.Surface.ROTATION_180 -> android.view.Surface.ROTATION_180
    android.view.Surface.ROTATION_270 -> android.view.Surface.ROTATION_270
    else -> android.view.Surface.ROTATION_0
}

/** The frame counter on the Preview's session (Camera2 interop, experimental: the opt-in stays in these two helpers). */
@androidx.annotation.OptIn(markerClass = [androidx.camera.camera2.interop.ExperimentalCamera2Interop::class])
private fun countFrames(builder: Preview.Builder) {
    Camera2Interop.Extender(builder).setSessionCaptureCallback(CameraBackdrop.counter)
}

/** The bound camera's Camera2 id (null if it cannot be read). */
@androidx.annotation.OptIn(markerClass = [androidx.camera.camera2.interop.ExperimentalCamera2Interop::class])
private fun cameraIdOf(camera: androidx.camera.core.Camera): String? =
    runCatching { Camera2CameraInfo.from(camera.cameraInfo).cameraId }.getOrNull()

/**
     * The backdrop under the Panorama's drawing, the size of the plot's box: black, the still or the live preview fitted
     * whole in it, and the held frame over them while frozen. [live] binds the camera (the screen's rule, ADR 0071), and the
     * display's rotation rebinds it so the preview turns with the display.
     */
    @Composable
    fun CameraBackdropView(live: Boolean, modifier: Modifier = Modifier) {
        val context = LocalContext.current
        val owner = LocalLifecycleOwner.current
        @Suppress("UNUSED_VARIABLE") val config = LocalConfiguration.current // a turn of the display recomposes
        val rotation = LocalView.current.display?.rotation ?: 0
        val s = still
        Box(modifier.background(Color.Black).testTag("panoramaBackdrop")) {
            if (s != null) {
                Image(s.bitmap, null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
            } else {
                val pv = remember {
                    PreviewView(context).apply {
                        scaleType = PreviewView.ScaleType.FIT_CENTER // the whole frame, not cropped (ADR 0083 item 2)
                        implementationMode = PreviewView.ImplementationMode.COMPATIBLE // a TextureView: under the Compose canvas
                        setBackgroundColor(android.graphics.Color.BLACK)
                    }
                }
                AndroidView(factory = { pv }, modifier = Modifier.fillMaxSize())
                DisposableEffect(live, rotation, owner) {
                    view = pv
                    if (!live) return@DisposableEffect onDispose { if (view === pv) view = null }
                    // The stream of the sensor's own aspect: 16:9 for a sensor that wide, else 4:3.
                    val wide = CameraCharacteristicsReader.firstBack(context)?.let { CameraCharacteristicsReader.read(context, it) }?.lens
                        ?.let { l -> (l.activeW ?: 0).toDouble() / (l.activeH ?: 1).coerceAtLeast(1) >= 1.6 } == true
                    val builder = Preview.Builder().setTargetRotation(surfaceRotation(rotation)).setResolutionSelector(
                        ResolutionSelector.Builder().setAspectRatioStrategy(
                            if (wide) AspectRatioStrategy.RATIO_16_9_FALLBACK_AUTO_STRATEGY else AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY,
                        ).build(),
                    )
                    countFrames(builder)
                    val p = builder.build().also { it.surfaceProvider = pv.surfaceProvider }
                    preview = p
                    stream = null
                    CameraOwner.bind(context, owner, listOf(CameraSelector.DEFAULT_BACK_CAMERA), p, onBound = { camera, _ ->
                        if (preview !== p) return@bind
                        binds++
                        error = null
                        val id = cameraIdOf(camera)
                        cameraId = id
                        characteristics = id?.let { CameraCharacteristicsReader.read(context, it) }
                        readStream()
                    }, onError = { e -> if (preview === p) error = e })
                    onDispose {
                        CameraOwner.unbind(p)
                        unbinds++
                        if (preview === p) preview = null
                        if (view === pv) view = null
                    }
                }
            }
            frozenFrame?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds) }
        }
    }

    private fun r2(v: Double) = Math.round(v * 100) / 100.0

    /**
     * `GET /panorama` `backdrop` (main thread): the per-device value, the permission, `bound` from the provider, the camera,
     * the frames, the freeze, the stream, the box ([viewPx]: the plot in the Compose root, px) and the image's fitted
     * rectangle in it, each with its centre, the fields of view and their source, and why the backdrop is absent.
     */
    fun json(permission: String, showing: Boolean, viewPx: List<Int>?, filter: Map<String, Any?>, why: String?): Map<String, Any?> {
        fun rect(l: Double, t: Double, r: Double, b: Double) = linkedMapOf(
            "rectPx" to listOf(l, t, r, b).map { Math.round(it) }, "centrePx" to listOf(r2((l + r) / 2), r2((t + b) / 2)),
        )
        val box = viewPx?.takeIf { it.size == 4 }
        val img = box?.let { image((it[2] - it[0]).toDouble(), (it[3] - it[1]).toDouble()) }
        val f = fov()
        val sensor = sensorFov()
        return linkedMapOf(
            "on" to on, "showing" to showing, "permission" to permission, "bound" to CameraOwner.isBound(preview),
            "kind" to if (still != null) "still" else "camera", "still" to still?.file,
            "cameraId" to cameraId, "frames" to frames.get(), "frozen" to frozen, "binds" to binds, "unbinds" to unbinds,
            "streamPx" to stream?.let { listOf(it.width, it.height) }, "streamRotationDeg" to stream?.rotationDeg,
            "shownPx" to shown()?.toList(),
            "viewPx" to box?.let { rect(it[0].toDouble(), it[1].toDouble(), it[2].toDouble(), it[3].toDouble()) },
            "previewPx" to if (box != null && img != null) rect(box[0] + img.left, box[1] + img.top, box[0] + img.right, box[1] + img.bottom) else null,
            "imageShare" to if (box != null && img != null) r2(CameraLens.share((box[2] - box[0]).toDouble(), (box[3] - box[1]).toDouble(), img)) else null,
            "fovDeg" to linkedMapOf(
                "sensor" to sensor?.let { listOf(r2(it.acrossDeg), r2(it.downDeg)) },
                "stream" to f?.let { listOf(r2(it.acrossDeg), r2(it.downDeg)) },
                "shown" to f?.let { listOf(r2(it.acrossDeg), r2(it.downDeg)) }, // the whole frame fitted: the stream's (item 2)
                "box" to if (box != null) boxFovDeg((box[2] - box[0]).toDouble(), (box[3] - box[1]).toDouble())?.let(::r2) else null,
            ),
            "source" to f?.source?.key, "overrideAcrossDeg" to overrideAcrossDeg,
            "camera" to characteristics?.json(), "filter" to filter, "error" to (why ?: error),
        )
    }
}
