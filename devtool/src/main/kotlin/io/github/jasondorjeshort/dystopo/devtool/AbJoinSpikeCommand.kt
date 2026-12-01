package io.github.jasondorjeshort.dystopo.devtool

import io.github.jasondorjeshort.dystopo.server.*

import com.github.ajalt.clikt.core.CliktCommand
import com.github.ajalt.clikt.core.Context
import com.github.ajalt.clikt.parameters.options.default
import com.github.ajalt.clikt.parameters.options.option
import com.github.ajalt.clikt.parameters.types.double
import io.github.jasondorjeshort.dystopo.gpx.TrackStats
import io.github.jasondorjeshort.dystopo.pmtiles.MiniJson
import io.github.jasondorjeshort.dystopo.pmtiles.PmtilesReader
import io.github.jasondorjeshort.dystopo.pmtiles.PmtilesWriter
import io.github.jasondorjeshort.dystopo.pmtiles.TileType
import io.github.jasondorjeshort.dystopo.routing.RoutingGraph
import io.github.jasondorjeshort.dystopo.routing.RoutingGraphBuilder
import io.github.jasondorjeshort.dystopo.routing.WayAttrs
import io.github.jasondorjeshort.dystopo.routing.WayClass
import java.io.File
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.util.PriorityQueue
import java.util.zip.GZIPInputStream
import kotlin.math.abs

/**
 * T412 MEASUREMENT SPIKE, round 2 (proposal 0073, the critic's objection 2): `devtool spike-ab`. Builds a full-detail A
 * graph from the public source's z14 tiles of a small box round each end, a B graph from held z7 tiles (2-unit snap,
 * 1 km heal), and joins them by **directed transitions**: on the start side A to B only, on the finish side B to A only,
 * once each; from A nodes reached on a primary-or-larger road, onto the nearest point of a B **edge** within
 * --connector-m (projected), only in a B direction within 90 degrees of the A heading; the B edge entered is never
 * travelled back (no U-turn through it), B edges whose middle point lies inside an end box are masked. Drive costs are
 * seconds at the router's class speeds; A keeps its one-ways. Reports the handovers, the legs and the checks as JSON.
 */
class AbJoinSpikeCommand : CliktCommand(name = "spike-ab") {
    override fun help(context: Context) = "T412 measurement spike: one drive over a full-detail A at each end and a coarse B between."

    private val from by option("--from").default("47.4436,-122.3016")
    private val to by option("--to").default("46.6021,-120.5059")
    private val fromBox by option("--from-box").default("-122.33,47.42,-122.27,47.475")
    private val toBox by option("--to-box").default("-120.53,46.58,-120.47,46.62")
    private val bArchive by option("--b").default("out/t412/usheal-z7.pmtiles")
    private val fallbackKm by option("--fallback-km").double().default(40.0)
    private val connectorM by option("--connector-m").double().default(150.0)

    private val speeds = mapOf(WayClass.MOTORWAY to 105.0, WayClass.TRUNK to 85.0, WayClass.PRIMARY to 75.0, WayClass.SECONDARY to 65.0,
        WayClass.TERTIARY to 55.0, WayClass.MINOR to 40.0, WayClass.SERVICE to 15.0, WayClass.TRACK to 15.0)

    private fun drivable(g: RoutingGraph, e: Int) = (speeds[g.wayClass(e)] ?: 0.0) > 0 && g.flags(e) and WayAttrs.MOTOR_NO == 0
    private fun secs(g: RoutingGraph, e: Int, m: Double): Double {
        val tagged = g.speedKmh(e)
        val v = if (tagged > 0) tagged.toDouble() else speeds[g.wayClass(e)] ?: 1.0
        return m / (v / 3.6)
    }
    private fun allows(g: RoutingGraph, e: Int, forward: Boolean): Boolean {
        val f = g.flags(e); return if (forward) f and WayAttrs.ONEWAY_REVERSE == 0 else f and WayAttrs.ONEWAY == 0
    }
    private fun lat(g: RoutingGraph, n: Int) = g.nodeLat[n] / 1e6
    private fun lon(g: RoutingGraph, n: Int) = g.nodeLon[n] / 1e6
    /** Heading of edge e travelled forward (from -> to) or back, at the node it reaches. */
    private fun arriveHeading(g: RoutingGraph, e: Int, forward: Boolean): Double {
        val n = g.pointCount(e)
        val (a, b) = if (forward) n - 2 to n - 1 else 1 to 0
        return TrackStats.bearingDeg(g.pointLatE6(e, a) / 1e6, g.pointLonE6(e, a) / 1e6, g.pointLatE6(e, b) / 1e6, g.pointLonE6(e, b) / 1e6)
    }
    private fun leaveHeading(g: RoutingGraph, e: Int, forward: Boolean): Double {
        val n = g.pointCount(e)
        val (a, b) = if (forward) 0 to 1 else n - 1 to n - 2
        return TrackStats.bearingDeg(g.pointLatE6(e, a) / 1e6, g.pointLonE6(e, a) / 1e6, g.pointLatE6(e, b) / 1e6, g.pointLonE6(e, b) / 1e6)
    }
    private fun diff(a: Double, b: Double): Double { val d = abs(((a - b) % 360 + 540) % 360 - 180); return d }

    private class Dij(val dist: DoubleArray, val predEdge: IntArray, val predFwd: BooleanArray)

    /** Dijkstra over A from an edge snap; [reverse]: costs from each node to the snap (edges travelled toward it). */
    private fun dijkstraA(g: RoutingGraph, snapEdge: Int, frac: Double, reverse: Boolean): Dij {
        val dist = DoubleArray(g.nodeCount) { Double.MAX_VALUE }
        val pe = IntArray(g.nodeCount) { -1 }; val pf = BooleanArray(g.nodeCount)
        val pq = PriorityQueue<Pair<Double, Int>>(compareBy { it.first })
        val len = g.edgeLength[snapEdge].toDouble()
        // forward search: leave the snap toward `to` (travel forward) or `from` (travel back).
        // reverse search: reach the snap from `from` (travel forward along the edge) or from `to` (travel back).
        val toTo = if (!reverse) allows(g, snapEdge, true) else allows(g, snapEdge, false)
        val toFrom = if (!reverse) allows(g, snapEdge, false) else allows(g, snapEdge, true)
        if (toTo) { dist[g.edgeTo[snapEdge]] = secs(g, snapEdge, (1 - frac) * len); pe[g.edgeTo[snapEdge]] = snapEdge; pf[g.edgeTo[snapEdge]] = !reverse; pq += dist[g.edgeTo[snapEdge]] to g.edgeTo[snapEdge] }
        if (toFrom) { val c = secs(g, snapEdge, frac * len); if (c < dist[g.edgeFrom[snapEdge]]) { dist[g.edgeFrom[snapEdge]] = c; pe[g.edgeFrom[snapEdge]] = snapEdge; pf[g.edgeFrom[snapEdge]] = reverse; pq += c to g.edgeFrom[snapEdge] } }
        while (pq.isNotEmpty()) {
            val (d, u) = pq.poll(); if (d > dist[u]) continue
            for (i in g.adjStart[u] until g.adjStart[u + 1]) {
                val code = g.adjEdge[i]; val e = code / 2; val fromSide = code % 2 == 0 // u is the edge's from node
                if (!drivable(g, e)) continue
                // forward search moves u -> other; travel forward along e iff u is its from node.
                val travelForward = if (!reverse) fromSide else !fromSide
                if (!allows(g, e, travelForward)) continue
                val v = if (fromSide) g.edgeTo[e] else g.edgeFrom[e]
                val c = d + secs(g, e, g.edgeLength[e].toDouble())
                if (c < dist[v]) { dist[v] = c; pe[v] = e; pf[v] = travelForward; pq += c to v }
            }
        }
        return Dij(dist, pe, pf)
    }

    private class Proj(val e: Int, val t: Double, val lat: Double, val lon: Double, val m: Double, val fwdHeading: Double)

    /** The nearest point of a usable B edge within [maxM] of (lat, lon). */
    private fun project(b: RoutingGraph, usable: List<Int>, lat: Double, lon: Double, maxM: Double): Proj? {
        var best: Proj? = null
        val mLat = 111_195.0; val mLon = mLat * Math.cos(Math.toRadians(lat))
        for (e in usable) {
            val n = b.pointCount(e); val cum = b.cumulative(e)
            for (k in 0 until n - 1) {
                val ax = (b.pointLonE6(e, k) / 1e6 - lon) * mLon; val ay = (b.pointLatE6(e, k) / 1e6 - lat) * mLat
                val bx = (b.pointLonE6(e, k + 1) / 1e6 - lon) * mLon; val by = (b.pointLatE6(e, k + 1) / 1e6 - lat) * mLat
                val rx = bx - ax; val ry = by - ay; val l2 = rx * rx + ry * ry; if (l2 == 0.0) continue
                val s = (-(ax * rx + ay * ry) / l2).coerceIn(0.0, 1.0)
                val px = ax + s * rx; val py = ay + s * ry; val d = Math.sqrt(px * px + py * py)
                if (d <= maxM && (best == null || d < best.m)) {
                    val along = cum[k] + s * (cum[k + 1] - cum[k])
                    val t = if (cum[n - 1] > 0) along / cum[n - 1] else 0.0
                    best = Proj(e, t, lat + py / mLat, lon + px / mLon, d, Math.toDegrees(Math.atan2(rx, ry)).let { (it + 360) % 360 })
                }
            }
        }
        return best
    }

    override fun run() {
        val (fLat, fLon) = from.split(',').map { it.toDouble() }
        val (tLat, tLon) = to.split(',').map { it.toDouble() }
        val report = linkedMapOf<String, Any?>("from" to from, "to" to to)
        val aStart = buildA(fromBox, "a-from"); val aEnd = buildA(toBox, "a-to")
        report["aFrom"] = mapOf("nodes" to aStart.first.nodeCount, "edges" to aStart.first.edgeCount, "tiles" to aStart.second)
        report["aTo"] = mapOf("nodes" to aEnd.first.nodeCount, "edges" to aEnd.first.edgeCount, "tiles" to aEnd.second)
        val gA = aStart.first; val gZ = aEnd.first
        val bReader = PmtilesReader.open(FileRangeSource(File(bArchive)), Gzip.decompressors)
        val gB = RoutingGraphBuilder(snapUnits = 2.0, healM = 1000.0).build(bReader, "b")
        fun inBox(box: String, la: Double, lo: Double): Boolean { val (w, s, e, n) = box.split(',').map { it.toDouble() }; return lo in w..e && la in s..n }
        // Mask: B edges whose middle point lies inside an end box.
        val masked = HashSet<Int>()
        for (e in 0 until gB.edgeCount) { val m = gB.pointCount(e) / 2; val la = gB.pointLatE6(e, m) / 1e6; val lo = gB.pointLonE6(e, m) / 1e6; if (inBox(fromBox, la, lo) || inBox(toBox, la, lo)) masked += e }
        fun near(box: String): List<Int> {
            val (w, s, e, n) = box.split(',').map { it.toDouble() }
            return (0 until gB.edgeCount).filter { ed -> ed !in masked && (0 until gB.pointCount(ed)).any { k -> val la = gB.pointLatE6(ed, k) / 1e6; val lo = gB.pointLonE6(ed, k) / 1e6; la in s - 0.3..n + 0.3 && lo in w - 0.4..e + 0.4 } }
        }
        val bNearFrom = near(fromBox); val bNearTo = near(toBox)
        report["b"] = mapOf("nodes" to gB.nodeCount, "edges" to gB.edgeCount, "masked" to masked.size, "edgesNearFrom" to bNearFrom.size, "edgesNearTo" to bNearTo.size)

        val sSnap = gA.nearest(fLat, fLon, 500.0)!!; val eSnap = gZ.nearest(tLat, tLon, 500.0)!!
        val dS = dijkstraA(gA, sSnap.edge, sSnap.fraction, reverse = false)
        val dE = dijkstraA(gZ, eSnap.edge, eSnap.fraction, reverse = true)
        // Seeds: (B node, cost, B edge entered (forbidden to travel back), exit A node, projection, angle).
        data class Seed(val node: Int, val cost: Double, val edge: Int, val aNode: Int, val p: Proj, val angle: Double)
        val seeds = ArrayList<Seed>(); var exits = 0; var exitsNoB = 0; var refusedByHeading = 0
        for (u in 0 until gA.nodeCount) {
            if (dS.dist[u] == Double.MAX_VALUE || dS.predEdge[u] < 0) continue
            val e = dS.predEdge[u]
            if (gA.wayClass(e).code < WayClass.PRIMARY.code) continue
            exits++
            val p = project(gB, bNearFrom, lat(gA, u), lon(gA, u), connectorM) ?: run { exitsNoB++; null } ?: continue
            val h = arriveHeading(gA, e, dS.predFwd[u])
            val conn = p.m / (50 / 3.6)
            val len = gB.edgeLength[p.e].toDouble(); val bs = gB.wayClass(p.e)
            for (fwd in listOf(true, false)) {
                val bh = if (fwd) p.fwdHeading else (p.fwdHeading + 180) % 360
                val ang = diff(h, bh)
                if (ang > 90) { refusedByHeading++; continue }
                val node = if (fwd) gB.edgeTo[p.e] else gB.edgeFrom[p.e]
                val part = if (fwd) (1 - p.t) * len else p.t * len
                seeds += Seed(node, dS.dist[u] + conn + secs(gB, p.e, part), p.e, u, p, ang)
            }
        }
        // Fallback (2c at the disc's edge): no primary road reached in the disc, so leave from A nodes within 300 m of
        // the box edge by a straight connector to the nearest B edge within --fallback-km, priced at 40 km/h.
        var fallback = false
        if (seeds.isEmpty()) {
            fallback = true
            val (bw, bs, be, bn) = fromBox.split(',').map { it.toDouble() }
            val far = (0 until gB.edgeCount).filter { it !in masked }
            for (u in 0 until gA.nodeCount) {
                if (dS.dist[u] == Double.MAX_VALUE || dS.predEdge[u] < 0) continue
                val la = lat(gA, u); val lo = lon(gA, u)
                val edgeM = minOf(minOf(la - bs, bn - la) * 111_195.0, minOf(lo - bw, be - lo) * 111_195.0 * Math.cos(Math.toRadians(la)))
                if (edgeM > 300) continue
                exits++
                val p = project(gB, far.filter { ed -> abs(gB.pointLatE6(ed, 0) / 1e6 - la) < 0.6 && abs(gB.pointLonE6(ed, 0) / 1e6 - lo) < 0.8 }, la, lo, fallbackKm * 1000) ?: continue
                val len = gB.edgeLength[p.e].toDouble()
                for (fwd in listOf(true, false)) {
                    val node = if (fwd) gB.edgeTo[p.e] else gB.edgeFrom[p.e]
                    val part = if (fwd) (1 - p.t) * len else p.t * len
                    seeds += Seed(node, dS.dist[u] + p.m / (40 / 3.6) + secs(gB, p.e, part), p.e, u, p, -1.0)
                }
            }
        }
        report["fallbackStraightConnector"] = fallback
        data class Target(val cost: Double, val edge: Int, val aNode: Int, val p: Proj, val angle: Double)
        val targets = HashMap<Int, MutableList<Target>>(); var entries = 0
        for (u in 0 until gZ.nodeCount) {
            if (dE.dist[u] == Double.MAX_VALUE || dE.predEdge[u] < 0) continue
            val e = dE.predEdge[u]
            if (gZ.wayClass(e).code < WayClass.PRIMARY.code) continue
            entries++
            val p = project(gB, bNearTo, lat(gZ, u), lon(gZ, u), connectorM) ?: continue
            val h = leaveHeading(gZ, e, dE.predFwd[u]) // heading leaving u toward the end
            val conn = p.m / (50 / 3.6)
            val len = gB.edgeLength[p.e].toDouble()
            for (fwd in listOf(true, false)) { // arriving at p travelling B forward (from B.from) or back (from B.to)
                val bh = if (fwd) p.fwdHeading else (p.fwdHeading + 180) % 360
                val ang = diff(h, bh)
                if (ang > 90) continue
                val node = if (fwd) gB.edgeFrom[p.e] else gB.edgeTo[p.e]
                val part = if (fwd) p.t * len else (1 - p.t) * len
                targets.getOrPut(node) { ArrayList() } += Target(secs(gB, p.e, part) + conn + dE.dist[u], p.e, u, p, ang)
            }
        }
        // B search (undirected: coarse zooms carry no one-ways), multi-source.
        val dist = DoubleArray(gB.nodeCount) { Double.MAX_VALUE }; val pe = IntArray(gB.nodeCount) { -1 }; val seedOf = arrayOfNulls<Seed>(gB.nodeCount)
        val pq = PriorityQueue<Pair<Double, Int>>(compareBy { it.first })
        for (s in seeds) if (s.cost < dist[s.node]) { dist[s.node] = s.cost; seedOf[s.node] = s; pe[s.node] = -1; pq += s.cost to s.node }
        var best = Double.MAX_VALUE; var bestNode = -1; var bestT: Target? = null; var settled = 0
        val forbid = IntArray(gB.nodeCount) { -1 }
        for (s in seeds) if (seedOf[s.node] === s) forbid[s.node] = s.edge
        while (pq.isNotEmpty()) {
            val (d, u) = pq.poll(); if (d > dist[u]) continue
            if (d >= best) break
            settled++
            targets[u]?.forEach { t -> if (pe[u] != t.edge && !(pe[u] == -1 && seedOf[u]?.edge == t.edge) && d + t.cost < best) { best = d + t.cost; bestNode = u; bestT = t } }
            for (i in gB.adjStart[u] until gB.adjStart[u + 1]) {
                val e = gB.adjEdge[i] / 2; if (e in masked || e == forbid[u]) continue
                val v = if (gB.adjEdge[i] % 2 == 0) gB.edgeTo[e] else gB.edgeFrom[e]
                val c = d + secs(gB, e, gB.edgeLength[e].toDouble())
                if (c < dist[v]) { dist[v] = c; pe[v] = e; seedOf[v] = null; forbid[v] = -1; pq += c to v }
            }
        }
        report["exitCandidates"] = exits; report["exitsWithNoBWithinConnector"] = exitsNoB; report["seedsRefusedByHeading"] = refusedByHeading
        report["seeds"] = seeds.size; report["entryCandidates"] = entries; report["targetNodes"] = targets.size; report["bSettled"] = settled
        if (bestNode < 0) { report["result"] = "no route through B"; println(MiniJson.encode(report)); return }
        // Walk back through B to the seed.
        var u = bestNode; var bKm = 0.0; val bEdges = ArrayList<Int>()
        while (pe[u] >= 0) { val e = pe[u]; bEdges += e; bKm += gB.edgeLength[e]; u = if (gB.edgeTo[e] == u) gB.edgeFrom[e] else gB.edgeTo[e] }
        val seed = seeds.filter { it.node == u }.minBy { it.cost }
        val t = bestT!!
        // U-turn check through B: no B edge used twice, and the entry and exit edges are not travelled back.
        val uTurn = bEdges.size != bEdges.toSet().size || seed.edge in bEdges && bEdges.last() == seed.edge
        fun aKm(g: RoutingGraph, d: Dij, n: Int): Double { var x = n; var m = 0.0; var guard = 0; while (d.predEdge[x] >= 0 && guard++ < 100000) { val e = d.predEdge[x]; m += g.edgeLength[e]; val nx = if (g.edgeTo[e] == x) g.edgeFrom[e] else g.edgeTo[e]; if (nx == x) break; x = nx; if (e == (if (g === gA) sSnap.edge else eSnap.edge)) break }; return m / 1000 }
        val bLegKm = bKm / 1000 + (gB.edgeLength[seed.edge] * (if (seed.node == gB.edgeTo[seed.edge]) 1 - seed.p.t else seed.p.t)) / 1000 +
            (gB.edgeLength[t.edge] * (if (bestNode == gB.edgeFrom[t.edge]) t.p.t else 1 - t.p.t)) / 1000
        val km = aKm(gA, dS, seed.aNode) + seed.p.m / 1000 + bLegKm + t.p.m / 1000 + aKm(gZ, dE, t.aNode)
        report["result"] = linkedMapOf(
            "hours" to Math.round(best / 36) / 100.0, "km" to Math.round(km * 10) / 10.0,
            "aStartKm" to Math.round(aKm(gA, dS, seed.aNode) * 10) / 10.0, "bKm" to Math.round(bLegKm * 10) / 10.0, "aEndKm" to Math.round(aKm(gZ, dE, t.aNode) * 10) / 10.0,
            "handoverOutM" to seed.p.m.toInt(), "handoverOutAngleDeg" to seed.angle.toInt(), "handoverOutAClass" to gA.wayClass(dS.predEdge[seed.aNode]).name, "handoverOutBClass" to gB.wayClass(seed.edge).name,
            "handoverOutAt" to listOf(Math.round(seed.p.lat * 1e4) / 1e4, Math.round(seed.p.lon * 1e4) / 1e4),
            "handoverInM" to t.p.m.toInt(), "handoverInAngleDeg" to t.angle.toInt(), "handoverInAClass" to gZ.wayClass(dE.predEdge[t.aNode]).name, "handoverInBClass" to gB.wayClass(t.edge).name,
            "handoverInAt" to listOf(Math.round(t.p.lat * 1e4) / 1e4, Math.round(t.p.lon * 1e4) / 1e4),
            "bEdges" to bEdges.size, "bUTurn" to uTurn, "aOnewaysKept" to true,
            "bClassesKm" to bEdges.groupBy { gB.wayClass(it).name }.mapValues { (_, l) -> Math.round(l.sumOf { gB.edgeLength[it].toDouble() } / 1000) },
        )
        println(MiniJson.encode(report))
    }

    private fun buildA(box: String, tag: String): Pair<RoutingGraph, Int> {
        val (w, s, e, n) = box.split(',').map { it.trim().toDouble() }
        val z = 14
        val cacheRoot = File(System.getenv("DYSTOPO_CACHE") ?: "cache")
        val tj = MiniJson.parseObject(File(cacheRoot, "openfreemap/planet.json").readText())
        val template = (tj["tiles"] as List<*>)[0] as String
        val build = template.substringAfter("/planet/").substringBefore('/')
        val http = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NORMAL).build()
        val x0 = CoarseGraphSpikeCommand.lonX(w, z); val x1 = CoarseGraphSpikeCommand.lonX(e, z)
        val y0 = CoarseGraphSpikeCommand.latY(n, z); val y1 = CoarseGraphSpikeCommand.latY(s, z)
        require((x1 - x0 + 1) * (y1 - y0 + 1) <= 40) { "end box over 40 z14 tiles" }
        val writer = PmtilesWriter(TileType.MVT); var count = 0
        for (x in x0..x1) for (y in y0..y1) {
            val f = File(cacheRoot, "openfreemap/$build/$z/$x/$y.pbf")
            if (!f.isFile) {
                val req = HttpRequest.newBuilder(URI(template.replace("{z}", "$z").replace("{x}", "$x").replace("{y}", "$y")))
                    .header("User-Agent", "dystopo-devtool/0.1 (+https://github.com/jasondorjeshort/dystopo)").header("Accept-Encoding", "gzip").build()
                val resp = http.send(req, HttpResponse.BodyHandlers.ofByteArray())
                if (resp.statusCode() != 200) error("HTTP ${resp.statusCode()} for $z/$x/$y")
                var body = resp.body()
                if (body.size > 2 && body[0] == 0x1f.toByte() && body[1] == 0x8b.toByte()) body = GZIPInputStream(body.inputStream()).use { it.readAllBytes() }
                f.parentFile.mkdirs(); f.writeBytes(body)
            }
            val bytes = f.readBytes(); if (bytes.isNotEmpty()) { writer.addTile(z, x, y, bytes); count++ }
        }
        val pm = File("out/t412/$tag.pmtiles")
        pm.outputStream().buffered().use { os -> writer.finish({ os.write(it) }, """{"dystopo:profile":"openmaptiles"}""", w, s, e, n, minZoom = z, maxZoom = z) }
        return RoutingGraphBuilder().build(PmtilesReader.open(FileRangeSource(pm), Gzip.decompressors), pm.name) to count
    }
}
