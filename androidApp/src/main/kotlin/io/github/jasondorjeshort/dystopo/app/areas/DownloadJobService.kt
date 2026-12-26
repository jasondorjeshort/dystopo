package io.github.jasondorjeshort.dystopo.app.areas

import android.app.Notification
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.os.Build
import android.os.PersistableBundle
import android.util.Log
import io.github.jasondorjeshort.dystopo.app.Foreground
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicInteger

/**
 * T508 (ADR 0046's amendment of 2026-12-15; the owner, 2026-12-11: "We want all downloads to have a notification... We also want
 * downloads to be automatic (with optional opt-in/opt-out) to whatever degree possible."): on API 34+ an area download started
 * with the app on screen runs as a **user-initiated data transfer job**, a raw JobScheduler job (no Jetpack library supports one).
 * The system runs it with its own notification and gives its process the network; WorkManager's foreground request, refused to a
 * run the system restarts in the background (`docs/findings/2026-11-27-a-download-restarted-in-the-background-waits-for-the-screen.md`),
 * is not needed for it.
 *
 * - **Scheduled only on screen** ([handOver] from [DownloadWorker.handOver], every [AreaDownload.start] with the app visible):
 *   the platform refuses one scheduled from the background (`RESULT_FAILURE`), and so does [forceFailure]; then the WorkManager
 *   chain runs the download as before. Below API 34 the chain is the only runner.
 * - **One runner.** While the job runs here a start joins it (its watch takes up the next download); while it runs or is pending
 *   the chain's run ends at once ([DownloadWorker.doWork], [heldBy]) and the resume check keeps no chain ([ResumeCheck]).
 * - **A start** ([onStartJob]) shows the notification first, before any other work (the system wants it within ten seconds, or
 *   it takes an ANR), with the name the job was scheduled with, then runs the worker's body ([DownloadWorker.runDownloads], the
 *   trigger [ResumeCheck.TRIGGER_JOB]: the resume from the cursor, the downloads that follow, T473's build stage) under it, the
 *   tile cache's gate open under the notification (ADR 0071 rule 1).
 * - **The end** ([jobEnd]): nothing left, finished; a record still to resume after a run that watched a download, finished with
 *   the system's retry (the job stays pending, its backoff 30 s exponential); one that the run could not start, the chain's step.
 * - **A stop** ([onStopJob]: the network constraint, the system) pauses the walk as the worker's stop does ([pauseOnStop],
 *   [AreaDownload.pause]) and asks the system to run it again; a Stop in the system's task manager ends it for good (the
 *   platform's rule): the next opening resumes it on screen.
 * - **Ids.** The job's id is [JOB_ID], above WorkManager's range, which `DystopoApp` sets to [WORK_MANAGER_MAX_ID] and below
 *   (`Configuration.Builder.setJobSchedulerJobIdRange`), so the two never clash.
 *
 * `GET /areas/download` `runner` and `job` ([json]); `POST /areas/download/job` (`fail=1|0` forces the refusal, `probe=N` a job
 * that only holds its notification N seconds, for the platform's behaviour after a kill). Log tag `DystopoJob`.
 */
class DownloadJobService : JobService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    @Volatile private var work: kotlinx.coroutines.Job? = null
    @Volatile private var run: DownloadWorker.Run? = null

    // scheduled only on API 34+ ([handOverWay]), so the system calls these only there
    @androidx.annotation.RequiresApi(34)
    override fun onStartJob(params: JobParameters): Boolean {
        val n = starts.incrementAndGet()
        val name = params.extras.getString(KEY_NAME)
        // first, before anything else: the system's ten seconds
        setNotification(params, NOTIFICATION_ID, DownloadWorker.startNotification(this, name), JOB_END_NOTIFICATION_POLICY_REMOVE)
        Log.i(TAG, "job ${params.jobId} start $n (user-initiated ${params.isUserInitiatedJob}, app ${if (Foreground.started) "on screen" else "in the background"}): notification set")
        val probe = params.extras.getLong(KEY_PROBE, 0L)
        if (probe > 0) return probeRun(params, probe)
        val r = DownloadWorker.Run("job ${params.jobId} #$n", n - 1, System.currentTimeMillis()).apply { kind = DownloadWorker.KIND_JOB }
        run = r
        last = r
        synchronized(lock) { runningHere = true }
        DownloadWorker.runStarted()
        Foreground.notifiedWork(r.notifiedName, true) // ADR 0071 rule 1: the work runs under the notification that names it
        val host = object : DownloadWorker.Host {
            override suspend fun show(n: Notification, id: Int, run: DownloadWorker.Run, what: String): Boolean = try {
                setNotification(params, id, n, JOB_END_NOTIFICATION_POLICY_REMOVE)
                true
            } catch (e: Exception) {
                run.foregroundError = "${e.javaClass.simpleName}: ${e.message}"
                Log.w(TAG, "job ${params.jobId}: the notification for $what was refused: ${run.foregroundError}")
                false
            }

            // through the system, so the update stays the job's notification (a plain notify drops its USER_INITIATED_JOB flag)
            override fun update(n: Notification, id: Int) = setNotification(params, id, n, JOB_END_NOTIFICATION_POLICY_REMOVE)
        }
        work = scope.launch {
            try {
                var next: Long?
                while (true) {
                    next = DownloadWorker.runDownloads(applicationContext, host, r, ResumeCheck.TRIGGER_JOB)
                    // one runner: a start that joined just as the watch ended is watched before the job lets go
                    val again = synchronized(lock) { (AreaDownload.job?.running == true || AreaLoop.busy).also { if (!it) runningHere = false } }
                    if (!again) break
                }
                val end = jobEnd(next, r.watched.size)
                if (end == JobEnd.CHAIN) next?.let { d -> runCatching { DownloadWorker.ensure(d) } }
                r.end("${end.name.lowercase()}${next?.let { ", next in ${it / 1000} s" } ?: ""}")
                lastEnd = end.name.lowercase()
                jobFinished(params, end == JobEnd.RETRY)
            } catch (e: CancellationException) {
                throw e // onStopJob said what happened
            } catch (e: Exception) {
                Log.w(TAG, "job ${params.jobId} failed", e)
                r.end("failed: ${e.message ?: e.javaClass.simpleName}; the system runs it again")
                jobFinished(params, true)
            } finally {
                synchronized(lock) { runningHere = false }
                DownloadWorker.runEnded()
                Foreground.notifiedWork(r.notifiedName, false)
            }
        }
        return true
    }

    @androidx.annotation.RequiresApi(34)
    override fun onStopJob(params: JobParameters): Boolean {
        val reason = params.stopReason
        lastStop = stopReasonName(reason)
        stops.incrementAndGet()
        Log.i(TAG, "job ${params.jobId} stopped: ${stopReasonName(reason)} (app ${if (Foreground.started) "on screen" else "in the background"})")
        val r = run
        if (r != null && params.extras.getLong(KEY_PROBE, 0L) == 0L) {
            // as the worker's stop: with the app in the background the walk pauses (the cursor saved), and a build goes to the build-only work
            val pause = pauseOnStop(reason, Foreground.started)
            val paused = pause && AreaDownload.pause(DownloadWorker.PAUSE_REASON + stopReasonName(reason))
            work?.cancel()
            val handed = DownloadWorker.handOverBuild(applicationContext, r)
            r.end("stopped: ${stopReasonName(reason)}${if (paused) ", download paused" else if (pause) "" else ", download left running"}${if (handed) ", build handed to the build-only work" else ""}")
        }
        return reason != JobParameters.STOP_REASON_USER // a Stop in the task manager is never run again (the platform's rule)
    }

    /** T508's probe: holds the notification [seconds], then finishes; nothing else. */
    private fun probeRun(params: JobParameters, seconds: Long): Boolean {
        Thread({
            try {
                Thread.sleep(seconds * 1000)
                Log.i(TAG, "job ${params.jobId}: probe over")
                jobFinished(params, false)
            } catch (e: InterruptedException) {
                Log.i(TAG, "job ${params.jobId}: probe interrupted")
            }
        }, "download-job-probe").apply { isDaemon = true }.start()
        return true
    }

    companion object {
        const val TAG = "DystopoJob"

        /** WorkManager's job ids stay at or below this ([DystopoApp]'s configuration; its default range is all of Int). */
        const val WORK_MANAGER_MAX_ID = Int.MAX_VALUE - 1_000

        /** The job's id: above [WORK_MANAGER_MAX_ID], so no WorkManager job can take it. */
        const val JOB_ID = Int.MAX_VALUE - 156

        /** The download's notification id ([DownloadWorker]'s: the job and the chain's run never run at once). */
        const val NOTIFICATION_ID = 156
        const val KEY_NAME = "name"
        const val KEY_PROBE = "probe"

        private val lock = Any()
        @Volatile private var runningHere = false
        private val starts = AtomicInteger()
        private val stops = AtomicInteger()
        private val joins = AtomicInteger()
        private val failures = AtomicInteger()
        @Volatile private var last: DownloadWorker.Run? = null
        @Volatile private var lastStop: String? = null
        @Volatile private var lastEnd: String? = null
        @Volatile private var lastSchedule: Map<String, Any?>? = null

        /** Debug: every schedule answers `RESULT_FAILURE` (the fallback to the chain), `POST /areas/download/job?fail=1`. */
        @Volatile var forceFailure = false

        /** The job runs in this process now. */
        val running: Boolean get() = runningHere

        /**
         * At a download's start ([DownloadWorker.handOver]): true when the job takes it ([HandOverWay.JOIN]: the job running here
         * watches it; [HandOverWay.JOB]: scheduled now), false when the chain does (below API 34, off the screen, or refused).
         * [current] is the download's name and estimated bytes.
         */
        fun handOver(context: Context, current: Pair<String, Long>?): Boolean {
            val way = synchronized(lock) { handOverWay(Build.VERSION.SDK_INT, Foreground.started, runningHere) }
            return when (way) {
                HandOverWay.JOIN -> { joins.incrementAndGet(); true }
                HandOverWay.CHAIN -> false
                HandOverWay.JOB -> scheduled(schedule(context, current?.first, current?.second ?: 0L))
            }
        }

        /** Schedules the job ([seconds] > 0: the probe); the JobScheduler result (`RESULT_FAILURE` when refused or forced). */
        fun schedule(context: Context, name: String?, bytes: Long, seconds: Long = 0L): Int {
            if (Build.VERSION.SDK_INT < 34) return JobScheduler.RESULT_FAILURE
            val result = if (forceFailure) {
                JobScheduler.RESULT_FAILURE
            } else {
                runCatching {
                    val b = JobInfo.Builder(JOB_ID, ComponentName(context, DownloadJobService::class.java))
                        .setUserInitiated(true)
                        .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY) // ADR 0023: any network, never unmetered only
                        .setEstimatedNetworkBytes(if (bytes > 0) bytes else JobInfo.NETWORK_BYTES_UNKNOWN.toLong(), 0L)
                        .setBackoffCriteria(BACKOFF_MS, JobInfo.BACKOFF_POLICY_EXPONENTIAL)
                        .setExtras(PersistableBundle().apply { name?.let { putString(KEY_NAME, it) }; if (seconds > 0) putLong(KEY_PROBE, seconds) })
                    context.getSystemService(JobScheduler::class.java).schedule(b.build())
                }.getOrElse { e -> Log.w(TAG, "the job could not be scheduled", e); JobScheduler.RESULT_FAILURE }
            }
            if (result != JobScheduler.RESULT_SUCCESS) failures.incrementAndGet()
            lastSchedule = linkedMapOf("result" to if (result == JobScheduler.RESULT_SUCCESS) "success" else "failure", "forced" to forceFailure, "name" to name, "bytes" to bytes, "probe" to seconds.takeIf { it > 0 }, "at" to System.currentTimeMillis(), "onScreen" to Foreground.started)
            Log.i(TAG, "job scheduled: $lastSchedule")
            return result
        }

        /** The job pending with the system (waiting for its network or its retry), or running; null below API 34. */
        private fun pending(context: Context): JobInfo? =
            if (Build.VERSION.SDK_INT < 34) null else runCatching { context.getSystemService(JobScheduler::class.java).getPendingJob(JOB_ID) }.getOrNull()

        /** What holds the download for the job: `running here`, `pending` with the system, or null (the chain may run it). */
        fun heldBy(context: Context): String? = when {
            runningHere -> "running here"
            pending(context)?.takeIf { it.extras.getLong(KEY_PROBE, 0L) == 0L } != null -> "pending"
            else -> null
        }

        /** `GET /areas/download` `job`. */
        fun json(context: Context): Map<String, Any?> {
            val p = pending(context)
            return linkedMapOf(
                "eligible" to (Build.VERSION.SDK_INT >= 34), "id" to JOB_ID, "runningHere" to runningHere,
                "pending" to p?.let { linkedMapOf("userInitiated" to (Build.VERSION.SDK_INT >= 34 && it.isUserInitiated), "network" to (if (Build.VERSION.SDK_INT >= 28) it.requiredNetwork?.toString() else null), "persisted" to it.isPersisted, "name" to it.extras.getString(KEY_NAME), "probe" to it.extras.getLong(KEY_PROBE, 0L).takeIf { s -> s > 0 }) },
                "heldBy" to heldBy(context), "starts" to starts.get(), "stops" to stops.get(), "lastStop" to lastStop, "lastEnd" to lastEnd,
                "joins" to joins.get(), "failures" to failures.get(), "forceFailure" to forceFailure, "lastSchedule" to lastSchedule, "last" to last?.json(),
            )
        }

        /** `GET /areas/download` `runner`: what runs the download in this process now, `job`, `worker` or null. */
        fun runner(): String? = when {
            runningHere -> "job"
            DownloadWorker.running -> "worker"
            else -> null
        }

        /** The job's backoff before the system runs it again after [JobEnd.RETRY] (exponential, as the chain's). */
        private const val BACKOFF_MS = 30_000L
    }
}

/** T508: who takes a download started now: the job running here ([JOIN]), a new job ([JOB]), or the WorkManager chain ([CHAIN]). */
internal enum class HandOverWay { JOIN, JOB, CHAIN }

/**
 * T508: the one-runner decision at a download's start. Below API 34 the chain; a job running in this process takes it (its watch
 * picks up the next download); on screen a new job; off the screen the chain (the platform refuses a job scheduled from the
 * background). Pure, tested.
 */
internal fun handOverWay(sdk: Int, onScreen: Boolean, jobRunningHere: Boolean): HandOverWay = when {
    sdk < 34 -> HandOverWay.CHAIN
    jobRunningHere -> HandOverWay.JOIN
    onScreen -> HandOverWay.JOB
    else -> HandOverWay.CHAIN
}

/** T508: whether a schedule's [result] leaves the download to the job (`RESULT_SUCCESS`); else the chain runs it. Pure, tested. */
internal fun scheduled(result: Int): Boolean = result == JobScheduler.RESULT_SUCCESS

/** T508: how a job's run ends. */
internal enum class JobEnd { DONE, RETRY, CHAIN }

/**
 * T508: a job's end from [next] ([chainNext]: null when nothing may resume) and the downloads the run [watched]: nothing left,
 * [JobEnd.DONE]; a record to resume after a run that watched one, [JobEnd.RETRY] (the system runs the job again after its backoff,
 * still under a notification); one the run could not start at all (no source, say), [JobEnd.CHAIN] (the chain's step, so a job
 * does not post its notification again and again for nothing). Pure, tested.
 */
internal fun jobEnd(next: Long?, watched: Int): JobEnd = when {
    next == null -> JobEnd.DONE
    watched > 0 -> JobEnd.RETRY
    else -> JobEnd.CHAIN
}

/**
 * T508: whether an unfinished download goes on with the app closed, so its row may say "Continues by itself": the job holds it
 * ([jobHeld]: running or pending), or the phone is below API 31, where the chain's run is not refused the foreground from the
 * background. Otherwise it continues while the app is open ([continueWhileOpen]). Pure, tested.
 */
internal fun continuesByItself(sdk: Int, jobHeld: Boolean): Boolean = jobHeld || sdk < 31
