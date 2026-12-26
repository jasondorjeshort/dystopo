package io.github.jasondorjeshort.dystopo.app.areas

import android.util.Log
import io.github.jasondorjeshort.dystopo.app.AppSettings
import io.github.jasondorjeshort.dystopo.app.DystopoApp
import io.github.jasondorjeshort.dystopo.app.Foreground
import io.github.jasondorjeshort.dystopo.areas.TileRow
import io.github.jasondorjeshort.dystopo.areas.TileSet
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import java.util.concurrent.Callable
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * T151 (the resume idea's in-process half): interrupted area downloads pick themselves up.
 *
 * - **What is left** is what the blocks lack ([Reconciler]), so a resume costs what is left. The cursor ([DownloadCursor], in the record) is of the
 *   versions before the blocks: it is read and kept for them, and written by none.
 * - **The repair at start** ([repairedAtStart], run when the records are read): a record left "downloading" by a process
 *   that ended becomes "partial" (Retry shows at once) or "cancelled" when the user had cancelled it.
 * - **The cheap check** ([check]): the records already read from the small areas file, filtered to unfinished ones
 *   (downloading or partial, no live job, not cancelled), nothing from the tile cache; with none it returns at once. It
 *   starts the oldest one that may go ([decide]); one area download at a time stays the rule.
 * - **Triggers**: app start ([Areas.attach]) and the app coming to the foreground ([Foreground]'s flag), a run ending
 *   ([TRIGGER_DOWNLOAD_OVER]) and the backoff's timer. Triggers that arrive while a check is queued make one check
 *   ([Coalescer]).
 * - **Not against the user**: a cancel is never resumed (the record's `cancelled`), a budget refusal stops the resumes until
 *   the budget changes, and runs that fail without progress back off ([BACKOFF_MS]) and stop after [MAX_FAILURES] with Retry
 *   ([afterRun]). A run cut off by the network (stalled, [AreaDownload]) backs off but is not counted: losing service is
 *   normal and the owner's requirement is that the download continues later without being asked. App start and the
 *   foreground trigger skip the backoff's wait (the user is there), never the stop or the cancel. T386: a raise of detail the
 *   user left for later ([Areas.Record.Raise.deferred]: Later, or a raise stopped) is never started here, at a launch or after;
 *   only its Start on the row does. A raise started and cut short resumes as any unfinished download does.
 * - **A part waits for its tap** (T417, ADR 0074): an area downloaded in parts never starts its next part here; only a part a
 *   tap started and that was cut short (a stall, a pause, the app closed) goes on, as any download does.
 * - **No record holds the others** (T407): one refused at its start (the cap, the budget, no source) is passed over in the same
 *   check and the next ready one starts.
 *
 * T573a: the check starts nothing itself. It tells [AreaLoop] what happened, which begins what is due; what is said above of the triggers, the
 * order and the stops holds there.
 *
 * T156 (ADR 0046): the out-of-process half is the WorkManager chain ([DownloadWorker]). A check that finds an unfinished
 * record which may resume and starts nothing keeps the chain enqueued ([DownloadWorker.ensure], KEEP: nothing while it is
 * there), so the download goes on when the process is gone, on regaining the network (the chain's `CONNECTED` constraint)
 * and after a reboot; after a user's force-stop, which cancels the chain until the next launch, the start trigger here is
 * what brings it back. The worker's own check ([TRIGGER_WORKER]) skips the backoff's wait like the user's triggers: the
 * chain's delay and its network constraint are the wait when it runs.
 *
 * T508 (ADR 0046's amendment): on API 34+ a start this check makes with the app on screen runs as the user-initiated job
 * ([DownloadJobService], through [AreaDownload.start]'s hand-over), and the job's own run checks with [TRIGGER_JOB]; while the job
 * holds the download (running, or pending with the system) a check that starts nothing keeps no chain: the job's end decides.
 *
 * T473 (ADR 0071): an opening ([TRIGGER_FOREGROUND], a start with the screen on, a debug check) also asks for the route networks
 * owed by the areas held ([graphTrigger], [DownloadWorker.askBuild]: the build-only work, under the download's notification);
 * a start without a screen asks nothing (ADR 0071 rule 2).
 *
 * No user setting (the wave 21 research found no app that resumes by itself to take a default from; the owner's
 * requirement is resume without a toggle; data use stays steered by the visible size and budget, ADR 0023).
 * `GET /areas/resume`, `POST /areas/resume` ([AreaRoutes]).
 */
object ResumeCheck {
    const val TRIGGER_START = "start"
    const val TRIGGER_FOREGROUND = "foreground"
    const val TRIGGER_DOWNLOAD_OVER = "download over"
    const val TRIGGER_BACKOFF = "backoff"
    const val TRIGGER_DEBUG = "debug"
    /** T156: the WorkManager chain's run ([DownloadWorker]). */
    const val TRIGGER_WORKER = "worker"
    /** T508: the user-initiated job's run ([DownloadJobService]). */
    const val TRIGGER_JOB = "job"

    /** Triggers that mean the user is there: they skip the backoff's wait. */
    val USER_PRESENT = setOf(TRIGGER_START, TRIGGER_FOREGROUND, TRIGGER_DEBUG)

    /** T156: triggers that skip the backoff's wait: the user's, and the chain's run (its delay and constraint were the wait); T508: and the job's (its backoff and network). */
    val SKIP_WAIT = USER_PRESENT + TRIGGER_WORKER + TRIGGER_JOB

    private const val TAG = "DystopoResume"
    private val worker = Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "area-resume").apply { isDaemon = true } }
    private val coalescer = Coalescer({ worker.execute(it) }) { triggers -> runCatching { check(triggers) }.onFailure { Log.w(TAG, "resume check $triggers", it) } }
    private val seen = ConcurrentHashMap<String, AtomicInteger>()
    private val runs = AtomicInteger()
    private val installed = AtomicBoolean(false)
    @Volatile private var timer: ScheduledFuture<*>? = null
    @Volatile private var timerAt = 0L
    @Volatile var last: Map<String, Any?>? = null
        private set

    /** Listens for the app coming to the foreground (once per process; the start trigger covers the first start). */
    fun install() {
        if (!installed.compareAndSet(false, true)) return
        CoroutineScope(SupervisorJob() + Dispatchers.Default).launch {
            Foreground.flow.drop(1).collect { if (it) request(TRIGGER_FOREGROUND) }
        }
    }

    /** Asks for a check (coalesced with one already queued). */
    fun request(trigger: String) {
        seen.getOrPut(trigger) { AtomicInteger() }.incrementAndGet()
        coalescer.request(trigger)
    }

    /** `POST /areas/resume`: a check now, on the check's thread, answered when it is done. */
    fun runNow(trigger: String = TRIGGER_DEBUG): Map<String, Any?> {
        seen.getOrPut(trigger) { AtomicInteger() }.incrementAndGet()
        return worker.submit(Callable { check(listOf(trigger)) }).get(30, TimeUnit.SECONDS)
    }

    /** T156: the check's note when it leaves a ready record to the chain. */
    const val LEFT_TO_CHAIN = "left to the chain: the app is in the background without the network"

    /** T156: waits until every check asked for before now has run (the check's thread runs them in order). */
    fun settle() {
        worker.submit(Callable { Unit }).get(30, TimeUnit.SECONDS)
    }

    /**
     * T573a: the loop is told of [triggers] and begins what is due ([AreaLoop.asked]); the records say what is unfinished and when it goes on. The
     * chain is kept when nothing begins here; a run that ends with work left keeps it too ([settled]).
     */
    private fun check(triggers: List<String>): Map<String, Any?> {
        val t0 = System.nanoTime()
        val now = System.currentTimeMillis()
        val records = Areas.all() // the records read from the small areas file; nothing from the tile cache
        val before = AreaLoop.at
        AreaLoop.asked(triggers)
        // The loop plans on a thread of its own: a moment for it, so that the answer says what began.
        val until = System.nanoTime() + BEGIN_WAIT_MS * 1_000_000
        while (AreaLoop.at == null && AreaLoop.busy && System.nanoTime() < until) Thread.sleep(BEGIN_POLL_MS)
        val at = AreaLoop.at
        val started = at?.takeIf { it != before }
        val d = decide(records, at, now, AppSettings.pinnedCacheMb, triggers.any { it in SKIP_WAIT }, direct = AreaDownload.direct()) // T369
        // T156: in the background a cached app has no network outside a job (Android 15): the chain's step, a job with the network, goes on.
        val here = mayStartHere(Foreground.started, DownloadWorker.networkUsable())
        val note = if (d.start != null && !here) LEFT_TO_CHAIN else AreaLoop.waitsFor?.let { "waits: ${it.name.lowercase()}" } ?: AreaLoop.trouble
        // T473: an opening asks for the route networks owed (the build-only work, under the notification); never a start without a screen
        val graphs = if (graphTrigger(triggers, Foreground.started)) runCatching { DownloadWorker.askBuild(triggers.joinToString(", ")) }.getOrElse { "not asked: ${it.message}" } else null
        d.nextAt?.let { schedule(it, now) }
        val chain = if (at == null) keepChain(records, now) else null
        return linkedMapOf<String, Any?>(
            "run" to runs.incrementAndGet(), "at" to now, "triggers" to triggers, "records" to records.size, "unfinished" to d.unfinished, "started" to started, "running" to at,
            "waitingFor" to d.waitingFor, "note" to note, "nextAt" to d.nextAt, "chain" to chain, "ms" to Math.round((System.nanoTime() - t0) / 1e3) / 1000.0,
            "graphs" to graphs, // T473
        ).also {
            last = it
            if (d.unfinished.isNotEmpty() || started != null) Log.i(TAG, "resume check: $it")
        }
    }

    /**
     * T156: with an unfinished record that may resume, or a tap that waits, the chain is enqueued, for when the back-off is over; so it goes on without
     * this process. T508: not while the user-initiated job holds the download (running, or pending with the system): its end decides.
     */
    private fun keepChain(records: List<Areas.Record>, now: Long): String? {
        val delay = loopDelay(records, now, AppSettings.pinnedCacheMb, AreaLoop.waiting.isNotEmpty(), AreaLoop.opensAt) ?: return null
        runCatching { DownloadJobService.heldBy(DystopoApp.instance) }.getOrNull()?.let { return "held by the job ($it)" }
        return runCatching { DownloadWorker.ensure(delay) }.exceptionOrNull()?.let { "not enqueued: ${it.message}" } ?: "kept, $delay ms"
    }

    /** T573a: the loop has nothing more to do now: what is left goes on by the chain. Wakes nothing here. */
    internal fun settled() {
        worker.execute { runCatching { if (!AreaLoop.busy && !DownloadWorker.running) keepChain(Areas.all(), System.currentTimeMillis()) }.onFailure { Log.w(TAG, "the chain after a run", it) } }
    }

    private const val BEGIN_WAIT_MS = 5_000L
    private const val BEGIN_POLL_MS = 20L

    // T443d
    @Volatile private var refreshTimer: ScheduledFuture<*>? = null
    @Volatile var refreshTimerAt = 0L
        private set

    /** T443d: one check with [trigger] in [delayMs] (the next local day, or the index's count): a later ask replaces an earlier one. */
    internal fun scheduleRefresh(delayMs: Long, trigger: String, at: Long) {
        refreshTimer?.cancel(false)
        refreshTimerAt = at
        refreshTimer = worker.schedule({ request(trigger) }, delayMs.coerceAtLeast(0) + 50, TimeUnit.MILLISECONDS)
    }
    // end T443d

    /** The backoff's timer: one check at [at] (the earliest one asked for wins). */
    internal fun schedule(at: Long, now: Long) {
        if (timer?.isDone == false && timerAt in now..at) return
        timer?.cancel(false)
        timerAt = at
        timer = worker.schedule({ request(TRIGGER_BACKOFF) }, (at - now).coerceAtLeast(0) + 50, TimeUnit.MILLISECONDS)
    }

    /** `GET /areas/resume`: the last check, the triggers seen, the repair at start, and the unfinished records now (read, nothing started). */
    fun json(): Map<String, Any?> {
        val t0 = System.nanoTime()
        val d = decide(Areas.all(), AreaDownload.job?.takeIf { it.running }?.id, System.currentTimeMillis(), AppSettings.pinnedCacheMb, userPresent = false, direct = AreaDownload.direct())
        val ms = (System.nanoTime() - t0) / 1e6
        return linkedMapOf(
            "last" to last, "runs" to runs.get(), "triggersSeen" to seen.mapValues { it.value.get() }.toSortedMap(), "queued" to coalescer.queued,
            "timerAt" to timerAt.takeIf { timer?.isDone == false }, "repairedAtStart" to synchronized(Areas.repaired) { Areas.repaired.toList() },
            "unfinishedNow" to d.unfinished, "nowMs" to Math.round(ms * 1000) / 1000.0,
            "backoffMs" to BACKOFF_MS, "maxFailures" to MAX_FAILURES, "foreground" to Foreground.started,
            "chain" to runCatching { DownloadWorker.json() }.getOrElse { mapOf("error" to it.toString()) }, // T156
        )
    }

    /**
     * The waits after a run that did not finish, by consecutive attempt: half a minute for a blip, then 2, 10 and 30 minutes,
     * then every 2 hours. The first ones cover a phone walking out of coverage and back; the last one keeps a phone that
     * stays offline (or a server that stays down) from trying more than a few times a day.
     */
    val BACKOFF_MS = listOf(30_000L, 120_000L, 600_000L, 1_800_000L, 7_200_000L)

    /**
     * Runs in a row that fetched nothing and were not cut off by the network before the resumes stop at "partial" with
     * Retry: five covers the backoff's first four waits (about 45 minutes), long enough for a server restart.
     */
    const val MAX_FAILURES = 5
}

/**
 * T151: where an unfinished download got to. [row] is the last row of the walk ([TileRow.ORDER]) before which every row is
 * whole (null: none yet), [wholeRows] how many rows that is, and [failed] the tiles that failed in those rows, as rows per
 * route and zoom (walked again first on a resume). Only meaningful with the manifest it was made over (`files/areas/<id>.json`,
 * whose rows never change once made). T464 (ADR 0074's amendment): [vectorBytes] and [largestTile], the run's count against the
 * public map source's 50 MB, kept with it so a resume within one tap went on counting. T573a: the apps before the blocks wrote it.
 */
data class DownloadCursor(val row: TileRow?, val wholeRows: Int = 0, val failed: Map<String, Map<Int, TileSet>> = emptyMap(), val savedAt: Long = 0L, val vectorBytes: Long = 0L, val largestTile: Long = 0L) {
    /** The row as a short string (`z/route/y/x0`; "" when none): what [AutoResume.runFrom] compares. */
    val key: String get() = row?.let { "${it.z}/${it.route}/${it.y}/${it.x0}" } ?: ""

    val failedTiles: Int get() = failed.values.sumOf { zs -> zs.values.sumOf { it.size } }

    /** The rows of [walk] after [row] (all of them when there is none). */
    fun after(walk: Sequence<TileRow>): Sequence<TileRow> = row?.let { c -> walk.dropWhile { TileRow.ORDER.compare(it, c) <= 0 } } ?: walk

    fun json(): Map<String, Any?> = linkedMapOf(
        "z" to row?.z, "route" to row?.route, "y" to row?.y, "x0" to row?.x0, "x1" to row?.x1, "wholeRows" to wholeRows,
        "failedTiles" to failedTiles,
        "failed" to failed.toSortedMap().mapValues { (_, zs) -> zs.toSortedMap().mapKeys { it.key.toString() }.mapValues { it.value.rows() } },
        "savedAt" to savedAt,
    ).also { if (vectorBytes > 0 || largestTile > 0) { it["vectorBytes"] = vectorBytes; it["largestTile"] = largestTile } } // T464

    companion object {
        /** The cursor in [m] ([json]); null when it is not one. */
        fun parse(m: Map<*, *>): DownloadCursor? = runCatching {
            val z = (m["z"] as? Number)?.toInt()
            val row = if (z == null) null else TileRow(z, m["route"] as String, (m["y"] as Number).toInt(), (m["x0"] as Number).toInt(), ((m["x1"] ?: m["x0"]) as Number).toInt())
            val failed = (m["failed"] as? Map<*, *>).orEmpty().mapNotNull { (route, zs) ->
                if (route !is String || zs !is Map<*, *>) null else route to zs.mapNotNull { (zk, rows) ->
                    val zz = zk.toString().toIntOrNull() ?: return@mapNotNull null
                    zz to TileSet.fromRows(zz, (rows as List<*>).map { r -> (r as List<*>).map { (it as Number).toInt() } })
                }.toMap()
            }.toMap()
            DownloadCursor(row, (m["wholeRows"] as? Number)?.toInt() ?: 0, failed, (m["savedAt"] as? Number)?.toLong() ?: 0L,
                (m["vectorBytes"] as? Number)?.toLong() ?: 0L, (m["largestTile"] as? Number)?.toLong() ?: 0L) // T464
        }.getOrNull()
    }
}

/**
 * T151: the automatic resume's state in a record. [failures]: runs in a row that fetched nothing and were not cut off by
 * the network; [attempts]: runs in a row that did not finish (the index into [ResumeCheck.BACKOFF_MS]); [nextAt]: when the
 * next automatic try may start (the user's triggers do not wait for it); [stopped]: why the resumes stopped
 * ([STOP_FAILURES], or [STOP_REFUSED] with the [budgetMb] that refused it); [runFrom]: the cursor's [DownloadCursor.key]
 * when the run now going started (the repair at start compares it to tell an interrupted run that got somewhere from one
 * that did not, so a download that crashes the app at the same row stops after [ResumeCheck.MAX_FAILURES] starts).
 * T443b (the owner, 2026-12-05: "On next open"): [foregroundRefusedAt], when Android last refused the chain's run the foreground
 * for this download (a restart after a kill or a reboot with the screen off, [DownloadWorker]); it then finishes once the app is
 * opened. Kept across runs, cleared when a run gets the foreground or the walk goes on with the screen on, and by a tap (a new
 * [AutoResume]); written only when set.
 */
data class AutoResume(
    val failures: Int = 0, val attempts: Int = 0, val nextAt: Long = 0L, val stopped: String? = null, val budgetMb: Long? = null,
    val runFrom: String? = null, val trigger: String? = null, val foregroundRefusedAt: Long? = null,
) {
    fun json(): Map<String, Any?> = linkedMapOf(
        "failures" to failures, "attempts" to attempts, "nextAt" to nextAt, "stopped" to stopped, "budgetMb" to budgetMb, "runFrom" to runFrom, "trigger" to trigger,
    ).also { if (foregroundRefusedAt != null) it["foregroundRefusedAt"] = foregroundRefusedAt } // T443b

    companion object {
        const val STOP_FAILURES = "failures"
        const val STOP_REFUSED = "refused"
        /**
         * T369: over the public vector source's cap (a plan over its 3,000 vector tiles, or a run that reached its 50 MB):
         * not resumed by itself while no server is set; the user's own start (Retry, Download again) is a new download.
         */
        const val STOP_CAP = "cap"

        fun parse(m: Map<*, *>): AutoResume = AutoResume(
            failures = (m["failures"] as? Number)?.toInt() ?: 0, attempts = (m["attempts"] as? Number)?.toInt() ?: 0,
            nextAt = (m["nextAt"] as? Number)?.toLong() ?: 0L, stopped = m["stopped"] as? String, budgetMb = (m["budgetMb"] as? Number)?.toLong(),
            runFrom = m["runFrom"] as? String, trigger = m["trigger"] as? String,
            foregroundRefusedAt = (m["foregroundRefusedAt"] as? Number)?.toLong(), // T443b
        )
    }
}

/** T151: the card's line when a download stopped as the app closed. */
internal const val RESUME_INTERRUPTED = "The download stopped when the app closed."

/** T151: the card's line when the network stopped answering during a download. */
internal const val RESUME_STALLED = "The download paused: the network stopped answering."

/** T572a: a run the disk had no room for; tried again as after a lost network. */
internal const val PHONE_FULL = "The phone is full. The download goes on when there is room."

/** Pure, tested: why a run stopped before its end by itself. */
internal fun stalledLine(full: Boolean): String = if (full) PHONE_FULL else RESUME_STALLED

/** T151: the card's line once the resumes stopped after repeated failures. */
internal const val RESUME_STOPPED = "The download kept failing, so it stopped trying; press Retry to try again."

/**
 * T151: the repair at start of [r] when no job runs for it ([live] is the running job's id): a record left "downloading"
 * becomes "partial" (or "cancelled" when the user had cancelled it); null when it needs none. An interrupted run that did
 * not move the cursor counts as a failure ([AutoResume.runFrom]). Pure, tested.
 */
internal fun repairedAtStart(r: Areas.Record, live: String?): Areas.Record? {
    if (r.state != "downloading" || r.pack != null || r.opaque != null || r.id == live) return null
    if (r.cancelled) return r.copy(state = "cancelled", error = null)
    val prev = r.autoResume ?: AutoResume()
    // T443d: an automatic refresh of an area held whole, cut by the process's end: the area stays whole at its versions (the next run goes on)
    if (prev.trigger == AreaDownload.TRIGGER_REFRESH) return r.copy(state = "done", error = null, cursor = null, autoResume = null)
    if (prev.runFrom?.startsWith(LoopRecords.DONE) == true) return r.copy(state = "partial", error = RESUME_INTERRUPTED) // T573a: the loop's next beginning counts it
    val progressed = prev.runFrom == null || prev.runFrom != (r.cursor?.key ?: "")
    val failures = if (progressed) 0 else prev.failures + 1
    val stopped = if (failures >= ResumeCheck.MAX_FAILURES) AutoResume.STOP_FAILURES else null
    return r.copy(
        state = "partial", error = if (stopped != null) RESUME_STOPPED else RESUME_INTERRUPTED,
        autoResume = prev.copy(failures = failures, attempts = if (progressed) 0 else prev.attempts, nextAt = 0L, stopped = stopped, runFrom = null),
    )
}

/** T151: what a check found: the unfinished records with why each waits, the one to start, the earliest backoff, the job waited for. */
internal data class ResumeDecision(val unfinished: List<Map<String, Any?>>, val start: String?, val nextAt: Long?, val waitingFor: String?)

/** T151: a record the resumes look at: a tile download (not a pack, not opaque) left downloading or partial. Pure. */
internal fun unfinished(r: Areas.Record): Boolean = r.pack == null && r.opaque == null && (r.state == "downloading" || r.state == "partial")

/**
 * T151: the cheap check's decision over [records] (in memory): each unfinished one with its reason (`running`, `ending`,
 * `cancelled`, `tap` (T417: an area in parts whose next part waits for its tap; a part cut short resumes as any download), `deferred` (T386: a raise of detail left for later), `stopped`, `refused`, `refused now` (T407: [refusedNow], tried in
 * this check and refused, so the next goes), `backoff`, `ready`), the oldest `ready` one to start when no job runs ([live] null), the
 * earliest backoff's end, and the running job when something waits for it. [userPresent] (app start, foreground) skips the
 * backoff's wait; a budget refusal waits for another [budgetMb]. T369: one over the public vector source's cap waits
 * (`cap`); T443d (T464's follow-up): with a server set too ([direct] no longer matters), so a phone moved from direct mode to a
 * server never resumes it untapped: its Continue does. Pure, tested.
 */
internal fun decide(records: List<Areas.Record>, live: String?, now: Long, budgetMb: Long, userPresent: Boolean, direct: Boolean = true, refusedNow: Set<String> = emptySet()): ResumeDecision {
    val out = ArrayList<Map<String, Any?>>()
    val ready = ArrayList<Areas.Record>()
    var nextAt: Long? = null
    for (r in records) {
        if (!unfinished(r)) continue
        val a = r.autoResume
        val why = when {
            r.id == live -> "running"
            r.cancelled -> "cancelled"
            r.parts?.started == false -> "tap" // T417 (ADR 0074): the next part of an area in parts starts only by its tap
            r.id in refusedNow -> "refused now" // T407: tried in this check and refused: the next one goes
            r.raise?.deferred == true -> "deferred" // T386: a raise the user left for later starts only by its Start
            a?.stopped == AutoResume.STOP_FAILURES -> "stopped"
            a?.stopped == AutoResume.STOP_REFUSED && a.budgetMb == budgetMb -> "refused"
            a?.stopped == AutoResume.STOP_CAP -> "cap" // T369; T443d (T464's follow-up): with a server set too, so a phone moved off direct mode never resumes it untapped
            r.state == "downloading" -> "ending" // its job just ended and the record is being written
            !userPresent && a != null && a.nextAt > now -> "backoff".also { nextAt = minOf(nextAt ?: Long.MAX_VALUE, a.nextAt) }
            else -> "ready".also { ready += r }
        }
        out += linkedMapOf("id" to r.id, "name" to r.name, "state" to r.state, "why" to why, "cursor" to r.cursor?.key, "failedTiles" to r.cursor?.failedTiles, "nextAt" to a?.nextAt?.takeIf { it > 0 })
    }
    val start = if (live == null) ready.minByOrNull { it.createdAt }?.id else null
    return ResumeDecision(out, start, nextAt, if (live != null && ready.isNotEmpty()) live else null)
}

/**
 * T151: a record's [AutoResume] after a run ended in [state] (`done`, `partial`, `failed`, `refused`, `cancelled`):
 * [progressed] when it fetched any tile, [stalled] when the network stopped answering. Done clears it; a refusal stops the
 * resumes until the budget ([budgetMb]) changes; a partial end backs off ([ResumeCheck.BACKOFF_MS] by attempt) and, after
 * [ResumeCheck.MAX_FAILURES] runs in a row with no progress that were not stalls, stops. Pure, tested.
 */
internal fun afterRun(prev: AutoResume?, state: String, progressed: Boolean, stalled: Boolean, now: Long, budgetMb: Long): AutoResume? {
    val p = (prev ?: AutoResume()).copy(runFrom = null)
    return when (state) {
        "done" -> null
        "refused" -> p.copy(stopped = AutoResume.STOP_REFUSED, budgetMb = budgetMb)
        "partial" -> {
            val attempts = if (progressed) 1 else p.attempts + 1
            val failures = when { progressed -> 0; stalled -> p.failures; else -> p.failures + 1 }
            val wait = ResumeCheck.BACKOFF_MS[minOf(attempts, ResumeCheck.BACKOFF_MS.size) - 1]
            p.copy(attempts = attempts, failures = failures, nextAt = now + wait, stopped = if (failures >= ResumeCheck.MAX_FAILURES) AutoResume.STOP_FAILURES else null)
        }
        else -> p // failed (not resumed) or cancelled (the record's flag)
    }
}

/**
 * T473 (ADR 0071 rule 2): whether a check with [triggers] asks for the route networks owed: an opening (the app come to the
 * foreground, a debug check), or the start trigger with the screen on ([appOnScreen]); never a start without a screen, a
 * download's end or the chain's run. Pure, tested.
 */
internal fun graphTrigger(triggers: List<String>, appOnScreen: Boolean): Boolean =
    triggers.any { it == ResumeCheck.TRIGGER_FOREGROUND || it == ResumeCheck.TRIGGER_DEBUG || (it == ResumeCheck.TRIGGER_START && appOnScreen) }

/**
 * T151: the card's line for an unfinished download that continues by itself, "Continues by itself" or "... in about N min"
 * during a backoff; null when it does not (finished, cancelled, stopped, or running). Pure, tested.
 * T508 (ADR 0031, listed for the owner): "by itself" only when it goes on with the app closed ([byItself]: [continuesByItself], the
 * user-initiated job holds it); otherwise "Continues while Dystopo is open" or "Continues in about N min while Dystopo is open".
 * T573a: [opensAt], [stopped]: [goesOnLine].
 */
internal fun resumeLine(r: Areas.Record, now: Long, byItself: Boolean = true, opensAt: Long? = null, stopped: Boolean = false): String? {
    if (r.pack != null || r.opaque != null || r.cancelled || r.state != "partial" || r.autoResume?.stopped != null) return null
    if (r.parts?.started == false) return null // T417: the next part waits for its tap
    return goesOnLine(maxOf(r.autoResume?.nextAt ?: 0L, opensAt ?: 0L), now, byItself, stopped, r.autoResume?.foregroundRefusedAt != null)
}

/**
 * T573a: the same line for what goes on at [at], when the source is asked again. After the system [stopped] the downloads only its job begins
 * them again; where no job holds them ([byItself]) they wait for the user, so there is no such line. T573b: after Android [refused] it
 * the start in the background the next opening of the app begins it ([RESUME_WHEN_OPEN]). Pure, tested.
 */
internal fun goesOnLine(at: Long, now: Long, byItself: Boolean, stopped: Boolean = false, refused: Boolean = false): String? {
    if (stopped && !byItself) return null
    val wait = at - now
    val min = (wait + 59_999) / 60_000
    return if (byItself) { if (wait > 60_000) "Continues by itself in about $min min" else "Continues by itself" }
    else if (wait > 60_000) "Continues in about $min min while Dystopo is open" else if (refused) RESUME_WHEN_OPEN else RESUME_WHILE_OPEN
}

/** T508 (ADR 0031, listed for the owner): the row's line for a download that goes on only while the app is open (no job holds it). */
internal const val RESUME_WHILE_OPEN = "Continues while Dystopo is open"

/** T573b (T443e, the owner's words): the same after Android refused the start in the background: the app's next opening begins it. */
internal const val RESUME_WHEN_OPEN = "Continues when Dystopo is open"

/**
 * T151: one run for any number of requests that arrive while one is queued: [request] queues a run on [execute] unless one
 * is queued already, and the run gets every trigger asked for until it starts. A request during a run queues the next one.
 */
internal class Coalescer(private val execute: (Runnable) -> Unit, private val run: (List<String>) -> Unit) {
    private val lock = Any()
    private var pending = false
    private val triggers = ArrayList<String>()

    val queued: Boolean get() = synchronized(lock) { pending }

    /** True when this request queued a run (false: it joined the one queued). */
    fun request(trigger: String): Boolean {
        synchronized(lock) {
            triggers += trigger
            if (pending) return false
            pending = true
        }
        execute(Runnable {
            val t = synchronized(lock) { pending = false; triggers.toList().also { triggers.clear() } }
            run(t)
        })
        return true
    }
}

// T443d
/**
 * T443d (ADR 0060's refresh settings and order as amended 2026-12-03 and 2026-12-05): offline maps kept up to date without a tap. The loop does
 * it (T573a, [Reconciler]: [io.github.jasondorjeshort.dystopo.areas.BlockRefreshPlan]'s order, a server set, "Automatically" on), under the
 * download's notification ("Updating <name>", "N MB of today's 1 GB"; no channel of its own, ADR 0071 §5); here is which areas take part, and
 * the days that are left.
 *
 * - **Takes part**: an area that is whole, not a map's row, not one this app cannot read, nor one with a raise of detail or with parts, nor one
 *   that stopped at the public source's cap (T464's follow-up: it waits for its tap). An unfinished download is a tap's and the resume's.
 * - **A day at a time** (the owner): at today's limit the refresh stops after the blocks in hand and the area stays whole; it goes on the next
 *   local day ([TRIGGER_MIDNIGHT] while the app stays open, else at the next opening). [days] gives each area's "Updating over about N days"
 *   ([RefreshCount.daysLine]); its Update now is a tap, uncounted.
 *
 * `GET /areas/refresh`, `POST /areas/refresh?now=1&clockMs=&limitBytes=` ([AreaRoutes]).
 */
object AutoRefresh {
    /** The next local day while the app stays open. */
    const val TRIGGER_MIDNIGHT = "midnight"

    /** What the loop waited for (the tile cache's index, the source's versions) may be there now. */
    const val TRIGGER_READY = "refresh ready"

    /** Per record id, the local days its automatic refresh needs, today counted (2 or more: some of it waits for a later day). */
    @Volatile var days: Map<String, Int> = emptyMap()
        internal set

    /** [id]'s download ended whole (Update now, a tap, the refresh itself): it waits for no later day. */
    fun finished(id: String) {
        if (id in days) days = days - id
    }

    /** The days-left line's areas: those whose refresh waits for a later day, to the days. */
    fun waiting(): Map<String, Int> = days.filterValues { it >= 2 }

    /** For a debug route: what the refresh would fetch now, and [days] by it; nothing begins. [asServer]: also where the source is public. */
    internal fun planOnly(asServer: Boolean): Map<String, Any?> {
        val (plan, needs) = AreaLoop.planned(asServer) ?: return linkedMapOf("plan" to null, "note" to "no server to refresh from, or the area list cannot be read")
        days = needs
        return linkedMapOf("plan" to plan.json(maxSteps = 12), "usedTodayBytes" to RefreshCount.usedToday(), "limitBytes" to RefreshCount.limitBytes())
    }

    /** An area record the automatic refresh keeps (see the object comment). */
    internal fun refreshable(rec: Areas.Record): Boolean =
        rec.pack == null && rec.opaque == null && rec.state == "done" && rec.raise == null && rec.parts == null && !rec.cancelled &&
            rec.autoResume?.stopped != AutoResume.STOP_CAP && !io.github.jasondorjeshort.dystopo.app.horizon.OnlinePeaks.isPeakRecord(rec)

    /** `GET /areas/refresh`: the settings, the day's count, each area's days and the job's part of it. */
    fun json(): Map<String, Any?> {
        val names = Areas.all().associate { it.id to it.name }
        return linkedMapOf(
            "keepMapsUpToDate" to AppSettings.KEEP_MAPS_UP_TO_DATE.value, "backgroundUpdatesMb" to AppSettings.BACKGROUND_UPDATES_MB.value,
            "usedTodayBytes" to RefreshCount.usedToday(), "count" to RefreshCount.json(),
            "days" to days.map { (id, n) -> linkedMapOf("id" to id, "name" to names[id], "days" to n, "line" to if (n >= 2) RefreshCount.daysLine(n) else null) },
            "timerAt" to ResumeCheck.refreshTimerAt.takeIf { it > 0 },
            "job" to AreaDownload.job?.json()?.get("refresh"),
        )
    }
}
// end T443d
