package io.github.jasondorjeshort.dystopo.routing

import io.github.jasondorjeshort.dystopo.geo.WebMercator
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/**
 * T578a (ADR 0089 item 11): a routing piece cut out of a graph file built for a whole area or pack, so that what a phone built
 * over hours before there were pieces is kept. The tile's roads are copied as they are; its component labels are made again.
 *
 * The old labels name parts of the whole file's network, and say that two of them never meet: true of that file, not of a
 * network of pieces, whose neighbour across the block's border may have been built since from other tiles, or join a road the
 * old build left cut there (T596). So a piece's parts are its own, and one is open (it may go on elsewhere) when it reaches
 * the border or was open before.
 */
object PieceCut {
    /**
     * The oldest version whose tiles are taken over: 8 has version 9's layout and roads, but a road may end up to 1 m short of
     * a block's border ([GraphTileFile]), which the join between pieces ([GraphPieces.JOIN_M]) then closes. Older ones lack
     * joins and labels no join makes up for, and are built again.
     */
    const val OLDEST = 8

    /** [GraphTileFile.open] for a file to cut pieces from: version [OLDEST] or later. */
    fun open(read: (Long, Int) -> ByteArray): GraphTileArchive = GraphTileFile.open(OLDEST, read)

    /**
     * The routing piece of block ([x], [y]) as a file of the version now, keyed [key], with [old]'s build time (a piece built
     * alone has none); without a road when [old] has none there. Throws IllegalArgumentException when its tile is damaged.
     */
    fun cut(old: GraphTileArchive, x: Int, y: Int, key: String): ByteArray {
        require(old.tileZoom == GraphTiler.ZOOM) { "graph tiles at z${old.tileZoom}" }
        val s = old.source
        val source = GraphSource(fileName(x, y), key, "", s.zoom, s.builtAtMs, s.drive)
        val g = old.tile(x, y) ?: return GraphTileFile.encode(source, GraphTiler.ZOOM, emptyList())
        val open = BooleanArray(g.nodeCount) { n -> atBorder(g, n, x, y) }
        fun labels(was: IntArray?, mode: TravelMode): IntArray {
            val model = CostModel(mode)
            val parent = IntArray(g.nodeCount) { it }
            fun find(i: Int): Int {
                var r = i
                while (parent[r] != r) { parent[r] = parent[parent[r]]; r = parent[r] }
                return r
            }
            for (e in 0 until g.edgeCount) if (model.usable(g, e)) {
                val a = find(g.edgeFrom[e]); val b = find(g.edgeTo[e])
                if (a != b) parent[max(a, b)] = min(a, b)
            }
            val ids = HashMap<Int, Int>()
            val part = IntArray(g.nodeCount) { ids.getOrPut(find(it)) { ids.size } }
            val goesOn = BooleanArray(ids.size)
            for (n in part.indices) if (open[n] || was == null || was[n] and 1 == 1) goesOn[part[n]] = true
            return IntArray(part.size) { part[it] * 2 + if (goesOn[part[it]]) 1 else 0 }
        }
        val graph = RoutingGraph(
            source, g.nodeLon, g.nodeLat, g.nodeEle, g.edgeFrom, g.edgeTo, g.edgeLength, g.edgeAscent, g.edgeDescent,
            g.edgeClass, g.edgeAttrs, g.edgeFlags, g.geomStart, g.geomLon, g.geomLat, g.geomEle, g.edgeName, g.names,
            g.edgeSpeed, g.nodeLevel, labels(g.footComponent, TravelMode.HIKE), labels(g.driveComponent, TravelMode.DRIVE),
        )
        return GraphTileFile.encode(source, GraphTiler.ZOOM, listOf(GraphTile(GraphTiler.ZOOM, x, y, graph)))
    }

    /** Whether [old]'s roads in block ([x], [y]) have heights, a block with no road too: a file does not say where its heights came from, or that it has none. */
    fun hasHeights(old: GraphTileArchive, x: Int, y: Int): Boolean = old.tile(x, y).let { g -> g == null || g.nodeCount == 0 || g.nodeEle.any { !it.isNaN() } }

    /** The name in the header of the piece of block ([x], [y]), as the server writes it. */
    fun fileName(x: Int, y: Int): String = "piece-$x-$y"

    /**
     * The network of [squares] (x, y) in [net] as one graph, for a reader that wants a small piece of ground whole (the position
     * estimate's trails): a road that goes on in the next square is one road, by the join the router uses ([GraphPiece.twinOf]).
     * Null when no square has a road.
     */
    fun whole(net: TiledGraph, squares: List<Pair<Int, Int>>): RoutingGraph? {
        val done = ArrayList<GraphPiece>()
        val tiles = ArrayList<GraphTile>()
        for ((x, y) in squares.distinct()) {
            val p = net.pieces(x, y).firstOrNull() ?: continue
            val g = p.graph
            val lon = g.nodeLon.copyOf(); val lat = g.nodeLat.copyOf()
            for (n in 0 until g.nodeCount) if (p.boundary[n]) for (q in done) {
                val m = q.twinOf(p, n)
                if (m >= 0) { lon[n] = q.graph.nodeLon[m]; lat[n] = q.graph.nodeLat[m]; break }
            }
            done += p
            tiles += GraphTile(GraphTiler.ZOOM, x, y, RoutingGraph(
                g.source, lon, lat, g.nodeEle, g.edgeFrom, g.edgeTo, g.edgeLength, g.edgeAscent, g.edgeDescent, g.edgeClass, g.edgeAttrs,
                g.edgeFlags, g.geomStart, g.geomLon, g.geomLat, g.geomEle, g.edgeName, g.names, g.edgeSpeed, g.nodeLevel, g.footComponent, g.driveComponent,
            ))
        }
        val first = done.firstOrNull()?.graph?.source ?: return null
        return GraphTileFile.open(GraphTileFile.encode(first, GraphTiler.ZOOM, tiles)).whole()
    }

    /** Whether node [n] lies so near the block's border that a neighbour's road may join it there. */
    private fun atBorder(g: RoutingGraph, n: Int, x: Int, y: Int): Boolean {
        val lat = g.nodeLat[n] / 1e6
        val fx = WebMercator.lonToX(g.nodeLon[n] / 1e6, GraphTiler.ZOOM)
        val fy = WebMercator.latToY(lat, GraphTiler.ZOOM)
        val tileM = WebMercator.EARTH_CIRCUMFERENCE_M * cos(lat * PI / 180) / (1L shl GraphTiler.ZOOM)
        // On either side: a node on the border itself may round to just outside.
        if (floor(fx).toInt() != x || floor(fy).toInt() != y) return true
        return min(min(fx - x, x + 1 - fx), min(fy - y, y + 1 - fy)) * tileM <= 2 * GraphPieces.CUT_JOIN_M
    }
}
