package io.github.jasondorjeshort.dystopo.app.blocks

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Process
import android.util.Log
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.OneTimeWorkRequest
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import io.github.jasondorjeshort.dystopo.app.DystopoApp
import io.github.jasondorjeshort.dystopo.app.Foreground
import io.github.jasondorjeshort.dystopo.app.MainActivity
import io.github.jasondorjeshort.dystopo.app.areas.AreaDownload
import io.github.jasondorjeshort.dystopo.app.areas.AreaLoop
import io.github.jasondorjeshort.dystopo.app.areas.Areas
import io.github.jasondorjeshort.dystopo.app.areas.CHANNEL_NAME
import io.github.jasondorjeshort.dystopo.app.areas.DownloadWorker
import io.github.jasondorjeshort.dystopo.app.areas.countBytes
import io.github.jasondorjeshort.dystopo.app.areas.plannedBytes
import io.github.jasondorjeshort.dystopo.app.nav.NavSession
import io.github.jasondorjeshort.dystopo.app.online.CellLedger
import io.github.jasondorjeshort.dystopo.app.online.DirectSources
import io.github.jasondorjeshort.dystopo.app.online.OnlineFetcher
import io.github.jasondorjeshort.dystopo.app.online.OnlineService
import io.github.jasondorjeshort.dystopo.app.routing.AreaRouting
import io.github.jasondorjeshort.dystopo.app.routing.GraphBuilds
import io.github.jasondorjeshort.dystopo.app.search.PlaceSearch
import io.github.jasondorjeshort.dystopo.app.tracking.TrackingUiState
import io.github.jasondorjeshort.dystopo.areas.AreaOfInterest
import io.github.jasondorjeshort.dystopo.areas.BlockLayer
import io.github.jasondorjeshort.dystopo.areas.TileSet
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import java.io.File
import java.time.LocalDate
import java.util.Locale

/**
 * T572b: when the mover may work, asked between two blocks (ADR 0071: work the user can see, or none). On the screen it goes on, resting
 * as long as the block took. Off the screen only under its own notification, another job's does not count, and one hour a day: the
 * system gives an app six hours a day of such work, which downloads and route builds need. Pure, tested.
 */
internal object MoveGate {
    /** What it may work off the screen in one local day. */
    const val DAY_MS = 60 * 60_000L

    /** Kept waiting this long, it takes its notification away. */
    const val PAUSE_MS = 30_000L

    /** With fewer blocks left there is no notification: they are done before anyone reads it. */
    const val NOTIFY_FROM = 20

    sealed interface Turn
    data object Go : Turn

    /** It goes on by itself when [why] is over. */
    data class Wait(val why: String) : Turn

    /** It ends; the next opening asks again. */
    data class Stop(val why: String) : Turn

    fun turn(onScreen: Boolean, notified: Boolean, spentMs: Long, busy: String?): Turn = when {
        !onScreen && !notified -> Stop("off the screen without its own notification")
        !onScreen && spentMs >= DAY_MS -> Stop("the day's hour off the screen is used up")
        busy != null -> Wait(busy)
        else -> Go
    }

    /** Whether the notification is asked for: only from the screen, as Android refuses it to an app that is not on it. */
    fun notifies(onScreen: Boolean, notified: Boolean, refused: Boolean, left: Int): Boolean = onScreen && !notified && !refused && left >= NOTIFY_FROM

    /** Whether the notification stays: not over a mover that ended or was kept waiting. */
    fun holds(moving: Boolean, waitedMs: Long): Boolean = moving && waitedMs < PAUSE_MS

    fun restMs(onScreen: Boolean, tookMs: Long): Long = if (onScreen) tookMs.coerceIn(0, 5_000) else 0
}

/** T572b: the notification's title over [CHANNEL_NAME]. */
internal const val MOVE_TITLE = "Tidying offline maps"

/** T572b: the notification's text, "123 of 456 pieces. Nothing is downloaded." Pure, tested. */
internal fun moveText(done: Int, of: Int): String = String.format(Locale.US, "%,d of %,d pieces. Nothing is downloaded.", done.coerceIn(0, of), of)

/** T572b: this process's one mover: its thread, what it waits for, and what it did ([json]). */
internal class BlockMoveDriver(private val app: DystopoApp, private val ahead: MoveAhead) {
    private val notes = MoveNotes(File(app.noBackupFilesDir, NOTES))
    private var thread: Thread? = null

    /** Debug: off, it stops after the block in hand and begins no other. */
    @Volatile var on = true

    /** Debug: after so many more loose tiles went it stands still until the process is killed. */
    @Volatile var holdAfter = 0

    @Volatile var held = false
        private set

    // What the worker reads ([BlockMoveWorker]) and tells.
    @Volatile var moving = false
        private set
    @Volatile var done = 0
        private set
    @Volatile var of = 0
        private set
    @Volatile var notified = false
    @Volatile var refused = false
    @Volatile var asked = false
    @Volatile private var waitsSince = 0L
    val waitedMs: Long get() = waitsSince.let { if (it == 0L) 0L else now() - it }

    @Volatile private var state = "not started"
    @Volatile private var why: String? = null
    private var turnAt = 0L // when the block in hand began; 0: none
    private var turnOnScreen = true
    private var unsaved = 0L

    private val ms = ArrayList<Double>() // each block's, under its own lock
    @Volatile private var lookMs = 0.0 // of the last walk: from its begin to its first block, or to its end where there is none
    @Volatile private var passes = 0
    @Volatile private var moved = 0L
    @Volatile private var staged = 0
    @Volatile private var committed = 0
    @Volatile private var largest = 0L
    @Volatile private var counted = 0
    private val left = java.util.concurrent.ConcurrentHashMap<String, Int>()

    private fun now() = System.nanoTime() / 1_000_000

    /** Starts the thread, or a new one after the last ended. */
    @Synchronized
    fun start() {
        if (thread?.isAlive == true) return
        thread = kotlin.concurrent.thread(name = "blocks-move", isDaemon = true) {
            Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
            try {
                drive()
            } catch (e: Exception) {
                over("failed", "${e.javaClass.simpleName}: ${e.message}")
                Log.w(TAG, "moving loose tiles into blocks failed", e)
            } finally {
                moving = false
            }
        }
    }

    private fun over(state: String, why: String?) {
        this.state = state
        this.why = why
    }

    private fun drive() {
        val service = OnlineService.get(app)
        over("waiting", "the map tiles are being counted")
        service.cache.awaitReady("blocks-move")
        service.blocks.warm()
        while (!service.cells.ready) {
            if (service.cells.state == CellLedger.STATE_FAILED) {
                over("ended", "nobody can say which tiles were fetched for an area")
                Log.w(TAG, "loose tiles stay where they are: the cells' ledger cannot be read")
                return
            }
            Thread.sleep(500)
        }
        while (true) {
            if (!Foreground.started) {
                over("waiting", why ?: "the app is not on the screen")
                Foreground.block()
            }
            if (!on) return over("off", null)
            val t0 = System.nanoTime()
            over("looking", null)
            turnAt = 0
            done = 0
            of = 0
            waitsSince = 0
            refused = false
            asked = false
            passes++
            val stop = try {
                pass(service, t0).run()
            } finally {
                spend(true)
                moving = false
            }
            if (of == 0) lookMs = (System.nanoTime() - t0) / 1e6
            if (stop == BlockMovePass.Stop.DONE) done = of
            Log.i(TAG, "loose tiles into blocks: $stop${why?.let { " ($it)" } ?: ""}, $done of $of blocks, $moved tiles moved, $left left, $staged blocks short of a tile")
            when (stop) {
                BlockMovePass.Stop.STOPPED -> if (!on) return over("off", null)
                BlockMovePass.Stop.FULL -> return over("ended", "the phone is full")
                BlockMovePass.Stop.UNSURE -> return over("ended", "the areas cannot all be read")
                BlockMovePass.Stop.UNSAVED -> return over("ended", "the areas could not be saved")
                BlockMovePass.Stop.NOTHING, BlockMovePass.Stop.DONE -> {
                    count(service)
                    if (!on) return over("off", null)
                    Areas.forMoving()?.let { all -> notes.keep(all.mapTo(HashSet()) { it.id }) }
                    return over("done", null)
                }
            }
        }
    }

    /** T615: the sizes of the areas something was moved for, now that nothing of theirs is on its way. */
    private fun count(service: OnlineService) {
        val n = MoveCounts(
            notes, Areas::forMoving, { service.blocks.changes }, { r -> Areas.countBytes(r)?.let { MoveCounts.Size(it, Areas.plannedBytes(r, it)) } },
            ::quiet, ::mayCount, Areas::sized,
        ).run()
        counted += n
        if (n > 0) AreaRouting.counted("the sizes after the move") // T617: their graphs' marks hold the sizes from before
    }

    private fun quiet() = AreaDownload.job?.running != true && Areas.removals.isEmpty() && Areas.lowerings.isEmpty()

    /** On the screen only, as the mover's notification is gone by now; and after whoever counts at his own end. */
    private fun mayCount(): Boolean {
        while (on) when {
            !Foreground.started -> {
                over("waiting", "the app is not on the screen")
                Foreground.block()
            }
            // The loop's run too: a pass that asks nobody has no job, and one that began before the last block moved must have written its count.
            !quiet() || AreaLoop.busy -> {
                over("waiting", busy() ?: "the areas are being looked at")
                Thread.sleep(500)
            }
            else -> {
                over("counting", null)
                return true
            }
        }
        return false
    }

    private fun pass(service: OnlineService, t0: Long): BlockMovePass {
        val names = Areas.rowsOf(service.cache).prefixes().filter { p -> BlockLayer.entries.any { it.route == p.substringAfter('/').substringBefore('@') } }
        val covers = HashMap<AreaOfInterest, Map<Int, TileSet>>()
        val direct = OnlineFetcher.keyFor(DirectSources.SERVER)
        val mover = BlockMover(
            service.blocks, service.heldReader, { Areas.wantedBlocks.now() }, { names }, { key -> drop(service, key) },
            sure = { service.cache.ready && service.cells.ready },
            giveWay = { AreaDownload.job?.running == true },
            coarse = { copy, z, b -> copy.substringBefore('/') == direct && DirectSources.coarserThanDownload(z, b, service.direct.let { maxOf(it.maxZoom, it.downloadMaxZoom) }) },
        )
        return BlockMovePass(
            Areas::forMoving,
            { r ->
                MovingArea(
                    r, BlockLayer.entries.associate { it.route to Areas.copiesOf(r, it.route) }, { service.cells.records(it) },
                    { covers.getOrPut(r.area) { Areas.pinCover(r.area) } }, { Areas.wantedBlocks.takes(r, it) }, { Areas.wantedBlocks.takesAtMost(r, it) }, { of, copies, cover -> Areas.areaCopies(of, copies, cover) },
                )
            },
            service.heldReader, service.blocks, names, mover, notes, ahead,
            begin = { Areas.markMoved(it) }, mark = { Areas.markBlocks(it, looseLeft = false) },
            next = { done, of -> if (!moving) lookMs = (System.nanoTime() - t0) / 1e6; next(done, of) }, told = ::told, isTrips = Areas::isTrips,
        )
    }

    private fun drop(service: OnlineService, key: String) {
        service.cache.remove(key)
        if (holdAfter > 0 && --holdAfter == 0) {
            held = true
            Log.i(TAG, "held in the middle of a block")
            while (held) Thread.sleep(1_000)
        }
    }

    private fun told(e: BlockMover.End) {
        moved += e.moved
        if (e.state == BlockMover.State.STAGED) staged++
        if (e.state == BlockMover.State.COMMITTED) committed++
        e.held?.let { largest = maxOf(largest, it.bytes) }
        for ((k, n) in e.left) left.merge(k.name.lowercase(), n, Int::plus)
        if (e.why != null) Log.w(TAG, "a block of ${e.copy.substringAfter('/')}: ${e.why}")
    }

    /** The block in hand is over; what was worked off the screen is written down every ten seconds, and [all] at the end. How long it took. */
    private fun spend(all: Boolean): Long {
        val took = if (turnAt == 0L) 0L else now() - turnAt
        if (turnAt != 0L) synchronized(ms) { ms += took.toDouble() }
        turnAt = 0
        if (!turnOnScreen) unsaved += took
        if (unsaved > 10_000 || all && unsaved > 0) {
            notes.spend(LocalDate.now().toString(), unsaved)
            unsaved = 0
        }
        return took
    }

    /** What keeps it waiting although it may work: what the user does, or work that would be slower for it. */
    private fun busy(): String? = when {
        NavSession.active -> "a navigation"
        TrackingUiState.ui.recording -> "a recording"
        AreaDownload.job?.running == true -> "a download"
        Areas.removals.isNotEmpty() || Areas.lowerings.isNotEmpty() -> "a removal"
        GraphBuilds.last?.let { it.busy && it.status != "paused" } == true -> "a route build"
        Foreground.started && PlaceSearch.running -> "a search build" // off the screen that one waits itself
        else -> null
    }

    private fun next(done: Int, of: Int): Boolean {
        this.done = done
        this.of = of
        moving = true
        spend(false).let { took -> MoveGate.restMs(Foreground.started, took) }.let { if (it > 0) Thread.sleep(it) }
        while (true) {
            if (!on) return false
            val screen = Foreground.started
            when (val t = MoveGate.turn(screen, notified, notes.spent(LocalDate.now().toString()) + unsaved, busy())) {
                MoveGate.Go -> {
                    waitsSince = 0
                    over("moving", null)
                    if (!asked && MoveGate.notifies(screen, notified, refused, of - done)) {
                        asked = true
                        BlockMoveWorker.ask(app)
                    }
                    turnAt = now()
                    turnOnScreen = screen
                    return true
                }
                is MoveGate.Wait -> {
                    if (waitsSince == 0L) waitsSince = now()
                    over("waiting", t.why)
                    Thread.sleep(500)
                }
                is MoveGate.Stop -> {
                    over("waiting", t.why)
                    return false
                }
            }
        }
    }

    /** `GET /blocks` `move`. */
    fun json(): Map<String, Any?> {
        val t = synchronized(ms) { ms.sorted() }
        fun at(q: Double) = if (t.isEmpty()) null else t[(q * (t.size - 1)).toInt()]
        return linkedMapOf(
            "state" to state, "why" to why, "on" to on, "held" to held, "passes" to passes, "done" to done, "of" to of, "notified" to notified, "refused" to refused,
            "movedTiles" to moved, "left" to left.toSortedMap(), "saved" to committed, "staged" to staged, "largestBytes" to largest, "counted" to counted, "toCount" to notes.owed().size, "lookMs" to lookMs,
            "blocks" to t.size, "p50Ms" to at(0.5), "p95Ms" to at(0.95), "maxMs" to t.lastOrNull(), "sumMs" to t.sum(), "offScreenMs" to notes.spent(LocalDate.now().toString()) + unsaved,
        )
    }

    companion object {
        const val NOTES = "blocks-move.json"
        const val TAG = "DystopoBlocks"
    }
}

/**
 * T572b: the mover's notification, so it may go on with the app off the screen. It moves nothing itself: it shows how far the mover is
 * and ends with it, or when that was kept waiting ([MoveGate.holds]). Stopped by the system (a low battery, the day's time) it asks for
 * nothing more; so does one the system starts in a process without a screen. The next opening begins again.
 */
class BlockMoveWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val d = BlockMigration.driver
        if (!Foreground.screenSeen || d == null) {
            DownloadWorker.clearStaleForeground(applicationContext)
            return Result.success()
        }
        val nm = applicationContext.getSystemService(NotificationManager::class.java)
        try {
            if (!d.moving || d.of - d.done < MoveGate.NOTIFY_FROM) return Result.success()
            val first = notification(applicationContext, d)
            d.refused = !nm.areNotificationsEnabled() || nm.getNotificationChannel(DownloadWorker.CHANNEL)?.importance == NotificationManager.IMPORTANCE_NONE
            if (d.refused) return Result.success() // unseen it would be no better than none
            try {
                setForeground(if (Build.VERSION.SDK_INT >= 29) ForegroundInfo(NOTIFICATION_ID, first, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC) else ForegroundInfo(NOTIFICATION_ID, first))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                d.refused = true
                Log.i(BlockMoveDriver.TAG, "no notification for the mover: ${e.javaClass.simpleName}: ${e.message}")
                return Result.success()
            }
            d.notified = true
            while (MoveGate.holds(d.moving, d.waitedMs)) {
                nm.notify(NOTIFICATION_ID, notification(applicationContext, d))
                delay(WATCH_MS)
            }
            return Result.success()
        } finally {
            if (d.notified) {
                d.notified = false
                nm.cancel(NOTIFICATION_ID)
            }
            d.asked = false
        }
    }

    companion object {
        internal const val NOTIFICATION_ID = 158
        private const val UNIQUE = "blocks-move"
        private const val WATCH_MS = 2_000L

        internal fun ask(context: Context) {
            WorkManager.getInstance(context).enqueueUniqueWork(
                UNIQUE, ExistingWorkPolicy.KEEP,
                OneTimeWorkRequest.Builder(BlockMoveWorker::class.java).setConstraints(Constraints.Builder().setRequiresBatteryNotLow(true).build()).addTag(UNIQUE).build(),
            )
        }

        private fun notification(context: Context, d: BlockMoveDriver): Notification {
            val nm = context.getSystemService(NotificationManager::class.java)
            if (nm.getNotificationChannel(DownloadWorker.CHANNEL) == null) nm.createNotificationChannel(NotificationChannel(DownloadWorker.CHANNEL, CHANNEL_NAME, NotificationManager.IMPORTANCE_LOW))
            val open = PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE)
            val b = Notification.Builder(context, DownloadWorker.CHANNEL)
                .setSmallIcon(android.R.drawable.stat_notify_sync)
                .setContentTitle(MOVE_TITLE)
                .setContentText(moveText(d.done, d.of))
                .setProgress(d.of, d.done.coerceIn(0, d.of), false)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setContentIntent(open)
            if (Build.VERSION.SDK_INT >= 31) b.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
            return b.build()
        }
    }
}
