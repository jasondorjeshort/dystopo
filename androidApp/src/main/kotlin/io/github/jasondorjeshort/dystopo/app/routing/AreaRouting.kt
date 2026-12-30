package io.github.jasondorjeshort.dystopo.app.routing

import android.os.Process
import android.os.SystemClock
import android.util.Log
import io.github.jasondorjeshort.dystopo.app.DystopoApp
import io.github.jasondorjeshort.dystopo.app.FileRangeSource
import io.github.jasondorjeshort.dystopo.app.areas.Areas
import io.github.jasondorjeshort.dystopo.app.online.HeapGuard
import io.github.jasondorjeshort.dystopo.app.search.AreaTiles
import io.github.jasondorjeshort.dystopo.app.search.PlaceSearch
import io.github.jasondorjeshort.dystopo.app.storage.ReplaceFile
import io.github.jasondorjeshort.dystopo.packs.HeldPart
import io.github.jasondorjeshort.dystopo.pmtiles.TileIds
import io.github.jasondorjeshort.dystopo.routing.EndDiscs
import io.github.jasondorjeshort.dystopo.routing.GraphBuildSize
import io.github.jasondorjeshort.dystopo.routing.GraphTileArchive
import io.github.jasondorjeshort.dystopo.routing.GraphTileFile
import io.github.jasondorjeshort.dystopo.routing.GraphTiler
import io.github.jasondorjeshort.dystopo.routing.PartitionedGraphBuild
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
 *   ([AreaTiles.source], the tiles present) by [RoutingGraphBuilder], kept as pieces (T578a below; above z11 `files/areas/<id>-graph.idx`)
 *   and rebuilt when its fingerprint (the area's id, versions and tiles present; elevation versions as the DEM's) changes.
 *   T473: built under the download's notification ([io.github.jasondorjeshort.dystopo.app.areas.DownloadWorker]'s last stage: after
 *   the area's download, at an opening for an area whose graph is owed ([owed]), or asked by a route), never at a start without a
 *   screen, and only on screen or under that notification ([pauseFor]). Before a build its peak heap is estimated from an even sample of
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
 * - **T578a (ADR 0089 item 11): by pieces.** An area read at z11 or deeper (every area at Full, Medium or Less detail) has no
 *   graph file of its own: it routes on the pieces of its map blocks ([RoutePieces]), which any area or map over the same ground
 *   shares, each built from the copy the phone picked for the block. A block whose piece is current costs nothing; the guard is
 *   asked for one piece's estimate at a time ([RoutePieces.admit]; [cannotFit] and `neverFits` apply to it), and each is built in
 *   a build turn of its own and is on the disk before the next, so a kill, a Cancel or a refusal loses at most the one in work.
 *   A graph file from before there were pieces answers at once and is taken over, not built again ([PieceRun.adopt]); it is
 *   deleted when every block is current. While a block is brought up to date after another copy became its pick, the piece this
 *   area had there answers. With nothing to answer yet, [select] waits up to the plan's wait; past it an end takes a disc
 *   ([endLayer], `discBecause` `building`) and the build goes on. A route on A settles up to [areaMaxSettled]; past it a drive
 *   joins discs on B and a walk, hike or bike route fails with its own line ([LongRoutes.SameArea]). An area read above z11
 *   builds one graph file in one pass as before.
 *
 * `GET /route/status` carries [json]: each area's state (`areas`), the kept discs, and the last selection's layer per end
 * (`ends`: `pack`, `area` or `disc`, the disc's radius and sizes, build time and peak heap).
 *
 * T434 (ADR 0073, layer B): [Roads], the phone-wide major-roads graph `roads-z7-graph.idx` built from every z7 tile the areas hold
 * (the roads rows, [io.github.jasondorjeshort.dystopo.app.areas.RoadsRows]); its state is `GET /route/status` `roads`.
 */
object AreaRouting {
    /** One area's graph: its state and figures. Fields are written by [worker]. */
    class AreaState(val record: Areas.Record, val file: File) : GraphBuild {
        override val buildId: String get() = record.id
        override val buildName: String get() = record.name
        @Volatile override var status = "queued" // queued, loading, measuring, waiting, building, paused (T473), ready, refused, error, cancelled (T473)
        @Volatile var size: GraphBuildSize? = null
        @Volatile var guard: HeapGuard.Admission? = null
        @Volatile var buildMs: Long? = null
        @Volatile var loadMs: Long? = null
        @Volatile var scanMs: Long? = null
        /** T578a: how long the look for what there is took ([lookUp]). */
        @Volatile var lookMs: Long? = null
        /** T473: the user's Cancel (the notification's, the row's): the build stops before its next partition, its staging kept, the area marked. */
        @Volatile var userCancelled = false
        /** T473: the build's last progress line in the log ([BuildLog]). */
        val log = BuildLog()
        @Volatile var heapStartBytes: Long? = null
        @Volatile var peakHeapBytes: Long? = null
        @Volatile var refusedAt = 0L
        /** T465: refused because the estimate exceeds the whole heap ([cannotFit]): kept refused while the area is unchanged. */
        @Volatile var neverFits = false
        @Volatile var error: String? = null
        @Volatile var rebuildReason: String? = null
        @Volatile var archive: GraphTileArchive? = null
        /** T472: the graph file opened for ranged reads ([AreaGraphFiles.open]), closed with the state. */
        @Volatile var source: FileRangeSource? = null
        @Volatile var nodes: Int? = null
        @Volatile var edges: Int? = null
        @Volatile var tiles: Int? = null
        @Volatile override var done = 0
        @Volatile override var total = 0
        /** T472: the partitions measured ([AreaGraphFiles.measure]); null for an area read above z11 (built in one pass). */
        @Volatile var sizes: Sizes? = null
        /** T472: `partitioned` or `one-pass`. */
        @Volatile var build: String? = null
        @Volatile var resumedFrom: Int? = null
        @Volatile var refusedPartition: Map<String, Any?>? = null
        /** T472: set when the state is replaced or dropped; the build stops before its next piece (those built stay). */
        @Volatile var cancelled = false
        val finished = CountDownLatch(1)
        val stamp: String = stampOf(record)
        override val busy: Boolean get() = status in BUSY
        /** T578a: the pieces the area routes on, also while others are taken over or built; null: none answer yet, or one file ([archive]). */
        @Volatile var net: PieceNet? = null
        /** T578a: counted down when the area can be routed on, or its build ended. */
        val answers = CountDownLatch(1)
        /** T578a: what the area routed on before a tile changed, for a route that comes while it is looked up again. */
        @Volatile var before: PieceNet? = null

        /** T578a: waits up to [ms] for a network to route on; one from [before] after [RoutePieces.LOOK_MS]. */
        fun await(ms: Long) {
            answers.await(if (before != null) minOf(ms, RoutePieces.LOOK_MS) else ms, TimeUnit.MILLISECONDS)
            if (net == null) before?.let { net = it }
        }
        /** T578a: what [net] was looked up under. */
        @Volatile var seen: RoutePieces.Seen? = null

        /** T578a: the builds in a row that failed, this one's among them ([RoutePieces.again]). */
        @Volatile var failure: RoutePieces.Failure? = null
        val piecesBuilt = java.util.concurrent.atomic.AtomicInteger()
        val piecesAdopted = java.util.concurrent.atomic.AtomicInteger()
        val piecesFetched = java.util.concurrent.atomic.AtomicInteger() // T583a
        val routable: Boolean get() = net != null || archive != null

        fun json(): Map<String, Any?> = linkedMapOf(
            "area" to record.id, "name" to record.name, "status" to status, "file" to file.path, "bytes" to (net?.bytes ?: file.takeIf { it.isFile }?.length()),
            "progress" to if (total > 0) linkedMapOf("partitions" to done, "of" to total) else null,
            "tiles" to (tiles ?: size?.tiles), "nodes" to (archive?.nodeCount ?: nodes), "edges" to (archive?.edgeCount ?: edges),
            "buildMs" to buildMs, "loadMs" to loadMs, "lookMs" to lookMs, "scanMs" to scanMs, "heapStartBytes" to heapStartBytes, "peakHeapBytes" to peakHeapBytes,
            "rebuildReason" to rebuildReason, "error" to error,
            "guard" to (guard?.json().orEmpty() + mapOf("size" to size?.json())).takeIf { size != null || guard != null },
            "routes" to if (status == "refused") "discs" else "area", "neverFits" to neverFits, // T465
            // T472, T578a: the pieces: of how many blocks, built and taken over this time, current before; the densest one's estimate.
            "build" to build, "partitions" to if (build != "partitioned") null else linkedMapOf(
                "count" to total, "current" to done, "built" to piecesBuilt.get(), "adopted" to piecesAdopted.get(), "fetched" to piecesFetched.get(), "resumedFrom" to resumedFrom, "answering" to net?.files?.size, "measure" to sizes?.json(),
            ),
            "peakPartitionBytes" to sizes?.densestEstimateBytes,
            "refusedPartition" to refusedPartition, "readsOnDemand" to (source != null || net != null),
            "userCancelled" to userCancelled.takeIf { it }, // T473
        )
    }

    private val BUSY = listOf("queued", "loading", "measuring", "waiting", "building", "paused") // T473: paused

    internal fun stampOf(r: Areas.Record) = "${r.id}|${AreaTiles.versionsKeyOf(r.versions, null)}|${AreaTiles.heldKey(r)}"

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
            val again = cur?.status == "cancelled" // T473: a cancelled build goes on from its staging when asked again
            // T578a: looked up again when a tile somewhere changed or a piece was found damaged; one that is current costs no build
            val moved = (cur?.net != null || cur?.status == "error") && RoutePieces.again(cur?.status, cur?.seen, RoutePieces.seen(app), cur?.failure)
            if (cur != null && cur.stamp == stampOf(r) && !retry && !again && !moved && (!rebuild || cur.busy)) return cur
            val before = cur?.net?.takeIf { moved && !rebuild && cur.stamp == stampOf(r) && cur.seen?.damaged == RoutePieces.seen(app).damaged }
            cur?.let { close(it) }
            val s = AreaState(r, fileFor(app, r.id))
            s.before = before
            if (moved && cur?.status == "error" && cur.stamp == s.stamp) s.failure = cur.failure
            states[r.id] = s
            val looked = RoutePieces.looker.submit(java.util.concurrent.Callable { lookUp(app, s, rebuild) })
            worker.execute { sweepOrphans(app); run(s, looked, rebuild, force) }
            return s
        }
    }

    private fun close(s: AreaState) {
        s.cancelled = true
        s.archive?.let { RoutePlanner.tileCache.forget(it) }
        s.archive = null
        s.net = null
        runCatching { s.source?.close() }
        s.source = null
    }

    /** T578a: the zoom of the area's deepest tiles (capped at 14) and the map blocks they lie in; null without a map tile. */
    private fun squaresOf(r: Areas.Record): Pair<Int, List<Square>>? {
        val item = AreaTiles.vectorItem(r) ?: return null
        val z = minOf(item.tiles.keys.maxOrNull() ?: return null, RoutingGraphBuilder.MAX_ZOOM)
        val up = z - PartitionedGraphBuild.ZOOM
        val out = LinkedHashSet<Square>()
        if (up >= 0) (item.tiles[z] ?: return null).forEachRow { y, x0, x1 -> for (x in (x0 shr up)..(x1 shr up)) out += Square(x, y shr up) }
        return z to out.toList()
    }

    private val blockSets = ConcurrentHashMap<String, Pair<String, Set<Square>>>()

    /** T578b: the blocks of area [id], kept while it is the same; none for one read above z11 or gone. */
    fun blocksOf(id: String): Set<Square> {
        val r = Areas.get(id) ?: return emptySet()
        return blocksOf(r)
    }

    /** T573b: every block of area [id], also those that an unfinished one does not have whole yet: what its download or its removal changes. */
    fun allBlocksOf(id: String): Set<Square> = Areas.get(id)?.let { if (AreaTiles.isUnfinished(it)) AreaTiles.whole.all(it) else blocksOf(it) }.orEmpty()

    private fun blocksOf(r: Areas.Record): Set<Square> {
        val id = r.id
        val stamp = stampOf(r)
        blockSets[id]?.takeIf { it.first == stamp }?.let { return it.second }
        val (z, squares) = runCatching { squaresOf(r) }.getOrNull() ?: return emptySet()
        return (if (z >= PartitionedGraphBuild.ZOOM) squares.toSet() else emptySet()).also { blockSets[id] = stamp to it }
    }

    /** T578b: the graphs the areas read above z11 have open, for [RoutePlanner.standing]. */
    fun opened(): Map<String, GraphTileArchive> = states.mapNotNull { (id, s) -> s.archive?.let { id to it } }.toMap()

    /** T578a: the blocks of every area read at z11 or deeper. T620: asked one at a time, of an unfinished area without counting the others. */
    fun blocks(): Ground = Ground(AreaTiles.tiled())

    class Ground(areas: List<Areas.Record>) {
        private val unfinished = areas.filter(AreaTiles::isUnfinished)
        private val finished = areas.filter(AreaTiles::keptAsTiles).flatMapTo(HashSet()) { blocksOf(it) }

        operator fun contains(s: Square): Boolean = s in finished || unfinished.any { AreaTiles.holds(it, s) == true }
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

    /** The zoom of [deepest]. T620: of an unfinished area without looking for its whole blocks. */
    private fun deepestZoom(r: Areas.Record): Int? = AreaTiles.vectorItem(r, all = true)?.tiles?.keys?.maxOrNull()?.let { minOf(it, RoutingGraphBuilder.MAX_ZOOM) }

    private fun demKey(r: Areas.Record): String = "area-dem:" + AreaTiles.versionsKeyOf(r.versions, null)

    /** T472: the state was replaced or dropped mid-build. */
    private class Cancelled : Exception("the area changed or its graph was dropped")

    private fun run(s: AreaState, looked: java.util.concurrent.Future<RoutePieces.Looked?>, rebuild: Boolean, force: Boolean) {
        val r = s.record
        try {
            RoutePieces.of(looked)?.let { pieces(s, it, rebuild, force); return }
            if (!rebuild && s.file.isFile) {
                s.status = "loading"
                val t0 = SystemClock.elapsedRealtime()
                val scan = AreaTiles.source(r) ?: error("the area has no vector tiles")
                s.scanMs = scan.ms
                // T472: opened for ranged reads (its header now, its z11 tiles as routes reach them), not read whole.
                val opened = runCatching { AreaGraphFiles.open(s.file) }.getOrNull()
                val a = opened?.first
                if (a != null && isOf(a, r, scan)) {
                    s.archive = a
                    s.source = opened.second
                    s.loadMs = SystemClock.elapsedRealtime() - t0
                    s.status = "ready"
                    writeMark(s, BuildMark.BUILT) // T473: the next start knows it current without a scan
                    return
                }
                runCatching { opened?.second?.close() }
                s.rebuildReason = if (a == null) "unreadable" else "stale (the area's tiles changed)"
                staleAtLoad(s) // T559
            } else {
                s.rebuildReason = if (rebuild) "requested" else "missing"
            }
            // T473 (ADR 0071 rules 1 and 3): the build runs on screen or under a notified job, never without either.
            pauseFor(s)
            s.status = "measuring"
            s.log.start(s)
            val (z, ids) = deepest(r) ?: error("the area has no vector tiles")
            val pre = AreaTiles.prefixes(r)
            val readTile = { tz: Int, tx: Int, ty: Int -> AreaTiles.vectorTile(r, tz, tx, ty, pre) }
            // T473: the build's reads wait for the work gate ([Foreground.blockForWork]), not the scan's screen-only reader.
            val buildTile = { tz: Int, tx: Int, ty: Int -> pauseFor(s); AreaTiles.vectorTile(r, tz, tx, ty, pre) }
            val size = RoutingGraphBuilder.measureTiles(z, ids, read = readTile)
            s.size = size
            s.build = "one-pass"
            s.status = "waiting"
            val ask = size.estimateBytes
            // T465: a build that can never fit the heap is refused at once (the disc is its fallback).
            val never = RoutePlanner.guardMaxBytes == null && cannotFit(ask, Runtime.getRuntime().maxMemory())
            val admission = HeapGuard.buildTurn {
                HeapGuard.admitBuild("area graph ${r.name}", ask, force, RoutePlanner.guardMaxBytes, if (never) 0L else HeapGuard.BUILD_WAIT_MS)
            }
            s.guard = admission
            if (admission.refused) {
                refuse(s, never)
                if (never) writeMark(s, BuildMark.REFUSED) // T473: no start builds it again at this stamp
                Log.i(RoutePlanner.TAG, "area graph for ${r.name} refused (${size.tiles} tiles, estimate ${ask shr 20} MB): its routes use end discs")
                return
            }
            if (s.cancelled) throw Cancelled() // T559: said as cancelled, not left as waiting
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
                HeapGuard.buildTurn {
                    val builder = RoutingGraphBuilder(sampler, demKey(r)).withClock { SystemClock.elapsedRealtime() }
                    val g = builder.build(z, present, src.midLat, s.file.name, src.fingerprint, System.currentTimeMillis()) { tz, tx, ty -> buildTile(tz, tx, ty) }
                    AreaGraphFiles.write(s.file, GraphTileFile.encode(g))
                    s.nodes = g.nodeCount
                }
                // T472: the file read on demand, as a pack's graph is.
                val (a, source) = AreaGraphFiles.open(s.file)
                if (s.cancelled && !s.userCancelled) { source.close(); throw Cancelled() } // T559: a Cancel after the last piece comes too late
                s.archive = a
                s.source = source
                s.buildMs = SystemClock.elapsedRealtime() - t0
                s.status = "ready"
                writeMark(s, BuildMark.BUILT) // T473
                Log.i(RoutePlanner.TAG, "built ${s.file.name} (${s.build}): ${a.nodeCount} nodes, ${a.edgeCount} edges from ${present.size} tiles in ${s.buildMs} ms (heap peak ${w.peakBytes shr 20} MB)")
            } finally {
                w.close()
                s.peakHeapBytes = w.peakBytes
            }
        } catch (e: RoutePieces.Refused) {
            s.guard = e.admission
            s.refusedPartition = linkedMapOf("x" to e.square.x, "y" to e.square.y, "estimateBytes" to e.estimateBytes)
            refuse(s, e.never)
            writeMark(s, BuildMark.REFUSED) // T473 (the critic's objection 3): no start builds it again at this stamp
            Log.i(RoutePlanner.TAG, "routes for ${r.name}: ${e.message}; the pieces built are kept")
        } catch (e: Cancelled) {
            if (s.userCancelled) {
                // T473: the user's Cancel: the staging kept (resumed by its fingerprint), the area marked so no start restarts it.
                s.status = "cancelled"
                s.error = null
                writeMark(s, BuildMark.CANCELLED)
                Log.i(RoutePlanner.TAG, "area graph for ${r.name}: cancelled at ${s.done} of ${s.total} pieces; those built are kept")
            } else {
                s.status = "error"
                s.error = e.message
            }
        } catch (e: Exception) {
            val f = RoutePieces.failed(s.failure, e, s.seen, RoutePieces.seen(DystopoApp.instance))
            s.failure = f
            s.error = f.words
            s.status = "error"
            Log.w(RoutePlanner.TAG, "area graph for ${r.name} failed", e)
        } finally {
            s.answers.countDown()
            s.finished.countDown()
            // T559 (2): a route waits for the end, however it came; not when a newer state builds the area now
            val now = states[r.id]
            if (now == null || now === s) GraphBuilds.ended(r.id, GraphBuilds.endOf(statusOf(r.id)) ?: GraphBuilds.End.FAILED)
        }
    }

    /**
     * T559: the load found [s]'s file not current though its mark may have said it was (a change the stamp and [GRAPH_FORMAT] do not
     * see): the mark goes, so [owed] names the area, and the build-only work is asked, so the rebuild that follows runs under its
     * notification (on screen it gets it; ADR 0071 rule 1) and not unnotified in the app's process.
     */
    private fun staleAtLoad(s: AreaState) {
        runCatching {
            val f = markFile(s.file, s.record.id)
            if (f.isFile && BuildMark.parse(f.readText())?.word == BuildMark.BUILT) f.delete()
        }
        GraphBuilds.askUnlessWatched(s.record.id, "graph of ${s.record.name} not current at its load")
    }

    private fun refuse(s: AreaState, never: Boolean) {
        s.neverFits = never
        s.refusedAt = SystemClock.elapsedRealtime()
        s.status = "refused"
    }

    /** T578a: [r]'s graph file from before there were pieces, when it stands for the tiles held (of zoom [zoom]); else null. */
    private fun oldGraph(app: DystopoApp, r: Areas.Record, zoom: Int): OldGraph? = fileFor(app, r.id).let { f ->
        RoutePieces.old(f, stampOf(r)) {
            val scan = AreaTiles.source(r) ?: error("the area has no vector tiles")
            OldGraph.open(f, RoutePieces.own(app, zoom) { "area:${r.id}" in it.holders }) { a ->
                a.source.fingerprint == scan.source.fingerprint && a.source.demFingerprint == demKey(r) && a.tileZoom == GraphTiler.ZOOM
            }
        }
    }

    /** T578b: the areas' graphs from before there were pieces, each with what tells the area's own copy in a block. */
    fun olds(app: DystopoApp): List<Pair<OldGraph, (HeldPart) -> Boolean>> = Areas.all().filter { fileFor(app, it.id).isFile }.mapNotNull { r ->
        runCatching { squaresOf(r)?.takeIf { it.first >= PartitionedGraphBuild.ZOOM }?.let { (z, _) -> oldGraph(app, r, z) } }.getOrNull()?.let { g -> g to { p: HeldPart -> "area:${r.id}" in p.holders } }
    }

    /** T578a: those of the areas over block [s]. */
    fun oldGraphs(app: DystopoApp, s: Square): List<OldGraph> = Areas.all().filter { fileFor(app, it.id).isFile }.mapNotNull { r ->
        runCatching { squaresOf(r)?.takeIf { (z, squares) -> z >= PartitionedGraphBuild.ZOOM && s in squares }?.let { (z, _) -> oldGraph(app, r, z) } }.getOrNull()
    }.filter { it.has(s) }

    private fun wasBuilt(app: DystopoApp, s: AreaState): Boolean = readMark(app, s.record.id).let { it != null && it.word == BuildMark.BUILT && it.stamp == s.stamp && it.format == GRAPH_FORMAT }

    private fun look(app: DystopoApp, s: AreaState, squares: List<Square>, old: OldGraph?): PieceNet =
        RoutePieces.net(app, squares, old) { "area:${s.record.id}" in it.holders }

    /** T578a: what there is of the area's pieces, on [RoutePieces.looker]: routes have it at once, whoever builds meanwhile. Null: an area above z11, built whole. */
    private fun lookUp(app: DystopoApp, s: AreaState, rebuild: Boolean): RoutePieces.Looked? {
        val t0 = SystemClock.elapsedRealtime()
        s.seen = RoutePieces.seen(app) // before anything is read
        val (zoom, squares) = squaresOf(s.record) ?: error("the area has no vector tiles")
        if (zoom < PartitionedGraphBuild.ZOOM) return null
        s.total = squares.size
        val old = if (rebuild) null else oldGraph(app, s.record, zoom)
        val lacking = if (rebuild) squares else RoutePieces.lacking(app, squares)
        if (!rebuild) look(app, s, squares, old).takeIf { it.files.isNotEmpty() }?.let { s.net = it; s.answers.countDown() }
        return RoutePieces.Looked(zoom, squares, old, lacking, SystemClock.elapsedRealtime() - t0).also { s.lookMs = it.ms }
    }

    /**
     * T578a: brings the pieces of the area's blocks ([RoutePieces]) up to date: current ones were looked up ([lookUp]); the graph file
     * from before there were pieces answers since then and is taken over; the rest are built, under the screen or the notification.
     */
    private fun pieces(s: AreaState, looked: RoutePieces.Looked, rebuild: Boolean, force: Boolean) {
        val app = DystopoApp.instance
        val r = s.record
        s.status = "loading"
        s.build = "partitioned"
        val squares = looked.squares
        val t0 = SystemClock.elapsedRealtime()
        if (rebuild) squares.forEach { RoutePieces.store.remove(it) }
        val built = !rebuild && wasBuilt(app, s)
        val old = looked.old
        if (old == null && s.file.isFile) s.file.delete() // of other tiles, or older than version 8: nothing to take over
        AreaGraphFiles.discardStagings(s.file, null)
        fun look(): PieceNet = look(app, s, squares, old)
        val work = object : PieceRun.Work {
            override fun checkpoint() { pauseFor(s); if (s.cancelled) throw Cancelled() }
            override fun begin(q: Square) { RouteAsk.yieldTo { if (s.cancelled) throw Cancelled() }; checkpoint(); if (holdMs > 0) Thread.sleep(holdMs); checkpoint() } // T473: the test's hold (`POST /areas/fixture/graph-stale?holdMs=`)
            override fun admit(q: Square, size: Sizes) {
                s.sizes = s.sizes?.plus(size) ?: size
                s.size = s.sizes?.whole
                RoutePieces.admit(r.name, q, size, force)?.let { s.guard = it }
            }
            override fun turn(block: () -> Unit) = HeapGuard.buildTurn(block)
            override fun built(q: Square, piece: PartitionedGraphBuild.Piece?, ms: Long) { s.piecesBuilt.incrementAndGet(); RoutePieces.noteBuilt(q, ms) }
            override fun adopted(q: Square, ms: Long) { s.piecesAdopted.incrementAndGet(); RoutePieces.noteAdopted(ms) }
            override fun fetched(q: Square, ms: Long) { s.piecesFetched.incrementAndGet(); RoutePieces.noteFetched(q, ms) }
            override fun again(q: Square, why: java.io.IOException) = RoutePieces.noteAgain(r.name, q, why)
        }
        val run = RoutePieces.run(app, work)
        val lacking = squares.filter(run::lacks)
        val skip = if (rebuild) emptyMap() else RoutePieces.leftOut(app, r.name, squares, s.failure)
        var faults = emptyMap<Square, PieceRun.Fault>()
        s.done = squares.size - lacking.size
        s.resumedFrom = s.done
        if (old != null && skip.isEmpty() || lacking.any { it !in skip }) {
            s.rebuildReason = when { rebuild -> "requested"; old != null -> "a graph from before the pieces"; built || s.done > 0 -> "stale (the area's tiles changed)"; else -> "missing" }
            GraphBuilds.askUnlessWatched(r.id, "routes of ${r.name} not current at their load") // T559: built under its notification
            // T473 (ADR 0071 rules 1 and 3): the build runs on screen or under a notified job, never without either.
            pauseFor(s)
            s.log.start(s)
            s.status = "building"
            HeapGuard.watch("area-graph").use { w ->
                s.heapStartBytes = w.startBytes
                try {
                    faults = run.all(old, squares, skip.keys) { s.done++; s.log.partition(s, w.peakBytes) }
                } finally {
                    s.peakHeapBytes = w.peakBytes
                }
            }
            if (s.cancelled && !s.userCancelled) throw Cancelled() // T559: a Cancel after the last piece comes too late
            s.buildMs = SystemClock.elapsedRealtime() - t0
        } else {
            s.loadMs = SystemClock.elapsedRealtime() - t0
        }
        val net = look()
        val out = skip.filterKeys(run::lacks) + faults
        if (out.isNotEmpty()) {
            if (net.files.isNotEmpty()) s.net = net
            throw RoutePieces.Broken(out, faults.keys, squares.size)
        }
        s.done = squares.size
        s.nodes = net.nodes
        s.edges = net.edges
        s.net = net
        s.status = "ready"
        writeMark(s, BuildMark.BUILT)
        Log.i(RoutePlanner.TAG, "routes for ${r.name}: ${net.files.size} pieces, ${s.nodes} nodes; built ${s.piecesBuilt}, taken over ${s.piecesAdopted}, from the server ${s.piecesFetched}, in ${SystemClock.elapsedRealtime() - t0} ms (heap peak ${(s.peakHeapBytes ?: 0) shr 20} MB)")
    }

    // ---- T473 (ADR 0071; the owner, 2026-12-10): the build under the download's notification ----

    /**
     * T473: the small file beside an area's graph staging, `<id>-graph.mark` ([MARK_SUFFIX]): the area's [stamp] ([stampOf]) and
     * what happened at it, [BUILT] (the graph is current: the next start needs no scan), [CANCELLED] (the user's Cancel: no start
     * restarts it until a route asks or the row's Build) or [REFUSED] (the heap guard can never fit it, or refused a partition
     * mid-build: no start runs it again). A mark at another stamp says nothing ([graphNeeded]); a cancel or refusal holds while the
     * area's content is the same ([holds]). Derived data, not a record format.
     */
    data class BuildMark(val stamp: String, val word: String, val format: String? = null) {
        /** T559: the third line is the graph file's [format] ([GRAPH_FORMAT]); a mark written before T559 has none. */
        fun text(): String = "$stamp\n$word\n" + (format?.let { "$it\n" } ?: "")

        /**
         * Whether this mark keeps [r]'s build from running: a [CANCELLED] or [REFUSED] mark at [r]'s content ([contentOf]: its id,
         * versions and tiles), so an automatic refresh that only re-times or re-counts the area keeps the user's Cancel; new
         * versions or tiles clear it. Pure.
         */
        fun holds(r: Areas.Record): Boolean = (word == CANCELLED || word == REFUSED) && contentOf(stamp) == contentOf(stampOf(r))

        companion object {
            const val BUILT = "built"
            const val CANCELLED = "cancelled"
            const val REFUSED = "refused"

            /** Pure: the mark in [text] ([BuildMark.text]), null when it is not one. */
            fun parse(text: String): BuildMark? {
                val lines = text.split('\n').map { it.trim() }
                val word = lines.getOrNull(1) ?: return null
                return if (lines[0].isEmpty() || word !in setOf(BUILT, CANCELLED, REFUSED)) null else BuildMark(lines[0], word, lines.getOrNull(2)?.takeIf { it.isNotEmpty() })
            }
        }
    }

    /**
     * T559: the graph file's format as a [BuildMark.BUILT] mark records it: [GraphTileFile.VERSION] and the graph tiles' zoom
     * ([GraphTiler.ZOOM]), what [run]'s load checks besides the area's tiles. A [BuildMark.BUILT] mark of another format (or of
     * none, written before T559) says nothing ([graphNeeded]: `format`), so a version change (6 to 8 in T524 and T525, 9 in T596) makes every
     * held area's graph owed at the next opening and it is built under the notification; before T559 the mark kept it current, the
     * opening asked nothing, and the first route rebuilt it in the app's process with no notification, paused at Home.
     */
    val GRAPH_FORMAT: String = "pieces-dysg${GraphTileFile.VERSION}-z${GraphTiler.ZOOM}" // T578a: "pieces": a graph from before them is taken over under the notification

    const val MARK_SUFFIX = "-graph.mark"

    /** T473, pure: a [stampOf] stamp without its bytes and download time (`<id>|<versions>|<tiles>`): what a [BuildMark] that holds compares. */
    fun contentOf(stamp: String): String = stamp.substringBeforeLast(':').substringBeforeLast(':')

    /** T473: what is on storage for one area's graph: whether there is any (T578a: a piece of one of its blocks, or its file), and its mark ([BuildMark]) if any. */
    data class GraphFiles(val graph: Boolean, val mark: BuildMark?)

    /** T473: an area whose graph is owed, and why: `missing` (no file) or `stale` (no mark at the area's stamp says it current). */
    data class Owed(val id: String, val why: String)

    /**
     * T473, pure (`GraphNeededTest`): of [records] (the areas kept as tiles), those whose graph is owed, in order: the file
     * absent (`missing`), or no [BuildMark.BUILT] at the area's stamp ([stampOf]; `stale`). None for an area marked
     * [BuildMark.CANCELLED] or [BuildMark.REFUSED] at its content ([BuildMark.holds]: the stamp less its bytes and time, so an
     * automatic refresh that changes neither versions nor tiles keeps it); any other mark at another stamp is as none.
     * T559: a [BuildMark.BUILT] mark at the stamp but of another graph [format] than this app's ([GRAPH_FORMAT]) is owed as `format`.
     * T573b: none for an area that is not finished: its pieces are built as a route uses them ([select]), and it is owed once, when it is.
     */
    fun graphNeeded(records: List<Areas.Record>, files: Map<String, GraphFiles>, format: String = GRAPH_FORMAT): List<Owed> = records.filter(AreaTiles::keptAsTiles).mapNotNull { r ->
        val f = files[r.id] ?: GraphFiles(false, null)
        val mark = f.mark?.takeIf { it.stamp == stampOf(r) }
        when {
            f.mark?.holds(r) == true -> null
            !f.graph -> Owed(r.id, "missing")
            mark?.word != BuildMark.BUILT -> Owed(r.id, "stale")
            mark.format != format -> Owed(r.id, "format") // T559
            else -> null
        }
    }

    /** T578a: whether anything of [r]'s graph is on storage: its file, or a piece of one of its blocks. */
    private fun kept(app: DystopoApp, r: Areas.Record): Boolean =
        fileFor(app, r.id).isFile || runCatching { squaresOf(r)?.second?.any { RoutePieces.store.has(it) } == true }.getOrDefault(false)

    /** T578a: whether [r]'s graph is on storage and current as far as its mark says (none: a graph from before the marks). */
    fun current(app: DystopoApp, r: Areas.Record): Boolean {
        val m = readMark(app, r.id)
        return if (m == null) fileFor(app, r.id).isFile else m.word == BuildMark.BUILT && m.stamp == stampOf(r) && kept(app, r)
    }

    private fun markFile(graphFile: File, id: String): File = File(graphFile.absoluteFile.parentFile, id + MARK_SUFFIX)

    /** T473: [id]'s mark on storage, null without a readable one. */
    fun readMark(app: DystopoApp, id: String): BuildMark? = runCatching { markFile(fileFor(app, id), id).takeIf { it.isFile }?.readText()?.let { BuildMark.parse(it) } }.getOrNull()

    private fun writeMark(s: AreaState, word: String) {
        runCatching {
            val f = markFile(s.file, s.record.id)
            val m = BuildMark(s.stamp, word, GRAPH_FORMAT) // T559: the format too
            if (!f.isFile || BuildMark.parse(f.readText()) != m) {
                f.parentFile?.mkdirs()
                f.writeText(m.text())
            }
        }.onFailure { Log.w(RoutePlanner.TAG, "the build mark of ${s.record.name}", it) }
        if (word == BuildMark.BUILT && Areas.get(s.record.id)?.let { stampOf(it) != s.stamp } == true) counted("${s.record.name} was counted while its routes were made") // T617
    }

    // T617
    /** The areas' graphs whose marks a mere count of the area may have left behind. */
    internal val marks: MarkLook by lazy {
        val app = DystopoApp.instance
        MarkLook(
            { runCatching { AreaTiles.finished() }.getOrDefault(emptyList()) }, { readMark(app, it) }, { steadily(app) { isCurrent(app, it) } },
            { id, was, now -> runCatching { if (readMark(app, id) == was) markFile(fileFor(app, id), id).writeText(now.text()) }.onFailure { Log.w(RoutePlanner.TAG, "the build mark of $id", it) } },
            { states[it]?.busy == true }, RoutePieces.looker, GRAPH_FORMAT,
        )
    }

    /** [look], again where it says no, or fails, and the maps were opened anew or changed under it. */
    private fun steadily(app: DystopoApp, look: () -> Boolean): Boolean {
        repeat(MARK_LOOKS) {
            val seen = RoutePieces.seen(app)
            if (runCatching(look).getOrDefault(false)) return true
            if (RoutePieces.seen(app) == seen) return false
        }
        return false
    }

    private const val MARK_LOOKS = 3

    /** Whether [r]'s graph on storage is of the tiles held now, as [run] finds it. Reads files; builds nothing. */
    private fun isCurrent(app: DystopoApp, r: Areas.Record): Boolean {
        val (zoom, squares) = squaresOf(r) ?: return false
        if (zoom >= PartitionedGraphBuild.ZOOM) return kept(app, r) && RoutePieces.lacking(app, squares).isEmpty()
        val scan = AreaTiles.source(r) ?: return false
        val (a, source) = runCatching { AreaGraphFiles.open(fileFor(app, r.id)) }.getOrNull() ?: return false
        return source.use { isOf(a, r, scan) }
    }

    private fun isOf(a: GraphTileArchive, r: Areas.Record, scan: AreaTiles.Scan): Boolean =
        a.source.fingerprint == scan.source.fingerprint && a.source.demFingerprint == demKey(r) && a.tileZoom == GraphTiler.ZOOM

    /** An area's size was counted anew ([why]): graphs that are current get their marks ([MarkLook]); for one that is not the notified build is asked, on the screen. */
    fun counted(why: String) {
        runCatching {
            marks.run { stale -> if (stale && io.github.jasondorjeshort.dystopo.app.Foreground.started) runCatching { io.github.jasondorjeshort.dystopo.app.areas.DownloadWorker.askBuild(why) } }
        }.onFailure { Log.w(RoutePlanner.TAG, "the routes after a count ($why)", it) }
    }
    // end T617

    /** T473: [r]'s cancel mark goes (a route asks for its graph, or the row's Build): the build is owed again. */
    fun clearCancel(app: DystopoApp, r: Areas.Record) {
        val m = readMark(app, r.id) ?: return
        if (m.word == BuildMark.CANCELLED) runCatching { markFile(fileFor(app, r.id), r.id).delete() }
    }

    /**
     * T473: the areas whose graph is owed now ([graphNeeded] over [AreaTiles.finished] and their files): with a state this process
     * already ended at the area's stamp (an error, a refusal the guard may lift later) left out, so no stage runs it twice; a
     * state still busy is owed (the stage adopts it).
     */
    fun owed(app: DystopoApp): List<Pair<Areas.Record, String>> {
        val records = runCatching { AreaTiles.finished() }.getOrDefault(emptyList()) // T573b: an unfinished one is never owed
        val files = records.associate { r -> r.id to GraphFiles(kept(app, r), readMark(app, r.id)) }
        val byId = records.associateBy { it.id }
        // T578a: and an area whose mark stands while blocks of it are brought up to date for another copy's tiles
        val needed = graphNeeded(records, files)
        val changed = records.filter { r -> needed.none { it.id == r.id } && states[r.id]?.let { it.stamp == stampOf(r) && it.busy && it.rebuildReason != null } == true }.map { Owed(it.id, "changed") }
        return (needed + changed).mapNotNull { o ->
            val r = byId.getValue(o.id)
            val s = states[r.id]?.takeIf { it.stamp == stampOf(r) }
            if (s != null && !s.busy && s.status != "cancelled") null else r to o.why
        }
    }

    /** T473: whether [id]'s graph is owed now ([owed]). */
    fun owes(app: DystopoApp, id: String): Boolean = owed(app).any { it.first.id == id }

    /**
     * T473: the user's Cancel of [id]'s build (the notification's): it stops before its next partition, its staging kept, and the
     * area is marked [BuildMark.CANCELLED] (also when no build runs now, at the record's stamp). True when a build was running.
     */
    fun cancelBuild(app: DystopoApp, id: String): Boolean {
        val s = states[id]
        if (s != null && s.busy) {
            s.userCancelled = true
            s.cancelled = true
            if (s.status == "queued") { s.status = "cancelled"; writeMark(s, BuildMark.CANCELLED) }
            return true
        }
        val r = Areas.get(id) ?: return false
        runCatching { markFile(fileFor(app, id), id).apply { parentFile?.mkdirs() }.writeText(BuildMark(stampOf(r), BuildMark.CANCELLED).text()) }
        return false
    }

    /** T473: [r]'s state now (this process), or null. */
    fun stateOf(r: Areas.Record): AreaState? = states[r.id]?.takeIf { it.stamp == stampOf(r) }

    /** T473 (debug builds, `POST /areas/fixture/graph-stale?holdMs=`): a hold before each partition, so a test sees a build under way. */
    @Volatile var holdMs = 0L

    /** T473: the build a route waits for now ([select]'s wait), for the card's line; null when none. */
    @Volatile var waiting: AreaState? = null
        private set

    /** T559: [areaId]'s build state now, null without one ([GraphBuilds.endNow]). */
    fun statusOf(areaId: String): String? = states[areaId]?.let { GraphBuilds.ending(it.status, it.failure, it.net) }

    /**
     * T473 (ADR 0071 rules 1 and 3): the build goes on only on screen or under a notified job ([Foreground.blockForWork], never
     * [Foreground.block]); otherwise it waits here, at a partition or a tile read, as `paused`, and goes on when either returns.
     */
    private fun pauseFor(s: AreaState) {
        if (io.github.jasondorjeshort.dystopo.app.Foreground.workAllowed) return
        val was = s.status
        s.status = "paused"
        val t0 = SystemClock.elapsedRealtime()
        Log.i(RoutePlanner.TAG, "routes for ${s.record.name}: paused at ${s.done} of ${s.total} partitions (${io.github.jasondorjeshort.dystopo.app.Foreground.workWhy()})")
        io.github.jasondorjeshort.dystopo.app.Foreground.blockForWork()
        if (s.status == "paused") s.status = was
        Log.i(RoutePlanner.TAG, "routes for ${s.record.name}: going on after ${(SystemClock.elapsedRealtime() - t0) / 1000} s (${io.github.jasondorjeshort.dystopo.app.Foreground.workWhy()})")
    }

    /**
     * T473 (item 7): the build's progress in the log, so a release build's logcat tells how far it is: a start line, then a line
     * each time the partitions built pass another 5 % ([stepOf]) with the time since the start and the heap's peak.
     */
    class BuildLog {
        @Volatile private var t0 = 0L
        @Volatile private var lastStep = -1

        fun start(s: AreaState) {
            t0 = SystemClock.elapsedRealtime()
            lastStep = -1
            GraphBuilds.last = s
            Log.i(RoutePlanner.TAG, "routes for ${s.record.name}: build started (${s.rebuildReason}; heap ${HeapGuard.Heap.now().usedBytes shr 20} MB used)")
        }

        fun partition(s: AreaState, peakBytes: Long) {
            val step = stepOf(s.done, s.total)
            if (step <= lastStep) return
            lastStep = step
            Log.i(RoutePlanner.TAG, "routes for ${s.record.name}: ${s.done} of ${s.total} partitions (${step * 5} %), ${(SystemClock.elapsedRealtime() - t0) / 100 / 10.0} s, heap peak ${peakBytes shr 20} MB")
        }
    }

    /** T473, pure: the 5 % steps [done] of [total] has reached (0 to 20; 0 with no total). */
    fun stepOf(done: Int, total: Int): Int = if (total <= 0) 0 else (done.toLong() * 20 / total).toInt().coerceIn(0, 20)

    /** T473: the word `GET /route/status` `build.state` gives [s]'s status: running, paused, done, cancelled, refused or error. */
    fun buildWord(s: GraphBuild): String = when (s.status) {
        "ready" -> "done"
        "paused", "cancelled", "refused", "error" -> s.status
        else -> "running"
    }

    /** T473: `GET /route/status` `build`: the last build this process (`{area, name, done, of, state}`), the areas owed and marked. */
    fun buildJson(app: DystopoApp): Map<String, Any?> {
        val s = GraphBuilds.last
        val records = runCatching { AreaTiles.tiled() }.getOrDefault(emptyList())
        val marks = records.mapNotNull { r -> readMark(app, r.id)?.let { m -> linkedMapOf("area" to r.id, "name" to r.name, "mark" to m.word, "current" to (m.stamp == stampOf(r) || m.holds(r))) } } + RoutePlanner.marksJson(app) // T559: the packs' too
        val base: Map<String, Any?> = if (s != null) linkedMapOf("area" to s.buildId, "name" to s.buildName, "done" to s.done, "of" to s.total, "state" to buildWord(s))
        else marks.firstOrNull { it["current"] == true && it["mark"] != BuildMark.BUILT }?.let { linkedMapOf("area" to it["area"], "name" to it["name"], "done" to null, "of" to null, "state" to it["mark"]) }
            ?: linkedMapOf("area" to null, "state" to null)
        return base + linkedMapOf("owed" to GraphBuilds.owed(app).map { o -> linkedMapOf("area" to o.id, "name" to o.name, "why" to o.why) }, "marks" to marks)
    }
    /**
     * T473: the rows' builds ([io.github.jasondorjeshort.dystopo.app.areas.OfflineMapList.RouteBuild]) of [records]: a build running
     * or paused this process, or one cancelled (this process, or by its mark at the area's stamp).
     */
    fun rowBuilds(app: DystopoApp, records: List<Areas.Record>): Map<String, io.github.jasondorjeshort.dystopo.app.areas.OfflineMapList.RouteBuild> {
        val out = HashMap<String, io.github.jasondorjeshort.dystopo.app.areas.OfflineMapList.RouteBuild>()
        for (r in records) {
            if (r.pack != null || r.opaque != null) continue
            val s = stateOf(r)
            val word = when {
                s != null && s.busy && s.status != "loading" -> if (s.status == "paused") "paused" else "running"
                s != null && s.status == "cancelled" -> "cancelled"
                s == null || !s.busy -> readMark(app, r.id)?.takeIf { it.word == BuildMark.CANCELLED && it.holds(r) }?.let { "cancelled" }
                else -> null
            } ?: continue
            out[r.id] = io.github.jasondorjeshort.dystopo.app.areas.OfflineMapList.RouteBuild(word, s?.done ?: 0, s?.total ?: 0)
        }
        return out
    }

    /**
     * T473 (`POST /areas/fixture/graph-stale`): [id]'s graph dropped as if never built: its state closed, its file, staging and
     * mark deleted. Returns the files deleted.
     */
    fun dropGraph(app: DystopoApp, id: String): Int {
        synchronized(states) { states.remove(id)?.let { close(it) } }
        if (GraphBuilds.last?.buildId == id) GraphBuilds.last = null
        val dir = File(app.filesDir, Areas.DIR)
        val pieces = Areas.get(id)?.let { r -> squaresOf(r)?.second?.count { RoutePieces.store.remove(it) } } ?: 0 // T578a: shared with a map over the same blocks, which builds them again
        return pieces + dir.listFiles { f -> f.name == id + SUFFIX || f.name == "$id$SUFFIX.tmp" || f.name == id + MARK_SUFFIX || AreaGraphFiles.stagingArea(f) == id }.orEmpty().count { it.delete() }
    }
    // end T473 (more in select, run and pieces)

    /** T578a (debug, `POST /areas/fixture/old-graph?id=`): [r]'s graph as the last release left it: one file of version 8, its mark, no piece. */
    fun oldGraph(app: DystopoApp, r: Areas.Record): Long {
        val scan = AreaTiles.source(r) ?: error("the area has no vector tiles")
        val z = deepest(r)!!.first
        val pre = AreaTiles.prefixes(r)
        val sampler = runCatching { io.github.jasondorjeshort.dystopo.app.trips.Trips.demSampler() }.getOrNull()
        val file = fileFor(app, r.id)
        val g = RoutingGraphBuilder(sampler, demKey(r)).build(z, scan.source.tileIds(z), scan.source.midLat, file.name, scan.source.fingerprint, System.currentTimeMillis()) { tz, tx, ty -> AreaTiles.vectorTile(r, tz, tx, ty, pre) }
        dropGraph(app, r.id)
        AreaGraphFiles.write(file, RoutePieces.oldFile(g))
        markFile(file, r.id).writeText(BuildMark(stampOf(r), BuildMark.BUILT, RoutePieces.OLD_FORMAT).text())
        return file.length()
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
        val z = deepestZoom(r) ?: return emptyList()
        val item = AreaTiles.vectorItem(r, all = true) ?: return emptyList()
        val up = z - PartitionedGraphBuild.ZOOM
        val whole = { x: Int, y: Int -> AreaTiles.keptAsTiles(r) || up >= 0 && AreaTiles.holds(r, Square(x shr up, y shr up)) == true } // T620: of the blocks the disc reaches
        val set = item.tiles[z] ?: return emptyList()
        val pre = AreaTiles.prefixes(r)
        val memo = HashMap<Long, EndDiscs.TileStats>()
        fun stats(id: Long): EndDiscs.TileStats = memo.getOrPut(id) { val t = TileIds.toZxy(id); EndDiscs.TileStats.of(AreaTiles.vectorTile(r, t.z, t.x, t.y, pre)) }
        val held = { x: Int, y: Int -> set.contains(x, y) && whole(x, y) && AreaTiles.present(z, x, y, pre) }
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

    /**
     * What one end of a route used: its [layer] (`pack`, `area`, `disc` or `none`), the area, and the disc when one. T472: [why]
     * a disc end is on a disc (`refused`, `building`: the area's graph still building past the plan's wait, `unbuilt`, `error`,
     * `search-limit`: the search on the area's graph passed its limit and a drive joins on B).
     */
    class End(
        val lat: Double, val lon: Double, val layer: String, val area: Areas.Record? = null, val disc: Disc? = null, val areaState: AreaState? = null,
        val why: String? = null,
        /** The one graph an area read above z11 routes on, as it was when the route asked; T578b: null for one that routes on pieces ([PieceFinder]). */
        val archive: GraphTileArchive? = null,
    ) {
        fun json(): Map<String, Any?> = linkedMapOf(
            "lat" to lat, "lon" to lon, "layer" to layer, "area" to area?.id, "areaName" to area?.name, "discBecause" to why,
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
        /** T472: an end is on a disc only because its area's graph was still building past the plan's wait. */
        val building: Boolean get() = ends.any { it.layer == "disc" && it.why == "building" }
        /** T578b: an end is on a disc for want of a piece nobody builds ([endLayer]). */
        val unbuilt: Boolean get() = ends.any { it.layer == "disc" && it.why == "unbuilt" }
        /** The route's outcome where this layer explains it (`discs-apart`), for `GET /route/status`; null otherwise. */
        @Volatile var outcome: String? = null
        fun json(): Map<String, Any?> = linkedMapOf("ends" to ends.map { it.json() }, "graphs" to archives.size, "discsApart" to discsApart, "building" to building, "outcome" to outcome, "ms" to ms)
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

    /**
     * The last selection made ([select]), for `GET /route/status` only: any later one overwrites it (the avoided-road check, a
     * track's fit), so a route reads its own ([RoutePlanner.Planned.selection], T559).
     */
    @Volatile var last: Selection? = null
        private set

    /** Thrown when an end's area graph is still being built past the wait (T472: no longer: the end takes a disc meanwhile). */
    class Building(val state: AreaState) : Exception("the area's route network is still being built")

    /**
     * T472, pure (`AreaGraphStagingTest`): the layer an end in an area takes from its graph's state after the plan's wait:
     * `area` when its graph is open ([ready]); else `disc`, with why: `refused`, `error`, or `building` (still loading,
     * measuring, waiting or building past the wait, or killed mid-build: its build goes on, and the next route takes it).
     * T578b: `unbuilt` where the area's build is over and the end's block has no piece all the same (cancelled, its tiles
     * unreadable, refused): nothing goes on there that a route could wait for.
     */
    fun endLayer(ready: Boolean, status: String): Pair<String, String?> = when {
        ready -> "area" to null
        status == "refused" -> "disc" to "refused"
        status == "error" -> "disc" to "error"
        status == "ready" -> "disc" to "unbuilt"
        else -> "disc" to "building"
    }

    /**
     * T432, the precedence at each of [ends]: inside a pack's box ([inPack]) the pack's graph; else in an area kept as tiles
     * its A (waiting up to [waitMs] for it to load or build), or, where A is refused, a disc. Off the routing worker; blocks.
     * T472: an end whose A is still building past the wait takes a disc too ([endLayer]), instead of failing the route.
     * T578b: an area read at z11 or deeper answers at an end where the end's block has a piece ([has]), whose ever it is; the rest of
     * the area is brought up to date meanwhile and not waited for.
     */
    fun select(app: DystopoApp, ends: List<Pair<Double, Double>>, waitMs: Long, asks: Boolean = true, has: (Double, Double) -> Boolean, inPack: (Double, Double) -> Boolean): Selection {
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
            // T473: a route asks the build under the notification (its cancel mark goes): the build-only work watches it
            // T559: a re-plan the app makes itself ([asks] false) leaves a build the user cancelled alone
            val pieces = !AreaTiles.keptAsTiles(r) || blocksOf(r.id).isNotEmpty() // an unfinished one is here by the end's own block, whole ([areaAt])
            val here = pieces && has(la, lo)
            if (!AreaTiles.keptAsTiles(r)) { // T573b: what the route lacks there it has asked for itself ([RouteAsk]); the rest waits for the area's end
                if (here) out += End(la, lo, "area", r)
                else { out += End(la, lo, "disc", r, why = "unbuilt"); needDisc.getOrPut(r.id) { ArrayList() } += i }
                continue
            }
            if (!asks && readMark(app, r.id)?.let { it.word == BuildMark.CANCELLED && it.holds(r) } == true) {
                if (here) { out += End(la, lo, "area", r, areaState = stateOf(r)); continue }
                out += End(la, lo, "disc", r, why = "cancelled"); needDisc.getOrPut(r.id) { ArrayList() } += i
                continue
            }
            clearCancel(app, r)
            val s = ensure(app, r)
            if (s.busy) runCatching { io.github.jasondorjeshort.dystopo.app.areas.DownloadWorker.askBuild("route") }
            val left = deadline - SystemClock.elapsedRealtime()
            if (!pieces && s.busy && !s.routable && left > 0) {
                waiting = s // T473: the card's "Building routes for <area>: N of M"
                try { s.await(left) } finally { if (waiting === s) waiting = null }
            }
            val file = s.archive
            val (layer, why) = endLayer(if (pieces) here else file != null, s.status)
            if (layer == "area") out += End(la, lo, "area", r, areaState = s, archive = file)
            else { out += End(la, lo, "disc", r, areaState = s, why = why); needDisc.getOrPut(r.id) { ArrayList() } += i }
        }
        val t1 = SystemClock.elapsedRealtime()
        val built = ArrayList<GraphTileArchive>()
        for (s in out.mapNotNull { it.archive }.distinct()) built += s
        for ((id, idx) in needDisc) {
            val ds = discsFor(records.getValue(id), idx.map { ends[it] })
            if (ds.isEmpty()) continue
            for (i in idx) {
                val e = out[i]
                out[i] = End(e.lat, e.lon, "disc", e.area, ds.firstOrNull { it.covers(id, e.lat, e.lon) } ?: ds.first(), e.areaState, e.why)
            }
            for (d in ds) if (d.archive !in built) built += d.archive
        }
        val t2 = SystemClock.elapsedRealtime()
        return Selection(out, built, linkedMapOf("areas" to t1 - t0, "discs" to t2 - t1, "total" to t2 - t0)).also { last = it }
    }

    /**
     * T472 (item 5): a drive whose search on an area's graph passed its settle limit falls back to discs around [ends] joined
     * on B ([LongRoutes.SameArea]): the ends in [r]'s area as discs ([discsFor]; [DiscRefused] when one does not fit), as
     * before T472 for an area too large for the heap.
     */
    fun fallbackEnds(r: Areas.Record, ends: List<Pair<Double, Double>>): List<End> {
        val ds = discsFor(r, ends)
        if (ds.isEmpty()) return emptyList()
        return ends.map { (la, lo) -> End(la, lo, "disc", r, ds.firstOrNull { it.covers(r.id, la, lo) } ?: ds.first(), states[r.id], "search-limit") }
    }

    /** T472: the area [ends] lie in (both, the same one), for [fallbackEnds]; null otherwise. */
    fun sameArea(app: DystopoApp, ends: List<Pair<Double, Double>>): Areas.Record? {
        val rs = ends.map { (la, lo) -> areaAt(app, la, lo) ?: return null }
        return rs.first().takeIf { f -> rs.all { it.id == f.id } }
    }

    // ---- T472 (item 5): the settle limit of a route on an area's graph ----

    /**
     * The settles a search on an area's graph may take before it falls back ([LongRoutes.SameArea]), against the phone's
     * [RoutePlanner.MAX_SETTLED] for packs. T472 measured, on T456's 3 degree box built on the 576 MB emulator: Sea-Tac to
     * Paradise by bike 385,043 junctions settled, by car 70,104 (183,629 states, the drive overlay on); T456 counted 776,023 for
     * a 100 km drive in the same box without the overlay. The most of these times [SETTLE_MARGIN], rounded up.
     */
    const val AREA_MAX_SETTLED = 1_200_000

    /** The margin over the most settles measured (T472). */
    const val SETTLE_MARGIN = 1.5

    /**
     * Heap a search takes per junction settled, for the guard's hold on [AREA_MAX_SETTLED]: T472 measured the search's own
     * bytes (`memory.searchBytes`) at 149 a junction for the drive (10.4 MB for 70,104, its 2.5 states a junction) and 60 for
     * the bike route (22.9 MB for 385,043); the drive's, the larger, rounded up. At the limit a search holds about 180 MB.
     */
    const val SEARCH_BYTES_PER_SETTLE = 150L

    /**
     * T472, pure (`AreaGraphStagingTest`): the settle limit of a route on an area's graph with [spareBytes] free in the heap (the
     * guard's limit: `POST /route/guard?maxBytes=`, else the heap free now): [AREA_MAX_SETTLED], held under the heap guard to
     * what [spareBytes] holds at [SEARCH_BYTES_PER_SETTLE] a settle, never below [RoutePlanner.MAX_SETTLED] (a pack's).
     */
    fun areaMaxSettled(spareBytes: Long): Int =
        (spareBytes / SEARCH_BYTES_PER_SETTLE).coerceIn(RoutePlanner.MAX_SETTLED.toLong(), AREA_MAX_SETTLED.toLong()).toInt()

    /** The settle limit now ([areaMaxSettled] of the guard's limit). */
    fun areaMaxSettledNow(): Int = areaMaxSettled(limitNow())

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
     * a known state first; else its tiles at the deepest zoom times [TYPICAL_VERTICES_PER_TILE] against half the heap. T472: an
     * area read at z11 or deeper builds by partitions, whose size is one z11 tile's whatever the area's, so only a refusal
     * (the densest partition over the heap) puts it on discs; a building or ready graph routes the whole area in full detail.
     */
    fun nearEndsOnly(r: Areas.Record): Boolean {
        if (AreaTiles.isUnfinished(r)) return false // T620: it has a block whole at z11 or deeper, or none: see [nearEndsBySize]
        states[r.id]?.takeIf { it.stamp == stampOf(r) }?.let { s ->
            if (s.status == "refused") return true
            if (s.routable || s.busy) return false
        }
        val (z, tiles) = runCatching { AreaTiles.vectorItem(r)?.tiles?.let { t -> minOf(t.keys.max(), RoutingGraphBuilder.MAX_ZOOM).let { z -> z to t[z]?.size } } }.getOrNull() ?: return false
        return nearEndsBySize(z, (tiles ?: return false).toLong(), Runtime.getRuntime().maxMemory())
    }

    /** T472, pure (`AreaGraphStagingTest`): before any measure, an area of [tiles] at zoom [z]: by partitions from z11 (never on discs by size), else [likelyTooLarge]. */
    fun nearEndsBySize(z: Int, tiles: Long, heapMaxBytes: Long): Boolean = z < PartitionedGraphBuild.ZOOM && likelyTooLarge(tiles, heapMaxBytes)

    /** Pure, tested: an area of [tiles] at its deepest zoom likely too large for one graph on a heap of [heapMaxBytes]. */
    fun likelyTooLarge(tiles: Long, heapMaxBytes: Long): Boolean =
        RoutingGraphBuilder.estimatePeakBytes(tiles * TYPICAL_VERTICES_PER_TILE) > heapMaxBytes / 2

    /**
     * Routable vertices of an average z14 tile, for [nearEndsOnly] before any measure: the `rainier-park` area held about 106
     * (42,169 over 396 tiles, T432); an Alpine 2 x 2 degree box about 860; this sits between.
     */
    const val TYPICAL_VERTICES_PER_TILE = 400L

    /** Deletes `<id>-graph.idx` files beside the manifests whose area is gone (T472: and their stagings, `<id>-graph.<key>.staging`). */
    fun sweepOrphans(app: DystopoApp) {
        runCatching {
            val keep = Areas.all().map { it.id }.toSet()
            File(app.filesDir, Areas.DIR).listFiles { f -> f.name.endsWith(SUFFIX) || f.name.endsWith("$SUFFIX.tmp") || f.name.endsWith(MARK_SUFFIX) || AreaGraphFiles.stagingArea(f) != null }.orEmpty().forEach { f ->
                val id = AreaGraphFiles.stagingArea(f) ?: f.name.removeSuffix(".tmp").removeSuffix(SUFFIX).removeSuffix(MARK_SUFFIX) // T473: marks too
                if (id !in keep) { f.delete(); states.remove(id)?.let { close(it) } }
            }
        }
        RoutePieces.sweep(app) // T578a
    }

    /** `GET /route/status`: every area's graph state used this session, the discs kept, the last selection. */
    fun json(): Map<String, Any?> = linkedMapOf(
        "areas" to states.values.map { it.json() },
        "discs" to synchronized(discs) { discs.map { it.json() } },
        "last" to last?.json(),
        "discRule" to linkedMapOf("startM" to EndDiscs.START_M, "minM" to EndDiscs.MIN_M, "maxM" to EndDiscs.MAX_M, "keep" to EndDiscs.KEEP),
        "replan" to GraphBuilds.replanJson(), // T559 (2)
    )

    /** Whether a point lies in an area's box, for the server fallback: an end in an area never goes to the server. T573b: of an unfinished one, in a block it has whole; T620: that block alone is looked at. */
    fun covers(lat: Double, lon: Double): Boolean = runCatching {
        AreaTiles.tiled().any { r -> r.area.bounds.let { b -> lon in b.minLon..b.maxLon && lat in b.minLat..b.maxLat } && AreaTiles.holds(r, RouteBlocks.at(lat, lon)) == true }
    }.getOrDefault(false)

    /** Drops every area graph and disc (`POST /route/build?areas=1` rebuilds on the next use). */
    /** Drops every area graph and disc held in memory; with [app], deletes the area graphs' files too, so the next route
     *  measures and builds again under the heap guard's limit (a debug cap then forces discs). Returns the files deleted. */
    fun forgetAll(app: DystopoApp? = null): Int {
        synchronized(states) { states.values.forEach { close(it) }; states.clear() }
        GraphBuilds.last = null // T473
        synchronized(discs) { discs.forEach { RoutePlanner.tileCache.forget(it.archive) }; discs.clear() }
        if (app == null) return 0
        val pieces = runCatching { AreaTiles.areas().sumOf { r -> squaresOf(r)?.second?.count { RoutePieces.store.remove(it) } ?: 0 } }.getOrDefault(0) // T578a
        return pieces + File(app.filesDir, Areas.DIR).listFiles { f -> f.name.endsWith(SUFFIX) || f.name.endsWith(MARK_SUFFIX) || AreaGraphFiles.stagingArea(f) != null }.orEmpty().count { it.delete() } // T472: stagings too; T473: marks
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
         * The z7 tiles the phone's areas hold now ([io.github.jasondorjeshort.dystopo.app.areas.RoadsRows.feeds]): each tile present under its record's keys, the first record that holds it.
         */
        fun held(): Held {
            val read = HashMap<Long, Pair<Areas.Record, List<String>>>()
            val versions = ArrayList<String>()
            val recs = Areas.all().filter(io.github.jasondorjeshort.dystopo.app.areas.RoadsRows::feeds)
            for (r in recs) {
                val set = AreaTiles.vectorItem(r, all = true)?.tiles?.get(RoadsLayer.ZOOM) ?: continue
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
                        runCatching { ReplaceFile.replace(tmp, s.file) }.onFailure { Log.w(RoutePlanner.TAG, "the roads graph could not be saved", it) } // T593: this process routes on it all the same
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
     * deepest zoom, as the tour holds an area) or the end's disc (its tiles); null for a pack's end or none, and T578b: for an
     * area that routes on pieces ([LongRoutes.pieceMap]).
     */
    fun endMap(e: End): LongRoutes.EndMap? {
        val r = e.area ?: return null
        val b = r.area.bounds
        val box = doubleArrayOf(b.minLon, b.minLat, b.maxLon, b.maxLat)
        return when (e.layer) {
            "area" -> {
                val a = e.archive ?: return null
                LongRoutes.EndMap("area:${r.id}", box) { deepest(r)?.let { (z, ids) -> LongRoutes.detail(r.name, a, z, ids) } }
            }
            "disc" -> {
                val d = e.disc ?: return null
                val z = deepestZoom(r) ?: return null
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
