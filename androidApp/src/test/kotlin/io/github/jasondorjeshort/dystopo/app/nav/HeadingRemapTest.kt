package io.github.jasondorjeshort.dystopo.app.nav

import android.view.Surface
import io.github.jasondorjeshort.dystopo.horizon.Enu
import io.github.jasondorjeshort.dystopo.horizon.PhoneAttitude
import io.github.jasondorjeshort.dystopo.horizon.Quat
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * T493 (the compass audit, 2026-12-13): the two display-rotation remaps, the Horizon view's heading ([HeadingSensor.headingDeg])
 * and the Panorama's attitude (`PhoneAttitude.axes`), run on the same rotation vectors and pinned to agree with each other
 * and with Android's documented remap.
 *
 * The documented remap, written here from the documentation and not from either table: `SensorManager.remapCoordinateSystem
 * (inR, X, Y, outR)`: "X defines the axis of the new coordinate system that coincide with the X axis of the original
 * coordinate system", Y the same for the Y axis; its example "using the device as a mechanical compass when rotation is
 * `Surface.ROTATION_90`" is `(AXIS_Y, AXIS_MINUS_X)`. `Display.getRotation`: the rotation of the drawn graphics, opposite
 * to the device's: a device turned 90 degrees counter-clockwise draws at `ROTATION_90`. So ROTATION_180 is the 90 pair
 * twice and ROTATION_270 its inverse (both checked below), and the new axes are the screen's right (x) and up (y) as drawn.
 * Before T493 the heading took the screen's top at 90 as the phone's -x and at 270 as +x: wrong by 180 degrees when the
 * phone lies flat in landscape.
 */
class HeadingRemapTest {
    private val deg = PI / 180

    /** An axis code as the documentation names them: 1, 2, 3 for x, y, z, negative for the minus axes. */
    private val axisX = 1
    private val axisY = 2

    /** The documented (X, Y) pair per display rotation; 90 from the documentation's example, the rest derived and checked. */
    private val documented = mapOf(
        Surface.ROTATION_0 to (axisX to axisY),
        Surface.ROTATION_90 to (axisY to -axisX),
        Surface.ROTATION_180 to (-axisX to -axisY),
        Surface.ROTATION_270 to (-axisY to axisX),
    )

    /** A 3x3 row-major matrix's column [c] as east, north, up (rows are the world's east, north, up). */
    private fun col(m: DoubleArray, c: Int) = Enu(m[c], m[3 + c], m[6 + c])

    private fun cross(a: Enu, b: Enu) = Enu(a.n * b.u - a.u * b.n, a.u * b.e - a.e * b.u, a.e * b.n - a.n * b.e)

    /**
     * The documented remap: the original x axis lies along the new axis |X| (signed), the original y along |Y|; the new third
     * axis completes a right-handed frame. Returns the new matrix, row-major, its columns the new axes in east, north, up.
     */
    private fun remap(inR: DoubleArray, x: Int, y: Int): DoubleArray {
        val cols = arrayOfNulls<Enu>(3)
        cols[abs(x) - 1] = col(inR, 0) * (if (x < 0) -1.0 else 1.0)
        cols[abs(y) - 1] = col(inR, 1) * (if (y < 0) -1.0 else 1.0)
        val z = (0..2).single { cols[it] == null }
        cols[z] = cross(cols[(z + 1) % 3]!!, cols[(z + 2) % 3]!!)
        return DoubleArray(9) { val c = cols[it % 3]!!; when (it / 3) { 0 -> c.e; 1 -> c.n; else -> c.u } }
    }

    /** The rotation matrix of a unit quaternion (the phone's axes in east, north, up), row-major, as Android lays it out. */
    private fun matrix(q: Quat): DoubleArray {
        val (x, y, z, w) = q
        return doubleArrayOf(
            1 - 2 * y * y - 2 * z * z, 2 * x * y - 2 * z * w, 2 * x * z + 2 * y * w,
            2 * x * y + 2 * z * w, 1 - 2 * x * x - 2 * z * z, 2 * y * z - 2 * x * w,
            2 * x * z - 2 * y * w, 2 * y * z + 2 * x * w, 1 - 2 * x * x - 2 * y * y,
        )
    }

    private fun mul(a: Quat, b: Quat) = Quat(
        a.w * b.x + b.w * a.x + (a.y * b.z - a.z * b.y),
        a.w * b.y + b.w * a.y + (a.z * b.x - a.x * b.z),
        a.w * b.z + b.w * a.z + (a.x * b.y - a.y * b.x),
        a.w * b.w - (a.x * b.x + a.y * b.y + a.z * b.z),
    )

    private fun about(x: Double, y: Double, z: Double, d: Double) = Quat(x * sin(d * deg / 2), y * sin(d * deg / 2), z * sin(d * deg / 2), cos(d * deg / 2))

    /** The phone's own turn on its face for each display rotation: counter-clockwise as the viewer sees it for 90. */
    private fun ownTurn(rotation: Int) = about(0.0, 0.0, 1.0, 90.0 * rotation)

    /**
     * The phone held with the screen's top as drawn at [rotation] toward [bearing], tilted back [tilt] degrees from lying
     * flat face up (0) to upright (90), the display turned to match.
     */
    private fun pose(bearing: Double, tilt: Double, rotation: Int): Quat =
        mul(mul(about(0.0, 0.0, 1.0, -bearing), about(1.0, 0.0, 0.0, tilt)), ownTurn(rotation))

    private fun bearingOf(v: Enu) = ((atan2(v.e, v.n) / deg) % 360 + 360) % 360

    private fun nearDeg(a: Double, b: Double, what: String) = assertTrue(abs(((a - b) % 360 + 540) % 360 - 180) < 1e-3, "$what: $a against $b")

    private fun near(a: Enu, b: Enu, what: String) = assertTrue((a - b).let { it.e * it.e + it.n * it.n + it.u * it.u } < 1e-12, "$what: $a against $b")

    private val rotations = listOf(Surface.ROTATION_0, Surface.ROTATION_90, Surface.ROTATION_180, Surface.ROTATION_270)
    private val poses = listOf(0.0 to "flat", 45.0 to "tilted back", 90.0 to "upright")

    @Test
    fun theDocumentedPairsAreOneQuarterTurnRepeated() {
        val q = pose(37.0, 20.0, Surface.ROTATION_0)
        val r = matrix(q)
        val (x90, y90) = documented.getValue(Surface.ROTATION_90)
        for ((rot, n) in listOf(Surface.ROTATION_180 to 2, Surface.ROTATION_270 to 3, Surface.ROTATION_0 to 4)) {
            var m = r
            repeat(n) { m = remap(m, x90, y90) }
            val (x, y) = documented.getValue(rot)
            val want = remap(r, x, y)
            for (c in 0..2) near(col(m, c), col(want, c), "90 applied $n times against rotation $rot, column $c")
        }
    }

    @Test
    fun aPhoneTurnedCounterClockwiseDrawsUprightAtRotation90AndClockwiseAt270() {
        // Held upright facing north, then turned on its face: counter-clockwise for 90, clockwise for 270 (Display.getRotation).
        for (rot in rotations) {
            val r = matrix(mul(about(1.0, 0.0, 0.0, 90.0), ownTurn(rot)))
            val (x, y) = documented.getValue(rot)
            val out = remap(r, x, y)
            near(col(out, 1), Enu(0.0, 0.0, 1.0), "the screen's up is up at rotation $rot")
            near(col(out, 0), Enu(1.0, 0.0, 0.0), "the screen's right is east at rotation $rot")
        }
    }

    @Test
    fun bothRemapsAgreeWithTheDocumentedOne() {
        for (rot in rotations) for ((tilt, what) in poses) for (bearing in listOf(0.0, 30.0, 135.0, 250.0)) for (posedAt in rotations) {
            val q = pose(bearing, tilt, posedAt)
            val r = matrix(q)
            val (x, y) = documented.getValue(rot)
            val out = remap(r, x, y)
            val docRight = col(out, 0)
            val docUp = col(out, 1)
            val docForward = -col(out, 2)
            val label = "$what toward $bearing, posed for $posedAt, display at $rot"
            // The Panorama's lens.
            val axes = PhoneAttitude.axes(q, rot * 90)
            near(axes.right, docRight, "PhoneAttitude right, $label")
            near(axes.up, docUp, "PhoneAttitude up, $label")
            near(axes.forward, docForward, "PhoneAttitude forward, $label")
            // The Horizon view's heading: the level parts of the screen's top and the back of the phone, summed.
            val (ux, uy) = HeadingSensor.screenTop(rot)
            near(Enu(ux.toDouble(), uy.toDouble(), 0.0), topInPhone(x, y), "HeadingSensor's top, display at $rot")
            val sum = docUp + docForward
            val heading = HeadingSensor.headingDeg(FloatArray(9) { r[it].toFloat() }, rot)
            if (sum.e * sum.e + sum.n * sum.n < 1e-6) {
                // Read upside down and tilted back, the screen's top and the back point opposite ways: no heading.
                assertNull(heading, label)
                continue
            }
            assertNotNull(heading, label)
            nearDeg(heading, bearingOf(sum), "HeadingSensor, $label")
            nearDeg(heading, bearingOf(axes.up + axes.forward), "HeadingSensor against PhoneAttitude, $label")
            // Held as the display is turned, the heading is where the screen's top and the back point, at every tilt.
            if (posedAt == rot) nearDeg(heading, bearing, "HeadingSensor where it points, $label")
        }
    }

    /** The screen's top as drawn in the phone's own axes (x, y), from the documented pair: the phone axis that maps to new +y. */
    private fun topInPhone(x: Int, y: Int): Enu = when {
        x == axisY -> Enu(1.0, 0.0, 0.0)
        x == -axisY -> Enu(-1.0, 0.0, 0.0)
        y == axisY -> Enu(0.0, 1.0, 0.0)
        else -> Enu(0.0, -1.0, 0.0)
    }

    @Test
    fun lyingFlatInLandscapeTheTopAsDrawnIsTheHeading() {
        // The emulator check's pose: flat, face up, the phone's own top (+y) toward magnetic 30; the display turned to 90 puts
        // the screen's top as drawn on the phone's right edge (30 + 90), to 270 on its left (30 - 90).
        val r = matrix(pose(30.0, 0.0, Surface.ROTATION_0)).let { m -> FloatArray(9) { m[it].toFloat() } }
        nearDeg(HeadingSensor.headingDeg(r, Surface.ROTATION_0)!!, 30.0, "at 0")
        nearDeg(HeadingSensor.headingDeg(r, Surface.ROTATION_90)!!, 120.0, "at 90")
        nearDeg(HeadingSensor.headingDeg(r, Surface.ROTATION_180)!!, 210.0, "at 180")
        nearDeg(HeadingSensor.headingDeg(r, Surface.ROTATION_270)!!, 300.0, "at 270")
        assertEquals(1f to 0f, HeadingSensor.screenTop(Surface.ROTATION_90))
        assertEquals(-1f to 0f, HeadingSensor.screenTop(Surface.ROTATION_270))
    }
}
