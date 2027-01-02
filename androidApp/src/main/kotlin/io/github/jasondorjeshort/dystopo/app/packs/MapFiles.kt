package io.github.jasondorjeshort.dystopo.app.packs

import android.util.Log
import io.github.jasondorjeshort.dystopo.app.DystopoApp
import io.github.jasondorjeshort.dystopo.app.Foreground
import io.github.jasondorjeshort.dystopo.app.PackSet
import io.github.jasondorjeshort.dystopo.app.areas.AreaDownload
import io.github.jasondorjeshort.dystopo.app.areas.AreaLoop
import io.github.jasondorjeshort.dystopo.app.areas.AreaPicker
import io.github.jasondorjeshort.dystopo.app.areas.Areas
import io.github.jasondorjeshort.dystopo.app.areas.Asks
import io.github.jasondorjeshort.dystopo.app.areas.ReleaseLog
import io.github.jasondorjeshort.dystopo.app.areas.WantFiles
import io.github.jasondorjeshort.dystopo.app.areas.isWhole
import io.github.jasondorjeshort.dystopo.app.blocks.BlockStore
import io.github.jasondorjeshort.dystopo.app.blocks.PackMigration
import io.github.jasondorjeshort.dystopo.app.blocks.PackMigrationWorker
import io.github.jasondorjeshort.dystopo.app.online.DirectSources
import io.github.jasondorjeshort.dystopo.app.online.OnlineService
import io.github.jasondorjeshort.dystopo.app.routing.RoutePlanner
import io.github.jasondorjeshort.dystopo.areas.AreaOfInterest
import io.github.jasondorjeshort.dystopo.areas.AreaPoint
import io.github.jasondorjeshort.dystopo.areas.AreaShape
import io.github.jasondorjeshort.dystopo.areas.BlockSet
import io.github.jasondorjeshort.dystopo.packs.PackBounds
import io.github.jasondorjeshort.dystopo.packs.PackNames
import io.github.jasondorjeshort.dystopo.packs.PackRole
import io.github.jasondorjeshort.dystopo.search.SearchIndex
import java.io.File
import java.io.IOException
import java.util.concurrent.Executors

/**
 * T587: for the upgrade's test on a device, which kills the app at a step: the work waits at the one that [file] names, `second` or `delete` and no other,
 * while the file is there and at most [MOST_MS]. Then the file goes, and this start waits no more, so that one left behind holds nothing for good.
 */
internal class FilesPause(private val file: File, private val told: (String) -> Unit, private val nap: (Long) -> Unit = { Thread.sleep(it) }) {
    @Volatile private var over = false

    fun at(s: FileAreas.Step) {
        if (over || s !in STEPS) return
        val name = s.name.lowercase()
        fun named() = try { file.isFile && file.readText().trim() == name } catch (e: IOException) { false }
        if (!named()) return
        told("waits at the step $name, as $FILE says")
        var waited = 0L
        while (named()) {
            if (waited >= MOST_MS) {
                over = true
                file.delete()
                return told("waits no more at the step $name")
            }
            nap(NAP_MS)
            waited += NAP_MS
        }
    }

    companion object {
        const val FILE = "files-pause"
        const val MOST_MS = 300_000L
        private const val NAP_MS = 200L
        private val STEPS = setOf(FileAreas.Step.SECOND, FileAreas.Step.DELETE)
    }
}

/**
 * T585: the app's one [FileAreas] and what it is wired to: the area list, the release log and the maps on the screen. Its work runs on a thread of
 * its own, one file at a time, and waits while no screen of the app is up (ADR 0071). `GET /areas/files` is [json].
 */
internal object MapFiles : FileAreas.Host {
    private const val TAG = "DystopoFiles"
    private val app: DystopoApp get() = DystopoApp.instance

    /** Reads the notes alone, so the packs' stage of a launch may ask. */
    val files: FileAreas by lazy {
        FileAreas(File(app.noBackupFilesDir, FileAreas.DIR), BlockStore.of(File(app.noBackupFilesDir, BlockStore.DIR)), this, pace = Foreground::blockForWork, at = { s, _ -> pause.at(s) })
    }

    private val pause by lazy { FilesPause(File(app.noBackupFilesDir, FilesPause.FILE), ::told) }

    private val worker = Executors.newSingleThreadExecutor { r -> Thread(r, "map-files").apply { isDaemon = true } }

    /** T587: whether the packs are made areas now, for the notification ([PackMigrationWorker]) and their rows. */
    val working: Boolean get() = moves.working

    /** T590: whether a catalogue download waits or runs, so that the packs wait ([MapMoves]). */
    override fun isHeld(): Boolean = PackManager.get(app).downloads.activeCount() > 0

    /** T587: the packs become areas, after what is an area already. */
    private val packs = object : PackMigration.Host {
        private val manager get() = PackManager.get(app)
        override fun packs() = manager.toMove()
        override fun isBusy(name: String) = manager.isBusy(name)
        override fun isHeld() = MapFiles.isHeld()
        override fun <T> alone(act: () -> T): T = manager.alone(act)
        override fun told(line: String) = MapFiles.told(line)
    }
    private val migration by lazy { PackMigration(files, packs) }

    private val moves by lazy {
        MapMoves(files, migration, worker, before = {
            val manager = PackManager.get(app)
            manager.keepPrimary()
            if (!isHeld() && (files.hasWork(PackMigrationWorker.FROM_BYTES) || manager.list().any { it.errors.isEmpty() && it.info.bytes >= PackMigrationWorker.FROM_BYTES })) PackMigrationWorker.ask(app)
        }, broke = ::brokeOff)
    }

    /** At the app's first screen. */
    fun begin() = moves.begin()

    /** T590: a download of a ready-made map from the server, or of its update, is over, however it ended: the maps become areas now and not at the next start. */
    fun arrived() = moves.arrived()

    /** What is worked on, by its name on the list, with its percent where one is known. */
    fun doing(): Pair<String?, Int?> = files.progress?.let { (id, percent) -> (Areas.get(id)?.name ?: files.get(id)?.name) to percent } ?: (migration.now to null)

    /** Something may go on: a file came, or an area that takes a file's place ended. */
    fun wake() = worker.execute { run { files.work() } }

    /** T590: the area [by], which took a file's place, was removed by the user. */
    fun givesBack(by: String) = worker.execute {
        run { files.giveBack(by) }
        run { files.work() }
    }

    private fun run(what: () -> Unit) {
        runCatching(what).onFailure(::brokeOff)
    }

    private fun brokeOff(e: Throwable) { Log.w(TAG, "the work on the files broke off", e) }

    override fun areas(): Set<String>? = Areas.releaseList.saved()?.ids
    override fun listWhole(): Boolean = Areas.readWhole()

    /** T587: an area made of a pack takes that one's place on the list, unless a new pack has the name by now. */
    override fun record(a: FileAreas.Area): Boolean {
        val pack = a.pack?.takeIf { p -> PackSet.catalog(app.packRoots()).none { it.name == p } } ?: return Areas.putSaved(recordOf(a))
        PackManager.get(app).forgetOff(pack) // the switch is no more: an area is used (ADR 0089 item 12)
        return Areas.packBecomes(pack, recordOf(a))
    }

    override fun beside(copy: File): List<File> =
        if (PackNames.parse(copy.name)?.role != PackRole.VECTOR) emptyList()
        else (RoutePlanner.graphFiles(copy) + File(copy.absoluteFile.parentFile, SearchIndex.fileNameFor(copy.name))).filter { it.isFile }.distinct()
    override fun reopen() = app.reload()
    override fun isWhole(id: String): Boolean = Areas.get(id)?.let { it.id == id && it.state == "done" && it.isWhole } == true
    override fun release(owner: String, files: BlockSet): Boolean = AreaLoop.release(owner, files)
    override fun told(line: String) { Log.i(TAG, line) }

    /** The record of [a] on the area list. Its `pack` is a name without a file, so an app before this one asks nothing for it and says that it is not on the phone. */
    fun recordOf(a: FileAreas.Area): Areas.Record {
        val max = a.maxZoom.coerceIn(0, AreaOfInterest.MAX_ZOOM)
        return Areas.Record(
            a.id, a.name, AreaOfInterest(boxOf(a.box), a.minZoom.coerceIn(0, max), max, a.name, a.demMaxZoom?.takeIf { it < max }),
            createdAt = a.createdAt, state = "done", pack = a.mount, bytes = a.bytes,
        )
    }

    /** The whole world for a file that does not say where it is. */
    private fun boxOf(b: PackBounds): AreaShape.Box =
        WantFiles.boxOfFile(b) ?: AreaShape.Box(-180.0, -AreaOfInterest.MAX_LAT, 180.0, AreaOfInterest.MAX_LAT)

    /** Whether the map [name] is a file's whose place another area takes. */
    fun isGivenUp(name: String): Boolean = FileAreas.isMount(name) && files.all().any { it.mount == name && it.updating != null }

    /** The area whose file is unpacked now, with its percent. */
    fun progress(): Pair<String, Int>? = files.progress

    /** On its own thread: a file being read holds the notes for minutes. */
    fun rename(id: String, name: String) = worker.execute { run { files.rename(id, name) } }

    private var held: Triple<String, Long, BlockSet>? = null

    /** The blocks that the area [id] holds of its files, on the list or while another takes its place; null: it is no file's, or was removed. */
    fun blocksOf(id: String): BlockSet? {
        if (files.get(id)?.removed ?: !files.isUnread(id)) return null
        val at = OnlineService.get(app).blocks.changes // before the look
        synchronized(this) { held?.takeIf { it.first == id && it.second == at }?.let { return it.third } }
        return files.blocksOf(id).also { synchronized(this) { held = Triple(id, at, it) } }
    }

    /** Of the store's [totals] the bytes of the files' blocks, which are outside the budget: they cannot be fetched again. Never waits, as the budget must not. */
    fun blockBytes(totals: BlockStore.Bytes = OnlineService.get(app).blocks.totals): Long = if (totals.files.isEmpty()) 0L else (files.all().map { it.id } + files.unreadable).sumOf { totals.files[it] ?: 0L }

    // ---- "Update from ..." ----

    /** What the row calls the source that an area is updated from; null: there is none. */
    fun sourceName(): String? = OnlineService.get(app).fetcher?.server?.let { if (it == DirectSources.SERVER) PUBLIC_SOURCE else OWN_SOURCE }

    /** The area that takes the place of [a]: its ground, at the zooms a drawn area has, no deeper than the file. */
    fun successorOf(a: FileAreas.Area): AreaOfInterest {
        val b = boxOf(a.box)
        val max = maxOf(a.maxZoom, a.demMaxZoom ?: 0).coerceIn(AreaPicker.MIN_ZOOM + 1, AreaPicker.FULL_MAX_ZOOM)
        val ring = listOf(AreaPoint(b.south, b.west), AreaPoint(b.south, b.east), AreaPoint(b.north, b.east), AreaPoint(b.north, b.west))
        return AreaOfInterest(if (b.east - b.west > 180) b else AreaShape.Polygon(listOf(ring)), AreaPicker.MIN_ZOOM, max, a.name)
    }

    /**
     * The area [id] of a file is fetched anew from the source. The new area is on the list first, then the file's record leaves it; the file's map stays until
     * the new area is whole, but for the blocks whose new ones came. Refused as any download is (no source, the budget): then nothing changed.
     */
    fun update(id: String): Map<String, Any?> {
        val a = files.get(id) ?: throw NoSuchElementException("no file's area '$id'")
        check(a.updating == null && !a.removed) { "this area is being changed" }
        check(sourceName() != null) { AreaDownload.NO_SOURCE }
        val new = successorOf(a)
        val by = Areas.idOf(new)
        Areas.mapGoes(a.box)
        val out = files.replace(id, by) {
            val started = AreaLoop.start(new, Areas.get(id)?.name ?: a.name, null, contours = false, by = Asks.By.USER, update = true)
            Areas.letGo(ReleaseLog.Kind.FILE, id) { all -> all.filter { it.id != id } }
            started
        }
        app.reload() // the new area goes by its own tiles, not by the file's
        wake()
        return linkedMapOf("area" to by, "from" to id) + out
    }

    fun json(): Map<String, Any?> = files.json() + mapOf("source" to sourceName(), "working" to working, "held" to isHeld(), "listWhole" to listWhole(), "packs" to migration.json())

    private const val PUBLIC_SOURCE = "the public map source"
    private const val OWN_SOURCE = "your server"
}
