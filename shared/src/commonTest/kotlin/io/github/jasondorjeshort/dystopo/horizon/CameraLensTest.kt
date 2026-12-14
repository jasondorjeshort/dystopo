package io.github.jasondorjeshort.dystopo.horizon

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * T497 (ADR 0083 pass 1): the camera's field of view in its order of sources, the image fitted whole and centred in the
 * Panorama's box upright and on its side, and the lens defined on the image so a direction at the image's edge is drawn at
 * that edge.
 */
class CameraLensTest {
    /** The API 35 emulator's emulated back camera (the probe, `docs/reference/android-emulator.md`). */
    private val emulator = CameraLens.Characteristics(
        focalMm = 3.3, sensorWidthMm = 3.2, sensorHeightMm = 2.4, pixelW = 1856, pixelH = 1392, activeW = 1856, activeH = 1392,
    )

    private fun deg(rad: Double) = rad * 180 / PI

    @Test
    fun theSourcesAnswerInTheirOrderOfTrust() {
        val withAll = emulator.copy(intrinsicFxPx = 1900.0, intrinsicFyPx = 1900.0)
        assertEquals(CameraLens.Source.OVERRIDE, CameraLens.fov(1440, 1080, withAll, overrideAcrossDeg = 70.0).source)
        assertEquals(CameraLens.Source.INTRINSICS, CameraLens.fov(1440, 1080, withAll).source)
        assertEquals(CameraLens.Source.CHARACTERISTICS, CameraLens.fov(1440, 1080, emulator).source)
        assertEquals(CameraLens.Source.FALLBACK, CameraLens.fov(1440, 1080, null).source)
        assertEquals(CameraLens.Source.FALLBACK, CameraLens.fov(1440, 1080, CameraLens.Characteristics(focalMm = 4.0)).source)
    }

    @Test
    fun theCharacteristicsGiveThePinholesAngles() {
        // 3.2 by 2.4 mm at 3.3 mm: 51.7 by 40.0 degrees; a 4:3 stream is the whole array.
        val f = CameraLens.fov(1440, 1080, emulator)
        assertEquals(deg(2 * atan(1.6 / 3.3)), f.acrossDeg, 1e-9)
        assertEquals(deg(2 * atan(1.2 / 3.3)), f.downDeg, 1e-9)
        // A 16:9 stream keeps the width and cuts the height.
        val wide = CameraLens.fov(1920, 1080, emulator)
        assertEquals(f.acrossDeg, wide.acrossDeg, 1e-9)
        assertEquals(deg(2 * atan(3.2 * 9 / 16 / 2 / 3.3)), wide.downDeg, 1e-9)
        // The active array's share of the sensor: half the array, half the millimetres.
        val half = CameraLens.fov(928, 696, emulator.copy(activeW = 928, activeH = 696))
        assertEquals(deg(2 * atan(0.8 / 3.3)), half.acrossDeg, 1e-9)
    }

    @Test
    fun theIntrinsicsAndTheFallbackAndTheOverride() {
        val i = CameraLens.fov(1856, 1392, emulator.copy(intrinsicFxPx = 1856.0, intrinsicFyPx = 1856.0))
        assertEquals(deg(2 * atan(0.5)), i.acrossDeg, 1e-9)
        val fb = CameraLens.fov(1600, 1200, null)
        assertEquals(CameraLens.FALLBACK_LONG_DEG, fb.acrossDeg, 1e-9)
        assertEquals(CameraLens.angleFor(1200.0, 1600.0, 65.0), fb.downDeg, 1e-9)
        assertTrue(fb.downDeg < fb.acrossDeg)
        val o = CameraLens.fov(1600, 1200, emulator, overrideAcrossDeg = 60.0)
        assertEquals(60.0, o.acrossDeg, 1e-9)
        assertEquals(CameraLens.angleFor(1200.0, 1600.0, 60.0), o.downDeg, 1e-9)
    }

    @Test
    fun theImageIsFittedWholeAndCentredUprightAndOnItsSide() {
        // Upright: the 4:3 sensor turned a quarter (3:4) in a Pixel 6's plot, 1080 by 2210 px: the width filled.
        val (sw, sh) = CameraLens.shown(1440, 1080, 90)
        assertEquals(1080 to 1440, sw to sh)
        val up = CameraLens.fit(1080.0, 2210.0, sw.toDouble(), sh.toDouble())
        assertEquals(1080.0, up.width, 1e-9)
        assertEquals(1440.0, up.height, 1e-9)
        assertEquals(540.0, up.centreX, 1e-9)
        assertEquals(1105.0, up.centreY, 1e-9)
        // On its side: not turned (rotation 0), the height filled, black left and right.
        val (lw, lh) = CameraLens.shown(1440, 1080, 0)
        val side = CameraLens.fit(2274.0, 953.0, lw.toDouble(), lh.toDouble())
        assertEquals(953.0, side.height, 1e-9)
        assertEquals(953.0 * 4 / 3, side.width, 1e-9)
        assertEquals(1137.0, side.centreX, 1e-9)
        assertEquals(476.5, side.centreY, 1e-9)
        assertTrue(CameraLens.share(2274.0, 953.0, side) < 0.6)
    }

    @Test
    fun theLensIsTheImagesSoAnImageEdgeIsDrawnAtItsEdge() {
        for ((box, rotation) in listOf(Pair(1080.0 to 2210.0, 90), Pair(2274.0 to 953.0, 0))) {
            val (bw, bh) = box
            val (sw, sh) = CameraLens.shown(1440, 1080, rotation)
            val fov = CameraLens.fov(1440, 1080, emulator).let { if (CameraLens.turned(rotation)) it.turned() else it }
            val image = CameraLens.fit(bw, bh, sw.toDouble(), sh.toDouble())
            val across = CameraLens.boxFovDeg(bw, image, fov.acrossDeg)
            val lens = LensView(bw, bh, 2.625, 0.0, 0.0, 0.0, across)
            // The direction at half the camera's angle to the right, on the level: the image's right edge.
            val p = lens.project(0.0, fov.acrossDeg / 2)!!
            assertEquals(image.right, p.x, 1e-6)
            // And half its angle down from the centre: the image's top edge (the image's centre is the box's).
            val q = lens.project(fov.downDeg / 2, 0.0)!!
            assertTrue(abs(q.y - image.top) < 1e-6, "top edge: ${q.y} against ${image.top}")
        }
    }

    @Test
    fun onItsSideTheBoxSpansMoreThanTheCamera() {
        // The ADR's typical phone, 70 by 55 degrees on a 4:3 frame, on its side in a Pixel 6's plot (866 by 363 dp).
        val image = CameraLens.fit(866.0, 363.0, 4.0, 3.0)
        val across = CameraLens.boxFovDeg(866.0, image, 70.0)
        assertTrue(across > 100 && across < 110, "across $across")
        // Upright the box's width is the image's: its angle is the camera's short side's.
        val up = CameraLens.fit(411.0, 842.0, 3.0, 4.0)
        assertEquals(55.0, CameraLens.boxFovDeg(411.0, up, 55.0), 1e-9)
    }
}
