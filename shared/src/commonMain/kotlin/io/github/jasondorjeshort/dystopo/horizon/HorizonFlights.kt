package io.github.jasondorjeshort.dystopo.horizon

import io.github.jasondorjeshort.dystopo.aircraft.AircraftGeo
import io.github.jasondorjeshort.dystopo.aircraft.AircraftNow
import io.github.jasondorjeshort.dystopo.dem.Horizon
import io.github.jasondorjeshort.dystopo.dem.HorizonProfile
import io.github.jasondorjeshort.dystopo.dem.RayMarch
import io.github.jasondorjeshort.dystopo.dem.Terrain
import io.github.jasondorjeshort.dystopo.geo.WebMercator
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.tan

/**
 * T312: the Horizon view's "Sky range" setting (ADR 0044: the apps split, the finding
 * `docs/findings/2026-11-20-aircraft-layer-sources-and-display.md` recommends it): which aircraft the Flights layer draws.
 * [OVERHEAD]: above [HorizonFlights.OVERHEAD_DEG] (the finding's 45°, one app's "Overhead" preset); [NEAR]: within
 * [HorizonFlights.NEAR_M] along the ground (50 km, a first guess); [ALL] (the default, the finding): every aircraft the feed
 * reports around the phone. T499: looking down ([admits]' `down`) [OVERHEAD] mirrors below: 45° and more under the level.
 */
enum class SkyRange(val key: String, val label: String) {
    OVERHEAD("overhead", "Overhead"),
    NEAR("near", "Near"),
    ALL("all", "All");

    /**
     * Whether an aircraft at [elevationDeg] above the horizontal and [distanceM] along the ground is in this range; T499:
     * [down], the view looking down, where Overhead is its mirror (at least [HorizonFlights.OVERHEAD_DEG] below the level).
     */
    fun admits(elevationDeg: Double, distanceM: Double, down: Boolean = false): Boolean = when (this) {
        OVERHEAD -> if (down) elevationDeg <= -HorizonFlights.OVERHEAD_DEG else elevationDeg >= HorizonFlights.OVERHEAD_DEG
        NEAR -> distanceM <= HorizonFlights.NEAR_M
        ALL -> true
    }

    companion object {
        val DEFAULT = ALL
        fun of(s: String): SkyRange? = entries.firstOrNull { it.key == s.trim().lowercase() }
    }
}

/** T312: a point on the sky plot: a true bearing and an elevation angle (degrees). */
data class SkyPoint(val bearingDeg: Double, val elevationDeg: Double)

/**
 * T312: one aircraft on the Horizon view's plot: [aircraft] as T311's tracker draws it now, seen from the plot's observer
 * at [bearingDeg] and [elevationDeg] (T311's [AircraftGeo.elevationAngleDeg], the earth's curvature in), [distanceM]
 * along the ground; [hidden] behind the terrain ([HorizonFlights.hiddenByTerrain]), [stale] its position older than T311's
 * `AircraftRules.staleS(refreshS)` (T316: the tracker's rule, scaled with the refresh interval); drawn [hollow] when either; [label] "call sign > destination code"; [tail] its positions of the
 * last [HorizonFlights.TAIL_S], oldest first, ending at the dot; [horizonDeg] the terrain's angle at its bearing (null: no profile).
 */
data class SkyFlight(
    val aircraft: AircraftNow,
    val bearingDeg: Double,
    val elevationDeg: Double,
    val distanceM: Double,
    val horizonDeg: Double?,
    val hidden: Boolean,
    val stale: Boolean,
    val label: String,
    val tail: List<SkyPoint>,
    /** The tail's span in seconds (its oldest point to now). */
    val tailS: Double,
) {
    val hollow: Boolean get() = hidden || stale
    val hex: String get() = aircraft.hex
}

/**
 * T312: the Horizon view's Flights layer, pure: T311's aircraft ([AircraftNow], memory only) placed on the sky plot from the
 * plot's own observer, the terrain's hiding tested on the plot's own [HorizonProfile], the "Sky range" filter, the tails, the
 * labels and the list's order (closest first, as the Peaks list).
 *
 * **Observer:** with a profile, its point and `groundM + observerHeightM` (the height the profile's angles were swept from,
 * so the hiding test compares like with like); without one, the phone's fix. T531 (ADR 0085's specification section 1):
 * the app passes the resolved view location's eye always (`ViewFix.eyeM`, the profile's ground plus eye height, or the
 * altitude aloft; sea level plus eye height where no ground is held), never the phone's fix away from it.
 *
 * **Hidden** ([hiddenByTerrain]): below the terrain's angle at the aircraft's bearing **and** farther than the ridge that
 * makes that angle (`HorizonProfile.distanceAt`): a helicopter below the ridge line but nearer than the ridge is in sight.
 * The profile's angles carry terrestrial refraction (`Horizon.REFRACTION_K`), so the aircraft's angle is raised by the same
 * bending ([refractionDeg], k θ / 2) for the test only; the dot stands at T311's geometric angle (0.02° apart at 30 km).
 *
 * **Looking down** (T499; the owner, 2026-12-07: "Should be able to see flights below me though"): the layer holds the
 * aircraft below the level ([of]'s `down`; those above stay on the looking-up view), Sky range's Overhead mirrored. From the
 * air the skyline is the far edge of the land, never the ridge in front of a low aircraft, so the profile cannot say what
 * hides it: given the sweep's [Terrain], a target below the skyline is tested along its own ray ([hiddenOver]).
 */
object HorizonFlights {
    /** The "Overhead" sky range: above this elevation angle (degrees; the finding's 45°). */
    const val OVERHEAD_DEG = 45.0

    /** The "Near" sky range: within this distance along the ground (metres; a first guess). */
    const val NEAR_M = 50_000.0

    /** The tail behind each dot (seconds; the finding's 60 to 90 s, tar1090's 90 s, T311's trail). */
    const val TAIL_S = 90.0

    /** Where the plot looks from: a point and its eye height above EGM2008 (metres). */
    data class Eye(val lat: Double, val lon: Double, val heightM: Double) {
        companion object {
            /** The profile's own point and height. */
            fun of(p: HorizonProfile) = Eye(p.lat, p.lon, p.groundM + p.observerHeightM)
        }
    }

    /** The refraction's lift of a target [groundM] away (degrees): k θ / 2, the profile's coefficient. */
    fun refractionDeg(groundM: Double, k: Double = Horizon.REFRACTION_K): Double = k * (groundM / AircraftGeo.R) / 2 * 180 / PI

    /**
     * Whether a target at [elevationDeg] (geometric), [distanceM] along the ground toward [bearingDeg], is hidden by [profile]'s
     * terrain: its apparent angle below the terrain's and farther than the ridge's distance.
     */
    fun hiddenByTerrain(profile: HorizonProfile, bearingDeg: Double, elevationDeg: Double, distanceM: Double): Boolean =
        elevationDeg + refractionDeg(distanceM) < profile.angleAt(bearingDeg) && distanceM > profile.distanceAt(bearingDeg)

    /** The plot's label: "UAL123 > DEN" with a plausible route, the call sign alone without one. */
    fun label(a: AircraftNow): String {
        val dest = a.route?.takeIf { it.plausible }?.destination?.code
        return if (dest != null) "${a.title} > $dest" else a.title
    }

    /**
     * T499: whether a target at [elevationDeg] (geometric), [distanceM] along the ground toward [bearingDeg], is hidden by the
     * ground in front of it in [terrain], the terrain [profile] was swept over, seen from the profile's eye: above the skyline
     * nothing on the ray stands higher (in sight); below it, its own ray ([RayMarch], no refinement) up to a little short of
     * it ([HIDE_MARGIN] of the distance, at least two of the finest cells: the ground under a low helicopter) must stay under
     * its line of sight. Its angle is raised by the refraction as in [hiddenByTerrain].
     */
    fun hiddenOver(terrain: Terrain, profile: HorizonProfile, bearingDeg: Double, elevationDeg: Double, distanceM: Double): Boolean {
        val apparent = elevationDeg + refractionDeg(distanceM)
        if (apparent >= profile.angleAt(bearingDeg)) return false
        val mpp = WebMercator.metersPerPixel(profile.lat, terrain.zoom, terrain.tileSize)
        val stopAt = minOf(distanceM - max(distanceM * HIDE_MARGIN, 2 * mpp), profile.rangeM)
        if (stopAt <= mpp) return false
        val target = tan(apparent * PI / 180)
        val b = bearingDeg * PI / 180
        val march = RayMarch(terrain, profile.rangeM, Horizon.STEP_GROWTH, Horizon.REFRACTION_K)
        val best = march.maxTangent(
            terrain.gx(profile.lon), terrain.gy(profile.lat), profile.groundM + profile.observerHeightM, sin(b), cos(b), 1 / mpp, mpp,
            stopTan = target, rangeM = stopAt,
        )
        return best >= target
    }

    /** T499: the share of a target's distance short of it the ray stops at ([hiddenOver]). */
    const val HIDE_MARGIN = 0.02

    /**
     * [aircraft] on the plot seen from [eye] (null: none drawn), hidden by [profile] (null: none hidden), within [range], at
     * [nowMs]: closest first. An aircraft on the ground is left out ([onGround]); one with no altitude has no angle and is left
     * out too ([unplaced] counts them). T499: [down], the view looking down: only those below the level, Overhead mirrored;
     * with [terrain] (the sweep's, the profile's own) a target below the skyline is tested along its own ray ([hiddenOver]).
     */
    fun of(
        aircraft: List<AircraftNow>, eye: Eye?, profile: HorizonProfile?, range: SkyRange, nowMs: Long,
        down: Boolean = false, terrain: Terrain? = null,
    ): List<SkyFlight> {
        eye ?: return emptyList()
        val from = nowMs - (TAIL_S * 1000).toLong()
        return aircraft.mapNotNull { a ->
            if (onGround(a)) return@mapNotNull null
            val h = a.altitudeM ?: return@mapNotNull null
            val d = AircraftGeo.distanceM(eye.lat, eye.lon, a.lat, a.lon)
            val b = AircraftGeo.bearingDeg(eye.lat, eye.lon, a.lat, a.lon)
            val e = AircraftGeo.elevationAngleDeg(d, eye.heightM, h)
            if (down && e >= 0) return@mapNotNull null // T499: above the level it stays on the looking-up view
            if (!range.admits(e, d, down)) return@mapNotNull null
            val pts = a.trail.filter { it.atMs >= from }
            val tail = pts.mapNotNull { p ->
                val ph = p.altitudeM ?: h
                val pd = AircraftGeo.distanceM(eye.lat, eye.lon, p.lat, p.lon)
                SkyPoint(AircraftGeo.bearingDeg(eye.lat, eye.lon, p.lat, p.lon), AircraftGeo.elevationAngleDeg(pd, eye.heightM, ph))
            }
            SkyFlight(
                a, b, e, d, profile?.angleAt(b),
                profile?.let { p -> if (terrain != null) hiddenOver(terrain, p, b, e, d) else hiddenByTerrain(p, b, e, d) } ?: false, a.stale, label(a), tail,
                pts.firstOrNull()?.let { (nowMs - it.atMs) / 1000.0 } ?: 0.0,
            )
        }.sortedWith(compareBy<SkyFlight> { it.distanceM }.thenBy { it.hex })
    }

    /**
     * T531 (ADR 0085 rule 7): [a] with its distance, bearing and angle measured from [eye] as [of] measures them, for a sky
     * view's card: the tracker's own are from the phone, which a view standing at a chosen point is not. No [eye]: as given.
     */
    fun seenFrom(a: AircraftNow, eye: Eye?): AircraftNow {
        eye ?: return a
        val d = AircraftGeo.distanceM(eye.lat, eye.lon, a.lat, a.lon)
        return a.copy(
            distanceM = d, bearingDeg = AircraftGeo.bearingDeg(eye.lat, eye.lon, a.lat, a.lon),
            elevationDeg = a.altitudeM?.let { AircraftGeo.elevationAngleDeg(d, eye.heightM, it) },
        )
    }

    /** On the ground (the feed's word or the altitude's kind): left out of the layer and the list (the owner, 2026-11-20). */
    fun onGround(a: AircraftNow): Boolean = a.report.onGround || a.altitudeKind == io.github.jasondorjeshort.dystopo.aircraft.AltitudeKind.GROUND

    /** How many of [aircraft] are in the air with no altitude, so no angle (the route's count). */
    fun unplaced(aircraft: List<AircraftNow>): Int = aircraft.count { !onGround(it) && it.altitudeM == null }

    /**
     * The flights as labels for [HorizonLabels]' second pass ([LabelKind.AIRCRAFT], [SkyFlight] as each one's `ref`): the
     * clearance its angle over the terrain's at its bearing (+90 with no profile; negative when hidden), its altitude as the
     * elevation, no prominence.
     */
    fun labels(flights: List<SkyFlight>): List<HorizonLabel> = flights.map { f ->
        val clearance = when {
            f.horizonDeg == null -> 90.0
            f.hidden -> minOf(f.elevationDeg - f.horizonDeg, -0.01)
            else -> maxOf(f.elevationDeg - f.horizonDeg, 0.0)
        }
        HorizonLabel(f.label, LabelKind.AIRCRAFT, f.bearingDeg, f.elevationDeg, f.distanceM, clearance, f.aircraft.altitudeM ?: 0.0, 0.0, ref = f)
    }
}
