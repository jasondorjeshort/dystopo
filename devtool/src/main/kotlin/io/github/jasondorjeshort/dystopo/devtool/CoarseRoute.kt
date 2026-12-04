package io.github.jasondorjeshort.dystopo.devtool

import io.github.jasondorjeshort.dystopo.geo.BoundingBox
import io.github.jasondorjeshort.dystopo.geo.WebMercator
import io.github.jasondorjeshort.dystopo.gpx.TrackStats
import io.github.jasondorjeshort.dystopo.pmtiles.TileIds
import io.github.jasondorjeshort.dystopo.routing.GraphTileFile
import io.github.jasondorjeshort.dystopo.routing.RouteResult
import io.github.jasondorjeshort.dystopo.routing.RoutingGraph
import io.github.jasondorjeshort.dystopo.routing.RoutingGraphBuilder
import io.github.jasondorjeshort.dystopo.routing.TileRouter
import io.github.jasondorjeshort.dystopo.routing.TravelMode
import io.github.jasondorjeshort.dystopo.routing.WayClass
import io.github.jasondorjeshort.dystopo.routing.WholeGraph
import io.github.jasondorjeshort.dystopo.server.LiveTiles
import java.awt.BasicStroke
import java.awt.Color
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO
import kotlin.math.abs
import kotlin.math.floor

/**
 * T433 (ADR 0073, layer B): `route --coarse`, a drive on the major-roads graph built in the builder's coarse mode from the
 * public OpenMapTiles-schema source's z7 tiles over a box (`--box w,s,e,n`, `--box us` for the contiguous states, or by
 * default the ends' box widened by [PAD_DEG]). The tiles come through the live tiles' disk cache
 * (`<cache>/openfreemap/<build>/`), one request at a time with the devtool's User-Agent (the source's terms: at most 3,000
 * tiles and 50 MB per download; the contiguous US is 264 tiles, about 28 MB). Reports the tiles, the coarse estimate
 * (`size`), the build's time, heap peak and growth (`graph`), the drive, and `distanceKm` and `withinRef` against
 * `--ref-km` or a known reference ([REFERENCES]: both ends within [REF_MATCH_KM]); `withinRef` is null without one.
 */
internal object CoarseRoute {
    /** The contiguous United States (264 tiles at z7, as ADR 0073 measured). */
    val US = BoundingBox(-125.0, 24.4, -66.9, 49.4)

    /** Degrees added round the ends' box by default (room for the road between them to bend). */
    const val PAD_DEG = 1.0

    /** How close each end must be to a reference's end for its distance to count. */
    const val REF_MATCH_KM = 5.0

    /** A drive the coarse graph is judged against (within [TOLERANCE]). */
    class Reference(val name: String, val fromLat: Double, val fromLon: Double, val toLat: Double, val toLon: Double, val km: Double, val source: String)

    /** `withinRef` holds within this share of the reference. */
    const val TOLERANCE = 0.05

    val REFERENCES = listOf(
        Reference("seattle-yakima", 47.6062, -122.3321, 46.6021, -120.5059, 229.3, "PLANNING > T77: GraphHopper 9.1 on the Washington extract"),
    )

    /** The reference matching the ends (in either direction), or null. */
    fun reference(fromLat: Double, fromLon: Double, toLat: Double, toLon: Double): Reference? = REFERENCES.firstOrNull { r ->
        fun near(a: Double, b: Double, c: Double, d: Double) = TrackStats.distanceM(a, b, c, d) <= REF_MATCH_KM * 1000
        (near(fromLat, fromLon, r.fromLat, r.fromLon) && near(toLat, toLon, r.toLat, r.toLon)) ||
            (near(fromLat, fromLon, r.toLat, r.toLon) && near(toLat, toLon, r.fromLat, r.fromLon))
    }

    fun box(spec: String?, fromLat: Double, fromLon: Double, toLat: Double, toLon: Double): BoundingBox = when {
        spec == null -> BoundingBox(minOf(fromLon, toLon) - PAD_DEG, minOf(fromLat, toLat) - PAD_DEG, maxOf(fromLon, toLon) + PAD_DEG, maxOf(fromLat, toLat) + PAD_DEG)
        spec.trim().lowercase() == "us" -> US
        else -> {
            val p = spec.split(',').map { it.trim().toDouble() }
            require(p.size == 4) { "--box is w,s,e,n or us" }
            BoundingBox(p[0], p[1], p[2], p[3])
        }
    }

    /** Plans the drive; returns the report and whether a route was found. */
    fun run(fromLat: Double, fromLon: Double, toLat: Double, toLon: Double, boxSpec: String?, refKm: Double?, snapM: Double, png: File?): Pair<Map<String, Any?>, Boolean> {
        val z = RoutingGraphBuilder.COARSE_ZOOM
        val box = box(boxSpec, fromLat, fromLon, toLat, toLon)
        val n = 1 shl z
        val x0 = floor(WebMercator.lonToX(box.west, z)).toInt().coerceIn(0, n - 1)
        val x1 = floor(WebMercator.lonToX(box.east, z)).toInt().coerceIn(0, n - 1)
        val y0 = floor(WebMercator.latToY(box.north, z)).toInt().coerceIn(0, n - 1)
        val y1 = floor(WebMercator.latToY(box.south, z)).toInt().coerceIn(0, n - 1)
        val ids = ArrayList<Long>()
        for (y in y0..y1) for (x in x0..x1) ids += TileIds.fromZxy(z, x, y)
        require(ids.size <= 3000) { "${ids.size} tiles: over the public source's 3,000 per download" }
        val live = LiveTiles(emptyList(), emptyList(), tileCacheRoot = LiveTiles.tileCacheFromEnv())
        val timings = Timings()
        var fetched = 0
        var fetchedBytes = 0L
        // Sequential: one request at a time, each kept in the disk cache.
        val bytes = timings.time("readTiles") {
            ids.associateWith { id ->
                val t = TileIds.toZxy(id)
                val tile = live.openFreeMap(t.z, t.x, t.y)
                if (!tile.cached) { fetched++; fetchedBytes += tile.bytes.size }
                tile.bytes
            }
        }.filterValues { it.isNotEmpty() }
        val present = bytes.keys.sorted()
        val build = live.osmVersion()
        val report = linkedMapOf<String, Any?>(
            "from" to listOf(fromLat, fromLon), "to" to listOf(toLat, toLon), "box" to listOf(box.west, box.south, box.east, box.north),
            "zoom" to z, "tiles" to ids.size, "tilesWithData" to present.size, "fetched" to fetched, "fetchedBytes" to fetchedBytes,
            "tileBytes" to bytes.values.sumOf { it.size.toLong() }, "openFreeMapBuild" to build,
        )
        val read = { tz: Int, tx: Int, ty: Int -> bytes[TileIds.fromZxy(tz, tx, ty)] }
        val size = timings.time("estimate") { RoutingGraphBuilder.measureTiles(z, present, coarse = true, read = read) }
        report["size"] = size.json()
        val midLat = (box.south + box.north) / 2
        val builder = RoutingGraphBuilder(coarse = true).withClock { System.nanoTime() / 1_000_000 }
        val (graph, heap) = HeapWatch.around { builder.build(z, present, midLat, "roads-z7-graph.idx", "devtool-coarse:$build:${present.size}", System.currentTimeMillis(), read = read) }
        val st = builder.stats!!
        val tiled = GraphTileFile.encode(graph)
        report["graph"] = linkedMapOf(
            "nodes" to graph.nodeCount, "edges" to graph.edgeCount, "inputVertices" to st.inputVertices, "healed" to st.healed,
            "bytes" to graph.encode().size, "tiledBytes" to tiled.size,
            "buildMs" to heap["ms"], "heapStartBytes" to heap["startBytes"], "peakHeapBytes" to heap["peakBytes"], "heapGrowthBytes" to heap["growthBytes"],
            "coarseFittedPeakBytes" to RoutingGraphBuilder.coarseFittedPeakBytes(st.inputVertices.toLong()),
            "coarseEstimateBytes" to RoutingGraphBuilder.coarseEstimatePeakBytes(st.inputVertices.toLong()),
            "maxHeapBytes" to Runtime.getRuntime().maxMemory(), "stats" to st.json(),
        )
        val graphBytes0 = graph.approxBytes()
        timings.time("index") { graph.nearest(fromLat, fromLon, 1.0) }
        val graphBytes1 = graph.approxBytes()
        report["memory"] = linkedMapOf("graphBytes" to graphBytes0, "nearestIndexBytes" to graphBytes1 - graphBytes0, "nearestCellM" to RoutingGraph.nearestCellM(z))
        val router = TileRouter(WholeGraph(graph))
        val r = timings.time("route") { router.route(fromLat, fromLon, toLat, toLon, TravelMode.DRIVE, snapM, "Coarse drive") }
        val ref = refKm?.let { Reference("--ref-km", fromLat, fromLon, toLat, toLon, it, "--ref-km") } ?: reference(fromLat, fromLon, toLat, toLon)
        report["snapM"] = snapM
        report["ref"] = ref?.let { linkedMapOf("name" to it.name, "km" to it.km, "source" to it.source, "tolerance" to TOLERANCE) }
        var found = false
        when (r) {
            is RouteResult.Found -> {
                found = true
                val p = r.plan
                val km = p.distanceM / 1000
                report["distanceKm"] = Math.round(km * 10) / 10.0
                report["withinRef"] = ref?.let { abs(km - it.km) / it.km <= TOLERANCE }
                report["offRefPercent"] = ref?.let { Math.round((km - it.km) / it.km * 1000) / 10.0 }
                report["route"] = linkedMapOf(
                    "distanceM" to Math.round(p.distanceM), "timeH" to Math.round(p.timeS / 36) / 100.0,
                    "snapFromM" to Math.round(p.start.distanceM), "snapToM" to Math.round(p.end.distanceM), "expanded" to p.expanded,
                    "kmByClass" to p.metersByClass.entries.associate { it.key.label to Math.round(it.value / 100) / 10.0 },
                )
                png?.let { report["render"] = draw(graph, p.route.points.map { pt -> pt.lat to pt.lon }, box, it) }
            }
            is RouteResult.Failed -> {
                report["distanceKm"] = null
                report["withinRef"] = if (ref == null) null else false
                report["failure"] = r.json()
            }
        }
        report["memory"] = (report["memory"] as Map<*, *>) + ("afterRouteBytes" to graph.approxBytes())
        report["timingsMs"] = timings.ms
        return report to found
    }

    /** The network (motorway dark, trunk mid, primary light) and the drive in blue over the box. */
    private fun draw(g: RoutingGraph, route: List<Pair<Double, Double>>, box: BoundingBox, file: File): Map<String, Any?> {
        val width = 1600
        val my0 = WebMercator.latToY(box.north, 0); val my1 = WebMercator.latToY(box.south, 0)
        val mx0 = WebMercator.lonToX(box.west, 0); val mx1 = WebMercator.lonToX(box.east, 0)
        val height = (width * (my1 - my0) / (mx1 - mx0)).toInt().coerceIn(200, 4000)
        val img = BufferedImage(width, height, BufferedImage.TYPE_INT_RGB)
        val gr = img.createGraphics()
        gr.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        gr.color = Color.WHITE; gr.fillRect(0, 0, width, height)
        fun px(lon: Double) = ((WebMercator.lonToX(lon, 0) - mx0) / (mx1 - mx0) * width).toInt()
        fun py(lat: Double) = ((WebMercator.latToY(lat, 0) - my0) / (my1 - my0) * height).toInt()
        for (e in 0 until g.edgeCount) {
            val cls = g.wayClass(e)
            gr.color = when (cls) { WayClass.MOTORWAY -> Color(60, 60, 60); WayClass.TRUNK -> Color(120, 120, 120); else -> Color(175, 175, 175) }
            gr.stroke = BasicStroke(if (cls == WayClass.PRIMARY) 1f else 1.8f)
            for (k in 1 until g.pointCount(e)) {
                gr.drawLine(px(g.pointLonE6(e, k - 1) / 1e6), py(g.pointLatE6(e, k - 1) / 1e6), px(g.pointLonE6(e, k) / 1e6), py(g.pointLatE6(e, k) / 1e6))
            }
        }
        gr.color = Color(30, 90, 230); gr.stroke = BasicStroke(3.5f)
        for (i in 1 until route.size) gr.drawLine(px(route[i - 1].second), py(route[i - 1].first), px(route[i].second), py(route[i].first))
        gr.color = Color.BLACK
        gr.drawString("Layer B (z7 motorway, trunk, primary): the drive in blue", 10, 20)
        gr.dispose()
        file.absoluteFile.parentFile?.mkdirs()
        ImageIO.write(img, "png", file)
        return linkedMapOf("output" to file.path, "widthPx" to width, "heightPx" to height)
    }
}
