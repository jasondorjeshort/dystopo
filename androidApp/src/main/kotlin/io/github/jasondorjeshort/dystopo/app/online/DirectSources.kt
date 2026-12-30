package io.github.jasondorjeshort.dystopo.app.online

import android.util.Log
import io.github.jasondorjeshort.dystopo.app.firstrun.CleartextPolicy
import io.github.jasondorjeshort.dystopo.app.options.FastPng
import io.github.jasondorjeshort.dystopo.app.storage.ReplaceFile
import io.github.jasondorjeshort.dystopo.dem.TileWindow
import io.github.jasondorjeshort.dystopo.dem.TileWindows
import io.github.jasondorjeshort.dystopo.geo.TileId
import io.github.jasondorjeshort.dystopo.geo.WebMercator
import io.github.jasondorjeshort.dystopo.pmtiles.MiniJson
import io.github.jasondorjeshort.dystopo.sources.SourceRegistry
import io.github.jasondorjeshort.dystopo.sources.elevation.BestSource
import io.github.jasondorjeshort.dystopo.sources.elevation.DecodedBlocks
import io.github.jasondorjeshort.dystopo.sources.elevation.TiffPool
import io.github.jasondorjeshort.dystopo.sources.elevation.HttpReply as SourceReply
import io.github.jasondorjeshort.dystopo.sources.elevation.OverviewLevels
import io.github.jasondorjeshort.dystopo.sources.elevation.SourceHttp
import io.github.jasondorjeshort.dystopo.sources.elevation.SourceIo
import io.github.jasondorjeshort.dystopo.tiles.ContourTileOptions
import io.github.jasondorjeshort.dystopo.tiles.ContourTilePlan
import io.github.jasondorjeshort.dystopo.tiles.ContourTiles
import io.github.jasondorjeshort.dystopo.app.storage.FileTrees
import java.io.File
import java.io.IOException
import java.net.ConnectException
import java.net.HttpURLConnection
import java.net.NoRouteToHostException
import java.net.UnknownHostException
import java.util.concurrent.Semaphore
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.floor

/** The network is down (no route, no DNS): fail the tile at once instead of retrying ([SourceIo] retries only IOExceptions). */
class SourceOffline(message: String, cause: Throwable?) : RuntimeException(message, cause)

/** T155: a range read refused at once because its host's reads all stall ([StallBreaker]); an I/O failure like the stall itself. */
class SourceStalled(message: String) : IOException(message)

/** The session's download budget for the sources is spent ([DirectSources.sessionCapBytes]). */
class SourceCapReached(message: String) : RuntimeException(message)

/**
 * T80: the phone reads the elevation sources and OpenFreeMap itself when no Dystopo server is set. This is a
 * second target behind the existing [OnlineFetcher] (an [HttpGet] for the pseudo-server [SERVER]), so the disk
 * cache, negative cache, backoff, contour generation and the pack-first resolver of [OnlineTiles] all apply
 * unchanged; a configured server takes precedence ([OnlineService.configure]).
 *
 * - `dem/z/x/y.png`: rendered on the phone with the shared `best` source (Copernicus, 3DEP 10 m and 1 m, the
 *   national 1 m models) exactly as the live server renders it (`LiveTiles.generateBest`: haloed window, one
 *   overview level and blend band per zoom, Terrarium PNG), from [DEM_MIN_ZOOM] (lower zooms span dozens of
 *   Copernicus cells per tile). The COG ranges are cached under `cache/sources/` ([SourceIo.cacheRoot]),
 *   trimmed to [sourceCacheCapBytes].
 * - `osm/z/x/y.pbf`: OpenFreeMap's public planet tiles (template from its TileJSON, cached a day).
 * - `live/info`, `live/sources`: what the fetcher's probe and the credits ask a server.
 *
 * Costs are capped ([PhoneSourceHttp]): at most [MAX_RANGE_REQUESTS] source requests at once, [MAX_TILES_IN_FLIGHT] tiles
 * rendered at once (their own permits, so map tiles never wait behind them), and [sessionCapBytes] downloaded per app session, after which
 * tiles fail with a clear message until the app restarts (a casual pan cannot pull gigabytes). T152: an area download is
 * exempt from that cap ([exempt]); the pinned budget is its limit.
 * T527 (issues #36 to #38): threads are capped too. The map's DEM requests run on [REQUEST_WORKERS] threads and a queue
 * ([request]), the renders queued by a contour tile's window or a synthesis on [RENDER_WORKERS] ([renderAsync]); a render is
 * a leaf that waits on no task, one per tile shared by every asker ([SharedRenders]), and a caller that blocks anyway
 * renders on its own thread ([rendered]). No thread is spent waiting on another task: before, both pools had no bound and
 * every waiter was a thread, and a pan far from any pack started hundreds of them. `GET /online` `direct.pools` ([poolsJson]).
 *
 * T127: the renders at once are also sized from the free Java heap ([HeapGuard.admitNow]), the synthesis pyramid is
 * dropped on a trim ([trimMemory], registered with [HeapGuard]), the decoded blocks take an eighth of the heap
 * ([decodedCapBytes]) and the geoid offset memo 4 MB ([GEOID_MEMO_BYTES]); a cold Mont Blanc z9 view after the device
 * tour ran the 192 MB heap out (finding 2026-10-21-direct-view-out-of-memory-after-a-tour). T138: a trim empties the
 * decoded blocks and the geoid memo in place too ([trimBlocks], [trimGeoidMemo]).
 * T127 (T112's deferred fold-in, ADR 0034): `cache/sources/`'s own trim follows the one cache total ([sourceCacheCapBytes],
 * [budgetTotalBytes] set by `cachebudget/CacheBudget`), so the total, not a fixed 512 MB, is its ceiling.
 * T155: a DEM tile whose render failed on the network (a stalled range read) is answered 404 and recovered by
 * `OnlineService.stalledDem`: renders that just failed fail again at once ([failedRenders]), the recovery renders the tile
 * again past the memos ([retryDem]), a read that answers after a stall wakes it ([onSourcesAnswered]); [demBase] is the
 * debug hook that points the range reads at a dead host.
 *
 * T355, OpenFreeMap's terms (https://openfreemap.org/tos/, read 2026-11-24; ADR 0060's owner paragraph): an offline
 * download is "made with at most 4 parallel requests" and "sent with a unique User-Agent identifying your app", data is
 * not collected "in automated ways" except for offline downloads, and "there are no limits on the number of map views or
 * requests". So every request to the public vector source (its tiles and its TileJSON) passes [ofmGet] and its
 * [OfmLimiter]: a request made inside [download] (an area or box download, a trip's corridor, the prefetch ahead, the
 * phone's own pack build) takes one of [OFM_DOWNLOAD_PARALLEL] permits; any other (the map's own tiles, T341's fetch
 * behind the overview, the stall recovery's retries) is a map view and takes one of [OFM_VIEW_PARALLEL], its own, so a
 * view never waits behind a download nor behind the elevation reads; the stall guard's clock starts once the permit is
 * held. A 429 (or a 503 with `Retry-After`) holds every request to the source until its `Retry-After` has passed
 * ([OfmLimiter.call]). Every source request names the app and its version ([userAgent]). Nothing asks the public source
 * on a timer: the online probe's `live/info` answers from the phone's network state ([info]), and the TileJSON is
 * fetched again only by a tile request once the disk copy is a day old (`NoTimedPublicFetchTest`).
 *
 * T398 (the owner, 2026-11-29: "z14 for both", then "Coarse first, sharpen after"): a download renders the DEM from the
 * sources to z14 ([downloadMaxZoom], [DEFAULT_DOWNLOAD_MAX_ZOOM]: a download's thread, [download]); a map view still renders
 * to z12 ([maxZoom]) and synthesizes deeper tiles from it at once, as before (T404 fetches z13-14 behind a view). A tile
 * synthesized from a coarser zoom carries its source zoom in a private PNG chunk ([markSynthesized], [synthesizedFrom]), so
 * a download finds a view's copy in the cache and renders the tile again ([coarserThanDownload]). The elevation tiles carry
 * a content version, `z12d14` ([demVersion]), answered at `version` as a server's `GET /version` is, so the [OnlineFetcher]
 * keys them `sources/dem@z12d14/...` and the T74/T95 rules migrate what an older build left (ADR 0033): the unversioned
 * tiles and the contours and shading made from them are dropped when the version is first learnt, except an area's, which
 * are served at their own version until its Update; such an area reads older than its source ([unversionedDemOlder]). The
 * credits' `live/sources` reads each tile's provenance kept beside the cache ([provenanceOf]), not only this session's memory.
 *
 * T404 (the owner, 2026-11-29: "Coarse first, sharpen after", then "reduce the 'fast first' zoom even more to make it VERY
 * fast"): a map view renders only its first level at once ([firstZoom], [DEFAULT_FIRST_ZOOM]) and answers deeper tiles with
 * copies of it ([viewTile]); each copy short of [sharpZoom] is sharpened behind, one stage at a time ([viewStages]: the first
 * level, z12, then the tile's own zoom up to z14), and the batch swaps the elevation source in place at the camera's rest with
 * no blank frame (T368's [BehindRefresh], [SeamlessDemRefresh]). The copy's mark is what drives it: a tile served from the
 * cache that is a copy short of z14 is queued again ([noteServed]), and a contour or shade tile traced over one is served but
 * not kept. Only tiles in view are sharpened, a job whose tile has left the view gives up, and the session's data limit stops
 * the sharpening with the copies drawn as they are. The content version stays `z12d14`: rendered tiles at each zoom hold what
 * they held, and a copy is never taken for a rendered tile (a download renders it again, as before).
 */
class DirectSources(private val context: android.content.Context, private val cacheRoot: File, internal val cache: TileCache) : HttpGet {
    val http = PhoneSourceHttp(this)

    /** Mobile data allowed (setting `directOnMobileData`; on by default since T83: nothing in the app is gated on Wi-Fi, the session limit is the brake). */
    @Volatile var onMobileData: Boolean = true

    /** When the session cap ([sessionCapBytes]) or the user's "mobile data off" choice last stopped a request (0: never); the map shows a message. */
    @Volatile var capReachedAt = 0L
    @Volatile var blockedOnMobileAt = 0L

    /** True when the phone's traffic goes over a cellular network (no Wi-Fi or Ethernet in the active network). */
    fun onCellular(): Boolean = runCatching {
        val cm = context.getSystemService(android.content.Context.CONNECTIVITY_SERVICE) as android.net.ConnectivityManager
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_CELLULAR) &&
            !caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI) && !caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_ETHERNET)
    }.getOrDefault(false)

    /** T355: the phone has a network that offers the internet ([info]: the probe asks no source). */
    fun hasNetwork(): Boolean = OnlineUi.hasNetwork(context, orElse = true) // T359: the one rule

    /** Reading is held back now: on mobile data with mobile data turned off by the user (Settings › Sources). */
    fun blockedOnMobile(): Boolean = !onMobileData && onCellular()

    /** The message the map and the card show, or null. */
    fun notice(): String? = when {
        blockedOnMobile() -> MOBILE_DATA_OFF
        http.sessionBytes >= sessionCapBytes -> capMessage()
        else -> null
    }

    /**
     * T152: area downloads running now ([exempt]). While one runs, source reads are neither stopped by the session cap nor
     * counted against it ([PhoneSourceHttp.exemptBytes]): an area download is steered by the pinned budget, which its plan
     * shows before it starts (ADR 0023), and a 300 MB cap would stop any large one at "partial". The reads cannot be told
     * apart by thread (a render's block reads run on the shared source-io pool), so a map pan during a download is not
     * capped either; it is small beside the download.
     */
    private val exemptHolds = java.util.concurrent.atomic.AtomicInteger()

    /** True while an area download runs ([exempt]). */
    val exempting: Boolean get() = exemptHolds.get() > 0

    /** T152: runs [block] (an area download) exempt from the session cap. */
    fun <T> exempt(block: () -> T): T {
        exemptHolds.incrementAndGet()
        try {
            return block()
        } finally {
            exemptHolds.decrementAndGet()
        }
    }

    fun capMessage() = "Online data limit reached for this session (${sessionCapBytes shr 20} MB). Download this area, or raise the limit in " +
        "${io.github.jasondorjeshort.dystopo.app.firstrun.Screens.SETTINGS} › ${io.github.jasondorjeshort.dystopo.app.firstrun.Screens.SOURCES}."

    /** Bytes per app session the sources may download (setting `directSessionMb`). */
    @Volatile var sessionCapBytes: Long = DEFAULT_SESSION_MB * 1024 * 1024
    /**
     * The ceiling of `cache/sources/`'s own trim. T127 (T112's deferred fold-in, ADR 0034): the source data is a kind of the
     * one cache budget, so the ceiling is the budget's total ([budgetTotalBytes], set by `cachebudget/CacheBudget` as it sets
     * the online and contour caps, `AppSettings.setCapsFromBudget`) and the budget evicts within it; [DEFAULT_SOURCE_CACHE_MB]
     * only until the budget has started.
     */
    val sourceCacheCapBytes: Long get() = budgetTotalBytes.takeIf { it > 0 } ?: (DEFAULT_SOURCE_CACHE_MB * 1024 * 1024)

    /**
     * T106: the render slots and their counters ([RenderSlots]: given back however a render ends, an interrupt included).
     * T127: at most as many as the free heap holds ([HeapGuard.admitNow]), each render in the heap record.
     */
    private val slots = RenderSlots(
        MAX_TILES_IN_FLIGHT, COARSE_FIRST_MS, COARSE_GRACE_MS,
        admit = { running, committed, weight -> HeapGuard.admitNow(running, committed, weight) { runningNowSafe() } },
        weightOf = HeapGuard::weightOf,
        onStart = { HeapGuard.renderStarted { rendering.get() } },
        onEnd = { HeapGuard.renderEnded() },
    )

    /** DEM tiles being rendered or waiting to (OnlineService reloads the map once they are done, see [ANSWER_WITHIN_MS]). */
    val rendering: java.util.concurrent.atomic.AtomicInteger get() = slots.rendering
    val lastRenderDoneAt: Long get() = slots.lastDoneAt

    /**
     * T88, coarse first: a view's coarser DEM tiles (below [COARSER_OVERVIEW_BELOW]: MapLibre's fallback tiles and
     * the fallback contour tile's DEM) read a quarter of the bytes of its own tiles and show terrain and contours
     * long before them. On a cold view both used to share the link, so neither came early. A render at the
     * view's zoom waits for the coarse renders in flight (at most [COARSE_FIRST_MS]); at the start of a burst it
     * gives them [COARSE_GRACE_MS] to be asked for (MapLibre asks for them just after the view's own tiles).
     */
    val coarseHeldMs: AtomicLong get() = slots.coarseHeldMs

    /** T88: cache keys of the DEM renders a map request was answered "not ready" (503) for while waiting on them. */
    private val awaited = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    /** T88: a map request for DEM tile z/x/y (or a contour tile's DEM tile) was answered 503 while it rendered. */
    fun awaitedTile(z: Int, x: Int, y: Int) {
        awaited += awaitKeys(z, x, y)
    }

    /**
     * The cache keys a map request for DEM tile z/x/y waits on: deeper tiles are synthesized from their first-level ancestor
     * and the neighbours its edge reaches into; the reload waits for those in view (the rest only feed the tile's outer edge
     * and are done by the time it is asked again).
     */
    fun awaitKeys(z: Int, x: Int, y: Int): List<String> {
        val top = viewFirstZoom // T404: a view's deeper tiles wait on its first level only
        val sources = if (z > top) synthesisSources(TileId(z, x, y), top).filter { it == TileId(top, x shr (z - top), y shr (z - top)) || inView(it) } else listOf(TileId(z, x, y))
        return sources.map { demKey(it.z, it.x, it.y) }
    }

    /**
     * T88: map requests for DEM tiles wait on renders: they run here, not on [OnlineService]'s six prefetch threads,
     * where six requests waiting on renders kept the rest of the view's tiles queued past their 8 s.
     * T527: [REQUEST_WORKERS] threads and a queue (it was a pool without a bound, and a pan far from any pack started
     * hundreds of threads): a request waits its turn, never refused ([request] never throws), and one whose `wanted`
     * says no when its turn comes is dropped ([RequestDropped]). The bound's count: [REQUEST_WORKERS].
     */
    private val requestPool = WorkPool("direct-request", REQUEST_WORKERS)

    /**
     * T527: the cache keys queued and running requests will make or wait on (their [awaitKeys]), counted: a reload for tiles
     * answered 503 waits for these as for the renders in flight ([readyForRefresh]), so a request still in the queue does
     * not let the reload come before its tile (which would answer 503 again and bring another reload).
     */
    private val requestKeys = HashMap<String, Int>()

    /**
     * Runs [block] (a map request for a DEM tile or what waits on one) on the request pool. [wanted] is asked when its turn
     * comes ([viewWants]); no: the future fails with [RequestDropped] and [block] never runs. [keys]: the tiles it waits on
     * ([awaitKeys]), held for [readyForRefresh] until it ends. [rank]: 0 for the map's own tiles, [BEHIND_RANK] for work behind
     * the map (the elevation fetched behind, the stall recovery), taken after every queued map request.
     */
    fun <T> request(wanted: () -> Boolean = { true }, keys: List<String> = emptyList(), rank: Int = 0, block: () -> T): java.util.concurrent.CompletableFuture<T> {
        val f = java.util.concurrent.CompletableFuture<T>()
        requestAsks.enter()
        if (keys.isNotEmpty()) synchronized(requestKeys) { for (k in keys) requestKeys[k] = (requestKeys[k] ?: 0) + 1 }
        fun done() {
            requestAsks.exit()
            if (keys.isNotEmpty()) synchronized(requestKeys) { for (k in keys) requestKeys[k]?.let { if (it <= 1) requestKeys.remove(k) else requestKeys[k] = it - 1 } }
        }
        requestPool.submit(rank, wanted, onDrop = { done(); f.completeExceptionally(RequestDropped()) }) {
            try {
                f.complete(block())
            } catch (e: Throwable) {
                f.completeExceptionally(e)
            } finally {
                done()
            }
        }
        return f
    }

    /** T527: a request dropped when its turn came because the view no longer wants it (answered 503, not counted for a reload). */
    class RequestDropped : RuntimeException("the tile left the view before its turn")

    /**
     * T527: whether the map still wants DEM tile z/x/y, asked for now, when its request's turn comes: yes until the view comes
     * to rest elsewhere ([io.github.jasondorjeshort.dystopo.app.MapViewport] moves only at the camera's rest, so nothing
     * asked for during a pan is dropped while the camera moves), then while the tile is in view or next to it ([nearView]).
     */
    fun viewWants(z: Int, x: Int, y: Int): () -> Boolean {
        val asked = io.github.jasondorjeshort.dystopo.app.MapViewport.current
        val t = TileId(z, x, y)
        return { io.github.jasondorjeshort.dystopo.app.MapViewport.current.let { now -> now == null || now == asked || nearView(t) } }
    }

    /**
     * T527: tile [t] or one of its neighbours at its zoom is in view: the map asks for tiles past the view's edge too, and
     * on the emulator a request dropped by the plain [inView] at a pan's end was asked for again 2 s later.
     */
    private fun nearView(t: TileId): Boolean {
        val n = 1 shl t.z
        return (-1..1).any { dx -> (-1..1).any { dy -> inView(TileId(t.z, (t.x + dx).mod(n), (t.y + dy).coerceIn(0, n - 1))) } }
    }

    /** T527: [request] calls not finished, and [contourWindow] calls, now and at most. */
    internal val requestAsks = Gauge()
    internal val contourWindows = Gauge()

    /** T527: the high-water figures (`GET /online` `direct.pools`). */
    fun poolsJson(): Map<String, Any?> = linkedMapOf(
        "threads" to ProcessThreads.json(), "requests" to requestAsks.json(), "contourWindows" to contourWindows.json(),
        "request" to requestPool.json(), "render" to renderPool.json() + linkedMapOf("inFlight" to renders.size),
        "sharpen" to linkedMapOf("threads" to sharpenPool.poolSize, "peakThreads" to sharpenPool.largestPoolSize, "bound" to SHARPEN_PARALLEL, "queued" to sharpenPool.queue.size),
        "notReady" to DirectTrace.notReadyJson(), "heapPeakBytes" to HeapGuard.peakBytes,
    )

    /**
     * T527: [poolsJson] as the diagnostics file's `direct` section: one line each, whole numbers only (no tile, no place),
     * `threads now=120 peak=372`, `pool name=render threads=10 peakThreads=10 bound=10 ...`, so the owner's phone on the next
     * release says what the emulator cannot.
     */
    fun dumpLines(): List<String> {
        val j = poolsJson()
        fun line(head: String, m: Any?) = head + " " + ((m as? Map<*, *>)?.entries?.joinToString(" ") { "${it.key}=${it.value}" } ?: "-")
        return listOf(line("threads", j["threads"]), line("requests", j["requests"]), line("contourWindows", j["contourWindows"])) +
            listOf("request", "render", "sharpen").map { line("pool name=$it", j[it]) } +
            listOf(line("notReady", j["notReady"]), "heapPeakBytes=${j["heapPeakBytes"]}")
    }

    /**
     * T88: whether the map should reload now to pick up tiles it was told were not ready (OnlineService). Before
     * T88 that waited until every render had finished and the phone had been idle a second, so contour tiles of
     * the view's first renders waited for the slowest fallback tile (6 to 7 s on a cold Rainier view). Now: as
     * soon as every render a 503 was answered for is done (made, failed or given up), or everything is idle.
     */
    fun readyForRefresh(): Boolean {
        val now = System.currentTimeMillis()
        val ready = when {
            rendering.get() == 0 && now - lastRenderDoneAt >= 1_000 -> true
            now - lastRenderDoneAt < REFRESH_SETTLE_MS -> false
            else -> {
                val coming = renders.keys() + synchronized(requestKeys) { requestKeys.keys.toSet() } // T527: queued requests too
                awaited.removeIf { it !in coming }
                awaited.isEmpty()
            }
        }
        if (ready) {
            lastRefreshAt = now
            DirectTrace.mark("refresh") // the caller reloads the style now
        }
        return ready
    }

    /** T155: renders a 503 was answered for that were made, and that failed, since the last [onlyFailuresAwaited]. */
    private val awaitedMade = AtomicLong()
    private val awaitedFailed = AtomicLong()

    /**
     * T155: asked once [readyForRefresh] said yes: true when every render a 503 waited on since the last ask failed and
     * none was made. A reload then only asks for the same tiles again to fail them (against a stalled source the T88
     * reload came every 8 to 10 s, each one blanking the map); the failed tiles are recorded for the stall recovery
     * instead, which refreshes the elevation source once they come. Resets both counts.
     */
    fun onlyFailuresAwaited(): Boolean {
        val made = awaitedMade.getAndSet(0)
        val failed = awaitedFailed.getAndSet(0)
        return made == 0L && failed > 0L
    }

    /** T88: when the last reload for tiles that were not ready was started (wall clock ms). */
    @Volatile var lastRefreshAt = 0L
        private set

    /**
     * T88: whether a "not ready" answer to a request that arrived at [askedAt] should bring another reload. One
     * asked for before the last reload is the old style's: MapLibre asks again with the new one, and that request
     * counts. Counted, those answers (DEM tiles time out a few seconds after a reload) brought a second reload
     * about a second after the first, blanking the map twice.
     */
    fun countsForRefresh(askedAt: Long): Boolean = askedAt >= lastRefreshAt

    val demRendered = AtomicLong()
    /** T88: per-stage sums over every render: waiting for a render permit, `best` fetching (reads, decodes, resampling, geoid, compositing), encoding. */
    val renderWaitMs = AtomicLong()
    val renderFetchMs = AtomicLong()
    val renderEncodeMs = AtomicLong()
    /** T88: contour tiles' time waiting for their DEM tiles ([contourWindow]). */
    val contourDemWaitMs = AtomicLong()
    val demMs = AtomicLong()
    val demMaxMs = AtomicLong()
    val osmFetched = AtomicLong()
    val osmBytes = AtomicLong()
    val failures = AtomicLong()
    @Volatile var lastError: String? = null
        private set
    @Volatile private var lastOkAt = 0L
    @Volatile private var bytesAtLastTrim = 0L
    @Volatile var trims = 0
        private set

    /** Registry ids per recently rendered DEM tile, for `live/sources` (the view's credits) and pack metadata. */
    private val provenance = object : LinkedHashMap<String, List<String>>(512, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<String>>?) = size > 8192
    }

    init {
        live = this // T527: the diagnostics file's `direct` section reads this one, never starts one
        SourceIo.cacheRoot = File(cacheRoot, "sources").path
        SourceIo.http = http
        // Neighbouring tiles share COG blocks: keep files open and their decoded blocks under a heap-sized cap.
        SourceIo.tiffPool = TiffPool(TIFF_POOL)
        val cap = decodedCapBytes(Runtime.getRuntime().maxMemory())
        HeapGuard.cacheBytes = cap // T127
        SourceIo.decodedBlocks = DecodedBlocks(cap)
        // T127: the per-window geoid offsets are kept for windows rendered again, which the online cache makes rare here;
        // the server's 32 MB memo held 31 MB of the phone's heap after a tour (a heap dump).
        io.github.jasondorjeshort.dystopo.sources.elevation.Geoids.offsetCacheBytes = GEOID_MEMO_BYTES
        HeapGuard.register("directSources", ::trimMemory) // T127
        HeapGuard.register("decodedBlocks", ::trimBlocks) // T138
        HeapGuard.register("geoidMemo", ::trimGeoidMemo) // T138
        // T88: every cold range read on the timeline (file name, bytes, ms).
        io.github.jasondorjeshort.dystopo.sources.elevation.SourceTiming.onRead = { url, bytes, nanos -> DirectTrace.mark("read ${url.substringAfterLast('/')} ${bytes shr 10} KB ${nanos / 1_000_000} ms") }
        Thread({ trimSourceCache() }, "direct-trim").apply { isDaemon = true; priority = Thread.MIN_PRIORITY }.start()
    }

    override fun get(url: String): HttpReply {
        require(url.startsWith("$SERVER/")) { "not a direct-source URL: $url" }
        val path = url.removePrefix("$SERVER/")
        if (path == "version") return version() // T398: answered here; not a source's answer, so not [lastOkAt]
        return try {
            when {
                path.startsWith("dem/") -> dem(path.removePrefix("dem/"))
                path.startsWith("osm/") -> osm(path.removePrefix("osm/"))
                path == "live/info" -> info()
                path.startsWith("live/sources") -> sources(path)
                else -> HttpReply(404, ByteArray(0)) // glyphs and sprites are bundled in the APK (BundledAssets)
            }.also { if (it.status in 200..299) lastOkAt = System.currentTimeMillis() }
        } catch (e: SourceOffline) {
            note(e)
            throw ConnectFailed(e.message ?: "offline", e)
        } catch (e: ConnectFailed) {
            note(e)
            throw e
        } catch (e: IOException) {
            note(e)
            throw e
        } catch (e: RuntimeException) {
            // A reader failed on this tile (cap reached, a garbled answer from a source): this tile only.
            note(e)
            throw IOException("${e.javaClass.simpleName}: ${e.message}", e)
        }
    }

    private fun note(e: Throwable) {
        failures.incrementAndGet()
        lastError = "${e.javaClass.simpleName}: ${e.message}"
    }

    // ---- DEM ----

    private fun parseTile(path: String, ext: String): TileId? {
        val parts = path.removeSuffix(ext).split('/')
        if (parts.size != 3) return null
        val (z, x, y) = parts.map { it.toIntOrNull() ?: return null }
        val n = 1 shl z.coerceIn(0, 30)
        return if (z in 0..22 && x in 0 until n && y in 0 until n) TileId(z, x, y) else null
    }

    /**
     * Deepest DEM zoom rendered from the sources (debug setting `directMaxZoom`, default [DEFAULT_MAX_ZOOM]); deeper
     * tiles are synthesized from it ([synthesize]), as a pack's deeper tiles are from its last level.
     */
    @Volatile var maxZoom: Int = DEFAULT_MAX_ZOOM
        set(value) {
            field = value.coerceIn(DEM_MIN_ZOOM, OnlineTiles.DEM_MAX_ZOOM)
            dropPyramid()
        }

    /**
     * T398: the deepest DEM zoom a download renders from the sources ([download]: an area, a box, a trip's corridor, the
     * phone's pack build); deeper tiles are synthesized from it. At least [maxZoom].
     */
    @Volatile var downloadMaxZoom: Int = DEFAULT_DOWNLOAD_MAX_ZOOM
        set(value) {
            field = value.coerceIn(DEM_MIN_ZOOM, OnlineTiles.DEM_MAX_ZOOM)
            dropPyramid()
        }

    /**
     * T398: whether a download's answer [got] for tile [path] (`z/x/y.png`) of [route] is a map view's copy of a coarser zoom
     * ([coarserThanDownload]); then it is removed from the cache under every source's key and the caller fetches it again,
     * which renders it to [downloadMaxZoom].
     */
    fun dropCoarseCopy(fetcher: OnlineFetcher, route: String, path: String, got: Fetch): Boolean {
        if (route != "dem" || got !is Fetch.Hit || !got.cached) return false
        val z = path.substringBefore('/').toIntOrNull() ?: return false
        if (!coarserThanDownload(z, got.bytes, maxOf(maxZoom, downloadMaxZoom))) return false
        for (s in fetcher.sourceList) cache.remove("${s.prefix(route)}/$path")
        coarseCopiesReplaced.incrementAndGet()
        return true
    }

    /** T398: the view's coarse copies [dropCoarseCopy] replaced for downloads. */
    val coarseCopiesReplaced = AtomicLong()

    /** T398: the deepest zoom rendered from the sources on this thread: [downloadMaxZoom] in a download, else [maxZoom]. */
    private fun renderTop(): Int = if (isDownload) maxOf(maxZoom, downloadMaxZoom) else maxZoom

    /**
     * T398: the content version of the DEM tiles rendered here ([demVersionFor] of [maxZoom] and [downloadMaxZoom]): what a
     * view's and a download's tiles past a zoom hold changes with them, so a tile kept from other depths (an older build's,
     * which copied z12 into an area's z13-15 rows) is not read as this one's. Answered at `version` ([version]); the fetcher
     * keys the tiles with it.
     */
    val demVersion: String get() = demVersionFor(maxZoom, downloadMaxZoom)

    /** T398: the cache key of DEM tile z/x/y at [demVersion], where the [OnlineFetcher] keeps it (`sources/dem@z12d14/z/x/y.png`). */
    fun demKey(z: Int, x: Int, y: Int): String = "$KEY/dem@$demVersion/$z/$x/$y.png"

    /** T572a: where the elevation tiles rendered here are read from, in blocks or loose: every read of one ([demKey]) is by [held]; [cache] takes and drops the loose ones. */
    @Volatile internal var held: HeldReader = LooseTiles(cache) { SchemaMarks.None }

    /**
     * T398: `version`, as a server's `GET /version`: `{"dem": "z12d14"}`. No network is a [ConnectFailed], as [info] says it,
     * so a check while offline does not mark the phone's readers reachable; nothing is fetched.
     */
    private fun version(): HttpReply {
        if (!hasNetwork()) throw ConnectFailed("no network")
        return HttpReply(200, MiniJson.encode(mapOf("dem" to demVersion)).encodeToByteArray())
    }

    val demSynthesized = AtomicLong()
    private val renderedByZoom = java.util.TreeMap<Int, Int>()

    /**
     * T527: the renders, one per tile, shared by every asker ([SharedRenders]); before, a map of `Lazy` whose every waiter
     * was a thread. A render is a leaf: it waits on no task. The pool's [RENDER_WORKERS] run the renders queued by
     * [renderAsync] (a contour tile's window, a synthesis's sources); [rendered] renders on the caller's thread.
     */
    private val renderPool = WorkPool("direct-render", RENDER_WORKERS)
    private val renders = SharedRenders<ByteArray>(renderPool, kept = ::keptRender) { key -> StaleRender(key) }

    /** T554: the tile a render finished just before kept, for a job claimed after it; counted as made for a 503's reload, as [renderJob] does. */
    private fun keptRender(key: String): ByteArray? =
        if (!held.hasKey(key)) null else cachedRender(key)?.also { if (key in awaited) awaitedMade.incrementAndGet() }

    private fun dem(path: String): HttpReply {
        val t = parseTile(path, ".png") ?: return HttpReply(404, ByteArray(0))
        if (t.z < DEM_MIN_ZOOM || t.z > OnlineTiles.DEM_MAX_ZOOM) return HttpReply(404, ByteArray(0))
        val png = demFor(t)
        maybeTrim()
        return HttpReply(200, png)
    }

    /** DEM tile [t] as this thread asks for it: a download's to [downloadMaxZoom] (T398), a view's coarse first ([viewTile], T404). */
    private fun demFor(t: TileId): ByteArray {
        if (!isDownload) return viewTile(t)
        val top = renderTop() // T398: a download renders deeper than a view
        return if (t.z > top) synthesize(t, top) else rendered(t)
    }

    // ---- T404: a view draws coarse first and sharpens behind ----

    /**
     * T404 (the owner, 2026-11-29: "Coarse first, sharpen after", then "reduce the 'fast first' zoom even more to make it
     * VERY fast"): the deepest zoom a map view renders from the sources before it answers (debug: `POST /firstrun/direct?
     * firstZoom=`); deeper tiles are copies of it at once, then sharpened behind through [maxZoom] to [sharpZoom]
     * ([viewStages]). At most [maxZoom].
     */
    @Volatile var firstZoom: Int = DEFAULT_FIRST_ZOOM
        set(value) {
            field = value.coerceIn(DEM_MIN_ZOOM, OnlineTiles.DEM_MAX_ZOOM)
            dropPyramid()
        }

    /** T404: whether a view's copies are sharpened behind (debug: `POST /firstrun/direct?sharpen=0`, for the measurements). */
    @Volatile var sharpenOn: Boolean = true

    /** T404: the zoom a view's first level is drawn at: [firstZoom], at most [maxZoom]. */
    val viewFirstZoom: Int get() = minOf(firstZoom, maxZoom)

    /** T404: the deepest zoom a view sharpens to: a download's ([downloadMaxZoom]), so a view's sharp tiles are a download's. */
    val sharpZoom: Int get() = maxOf(maxZoom, downloadMaxZoom)

    /**
     * T404: a view's DEM tile [t]: rendered at once at or above [viewFirstZoom]; deeper, synthesized from the deepest stage
     * ([viewStages]) whose tiles are all on the phone now ([readyStage]: the first level, rendered at once if need be), and
     * sharpened behind to the next stage when that is short of [sharpZoom] ([queueSharpen]). [keep]: the copy is put in the
     * cache here (the map's own requests are kept by the fetcher).
     */
    private fun viewTile(t: TileId, keep: Boolean = false): ByteArray {
        if (t.z <= viewFirstZoom) return rendered(t)
        return viewTileAt(t, readyStage(t), keep)
    }

    /** [viewTile] from stage [k] ([readyStage]). */
    private fun viewTileAt(t: TileId, k: Int, keep: Boolean): ByteArray {
        val png = if (k >= t.z) rendered(t) else synthesize(t, k)
        if (keep && k < t.z) cache.put(demKey(t.z, t.x, t.y), png)
        if (k < minOf(t.z, sharpZoom)) queueSharpen(t, k)
        return png
    }

    /** T404: the deepest of [t]'s stages whose synthesis sources are all rendered tiles on the phone; the first level otherwise. */
    private fun readyStage(t: TileId): Int {
        val stages = viewStages(t.z, viewFirstZoom, maxZoom, sharpZoom)
        for (k in stages.asReversed()) {
            if (k == stages.first()) return k
            if ((if (k >= t.z) listOf(t) else synthesisSources(t, k)).all(::isRendered)) return k
        }
        return stages.first()
    }

    /** T404: cache keys known to hold a tile rendered from the sources (not a copy), so [readyStage] reads no file for them. */
    private val renderedKeys = object : LinkedHashMap<String, Boolean>(1024, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Boolean>?) = size > 8192
    }

    private fun noteRendered(key: String) = synchronized(renderedKeys) { renderedKeys[key] = true }

    /** T404: true when the cache holds tile [t] rendered from the sources (not a view's copy of a coarser zoom). */
    private fun isRendered(t: TileId): Boolean {
        val key = demKey(t.z, t.x, t.y)
        if (synchronized(renderedKeys) { renderedKeys[key] } == true) return true
        val png = held.readKey(key) ?: return false
        if (synthesizedFrom(png) != null) return false
        noteRendered(key)
        return true
    }

    /**
     * T404: a view's DEM tile [png] the map, a contour or a shade tile was answered with (from the cache too): true when it is
     * a copy short of [sharpZoom] there; it is then sharpened behind ([queueSharpen]), and a tile made from it is not kept.
     */
    fun noteServed(z: Int, x: Int, y: Int, png: ByteArray): Boolean {
        val from = synthesizedFrom(png) ?: return false
        if (from >= minOf(z, sharpZoom)) return false
        queueSharpen(TileId(z, x, y), from)
        return true
    }

    /** T404: view tiles whose next stage is being fetched behind, by cache key. */
    private val sharpening = java.util.concurrent.ConcurrentHashMap<String, Int>()

    /** T404: the sharpening's counters (`GET /firstrun/direct` `sharpen`). */
    val sharpenQueued = AtomicLong()
    val sharpenLanded = AtomicLong()
    val sharpenLeftView = AtomicLong()
    val sharpenCapStopped = AtomicLong()
    val sharpenFailed = AtomicLong()
    private val sharpenByStage = java.util.TreeMap<Int, Int>()
    @Volatile var sharpenLastLandedAt = 0L
        private set

    private val sharpenPool = java.util.concurrent.ThreadPoolExecutor(
        SHARPEN_PARALLEL, SHARPEN_PARALLEL, 30, java.util.concurrent.TimeUnit.SECONDS, java.util.concurrent.LinkedBlockingQueue(),
    ) { r -> Thread(r, "direct-sharpen").apply { isDaemon = true; priority = Thread.NORM_PRIORITY - 1 } }.apply { allowCoreThreadTimeOut(true) }

    /** T404: the session's data limit is reached (a view's fetches stop; an area download is exempt, [exempt]). */
    private fun capReached(): Boolean = !exempting && http.sessionBytes >= sessionCapBytes

    /**
     * T404: fetches the next stage of view tile [t] (now a copy of zoom [from]) behind: the tiles of that stage it is
     * synthesized from (the tile itself at its own zoom), rendered from the sources and kept like any view's tiles. Once they
     * are in, [t]'s copy leaves the cache and the batch joins [BehindRefresh.dem], whose refresh at the camera's rest swaps the
     * elevation source in place with no blank frame ([SeamlessDemRefresh]); the map asks again and gets the sharper tile,
     * which queues the stage after. Only a tile in view is queued, a job whose tile left the view gives up (`leftView`), and
     * the session's data limit stops it (`capStopped`): the copies drawn stay as they are.
     */
    private fun queueSharpen(t: TileId, from: Int) {
        if (!sharpenOn || isDownload) return
        val next = nextStage(t.z, from, viewFirstZoom, maxZoom, sharpZoom) ?: return
        if (!inView(t)) return
        val key = demKey(t.z, t.x, t.y)
        if (sharpening.putIfAbsent(key, next) != null) return
        if (capReached()) { // nothing is queued past the limit (the jobs that meet it count in capStopped)
            sharpening.remove(key)
            return
        }
        sharpenQueued.incrementAndGet()
        BehindRefresh.dem.started()
        try {
            sharpenPool.execute { sharpenOne(t, key, next) }
        } catch (e: java.util.concurrent.RejectedExecutionException) {
            sharpening.remove(key)
            BehindRefresh.dem.failed()
        }
    }

    private fun sharpenOne(t: TileId, key: String, next: Int) {
        var landed = false
        try {
            awaitFirstDrawn()
            if (!inView(t)) {
                sharpenLeftView.incrementAndGet()
                return
            }
            if (capReached()) {
                sharpenCapStopped.incrementAndGet()
                return
            }
            val wanted = { inView(t) }
            val sources = if (next >= t.z) listOf(t) else synthesisSources(t, next)
            for (s in sources.sortedBy { if (inView(it)) 0 else 1 }) rendered(s, wanted)
            // The copy below [next] gives way: the map's next ask synthesizes from [next] (or finds the tile itself, rendered).
            held.readKey(key)?.let { png -> synthesizedFrom(png)?.let { if (it < next) cache.remove(key) } }
            synchronized(sharpenByStage) { sharpenByStage[next] = (sharpenByStage[next] ?: 0) + 1 }
            sharpenLanded.incrementAndGet()
            sharpenLastLandedAt = System.currentTimeMillis()
            DirectTrace.mark("sharp ${t.z}/${t.x}/${t.y} z$next")
            landed = true
        } catch (e: StaleRender) {
            sharpenLeftView.incrementAndGet()
        } catch (e: SourceCapReached) {
            sharpenCapStopped.incrementAndGet()
        } catch (e: Exception) {
            sharpenFailed.incrementAndGet()
        } finally {
            sharpening.remove(key)
            if (landed) BehindRefresh.dem.landed(System.currentTimeMillis(), 0) else BehindRefresh.dem.failed()
            BehindRefresh.poke()
        }
    }

    /**
     * T404: a sharpening render waits until the map has drawn the view's first level (fully loaded), at most
     * [SHARPEN_WAIT_MS]: started with it, the sharper renders took the link and the render slots from the first level's.
     */
    private fun awaitFirstDrawn() {
        val until = System.currentTimeMillis() + SHARPEN_WAIT_MS
        while (System.currentTimeMillis() < until) {
            val loaded = runCatching { io.github.jasondorjeshort.dystopo.app.DystopoApp.instance.map.fullyLoaded }.getOrDefault(true)
            if (loaded) return
            Thread.sleep(100)
        }
    }

    /** T404: the sharpening's record for `GET /firstrun/direct`. */
    fun sharpenJson(): Map<String, Any?> = linkedMapOf(
        "on" to sharpenOn, "firstZoom" to viewFirstZoom, "midZoom" to maxZoom, "sharpZoom" to sharpZoom,
        "queued" to sharpenQueued.get(), "inFlight" to sharpening.size, "landed" to sharpenLanded.get(), "leftView" to sharpenLeftView.get(),
        "capStopped" to sharpenCapStopped.get(), "failed" to sharpenFailed.get(),
        "landedByStage" to synchronized(sharpenByStage) { sharpenByStage.mapKeys { "z${it.key}" } }, "lastLandedAt" to sharpenLastLandedAt,
    )
    // end T404

    /** T85: a render a contour tile asked for, given up when it got its turn because the view had moved on ([contourWindow]). */
    private class StaleRender(key: String) : RuntimeException("DEM ${key.substringAfter('@').substringAfter('/').removeSuffix(".png")} is not needed for the view any more")

    /** The cached rendered tile of [key] (never a view's copy), or null. */
    private fun cachedRender(key: String): ByteArray? {
        // T398: a download takes a cached tile unless it is a view's copy from a coarser zoom (then it renders it). T404: a
        // view's too: this is the tile at its own zoom, never a copy.
        val png = held.readKey(key) ?: return null
        if (synthesizedFrom(png) != null) return null
        noteRendered(key)
        return png
    }

    /** T155: a render that just failed on the network fails again at once (the stall recovery forgets it first); else null. */
    private fun recentFailure(t: TileId, key: String): IOException? =
        if (failedRenders.isBlocked(key, System.currentTimeMillis())) IOException("DEM ${t.z}/${t.x}/${t.y} failed less than ${failedRenders.ttlMs / 1000} s ago; fetched again by the stall recovery") else null

    /**
     * Tile [t] (at most [maxZoom]): from the online cache, where the fetcher keeps what this returned, else rendered once,
     * on this thread when nobody renders it yet (T527: [SharedRenders.await]), else waited for.
     * [wanted] (T85, contour tiles only): checked again when the render gets its permit; false gives the render up
     * ([StaleRender]). A request without it (the map's own tile) that joined such a render renders the tile itself.
     */
    private fun rendered(t: TileId, wanted: (() -> Boolean)? = null): ByteArray {
        val key = demKey(t.z, t.x, t.y)
        cachedRender(key)?.let { return it }
        recentFailure(t, key)?.let { throw it }
        while (true) {
            try {
                return renders.await(key, wanted, renderJob(t, key))
            } catch (e: StaleRender) {
                if (wanted != null) throw e
            }
        }
    }

    /**
     * T527: tile [t] queued on the render pool ([renders]) unless it is cached, failed just now, or queued or running already;
     * its future. [wanted]: as [rendered]'s, asked again when a worker takes it and at its permit. Coarse tiles are taken
     * first, then tiles in view (T88's order).
     */
    private fun renderAsync(t: TileId, wanted: (() -> Boolean)?): java.util.concurrent.CompletableFuture<ByteArray> {
        val key = demKey(t.z, t.x, t.y)
        cachedRender(key)?.let { return java.util.concurrent.CompletableFuture.completedFuture(it) }
        recentFailure(t, key)?.let { return java.util.concurrent.CompletableFuture<ByteArray>().apply { completeExceptionally(it) } }
        val rank = if (t.z < COARSER_OVERVIEW_BELOW) 0 else if (inView(t)) 1 else 2
        return renders.submit(key, rank, wanted, renderJob(t, key))
    }

    /**
     * T527: one render of [t] as a job of [renders]: rendered, kept and counted once, whoever asked. A job run by a pool
     * worker renders as the download that queued it ([download]); the rest of the per-thread state (the source priority) is
     * set inside [renderAndRecord] itself.
     */
    private fun renderJob(t: TileId, key: String): (SharedRenders<ByteArray>.Job) -> ByteArray {
        val dl = isDownload
        return { job ->
            try {
                val png = if (dl && !isDownload) download { renderAndRecord(t, job::wanted) } else renderAndRecord(t, job::wanted)
                cache.put(key, png)
                noteRendered(key)
                if (key in awaited) awaitedMade.incrementAndGet()
                png
            } catch (e: IOException) {
                failedRenders.failed(key, System.currentTimeMillis())
                // T155: a render a map request was answered 503 for failed: MapLibre will not ask for that tile again, so
                // the stall recovery records it, and a reload only for failures is skipped ([onlyFailuresAwaited]).
                if (awaited.remove(key)) {
                    awaitedFailed.incrementAndGet()
                    OnlineService.get().demFailed("${t.z}/${t.x}/${t.y}.png")
                }
                throw e
            }
        }
    }

    /** T155: DEM renders that failed on the network, failed again at once for a while ([FailedRenders]). */
    val failedRenders = FailedRenders()

    /**
     * T155: renders DEM tile [path] (`z/x/y.png`) again for the stall recovery, past the failure memos (this one's and
     * the online fetcher's), and puts it where the fetcher looks first (the online cache under this source's key), so
     * the map's next request is answered from there. True when it came.
     */
    fun retryDem(path: String): Boolean {
        val t = parseTile(path, ".png") ?: return false
        if (t.z < DEM_MIN_ZOOM || t.z > OnlineTiles.DEM_MAX_ZOOM) return false
        val key = demKey(t.z, t.x, t.y)
        val top = if (isDownload) renderTop() else viewFirstZoom // T404: a view's tile comes from its first level at once
        val sources = if (t.z > top) synthesisSources(t, top) else listOf(t)
        for (s in sources) failedRenders.forget(demKey(s.z, s.x, s.y))
        return try {
            val png = demFor(t)
            if (!held.hasKey(key)) cache.put(key, png) // a synthesized tile is kept by the fetcher, not by [synthesize]
            lastOkAt = System.currentTimeMillis()
            true
        } catch (e: Exception) {
            note(e)
            false
        }
    }

    /** T155: DEM tiles came back after a stall: the failure memo is emptied and the synthesis pyramid (which may remember them as missing) dropped. */
    fun forgetFailures(): Int {
        dropPyramid()
        return failedRenders.clear()
    }

    /**
     * T155, debug builds only (`POST /firstrun/direct/dem-base?url=`): the scheme and host every source range read goes to
     * instead of its own (Copernicus, 3DEP, the national models, the geoid grids; the path is kept), so a test points the
     * DEM renders at a host that accepts and never answers, then restores it with `default`. Not kept across a restart. The
     * range cache on disk is keyed on the source's own file, so what was read before the stall is still read from disk.
     */
    @Volatile var demBase: String? = null

    /**
     * T155: called (on the reading thread) when a source range read answers after one stalled: the stall recovery makes
     * every recorded DEM tile due at once instead of waiting out its backoff.
     */
    @Volatile var onSourcesAnswered: (() -> Unit)? = null

    private fun renderAndRecord(t: TileId, wanted: (() -> Boolean)? = null): ByteArray {
        // Renders take their own permits, so OpenFreeMap tiles never queue behind them (the map does not
        // count as loaded before it has them).
        val coarse = t.z < COARSER_OVERVIEW_BELOW
        DirectTrace.mark("dem? ${t.z}/${t.x}/${t.y}")
        var started = 0L
        // T106: the coarse hold and the permit are inside [RenderSlots.run], so an interrupt there leaks no counter.
        val (png, ids) = slots.run(coarse) { waited ->
            started = System.nanoTime()
            renderWaitMs.addAndGet(waited / 1_000_000)
            if (wanted != null && !wanted()) {
                contourStale.incrementAndGet()
                throw StaleRender(demKey(t.z, t.x, t.y))
            }
            DirectTrace.mark("dem> ${t.z}/${t.x}/${t.y}")
            // T88: block reads of the coarse tiles first, then the view's own, then out-of-view ones (synthesis edges).
            SourceIo.withPriority(if (coarse) 1 else if (inView(t)) 0 else -1) { renderDem(t) }
        }
        val ms = (System.nanoTime() - started) / 1_000_000
        demRendered.incrementAndGet()
        synchronized(renderedByZoom) { renderedByZoom[t.z] = (renderedByZoom[t.z] ?: 0) + 1 }
        demMs.addAndGet(ms)
        demMaxMs.accumulateAndGet(ms, ::maxOf)
        recordProvenance(t, ids)
        DirectTrace.mark("dem. ${t.z}/${t.x}/${t.y} $ms ms")
        if (io.github.jasondorjeshort.dystopo.app.BuildConfig.DEBUG) Log.d(TAG, "rendered ${t.z}/${t.x}/${t.y} in $ms ms on ${Thread.currentThread().name}") // T106: no tile coordinates in a release build's logcat
        return png
    }

    private fun recordProvenance(t: TileId, ids: List<String>) {
        val key = "${t.z}/${t.x}/${t.y}"
        synchronized(provenance) { provenance[key] = ids }
        runCatching { cache.put("$PROVENANCE_PREFIX/$key.txt", ids.joinToString(",").encodeToByteArray()) }
    }

    /** The synthesis pyramids by their deepest zoom (T398: a view's [maxZoom], a download's [downloadMaxZoom]). */
    private val pyramids = java.util.concurrent.ConcurrentHashMap<Int, io.github.jasondorjeshort.dystopo.tiles.DemPyramid>()
    private val failure = ThreadLocal<Exception?>()

    private fun dropPyramid() {
        pyramids.clear()
    }

    private fun pyramid(top: Int): io.github.jasondorjeshort.dystopo.tiles.DemPyramid {
        pyramids[top]?.let { return it }
        synchronized(this) {
            pyramids[top]?.let { return it }
            return io.github.jasondorjeshort.dystopo.tiles.DemPyramid(DEM_MIN_ZOOM, top, io.github.jasondorjeshort.dystopo.app.TileService.demDecoder(), cacheTiles = 32,
                // T527 (D4): an ancestor of the top level only when the phone has it rendered already ([synthesisFetch]).
                fetch = synthesisFetch(top, cached = { z, x, y -> held.readKey(demKey(z, x, y))?.takeIf { synthesizedFrom(it) == null } }) { z, x, y ->
                    try {
                        rendered(TileId(z, x, y))
                    } catch (e: Exception) {
                        failure.set(e)
                        null
                    }
                },
            ).also { pyramids[top] = it }
        }
    }

    /**
     * Tile [t] deeper than [top] ([renderTop]): its [top] ancestor rendered (once) and sampled bilinearly, as packs overzoom.
     * T398: marked with [top] ([markSynthesized]), so a download that finds a view's copy renders it again.
     */
    private fun synthesize(t: TileId, top: Int): ByteArray {
        // T88: the ancestor and the neighbours the edge samples reach into are rendered together, those in view first
        // and then those out of view (only this tile's outer edge needs them). The pyramid asked for them one after
        // another as the window reached them, so a view-edge tile of a cold view waited for its ancestor's render,
        // then for each neighbour's in turn, and answered 503 at 8 s.
        // T527: queued on the render pool (a view's; a download renders them on its own thread, never queued behind a view),
        // then this thread renders those no worker has taken yet and waits for the rest. Before, it waited on a pool thread
        // per source, on the same pool its own caller came from.
        val sources = synthesisSources(t, top)
        if (sources.size > 1) {
            val parent = TileId(top, t.x shr (t.z - top), t.y shr (t.z - top))
            val ordered = sources.sortedBy { if (it == parent || inView(it)) 0 else 1 }
            if (!isDownload) for (s in ordered) runCatching { renderAsync(s, null) }
            for (s in ordered) runCatching { rendered(s) } // failures surface again below, through the pyramid
        }
        failure.set(null)
        val p = pyramid(top)
        val grid = p.window(t.z, t.x * 256, t.y * 256, 256, 256)
        failure.get()?.let { e ->
            failure.set(null)
            dropPyramid() // it may remember the failed ancestor as missing
            throw e
        }
        // Every ancestor missing (another thread's render failed while this one waited for it): not a sea-level tile.
        if (grid.values.all { it.isNaN() }) throw IOException("elevation for ${t.z}/${t.x}/${t.y} is not available yet")
        demSynthesized.incrementAndGet()
        val k = top
        val dz = t.z - k
        provenanceOf(k, t.x shr dz, t.y shr dz)?.let { recordProvenance(t, it) }
        return markSynthesized(FastPng.encode(TileWindows.encodeTerrarium(grid), grid.width, grid.height), k)
    }

    /** One DEM tile from `best`, the way the live server renders it: Terrarium PNG and the registry ids that contributed. */
    fun renderDem(t: TileId): Pair<ByteArray, List<String>> {
        val cell = WebMercator.metersPerPixel(REFERENCE_LAT, t.z, 256)
        val tw = TileWindow(t, TileWindows.haloCells(BestSource.GLOBAL_FEATHER_METERS, cell))
        // T85: below [COARSER_OVERVIEW_BELOW] the readers pick the overview level for twice the cell size: half the
        // bytes of a zoomed-out view (measured in docs/PLANNING.md), and the hillshade there is drawn 1 dp per DEM pixel.
        val target = if (t.z < COARSER_OVERVIEW_BELOW) cell * 2 else cell
        val f0 = System.nanoTime()
        val result = OverviewLevels.withTarget(target) { BestSource().fetch(tw.window, cell) }
        val f1 = System.nanoTime()
        val grid = tw.interior(result.grid)
        val png = FastPng.encode(TileWindows.encodeTerrarium(grid), grid.width, grid.height)
        renderFetchMs.addAndGet((f1 - f0) / 1_000_000)
        renderEncodeMs.addAndGet((System.nanoTime() - f1) / 1_000_000)
        return png to result.provenance
    }

    /** The registry ids of DEM tile z/x/y when it was rendered here (this session, or kept beside the online cache). */
    fun provenanceOf(z: Int, x: Int, y: Int): List<String>? {
        val key = "$z/$x/$y"
        synchronized(provenance) { provenance[key] }?.let { return it }
        val ids = cache.get("$PROVENANCE_PREFIX/$key.txt")?.decodeToString()?.split(',')?.filter { it in SourceRegistry.builtIn } ?: return null
        synchronized(provenance) { provenance[key] = ids } // T398: read from disk once a session
        return ids
    }

    /**
     * T398: the registry ids of DEM tile z/x/y, or of its nearest ancestor with a record (a tile answered from a wider zoom,
     * or one kept from before its own record was written), down to [DEM_MIN_ZOOM]; null when none has one.
     */
    fun provenanceOrAncestor(z: Int, x: Int, y: Int): List<String>? {
        for (k in z downTo DEM_MIN_ZOOM) provenanceOf(k, x shr (z - k), y shr (z - k))?.let { return it }
        return null
    }

    // ---- T85: the DEM tiles a contour tile samples ----

    /** Contour samples: halo tiles skipped (out of view, not made), taken already made, waited for, rendered for a contour tile. */
    val contourHaloSkipped = AtomicLong()
    val contourDemCached = AtomicLong()
    val contourDemWaited = AtomicLong()
    val contourDemRendered = AtomicLong()
    val contourStale = AtomicLong()
    val contourPartial = AtomicLong()
    /** T404: contour tiles traced over a view's copies (served, not kept). */
    val contourProvisional = AtomicLong()

    /** T527: a DEM tile of a contour tile's window: the renders it waits for ([deps]), then the tile from them on the caller's thread. */
    private class WindowTile(val deps: List<java.util.concurrent.CompletableFuture<ByteArray>>, val finish: () -> ByteArray) {
        constructor(f: java.util.concurrent.CompletableFuture<ByteArray>) : this(listOf(f), { f.get() })

        val done: Boolean get() = deps.all { it.isDone }
    }

    /**
     * T527: view tile [t] deeper than the first level for a contour tile: its stage's sources queued ([renderAsync], with
     * [want]), and the copy made from them on the caller's thread once they are in ([viewTileAt], kept, sharpened behind).
     */
    private fun viewWindowTile(t: TileId, want: () -> Boolean): WindowTile {
        val k = readyStage(t)
        if (k >= t.z) return WindowTile(renderAsync(t, want))
        return WindowTile(synthesisSources(t, k).map { renderAsync(it, want) }) { viewTileAt(t, k, keep = true) }
    }

    /**
     * The DEM tiles of [plan]'s read window ([ContourTilePlan.readWindow]) for one contour tile ([contourPyramid]),
     * all waited for together (at most [CONTOUR_WAIT_MS], then the tile is not ready: a 503, asked for again after the reload ([readyForRefresh]),
     * then from the cache). A tile made already (the online cache) or being made (the hillshade asked for it) is
     * taken. Otherwise it is rendered only when the view needs it ([wanted]):
     * - a core tile (under the contour tile itself) when the contour tile is at the view's own zoom or MapLibre's
     *   fallback zoom ([PREFETCH_ZOOM_DELTA] up), or the core tile is in view. Tiles of other zooms (the ones MapLibre
     *   asks for while the camera moves) take only what is made already or in view, else they are not ready (never
     *   cached with a hole);
     * - a halo tile (the ring around the contour tile, four cells of which are traced) when it is in view. Out
     *   of view nobody asked for it, so its halo cells stay NaN and lines stop half a cell short of a seam nobody
     *   sees, instead of a whole tile's COG blocks being read for four pixels.
     * The check runs when the tile is asked for and again when its render gets a permit, so tiles asked for while
     * the camera was still moving are given up once it has settled elsewhere. [lenient] ([staleContour]): a core
     * tile the view does not need is left out (NaN) instead of the whole tile being not ready.
     */
    fun contourWindow(plan: ContourTilePlan, lenient: Boolean = false, packHas: (TileId) -> Boolean = { false }, onWaitedTooLong: () -> Unit = {}): Map<TileId, ByteArray> {
        contourWindows.enter()
        try {
            return contourWindowCounted(plan, lenient, packHas, onWaitedTooLong)
        } finally {
            contourWindows.exit()
        }
    }

    private fun contourWindowCounted(plan: ContourTilePlan, lenient: Boolean, packHas: (TileId) -> Boolean, onWaitedTooLong: () -> Unit): Map<TileId, ByteArray> {
        val askedAt = System.currentTimeMillis()
        val read = plan.readWindow
        val core = OnlineTiles.demTilesFor(read.sampleZoom, read.windowX + read.halo, read.windowY + read.halo, read.gridTileSize).toSet()
        val jobs = LinkedHashMap<TileId, WindowTile>()
        val out = HashMap<TileId, ByteArray>()
        for (tile in OnlineTiles.demTilesFor(read.sampleZoom, read.windowX, read.windowY, read.windowSize)) {
            val (tz, tx, ty) = tile
            val t = TileId(tz, tx, ty)
            if (packHas(t)) continue // T88: the pyramid reads it from the pack
            val key = demKey(tz, tx, ty)
            held.readKey(key)?.let { out[t] = it; contourDemCached.incrementAndGet(); continue }
            val isCore = tile in core
            val want = { wanted(t, plan.z, isCore) }
            // T527: a render in flight is joined (its future, no thread spent waiting on it); this window's want joins its askers.
            val job = renders.joinRunning(key, want)
            jobs[t] = when {
                job != null -> WindowTile(job.future).also { contourDemWaited.incrementAndGet() }
                // T404: past the view's first level, a copy of it at once (kept), sharpened behind.
                want() -> (if (tz > viewFirstZoom) viewWindowTile(t, want) else WindowTile(renderAsync(t, want))).also { contourDemRendered.incrementAndGet() }
                isCore && !lenient -> { contourStale.incrementAndGet(); throw OnlineTiles.NotReady("contour tile ${plan.z}/${plan.x}/${plan.y} is not at the view's zoom; it takes only tiles already made") }
                isCore -> { contourStale.incrementAndGet(); continue }
                else -> { contourHaloSkipped.incrementAndGet(); skippedHalo.get()?.add(Triple(tz, tx, ty)); continue }
            }
        }
        val waitStart = System.nanoTime()
        val deadline = waitStart + CONTOUR_WAIT_MS * 1_000_000
        try {
            awaitWindow(jobs, out, deadline, lenient) { await -> if (countsForRefresh(askedAt)) { await(); onWaitedTooLong() } }
        } finally {
            contourDemWaitMs.addAndGet((System.nanoTime() - waitStart) / 1_000_000)
        }
        // T404: a contour tile traced over a view's copies is served, not kept: it is traced again once they are sharp.
        if (out.count { (t, png) -> noteServed(t.z, t.x, t.y, png) } > 0) {
            windowIncomplete.set(true)
            contourProvisional.incrementAndGet()
        }
        return out
    }

    private fun awaitWindow(jobs: Map<TileId, WindowTile>, out: HashMap<TileId, ByteArray>, deadline: Long, lenient: Boolean, onWaitedTooLong: (await: () -> Unit) -> Unit) {
        for ((t, w) in jobs) {
            try {
                // T527: the window's renders composed (no thread waits on each), then the tile made from them here.
                java.util.concurrent.CompletableFuture.allOf(*w.deps.toTypedArray()).get(maxOf(0L, deadline - System.nanoTime()), java.util.concurrent.TimeUnit.NANOSECONDS)
                out[t] = w.finish()
            } catch (e: java.util.concurrent.TimeoutException) {
                // Every render of the window still going, not only this one: a reload after the first of them
                // finished asked for the tile while the others still rendered, and it answered 503 a second time.
                onWaitedTooLong { for ((pending, job) in jobs) if (!job.done) awaitedTile(pending.z, pending.x, pending.y) }
                // T527: the queued renders nobody wants now are dropped; one that started, or that the view still wants, goes on.
                renderPool.purge()
                throw OnlineTiles.NotReady("DEM ${t.z}/${t.x}/${t.y} for contours is still being made; try again")
            } catch (e: Exception) {
                val cause = (if (e is java.util.concurrent.ExecutionException) e.cause else e) ?: e
                if (cause is StaleRender) {
                    if (lenient) continue
                    throw OnlineTiles.NotReady(cause.message ?: "stale")
                }
                // T88: offline, the session limit, a source that failed: the tile is made without this DEM tile (NaN)
                // and not kept, as the online path does (OnlineTiles: served, not cached). A contour tile across a
                // phone-built pack's edge then shows the pack's part offline; it answered 500 and showed nothing.
                if (cause is IOException || cause is SourceOffline || cause is SourceCapReached) {
                    windowIncomplete.set(true)
                    // T155: fetched again later; the contour tile is drawn again with it once it comes (DemSourceRefresh).
                    if (cause is IOException) OnlineService.get().demFailed("${t.z}/${t.x}/${t.y}.png")
                    continue
                }
                throw cause
            }
        }
    }

    /**
     * T88: the halo tiles [contourWindow] would leave out (NaN) for [plan] now: not made, not being made and not
     * wanted by the view. A contour tile made without them has a half-cell gap at that seam, so it is cached
     * under a key naming them ([OnlineTiles.contourKey]) and made again once one of them exists.
     */
    fun haloSkipped(plan: ContourTilePlan, packHas: (TileId) -> Boolean = { false }): List<Triple<Int, Int, Int>> {
        val read = plan.readWindow
        val core = OnlineTiles.demTilesFor(read.sampleZoom, read.windowX + read.halo, read.windowY + read.halo, read.gridTileSize).toSet()
        return OnlineTiles.demTilesFor(read.sampleZoom, read.windowX, read.windowY, read.windowSize).filter { tile ->
            if (tile in core) return@filter false
            val (tz, tx, ty) = tile
            if (packHas(TileId(tz, tx, ty))) return@filter false
            val key = demKey(tz, tx, ty)
            !held.hasKey(key) && key !in renders && !wanted(TileId(tz, tx, ty), plan.z, false)
        }
    }

    /** True when contour tile zoom [z] is the view's own zoom or MapLibre's fallback zoom (true while the view is not known). */
    fun atViewZoom(z: Int): Boolean {
        val v = io.github.jasondorjeshort.dystopo.app.MapViewport.current ?: return true // T162: tile threads read the plain copy
        return viewZoom(v).let { z == it || z == it - PREFETCH_ZOOM_DELTA }
    }

    /** Whether the view needs DEM tile [t] for contour tile zoom [contourZoom] (see [contourWindow]); true while the view is not known. */
    private fun wanted(t: TileId, contourZoom: Int, core: Boolean): Boolean {
        val v = io.github.jasondorjeshort.dystopo.app.MapViewport.current ?: return true // T162: tile threads read the plain copy
        // The view's own contour zoom, and the zoom MapLibre loads four levels up as a fallback while the view's tiles come in.
        if (core && atViewZoom(contourZoom)) return true
        return inView(t)
    }

    /** The view's contour tile zoom (512-px tiles: floor of the map zoom), from the view's width in degrees and the screen's in dp. */
    private fun viewZoom(v: io.github.jasondorjeshort.dystopo.packs.PackBounds): Int {
        val m = context.resources.displayMetrics
        val widthDp = m.widthPixels / m.density
        val span = (v.maxLon - v.minLon).let { if (it <= 0) it + 360 else it }
        return kotlin.math.floor(kotlin.math.ln(360.0 * widthDp / (512.0 * span)) / kotlin.math.ln(2.0) + 0.05).toInt()
    }

    /** True when tile [t] overlaps the map's view (true while the view is not known yet). */
    private fun inView(t: TileId): Boolean {
        val v = io.github.jasondorjeshort.dystopo.app.MapViewport.current ?: return true // T162: tile threads read the plain copy
        val west = WebMercator.xToLon(t.x.toDouble(), t.z)
        val east = WebMercator.xToLon(t.x + 1.0, t.z)
        val north = WebMercator.yToLat(t.y.toDouble(), t.z)
        val south = WebMercator.yToLat(t.y + 1.0, t.z)
        return east > v.minLon && west < v.maxLon && north > v.minLat && south < v.maxLat
    }

    // ---- OpenFreeMap ----

    @Volatile private var ofm: Pair<String, String>? = null
    @Volatile private var ofmLayers: List<Any?> = emptyList()

    /** The OpenFreeMap tile URL template and build id from its TileJSON (cached a day on disk; a stale copy offline). */
    fun openFreeMap(): Pair<String, String> {
        ofm?.let { return it }
        val standIn = standInTilejson(osmBase)
        val file = File(cacheRoot, "sources/openfreemap/${if (standIn != null) "stand-in" else "planet"}.json")
        val fresh = standIn == null && file.isFile && System.currentTimeMillis() - file.lastModified() < 24 * 3600_000L
        val text = if (fresh) file.readText() else try {
            val reply = if (standIn == null) ofmGet(OFM_TILEJSON) else ofmGet(standIn) // T123: the stall guard, as the tiles
            if (reply.status != 200) throw IOException("OpenFreeMap TileJSON: HTTP ${reply.status}")
            gunzip(reply.body).decodeToString().also { t ->
                file.parentFile?.mkdirs()
                runCatching { ReplaceFile.write(file, t) }.onFailure { Log.w(TAG, "OpenFreeMap's TileJSON could not be saved", it) }
            }
        } catch (e: Exception) {
            if (file.isFile) file.readText() else throw e
        }
        val json = MiniJson.parseObject(text)
        val template = (json["tiles"] as? List<*>)?.firstOrNull() as? String ?: throw IOException("OpenFreeMap TileJSON without tiles")
        require("{z}" in template && "{x}" in template && "{y}" in template) { "unexpected OpenFreeMap tile URL $template" }
        val build = template.substringBefore("/{z}").substringAfterLast('/').filter { it.isLetterOrDigit() || it == '_' || it == '-' }
        ofmLayers = io.github.jasondorjeshort.dystopo.packs.OsmPackWriter.vectorLayers(json)
        return (template to build).also { ofm = it }
    }

    /** `vector_layers` of the OpenFreeMap TileJSON (trimmed), for a vector pack's metadata. */
    fun openFreeMapLayers(): List<Any?> {
        openFreeMap()
        return ofmLayers
    }

    /**
     * T123, debug builds only: the scheme and host OpenFreeMap tiles are fetched from instead of the TileJSON's
     * (`POST /firstrun/direct/osm-base?url=`, [DirectPrefs.osmBase]); the TileJSON itself is still read from
     * OpenFreeMap, unless the address ends in `/planet` (T572a, [standInTilejson]): then nothing is asked of the public host. A test points it at a host that accepts and never answers to see [ofmGet]'s stall guard.
     */
    @Volatile var osmBase: String? = null
        set(v) {
            field = v
            ofm = null // the template and the build are the host's
        }

    /**
     * T123: an OpenFreeMap request (a tile or the TileJSON) with a stall guard: no connection within
     * [OSM_CONNECT_MS] or no byte for [OSM_STALL_MS] fails the attempt, and a second attempt is made only while it can
     * still end within [OSM_GUARD_MS] ([ofmRetries]). It waited 30 s an attempt
     * with two attempts before, holding the loopback request and the map's idle state for a minute
     * (finding 2026-10-16-cold-view-gap). Stalls are counted in `osmStalls` (`GET /firstrun/direct`).
     *
     * T355: every request to the public vector source passes here, by route (the debug base override's included): it holds
     * a download's or a view's permit ([ofmLimits]) for all its attempts, and the guard's clock starts once the permit is
     * held, so a wait for one never eats the guard's 9 s. A `Retry-After` is obeyed inside ([OfmLimiter.call]).
     */
    private fun ofmGet(url: String): SourceReply {
        val download = isDownload
        return ofmLimits.run(download) { ofmAttempts(url, download) }
    }

    /** [ofmGet]'s attempts, with its permit held: the guard's clock starts here. */
    private fun ofmAttempts(url: String, download: Boolean): SourceReply {
        val started = System.nanoTime()
        var attempts = 0
        while (true) {
            try {
                return ofmLimits.call(download) { http.ofm(url) }
            } catch (e: IOException) {
                attempts++
                if (!ofmRetries(attempts, (System.nanoTime() - started) / 1_000_000)) throw e
                Thread.sleep(OSM_RETRY_DELAY_MS)
            }
        }
    }

    /** T355: the public vector source's permits (downloads, views) and its `Retry-After` hold. */
    val ofmLimits = OfmLimiter()

    private fun osm(path: String): HttpReply {
        val t = parseTile(path, ".pbf") ?: return HttpReply(404, ByteArray(0))
        if (t.z > OnlineTiles.OSM_MAX_ZOOM) return HttpReply(404, ByteArray(0))
        val (template, _) = openFreeMap()
        val url = withOsmBase(template, osmBase).replace("{z}", "${t.z}").replace("{x}", "${t.x}").replace("{y}", "${t.y}")
        // T115: in the timeline too (`o?`, then `o<status>` or `oERR` with its ms): a stalled OpenFreeMap fetch held a cold
        // view not idle for over a minute while the DEM's events looked finished (finding 2026-10-16-cold-view-gap).
        DirectTrace.mark("o? ${t.z}/${t.x}/${t.y}")
        val started = System.nanoTime()
        val reply = try {
            ofmGet(url)
        } catch (e: IOException) {
            DirectTrace.mark("oERR ${t.z}/${t.x}/${t.y} ${(System.nanoTime() - started) / 1_000_000} ms ${e.javaClass.simpleName}")
            throw e
        }
        DirectTrace.mark("o${reply.status} ${t.z}/${t.x}/${t.y} ${(System.nanoTime() - started) / 1_000_000} ms")
        return when (reply.status) {
            200 -> {
                osmFetched.incrementAndGet()
                osmBytes.addAndGet(reply.body.size.toLong())
                HttpReply(200, reply.body)
            }
            204, 404 -> HttpReply(200, ByteArray(0)) // no tile there (open ocean): an empty tile, as the live server serves it
            else -> HttpReply(reply.status, ByteArray(0))
        }
    }

    // ---- what a server's probe and credits routes say ----

    /**
     * `live/info`, which the online probe asks every 30 s (5 s while offline). T355: answered from the phone's own network
     * state, never by a request: it fetched OpenFreeMap's TileJSON whenever no source had answered for a minute, so a phone
     * left open asked the public source about once a minute on a timer. No network (airplane mode, no route) is a
     * [ConnectFailed], so the indicator still notices a lost or returned network; a source that fails while the network is
     * up is noticed by its tiles, as before.
     */
    private fun info(): HttpReply {
        if (System.currentTimeMillis() - lastOkAt > 60_000) {
            ofm = null // the template is read again from the disk copy by the next tile
            if (!hasNetwork()) throw ConnectFailed("no network")
        }
        val registry = SourceRegistry.builtIn
        val body = linkedMapOf(
            "direct" to true, "demMinZoom" to DEM_MIN_ZOOM, "demMaxZoom" to OnlineTiles.DEM_MAX_ZOOM, "osmMaxZoom" to OnlineTiles.OSM_MAX_ZOOM,
            "osmAttribution" to registry.attributionHtml(OSM_IDS),
            "demAttribution" to registry.attributionHtml(BestSource().registryIds),
        )
        return HttpReply(200, MiniJson.encode(body).encodeToByteArray())
    }

    private fun sources(path: String): HttpReply {
        val q = path.substringAfter('?', "").split('&').mapNotNull { p -> p.split('=', limit = 2).takeIf { it.size == 2 }?.let { it[0] to it[1] } }.toMap()
        val b = q["bbox"]?.split(',')?.mapNotNull { it.toDoubleOrNull() }?.takeIf { it.size == 4 }
        val dz = q["dz"]?.toIntOrNull()
        val ids = LinkedHashSet<String>()
        if (b != null && dz != null) {
            val n = 1 shl dz
            val x0 = floor(WebMercator.lonToX(b[0], dz)).toInt().coerceIn(0, n - 1)
            val x1 = floor(WebMercator.lonToX(b[2], dz)).toInt().coerceIn(0, n - 1)
            val y0 = floor(WebMercator.latToY(b[3], dz)).toInt().coerceIn(0, n - 1)
            val y1 = floor(WebMercator.latToY(b[1], dz)).toInt().coerceIn(0, n - 1)
            if ((x1 - x0 + 1).toLong() * (y1 - y0 + 1) <= 400) {
                // T398: the record kept beside the cache too (it read this session's memory only, so after a restart, over an
                // area or past the rendered zoom the credit fell back to the default list, "Copernicus, USGS" in the US).
                for (y in y0..y1) for (x in x0..x1) provenanceOrAncestor(dz, x, y)?.let { ids += it }
            }
        }
        if (osmFetched.get() > 0) ids += OSM_IDS
        return HttpReply(200, MiniJson.encode(mapOf("registryIds" to SourceRegistry.builtIn.ordered(ids.toList()))).encodeToByteArray())
    }

    // ---- T127: the heap ----

    /** Decoded-block and open-file caches dropped by [trimMemory] so far. */
    @Volatile var memoryTrims = 0
        private set

    /** Renders holding a slot now, for [HeapGuard] (which may ask from its own thread while the slots are being made). */
    private fun runningNowSafe(): Int = runCatching { slots.runningNow }.getOrDefault(0)

    /** T127: drops the synthesis pyramid's decoded tiles (made again from the online cache); the bytes dropped. */
    fun trimMemory(): Long {
        val pyr = pyramids.values.sumOf { it.cachedTiles.toLong() * it.tileSize * it.tileSize * 4 }
        dropPyramid()
        memoryTrims++
        return pyr
    }

    /**
     * T138: empties the decoded COG blocks ([DecodedBlocks.clear], up to [decodedCapBytes], an eighth of the heap) in
     * place; the bytes dropped. In place, not a new cache: every GeoTIFF opened, the geoid grids' included (`ProjGeoid`,
     * outside the pool), keeps the cache it was opened with, so a new one beside it left the old blocks alive (T127's heap
     * dump: 23 MB of geoid blocks in a replaced cache). A render running now keeps the blocks it holds; the rest are read
     * again from the source range cache on disk.
     */
    fun trimBlocks(): Long = SourceIo.decodedBlocks?.clear() ?: 0L

    /** T138: empties the geoid offset memo ([GEOID_MEMO_BYTES] at most); the bytes dropped. */
    fun trimGeoidMemo(): Long = io.github.jasondorjeshort.dystopo.sources.elevation.Geoids.clearOffsetCache()

    // ---- the source cache's cap ----

    private fun maybeTrim() {
        val fetched = http.bytes.get()
        if (fetched - bytesAtLastTrim < TRIM_EVERY_BYTES) return
        bytesAtLastTrim = fetched
        Thread({ trimSourceCache() }, "direct-trim").apply { isDaemon = true; priority = Thread.MIN_PRIORITY }.start()
    }

    /** Deletes the oldest cached source ranges until `cache/sources/` is under [sourceCacheCapBytes]. */
    @Synchronized
    fun trimSourceCache(): Map<String, Any?> {
        val root = File(cacheRoot, "sources")
        val files = FileTrees.files(root).map { Triple(it, it.length(), it.lastModified()) } // T328: tolerates a directory gone meanwhile
        var total = files.sumOf { it.second }
        val before = total
        var deleted = 0
        if (total > sourceCacheCapBytes) {
            for ((f, len, _) in files.sortedBy { it.third }) {
                if (total <= sourceCacheCapBytes * 9 / 10) break
                if (f.name == "planet.json") continue
                if (f.delete()) {
                    total -= len
                    deleted++
                }
            }
        }
        trims++
        return linkedMapOf("bytesBefore" to before, "bytesAfter" to total, "filesDeleted" to deleted, "capBytes" to sourceCacheCapBytes)
    }

    /**
     * T355 (T340's follow-up; `POST /online/cache/clear`): empties the source block cache, so the next read of a block
     * fetches it again and a cold measurement is cold: every cached range under `cache/sources/` (the COG blocks and the
     * index pages, with their validators), the decoded blocks, the open GeoTIFFs (their headers are read again), the geoid
     * memo, the synthesis pyramid and the failure memo. The public vector source's TileJSON stays: it is fetched again
     * only once it is a day old. Same lock as [trimSourceCache].
     */
    @Synchronized
    fun clearSourceCache(): Map<String, Any?> {
        val root = File(cacheRoot, "sources")
        var bytes = 0L
        var deleted = 0
        for (f in FileTrees.files(root)) {
            if (f.name == "planet.json") continue
            val len = f.length()
            if (f.delete()) {
                bytes += len
                deleted++
            }
        }
        SourceIo.tiffPool = TiffPool(TIFF_POOL)
        val decoded = trimBlocks()
        trimGeoidMemo()
        dropPyramid()
        failedRenders.clear()
        return linkedMapOf("filesDeleted" to deleted, "bytesDeleted" to bytes, "decodedBytesDropped" to decoded)
    }

    fun json(): Map<String, Any?> {
        val n = demRendered.get()
        return linkedMapOf(
            "sessionBytes" to http.sessionBytes, "sessionCapBytes" to sessionCapBytes, "capReached" to (http.sessionBytes >= sessionCapBytes),
            // T152: area downloads are exempt from the session cap (the pinned budget is their limit); what they read, and whether one runs now.
            "sessionCapExempt" to linkedMapOf("areaDownloads" to true, "running" to exempting, "bytes" to http.exemptBytes.get(), "totalBytes" to http.bytes.get()),
            "onMobileDataAllowed" to onMobileData, "onCellular" to onCellular(), "blockedOnMobileData" to blockedOnMobile(), "notice" to notice(),
            "requests" to http.requests.get(), "inFlight" to http.inFlight.get(), "maxInFlight" to MAX_RANGE_REQUESTS,
            "offlineFailures" to http.offline.get(), "requestWaitMs" to http.waitMs.get(), "rangeStalls" to http.stalls.get(), "requestNetMs" to http.netMs.get(),
            "maxZoom" to maxZoom, "downloadMaxZoom" to downloadMaxZoom, "sharpen" to sharpenJson(), "demVersion" to demVersion, "coarseCopiesReplaced" to coarseCopiesReplaced.get(), "demSynthesized" to demSynthesized.get(), "renderedByZoom" to synchronized(renderedByZoom) { renderedByZoom.mapKeys { "z${it.key}" } }, "demRendered" to n, "demMsAvg" to if (n == 0L) null else demMs.get() / n, "demMsMax" to demMaxMs.get(), // T404: sharpen
            "osmFetched" to osmFetched.get(), "osmBytes" to osmBytes.get(),
            "osmStalls" to http.osmStalls.get(), "osmGuardMs" to OSM_GUARD_MS, "osmBase" to osmBase, // T123
            // T355: the public vector source's requests, downloads and views apart, the Retry-After hold, the User-Agent sent.
            "publicVector" to ofmLimits.json(), "userAgent" to http.userAgent,
            // T155: the DEM stall hook, renders failing at once after a network failure, reads that answered after a stall.
            "demBase" to demBase, "failedRenders" to linkedMapOf("now" to failedRenders.size(System.currentTimeMillis()), "blocked" to failedRenders.blocked, "ttlMs" to failedRenders.ttlMs),
            "rangeAnsweredAfterStall" to http.answeredAfterStall.get(), "stallBreaker" to http.breaker.json(),
            "stages" to linkedMapOf( // T88: summed over threads
                "renderWaitMs" to renderWaitMs.get(), "coarseFirstHeldMs" to coarseHeldMs.get(), "renderFetchMs" to renderFetchMs.get(), "renderEncodeMs" to renderEncodeMs.get(),
                "contourDemWaitMs" to contourDemWaitMs.get(), "sources" to io.github.jasondorjeshort.dystopo.sources.elevation.SourceTiming.json(),
            ),
            "timeline" to DirectTrace.json(),
            "contourDem" to linkedMapOf("cached" to contourDemCached.get(), "waited" to contourDemWaited.get(), "rendered" to contourDemRendered.get(), "haloSkipped" to contourHaloSkipped.get(), "notAtViewZoom" to contourStale.get(), "partialTiles" to contourPartial.get(), "provisional" to contourProvisional.get()), // T85; T404
            "failures" to failures.get(), "lastError" to lastError,
            "tiffPool" to SourceIo.tiffPool?.let { mapOf("opened" to it.opened, "reused" to it.reused) },
            "decodedBlocks" to SourceIo.decodedBlocks?.let { mapOf("bytes" to it.sizeBytes, "hits" to it.hits, "misses" to it.misses) },
            "sourceCache" to linkedMapOf("dir" to SourceIo.cacheRoot, "capBytes" to sourceCacheCapBytes, "capFromBudget" to (budgetTotalBytes > 0), "trims" to trims),
            // T127: the heap against the renders (HeapGuard), the renders that waited for it, the memory trims of these caches.
            "memory" to HeapGuard.json() + linkedMapOf("heapWaits" to slots.heapWaits.get(), "renderingNow" to slots.runningNow, "committedBytes" to slots.committedNow, "memoryTrims" to memoryTrims,
                "decodedCapBytes" to decodedCapBytes(Runtime.getRuntime().maxMemory())),
            "openFreeMapBuild" to ofm?.second,
            "pools" to poolsJson(), // T527
        )
    }

    companion object {
        const val TAG = "DystopoDirect"

        /** T527: the direct sources once started (null before: the diagnostics file then says so instead of starting them). */
        @Volatile var live: DirectSources? = null
            private set

        /** The pseudo-server the [OnlineFetcher] asks; its cache key is `sources`. */
        const val SERVER = "direct://sources"
        val KEY: String = OnlineFetcher.keyFor(SERVER)

        /**
         * T564 (ADR 0089 item 2): the schema of every map tile kept under [source] (a source's cache key), whenever it was stored: public
         * for the phone's own readers, which read the public host. Null for any other source: the tile's own mark says it ([SchemaMarks]).
         */
        fun schemaOf(source: String): io.github.jasondorjeshort.dystopo.areas.MapSchema? =
            if (source == KEY) io.github.jasondorjeshort.dystopo.areas.MapSchema.PUBLIC else null
        private val PROVENANCE_PREFIX = "$KEY/demprov"

        /** T567: the registry ids noted in [cache] beside elevation tile z/x/y or its nearest ancestor (as [provenanceOrAncestor], with no reader made: no source may be set). */
        fun notedProvenance(cache: TileCache, z: Int, x: Int, y: Int): List<String>? = (z downTo DEM_MIN_ZOOM).firstNotNullOfOrNull { k ->
            cache.get("$PROVENANCE_PREFIX/$k/${x shr (z - k)}/${y shr (z - k)}.txt")?.decodeToString()?.split(',')?.filter { it in SourceRegistry.builtIn }
        }

        /** Direct DEM tiles start here: a z6 tile spans about 30 Copernicus cells (one header and one overview block each). */
        const val DEM_MIN_ZOOM = 8

        /**
         * Deepest DEM zoom a map view renders from the sources by default (26 m cells: 3DEP read one overview down, no 1 m
         * lidar); deeper tiles are synthesized from it at once. T398 tried 14 for views too: a cold z12 or z13 view then
         * rendered four times the tiles and drew its contours 25 to 60 s late (docs/PLANNING.md, The phone reads the
         * sources), so the owner chose "Coarse first, sharpen after" (T404 fetches z13-14 behind a view).
         */
        const val DEFAULT_MAX_ZOOM = 12

        /**
         * T398: deepest DEM zoom a download renders from the sources ([downloadMaxZoom]; the owner, 2026-11-29, "z14 for
         * both"): an area's z13 and z14 rows are real (3DEP's 1 m lidar where it covers), its z15 rows bilinear from z14.
         */
        const val DEFAULT_DOWNLOAD_MAX_ZOOM = 14

        /**
         * T404: the zoom a view's elevation is drawn from at once ([firstZoom]); deeper tiles are copies of it, sharpened
         * behind through [DEFAULT_MAX_ZOOM] to [DEFAULT_DOWNLOAD_MAX_ZOOM]. Chosen by measurement (docs/PLANNING.md, The phone
         * reads the sources: z9 to z11 compared for the time to first shading and contours and how the relief reads).
         */
        const val DEFAULT_FIRST_ZOOM = 10

        /** T404: sharpening jobs at once (each renders a stage's tiles of one view tile; the render slots bound the renders). */
        const val SHARPEN_PARALLEL = 4

        /** T404: how long a sharpening job waits for the map to draw the view's first level before it renders anyway. */
        const val SHARPEN_WAIT_MS = 15_000L

        /**
         * T404: the zooms a view's DEM tile of zoom [z] is drawn from in turn: its first level ([first]), then [mid], then
         * its own zoom up to [sharp], each at most [z]; ascending, without repeats. Pure, tested.
         */
        fun viewStages(z: Int, first: Int, mid: Int, sharp: Int): List<Int> =
            listOf(minOf(z, first), minOf(z, maxOf(first, mid)), minOf(z, maxOf(first, mid, sharp))).distinct()

        /** T404: the stage after [from] for a view's tile of zoom [z] ([viewStages]), or null when [from] is its last. Pure, tested. */
        fun nextStage(z: Int, from: Int, first: Int, mid: Int, sharp: Int): Int? = viewStages(z, first, mid, sharp).firstOrNull { it > from }

        /** T398: the DEM content version of a view's and a download's depths (`z12d14`): [demVersion]. Pure, tested. */
        fun demVersionFor(viewMaxZoom: Int, downloadMaxZoom: Int): String = "z${viewMaxZoom}d$downloadMaxZoom"

        /** T398: the private PNG chunk naming the zoom a synthesized tile was copied from (ancillary, safe to copy). */
        private const val SYNTH_CHUNK = "dsYn"

        /** T398: [png] (as [FastPng] writes it) with a [SYNTH_CHUNK] chunk after IHDR holding [fromZoom]. Pure, tested. */
        fun markSynthesized(png: ByteArray, fromZoom: Int): ByteArray {
            val at = 8 + 25 // the signature, then IHDR's length, type, 13 bytes and CRC
            val type = SYNTH_CHUNK.encodeToByteArray()
            val data = byteArrayOf(fromZoom.toByte())
            val crc = java.util.zip.CRC32().apply { update(type); update(data) }.value.toInt()
            val chunk = byteArrayOf(0, 0, 0, 1) + type + data + byteArrayOf((crc ushr 24).toByte(), (crc ushr 16).toByte(), (crc ushr 8).toByte(), crc.toByte())
            return png.copyOfRange(0, at) + chunk + png.copyOfRange(at, png.size)
        }

        /** T398: the zoom [png] was synthesized from ([markSynthesized]), or null for a tile rendered from the sources. Pure, tested. */
        fun synthesizedFrom(png: ByteArray): Int? {
            var pos = 8
            while (pos + 8 <= png.size) {
                val len = ((png[pos].toInt() and 0xFF) shl 24) or ((png[pos + 1].toInt() and 0xFF) shl 16) or
                    ((png[pos + 2].toInt() and 0xFF) shl 8) or (png[pos + 3].toInt() and 0xFF)
                val type = png.decodeToString(pos + 4, pos + 8)
                if (type == SYNTH_CHUNK && len == 1 && pos + 9 <= png.size) return png[pos + 8].toInt() and 0xFF
                if (type == "IDAT" || type == "IEND" || len < 0) return null
                pos += 12 + len
            }
            return null
        }

        /**
         * T398: a cached DEM tile [png] of zoom [z] that a download reaching [downloadTop] must render again: one a view
         * synthesized from a coarser zoom than the download renders there (a z13 copied from z12 under a z14 download; a z15
         * copied from z14 is the download's own). Pure, tested.
         */
        fun coarserThanDownload(z: Int, png: ByteArray, downloadTop: Int): Boolean =
            synthesizedFrom(png)?.let { it < minOf(z, downloadTop) } ?: false

        /**
         * T398 (ADR 0033): the content names an area fetched from source [sourceKey] at [recorded] versions is older in than
         * [current], beyond `AreaPins.older`: an area the phone's own readers filled before their DEM had a version (`dem`
         * recorded "", a build before T398) holds z12 data bilinear-copied past z12, so it reads older once the readers name
         * one (its row says so and offers Update; its tiles are served at their own version until then). Pure, tested.
         */
        fun unversionedDemOlder(sourceKey: String, recorded: Map<String, String>, current: Map<String, String>): List<String> =
            if (sourceKey == KEY && recorded["dem"]?.isEmpty() == true && !current["dem"].isNullOrEmpty()) listOf("dem") else emptyList()

        /** T85: DEM tiles of a lower zoom read the sources' overview level for twice their cell size ([renderDem]). */
        const val COARSER_OVERVIEW_BELOW = 12

        /** DEM tiles rendered at once: each holds a few decoded 4 MB COG blocks while it renders. */
        const val MAX_TILES_IN_FLIGHT = 10

        /**
         * T527: the render pool's workers ([renderAsync]): the render permits' count, since a worker past them would only wait
         * for a permit; renders asked for on a caller's thread ([rendered]) take the same permits.
         */
        const val RENDER_WORKERS = MAX_TILES_IN_FLIGHT

        /**
         * T527: the request pool's workers ([request]), from a count (`direct.pools.requests.peak`): a cold rainier-park z12
         * view in a new process had 11 requests at once in each of three runs (and 4 contour windows), so 16 runs a cold
         * view's own requests at once with room; T88 moved them off the six prefetch threads because six waiting requests
         * starved a view; and it stays under the fetcher's [FETCHER_IN_FLIGHT]. A pan asks for more (54 to 186 at once
         * before T527): those queue, and the ones whose tile left the view are dropped at their turn.
         */
        const val REQUEST_WORKERS = 16

        /**
         * T527: the rank of a request behind the map ([request]): the elevation fetched behind (T368, hundreds in a pan at
         * Glacier z13) and the stall recovery's renders queue after the map's own tiles, which would otherwise wait behind
         * them past their 9 s and answer 503.
         */
        const val BEHIND_RANK = 1

        /**
         * Requests the fetcher lets through at once (renders are limited separately, OpenFreeMap tiles are quick).
         * T88: 48, from 12: DEM requests hold a permit while they wait on their render, so twelve of them made the
         * OpenFreeMap tiles of the same view wait behind the renders.
         */
        const val FETCHER_IN_FLIGHT = 48

        /** Source requests (range reads, index pages) at once over every source but the public vector source ([OfmLimiter]). */
        const val MAX_RANGE_REQUESTS = 16

        /** T355: the public vector source's terms: an offline download's requests at once, over every download ([download]). */
        const val OFM_DOWNLOAD_PARALLEL = 4

        /**
         * T355: the public vector source's map-view requests at once (the terms set no limit on views). 16: the ceiling they
         * had before, when they shared [MAX_RANGE_REQUESTS] with the elevation reads; their own now, so neither a download
         * nor a burst of range reads holds a view's tile back.
         */
        const val OFM_VIEW_PARALLEL = 16

        private val downloading = ThreadLocal<Boolean>()

        /**
         * T355: runs [block] (one tile of an offline download: an area or box download, a trip's corridor, the prefetch
         * ahead, the phone's pack build) as a download: its requests to the public vector source, made on this thread,
         * take the download's permits ([OFM_DOWNLOAD_PARALLEL]) and wait out a `Retry-After`.
         */
        fun <T> download(block: () -> T): T {
            val before = downloading.get()
            downloading.set(true)
            try {
                return block()
            } finally {
                downloading.set(before)
            }
        }

        /** T355: true on a thread inside [download]. */
        val isDownload: Boolean get() = downloading.get() == true

        /** T355: the User-Agent of every source request: the app and its version (the public vector source's terms). Pure, tested. */
        fun userAgent(version: String): String = "dystopo-android/${version.ifBlank { "unknown" }} (+https://github.com/jasondorjeshort/dystopo)"

        /** Open GeoTIFFs kept ([TiffPool]) and the decoded blocks' memory cap ([DecodedBlocks]; an eighth of the heap at most, [decodedCapBytes]). */
        const val TIFF_POOL = 96
        const val DECODED_CAP_BYTES = 96L shl 20

        /** T127: the geoid offset memo's cap on the phone ([io.github.jasondorjeshort.dystopo.sources.elevation.Geoids.offsetCacheBytes]; 32 MB on a server). */
        const val GEOID_MEMO_BYTES = 4L shl 20

        /**
         * The decoded blocks' cap on a heap of [maxHeap] bytes: an eighth of it, at most [DECODED_CAP_BYTES]. T127: a
         * quarter (48 MB of a 192 MB heap) beside ten renders ran a cold view out of heap. Pure, tested.
         */
        fun decodedCapBytes(maxHeap: Long): Long = minOf(DECODED_CAP_BYTES, maxHeap / 8)

        /**
         * How long a map request waits for a tile being rendered before it is told to come back (OnlineTiles.answerWithinMs).
         *
         * This, [CONTOUR_WAIT_MS] and [OSM_GUARD_MS] were chosen to end before the 10 s after which MapLibre's own client gave a
         * request up. Since T586 it waits much longer ([io.github.jasondorjeshort.dystopo.app.MapHttp]), so the 10 s bind them no more. They are
         * kept: an answer "not yet" frees the worker and starts the app's own recovery (the reload once the renders are done, the
         * stall recovery of map tiles), where a longer wait would keep the map from coming to rest. What a longer one gains is not measured.
         */
        const val ANSWER_WITHIN_MS = 9_000L

        /**
         * T85: how long a contour tile waits for its DEM tiles before it answers "not yet" (503). Shorter than
         * [ANSWER_WITHIN_MS]: the tracing and the queue for a generation slot come on top, and the whole was to stay
         * under the 10 s that MapLibre's client waited then. T88: 7 s and 9 s, from 6 s and 8 s. A 503 costs a style reload once the renders are done, which blanks the map for 2 to 5 s
         * on the emulator (MapLibre did not ask for a 503 tile again by itself in any T88 trace), while a cold
         * view's renders end 5 to 9 s after the request; with requests no longer queued behind the server's fixed
         * pools ([io.github.jasondorjeshort.dystopo.app.LocalServer] wait pool) the wait starts when the request
         * arrives, and a release build traced a contour tile in about 0.6 s.
         */
        const val CONTOUR_WAIT_MS = 7_000L

        /** T88: a refresh for tiles that were not ready waits this long after the last render finished (renders finish in bursts). */
        const val REFRESH_SETTLE_MS = 300L

        /** T88: a range read with no byte for this long (or no connection for [RANGE_CONNECT_MS]) is dropped and retried. */
        const val RANGE_STALL_MS = 4_000L
        const val RANGE_CONNECT_MS = 5_000

        /**
         * T123: OpenFreeMap's stall guard ([ofmGet]): an attempt fails with no connection in [OSM_CONNECT_MS] or no byte
         * for [OSM_STALL_MS]; a second attempt, [OSM_RETRY_DELAY_MS] later, only when its stall would still end within
         * [OSM_GUARD_MS] of the first (for the 9 s see [ANSWER_WITHIN_MS]). A host that accepts and never answers, or a
         * dropped connection, gives up after about 8.5 s; a tile answers in well under a second when the link is alive.
         */
        const val OSM_STALL_MS = 4_000L
        const val OSM_CONNECT_MS = 4_000
        const val OSM_ATTEMPTS = 2
        const val OSM_RETRY_DELAY_MS = 500L
        const val OSM_GUARD_MS = 9_000L

        /** T123: whether [ofmGet] makes another attempt after [attempts] failed ones, [elapsedMs] after the first began. Pure, tested. */
        fun ofmRetries(attempts: Int, elapsedMs: Long): Boolean =
            attempts < OSM_ATTEMPTS && elapsedMs + OSM_RETRY_DELAY_MS + OSM_STALL_MS <= OSM_GUARD_MS

        /**
         * T123: [template] (OpenFreeMap's tile URL) with its scheme and host replaced by [base] (`http://10.0.2.2:8753`, a
         * trailing slash or path ignored); [template] itself when [base] is null or blank. Pure, tested.
         */
        fun withOsmBase(template: String, base: String?): String {
            if (base.isNullOrBlank()) return template
            val origin = Regex("^[a-zA-Z][a-zA-Z0-9+.-]*://[^/]+").find(base.trim())?.value ?: throw IllegalArgumentException("not an http(s) URL: $base")
            val rest = Regex("^[a-zA-Z][a-zA-Z0-9+.-]*://[^/]+").replace(template, "")
            return origin + rest
        }

        /**
         * T88: how long a render at the view's zoom waits for coarse renders in flight, and for them to be asked for.
         * 1.5 s: the coarse reads (a few 0.4 MB overview blocks) get the link to themselves for their first part; with
         * 3 s the view's own renders started late on a fast link, and without any hold the coarse contours came no
         * earlier than the fine ones on a slow one (measurements in docs/PLANNING.md, T88).
         */
        const val COARSE_FIRST_MS = 1_500L
        const val COARSE_GRACE_MS = 250L

        /** MapLibre Native's default prefetch zoom delta: with the view at zoom z it also loads tiles of zoom z - 4. */
        const val PREFETCH_ZOOM_DELTA = 4

        /** T83: shown only when the user turned mobile data off for the online map (the default is on). */
        val MOBILE_DATA_OFF = "Online map paused: mobile data is turned off for it in ${io.github.jasondorjeshort.dystopo.app.firstrun.Screens.SETTINGS} › ${io.github.jasondorjeshort.dystopo.app.firstrun.Screens.SOURCES}."

        const val DEFAULT_SESSION_MB = 300L
        const val DEFAULT_SOURCE_CACHE_MB = 512L

        /** T127: the one cache budget's total in bytes (0 until `CacheBudget` sets it); [sourceCacheCapBytes] follows it. */
        @Volatile var budgetTotalBytes = 0L
        private const val TRIM_EVERY_BYTES = 32L shl 20

        /** As the live server: the overview level, halo and blend band of a zoom come from this latitude. */
        const val REFERENCE_LAT = 45.0

        const val OFM_TILEJSON = "https://tiles.openfreemap.org/planet"

        /** T572a: the TileJSON of a stand-in for the whole vector source (a [base] ending in `/planet`); null: the public host's. */
        fun standInTilejson(base: String?): String? = base?.trim()?.takeIf { it.endsWith("/planet") }
        val OSM_IDS = listOf("osm", "openmaptiles", "openfreemap")

        fun gunzip(bytes: ByteArray): ByteArray = OnlineFetcher.gunzipIfNeeded(bytes)

        /**
         * T85: the contour plan options for contour tile z/x/y made over [online]'s DEM. When the phone renders the
         * terrain itself and no pack's DEM overlaps the tile, it reads the DEM at the zoom the hillshade is rendered
         * at (the tile's own DEM zoom, at most [maxZoom]) and averages it down to its grid
         * ([ContourTileOptions.sampleAtDemZoom]): the coarser zooms the plans sampled before shared no COG blocks
         * with the hillshade's tiles. Packs and a configured server keep [base] unchanged. T88: a tile a DEM pack's
         * bounds overlap reads the same way, taking the pack's tiles where the pack has them ([contourPyramid]); it
         * was made as before T85, with whole halo rings of coarse DEM tiles, and on a fresh emulator the device
         * tour's z8 view (24 such renders of 40 to 75 s each in a debug build) never went idle within 30 s.
         * T98: with a configured server, a tile a pack's bounds overlap reads at least at the pack's first zoom
         * ([OnlineTiles.serverContourOptions]); the direct path above already reads at or below the pack's zooms.
         */
        fun contourOptions(base: ContourTileOptions, online: OnlineTiles?, z: Int, x: Int, y: Int): ContourTileOptions {
            if (online == null) return base
            if (online.fetcher.server != SERVER) return online.serverContourOptions(base, z, x, y)
            val d = OnlineService.get().direct
            val options = base.copy(sampleAtDemZoom = d.maxZoom)
            return if (ContourTiles.plan(z, x, y, options).readZoom in DEM_MIN_ZOOM..d.maxZoom) options else base
        }

        /**
         * T88: the tiles of zoom [k] that [DemPyramid.window] reads to synthesize deeper tile [t] (bilinear from zoom
         * [k], as [synthesize] does): the ancestor and, where the edge samples reach past it, the neighbours on that side.
         */
        fun synthesisSources(t: TileId, k: Int): List<TileId> {
            val dz = t.z - k
            if (dz <= 0) return listOf(t)
            val scale = (1 shl dz).toDouble()
            val maxPx = (256L shl k) - 1
            fun range(tile: Int): IntRange {
                val lo = floor((tile * 256L + 0.5) / scale - 0.5).toLong().coerceIn(0L, maxPx)
                val hi = (floor((tile * 256L + 255.5) / scale - 0.5).toLong() + 1).coerceIn(0L, maxPx)
                return (lo / 256).toInt()..(hi / 256).toInt()
            }
            return range(t.y).flatMap { y -> range(t.x).map { x -> TileId(k, x, y) } }
        }

        /** T88: a DEM tile of the window [contourWindow] resolved on this thread failed (offline, ...): the tile must not be kept. */
        private val windowIncomplete = ThreadLocal<Boolean>()

        /** T88: the halo tiles the contour tile made on this thread left out ([haloSkipped]); null while not collecting. */
        private val skippedHalo = ThreadLocal<MutableList<Triple<Int, Int, Int>>?>()

        /** T88: collects, on this thread, the halo tiles [contourWindow] leaves out while [block] makes a contour tile. */
        fun <T> collectSkippedHalo(block: () -> T): Pair<T, List<Triple<Int, Int, Int>>> {
            val list = ArrayList<Triple<Int, Int, Int>>()
            skippedHalo.set(list)
            try {
                return block() to list.distinct()
            } finally {
                skippedHalo.set(null)
            }
        }

        /** T88: what [haloSkipped] says for contour tile z/x/y of [online], or empty when it is not made from the direct sources. */
        fun haloSkippedFor(online: OnlineTiles, base: ContourTileOptions, z: Int, x: Int, y: Int): List<Triple<Int, Int, Int>> {
            val options = contourOptions(base, online, z, x, y)
            if (online.fetcher.server != SERVER || options.sampleAtDemZoom == null) return emptyList()
            return OnlineService.get().direct.haloSkipped(ContourTiles.plan(z, x, y, options)) { t -> online.packCoversDem(t.z, t.x, t.y) }
        }

        /**
         * T85: the DEM window [OnlineTiles] fetches before it generates contour tile z/x/y: the plan's
         * [ContourTilePlan.readWindow]; none when [contourPyramid] reads the direct sources (it decides per tile).
         */
        fun prefetchPlan(online: OnlineTiles, base: ContourTileOptions, z: Int, x: Int, y: Int): ContourTilePlan {
            val options = contourOptions(base, online, z, x, y)
            val read = ContourTiles.plan(z, x, y, options).readWindow
            // One cell: OnlineTiles prefetches nothing for a single tile; [contourPyramid] fetches and waits itself.
            // T98: a server's window read at a pack's first zoom is prefetched like any other.
            return if (online.fetcher.server != SERVER || options.sampleAtDemZoom == null) read else read.copy(gridTileSize = 1, halo = 0)
        }

        /**
         * T85: the pyramid contour tile z/x/y of [online] samples with direct sources ([contourOptions] chose the
         * hillshade's zoom): the tiles of its read window resolved at once ([DirectSources.contourWindow]); ancestors
         * only from the online cache. Null otherwise (the plain online pyramid, as before).
         */
        fun contourPyramid(online: OnlineTiles, options: ContourTileOptions, z: Int, x: Int, y: Int, lenient: Boolean = false, pick: io.github.jasondorjeshort.dystopo.app.PickedTile? = null): io.github.jasondorjeshort.dystopo.tiles.DemPyramid? {
            if (online.fetcher.server != SERVER || options.sampleAtDemZoom == null) return null
            val d = OnlineService.get().direct
            val plan = ContourTiles.plan(z, x, y, options)
            // Only a tile that waited too long counts toward the reload after rendering (OnlineService), so MapLibre
            // asks for it again; one refused because the view moved on would make every reload refuse it again.
            windowIncomplete.set(false)
            // T568: a tile the phone holds is read as the pick has it, an area's own among them.
            val window = d.contourWindow(plan, lenient, packHas = { t -> pick?.from?.at(t.z, t.x, t.y) != null || online.packCoversDem(t.z, t.x, t.y) }) { online.notReady.incrementAndGet() }
            if (windowIncomplete.get() == true) online.noteIncomplete() // made, served, not kept
            if (pick != null) return online.surface(pick) { tz, tx, ty -> window[TileId(tz, tx, ty)] }.pyramid
            return io.github.jasondorjeshort.dystopo.tiles.DemPyramid(DEM_MIN_ZOOM, d.maxZoom, io.github.jasondorjeshort.dystopo.app.TileService.demDecoder(), cacheTiles = 16) { tz, tx, ty ->
                // T88: a DEM pack's tile where the pack has it (a contour tile across the pack's edge joins its contours).
                window[TileId(tz, tx, ty)] ?: online.packDem(tz, tx, ty) ?: if (tz < plan.readZoom) d.held.readKey(d.demKey(tz, tx, ty)) else null
            }
        }

        /**
         * T85: contour tile z/x/y when the view does not need it at its own zoom (neither the view's zoom nor
         * MapLibre's fallback zoom: a tile asked for while the camera moved, or a parent MapLibre keeps): made by
         * [generate] from the DEM tiles already made or in view, the rest NaN, and not kept in the online cache,
         * so a later view at that zoom makes it whole. Never a lasting "not ready", so the map can finish loading.
         * Null when the tile is one the view needs (or not a direct-sources tile): the caller takes the usual path.
         */
        fun staleContour(online: OnlineTiles, base: ContourTileOptions, z: Int, x: Int, y: Int, pick: io.github.jasondorjeshort.dystopo.app.PickedTile? = null, generate: (io.github.jasondorjeshort.dystopo.tiles.DemPyramid, ContourTileOptions) -> ByteArray): ByteArray? {
            if (online.fetcher.server != SERVER) return null // T98: a server's options can set sampleAtDemZoom too
            val options = pick?.from?.options ?: contourOptions(base, online, z, x, y)
            if (options.sampleAtDemZoom == null || pick == null && online.packCoversContour(z, x, y)) return null
            val d = OnlineService.get().direct
            if (d.atViewZoom(z)) return null
            val pyramid = contourPyramid(online, options, z, x, y, lenient = true, pick = pick) ?: return null
            d.contourPartial.incrementAndGet()
            return generate(pyramid, options)
        }
    }
}

/**
 * The sources' HTTP on the phone ([SourceIo.http]): every request through [CleartextPolicy] (redirects checked
 * hop by hop), at most [DirectSources.MAX_RANGE_REQUESTS] at once (T355: the public vector source's requests hold their
 * own permits instead, [OfmLimiter]), counted against the session cap, named by [userAgent]. No route
 * or no DNS is a [SourceOffline] (not retried); the cap a [SourceCapReached].
 */
class PhoneSourceHttp(private val owner: DirectSources) : SourceHttp {
    /** Every byte read from the sources this session. */
    val bytes = AtomicLong()
    /** T152: the bytes of [bytes] read while an area download ran ([DirectSources.exempt]): not counted against the cap. */
    val exemptBytes = AtomicLong()
    /** T152: the bytes counted against the session cap. */
    val sessionBytes: Long get() = bytes.get() - exemptBytes.get()
    val requests = AtomicLong()
    val inFlight = AtomicLong()
    val offline = AtomicLong()
    /** Milliseconds requests spent waiting for a permit, and on the network (summed over threads). */
    val waitMs = AtomicLong()
    val netMs = AtomicLong()
    private val permits = Semaphore(DirectSources.MAX_RANGE_REQUESTS)

    /** T88: range reads that stalled ([DirectSources.RANGE_STALL_MS] with no byte) and were given up for a retry ([SourceIo] retries I/O errors). */
    val stalls = AtomicLong()

    /**
     * T88: a range read fails after [DirectSources.RANGE_STALL_MS] without a byte (the socket's read timeout, which is per
     * read, not for the whole body) and is retried at once. On the emulator one read in five sat for 5 to 10 s while the
     * same size took 0.4 s on another connection; waiting two minutes for those held whole renders up.
     */
    override fun range(url: String, offset: Long, length: Int): SourceReply {
        val target = owner.demBase?.let { DirectSources.withOsmBase(url, it) } ?: url // T155: the stall hook, debug builds only
        val host = hostOf(target)
        // T155: a host whose reads all stall is not asked again for each block; one read every probe interval finds out it answers again.
        if (!breaker.admit(host, System.currentTimeMillis())) throw SourceStalled("$host is not answering (its reads stall); asked again every ${StallBreaker.PROBE_MS / 1000} s")
        return try {
            send(target, DirectSources.RANGE_STALL_MS, DirectSources.RANGE_CONNECT_MS) { it.setRequestProperty("Range", "bytes=$offset-${offset + length - 1}") }.also {
                breaker.answered(host, System.currentTimeMillis())
                // T155: the first read that answers after a stall tells the recovery the sources are back.
                if (stalledSinceAnswer.compareAndSet(true, false)) {
                    answeredAfterStall.incrementAndGet()
                    owner.onSourcesAnswered?.let { cb -> runCatching { cb() } }
                }
            }
        } catch (e: java.net.SocketTimeoutException) {
            stalls.incrementAndGet()
            stalledSinceAnswer.set(true)
            breaker.stalled(host, System.currentTimeMillis())
            throw e
        }
    }

    private fun hostOf(url: String): String = url.substringAfter("://").substringBefore('/')

    /** T155: a range read stalled and none has answered since; reads that answered right after a stall. */
    private val stalledSinceAnswer = java.util.concurrent.atomic.AtomicBoolean()
    val answeredAfterStall = AtomicLong()

    /** T155: the hosts whose reads all stall ([StallBreaker]). */
    val breaker = StallBreaker()

    /** T123: OpenFreeMap requests that got no connection or no byte within the stall guard ([DirectSources.OSM_STALL_MS]). */
    val osmStalls = AtomicLong()

    /**
     * T123: one attempt of an OpenFreeMap request under the stall guard ([DirectSources.ofmRetries] decides on another).
     * T355: without one of [permits]: the caller holds the public vector source's own ([DirectSources.ofmLimits]).
     */
    fun ofm(url: String): SourceReply = try {
        send(url, DirectSources.OSM_STALL_MS, DirectSources.OSM_CONNECT_MS, gated = false) {}
    } catch (e: java.net.SocketTimeoutException) {
        osmStalls.incrementAndGet()
        throw e
    }

    override fun get(url: String, timeoutMs: Long): SourceReply = send(url, timeoutMs) {}

    /** T355: sent with every request: the app and its version (the public vector source's terms ask for it). */
    val userAgent: String = DirectSources.userAgent(io.github.jasondorjeshort.dystopo.app.BuildConfig.VERSION_NAME)

    private fun send(start: String, timeoutMs: Long, connectTimeoutMs: Int = 15_000, gated: Boolean = true, prepare: (HttpURLConnection) -> Unit): SourceReply {
        if (!owner.exempting && sessionBytes >= owner.sessionCapBytes) {
            owner.capReachedAt = System.currentTimeMillis()
            throw SourceCapReached(owner.capMessage())
        }
        if (owner.blockedOnMobile()) {
            owner.blockedOnMobileAt = System.currentTimeMillis()
            throw SourceOffline(DirectSources.MOBILE_DATA_OFF, null)
        }
        val queued = System.nanoTime()
        if (gated) permits.acquire()
        val started = System.nanoTime()
        waitMs.addAndGet((started - queued) / 1_000_000)
        inFlight.incrementAndGet()
        try {
            var url = start
            repeat(5) {
                requests.incrementAndGet()
                var reused = false
                val conn = CleartextPolicy.open(url)
                conn.connectTimeout = connectTimeoutMs
                conn.readTimeout = timeoutMs.toInt()
                conn.useCaches = false
                conn.setRequestProperty("User-Agent", userAgent)
                prepare(conn)
                try {
                    try {
                        conn.connect()
                    } catch (e: IOException) {
                        if (e is UnknownHostException || e is ConnectException || e is NoRouteToHostException) {
                            offline.incrementAndGet()
                            throw SourceOffline("${e.javaClass.simpleName}: ${e.message}", e)
                        }
                        throw e
                    }
                    CleartextPolicy.redirectTarget(conn)?.let { next ->
                        url = next
                        return@repeat
                    }
                    val status = conn.responseCode
                    val body = if (status in 200..299) conn.inputStream.use { it.readBytes() } else ByteArray(0)
                    bytes.addAndGet(body.size.toLong())
                    if (owner.exempting) exemptBytes.addAndGet(body.size.toLong()) // T152
                    // HttpURLConnection asks for gzip and undoes it itself. T88: a body read to its end leaves the
                    // connection to the pool (keep-alive): the next range read to the same host skips the TCP and
                    // TLS handshakes and slow start; disconnect() closed it after every request.
                    reused = true
                    // T355: a 429 (or a 503) says when to ask again; the public vector source's limiter obeys it.
                    val retryAfter = if (status == 429 || status == 503) conn.getHeaderField("Retry-After") else null
                    return SourceReply(status, body, retryAfter?.let { mapOf(OfmLimiter.RETRY_AFTER to it) } ?: emptyMap())
                } finally {
                    if (!reused) conn.disconnect()
                }
            }
            throw IOException("too many redirects from $start")
        } finally {
            netMs.addAndGet((System.nanoTime() - started) / 1_000_000)
            inFlight.decrementAndGet()
            if (gated) permits.release()
        }
    }
}

/**
 * T88: the session's timeline in milliseconds from its first event (`GET /firstrun/direct` `timeline`, and logcat tag
 * `DystopoDirect` as `trace <ms> <event>` for release builds): DEM renders queued (`dem?`), started (`dem>`) and done
 * (`dem. <ms>`), cold source reads (`read <file> <KB> <ms>`), the map's DEM tiles asked for (`d?`) and answered (`d200`,
 * `d503`), contour tiles asked for (`c?`) and answered (`c200` with bytes, `c200p` partial, `c503`), and the style
 * reloads for tiles answered 503 (`refresh`). The first [CAP] events, which is the cold first view the 15 s target is about.
 *
 * T106 (the privacy rule: nothing reveals where a user is without need): a release build writes the lines [redact]ed,
 * with the zoom and the timings but no tile column or row and no source file name (a 3DEP cell names a one-degree
 * square), so the release timeline still says where a cold view's seconds go while logcat, which `adb logcat` and a bug
 * report read, says nothing of where the phone looked. Debug builds keep the whole lines, in logcat and in the route.
 */
object DirectTrace {
    const val CAP = 800
    private val events = ArrayList<String>()
    @Volatile private var start = 0L

    /** T527: the map's DEM tiles and the contour tiles answered "not ready" (503), every one (the timeline keeps [CAP] events). */
    private val d503 = java.util.concurrent.atomic.AtomicLong()
    private val c503 = java.util.concurrent.atomic.AtomicLong()

    fun notReadyJson(): Map<String, Any?> = linkedMapOf("dem" to d503.get(), "contours" to c503.get())

    fun mark(event: String) {
        if (event.startsWith("d503 ")) d503.incrementAndGet() else if (event.startsWith("c503 ")) c503.incrementAndGet()
        val now = android.os.SystemClock.elapsedRealtime()
        val line = synchronized(events) {
            if (start == 0L) start = now
            if (events.size >= CAP) return
            "${now - start} $event".also { events += it }
        }
        // Release builds have no debug routes: logcat carries the lines, without the places (T106).
        Log.i(DirectSources.TAG, "trace " + if (io.github.jasondorjeshort.dystopo.app.BuildConfig.DEBUG) line else redact(line))
    }

    fun json(): Map<String, Any?> = synchronized(events) { mapOf("startElapsedMs" to start, "events" to events.size, "lines" to events.toList()) }

    private val tile = Regex("""(?<![\w/])(\d{1,2})/\d+/\d+(?![\w/])""")
    private val read = Regex("""(?<!\w)read \S+""")

    /** T106: [line] without places: `12/661/1442` becomes `12/-/-`, `read <file>` becomes `read -`. Pure, tested. */
    fun redact(line: String): String = read.replace(tile.replace(line) { "${it.groupValues[1]}/-/-" }, "read -")
}

internal fun logDirect(message: String) = Log.i(DirectSources.TAG, message)

/**
 * T155: source hosts whose range reads all stall. A read stalls after [DirectSources.RANGE_STALL_MS] without a byte and
 * [SourceIo] tries it four times, so against a host that accepts and never answers each block cost about 18 s and held
 * one of the [DirectSources.MAX_RANGE_REQUESTS] permits, which OpenFreeMap's tiles share: on the emulator a stalled view's
 * renders took over three minutes to fail and the vector map stayed blank meanwhile. After [TRIP_STALLS] stalls in a
 * row with no read answering for [TRIP_QUIET_MS], the host is open: its reads fail at once ([SourceStalled]), but one
 * read every [PROBE_MS] goes through, and the first that answers closes it. A healthy link whose reads stall now and
 * then (T88: one in five on the emulator) has answers in between and never opens. Pure, tested.
 */
class StallBreaker {
    private class Host(var stallsInRow: Int = 0, var lastAnswerAt: Long = 0L, var open: Boolean = false, var probeAt: Long = 0L)

    private val hosts = HashMap<String, Host>()

    /** Times a host opened, reads refused at once, probes let through while open. */
    var opened = 0L
        private set
    var refused = 0L
        private set
    var probes = 0L
        private set

    /** Whether a read of [host] may go to the network at [now] (false: fail it at once). */
    @Synchronized
    fun admit(host: String, now: Long): Boolean {
        val h = hosts[host] ?: return true
        if (!h.open) return true
        if (now - h.probeAt >= PROBE_MS) {
            h.probeAt = now
            probes++
            return true
        }
        refused++
        return false
    }

    @Synchronized
    fun answered(host: String, now: Long) {
        val h = hosts.getOrPut(host) { Host() }
        h.stallsInRow = 0
        h.lastAnswerAt = now
        h.open = false
    }

    @Synchronized
    fun stalled(host: String, now: Long) {
        val h = hosts.getOrPut(host) { Host() }
        h.stallsInRow++
        if (!h.open && h.stallsInRow >= TRIP_STALLS && now - h.lastAnswerAt >= TRIP_QUIET_MS) {
            h.open = true
            h.probeAt = now
            opened++
        }
    }

    @Synchronized
    fun openHosts(): List<String> = hosts.filterValues { it.open }.keys.sorted()

    @Synchronized
    fun json(): Map<String, Any?> = linkedMapOf("open" to hosts.filterValues { it.open }.size, "opened" to opened, "refused" to refused, "probes" to probes, "probeMs" to PROBE_MS)

    companion object {
        const val TRIP_STALLS = 6
        const val TRIP_QUIET_MS = 15_000L
        const val PROBE_MS = 2_000L
    }
}

/**
 * T355: the public vector source's requests at once and its `Retry-After`, by the source's terms (read 2026-11-24): an
 * offline download's requests ([run] with `download`) take one of [downloads] permits, [DirectSources.OFM_DOWNLOAD_PARALLEL]
 * for every download together; a map view's take one of [views], their own, so a view never waits behind a download. A
 * 429, or a 503 with `Retry-After`, holds the source until the time it names ([holdUntil]; [DEFAULT_RETRY_AFTER_MS]
 * without one, at most [MAX_RETRY_AFTER_MS]): before then a download waits ([call]; a hold longer than
 * [MAX_DOWNLOAD_WAIT_MS] fails its tile at once, and the download's own stall and resume rules take over) and a view is
 * answered 429 at once without a request (its stall guard, [OSM_GUARD_MS], would not outlast a hold). Counters for
 * `GET /online` › `direct.publicVector`. Pure, tested (`OfmLimiterTest`).
 */
class OfmLimiter(
    val views: Int = DirectSources.OFM_VIEW_PARALLEL,
    val downloads: Int = DirectSources.OFM_DOWNLOAD_PARALLEL,
    private val clock: () -> Long = System::currentTimeMillis,
    private val sleep: (Long) -> Unit = { Thread.sleep(it) },
) {
    /** One kind of request: its permits and counters (in flight now, the most seen at once, requests, ms waited for a permit). */
    class Lane(val limit: Int) {
        internal val permits = Semaphore(limit, true)
        val inFlight = java.util.concurrent.atomic.AtomicInteger()
        val maxInFlight = java.util.concurrent.atomic.AtomicInteger()
        val requests = AtomicLong()
        val waitMs = AtomicLong()
        val waiting = java.util.concurrent.atomic.AtomicInteger()

        fun json(): Map<String, Any?> = linkedMapOf(
            "limit" to limit, "inFlight" to inFlight.get(), "maxInFlight" to maxInFlight.get(), "waiting" to waiting.get(),
            "requests" to requests.get(), "waitMs" to waitMs.get(),
        )
    }

    val download = Lane(downloads)
    val view = Lane(views)

    /** Wall clock ms until which the source asked not to be asked ([RETRY_AFTER]); 0: no hold. */
    @Volatile var holdUntil = 0L
        private set
    /** Answers that set a hold, download waits for one, requests refused at once because of one. */
    val holds = AtomicLong()
    val heldWaits = AtomicLong()
    val heldRefused = AtomicLong()

    /** Runs [block] (one request and its attempts) holding a permit of [download]'s lane or the view lane's. */
    fun <T> run(download: Boolean, block: () -> T): T {
        val lane = if (download) this.download else view
        val queued = clock()
        lane.waiting.incrementAndGet()
        try {
            lane.permits.acquire()
        } finally {
            lane.waiting.decrementAndGet()
        }
        lane.waitMs.addAndGet(clock() - queued)
        lane.requests.incrementAndGet()
        lane.maxInFlight.accumulateAndGet(lane.inFlight.incrementAndGet(), ::maxOf)
        try {
            return block()
        } finally {
            lane.inFlight.decrementAndGet()
            lane.permits.release()
        }
    }

    /**
     * One attempt of a request through [send], obeying a hold: a download waits it out and asks again after a 429 (at
     * most [MAX_THROTTLED] times), a view gets a 429 back at once. The reply is [send]'s, or a 429 made here ([HELD]).
     */
    fun call(download: Boolean, send: () -> SourceReply): SourceReply {
        var throttled = 0
        while (true) {
            if (!admit(download)) return SourceReply(429, ByteArray(0), mapOf(HELD to "1"))
            val reply = send()
            val header = reply.headers[RETRY_AFTER]
            if (reply.status != 429 && !(reply.status == 503 && header != null)) return reply
            hold(header)
            if (!download || ++throttled > MAX_THROTTLED) return reply
        }
    }

    /** True to send now; a download sleeps out a hold of at most [MAX_DOWNLOAD_WAIT_MS] first. */
    private fun admit(download: Boolean): Boolean {
        while (true) {
            val left = holdUntil - clock()
            if (left <= 0) return true
            if (!download || left > MAX_DOWNLOAD_WAIT_MS) {
                heldRefused.incrementAndGet()
                return false
            }
            heldWaits.incrementAndGet()
            sleep(left)
        }
    }

    /** A 429 (or a 503 with [RETRY_AFTER]) answered now with [header]: the source is held until then. */
    fun hold(header: String?) {
        val now = clock()
        val until = now + retryAfterMs(header, now)
        synchronized(this) { if (until > holdUntil) holdUntil = until }
        holds.incrementAndGet()
    }

    fun json(): Map<String, Any?> = linkedMapOf(
        "downloads" to download.json(), "views" to view.json(),
        "retryAfter" to linkedMapOf("holdLeftMs" to maxOf(0L, holdUntil - clock()), "holds" to holds.get(), "waits" to heldWaits.get(), "refused" to heldRefused.get()),
    )

    companion object {
        /** The reply header [SourceReply.headers] carries `Retry-After` under ([PhoneSourceHttp] sets it on a 429 or a 503). */
        const val RETRY_AFTER = "retry-after"
        /** Marks a 429 made here, without a request. */
        const val HELD = "x-dystopo-held"
        const val DEFAULT_RETRY_AFTER_MS = 30_000L
        const val MAX_RETRY_AFTER_MS = 3_600_000L
        const val MAX_DOWNLOAD_WAIT_MS = 120_000L
        const val MAX_THROTTLED = 3

        /** `Retry-After` [header] (seconds, or an HTTP date) as ms from [now]; [DEFAULT_RETRY_AFTER_MS] when absent or unreadable. Pure, tested. */
        fun retryAfterMs(header: String?, now: Long): Long {
            val h = header?.trim().orEmpty()
            val ms = h.toLongOrNull()?.let { it * 1000 }
                ?: runCatching {
                    java.text.SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss zzz", java.util.Locale.US).apply { timeZone = java.util.TimeZone.getTimeZone("GMT") }.parse(h)!!.time - now
                }.getOrNull()
                ?: DEFAULT_RETRY_AFTER_MS
            return ms.coerceIn(0L, MAX_RETRY_AFTER_MS)
        }
    }
}

/**
 * T155: DEM renders that failed on the network (a range read that stalled or dropped: an [IOException]), remembered for
 * [ttlMs] so the next request for the same tile fails at once instead of stalling again. The online fetcher keeps the
 * same 30 s memo for the map's own DEM requests; a contour tile's DEM tiles bypass the fetcher ([DirectSources.contourWindow]),
 * and without this each style reload asked for them again, waited 7 s, answered 503 and brought another reload, every
 * 20 to 25 s for as long as the source stalled. The stall recovery ([OnlineService.stalledDem]) forgets a tile before it
 * renders it again, and everything once a source answers again. Pure, tested.
 */
class FailedRenders(val ttlMs: Long = 30_000L, private val capacity: Int = 1024) {
    private val until = LinkedHashMap<String, Long>()

    /** Requests failed at once because their render failed within [ttlMs]. */
    var blocked = 0L
        private set

    @Synchronized
    fun failed(key: String, now: Long) {
        until.remove(key)
        until[key] = now + ttlMs
        while (until.size > capacity) until.remove(until.keys.first())
    }

    /** True (and counted) when [key]'s render failed within [ttlMs] of [now]. */
    @Synchronized
    fun isBlocked(key: String, now: Long): Boolean {
        val u = until[key] ?: return false
        if (now >= u) {
            until.remove(key)
            return false
        }
        blocked++
        return true
    }

    @Synchronized
    fun forget(key: String) {
        until.remove(key)
    }

    @Synchronized
    fun clear(): Int = until.size.also { until.clear() }

    @Synchronized
    fun size(now: Long): Int = until.values.count { it > now }
}
