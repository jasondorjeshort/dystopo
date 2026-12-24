package io.github.jasondorjeshort.dystopo.routing

import io.github.jasondorjeshort.dystopo.geo.WebMercator
import io.github.jasondorjeshort.dystopo.pmtiles.ByteReader
import io.github.jasondorjeshort.dystopo.pmtiles.ByteWriter
import io.github.jasondorjeshort.dystopo.routing.RoutingGraph.Companion.count
import io.github.jasondorjeshort.dystopo.routing.RoutingGraph.Companion.fnv1a
import io.github.jasondorjeshort.dystopo.routing.RoutingGraph.Companion.str
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min

/**
 * Long drives (T77, PLANNING › Routing): a partition overlay over the graph tiles, the idea of
 * multi-level Dijkstra (Delling et al., "Customizable Route Planning") with the z11 graph tiles as
 * its cells, so it composes across packs the way the tiles do.
 *
 * **Level 1 (T77).** For one tile of one pack the overlay keeps only the tile's **border nodes**, the
 * nodes on the tile's border where a road of [MIN_CLASS] or larger crosses it, and one directed
 * **shortcut** for each pair of them that the tile's drive network connects, costing exactly the
 * cheapest drive inside the tile (one-ways, roads closed to cars and `destination` roads respected).
 * A long drive searches the tiles around its two ends in full and every other tile through its
 * overlay, which is a few dozen nodes instead of thousands, and expands the shortcuts it used back
 * into the tile's own edges ([Overlay.expand]), so the route has the same points, names and numbers
 * as one found without the overlay.
 *
 * **Level 2 (T89).** The same over the level-1 cells: a cell of [level2Zoom] (z8, 64 graph tiles) keeps
 * the level-1 border nodes on its own border and the cheapest drive between each pair through the
 * level-1 shortcuts inside it. A search uses it for a z8 tile with no end area in it whose graph tiles
 * all come from one pack; a level-2 shortcut expands into level-1 shortcuts and those into the base
 * edges. Level-2 cells are never built inside a search (that would decode up to 64 graph tiles for one
 * cell): they come from [buildLevel2] (the server's warm-up) or a cell file.
 *
 * **Cell files (T89).** [OverlayCellFile] keeps both levels of one graph file next to it, so a restarted
 * server reads cells instead of building them ([register]); a file is tied to its graph file's
 * [GraphSource] and ignored once the graph is rebuilt.
 *
 * Exact within the cells, approximate across them: a drive between the end areas crosses tile
 * borders only on roads of [MIN_CLASS] or larger, which every long drive does; when that finds
 * nothing [TileRouter] searches again without the overlay. Only tiles that one pack alone covers get
 * an overlay; where packs overlap or meet inside a tile it is searched in full, so the joins between
 * packs (anywhere on a z14 border) stay what they are.
 *
 * **Turns (T281, ADR 0062).** A level-1 cell is priced, and its shortcuts unpacked, by an edge-state search with the
 * drive search's turn function ([turns]), so a shortcut's cost holds the turns inside its cell. The turn at a border
 * node itself is not priced (the drive search crosses a border from an out label to an in label, and a step out of a
 * shortcut into a detail piece reads as straight on), and inside a cell a node near the border counts only the cell's
 * own roads: ADR 0062's residual, which matters only where a border node is a junction. Level 2 is unchanged in code.
 * T282: the table is [TurnTable.DRIVE]'s real seconds, the cell file is version 2 (an older one is refused and
 * rebuilt), [json]'s `borderJunctions` counts the level-1 border nodes built here that are junctions, and a quick drive
 * (the node search, [TileRouter.driveTurns] off) uses these same cells, so it pays the turns inside its far cells.
 * T283: each level-1 cell is priced and unpacked with the driving side at its centre ([DrivingSides]); file version 3.
 *
 * **Metrics (T284, ADR 0063 Decision 6).** Every cell belongs to one [DriveMetric]: the metric is part of the cell key
 * (one LRU for both), of [register], [unregister], [hasFile] and [cellsOf], and each metric has its own cell file (the
 * fuel file `<vector>-overlay-fuel.idx`, [OverlayCellFile]). A fuel cell is priced and unpacked with fuel edge costs and
 * fuel turn costs ([CostModel.byFuel]); level 2 is the same code over the fuel level-1 cells. The time cells and the time
 * file are never touched by a fuel build. [warm] is the full warm-up of one graph file for one metric.
 */
class DriveOverlay(
    /** The graph tile zoom (the level-1 cells). */
    val tileZoom: Int = GraphTiler.ZOOM,
    /** Decoded overlay cells kept (both levels), least recently used dropped first. */
    val maxTiles: Int = 4096,
    /** T578b: and at most this many bytes of them ([Cell.approxBytes]), so a phone holds a bounded share of them whatever the blocks are like. */
    val maxBytes: Long = Long.MAX_VALUE,
    /** On a platform with threads, a lock (see [GraphTileCache]). */
    private val lock: (() -> Unit) -> Unit = { it() },
    private val clock: () -> Long = { 0L },
    /** T89: the level-2 cell zoom; [tileZoom] or more turns level 2 off. */
    val level2Zoom: Int = tileZoom - LEVEL2_STEP,
    /**
     * T102 (from T97): held while a level-1 cell is built, with the cache checked again inside it, so a route that
     * races the warm-up (or another route) for the same cell waits for that build and takes its cell instead of
     * building it a second time. A lock of its own, not [lock]: cache lookups go on while a cell is being built. On the
     * JVM `{ block -> synchronized(obj) { block() } }`.
     */
    private val buildLock: (() -> Unit) -> Unit = { it() },
    /** T281: the turn function the cells are priced and unpacked with (the drive search's: [TurnTable.DRIVE] by default). */
    val turns: TurnCost = TurnCost(),
) {
    /**
     * T578b (T577's review): the ways that met at each border node in the tile a cell was made from: way i of node n is at
     * `start[n] + i`, its class and name. A cell's own edges are shortcuts and say nothing of them, and two cells must meet at a
     * border by the rule their tiles do ([GraphPiece.twinOf]).
     */
    class BorderWays(val start: IntArray, val wayClass: ByteArray, val name: Array<String?>) {
        fun count(n: Int): Int = start[n + 1] - start[n]

        /** The heap these take, about: a name counted once a node that has it. */
        fun approxBytes(): Long = 4L * start.size + wayClass.size + name.sumOf { if (it == null) 4L else 44L + 2L * it.length }

        companion object {
            fun make(nodes: Int, ways: (Int) -> List<Pair<Byte, String?>>): BorderWays {
                val all = List(nodes, ways)
                val start = IntArray(nodes + 1)
                for (i in 0 until nodes) start[i + 1] = start[i] + all[i].size
                val flat = all.flatten()
                return BorderWays(start, ByteArray(flat.size) { flat[it].first }, Array(flat.size) { flat[it].second })
            }

            /** The ways at [nodes] of [g]. */
            fun of(g: RoutingGraph, nodes: IntArray): BorderWays = make(nodes.size) { i ->
                (g.adjStart[nodes[i]] until g.adjStart[nodes[i] + 1]).map { val e = g.adjEdge[it] shr 1; g.edgeClass[e] to g.name(e) }
            }
        }
    }

    /** One tile's level-1 overlay: the base piece's border nodes, the shortcuts between them, and how to expand them. */
    class Cell(
        val x: Int,
        val y: Int,
        /** Border node i of the overlay is base node `baseNode[i]` of the tile's graph. */
        val baseNode: IntArray,
        /** Each shortcut's cost (the router's units: drive metres at [CostModel.DRIVE_REF_KMH]). */
        val cost: DoubleArray,
        val graph: RoutingGraph,
        val buildMs: Long,
        /**
         * T282 (ADR 0062 Decision 5): border nodes that are junctions (counted when the cell is built; 0 for a cell read
         * from a file): the turn at such a node is not priced, ADR 0062's residual.
         */
        val borderJunctions: Int = 0,
        /** T578b: the ways at each border node in the tile. */
        val ways: BorderWays,
    ) {
        /** T578b: the heap this cell takes, about. */
        fun approxBytes(): Long = 4L * baseNode.size + 8L * cost.size + graph.approxBytes() + ways.approxBytes()
    }

    /**
     * T89: one level-2 cell (a [level2Zoom] tile of one graph file): its border nodes, each level-1
     * border node `subNode[i]` of graph tile (`subX[i]`, `subY[i]`), and the shortcuts between them.
     */
    class Cell2(
        val x: Int,
        val y: Int,
        val subX: IntArray,
        val subY: IntArray,
        val subNode: IntArray,
        val cost: DoubleArray,
        val graph: RoutingGraph,
        val buildMs: Long,
        /** T578b: the ways at each border node in its graph tile. */
        val ways: BorderWays,
    ) {
        fun approxBytes(): Long = 12L * subNode.size + 8L * cost.size + graph.approxBytes() + ways.approxBytes()
    }

    /**
     * A cell of one graph file (its [GraphSource] names the file and the build, so a rebuilt pack gets new cells) and one
     * metric (T284).
     */
    private data class Key(val source: GraphSource, val metric: DriveMetric, val level: Int, val x: Int, val y: Int)

    private val cells = LinkedHashMap<Key, Any?>()

    /** T578b: the bytes of [cells], and the most they have been. */
    var bytes = 0L
        private set
    var peakBytes = 0L
        private set

    private fun sizeOf(cell: Any?): Long = when (cell) { is Cell -> cell.approxBytes(); is Cell2 -> cell.approxBytes(); else -> 0L } + KEY_BYTES
    private val files = HashMap<Pair<GraphSource, DriveMetric>, OverlayCellFile>()

    /** T284: the cost model of each metric's cells (drive, [FuelModel.DEFAULT]). */
    private val models: Map<DriveMetric, CostModel> = DriveMetric.entries.associateWith { CostModel(TravelMode.DRIVE, metric = it) }

    /** T284: [turns] pricing its seconds through [metric]'s cost model. */
    private fun turnsFor(metric: DriveMetric): TurnCost =
        if (metric == DriveMetric.TIME) turns else TurnCost(turns.table, turns.side, models.getValue(metric))
    var built = 0L
        private set
    var hits = 0L
        private set
    var buildMs = 0L
        private set
    var shortcuts = 0L
        private set
    var borderNodes = 0L
        private set
    /** T282: of [borderNodes] (level 1, built here), those that are junctions ([Cell.borderJunctions]). */
    var borderJunctions = 0L
        private set
    /** T89: cells read from cell files, level-2 cells built, level-2 pieces handed to searches. */
    var loaded = 0L
        private set
    var built2 = 0L
        private set
    var used2 = 0L
        private set

    /** T89: whether level 2 is on (its zoom below the graph tile zoom). */
    val level2: Boolean get() = level2Zoom in 0 until tileZoom

    /** T89: cells of the graph file [file] describes are read from it from now on (and not built); T284: for its metric. */
    fun register(file: OverlayCellFile) = lock { files[file.source to file.metric] = file }

    /** T89: forgets the cell file of [source] (its graph was rebuilt or its pack removed); T284: of [metric], or of every metric. */
    fun unregister(source: GraphSource, metric: DriveMetric? = null) = lock {
        for (m in DriveMetric.entries) if (metric == null || m == metric) files.remove(source to m)
    }

    /** T89: whether a cell file is registered for [source]; T284: for [metric]. */
    fun hasFile(source: GraphSource, metric: DriveMetric = DriveMetric.TIME): Boolean {
        var has = false
        lock { has = files.containsKey(source to metric) }
        return has
    }

    private fun file(source: GraphSource, metric: DriveMetric): OverlayCellFile? {
        var f: OverlayCellFile? = null
        lock { f = files[source to metric] }
        return f
    }

    /** A cached cell as (found, cell); counts the hit. */
    private fun cached(k: Key): Pair<Boolean, Any?> {
        var found = false
        var cell: Any? = null
        lock { if (cells.containsKey(k)) { found = true; hits++; cell = cells.remove(k); cells[k] = cell } }
        return found to cell
    }

    private fun keep(k: Key, cell: Any?) = lock {
        if (cells.containsKey(k)) bytes -= sizeOf(cells.remove(k))
        cells[k] = cell
        bytes += sizeOf(cell)
        while (cells.size > maxTiles || bytes > maxBytes && cells.size > 1) {
            val it = cells.entries.iterator()
            bytes -= sizeOf(it.next().value)
            it.remove()
        }
        peakBytes = maxOf(peakBytes, bytes)
    }

    /** The level-1 cell of tile ([x], [y]) of [source]: cached, else from its cell file, else built from [base], which is not kept (T578b). */
    private fun cell(x: Int, y: Int, source: GraphSource, metric: DriveMetric, base: () -> GraphPiece?): Cell? {
        val k = Key(source, metric, 1, x, y)
        val (found, c) = cached(k)
        if (found) return c as Cell?
        file(source, metric)?.let { f ->
            val got = f.cell1(x, y)
            lock { loaded++ }
            keep(k, got)
            return got
        }
        // T102: one build at a time; whoever waited finds the cell the other built.
        var result: Cell? = null
        buildLock l@{
            val (again, c2) = cached(k)
            if (again) { result = c2 as Cell?; return@l }
            val b = base() ?: return@l
            val made = build(b, metric)
            lock {
                built++
                if (made != null) { buildMs += made.buildMs; shortcuts += made.cost.size; borderNodes += made.baseNode.size; borderJunctions += made.borderJunctions }
            }
            keep(k, made)
            result = made
        }
        return result
    }

    /**
     * The overlay piece of tile ([x], [y]) when one pack alone has the tile and it has drive data, else
     * null (the caller searches the base pieces). Built on first use and kept.
     */
    fun piece(x: Int, y: Int, base: List<GraphPiece>, metric: DriveMetric = DriveMetric.TIME): GraphPiece? {
        if (base.size != 1) return null
        val b = base[0]
        return piece(x, y, b.archive, b.graph.source, metric) { b }
    }

    /**
     * The overlay piece of tile ([x], [y]) of the one graph file that has it ([archive], [source]); the
     * base tile is loaded through [base] only when the cell is neither cached nor on file, or a shortcut
     * is expanded, so a long drive does not decode the tiles it passes through.
     */
    fun piece(x: Int, y: Int, archive: Int, source: GraphSource, base: () -> GraphPiece?): GraphPiece? = piece(x, y, archive, source, DriveMetric.TIME, base)

    /** [piece] of [metric]'s cells (T284). */
    fun piece(x: Int, y: Int, archive: Int, source: GraphSource, metric: DriveMetric, base: () -> GraphPiece?): GraphPiece? {
        if (!source.drive) return null
        // A new piece per search: it carries this search's way to the tile and its archive index. T578b: not the tile itself, though
        // it may just have been read to make the cell: a long drive passes hundreds of cells and goes through a few.
        return cell(x, y, source, metric, base)?.let { c ->
            GraphPiece(archive, x, y, c.graph, joinZoom = maxOf(tileZoom, source.zoom), overlay = Overlay(c, cellTurns(x, y, metric)) { base() ?: throw GraphGone("graph tile $x/$y of ${source.file} is gone") })
        }
    }

    /**
     * T89: the level-2 piece of [level2Zoom] tile ([x2], [y2]) of [source], when its cell is cached or on
     * file (never built here); null otherwise or when the tile has no border crossing. [level1] gives the
     * level-1 piece of a graph tile inside, for expanding the shortcuts a route uses.
     */
    fun piece2(x2: Int, y2: Int, archive: Int, source: GraphSource, metric: DriveMetric = DriveMetric.TIME, level1: (Int, Int) -> GraphPiece?): GraphPiece? {
        if (!level2 || !source.drive) return null
        val k = Key(source, metric, 2, x2, y2)
        val (found, c) = cached(k)
        val cell: Cell2? = if (found) c as Cell2? else {
            val f = file(source, metric) ?: return null
            f.cell2(x2, y2).also { got -> lock { loaded++ }; keep(k, got) }
        }
        cell ?: return null
        lock { used2++ }
        val step = tileZoom - level2Zoom
        return GraphPiece(archive, x2 shl step, y2 shl step, cell.graph, joinZoom = maxOf(tileZoom, source.zoom), overlay = Overlay2(cell, step, level1))
    }

    /**
     * T89: builds (or returns the cached) level-2 cell of [level2Zoom] tile ([x2], [y2]) of [source] from the
     * level-1 cells of the graph tiles inside it that [has]; [base] loads a graph tile when its level-1 cell
     * must be built. For the server's warm-up and tests; searches never call it.
     */
    fun buildLevel2(x2: Int, y2: Int, source: GraphSource, has: (Int, Int) -> Boolean, metric: DriveMetric = DriveMetric.TIME, base: (Int, Int) -> GraphPiece?): Cell2? {
        if (!level2 || !source.drive) return null
        val k = Key(source, metric, 2, x2, y2)
        val (found, c) = cached(k)
        if (found) return c as Cell2?
        val t0 = clock()
        val step = tileZoom - level2Zoom
        val subs = ArrayList<Cell>()
        for (dy in 0 until (1 shl step)) for (dx in 0 until (1 shl step)) {
            val x = (x2 shl step) + dx
            val y = (y2 shl step) + dy
            if (!has(x, y)) continue
            cell(x, y, source, metric) { base(x, y) }?.let { subs += it }
        }
        val union = Union(subs)
        // Border nodes of the level-2 cell: level-1 border nodes on its own border, one per place and level.
        val border = IntList()
        val seen = HashSet<Long>()
        for (u in 0 until union.size) {
            val (ci, j) = union.at(u)
            val g = subs[ci].graph
            if (!onBorder(g.nodeLon[j], g.nodeLat[j], x2, y2, level2Zoom)) continue
            if (seen.add(union.pos(u))) border.add(u)
        }
        val n = border.size
        val result: Cell2? = if (n == 0) null else {
            val from = IntList(); val to = IntList(); val cost = ArrayList<Double>(); val length = ArrayList<Float>()
            val target = HashMap<Long, Int>()
            for (i in 0 until n) target[union.pos(border[i])] = i
            for (i in 0 until n) {
                val s = union.search(border[i], Int.MAX_VALUE) { false }
                val reached = DoubleArray(n) { Double.POSITIVE_INFINITY }
                val len = DoubleArray(n)
                for (u in 0 until union.size) {
                    val t = target[union.pos(u)] ?: continue
                    if (s.dist[u] < reached[t]) { reached[t] = s.dist[u]; len[t] = s.len[u] }
                }
                for (j in 0 until n) {
                    if (j == i || reached[j] == Double.POSITIVE_INFINITY) continue
                    from.add(i); to.add(j); cost += reached[j]; length += len[j].toFloat()
                }
            }
            val m = from.size
            val subX = IntArray(n); val subY = IntArray(n); val subNode = IntArray(n)
            val lon = IntArray(n); val lat = IntArray(n); val level = ByteArray(n)
            for (i in 0 until n) {
                val (ci, j) = union.at(border[i])
                val sc = subs[ci]
                subX[i] = sc.x; subY[i] = sc.y; subNode[i] = j
                lon[i] = sc.graph.nodeLon[j]; lat[i] = sc.graph.nodeLat[j]; level[i] = sc.graph.nodeLevel[j]
            }
            Cell2(x2, y2, subX, subY, subNode, cost.toDoubleArray(), shortcutGraph(source, lon, lat, level, from.toArray(), to.toArray(), FloatArray(m) { length[it] }), clock() - t0,
                BorderWays.make(n) { i -> union.at(border[i]).let { (ci, j) -> subs[ci].ways.let { w -> (w.start[j] until w.start[j + 1]).map { w.wayClass[it] to w.name[it] } } } })
        }
        lock {
            built2++
            if (result != null) { buildMs += result.buildMs; shortcuts += result.cost.size; borderNodes += result.subNode.size }
        }
        keep(k, result)
        return result
    }

    /**
     * T89: every cell of [source] that is cached now, both levels, for writing a cell file after a warm-up
     * ([OverlayCellFile.encode]); empty cells are left out (a file lists the cells that exist).
     */
    fun cellsOf(source: GraphSource, metric: DriveMetric = DriveMetric.TIME): Pair<List<Cell>, List<Cell2>> {
        val one = ArrayList<Cell>()
        val two = ArrayList<Cell2>()
        lock {
            for ((k, v) in cells) {
                if (k.source != source || k.metric != metric) continue
                if (v is Cell) one += v
                if (v is Cell2) two += v
            }
        }
        return one to two
    }

    fun json(): Map<String, Any?> {
        var out: Map<String, Any?> = emptyMap()
        lock {
            out = linkedMapOf(
                "tiles" to cells.size, "built" to built, "hits" to hits, "buildMs" to buildMs,
                "borderNodes" to borderNodes, "borderJunctions" to borderJunctions, "shortcuts" to shortcuts, "minClass" to MIN_CLASS.label,
                // T89: the second level and the cell files.
                "level2Zoom" to if (level2) level2Zoom else null, "level2Built" to built2, "level2Used" to used2,
                "loadedFromFiles" to loaded, "cellFiles" to files.keys.map { (src, m) -> if (m == DriveMetric.TIME) src.file else "${src.file} (${m.key})" }, // T284: a fuel file marked
                "bytes" to bytes, "peakBytes" to peakBytes, "maxBytes" to maxBytes.takeIf { it != Long.MAX_VALUE }, // T578b
                "fuelTiles" to cells.keys.count { it.metric == DriveMetric.FUEL }, // T284: of `tiles`, the fuel cells
            )
        }
        return out
    }

    /** T284: what [warm] did: the cells built at each level, their milliseconds, and the cell file's bytes when it could be written. */
    class Warmed(val cells: Int, val level2Cells: Int, val level1Ms: Long, val level2Ms: Long, val file: ByteArray?)

    /**
     * The full warm-up of one graph file ([archive]) for [metric] (T89's server warm-up, shared by the server and devtool
     * since T284): every level-1 cell, then every level-2 cell from them, then the cell file's bytes
     * ([OverlayCellFile.encode]) when every cell is still in memory. [base] loads a graph tile.
     */
    fun warm(archive: GraphTileArchive, metric: DriveMetric = DriveMetric.TIME, base: (Int, Int) -> GraphPiece?): Warmed {
        val t0 = clock()
        var cells1 = 0
        var cells2 = 0
        for (e in archive.entries) if (piece(e.x, e.y, 0, archive.source, metric) { base(e.x, e.y) } != null) cells1++
        val ms1 = clock() - t0
        if (level2) {
            val step = tileZoom - level2Zoom
            for ((x2, y2) in archive.entries.map { (it.x shr step) to (it.y shr step) }.toSet()) {
                if (buildLevel2(x2, y2, archive.source, archive::has, metric, base) != null) cells2++
            }
        }
        val ms2 = clock() - t0 - ms1
        val (one, two) = cellsOf(archive.source, metric)
        val bytes = if (one.size == cells1 && two.size == cells2) OverlayCellFile.encode(archive.source, tileZoom, level2Zoom, one, two, metric) else null
        return Warmed(cells1, cells2, ms1, ms2, bytes)
    }

    /** The overlay cell of one base piece; null when the tile has no border crossing of a large road. */
    fun build(base: GraphPiece, metric: DriveMetric = DriveMetric.TIME): Cell? {
        val t0 = clock()
        val g = base.graph
        val model = models.getValue(metric) // T284: the metric's costs (which roads count is the same for both)
        val z = tileZoom
        // Border nodes: on the tile's border, with a road of MIN_CLASS or larger open to cars.
        val border = IntList()
        for (n in 0 until g.nodeCount) {
            if (!onBorder(g.nodeLon[n], g.nodeLat[n], base.x, base.y, z)) continue
            var major = false
            for (i in g.adjStart[n] until g.adjStart[n + 1]) {
                val e = g.adjEdge[i] shr 1
                if (g.wayClass(e).code >= MIN_CLASS.code && model.usable(g, e) && g.flags(e) and WayAttrs.MOTOR_DESTINATION == 0) { major = true; break }
            }
            if (major) border.add(n)
        }
        val k = border.size
        if (k == 0) return null
        // T282: a border node is a junction when its own drivable roads and the road it continues into across the
        // border (a cut: one more road) are three or more. A junction exactly at a cut with more roads on the far side
        // counts as one road there.
        var junctions = 0
        for (i in 0 until k) if (Junction(listOf(base), intArrayOf(border[i])).roads.size + 1 > 2) junctions++
        val index = HashMap<Int, Int>(k * 2)
        for (i in 0 until k) index[border[i]] = i
        val from = IntList(); val to = IntList(); val cost = ArrayList<Double>(); val length = ArrayList<Float>()
        val search = TileSearch(base, model, cellTurns(base.x, base.y, metric))
        for (i in 0 until k) {
            search.run(border[i], index.keys)
            for (j in 0 until k) {
                if (j == i) continue
                val c = search.nodeDist[border[j]]
                if (c == Double.POSITIVE_INFINITY) continue
                from.add(i); to.add(j); cost += c; length += search.nodeLen[border[j]].toFloat()
            }
        }
        val m = from.size
        val graph = shortcutGraph(
            g.source, IntArray(k) { g.nodeLon[border[it]] }, IntArray(k) { g.nodeLat[border[it]] }, ByteArray(k) { g.nodeLevel[border[it]] }, // T89: joins match levels
            from.toArray(), to.toArray(), FloatArray(m) { length[it] },
        )
        val nodes = IntArray(k) { border[it] }
        return Cell(base.x, base.y, nodes, cost.toDoubleArray(), graph, clock() - t0, junctions, BorderWays.of(g, nodes))
    }

    /**
     * T283: [turns] with the driving side of level-1 cell ([x], [y]), looked up at the cell's centre ([TurnCost.at]), so a
     * cell is priced and unpacked alike whichever route asks for it.
     */
    private fun cellTurns(x: Int, y: Int, metric: DriveMetric): TurnCost =
        turnsFor(metric).at(WebMercator.yToLat(y + 0.5, tileZoom), WebMercator.xToLon(x + 0.5, tileZoom))

    /** Whether a node lies on the border of tile ([x], [y]) at zoom [z] (within [GraphPieces.JOIN_M]). */
    private fun onBorder(lonE6: Int, latE6: Int, x: Int, y: Int, z: Int): Boolean {
        val lat = latE6 / E6
        val fx = WebMercator.lonToX(lonE6 / E6, z) - x
        val fy = WebMercator.latToY(lat, z) - y
        val tileM = WebMercator.EARTH_CIRCUMFERENCE_M * cos(lat * PI / 180) / (1L shl z)
        val d = min(min(fx, 1 - fx), min(fy, 1 - fy)) * tileM
        return d <= 2 * GraphPieces.JOIN_M
    }

    /**
     * What makes a [GraphPiece] an overlay piece: its cell, and the base piece the shortcuts expand
     * into (held while the overlay piece is cached; the router's own view holds both during a search).
     */
    open class Overlay(val cell: Cell?, private val turns: TurnCost, loadBase: () -> GraphPiece) {
        /** T578b: the ways at the piece's border nodes in the tiles beneath. */
        open val ways: BorderWays get() = cell!!.ways

        /** The tile's own piece, loaded on the first [unpack]. */
        val base: GraphPiece by lazy(loadBase)

        open fun cost(e: Int): Double = cell!!.cost[e]

        /** T89: shortcut [e] as base edges in travel order: (piece, edge, forward). */
        open fun expand(e: Int): List<Triple<GraphPiece, Int, Boolean>> = unpack(e).map { (edge, fwd) -> Triple(base, edge, fwd) }

        /**
         * Shortcut [e] as the base edges it stands for, in travel order: (edge, forward) pairs of [base]'s
         * graph, found again by the same search that priced it (T281: the edge-state search, turns included).
         */
        fun unpack(e: Int): List<Pair<Int, Boolean>> {
            val c = cell!!
            val a = c.baseNode[c.graph.edgeFrom[e]]
            val b = c.baseNode[c.graph.edgeTo[e]]
            val s = TileSearch(base, turns.model, turns) // T284: the cell's metric is its turn function's model's
            s.run(a, setOf(b))
            val out = ArrayList<Pair<Int, Boolean>>()
            var st = s.nodeState[b]
            check(st >= 0) { "shortcut $e of overlay ${c.x}/${c.y} does not unpack" }
            while (st >= 0) {
                out += (st shr 1) to (st and 1 == 0)
                st = s.parent[st]
            }
            out.reverse()
            return out
        }

        /**
         * T282: the turns shortcut [e] pays inside its cell and their seconds (turns of zero seconds not counted), asked
         * of the turn function along its [unpack] exactly as the cell build priced them (the cell's own roads only).
         */
        open fun turnsAlong(e: Int): TurnSum {
            val sum = TurnSum()
            if (turns.free) return sum
            val edges = unpack(e)
            val g = base.graph
            val pieces = listOf(base)
            for (i in 0 until edges.size - 1) {
                val (e1, f1) = edges[i]
                val (e2, f2) = edges[i + 1]
                val node = if (f1) g.edgeTo[e1] else g.edgeFrom[e1]
                sum.add(turns.seconds(base, e1, f1, Junction(pieces, intArrayOf(node)), base, e2, f2), turns.model, g, e2)
            }
            return sum
        }
    }

    /**
     * T89: a level-2 piece's overlay: its shortcuts expand into the level-1 shortcuts of the graph tiles
     * inside ([level1] gives their pieces; [step] zooms between the levels), and those into base edges.
     */
    class Overlay2(val cell2: Cell2, private val step: Int, private val level1: (Int, Int) -> GraphPiece?) :
        Overlay(null, TurnCost(TurnTable.ZERO), { error("a level-2 cell has no base tile") }) {
        override val ways: BorderWays get() = cell2.ways
        override fun cost(e: Int): Double = cell2.cost[e]

        override fun expand(e: Int): List<Triple<GraphPiece, Int, Boolean>> =
            chain(e).flatMap { (p, sc) -> p.overlay!!.expand(sc) }

        /** T282: the level-1 cells' turns along shortcut [e] (the joins between them are border nodes: not priced). */
        override fun turnsAlong(e: Int): TurnSum {
            val sum = TurnSum()
            for ((p, sc) in chain(e)) sum.add(p.overlay!!.turnsAlong(sc))
            return sum
        }

        /** Shortcut [e] as the level-1 pieces and their shortcuts it runs through, in travel order. */
        private fun chain(e: Int): List<Pair<GraphPiece, Int>> {
            val c = cell2
            val subs = ArrayList<Cell>()
            val subPieces = ArrayList<GraphPiece>()
            for (dy in 0 until (1 shl step)) for (dx in 0 until (1 shl step)) {
                val p = level1((c.x shl step) + dx, (c.y shl step) + dy) ?: continue
                val cell = p.overlay?.cell ?: continue
                subs += cell
                subPieces += p
            }
            val union = Union(subs)
            fun unionNode(i: Int): Int {
                val ci = subs.indexOfFirst { it.x == c.subX[i] && it.y == c.subY[i] }
                check(ci >= 0) { "level-2 cell ${c.x}/${c.y}: graph tile ${c.subX[i]}/${c.subY[i]} has no level-1 cell" }
                return union.id(ci, c.subNode[i])
            }
            val a = unionNode(c.graph.edgeFrom[e])
            val bPos = union.pos(unionNode(c.graph.edgeTo[e]))
            // The first node settled at b's place is the cheapest (b may be reached through its twin in a neighbouring tile).
            var b = -1
            val s = union.search(a, 1) { u -> (union.pos(u) == bPos).also { if (it && b < 0) b = u } }
            check(b >= 0 && s.dist[b] < Double.POSITIVE_INFINITY) { "shortcut $e of level-2 cell ${c.x}/${c.y} does not unpack" }
            val chain = ArrayList<Pair<Int, Int>>() // (sub cell, level-1 shortcut), backwards
            var v = b
            while (v != a) {
                val how = s.via[v]
                check(how != Union.NONE) { "shortcut $e of level-2 cell ${c.x}/${c.y} does not unpack" }
                if (how >= 0) chain += union.cellOf(how) to union.shortcutOf(how)
                v = s.parent[v]
            }
            chain.reverse()
            return chain.map { (ci, sc) -> subPieces[ci] to sc }
        }
    }

    /**
     * T89: the level-1 cells inside a level-2 cell as one graph: node u is border node j of cell i; its
     * edges are that cell's shortcuts and zero-cost joins to the nodes at the same place and level in the
     * other cells.
     */
    private class Union(val subs: List<Cell>) {
        private val start = IntArray(subs.size + 1).also { s -> for (i in subs.indices) s[i + 1] = s[i] + subs[i].graph.nodeCount }
        val size = start[subs.size]
        private val edgeStart = IntArray(subs.size + 1).also { s -> for (i in subs.indices) s[i + 1] = s[i] + subs[i].graph.edgeCount }
        private val cellOfNode = IntArray(size).also { a -> for (i in subs.indices) for (u in start[i] until start[i + 1]) a[u] = i }
        private val positions = LongArray(size) { u ->
            val ci = cellOfNode[u]
            val j = u - start[ci]
            val g = subs[ci].graph
            (g.nodeLon[j].toLong() shl 32) xor (g.nodeLat[j].toLong() and 0xFFFFFFFFL) xor (g.nodeLevel[j].toLong() shl 62)
        }
        private val atPos = HashMap<Long, IntList>().also { m -> for (u in 0 until size) m.getOrPut(positions[u]) { IntList(2) }.add(u) }

        fun id(cell: Int, node: Int) = start[cell] + node
        fun at(u: Int): Pair<Int, Int> = cellOfNode[u] to u - start[cellOfNode[u]]
        fun pos(u: Int): Long = positions[u]
        fun cellOf(edgeId: Int): Int {
            var ci = 0
            while (edgeStart[ci + 1] <= edgeId) ci++
            return ci
        }
        fun shortcutOf(edgeId: Int): Int = edgeId - edgeStart[cellOf(edgeId)]

        class Result(val dist: DoubleArray, val len: DoubleArray, val parent: IntArray, val via: IntArray)

        /** Dijkstra from [source] until [want] settled nodes (other than the source) satisfied [isTarget], or everything is settled. */
        fun search(source: Int, want: Int, isTarget: (Int) -> Boolean): Result {
            val dist = DoubleArray(size) { Double.POSITIVE_INFINITY }
            val len = DoubleArray(size)
            val parent = IntArray(size) { -1 }
            val via = IntArray(size) { NONE }
            val closed = BooleanArray(size)
            dist[source] = 0.0
            val heap = MinHeap()
            heap.push(0.0, source)
            var left = want
            while (heap.size > 0 && left > 0) {
                val u = heap.pop()
                if (closed[u]) continue
                closed[u] = true
                if (u != source && isTarget(u)) left--
                if (left <= 0) break
                val ci = cellOfNode[u]
                val j = u - start[ci]
                val c = subs[ci]
                val g = c.graph
                for (i in g.adjStart[j] until g.adjStart[j + 1]) {
                    val a = g.adjEdge[i]
                    if (a and 1 != 0) continue // shortcuts are directed: taken from their from node only
                    val e = a shr 1
                    val v = start[ci] + g.edgeTo[e]
                    val d = dist[u] + c.cost[e]
                    if (!closed[v] && d < dist[v]) { dist[v] = d; len[v] = len[u] + g.edgeLength[e]; parent[v] = u; via[v] = edgeStart[ci] + e; heap.push(d, v) }
                }
                atPos[positions[u]]?.let { same ->
                    for (k in 0 until same.size) {
                        val v = same[k]
                        if (v == u || closed[v] || dist[u] >= dist[v]) continue
                        dist[v] = dist[u]; len[v] = len[u]; parent[v] = u; via[v] = JOIN; heap.push(dist[v], v)
                    }
                }
            }
            return Result(dist, len, parent, via)
        }

        companion object {
            const val NONE = -2
            const val JOIN = -1
        }
    }

    /**
     * Dijkstra over one tile's drive network (no `destination` roads), stopping once [targets] are settled. T281: on
     * directed-edge states (state `2 * edge + direction`, direction 0 from the edge's from node), so a turn inside the
     * cell is priced by [turns] as the drive search prices it; the source's own edges start free of any turn (the turn
     * at a border node is ADR 0062's residual). [nodeDist] and [nodeLen] are the cost and length to each node (by the
     * first state that reached it), [nodeState] that state, [parent] each state's predecessor (-1 at the source).
     */
    private class TileSearch(val piece: GraphPiece, val model: CostModel, val turns: TurnCost) {
        private val g = piece.graph
        val nodeDist = DoubleArray(g.nodeCount)
        val nodeLen = DoubleArray(g.nodeCount)
        val nodeState = IntArray(g.nodeCount)
        private val dist = DoubleArray(2 * g.edgeCount)
        private val len = DoubleArray(2 * g.edgeCount)
        val parent = IntArray(2 * g.edgeCount)
        private val closed = BooleanArray(2 * g.edgeCount)
        /** T284: each directed edge's whole cost by state ([CostModel.partCost]: direction-aware under fuel). */
        private val cost = DoubleArray(2 * g.edgeCount) { st ->
            val e = st shr 1
            if (g.flags(e) and WayAttrs.MOTOR_DESTINATION != 0) Double.POSITIVE_INFINITY
            else if (st and 1 == 0) model.partCost(g, e, 0.0, 1.0) else model.partCost(g, e, 1.0, 0.0)
        }
        private val pieces = listOf(piece)

        fun run(source: Int, targets: Set<Int>) {
            nodeDist.fill(Double.POSITIVE_INFINITY); nodeState.fill(-1)
            dist.fill(Double.POSITIVE_INFINITY); parent.fill(-1); closed.fill(false)
            nodeDist[source] = 0.0; nodeLen[source] = 0.0
            val heap = MinHeap()
            leave(heap, source, -1, 0.0, 0.0, null)
            var left = targets.count { it != source }
            while (heap.size > 0 && left > 0) {
                val st = heap.pop()
                if (closed[st]) continue
                closed[st] = true
                val e = st shr 1
                val v = if (st and 1 == 0) g.edgeTo[e] else g.edgeFrom[e]
                if (nodeDist[v] == Double.POSITIVE_INFINITY) {
                    nodeDist[v] = dist[st]; nodeLen[v] = len[st]; nodeState[v] = st
                    if (v in targets) left--
                }
                leave(heap, v, st, dist[st], len[st], if (turns.free) null else Junction(pieces, intArrayOf(v)))
            }
        }

        /** Relaxes the edges leaving node [v], arrived at by state [from] (-1 at the source) with cost [c] and length [l]. */
        private fun leave(heap: MinHeap, v: Int, from: Int, c: Double, l: Double, junction: Junction?) {
            for (i in g.adjStart[v] until g.adjStart[v + 1]) {
                val a = g.adjEdge[i]
                val e = a shr 1
                val fwd = a and 1 == 0 // v is the edge's from node
                val st = 2 * e + if (fwd) 0 else 1
                val w = cost[st]
                if (w == Double.POSITIVE_INFINITY || closed[st]) continue
                val tc = if (junction == null || from < 0) 0.0 else turns.cost(piece, from shr 1, from and 1 == 0, junction, piece, e, fwd)
                val d = c + tc + w
                if (d < dist[st]) {
                    dist[st] = d; len[st] = l + g.edgeLength[e]; parent[st] = from
                    heap.push(d, st)
                }
            }
        }
    }

    companion object {
        /** The smallest road class whose border crossings join overlay tiles. */
        val MIN_CLASS = WayClass.TERTIARY

        /** Drives whose ends are at least this far apart (great circle) use the overlay. */
        const val MIN_DISTANCE_M = 40_000.0

        /** Tiles within this distance of either end are searched in full. */
        const val DETAIL_M = 5_000.0

        /** T89: level-2 cells are this many zooms above the graph tiles (z8 over z11: 64 graph tiles each). */
        const val LEVEL2_STEP = 3

        private const val E6 = 1e6

        /** T578b: what a kept cell takes beside its arrays: its key and place in the map, about. */
        private const val KEY_BYTES = 160L

        /** A cell's shortcut graph: [lon], [lat], [level] per border node; directed shortcuts [from] -> [to]. */
        internal fun shortcutGraph(source: GraphSource, lon: IntArray, lat: IntArray, level: ByteArray, from: IntArray, to: IntArray, length: FloatArray): RoutingGraph {
            val m = from.size
            val k = lon.size
            return RoutingGraph(
                source, lon, lat, FloatArray(k) { Float.NaN }, from, to, length, FloatArray(m), FloatArray(m),
                ByteArray(m) { WayClass.MOTORWAY.code.toByte() }, ByteArray(m), ByteArray(m) { WayAttrs.ONEWAY.toByte() },
                IntArray(m + 1), IntArray(0), IntArray(0), FloatArray(0),
                nodeLevel = level,
            )
        }
    }
}

/**
 * T89: the drive overlay's cells of one graph file on disk, `<vector archive>-overlay.idx` next to the
 * graph file, so a restarted server reads them instead of building them. Cells are read on demand
 * through ranged reads, like graph tiles.
 *
 * ```
 * "DYSO" u8 version(=4; T578b) u32 headerLength
 * str sourceFile, str fingerprint, str demFingerprint, u8 sourceZoom, u64 builtAtMs   (the graph file's GraphSource)
 * u8 tileZoom, u8 level2Zoom, u8 minClass
 * varint cellCount, per cell: u8 level, varint x, varint y, varint bodyLength
 * u32 FNV-1a of every header byte before it
 * bodies in directory order, each: varint nodes, per node: (level 1: varint baseNode; level 2: varint
 *     subX - 8x, varint subY - 8y, varint subNode) zz dLonE6, zz dLatE6 (from the previous node), u8 level,
 *     varint ways, per way: u8 class, varint name (0 none, else its place in the names below, from 1);
 *     varint names, per name: str;
 *     varint shortcuts, per shortcut: varint from, varint to, u64 cost (IEEE double bits), u32 length (float bits);
 *     then u32 FNV-1a of the body
 * ```
 * A file lists every cell that exists for the graph file (a tile missing from it has no cell). It is
 * written after a full warm-up and is valid only for the [GraphSource] it names.
 *
 * T284 (ADR 0063 Decision 6): the fuel cells have a file of their own, `<vector archive>-overlay-fuel.idx`, with its own
 * magic and version and, after the [GraphSource], the metric's id and a hash of the fuel model's parameters:
 * ```
 * "DYSF" u8 version(=3; T578b) u32 headerLength
 * (the graph file's GraphSource as above) str metricId (= "fuel") u32 parameterHash ([FuelModel.hash])
 * then as above, from u8 tileZoom
 * ```
 * [open] refuses a file of the other metric, of another metric id or of another parameter hash, so the warm-up rebuilds
 * it. The time file above is unchanged (`DYSO`, then version 3). T286: version 2, since a bridge or tunnel's fuel is priced on
 * the straight grade between its ends ([CostModel.climbM]); a version 1 fuel file (priced over the terrain) is refused
 * and rebuilt.
 *
 * T578b: time version 4 and fuel version 3 hold the ways that met at each border node ([DriveOverlay.BorderWays]). Without them
 * the cells of two maps side by side did not join a road's two cut ends 2 to 3 m apart as their tiles do (T577). An older file is
 * refused like the ones before it: its cells are made from the graph as routes ask, until the warm-up has written it again.
 */
class OverlayCellFile private constructor(
    val source: GraphSource,
    val tileZoom: Int,
    val level2Zoom: Int,
    private val dir: Map<Long, LongArray>, // key(level, x, y) -> [offset, length]
    val cellCount: Int,
    val fileBytes: Long,
    private val read: (Long, Int) -> ByteArray,
    /** T284: whose cells these are. */
    val metric: DriveMetric = DriveMetric.TIME,
) {
    private class Shortcuts(val from: IntArray, val to: IntArray, val cost: DoubleArray, val length: FloatArray)

    /** The level-1 cell of graph tile ([x], [y]), or null (no cell there). Throws IllegalArgumentException when it is corrupt. */
    fun cell1(x: Int, y: Int): DriveOverlay.Cell? {
        val r = body(1, x, y) ?: return null
        return decoding(1, x, y) {
            val n = r.count()
            val baseNode = IntArray(n); val lon = IntArray(n); val lat = IntArray(n); val level = ByteArray(n)
            val ways = nodes(r, n, lon, lat, level) { i -> baseNode[i] = r.count() }
            val s = shortcuts(r, n)
            DriveOverlay.Cell(x, y, baseNode, s.cost, DriveOverlay.shortcutGraph(source, lon, lat, level, s.from, s.to, s.length), 0, ways = ways)
        }
    }

    /** The level-2 cell of tile ([x], [y]) at [level2Zoom], or null. Throws IllegalArgumentException when it is corrupt. */
    fun cell2(x: Int, y: Int): DriveOverlay.Cell2? {
        val r = body(2, x, y) ?: return null
        return decoding(2, x, y) {
            val n = r.count()
            val step = tileZoom - level2Zoom
            val subX = IntArray(n); val subY = IntArray(n); val subNode = IntArray(n)
            val lon = IntArray(n); val lat = IntArray(n); val level = ByteArray(n)
            val ways = nodes(r, n, lon, lat, level) { i -> subX[i] = (x shl step) + r.count(); subY[i] = (y shl step) + r.count(); subNode[i] = r.count() }
            val s = shortcuts(r, n)
            DriveOverlay.Cell2(x, y, subX, subY, subNode, s.cost, DriveOverlay.shortcutGraph(source, lon, lat, level, s.from, s.to, s.length), 0, ways)
        }
    }

    private fun <T> decoding(level: Int, x: Int, y: Int, block: () -> T): T = try {
        block()
    } catch (e: IllegalStateException) {
        throw IllegalArgumentException("corrupt overlay cell $level/$x/$y: ${e.message}", e)
    }

    private fun body(level: Int, x: Int, y: Int): ByteReader? {
        val e = dir[key(level, x, y)] ?: return null
        val bytes = read(e[0], e[1].toInt())
        require(bytes.size.toLong() == e[1]) { "overlay cell $level/$x/$y truncated" }
        val stored = ByteReader(bytes, bytes.size - 4).u32().toInt()
        require(stored == fnv1a(bytes, bytes.size - 4)) { "overlay cell $level/$x/$y checksum mismatch" }
        return ByteReader(bytes.copyOfRange(0, bytes.size - 4))
    }

    private inline fun nodes(r: ByteReader, n: Int, lon: IntArray, lat: IntArray, level: ByteArray, ref: (Int) -> Unit): DriveOverlay.BorderWays {
        val cls = ArrayList<IntArray>(n)
        val name = ArrayList<IntArray>(n)
        var plon = 0
        var plat = 0
        for (i in 0 until n) {
            ref(i)
            plon += unzz(r.varint()); plat += unzz(r.varint())
            lon[i] = plon; lat[i] = plat
            level[i] = r.u8().toByte()
            val m = r.count()
            val c = IntArray(m); val k = IntArray(m)
            for (w in 0 until m) { c[w] = r.u8(); k[w] = r.count() }
            cls += c; name += k
        }
        val names = List(r.count()) { r.str() }
        return DriveOverlay.BorderWays.make(n) { i ->
            cls[i].indices.map { w ->
                val k = name[i][w]
                require(k <= names.size) { "way name out of range" }
                cls[i][w].toByte() to if (k == 0) null else names[k - 1]
            }
        }
    }

    private fun shortcuts(r: ByteReader, n: Int): Shortcuts {
        val m = r.count()
        val s = Shortcuts(IntArray(m), IntArray(m), DoubleArray(m), FloatArray(m))
        for (e in 0 until m) {
            s.from[e] = r.count().also { require(it < n) { "shortcut node out of range" } }
            s.to[e] = r.count().also { require(it < n) { "shortcut node out of range" } }
            s.cost[e] = Double.fromBits(r.u64())
            s.length[e] = Float.fromBits(r.u32().toInt())
        }
        return s
    }

    fun json(): Map<String, Any?> = linkedMapOf(
        "file" to source.file, "metric" to metric.key, "builtAtMs" to source.builtAtMs, "tileZoom" to tileZoom, "level2Zoom" to level2Zoom,
        "cells" to cellCount, "bytes" to fileBytes,
    )

    companion object {
        /** T284: the fuel cell file's own version (its magic is `DYSF`). T578b: 3, the ways at the border nodes (T286: 2, bridges and tunnels on their straight grade). */
        const val FUEL_VERSION = 3
        const val FUEL_SUFFIX = "-overlay-fuel.idx"
        private val FUEL_MAGIC = byteArrayOf(0x44, 0x59, 0x53, 0x46) // "DYSF"

        /** T284: the cell file of [metric] next to a vector archive: [fileNameFor] for time, `<archive name>-overlay-fuel.idx` for fuel. */
        fun fileNameFor(vectorFileName: String, metric: DriveMetric): String =
            if (metric == DriveMetric.TIME) fileNameFor(vectorFileName) else vectorFileName.substringBeforeLast('.') + FUEL_SUFFIX

        /**
         * T578b: 4, the ways at the border nodes. T283: 3, each level-1 cell priced with the driving side at its centre (2: T282, every cell priced right-hand;
         * 1: T89 to T281, turns free); an older file is refused and rebuilt.
         */
        const val VERSION = 4
        const val SUFFIX = "-overlay.idx"
        private val MAGIC = byteArrayOf(0x44, 0x59, 0x53, 0x4F) // "DYSO"

        /** The cell file next to a vector archive: `<archive name>-overlay.idx` (beside `<archive name>-graph.idx`). */
        fun fileNameFor(vectorFileName: String): String = vectorFileName.substringBeforeLast('.') + SUFFIX

        private fun key(level: Int, x: Int, y: Int): Long = (level.toLong() shl 60) xor (x.toLong() shl 30) xor y.toLong()
        private fun zz(v: Int): Long = ((v shl 1) xor (v shr 31)).toLong() and 0xFFFFFFFFL
        private fun unzz(v: Long): Int = ((v ushr 1) xor -(v and 1)).toInt()

        /**
         * The cells of one graph file ([source]) as a cell file; T284: of [metric] (fuel: the `DYSF` file, with the metric's
         * id and [parameterHash] in its header; time: the `DYSO` file, byte for byte as before).
         */
        fun encode(
            source: GraphSource, tileZoom: Int, level2Zoom: Int, one: List<DriveOverlay.Cell>, two: List<DriveOverlay.Cell2>,
            metric: DriveMetric = DriveMetric.TIME, parameterHash: Int = FuelModel.DEFAULT.hash,
        ): ByteArray {
            class Entry(val level: Int, val x: Int, val y: Int, val body: ByteArray)
            fun body(nodes: Int, writeRef: ByteWriter.(Int) -> Unit, g: RoutingGraph, cost: DoubleArray, ways: DriveOverlay.BorderWays): ByteArray {
                val w = ByteWriter(64 + nodes * 16 + g.edgeCount * 16)
                val names = LinkedHashMap<String, Int>()
                w.varint(nodes.toLong())
                var plon = 0
                var plat = 0
                for (i in 0 until nodes) {
                    w.writeRef(i)
                    w.varint(zz(g.nodeLon[i] - plon)); plon = g.nodeLon[i]
                    w.varint(zz(g.nodeLat[i] - plat)); plat = g.nodeLat[i]
                    w.u8(g.nodeLevel[i].toInt() and 0xFF)
                    w.varint(ways.count(i).toLong())
                    for (k in ways.start[i] until ways.start[i + 1]) {
                        w.u8(ways.wayClass[k].toInt() and 0xFF)
                        w.varint(ways.name[k]?.let { names.getOrPut(it) { names.size + 1 } }?.toLong() ?: 0L)
                    }
                }
                w.varint(names.size.toLong())
                for (s in names.keys) w.str(s)
                w.varint(g.edgeCount.toLong())
                for (e in 0 until g.edgeCount) {
                    w.varint(g.edgeFrom[e].toLong()); w.varint(g.edgeTo[e].toLong())
                    w.u64(cost[e].toRawBits()); w.u32(g.edgeLength[e].toRawBits().toLong() and 0xFFFFFFFFL)
                }
                val b = w.toByteArray()
                return ByteWriter(b.size + 4).apply { bytes(b); u32(fnv1a(b, b.size).toLong() and 0xFFFFFFFFL) }.toByteArray()
            }
            val step = tileZoom - level2Zoom
            val entries = one.sortedWith(compareBy({ it.y }, { it.x })).map { c ->
                Entry(1, c.x, c.y, body(c.baseNode.size, { i -> varint(c.baseNode[i].toLong()) }, c.graph, c.cost, c.ways))
            } + two.sortedWith(compareBy({ it.y }, { it.x })).map { c ->
                Entry(2, c.x, c.y, body(c.subNode.size, { i ->
                    varint((c.subX[i] - (c.x shl step)).toLong()); varint((c.subY[i] - (c.y shl step)).toLong()); varint(c.subNode[i].toLong())
                }, c.graph, c.cost, c.ways))
            }
            val h = ByteWriter(256 + entries.size * 12)
            h.str(source.file); h.str(source.fingerprint); h.str(source.demFingerprint); h.u8(source.zoom); h.u64(source.builtAtMs)
            val fuel = metric != DriveMetric.TIME
            if (fuel) { h.str(metric.key); h.u32(parameterHash.toLong() and 0xFFFFFFFFL) } // T284
            h.u8(tileZoom); h.u8(level2Zoom); h.u8(DriveOverlay.MIN_CLASS.code)
            h.varint(entries.size.toLong())
            for (e in entries) { h.u8(e.level); h.varint(e.x.toLong()); h.varint(e.y.toLong()); h.varint(e.body.size.toLong()) }
            val header = h.toByteArray()
            val head = ByteWriter(9 + header.size)
            head.bytes(if (fuel) FUEL_MAGIC else MAGIC); head.u8(if (fuel) FUEL_VERSION else VERSION); head.u32(header.size.toLong() + 4); head.bytes(header)
            val headBytes = head.toByteArray()
            val out = ByteWriter(headBytes.size + 4 + entries.sumOf { it.body.size })
            out.bytes(headBytes)
            out.u32(fnv1a(headBytes, headBytes.size).toLong() and 0xFFFFFFFFL)
            for (e in entries) out.bytes(e.body)
            return out.toByteArray()
        }

        /**
         * Opens a cell file through [read] (offset, length) -> bytes, reading only its header. Throws
         * IllegalArgumentException for anything but a valid file of [VERSION] (T282: a version 1 file, priced before turns cost, is refused).
         * T284: of [metric]: a time file (`DYSO`) when [metric] is time, else a fuel file (`DYSF`, [FUEL_VERSION]) whose
         * metric id is [metric]'s and whose parameter hash is [parameterHash]; anything else is refused.
         */
        fun open(metric: DriveMetric = DriveMetric.TIME, parameterHash: Int = FuelModel.DEFAULT.hash, read: (Long, Int) -> ByteArray): OverlayCellFile {
            val first = read(0, 9)
            val magic = if (first.size == 9) first.copyOfRange(0, 4) else ByteArray(0)
            val fuel = magic.contentEquals(FUEL_MAGIC)
            require(fuel || magic.contentEquals(MAGIC)) { "not an overlay cell file" }
            require(fuel == (metric != DriveMetric.TIME)) { "a ${if (fuel) "fuel" else "time"} overlay cell file, expected ${metric.key}" } // T284
            val version = first[4].toInt() and 0xFF
            val want = if (fuel) FUEL_VERSION else VERSION
            require(version == want) { "overlay cell file version $version, expected $want" }
            val headerLength = ByteReader(first, 5).u32()
            require(headerLength in 4..(64L shl 20)) { "bad overlay cell file header length $headerLength" }
            val rest = read(9, headerLength.toInt())
            require(rest.size.toLong() == headerLength) { "overlay cell file header truncated" }
            val all = first + rest
            require(ByteReader(all, all.size - 4).u32().toInt() == fnv1a(all, all.size - 4)) { "overlay cell file header checksum mismatch" }
            try {
                val r = ByteReader(all.copyOfRange(0, all.size - 4), 9)
                val src = GraphSource(r.str(), r.str(), r.str(), r.u8(), r.u64(), drive = true)
                if (fuel) {
                    val id = r.str()
                    require(id == metric.key) { "overlay cell file of metric '$id', expected ${metric.key}" }
                    val hash = r.u32().toInt()
                    require(hash == parameterHash) { "overlay cell file priced with other ${metric.key} model parameters (hash ${hash.toUInt()}, expected ${parameterHash.toUInt()})" }
                }
                val tz = r.u8()
                val z2 = r.u8()
                r.u8() // minClass
                val n = r.count()
                var offset = all.size.toLong()
                val dir = HashMap<Long, LongArray>(n * 2)
                repeat(n) {
                    val level = r.u8(); val x = r.count(); val y = r.count(); val len = r.count()
                    require(level in 1..2 && len >= 4) { "bad overlay cell entry" }
                    dir[key(level, x, y)] = longArrayOf(offset, len.toLong())
                    offset += len
                }
                return OverlayCellFile(src, tz, z2, dir, n, offset, read, if (fuel) metric else DriveMetric.TIME)
            } catch (e: IllegalStateException) {
                throw IllegalArgumentException("corrupt overlay cell file header: ${e.message}", e)
            }
        }

        /** [open] over bytes in memory. */
        fun open(bytes: ByteArray, metric: DriveMetric = DriveMetric.TIME, parameterHash: Int = FuelModel.DEFAULT.hash): OverlayCellFile = open(metric, parameterHash) { offset, length ->
            bytes.copyOfRange(offset.coerceAtMost(bytes.size.toLong()).toInt(), minOf(bytes.size.toLong(), offset + length).toInt())
        }
    }
}

/** T578b: a tile a search was going through is there no more (its file was replaced meanwhile): plan the route again over what is there now. */
class GraphGone(message: String) : IllegalStateException(message)

/** A binary min-heap of (priority, node) with lazy deletion. */
internal class MinHeap {
    private var pri = DoubleArray(64)
    private var node = IntArray(64)
    var size = 0
        private set

    /** The smallest priority (T281: the drive search's stop rule); only when [size] > 0. */
    fun peekKey(): Double = pri[0]

    fun push(p: Double, v: Int) {
        if (size == pri.size) { pri = pri.copyOf(size * 2); node = node.copyOf(size * 2) }
        var i = size++
        while (i > 0) {
            val parent = (i - 1) / 2
            if (pri[parent] <= p) break
            pri[i] = pri[parent]; node[i] = node[parent]
            i = parent
        }
        pri[i] = p; node[i] = v
    }

    fun pop(): Int {
        val top = node[0]
        size--
        if (size > 0) {
            val p = pri[size]
            val v = node[size]
            var i = 0
            while (true) {
                var c = 2 * i + 1
                if (c >= size) break
                if (c + 1 < size && pri[c + 1] < pri[c]) c++
                if (pri[c] >= p) break
                pri[i] = pri[c]; node[i] = node[c]
                i = c
            }
            pri[i] = p; node[i] = v
        }
        return top
    }
}
