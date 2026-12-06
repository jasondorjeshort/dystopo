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
import io.github.jasondorjeshort.dystopo.routing.RoadsLayer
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
 *   asked again after [RoutePlanner.REFUSED_RETRY_MS]. T465: an estimate over the heap's whole size less its reserve
 *   ([cannotFit]) can never be admitted, so it is refused without the guard's wait and not asked again while the area is
 *   unchanged (`neverFits`): on v0.1.54 each route into a large area waited 10 s for memory that could not come.
 * - **End discs.** Where the area's graph is refused, each end in it gets a disc of its tiles ([EndDiscs.plan]: 5 km, halved
 *   to 1 km while its estimate does not fit the heap free now, doubled to 40 km while it reaches no primary-or-larger road),
 *   built at route time; two discs in one area that touch are one graph when the union fits. The last [EndDiscs.KEEP] discs
 *   are kept (least recently used dropped; also past the routing tile cache's budget). An end whose disc does not fit even at
 *   1 km refuses the route with [DISC_TOO_DENSE].
 * - **Precedence** at an end ([select]): a pack's graph (the end inside a pack's box), then the area's A, then a disc.
 *
 * `GET /route/status` carries [json]: each area's state (`areas`), the kept discs, and the last selection's layer per end
 * (`ends`: `pack`, `area` or `disc`, the disc's radius and sizes, build time and peak heap).
 *
 * T434 (ADR 0073, layer B): [Roads], the phone-wide major-roads graph `roads-z7-graph.idx` built from every z7 tile the areas hold
 * (the roads rows, [io.github.jasondorjeshort.dystopo.app.areas.RoadsRows]); its state is `GET /route/status` `roads`.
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
        /** T465: refused because the estimate exceeds the whole heap ([cannotFit]): kept refused while the area is unchanged. */
        @Volatile var neverFits = false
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
            "routes" to if (status == "refused") "discs" else "area", "neverFits" to neverFits, // T465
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
            val retry = cur?.status == "refused" && !cur.neverFits && SystemClock.elapsedRealtime() - cur.refusedAt >= RoutePlanner.REFUSED_RETRY_MS // T465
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
            // T465: an area graph that can never fit the heap is refused at once (the disc is its fallback); no 10 s wait.
            val never = RoutePlanner.guardMaxBytes == null && cannotFit(size.estimateBytes, Runtime.getRuntime().maxMemory())
            HeapGuard.buildTurn {
                val admission = HeapGuard.admitBuild("area graph ${r.name}", size.estimateBytes, force, RoutePlanner.guardMaxBytes, if (never) 0L else HeapGuard.BUILD_WAIT_MS)
                s.guard = admission
                if (admission.refused) {
                    s.neverFits = never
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

    /**
     * The layer per end and the graphs to add to the route's network. T465: [ms], where the selection's time went: `areas` (each
     * end's area graph loaded, built, or measured and refused, waits included), `discs` (the discs planned and built), `total`.
     */
    class Selection(val ends: List<End>, val archives: List<GraphTileArchive>, val ms: Map<String, Long> = emptyMap()) {
        val boxes: List<DoubleArray> get() = ends.mapNotNull { e -> e.area?.area?.bounds?.let { b -> doubleArrayOf(b.minLon, b.minLat, b.maxLon, b.maxLat) } }
        /** An end routed on a disc, and the two ends not on one disc: no path between them can be on this network. */
        val discsApart: Boolean get() = discsApart(ends.map { it.layer to it.disc?.key })
        /** The route's outcome where this layer explains it (`discs-apart`), for `GET /route/status`; null otherwise. */
        @Volatile var outcome: String? = null
        /** Whether this selection was made for a route between these ends (within a metre). */
        fun isFor(fromLat: Double, fromLon: Double, toLat: Double, toLon: Double): Boolean =
            ends.size >= 2 && io.github.jasondorjeshort.dystopo.gpx.TrackStats.distanceM(ends.first().lat, ends.first().lon, fromLat, fromLon) < 1.0 &&
                io.github.jasondorjeshort.dystopo.gpx.TrackStats.distanceM(ends.last().lat, ends.last().lon, toLat, toLon) < 1.0
        fun json(): Map<String, Any?> = linkedMapOf("ends" to ends.map { it.json() }, "graphs" to archives.size, "discsApart" to discsApart, "outcome" to outcome, "ms" to ms)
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
        val t0 = SystemClock.elapsedRealtime()
        val deadline = t0 + waitMs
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
        val t1 = SystemClock.elapsedRealtime()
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
        val t2 = SystemClock.elapsedRealtime()
        return Selection(out, built, linkedMapOf("areas" to t1 - t0, "discs" to t2 - t1, "total" to t2 - t0)).also { last = it }
    }

    /**
     * T465, pure (`LongRoutesTest`): whether a build estimated at [estimateBytes] can never be admitted on a heap of [heapMaxBytes]:
     * it exceeds the heap less the guard's reserve ([HeapGuard.Heap.reserveBytes]'s rule), whatever a trim or a wait frees.
     */
    fun cannotFit(estimateBytes: Long, heapMaxBytes: Long): Boolean =
        estimateBytes > heapMaxBytes - maxOf(HeapGuard.RESERVE_MIN_BYTES, heapMaxBytes / 8)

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

    // ---- T434: layer B, the major-roads graph (ADR 0073) ----

    /**
     * T434 (ADR 0073, layer B; ADR 0066's Holdings, ADR 0071's rules): the phone-wide graph [RoadsLayer.FILE_NAME] in `files/routing/`,
     * built by [RoutingGraphBuilder]'s coarse mode from every z7 tile the phone's areas hold ([held]: the roads rows, and an area at z7
     * alone; the tiles present in the cache under each record's keys, the routing purpose's members `map` and `area`, never the cache
     * of browsing nor the network) and rebuilt when their fingerprint ([RoadsLayer.fingerprint]: the tiles and the versions they were
     * fetched at) changes.
     *
     * - **When.** After a download that saved z7 tiles and after a removal of such a record ([changed], called by
     *   [io.github.jasondorjeshort.dystopo.app.areas.AreaDownload] and [Areas.remove]), on demand by the first long route (T448 calls
     *   [ensure]), and by `POST /route/build?roads=1`. Never at a start. The build runs only while the app is on screen
     *   ([io.github.jasondorjeshort.dystopo.app.Foreground.block] before it and before each tile read: ADR 0071, no notification of its
     *   own; a build begun on screen pauses at Home and goes on at the return).
     * - **The guard.** Measured first ([RoutingGraphBuilder.measureTiles] with `coarse = true`) and asked of the heap guard with the
     *   coarse estimate ([io.github.jasondorjeshort.dystopo.routing.GraphBuildSize.estimateBytes]); refused, its state is
     *   [RoadsLayer.REFUSED] (asked again after [RoutePlanner.REFUSED_RETRY_MS]; `force=1` builds without asking).
     * - **Its state** ([status], a [RoadsLayer.Status]): held, building, missing (no z7 tile: the offers say what a Get fetches), refused,
     *   error, or stale (tiles held, not loaded or built this session, or changed since). [archive] is B for the router (T435, T448).
     */
    object Roads {
        /** The z7 tiles held now: each tile's record and key prefixes, the versions, the countries of the rows, the middle latitude. */
        class Held(val read: Map<Long, Pair<Areas.Record, List<String>>>, val versions: List<String>, val rows: List<String>, val records: Int) {
            val ids: List<Long> = read.keys.sorted()
            val fingerprint: String = RoadsLayer.fingerprint(ids, versions)
            val midLat: Double get() = if (ids.isEmpty()) 0.0 else ids.map { id -> TileIds.toZxy(id).let { t -> tileLat(t.y + 0.5, t.z) } }.average()

            fun tile(z: Int, x: Int, y: Int): ByteArray? = read[TileIds.fromZxy(z, x, y)]?.let { (r, pre) -> AreaTiles.vectorTile(r, z, x, y, pre) }
        }

        private fun tileLat(y: Double, z: Int): Double = Math.toDegrees(Math.atan(Math.sinh(Math.PI * (1 - 2 * y / (1 shl z)))))

        /** One build or load of B: its figures, written by [run]. */
        class State(val held: Held, val file: File) {
            @Volatile var status = "queued" // queued, loading, measuring, waiting, building, ready, refused, error
            @Volatile var size: GraphBuildSize? = null
            @Volatile var guard: HeapGuard.Admission? = null
            @Volatile var buildMs: Long? = null
            @Volatile var loadMs: Long? = null
            @Volatile var heapStartBytes: Long? = null
            @Volatile var peakHeapBytes: Long? = null
            @Volatile var refusedAt = 0L
            @Volatile var error: String? = null
            @Volatile var rebuildReason: String? = null
            @Volatile var archive: GraphTileArchive? = null
            @Volatile var timings: Map<String, Long>? = null
            @Volatile var healed: Int? = null
            @Volatile var done = 0
            @Volatile var total = 0
            @Volatile var waitedForScreenMs = 0L
            val startedAt = System.currentTimeMillis()
            val finished = CountDownLatch(1)
            val busy: Boolean get() = status in BUSY

            fun json(): Map<String, Any?> = linkedMapOf(
                "status" to status, "file" to file.path, "tiles" to held.ids.size, "records" to held.records,
                "progress" to if (total > 0) linkedMapOf("tiles" to done, "of" to total) else null,
                "size" to size?.json(), "guard" to guard?.json(), "rebuildReason" to rebuildReason, "timingsMs" to timings, "healed" to healed,
                "waitedForScreenMs" to waitedForScreenMs,
            )
        }

        private val executor = Executors.newSingleThreadExecutor { r ->
            Thread({ Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND); r.run() }, "dystopo-roads-graph").apply { isDaemon = true }
        }

        @Volatile var state: State? = null
            private set

        /** B's file: `files/routing/roads-z7-graph.idx`. */
        fun file(app: DystopoApp): File = File(File(app.filesDir, DIR), RoadsLayer.FILE_NAME)

        const val DIR = "routing"

        /** B for the router: the graph built or read for the tiles held now, or null ([ensure] makes it). */
        fun archive(): GraphTileArchive? = state?.takeIf { it.status == "ready" }?.archive

        /**
         * The z7 tiles the phone's areas hold now ([Areas.keptWhole] or with parts held; not a sky view's read; at z7 among their held
         * zooms, so the roads rows and the areas at z7 alone): each tile present under its record's keys, the first record that holds it.
         */
        fun held(): Held {
            val read = HashMap<Long, Pair<Areas.Record, List<String>>>()
            val versions = ArrayList<String>()
            val recs = Areas.all().filter { r ->
                r.pack == null && r.opaque == null && !Areas.peakNames(r) && (Areas.keptWhole(r) || Areas.partsHeld(r)) &&
                    r.heldArea.osmZooms()?.contains(RoadsLayer.ZOOM) == true
            }
            for (r in recs) {
                val set = AreaTiles.vectorItem(r)?.tiles?.get(RoadsLayer.ZOOM) ?: continue
                val pre = AreaTiles.prefixes(r)
                var n = 0
                set.forEachRow { y, x0, x1 ->
                    for (x in x0..x1) {
                        val id = TileIds.fromZxy(RoadsLayer.ZOOM, x, y)
                        if (id !in read && AreaTiles.present(RoadsLayer.ZOOM, x, y, pre)) { read[id] = r to pre; n++ }
                    }
                }
                if (n > 0) versions += "${r.id}=${AreaTiles.versionsKey(r)}"
            }
            val rows = io.github.jasondorjeshort.dystopo.app.areas.RoadsRows.rows(recs).map { it.second.code }
            return Held(read, versions, rows, recs.size)
        }

        /**
         * Starts (or returns) B for the tiles held now: read from its file when its fingerprint is theirs, else measured and built under
         * the heap guard ([force]: without asking it; [rebuild]: built even when the file is current). Null with no z7 tile held (then
         * any old file is deleted).
         */
        fun ensure(app: DystopoApp, rebuild: Boolean = false, force: Boolean = false): State? = synchronized(this) {
            val h = held()
            if (h.ids.isEmpty()) { drop(app); return@synchronized null }
            val cur = state
            val retry = cur?.status == "refused" && (force || SystemClock.elapsedRealtime() - cur.refusedAt >= RoutePlanner.REFUSED_RETRY_MS)
            if (cur != null && cur.held.fingerprint == h.fingerprint && !retry && cur.status != "error" && (!rebuild || cur.busy)) return@synchronized cur
            cur?.let { close(it) }
            val s = State(h, file(app))
            state = s
            executor.execute { run(s, rebuild, force) }
            s
        }

        /**
         * A download saved z7 tiles, or a record holding some was removed: B is made again for the tiles held now (on screen only), or,
         * with none left, dropped with its file.
         */
        fun changed(app: DystopoApp) {
            ensure(app)
        }

        private fun close(s: State) {
            s.archive?.let { RoutePlanner.tileCache.forget(it) }
            s.archive = null
        }

        /** No z7 tile held: B is dropped and its file deleted. */
        private fun drop(app: DystopoApp) {
            state?.let { close(it) }
            state = null
            runCatching { file(app).delete() }
        }

        private fun run(s: State, rebuild: Boolean, force: Boolean) {
            val h = s.held
            try {
                // ADR 0071: B is built while the app is on screen; begun there, it pauses at Home and goes on at the return.
                val w0 = SystemClock.elapsedRealtime()
                io.github.jasondorjeshort.dystopo.app.Foreground.block()
                s.waitedForScreenMs = SystemClock.elapsedRealtime() - w0
                if (!rebuild && s.file.isFile) {
                    s.status = "loading"
                    val t0 = SystemClock.elapsedRealtime()
                    val a = runCatching { GraphTileFile.open(s.file.readBytes()) }.getOrNull()
                    if (a != null && a.source.fingerprint == h.fingerprint && a.tileZoom == GraphTiler.ZOOM) {
                        s.archive = a
                        s.loadMs = SystemClock.elapsedRealtime() - t0
                        s.status = "ready"
                        return
                    }
                    s.rebuildReason = if (a == null) "unreadable" else "stale (the z7 tiles held changed)"
                } else {
                    s.rebuildReason = if (rebuild) "requested" else "missing"
                }
                s.status = "measuring"
                val size = RoutingGraphBuilder.measureTiles(RoadsLayer.ZOOM, h.ids, coarse = true) { z, x, y -> h.tile(z, x, y) }
                s.size = size
                s.status = "waiting"
                HeapGuard.buildTurn {
                    val admission = HeapGuard.admitBuild("roads graph", size.estimateBytes, force, RoutePlanner.guardMaxBytes)
                    s.guard = admission
                    if (admission.refused) {
                        s.refusedAt = SystemClock.elapsedRealtime()
                        s.status = "refused"
                        Log.i(RoutePlanner.TAG, "roads graph refused (${size.tiles} tiles, estimate ${size.estimateBytes shr 20} MB)")
                        return@buildTurn
                    }
                    s.status = "building"
                    val w = HeapGuard.watch("roads-graph")
                    s.heapStartBytes = w.startBytes
                    val t0 = SystemClock.elapsedRealtime()
                    try {
                        val builder = RoutingGraphBuilder(coarse = true) { d, n -> s.done = d; s.total = n }.withClock { SystemClock.elapsedRealtime() }
                        val g = builder.build(RoadsLayer.ZOOM, h.ids, h.midLat, RoadsLayer.FILE_NAME, h.fingerprint, System.currentTimeMillis()) { z, x, y ->
                            io.github.jasondorjeshort.dystopo.app.Foreground.block() // ADR 0071: off the screen the build waits
                            h.tile(z, x, y)
                        }
                        val bytes = GraphTileFile.encode(g)
                        s.file.parentFile?.mkdirs()
                        val tmp = File(s.file.path + ".tmp")
                        tmp.writeBytes(bytes)
                        if (!tmp.renameTo(s.file)) { s.file.delete(); tmp.renameTo(s.file) }
                        s.archive = GraphTileFile.open(bytes)
                        s.buildMs = SystemClock.elapsedRealtime() - t0
                        s.timings = builder.stats?.timingsMs
                        s.healed = builder.stats?.healed
                        s.status = "ready"
                        Log.i(RoutePlanner.TAG, "built ${RoadsLayer.FILE_NAME}: ${g.nodeCount} nodes, ${g.edgeCount} edges from ${h.ids.size} tiles in ${s.buildMs} ms (${builder.stats?.timingsMs})")
                    } finally {
                        w.close()
                        s.peakHeapBytes = w.peakBytes
                    }
                }
            } catch (e: Exception) {
                s.error = "${e.javaClass.simpleName}: ${e.message}"
                s.status = "error"
                Log.w(RoutePlanner.TAG, "roads graph failed", e)
            } finally {
                s.finished.countDown()
            }
        }

        /** B's state now ([RoadsLayer.Status]) for `GET /route/status` `roads` and the route card (T448): no build is started here. */
        fun status(app: DystopoApp): RoadsLayer.Status {
            val h = held()
            val records = Areas.all()
            val offers = runCatching { io.github.jasondorjeshort.dystopo.app.areas.RoadsRows.offers(records) }.getOrDefault(emptyList())
            val s = state
            val word = when {
                h.ids.isEmpty() -> RoadsLayer.MISSING
                s == null -> if (fileFingerprint(app) == h.fingerprint) RoadsLayer.HELD else RoadsLayer.STALE // on disk, not yet opened this run
                s.busy -> RoadsLayer.BUILDING
                s.status == "refused" -> RoadsLayer.REFUSED
                s.status == "error" -> RoadsLayer.ERROR
                s.status == "ready" && s.held.fingerprint == h.fingerprint -> RoadsLayer.HELD
                else -> RoadsLayer.STALE
            }
            val a = s?.archive
            return RoadsLayer.Status(
                state = word, tiles = h.ids.size, rows = h.rows, offers = offers, nodes = a?.nodeCount, edges = a?.edgeCount,
                fileBytes = file(app).takeIf { it.isFile }?.length(), buildMs = s?.buildMs, loadMs = s?.loadMs, peakHeapBytes = s?.peakHeapBytes,
                heapStartBytes = s?.heapStartBytes, estimateBytes = s?.size?.estimateBytes, needBytes = s?.size?.estimateBytes?.takeIf { word == RoadsLayer.REFUSED },
                fingerprint = h.fingerprint.takeIf { h.ids.isNotEmpty() }, builtFingerprint = s?.held?.fingerprint, error = s?.error,
            )
        }

        @Volatile private var fileMemo: Triple<Long, Long, String?>? = null

        /** The fingerprint B's file was built for (read once per file length and time), null without a readable file. */
        private fun fileFingerprint(app: DystopoApp): String? {
            val f = file(app)
            if (!f.isFile) return null
            val m = fileMemo
            if (m != null && m.first == f.length() && m.second == f.lastModified()) return m.third
            val fp = runCatching { GraphTileFile.open(f.readBytes()).source.fingerprint }.getOrNull()
            fileMemo = Triple(f.length(), f.lastModified(), fp)
            return fp
        }

        /** `GET /route/status` `roads`'s build details (the last build or load this session). */
        fun json(): Map<String, Any?> = linkedMapOf("build" to state?.json())
    }
    // end T434

    // ---- T448 (ADR 0073, the join on the phone): each end's map for [LongRoutes] ----

    /**
     * The detailed map an area or disc end routes on, for the join ([LongRoutes.EndMap]): the area's A (its tiles at the
     * deepest zoom, as the tour holds an area) or the end's disc (its tiles); null for a pack's end or none.
     */
    fun endMap(e: End): LongRoutes.EndMap? {
        val r = e.area ?: return null
        val b = r.area.bounds
        val box = doubleArrayOf(b.minLon, b.minLat, b.maxLon, b.maxLat)
        return when (e.layer) {
            "area" -> {
                val a = e.areaState?.archive ?: return null
                LongRoutes.EndMap("area:${r.id}", box) { deepest(r)?.let { (z, ids) -> LongRoutes.detail(r.name, a, z, ids) } }
            }
            "disc" -> {
                val d = e.disc ?: return null
                val z = deepest(r)?.first ?: return null
                val ts = d.tiles.map { TileIds.toZxy(it) }
                fun lon(x: Int) = x / Math.pow(2.0, z.toDouble()) * 360 - 180
                fun lat(y: Int) = Math.toDegrees(Math.atan(Math.sinh(Math.PI * (1 - 2.0 * y / (1 shl z)))))
                val dBox = if (ts.isEmpty()) box else doubleArrayOf(lon(ts.minOf { it.x }), lat(ts.maxOf { it.y } + 1), lon(ts.maxOf { it.x } + 1), lat(ts.minOf { it.y }))
                LongRoutes.EndMap("disc:${d.key}", dBox) { LongRoutes.detail("${r.name} disc", d.archive, z, d.tiles) }
            }
            else -> null
        }
    }
    // end T448
}

/** T432 (ADR 0073; ADR 0031, listed for the owner): the route card's line when an end's disc does not fit even at 1 km. */
const val DISC_TOO_DENSE = "This end is in a part of the map too dense to route on this phone now; move the end or try again"

/**
 * T432 (the verifier's FIX; ADR 0031, listed for the owner): the route card's line when the ends route on end discs that do
 * not join ([AreaRouting.discsApart]) and no path was found: the roads may exist; the phone planned only near each end. Since
 * T448 only a walk, hike or bike route shows it (a drive joins on the major roads). T465: no "download a smaller area" (it
 * does not help), and the card offers "Plan as a drive".
 */
const val DISCS_APART = "This area is too large to route across on this phone on foot or by bike; routes work near each end. Plan between closer points, or plan it as a drive on the major roads"
