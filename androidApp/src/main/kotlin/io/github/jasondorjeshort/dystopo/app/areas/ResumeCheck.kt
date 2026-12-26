package io.github.jasondorjeshort.dystopo.app.areas

import android.util.Log
import io.github.jasondorjeshort.dystopo.app.AppSettings
import io.github.jasondorjeshort.dystopo.app.DystopoApp
import io.github.jasondorjeshort.dystopo.app.Foreground
import io.github.jasondorjeshort.dystopo.app.online.DirectSources
import io.github.jasondorjeshort.dystopo.app.online.OnlineService
import io.github.jasondorjeshort.dystopo.areas.CellFreshness
import io.github.jasondorjeshort.dystopo.areas.RefreshAllowance
import io.github.jasondorjeshort.dystopo.areas.RefreshInput
import io.github.jasondorjeshort.dystopo.areas.RefreshMode
import io.github.jasondorjeshort.dystopo.areas.RefreshPlan
import io.github.jasondorjeshort.dystopo.areas.RefreshTrigger
import io.github.jasondorjeshort.dystopo.areas.WantUnion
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
 * - **The cursor** ([DownloadCursor], in the record): the last row of the download's walk before which every row is
 *   whole ([AreaDownload]'s row walk, [TileRow.ORDER]), with the tiles that failed in those rows kept as rows. It is saved
 *   every [AreaDownload.CURSOR_SAVE_MS] while rows complete and when the run ends, so a resume (this check, Retry, or the
 *   background worker that follows) walks the failed rows and then the rows after it: its cost follows what is left.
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

    private fun check(triggers: List<String>): Map<String, Any?> {
        val t0 = System.nanoTime()
        val now = System.currentTimeMillis()
        val records = Areas.all() // the records read from the small areas file; nothing from the tile cache
        val live = AreaDownload.job?.takeIf { it.running }?.id
        val triedNow = HashSet<String>()
        var d = decide(records, live, now, AppSettings.pinnedCacheMb, triggers.any { it in SKIP_WAIT }, direct = AreaDownload.direct()) // T369
        val checkMs = (System.nanoTime() - t0) / 1e6
        var started: String? = null
        val notes = ArrayList<String>()
        // T156: in the background a cached app has no network outside a job (Android 15), so a download starts here only
        // while the app is on screen or the network is usable; else the chain's step, a job with the network, starts it.
        val here = mayStartHere(Foreground.started, DownloadWorker.networkUsable())
        if (d.start != null && !here) notes += LEFT_TO_CHAIN
        // T407: a record refused at its start never holds the others: the next ready one is tried in the same check.
        while (here && started == null) {
            val id = d.start ?: break
            triedNow += id
            val r = records.first { it.id == id }
            try {
                AreaDownload.resume(r, triggers.joinToString(", "))
                started = id
            } catch (e: AreaDownload.CapRefused) {
                notes += "over the public map source's cap: ${e.message}" // T369: the record says so and is not resumed (STOP_CAP)
            } catch (e: AreaDownload.BudgetRefused) {
                // Not against the user: the budget's refusal does not loop; Retry, or a change of the budget, lets it go again.
                Areas.update(id) { it.copy(error = e.message, autoResume = (it.autoResume ?: AutoResume()).copy(stopped = AutoResume.STOP_REFUSED, budgetMb = AppSettings.pinnedCacheMb)) }
                notes += "refused: ${e.message}"
            } catch (e: IllegalStateException) {
                notes += e.message ?: e.javaClass.simpleName // another download started meanwhile (its end asks again), or no online source
                if (AreaDownload.job?.running == true) break
            }
            d = decide(Areas.all(), null, now, AppSettings.pinnedCacheMb, triggers.any { it in SKIP_WAIT }, direct = AreaDownload.direct(), refusedNow = triedNow)
        }
        // T443d: the opening's automatic refresh (ADR 0060 as amended), once nothing a tap began goes on and no download runs
        val busy = started != null || AreaDownload.job?.running == true
        val refresh = runCatching { AutoRefresh.step(triggers, here, busy = busy) }.getOrElse { mapOf("error" to (it.message ?: it.javaClass.simpleName)) }
        // T473: an opening asks for the route networks owed (the build-only work, under the notification); never a start without a screen
        val graphs = if (graphTrigger(triggers, Foreground.started)) runCatching { DownloadWorker.askBuild(triggers.joinToString(", ")) }.getOrElse { "not asked: ${it.message}" } else null
        val note = notes.joinToString("; ").ifEmpty { null }
        d.nextAt?.let { schedule(it, now) }
        // T156: an unfinished record that may resume keeps the chain enqueued (a start hands over by itself).
        // T508: not while the user-initiated job holds the download (running, or pending with the system): one runner, its end decides
        val held = if (started == null) runCatching { DownloadJobService.heldBy(DystopoApp.instance) }.getOrNull() else null
        val chain = if (started == null) chainDelay(d, now)?.let { delay -> held?.let { "held by the job ($it)" } ?: runCatching { DownloadWorker.ensure(delay) }.exceptionOrNull()?.let { "not enqueued: ${it.message}" } ?: "kept, ${delay / 1000} s" } else null
        return linkedMapOf<String, Any?>(
            "run" to runs.incrementAndGet(), "at" to now, "triggers" to triggers, "checkMs" to Math.round(checkMs * 1000) / 1000.0,
            "records" to records.size, "unfinished" to d.unfinished, "started" to started, "waitingFor" to d.waitingFor, "note" to note,
            "nextAt" to d.nextAt, "chain" to chain, "ms" to Math.round((System.nanoTime() - t0) / 1e3) / 1000.0,
            "refresh" to refresh, // T443d
            "graphs" to graphs, // T473
        ).also {
            last = it
            if (d.unfinished.isNotEmpty() || started != null) Log.i(TAG, "resume check: $it")
        }
    }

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
    private fun schedule(at: Long, now: Long) {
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
            // T443b (ADR 0060): the cells an earlier run's cursor counted whole that the ledger never had whole (the ledger wins; empty when they agree)
            "disagreements" to AreaDownload.disagreements(),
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
 * public map source's 50 MB, kept with it so a resume within one tap goes on counting ([AreaDownload]'s `carriedCount`).
 */
data class DownloadCursor(val row: TileRow?, val wholeRows: Int = 0, val failed: Map<String, Map<Int, TileSet>> = emptyMap(), val savedAt: Long = 0L, val vectorBytes: Long = 0L, val largestTile: Long = 0L) {
    /** The row as a short string (`z/route/y/x0`; "" when none): what [AutoResume.runFrom] compares. */
    val key: String get() = row?.let { "${it.z}/${it.route}/${it.y}/${it.x0}" } ?: ""

    val failedTiles: Int get() = failed.values.sumOf { zs -> zs.values.sumOf { it.size } }
    val failedRows: Int get() = failed.values.sumOf { zs -> zs.values.sumOf { it.rowCount } }

    /** The rows of [walk] after [row] (all of them when there is none). */
    fun after(walk: Sequence<TileRow>): Sequence<TileRow> = row?.let { c -> walk.dropWhile { TileRow.ORDER.compare(it, c) <= 0 } } ?: walk

    /** The tiles of the rows of [walk] up to and including [row]. */
    fun tilesThrough(walk: Sequence<TileRow>): Long = row?.let { c -> walk.takeWhile { TileRow.ORDER.compare(it, c) <= 0 }.sumOf { it.count.toLong() } } ?: 0L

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
    if (prev.runFrom?.startsWith(LoopRecords.HELD) == true) return r.copy(state = "partial", error = RESUME_INTERRUPTED) // T573a: the loop's next beginning counts it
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
 */
internal fun resumeLine(r: Areas.Record, now: Long, byItself: Boolean = true): String? {
    if (r.pack != null || r.opaque != null || r.cancelled || r.state != "partial" || r.autoResume?.stopped != null) return null
    if (r.parts?.started == false) return null // T417: the next part waits for its tap
    val wait = (r.autoResume?.nextAt ?: 0L) - now
    val min = (wait + 59_999) / 60_000
    return if (byItself) { if (wait > 60_000) "Continues by itself in about $min min" else "Continues by itself" }
    else if (wait > 60_000) "Continues in about $min min while Dystopo is open" else RESUME_WHILE_OPEN
}

/** T508 (ADR 0031, listed for the owner): the row's line for a download that goes on only while the app is open (no job holds it). */
internal const val RESUME_WHILE_OPEN = "Continues while Dystopo is open"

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
 * T443d (ADR 0060's refresh settings and order as amended 2026-12-03 and 2026-12-05; T443i's [RefreshPlan] on the phone): the app's
 * opening keeps offline maps up to date. Each opening ([NEW_RUN]: the resume check's `start` and `foreground`, a debug run, and the
 * next local day while the app stays open) begins one automatic run; a run plans the store's wants ([RefreshInput] from the wants,
 * the cell ledger and the cache's index) and starts the first want with cells to fetch today as an area download of its own
 * ([AreaDownload.TRIGGER_REFRESH]: the plan's order, the run's held-back cells, counted by [RefreshCount]); when that download ends
 * (the resume check's `download over`) the run plans again and starts the next, so the refresh goes cell by cell across wants, one
 * area download at a time, each want at most once a run. Its work runs under the download's notification ("Map downloads",
 * [DownloadWorker]: "Updating <name>" and "N MB of today's 1 GB"); no new channel (ADR 0071 §5).
 *
 * - **Not run** with "Only when I tap Update" ([RefreshPlan.REFUSED_OFF]), in direct mode ([RefreshPlan.REFUSED_DIRECT], ADR 0074,
 *   ADR 0060: the public sources' terms), with no source, or while the cache's index or the ledger is not ready (asked again when
 *   it is). Never a Wi-Fi gate (ADR 0023). The phone has no mark of the public instance (ADR 0052) yet, so [RefreshMode.PUBLIC] is
 *   not chosen here.
 * - **What it plans**: area wants held whole (state `done`), not a pack's, an opaque one's, a sky view's kept read, one in parts or
 *   with a raise of detail, nor one whose resumes stopped at the public source's cap (T464's follow-up: it waits for its tap). An
 *   unfinished download is a tap's and the resume check's. The packs' wants (those not switched off) are passed so their coverage
 *   is subtracted (a pack's own update is T443k's step). The focus is the want under the map's centre.
 * - **A day at a time** (the owner): once today's bytes reach the limit the download stops after the cells in flight and the area
 *   stays whole at its versions; the run then waits for the next local day ([TRIGGER_MIDNIGHT] while the app stays open, else the
 *   next opening). [days] gives each area's "Updating over about N days" ([RefreshCount.daysLine]); its Update now is a tap, uncounted.
 * - **Held back**: a cell held back (failing in three runs) is walked once a run ([AreaDownload.AutoWalk.heldBackTried], in memory).
 *
 * `GET /areas/refresh`, `POST /areas/refresh?now=1&clockMs=&limitBytes=` ([AreaRoutes]).
 */
object AutoRefresh {
    /** The next local day while the app stays open. */
    const val TRIGGER_MIDNIGHT = "midnight"

    /** The cache's index or the ledger became ready after an opening found them building. */
    const val TRIGGER_READY = "refresh ready"

    /** The triggers that begin a new automatic run. */
    val NEW_RUN = setOf(ResumeCheck.TRIGGER_START, ResumeCheck.TRIGGER_FOREGROUND, ResumeCheck.TRIGGER_DEBUG, TRIGGER_MIDNIGHT)

    /** The triggers that go on with the run under way (its download ended, the chain's run, the index ready). */
    val GO_ON = setOf(ResumeCheck.TRIGGER_DOWNLOAD_OVER, ResumeCheck.TRIGGER_WORKER, TRIGGER_READY)

    /** One automatic run: the held-back cells it tried, the areas it started (each once), how it ended. */
    class Run(val n: Int, val startedAt: Long, val trigger: String) {
        val heldBackTried: MutableSet<io.github.jasondorjeshort.dystopo.areas.CellKey> = ConcurrentHashMap.newKeySet()
        val started: MutableList<String> = java.util.Collections.synchronizedList(ArrayList())
        @Volatile var endedAt: Long? = null
        @Volatile var outcome: String? = null

        fun json(): Map<String, Any?> = linkedMapOf(
            "run" to n, "startedAt" to startedAt, "trigger" to trigger, "started" to started.toList(), "heldBackTried" to heldBackTried.size,
            "endedAt" to endedAt, "outcome" to outcome,
        )
    }

    private val runs = AtomicInteger()
    @Volatile var run: Run? = null
        private set
    @Volatile var last: Map<String, Any?>? = null
        private set

    /** Per record id, the local days its automatic refresh needs, today counted (2 or more: some of it waits for a later day). */
    @Volatile var days: Map<String, Int> = emptyMap()
        private set
    @Volatile private var askedReady = false

    /** [id]'s download ended whole (Update now, a tap, the run's own): it waits for no later day. */
    fun finished(id: String) {
        if (id in days) days = days - id
    }

    /** The days-left line's areas: those whose refresh waits for a later day, to the days. */
    fun waiting(): Map<String, Int> = days.filterValues { it >= 2 }

    /**
     * One step for the resume check's [triggers] with no other download running: a new run at an opening, the next want of the run
     * under way at a download's end. [mayStart]: the app is on screen or the network is usable ([mayStartHere]). [planOnly] (debug):
     * the plan and its days, nothing started; [asServer] (debug, with [planOnly]) plans as with a server set. [busy]: another
     * download runs or was resumed by this check: an opening's run begins and waits for its end.
     */
    fun step(triggers: List<String>, mayStart: Boolean, planOnly: Boolean = false, asServer: Boolean = false, busy: Boolean = false): Map<String, Any?> {
        val t0 = System.nanoTime()
        val now = RefreshCount.now()
        val fresh = triggers.any { it in NEW_RUN }
        var cur = run?.takeIf { it.endedAt == null }
        if (fresh) cur = Run(runs.incrementAndGet(), now, triggers.first { it in NEW_RUN }).also { run = it }
        else if (cur == null || triggers.none { it in GO_ON }) return linkedMapOf("run" to null, "note" to "no automatic run under way")
        val r = cur!!
        // Another download runs (a tap's, a resume, this run's own): the run waits for its end (`download over`).
        if (busy) return linkedMapOf("run" to r.n, "note" to "waiting for the download under way")
        val out = linkedMapOf<String, Any?>("run" to r.n, "triggers" to triggers)
        fun end(outcome: String, keepRun: Boolean = false): Map<String, Any?> {
            r.outcome = outcome
            if (!keepRun) r.endedAt = now
            out["outcome"] = outcome
            out["ms"] = Math.round((System.nanoTime() - t0) / 1e3) / 1000.0
            last = out
            Log.i(TAG, "automatic refresh: ${out.filterKeys { it != "plan" }}")
            return out
        }
        val service = OnlineService.get(DystopoApp.instance)
        val fetcher = service.fetcher ?: return end("no online source").also { days = emptyMap() }
        val mode = if (fetcher.server == DirectSources.SERVER && !(asServer && planOnly)) RefreshMode.DIRECT else RefreshMode.SERVER
        if (!service.cache.ready || !service.cells.ready) {
            if (!askedReady) {
                askedReady = true
                service.cache.whenReady("auto-refresh") { askedReady = false; ResumeCheck.scheduleRefresh(if (service.cells.ready) 0L else 30_000L, TRIGGER_READY, now) }
            }
            return end("waiting for the map tiles to be counted", keepRun = true)
        }
        // The server's versions not known yet (its first answer still to come, or it is unreachable): every cell would look
        // absent and every fetch fail, so the run waits; asked again in a minute while the app is on screen, else at the next opening.
        val source = fetcher.serverKey
        if (mode == RefreshMode.SERVER && AppSettings.updateAutomatically && fetcher.currentVersions()[source].orEmpty().values.all { it.isEmpty() }) {
            if (Foreground.started && !planOnly) ResumeCheck.scheduleRefresh(VERSIONS_RETRY_MS, TRIGGER_READY, now + VERSIONS_RETRY_MS)
            return end("waiting for the server's versions", keepRun = true)
        }
        val (all, byRecord) = Areas.wantsForRefresh()
        val records = Areas.all().filter { refreshable(it) && it.id !in AreaDownload.queued }
        val recordOf = HashMap<String, Areas.Record>()
        for (rec in records) byRecord[rec.id]?.let { recordOf[it.id] = rec }
        val wants = all.filter { it.id in recordOf || (it.pack != null && !it.flags.off) } // a pack switched off covers nothing
        val limit = RefreshCount.limitBytes()
        val used = RefreshCount.usedToday(now)
        val input = RefreshInput(
            wants = wants,
            union = WantUnion(source, AreaDownload.demLo(fetcher.server)),
            ledger = service.cells.view(),
            held = AreaDownload.storeHeld(fetcher),
            freshness = CellFreshness(fetcher.currentVersions()[source].orEmpty().filterValues { it.isNotEmpty() }),
            focus = focus(recordOf),
            trigger = RefreshTrigger.Open,
            mode = mode,
            allowance = RefreshAllowance(automatic = AppSettings.updateAutomatically, limitBytes = limit, usedTodayBytes = used, localDay = RefreshCount.localDay(now)),
            nowMs = now,
            heldBackTried = r.heldBackTried.toSet(),
        )
        val plan = RefreshPlan.plan(input)
        val perRecord = HashMap<String, Int>()
        for (st in plan.automatic) for (w in st.wantIds) recordOf[w]?.let { rec -> perRecord[rec.id] = maxOf(perRecord[rec.id] ?: 0, st.lastDay + 1) }
        days = perRecord
        out["plan"] = plan.json(maxSteps = 12)
        out["usedTodayBytes"] = used
        out["limitBytes"] = limit
        out["days"] = recordOf.values.filter { it.id in perRecord }.associate { it.name to perRecord[it.id] }
        plan.refused?.let { return end("refused: $it").also { days = emptyMap() } }
        if (plan.automatic.isEmpty()) return end("nothing to refresh")
        val today = plan.automatic.filter { it.firstDay == 0 }
        val next = today.asSequence().flatMap { it.wantIds.asSequence() }.mapNotNull { recordOf[it] }.firstOrNull { it.id !in r.started }
        if (next == null) {
            val tomorrow = RefreshCount.nextMidnight(now)
            if (!planOnly) ResumeCheck.scheduleRefresh(tomorrow - now, TRIGGER_MIDNIGHT, tomorrow)
            return end(if (today.isEmpty()) "the day's limit is reached: goes on the next local day" else "every area with work today was started in this run; the rest goes on the next local day")
        }
        if (planOnly) return end("planned only (debug): ${next.name} first", keepRun = true)
        if (!mayStart) return end("left for the app's opening: the app is in the background without the network", keepRun = true)
        r.started += next.id
        out["started"] = next.id
        out["name"] = next.name
        return try {
            AreaDownload.start(next.area, next.name, next.tripId, trigger = AreaDownload.TRIGGER_REFRESH, auto = AreaDownload.AutoWalk(r.n, plan.order(), r.heldBackTried))
            end("started ${next.name}", keepRun = true)
        } catch (e: IllegalStateException) {
            // a budget refusal or another download: nothing written to the record (the run's next step goes to the next want)
            out["refused"] = e.message
            end("not started: ${e.message}", keepRun = true)
        }
    }

    /** An area record the automatic refresh plans (see the object comment). */
    internal fun refreshable(rec: Areas.Record): Boolean =
        rec.pack == null && rec.opaque == null && rec.state == "done" && rec.raise == null && rec.parts == null && !rec.cancelled &&
            rec.autoResume?.stopped != AutoResume.STOP_CAP && !io.github.jasondorjeshort.dystopo.app.horizon.OnlinePeaks.isPeakRecord(rec)

    /** The wants under the map's centre (T443i's focus tier), by want id; none while the map is not ready. */
    private fun focus(recordOf: Map<String, Areas.Record>): Set<String> {
        val cam = runCatching { DystopoApp.instance.map.camera() }.getOrNull() ?: return emptySet()
        val lat = (cam["lat"] as? Number)?.toDouble() ?: return emptySet()
        val lon = (cam["lon"] as? Number)?.toDouble() ?: return emptySet()
        return recordOf.filterValues { val b = it.area.bounds; lon >= b.minLon && lon <= b.maxLon && lat >= b.minLat && lat <= b.maxLat }.keys
    }

    /** `GET /areas/refresh`: the settings, the day's count, the run under way or the last, the last step and each area's days. */
    fun json(): Map<String, Any?> {
        val names = Areas.all().associate { it.id to it.name }
        return linkedMapOf(
            "keepMapsUpToDate" to AppSettings.KEEP_MAPS_UP_TO_DATE.value, "backgroundUpdatesMb" to AppSettings.BACKGROUND_UPDATES_MB.value,
            "usedTodayBytes" to RefreshCount.usedToday(), "count" to RefreshCount.json(), "run" to run?.json(), "last" to last,
            "days" to days.map { (id, n) -> linkedMapOf("id" to id, "name" to names[id], "days" to n, "line" to if (n >= 2) RefreshCount.daysLine(n) else null) },
            "timerAt" to ResumeCheck.refreshTimerAt.takeIf { it > 0 },
            "job" to AreaDownload.job?.refreshJson(),
        )
    }

    /** How soon a run waiting for the server's versions asks again while the app is on screen. */
    const val VERSIONS_RETRY_MS = 60_000L

    private const val TAG = "DystopoRefresh"
}
// end T443d
