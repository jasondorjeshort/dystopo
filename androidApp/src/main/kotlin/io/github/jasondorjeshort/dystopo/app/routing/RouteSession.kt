package io.github.jasondorjeshort.dystopo.app.routing

import android.content.Context
import android.location.LocationManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import io.github.jasondorjeshort.dystopo.app.AppSettings
import io.github.jasondorjeshort.dystopo.app.DystopoApp
import io.github.jasondorjeshort.dystopo.app.search.MapCoverage
import io.github.jasondorjeshort.dystopo.app.search.PlaceSearch
import io.github.jasondorjeshort.dystopo.app.storage.ReplaceFile
import io.github.jasondorjeshort.dystopo.app.tracking.Tracking
import io.github.jasondorjeshort.dystopo.model.Route
import io.github.jasondorjeshort.dystopo.model.RoutePath
import io.github.jasondorjeshort.dystopo.model.RouteSummary
import io.github.jasondorjeshort.dystopo.routing.PlannedRoute
import io.github.jasondorjeshort.dystopo.routing.RouteFailure
import io.github.jasondorjeshort.dystopo.routing.RouteResult
import io.github.jasondorjeshort.dystopo.routing.ShadeText
import io.github.jasondorjeshort.dystopo.routing.TravelMode
import io.github.jasondorjeshort.dystopo.routing.KindChoice
import io.github.jasondorjeshort.dystopo.routing.KindReason
import io.github.jasondorjeshort.dystopo.routing.RouteChip
import io.github.jasondorjeshort.dystopo.routing.TripKind
import io.github.jasondorjeshort.dystopo.routing.TripKinds
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import java.io.File
import java.util.concurrent.Executors
import kotlin.math.roundToLong
import io.github.jasondorjeshort.dystopo.app.objectStateOf

/**
 * The route being planned on the map: long-press once for the start, again for the end; the route is
 * planned in the background and drawn by [overlay]; a third long-press starts over. `POST /route` goes
 * through [plan] too, so the debug route and a user's long-presses end in the same state.
 * The Compose fields are written on the main thread only.
 *
 * T108: the route not yet kept also outlives the process ([SessionRoute], `files/route-session.json`): written after
 * every plan, deleted by Clear and Keep, read back once when the card first composes ([restoreOnce]), so a font size
 * change made in the system settings while Android stops the app in the background does not lose it. (A recreated
 * activity in the same process already found it here.)
 *
 * T114, route to here: [routeTo] plans from the phone's position ([RouteOrigin]) to a pressed point at once, the
 * long-press card's first action. With no fix it waits (`waitingFix`, or `noLocation` while location is off or not
 * permitted), looking for one every [WAIT_POLL_MS] and planning on the first. The card names both ends ([from], [to]:
 * "From: Your location", "To: 46.80240, -121.72890"), and From offers [fromHere], [chooseOnMap] (`pickStart`: the next
 * long-press is the start) and [swap]. "Route from here" keeps T45's two long-presses (`start`).
 *
 * T276: the route's kind ([tripKind], [TripKinds]) is held beside [mode]: Walk and Hike are both [TravelMode.HIKE]. On foot
 * a new route guesses from where it runs (the share in town); a tapped Walk or Hike chip ([tapChip], `POST /route?kind=`)
 * holds through every re-plan of that route (a mode change, Swap, a new start on the map, Your location) until Clear or
 * a new route; no foot chip is lit while a route on foot is planning. An everyday route's water, terrain, best start and
 * past effort are neither drawn nor computed ([isEveryday], read by [RouteWater], [RouteExposure] and [RouteBestStart]),
 * and navigation of it starts without the turn-back clock, the next water and the next shade
 * ([io.github.jasondorjeshort.dystopo.app.nav.NavSources.currentRoute]). The kind and whether a tap chose it outlive the
 * process with the route ([SessionRoute]).
 */
object RouteSession {
    val overlay = RouteOverlay().apply { onLongPress = { lat, lon -> longPress(lat, lon) } }

    /** T189: shipped trail networks, as the planner sees them ([ShippedGraphWait]); a test may put a fake here. */
    @Volatile var shippedGraphs: ShippedGraphWait = io.github.jasondorjeshort.dystopo.app.packs.ShippedGraphs

    /**
     * idle, start (waiting for the end), planning, route, failed; T114: waitingFix (a route to here waits for the first
     * fix), noLocation (the same while location is off), pickStart (Choose on map: the next long-press is the start).
     */
    var phase by objectStateOf("idle")
        private set
    var message by objectStateOf<String?>(null)
        private set
    var mode by objectStateOf(TravelMode.HIKE)
        private set
    var plan by objectStateOf<PlannedRoute?>(null)
        private set

    /**
     * T285 (ADR 0063 Decision 7): the drive's fuel against its least-time route, for the plan [SessionFuel.planId]; null off
     * drives and while nothing is planned. Written on the main thread ([ui]); the second plan runs on [compareWorker].
     */
    var fuel by objectStateOf<SessionFuel?>(null)
        private set

    /**
     * T480: the closed road the shown plan avoided ([RoutePlanner.avoidedCheck]), for the plan [SessionAvoided.planId]; null
     * while it is looked for, after a check that found none, and off a plan. Written on the main thread; found on [compareWorker].
     */
    var avoided by objectStateOf<SessionAvoided?>(null)
        private set

    /** T480: the last check (`GET /route` `card.avoided`): outcome, ratio, settles, budget, ms, the road. */
    @Volatile var lastAvoided: Map<String, Any?>? = null
        private set

    /** T480: the card's line for [p], or null. */
    fun avoidedLine(p: PlannedRoute): String? = avoided?.takeIf { it.planId == p.route.id }?.road?.line(p.mode)

    /** T276: the route's kind; null on foot while nothing is planned or a route is planning (no foot chip is lit). */
    var tripKind by objectStateOf<TripKind?>(null)
        private set

    /** T276: why the route has [tripKind] (`GET /route` `ui.tripKindReason`). */
    var kindReason by objectStateOf<KindReason?>(null)
        private set

    /** T276: the planned route's share in town on foot ([TripKinds.townShare]); null when not known. */
    @Volatile var townShare: Double? = null
        private set

    /** T276: the Walk or Hike chip tapped for this route (held through re-plans until Clear or a new route). */
    @Volatile private var tappedKind: TripKind? = null

    /** T276: the points of the session's route while it is everyday ([isEveryday]); null otherwise. */
    @Volatile private var everydayPoints: List<io.github.jasondorjeshort.dystopo.model.RoutePoint>? = null

    /**
     * T276: whether [points] are the session route's and it is everyday: the gate [RouteWater], [RouteExposure] and
     * [RouteBestStart] read before they compute anything (any thread).
     */
    fun isEveryday(points: List<io.github.jasondorjeshort.dystopo.model.RoutePoint>?): Boolean =
        points != null && points === everydayPoints && !TripDetails.overrides(mode) // T278: an open Trip details row on an everyday Bike computes them

    /** T276: whether the session's route is everyday (navigation of it starts without the backcountry lines). */
    val everyday: Boolean get() = plan?.let { it.route.points === everydayPoints } ?: false

    /** T276: the chip lit now ([RouteChip.of]); null on foot while the kind is not known. */
    val chip: RouteChip? get() = RouteChip.of(mode, tripKind)

    /** T276: makes [c] the session's kind for plan [p]: its share and the gate. Any thread. */
    private fun kindFor(p: PlannedRoute, c: KindChoice) {
        townShare = c.townShare
        everydayPoints = if (c.kind == TripKind.EVERYDAY) p.route.points else null
    }

    /** T102: the route card's list of turn directions is open (the "Directions" action, `POST /nav/directions?open=1`). */
    var directionsOpen by objectStateOf(false)

    /** T102: the directions the card counts and lists: the plan's at the default detail level. */
    fun shownDirections(p: PlannedRoute): List<io.github.jasondorjeshort.dystopo.routing.Instruction> =
        io.github.jasondorjeshort.dystopo.routing.Directions.shown(p.instructions)

    /** T114: the route's ends as the card names them (a fix or a placed point); Compose state mirrored from [fromEnd], [toEnd]. */
    var from by objectStateOf<RouteOrigin.End?>(null)
        private set
    var to by objectStateOf<RouteOrigin.End?>(null)
        private set

    /** T114: the From choices (Your location, Choose on map, Swap) are open under the From line. Main thread. */
    var fromOpen by objectStateOf(false)

    /** T217: the card's three-dot overflow is open (Compose state; `POST /route/more?open=` sets it). */
    var moreOpen by objectStateOf(false)

    @Volatile private var fromEnd: RouteOrigin.End? = null
    @Volatile private var toEnd: RouteOrigin.End? = null
    val start: LatLng? get() = fromEnd?.let { LatLng(it.lat, it.lon) }
    val end: LatLng? get() = toEnd?.let { LatLng(it.lat, it.lon) }

    /** T114: bumped by everything that ends a wait for the fix (a new route, Clear, a long-press start), so a stale poll stops. */
    private val waitToken = java.util.concurrent.atomic.AtomicLong()
    @Volatile private var waitingFor = -1L

    /** T114: the last route to here (`GET /route` `ui.routeTo`): when, the origin it found or that it waited, the polls. */
    @Volatile var lastRouteTo: Map<String, Any?>? = null
        private set
    @Volatile private var waitPolls = 0
    @Volatile var failure: RouteResult.Failed? = null
        private set
    @Volatile var lastFile: File? = null
        private set
    @Volatile var longPresses = 0
        private set

    /** T49: the camera fits each new route; the last fit (bounds and padding) for `GET /route`. */
    @Volatile var lastFit: Map<String, Any?>? = null
        private set

    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor { r -> Thread(r, "dystopo-route-plan").apply { isDaemon = true } }

    /**
     * T285: the least-time plan after a least-fuel one runs here, apart from [worker], so the card and the next plan never
     * wait for it. Bumping [compareToken] (a new plan, a failure, Clear) cancels it: a queued one never starts, a running
     * search (the router has no stop) finishes and its answer is dropped.
     */
    private val compareWorker = Executors.newSingleThreadExecutor { r ->
        Thread({ android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND); r.run() }, "dystopo-route-compare").apply { isDaemon = true }
    }
    private val compareToken = java.util.concurrent.atomic.AtomicLong()
    private val compareLock = Any()

    /** T285: drops the second plan's answer (under [compareLock], so its check and its session-file write are one step). */
    private fun dropCompare() = synchronized(compareLock) { compareToken.incrementAndGet() }

    /** T285: the last second plan (`GET /route` `ui.fuelCompare`): its ms, search bytes and whether it was dropped. */
    @Volatile var lastCompare: Map<String, Any?>? = null
        private set

    /** T285: the kind persisted with the plan, so the comparison's answer rewrites the session file with it. */
    @Volatile private var persistedKind: KindChoice? = null

    /** T119: the Compose fields are written on the main thread; a plan's result is published before [plan] returns. */
    private val uiq = UiPublish({ Looper.myLooper() == Looper.getMainLooper() }, { main.post(it) })

    private fun ui(block: () -> Unit) = uiq.post(block)

    /** T108: the saved unsaved route (see the class comment). */
    private fun sessionFile(): File = File(DystopoApp.instance.filesDir, SessionRoute.FILE_NAME)

    /** T108: whether this process restored a route from [SessionRoute], and when it had been saved (`GET /route` `ui.restored`). */
    @Volatile var restored: Map<String, Any?>? = null
        private set
    private val restoreStarted = java.util.concurrent.atomic.AtomicBoolean(false)

    /** T108: reads the saved route back once per process (on the planning worker), unless something was planned meanwhile. */
    fun restoreOnce() {
        if (!restoreStarted.compareAndSet(false, true)) return
        worker.execute {
            val f = sessionFile()
            val r = runCatching { if (f.isFile) SessionRoute.decode(f.readText(Charsets.UTF_8)) else null }.getOrNull() ?: return@execute
            if (plan != null || start != null) return@execute
            setEnds(r.from ?: RouteOrigin.End(r.start.first, r.start.second), r.to ?: RouteOrigin.End(r.end.first, r.end.second))
            restored = linkedMapOf("routeId" to r.plan.route.id, "savedAt" to r.savedAt, "points" to r.plan.route.points.size, "directions" to r.plan.instructions.size, "tripKind" to r.kind?.key, "tripKindReason" to r.kindReason?.key)
            // T276: the kind and whether a tap chose it; a file without them reads by the mode (on foot: Hike, unknown).
            val c = r.kind?.let { KindChoice(it, r.kindReason ?: KindReason.UNKNOWN) } ?: TripKinds.choose(r.plan.mode, emptyMap())
            tappedKind = if (c.reason == KindReason.TAP) c.kind else null
            kindFor(r.plan, c)
            persistedKind = c
            val restoredFuel = r.fuel?.let { SessionFuel(r.plan.route.id, it) } // T285: the line survives a restart
            ui { if (plan == null && phase == "idle") { phase = "route"; mode = r.plan.mode; plan = r.plan; tripKind = c.kind; kindReason = c.reason; message = null; fuel = restoredFuel } }
            overlay.show(r.plan.route.points, null, null, r.plan.layers) // T448
            Log.i(RoutePlanner.TAG, "restored the unsaved route ${r.plan.route.id} (${r.plan.route.points.size} points)")
        }
    }

    /** T108: writes [p] as the unsaved route ([SessionRoute]); null deletes it. */
    private fun persist(p: PlannedRoute?, kind: KindChoice? = null, fuelNow: FuelComparison? = null) {
        val s = fromEnd
        val e = toEnd
        persistedKind = kind
        runCatching {
            val f = sessionFile()
            if (p == null || s == null || e == null) { f.delete(); return@runCatching }
            val text = SessionRoute.encode(p, s.lat to s.lon, e.lat to e.lon, System.currentTimeMillis(), s, e, kind?.kind, kind?.reason, fuelNow)
            ReplaceFile.write(f, text)
        }.onFailure { Log.w(RoutePlanner.TAG, "could not save the unsaved route", it) }
    }

    /** Sets both ends: the volatile pair the planner reads, and the card's Compose mirror. */
    private fun setEnds(f: RouteOrigin.End?, t: RouteOrigin.End?) {
        fromEnd = f
        toEnd = t
        ui { from = f; to = t }
    }

    /**
     * A long-press at ([lat], [lon]): the start, then the end (which plans the route), then a new start. T114: after
     * Choose on map (`pickStart`) it is the start of a route to the end already chosen.
     */
    fun longPress(lat: Double, lon: Double) {
        longPresses++
        if (phase == "planning") return
        val chosenEnd = toEnd
        if (phase == "pickStart" && chosenEnd != null) {
            val travel = mode
            waitToken.incrementAndGet()
            worker.execute { runCatching { plan(lat, lon, chosenEnd.lat, chosenEnd.lon, travel, "Route", WAIT_MS, RouteOrigin.End(lat, lon), chosenEnd) } }
            return
        }
        val s = fromEnd
        if (phase == "start" && s != null) {
            val travel = mode
            worker.execute { runCatching { plan(s.lat, s.lon, lat, lon, travel, "Route", WAIT_MS, s, RouteOrigin.End(lat, lon)) } }
            return
        }
        waitToken.incrementAndGet()
        waitingFor = -1
        setEnds(RouteOrigin.End(lat, lon), null)
        failure = null
        newRoute(null) // T276: a new route guesses its kind again
        everydayPoints = null
        ui { phase = "start"; plan = null; tripKind = TripKinds.byMode(mode); kindReason = tripKind?.let { KindReason.MODE }; message = "Long-press the end point"; fromOpen = false }
        overlay.show(null, start, null)
        RoutePlanner.ensure() // build or load the graph while the user picks the end
    }

    /**
     * T114, "Route to here": a route from the phone's position ([currentFix] at this moment) to ([lat], [lon]) in the
     * card's mode. With no fix it waits for the first one (see the class comment). Runs on the planning worker, or with
     * [wait] on the calling thread (the debug route; never the main thread), so the answer already holds the plan.
     */
    fun routeTo(lat: Double, lon: Double, wait: Boolean = false, travel: TravelMode? = null, newRoute: Boolean = true) {
        val fresh = if (newRoute) newRoute(null) else null // T276: a new route guesses its kind again (Your location re-plans the same one)
        val token = waitToken.incrementAndGet()
        val t = travel ?: fresh ?: mode // T263: a new route in the activity's mode
        if (travel != null) ui { mode = travel }
        val job = { routeToNow(token, RouteOrigin.End(lat, lon), t) }
        if (wait) job() else worker.execute(job)
    }

    private fun routeToNow(token: Long, dest: RouteOrigin.End, travel: TravelMode) {
        if (token != waitToken.get()) return
        val now = System.currentTimeMillis()
        val fix = currentFix()
        if (fix != null) {
            val origin = RouteOrigin.end(fix, now)
            lastRouteTo = linkedMapOf("at" to now, "origin" to origin.json(), "waited" to false)
            runCatching { plan(fix.lat, fix.lon, dest.lat, dest.lon, travel, "Route", WAIT_MS, origin, dest) }
            return
        }
        val loc = locationState()
        lastRouteTo = linkedMapOf("at" to now, "origin" to null, "waited" to true, "location" to loc)
        failure = null
        waitPolls = 0
        waitingFor = token
        setEnds(null, dest)
        persist(null)
        ui {
            phase = if (loc == "on") "waitingFix" else "noLocation"
            plan = null; directionsOpen = false; fromOpen = false
            message = if (loc == "on") RouteOrigin.WAITING else RouteOrigin.LOCATION_OFF
        }
        overlay.show(null, null, LatLng(dest.lat, dest.lon))
        RoutePlanner.ensure() // build or load the graph while the fix comes
        main.postDelayed({ worker.execute { pollFix(token) } }, WAIT_POLL_MS)
    }

    /** T114: one look for the origin of a route to here that waits for it (planning worker); plans on the first fix. */
    private fun pollFix(token: Long) {
        if (token != waitToken.get() || waitingFor != token) return
        val dest = toEnd ?: return
        waitPolls++
        val fix = currentFix()
        if (fix == null) {
            val loc = locationState()
            ui {
                if (phase == "waitingFix" || phase == "noLocation") {
                    phase = if (loc == "on") "waitingFix" else "noLocation"
                    message = if (loc == "on") RouteOrigin.WAITING else RouteOrigin.LOCATION_OFF
                }
            }
            main.postDelayed({ worker.execute { pollFix(token) } }, WAIT_POLL_MS)
            return
        }
        val now = System.currentTimeMillis()
        val origin = RouteOrigin.end(fix, now)
        val since = (lastRouteTo?.get("at") as? Long) ?: now
        lastRouteTo = lastRouteTo.orEmpty() + linkedMapOf("origin" to origin.json(), "fixAfterMs" to now - since, "polls" to waitPolls)
        runCatching { plan(fix.lat, fix.lon, dest.lat, dest.lon, mode, "Route", WAIT_MS, origin, dest) }
    }

    /**
     * T114: the phone's position now: the newer of the recorder's last fix and the map's device fix (the recorder's on a
     * tie), as `Tracking.dropWaypoint` chooses "here"; null with neither. Off the main thread (it waits for the tracking thread).
     */
    fun currentFix(): RouteOrigin.Fix? {
        val app = DystopoApp.instance
        val device = app.map.lastLocation?.let { RouteOrigin.Fix(it.latitude, it.longitude, it.time, "device") }
        val t = Tracking.of(app)
        val rec = runCatching { t.call { t.recorder.lastFix } }.getOrNull()?.let { RouteOrigin.Fix(it.lat, it.lon, it.time, "recorder") }
        return RouteOrigin.choose(rec, device)
    }

    /** T114: `on`, `noPermission` (the app may not read the location) or `off` (the phone's location setting is off). */
    fun locationState(): String {
        val app = DystopoApp.instance
        if (!io.github.jasondorjeshort.dystopo.app.controls.Recenter.permitted(app)) return "noPermission"
        val lm = app.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return "on"
        val on = runCatching {
            if (Build.VERSION.SDK_INT >= 28) lm.isLocationEnabled
            else listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER).any { lm.isProviderEnabled(it) }
        }.getOrDefault(true)
        return if (on) "on" else "off"
    }

    /**
     * T114, From › "Your location": the same destination from the phone's position (after a Swap, the end that is not
     * the fix). False when there is no placed end to route to.
     */
    fun fromHere(wait: Boolean = false): Boolean {
        val t = toEnd
        val f = fromEnd
        val dest = when {
            t != null && !t.isFix -> t
            f != null && !f.isFix -> f
            else -> return false
        }
        ui { fromOpen = false }
        routeTo(dest.lat, dest.lon, wait, newRoute = false)
        return true
    }

    /** T114, From › "Choose on map": the next long-press is the start of a route to the same end. Main thread. */
    fun chooseOnMap(): Boolean {
        val t = toEnd ?: return false
        if (phase == "planning") return false
        waitToken.incrementAndGet()
        waitingFor = -1
        failure = null
        persist(null)
        setEnds(null, t)
        ui { phase = "pickStart"; plan = null; message = RouteOrigin.PICK_START; fromOpen = false; directionsOpen = false }
        overlay.show(null, null, LatLng(t.lat, t.lon))
        return true
    }

    /** T114, From › "Swap": the same two ends the other way round, planned again (on the calling thread with [wait]). */
    fun swap(wait: Boolean = false): Boolean {
        val f = fromEnd ?: return false
        val t = toEnd ?: return false
        if (phase == "planning") return false
        waitToken.incrementAndGet()
        ui { fromOpen = false }
        val travel = mode
        val name = plan?.route?.name ?: "Route"
        val job = { runCatching { plan(t.lat, t.lon, f.lat, f.lon, travel, name, WAIT_MS, t, f) }; Unit }
        if (wait) job() else worker.execute(job)
        return true
    }

    /**
     * Plans from start to end and shows the result (blocking; never on the main thread). T114: [fromAs] and [toAs] say
     * what each end is (the phone's fix or a placed point); placed points when null, as `POST /route` plans. T119: returns
     * once the main thread has made the result the session's ([UiPublish.publish], at most [PUBLISH_MS]), so whatever
     * the caller does next (`POST /route` answering, then `GET /nav/directions?route=current`) sees it.
     */
    fun plan(
        fromLat: Double, fromLon: Double, toLat: Double, toLon: Double, travel: TravelMode, name: String, waitMs: Long,
        fromAs: RouteOrigin.End? = null, toAs: RouteOrigin.End? = null,
    ): RouteResult {
        waitingFor = -1
        val f = fromAs ?: RouteOrigin.End(fromLat, fromLon)
        val t = toAs ?: RouteOrigin.End(toLat, toLon)
        // T578d: the route shown, when this asks for the same way: it comes back if there is not the memory to plan it again.
        shown = plan?.takeIf { phase == "route" }?.let { ShownRoute(it, fromEnd, toEnd, fuel, avoided, tripKind, kindReason, everyday, awaited) }?.takeIf { it.sameWay(f, t, travel, AppSettings.drivePreference) }
        setEnds(f, t)
        everydayPoints = null
        val byMode = TripKinds.byMode(travel)
        // T276: no foot chip is lit while a route on foot is planning; the other modes' kind is their own.
        if (shown == null) dropCompare() // T285: the comparison of the route before is dropped; T578d: not yet where that may come back
        ui { phase = "planning"; mode = travel; plan = null; fuel = null; avoided = null; tripKind = byMode; kindReason = byMode?.let { KindReason.MODE }; message = PLANNING_ROUTE; fromOpen = false }
        overlay.show(null, start, end)
        val a = answer(fromLat, fromLon, toLat, toLon, travel, name, waitMs, fromAs, toAs)
        awaited = a.awaited // before the card shows it
        a.notReady?.let { e ->
            dropCompare()
            uiq.publish(PUBLISH_MS) { phase = "failed"; message = a.line }
            waitForBuilds(a, null, travel, name) // T559 (2)
            throw e
        }
        return PlanEnd(object : PlanEnd.On {
            override fun found(p: PlannedRoute) = found(p, a, travel, name, fromLat, fromLon, toLat, toLon)
            override fun putBack(s: ShownRoute, line: String) = RouteSession.putBack(line)
            override fun failed(r: RouteResult.Failed) { RouteSession.failed(r) }
            override fun wait(planId: String?, line: String?) = waitForBuilds(a, planId, travel, name, line)
        }).end(a.result!!, a.line, shown)
    }

    /** T578d: the route shown before a plan of the same way, until that ends ([ShownRoute]); a comparison that ends meanwhile is noted here. */
    @Volatile private var shown: ShownRoute? = null

    /** T578d: the card as it was before the plan, with [line]; its saved file was not touched, the camera stays, and no second plan is started. */
    private fun putBack(line: String) {
        val s = shown ?: return
        setEnds(s.from, s.to)
        awaited = s.awaited
        everydayPoints = if (s.everyday) s.plan.route.points else null
        uiq.publish(PUBLISH_MS) {
            val last = shown ?: s // with a comparison that ended meanwhile
            phase = "route"; plan = s.plan; fuel = last.fuel; avoided = last.avoided; tripKind = s.kind; kindReason = s.reason; message = line
            shown = null
        }
        overlay.show(s.plan.route.points, null, null, s.plan.layers)
    }

    /** A plan's route [p] made the card's, and what follows from it. */
    private fun found(p: PlannedRoute, a: Answer, travel: TravelMode, name: String, fromLat: Double, fromLon: Double, toLat: Double, toLon: Double) {
        val found = RouteResult.Found(p)
        shown = null
        dropCompare() // T285: of the route before
        failure = null
        val kind = TripKinds.of(found.plan, tappedKind) // T276: the mode's, the tapped chip's, or the guess
        kindFor(found.plan, kind)
        // T285: what the drive was asked for, and the comparison to come (least fuel on the phone's packs).
        val compare = FuelComparison.of(found.plan, AppSettings.drivePreference)
        val sessionFuel = compare?.let { SessionFuel(found.plan.route.id, it) }
        persist(found.plan, kind, compare) // T108: outlives the process
        uiq.publish(PUBLISH_MS) { phase = "route"; plan = found.plan; fuel = sessionFuel; tripKind = kind.kind; kindReason = kind.reason; message = a.line } // T119: before the caller answers
        waitForBuilds(a, found.plan.route.id, travel, name) // T559 (2): after the card shows it, so a build ended meanwhile finds it
        if (compare?.wantsLeastTime == true) compareLater(found.plan, compare, fromLat, fromLon, toLat, toLon)
        avoidLater(found.plan, fromLat, fromLon, toLat, toLon) // T480: after the card shows the route
        overlay.show(found.plan.route.points, null, null, found.plan.layers) // T448: B dashed
        // T49: show the whole route. T114: once the finished card has been measured (it grows by the numbers, the
        // trails and the actions after planning, and the fit used to leave the start, the phone's position, under it).
        main.postDelayed({ if (plan === found.plan) fitCamera(found.plan) }, FIT_AFTER_MS)
    }

    /**
     * T559: a plan's answer before anything of the card's changes: the route or the worded failure ([result]), or [notReady] with
     * no network; [line], the card's line; [waits], the builds (id and name) that were still going on where an end lies.
     */
    private class Answer(val result: RouteResult?, val line: String?, val waits: List<Pair<String, String>> = emptyList(), val notReady: RoutePlanner.NotReady? = null) {
        /** T578b: the blocks to build once the download that [waits] names has ended ([RouteSteps.Outcome.loading]). */
        var loading: Set<Square> = emptySet()

        /** T573b: of [waits] the download that still brings ground on the way ([RoutePieces.coming]): the route is planned again when it ends, and the card does not speak of it. */
        var brings: String? = null

        /** T578b: what the phone had when this was planned ([RoutePlanner.standing]). */
        var standing: Any? = null

        /** T578b: how far it came in building what its searches met, with the plans before it. */
        var course: RouteSteps.Course = RouteSteps.Course()

        /** Whether a failure's [line] is a build's ("still being built"), not a reason of its own. */
        val blamed: Boolean get() = notReady != null || (result as? RouteResult.Failed)?.details?.get("reason") == "area-building"

        /** T578c: [line], when a build goes on after which the app plans the route again; null when nothing is waited for, or the failure has a reason of its own. */
        val awaited: String? get() = line.takeIf { blamed && waits.any { it.first != brings || loading.isNotEmpty() } }
    }

    /** [worded], and what the route waits for of a download at work under it. */
    private fun answer(
        fromLat: Double, fromLon: Double, toLat: Double, toLon: Double, travel: TravelMode, name: String, waitMs: Long,
        fromAs: RouteOrigin.End?, toAs: RouteOrigin.End?, asks: Boolean = true, before: RouteSteps.Course = RouteSteps.Course(),
    ): Answer {
        var loading: Map<Square, String> = emptyMap()
        var course = before
        val brings = runCatching { RoutePieces.coming(fromLat to fromLon, toLat to toLon) }.getOrNull()?.let(GraphBuilds::downloadId) // before the plan, as it may end meanwhile
        val standing = runCatching { RoutePlanner.standing() }.getOrNull() // before the plan: a build that ends during it changes this
        val a = worded(fromLat, fromLon, toLat, toLon, travel, name, waitMs, fromAs, toAs, asks, before) { loading = it.loading; course = it.course }.also { it.standing = standing; it.course = course }
        val ends = loading.values.map(GraphBuilds::downloadId).toSet() + listOfNotNull(brings)
        if (ends.isEmpty() || a.waits.any { it.first == RouteAsk.ID }) return a // its own pieces come first, and it looks again then
        return Answer(a.result, a.line, a.waits + ends.map { it to ROUTE_ASK_NAME }, a.notReady).also { it.loading = loading.keys; it.brings = brings; it.standing = standing; it.course = course }
    }

    /** Plans and words the answer; touches neither the card, the saved route, the line nor the camera. Blocking. */
    private fun worded(
        fromLat: Double, fromLon: Double, toLat: Double, toLon: Double, travel: TravelMode, name: String, waitMs: Long,
        fromAs: RouteOrigin.End?, toAs: RouteOrigin.End?, asks: Boolean, before: RouteSteps.Course, seen: (RoutePlanner.Planned) -> Unit,
    ): Answer {
        fun no(f: RouteResult.Failed, waits: List<Pair<String, String>> = emptyList()) = Answer(f, f.message, waits)
        val planned = try {
            RoutePlanner.planned(fromLat, fromLon, toLat, toLon, travel, name, waitMs, asks = asks, before = before)
        } catch (e: OutOfMemoryError) {
            // T578d: outside the search ([LongRoutes.held]): in what a plan opens before it.
            LongRoutes.free()
            return no(LongRoutes.memoryShort(mapOf("outOfMemory" to true)))
        } catch (e: AreaRouting.DiscRefused) {
            // T432 (ADR 0073): an end's disc does not fit the heap even at 1 km.
            return no(RouteResult.Failed(RouteFailure.EMPTY_GRAPH, DISC_TOO_DENSE, mapOf("reason" to "disc-refused", "disc" to e.plan.json())))
        } catch (e: LongRoutes.RoadsRefused) {
            // T448 (ADR 0073, Refusals): the heap guard refused B; lifted by Try again, the guard's retry or `POST /route/build?roads=1&force=1`.
            return no(RouteResult.Failed(RouteFailure.EMPTY_GRAPH, LongRoutes.refusedSentence(e.needBytes), mapOf("reason" to io.github.jasondorjeshort.dystopo.routing.RoadsLayer.REFUSED, "needBytes" to e.needBytes)))
        } catch (e: LongRoutes.RoadsBuilding) {
            // T448: B is still being built past the wait.
            return no(RouteResult.Failed(RouteFailure.EMPTY_GRAPH, LongRoutes.ROADS_BUILDING, mapOf("reason" to ROADS_BUILDING_REASON, "roads" to e.state.json())))
        } catch (e: AreaRouting.Building) {
            // T432: the area's route network is still being built past the wait.
            return no(RouteResult.Failed(RouteFailure.EMPTY_GRAPH, AREA_BUILDING, mapOf("reason" to "area-building", "area" to e.state.json())), listOf(e.state.buildId to e.state.buildName))
        } catch (e: RoutePlanner.NotReady) {
            // T255: an end no offline map with a vector archive covers: no trail network to wait for there; a failure that
            // says why (the Offline maps link, Try Crow), whatever the graph of a pack elsewhere is doing.
            val cov = coverage(fromLat, fromLon, toLat, toLon)
            if (cov != MapCoverage.VECTOR) return no(RouteResult.Failed(RouteFailure.EMPTY_GRAPH, routeSentence(cov), mapOf("reason" to cov.code)))
            val s = e.state
            val why = when {
                s == null -> "this map has no trail data (no vector archive)"
                s.status == "refused" -> GRAPH_TOO_LARGE // T149: the heap guard refused the build
                s.status == "downloading" -> GRAPH_DOWNLOADING // T189: the graph shipped with the map is still arriving
                s.status == "cancelled" -> buildEndedLine(s.buildName, GraphBuilds.End.CANCELLED, found = false) // T559
                s.status == "error" -> "the trail network could not be built: ${s.error}"
                !s.busy -> NO_WAYS_HERE // T578b: every block at the ends was looked at
                else -> "the trail network is still being built (${s.json()["progress"] ?: s.status}); try again in a moment"
            }
            return Answer(null, noPiecesLine(e.ask?.plan?.let { it.done to it.total }, e.ended) ?: why, e.ask?.let { listOf(RouteAsk.ID to ROUTE_ASK_NAME) } ?: listOfNotNull(s?.takeIf { it.busy }?.let { it.buildId to it.buildName }), e)
        }
        seen(planned)
        // T559 (2): the builds still going on past the wait where an end lies: the route is planned again once one is ready.
        // T578b: the route's own pieces come first, so where they are being built the route waits for them alone.
        val waits = planned.ask?.let { listOf(RouteAsk.ID to ROUTE_ASK_NAME) } ?: listOfNotNull(planned.packBuilding?.let { it to planned.packName.orEmpty() }, planned.areaBuilding?.let { it.id to it.name })
        val r = planned.result
        if (r !is RouteResult.Failed) return Answer(r, foundLine(planned.changed, planned.ask != null, planned.packName, planned.areaBuilding?.name, planned.unbuilt, planned.short), waits)
        if (LongRoutes.short(r)) return no(r) // T578d: nothing that is being built would lift it
        // T114: an end that is the phone's position, off the network, is said so ("of your location").
        var result: RouteResult.Failed = r
        val drive = travel == TravelMode.DRIVE
        if (fromAs?.isFix == true) result = OffNetwork.atFix(result, start = true, AppSettings.units, drive)
        if (toAs?.isFix == true) result = OffNetwork.atFix(result, start = false, AppSettings.units, drive)
        if (planned.changed) result = result.copy(message = updatedLine(result.message)) // T578b
        // T448 (ADR 0073): the ends are on different maps and the phone holds no major roads to join them.
        // T578b: not while what is missing between them is being built: the route waits for that.
        val asked = planned.ask?.takeIf { result.reason in RouteStop.UNJOINED || result.reason == RouteFailure.EMPTY_GRAPH || planned.beside || planned.areaBuilding != null || planned.packBuilding != null }
        if (asked != null) return no(result.copy(message = stillPreparingLine(asked.plan.done, asked.plan.total), details = result.details + ("reason" to "area-building")), waits)
        if (planned.beside) planned.ended?.let { result = result.copy(message = twoLines(result.message, askEndedLine(it, found = false))) } // the road it is near may lie in a piece nobody builds
        if (result.reason == RouteFailure.ROADS_MISSING) return no(result.copy(message = LongRoutes.ROADS_MISSING_SENTENCE, details = result.details + ("reason" to result.reason.code)), waits)
        // T432 (the verifier's FIX): no path between ends on end discs that do not join is the phone's limit, not the roads'.
        // T448: a drive between such discs is joined across B (LongRoutes), so its failure is the join's own; walks, hikes
        // and bike routes are never joined and keep this sentence.
        // T465: a walk, hike or bike route between maps apart, refused before any build: its line says to plan a drive.
        // T472: a walk, hike or bike route on one area's graph past the search's limit: its own line, as the drive-only one.
        if (result.details["reason"] == LongRoutes.DRIVE_ONLY_REASON || result.details["reason"] == LongRoutes.AREA_SEARCH_LIMIT_REASON) return no(result, waits)
        val stillBuilding = result.copy(message = AREA_BUILDING, details = result.details + ("reason" to "area-building"))
        // T559: an end only in a pack whose graph is still being built; any other failure keeps its own reason.
        if (planned.buildIsCause) return no(stillBuilding, waits)
        val sel = planned.selection
        if (result.reason == RouteFailure.NOT_CONNECTED && travel != TravelMode.DRIVE && sel != null && sel.discsApart) {
            // T472: on discs only while the area's graph builds past the wait: the area routes once it is built, so say that.
            if (sel.building) return no(stillBuilding, waits)
            // T578b: on discs for want of pieces nobody builds: not the area's size, but why they are missing.
            if (sel.unbuilt) return no((planned.ended ?: GraphBuilds.End.FAILED).let { LongRoutes.notBuilt(result, askEndedLine(it, found = false, refusedWayOut(travel, result.reason)), it) }, waits)
            sel.outcome = AreaRouting.DISCS_APART_REASON
            return no(result.copy(message = DISCS_APART, details = result.details + ("reason" to AreaRouting.DISCS_APART_REASON)), waits)
        }
        // T255: the reason code; an end with map tiles only (or nothing) says so rather than the far pack's "off the network".
        val cov = coverage(fromLat, fromLon, toLat, toLon)
        return no(if (cov == MapCoverage.VECTOR) result.copy(details = result.details + ("reason" to cov.code)) else result.copy(message = routeSentence(cov), details = result.details + ("reason" to cov.code)), waits)
    }

    /**
     * T285 (ADR 0063 Decision 7): after least fuel is shown, the least-time route of the same ends on [compareWorker]; its
     * fuel and time complete [first]'s comparison, published and persisted unless the route changed meanwhile.
     */
    private fun compareLater(p: PlannedRoute, first: FuelComparison, fromLat: Double, fromLon: Double, toLat: Double, toLon: Double) {
        val token = compareToken.get()
        compareWorker.execute {
            if (token != compareToken.get()) { lastCompare = linkedMapOf("routeId" to p.route.id, "dropped" to "queued"); return@execute }
            if (shown?.plan === p) { // T578d: the same way is planned now: no second search beside it, and none after it where [p] comes back
                lastCompare = linkedMapOf("routeId" to p.route.id, "dropped" to "queued")
                ui { if (token == compareToken.get()) noteFuel(p, first.copy(state = LineState.NONE)) }
                return@execute
            }
            val t0 = android.os.SystemClock.elapsedRealtime()
            val r = runCatching { RoutePlanner.planLeastTime(fromLat, fromLon, toLat, toLon) }
            val ms = android.os.SystemClock.elapsedRealtime() - t0
            val found = (r.getOrNull() as? RouteResult.Found)?.plan
            val bytes = (found?.memory?.get("searchBytes") as? Number)?.toLong()
            val done = if (found != null) first.copy(leastTimeFuelIndex = found.fuelIndex, leastTimeS = found.timeS, state = LineState.READY, ms = ms, searchBytes = bytes)
            else first.copy(state = LineState.NONE, ms = ms, error = r.exceptionOrNull()?.message ?: (r.getOrNull() as? RouteResult.Failed)?.message)
            // A Clear or a new plan after the check waits for this write and then deletes or replaces the file.
            val dropped = synchronized(compareLock) { (token != compareToken.get()).also { d -> if (!d) persist(p, persistedKind, done) } }
            lastCompare = linkedMapOf("routeId" to p.route.id, "ms" to ms, "searchBytes" to bytes, "expanded" to found?.expanded, "dropped" to if (dropped) "running" else null, "comparison" to done.json())
            Log.i(RoutePlanner.TAG, "least-time comparison of ${p.route.id}: ${done.percent} %, ${done.minutes} min, $ms ms, $bytes search bytes" + if (dropped) " (dropped)" else "")
            if (dropped) return@execute
            ui {
                if (token != compareToken.get()) return@ui
                noteFuel(p, done)
            }
        }
    }

    /** [c] made [p]'s comparison: on the card, or in [shown] while the same way is planned again (T578d). Main thread. */
    private fun noteFuel(p: PlannedRoute, c: FuelComparison) {
        if (plan === p) fuel = SessionFuel(p.route.id, c) else shown = shown?.let { if (it.plan === p) it.copy(fuel = SessionFuel(p.route.id, c)) else it }
    }

    /**
     * T480: after the card shows [p], the closed road it avoided ([RoutePlanner.avoidedCheck]) on [compareWorker]; dropped
     * with the comparison's token (a new plan, a failure, Clear). Only from [plan]: a reroute never asks.
     */
    private fun avoidLater(p: PlannedRoute, fromLat: Double, fromLon: Double, toLat: Double, toLon: Double) {
        val token = compareToken.get()
        compareWorker.execute {
            if (token != compareToken.get() || shown?.plan === p) return@execute // T578d: nor beside a plan of the same way
            val c = runCatching { RoutePlanner.avoidedCheck(p, fromLat, fromLon, toLat, toLon) }
            lastAvoided = linkedMapOf<String, Any?>("routeId" to p.route.id) + (c.getOrNull()?.json() ?: mapOf("outcome" to "error", "error" to c.exceptionOrNull()?.message))
            val a = c.getOrNull()?.avoided ?: return@execute
            Log.i(RoutePlanner.TAG, "route ${p.route.id} avoids ${a.road} (${a.reason}, ratio ${a.ratio})")
            ui {
                if (token != compareToken.get()) return@ui
                if (plan === p) avoided = SessionAvoided(p.route.id, a) else shown = shown?.let { if (it.plan === p) it.copy(avoided = SessionAvoided(p.route.id, a)) else it } // T578d
            }
        }
    }

    // ---- T559 (2): the card's route once a build it did without has ended ----

    /** What the card did when a build a route waited for ended (`GET /route/status` `areaRouting.replan.card`). */
    @Volatile var lastReplan: Map<String, Any?>? = null
        private set

    /** The route the user has a copy of (saved, exported): the card keeps showing that one. */
    @Volatile private var takenId: String? = null

    /** T578c: the wait whose route the app plans again now ([replan]). */
    @Volatile private var again: ReplanWait? = null

    /** T578c: the line of the card's failure while that waits for a build ([Answer.awaited]); once the card has another line, nothing is waited for. */
    @Volatile private var awaited: String? = null

    /** T578c: what the card says now ([cardSays]): a route planned again for a card that has changed since is not this one's. */
    fun says(): CardSays = cardSays(phase, message, RouteAsk.now?.takeIf { it.busy }?.let { it.plan.done to it.plan.total }, waitingArea(), again?.step(cardNow()) == ReplanStep.RUN, awaits = message != null && message == awaited)

    /** The card now, for [ReplanWait.step]. Main thread. */
    private fun cardNow() = CardNow(
        phase, fromEnd, toEnd, mode, plan?.route?.id, takenId,
        busy = io.github.jasondorjeshort.dystopo.app.nav.NavSession.active || plan?.let { RouteSaveUiState.isOpen(it) } == true,
    )

    /** Waits for [a]'s builds with the card as it stands ([planId]: the route shown, null for a failure). Called once the card shows [a]. */
    private fun waitForBuilds(a: Answer, planId: String?, travel: TravelMode, name: String, line: String? = a.line) {
        val s = fromEnd ?: return
        val e = toEnd ?: return
        for ((id, build) in a.waits) {
            val w = ReplanWait(id, build, s, e, travel, name, planId, line, blamed = planId != null || a.blamed, blocks = if (GraphBuilds.isDownload(id)) a.loading else emptySet(), standing = a.standing, course = a.course, brings = id == a.brings, failed = (a.result as? RouteResult.Failed)?.reason)
            GraphBuilds.whenEnded(id) { how -> worker.execute { settle(w, how) } }
        }
    }

    /**
     * [w]'s build ended [how], on the planning worker. While navigating, or with the name field open, nothing of the card's changes:
     * it is looked at again each [HOLD_MS], and done once that is over if the card still holds the same route. Not dropped then:
     * the card comes back after navigation with its line "still being built", which would stay for ever.
     */
    private fun settle(w: ReplanWait, how: GraphBuilds.End) { settling.settle(w, how) }

    private val settling: Settling = Settling(object : Settling.On {
        override fun step(w: ReplanWait) = runCatching { DystopoApp.instance.map.onMain { w.step(cardNow()) } }.getOrDefault(ReplanStep.HOLD)
        override fun standing(): Any? = runCatching { RoutePlanner.standing() }.getOrNull()
        override fun later(again: () -> Unit) { main.postDelayed({ worker.execute(again) }, HOLD_MS) }
        override fun replan(w: ReplanWait, how: GraphBuilds.End) = RouteSession.replan(w, how)
        override fun downloaded(w: ReplanWait, how: GraphBuilds.End) = RouteSession.downloaded(w, how)
        override fun say(w: ReplanWait, how: GraphBuilds.End, text: String?) = RouteSession.say(w, how, text)
        override fun did(w: ReplanWait, how: GraphBuilds.End, what: String) = RouteSession.did(w, how, what)
    })

    /** T578b: the download under [w]'s route has ended: what it changed there is built, and the route planned again once that is done. */
    private fun downloaded(w: ReplanWait, how: GraphBuilds.End) {
        val plan = RouteAsk.Plan(user = false)
        val ask = try { RouteAsk.ask(w.blocks, plan) } finally { plan.close() }
        did(w, how, if (ask == null) "kept" else "asked")
        if (ask != null) w.on(RouteAsk.ID, ROUTE_ASK_NAME).let { n -> GraphBuilds.whenEnded(n.id) { h -> worker.execute { settle(n, h) } } }
    }

    /** The card's line, only while it is still the one that said [w]'s build goes on (a failure of another cause keeps its reason). */
    private fun say(w: ReplanWait, how: GraphBuilds.End, text: String?) {
        change(w) {
            if (!w.ownsLine(message)) return@change
            message = text
            failure = failure?.takeIf { it.details["reason"] == "area-building" }?.let { LongRoutes.notBuilt(it, text ?: it.message, how) } ?: failure
        }
    }

    /** Runs [block] on the main thread if [w] still holds then (navigation may have begun since [settle] looked); whether it ran. */
    private fun change(w: ReplanWait, block: () -> Unit): Boolean =
        runCatching { DystopoApp.instance.map.onMain { (w.step(cardNow()) == ReplanStep.RUN).also { if (it) block() } } }.getOrDefault(false)

    private fun did(w: ReplanWait, how: GraphBuilds.End, what: String) {
        if (what == "held" && lastReplan?.let { it["did"] == what && it["area"] == w.id && it["routeBefore"] == w.planId } == true) return // said once
        lastReplan = linkedMapOf("area" to w.id, "end" to how.name.lowercase(), "did" to what, "routeBefore" to w.planId, "rounds" to w.course.rounds, "at" to System.currentTimeMillis())
        Log.i(RoutePlanner.TAG, "route waiting for ${w.id} (${how.name.lowercase()}): $what")
    }

    /**
     * [w]'s route planned again, aside: the card, the saved route, the line and the camera change only once there is a better answer
     * ([change]). A route shown stays when the new plan fails; a failure shown takes the new reason. The camera moves only
     * where no route was shown: the ends are the same, and the user may be looking elsewhere.
     */
    private fun replan(w: ReplanWait, how: GraphBuilds.End) {
        again = w // T578c: until the card has the answer, or its line would say for a moment that the build goes on
        try { planAgain(w, how) } finally { again = null }
    }

    private fun planAgain(w: ReplanWait, how: GraphBuilds.End) {
        val a = runCatching { answer(w.from.lat, w.from.lon, w.to.lat, w.to.lon, w.travel, w.routeName, REPLAN_WAIT_MS, w.from, w.to, asks = false, before = w.courseOn(RoutePlanner.standing())) }
            .getOrElse { e -> Log.w(RoutePlanner.TAG, "the re-plan after ${w.id}", e); Answer(null, null) }
        val p = (a.result as? RouteResult.Found)?.plan
        if (p == null) {
            val f = a.result as? RouteResult.Failed
            // The route shown stays, and its line too while another build it waits for goes on.
            if (w.planId != null) { if (a.waits.isEmpty()) say(w, how, keptLine(w.line, f != null && LongRoutes.short(f))) }
            else change(w) { if (f != null) failure = f; awaited = a.awaited; message = a.line ?: if (w.id == RouteAsk.ID) askEndedLine(GraphBuilds.End.FAILED, found = false) else buildEndedLine(w.name, GraphBuilds.End.FAILED, found = false) }
            did(w, how, if (w.planId != null) "kept" else "failed")
            waitForBuilds(a, w.planId, w.travel, w.routeName, if (w.planId != null) w.line else a.line)
            return
        }
        val kind = TripKinds.of(p, tappedKind)
        val compare = FuelComparison.of(p, AppSettings.drivePreference)
        val shown = change(w) {
            dropCompare()
            failure = null
            kindFor(p, kind)
            phase = "route"; plan = p; fuel = compare?.let { SessionFuel(p.route.id, it) }; avoided = null
            tripKind = kind.kind; kindReason = kind.reason; message = a.line
            overlay.show(p.route.points, null, null, p.layers)
            if (w.planId == null) main.postDelayed({ if (plan === p && !io.github.jasondorjeshort.dystopo.app.nav.NavSession.active) fitCamera(p) }, FIT_AFTER_MS)
        }
        if (!shown) return settle(w, how) // the card changed, or navigation began, while it planned
        if (plan === p) persist(p, kind, compare)
        if (fromEnd == null) persist(null) // cleared meanwhile
        did(w, how, "planned")
        waitForBuilds(a, p.route.id, w.travel, w.routeName)
        if (compare?.wantsLeastTime == true) compareLater(p, compare, w.from.lat, w.from.lon, w.to.lat, w.to.lon)
        avoidLater(p, w.from.lat, w.from.lon, w.to.lat, w.to.lon)
    }
    // end T559

    /** The failure made the session's: no plan, the message, the ends on the map. */
    private fun failed(result: RouteResult.Failed): RouteResult.Failed {
        failure = result
        shown = null
        dropCompare() // T285
        persist(null)
        // T276: a failed route on foot lights the tapped chip, else Hike (no share to guess from).
        val c = TripKinds.choose(mode, emptyMap(), tapped = tappedKind)
        everydayPoints = null
        townShare = null
        uiq.publish(PUBLISH_MS) { phase = "failed"; plan = null; fuel = null; avoided = null; tripKind = c.kind; kindReason = c.reason; message = result.message }
        overlay.show(null, start, end)
        return result
    }

    /**
     * T255: what the offline maps hold at the two ends ([MapCoverage.ofRoute]), each read at the camera's zoom (the view's
     * source as [io.github.jasondorjeshort.dystopo.app.online.OnlineTiles.viewSource] names it). Off the UI thread.
     */
    private fun coverage(fromLat: Double, fromLon: Double, toLat: Double, toLon: Double): MapCoverage = runCatching {
        val app = DystopoApp.instance
        val zoom = runCatching { app.map.onMain { app.map.map?.cameraPosition?.zoom } }.getOrNull() ?: 12.0
        MapCoverage.ofRoute(PlaceSearch.routeCoverage(app, fromLat, fromLon, zoom), PlaceSearch.routeCoverage(app, toLat, toLon, zoom))
    }.getOrDefault(MapCoverage.VECTOR)

    /** T255: the card offers the Offline maps link: the route failed for want of an offline map at an end. */
    val needsOfflineMap: Boolean get() = phase == "failed" && failure?.details?.get("reason").let { it == MapCoverage.TILES_ONLY.code || it == MapCoverage.NO_MAP.code }

    /**
     * Plans the current start and end again in [travel] mode: in the background, or with [wait] (T49, the
     * debug route) on the calling thread, so the answer already holds the new route.
     */
    /**
     * T276: a tap on a chip. Walk or Hike holds its kind for this route ([tappedKind]) until Clear or a new route; on a
     * route already planned on foot, Walk and Hike change only the kind (the same routing: nothing is planned again, the
     * card and the markers follow). Any other chip drops a held foot kind and plans in its mode ([changeMode]).
     */
    fun tapChip(c: RouteChip, wait: Boolean = false) {
        tappedKind = if (c.mode == TravelMode.HIKE) c.kind else null
        val p = plan
        if (c.mode == TravelMode.HIKE && mode == TravelMode.HIKE && p != null && phase == "route") {
            val kind = TripKinds.of(p, c.kind)
            kindFor(p, kind)
            persist(p, kind)
            uiq.publish(PUBLISH_MS) { tripKind = kind.kind; kindReason = kind.reason }
            overlay.refreshWater()
            return
        }
        if (phase != "route" && phase != "planning") {
            ui { tripKind = if (c.mode == TravelMode.HIKE) c.kind else TripKinds.byMode(c.mode); kindReason = if (c.mode == TravelMode.HIKE) KindReason.TAP else KindReason.MODE }
        }
        changeMode(c.mode, wait)
    }

    /**
     * T276: a new route (not a re-plan of this one): [kind] is `POST /route`'s `kind=` (a tap), null to guess again. T263:
     * it opens in the current activity's mode ([newRouteMode]); a mode chosen on the card holds for this route's re-plans.
     */
    fun newRoute(kind: TripKind?): TravelMode {
        tappedKind = kind
        return newRouteMode().also { m -> ui { mode = m } }
    }

    /** T263: the mode a new route opens in, from the app's current activity (on foot Hike, read as Walk or Hike by the guess). */
    fun newRouteMode(): TravelMode = io.github.jasondorjeshort.dystopo.app.activity.ActivityMode.routeMode(AppSettings.trackActivity)

    fun changeMode(travel: TravelMode, wait: Boolean = false) {
        val s = fromEnd
        val e = toEnd
        ui { mode = travel }
        // T114: a route to here that still waits for its fix, or for a start on the map, plans in the new mode once it has one.
        if (s != null && e != null && phase != "planning" && phase != "pickStart") {
            val replan = { runCatching { plan(s.lat, s.lon, e.lat, e.lon, travel, plan?.route?.name ?: "Route", WAIT_MS, s, e) } }
            if (wait) replan() else worker.execute { replan() }
        }
    }

    /**
     * T49: moves the camera so the whole route shows, clear of the route card at the bottom (its last
     * measured top, at least [CARD_MIN_DP]) and, T122, of everything at the top of the map ([io.github.jasondorjeshort.dystopo.app.FitPadding]:
     * the search box, the online indicator and the right-hand chips, where a fixed 96 dp left the route under the Routes
     * chip). T265: the short way round across the antimeridian ([io.github.jasondorjeshort.dystopo.app.CameraFit]); a Line
     * route across the Pacific was framed over another continent. Main thread.
     */
    private fun fitCamera(p: PlannedRoute, via: String = "plan") {
        val pts = p.route.points
        if (pts.size < 2) return
        val cardTop = maxOf(BottomPanels.routeCardTop.value, CARD_MIN_DP)
        val fit = io.github.jasondorjeshort.dystopo.app.CameraFit.fit(
            pts.map { it.lat to it.lon }, cardTop, FIT_MS, { lastFit = lastFit?.plus("paddingDropped" to true) },
            { l -> lastFit = lastFit?.plus("landed" to l) }, // T485: where the camera landed, the ends' screen points with it
        ) ?: return
        lastFit = fit + mapOf("routeId" to p.route.id, "via" to via, "cardTopDp" to cardTop, "atMs" to System.currentTimeMillis())
    }

    /** T265: the card's Fit: the camera shows the whole route again (`GET /route` `lastFit.via` `fit`). Main thread. */
    fun fit(): Boolean {
        val p = plan ?: return false
        if (phase != "route") return false
        fitCamera(p, via = "fit")
        return true
    }

    fun clear() {
        waitToken.incrementAndGet() // T114: a route to here stops waiting
        shown = null
        dropCompare() // T285: the second plan's answer is dropped (before Clear deletes the session file)
        waitingFor = -1
        setEnds(null, null)
        failure = null
        persist(null) // T108: Clear and Keep drop the saved route (a small file delete)
        tappedKind = null // T276: a tapped chip holds until Clear
        everydayPoints = null
        townShare = null
        ui { phase = "idle"; plan = null; fuel = null; tripKind = null; kindReason = null; message = null; directionsOpen = false; fromOpen = false; moreOpen = false }
        overlay.show(null, null, null)
    }

    /** Saves the current route in `files/routes/`; null when there is none. */
    fun save(name: String? = null): File? {
        val p = plan ?: return null
        val route = if (name.isNullOrBlank()) p.route else p.route.copy(name = name)
        return RoutePlanner.save(route).also { f ->
            lastFile = f
            takenId = p.route.id // T559
            ui { message = "Saved to routes/${f.name}" }
            Log.i(RoutePlanner.TAG, "saved route ${route.id} to ${f.path}")
        }
    }

    /** T219: a line on the card ([io.github.jasondorjeshort.dystopo.app.SaveFile]'s "Saved ..."). */
    fun say(text: String) = ui { message = text; takenId = plan?.route?.id } // T559: the file has this route

    /** Writes the current route as GPX into `files/exports/`; null when there is none. */
    fun exportGpx(): File? {
        val p = plan ?: return null
        val dir = File(DystopoApp.instance.filesDir, "exports").apply { mkdirs() }
        val safe = p.route.name.replace(Regex("[^A-Za-z0-9._-]+"), "-").trim('-').ifEmpty { "route" }
        return File(dir, "route-$safe-${p.route.id.take(8)}.gpx").apply { writeText(RoutePlanner.gpx(p.route), Charsets.UTF_8) }.also { f ->
            lastFile = f
            takenId = p.route.id // T559
            ui { message = "GPX written to exports/${f.name}" }
        }
    }

    /**
     * T65: the route as Keep stores it (its points quantised like a trip's path, [RoutePath.fixed]), so the
     * card, the kept route, the trip card and navigation all measure the same points.
     */
    fun unifiedRoute(p: PlannedRoute): Route = p.route.copy(points = RoutePath.fixed(p.route.points, p.mode.label).points)

    @Volatile private var summaryCache: Pair<PlannedRoute, RouteSummary>? = null

    /**
     * T65: one ascent and descent figure per route. The router's own climb comes from the graph's DEM
     * samples per edge and differed from the kept route's by up to 50 m (wave 10 sweep); everything now
     * shows [RouteSummary] of the route's points (T24's 3 m hysteresis, the T45 hike model), computed once
     * per plan. The graph's numbers stay in `GET /route` under `graph`.
     */
    fun summaryOf(p: PlannedRoute): RouteSummary {
        summaryCache?.let { (k, v) -> if (k === p) return v }
        // T89: as Keep stores it (one trail leg; a drive keeps the router's time), so the card and the trip agree.
        val s = RouteSummary.of(RoutePath.planned(p.route.points, p.mode.label, p.timeS), emptyList(), samples = 0)
        summaryCache = p to s
        return s
    }

    /** `route` in `GET /route` and `POST /route`: the plan with [summaryOf]'s distance, climb and time, the graph's beside them. */
    fun routeJson(p: PlannedRoute, profile: Boolean): Map<String, Any?> {
        val s = summaryOf(p)
        return p.json(profile) + linkedMapOf(
            "distanceM" to RouteSummary.r1(s.distanceM), "ascentM" to s.ascentM?.let { RouteSummary.r1(it) }, "descentM" to s.descentM?.let { RouteSummary.r1(it) },
            "timeS" to s.timeS.roundToLong(), "time" to RouteSummary.hm(s.timeS),
            "graph" to linkedMapOf("ascentM" to p.ascentM?.let { RouteSummary.r1(it) }, "descentM" to p.descentM?.let { RouteSummary.r1(it) }, "timeS" to p.timeS.roundToLong()),
        )
    }

    /**
     * T217: `card` in `GET /route` and `POST /route`: the header and the line under it (`headline`, what the settings say now;
     * `drawnHeadline`, what the card last drew), the actions as drawn ([CardActions]), the overflow's state and each computed
     * line's `state` (`working`, `ready`, `none`) with its words ([LineState]). Never waits for an answer.
     */
    fun cardJson(): Map<String, Any?> {
        val p = plan
        val units = AppSettings.units
        // T276: an everyday route has none of the four lines, and nothing is computed for them.
        // T285: the drive's metric and its comparison with least time (both numbers whether or not the line shows).
        val f = fuel?.takeIf { p != null && it.planId == p.route.id }?.comparison
        val fuelJson = linkedMapOf<String, Any?>("metric" to p?.metric?.key, "fuel" to f?.json(), "avoided" to lastAvoided?.takeIf { p != null && it["routeId"] == p.route.id }?.plus("line" to p?.let { avoidedLine(it) })) // T480
        if (p != null && isEveryday(p.route.points)) return linkedMapOf<String, Any?>(
            "headline" to PaceSettings.headline(p), "drawnHeadline" to BottomPanels.routeCardHeadline,
            "basis" to PaceSettings.secondLine(p),
            "actions" to CardActions.of(phase, canTryCrow(), p != null && RouteSaveUiState.isOpen(p), canTryAgain(), LongRoutes.offersDrive(mode, failure)).map { it.json() }, "moreOpen" to moreOpen, "saveName" to RouteSaveUiState.json(), // T423
            "longRoute" to longRouteJson(p), // T448: a drive is everyday
            "lines" to linkedMapOf("water" to EVERYDAY_JSON, "exposure" to EVERYDAY_JSON, "bestStart" to EVERYDAY_JSON, "pastEffort" to EVERYDAY_JSON),
        ) + fuelJson
        return linkedMapOf(
            "headline" to p?.let { PaceSettings.headline(it) }, "drawnHeadline" to BottomPanels.routeCardHeadline,
            "basis" to p?.let { PaceSettings.secondLine(it) },
            "actions" to CardActions.of(phase, canTryCrow(), p != null && RouteSaveUiState.isOpen(p), canTryAgain(), LongRoutes.offersDrive(mode, failure)).map { it.json() }, "moreOpen" to moreOpen, "saveName" to RouteSaveUiState.json(), // T423
            "longRoute" to longRouteJson(p), // T448
            "lines" to linkedMapOf(
                "water" to if (p == null) LineState.NONE_JSON else RouteWater.lineJson(p.route.points, units),
                "exposure" to if (p == null) LineState.NONE_JSON else RouteExposure.lineJson(p.route.points, p.mode, units),
                "bestStart" to LineState.of(p?.let { RouteBestStart.start(it) }, ShadeText.BEST_START_WORKING) { it.line },
                "pastEffort" to LineState.of(p?.let { PaceSettings.pastEffortStarted(it.route.points, it.mode) }, null) { PaceSettings.pastEffortLine(it) },
            ),
        ) + fuelJson
    }

    /**
     * T448 (ADR 0073, Refusals and their lifts): the card's Try again, offered when the route failed for want of B (refused by the
     * heap guard, still building, not on the phone yet) or an end's disc did not fit.
     */
    fun canTryAgain(): Boolean = phase == "failed" && failure.let { f ->
        f != null && (f.reason == RouteFailure.ROADS_MISSING || f.details["reason"] in TRY_AGAIN_REASONS)
    }

    /** T448: Try again: B's refusal is lifted for the next ask (the guard is asked again now), and the same ends planned again. */
    fun tryAgain(wait: Boolean = false): Boolean {
        val s = fromEnd ?: return false
        val e = toEnd ?: return false
        if (phase == "planning") return false
        AreaRouting.Roads.state?.takeIf { it.status == "refused" }?.refusedAt = 0L
        val travel = mode
        val job = { runCatching { plan(s.lat, s.lon, e.lat, e.lon, travel, plan?.route?.name ?: "Route", WAIT_MS, s, e) }; Unit }
        if (wait) job() else worker.execute(job)
        return true
    }

    /**
     * T448 (ADR 0073): the card's Get for the roads rows a route needs (T434's offers: every country an area touches with no row),
     * each fetched by [io.github.jasondorjeshort.dystopo.app.areas.RoadsRows.get], as Offline maps' Get does. Any thread but main.
     */
    fun getRoads(): Map<String, Any?> {
        val app = DystopoApp.instance
        val offers = AreaRouting.Roads.status(app).offers
        val started = offers.map { o -> runCatching { io.github.jasondorjeshort.dystopo.app.areas.RoadsRows.get(o.country) }.fold({ it }, { linkedMapOf("country" to o.country, "error" to it.message) }) }
        lastRoadsGet = linkedMapOf("at" to System.currentTimeMillis(), "offers" to offers.map { it.json() }, "started" to started)
        ui { roadsRev++ }
        return lastRoadsGet!!
    }

    /** T448: the last Get from the card (`GET /route` `card.longRoute.get`). */
    @Volatile var lastRoadsGet: Map<String, Any?>? = null
        private set

    /** T448: bumped by a Get, so the card reads the roads' state again. */
    var roadsRev by objectStateOf(0)

    /**
     * T448: `card.longRoute`: the approximate lines of a joined route as the card draws them ([LongRoutes.approximateLines]), its
     * layers' metres, and on a failure the Get offer ([LongRoutes.offerLine], from T434's state) and Try again.
     */
    fun longRouteJson(p: PlannedRoute?): Map<String, Any?> {
        val f = failure?.takeIf { phase == "failed" }
        val roads = if (f == null) null else runCatching { AreaRouting.Roads.status(DystopoApp.instance) }.getOrNull()
        val offer = roads?.takeIf { LongRoutes.offersGet(it, f) }?.getBytes
        return linkedMapOf(
            "lines" to p?.let { LongRoutes.approximateLines(it, AppSettings.units) }.orEmpty(),
            "metersByLayer" to p?.metersByLayer?.entries?.associate { it.key.key to Math.round(it.value) },
            "roads" to roads?.state, "offer" to offer?.let { LongRoutes.offerLine(it) }, "offerBytes" to offer,
            "tryAgain" to canTryAgain(), "get" to lastRoadsGet,
        )
    }

    /** T114: no path between the two ends, and the card offers the straight line. */
    fun canTryCrow(): Boolean = phase == "failed" && failure != null && mode != TravelMode.CROW

    fun json(): Map<String, Any?> = linkedMapOf(
        "phase" to phase, "message" to message, "waiting" to waitingLine(), "says" to says().let { linkedMapOf("heading" to it.heading, "line" to it.line) }, "mode" to mode.label,
        // T276: the kind beside the mode (`everyday`, `backcountry`; null on foot while planning), why (`mode`, `share`,
        // `tap`, `unknown`), the share in town it was guessed from, the chip lit and the chips drawn, a held tap.
        "tripKind" to tripKind?.key, "tripKindReason" to kindReason?.key, "townShare" to townShare?.let { Math.round(it * 1000) / 1000.0 },
        "townShareThreshold" to TripKinds.threshold(mode), "chip" to chip?.key, "chips" to RouteChip.entries.map { it.key }, // T278: the mode's threshold
        "tapped" to tappedKind?.key,
        // T276: the computations an everyday route must not start (unchanged while one is shown).
        "computed" to linkedMapOf("water" to RouteWater.computed, "exposure" to RouteExposure.computed, "bestStart" to RouteBestStart.computed),
        "start" to start?.let { listOf(it.latitude, it.longitude) }, "end" to end?.let { listOf(it.latitude, it.longitude) },
        "longPresses" to longPresses, "overlayFeatures" to overlay.features, "overlayStyles" to overlay.styles, "overlayInstalled" to overlay.installedOnStyle, // T448: overlayStyles
        "summary" to plan?.let { PaceSettings.headline(it) }, "lastFile" to lastFile?.path,
        "cardHidden" to (io.github.jasondorjeshort.dystopo.app.nav.NavSession.active && phase != "idle"), // T65: hidden while navigating
        "via" to plan?.via?.map { it.first }, // T49: trail names
        "directions" to plan?.let { shownDirections(it).size }, "directionsOpen" to directionsOpen, // T102
        "lastFit" to lastFit, "layout" to BottomPanels.json(), // T49
        "restored" to restored, // T108: the unsaved route read back after the process restarted
        "fuelCompare" to lastCompare, // T285: the last least-time plan after least fuel (ms, search bytes)
        // T114: the two ends as the card names them, the From choices, the location state, the last route to here.
        "from" to fromEnd?.json(), "to" to toEnd?.json(), "fromOpen" to fromOpen, "fromChoices" to fromChoices(),
        "ends" to EndNames.json(fromEnd, toEnd), // T192: the From and To lines as drawn, the feature that named each
        "location" to locationState(),
        // T122: true only while the card waits for a fix with location on (`waitingFix`); `noLocation` waits for the
        // setting first, and read true here before.
        "waitingForFix" to (phase == "waitingFix" && waitingFor >= 0 && waitingFor == waitToken.get()),
        "routeTo" to lastRouteTo,
        "tripFit" to io.github.jasondorjeshort.dystopo.app.trips.Trips.lastFit, // T122: the trip editor's last fit, as lastFit
    )

    /** T114: what the From line's Change offers now (`here`, `map`, `swap`); empty while nothing can change. */
    fun fromChoices(): List<String> {
        val f = fromEnd
        val t = toEnd ?: return emptyList()
        if (phase == "planning" || phase == "start" || phase == "idle") return emptyList()
        return buildList {
            // Your location: not while the card already waits for it (waitingFix, noLocation).
            if (phase == "pickStart" || (f != null && (!f.isFix || t.isFix))) add("here")
            if (phase != "pickStart") add("map")
            if (f != null && (phase == "route" || phase == "failed")) add("swap")
        }
    }

    /** T276: a card line of an everyday route in `GET /route` `card.lines`: not drawn, never computed. */
    val EVERYDAY_JSON: Map<String, Any?> = linkedMapOf("state" to LineState.NONE, "text" to null, "everyday" to true)

    /** T448: failures the card's Try again lifts (B refused or still building; an end's disc too dense; T578d: the memory was short). */
    val TRY_AGAIN_REASONS = setOf(io.github.jasondorjeshort.dystopo.routing.RoadsLayer.REFUSED, ROADS_BUILDING_REASON, "disc-refused", io.github.jasondorjeshort.dystopo.routing.JoinedRouter.NO_MEMORY)

    /** How long a long-press waits for the graph to be built on first use. */
    const val WAIT_MS = 120_000L

    /** T559: how often a finished build looks whether navigation (or the name field) that held its re-plan is over. */
    const val HOLD_MS = 3_000L

    /** T559: how long a re-plan waits for another network still building (its end plans once more). */
    const val REPLAN_WAIT_MS = 2_000L

    /** T119: how long [plan] waits for the main thread to take its result (MapController.onMain's bound). */
    const val PUBLISH_MS = 5_000L

    /** T114: how often a route to here that waits for its origin looks for a fix. */
    const val WAIT_POLL_MS = 500L

    /** T49: camera fit animation, and the card height assumed before it has been measured. */
    const val FIT_MS = 600

    /** T114: how long after a plan the camera fits it, so the route card has recomposed and been measured. */
    const val FIT_AFTER_MS = 250L
    const val CARD_MIN_DP = 150f

    // T519
    /** T519: a replan's answer: the plan (null on a failure), the failure's notice and reason code, and how long it took. */
    class Replan(val plan: PlannedRoute?, val notice: String?, val reason: String?, val ms: Long)

    /**
     * T519 (ADR 0040's frozen-route branch, its Amendment 2026-12-15): "Reroute from here": a route from the fix
     * ([fromLat], [fromLon]) to the followed line's end ([toLat], [toLon]) in [travel], on this session's planning worker
     * (queued behind a card plan, never beside one), handed to [done] on that worker. Nothing of the card's is touched: no
     * `ui {}`, no ends, no persist, no comparison (the card's route and `route-session.json` stay as they were, so a restart
     * returns to the route as kept; ADR 0040: "A replan writes nothing to the store"), and the planner's last route stays the
     * card's ([RoutePlanner.planAside]). A failure's notice ([io.github.jasondorjeshort.dystopo.nav.Reroute.notice]): no
     * offline map with a vector archive under the fix, or no graph there, "No map data here to replan from"; the fix off the
     * network, "No road near you to replan from" for a drive, "No trail near you to replan from" otherwise; else the card's
     * own sentence for the failure.
     */
    fun replanAside(fromLat: Double, fromLon: Double, toLat: Double, toLon: Double, travel: TravelMode, name: String, done: (Replan) -> Unit) {
        worker.execute {
            val t0 = android.os.SystemClock.elapsedRealtime()
            val reroute = io.github.jasondorjeshort.dystopo.nav.Reroute
            val r = runCatching { RoutePlanner.planAside(fromLat, fromLon, toLat, toLon, travel, name, WAIT_MS) }
            val ms = android.os.SystemClock.elapsedRealtime() - t0
            val res = r.getOrNull()
            val noMap = res !is RouteResult.Found && travel != TravelMode.CROW && runCatching {
                val app = DystopoApp.instance
                val zoom = runCatching { app.map.onMain { app.map.map?.cameraPosition?.zoom } }.getOrNull() ?: 12.0
                PlaceSearch.routeCoverage(app, fromLat, fromLon, zoom) != MapCoverage.VECTOR
            }.getOrDefault(false)
            val answer = when {
                res is RouteResult.Found -> Replan(res.plan, null, null, ms)
                noMap -> Replan(null, reroute.NO_MAP, "noMap", ms)
                res is RouteResult.Failed -> Replan(null, reroute.notice(res.reason, travel, res.message), res.reason.code, ms)
                else -> when (val e = r.exceptionOrNull()) { // the plan's refusals, worded as the card words them
                    is RoutePlanner.NotReady -> Replan(null, if (e.ask != null) AREA_BUILDING else if (e.state == null) reroute.NO_MAP else when (e.state?.status) {
                        "refused" -> GRAPH_TOO_LARGE; "downloading" -> GRAPH_DOWNLOADING; else -> AREA_BUILDING
                    }, "notReady", ms)
                    is AreaRouting.Building -> Replan(null, AREA_BUILDING, "area-building", ms)
                    is AreaRouting.DiscRefused -> Replan(null, DISC_TOO_DENSE, "disc-refused", ms)
                    is LongRoutes.RoadsBuilding -> Replan(null, LongRoutes.ROADS_BUILDING, ROADS_BUILDING_REASON, ms)
                    is OutOfMemoryError -> { LongRoutes.free(); Replan(null, MEMORY_SHORT, io.github.jasondorjeshort.dystopo.routing.JoinedRouter.NO_MEMORY, ms) } // T578d
                    is LongRoutes.RoadsRefused -> Replan(null, LongRoutes.refusedSentence(e.needBytes), "roads-refused", ms)
                    else -> Replan(null, reroute.NO_MAP, "error: ${e?.message}", ms)
                }
            }
            Log.i(RoutePlanner.TAG, "replan from $fromLat,$fromLon in ${travel.label}: ${answer.plan?.let { "${it.route.points.size} points" } ?: answer.notice} ($ms ms)")
            runCatching { done(answer) }.onFailure { Log.w(RoutePlanner.TAG, "replan's answer", it) }
        }
    }
    // end T519
}

/**
 * T189 (ADR 0049's B): what the route planner asks before it builds a pack's trail network, and what `GET /route/status`
 * says of the graph it opened. Implemented by [io.github.jasondorjeshort.dystopo.app.packs.ShippedGraphs], read through
 * [RouteSession.shippedGraphs]. The planner's calls ([RoutePlanner], the round after T184): [awaitShipped] in its worker
 * before a build (state `downloading` meanwhile, the card's [GRAPH_DOWNLOADING]), and [source] in each pack's status.
 */
interface ShippedGraphWait {
    /**
     * Blocks the planner's worker while a graph shipped with pack [pack] downloads and progresses, or, when none is
     * downloading and a server is set, while the one its catalog offers for these archives ([vector], [dem]) downloads.
     * True when a graph file matching the archives is then beside [vector]; false when the planner should build (none
     * offered, a version or fingerprint mismatch, a failed download, or one stalled past [RouteSession.WAIT_MS]; the
     * reason is kept for [source]). [onProgress] gets the download's state while it waits.
     */
    fun awaitShipped(pack: String, vector: File, dem: File?, onProgress: (Map<String, Any?>) -> Unit = {}): Boolean

    /**
     * The status's `source` for [graphFile]: `shipped` (with the server's `builtAtMs` and where from) when it is the file
     * a download put there, `built` (with the reason nothing was shipped or taken) when the phone built it; null without
     * a file.
     */
    fun source(pack: String, graphFile: File): Map<String, Any?>?
}

/**
 * T255 (ADR 0031: listed for the owner): the route card's line when an end has map tiles only ([MapCoverage.TILES_ONLY]). T432:
 * not where an area kept as tiles holds the end (it routes, [PlaceSearch.routeCoverage]); only map tiles seen earlier or cut
 * from a wider zoom, with no area behind them, still say it.
 */
const val ROUTE_TILES_ONLY = "Routes need an offline map or a downloaded area here; this view has map tiles only"

/** T432 (ADR 0031: listed for the owner): the route card's line while an area's route network is still being built past the wait. */
const val AREA_BUILDING = "The route network for this area is still being built; try again in a moment"

/** T473 (ADR 0031, listed for the owner): the card's line while a route waits for an area's graph, in place of [PLANNING_ROUTE]. Pure, tested. */
fun buildingRoutesLine(area: String, done: Int, total: Int): String =
    if (total <= 0) "Building routes for $area" else String.format(java.util.Locale.US, "Building routes for %s: %,d of %,d", area, done.coerceIn(0, total), total)

/**
 * T473 (ADR 0031, listed for the owner): the card's line under a route found past the wait on the roads near each end while
 * [area]'s graph is still being built (a walk, hike or bike route that finds no path keeps [AREA_BUILDING]). Pure, tested.
 */
fun stillBuildingLine(area: String): String = "Routes in $area are still being built; this route uses the roads near each end"

/**
 * T559 (ADR 0031, listed for the owner): the line under a route found while the graph of the map [name], where an end lies, is still
 * being built. Pure, tested.
 */
fun packBuildingLine(name: String): String = "Routes in $name are still being built; this route is planned again once they are"

/**
 * T559 (ADR 0031, listed for the owner): the card's line once the build of [name] a route waited for has ended without a graph: under
 * a route [found] without it, else in place of "still being built". T614: [wayOut]: what to do where the memory was refused ([refusedWayOut]). Pure, tested.
 */
fun buildEndedLine(name: String, how: GraphBuilds.End, found: Boolean, wayOut: String = TRY_LATER): String = when {
    found -> "Routes in $name were not built; this route does without them"
    how == GraphBuilds.End.CANCELLED -> "Building routes in $name was cancelled; plan the route again to build them"
    how == GraphBuilds.End.REFUSED -> "Routes in $name need more memory than this phone has free$wayOut"
    else -> "Routes in $name could not be built"
}

/** T559: the card as a waiting re-plan finds it: [busy] while navigating or with the route's name field open, [takenId] the route saved or exported. */
internal class CardNow(val phase: String, val from: RouteOrigin.End?, val to: RouteOrigin.End?, val mode: TravelMode, val planId: String?, val takenId: String?, val busy: Boolean)

/** T559: what a finished build may do to the card now: change it, wait, or nothing any more. */
internal enum class ReplanStep { RUN, HOLD, DROP }

/**
 * T559: the card's route when it was answered without build [id] ([name] as the user knows it): its ends, mode, route ([planId], null
 * for a failure) and [line]; [blamed]: the line says that a build goes on, not another reason. T578b: [blocks] to build before that,
 * where [id] is a download's ([GraphBuilds.downloadId]); [standing]: what it was planned on ([RoutePlanner.standing]); [course]: how far
 * it came in building what its searches met. T573b: [brings]: that download brings ground on its way ([RouteBlocks.coming]). T614: [failed]: why the
 * failure on the card found no way; null for a route, or with no network at either end.
 */
internal class ReplanWait(val id: String, val name: String, val from: RouteOrigin.End, val to: RouteOrigin.End, val travel: TravelMode, val routeName: String, val planId: String?, val line: String?, val blamed: Boolean = true, val blocks: Set<Square> = emptySet(), val standing: Any? = null, val course: RouteSteps.Course = RouteSteps.Course(), val brings: Boolean = false, val failed: RouteFailure? = null) {
    /** The same route waiting for another build. */
    fun on(id: String, name: String) = ReplanWait(id, name, from, to, travel, routeName, planId, line, blamed, standing = standing, course = course, failed = failed)

    /** T578c, pure (`GraphBuildsTest`): [course] for a plan on what stands [now]: what was found out on other tiles, or under other settings, is forgotten. */
    fun courseOn(now: Any?): RouteSteps.Course = if (RoutePlanner.sameGround(standing, now)) course else course.anew()

    /**
     * Pure (`GraphBuildsTest`): whether the route is planned again now that the build has ended [how]: something came of it, or went,
     * since the answer on the card was planned ([standing] then, [now]; null: not known, which on both sides says nothing came). Else the same plan would wait for the same
     * ended build again, without end.
     */
    fun plansAgain(how: GraphBuilds.End, now: Any?): Boolean = (how == GraphBuilds.End.READY || how == GraphBuilds.End.GONE) && standing != now

    /** Pure: whether the card's [message] is still this wait's to change. */
    fun ownsLine(message: String?): Boolean = blamed && message == line

    /**
     * Pure (`GraphBuildsTest`). Cleared, reversed, planned anew or to other ends, in another mode: dropped (a new plan waits by
     * itself). Saved or exported: dropped, the card keeps the route the user has. Else held while [CardNow.busy].
     */
    fun step(c: CardNow): ReplanStep = when {
        c.from !== from || c.to !== to || c.mode != travel || c.planId != planId || c.phase != (if (planId == null) "failed" else "route") -> ReplanStep.DROP
        planId != null && c.takenId == planId -> ReplanStep.DROP
        c.busy -> ReplanStep.HOLD
        else -> ReplanStep.RUN
    }
}

/** T578b: what the card does once a build its route waited for has ended, apart from the app (`GraphBuildsTest`). On the planning worker. */
internal class Settling(private val on: On) {
    interface On {
        /** [ReplanWait.step] with the card as it is now; [ReplanStep.HOLD] where it cannot be read. */
        fun step(w: ReplanWait): ReplanStep

        /** [RoutePlanner.standing], or null. */
        fun standing(): Any?

        /** Runs [again] in a while. */
        fun later(again: () -> Unit)

        /** Plans [w]'s route again; where the card changed or navigation began meanwhile, it comes back to [settle]. */
        fun replan(w: ReplanWait, how: GraphBuilds.End)

        /** The download under it has ended: builds what that changed. */
        fun downloaded(w: ReplanWait, how: GraphBuilds.End)

        /** [w]'s build has ended [how]: [text] in place of the line that said it goes on. */
        fun say(w: ReplanWait, how: GraphBuilds.End, text: String?)
        fun did(w: ReplanWait, how: GraphBuilds.End, what: String)
    }

    fun settle(w: ReplanWait, how: GraphBuilds.End) {
        when (on.step(w)) {
            ReplanStep.DROP -> on.did(w, how, "dropped")
            ReplanStep.HOLD -> { on.did(w, how, "held"); on.later { settle(w, how) } }
            ReplanStep.RUN ->
                if (GraphBuilds.isDownload(w.id)) { if (w.brings && w.plansAgain(how, on.standing())) on.replan(w, how) else on.downloaded(w, how) }
                else if (w.plansAgain(how, on.standing())) on.replan(w, how)
                else if (how == GraphBuilds.End.READY || how == GraphBuilds.End.GONE) { // a build that brought nothing: another plan would end here again
                    if (w.line != MAP_UPDATED) on.say(w, how, askEndedLine(GraphBuilds.End.FAILED, found = w.planId != null))
                    on.did(w, how, "same")
                } else {
                    val wayOut = refusedWayOut(w.travel, w.failed) // T614
                    if (w.line != MAP_UPDATED) on.say(w, how, if (w.id == RouteAsk.ID) askEndedLine(how, found = w.planId != null, wayOut) else buildEndedLine(w.name, how, found = w.planId != null, wayOut)) // what has changed still has
                    on.did(w, how, "said")
                }
        }
    }
}

/** T473: the card's line while it plans: [buildingRoutesLine] while the plan waits for an area's graph ([AreaRouting.waiting]), else null. T578b: [preparingLine] while it waits for its own pieces. */
fun waitingLine(): String? = RouteAsk.now?.takeIf { it.busy }?.let { preparingLine(it.plan.done, it.plan.total) } ?: waitingArea()

/** T578c: [waitingLine] of an area's graph alone. */
private fun waitingArea(): String? = AreaRouting.waiting?.let { buildingRoutesLine(it.record.name, it.done, it.total) }

/** T448: a failure's reason while B is still being built past the plan's wait. */
const val ROADS_BUILDING_REASON = "roads-building"

/** T255: the same where nothing on the phone covers an end ([MapCoverage.NO_MAP]). */
const val ROUTE_NO_MAP = "Routes need an offline map or a downloaded area here"

/** T255: the card's line for a route an end of which no offline map with a vector archive covers (pure, tested). */
internal fun routeSentence(c: MapCoverage): String = if (c == MapCoverage.TILES_ONLY) ROUTE_TILES_ONLY else ROUTE_NO_MAP

/** T189: the route card's line while the trail network shipped with the map downloads (ADR 0031: listed for the owner). */
internal const val GRAPH_DOWNLOADING = "Downloading the trail network"

/** T189: the route status card's line when the trail network came with the map and nothing was built on the phone. */
internal const val GRAPH_SHIPPED = "Trail network downloaded with the map"

/** T285: [comparison] belongs to the plan whose route id is [planId] (a later plan never shows an earlier one's line). */
class SessionFuel(val planId: String, val comparison: FuelComparison)

/** T480: the closed road plan [planId] avoided ([RouteSession.avoided]). */
class SessionAvoided(val planId: String, val road: io.github.jasondorjeshort.dystopo.routing.Avoided)
