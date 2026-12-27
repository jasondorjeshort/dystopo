package io.github.jasondorjeshort.dystopo.routing

import io.github.jasondorjeshort.dystopo.geo.WebMercator
import io.github.jasondorjeshort.dystopo.gpx.TrackStats
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/**
 * One graph tile the router has loaded (T76): the tile's [graph] and where its nodes continue into
 * other pieces. A node within [GraphPieces.JOIN_M] of a tile border of the source zoom (z14 for packs:
 * every line of a pack ends at those borders, and the graph tile borders are among them) is a
 * boundary node; the router looks for its twin, a node at the same place, in the pieces around it.
 * Within one graph file twins sit at exactly the same microdegrees (the tiler writes a cut into both
 * tiles); between two packs the lines were clipped separately, so a twin may be up to
 * [GraphPieces.JOIN_M] away, or [GraphPieces.CUT_JOIN_M] for a road's own two cut ends (T577, [twinOf]),
 * or [GraphPieces.DEPTH_JOIN_M] for those of two routing pieces read at different zooms (T578d, [depthTwin]; made at load, nothing of it is
 * in a piece's file). T89: a twin has the same level ([RoutingGraph.nodeLevel]): a bridge or
 * tunnel cut at a border joins only the same structure on the other side, never the road beneath.
 */
class GraphPiece(
    /**
     * Which graph file the piece came from: its index in the [GraphPieces] that first loaded it. A shared
     * [GraphTileCache] hands the same piece to later routers whose lists may be ordered differently, so
     * the router tells files apart by [RoutingGraph.source] (T77), not by this index.
     */
    val archive: Int,
    val x: Int,
    val y: Int,
    val graph: RoutingGraph,
    /** Zoom of the borders whose nodes may continue elsewhere; negative for a piece that is the whole network. */
    private val joinZoom: Int,
    /** T77: set on a [DriveOverlay] piece (its edges are shortcuts through the tile, priced and expanded by it). */
    val overlay: DriveOverlay.Overlay? = null,
) {
    /** Nodes that may continue in another piece. */
    val boundary: BooleanArray by lazy {
        BooleanArray(graph.nodeCount) { n ->
            joinZoom >= 0 && borderM(n) <= 2 * GraphPieces.JOIN_M
        }
    }

    /** Metres from node [n] to the nearest border of [joinZoom]. */
    private fun borderM(n: Int): Double {
        val lat = graph.nodeLat[n] / E6
        val fx = WebMercator.lonToX(graph.nodeLon[n] / E6, joinZoom)
        val fy = WebMercator.latToY(lat, joinZoom)
        val tileM = WebMercator.EARTH_CIRCUMFERENCE_M * cos(lat * PI / 180) / (1L shl joinZoom)
        val dx = min(fx - floor(fx), floor(fx) + 1 - fx) * tileM
        val dy = min(fy - floor(fy), floor(fy) + 1 - fy) * tileM
        return min(dx, dy)
    }

    /** Boundary nodes by exact position and level, and in cells of about [CELL_DEG] for the tolerant match. */
    private val exact: HashMap<Long, Int> by lazy {
        HashMap<Long, Int>().also { m -> for (n in boundary.indices) if (boundary[n]) m.putIfAbsent(pos(graph.nodeLon[n], graph.nodeLat[n], graph.nodeLevel[n].toInt()), n) }
    }
    private val cells: HashMap<Long, IntList> by lazy {
        HashMap<Long, IntList>().also { m ->
            for (n in boundary.indices) if (boundary[n]) m.getOrPut(cell(graph.nodeLon[n], graph.nodeLat[n])) { IntList(2) }.add(n)
        }
    }

    /**
     * This piece's node of [level] at ([lonE6], [latE6]): exactly there, else (with [tolerant]) the nearest
     * boundary node of that level within [GraphPieces.JOIN_M]; -1 when there is none.
     */
    fun twin(lonE6: Int, latE6: Int, tolerant: Boolean, level: Int = 0): Int {
        exact[pos(lonE6, latE6, level)]?.let { return it }
        return if (tolerant) nearest(lonE6, latE6, level, GraphPieces.JOIN_M) else -1
    }

    /**
     * This piece's node that node [n] of [from] continues at, -1 when there is none: what the router steps to. The exact twin,
     * between two graph files else the nearest within [GraphPieces.JOIN_M] ([nearTwin]), else [cutTwin], else [depthTwin].
     */
    fun twinOf(from: GraphPiece, n: Int): Int {
        val g = from.graph
        val m = twin(g.nodeLon[n], g.nodeLat[n], tolerant = false, level = g.nodeLevel[n].toInt())
        if (m >= 0 || graph.source == g.source) return m
        val near = nearTwin(from, n)
        if (near >= 0) return near
        val cut = cutTwin(from, n)
        return if (cut >= 0) cut else depthTwin(from, n)
    }

    /** T577: a routing piece of one map block (its fingerprint a [PieceKey]); T578b: or that block's overlay cell. */
    private val routingPiece: Boolean = PieceKey.isKey(graph.source.fingerprint)

    /** T578b: the ways that meet at a node: the graph's own edges there, or, a cell's edges being shortcuts, those of the tile it was made from. */
    private fun wayCount(n: Int): Int = overlay?.ways?.count(n) ?: (graph.adjStart[n + 1] - graph.adjStart[n])
    private fun wayClassAt(n: Int, i: Int): Byte = overlay?.ways?.let { it.wayClass[it.start[n] + i] } ?: graph.edgeClass[graph.adjEdge[graph.adjStart[n] + i] shr 1]
    private fun wayNameAt(n: Int, i: Int): String? = if (overlay != null) overlay.ways.let { it.name[it.start[n] + i] } else graph.name(graph.adjEdge[graph.adjStart[n] + i] shr 1)

    /** Whether way [i] at node [n] here and way [k] at node [m] of [other] have one class and name. */
    private fun sameWay(n: Int, i: Int, other: GraphPiece, m: Int, k: Int): Boolean =
        wayClassAt(n, i) == other.wayClassAt(m, k) && wayNameAt(n, i) == other.wayNameAt(m, k)

    /**
     * The boundary node of node [n]'s level within [GraphPieces.JOIN_M] of it, the nearest. T577: between two routing pieces only a
     * node that may be the same place ([mayMeet]): each block's tiles hold what crosses its border, so a road that ends short of
     * the border goes on nowhere, however near another block's road passes. Packs were clipped each its own way, and take any.
     */
    private fun nearTwin(from: GraphPiece, n: Int): Int {
        val g = from.graph
        val pieces = routingPiece && from.routingPiece
        return nearest(g.nodeLon[n], g.nodeLat[n], g.nodeLevel[n].toInt(), GraphPieces.JOIN_M) { m -> !pieces || mayMeet(from, n, m) }
    }

    /**
     * T577: whether node [m] here and node [n] of [from], within [GraphPieces.JOIN_M], may be one place of the network: within the
     * builder's snap ([RoutingGraphBuilder.SNAP_M]: one build over both would merge them), or a way of one class and name at
     * both, or both cut at the border itself. Not "on the border" alone: the snap pulls a cut end onto a vertex up to 1 m inside,
     * and a road's dead end can lie as near.
     */
    private fun mayMeet(from: GraphPiece, n: Int, m: Int): Boolean {
        val g = from.graph
        if (TrackStats.distanceM(g.nodeLat[n] / E6, g.nodeLon[n] / E6, graph.nodeLat[m] / E6, graph.nodeLon[m] / E6) <= RoutingGraphBuilder.SNAP_M) return true
        if (borderM(m) <= ROUND_M && from.borderM(n) <= ROUND_M) return true
        for (i in 0 until wayCount(m)) for (k in 0 until from.wayCount(n)) if (sameWay(m, i, from, n, k)) return true
        return false
    }

    /**
     * T577 (ADR 0089 item 11): the other end of a road cut at a border and simplified apart by the two tiles, up to
     * [GraphPieces.CUT_JOIN_M] away: what the build's border join (T524) does where it sees both sides, by the same rule. Both
     * nodes are [cutEnd]s in different squares, of one level, class and name, each the nearest such end to the other, and
     * neither has a [nearTwin] (so the step goes both ways or not at all). A junction, a carriageway
     * already joined and a road that ends beside another stay apart.
     */
    fun cutTwin(from: GraphPiece, n: Int): Int {
        if (from.x == x && from.y == y || !from.cutEnd(n)) return -1
        val m = nearestCutEnd(from, n)
        if (m < 0 || from.nearestCutEnd(this, m) != n) return -1
        return if (nearTwin(from, n) < 0 && from.nearTwin(this, m) < 0) m else -1
    }

    /** This piece's [cutEnd] nearest to cut end [n] of [from], of its level, class and name, within [GraphPieces.CUT_JOIN_M]; else -1. */
    private fun nearestCutEnd(from: GraphPiece, n: Int): Int {
        val g = from.graph
        return nearest(g.nodeLon[n], g.nodeLat[n], g.nodeLevel[n].toInt(), GraphPieces.CUT_JOIN_M) { m ->
            cutEnd(m) && sameWay(m, 0, from, n, 0)
        }
    }

    /**
     * T578d: the other end of a road cut at the border of two routing pieces read at different zooms. Each zoom's tiles draw the road with
     * points of their own, so its two ends lie up to [GraphPieces.DEPTH_JOIN_M] apart, and the shallower tiles leave out names. Both are
     * [cutEnd]s on the shared border that nothing of today's rule joins, of one level and class, of one name or one of them without, and a
     * car leaving by the one can go on by the other. A trail of two names joins too, up to [GraphPieces.TRAIL_JOIN_M]: a z12 tile names it
     * by the hiking route that it is part of, a deeper one by its own name. Each is the other's nearest such end, and neither has another
     * within twice the distance: where it is not plain which road goes on, none does. Pieces of one zoom never join this way.
     *
     * What it cannot tell, all at z11, whose tiles have few names and no bridges: the two carriageways of a road where only one of them has
     * an end on the other side, and a bridge from the road of its class under it that is cut on the same border.
     */
    fun depthTwin(from: GraphPiece, n: Int): Int {
        if (!routingPiece || !from.routingPiece || graph.source.zoom == from.graph.source.zoom || !from.cutEnd(n)) return -1
        if (abs(from.x - x) + abs(from.y - y) != 1 || !from.openEnd(n, this)) return -1
        val m = from.onlyEnd(n, this)
        return if (m >= 0 && onlyEnd(m, from) == n) m else -1
    }

    /** The one open end of [to] that end [n] here may go on at ([depthTwin]); -1 for none, or none that is plainly the one. */
    private fun onlyEnd(n: Int, to: GraphPiece): Int {
        var best = -1
        var bestD = Double.POSITIVE_INFINITY
        var nextD = Double.POSITIVE_INFINITY
        for (m in to.cutEnds) {
            if (to.graph.nodeLevel[m] != graph.nodeLevel[n]) continue
            val d = TrackStats.distanceM(graph.nodeLat[n] / E6, graph.nodeLon[n] / E6, to.graph.nodeLat[m] / E6, to.graph.nodeLon[m] / E6)
            if (d > 2 * GraphPieces.DEPTH_JOIN_M || d >= nextD || !goesOn(n, to, m, d) || !to.openEnd(m, this)) continue
            if (d < bestD) { nextD = bestD; bestD = d; best = m } else nextD = d
        }
        return if (bestD <= GraphPieces.DEPTH_JOIN_M && nextD > 2 * bestD) best else -1
    }

    /** Whether end [n] here lies on the border shared with [to] and has no twin there by the rule for any two pieces. */
    private fun openEnd(n: Int, to: GraphPiece): Boolean {
        val z = PartitionedGraphBuild.ZOOM
        val lat = graph.nodeLat[n] / E6
        val off = if (to.x != x) WebMercator.lonToX(graph.nodeLon[n] / E6, z) - max(x, to.x) else WebMercator.latToY(lat, z) - max(y, to.y)
        if (abs(off) * WebMercator.EARTH_CIRCUMFERENCE_M * cos(lat * PI / 180) / (1L shl z) > CUT_M) return false
        return to.twin(graph.nodeLon[n], graph.nodeLat[n], tolerant = false, level = graph.nodeLevel[n].toInt()) < 0 && to.nearTwin(this, n) < 0 && to.cutTwin(this, n) < 0
    }

    /** Whether the ways at ends [n] here and [m] of [to] may be one road, by class, name and the way cars go, [d] metres apart. */
    private fun goesOn(n: Int, to: GraphPiece, m: Int, d: Double): Boolean {
        val cls = wayClassAt(n, 0)
        if (cls != to.wayClassAt(m, 0)) return false
        val a = wayNameAt(n, 0)
        val b = to.wayNameAt(m, 0)
        val trail = cls <= WayClass.TRACK.code && d <= GraphPieces.TRAIL_JOIN_M
        return (a == null || b == null || a == b || trail) && (comes(n) && to.leaves(m) || leaves(n) && to.comes(m))
    }

    /** Whether a car at end [n] can go into the piece, and out of it there. */
    private fun leaves(n: Int): Boolean = goes(n, WayAttrs.ONEWAY_REVERSE, WayAttrs.ONEWAY)
    private fun comes(n: Int): Boolean = goes(n, WayAttrs.ONEWAY, WayAttrs.ONEWAY_REVERSE)
    private fun goes(n: Int, notFrom: Int, notTo: Int): Boolean {
        val g = graph
        if (g.adjStart[n] == g.adjStart[n + 1]) return true // a cell's end no shortcut leads to: nothing is known of it
        for (i in g.adjStart[n] until g.adjStart[n + 1]) {
            val a = g.adjEdge[i]
            if (g.flags(a shr 1) and (if (a and 1 == 0) notFrom else notTo) == 0) return true
        }
        return false
    }

    /** Every [cutEnd]: some tens in a piece. */
    private val cutEnds: IntArray by lazy { (0 until graph.nodeCount).filter(::cutEnd).toIntArray() }

    /** Whether node [n] is where one way alone was cut at a tile border: on the border, with one edge (in a cell, one in its tile). */
    private fun cutEnd(n: Int): Boolean = boundary[n] && wayCount(n) == 1 && borderM(n) <= CUT_M

    /** The boundary node of [level] that is [ok], nearest to the point within [width] metres; -1 when there is none. */
    private inline fun nearest(lonE6: Int, latE6: Int, level: Int, width: Double, ok: (Int) -> Boolean = { true }): Int {
        val cx = floor(lonE6 / CELL_E6).toLong()
        val cy = floor(latE6 / CELL_E6).toLong()
        var best = -1
        var bestD = width
        for (dy in -1L..1L) for (dx in -1L..1L) {
            val list = cells[((cx + dx) shl 32) xor ((cy + dy) and 0xFFFFFFFFL)] ?: continue
            for (i in 0 until list.size) {
                val n = list[i]
                if (graph.nodeLevel[n].toInt() != level || !ok(n)) continue
                val d = TrackStats.distanceM(latE6 / E6, lonE6 / E6, graph.nodeLat[n] / E6, graph.nodeLon[n] / E6)
                if (d <= bestD) { bestD = d; best = n }
            }
        }
        return best
    }

    /**
     * T102: every node by exact position (any level), sorted, for the turn directions' junction lookups: 12 bytes a
     * node, built on the first [nodesAt] (a route's directions read the pieces along it; searches never need it).
     */
    private val byPosition: Pair<LongArray, IntArray> by lazy {
        val g = graph
        val keys = LongArray(g.nodeCount) { pos(g.nodeLon[it], g.nodeLat[it], 0) }
        val order = (0 until g.nodeCount).sortedBy { keys[it] }
        LongArray(order.size) { keys[order[it]] } to IntArray(order.size) { order[it] }
    }

    /** T102: the nodes of this piece at exactly ([lonE6], [latE6]), any level (a bridge cut and the road below can share a place). */
    fun nodesAt(lonE6: Int, latE6: Int): List<Int> {
        val (keys, nodes) = byPosition
        val k = pos(lonE6, latE6, 0)
        var lo = 0
        var hi = keys.size
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (keys[mid] < k) lo = mid + 1 else hi = mid
        }
        if (lo >= keys.size || keys[lo] != k) return emptyList()
        val out = ArrayList<Int>(2)
        while (lo < keys.size && keys[lo] == k) out += nodes[lo++]
        return out
    }

    override fun toString() = "piece $archive:$x/$y (${graph.nodeCount} nodes)"

    private companion object {
        const val E6 = 1e6
        const val CELL_DEG = 0.0001
        const val CELL_E6 = CELL_DEG * E6
        /** T577: a node this close to a border (metres) lies on it: a clipped end, moved only by the microdegree rounding. */
        const val CUT_M = 0.5
        /** T577: a node on the border itself: what rounding to microdegrees leaves (0.06 m), and a hair more. */
        const val ROUND_M = 0.1
        /** Position and level in one key: the level in the top bits, where valid microdegrees leave room for it. */
        fun pos(lon: Int, lat: Int, level: Int): Long = (lon.toLong() shl 32) xor (lat.toLong() and 0xFFFFFFFFL) xor (level.toLong() shl 62)
        fun cell(lon: Int, lat: Int): Long = (floor(lon / CELL_E6).toLong() shl 32) xor (floor(lat / CELL_E6).toLong() and 0xFFFFFFFFL)
    }
}

/**
 * Where a [TileRouter] gets its graph: the pieces in each tile of a grid at [tileZoom], loaded on
 * demand. A remote or hierarchical source (T77) can stand behind the same shape.
 */
interface GraphPieces {
    /** Zoom of the tile grid ([GraphTiler.ZOOM] for graph files; 0 for one whole graph). */
    val tileZoom: Int

    /** True when there is no network at all (no tiles anywhere). */
    val isEmpty: Boolean

    /**
     * T89: how many graph files make up this network (the component summary is conclusive on its own only
     * when there is one); [Int.MAX_VALUE] when unknown.
     */
    val fileCount: Int get() = Int.MAX_VALUE

    /** The pieces of tile ([x], [y]) from every graph that has one there (loads them; may be empty). */
    fun pieces(x: Int, y: Int): List<GraphPiece>

    /**
     * T77: which graphs have tile ([x], [y]), as (index, source), without loading it; null when this
     * source cannot tell (then [pieces] is the way to know).
     */
    fun sources(x: Int, y: Int): List<Pair<Int, GraphSource>>? = null

    /** T77: the piece of graph [index] at tile ([x], [y]), loading only that one; null when absent. */
    fun piece(index: Int, x: Int, y: Int): GraphPiece? = pieces(x, y).firstOrNull { it.archive == index }

    /** T578b: whether the ground of tile ([x], [y]) is held and its piece is still to be built, so that a road into it goes on nowhere yet ([MetGaps]). */
    fun lacks(x: Int, y: Int): Boolean = false

    /** T578d: the bytes of tile ([x], [y]) in every graph file that has one, by their headers: no piece is read for it. 0: this source has no files. */
    fun fileBytes(x: Int, y: Int): Long = 0

    /** Tiles at [tileZoom] that may hold network within the box, as (x, y). */
    fun tilesIn(west: Double, south: Double, east: Double, north: Double): List<Pair<Int, Int>> {
        val z = tileZoom
        val n = (1 shl z) - 1
        val x0 = floor(WebMercator.lonToX(west, z)).toInt().coerceIn(0, n)
        val x1 = floor(WebMercator.lonToX(east, z)).toInt().coerceIn(0, n)
        val y0 = floor(WebMercator.latToY(north, z)).toInt().coerceIn(0, n)
        val y1 = floor(WebMercator.latToY(south, z)).toInt().coerceIn(0, n)
        val out = ArrayList<Pair<Int, Int>>()
        for (y in y0..y1) for (x in x0..x1) out += x to y
        return out
    }

    companion object {
        /** How far apart two nodes of different packs may be and still be one junction (lines clipped separately). */
        const val JOIN_M = 2.0

        /** T577: how far apart the two cut ends of one road may be and still join ([GraphPiece.cutTwin]): the build's own width (T524). */
        const val CUT_JOIN_M = RoutingGraphBuilder.BORDER_JOIN_M

        /** T578d: how far apart one road's two ends may be between pieces read at different zooms ([GraphPiece.depthTwin]). */
        const val DEPTH_JOIN_M = 15.0

        /** T578d: the same for a path or track whose two ends have different names. */
        const val TRAIL_JOIN_M = 5.0
    }
}

/** One in-memory graph as a single piece (what `Router(graph)` routes on): no tiles, no joins. */
class WholeGraph(val graph: RoutingGraph) : GraphPieces {
    private val piece = GraphPiece(0, 0, 0, graph, joinZoom = -1)
    override val tileZoom: Int get() = 0
    override val isEmpty: Boolean get() = graph.edgeCount == 0
    override val fileCount: Int get() = 1
    override fun pieces(x: Int, y: Int): List<GraphPiece> = if (x == 0 && y == 0) listOf(piece) else emptyList()
}

/**
 * Decoded graph tiles shared by every route, least recently used dropped first once their
 * [GraphPiece.graph] sizes ([RoutingGraph.approxBytes], derived indexes included) pass [maxBytes].
 * A route keeps strong references to the pieces it uses, so eviction never pulls a tile from under
 * a search. commonMain has no locks: on a platform with threads pass [lock] (on the JVM
 * `{ block -> synchronized(obj) { block() } }`); tile reads and decoding run outside it.
 *
 * T89: a tile that fails its checksum or does not decode is remembered as corrupt (a negative cache,
 * cleared by [forget] when the file is rebuilt), so later routes skip it at once instead of reading and
 * checking it again; [corrupt] lists them for status pages and the rebuild decision.
 */
class GraphTileCache(
    val maxBytes: Long = DEFAULT_MAX_BYTES,
    private val lock: (() -> Unit) -> Unit = { it() },
) {
    private class Key(val archive: GraphTileArchive, val x: Int, val y: Int) {
        override fun equals(other: Any?) = other is Key && other.archive === archive && other.x == x && other.y == y
        override fun hashCode() = (archive.hashCode() * 31 + x) * 31 + y
    }

    // Insertion order = recency (re-inserted on each hit).
    private val map = LinkedHashMap<Key, GraphPiece>()
    var loads = 0L
        private set
    var hits = 0L
        private set
    var evictions = 0L
        private set
    var loadErrors = 0L
        private set
    /** T89: lookups answered from the negative cache (a tile known to be corrupt, not read again). */
    var corruptHits = 0L
        private set
    private val bad = LinkedHashMap<Key, String>()

    /** The piece for tile ([x], [y]) of [archive] (index [index] in the caller's list), loading it when needed; null when absent or corrupt. */
    fun get(archive: GraphTileArchive, index: Int, x: Int, y: Int): GraphPiece? {
        if (!archive.has(x, y)) return null
        val k = Key(archive, x, y)
        var hit: GraphPiece? = null
        var known = false
        lock {
            map.remove(k)?.let { p -> hits++; map[k] = p; hit = p }
            if (hit == null && bad.containsKey(k)) { corruptHits++; known = true }
        }
        hit?.let { return it }
        if (known) return null
        val g = try {
            archive.tile(x, y)
        } catch (e: IllegalArgumentException) {
            lock {
                loadErrors++
                bad[k] = e.message ?: e.toString()
                while (bad.size > MAX_CORRUPT) { val it = bad.keys.iterator(); it.next(); it.remove() }
            }
            return null
        } ?: return null
        var p = GraphPiece(index, x, y, g, joinZoom = maxOf(archive.source.zoom, archive.tileZoom)) // the deeper borders include the other zoom's
        lock {
            val other = map[k] // another thread loaded it meanwhile
            if (other != null) p = other else {
                loads++
                map[k] = p
                trim()
            }
        }
        return p
    }

    private fun trim() {
        var total = map.values.sumOf { it.graph.approxBytes() }
        val it = map.entries.iterator()
        while (total > maxBytes && map.size > 1 && it.hasNext()) {
            val e = it.next()
            total -= e.value.graph.approxBytes()
            it.remove()
            evictions++
        }
    }

    /** Drops every tile of [archive] (its file was rebuilt or its pack removed), and what is known about its corrupt tiles. */
    fun forget(archive: GraphTileArchive) = lock { map.keys.removeAll { it.archive === archive }; bad.keys.removeAll { it.archive === archive } }

    fun clear() = lock { map.clear(); bad.clear() }

    /** T578d: whether [file]'s piece was found corrupt, or its file gone, when a search came to it ([corrupt]), or its header unreadable ([PieceFile.unreadable]). Reads nothing. */
    fun isCorrupt(file: PieceFile): Boolean {
        val a = file.ifOpen ?: return file.unreadable
        var known = false
        lock { known = bad.containsKey(Key(a, file.x, file.y)) }
        return known
    }

    /** T89: the tiles found corrupt, as (file, x, y, message). */
    fun corrupt(): List<Map<String, Any?>> {
        var out: List<Map<String, Any?>> = emptyList()
        lock { out = bad.map { (k, m) -> linkedMapOf("file" to k.archive.source.file, "x" to k.x, "y" to k.y, "error" to m) } }
        return out
    }

    fun json(): Map<String, Any?> {
        var out: Map<String, Any?> = emptyMap()
        lock {
            out = linkedMapOf(
                "tiles" to map.size, "bytes" to map.values.sumOf { it.graph.approxBytes() }, "maxBytes" to maxBytes,
                "loads" to loads, "hits" to hits, "evictions" to evictions, "loadErrors" to loadErrors,
                "corruptTiles" to bad.size, "corruptHits" to corruptHits, // T89
            )
        }
        return out
    }

    companion object {
        /** 32 MB: every graph tile of a few national-park packs. */
        const val DEFAULT_MAX_BYTES = 32L shl 20

        /** T89: corrupt tiles remembered at most (oldest forgotten first). */
        const val MAX_CORRUPT = 1024
    }
}

/**
 * T577 (ADR 0089 item 11): one routing piece's file, known by its square ([x], [y] at [GraphTiler.ZOOM]) without being opened:
 * a phone holds one a map block, thousands of them. Its header is read when a route first asks for the square, its body when
 * the piece is needed; the decoded piece then lives in the [GraphTileCache], keyed by [archive], so keep one object a file for
 * as long as the file stands (a rebuilt file is a new object).
 *
 * [read] (offset, length) opens the file, reads and closes it, so no piece holds a file open between reads: what is open at
 * once is at most the threads reading, however many pieces there are. It returns fewer bytes when the file is shorter, none
 * when it is gone. A piece is read three times in all (two short reads for the header).
 */
class PieceFile(val x: Int, val y: Int, private val read: (offset: Long, length: Int) -> ByteArray) {
    private val opening = lazy {
        try {
            val a = GraphTileFile.open(read)
            require(a.tileZoom == GraphTiler.ZOOM && a.entries.all { it.x == x && it.y == y }) { "not the routing piece of ${GraphTiler.ZOOM}/$x/$y" }
            a to null
        } catch (e: IllegalArgumentException) {
            null to (e.message ?: e.toString())
        }
    }
    private val opened: Pair<GraphTileArchive?, String?> by opening

    /** The open file; null when it is no readable piece of this square ([error] says why, and it is not read again). Reads the header the first time. */
    val archive: GraphTileArchive? get() = opened.first
    val error: String? get() = opened.second

    /** T578d: [archive] once something has asked for it, null before: this reads nothing. */
    val ifOpen: GraphTileArchive? get() = if (opening.isInitialized()) opened.first else null

    /** T578d: whether something has asked for [archive] and there is none: this reads nothing. */
    val unreadable: Boolean get() = opening.isInitialized() && opened.first == null
}

/**
 * The graph files of every pack, as one tiled network (T76): a tile is looked up in each file, and
 * pieces from different packs join at their boundary nodes, so a route runs across pack borders.
 * All files must share one tile zoom.
 *
 * T577: [files], the routing pieces, are found through an index by square, so a tile asks the few files that lie on it and
 * never the others, and the pieces no route comes near are not opened. In the [GraphPieces] indexes they follow [archives].
 *
 * T578b: [find] gives a square's piece when a search first comes there, so a network needs no list of its pieces beforehand. It
 * gives the same object for a square each time (or a route's steps would leave a piece they entered). [lacking]: whether a square
 * [find] gives nothing for is one whose piece is still to be built ([GraphPieces.lacks]).
 */
class TiledGraph(
    val archives: List<GraphTileArchive>, val cache: GraphTileCache = GraphTileCache(), val files: List<PieceFile> = emptyList(),
    val find: ((x: Int, y: Int) -> PieceFile?)? = null,
    private val lacking: ((x: Int, y: Int) -> Boolean)? = null,
) : GraphPieces {
    init {
        require(archives.map { it.tileZoom }.distinct().size <= 1) { "graph files with different tile zooms: ${archives.map { it.tileZoom }}" }
        require(files.isEmpty() && find == null || archives.all { it.tileZoom == GraphTiler.ZOOM }) { "routing pieces lie at z${GraphTiler.ZOOM}" }
    }

    /** T577: the places in [files] by square. */
    private val bySquare: Map<Long, IntList> = HashMap<Long, IntList>(files.size * 2).also { m ->
        files.forEachIndexed { i, f -> m.getOrPut(GraphTileArchive.key(f.x, f.y)) { IntList(1) }.add(i) }
    }

    /** Every open file on the square, with its index; an archive may still lack the tile. */
    private inline fun at(x: Int, y: Int, each: (Int, GraphTileArchive) -> Unit) {
        for (i in archives.indices) each(i, archives[i])
        bySquare[GraphTileArchive.key(x, y)]?.let { here -> for (k in 0 until here.size) files[here[k]].archive?.let { each(archives.size + here[k], it) } }
        if (find != null && x in 0 until SIDE && y in 0 until SIDE) find.invoke(x, y)?.archive?.let { each(archives.size + files.size + y * SIDE + x, it) }
    }

    /** The graph [sources] and [pieces] number [index]: a found piece's number is its square's, after the listed ones. */
    private fun numbered(index: Int): GraphTileArchive? {
        archives.getOrNull(index)?.let { return it }
        files.getOrNull(index - archives.size)?.let { return it.archive }
        val n = index - archives.size - files.size
        return if (find == null || n !in 0 until SIDE * SIDE) null else find.invoke(n % SIDE, n / SIDE)?.archive
    }

    override val tileZoom: Int = archives.firstOrNull()?.tileZoom ?: GraphTiler.ZOOM
    /** True with no file at all; a routing piece counts unopened, so a network of pieces without a road is not empty here. */
    override val isEmpty: Boolean get() = archives.all { it.entries.isEmpty() } && files.isEmpty() && find == null
    override val fileCount: Int get() = if (find != null) Int.MAX_VALUE else archives.size + files.size

    override fun pieces(x: Int, y: Int): List<GraphPiece> = ArrayList<GraphPiece>(1).also { out -> at(x, y) { i, a -> cache.get(a, i, x, y)?.let { out += it } } }

    override fun sources(x: Int, y: Int): List<Pair<Int, GraphSource>> = ArrayList<Pair<Int, GraphSource>>(1).also { out -> at(x, y) { i, a -> if (a.has(x, y)) out += i to a.source } }

    override fun piece(index: Int, x: Int, y: Int): GraphPiece? =
        numbered(index)?.let { cache.get(it, index, x, y) }

    override fun lacks(x: Int, y: Int): Boolean = lacking != null && x in 0 until SIDE && y in 0 until SIDE && lacking.invoke(x, y) && archives.none { it.has(x, y) }

    override fun fileBytes(x: Int, y: Int): Long { var n = 0L; at(x, y) { _, a -> n += a.bytes(x, y) }; return n }

    /** Whole-network figures: what keeping every tile in memory would take (the T76 comparison; without what [find] gives). */
    fun wholeBytes(): Long = (archives + files.mapNotNull { it.archive }).sumOf { a -> a.entries.sumOf { e -> a.tile(e.x, e.y)?.let { g -> g.adjStart; g.nearest(0.0, 0.0, 1.0); g.approxBytes() } ?: 0L } }

    companion object {
        /** The squares a side at [GraphTiler.ZOOM]. */
        private const val SIDE = 1 shl GraphTiler.ZOOM

        /** Bounding box test helper: tiles whose square lies within [m] metres of a point. */
        fun around(lat: Double, lon: Double, m: Double): DoubleArray {
            val dLat = m / 111_195.0
            val dLon = m / (111_195.0 * max(0.01, cos(lat * PI / 180)))
            return doubleArrayOf(lon - dLon, lat - dLat, lon + dLon, lat + dLat)
        }
    }
}
