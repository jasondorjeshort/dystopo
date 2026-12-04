package io.github.jasondorjeshort.dystopo.devtool

import com.github.ajalt.clikt.core.CliktCommand
import com.github.ajalt.clikt.core.Context
import com.github.ajalt.clikt.core.UsageError
import com.github.ajalt.clikt.parameters.options.default
import com.github.ajalt.clikt.parameters.options.option
import com.github.ajalt.clikt.parameters.types.double
import com.github.ajalt.clikt.parameters.types.file
import io.github.jasondorjeshort.dystopo.geo.BoundingBox
import io.github.jasondorjeshort.dystopo.geo.WebMercator
import io.github.jasondorjeshort.dystopo.gpx.TrackStats
import io.github.jasondorjeshort.dystopo.mvt.MvtDecoder
import io.github.jasondorjeshort.dystopo.pmtiles.MiniJson
import io.github.jasondorjeshort.dystopo.pmtiles.TileIds
import io.github.jasondorjeshort.dystopo.routing.RouteResult
import io.github.jasondorjeshort.dystopo.routing.RoutingGraph
import io.github.jasondorjeshort.dystopo.routing.RoutingGraphBuilder
import io.github.jasondorjeshort.dystopo.routing.TileRouter
import io.github.jasondorjeshort.dystopo.routing.TravelMode
import io.github.jasondorjeshort.dystopo.routing.WholeGraph
import io.github.jasondorjeshort.dystopo.server.LiveTiles
import io.github.jasondorjeshort.dystopo.server.reportJson
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import java.io.File
import kotlin.math.floor
import kotlin.math.roundToLong

/**
 * T436 (ADR 0073, task 5): the fitness line of layer B. One z7 region of the public OpenMapTiles-schema source surveyed per
 * source build: the classes its `transportation` layer carries (features per class), layer B's coarse graph built from it
 * ([RoutingGraphBuilder] with `coarse = true`, as [CoarseRoute] builds it): kilometres per class, the healed joins, the
 * **interior dead ends** (nodes of degree 1 farther than [MARGIN_KM] from the region's outer edge: a road the source's
 * generalisation cut, not one leaving the region), and the Seattle to Yakima drive ([CoarseRoute.REFERENCES]).
 *
 * The region is by default [CoarseRoute.box] of that drive (the ends' box widened by a degree: the z7 tiles x 20 to 21, y 44
 * to 46, six tiles). The **build stamp** is the source's planet build id, read from its TileJSON: the path segment of
 * `tiles[0]` before `/{z}` (`https://tiles.openfreemap.org/planet/20261122_124456_pt/{z}/{x}/{y}.pbf` gives
 * `20261122_124456_pt`; [LiveTiles.openFreeMapTileJson], the TileJSON kept a day on disk). Tiles come through the live
 * tiles' disk cache (`<cache>/openfreemap/<build>/`), one request at a time with the devtool's User-Agent; a second run of
 * the same build fetches nothing. `--build <id>` surveys a build already in that cache with no network (a tile it lacks is
 * an error); `--tiles <dir>` reads `<dir>/7/<x>/<y>.pbf` (synthetic or doctored tiles, `tools/test_roads_fitness.py`) under
 * the stamp `--build` names. The judgment against the committed baseline is `tools/roads-fitness.py`'s, not this command's.
 */
internal object RoadsSurvey {
    const val SCHEMA = 1

    /** A dead end nearer than this to the region's outer edge is a road leaving the region (`border`), not counted as interior. */
    const val MARGIN_KM = 10.0

    /** The drive's snap: B's ends may be far from a major road (as `route --coarse`). */
    const val SNAP_M = 25_000.0

    class Region(val box: BoundingBox, val x0: Int, val x1: Int, val y0: Int, val y1: Int) {
        val ids: List<Long> get() = buildList { for (y in y0..y1) for (x in x0..x1) add(TileIds.fromZxy(RoutingGraphBuilder.COARSE_ZOOM, x, y)) }
        /** The outer edge of the whole tiles, west, south, east, north. */
        val edges: DoubleArray get() {
            val z = RoutingGraphBuilder.COARSE_ZOOM
            return doubleArrayOf(WebMercator.xToLon(x0.toDouble(), z), WebMercator.yToLat(y1 + 1.0, z), WebMercator.xToLon(x1 + 1.0, z), WebMercator.yToLat(y0.toDouble(), z))
        }
    }

    fun region(box: BoundingBox): Region {
        val z = RoutingGraphBuilder.COARSE_ZOOM
        val n = 1 shl z
        fun c(v: Double) = floor(v).toInt().coerceIn(0, n - 1)
        return Region(box, c(WebMercator.lonToX(box.west, z)), c(WebMercator.lonToX(box.east, z)), c(WebMercator.latToY(box.north, z)), c(WebMercator.latToY(box.south, z)))
    }

    /**
     * The survey of [tiles] (z7 ids to their bytes; an empty array is a tile with no data) of [region] under [build]; [from]
     * and [to] are the drive's ends. Returns the report `tools/roads-fitness.py` judges.
     */
    fun survey(region: Region, tiles: Map<Long, ByteArray>, build: String, buildFrom: String, from: Pair<Double, Double>, to: Pair<Double, Double>, marginKm: Double = MARGIN_KM): LinkedHashMap<String, Any?> {
        val z = RoutingGraphBuilder.COARSE_ZOOM
        val present = tiles.filterValues { it.isNotEmpty() }
        val report = linkedMapOf<String, Any?>(
            "survey" to "roads-fitness", "schema" to SCHEMA, "build" to build, "buildFrom" to buildFrom, "zoom" to z,
            "box" to region.box.let { listOf(it.west, it.south, it.east, it.north) },
            "tileRange" to linkedMapOf("x" to listOf(region.x0, region.x1), "y" to listOf(region.y0, region.y1)),
            "tiles" to region.ids.size, "tilesWithData" to present.size, "tileBytes" to present.values.sumOf { it.size.toLong() },
        )
        // Classes present: every class of the transportation layer, as the source carries them (B reads three of them).
        val raw = sortedMapOf<String, Int>()
        var tileErrors = 0
        for ((_, b) in present) {
            try {
                MvtDecoder.decode(b).layer(RoutingGraphBuilder.LAYER)?.features?.forEach { f ->
                    val cls = f.properties["class"]?.asText() ?: "(none)"
                    raw[cls] = (raw[cls] ?: 0) + 1
                }
            } catch (_: IllegalArgumentException) {
                tileErrors++
            }
        }
        report["classes"] = raw.keys.toList()
        report["featuresByClass"] = raw
        report["tileErrors"] = tileErrors
        val ids = present.keys.sorted()
        val read = { tz: Int, tx: Int, ty: Int -> present[TileIds.fromZxy(tz, tx, ty)] }
        val midLat = (region.box.south + region.box.north) / 2
        val builder = RoutingGraphBuilder(coarse = true)
        val graph = builder.build(z, ids, midLat, "roads-z7-graph.idx", "roads-survey:$build:${ids.size}", 0L, read = read)
        val st = builder.stats!!
        val km = sortedMapOf<String, Double>()
        for (e in 0 until graph.edgeCount) {
            val c = graph.wayClass(e).label
            km[c] = (km[c] ?: 0.0) + graph.edgeLength[e] / 1000.0
        }
        report["graph"] = linkedMapOf(
            "nodes" to graph.nodeCount, "edges" to graph.edgeCount, "inputVertices" to st.inputVertices, "healed" to st.healed,
            "classes" to km.keys.toList(), "kmByClass" to km.mapValues { r1(it.value) }, "km" to r1(km.values.sum()),
        )
        report["deadEnds"] = deadEnds(graph, region, marginKm)
        report["drive"] = drive(graph, from, to)
        return report
    }

    /** Nodes of degree 1, split by their distance to the region's outer edge; the interior ones by class. */
    fun deadEnds(g: RoutingGraph, region: Region, marginKm: Double): Map<String, Any?> {
        val degree = IntArray(g.nodeCount)
        val classOf = arrayOfNulls<String>(g.nodeCount)
        for (e in 0 until g.edgeCount) {
            degree[g.edgeFrom[e]]++; degree[g.edgeTo[e]]++
            classOf[g.edgeFrom[e]] = g.wayClass(e).label; classOf[g.edgeTo[e]] = g.wayClass(e).label
        }
        val (w, s, east, n) = region.edges.toList()
        var interior = 0
        var border = 0
        val byClass = sortedMapOf<String, Int>()
        for (v in 0 until g.nodeCount) {
            if (degree[v] != 1) continue
            val lat = g.nodeLat[v] / 1e6
            val lon = g.nodeLon[v] / 1e6
            val toEdgeM = minOf(
                TrackStats.distanceM(lat, lon, lat, w), TrackStats.distanceM(lat, lon, lat, east),
                TrackStats.distanceM(lat, lon, s, lon), TrackStats.distanceM(lat, lon, n, lon),
            )
            if (toEdgeM < marginKm * 1000) { border++; continue }
            interior++
            val c = classOf[v] ?: "?"
            byClass[c] = (byClass[c] ?: 0) + 1
        }
        return linkedMapOf("interior" to interior, "border" to border, "marginKm" to marginKm, "interiorByClass" to byClass)
    }

    fun drive(g: RoutingGraph, from: Pair<Double, Double>, to: Pair<Double, Double>): Map<String, Any?> {
        val ref = CoarseRoute.reference(from.first, from.second, to.first, to.second)
        val out = linkedMapOf<String, Any?>("name" to (ref?.name ?: "drive"), "from" to from.toList(), "to" to to.toList(), "refKm" to ref?.km)
        when (val r = TileRouter(WholeGraph(g)).route(from.first, from.second, to.first, to.second, TravelMode.DRIVE, SNAP_M, "Coarse drive")) {
            is RouteResult.Found -> {
                val km = r.plan.distanceM / 1000
                out["found"] = true
                out["distanceKm"] = r1(km)
                out["offRefPercent"] = ref?.let { r1((km - it.km) / it.km * 100) }
                out["kmByClass"] = r.plan.metersByClass.entries.associate { it.key.label to r1(it.value / 1000) }.toSortedMap()
            }
            is RouteResult.Failed -> {
                out["found"] = false
                out["distanceKm"] = null
                out["failure"] = r.json()
            }
        }
        return out
    }

    private fun r1(v: Double) = (v * 10).roundToLong() / 10.0
}

class RoadsSurveyCommand : CliktCommand(name = "roads-survey") {
    override fun help(context: Context) =
        "T436: layer B's fitness survey of one z7 region (classes present, interior dead ends, the Seattle to Yakima drive) under the source's build stamp."

    private val boxSpec by option("--box", help = "w,s,e,n (default: the Seattle to Yakima drive's box, as route --coarse)")
    private val from by option("--from", help = "the drive's start lat,lon (default Seattle)")
    private val to by option("--to", help = "the drive's end lat,lon (default Yakima)")
    private val build by option("--build", help = "survey this build from the disk cache, no network; with --tiles, the stamp of those tiles")
    private val tilesDir by option("--tiles", help = "read <dir>/7/<x>/<y>.pbf instead of the source (needs --build)").file(mustExist = true, canBeFile = false)
    private val marginKm by option("--margin-km", help = "a dead end nearer the region's edge is a road leaving it").double().default(RoadsSurvey.MARGIN_KM)
    private val outFile by option("--out", help = "also write the report to this file").file()

    override fun run() {
        val ref = CoarseRoute.REFERENCES.first()
        val a = from?.let { latLon(it, "--from") } ?: (ref.fromLat to ref.fromLon)
        val b = to?.let { latLon(it, "--to") } ?: (ref.toLat to ref.toLon)
        val box = try { CoarseRoute.box(boxSpec, a.first, a.second, b.first, b.second) } catch (e: IllegalArgumentException) { throw UsageError(e.message ?: "bad --box") }
        val region = RoadsSurvey.region(box)
        if (region.ids.size > 3000) throw UsageError("${region.ids.size} tiles: over the public source's 3,000 per download")
        val t0 = System.nanoTime()
        var fetched = 0
        var fetchedBytes = 0L
        val stamp: String
        val buildFrom: String
        val tiles = LinkedHashMap<Long, ByteArray>()
        val dir = tilesDir
        when {
            dir != null -> {
                stamp = build ?: throw UsageError("--tiles needs --build (the stamp of those tiles)")
                buildFrom = "--build (tiles from ${dir.path})"
                for (id in region.ids) { val t = TileIds.toZxy(id); tiles[id] = File(dir, "${t.z}/${t.x}/${t.y}.pbf").takeIf { it.isFile }?.readBytes() ?: ByteArray(0) }
            }
            build != null -> {
                stamp = build!!
                buildFrom = "--build (the disk cache only)"
                val root = File(LiveTiles.tileCacheFromEnv(), "openfreemap/$stamp")
                for (id in region.ids) {
                    val t = TileIds.toZxy(id)
                    val f = File(root, "${t.z}/${t.x}/${t.y}.pbf")
                    if (!f.isFile) throw UsageError("build $stamp has no cached tile ${t.z}/${t.x}/${t.y} under $root")
                    tiles[id] = f.readBytes()
                }
            }
            else -> {
                val live = LiveTiles(emptyList(), emptyList(), tileCacheRoot = LiveTiles.tileCacheFromEnv())
                stamp = live.openFreeMapTileJson().first
                buildFrom = "the TileJSON's tiles[0] URL, its path segment before /{z}"
                // Sequential: one request at a time, each kept in the disk cache (the source's terms and fair use).
                for (id in region.ids) {
                    val t = TileIds.toZxy(id)
                    val tile = live.openFreeMap(t.z, t.x, t.y)
                    if (!tile.cached) { fetched++; fetchedBytes += tile.bytes.size }
                    tiles[id] = tile.bytes
                }
            }
        }
        val report = RoadsSurvey.survey(region, tiles, stamp, buildFrom, a, b, marginKm)
        report["fetched"] = fetched
        report["fetchedBytes"] = fetchedBytes
        report["ms"] = (System.nanoTime() - t0) / 1_000_000
        val text = reportJson.encodeToString(JsonElement.serializer(), Json.parseToJsonElement(MiniJson.encode(report)))
        outFile?.let { it.absoluteFile.parentFile?.mkdirs(); it.writeText(text + "\n") }
        echo(text)
    }

    private fun latLon(s: String, opt: String): Pair<Double, Double> {
        val p = s.split(',').map { it.trim().toDoubleOrNull() }
        val lat = p.getOrNull(0)
        val lon = p.getOrNull(1)
        if (p.size != 2 || lat == null || lon == null || lat !in -90.0..90.0 || lon !in -180.0..180.0) throw UsageError("$opt must be lat,lon in degrees")
        return lat to lon
    }
}
