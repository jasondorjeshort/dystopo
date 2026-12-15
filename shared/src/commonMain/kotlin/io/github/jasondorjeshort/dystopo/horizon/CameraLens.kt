package io.github.jasondorjeshort.dystopo.horizon

import kotlin.math.PI
import kotlin.math.atan
import kotlin.math.min
import kotlin.math.tan

/**
 * T497 (ADR 0083 decision 3 and item 2's answer): the camera's field of view and where its image stands in the Panorama's
 * box, as pure arithmetic. The drawing knows a field of view and where the image's centre is; nothing here knows a camera
 * session (the app reads the characteristics, `app/camera/`).
 *
 * - **The field of view** ([fov]) comes from the first source that answers, in this order of trust: the override (pass 3,
 *   per camera id and stream aspect), the lens's intrinsic calibration (its focal length in the active array's px), the
 *   characteristics (the sensor's physical size, the focal length, the pixel and active arrays), last [FALLBACK_LONG_DEG]
 *   across the long side. The stream is a crop of the active array to the stream's aspect (the long side kept when the
 *   stream is wider than the array, else the short), so its angles are the crop's.
 * - **The image** is the stream's whole frame fitted in the box and centred ([fit]: the box's centre is the image's), black
 *   where the shapes differ; turned to the display ([shown]) when the sensor stands across it.
 * - **The lens** is defined on the image's rectangle ([boxFovDeg]): its focal length in px is the image's width over twice
 *   the tangent of half the camera's angle across it, and the drawing's field of view across the box follows from that.
 */
object CameraLens {
    private const val DEG = PI / 180

    /** The angle across the long side when the phone says nothing usable (ADR 0083 decision 3), degrees. */
    const val FALLBACK_LONG_DEG = 65.0

    /** Where a field of view came from (`GET /panorama` `backdrop.source`). */
    enum class Source(val key: String) { OVERRIDE("override"), INTRINSICS("intrinsics"), CHARACTERISTICS("characteristics"), FALLBACK("fallback") }

    /**
     * What the camera says of itself (each null when it does not): [focalMm] the focal length; [sensorWidthMm] by
     * [sensorHeightMm] the pixel array's physical size; [pixelW] by [pixelH] the pixel array; [activeW] by [activeH] the active
     * array (px of the pixel array); [intrinsicFxPx], [intrinsicFyPx] the intrinsic calibration's focal lengths (px of the
     * active array). All in the sensor's own orientation (its long side across).
     */
    data class Characteristics(
        val focalMm: Double? = null, val sensorWidthMm: Double? = null, val sensorHeightMm: Double? = null,
        val pixelW: Int? = null, val pixelH: Int? = null, val activeW: Int? = null, val activeH: Int? = null,
        val intrinsicFxPx: Double? = null, val intrinsicFyPx: Double? = null,
    )

    /** A field of view: [acrossDeg] along the stream's width and [downDeg] along its height (sensor orientation), and its [source]. */
    data class Fov(val acrossDeg: Double, val downDeg: Double, val source: Source) {
        /** The same angles turned a quarter (the image shown across the sensor's orientation). */
        fun turned(): Fov = Fov(downDeg, acrossDeg, source)
    }

    /** A rectangle in the box, px, and its centre. */
    data class Rect(val left: Double, val top: Double, val right: Double, val bottom: Double) {
        val width: Double get() = right - left
        val height: Double get() = bottom - top
        val centreX: Double get() = (left + right) / 2
        val centreY: Double get() = (top + bottom) / 2
    }

    private fun angle(extent: Double, focal: Double) = 2 * atan(extent / 2 / focal) / DEG

    /** The angle across [extent] for a pinhole whose angle across [ref] is [refDeg] (the same focal length). */
    fun angleFor(extent: Double, ref: Double, refDeg: Double): Double = 2 * atan(extent / ref * tan(refDeg / 2 * DEG)) / DEG

    /**
     * The extents of a [streamW] by [streamH] stream cropped from an array [arrayW] by [arrayH] (any unit): the whole width
     * and a cut height when the stream is wider than the array, else the whole height and a cut width.
     */
    fun crop(streamW: Double, streamH: Double, arrayW: Double, arrayH: Double): Pair<Double, Double> {
        val s = streamW / streamH
        return if (s >= arrayW / arrayH) arrayW to arrayW / s else arrayH * s to arrayH
    }

    /**
     * The field of view of a [streamW] by [streamH] stream (sensor orientation): [overrideAcrossDeg] (pass 3) when given, else
     * the intrinsics, else the characteristics, else the fallback; the angle down follows the crop.
     */
    fun fov(streamW: Int, streamH: Int, c: Characteristics?, overrideAcrossDeg: Double? = null): Fov {
        require(streamW > 0 && streamH > 0) { "the stream needs a size" }
        val sw = streamW.toDouble()
        val sh = streamH.toDouble()
        if (overrideAcrossDeg != null && overrideAcrossDeg > 0 && overrideAcrossDeg < 180) {
            return Fov(overrideAcrossDeg, angleFor(sh, sw, overrideAcrossDeg), Source.OVERRIDE)
        }
        val aw = c?.activeW?.takeIf { it > 0 }?.toDouble() ?: c?.pixelW?.takeIf { it > 0 }?.toDouble()
        val ah = c?.activeH?.takeIf { it > 0 }?.toDouble() ?: c?.pixelH?.takeIf { it > 0 }?.toDouble()
        val fx = c?.intrinsicFxPx?.takeIf { it > 0 }
        if (aw != null && ah != null && fx != null) {
            val fy = c.intrinsicFyPx?.takeIf { it > 0 } ?: fx
            val (cw, ch) = crop(sw, sh, aw, ah)
            return Fov(angle(cw, fx), angle(ch, fy), Source.INTRINSICS)
        }
        val f = c?.focalMm?.takeIf { it > 0 }
        val mw = c?.sensorWidthMm?.takeIf { it > 0 }
        val mh = c?.sensorHeightMm?.takeIf { it > 0 }
        if (f != null && mw != null && mh != null) {
            // The active array's share of the physical sensor (the pixel array's size is the sensor's).
            val pw = c.pixelW?.takeIf { it > 0 }?.toDouble()
            val ph = c.pixelH?.takeIf { it > 0 }?.toDouble()
            val activeMmW = if (pw != null && aw != null) mw * min(1.0, aw / pw) else mw
            val activeMmH = if (ph != null && ah != null) mh * min(1.0, ah / ph) else mh
            val (cw, ch) = crop(sw, sh, activeMmW, activeMmH)
            return Fov(angle(cw, f), angle(ch, f), Source.CHARACTERISTICS)
        }
        val long = maxOf(sw, sh)
        val across = angleFor(sw, long, FALLBACK_LONG_DEG)
        return Fov(across, angleFor(sh, long, FALLBACK_LONG_DEG), Source.FALLBACK)
    }

    /** The sensor's own field of view (its whole active array), or null without characteristics or intrinsics. */
    fun sensorFov(c: Characteristics?): Fov? {
        if (c == null) return null
        val aw = c.activeW ?: c.pixelW ?: return null
        val ah = c.activeH ?: c.pixelH ?: return null
        if (aw <= 0 || ah <= 0) return null
        return fov(aw, ah, c).takeIf { it.source != Source.FALLBACK }
    }

    /** Whether a buffer turned by [rotationDeg] (the stream's rotation to the display) stands across its own orientation. */
    fun turned(rotationDeg: Int): Boolean = ((rotationDeg % 180) + 180) % 180 == 90

    /** The size the [streamW] by [streamH] stream shows at on the display, turned by [rotationDeg]. */
    fun shown(streamW: Int, streamH: Int, rotationDeg: Int): Pair<Int, Int> = if (turned(rotationDeg)) streamH to streamW else streamW to streamH

    /**
     * The image [imageW] by [imageH] fitted whole in a box [boxW] by [boxH] and centred (PreviewView's fit, not its fill):
     * as large as fits, the box's centre its centre.
     */
    fun fit(boxW: Double, boxH: Double, imageW: Double, imageH: Double): Rect {
        require(boxW > 0 && boxH > 0 && imageW > 0 && imageH > 0) { "the box and the image need a size" }
        val k = min(boxW / imageW, boxH / imageH)
        val w = imageW * k
        val h = imageH * k
        val l = (boxW - w) / 2
        val t = (boxH - h) / 2
        return Rect(l, t, l + w, t + h)
    }

    /** The share of the box [boxW] by [boxH] the fitted [image] covers (0 to 1). */
    fun share(boxW: Double, boxH: Double, image: Rect): Double = image.width * image.height / (boxW * boxH)

    /**
     * The drawing's field of view across a box [boxW] px wide whose image ([image], centred) spans [imageAcrossDeg] across
     * its width: the lens's focal length is the image's (its width over twice the tangent of half its angle), so a name
     * drawn on a peak sits on the peak's pixel of the image.
     */
    fun boxFovDeg(boxW: Double, image: Rect, imageAcrossDeg: Double): Double = angleFor(boxW, image.width, imageAcrossDeg)

    // T500 (ADR 0083 pass 0; idea 2026-12-05, its Plan): the "1x" zoom, the Panorama brought to the main camera's arc.

    /**
     * A stream's shape for the arc ([w] by [h] in the sensor's orientation, any size of that aspect): the sensor's own 4:3
     * (a photo at 1x on most phones) or a 16:9 crop of it (a video; it keeps the long side and cuts the short).
     */
    enum class Aspect(val key: String, val w: Int, val h: Int) { FOUR_THREE("4:3", 4000, 3000), SIXTEEN_NINE("16:9", 1920, 1080) }

    /** The aspect of the sensor's own frame: 16:9 for an active array at least 1.6 wide (as the backdrop binds), else 4:3. */
    fun ownAspect(c: Characteristics?): Aspect {
        if (c == null) return Aspect.FOUR_THREE
        val w = c.activeW?.takeIf { it > 0 } ?: c.pixelW?.takeIf { it > 0 } ?: return Aspect.FOUR_THREE
        val h = c.activeH?.takeIf { it > 0 } ?: c.pixelH?.takeIf { it > 0 } ?: return Aspect.FOUR_THREE
        return if (w.toDouble() / h >= 1.6) Aspect.SIXTEEN_NINE else Aspect.FOUR_THREE
    }

    /** A back camera's sensor stands this far from the display's natural orientation when the camera does not say (most phones). */
    const val DEFAULT_SENSOR_ORIENTATION_DEG = 90

    /**
     * Whether a back camera's image stands across its sensor on a display turned [displayRotationDeg] from its natural
     * orientation (0, 90, 180, 270), the sensor [sensorOrientationDeg] from it ([DEFAULT_SENSOR_ORIENTATION_DEG] when null):
     * then the display's width shows the sensor's height.
     */
    fun turnedOnDisplay(sensorOrientationDeg: Int?, displayRotationDeg: Int): Boolean =
        turned((sensorOrientationDeg ?: DEFAULT_SENSOR_ORIENTATION_DEG) - displayRotationDeg)

    /**
     * The camera's arc as the phone is held: [acrossDeg] along the display's width and [downDeg] along its height, for the
     * stream [aspect] ([Aspect.key]); [sideways] when the display is turned a quarter from its natural orientation (on a
     * phone: held on its side); [source] as [fov]'s.
     */
    data class Arc(val acrossDeg: Double, val downDeg: Double, val sideways: Boolean, val aspect: String, val source: Source)

    /**
     * The main camera's arc on a display turned [displayRotationDeg] ([turnedOnDisplay]): [fov] of a stream of [aspect] (the
     * sensor's own unless given) from [c], or [FALLBACK_LONG_DEG] across the long side without it; the axis that lies
     * across the display is the one the "1x" zoom takes (upright the sensor's short side on most phones, on its side the
     * long side).
     */
    fun arc(c: Characteristics?, sensorOrientationDeg: Int?, displayRotationDeg: Int, aspect: Aspect = ownAspect(c)): Arc {
        val f = fov(aspect.w, aspect.h, c)
        val shown = if (turnedOnDisplay(sensorOrientationDeg, displayRotationDeg)) f.turned() else f
        return Arc(shown.acrossDeg, shown.downDeg, turned(displayRotationDeg), aspect.key, f.source)
    }

    /** The field of view the "1x" zoom sets: the [arc] across the display, held to the zoom's limits (`PanoramaAim`, 10 to 100). */
    fun oneXFovDeg(arc: Arc): Double = arc.acrossDeg.coerceIn(PanoramaAim.MIN_FOV_DEG, PanoramaAim.MAX_FOV_DEG)
    // end T500
}
