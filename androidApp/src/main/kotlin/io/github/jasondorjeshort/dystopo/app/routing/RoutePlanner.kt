package io.github.jasondorjeshort.dystopo.app.routing

import android.os.Process
import android.os.SystemClock
import android.util.Log
import io.github.jasondorjeshort.dystopo.app.AppSettings
import io.github.jasondorjeshort.dystopo.app.DystopoApp
import io.github.jasondorjeshort.dystopo.app.FileRangeSource
import io.github.jasondorjeshort.dystopo.app.PackSet
import io.github.jasondorjeshort.dystopo.app.TileService
import io.github.jasondorjeshort.dystopo.app.areas.Areas
import io.github.jasondorjeshort.dystopo.app.gunzip
import io.github.jasondorjeshort.dystopo.app.online.HeapGuard
import io.github.jasondorjeshort.dystopo.app.online.settled
import io.github.jasondorjeshort.dystopo.app.packs.FileAreas
import io.github.jasondorjeshort.dystopo.app.storage.ReplaceFile
import io.github.jasondorjeshort.dystopo.gpx.Gpx
import io.github.jasondorjeshort.dystopo.gpx.GpxDocument
import io.github.jasondorjeshort.dystopo.packs.HeldPart
import io.github.jasondorjeshort.dystopo.model.Route
import io.github.jasondorjeshort.dystopo.model.UuidGenerator
import io.github.jasondorjeshort.dystopo.pmtiles.Compression
import io.github.jasondorjeshort.dystopo.pmtiles.PmtilesReader
import io.github.jasondorjeshort.dystopo.routing.DemElevation
import io.github.jasondorjeshort.dystopo.routing.DriveMetric
import io.github.jasondorjeshort.dystopo.routing.DriveOverlay
import io.github.jasondorjeshort.dystopo.routing.DrivePreference
import io.github.jasondorjeshort.dystopo.routing.FallbackRouter
import io.github.jasondorjeshort.dystopo.routing.RemoteRouter
import io.github.jasondorjeshort.dystopo.routing.GraphTileArchive
import io.github.jasondorjeshort.dystopo.routing.MetGaps
import io.github.jasondorjeshort.dystopo.routing.PartitionedGraphBuild
import io.github.jasondorjeshort.dystopo.routing.GraphTileCache
import io.github.jasondorjeshort.dystopo.routing.GraphBuildSize
import io.github.jasondorjeshort.dystopo.routing.GraphTileFile
import io.github.jasondorjeshort.dystopo.routing.GraphTiler
import io.github.jasondorjeshort.dystopo.routing.RouteFailure
import io.github.jasondorjeshort.dystopo.routing.RouteResult
import io.github.jasondorjeshort.dystopo.routing.Router
import io.github.jasondorjeshort.dystopo.routing.RoutingGraph
import io.github.jasondorjeshort.dystopo.routing.RoutingGraphBuilder
import io.github.jasondorjeshort.dystopo.routing.TileRouter
import io.github.jasondorjeshort.dystopo.routing.TiledGraph
import io.github.jasondorjeshort.dystopo.routing.TravelMode
import io.github.jasondorjeshort.dystopo.tiles.DemPyramid
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Offline route planning over every pack on the device (T45; tiled since T76, PLANNING › Routing).
 * Each pack's trail graph lives next to its vector archive as `<archive name>-graph.idx` (T49: e.g.
 * `rainier-outdoors-graph.idx`), a tiled graph file ([GraphTileFile]): [ensure] opens it in the
 * background, or builds it from the vector archive (elevation from the pack's DEM archive) when it is
 * missing, unreadable, from before T76 (version 2) or stale (either archive's fingerprint changed), with
 * progress in [json] (`GET /packs` under `routing`, `GET /route/status`). Nothing is built until the
 * first use: the first long-press on the map, `POST /route` or the trip editor (T149: not when a download finishes).
 *
 * T149, the heap guard: before a build the archive's size is read ([RoutingGraphBuilder.measure]: its tiles at the read
 * zoom and the routable vertices of a sample of them) and the build's peak heap estimated from it (with a 1.5x margin);
 * the build then asks [HeapGuard.admitBuild] for that much, one build at a time ([HeapGuard.buildTurn], with the search
 * index's), against the heap free now: a trim first, then a bounded wait, then the refusal. A refused build is state
 * `refused` with the sentence [GRAPH_TOO_LARGE] (never an `OutOfMemoryError`) and is asked again by a use after
 * [REFUSED_RETRY_MS]. `POST /route/build?force=1` builds without asking (measurement); `POST /route/guard?maxBytes=` sets
 * the limit for tests ([guardMaxBytes]). Each build's heap at its start and its peak are kept (`peakHeapBytes`).
 *
 * A route runs on [router]: one [TiledGraph] over the graph files of every pack in use, tiles read on
 * demand into one LRU ([tileCache]), so a route reads only the tiles around it and crosses from one
 * pack into the next where their trails meet. No pack is special: the primary pack only orders the
 * builds (it goes first) and names the state [ensure] returns.
 *
 * T77: drives of 40 km or more search the tiles away from their ends through the [driveOverlay]; and when
 * a server is set (`server` setting), a route with an end beyond every pack on the device is asked of the
 * server ([RemoteRouter] behind a [FallbackRouter]): the phone keeps the answer as geometry, and the trip's
 * corridor download (T75) makes it work offline. Ends inside the packs never go to the server.
 *
 * T189 (ADR 0049's B), the shipped graph: before it builds (after the file on disk was found missing, stale or
 * unreadable, and again after a refusal), the worker asks [RouteSession.shippedGraphs] for a graph shipped with the pack:
 * one downloading with it, or, when a server is set, the one its catalog offers for these archives, fetched alone.
 * While that download progresses the state is `downloading` (the card's [GRAPH_DOWNLOADING]); a graph in place is opened
 * like one found on disk, and anything else (none offered, a mismatch, a wrong hash, a stall past [RouteSession.WAIT_MS])
 * falls back to the build. Each pack's status says `source` (`shipped` with the server's `builtAtMs`, or `built` with the
 * reason, `sourceDetail`).
 *
 * T559 (issue #39; ADR 0071 rules 1 and 3): a graph file that is there but not current (another format after an upgrade, or the
 * pack changed) is owed ([owed]) and built at the opening by the notified stage of [io.github.jasondorjeshort.dystopo.app.areas.DownloadWorker]
 * ("Building routes: N of M pieces"), as an area's is; a use that finds one to build asks the same stage. The build reads its
 * tiles only on screen or under a notified job ([checkpoint]), and the notification's Cancel stops it: a mark beside the graph
 * ([markFile]) keeps it from the openings after, until a route asks there ([releaseCancel]) or the pack changes. A pack never
 * routed on is still built on its first use only.
 *
 * T578a (ADR 0089 item 11): a pack routes on the pieces of its map blocks ([RoutePieces]), shared with every area and pack over the
 * same ground, so where two packs lie over one block one network answers, built from the copy the phone picked. Its graph file,
 * from before there were pieces or shipped with the pack (T189), answers at once, is taken over and then deleted. Each block is
 * built by itself and kept, so a kill or a Cancel loses at most the piece in work.
 *
 * T578b: a route runs on the pieces of the blocks it comes to ([PieceFinder]), whoever holds them, and waits for no map's look at all
 * its blocks. What its ends lack is built first and waited for, then what is missing on the way ([RouteAsk]); what has changed since it
 * was built answers meanwhile, the card says so ([MAP_UPDATED]) and the route is planned again. A route that finds no way names
 * where it stops ([RouteStop]).
 *
 * Saved routes are GPX files in `files/routes/`, one route each, named after the route and its id.
 */
object RoutePlanner {
    /** Graph state for one pack. Fields are written by the worker thread. */
    class State(val pack: String, val vector: File, val dem: File?, val file: File, private val vectorBytes: Long, private val vectorMtime: Long, val bounds: DoubleArray, val stamp: String = "", override val buildName: String = pack) : GraphBuild {
        override val buildId: String get() = GraphBuilds.packId(pack)
        /** T559: the user's Cancel: the build stops at its next tile ([checkpoint]). */
        @Volatile var cancelled = false
        /** T559: the pack left the phone, was switched off or changed: the build stops the same way, writes nothing and leaves no state. */
        @Volatile var stopped = false
        @Volatile override var status = "queued" // queued, loading, downloading (T189: a shipped graph), waiting (T149: for the heap guard), building, paused (T559), ready, refused (T149), cancelled (T559), error, shallow ([SHALLOW])
        /** T189: the shipped graph's download while the state is `downloading` (bytes, status, time waited). */
        @Volatile var download: Map<String, Any?>? = null
        /** T149: the build's size and estimate ([RoutingGraphBuilder.measure]), its admission, and the heap through it. */
        @Volatile var size: GraphBuildSize? = null
        @Volatile var guard: HeapGuard.Admission? = null
        @Volatile var heapStartBytes: Long? = null
        @Volatile var peakHeapBytes: Long? = null
        @Volatile var refusedAt = 0L
        /** Counted down once the state is decided: loaded, admitted, refused or failed (`POST /route/build` answers then). */
        val decided = CountDownLatch(1)
        @Volatile override var done = 0
        @Volatile override var total = 0
        @Volatile var buildMs: Long? = null
        @Volatile var loadMs: Long? = null
        @Volatile var error: String? = null
        @Volatile var rebuildReason: String? = null
        /** T578b: the pack's routes were never whole: this build is of its first use ([trailNetworkLine]). */
        @Volatile var first = false
        /** T578a: the pieces the pack routes on, also while others are taken over or built; null: none answer yet. */
        @Volatile var net: PieceNet? = null
        /** T578a: counted down when the pack can be routed on, or its build ended. */
        val answers = CountDownLatch(1)
        /** T578a: what the pack routed on before a tile changed, for a route that comes while it is looked up again. */
        @Volatile var before: PieceNet? = null

        /** T578a: waits up to [ms] for a network to route on; one from [before] after [RoutePieces.LOOK_MS]. */
        fun await(ms: Long) {
            if (net != null || ms <= 0) return
            answers.await(if (before != null) minOf(ms, RoutePieces.LOOK_MS) else ms, TimeUnit.MILLISECONDS)
            if (net == null) before?.let { net = it }
        }
        /** T578a: what [net] was looked up under. */
        @Volatile var seen: RoutePieces.Seen? = null

        /** T578a: the builds in a row that failed, this one's among them ([RoutePieces.again]). */
        @Volatile var failure: RoutePieces.Failure? = null
        @Volatile var sizes: Sizes? = null
        /** T578a: how long the look for what there is took ([lookUp]). */
        @Volatile var lookMs: Long? = null
        val piecesBuilt = java.util.concurrent.atomic.AtomicInteger()
        val piecesAdopted = java.util.concurrent.atomic.AtomicInteger()
        val piecesFetched = java.util.concurrent.atomic.AtomicInteger() // T583a
        @Volatile var nodes: Int? = null
        @Volatile var edges: Int? = null

        val finished = CountDownLatch(1)

        fun matches(r: PackSet.Region) = r.name == pack && r.osm.let { it != null && it.file.path == vector.path && it.bytes == vectorBytes && it.modifiedMs == vectorMtime } // T585: by the pack, whose file may be gone

        /** True when the pack's box comes within [m] metres of the box around [points]. */
        fun near(points: List<Pair<Double, Double>>, m: Double): Boolean {
            if (points.isEmpty()) return true
            val lat0 = points.minOf { it.first }; val lat1 = points.maxOf { it.first }
            val lon0 = points.minOf { it.second }; val lon1 = points.maxOf { it.second }
            val dLat = m / 111_195.0
            val dLon = m / (111_195.0 * Math.cos(Math.toRadians((lat0 + lat1) / 2)).coerceAtLeast(0.01))
            return bounds[2] >= lon0 - dLon && bounds[0] <= lon1 + dLon && bounds[3] >= lat0 - dLat && bounds[1] <= lat1 + dLat
        }

        fun json(): Map<String, Any?> = linkedMapOf(
            "pack" to pack, "status" to status, "file" to file.path, "bytes" to (net?.bytes ?: file.takeIf { it.isFile }?.length()),
            "progress" to if (total > 0) linkedMapOf("pieces" to done, "of" to total, "percent" to done * 100 / total) else null,
            "buildMs" to buildMs, "loadMs" to loadMs, "lookMs" to lookMs, "decoder" to TileService.decoderName, "rebuildReason" to rebuildReason, "firstUse" to first, "error" to error, // T57: decoder; T578b: firstUse
            "nodes" to nodes, "edges" to edges,
            "graphTiles" to net?.files?.size, "tileZoom" to PartitionedGraphBuild.ZOOM.takeIf { net != null }, // T76
            "pieces" to linkedMapOf("built" to piecesBuilt.get(), "adopted" to piecesAdopted.get(), "fetched" to piecesFetched.get(), "peakPieceBytes" to sizes?.densestEstimateBytes), // T578a
            "heapStartBytes" to heapStartBytes, "peakHeapBytes" to peakHeapBytes, // T149: the build's heap
            "guard" to (guard?.json().orEmpty() + mapOf("size" to size?.json())).takeIf { size != null || guard != null },
            "message" to when (status) { "refused" -> GRAPH_TOO_LARGE; "downloading" -> GRAPH_DOWNLOADING; SHALLOW -> ROUTE_TILES_ONLY.takeIf { net == null }; else -> null },
            "download" to download, // T189
        ) + sourceJson(pack, file)

        override val busy: Boolean get() = status in BUSY
    }

    /**
     * T578a: the status of a map whose vector tiles end above z11 (one made by hand; none the app downloads does): it has no map block
     * to build a piece for, so it takes no part in routing, and a place only it covers has map tiles only ([ROUTE_TILES_ONLY]). The graph
     * an earlier release built of its few roads is kept and answers in the blocks no map or area read at z11 or deeper lies over ([open]).
     */
    const val SHALLOW = "shallow"

    /** T578a: a pack that can be routed on, with the network it had when a route began: its state may be looked up anew meanwhile. */
    class Open(val state: State, val net: PieceNet) {
        /** Whether [net] has a piece at the point. */
        fun holds(lat: Double, lon: Double): Boolean = state.bounds.let { b -> lon in b[0]..b[2] && lat in b[1]..b[3] } && net.has(lat, lon)
    }

    /**
     * T578a: those of [states] with a network, the [SHALLOW] ones last and without the blocks [others] names: under a map or an area
     * with roads of its own, also while those are still being built, a few coarse roads would pass for the network.
     */
    fun open(states: Collection<State>, others: () -> (Square) -> Boolean = ::detailed): List<Open> =
        states.mapNotNull { s -> s.net?.let { n -> Open(s, if (n.wide) n.outside(others()) else n) } }.filter { it.net.files.isNotEmpty() }.sortedBy { it.net.wide }

    /** T578a: the blocks a map in use or an area read at z11 or deeper lies over. */
    private fun detailed(): (Square) -> Boolean {
        val app = DystopoApp.instance
        val maps = regions(app).filter { zoomOf(it) >= PartitionedGraphBuild.ZOOM }.map { r -> r.osm!!.header.let { doubleArrayOf(it.minLon, it.minLat, it.maxLon, it.maxLat) } }
        val areas = AreaRouting.blocks()
        return { s -> s in areas || RoutePieces.orphans(setOf(s), maps).isEmpty() }
    }

    /** T578b: the pack in use whose box holds the point, the one read at z11 or deeper first. */
    private fun regionAt(app: DystopoApp, lat: Double, lon: Double): PackSet.Region? =
        regions(app).filter { r -> r.osm!!.header.let { h -> lon in h.minLon..h.maxLon && lat in h.minLat..h.maxLat } }.let { l -> l.firstOrNull { zoomOf(it) >= PartitionedGraphBuild.ZOOM } ?: l.firstOrNull() }

    /** T578a: whether some pack in use has, or can build, a road network at the point ([SHALLOW]). */
    fun routesAt(app: DystopoApp, lat: Double, lon: Double): Boolean =
        regions(app).any { r -> zoomOf(r) >= PartitionedGraphBuild.ZOOM && r.osm!!.header.let { h -> lon in h.minLon..h.maxLon && lat in h.minLat..h.maxLat } } || netAt(lat, lon) != null

    /** T578a: the zoom a pack's roads are read at. */
    private fun zoomOf(r: PackSet.Region): Int = minOf(r.osm!!.header.maxZoom, RoutingGraphBuilder.MAX_ZOOM)

    /** States still on their way to ready, refused, cancelled or error. */
    private val BUSY = listOf("queued", "loading", "downloading", "waiting", "building", "paused") // T559: paused

    /** T189: `source` (`shipped` or `built`, null without a graph file) and its detail, for a pack's status. */
    private fun sourceJson(pack: String, file: File): Map<String, Any?> {
        val d = runCatching { RouteSession.shippedGraphs.source(pack, file) }.getOrNull()
        return linkedMapOf("source" to d?.get("source"), "sourceLine" to if (d?.get("source") == "shipped") GRAPH_SHIPPED else null, "sourceDetail" to d)
    }

    /** T149: a refused build is asked again by the next use after this long (not sooner: the heap rarely frees faster). */
    const val REFUSED_RETRY_MS = 30_000L

    /** T149: `POST /route/guard?maxBytes=`: the limit builds are compared with instead of the free heap (tests); null: the heap's. */
    @Volatile var guardMaxBytes: Long? = null

    private val worker = Executors.newSingleThreadExecutor { r ->
        Thread({ Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND); r.run() }, "dystopo-routing").apply { isDaemon = true }
    }

    /** Graph state per vector archive path. */
    private val states = ConcurrentHashMap<String, State>()

    /** T76: decoded graph tiles of every pack, least recently used dropped past the cap. */
    val tileCache = GraphTileCache(GraphTileCache.DEFAULT_MAX_BYTES) { block -> synchronized(this) { block() } }

    /** T77: overlay cells for long drives over the packs on the device, built as drives reach them. */
    private val overlayBuild = Any()
    val driveOverlay = DriveOverlay(
        lock = { block -> synchronized(tileCache) { block() } }, clock = { SystemClock.elapsedRealtime() },
        buildLock = { block -> synchronized(overlayBuild) { block() } }, // T102: two routes never build one cell twice
        maxBytes = OVERLAY_BYTES,
    )

    /** T578b: the cells kept between drives, in bytes (a drive over 3 degrees makes some 300); one under way holds its own besides. */
    private const val OVERLAY_BYTES = 32L shl 20

    /** T77: the server router for the configured server (null when none is set), rebuilt when the setting changes. */
    @Volatile private var remote: RemoteRouter? = null

    private fun remote(): RemoteRouter? {
        val s = AppSettings.server.trim().trimEnd('/')
        if (!s.startsWith("http://") && !s.startsWith("https://")) return null
        remote?.takeIf { it.server == s }?.let { return it }
        return RemoteRouter(s, ::httpGet, { SystemClock.elapsedRealtime() }, { AppSettings.units }, { AppSettings.drivePreference }, { AppSettings.busyRoads }).also { remote = it } // T282: prefer=; T526: busy=
    }

    /** GET through the cleartext policy (T79: plain http only to home-network hosts), for [RemoteRouter]. */
    private fun httpGet(url: String): Pair<Int, String> {
        val conn = io.github.jasondorjeshort.dystopo.app.firstrun.CleartextPolicy.open(url)
        conn.connectTimeout = 5_000
        conn.readTimeout = 90_000 // a server builds a pack's graph on its first route there
        try {
            val status = conn.responseCode
            val text = (if (status < 400) conn.inputStream else conn.errorStream)?.use { it.readBytes().decodeToString() }.orEmpty()
            return status to text
        } finally {
            conn.disconnect()
        }
    }

    /** T203: the pieces of the pack that has one at ([lat], [lon]), or null (none there, or still loading or building). */
    fun netAt(lat: Double, lon: Double): PieceNet? = open(states.values).firstOrNull { it.holds(lat, lon) }?.net

    /** The state the worker is loading or building now, else the last one it handled (the progress line). */
    @Volatile var current: State? = null
        private set

    /** Memory figures of the last route found (`GET /route/status` `lastRoute`). */
    @Volatile private var lastRoute: Map<String, Any?>? = null

    /** Every pack with a vector archive, primary first. */
    private fun regions(app: DystopoApp): List<PackSet.Region> =
        app.tiles.packs.regions.filter { it.osm != null }.sortedByDescending { it.name == app.tiles.packs.name }

    /**
     * Starts loading or building the graph of every pack in use (the primary first); returns the
     * primary pack's state (the first pack's without one), null when no pack has a vector archive.
     */
    @Synchronized
    fun ensure(app: DystopoApp = DystopoApp.instance, rebuild: Boolean = false, force: Boolean = false): State? {
        val list = regions(app).map { ensureRegion(it, rebuild, force) }
        // Packs that left the device (or changed) drop their state and tiles.
        val live = list.map { it.vector.path }.toSet()
        for ((k, s) in states) if (k !in live) { stop(s); states.remove(k); close(s) } // T559: its build stops too
        return list.firstOrNull()
    }

    private fun ensureRegion(region: PackSet.Region, rebuild: Boolean, force: Boolean): State {
        val vector = region.osm!!.file
        val cur = states[vector.path]
        // T149: a refused build is asked again by a use after REFUSED_RETRY_MS (the heap may have room by then).
        val retry = cur?.status == "refused" && SystemClock.elapsedRealtime() - cur.refusedAt >= REFUSED_RETRY_MS
        // T578a: looked up again when a tile somewhere changed or a piece was found damaged; one that is current costs no build
        val moved = RoutePieces.again(cur?.status, cur?.seen, RoutePieces.seen(DystopoApp.instance), cur?.failure)
        if (cur != null && !cur.stopped && cur.matches(region) && !retry && !moved && (!rebuild || cur.busy)) return cur // T578a: one told to stop (switched off, now on again) is not waited for
        val before = cur?.net
        cur?.let { stop(it); close(it) } // T559: a build of the archive that was here before stops
        val dir = vector.absoluteFile.parentFile
        val h = region.osm.header
        val state = State(
            region.name, vector, region.dem?.file, File(dir, RoutingGraph.fileNameFor(vector.name)), region.osm.bytes, region.osm.modifiedMs,
            doubleArrayOf(h.minLon, h.minLat, h.maxLon, h.maxLat), stampOf(region), titleOf(region.name),
        )
        if (moved && !rebuild && cur?.seen?.damaged == RoutePieces.seen(DystopoApp.instance).damaged) state.before = before
        if (moved && cur?.status == "error") state.failure = cur.failure
        if (zoomOf(region) < PartitionedGraphBuild.ZOOM) state.status = SHALLOW // from the start: no route waits for its build, nor says that it failed
        states[vector.path] = state
        val looked = RoutePieces.looker.submit(java.util.concurrent.Callable { lookUp(DystopoApp.instance, state, rebuild) })
        worker.execute { run(state, looked, rebuild, force) }
        return state
    }

    // ---- T559 (ADR 0071): a pack's owed graph, built under the notification as an area's is ----

    /** T559: the user's Cancel of a pack's build, thrown at its next tile. */
    private class Cancelled : Exception("the build was cancelled")

    /** The name the user knows the pack by, as its Offline maps row says it: the newest record naming it, else its own. */
    private fun titleOf(pack: String): String = runCatching {
        Areas.all().filter { it.pack == pack && it.opaque == null }.maxByOrNull { it.createdAt }?.name
    }.getOrNull() ?: pack

    /** The archives a pack's graph is built from, as its mark names them. */
    private fun stampOf(r: PackSet.Region): String =
        "${GraphBuilds.packId(r.name)}|${RoutingGraphBuilder.fingerprint(r.osm!!.header)}|${r.dem?.header?.let { RoutingGraphBuilder.fingerprint(it) }.orEmpty()}"

    private fun graphFile(vector: File): File = File(vector.absoluteFile.parentFile, RoutingGraph.fileNameFor(vector.name))

    /** The mark beside a pack's graph ([AreaRouting.BuildMark]): only a Cancel or a refusal no retry can lift; T578a: and [AreaRouting.BuildMark.BUILT], its pieces current for the pack's own tiles. */
    private fun markFile(graph: File): File = File(graph.path.removeSuffix(".idx") + ".mark")

    private fun readMark(graph: File): AreaRouting.BuildMark? = runCatching { markFile(graph).takeIf { it.isFile }?.readText()?.let { AreaRouting.BuildMark.parse(it) } }.getOrNull()

    private fun writeMark(graph: File, stamp: String, word: String) {
        runCatching { markFile(graph).writeText(AreaRouting.BuildMark(stamp, word, AreaRouting.GRAPH_FORMAT).text()) }.onFailure { Log.w(TAG, "the build mark of ${graph.name}", it) }
    }

    /** What [fileState] read of a graph file, kept while the file and the archives are the same (the status is polled). */
    private val fileStates = ConcurrentHashMap<String, Pair<String, String?>>()

    /**
     * What is on storage for [r]'s graph: `missing`; `format` (T578a: a graph file to take over, or pieces of another version);
     * `stale` (a file unreadable, too old or of other archives, or pieces made for them); null when its pieces are current for the
     * pack's own tiles, as its mark says. Reads the file's header.
     */
    private fun fileState(r: PackSet.Region): String? {
        val f = graphFile(r.osm!!.file)
        if (!f.isFile) {
            val m = readMark(f)?.takeIf { it.word == AreaRouting.BuildMark.BUILT } ?: return "missing"
            return if (m.stamp != stampOf(r)) "stale" else if (m.format != AreaRouting.GRAPH_FORMAT) "format" else null
        }
        val key = "${f.length()}:${f.lastModified()}:${stampOf(r)}"
        fileStates[f.path]?.let { (k, v) -> if (k == key) return v }
        val v = if (OldGraph.open(f, NO_TILES) { current(it, r) } != null) "format" else "stale"
        fileStates[f.path] = key to v
        return v
    }

    /** Whether graph file [a] was built from [r]'s archives. */
    private fun current(a: GraphTileArchive, r: PackSet.Region): Boolean = a.source.fingerprint == RoutingGraphBuilder.fingerprint(r.osm!!.header) &&
        a.source.demFingerprint == r.dem?.header?.let { RoutingGraphBuilder.fingerprint(it) }.orEmpty() && a.tileZoom == GraphTiler.ZOOM

    private val NO_TILES = object : SquareTiles.Source {
        override fun tiles(s: Square): SquareTiles? = null
        override fun mapTile(z: Int, x: Int, y: Int): ByteArray? = null
        override fun height(z: Int, x: Int, y: Int): ByteArray? = null
    }

    /** T559: the packs in use whose graph is owed now ([GraphBuilds.packOwes]), the primary first. */
    fun owed(app: DystopoApp): List<GraphBuilds.Owing> = runCatching { regions(app) }.getOrDefault(emptyList()).filter { zoomOf(it) >= PartitionedGraphBuild.ZOOM }.mapNotNull { r ->
        val now = { states[r.osm!!.file.path]?.takeIf { it.matches(r) } }
        val s = now()
        val held = readMark(graphFile(r.osm!!.file))?.let { it.stamp == stampOf(r) && it.word != AreaRouting.BuildMark.BUILT } == true
        GraphBuilds.packOwes(fileState(r), s?.status, s?.busy == true, s?.rebuildReason != null, held)
            ?.let { why -> GraphBuilds.Owing(GraphBuilds.packId(r.name), s?.buildName ?: titleOf(r.name), why, now, { ensurePack(r) }) }
    }

    @Synchronized
    private fun ensurePack(r: PackSet.Region): State = ensureRegion(r, rebuild = false, force = false)

    /**
     * T559: the notification's Cancel of pack [name]'s build: it stops at its next tile and the pack is marked. True when a build
     * was running, also one of a pack switched off or deleted a moment ago (no mark beside an archive that is gone).
     */
    fun cancelBuild(app: DystopoApp, name: String): Boolean {
        states.values.firstOrNull { it.pack == name && it.busy }?.let { s ->
            synchronized(s) {
                s.cancelled = true
                if (archiveThere(s)) writeMark(s.file, s.stamp, AreaRouting.BuildMark.CANCELLED)
            }
            return true
        }
        val r = regions(app).firstOrNull { it.name == name } ?: return false
        writeMark(graphFile(r.osm!!.file), stampOf(r), AreaRouting.BuildMark.CANCELLED)
        return false
    }

    /** T559: [s]'s build, if it goes on, stops at its next tile and writes nothing (under its lock, as [commit] moves the file in). */
    private fun stop(s: State) = synchronized(s) { if (s.busy) { s.stopped = true; s.cancelled = true } }

    /** T559: whether [s]'s archive is still one of the packs in use (not deleted, not switched off). */
    private fun inUse(s: State): Boolean = runCatching { regions(DystopoApp.instance).any { it.osm!!.file.path == s.vector.path } }.getOrDefault(true)

    /** T585: whether [s]'s archive is there: its file, or the blocks that a file's area was unpacked into. */
    private fun archiveThere(s: State): Boolean = s.vector.isFile || FileAreas.isMount(s.pack) && inUse(s)

    /** T559: ends the build here when the user cancelled it or its pack is no longer in use. */
    private fun stopPoint(s: State) {
        if (!s.cancelled && !inUse(s)) stop(s)
        if (s.cancelled) throw Cancelled()
    }

    /** T559, pure (`GraphBuildsTest`): whether a finished build counts: its pack is still there and in use (T578a: the pieces built stay either way, [RoutePieces.sweep]). */
    internal fun keepsBuild(cancelled: Boolean, inUse: Boolean, archiveThere: Boolean): Boolean = !cancelled && inUse && archiveThere

    /** T559: a route between [ends] asks again for the packs there whose build the user cancelled. */
    @Synchronized
    private fun releaseCancel(app: DystopoApp, ends: List<Pair<Double, Double>>) {
        for (r in regions(app)) {
            val h = r.osm!!.header
            if (ends.none { (la, lo) -> lo in h.minLon..h.maxLon && la in h.minLat..h.maxLat }) continue
            val f = graphFile(r.osm.file)
            if (readMark(f)?.word == AreaRouting.BuildMark.CANCELLED) markFile(f).delete()
            states[r.osm.file.path]?.takeIf { it.status == "cancelled" }?.let { states.remove(r.osm.file.path); close(it) }
        }
    }

    /** T559: pack [name]'s build state now, null without one ([GraphBuilds.endNow]) or with none to build ([SHALLOW]). */
    fun statusOf(name: String): String? = states.values.firstOrNull { it.pack == name }?.let(::buildStatus)

    private fun buildStatus(s: State): String? = GraphBuilds.ending(s.status, s.failure, s.net).takeIf { it != SHALLOW }

    /** T559: `GET /route/status` `build.marks`: the packs' marks. */
    fun marksJson(app: DystopoApp): List<LinkedHashMap<String, Any?>> = runCatching {
        regions(app).mapNotNull { r -> readMark(graphFile(r.osm!!.file))?.let { m -> linkedMapOf<String, Any?>("area" to GraphBuilds.packId(r.name), "name" to titleOf(r.name), "mark" to m.word, "current" to (m.stamp == stampOf(r))) } }
    }.getOrDefault(emptyList())

    /**
     * T559: the build's stop points (each tile read or built): a Cancel ends it here; off the screen with no notified job it waits
     * here as `paused` ([io.github.jasondorjeshort.dystopo.app.Foreground.blockForWork]) and goes on when either returns.
     */
    private fun checkpoint(s: State) {
        stopPoint(s)
        val fg = io.github.jasondorjeshort.dystopo.app.Foreground
        if (fg.workAllowed) return
        val was = s.status
        s.status = "paused"
        Log.i(TAG, "routes for ${s.pack}: paused at ${s.done} of ${s.total} pieces (${fg.workWhy()})")
        fg.blockForWork()
        s.status = was
        Log.i(TAG, "routes for ${s.pack}: going on (${fg.workWhy()})")
        stopPoint(s)
    }

    // end T559

    private fun close(s: State) {
        s.net = null
    }

    private fun run(s: State, looked: java.util.concurrent.Future<RoutePieces.Looked>, rebuild: Boolean, force: Boolean) {
        current = s
        val app = DystopoApp.instance
        try {
            if (s.cancelled) throw Cancelled()
            RoutePieces.of(looked).takeIf { it.zoom >= PartitionedGraphBuild.ZOOM }?.let { pieces(app, s, it, rebuild, force) } // else SHALLOW
        } catch (e: Cancelled) {
            s.status = "cancelled" // T559: the pack is marked by the Cancel
            if (s.stopped) states.remove(s.vector.path, s) // switched on again, it is asked anew
            if (!s.vector.isFile) graphFiles(s.vector).forEach { it.delete() }
            Log.i(TAG, "routes for ${s.pack}: cancelled at ${s.done} of ${s.total} pieces; those built are kept")
        } catch (e: RoutePieces.Refused) {
            s.guard = e.admission
            s.refusedAt = SystemClock.elapsedRealtime()
            s.status = "refused"
            // T559: one that can never fit this heap is not asked again by each opening
            if (e.never) writeMark(s.file, s.stamp, AreaRouting.BuildMark.REFUSED)
            Log.w(TAG, "routes for ${s.pack}: ${e.message}: estimate ${e.estimateBytes shr 20} MB over ${e.admission.limitBytes shr 20} MB free; the pieces built are kept")
        } catch (e: Exception) {
            val f = RoutePieces.failed(s.failure, e, s.seen, RoutePieces.seen(app))
            s.failure = f
            s.error = f.words
            s.status = "error"
            Log.w(TAG, "routes for ${s.pack} failed", e)
        } finally {
            s.decided.countDown()
            s.answers.countDown()
            s.finished.countDown()
            // T559 (2): a route waits for the end, however it came; not when a newer state builds the pack now
            val now = states[s.vector.path]
            if (now == null || now === s) GraphBuilds.ended(s.buildId, GraphBuilds.endOf(now?.let(::buildStatus)) ?: GraphBuilds.End.FAILED)
        }
    }

    /** T578a: [r]'s graph file from before there were pieces or shipped with it (T189), when it was built from its archives; else null. */
    private fun oldGraph(app: DystopoApp, r: PackSet.Region): OldGraph? = graphFile(r.osm!!.file).let { f ->
        RoutePieces.old(f, stampOf(r)) { OldGraph.open(f, RoutePieces.own(app, zoomOf(r)) { it.copy == r.osmId }) { current(it, r) } }
    }

    /** T578b: the packs' graphs from before there were pieces, each with what tells the pack's own copy in a block. */
    fun olds(app: DystopoApp): List<Pair<OldGraph, (HeldPart) -> Boolean>> = regions(app).filter { zoomOf(it) >= PartitionedGraphBuild.ZOOM && graphFile(it.osm!!.file).isFile }
        .mapNotNull { r -> oldGraph(app, r)?.let { g -> g to { p: HeldPart -> p.copy.id == r.osmId } } }

    /** T578b: the graphs of the [SHALLOW] packs, without the blocks a map or an area with roads of its own lies over. */
    fun wides(app: DystopoApp): List<PieceNet> = regions(app).filter { zoomOf(it) < PartitionedGraphBuild.ZOOM }.mapNotNull { oldGraph(app, it) }
        .let { l -> if (l.isEmpty()) emptyList() else detailed().let { d -> l.map { PieceNet.wide(it).outside(d) } } }

    /** T578a: those of the packs in use over block [s]. */
    fun oldGraphs(app: DystopoApp, s: Square): List<OldGraph> = regions(app).filter { zoomOf(it) >= PartitionedGraphBuild.ZOOM && graphFile(it.osm!!.file).isFile }.mapNotNull { oldGraph(app, it) }.filter { it.has(s) }

    private fun regionOf(app: DystopoApp, s: State): PackSet.Region = app.tiles.packs.regions.firstOrNull { it.osm?.file?.path == s.vector.path } ?: run { stop(s); throw Cancelled() }

    /** T578a: whether the pack's pieces were all there for its own tiles once ([AreaRouting.BuildMark.BUILT]). */
    private fun wasBuilt(s: State): Boolean = readMark(s.file).let { it != null && it.word == AreaRouting.BuildMark.BUILT && it.stamp == s.stamp && it.format == AreaRouting.GRAPH_FORMAT }

    private fun look(app: DystopoApp, s: State, squares: List<Square>, old: OldGraph?): PieceNet {
        val copy = regionOf(app, s).osmId
        return RoutePieces.net(app, squares, old) { it.copy.id == copy }
    }

    /** T578a: what there is of the pack's pieces, on [RoutePieces.looker]: routes have it at once, whoever builds meanwhile. */
    private fun lookUp(app: DystopoApp, s: State, rebuild: Boolean): RoutePieces.Looked {
        val t0 = SystemClock.elapsedRealtime()
        val region = regionOf(app, s)
        val z = zoomOf(region)
        s.seen = RoutePieces.seen(app) // before anything is read
        if (z < PartitionedGraphBuild.ZOOM) {
            val old = oldGraph(app, region) // one that does not open, or is of other archives, is left there: nothing can build it again
            s.net = old?.let { PieceNet.wide(it) }
            s.status = SHALLOW
            s.answers.countDown()
            s.decided.countDown()
            Log.i(TAG, "routes for ${s.pack}: its tiles end at z$z, no block to route on" + if (old != null) "; the graph from before the pieces answers" else "")
            return RoutePieces.Looked(z, emptyList(), old, emptyList(), SystemClock.elapsedRealtime() - t0).also { s.lookMs = it.ms }
        }
        val squares = RoutePieces.squares(z, region.osm!!.ids(z).asSequence())
        s.total = squares.size
        val old = if (rebuild) null else oldGraph(app, region)
        val lacking = if (rebuild) squares else RoutePieces.lacking(app, squares)
        if (!rebuild) look(app, s, squares, old).takeIf { it.files.isNotEmpty() }?.let { s.net = it; s.answers.countDown() }
        return RoutePieces.Looked(z, squares, old, lacking, SystemClock.elapsedRealtime() - t0).also { s.lookMs = it.ms }
    }

    /**
     * T578a: brings the pieces of the pack's blocks up to date ([RoutePieces]), as [AreaRouting] does an area's: current ones were
     * looked up ([lookUp]); its graph file, from before there were pieces or shipped with it (T189), answers since then and is taken
     * over; the rest are built, each admitted by the heap guard (T149) and in a build turn of its own.
     */
    private fun pieces(app: DystopoApp, s: State, looked: RoutePieces.Looked, rebuild: Boolean, force: Boolean) {
        val t0 = SystemClock.elapsedRealtime()
        s.status = "loading"
        val squares = looked.squares
        if (rebuild) squares.forEach { RoutePieces.store.remove(it) }
        val mark = readMark(s.file)
        val built = !rebuild && wasBuilt(s)
        var old = looked.old
        s.first = !rebuild && mark == null && !s.file.isFile // T578b: no build of it ever ended, nor is there a graph of it from before
        if (old == null && s.file.isFile) s.file.delete() // of other archives, or older than version 8: nothing to take over
        fun look() = look(app, s, squares, old)
        val run = RoutePieces.run(app, object : PieceRun.Work {
            override fun checkpoint() = checkpoint(s)
            override fun begin(q: Square) { RouteAsk.yieldTo { stopPoint(s) }; checkpoint(s); if (AreaRouting.holdMs > 0) Thread.sleep(AreaRouting.holdMs); checkpoint(s) } // T473's test hold
            override fun admit(q: Square, size: Sizes) {
                s.sizes = s.sizes?.plus(size) ?: size
                s.size = s.sizes?.whole
                RoutePieces.admit(s.buildName, q, size, force)?.let { s.guard = it }
                s.decided.countDown()
            }
            override fun turn(block: () -> Unit) = HeapGuard.buildTurn(block)
            override fun built(q: Square, piece: PartitionedGraphBuild.Piece?, ms: Long) { s.piecesBuilt.incrementAndGet(); RoutePieces.noteBuilt(q, ms) }
            override fun adopted(q: Square, ms: Long) { s.piecesAdopted.incrementAndGet(); RoutePieces.noteAdopted(ms) }
            override fun fetched(q: Square, ms: Long) { s.piecesFetched.incrementAndGet(); RoutePieces.noteFetched(q, ms) }
            override fun again(q: Square, why: java.io.IOException) = RoutePieces.noteAgain(s.buildName, q, why)
        })
        val lacking = squares.filter(run::lacks)
        val skip = if (rebuild) emptyMap() else RoutePieces.leftOut(app, s.pack, squares, s.failure)
        var faults = emptyMap<Square, PieceRun.Fault>()
        s.done = squares.size - lacking.size
        if (old != null && skip.isEmpty() || lacking.any { it !in skip }) {
            s.rebuildReason = when { rebuild -> "requested"; old != null -> "a graph from before the pieces"; built || s.done > 0 -> "stale (the map's tiles changed)"; else -> "missing" }
            // T559: a build the user cancelled waits for a route there ([releaseCancel]); any other is asked of the notified stage
            if (!rebuild && mark?.let { it.word == AreaRouting.BuildMark.CANCELLED && it.stamp == s.stamp } == true) throw Cancelled()
            GraphBuilds.last = s
            GraphBuilds.askUnlessWatched(s.buildId, "routes of ${s.buildName} not current at their load")
            // What there is answers while the rest is brought up to date.
            fun answer() { look().takeIf { it.files.isNotEmpty() && old != null }?.let { s.net = it; s.answers.countDown() } }
            checkpoint(s)
            // T189: a graph shipped with the pack (downloading with it, or offered by the server for these archives) is waited for
            // and taken over instead of a build; none, a mismatch or a stall falls back to building (ADR 0049).
            if (!rebuild && old == null && !built && !FileAreas.isMount(s.pack) && RouteSession.shippedGraphs.awaitShipped(s.pack, s.vector, s.dem) { p -> stopPoint(s); s.status = "downloading"; s.download = p }) {
                old = oldGraph(app, regionOf(app, s))
                if (old == null) s.rebuildReason = "the shipped graph did not match the archives"
                answer()
            }
            s.status = "building"
            HeapGuard.watch("graph").use { w ->
                s.heapStartBytes = w.startBytes
                try {
                    faults = run.all(old, squares, skip.keys) { s.done++ }
                } finally {
                    s.peakHeapBytes = w.peakBytes
                }
            }
            s.buildMs = SystemClock.elapsedRealtime() - t0
        } else {
            s.loadMs = SystemClock.elapsedRealtime() - t0
        }
        val net = look()
        val out = skip.filterKeys(run::lacks) + faults
        if (out.isNotEmpty()) {
            stopPoint(s)
            if (net.files.isNotEmpty()) s.net = net
            throw RoutePieces.Broken(out, faults.keys, squares.size)
        }
        synchronized(s) {
            if (!keepsBuild(s.cancelled, inUse(s), archiveThere(s))) { if (!s.cancelled) s.stopped = true; throw Cancelled() }
            writeMark(s.file, s.stamp, AreaRouting.BuildMark.BUILT)
        }
        s.done = squares.size
        s.nodes = net.nodes
        s.edges = net.edges
        s.net = net
        s.status = "ready"
        Log.i(TAG, "routes for ${s.pack}: ${net.files.size} pieces, ${s.nodes} nodes; built ${s.piecesBuilt}, taken over ${s.piecesAdopted}, from the server ${s.piecesFetched}, in ${SystemClock.elapsedRealtime() - t0} ms (heap peak ${(s.peakHeapBytes ?: 0) shr 20} MB)")
    }

    /** T578a (debug, `POST /areas/fixture/old-graph?pack=`): pack [name]'s graph as the last release left it: one file of version 8, no mark, no piece. */
    @Synchronized
    fun oldGraph(app: DystopoApp, name: String): Long? {
        val r = regions(app).firstOrNull { it.name == name } ?: return null
        val f = graphFile(r.osm!!.file)
        val g = FileRangeSource(r.osm.file).use { src ->
            val dem = r.dem?.let { d -> DemPyramid(d.header.minZoom, d.header.maxZoom, TileService.demDecoder(), cacheTiles = 32) { z, x, y -> d.tile(z, x, y) } }
            RoutingGraphBuilder(dem?.let { DemElevation(it) }, r.dem?.header?.let { RoutingGraphBuilder.fingerprint(it) }.orEmpty())
                .build(PmtilesReader.open(src, mapOf(Compression.GZIP to gunzip)), r.osm.file.name, System.currentTimeMillis())
        }
        states.remove(r.osm.file.path)?.let { s -> stop(s); s.net?.files?.keys?.forEach { RoutePieces.store.remove(it) }; close(s) }
        markFile(f).delete()
        AreaGraphFiles.write(f, RoutePieces.oldFile(g))
        return f.length()
    }

    /** Thrown when no graph near the route is ready within the wait. */
    class NotReady(
        val state: State?,
        /** T578b: the ask for its pieces still at work; else how their building [ended], where held ground at an end has none. */
        val ask: RouteAsk.State? = null, val ended: GraphBuilds.End? = null,
    ) : Exception("routing graph not ready")

    /**
     * The trail network as a [Router] over every pack whose box comes within [NEAR_M] of [points] (all
     * packs when there are none), waiting up to [waitMs] for their graphs to load or build. Packs whose
     * graph failed are left out; throws [NotReady] when none is ready.
     */
    fun router(waitMs: Long, points: List<Pair<Double, Double>> = emptyList()): Router = network(waitMs, points).router

    /** T559: a route's network: its [router], the areas' [selection] made for it, and the pack an end lies in whose graph still builds. */
    private class Network(
        val router: Router, val selection: AreaRouting.Selection?, val building: State?, val uncovered: Set<Int> = emptySet(),
        /** T578b: what the router finds its pieces with, the ask for what the route lacks that is still at work, and the holes on its way ([RouteBlocks.way]). */
        val finder: PieceFinder? = null, val ask: RouteAsk.State? = null, val holes: List<Square> = emptyList(),
        /** T578b: how the building of the pieces at its ends ended, where it is over and one is missing. */
        val ended: GraphBuilds.End? = null,
        /** T578b: the blocks with no piece that the last route's search came to ([MetGaps]); none when the server planned it. */
        val met: () -> List<MetGaps.Gap> = { emptyList() },
        /** T578c: all those that a better route than the last one could run through ([MetGaps.left]); null when that is not known, or the server planned it. */
        val left: () -> List<MetGaps.Gap>? = { null },
        /** T578b: whether the user's server planned the last route: what the phone's pieces lack is then no matter. */
        val remote: () -> Boolean = { false },
        /** T578d: the join over the major roads that the last route was asked of; null when the phone's network or the server answered. */
        val crossed: () -> LongRoutes.Joined? = { null },
    )

    /**
     * T559, pure (`GraphBuildsTest`): whether a plan's failure for [reason] is the missing network's: a pack still building holds the
     * ends [uncovered] (0 the start, 1 the end) and no other network does. Any other failure keeps its own reason.
     */
    fun buildIsCause(reason: RouteFailure, uncovered: Set<Int>): Boolean = when (reason) {
        RouteFailure.START_OFF_NETWORK -> 0 in uncovered
        RouteFailure.END_OFF_NETWORK -> 1 in uncovered
        RouteFailure.NOT_CONNECTED, RouteFailure.EMPTY_GRAPH, RouteFailure.REMOTE_UNAVAILABLE -> uncovered.isNotEmpty()
        else -> false
    }

    /**
     * T578b, pure (`GraphBuildsTest`): how the building of a route's pieces ended where one at its end is missing still: [cancelled] by the
     * user, [refused] the memory, else as its last ask did ([status], null: nothing was asked). A `ready` one lacks a block that failed.
     */
    fun endedWithout(cancelled: Boolean, status: String?, refused: Boolean): GraphBuilds.End =
        if (cancelled) GraphBuilds.End.CANCELLED else if (refused) GraphBuilds.End.REFUSED
        else GraphBuilds.endOf(status ?: "error")?.takeIf { it != GraphBuilds.End.READY } ?: GraphBuilds.End.FAILED

    /**
     * T578b: all that a route is planned on, but its ends and its mode ([ReplanWait.step] sees to those): equal before a plan and
     * later, and the same route comes out of another plan. The tiles, pieces and faults ([RoutePieces.standing]), the graphs open
     * besides them, and each setting a plan reads. Read before the plan: what comes while it runs is then a change.
     */
    fun standing(): List<Any?> = RoutePieces.standing(DystopoApp.instance) + listOf(
        AreaRouting.opened(), AreaRouting.Roads.state?.archive, states.mapValues { it.value.net },
        AppSettings.server, AppSettings.routeSnapM, AppSettings.drivePreference, AppSettings.busyRoads, AppSettings.units, guardMaxBytes,
    )

    /**
     * T578c, pure (`GraphBuildsTest`): whether two [standing]s have the same tiles and settings, whatever pieces came between them. Else
     * what the plans of a route found out about it ([RouteSteps.Course]) holds no more.
     */
    fun sameGround(a: Any?, b: Any?): Boolean {
        fun of(s: Any?) = (s as? List<*>)?.let { l -> (l.firstOrNull() as? RoutePieces.Seen)?.let { it.tiles to it.generation } to l.takeLast(SETTINGS) }
        return of(a).let { it?.first != null && it == of(b) }
    }

    /** How many settings end a [standing]. */
    private const val SETTINGS = 6

    /** T559: a plan's answer with what it was planned on, so the caller never reads another plan's ([AreaRouting.last]). */
    class Planned(
        val result: RouteResult, val selection: AreaRouting.Selection? = null, building: State? = null, private val uncovered: Set<Int> = emptySet(),
        /** T578b: the ask still at work for this route's pieces; whether a piece it ran on, or failed on, is of tiles that have changed since; and whether it does without pieces nobody builds. */
        val ask: RouteAsk.State? = null, val changed: Boolean = false, unbuilt: Boolean = false,
        /** The changed blocks a download at work goes on changing, by its area ([RouteSteps.Outcome.loading]). */
        val loading: Map<Square, String> = emptyMap(),
        /** How the building of its ends' pieces ended without one of them, or null ([Network.ended]). */
        val ended: GraphBuilds.End? = null,
        /** How often blocks its searches met were asked for, with the plans before, and what came of it ([RouteSteps.Course]). */
        val course: RouteSteps.Course = RouteSteps.Course(),
        /** A block without a piece lies nearer to an end than the network it was planned on ([RouteStop.beside]). */
        val beside: Boolean = false,
        /** The user's server planned the route that was found ([Network.remote]). */
        remote: Boolean = false,
        /** T578d: the last plan ended for want of memory ([RouteSteps.Outcome.short]). */
        val short: Boolean = false,
    ) {
        /** T578b: it does without a piece nobody builds, on its way or at an end ([AreaRouting.Selection.unbuilt]); never so of a server's route. */
        val unbuilt: Boolean = !remote && (unbuilt || beside || selection?.unbuilt == true)

        /** The id ([GraphBuilds]) of the pack an end lies in whose graph was still building past the wait, or null. */
        val packBuilding: String? = building?.buildId
        val packName: String? = building?.buildName

        /** Whether that build is why the plan failed ([buildIsCause]). */
        val buildIsCause: Boolean get() = packBuilding != null && result is RouteResult.Failed && buildIsCause(result.reason, uncovered)

        /** The area an end left for a disc because its graph was still building past the wait, or null. */
        val areaBuilding: Areas.Record? get() = selection?.takeIf { it.building }?.ends?.firstOrNull { it.why == "building" }?.area
    }

    /**
     * T578b: a route ([points] its two ends, [travel] its mode) asks in its [plan] for what it lacks: the pieces at its ends, waited for;
     * then those missing on the way ([RouteBlocks.way]), waited for or not ([RouteBlocks.awaits]). A place or a track asks for nothing
     * and takes what there is. [checked]: blocks to look at for changes before their piece answers.
     */
    private fun network(waitMs: Long, points: List<Pair<Double, Double>>, asks: Boolean = true, travel: TravelMode? = null, checked: Set<Square> = emptySet(), plan: RouteAsk.Plan? = null): Network {
        val app = DystopoApp.instance
        val route = plan != null && points.size == 2
        if (points.size == 2 && asks) releaseCancel(app, points) // T559: a route asks again for what the user cancelled there
        val primary = ensure()
        val wanted = states.values.filter { it.near(points, NEAR_M) }.ifEmpty { listOfNotNull(primary) }
        val deadline = SystemClock.elapsedRealtime() + waitMs
        fun left() = (deadline - SystemClock.elapsedRealtime()).coerceAtLeast(0)
        val ends = if (points.size >= 2) listOf(points.first(), points.last()) else points
        val around = ends.map { (la, lo) -> RouteBlocks.near(la, lo, AppSettings.routeSnapM.toDouble()) }
        val exact = checked + around.flatten()
        var finder = RoutePieces.finder(app, exact)
        var ask: RouteAsk.State? = null
        fun missing() = around.flatten().distinct().filter { finder.at(it).missing }
        fun ended(): GraphBuilds.End? = if (plan == null || !route || ask?.busy == true) null else missing().takeIf { it.isNotEmpty() }?.let { m -> endedWithout(plan.cancelled, ask?.status, m.any { it in plan.refused }) }
        fun anything() = (if (points.isEmpty()) states.values.any { it.net != null } else points.size > 2 && RouteBlocks.along(points).any(finder::has) || points.size <= 2 && around.flatten().any(finder::has))
        if (route) {
            if (missing().isNotEmpty() && awaitShipped(wanted, points, deadline)) finder = RoutePieces.finder(app, exact)
            missing().takeIf { it.isNotEmpty() }?.let { m ->
                ask = RouteAsk.ask(m, plan!!)?.also { RouteAsk.await(it, left()) }
                finder = RoutePieces.finder(app, exact)
            }
        } else if (!anything()) {
            for (s in wanted) s.await(left())
            finder = RoutePieces.finder(app, exact)
        }
        // T432 (ADR 0073, layer A): an end in no pack's box but in an area kept as tiles routes on the area's pieces, or
        // on an end disc where they are too large or still to come (AreaRouting's precedence: a pack, then the area's A, then a disc).
        val area = if (ends.isEmpty()) null else AreaRouting.select(app, ends, left(), asks, finder::has) { la, lo ->
            finder.at(RouteBlocks.at(la, lo)).let { it.file != null && regionAt(app, la, lo) != null && (it.held || AreaRouting.areaAt(app, la, lo) == null) }
        }
        fun whole(i: Int) = area?.ends?.getOrNull(i)?.layer.let { it == "pack" || it == "area" }
        val building = wanted.firstOrNull { s -> s.busy && ends.indices.any { i -> !whole(i) && s.holds(ends[i]) } } // T559
        // T559: the ends the pack still building holds and no whole network does (a disc near an end is not one)
        val uncovered = if (building == null) emptySet() else ends.indices.filter { i -> building.holds(ends[i]) && !whole(i) }.toSet()
        val archives = area?.archives.orEmpty()
        val server = remote()
        if (archives.isEmpty() && !anything()) {
            // T77: no pack here (or none on the device): the server plans it when one is set.
            if (server != null) return Network(Measured(FallbackRouter(null, server) { _, _ -> false }), area, building, uncovered, remote = { true })
            throw NotReady(wanted.firstOrNull { it.status != "error" } ?: wanted.firstOrNull() ?: primary, ask?.takeIf { it.busy }, ended())
        }
        var connected = true
        var holes = emptyList<Square>()
        if (route && whole(0) && whole(1) && archives.isEmpty() && around.all { finder.at(it.first()).held }) {
            val within = detailed() // cheap, and wide enough: it saves asking each block between two maps far apart
            fun way() = RouteBlocks.way(around[0].first(), around[1].first(), within) { finder.at(it) }.also { connected = it.connected; holes = it.holes }
            way()
            if (holes.isNotEmpty() && ask?.busy != true) RouteAsk.ask(holes, plan!!)?.let { a ->
                ask = a
                if (RouteBlocks.awaits(travel == TravelMode.DRIVE, connected, a.total, left())) {
                    RouteAsk.await(a, left())
                    finder = RoutePieces.finder(app, exact + holes)
                    way()
                }
            }
        }
        // T472 (item 5): a search with an end on an area's graph settles up to the area's limit, held under the heap guard.
        val met = MetGaps().takeIf { route }
        val router = localRouter(archives, finder, AppSettings.drivePreference, settleLimit(area), met)
        // T448 (ADR 0073): ends on different maps, or an end on none, route across the major roads ([LongRoutes]).
        val local = if (ends.size != 2) router else LongRoutes.of(
            router, ends,
            ends.indices.map { i ->
                val e = area?.ends?.getOrNull(i)
                if (e == null || e.archive != null || !whole(i)) return@map e?.let(AreaRouting::endMap)
                val (name, box) = e.area?.let { it.name to it.area.bounds.let { b -> doubleArrayOf(b.minLon, b.minLat, b.maxLon, b.maxLat) } }
                    ?: regionAt(app, e.lat, e.lon)?.let { it.name to it.osm!!.header.let { h -> doubleArrayOf(h.minLon, h.minLat, h.maxLon, h.maxLat) } } ?: return@map null
                LongRoutes.pieceMap(name, box, finder, around[i].take(1))
            },
            area?.ends?.map { e -> e.area?.let { LongRoutes.AREA_KEY + it.id } ?: if (e.layer == "pack") "pack:${regionAt(app, e.lat, e.lon)?.name}" else null } ?: listOf(null, null),
            connected && whole(0) && whole(1) && archives.isEmpty(), deadline, met, plan?.heap ?: LongRoutes.heap(),
        )
        val busy = ask?.takeIf { it.busy }
        // T578c: over blocks that are held or have a graph, so for a walk or a bike route no more than the phone's own and those beside them; never asked for a drive ([RouteStop.left]).
        fun allLeft() = met?.left(passes = { x, y -> finder.at(Square(x, y)).let { it.held || it.file != null } }) { x, y -> finder.at(Square(x, y)).missing }
        fun crossed() = (local as? LongRoutes.Joined)?.takeIf { it.crossed } // T578d
        if (server == null) return Network(Measured(local), area, building, uncovered, finder, busy, holes, ended(), met = { met?.gaps.orEmpty() }, left = ::allLeft, crossed = ::crossed)
        val boxes = states.values.map { it.bounds }
        val either = FallbackRouter(LongRoutes.Held(local), server) { lat, lon -> boxes.any { b -> lon in b[0]..b[2] && lat in b[1]..b[3] } || AreaRouting.covers(lat, lon) }
        val byServer = { either.lastRemote?.get("found") == true }
        return Network(Measured(either), area, building, uncovered, finder, busy, holes, ended(), met = { if (byServer()) emptyList() else met?.gaps.orEmpty() }, left = { if (byServer()) null else allLeft() }, remote = byServer, crossed = { if (byServer()) null else crossed() })
    }

    private fun State.holds(p: Pair<Double, Double>): Boolean = p.second in bounds[0]..bounds[2] && p.first in bounds[1]..bounds[3]

    /** T578b: with a server set, a pack an end lies in may get its graph from there (T189): its answer is waited for, before pieces are built. True when it was waited for. */
    private fun awaitShipped(wanted: List<State>, ends: List<Pair<Double, Double>>, deadline: Long): Boolean {
        if (remote() == null) return false
        val at = wanted.filter { s -> ends.any { s.holds(it) } }
        fun comes(s: State) = s.net == null && s.status in listOf("queued", "loading", "downloading")
        if (at.none(::comes)) return false
        while (at.any(::comes) && SystemClock.elapsedRealtime() < deadline) Thread.sleep(100)
        return true
    }

    /**
     * The packs' own router. T102: descriptions and messages in the units preference. T282: Plan drives for (least time on
     * the drive search; quicker planning on the node search). T285: least fuel on the drive search with the fuel metric.
     */
    private fun localRouter(archives: List<GraphTileArchive>, finder: PieceFinder, preference: DrivePreference, maxSettled: Int = MAX_SETTLED, met: MetGaps? = null): TileRouter =
        TileRouter(
            TiledGraph(archives, tileCache, find = finder, lacking = { x, y -> finder.at(Square(x, y)).missing }), driveOverlay, maxSettled = maxSettled, units = AppSettings.units,
            minDistanceM = overlayMinM, driveTurns = preference.turns, metric = preference.metric,
            keepTrace = io.github.jasondorjeshort.dystopo.app.BuildConfig.DEBUG, // T290: `GET /route?breakdown=1`; a release build keeps none
            roadNames = ::roadNames, // T476
            busy = AppSettings.busyRoads, // T526: Busy roads, read per plan (the planner, reroutes, the avoided-road check)
            met = met, // T578b
        )

    /**
     * T476: a road-name lookup for one plan's turn directions ([RoadNames]): the `transportation_name` lines of the vector
     * tiles on the phone, from the maps (packs) that hold the tile, else the online tile cache, where the areas kept as tiles
     * and the browsed map keep theirs (every source's key prefixes, [Areas.keyPrefixes]); tile reads bounded per plan. Read
     * on the planning thread. [lastRoadNames] keeps the last one's counters (`GET /route/status` `roadNames`).
     */
    fun roadNames(): io.github.jasondorjeshort.dystopo.routing.RoadNameLookup? {
        val app = DystopoApp.instance
        val packs = runCatching { app.tiles.packs }.getOrNull()?.takeIf { it.regions.isNotEmpty() }
        val held = runCatching { io.github.jasondorjeshort.dystopo.app.online.OnlineService.get(app).heldReader }.getOrNull()
        val prefixes = runCatching { io.github.jasondorjeshort.dystopo.app.areas.Areas.run { io.github.jasondorjeshort.dystopo.areas.AreaManifest.ROUTE_OSM.let { keyPrefixes(it) + io.github.jasondorjeshort.dystopo.app.online.BothStores.any(it) } } }.getOrDefault(emptyList())
        if (packs == null && (held == null || prefixes.isEmpty())) return null
        val ext = io.github.jasondorjeshort.dystopo.app.search.AreaTiles.EXT
        val tiles = io.github.jasondorjeshort.dystopo.routing.RoadNameTiles { z, x, y ->
            packs?.let { app.leaseTiles().use { app.tiles.packs.osmCandidates(z, x, y).firstNotNullOfOrNull { it.tile(z, x, y) } } } // T578b: from the maps as they are open now: switching one closes those the plan began with
                ?: held?.let { h -> h.settled { prefixes.firstNotNullOfOrNull { p -> h.read(p, z, x, y, ext) } }?.let { io.github.jasondorjeshort.dystopo.app.online.OnlineFetcher.gunzipIfNeeded(it) } }
        }
        return io.github.jasondorjeshort.dystopo.routing.RoadNames(tiles).also { lastRoadNames = it }
    }

    /** T476: the last plan's road-name lookup, for its counters. */
    @Volatile var lastRoadNames: io.github.jasondorjeshort.dystopo.routing.RoadNames? = null
        private set

    /** T472: the settle limit of a route whose selection [area] puts an end on an area's graph ([AreaRouting.areaMaxSettledNow]), else [MAX_SETTLED]. */
    private fun settleLimit(area: AreaRouting.Selection?): Int =
        if (area?.ends?.any { it.layer == "area" } == true) AreaRouting.areaMaxSettledNow().also { lastSettleLimit = it } else MAX_SETTLED.also { lastSettleLimit = it }

    /** T472: the settle limit the last route's search had (`GET /route/status` `settleLimit`). */
    @Volatile var lastSettleLimit: Int? = null
        private set

    /**
     * T290, `GET /route?breakdown=1`: [plan]'s cost table ([TileRouter.price], `state` `ready`), or `state` `unavailable`
     * with the `reason` when it has no steps: restored from the session file, planned by a server, or no drive.
     */
    fun breakdownJson(plan: io.github.jasondorjeshort.dystopo.routing.PlannedRoute?): Map<String, Any?> {
        if (plan == null) return linkedMapOf("state" to "unavailable", "reason" to "no route")
        val trace = plan.trace ?: return linkedMapOf("state" to "unavailable", "reason" to io.github.jasondorjeshort.dystopo.routing.RoutePrice.unavailableReason(plan))
        val t0 = System.nanoTime()
        return runCatching { trace.router.price(plan).json() }.fold(
            { linkedMapOf<String, Any?>("state" to "ready", "ms" to (System.nanoTime() - t0) / 1_000_000) + it },
            { linkedMapOf("state" to "error", "reason" to (it.message ?: it.toString())) },
        )
    }

    /**
     * T285 (ADR 0063 Decision 7): the least-time drive between the ends of a least-fuel plan, on the packs on the device only
     * (never the server), for the card's comparison: the same ends and snap as the first plan, the graphs it used already
     * loaded (waits at most [waitMs]). Not counted as the last route (`lastRoute` stays the shown one's).
     */
    fun planLeastTime(fromLat: Double, fromLon: Double, toLat: Double, toLon: Double, waitMs: Long = 2_000, snapM: Double = AppSettings.routeSnapM.toDouble()): RouteResult {
        return RouteSteps.overGone { // T578b: on new pieces when one is built anew under it
            val (finder, area) = again(listOf(fromLat to fromLon, toLat to toLon), waitMs)
            val archives = area?.archives.orEmpty()
            if (archives.isEmpty() && !finder.has(fromLat, fromLon) && !finder.has(toLat, toLon)) throw NotReady(null)
            localRouter(archives, finder, DrivePreference.TIME, settleLimit(area)).route(fromLat, fromLon, toLat, toLon, TravelMode.DRIVE, maxSnapM = snapM, name = "Least time")
        }
    }

    /** What a route between [ends] was planned on, for a second look at it: its pieces, and the ends' area graphs or discs (T432: kept from the plan, so nothing is built again). */
    private fun again(ends: List<Pair<Double, Double>>, waitMs: Long): Pair<PieceFinder, AreaRouting.Selection?> {
        val app = DystopoApp.instance
        val finder = RoutePieces.finder(app, ends.map { (la, lo) -> RouteBlocks.at(la, lo) }.toSet())
        return finder to runCatching { AreaRouting.select(app, ends, waitMs, asks = false, has = finder::has) { la, lo -> finder.has(la, lo) && regionAt(app, la, lo) != null } }.getOrNull()
    }

    /**
     * T480: the closed road [p] avoided ([io.github.jasondorjeshort.dystopo.routing.Avoided.find]) on the graphs on the device
     * its ends were planned on (packs and areas, as [planLeastTime] gathers them: nothing is built again), for the route card
     * after it shows [p]; never a server's route or one with an end on a disc (`skipped-disc`). Blocking; off the main thread.
     */
    fun avoidedCheck(p: io.github.jasondorjeshort.dystopo.routing.PlannedRoute, fromLat: Double, fromLon: Double, toLat: Double, toLon: Double, waitMs: Long = 2_000): io.github.jasondorjeshort.dystopo.routing.Avoided.Check {
        val t0 = SystemClock.elapsedRealtime()
        fun skipped(why: String) = io.github.jasondorjeshort.dystopo.routing.Avoided.Check("skipped-$why", null, null, 0, p.expanded, SystemClock.elapsedRealtime() - t0)
        io.github.jasondorjeshort.dystopo.routing.Avoided.skip(p)?.let { return skipped(it) }
        return RouteSteps.overGone { // T578b: as [planLeastTime]
            val (finder, area) = again(listOf(fromLat to fromLon, toLat to toLon), waitMs)
            if (area?.ends?.any { it.layer == "disc" } == true) return@overGone skipped("disc") // a fallback route
            val archives = area?.archives.orEmpty()
            if (archives.isEmpty() && !finder.has(fromLat, fromLon) && !finder.has(toLat, toLon)) return@overGone skipped("no-graph")
            val keep = lastRoadNames // the shown plan's counters stay in `GET /route/status`
            val names = roadNames()
            lastRoadNames = keep
            io.github.jasondorjeshort.dystopo.routing.Avoided.find(localRouter(archives, finder, AppSettings.drivePreference), p, names, clock = { SystemClock.elapsedRealtime() })
        }
    }

    /**
     * T102: the junctions of the packs on the device near [points] for turn directions along a line planned earlier (a
     * kept trip, a saved route), waiting at most [waitMs] for their graphs; null when no pack near it is ready.
     */
    fun localJunctions(points: List<Pair<Double, Double>>, waitMs: Long = 2_000): io.github.jasondorjeshort.dystopo.routing.JunctionSource? =
        runCatching { router(waitMs, points).junctions }.getOrNull()

    /**
     * T187: the water along [points] from the vector packs on the device ([RouteWater]: no graph needed, one cache keyed by
     * the line and the pack set), waiting at most [waitMs]; null with the `waterAlongRoute` setting off or on a timeout.
     */
    fun waterAlong(points: List<io.github.jasondorjeshort.dystopo.model.RoutePoint>, waitMs: Long = 10_000): RouteWater.Result? = RouteWater.await(points, waitMs)

    /** Keeps the memory figures of the last route found, for `/route/status`. */
    private class Measured(private val inner: Router) : Router by inner {
        override fun route(
            fromLat: Double, fromLon: Double, toLat: Double, toLon: Double, mode: TravelMode, maxSnapM: Double, name: String, ids: UuidGenerator,
        ): RouteResult = inner.route(fromLat, fromLon, toLat, toLon, mode, maxSnapM, name, ids).also { r ->
            if (r is RouteResult.Found) lastRoute = r.plan.memory
        }
    }

    /**
     * Plans a route over the packs near its ends (blocking; call off the main thread). T57: ends snap within
     * [snapM] (the `routeSnapM` setting), and an off-network failure names the nearest trail ([OffNetwork]).
     * T108: crow is the straight line with the active DEM pack's heights ([io.github.jasondorjeshort.dystopo.routing.Crow]),
     * no graph and no wait, so it works on a phone with no vector pack at all.
     */
    fun plan(fromLat: Double, fromLon: Double, toLat: Double, toLon: Double, mode: TravelMode, name: String, waitMs: Long, snapM: Double = AppSettings.routeSnapM.toDouble()): RouteResult =
        planned(fromLat, fromLon, toLat, toLon, mode, name, waitMs, snapM).result

    /** T559: [plan] with the selection it was planned on ([Planned]). [asks] false: a re-plan of the app's own, which leaves a build the user cancelled alone. [before]: how far the plans before it came with this route ([RouteSteps.Course]). */
    fun planned(fromLat: Double, fromLon: Double, toLat: Double, toLon: Double, mode: TravelMode, name: String, waitMs: Long, snapM: Double = AppSettings.routeSnapM.toDouble(), asks: Boolean = true, before: RouteSteps.Course = RouteSteps.Course()): Planned {
        if (mode == TravelMode.CROW) {
            val elevation = runCatching { io.github.jasondorjeshort.dystopo.app.trips.Trips.demSampler() }.getOrNull()
            return Planned(RouteResult.Found(io.github.jasondorjeshort.dystopo.routing.Crow.plan(fromLat, fromLon, toLat, toLon, elevation, name, units = AppSettings.units)))
        }
        // T465: a walk, hike or bike route between maps apart is refused before any graph is measured or built (only a drive
        // crosses). With a server set, an end beyond the maps is the server's to plan (T77), as before.
        if (mode != TravelMode.DRIVE && remote() == null) {
            val t0 = SystemClock.elapsedRealtime()
            val ends = listOf(fromLat to fromLon, toLat to toLon)
            val keys = ends.map { (la, lo) -> endKey(DystopoApp.instance, la, lo) }
            LongRoutes.footAcross(mode, ends, keys, AppSettings.units) { meet(ends) }?.let { f ->
                LongRoutes.lastFootAcross = linkedMapOf("mode" to mode.label, "maps" to keys, "apartM" to f.details["apartM"], "ms" to SystemClock.elapsedRealtime() - t0)
                return Planned(f)
            }
        }
        val app = DystopoApp.instance
        val deadline = SystemClock.elapsedRealtime() + waitMs
        fun left() = (deadline - SystemClock.elapsedRealtime()).coerceAtLeast(0)
        val ends = listOf(fromLat to fromLon, toLat to toLon)
        val plan = RouteAsk.Plan(asks)
        fun over(checked: Set<Square>) = network(left(), ends, asks, mode, checked, plan)
        val steps = object : RouteSteps.On<Network> { // T578b
            override fun network(checked: Set<Square>) = over(checked)
            override fun waiting(net: Network) = net.ask
            override fun route(net: Network) = LongRoutes.held(LongRoutes::free) { net.router.route(fromLat, fromLon, toLat, toLon, mode, maxSnapM = snapM, name = name) } // T578d
            override fun joined(net: Network, r: RouteResult) = net.finder?.let { f -> net.crossed()?.let { RouteStop.joined(r, it.pieces, f::at) } } // T578d
            // A drive that crossed the major roads is priced by time, whatever this one was to save.
            override fun gaps(net: Network, r: RouteResult) = net.finder?.let { RouteStop.gaps(r, net.met(), (r as? RouteResult.Found)?.plan?.join == null || AppSettings.drivePreference.metric == DriveMetric.TIME, it::at) }.orEmpty()
            override fun left(net: Network, r: RouteResult) = net.finder?.let { RouteStop.left(r, gaps(net, r), net.left, it::at) } // T578c
            override fun lacks(net: Network, blocks: Collection<Square>) = net.finder?.takeIf { !net.remote() }?.let { f -> blocks.filter { f.at(it).missing } }.orEmpty()
            override fun stands(was: Network, r: RouteResult.Found, now: Network) = was.finder?.let { a -> now.finder?.let { b -> RouteStop.stands(r, a::at, b::at) } } == true // T578d
            override fun soon(blocks: Collection<Square>) = blocks.size * RouteBlocks.PIECE_MS <= left()
            override fun check(net: Network, r: RouteResult): PieceFinder.Check? = net.finder?.let { p ->
                p.check(when (r) {
                    is RouteResult.Found -> RouteBlocks.along(r.plan.route.points.map { it.lat to it.lon })
                    is RouteResult.Failed -> RouteStop.looked(r, ends.flatMap { (la, lo) -> RouteBlocks.near(la, lo, snapM) })
                }.filter { p.at(it).held })
            }
            override fun ask(blocks: Collection<Square>) = RouteAsk.ask(blocks, plan)
            override fun await(s: RouteAsk.State) = RouteAsk.await(s, left())
        }
        val drive = listOf(mode, RouteBlocks.at(fromLat, fromLon), RouteBlocks.at(toLat, toLon)) // T578d
        val ground = standing()
        val course = if (asks && settledDrives.has(drive, ground, RoutePieces.store.count())) RouteSteps.Course(over = true) else before
        val out = try { RouteSteps(steps, asks, course).run() } finally { plan.close() }
        if (mode == TravelMode.DRIVE && out.result is RouteResult.Found) settledDrives.note(drive, out.settled, ground, RoutePieces.store.count())
        planSteps = if (asks) out.did else planSteps + out.did // T578c: the user's plan, and the card's own after it
        val net = out.net
        val beside = net.finder?.let { RouteStop.beside(out.result, fromLat to fromLon, toLat to toLon, snapM, it::at) } == true
        val f = out.result as? RouteResult.Failed ?: return Planned(out.result, net.selection, net.building, net.uncovered, out.ask, out.changed, net.holes.isNotEmpty() || out.gaps.isNotEmpty(), out.loading, course = out.course, beside = beside, remote = net.remote(), short = out.short)
        if (out.short) return Planned(f, course = out.course) // T578d: a build at work goes on, and the next plan finds its pieces; this answer names none, so nothing plans again for them: that would need more memory still
        val explained = OffNetwork.explain(net.router, f, fromLat to fromLon, toLat to toLon, snapM, AppSettings.ROUTE_SNAP_RANGE.last.toDouble(), AppSettings.units, mode)
        val finder = net.finder ?: return Planned(explained, net.selection, net.building, net.uncovered, out.ask, out.changed, loading = out.loading, ended = net.ended, course = out.course)
        val stopped = RouteStop.named(explained, finder::at, { s -> s in RoutePieces.leftOut(app, listOf(s)) }, { s -> s in plan.refused || RouteAsk.refused(s) }, { s -> s in out.ask?.blocks.orEmpty() }, ::nameNear, AppSettings.units, mode == TravelMode.DRIVE, out.gaps)
        return Planned(stopped, net.selection, net.building, net.uncovered, out.ask, out.changed, loading = out.loading, ended = net.ended, course = out.course, beside = beside)
    }

    /** T578d: the long drives that a plan need not try to better again. */
    private val settledDrives = DrivesSettled(::sameGround)

    /** T578c, `GET /route/status` `planSteps`: what the route planned last was planned and built in ([RouteSteps.Outcome.did]): `cost` of each plan (null: no route), `asked` pieces of each round, the `last` one named, `leftMs` the look for all that is left after a round that gained nothing. T578d: of a joined drive each plan has `straight` and `unbuilt` ([RouteSteps.Joined], the blocks counted) and each round its `rule` (1, 2 or 3, [RouteSteps]) and its `blocks`. */
    @Volatile private var planSteps: List<Map<String, Any?>> = emptyList()

    /** The nearest named place within [NAME_M] of a point, for where a route stops. */
    private fun nameNear(lat: Double, lon: Double): String? = runCatching {
        DystopoApp.instance.leaseTiles().use { io.github.jasondorjeshort.dystopo.routing.PlaceName.nearest(io.github.jasondorjeshort.dystopo.app.online.AreaReaders.vector(DystopoApp.instance.tiles), lat, lon, NAME_M)?.name }
    }.getOrNull()

    private const val NAME_M = 2_000.0

    /**
     * T465: the map an end lies on as the precedence reads it, before any graph is opened, measured or built: a pack whose box
     * holds it, else the area kept as tiles there ([AreaRouting.areaAt]), else (T578b) `beside` for held ground within
     * [LongRoutes.NEAR_M]; null for none.
     */
    private fun endKey(app: DystopoApp, lat: Double, lon: Double): String? =
        regionAt(app, lat, lon)?.let { "pack:${it.name}" } ?: AreaRouting.areaAt(app, lat, lon)?.let { LongRoutes.AREA_KEY + it.id }
            ?: "beside".takeIf { TiledGraph.around(lat, lon, LongRoutes.NEAR_M).let { (w, s, e, n) -> listOf(s to w, s to e, n to w, n to e, lat to w, lat to e, s to lon, n to lon) }.any { (la, lo) -> regionAt(app, la, lo) != null || AreaRouting.areaAt(app, la, lo) != null } }

    /** T578b: whether the maps' and areas' blocks lead from one end to the other ([detailed]: by their boxes and tiles, before any piece is looked at). */
    private fun meet(ends: List<Pair<Double, Double>>): Boolean {
        val held = detailed()
        val (a, b) = ends.map { (la, lo) -> RouteBlocks.near(la, lo, LongRoutes.NEAR_M) }
        return RouteBlocks.chain(a, b, held).let { it.found || it.gaveUp }
    }

    /**
     * Status for `/packs` and `/route/status`: the primary pack's graph state (or what is on disk when no
     * graph was used this session) at the top level, as before T76, plus every pack's under `packs`, the
     * tile cache and the last route's memory figures.
     */
    fun json(app: DystopoApp = DystopoApp.instance): Map<String, Any?>? {
        val regions = regions(app)
        // T432: with no pack, the areas kept as tiles route (their graphs, end discs and the last route's layers).
        if (regions.isEmpty()) return linkedMapOf("status" to "no-pack", "packs" to emptyList<Any>(), "tileCache" to tileCache.json(), "lastRoute" to lastRoute, "areaRouting" to AreaRouting.json(), "guardNow" to guardJson(app), "longRoutes" to LongRoutes.json(), "settleLimit" to lastSettleLimit, "planSteps" to planSteps) // T448; T472; T578c
        val each = regions.map { r ->
            states[r.osm!!.file.path]?.takeIf { it.matches(r) }?.json() ?: run {
                val f = File(r.osm.file.absoluteFile.parentFile, RoutingGraph.fileNameFor(r.osm.file.name))
                linkedMapOf("pack" to r.name, "status" to "idle", "file" to f.path, "bytes" to f.takeIf { it.isFile }?.length(), "decoder" to TileService.decoderName) + sourceJson(r.name, f) // T57; T189
            }
        }
        return LinkedHashMap(each.first()) + linkedMapOf(
            "packs" to each, "tileCache" to tileCache.json(), "lastRoute" to lastRoute,
            "driveOverlay" to driveOverlay.json(), "remote" to remoteJson(), // T77
            "guardNow" to guardJson(app), // T149
            "areaRouting" to AreaRouting.json(), // T432
            "longRoutes" to LongRoutes.json(), // T448: the last join
            "settleLimit" to lastSettleLimit, // T472
            "planSteps" to planSteps, // T578c
            "roadNames" to lastRoadNames?.json(), // T476
        )
    }

    /** T149: waits up to [ms] for [s] to be loaded, admitted, refused or failed (`POST /route/build` answers then). */
    fun awaitDecision(s: State, ms: Long) {
        s.decided.await(ms, TimeUnit.MILLISECONDS)
    }

    /**
     * T149, `POST /route/guard` and `GET /route/status` `guardNow`: the limit builds are compared with (the test's
     * [guardMaxBytes], else the heap free now) and, with [measure], each pack's build size and estimate read now.
     */
    fun guardJson(app: DystopoApp = DystopoApp.instance, measure: Boolean = false): Map<String, Any?> {
        val heap = HeapGuard.Heap.now()
        return linkedMapOf(
            "testMaxBytes" to guardMaxBytes, "spareBytes" to heap.spareBytes, "heapUsedBytes" to heap.usedBytes, "heapMaxBytes" to heap.maxBytes,
            "limitBytes" to (guardMaxBytes ?: heap.spareBytes), "margin" to RoutingGraphBuilder.ESTIMATE_MARGIN,
            "packs" to if (!measure) null else regions(app).map { r ->
                val f = r.osm!!.file
                val size = runCatching { FileRangeSource(f).use { src -> RoutingGraphBuilder.measure(PmtilesReader.open(src, mapOf(Compression.GZIP to gunzip)), f.length()) } }
                linkedMapOf("pack" to r.name, "size" to size.getOrNull()?.json(), "error" to size.exceptionOrNull()?.message)
            },
        )
    }

    /** T77: the server router: which server, how many requests, the last one (URL, status or error, ms). */
    fun remoteJson(): Map<String, Any?> = remote().let { r ->
        linkedMapOf("server" to r?.server, "requests" to r?.requests, "last" to r?.last)
    }

    /**
     * T49: the graph files of a vector archive, for deleting a pack: the current name and the pre-T49 one
     * (`<pack>-graph.idx`), whichever exist; T559: also its mark; T189: also a shipped graph's download part (`.part`) and a build's `.tmp`.
     */
    fun graphFiles(vector: File): List<File> {
        val dir = vector.absoluteFile.parentFile
        val name = RoutingGraph.fileNameFor(vector.name)
        return listOf(name, RoutingGraph.legacyFileNameFor(vector.name), "$name.part", "$name.tmp", name.removeSuffix(".idx") + ".mark").distinct().map { File(dir, it) }.filter { it.isFile }
    }

    /**
     * T49: drops the loaded graph of pack [name] (being deleted, or its graph file replaced by an imported or downloaded one). T559:
     * a build of it stops ([stop]), and with its archive gone no graph file, part or mark is left; one still waiting for the
     * shipped graph goes on and opens the file that came.
     */
    @Synchronized
    fun forget(name: String) {
        for ((k, s) in states) if (s.pack == name) {
            val gone = !s.vector.isFile
            if (gone || s.status in listOf("waiting", "building", "paused")) stop(s)
            states.remove(k)
            close(s)
            if (gone) synchronized(s) { graphFiles(s.vector).forEach { it.delete() } }
        }
        worker.execute { RoutePieces.sweep(DystopoApp.instance) } // T578a
        if (current?.pack == name) current = null
    }

    /** T76: packs whose box comes this close to a route's ends join its network. */
    const val NEAR_M = 5_000.0

    /**
     * T89: one search settles at most this many junctions on the phone (about 25 MB of search state); longer drives go to
     * the server. T281: a drive search on edge states stops at this times [Router.DRIVE_STATES_PER_JUNCTION] states
     * (1.5 million, about 44 MB at 26 bytes a state and 8 a node), with the same message.
     */
    const val MAX_SETTLED = 600_000

    /** T281, debug builds: drives this far apart (m) use the overlay (`POST /route?overlayMinKm=`; a public pack is under 40 km). */
    @Volatile var overlayMinM: Double = io.github.jasondorjeshort.dystopo.routing.DriveOverlay.MIN_DISTANCE_M

    // ---- Saved routes ----

    fun routesDir(app: DystopoApp = DystopoApp.instance): File = File(app.filesDir, "routes").apply { mkdirs() }

    fun gpx(route: Route): String = Gpx.write(GpxDocument(routes = listOf(route)))

    /** Saves [route] as `files/routes/<name>-<id8>.gpx`; returns the file. */
    fun save(route: Route, app: DystopoApp = DystopoApp.instance): File {
        val safe = route.name.replace(Regex("[^A-Za-z0-9._-]+"), "-").trim('-').take(40).ifEmpty { "route" }
        return File(routesDir(app), "$safe-${route.id.take(8)}.gpx").apply { writeText(gpx(route), Charsets.UTF_8) }
    }

    /** Saved routes, newest first: file, name, points. */
    fun saved(app: DystopoApp = DystopoApp.instance): List<Map<String, Any?>> =
        routesDir(app).listFiles { f -> f.isFile && f.name.endsWith(".gpx") }.orEmpty().sortedByDescending { it.lastModified() }.map { f ->
            val r = runCatching { Gpx.parse(f.readText(Charsets.UTF_8)).routes.firstOrNull() }.getOrNull()
            linkedMapOf("file" to f.name, "bytes" to f.length(), "id" to r?.id, "name" to r?.name, "points" to r?.points?.size, "description" to r?.description)
        }

    const val TAG = "DystopoRouting"

    // T519
    /**
     * T519, "Reroute from here" ([RouteSession.replanAside]): [plan] whose answer is not counted as the last route
     * (`GET /route/status` `lastRoute` and `roadNames` stay the card's, as [planLeastTime] and [avoidedCheck] keep them).
     * Blocking; off the main thread.
     */
    fun planAside(fromLat: Double, fromLon: Double, toLat: Double, toLon: Double, mode: TravelMode, name: String, waitMs: Long): RouteResult {
        val keepRoute = lastRoute
        val keepNames = lastRoadNames
        try {
            return plan(fromLat, fromLon, toLat, toLon, mode, name, waitMs)
        } finally {
            lastRoute = keepRoute
            lastRoadNames = keepNames
        }
    }
    // end T519
}
