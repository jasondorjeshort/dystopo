package io.github.jasondorjeshort.dystopo.app.online

import io.github.jasondorjeshort.dystopo.app.HeldTile
import io.github.jasondorjeshort.dystopo.app.Pack
import io.github.jasondorjeshort.dystopo.app.PackSet
import io.github.jasondorjeshort.dystopo.app.PickedTile
import io.github.jasondorjeshort.dystopo.app.TileResult
import io.github.jasondorjeshort.dystopo.dem.DepthBlend
import io.github.jasondorjeshort.dystopo.geo.WebMercator
import io.github.jasondorjeshort.dystopo.mvt.MvtDecoder
import io.github.jasondorjeshort.dystopo.mvt.MvtEncoder
import io.github.jasondorjeshort.dystopo.mvt.MvtOverzoom
import io.github.jasondorjeshort.dystopo.mvt.VectorTile
import io.github.jasondorjeshort.dystopo.packs.Holdings
import io.github.jasondorjeshort.dystopo.packs.PackBounds
import io.github.jasondorjeshort.dystopo.tiles.ContourTileOptions
import io.github.jasondorjeshort.dystopo.tiles.ContourTiles
import io.github.jasondorjeshort.dystopo.tiles.DemPyramid
import io.github.jasondorjeshort.dystopo.tiles.ImageDecoder
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.concurrent.TimeUnit
import kotlin.math.floor

/**
 * The online half of [io.github.jasondorjeshort.dystopo.app.TileService] for one opened [PackSet]:
 * every tile the active pack does not cover comes from the server through [fetcher] (disk cache first).
 *
 * - DEM: a tile is the pack's when it lies inside the pack's bounds at or above the pack's lowest
 *   zoom (deeper tiles are synthesized from the pack as before, so a pack area never needs the network);
 *   anywhere else it is fetched (`/dem/z/x/y.png`, zooms [DEM_MIN_ZOOM] to [DEM_MAX_ZOOM]).
 * - OSM: the same rule with the vector pack (`/osm`, up to [OSM_MAX_ZOOM]); vector tiles arrive
 *   gunzipped. Glyphs missing on the device come from `/glyphs`.
 * - Contours are generated on the device exactly like pack contours ([ContourTiles] through a
 *   [DemPyramid]); the pyramid reads pack tiles where the pack covers and fetched tiles elsewhere, so
 *   contour tiles across a pack edge join; such a tile reads at least at the pack's first zoom (T98,
 *   [serverContourOptions]), so the pack answers its part when the server does not. The DEM tiles a contour tile
 *   needs are fetched in parallel first. A contour tile is disk-cached only when every DEM tile it needed was there: one made while a
 *   fetch failed (offline) is served but not kept, and the pyramid is rebuilt when the server comes back.
 */
class OnlineTiles(
    val packs: PackSet,
    val fetcher: OnlineFetcher,
    private val service: OnlineService,
    private val decoder: ImageDecoder,
    /** The contour disk-cache version without the pack identity (online contours do not depend on the pack). */
    private val contourVersion: String,
    private val contourOptions: ContourTileOptions = ContourTileOptions(units = io.github.jasondorjeshort.dystopo.app.AppSettings.units), // T33: units preference
    /**
     * T80: answer within this long or say "not yet" (503). With the phone rendering terrain itself a cold DEM or
     * contour tile takes long, and MapLibre's client gave up after 10 s then (T586: [io.github.jasondorjeshort.dystopo.app.MapHttp] waits longer). MapLibre asks
     * again for neither a tile that timed out nor one answered 503 while it stays in view; after a 503 the app reloads the
     * style once the tile is made (the work goes on in the background). Null: wait as before.
     */
    private val answerWithinMs: Long? = null,
) {
    /** A tile whose data is still being fetched or rendered ([answerWithinMs]); the loopback server answers 503. */
    class NotReady(message: String) : RuntimeException(message)

    /** Requests answered 503 because their tile was not ready within [answerWithinMs]. */
    val notReady = java.util.concurrent.atomic.AtomicLong()

    private fun notReady(what: String): Nothing {
        notReady.incrementAndGet()
        throw NotReady("$what is still being made; try again")
    }
    // ---- coverage ----

    private fun overlaps(p: Pack, z: Int, x: Int, y: Int): Boolean = tileOverlaps(bounds(p), z, x, y)

    private fun bounds(p: Pack): PackBounds = p.header.let { h -> PackBounds(h.minLon, h.minLat, h.maxLon, h.maxLat) }

    private fun inside(p: Pack, z: Int, x: Int, y: Int): Boolean {
        val h = p.header
        return WebMercator.xToLon(x.toDouble(), z) >= h.minLon && WebMercator.xToLon(x + 1.0, z) <= h.maxLon &&
            WebMercator.yToLat(y + 1.0, z) >= h.minLat && WebMercator.yToLat(y.toDouble(), z) <= h.maxLat
    }

    /** True when the DEM pack answers tile z/x/y (stored, or synthesized from its ancestors). */
    fun packCoversDem(z: Int, x: Int, y: Int): Boolean = packs.demFor(z, x, y) != null // T41: any pack

    /**
     * T88: the encoded DEM tile z/x/y the phone holds, or null (direct contour tiles across a pack's edge). T565b: through the
     * door ([held]), so an area's or a browsed tile where it is the better; never the network.
     */
    fun packDem(z: Int, x: Int, y: Int): ByteArray? = here(Holdings.Role.DEM, z, x, y)?.bytes

    private fun here(role: Holdings.Role, z: Int, x: Int, y: Int) = held?.read(role, z, x, y, 0..0)

    // ---- T356: what the phone holds, ranked by depth ----

    /** T356: the tile service's [io.github.jasondorjeshort.dystopo.app.HeldTiles], set when it is made; null until then. */
    @Volatile var held: io.github.jasondorjeshort.dystopo.app.HeldTiles? = null

    /**
     * T356: the online tile cache as a holding of the lookup: a tile is held where the fetcher's cache has it
     * ([OnlineFetcher.hasCached]), its depth the source's stored maximum (the vector source's, the elevation's:
     * [DirectSources.maxZoom] or a server's declared `demMaxZoom`, else the URL range), as `GET /holdings` lists it.
     */
    fun cacheHolding(): Holdings.Holding {
        val direct = fetcher.server == DirectSources.SERVER
        val osm = if (direct) OSM_MAX_ZOOM else (service.info?.get("osmMaxZoom") as? Number)?.toInt() ?: OSM_MAX_ZOOM
        val dem = if (direct) service.direct.maxZoom else (service.info?.get("demMaxZoom") as? Number)?.toInt() ?: DEM_MAX_ZOOM
        return Holdings.Holding(
            "cache", Holdings.Kind.CACHE, Holdings.Stored(0, osm), Holdings.Stored(0, dem), io.github.jasondorjeshort.dystopo.packs.VectorProfile.OPENMAPTILES,
            // T434: a z7 tile inside a roads row is routing data (ADR 0073 layer B), not the map's: no cache holding names it.
            cells = { role, z, x, y -> if (role == Holdings.Role.VECTOR) fetcher.hasCached("osm", "$z/$x/$y.pbf") && !io.github.jasondorjeshort.dystopo.app.areas.RoadsRows.covers(z, x, y) else fetcher.hasCached("dem", "$z/$x/$y.png") },
        )
    }

    // end T356

    fun packCoversOsm(z: Int, x: Int, y: Int): Boolean = packs.osmFor(z, x, y) != null // T41: any pack

    // ---- T341: the world overview's zooms, by Holdings' rule ----

    /**
     * T341 (ADR 0066): the online member as [Holdings.vectorTile] takes it: the vector source's stored maximum (OpenFreeMap's
     * z14 with the phone's own sources, else the server's declared `osmMaxZoom`), whether a fetch may run now (not offline,
     * not paused by Mobile data or the session limit) and the setting `onlineDetail` ([OnlineDetail]). T354: the elevation
     * source's stored maximum joins it: the phone's own reading stores to [DirectSources.maxZoom] (the setting, z12 by
     * default; its z15 is the URL range), a server to its declared `demMaxZoom` (the URL range when it declares none).
     */
    fun onlineMember(): Holdings.Online {
        val direct = fetcher.server == DirectSources.SERVER
        val stored = if (direct) OSM_MAX_ZOOM else (service.info?.get("osmMaxZoom") as? Number)?.toInt() ?: OSM_MAX_ZOOM
        val demStored = if (direct) service.direct.maxZoom else (service.info?.get("demMaxZoom") as? Number)?.toInt() ?: DEM_MAX_ZOOM
        val reason = when {
            fetcher.state == "offline" || !hasNetwork() -> "offline"
            direct -> service.direct.notice()
            else -> null
        }
        return Holdings.Online(stored, reason == null, OnlineDetail.on, reason, demStored)
    }

    @Volatile private var networkAt = Long.MIN_VALUE / 2
    @Volatile private var network = true

    /**
     * T341: the phone has an active network (read at most once a second). The fetcher's state reads `unknown` for a while after
     * a start in airplane mode, and nothing is fetched behind the overview then. T359: the one rule, [OnlineUi.hasNetwork].
     */
    private fun hasNetwork(): Boolean {
        val now = System.currentTimeMillis()
        if (now - networkAt < 1_000) return network
        network = OnlineUi.hasNetwork(orElse = true) // T359: the one rule; no app (a test): let the fetcher decide
        networkAt = now
        return network
    }

    /** T341: the world overview's stored zooms, or null when the phone has none. */
    val overview: Holdings.Overview? get() = packs.world?.header?.let { Holdings.Overview(it.minZoom, it.maxZoom) }

    /**
     * T341: who answers vector tile z/x/y ([Holdings.vectorTile]): a map at its own zooms, the world overview, the online tile
     * kept on the phone, or the network. The cache is looked at only where the rule asks (the overview's zooms, the setting on).
     */
    fun vectorAnswer(z: Int, x: Int, y: Int, member: Holdings.Online = onlineMember()): Holdings.Answer {
        val answering = packs.osmFor(z, x, y)
        val ov = overview
        // T356 (ADR 0066 decision 2): the kept tile answers whatever the setting says; the setting gates the fetch behind only.
        val overviewZoom = ov != null && z in ov.minZoom..ov.maxZoom && member.storedMaxZoom > ov.maxZoom
        val cached = overviewZoom && answering === packs.world && fetcher.hasCached("osm", "$z/$x/$y.pbf")
        return Holdings.vectorTile(z, answering != null && answering !== packs.world, ov, member, cached)
    }

    /** T341: the online vector tile kept on the phone (the cache only, nothing fetched), or null. */
    fun keptOsm(z: Int, x: Int, y: Int): TileResult? {
        val bytes = fetcher.cachedOnly("osm", "$z/$x/$y.pbf")?.let(OnlineFetcher::gunzipIfNeeded) ?: return null
        overviewKept.incrementAndGet()
        servedKept.add("$z/$x/$y.pbf")
        return TileResult(200, "application/x-protobuf", bytes)
    }

    private val behind: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()
    /** T341: the overview's tiles the kept online tile answered for this session (the map draws it: the chip may say so). */
    private val servedKept: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()
    /** T341: the overview's tiles fetched behind it this session (the chip's "from public sources" rather than "viewed earlier"). */
    private val fetchedBehind: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()
    /** T341 counters (`GET /why` `overviewOnline`): fetches started behind the overview, landed, failed, bytes landed; kept tiles served. */
    val behindStarted = java.util.concurrent.atomic.AtomicLong()
    val behindLanded = java.util.concurrent.atomic.AtomicLong()
    val behindFailed = java.util.concurrent.atomic.AtomicLong()
    val behindBytes = java.util.concurrent.atomic.AtomicLong()
    val overviewKept = java.util.concurrent.atomic.AtomicLong()

    /**
     * T341: fetches vector tile z/x/y behind the overview tile answered for it now, on the prefetch pool, once per tile while
     * it is in flight or landed. A failed fetch may be tried again on the next ask; a tile the source does not have is not.
     * T368 (ADR 0066 decision 2): also an elevation tile behind a map ([role] [Holdings.Role.DEM]), where the network stores
     * deeper than the map answering it: on the direct reader's own threads with the phone's own sources (a render), else the
     * prefetch pool. A landed elevation tile joins [BehindRefresh]'s batch: one refresh of the elevation source per settled
     * batch at a camera rest, made without a blank frame ([SeamlessDemRefresh]), after which MapLibre asks again and the tile
     * held in the cache answers (`TileService`'s held tiles rank the cache by the source's stored depth). Vector tiles keep
     * T341's refresh. These are map views (T355: the views' lane, never a download's four); Mobile data and the session limit
     * apply in the fetcher.
     */
    fun fetchBehind(z: Int, x: Int, y: Int, role: Holdings.Role = Holdings.Role.VECTOR) {
        val path = if (role == Holdings.Role.DEM) "$z/$x/$y.png" else "$z/$x/$y.pbf"
        if (!behind.add(path)) return
        BehindRefresh.ask(BehindRefresh.Behind(this, role, z, x, y)) // T602: once the view's picture is whole
    }

    /** T602: the fetch [fetchBehind] asked for did not start: the next view over the tile asks again. */
    internal fun notStarted(z: Int, x: Int, y: Int, role: Holdings.Role) {
        behind.remove(if (role == Holdings.Role.DEM) "$z/$x/$y.png" else "$z/$x/$y.pbf")
    }

    /**
     * T602: starts the fetch [fetchBehind] asked for; [BehindRefresh] calls it when the view has its picture. T628: one that fails for want of the server stays in
     * [behind] while [BehindRefresh.again] holds it for another try; [again]: how many it had.
     */
    internal fun startBehind(z: Int, x: Int, y: Int, role: Holdings.Role, again: Int = 0) {
        val dem = role == Holdings.Role.DEM
        val path = if (dem) "$z/$x/$y.png" else "$z/$x/$y.pbf"
        if (dem) BehindRefresh.dem.started() else {
            behindStarted.incrementAndGet()
            behindFlying.incrementAndGet()
        }
        val wanted = service.direct.viewWants(z, x, y)
        fun failed(f: Fetch) {
            if (dem) BehindRefresh.dem.failed() else behindFailed.incrementAndGet()
            if (f is Fetch.Missing) return
            val away = (f as? Fetch.Unavailable)?.awayMs
            if (away == null || !runCatching { BehindRefresh.again(BehindRefresh.Behind(this, role, z, x, y, again), away, wanted) }.getOrDefault(false)) behind.remove(path)
        }
        fun done() {
            if (dem) BehindRefresh.poke() else behindFlying.decrementAndGet() // after the refresh is asked for, so [vectorsComing] has no gap
        }
        fun land(f: Fetch.Hit): Landing {
            if (dem) service.recordDem(z, x, y, if (f.cached) OnlineService.CACHED else OnlineService.ONLINE) else {
                fetchedBehind.add(path)
                behindLanded.incrementAndGet()
                behindBytes.addAndGet(f.bytes.size.toLong())
            }
            // T602: a refresh only for a tile that draws something else: not for one the phone had, nor for the map's own bytes come again.
            val map = if (dem) held?.mapElevation(z, x, y) else null
            val how = Landing.of(f.bytes, f.cached, map?.bytes)
            if (how == Landing.SAME) held?.find(Holdings.Role.DEM, z, x, y)?.takeIf { it.how == io.github.jasondorjeshort.dystopo.app.HeldTile.How.BROWSED }?.let { service.servedTiles.sameAsMap(it.copy, z, x, y, map!!.copy) }
            return how
        }
        // T341's vector tiles: one refresh of the vector source, coalesced with the stall recovery's; T368's elevation: its own.
        fun toEnd(get: () -> Fetch): Fetch = behindToItsEnd(get, ::land, { how, size -> how.tell(BehindRefresh.dem.takeIf { dem }, service.osmRefresh, System.currentTimeMillis(), size, service::lookAgain) }, ::failed, ::done)
        val fetch = { (if (dem) fetcher.get("dem", path) else fetcher.get("osm", path, OnlineFetcher::gunzipIfNeeded)).also { service.served(if (dem) "dem" else "osm", it) } }
        try {
            service.prefetch {
                // T602: the phone first, through the door, so an area's of any source; read here, not in the views' own lane.
                val there = if (dem) runCatching { held?.heldBehind(z, x, y)?.bytes }.getOrNull() else null
                if (there != null) toEnd { Fetch.Hit(there, cached = true, source = fetcher.serverKey) }
                else if (!dem || fetcher.server != DirectSources.SERVER) toEnd(fetch)
                else try {
                    // T527: queued on the direct request pool; dropped there when the view has moved on (then given back here).
                    service.direct.request(service.direct.viewWants(z, x, y), rank = DirectSources.BEHIND_RANK, block = { toEnd(fetch) }).whenComplete { _, e -> if (e is DirectSources.RequestDropped) failed(Fetch.Unavailable("dropped")) }
                    Fetch.Unavailable("queued")
                } catch (e: Throwable) {
                    failed(Fetch.Unavailable("not queued"))
                    done()
                    Fetch.Unavailable("${e.javaClass.simpleName}: ${e.message}")
                }
            }
        } catch (e: Throwable) { // the pool is closed, or whatever else: counted, and the tile may be asked for again
            android.util.Log.w("OnlineTiles", "a fetch behind did not start", e)
            failed(Fetch.Unavailable("not started"))
            done()
        }
    }

    private val behindFlying = java.util.concurrent.atomic.AtomicInteger()

    /** T602: vector tiles are being fetched behind drawn ones; their refresh is asked for as they land. */
    val vectorsComing: Boolean get() = BehindRefresh.holds(Holdings.Role.VECTOR) || behindFlying.get() > 0

    /** T341: the source (`online`, `cached`, `wider:<zoom>`) of the last vector tiles the network path answered, newest kept ([VECTOR_KEEP]). */
    private val vectorSources = object : LinkedHashMap<String, String>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?) = size > VECTOR_KEEP
    }

    private fun noteVector(path: String, source: String) = synchronized(vectorSources) { vectorSources[path] = source }

    /** T341: how the network path answered vector tile [path] (`z/x/y.pbf`) last, or null. */
    fun vectorSource(path: String): String? = synchronized(vectorSources) { vectorSources[path] }?.substringBefore(':')

    /** T341: the zoom vector tile [path] was last cut from ([WiderZoom]), or null. */
    fun vectorWiderFrom(path: String): Int? = synchronized(vectorSources) { vectorSources[path] }?.substringAfter(':', "")?.toIntOrNull()

    /** T341: `GET /why`'s `overviewOnline`: the setting, the member and the counters. */
    fun overviewJson(): Map<String, Any?> {
        val m = onlineMember()
        return linkedMapOf(
            "onlineDetail" to m.detail, "storedMaxZoom" to m.storedMaxZoom, "allowed" to m.allowed, "notAllowedBecause" to m.reason,
            "overviewZooms" to overview?.let { listOf(it.minZoom, it.maxZoom) },
            "fetchesBehind" to behindStarted.get(), "landed" to behindLanded.get(), "failed" to behindFailed.get(), "bytesLanded" to behindBytes.get(),
            "keptServed" to overviewKept.get(),
        )
    }
    // end T341

    /** True when the contour tile lies wholly inside the DEM pack: the pack path (and its cache) makes it, as without a server. */
    fun packCoversContour(z: Int, x: Int, y: Int): Boolean = packs.demContains(z, x, y) && held?.deeperOver(z, x, y) == null // T41: wholly inside any pack; T356: and no held cell deeper there

    /**
     * T98: the plan options of contour tile z/x/y over a configured server's DEM ([DirectSources.contourOptions] for the
     * phone's own sources). A tile a DEM pack's bounds overlap reads its window at least at the shallowest zoom those
     * packs store ([readFrom]). Its plan samples a coarser zoom below z10 (a z8 tile z7, a z7 tile z6) while region
     * packs start at z8, and the pyramid's tiles above a pack's first zoom come from the server alone: with the server
     * unreachable (the post-wave 13 sweep's device tour, the debug build's default server not running) every z7 and z8
     * contour tile over the Rainier pack was all NaN and drew no line, in about 1 ms once the fetcher was in backoff.
     * Now the pack answers its part offline; online the server's tiles of that zoom fill the rest, as at deeper zooms.
     */
    fun serverContourOptions(base: ContourTileOptions, z: Int, x: Int, y: Int): ContourTileOptions =
        serverContourOptions(base, packs.demPacks.map { bounds(it) to it.header.minZoom }, z, x, y)

    // ---- tiles ----

    fun demTile(z: Int, x: Int, y: Int): TileResult {
        if (z !in DEM_MIN_ZOOM..DEM_MAX_ZOOM) return TileResult.notFound()
        val direct = fetcher.server == DirectSources.SERVER
        val askedAt = System.currentTimeMillis()
        if (direct) DirectTrace.mark("d? $z/$x/$y") // T88
        val f = answerWithinMs?.let { ms ->
            // T88: with the sources read here a request waits on a render; its own pool, not the six prefetch threads.
            // T527: the direct request pool is bounded and queues; a request whose tile left the view by its turn is dropped.
            val job = if (direct) service.direct.request(service.direct.viewWants(z, x, y), service.direct.awaitKeys(z, x, y)) { fetcher.get("dem", "$z/$x/$y.png") } else service.prefetch { fetcher.get("dem", "$z/$x/$y.png") }
            try {
                job.get(ms, TimeUnit.MILLISECONDS)
            } catch (e: java.util.concurrent.ExecutionException) {
                if (e.cause !is DirectSources.RequestDropped) throw e
                // T527: not counted for a reload: the view moved on before the request's turn ([DirectSources.viewWants]).
                DirectTrace.mark("dDrop $z/$x/$y")
                return TileResult(503, "text/plain", "DEM $z/$x/$y is not in view any more\n".toByteArray())
            } catch (e: java.util.concurrent.TimeoutException) {
                DirectTrace.mark("d503 $z/$x/$y") // T88
                // T88: a reload once it is made, unless the request is from before the last reload (asked again since).
                val counts = !direct || service.direct.countsForRefresh(askedAt)
                if (direct && counts) service.direct.awaitedTile(z, x, y)
                return TileResult(503, "text/plain", "DEM $z/$x/$y is still being made; try again\n".toByteArray()).also { if (counts) notReady.incrementAndGet() }
            }
        } ?: fetcher.get("dem", "$z/$x/$y.png")
        return when (f) {
            is Fetch.Hit -> {
                if (direct) DirectTrace.mark("d200 $z/$x/$y") // T88
                if (direct) service.direct.noteServed(z, x, y, f.bytes) // T404: a view's copy, kept by the fetcher, is sharpened behind
                service.recordDem(z, x, y, if (f.cached) OnlineService.CACHED else OnlineService.ONLINE)
                service.served("dem", f)
                TileResult(200, "image/png", f.bytes)
            }
            else -> {
                service.served("dem", f)
                // T155 (T138's follow-up): a 404 MapLibre never asks for again; recorded, fetched again later, and the
                // elevation source refreshed once it comes ([OnlineService.demFailed], [DemSourceRefresh]).
                if (f is Fetch.Unavailable) {
                    if (direct) DirectTrace.mark("d404 $z/$x/$y")
                    service.demFailed("$z/$x/$y.png")
                }
                widerDem(z, x, y) ?: TileResult.notFound() // T254: from a wider zoom the phone holds, else 404
            }
        }
    }

    /**
     * A vector tile: 200 with the tile, else 404 (MapLibre draws an empty tile). T138 (T123's leftover): a tile whose fetch
     * failed ([Fetch.Unavailable]: OpenFreeMap's stall guard gave up, the server or the network was down) is recorded with
     * [OnlineService.osmFailed], which fetches it again later and refreshes the map's vector source once it comes, so it is
     * drawn without a style reload. Not a 503: MapLibre never asks for an errored tile again and never counts the map as
     * fully loaded while one is in view (tried on the emulator; [StalledOsmTiles]).
     */
    fun osmTile(z: Int, x: Int, y: Int): TileResult {
        if (z !in 0..OSM_MAX_ZOOM) return TileResult.notFound()
        val path = "$z/$x/$y.pbf"
        val f = fetcher.get("osm", path, OnlineFetcher::gunzipIfNeeded)
        service.served("osm", f)
        if (f is Fetch.Unavailable) service.osmFailed(path)
        if (f is Fetch.Hit) {
            noteVector(path, if (f.cached) OnlineService.CACHED else OnlineService.ONLINE) // T341: the chip's source where no DEM answers
            return TileResult(200, "application/x-protobuf", f.bytes)
        }
        // T254: not on the phone and not fetched: cut from the nearest ancestor the phone holds; 404 only when none is.
        return widerOsm.vector(z, x, y)?.let { c ->
            service.widerServed("osm", c.fromZoom)
            noteVector(path, "$WIDER:${c.fromZoom}") // T341: and the zoom it was cut from
            TileResult(200, "application/x-protobuf", c.bytes, widerZoom = c.fromZoom)
        } ?: TileResult.notFound()
    }

    /**
     * T254: vector tiles cut from the nearest ancestor in the online cache (or a pack, where the ancestor lies in one), for
     * [osmTile]. Cache reads only ([OnlineFetcher.cachedOnly]): nothing is fetched, cached or remembered as missing.
     */
    val widerOsm = WiderZoom(version = { service.picks.generation }) { az, ax, ay -> here(Holdings.Role.VECTOR, az, ax, ay)?.bytes } // T565b: through the door (T434: which gives no tile of a roads row)

    /**
     * T254: DEM tile z/x/y the phone lacks, from the nearest ancestor within [WiderZoom.MAX_DEPTH] levels that the online
     * cache or a pack holds, overzoomed bilinearly from that ancestor alone ([widerDemGrid]) as the pack path's
     * synthesis does ([io.github.jasondorjeshort.dystopo.app.TileService.demTile]). Null when no ancestor is on the phone.
     * Not cached; recorded for [viewSource] ([OnlineService.recordWider]).
     */
    private fun widerDem(z: Int, x: Int, y: Int): TileResult? {
        val started = System.nanoTime()
        var found: Triple<Int, Int, Int>? = null
        for (d in 1..WiderZoom.MAX_DEPTH) {
            val az = z - d
            if (az < demMinZoom) break
            val ax = x shr d
            val ay = y shr d
            if (here(Holdings.Role.DEM, az, ax, ay) != null) { // T565b: through the door
                found = Triple(az, ax, ay)
                break
            }
        }
        val from = found ?: return null
        // A pyramid of its own over the ancestor's level, read from the phone only: the shared one ([pyramid]) would remember
        // the missing deeper tiles, and a contour or shade tile made from it later would overzoom the ancestor without
        // knowing a tile was missing, and be kept in the cache.
        val grid = widerDemGrid(z, x, y, from.first, decoder) { tz, tx, ty -> here(Holdings.Role.DEM, tz, tx, ty)?.bytes } ?: return null
        val png = io.github.jasondorjeshort.dystopo.app.TileService.terrariumPng(grid)
        service.recordWider(z, x, y, from)
        service.widerServed("dem", from.first)
        widerDemTiming.add((System.nanoTime() - started) / 1e6, mapOf("tile" to "$z/$x/$y", "from" to from.first))
        return TileResult(200, "image/png", png, widerZoom = from.first)
    }

    /** T254: [widerDem]'s times (`GET /online` `wider.dem`). */
    val widerDemTiming = io.github.jasondorjeshort.dystopo.app.Timing(keepRecent = 12)

    /**
     * A glyph range the device does not have, from the server; null when the server has none either (the
     * caller answers an empty range). Unreachable is a 503, not an empty range: MapLibre keeps an empty
     * range for the session, so labels would stay missing after the network returns.
     */
    fun glyph(fontstack: String, range: String): TileResult? {
        val font = URLEncoder.encode(URLDecoder.decode(fontstack, "UTF-8"), "UTF-8").replace("+", "%20")
        val f = fetcher.get("glyphs", "$font/$range.pbf")
        service.served("glyphs", f)
        return when (f) {
            is Fetch.Hit -> f.bytes.takeIf { it.isNotEmpty() }?.let { TileResult(200, "application/x-protobuf", it) }
            Fetch.Missing -> null
            is Fetch.Unavailable -> TileResult(503, "text/plain", "glyphs unavailable: ${f.reason}\n".toByteArray())
        }
    }

    // ---- contours ----

    /** Set on the generating thread when a DEM tile could not be fetched (the contour tile is then not cached). */
    private val incomplete = ThreadLocal<Boolean>()

    /** T88: the contour tile being made on this thread missed a DEM tile (offline): served, not kept ([DirectSources.contourPyramid]). */
    internal fun noteIncomplete() = incomplete.set(true)

    /**
     * T87: the shallowest DEM zoom this source has: [DEM_MIN_ZOOM] for a server, [DirectSources.DEM_MIN_ZOOM] when
     * the phone reads the sources itself. The pyramid starts there, so a contour tile that samples a shallower zoom
     * (a z8 tile reads DEM z7) is averaged from this zoom's tiles. Starting the pyramid lower left such a window to
     * the empty shallower levels only: with a DEM pack (min zoom 8) and no server, the z8 contour tiles over the
     * pack's edge came out with no lines at all.
     */
    val demMinZoom: Int get() = if (fetcher.server == DirectSources.SERVER) DirectSources.DEM_MIN_ZOOM else DEM_MIN_ZOOM

    /** Encoded DEM tile for the pyramid: the pack's where it covers, else fetched; null when nobody has it. */
    private fun demBytes(z: Int, x: Int, y: Int): ByteArray? {
        if (packCoversDem(z, x, y)) return packDem(z, x, y) // T41; T356: a deeper held cell first
        if (z !in demMinZoom..DEM_MAX_ZOOM) return null
        return when (val f = fetcher.get("dem", "$z/$x/$y.png")) {
            // T404: a shade or contour tile made over a view's copy is served, not kept (made again once it is sharp).
            is Fetch.Hit -> f.bytes.also { if (fetcher.server == DirectSources.SERVER && service.direct.noteServed(z, x, y, it)) incomplete.set(true) }
            Fetch.Missing -> null
            is Fetch.Unavailable -> {
                incomplete.set(true)
                service.demFailed("$z/$x/$y.png") // T155: the shade or contour tile made without it is drawn again once it comes
                null
            }
        }
    }

    private class Pyramid(val generation: Int, val pyramid: DemPyramid)

    @Volatile private var current: Pyramid? = null

    /** The pyramid for the server's current online generation; a new one after the server comes back (its missing-tile memory is stale). */
    fun pyramid(): DemPyramid {
        val gen = fetcher.generation
        current?.takeIf { it.generation == gen }?.let { return it.pyramid }
        synchronized(this) {
            current?.takeIf { it.generation == gen }?.let { return it.pyramid }
            val p = DemPyramid(demMinZoom, DEM_MAX_ZOOM, decoder, cacheTiles = 96) { tz, tx, ty -> demBytes(tz, tx, ty) }
            current = Pyramid(gen, p)
            return p
        }
    }

    private fun dropPyramid() = synchronized(this) { current = null }

    /** T155: DEM tiles came back after a stall; the pyramid may remember them as missing, so the next shade or contour tile takes a new one. */
    fun forgetMissing() = dropPyramid()

    /** T127: drops the online pyramid's decoded DEM tiles (made again from the online cache); the bytes dropped. */
    fun trimMemory(): Long = synchronized(this) {
        widerOsm.trimMemory() // T254: the decoded ancestors
        val p = current?.pyramid
        current = null
        p?.let { it.cachedTiles.toLong() * it.tileSize * it.tileSize * 4 } ?: 0L
    }

    /**
     * Contour tile z/x/y for an area the pack does not (wholly) cover: from the online cache, else made by
     * [generate] over [pyramid] (TileService's own generation path: slots, stats) after the DEM tiles it
     * samples were fetched in parallel.
     */
    fun contourTile(z: Int, x: Int, y: Int, pick: PickedTile? = null, store: (String, ByteArray) -> Unit = { _, _ -> }, generate: (DemPyramid) -> ByteArray): ByteArray {
        // Tiles touching the pack mix pack and server DEM; a pack switch would make them stale. T568: such a one, and one over an
        // area's ground, is [pick]'s, made from what it names and [store]d under that.
        // T572a: under a map's box that reads nothing of the map it is the source's alone, and was made anew at every ask.
        val keep = pick == null && ofSourceAlone(packs.demPacks.any { overlaps(it, z, x, y) }, z, x, y, contourOptions, ::packCoversDem) // T41: any pack
        // T74: keyed on the source's DEM content version too, so a server whose DEM changed never serves old contours.
        val key = "${fetcher.derivedPrefix("contours-$contourVersion")}/$z/$x/$y.pbf"
        if (keep) service.cache.get(key)?.let {
            service.contourCacheHits.incrementAndGet()
            return it
        }
        // T88: a tile made without some out-of-view halo tiles is kept under a key naming them, valid while they are still missing.
        if (keep) DirectSources.haloSkippedFor(this, contourOptions, z, x, y).takeIf { it.isNotEmpty() }?.let { missing ->
            service.cache.get(contourKey(key, missing))?.let {
                service.contourCacheHits.incrementAndGet()
                return it
            }
        }
        prefetch(z, x, y, pick)
        incomplete.set(false)
        val (bytes, skipped) = DirectSources.collectSkippedHalo { generate(pick?.let { surface(it).pyramid } ?: pyramid()) }
        val missed = incomplete.get() == true
        incomplete.remove()
        if (missed) {
            service.contourIncomplete.incrementAndGet()
            // A one-off failure while the server is up: forget the pyramid's missing-tile memory now.
            if (fetcher.state == "online") dropPyramid()
        } else if (keep || pick != null && !keptBy(pick, bytes, store)) {
            val stored = contourKey(key, skipped)
            service.cache.put(stored, bytes)
            // T106 (a T88 follow-up): the variants made earlier with other halo tiles missing are stale now; they stayed until the trim.
            service.contourHaloVariantsDropped.addAndGet(service.cache.clearVariants(key, stored).toLong())
        }
        service.contoursMade.incrementAndGet()
        return bytes
    }

    /**
     * T74: shade tile z/x/y (hillshade, slope; option set [optionsKey]) for an area no pack covers, made by
     * [generate] over [pyramid], disk-cached like online contours: in the online cache under the source and its
     * DEM version (`<source>/shade-<options>@<dem version>/z/x/y.png`), kept only when every DEM tile it needed
     * was there and no pack overlaps it.
     *
     * T104: [generate] also gets the zoom to read the window at ([shadeReadZoom]): a tile a DEM pack's bounds overlap
     * whose zoom is above the pack's first zoom (a z6 or z7 tile over a region pack from z8) reads at that first zoom,
     * box-averaged down, so the pack answers its part when the server does not. Before, such a tile read the
     * pyramid's own z6 or z7 level, which only the server fills: with the server unreachable it came out blank, as
     * T98 found for contour tiles ([serverContourOptions]).
     */
    fun shadeTile(optionsKey: String, z: Int, x: Int, y: Int, pick: PickedTile? = null, store: (String, ByteArray) -> Unit = { _, _ -> }, generate: (DemPyramid, Int?) -> ByteArray): ByteArray {
        val floor = packFloor(packs.demPacks.map { bounds(it) to it.header.minZoom }, z, x, y)
        val keep = floor == null && pick == null // T568: [pick]'s are kept by it
        val key = "${fetcher.derivedPrefix("shade-" + optionsKey.replace(Regex("[^A-Za-z0-9]"), "_"))}/$z/$x/$y.png"
        if (keep) service.cache.get(key)?.let {
            service.shadeCacheHits.incrementAndGet()
            return it
        }
        incomplete.set(false)
        val bytes = generate(pyramid(), shadeReadZoom(floor, z))
        val missed = incomplete.get() == true
        incomplete.remove()
        if (missed) {
            service.shadeIncomplete.incrementAndGet()
            if (fetcher.state == "online") dropPyramid()
        } else if (keep || pick != null && !keptBy(pick, bytes, store)) {
            service.cache.put(key, bytes)
        }
        service.shadeMade.incrementAndGet()
        return bytes
    }

    // ---- T568: what is made from the pick with the network's tiles where nobody holds one ----

    /** [pick]'s surface with the network asked for the tiles nobody holds outside the maps ([fetch], this path's own: it notes what fails). */
    internal fun surface(pick: PickedTile, fetch: (Int, Int, Int) -> ByteArray? = ::demBytes): DepthBlend = pick.surfaceOnline(held, ::packCoversDem, fetch)

    /** Keeps [bytes] as [pick] says; false when they are the online source's alone after all and belong under its name. */
    private fun keptBy(pick: PickedTile, bytes: ByteArray, store: (String, ByteArray) -> Unit): Boolean {
        val name = pick.keepAs() ?: return true // something changed meanwhile: kept nowhere
        if (pick.alone) return false
        store(name, bytes)
        return true
    }

    /** T404: elevation tile [t]'s [bytes] on the phone will not be sharpened behind: the ones the online path reads may be. */
    internal fun settled(t: HeldTile, bytes: ByteArray): Boolean =
        t.ofMap || fetcher.server != DirectSources.SERVER || held?.online(Holdings.Role.DEM, t.z, t.x, t.y) != t.copy || !service.direct.noteServed(t.z, t.x, t.y, bytes)
    // end T568

    /** Fetches the DEM tiles contour tile z/x/y samples, in parallel (into the disk cache), before it is generated. */
    private fun prefetch(z: Int, x: Int, y: Int, pick: PickedTile?) {
        val plan = DirectSources.prefetchPlan(this, contourOptions, z, x, y) // T85: the DEM tiles the tile reads
        val tiles = demTilesFor(plan.sampleZoom, plan.windowX, plan.windowY, plan.windowSize, minZoom = demMinZoom).filter { (tz, tx, ty) -> !packCoversDem(tz, tx, ty) && pick?.from?.at(tz, tx, ty) == null }
        if (tiles.size <= 1) return
        // T88, direct sources (this is the path of contour tiles a DEM pack's bounds overlap): the renders run on
        // their own threads, not the six prefetch threads, and the wait is the contour tile's (tracing
        // comes on top; [DirectSources.CONTOUR_WAIT_MS]). Tiles still rendering are marked for the reload: without
        // that the reload came at once, before they were made, and every tile was asked for again too early (the
        // device tour's cold z8 view reloaded three times and went idle after a minute).
        val direct = fetcher.server == DirectSources.SERVER
        val askedAt = System.currentTimeMillis()
        val futures = tiles.map { (tz, tx, ty) ->
            val get = { fetcher.get("dem", "$tz/$tx/$ty.png") }
            if (direct) service.direct.request(service.direct.viewWants(tz, tx, ty), block = get) else service.prefetch(get)
        }
        val waitMs = (answerWithinMs ?: 30_000).let { if (direct) minOf(it, DirectSources.CONTOUR_WAIT_MS) else it }
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(waitMs)
        for (f in futures) {
            val left = deadline - System.nanoTime()
            if (left <= 0) break
            runCatching { f.get(left, TimeUnit.NANOSECONDS) }
        }
        if (answerWithinMs != null && futures.any { !it.isDone }) {
            if (!direct) notReady("contour tile $z/$x/$y")
            if (!service.direct.countsForRefresh(askedAt)) throw NotReady("contour tile $z/$x/$y is still being made; try again")
            for ((t, f) in tiles.zip(futures)) if (!f.isDone) service.direct.awaitedTile(t.first, t.second, t.third)
            notReady("contour tile $z/$x/$y")
        }
    }

    // ---- indicator ----

    /**
     * Where the view centred at [lat], [lon] at map zoom [zoom] gets its terrain: `pack`, `online`
     * (fetched this session), `cached` (from the online disk cache), `wider` (T254: cut from a wider zoom the phone holds,
     * [WIDER]; the tile returned is that ancestor), `world` (T264: no terrain there, the built-in world overview draws the
     * map at this zoom, [WORLD]) or `none` (nothing loaded there yet).
     * T236 (ADR 0056 B3): with the DEM tile it matched (z, x, y; null for `pack` and `none`), so the chip can ask whether that
     * tile lies in an offline map on the list ([io.github.jasondorjeshort.dystopo.app.areas.Areas.isRecorded]).
     */
    fun viewSource(lat: Double, lon: Double, zoom: Double): Pair<String, Triple<Int, Int, Int>?> {
        // A 256-px DEM tile is requested one zoom deeper than the (512-px) map zoom.
        val zt = (floor(zoom).toInt() + 1).coerceIn(0, DEM_MAX_ZOOM)
        fun tile(z: Int) = Triple(z, WebMercator.lonToX(lon, z).toInt().coerceIn(0, (1 shl z) - 1), WebMercator.latToY(lat, z).toInt().coerceIn(0, (1 shl z) - 1))
        val (z0, x0, y0) = tile(zt)
        if (packCoversDem(z0, x0, y0)) {
            // T368: inside a map, a cached tile past the map's own depth answers ahead of it (fetched behind it, or kept): only
            // then is the view's elevation the network's. A cached tile at a zoom the map stores is not finer than the map's.
            val mapDepth = packs.demFor(z0, x0, y0)?.header?.maxZoom ?: DEM_MAX_ZOOM
            if (z0 > mapDepth && held?.ahead(Holdings.Role.DEM, z0, x0, y0)?.how == io.github.jasondorjeshort.dystopo.app.HeldTile.How.BROWSED) return (service.demSource(z0, x0, y0) ?: OnlineService.CACHED) to Triple(z0, x0, y0)
            return PACK to null
        }
        for (z in listOf(zt, zt - 1, zt + 1, zt - 2).filter { it in 0..DEM_MAX_ZOOM }) {
            val t = tile(z)
            // T254: a tile cut from a wider zoom names its ancestor (the tile the phone holds, which an offline map may record).
            service.demSource(t.first, t.second, t.third)?.let { return it to (if (it == WIDER) service.widerAncestor(t.first, t.second, t.third) ?: t else t) }
        }
        // T341: where the overview holds the view's vector tile, the online tile kept on the phone may answer it instead.
        overviewOnline(lat, lon, zoom)?.let { return it to null }
        // T341: no terrain recorded here (below the phone's own sources' DEM, z8), but the network drew the view's vector tile.
        viewTile(lat, lon, zoom).let { (z, x, y) -> vectorSource("$z/$x/$y.pbf") }?.let { return it to null }
        return (if (worldDraws(lat, lon, zoom)) WORLD else NONE) to null
    }

    /** T341: the view's vector tile at the map's zoom (512-px tiles), clamped to the world. */
    private fun viewTile(lat: Double, lon: Double, zoom: Double): Triple<Int, Int, Int> {
        val z = floor(zoom).toInt().coerceAtLeast(0)
        val n = 1 shl z
        return Triple(z, WebMercator.lonToX(lon, z).toInt().coerceIn(0, n - 1), WebMercator.latToY(lat, z).toInt().coerceIn(0, n - 1))
    }

    /**
     * T341: `online` (fetched behind the overview this session) or `cached` (kept from before) where the online tile kept on the
     * phone answers the view's vector tile at the overview's zooms ([vectorAnswer] [Holdings.Source.CACHE]) and the map was given
     * it ([keptOsm]); else null.
     */
    fun overviewOnline(lat: Double, lon: Double, zoom: Double): String? {
        val (z, x, y) = viewTile(lat, lon, zoom)
        val path = "$z/$x/$y.pbf"
        // Only once the map was given the kept tile: until the vector source's refresh it still draws the overview.
        if (path !in servedKept || !packs.worldAnswers(z, x, y) || vectorAnswer(z, x, y).serves != Holdings.Source.CACHE) return null
        return if (path in fetchedBehind) OnlineService.ONLINE else OnlineService.CACHED
    }

    /**
     * T264: the view's 512-px vector tile at the map's zoom is answered by the built-in world overview (z0 to z5, where no
     * pack holds the tile). T275: also asked by [OnlineView.resolve] when the DEM tile [viewSource] matched is no longer on
     * the phone, so a stale record of terrain fetched earlier does not hide the overview the map draws.
     */
    fun worldDraws(lat: Double, lon: Double, zoom: Double): Boolean {
        val (z, x, y) = viewTile(lat, lon, zoom)
        // T341: not where the online tile kept on the phone answers in its place.
        return packs.worldAnswers(z, x, y) && overviewOnline(lat, lon, zoom) == null
    }

    companion object {
        /**
         * T88: the online cache key of a contour tile made with the DEM tiles [missingHalo] of its halo left out
         * (NaN: out of view and not made, [DirectSources.haloSkipped]): [key] itself when none were, else [key]
         * with them named. Such a tile has lines stopping half a cell short of that seam; it was cached under the
         * plain key before, so the gap stayed after the neighbour was made. Now it is found only while the same
         * tiles are still missing, and made again whole once they exist.
         */
        fun contourKey(key: String, missingHalo: Collection<Triple<Int, Int, Int>>): String {
            if (missingHalo.isEmpty()) return key
            val names = missingHalo.distinct().sortedWith(compareBy({ it.first }, { it.second }, { it.third })).joinToString("_") { "${it.first}-${it.second}-${it.third}" }
            return "${key.removeSuffix(".pbf")}.halo-$names.pbf"
        }

        /**
         * T155: true when [key] is a halo variant ([contourKey]) made without one of the DEM tiles [tiles] (`z/x/y.png`
         * paths). Those tiles came back after a stall, so such a variant is never looked up again (the tile is made whole
         * now) and is deleted with the recovery instead of waiting for the trim. Pure, tested.
         */
        fun namesHaloTile(key: String, tiles: Set<String>): Boolean {
            val at = key.lastIndexOf(TileCache.HALO_INFIX)
            if (at < 0 || tiles.isEmpty()) return false
            val names = key.substring(at + TileCache.HALO_INFIX.length).substringBefore('.').split('_')
            return names.any { n -> n.split('-').takeIf { it.size == 3 }?.joinToString("/", postfix = ".png") in tiles }
        }

        /**
         * T98: [base], or [base] reading the DEM window at [minZoom] ([ContourTileOptions.sampleAtDemZoom], box-averaged
         * down to the plan's grid) when contour tile z/x/y's plan would read a shallower zoom. Never deeper than the
         * tile's spec zoom (one DEM pixel per screen pixel), so a z6 tile still reads z7 over a z8 pack.
         */
        fun readFrom(base: ContourTileOptions, minZoom: Int, z: Int, x: Int, y: Int): ContourTileOptions =
            if (ContourTiles.plan(z, x, y, base).readZoom >= minZoom) base else base.copy(sampleAtDemZoom = minZoom)

        /**
         * T98: [serverContourOptions] over DEM packs given as (bounds, first zoom): [readFrom] the deepest first zoom
         * of the packs whose bounds overlap contour tile z/x/y, so each of them answers its part; [base] when none does.
         */
        fun serverContourOptions(base: ContourTileOptions, packs: List<Pair<PackBounds, Int>>, z: Int, x: Int, y: Int): ContourTileOptions {
            val floor = packs.filter { tileOverlaps(it.first, z, x, y) }.maxOfOrNull { it.second } ?: return base
            return readFrom(base, floor, z, x, y)
        }

        /** T104: the deepest first zoom of the DEM packs (bounds, first zoom) whose bounds overlap tile z/x/y; null when none does. */
        fun packFloor(packs: List<Pair<PackBounds, Int>>, z: Int, x: Int, y: Int): Int? =
            packs.filter { tileOverlaps(it.first, z, x, y) }.maxOfOrNull { it.second }

        /**
         * T104: the zoom shade tile z/x/y reads its window at ([io.github.jasondorjeshort.dystopo.tiles.ShadeTiles.sample]):
         * the pack [floor] ([packFloor]) when it is deeper than [z] by at most
         * [io.github.jasondorjeshort.dystopo.tiles.ShadeTiles.MAX_OVERSAMPLE], else null (the tile's own zoom).
         */
        fun shadeReadZoom(floor: Int?, z: Int): Int? =
            floor?.takeIf { it > z && it - z <= io.github.jasondorjeshort.dystopo.tiles.ShadeTiles.MAX_OVERSAMPLE }

        /**
         * T254: DEM tile z/x/y overzoomed (bilinear) from zoom [fromZoom] alone, through a pyramid of its own whose only level
         * is [fromZoom], read through [read] (the phone's cache and packs): the ancestor and the neighbours its edge needs,
         * nothing deeper and nothing shared. Null when that level has no elevation in the tile. Pure, tested (`WiderZoomTest`).
         */
        fun widerDemGrid(z: Int, x: Int, y: Int, fromZoom: Int, decoder: ImageDecoder, read: (Int, Int, Int) -> ByteArray?): io.github.jasondorjeshort.dystopo.dem.ElevationGrid? {
            val p = DemPyramid(fromZoom, fromZoom, decoder, cacheTiles = 9) { tz, tx, ty -> if (tz == fromZoom) read(tz, tx, ty) else null }
            val ts = p.tileSize
            return p.window(z, x * ts, y * ts, ts, ts).takeUnless { g -> g.values.all { it.isNaN() } }
        }

        /** True when tile z/x/y and box [b] overlap (touching edges do not count). */
        fun tileOverlaps(b: PackBounds, z: Int, x: Int, y: Int): Boolean {
            val west = WebMercator.xToLon(x.toDouble(), z)
            val east = WebMercator.xToLon(x + 1.0, z)
            val north = WebMercator.yToLat(y.toDouble(), z)
            val south = WebMercator.yToLat(y + 1.0, z)
            return east > b.minLon && west < b.maxLon && north > b.minLat && south < b.maxLat
        }

        /** The live server's DEM zooms (`LiveTiles.LIVE_MIN_ZOOM`..`LIVE_MAX_ZOOM`). */
        const val DEM_MIN_ZOOM = 6
        const val DEM_MAX_ZOOM = 15
        /** Online contours start here, as on the server (`LiveTiles.CONTOUR_MIN_ZOOM`). */
        const val CONTOUR_MIN_ZOOM = 8
        /** OpenFreeMap and our packs stop at z14; MapLibre overzooms. */
        const val OSM_MAX_ZOOM = 14
        const val PACK = "pack"
        const val NONE = "none"
        /** T254: the view's terrain was cut from a wider zoom the phone holds ([WiderZoom]); T255 shows "from a wider zoom". */
        const val WIDER = OnlineService.WIDER
        /** T264: the view draws from the built-in world overview ([io.github.jasondorjeshort.dystopo.app.PackSet.world]); the chip says "from the world overview". */
        const val WORLD = "world"
        /**
         * T368: the one rule for ranking the network by its stored depth (ahead of a coarser map) in what is read at a point:
         * More detail from online on and a fetch allowed now ([member] `detail` and `allowed`; null: no source). `TerrainRead`
         * and `GET /holdings` `readZoom` both ask it, so the lookup says what the sky views read.
         */
        fun aheadByDepth(member: Holdings.Online?): Boolean = member != null && member.detail && member.allowed

        /** T341: the vector tiles whose source [vectorSource] keeps. */
        const val VECTOR_KEEP = 256

        /**
         * T572a: contour tile z/x/y reads no elevation of a map: none's box overlaps it ([overlapped]), or none has a tile it reads
         * ([covers], which counts one made from a map's coarser tile too, so no wider zoom of the map is read instead). Pure, tested.
         */
        fun ofSourceAlone(overlapped: Boolean, z: Int, x: Int, y: Int, options: ContourTileOptions, covers: (z: Int, x: Int, y: Int) -> Boolean): Boolean =
            !overlapped || io.github.jasondorjeshort.dystopo.tiles.ContourTiles.plan(z, x, y, options).readWindow.let { r -> demTilesFor(r.sampleZoom, r.windowX, r.windowY, r.windowSize) }.none { (a, b, c) -> covers(a, b, c) }

        /**
         * The DEM tiles (z, x, y) a window of [size] global pixels at ([px], [py]) of zoom [z] samples,
         * at the zoom the online pyramid reads: [z] clamped to [minZoom]..[DEM_MAX_ZOOM] (deeper
         * windows overzoom the deepest level, shallower ones average the shallowest; [minZoom] is the
         * pyramid's, [demMinZoom]).
         */
        fun demTilesFor(z: Int, px: Int, py: Int, size: Int, tileSize: Int = 256, minZoom: Int = DEM_MIN_ZOOM): List<Triple<Int, Int, Int>> {
            val tz = z.coerceIn(minZoom, DEM_MAX_ZOOM)
            fun scale(v: Long): Long = if (tz >= z) v shl (tz - z) else Math.floorDiv(v, 1L shl (z - tz))
            val x0 = scale(px.toLong())
            val y0 = scale(py.toLong())
            val x1 = scale(px.toLong() + size) - 1
            val y1 = scale(py.toLong() + size) - 1
            val n = 1L shl tz
            val tx0 = Math.floorDiv(x0, tileSize.toLong()).coerceIn(0, n - 1)
            val tx1 = Math.floorDiv(maxOf(x0, x1), tileSize.toLong()).coerceIn(0, n - 1)
            val ty0 = Math.floorDiv(y0, tileSize.toLong()).coerceIn(0, n - 1)
            val ty1 = Math.floorDiv(maxOf(y0, y1), tileSize.toLong()).coerceIn(0, n - 1)
            val out = ArrayList<Triple<Int, Int, Int>>()
            for (ty in ty0..ty1) for (tx in tx0..tx1) out += Triple(tz, tx.toInt(), ty.toInt())
            return out
        }
    }
}

/**
 * T341 (ADR 0066): the per-device setting `onlineDetail`, "More detail from online" (Settings › Sources, `POST /settings
 * onlineDetail=1|0`), default on: where the network stores more detail than what the phone holds, it is fetched. T341 built
 * its reach at the world overview's zooms ([OnlineTiles.vectorAnswer]); T368 over the maps (ADR 0066 build task 2): an
 * elevation tile where the source's stored maximum ([DirectSources.maxZoom], a server's `demMaxZoom`) is deeper than the map
 * answering it (the style's top elevation zoom up to the source's stored maximum), and the
 * sky views' terrain read (`TerrainRead`: the network ranked by its stored depth). The phone's tile answers at once and the
 * fetch runs behind it ([OnlineTiles.fetchBehind], [BehindRefresh]). It gates fetches only: a tile already kept answers
 * whatever it says. Stored in [DirectPrefs] (not synced: what one phone downloads is that phone's business); read once and
 * kept.
 */
object OnlineDetail {
    const val DEFAULT = true

    @Volatile private var value: Boolean? = null

    val on: Boolean get() = value ?: runCatching { DirectPrefs.onlineDetail(io.github.jasondorjeshort.dystopo.app.DystopoApp.instance) }.getOrDefault(DEFAULT).also { value = it }

    /** Stores [on] and redraws the map's vector tiles (the source's URL changes, so MapLibre asks for every tile again). Off the UI thread. */
    fun set(app: io.github.jasondorjeshort.dystopo.app.DystopoApp, on: Boolean) {
        DirectPrefs.setOnlineDetail(app, on)
        if (value == on) return
        value = on
        OnlineService.get(app).osmSourceRefreshes.incrementAndGet()
        app.showStyle(app.tiles)
    }
}
// end T341

/**
 * T254: a vector tile the phone lacks, cut from the nearest ancestor it holds. MapLibre Native paints a 404 as an empty
 * tile and never stands the parent in (its `tile_loader_impl.hpp`; seen on the emulator: offline at z12 over a view
 * cached at z9, every vector tile was answered 404 and nothing of them drew), so the loopback server answers such a tile
 * with the ancestor's geometry cut to the child ([MvtOverzoom]) instead. [ancestor] reads tile z/x/y from the phone only
 * (the online cache, a pack), never the network; the answer is never written to the cache and touches no negative cache:
 * the tile itself is fetched as soon as the network allows, as before.
 *
 * Up to [maxDepth] levels up ([MAX_DEPTH], five: a view cached at z9 still has its roads at z14, the vector sources'
 * deepest zoom; past that the geometry is too coarse to draw). The last few ancestors are kept decoded ([KEEP_DECODED]) while
 * [version] stays what it was (T565b: another copy may answer): the children of one ancestor come in a burst. Thread-safe. [json] reports the cuts and their times.
 */
class WiderZoom(private val maxDepth: Int = MAX_DEPTH, private val version: () -> Long = { 0L }, private val ancestor: (z: Int, x: Int, y: Int) -> ByteArray?) {
    /** A cut tile: its bytes, the ancestor's zoom, and the ms the answer took (with the ancestor's decode when it was not kept). */
    class Cut(val bytes: ByteArray, val fromZoom: Int, val ms: Double, val decoded: Boolean)

    private val decoded = object : LinkedHashMap<Long, VectorTile>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, VectorTile>?) = size > KEEP_DECODED
    }

    private var keptAt = 0L // [version]'s, of what [decoded] holds

    val cuts = java.util.concurrent.atomic.AtomicLong()
    val decodes = java.util.concurrent.atomic.AtomicLong()
    val misses = java.util.concurrent.atomic.AtomicLong()
    val failures = java.util.concurrent.atomic.AtomicLong()
    /** Answers that waited for another thread's decode of the same ancestor. */
    val decodeWaits = java.util.concurrent.atomic.AtomicLong()
    private val decoding = java.util.concurrent.ConcurrentHashMap<Long, java.util.concurrent.CompletableFuture<VectorTile?>>()

    /** The cut and encode of each answer, the ancestor decoded already (`answerMs` in each sample: the whole answer). */
    val timing = io.github.jasondorjeshort.dystopo.app.Timing(keepRecent = 12)

    /** Each ancestor's decode, once per ancestor kept. */
    val decodeTiming = io.github.jasondorjeshort.dystopo.app.Timing(keepRecent = 6)

    private fun key(z: Int, x: Int, y: Int) = (z.toLong() shl 58) or (x.toLong() shl 29) or y.toLong()

    /** Tile z/x/y cut from the nearest ancestor [ancestor] has within [maxDepth] levels; null when none. */
    fun vector(z: Int, x: Int, y: Int): Cut? {
        val started = System.nanoTime()
        val v = version()
        synchronized(decoded) { if (keptAt != v) decoded.clear().also { keptAt = v } }
        for (d in 1..maxDepth) {
            val az = z - d
            if (az < 0) break
            val ax = x shr d
            val ay = y shr d
            val k = key(az, ax, ay)
            var fresh = false
            val tile = synchronized(decoded) { decoded[k] } ?: run {
                // One decode per ancestor: the children of a view come in a burst, and the others wait for the first.
                val mine = java.util.concurrent.CompletableFuture<VectorTile?>()
                val running = decoding.putIfAbsent(k, mine)
                if (running != null) {
                    decodeWaits.incrementAndGet()
                    return@run running.get()
                }
                try {
                    val t = ancestor(az, ax, ay)?.let { bytes ->
                        val t0 = System.nanoTime()
                        try {
                            MvtDecoder.decode(bytes).also {
                                decodes.incrementAndGet()
                                fresh = true
                                decodeTiming.add((System.nanoTime() - t0) / 1e6, mapOf("tile" to "$az/$ax/$ay", "bytes" to bytes.size))
                            }
                        } catch (e: IllegalArgumentException) {
                            failures.incrementAndGet()
                            null
                        }
                    }
                    if (t != null) synchronized(decoded) { if (keptAt == v) decoded[k] = t }
                    mine.complete(t)
                    t
                } catch (e: Throwable) {
                    mine.complete(null)
                    throw e
                } finally {
                    decoding.remove(k, mine)
                }
            } ?: continue
            val cutStarted = System.nanoTime()
            val bytes = MvtEncoder.encode(MvtOverzoom.cut(tile, d, x - (ax shl d), y - (ay shl d)))
            val now = System.nanoTime()
            val ms = (now - started) / 1e6
            cuts.incrementAndGet()
            timing.add((now - cutStarted) / 1e6, mapOf("tile" to "$z/$x/$y", "from" to az, "bytes" to bytes.size, "answerMs" to Math.round(ms * 10) / 10.0))
            return Cut(bytes, az, ms, fresh)
        }
        misses.incrementAndGet()
        return null
    }

    /** Drops the decoded ancestors (the heap guard's trim); the entries dropped. */
    fun trimMemory(): Int = synchronized(decoded) { decoded.size.also { decoded.clear() } }

    fun json(): Map<String, Any?> = linkedMapOf(
        "maxDepth" to maxDepth, "cuts" to cuts.get(), "decodes" to decodes.get(), "decodeWaits" to decodeWaits.get(),
        "noAncestor" to misses.get(), "undecodable" to failures.get(), "kept" to synchronized(decoded) { decoded.size },
        "cutMs" to timing.json(), "decodeMs" to decodeTiming.json(),
    )

    companion object {
        const val MAX_DEPTH = 5
        const val KEEP_DECODED = 4
    }
}
