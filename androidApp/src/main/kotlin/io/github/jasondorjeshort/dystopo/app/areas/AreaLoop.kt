package io.github.jasondorjeshort.dystopo.app.areas

import android.util.Log
import io.github.jasondorjeshort.dystopo.app.AppSettings
import io.github.jasondorjeshort.dystopo.app.blocks.BlockGather
import io.github.jasondorjeshort.dystopo.app.blocks.BlockMigration
import io.github.jasondorjeshort.dystopo.app.DystopoApp
import io.github.jasondorjeshort.dystopo.app.Foreground
import io.github.jasondorjeshort.dystopo.app.online.DirectSources
import io.github.jasondorjeshort.dystopo.app.online.OnlineFetcher
import io.github.jasondorjeshort.dystopo.app.online.OnlineService
import io.github.jasondorjeshort.dystopo.app.packs.MapFiles
import io.github.jasondorjeshort.dystopo.app.routing.AreaRouting
import io.github.jasondorjeshort.dystopo.app.routing.RoutePieces
import io.github.jasondorjeshort.dystopo.app.terrain.PointRead
import io.github.jasondorjeshort.dystopo.areas.AreaAsk
import io.github.jasondorjeshort.dystopo.areas.AreaOfInterest
import io.github.jasondorjeshort.dystopo.areas.BlockKey
import io.github.jasondorjeshort.dystopo.areas.BlockLayer
import io.github.jasondorjeshort.dystopo.areas.BlockNeed
import io.github.jasondorjeshort.dystopo.areas.BlockRefreshPlan
import io.github.jasondorjeshort.dystopo.areas.BlockSet
import io.github.jasondorjeshort.dystopo.areas.Cells
import io.github.jasondorjeshort.dystopo.areas.NeedsNewerApp
import io.github.jasondorjeshort.dystopo.areas.RefreshAllowance
import io.github.jasondorjeshort.dystopo.areas.Want
import io.github.jasondorjeshort.dystopo.geo.WebMercator
import io.github.jasondorjeshort.dystopo.packs.PackBounds
import io.github.jasondorjeshort.dystopo.routing.RoadsLayer
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.floor

/**
 * T573a (ADR 0089): the app's one [Reconciler], and what it is wired to. Everything that fetches or renews an area goes through it: a tap
 * ([start]), the app's opening and the system's job ([asked]), the back-off's timer.
 *
 * Its state is on the disk: the taps ([ASKS]), the ledger by block ([LEDGER]) and the releases ([RELEASES]), beside the block store, where Android's
 * backup does not reach: another phone has other blocks.
 *
 * `GET /areas/download` `loop` ([json]).
 */
internal object AreaLoop {
    private const val TAG = "DystopoLoop"
    const val ASKS = "asks.json"
    const val LEDGER = "blocks.ledger"
    const val RELEASES = "releases"

    /** The tiles asked for at once. */
    private const val TILES = 6
    private const val IDLE_S = 30L

    private val app: DystopoApp get() = DystopoApp.instance
    private val service: OnlineService get() = OnlineService.get(app)
    private fun file(name: String) = File(app.noBackupFilesDir, name)

    private val thread = Executors.newSingleThreadExecutor { r -> Thread(r, "area-loop").apply { isDaemon = true } }
    private val pool = ThreadPoolExecutor(TILES, TILES, IDLE_S, TimeUnit.SECONDS, LinkedBlockingQueue()) { r -> Thread(r, "area-tiles").apply { isDaemon = true } }.apply { allowCoreThreadTimeOut(true) }

    private val asks by lazy { Asks(file(ASKS)) }
    private val records by lazy { LoopRecords(Areas.loopBook, App, asks) }
    private val progress = LoopProgress({ loop.standing(it) })
    private val jobs = LoopJobs(progress, Around)
    private val pace = Pace(later = { at -> ResumeCheck.schedule(at, System.currentTimeMillis()) })
    private val maps = LoopMaps(::mounted, ::grounds)
    private val taps by lazy { LoopTaps(Areas.loopBook, App, records) { id, by, with, update -> loop.tap(id, by, with, update) } }

    /** For a full phone, tiles that were only looked at make room; not while their index is still read, which would keep the list waiting. */
    private val releases by lazy {
        ReleaseLog(file(RELEASES), Areas.releaseList, wake = { wake("release") }, evict = { bytes -> service.cache.let { if (it.ready) it.evictOldest(bytes) } })
    }

    /** Counts the runs, for whoever keeps what [standing] said. */
    private val runs = AtomicInteger()

    private val loop: Reconciler by lazy {
        val s = service
        Reconciler(
            s.blocks, s.heldReader, records, releases, asks, BlockLedger(file(LEDGER)),
            source = ::source, dropLoose = { keys -> keys.forEach { s.cache.remove(it) } }, day = Day, maps = maps::copies, view = ::view, focus = ::focus, dateOf = ::dateOf,
            before = { k -> if (jobs.job?.auto == true) RoutePieces.reached(k.layer.route, k.z, k.x, k.y) }, room = ::room, pool = pool, pace = pace, told = { Log.i(TAG, it) },
            givenUp = { MapFiles.files.isGivenUp(it) }, // T585
            execute = { r -> thread.execute { r.run(); over() } },
        )
    }

    // ---- What the app does ----

    /**
     * The user, or the app ([by]), asks for [area]; what [AreaDownload.start] answers. A new area is on the list at once and brings the roads for long
     * routes of its countries, if the user asked for it: they come [with] it and spend its grant. [of]: the ask is that row's own; once that row has
     * left the list it starts nothing, and says so. T625: [update]: it is an Update's tap, which renews also what is only old by age; false: one that brings
     * what is lacking alone, as a Save does and any tap on a new area; null: as the last one that did not get done, or where nothing is lacking.
     */
    fun start(area: AreaOfInterest, name: String?, tripId: String?, contours: Boolean, by: Asks.By, with: String? = null, of: String? = null, update: Boolean? = null): Map<String, Any?> {
        val fetcher = service.fetcher ?: throw IllegalStateException(AreaDownload.NO_SOURCE)
        var old: Areas.Record? = null
        val now = System.currentTimeMillis()
        val today = java.time.LocalDate.now()
        fun made(all: List<Areas.Record>): Areas.Record {
            val was = recordFor(all, area, of).also { old = it }
            check(of == null || was != null) { LoopTaps.CHANGED } // T575: nor does it go to a second row of the same ground
            check(was?.opaque == null) { "area ${was?.name}: ${NeedsNewerApp.USER_SENTENCE}" }
            return askedRecord(was, area, name ?: area.name ?: was?.name ?: defaultName(area, today), fetcher.server, now, tripId, contours)
        }
        val first = made(Areas.all())
        gate.tapped()
        val r = taps.start(first, by, counted = service.cache.ready && !AreaDownload.onMainThread(), with = with, there = old != null, update = update, made = ::made)
        Log.i(TAG, "area ${r.name}: asked for by the ${by.key}")
        if (by == Asks.By.USER) {
            handOver(AreaDownload.TRIGGER_USER, r)
            if (old?.let(AreaDownload::neverStarted) != false) RoadsRows.afterAreaStart(area, r.id)
        }
        return answer(r)
    }

    private fun answer(r: Areas.Record): Map<String, Any?> {
        val behind = at?.takeIf { it != r.id } ?: if (service.cache.ready) null else AreaDownload.QUEUED_BEHIND_COUNT
        if (behind != null) return linkedMapOf("kind" to r.area.kind, "queued" to r.id, "behind" to behind, "position" to waiting.indexOf(r.id) + 1)
        val j = AreaDownload.job?.takeIf { it.id == r.id && it.running } ?: AreaDownload.Job(r.id, r.name, r.area, r.source.orEmpty(), r.contours, isNew = r.isNew)
        return linkedMapOf("kind" to r.area.kind, "download" to j.json())
    }

    private fun handOver(trigger: String, r: Areas.Record) {
        runCatching { DownloadWorker.handOver(app, trigger, r.name to r.estimateBytes) }.onFailure { Log.w(TAG, "the download chain could not be enqueued", it) }
    }

    /** T625: [act] puts area [id] on the list and taps it at its end; till then it does not go on by itself ([Reconciler.beforeTap]). */
    fun <T> beforeTap(id: String, act: () -> T): T = loop.beforeTap(id, act)

    /** The user cancels [id], or whichever area is at work; false: it is neither at work nor waiting for its turn. */
    fun cancel(id: String?): Boolean {
        val of = id ?: at ?: return false
        if (at != of && asks.of(of) == null) return false
        loop.cancel(of)
        jobs.stop(of)
        return true
    }

    /** Takes the tap of [id] back that waits for its turn; an unfinished area is cancelled with it, or it would go on by itself. False: none waits. */
    fun unqueue(id: String): Boolean {
        if (at == id || asks.of(id) == null) return false
        val r = Areas.get(id)
        if (r == null || r.isWhole) loop.end(id, left = true) else loop.cancel(id)
        return true
    }

    /** The user cancels [id], which is unfinished and neither at work nor waiting: it does not go on by itself. */
    fun cancelIdle(id: String) = loop.cancel(id)

    /** The roads row [row] is asked for with the tap on [area] too, where another area's tap brought it: it goes on although that one is cancelled or removed. False: none did. */
    fun joins(row: String, area: String): Boolean = (asks.of(row)?.with != null || asks.hasEnded(row)) && loop.tap(row, Asks.By.APP, with = area)

    /** The user cancelled or removed [id] while its rows were still looked up. */
    fun endBrought(id: String) = loop.end(id)

    /** [id] has left the list. */
    fun removed(id: String) {
        loop.removed(id)
        jobs.stop(id)
    }

    /** [Areas.letGo]'s act; its caller deletes what it let go ([free]) and then gives it back ([giveBack]). Not called with a lock held. */
    fun act(kind: ReleaseLog.Kind, record: String, owner: String?, files: BlockSet?, done: () -> Unit, change: (List<Areas.Record>) -> List<Areas.Record>): ReleaseLog.Outcome =
        releases.act(kind, record, owner, files, byCaller = true, done = done, change = change)

    /** T585: the blocks [files] and the trunk files of [owner], a file's area that has left the list, go; false where that could not be written down. */
    fun release(owner: String, files: BlockSet): Boolean = releases.release(ReleaseLog.Kind.FILE, files, owner = owner) is ReleaseLog.Outcome.Done

    /** Deletes what [e] let go, as far as no area wants it now; the tiles that went. Not on the UI thread, nor with a lock held. */
    fun free(e: ReleaseLog.Entry, onChunk: (deleted: Int, total: Int) -> Unit): Int = loop.carry(e, onChunk)

    /** T576: an act's blocks are still to be deleted. */
    val isReleasing: Boolean get() = releases.open.isNotEmpty()

    /** The caller of the act that wrote [e] has ended, by whatever it was: the loop deletes what he left. */
    fun giveBack(e: ReleaseLog.Entry) = releases.giveBack(e)

    /**
     * Storage's Remove: [unused], the blocks that no area used when its confirmation counted them; one that an area wants by now stays. Written down
     * first, so that a kill does not leave the half of it. The tiles that went.
     */
    fun freeUnused(unused: BlockSet, onChunk: (deleted: Int, total: Int) -> Unit = { _, _ -> }): Int = when (val out = releases.release(ReleaseLog.Kind.STORAGE, unused, byCaller = true)) {
        is ReleaseLog.Outcome.Done -> out.entry?.let { free(it, onChunk) } ?: 0
        is ReleaseLog.Outcome.Failed -> throw IllegalStateException(NOTHING_CHANGED, out.why)
        ReleaseLog.Outcome.Unreadable -> throw IllegalStateException("the area list could not be read whole")
    }

    /** The area [from] is on the list as [to] now. */
    fun renamed(from: String, to: String) {
        runCatching { asks.rename(from, to) }.onFailure { Log.w(TAG, "the tap of $from did not go along to $to", it) }
    }

    /** The system wants it to stop; whether an area was at work. */
    fun pause(): Boolean {
        val was = at != null
        loop.pause()
        jobs.stop()
        return was
    }

    /** The resume check's [triggers]: the app's opening, a new day, the system's job, a timer. */
    fun asked(triggers: List<String>) {
        val why = triggers.joinToString(", ")
        when {
            triggers.any { it in ResumeCheck.USER_PRESENT } -> loop.opened()
            AutoRefresh.TRIGGER_MIDNIGHT in triggers -> loop.newDay()
            triggers.any { it in ResumeCheck.SKIP_WAIT } -> wake(why, Reconciler.Waker.JOB)
            else -> wake(why)
        }
    }

    fun wake(why: String, by: Reconciler.Waker = Reconciler.Waker.OTHER) = loop.wake(why, by)

    /** The user allows the offline maps more room: what the budget refused goes on. From any thread, the one that draws too. */
    fun budgetRaised() = thread.execute { wake("budget", Reconciler.Waker.USER) }

    // ---- How it stands ----

    /** The area at work. */
    val at: String? get() = loop.at

    /** A run is under way or about to begin. */
    val busy: Boolean get() = loop.busy

    /** The areas whose tap waits for its turn; not one that has spent its grant of the public host. */
    val waiting: List<String> get() = Areas.all().mapTo(HashSet()) { it.id }.let { all -> waitingTaps(asks.all, at) { it in all && maySpend(it) } }

    private fun maySpend(id: String) = !App.public || asks.left(id, Reconciler.HOST)

    /** When the back-off lets it ask again; null: it may. */
    val opensAt: Long? get() = pace.opensAt

    /** The system stopped it, and neither the user nor the system's job began it again. */
    val isStopped: Boolean get() = loop.isStopped

    /** What it waits for before it asks its source. */
    val waitsFor: LoopGate.Wait? get() = gate.waitsFor

    /** What went wrong outside an area; null: nothing. */
    val trouble: String? get() = loop.trouble
    val round: Int get() = runs.get()

    /** How [r] stands by its blocks. */
    fun standing(r: Areas.Record): AreaStanding? = loop.standing(r.id)

    /** The blocks [id] asks for, with how each stands; of these [isHeldBack] three runs failed on. */
    fun blocksOf(id: String): List<BlockNeed> = loop.blocksOf(id)
    fun isHeldBack(key: BlockKey): Boolean = loop.isHeldBack(key)

    /** The blocks that [ask] means of the source in use, and what a pass over them would bring now ([Reconciler.cost]: not on a thread that draws). */
    fun asked(ask: AreaAsk): BlockSet = loop.asked(ask)
    fun cost(ask: AreaAsk, instead: String? = null, update: Boolean? = null): LoopApp.Cost = loop.cost(ask, instead, update)

    /** T625: an Update of [id] is not done ([Asks.isUpdating]): what its next tap goes on with. */
    fun isUpdating(id: String): Boolean = asks.isUpdating(id)

    /** T575: whether something that [ask] asks for is not on the phone ([Reconciler.lacks]). */
    fun lacks(ask: AreaAsk): Boolean = loop.lacks(ask)

    /** For a debug route: what the automatic refresh would fetch now ([Reconciler.planned]), and that [keys] are held back. */
    fun planned(anyway: Boolean): Pair<BlockRefreshPlan, Map<String, Int>>? = loop.planned(anyway)
    fun holdBack(keys: Collection<BlockKey>) = loop.holdBack(keys)

    /** T573c: whether the roads row [id] came with an area, and nobody has asked for it by itself since ([Asks.cameWith]). */
    fun cameWithAnArea(id: String): Boolean = asks.cameWith(id)

    /** Whether a tap on [id] is stored that it goes on with. */
    fun isTapped(id: String): Boolean = asks.of(id) != null && maySpend(id)

    fun json(): Map<String, Any?> = linkedMapOf(
        "at" to at, "busy" to busy, "stopped" to isStopped, "waitsFor" to waitsFor?.name?.lowercase(), "building" to jobs.building, "opensAt" to opensAt, "runs" to runs.get(), "trouble" to trouble,
        "taps" to asks.all.map { linkedMapOf("area" to it.area, "by" to it.by.key, "at" to it.atMs, "with" to it.with, "also" to it.also) },
        "choose" to loop.choosing.json(), "unsettled" to loop.settling.json(),
        "releases" to releases.open.map { linkedMapOf("kind" to it.kind, "area" to it.record, "at" to it.at, "blocks" to it.blocks.walk().count()) },
    )

    // ---- What it is wired to ----

    private val gate = LoopGate(
        building = { jobs.building != null },
        mayAsk = { mayStartHere(Foreground.started, DownloadWorker.networkUsable()) },
        counted = ::counted,
        known = { service.fetcher?.let(::versionsKnown) == true },
        ask = { service.fetcher?.let { it.retryNow(); it.checkVersions() } },
        later = { ms -> ResumeCheck.scheduleRefresh(ms, AutoRefresh.TRIGGER_READY, System.currentTimeMillis() + ms) },
    )

    @Volatile private var askedCount = false

    /** The tile cache's index and the ledger by cell are read; else their end wakes the loop. */
    private fun counted(): Boolean {
        val s = service
        if (s.cache.ready && s.cells.ready) return true
        if (!askedCount) {
            askedCount = true
            s.cache.whenReady("area-loop") {
                s.cells.awaitLoaded(LEDGER_WAIT_MS)
                askedCount = false
                wake("counted")
            }
        }
        return s.cache.ready
    }

    private const val LEDGER_WAIT_MS = 30_000L

    private class Made(val fetcher: OnlineFetcher, val deepest: Int, val source: OnlineSource)

    @Volatile private var made: Made? = null

    private fun source(): LoopSource? {
        val s = service
        val f = s.fetcher ?: return null
        val direct = f.server == DirectSources.SERVER
        val deepest = if (direct) maxOf(s.direct.maxZoom, s.direct.downloadMaxZoom) else BlockLayer.ELEVATION.deepest
        made?.takeIf { it.fetcher === f && it.deepest == deepest }?.let { return it.source }
        val source = OnlineSource(
            f, ready = { gate.ready().also { if (it) records.waitForTaps() } },
            drop = { route, path -> Areas.cacheKeys(route, path, held = false).forEach(s.cache::remove) },
            coarse = { route, path, got -> direct && s.direct.dropCoarseCopy(f, route, path, got) }, deepest = deepest,
            around = { gather -> if (direct) s.direct.exempt(gather) else gather() },
            told = { t, got -> heard(jobs.job, t, got, progress, records, stop = loop::overBudget) },
        )
        return source.also { made = Made(f, deepest, it) }
    }

    private object Day : LoopDay {
        override fun allowance() = RefreshCount.now().let { RefreshAllowance(AppSettings.updateAutomatically, RefreshCount.limitBytes(), RefreshCount.usedToday(it), RefreshCount.localDay(it)) }
        override fun reached() = RefreshCount.reached()
        override fun count(bytes: Long) = RefreshCount.add(bytes)
    }

    /** What the disk of the block store has left. */
    private fun room(): Long = generateSequence(service.blocks.root.absoluteFile) { it.parentFile }.first { it.exists() }.usableSpace

    private fun dateOf(t: BlockGather.Tile): Long? =
        service.cells.records(Cells.keyOf(t.copy.substringBefore('/'), t.key.layer.route, t.z, t.x, t.y)).firstOrNull { it.version == t.copy.substringAfter('@', "") }?.fetchedAtMs?.takeIf { it > 0 }

    @Volatile private var open: Pair<Any, AreaStandings.Maps>? = null

    private fun mounted(): AreaStandings.Maps? {
        val tiles = runCatching { app.tiles }.getOrNull()?.takeIf { it.packs.regions.isNotEmpty() } ?: return null
        return open?.takeIf { it.first === tiles }?.second ?: MountedMaps(tiles, PackBounds(-180.0, -90.0, 180.0, 90.0)).also { open = tiles to it }
    }

    @Volatile private var ground: Pair<Any, List<PackBounds>>? = null

    private fun grounds(): List<PackBounds> {
        val all = Areas.list
        return ground?.takeIf { it.first === all }?.second
            ?: all.filter { it.pinned && keptAsk(it) != null && !RoadsLayer.roadsOnly(it.area) }.map { it.area.bounds }.also { ground = all to it }
    }

    /** The middle of the map: latitude, longitude; null while there is no map. */
    private fun middle(): Pair<Double, Double>? {
        val cam = runCatching { app.map.camera() }.getOrNull() ?: return null
        return ((cam["lat"] as? Number)?.toDouble() ?: return null) to ((cam["lon"] as? Number)?.toDouble() ?: return null)
    }

    private fun view(): Pair<Int, Int>? = middle()?.let { (lat, lon) -> BlockLayer.MAP.root.let { z -> floor(WebMercator.lonToX(lon, z)).toInt() to floor(WebMercator.latToY(lat, z)).toInt() } }

    private fun focus(): Set<String> = middle()?.let { (lat, lon) ->
        Areas.list.filter { val b = it.area.bounds; lon >= b.minLon && lon <= b.maxLon && lat >= b.minLat && lat <= b.maxLat }.mapTo(HashSet()) { it.id }
    }.orEmpty()

    /** A run is over: the days that the automatic refresh still takes, and the next one's timer while the app stays open. */
    private fun over() {
        runs.incrementAndGet()
        if (loop.busy) return
        runCatching {
            val days = loop.days()
            AutoRefresh.days = days
            if (days.values.any { it >= 2 }) RefreshCount.now().let { now -> RefreshCount.nextMidnight(now).let { ResumeCheck.scheduleRefresh(it - now, AutoRefresh.TRIGGER_MIDNIGHT, it) } }
        }.onFailure { Log.w(TAG, "the days of the refresh", it) }
        loop.trouble?.let { Log.w(TAG, "the run broke off: $it") }
        ResumeCheck.settled()
    }

    private object App : LoopApp {
        override fun want(r: Areas.Record): Want = Areas.wantOf(r)
        override fun pending(id: String): Boolean = BlockMigration.pending(id)
        override fun files(id: String): BlockSet? = MapFiles.blocksOf(id) // T585
        override val budgetMb: Long get() = AppSettings.pinnedCacheMb
        override val pinnedBytes: Long get() = Areas.budgetBytes()
        override fun cost(r: Areas.Record, update: Boolean?): LoopApp.Cost = keptAsk(r)?.let { loop.cost(it, update = update ?: if (isUpdating(r.id)) true else null) } ?: LoopApp.Cost(0L)
        override fun held(r: Areas.Record) = loop.standing(r.id).let { LoopApp.Held(Areas.countBytes(r) ?: r.bytes, it?.tilesHeld?.toInt() ?: 0, it?.tilesDone?.toInt() ?: 0, it?.bytesLeft ?: 0L) }

        override val server: String? get() = service.fetcher?.server
        override val public: Boolean get() = server == DirectSources.SERVER
        override fun versions(): Map<String, Map<String, String>> = service.fetcher?.currentVersions().orEmpty()
        override fun versionChanges(): Long = service.fetcher?.sourceList?.sumOf { it.versionChanges.get() } ?: 0L
        override fun began(r: Areas.Record, cause: Reconciler.Cause) = jobs.began(r, cause)
        override fun ended(id: String, r: Areas.Record?, end: Reconciler.Ended, auto: Boolean) = jobs.ended(id, r, end)
    }

    private object Around : LoopJobs.Around {
        override val source: String get() = service.fetcher?.server.orEmpty()

        override fun begins(j: AreaDownload.Job) {
            RoutePieces.refreshing(j.id, auto = j.auto) // T578b: before a tile changes
            AreaDownload.job = j
            Areas.get(j.id)?.let { if (Areas.manifest(it.id) == null) keepManifest(it, if (it.raise == null) it.area else it.heldArea) }
            // At a tap this was done with the tap; it is done again for one that waited, or came before this process.
            Areas.get(j.id)?.let { handOver(if (j.trigger == AreaDownload.TRIGGER_USER) LoopJobs.TRIGGER_RESUME else j.trigger, it) }
        }

        override fun renewed(r: Areas.Record, newElevation: Boolean, gone: Set<String>) {
            val fetcher = service.fetcher ?: return
            val dropped = AreaDownload.dropOld(r, fetcher, newElevation, gone)
            jobs.job?.refreshDropped = dropped
            Log.i(TAG, "area ${r.name} renewed: $dropped old tiles deleted")
        }

        override fun contours(j: AreaDownload.Job) = AreaDownload.makeContours(j, pool)

        override fun over(j: AreaDownload.Job, r: Areas.Record?, end: Reconciler.Ended) {
            RoutePieces.refreshed(j.id, auto = j.auto) // T578b: an automatic refresh's blocks wait a day for their routes
            service.cells.flush(sync = true)
            if (j.auto) RefreshCount.flush()
            if (r != null) Areas.markBlocks(j.id, end.looseLeft)
            if (r != null && r.isWhole && r.raise == null && j.state == "done") {
                keepManifest(r, r.area)
                // What an earlier app's runs of a part of it left.
                for (f in listOf(Areas.raiseManifestFile(r.id), AreaDownload.updateManifestFile(r.id), AreaDownload.partManifestFile(r.id), AreaDownload.fetchedFile(r.id))) f.delete()
                j.standing?.let { s -> Areas.get(r.id)?.let { AreaCounts.finished(it, s) } } // T618: after all that a count goes by is written
            }
            // T434 (ADR 0073, ADR 0071): the roads for long routes are made anew where a run saved z7 tiles.
            if (j.state == "done" && j.area.osmZooms()?.contains(RoadsLayer.ZOOM) == true) {
                runCatching { AreaRouting.Roads.changed(app) }.onFailure { Log.w(TAG, "the roads graph's trigger failed", it) }
            }
            AreaDownload.isOver(j)
            if (MapFiles.files.all().any { it.updating == j.id }) MapFiles.wake() // T585: the file it takes the place of
            Log.i(TAG, "area ${j.name}: ${j.state} (${end.reason.name.lowercase()}), ${j.fetched.get()} fetched, ${j.cached.get()} cached, ${j.failed.get()} failed, ${j.bytes.get()} bytes, ${end.left ?: "?"} left, ${end.edges} at the edge, ${j.finishedAt - j.startedAt} ms")
        }

        override fun lookAgain() = PointRead.forget()

        /** The loop goes by the blocks; the share in the list, the sizes and a phone nearby still go by an area's list of tiles. */
        private fun keepManifest(r: Areas.Record, of: AreaOfInterest) {
            val m = AreaDownload.localManifest(of, r.source).copy(id = r.id)
            Areas.saveManifest(service.fetcher?.serverKey?.let { r.versions[it] }?.let { m.copy(versions = it) } ?: m)
        }

        override fun follow(id: String, done: Boolean, next: () -> Unit) = DownloadWorker.afterDownload(id, done, next)
        override fun wake() = AreaLoop.wake("built", Reconciler.Waker.OTHER)
        override fun counted() = AreaRouting.counted("a look at an area")
    }
}
