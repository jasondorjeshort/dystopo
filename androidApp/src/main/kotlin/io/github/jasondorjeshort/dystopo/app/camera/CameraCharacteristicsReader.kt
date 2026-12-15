package io.github.jasondorjeshort.dystopo.app.camera

import android.content.Context
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import io.github.jasondorjeshort.dystopo.horizon.CameraLens

/**
 * T497 (ADR 0083 decision 3): what a camera says of itself, read through the platform's camera manager by its id (the
 * binder gives the bound camera's), for [CameraLens.fov] and `GET /panorama` `backdrop.camera`: the focal lengths, the
 * sensor's physical size, the pixel and active arrays, the intrinsic calibration, the hardware level and the sensor's
 * orientation.
 *
 * T500 (ADR 0083 pass 0): the "1x" zoom reads the same figures without binding a camera (reading characteristics opens
 * none): [backs] lists every back camera with the zoom ratio range the camera offers (`CONTROL_ZOOM_RATIO_RANGE`, API 30)
 * and the keys it withholds from a client without the camera permission (`getKeysNeedingPermission`, API 29), so the debug
 * route can say which camera and which keys the arc came from.
 */
object CameraCharacteristicsReader {
    /** One camera's figures: [lens] for the arithmetic, and the rest for the record. */
    data class Read(
        val id: String, val lens: CameraLens.Characteristics, val focalLengthsMm: List<Double>, val hardwareLevel: String?,
        val sensorOrientationDeg: Int?, val intrinsics: List<Double>?,
        val zoomRatioRange: List<Double>? = null, val keysNeedingPermission: List<String>? = null, // T500
    ) {
        fun json(): Map<String, Any?> = linkedMapOf(
            "id" to id, "hardwareLevel" to hardwareLevel, "focalLengthsMm" to focalLengthsMm,
            "sensorMm" to listOfNotNull(lens.sensorWidthMm, lens.sensorHeightMm).takeIf { it.size == 2 },
            "pixelArray" to listOfNotNull(lens.pixelW, lens.pixelH).takeIf { it.size == 2 },
            "activeArray" to listOfNotNull(lens.activeW, lens.activeH).takeIf { it.size == 2 },
            "intrinsics" to intrinsics, "sensorOrientationDeg" to sensorOrientationDeg,
            "zoomRatioRange" to zoomRatioRange, "keysNeedingPermission" to keysNeedingPermission, // T500
        )
    }

    private fun level(v: Int?): String? = when (v) {
        null -> null
        CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_LEGACY -> "legacy"
        CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_LIMITED -> "limited"
        CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_FULL -> "full"
        CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_3 -> "level3"
        CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_EXTERNAL -> "external"
        else -> v.toString()
    }

    /** The camera [id]'s figures, or null when the camera manager does not answer for it. */
    fun read(context: Context, id: String): Read? = runCatching {
        val m = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
        val c = m.getCameraCharacteristics(id)
        val focals = c.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.map { it.toDouble() }.orEmpty()
        val size = c.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)
        val pixels = c.get(CameraCharacteristics.SENSOR_INFO_PIXEL_ARRAY_SIZE)
        val active = c.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE)
        val intr = c.get(CameraCharacteristics.LENS_INTRINSIC_CALIBRATION)?.map { it.toDouble() }
        val lens = CameraLens.Characteristics(
            focalMm = focals.minOrNull(), // the widest focal length: the main camera at zoom 1 (ADR 0083 open point 2)
            sensorWidthMm = size?.width?.toDouble(), sensorHeightMm = size?.height?.toDouble(),
            pixelW = pixels?.width, pixelH = pixels?.height, activeW = active?.width(), activeH = active?.height(),
            intrinsicFxPx = intr?.getOrNull(0)?.takeIf { it > 0 }, intrinsicFyPx = intr?.getOrNull(1)?.takeIf { it > 0 },
        )
        // T500: the zoom ratio range (API 30) and, of the keys the arc reads, those withheld without the permission (API 29).
        val zoom = if (android.os.Build.VERSION.SDK_INT >= 30) c.get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE)?.let { listOf(it.lower.toDouble(), it.upper.toDouble()) } else null
        val withheld = if (android.os.Build.VERSION.SDK_INT >= 29) runCatching { c.keysNeedingPermission.map { it.name }.filter { it in ARC_KEYS } }.getOrNull() else null
        Read(id, lens, focals, level(c.get(CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL)), c.get(CameraCharacteristics.SENSOR_ORIENTATION), intr, zoom, withheld)
    }.getOrNull()

    // T500
    /** The keys [CameraLens.fov] reads (their Camera2 names), for `keysNeedingPermission`. */
    private val ARC_KEYS = setOf(
        CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS, CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE,
        CameraCharacteristics.SENSOR_INFO_PIXEL_ARRAY_SIZE, CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE,
        CameraCharacteristics.LENS_INTRINSIC_CALIBRATION,
    ).map { it.name }.toSet()

    /** Every back-facing camera the camera manager lists, in its order (the first is the main camera's, [firstBack]). */
    fun backs(context: Context): List<Read> = runCatching {
        val m = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
        m.cameraIdList.filter { m.getCameraCharacteristics(it).get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK }
            .mapNotNull { read(context, it) }
    }.getOrDefault(emptyList())
    // end T500

    /** The first back-facing camera's id the camera manager lists, or null (for the stream's aspect before a bind). */
    fun firstBack(context: Context): String? = runCatching {
        val m = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
        m.cameraIdList.firstOrNull { m.getCameraCharacteristics(it).get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK }
    }.getOrNull()
}
