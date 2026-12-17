package io.github.jasondorjeshort.dystopo.nav

import io.github.jasondorjeshort.dystopo.routing.TravelMode
import kotlin.math.max
import kotlin.math.roundToLong

/**
 * Off-route logic without a device (T65, `devtool nav replay`): runs a list of fixes through a
 * [Navigator] on a [NavPath] exactly as the phone does with `POST /nav/start` plus `POST /location/replay`
 * (the fixes' own times decide the off-route timer, so the result does not depend on a replay rate) and
 * reports the events, how far off the line the walk went, the progress and the pace ratio
 * ([Navigator.etaVsPlan]). The phone's alert snooze and stale-fix rules ([AlertSnooze], [FixFreshness])
 * only decide what sounds and which device fixes count; replayed fixes are always used.
 *
 * T519: with a [Replanner] the walker taps "Reroute from here" at each off-route event where the button is offered
 * ([Reroute.offered]): the replanner plans from the fix to the line's end and a found line replaces the followed one
 * through [Navigator.rerouted] (the phone's swap); the report adds `rerouteOffered`, `reroutes` and `replans` (each
 * with its fix, ms, the new line's length and plan time, or the failure's notice) and `finalPath`.
 */
object NavReplay {
    /** One fix: position, its time (epoch ms) and the horizontal accuracy when known. */
    data class Fix(val lat: Double, val lon: Double, val timeMs: Long, val accuracyM: Double? = null)

    /** T519: one replan's answer: the new line (null on a failure, with its [notice]) and how long the plan took. */
    class Replanned(val line: Reroute.Line?, val ms: Long, val notice: String? = null)

    /** T519: plans from the fix ([fromLat], [fromLon]) to ([toLat], [toLon]) in [mode] (`devtool nav replay --reroute`: the pack's router). */
    fun interface Replanner {
        fun replan(fromLat: Double, fromLon: Double, toLat: Double, toLon: Double, mode: TravelMode): Replanned
    }

    /**
     * Runs [fixes] in order; [samples] progress samples (evenly by fix index) go in the report. T519: [replanner] reroutes
     * at each off-route event when [Reroute.offered] ([routeMode], the line's own mode or null for a track; [viaPoints]).
     */
    fun run(
        path: NavPath, fixes: List<Fix>, options: NavOptions = NavOptions(), samples: Int = 20,
        replanner: Replanner? = null, routeMode: TravelMode? = options.mode, viaPoints: Int = 0,
    ): Map<String, Any?> {
        var nav = Navigator(path, options)
        val first = nav
        val offered = replanner != null && Reroute.offered(routeMode, nav.loop, viaPoints)
        val replans = ArrayList<Map<String, Any?>>()
        var maxOff = 0.0
        var maxOffAlong = 0.0
        var offFixes = 0
        var firstEta: Double? = null
        val plannedS = nav.plannedTimeS
        val every = max(1, fixes.size / max(1, samples))
        val progress = ArrayList<Map<String, Any?>>()
        for ((i, f) in fixes.withIndex()) {
            val before = nav.events.size
            var s = nav.onFix(f.lat, f.lon, f.timeMs, f.accuracyM)
            if (i == 0) firstEta = nav.etaVsPlan()
            if (offered && nav.state?.arrived != true && nav.events.drop(before).any { it.type == NavEvent.OFF_ROUTE }) { // not past the end: nowhere to plan to
                val end = nav.path.points.last()
                val r = replanner!!.replan(f.lat, f.lon, end.lat, end.lon, options.mode)
                val line = r.line
                replans += linkedMapOf(
                    "fix" to i, "timeMs" to f.timeMs, "ms" to r.ms, "found" to (line != null), "notice" to r.notice,
                    "fromAlongM" to r1(s.progress), "offM" to r1(s.projection.distanceM), "oldRemainingM" to r1(s.end.distanceM),
                    "newTotalM" to line?.path?.totalM?.let(::r1), "newPlanTimeS" to line?.planTimeS?.roundToLong(),
                )
                if (line != null) {
                    nav = nav.rerouted(line.path, options.copy(planTimeS = line.planTimeS, approximateAlongM = line.approximateAlongM), f.lat, f.lon, f.timeMs, f.accuracyM)
                    s = nav.state!!
                }
            }
            if (s.projection.distanceM > maxOff) {
                maxOff = s.projection.distanceM
                maxOffAlong = s.progress
            }
            if (s.offRoute) offFixes++
            if (i % every == 0 || i == fixes.size - 1) {
                progress += linkedMapOf(
                    "fix" to i, "timeMs" to f.timeMs, "progressM" to r1(s.progress), "distanceM" to r1(s.projection.distanceM),
                    "offRoute" to s.offRoute, "endM" to r1(s.end.distanceM), "endS" to s.end.timeS.roundToLong(), "etaVsPlan" to nav.etaVsPlan(plannedS)?.let(::r3),
                )
            }
        }
        val s = nav.state
        val events = nav.events
        return linkedMapOf(
            "path" to linkedMapOf(
                "name" to path.name, "points" to path.points.size, "totalM" to r1(path.totalM),
                "ascentM" to r1(path.totalAscentM), "descentM" to r1(path.totalDescentM), "hasElevation" to path.hasElevation,
                "plannedTimeS" to plannedS.roundToLong(), "waypoints" to path.waypoints.map { linkedMapOf("name" to it.name, "alongM" to r1(it.alongM)) },
            ),
            "options" to linkedMapOf(
                "offRouteM" to options.offRouteM, "offRouteSeconds" to options.offRouteSeconds, "backOnRouteM" to options.backOnRouteM,
                "arriveM" to options.arriveM, "maxAccuracyM" to options.maxAccuracyM, "mode" to options.mode.label,
                // T516: the plan's time and, for a drive, the mean speed End and Next run at (null: the model's time).
                "planTimeS" to options.planTimeS?.roundToLong(), "planSpeedKmh" to first.planSpeedMps?.let { r1(it * 3.6) },
            ),
            "fixes" to fixes.size,
            "offRouteFixes" to offFixes,
            "maxDistanceM" to r1(maxOff),
            "maxDistanceAlongM" to r1(maxOffAlong),
            "arrived" to (s?.arrived ?: false),
            "finalProgressM" to s?.progress?.let(::r1),
            "etaVsPlanAtStart" to firstEta?.let(::r3),
            "etaVsPlanAtEnd" to nav.etaVsPlan(plannedS)?.let(::r3),
            "counts" to events.groupingBy { it.type.substringBefore(':') }.eachCount(),
            "events" to events.map { it.json() },
            "progress" to progress,
        ) + (if (replanner == null) emptyMap() else linkedMapOf( // T519
            "rerouteOffered" to offered, "loop" to first.loop, "reroutes" to nav.reroutes, "replans" to replans,
            "finalPath" to linkedMapOf("totalM" to r1(nav.path.totalM), "points" to nav.path.points.size, "plannedTimeS" to nav.plannedTimeS.roundToLong()),
        ))
    }

    private fun r3(v: Double) = (v * 1000).roundToLong() / 1000.0
}
