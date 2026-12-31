package io.github.jasondorjeshort.dystopo.app.blocks

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.util.Log
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.OneTimeWorkRequest
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import io.github.jasondorjeshort.dystopo.app.Foreground
import io.github.jasondorjeshort.dystopo.app.MainActivity
import io.github.jasondorjeshort.dystopo.app.areas.CHANNEL_NAME
import io.github.jasondorjeshort.dystopo.app.areas.DownloadWorker
import io.github.jasondorjeshort.dystopo.app.packs.FileAreas
import io.github.jasondorjeshort.dystopo.app.packs.MapFiles
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import java.io.File
import java.io.IOException

/**
 * T587 (ADR 0089 item 12): the map files of an app before the areas (packs) become areas, one at a time: nothing is moved, and
 * nothing is deleted here. A pack is hashed, looked at again with nobody else changing packs, and handed to [FileAreas.adopt]; from there it goes the way of
 * every opened file: recorded, unpacked into the store, counted, and at a later start of the app counted again, hashed again and only then deleted.
 *
 * | on the phone | the map is read from | a kill there: the next start |
 * |---|---|---|
 * | a pack | the pack | looks at it again |
 * | the note, not yet the list | the file | puts the area on the list |
 * | the area on the list | the file | unpacks, or goes on with that |
 * | the first account complete | the store | makes the second one, by the file's own bytes |
 * | the second account complete | the store | deletes the file |
 * | the file gone | the store | done; its routing graph and search index stay for who takes them over |
 *
 * **It stays a pack** where its files' heads cannot be read (its row says so and offers Remove), while a download of it runs, waits or failed, while any catalogue download runs or waits (T590), and at a start
 * that could not read the area list whole. **It stays a file**, of its area, for every reason of [FileAreas.Stays]. No network is asked for anything.
 */
internal class PackMigration(private val files: FileAreas, private val host: Host) {
    /** A pack as it lies on the phone; [unusable]: why it cannot be taken. */
    class Found(val name: String, val shown: String, val createdAt: Long, val files: List<FileAreas.Incoming>, val unusable: String? = null)

    interface Host {
        fun packs(): List<Found>

        /** Whether a download of the pack [name] is not over. */
        fun isBusy(name: String): Boolean

        /** T590: whether no pack is taken now, as a download waits or runs ([io.github.jasondorjeshort.dystopo.app.packs.MapMoves]). */
        fun isHeld(): Boolean

        /** Runs [act] while nobody else installs, updates or deletes a pack. */
        fun <T> alone(act: () -> T): T
        fun told(line: String)
    }

    /** Why each pack that is one still was not taken, at the last [run]. */
    @Volatile var kept: Map<String, String> = emptyMap()
        private set

    /** The pack that is being hashed. */
    @Volatile var now: String? = null
        private set

    /** Takes every pack that is there now. Not on the UI thread. */
    fun run() {
        val why = LinkedHashMap<String, String>()
        kept = why.toMap()
        var listed = true
        for (p in host.packs()) {
            if (!listed) return
            val no = try {
                take(p) { listed = false }
            } catch (e: IOException) {
                e.message ?: e.javaClass.simpleName
            } catch (e: RuntimeException) {
                e.message ?: e.javaClass.simpleName
            } finally {
                now = null
            }
            if (no != null) {
                why[p.name] = no
                kept = why.toMap()
                host.told("the map ${p.name} stays as it is: $no")
            }
        }
    }

    /** Null: it is an area now. [unlisted]: the list with it could not be saved, so no other pack is taken until the next start. */
    private fun take(p: Found, unlisted: () -> Unit): String? {
        if (!files.mayAdopt()) return "the area list could not be read"
        p.unusable?.let { return it }
        if (host.isBusy(p.name)) return DOWNLOADING
        if (host.isHeld()) return HELD
        now = p.shown
        val was = p.files.map { stamp(it.part) }
        val hashes = p.files.map { files.hashOf(it.part) }
        val a = host.alone {
            val same = host.packs().firstOrNull { it.name == p.name }?.files?.map { stamp(it.part) } == was
            if (!same || host.isBusy(p.name) || !files.mayAdopt()) null
            else files.adopt(FileAreas.FromPack(p.name, p.shown, p.createdAt, p.files, hashes))
        } ?: return "it changed while it was read"
        now = null
        host.told("the map ${p.name} is the area ${a.id} now")
        if (!files.isListed(a.id)) unlisted()
        files.work(a.id)
        return null
    }

    private fun stamp(f: File) = Triple(f.path, f.length(), f.lastModified())

    fun json(): Map<String, Any?> = linkedMapOf("hashing" to now, "kept" to kept)

    companion object {
        const val DOWNLOADING = "a download of it is not over"
        const val HELD = "it waits for the downloads"
    }
}

/** T587 (ADR 0031, listed for the owner): the text under [MOVE_TITLE], "Rainier, 45%. Nothing is downloaded."; [name] null: between two maps. Pure, tested. */
internal fun filesText(name: String?, percent: Int?): String =
    (if (name == null) "" else if (percent == null) "$name. " else "$name, ${percent.coerceIn(0, 99)}%. ") + "Nothing is downloaded."

/**
 * T587: the notification of [MapFiles]' work at a start, so that it goes on with the app off the screen, as [BlockMoveWorker] does for the loose tiles. It does
 * nothing itself. Stopped by the system it asks for nothing more: the work waits for the next screen.
 */
class PackMigrationWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        if (!Foreground.screenSeen) {
            DownloadWorker.clearStaleForeground(applicationContext)
            return Result.success()
        }
        if (!MapFiles.working) return Result.success()
        val nm = applicationContext.getSystemService(NotificationManager::class.java)
        if (!nm.areNotificationsEnabled() || nm.getNotificationChannel(DownloadWorker.CHANNEL)?.importance == NotificationManager.IMPORTANCE_NONE) return Result.success() // unseen it would be no better than none
        try {
            val first = notification(applicationContext)
            try {
                setForeground(if (Build.VERSION.SDK_INT >= 29) ForegroundInfo(NOTIFICATION_ID, first, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC) else ForegroundInfo(NOTIFICATION_ID, first))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.i(TAG, "no notification for the map files: ${e.javaClass.simpleName}: ${e.message}")
                return Result.success()
            }
            Foreground.notifiedWork(NOTIFIED, true)
            while (MapFiles.working) {
                nm.notify(NOTIFICATION_ID, notification(applicationContext))
                delay(WATCH_MS)
            }
            return Result.success()
        } finally {
            Foreground.notifiedWork(NOTIFIED, false)
            nm.cancel(NOTIFICATION_ID)
        }
    }

    companion object {
        internal const val NOTIFICATION_ID = 159
        private const val TAG = "DystopoFiles"
        private const val NOTIFIED = "map files"
        private const val UNIQUE = "map-files"
        private const val WATCH_MS = 2_000L

        /** Less than this is done before anyone reads the notification. */
        const val FROM_BYTES = 32L shl 20

        internal fun ask(context: Context) {
            WorkManager.getInstance(context).enqueueUniqueWork(
                UNIQUE, ExistingWorkPolicy.KEEP,
                OneTimeWorkRequest.Builder(PackMigrationWorker::class.java).setConstraints(Constraints.Builder().setRequiresBatteryNotLow(true).build()).addTag(UNIQUE).build(),
            )
        }

        private fun notification(context: Context): Notification {
            val nm = context.getSystemService(NotificationManager::class.java)
            if (nm.getNotificationChannel(DownloadWorker.CHANNEL) == null) nm.createNotificationChannel(NotificationChannel(DownloadWorker.CHANNEL, CHANNEL_NAME, NotificationManager.IMPORTANCE_LOW))
            val open = PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE)
            val (name, percent) = MapFiles.doing()
            val b = Notification.Builder(context, DownloadWorker.CHANNEL)
                .setSmallIcon(android.R.drawable.stat_notify_sync)
                .setContentTitle(MOVE_TITLE)
                .setContentText(filesText(name, percent))
                .setProgress(100, percent ?: 0, percent == null)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setContentIntent(open)
            if (Build.VERSION.SDK_INT >= 31) b.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
            return b.build()
        }
    }
}
