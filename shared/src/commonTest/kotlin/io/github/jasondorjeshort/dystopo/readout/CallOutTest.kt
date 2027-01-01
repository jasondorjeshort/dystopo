package io.github.jasondorjeshort.dystopo.readout

import io.github.jasondorjeshort.dystopo.model.Activity
import io.github.jasondorjeshort.dystopo.model.ActivityProfile
import io.github.jasondorjeshort.dystopo.render.ContourUnits
import kotlin.math.PI
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** T632a: when a round height is passed ([CallOut]), on heights made up here and on the estimator's over synthetic walks. */
class CallOutTest {
    private val anchor = HeightAnchor(0, 0, 0, 0, 0)
    private fun reading(m: Double, dimmed: Boolean = false, a: HeightAnchor = anchor) =
        HeightReading(ReadoutValue(ReadoutEntry.ELEVATION, ValueState.SHOWN, m, 3.0, "gnss", dimmed), a)

    private fun CallOut.metres(vararg m: Double): List<Int> = m.toList().mapNotNull { onHeight(reading(it))?.figure }
    private fun CallOut.feet(vararg ft: Double): List<Int> = ft.toList().mapNotNull { onHeight(reading(it * 0.3048))?.figure }
    private fun metric(step: CallOutStep = CallOutStep.MIDDLE) = CallOut(step, ContourUnits.METERS)
    private fun feet(step: CallOutStep = CallOutStep.MIDDLE) = CallOut(step, ContourUnits.FEET)

    @Test
    fun upAndDownInBothUnits() {
        assertEquals(listOf(2250, 2500), metric().metres(2230.0, 2249.0, 2251.0, 2400.0, 2499.9, 2500.0, 2510.0))
        assertEquals(listOf(2500, 2250), metric().metres(2510.0, 2501.0, 2499.0, 2400.0, 2249.0))
        assertEquals(listOf(7000, 8000), feet().feet(6990.0, 7001.0, 7500.0, 7999.0, 8001.0))
        assertEquals(listOf(8000, 7000), feet().feet(8040.0, 7990.0, 7500.0, 6995.0))
        val r = feet()
        r.onHeight(reading(7990 * 0.3048))
        val line = r.onHeight(reading(8003 * 0.3048))!!
        assertTrue(line.up)
        assertEquals(8000 * 0.3048, line.lineM, 1e-9)
    }

    @Test
    fun theStepIsASizeInEitherUnit() {
        assertEquals(listOf(500, 1000, 2000), CallOutStep.entries.map { it.figure(ContourUnits.FEET) })
        assertEquals(listOf(100, 250, 500), CallOutStep.entries.map { it.figure(ContourUnits.METERS) })
        assertEquals(listOf(2600), metric(CallOutStep.SMALL).metres(2590.0, 2601.0))
        assertEquals(emptyList(), metric(CallOutStep.LARGE).metres(2590.0, 2601.0, 2751.0))
        assertEquals(CallOutStep.LARGE, CallOutStep.of("large"))
        assertNull(CallOutStep.of("1000"))
    }

    @Test
    fun seaLevelAndBelow() {
        assertEquals(listOf(0, -250), metric().metres(5.0, -1.0, -120.0, -251.0))
        assertEquals(listOf(-250, 0), metric().metres(-260.0, -249.0, -100.0, 0.5))
    }

    @Test
    fun theFirstHeightSaysNothingNorDoesAnotherWalk() {
        val r = metric()
        assertEquals(emptyList(), r.metres(2500.0, 2499.0)) // left, not passed
        assertEquals(listOf(2500), r.metres(2501.0))
        r.reset()
        assertEquals(emptyList(), r.metres(2900.0, 2899.0))
    }

    @Test
    fun hoveringSaysItOnceUntilThirtyMetresAway() {
        val r = metric()
        assertEquals(listOf(2500), r.metres(2495.0, 2501.0, 2498.0, 2503.0, 2480.0, 2520.0, 2471.0, 2529.0, 2499.0))
        assertEquals(emptyList(), r.metres(2470.0)) // 30 m away: free again
        assertEquals(listOf(2500), r.metres(2500.0))
        val f = feet()
        assertEquals(listOf(8000), f.feet(7990.0, 8001.0, 7901.0, 8099.0, 7999.0))
        assertEquals(listOf(8000), f.feet(8101.0, 7999.0))
    }

    @Test
    fun anotherLineIsNotHeldByTheLast() {
        assertEquals(listOf(2500, 2600, 2500), metric(CallOutStep.SMALL).metres(2499.0, 2501.0, 2601.0, 2499.0))
    }

    @Test
    fun aJumpSaysTheLastLineOnlyAndOnlyNearIt() {
        assertEquals(listOf(3000), metric().metres(2240.0, 3040.0))
        assertEquals(listOf(2250), metric().metres(3040.0, 2210.0))
        assertEquals(emptyList(), metric().metres(2240.0, 3060.0)) // 60 m past 3,000
        assertEquals(listOf(8000), feet().feet(5990.0, 8149.0))
        assertEquals(emptyList(), feet().feet(5990.0, 8151.0))
        // The height it landed on is the one the next crossing is judged from.
        assertEquals(listOf(3250), metric().metres(2240.0, 3060.0, 3251.0))
    }

    @Test
    fun aDimmedHeightWaitsForAGoodOne() {
        val r = metric()
        r.metres(2490.0)
        assertNull(r.onHeight(reading(2505.0, dimmed = true)))
        assertNull(r.onHeight(reading(2560.0, dimmed = true)))
        assertEquals(listOf(2500), r.metres(2545.0)) // back within 50 m of it
        r.metres(2700.0)
        assertNull(r.onHeight(reading(2745.0, dimmed = true)))
        assertEquals(emptyList(), r.metres(2810.0)) // too far past 2,750
    }

    @Test
    fun aRecalibrationSaysNothing() {
        val r = metric()
        r.metres(2490.0)
        val moved = anchor.copy(recalibrations = 1)
        assertNull(r.onHeight(reading(2510.0, a = moved)))
        assertEquals(2500, r.onHeight(reading(2499.0, a = moved))?.figure)
    }

    @Test
    fun anotherStepOrUnitSaysNothingByItself() {
        val r = metric()
        r.metres(2490.0)
        r.configure(CallOutStep.SMALL, ContourUnits.FEET)
        assertEquals(emptyList(), r.metres(2490.0))
        assertEquals(listOf(8500), r.metres(2591.0))
    }

    // ---- over the estimator ----

    private fun run(
        truth: List<ReadoutSim.Truth>, seed: Int, barometer: Boolean, gap: LongRange = LongRange.EMPTY, slowM: Double = 5.0,
        rule: CallOut = metric(), each: (ReadoutEstimator, Long) -> Unit = { _, _ -> },
    ): List<CallOutLine> {
        val sim = ReadoutSim(seed)
        val e = ReadoutEstimator(ActivityProfile.of(Activity.FOOT))
        val fixes = sim.fixes(truth, slowSigma = slowM)
        val baro = if (barometer) sim.pressure(truth) else emptyList()
        val out = ArrayList<CallOutLine>()
        for ((i, f) in fixes.withIndex()) {
            baro.getOrNull(i)?.let { e.onPressure(it); rule.onHeight(e.height(it.timeMs))?.let(out::add) }
            if ((f.time - truth.first().t) / 1000 !in gap) e.onFix(f)
            each(e, f.time)
            rule.onHeight(e.height(f.time))?.let(out::add)
        }
        return out
    }

    @Test
    fun aClimbAndTheWayDownSayEachLineOnceWithAndWithoutTheBarometer() {
        val truth = ReadoutSim(1).journey(listOf(ReadoutSim.Leg(3600, 1.0, 0.2), ReadoutSim.Leg(600, 0.0), ReadoutSim.Leg(2400, 1.2, -0.3)), startEle = 2200.0)
        for (seed in 1..8) for (barometer in listOf(true, false)) {
            val lines = run(truth, seed, barometer)
            assertEquals(listOf(2250, 2500, 2750, 2750, 2500, 2250), lines.map { it.figure }, "seed $seed barometer $barometer")
            assertEquals(listOf(true, true, true, false, false, false), lines.map { it.up })
        }
    }

    @Test
    fun anHourOnARoundHeightSaysItAtMostOnce() {
        val sim = ReadoutSim(1)
        // Rolling ground, 8 m up and down every six minutes, about 2,500 m.
        val truth = sim.journey(listOf(ReadoutSim.Leg(5400, 1.0))).map { it.copy(ele = 2500 + 8 * sin(2 * PI * (it.t - ReadoutSim.T0) / 360_000.0)) }
        for (seed in 1..8) for (barometer in listOf(true, false)) {
            val lines = run(truth, seed, barometer)
            assertTrue(lines.size <= 1, "seed $seed barometer $barometer: ${lines.map { it.heightM }}")
        }
    }

    @Test
    fun aGapInTheFixes() {
        val truth = ReadoutSim(1).journey(listOf(ReadoutSim.Leg(1800, 1.0, 0.25)), startEle = 2400.0)
        // No fix from 2,475 m to 2,525 m: without the barometer said once the height is good again, with it at the line.
        for (barometer in listOf(true, false)) {
            val lines = run(truth, 3, barometer, gap = 300L..500L)
            assertEquals(listOf(2500, 2750), lines.map { it.figure }, "barometer $barometer")
            if (!barometer) assertTrue(lines.first().heightM > 2515, "${lines.first()}")
        }
        // From 2,425 m to 2,600 m: 2,500 m is long past.
        assertEquals(listOf(2750), run(truth, 3, false, gap = 100L..800L).map { it.figure })
    }

    @Test
    fun aHeightTheUserSetSaysNothing() {
        val truth = ReadoutSim(1).journey(listOf(ReadoutSim.Leg(900, 1.0)), startEle = 2480.0)
        for (barometer in listOf(true, false)) {
            var crossed = false
            val lines = run(truth, 4, barometer, slowM = 0.0) { e, t ->
                if (t == truth[600].t) { e.pin(null, 2510.0, 5.0, t); crossed = true }
            }
            assertTrue(crossed)
            // Without the barometer the set height is not held: the GNSS takes it back down through the line, one real step.
            assertTrue(lines.none { it.up }, "barometer $barometer: $lines")
        }
    }

    @Test
    fun theHeightIsReadWhateverTheBarShows() {
        val off = ReadoutOptions.defaults(Activity.FOOT).let { o -> o.copy(elevation = o.elevation.copy(shown = false)) }
        val e = ReadoutEstimator(ActivityProfile.of(Activity.FOOT), off)
        val sim = ReadoutSim(5)
        for (f in sim.fixes(sim.journey(listOf(ReadoutSim.Leg(60, 1.0)), startEle = 2400.0))) e.onFix(f)
        val t = ReadoutSim.T0 + 59_000
        assertEquals(ValueState.HIDDEN, e.readout(t).elevation.state)
        assertEquals(ValueState.SHOWN, e.height(t).value.state)
        assertEquals(2400.0, e.height(t).value.value!!, 15.0)
        val before = e.height(t).anchor
        e.pin(null, 2450.0, 5.0, t)
        assertNotEquals(before, e.height(t).anchor)
    }
}
