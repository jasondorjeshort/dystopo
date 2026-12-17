package io.github.jasondorjeshort.dystopo.nav

import io.github.jasondorjeshort.dystopo.gpx.TrackStats
import io.github.jasondorjeshort.dystopo.routing.CostModel
import io.github.jasondorjeshort.dystopo.routing.TravelMode
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToLong

/** Navigation thresholds (T61). */
data class NavOptions(
    /** A fix farther than this from the line counts as off the line. */
    val offRouteM: Double = 50.0,
    /** ...and only after it has stayed off for this long (fix time) is the walker off route. */
    val offRouteSeconds: Double = 10.0,
    /** Back on route once a fix is this close again (below [offRouteM], so a walker on the edge does not flap). */
    val backOnRouteM: Double = 30.0,
    /** Arrived when this close to the end of the line. */
    val arriveM: Double = 30.0,
    /** Fixes less accurate than this are ignored for the off-route decision (they still move the progress). */
    val maxAccuracyM: Double = 75.0,
    val mode: TravelMode = TravelMode.HIKE,
    /**
     * T448 (ADR 0073, Navigation on B): where the line is approximate (planned on the major-roads layer, its connectors or a
     * straight fallback), as (from, to) metres along it ([io.github.jasondorjeshort.dystopo.model.RoutePath.approximateAlongM]).
     * There the thresholds are [approximateOffRouteM] and [approximateBackOnRouteM].
     */
    val approximateAlongM: List<Pair<Double, Double>> = emptyList(),
    /** T448: off the line on an approximate stretch beyond this (ADR 0073: 150 m; the coarse map's line lies off the road). */
    val approximateOffRouteM: Double = APPROXIMATE_OFF_ROUTE_M,
    /** T448: back on an approximate stretch within this (the same gap below the threshold as 30 against 50). */
    val approximateBackOnRouteM: Double = APPROXIMATE_BACK_ON_ROUTE_M,
    /**
     * T516: the plan's own total time for the line, seconds (the route card's time: [io.github.jasondorjeshort.dystopo.model.RouteSummary],
     * summed from each road's speed), or null without one (a saved GPX route, a followed track). For a drive with one, the
     * line's time is priced at the plan's mean speed (this over the line's length) instead of the flat summary speed of
     * [CostModel.timeS]; hike and bike keep their model. T519: a rerouted line passes its new plan's time here.
     */
    val planTimeS: Double? = null,
) {
    init {
        require(offRouteM > 0 && backOnRouteM in 0.0..offRouteM && offRouteSeconds >= 0 && arriveM > 0) { "bad navigation options" }
        require(approximateOffRouteM > 0 && approximateBackOnRouteM in 0.0..approximateOffRouteM) { "bad navigation options" }
    }

    /** T448: whether [alongM] lies on an approximate stretch. */
    fun approximateAt(alongM: Double): Boolean = approximateAlongM.any { (a, b) -> alongM >= a && alongM <= b }

    /** T448: the off-route threshold at [alongM] along the line. */
    fun offRouteAt(alongM: Double): Double = if (approximateAt(alongM)) approximateOffRouteM else offRouteM

    /** T448: the back-on-route threshold at [alongM]. */
    fun backOnRouteAt(alongM: Double): Double = if (approximateAt(alongM)) approximateBackOnRouteM else backOnRouteM

    companion object {
        /** ADR 0073: the off-route threshold on the major-roads layer (50 m elsewhere). */
        const val APPROXIMATE_OFF_ROUTE_M = 150.0
        /** T448: back on route on the major-roads layer within this (100 m: 150 m scaled as 30 is to 50 m would be 90). */
        const val APPROXIMATE_BACK_ON_ROUTE_M = 100.0
    }
}

/** Something that happened while navigating; times are the fixes' times (epoch ms). */
data class NavEvent(
    val type: String,
    val timeMs: Long,
    val lat: Double,
    val lon: Double,
    val distanceM: Double,
    val alongM: Double,
    /** OFF_ROUTE: seconds from the first fix off the line to the event; BACK_ON_ROUTE: seconds off route. */
    val afterS: Double? = null,
    /** BACK_ON_ROUTE: the farthest the walker got from the line. */
    val maxDistanceM: Double? = null,
) {
    fun json(): Map<String, Any?> = linkedMapOf(
        "type" to type, "timeMs" to timeMs, "lat" to r6(lat), "lon" to r6(lon), "distanceM" to r1(distanceM), "alongM" to r1(alongM),
        "afterS" to afterS?.let(::r1), "maxDistanceM" to maxDistanceM?.let(::r1),
    )

    companion object {
        const val OFF_ROUTE = "offRoute"
        const val BACK_ON_ROUTE = "backOnRoute"
        const val ARRIVED = "arrived"
        const val WAYPOINT = "waypoint"

        /** T180: the direction flipped to the way back (once per flip; the card's "Heading back"). */
        const val HEADING_BACK = "headingBack"

        /** T519: the line was replaced by a route from the fix to its end ([Navigator.rerouted]); afterS is how long off route then. */
        const val REROUTED = "rerouted"
    }
}

/** Distance and time to somewhere along the line. */
data class NavLeg(val name: String, val distanceM: Double, val ascentM: Double, val timeS: Double, val etaMs: Long) {
    fun json(): Map<String, Any?> = linkedMapOf(
        "name" to name, "distanceM" to r1(distanceM), "ascentM" to r1(ascentM), "timeS" to timeS.roundToLong(), "etaMs" to etaMs,
    )
}

/** Which way to walk to get back on the line: [bearingDeg] true, [distanceM], and an 8-point compass word. */
data class RejoinHint(val lat: Double, val lon: Double, val bearingDeg: Double, val distanceM: Double, val relativeDeg: Double?) {
    val compass: String get() = compassWord(bearingDeg)

    /** "Head NE 140 m to rejoin", with [distance] already formatted in the user's units; [relativeDeg] (to the heading) adds "ahead-right" and so on. */
    fun text(distance: String): String = buildString {
        append("Head ").append(compass).append(' ').append(distance).append(" to rejoin")
        relativeDeg?.let { append(" (").append(relativeWord(it)).append(')') }
    }

    fun json(): Map<String, Any?> = linkedMapOf(
        "lat" to r6(lat), "lon" to r6(lon), "bearingDeg" to r1(bearingDeg), "compass" to compass,
        "distanceM" to r1(distanceM), "relativeDeg" to relativeDeg?.let(::r1), "relative" to relativeDeg?.let(::relativeWord),
    )

    companion object {
        private val WORDS = listOf("N", "NE", "E", "SE", "S", "SW", "W", "NW")
        fun compassWord(deg: Double): String = WORDS[(((deg % 360 + 360) % 360 + 22.5) / 45).toInt() % 8]

        /** -180..180 relative to the heading: ahead, ahead-right, right, behind-right, behind, ... */
        fun relativeWord(rel: Double): String {
            val a = abs(rel)
            val side = if (rel >= 0) "right" else "left"
            return when {
                a < 22.5 -> "ahead"
                a < 67.5 -> "ahead-$side"
                a < 112.5 -> side
                a < 157.5 -> "behind-$side"
                else -> "behind"
            }
        }
    }
}

/** Everything navigation knows after a fix. */
data class NavState(
    val fixes: Int,
    val timeMs: Long,
    val lat: Double,
    val lon: Double,
    val projection: Projection,
    val offRoute: Boolean,
    /** Seconds the current excursion off the line has lasted (0 when on it). */
    val offForS: Double,
    val next: NavLeg?,
    val end: NavLeg,
    val rejoin: RejoinHint?,
    val arrived: Boolean,
    val headingDeg: Double?,
    /** T180: on the way back of a loop or out-and-back line ([Navigator]'s flip, with its hysteresis): "Heading back". */
    val headingBack: Boolean = false,
) {
    val progress: Double get() = projection.alongM
}

/**
 * Follows a walker along a [NavPath] (T61): progress along the line, off-route detection, distance
 * and time to the next waypoint and to the end, and the way back when off the line. Pure: fed fixes
 * (position and fix time), it answers [NavState] and appends [events]; the app wires it to the GPS,
 * injected fixes and replays.
 *
 * - Off route: the perpendicular distance to the line is over [NavOptions.offRouteM] (T448: [NavOptions.approximateOffRouteM],
 *   150 m, where the line was planned on the major-roads layer, ADR 0073) on every fix for
 *   [NavOptions.offRouteSeconds] (fix time, so a replay at any speed decides the same); one
 *   [NavEvent.OFF_ROUTE] then, and a [NavEvent.BACK_ON_ROUTE] once a fix is within
 *   [NavOptions.backOnRouteM] again (the gap between the two thresholds stops flapping on the edge).
 * - Time: the routing hike (or bike) model ([CostModel.timeS], Naismith for hiking) over the
 *   remaining distance and remaining climb of the line, so the ETA at the start is the planned time.
 *   Off route, the straight-line way back is added. T516: a drive with the plan's time ([NavOptions.planTimeS])
 *   runs at the plan's mean speed ([planSpeedMps]) over the remaining line and the way back alike, so the card at
 *   the start reads the route card's time and does not jump off route; without one, the model's flat drive speed.
 * - T180, the retrace fix: progress comes from a [PathTracker] (sequential, the ahead tie-break, the jump to the way
 *   back after a sustained backward stretch, the full search only after a long gap or off route), so an out-and-back
 *   line's progress runs forward on both legs and "arrived" fires at its end. On a loop or out-and-back line ([loop])
 *   the walker is heading back ([NavState.headingBack], one [NavEvent.HEADING_BACK] per flip) on a stretch where the
 *   line runs back over itself, from [TurnAround.TURNED_BACK_M] into it ([wayBackFrom], the line read once by
 *   [Retrace] at start), or when progress has run back that far short of the farthest reached.
 */
class Navigator(val path: NavPath, val options: NavOptions = NavOptions()) {
    private val model = CostModel(options.mode)
    private val _events = ArrayList<NavEvent>()
    val events: List<NavEvent> get() = _events

    var state: NavState? = null
        private set
    /** T180: progress along the line, fix by fix. */
    val tracker = PathTracker(path)

    /** T180: a line whose ends are within [TurnAround.LOOP_M]: a loop or an out-and-back, which has a way back. */
    val loop: Boolean = path.points.let { p -> TrackStats.distanceM(p.first().lat, p.first().lon, p.last().lat, p.last().lon) <= TurnAround.LOOP_M }

    /**
     * T180: where the line runs back over itself, as (from, to) along it: [Retrace] read over the line's points every
     * [WAY_BACK_STEP_M], each interval from the flip (the hysteresis into the stretch) to where the line leaves it.
     */
    val wayBackFrom: List<Pair<Double, Double>> = if (!loop) emptyList() else wayBackStretches(path)

    private var headingBack = false
    private var offCandidateSince: Long? = null
    private var offSince: Long? = null
    private var offMax = 0.0
    private var arrived = false
    private var maxAlong = 0.0
    private var lastTime: Long? = null
    private var passed = 0
    var fixes = 0
        private set

    /** Time of the first fix (epoch ms), the start of [etaVsPlan]'s elapsed time. */
    var firstFixMs: Long? = null
        private set

    /**
     * T516: a drive's mean speed over the line by its plan (m/s): [NavOptions.planTimeS] over the line's length; null for
     * hike, bike and crow, without a plan time, or on a line of no length.
     */
    val planSpeedMps: Double? = options.planTimeS
        ?.takeIf { options.mode == TravelMode.DRIVE && it > 0 && it.isFinite() && path.totalM > 0 }
        ?.let { path.totalM / it }

    /**
     * Total time of the line: for a drive with a plan time ([planSpeedMps]) the plan's own time (T516), else by the model
     * (what a route plan would say for hike and bike; the flat summary speed for a drive without one).
     */
    val plannedTimeS: Double get() = if (planSpeedMps != null) options.planTimeS!! else model.timeS(path.totalM, path.totalAscentM)

    /**
     * T65: the projected total time over the planned time, a pace ratio: (fix time elapsed since the first
     * fix + the time still to go to the end by the model, [NavState.end], which includes the way back when
     * off route) / [plannedS]. 1.0 at the start (the remaining time is the plan), above 1 when behind plan
     * (slower than the model, or a detour), below 1 when ahead. Null before a fix or without a plan.
     */
    fun etaVsPlan(plannedS: Double = plannedTimeS): Double? {
        val s = state ?: return null
        val start = firstFixMs ?: return null
        if (!(plannedS > 0)) return null
        return (max(0.0, (s.timeMs - start) / 1000.0) + s.end.timeS) / plannedS
    }

    fun onFix(lat: Double, lon: Double, timeMs: Long, accuracyM: Double? = null, headingDeg: Double? = null): NavState {
        fixes++
        if (firstFixMs == null) firstFixMs = timeMs
        val p = tracker.place(lat, lon, timeMs)
        val before = maxAlong
        if (p.distanceM <= options.offRouteAt(p.alongM)) maxAlong = max(maxAlong, p.alongM) // T448: 150 m on B
        // A fix older than the last one (a replay after live fixes, a clock change) starts the off-route clock over.
        lastTime?.let { if (timeMs < it) restartClock(timeMs) }
        lastTime = timeMs
        val usable = accuracyM == null || accuracyM <= options.maxAccuracyM
        if (usable) updateOffRoute(p, lat, lon, timeMs)
        while (passed < path.waypoints.size && path.waypoints[passed].alongM <= p.alongM + WAYPOINT_REACHED_M && offSince == null) {
            val w = path.waypoints[passed]
            if (w.alongM > ARRIVE_IGNORE_START_M) _events += NavEvent(NavEvent.WAYPOINT + ":" + w.name, timeMs, lat, lon, p.distanceM, p.alongM)
            passed++
        }
        val offRoute = offSince != null
        val rejoinM = if (offRoute) p.distanceM else 0.0
        val endRemaining = path.totalM - p.alongM
        // Arrival needs progress on an earlier fix: the end of a loop is also its start.
        if (!arrived && endRemaining <= options.arriveM && p.distanceM <= options.offRouteM && path.totalM > options.arriveM * 2 && before >= path.totalM / 2) {
            arrived = true
            _events += NavEvent(NavEvent.ARRIVED, timeMs, lat, lon, p.distanceM, p.alongM)
        }
        val end = leg("End", path.totalM, p.alongM, rejoinM, timeMs)
        val nextWp = path.waypoints.drop(passed).firstOrNull { it.alongM > p.alongM + WAYPOINT_REACHED_M }
        val next = nextWp?.let { leg(it.name, it.alongM, p.alongM, rejoinM, timeMs) }
        val rejoin = if (offRoute || p.distanceM > options.offRouteAt(p.alongM)) {
            val b = TrackStats.bearingDeg(lat, lon, p.lat, p.lon)
            RejoinHint(p.lat, p.lon, b, p.distanceM, headingDeg?.let { rel(b - it) })
        } else null
        // T180: the direction, on loops and out-and-backs; once on, it stays within [PathTracker.RUN_SLACK_M] of the
        // stretch (progress jitters a few metres either way at its start).
        if (loop && !offRoute) {
            val slack = if (headingBack) PathTracker.RUN_SLACK_M else 0.0
            val back = wayBackFrom.any { (a, b) -> p.alongM >= a - slack && p.alongM <= b + slack } || maxAlong - p.alongM > TurnAround.TURNED_BACK_M - slack
            if (back && !headingBack) _events += NavEvent(NavEvent.HEADING_BACK, timeMs, lat, lon, p.distanceM, p.alongM)
            headingBack = back
        }
        val s = NavState(
            fixes = fixes, timeMs = timeMs, lat = lat, lon = lon, projection = p, offRoute = offRoute,
            offForS = offSince?.let { (timeMs - it) / 1000.0 } ?: 0.0,
            next = next, end = end, rejoin = rejoin, arrived = arrived, headingDeg = headingDeg, headingBack = headingBack,
        )
        state = s
        return s
    }

    private fun restartClock(timeMs: Long) {
        if (offCandidateSince != null) offCandidateSince = timeMs
        if (offSince != null) offSince = timeMs
    }

    private fun updateOffRoute(p: Projection, lat: Double, lon: Double, timeMs: Long) {
        val d = p.distanceM
        if (offSince == null) {
            if (d > options.offRouteAt(p.alongM)) { // T448: 150 m on the major-roads layer
                val since = offCandidateSince ?: timeMs.also { offCandidateSince = it }
                offMax = max(offMax, d)
                if ((timeMs - since) / 1000.0 >= options.offRouteSeconds) {
                    offSince = since
                    _events += NavEvent(NavEvent.OFF_ROUTE, timeMs, lat, lon, d, p.alongM, afterS = (timeMs - since) / 1000.0)
                }
            } else {
                offCandidateSince = null
                offMax = 0.0
            }
        } else {
            offMax = max(offMax, d)
            if (d <= options.backOnRouteAt(p.alongM)) {
                _events += NavEvent(NavEvent.BACK_ON_ROUTE, timeMs, lat, lon, d, p.alongM, afterS = (timeMs - offSince!!) / 1000.0, maxDistanceM = offMax)
                offSince = null
                offCandidateSince = null
                offMax = 0.0
            }
        }
    }

    /** T519: how many times this navigation's line was replaced ([rerouted]), carried from navigator to navigator. */
    var reroutes = 0
        private set

    /**
     * T519 (ADR 0040, Consequences: "a navigation session that takes a replaced path without losing its events"): a
     * navigator on [newPath] with [newOptions] (the new plan's time and approximate stretches) that carries this one's
     * events, its first-fix time, its fix count and its reroute count over, adds one [NavEvent.REROUTED] at the fix
     * ([lat], [lon], [timeMs]; its distance off the old line and progress along it, `afterS` how long off route) and places
     * that same fix on the new line without counting it again, so the off-route state starts clear and the next fix reads
     * on route. The one helper the phone's session and [NavReplay] both use.
     */
    fun rerouted(
        newPath: NavPath, newOptions: NavOptions, lat: Double, lon: Double, timeMs: Long, accuracyM: Double? = null, headingDeg: Double? = null,
    ): Navigator {
        val old = state
        val n = Navigator(newPath, newOptions)
        n._events.addAll(_events)
        n._events += NavEvent(
            NavEvent.REROUTED, timeMs, lat, lon, old?.projection?.distanceM ?: path.project(lat, lon).distanceM, old?.progress ?: 0.0,
            afterS = old?.offForS?.takeIf { it > 0 },
        )
        n.firstFixMs = firstFixMs ?: timeMs
        n.reroutes = reroutes + 1
        n.onFix(lat, lon, timeMs, accuracyM, headingDeg)
        n.fixes = fixes
        return n
    }

    private fun leg(name: String, toAlongM: Double, fromAlongM: Double, rejoinM: Double, nowMs: Long): NavLeg {
        val dist = max(0.0, toAlongM - fromAlongM) + rejoinM
        val climb = max(0.0, path.ascentAt(toAlongM) - path.ascentAt(fromAlongM))
        // T516: a drive with a plan time at the plan's mean speed, the rejoin stretch included.
        val t = planSpeedMps?.let { dist / it } ?: model.timeS(dist, climb)
        return NavLeg(name, dist, climb, t, nowMs + (t * 1000).roundToLong())
    }

    companion object {
        /** A waypoint counts as reached (and the next one becomes "next") this far before it. */
        const val WAYPOINT_REACHED_M = 15.0
        private const val ARRIVE_IGNORE_START_M = 1.0

        /** T180: the line is read for its way back at points this far apart. */
        const val WAY_BACK_STEP_M = 10.0

        /** T180: [wayBackFrom] of [path]. */
        fun wayBackStretches(path: NavPath): List<Pair<Double, Double>> {
            val r = Retrace()
            val out = ArrayList<Pair<Double, Double>>()
            var from: Double? = null
            var s = 0.0
            while (true) {
                val q = path.pointAt(s)
                r.add(q.lat, q.lon)
                val back = r.headingBack
                if (back && from == null) from = s
                if (!back && from != null) { out += from to s; from = null }
                if (s >= path.totalM) break
                s = minOf(path.totalM, s + WAY_BACK_STEP_M)
            }
            from?.let { out += it to path.totalM }
            return out
        }

        /** An angle in -180..180. */
        fun rel(deg: Double): Double {
            var d = (deg % 360 + 360) % 360
            if (d > 180) d -= 360
            return d
        }
    }
}

/**
 * T519 (ADR 0040's frozen-route branch, its Amendment 2026-12-15): "Reroute from here" on the off-route banner. A route
 * from the fix to the followed line's end in the line's mode replaces the line for this navigation only (the store and the
 * route card are not written; a restart returns to the route as kept). Pure: the button's rule, the words and the new line
 * made from a [PlannedRoute], shared by the phone's session and `devtool nav replay --reroute`.
 */
object Reroute {
    /** The banner's button (the owner's words, 2026-12-15). */
    const val BUTTON = "Reroute from here"

    /** The banner's line while the replan runs (with the rejoin hint under it). */
    const val REPLANNING = "Replanning..."

    /** A failure's notice: no graph tile under the walker. */
    const val NO_MAP = "No map data here to replan from"

    /** A failure's notice: nothing to snap the fix to within the snap distance, on foot or a bike. */
    const val NO_TRAIL = "No trail near you to replan from"

    /** The same for a drive. */
    const val NO_ROAD = "No road near you to replan from"

    /** The off-network notice in [mode]. */
    fun offNetwork(mode: TravelMode): String = if (mode == TravelMode.DRIVE) NO_ROAD else NO_TRAIL

    /**
     * A failed replan's one notice: no graph under the walker ([NO_MAP]), the fix off the network ([offNetwork]), else the
     * router's own sentence ([message], as the route card words it: the end off the network, not connected, a limit).
     */
    fun notice(reason: io.github.jasondorjeshort.dystopo.routing.RouteFailure, mode: TravelMode, message: String): String = when (reason) {
        io.github.jasondorjeshort.dystopo.routing.RouteFailure.EMPTY_GRAPH -> NO_MAP
        io.github.jasondorjeshort.dystopo.routing.RouteFailure.START_OFF_NETWORK -> offNetwork(mode)
        else -> message
    }

    /**
     * Whether the button is offered: a line with a travel mode ([mode], null for a followed track or a GPX file) that is
     * not a loop or an out-and-back ([Navigator.loop]: its end is its start, so a route to the end would lead straight
     * back to the trailhead) and has no via points between its ends ([viaPoints]: a kept trip's would be dropped by a
     * route to the end; plans with stops are a follow-up). Any mode otherwise.
     */
    fun offered(mode: TravelMode?, loop: Boolean, viaPoints: Int): Boolean = mode != null && !loop && viaPoints <= 0

    /** The new line for a found plan: as the route card hands its route to navigation. */
    class Line(val path: NavPath, val planTimeS: Double, val approximateAlongM: List<Pair<Double, Double>>, val directions: List<io.github.jasondorjeshort.dystopo.routing.Instruction>)

    /**
     * [plan] made a navigation line named [name]: its points quantised as a kept route's ([io.github.jasondorjeshort.dystopo.model.RoutePath.fixed],
     * the app's `unifiedRoute`), its time as the route card's ([io.github.jasondorjeshort.dystopo.model.RouteSummary] of the
     * planned path; a drive keeps the router's time), the stretches on the major-roads layer (T448) and the plan's directions
     * as the router placed them (the caller moves them onto the line).
     */
    fun lineOf(plan: io.github.jasondorjeshort.dystopo.routing.PlannedRoute, name: String): Line {
        val fixed = io.github.jasondorjeshort.dystopo.model.RoutePath.fixed(plan.route.points, plan.mode.label)
        val path = NavPath.of(plan.route.copy(points = fixed.points, name = name))
        val planned = io.github.jasondorjeshort.dystopo.model.RoutePath.planned(plan.route.points, plan.mode.label, plan.timeS)
        val time = io.github.jasondorjeshort.dystopo.model.RouteSummary.of(planned, emptyList(), samples = 0).timeS
        val approx = io.github.jasondorjeshort.dystopo.model.RoutePath.planned(plan.route.points, plan.mode.label, plan.timeS, plan.layers).approximateAlongM
        return Line(path, time, approx, plan.instructions)
    }
}

internal fun r1(v: Double) = (v * 10).roundToLong() / 10.0
internal fun r6(v: Double) = (v * 1e6).roundToLong() / 1e6
