package io.github.jasondorjeshort.dystopo.horizon

import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.tan

/**
 * T415: when a view that follows a moving fix (the Horizon view, the Panorama, the List, the view looking down) sweeps its
 * skyline again: the research of 2026-11-22's tiers 1 and 2 (`docs/findings/2026-11-22-research-for-the-clock-the-moving-
 * horizon-and-the-full-screen-panorama.md`). Pure.
 *
 * - **The distance** ([moveThresholdM]): a ridge at range r turns about d/r radians in bearing when the observer moves d,
 *   so the skyline is swept again once the move would turn the nearest significant ridge ([nearestRidgeM]) by [SHIFT_DEG]:
 *   about r times tan([SHIFT_DEG]), never under [FLOOR_M] (the old fixed step, `Gnss.HORIZON_MOVE_M`) nor over [CAP_M].
 * - **The time** ([intervalMs], [waitMs]): one sweep at a time, the next starting no sooner than [INTERVAL_FACTOR] times
 *   the last sweep's measured time after the last start, never under [MIN_INTERVAL_MS]; while Flying never under
 *   [FLYING_INTERVAL_MS], so a fix at 250 m/s sweeps on time (every few seconds), not on every fix past the distance.
 */
object SweepPacing {
    /** The shortest move that sweeps again, metres (the old fixed step). */
    const val FLOOR_M = 100.0

    /** The longest move a kept skyline answers, metres (a skyline of far ridges alone still moves its near ground). */
    const val CAP_M = 1_000.0

    /** The bearing the nearest ridge may turn before a new sweep, degrees. */
    const val SHIFT_DEG = 1.0

    /** The least time between two sweeps' starts, ms. */
    const val MIN_INTERVAL_MS = 1_000L

    /** The interval is this many times the last sweep's time. */
    const val INTERVAL_FACTOR = 1.5

    /** While Flying the least time between two sweeps' starts, ms (the sweep aloft reads 200 km of coarse terrain). */
    const val FLYING_INTERVAL_MS = 5_000L

    /** The share of the bearings nearer than the nearest "significant" ridge (one rock on one bearing is not the skyline). */
    const val NEAR_SHARE = 0.1

    /**
     * The nearest significant ridge, metres: the distance of the bearing at the [NEAR_SHARE] quantile of the skyline's
     * distances (bearings without a ridge, distance 0 or not finite, left out), or null when no bearing has one.
     */
    fun nearestRidgeM(distanceM: DoubleArray): Double? {
        val d = distanceM.filter { it > 0 && it.isFinite() }.sorted()
        if (d.isEmpty()) return null
        return d[((d.size - 1) * NEAR_SHARE).toInt()]
    }

    /** How far the observer may move before the skyline with its nearest ridge at [nearestRidgeM] is swept again, metres. */
    fun moveThresholdM(nearestRidgeM: Double?): Double =
        if (nearestRidgeM == null) FLOOR_M else (nearestRidgeM * tan(SHIFT_DEG * PI / 180)).coerceIn(FLOOR_M, CAP_M)

    /** The least time between two sweeps' starts after a sweep that took [lastSweepMs] (null: none yet), ms. */
    fun intervalMs(lastSweepMs: Long?, flying: Boolean): Long =
        max(if (flying) FLYING_INTERVAL_MS else MIN_INTERVAL_MS, ceil((lastSweepMs ?: 0L) * INTERVAL_FACTOR).toLong())

    /** How long a sweep asked for at [nowMs] waits after the last start at [lastStartMs] (null: none yet), ms; 0 to start now. */
    fun waitMs(nowMs: Long, lastStartMs: Long?, intervalMs: Long): Long =
        if (lastStartMs == null) 0L else max(0L, lastStartMs + intervalMs - nowMs)
}
