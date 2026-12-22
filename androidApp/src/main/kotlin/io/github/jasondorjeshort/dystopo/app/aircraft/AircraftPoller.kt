package io.github.jasondorjeshort.dystopo.app.aircraft

import android.content.Context
import android.location.Location
import android.net.ConnectivityManager
import android.os.Build
import android.os.SystemClock
import io.github.jasondorjeshort.dystopo.aircraft.AdsbLolSource
import io.github.jasondorjeshort.dystopo.aircraft.AircraftFetch
import io.github.jasondorjeshort.dystopo.aircraft.AircraftHttp
import io.github.jasondorjeshort.dystopo.aircraft.AircraftHttpReply
import io.github.jasondorjeshort.dystopo.aircraft.AircraftNoConnection
import io.github.jasondorjeshort.dystopo.aircraft.AircraftNow
import io.github.jasondorjeshort.dystopo.aircraft.AircraftQuery
import io.github.jasondorjeshort.dystopo.aircraft.AircraftQuota
import io.github.jasondorjeshort.dystopo.aircraft.AircraftRequestRule
import io.github.jasondorjeshort.dystopo.aircraft.AircraftSource
import io.github.jasondorjeshort.dystopo.aircraft.AircraftText
import io.github.jasondorjeshort.dystopo.aircraft.AircraftTracker
import io.github.jasondorjeshort.dystopo.aircraft.FeedState
import io.github.jasondorjeshort.dystopo.aircraft.Observer
import io.github.jasondorjeshort.dystopo.aircraft.ReplaySource
import io.github.jasondorjeshort.dystopo.aircraft.RouteTable
import io.github.jasondorjeshort.dystopo.aircraft.TrackPoint
import io.github.jasondorjeshort.dystopo.app.AppSettings
import io.github.jasondorjeshort.dystopo.app.BuildConfig
import io.github.jasondorjeshort.dystopo.app.DystopoApp
import io.github.jasondorjeshort.dystopo.app.online.ConnectFailed
import io.github.jasondorjeshort.dystopo.app.online.HttpGet
import io.github.jasondorjeshort.dystopo.app.online.HttpReply
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.IOException
import java.net.HttpURLConnection
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPInputStream

/** T311: what the poller last made: the aircraft drawn now, the feed's state and its status line, when, and who asked. */
data class AircraftView(
    val aircraft: List<AircraftNow>,
    val state: FeedState,
    val message: String?,
    val atMs: Long,
    val owners: Set<String>,
) {
    companion object {
        val EMPTY = AircraftView(emptyList(), FeedState.WAITING, null, 0L, emptySet())
    }
}

/**
 * T311: the one poll loop of the Flights data, driven by its callers. A caller that shows aircraft asks with
 * [request] (an owner name and the centre it wants, called again whenever the centre moves) and stops with [release]:
 * the map ([AircraftLayer], owner [MAP]) asks for its view's centre and a radius reaching the view's corners; the sky
 * views (owner `horizon`) for the resolved view location (T531: the phone's fix at `Here`, the chosen place at `At`). The latest request decides the query; the centre is always rounded to
 * 0.1° ([AircraftQuery.round]). It polls only while Flight tracking is on, someone asks, and the app is in the
 * foreground; one request per refresh interval whoever asks, so the day's count ([AircraftQuota]) is spent once.
 *
 * Once a second it makes [view] ([AircraftTracker]: positions moved up, stale marked, old dropped, routes checked,
 * distances and angles from the phone) and tells its listeners. Feed data stays in memory (ODbL); turning Flight
 * tracking off forgets it.
 *
 * T364 ([FlightAsks], the pattern: an overlay is one data switch and one show key per view, a hidden view stops asking):
 * with nobody asking nothing is built or published ([rebuilds], [publishes]) and no request is made; the once-a-second
 * ticker runs only while Flight tracking is on ([tickerRunning]) and is started again by the setting, a request or a
 * listener.
 *
 * T530 (ADR 0085's amendment sections 1 and 7): when to request is [AircraftRequestRule]'s, asked every tick, so a first
 * ask, a centre change (the sky views' release and ask again included), a return from the background and a settings
 * change all go through it: the interval since the last request, or early (2 s settle, never within 10 s of the last
 * request) when the asked centre is more than the distance setting ([AppSettings.AIRCRAFT_DISTANCE_KM]) from the last
 * answered centre or out of the last answered circle; a hold of the feed ([AircraftQuota]) is the answer until it ends.
 * The answered centre ([answeredQuery]) gives the waiting line "Flights here in about N s" ([message]). The deciding ask's
 * centre is a plain parameter of [request]: T531 feeds the view location's (`ViewLocationHolder.centre`), and the place
 * line's "Flights as of" reads [answeredAtMs] for that centre.
 */
object AircraftPoller {
    const val MAP = "map"
    private const val PREFS = "aircraft"
    private const val KEY_QUOTA = "quota"
    const val ROUTE_ASSET = "aircraft/routes.gzip"

    private val ticker = Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "dystopo-aircraft").apply { isDaemon = true } }
    private val poller = Executors.newSingleThreadExecutor { r -> Thread(r, "dystopo-aircraft-poll").apply { isDaemon = true } }
    /** T364: the ticker's schedule while Flight tracking is on; null while it is off. */
    @Volatile private var tickerTask: java.util.concurrent.ScheduledFuture<*>? = null

    private val tracker = AircraftTracker()
    private val lock = Any()

    private class Ask(val query: AircraftQuery, val at: Long)

    private val asks = LinkedHashMap<String, Ask>()

    private val flow = MutableStateFlow(AircraftView.EMPTY)

    /** The latest view (once a second while anything is drawn or asked for). */
    val view: StateFlow<AircraftView> get() = flow

    /** Called on the tick thread before each tick (the map refreshes its request here) and after it with the new view. */
    private val beforeTick = CopyOnWriteArrayList<() -> Unit>()
    private val listeners = CopyOnWriteArrayList<(AircraftView) -> Unit>()

    fun onBeforeTick(f: () -> Unit) { beforeTick += f; start() }
    fun addListener(f: (AircraftView) -> Unit) { listeners += f; start() }

    /** The source polled: null for the live feed; a replay set by `POST /aircraft/replay`. */
    @Volatile var replay: ReplaySource? = null
        private set

    /** Debug: the undulation used instead of the fix's (`POST /aircraft/replay?undulationM=`), for an emulator fix that has none. */
    @Volatile var undulationOverride: Double? = null

    /** Debug: polls fail as with no connection (`POST /aircraft?offline=1`). */
    @Volatile var forceOffline = false

    @Volatile private var routes: RouteTable? = null
    @Volatile var routesMs: Long? = null
        private set
    @Volatile var routesError: String? = null
        private set
    @Volatile private var routesLoading = false

    @Volatile private var quota: AircraftQuota? = null
    @Volatile private var polling = false
    // T530: the rule's inputs: the last request made (any source), the last answered query and when, the deciding ask's
    // query and when it last changed, and the rule's last answer.
    @Volatile var lastRequestMs: Long? = null
        private set
    @Volatile var answeredQuery: AircraftQuery? = null
        private set
    @Volatile var answeredAtMs: Long? = null
        private set
    @Volatile private var decidingQuery: AircraftQuery? = null
    @Volatile private var askChangedMs = 0L
    @Volatile var next: AircraftRequestRule.Out? = null
        private set

    /** Debug: the poller reads as in the background (`POST /aircraft/hops` `background`), so a scenario can step out and back. */
    @Volatile var debugBackground = false

    /** T530: the last requests made (`GET /aircraft` `pollLog`): when, why ([AircraftRequestRule.Why]) and the circle asked. */
    private val pollLog = java.util.ArrayDeque<Map<String, Any?>>()
    // end T530
    @Volatile var lastQuery: AircraftQuery? = null
        private set
    @Volatile var lastOwner: String? = null
        private set
    @Volatile var lastResponseMs: Long? = null
        private set
    @Volatile var lastUrl: String? = null
        private set
    @Volatile var lastCount: Int? = null
        private set
    @Volatile var requests = 0L
        private set
    @Volatile var skippedLimited = 0L
        private set
    @Volatile var ticks = 0L
        private set
    // T364: the idle cost's counters (GET /aircraft): polls made (the feed's or a replay's), views built, views published.
    @Volatile var polls = 0L
        private set
    @Volatile var rebuilds = 0L
        private set
    @Volatile var publishes = 0L
        private set
    val tickerRunning: Boolean get() = tickerTask != null
    // end T364
    @Volatile var pausedBecause: String? = null
        private set

    /** Flight tracking (the setting). */
    val on: Boolean get() = AppSettings.AIRCRAFT.value

    val state: FeedState get() = synchronized(lock) { tracker.state }

    /**
     * The status line, or null: offline, stopped, the day's limit, or waiting for the first answer. T530: while the feed
     * holds, the hold's words by its window ([holdLine]; a sub-day window is never the day's limit); at a place not yet
     * answered after an earlier answer, "Flights here in about N s" ([AircraftText.waitingLine], N from the rule).
     */
    val message: String? get() {
        if (!on) return null
        val st = state
        if (replay == null) holdLine()?.let { return it }
        if (st == FeedState.OFFLINE || st == FeedState.STOPPED) return st.message
        val waiting = st == FeedState.LIMITED || (answeredQuery != null && st != FeedState.WAITING && !answeredHere())
        if (waiting) waitS()?.let { return AircraftText.waitingLine(it) }
        return if (st == FeedState.LIMITED) null else st.message
    }

    /** The credit a card carries: the live feed's, or the replay's own words. */
    val credit: String get() = if (replay != null) AircraftText.REPLAY_CREDIT else AircraftText.CREDIT

    /**
     * [owner] wants aircraft around ([lat], [lon]) within [radiusNm] (at most 250): kept until [release], replaced by the
     * owner's next call. The centre is rounded to 0.1° before it is used. Any thread.
     */
    fun request(owner: String, lat: Double, lon: Double, radiusNm: Int) {
        val q = AircraftQuery(AircraftQuery.round(lat).coerceIn(-89.9, 89.9), AircraftQuery.round(((lon + 540.0) % 360.0) - 180.0), radiusNm.coerceIn(AircraftQuery.MIN_RADIUS_NM, io.github.jasondorjeshort.dystopo.aircraft.AircraftRules.MAX_RADIUS_NM))
        val changed = synchronized(asks) {
            val had = asks[owner]
            asks[owner] = Ask(q, if (had != null && had.query == q) had.at else System.currentTimeMillis())
            had == null || had.query != q
        }
        noteAsk(System.currentTimeMillis())
        start()
        // T530: no poll forced: the rule decides on this tick (a first ask polls at once only with no request within the interval).
        if (changed) ticker.execute { runCatching { tick() } }
    }

    /** [owner] no longer shows aircraft. Any thread. */
    fun release(owner: String) {
        synchronized(asks) { asks.remove(owner) }
        noteAsk(System.currentTimeMillis())
    }

    /** T530: the deciding ask (the latest), whose query the next request asks. */
    private fun deciding(): Map.Entry<String, Ask>? = synchronized(asks) { asks.entries.maxByOrNull { it.value.at } }

    /** T530: notes when the deciding ask's query changed (the rule's settle counts from it). */
    private fun noteAsk(now: Long) = synchronized(asks) {
        val q = deciding()?.value?.query
        if (q != decidingQuery) {
            decidingQuery = q
            if (q != null) askChangedMs = now
        }
    }

    fun owners(): Set<String> = synchronized(asks) { asks.keys.toSet() }

    /** T531: [owner]'s kept ask (its rounded centre and radius), or null: `GET /agree` compares the sky views' with the view location. */
    fun askOf(owner: String): AircraftQuery? = synchronized(asks) { asks[owner]?.query }

    /** All positions kept for [hex] since it was first seen (the tapped aircraft's solid track). */
    fun history(hex: String): List<TrackPoint> = synchronized(lock) { tracker.history(hex) }

    /** T314: the feed's answered polls so far (the map's faint route lines are rebuilt when it moves, not every tick). */
    val answered: Long get() = synchronized(lock) { tracker.polls }

    /**
     * A setting changed (`SettingsRoutes.apply`): off forgets everything (and T364: stops the ticker); T530: on, the rule
     * decides on the next tick (a changed interval or distance applies at once; no request is forced).
     */
    fun settingsChanged() {
        if (!on) forget()
        start()
        ticker.execute { runCatching { tick() } }
    }

    /** T364: a view's show key changed (`mapFlights`): one tick now, so the view asks or stops asking at once; no poll forced. */
    fun nudge() {
        start()
        ticker.execute { runCatching { tick() } }
    }

    private fun forget() {
        synchronized(lock) { tracker.clear() }
        answeredQuery = null // T530: nothing answered is held; the last request's time stays (fair use)
        answeredAtMs = null
        publish(AircraftView.EMPTY.copy(atMs = System.currentTimeMillis(), owners = owners()))
    }

    /** T364: starts the once-a-second ticker while Flight tracking is on ([FlightAsks.plan]); off, it stays stopped. */
    private fun start() {
        if (tickerTask != null || !io.github.jasondorjeshort.dystopo.aircraft.FlightAsks.plan(on, emptySet()).ticker) return
        synchronized(this) {
            if (tickerTask != null || !on) return
            tickerTask = ticker.scheduleWithFixedDelay({ runCatching { tick() } }, 1, 1, TimeUnit.SECONDS)
        }
    }

    /** T364: stops the ticker (Flight tracking off; called on the tick thread after the last forget). */
    private fun stop() = synchronized(this) {
        if (on) return@synchronized
        tickerTask?.cancel(false)
        tickerTask = null
    }

    /** Why it does not poll now, or null when it may: off, nobody asks, or the app in the background. */
    private fun pauseReason(): String? {
        if (!on) return "off"
        if (owners().isEmpty()) return "nobodyAsks"
        if (debugBackground) return "background (debug)" // T530
        DystopoApp.instance.map.backgroundReason()?.let { return it }
        return null
    }

    private fun tick() {
        ticks++
        for (f in beforeTick) runCatching { f() }
        val now = System.currentTimeMillis()
        if (!on) {
            if (flow.value.aircraft.isNotEmpty() || flow.value.state != FeedState.WAITING) forget()
            pausedBecause = "off"
            stop() // T364: no ticker while Flight tracking is off
            return
        }
        pausedBecause = pauseReason()
        // T364: nobody asks, so nothing is built, published or requested ([FlightAsks.plan]); the tracker keeps what it held.
        if (!io.github.jasondorjeshort.dystopo.aircraft.FlightAsks.plan(on, owners()).rebuild) return
        ensureRoutes()
        val refreshS = AppSettings.AIRCRAFT_REFRESH_S.value
        // T530: the rule decides ([AircraftRequestRule]); a poll still running waits for its answer.
        noteAsk(now)
        val ask = deciding()
        val out = AircraftRequestRule.decide(ruleInputs(now, ask?.value?.query, paused = pausedBecause != null || polling))
        next = out
        if (out is AircraftRequestRule.Out.Now && ask != null) {
            polling = true
            lastRequestMs = now
            logPoll(now, out.why, ask.value.query)
            poller.execute { try { poll(ask.key, ask.value.query) } finally { polling = false } }
        }
        val list = synchronized(lock) {
            tracker.checkStalled(now, refreshS)
            tracker.view(now, observer(), routes, AppSettings.AIRCRAFT_AIRPORTS.value, refreshS) // T316: the times scale with it
        }
        rebuilds++
        publish(AircraftView(list, state, message, now, owners()))
    }

    private fun publish(v: AircraftView) {
        publishes++
        flow.value = v
        for (l in listeners) runCatching { l(v) }
    }

    /** One poll on the poll thread. */
    private fun poll(owner: String, q: AircraftQuery) {
        val now = System.currentTimeMillis()
        polls++
        lastQuery = q
        lastOwner = owner
        val r = replay
        val fetch: AircraftFetch = when {
            forceOffline -> AircraftFetch.Offline("debug: offline")
            r != null -> r.poll(q, now)
            else -> live(q, now)
        }
        val und = undulation()
        synchronized(lock) { tracker.onFetch(fetch, System.currentTimeMillis(), und, AppSettings.AIRCRAFT_REFRESH_S.value) }
        if (fetch is AircraftFetch.Ok) {
            answeredQuery = q // T530: this centre is answered
            answeredAtMs = System.currentTimeMillis()
            lastResponseMs = fetch.ms
            lastUrl = fetch.url
            lastCount = fetch.poll.aircraft.size
            sampleGround()
        }
    }

    @Volatile var groundSamples = 0L
        private set
    @Volatile var lastGroundMs: Long? = null
        private set

    /**
     * T316: the ground under each aircraft's newly reported position, from the active DEM pack ([Trips.elevationAt],
     * EGM2008; null where no tile is held), sampled here on the poll thread once per reported position (the tracker keeps
     * it until the next report) and off the tracker's lock, so the once-a-second view never waits for a tile.
     */
    private fun sampleGround() {
        val asks = synchronized(lock) { tracker.groundNeeded() }
        if (asks.isEmpty()) return
        val t0 = SystemClock.elapsedRealtime()
        for (g in asks) {
            val m = runCatching { io.github.jasondorjeshort.dystopo.app.trips.Trips.elevationAt(g.lat, g.lon) }.getOrNull()
            synchronized(lock) { tracker.setGround(g.hex, g.lat, g.lon, m) }
        }
        groundSamples += asks.size
        lastGroundMs = SystemClock.elapsedRealtime() - t0
    }

    /** The live feed, counting the day's requests; none while a 429's pause holds or the phone has no network. */
    private fun live(q: AircraftQuery, now: Long): AircraftFetch {
        val qt = quota()
        if (qt.isLimited(now)) { skippedLimited++; return AircraftFetch.Limited(null, qt.window) }
        if (!networkUp() && debugReplies.isEmpty() && !debugFeedOnly) return AircraftFetch.Offline("no network")
        qt.spend(now)
        requests++
        saveQuota(qt)
        val f = source.poll(q, now)
        // T530: a 429 holds for its Retry-After with the window its body names, else the jittered backoff; an answer
        // resets the backoff and reads the feed's budget (remaining 0 holds until its reset).
        when (f) {
            is AircraftFetch.Limited -> qt.limited(System.currentTimeMillis(), f.retryAfterS, f.window, kotlin.random.Random.nextDouble())
            is AircraftFetch.Ok -> qt.answered(System.currentTimeMillis(), f.budget)
            else -> return f
        }
        saveQuota(qt)
        return f
    }

    private val source: AircraftSource by lazy { AdsbLolSource(http, BuildConfig.VERSION_NAME, { System.currentTimeMillis() }) }

    /**
     * The feed's GET: [FeedGet] (an `online/OnlineFetcher.kt` [HttpGet]) with the generic User-Agent, Retry-After and (T530)
     * the rate-limit headers and a 429's body read. T530, debug: a scripted reply ([debugReplies], `POST /aircraft/feed`)
     * answers instead of the network; with [debugFeedOnly] and none left, no connection is made at all.
     */
    private val http = AircraftHttp { url, headers ->
        debugReplies.poll()?.let { return@AircraftHttp it }
        if (debugFeedOnly) throw AircraftNoConnection("debug: scripted feed, no reply left")
        try {
            val r = FeedGet(headers).get(url)
            AircraftHttpReply(r.status, r.body, r.headers["retry-after"], r.headers)
        } catch (e: ConnectFailed) {
            throw AircraftNoConnection(e.message ?: "no connection")
        }
    }

    private fun networkUp(): Boolean {
        val cm = DystopoApp.instance.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return true
        return cm.activeNetwork != null
    }

    // --- the phone's position, its undulation ---

    /**
     * Where the phone is, its height above EGM2008 and the undulation the fix measures. T429: the one position
     * (`app/Position.now`, as the Horizon view's Flights layer reads it through `Gnss.position()`), not the map's last fix.
     */
    fun observer(): Observer? {
        val l = io.github.jasondorjeshort.dystopo.app.Position.now() ?: return null
        return Observer(l.latitude, l.longitude, msl(l) ?: 0.0, undulation(l))
    }

    private fun msl(l: Location): Double? = when {
        Build.VERSION.SDK_INT >= 34 && l.hasMslAltitude() -> l.mslAltitudeMeters
        l.hasAltitude() -> l.altitude
        else -> null
    }

    /** The fix's ellipsoid height minus its mean-sea-level altitude (API 34; LocationSource.kt), or the debug override. */
    private fun undulation(l: Location? = io.github.jasondorjeshort.dystopo.app.Position.now()): Double? { // T429
        undulationOverride?.let { return it }
        l ?: return null
        if (Build.VERSION.SDK_INT >= 34 && l.hasAltitude() && l.hasMslAltitude()) return l.altitude - l.mslAltitudeMeters
        return null
    }

    // --- the route table and the day's count ---

    private fun ensureRoutes() {
        if (routes != null || routesLoading || routesError != null) return
        routesLoading = true
        poller.execute {
            val t0 = SystemClock.elapsedRealtime()
            try {
                val bytes = DystopoApp.instance.assets.open(ROUTE_ASSET).use { GZIPInputStream(it, 65536).readBytes() }
                routes = RouteTable.parse(bytes)
                routesMs = SystemClock.elapsedRealtime() - t0
            } catch (e: Exception) {
                routesError = "${e.javaClass.simpleName}: ${e.message}"
            } finally {
                routesLoading = false
            }
        }
    }

    fun routesJson(): Map<String, Any?>? = routes?.json()?.plus(mapOf("loadMs" to routesMs)) ?: routesError?.let { mapOf("error" to it) }

    @Synchronized
    private fun quota(): AircraftQuota = quota ?: AircraftQuota.decode(prefs().getString(KEY_QUOTA, null)).also { quota = it }

    private fun saveQuota(q: AircraftQuota) = prefs().edit().putString(KEY_QUOTA, q.encode()).apply()

    private fun prefs() = DystopoApp.instance.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /**
     * "about 480 requests left today (UTC), about 3 h at this rate", the line under the refresh setting (ADR 0023: a
     * visible limit; T316: the hours at the current interval, [AircraftText.quotaLine]).
     */
    fun quotaLine(now: Long = System.currentTimeMillis()): String {
        val q = quota()
        return AircraftText.quotaLine(q.left(now), q.isLimited(now), AppSettings.AIRCRAFT_REFRESH_S.value, now, holdLine(now)) // T530
    }

    // T530
    /** The hold's words while the feed holds ([AircraftText.holdLine]), on the phone's clock; null without a hold. */
    fun holdLine(now: Long = System.currentTimeMillis()): String? {
        val q = quota()
        if (!q.isLimited(now)) return null
        val offsetMin = java.util.TimeZone.getDefault().getOffset(q.limitedUntilMs) / 60_000
        return AircraftText.holdLine(q.window, q.isBackoff(now), q.limitedUntilMs, now, offsetMin)
    }

    /** The rule's inputs at [now] for the deciding [ask]. */
    private fun ruleInputs(now: Long, ask: AircraftQuery?, paused: Boolean): AircraftRequestRule.Inputs {
        val q = quota()
        return AircraftRequestRule.Inputs(
            nowMs = now, intervalS = AppSettings.AIRCRAFT_REFRESH_S.value, lastRequestMs = lastRequestMs,
            answered = answeredQuery?.let { AircraftRequestRule.Circle.of(it) }, ask = ask?.let { AircraftRequestRule.Circle.of(it) },
            askChangedMs = askChangedMs, distanceKm = AppSettings.AIRCRAFT_DISTANCE_KM.value,
            holdUntilMs = if (replay == null && q.isLimited(now)) q.limitedUntilMs else 0L, paused = paused,
        )
    }

    /** Whether the deciding ask's place is answered (no waiting line). */
    fun answeredHere(): Boolean = AircraftRequestRule.answeredHere(answeredQuery?.let { AircraftRequestRule.Circle.of(it) }, deciding()?.value?.query?.let { AircraftRequestRule.Circle.of(it) }, AppSettings.AIRCRAFT_DISTANCE_KM.value)

    /**
     * T531 (ADR 0085 rule 2): when the last answered poll answered a centre at [lat], [lon] within [radiusNm] (rounded as
     * [request] rounds it, by [AircraftRequestRule.answeredHere]), or null when it has not: the place line's "Flights as of".
     */
    fun answeredAtMs(lat: Double, lon: Double, radiusNm: Int): Long? {
        val ask = AircraftRequestRule.Circle(AircraftQuery.round(lat), AircraftQuery.round(((lon + 540.0) % 360.0) - 180.0), radiusNm)
        val a = answeredQuery ?: return null
        return answeredAtMs?.takeIf { AircraftRequestRule.answeredHere(AircraftRequestRule.Circle.of(a), ask, AppSettings.AIRCRAFT_DISTANCE_KM.value) }
    }

    /** Whole seconds until the next request (the waiting line's N), or null while none is due (paused, nobody asks). */
    fun waitS(now: Long = System.currentTimeMillis()): Int? {
        val out = AircraftRequestRule.decide(ruleInputs(now, deciding()?.value?.query, paused = pausedBecause != null))
        return AircraftRequestRule.waitS(out, now)
    }

    private fun logPoll(now: Long, why: AircraftRequestRule.Why, q: AircraftQuery) = synchronized(pollLog) {
        pollLog.addLast(linkedMapOf("atMs" to now, "why" to why.json, "lat" to q.lat, "lon" to q.lon, "radiusNm" to q.radiusNm))
        while (pollLog.size > POLL_LOG_MAX) pollLog.removeFirst()
    }

    /** The poll log's entries at or after [sinceMs]. */
    fun pollLog(sinceMs: Long = 0L): List<Map<String, Any?>> = synchronized(pollLog) { pollLog.filter { (it["atMs"] as Long) >= sinceMs } }

    private const val POLL_LOG_MAX = 64

    /**
     * Debug: forgets the last request's time and ends any hold's time (its window and backoff step kept, so a second 429
     * without a header shows the doubling), so the next tick requests at once (`POST /aircraft/feed?now=1`).
     */
    fun requestNow() {
        lastRequestMs = null
        quota().limitedUntilMs = 0
        saveQuota(quota())
        start()
        ticker.execute { runCatching { tick() } }
    }

    /** Debug: scripted feed replies (`POST /aircraft/feed`), answered in turn instead of the network. */
    val debugReplies = java.util.concurrent.ConcurrentLinkedQueue<AircraftHttpReply>()

    /** Debug: while the feed is scripted, no real request is made once the replies run out (answered as no connection). */
    @Volatile var debugFeedOnly = false
    // end T530

    /** T316: how many hours the day's requests left last at the current interval (0 while a 429's pause holds). */
    fun hoursLeft(now: Long = System.currentTimeMillis()): Double {
        val q = quota()
        if (q.isLimited(now)) return 0.0
        return io.github.jasondorjeshort.dystopo.aircraft.AircraftRules.hoursLeft(q.left(now), AppSettings.AIRCRAFT_REFRESH_S.value)
    }

    fun quotaJson(now: Long = System.currentTimeMillis()): Map<String, Any?> = quota().json(now)

    /** Debug: sets the day's count (`POST /aircraft?spent=`). */
    fun setSpent(n: Int) {
        val q = quota()
        q.spend(System.currentTimeMillis())
        q.spent = n
        saveQuota(q)
    }

    /** Debug: a 429 as the feed would answer it (`POST /aircraft?limit=<s>`), or 0 to lift it. */
    fun limit(seconds: Long) {
        val q = quota()
        if (seconds <= 0) q.lift() else q.limited(System.currentTimeMillis(), seconds)
        saveQuota(q)
        if (seconds > 0) synchronized(lock) { tracker.onFetch(AircraftFetch.Limited(seconds), System.currentTimeMillis(), null, AppSettings.AIRCRAFT_REFRESH_S.value) }
    }

    /** Plays [text] (the replay file) from now; null goes back to the live feed. Forgets what was drawn. */
    fun setReplay(text: String?, name: String = "replay") {
        replay = text?.let { ReplaySource(ReplaySource.Replay.parse(it), System.currentTimeMillis(), name) }
        forget()
        if (text != null) lastRequestMs = null // T530: a replay (debug) polls at once; back to the live feed the last request's time holds (fair use)
        start()
        ticker.execute { runCatching { tick() } }
    }

    fun json(now: Long = System.currentTimeMillis()): Map<String, Any?> = linkedMapOf(
        "on" to on, "state" to state.json, "message" to message, "pausedBecause" to pausedBecause, "owners" to owners().sorted(),
        "source" to (replay?.name ?: "adsb.lol"), "credit" to credit,
        "refreshS" to AppSettings.AIRCRAFT_REFRESH_S.value, "airportNames" to AppSettings.AIRCRAFT_AIRPORTS.value.key,
        // T316: the times at this interval and how long the day's requests last at it
        "staleS" to io.github.jasondorjeshort.dystopo.aircraft.AircraftRules.staleS(AppSettings.AIRCRAFT_REFRESH_S.value),
        "dropS" to io.github.jasondorjeshort.dystopo.aircraft.AircraftRules.dropS(AppSettings.AIRCRAFT_REFRESH_S.value),
        "moveCapS" to io.github.jasondorjeshort.dystopo.aircraft.AircraftRules.moveCapS(AppSettings.AIRCRAFT_REFRESH_S.value),
        "hoursLeft" to Math.round(hoursLeft(now) * 100) / 100.0,
        "query" to lastQuery?.json(), "queryOwner" to lastOwner, "lastUrl" to lastUrl, "lastResponseMs" to lastResponseMs, "lastCount" to lastCount,
        "requests" to requests, "skippedLimited" to skippedLimited, "quota" to quotaJson(now), "quotaLine" to quotaLine(now),
        "observer" to observer()?.let { o -> linkedMapOf("heightM" to Math.round(o.heightM), "undulationM" to o.undulationM, "undulationOverride" to undulationOverride) },
        "routes" to routesJson(), "ticks" to ticks, "forceOffline" to forceOffline,
        // T364: the idle cost (a view that does not show flights stops asking; nobody asking, nothing is built or published)
        "tickerRunning" to tickerRunning, "polls" to polls, "rebuilds" to rebuilds, "publishes" to publishes,
        "groundSamples" to groundSamples, "lastGroundMs" to lastGroundMs, // T316: the ground under each aircraft
        // T530: the request rule's inputs and answer, the answered centre, the waiting line's N and the hold
        "distanceKm" to AppSettings.AIRCRAFT_DISTANCE_KM.value,
        "lastRequestAgoS" to lastRequestMs?.let { (now - it) / 1000.0 },
        "answered" to answeredQuery?.let { a -> linkedMapOf("lat" to a.lat, "lon" to a.lon, "radiusNm" to a.radiusNm, "agoS" to answeredAtMs?.let { (now - it) / 1000.0 }) },
        "answeredHere" to answeredHere(),
        "next" to next?.let { o -> linkedMapOf("kind" to o::class.simpleName?.lowercase(), "why" to o.why.json, "inS" to AircraftRequestRule.waitS(o, now)) },
        "waitS" to waitS(now), "holdLine" to holdLine(now), "debugBackground" to debugBackground, "debugFeedOnly" to debugFeedOnly,
        "debugRepliesLeft" to debugReplies.size, "pollLog" to pollLog(),
    )
}

/**
 * T311: the feed's GET, an [HttpGet] as `online/OnlineFetcher.kt` defines it: [io.github.jasondorjeshort.dystopo.app.online.UrlConnectionGet]'s
 * short timeouts, plus the request [headers] (the generic User-Agent) and the Retry-After header read back (lower-case,
 * in [HttpReply.headers]); T530: the `x-ratelimit-*` headers too, and a 429's body.
 */
internal class FeedGet(private val headers: Map<String, String>, private val connectTimeoutMs: Int = 5_000, private val readTimeoutMs: Int = 15_000) : HttpGet {
    private companion object {
        val FEED_HEADERS = listOf("retry-after", "x-ratelimit-limit", "x-ratelimit-remaining", "x-ratelimit-reset")
    }

    override fun get(url: String): HttpReply {
        val conn = java.net.URI(url).toURL().openConnection() as HttpURLConnection
        conn.connectTimeout = connectTimeoutMs
        conn.readTimeout = readTimeoutMs
        conn.useCaches = false
        for ((k, v) in headers) conn.setRequestProperty(k, v)
        try {
            try {
                conn.connect()
            } catch (e: IOException) {
                throw ConnectFailed("${e.javaClass.simpleName}: ${e.message}", e)
            }
            val status = conn.responseCode
            // T530: a 429's body names the window that tripped (read up to 4 KB from the error stream).
            val body = when {
                status in 200..299 -> conn.inputStream.use { it.readBytes() }
                status == 429 -> runCatching { conn.errorStream?.use { s -> s.readBytes().let { b -> if (b.size > 4096) b.copyOf(4096) else b } } }.getOrNull() ?: ByteArray(0)
                else -> ByteArray(0)
            }
            // Retry-After and (T530) the feed's rate-limit headers, lower-case.
            val h = FEED_HEADERS.mapNotNull { k -> conn.getHeaderField(k)?.let { k to it } }.toMap()
            return HttpReply(status, body, h)
        } finally {
            conn.disconnect()
        }
    }
}
