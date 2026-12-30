package io.github.jasondorjeshort.dystopo.app.areas

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.os.Build
import android.util.Log
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequest
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import io.github.jasondorjeshort.dystopo.app.AppSettings
import io.github.jasondorjeshort.dystopo.app.DystopoApp
import io.github.jasondorjeshort.dystopo.app.Foreground
import io.github.jasondorjeshort.dystopo.app.MainActivity
import io.github.jasondorjeshort.dystopo.app.online.OnlineService
import io.github.jasondorjeshort.dystopo.app.routing.AreaRouting
import io.github.jasondorjeshort.dystopo.app.routing.GRAPH_DOWNLOADING
import io.github.jasondorjeshort.dystopo.app.routing.GraphBuild
import io.github.jasondorjeshort.dystopo.app.routing.GraphBuilds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * T156 (ADR 0046): the out-of-process half of the resume idea. One WorkManager unique one-time work ([UNIQUE]) keeps an
 * area download going when the app is in the background or its process is gone; T151's cursor, check and backoff
 * ([ResumeCheck], [AreaDownload]) stay the one resume logic, and this worker only runs them and keeps the process alive.
 *
 * - **The chain.** [handOver] on every start (a tap replaces the work, so a fresh worker runs at once while the app is on
 *   screen; any other start keeps the work there is) and [ensure] from the resume check while a record may resume. The
 *   work has a `CONNECTED` constraint (never `UNMETERED`, ADR 0023): losing the network stops the worker and regaining it
 *   runs it again, so the constraint is the connectivity trigger (no network callback of our own); WorkManager persists
 *   it, so it runs after a process death and a reboot. A user's force-stop cancels it until the next launch, when
 *   T151's start trigger runs the check, which enqueues it again.
 * - **A run** ([doWork]): reads the records (the repair at start), watches a download already running or else runs the
 *   resume check ([ResumeCheck.TRIGGER_WORKER], from the cursor), and goes on watching while downloads follow one another.
 *   It asks for the foreground with the `dataSync` type and the notification (progress, Cancel); when that is refused (a
 *   run started in the background, or Android 15's six hours a day of `dataSync` spent) it goes on as a plain job, which
 *   the system stops after about ten minutes. At the end it appends the next step when a record may still resume
 *   ([chainNext]: after the record's backoff), else the chain ends.
 * - **A stop** (the constraint, the job's time, the foreground service's timeout): with the app in the background the walk
 *   is paused ([AreaDownload.pause]: the cursor saved, the record partial, no failure counted) and WorkManager runs the
 *   stopped work again later; with the app on screen the download goes on in the process. A stop by the app (a tap's
 *   replace) leaves the download alone.
 * - **Cancel** in the notification ([DownloadCancelReceiver]) is the user's cancel ([AreaDownload.cancel], kept in the
 *   record), never resumed.
 *
 * `GET /areas/resume` `chain` is [json]: the work's state, attempts and last stop reason, and this process's runs.
 *
 * T473 (ADR 0071; ADR 0046's amendment; the owner, 2026-12-10: "We want background work, but with some note that it's
 * ongoing."): **the route network is built under this notification.** The last stage of a run builds each held area's graph
 * that is owed ([AreaRouting.owed]: missing, or not current at the area's stamp; not one the user cancelled or the heap guard
 * refused at it), one at a time, on [AreaRouting]'s thread, with the line "Building routes: N of M pieces" ([buildText]), a
 * progress bar and Cancel ([AreaRouting.cancelBuild], the area marked). The hand-overs:
 * - **After a download.** An area that ends `done` with its graph owed is built by the run that watched it, still in the
 *   foreground, under the same notification id, before the next queued download starts ([afterDownload] holds the download's
 *   own follow-up, the queue and the resume check, until the build ends): a download and a build never share the heap.
 * - **A stop** of that run (its `CONNECTED` constraint, a tap's replace, the system) hands the build to the build-only work
 *   ([BUILD_UNIQUE], [askBuild]): its own unique work with no network constraint (the build needs none; the download keeps its
 *   constraint, ADR 0023). Off the screen the build pauses at its next partition meanwhile ([Foreground.blockForWork]).
 * - **The build-only work** ([doWork] with [KEY_BUILD]) asks the foreground; refused (started off the screen, ADR 0046), it
 *   ends with success and no follow-up, so no process is woken again for it; the next opening ([ResumeCheck.TRIGGER_FOREGROUND])
 *   or a route request ([AreaRouting.select]) enqueues it again. While a download's run is active here it ends at once (that
 *   run builds after its downloads).
 * The build never runs without the screen or a notified job (ADR 0071 rules 1 and 3).
 * T559 (issue #39): a graph whose mark is of another format ([AreaRouting.GRAPH_FORMAT]: an upgrade changed the graph version) is
 * owed, so the opening's [askBuild] finds it; before, it answered "nothing owed" and the first route rebuilt the graph unnotified.
 * A pack's graph that is there but not current is owed the same way ([GraphBuilds.owed]: the packs, then the areas) and built by the
 * same stage under the same notification.
 * On API 31 to 33 the build-only work's foreground comes only from an ask made on screen (a background foreground-service start
 * is refused there, and the user-initiated job is API 34+): the opening, a route, the row's Build.
 *
 * T508 (ADR 0046's amendment of 2026-12-15): on API 34+ a start with the app on screen goes to the user-initiated job
 * ([DownloadJobService]) instead ([handOver]); the job runs this worker's body ([runDownloads]) under its own notification
 * ([Host]), so a run the system restarts in the background keeps it. While the job runs or is pending, a run of the chain ends at
 * once (one runner); a refused schedule (`RESULT_FAILURE`) and API 33 and below keep the chain as above.
 */
class DownloadWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    /** T508: the worker's way to show its notification: the foreground with the `dataSync` type; false when the system refuses it. */
    private val host = object : Host {
        override suspend fun show(n: Notification, id: Int, run: Run, what: String): Boolean = try {
            setForeground(foregroundInfoFor(n, id))
            Log.i(TAG, "${run.kind} worker in the foreground ($what)")
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            run.foregroundError = "${e.javaClass.simpleName}: ${e.message}"
            Log.i(TAG, "${run.kind} worker not in the foreground ($what), a plain job: ${run.foregroundError}")
            false
        }

        override fun update(n: Notification, id: Int) = applicationContext.getSystemService(NotificationManager::class.java).notify(id, n)
    }

    override suspend fun doWork(): Result {
        if (inputData.getBoolean(KEY_BUILD, false)) return buildOnly() // T473
        val run = Run(id.toString(), runAttemptCount, System.currentTimeMillis())
        last = run
        runs.incrementAndGet()
        // T508: one runner: while the user-initiated job holds the download (running here, or pending with the system), the chain's
        // run ends at once and appends nothing; the job's end decides what follows ([DownloadJobService]).
        DownloadJobService.heldBy(applicationContext)?.let { held ->
            run.end("the user-initiated job holds the download ($held): this run ends")
            return Result.success()
        }
        active.incrementAndGet()
        var counted = true // T473: out of [active] before a stop hands the build over, so the build-only work does not wait on this run
        Log.i(TAG, "download worker run ${run.work} (attempt ${run.attempt}, app ${if (Foreground.started) "on screen" else "in the background"})")
        try {
            // A step WorkManager runs in the living process (its in-process scheduler) has no JobScheduler job yet, and in the
            // background the process has no network until that job starts (it then holds the job open while this runs).
            var waited = 0L
            while (!networkUsable(applicationContext) && !Foreground.started) {
                if (waited >= NETWORK_WAIT_MS) {
                    run.end("no network for this process after ${waited / 1000} s; retried")
                    return Result.retry()
                }
                delay(NETWORK_POLL_MS)
                waited += NETWORK_POLL_MS
            }
            run.networkWaitMs = waited
            val next = runDownloads(applicationContext, host, run, ResumeCheck.TRIGGER_WORKER)
            if (next != null) followUp(next)
            run.end(if (next != null) "next in ${next / 1000} s" else "chain ends")
            return Result.success()
        } catch (e: CancellationException) {
            // The stop reason is API 31+; before, a stop just after a tap's REPLACE is the app's own (the rest unknown).
            val reason = if (Build.VERSION.SDK_INT >= 31) stopReason
            else if (System.currentTimeMillis() - lastReplaceAt < 10_000) WorkInfo.STOP_REASON_CANCELLED_BY_APP else WorkInfo.STOP_REASON_UNKNOWN
            val pause = pauseOnStop(reason, Foreground.started)
            val paused = pause && AreaDownload.pause(PAUSE_REASON + stopReasonName(reason))
            if (counted) { active.decrementAndGet(); counted = false }
            val handed = handOverBuild(applicationContext, run) // T473: a build under way or owed goes to the build-only work
            run.end("stopped: ${stopReasonName(reason)}${if (paused) ", download paused" else if (pause) "" else ", download left running"}${if (handed) ", build handed to the build-only work" else ""}")
            lastStop = stopReasonName(reason)
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "download worker failed", e)
            run.end("failed: ${e.message ?: e.javaClass.simpleName}")
            return Result.retry()
        } finally {
            Foreground.notifiedWork(run.notifiedName, false) // T379
            if (counted) active.decrementAndGet()
        }
    }

    // T473
    /**
     * T473: the build-only work's run: ends at once while a download's run is active here (it builds after its downloads); else
     * in a process that has had no screen (started by the system for it) ends with success and nothing else; else asks the
     * foreground for the first area owed and, refused off the screen, ends with success and no follow-up (no retry, no chain:
     * nothing wakes a process again for it); else builds every area owed, then runs a download's follow-up it was handed.
     * T508 (the count dip's app half, `docs/findings/2026-12-13-route-build-notification-count-dip.md`): a run that would only skip
     * (every area owed is one another run's stage builds now) posts nothing, and a run that posted its notification cancels it
     * when it ends, so no line of an ended build stays under the id the next build counts up from 0.
     */
    private suspend fun buildOnly(): Result {
        val run = Run(id.toString(), runAttemptCount, System.currentTimeMillis()).apply { kind = "build" }
        lastBuildRun = run
        buildRuns.incrementAndGet()
        try {
            if (active.get() > 0) { run.end("a download's run is active: it builds after its downloads"); return Result.success() }
            // ADR 0071 rule 7: a process the system started for this work (after a kill, a reboot) has had no screen: no build, no
            // notification, no follow-up; the next opening asks again.
            if (!Foreground.screenSeen) {
                run.end("a start without a screen: no build, no follow-up (the next opening or a route asks again)")
                clearStaleForeground(applicationContext)
                return Result.success()
            }
            val app = applicationContext as DystopoApp
            val owed = withContext(Dispatchers.IO) { GraphBuilds.owed(app) }
            if (owed.isEmpty()) { run.end("nothing owed"); takePending(applicationContext, host, run); return Result.success() }
            // T508: the areas another run's stage builds now are skipped by the stage below: with nothing else owed, post nothing
            val first = owed.firstOrNull { o -> !builtElsewhere(o.id, building?.buildId, building?.busy == true) }
            if (first == null) { run.end("another run builds what is owed: nothing posted"); takePending(applicationContext, host, run); return Result.success() }
            run.foreground = tryForegroundBuild(applicationContext, host, first, run)
            if (run.foreground != true && !Foreground.started) {
                run.end("refused the foreground off the screen: no build, no follow-up (the next opening or a route asks again)")
                return Result.success()
            }
            buildActive.incrementAndGet()
            try {
                buildStage(applicationContext, host, run, null)
            } finally {
                buildActive.decrementAndGet()
            }
            takePending(applicationContext, host, run)
            run.end("builds done")
            return Result.success()
        } catch (e: CancellationException) {
            val reason = if (Build.VERSION.SDK_INT >= 31) stopReasonName(stopReason) else "unknown"
            run.end("stopped: $reason (the build pauses off the screen; its staging is kept)")
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "build worker failed", e)
            run.end("failed: ${e.message ?: e.javaClass.simpleName} (no retry)")
            return Result.success()
        } finally {
            Foreground.notifiedWork(run.notifiedName, false)
            if (run.foreground == true) runCatching { applicationContext.getSystemService(NotificationManager::class.java).cancel(BUILD_NOTIFICATION_ID) } // T508
        }
    }
    // end T473

    /** What one run did, for [json] and the log. */
    class Run(val work: String, val attempt: Int, val startedAt: Long) {
        @Volatile var foreground: Boolean? = null
        @Volatile var foregroundError: String? = null
        @Volatile var check: String? = null
        @Volatile var networkWaitMs: Long? = null
        val watched: MutableList<String> = java.util.Collections.synchronizedList(ArrayList())
        /** T473: `download` or `build` (the build-only work); T508: `job` (the user-initiated job, [DownloadJobService]). */
        @Volatile var kind = "download"
        /** T379: this run's name among the notified jobs ([Foreground.notifiedWork]); per run, so a replaced run's end does not end its successor's. */
        val notifiedName: String get() = "area download ${work.take(8)}"
        /** T473: the run's notification: the download's id (a download's run goes on into its build under it), the build-only work's own. */
        val notificationId: Int get() = if (kind == "build") BUILD_NOTIFICATION_ID else NOTIFICATION_ID
        /** T473: each graph this run's build stage took up, and how it ended. */
        val builds: MutableList<String> = java.util.Collections.synchronizedList(ArrayList())
        @Volatile var endedAt = 0L
        @Volatile var outcome: String? = null

        fun end(what: String) {
            endedAt = System.currentTimeMillis()
            outcome = what
            Log.i(TAG, "$kind worker run $work: $what (${endedAt - startedAt} ms, watched ${watched.toList()}, builds ${builds.toList()}, foreground $foreground)")
        }

        fun json(): Map<String, Any?> = linkedMapOf(
            "work" to work, "attempt" to attempt, "startedAt" to startedAt, "endedAt" to endedAt.takeIf { it != 0L }, "foreground" to foreground,
            "foregroundError" to foregroundError, "networkWaitMs" to networkWaitMs, "check" to check, "watched" to watched.toList(), "outcome" to outcome,
            "kind" to kind, "builds" to builds.toList(), // T473
        )
    }

    /** T508: how a run shows its notification: the worker's foreground ([setForeground]) or the job's ([DownloadJobService]). */
    interface Host {
        /** Shows [n] under [id] as [run]'s notification ([what] for the log); false when the system refuses it. */
        suspend fun show(n: Notification, id: Int, run: Run, what: String): Boolean

        /** Updates the notification shown (the count): the worker posts it again; the job passes it to the system, so it stays the job's. */
        fun update(n: Notification, id: Int)
    }

    companion object {
        /** The unique work's name. */
        const val UNIQUE = "area-download"
        const val TAG = "DystopoResume"
        internal const val CHANNEL = "area-downloads" // T572b: the mover's notification too
        private const val NOTIFICATION_ID = 156
        private const val WATCH_MS = 2_000L
        private const val PLAN_MS = 250L
        const val PAUSE_REASON = "paused by the system: "

        private val runs = AtomicInteger()
        private val active = AtomicInteger()

        /** T156: a worker runs in this process now. */
        val running: Boolean get() = active.get() > 0

        private const val NETWORK_POLL_MS = 5_000L
        private const val NETWORK_WAIT_MS = 9 * 60_000L

        /**
         * T156: whether this process may use the network now: a default network that is not blocked for the app
         * (`getActiveNetwork` answers null for a blocked one: a cached app's in the background on Android 15).
         */
        fun networkUsable(context: Context = app): Boolean = runCatching {
            val cm = context.getSystemService(android.net.ConnectivityManager::class.java)
            cm.activeNetwork?.let { cm.getNetworkCapabilities(it)?.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET) } == true
        }.getOrDefault(false)
        private val cancels = AtomicInteger()
        @Volatile private var last: Run? = null
        @Volatile private var lastStop: String? = null
        @Volatile private var lastReplaceAt = 0L

        private val app: Context get() = DystopoApp.instance

        /** T156: hands a started download to the chain ([handOverPolicy]); [current]: its name and estimated bytes. */
        fun handOver(context: Context, trigger: String, current: Pair<String, Long>) {
            // T508: on API 34+ a start with the app on screen runs as the user-initiated job (or joins the job running here); the
            // chain then ends at once (one runner). Refused (RESULT_FAILURE), or below API 34, the chain runs it as before.
            if (DownloadJobService.handOver(context, current)) {
                runCatching { WorkManager.getInstance(context).cancelUniqueWork(UNIQUE) }
                return
            }
            val policy = handOverPolicy(trigger, Foreground.started) // T443d
            if (policy == ExistingWorkPolicy.REPLACE) lastReplaceAt = System.currentTimeMillis()
            WorkManager.getInstance(context).enqueueUniqueWork(UNIQUE, policy, request(0L))
        }

        /** T156: keeps the chain enqueued (KEEP: nothing when it is), its run after [delayMs]. */
        fun ensure(delayMs: Long) {
            WorkManager.getInstance(app).enqueueUniqueWork(UNIQUE, ExistingWorkPolicy.KEEP, request(delayMs))
        }

        /** The chain's next step, after the running one ends (APPEND_OR_REPLACE: a child of the running work). */
        private fun followUp(delayMs: Long) {
            WorkManager.getInstance(app).enqueueUniqueWork(UNIQUE, ExistingWorkPolicy.APPEND_OR_REPLACE, request(delayMs))
        }

        private fun request(delayMs: Long): OneTimeWorkRequest =
            OneTimeWorkRequest.Builder(DownloadWorker::class.java)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()) // ADR 0023: never UNMETERED
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, BACKOFF_MS, TimeUnit.MILLISECONDS)
                .setInitialDelay(delayMs, TimeUnit.MILLISECONDS)
                .addTag(UNIQUE)
                .build()

        /** The notification's Cancel ([DownloadCancelReceiver]): the user's cancel of [id], kept in the record. */
        fun cancelFromNotification(id: String?) {
            cancels.incrementAndGet()
            if (AreaDownload.cancel(id)) return
            // Neither at work nor waiting for its turn (paused between runs): the record keeps the cancel, so no trigger resumes it.
            if (id != null && Areas.get(id)?.let(::unfinished) == true) AreaLoop.cancelIdle(id)
        }

        /** `GET /areas/resume` `chain`: the unique work's state and this process's runs. */
        fun json(): Map<String, Any?> {
            val infos = WorkManager.getInstance(app).getWorkInfosForUniqueWork(UNIQUE).get(2, TimeUnit.SECONDS)
            return linkedMapOf(
                "name" to UNIQUE,
                "enqueued" to infos.any { it.state == WorkInfo.State.ENQUEUED || it.state == WorkInfo.State.BLOCKED },
                "running" to infos.any { it.state == WorkInfo.State.RUNNING },
                "work" to infos.map { w ->
                    linkedMapOf(
                        "id" to w.id.toString(), "state" to w.state.name, "attempts" to w.runAttemptCount, "stopReason" to stopReasonName(w.stopReason),
                        "nextAt" to w.nextScheduleTimeMillis.takeIf { it != Long.MAX_VALUE }, "initialDelayMs" to w.initialDelayMillis,
                        "network" to w.constraints.requiredNetworkType.name,
                    )
                },
                "runs" to runs.get(), "runningHere" to running, "networkUsable" to networkUsable(), "last" to last?.json(), "lastStop" to lastStop, "notificationCancels" to cancels.get(),
                "refusals" to refusals(), // T443b
                "build" to buildJson(), // T473
            )
        }

        // T443b (the owner, 2026-12-05: "On next open"; finding 2026-11-27)
        /** T443b: Android refused the foreground to the chain's run of [id]'s download at [at]: kept in its record ([AutoResume.foregroundRefusedAt]). */
        fun markRefused(id: String, at: Long) {
            Areas.update(id) { r -> r.copy(autoResume = (r.autoResume ?: AutoResume()).copy(foregroundRefusedAt = at)) }
        }

        /** T443b: a run of [id]'s download got the foreground, or its walk goes on with the screen on: the refusal goes (no write when none). */
        fun clearRefusal(id: String) {
            if (Areas.get(id)?.autoResume?.foregroundRefusedAt == null) return
            Areas.update(id) { r -> r.autoResume?.takeIf { it.foregroundRefusedAt != null }?.let { r.copy(autoResume = it.copy(foregroundRefusedAt = null)) } ?: r }
        }

        /** T443b: `GET /areas/resume` `chain.refusals`: each record whose download waits for the app to be opened (`runs` stays the count). */
        fun refusals(): List<Map<String, Any?>> = Areas.all().mapNotNull { r ->
            r.autoResume?.foregroundRefusedAt?.let { linkedMapOf("id" to r.id, "name" to r.name, "state" to r.state, "refusedAt" to it, "error" to last?.foregroundError) }
        }
        // end T443b

        private fun foregroundInfoFor(n: Notification, id: Int): ForegroundInfo =
            if (Build.VERSION.SDK_INT >= 29) ForegroundInfo(id, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC) else ForegroundInfo(id, n)

        /**
         * T473 (ADR 0071 rule 7): after the process is killed under a run's foreground, the system restarts WorkManager's foreground
         * service with its last start intent, which posts that run's first notification again ("Building routes") for a work that
         * has already ended in the new process. In a process with no screen and no run of ours, that service is stopped (its
         * notification goes); checked a few times over ten minutes (from the process's start and the build-only run's end), since the
         * restart comes seconds to minutes after the kill. Nothing is done once the screen has been seen or while a run of ours works.
         */
        fun clearStaleForeground(context: Context) {
            val h = android.os.Handler(android.os.Looper.getMainLooper())
            for (ms in STALE_CHECKS_MS) h.postDelayed({ runCatching { stopStaleForeground(context) }.onFailure { Log.w(TAG, "stale foreground", it) } }, ms)
        }

        /** T473: when [clearStaleForeground] looks, from the process's start or the build-only run's end (the system's restart of the service comes seconds to minutes after a kill). */
        private val STALE_CHECKS_MS = longArrayOf(2_000, 10_000, 30_000, 60_000, 120_000, 180_000, 240_000, 300_000, 420_000, 600_000)

        @android.annotation.SuppressLint("RestrictedApi")
        private fun stopStaleForeground(context: Context) {
            if (Foreground.screenSeen || active.get() > 0 || buildActive.get() > 0) return
            val nm = context.getSystemService(NotificationManager::class.java)
            if (nm.activeNotifications.none { it.id == NOTIFICATION_ID || it.id == BUILD_NOTIFICATION_ID || it.id == io.github.jasondorjeshort.dystopo.app.blocks.BlockMoveWorker.NOTIFICATION_ID || it.id == io.github.jasondorjeshort.dystopo.app.blocks.PackMigrationWorker.NOTIFICATION_ID }) return
            context.startService(androidx.work.impl.foreground.SystemForegroundDispatcher.createStopForegroundIntent(context))
            Log.i(TAG, "a start without a screen: an ended run's notification posted again by the restarted foreground service; stopped")
        }

        /** T473: build-only runs building now in this process. */
        private val buildActive = AtomicInteger()

        /** T473: the build-only work's notification id (a download's run builds under [NOTIFICATION_ID]). */
        private const val BUILD_NOTIFICATION_ID = 157

        // T473
        /** T473: the build-only work's unique name (no network constraint; ADR 0046's amendment). */
        const val BUILD_UNIQUE = "area-graph-build"
        /** T473: the input key that makes a run the build-only work's. */
        const val KEY_BUILD = "build"

        private val buildRuns = AtomicInteger()
        @Volatile private var lastBuildRun: Run? = null
        /** T473: the build the stage watches now (T559: an area's or a pack's). */
        @Volatile private var building: GraphBuild? = null
        /** T473: an area a download just finished whose build the run watching it takes up before [pendingNext] ([afterDownload]). */
        @Volatile private var pendingBuild: String? = null
        @Volatile private var pendingNext: (() -> Unit)? = null
        @Volatile private var lastAsk: String? = null

        /**
         * T473: a download of [id] ended ([done]: whole); [next] is its follow-up (the queued start, the resume check). With a download's
         * run active here and [id]'s graph owed, that run builds it first and then runs [next]; otherwise [next] runs now and a graph
         * owed is asked of the build-only work ([askBuild]).
         */
        fun afterDownload(id: String, done: Boolean, next: () -> Unit) {
            val owed = done && runCatching { AreaRouting.owes(app as DystopoApp, id) }.getOrDefault(false)
            if (owed && active.get() > 0) {
                pendingNext = next
                pendingBuild = id
                return
            }
            next()
            if (owed) runCatching { askBuild("download of $id over") }
        }

        private fun runPendingNext() {
            val n = pendingNext ?: return
            pendingNext = null
            runCatching { n() }.onFailure { Log.w(TAG, "a download's follow-up after its build", it) }
        }

        /**
         * T473: keeps the build-only work enqueued (KEEP: nothing when it waits; one more after a run under way) when a graph is owed: an opening, a route request,
         * a stop of the download's run. Returns what it did.
         */
        fun askBuild(why: String): String {
            val owed = GraphBuilds.owed(app as DystopoApp)
            if (owed.isEmpty()) return "nothing owed".also { lastAsk = "$why: $it" }
            // T617: where each may be owed only because its area was counted anew, they are looked at before a notification is shown.
            val looks = AreaRouting.marks.due().map { it.id }
            if (owed.all { it.id in looks } && AreaRouting.marks.run { askBuild(why) }) return "looks first at ${owed.joinToString { it.name }}".also { lastAsk = "$why: $it" }
            // A run under way may have passed this area already (dropped and asked again): one more run goes after it.
            val running = runCatching { WorkManager.getInstance(app).getWorkInfosForUniqueWork(BUILD_UNIQUE).get(2, TimeUnit.SECONDS) }.getOrDefault(emptyList()).any { it.state == WorkInfo.State.RUNNING }
            WorkManager.getInstance(app).enqueueUniqueWork(BUILD_UNIQUE, if (running) ExistingWorkPolicy.APPEND_OR_REPLACE else ExistingWorkPolicy.KEEP, buildRequest())
            return "asked for ${owed.joinToString { it.name }}".also { lastAsk = "$why: $it"; Log.i(TAG, "build-only work $lastAsk") }
        }

        /** T473: the build-only work: no constraint (the build needs no network), no backoff to wait out. */
        private fun buildRequest(): OneTimeWorkRequest =
            OneTimeWorkRequest.Builder(DownloadWorker::class.java)
                .setInputData(androidx.work.Data.Builder().putBoolean(KEY_BUILD, true).build())
                .addTag(BUILD_UNIQUE)
                .build()

        /** T473: the row's Build: the cancel mark goes and the build-only work is asked (on screen: it gets the notification). */
        fun buildFromRow(r: Areas.Record): Map<String, Any?> {
            AreaRouting.clearCancel(app as DystopoApp, r)
            return linkedMapOf("area" to r.id, "build" to askBuild("the row's Build"))
        }

        /** T473: the build's Cancel in the notification ([DownloadCancelReceiver] with [DownloadCancelReceiver.KIND_BUILD]). */
        fun cancelBuildFromNotification(id: String?) {
            cancels.incrementAndGet()
            if (id != null) GraphBuilds.cancel(app as DystopoApp, id)
        }

        /** T473: `GET /areas/resume` `chain.build`: the build-only work's state, this process's build runs, the stage. */
        private fun buildJson(): Map<String, Any?> {
            val infos = runCatching { WorkManager.getInstance(app).getWorkInfosForUniqueWork(BUILD_UNIQUE).get(2, TimeUnit.SECONDS) }.getOrDefault(emptyList())
            return linkedMapOf(
                "name" to BUILD_UNIQUE,
                "enqueued" to infos.any { it.state == WorkInfo.State.ENQUEUED || it.state == WorkInfo.State.BLOCKED },
                "running" to infos.any { it.state == WorkInfo.State.RUNNING },
                "work" to infos.map { w -> linkedMapOf("id" to w.id.toString(), "state" to w.state.name, "attempts" to w.runAttemptCount, "stopReason" to stopReasonName(w.stopReason), "network" to w.constraints.requiredNetworkType.name) },
                "runs" to buildRuns.get(), "last" to lastBuildRun?.json(), "lastAsk" to lastAsk,
                "building" to building?.let { linkedMapOf("area" to it.buildId, "done" to it.done, "of" to it.total, "status" to it.status) },
                "pendingBuild" to pendingBuild,
            )
        }

        /** T473: the build's notification: the area's name, "Building routes: N of M pieces" with a progress bar, Cancel. */
        private fun notificationBuild(context: Context, b: GraphBuild): Notification = notificationBuild(context, b.buildId, b.buildName, b.done, b.total, b.status)

        private fun notificationBuild(context: Context, id: String, name: String, done: Int, total: Int, status: String? = null): Notification {
            val nm = context.getSystemService(NotificationManager::class.java)
            if (nm.getNotificationChannel(CHANNEL) == null) nm.createNotificationChannel(NotificationChannel(CHANNEL, CHANNEL_NAME, NotificationManager.IMPORTANCE_LOW))
            val open = PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE)
            val cancel = PendingIntent.getBroadcast(
                context, 2, Intent(context, DownloadCancelReceiver::class.java).putExtra(DownloadCancelReceiver.EXTRA_ID, id).putExtra(DownloadCancelReceiver.EXTRA_KIND, DownloadCancelReceiver.KIND_BUILD),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            val b = Notification.Builder(context, CHANNEL)
                .setSmallIcon(android.R.drawable.stat_notify_sync)
                .setContentTitle(name)
                .setContentText(if (status == "downloading") GRAPH_DOWNLOADING else buildText(done, total)) // T559: a pack's graph from the server (T189)
                .setProgress(total.coerceAtLeast(0), done.coerceIn(0, total.coerceAtLeast(0)), total <= 0)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setContentIntent(open)
                .addAction(Notification.Action.Builder(Icon.createWithResource(context, android.R.drawable.ic_menu_close_clear_cancel), CANCEL_LABEL, cancel).build())
            if (Build.VERSION.SDK_INT >= 31) b.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
            return b.build()
        }
        // end T473

        private fun notification(context: Context, j: AreaDownload.Job): Notification {
            val planned = j.planned.get()
            val done = j.done.get()
            return downloadNotification(
                context, j.id, if (j.auto) refreshTitle(j.name) else notificationTitle(j.name), // T443d: an automatic refresh's own title
                notificationText(planned, done) + (if (j.auto) " · " + RefreshCount.notificationLine(RefreshCount.usedToday(), RefreshCount.limitBytes()) else ""),
                planned, done,
            )
        }

        /** The download's notification: [title], [text] with a progress bar, Cancel (of [id]: the download running now when null). */
        private fun downloadNotification(context: Context, id: String?, title: String, text: String, planned: Int, done: Int): Notification {
            val nm = context.getSystemService(NotificationManager::class.java)
            if (nm.getNotificationChannel(CHANNEL) == null) nm.createNotificationChannel(NotificationChannel(CHANNEL, CHANNEL_NAME, NotificationManager.IMPORTANCE_LOW))
            val open = PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE)
            val cancel = PendingIntent.getBroadcast(
                context, 1, Intent(context, DownloadCancelReceiver::class.java).putExtra(DownloadCancelReceiver.EXTRA_ID, id),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            val b = Notification.Builder(context, CHANNEL)
                .setSmallIcon(android.R.drawable.stat_sys_download)
                .setContentTitle(title)
                .setContentText(text)
                .setProgress(planned.coerceAtLeast(0), done.coerceIn(0, planned.coerceAtLeast(0)), planned <= 0)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setContentIntent(open)
                .addAction(Notification.Action.Builder(Icon.createWithResource(context, android.R.drawable.ic_menu_close_clear_cancel), CANCEL_LABEL, cancel).build())
            if (Build.VERSION.SDK_INT >= 31) b.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
            return b.build()
        }

        // T508: the run's body, shared by the chain's worker and the user-initiated job ([DownloadJobService])
        /**
         * T156, T473, T508: a run's body: reads the records (the repair at start), runs the resume check with [trigger] unless a
         * download runs already, watches the downloads while they follow one another under [run]'s notification ([Host.show]: the
         * worker's foreground, or the job's notification), builds what a finished download left owed, then (in a process that has
         * had a screen, or under the job's notification) the held areas' graphs still owed. Returns [chainNext]'s delay: null when
         * nothing may resume.
         */
        internal suspend fun runDownloads(ctx: Context, host: Host, run: Run, trigger: String): Long? {
            withContext(Dispatchers.IO) {
                OnlineService.get(ctx.applicationContext as DystopoApp) // reads the records: the repair at start, T151's start trigger
                ResumeCheck.settle()
                run.check = ResumeCheck.runNow(trigger).let { "${it["started"] ?: "nothing started"}; ${it["note"] ?: ""}".trim(' ', ';') }
            }
            while (true) {
                // T473: the area just finished builds its routes before the next download starts (the run's own follow-up after it)
                if (takePending(ctx, host, run)) { withContext(Dispatchers.IO) { ResumeCheck.settle() }; continue }
                val j = AreaDownload.job?.takeIf { it.running }
                if (j == null) {
                    if (!AreaLoop.busy) break
                    delay(PLAN_MS) // T573a: the loop looks for what is next
                    continue
                }
                if (run.foreground == null) {
                    run.foreground = host.show(notification(ctx, j), NOTIFICATION_ID, run, "the download of ${j.name}")
                    // T443b: the refusal kept per area (the row says the download continues when Dystopo is open), or cleared once granted
                    if (run.foreground == true) clearRefusal(j.id) else markRefused(j.id, System.currentTimeMillis())
                    // T379 (ADR 0071): under the notification the tile index's walk may run (a download's plan waits for it).
                    if (run.foreground == true) Foreground.notifiedWork(run.notifiedName, true)
                }
                run.watched += j.id
                while (!j.handedOn) {
                    if (run.foreground == true) runCatching { host.update(notification(ctx, j), NOTIFICATION_ID) }
                    delay(WATCH_MS)
                }
                if (pendingBuild == null) withContext(Dispatchers.IO) { ResumeCheck.settle() } // the download-over check: the next area may have started
            }
            // T473: the held areas' graphs still owed, last; never in a process started without a screen (ADR 0071 rule 7), unless under
            // the job's notification (T508: rule 1, the work runs under a notification that names it)
            if (Foreground.screenSeen || (run.kind == KIND_JOB && run.foreground == true)) buildStage(ctx, host, run, null)
            return withContext(Dispatchers.IO) { chainNext(Areas.all(), System.currentTimeMillis(), AppSettings.pinnedCacheMb, waiting = AreaLoop.waiting.isNotEmpty(), opensAt = AreaLoop.opensAt) }
        }

        /** T508: [Run.kind] of the user-initiated job's runs. */
        const val KIND_JOB = "job"

        /** T156, T508: a run joins [active] (a download's run is active here: the build-only work ends at once, [afterDownload] hands it the build). */
        internal fun runStarted() { active.incrementAndGet() }
        internal fun runEnded() { active.decrementAndGet() }

        /**
         * T473: the build stage: each area owed ([AreaRouting.owed]; only [only] when given) built on [AreaRouting]'s thread while this
         * run watches it under the notification ("Building routes: N of M pieces"). Without the foreground it builds only while the app
         * is on screen; off the screen with no notification it leaves the rest owed (ADR 0071). One area at a time.
         */
        private suspend fun buildStage(ctx: Context, host: Host, run: Run, only: String?) {
            val app = ctx.applicationContext as DystopoApp
            val tried = HashMap<String, GraphBuild>() // each area's state this stage watched: a new one (the graph dropped, asked again) is built again
            while (true) {
                val r = withContext(Dispatchers.IO) {
                    GraphBuilds.owed(app).firstOrNull { r ->
                        val now = r.now()
                        // not one another run's stage watches already (one notification per build), nor one this stage watched to its end
                        (only == null || r.id == only) && (now == null || now !== building) && tried[r.id].let { t -> t == null || t !== now }
                    }
                } ?: return
                if (run.foreground != true) {
                    run.foreground = tryForegroundBuild(ctx, host, r, run)
                }
                if (run.foreground == true) Foreground.notifiedWork(run.notifiedName, true)
                else if (!Foreground.started) { run.builds += "${r.name}: left for the screen (no notification)"; return }
                GraphBuilds.watched = r.id
                try {
                    val st = withContext(Dispatchers.IO) { r.start() }
                    tried[r.id] = st
                    building = st
                    Log.i(TAG, "build stage: routes for ${r.name} (${r.why}), ${st.status}")
                    while (st.busy) {
                        if (run.foreground == true) runCatching { host.update(notificationBuild(ctx, st), run.notificationId) }
                        if (!Foreground.workAllowed) { run.builds += "${r.name}: paused off the screen at ${st.done} of ${st.total}"; return }
                        delay(WATCH_MS)
                    }
                    if (run.foreground == true) runCatching { host.update(notificationBuild(ctx, st), run.notificationId) } // the last count ("12 of 12 pieces")
                    run.builds += "${r.name}: ${AreaRouting.buildWord(st)} (${st.done} of ${st.total})"
                } finally {
                    if (building?.buildId == r.id) building = null
                    if (GraphBuilds.watched == r.id) GraphBuilds.watched = null
                }
            }
        }

        /** T473: a download's end left its area's build to this run ([afterDownload]): built, then the download's follow-up. True when there was one. */
        private suspend fun takePending(ctx: Context, host: Host, run: Run): Boolean {
            val id = pendingBuild ?: return false
            pendingBuild = null
            try {
                // another run's stage already watches this area's build: it finishes there before the next download starts (one at a time)
                while (building?.let { it.buildId == id && it.busy } == true) delay(WATCH_MS)
                buildStage(ctx, host, run, id)
            } finally {
                runPendingNext()
            }
            return true
        }

        /** T473: a stop of the run: a build under way or owed goes to the build-only work, and the download's follow-up runs. */
        internal fun handOverBuild(ctx: Context, run: Run): Boolean {
            pendingBuild = null
            runPendingNext()
            val handed = building != null || runCatching { GraphBuilds.owed(ctx.applicationContext as DystopoApp).isNotEmpty() }.getOrDefault(false)
            if (handed) runCatching { askBuild("stop of ${run.work.take(8)}") }
            return handed
        }

        /** T473: the notification for the build of [r] (the build's notification) through [host]; false when refused. */
        private suspend fun tryForegroundBuild(ctx: Context, host: Host, r: GraphBuilds.Owing, run: Run): Boolean {
            val st = r.now()
            return host.show(notificationBuild(ctx, r.id, r.name, st?.done ?: 0, st?.total ?: 0, st?.status), run.notificationId, run, "the routes of ${r.name}")
        }

        /**
         * T508: the first notification of a run that has no download to show yet (the job's start, before the records are read): the
         * area's name when the job knows it, "Getting the tile list". Shown within the job's ten seconds, before any heavy work.
         */
        fun startNotification(context: Context, name: String?): Notification =
            AreaDownload.job?.takeIf { it.running }?.let { notification(context, it) }
                ?: downloadNotification(context, null, name?.let(::notificationTitle) ?: CHANNEL_NAME, notificationText(0, 0), 0, 0)
        // end T508

        /** WorkManager's backoff after a run that failed outright ([Result.retry]); T151's backoff spaces the chain's steps. */
        const val BACKOFF_MS = 30_000L
    }
}

/** T156: the notification's Cancel: the user's cancel of the area download it names ([DownloadWorker.cancelFromNotification]). */
class DownloadCancelReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getStringExtra(EXTRA_ID)
        val build = intent.getStringExtra(EXTRA_KIND) == KIND_BUILD // T473
        val pending = goAsync()
        Thread({
            try {
                if (build) DownloadWorker.cancelBuildFromNotification(id) else DownloadWorker.cancelFromNotification(id)
            } finally {
                pending.finish()
            }
        }, "download-cancel").start()
    }

    companion object {
        const val EXTRA_ID = "area"
        /** T473: `build` for the route build's Cancel. */
        const val EXTRA_KIND = "kind"
        const val KIND_BUILD = "build"
    }
}

/** T156: the notification channel's name (Settings › Notifications). */
internal const val CHANNEL_NAME = "Map downloads"

/** T156: the notification's action. */
internal const val CANCEL_LABEL = "Cancel"

/** T156: the card's line after the system paused the download in the background (the chain goes on from the cursor). */
internal const val RESUME_PAUSED = "The download paused in the background."

/** T156: the notification's title. Pure, tested. */
internal fun notificationTitle(name: String): String = "Downloading $name"

/** T443d: the notification's title while the opening's automatic refresh updates [name] (its text adds the day's count). Pure, tested. */
internal fun refreshTitle(name: String): String = "Updating $name"

/** T473 (ADR 0031, listed for the owner): the build's notification line, "Building routes: 3 of 12 pieces", or "Building routes" before the count. Pure, tested. */
internal fun buildText(done: Int, total: Int): String =
    if (total <= 0) "Building routes" else String.format(java.util.Locale.US, "Building routes: %,d of %,d pieces", done.coerceIn(0, total), total)

/** T156: the notification's text, "1,234 of 5,678 tiles", or "Getting the tile list" before the manifest. Pure, tested. */
internal fun notificationText(planned: Int, done: Int): String =
    if (planned <= 0) "Getting the tile list" else String.format(java.util.Locale.US, "%,d of %,d tiles", done.coerceIn(0, planned), planned)

/**
 * T156: the hand-over of a started download: a tap ([AreaDownload.TRIGGER_USER]) replaces the chain, so a fresh worker runs
 * now (not after a backoff the chain was waiting out) and shows the notification while the app is on screen; any other
 * start (the resume check, the worker's own) keeps the chain there is. Pure, tested.
 */
internal fun handOverPolicy(trigger: String, appOnScreen: Boolean = false): ExistingWorkPolicy =
    if (trigger == AreaDownload.TRIGGER_USER || (trigger == AreaDownload.TRIGGER_REFRESH && appOnScreen)) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP // T443d: the opening's refresh on screen shows its notification at once

/**
 * T156: whether a check may start a download in this process: while the app is on screen, or while the process has the
 * network ([DownloadWorker.networkUsable]). In the background Android 15 blocks a cached app's network outside a job
 * (`dumpsys netpolicy`: `blocked=APP_BACKGROUND`), and WorkManager's in-process scheduler runs a due step without one, so
 * a download started then failed every tile in three seconds on the emulator; the chain's step, once JobScheduler's job
 * gives the process the network, starts it instead. Pure, tested.
 */
internal fun mayStartHere(appOnScreen: Boolean, networkUsable: Boolean): Boolean = appOnScreen || networkUsable

/** T156: the reasons a check names for an unfinished record that may still resume. */
private val RESUMABLE = setOf("ready", "backoff", "ending", "running")

/**
 * T156: after a check that started nothing, the delay of the chain to keep ([DownloadWorker.ensure]): none (null) when no
 * record may resume, at once when one is ready or running (the worker then watches it), else at the earliest backoff's end.
 * Pure, tested.
 */
internal fun chainDelay(d: ResumeDecision, now: Long): Long? {
    val whys = d.unfinished.map { it["why"] }
    if (whys.none { it in RESUMABLE }) return null
    if (whys.any { it != "backoff" && it in RESUMABLE }) return 0L
    return ((d.nextAt ?: now) - now).coerceAtLeast(0L)
}

/** T573a: the same for the loop: a tap that waits ([waiting]) keeps the chain too, and while the back-off is shut its step comes when that opens ([opensAt]). Pure, tested. */
internal fun loopDelay(records: List<Areas.Record>, now: Long, budgetMb: Long, waiting: Boolean, opensAt: Long?): Long? {
    val delay = chainDelay(decide(records, live = null, now = now, budgetMb = budgetMb, userPresent = false), now)
    if (delay == null && !waiting) return null
    return maxOf(if (waiting) 0L else delay!!, opensAt?.let { it - now } ?: 0L)
}

/**
 * T156: the chain's next step after a run, its delay in ms, or null when it ends (nothing unfinished, or only cancelled,
 * stopped or refused records: [decide]'s reasons). A record in its backoff gets a step at the backoff's end (at least
 * [MIN_STEP_MS]); a record still ready after the run (its check started nothing: no source, say) gets one after
 * [READY_AGAIN_MS], so a run never loops at once. The step's `CONNECTED` constraint adds the wait for the network. Pure, tested.
 *
 * T573a: so does a tap that waits ([waiting]), whatever its area's record says; and while the loop's back-off is shut the step comes when it
 * opens ([opensAt]).
 */
internal fun chainNext(records: List<Areas.Record>, now: Long, budgetMb: Long, waiting: Boolean = false, opensAt: Long? = null): Long? {
    val d = decide(records, live = null, now = now, budgetMb = budgetMb, userPresent = false)
    val whys = d.unfinished.map { it["why"] }
    if (!waiting && whys.none { it in RESUMABLE }) return null
    if (opensAt != null && opensAt > now) return (opensAt - now).coerceAtLeast(MIN_STEP_MS)
    if (waiting || whys.any { it == "ready" || it == "ending" }) return READY_AGAIN_MS
    return ((d.nextAt ?: now) - now).coerceAtLeast(MIN_STEP_MS)
}

/** T156: the shortest wait before the chain's next step. */
internal const val MIN_STEP_MS = 30_000L

/** T156: the wait before trying again a record the run's check left ready (ResumeCheck's third backoff, 10 min). */
internal val READY_AGAIN_MS = ResumeCheck.BACKOFF_MS[2]

/**
 * T156: whether a stop of the worker pauses the download: not a stop by the app (a tap replacing the chain), and not while
 * the app is on screen (the process is not at risk then, and a lost network stalls the walk by itself). Pure, tested.
 */
internal fun pauseOnStop(stopReason: Int, appOnScreen: Boolean): Boolean = stopReason != WorkInfo.STOP_REASON_CANCELLED_BY_APP && !appOnScreen

/** T156: a stop reason's name for the JSON and the log. Pure, tested. */
internal fun stopReasonName(reason: Int): String = when (reason) {
    WorkInfo.STOP_REASON_NOT_STOPPED -> "not stopped"
    WorkInfo.STOP_REASON_CANCELLED_BY_APP -> "cancelled by the app"
    WorkInfo.STOP_REASON_PREEMPT -> "preempted"
    WorkInfo.STOP_REASON_TIMEOUT -> "timeout"
    WorkInfo.STOP_REASON_DEVICE_STATE -> "device state"
    WorkInfo.STOP_REASON_CONSTRAINT_CONNECTIVITY -> "connectivity"
    WorkInfo.STOP_REASON_QUOTA -> "quota"
    WorkInfo.STOP_REASON_BACKGROUND_RESTRICTION -> "background restriction"
    WorkInfo.STOP_REASON_APP_STANDBY -> "app standby"
    WorkInfo.STOP_REASON_USER -> "user"
    WorkInfo.STOP_REASON_SYSTEM_PROCESSING -> "system processing"
    WorkInfo.STOP_REASON_ESTIMATED_APP_LAUNCH_TIME_CHANGED -> "estimated launch time changed"
    WorkInfo.STOP_REASON_FOREGROUND_SERVICE_TIMEOUT -> "foreground service timeout"
    else -> "reason $reason"
}

/**
 * T508 (the route-build count dip's app half): whether the area [id] is the one another run's build stage builds now ([buildingId],
 * [busy]): a build-only run skips it, so with nothing else owed it posts no notification ("Building routes: 0 of M" under its own id
 * while the other run's line counts on). Pure, tested.
 */
internal fun builtElsewhere(id: String, buildingId: String?, busy: Boolean): Boolean = busy && buildingId == id
