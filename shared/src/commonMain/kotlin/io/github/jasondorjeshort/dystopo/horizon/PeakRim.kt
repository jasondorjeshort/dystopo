package io.github.jasondorjeshort.dystopo.horizon

import io.github.jasondorjeshort.dystopo.dem.PeakView
import io.github.jasondorjeshort.dystopo.gpx.TrackStats
import kotlin.math.PI
import kotlin.math.atan
import kotlin.math.max

/**
 * Which named peaks the Horizon view shows (T308; T309 the owner's correction of 2026-11-20: "if there's a MUCH closer
 * peak just barely out of sight we definitely want to show it"). Which of them the plot names, and where, is
 * [HorizonLabels]' ranking and placement; this object turns peaks into its labels.
 *
 * **Candidates** ([candidates]): every peak tested (within the plot's 30 km) that is in sight ([PeakView.visible], or no
 * blocker marched: `clearanceDeg` +90) or only just out of sight, hidden by no more than [HIDDEN_M] of height:
 * `clearanceDeg >= -atan(HIDDEN_M / distanceM)`. A height, not an angle: DEM cells and shaved tops are tens of metres off
 * at any distance, where an angle would forgive 17 m at 500 m and 870 m at 25 km. Listed closest first. The highest
 * skyline peak ([summit]) is the dominant label (Mount Rainier from Paradise).
 */
object PeakRim {
    /** A peak hidden by no more than this height (metres) at its distance is "just out of sight" and still shown. */
    const val HIDDEN_M = 60.0

    /** The skyline peaks, clockwise from true north. */
    fun skyline(peaks: List<PeakView>): List<PeakView> = peaks.filter { it.skyline }.sortedWith(compareBy({ it.bearingDeg }, { it.distanceM }))

    /** The angle (degrees, negative) a peak at [distanceM] may be hidden by and still count as just out of sight. */
    fun hiddenLimitDeg(distanceM: Double): Double = -atan(HIDDEN_M / max(distanceM, 1.0)) * 180 / PI

    /** In sight: the line of sight clears its top, or nothing was marched before it (`clearanceDeg` +90). */
    fun inSight(p: PeakView): Boolean = p.visible || p.clearanceDeg >= 90.0

    /** Shown: in sight or just out of sight. */
    fun isCandidate(p: PeakView): Boolean = inSight(p) || p.clearanceDeg >= hiddenLimitDeg(p.distanceM)

    /**
     * T514: a candidate of the last layout stays one while hidden by no more than this height (the finding's hysteresis: in
     * at [HIDDEN_M], out past this), so a small move does not drop it and bring it back.
     */
    const val HIDDEN_STAY_M = 90.0

    /** T514: a candidate of the last layout ([stay], by [key]) stays one to [HIDDEN_STAY_M]. */
    fun stays(p: PeakView): Boolean = inSight(p) || p.clearanceDeg >= -atan(HIDDEN_STAY_M / max(p.distanceM, 1.0)) * 180 / PI

    /** The candidates, closest first (the list's order); T514: those of [stay] (keys) held to [HIDDEN_STAY_M]. */
    fun candidates(peaks: List<PeakView>, stay: Set<String> = emptySet()): List<PeakView> =
        peaks.filter { isCandidate(it) || (stay.isNotEmpty() && key(it) in stay && stays(it)) }.sortedWith(compareBy({ it.distanceM }, { it.bearingDeg }))

    /** The highest skyline peak of the view (by elevation; nearer first on a tie), or null when none stands on the skyline. */
    fun summit(peaks: List<PeakView>): PeakView? = peaks.filter { it.skyline }.minWithOrNull(compareByDescending<PeakView> { it.eleM }.thenBy { it.distanceM })

    /**
     * T408: from the air nothing stands on the skyline (it is the far ground below the level), so the dominant label is the
     * highest candidate in sight (Mount Rainier from 10 km up 40 km west of it), nearer first on a tie; null for none.
     */
    fun highest(candidates: List<PeakView>): PeakView? =
        candidates.filter(::inSight).minWithOrNull(compareByDescending<PeakView> { it.eleM }.thenBy { it.distanceM })

    /**
     * T408: [aloft] (a horizon swept from the air) makes the [highest] candidate the dominant label when no peak stands on
     * the skyline.
     * The candidates as [HorizonLabel]s (closest first), [PeakView] as each one's `ref`: the clearance 0 or more while in
     * sight (a visible peak's tolerance may leave it a hair negative), the prominence the elevation over the median of the
     * other candidates within [HorizonLabels.PROMINENCE_NEAR_M] (no prominence in the map's peaks), the summit dominant.
     */
    fun labels(peaks: List<PeakView>, aloft: Boolean = false, prev: SkyNames.State? = null): List<HorizonLabel> {
        val c = candidates(peaks, prev?.candidates.orEmpty())
        var top = summit(peaks) ?: if (aloft) highest(c) else null
        // T514: the dominant name is kept unless beaten by [SkyNames.DOMINANT_KEEP_M].
        prev?.dominant?.let { k ->
            val was = c.firstOrNull { key(it) == k }
            if (was != null && top != null && was !== top && (summit(peaks) == null || was.skyline || aloft) && top.eleM <= was.eleM + SkyNames.DOMINANT_KEEP_M) top = was
        }
        // T514 (the finding's cause 3): the prominence stand-in counts every peak read within 5 km, not the candidates only,
        // so it does not jump when a neighbour drops in or out of sight.
        return c.map { p ->
            val near = near(peaks, p).map { it.eleM }
            HorizonLabel(
                p.peak.name, LabelKind.PEAK, p.markBearingDeg, p.markAngleDeg, p.distanceM, // T437: the mark on the drawn skyline
                if (inSight(p)) max(p.clearanceDeg, 0.0) else p.clearanceDeg,
                p.eleM, HorizonLabels.prominence(p.eleM, near), dominant = p === top, ref = p, key = key(p),
            )
        }
    }

    /** T514: the peaks of [all] within [HorizonLabels.PROMINENCE_NEAR_M] of [p], [p] left out (a cheap box first). */
    private fun near(all: List<PeakView>, p: PeakView): List<PeakView> {
        val dLat = HorizonLabels.PROMINENCE_NEAR_M / 111_000.0
        val dLon = dLat / kotlin.math.cos(p.peak.lat * PI / 180).coerceAtLeast(0.05)
        return all.filter {
            it !== p && kotlin.math.abs(it.peak.lat - p.peak.lat) <= dLat && kotlin.math.abs(it.peak.lon - p.peak.lon) <= dLon &&
                TrackStats.distanceM(it.peak.lat, it.peak.lon, p.peak.lat, p.peak.lon) <= HorizonLabels.PROMINENCE_NEAR_M
        }
    }

    /** T514: a peak's [HorizonLabel.key]: its name and node to about 10 m ([SkyNames.key]). */
    fun key(p: PeakView): String = SkyNames.key(p.peak.name, p.peak.lat, p.peak.lon)
}
