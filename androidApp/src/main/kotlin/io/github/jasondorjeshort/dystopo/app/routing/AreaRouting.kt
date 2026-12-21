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
import io.github.jasondorjeshort.dystopo.pmtiles.TileIds
import io.github.jasondorjeshort.dystopo.routing.EndDiscs
import io.github.jasondorjeshort.dystopo.routing.GraphBuildSize
import io.github.jasondorjeshort.dystopo.routing.GraphTileArchive
import io.github.jasondorjeshort.dystopo.routing.GraphTileFile
import io.github.jasondorjeshort.dystopo.routing.GraphSource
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
 *   ([AreaTiles.source], the tiles present) by [RoutingGraphBuilder], kept beside its manifest as `files/areas/<id>-graph.idx`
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
 * - **T472: by partitions, read on demand.** An area read at z11 or deeper (every area at Full, Medium or Less detail) builds A
 *   one z11 partition at a time ([PartitionedGraphBuild] through [AreaGraphFiles.build]): each partition's size is measured
 *   from a sample of its tiles ([AreaGraphFiles.measure]) and the heap guard admits the densest partition's estimate
 *   (`peakPartitionBytes`; [cannotFit] and `neverFits` apply to it), not the whole area's (`guard.size`, one pass's, kept
 *   for comparison); each partition is built in a build turn of its own, asked of the guard again only when the heap free
 *   has fallen under its estimate (refused: the build stops, its staging kept). Partitions are staged in
 *   `<id>-graph.<key>.staging` ([AreaGraphStaging], keyed by the area's fingerprint, [stampOf]; another key's staging is
 *   deleted), so a build stopped by a kill or a refusal resumes where it stopped; the file is written body by body to
 *   `.tmp` and renamed when whole. The file is opened for ranged reads ([AreaGraphFiles.open], as a pack's graph is), its
 *   z11 tiles read through [RoutePlanner.tileCache] as routes reach them. While A builds, [select] waits up to the plan's
 *   wait; past it an end takes a disc ([endLayer], `discBecause` `building`) and the build goes on. A route on A settles up
 *   to [areaMaxSettled]; past it a drive joins discs on B and a walk, hike or bike route fails with its own line
 *   ([LongRoutes.SameArea]). An area read above z11 builds in one pass as before.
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
        @Volatile var status = "queued" // queued, loading, measuring, waiting, building, paused (T473), ready, refused, error, cancelled (T473)
        @Volatile var size: GraphBuildSize? = null
        @Volatile var guard: HeapGuard.Admission? = null
        @Volatile var buildMs: Long? = null
        @Volatile var loadMs: Long? = null
        @Volatile var scanMs: Long? = null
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
        @Volatile var tiles: Int? = null
        @Volatile var done = 0
        @Volatile var total = 0
        /** T472: the partitions measured ([AreaGraphFiles.measure]); null for an area read above z11 (built in one pass). */
        @Volatile var sizes: Sizes? = null
        /** T472: `partitioned` or `one-pass`. */
        @Volatile var build: String? = null
        @Volatile var resumedFrom: Int? = null
        @Volatile var refusedPartition: Map<String, Any?>? = null
        /** T472: set when the state is replaced or dropped; the build stops before its next partition (its staging kept). */
        @Volatile var cancelled = false
        val finished = CountDownLatch(1)
        val stamp: String = stampOf(record)
        val busy: Boolean get() = status in BUSY
        /** T472: the staging of this fingerprint's build ([AreaGraphFiles.stagingFor]). */
        val staging: File get() = AreaGraphFiles.stagingFor(file, stamp)

        fun json(): Map<String, Any?> = linkedMapOf(
            "area" to record.id, "name" to record.name, "status" to status, "file" to file.path, "bytes" to file.takeIf { it.isFile }?.length(),
            "progress" to if (total > 0) linkedMapOf("partitions" to done, "of" to total) else null,
            "tiles" to tiles, "nodes" to (archive?.nodeCount ?: nodes), "edges" to archive?.edgeCount,
            "buildMs" to buildMs, "loadMs" to loadMs, "scanMs" to scanMs, "heapStartBytes" to heapStartBytes, "peakHeapBytes" to peakHeapBytes,
            "rebuildReason" to rebuildReason, "error" to error,
            "guard" to (guard?.json().orEmpty() + mapOf("size" to size?.json())).takeIf { size != null || guard != null },
            "routes" to if (status == "refused") "discs" else "area", "neverFits" to neverFits, // T465
            // T472: the build by partitions: how many, built, resumed from; the densest partition's estimate the guard admitted.
            "build" to build, "partitions" to sizes?.let { z -> linkedMapOf("count" to z.parts.size, "built" to done, "resumedFrom" to resumedFrom, "measure" to z.json()) },
            "peakPartitionBytes" to sizes?.densestEstimateBytes, "stagingFile" to staging.takeIf { it.isFile }?.let { linkedMapOf("name" to it.name, "bytes" to it.length()) },
            "refusedPartition" to refusedPartition, "readsOnDemand" to (source != null),
            "userCancelled" to userCancelled.takeIf { it }, // T473
        )
    }

    private val BUSY = listOf("queued", "loading", "measuring", "waiting", "building", "paused") // T473: paused

    internal fun stampOf(r: Areas.Record) = "${r.id}|${AreaTiles.versionsKeyOf(r.versions, null)}|${r.tiles}:${r.bytes}:${r.downloadMs}"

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
            if (cur != null && cur.stamp == stampOf(r) && !retry && !again && (!rebuild || cur.busy)) return cur
            cur?.let { close(it) }
            val s = AreaState(r, fileFor(app, r.id))
            states[r.id] = s
            worker.execute { sweepOrphans(app); run(s, rebuild, force) }
            return s
        }
    }

    private fun close(s: AreaState) {
        s.cancelled = true
        s.archive?.let { RoutePlanner.tileCache.forget(it) }
        s.archive = null
        runCatching { s.source?.close() }
        s.source = null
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

    /** T472: a partition the heap guard refused mid-build; the build stops there and resumes from its staging later. */
    private class PartitionRefused(val admission: HeapGuard.Admission) : Exception("a partition was refused by the heap guard")

    /** T472: the state was replaced or dropped mid-build. */
    private class Cancelled : Exception("the area changed or its graph was dropped")

    private fun run(s: AreaState, rebuild: Boolean, force: Boolean) {
        val r = s.record
        try {
            if (!rebuild && s.file.isFile) {
                s.status = "loading"
                val t0 = SystemClock.elapsedRealtime()
                val scan = AreaTiles.source(r) ?: error("the area has no vector tiles")
                s.scanMs = scan.ms
                // T472: opened for ranged reads (its header now, its z11 tiles as routes reach them), not read whole.
                val opened = runCatching { AreaGraphFiles.open(s.file) }.getOrNull()
                val a = opened?.first
                if (a != null && a.source.fingerprint == scan.source.fingerprint && a.source.demFingerprint == demKey(r) && a.tileZoom == GraphTiler.ZOOM) {
                    s.archive = a
                    s.source = opened.second
                    s.loadMs = SystemClock.elapsedRealtime() - t0
                    s.status = "ready"
                    writeMark(s, BuildMark.BUILT) // T473: the next start knows it current without a scan
                    fireReady(r.id) // T559 (2)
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
            // T472: an area read at z11 or deeper is built by partitions; the guard admits the densest partition's estimate.
            val sizes = if (z >= PartitionedGraphBuild.ZOOM) AreaGraphFiles.measure(z, ids, clock = { SystemClock.elapsedRealtime() }, read = readTile) else null
            val size = sizes?.whole ?: RoutingGraphBuilder.measureTiles(z, ids, read = readTile)
            s.size = size
            s.sizes = sizes
            s.build = if (sizes != null) "partitioned" else "one-pass"
            s.status = "waiting"
            val ask = sizes?.densestEstimateBytes ?: size.estimateBytes
            // T465, per partition since T472: a build that can never fit the heap is refused at once (the disc is its fallback).
            val never = RoutePlanner.guardMaxBytes == null && cannotFit(ask, Runtime.getRuntime().maxMemory())
            val admission = HeapGuard.buildTurn {
                HeapGuard.admitBuild("area graph ${r.name}", ask, force, RoutePlanner.guardMaxBytes, if (never) 0L else HeapGuard.BUILD_WAIT_MS)
            }
            s.guard = admission
            if (admission.refused) {
                refuse(s, never)
                if (never) writeMark(s, BuildMark.REFUSED) // T473: no start builds it again at this stamp
                Log.i(RoutePlanner.TAG, "area graph for ${r.name} refused (${size.tiles} tiles, estimate ${ask shr 20} MB${if (sizes != null) " for its densest partition" else ""}): its routes use end discs")
                return
            }
            if (s.cancelled) return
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
                if (sizes == null) {
                    HeapGuard.buildTurn {
                        val builder = RoutingGraphBuilder(sampler, demKey(r)).withClock { SystemClock.elapsedRealtime() }
                        val g = builder.build(z, present, src.midLat, s.file.name, src.fingerprint, System.currentTimeMillis()) { tz, tx, ty -> buildTile(tz, tx, ty) }
                        AreaGraphFiles.write(s.file, GraphTileFile.encode(g))
                        s.nodes = g.nodeCount
                    }
                } else {
                    partitioned(s, z, present, src, sampler, force, buildTile, w)
                }
                // T472: the file read on demand, as a pack's graph is.
                val (a, source) = AreaGraphFiles.open(s.file)
                if (s.cancelled) { source.close(); return }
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
            fireReady(r.id) // T559 (2)
        } catch (e: PartitionRefused) {
            s.guard = e.admission
            refuse(s, false)
            writeMark(s, BuildMark.REFUSED) // T473 (the critic's objection 3): no start builds it again at this stamp
            Log.i(RoutePlanner.TAG, "area graph for ${r.name}: partition ${s.refusedPartition} refused mid-build; its staging is kept")
        } catch (e: Cancelled) {
            if (s.userCancelled) {
                // T473: the user's Cancel: the staging kept (resumed by its fingerprint), the area marked so no start restarts it.
                s.status = "cancelled"
                s.error = null
                writeMark(s, BuildMark.CANCELLED)
                Log.i(RoutePlanner.TAG, "area graph for ${r.name}: cancelled at ${s.done} of ${s.total} partitions; its staging is kept")
            } else {
                s.status = "error"
                s.error = e.message
            }
        } catch (e: Exception) {
            s.error = "${e.javaClass.simpleName}: ${e.message}"
            s.status = "error"
            Log.w(RoutePlanner.TAG, "area graph for ${r.name} failed", e)
        } finally {
            s.finished.countDown()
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
        if (io.github.jasondorjeshort.dystopo.app.Foreground.started) runCatching { io.github.jasondorjeshort.dystopo.app.areas.DownloadWorker.askBuild("graph of ${s.record.name} not current at its load") }
    }

    private fun refuse(s: AreaState, never: Boolean) {
        s.neverFits = never
        s.refusedAt = SystemClock.elapsedRealtime()
        s.status = "refused"
    }

    /**
     * T472: [s]'s graph built by partitions ([PartitionedGraphBuild] through [AreaGraphFiles.build]) from tiles [present] at
     * zoom [z]: staged in [AreaState.staging] (resumed from it; another fingerprint's staging deleted first), each partition
     * built in a build turn of its own (so an end disc or another build goes between two) and, where its estimate does not fit
     * the heap free now, asked of the guard first ([HeapGuard.admitBuild]: trim, wait, refuse; a refusal stops the build with
     * its staging kept, asked again after [RoutePlanner.REFUSED_RETRY_MS]).
     */
    private fun partitioned(
        s: AreaState, z: Int, present: List<Long>, src: io.github.jasondorjeshort.dystopo.search.TileListSource,
        sampler: io.github.jasondorjeshort.dystopo.routing.ElevationSampler?, force: Boolean,
        tile: (Int, Int, Int) -> ByteArray?, watch: HeapGuard.Watch,
    ) {
        val sizes = s.sizes!!
        val r = s.record
        val staging = s.staging
        AreaGraphFiles.discardStagings(s.file, staging)
        val source = GraphSource(s.file.name, src.fingerprint, demKey(r), z, System.currentTimeMillis(), drive = true)
        val input = PartitionedGraphBuild.Input(z, present, src.midLat, source) { tz, tx, ty -> tile(tz, tx, ty) }
        s.total = PartitionedGraphBuild.partitions(z, present).size
        var first = true
        val around: (() -> Unit) -> Map<String, Any?> = { block -> HeapGuard.buildTurn { block() }; emptyMap() }
        val builder = PartitionedGraphBuild(sampler, demKey(r), { SystemClock.elapsedRealtime() }, around)
        val result = AreaGraphFiles.build(builder, input, s.file, staging,
            onStart = { i, p ->
                pauseFor(s) // T473: a pause at a partition, off the screen with no notified job
                if (holdMs > 0) Thread.sleep(holdMs) // T473: the test's hold (`POST /areas/fixture/graph-stale?holdMs=`)
                if (s.cancelled) throw Cancelled()
                if (first) { s.resumedFrom = i; s.done = i; first = false }
                val est = sizes.estimateOf(p.x, p.y)
                // Admitted already for the densest; asked again only when the heap free now has fallen under this one's estimate.
                if (!force && RoutePlanner.guardMaxBytes == null && est > HeapGuard.Heap.now().spareBytes) {
                    val a = HeapGuard.admitBuild("area graph ${r.name} partition $i", est)
                    if (a.refused) {
                        s.refusedPartition = linkedMapOf("index" to i, "x" to p.x, "y" to p.y, "estimateBytes" to est)
                        throw PartitionRefused(a)
                    }
                }
            },
            onPartition = { rep -> s.done = rep.index + 1; s.log.partition(s, watch.peakBytes) }, // T473: a line every 5 %
        )
        if (s.resumedFrom == null) s.resumedFrom = result.resumedFrom
        s.done = result.partitions
        s.nodes = result.nodes.toInt()
        check(result.complete) { "the build by partitions did not complete" }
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
     * none, written before T559) says nothing ([graphNeeded]: `format`), so a version change (6 to 8 in T524 and T525) makes every
     * held area's graph owed at the next opening and it is built under the notification; before T559 the mark kept it current, the
     * opening asked nothing, and the first route rebuilt it in the app's process with no notification, paused at Home.
     */
    val GRAPH_FORMAT: String = "dysg${GraphTileFile.VERSION}-z${GraphTiler.ZOOM}"

    const val MARK_SUFFIX = "-graph.mark"

    /** T473, pure: a [stampOf] stamp without its bytes and download time (`<id>|<versions>|<tiles>`): what a [BuildMark] that holds compares. */
    fun contentOf(stamp: String): String = stamp.substringBeforeLast(':').substringBeforeLast(':')

    /** T473: what is on storage for one area's graph: the file, and its mark ([BuildMark]) if any. */
    data class GraphFiles(val graph: Boolean, val mark: BuildMark?)

    /** T473: an area whose graph is owed, and why: `missing` (no file) or `stale` (no mark at the area's stamp says it current). */
    data class Owed(val id: String, val why: String)

    /**
     * T473, pure (`GraphNeededTest`): of [records] (the areas kept as tiles), those whose graph is owed, in order: the file
     * absent (`missing`), or no [BuildMark.BUILT] at the area's stamp ([stampOf]; `stale`). None for an area marked
     * [BuildMark.CANCELLED] or [BuildMark.REFUSED] at its content ([BuildMark.holds]: the stamp less its bytes and time, so an
     * automatic refresh that changes neither versions nor tiles keeps it); any other mark at another stamp is as none.
     * T559: a [BuildMark.BUILT] mark at the stamp but of another graph [format] than this app's ([GRAPH_FORMAT]) is owed as `format`.
     */
    fun graphNeeded(records: List<Areas.Record>, files: Map<String, GraphFiles>, format: String = GRAPH_FORMAT): List<Owed> = records.mapNotNull { r ->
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

    private fun markFile(graphFile: File, id: String): File = File(graphFile.absoluteFile.parentFile, id + MARK_SUFFIX)

    /** T473: [id]'s mark on storage, null without a readable one. */
    fun readMark(app: DystopoApp, id: String): BuildMark? = runCatching { markFile(fileFor(app, id), id).takeIf { it.isFile }?.readText()?.let { BuildMark.parse(it) } }.getOrNull()

    private fun writeMark(s: AreaState, word: String) {
        runCatching {
            val f = markFile(s.file, s.record.id)
            val m = BuildMark(s.stamp, word, GRAPH_FORMAT) // T559: the format too
            if (f.isFile && BuildMark.parse(f.readText()) == m) return
            f.parentFile?.mkdirs()
            f.writeText(m.text())
        }.onFailure { Log.w(RoutePlanner.TAG, "the build mark of ${s.record.name}", it) }
    }

    /** T473: [r]'s cancel mark goes (a route asks for its graph, or the row's Build): the build is owed again. */
    fun clearCancel(app: DystopoApp, r: Areas.Record) {
        val m = readMark(app, r.id) ?: return
        if (m.word == BuildMark.CANCELLED) runCatching { markFile(fileFor(app, r.id), r.id).delete() }
    }

    /**
     * T473: the areas whose graph is owed now ([graphNeeded] over [AreaTiles.areas] and their files): with a state this process
     * already ended at the area's stamp (an error, a refusal the guard may lift later) left out, so no stage runs it twice; a
     * state still busy is owed (the stage adopts it).
     */
    fun owed(app: DystopoApp): List<Pair<Areas.Record, String>> {
        val records = runCatching { AreaTiles.areas() }.getOrDefault(emptyList())
        val files = records.associate { r -> r.id to GraphFiles(fileFor(app, r.id).isFile, readMark(app, r.id)) }
        val byId = records.associateBy { it.id }
        return graphNeeded(records, files).mapNotNull { o ->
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

    // T559
    /**
     * T559 (2): what runs once when an area's graph is next ready ([whenReady]): the route the card answered on discs, or failed,
     * while that graph built past the plan's wait is planned again on it ([RouteSession]), so no second ask is needed. One per
     * area (the latest route's); fired from [run] on the area-routing thread, so the callback only hands its work on.
     */
    private val readyWaiters = ConcurrentHashMap<String, () -> Unit>()

    /** T559: the last [whenReady] callback fired: the area and when, for `GET /route/status` `areaRouting.replan`. */
    @Volatile private var lastReady: Map<String, Any?>? = null

    /** T559: runs [then] once when [areaId]'s graph is ready (at once, off this thread's caller, when it is already). */
    fun whenReady(areaId: String, then: () -> Unit) {
        readyWaiters[areaId] = then
        if (states[areaId]?.status == "ready") fireReady(areaId)
    }

    private fun fireReady(areaId: String) {
        val cb = readyWaiters.remove(areaId) ?: return
        lastReady = linkedMapOf("area" to areaId, "at" to System.currentTimeMillis())
        Log.i(RoutePlanner.TAG, "area graph $areaId ready: the route answered while it built is planned again")
        runCatching { cb() }.onFailure { Log.w(RoutePlanner.TAG, "the re-plan after $areaId's graph", it) }
    }
    // end T559

    /** T473: the last build started this process (past the check that its file is current), for `GET /route/status` `build`. */
    @Volatile var lastBuild: AreaState? = null
        private set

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
            lastBuild = s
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
    fun buildWord(s: AreaState): String = when (s.status) {
        "ready" -> "done"
        "paused", "cancelled", "refused", "error" -> s.status
        else -> "running"
    }

    /** T473: `GET /route/status` `build`: the last build this process (`{area, name, done, of, state}`), the areas owed and marked. */
    fun buildJson(app: DystopoApp): Map<String, Any?> {
        val s = lastBuild
        val records = runCatching { AreaTiles.areas() }.getOrDefault(emptyList())
        val marks = records.mapNotNull { r -> readMark(app, r.id)?.let { m -> linkedMapOf("area" to r.id, "name" to r.name, "mark" to m.word, "current" to (m.stamp == stampOf(r) || m.holds(r))) } }
        val base: Map<String, Any?> = if (s != null) linkedMapOf("area" to s.record.id, "name" to s.record.name, "done" to s.done, "of" to s.total, "state" to buildWord(s))
        else marks.firstOrNull { it["current"] == true && it["mark"] != BuildMark.BUILT }?.let { linkedMapOf("area" to it["area"], "name" to it["name"], "done" to null, "of" to null, "state" to it["mark"]) }
            ?: linkedMapOf("area" to null, "state" to null)
        return base + linkedMapOf("owed" to owed(app).map { (r, why) -> linkedMapOf("area" to r.id, "name" to r.name, "why" to why) }, "marks" to marks)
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
        if (lastBuild?.record?.id == id) lastBuild = null
        val dir = File(app.filesDir, Areas.DIR)
        return dir.listFiles { f -> f.name == id + SUFFIX || f.name == "$id$SUFFIX.tmp" || f.name == id + MARK_SUFFIX || AreaGraphFiles.stagingArea(f) == id }.orEmpty().count { it.delete() }
    }
    // end T473 (more in select, run and partitioned)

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

    /**
     * What one end of a route used: its [layer] (`pack`, `area`, `disc` or `none`), the area, and the disc when one. T472: [why]
     * a disc end is on a disc (`refused`, `building`: the area's graph still building past the plan's wait, `error`,
     * `search-limit`: the search on the area's graph passed its limit and a drive joins on B).
     */
    class End(
        val lat: Double, val lon: Double, val layer: String, val area: Areas.Record? = null, val disc: Disc? = null, val areaState: AreaState? = null,
        val why: String? = null,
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
        /** The route's outcome where this layer explains it (`discs-apart`), for `GET /route/status`; null otherwise. */
        @Volatile var outcome: String? = null
        /** Whether this selection was made for a route between these ends (within a metre). */
        fun isFor(fromLat: Double, fromLon: Double, toLat: Double, toLon: Double): Boolean =
            ends.size >= 2 && io.github.jasondorjeshort.dystopo.gpx.TrackStats.distanceM(ends.first().lat, ends.first().lon, fromLat, fromLon) < 1.0 &&
                io.github.jasondorjeshort.dystopo.gpx.TrackStats.distanceM(ends.last().lat, ends.last().lon, toLat, toLon) < 1.0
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

    /** The last selection made ([select]), for `GET /route/status`. */
    @Volatile var last: Selection? = null
        private set

    /** Thrown when an end's area graph is still being built past the wait (T472: no longer: the end takes a disc meanwhile). */
    class Building(val state: AreaState) : Exception("the area's route network is still being built")

    /**
     * T472, pure (`AreaGraphStagingTest`): the layer an end in an area takes from its graph's state after the plan's wait:
     * `area` when its graph is open ([ready]); else `disc`, with why: `refused`, `error`, or `building` (still loading,
     * measuring, waiting or building past the wait, or killed mid-build: its build goes on, and the next route takes it).
     */
    fun endLayer(ready: Boolean, status: String): Pair<String, String?> = when {
        ready -> "area" to null
        status == "refused" -> "disc" to "refused"
        status == "error" -> "disc" to "error"
        else -> "disc" to "building"
    }

    /**
     * T432, the precedence at each of [ends]: inside a pack's box ([inPack]) the pack's graph; else in an area kept as tiles
     * its A (waiting up to [waitMs] for it to load or build), or, where A is refused, a disc. Off the routing worker; blocks.
     * T472: an end whose A is still building past the wait takes a disc too ([endLayer]), instead of failing the route.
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
            // T473: a route asks the build under the notification (its cancel mark goes): the build-only work watches it
            clearCancel(app, r)
            val s = ensure(app, r)
            if (s.busy) runCatching { io.github.jasondorjeshort.dystopo.app.areas.DownloadWorker.askBuild("route") }
            val left = deadline - SystemClock.elapsedRealtime()
            if (s.busy && left > 0) {
                waiting = s // T473: the card's "Building routes for <area>: N of M"
                try { s.finished.await(left, TimeUnit.MILLISECONDS) } finally { if (waiting === s) waiting = null }
            }
            val (layer, why) = endLayer(s.archive != null, s.status)
            if (layer == "area") out += End(la, lo, "area", r, areaState = s)
            else { out += End(la, lo, "disc", r, areaState = s, why = why); needDisc.getOrPut(r.id) { ArrayList() } += i }
        }
        val t1 = SystemClock.elapsedRealtime()
        val built = ArrayList<GraphTileArchive>()
        for (s in out.mapNotNull { it.areaState?.archive }.distinct()) built += s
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
        states[r.id]?.takeIf { it.stamp == stampOf(r) }?.let { s ->
            if (s.status == "refused") return true
            if (s.archive != null || s.busy) return false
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
    }

    /** `GET /route/status`: every area's graph state used this session, the discs kept, the last selection. */
    fun json(): Map<String, Any?> = linkedMapOf(
        "areas" to states.values.map { it.json() },
        "discs" to synchronized(discs) { discs.map { it.json() } },
        "last" to last?.json(),
        "discRule" to linkedMapOf("startM" to EndDiscs.START_M, "minM" to EndDiscs.MIN_M, "maxM" to EndDiscs.MAX_M, "keep" to EndDiscs.KEEP),
        "replan" to linkedMapOf("waiting" to readyWaiters.keys.toList(), "last" to lastReady), // T559 (2)
    )

    /** The areas' boxes (minLon, minLat, maxLon, maxLat), for the server fallback: an end in an area never goes to the server. */
    fun boxes(): List<DoubleArray> = runCatching { AreaTiles.areas().map { r -> r.area.bounds.let { b -> doubleArrayOf(b.minLon, b.minLat, b.maxLon, b.maxLat) } } }.getOrDefault(emptyList())

    /** Drops every area graph and disc (`POST /route/build?areas=1` rebuilds on the next use). */
    /** Drops every area graph and disc held in memory; with [app], deletes the area graphs' files too, so the next route
     *  measures and builds again under the heap guard's limit (a debug cap then forces discs). Returns the files deleted. */
    fun forgetAll(app: DystopoApp? = null): Int {
        synchronized(states) { states.values.forEach { close(it) }; states.clear() }
        lastBuild = null // T473
        synchronized(discs) { discs.forEach { RoutePlanner.tileCache.forget(it.archive) }; discs.clear() }
        if (app == null) return 0
        return File(app.filesDir, Areas.DIR).listFiles { f -> f.name.endsWith(SUFFIX) || f.name.endsWith(MARK_SUFFIX) || AreaGraphFiles.stagingArea(f) != null }.orEmpty().count { it.delete() } // T472: stagings too; T473: marks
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
