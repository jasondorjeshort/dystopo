package io.github.jasondorjeshort.dystopo.devtool

import com.github.ajalt.clikt.core.CliktCommand
import com.github.ajalt.clikt.core.Context
import com.github.ajalt.clikt.core.ProgramResult
import com.github.ajalt.clikt.core.UsageError
import com.github.ajalt.clikt.parameters.options.default
import com.github.ajalt.clikt.parameters.options.flag
import com.github.ajalt.clikt.parameters.options.option
import com.github.ajalt.clikt.parameters.types.choice
import com.github.ajalt.clikt.parameters.types.double
import com.github.ajalt.clikt.parameters.types.file
import com.github.ajalt.clikt.parameters.types.int
import com.github.ajalt.clikt.parameters.types.long
import io.github.jasondorjeshort.dystopo.geo.WebMercator
import io.github.jasondorjeshort.dystopo.pmtiles.MiniJson
import io.github.jasondorjeshort.dystopo.pmtiles.TileIds
import io.github.jasondorjeshort.dystopo.routing.DemElevation
import io.github.jasondorjeshort.dystopo.routing.EndDiscs
import io.github.jasondorjeshort.dystopo.routing.GraphTileArchive
import io.github.jasondorjeshort.dystopo.routing.GraphTileFile
import io.github.jasondorjeshort.dystopo.routing.RouteResult
import io.github.jasondorjeshort.dystopo.routing.Router
import io.github.jasondorjeshort.dystopo.routing.RoutingGraph
import io.github.jasondorjeshort.dystopo.routing.RoutingGraphBuilder
import io.github.jasondorjeshort.dystopo.routing.TileRouter
import io.github.jasondorjeshort.dystopo.routing.TiledGraph
import io.github.jasondorjeshort.dystopo.routing.TravelMode
import io.github.jasondorjeshort.dystopo.search.TileListSource
import io.github.jasondorjeshort.dystopo.server.*
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import java.io.File
import kotlin.math.floor

/**
 * T432 (ADR 0073, layer A): `route area`, routes on an area's map tiles as a phone does for an area kept as tiles (no pack):
 * the area's tiles at `--zoom` (14, the deepest of the public OpenMapTiles-schema source) are fetched through the live
 * tiles' disk cache (`<cache>/openfreemap/<build>/`), then
 * - by default the area's graph (layer A) is built from all of them (`out/area-<name>-graph.idx`, reused while its
 *   fingerprint, the tiles present, matches), with the build's time, the JVM heap's growth through it and its peak, and
 *   `borderJoins`: the graph's dead ends on inner tile borders (a junction across a border that did not join);
 * - with `--discs` an end disc per end instead (`EndDiscs`: 5 km, halved while its estimate exceeds `--heap-limit-mb`,
 *   to a 1 km floor, doubled to 40 km while it reaches no primary-or-larger road), one graph when the two touch and fit;
 * then plans `--from` to `--to` in `--mode`. `--estimate-only` fetches nothing but `--sample` tiles spread over the area
 * and prints the A estimate (`size`): what a phone weighs before building, for an area too large to fetch here.
 */
class RouteAreaCommand : CliktCommand(name = "area") {
    override fun help(context: Context) =
        "Route on an area's map tiles (no pack): its graph (layer A) built from the tiles, or end discs with --discs; --estimate-only for a large area"

    private val area by option("--area", help = "Area name from areas.json")
    private val bbox by option("--bbox", help = "west,south,east,north")
    private val zoom by option("--zoom", help = "The tiles' zoom (the area's deepest)").int().default(14)
    private val from by option("--from", help = "Start lat,lon")
    private val to by option("--to", help = "End lat,lon")
    private val mode by option("--mode", help = "hike, bike or drive").choice("hike", "bike", "drive").default("hike")
    private val dem by option("--dem", help = "DEM pack for the graph's elevation (none: no ascent)").file(mustExist = true, canBeDir = false)
    private val discs by option("--discs", help = "Route on end discs instead of the area's graph").flag()
    private val heapLimitMb by option("--heap-limit-mb", help = "With --discs: the heap a disc's estimate must fit (none: every size fits)").long()
    private val estimateOnly by option("--estimate-only", help = "Fetch only --sample tiles and print the area graph's estimate").flag()
    private val sample by option("--sample", help = "Tiles read for the estimate").int().default(RoutingGraphBuilder.ESTIMATE_SAMPLE_TILES)
    private val graphOut by option("--graph", help = "The area graph's file (default out/area-<name>-graph.idx)").file()
    private val edgeRoads by option("--edge-roads", help = "List drivable nodes within 1 km of the area's edge, per side (ends for an edge drive)").flag()
    private val snap by option("--snap", help = "How far (m) an end may be from the network").double().default(Router.DEFAULT_SNAP_M)

    override fun run() {
        val (name, box) = Areas.resolve(area, bbox)
        val label = name ?: "bbox"
        val z = zoom
        val n = 1 shl z
        val x0 = floor(WebMercator.lonToX(box.west, z)).toInt().coerceIn(0, n - 1)
        val x1 = floor(WebMercator.lonToX(box.east, z)).toInt().coerceIn(0, n - 1)
        val y0 = floor(WebMercator.latToY(box.north, z)).toInt().coerceIn(0, n - 1)
        val y1 = floor(WebMercator.latToY(box.south, z)).toInt().coerceIn(0, n - 1)
        val ids = ArrayList<Long>()
        for (y in y0..y1) for (x in x0..x1) ids += TileIds.fromZxy(z, x, y)
        val live = LiveTiles(emptyList(), emptyList(), tileCacheRoot = LiveTiles.tileCacheFromEnv())
        var fetched = 0
        fun read(tz: Int, tx: Int, ty: Int): ByteArray? = live.openFreeMap(tz, tx, ty).also { if (!it.cached) fetched++ }.bytes.takeIf { it.isNotEmpty() }
        val midLat = (box.south + box.north) / 2
        val report = linkedMapOf<String, Any?>("area" to label, "zoom" to z, "tiles" to ids.size, "openFreeMapBuild" to live.osmVersion())
        val timings = Timings()
        if (estimateOnly) {
            val size = timings.time("estimate") { RoutingGraphBuilder.measureTiles(z, ids, sample, read = ::read) }
            report["size"] = size.json()
            report["fetched"] = fetched
            report["timingsMs"] = timings.ms
            echo(pretty(report))
            return
        }
        val (fromLat, fromLon) = latLon(from ?: throw UsageError("--from lat,lon is required"))
        val (toLat, toLon) = latLon(to ?: throw UsageError("--to lat,lon is required"))
        // Every tile once (fetched into the cache, or read from it); kept in memory, as the phone's cache holds them.
        val bytes = timings.time("readTiles") { ids.associateWith { id -> val t = TileIds.toZxy(id); read(t.z, t.x, t.y) } }.filterValues { it != null }.mapValues { it.value!! }
        report["fetched"] = fetched
        report["tilesWithData"] = bytes.size
        val present = bytes.keys.toList()
        val src = TileListSource("devtool-area:$label:${live.osmVersion()}", z, z, midLat, mapOf(z to present)) { tz, tx, ty -> bytes[TileIds.fromZxy(tz, tx, ty)] }
        val sampler = dem?.let { DemElevation(RouteGraphs.pyramid(it, cacheTiles = 32)) }
        val demFp = RouteGraphs.demFingerprint(dem)
        val archives: List<GraphTileArchive>
        if (!discs) {
            val file = graphOut ?: File("out/area-$label-graph.idx")
            var graph: RoutingGraph? = null
            if (file.isFile) {
                val g = runCatching { GraphTileFile.open(file.readBytes()) }.getOrNull()
                if (g != null && g.source.fingerprint == src.fingerprint && g.source.demFingerprint == demFp) {
                    report["graph"] = linkedMapOf("file" to file.path, "action" to "loaded", "bytes" to file.length())
                    graph = g.whole()
                }
            }
            if (graph == null) {
                val size = RoutingGraphBuilder.measureTiles(z, present, sample) { tz, tx, ty -> bytes[TileIds.fromZxy(tz, tx, ty)] }
                val builder = RoutingGraphBuilder(sampler, demFp).withClock { System.nanoTime() / 1_000_000 }
                val (g, heap) = HeapWatch.around { builder.build(src, file.name, System.currentTimeMillis()) }
                val enc = GraphTileFile.encode(g)
                file.absoluteFile.parentFile?.mkdirs()
                file.writeBytes(enc)
                report["graph"] = linkedMapOf(
                    "file" to file.path, "action" to "built", "bytes" to enc.size, "nodes" to g.nodeCount, "edges" to g.edgeCount,
                    "buildMs" to heap["ms"], "heapStartBytes" to heap["startBytes"], "peakHeapBytes" to heap["peakBytes"], "heapGrowthBytes" to heap["growthBytes"],
                    "size" to size.json(), "stats" to builder.stats?.json(),
                )
                graph = g
            }
            val keys = present.map { val t = TileIds.toZxy(it); EndDiscs.key(t.x, t.y) }.toSet()
            report["borderJoins"] = EndDiscs.borderDeadEnds(graph, z, keys)
            report["networks"] = RouteGraphs.networks(graph, 4)
            if (edgeRoads) report["edgeRoads"] = edgeRoads(graph, ids)
            archives = listOf(GraphTileFile.open(GraphTileFile.encode(graph)))
        } else {
            val limit = heapLimitMb?.let { it shl 20 }
            val fits = { est: Long -> limit == null || est <= limit }
            val statsMemo = HashMap<Long, EndDiscs.TileStats>()
            fun stats(id: Long) = statsMemo.getOrPut(id) { EndDiscs.TileStats.of(bytes[id]) }
            val held = { x: Int, y: Int -> TileIds.fromZxy(z, x, y) in bytes }
            val plans = listOf(fromLat to fromLon, toLat to toLon).map { (la, lo) ->
                timings.time("disc") { EndDiscs.plan(la, lo, z, held, { x, y -> stats(TileIds.fromZxy(z, x, y)) }, fits) }
            }
            report["discs"] = plans.map { it.json() }
            if (plans.any { it.refused }) {
                report["route"] = null
                report["failure"] = mapOf("error" to "disc_refused")
                echo(pretty(report))
                throw ProgramResult(1)
            }
            val union = EndDiscs.union(plans[0], plans[1], ::stats, fits)
            report["discUnion"] = union?.size
            val sets = union?.let { listOf(it) } ?: plans.map { it.tiles }
            archives = sets.mapIndexed { i, tiles ->
                val builder = RoutingGraphBuilder(sampler, demFp).withClock { System.nanoTime() / 1_000_000 }
                val (g, heap) = HeapWatch.around {
                    builder.build(z, tiles, midLat, "disc-$i", "${src.fingerprint}:disc:${tiles.size}:${tiles.sum()}") { tz, tx, ty -> bytes[TileIds.fromZxy(tz, tx, ty)] }
                }
                report["discBuild$i"] = linkedMapOf("tiles" to tiles.size, "nodes" to g.nodeCount, "edges" to g.edgeCount, "buildMs" to heap["ms"], "peakHeapBytes" to heap["peakBytes"], "heapGrowthBytes" to heap["growthBytes"])
                GraphTileFile.open(GraphTileFile.encode(g))
            }
        }
        val router = TileRouter(TiledGraph(archives))
        val r = timings.time("route") { router.route(fromLat, fromLon, toLat, toLon, TravelMode.of(mode)!!, snap, "Route") }
        report["timingsMs"] = timings.ms
        when (r) {
            is RouteResult.Failed -> {
                report["route"] = null
                report["failure"] = r.json()
                echo(pretty(report))
                throw ProgramResult(1)
            }
            is RouteResult.Found -> {
                val p = r.plan
                report["route"] = linkedMapOf(
                    "mode" to mode, "distanceM" to Math.round(p.distanceM * 10) / 10.0, "timeS" to Math.round(p.timeS),
                    "ascentM" to p.ascentM?.let { Math.round(it * 10) / 10.0 }, "edges" to p.edges, "points" to p.route.points.size,
                )
                echo(pretty(report))
            }
        }
    }

    /**
     * `--edge-roads`: drivable nodes within 1 km of the held tiles' outer edge, a few per side (west, east, north, south), each
     * with its drive network: ends for a drive along the area's edge.
     */
    private fun edgeRoads(g: RoutingGraph, ids: List<Long>): Map<String, Any?> {
        val ts = ids.map { TileIds.toZxy(it) }
        val z = ts.first().z
        val w = WebMercator.xToLon(ts.minOf { it.x }.toDouble(), z); val e = WebMercator.xToLon(ts.maxOf { it.x } + 1.0, z)
        val nth = WebMercator.yToLat(ts.minOf { it.y }.toDouble(), z); val s = WebMercator.yToLat(ts.maxOf { it.y } + 1.0, z)
        val car = io.github.jasondorjeshort.dystopo.routing.CostModel(TravelMode.DRIVE)
        val drivable = BooleanArray(g.nodeCount)
        for (k in 0 until g.edgeCount) if (car.usable(g, k)) { drivable[g.edgeFrom[k]] = true; drivable[g.edgeTo[k]] = true }
        val out = linkedMapOf<String, MutableList<List<Any>>>("west" to ArrayList(), "east" to ArrayList(), "north" to ArrayList(), "south" to ArrayList())
        for (v in 0 until g.nodeCount) {
            if (!drivable[v]) continue
            val la = g.nodeLat[v] / 1e6; val lo = g.nodeLon[v] / 1e6
            val mLon = 111_195.0 * Math.cos(Math.toRadians(la))
            val d = mapOf("west" to (lo - w) * mLon, "east" to (e - lo) * mLon, "north" to (nth - la) * 111_195.0, "south" to (la - s) * 111_195.0)
            for ((side, m) in d) if (m < 1_000 && out.getValue(side).size < 6) out.getValue(side) += listOf(la, lo, (g.driveComponent?.get(v) ?: 0) / 2)
        }
        return out
    }

    private fun latLon(s: String): Pair<Double, Double> {
        val p = s.split(",").map { it.trim().toDoubleOrNull() }
        if (p.size != 2 || p.any { it == null }) throw UsageError("expected lat,lon, got '$s'")
        return p[0]!! to p[1]!!
    }
}

/** T432: the JVM heap through one build: used bytes at the start, the peak (garbage included) sampled every 20 ms, and the time. */
internal object HeapWatch {
    fun <T> around(block: () -> T): Pair<T, Map<String, Long>> {
        val rt = Runtime.getRuntime()
        System.gc()
        val start = rt.totalMemory() - rt.freeMemory()
        val peak = java.util.concurrent.atomic.AtomicLong(start)
        val stop = java.util.concurrent.atomic.AtomicBoolean(false)
        val t = Thread {
            while (!stop.get()) {
                peak.accumulateAndGet(rt.totalMemory() - rt.freeMemory(), ::maxOf)
                Thread.sleep(20)
            }
        }.apply { isDaemon = true; start() }
        val t0 = System.nanoTime()
        val out = try { block() } finally { stop.set(true); t.join() }
        peak.accumulateAndGet(rt.totalMemory() - rt.freeMemory(), ::maxOf)
        return out to mapOf("ms" to (System.nanoTime() - t0) / 1_000_000, "startBytes" to start, "peakBytes" to peak.get(), "growthBytes" to peak.get() - start)
    }
}

private fun pretty(value: Any?): String = reportJson.encodeToString(JsonElement.serializer(), Json.parseToJsonElement(MiniJson.encode(value)))
