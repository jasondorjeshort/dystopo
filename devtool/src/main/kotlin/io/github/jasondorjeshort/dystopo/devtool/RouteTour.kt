package io.github.jasondorjeshort.dystopo.devtool

import io.github.jasondorjeshort.dystopo.areas.TileCover
import io.github.jasondorjeshort.dystopo.geo.BoundingBox
import io.github.jasondorjeshort.dystopo.geo.WebMercator
import io.github.jasondorjeshort.dystopo.pmtiles.TileIds
import io.github.jasondorjeshort.dystopo.routing.DetailLayer
import io.github.jasondorjeshort.dystopo.routing.EndDiscs
import io.github.jasondorjeshort.dystopo.routing.GraphTileFile
import io.github.jasondorjeshort.dystopo.routing.JoinedRouter
import io.github.jasondorjeshort.dystopo.routing.PlannedRoute
import io.github.jasondorjeshort.dystopo.routing.RouteLayer
import io.github.jasondorjeshort.dystopo.routing.RouteResult
import io.github.jasondorjeshort.dystopo.routing.RoutingGraph
import io.github.jasondorjeshort.dystopo.routing.RoutingGraphBuilder
import io.github.jasondorjeshort.dystopo.routing.TiledGraph
import io.github.jasondorjeshort.dystopo.routing.TravelMode
import io.github.jasondorjeshort.dystopo.routing.WayClass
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
 * T435 (ADR 0073, task 4's prediction): `route --tour`, five drives joined across layer B ([JoinedRouter]) between public
 * places, each judged against a reference distance.
 *
 * - **The ends** and the detailed map (layer A) each lies on: Sea-Tac on the `sea-tac` area of `areas.json` held whole (its z14 tiles and
 *   the one tile of margin an area download takes);
 *   Paradise on `rainier-park` held whole (Mount Rainier National Park: ADR 0073's "a Rainier area held whole"); Yakima,
 *   Spokane and Portland each on an end disc ([EndDiscs.plan]: 5 km, grown while it holds no primary-or-larger road). Each
 *   map is built by [RoutingGraphBuilder] from the public source's z14 tiles.
 * - **B** is built in the builder's coarse mode from the z7 tiles over the ends' box widened by [CoarseRoute.PAD_DEG] (the
 *   roads rows' tiles, as the phone's B file is built from them).
 * - **Tiles** come through the live tiles' disk cache (`<cache>/openfreemap/<build>/`): one request at a time with the
 *   devtool's User-Agent, each kept (`docs/reference/android-online.md`); `fetched` counts what was not cached.
 * - **References** ([PAIRS]): the public OSRM demo server's car route between the same points (OSM data, read once on
 *   2026-12-04 and kept here), which gave Seattle to Yakima 229.7 km against PLANNING › T77's GraphHopper 229.3.
 *
 * `tour.passed`: every drive found, no B U-turn, no straight connector, every distance within [TOLERANCE] (5%) of its
 * reference, or within [APPROXIMATE_TOLERANCE] (15%) for a drive with an edge or straight connector (a straight line standing
 * in for road the phone does not hold: the coordinator's ruling on T435's tour). Times
 * are reported beside, not judged (B and roads with no maxspeed drive at class speeds). PNG `out/route-tour.png`.
 */
internal object RouteTour {
    class End(val name: String, val lat: Double, val lon: Double)
    class Pair(val from: End, val to: End, val refKm: Double)

    val SEA_TAC = End("Sea-Tac", 47.4436, -122.3016)
    val PARADISE = End("Paradise", 46.7860, -121.7350)
    val YAKIMA = End("Yakima", 46.6021, -120.5059)
    val SPOKANE = End("Spokane", 47.6588, -117.4260)
    val PORTLAND = End("Portland", 45.5152, -122.6784)

    /** The OSRM demo server's car distances between exactly these points (router.project-osrm.org, read 2026-12-04). */
    val PAIRS = listOf(
        Pair(SEA_TAC, YAKIMA, 238.7),
        Pair(SEA_TAC, SPOKANE, 459.1),
        Pair(SEA_TAC, PORTLAND, 260.1),
        Pair(PARADISE, YAKIMA, 148.3),
        Pair(PARADISE, SEA_TAC, 146.9),
    )
    const val REF_SOURCE = "OSRM demo server (router.project-osrm.org, OSM car profile), read 2026-12-04; Seattle to Yakima there 229.7 km against GraphHopper's 229.3 (PLANNING > T77)"
    const val TOLERANCE = 0.05
    /** The tolerance for a drive with an approximate connector ([RouteLayer.EDGE] or [RouteLayer.STRAIGHT]). */
    const val APPROXIMATE_TOLERANCE = 0.15
    const val ZOOM = 14
    /** The margin an area download takes round its tiles ([io.github.jasondorjeshort.dystopo.areas.AreaManifest.tileItems]). */
    const val AREA_MARGIN = 1

    fun run(png: File?): kotlin.Pair<Map<String, Any?>, Boolean> {
        val live = LiveTiles(emptyList(), emptyList(), tileCacheRoot = LiveTiles.tileCacheFromEnv())
        val timings = Timings()
        var fetched = 0
        var fetchedBytes = 0L
        var read = 0
        val memo = HashMap<Long, ByteArray?>()
        fun tile(z: Int, x: Int, y: Int): ByteArray? = memo.getOrPut(TileIds.fromZxy(z, x, y)) {
            read++
            val t = live.openFreeMap(z, x, y) // sequential: one request at a time, kept in the disk cache
            if (!t.cached) { fetched++; fetchedBytes += t.bytes.size }
            t.bytes.takeIf { it.isNotEmpty() }
        }
        val build = live.osmVersion()
        val report = linkedMapOf<String, Any?>("openFreeMapBuild" to build, "refSource" to REF_SOURCE, "tolerance" to TOLERANCE, "approximateTolerance" to APPROXIMATE_TOLERANCE)

        // Layer A: the five maps.
        val maps = ArrayList<DetailLayer>()
        val mapsJson = ArrayList<Map<String, Any?>>()
        fun area(label: String, areaName: String) {
            val box = Areas.resolve(areaName, null).second
            // As the phone holds an area: its tiles with the manifest's one tile of margin (AreaManifest.tileItems).
            val ids = TileCover.box(box.west, box.south, box.east, box.north, ZOOM).dilate(AREA_MARGIN).tiles().map { (x, y) -> TileIds.fromZxy(ZOOM, x, y) }
            mapsJson += buildMap(label, ids, ::tile, maps, timings) + ("area" to areaName)
        }
        fun disc(e: End) {
            val plan = timings.time("disc-${e.name}") {
                EndDiscs.plan(e.lat, e.lon, ZOOM, { _, _ -> true }, { x, y -> EndDiscs.TileStats.of(tile(ZOOM, x, y)) }, { true })
            }
            mapsJson += buildMap("${e.name} disc", plan.tiles, ::tile, maps, timings) + ("disc" to plan.json())
        }
        area("Sea-Tac (sea-tac)", "sea-tac")
        area("Paradise (rainier-park)", "rainier-park")
        disc(YAKIMA); disc(SPOKANE); disc(PORTLAND)
        report["maps"] = mapsJson

        // Layer B.
        val ends = listOf(SEA_TAC, PARADISE, YAKIMA, SPOKANE, PORTLAND)
        val pad = CoarseRoute.PAD_DEG
        val bBox = BoundingBox(ends.minOf { it.lon } - pad, ends.minOf { it.lat } - pad, ends.maxOf { it.lon } + pad, ends.maxOf { it.lat } + pad)
        val z7 = boxTiles(bBox, RoutingGraphBuilder.COARSE_ZOOM)
        require(z7.size <= 3000) { "${z7.size} z7 tiles: over the public source's 3,000 per download" }
        val present = z7.filter { val t = TileIds.toZxy(it); tile(t.z, t.x, t.y) != null }
        val builder = RoutingGraphBuilder(coarse = true).withClock { System.nanoTime() / 1_000_000 }
        val (b, heap) = HeapWatch.around {
            builder.build(RoutingGraphBuilder.COARSE_ZOOM, present, (bBox.south + bBox.north) / 2, "roads-z7-graph.idx", "devtool-tour:$build:${present.size}", System.currentTimeMillis()) { z, x, y -> tile(z, x, y) }
        }
        report["roads"] = linkedMapOf(
            "box" to listOf(bBox.west, bBox.south, bBox.east, bBox.north), "tiles" to z7.size, "tilesWithData" to present.size,
            "nodes" to b.nodeCount, "edges" to b.edgeCount, "healed" to builder.stats?.healed, "buildMs" to heap["ms"], "peakHeapBytes" to heap["peakBytes"],
        )

        // The drives.
        val router = JoinedRouter(maps, b)
        val drives = ArrayList<Map<String, Any?>>()
        val drawn = ArrayList<PlannedRoute>()
        var passed = true
        for (p in PAIRS) {
            val t0 = System.nanoTime()
            val r = router.route(p.from.lat, p.from.lon, p.to.lat, p.to.lon, TravelMode.DRIVE, 300.0, "${p.from.name} to ${p.to.name}")
            val ms = (System.nanoTime() - t0) / 1_000_000
            val out = linkedMapOf<String, Any?>("from" to p.from.name, "to" to p.to.name, "refKm" to p.refKm)
            when (r) {
                is RouteResult.Failed -> { passed = false; out["passed"] = false; out["failure"] = r.json() }
                is RouteResult.Found -> {
                    val plan = r.plan
                    drawn += plan
                    val km = plan.distanceM / 1000
                    val approximateM = (plan.metersByLayer[RouteLayer.EDGE] ?: 0.0) + (plan.metersByLayer[RouteLayer.STRAIGHT] ?: 0.0)
                    val tolerance = if (approximateM > 0) APPROXIMATE_TOLERANCE else TOLERANCE
                    val within = abs(km - p.refKm) / p.refKm <= tolerance
                    val join = plan.join
                    val uTurn = join?.bUTurn ?: false
                    val straight = join?.straight ?: false
                    val ok = within && !uTurn && !straight
                    if (!ok) passed = false
                    out["passed"] = ok
                    out["distanceKm"] = Math.round(km * 10) / 10.0
                    out["offRefPercent"] = Math.round((km - p.refKm) / p.refKm * 1000) / 10.0
                    out["withinRef"] = within
                    out["tolerance"] = tolerance
                    out["approximateM"] = Math.round(approximateM)
                    out["timeH"] = Math.round(plan.timeS / 36) / 100.0
                    out["time"] = PlannedRoute.hm(plan.timeS)
                    out["layersKm"] = RouteLayer.entries.associate { l -> l.key to Math.round((plan.metersByLayer[l] ?: 0.0) / 100) / 10.0 }
                    out["bUTurn"] = uTurn
                    out["straight"] = straight
                    out["edgeM"] = join?.edgeM?.map { Math.round(it) } ?: emptyList<Long>() // T435's ruling: map-edge connectors
                    out["join"] = join?.json()
                    out["spans"] = plan.layers.map { it.json() }
                    out["points"] = plan.route.points.size
                    out["kmByClass"] = plan.metersByClass.entries.sortedByDescending { it.value }.associate { it.key.label to Math.round(it.value / 100) / 10.0 }
                    out["expanded"] = plan.expanded
                }
            }
            out["ms"] = ms
            drives += out
        }
        report["tour"] = linkedMapOf("passed" to passed, "drives" to drives.size, "passedDrives" to drives.count { it["passed"] == true })
        report["drives"] = drives
        report["fetched"] = fetched
        report["fetchedBytes"] = fetchedBytes
        report["tilesRead"] = read
        if (png != null) report["render"] = draw(b, drawn, maps, bBox, png)
        report["timingsMs"] = timings.ms
        return report to passed
    }

    private fun boxTiles(box: BoundingBox, z: Int): List<Long> {
        val n = 1 shl z
        val x0 = floor(WebMercator.lonToX(box.west, z)).toInt().coerceIn(0, n - 1)
        val x1 = floor(WebMercator.lonToX(box.east, z)).toInt().coerceIn(0, n - 1)
        val y0 = floor(WebMercator.latToY(box.north, z)).toInt().coerceIn(0, n - 1)
        val y1 = floor(WebMercator.latToY(box.south, z)).toInt().coerceIn(0, n - 1)
        val ids = ArrayList<Long>()
        for (y in y0..y1) for (x in x0..x1) ids += TileIds.fromZxy(z, x, y)
        return ids
    }

    /** One detailed map from z14 tiles [ids]: its graph as a graph file's pieces (as the phone opens an area's A). */
    private fun buildMap(label: String, ids: List<Long>, tile: (Int, Int, Int) -> ByteArray?, maps: MutableList<DetailLayer>, timings: Timings): Map<String, Any?> {
        val present = timings.time("read-$label") { ids.filter { val t = TileIds.toZxy(it); tile(t.z, t.x, t.y) != null } }
        val midLat = present.map { WebMercator.yToLat(TileIds.toZxy(it).y + 0.5, ZOOM) }.average()
        val (g, heap) = HeapWatch.around {
            RoutingGraphBuilder().build(ZOOM, present, midLat, "$label-graph.idx", "devtool-tour:$label:${present.size}", System.currentTimeMillis()) { z, x, y -> tile(z, x, y) }
        }
        val pieces = TiledGraph(listOf(GraphTileFile.open(GraphTileFile.encode(g))))
        maps += DetailLayer(label, pieces, ZOOM, ids)
        val major = (0 until g.edgeCount).filter { g.wayClass(it).code >= WayClass.PRIMARY.code }.sumOf { g.edgeLength[it].toDouble() }
        return linkedMapOf(
            "name" to label, "tiles" to ids.size, "tilesWithData" to present.size, "nodes" to g.nodeCount, "edges" to g.edgeCount,
            "primaryOrLargerKm" to Math.round(major / 100) / 10.0, "buildMs" to heap["ms"], "peakHeapBytes" to heap["peakBytes"],
        )
    }

    /** B (grey), the maps' boxes (green) and each drive by layer: A red, B blue, connectors black, edge connectors orange, straight magenta. */
    private fun draw(b: RoutingGraph, routes: List<PlannedRoute>, maps: List<DetailLayer>, box: BoundingBox, file: File): Map<String, Any?> {
        val width = 1800
        val my0 = WebMercator.latToY(box.north, 0); val my1 = WebMercator.latToY(box.south, 0)
        val mx0 = WebMercator.lonToX(box.west, 0); val mx1 = WebMercator.lonToX(box.east, 0)
        val height = (width * (my1 - my0) / (mx1 - mx0)).toInt().coerceIn(200, 4000)
        val img = BufferedImage(width, height, BufferedImage.TYPE_INT_RGB)
        val gr = img.createGraphics()
        gr.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        gr.color = Color.WHITE; gr.fillRect(0, 0, width, height)
        fun px(lon: Double) = ((WebMercator.lonToX(lon, 0) - mx0) / (mx1 - mx0) * width).toInt()
        fun py(lat: Double) = ((WebMercator.latToY(lat, 0) - my0) / (my1 - my0) * height).toInt()
        gr.color = Color(190, 190, 190); gr.stroke = BasicStroke(1f)
        for (e in 0 until b.edgeCount) for (k in 1 until b.pointCount(e)) {
            gr.drawLine(px(b.pointLonE6(e, k - 1) / 1e6), py(b.pointLatE6(e, k - 1) / 1e6), px(b.pointLonE6(e, k) / 1e6), py(b.pointLatE6(e, k) / 1e6))
        }
        gr.color = Color(40, 160, 60); gr.stroke = BasicStroke(1.5f)
        for (m in maps) { val bb = m.bounds; gr.drawRect(px(bb[0]), py(bb[3]), maxOf(2, px(bb[2]) - px(bb[0])), maxOf(2, py(bb[1]) - py(bb[3]))) }
        for (r in routes) {
            val pts = r.route.points
            for (i in 1 until pts.size) {
                gr.color = when (r.layerAt(i)) { RouteLayer.DETAIL -> Color(220, 30, 30); RouteLayer.ROADS -> Color(30, 90, 230); RouteLayer.CONNECTOR -> Color.BLACK; RouteLayer.EDGE -> Color(255, 140, 0); RouteLayer.STRAIGHT -> Color.MAGENTA }
                gr.stroke = BasicStroke(3f)
                gr.drawLine(px(pts[i - 1].lon), py(pts[i - 1].lat), px(pts[i].lon), py(pts[i].lat))
            }
        }
        gr.color = Color.BLACK
        gr.drawString("T435 tour: B grey; A red, B blue, connectors black, edge connectors orange, straight magenta; maps green", 10, 20)
        gr.dispose()
        file.absoluteFile.parentFile?.mkdirs()
        ImageIO.write(img, "png", file)
        return linkedMapOf("output" to file.path, "widthPx" to width, "heightPx" to height)
    }
}
