package io.github.jasondorjeshort.dystopo.horizon

import kotlin.math.exp

/**
 * T329: the Panorama's attitude filter, wave 46's choice (c), as a pure step function: [step] takes the state before, a
 * sample of the rotation vector ([Quat], before the display's rotation and the declination) and its time, and returns
 * the state after. Nothing here reads a clock.
 *
 * - **The filter** works on the rotation itself: each sample pulls the filtered attitude toward it along the shorter arc
 *   by 1 - exp(-dt / tau), a first-order lag. The time constant follows the speed of the turn: [TAU_MOVING_MS] while
 *   moving, [TAU_STILL_MS] when nearly still. The speed is read from the gap between the sample and the filtered
 *   attitude (a lag's steady gap is the speed times tau): at or under [STILL_GAP_DEG] tau is the still one, at or over
 *   [MOVING_GAP_DEG] the moving one, straight between. A gap over [MOVING_GAP_DEG] is a turn, never noise: a still
 *   phone's rotation vector shakes by tenths of a degree.
 * - **The drawn aim rests**: once the filtered attitude has stayed within [REST_DEG] of where its still spell began for
 *   [REST_MS], [State.resting] is true and [State.drawn] stays at the attitude it rested at, so the view is not rebuilt and
 *   the names are placed; it leaves when the filtered attitude moves more than [REST_DEG] from there.
 * - A sample more than [RESET_MS] after the one before (the view paused, the sensor stopped), or the first, starts again
 *   at that sample.
 *
 * The constants are first values (the survey of 2026-11-22 found none published for this use), checked on a simulated
 * attitude with jitter; a real phone tunes them later (`GET /panorama`'s figures). T497 (ADR 0083 decision 3): the rest and
 * the lag are [Params] of [step], the constants its defaults, so the Panorama over a live image can be tuned on the phone
 * (`POST /panorama?filterRest=&filterLagMs=`).
 */
object AttitudeFilter {
    /** The time constant while the phone turns, ms: 90% of a quarter turn's step in 10 samples at 20 ms (184 ms). */
    const val TAU_MOVING_MS = 80.0

    /** The time constant when nearly still, ms: at 20 ms samples it cuts a still phone's jitter to about a fifth. */
    const val TAU_STILL_MS = 300.0

    /** At or under this gap between the sample and the filtered attitude the phone is nearly still, degrees (3.3 °/s at [TAU_STILL_MS]). */
    const val STILL_GAP_DEG = 1.0

    /** At or over this gap it is turning, degrees (about 13 °/s at [TAU_STILL_MS], 50 °/s at [TAU_MOVING_MS]). */
    const val MOVING_GAP_DEG = 4.0

    /** The drawn aim rests within this many degrees (choice (c)). */
    const val REST_DEG = 0.3

    /** ... once the filtered attitude has stayed within [REST_DEG] this long, ms (choice (c)). */
    const val REST_MS = 150.0

    /** A sample after a gap longer than this starts the filter again at it, ms. */
    const val RESET_MS = 500.0

    /**
     * The filter's state: [filtered] the attitude after the last sample at [timeNanos]; [anchor] where the current still
     * spell began (at [anchorNanos]) or, while [resting], the attitude it rests at; [drawn] what the view draws ([anchor]
     * while resting, else [filtered]); [tauMs] the time constant the last step used.
     */
    data class State(
        val filtered: Quat, val timeNanos: Long, val anchor: Quat, val anchorNanos: Long, val resting: Boolean, val tauMs: Double,
    ) {
        val drawn: Quat get() = if (resting) anchor else filtered
    }

    /**
     * T497: the filter's rest and lag: [restDeg] and [restMs] as [REST_DEG] and [REST_MS]; [lagMs] the time constant while
     * the phone turns ([TAU_MOVING_MS]) and [stillLagMs] the one when nearly still ([TAU_STILL_MS]).
     */
    data class Params(
        val restDeg: Double = REST_DEG, val restMs: Double = REST_MS, val lagMs: Double = TAU_MOVING_MS, val stillLagMs: Double = TAU_STILL_MS,
    ) {
        init {
            require(restDeg >= 0 && restMs >= 0 && lagMs > 0 && stillLagMs > 0) { "the rest must be at least 0 and the lags above 0" }
        }
    }

    /** The defaults (wave 46's constants). */
    val DEFAULT = Params()

    /** The time constant for a gap of [gapDeg] between the sample and the filtered attitude, ms. */
    fun tauMs(gapDeg: Double, p: Params = DEFAULT): Double = when {
        gapDeg <= STILL_GAP_DEG -> p.stillLagMs
        gapDeg >= MOVING_GAP_DEG -> p.lagMs
        else -> p.stillLagMs + (p.lagMs - p.stillLagMs) * (gapDeg - STILL_GAP_DEG) / (MOVING_GAP_DEG - STILL_GAP_DEG)
    }

    /**
     * The state after [sample] at [timeNanos] (a sensor event's clock, nanoseconds) given [prev] (null: the first sample).
     * A sample that is no rotation ([Quat.isRotation] false: zero length, or a value not finite) is skipped: [prev] is
     * returned as it was (null before the first good sample), so it never reaches the state. T497: [p] the rest and lag.
     */
    fun step(prev: State?, sample: Quat, timeNanos: Long, p: Params = DEFAULT): State? {
        if (!sample.isRotation) return prev
        val q = sample.normalized()
        val dtMs = prev?.let { (timeNanos - it.timeNanos) / 1e6 }
        if (prev == null || dtMs == null || dtMs > RESET_MS || dtMs < 0) return State(q, timeNanos, q, timeNanos, false, p.stillLagMs)
        if (dtMs == 0.0) return prev
        val tau = tauMs(prev.filtered.angleDegTo(q), p)
        val filtered = prev.filtered.slerpToward(q, 1 - exp(-dtMs / tau))
        return if (prev.resting) {
            if (filtered.angleDegTo(prev.anchor) > p.restDeg) State(filtered, timeNanos, filtered, timeNanos, false, tau)
            else State(filtered, timeNanos, prev.anchor, prev.anchorNanos, true, tau)
        } else if (filtered.angleDegTo(prev.anchor) > p.restDeg) {
            State(filtered, timeNanos, filtered, timeNanos, false, tau)
        } else if ((timeNanos - prev.anchorNanos) / 1e6 >= p.restMs) {
            // Rests at the attitude it has now, so the drawing does not step back to where the spell began.
            State(filtered, timeNanos, filtered, timeNanos, true, tau)
        } else {
            State(filtered, timeNanos, prev.anchor, prev.anchorNanos, false, tau)
        }
    }
}
