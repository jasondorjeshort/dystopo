package io.github.jasondorjeshort.dystopo.app.search

import android.os.Looper
import android.os.Process
import android.os.SystemClock
import android.util.Log
import io.github.jasondorjeshort.dystopo.app.DystopoApp
import io.github.jasondorjeshort.dystopo.app.FileRangeSource
import io.github.jasondorjeshort.dystopo.app.gunzip
import io.github.jasondorjeshort.dystopo.app.online.OnlineTiles
import io.github.jasondorjeshort.dystopo.app.online.OnlineView
import io.github.jasondorjeshort.dystopo.app.storage.ReplaceFile
import io.github.jasondorjeshort.dystopo.packs.Holdings
import io.github.jasondorjeshort.dystopo.packs.PackBounds
import io.github.jasondorjeshort.dystopo.pmtiles.Compression
import io.github.jasondorjeshort.dystopo.pmtiles.PmtilesReader
import io.github.jasondorjeshort.dystopo.search.MultiPackSearch
import io.github.jasondorjeshort.dystopo.search.PackHit
import io.github.jasondorjeshort.dystopo.search.PlaceKind
import io.github.jasondorjeshort.dystopo.search.SearchIndex
import io.github.jasondorjeshort.dystopo.search.SearchIndexBuilder
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Place search over every pack on the map (T39, T41). Each pack's index lives next to its vector
 * archive as `<name>-search.idx`; [ensure] loads the indexes in the background, or builds one from its
 * archive when it is missing, unreadable or stale (the archive's fingerprint changed), one at a time,
 * with progress in [json] (shown in `GET /packs` under `search` and in `GET /search/status`). Packs
 * without a vector archive have no index. [search] queries every ready index ([MultiPackSearch]), so
 * results come in while other packs are still being indexed.
 *
 * T149: nothing is loaded or built until a use asks: [ensure] is called by [search] (a query), by the search box while
 * it is open or holds text ([SearchUi.refresh] while [SearchUi.wanted]), and by `POST /search/build`; [peek] and [json] only read
 * the states, a pack not asked for yet showing `idle`. A build asks the heap guard first
 * ([io.github.jasondorjeshort.dystopo.app.online.HeapGuard.admitBuild] for [estimateBytes] of the archive, taking turns
 * with the routing graph's build); a refused one is state `refused` and is asked again after [REFUSED_RETRY_MS].
 *
 * T170 (T150's follow-up: 240 StrictMode disk reads per device tour from the search box's 2 s poll): the UI thread never
 * reads a file here. A vector archive's size and time ([Stamp], how a changed archive is told) come from [stamps], a
 * snapshot refreshed on [statter] after each read on the UI thread; other threads read the file and update it.
 * T509: nor does it ask the app for its files dir: `Context.getFilesDir` checks the directory exists on every call (a
 * StrictMode disk read, caught in the first composition by T495's startup run through [viewedState] from [peek]); the
 * states' files are named from [filesRoot], built from the package's data dir without touching the disk.
 *
 * T377 (the idea of 2026-11-07): an area kept as tiles ([AreaTiles.areas]: a finished download with no pack) has an index
 * too, built from its vector tiles in the online cache ([AreaTiles.source], a [io.github.jasondorjeshort.dystopo.search.TileListSource])
 * and kept beside the area's manifest as `files/areas/<id>-search.idx`. Its key is the area's id and versions, and its
 * fingerprint counts the tiles present at the zooms it scans, so a tile that arrives (a download over an open pack skipped
 * it; the pack was turned off and the area downloaded again) makes it stale: a use checks it again after [RECHECK_MS]. It is
 * built only on use, like a pack's (ADR 0071: never at a start or after a background download), and its tile reads wait
 * while the app is off the screen. An index file whose area is gone is deleted ([sweepOrphans], on the worker, when the set
 * of areas changes). Search's coverage counts such an area ([searchCoverage]); the route's ([coverage]) does not, so the
 * route card keeps saying that routes need an offline map there.
 *
 * T439 (ADR 0077; the owner, 2026-12-02: "Add tiles from browsing"): the readers are the source resolver's for
 * `Holdings.Purpose.SEARCH` ([members]): the maps, the areas and the map viewed earlier, the online map's vector tiles the tile
 * cache keeps ([CacheTiles]), never the network. The cache's index ([viewedState], key `cache`) is one more state like an
 * area's: built on use only (ADR 0071), from the tiles at z6 to z14 that no area kept as tiles holds, kept as
 * `files/search/viewed-earlier-search.idx`, rebuilt when the cache's tile set fingerprint changes (a tile viewed since, or
 * evicted), checked again after [RECHECK_MS] of use; its hits are named [CacheTiles.NAME]. A cache hit does not count in
 * [searchCoverage]: a place the phone holds only as tiles viewed earlier still says that search needs an offline map there.
 */
object PlaceSearch {
    /**
     * T377: the area an index state is for: its id, its versions ([AreaTiles.versionsKey]) and its record (the shape for
     * [searchCoverage]).
     */
    class AreaRef(val record: io.github.jasondorjeshort.dystopo.app.areas.Areas.Record) {
        val id: String get() = record.id
        val versions: String = AreaTiles.versionsKey(record)
        /** The area's cells at [COVER_ZOOM], made on first use (any thread). */
        val cover: io.github.jasondorjeshort.dystopo.areas.TileSet by lazy { io.github.jasondorjeshort.dystopo.areas.TileCover.of(record.area, COVER_ZOOM) }

        /** Whether [lat], [lon] lies in the area's cells at [COVER_ZOOM]. */
        fun covers(lat: Double, lon: Double): Boolean {
            val b = record.area.bounds
            if (lon < b.minLon || lon > b.maxLon || lat < b.minLat || lat > b.maxLat) return false
            val n = 1 shl COVER_ZOOM
            val x = ((lon + 180) / 360 * n).toInt().coerceIn(0, n - 1)
            val r = Math.toRadians(lat)
            val y = ((1 - Math.log(Math.tan(r) + 1 / Math.cos(r)) / Math.PI) / 2 * n).toInt().coerceIn(0, n - 1)
            return cover.contains(x, y)
        }

        /** What a new download of the area changes (its tiles, bytes and time): a fresh state reads its tiles again at once. */
        val stamp: String = stampOf(record)

        fun matches(r: io.github.jasondorjeshort.dystopo.app.areas.Areas.Record): Boolean = r.id == id && AreaTiles.versionsKey(r) == versions && stampOf(r) == stamp

        private fun stampOf(r: io.github.jasondorjeshort.dystopo.app.areas.Areas.Record) = "${r.tiles}:${r.bytes}:${r.downloadMs}"
    }

    /**
     * The index state for one pack's vector archive ([vector]), or T377 for one area kept as tiles ([area]; [pack] is then
     * its name, as a hit names it). Fields are written by the worker thread.
     */
    class State(val pack: String, val vector: File?, val file: File, stamp: Stamp?, val area: AreaRef? = null, val viewed: Boolean = false) {
        /** T170: the archive's size and time this state was made for; null until a thread other than the UI's read them. */
        @Volatile var stamp: Stamp? = stamp
        @Volatile var status = "queued" // queued, loading, waiting (T149: for the heap guard), building, ready, refused (T149), error; idle in [peek]
        /** T149: the build's admission by the heap guard, and the heap at its start and its peak. */
        @Volatile var guard: io.github.jasondorjeshort.dystopo.app.online.HeapGuard.Admission? = null
        @Volatile var heapStartBytes: Long? = null
        @Volatile var peakHeapBytes: Long? = null
        @Volatile var refusedAt = 0L
        @Volatile var done = 0
        @Volatile var total = 0
        @Volatile var buildMs: Long? = null
        @Volatile var loadMs: Long? = null
        @Volatile var error: String? = null
        @Volatile var rebuildReason: String? = null
        @Volatile var index: SearchIndex? = null
        /** T377: an area's last count of its tiles ([AreaTiles.Scan]) and when it was taken (elapsed ms); a recheck under way. */
        @Volatile var scan: AreaTiles.Scan? = null
        @Volatile var checkedAt = 0L
        @Volatile var checking = false
        @Volatile var checks = 0
        /**
         * T405: [index] was built from other tiles than the area holds now (its fingerprint differs) and is kept searchable
         * until a rebuild is admitted: on a cold start too, so a refused rebuild no longer leaves the area with no index.
         */
        @Volatile var stale = false

        /** T439: the map viewed earlier's last scan of the cache ([viewed] only). */
        @Volatile var cacheScan: CacheTiles.Found? = null

        /** The key [ensure] keeps states by: `pack:<name>`, `area:<id>` or T439 `cache`. */
        val key: String get() = if (viewed) CACHE_KEY else area?.let { "area:${it.id}" } ?: "pack:$pack"

        /** T439: where this index's hits come from, as `GET /search` names it per hit: `map`, `area` or `cache`. */
        val source: String get() = if (viewed) "cache" else if (area != null) "area" else "map"

        /** T170: the stamps compared only when both are known (on the UI thread from [stamps]; never a file read there). */
        fun matches(name: String?, f: File?): Boolean {
            if (name != pack || f == null || vector == null || f.path != vector.path) return false
            val mine = stamp ?: return true
            return PlaceSearch.stampOf(f)?.let { it == mine } ?: true
        }

        val busy: Boolean get() = status in listOf("queued", "loading", "waiting", "building")

        /** T405: an area's index scans fewer zooms than its tiles hold (the heap could not take them all): fewer places found. */
        val fewerZooms: Boolean get() {
            val sc = scan ?: return false
            val z = index?.source?.zooms ?: return false
            return area != null && z.isNotEmpty() && z.size < sc.zooms.size
        }

        fun json(): Map<String, Any?> = linkedMapOf(
            "pack" to pack, "kind" to if (viewed) "cache" else if (area != null) "area" else "pack", "status" to status, "file" to file.path, "bytes" to file.takeIf { it.isFile }?.length(),
            "progress" to if (total > 0) linkedMapOf("tiles" to done, "of" to total, "percent" to done * 100 / total) else null,
            "buildMs" to buildMs, "loadMs" to loadMs, "rebuildReason" to rebuildReason, "error" to error,
            "entries" to index?.entries?.size, "tokens" to index?.tokenCount,
            "guard" to guard?.json(), "heapStartBytes" to heapStartBytes, "peakHeapBytes" to peakHeapBytes, // T149
        ).also { m ->
            if (viewed) { // T439: the map viewed earlier: its tiles per zoom, what the scan walked and left to the areas
                val f = cacheScan
                val sc = f?.scan
                m["prefixes"] = f?.prefixes
                m["keysWalked"] = f?.keysWalked
                m["skippedForAreas"] = f?.skippedForAreas
                m["zooms"] = sc?.zooms
                m["tilesPresent"] = sc?.source?.tileCount ?: f?.let { 0 }
                m["presentByZoom"] = sc?.planned?.mapKeys { it.key.toString() }
                m["tilesBytes"] = sc?.bytesAt()
                m["scanMs"] = sc?.ms
                m["fingerprint"] = sc?.source?.fingerprint
                m["indexFingerprint"] = index?.source?.fingerprint
                m["stale"] = stale
                m["indexedZooms"] = index?.source?.zooms
                m["checks"] = checks
                m["checkedAgoMs"] = if (checkedAt > 0) SystemClock.elapsedRealtime() - checkedAt else null
            }
            val a = area ?: return@also
            // T377: the area's tiles at the scanned zooms: planned by its shape, present, missing (skipped under an open map).
            val sc = scan
            m["areaId"] = a.id
            m["versions"] = a.versions
            m["zooms"] = sc?.zooms
            m["deepestZoom"] = sc?.deepestZoom
            m["lessDetail"] = sc?.deepestZoom?.let { it < 14 } // no z14: fewer places (an area at Less detail)
            m["tilesPlanned"] = sc?.tilesPlanned
            m["tilesPresent"] = sc?.source?.tileCount
            m["tilesMissing"] = sc?.tilesMissing
            m["missingByZoom"] = sc?.missing?.mapKeys { it.key.toString() }
            m["plannedByZoom"] = sc?.planned?.mapKeys { it.key.toString() }
            m["scanMs"] = sc?.ms
            m["fingerprint"] = sc?.source?.fingerprint
            // T405: what the index weighs (the tiles' stored bytes), whether it is an older one kept searchable, its zooms.
            m["tilesBytes"] = sc?.bytesAt()
            m["stale"] = stale
            m["indexedZooms"] = index?.source?.zooms
            m["fewerZooms"] = fewerZooms
            m["checks"] = checks
            m["checkedAgoMs"] = if (checkedAt > 0) SystemClock.elapsedRealtime() - checkedAt else null
        }
    }

    /** T170: a vector archive's size and modification time. */
    data class Stamp(val bytes: Long, val mtime: Long)

    /** T170: the last stamps read, by path; replaced whole, read by the UI thread. */
    @Volatile private var stamps: Map<String, Stamp> = emptyMap()
    private val stampLock = Any()
    private val statPending = AtomicBoolean(false)
    private val statter = Executors.newSingleThreadExecutor { r ->
        Thread({ Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND); r.run() }, "dystopo-search-stat").apply { isDaemon = true }
    }

    /** T170: refreshes of [stamps] made on [statter] (for `GET /search/status` `stampRefreshes`). */
    @Volatile var stampRefreshes = 0
        private set

    /**
     * T170: [f]'s stamp. On the UI thread the last one read (null before the first refresh) and a refresh queued on
     * [statter]; on any other thread the file is read now and the snapshot updated.
     */
    fun stampOf(f: File): Stamp? {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            refreshStamps()
            return stamps[f.path]
        }
        val s = Stamp(f.length(), f.lastModified())
        if (stamps[f.path] != s) synchronized(stampLock) { stamps = stamps + (f.path to s) }
        return s
    }

    /** T170: re-reads the stamps of every pack's vector archive on [statter]; one refresh at a time, extra calls dropped. */
    private fun refreshStamps(app: DystopoApp = DystopoApp.instance) {
        if (!statPending.compareAndSet(false, true)) return
        statter.execute {
            try {
                val files = app.tiles.packs.regions.mapNotNull { it.osm?.file }
                val next = files.associate { it.path to Stamp(it.length(), it.lastModified()) }
                synchronized(stampLock) { stamps = next }
                stampRefreshes++
            } catch (e: Exception) {
                Log.w(TAG, "reading the vector archives' stamps failed", e)
            } finally {
                statPending.set(false)
            }
        }
    }

    private val worker = Executors.newSingleThreadExecutor { r ->
        Thread({ Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND); r.run() }, "dystopo-search").apply { isDaemon = true }
    }

    /** Index states by pack name, for the packs on the map with a vector archive. */
    @Volatile var states: List<State> = emptyList()
        private set

    /**
     * Makes sure every pack's index is loaded or being built; cheap when they already are. Returns their
     * states (empty when no pack on the map has a vector archive). [rebuild] rebuilds them all.
     */
    @Synchronized
    fun ensure(app: DystopoApp = DystopoApp.instance, rebuild: Boolean = false): List<State> {
        val old = states.associateBy { it.key }
        val from = members()
        val packs = if (Holdings.From.MAP !in from) emptyList() else app.tiles.packs.regions.mapNotNull { r ->
            val vector = r.osm?.file ?: return@mapNotNull null
            val cur = old["pack:${r.name}"]
            // A failed build is not retried on its own (the overlay polls this); POST /search/build retries it.
            // T149: a refused one is, by a use after REFUSED_RETRY_MS (the heap may have room by then).
            val retry = cur?.status == "refused" && SystemClock.elapsedRealtime() - cur.refusedAt >= REFUSED_RETRY_MS
            if (cur != null && cur.matches(r.name, vector) && !retry && (!rebuild || cur.busy)) return@mapNotNull cur
            val state = State(r.name, vector, File(vector.absoluteFile.parentFile, SearchIndex.fileNameFor(vector.name)), stampOf(vector))
            worker.execute { run(state, rebuild) }
            state
        }
        // T377: the areas kept as tiles, each by its id and versions; a ready one is checked again after RECHECK_MS of use.
        val records = if (Holdings.From.AREA in from) areaRecords() else emptyList()
        val now = SystemClock.elapsedRealtime()
        val areas = records.map { r ->
            val cur = old["area:${r.id}"]
            // T405: a refused one that keeps an index (an older one) is not made again: it is rechecked below, less often.
            val retry = cur?.status == "refused" && cur.index == null && now - cur.refusedAt >= REFUSED_RETRY_MS
            if (cur?.area != null && cur.area.matches(r) && !retry && (!rebuild || cur.busy)) {
                val every = if (cur.status == "refused" || cur.stale) REFUSED_RECHECK_MS else RECHECK_MS // T405: a large area's scan is long
                if ((cur.status == "ready" || (cur.status == "refused" && cur.index != null)) && !cur.checking && now - cur.checkedAt >= every) {
                    cur.checking = true
                    worker.execute { recheck(cur) }
                }
                return@map cur
            }
            val state = areaState(app, r)
            worker.execute { run(state, rebuild) }
            state
        }
        val ids = records.map { it.id }.toSet()
        if (ids != sweptFor) {
            sweptFor = ids
            worker.execute { sweepOrphans(app) }
        }
        // T439: the map viewed earlier (the tile cache), last: one state, checked again after RECHECK_MS of use.
        val viewed = if (Holdings.From.CACHE !in from) emptyList() else listOf(
            old[CACHE_KEY]?.takeIf { !rebuild || it.busy }?.also { cur ->
                val every = if (cur.status == "refused" || cur.stale) REFUSED_RECHECK_MS else RECHECK_MS
                if ((cur.status == "ready" || (cur.status == "refused" && cur.index != null)) && !cur.checking && now - cur.checkedAt >= every) {
                    cur.checking = true
                    worker.execute { recheck(cur) }
                } else if (cur.status == "refused" && cur.index == null && now - cur.refusedAt >= REFUSED_RETRY_MS) {
                    cur.status = "queued"
                    worker.execute { run(cur, false) }
                }
            } ?: viewedState(app).also { worker.execute { run(it, rebuild) } },
        )
        val next = packs + areas + viewed
        states = next
        return next
    }

    /**
     * T439 (ADR 0077 decision 3): the members search reads, from the source resolver ([Holdings.resolve] of
     * [Holdings.Purpose.SEARCH]): the network is never one, so they do not depend on the online member, which is not read here
     * (the UI thread calls [ensure]).
     */
    fun members(): List<Holdings.From> = Holdings.resolve(Holdings.Purpose.SEARCH, null).members

    /** T439: the key of the map viewed earlier's state. */
    const val CACHE_KEY = "cache"

    /** T439: a fresh state for the map viewed earlier: its index file in `files/search/`. */
    private fun viewedState(app: DystopoApp): State =
        State(CacheTiles.NAME, null, viewedIndexFile(filesRoot(app)), null, viewed = true)

    /** T509: the map viewed earlier's index file under the app's files dir [root]. Pure. */
    fun viewedIndexFile(root: File): File = File(File(root, "search"), "viewed-earlier" + SearchIndex.SUFFIX)

    /** T509: the app's files dir, named once from the package's data dir ([filesRootOf]); no disk read, so the UI thread may ask. */
    @Volatile private var filesRoot: File? = null

    private fun filesRoot(app: DystopoApp): File =
        filesRoot ?: filesRootOf(app.applicationInfo.dataDir).also { filesRoot = it }

    /**
     * T509: the files dir `Context.getFilesDir` returns (`<data dir>/files`, the data dir being the package's
     * `ApplicationInfo.dataDir`), named without its existence check, which `getFilesDir` would make: the index writer
     * makes the folders it writes into (`parentFile.mkdirs()`, on the worker). Pure.
     */
    fun filesRootOf(dataDir: String): File = File(dataDir, "files")

    /** T439, debug (`POST /search/recheck`): every area's and the cache's tiles counted again at the next use. */
    fun recheckSoon() {
        for (s in states) if (s.area != null || s.viewed) s.checkedAt = 0L
    }

    /**
     * T377: the area records kept as tiles, or none when the records cannot be read (before the app is up). T405: smallest
     * first ([smallestFirst]), so a small area inside a large one is indexed first and is the one [areaAt] names.
     */
    private fun areaRecords(): List<io.github.jasondorjeshort.dystopo.app.areas.Areas.Record> =
        runCatching { smallestFirst(AreaTiles.areas()) { it.area.bounds } }.getOrDefault(emptyList())

    /** T405: [items] by the size of their box ([bounds]), smallest first (stable). Pure. */
    fun <T> smallestFirst(items: List<T>, bounds: (T) -> io.github.jasondorjeshort.dystopo.packs.PackBounds): List<T> =
        items.sortedBy { r -> runCatching { bounds(r).let { b -> (b.maxLon - b.minLon) * (b.maxLat - b.minLat) } }.getOrDefault(Double.MAX_VALUE) }

    /** T377: a fresh state for area [r]: its index file beside its manifest. */
    private fun areaState(app: DystopoApp, r: io.github.jasondorjeshort.dystopo.app.areas.Areas.Record): State =
        State(r.name, null, File(File(filesRoot(app), io.github.jasondorjeshort.dystopo.app.areas.Areas.DIR), SearchIndex.fileNameForArea(r.id)), null, refOf(r))

    /** T377: one [AreaRef] per area id and versions, so its cover is made once (the search box peeks every 2 s). */
    private val refs = java.util.concurrent.ConcurrentHashMap<String, AreaRef>()

    private fun refOf(r: io.github.jasondorjeshort.dystopo.app.areas.Areas.Record): AreaRef {
        val k = r.id + "|" + AreaTiles.versionsKey(r) + "|" + r.tiles + ":" + r.bytes + ":" + r.downloadMs
        refs[k]?.let { return it }
        if (refs.size > 64) refs.clear()
        return AreaRef(r).also { refs[k] = it }
    }

    /**
     * T405, debug (`POST /search/guard?maxBytes=N|off`): the heap guard's limit for the index builds, fixed for tests (no wait),
     * as the route graph's `guardMaxBytes`; null reads the heap.
     */
    @Volatile var guardMaxBytes: Long? = null

    /** T377: a use checks a ready area's tiles again after this long (a tile that arrived makes its index stale). */
    const val RECHECK_MS = 60_000L

    /**
     * T405: an area whose rebuild the heap guard refused (or whose index is an older one) is checked again after this long of
     * use, not every minute: the scan of a large area's tiles takes minutes on a phone, and the guard waits 10 s each time.
     */
    const val REFUSED_RECHECK_MS = 10 * 60_000L

    /** T377: the cells an area's cover is read at for [searchCoverage]. */
    const val COVER_ZOOM = 13

    /** T377: the area ids the last [sweepOrphans] was queued for. */
    @Volatile private var sweptFor: Set<String>? = null

    /** T377: index files deleted because their area was gone (`GET /search/status` `orphansSwept`). */
    @Volatile var orphansSwept = 0
        private set

    /**
     * T377: deletes each `<area id>-search.idx` (and a `.tmp` left by a kill) beside the areas' manifests whose area is no
     * longer on the phone (removed, or T386: re-keyed by a change of detail). On the worker.
     */
    private fun sweepOrphans(app: DystopoApp) {
        try {
            val dir = File(app.filesDir, io.github.jasondorjeshort.dystopo.app.areas.Areas.DIR)
            val keep = io.github.jasondorjeshort.dystopo.app.areas.Areas.all().map { it.id }.toSet()
            for (f in dir.listFiles().orEmpty()) {
                val id = AREA_INDEX.matchEntire(f.name)?.groupValues?.get(1) ?: continue
                if (id !in keep && f.delete()) {
                    orphansSwept++
                    Log.i(TAG, "deleted ${f.name}: its area is gone")
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "sweeping the areas' index files failed", e)
        }
    }

    /** T377: an area's index file name ([SearchIndex.fileNameForArea]), or its temporary one. */
    private val AREA_INDEX = Regex("^(a[0-9a-f]{16})" + Regex.escape(SearchIndex.SUFFIX) + "(\\.tmp)?$")

    /**
     * T149: the states of the packs on the map without starting anything: a pack whose index was not asked for yet (or
     * whose archive changed since) is a fresh state with status `idle`, not kept. For [json] and the search box's line.
     */
    fun peek(app: DystopoApp = DystopoApp.instance): List<State> {
        val old = states.associateBy { it.key }
        val packs = app.tiles.packs.regions.mapNotNull { r ->
            val vector = r.osm?.file ?: return@mapNotNull null
            old["pack:${r.name}"]?.takeIf { it.matches(r.name, vector) }
                ?: State(r.name, vector, File(vector.absoluteFile.parentFile, SearchIndex.fileNameFor(vector.name)), stampOf(vector)).apply { status = "idle" }
        }
        val viewed = if (Holdings.From.CACHE in members()) listOf(states.firstOrNull { it.viewed } ?: viewedState(app).apply { status = "idle" }) else emptyList() // T439
        return packs + peekAreas(app) + viewed
    }

    /** T377: the areas' states without starting anything: a known state for the same id and versions, else an idle one. */
    private fun peekAreas(app: DystopoApp): List<State> {
        val old = states.associateBy { it.key }
        return areaRecords().map { r -> old["area:${r.id}"]?.takeIf { it.area?.matches(r) == true } ?: areaState(app, r).apply { status = "idle" } }
    }

    /** T149: a refused build is asked again by the next use after this long. */
    const val REFUSED_RETRY_MS = 30_000L

    /**
     * T149: the heap an index build of a vector archive of [archiveBytes] may take at its peak, with the margin the
     * graph's estimate has ([io.github.jasondorjeshort.dystopo.routing.RoutingGraphBuilder.ESTIMATE_MARGIN]): the builder
     * decodes every tile at the top zoom and two lower ones and keeps every named occurrence, which grows with the
     * archive. Constants measured in T149 (`PlaceSearchEstimateTest`). Pure.
     */
    fun estimateBytes(archiveBytes: Long): Long =
        ((SEARCH_BASE_BYTES + archiveBytes * SEARCH_BYTES_PER_ARCHIVE_BYTE) * io.github.jasondorjeshort.dystopo.routing.RoutingGraphBuilder.ESTIMATE_MARGIN).toLong()

    /**
     * T149's measurement (the heap's growth through an index build, used bytes from the start to the peak, on an API 35
     * emulator): the Rainier outdoors pack (2.6 MB) 5.1 MB, a 1 x 0.7 degree box around Rainier (8.9 MB) 20.4 MB, the
     * Washington 3 degree box (124 MB) 132.6 MB in 55 s.
     */
    const val SEARCH_BASE_BYTES = 12L shl 20
    const val SEARCH_BYTES_PER_ARCHIVE_BYTE = 1.0

    /**
     * T377: the same for an area's index from vector tiles in the cache, which has no archive to weigh. T405: weighed by the
     * stored bytes of the tiles it reads ([tileBytes], [AreaTiles.Scan.bytesAt]; the cache keeps them unpacked) as [estimateBytes]
     * weighs an archive's. Before T405 each tile counted as 192 KB (T377's Greenwich tiles, about 190 KB each), which made every
     * area of more than about 1,100 tiles too large for a 512 MB heap whatever its tiles held, when a rural tile is about 5 KB.
     * T405's measure (live heap after collection, JVM, the builder over tiles from the online source, each set repeated 20
     * times): Greenwich (urban, 207 KB a tile unpacked) kept 54 KB of occurrences a tile at the end of the scan and an index of
     * 49 KB a tile, 0.26 and 0.24 of the tiles' bytes; tiles around Paradise on Rainier (4.5 KB a tile) 1.4 KB and 0.3 KB, 0.31
     * and 0.07. With the merge's groups on top the build's peak stays under 0.8 of the bytes, which the weight 1.0 and the
     * margin cover about twice (T377's emulator build of Greenwich, 23.1 MB of tiles, grew the heap 49 MB, garbage included:
     * this estimates 53 MB). Pure.
     */
    fun estimateAreaBytes(tileBytes: Long): Long = estimateBytes(tileBytes)

    /**
     * T405: the zooms an area's index can scan when all of [zooms] do not fit: the shallower ones, dropping the deepest one at
     * a time (a deeper zoom holds about four times the tiles), each set whose estimate ([estimateAreaBytes] of [bytesAt]) is
     * within [limit], from the most zooms to the fewest. Pure.
     */
    fun fewerZoomsThatFit(zooms: List<Int>, bytesAt: (List<Int>) -> Long, limit: Long): List<List<Int>> {
        val out = ArrayList<List<Int>>()
        var z = zooms.sorted().dropLast(1)
        while (z.isNotEmpty()) {
            if (estimateAreaBytes(bytesAt(z)) <= limit) out += z
            z = z.dropLast(1)
        }
        return out
    }

    // T559 (issue #39): an index is held whole in memory, about 0.15 of its tiles' bytes on the emulator (1.9 MB for 13 MB of tiles),
    // so a state-sized area's runs to hundreds of MB and the heap guard's trim freed none of it (268 -> 272 MB before a build on the
    // phone). The trim now drops every index not being built: the next use loads it again from its file.
    init { io.github.jasondorjeshort.dystopo.app.online.HeapGuard.register("searchIndexes", ::trimIndexes) }

    /** T559: [HeapGuard]'s trim: the states not busy go (reloaded from their files at the next use); returns their files' bytes. */
    @Synchronized
    fun trimIndexes(): Long {
        val (busy, idle) = states.partition { it.busy || it.checking }
        if (idle.none { it.index != null }) return 0L
        states = busy
        return idle.sumOf { if (it.index != null) it.file.length() else 0L }
    }

    /** Drops a deleted pack's state (its index file is deleted by the pack manager). */
    @Synchronized
    fun forget(pack: String) {
        states = states.filter { it.area != null || it.viewed || it.pack != pack }
    }

    private fun run(s: State, rebuild: Boolean) {
        if (s.viewed) return runViewed(s, rebuild) // T439
        if (s.area != null) return runArea(s, s.area, rebuild)
        val vector = s.vector!!
        try {
            if (!vector.isFile) throw IllegalStateException("${vector.name} is gone")
            if (s.stamp == null) s.stamp = stampOf(vector) // T170: made on the UI thread before any stamp was read
            FileRangeSource(vector).use { src ->
                val reader = PmtilesReader.open(src, mapOf(Compression.GZIP to gunzip))
                val fingerprint = SearchIndexBuilder.fingerprint(reader.header)
                if (!rebuild && s.file.isFile) {
                    s.status = "loading"
                    val t0 = SystemClock.elapsedRealtime()
                    val loaded = runCatching { SearchIndex.decode(s.file.readBytes()) }
                    s.loadMs = SystemClock.elapsedRealtime() - t0
                    val idx = loaded.getOrNull()
                    if (idx != null && idx.source.fingerprint == fingerprint) {
                        s.index = idx
                        s.status = "ready"
                        return
                    }
                    s.rebuildReason = loaded.exceptionOrNull()?.message ?: "stale (pack changed)"
                } else {
                    s.rebuildReason = if (rebuild) "requested" else "missing"
                }
                build(s, estimateBytes(vector.length())) { SearchIndexBuilder(reader, vector.name) { d, n -> s.done = d; s.total = n } }
            }
        } catch (e: Exception) {
            s.error = "${e.javaClass.simpleName}: ${e.message}"
            s.status = "error"
            Log.w(TAG, "search index for ${s.pack} failed", e)
        }
    }

    /**
     * T149: the heap guard's turn and admission for [s]'s build of [estimate] bytes, then the build ([builder]), written to
     * [s]'s file and made ready; a refused one is state `refused`. T377: shared by a pack's and an area's index; an area's
     * old index stays searchable until the new one is ready.
     */
    private fun build(
        s: State, estimate: Long, fewer: (Long) -> List<Pair<Long, () -> SearchIndexBuilder>> = { emptyList() }, builder: () -> SearchIndexBuilder,
    ) {
        s.status = if (s.index != null) "building" else "waiting"
        val guard = io.github.jasondorjeshort.dystopo.app.online.HeapGuard
        guard.buildTurn {
            var admission = guard.admitBuild("search ${s.pack}", estimate, testLimit = guardMaxBytes)
            var make = builder
            // T405: an area too large for the heap scans fewer zooms rather than nothing (asked at once: the wait is spent).
            if (admission.refused) for ((weight, b) in fewer(admission.limitBytes)) {
                val a = guard.admitBuild("search ${s.pack} (fewer zooms)", weight, testLimit = guardMaxBytes, waitMs = 0)
                if (a.admitted) {
                    admission = a
                    make = b
                    break
                }
            }
            s.guard = admission
            if (admission.refused) {
                s.refusedAt = SystemClock.elapsedRealtime()
                s.status = "refused" // T405: an index it has (an older one) stays searchable
                return@buildTurn
            }
            s.status = "building"
            val w = guard.watch("search")
            s.heapStartBytes = w.startBytes
            try {
                val t0 = SystemClock.elapsedRealtime()
                val idx = make().build(System.currentTimeMillis())
                val bytes = idx.encode()
                s.file.parentFile?.mkdirs()
                val tmp = File(s.file.path + ".tmp")
                tmp.writeBytes(bytes)
                runCatching { ReplaceFile.replace(tmp, s.file) }.onFailure { Log.w(TAG, "the index ${s.file.name} could not be saved", it) } // T593: this process searches it all the same
                s.buildMs = SystemClock.elapsedRealtime() - t0
                s.index = idx
                s.stale = false
                s.status = "ready"
                Log.i(TAG, "built ${s.file.name}: ${idx.entries.size} entries, ${bytes.size} bytes in ${s.buildMs} ms, zooms ${idx.source.zooms}")
            } finally {
                w.close()
                s.peakHeapBytes = w.peakBytes
            }
        }
    }

    /**
     * T377: an area's index: its tiles counted ([AreaTiles.source]); the file kept beside its manifest used when its
     * fingerprint (the area's id, versions and the tiles present) matches, else built from the tiles in the cache.
     */
    private fun runArea(s: State, a: AreaRef, rebuild: Boolean) {
        try {
            s.status = "loading"
            val scan = AreaTiles.source(a.record) ?: throw IllegalStateException("${a.record.name} has no map tiles in its manifest")
            s.scan = scan
            s.checkedAt = SystemClock.elapsedRealtime()
            if (s.file.isFile && (!rebuild || s.index == null)) {
                val t0 = SystemClock.elapsedRealtime()
                val loaded = runCatching { SearchIndex.decode(s.file.readBytes()) }
                s.loadMs = SystemClock.elapsedRealtime() - t0
                val idx = loaded.getOrNull()
                if (idx != null && !rebuild && scan.current(idx.source.fingerprint)) {
                    s.index = idx
                    s.status = "ready"
                    return
                }
                // T405: an older index that still reads stays searchable while the new one is built, and when it is refused.
                if (idx != null) {
                    s.index = idx
                    s.stale = true
                }
                s.rebuildReason = if (rebuild) "requested" else loaded.exceptionOrNull()?.message ?: "stale (the area's tiles changed)"
            } else {
                s.rebuildReason = if (rebuild) "requested" else "missing"
            }
            buildArea(s, scan)
        } catch (e: Exception) {
            s.error = "${e.javaClass.simpleName}: ${e.message}"
            s.status = "error"
            Log.w(TAG, "search index for the area ${s.pack} failed", e)
        }
    }

    /**
     * T405: builds [s]'s area index from [scan]: every scanned zoom when the heap guard admits it, else the most zooms that fit
     * ([fewerZoomsThatFit]; the index then finds fewer places, [State.fewerZooms]), else refused, keeping an index it has.
     */
    private fun buildArea(s: State, scan: AreaTiles.Scan) {
        val progress = { d: Int, n: Int -> s.done = d; s.total = n }
        build(
            s, estimateAreaBytes(scan.bytesAt()),
            fewer = { limit ->
                fewerZoomsThatFit(scan.zooms, scan::bytesAt, limit).map { zs ->
                    estimateAreaBytes(scan.bytesAt(zs)) to { SearchIndexBuilder(scan.source.scanningOnly(zs), s.file.name, progress) }
                }
            },
        ) { SearchIndexBuilder(scan.source, s.file.name, progress) }
    }

    /** T377: a ready area's tiles counted again; a changed fingerprint rebuilds its index (the old one searchable meanwhile). */
    private fun recheck(s: State) {
        if (s.viewed) return recheckViewed(s) // T439
        val a = s.area ?: return
        try {
            val scan = AreaTiles.source(a.record) ?: return
            s.checks++
            s.checkedAt = SystemClock.elapsedRealtime()
            val stale = !scan.current(s.index?.source?.fingerprint)
            s.scan = scan
            if (stale) {
                s.stale = s.index != null
                s.rebuildReason = "stale (the area's tiles changed)"
                buildArea(s, scan)
            } else if (s.status == "refused") {
                s.status = "ready" // T405: the index it kept stands for these tiles again
            }
        } catch (e: Exception) {
            Log.w(TAG, "checking the area ${s.pack}'s index failed", e)
        } finally {
            s.checking = false
        }
    }

    /**
     * T439: the map viewed earlier's index: the cache's tiles counted ([CacheTiles.scan], less the areas' own); the file used
     * when its fingerprint matches, else built from the tiles (the heap guard's turn, fewer zooms when all do not fit, as an
     * area's). A cache with no vector tile at these zooms has an empty index, ready, and no file.
     */
    private fun runViewed(s: State, rebuild: Boolean) {
        try {
            s.status = "loading"
            val found = CacheTiles.scan(DystopoApp.instance, areaRecords())
            s.cacheScan = found
            s.scan = found.scan
            s.checkedAt = SystemClock.elapsedRealtime()
            val scan = found.scan
            if (scan == null) {
                emptyViewed(s)
                return
            }
            if (s.file.isFile && (!rebuild || s.index == null)) {
                val t0 = SystemClock.elapsedRealtime()
                val loaded = runCatching { SearchIndex.decode(s.file.readBytes()) }
                s.loadMs = SystemClock.elapsedRealtime() - t0
                val idx = loaded.getOrNull()
                if (idx != null && !rebuild && idx.source.fingerprint == scan.source.fingerprint) {
                    s.index = idx
                    s.stale = false
                    s.status = "ready"
                    return
                }
                if (idx != null && s.index == null) { s.index = idx; s.stale = true } // searchable while the new one is built
                s.rebuildReason = if (rebuild) "requested" else loaded.exceptionOrNull()?.message ?: "stale (the tiles viewed earlier changed)"
            } else {
                s.rebuildReason = if (rebuild) "requested" else "missing"
            }
            buildArea(s, scan)
        } catch (e: Exception) {
            s.error = "${e.javaClass.simpleName}: ${e.message}"
            s.status = "error"
            Log.w(TAG, "search index for the map viewed earlier failed", e)
        }
    }

    /** T439: the cache holds no vector tile to index: an empty index, ready; a file left from before is deleted. */
    private fun emptyViewed(s: State) {
        s.index = SearchIndex.of(emptyList(), io.github.jasondorjeshort.dystopo.search.SearchSource(s.file.name, "empty", emptyList(), System.currentTimeMillis()))
        s.stale = false
        s.rebuildReason = null
        s.status = "ready"
        if (s.file.isFile) s.file.delete()
    }

    /** T439: the cache's tiles counted again; a changed fingerprint (a tile viewed since, or evicted) rebuilds the index. */
    private fun recheckViewed(s: State) {
        try {
            val found = CacheTiles.scan(DystopoApp.instance, areaRecords())
            s.checks++
            s.checkedAt = SystemClock.elapsedRealtime()
            s.cacheScan = found
            s.scan = found.scan
            val scan = found.scan
            if (scan == null) {
                if (s.index?.entries?.isNotEmpty() == true || s.file.isFile) { s.rebuildReason = "the tiles viewed earlier are gone"; emptyViewed(s) }
                return
            }
            if (scan.source.fingerprint != s.index?.source?.fingerprint) {
                s.stale = s.index?.entries?.isNotEmpty() == true
                s.rebuildReason = "stale (the tiles viewed earlier changed)"
                buildArea(s, scan)
            } else if (s.status == "refused") {
                s.status = "ready"
            }
        } catch (e: Exception) {
            Log.w(TAG, "checking the map viewed earlier's index failed", e)
        } finally {
            s.checking = false
        }
    }

    /** The ready indexes, by pack. */
    fun ready(): List<Pair<String, SearchIndex>> = states.mapNotNull { s -> s.index?.let { s.pack to it } }

    /** Hits for [query] across every ready index, or null while none is ready (but some pack has one coming). */
    fun search(query: String, lat: Double?, lon: Double?, limit: Int = 20, kinds: Set<PlaceKind>? = null): List<PackHit>? {
        val all = ensure()
        val ready = ready()
        if (ready.isEmpty()) return if (all.isEmpty()) emptyList() else null
        return MultiPackSearch.search(ready, query, lat, lon, limit, kinds)
    }

    /**
     * Overall state: `none` (no pack to search), `ready` (all), `partial` (some ready, others coming), the first busy
     * state, T149 `idle` (none asked for yet), `refused` (the heap guard refused every build left), or `error`.
     */
    fun status(states: List<State> = this.states): String = when {
        states.isEmpty() -> "none"
        states.all { it.status == "ready" } -> "ready"
        states.any { it.status == "ready" } -> "partial"
        states.any { it.busy } -> states.first { it.busy }.status
        states.any { it.status == "idle" } -> "idle"
        states.any { it.status == "refused" } -> "refused"
        else -> "error"
    }

    /** Status for `/packs` and `/search/status`: overall, plus one entry per pack. T149: reads only ([peek]), starts nothing. */
    fun json(app: DystopoApp = DystopoApp.instance): Map<String, Any?> {
        val s = peek(app)
        return linkedMapOf(
            "status" to status(s), "ready" to s.count { it.index != null }, "packs" to s.filter { it.area == null && !it.viewed }.map { it.json() },
            "areas" to s.filter { it.area != null }.map { it.json() }, "orphansSwept" to orphansSwept, // T377
            "members" to members().map { it.word }, "cache" to s.firstOrNull { it.viewed }?.json(), // T439: the resolver's members; the map viewed earlier
            "stampRefreshes" to stampRefreshes,
        )
    }

    /**
     * T255: what the offline maps hold at [lat], [lon] for search and routes ([MapCoverage]): an offline map's vector archive
     * covers it, or only map tiles draw there, or nothing on the phone does. [source] is the view's source as
     * [OnlineTiles.viewSource] names it (the online chip's, [OnlineView.currentOnMain], on the UI thread); null reads it now
     * at [zoom], which takes the online tiles' locks, so never on the UI thread then. T359 (ADR 0066 build task 5): the maps are
     * the lookup's holdings ([io.github.jasondorjeshort.dystopo.app.PackSet.holdings], in memory: the maps that are on, each
     * archive's box), and the source read here is the chip's, from the lookup ([OnlineView.resolve]).
     *
     * T391 (the closing sweep of wave 49): an area kept as tiles that covers the place ([areaAt]) makes it [MapCoverage.TILES_ONLY]
     * whatever the network: the source word names an area only where it serves ahead of a map (with a server set and no map
     * there, `HeldTiles.deeper` leaves it to the online path), so offline it read nothing and a route inside the area said
     * "no-map", online "tiles-only" only through the network's own word.
     */
    fun coverage(app: DystopoApp, lat: Double, lon: Double, zoom: Double, source: String? = null): MapCoverage {
        val maps = app.tiles.packs.holdings().filter { it.kind == io.github.jasondorjeshort.dystopo.packs.Holdings.Kind.MAP && !it.off }
        if (MapCoverage.inside(maps.mapNotNull { it.vector?.bounds }, lat, lon)) return MapCoverage.VECTOR
        // T264: the world overview draws but holds nothing to search or route on: read as if it were not there.
        val s = (source ?: runCatching { OnlineView.sourceAt(app, lat, lon, zoom) }.getOrNull())?.takeUnless { it == OnlineTiles.WORLD }
        // With no online tiles (or before the chip has read the view) the source says only that some map exists: ask its box.
        val pack = MapCoverage.inside(maps.mapNotNull { it.dem?.bounds }, lat, lon)
        val word = if (s == null || s == OnlineTiles.PACK) (if (pack) OnlineTiles.PACK else OnlineTiles.NONE) else s
        return MapCoverage.ofPlace(false, areaHolds = { runCatching { areaAt(app, lat, lon) != null }.getOrDefault(false) }, word)
    }

    /**
     * T377: search's own coverage at [lat], [lon]: [coverage], except that an area kept as tiles covering the place makes it
     * searchable ([MapCoverage.forSearch]); T432: routes read the same through [routeCoverage].
     */
    fun searchCoverage(app: DystopoApp, lat: Double, lon: Double, zoom: Double, source: String? = null): MapCoverage =
        MapCoverage.forSearch(coverage(app, lat, lon, zoom, source), areaAt(app, lat, lon) != null)

    /**
     * T432 (ADR 0073, layer A): the route's coverage at [lat], [lon]: [coverage], except that an area kept as tiles covering the
     * place routes there (its graph, or an end disc: [io.github.jasondorjeshort.dystopo.app.routing.AreaRouting]), so it is
     * [MapCoverage.VECTOR] for routes too ([MapCoverage.forRoute]).
     */
    fun routeCoverage(app: DystopoApp, lat: Double, lon: Double, zoom: Double, source: String? = null): MapCoverage =
        coverage(app, lat, lon, zoom, source).let { c ->
            MapCoverage.forRoute(c, areaAt(app, lat, lon) != null, c != MapCoverage.VECTOR || io.github.jasondorjeshort.dystopo.app.routing.RoutePlanner.routesAt(app, lat, lon))
        }

    /** T377: the state of the area kept as tiles that covers [lat], [lon] (a known state, else an idle one), or null. */
    fun areaAt(app: DystopoApp, lat: Double, lon: Double): State? = peekAreas(app).firstOrNull { it.area?.covers(lat, lon) == true }

    /** T255: [coverage] at the camera's centre on the UI thread, with the chip's last source; null while the map is not up. */
    fun coverageOnMain(app: DystopoApp = DystopoApp.instance): MapCoverage? {
        val v = OnlineView.currentOnMain(app) ?: return null
        return coverage(app, v.lat, v.lon, v.zoom, v.source)
    }

    /** T377: [searchCoverage] at the camera's centre on the UI thread, and the area there; null while the map is not up. */
    fun searchCoverageOnMain(app: DystopoApp = DystopoApp.instance): Pair<MapCoverage, State?>? {
        val v = OnlineView.currentOnMain(app) ?: return null
        val area = areaAt(app, v.lat, v.lon)
        return MapCoverage.forSearch(coverage(app, v.lat, v.lon, v.zoom, v.source), area != null) to area
    }

    const val TAG = "DystopoSearch"
}

/**
 * T255 (the idea of 2026-11-07, search and routes finding nothing outside a pack): whether search and routes can answer at a
 * place. T377: search has a coverage of its own ([forSearch], [PlaceSearch.searchCoverage]): an area kept as tiles is
 * searchable; T432: and routable ([forRoute], [PlaceSearch.routeCoverage]). Both read an offline map's vector archive (the search index and the trail network are built from it); a map the
 * phone draws from tiles alone (viewed earlier, a map-only download, cut from a wider zoom, a terrain-only map) has neither,
 * so a search or a route there says so instead of "No places match" or a route not found. [code] is the reason code of
 * `GET /search` and of a failed route's reply.
 */
enum class MapCoverage(val code: String) {
    /** An offline map with a vector archive covers the place: search and routes read it. */
    VECTOR("vector"),
    /** Only map tiles draw there: nothing to search or to route on. */
    TILES_ONLY("tiles-only"),
    /** Nothing on the phone draws there. */
    NO_MAP("no-map");

    companion object {
        /** Pure, tested: a vector archive's cover wins; else the view's source ([OnlineTiles.viewSource]) says whether tiles draw there. */
        fun of(vectorCovers: Boolean, source: String): MapCoverage = when {
            vectorCovers -> VECTOR
            source == OnlineTiles.NONE -> NO_MAP
            else -> TILES_ONLY
        }

        /**
         * T391, pure, tested: [of], except that an area kept as tiles holding the place ([areaHolds], asked only where the
         * source word says nothing is there) makes it [TILES_ONLY]: the area's tiles draw there with or without a network.
         */
        fun ofPlace(vectorCovers: Boolean, areaHolds: () -> Boolean, source: String): MapCoverage {
            val c = of(vectorCovers, source)
            return if (c == NO_MAP && areaHolds()) TILES_ONLY else c
        }

        /** Pure, tested: [lat], [lon] lies in one of [boxes] (edges included). */
        fun inside(boxes: List<PackBounds>, lat: Double, lon: Double): Boolean =
            boxes.any { b -> lon >= b.minLon && lon <= b.maxLon && lat >= b.minLat && lat <= b.maxLat }

        /** Pure, tested: the coverage of a route between two places: the first end without a vector archive, tiles before nothing. */
        fun ofRoute(a: MapCoverage, b: MapCoverage): MapCoverage = when {
            a == TILES_ONLY || b == TILES_ONLY -> TILES_ONLY
            a == NO_MAP || b == NO_MAP -> NO_MAP
            else -> VECTOR
        }

        /**
         * Pure, tested: `GET /search`'s `reason`: `found` or `no-match` where a vector archive covers the place, else the coverage's
         * code; T377: `indexing` for no hits yet where the area there is still being indexed ([indexing]).
         */
        fun searchReason(c: MapCoverage, hits: Int, indexing: Boolean = false): String =
            if (c != VECTOR) c.code else if (hits > 0) "found" else if (indexing) "indexing" else "no-match"

        /**
         * T377, pure, tested: search's coverage from the route's [c]: where an area kept as tiles covers the place ([areaCovers])
         * search reads its index, so it is [VECTOR] for search; the route keeps [c] ([ofRoute] of the route's two ends).
         */
        fun forSearch(c: MapCoverage, areaCovers: Boolean): MapCoverage = if (areaCovers) VECTOR else c

        /**
         * T432, pure, tested: the route's coverage at one end from [c] ([coverage]): where an area kept as tiles covers it
         * ([areaCovers]) routes read its graph or an end disc (ADR 0073, layer A), so it is [VECTOR] for routes as for search.
         * T578a: a map without [roads] there (its tiles end above z11, `RoutePlanner.SHALLOW`) is [TILES_ONLY] for routes.
         */
        fun forRoute(c: MapCoverage, areaCovers: Boolean, roads: Boolean = true): MapCoverage = if (areaCovers) VECTOR else if (c == VECTOR && !roads) TILES_ONLY else c

        /** Pure, tested: the search box's sentence for [c] with [hits] results (null: the results speak for themselves). */
        fun searchSentence(c: MapCoverage, hits: Int): String? = when (c) {
            VECTOR -> if (hits > 0) null else SEARCH_NO_MATCH
            TILES_ONLY -> SEARCH_TILES_ONLY
            NO_MAP -> SEARCH_NO_MAP
        }
    }
}
