package io.github.jasondorjeshort.dystopo.horizon

import io.github.jasondorjeshort.dystopo.dem.Horizon
import io.github.jasondorjeshort.dystopo.model.Activity
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.max

/**
 * T408: the Horizon view turned over, looking down from the air (pass two of the window-seat idea; the owner, 2026-11-20:
 * "an inversion of the current horizon mode: looking down instead of up ... the same view, just flipped"). Pure.
 *
 * - **The flip** ([down]): the view looks down by itself while the activity is Flying (picked or remembered; there is no
 *   flying detector), and a toggle on the view overrides it for the session.
 * - **The plot** ([plotFraction]): up, the rim is the level and the centre the zenith; down, the rim is the level and the
 *   centre the nadir, the rings angles below the level. Whatever stands on the other side of the level sits on the rim.
 * - **Aloft** ([aloft]): an observer at least [AIR_MIN_M] above the ground stands at its altitude, not at eye height, and
 *   the sweep reaches [RANGE_M] over coarse terrain (`Horizon.windowsAloft`), the names [NAMES_M] (from the open maps and
 *   the downloaded areas only: no online peak read at that range, ADR 0060's limits).
 * - **The cache** ([moveThresholdM], [sameHeight]): a kept horizon answers a call within a distance that grows with the
 *   height (100 m on foot is a sweep every 0.4 s at 250 m/s) and within a height band.
 * - **Past the level** ([beyondDeg], T424; the owner, 2026-12-02: "we draw nothing below 0 degrees ... we want to show the
 *   full horizon regardless"): the rim is no longer the level but [beyondDeg] past it, the lowest skyline in view (the
 *   highest looking down) plus [BEYOND_MARGIN_DEG]; the level is a ring inside the rim. From a summit the land below 0°
 *   is drawn and its peaks named; looking down from the ground the land above the level is.
 */
object LookDown {
    /** The terrain sweep's reach aloft, metres (fixed: the task's cap). */
    const val RANGE_M = 200_000.0

    /** The peak names' reach aloft, metres (fixed: the task's cap). */
    const val NAMES_M = 120_000.0

    /** Below this height above the ground (metres) the observer stands at eye height as on foot. */
    const val AIR_MIN_M = 300.0

    /** A kept horizon is swept again once the observer is this share of its height above the ground away ([moveThresholdM]). */
    const val MOVE_SHARE = 0.3

    /** Two heights within this share of the height (and at least [HEIGHT_FLOOR_M]) are one for the cache ([sameHeight]). */
    const val HEIGHT_SHARE = 0.05

    /** The height band's floor, metres (GPS altitude jitter on foot). */
    const val HEIGHT_FLOOR_M = 30.0

    /** Whether the view looks down: [override] when the toggle set one for the session, else while the activity is Flying. */
    fun down(activity: Activity, override: Boolean?): Boolean = override ?: (activity == Activity.AIR)

    /** Whether an observer [heightM] above the ground is aloft (the long, coarse sweep from its altitude). */
    fun aloft(heightM: Double?): Boolean = heightM != null && heightM >= AIR_MIN_M

    /** The observer's height above the ground for an altitude [altM] over ground [groundM] (both metres, EGM2008): at least eye height. */
    fun heightAboveGround(altM: Double, groundM: Double): Double = max(Horizon.EYE_HEIGHT_M, altM - groundM)

    /** How far (metres) the observer may move before its horizon is swept again: 100 m on foot, [MOVE_SHARE] of the height aloft. */
    fun moveThresholdM(heightM: Double?): Double = if (aloft(heightM)) max(100.0, MOVE_SHARE * heightM!!) else 100.0

    /** Whether a horizon kept for altitude [keptAltM] answers a call at [altM] (null: on foot, eye height, for both). */
    fun sameHeight(keptAltM: Double?, altM: Double?, heightM: Double? = null): Boolean = when {
        keptAltM == null || altM == null -> keptAltM == null && altM == null
        else -> abs(keptAltM - altM) <= max(HEIGHT_FLOOR_M, HEIGHT_SHARE * (heightM ?: 0.0))
    }

    /**
     * Where an angle [elDeg] above the level (negative below) falls on the round plot, as a share of the rim's radius from
     * the centre: up ([down] false) the rim is 0 degrees and the centre 90 above; down the rim is 0 and the centre 90
     * below. An angle on the other side of the level sits on the rim (1.0).
     */
    fun plotFraction(elDeg: Double, down: Boolean, beyondDeg: Double = 0.0): Double =
        (90 - (if (down) -elDeg else elDeg).coerceIn(-beyondDeg, 90.0)) / (90 + beyondDeg)

    /** T424: the margin (degrees) past the lowest skyline (the highest looking down) the rim stands at ([beyondDeg]). */
    const val BEYOND_MARGIN_DEG = 3.0

    /** T424: the most the rim stands past the level (degrees), so a near cliff never squeezes the sky into the centre. */
    const val BEYOND_MAX_DEG = 30.0

    /**
     * T424: how far past the level (degrees, at least [BEYOND_MARGIN_DEG]) the plot's rim stands for a skyline of
     * [angleDeg] (null: none yet): up, the lowest skyline angle below 0 plus the margin; [down], the highest above 0 plus
     * the margin. Rounded up to a whole degree so the rings hold still while the view follows a moving fix; at most
     * [BEYOND_MAX_DEG].
     */
    fun beyondDeg(angleDeg: DoubleArray?, down: Boolean): Double {
        val past = when {
            angleDeg == null || angleDeg.isEmpty() -> 0.0
            down -> max(0.0, angleDeg.max())
            else -> max(0.0, -angleDeg.min())
        }
        return kotlin.math.ceil(past + BEYOND_MARGIN_DEG).coerceAtMost(BEYOND_MAX_DEG)
    }

    /** T424: the rim's label, the angle it stands at: "−7°" up (below the level), "+4°" down (above it). */
    fun rimLabel(beyondDeg: Double, down: Boolean): String = if (down) "+${beyondDeg.toInt()}°" else "−${beyondDeg.toInt()}°"

    /** The angle the plot's math is drawn with: [elDeg] up, its negation (the depression) down. */
    fun plotAngle(elDeg: Double, down: Boolean): Double = if (down) -elDeg else elDeg

    /**
     * The apparent angle (degrees; negative below the level) of ground at [targetM] seen [distanceM] away from an eye at
     * [eyeM] (metres, EGM2008), with the Earth's curvature less refraction ([Horizon.dropM]): `Viewshed.peaks`' angle.
     */
    fun angleDeg(eyeM: Double, targetM: Double, distanceM: Double, k: Double = Horizon.REFRACTION_K): Double =
        atan((targetM - Horizon.dropM(distanceM, k) - eyeM) / distanceM) * 180 / PI

    /** The rings drawn inside the rim, degrees from the level: the same 30 and 60 both ways. */
    val RINGS = listOf(30.0, 60.0)

    /** A ring's label: "30°" up, "−30°" down (below the level). */
    fun ringLabel(deg: Double, down: Boolean): String = if (down && deg != 0.0) "−${deg.toInt()}°" else "${deg.toInt()}°"
}
