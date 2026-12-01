package io.github.jasondorjeshort.dystopo.devtool

import io.github.jasondorjeshort.dystopo.server.*

import com.github.ajalt.clikt.core.CliktCommand
import com.github.ajalt.clikt.core.Context
import com.github.ajalt.clikt.parameters.options.default
import com.github.ajalt.clikt.parameters.options.option
import com.github.ajalt.clikt.parameters.types.double
import com.github.ajalt.clikt.parameters.types.int
import io.github.jasondorjeshort.dystopo.gpx.TrackStats
import io.github.jasondorjeshort.dystopo.pmtiles.MiniJson
import io.github.jasondorjeshort.dystopo.pmtiles.PmtilesReader
import io.github.jasondorjeshort.dystopo.pmtiles.PmtilesWriter
import io.github.jasondorjeshort.dystopo.pmtiles.TileType
import io.github.jasondorjeshort.dystopo.routing.GraphTileFile
import io.github.jasondorjeshort.dystopo.routing.RouteResult
import io.github.jasondorjeshort.dystopo.routing.RoutingGraph
import io.github.jasondorjeshort.dystopo.routing.RoutingGraphBuilder
import io.github.jasondorjeshort.dystopo.routing.TileRouter
import io.github.jasondorjeshort.dystopo.routing.TravelMode
import io.github.jasondorjeshort.dystopo.routing.WayClass
import io.github.jasondorjeshort.dystopo.routing.WholeGraph
import java.awt.BasicStroke
import java.awt.Color
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.File
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.util.zip.GZIPInputStream
import javax.imageio.ImageIO
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.min
import kotlin.math.sinh
import kotlin.math.tan
import kotlin.math.cos

/**
 * T412 MEASUREMENT SPIKE, not a feature (proposal 0073): `devtool spike-coarse-graph --zooms 6,7,8 --box w,s,e,n`.
 * Fetches the public vector source's tiles at coarse zooms over a box (cached in `cache/openfreemap/<build>/`, sequential
 * requests, a few hundred tiles at most), writes them as one PMTiles per zoom under `out/t412/`, builds the routing graph
 * with today's [RoutingGraphBuilder] and reports per zoom: vertices, edges, components (the largest one's share, per class
 * set), dead ends (near a tile border or not), near misses between components, the graph's bytes, the build's peak heap
 * and time, sample drives, and a PNG of the network (largest component grey, the rest red, routes blue).
 */
class CoarseGraphSpikeCommand : CliktCommand(name = "spike-coarse-graph") {
    override fun help(context: Context) = "T412 measurement spike: routing graphs from the public source's coarse zooms."

    private val zoomsOpt by option("--zooms").default("6,7,8")
    private val boxOpt by option("--box", help = "w,s,e,n").default("-125.0,39.3,-104.3,49.2")
    private val routesOpt by option("--routes", help = "name:lat,lon:lat,lon;...").default(DEFAULT_ROUTES)
    private val snapKm by option("--snap-km").double().default(25.0)
    private val tag by option("--tag").default("west")
    private val snapUnitsOpt by option("--snap-units", help = "0 = today's 1 m; else tile units").default("0,1,2,4")
    private val healOpt by option("--heal-m", help = "dead-end heal distances in metres (0 = none)").default("0")
    private val maxTiles by option("--max-tiles").int().default(600)

    override fun run() {
        val (w, s, e, n) = boxOpt.split(',').map { it.trim().toDouble() }
        val cacheRoot = File(System.getenv("DYSTOPO_CACHE") ?: "cache")
        val tj = MiniJson.parseObject(File(cacheRoot, "openfreemap/planet.json").readText())
        val template = (tj["tiles"] as List<*>)[0] as String
        val build = template.substringAfter("/planet/").substringBefore('/')
        val outDir = File("out/t412").apply { mkdirs() }
        val http = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NORMAL).build()
        val report = linkedMapOf<String, Any?>("box" to listOf(w, s, e, n), "build" to build)
        val perZoom = ArrayList<Map<String, Any?>>()
        for (z in zoomsOpt.split(',').map { it.trim().toInt() }) {
            val x0 = lonX(w, z); val x1 = lonX(e, z); val y0 = latY(n, z); val y1 = latY(s, z)
            val count = (x1 - x0 + 1) * (y1 - y0 + 1)
            require(count <= maxTiles) { "z$z: $count tiles over --max-tiles $maxTiles" }
            var fetched = 0; var cached = 0; var fetchBytes = 0L
            val writer = PmtilesWriter(TileType.MVT)
            val tFetch = System.nanoTime()
            for (x in x0..x1) for (y in y0..y1) {
                val f = File(cacheRoot, "openfreemap/$build/$z/$x/$y.pbf")
                if (!f.isFile) {
                    val req = HttpRequest.newBuilder(URI(template.replace("{z}", "$z").replace("{x}", "$x").replace("{y}", "$y")))
                        .header("User-Agent", "dystopo-devtool/0.1 (+https://github.com/jasondorjeshort/dystopo)").header("Accept-Encoding", "gzip").build()
                    val resp = http.send(req, HttpResponse.BodyHandlers.ofByteArray())
                    if (resp.statusCode() != 200) error("HTTP ${resp.statusCode()} for $z/$x/$y")
                    var body = resp.body()
                    if (body.size > 2 && body[0] == 0x1f.toByte() && body[1] == 0x8b.toByte()) body = GZIPInputStream(body.inputStream()).use { it.readAllBytes() }
                    f.parentFile.mkdirs(); f.writeBytes(body); fetched++; fetchBytes += body.size
                } else cached++
                val bytes = f.readBytes()
                if (bytes.isNotEmpty()) writer.addTile(z, x, y, bytes)
            }
            val fetchMs = (System.nanoTime() - tFetch) / 1_000_000
            val pm = File(outDir, "$tag-z$z.pmtiles")
            pm.outputStream().buffered().use { os -> writer.finish({ os.write(it) }, """{"dystopo:profile":"openmaptiles"}""", w, s, e, n, minZoom = z, maxZoom = z) }
            val reader = PmtilesReader.open(FileRangeSource(pm), Gzip.decompressors)

            val survey = survey(reader, z)
            for (su in snapUnitsOpt.split(',').map { it.trim().toDouble() }) for (hm in healOpt.split(',').map { it.trim().toDouble() }) {
            // Build, with a heap sampler.
            val rt = Runtime.getRuntime()
            repeat(3) { System.gc(); Thread.sleep(50) }
            val base = rt.totalMemory() - rt.freeMemory()
            val peakA = java.util.concurrent.atomic.AtomicLong(base)
            val runningA = java.util.concurrent.atomic.AtomicBoolean(true)
            val sampler = Thread { while (runningA.get()) { val u = rt.totalMemory() - rt.freeMemory(); peakA.accumulateAndGet(u) { a, b -> maxOf(a, b) }; Thread.sleep(2) } }.apply { isDaemon = true; start() }
            val t0 = System.nanoTime()
            val builder = RoutingGraphBuilder(snapUnits = su, healM = hm).withClock { System.nanoTime() / 1_000_000 }
            val graph = builder.build(reader, pm.name)
            val buildMs = (System.nanoTime() - t0) / 1_000_000
            runningA.set(false); sampler.join(); val peak = peakA.get()
            val st = builder.stats!!
            val encoded = graph.encode().size
            val tiledBytes = GraphTileFile.encode(graph).size

            val row = linkedMapOf<String, Any?>(
                "zoom" to z, "snapUnits" to su, "healM" to hm, "healed" to builder.healed, "survey" to survey, "tiles" to count, "fetched" to fetched, "cached" to cached, "fetchBytes" to fetchBytes, "fetchMs" to fetchMs,
                "archiveBytes" to pm.length(), "nodes" to graph.nodeCount, "edges" to graph.edgeCount,
                "inputVertices" to st.inputVertices, "vertices" to st.vertices, "crossings" to st.crossings, "features" to st.features,
                "graphBytes" to encoded, "graphTileFileBytes" to tiledBytes, "buildMs" to buildMs,
                "buildPeakHeapGrowthBytes" to (peak - base), "estimatePeakBytes" to RoutingGraphBuilder.estimatePeakBytes(st.inputVertices.toLong()),
                "approxBytesInMemory" to graph.approxBytes(),
            )
            row["kmByClass"] = WayClass.entries.associate { c -> c.name to (0 until graph.edgeCount).filter { graph.wayClass(it) == c }.sumOf { graph.edgeLength[it].toDouble() } / 1000 }
                .filterValues { it > 0 }.mapValues { Math.round(it.value) }
            val classSets = linkedMapOf(
                "motorway+trunk" to setOf(WayClass.MOTORWAY, WayClass.TRUNK),
                "+primary" to setOf(WayClass.MOTORWAY, WayClass.TRUNK, WayClass.PRIMARY),
                "+secondary" to setOf(WayClass.MOTORWAY, WayClass.TRUNK, WayClass.PRIMARY, WayClass.SECONDARY),
                "all" to WayClass.entries.toSet(),
            )
            row["components"] = classSets.mapValues { (_, set) -> components(graph, set).summary() }
            val comp = components(graph, classSets.getValue("+primary"))
            row["deadEnds"] = deadEnds(graph, comp, z, w, s, e, n)
            row["deadEndsToAnyLine"] = deadEndsAny(graph, w, s, e, n)
            // Routes.
            val router = TileRouter(WholeGraph(graph))
            val routes = ArrayList<Map<String, Any?>>()
            val drawn = ArrayList<List<Pair<Double, Double>>>()
            for (r in routesOpt.split(';').filter { it.isNotBlank() }) {
                val parts = r.split(':')
                val (a1, a2) = parts[1].split(',').map { it.toDouble() }
                val (b1, b2) = parts[2].split(',').map { it.toDouble() }
                if (listOf(a1, b1).any { it < s || it > n } || listOf(a2, b2).any { it < w || it > e }) continue
                val t1 = System.nanoTime()
                val res = router.route(a1, a2, b1, b2, TravelMode.DRIVE, snapKm * 1000, parts[0])
                val ms = (System.nanoTime() - t1) / 1_000_000
                val crow = TrackStats.distanceM(a1, a2, b1, b2) / 1000
                routes += when (res) {
                    is RouteResult.Found -> {
                        val p = res.plan
                        drawn += p.route.points.map { it.lat to it.lon }
                        linkedMapOf("name" to parts[0], "km" to Math.round(p.distanceM / 100) / 10.0, "crowKm" to Math.round(crow * 10) / 10.0,
                            "hours" to Math.round(p.timeS / 36) / 100.0, "snapFromM" to p.start.distanceM.toInt(), "snapToM" to p.end.distanceM.toInt(),
                            "expanded" to p.expanded, "ms" to ms, "kmByClass" to p.metersByClass.mapKeys { it.key.name }.mapValues { Math.round(it.value / 1000) })
                    }
                    is RouteResult.Failed -> linkedMapOf("name" to parts[0], "failed" to res.reason.name, "message" to res.message, "crowKm" to Math.round(crow * 10) / 10.0, "ms" to ms)
                }
            }
            row["routes"] = routes
            val png = File(outDir, "$tag-z$z-s$su-h${hm.toInt()}.png")
            draw(graph, comp, drawn, z, w, s, e, n, png)
            row["png"] = png.path
            perZoom += row
            System.err.println("z$z s$su done: ${graph.nodeCount} nodes, ${graph.edgeCount} edges, $buildMs ms")
            }
        }
        report["zooms"] = perZoom
        println(MiniJson.encode(report))
    }

    /** Transportation features per class, and how many carry brunnel, oneway, ramp. */
    private fun survey(reader: PmtilesReader, z: Int): Map<String, Any?> {
        val byClass = HashMap<String, Int>(); var brunnel = 0; var oneway = 0; var ramp = 0; var total = 0; var lines = 0
        val keys = HashMap<String, Int>()
        for (id in RoutingGraphBuilder.tileIdsAt(reader, z)) {
            val t = io.github.jasondorjeshort.dystopo.pmtiles.TileIds.toZxy(id)
            val bytes = reader.tile(t.z, t.x, t.y) ?: continue
            val tile = io.github.jasondorjeshort.dystopo.mvt.MvtDecoder.decode(bytes)
            for (layer in tile.layers) if (layer.name == "transportation") for (f in layer.features) {
                total++
                val g = f.geometry as? io.github.jasondorjeshort.dystopo.mvt.Geometry.Lines ?: continue
                lines += g.lines.size
                val cls = (f.properties["class"] as? io.github.jasondorjeshort.dystopo.mvt.Value.StringValue)?.value ?: "?"
                byClass.merge(cls, 1, Int::plus)
                for (k in f.properties.keys) keys.merge(k, 1, Int::plus)
                if (f.properties.containsKey("brunnel")) brunnel++
                if (f.properties.containsKey("oneway")) oneway++
                if (f.properties.containsKey("ramp")) ramp++
            }
        }
        return linkedMapOf("features" to total, "lineParts" to lines, "byClass" to byClass.toSortedMap(), "brunnel" to brunnel, "oneway" to oneway, "ramp" to ramp, "keys" to keys.toSortedMap())
    }

    private class Comp(val label: IntArray, val sizeNodes: Map<Int, Int>, val kmBy: Map<Int, Double>, val usedNodes: Int) {
        val largest: Int = kmBy.maxByOrNull { it.value }?.key ?: -1
        fun summary(): Map<String, Any?> {
            val totalKm = kmBy.values.sum()
            return linkedMapOf("components" to kmBy.size, "nodes" to usedNodes, "km" to Math.round(totalKm),
                "largestKmShare" to if (totalKm > 0) Math.round(1000 * (kmBy[largest] ?: 0.0) / totalKm) / 1000.0 else null,
                "largestNodeShare" to if (usedNodes > 0) Math.round(1000.0 * (sizeNodes[largest] ?: 0) / usedNodes) / 1000.0 else null,
                "componentsOver10km" to kmBy.values.count { it >= 10 })
        }
    }

    private fun components(g: RoutingGraph, classes: Set<WayClass>): Comp {
        val parent = IntArray(g.nodeCount) { it }
        fun find(i: Int): Int { var x = i; while (parent[x] != x) { parent[x] = parent[parent[x]]; x = parent[x] }; return x }
        val used = BooleanArray(g.nodeCount)
        for (e in 0 until g.edgeCount) {
            if (g.wayClass(e) !in classes) continue
            val a = find(g.edgeFrom[e]); val b = find(g.edgeTo[e]); used[g.edgeFrom[e]] = true; used[g.edgeTo[e]] = true
            if (a != b) parent[a] = b
        }
        val label = IntArray(g.nodeCount) { if (used[it]) find(it) else -1 }
        val sizes = HashMap<Int, Int>(); for (l in label) if (l >= 0) sizes.merge(l, 1, Int::plus)
        val km = HashMap<Int, Double>()
        for (e in 0 until g.edgeCount) if (g.wayClass(e) in classes) km.merge(label[g.edgeFrom[e]], g.edgeLength[e] / 1000.0, Double::plus)
        return Comp(label, sizes, km, used.count { it })
    }

    /** Degree-1 nodes of the class set, by where they are, and how close each comes to another component. */
    private fun deadEnds(g: RoutingGraph, c: Comp, z: Int, w: Double, s: Double, e: Double, n: Double): Map<String, Any?> {
        val deg = IntArray(g.nodeCount)
        for (k in 0 until g.edgeCount) if (c.label[g.edgeFrom[k]] >= 0 && g.edgeFrom[k] != g.edgeTo[k]) { deg[g.edgeFrom[k]]++; deg[g.edgeTo[k]]++ }
        val tiles = (1 shl z).toDouble()
        var atBox = 0; var atTileBorder = 0; var interior = 0
        val nearMiss = intArrayOf(0, 0, 0, 0) // a node of another component within 50, 200, 1000, 5000 m
        val nearMissTileBorder = intArrayOf(0, 0, 0, 0)
        val radii = doubleArrayOf(50.0, 200.0, 1000.0, 5000.0)
        // grid of used nodes, 0.05 degree cells
        val grid = HashMap<Long, MutableList<Int>>()
        fun cell(lat: Double, lon: Double) = (floor(lat / 0.05).toLong() shl 32) xor (floor(lon / 0.05).toLong() and 0xffffffffL)
        for (v in 0 until g.nodeCount) if (c.label[v] >= 0) grid.getOrPut(cell(g.nodeLat[v] / 1e6, g.nodeLon[v] / 1e6)) { ArrayList() } += v
        for (v in 0 until g.nodeCount) {
            if (deg[v] != 1) continue
            val lat = g.nodeLat[v] / 1e6; val lon = g.nodeLon[v] / 1e6
            val boxM = min(min(abs(lat - s), abs(lat - n)) * 111_000.0, min(abs(lon - w), abs(lon - e)) * 111_000.0 * cos(lat * PI / 180))
            val fx = (lon + 180) / 360 * tiles; val fy = mercY(lat) * tiles
            val tileUnit = 40_075_000.0 * cos(lat * PI / 180) / tiles / 4096 // metres per tile unit
            val borderUnits = min(abs(fx - Math.round(fx)), abs(fy - Math.round(fy))) * 4096
            val border = borderUnits * tileUnit < 2 * tileUnit + 5
            when { boxM < 3000 -> { atBox++; continue }; border -> atTileBorder++; else -> interior++ }
            var best = Double.MAX_VALUE
            val ci = floor(lat / 0.05).toLong(); val cj = floor(lon / 0.05).toLong()
            for (di in -1..1) for (dj in -1..1) {
                val key = ((ci + di) shl 32) xor ((cj + dj) and 0xffffffffL)
                for (u in grid[key].orEmpty()) if (c.label[u] != c.label[v]) {
                    val d = TrackStats.distanceM(lat, lon, g.nodeLat[u] / 1e6, g.nodeLon[u] / 1e6); if (d < best) best = d
                }
            }
            for (i in radii.indices) if (best <= radii[i]) { nearMiss[i]++; if (border) nearMissTileBorder[i]++ }
        }
        return linkedMapOf("atBoxEdge" to atBox, "atTileBorder" to atTileBorder, "interior" to interior,
            "otherComponentWithin_50_200_1000_5000m" to nearMiss.toList(), "ofThoseAtTileBorder" to nearMissTileBorder.toList())
    }

    /** Degree-1 nodes away from the box edge, by distance to the nearest point of any edge not touching them. */
    private fun deadEndsAny(g: RoutingGraph, w: Double, s: Double, e: Double, n: Double): Map<String, Any?> {
        val deg = IntArray(g.nodeCount)
        for (k in 0 until g.edgeCount) if (g.edgeFrom[k] != g.edgeTo[k]) { deg[g.edgeFrom[k]]++; deg[g.edgeTo[k]]++ }
        val cellDeg = 0.02
        fun key(i: Long, j: Long) = (i shl 32) xor (j and 0xffffffffL)
        val grid = HashMap<Long, MutableList<DoubleArray>>() // lat, lon, edge
        for (k in 0 until g.edgeCount) for (p in 0 until g.pointCount(k) - 1) {
            val la = g.pointLatE6(k, p) / 1e6; val lo = g.pointLonE6(k, p) / 1e6
            val lb = g.pointLatE6(k, p + 1) / 1e6; val lob = g.pointLonE6(k, p + 1) / 1e6
            val steps = maxOf(1, (TrackStats.distanceM(la, lo, lb, lob) / 100).toInt())
            for (i in 0..steps) {
                val f = i.toDouble() / steps; val lat = la + (lb - la) * f; val lon = lo + (lob - lo) * f
                grid.getOrPut(key(floor(lat / cellDeg).toLong(), floor(lon / cellDeg).toLong())) { ArrayList() } += doubleArrayOf(lat, lon, k.toDouble())
            }
        }
        val radii = doubleArrayOf(100.0, 250.0, 500.0, 1000.0, 2000.0)
        val counts = IntArray(radii.size); var interior = 0
        for (v in 0 until g.nodeCount) {
            if (deg[v] != 1) continue
            val lat = g.nodeLat[v] / 1e6; val lon = g.nodeLon[v] / 1e6
            if (lat - s < 0.03 || n - lat < 0.03 || lon - w < 0.04 || e - lon < 0.04) continue
            interior++
            var best = Double.MAX_VALUE
            val ci = floor(lat / cellDeg).toLong(); val cj = floor(lon / cellDeg).toLong()
            for (di in -1..1) for (dj in -1..1) for (q in grid[key(ci + di, cj + dj)].orEmpty()) {
                val k = q[2].toInt(); if (g.edgeFrom[k] == v || g.edgeTo[k] == v) continue
                val d = TrackStats.distanceM(lat, lon, q[0], q[1]); if (d < best) best = d
            }
            for (i in radii.indices) if (best <= radii[i]) counts[i]++
        }
        return linkedMapOf("interior" to interior, "anyLineWithin_100_250_500_1000_2000m" to counts.toList())
    }

    private fun draw(g: RoutingGraph, c: Comp, routes: List<List<Pair<Double, Double>>>, z: Int, w: Double, s: Double, e: Double, n: Double, file: File) {
        val width = 1800
        val my0 = mercY(n); val my1 = mercY(s)
        val height = (width * (my1 - my0) / ((e - w) / 360)).toInt()
        val img = BufferedImage(width, height, BufferedImage.TYPE_INT_RGB)
        val gr = img.createGraphics()
        gr.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        gr.color = Color.WHITE; gr.fillRect(0, 0, width, height)
        fun px(lon: Double) = ((lon - w) / (e - w) * width)
        fun py(lat: Double) = ((mercY(lat) - my0) / (my1 - my0) * height)
        // tile grid
        gr.color = Color(225, 225, 235); gr.stroke = BasicStroke(1f)
        val tiles = 1 shl z
        for (x in lonX(w, z)..lonX(e, z) + 1) { val lon = x.toDouble() / tiles * 360 - 180; gr.drawLine(px(lon).toInt(), 0, px(lon).toInt(), height) }
        for (y in latY(n, z)..latY(s, z) + 1) { val lat = atan(sinh(PI * (1 - 2.0 * y / tiles))) * 180 / PI; gr.drawLine(0, py(lat).toInt(), width, py(lat).toInt()) }
        for (pass in 0..1) for (k in 0 until g.edgeCount) {
            val cls = g.wayClass(k)
            val inSet = c.label[g.edgeFrom[k]] >= 0 && cls.code >= WayClass.PRIMARY.code || cls == WayClass.PRIMARY
            val main = c.label[g.edgeFrom[k]] == c.largest
            if ((pass == 0) != main) continue
            gr.color = when { !inSet -> Color(190, 190, 190); main -> Color(70, 70, 70); else -> Color(220, 30, 30) }
            gr.stroke = BasicStroke(when (cls) { WayClass.MOTORWAY -> 2.2f; WayClass.TRUNK -> 1.8f; WayClass.PRIMARY -> 1.3f; else -> 0.7f })
            var lx = -1.0; var ly = -1.0
            for (p in 0 until g.pointCount(k)) {
                val x = px(g.pointLonE6(k, p) / 1e6); val y = py(g.pointLatE6(k, p) / 1e6)
                if (p > 0) gr.drawLine(lx.toInt(), ly.toInt(), x.toInt(), y.toInt())
                lx = x; ly = y
            }
        }
        gr.color = Color(30, 90, 230); gr.stroke = BasicStroke(3.5f)
        for (r in routes) for (i in 1 until r.size) gr.drawLine(px(r[i - 1].second).toInt(), py(r[i - 1].first).toInt(), px(r[i].second).toInt(), py(r[i].first).toInt())
        gr.color = Color.BLACK; gr.drawString("z$z: grey = largest component (motorway+trunk+primary), red = other components, light = other classes, blue = routes", 10, 20)
        gr.dispose()
        ImageIO.write(img, "png", file)
    }

    companion object {
        const val DEFAULT_ROUTES = "seattle-spokane:47.6062,-122.3321:47.6588,-117.4260;" +
            "seattle-yakima:47.6062,-122.3321:46.6021,-120.5059;" +
            "bellingham-wallawalla:48.7519,-122.4787:46.0646,-118.3430;" +
            "seattle-portland:47.6062,-122.3321:45.5152,-122.6784;" +
            "seattle-boise:47.6062,-122.3321:43.6150,-116.2023;" +
            "seattle-denver:47.6062,-122.3321:39.7392,-104.9903"
        fun lonX(lon: Double, z: Int) = floor((lon + 180) / 360 * (1 shl z)).toInt()
        fun latY(lat: Double, z: Int) = floor(mercY(lat) * (1 shl z)).toInt()
        fun mercY(lat: Double): Double { val r = lat * PI / 180; return (1 - ln(tan(r) + 1 / cos(r)) / PI) / 2 }
    }
}
