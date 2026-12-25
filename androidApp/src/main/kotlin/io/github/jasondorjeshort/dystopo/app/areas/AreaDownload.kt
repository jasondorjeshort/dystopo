package io.github.jasondorjeshort.dystopo.app.areas

import android.util.Log
import io.github.jasondorjeshort.dystopo.app.DystopoApp
import io.github.jasondorjeshort.dystopo.app.firstrun.CleartextPolicy
import io.github.jasondorjeshort.dystopo.app.online.DirectSources
import io.github.jasondorjeshort.dystopo.app.online.Fetch
import io.github.jasondorjeshort.dystopo.app.online.OnlineFetcher
import io.github.jasondorjeshort.dystopo.app.AppSettings
import io.github.jasondorjeshort.dystopo.app.online.OnlineService
import io.github.jasondorjeshort.dystopo.app.online.OnlineTiles
import io.github.jasondorjeshort.dystopo.app.storage.ReplaceFile
import io.github.jasondorjeshort.dystopo.areas.AreaDetail
import io.github.jasondorjeshort.dystopo.areas.AreaLimit
import io.github.jasondorjeshort.dystopo.areas.AreaManifest
import io.github.jasondorjeshort.dystopo.areas.AreaOfInterest
import io.github.jasondorjeshort.dystopo.areas.AreaParts
import io.github.jasondorjeshort.dystopo.areas.AreaPins
import io.github.jasondorjeshort.dystopo.areas.AreaShape
import io.github.jasondorjeshort.dystopo.areas.AssetItem
import io.github.jasondorjeshort.dystopo.areas.CellFreshness
import io.github.jasondorjeshort.dystopo.areas.CellKey
import io.github.jasondorjeshort.dystopo.areas.CellProgress
import io.github.jasondorjeshort.dystopo.areas.CellSet
import io.github.jasondorjeshort.dystopo.areas.CellStatus
import io.github.jasondorjeshort.dystopo.areas.Cells
import io.github.jasondorjeshort.dystopo.areas.HeldTiles
import io.github.jasondorjeshort.dystopo.areas.WantUnion
import io.github.jasondorjeshort.dystopo.areas.DetailChange
import io.github.jasondorjeshort.dystopo.areas.LocalItem
import io.github.jasondorjeshort.dystopo.areas.ManifestItem
import io.github.jasondorjeshort.dystopo.areas.TileCover
import io.github.jasondorjeshort.dystopo.areas.TileRow
import io.github.jasondorjeshort.dystopo.areas.TileSet
import io.github.jasondorjeshort.dystopo.areas.TilesItem
import io.github.jasondorjeshort.dystopo.packs.PackBounds
import io.github.jasondorjeshort.dystopo.pmtiles.MiniJson
import java.io.IOException
import java.util.concurrent.Executors
import java.util.concurrent.Semaphore
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * T75: downloads an area of interest. A box is "Download this region" ([OnlineService.region], a pack built on the
 * server or on the phone, then recorded in [Areas]); a corridor is fetched tile by tile into the online tile cache:
 *
 * 1. The manifest: `POST <server>/area` (the server's tile lists for the corridor) when a server is set, else (no
 *    server, or a server without `/area`) the same lists made here ([localManifest]).
 * 2. Every DEM and vector tile of the manifest goes through the online fetcher (the same path the map uses, so the
 *    map later finds them in the cache with the network off), six at a time, low zooms first. Tiles a pack already
 *    holds are skipped; tiles already cached are not fetched again, so running the download again resumes it.
 *    Each fetched tile is checked (a DEM tile must be a PNG, a vector tile must not fail to unzip); a bad one is
 *    dropped from the cache and counted under `invalid`. Failed tiles are tried once more at the end.
 * 3. With `contours`, the contour tiles of the corridor are made and cached too (they are otherwise made on the
 *    phone when first shown, from the cached DEM, also offline).
 *
 * The area is pinned from the start, so nothing fetched for it is evicted while it downloads. One job at a time;
 * [json] is the progress (`GET /areas/download`).
 *
 * T95: [plan] is the manifest, its size and the pinned budget check before anything starts (the trip's Offline
 * button shows it and refuses a download over the budget). A download fetches the current version of every tile
 * (`fresh`), so running it again on an area older than its source ("Update") refreshes it: when it completes with
 * nothing failed and no version change on the way, the area records the versions it now holds, the tiles of its old
 * version that no other pin holds are deleted, and so are the contour and shade tiles made in it at the current
 * version (they may have been made from the old DEM the pin served).
 *
 * T140 (ADR 0041 §3): a polygon is fetched the same way. Its [plan] (and a disc's, the one-point corridor) is the phone's
 * own manifest, with the size line, the time from the last completed download and the less-detail alternative; the
 * server is asked once, at Download, and a server that does not read polygons (no `polygon` in `GET /area`'s `shapes`,
 * or a 400 starting "kind must be") leaves the manifest to the phone. Over the pinned budget, a drawn area or a disc says
 * its size, what is in use and the remedies ([areaBudgetError]).
 *
 * T152 (ADR 0041 §3, its T152 note): the heap is no size limit. The manifest's tile sets are rows ([TileSet]), and the
 * download walks them row by row ([AreaManifest.walk], [TileRow]: zoom, then route, then row) with at most [IN_FLIGHT]
 * tiles queued, so nothing it holds grows with the area: the plan always carries its estimate (tiles times
 * [AreaManifest.estimate]), says when the area passes the tile cache index's comfortable size ([AreaLimit.pastHeap],
 * `pastHeapLimit`) and Download proceeds; the pinned budget is the one limit. `GET /areas/download` `rows` shows the
 * walk: rows planned, started and whole, the row being fetched and the last row of the whole prefix. Failed tiles are
 * kept as row sets per route and zoom and walked again at the end. In direct mode the download is exempt from the
 * sources' session cap ([DirectSources.exempt]).
 *
 * T151 ([ResumeCheck]): the record keeps a cursor ([DownloadCursor]: the last row of the whole prefix and the failed tiles
 * in the rows through it), saved every [CURSOR_SAVE_MS] and when the run ends; a start of an unfinished (or cancelled) area
 * over its saved manifest walks the failed tiles and then the rows after the cursor, counting the rest as done, unless the
 * source's versions moved on since. The walk stops as stalled after [STALL_TILES] tiles in a row could not be fetched (the
 * network stopped answering; the record says so and the resume check picks it up later) or [MAX_FAILED_TILES] in a run.
 * [cancel] keeps the user's cancel in the record at once. A budget refusal at the start is a [BudgetRefused].
 *
 * T156 ([DownloadWorker], ADR 0046): every start hands the download over to the WorkManager chain ([DownloadWorker.handOver]:
 * a tap replaces the chain so its worker runs now and shows the notification, any other start keeps the chain there is). The
 * worker watches the job and keeps the process alive; when the system stops the worker with the app in the background,
 * [pause] ends the walk like a stall (the cursor saved, the record partial, not counted as a failure) and the chain runs it
 * again from the cursor. [Job.handedOn] tells the worker that the run's end, its record and the resume check's request are done.
 *
 * T369 (the public vector source's terms, ADR 0060's owner paragraph): with no server set, a download takes at most
 * [AreaLimit.DIRECT_MAX_TILES] vector tiles and [AreaLimit.DIRECT_MAX_BYTES] of them. The plan's vector count refuses a start
 * over the first ([Plan.capRefusal], [capRefusalLine]) on every start, the user's and the resume check's: a record already on
 * the phone keeps its tiles, says the sentence and is not resumed by itself ([AutoResume.STOP_CAP]). The bytes are counted as
 * the vector tiles are fetched, and a run that reaches the second stops there ([Job.capStopped], [CAP_STOPPED]: partial, its
 * tiles kept, not resumed by itself). With a server set neither applies.
 *
 * T386 (a saved area's detail, [changeDetail]): a lower re-keys the record and frees the dropped zooms ([Areas.applyDetail]); a
 * raise re-keys it with its [Areas.Record.Raise] and downloads the added tiles alone: [start] of such a record takes its raise
 * manifest ([Areas.raiseManifest]) as the job's ([Job.raise]), so the cap counts only those ([raiseCapRefusalLine]), its own
 * bytes are not counted against the budget twice, and the run's end ([raiseEnded]) counts the area's bytes again. A raise left
 * for later is not resumed by itself ([ResumeCheck]).
 *
 * T407 (a large area's Update, the owner's three choices): (1) a queued start ([startOrQueue], T406) refused at its turn (the
 * cap, the budget) says why on its row and the next one runs ([startQueued]), and the resume check tries the next ready record
 * when one is refused ([ResumeCheck]). (2) An Update needed only for the
 * elevation ([elevationOnlyUpdate]: the area is older in `dem` alone, as T398's content version made every area from before it)
 * fetches the area's DEM tiles alone ([demOnlyManifest], kept as `<id>.update.json` for its cursor): no vector tile, so the
 * public vector source's cap counts none; exempt from the session data limit as every download is ([run]); resumed from its
 * cursor and run by the chain in the background as any download; the area stays whole meanwhile ([Areas.keptWhole]), and its end
 * ([elevationEnded]) records the new versions and drops the old elevation ([refreshed]). (3) A lower of detail ([changeDetail])
 * frees the deeper tiles with no source or network; a raise downloads the added tiles alone, under the cap and the budget.
 *
 * T413 (the owner on v0.1.48: the large area still could not be updated): (2) held only for a record left done. One that a run of
 * the whole area left stopped (v0.1.47's cap refusal, then a Retry or a queued start, partial, failed, cancelled) went the whole
 * area's way, over its whole manifest or its cursor, and the cap refused it again at every turn. [elevationOnly] now takes such a
 * record the elevation's way too once its vector tiles are held ([vectorHeld], counted in the cache's index), and the list reads it
 * Update available ([OfflineMapList.Inputs.elevationBehind]).
 */
object AreaDownload {
    private val app: DystopoApp get() = DystopoApp.instance

    class Job(
        val id: String, val name: String, val area: AreaOfInterest, val source: String, val contours: Boolean, val planned0: AreaManifest? = null, val isNew: Boolean = true,
        /** T151: what started it: [TRIGGER_USER], or the resume check's triggers ([ResumeCheck]). */
        val trigger: String = TRIGGER_USER,
        /** T151: the record's cursor it may resume from (over [planned0], the saved manifest); dropped when the source's versions moved. */
        val cursor0: DownloadCursor? = null,
        /** T386: a raise of detail: [planned0] is the added tiles alone ([Areas.raiseManifest]), the record's bytes are counted again after. */
        val raise: Boolean = false,
        /** T407: an Update needed only for the elevation: [planned0] is the area's DEM tiles alone ([updateManifest]), no vector tile. */
        val demOnly: Boolean = false,
        /** T417: one part (0-based) of an area in parts: [planned0] is that part's tiles ([partManifestFile]); null for a whole area. */
        val part: Int? = null,
        /** T417: the area's parts ([Areas.Record.Parts.count]). */
        val partsCount: Int = 1,
        /** T417: the whole area's estimated bytes, what a part's budget check counts (the budget sees the area as one). */
        val wholeBytes: Long? = null,
    ) {
        @Volatile var state = "starting" // starting, manifest, tiles, retry, contours, done, partial, failed, refused, cancelled
        /** T95: what the area held before and after (versions per source), and the tiles deleted after a refresh. */
        @Volatile var versionsBefore: Map<String, Map<String, String>>? = null
        @Volatile var versionsAfter: Map<String, Map<String, String>>? = null
        @Volatile var refreshDropped: Int? = null
        /** T95: the record's state before this run (kept when the budget refuses it). */
        @Volatile var stateBefore: String? = null
        @Volatile var error: String? = null
        @Volatile var cancelled = false
        @Volatile var manifest: AreaManifest? = null
        @Volatile var manifestFrom: String? = null
        /** T152: why the server's manifest was not used (its 413), when the phone made it instead. */
        @Volatile var serverNote: String? = null
        val planned = AtomicInteger()
        val done = AtomicInteger()
        val fetched = AtomicInteger()
        val cached = AtomicInteger()
        val inPacks = AtomicInteger()
        val missing = AtomicInteger()
        val failed = AtomicInteger()
        val invalid = AtomicInteger()
        val bytes = AtomicLong()
        /** T95: bytes of the tiles found already cached (with [bytes], the area's tiles on the phone after a whole run). */
        val cachedBytes = AtomicLong()
        val contourTiles = AtomicInteger()
        val startedAt = System.currentTimeMillis()
        @Volatile var manifestMs: Long? = null
        @Volatile var finishedAt = 0L
        val running get() = state !in setOf("done", "partial", "failed", "refused", "cancelled")

        /** T152: the walk's rows ([TileRow]): planned, started, whole, the row being fetched and the last of the whole prefix. */
        val rowsPlanned = AtomicInteger()
        val rowsStarted = AtomicInteger()
        val rowsDone = AtomicInteger()
        @Volatile var rowNow: TileRow? = null
        /** T152: the rows of the walk before this index are all whole; [lastWhole] is the last of them (where a resume may start after). */
        @Volatile var wholePrefix = 0
        @Volatile var lastWhole: TileRow? = null

        /** T151: the cursor this run resumed from (null: the whole walk), and the tiles before it counted as done. */
        @Volatile var resumedFrom: DownloadCursor? = null
        val skipped = AtomicInteger()
        /** T151: the earlier failed tiles walked again before the rows after the cursor; [againDone] once they all were. */
        @Volatile var again = 0
        @Volatile var againDone = true
        /** T151: tiles in a row that could not be fetched (reset by any tile that could), and the last reason. */
        val unavailableRun = AtomicInteger()
        @Volatile var lastUnavailable: String? = null
        /** T151: why the walk stopped early (the network stopped answering, or too many failures), and whether the network was the cause. */
        @Volatile var stalled: String? = null
        @Volatile var stalledByNetwork = false
        /** T151: tiles that failed in this run's walk so far (the cap on what the cursor keeps). */
        val failedNow = AtomicInteger()
        /** T151: the failed tiles of the walk as rows, per route and zoom (guarded by itself). */
        val failedRows = HashMap<String, HashMap<Int, TileSet>>()
        @Volatile var lastCursorSave = 0L
        /** T151: the record's bytes when this run started (earlier runs'; the cursor's saves and the end add this run's). */
        @Volatile var bytes0 = 0L
        @Volatile var cursorSaves = 0
        @Volatile var savedCursor: String? = null
        /** T156: why the worker paused the walk ([pause]); null when it was not. */
        @Volatile var pausedBy: String? = null
        /** T156: the run's end is written and the resume check asked ([DownloadWorker] waits for it before deciding the chain's next step). */
        @Volatile var handedOn = false
        // T369
        /** T369: no server set: the public vector source's cap applies to this run. */
        @Volatile var direct = false
        /** T369: the vector bytes this run fetched from the source (not those found cached), against [AreaLimit.DIRECT_MAX_BYTES]. */
        val vectorBytes = AtomicLong()
        /** T369: the largest vector tile this run fetched (the room kept for the tiles in flight). */
        val largestTile = AtomicLong()
        /** T369: the run reached [AreaLimit.DIRECT_MAX_BYTES] and stopped there. */
        @Volatile var capStopped = false
        /** T398: elevation tiles found cached as a map view's copy of z12 and rendered again to the download's depth. */
        val sharpened = AtomicInteger()
        // T464 (ADR 0074's amendment): the count is the tap's, not the run's
        /** T464: the bytes [vectorBytes] began at: the count an earlier run of the same tap kept with the cursor ([carriedCount]); 0 for a tap. */
        @Volatile var carriedBytes = 0L
        /** T464: the figure last written with the record's cursor while the run goes ([saveCount]): at or above the bytes counted. */
        @Volatile var countSaved = 0L

        fun capJson(): Map<String, Any?> = linkedMapOf(
            "direct" to direct, "vectorBytes" to vectorBytes.get(), "maxBytes" to AreaLimit.DIRECT_MAX_BYTES, "maxTiles" to AreaLimit.DIRECT_MAX_TILES,
            "vectorTiles" to manifest?.vectorTileCount, "stopped" to capStopped,
            "carriedBytes" to carriedBytes, "largestTile" to largestTile.get(), "savedBytes" to countSaved, "trigger" to trigger, // T464
        )

        /** T464: starts the count at [count] ([carriedCount]: an earlier run's of the same tap, else nothing). */
        fun carry(count: Pair<Long, Long>) {
            carriedBytes = count.first
            vectorBytes.set(count.first)
            largestTile.set(count.second)
        }
        // end T464
        // end T369
        // T443b
        /** T443b: the walk by cell of this run ([walkCells]); null for a run that walked rows (the ledger not ready: the cursor is trusted). */
        @Volatile var cells: CellRun? = null
        /** T443b: the tiles this download fetched from the network, across its runs ([FetchedLog], `<id>.fetched.json`): `refetchedBytes`. */
        @Volatile var fetchedLog: FetchedLog = FetchedLog()
        // end T443b
        // T443d
        /** T443d: the opening's automatic refresh ([TRIGGER_REFRESH]): the plan's order and the run's held-back cells tried; null for any other run. */
        @Volatile var auto: AutoWalk? = null
        /** T443d: the day's limit of automatic work was reached: the walk stopped after the cells in flight ([RefreshCount]). */
        @Volatile var limitStopped = false
        /** T443d: the payload bytes this run counted against the day ([RefreshCount.add]; automatic runs only). */
        val countedBytes = AtomicLong()
        /** T443d: the held-back cells this run walked once (an automatic run's retry, ADR 0060's Failures). */
        val heldBackWalked = AtomicInteger()

        /** T443d: an automatic refresh of an area held whole that ended short of done: the area stays whole at its versions (Saved, Update available). */
        val autoCutShort: Boolean get() = auto != null && stateBefore == "done" && (state == "partial" || state == "failed")

        fun refreshJson(): Map<String, Any?>? = auto?.let { a ->
            linkedMapOf("run" to a.run, "countedBytes" to countedBytes.get(), "limitStopped" to limitStopped, "heldBackWalked" to heldBackWalked.get(), "heldBackTried" to a.heldBackTried.size)
        }
        // end T443d

        fun json(): Map<String, Any?> {
            val now = if (finishedAt != 0L) finishedAt else System.currentTimeMillis()
            val p = planned.get()
            return linkedMapOf(
                "id" to id, "name" to name, "state" to state, "error" to error, "source" to source, "manifestFrom" to manifestFrom, "serverNote" to serverNote,
                "planned" to p, "done" to done.get(), "percent" to if (p == 0) null else Math.round(done.get() * 1000.0 / p) / 10.0,
                "fetched" to fetched.get(), "alreadyCached" to cached.get(), "inPacks" to inPacks.get(), "missing" to missing.get(),
                "failed" to failed.get(), "invalid" to invalid.get(), "sharpened" to sharpened.get(), "bytes" to bytes.get(), "contours" to contours, "contourTiles" to contourTiles.get(), // T170: contours
                "rows" to linkedMapOf(
                    "planned" to rowsPlanned.get(), "started" to rowsStarted.get(), "done" to rowsDone.get(), "wholePrefix" to wholePrefix,
                    "current" to rowNow?.json(), "lastWhole" to lastWhole?.json(), "order" to "zoom, route, y, x0",
                ),
                "estimateBytes" to manifest?.bytes, "manifestMs" to manifestMs, "elapsedMs" to now - startedAt,
                "versionsBefore" to versionsBefore, "versionsAfter" to versionsAfter, "refreshDropped" to refreshDropped, // T95
                "manifest" to manifest?.summary(),
                // T151: what started it, the cursor it resumed from, the tiles skipped, the stall, the cursor saved.
                "resume" to linkedMapOf(
                    "trigger" to trigger, "from" to resumedFrom?.json()?.minus("failed"), "skippedTiles" to skipped.get(), "failedAgain" to again,
                    "stalled" to stalled, "stalledByNetwork" to stalledByNetwork, "cursorSaves" to cursorSaves, "cursor" to savedCursor,
                    "pausedBy" to pausedBy, // T156
                ),
                "cap" to capJson(), // T369
                "raise" to raise, // T386
                "elevationOnly" to demOnly, // T407
                "part" to part?.let { linkedMapOf("part" to it + 1, "of" to partsCount, "vectorTiles" to manifest?.vectorTileCount, "maxTiles" to AreaLimit.DIRECT_MAX_TILES) }, // T417
                "cells" to cells?.json(), "fetchedLog" to fetchedLog.json(withTiles = false), // T443b
                "refresh" to refreshJson(), // T443d
            )
        }
    }

    /** T151: a start the pinned budget refuses (its sentence); an [IllegalStateException], so routes answer 409 as before. */
    class BudgetRefused(message: String) : IllegalStateException(message)

    /** T369: a start the public vector source's cap refuses ([capRefusalLine]); a 409 at the routes, as a budget refusal. */
    class CapRefused(message: String) : IllegalStateException(message)

    /**
     * T416: a start of an area on the phone that cannot be decided before the tile cache's index is whole: whether its Update
     * fetches the elevation alone ([elevationOnly], its vector tiles held) and what that adds to the budget ([replacedElevation])
     * are counted in the index. Deciding without it sent a finished area to a whole-area run, which the public map source's cap
     * refused (v0.1.50). [startOrQueue] queues the start for the count; the resume check tries again later. Nothing is recorded.
     */
    class CountRunning : IllegalStateException(COUNT_RUNNING)

    /** T416: the `behind` of a start queued until the map tiles are counted ([startOrQueue]). */
    const val QUEUED_BEHIND_COUNT = "count"
    const val COUNT_RUNNING = "the map tiles are still being counted"

    /** T369: true when the phone reads the public sources itself (no server set): the cap applies. */
    fun direct(): Boolean = OnlineService.get(app).fetcher?.server == DirectSources.SERVER

    @Volatile var job: Job? = null
        private set(j) {
            field = j
            if (j != null && Areas.get(j.id)?.let { RoadsRows.isRoadsRow(it) } != true) ownJob = j // T434
        }

    /** T434: the last download of an area that is no roads row; `GET /areas/download` reports it while the rows its tap queued run. */
    @Volatile private var ownJob: Job? = null

    /** T136: the last few downloads that ended before the current one (id, name, state, tiles), newest first: a cancelled one stays visible after the next starts. */
    private val recent = java.util.concurrent.ConcurrentLinkedDeque<Map<String, Any?>>()

    /** T140 (T136's follow-up): `recent` without the job shown above it, which ends up first in it once it finishes. */
    fun json(): Map<String, Any?>? = job?.let { cur ->
        // T434: while a roads row its area's tap queued runs, the area's own job stays the one reported, the row's beside it.
        val own = ownJob?.takeIf { it !== cur && RoadsRows.last?.get("area") == it.id && Areas.get(cur.id)?.let { r -> RoadsRows.isRoadsRow(r) } == true }
        val j = own ?: cur
        j.json() + ("recent" to recentWithout(recent.toList(), j.id, j.finishedAt)) + ("queued" to queued) + ("roadsRow" to own?.let { cur.json() })
    } // T406: queued

    /** T140, T152: the tiles the tile cache's index holds comfortably in this process's heap ([AreaLimit.maxTiles]); never a refusal. */
    fun heapTiles(): Long = AreaLimit.maxTiles(Runtime.getRuntime().maxMemory())

    fun cancel(id: String? = null): Boolean {
        val j = job ?: return false
        if (id != null && j.id != id) return false
        if (!j.running) return false
        j.cancelled = true
        // T151: the cancel is the user's and is kept in the record at once, so no trigger resumes it (even if the process ends
        // before the job does); Retry or Download again clears it.
        Areas.update(j.id) { it.copy(cancelled = true) }
        return true
    }

    /**
     * T156: the worker was stopped with the app in the background ([DownloadWorker]): the walk ends as a stall would (the
     * cursor saved, the record partial, no failure counted) so the chain's next run goes on from the cursor. False when no
     * job runs.
     */
    fun pause(reason: String): Boolean {
        val j = job ?: return false
        if (!j.running || j.cancelled) return false
        j.pausedBy = reason
        j.stalledByNetwork = true
        j.stalled = reason
        return true
    }

    // T406: the user's start of an area already on the phone (Update, Download again, Retry) while another area downloads.
    /** T406: the records whose start waits for the area download running now, oldest first (in memory: a process that ends drops them). */
    private val queue = LinkedHashSet<String>()

    /** T406: the ids [startOrQueue] queued, in the order they start. */
    val queued: List<String> get() = synchronized(queue) { queue.toList() }

    /**
     * T406: [r]'s download started now ([start]), or, while another area's download runs, queued behind it (one area download
     * at a time stays the rule): the run's end starts the oldest one queued ([startQueued]). The answer of a queued one has
     * `queued` (its id) and `behind` (the running job's id). A box is a region pack's download and never waits here.
     *
     * T416: while the tile cache's index is being built ("Counting the map tiles"), the start is queued for the count too
     * (`behind` `count`), never waited for on the caller's thread: [start] waits for the index to tell an elevation update's
     * net size ([replacedElevation]) or whether the vector tiles are held ([elevationOnly]), minutes on a phone-sized cache,
     * and the user's tap read as nothing all that time (v0.1.50). The count's end starts it ([startQueued]); the row reads
     * Update queued (Waiting for a Retry) with [OfflineMapList.QUEUED_FOR_COUNT]. Not under this object's lock, so a tap never
     * waits behind a resume check's start that waits for the index itself.
     */
    fun startOrQueue(r: Areas.Record): Map<String, Any?> {
        val cache = runCatching { OnlineService.get(app).cache }.getOrNull()
        if (cache != null && !cache.ready && r.area.shape !is AreaShape.Box) return queueForCount(r)
        return startOrQueueNow(r)
    }

    @Synchronized
    private fun startOrQueueNow(r: Areas.Record): Map<String, Any?> {
        val running = job?.takeIf { it.running }
        if (running != null && running.id != r.id && r.area.shape !is AreaShape.Box) {
            synchronized(queue) { queue += r.id }
            Log.i(Areas.TAG, "area ${r.name}: queued behind ${running.name}")
            return linkedMapOf("kind" to r.area.kind, "queued" to r.id, "behind" to running.id, "position" to queued.indexOf(r.id) + 1)
        }
        synchronized(queue) { queue -= r.id }
        return try {
            start(r.area, r.name, r.tripId)
        } catch (e: CountRunning) {
            queueForCount(r) // T416: the index stalled while start waited for it: the count's end starts it
        } catch (e: IllegalStateException) {
            refusedStart(r.id, e)
            throw e
        }
    }

    /** T416: [r] queued until the tile cache's index is whole; its end (or a run's) starts it ([startQueued]). */
    private fun queueForCount(r: Areas.Record): Map<String, Any?> {
        synchronized(queue) { queue += r.id }
        Log.i(Areas.TAG, "area ${r.name}: queued until the map tiles are counted")
        runCatching { OnlineService.get(app).cache.whenReady("area-start-after-count") { startQueued() } }
        return linkedMapOf("kind" to r.area.kind, "queued" to r.id, "behind" to QUEUED_BEHIND_COUNT, "position" to queued.indexOf(r.id) + 1)
    }

    /**
     * T413: the user's tap never ends unseen: a refusal (the budget, no source) says why on the row, as a queued one's does
     * ([startQueued]); the cap's is in the record already. The next start that runs clears it. A budget refusal stops the
     * resumes as the resume check's does (and replaces a stale cap stop, so the row shows it). T416: shared by a queued start.
     */
    private fun refusedStart(id: String, e: Throwable) {
        if (e is BudgetRefused) Areas.update(id) { it.copy(error = e.message, autoResume = (it.autoResume ?: AutoResume()).copy(stopped = AutoResume.STOP_REFUSED, budgetMb = AppSettings.pinnedCacheMb)) }
        else if (e !is CapRefused) Areas.update(id) { it.copy(error = e.message ?: e.javaClass.simpleName) }
    }

    /** T406: drops [id] from the queue (its row's Remove, or the record removed); true when it was there. */
    fun unqueue(id: String): Boolean = synchronized(queue) { queue.remove(id) }

    /**
     * T406: at a run's end, the oldest queued record that is still here started; one that cannot start is dropped and logged.
     * T416: also at the end of the tile cache's count (a start queued for it, [startOrQueue]); while the count runs nothing
     * starts here (its end calls again), so no start waits for the index under this lock.
     */
    @Synchronized
    private fun startQueued() {
        if (runCatching { OnlineService.get(app).cache.ready }.getOrDefault(true) == false) return
        while (job?.running != true) {
            val id = synchronized(queue) { queue.firstOrNull()?.also { queue.remove(it) } } ?: return
            val r = Areas.get(id)?.takeIf { it.opaque == null } ?: continue
            runCatching { start(r.area, r.name, r.tripId) }.onSuccess { Log.i(Areas.TAG, "area ${r.name}: queued start") }
                .onFailure { e ->
                    if (e is CountRunning) { queueForCount(r); return } // T416: back in line for the count's end
                    Log.w(Areas.TAG, "area ${r.name}: the queued start failed: ${e.message}")
                    // T407: a refusal at its turn says why on its row (the cap's is in the record already, [start]); the next one runs.
                    // T416: a budget refusal stops the resumes as a tap's does.
                    refusedStart(id, e)
                }
        }
    }
    // end T406

    /** T151: the resume check's start of [r]'s download, from its cursor when it has one ([start] does the rest). */
    fun resume(r: Areas.Record, trigger: String): Map<String, Any?> = start(r.area, r.name, r.tripId, trigger = trigger)

    /**
     * T95: what downloading corridor [area] would take, before anything starts: the manifest (from the server, else
     * made here), its estimated bytes and tiles, and [Plan.refusal] when the pinned budget would be passed.
     */
    class Plan(
        val area: AreaOfInterest, val manifest: AreaManifest, val manifestFrom: String, val pinnedBytes: Long, val alreadyBytes: Long, val budgetMb: Long,
        /** T140: the last completed download's bytes per millisecond, for the time line; null before the first. */
        val bytesPerMs: Double? = null,
        /** T140: the same area at less detail (z8 to z13), for a drawn area or a disc deeper than z13. */
        val lessDetail: Plan? = null,
        /** T157: the same area at medium detail (elevation to z13, vector to z14), for a drawn area or a disc at full detail. */
        val mediumDetail: Plan? = null,
        /** T152: the tiles the tile cache's index holds comfortably ([heapTiles]); past it the plan says so and still proceeds. */
        val heapTiles: Long = Long.MAX_VALUE,
        /** T152: milliseconds the manifest took to make (the covers filled row by row); null for a server's. */
        val manifestMs: Long? = null,
        /** T249: [pinnedBytes] is what the tile cache's index had counted so far (planned on the main thread while it is built). */
        val pinnedPartial: Boolean = false,
        /** T369: planned with no server set: the public vector source's cap applies ([capRefusal]). */
        val direct: Boolean = false,
    ) {
        val bytes: Long get() = manifest.bytes
        val tiles: Int get() = manifest.tileCount
        /** T369: the public vector source's refusal (no server set, over [AreaLimit.DIRECT_MAX_TILES] vector tiles); null otherwise. */
        val capRefusal: String? get() = if (direct) capRefusalLine(manifest.vectorTileCount.toLong(), lessDetailHelps(area)) else null
        /** T152: the budget's refusal: the heap no longer refuses an area ([AreaLimit]). T369: the cap's first, which no budget lifts. */
        val refusal: String? get() = capRefusal ?: budgetRefusalOnly
        /** T417: the budget's refusal alone (an area saved in parts is refused by the budget only: it sees the area as one). */
        val budgetRefusalOnly: String? get() = if (userShape(area)) areaBudgetError(pinnedBytes, bytes, alreadyBytes, budgetMb) else budgetError(pinnedBytes, bytes, alreadyBytes, budgetMb)
        /** T417 (ADR 0074): the parts this plan downloads in, with no server set ([AreaParts]; 1 within the cap or with a server). */
        val parts: Int = if (direct) AreaParts.of(manifest).count else 1 // made with the plan, on its worker thread
        /** T417: the Download card's sentence for an area in parts ([partsCardLine]); null for one download. */
        val partsLine: String? get() = if (parts > 1) partsCardLine(manifest.vectorTileCount.toLong(), parts) else null
        val pastHeapLimit: Boolean get() = AreaLimit.pastHeap(tiles.toLong(), heapTiles)

        fun json(): Map<String, Any?> = linkedMapOf(
            "id" to area.id, "name" to area.name, "kind" to area.kind, "shape" to shapeName(area), "manifestVersion" to area.manifestVersion,
            "bytes" to bytes, "mb" to Math.round(bytes / 104_857.6) / 10.0, "tiles" to tiles, "estimated" to !manifest.bytesExact, "rows" to manifest.rowCount,
            "perRoute" to manifest.items.filterIsInstance<TilesItem>().associate { it.route to mapOf("tiles" to it.count, "bytes" to it.bytes, "zooms" to it.zooms?.let { z -> listOf(z.first, z.last) }) },
            "zooms" to listOf(area.minZoom, area.maxZoom), "demMaxZoom" to area.demMaxZoom, "detail" to AreaDetail.of(area)?.key, // T157
            "bufferM" to bufferOf(area), "lengthM" to area.lengthM,
            "manifestFrom" to manifestFrom, "manifestMs" to manifestMs, "pinnedBytes" to pinnedBytes, "alreadyBytes" to alreadyBytes, "budgetMb" to budgetMb,
            "pinnedPartial" to pinnedPartial, // T249
            "fits" to (refusal == null), "refusal" to refusal, "refused" to (refusal != null),
            // T369: the public vector source's cap (no server set): the plan's vector tiles against it, and its sentence.
            "cap" to linkedMapOf(
                "direct" to direct, "vectorTiles" to manifest.vectorTileCount, "maxTiles" to AreaLimit.DIRECT_MAX_TILES, "maxBytes" to AreaLimit.DIRECT_MAX_BYTES,
                "over" to (capRefusal != null), "refusal" to capRefusal,
                "parts" to parts, "partsLine" to partsLine, // T417
            ),
            // T152: past the tile cache index's comfortable size the download still proceeds (ADR 0041 §3's T152 note).
            "pastHeapLimit" to pastHeapLimit, "heapTiles" to heapTiles.takeIf { it != Long.MAX_VALUE },
            // T140 (ADR 0041 §3, §5): what the sheet shows before anything starts.
            "sizeLine" to sizeLine(bytes, tiles, area.minZoom, area.maxZoom, area.demMaxZoom),
            "timeLine" to timeLine(bytes, bytesPerMs), "seconds" to bytesPerMs?.let { Math.round(bytes / it / 1000) },
            "lessDetail" to lessDetail?.let { l ->
                linkedMapOf(
                    "zooms" to listOf(l.area.minZoom, l.area.maxZoom), "id" to l.area.id, "bytes" to l.bytes, "tiles" to l.tiles, "line" to lessDetailLine(l.bytes),
                    "fits" to (l.refusal == null), "refusal" to l.refusal,
                )
            },
            "offerLessDetail" to (lessDetail != null && refusal != null),
            // T157: the medium detail (ADR 0041 §5's T157 note), beside the less detail.
            "mediumDetail" to mediumDetail?.let { l ->
                linkedMapOf(
                    "zooms" to listOf(l.area.minZoom, l.area.maxZoom), "demMaxZoom" to l.area.demMaxZoom, "id" to l.area.id, "bytes" to l.bytes, "tiles" to l.tiles,
                    "line" to detailChoiceLine(AreaDetail.MEDIUM, l.bytes), "fits" to (l.refusal == null), "refusal" to l.refusal,
                )
            },
        )
    }

    /**
     * What downloading [area] (a corridor, a disc or a polygon) would take, before anything starts. T140: a drawn area
     * or a disc is planned on the phone (the server is asked once, at Download). T152: at any size (the covers are rows),
     * with [Plan.pastHeapLimit] for an area past the tile cache index's comfortable size. T249: the pinned bytes are the
     * whole index's: off the main thread it waits for the index (the planner's thread); on the main thread, or when the
     * index stalls, the plan says [Plan.pinnedPartial] (the download's own check waits again before it starts).
     */
    fun plan(area: AreaOfInterest, withLessDetail: Boolean = true): Plan {
        require(area.shape !is AreaShape.Box) { "a plan is for a corridor or a polygon; a box downloads as an offline map with routing (Download this area)" }
        val fetcher = OnlineService.get(app).fetcher ?: throw IllegalStateException(NO_SOURCE)
        val cache = OnlineService.get(app).cache
        val pinnedPartial = !cache.ready && (onMainThread() || runCatching { cache.awaitReady("AreaDownload.plan") }.isFailure)
        val pinned = Areas.budgetBytes() // T421: the budget in use
        val own = pinnedOwn(Areas.get(area.id))
        val speed = downloadSpeed(recent.toList(), Areas.all())
        val less = if (withLessDetail && userShape(area) && area.maxZoom > LESS_DETAIL_MAX_ZOOM && area.minZoom <= LESS_DETAIL_MAX_ZOOM) {
            plan(area.withZooms(area.minZoom, LESS_DETAIL_MAX_ZOOM), withLessDetail = false)
        } else null
        // T157: the medium detail beside it, for an area whose elevation goes past z13 and vector to z14.
        val medium = if (withLessDetail && userShape(area) && area.maxZoom > AreaDetail.MEDIUM.maxZoom && area.demMaxZoom == null && area.minZoom <= LESS_DETAIL_MAX_ZOOM) {
            plan(area.withZooms(area.minZoom, AreaDetail.MEDIUM.maxZoom, AreaDetail.MEDIUM.demMaxZoom), withLessDetail = false)
        } else null
        val t0 = System.currentTimeMillis()
        // T434: a roads row is its z7 vector tiles alone ([localManifest]); a server's manifest would add its elevation.
        val fromServer = if (fetcher.server == DirectSources.SERVER || userShape(area) || io.github.jasondorjeshort.dystopo.routing.RoadsLayer.roadsOnly(area)) null else serverManifest(fetcher.server, area, null)
        val m = fromServer ?: localManifest(area, fetcher.server)
        return Plan(
            area, m, if (fromServer != null) "server" else "phone", pinned, own, AppSettings.pinnedCacheMb, bytesPerMs = speed, lessDetail = less, mediumDetail = medium,
            heapTiles = heapTiles(), manifestMs = if (fromServer == null) System.currentTimeMillis() - t0 else null, pinnedPartial = pinnedPartial,
            direct = fetcher.server == DirectSources.SERVER, // T369
        )
    }

    /** T249: whether this is the UI thread (false on the JVM, where `Looper` is a stub). */
    private fun onMainThread(): Boolean = runCatching { android.os.Looper.getMainLooper()?.thread === Thread.currentThread() }.getOrDefault(false)

    /** T106: the bytes of [r] already counted as pinned (none while it is unpinned: they are not in the pinned total). */
    private fun pinnedOwn(r: Areas.Record?): Long = r?.takeIf { it.pinned }?.bytes ?: 0L

    /**
     * Starts downloading [area]. A box goes to "Download this region" (its pack); a corridor is fetched here.
     * [tripId] links the area to the trip it was made for. T95: [manifest] is the one a [plan] made (then the budget is
     * checked here, before anything is recorded, and an IllegalStateException says why it does not fit).
     */
    @Synchronized
    fun start(area: AreaOfInterest, name: String? = null, tripId: String? = null, contours: Boolean = false, manifest: AreaManifest? = null, trigger: String = TRIGGER_USER, auto: AutoWalk? = null): Map<String, Any?> {
        val service = OnlineService.get(app)
        if (area.shape is AreaShape.Box) {
            require(area.demMaxZoom == null) { "a box is a region pack, which holds one zoom range: leave out demMaxZoom, or draw an area for the medium detail" } // T157
            val b = area.bounds
            return linkedMapOf("kind" to "box", "region" to service.region.start(PackBounds(b.minLon, b.minLat, b.maxLon, b.maxLat), area.minZoom, minOf(area.maxZoom, OnlineTiles.DEM_MAX_ZOOM), name))
        }
        check(job?.running != true) { "an area download is already running (${job?.name}); DELETE /areas/download first" }
        val fetcher = service.fetcher ?: throw IllegalStateException(NO_SOURCE)
        val old = Areas.get(area.id)
        check(old?.opaque == null) { "area ${old?.name}: ${io.github.jasondorjeshort.dystopo.areas.NeedsNewerApp.USER_SENTENCE}" }
        // T152 (ADR 0041 §3's T152 note): no heap check; the pinned budget is the one limit.
        // T151: an unfinished (or cancelled) download goes on from its cursor over the manifest it was made with.
        // T386: a record whose raise of detail waits or runs downloads the added tiles alone (its raise manifest), its own
        // bytes not counted against the budget twice.
        val raise = old?.raise != null && old.opaque == null
        // T416: an Update that may fetch the elevation alone is decided, and its budget checked, with the cache's index whole:
        // without it a finished area read as missing its vector tiles and went to a whole-area run (the cap refused it).
        if (!raise && manifest == null && old != null && needsCount(old, service.cache.ready)) {
            if (!onMainThread()) runCatching { service.cache.awaitReady("AreaDownload.start") }
            if (!service.cache.ready) throw CountRunning()
        }
        // T407: an Update needed only for the elevation (the vector tiles current) fetches the area's DEM tiles alone, which the
        // public map source's tile cap does not count; it goes on from its cursor over the same DEM manifest.
        // T413: whatever state an earlier run left it in (stopped by the cap, partial, failed), once its vector tiles are held.
        val demOnly = !raise && manifest == null && old != null && elevationOnly(old, wait = true)
        // T417 (ADR 0074): in direct mode a large area downloads in parts, one part per tap ([startPart]); null: within the cap.
        if (!raise && !demOnly && manifest == null && old != null && old.tripId == null && fetcher.server == DirectSources.SERVER) {
            startPart(old, area, name, fetcher, trigger)?.let { return it }
        }
        val cursor = old?.takeIf { manifest == null && it.parts == null && (unfinished(it) || it.state == "cancelled") }?.cursor // T417: a part's cursor is over its own rows
        val saved = cursor?.let { if (raise) Areas.raiseManifest(area.id) else if (demOnly) updateManifest(area.id) else Areas.manifest(area.id) }?.takeIf { it.id == area.id }
        val planned = manifest?.takeIf { it.id == area.id } ?: saved ?: when {
            raise -> Areas.raiseManifest(area.id)?.takeIf { it.id == area.id } ?: raiseManifestOf(old!!, fetcher.server)
            demOnly -> updateManifest(area.id)?.takeIf { it.id == area.id }
                ?: Areas.manifest(area.id)?.takeIf { it.id == area.id }?.let(::demOnlyManifest)?.takeIf { it.tileCount > 0 } // a saved manifest with no elevation item: the shape's
                ?: demOnlyManifest(localManifest(area, fetcher.server))
            else -> null
        }
        val from = cursor?.takeIf { saved != null && planned === saved }
        // T464 (ADR 0074's amendment): a run the resume check or the chain starts goes on with the count its tap's earlier runs kept
        // with the cursor; at the cap already, it does not start (nothing is fetched) and waits for a tap as a run stopped there does.
        val carried = carriedCount(old, trigger)
        if (old != null && fetcher.server == DirectSources.SERVER) capAlreadyReached(old, carried, null)?.let { throw CapRefused(it) }
        // T407: an elevation update fetches the new version's tiles beside the old ones (dropped once it is done): nothing of its own
        // is counted off the budget.
        val own = if (raise || demOnly) 0L else pinnedOwn(old)
        planned?.let { m ->
            // T413: an elevation update says what it is the budget refuses (its own download), not the area's whole size
            (if (demOnly) elevationBudgetLine(area, Areas.budgetBytes(), m.bytes, replacedElevation(old!!), AppSettings.pinnedCacheMb) else budgetRefusal(area, Areas.budgetBytes(), m.bytes, own, AppSettings.pinnedCacheMb))?.let { throw BudgetRefused(it) }
        }
        // T369: no server set, the public vector source's cap, on every start (the user's, a Retry, an Update, the resume
        // check's): over it nothing starts; a record already here keeps its tiles, says why and is not resumed by itself.
        val direct = fetcher.server == DirectSources.SERVER
        val checked = if (direct) planned ?: localManifest(area, fetcher.server) else planned
        if (direct) (if (raise) raiseCapRefusalLine(checked!!.vectorTileCount.toLong()) else capRefusalLine(checked!!.vectorTileCount.toLong(), lessDetailHelps(area)))?.let { why -> // T386: a raise's own sentence
            if (old != null) Areas.update(area.id) { it.copy(error = why, autoResume = (it.autoResume ?: AutoResume()).copy(stopped = AutoResume.STOP_CAP, nextAt = 0L)) }
            throw CapRefused(why)
        }
        // end T369
        if (demOnly && planned != null) saveUpdateManifest(planned) // T407: the cursor's manifest for a resume
        val label = name ?: area.name ?: defaultName(area, java.time.LocalDate.now())
        // T170 (T151's follow-up): a download started with contours keeps them on its resume, Retry and Download again.
        val withContours = contours || old?.contours == true
        val j = Job(area.id, label, area, fetcher.server, withContours, checked, isNew = old == null || neverStarted(old), trigger = trigger, cursor0 = from, raise = raise, demOnly = demOnly).also { it.stateBefore = old?.state; it.bytes0 = old?.bytes ?: 0L; it.direct = direct; it.carry(carried) } // T369: the manifest checked; T464: the tap's count
        j.fetchedLog = fetchedLogFor(area.id, continuing = old != null && !neverStarted(old) && (unfinished(old) || old.state == "cancelled")) // T443b
        if (trigger == TRIGGER_REFRESH) j.auto = auto ?: AutoWalk(0, null, java.util.concurrent.ConcurrentHashMap.newKeySet()) // T443d: counted, stopped at the day's limit
        job = j
        // T106 (a T95 follow-up): an unpinned area stays unpinned until the budget lets its download go on ([run]); an
        // Update the budget refused used to leave it pinned, with its tiles counted against that budget.
        val pinNow = old?.pinned ?: true
        // T151: the user's start clears the resume's failures and stop; an automatic one keeps them. [AutoResume.runFrom]
        // lets the repair at start tell a run that got somewhere from one that did not.
        val resumeState = (if (trigger == TRIGGER_USER) AutoResume() else old?.autoResume ?: AutoResume()).copy(runFrom = from?.key ?: "", trigger = trigger, nextAt = 0L)
        Areas.put(
            Areas.Record(
                id = area.id, name = label, area = area.withName(label), createdAt = old?.createdAt ?: System.currentTimeMillis(), pinned = pinNow,
                state = "downloading", source = fetcher.server, tripId = tripId ?: old?.tripId, bytes = old?.bytes ?: 0L,
                estimateBytes = old?.estimateBytes ?: 0L, tiles = old?.tiles ?: 0, versions = old?.versions.orEmpty(), // T95: held until it completes
                downloadMs = old?.downloadMs, cursor = withCount(from, carried), cancelled = false, autoResume = resumeState, // T151; T464: the count with it
                contours = withContours, // T170
                off = old?.off ?: false, raise = old?.raise?.copy(deferred = false), // T386: started, so no longer deferred
            ),
        )
        Thread({ run(j, fetcher) }, "area-download").apply { isDaemon = true }.start()
        // T156: the chain keeps it going when the app is in the background or the process ends (a tap shows the notification).
        runCatching { DownloadWorker.handOver(app, trigger) }.onFailure { Log.w(Areas.TAG, "the download chain could not be enqueued", it) }
        // T434 (ADR 0073): a new area's tap also brings the roads rows of the countries it touches, each queued behind it.
        if (j.isNew && trigger == TRIGGER_USER) RoadsRows.afterAreaStart(area)
        return linkedMapOf("kind" to area.kind, "download" to j.json())
    }

    private class Refused(message: String) : Exception(message)

    /**
     * T434: [r] was recorded before its first start and never ran (a roads row queued behind the area download its tap started,
     * [RoadsRows.get]): its first run is a new download (its word Downloading, a budget refusal leaves nothing), not an update.
     */
    internal fun neverStarted(r: Areas.Record): Boolean =
        r.state == "pending" && r.bytes == 0L && r.tiles == 0 && r.cursor == null && r.downloadMs == null && r.parts == null && r.versions.isEmpty()

    private fun run(j: Job, fetcher: OnlineFetcher) {
        // T152: in direct mode the sources' session cap neither stops nor counts the download (the pinned budget is its limit).
        if (fetcher.server == DirectSources.SERVER) OnlineService.get(app).direct.exempt { runJob(j, fetcher) } else runJob(j, fetcher)
    }

    private fun runJob(j: Job, fetcher: OnlineFetcher) {
        val pool = Executors.newFixedThreadPool(POOL) { r -> Thread(r, "area-tiles").apply { isDaemon = true } }
        var changesAtStart = 0L
        io.github.jasondorjeshort.dystopo.app.routing.RoutePieces.refreshing(j.id, auto = j.auto != null) // T578b: before a tile changes
        try {
            j.state = "manifest"
            val t0 = System.currentTimeMillis()
            // T151: a start (a tap, or a resume once the network may be back) tries the network now: the fetcher's own
            // backoff after a lost connection (its source marked down, tiles failed recently) would fail every tile at once
            // and stall the run where it began.
            fetcher.retryNow()
            // T95: the versions the tiles will be fetched at, asked now; a new area records them from the start.
            fetcher.checkVersions()
            changesAtStart = fetcher.sourceList.sumOf { it.versionChanges.get() }
            Areas.update(j.id) { r -> if (r.versions.isEmpty()) r.copy(versions = fetcher.currentVersions()) else r }
            j.versionsBefore = Areas.get(j.id)?.versions
            // T417: a pass of parts keeps the versions its first part fetched at (its last records them only if they still hold)
            if (j.part != null) Areas.update(j.id) { r -> r.parts?.takeIf { it.passVersions == null }?.let { r.copy(parts = it.copy(passVersions = fetcher.currentVersions())) } ?: r }
            // T151: the tiles before the cursor were fetched at the versions the record holds; when the source moved on, the
            // whole walk runs again (the tiles cached at the current version are found in the cache, the rest refreshed).
            j.resumedFrom = j.cursor0?.takeIf { !versionsMoved(j.versionsBefore.orEmpty(), fetcher.currentVersions()) }
            val fromServer = if (j.planned0 != null || fetcher.server == DirectSources.SERVER || io.github.jasondorjeshort.dystopo.routing.RoadsLayer.roadsOnly(j.area)) null else serverManifest(fetcher.server, j.area, j) // T434
            val m = j.planned0 ?: fromServer ?: localManifest(j.area, fetcher.server)
            j.manifestFrom = if (j.planned0 != null) "plan" else if (fromServer != null) "server" else "phone"
            j.manifestMs = System.currentTimeMillis() - t0
            j.manifest = m
            if (j.part != null) savePartManifest(m) else if (j.raise) Areas.saveRaiseManifest(m) else if (j.demOnly) saveUpdateManifest(m) else Areas.saveManifest(m) // T417: a part's; T386: the area's whole manifest stays as the change wrote it; T407: and an elevation update's
            // T91: pinned tiles have their own budget (pinnedCacheMb, Settings › Storage); refuse a download that would pass it.
            OnlineService.get(app).cache.awaitReady("AreaDownload's pinned budget check") // T242: the pinned bytes are partial until then
            (if (j.demOnly) elevationBudgetLine(j.area, Areas.budgetBytes(), m.bytes, Areas.get(j.id)?.let(::replacedElevation) ?: 0L, AppSettings.pinnedCacheMb) // T413: as start's
                else budgetRefusal(j.area, Areas.budgetBytes(), j.wholeBytes ?: m.bytes, if (j.raise) 0L else pinnedOwn(Areas.get(j.id)), AppSettings.pinnedCacheMb))?.let { throw Refused(it) } // T417: a part counts the whole area
            // T106: it fits, so it is pinned now, before any tile is fetched (nothing fetched for it is evicted on the way).
            Areas.update(j.id) { if (it.pinned) it else it.copy(pinned = true) }
            // T152: the manifest's rows in the walk's order (zoom, route, row), never a list of every tile.
            val items = m.items.filterIsInstance<TilesItem>()
            j.planned.set(m.tileCount)
            j.rowsPlanned.set(m.rowCount)
            j.state = "tiles"
            val c = j.resumedFrom
            // T464: a run that carries its tap's count to the cap fetches nothing ([start] refuses one; this holds for any other way in)
            if (j.direct && AreaLimit.directBytesReached(j.vectorBytes.get(), j.largestTile.get(), POOL)) j.capStopped = true
            // T443b (ADR 0060, build step 3): with the cell ledger ready the walk is by cell, resumed as wanted minus present (the ledger wins
            // over the cursor, which is still written for a downgrade); else (none yet, or one building, T443j) rows from the cursor as before.
            val ledger = OnlineService.get(app).cells
            if (!ledger.ready) ledger.awaitLoaded(LEDGER_WAIT_MS)
            if (ledger.ready) {
                walkCells(j, fetcher, pool, items, ledger)
            } else if (c == null) {
                fetchRows(j, fetcher, pool, items, AreaManifest.walk(items), j.failedRows, countDone = true, moveCursor = true)
            } else {
                // T151: from the cursor. The rows through it count as done (less the tiles that failed in them, walked again
                // first), then the walk goes on after it; the whole prefix and its row carry on from the cursor's.
                j.skipped.set((c.tilesThrough(AreaManifest.walk(items)) - c.failedTiles).toInt().coerceAtLeast(0))
                j.done.set(j.skipped.get())
                j.wholePrefix = c.wholeRows
                j.lastWhole = c.row
                j.rowsDone.set(c.wholeRows)
                j.savedCursor = c.key
                val again = failedItems(items, c.failed)
                j.again = c.failedTiles
                if (again.isNotEmpty()) {
                    j.againDone = false
                    fetchRows(j, fetcher, pool, again, AreaManifest.walk(again), j.failedRows, countDone = true, moveCursor = false)
                    j.againDone = !j.cancelled && j.stalled == null && !j.capStopped
                }
                if (!j.cancelled && j.stalled == null && !j.capStopped) fetchRows(j, fetcher, pool, items, c.after(AreaManifest.walk(items)), j.failedRows, countDone = true, moveCursor = true, firstIndex = c.wholeRows)
            }
            val retry = if (j.cells != null) emptyList() else synchronized(j.failedRows) { failedItems(items, j.failedRows) } // T443b: a walk by cell tries its failed cells again itself
            if (retry.isNotEmpty() && !j.cancelled && j.stalled == null && !j.capStopped) { // T369: not past the cap
                j.state = "retry"
                fetcher.retryNow()
                j.failed.set(0)
                val still = HashMap<String, HashMap<Int, TileSet>>()
                fetchRows(j, fetcher, pool, retry, AreaManifest.walk(retry), still, countDone = false, moveCursor = false)
                // A second walk cut short keeps every tile of the first (the ones it did not reach are still owed).
                if (!j.cancelled && j.stalled == null && !j.capStopped) synchronized(j.failedRows) { j.failedRows.clear(); j.failedRows.putAll(still) }
            }
            if (j.contours && !j.cancelled && j.stalled == null && !j.capStopped) { // T156: not after a stall or a pause (the run is partial anyway)
                j.state = "contours"
                makeContours(j, pool)
            }
            j.state = when {
                j.cancelled -> "cancelled"
                j.failed.get() > 0 || j.stalled != null || j.capStopped || j.limitStopped -> "partial" // T151: a walk stopped by a stall did not reach the end; T369: nor one stopped by the cap; T443d: nor by the day's limit
                (j.cells?.heldBackNow ?: 0) > 0 -> "partial" // T443b: cells held back (failing in three runs) are owed
                else -> "done"
            }
            // T386: a raise's manifest is not the area's; T407: nor an elevation update's, whose area keeps its whole manifest
            // T417: a part refreshes the area only as the pass's last, and only when the source still serves the versions it began at
            if (j.state == "done" && j.part != null) { if (lastPart(j, fetcher)) refreshed(j, fetcher, Areas.manifest(j.id)?.takeIf { it.id == j.id } ?: localManifest(j.area, fetcher.server), changesAtStart) }
            else if (j.state == "done" && !j.raise) refreshed(j, fetcher, if (j.demOnly) Areas.manifest(j.id)?.takeIf { it.id == j.id } ?: localManifest(j.area, fetcher.server) else m, changesAtStart)
        } catch (e: Refused) {
            j.error = e.message
            j.state = "refused"
        } catch (e: Exception) {
            Log.w(Areas.TAG, "area download ${j.name} failed", e)
            j.error = e.message ?: e.javaClass.simpleName
            j.state = "failed"
        } finally {
            pool.shutdownNow()
            j.finishedAt = System.currentTimeMillis()
            io.github.jasondorjeshort.dystopo.app.routing.RoutePieces.refreshed(j.id, auto = j.auto != null) // T578b: an automatic refresh's blocks wait a day for their routes
            // T443b: the ledger's records reach the file before the record's cursor does; the fetched tiles are kept for the next run
            if (j.cells != null) OnlineService.get(app).cells.flush(sync = true)
            Areas.cellWalkEnded(j.id) // T443c: the summary written into the want
            if (j.auto != null) RefreshCount.flush() // T443d: the day's count with the run's end
            if (j.state == "done") AutoRefresh.finished(j.id) // T443d: a whole area waits for no later day (Update now's end)
            saveFetched(j)
            val resumed = j.resumedFrom != null || j.cells?.continuing == true
            val counted = if (j.cells != null && j.state == "done" && j.part == null && !j.raise && !j.demOnly) Areas.get(j.id)?.let { Areas.countBytes(it) } else null // T443b: held tiles are not visited
            if (j.state == "refused" && j.isNew) {
                // T95: a new area the budget refused leaves nothing behind (an area already on the phone keeps its tiles).
                runCatching { Areas.remove(j.id) }
            } else if (j.part != null) partEnded(j) else if (j.raise) raiseEnded(j) else if (j.demOnly) elevationEnded(j) else Areas.update(j.id) { r ->
                val ms = j.finishedAt - j.startedAt
                // T406: an update of a whole area that the user stopped leaves it whole at its old versions: Saved, Update available.
                // T443d: so does an automatic refresh cut short (the day's limit, a stall, failed tiles): the next automatic run, or Update now, goes on.
                val stoppedUpdate = (j.state == "cancelled" && j.stateBefore == "done") || j.autoCutShort
                if (stoppedUpdate) r.copy(state = "done", error = null, cursor = null, autoResume = null) else r.copy(
                    state = when (j.state) { "done" -> "done"; "refused" -> j.stateBefore ?: "partial"; else -> j.state },
                    error = j.error ?: when {
                        j.capStopped -> capContinueLine(OfflineMapList.CONTINUE) // T369; T464 (ADR 0074's amendment): it waits for its tap, which continues it
                        j.pausedBy != null && j.state == "partial" -> RESUME_PAUSED // T156
                        j.stalled != null && j.state == "partial" -> RESUME_STALLED // T151
                        j.failed.get() > 0 -> failedTilesLine(j.failed.get()) // T151: it continues by itself (the card says when)
                        else -> null
                    },
                    // T95: a whole run counts what the area holds now (fetched plus already cached; an Update's old tiles are gone).
                    // T151: a run resumed from a cursor adds what it fetched to what the earlier runs did (the tiles before the cursor were not looked at).
                    bytes = when (j.state) { "refused" -> r.bytes; "done" -> counted ?: if (resumed) j.bytes0 + j.bytes.get() else j.bytes.get() + j.cachedBytes.get(); else -> j.bytes0 + j.bytes.get() },
                    estimateBytes = j.manifest?.bytes ?: r.estimateBytes,
                    tiles = if (j.state == "refused") r.tiles else j.planned.get(),
                    downloadMs = if (j.state == "refused") r.downloadMs else if (resumed) (r.downloadMs ?: 0L) + ms else ms,
                    // T151: where it got to (none once whole), and the resume's backoff or stop.
                    cursor = when {
                        j.state == "done" -> null
                        j.state == "refused" || j.manifest == null -> r.cursor
                        else -> cursorNow(j, keepEarlier = !j.againDone)
                    },
                    autoResume = afterRun(r.autoResume, j.state, progressed = progressed(j), stalled = j.stalled != null && j.stalledByNetwork, now = j.finishedAt, budgetMb = AppSettings.pinnedCacheMb)
                        .let { a -> if (j.capStopped) (a ?: AutoResume()).copy(stopped = AutoResume.STOP_CAP, nextAt = 0L) else a }, // T369: not resumed by itself
                )
            }
            // T434 (ADR 0073, ADR 0071): a run that saved z7 tiles (a roads row, a part of one) has B rebuilt on its fingerprint.
            if (j.state == "done" && (j.area.osmZooms()?.contains(io.github.jasondorjeshort.dystopo.routing.RoadsLayer.ZOOM) == true)) {
                runCatching { io.github.jasondorjeshort.dystopo.app.routing.AreaRouting.Roads.changed(app) }.onFailure { Log.w(Areas.TAG, "the roads graph's trigger failed", it) }
            }
            j.cells?.let { run -> lastCellRuns[j.id] = run.json() + ("state" to j.state) } // T443b: `GET /areas/cells` after the run
            // T473: an area held whole builds its routes under the worker's notification before the next download starts
            DownloadWorker.afterDownload(j.id, j.state == "done") {
                startQueued() // T406: a start the user queued behind this run goes first
                ResumeCheck.request(ResumeCheck.TRIGGER_DOWNLOAD_OVER) // T151: the next unfinished area, or this one after its backoff
            }
            recent.addFirst(linkedMapOf("id" to j.id, "name" to j.name, "state" to j.state, "done" to j.done.get(), "planned" to j.planned.get(), "bytes" to j.bytes.get(), "finishedAt" to j.finishedAt, "ms" to j.finishedAt - j.startedAt))
            while (recent.size > 5) recent.pollLast()
            Log.i(Areas.TAG, "area ${j.name}: ${j.state}, ${j.fetched.get()} fetched, ${j.cached.get()} cached, ${j.inPacks.get()} in packs, ${j.bytes.get()} bytes, ${j.finishedAt - j.startedAt} ms")
            j.handedOn = true // T156
        }
    }

    /**
     * T95: a download that completed whole. Unless a version changed on the way (then some tiles are at each version
     * and the area keeps the old ones until the next Update), the area records the versions it holds now; when they
     * moved on, the contour and shade tiles made in its cover at the current version go (they may have been made from
     * the older DEM the pin served) and so do the old version's tiles that no other pin holds.
     */
    private fun refreshed(j: Job, fetcher: OnlineFetcher, m: AreaManifest, changesAtStart: Long) {
        if (fetcher.sourceList.sumOf { it.versionChanges.get() } != changesAtStart) return
        val now = fetcher.currentVersions()
        val before = Areas.get(j.id)?.versions.orEmpty()
        Areas.update(j.id) { it.copy(versions = now) }
        j.versionsAfter = now
        now[fetcher.serverKey]?.filterValues { it.isNotEmpty() }?.takeIf { it.isNotEmpty() }?.let { Areas.saveManifest(m.copy(versions = it)) }
        if (before.isEmpty() || before == now) return
        val pins = AreaPins(listOf(Areas.pinCover(j.area)), shallow = listOf(io.github.jasondorjeshort.dystopo.routing.RoadsLayer.roadsOnly(j.area))) // T434; T443b: whole cells
        val derived = if (now.any { (k, v) -> before[k]?.get("dem").let { b -> b != null && b != v["dem"] } }) fetcher.dropDerived { z, x, y -> pins.contains(z, x, y) } else 0
        j.refreshDropped = derived + Areas.dropUnheld() + dropOtherSources(j, before.keys - now.keys, pins)
        Log.i(Areas.TAG, "area ${j.name} refreshed from $before to $now: ${j.refreshDropped} old tiles deleted")
    }

    /**
     * T106: an area updated from a new source (the phone's server changed) no longer needs what it held under the old
     * ones ([gone], cache keys): their tiles in its cover go, unless another pinned area fetched from that source holds
     * them. Without this they stayed pinned (pins are spatial, whatever the source), unreachable, in the pinned budget.
     */
    private fun dropOtherSources(j: Job, gone: Set<String>, cover: AreaPins): Int {
        if (gone.isEmpty()) return 0
        val others = Areas.all().filter { it.id != j.id && it.pinned && it.pack == null && it.versions.keys.any { k -> k in gone } }
        val keep = gone.associateWith { src -> others.filter { src in it.versions.keys }.let { o -> AreaPins(o.map { AreaPins.cover(it.area) }, shallow = o.map { io.github.jasondorjeshort.dystopo.routing.RoadsLayer.roadsOnly(it.area) }) } } // T434
        return OnlineService.get(app).cache.clearWhere { k ->
            val src = k.substringBefore('/')
            val held = keep[src] ?: return@clearWhere false
            AreaPins.tileOf(k)?.let { (z, x, y) -> cover.contains(z, x, y) && !held.contains(z, x, y) } == true
        }
    }

    // T386
    /**
     * T386: the end of a raise's run, written over the record: done, the raise is over (its manifest file goes); cancelled,
     * refused or failed, the area stays at the detail it holds whole with the raise left to Start (deferred, the reason kept for
     * a refusal or a failure); partial (a stall, a pause, failures, the cap's 50 MB), the raise goes on from the cursor as any
     * unfinished download does. The record's bytes are counted again from the cache when its index is whole (the manifest is
     * no longer the whole area), else the earlier bytes plus what this run fetched.
     */
    private fun raiseEnded(j: Job) {
        val r0 = Areas.get(j.id) ?: return
        val done = j.state == "done"
        val partial = j.state == "partial"
        val counted = if (OnlineService.get(app).cache.ready) Areas.countBytes(r0) else null
        val whole = Areas.manifest(j.id)
        val ms = j.finishedAt - j.startedAt
        Areas.update(j.id) { r ->
            r.copy(
                state = if (partial) "partial" else "done",
                raise = if (done) null else r.raise?.copy(deferred = !partial),
                error = when {
                    done || j.state == "cancelled" -> null
                    !partial -> j.error
                    j.capStopped -> capStoppedLine(lessHelps = false)
                    j.pausedBy != null -> RESUME_PAUSED
                    j.stalled != null -> RESUME_STALLED
                    j.failed.get() > 0 -> failedTilesLine(j.failed.get())
                    else -> null
                },
                cancelled = false,
                bytes = counted ?: (j.bytes0 + j.bytes.get()),
                estimateBytes = whole?.bytes ?: r.estimateBytes, tiles = whole?.tileCount ?: r.tiles,
                downloadMs = (r.downloadMs ?: 0L) + ms,
                cursor = if (partial && j.manifest != null) cursorNow(j, keepEarlier = !j.againDone) else null,
                autoResume = if (!partial) null else afterRun(r.autoResume, j.state, progressed = progressed(j), stalled = j.stalled != null && j.stalledByNetwork, now = j.finishedAt, budgetMb = AppSettings.pinnedCacheMb)
                    .let { a -> if (j.capStopped) (a ?: AutoResume()).copy(stopped = AutoResume.STOP_CAP, nextAt = 0L) else a },
            )
        }
        if (done) Areas.raiseManifestFile(j.id).delete()
    }

    // T407
    /**
     * T407: the end of an elevation update's run ([Job.demOnly]), written over the record as a whole run's is, except its figures
     * and a cancel: done, the area's bytes are counted again from the cache when its index is whole (else kept: the new elevation
     * replaced the old), its planned bytes and tiles stay the whole area's, and the update's manifest goes; cut short, the earlier
     * bytes plus what this run fetched, the cursor over the update's manifest (a resume takes the elevation alone again); cancelled,
     * the area is as it was (done at its older elevation, Update offered again) and the update's manifest goes; refused, the record
     * as it was. While the update's manifest is there the area stays whole for the map and search ([Areas.keptWhole]): its vector
     * tiles are current and its older elevation is kept until the newer is whole.
     */
    private fun elevationEnded(j: Job) {
        val done = j.state == "done"
        val dropped = done || j.state == "cancelled" || j.autoCutShort // T443d: an automatic refresh cut short, as a cancel
        val counted = if (done && OnlineService.get(app).cache.ready) Areas.get(j.id)?.let { Areas.countBytes(it) } else null
        val ms = j.finishedAt - j.startedAt
        Areas.update(j.id) { r ->
            r.copy(
                state = when { j.state == "refused" -> j.stateBefore ?: "done"; j.state == "cancelled" || (dropped && !done) -> "done"; else -> j.state }, // T443d: a limit's stop as a cancel
                cancelled = false,
                error = j.error ?: when {
                    j.state == "cancelled" || dropped -> null // T443d: and a limit's stop
                    j.pausedBy != null && j.state == "partial" -> RESUME_PAUSED
                    j.stalled != null && j.state == "partial" -> RESUME_STALLED
                    j.failed.get() > 0 -> failedTilesLine(j.failed.get())
                    else -> null
                },
                bytes = when (j.state) { "refused" -> r.bytes; "done" -> counted ?: j.bytes0; else -> j.bytes0 + j.bytes.get() },
                downloadMs = if (j.state == "refused") r.downloadMs else (r.downloadMs ?: 0L) + ms,
                cursor = when {
                    dropped -> null
                    j.state == "refused" || j.manifest == null -> r.cursor
                    else -> cursorNow(j, keepEarlier = !j.againDone)
                },
                autoResume = if (dropped) null else afterRun(r.autoResume, j.state, progressed = progressed(j), stalled = j.stalled != null && j.stalledByNetwork, now = j.finishedAt, budgetMb = AppSettings.pinnedCacheMb),
            )
        }
        if (dropped) updateManifestFile(j.id).delete()
    }

    // T417
    /**
     * T417 (ADR 0074): the start of [old]'s next part in direct mode, or null when the area is within the cap (one download, as
     * before; a record's [Areas.Record.Parts] is then dropped by the whole start's record). An area over the cap is cut into
     * parts ([AreaParts], stable for the area); the record says how many and how many are saved. The user's tap ([TRIGGER_USER]:
     * Download part k+1, Update, Download again, Retry, a queued start) starts exactly one part: the one after those saved, from
     * its cursor when it was cut short; a pass over an area held whole (Update, Download again) starts again at part 1. Any other
     * trigger (the resume check, the chain) only goes on with a part a tap started; a record over the cap with no parts yet is
     * the cap's to refuse, as before (null). The budget counts the whole area, as a whole download's does.
     */
    private fun startPart(old: Areas.Record, area: AreaOfInterest, name: String?, fetcher: OnlineFetcher, trigger: String): Map<String, Any?>? {
        val user = trigger == TRIGGER_USER
        if (old.parts == null && !user) return null
        val whole = Areas.manifest(area.id)?.takeIf { it.id == area.id && it.tiles(AreaManifest.ROUTE_OSM) != null } ?: localManifest(area, fetcher.server)
        val cut = AreaParts.of(whole)
        if (cut.count == 1) return null
        var p = old.parts?.takeIf { it.count == cut.count }
        val goingOn = p?.started == true // a part a tap started, cut short: it goes on from its cursor
        if (p == null) p = Areas.Record.Parts(cut.count, 0, started = false, updating = old.state == "done")
        if (!p.started) {
            check(user) { PART_WAITS }
            if (p.saved >= p.count) p = Areas.Record.Parts(p.count, 0, started = false, updating = true) // a new pass over the whole area
            p = p.copy(started = true, passVersions = if (p.saved == 0) null else p.passVersions)
        }
        val k = p.saved
        val cursor = old.takeIf { goingOn && (unfinished(it) || it.state == "cancelled") }?.cursor
        val saved = cursor?.let { partManifest(area.id) }?.takeIf { it.id == area.id }
        val planned = saved ?: cut.manifest(whole, k)
        val from = cursor?.takeIf { saved != null }
        // T464: a part the resume check or the chain goes on with keeps its tap's count; one at the cap already waits for its tap
        val carried = if (goingOn) carriedCount(old, trigger) else 0L to 0L
        capAlreadyReached(old, carried, k)?.let { throw CapRefused(it) }
        budgetRefusal(area, Areas.budgetBytes(), whole.bytes, pinnedOwn(old), AppSettings.pinnedCacheMb)?.let { throw BudgetRefused(it) }
        capRefusalLine(planned.vectorTileCount.toLong(), lessDetailHelps(area))?.let { why -> throw CapRefused(why) } // never: each part is cut within it
        if (Areas.manifest(area.id)?.id != area.id) Areas.saveManifest(whole)
        savePartManifest(planned)
        val label = name ?: old.name
        val j = Job(
            area.id, label, area, fetcher.server, contours = false, planned0 = planned, isNew = false, trigger = trigger, cursor0 = from,
            part = k, partsCount = p.count, wholeBytes = whole.bytes,
        ).also { it.stateBefore = old.state; it.bytes0 = old.bytes; it.direct = true; it.carry(carried) } // T464
        j.fetchedLog = fetchedLogFor(area.id, continuing = goingOn) // T443b
        job = j
        val resumeState = (if (user) AutoResume() else old.autoResume ?: AutoResume()).copy(runFrom = from?.key ?: "", trigger = trigger, nextAt = 0L)
        Areas.put(
            old.copy(
                name = label, area = area.withName(label), state = "downloading", source = fetcher.server, error = null, cursor = withCount(from, carried), cancelled = false,
                autoResume = resumeState, parts = p, estimateBytes = whole.bytes, tiles = whole.tileCount,
            ),
        )
        Log.i(Areas.TAG, "area $label: part ${k + 1} of ${p.count} (${planned.vectorTileCount} vector tiles), ${if (p.updating) "update" else "download"}, $trigger")
        Thread({ run(j, fetcher) }, "area-download").apply { isDaemon = true }.start()
        runCatching { DownloadWorker.handOver(app, trigger) }.onFailure { Log.w(Areas.TAG, "the download chain could not be enqueued", it) }
        return linkedMapOf("kind" to area.kind, "part" to k + 1, "parts" to p.count, "download" to j.json())
    }

    /**
     * T417: the record of an area over the cap saved in parts with none downloaded ("Part 0 of n saved", "Download part 1"): the
     * Download card's choice for such an area in direct mode ([AreaPicker.download]). Its whole manifest is kept; nothing starts.
     */
    fun saveInParts(area: AreaOfInterest, name: String): Map<String, Any?> {
        val fetcher = OnlineService.get(app).fetcher ?: throw IllegalStateException(NO_SOURCE)
        check(fetcher.server == DirectSources.SERVER) { "an area is saved in parts only with no server set" }
        check(Areas.get(area.id) == null) { "area ${area.id} is on the phone already" }
        val whole = localManifest(area, fetcher.server)
        val cut = AreaParts.of(whole)
        check(cut.count > 1) { "this area is within the public map source's cap: download it whole" }
        budgetRefusal(area, Areas.budgetBytes(), whole.bytes, 0L, AppSettings.pinnedCacheMb)?.let { throw BudgetRefused(it) }
        Areas.saveManifest(whole)
        Areas.put(
            Areas.Record(
                id = area.id, name = name, area = area.withName(name), createdAt = System.currentTimeMillis(), pinned = true, state = "partial",
                source = fetcher.server, estimateBytes = whole.bytes, tiles = whole.tileCount, parts = Areas.Record.Parts(cut.count),
            ),
        )
        Log.i(Areas.TAG, "area $name: saved in ${cut.count} parts (${whole.vectorTileCount} vector tiles)")
        RoadsRows.afterAreaStart(area) // T434: the Download card's tap brings the roads rows too
        return linkedMapOf("kind" to area.kind, "id" to area.id, "parts" to cut.json(), "record" to Areas.get(area.id)?.json())
    }

    /** T417: [j] is its pass's last part, and the source still serves the versions the pass began at (so the area may record them). */
    private fun lastPart(j: Job, fetcher: OnlineFetcher): Boolean {
        val p = Areas.get(j.id)?.parts ?: return false
        return j.part == j.partsCount - 1 && (p.passVersions == null || p.passVersions == fetcher.currentVersions())
    }

    /**
     * T417: the end of a part's run, written over the record. Done: one more part saved, nothing else starts (the next waits for
     * its tap); the last one leaves the area done whole ([refreshed] ran in the run when the versions held). Cut short (a stall, a
     * pause, failures): the part stays started with its cursor, and goes on by itself as any download (a part a tap began), its
     * count carried with the cursor (T464). Stopped at the cap's 50 MB: started with its cursor too, but it waits for its tap
     * ([AutoResume.STOP_CAP], the row's "Continue part k"), which continues it as a new download with a new count. Cancelled: a first download's part keeps its cursor for Retry; an Update's part leaves the area whole, the part
     * to its tap again. Refused or failed: as a whole run's. The area's bytes are counted from the cache when its index is whole.
     */
    private fun partEnded(j: Job) {
        val done = j.state == "done"
        val counted = if (done && OnlineService.get(app).cache.ready) Areas.get(j.id)?.let { Areas.countBytes(it) } else null
        val ms = j.finishedAt - j.startedAt
        val resumed = j.resumedFrom != null
        Areas.update(j.id) { r ->
            val p = r.parts ?: Areas.Record.Parts(j.partsCount, j.part ?: 0, started = true)
            val updating = p.updating
            when {
                done -> {
                    val saved = (j.part ?: p.saved) + 1
                    val last = saved >= p.count
                    r.copy(
                        state = if (last || updating) "done" else "partial", error = null, cursor = null, autoResume = null, cancelled = false,
                        parts = if (last) p.copy(saved = p.count, started = false, updating = false, passVersions = null) else p.copy(saved = saved, started = false),
                        bytes = counted ?: if (updating) r.bytes else j.bytes0 + j.bytes.get() + if (resumed) 0L else j.cachedBytes.get(),
                        downloadMs = (r.downloadMs ?: 0L) + ms,
                    )
                }
                j.state == "cancelled" && updating -> r.copy(state = "done", error = null, cursor = null, autoResume = null, cancelled = false, parts = p.copy(started = false))
                j.state == "refused" -> r.copy(state = j.stateBefore ?: "partial", error = j.error, autoResume = afterRun(r.autoResume, j.state, false, false, j.finishedAt, AppSettings.pinnedCacheMb), parts = p.copy(started = false))
                else -> r.copy(
                    state = j.state,
                    error = j.error ?: when {
                        j.state == "cancelled" -> null
                        j.capStopped -> capContinueLine(OfflineMapList.continuePart((j.part ?: p.saved) + 1)) // T464: it waits for its tap
                        j.pausedBy != null && j.state == "partial" -> RESUME_PAUSED
                        j.stalled != null && j.state == "partial" -> RESUME_STALLED
                        j.failed.get() > 0 -> failedTilesLine(j.failed.get())
                        else -> null
                    },
                    bytes = j.bytes0 + j.bytes.get(),
                    downloadMs = (r.downloadMs ?: 0L) + ms,
                    cursor = if (j.manifest == null) r.cursor else cursorNow(j, keepEarlier = !j.againDone),
                    autoResume = afterRun(r.autoResume, j.state, progressed = progressed(j), stalled = j.stalled != null && j.stalledByNetwork, now = j.finishedAt, budgetMb = AppSettings.pinnedCacheMb)
                        .let { a -> if (j.capStopped) (a ?: AutoResume()).copy(stopped = AutoResume.STOP_CAP, nextAt = 0L) else a },
                    parts = p,
                )
            }
        }
        if (done || (j.state == "cancelled" && Areas.get(j.id)?.parts?.started == false)) partManifestFile(j.id).delete()
        Log.i(Areas.TAG, "area ${j.name}: part ${(j.part ?: 0) + 1} of ${j.partsCount} ${j.state}; ${Areas.get(j.id)?.parts?.json()}")
    }

    /** T417: where the part under way keeps its manifest (its tiles alone, the cursor's rows), beside the area's whole one. */
    fun partManifestFile(id: String): java.io.File = java.io.File(Areas.manifestFile(id).parentFile, "$id.part.json")

    private fun savePartManifest(m: AreaManifest) {
        runCatching { partManifestFile(m.id).writeText(MiniJson.encode(m.json())) }.onFailure { Log.w(Areas.TAG, "saving the part manifest ${m.id} failed", it) }
    }

    /** T417: the manifest of the part under way, or null. */
    fun partManifest(id: String): AreaManifest? =
        runCatching { partManifestFile(id).takeIf { it.isFile }?.let { AreaManifest.parse(it.readText()) } }.getOrNull()

    /** T417: why a part does not start by itself (the resume check passes over such a record: `why` `tap`). */
    const val PART_WAITS = "the next part waits for its tap"
    // end T417

    /** T407: where an elevation update's manifest (the area's DEM tiles alone) lives while it runs or waits to go on, beside the area's. */
    fun updateManifestFile(id: String): java.io.File = java.io.File(Areas.manifestFile(id).parentFile, "$id.update.json")

    private fun saveUpdateManifest(m: AreaManifest) {
        runCatching { updateManifestFile(m.id).writeText(MiniJson.encode(m.json())) }.onFailure { Log.w(Areas.TAG, "saving the update manifest ${m.id} failed", it) }
    }

    /** T407: the elevation update's manifest of [id], or null. */
    fun updateManifest(id: String): AreaManifest? =
        runCatching { updateManifestFile(id).takeIf { it.isFile }?.let { AreaManifest.parse(it.readText()) } }.getOrNull()

    /** T407: an elevation update of [id] is under way or waits to go on (its manifest is on the phone). */
    fun updatingElevation(id: String): Boolean = runCatching { updateManifestFile(id).isFile }.getOrDefault(false)
    // end T407

    // T413
    /**
     * T413: whether an Update (or a Retry) of [r] fetches its elevation alone ([elevationOnlyUpdate]): it is older in `dem` alone and
     * holds the rest, being done, or with an elevation update under way, or, whatever state an earlier run of the whole area left it
     * in (stopped by the public map source's cap, partial, failed, cancelled), with its vector tiles held ([vectorHeld], counted in the
     * cache's index from [coverage], [Areas.coverage] when not given). [wait]: off the main thread, wait for the index first (a start;
     * the list's poll does not). False for a pack, an unreadable record or one whose raise of detail waits.
     */
    /**
     * T413 (the owner's "count the net change", 2026-12-01): the bytes of [r]'s elevation on the phone that an elevation update
     * replaces ([Areas.elevationBytes], the cache's index waited for off the main thread); 0 when they cannot be counted (the gross
     * figure is checked then).
     */
    private fun replacedElevation(r: Areas.Record): Long {
        if (!onMainThread()) runCatching { OnlineService.get(app).cache.awaitReady("AreaDownload.replacedElevation") }
        return if (OnlineService.get(app).cache.ready) Areas.elevationBytes(r) ?: 0L else 0L
    }

    /**
     * T416: whether [r]'s start must wait for the tile cache's index ([ready] false): an Update that may fetch its elevation
     * alone (older in `dem` alone), whose choice ([elevationOnly]) or budget ([replacedElevation]) the index counts.
     */
    fun needsCount(r: Areas.Record, ready: Boolean): Boolean =
        !ready && r.pack == null && r.opaque == null && r.raise == null && startNeedsCount(ready, runCatching { Areas.older(r) }.getOrNull())

    fun elevationOnly(r: Areas.Record, coverage: Map<String, Any?>? = null, wait: Boolean = false, older: List<String>? = runCatching { Areas.older(r) }.getOrNull()): Boolean {
        if (r.pack != null || r.opaque != null || r.raise != null || older != listOf(ELEVATION)) return false
        val updating = updatingElevation(r.id)
        if (r.state == "done" || updating) return elevationOnlyUpdate(r.state, older, updating)
        if (coverage == null && wait && !onMainThread()) runCatching { OnlineService.get(app).cache.awaitReady("AreaDownload.elevationOnly") }
        val cov = coverage ?: runCatching { Areas.coverage(r) }.getOrNull()
        return elevationOnlyUpdate(r.state, older, updating, vectorHeld = cov?.let(::vectorHeld) == true)
    }
    // end T413

    /** T386: the elevation's lowest zoom of [server]'s tiles (the public sources' z8, a server's z6), as [zooms] takes it. */
    fun demLo(server: String?): Int = if (server == DirectSources.SERVER) DirectSources.DEM_MIN_ZOOM else OnlineTiles.DEM_MIN_ZOOM

    /** T386: [r] changed to [to]: from the zooms it holds whole ([Areas.Record.heldArea]) and as recorded, its shape and name kept. */
    fun changeOf(r: Areas.Record, to: AreaDetail, server: String?): DetailChange.Change = DetailChange.of(r.heldArea, r.area.at(to), demLo(server), current = r.area)

    /** T386: the added tiles of [r]'s raise, made again when its file is gone. */
    private fun raiseManifestOf(r: Areas.Record, server: String?): AreaManifest =
        DetailChange.raiseManifest(DetailChange.of(r.heldArea, r.area, demLo(server)), source = "phone", generatedAt = java.time.Instant.now().toString())

    /** T386: why [r] offers no Detail, or null when it does (a drawn area or a disc kept whole, or one whose raise waits or runs). */
    fun detailRefusal(r: Areas.Record): String? = when {
        r.opaque != null -> io.github.jasondorjeshort.dystopo.areas.NeedsNewerApp.USER_SENTENCE
        r.pack != null || r.area.shape is AreaShape.Box -> DETAIL_PACK
        r.tripId != null -> TRIP_DETAIL_LINE
        job?.let { it.id == r.id && it.running } == true -> DETAIL_BUSY
        Areas.lowerings.any { it.id == r.id } -> DETAIL_BUSY
        r.state != "done" && r.raise == null -> DETAIL_NOT_SAVED
        else -> null
    }

    /**
     * T386: one choice of the Detail sheet for a record: [detail], its [label] ([detailLabel]), whether it is what the area holds
     * [now] or the detail a raise waits for ([pending]); its [bytes] after the change and [delta] against today's (the record's
     * bytes); for a lower [freedBytes] (what leaves the phone: tiles another area or a pin holds stay) and [counted] (from the cache,
     * else an estimate); for a raise the added tiles ([addedBytes], [addedTiles], [addedVectorTiles]) and [refusal] (the cap's or
     * the budget's sentence: no Start then).
     */
    class DetailOption(
        val detail: AreaDetail, val label: String, val now: Boolean, val pending: Boolean, val change: DetailChange.Change,
        val bytes: Long, val delta: Long, val freedBytes: Long, val counted: Boolean, val ownBytes: Long,
        val addedBytes: Long, val addedTiles: Int, val addedVectorTiles: Int, val refusal: String?, val overCap: Boolean, heldLabel: String,
    ) {
        val line: String = detailOptionLine(now, pending, bytes, delta, addedBytes, raise = change.raise)
        val note: String? = if (detail == AreaDetail.LESS) LESS_SEARCH_NOTE else null
        val confirm: String? = if (now) null else detailConfirmLine(change, label, heldLabel, freedBytes, addedBytes, addedTiles, ownBytes)

        fun json(): Map<String, Any?> = linkedMapOf(
            "detail" to detail.key, "label" to label, "now" to now, "pending" to pending, "line" to line, "note" to note, "confirm" to confirm,
            "bytes" to bytes, "delta" to delta, "freedBytes" to freedBytes, "ownBytes" to ownBytes, "counted" to counted,
            "added" to linkedMapOf("bytes" to addedBytes, "tiles" to addedTiles, "vectorTiles" to addedVectorTiles), "refusal" to refusal, "overCap" to overCap,
            "change" to change.json(), "id" to change.target.id,
        )
    }

    /**
     * T386: the Detail sheet's three choices for record [id] (Less, Medium, Full), off the main thread: the lower's freed bytes
     * from the cache when its index is whole (else the estimate), a raise's tiles planned (its cap and budget checked).
     */
    fun detailOptions(id: String): List<DetailOption> {
        val r = Areas.get(id) ?: throw NoSuchElementException("no area '$id'")
        detailRefusal(r)?.let { throw IllegalStateException(it) }
        val service = OnlineService.get(app)
        // T407: a lower needs no source (it frees what is on the phone); with none, a raise is refused by its own line
        val fetcher = service.fetcher
        val server = fetcher?.server ?: r.source
        val direct = server == DirectSources.SERVER
        val old = Areas.manifest(r.id) ?: localManifest(r.area, server)
        val heldLabel = detailLabel(r.heldArea)
        // T449: Less, Medium, Full; "Main roads only" first for an area at that level (a raise from it is the usual change of detail)
        val details = if (AreaDetail.ROADS in listOf(AreaDetail.of(r.area), AreaDetail.of(r.heldArea))) AreaDetail.entries else AreaDetail.MAPS
        return details.reversed().map { d ->
            val c = changeOf(r, d, server)
            val dropped = Areas.droppedBytes(r, DetailChange.droppedItems(old, c))
            val own = dropped["own"] as Long
            val added = if (c.raise) DetailChange.raiseManifest(c) else null
            val addedBytes = added?.bytes ?: 0L
            val cap = if (direct && added != null) raiseCapRefusalLine(added.vectorTileCount.toLong()) else null
            val refusal = cap ?: (if (added != null && fetcher == null) NO_SOURCE else null) ?: added?.let { budgetRefusal(c.target, Areas.budgetBytes(), it.bytes, 0L, AppSettings.pinnedCacheMb) }
            val now = c.target.id == r.heldArea.id
            // the area's figure is the row's: the record's bytes, counted from the cache (a part-fetched raise's tiles in it)
            val bytes = if (now) r.bytes else (r.bytes - own).coerceAtLeast(0L) + addedBytes
            DetailOption(
                d, detailLabel(c.target), now = now, pending = r.raise != null && c.target.id == r.area.id, c,
                bytes, bytes - r.bytes, dropped["freed"] as Long, dropped["counted"] == true, own,
                addedBytes, added?.tileCount ?: 0, added?.vectorTileCount ?: 0, refusal, cap != null, heldLabel,
            )
        }
    }

    /**
     * T386: changes record [id] to [to] with its shape kept (the Detail sheet's choice, `POST /areas/{id}/detail`). A lower (or the
     * held detail chosen again while a raise waits) frees what it drops ([Areas.applyDetail]) and fetches nothing. A raise is
     * refused before anything changes when the public source's cap or the budget refuses its added tiles; else the record is
     * re-keyed with its [Areas.Record.Raise], the added tiles' manifest saved, and with [start] the download of those alone begins
     * (the area usable at its old detail meanwhile); without it, "Later", the raise waits on the row for Start, through a restart.
     */
    fun changeDetail(id: String, to: AreaDetail, start: Boolean = true, chunkDelayMs: Long = 0): Map<String, Any?> {
        val r = Areas.get(id) ?: throw NoSuchElementException("no area '$id'")
        detailRefusal(r)?.let { throw IllegalStateException(it) }
        val service = OnlineService.get(app)
        // T407: a lower frees what is on the phone and fetches nothing, so it needs no source (nor the network); a raise does
        val change = changeOf(r, to, service.fetcher?.server ?: r.source)
        if (change.none) return linkedMapOf("id" to r.id, "unchanged" to true, "change" to change.json())
        if (!change.raise) return Areas.applyDetail(r, change, raise = null, chunkDelayMs).second + ("change" to change.json())
        val fetcher = service.fetcher ?: throw IllegalStateException(NO_SOURCE)
        val m = DetailChange.raiseManifest(change, source = if (fetcher.server == DirectSources.SERVER) "phone (public sources)" else "phone", generatedAt = java.time.Instant.now().toString())
        if (fetcher.server == DirectSources.SERVER) raiseCapRefusalLine(m.vectorTileCount.toLong())?.let { throw CapRefused(it) }
        budgetRefusal(change.target, Areas.budgetBytes(), m.bytes, 0L, AppSettings.pinnedCacheMb)?.let { throw BudgetRefused(it) }
        if (start) check(job?.running != true) { "an area download is already running (${job?.name}); DELETE /areas/download first" }
        val (n, out) = Areas.applyDetail(r, change, Areas.Record.Raise.of(change.held, deferred = !start), chunkDelayMs)
        Areas.saveRaiseManifest(m)
        val result = LinkedHashMap(out)
        result["change"] = change.json()
        result["raise"] = linkedMapOf("tiles" to m.tileCount, "vectorTiles" to m.vectorTileCount, "bytes" to m.bytes, "perRoute" to m.items.filterIsInstance<TilesItem>().associate { it.route to it.tiles.keys.sorted() }, "deferred" to !start)
        if (start) result["download"] = start(n.area, n.name, n.tripId)["download"]
        return result
    }

    /** T386: the row's Start on a raise that waits (or Retry on one that stopped): the added tiles' download, from its cursor. */
    fun startRaise(id: String): Map<String, Any?> {
        val r = Areas.get(id) ?: throw NoSuchElementException("no area '$id'")
        check(r.raise != null) { "area ${r.name} has no raise of detail waiting" }
        return start(r.area, r.name, r.tripId)
    }
    // end T386

    // T443b
    /**
     * T443b (ADR 0060, build step 3): one run's walk by cell, over T443g's [CellProgress]. [wanted] is what the walk covers: the
     * run's manifest's tiles taken in whole cells ([WantUnion.wholeCells], so for a whole area exactly [WantUnion.cellsOf], T466), or,
     * in direct mode when whole cells would pass the public source's 3,000 tiles ([walkCellsOf]: a part, ADR 0074, or an area near the
     * cap), the manifest's own cut of them, so the cap counts tiles as before. [continuing]: the record had earlier progress (its bytes add up).
     */
    class CellRun(val wanted: CellSet, val source: String, val freshness: CellFreshness, val whole: Boolean, val startedAt: Long, val continuing: Boolean) {
        @Volatile var atStart: CellProgress.Summary? = null
        @Volatile var atEnd: CellProgress.Summary? = null
        /** Cells made whole in this run (fetched, or found held with no record), and of them recorded with nothing fetched. */
        val completed = AtomicInteger()
        val recorded = AtomicInteger()
        /** Cells this run could not make whole (a failure appended, once a run), and held back now (failing in three runs). */
        val failedCells = AtomicInteger()
        @Volatile var heldBackAtStart = 0
        @Volatile var heldBackNow = 0
        /** Held-back cells a tap gave back to the walk (Retry, [CellProgress.retried]). */
        @Volatile var retried = 0
        /** The last cell of the finished prefix of the walk (the record's row cursor follows it, [syncRowCursor]), and the cell walked now. */
        @Volatile var lastDone: CellKey? = null
        @Volatile var current: CellKey? = null
        /** Cells the record's cursor counted whole that the ledger never had whole ([disagreementsOf]), and how many cells it was ahead of the cursor. */
        @Volatile var disagreements: List<Map<String, Any?>> = emptyList()
        @Volatile var disagreementCount = 0
        @Volatile var cursorCompared: String? = null
        /** Tiles of this run's cells that failed (the cell's mask), tried once more at the end. */
        val failedMasks = java.util.concurrent.ConcurrentHashMap<CellKey, Long>()

        fun json(): Map<String, Any?> = linkedMapOf(
            "cells" to wanted.size, "tiles" to wanted.tileCount, "wholeCells" to whole, "source" to source, "versions" to freshness.versions,
            "atStart" to atStart?.json(), "atEnd" to atEnd?.json(), "completed" to completed.get(), "recordedWithoutFetch" to recorded.get(),
            "failed" to failedCells.get(), "heldBackAtStart" to heldBackAtStart, "heldBackNow" to heldBackNow, "retried" to retried,
            "lastDone" to lastDone?.toString(), "current" to current?.toString(), "continuing" to continuing, "startedAt" to startedAt,
            "cursorCompared" to cursorCompared, "disagreements" to disagreements, "disagreementCount" to disagreementCount, "order" to "zoom, route, source, cell row, cell",
        )
    }

    /** T443b: a cell of the walk being fetched: its tiles not finished yet. */
    private class CellInFlight(val key: CellKey, val version: String, tiles: Int) {
        val left = AtomicInteger(tiles)
        /** A tile of it did not come (failed, or refused past the cap): the cell is not recorded whole. */
        @Volatile var bad = false
    }

    /** T443b: how long a run waits for the ledger's load (a small store's rebuild) before it walks rows from the cursor instead. */
    const val LEDGER_WAIT_MS = 30_000L

    /** T443b: the last run by cell of each area (`GET /areas/cells` after it ended), in memory. */
    private val lastCellRuns = java.util.concurrent.ConcurrentHashMap<String, Map<String, Any?>>()

    /** T443b: `GET /areas/cells` `lastRun` of [id]: the running job's walk, else the last one this process ran. */
    fun lastCellRun(id: String): Map<String, Any?>? = job?.takeIf { it.id == id && it.running }?.cells?.json() ?: lastCellRuns[id]

    /** T443b: `GET /areas/resume` `disagreements`: every area's last run by cell that found its cursor ahead of the ledger. */
    fun disagreements(): List<Map<String, Any?>> = (lastCellRuns.entries.map { it.key to it.value } + listOfNotNull(job?.takeIf { it.running && it.cells != null }?.let { it.id to it.cells!!.json() }))
        .toMap().flatMap { (id, run) -> (run["disagreements"] as? List<*>).orEmpty().map { d -> linkedMapOf("id" to id) + (d as Map<*, *>).entries.associate { it.key.toString() to it.value } } }

    /** T151's runs toward `MAX_FAILURES` ([afterRun]'s `progressed`): T443b, a walk by cell progressed when it completed a cell (ADR 0060's Failures). */
    private fun progressed(j: Job): Boolean = j.cells?.let { it.completed.get() > 0 } ?: (j.fetched.get() > 0)

    /** T356, T434: tile z/x/y of [route] is answered by a map on the phone at its own depth (a roads area keeps every z7 tile of its own). */
    private fun inPack(area: AreaOfInterest, route: String, z: Int, x: Int, y: Int): Boolean {
        if (io.github.jasondorjeshort.dystopo.routing.RoadsLayer.roadsOnly(area)) return false
        return inAnyPack(route, z, x, y, listOf(area.bounds)) // T443d: shared with the opening's plan
    }

    /** T356: tile z/x/y of [route] is held whole by a map on the phone at its own depth. T565b: one clipped at the map's edge too where the [grounds] wanted in it lie inside the map, else it is fetched. */
    private fun inAnyPack(route: String, z: Int, x: Int, y: Int, grounds: List<PackBounds>): Boolean {
        return when (route) {
            AreaManifest.ROUTE_DEM -> runCatching { app.tiles.held }.getOrNull()?.mapStores(io.github.jasondorjeshort.dystopo.packs.Holdings.Role.DEM, z, x, y, grounds) == true
            AreaManifest.ROUTE_OSM -> runCatching { app.tiles.held }.getOrNull()?.mapStores(io.github.jasondorjeshort.dystopo.packs.Holdings.Role.VECTOR, z, x, y, grounds) == true
            else -> false
        }
    }

    /**
     * T443b: what the store holds of a cell at the version the walk fetches ([HeldTiles]): the tiles the cache's index holds under any
     * source's current prefix ([Areas.cellMask]), and those a map on the phone answers ([inPack]; the walk skips them, as [fetchTile] does).
     */
    private fun heldTiles(area: AreaOfInterest, fetcher: OnlineFetcher, items: List<TilesItem>, packs: MutableMap<CellKey, Long>? = null): HeldTiles {
        val ext = items.associate { it.route to it.ext }
        val prefixes = items.associate { i -> i.route to fetcher.sourceList.map { it.prefix(i.route) } }
        val anyPack = runCatching { app.tiles.packs.regions.isNotEmpty() }.getOrDefault(true)
        return heldWithPacks(
            cached = { key -> ext[key.route]?.let { e -> Areas.cellMask(prefixes.getValue(key.route), e, key) } },
            inPack = { key, x, y -> inPack(area, key.route, key.z, x, y) }, anyPack = anyPack, packs = packs,
        )
    }


    /** T443b: the walk's standing for record [r] now (its whole manifest's cells), or null without a manifest, a source or a ready ledger. */
    fun cellProgressOf(r: Areas.Record): CellProgress? {
        val ledger = OnlineService.get(app).cells
        val fetcher = OnlineService.get(app).fetcher ?: return null
        if (!ledger.ready || r.pack != null || r.opaque != null) return null
        val m = Areas.manifest(r.id)?.takeIf { it.id == r.id } ?: return null
        val items = m.items.filterIsInstance<TilesItem>()
        val source = fetcher.serverKey
        val (wanted, _) = walkCellsOf(items, source, fetcher.server == DirectSources.SERVER)
        return CellProgress(wanted, heldTiles(r.area, fetcher, items), ledger.view(), CellFreshness(fetcher.currentVersions()[source].orEmpty().filterValues { it.isNotEmpty() }))
    }

    /**
     * T443b (ADR 0060, build step 3): the run's walk by cell. Resume is wanted minus present at every start ([CellProgress.toFetch], in
     * [Cells.ORDER]); the cursor of an earlier run is only compared ([disagreementsOf]). Each cell's missing tiles go through [fetchTile]
     * as the rows' did ([IN_FLIGHT] queued at most); a cell whose tiles all came (a hit, a tile the source lacks, a map's) appends
     * [CellProgress.completed], one with a failed tile is tried once more at the end and then appends [CellProgress.failed] once for the
     * run (not after a stall the network caused, a pause or a cancel), so three such runs hold it back. A tap gives the held-back cells
     * back ([CellProgress.retried]). The row cursor follows the finished prefix ([syncRowCursor]); held-back tiles stay owed in it.
     */
    private fun walkCells(j: Job, fetcher: OnlineFetcher, pool: java.util.concurrent.ExecutorService, items: List<TilesItem>, ledger: io.github.jasondorjeshort.dystopo.app.online.CellLedger) {
        val source = fetcher.serverKey
        val versions = fetcher.currentVersions()[source].orEmpty().filterValues { it.isNotEmpty() }
        val freshness = CellFreshness(versions)
        val (wanted, whole) = walkCellsOf(items, source, j.direct)
        val packs = java.util.concurrent.ConcurrentHashMap<CellKey, Long>() // T467: the maps' tiles by cell, for inPacks
        val held = heldTiles(j.area, fetcher, items, packs)
        val run = CellRun(wanted, source, freshness, whole, System.currentTimeMillis(), continuing = j.cursor0 != null || j.bytes0 > 0)
        j.cells = run
        if (io.github.jasondorjeshort.dystopo.app.Foreground.started) DownloadWorker.clearRefusal(j.id)
        fun progress() = CellProgress(wanted, held, ledger.view(), freshness)
        if (j.trigger == TRIGGER_USER) for (s in progress().heldBack()) s.record?.let { ledger.append(CellProgress.retried(it)); run.retried++ } // Retry
        val p = progress()
        var done0 = 0L
        var heldBack = 0
        val statuses = p.statuses().toList()
        for (s in statuses) {
            done0 += s.wantedTiles - s.missingTiles
            if (s.state == io.github.jasondorjeshort.dystopo.areas.CellState.HELD_BACK) {
                heldBack++
                owe(j, s.key, s.missing)
            }
        }
        run.atStart = p.summary()
        run.heldBackAtStart = heldBack
        // T443c: the want's per-cell summary, moved at each cell's end below (an area's whole manifest only: a part's or a raise's cells are a share)
        if (j.part == null && !j.raise) Areas.cellWalkStarted(j.id, source, wanted, statuses.filter { it.state == io.github.jasondorjeshort.dystopo.areas.CellState.PRESENT }.groupingBy { it.key.route }.eachCount(), versions)
        j.inPacks.addAndGet(packTiles(statuses, packs)) // T467: held by a map, never fetched (not in any cell's missing tiles)
        // The ledger wins over the cursor: an earlier run's cursor is compared, not followed (for the one wave with both, ADR 0060).
        j.cursor0?.takeIf { it.row != null }?.let { c ->
            if (versionsMoved(j.versionsBefore.orEmpty(), fetcher.currentVersions())) run.cursorCompared = "versions moved: the cursor is void"
            else {
                val (list, n) = disagreementsOf(statuses, Cells.ofItems(source, items), c)
                run.disagreements = list
                run.disagreementCount = n
                run.cursorCompared = c.key
            }
        }
        j.planned.set(wanted.tileCount.toInt())
        j.done.set(done0.toInt())
        j.skipped.set(done0.toInt())
        j.againDone = true
        val byRoute = items.associateBy { it.route }
        val open = ArrayDeque<CellInFlight>()
        val permits = Semaphore(IN_FLIGHT)
        fun finished(c: CellInFlight) {
            if (!c.bad && !run.failedMasks.containsKey(c.key) && !j.cancelled) {
                val at = System.currentTimeMillis()
                ledger.append(CellProgress.completed(c.key, c.version, at))
                Areas.cellEnded(j.id, c.key, c.version, at) // T443c: the cell-end call
                run.completed.incrementAndGet()
            }
            synchronized(open) { while (open.isNotEmpty() && open.first().left.get() <= 0) run.lastDone = open.removeFirst().key }
        }
        val xy = IntArray(128)
        // T443d: an automatic refresh walks in the plan's order, its held-back cells once a run, and stops after the cells in flight at the day's limit
        val toWalk = j.auto?.let { a -> autoWalk(statuses, a, j).asSequence() } ?: p.toFetch()
        walk@ for (s in toWalk) {
            if (j.cancelled || stalledNow(j, moveCursor = true) || j.capStopped) break
            if (j.auto != null && RefreshCount.reached()) { j.limitStopped = true; break } // T443d: no new cell past the day's limit
            if (System.currentTimeMillis() - j.lastCursorSave >= CURSOR_SAVE_MS) saveCursor(j)
            val version = freshness.version(s.key)
            val c = CellInFlight(s.key, version, maxOf(s.missingTiles, 1))
            synchronized(open) { open.addLast(c) }
            run.current = s.key
            if (s.missing == 0L) { // held with no record: recorded, nothing fetched
                if (j.auto != null) Cells.forEachTile(s.key, s.wanted) { x, y -> io.github.jasondorjeshort.dystopo.app.routing.RoutePieces.reached(s.key.route, s.key.z, x, y) } // T578b
                run.recorded.incrementAndGet()
                c.left.set(0)
                finished(c)
                continue
            }
            val item = byRoute[s.key.route] ?: continue
            var n = 0
            Cells.forEachTile(s.key, s.missing) { x, y -> xy[2 * n] = x; xy[2 * n + 1] = y; n++ }
            for (i in 0 until n) {
                if (j.cancelled || stalledNow(j, moveCursor = true) || j.capStopped) break@walk // the cell stays unfinished: the prefix stops before it
                val x = xy[2 * i]
                val y = xy[2 * i + 1]
                permits.acquire()
                try {
                    pool.execute {
                        try {
                            val ok = try {
                                fetchTile(j, fetcher, item, s.key.z, x, y, counted = false)
                            } catch (e: Exception) {
                                Log.w(Areas.TAG, "an area tile of ${s.key.route} failed", e)
                                false
                            }
                            if (!ok) c.bad = true
                            if (!ok && !j.capStopped && !j.cancelled) {
                                j.failedNow.incrementAndGet()
                                run.failedMasks.merge(s.key, Cells.bit(s.key, x, y)) { a, b -> a or b }
                                synchronized(j.failedRows) { j.failedRows.getOrPut(s.key.route) { HashMap() }.getOrPut(s.key.z) { TileSet(s.key.z) }.add(x, y) }
                            }
                            if (c.left.decrementAndGet() == 0) finished(c)
                        } finally {
                            permits.release()
                        }
                    }
                } catch (e: java.util.concurrent.RejectedExecutionException) {
                    permits.release()
                    throw e
                }
            }
        }
        permits.acquire(IN_FLIGHT) // every tile queued has finished
        permits.release(IN_FLIGHT)
        // The failed cells' tiles once more, as the rows' were (T151), when the walk was not cut short.
        if (run.failedMasks.isNotEmpty() && !j.cancelled && j.stalled == null && !j.capStopped && !j.limitStopped) { // T443d: nor at the day's limit
            j.state = "retry"
            fetcher.retryNow()
            j.failed.set(0)
            val again = run.failedMasks.entries.sortedWith { a, b -> Cells.ORDER.compare(a.key, b.key) }.map { it.key to it.value }
            run.failedMasks.clear()
            val left = AtomicInteger(0)
            for ((key, mask) in again) {
                val item = byRoute[key.route] ?: continue
                val c = CellInFlight(key, freshness.version(key), mask.countOneBits())
                Cells.forEachTile(key, mask) { x, y ->
                    if (j.cancelled || j.capStopped) { c.bad = true; c.left.decrementAndGet(); return@forEachTile }
                    permits.acquire()
                    left.incrementAndGet()
                    pool.execute {
                        try {
                            val ok = runCatching { fetchTile(j, fetcher, item, key.z, x, y, counted = true) }.getOrDefault(false)
                            if (!ok) c.bad = true
                            if (!ok && !j.capStopped && !j.cancelled) run.failedMasks.merge(key, Cells.bit(key, x, y)) { a, b -> a or b }
                            if (c.left.decrementAndGet() == 0 && !c.bad && !run.failedMasks.containsKey(key) && !j.cancelled) {
                                val at = System.currentTimeMillis()
                                ledger.append(CellProgress.completed(key, c.version, at))
                                Areas.cellEnded(j.id, key, c.version, at) // T443c: the cell-end call
                                run.completed.incrementAndGet()
                            }
                        } finally {
                            permits.release()
                        }
                    }
                }
            }
            permits.acquire(IN_FLIGHT)
            permits.release(IN_FLIGHT)
            // the cursor owes the tiles still failing, and the held-back ones (a second walk cut short keeps every tile of the first)
            if (!j.cancelled && j.stalled == null && !j.capStopped) synchronized(j.failedRows) {
                j.failedRows.clear()
                for ((key, mask) in run.failedMasks) Cells.forEachTile(key, mask) { x, y -> j.failedRows.getOrPut(key.route) { HashMap() }.getOrPut(key.z) { TileSet(key.z) }.add(x, y) }
                for (s in statuses) if (s.state == io.github.jasondorjeshort.dystopo.areas.CellState.HELD_BACK) owe(j, s.key, s.missing)
            }
        }
        // ADR 0060's Failures: once a run for each cell it could not make whole, unless the run was cut off by the network, paused or cancelled.
        val cutShort = j.cancelled || j.pausedBy != null || (j.stalled != null && j.stalledByNetwork) || j.capStopped
        if (!cutShort) for ((key, _) in run.failedMasks) {
            val v = freshness.version(key)
            ledger.append(CellProgress.failed(ledger.view().record(key, v), key, v))
            run.failedCells.incrementAndGet()
        }
        val end = progress().summary()
        run.atEnd = end
        run.heldBackNow = end.heldBack
        run.current = null
        Log.i(Areas.TAG, "area ${j.name}: by cell ${run.json().filterKeys { it in setOf("cells", "completed", "failed", "heldBackNow", "disagreementCount") }}, at start ${run.atStart?.json()}")
    }

    // T443d
    /**
     * T443d (ADR 0060 as amended 2026-12-05): what an automatic refresh hands the walk: the plan's [order] over cell keys
     * ([io.github.jasondorjeshort.dystopo.areas.RefreshPlan.order]; null: [Cells.ORDER]), the automatic [run] it belongs to, and the
     * held-back cells already tried in that run ([heldBackTried], in memory: a held-back cell is retried once per automatic run).
     */
    class AutoWalk(val run: Int, val order: Comparator<CellKey>?, val heldBackTried: MutableSet<CellKey>)

    /**
     * T443d: the cells an automatic refresh walks, from the walk's [statuses]: the absent and stale ones, and each held-back one not
     * yet tried in [a]'s run (added to it now), in the plan's order.
     */
    private fun autoWalk(statuses: List<CellStatus>, a: AutoWalk, j: Job): List<CellStatus> {
        val out = ArrayList<CellStatus>()
        for (s in statuses) when (s.state) {
            io.github.jasondorjeshort.dystopo.areas.CellState.ABSENT, io.github.jasondorjeshort.dystopo.areas.CellState.STALE -> out += s
            io.github.jasondorjeshort.dystopo.areas.CellState.HELD_BACK -> if (a.heldBackTried.add(s.key)) { out += s; j.heldBackWalked.incrementAndGet() }
            else -> Unit
        }
        a.order?.let { o -> out.sortWith { x, y -> o.compare(x.key, y.key) } }
        return out
    }

    /**
     * T443d: what the store holds of any cell, for the opening's plan ([AutoRefresh]): the tiles the cache's index holds under every
     * source's current prefix ([Areas.cellMask]), and those a map on the phone answers (as [heldTiles], without one area's roads rule).
     */
    internal fun storeHeld(fetcher: OnlineFetcher): HeldTiles {
        val ext = mapOf(AreaManifest.ROUTE_DEM to "png", AreaManifest.ROUTE_OSM to "pbf")
        val prefixes = ext.keys.associateWith { route -> fetcher.sourceList.map { it.prefix(route) } }
        val anyPack = runCatching { app.tiles.packs.regions.isNotEmpty() }.getOrDefault(true)
        val grounds = Areas.list.filter { it.pack == null }.map { it.area.bounds } // T565b
        return heldWithPacks(
            cached = { key -> ext[key.route]?.let { e -> Areas.cellMask(prefixes.getValue(key.route), e, key) } },
            inPack = { key, x, y -> inAnyPack(key.route, key.z, x, y, grounds) }, anyPack = anyPack,
        )
    }
    // end T443d

    /** T443b: [mask]'s tiles of cell [key] owed in the record's cursor (a held-back cell's, for a downgrade that walks rows). */
    private fun owe(j: Job, key: CellKey, mask: Long) {
        if (mask == 0L) return
        synchronized(j.failedRows) { Cells.forEachTile(key, mask) { x, y -> j.failedRows.getOrPut(key.route) { HashMap() }.getOrPut(key.z) { TileSet(key.z) }.add(x, y) } }
    }

    /**
     * T443b: the row cursor of a walk by cell ([DownloadCursor], what a v0.1.54 build resumes from): the rows of the run's manifest whole
     * up to the finished prefix's last cell ([CellRun.lastDone]): every row of an earlier zoom or route, and of its own the rows above its
     * cell row ([cursorRowsBefore]). Failed and held-back tiles in them are owed in the cursor ([Job.failedRows]).
     */
    private fun syncRowCursor(j: Job) {
        val run = j.cells ?: return
        val last = run.lastDone ?: return
        val items = j.manifest?.items?.filterIsInstance<TilesItem>() ?: return
        val (row, n) = cursorRowsBefore(AreaManifest.walk(items), last)
        if (n > j.wholePrefix || row != null && j.lastWhole == null) {
            j.lastWhole = row
            j.wholePrefix = n
        }
    }

    /** T151's stall rule (shared by the rows' and the cells' walks): [STALL_TILES] tiles in a row unavailable, or [MAX_FAILED_TILES] failed in the walk. */
    private fun stalledNow(j: Job, moveCursor: Boolean): Boolean {
        if (j.unavailableRun.get() >= STALL_TILES) {
            j.stalledByNetwork = j.lastUnavailable?.startsWith("server unreachable") == true
            j.stalled = "$STALL_TILES tiles in a row could not be fetched: ${j.lastUnavailable}"
        } else if (moveCursor && j.failedNow.get() >= MAX_FAILED_TILES) {
            j.stalled = "$MAX_FAILED_TILES tiles could not be fetched in this run"
        }
        return j.stalled != null
    }

    /** T572a: the logs read for [fetchedLogOf], with their files' time and length. */
    private val loggedMemo = HashMap<String, Triple<Long, Long, FetchedLog>>()

    /** T572a: the tiles area [id]'s download fetched, across its runs: the running one's own, else the file's, read again only when it changed. */
    fun fetchedLogOf(id: String): FetchedLog? {
        job?.takeIf { it.id == id }?.let { return it.fetchedLog }
        val f = fetchedFile(id).takeIf { it.isFile } ?: return null
        val time = f.lastModified()
        val length = f.length()
        synchronized(loggedMemo) { loggedMemo[id]?.takeIf { it.first == time && it.second == length }?.let { return it.third } }
        val l = runCatching { FetchedLog.parse(MiniJson.parseObject(f.readText())) }.getOrNull() ?: return null
        synchronized(loggedMemo) { loggedMemo[id] = Triple(time, length, l) }
        return l
    }

    /** T443b: where a download keeps the tiles it fetched from the network across its runs, beside its manifest. */
    fun fetchedFile(id: String): java.io.File = java.io.File(Areas.manifestFile(id).parentFile, "$id.fetched.json")

    /** T443b: [id]'s log, read back when the download goes on ([continuing]), else a new one (a tap's new download; the file goes). */
    private fun fetchedLogFor(id: String, continuing: Boolean): FetchedLog {
        val f = fetchedFile(id)
        if (!continuing) { runCatching { f.delete() }; return FetchedLog() }
        return runCatching { f.takeIf { it.isFile }?.let { FetchedLog.parse(MiniJson.parseObject(it.readText())) } }.getOrNull() ?: FetchedLog()
    }

    private fun saveFetched(j: Job) {
        if (j.fetchedLog.isEmpty) return
        runCatching {
            ReplaceFile.write(fetchedFile(j.id), MiniJson.encode(j.fetchedLog.json(withTiles = true)))
        }.onFailure { Log.w(Areas.TAG, "saving the fetched tiles of ${j.id} failed", it) }
    }

    /** T443b: `GET /areas/cells`' fetched figures of [id]: the running job's log, else its file. */
    fun fetchedJson(id: String): Map<String, Any?>? = (job?.takeIf { it.id == id }?.fetchedLog ?: runCatching { fetchedFile(id).takeIf { it.isFile }?.let { FetchedLog.parse(MiniJson.parseObject(it.readText())) } }.getOrNull())?.json(withTiles = false)
    // end T443b

    /** T152: a row of the walk being fetched: its index in the walk and the tiles of it not finished yet. */
    private class RowInFlight(val index: Int, val row: TileRow) {
        val left = AtomicInteger(row.count)
    }

    /**
     * T152: fetches the tiles of [rows] (the walk of [items]) on [pool], row by row, with at most [IN_FLIGHT] tiles queued,
     * so nothing here grows with the area. The tiles that failed (network or server) go into [failed] as row sets per route
     * and zoom, for a second walk. T151: [countDone] counts the tiles in `done`; [moveCursor] (the walk itself, not the
     * failed tiles walked again) keeps the row counts and the whole prefix, starting at index [firstIndex] of the walk (the
     * cursor's), and saves the cursor every [CURSOR_SAVE_MS]. The walk stops early ([Job.stalled]) when [STALL_TILES] tiles in
     * a row could not be fetched (the network stopped answering) or, in the walk itself, [MAX_FAILED_TILES] failed.
     */
    private fun fetchRows(
        j: Job, fetcher: OnlineFetcher, pool: java.util.concurrent.ExecutorService, items: List<TilesItem>, rows: Sequence<TileRow>,
        failed: HashMap<String, HashMap<Int, TileSet>>, countDone: Boolean, moveCursor: Boolean, firstIndex: Int = 0,
    ) {
        val byRoute = items.associateBy { it.route }
        val open = ArrayDeque<RowInFlight>() // rows started and not whole yet, in the walk's order (guarded by itself)
        val permits = Semaphore(IN_FLIGHT)
        fun tileDone(r: RowInFlight) {
            if (!moveCursor || r.left.decrementAndGet() != 0) return
            j.rowsDone.incrementAndGet()
            synchronized(open) {
                while (open.isNotEmpty() && open.first().left.get() == 0) open.removeFirst().let { w -> j.wholePrefix = w.index + 1; j.lastWhole = w.row }
            }
        }
        fun stalled(): Boolean = stalledNow(j, moveCursor)
        var index = firstIndex
        walk@ for (row in rows) {
            if (j.cancelled || stalled() || j.capStopped) break // T369: the cap's bytes
            if (moveCursor && System.currentTimeMillis() - j.lastCursorSave >= CURSOR_SAVE_MS) saveCursor(j)
            val item = byRoute.getValue(row.route)
            val r = RowInFlight(index++, row)
            if (moveCursor) {
                synchronized(open) { open.addLast(r) }
                j.rowsStarted.incrementAndGet()
                j.rowNow = row
            }
            for (x in row.x0..row.x1) {
                if (j.cancelled || stalled() || j.capStopped) break@walk
                permits.acquire()
                try {
                    pool.execute {
                        try {
                            val ok = try {
                                fetchTile(j, fetcher, item, row.z, x, row.y, counted = !countDone)
                            } catch (e: Exception) {
                                Log.w(Areas.TAG, "an area tile of ${row.route} failed", e)
                                false
                            }
                            if (!ok) {
                                if (moveCursor) j.failedNow.incrementAndGet()
                                synchronized(failed) { failed.getOrPut(row.route) { HashMap() }.getOrPut(row.z) { TileSet(row.z) }.add(x, row.y) }
                            }
                        } finally {
                            tileDone(r)
                            permits.release()
                        }
                    }
                } catch (e: java.util.concurrent.RejectedExecutionException) {
                    permits.release()
                    throw e
                }
            }
        }
        permits.acquire(IN_FLIGHT) // every tile queued has finished
        permits.release(IN_FLIGHT)
    }

    /**
     * T151: the cursor now: the last row of the whole prefix, with the failed tiles of the rows through it (a failure in a
     * later row is walked again after the cursor anyway). [keepEarlier]: the earlier failed tiles were not all walked again
     * (the run was cut short first), so the cursor it resumed from keeps them too. T464: with the run's count against the cap
     * as it ends (the run's end writes it).
     */
    private fun cursorNow(j: Job, keepEarlier: Boolean = false): DownloadCursor {
        syncRowCursor(j) // T443b: a walk by cell writes the rows it has made whole, for a downgrade
        val row = j.lastWhole
        val failed = synchronized(j.failedRows) { failedThrough(j.failedRows, row) }
        val kept = if (keepEarlier) mergeFailed(failed, j.resumedFrom?.failed.orEmpty()) else failed
        return DownloadCursor(row, j.wholePrefix, kept, System.currentTimeMillis(), j.vectorBytes.get(), j.largestTile.get())
    }

    /**
     * T151: saves [cursorNow] in the record when it moved (every [CURSOR_SAVE_MS] while rows complete). T464: with the count ahead
     * of the bytes ([countAhead]), as [saveCount] writes it, so a kill between two saves never leaves a count below the bytes fetched.
     */
    private fun saveCursor(j: Job) {
        j.lastCursorSave = System.currentTimeMillis()
        if (io.github.jasondorjeshort.dystopo.app.Foreground.started) DownloadWorker.clearRefusal(j.id) // T443b: the walk goes on with the screen on
        if (j.cells != null) { OnlineService.get(app).cells.flush(); saveFetched(j) } // T443b: the ledger first, so the cursor never runs ahead of it
        val c = cursorNow(j, keepEarlier = !j.againDone)
        val stamp = "${c.key} ${c.failedTiles}"
        if (stamp == j.savedCursor) return
        Areas.update(j.id) { r -> c.copy(vectorBytes = aheadOf(j, r.cursor)).let { n -> r.copy(cursor = n, bytes = j.bytes0 + j.bytes.get()) } } // the bytes with it, so a kill loses only the last seconds
        j.savedCursor = stamp
        j.cursorSaves++
    }

    // T464
    /**
     * T464 (ADR 0074's amendment): the count is written with the record's cursor ahead of the bytes: when the bytes counted plus room
     * for the tiles in flight reach the figure last written ([Job.countSaved], [countSaveDue]), a new one [COUNT_SAVE_STEP] further on
     * ([countAhead]). A kill (the app closed, the process stopped) then leaves a count at or above what was fetched, and the resume
     * goes on from it ([carriedCount]); the run's end writes the count itself ([cursorNow]). About 50 writes a download at most.
     */
    private fun saveCount(j: Job) {
        synchronized(j) {
            if (!countSaveDue(j.vectorBytes.get(), j.largestTile.get(), POOL, j.countSaved)) return
            Areas.update(j.id) { r -> r.copy(cursor = (r.cursor ?: DownloadCursor(null, savedAt = System.currentTimeMillis())).let { c -> c.copy(vectorBytes = aheadOf(j, c), largestTile = j.largestTile.get()) }) }
        }
    }

    /** T464: the count to write now, never below what the record holds ([Job.countSaved] follows it); called under the records' lock. */
    private fun aheadOf(j: Job, c: DownloadCursor?): Long =
        maxOf(countAhead(j.vectorBytes.get(), j.largestTile.get(), POOL), c?.vectorBytes ?: 0L).also { j.countSaved = it }

    /**
     * T464: a run the resume check or the chain would start whose carried count ([carriedCount]) is at the cap already (a kill
     * came between the stop and the run's end): nothing starts, the record says so and waits for its tap ([AutoResume.STOP_CAP]),
     * as a run stopped there does. The line, or null when the count leaves room. [part]: 0-based, of an area in parts.
     */
    private fun capAlreadyReached(old: Areas.Record, carried: Pair<Long, Long>, part: Int?): String? {
        if (!AreaLimit.directBytesReached(carried.first, carried.second, POOL)) return null
        val why = capContinueLine(part?.let { OfflineMapList.continuePart(it + 1) } ?: OfflineMapList.CONTINUE)
        Areas.update(old.id) { it.copy(error = why, autoResume = (it.autoResume ?: AutoResume()).copy(stopped = AutoResume.STOP_CAP, nextAt = 0L)) }
        Log.i(Areas.TAG, "area ${old.name}: at the cap with ${carried.first} bytes carried; waits for its tap")
        return why
    }

    /**
     * T464, the fixture (debug builds, `POST /areas/download?<area>&parts=capped`): [area] recorded as its first download left it
     * at the cap's 50 MB, nothing fetched: over the cap, in parts with its first part started and stopped there ("Part 1 of n stopped
     * at 50 MB", "Continue part 1"), else whole ("Part saved", "Continue"); its manifests kept, a cursor of no row with the count.
     * Cut as direct mode cuts it, whatever source is set, so the sweep's frame needs no direct mode.
     */
    fun recordCapped(area: AreaOfInterest, name: String): Map<String, Any?> {
        check(Areas.get(area.id) == null) { "area ${area.id} is on the phone already" }
        val whole = localManifest(area, DirectSources.SERVER)
        val cut = AreaParts.of(whole)
        val parts = if (cut.count > 1) Areas.Record.Parts(cut.count, 0, started = true) else null
        Areas.saveManifest(whole)
        if (parts != null) savePartManifest(cut.manifest(whole, 0))
        val count = AreaLimit.DIRECT_MAX_BYTES - POOL * 200_000L // as a run of 200 kB tiles stops (T369's stub)
        Areas.put(
            Areas.Record(
                id = area.id, name = name, area = area.withName(name), createdAt = System.currentTimeMillis(), pinned = true, state = "partial",
                source = DirectSources.SERVER, estimateBytes = whole.bytes, tiles = whole.tileCount, parts = parts, bytes = count,
                error = capContinueLine(parts?.let { OfflineMapList.continuePart(1) } ?: OfflineMapList.CONTINUE),
                cursor = DownloadCursor(null, savedAt = System.currentTimeMillis(), vectorBytes = count, largestTile = 200_000L),
                autoResume = AutoResume(stopped = AutoResume.STOP_CAP),
            ),
        )
        return linkedMapOf("kind" to area.kind, "id" to area.id, "parts" to cut.json(), "record" to Areas.get(area.id)?.json())
    }
    // end T464

    /** T151: [failed] (route, zoom: rows) as tile items of [items]' routes, for a walk. */
    private fun failedItems(items: List<TilesItem>, failed: Map<String, Map<Int, TileSet>>): List<TilesItem> =
        failed.mapNotNull { (route, sets) -> items.firstOrNull { it.route == route }?.let { TilesItem(it.route, it.ext, it.url, sets.filterValues { s -> s.size > 0 }, 0L) } }
            .filter { it.count > 0 }

    /** One tile of [item] at [z]/[x]/[y]: false when it could not be fetched now (network or server). */
    private fun fetchTile(j: Job, fetcher: OnlineFetcher, item: TilesItem, z: Int, x: Int, y: Int, counted: Boolean): Boolean {
        if (j.cancelled) return true
        if (j.capStopped) return false // T369: a tile queued past the cap stays owed (its row is not whole) and is not fetched
        // T356 (ADR 0066): skipped only where a map stores the tile at its own depth; a map answers deeper elevation by
        // overzoom, so a z15 area inside a map to z11 skipped its elevation before.
        val inPack = inPack(j.area, item.route, z, x, y) // T443b: shared with the walk's held tiles
        // end T356
        if (inPack) {
            j.inPacks.incrementAndGet()
            if (!counted) j.done.incrementAndGet()
            return true
        }
        if (j.auto != null) io.github.jasondorjeshort.dystopo.app.routing.RoutePieces.reached(item.route, z, x, y) // T578b: before the tile changes
        val path = "$z/$x/$y.${item.ext}"
        val transform: (ByteArray) -> ByteArray = if (item.route == AreaManifest.ROUTE_OSM) OnlineFetcher::gunzipIfNeeded else { b -> b }
        var got = DirectSources.download { fetcher.get(item.route, path, transform, fresh = true) } // T95: the current version, so a download again refreshes; T355: a download
        // T398: a map view keeps its elevation past z12 as a copy of z12 (marked); the area's rows are rendered to z14 instead.
        if (j.direct && OnlineService.get(app).direct.dropCoarseCopy(fetcher, item.route, path, got)) {
            j.sharpened.incrementAndGet()
            got = DirectSources.download { fetcher.get(item.route, path, transform, fresh = true) }
        }
        val ok = when (val f = got) {
            is Fetch.Hit -> {
                if (!valid(item.route, f.bytes)) {
                    Areas.cacheKeys(item.route, path, held = false).forEach { OnlineService.get(app).cache.remove(it) } // T242: one key, also while indexing
                    j.invalid.incrementAndGet()
                } else if (f.cached) {
                    j.cached.incrementAndGet()
                    j.cachedBytes.addAndGet(f.bytes.size.toLong())
                } else {
                    j.fetched.incrementAndGet()
                    j.bytes.addAndGet(f.bytes.size.toLong())
                    j.fetchedLog.add(item.route, z, x, y, f.bytes.size.toLong()) // T443b: a tile fetched twice in one download counts in refetchedBytes
                    if (j.auto != null) { RefreshCount.add(f.bytes.size.toLong()); j.countedBytes.addAndGet(f.bytes.size.toLong()) } // T443d: automatic work counts, a tap never
                    // T369: the vector bytes fetched from the public source, against its 50 MB a download.
                    if (j.direct && item.route == AreaManifest.ROUTE_OSM) {
                        val n = f.bytes.size.toLong()
                        if (AreaLimit.directBytesReached(j.vectorBytes.addAndGet(n), j.largestTile.accumulateAndGet(n, ::maxOf), POOL)) j.capStopped = true
                        if (countSaveDue(j.vectorBytes.get(), j.largestTile.get(), POOL, j.countSaved)) saveCount(j) // T464: the count kept ahead of the bytes
                    }
                }
                j.unavailableRun.set(0)
                true
            }
            Fetch.Missing -> { j.missing.incrementAndGet(); j.unavailableRun.set(0); true }
            is Fetch.Unavailable -> { j.failed.incrementAndGet(); j.lastUnavailable = f.reason; j.unavailableRun.incrementAndGet(); false }
        }
        if (!counted) j.done.incrementAndGet()
        return ok
    }

    private fun valid(route: String, bytes: ByteArray): Boolean = when (route) {
        AreaManifest.ROUTE_DEM -> bytes.size > 8 && bytes[0] == 0x89.toByte() && bytes[1] == 'P'.code.toByte() && bytes[2] == 'N'.code.toByte() && bytes[3] == 'G'.code.toByte()
        else -> true
    }

    /**
     * The corridor's contour tiles (the map's 512-px contour zooms up to one past the DEM), made and cached now. T152: row
     * by row with at most [IN_FLIGHT] queued, as the tiles are.
     */
    private fun makeContours(j: Job, pool: java.util.concurrent.ExecutorService) {
        val hi = minOf(j.area.demTop, OnlineTiles.DEM_MAX_ZOOM) + 1 // T157: one past the area's DEM (a medium area's z13)
        val lo = maxOf(j.area.minZoom, OnlineTiles.CONTOUR_MIN_ZOOM)
        val permits = Semaphore(IN_FLIGHT)
        for (z in lo..hi) {
            if (j.cancelled) break
            TileCover.of(j.area, z).forEachRow { y, x0, x1 ->
                for (x in x0..x1) {
                    if (j.cancelled) return@forEachRow
                    permits.acquire()
                    pool.execute {
                        try {
                            if (!j.cancelled && runCatching { app.tiles.contourTile(z, x, y).status == 200 }.getOrDefault(false)) j.contourTiles.incrementAndGet()
                        } finally {
                            permits.release()
                        }
                    }
                }
            }
        }
        permits.acquire(IN_FLIGHT)
        permits.release(IN_FLIGHT)
    }

    /**
     * T140: the `GET /area` answer of each server (empty for a server without one); [serverShapesOf] reads its shapes (box
     * and corridor when it names none: a server from before T140), T157 [serverZoomCapsOf] its zoom caps (none before T157).
     */
    private val areaHelpByServer = java.util.concurrent.ConcurrentHashMap<String, Map<String, Any?>>()

    private fun serverAreaHelp(server: String): Map<String, Any?> = areaHelpByServer.getOrPut(server) {
        val conn = CleartextPolicy.open("${server.trimEnd('/')}/area")
        try {
            conn.connectTimeout = 5_000
            conn.readTimeout = 10_000
            if (conn.responseCode == 200) MiniJson.parseObject(conn.inputStream.use { it.readBytes().decodeToString() }) else emptyMap()
        } catch (e: IOException) {
            return emptyMap() // not kept: asked again next time
        } finally {
            conn.disconnect()
        }
    }

    /** `POST <server>/area` for [area] as tile lists (`pack=0`); null when the server has no `/area` (older) or cannot be reached. */
    private fun serverManifest(server: String, area: AreaOfInterest, j: Job?): AreaManifest? {
        if (area.kind !in AreaShape.KINDS.take(2) && area.kind !in serverShapesOf(serverAreaHelp(server))) return null // T140: it does not read this shape
        // T157: a server from before the medium detail would ignore demMaxZoom and list the DEM to maxZoom: the phone makes it.
        if (area.demMaxZoom != null && AreaManifest.ROUTE_DEM !in serverZoomCapsOf(serverAreaHelp(server))) {
            j?.serverNote = "the server does not read demMaxZoom (GET /area zoomCaps); the phone made the manifest"
            return null
        }
        val conn = CleartextPolicy.open("${server.trimEnd('/')}/area?pack=0")
        return try {
            conn.requestMethod = "POST"
            conn.connectTimeout = 5_000
            conn.readTimeout = 30_000
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json")
            val body = MiniJson.encode(area.json()).toByteArray()
            conn.setFixedLengthStreamingMode(body.size)
            conn.outputStream.use { it.write(body) }
            val status = conn.responseCode
            val text = (if (status < 400) conn.inputStream else conn.errorStream)?.use { it.readBytes().decodeToString() }.orEmpty()
            when (status) {
                // T157: a manifest of another area (a server that dropped a field it does not know) is not this one's.
                200 -> AreaManifest.parse(text).copy(source = server).takeIf { it.id == area.id }
                    ?: null.also { j?.serverNote = "the server's manifest was for another area (it did not keep every field); the phone made it" }
                404, 405 -> null // a server from before T75: make the lists here
                // T140 (ADR 0041 §3): a server from before the polygon kind ("kind must be box or corridor"): the lists are made here.
                400 -> if (serverError(text).startsWith("kind must be")) null else throw IOException("server refused the area (HTTP 400): ${serverError(text)}")
                // T152: over a server's limit (DYSTOPO_AREA_MAX_TILES, or an older server's heap check): the phone's own manifest
                // is the path past it; the tiles still come from the server's tile routes.
                413 -> null.also { j?.serverNote = "the server's manifest was refused (HTTP 413: ${serverError(text)}); the phone made it" }
                else -> throw IOException("server refused the area (HTTP $status): ${runCatching { MiniJson.parseObject(text)["error"] }.getOrNull() ?: text.take(200)}")
            }
        } catch (e: IOException) {
            if (e.message?.startsWith("server refused") == true) throw e
            Log.w(Areas.TAG, "no manifest from $server: ${e.message}; making it here")
            j?.error = null
            null
        } finally {
            conn.disconnect()
        }
    }

    /**
     * The manifest of a corridor made on the phone: DEM tiles from the source's lowest zoom (contours sample
     * coarser zooms than they show) to the area's deepest, vector tiles to z14, one tile of margin, plus the
     * bundled style assets and what the phone makes itself. [server] is the fetcher's target.
     */
    fun localManifest(area: AreaOfInterest, server: String?): AreaManifest {
        val direct = server == DirectSources.SERVER
        val (demZooms, osmZooms) = zooms(area, server)
        // T434 (ADR 0073, ADR 0075): an area at z7 alone (a roads row, a "Main roads only" area) holds its vector tiles alone, with
        // no margin ([io.github.jasondorjeshort.dystopo.routing.RoadsLayer.MARGIN]) and nothing made from elevation.
        val roads = io.github.jasondorjeshort.dystopo.routing.RoadsLayer.roadsOnly(area)
        val items = ArrayList<ManifestItem>(AreaManifest.tileItems(area, demZooms, osmZooms, margin = if (roads) io.github.jasondorjeshort.dystopo.routing.RoadsLayer.MARGIN else 1))
        if (!roads) items += LocalItem(ManifestItem.KIND_CONTOURS, "dem", true, "contour, hillshade and cliff tiles are made on the phone from the DEM tiles")
        items += LocalItem(ManifestItem.KIND_GRAPH, null, false, "${if (area.shape is AreaShape.Polygon) "an area" else "a corridor"} is tiles in the cache; the trail graph is built from vector packs")
        items += AssetItem(ManifestItem.KIND_GLYPHS, "/glyphs/{fontstack}/{range}.pbf", 0, 0, bundled = true)
        items += AssetItem(ManifestItem.KIND_SPRITE, "/{file}", 4, 0, bundled = true, names = listOf("sprite.json", "sprite.png", "sprite@2x.json", "sprite@2x.png"))
        return AreaManifest(
            area.id, area.name ?: area.id, area, AreaManifest.STATUS_READY, items, source = if (direct) "phone (public sources)" else "phone",
            generatedAt = java.time.Instant.now().toString(),
        )
    }

    /**
     * T140: the DEM and vector zooms of [area]'s manifest for [server] (DEM from the source's lowest zoom, vector to z14).
     * T157: the DEM to the area's `demMaxZoom` when it has one ([AreaOfInterest.demZooms]).
     */
    fun zooms(area: AreaOfInterest, server: String?): Pair<IntRange, IntRange?> {
        val demLo = if (server == DirectSources.SERVER) DirectSources.DEM_MIN_ZOOM else OnlineTiles.DEM_MIN_ZOOM
        // T434: an area at z7 alone (a roads row) has no elevation tiles (the sources' elevation starts deeper).
        if (io.github.jasondorjeshort.dystopo.routing.RoadsLayer.roadsOnly(area)) return IntRange.EMPTY to area.osmZooms(OnlineTiles.OSM_MAX_ZOOM)
        return area.demZooms(demLo, OnlineTiles.DEM_MAX_ZOOM) to area.osmZooms(OnlineTiles.OSM_MAX_ZOOM)
    }

    private fun serverError(text: String): String = runCatching { MiniJson.parseObject(text)["error"]?.toString() }.getOrNull() ?: text.take(200)

    /** T140 (ADR 0041 §5): the less-detail alternative's deepest zoom (z8 to z13). */
    const val LESS_DETAIL_MAX_ZOOM = 13

    private const val POOL = 6
    /** T152: tiles queued at most (the walk waits for a slot), so the work in hand never grows with the area. */
    private const val IN_FLIGHT = POOL * 4

    /** T151: the trigger of a download the user started (a tap, a route, a trip's corridor). */
    const val TRIGGER_USER = "user"

    /** T443d: the opening's automatic refresh ([AutoRefresh]): counted against the day's limit ([RefreshCount]), never a tap. */
    const val TRIGGER_REFRESH = "refresh"

    /** T151: the cursor is saved at most this often while rows complete (and when the run ends): a kill loses a few seconds. */
    const val CURSOR_SAVE_MS = 2_000L

    /**
     * T151: tiles in a row that could not be fetched before the walk stops as stalled (two full queues: every worker failed
     * twice over, which a lost network or a down server does within seconds, while a few bad tiles never do).
     */
    const val STALL_TILES = IN_FLIGHT * 2

    /** T151: failed tiles in one walk before it stops, which bounds the failed rows the record keeps (a few KB at most). */
    const val MAX_FAILED_TILES = 512
    internal const val NO_SOURCE = "no online source: set a server (Settings › Sources) or let the phone read the sources"
}

/**
 * T91: why a download of about [estimateBytes] may not start, with [pinnedBytes] already pinned ([alreadyBytes] of them
 * this area's own, from an earlier download) and a budget of [budgetMb]; null when it fits. Pure, tested.
 */
internal fun budgetError(pinnedBytes: Long, estimateBytes: Long, alreadyBytes: Long, budgetMb: Long): String? {
    val mb = 1024L * 1024L
    val after = pinnedBytes - minOf(alreadyBytes, pinnedBytes) + estimateBytes
    if (after <= budgetMb * mb) return null
    return "Offline maps in the budget would use about ${aboutMb(after)}, over its ${io.github.jasondorjeshort.dystopo.app.storage.Storage.sizeLabel(budgetMb)}: remove one or raise the budget in Settings › Storage" // T115: "128 GB", not "131072 MB"
}

/**
 * T95: a size for the user, "29 MB" (nearest whole MB from 10 MB) or "4.2 MB" (one decimal below), so the trip's
 * Offline offer and the budget message say the same number for the same bytes. Pure, tested.
 */
internal fun aboutMb(bytes: Long): String {
    val mb = bytes / 1_048_576.0
    return if (mb >= 10) String.format(java.util.Locale.US, "%.0f MB", mb) else String.format(java.util.Locale.US, "%.1f MB", mb)
}

/**
 * T140 (ADR 0041 §4, §5): a drawn area or the area around a point (a polygon, or the one-point corridor), whose plan and
 * budget refusal are the area sheet's; a trip's corridor keeps T95's.
 */
internal fun userShape(area: AreaOfInterest): Boolean = when (val s = area.shape) {
    is AreaShape.Polygon -> true
    is AreaShape.Corridor -> s.points.size == 1
    is AreaShape.Box -> false
}

/** T140: `box`, `corridor`, `disc` (a one-point corridor) or `polygon`. */
internal fun shapeName(area: AreaOfInterest): String = if (area.shape is AreaShape.Corridor && (area.shape as AreaShape.Corridor).points.size == 1) "disc" else area.kind

private fun bufferOf(area: AreaOfInterest): Double? = when (val s = area.shape) {
    is AreaShape.Corridor -> s.bufferM
    is AreaShape.Polygon -> s.bufferM
    is AreaShape.Box -> null
}

/** T140: the budget refusal for [area]: the area sheet's sentence for a drawn area or a disc, T91's for a trip's corridor. */
internal fun budgetRefusal(area: AreaOfInterest, pinnedBytes: Long, estimateBytes: Long, alreadyBytes: Long, budgetMb: Long): String? =
    if (userShape(area)) areaBudgetError(pinnedBytes, estimateBytes, alreadyBytes, budgetMb) else budgetError(pinnedBytes, estimateBytes, alreadyBytes, budgetMb)

/**
 * T140 (ADR 0041 §5, the owner's position): over the pinned budget, a drawn area or a disc says "This area is about
 * 450 MB; 1.6 GB of your 2 GB offline budget is in use. Make the area smaller, choose less detail, or raise the budget in
 * Settings › Storage."; null when it fits (the same test as [budgetError]). Pure, tested.
 */
internal fun areaBudgetError(pinnedBytes: Long, estimateBytes: Long, alreadyBytes: Long, budgetMb: Long): String? {
    if (budgetError(pinnedBytes, estimateBytes, alreadyBytes, budgetMb) == null) return null
    val inUse = pinnedBytes - minOf(alreadyBytes, pinnedBytes)
    return "This area is about ${aboutSize(estimateBytes)}; ${aboutSize(inUse)} of your ${budgetSize(budgetMb)} offline budget is in use. " +
        "Make the area smaller, choose less detail, or raise the budget in Settings › Storage."
}

/**
 * T140: [aboutMb] below 1 GB, else "1.6 GB"; T152: from 1 TB "11.5 TB" (areas past the old heap limit reach it); T170
 * (T152's follow-up): whole gigabytes from 100 GB, "174 GB". Pure, tested.
 */
internal fun aboutSize(bytes: Long): String = when {
    bytes >= 1L shl 40 -> String.format(java.util.Locale.US, "%.1f TB", bytes / 1_099_511_627_776.0)
    bytes >= 100L shl 30 -> String.format(java.util.Locale.US, "%.0f GB", bytes / 1_073_741_824.0)
    bytes >= 1L shl 30 -> String.format(java.util.Locale.US, "%.1f GB", bytes / 1_073_741_824.0)
    else -> aboutMb(bytes)
}

/**
 * T170 (T152's follow-up, "11818.4 GB of your 1024 GB"): the budget in [areaBudgetError]'s sentence in [aboutSize]'s units,
 * so both sizes read alike: the Storage screen's label up to 100 GB ("2 GB", "1.5 GB"), whole gigabytes from there
 * ("128 GB"), terabytes from 1 TB ("1 TB", "1.5 TB"). Pure, tested.
 */
internal fun budgetSize(budgetMb: Long): String = when {
    budgetMb >= 1L shl 20 -> String.format(java.util.Locale.US, "%.1f TB", budgetMb / 1_048_576.0).replace(".0 TB", " TB")
    budgetMb >= 100L shl 10 -> String.format(java.util.Locale.US, "%.0f GB", budgetMb / 1024.0)
    else -> io.github.jasondorjeshort.dystopo.app.storage.Storage.sizeLabel(budgetMb)
}

/**
 * T140 (ADR 0041 §5): the summary, "About 170 MB (1,300 tiles) at full detail"; "at less detail" for z8 to z13, the zooms
 * otherwise. T157: "at medium detail" for z8 to z14 with the elevation to z13 ([demMaxZoom]); another capped range says
 * both ("at zoom 8 to 14, elevation to 12"). T221: the medium line names its cap as the Areas card's [zoomText] does,
 * "at medium detail, elevation to z13". Pure, tested.
 */
internal fun sizeLine(bytes: Long, tiles: Int, minZoom: Int, maxZoom: Int, demMaxZoom: Int? = null): String {
    val detail = when {
        minZoom == AreaDetail.ROADS.minZoom && maxZoom == AreaDetail.ROADS.maxZoom -> "of ${detailWord(AreaDetail.ROADS)}" // T449
        demMaxZoom != null && minZoom == AreaDetail.MIN_ZOOM && maxZoom == AreaDetail.MEDIUM.maxZoom && demMaxZoom == AreaDetail.MEDIUM.demMaxZoom -> "at ${detailWord(AreaDetail.MEDIUM)} detail, elevation to z$demMaxZoom"
        demMaxZoom != null -> "at zoom $minZoom to $maxZoom, elevation to $demMaxZoom"
        maxZoom >= io.github.jasondorjeshort.dystopo.app.online.OnlineTiles.DEM_MAX_ZOOM -> "at ${detailWord(AreaDetail.FULL)} detail"
        minZoom == 8 && maxZoom == AreaDownload.LESS_DETAIL_MAX_ZOOM -> "at ${detailWord(AreaDetail.LESS)} detail"
        else -> "at zoom $minZoom to $maxZoom"
    }
    return "About ${aboutSize(bytes)} (${String.format(java.util.Locale.US, "%,d", tiles)} tiles) $detail"
}

// T369
/**
 * T369 (ADR 0031: the coordinator's words, listed for the owner): the refusal of a download over the public vector source's
 * cap, "This area needs about 4,600 map tiles, and the public map source allows 3,000 a download. Make the area smaller,
 * choose less detail, or set a server in Settings › Sources."; without "choose less detail" where less detail would not cut
 * the vector tiles ([lessHelps] false). Null within the cap. Names no other product. Pure, tested.
 */
internal fun capRefusalLine(vectorTiles: Long, lessHelps: Boolean): String? {
    if (!AreaLimit.overDirectCap(vectorTiles)) return null
    fun n(v: Long) = String.format(java.util.Locale.US, "%,d", v)
    return "This area needs about ${n(roundTiles(vectorTiles))} map tiles, and the public map source allows ${n(AreaLimit.DIRECT_MAX_TILES)} a download. " + capRemedies(lessHelps)
}

/** T369: the remedies the cap's sentences offer: a smaller area, less detail (where it helps) or a server. Pure, tested. */
/**
 * T417 (ADR 0074, ADR 0031): the Download card's sentence for an area over the public map source's cap with no server set, saved
 * in [parts] parts. T464 (ADR 0074's amendment): it names the 50 MB beside the 3,000 tiles and no longer promises one tap a part,
 * since a part dense with detail stops at the 50 MB and is continued by another: "This area needs about 9,100 map tiles, and the
 * public map source allows 3,000 map tiles and 50 MB a download, so it downloads in 4 parts, each started by a tap on its row in
 * Offline maps; a part dense with detail, such as a city, may need more than one tap."
 */
internal fun partsCardLine(vectorTiles: Long, parts: Int): String {
    fun n(v: Long) = String.format(java.util.Locale.US, "%,d", v)
    return "This area needs about ${n(roundTiles(vectorTiles))} map tiles, and the public map source allows ${n(AreaLimit.DIRECT_MAX_TILES)} map tiles and 50 MB a download, " +
        "so it downloads in $parts parts, each started by a tap on its row in Offline maps; a part dense with detail, such as a city, may need more than one tap."
}

/** T417: the Download card's button for an area in parts: "Save in 4 parts". */
internal fun savePartsLabel(parts: Int): String = "Save in $parts parts"

internal fun capRemedies(lessHelps: Boolean): String =
    if (lessHelps) "Make the area smaller, choose less detail, or set a server in $CAP_SERVER_PLACE." else "Make the area smaller, or set a server in $CAP_SERVER_PLACE."

/** T369: a tile count up to the next hundred from 1,000 ("about 4,600"; 3,001 reads "3,100", never the cap's own figure). Pure, tested. */
internal fun roundTiles(n: Long): Long = if (n < 1_000) n else (n + 99) / 100 * 100

/** T369: whether less detail cuts [area]'s vector tiles: its vector reaches past z13, where less detail stops. Pure, tested. */
internal fun lessDetailHelps(area: AreaOfInterest): Boolean = minOf(area.maxZoom, AreaManifest.OSM_MAX_ZOOM) > AreaDownload.LESS_DETAIL_MAX_ZOOM

/** T369: where a server is set, "Settings › Sources". */
internal val CAP_SERVER_PLACE = "${io.github.jasondorjeshort.dystopo.app.firstrun.Screens.SETTINGS} › ${io.github.jasondorjeshort.dystopo.app.firstrun.Screens.SOURCES}"

/** T369 (ADR 0031): the line of a download that reached the cap's 50 MB and stopped there, its tiles kept. */
internal val CAP_STOPPED = "Stopped at 50 MB, the most the public map source allows a download; the tiles fetched so far are kept. " + capRemedies(true)
// end T369

// T464
/**
 * T464 (ADR 0074's amendment, ADR 0031): the line of an area, or a part of one, whose download stopped at the cap's 50 MB and waits
 * for its tap, [action] the row's button: "Stopped at 50 MB, the most the public map source allows a download; the tiles fetched so
 * far are kept. Continue part 2 fetches the rest as a new download." Every such line begins with [CAP_STOP_PREFIX]. Pure, tested.
 */
internal fun capContinueLine(action: String): String =
    "$CAP_STOP_PREFIX, the most the public map source allows a download; the tiles fetched so far are kept. $action fetches the rest as a new download."

/** T464: how every line of a download stopped at the 50 MB begins (T369's [CAP_STOPPED] and [capStoppedLine] too). */
internal const val CAP_STOP_PREFIX = "Stopped at 50 MB"

/**
 * T464 (ADR 0074's amendment): the count (bytes, largest tile) a run of [old] starts from: an earlier run's of the same tap, kept with
 * the record's cursor, when the resume check or the chain goes on with an unfinished download ([trigger] not the user's); nothing for
 * a tap ([AreaDownload.TRIGGER_USER]: a new download, a new count), for a record not unfinished, or one with no cursor. Pure, tested.
 */
internal fun carriedCount(old: Areas.Record?, trigger: String): Pair<Long, Long> {
    if (old == null || trigger == AreaDownload.TRIGGER_USER || !unfinished(old)) return 0L to 0L
    val c = old.cursor ?: return 0L to 0L
    return c.vectorBytes.coerceAtLeast(0L) to c.largestTile.coerceAtLeast(0L)
}

/**
 * T464: the count written with the cursor while a run goes: the bytes counted, room for the tiles in flight ([inFlight] times the
 * largest), and [COUNT_SAVE_STEP] beyond, so up to the next write the bytes stay under it. Pure, tested.
 */
internal fun countAhead(vectorBytes: Long, largestTile: Long, inFlight: Int): Long = vectorBytes + inFlight * largestTile + COUNT_SAVE_STEP

/** T464: whether the count must be written again: the bytes plus the room for the tiles in flight reach the figure last written. Pure, tested. */
internal fun countSaveDue(vectorBytes: Long, largestTile: Long, inFlight: Int, saved: Long): Boolean = vectorBytes + inFlight * largestTile >= saved

/** T464: a write of the count every megabyte (a fiftieth of the cap): what a resume after a kill may count above the bytes fetched. */
internal const val COUNT_SAVE_STEP = 1_000_000L

/** T464: [cursor] with the count [carried] (bytes, largest tile); a cursor of no row when there is none and the count is not 0. Pure, tested. */
internal fun withCount(cursor: DownloadCursor?, carried: Pair<Long, Long>): DownloadCursor? = when {
    cursor != null -> cursor.copy(vectorBytes = carried.first, largestTile = carried.second)
    carried.first > 0 || carried.second > 0 -> DownloadCursor(null, savedAt = System.currentTimeMillis(), vectorBytes = carried.first, largestTile = carried.second)
    else -> null
}
// end T464

// T386
/**
 * T386 (T369's follow-up): the line of a download that reached the cap's 50 MB, with the remedies that fit its case: less detail
 * only where it would cut the vector tiles ([lessHelps]); a raise of detail never offers it. [CAP_STOPPED] is the one with it.
 */
internal fun capStoppedLine(lessHelps: Boolean): String =
    "Stopped at 50 MB, the most the public map source allows a download; the tiles fetched so far are kept. " + capRemedies(lessHelps)

/**
 * T386 (ADR 0031): a raise of detail over the public vector source's cap, counted on the added tiles alone: "Adding this detail
 * needs about 4,600 map tiles, and the public map source allows 3,000 a download. Make the area smaller, or set a server in
 * Settings › Sources." (a server or a smaller shape, never less detail). Null within the cap. Pure, tested.
 */
internal fun raiseCapRefusalLine(vectorTiles: Long): String? {
    if (!AreaLimit.overDirectCap(vectorTiles)) return null
    fun n(v: Long) = String.format(java.util.Locale.US, "%,d", v)
    return "Adding this detail needs about ${n(roundTiles(vectorTiles))} map tiles, and the public map source allows ${n(AreaLimit.DIRECT_MAX_TILES)} a download. " + capRemedies(false)
}

/** T386: a detail's name as the app writes it everywhere (wave 48's one function, [io.github.jasondorjeshort.dystopo.packs.HeldHere.detailOf], through [DetailOutline]): "Less detail". */
internal fun detailLabel(area: AreaOfInterest): String =
    if (AreaDetail.of(area) == AreaDetail.ROADS) detailTitle(AreaDetail.ROADS) // T449: not "Low detail"
    else DetailOutline.levelOf(area.maxZoom, area.demMaxZoom ?: area.maxZoom).label

/** T386 (ADR 0031): the Detail action on an area's row, its sheet's title and its words. */
internal const val DETAIL = "Detail"
internal const val DETAIL_INTRO = "The area keeps its shape. Less detail frees space; more detail downloads only what it adds."
internal const val LESS_SEARCH_NOTE = "Search finds fewer places at this detail."
internal const val TRIP_DETAIL_LINE = "Its detail follows the trip."
internal const val DETAIL_PACK = "A map from a file or a server keeps the detail it was made with."
internal const val DETAIL_BUSY = "Wait until the download or the change running now is over."
internal const val DETAIL_NOT_SAVED = "Its download has to finish first."
internal const val DETAIL_TAKEN = "This shape is already saved at that detail."
internal const val START_NOW = "Start now"
internal const val LATER = "Later"
internal const val LOWER = "Lower"
internal const val DROP_DOWNLOAD = "Drop the download"
internal const val CANCEL = "Cancel"

/** T386: a size in the Detail sheet, as the row writes it ([OfflineMapList.sizeText]: "705 kB", "4.9 MB", "17 MB"). */
internal fun detailSize(bytes: Long): String = OfflineMapList.sizeText(bytes)

/**
 * T386: a Detail choice's size line, its figures as the row's ([detailSize]): "On this phone now: 17 MB" (the record's bytes, the
 * row's figure); a lower "About 12 MB, 4.9 MB less", or "About 12 MB, nothing to download" when none of what it drops is on the
 * phone; a raise "About 19 MB, 7.6 MB more to download"; the detail a raise waits for "Waiting: about 7.6 MB more to download".
 * Never a zero figure. Pure, tested.
 */
internal fun detailOptionLine(now: Boolean, pending: Boolean, bytes: Long, delta: Long, addedBytes: Long, raise: Boolean = addedBytes > 0): String = when {
    now -> "On this phone now: ${detailSize(bytes)}"
    pending -> "Waiting: about ${detailSize(addedBytes)} more to download"
    raise -> "About ${detailSize(bytes)}, ${detailSize(addedBytes)} more to download"
    delta < 0 -> "About ${detailSize(bytes)}, ${detailSize(-delta)} less"
    else -> "About ${detailSize(bytes)}, nothing to download"
}

/** T386: why a lower frees nothing, in place of a zero figure ([ownBytes]: the dropped tiles of the area on the phone). */
internal fun nothingFreedLine(ownBytes: Long): String =
    if (ownBytes > 0) "Nothing is freed: another saved map uses these tiles." else "Nothing is freed: none of these tiles are on this phone."

/**
 * T386: what choosing [label] asks before it runs. A lower: "Lower to Less detail? This frees about 4.9 MB. Tiles another saved
 * map uses stay on the phone.", or with nothing to free "Lower to Less detail? Nothing is freed: another saved map uses these
 * tiles." ([nothingFreedLine]). The held detail chosen again while a raise waits: "Keep Medium detail and drop the download
 * that waits? This frees about 2.3 MB." A raise: "Full detail downloads about 7.6 MB more (50 tiles). The map stays at Medium
 * detail until it is done.", with " It also frees about 2.3 MB." when it drops what an earlier raise fetched. Sizes as the
 * row's ([detailSize]); never a zero figure. Pure, tested.
 */
internal fun detailConfirmLine(change: DetailChange.Change, label: String, heldLabel: String, freedBytes: Long, addedBytes: Long, addedTiles: Int, ownBytes: Long = freedBytes): String {
    val frees = if (freedBytes > 0) "This frees about ${detailSize(freedBytes)}." else nothingFreedLine(ownBytes)
    return when {
        change.raise -> "$label downloads about ${detailSize(addedBytes)} more (${String.format(java.util.Locale.US, "%,d", addedTiles)} ${if (addedTiles == 1) "tile" else "tiles"}). " +
            "The map stays at $heldLabel until it is done." + if (change.lower && freedBytes > 0) " It also frees about ${detailSize(freedBytes)}." else ""
        change.target.id == change.held.id -> "Keep $label and drop the download that waits? $frees"
        else -> "Lower to $label? $frees" + if (freedBytes > 0) " Tiles another saved map uses stay on the phone." else ""
    }
}
// end T386

/**
 * T416: whether a start of an area older in [older] waits for the tile cache's index ([ready] false): an Update that may fetch
 * the elevation alone (older in `dem` alone; [elevationOnlyUpdate]) is chosen and budgeted from the index's counts. Pure, tested.
 */
internal fun startNeedsCount(ready: Boolean, older: List<String>?): Boolean = !ready && older == listOf(ELEVATION)

/**
 * T416: whether [r]'s row reads Update available while the tile cache's index is built ([indexing]), before its vector tiles can
 * be counted ([AreaDownload.elevationOnly]): older in `dem` alone ([older]) and stopped by an earlier run of the whole area
 * ([OfflineMapList.pastRunStop]: the cap's refusal, a run cut short). Its stale stop ("needs about 5,900 map tiles") is not shown
 * meanwhile; its Update waits for the count and is decided then, the cap's sentence written again only if the vector tiles are
 * really missing. Pure, tested.
 */
internal fun behindWhileCounting(r: Areas.Record, older: List<String>?, indexing: Boolean): Boolean =
    indexing && older == listOf(ELEVATION) && r.pack == null && r.opaque == null && r.raise == null && OfflineMapList.pastRunStop(r)

// T407
/**
 * T407: whether an Update of a record in [state] fetches its elevation alone: the one content it is older in ([older], as
 * [Areas.older] names them) is the elevation (`dem`), and the record holds the rest whole (done) or an elevation update of it is
 * under way ([updating]: its manifest is on the phone, the record partial, failed or cancelled). T413: or its vector tiles are
 * held ([vectorHeld]) whatever state an earlier run of the whole area left it in (v0.1.47's cap refusal of an Update, a Retry of
 * it, a run cut short). Not for a record from another source (older in every name) nor one whose vector tiles are older too.
 * Pure, tested.
 */
internal fun elevationOnlyUpdate(state: String, older: List<String>?, updating: Boolean, vectorHeld: Boolean = false): Boolean =
    older == listOf(ELEVATION) && (state == "done" || updating || vectorHeld)

/**
 * T413: whether [coverage] ([Areas.coverage]) holds an area's vector tiles: at least [VECTOR_HELD_SHARE] of its manifest's vector
 * tiles on the phone (a tile the source has none of, at sea or past its data, is never cached, so all of them cannot be asked).
 * Null while it is not known (the cache's index being built, no manifest, no vector item). Pure, tested.
 */
internal fun vectorHeld(coverage: Map<String, Any?>): Boolean? {
    val osm = (coverage["routes"] as? Map<*, *>)?.get(AreaManifest.ROUTE_OSM) as? Map<*, *> ?: return null
    val tiles = (osm["tiles"] as? Number)?.toLong()?.takeIf { it > 0 } ?: return null
    val have = (osm["have"] as? Number)?.toLong() ?: return null
    return have >= Math.ceil(tiles * VECTOR_HELD_SHARE).toLong()
}

/**
 * T413, the owner's "count the net change" (2026-12-01): an elevation update is checked against the pinned budget by what the area
 * grows by, the new elevation's estimate ([estimateBytes]) less the elevation it replaces ([replacedBytes], on the phone now); while
 * it runs the phone may hold both copies past the budget for a while (accepted). Over it (ADR 0031: the implementer's words, listed
 * for the owner): "Updating this area's elevation adds about 600 MB; 1.6 GB of your 2 GB offline budget is in use. Choose less
 * detail, or raise the budget in Settings › Storage." (without "Choose less detail" where the elevation stops at z13 already).
 * Null when it fits, and when the area does not grow. Pure, tested.
 */
internal fun elevationBudgetLine(area: AreaOfInterest, pinnedBytes: Long, estimateBytes: Long, replacedBytes: Long, budgetMb: Long): String? {
    val net = elevationNetBytes(estimateBytes, replacedBytes)
    if (net == 0L || budgetError(pinnedBytes, net, 0L, budgetMb) == null) return null
    val deeper = (area.demMaxZoom ?: area.maxZoom) > AreaDownload.LESS_DETAIL_MAX_ZOOM
    return "Updating this area's elevation adds about ${aboutSize(net)}; ${aboutSize(pinnedBytes)} of your ${budgetSize(budgetMb)} offline budget is in use. " +
        if (deeper) "Choose less detail, or raise the budget in Settings › Storage." else "Raise the budget in Settings › Storage."
}

/** T413: what an elevation update grows the area by: the new elevation's estimate less what it replaces, never below 0. Pure, tested. */
internal fun elevationNetBytes(estimateBytes: Long, replacedBytes: Long): Long = (estimateBytes - replacedBytes).coerceAtLeast(0L)

/** T413: the share of an area's vector tiles on the phone from which they count as held ([vectorHeld]). */
internal const val VECTOR_HELD_SHARE = 0.99

/** T407: the content name of the elevation in a source's versions (`GET /version`'s `dem`). */
internal const val ELEVATION = "dem"

/** T407: [m] with its elevation tiles alone (no vector tiles, nothing made on the phone): an elevation update's manifest. Pure, tested. */
internal fun demOnlyManifest(m: AreaManifest): AreaManifest =
    m.copy(items = m.items.filter { it is TilesItem && it.route == AreaManifest.ROUTE_DEM })
// end T407

/** T221: why a download came up short, "1 tile could not be fetched." or "3 tiles could not be fetched.". Pure, tested. */
internal fun failedTilesLine(n: Int): String = if (n == 1) "1 tile could not be fetched." else "$n tiles could not be fetched."

/**
 * T192 (T189's follow-up): the pack path's size line counts the trail graph that comes with the pack (or is built on the
 * phone from it): "About 172 MB (1,300 tiles plus the trail graph) at full detail". The graph is estimated from the
 * vector bytes ([graphEstimateBytes]).
 */
internal fun packSizeLine(tileBytes: Long, graphBytes: Long, tiles: Int, minZoom: Int, maxZoom: Int): String =
    sizeLine(tileBytes + graphBytes, tiles, minZoom, maxZoom).replaceFirst(" tiles)", " tiles plus the trail graph)")

/**
 * T192: the trail graph's bytes for a pack whose vector tiles take [vectorBytes]: [GRAPH_PER_VECTOR] of them. Measured on
 * the Rainier pack: a 312,356-byte graph (`DYSG` version 5, T189) for 2,630,059 bytes of vector tiles, 0.12.
 */
internal fun graphEstimateBytes(vectorBytes: Long): Long = Math.round(vectorBytes * GRAPH_PER_VECTOR)

internal const val GRAPH_PER_VECTOR = 0.12

/** T140 (ADR 0041 §5): "Less detail (about 30 MB)". Pure, tested. */
internal fun lessDetailLine(bytes: Long): String = detailChoiceLine(AreaDetail.LESS, bytes)

/**
 * T157 (ADR 0031: the owner's words to adjust): the word of each detail, as in "at medium detail" and "Medium detail": full,
 * medium, less. Pure, tested.
 */
internal fun detailWord(d: AreaDetail): String = when (d) {
    AreaDetail.FULL -> "full"
    AreaDetail.MEDIUM -> "medium"
    AreaDetail.LESS -> "less"
    AreaDetail.ROADS -> "main roads only" // T449 (ADR 0075)
}

/** T157: "Full detail", "Medium detail", "Less detail"; T449 "Main roads only". Pure, tested. */
internal fun detailTitle(d: AreaDetail): String =
    detailWord(d).replaceFirstChar { it.uppercase() } + if (d == AreaDetail.ROADS) "" else " detail"

/** T157: a detail as a choice, "Medium detail (about 60 MB)" (T140's "Less detail (about 30 MB)"); without [bytes] just the title. Pure, tested. */
internal fun detailChoiceLine(d: AreaDetail, bytes: Long?): String = if (bytes == null) detailTitle(d) else "${detailTitle(d)} (about ${aboutSize(bytes)})"

/** T157 (ADR 0031: the owner's words to adjust): what the medium detail keeps and drops, under its size line. */
internal const val MEDIUM_DETAIL_HINT = "Every path and place of full detail; the terrain shading and contours are coarser"

/**
 * T140 (ADR 0041 §3): the time a download of [bytes] takes at the last completed download's speed ([bytesPerMs]), or null
 * before the first. Pure, tested.
 */
internal fun timeLine(bytes: Long, bytesPerMs: Double?): String? {
    if (bytesPerMs == null || bytesPerMs <= 0) return null
    val s = bytes / bytesPerMs / 1000
    val t = when {
        s < 60 -> "under a minute"
        s < 90 * 60 -> "about ${Math.round(s / 60)} min"
        else -> String.format(java.util.Locale.US, "about %.1f h", s / 3600)
    }
    return "Takes $t at the speed of the last download"
}

/**
 * T140: the last completed download's speed in bytes per millisecond: the newest of [recent] (this run of the app: `state`
 * done, `bytes` fetched, `ms`) and of [records] (`downloadMs` and `bytes`, newest by `createdAt`), at least 1 MB over at
 * least a second; null when there is none. Pure, tested.
 */
internal fun downloadSpeed(recent: List<Map<String, Any?>>, records: List<Areas.Record>): Double? {
    fun ok(bytes: Long, ms: Long) = bytes >= 1_048_576 && ms >= 1000
    recent.firstOrNull { it["state"] == "done" && ok((it["bytes"] as? Number)?.toLong() ?: 0, (it["ms"] as? Number)?.toLong() ?: 0) }?.let {
        return (it["bytes"] as Number).toDouble() / (it["ms"] as Number).toDouble()
    }
    return records.filter { it.pack == null && it.opaque == null && it.state == "done" && ok(it.bytes, it.downloadMs ?: 0) }.maxByOrNull { it.createdAt }
        ?.let { it.bytes.toDouble() / it.downloadMs!! }
}

/** T140 (ADR 0041 §5): "Drawn area" or "Around here" with the date, else (a trip's) "Corridor <id>". Pure, tested. */
internal fun defaultName(area: AreaOfInterest, date: java.time.LocalDate, locale: java.util.Locale = java.util.Locale.getDefault()): String {
    val day = date.format(java.time.format.DateTimeFormatter.ofLocalizedDate(java.time.format.FormatStyle.MEDIUM).withLocale(locale))
    return when (shapeName(area)) {
        "polygon" -> "Drawn area $day"
        "disc" -> "Around here $day"
        else -> "Corridor ${area.id.take(7)}"
    }
}

/** T140 (T136's follow-up): [recent] without the entry of the job shown above it ([id] finished at [finishedAt]). Pure, tested. */
internal fun recentWithout(recent: List<Map<String, Any?>>, id: String, finishedAt: Long): List<Map<String, Any?>> =
    if (finishedAt == 0L) recent else recent.filterNot { it["id"] == id && (it["finishedAt"] as? Number)?.toLong() == finishedAt }

/** T151: the rows of [failed] (route, zoom: rows) up to and including [row] in the walk's order; none when [row] is null. Pure, tested. */
internal fun failedThrough(failed: Map<String, Map<Int, TileSet>>, row: TileRow?): Map<String, Map<Int, TileSet>> {
    if (row == null) return emptyMap()
    val out = HashMap<String, Map<Int, TileSet>>()
    for ((route, sets) in failed) {
        val zs = HashMap<Int, TileSet>()
        for ((z, set) in sets) {
            val kept = TileSet(z)
            set.forEachRow { y, x0, x1 -> if (TileRow.ORDER.compare(TileRow(z, route, y, x0, x1), row) <= 0) kept.addRow(y, x0, x1) }
            if (kept.size > 0) zs[z] = kept
        }
        if (zs.isNotEmpty()) out[route] = zs
    }
    return out
}

/** T151: the union of two failed-tile maps (route, zoom: rows). Pure, tested. */
internal fun mergeFailed(a: Map<String, Map<Int, TileSet>>, b: Map<String, Map<Int, TileSet>>): Map<String, Map<Int, TileSet>> {
    val out = HashMap<String, HashMap<Int, TileSet>>()
    for (m in listOf(a, b)) for ((route, sets) in m) for ((z, set) in sets) {
        val t = out.getOrPut(route) { HashMap() }.getOrPut(z) { TileSet(z) }
        set.forEachRow { y, x0, x1 -> t.addRow(y, x0, x1) }
    }
    return out
}

/**
 * T151: whether a source the phone reads now ([current]) serves another version than [recorded] holds for it; a version not
 * known now ("": offline at start, the check failed) is no change. Pure, tested.
 */
internal fun versionsMoved(recorded: Map<String, Map<String, String>>, current: Map<String, Map<String, String>>): Boolean =
    current.any { (source, names) -> recorded[source]?.let { old -> names.any { (n, v) -> v.isNotEmpty() && old[n] != null && old[n] != v } } == true }

/** T157: the per-kind zoom caps a server's `GET /area` answer names (`zoomCaps`: `dem`); none when it names none (from before T157). Pure, tested. */
internal fun serverZoomCapsOf(doc: Map<String, Any?>): List<String> = (doc["zoomCaps"] as? List<*>)?.mapNotNull { it as? String }.orEmpty()

/** T140: the shapes a server's `GET /area` answer names; box and corridor when it names none (from before T140). Pure, tested. */
internal fun serverShapesOf(doc: Map<String, Any?>): List<String> =
    (doc["shapes"] as? List<*>)?.mapNotNull { it as? String }?.takeIf { it.isNotEmpty() } ?: listOf(AreaShape.KIND_BOX, AreaShape.KIND_CORRIDOR)

// T443b
/**
 * T443b (T466: the walk covers whole cells): the cells a run over [items] (a manifest's tile items from [source]) walks, and whether
 * they are whole: the manifest's cells taken whole ([WantUnion.wholeCells]; for an area's own manifest exactly [WantUnion.cellsOf]),
 * except in [direct] mode when whole cells would hold more than the public map source's 3,000 vector tiles a download (ADR 0060's
 * owner paragraph; a part of an area in parts, ADR 0074, or an area near the cap): then the manifest's own cut of the cells, so the
 * cap counts the tiles it planned, as before (T444c cuts parts from whole cells). Pure, tested.
 */
internal fun walkCellsOf(items: List<TilesItem>, source: String, direct: Boolean): Pair<CellSet, Boolean> {
    val exact = Cells.ofItems(source, items)
    val whole = WantUnion.wholeCells(exact)
    return if (!direct || AreaParts.vectorTiles(whole) <= AreaLimit.DIRECT_MAX_TILES) whole to true else exact to false
}

/**
 * T443b: the last row of [walk] (a manifest's rows in [TileRow.ORDER]) that lies wholly before cell [last]'s cell row, with the count
 * of rows through it: every row of an earlier zoom or route, and of [last]'s own the rows above `cy << shift`. The cells walk in
 * [Cells.ORDER], whose zoom and route come first as the rows' do, so every row before it is whole once the cells up to [last] are.
 * Pure, tested.
 */
internal fun cursorRowsBefore(walk: Sequence<TileRow>, last: CellKey): Pair<TileRow?, Int> {
    val y0 = last.cy shl last.shift
    var row: TileRow? = null
    var n = 0
    for (r in walk) {
        val before = r.z < last.z || (r.z == last.z && (r.route < last.route || (r.route == last.route && r.y < y0)))
        if (!before) break
        row = r
        n++
    }
    return row to n
}

/** T443b: cell [key] lies wholly in the rows a cursor at [row] counts whole (an earlier zoom or route, or rows above it). Pure. */
internal fun cellBeforeCursor(key: CellKey, row: TileRow): Boolean =
    key.z < row.z || (key.z == row.z && (key.route < row.route || (key.route == row.route && ((key.cy + 1) shl key.shift) - 1 < row.y)))

/** T443b: the tiles of cell [key] a cursor's [failed] rows owe, as the cell's mask. Pure. */
internal fun cursorFailedMask(failed: Map<String, Map<Int, TileSet>>, key: CellKey): Long {
    val t = failed[key.route]?.get(key.z) ?: return 0L
    var m = 0L
    Cells.forEachTile(key, key.wholeMask) { x, y -> if (t.contains(x, y)) m = m or Cells.bit(key, x, y) }
    return m
}

/**
 * T443b (ADR 0060: "for the one wave with both, the ledger wins over the cursor and `GET /areas/resume` reports disagreements"):
 * the cells an earlier run's [cursor] counts whole (rows before it, less its failed tiles; of the manifest's own tiles,
 * [manifestCells]) that miss tiles and that the ledger never had whole (no record at the version, or one never made whole): the
 * cursor ahead of the ledger. At most 20 listed, with the count. A tile the source lacks never comes, so a cell the ledger has whole
 * is no disagreement. Pure, tested.
 */
internal fun disagreementsOf(statuses: List<CellStatus>, manifestCells: CellSet, cursor: DownloadCursor): Pair<List<Map<String, Any?>>, Int> {
    val row = cursor.row ?: return emptyList<Map<String, Any?>>() to 0
    val out = ArrayList<Map<String, Any?>>()
    var n = 0
    for (s in statuses) {
        if (!cellBeforeCursor(s.key, row)) continue
        val claimed = manifestCells.mask(s.key) and cursorFailedMask(cursor.failed, s.key).inv()
        val owed = claimed and s.missing
        if (owed == 0L || (s.record?.fetchedAtMs ?: 0L) > 0) continue
        n++
        if (out.size < 20) out += linkedMapOf("cell" to s.key.toString(), "cursor" to cursor.key, "ledger" to (s.record?.let { "failures ${it.failures}" } ?: "no record"), "state" to s.state.key, "missingTiles" to owed.countOneBits())
    }
    return out to n
}

/**
 * T443b (ADR 0060's prediction: "the bytes fetched twice are under 1 percent of the area's bytes"): the tiles one download fetched
 * from the network across its runs, per route and zoom as rows, kept in `<id>.fetched.json` ([AreaDownload.fetchedFile]) with the
 * cursor; a tile fetched again counts in [refetchedBytes]. A tap's new download starts a new log. Thread-safe.
 */
class FetchedLog {
    private val sets = HashMap<String, HashMap<Int, TileSet>>()
    var fetchedBytes = 0L
        private set
    var fetchedTiles = 0L
        private set
    var refetchedBytes = 0L
        private set
    var refetchedTiles = 0L
        private set

    val isEmpty: Boolean @Synchronized get() = fetchedTiles == 0L

    /** T572a: whether tile z/x/y of [route] was fetched. */
    @Synchronized
    fun has(route: String, z: Int, x: Int, y: Int): Boolean = sets[route]?.get(z)?.contains(x, y) == true

    /** Tile z/x/y of [route] fetched ([bytes]); true when this download had fetched it before. */
    @Synchronized
    fun add(route: String, z: Int, x: Int, y: Int, bytes: Long): Boolean {
        val t = sets.getOrPut(route) { HashMap() }.getOrPut(z) { TileSet(z) }
        val again = t.contains(x, y)
        if (!again) t.add(x, y)
        fetchedBytes += bytes
        fetchedTiles++
        if (again) {
            refetchedBytes += bytes
            refetchedTiles++
        }
        return again
    }

    @Synchronized
    fun json(withTiles: Boolean): Map<String, Any?> = linkedMapOf<String, Any?>(
        "fetchedBytes" to fetchedBytes, "fetchedTiles" to fetchedTiles, "refetchedBytes" to refetchedBytes, "refetchedTiles" to refetchedTiles,
    ).also { m -> if (withTiles) m["tiles"] = sets.toSortedMap().mapValues { (_, zs) -> zs.toSortedMap().mapKeys { it.key.toString() }.mapValues { it.value.rows() } } }

    companion object {
        fun parse(m: Map<String, Any?>): FetchedLog = FetchedLog().also { l ->
            l.fetchedBytes = (m["fetchedBytes"] as? Number)?.toLong() ?: 0L
            l.fetchedTiles = (m["fetchedTiles"] as? Number)?.toLong() ?: 0L
            l.refetchedBytes = (m["refetchedBytes"] as? Number)?.toLong() ?: 0L
            l.refetchedTiles = (m["refetchedTiles"] as? Number)?.toLong() ?: 0L
            (m["tiles"] as? Map<*, *>).orEmpty().forEach { (route, zs) ->
                (zs as? Map<*, *>).orEmpty().forEach { (z, rows) ->
                    val zi = z.toString().toIntOrNull() ?: return@forEach
                    l.sets.getOrPut(route.toString()) { HashMap() }[zi] = TileSet.fromRows(zi, (rows as? List<*>).orEmpty().map { r -> (r as List<*>).map { (it as Number).toInt() } })
                }
            }
        }
    }
}
// end T443b

// T467: the walk by cell skips a tile a map holds through its held mask, so it never reaches [fetchTile]'s count; the walk counts them.
/**
 * T467: the held mask of a cell for the walk: the tiles the cache holds ([cached], null for a route the walk does not fetch: nothing
 * held), and of the rest those a map answers ([inPack], only when [anyPack]). The map's tiles of each cell asked are put in [packs]
 * (by cell, so asking again counts nothing twice), for [packTiles].
 */
internal fun heldWithPacks(cached: (CellKey) -> Long?, inPack: (CellKey, Int, Int) -> Boolean, anyPack: Boolean, packs: MutableMap<CellKey, Long>? = null): HeldTiles =
    HeldTiles { key ->
        val m = cached(key) ?: return@HeldTiles 0L
        if (!anyPack || m == key.wholeMask) return@HeldTiles m
        var p = 0L
        Cells.forEachTile(key, key.wholeMask and m.inv()) { x, y -> if (inPack(key, x, y)) p = p or Cells.bit(key, x, y) }
        if (p != 0L) packs?.put(key, p) else packs?.remove(key)
        m or p
    }

/** T467: the wanted tiles of [statuses] a map answers ([packs], from [heldWithPacks]): a download's `inPacks` for the walk by cell. */
internal fun packTiles(statuses: List<CellStatus>, packs: Map<CellKey, Long>): Int = statuses.sumOf { s -> ((packs[s.key] ?: 0L) and s.wanted).countOneBits() }
// end T467
