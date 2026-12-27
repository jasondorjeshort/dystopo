package io.github.jasondorjeshort.dystopo.app.areas

import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import io.github.jasondorjeshort.dystopo.app.AppSettings
import io.github.jasondorjeshort.dystopo.app.DystopoApp
import io.github.jasondorjeshort.dystopo.app.online.OnlineService
import io.github.jasondorjeshort.dystopo.app.routing.UiPublish
import io.github.jasondorjeshort.dystopo.app.trips.Trips
import io.github.jasondorjeshort.dystopo.areas.AreaOfInterest
import io.github.jasondorjeshort.dystopo.areas.AreaPoint
import io.github.jasondorjeshort.dystopo.areas.AreaShape
import io.github.jasondorjeshort.dystopo.areas.TripCorridor
import io.github.jasondorjeshort.dystopo.model.RoutePlan
import io.github.jasondorjeshort.dystopo.pmtiles.MiniJson
import io.github.jasondorjeshort.dystopo.render.ContourUnits
import io.github.jasondorjeshort.dystopo.render.UnitFormat
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import io.github.jasondorjeshort.dystopo.app.objectStateOf

/**
 * T130 (the owner's answer of 2026-10-23 to the auto-download idea): every trip keeps a corridor offline, [widthM] each side
 * (the `tripCorridorM` setting, 1 km by default, 0 off; set on the Offline areas sheet or `POST /settings?tripCorridorM=`),
 * at the mode's zooms (z8 to z13 for a drive, z8 to z15 otherwise). It is T75's corridor download unchanged: an
 * [Areas.Record] linked to the trip (`tripId`), fetched by [AreaDownload] into the tile cache and pinned, so it counts
 * against the offline areas' budget (`pinnedCacheMb`, ADR 0030) and is refused, visibly, when it would pass it. A trip
 * is a route in the trip editor ([Trips]): made, kept from the route card, imported, edited or synced; the route card's
 * unsaved plan keeps T75's ahead prefetch only.
 *
 * [reconcile] makes what is on the phone match the trips, one at a time on its own thread:
 * - a trip with no corridor at the current width and shape gets one (planned first: over the budget, nothing is
 *   recorded and the trip card says why; no online source, the same; ADR 0023: no Wi-Fi condition, the visible budget
 *   is the limit);
 * - a trip edited, or the width changed, gets its new corridor; the old one is unpinned first (its tiles stay in the
 *   cache, so the new download finds the shared ones there) and removed once the new one is done;
 * - a trip deleted releases its corridor at once ([release]);
 * - a trip the user stopped keeping (the trip card's Stop keeping, or Unpin or Remove on its area in Offline areas) is
 *   left alone until Keep offline or Pin ([notKept], kept in `files/areas/trip-corridors.json`);
 * - width 0 (off) makes no new corridor and leaves the ones there (Remove in Offline areas frees them).
 * - T151: a corridor whose download was cut short (the process ended, the network stopped answering) is partial and pinned,
 *   so it is current here; [ResumeCheck] carries it on from its cursor like any other area.
 *
 * T573c (ADR 0089 item 7): a corridor is an area that its trip asks for, and two trips on one line ask for the same one ([Areas.tripsFor]). A trip that finds
 * its corridor on the phone joins it and nothing is fetched ([join]). One that ends, is edited or is no longer kept takes its own ask
 * ([Areas.endTrips]); the corridor goes with the last, through the log of releases, and never while the user asks for it himself.
 *
 * The benchmark survey of 2026-10-23 (ADR 0039; the PR cites it) found no established app that keeps a corridor without
 * being asked, and none with a designed budget message; the card's line, Stop keeping and the refusal follow its
 * recommendation, the release on delete follows the task (the survey suggested asking).
 *
 * T369 (the owner's answer of 2026-11-23): with no server set the corridor no longer downloads by itself. [make] is the one
 * place a corridor starts, and every path that asks for one (the app's start, a trip saved or synced, the budget and width
 * settings, Pin) goes through it: there a trip not tapped ([tap]: Download for offline or Pin; the trip's Offline download
 * starts its own, `Trips.downloadOffline`)
 * is planned and offered ([offers]: the card's "Ready to download" with its size and Download for offline), nothing
 * fetched or recorded; over the public vector source's cap the plan's refusal is the note, as the budget's. The tap starts it
 * once ([corridorMayStart]); an edit or a new width is a new corridor and is offered again. With a server set, as before.
 */
object TripCorridors {
    private const val TAG = "DystopoCorridors"
    private val app: DystopoApp get() = DystopoApp.instance
    private val main by lazy { Handler(Looper.getMainLooper()) }
    private val ui by lazy { UiPublish({ Looper.myLooper() == Looper.getMainLooper() }, { main.post(it) }) }
    private val worker = Executors.newSingleThreadExecutor { r -> Thread(r, "dystopo-corridors").apply { isDaemon = true } }
    private val pending = AtomicBoolean(false)
    private val runs = AtomicInteger()
    private val file: File get() = File(File(app.filesDir, "areas").apply { mkdirs() }, "trip-corridors.json")

    /** Trips the user stopped keeping offline (Compose state, written on the main thread). */
    var notKept by objectStateOf<Set<String>>(emptySet())
        private set

    /** Why a trip has no corridor (over the budget, no source), by trip id (Compose state). */
    var notes by objectStateOf<Map<String, String>>(emptyMap())
        private set

    /** Trips waiting for their corridor's download behind another one, and the one downloading now (Compose state). */
    var queued by objectStateOf<Set<String>>(emptySet())
        private set

    // T369
    /** T369: trips whose corridor the user asked for by a tap while no server is set; [make] takes one away when it starts. */
    private val tapped: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    /** T369: the corridors offered and not tapped, by trip: the area id and its estimated bytes (Compose state). */
    var offers by objectStateOf<Map<String, Pair<String, Long>>>(emptyMap())
        private set

    /** T369: the user's tap for trip [tripId]'s corridor (any thread). */
    fun tap(tripId: String) {
        tapped += tripId
    }
    // end T369

    /** A refusal by the budget: the area refused, with the budget and the pinned bytes then (tried again when either drops or the area changes). */
    private data class Refusal(val areaId: String, val budgetMb: Long, val pinnedBytes: Long)
    private val refusals = java.util.concurrent.ConcurrentHashMap<String, Refusal>()

    @Volatile private var loaded = false
    @Volatile var lastRun: Map<String, Any?>? = null
        private set

    fun widthM(): Double = AppSettings.tripCorridorM.toDouble().takeIf { it > 0 } ?: TripCorridor.DEFAULT_WIDTH_M.toDouble()

    /** The corridor of [p] at [widthM] (zooms from its mode unless given). */
    fun areaOf(p: RoutePlan, widthM: Double, minZoom: Int? = null, maxZoom: Int? = null, name: String? = null): AreaOfInterest {
        val pts = p.path.points.map { AreaPoint(it.lat, it.lon) }
        require(pts.isNotEmpty()) { "route ${p.id} has no points" }
        return TripCorridor.area(pts, p.type ?: p.path.mode, widthM, name ?: p.name.ifBlank { "Route" }, minZoom, maxZoom)
    }

    // ---- the setting ----

    /** A width `POST /settings` (or a sync) validated ([parseCorridorWidth]): saves it and reconciles when it changed. */
    fun applyWidth(m: Int) {
        if (m != AppSettings.tripCorridorM) {
            AppSettings.setTripCorridorM(m)
            request("width $m")
        }
    }

    // ---- the user's choices ----

    /** The trip card's Keep offline (true) or Stop keeping (false); Stop keeping removes the corridor and frees its share of the budget. */
    fun keep(tripId: String, on: Boolean) {
        load()
        setNotKept(tripId, !on)
        if (on) {
            tap(tripId) // T369: Download for offline is the tap a corridor waits for with no server set
            refusals.remove(tripId)
            setNote(tripId, null)
            if (AppSettings.tripCorridorM > 0) request("keep $tripId")
            else worker.execute { // the setting is off: this trip alone, at the default width
                runCatching { Trips.plan(tripId)?.let { p -> setQueued(p.id, true); areaOf(p, widthM()).let { want -> if (!join(p, want)) make(p, want) }; setQueued(p.id, false) } }.onFailure { Log.w(TAG, "keep $tripId", it) }
            }
        } else {
            for (r in Areas.all().filter { tripId in Areas.tripsFor(it) }) runCatching { Areas.endTrips(r.id, setOf(tripId)) }.onFailure { setNote(tripId, it.message) } // T573a: it stays, and says why
            setQueued(tripId, false)
        }
    }

    /** The trip's Offline download by hand (T95's offer): the trip is kept again, with no run of its own (the download is the corridor). */
    fun optIn(tripId: String) {
        load()
        setNotKept(tripId, false)
        refusals.remove(tripId)
        setNote(tripId, null)
    }

    /** Pin or Unpin on an area card (`POST /areas/{id}/pin`): on a trip's corridor it is also Keep offline or Stop keeping for each trip that asks for it. */
    fun userPin(id: String, on: Boolean): Areas.Record {
        val r = Areas.pin(id, on)
        val trips = Areas.tripsFor(r)
        if (trips.isNotEmpty()) load()
        for (t in trips) { setNotKept(t, !on); if (on) tap(t) } // T369: Pin is a tap
        if (on && trips.isNotEmpty()) request("pin")
        return r
    }

    /** Remove on an area card (`DELETE /areas/{id}`): a trip's corridor removed by hand is not made again until Keep offline. */
    fun userRemove(id: String, chunkDelayMs: Long = 0): Map<String, Any?> {
        val trips = Areas.get(id)?.let(Areas::tripsFor).orEmpty()
        val out = Areas.remove(id, chunkDelayMs) // T221: the debug route's slow deletes
        if (trips.isNotEmpty()) load()
        for (t in trips) setNotKept(t, true)
        return out
    }

    /** Trip [tripId] was deleted: its corridors go now (a running download of one is cancelled first), but for those that another ask wants (T573c). The number of asks ended. */
    fun release(tripId: String): Int {
        load()
        var n = 0
        for (r in Areas.all().filter { tripId in Areas.tripsFor(it) }) {
            runCatching { Areas.endTrips(r.id, setOf(tripId)) }.onSuccess { n++ }
        }
        refusals.remove(tripId)
        setNote(tripId, null)
        setQueued(tripId, false)
        tapped -= tripId // T369
        setOffer(tripId, null)
        if (tripId in notKept) setNotKept(tripId, false)
        return n
    }

    // ---- reconciling ----

    /** Asks for a [reconcile] on the corridors' thread (several asks while one waits make one run). */
    fun request(why: String) {
        if (pending.compareAndSet(false, true)) worker.execute {
            pending.set(false)
            runCatching { reconcile(why) }.onFailure { Log.w(TAG, "trip corridors ($why)", it) }
        }
    }

    /** Waits until every run asked for so far has finished (debug routes), at most [timeoutMs]. */
    fun drain(timeoutMs: Long) {
        runCatching { worker.submit { }.get(timeoutMs, java.util.concurrent.TimeUnit.MILLISECONDS) }
    }

    /**
     * See the class comment. Runs on the corridors' thread; returns what it did (also `lastRun`). T229: at launch its
     * first store read ([Trips.store]) waits for the tracker built on its own thread ([io.github.jasondorjeshort.dystopo.app.tracking.Tracking.start]); it no longer builds it.
     */
    fun reconcile(why: String): Map<String, Any?> {
        load()
        val t0 = System.currentTimeMillis()
        val plans = Trips.store { it.routePlans() }.filter { it.path.points.isNotEmpty() }
        val ids = plans.map { it.id }.toSet()
        var released = 0
        for (r in Areas.all()) (Areas.tripsFor(r) - ids).takeIf { it.isNotEmpty() }?.let { ended -> runCatching { Areas.endTrips(r.id, ended) }.onSuccess { released++ } }
        val width = AppSettings.tripCorridorM
        val made = ArrayList<String>()
        val refused = ArrayList<String>()
        val cancelled = ArrayList<String>()
        val offered = ArrayList<String>() // T369
        val joined = ArrayList<String>() // T573c
        var current = 0
        if (width > 0) {
            val wants = plans.filter { it.id !in notKept }.map { it to areaOf(it, width.toDouble()) }
            for ((p, want) in wants) if (join(p, want)) joined += p.id
            val todo = wants.filter { (p, want) ->
                val mine = Areas.all().filter { p.id in Areas.tripsFor(it) }
                val id = Areas.idOf(want) // T573c: an earlier release's corridor may have an id its shape does not have
                // T136: an old corridor left unpinned by an edit is not current (an edit back to its shape makes it again).
                // T151: "downloading" counts only while its job runs (a record left so by an ended process is repaired at start
                // to partial, and the resume check carries it on from its cursor).
                mine.none { it.id == id && (it.pinned || (it.state == "downloading" && AreaDownload.isUnderWay(it.id))) }.also { if (!it) { current++; tapped -= p.id } } // T369: a current corridor spends a tap left over (Pin)
            }
            // T136: a trip whose corridor is current but was left downloading by a superseded run ([make]) drops its old ones once that is done.
            for ((p, want) in wants) {
                if (todo.any { it.first.id == p.id }) continue
                val now = Areas.of(want) ?: continue
                val old = Areas.all().filter { p.id in Areas.tripsFor(it) && it.id != now.id && it.pack == null && (!it.pinned || Areas.othersAskFor(it, p.id)) }
                if (old.isEmpty()) continue
                if (!now.isWhole) { if (AreaDownload.isUnderWay(now.id)) afterDownload(now.id); continue } // T573a: the old one stays until the new one is there
                for (s in old) runCatching { Areas.endTrips(s.id, setOf(p.id)) }.onSuccess { released++ }
            }
            setQueuedAll(todo.map { it.first.id }.toSet())
            for ((p, want) in todo) {
                if (pending.get()) break // a newer ask: start over with what is true now
                if (join(p, want)) { joined += p.id; setQueued(p.id, false); continue } // the trip before it has just made it
                when (val r = make(p, want, cancelled)) {
                    null, "superseded" -> made += p.id
                    else -> if (r.startsWith("refused")) refused += p.id else if (r.startsWith("offered")) offered += p.id // T369
                }
                setQueued(p.id, false)
            }
            setQueuedAll(emptySet())
        }
        return linkedMapOf(
            "why" to why, "run" to runs.incrementAndGet(), "widthM" to width, "trips" to plans.size, "current" to current,
            "made" to made, "refused" to refused, "cancelled" to cancelled, "released" to released, "offered" to offered, "joined" to joined, "direct" to AreaDownload.direct(), // T369
            "ms" to System.currentTimeMillis() - t0,
        ).also { // T140 (T136's follow-up): a run that did nothing leaves the last one that did, until the next job starts
            if (made.isNotEmpty() || refused.isNotEmpty() || cancelled.isNotEmpty() || released > 0 || offered.isNotEmpty() || joined.isNotEmpty() || lastRun == null) lastRun = it
            Log.i(TAG, "reconcile: $it")
        }
    }

    /** T573c: [p] asks for [want] too, which another ask has on the phone or on its way: no tap and no request for it. False: it is not there, or [p]'s already. */
    private fun join(p: RoutePlan, want: AreaOfInterest): Boolean {
        val r = Areas.of(want)?.takeIf { it.pack == null && p.id !in Areas.tripsFor(it) } ?: return false
        if (!r.pinned && !AreaDownload.isUnderWay(r.id)) return false
        Areas.joinTrip(r.id, p.id)
        refusals.remove(p.id)
        setNote(p.id, null)
        setOffer(p.id, null)
        return true
    }

    /** Makes [want] the corridor of [p]: null when it downloaded (or is downloading), else why not. */
    private fun make(p: RoutePlan, want: AreaOfInterest, cancelled: MutableList<String> = ArrayList()): String? {
        // T369: no server set, a corridor starts only on the user's tap; until then it is offered, nothing else touched.
        if (!corridorMayStart(AreaDownload.direct(), p.id in tapped)) return offer(p, want)
        // end T369
        val id = Areas.idOf(want)
        val stale = Areas.all().filter { p.id in Areas.tripsFor(it) && it.id != id && it.pack == null }
        val its = stale.filter { Areas.isOnlyFor(it, p.id) } // T573c: one that others ask for goes on as it is
        refusals[p.id]?.let { f ->
            if (f.areaId == want.id && f.budgetMb == AppSettings.pinnedCacheMb && Areas.budgetBytes() >= f.pinnedBytes) return "refused (unchanged)"
        }
        // T136: the trip's old corridor still downloading is cancelled now (it used to finish first: the wait came before this).
        swap.cancelStale(its.map { it.id }).forEach { cancelled += it; Log.i(TAG, "cancelled the old corridor $it of ${p.id}") }
        for (s in its) AreaDownload.unqueue(s.id) // T573a: nor does one begin that waits for its turn
        // The old corridor first loses its pin (its tiles stay in the cache for the new download to find), and goes when the new one is done.
        for (s in its) runCatching { if (s.pinned) Areas.pin(s.id, false) }
        val plan = try {
            AreaDownload.plan(want)
        } catch (e: Exception) {
            val why = e.message ?: e.javaClass.simpleName
            setNote(p.id, why)
            return "no plan: $why"
        }
        plan.refusal?.let { why ->
            refusals[p.id] = Refusal(want.id, AppSettings.pinnedCacheMb, Areas.budgetBytes())
            for (s in stale) runCatching { Areas.endTrips(s.id, setOf(p.id)) }
            setNote(p.id, why)
            return "refused: $why"
        }
        refusals.remove(p.id)
        setNote(p.id, null)
        try {
            AreaDownload.start(want, want.name, p.id, byApp = p.id !in tapped) // T573a: behind the areas before it
            tapped -= p.id // T369: the tap is spent; an edit or a new width is offered again
            setOffer(p.id, null)
        } catch (e: IllegalStateException) {
            setNote(p.id, e.message ?: "could not start")
            return "not started: ${e.message}"
        }
        // T136: a newer ask (the trip edited again, another trip saved) ends the wait; the download goes on, and the next run
        // either finds it current (its old corridors go when it is done) or cancels it as stale.
        if (waitFor(id, orPending = true)) return "superseded"
        val done = Areas.get(id)
        if (done == null) {
            setNote(p.id, AreaDownload.job?.error ?: "the download did not finish")
            return "gone: ${AreaDownload.job?.state}"
        }
        if (done.isWhole) for (s in stale) runCatching { Areas.endTrips(s.id, setOf(p.id)) } // else a later run drops them, once it is
        return null
    }

    // T369
    /**
     * T369: [want], [p]'s corridor, offered and not started: planned once per corridor (the plan is the phone's own, nothing
     * fetched), its size kept for the card ([offers]); over the cap or the budget the plan's refusal is the note instead.
     */
    private fun offer(p: RoutePlan, want: AreaOfInterest): String {
        if (offers[p.id]?.first == want.id) return "offered (unchanged)"
        refusals[p.id]?.let { f -> // as [make]'s: tried again when the budget or the pinned bytes drop, or the corridor changes
            if (f.areaId == want.id && f.budgetMb == AppSettings.pinnedCacheMb && Areas.budgetBytes() >= f.pinnedBytes) return "refused (unchanged)"
        }
        val plan = try {
            AreaDownload.plan(want)
        } catch (e: Exception) {
            val why = e.message ?: e.javaClass.simpleName
            setNote(p.id, why)
            return "no plan: $why"
        }
        plan.refusal?.let { why ->
            refusals[p.id] = Refusal(want.id, AppSettings.pinnedCacheMb, Areas.budgetBytes())
            setOffer(p.id, null)
            setNote(p.id, why)
            return "refused: $why"
        }
        setNote(p.id, null)
        setOffer(p.id, want.id to plan.bytes)
        return "offered"
    }

    private fun setOffer(tripId: String, offer: Pair<String, Long>?) = ui.publish(2_000) { offers = if (offer == null) offers - tripId else offers + (tripId to offer) }
    // end T369

    private val watching = AtomicBoolean(false)

    /** T136: a run again once the download of [id] is over (one watcher at a time). */
    private fun afterDownload(id: String) {
        if (watching.compareAndSet(false, true)) Thread({
            try { waitFor(id) } finally { watching.set(false) }
            request("download over")
        }, "dystopo-corridors-watch").apply { isDaemon = true }.start()
    }

    private val swap = CorridorSwap(
        running = { AreaDownload.job?.takeIf { it.running }?.id }, cancel = { AreaDownload.cancel(it) },
        pending = { pending.get() }, pause = { Thread.sleep(250) },
    )

    /** Waits while [id] is at work or waits for its turn, at most an hour; with [orPending], also until a newer ask (then true). */
    private fun waitFor(id: String, orPending: Boolean = false): Boolean =
        CorridorSwap(running = { id.takeIf(AreaDownload::isUnderWay) }, cancel = { false }, pending = { pending.get() }, pause = { Thread.sleep(250) }).waitIdle(orPending)

    // ---- state ----

    @Volatile private var wantMemo: Triple<RoutePlan, Int, String?>? = null

    /** The id of [p]'s corridor at [width] (remembered for the last trip asked, as the card asks every recomposition). */
    private fun wantId(p: RoutePlan, width: Int): String? {
        wantMemo?.takeIf { it.first === p && it.second == width }?.let { return it.third }
        val id = if (width > 0) runCatching { areaOf(p, width.toDouble()).id }.getOrNull() else null
        wantMemo = Triple(p, width, id)
        return id
    }

    /** What the trip card and `GET /routes/{id}` show for trip [p] (no store call: safe on the main thread). */
    fun status(p: RoutePlan, units: ContourUnits = AppSettings.units): CorridorStatus {
        val tripId = p.id
        val recs = Areas.list.filter { tripId in Areas.tripsFor(it) && it.pack == null }
        val width = AppSettings.tripCorridorM
        val want = wantId(p, width)
        val r = recs.firstOrNull { it.id == want } ?: recs.firstOrNull { it.pinned && it.area.id == want } ?: recs.firstOrNull { it.pinned } ?: recs.firstOrNull()
        val job = AreaDownload.job?.takeIf { j -> r != null && j.id == r.id && j.running }
        return corridorStatus(
            width, tripId in notKept, tripId in queued, notes[tripId],
            r?.let { RecordView(it.state, it.pinned, it.bytes, it.estimateBytes, it.error, TripCorridor.widthOf((it.area.shape as? AreaShape.Corridor)?.bufferM ?: 0.0), it.wasRefused) },
            job?.let { it.done.get() to it.planned.get() }, units,
            offerBytes = offers[tripId]?.takeIf { it.first == want }?.second, // T369
        )
    }

    fun json(): Map<String, Any?> = linkedMapOf(
        "widthM" to AppSettings.tripCorridorM, "notKept" to notKept.toList(), "notes" to notes, "queued" to queued.toList(),
        "refusals" to refusals.mapValues { (_, f) -> mapOf("area" to f.areaId, "budgetMb" to f.budgetMb, "pinnedBytes" to f.pinnedBytes) },
        "pending" to pending.get(), "lastRun" to lastRun,
        "offers" to offers.mapValues { (_, o) -> mapOf("area" to o.first, "bytes" to o.second) }, "tapped" to tapped.toList(), "direct" to AreaDownload.direct(), // T369
        "corridors" to Areas.all().filter { it.tripId != null }.map { mapOf("id" to it.id, "tripId" to it.tripId, "tripIds" to Areas.tripsFor(it).sorted(), "state" to it.state, "pinned" to it.pinned, "bytes" to it.bytes, "widthM" to TripCorridor.widthOf((it.area.shape as? AreaShape.Corridor)?.bufferM ?: 0.0)) },
    )

    @Synchronized
    private fun load() {
        if (loaded) return
        loaded = true
        runCatching {
            if (file.isFile) {
                val doc = MiniJson.parseObject(file.readText())
                val set = (doc["notKept"] as? List<*>).orEmpty().mapNotNull { it as? String }.toSet()
                ui.publish(2_000) { notKept = set }
            }
        }.onFailure { Log.w(TAG, "trip-corridors.json unreadable", it) }
    }

    private fun save(set: Set<String>) {
        runCatching { file.writeText(MiniJson.encode(mapOf("version" to 1, "notKept" to set.sorted()))) }.onFailure { Log.w(TAG, "saving trip-corridors.json", it) }
    }

    private fun setNotKept(tripId: String, off: Boolean) {
        ui.publish(2_000) {
            val next = if (off) notKept + tripId else notKept - tripId
            if (next != notKept) { notKept = next; Thread { save(next) }.start() }
        }
    }

    private fun setNote(tripId: String, text: String?) = ui.publish(2_000) { notes = if (text == null) notes - tripId else notes + (tripId to text) }
    private fun setQueued(tripId: String, on: Boolean) = ui.publish(2_000) { queued = if (on) queued + tripId else queued - tripId }
    private fun setQueuedAll(ids: Set<String>) = ui.publish(2_000) { queued = ids }
}

/**
 * T136: the order in which a trip's corridor is replaced, apart from the downloads it drives (tested with a fake): the
 * trip's old corridors still downloading are cancelled first ([cancelStale]; T130 waited for the running download, so an
 * edit during it finished the old corridor before the new one started), then the corridors' thread waits until no download
 * runs ([waitIdle]), and while the new one downloads a newer ask ends the wait ([waitIdle] with `orPending`).
 * [running] is the running download's area id (null when none), [cancel] cancels one by id (false when it is not running).
 */
internal class CorridorSwap(
    private val running: () -> String?,
    private val cancel: (String) -> Boolean,
    private val pending: () -> Boolean,
    private val pause: () -> Unit,
    private val timeoutMs: Long = 3_600_000,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    /** Cancels the downloads of [stale] areas that are running; returns the ids cancelled. */
    fun cancelStale(stale: Collection<String>): List<String> = stale.filter { running() == it && cancel(it) }

    /** Waits while a download runs, at most [timeoutMs]; with [orPending], returns true as soon as a newer ask waits. */
    fun waitIdle(orPending: Boolean = false): Boolean {
        val t0 = clock()
        while (running() != null && clock() - t0 < timeoutMs) {
            if (orPending && pending()) return true
            pause()
        }
        return false
    }
}

/** T130, T136: the width setting from `POST /settings` or a synced value: whole metres, 0 (off) or within [TripCorridor.WIDTH_RANGE]; null when not. Pure, tested. */
internal fun parseCorridorWidth(raw: Any?): Int? {
    val v = (raw as? Number)?.toDouble() ?: raw?.toString()?.trim()?.toDoubleOrNull()
    val m = v?.takeIf { it.isFinite() }?.let { Math.round(it).toInt() } ?: return null
    return m.takeIf { TripCorridor.validWidth(it) }
}

/** T130: the 400's text for a width [parseCorridorWidth] refused. */
internal fun corridorWidthError(raw: Any?): String =
    "tripCorridorM must be 0 (off) or ${TripCorridor.WIDTH_RANGE.first} to ${TripCorridor.WIDTH_RANGE.last} m (got $raw)"

/** T573a: whether the last word on [this] was a refusal, by the budget or for more map tiles than the public source allows. */
private val Areas.Record.wasRefused: Boolean get() = autoResume?.stopped == AutoResume.STOP_REFUSED || autoResume?.stopped == AutoResume.STOP_CAP && error?.let(OfflineMapList::saysCap) == false

/** T130: what [corridorStatus] needs of a trip's area record; [refused]: [error] says why it is not downloaded. */
internal data class RecordView(val state: String, val pinned: Boolean, val bytes: Long, val estimateBytes: Long, val error: String?, val widthM: Int, val refused: Boolean)

/** T130: the trip card's corridor line: [state] for scripts, [text] as shown, and the [actions] it offers (`keep`, `stop`, `retry`, `areas`). */
data class CorridorStatus(val state: String, val text: String, val actions: List<String>) {
    fun json(): Map<String, Any?> = linkedMapOf("state" to state, "text" to text, "actions" to actions)
}

/**
 * T130: the trip card's corridor line from the setting's [widthM] (0: off), whether the user stopped keeping this trip
 * ([notKept]), whether it waits for another download ([queued]), why it has none ([note]), its area [r] and the running
 * download's tiles done and planned ([progress]). Pure, tested.
 */
internal fun corridorStatus(widthM: Int, notKept: Boolean, queued: Boolean, note: String?, r: RecordView?, progress: Pair<Int, Int>?, units: ContourUnits, offerBytes: Long? = null): CorridorStatus {
    fun side(m: Int) = UnitFormat.distance(m.toDouble(), units) + " each side"
    val kept = r != null && r.pinned
    return when {
        notKept && !kept -> CorridorStatus("notKept", CORRIDOR_NOT_KEPT, listOf("keep"))
        r != null && kept && (progress != null || r.state == "downloading") ->
            CorridorStatus("downloading", "Downloading, ${side(r.widthM)}: " + (progress?.let { (d, p) -> "$d of $p tiles" } ?: "starting"), listOf("stop"))
        r != null && kept && r.state == "done" -> CorridorStatus("kept", "Downloaded, ${side(r.widthM)}: ${aboutMb(r.bytes)}", listOf("stop"))
        r != null && kept && r.bytes == 0L && r.refused && r.error != null -> CorridorStatus("refused", "Not downloaded: ${r.error}", listOf("retry", "stop")) // T573a: refused at its turn
        // T573a: a line that names the row's Continue is not for the card, which has Retry.
        r != null && kept -> CorridorStatus("partial", (if (r.bytes == 0L) "Not downloaded yet" else "Downloaded in part") + ", ${side(r.widthM)}" + (r.error?.takeIf { !OfflineMapList.saysCap(it) }?.let { ": $it" } ?: ""), listOf("retry", "stop"))
        offerBytes != null && widthM > 0 && note == null -> CorridorStatus("offer", "$CORRIDOR_OFFER, ${side(widthM)}: about ${aboutMb(offerBytes)}", listOf("keep")) // T369
        queued && widthM > 0 -> CorridorStatus("queued", "Waiting to download, ${side(widthM)}", listOf("stop"))
        note != null -> CorridorStatus("refused", "Not downloaded: $note", listOf("areas", "keep"))
        widthM == 0 -> CorridorStatus("off", CORRIDOR_OFF, listOf("keep", "areas"))
        else -> CorridorStatus("none", CORRIDOR_NONE, listOf("keep"))
    }
}

/** T130: the trip card when the user stopped keeping this trip offline. */
internal const val CORRIDOR_NOT_KEPT = "Not downloaded."

/** T130: the trip card when the width setting is off. */
internal const val CORRIDOR_OFF = "Trips are not downloaded automatically (Offline maps)."

// T369
/**
 * T369 (ADR 0031: the coordinator's words): the trip card while no server is set and its corridor waits for the tap, as
 * "Ready to download, 1.00 km each side: about 14 MB" over Download for offline.
 */
internal const val CORRIDOR_OFFER = "Ready to download"

/** T369: whether a corridor may start: with a server set always; with none ([direct]) only after the user's tap. Pure, tested. */
internal fun corridorMayStart(direct: Boolean, tapped: Boolean): Boolean = !direct || tapped
// end T369

/** T130: the trip card before its corridor is planned (a moment after a save). */
internal const val CORRIDOR_NONE = "Not downloaded yet."
