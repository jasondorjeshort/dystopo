package io.github.jasondorjeshort.dystopo.horizon

import io.github.jasondorjeshort.dystopo.dem.Horizon
import io.github.jasondorjeshort.dystopo.geo.MercatorWindow
import kotlin.math.max

/**
 * T532 (ADR 0085 stage 2): how the Panorama and the Sky list sweep at the view location's height, pure
 * (`PanoramaHeightSweepTest`). From 300 m above the ground ([LookDown.aloft]) they read and reach what the Horizon view
 * aloft does (`Horizon.windowsAloft`, [LookDown.RANGE_M] of land, [LookDown.NAMES_M] of names), whatever the view range;
 * below it the view range, the eye at its height above the ground.
 *
 * - **The time cap** ([CAP_MS], [FAR_LEAST_MS]): the sweep's cost hardly depends on the reach (a ray's steps grow with the
 *   distance), so the cap is on the terrain read. The near land (the fine and the middle window, [NEAR_LAND_M]) is read
 *   first, and when the far window is not read in [farWaitMs], the near land is drawn meanwhile and the place line says how
 *   far ([ViewLocationPlaceLine.landTo]); the far land is swept and drawn when its read ends.
 * - **When it sweeps again**: past [LookDown.moveThresholdM] (30 % of the height above the ground) and no sooner than
 *   [paceMs] after the last, so a cruise at 10,000 m makes at most five places a minute over high ground too.
 * - **The steps** ([steps]): a place that will only be drawn once complete skips the coarse step.
 */
object PanoramaReach {
    /** How far the land reaches while the far window is still being read: the middle window's edge, metres. */
    const val NEAR_LAND_M = Horizon.ALOFT_MID_M

    /**
     * The time after a place's start at which the near land is drawn without the far window, ms. T532, emulator: tiles held,
     * all three windows are read in 0.5 to 0.7 s, so it never bites; at a new place online the near land alone took 3 to 30 s
     * and the far window 0.1 to 2.4 s more, so there [FAR_LEAST_MS] decides.
     */
    const val CAP_MS = 6_000L

    /**
     * The far window's least time, ms, when the near land itself was read near or past [CAP_MS]: above the 0.1 to 2.4 s it
     * takes online, since a capped place is swept twice (some 2 s more). So the cap bites on a slow connection.
     */
    const val FAR_LEAST_MS = 3_000L

    /** How long to wait for the far window once the near land is read, [elapsedMs] after the place's start, ms. */
    fun farWaitMs(elapsedMs: Long): Long = max(CAP_MS - elapsedMs, FAR_LEAST_MS)

    /** The least time between two places aloft per metre of height above the ground, ms, and its bounds ([paceMs]). */
    const val PACE_MS_PER_M = 2.0
    const val PACE_MAX_MS = 12_000L

    /** The coarsest-to-finest bound of the steps that keep the record of the visible ground (ADR 0087 item 2), degrees. */
    const val RECORD_MIN_STEP_DEG = 0.5

    /** The windows aloft that are read first (the land to [NEAR_LAND_M]). */
    fun nearWindows(lat: Double, lon: Double, zoom: Int): List<Pair<MercatorWindow, Double>> = Horizon.windowsAloft(lat, lon, zoom, NEAR_LAND_M)

    /** All the windows aloft (the land to [LookDown.RANGE_M]), as the Horizon view's. */
    fun windows(lat: Double, lon: Double, zoom: Int): List<Pair<MercatorWindow, Double>> = Horizon.windowsAloft(lat, lon, zoom, LookDown.RANGE_M)

    /**
     * Whether a place kept for the altitude [keptAltM], swept [heightM] above the ground, answers one at [altM] (null: on
     * the ground at eye height, for both). A height the user set ([exact], a chosen point's) only the same (ADR 0085 rule
     * 6); the fix's within [LookDown.sameHeight]'s band.
     */
    fun sameHeight(keptAltM: Double?, altM: Double?, heightM: Double?, exact: Boolean): Boolean =
        if (exact) keptAltM == altM else LookDown.sameHeight(keptAltM, altM, heightM)

    /**
     * How far the fix may move before the place is swept again, metres: aloft by the height above the ground [heightM]
     * ([LookDown.moveThresholdM]), else by the nearest ridge ([SweepPacing.moveThresholdM]).
     */
    fun moveThresholdM(heightM: Double?, nearestRidgeM: Double?): Double =
        if (LookDown.aloft(heightM)) LookDown.moveThresholdM(heightM) else SweepPacing.moveThresholdM(nearestRidgeM)

    /** The least time between two places' starts at [heightM] above the ground, ms: 12 s from 6,000 m up, 5 s at 2,500 m, 0 on the ground. */
    fun paceMs(heightM: Double?): Long =
        if (!LookDown.aloft(heightM)) 0L else (heightM!! * PACE_MS_PER_M).toLong().coerceIn(SweepPacing.FLYING_INTERVAL_MS, PACE_MAX_MS)

    /** The least time between two of the fix's places, ms: [SweepPacing.intervalMs] and [paceMs], the longer. */
    fun intervalMs(lastMs: Long?, flying: Boolean, heightM: Double?): Long = max(SweepPacing.intervalMs(lastMs, flying), paceMs(heightM))

    /**
     * The steps of [asked] (degrees) to sweep for a place at an altitude: all of them for one drawn as it comes (coarse
     * first); without the coarse ones when it is drawn only once complete ([behind]) or its finest step is swept already
     * ([have]), as long as the finest keeps the record.
     */
    fun steps(asked: List<Double>, behind: Boolean, have: Collection<Double>): List<Double> {
        val finest = asked.minOrNull() ?: return asked
        return if (finest >= RECORD_MIN_STEP_DEG && (behind || finest in have)) listOf(finest) else asked
    }

    /**
     * Whether the fix's next place replaces the one drawn: a complete one does, but one with the near land alone ([capped])
     * only where the one drawn has no more ([shownCapped]) (else the far land would vanish and return).
     */
    fun replaces(complete: Boolean, capped: Boolean, shownCapped: Boolean): Boolean = complete && (!capped || shownCapped)
}
