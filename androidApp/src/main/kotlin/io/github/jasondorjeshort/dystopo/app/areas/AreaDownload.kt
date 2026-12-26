package io.github.jasondorjeshort.dystopo.app.areas

import android.util.Log
import io.github.jasondorjeshort.dystopo.app.DystopoApp
import io.github.jasondorjeshort.dystopo.app.firstrun.CleartextPolicy
import io.github.jasondorjeshort.dystopo.app.online.DirectSources
import io.github.jasondorjeshort.dystopo.app.online.OnlineFetcher
import io.github.jasondorjeshort.dystopo.app.AppSettings
import io.github.jasondorjeshort.dystopo.app.online.OnlineService
import io.github.jasondorjeshort.dystopo.app.online.OnlineTiles
import io.github.jasondorjeshort.dystopo.areas.AreaDetail
import io.github.jasondorjeshort.dystopo.areas.AreaLimit
import io.github.jasondorjeshort.dystopo.areas.AreaManifest
import io.github.jasondorjeshort.dystopo.areas.AreaOfInterest
import io.github.jasondorjeshort.dystopo.areas.AreaParts
import io.github.jasondorjeshort.dystopo.areas.AreaPins
import io.github.jasondorjeshort.dystopo.areas.AreaShape
import io.github.jasondorjeshort.dystopo.areas.AssetItem
import io.github.jasondorjeshort.dystopo.areas.DetailChange
import io.github.jasondorjeshort.dystopo.areas.LocalItem
import io.github.jasondorjeshort.dystopo.areas.ManifestItem
import io.github.jasondorjeshort.dystopo.areas.TileCover
import io.github.jasondorjeshort.dystopo.areas.TileSet
import io.github.jasondorjeshort.dystopo.areas.TilesItem
import io.github.jasondorjeshort.dystopo.packs.PackBounds
import io.github.jasondorjeshort.dystopo.pmtiles.MiniJson
import java.io.IOException
import java.util.concurrent.Semaphore
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * The downloads of areas of interest, as the rest of the app sees them (T75; ADR 0089): what a download would take ([plan]), its start and end
 * ([start], [startOrQueue], [cancel]), the area at work ([job], `GET /areas/download`), a change of detail ([changeDetail]), and the words and sums
 * of the budget and of the public map source's cap (T369). Nothing here fetches a tile: a start stores the tap, and the loop ([AreaLoop],
 * [Reconciler]) fetches what the areas want and the phone lacks, block by block. A box is no area of the loop: it is "Download this region"
 * ([OnlineService.region]), a pack built on the server or on the phone.
 *
 * T140 (ADR 0041 §3): the [plan] of a polygon or a disc is the phone's own manifest, with the size line, the time from the last completed download
 * and the less-detail alternative; a corridor's comes from the server when one is set (`POST <server>/area`). Over the pinned budget, a drawn
 * area or a disc says its size, what is in use and the remedies ([areaBudgetError]).
 *
 * T152 (ADR 0041 §3, its T152 note): the heap is no size limit. The plan says when the area passes the tile cache index's comfortable size
 * ([AreaLimit.pastHeap], `pastHeapLimit`) and the download proceeds; the pinned budget is the one limit.
 *
 * T369 (the public vector source's terms, ADR 0060's owner paragraph): with no server set, one tap brings at most [AreaLimit.DIRECT_MAX_TILES]
 * vector tiles and [AreaLimit.DIRECT_MAX_BYTES] of them. An area over the first is fetched tap by tap; a trip's corridor, a roads row and added
 * detail over it are refused ([capRefusalLine], [raiseCapRefusalLine]). At the second the area stops with what it has ([Job.capStopped]) and
 * waits for the next tap. With a server set neither applies.
 *
 * T386 (a saved area's detail, [changeDetail]): a lower re-keys the record and frees the dropped zooms ([Areas.applyDetail]), with no source or
 * network; a raise re-keys it with its [Areas.Record.Raise], and the loop fetches what it adds, the cap and the budget counting the added tiles
 * alone. A raise left for later waits for its tap.
 *
 * T407, T413: an area older in its elevation alone reads Update available also when an earlier version's run of the whole area left it stopped, once
 * its vector tiles are held ([elevationOnly], [vectorHeld]).
 */
object AreaDownload {
    private val app: DystopoApp get() = DystopoApp.instance

    /** The download of one area as the notification, the rows and the trips see it; [LoopProgress] and [LoopJobs] fill it. */
    class Job(
        val id: String, val name: String, val area: AreaOfInterest, val source: String, val contours: Boolean, val isNew: Boolean = true,
        /** T151: what started it: [TRIGGER_USER], [TRIGGER_REFRESH] or [LoopJobs.TRIGGER_RESUME]. */
        val trigger: String = TRIGGER_USER,
        /** T386: a raise of detail. */
        val raise: Boolean = false,
        /** T443d: the opening's automatic refresh: counted against the day's limit ([RefreshCount]), with a notification of its own. */
        val auto: Boolean = false,
        /** T369: no server set: the public vector source's cap applies to it. */
        val direct: Boolean = false,
    ) {
        @Volatile var state = "starting" // starting, tiles, contours, done, partial, cancelled
        /** T95: what the area held before and after (versions per source), and the tiles deleted after a refresh. */
        @Volatile var versionsBefore: Map<String, Map<String, String>>? = null
        @Volatile var versionsAfter: Map<String, Map<String, String>>? = null
        @Volatile var refreshDropped: Int? = null
        /** T95: the record's state before this run. */
        @Volatile var stateBefore: String? = null
        @Volatile var error: String? = null
        @Volatile var cancelled = false
        /** The area's tiles, and how many of them need nothing more ([AreaStanding]). */
        val planned = AtomicInteger()
        val done = AtomicInteger()
        /** The answers: from the network, and those that were on the phone already, with their bytes. */
        val fetched = AtomicInteger()
        val cached = AtomicInteger()
        val missing = AtomicInteger()
        val failed = AtomicInteger()
        val bytes = AtomicLong()
        val cachedBytes = AtomicLong()
        val contourTiles = AtomicInteger()
        val startedAt = System.currentTimeMillis()
        @Volatile var finishedAt = 0L
        val running get() = state !in setOf("done", "partial", "cancelled")

        /** T151: why it stopped early, and whether the network was the cause. */
        @Volatile var stalled: String? = null
        @Volatile var stalledByNetwork = false
        /** T156: why the system stopped it ([pause]); null when it did not. */
        @Volatile var pausedBy: String? = null
        /** T156: its end is written ([DownloadWorker] waits for it before deciding the chain's next step). */
        @Volatile var handedOn = false
        /** T369: the vector bytes it fetched from the public source. */
        val vectorBytes = AtomicLong()
        /** T369: it stopped at what one tap allows of the public source. */
        @Volatile var capStopped = false
        /** T443d: the day's limit of automatic work was reached. */
        @Volatile var limitStopped = false
        /** T443d: the payload bytes it counted against the day (automatic runs only). */
        val countedBytes = AtomicLong()
        /** T572a: the disk took no more ([PHONE_FULL]). */
        @Volatile var full = false

        fun json(): Map<String, Any?> {
            val now = if (finishedAt != 0L) finishedAt else System.currentTimeMillis()
            val p = planned.get()
            return linkedMapOf(
                "id" to id, "name" to name, "state" to state, "error" to error, "source" to source,
                "planned" to p, "done" to done.get(), "percent" to if (p == 0) null else Math.round(done.get() * 1000.0 / p) / 10.0,
                "fetched" to fetched.get(), "alreadyCached" to cached.get(), "missing" to missing.get(), "failed" to failed.get(),
                "bytes" to bytes.get(), "contours" to contours, "contourTiles" to contourTiles.get(), // T170: contours
                "elapsedMs" to now - startedAt,
                "versionsBefore" to versionsBefore, "versionsAfter" to versionsAfter, "refreshDropped" to refreshDropped, // T95
                "resume" to linkedMapOf("trigger" to trigger, "stalled" to stalled, "stalledByNetwork" to stalledByNetwork, "pausedBy" to pausedBy), // T151, T156
                "cap" to linkedMapOf("direct" to direct, "vectorBytes" to vectorBytes.get(), "maxBytes" to AreaLimit.DIRECT_MAX_BYTES, "maxTiles" to AreaLimit.DIRECT_MAX_TILES, "stopped" to capStopped), // T369
                "raise" to raise, // T386
                "refresh" to if (auto) linkedMapOf("countedBytes" to countedBytes.get(), "limitStopped" to limitStopped) else null, // T443d
            )
        }
    }

    /** T151: a start the pinned budget refuses (its sentence); an [IllegalStateException], so routes answer 409 as before. */
    class BudgetRefused(message: String) : IllegalStateException(message)

    /** T369: a start the public vector source's cap refuses ([capRefusalLine]); a 409 at the routes, as a budget refusal. */
    class CapRefused(message: String) : IllegalStateException(message)

    /** T416: the `behind` of a tap that waits until the map tiles are counted ([startOrQueue]). */
    const val QUEUED_BEHIND_COUNT = "count"

    /** T369: true when the phone reads the public sources itself (no server set): the cap applies. */
    fun direct(): Boolean = OnlineService.get(app).fetcher?.server == DirectSources.SERVER

    /** T573a: the area at work, or the last one; the loop sets it ([LoopJobs]). */
    @Volatile var job: Job? = null
        internal set(j) {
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

    // T573a: what the rest of the app calls; the loop does it ([AreaLoop]).

    /**
     * Downloads [area], or fetches what it lacks and renews what is older: its tap is stored, and it begins at once or when the areas before it are
     * done. A box goes to "Download this region" (its pack). [tripId]: the trip it was made for; [byApp]: no tap of the user's, so it ends no
     * cancel's wait and brings no roads. `download` in the answer: its job, which may be about to begin; `queued` and `behind`: it waits for that area,
     * or for the count of the map tiles. Refused by the budget or by the public host's cap it throws, and its row says why.
     */
    fun start(area: AreaOfInterest, name: String? = null, tripId: String? = null, contours: Boolean = false, byApp: Boolean = false): Map<String, Any?> {
        if (area.shape !is AreaShape.Box) return AreaLoop.start(area, name, tripId, contours, if (byApp) Asks.By.APP else Asks.By.USER)
        require(area.demMaxZoom == null) { "a box is a region pack, which holds one zoom range: leave out demMaxZoom, or draw an area for the medium detail" } // T157
        val b = area.bounds
        val region = OnlineService.get(app).region
        return linkedMapOf("kind" to "box", "region" to region.start(PackBounds(b.minLon, b.minLat, b.maxLon, b.maxLat), area.minZoom, minOf(area.maxZoom, OnlineTiles.DEM_MAX_ZOOM), name))
    }

    /** The same for an area on the list. */
    fun startOrQueue(r: Areas.Record, byApp: Boolean = false): Map<String, Any?> = start(r.area, r.name, r.tripId, byApp = byApp)

    /** The user cancels the download of [id], or whichever is at work; false: there is none. */
    fun cancel(id: String? = null): Boolean = AreaLoop.cancel(id)

    /** The system stops the downloads: they go on from where they are ([DownloadWorker]). False when none is at work. */
    fun pause(reason: String): Boolean = AreaLoop.pause().also { if (it) Log.i(Areas.TAG, "the downloads pause: $reason") }

    /** The areas whose tap waits for its turn, in that order. */
    val queued: List<String> get() = AreaLoop.waiting

    /** Takes a waiting tap of [id] back; true when there was one. */
    fun unqueue(id: String): Boolean = AreaLoop.unqueue(id)

    /** [id] is at work, or its tap waits for its turn. */
    fun isUnderWay(id: String): Boolean = job?.let { it.id == id && it.running } == true || AreaLoop.isTapped(id)

    /**
     * After the versions of [r] changed: what was made from an older elevation goes ([newElevation]), and so do older loose tiles that no
     * other area holds, also those of sources it holds nothing more of ([gone]). The older blocks go with the commit of the newer. How many.
     */
    internal fun dropOld(r: Areas.Record, fetcher: OnlineFetcher, newElevation: Boolean, gone: Set<String>): Int {
        val pins = AreaPins(listOf(Areas.pinCover(r.area)), shallow = listOf(io.github.jasondorjeshort.dystopo.routing.RoadsLayer.roadsOnly(r.area)))
        val derived = if (newElevation) fetcher.dropDerived { z, x, y -> pins.contains(z, x, y) } else 0
        return derived + Areas.dropUnheld() + dropOtherSources(r.id, gone, pins)
    }

    /** [j] is over: it stands in the list of the last ones. */
    internal fun isOver(j: Job) {
        if (j.state == "done") AutoRefresh.finished(j.id) // a whole area waits for no later day
        recent.addFirst(linkedMapOf("id" to j.id, "name" to j.name, "state" to j.state, "done" to j.done.get(), "planned" to j.planned.get(), "bytes" to j.bytes.get(), "finishedAt" to j.finishedAt, "ms" to j.finishedAt - j.startedAt))
        while (recent.size > 5) recent.pollLast()
    }
    // end T573a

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
        val own = Areas.get(area.id)?.takeIf { it.pinned }?.bytes ?: 0L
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
        val fromServer = if (fetcher.server == DirectSources.SERVER || userShape(area) || io.github.jasondorjeshort.dystopo.routing.RoadsLayer.roadsOnly(area)) null else serverManifest(fetcher.server, area)
        val m = fromServer ?: localManifest(area, fetcher.server)
        return Plan(
            area, m, if (fromServer != null) "server" else "phone", pinned, own, AppSettings.pinnedCacheMb, bytesPerMs = speed, lessDetail = less, mediumDetail = medium,
            heapTiles = heapTiles(), manifestMs = if (fromServer == null) System.currentTimeMillis() - t0 else null, pinnedPartial = pinnedPartial,
            direct = fetcher.server == DirectSources.SERVER, // T369
        )
    }

    /** T249: whether this is the UI thread (false on the JVM, where `Looper` is a stub). */
    internal fun onMainThread(): Boolean = runCatching { android.os.Looper.getMainLooper()?.thread === Thread.currentThread() }.getOrDefault(false)

    /**
     * T434: [r] was recorded before its first start and never ran (a roads row queued behind the area download its tap started,
     * [RoadsRows.get]): its first run is a new download (its word Downloading), not an update. One that the budget refused at its turn: [isNew].
     */
    internal fun neverStarted(r: Areas.Record): Boolean =
        r.state == "pending" && r.bytes == 0L && r.tiles == 0 && r.cursor == null && r.downloadMs == null && r.parts == null && r.versions.isEmpty()

    /**
     * T106: an area updated from a new source (the phone's server changed) no longer needs what it held under the old
     * ones ([gone], cache keys): their tiles in its cover go, unless another pinned area fetched from that source holds
     * them. Without this they stayed pinned (pins are spatial, whatever the source), unreachable, in the pinned budget.
     */
    private fun dropOtherSources(id: String, gone: Set<String>, cover: AreaPins): Int {
        if (gone.isEmpty()) return 0
        val others = Areas.all().filter { it.id != id && it.pinned && it.pack == null && it.versions.keys.any { k -> k in gone } }
        val keep = gone.associateWith { src -> others.filter { src in it.versions.keys }.let { o -> AreaPins(o.map { AreaPins.cover(it.area) }, shallow = o.map { io.github.jasondorjeshort.dystopo.routing.RoadsLayer.roadsOnly(it.area) }) } } // T434
        return OnlineService.get(app).cache.clearWhere { k ->
            val src = k.substringBefore('/')
            val held = keep[src] ?: return@clearWhere false
            AreaPins.tileOf(k)?.let { (z, x, y) -> cover.contains(z, x, y) && !held.contains(z, x, y) } == true
        }
    }

    // T417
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

    /** T417: where an earlier version's part under way kept its manifest (its tiles alone), beside the area's whole one. */
    fun partManifestFile(id: String): java.io.File = java.io.File(Areas.manifestFile(id).parentFile, "$id.part.json")

    private fun savePartManifest(m: AreaManifest) {
        runCatching { partManifestFile(m.id).writeText(MiniJson.encode(m.json())) }.onFailure { Log.w(Areas.TAG, "saving the part manifest ${m.id} failed", it) }
    }

    // end T417

    /** T407: where an elevation update's manifest (the area's DEM tiles alone) lives while it runs or waits to go on, beside the area's. */
    fun updateManifestFile(id: String): java.io.File = java.io.File(Areas.manifestFile(id).parentFile, "$id.update.json")

    /** T407: an elevation update of [id] is under way or waits to go on (its manifest is on the phone). */
    fun updatingElevation(id: String): Boolean = runCatching { updateManifestFile(id).isFile }.getOrDefault(false)
    // end T407

    // T413
    /**
     * T413: whether [r] is behind in its elevation alone ([elevationOnlyUpdate]): it is older in `dem` alone and holds the rest, being done, or
     * with an earlier version's elevation update under way, or, whatever state a run of the whole area left it in (stopped by the public map
     * source's cap, partial, failed, cancelled), with its vector tiles held ([vectorHeld], counted in the cache's index from [coverage],
     * [Areas.coverage] when not given). [wait]: off the main thread, wait for the index first (the list's poll does not). False for a pack, an
     * unreadable record or one whose raise of detail waits.
     */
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

    /** T386: why [r] offers no Detail, or null when it does (a drawn area or a disc kept whole, or one whose raise waits or runs). */
    fun detailRefusal(r: Areas.Record): String? = when {
        r.opaque != null -> io.github.jasondorjeshort.dystopo.areas.NeedsNewerApp.USER_SENTENCE
        r.pack != null || r.area.shape is AreaShape.Box -> DETAIL_PACK
        r.tripId != null -> TRIP_DETAIL_LINE
        isUnderWay(r.id) -> DETAIL_BUSY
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
        val (n, out) = Areas.applyDetail(r, change, Areas.Record.Raise.of(change.held, deferred = !start), chunkDelayMs)
        Areas.saveRaiseManifest(m)
        val result = LinkedHashMap(out)
        result["change"] = change.json()
        result["raise"] = linkedMapOf("tiles" to m.tileCount, "vectorTiles" to m.vectorTileCount, "bytes" to m.bytes, "perRoute" to m.items.filterIsInstance<TilesItem>().associate { it.route to it.tiles.keys.sorted() }, "deferred" to !start)
        if (start) result += start(n.area, n.name, n.tripId) - "kind" // T573a: `download`, or `queued` while another area is at work
        return result
    }

    /** T386: the row's Start on a raise that waits (or Retry on one that stopped): the added tiles' download. */
    fun startRaise(id: String): Map<String, Any?> {
        val r = Areas.get(id) ?: throw NoSuchElementException("no area '$id'")
        check(r.raise != null) { "area ${r.name} has no raise of detail waiting" }
        return start(r.area, r.name, r.tripId)
    }
    // end T386

    /** T572a: the logs read for [fetchedLogOf], with their files' time and length. */
    private val loggedMemo = HashMap<String, Triple<Long, Long, FetchedLog>>()

    /** T572a: the tiles that an earlier version's download of area [id] fetched, across its runs; the file is read again only when it changed. */
    fun fetchedLogOf(id: String): FetchedLog? {
        val f = fetchedFile(id).takeIf { it.isFile } ?: return null
        val time = f.lastModified()
        val length = f.length()
        synchronized(loggedMemo) { loggedMemo[id]?.takeIf { it.first == time && it.second == length }?.let { return it.third } }
        val l = runCatching { FetchedLog.parse(MiniJson.parseObject(f.readText())) }.getOrNull() ?: return null
        synchronized(loggedMemo) { loggedMemo[id] = Triple(time, length, l) }
        return l
    }

    /** T443b: where a download of an earlier version kept the tiles it fetched across its runs, beside its manifest; the loop deletes it with the last of the area. */
    fun fetchedFile(id: String): java.io.File = java.io.File(Areas.manifestFile(id).parentFile, "$id.fetched.json")

    // T464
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

    /**
     * The corridor's contour tiles (the map's 512-px contour zooms up to one past the DEM), made and cached now. T152: row
     * by row with at most [IN_FLIGHT] queued, as the tiles are.
     */
    internal fun makeContours(j: Job, pool: java.util.concurrent.ExecutorService) {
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
    private fun serverManifest(server: String, area: AreaOfInterest): AreaManifest? {
        if (area.kind !in AreaShape.KINDS.take(2) && area.kind !in serverShapesOf(serverAreaHelp(server))) return null // T140: it does not read this shape
        // T157: a server from before the medium detail would ignore demMaxZoom and list the DEM to maxZoom: the phone makes it.
        if (area.demMaxZoom != null && AreaManifest.ROUTE_DEM !in serverZoomCapsOf(serverAreaHelp(server))) return null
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
                404, 405 -> null // a server from before T75: make the lists here
                // T140 (ADR 0041 §3): a server from before the polygon kind ("kind must be box or corridor"): the lists are made here.
                400 -> if (serverError(text).startsWith("kind must be")) null else throw IOException("server refused the area (HTTP 400): ${serverError(text)}")
                // T152: over a server's limit (DYSTOPO_AREA_MAX_TILES, or an older server's heap check): the phone's own manifest
                // is the path past it; the tiles still come from the server's tile routes.
                413 -> null
                else -> throw IOException("server refused the area (HTTP $status): ${runCatching { MiniJson.parseObject(text)["error"] }.getOrNull() ?: text.take(200)}")
            }
        } catch (e: IOException) {
            if (e.message?.startsWith("server refused") == true) throw e
            Log.w(Areas.TAG, "no manifest from $server: ${e.message}; making it here")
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
    /** T152: contour tiles queued at most, so the work in hand never grows with the area. */
    private const val IN_FLIGHT = POOL * 4

    /** T151: the trigger of a download the user started (a tap, a route, a trip's corridor). */
    const val TRIGGER_USER = "user"

    /** T443d: the opening's automatic refresh ([AutoRefresh]): counted against the day's limit ([RefreshCount]), never a tap. */
    const val TRIGGER_REFRESH = "refresh"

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

/** T573b: the card's sentence for an area that takes several taps. */
@Suppress("UNUSED_PARAMETER")
internal fun tapsCardLine(vectorTiles: Long, vectorBytes: Long): String? = ""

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
// end T407

/** T221: why a download came up short, "1 tile could not be fetched." or "3 tiles could not be fetched.". Pure, tested. */
internal fun failedTilesLine(n: Int): String = if (n == 1) "1 tile could not be fetched." else "$n tiles could not be fetched."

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

/** T157: the per-kind zoom caps a server's `GET /area` answer names (`zoomCaps`: `dem`); none when it names none (from before T157). Pure, tested. */
internal fun serverZoomCapsOf(doc: Map<String, Any?>): List<String> = (doc["zoomCaps"] as? List<*>)?.mapNotNull { it as? String }.orEmpty()

/** T140: the shapes a server's `GET /area` answer names; box and corridor when it names none (from before T140). Pure, tested. */
internal fun serverShapesOf(doc: Map<String, Any?>): List<String> =
    (doc["shapes"] as? List<*>)?.mapNotNull { it as? String }?.takeIf { it.isNotEmpty() } ?: listOf(AreaShape.KIND_BOX, AreaShape.KIND_CORRIDOR)

// T443b
/**
 * T443b (ADR 0060's prediction: "the bytes fetched twice are under 1 percent of the area's bytes"): the tiles one download fetched
 * from the network across its runs, per route and zoom as rows, kept in `<id>.fetched.json` ([AreaDownload.fetchedFile]) with the
 * cursor by the versions before the loop (T573a), which reads them for the tiles that still lie loose. Thread-safe.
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
