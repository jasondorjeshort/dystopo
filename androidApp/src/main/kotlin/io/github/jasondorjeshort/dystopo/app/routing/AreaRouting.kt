package io.github.jasondorjeshort.dystopo.app.routing

import android.os.Process
import android.os.SystemClock
import android.util.Log
import io.github.jasondorjeshort.dystopo.app.DystopoApp
import io.github.jasondorjeshort.dystopo.app.areas.Areas
import io.github.jasondorjeshort.dystopo.app.online.HeapGuard
import io.github.jasondorjeshort.dystopo.app.search.AreaTiles
import io.github.jasondorjeshort.dystopo.app.search.PlaceSearch
import io.github.jasondorjeshort.dystopo.pmtiles.TileIds
import io.github.jasondorjeshort.dystopo.routing.EndDiscs
import io.github.jasondorjeshort.dystopo.routing.GraphBuildSize
import io.github.jasondorjeshort.dystopo.routing.GraphTileArchive
import io.github.jasondorjeshort.dystopo.routing.GraphTileFile
import io.github.jasondorjeshort.dystopo.routing.GraphTiler
import io.github.jasondorjeshort.dystopo.routing.RoutingGraphBuilder
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * T432 (ADR 0073, layer A): routes inside an area kept as tiles (a direct-mode download, no pack; [AreaTiles.areas]).
 *
 * - **The area's graph (A).** Per area, built from its vector tiles at their deepest zoom (capped at 14) in the online cache
 *   ([AreaTiles.source], the tiles present) by [RoutingGraphBuilder], kept beside its manifest as `files/areas/<id>-graph.idx`
 *   and rebuilt when its fingerprint (the area's id, versions and tiles present; elevation versions as the DEM's) changes.
 *   Nothing is built until a route has an end in the area. Before a build its peak heap is estimated from an even sample of
 *   its tiles ([RoutingGraphBuilder.measureTiles]) and asked of the heap guard ([HeapGuard.admitBuild], one build at a time
 *   with the packs' and the search index's), as a pack's graph is (T149); a refused area is `refused` and its routes use discs;
 *   asked again after [RoutePlanner.REFUSED_RETRY_MS].
 * - **End discs.** Where the area's graph is refused, each end in it gets a disc of its tiles ([EndDiscs.plan]: 5 km, halved
 *   to 1 km while its estimate does not fit the heap free now, doubled to 40 km while it reaches no primary-or-larger road),
 *   built at route time; two discs in one area that touch are one graph when the union fits. The last [EndDiscs.KEEP] discs
 *   are kept (least recently used dropped; also past the routing tile cache's budget). An end whose disc does not fit even at
 *   1 km refuses the route with [DISC_TOO_DENSE].
 * - **Precedence** at an end ([select]): a pack's graph (the end inside a pack's box), then the area's A, then a disc.
 *
 * `GET /route/status` carries [json]: each area's state (`areas`), the kept discs, and the last selection's layer per end
 * (`ends`: `pack`, `area` or `disc`, the disc's radius and sizes, build time and peak heap).
 */
object AreaRouting {
    /** One area's graph: its state and figures. Fields are written by [worker]. */
    class AreaState(val record: Areas.Record, val file: File) {
        @Volatile var status = "queued" // queued, loading, measuring, waiting, building, ready, refused, error
        @Volatile var size: GraphBuildSize? = null
        @Volatile var guard: HeapGuard.Admission? = null
        @Volatile var buildMs: Long? = null
        @Volatile var loadMs: Long? = null
        @Volatile var scanMs: Long? = null
        @Volatile var heapStartBytes: Long? = null
        @Volatile var peakHeapBytes: Long? = null
        @Volatile var refusedAt = 0L
        @Volatile var error: String? = null
        @Volatile var rebuildReason: String? = null
        @Volatile var archive: GraphTileArchive? = null
        @Volatile var nodes: Int? = null
        @Volatile var tiles: Int? = null
        @Volatile var done = 0
        @Volatile var total = 0
        val finished = CountDownLatch(1)
        val stamp: String = stampOf(record)
        val busy: Boolean get() = status in BUSY

        fun json(): Map<String, Any?> = linkedMapOf(
            "area" to record.id, "name" to record.name, "status" to status, "file" to file.path, "bytes" to file.takeIf { it.isFile }?.length(),
            "progress" to if (total > 0) linkedMapOf("tiles" to done, "of" to total) else null,
            "tiles" to tiles, "nodes" to (archive?.nodeCount ?: nodes), "edges" to archive?.edgeCount,
            "buildMs" to buildMs, "loadMs" to loadMs, "scanMs" to scanMs, "heapStartBytes" to heapStartBytes, "peakHeapBytes" to peakHeapBytes,
            "rebuildReason" to rebuildReason, "error" to error,
            "guard" to (guard?.json().orEmpty() + mapOf("size" to size?.json())).takeIf { size != null || guard != null },
            "routes" to if (status == "refused") "discs" else "area",
        )
    }

    private val BUSY = listOf("queued", "loading", "measuring", "waiting", "building")

    private fun stampOf(r: Areas.Record) = "${r.id}|${AreaTiles.versionsKeyOf(r.versions, null)}|${r.tiles}:${r.bytes}:${r.downloadMs}"

    private val worker = Executors.newSingleThreadExecutor { r ->
        Thread({ Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND); r.run() }, "dystopo-area-routing").apply { isDaemon = true }
    }

    private val states = ConcurrentHashMap<String, AreaState>()

    /** The area graph's file for area [id], beside its manifest. */
    fun fileFor(app: DystopoApp, id: String): File = File(File(app.filesDir, Areas.DIR), id + SUFFIX)

    const val SUFFIX = "-graph.idx"

    /** The area kept as tiles that holds ([lat], [lon]) (the smallest, as search names it), or null. */
    fun areaAt(app: DystopoApp, lat: Double, lon: Double): Areas.Record? = runCatching { PlaceSearch.areaAt(app, lat, lon)?.area?.record }.getOrNull()

    /** Starts (or returns) [r]'s graph state: loaded from its file, or built when it fits the heap. */
    fun ensure(app: DystopoApp, r: Areas.Record, rebuild: Boolean = false, force: Boolean = false): AreaState {
        synchronized(states) {
            val cur = states[r.id]
            val retry = cur?.status == "refused" && SystemClock.elapsedRealtime() - cur.refusedAt >= RoutePlanner.REFUSED_RETRY_MS
            if (cur != null && cur.stamp == stampOf(r) && !retry && (!rebuild || cur.busy)) return cur
            cur?.let { close(it) }
            val s = AreaState(r, fileFor(app, r.id))
            states[r.id] = s
            worker.execute { sweepOrphans(app); run(s, rebuild, force) }
            return s
        }
    }

    private fun close(s: AreaState) {
        s.archive?.let { RoutePlanner.tileCache.forget(it) }
        s.archive = null
    }

    /** The area's tile item at its deepest zoom (capped at 14): the zoom and the tile ids its shape holds. */
    private fun deepest(r: Areas.Record): Pair<Int, List<Long>>? {
        val item = AreaTiles.vectorItem(r) ?: return null
        val zMax = item.tiles.keys.maxOrNull() ?: return null
        val z = minOf(zMax, RoutingGraphBuilder.MAX_ZOOM)
        val set = item.tiles[z] ?: return null
        val ids = ArrayList<Long>(set.size)
        set.forEachRow { y, x0, x1 -> for (x in x0..x1) ids += TileIds.fromZxy(z, x, y) }
        return z to ids
    }

    private fun demKey(r: Areas.Record): String = "area-dem:" + AreaTiles.versionsKeyOf(r.versions, null)

    private fun run(s: AreaState, rebuild: Boolean, force: Boolean) {
        val r = s.record
        try {
            if (!rebuild && s.file.isFile) {
                s.status = "loading"
                val t0 = SystemClock.elapsedRealtime()
                val scan = AreaTiles.source(r) ?: error("the area has no vector tiles")
                s.scanMs = scan.ms
                val a = runCatching { GraphTileFile.open(s.file.readBytes()) }.getOrNull()
                if (a != null && a.source.fingerprint == scan.source.fingerprint && a.source.demFingerprint == demKey(r) && a.tileZoom == GraphTiler.ZOOM) {
                    s.archive = a
                    s.loadMs = SystemClock.elapsedRealtime() - t0
                    s.status = "ready"
                    return
                }
                s.rebuildReason = if (a == null) "unreadable" else "stale (the area's tiles changed)"
            } else {
                s.rebuildReason = if (rebuild) "requested" else "missing"
            }
            s.status = "measuring"
            val (z, ids) = deepest(r) ?: error("the area has no vector tiles")
            val pre = AreaTiles.prefixes(r)
            val size = RoutingGraphBuilder.measureTiles(z, ids) { tz, tx, ty -> AreaTiles.vectorTile(r, tz, tx, ty, pre) }
            s.size = size
            s.status = "waiting"
            HeapGuard.buildTurn {
                val admission = HeapGuard.admitBuild("area graph ${r.name}", size.estimateBytes, force, RoutePlanner.guardMaxBytes)
                s.guard = admission
                if (admission.refused) {
                    s.refusedAt = SystemClock.elapsedRealtime()
                    s.status = "refused"
                    Log.i(RoutePlanner.TAG, "area graph for ${r.name} refused (${size.tiles} tiles, estimate ${size.estimateBytes shr 20} MB): its routes use end discs")
                    return@buildTurn
                }
                s.status = "building"
                val w = HeapGuard.watch("area-graph")
                s.heapStartBytes = w.startBytes
                val t0 = SystemClock.elapsedRealtime()
                try {
                    val scan = AreaTiles.source(r) ?: error("the area has no vector tiles")
                    s.scanMs = scan.ms
                    val src = scan.source
                    val present = src.tileIds(z)
                    s.tiles = present.size
                    val sampler = runCatching { io.github.jasondorjeshort.dystopo.app.trips.Trips.demSampler() }.getOrNull()
                    val builder = RoutingGraphBuilder(sampler, demKey(r)) { d, n -> s.done = d; s.total = n }.withClock { SystemClock.elapsedRealtime() }
                    val g = builder.build(z, present, src.midLat, s.file.name, src.fingerprint, System.currentTimeMillis()) { tz, tx, ty -> src.tile(tz, tx, ty) }
                    val bytes = GraphTileFile.encode(g)
                    val tmp = File(s.file.path + ".tmp")
                    tmp.writeBytes(bytes)
                    if (!tmp.renameTo(s.file)) { s.file.delete(); tmp.renameTo(s.file) }
                    s.nodes = g.nodeCount
                    s.archive = GraphTileFile.open(bytes)
                    s.buildMs = SystemClock.elapsedRealtime() - t0
                    s.status = "ready"
                    Log.i(RoutePlanner.TAG, "built ${s.file.name}: ${g.nodeCount} nodes, ${g.edgeCount} edges from ${present.size} tiles in ${s.buildMs} ms (${builder.stats?.timingsMs})")
                } finally {
                    w.close()
                    s.peakHeapBytes = w.peakBytes
                }
            }
        } catch (e: Exception) {
            s.error = "${e.javaClass.simpleName}: ${e.message}"
            s.status = "error"
            Log.w(RoutePlanner.TAG, "area graph for ${r.name} failed", e)
        } finally {
            s.finished.countDown()
        }
    }

    // ---- End discs ----

    /** One disc built: its key (the area and its tiles), its graph, and how it was sized and built. */
    class Disc(val key: String, val areaId: String, val plans: List<EndDiscs.DiscPlan>, val tiles: List<Long>, val archive: GraphTileArchive, val bytes: Int,
               val buildMs: Long, val heapStartBytes: Long, val peakHeapBytes: Long, val guard: HeapGuard.Admission) {
        fun covers(areaId: String, lat: Double, lon: Double): Boolean =
            areaId == this.areaId && plans.any { p -> io.github.jasondorjeshort.dystopo.gpx.TrackStats.distanceM(p.lat, p.lon, lat, lon) <= p.radiusM / 2 }

        fun json(): Map<String, Any?> = linkedMapOf(
            "area" to areaId, "tiles" to tiles.size, "nodes" to archive.nodeCount, "edges" to archive.edgeCount, "bytes" to bytes,
            "buildMs" to buildMs, "heapStartBytes" to heapStartBytes, "peakHeapBytes" to peakHeapBytes,
            "radiiM" to plans.map { it.radiusM }, "plans" to plans.map { it.json() }, "guard" to guard.json(),
        )
    }

    /** The discs kept, most recently used last (at most [EndDiscs.KEEP], and their bytes within the routing tile cache's budget). */
    private val discs = ArrayList<Disc>()

    private fun keep(d: Disc) = synchronized(discs) {
        discs.removeAll { it.key == d.key }
        discs += d
        while (discs.size > EndDiscs.KEEP || (discs.size > 1 && discs.sumOf { it.bytes.toLong() } > RoutePlanner.tileCache.maxBytes)) {
            RoutePlanner.tileCache.forget(discs.removeAt(0).archive)
        }
    }

    private fun keptAt(areaId: String, lat: Double, lon: Double): Disc? = synchronized(discs) {
        discs.lastOrNull { it.covers(areaId, lat, lon) }?.also { discs.remove(it); discs += it }
    }

    /** The heap a disc's estimate must fit now: the test limit (`POST /route/guard?maxBytes=`) or the heap free now. */
    private fun limitNow(): Long = RoutePlanner.guardMaxBytes ?: HeapGuard.Heap.now().spareBytes

    /** Thrown when an end's disc does not fit even at its floor: the card says [DISC_TOO_DENSE]. */
    class DiscRefused(val plan: EndDiscs.DiscPlan) : Exception(DISC_TOO_DENSE)

    /**
     * Discs for [ends] (each (lat, lon)) in area [r]: one per end, or one for both when they touch and fit. Throws [DiscRefused]
     * when an end's disc does not fit at [EndDiscs.MIN_M].
     */
    private fun discsFor(r: Areas.Record, ends: List<Pair<Double, Double>>): List<Disc> {
        val (z, _) = deepest(r) ?: return emptyList()
        val item = AreaTiles.vectorItem(r) ?: return emptyList()
        val set = item.tiles[z] ?: return emptyList()
        val pre = AreaTiles.prefixes(r)
        val memo = HashMap<Long, EndDiscs.TileStats>()
        fun stats(id: Long): EndDiscs.TileStats = memo.getOrPut(id) { val t = TileIds.toZxy(id); EndDiscs.TileStats.of(AreaTiles.vectorTile(r, t.z, t.x, t.y, pre)) }
        val held = { x: Int, y: Int -> set.contains(x, y) && AreaTiles.present(z, x, y, pre) }
        val fits = { est: Long -> est <= limitNow() }
        val out = ArrayList<Disc>()
        val todo = ends.filter { (la, lo) -> keptAt(r.id, la, lo)?.also { if (it !in out) out += it } == null }
        if (todo.isEmpty()) return out
        val plans = todo.map { (la, lo) -> EndDiscs.plan(la, lo, z, held, { x, y -> stats(TileIds.fromZxy(z, x, y)) }, fits) }
        plans.firstOrNull { it.refused }?.let { throw DiscRefused(it) }
        val union = if (plans.size == 2) EndDiscs.union(plans[0], plans[1], ::stats, fits) else null
        val groups = if (union != null) listOf(plans to union) else plans.map { listOf(it) to it.tiles }
        for ((ps, tiles) in groups) out += build(r, z, ps, tiles, pre, ::stats)
        return out
    }

    private fun build(r: Areas.Record, z: Int, plans: List<EndDiscs.DiscPlan>, tiles: List<Long>, pre: List<String>, stats: (Long) -> EndDiscs.TileStats): Disc {
        val est = EndDiscs.estimateBytes(tiles.sumOf { stats(it).vertices })
        val key = "${r.id}:${tiles.size}:${tiles.sum()}"
        return HeapGuard.buildTurn {
            val admission = HeapGuard.admitBuild("end disc ${r.name}", est, false, RoutePlanner.guardMaxBytes)
            if (admission.refused) throw DiscRefused(plans.first())
            val w = HeapGuard.watch("disc")
            val t0 = SystemClock.elapsedRealtime()
            try {
                val sampler = runCatching { io.github.jasondorjeshort.dystopo.app.trips.Trips.demSampler() }.getOrNull()
                val midLat = plans.map { it.lat }.average()
                val g = RoutingGraphBuilder(sampler, demKey(r)).build(z, tiles, midLat, "${r.id}-disc", "disc:$key") { tz, tx, ty -> AreaTiles.vectorTile(r, tz, tx, ty, pre) }
                val bytes = GraphTileFile.encode(g)
                val ms = SystemClock.elapsedRealtime() - t0
                w.close() // the peak through the build, read below
                Log.i(RoutePlanner.TAG, "end disc in ${r.name}: ${tiles.size} tiles, radii ${plans.map { it.radiusM }}, ${g.nodeCount} nodes in $ms ms")
                Disc(key, r.id, plans, tiles, GraphTileFile.open(bytes), bytes.size, ms, w.startBytes, w.peakBytes, admission).also { keep(it) }
            } finally {
                w.close()
            }
        }
    }

    // ---- The selection per route ----

    /** What one end of a route used: its [layer] (`pack`, `area`, `disc` or `none`), the area, and the disc when one. */
    class End(val lat: Double, val lon: Double, val layer: String, val area: Areas.Record? = null, val disc: Disc? = null, val areaState: AreaState? = null) {
        fun json(): Map<String, Any?> = linkedMapOf(
            "lat" to lat, "lon" to lon, "layer" to layer, "area" to area?.id, "areaName" to area?.name,
            "radiusM" to (disc?.plans?.firstOrNull { io.github.jasondorjeshort.dystopo.gpx.TrackStats.distanceM(it.lat, it.lon, lat, lon) < 1.0 }?.radiusM
                ?: disc?.plans?.firstOrNull()?.radiusM),
            "disc" to disc?.json(),
            "buildMs" to (disc?.buildMs ?: areaState?.buildMs), "peakHeapBytes" to (disc?.peakHeapBytes ?: areaState?.peakHeapBytes),
        )
    }

    /** The layer per end and the graphs to add to the route's network. */
    class Selection(val ends: List<End>, val archives: List<GraphTileArchive>) {
        val boxes: List<DoubleArray> get() = ends.mapNotNull { e -> e.area?.area?.bounds?.let { b -> doubleArrayOf(b.minLon, b.minLat, b.maxLon, b.maxLat) } }
        /** An end routed on a disc, and the two ends not on one disc: no path between them can be on this network. */
        val discsApart: Boolean get() = discsApart(ends.map { it.layer to it.disc?.key })
        /** The route's outcome where this layer explains it (`discs-apart`), for `GET /route/status`; null otherwise. */
        @Volatile var outcome: String? = null
        /** Whether this selection was made for a route between these ends (within a metre). */
        fun isFor(fromLat: Double, fromLon: Double, toLat: Double, toLon: Double): Boolean =
            ends.size >= 2 && io.github.jasondorjeshort.dystopo.gpx.TrackStats.distanceM(ends.first().lat, ends.first().lon, fromLat, fromLon) < 1.0 &&
                io.github.jasondorjeshort.dystopo.gpx.TrackStats.distanceM(ends.last().lat, ends.last().lon, toLat, toLon) < 1.0
        fun json(): Map<String, Any?> = linkedMapOf("ends" to ends.map { it.json() }, "graphs" to archives.size, "discsApart" to discsApart, "outcome" to outcome)
    }

    /**
     * T432 (the verifier's FIX), pure: given each end's (layer, disc key), whether some end routes on a disc and the ends are
     * not all on one disc. Then a route that finds no path failed because the phone limited the network, not because no
     * road joins the ends: the card says [DISCS_APART] (layer B, T435, replaces it).
     */
    fun discsApart(ends: List<Pair<String, String?>>): Boolean {
        if (ends.none { it.first == "disc" }) return false
        val keys = ends.map { (layer, key) -> if (layer == "disc") key else null }
        return keys.any { it == null } || keys.distinct().size > 1
    }

    /** The failure's reason code for [DISCS_APART]. */
    const val DISCS_APART_REASON = "discs-apart"

    /** The last selection made ([select]), for `GET /route/status`. */
    @Volatile var last: Selection? = null
        private set

    /** Thrown when an end's area graph is still being built past the wait. */
    class Building(val state: AreaState) : Exception("the area's route network is still being built")

    /**
     * T432, the precedence at each of [ends]: inside a pack's box ([inPack]) the pack's graph; else in an area kept as tiles
     * its A (waiting up to [waitMs] for it to load or build), or, where A is refused, a disc. Off the routing worker; blocks.
     */
    fun select(app: DystopoApp, ends: List<Pair<Double, Double>>, waitMs: Long, inPack: (Double, Double) -> Boolean): Selection {
        val deadline = SystemClock.elapsedRealtime() + waitMs
        val out = ArrayList<End>()
        val needDisc = LinkedHashMap<String, MutableList<Int>>()
        val records = HashMap<String, Areas.Record>()
        for ((i, e) in ends.withIndex()) {
            val (la, lo) = e
            if (inPack(la, lo)) { out += End(la, lo, "pack"); continue }
            val r = areaAt(app, la, lo)
            if (r == null) { out += End(la, lo, "none"); continue }
            records[r.id] = r
            val s = ensure(app, r)
            val left = deadline - SystemClock.elapsedRealtime()
            if (s.busy && left > 0) s.finished.await(left, TimeUnit.MILLISECONDS)
            when {
                s.archive != null -> out += End(la, lo, "area", r, areaState = s)
                s.status == "refused" || s.status == "error" -> { out += End(la, lo, "disc", r, areaState = s); needDisc.getOrPut(r.id) { ArrayList() } += i }
                else -> throw Building(s)
            }
        }
        val built = ArrayList<GraphTileArchive>()
        for (s in out.mapNotNull { it.areaState?.archive }.distinct()) built += s
        for ((id, idx) in needDisc) {
            val ds = discsFor(records.getValue(id), idx.map { ends[it] })
            if (ds.isEmpty()) continue
            for (i in idx) {
                val e = out[i]
                out[i] = End(e.lat, e.lon, "disc", e.area, ds.firstOrNull { it.covers(id, e.lat, e.lon) } ?: ds.first(), e.areaState)
            }
            for (d in ds) if (d.archive !in built) built += d.archive
        }
        return Selection(out, built).also { last = it }
    }

    /** Whether an end at [lat], [lon] lies in an area kept as tiles (routable on its graph or a disc). */
    fun routable(app: DystopoApp, lat: Double, lon: Double): Boolean = areaAt(app, lat, lon) != null

    /**
     * T432, Offline maps' line: whether area [r]'s routes plan on end discs (its graph refused, or by its size likely to be):
     * a known state first; else its tiles at the deepest zoom times [TYPICAL_VERTICES_PER_TILE] against half the heap.
     */
    fun nearEndsOnly(r: Areas.Record): Boolean {
        states[r.id]?.takeIf { it.stamp == stampOf(r) }?.let { s ->
            if (s.status == "refused") return true
            if (s.archive != null || s.status == "building") return false
        }
        val tiles = runCatching { AreaTiles.vectorItem(r)?.tiles?.let { t -> t[minOf(t.keys.max(), RoutingGraphBuilder.MAX_ZOOM)]?.size } }.getOrNull() ?: return false
        return likelyTooLarge(tiles.toLong(), Runtime.getRuntime().maxMemory())
    }

    /** Pure, tested: an area of [tiles] at its deepest zoom likely too large for one graph on a heap of [heapMaxBytes]. */
    fun likelyTooLarge(tiles: Long, heapMaxBytes: Long): Boolean =
        RoutingGraphBuilder.estimatePeakBytes(tiles * TYPICAL_VERTICES_PER_TILE) > heapMaxBytes / 2

    /**
     * Routable vertices of an average z14 tile, for [nearEndsOnly] before any measure: the `rainier-park` area held about 106
     * (42,169 over 396 tiles, T432); an Alpine 2 x 2 degree box about 860; this sits between.
     */
    const val TYPICAL_VERTICES_PER_TILE = 400L

    /** Deletes `<id>-graph.idx` files beside the manifests whose area is gone. */
    fun sweepOrphans(app: DystopoApp) {
        runCatching {
            val keep = Areas.all().map { it.id }.toSet()
            File(app.filesDir, Areas.DIR).listFiles { f -> f.name.endsWith(SUFFIX) || f.name.endsWith("$SUFFIX.tmp") }.orEmpty().forEach { f ->
                val id = f.name.removeSuffix(".tmp").removeSuffix(SUFFIX)
                if (id !in keep) { f.delete(); states.remove(id)?.let { close(it) } }
            }
        }
    }

    /** `GET /route/status`: every area's graph state used this session, the discs kept, the last selection. */
    fun json(): Map<String, Any?> = linkedMapOf(
        "areas" to states.values.map { it.json() },
        "discs" to synchronized(discs) { discs.map { it.json() } },
        "last" to last?.json(),
        "discRule" to linkedMapOf("startM" to EndDiscs.START_M, "minM" to EndDiscs.MIN_M, "maxM" to EndDiscs.MAX_M, "keep" to EndDiscs.KEEP),
    )

    /** The areas' boxes (minLon, minLat, maxLon, maxLat), for the server fallback: an end in an area never goes to the server. */
    fun boxes(): List<DoubleArray> = runCatching { AreaTiles.areas().map { r -> r.area.bounds.let { b -> doubleArrayOf(b.minLon, b.minLat, b.maxLon, b.maxLat) } } }.getOrDefault(emptyList())

    /** Drops every area graph and disc (`POST /route/build?areas=1` rebuilds on the next use). */
    /** Drops every area graph and disc held in memory; with [app], deletes the area graphs' files too, so the next route
     *  measures and builds again under the heap guard's limit (a debug cap then forces discs). Returns the files deleted. */
    fun forgetAll(app: DystopoApp? = null): Int {
        synchronized(states) { states.values.forEach { close(it) }; states.clear() }
        synchronized(discs) { discs.forEach { RoutePlanner.tileCache.forget(it.archive) }; discs.clear() }
        if (app == null) return 0
        return File(app.filesDir, Areas.DIR).listFiles { f -> f.name.endsWith(SUFFIX) }.orEmpty().count { it.delete() }
    }
}

/** T432 (ADR 0073; ADR 0031, listed for the owner): the route card's line when an end's disc does not fit even at 1 km. */
const val DISC_TOO_DENSE = "This end is in a part of the map too dense to route on this phone now; move the end or try again"

/**
 * T432 (the verifier's FIX; ADR 0031, listed for the owner): the route card's line when the ends route on end discs that do
 * not join ([AreaRouting.discsApart]) and no path was found: the roads may exist; the phone planned only near each end.
 */
const val DISCS_APART = "This area is too large to route across on this phone; routes work near each end. Plan between closer points or download a smaller area"
