package io.github.jasondorjeshort.dystopo.app.options

import io.github.jasondorjeshort.dystopo.app.AppSettings
import io.github.jasondorjeshort.dystopo.app.ContourCache
import io.github.jasondorjeshort.dystopo.app.PickedTile
import io.github.jasondorjeshort.dystopo.app.SourceCounters
import io.github.jasondorjeshort.dystopo.app.TileResult
import io.github.jasondorjeshort.dystopo.app.TileService
import io.github.jasondorjeshort.dystopo.app.online.OnlineTiles
import io.github.jasondorjeshort.dystopo.app.online.TileCache
import io.github.jasondorjeshort.dystopo.dem.DepthBlend
import io.github.jasondorjeshort.dystopo.dem.MergedTile
import io.github.jasondorjeshort.dystopo.tiles.DemPyramid
import io.github.jasondorjeshort.dystopo.tiles.ShadeOptions
import io.github.jasondorjeshort.dystopo.tiles.ShadeTileStats
import io.github.jasondorjeshort.dystopo.tiles.ShadeTiles
import io.github.jasondorjeshort.dystopo.tiles.SunPointAnswer
import io.github.jasondorjeshort.dystopo.tiles.SunShadeOptions
import io.github.jasondorjeshort.dystopo.geo.WebMercator
import io.github.jasondorjeshort.dystopo.app.storage.FileTrees
import java.io.File
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutionException
import java.util.concurrent.Semaphore
import java.util.concurrent.atomic.AtomicLong

/**
 * T47: hillshade and slope raster tiles for `/shade/{z}/{x}/{y}.png`, generated on the device from the DEM
 * ([ShadeTiles]) with the current [AppSettings.mapOptions], with the same cache rules as contour tiles: one
 * generation per tile however many requests wait for it, at most [permits] at once.
 *
 * T49: the tiles live in the contour cache's LRU ([cache], [ContourCache.shadeDir]: a directory per option
 * set and DEM archive), so one running byte cap ([AppSettings.contourCacheMb]) bounds contours, cliff tiles
 * and shade together while the app runs, the least recently used option sets go first (flipping between
 * two looks stays warm), and a deleted pack's tiles go with its contours. Before T49 they had their own
 * directory, bounded only when the service started; that directory is removed.
 *
 * Tiles the pack does not cover come from the online DEM pyramid when a server is set ([OnlineTiles]), not
 * disk-cached (their DEM may still be arriving). T104: such a tile over a DEM pack's edge whose zoom is above the
 * pack's first zoom reads at that first zoom ([OnlineTiles.shadeReadZoom]; `packFloorReads`, and `blankAtPackFloor`
 * for one that still came out with no data at all, which should stay 0).
 *
 * T568: a tile over or beside an area's ground is made from the pick ([PickedTile]) and kept under the name of the elevation it was made
 * from. Where the depth held changes under it, it is drawn once for each depth and mixed ([DepthBlend.depths]): a depth has its own
 * sample zoom and exaggeration, so a tile drawn for the area's beside one drawn for the map's showed the border as a line.
 *
 * T188: also T181's sun-and-shade tiles for `/shade/sun/{z}/{x}/{y}.png?m=<epoch minute>` ([ShadeService.sunTile]; the
 * instant is in the URL, so a tile never answers for another time than its request names), cached the same way under
 * the instant's key ([SunShadeOptions.key]), counted apart (`GET /shade` `sun.generation`, with the sun's altitude, the
 * ray samples and the terrain cells read per tile), and the long-press card's point answer ([ShadeService.pointAnswer]).
 *
 * T193: the turn-back clock's terrain sunset at a line's end or a way-back anchor ([ShadeService.terrainAt]): one point
 * answer per point and date on a thread of its own, cached for this service's life (a pack added or removed reopens
 * the tile service and so sweeps again).
 */
/** T65: [ShadeService]'s `/stats` counters (`shadeGeneration`), kept across tile service reopens like the T57 tile counters. */
class ShadeCounters {
    val served = SourceCounters()
    val cacheHits = AtomicLong()
    val waits = AtomicLong()
    val transparent = AtomicLong()
    val stats = ShadeTileStats(keepRecent = 64)

    /** T104: online tiles read at a DEM pack's first zoom ([OnlineTiles.shadeReadZoom]). */
    val packFloorReads = AtomicLong()

    /** T104: such tiles that still had no data in any pixel (should stay 0: the pack under them has elevations). */
    val blankAtPackFloor = AtomicLong()

    /** T188: the sun-and-shade tiles, counted apart from the hillshade and slope ones. */
    val sunServed = SourceCounters()
    val sunCacheHits = AtomicLong()
    val sunTransparent = AtomicLong()
    val sunStats = ShadeTileStats(keepRecent = 64)

    /** T188: the latest sun tiles made, with the sun's altitude, the ray samples and the terrain cells read. */
    val sunRecent = java.util.concurrent.ConcurrentLinkedDeque<Map<String, Any?>>()
}

class ShadeService(
    cacheDir: File,
    private val demIdentity: String,
    /** T41: the DEM pyramid of the pack under DEM tile z/x/y (several packs at once) and (T49) that pack's identity, or null. */
    private val pyramidFor: (Int, Int, Int) -> Pair<DemPyramid, String>?,
    private val online: OnlineTiles?,
    val permits: Int,
    /** T49: where tiles are kept (the contour cache's LRU). */
    private val cache: () -> TileCache = { ContourCache.get() },
    /** T65: the `/stats` counters, owned by the app ([io.github.jasondorjeshort.dystopo.app.TileCounters]) so they stay cumulative across tile service reopens. */
    val counters: ShadeCounters = ShadeCounters(),
    // ---- T357 (ADR 0066 decision 4): the maps tile z/x/y is composed from across a finer map's edge, or null where one map
    // makes it; asked in the maps' branch only, after the held and online paths, so a deeper held tile answers whole.
    private val edgeFor: (Int, Int, Int) -> MergedTile? = { _, _, _ -> null },
    // end T357
) {
    val served = counters.served
    val cacheHits = counters.cacheHits
    val waits = counters.waits
    val transparent = counters.transparent
    val stats = counters.stats
    private val slots = Semaphore(permits)
    private val inFlight = ConcurrentHashMap<String, CompletableFuture<ByteArray>>()
    private val legacyRoot = File(cacheDir, "shade")
    val staleFilesDeleted = AtomicLong()

    init {
        // T49: the pre-T49 shade directory (now in the contour LRU).
        if (legacyRoot.isDirectory) {
            Thread({
                FileTrees.deleteTree(legacyRoot) { staleFilesDeleted.incrementAndGet() } // T328: tolerates an entry gone meanwhile
            }, "shade-cache-gc").apply { isDaemon = true; priority = Thread.MIN_PRIORITY }.start()
        }
    }

    /** What the tiles draw now; null when the options need no shade tiles. */
    val options: ShadeOptions? get() = AppSettings.mapOptions.shade

    /** The `v` of the style's shade URL: changes whenever the pack or the shade options do, so MapLibre never shows stale tiles. */
    fun urlVersion(): String = "$demIdentity-${options?.key ?: "none"}" + (online?.fetcher?.contentTag?.takeIf { it.isNotEmpty() }?.let { "-$it" } ?: "") // T74: the server's content version

    /**
     * Shade tile z/x/y as PNG: the pack's (cached) where its DEM covers the tile, else the online DEM's, else
     * a 404. Flat ground and areas without data give a transparent tile. T568: [pick]: made from what the phone holds there, an
     * area's elevation (T356) or online tiles beside a map's among it, and kept under its name; with the network's tiles where it asks.
     */
    fun tile(z: Int, x: Int, y: Int, packCovers: Boolean, pick: PickedTile? = null): TileResult {
        val o = options ?: return notFound()
        try {
            val draw = { s: DepthBlend -> depthBytes(s, z, x, y) { d -> drawShade(s.pyramid, o, z, x, y, d) } }
            val bytes = if (pick != null) {
                picked(pick, o.key, z, x, y, cacheHits, draw)
            } else if (packCovers || online == null) {
                edgeFor(z, x, y)?.let { m -> cachedOrGenerate(o.key, m.key, z, x, y, cacheHits) { edgeBytes(m, z, x, y) { d -> drawShade(m.pyramid, o, z, x, y, d) } } } // T357
                    ?: run {
                        val (p, identity) = pyramidFor(z, x, y) ?: return notFound()
                        cachedOrGenerate(p, identity, o, z, x, y)
                    }
            } else {
                online.shadeTile(o.key, z, x, y) { p, readZoom -> generate(p, o, z, x, y, readZoom) } // T74: disk-cached like online contours; T104: the pack's first zoom
            }
            served.served.incrementAndGet()
            served.bytes.addAndGet(bytes.size.toLong())
            return TileResult(200, "image/png", bytes)
        } catch (e: Throwable) {
            served.errors.incrementAndGet()
            throw e
        }
    }

    private fun notFound(): TileResult {
        served.notFound.incrementAndGet()
        return TileResult.notFound()
    }

    private fun cachedOrGenerate(p: DemPyramid, identity: String, o: ShadeOptions, z: Int, x: Int, y: Int): ByteArray =
        cachedOrGenerate(o.key, identity, z, x, y, cacheHits) { generate(p, o, z, x, y) }

    /** The cached tile of [optionsKey] and [identity] at z/x/y, else [make]'s, made once however many requests wait. */
    private fun cachedOrGenerate(optionsKey: String, identity: String, z: Int, x: Int, y: Int, hits: AtomicLong, make: () -> ByteArray): ByteArray {
        val c = cache()
        val file = ContourCache.shadeKey(ContourCache.shadeDir(optionsKey, identity), z, x, y)
        c.get(file)?.let {
            hits.incrementAndGet()
            return it
        }
        return once("$optionsKey/$identity/$z/$x/$y") { make().also { c.put(file, it) } }
    }

    /** [make], once however many requests for [key] wait. */
    private fun once(key: String, make: () -> ByteArray): ByteArray {
        val mine = CompletableFuture<ByteArray>()
        val running = inFlight.putIfAbsent(key, mine)
        if (running != null) {
            waits.incrementAndGet()
            return try {
                running.get()
            } catch (e: ExecutionException) {
                throw e.cause ?: e
            }
        }
        try {
            val bytes = make()
            mine.complete(bytes)
            return bytes
        } catch (e: Throwable) {
            mine.completeExceptionally(e)
            throw e
        } finally {
            inFlight.remove(key, mine)
        }
    }

    private fun generate(p: DemPyramid, o: ShadeOptions, z: Int, x: Int, y: Int, readZoom: Int? = null): ByteArray {
        val requested = System.nanoTime()
        slots.acquire()
        try {
            val started = System.nanoTime()
            val plan = ShadeTiles.plan(z, x, y, p.maxZoom)
            val grid = ShadeTiles.sample(p, plan, readZoom)
            val sampled = System.nanoTime()
            val tile = ShadeTiles.render(grid, plan, o)
            val rendered = System.nanoTime()
            if (readZoom != null) {
                counters.packFloorReads.incrementAndGet()
                if (tile.noDataPixels == tile.size * tile.size) counters.blankAtPackFloor.incrementAndGet()
            }
            val bytes = if (tile.argb.all { it == 0 }) {
                transparent.incrementAndGet()
                emptyPng
            } else {
                encode(tile.argb, tile.size)
            }
            val done = System.nanoTime()
            stats.add(plan, tile, (done - started) / 1e6, (sampled - started) / 1e6, (done - rendered) / 1e6, bytes.size, o, (started - requested) / 1e6, readZoom)
            return bytes
        } finally {
            slots.release()
        }
    }

    // ---- T357: an edge tile ([MergedTile]) is drawn from the composed pyramid once for each map's depth (the depth sets the
    // sample zoom: [ShadeTiles.plan]) and the drawings are mixed by the maps' shares of each pixel, so the tile matches the
    // one-map tiles beside it: the coarse map's own drawing outside the fine box, the fine map's past the band.

    private fun edgeBytes(m: MergedTile, z: Int, x: Int, y: Int, draw: (Int) -> IntArray): ByteArray {
        val byDepth = HashMap<Int, IntArray>()
        val layers = m.depths.map { d -> byDepth.getOrPut(d) { draw(d) } }
        return png(if (byDepth.size == 1) layers[0] else MergedTile.mix(layers, m.shares(z, x, y, ShadeTiles.TILE_SIZE)))
    }

    private fun png(argb: IntArray): ByteArray {
        if (argb.all { it == 0 }) {
            transparent.incrementAndGet()
            return emptyPng
        }
        return encode(argb, ShadeTiles.TILE_SIZE)
    }

    /** T568: tile z/x/y of the surface [s], [draw]n once for each depth held under it and mixed by their shares. */
    private fun depthBytes(s: DepthBlend, z: Int, x: Int, y: Int, draw: (Int) -> IntArray): ByteArray {
        val depths = s.depths(z, x, y, ShadeTiles.TILE_SIZE)
        if (depths.isEmpty()) return if (z < s.minZoom) png(draw(s.minZoom)) else emptyPng // wider than anything held: averaged from its shallowest zoom
        val layers = depths.map { draw(it.zoom) }
        return png(if (layers.size == 1) layers[0] else MergedTile.mix(layers, depths.map { it.share!! }))
    }

    /**
     * T568: tile z/x/y of option set [optionsKey] as [pick] has it: the kept one of its name, else [draw]n and kept, by the online path
     * where the network is asked for elevation nobody holds.
     */
    private fun picked(pick: PickedTile, optionsKey: String, z: Int, x: Int, y: Int, hits: AtomicLong, draw: (DepthBlend) -> ByteArray): ByteArray {
        val key = ContourCache.shadeKey(ContourCache.shadeDir(optionsKey, ContourCache.PICK), z, x, y)
        cache().get(ContourCache.pickedKey(key, pick.name))?.let {
            pick.found = true
            hits.incrementAndGet()
            return it
        }
        val keep = { name: String, b: ByteArray -> ContourCache.putPicked(cache(), key, name, b) }
        if (pick.asks) return online!!.shadeTile(optionsKey, z, x, y, pick, keep) { _, _ -> draw(online.surface(pick)) }
        return once("$key/${pick.name}") { draw(pick.surface()).also { b -> pick.keepAs()?.let { keep(it, b) } } }
    }

    /** The shade of tile z/x/y from the composed pyramid [p] as a map of depth [depth] draws it (timed into [stats]). */
    private fun drawShade(p: DemPyramid, o: ShadeOptions, z: Int, x: Int, y: Int, depth: Int): IntArray {
        val requested = System.nanoTime()
        slots.acquire()
        try {
            val started = System.nanoTime()
            val plan = ShadeTiles.plan(z, x, y, depth)
            val grid = ShadeTiles.sample(p, plan)
            val sampled = System.nanoTime()
            val tile = ShadeTiles.render(grid, plan, o)
            val done = System.nanoTime()
            stats.add(plan, tile, (done - started) / 1e6, (sampled - started) / 1e6, 0.0, 0, o, (started - requested) / 1e6, null)
            return tile.argb
        } finally {
            slots.release()
        }
    }

    /** The sun's shade of tile z/x/y from the composed pyramid [p] as a map of depth [depth] draws it. */
    private fun drawSun(p: DemPyramid, o: SunShadeOptions, z: Int, x: Int, y: Int, depth: Int): IntArray {
        slots.acquire()
        try {
            val plan = ShadeTiles.sunPlan(z, x, y, depth, o)
            return ShadeTiles.sunRender(ShadeTiles.sunSample(p, plan), plan, o).argb
        } finally {
            slots.release()
        }
    }
    // end T357

    /** T188: the `v` of the sun tiles' URL: the pack and the server's content version (the instant is `m`). */
    fun sunUrlVersion(): String = demIdentity + (online?.fetcher?.contentTag?.takeIf { it.isNotEmpty() }?.let { "-$it" } ?: "")

    /** What sun tile of the epoch minute [minute] draws. */
    fun sunOptions(minute: Long) = SunShadeOptions(minute * 60_000L)

    /**
     * T188: sun-and-shade tile z/x/y for the epoch minute [minute] as PNG: the pack's (cached) where its DEM covers the
     * tile, else the online DEM's, else a 404; a tile without data, or all in sun, is transparent.
     */
    fun sunTile(z: Int, x: Int, y: Int, minute: Long, packCovers: Boolean, pick: PickedTile? = null): TileResult {
        val o = sunOptions(minute)
        val sv = counters.sunServed
        try {
            val bytes = if (pick != null) { // T568
                picked(pick, o.key, z, x, y, counters.sunCacheHits) { s -> depthBytes(s, z, x, y) { d -> drawSun(s.pyramid, o, z, x, y, d) } }
            } else if (packCovers || online == null) {
                edgeFor(z, x, y)?.let { m -> cachedOrGenerate(o.key, m.key, z, x, y, counters.sunCacheHits) { edgeBytes(m, z, x, y) { d -> drawSun(m.pyramid, o, z, x, y, d) } } } // T357
                    ?: run {
                        val (p, identity) = pyramidFor(z, x, y) ?: run {
                            sv.notFound.incrementAndGet()
                            return TileResult.notFound()
                        }
                        cachedOrGenerate(o.key, identity, z, x, y, counters.sunCacheHits) { generateSun(p, o, z, x, y).first }
                    }
            } else {
                online.shadeTile(o.key, z, x, y) { p, _ -> generateSun(p, o, z, x, y).first }
            }
            sv.served.incrementAndGet()
            sv.bytes.addAndGet(bytes.size.toLong())
            return TileResult(200, "image/png", bytes)
        } catch (e: Throwable) {
            sv.errors.incrementAndGet()
            throw e
        }
    }

    /** T188: makes sun tile z/x/y (no cache) and says what it took; T194: [lowSunM] the low-sun range cap (the bench's `lowSunKm`). */
    private fun generateSun(
        p: DemPyramid, o: SunShadeOptions, z: Int, x: Int, y: Int, record: Boolean = true,
        lowSunM: Double = io.github.jasondorjeshort.dystopo.dem.Horizon.LOW_SUN_RANGE_M,
    ): Pair<ByteArray, Map<String, Any?>> {
        val requested = System.nanoTime()
        slots.acquire()
        try {
            val started = System.nanoTime()
            val plan = ShadeTiles.sunPlan(z, x, y, p.maxZoom, o, lowSunM = lowSunM)
            val terrain = ShadeTiles.sunSample(p, plan)
            val sampled = System.nanoTime()
            val tile = ShadeTiles.sunRender(terrain, plan, o)
            val rendered = System.nanoTime()
            val blank = tile.argb.all { it == 0 }
            val bytes = if (blank) emptyPng else encode(tile.argb, tile.size)
            val done = System.nanoTime()
            val detail = linkedMapOf<String, Any?>(
                "tile" to "$z/$x/$y", "minute" to o.minuteMs / 60_000L, "sampleZoom" to plan.base.sampleZoom,
                "altitudeDeg" to Math.round(plan.sun.apparentAltitudeDeg * 10) / 10.0, "azimuthDeg" to Math.round(plan.sun.azimuthDeg * 10) / 10.0,
                "ms" to ms(done - started), "waitMs" to ms(started - requested), "sampleMs" to ms(sampled - started),
                "marchMs" to tile.fieldMs, "composeMs" to tile.composeMs, "encodeMs" to ms(done - rendered),
                "cellsRead" to plan.windows.sumOf { it.first.width.toLong() * it.first.height },
                "marchSteps" to tile.marchSteps, "shadowPixels" to tile.shadowPixels, "noDataPixels" to tile.noDataPixels, "bytes" to bytes.size,
            )
            if (record) {
                if (blank) counters.sunTransparent.incrementAndGet()
                counters.sunStats.add(plan.base, tile, (done - started) / 1e6, (sampled - started) / 1e6, (done - rendered) / 1e6, bytes.size, o.key, (started - requested) / 1e6)
                counters.sunRecent.addLast(detail)
                while (counters.sunRecent.size > 32) counters.sunRecent.pollFirst()
            }
            return bytes to detail
        } finally {
            slots.release()
        }
    }

    /**
     * T188, `GET /shade/sun/bench`: makes the sun tile at [lat], [lon], zoom [z] for [epochMs] [repeat] times, bypassing
     * every cache, and reports each run (the phone's tile time); null when nothing covers it.
     */
    fun sunBench(lat: Double, lon: Double, z: Int, epochMs: Long, repeat: Int, lowSunM: Double = io.github.jasondorjeshort.dystopo.dem.Horizon.LOW_SUN_RANGE_M): Map<String, Any?>? {
        val x = WebMercator.lonToX(lon, z).toInt()
        val y = WebMercator.latToY(lat, z).toInt()
        val p = pyramidFor(z, x, y)?.first ?: online?.pyramid() ?: return null
        val o = SunShadeOptions(epochMs)
        val runs = (1..repeat.coerceIn(1, 10)).map { generateSun(p, o, z, x, y, record = false, lowSunM = lowSunM).second }
        val times = runs.map { it["ms"] as Double }
        return linkedMapOf("z" to z, "x" to x, "y" to y, "lowSunM" to lowSunM, "runs" to runs, "minMs" to times.min(), "maxMs" to times.max(), "avgMs" to Math.round(times.average() * 10) / 10.0)
    }

    /**
     * T188: the long-press card's point answer at [lat], [lon] for the local day of [epochMs] (T181's
     * [ShadeTiles.pointAnswer] over the pack under the point, else the online DEM); null without elevation data there.
     */
    fun pointAnswer(lat: Double, lon: Double, epochMs: Long): SunPointAnswer? {
        val p = pyramidAt(lat, lon) ?: return null
        return ShadeTiles.pointAnswer(p, lat, lon, epochMs).takeUnless { it.horizon.groundM.isNaN() }
    }

    // ---- T358 (ADR 0066 build task 4): the long-press card, the turn-back clock and the route tools read the one point read ----
    /**
     * T194: the DEM pyramid under [lat], [lon], or null; terrain shade along a route reads it. T358: what the phone holds there
     * composed by the map's rule ([io.github.jasondorjeshort.dystopo.app.terrain.PointRead.pyramidAt], held now with the
     * point's tile fetched behind where the network is deeper), else, where nothing is held, the online DEM's as before.
     */
    fun pyramidAt(lat: Double, lon: Double): DemPyramid? =
        runCatching { io.github.jasondorjeshort.dystopo.app.terrain.PointRead.pyramidAt(lat, lon, io.github.jasondorjeshort.dystopo.app.terrain.PointRead.Mode.BEHIND) }.getOrNull()
            ?: online?.pyramid()
    // end T358

    /** T193: a turn-back clock's terrain day at a point: [day] when the sweep answered, [noData] without elevation there. */
    class TerrainAt(val day: io.github.jasondorjeshort.dystopo.nav.Sun.TerrainDay?, val noData: Boolean, val sweepMs: Double?, val totalMs: Double, val error: String? = null)

    private val terrainDays = java.util.Collections.synchronizedMap(object : LinkedHashMap<String, TerrainAt>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, TerrainAt>?): Boolean = size > TERRAIN_CACHE
    })
    private val terrainPending = ConcurrentHashMap.newKeySet<String>()
    private val terrainSweeps = AtomicLong()
    private val terrainHits = AtomicLong()

    /**
     * T193: the turn-back clock's terrain day at [lat], [lon] (a line's end or a way-back anchor) for the local day of
     * [epochMs]: the cached answer, or null while the sweep ([pointAnswer]) runs on its own thread, started by the first
     * ask. Cached by point and date ([io.github.jasondorjeshort.dystopo.nav.Deadline.terrainKey]), the latest
     * [TERRAIN_CACHE] kept; a point with no elevation data is remembered as such. Non-blocking: the clock asks on every
     * reading, the main thread included.
     */
    fun terrainAt(lat: Double, lon: Double, epochMs: Long): TerrainAt? {
        val key = io.github.jasondorjeshort.dystopo.nav.Deadline.terrainKey(lat, lon, epochMs)
        terrainDays[key]?.let { terrainHits.incrementAndGet(); return it }
        if (terrainPending.add(key)) {
            terrainWorker.execute {
                val t0 = System.nanoTime()
                val r = try {
                    val a = pointAnswer(lat, lon, epochMs)
                    TerrainAt(a?.day, a == null, a?.sweepMs, ms(System.nanoTime() - t0))
                } catch (e: IllegalArgumentException) { // the sweep refuses a point with no elevation under it
                    TerrainAt(null, true, null, ms(System.nanoTime() - t0))
                } catch (e: Exception) {
                    android.util.Log.w("Dystopo", "terrain sunset at a line's end failed", e)
                    TerrainAt(null, true, null, ms(System.nanoTime() - t0), e.toString())
                }
                terrainSweeps.incrementAndGet()
                terrainDays[key] = r
                terrainPending.remove(key)
            }
        }
        return null
    }

    /** T193: `GET /nav/turnaround` `terrainCache`: the answers kept, the sweeps run, the hits and what is in flight. */
    fun terrainJson(): Map<String, Any?> = linkedMapOf(
        "sweeps" to terrainSweeps.get(), "hits" to terrainHits.get(), "pending" to terrainPending.toList(),
        "kept" to synchronized(terrainDays) {
            terrainDays.map { (k, v) ->
                linkedMapOf("key" to k, "noData" to v.noData, "terrainSunsetMs" to v.day?.sunsetMs, "flatSunsetMs" to v.day?.flat?.sunsetMs, "sweepMs" to v.sweepMs, "totalMs" to v.totalMs, "error" to v.error)
            }
        },
    )

    /** T188: `GET /shade` `sun.generation`. */
    fun sunJson(): Map<String, Any?> = counters.sunStats.json() + mapOf(
        "served" to counters.sunServed.json(),
        "diskCacheHits" to counters.sunCacheHits.get(),
        "transparentTiles" to counters.sunTransparent.get(),
        "recentDetail" to counters.sunRecent.toList().takeLast(12),
    )

    private fun ms(nanos: Long) = Math.round(nanos / 1e5) / 10.0

    /** `/stats` shadeGeneration. */
    fun json(): Map<String, Any?> = stats.json() + mapOf(
        "permits" to permits,
        "options" to options?.key,
        "served" to served.json(),
        "diskCacheHits" to cacheHits.get(),
        "waitedForSameTile" to waits.get(),
        "transparentTiles" to transparent.get(),
        "packFloorReads" to counters.packFloorReads.get(), // T104
        "blankAtPackFloor" to counters.blankAtPackFloor.get(), // T104: should stay 0
        "staleCacheFilesDeleted" to staleFilesDeleted.get(),
        "demDecoder" to TileService.decoderName, // T49: the shared pure-Kotlin decoder by default (pyramids from TileService)
        // T49: in the contour LRU; per option set and pack.
        "diskCache" to cache().byPrefix().filterKeys { it.startsWith(ContourCache.SHADE_VERSION + "-") }.let { d ->
            mapOf("tiles" to d.values.sumOf { it.first }, "bytes" to d.values.sumOf { it.second }, "dirs" to d.keys.sorted())
        },
    )

    companion object {
        /** T193: terrain answers kept per service (two or three per navigation: the end, a way-back anchor, a new day). */
        const val TERRAIN_CACHE = 16

        /** T193: the terrain sunset's sweeps, one at a time, off the UI thread and the tile permits. */
        private val terrainWorker = java.util.concurrent.Executors.newSingleThreadExecutor { r -> Thread(r, "dystopo-terrain-sunset").apply { isDaemon = true; priority = Thread.NORM_PRIORITY - 1 } }


        /** [FastPng]: Bitmap.compress took most of a tile's time. */
        private fun encode(argb: IntArray, size: Int): ByteArray = FastPng.encode(argb, size, size)

        /** One fully transparent tile, encoded once. */
        private val emptyPng: ByteArray by lazy { encode(IntArray(ShadeTiles.TILE_SIZE * ShadeTiles.TILE_SIZE), ShadeTiles.TILE_SIZE) }
    }
}
