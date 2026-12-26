package io.github.jasondorjeshort.dystopo.app.online

import android.util.Log
import io.github.jasondorjeshort.dystopo.app.AppSettings
import io.github.jasondorjeshort.dystopo.app.DystopoApp
import io.github.jasondorjeshort.dystopo.app.PackSet
import io.github.jasondorjeshort.dystopo.app.Glyphs
import io.github.jasondorjeshort.dystopo.app.SpriteFiles
import io.github.jasondorjeshort.dystopo.app.storage.ReplaceFile
import io.github.jasondorjeshort.dystopo.attribution.PackMetadata
import io.github.jasondorjeshort.dystopo.maplibre.MapLibreStyle
import io.github.jasondorjeshort.dystopo.pmtiles.MiniJson
import io.github.jasondorjeshort.dystopo.sources.SourceKind
import io.github.jasondorjeshort.dystopo.sources.SourceRegistry
import io.github.jasondorjeshort.dystopo.style.AssetManifest
import io.github.jasondorjeshort.dystopo.style.Sprites
import java.net.URLEncoder
import java.util.Locale
import kotlin.math.floor
import io.github.jasondorjeshort.dystopo.app.TileService
import java.io.File
import java.util.concurrent.CompletableFuture
import java.util.concurrent.Executors
import kotlinx.coroutines.launch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/**
 * Online mode, process-wide (T38): the server from [AppSettings.server], one [OnlineFetcher] for it over
 * a size-capped [TileCache] in the app's cache dir (shared by every server; keys start with the
 * server), the bookkeeping behind the map's online indicator, and the "Download this region" job
 * ([RegionDownload]). [io.github.jasondorjeshort.dystopo.app.TileService] asks [tilesFor] for its
 * online half when it opens the packs.
 *
 * A background check (every [PROBE_ONLINE_MS], or [PROBE_OFFLINE_MS] while offline) asks the server
 * for `/live/info`, so the indicator notices a lost or returned network without tile traffic. When the
 * server comes back after tiles failed, the style reloads so MapLibre asks again for the tiles it was
 * left without.
 */
class OnlineService private constructor(private val app: DystopoApp) {
    init { io.github.jasondorjeshort.dystopo.app.StartupTrace.mark("OnlineService: TileCache") } // T228
    /**
     * T41: the cap is a setting. T242: the constructor returns at once; the index is built on its own thread ([TileCache.state]),
     * so the launch no longer walks the cache on the main thread (120 s over a cache of tens of GB on a phone).
     * T267 (ADR 0060 W2): the store lives in `noBackupFilesDir/tiles`, out of Android's Clear cache and the system's
     * low-storage deletion; an install from before is moved there by the cache's index thread before its index ([TileStoreMove]).
     */
    val cache = TileCache(
        storeDir(app), AppSettings.onlineCacheMb * 1024 * 1024,
        walkHook = if (io.github.jasondorjeshort.dystopo.app.BuildConfig.DEBUG_ENDPOINTS) indexHold(app) else null, // T242: POST /debug/cache/hold
        snapshot = true, // T249: tiles.index beside the tiles
        move = storeMove(app), // T267
        pinsPending = true, // T267: Areas.attach brings the pins; nothing is evicted before
    )
    init { io.github.jasondorjeshort.dystopo.app.StartupTrace.mark("OnlineService: after TileCache") } // T228

    /** T570, T572a: the saved maps as files, one a block; its folder is listed on a thread of its own at the start. */
    internal val blocks = io.github.jasondorjeshort.dystopo.app.blocks.BlockStore.of(File(app.noBackupFilesDir, io.github.jasondorjeshort.dystopo.app.blocks.BlockStore.DIR))
        .also { s -> Thread({ runCatching { s.warm() } }, "blocks-start").apply { isDaemon = true }.start() }

    /** T565a: the one door to the tiles held, for every reader of them; T572a: in blocks or loose. */
    internal val heldReader: BothStores = BothStores(blocks, LooseTiles(cache) { marks() })
    private fun marks(): SchemaMarks = cells

    /** T565b: which copy of a map or elevation block the phone uses, for every reader ([io.github.jasondorjeshort.dystopo.app.HeldPicks]). Before [cells], whose load asks it. */
    val picks: io.github.jasondorjeshort.dystopo.app.HeldPicks by lazy {
        io.github.jasondorjeshort.dystopo.app.HeldPicks(io.github.jasondorjeshort.dystopo.app.areas.Areas::areaHoldings, loading = { !cache.ready }) { io.github.jasondorjeshort.dystopo.app.areas.Areas.picksFrom(it) }.also { p -> // T569: an unpinned area's tiles too
            cache.onIndex += heldReader.unlessMoved(p::indexChanged)
            cache.onPut = p::stored
        }
    }

    /**
     * T443b (ADR 0060 as amended 2026-12-03): the cell ledger beside the index, `no_backup/tiles.cells` ([CellLedger]): its header
     * follows the index's snapshot writes, Clear empties it, a tile removed takes its cell's record off; read once the index is whole.
     * T443j: built there when it does not follow (gated as the walk is, dated by the area records; a debug build's pace).
     */
    val cells = CellLedger(
        File(cache.dir.absoluteFile.parentFile, "${cache.dir.name}.cells"), dater = CellLedger::areasDater,
        pace = { if (io.github.jasondorjeshort.dystopo.app.BuildConfig.DEBUG_ENDPOINTS) CellLedger.Pace.read(File(app.filesDir, CellLedger.PACE_FILE)) else CellLedger.Pace.NONE },
    ).also { l ->
        cache.snapshotHooks += l
        cache.clearHooks += { l.cleared(cache.generation) }
        cache.onIndex += heldReader.unlessMoved(l::indexChanged)
        heldReader.follow(l::indexChanged) { key, again -> picks.blockChanged(key, again) }
        blocks.onPlaced = { key -> picks.blockChanged(key, again = false) } // T572a: a pick may name a version whose block goes next
        l.onRecord = { picks.recordChanged(it) } // T565b: here, not by [picks]: the load below may make those before `cells` is set
        cache.whenReady("cell-ledger") { Thread({ l.load({ cache.generation }, cache.size) { between, tile, other -> cache.forEachTile(between, tile, other); between(); heldReader.forEachBlockKey(f = other) }; picks.reconsider() }, "cell-ledger-load").apply { isDaemon = true }.start() } // T565b: its marks and dates rank the copies
    }

    /** T565b: which copy answered each tile drawn; one for the app: after a reload MapLibre draws what it stored without asking again. */
    internal val servedTiles = io.github.jasondorjeshort.dystopo.app.ServedTiles(sizeOf = { copy, z, x, y -> heldReader.stamp(copy, z, x, y, "png") })

    @Volatile var fetcher: OnlineFetcher? = null
        private set

    /** T78: the peer phones in use as sources (`peer://<host:port>`, [io.github.jasondorjeshort.dystopo.app.share.PeerSources]); declared before the init block that configures the fetcher. */
    @Volatile var peers: List<String> = emptyList()
        private set

    init { io.github.jasondorjeshort.dystopo.app.StartupTrace.mark("OnlineService: RegionDownload and Areas.attach") } // T228
    val region = RegionDownload(this, app)
    init { io.github.jasondorjeshort.dystopo.app.StartupTrace.mark("OnlineService: the rest") } // T228

    /**
     * T80: the phone's own readers of the elevation sources and OpenFreeMap, used when no server is set
     * ([DirectSources]); made on first use; declared before the init block that may use it (it points the shared readers' cache and HTTP at the app).
     */
    val direct: DirectSources by lazy { DirectSources(app, app.cacheDir, cache).also { it.held = heldReader; it.sessionCapBytes = DirectPrefs.sessionMb(app) * 1024 * 1024; it.maxZoom = DirectPrefs.maxZoom(app); it.firstZoom = DirectPrefs.firstZoom(app); it.onMobileData = DirectPrefs.onMobileData(app); it.osmBase = DirectPrefs.osmBase(app); it.demBase = DirectPrefs.demBase(app); it.onSourcesAnswered = ::sourcesAnswered } } // T123: osmBase, debug only, as demBase (T573b); T155: the stall recovery's wake

    /** `/live/info` of the server (zooms, attribution), from the last successful check. */
    @Volatile var info: Map<String, Any?>? = null
        private set

    val contourCacheHits = AtomicLong()
    val contoursMade = AtomicLong()
    val contourIncomplete = AtomicLong()
    /** T106: contour tiles' older halo variants deleted when the tile was made again (`<y>.halo-...pbf`, [TileCache.clearVariants]). */
    val contourHaloVariantsDropped = AtomicLong()
    /** T74: online shade tiles (hillshade, slope) made, answered from the disk cache, and made while a DEM tile was missing (not kept). */
    val shadeCacheHits = AtomicLong()
    val shadeMade = AtomicLong()
    val shadeIncomplete = AtomicLong()
    /** T74: style reloads because a source's content version changed. */
    val versionReloads = AtomicLong()
    /** Tile requests answered 404 because the server could not be reached. */
    val unavailableServed = AtomicLong()
    @Volatile private var refreshedAtUnavailable = 0L
    @Volatile private var refreshedGeneration = 0
    val refreshes = AtomicLong()

    /** T173: the live readout's weather station requests ([io.github.jasondorjeshort.dystopo.app.readout.PressureSource]). */
    val stationFetches = AtomicLong()
    val stationFetchFailures = AtomicLong()
    val stationBytes = AtomicLong()

    private class RouteCounters {
        val hits = AtomicLong()
        val cached = AtomicLong()
        val missing = AtomicLong()
        val unavailable = AtomicLong()
        fun json() = mapOf("served" to hits.get(), "fromCache" to cached.get(), "missing" to missing.get(), "unavailable" to unavailable.get())
    }

    private val routes = mapOf("dem" to RouteCounters(), "osm" to RouteCounters(), "glyphs" to RouteCounters())

    /** Where recently served online DEM tiles came from (network or cache), for [OnlineTiles.viewSource]. */
    private val demSources = object : LinkedHashMap<Long, String>(512, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, String>?) = size > 4096
    }

    private val prefetchPool = Executors.newFixedThreadPool(6) { r -> Thread(r, "online-prefetch").apply { isDaemon = true } }
    private val probeThread = Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "online-probe").apply { isDaemon = true; priority = Thread.MIN_PRIORITY } }

    /** T249: the thread that writes the tile index's snapshot. */
    private val snapshotThread = Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "tile-index-snapshot").apply { isDaemon = true; priority = Thread.MIN_PRIORITY } }

    /** T565b: the records of the last [CoveredOsmRefresh]es (`GET /online` `stalledOsm.covered`). */
    private val coveredRefreshes = ArrayDeque<Map<String, Any?>>()

    // T565b: [retryStalled]'s, which the init below schedules: the vector source is to be made again, since when it was last, and when after a skip.
    @Volatile private var osmCopiesChanged = false
    @Volatile private var osmChangedAt = 0L // T602: since when
    private var osmCopiesAt = System.currentTimeMillis()
    private val osmCopiesRetry = RedrawRetry()

    init {
        configure(AppSettings.server)
        probeThread.schedule(::probeLoop, 1, TimeUnit.SECONDS)
        probeThread.scheduleWithFixedDelay(::refreshWhenRendered, 2, 1, TimeUnit.SECONDS) // T80
        probeThread.scheduleWithFixedDelay(::retryStalled, 2, 2, TimeUnit.SECONDS) // T138; T155: and DEM tiles
        app.map.onCameraIdle = ::onViewChanged // T41
        app.map.onMapIdle = ::onMapIdle // T110
        // T249: the index kept on disk: written when it changed, every SNAPSHOT_EVERY_MIN minutes and when the app goes to
        // the background (the cache's own thread writes it after a walk), on a thread of its own.
        snapshotThread.scheduleWithFixedDelay({ saveIndex("interval") }, SNAPSHOT_EVERY_MIN, SNAPSHOT_EVERY_MIN, TimeUnit.MINUTES)
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Default).launch {
            io.github.jasondorjeshort.dystopo.app.Foreground.flow.collect { fg -> if (!fg) snapshotThread.execute { saveIndex("stop") } }
        }
    }

    /** T249: writes the online cache's index to its snapshot when it changed ([TileCache.saveSnapshot]); [reason] for the report. */
    fun saveIndex(reason: String, force: Boolean = false): String =
        runCatching { cache.saveSnapshot(reason, force) }.getOrElse { "error: ${it.message}" }.also {
            if (it == "written") Log.i(TAG, "tile index snapshot ($reason): ${cache.lastSave}")
        }


    /**
     * T80: the two user settings of the phone's own source reading (`directSessionMb`, `directOnMobileData`, from
     * `POST /settings` or Settings › Sources): stored and applied at once. Returns an error message or null.
     */
    fun setDirect(sessionMb: Long?, onMobileData: Boolean?): String? {
        if (sessionMb != null && sessionMb !in DirectPrefs.SESSION_MB_RANGE) return "directSessionMb must be ${DirectPrefs.SESSION_MB_RANGE.first}..${DirectPrefs.SESSION_MB_RANGE.last} (got $sessionMb)"
        DirectPrefs.set(app, sessionMb = sessionMb)
        onMobileData?.let { DirectPrefs.setOnMobileData(app, it) }
        if (isDirect) {
            sessionMb?.let { direct.sessionCapBytes = it * 1024 * 1024 }
            onMobileData?.let { direct.onMobileData = it }
            fetcher?.retryNow() // a raised limit or allowed mobile data takes effect for the next tile
        }
        return null
    }

    /** T583a: the server routing pieces are asked of: the one the user set, never the public sources the phone reads itself nor a peer phone. */
    fun pieceServer(): io.github.jasondorjeshort.dystopo.app.routing.PieceAsks.Server? =
        fetcher?.sourceList?.first()?.let { io.github.jasondorjeshort.dystopo.app.routing.PieceAsks.server(it.url, it.key, it.versions) }

    /** True when tiles no pack covers come from the phone's own readers rather than a server. */
    val isDirect: Boolean get() = fetcher?.server == DirectSources.SERVER

    /**
     * Uses [server] from now on; "" means the phone reads the sources itself (T80, unless turned off with
     * `POST /firstrun/direct?on=0`, then offline only). The caller reloads the tiles and style.
     */
    @Synchronized
    fun configure(server: String) {
        val target = server.ifEmpty { if (DirectPrefs.enabled(app)) DirectSources.SERVER else "" }
        val want = listOf(target).filter { it.isNotEmpty() } + peers
        if ((fetcher?.sources ?: emptyList<String>()) == want) return
        val primary = fetcher?.server
        // T78: peer phones (`peer://`) join whichever source is configured; their requests go over the sealed LAN link.
        val peerGet = { d: HttpGet? -> io.github.jasondorjeshort.dystopo.app.share.PeerHttpGet(d) }
        fetcher = when {
            want.isEmpty() -> null
            // T398: the phone's readers name a DEM content version too (DirectSources.demVersion), kept across restarts.
            target == DirectSources.SERVER -> OnlineFetcher(want, cache, http = if (peers.isEmpty()) direct else peerGet(direct), maxInFlight = DirectSources.FETCHER_IN_FLIGHT, versionFile = versionsFile())
            // T74: a list of sources (the server, then T78's peer phones), content versions kept across restarts.
            target.isNotEmpty() -> OnlineFetcher(want, cache, http = if (peers.isEmpty()) UrlConnectionGet() else peerGet(UrlConnectionGet()), versionFile = versionsFile())
            else -> OnlineFetcher(want, cache, http = peerGet(null)) // T78: no server and no direct reading: the peers alone
        }?.also { f -> f.onVersionChange = { onVersionChange(f, it) }; f.schemas = cells; f.held = heldReader } // T564: the tiles' schemas
        if (fetcher?.server != primary) {
            info = null
            assetsVersion = null
        }
        Log.i(TAG, "server: ${target.ifEmpty { "(none)" }}${if (peers.isEmpty()) "" else ", peers: $peers"}")
    }

    /**
     * T267: the content versions beside the moved store; the old file ([VERSIONS_FILE]) is carried there first, here
     * because the fetcher reads it as it is made (one rename beside that read), and `online/` goes once empty.
     */
    private fun versionsFile(): File {
        val f = File(app.noBackupFilesDir, STORE_VERSIONS_FILE)
        val old = File(app.cacheDir, VERSIONS_FILE)
        if (old.exists()) runCatching {
            val m = cache.move ?: TileStoreMove(oldStoreDir(app))
            m.carry(old, f)
            m.fixGroupOf(listOf(f)) // a rename keeps the cache GID
            old.parentFile?.delete()
        }
        return f
    }

    /** T78: uses [urls] as the peer sources from now on (rebuilds the fetcher, reloads the map when it changed). */
    fun setPeers(urls: List<String>) {
        val sorted = urls.distinct().sorted()
        synchronized(this) {
            if (sorted == peers) return
            peers = sorted
            configure(AppSettings.server)
        }
        runCatching { app.reload() }
    }

    /** The online half of a tile service over [packs], or null without a server. */
    fun tilesFor(packs: PackSet, contourVersion: String): OnlineTiles? =
        fetcher?.let { OnlineTiles(packs, it, this, TileService.demDecoder(), contourVersion, answerWithinMs = if (it.server == DirectSources.SERVER) DirectSources.ANSWER_WITHIN_MS else null) } // T42: decoder choice

    fun prefetch(block: () -> Fetch): CompletableFuture<Fetch> = CompletableFuture.supplyAsync(block, prefetchPool)

    fun served(route: String, f: Fetch) {
        val c = routes[route] ?: return
        when (f) {
            is Fetch.Hit -> { c.hits.incrementAndGet(); if (f.cached) c.cached.incrementAndGet() }
            Fetch.Missing -> c.missing.incrementAndGet()
            is Fetch.Unavailable -> { c.unavailable.incrementAndGet(); unavailableServed.incrementAndGet() }
        }
    }

    private fun key(z: Int, x: Int, y: Int) = (z.toLong() shl 58) or (x.toLong() shl 29) or y.toLong()

    fun recordDem(z: Int, x: Int, y: Int, source: String) = synchronized(demSources) { demSources[key(z, x, y)] = source }

    fun demSource(z: Int, x: Int, y: Int): String? = synchronized(demSources) { demSources[key(z, x, y)] }

    /** T254: the ancestor each DEM tile answered from a wider zoom was cut from ([recordWider]), for [OnlineTiles.viewSource]. */
    private val widerAncestors = object : LinkedHashMap<Long, Triple<Int, Int, Int>>(256, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, Triple<Int, Int, Int>>?) = size > 4096
    }

    /** T254: DEM tile z/x/y was answered with [ancestor] cut to it ([WIDER]). */
    fun recordWider(z: Int, x: Int, y: Int, ancestor: Triple<Int, Int, Int>) {
        recordDem(z, x, y, WIDER)
        synchronized(widerAncestors) { widerAncestors[key(z, x, y)] = ancestor }
    }

    /** T254: the ancestor DEM tile z/x/y was last cut from, or null. */
    fun widerAncestor(z: Int, x: Int, y: Int): Triple<Int, Int, Int>? = synchronized(widerAncestors) { widerAncestors[key(z, x, y)] }

    /** T254: tiles answered from a wider zoom per route, and per how many levels up (`GET /online` `wider`). */
    private val widerCounts = java.util.concurrent.ConcurrentHashMap<String, AtomicLong>()

    fun widerServed(route: String, fromZoom: Int) {
        widerCounts.getOrPut(route) { AtomicLong() }.incrementAndGet()
        widerCounts.getOrPut("$route@z$fromZoom") { AtomicLong() }.incrementAndGet()
    }

    private fun widerJson(): Map<String, Any?> = linkedMapOf(
        "served" to widerCounts.toSortedMap().mapValues { it.value.get() },
        "osm" to runCatching { app.tiles.online?.widerOsm?.json() }.getOrNull(),
        "dem" to runCatching { app.tiles.online?.widerDemTiming?.json() }.getOrNull(),
        "pack" to runCatching { app.tiles.packWider.json() }.getOrNull(),
    )

    /** Indicator state: `none` (no server), `online`, `offline` or `unknown` (not checked yet). */
    fun state(): String = fetcher?.state ?: "none"

    /** T387: the probe's passes skipped with no screen and no notified job (`GET /online` `probesSkipped`). */
    val probesSkipped = AtomicLong()

    private fun probeLoop() {
        var next = PROBE_ONLINE_MS
        try {
            // T387 (ADR 0071): no probe unseen (a notified download still has it); a skipped pass looks again in 2 s, a no-op.
            val f = fetcher?.takeIf { io.github.jasondorjeshort.dystopo.app.Foreground.workAllowed.also { ok -> if (!ok) { probesSkipped.incrementAndGet(); next = PROBE_SKIPPED_MS } } }
            if (f != null) {
                val stale = f.lastOkAt == 0L || System.currentTimeMillis() - f.lastOkAt > PROBE_ONLINE_MS
                if (f.state != "online" || stale || info == null) {
                    f.probe()?.let { body -> info = runCatching { MiniJson.parseObject(body.decodeToString()) }.getOrNull() }
                }
                if (f.state != "online") next = PROBE_OFFLINE_MS
                refreshAfterReconnect(f)
                if (f.state == "online" && f.server != DirectSources.SERVER) f.checkVersions() // T74: a changed server is seen without tile traffic
                if (f.state == "online") installAssetsOnce(f) // T41: glyphs and sprites when the device has none; T74: and when the server's changed
            }
        } catch (e: Throwable) {
            Log.w(TAG, "probe failed", e)
        } finally {
            probeThread.schedule(::probeLoop, next, TimeUnit.MILLISECONDS)
        }
    }

    @Volatile private var reloadPending = false

    /**
     * T74: a source's content version changed (seen by `/version` or a tile's header): its old tiles are gone from
     * the cache; reload the style (its tile URLs carry the versions, so MapLibre asks again) once, shortly after,
     * and fetch the style assets again when those changed.
     */
    private fun onVersionChange(f: OnlineFetcher, source: String) {
        Log.i(TAG, "content version of $source changed: ${f.json()["versions"]}")
        if (reloadPending) return
        reloadPending = true
        probeThread.schedule({
            reloadPending = false
            try {
                if (fetcher === f) {
                    versionReloads.incrementAndGet()
                    installAssetsOnce(f)
                    app.showStyle(app.tiles) // T144: posted, not awaited
                }
            } catch (e: Throwable) {
                Log.w(TAG, "reload after a version change failed", e)
            }
        }, 300, TimeUnit.MILLISECONDS)
    }

    @Volatile private var notReadySeen = 0L
    val renderRefreshes = AtomicLong()
    /** T155: reloads after rendering left out because every render waited on failed ([DirectSources.onlyFailuresAwaited]). */
    val renderRefreshesSkipped = AtomicLong()

    /**
     * T80: tiles answered "not ready" (503, [OnlineTiles.answerWithinMs]) are not asked for again by MapLibre until
     * the map moves; once the phone has finished rendering (nothing in flight for a second), reload the style so
     * they load, now from the cache.
     */
    private fun refreshWhenRendered() {
        try {
            if (!isDirect) return
            val online = app.tiles.online ?: return
            val n = online.notReady.get()
            if (n == notReadySeen) return
            if (!direct.readyForRefresh()) return // T88: once the renders that were waited on are done, not every render
            notReadySeen = n
            if (direct.onlyFailuresAwaited()) { // T155: every awaited render failed (a stalled source): no reload, the stall recovery draws them
                renderRefreshesSkipped.incrementAndGet()
                DirectTrace.mark("refresh skipped: every awaited render failed")
                return
            }
            renderRefreshes.incrementAndGet()
            app.showStyle(app.tiles) // T144: posted, not awaited
        } catch (e: Throwable) {
            Log.w(TAG, "refresh after rendering failed", e)
        }
    }

    // ---- T138: vector tiles left empty after a failed fetch ----

    /** Vector tiles answered empty because their fetch failed, fetched again later ([retryStalledOsm]). */
    val stalledOsm = StalledOsmTiles()

    /** Times the map's vector source was replaced to draw recovered tiles ([OsmSourceRefresh]; in the style's tile URL version). */
    val osmSourceRefreshes = AtomicLong()
    @Volatile private var lastOsmRefresh: Map<String, Any?>? = null
    /** T144: recoveries coalesced into one source refresh per settle window; a refresh skipped mid-style-load stays wanted. */
    val osmRefresh = OsmRefreshCoalescer()
    @Volatile private var styleLoadsSeen = -1L
    private val osmRetrying = java.util.concurrent.atomic.AtomicBoolean()

    /** [OnlineTiles.osmTile]: vector tile [path] (`z/x/y.pbf`) was answered empty because its fetch failed. */
    fun osmFailed(path: String) {
        stalledOsm.failed(path, System.currentTimeMillis())
        if (isDirect) DirectTrace.mark("oStall $path")
    }

    /** T155: when the last look of [retryStalled] was (wall clock ms); a style load seen now came after it. */
    @Volatile private var lastStalledLookAt = 0L

    /**
     * T138, every 2 s on the probe thread: a style load since the last look clears [stalledOsm] (MapLibre asked for every
     * tile again); the due tiles are fetched again on the prefetch pool, and once one came back the vector source is
     * replaced ([OsmSourceRefresh]) so the tile is drawn without a style reload. T144: the recoveries are coalesced
     * ([osmRefresh]: one refresh per settle window while they trickle in), and a refresh the map skipped because its style
     * was loading is asked for again. T155: the same for DEM tiles ([stalledDem], [retryStalledDem]); a style load drops
     * only the entries recorded before the previous look, which certainly came before it (the load came between the two
     * looks; T138 dropped every entry up to the look that saw it, so a tile asked for again after the load and failed
     * again was dropped too, and a DEM tile, asked for again within a second of a reload, often was).
     */
    private fun retryStalled() {
        try {
            val now = System.currentTimeMillis()
            val loads = app.map.styleLoads.get()
            if (loads != styleLoadsSeen) {
                if (styleLoadsSeen >= 0) {
                    stalledOsm.styleLoaded(lastStalledLookAt)
                    stalledDem.styleLoaded(lastStalledLookAt)
                }
                styleLoadsSeen = loads
            }
            lastStalledLookAt = now
            // T565b: another copy answers tiles in view now: their source made again at the same address, so only those are drawn again (ServedTiles).
            val (dem, osm) = app.tiles.changedInView()
            if (osm) {
                if (!osmCopiesChanged) osmChangedAt = now - servedTiles.vectorsWaited // T568: ticks that waited in [ServedTiles] do not wait anew
                osmCopiesChanged = true
            }
            // At rest and one refresh at a time, as the elevation's batch; tiles panned to meanwhile are asked for with their new copy.
            if (osmCopiesChanged && osmCopiesRetry.due(now) && VectorRedraw.due(now, osmCopiesAt, app.map.movingInView(), app.tiles.downloadingInView()) && app.map.behindView().refreshDue(android.os.SystemClock.elapsedRealtime(), app.map.fullyLoaded, now - osmChangedAt) && !SeamlessDemRefresh.running && !CoveredOsmRefresh.running) {
                val style = app.tiles.style()
                osmCopiesChanged = false
                osmCopiesAt = now
                CoveredOsmRefresh.start(app, style) {
                    val at = System.currentTimeMillis()
                    if (osmCopiesRetry.ended(it["skipped"], at)) {
                        osmChangedAt = at
                        osmCopiesChanged = true
                    }
                    lastOsmRefresh = it + ("at" to at)
                    synchronized(coveredRefreshes) { coveredRefreshes.addLast(it); if (coveredRefreshes.size > 40) coveredRefreshes.removeFirst() }
                }
            }
            if (dem) BehindRefresh.copiesChanged(now)
            if (osmRefresh.claim(now)) refreshOsmSource()
            if (demRefresh.claim(now)) refreshDemSource()
            val f = fetcher ?: return
            retryStalledDem(f, now)
            val due = stalledOsm.due(now)
            if (due.isEmpty() || !osmRetrying.compareAndSet(false, true)) return
            prefetchPool.execute {
                try {
                    var back = 0
                    for (path in due) {
                        val ok = f.get("osm", path, OnlineFetcher::gunzipIfNeeded) is Fetch.Hit
                        stalledOsm.result(path, ok, System.currentTimeMillis())
                        if (ok) back++
                    }
                    if (back > 0) {
                        if (isDirect) DirectTrace.mark("oBack $back of ${due.size}")
                        osmRefresh.recovered(System.currentTimeMillis(), back)
                    }
                } finally {
                    osmRetrying.set(false)
                }
            }
        } catch (e: Throwable) {
            Log.w(TAG, "retrying stalled vector tiles failed", e)
        }
    }

    /** T602: a refresh of the vector, or the elevation, source is coming or under way that draws what the online path fetched. */
    val osmRefreshComing: Boolean get() = app.tiles.online?.vectorsComing == true || osmRefresh.pending || CoveredOsmRefresh.running
    val demRefreshComing: Boolean get() = BehindRefresh.coming || demRefresh.pending

    /** T602: [io.github.jasondorjeshort.dystopo.app.TileService.lookAgain] of the map's tile service. */
    fun lookAgain() = app.tiles.lookAgain()

    /** T144: the style JSON is made here; the swap is posted to the UI thread, not awaited. A swap skipped mid-style-load is wanted again. */
    private fun refreshOsmSource() {
        osmSourceRefreshes.incrementAndGet() // first: the new style URL carries it, so MapLibre takes it as a new tile set
        val json = app.tiles.style()
        main.post {
            val result = runCatching { app.map.map?.style?.let { OsmSourceRefresh.refresh(it, json) } ?: mapOf("skipped" to "no map") }
                .getOrElse { mapOf("skipped" to "error: ${it.message}") }
            if (result["skipped"] == OsmSourceRefresh.STYLE_LOADING) osmRefresh.skipped()
            lastOsmRefresh = result + ("at" to System.currentTimeMillis())
            if (isDirect) DirectTrace.mark("osmRefresh ${result["layers"] ?: result["skipped"]}")
            Log.i(TAG, "vector source refreshed for recovered tiles: $result")
        }
    }

    // ---- T155: DEM tiles left empty after a failed fetch ----

    /**
     * DEM tiles answered 404 because their fetch failed (the map's own requests, [OnlineTiles.demTile]) or missing from a
     * shade or contour tile made without them ([OnlineTiles] and [DirectSources.contourWindow]): fetched again later
     * ([retryStalledDem]), and the elevation source and its derived sources replaced once they come ([DemSourceRefresh]).
     */
    val stalledDem = StalledOsmTiles()

    /** Times the elevation source was replaced to draw recovered DEM tiles (in the style's DEM, contour and shade URLs, `-d<n>`). */
    val demSourceRefreshes = AtomicLong()
    @Volatile private var lastDemRefresh: Map<String, Any?>? = null
    /** One refresh per settle window; quiet gap 0, since a retry reports its recoveries as one batch ([OsmRefreshCoalescer]). */
    val demRefresh = OsmRefreshCoalescer(quietMs = 0L)
    private val demRetrying = java.util.concurrent.atomic.AtomicBoolean()
    /** Tries of the oldest recorded tile while none was due (direct mode), and when the next may start. */
    val demCanaries = AtomicLong()
    @Volatile private var nextCanaryAt = 0L
    @Volatile private var canaryGapMs = CANARY_MIN_GAP_MS
    /** Source reads that answered after a stall ([DirectSources.onSourcesAnswered]); halo variants deleted with a recovery. */
    val demSourcesAnswered = AtomicLong()
    val demHaloVariantsDropped = AtomicLong()

    /** A DEM tile [path] (`z/x/y.png`) was answered 404, or left out of a derived tile, because its fetch failed. */
    fun demFailed(path: String) {
        if (stalledDem.failed(path, System.currentTimeMillis()) && isDirect) DirectTrace.mark("dStall $path")
    }

    /** [DirectSources.onSourcesAnswered]: a source read answered after a stall; every recorded tile is due now. */
    private fun sourcesAnswered() {
        demSourcesAnswered.incrementAndGet()
        if (stalledDem.wake(System.currentTimeMillis()) == 0) return
        if (isDirect) {
            DirectTrace.mark("dAnswered")
            direct.forgetFailures() // the map's requests in the meantime render again rather than fail from the memo
        }
        fetcher?.retryNow() // and the fetcher's 30 s per-tile failure memo, as for a raised limit
        nextCanaryAt = 0L
        canaryGapMs = CANARY_MIN_GAP_MS
        probeThread.execute(::retryStalled)
    }

    /**
     * The due DEM tiles fetched again, all at once (a DEM render waits on range reads; one after another a dead host's
     * 18 s per tile would add up). In direct mode, while none is due the oldest is tried anyway, one at a time (a canary:
     * at once again after a try that stalled, which paced itself; doubling to [CANARY_MAX_GAP_MS] after one that failed
     * quickly, offline or on a broken file), so a source that answers again is seen within seconds rather than after the
     * backoff; a canary's failure does not move the tile's own schedule. With a server the tiles follow the schedule
     * (the online fetcher's 30 s failure memo).
     */
    private fun retryStalledDem(f: OnlineFetcher, now: Long) {
        if (stalledDem.size == 0 || !demRetrying.compareAndSet(false, true)) return
        val direct = f.server == DirectSources.SERVER
        val due = stalledDem.due(now)
        val canary = due.isEmpty()
        val batch = when {
            !canary -> due
            direct && now >= nextCanaryAt -> listOfNotNull(stalledDem.oldest())
            else -> emptyList()
        }
        if (batch.isEmpty()) {
            demRetrying.set(false)
            return
        }
        if (canary) demCanaries.incrementAndGet()
        runDemBatch(f, batch, canary, emptyList(), now)
    }

    private fun runDemBatch(f: OnlineFetcher, batch: List<String>, canary: Boolean, carried: List<String>, startedAt: Long) {
        val direct = f.server == DirectSources.SERVER
        val jobs = batch.map { path ->
            val get = { path to runCatching { if (direct) this.direct.retryDem(path) else f.get("dem", path) is Fetch.Hit }.getOrDefault(false) }
            if (direct) this.direct.request(rank = DirectSources.BEHIND_RANK, block = get) else CompletableFuture.supplyAsync(get, prefetchPool) // T527: never dropped
        }
        CompletableFuture.allOf(*jobs.toTypedArray()).whenComplete { _, _ ->
            var chained = false
            try {
                val t = System.currentTimeMillis()
                val back = ArrayList(carried)
                for (job in jobs) {
                    val (path, ok) = job.join()
                    if (canary && !ok) continue
                    stalledDem.result(path, ok, t)
                    if (ok) back += path
                }
                if (canary) {
                    // A quick failure while a host's reads stall is the stall breaker's (its probe is the real try): no backoff then.
                    val quick = back.isEmpty() && t - startedAt < DirectSources.RANGE_STALL_MS && this.direct.http.breaker.openHosts().isEmpty()
                    canaryGapMs = if (quick) minOf(canaryGapMs * 2, CANARY_MAX_GAP_MS) else CANARY_MIN_GAP_MS
                    nextCanaryAt = t + canaryGapMs
                }
                if (back.size > carried.size && stalledDem.wake(t) > 0) {
                    // The source answers again: every tile still recorded is fetched now, in this same run, and the
                    // refresh waits for them (one refresh for the view, not one per tile).
                    if (direct) this.direct.forgetFailures()
                    val rest = stalledDem.due(t)
                    if (rest.isNotEmpty()) {
                        chained = true
                        runDemBatch(f, rest, false, back, t)
                        return@whenComplete
                    }
                }
                if (back.isNotEmpty()) demBack(back, t)
            } catch (e: Throwable) {
                Log.w(TAG, "retrying stalled DEM tiles failed", e)
            } finally {
                if (!chained) demRetrying.set(false)
            }
        }
    }

    /** DEM tiles [back] came again at [t]: what remembers them as missing is forgotten, and the elevation source refreshed. */
    private fun demBack(back: List<String>, t: Long) {
        if (isDirect) {
            direct.forgetFailures()
            DirectTrace.mark("dBack ${back.size}")
        }
        app.tiles.online?.forgetMissing()
        fetcher?.retryNow() // the map's next requests for tiles that failed in the meantime are not answered from the fetcher's failure memo
        val names = back.toSet()
        // T242: over the whole index, so once it is whole: not on this thread, which also runs the probe, while it is built.
        val drop = { demHaloVariantsDropped.addAndGet(cache.clearWhere { OnlineTiles.namesHaloTile(it, names) }.toLong()) }
        if (cache.ready) drop() else cache.whenReady("dem-halo-drop") { drop() }
        demRefresh.recovered(t, back.size)
        if (demRefresh.claim(t)) refreshDemSource()
    }

    /** The style JSON is made here; the swap is posted to the UI thread, not awaited. A swap skipped mid-style-load is wanted again. */
    private fun refreshDemSource() {
        demSourceRefreshes.incrementAndGet() // first: the new style URLs carry it, so MapLibre takes them as new tile sets
        val json = app.tiles.style()
        main.post {
            val result = runCatching { app.map.map?.style?.let { DemSourceRefresh.refresh(it, json) } ?: mapOf("skipped" to "no map") }
                .getOrElse { mapOf("skipped" to "error: ${it.message}") }
            if (result["skipped"] == OsmSourceRefresh.STYLE_LOADING) demRefresh.skipped()
            lastDemRefresh = result + ("at" to System.currentTimeMillis())
            if (isDirect) DirectTrace.mark("demRefresh ${result["layers"] ?: result["skipped"]}")
            Log.i(TAG, "elevation source refreshed for recovered DEM tiles: $result")
        }
    }

    private val main by lazy { android.os.Handler(android.os.Looper.getMainLooper()) }

    /** After an offline spell that left tiles blank, reload the style once the server answers again. */
    private fun refreshAfterReconnect(f: OnlineFetcher) {
        if (f.state != "online" || f.generation == refreshedGeneration) return
        refreshedGeneration = f.generation
        val failed = unavailableServed.get()
        if (failed == refreshedAtUnavailable) return
        refreshedAtUnavailable = failed
        refreshes.incrementAndGet()
        Log.i(TAG, "server back (generation ${f.generation}); reloading the style for tiles left blank")
        app.showStyle(app.tiles) // T144: posted, not awaited
    }

    // ---- T41: view changes, online credits, glyphs and sprites ----

    /** Registry ids the server reports for the last online view (`/live/sources`), or null before the first. */
    @Volatile var viewSourceIds: List<String>? = null
        private set
    val viewChanges = AtomicLong()
    val sourceRefreshes = AtomicLong()
    @Volatile private var lastAssets: Map<String, Any?>? = null
    /** T74: the server's asset version the files dir was last brought up to (null: not this session). */
    @Volatile private var assetsVersion: String? = null
    @Volatile private var assetsTried = false

    /** T567: the copies that answer the last view's tiles ([ViewCopies]), what its credit names; null before the first look. */
    @Volatile var viewCopies: ViewCopies? = null
        private set
    @Volatile private var lookAt: OnlineView? = null
    private val lookQueued = java.util.concurrent.atomic.AtomicBoolean()

    /** The copies that answer [box] at [zoom] now, for the credit of a view or a printed sheet. Not on the UI thread. */
    fun copiesIn(box: io.github.jasondorjeshort.dystopo.packs.PackBounds, zoom: Double): ViewCopies =
        ViewCopies.of(app.tiles.held, box, zoom) { z, x, y -> if (fetcher != null && viewSourceIds != null) null else DirectSources.notedProvenance(cache, z, x, y) }

    /**
     * T567: looks at which copies answer the view [cam] (main thread; the work on a worker), with no source set too: every time
     * the camera comes to rest or the map goes idle, so a tile that landed or an area that went is in the credit once it is drawn.
     */
    private fun lookAtCopies(cam: OnlineView) {
        cam.bounds?.let(io.github.jasondorjeshort.dystopo.app.MapViewport::set) // the credit goes by the copies only while their box is the view's
        lookAt = cam
        if (!lookQueued.compareAndSet(false, true)) return
        prefetchPool.execute {
            synchronized(lookQueued) { // one at a time, each at the newest view
                lookQueued.set(false)
                val view = lookAt ?: return@execute
                val next = runCatching { copiesIn(view.bounds ?: return@execute, view.zoom) }.onFailure { Log.w(TAG, "the view's copies", it) }.getOrNull() ?: return@execute
                if (next == viewCopies) return@execute
                viewCopies = next
                main.post { io.github.jasondorjeshort.dystopo.app.about.CreditLine.revision++ }
            }
        }
    }

    /**
     * The camera came to rest (main thread): negative-cached tiles older than a few seconds are tried again
     * ([OnlineFetcher.retryNegative]), and when the view is not all pack, the server is asked which sources
     * it used there (for [credits]).
     */
    fun onViewChanged() {
        val cam = OnlineView.currentOnMain(app) ?: return
        lookAtCopies(cam)
        val f = fetcher ?: return
        viewChanges.incrementAndGet()
        prefetchPool.execute { // T144: the view's source is worked out here, not on the UI thread (the online tiles' records take locks)
            val view = cam.withSource(OnlineView.sourceFor(app, cam))
            f.retryNegative()
            if (view.source != OnlineTiles.PACK) runCatching { refreshSources(f, view) }
        }
    }

    /** T110: when the last idle refresh of the sources was asked (elapsed ms). */
    @Volatile private var idleRefreshAt = 0L
    val idleSourceRefreshes = AtomicLong()

    /**
     * T110: the map went idle (main thread). Right after the camera comes to rest the view's tiles are not made yet, so the
     * sources the server (or the phone's own reader) reports for the view are the previous view's or the defaults, and the
     * credit line kept them until the next move (T106's follow-up: it lagged a view behind). Asked again here, once the
     * view's tiles are in, at most once a second; the line recomposes when the answer changes ([CreditLine]).
     */
    fun onMapIdle() {
        val cam = OnlineView.currentOnMain(app) ?: return
        lookAtCopies(cam)
        val f = fetcher ?: return
        val now = android.os.SystemClock.elapsedRealtime()
        if (now - idleRefreshAt < 1000) return
        idleRefreshAt = now
        prefetchPool.execute { // T144: the source off the UI thread
            val view = cam.withSource(OnlineView.sourceFor(app, cam))
            if (view.source == OnlineTiles.PACK) return@execute
            idleSourceRefreshes.incrementAndGet()
            runCatching { refreshSources(f, view) }
        }
    }

    private fun refreshSources(f: OnlineFetcher, view: OnlineView) {
        val b = view.bounds ?: return
        val z = floor(view.zoom).toInt()
        val dz = (z + 1).coerceIn(OnlineTiles.DEM_MIN_ZOOM, OnlineTiles.DEM_MAX_ZOOM)
        val oz = z.coerceIn(0, OnlineTiles.OSM_MAX_ZOOM)
        val bbox = listOf(b.minLon, b.minLat, b.maxLon, b.maxLat).joinToString(",") { String.format(Locale.ROOT, "%.5f", it) }
        val body = f.probe("live/sources?bbox=$bbox&dz=$dz&oz=$oz") ?: return
        @Suppress("UNCHECKED_CAST")
        val ids = (MiniJson.parseObject(body.decodeToString())["registryIds"] as? List<Any?>)?.mapNotNull { it as? String } ?: return
        // The report names only tiles the server has already served for the box: right after a move it may
        // list the DEM and not yet the map (Kilimanjaro: only copernicus). Fill a missing kind with the defaults.
        val next = withDefaults(ids)
        val changed = next != viewSourceIds
        viewSourceIds = next
        sourceRefreshes.incrementAndGet()
        // T110: the credit line reads these; it recomposed at the camera's rest, before this answer came.
        if (changed) main.post { io.github.jasondorjeshort.dystopo.app.about.CreditLine.revision++ } // T144: posted, not awaited
    }

    /**
     * Credits for what the map shows beside the offline maps, whose own credits stand (T38 left them out of `/attribution`): one
     * entry for elevation and one for map data (OpenStreetMap's, whose licence asks for the name wherever it is drawn), each
     * naming the registry sources the server reported for the last online view (else those noted beside the tiles, else what the
     * live server uses by default). T567: they follow the copies that answer the view ([view], [ViewCopies]), a downloaded area's
     * and its download's still running, offline and with no source set too; before, the fetcher's own hits alone, so none of these
     * was named. Empty where offline maps draw everything. [all], for the About screen: everything the phone may draw anywhere.
     * [sheet]: a printed sheet's copies, whose credit this is, not the view's.
     */
    fun credits(all: Boolean = false, sheet: ViewCopies? = null): List<PackMetadata> {
        val f = fetcher
        fun hits(route: String) = if (f == null) 0 else routes.getValue(route).hits.get()
        return creditsOf(
            Drawn(
                f?.server, if (f == null) null else viewSourceIds, info?.get("osmAttribution") as? String, hits("dem"), hits("osm"), areasKept(),
                browsed = f != null && (!cache.ready || cache.size > cache.pinnedSize),
                sheet ?: viewCopies, sheet?.box ?: io.github.jasondorjeshort.dystopo.app.MapViewport.atRest,
            ),
            all,
        )
    }

    /** A downloaded area with map tiles is on the phone (its record; any thread, the UI's too). */
    private fun areasKept(): Boolean = runCatching { io.github.jasondorjeshort.dystopo.app.areas.Areas.list }.getOrDefault(emptyList())
        .any { it.pack == null && it.opaque == null && !io.github.jasondorjeshort.dystopo.app.areas.Areas.peakNames(it) && !io.github.jasondorjeshort.dystopo.app.areas.RoadsRows.routingOnly(it) }

    /**
     * Once per session, and again whenever the server's `assets` version changes (T74), brings the files dir's glyphs
     * and sprites up to the server's ([installAssets]); reloads the map when anything was written.
     */
    @Synchronized
    private fun installAssetsOnce(f: OnlineFetcher) {
        if (f.server == DirectSources.SERVER) return // T80: the APK brings them (BundledAssets)
        val v = f.version("assets")
        if (assetsTried && (v == null || v == assetsVersion)) return
        assetsTried = true
        val r = installAssets(f.server)
        if (r["failed"].let { it is List<*> && it.isEmpty() }) assetsVersion = (r["version"] as? String) ?: v
        if ((r["installed"] as? Int ?: 0) > 0) app.reload() // the style now points at the files (file:// glyphs, sprite sheet)
    }

    /**
     * Copies the label glyphs ([MapLibreStyle.FONTS] x [Glyphs.RANGES]) and the marker sprite sheet
     * ([Sprites.FILES]) the device lacks from [server] into the files dir, where the style finds them as it
     * finds pushed ones. Called when a pack download finishes (so a downloaded pack comes with them) and once
     * per session when online without them. Returns what happened (`/online` reports it as `assets`).
     */
    fun installAssets(server: String): Map<String, Any?> {
        if (server == DirectSources.SERVER) return linkedMapOf("server" to server, "installed" to 0, "bundled" to true) // T80
        val http = UrlConnectionGet()
        // T74: a server with an asset manifest: every file whose hash differs is fetched again (a changed sprite sheet or glyph range).
        val manifest = runCatching { http.get(server.trimEnd('/') + AssetManifest.ROUTE) }.getOrNull()
            ?.takeIf { it.status == 200 }?.let { runCatching { AssetManifest.parse(it.body.decodeToString()) }.getOrNull() }
        if (manifest != null) return installFromManifest(server, manifest, http, app.filesDir).also { lastAssets = it; Log.i(TAG, "assets from $server: $it") }
        val root = app.filesDir
        var installed = 0
        var present = 0
        val failed = ArrayList<String>()
        fun fetch(url: String, target: File) {
            if (target.isFile && target.length() > 0) { present++; return }
            try {
                val reply = http.get(url)
                if (reply.status != 200 || reply.body.isEmpty()) { failed += "${target.name}: HTTP ${reply.status}"; return }
                target.parentFile?.mkdirs()
                val tmp = File(target.parentFile, target.name + ".tmp")
                tmp.writeBytes(reply.body)
                if (!tmp.renameTo(target)) { tmp.delete(); failed += "${target.name}: rename"; return }
                installed++
            } catch (e: Exception) {
                failed += "${target.name}: ${e.javaClass.simpleName}"
            }
        }
        val base = server.trimEnd('/')
        for (font in MapLibreStyle.FONTS) for (range in Glyphs.RANGES) {
            val enc = URLEncoder.encode(font, "UTF-8").replace("+", "%20")
            fetch("$base/glyphs/$enc/$range.pbf", File(root, "glyphs/$font/$range.pbf"))
        }
        for (file in Sprites.FILES) fetch("$base/$file", File(root, "${SpriteFiles.DIR}/$file"))
        val r = linkedMapOf<String, Any?>("server" to server, "installed" to installed, "present" to present, "failed" to failed.take(8))
        lastAssets = r
        Log.i(TAG, "assets from $server: $r")
        return r
    }

    fun json(view: Map<String, Any?>?): Map<String, Any?> = linkedMapOf(
        "server" to AppSettings.server.ifEmpty { null },
        "state" to state(),
        "view" to view,
        "fetcher" to fetcher?.json(),
        "cache" to cache.json(),
        "served" to routes.mapValues { it.value.json() },
        "contours" to mapOf(
            "made" to contoursMade.get(), "cacheHits" to contourCacheHits.get(), "incompleteNotCached" to contourIncomplete.get(),
            "haloVariantsDropped" to contourHaloVariantsDropped.get(), // T106
        ),
        "shade" to mapOf("made" to shadeMade.get(), "cacheHits" to shadeCacheHits.get(), "incompleteNotCached" to shadeIncomplete.get()), // T74
        "versionReloads" to versionReloads.get(),
        "assetsVersion" to assetsVersion,
        "unavailableServed" to unavailableServed.get(), "probesSkipped" to probesSkipped.get(), // T387
        "wider" to widerJson(), // T254: tiles cut from a wider zoom the phone holds
        "coming" to runCatching { linkedMapOf("elevation" to demRefreshComing, "vector" to osmRefreshComing) }.getOrNull(), // T602: a refresh of the source is on its way
        "behind" to BehindRefresh.json(), // T368: the fetches behind what the phone holds and their batched refreshes
        "stalledOsm" to stalledOsm.json() + osmRefresh.json() + linkedMapOf("sourceRefreshes" to osmSourceRefreshes.get(), "lastSourceRefresh" to lastOsmRefresh, "covered" to synchronized(coveredRefreshes) { coveredRefreshes.toList() }), // T565b; T138; T144: settleMs, refreshes
        "stalledDem" to stalledDem.json() + demRefresh.json() + linkedMapOf( // T155
            "sourceRefreshes" to demSourceRefreshes.get(), "lastSourceRefresh" to lastDemRefresh, "retrying" to demRetrying.get(),
            "canaries" to demCanaries.get(), "canaryGapMs" to canaryGapMs, "sourcesAnswered" to demSourcesAnswered.get(),
            "haloVariantsDropped" to demHaloVariantsDropped.get(),
        ),
        "styleRefreshesAfterReconnect" to refreshes.get(),
        "serverInfo" to info?.let { mapOf("demMinZoom" to it["demMinZoom"], "demMaxZoom" to it["demMaxZoom"], "osmMaxZoom" to it["osmMaxZoom"]) },
        "download" to region.json(),
        "viewChanges" to viewChanges.get(), // T41
        "viewSourceIds" to viewSourceIds,
        "sourceRefreshes" to sourceRefreshes.get(), "idleSourceRefreshes" to idleSourceRefreshes.get(), // T110
        "credits" to credits().map { mapOf("role" to it.role, "provenance" to it.metadata["provenance"]) },
        "assets" to lastAssets,
        "direct" to directJson(), // T80
        "stationPressure" to linkedMapOf("fetches" to stationFetches.get(), "failures" to stationFetchFailures.get(), "bytes" to stationBytes.get()), // T173
    )

    /**
     * T80: the no-server path's record (T135: `direct: true` first); T135: with a server configured only `direct: false` and the heap record
     * ([HeapGuard.json], application-wide: the application's `onTrimMemory` trims whatever the server setting, and
     * `tools/android-check.py` reads its `recentTrims`; finding 2026-10-23-direct-step-live-heap-unread-with-a-server).
     */
    private fun directJson(): Map<String, Any?> =
        if (isDirect) linkedMapOf<String, Any?>("direct" to true) + direct.json() + mapOf("notReadyAnswered" to app.tiles.online?.notReady?.get(), "refreshesAfterRendering" to renderRefreshes.get(), "refreshesAfterRenderingSkipped" to renderRefreshesSkipped.get())
        else linkedMapOf("direct" to false, "memory" to HeapGuard.json())

    companion object {
        const val TAG = "DystopoOnline"
        const val ONLINE = "online"
        const val CACHED = "cached"
        /** T254: [OnlineTiles.viewSource]'s value for a view whose terrain was cut from a wider zoom the phone holds. */
        const val WIDER = "wider"
        const val PROBE_ONLINE_MS = 30_000L
        const val PROBE_OFFLINE_MS = 5_000L
        /** T387: the next look after a pass skipped with no work allowed. */
        const val PROBE_SKIPPED_MS = 2_000L
        /** T155: the gap before the next canary DEM try ([retryStalledDem]): after one that stalled, and the most after quick failures. */
        const val CANARY_MIN_GAP_MS = 2_000L
        const val CANARY_MAX_GAP_MS = 30_000L
        /** T74: the content versions of every source, kept across restarts (outside the tile cache directory). T267: before the move. */
        const val VERSIONS_FILE = "online/versions.json"

        /** T267: the store's directory in `noBackupFilesDir` (its snapshot `tiles.index`, marker `tiles.move` and versions beside it). */
        const val STORE_DIR = "tiles"

        /** T267: the content versions beside the moved store. */
        const val STORE_VERSIONS_FILE = "versions.json"

        /** T267: where the online tile store lives (ADR 0060 W2). */
        fun storeDir(app: android.content.Context): File = File(app.noBackupFilesDir, STORE_DIR)

        /** T267: where it lived before (`cacheDir/online/tiles`). */
        fun oldStoreDir(app: android.content.Context): File = File(app.cacheDir, "online/tiles")

        /**
         * T267: the move of [oldStoreDir] into [storeDir], with the ownership pass on Android. Debug builds: a pending
         * `POST /debug/cache/move?copy=1` makes the rename fail as `EXDEV` would, and its `perFileMs` holds the copy after each
         * file, so the copy and the map drawn meanwhile can be seen (a file in `filesDir`, taken by this launch).
         */
        private fun storeMove(app: DystopoApp): TileStoreMove {
            val forced = if (io.github.jasondorjeshort.dystopo.app.BuildConfig.DEBUG_ENDPOINTS) takeForcedCopy(app) else null
            return TileStoreMove(
                oldStoreDir(app), groups = OsGroupFixer,
                rename = if (forced != null) { _, _ -> throw java.io.IOException("forced by POST /debug/cache/move (as EXDEV)") } else TileStoreMove::atomicRename,
                copyHook = forced?.takeIf { it > 0 }?.let { ms -> { _: Long -> Thread.sleep(ms) } },
            )
        }

        /** T267, debug builds: the file asking the next launch's move to copy ([forceCopyNextMove]). */
        private const val FORCE_COPY_FILE = ".tile-move-copy"

        /** T267, debug builds: the next launch's move copies instead of renaming, holding [perFileMs] after each file (once). */
        fun forceCopyNextMove(app: DystopoApp, on: Boolean, perFileMs: Long) {
            val f = File(app.filesDir, FORCE_COPY_FILE)
            if (on) f.writeText(perFileMs.toString()) else f.delete()
        }

        fun pendingForcedCopy(app: DystopoApp): Long? = File(app.filesDir, FORCE_COPY_FILE).takeIf { it.isFile }?.readText()?.trim()?.toLongOrNull()

        private fun takeForcedCopy(app: DystopoApp): Long? = pendingForcedCopy(app)?.also { File(app.filesDir, FORCE_COPY_FILE).delete() }

        fun sha256(bytes: ByteArray): String =
            java.security.MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it.toInt() and 0xff) }

        /**
         * T74: brings [root] (the files dir) up to [manifest]: a file that is missing or whose SHA-256 differs is
         * downloaded from [server], checked against the manifest's hash and moved into place; nothing else is touched.
         * Paths were checked by [AssetManifest.parse] (only under `glyphs/` and `sprites/`).
         */
        fun installFromManifest(server: String, manifest: AssetManifest.Manifest, http: HttpGet, root: File): Map<String, Any?> {
            var installed = 0
            var present = 0
            val replaced = ArrayList<String>()
            val failed = ArrayList<String>()
            val base = server.trimEnd('/')
            for (e in manifest.files) {
                if (!AssetManifest.safePath(e.path)) { failed += "${e.path}: unsafe path"; continue }
                val target = File(root, e.path)
                val had = target.isFile && target.length() > 0
                if (had && runCatching { sha256(target.readBytes()) }.getOrNull() == e.sha256) { present++; continue }
                try {
                    val reply = http.get(base + e.url)
                    if (reply.status != 200 || reply.body.isEmpty()) { failed += "${e.path}: HTTP ${reply.status}"; continue }
                    if (sha256(reply.body) != e.sha256) { failed += "${e.path}: hash differs from the manifest"; continue }
                    target.parentFile?.mkdirs()
                    val tmp = File(target.parentFile, target.name + ".tmp")
                    tmp.writeBytes(reply.body)
                    try {
                        ReplaceFile.atomicRename(tmp, target)
                    } catch (_: java.io.IOException) { // T593: the file before it stays
                        tmp.delete()
                        failed += "${e.path}: rename"
                        continue
                    }
                    installed++
                    if (had) replaced += e.path
                } catch (ex: Exception) {
                    failed += "${e.path}: ${ex.javaClass.simpleName}"
                }
            }
            return linkedMapOf(
                "server" to server, "manifest" to true, "version" to manifest.version, "files" to manifest.files.size,
                "installed" to installed, "replaced" to replaced.size, "replacedFiles" to replaced.take(8), "present" to present, "failed" to failed.take(8),
            )
        }
        /** What the live server serves by default (`best` DEM, OpenFreeMap base map), until it reports a view's sources. */
        val DEFAULT_ONLINE_IDS = listOf("copernicus", "3dep", "osm", "openfreemap", "openmaptiles")

        private fun isElevation(id: String) = SourceRegistry.builtIn.getValue(id).kind in setOf(SourceKind.DEM, SourceKind.GEOID)

        /**
         * Known registry ids from a server report, with the default ids of a kind (elevation, map data) the
         * report lacks added; [DEFAULT_ONLINE_IDS] when there is no report.
         */
        fun withDefaults(ids: List<String>?): List<String> {
            val known = ids.orEmpty().filter { it in SourceRegistry.builtIn }.distinct()
            val (elevation, map) = known.partition(::isElevation)
            val defaults = DEFAULT_ONLINE_IDS.partition(::isElevation)
            return SourceRegistry.builtIn.ordered(elevation.ifEmpty { defaults.first } + map.ifEmpty { defaults.second })
        }

        /**
         * T567: what [credits] goes by, read once. [server] is the source set ([DirectSources.SERVER]: the phone's own reader; null:
         * none), [reported] the registry ids it named for the last view, [demHits] and [osmHits] the tiles it gave this session;
         * [areas], [browsed]: downloaded areas, and tiles kept from looking at the map online, are on the phone. [seen] is the last
         * look at the copies that answer a view, [at] the box drawn now (null while the camera moves, and before it first rests).
         */
        class Drawn(
            val server: String?, val reported: List<String>?, val osmCredit: String?, val demHits: Long, val osmHits: Long,
            val areas: Boolean, val browsed: Boolean, val seen: ViewCopies?, val at: io.github.jasondorjeshort.dystopo.packs.PackBounds?,
        )

        /**
         * [credits] (pure). By the copies of the view drawn; a tile nothing on the phone answers counts as online's once the session
         * drew any from there. Where the copies of the box drawn are not known, the map being moved or not looked at yet, or for [all]
         * the ground, whatever the phone may draw is named: a credit too many for a moment, never one too few.
         */
        fun creditsOf(now: Drawn, all: Boolean = false): List<PackMetadata> {
            val view = now.seen?.takeIf { it.box == now.at }
            val kept = if (now.areas || now.browsed) 1 else 0
            val server = now.server?.takeIf { it != DirectSources.SERVER } ?: "this phone"
            val osmCredit = now.osmCredit ?: SourceRegistry.builtIn.attributionHtml(DirectSources.OSM_IDS)
            if (all && (now.server == DirectSources.SERVER || now.server == null && kept > 0)) {
                // T80: the About screen credits every source the phone can read on its own, with its licence.
                return creditsFor(server, io.github.jasondorjeshort.dystopo.sources.elevation.BestSource().registryIds + DirectSources.OSM_IDS, 1, 1, osmCredit)
            }
            fun drawn(beside: Boolean?, missing: Boolean?, hits: Long): Long = when {
                all || beside == null -> hits + kept
                beside -> 1
                missing == true -> hits
                else -> 0
            }
            val ids = if (view != null) now.reported ?: view.demIds else now.seen?.let { now.reported.orEmpty() + it.demIds + DEFAULT_ONLINE_IDS } ?: now.reported
            return creditsFor(server, ids, drawn(view?.demBesideMaps, view?.demMissing, now.demHits), drawn(view?.osmBesideMaps, view?.osmMissing, now.osmHits), osmCredit)
        }

        /**
         * The online credits (pure): `online-dem` when DEM tiles were served from the server ([demServed]),
         * `online-osm` when map tiles were ([osmServed]), each naming its kind of [ids] ([withDefaults]).
         */
        fun creditsFor(server: String, ids: List<String>?, demServed: Long, osmServed: Long, osmAttributionHtml: String?): List<PackMetadata> {
            val all = withDefaults(ids)
            val (elevation, map) = all.partition(::isElevation)
            val out = ArrayList<PackMetadata>()
            // T49: the elevation credit carries the registry texts (Copernicus, 3DEP), like a DEM pack's own attribution.
            val demCredit = elevation.mapNotNull { SourceRegistry.builtIn[it]?.attribution }.joinToString(" ")
            if (demServed > 0) out += PackMetadata("online-dem", server, mapOf("name" to "Online elevation", "provenance" to elevation, "attribution" to demCredit))
            if (osmServed > 0) {
                val credit = osmAttributionHtml ?: "&copy; OpenStreetMap contributors"
                out += PackMetadata("online-osm", server, mapOf("name" to "Online map", "provenance" to map, "attribution" to credit))
            }
            return out
        }

        /** T242, debug builds: the file holding the next launch's index walk at its first file ([holdNextIndex]). */
        private const val INDEX_HOLD_FILE = ".cache-index-hold"

        /** T249: minutes between writes of the tile index's snapshot (when it changed). */
        const val SNAPSHOT_EVERY_MIN = 5L

        /** T242, debug builds: holds the next launch's index walk [ms] at its first file (0 forgets it), once, so the window is seen. */
        fun holdNextIndex(app: DystopoApp, ms: Long) {
            val f = File(app.filesDir, INDEX_HOLD_FILE)
            if (ms <= 0) f.delete() else f.writeText(ms.toString())
        }

        fun pendingIndexHoldMs(app: DystopoApp): Long = File(app.filesDir, INDEX_HOLD_FILE).takeIf { it.isFile }?.readText()?.trim()?.toLongOrNull() ?: 0L

        /** The walk's hook in debug builds: at its first file (on its thread) it takes the pending hold and sleeps it. */
        private fun indexHold(app: DystopoApp): (Long) -> Unit = { n ->
            if (n == 1L) runCatching {
                val ms = pendingIndexHoldMs(app)
                if (ms > 0) {
                    File(app.filesDir, INDEX_HOLD_FILE).delete()
                    Thread.sleep(ms)
                }
            }
        }

        /**
         * T266 (ADR 0061): the service is built once, by the launch's `online` stage ([create], from `DystopoApp.onCreate`), and
         * read here from its slot: at once when it is built; off the main thread a bounded wait for it; on the main thread before
         * then a failed check naming the caller in debug builds, a bounded, traced wait in release builds.
         */
        fun get(@Suppress("UNUSED_PARAMETER") app: DystopoApp = DystopoApp.instance): OnlineService =
            slot.value ?: slot.get(io.github.jasondorjeshort.dystopo.app.tracking.Tracking.WAIT_MS) { caller() }

        private val slot by lazy { io.github.jasondorjeshort.dystopo.app.launch.AppLaunch.slot<OnlineService>(io.github.jasondorjeshort.dystopo.launch.Launch.ONLINE) }

        /** The `online` stage's body: the one constructor of the service (T266). */
        fun create(app: DystopoApp): OnlineService = OnlineService(app)

        private fun caller(): String = Throwable().stackTrace.firstOrNull {
            !it.className.startsWith(OnlineService::class.java.name) && !it.className.startsWith("io.github.jasondorjeshort.dystopo.app.launch.")
        }?.let { "${it.className.substringAfterLast('.')}.${it.methodName}(${it.fileName}:${it.lineNumber})" } ?: "unknown"
    }
}
