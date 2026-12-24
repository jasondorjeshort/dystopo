package io.github.jasondorjeshort.dystopo.routing

import io.github.jasondorjeshort.dystopo.gpx.TrackStats
import io.github.jasondorjeshort.dystopo.mvt.Geometry
import io.github.jasondorjeshort.dystopo.mvt.MvtDecoder
import io.github.jasondorjeshort.dystopo.packs.PackPrecedence
import io.github.jasondorjeshort.dystopo.packs.VectorProfile
import io.github.jasondorjeshort.dystopo.pmtiles.PmtilesHeader
import io.github.jasondorjeshort.dystopo.pmtiles.PmtilesReader
import io.github.jasondorjeshort.dystopo.pmtiles.TileIds
import io.github.jasondorjeshort.dystopo.pmtiles.TileType
import io.github.jasondorjeshort.dystopo.search.LayerFilter
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt
import kotlin.math.tan

/** A routable line in lon/lat degrees (for building a graph from anything but a pack: tests, imports). */
class WayLine(val lons: DoubleArray, val lats: DoubleArray, val attrs: WayAttrs) {
    init {
        require(lons.size == lats.size && lons.size >= 2) { "a line needs two or more points" }
    }

    companion object {
        /** A line through [points], each (lat, lon). */
        fun of(attrs: WayAttrs, vararg points: Pair<Double, Double>) =
            WayLine(DoubleArray(points.size) { points[it].second }, DoubleArray(points.size) { points[it].first }, attrs)
    }
}

/** Counters from one graph build, for reports. */
data class GraphBuildStats(
    val zoom: Int,
    val tiles: Int,
    val tileErrors: Int,
    /** Routable `transportation` features read. */
    val features: Int,
    /** Line pieces after clipping to the tiles (one feature can give several). */
    val lines: Int,
    val inputVertices: Int,
    /** Distinct vertices after snapping within [RoutingGraphBuilder.SNAP_M]. */
    val vertices: Int,
    /** Junctions added where lines cross or touch without a shared vertex. */
    val crossings: Int,
    val nodes: Int,
    val edges: Int,
    val duplicateEdges: Int,
    val elevationSamples: Int,
    val timingsMs: Map<String, Long>,
    /** T433: dangling major-road ends joined by the coarse mode's interchange heal (0 outside it). */
    val healed: Int = 0,
    /**
     * T524: the line ends cut at a tile border with a held tile across that the snap left apart, and what the border join did
     * with them ([RoutingGraphBuilder.BORDER_JOIN_M]); null in the coarse mode, which has no border join.
     */
    val borderEnds: Map<String, Any?>? = null,
) {
    fun json(): Map<String, Any?> = linkedMapOf(
        "zoom" to zoom, "tiles" to tiles, "tileErrors" to tileErrors, "features" to features, "lines" to lines,
        "inputVertices" to inputVertices, "vertices" to vertices, "crossings" to crossings, "nodes" to nodes, "edges" to edges,
        "duplicateEdges" to duplicateEdges, "elevationSamples" to elevationSamples, "healed" to healed, "borderEnds" to borderEnds, "timingsMs" to timingsMs,
    )
}

/**
 * T149: the size of one vector archive's graph build, read before it starts ([RoutingGraphBuilder.measure]): the tiles at
 * the read zoom, and the routable line vertices of an even sample of them scaled to every tile ([vertices], what the
 * build's arrays grow with). [estimateBytes] is the heap the build may take at its peak, the margin included.
 */
data class GraphBuildSize(
    val zoom: Int,
    val tiles: Int,
    val archiveBytes: Long,
    val sampledTiles: Int,
    val sampledVertices: Long,
    /** Routable vertices in every tile at [zoom], scaled from the sample (the build's `inputVertices`, about). */
    val vertices: Long,
    /** T433: measured for a coarse build (layer B: its classes only, and its own fitted estimate). */
    val coarse: Boolean = false,
) {
    val fittedPeakBytes: Long get() = if (coarse) RoutingGraphBuilder.coarseFittedPeakBytes(vertices) else RoutingGraphBuilder.fittedPeakBytes(vertices)
    val estimateBytes: Long get() = if (coarse) RoutingGraphBuilder.coarseEstimatePeakBytes(vertices) else RoutingGraphBuilder.estimatePeakBytes(vertices)

    fun json(): Map<String, Any?> = linkedMapOf(
        "zoom" to zoom, "tiles" to tiles, "archiveBytes" to archiveBytes, "sampledTiles" to sampledTiles,
        "sampledVertices" to sampledVertices, "vertices" to vertices, "coarse" to coarse, "fittedPeakBytes" to fittedPeakBytes, "estimateBytes" to estimateBytes,
    )
}

/**
 * Builds a [RoutingGraph] from the routable lines of a vector pack ([WayAttrs.of]: paths, footways,
 * cycleways, tracks, service and minor roads up to primary, and since T73 trunks and motorways for
 * drive mode, trunks since T525 for hike and bike too outside the countries [TrunkAccess] closes; outdoors or
 * OpenMapTiles schema):
 *
 * 1. Every tile at the archive's max zoom (capped at 14, where both schemas hold every line unmerged)
 *    is decoded; each line is clipped to its tile's exact square (tiles repeat a buffer around their
 *    edge), so the pieces of a line in neighbouring tiles meet end to end on the shared tile border.
 * 2. Vertices within [SNAP_M] of each other become one, which joins those pieces, shared OSM nodes
 *    and lines that merely end at the same spot. T89: a point where a bridge or tunnel was cut at a tile
 *    border snaps only to cut points of bridges (or tunnels) and becomes a node of that level
 *    ([RoutingGraph.nodeLevel]), so a road passing under a bridge at a tile border is not joined to it.
 *    T524, the border join: where a line runs almost along a tile border, each tile simplifies it a little differently
 *    and its two cut ends can land more than [SNAP_M] apart; each cut end still used by one line only is joined to the
 *    nearest such end on the same border from the other side (same level, class and name), when each is the other's
 *    nearest and they lie within [BORDER_JOIN_M] ([joinAtBorders]). Ends that are not cut points never join this way.
 * 3. Where two segments cross or touch without a shared vertex, a vertex is added to both, so the
 *    junction exists; not for bridges and tunnels, which pass over or under what they cross, and not
 *    between a trunk or motorway and anything but another road (T73: a trail crossing a highway does
 *    not join it, so hike and bike graphs keep their edges).
 * 4. Lines are split into edges at every vertex used more than once and at line ends. Edges run in
 *    the line's direction, so one-way flags (T73) keep their meaning; a line drawn twice (the same
 *    vertices) is one edge whose drive flags allow what either copy allowed.
 * 5. Elevation from [elevation] (when given) is sampled at every vertex, and the edge's ascent and
 *    descent from samples every [SAMPLE_M] along it.
 * 6. T89: the component summary ([RoutingGraph.footComponent], [RoutingGraph.driveComponent]): the
 *    connected parts of the network hiking and cycling may use and that cars may use (one-ways ignored),
 *    T525: hike and bike close the same edges (motorways, and the trunk roads of a country [TrunkAccess] closes,
 *    read per edge as the search reads them), so one foot label serves both; each marked open when it reaches a tile the pack does not have (it may go on in another pack), so
 *    the router refuses a route between two parts nothing joins without searching either.
 *
 * Coordinates are snapped in the integer frame of the read zoom (4096 units per tile).
 * [progress] is called after each tile with (done, total).
 *
 * T433, the coarse mode ([coarse]; ADR 0073 layer B, the phone-wide major-roads graph from z7 tiles of the public
 * OpenMapTiles-schema source, [COARSE_ZOOM]): only motorway, trunk and primary are read ([coarseAttrs]), undirected (the
 * coarse zooms carry no `oneway`) and without speed limits (none at z6 to z10), so drive times come from class speeds.
 * Generalisation moves a road's vertices by up to a tile unit and two tiles simplify one road differently, so the snap and
 * crossing tolerance is [COARSE_SNAP_UNITS] tile units instead of [SNAP_M], and the crossing grid's cell is never under
 * [COARSE_CELL_FLOOR_UNITS] (a coarse segment can be tens of kilometres long). The coarse zooms drop interchange ramps, so
 * a motorway meeting another only through ramps stops short of it: after the crossings, each dangling end of a line is
 * joined to the nearest point of another line ahead of it, within [COARSE_HEAL_MAX_DEG] of its heading and [COARSE_HEAL_M]
 * ([GraphBuildStats.healed] counts them). Build with [build] (tiles at one zoom; B never mixes zooms) or from lines with
 * `source.zoom` = [COARSE_ZOOM]; weigh a build first with [measureTiles] (`coarse = true`) and [coarseEstimatePeakBytes].
 */
class RoutingGraphBuilder(
    private val elevation: ElevationSampler? = null,
    private val demFingerprint: String = "",
    /** T433: build layer B's coarse graph (see the class comment). Before [progress], which callers pass as a trailing lambda. */
    private val coarse: Boolean = false,
    private val progress: (Int, Int) -> Unit = { _, _ -> },
) {
    var stats: GraphBuildStats? = null
        private set

    private val timings = LinkedHashMap<String, Long>()
    private var clock: () -> Long = { 0L }

    /** A monotonic millisecond clock for [GraphBuildStats.timingsMs] (commonMain has none); optional. */
    fun withClock(nowMs: () -> Long): RoutingGraphBuilder = apply { clock = nowMs }

    private inline fun <T> timed(label: String, block: () -> T): T {
        val t0 = clock()
        return block().also { timings[label] = (timings[label] ?: 0L) + (clock() - t0) }
    }

    /** Builds the graph of the vector archive [reader], the file [fileName]. */
    fun build(reader: PmtilesReader, fileName: String, builtAtMs: Long = 0L): RoutingGraph {
        val h = reader.header
        require(h.tileType == TileType.MVT) { "not a vector archive (tile type ${h.tileType.label})" }
        val z = min(h.maxZoom, MAX_ZOOM)
        val metadata = runCatching { reader.metadata() }.getOrDefault(emptyMap())
        val openMapTiles = PackPrecedence.vectorProfile(metadata) == VectorProfile.OPENMAPTILES
        val ids = timed("directory") { tileIdsAt(reader, z) }
        val acc = Accumulator(z, (h.minLat + h.maxLat) / 2)
        val (errors, features) = timed("readTiles") { readTiles(ids, openMapTiles, acc) { tz, tx, ty -> reader.tile(tz, tx, ty) } }
        val present = HashSet<Long>(ids.size * 2)
        for (id in ids) { val t = TileIds.toZxy(id); present += tileKey(t.x, t.y) }
        return assemble(acc, GraphSource(fileName, fingerprint(h), demFingerprint, z, builtAtMs, drive = driveCapable(metadata)), ids.size, errors, features, present)
    }

    /**
     * T432 (ADR 0073, layer A): builds the graph of a set of vector tiles held elsewhere (an area kept as tiles, OpenMapTiles
     * schema): the tiles [ids] (ids at zoom [z], [TileIds]) read through [read], clipped and joined as a pack's are. The whole
     * set at its deepest zoom is an area's A ([build] of a [io.github.jasondorjeshort.dystopo.search.TileSetSource]); a few
     * tiles around a route's end are an end disc ([EndDiscs]). [fingerprint] names the tiles (the graph is rebuilt when it
     * changes); [midLat] is the set's middle latitude (the snap's metres per unit). Drive capable: the schema has `oneway`.
     */
    fun build(
        z: Int, ids: Collection<Long>, midLat: Double, fileName: String, fingerprint: String, builtAtMs: Long = 0L,
        openMapTiles: Boolean = true, read: (Int, Int, Int) -> ByteArray?,
    ): RoutingGraph {
        val sorted = ids.sorted()
        val acc = Accumulator(z, midLat)
        val (errors, features) = timed("readTiles") { readTiles(sorted, openMapTiles, acc, read = read) }
        val present = HashSet<Long>(sorted.size * 2)
        for (id in sorted) { val t = TileIds.toZxy(id); present += tileKey(t.x, t.y) }
        return assemble(acc, GraphSource(fileName, fingerprint, demFingerprint, z, builtAtMs, drive = true), sorted.size, errors, features, present)
    }

    /** T432: [build] of every tile of [source] at its deepest zoom (capped at [MAX_ZOOM]): an area's layer A. */
    fun build(source: io.github.jasondorjeshort.dystopo.search.TileSetSource, fileName: String, builtAtMs: Long = 0L): RoutingGraph {
        val z = min(source.maxZoom, MAX_ZOOM)
        return build(z, source.tileIds(z), source.midLat, fileName, source.fingerprint, builtAtMs) { tz, tx, ty -> source.tile(tz, tx, ty) }
    }

    /**
     * T456: vertices of other partitions put into the snap before this build's lines (frame units of the read zoom). T524, for
     * the border join: each one's uses by its own partition's lines before the crossings ([use], at most 2), and, for a line's
     * end cut at a tile border and still used by that line alone, the border ([cut], [borderCode]; else [NO_CUT]), the line's
     * class code ([cls]) and name.
     */
    internal class Seed(
        val x: DoubleArray, val y: DoubleArray, val level: ByteArray,
        val use: ByteArray, val cut: IntArray, val cls: ByteArray, val name: Array<String?>,
    )

    /**
     * T456: what one seeded build left behind for its partitioned caller: every vertex (the seeds first, [seeded] of them;
     * [snapVertices] before the crossings added theirs), its node in the graph (-1 when it is none) and the snap tolerance
     * in frame units. T524: for the first [snapVertices], what a [Seed] carries of them ([use], [cut], [cls], [name]) after
     * this build's border join; the seeds' own entries are not this build's to pass on and stay 0 and [NO_CUT].
     */
    internal class Assembly(
        val x: DoubleArray, val y: DoubleArray, val level: ByteArray, val nodeOf: IntArray,
        val seeded: Int, val snapVertices: Int, val tol: Double,
        val use: ByteArray, val cut: IntArray, val cls: ByteArray, val name: Array<String?>,
        /** T524: [BORDER_JOIN_M] in frame units. */
        val joinWidth: Double,
    )

    /** T456: set by a build given a [Seed] ([buildPiece]). */
    internal var assembly: Assembly? = null
        private set

    /**
     * T456 (ADR 0049 C, proposal 0081): one partition's graph from the tiles [ids] alone (read in that order), in the frame of
     * zoom [frameZoom] whose metres per unit are taken at [midLat]: each tile's lines clipped to its own square, or to the
     * squares [squares] gives it (a shallower tile scaled into the frame). [present] (frame tile keys, [tileKey]) decides
     * the component summary's open flag; [seed] puts other partitions' border vertices into the snap first, and the build
     * then leaves its [assembly]. The graph is not split: the caller cuts it at [GraphTiler.ZOOM].
     */
    internal fun buildPiece(
        frameZoom: Int, ids: List<Long>, midLat: Double, source: GraphSource, openMapTiles: Boolean, present: Set<Long>,
        seed: Seed, squares: ((io.github.jasondorjeshort.dystopo.geo.TileId) -> List<IntArray>)? = null, outdoors: Set<Long> = emptySet(),
        read: (Int, Int, Int) -> ByteArray?,
    ): RoutingGraph {
        val acc = Accumulator(frameZoom, midLat)
        val (errors, features) = timed("readTiles") { readTiles(ids, openMapTiles, acc, squares, outdoors, read) }
        return assemble(acc, source, ids.size, errors, features, present, seed)
    }

    /**
     * Decodes tiles [ids] into [acc] (each line clipped to its tile's square), calling [progress]; returns (errors, features).
     * T456: with [squares], a tile of a zoom at or above the frame's ([Accumulator.z]) is scaled into the frame and its lines are
     * clipped to each square [squares] gives it instead (frame tiles as x, y; rule (iii)'s z13 piece cut to z14 squares).
     * T578a: the tiles [outdoors] are read under the outdoors schema whatever [openMapTiles] says of the others.
     */
    private fun readTiles(
        ids: List<Long>, openMapTiles: Boolean, acc: Accumulator,
        squares: ((io.github.jasondorjeshort.dystopo.geo.TileId) -> List<IntArray>)? = null, outdoors: Set<Long> = emptySet(),
        read: (Int, Int, Int) -> ByteArray?,
    ): Pair<Int, Int> {
        var errors = 0
        var features = 0
        ids.forEachIndexed { i, id ->
            val t = TileIds.toZxy(id)
            try {
                val bytes = read(t.z, t.x, t.y)
                if (bytes != null) {
                    val tile = MvtDecoder.decode(LayerFilter.filter(bytes, LAYERS))
                    for (layer in tile.layers) {
                        if (layer.name != LAYER) continue
                        val scale = UNITS.toDouble() / layer.extent
                        for (f in layer.features) {
                            val g = f.geometry as? Geometry.Lines ?: continue
                            val attrs = readAttrs(f.properties, openMapTiles && id !in outdoors, coarse) ?: continue
                            features++
                            for (line in g.lines) {
                                if (squares != null) {
                                    val f = (1 shl (acc.z - t.z)).toDouble()
                                    val xs = DoubleArray(line.size) { (t.x * UNITS + line[it].x * scale) * f }
                                    val ys = DoubleArray(line.size) { (t.y * UNITS + line[it].y * scale) * f }
                                    for (sq in squares(t)) acc.addClipped(xs, ys, attrs, sq[0] * UNITS.toDouble(), sq[1] * UNITS.toDouble(), (sq[0] + 1) * UNITS.toDouble(), (sq[1] + 1) * UNITS.toDouble())
                                    continue
                                }
                                val xs = DoubleArray(line.size) { t.x * UNITS + line[it].x * scale }
                                val ys = DoubleArray(line.size) { t.y * UNITS + line[it].y * scale }
                                acc.addClipped(xs, ys, attrs, t.x * UNITS.toDouble(), t.y * UNITS.toDouble(), (t.x + 1) * UNITS.toDouble(), (t.y + 1) * UNITS.toDouble())
                            }
                        }
                    }
                }
            } catch (e: IllegalArgumentException) {
                errors++ // one bad tile must not sink the graph
            }
            progress(i + 1, ids.size)
        }
        return errors to features
    }

    /** Builds a graph from lon/lat lines (tests; any non-pack source), snapping in the zoom-14 frame. */
    fun build(lines: List<WayLine>, source: GraphSource): RoutingGraph {
        val z = source.zoom
        val lat0 = if (lines.isEmpty()) 0.0 else lines.sumOf { it.lats.average() } / lines.size
        val acc = Accumulator(z, lat0)
        val world = UNITS.toDouble() * (1 shl z)
        for (l in lines) {
            val a = if (coarse) coarseAttrs(l.attrs) ?: continue else l.attrs
            acc.add(DoubleArray(l.lons.size) { (l.lons[it] + 180) / 360 * world }, DoubleArray(l.lats.size) { mercY(l.lats[it]) * world }, a)
        }
        progress(1, 1)
        return assemble(acc, source, 0, 0, lines.size, null)
    }

    /** Line pieces in world units of zoom [z] (4096 per tile). */
    private inner class Accumulator(val z: Int, lat0: Double) {
        val xs = ArrayList<DoubleArray>()
        val ys = ArrayList<DoubleArray>()
        val attrs = ArrayList<WayAttrs>()
        /**
         * T89, T524: per line, the tile border its first and its last point were cut at ([borderCode]), or [NO_CUT] for a point
         * the line has there itself. Only a piece's ends are ever cut points.
         */
        val cutStart = IntList()
        val cutEnd = IntList()
        /** Metres per world unit at the pack's middle latitude. */
        val metersPerUnit = 40_075_016.686 * cos(lat0 * PI / 180) / (UNITS.toDouble() * (1 shl z))
        var inputVertices = 0

        fun add(x: DoubleArray, y: DoubleArray, a: WayAttrs, startCut: Int = NO_CUT, endCut: Int = NO_CUT) {
            if (x.size < 2) return
            xs += x; ys += y; attrs += a; cutStart.add(startCut); cutEnd.add(endCut)
            inputVertices += x.size
        }

        /** Adds the parts of the line inside [x0, x1] x [y0, y1] (Liang-Barsky per segment). */
        fun addClipped(x: DoubleArray, y: DoubleArray, a: WayAttrs, x0: Double, y0: Double, x1: Double, y1: Double) {
            var px = DoubleList()
            var py = DoubleList()
            var startCut = NO_CUT
            var endCut = NO_CUT
            // T524: the border each side of the square lies on, and which side of it the square is (west and north: 0).
            val codes = intArrayOf(borderCode(x0, false, 1), borderCode(x1, false, 0), borderCode(y0, true, 1), borderCode(y1, true, 0))
            fun flush() {
                if (px.size >= 2) add(px.toArray(), py.toArray(), a, startCut, endCut)
                px = DoubleList(); py = DoubleList(); startCut = NO_CUT; endCut = NO_CUT
            }
            for (i in 0 until x.size - 1) {
                val ax = x[i]; val ay = y[i]; val bx = x[i + 1]; val by = y[i + 1]
                val dx = bx - ax; val dy = by - ay
                var t0 = 0.0
                var t1 = 1.0
                var in0 = -1
                var out1 = -1
                var visible = true
                val ps = doubleArrayOf(-dx, dx, -dy, dy)
                val qs = doubleArrayOf(ax - x0, x1 - ax, ay - y0, y1 - ay)
                for (side in 0 until 4) {
                    val p = ps[side]; val q = qs[side]
                    if (p == 0.0) {
                        if (q < 0) { visible = false; break }
                    } else {
                        val r = q / p
                        if (p < 0) { if (r > t1) { visible = false; break }; if (r > t0) { t0 = r; in0 = side } }
                        else { if (r < t0) { visible = false; break }; if (r < t1) { t1 = r; out1 = side } }
                    }
                }
                if (!visible) { flush(); continue }
                val sx = ax + t0 * dx; val sy = ay + t0 * dy
                val ex = ax + t1 * dx; val ey = ay + t1 * dy
                if (px.size == 0 || px[px.size - 1] != sx || py[py.size - 1] != sy) {
                    flush()
                    px.add(sx); py.add(sy); startCut = if (t0 > 0.0) codes[in0] else NO_CUT
                }
                px.add(ex); py.add(ey); endCut = if (t1 < 1.0) codes[out1] else NO_CUT
                if (t1 < 1.0) flush() // left the tile
            }
            flush()
        }
    }

    /** Snapped vertices with a hash grid of cell [tol]; T89: a vertex snaps only to vertices of its own level. */
    private class Vertices(val tol: Double) {
        val x = DoubleList()
        val y = DoubleList()
        val level = ArrayList<Byte>()
        private val cells = HashMap<Long, IntList>()
        private fun key(cx: Long, cy: Long) = (cx shl 32) xor (cy and 0xFFFFFFFFL)

        /** T456: a vertex of a neighbouring partition's border band, added as it is (it was distinct there). */
        fun seed(px: Double, py: Double, lv: Byte) {
            val v = x.size
            x.add(px); y.add(py); level += lv
            cells.getOrPut(key(floor(px / tol).toLong(), floor(py / tol).toLong())) { IntList(2) }.add(v)
        }

        /** The vertex within [tol] of (px, py) nearest to it, or a new one there. */
        fun id(px: Double, py: Double, lv: Byte = 0): Int {
            val cx = floor(px / tol).toLong()
            val cy = floor(py / tol).toLong()
            var best = -1
            var bestD = tol * tol
            for (dy in -1L..1L) for (dx in -1L..1L) {
                val list = cells[key(cx + dx, cy + dy)] ?: continue
                for (i in 0 until list.size) {
                    val v = list[i]
                    if (level[v] != lv) continue
                    val ddx = x[v] - px; val ddy = y[v] - py
                    val d = ddx * ddx + ddy * ddy
                    if (d <= bestD) { bestD = d; best = v }
                }
            }
            if (best >= 0) return best
            val v = x.size
            x.add(px); y.add(py); level += lv
            cells.getOrPut(key(cx, cy)) { IntList(2) }.add(v)
            return v
        }
    }

    /**
     * [present]: the archive's tiles at the read zoom ([tileKey]), for the component summary's open flag (a
     * component with a node on the border of a tile the archive does not have may go on in another pack);
     * null without an archive (every component counts as open).
     */
    private fun assemble(acc: Accumulator, source: GraphSource, tiles: Int, errors: Int, features: Int, present: Set<Long>?, seed: Seed? = null): RoutingGraph {
        val tol = if (coarse) COARSE_SNAP_UNITS else SNAP_M / acc.metersPerUnit
        val verts = Vertices(tol)
        // T456: the border band of the partitions built before this one, so a line's end at the border lands on their vertex.
        if (seed != null) for (i in seed.x.indices) verts.seed(seed.x[i], seed.y[i], seed.level[i])
        val seeded = verts.x.size
        // 2. Snap.
        val lines = timed("snap") {
            val out = ArrayList<IntArray>(acc.xs.size)
            for (i in acc.xs.indices) {
                val ids = IntList(acc.xs[i].size)
                val a = acc.attrs[i]
                val lv = a.brunnelKind.toByte()
                val last = acc.xs[i].size - 1
                for (k in acc.xs[i].indices) {
                    // T89: a bridge or tunnel cut at the tile border joins only its own other piece there.
                    val cut = (k == 0 && acc.cutStart[i] != NO_CUT) || (k == last && acc.cutEnd[i] != NO_CUT)
                    val v = verts.id(acc.xs[i][k], acc.ys[i][k], if (a.brunnel && cut) lv else 0)
                    if (ids.size == 0 || ids[ids.size - 1] != v) ids.add(v)
                }
                out += ids.toArray()
            }
            out
        }
        val vertexCountBeforeCrossings = verts.x.size
        // 2b. T524: the ends cut at a tile border that the snap left apart, joined across it.
        val border = if (coarse) null else timed("borderJoin") { joinAtBorders(lines, acc, verts, seeded, seed, tol, present) }
        // 3. Crossings.
        val crossed0 = timed("crossings") { addCrossings(lines, acc.attrs, verts, tol) }
        // T433: the coarse mode's interchange heal (appends a connector line, and its attrs, per joined end).
        healed = 0
        val crossed = if (!coarse) crossed0 else timed("heal") { heal(crossed0, acc.attrs, verts, UNITS.toDouble() * (1 shl acc.z)) }
        // 4. Split at junctions.
        val occ = IntArray(verts.x.size)
        val isEnd = BooleanArray(verts.x.size)
        for (l in crossed) {
            if (l.size < 2) continue
            for (v in l) occ[v]++
            isEnd[l[0]] = true
            isEnd[l[l.size - 1]] = true
        }
        val world = UNITS.toDouble() * (1 shl acc.z)
        fun lonE6(v: Int): Int = ((verts.x[v] / world * 360.0 - 180.0) * E6).roundToInt()
        fun latE6(v: Int): Int = (unmercY(verts.y[v] / world) * E6).roundToInt()

        val nodeOf = IntArray(verts.x.size) { -1 }
        val nodeVerts = IntList()
        fun node(v: Int): Int {
            if (nodeOf[v] < 0) { nodeOf[v] = nodeVerts.size; nodeVerts.add(v) }
            return nodeOf[v]
        }
        val eFrom = IntList(); val eTo = IntList(); val eCls = IntList(); val eAttrs = IntList(); val eFlags = IntList(); val eSpeed = IntList()
        val eName = IntList() // T49: 0 = unnamed, else 1 + index into names
        val names = ArrayList<String>()
        val nameIds = HashMap<String, Int>()
        val geomStart = IntList(); geomStart.add(0)
        val geomVerts = IntList()
        // Canonical vertex list -> (edge index, or -1 for a dropped zero-length edge; whether the edge runs the canonical way).
        val seen = HashMap<String, Pair<Int, Boolean>>()
        var duplicates = 0
        timed("split") {
            for ((li, l) in crossed.withIndex()) {
                if (l.size < 2) continue
                val a = acc.attrs[li]
                var start = 0
                for (k in 1 until l.size) {
                    val v = l[k]
                    if (k < l.size - 1 && occ[v] < 2 && !isEnd[v]) continue
                    // Edge from l[start] to l[k].
                    val from = l[start]
                    val mid = (start + 1 until k).map { l[it] }
                    val fwd = listOf(from) + mid + v
                    val canonical = fwd.first() < fwd.last() || (fwd.first() == fwd.last() && fwd.size > 2 && fwd[1] <= fwd[fwd.size - 2])
                    val key = (if (canonical) fwd else fwd.reversed()).joinToString(",")
                    val prev = seen[key]
                    if (prev != null) {
                        duplicates++
                        if (prev.first >= 0) eFlags[prev.first] = mergeDriveFlags(eFlags[prev.first], a.flags, sameDirection = prev.second == canonical)
                    } else if (from == v && mid.isEmpty()) {
                        seen[key] = -1 to canonical
                    } else {
                        seen[key] = eFrom.size to canonical
                        eFrom.add(node(from)); eTo.add(node(v))
                        eCls.add(a.cls.code); eAttrs.add(a.packed); eFlags.add(a.flags); eSpeed.add(a.maxspeedKmh)
                        eName.add(a.name?.let { nm -> nameIds.getOrPut(nm) { names += nm; names.size } } ?: 0)
                        for (m in mid) geomVerts.add(m)
                        geomStart.add(geomVerts.size)
                    }
                    start = k
                }
            }
        }
        // 5. Coordinates, elevation, lengths, ascent and descent.
        val n = nodeVerts.size
        val m = eFrom.size
        val nodeLon = IntArray(n) { lonE6(nodeVerts[it]) }
        val nodeLat = IntArray(n) { latE6(nodeVerts[it]) }
        val gs = geomStart.toArray()
        val gv = geomVerts.toArray()
        val gLon = IntArray(gv.size) { lonE6(gv[it]) }
        val gLat = IntArray(gv.size) { latE6(gv[it]) }
        var samples = 0
        val sampler = elevation
        val len = FloatArray(m)
        val asc = FloatArray(m)
        val desc = FloatArray(m)
        val (nodeEle, gEle) = timed("elevation") {
            // Pass 1: every point to sample (nodes, vertices, then points every SAMPLE_M along each segment).
            val sLat = DoubleList(n + gv.size * 2)
            val sLon = DoubleList(n + gv.size * 2)
            for (i in 0 until n) { sLat.add(nodeLat[i] / E6); sLon.add(nodeLon[i] / E6) }
            for (i in gv.indices) { sLat.add(gLat[i] / E6); sLon.add(gLon[i] / E6) }
            val segLen = DoubleList(gv.size + 2 * m)
            for (e in 0 until m) {
                val cnt = gs[e + 1] - gs[e] + 2
                fun lat(k: Int) = (if (k == 0) nodeLat[eFrom[e]] else if (k == cnt - 1) nodeLat[eTo[e]] else gLat[gs[e] + k - 1]) / E6
                fun lon(k: Int) = (if (k == 0) nodeLon[eFrom[e]] else if (k == cnt - 1) nodeLon[eTo[e]] else gLon[gs[e] + k - 1]) / E6
                for (k in 1 until cnt) {
                    val d = TrackStats.distanceM(lat(k - 1), lon(k - 1), lat(k), lon(k))
                    segLen.add(d)
                    if (sampler == null) continue
                    val steps = ceil(d / SAMPLE_M).toInt()
                    for (st in 1 until steps) {
                        val f = st.toDouble() / steps
                        sLat.add(lat(k - 1) + (lat(k) - lat(k - 1)) * f)
                        sLon.add(lon(k - 1) + (lon(k) - lon(k - 1)) * f)
                    }
                }
            }
            // Sample in DEM tile order, so each tile is decoded once however small the sampler's cache.
            val total = if (sampler == null) 0 else sLat.size
            val values = DoubleArray(total)
            if (sampler != null) {
                val order = LongArray(total) { i ->
                    val tx = ((sLon[i] + 180) / 360 * (1 shl SORT_ZOOM)).toLong().coerceIn(0, (1L shl SORT_ZOOM) - 1)
                    val ty = (mercY(sLat[i]) * (1 shl SORT_ZOOM)).toLong().coerceIn(0, (1L shl SORT_ZOOM) - 1)
                    (((ty shl SORT_ZOOM) or tx) shl 32) or i.toLong()
                }
                order.sort()
                for (o in order) {
                    val i = (o and 0xFFFFFFFFL).toInt()
                    values[i] = sampler.elevation(sLat[i], sLon[i])
                }
                samples = total
            }
            val nodeEle = FloatArray(n) { if (sampler == null) Float.NaN else RoutingGraph.quantizeEle(values[it]) }
            val gEle = FloatArray(gv.size) { if (sampler == null) Float.NaN else RoutingGraph.quantizeEle(values[n + it]) }
            // Pass 2: lengths, ascent and descent, reading the samples in the order pass 1 queued them.
            var next = n + gv.size
            var seg = 0
            for (e in 0 until m) {
                val cnt = gs[e + 1] - gs[e] + 2
                fun ele(k: Int) = (if (k == 0) nodeEle[eFrom[e]] else if (k == cnt - 1) nodeEle[eTo[e]] else gEle[gs[e] + k - 1]).toDouble()
                var length = 0.0
                var up = 0.0
                var down = 0.0
                var prev = ele(0)
                for (k in 1 until cnt) {
                    val d = segLen[seg++]
                    length += d
                    if (sampler == null) continue
                    val steps = ceil(d / SAMPLE_M).toInt()
                    for (st in 1..steps) {
                        val cur = if (st == steps) ele(k) else values[next++]
                        if (!cur.isNaN() && !prev.isNaN()) {
                            if (cur > prev) up += cur - prev else down += prev - cur
                        }
                        if (!cur.isNaN()) prev = cur
                    }
                }
                len[e] = RoutingGraph.quantizeLength(length)
                asc[e] = RoutingGraph.quantizeLength(up)
                desc[e] = RoutingGraph.quantizeLength(down)
            }
            nodeEle to gEle
        }
        val plain = RoutingGraph(
            source, nodeLon, nodeLat, nodeEle, eFrom.toArray(), eTo.toArray(), len, asc, desc,
            ByteArray(m) { eCls[it].toByte() }, ByteArray(m) { eAttrs[it].toByte() }, ByteArray(m) { eFlags[it].toByte() },
            gs, gLon, gLat, gEle, eName.toArray(), names, ByteArray(m) { eSpeed[it].toByte() },
            ByteArray(n) { verts.level[nodeVerts[it]] },
        )
        // 6. T89: the component summary.
        val graph = timed("components") {
            fun open(node: Int): Boolean {
                if (present == null) return true
                val vx = verts.x[nodeVerts[node]] / UNITS
                val vy = verts.y[nodeVerts[node]] / UNITS
                val d = tol * 2 / UNITS // within two snap tolerances of a tile border
                for (ox in doubleArrayOf(-d, d)) for (oy in doubleArrayOf(-d, d)) {
                    if (tileKey(floor(vx + ox).toInt(), floor(vy + oy).toInt()) !in present) return true
                }
                return false
            }
            val walk = CostModel(TravelMode.HIKE)
            val car = CostModel(TravelMode.DRIVE)
            fun labels(usable: (Int) -> Boolean): IntArray {
                val parent = IntArray(n) { it }
                fun find(i: Int): Int {
                    var r = i
                    while (parent[r] != r) r = parent[r]
                    var j = i
                    while (parent[j] != r) { val nx = parent[j]; parent[j] = r; j = nx }
                    return r
                }
                for (e in 0 until m) if (usable(e)) {
                    val a = find(plain.edgeFrom[e]); val b = find(plain.edgeTo[e])
                    if (a != b) parent[max(a, b)] = min(a, b)
                }
                val ids = HashMap<Int, Int>()
                val comp = IntArray(n) { ids.getOrPut(find(it)) { ids.size } }
                val isOpen = BooleanArray(ids.size)
                for (i in 0 until n) if (!isOpen[comp[i]] && open(i)) isOpen[comp[i]] = true
                return IntArray(n) { comp[it] * 2 + if (isOpen[comp[it]]) 1 else 0 }
            }
            val foot = labels { e -> walk.usable(plain, e) } // T525: the bike's network too (CostModel: the same closures)
            val drive = labels { e -> source.drive && car.usable(plain, e) }
            RoutingGraph(
                source, plain.nodeLon, plain.nodeLat, plain.nodeEle, plain.edgeFrom, plain.edgeTo, plain.edgeLength, plain.edgeAscent, plain.edgeDescent,
                plain.edgeClass, plain.edgeAttrs, plain.edgeFlags, plain.geomStart, plain.geomLon, plain.geomLat, plain.geomEle, plain.edgeName, plain.names,
                plain.edgeSpeed, plain.nodeLevel, foot, drive,
            )
        }
        if (seed != null) {
            val nv = vertexCountBeforeCrossings
            assembly = Assembly(
                verts.x.toArray(), verts.y.toArray(), verts.level.toByteArray(), nodeOf, seeded, nv, tol,
                border?.use ?: ByteArray(nv), border?.cut ?: IntArray(nv) { NO_CUT }, border?.cls ?: ByteArray(nv), border?.name ?: arrayOfNulls(nv),
                BORDER_JOIN_M / acc.metersPerUnit,
            )
        }
        stats = GraphBuildStats(
            zoom = acc.z, tiles = tiles, tileErrors = errors, features = features, lines = acc.xs.size,
            inputVertices = acc.inputVertices, vertices = verts.x.size - seeded, crossings = verts.x.size - vertexCountBeforeCrossings + crossingsOnExisting,
            nodes = n, edges = m, duplicateEdges = duplicates, elevationSamples = samples, timingsMs = LinkedHashMap(timings), healed = healed,
            borderEnds = border?.json,
        )
        return graph
    }

    private var crossingsOnExisting = 0
    private var healed = 0

    /**
     * T524: what [joinAtBorders] left: per vertex of the snap, what a [Seed] carries of it (a seeded build only; null otherwise,
     * so a one pass over a large area holds no per-vertex arrays for it), and the report's `borderEnds`.
     */
    private class BorderJoins(val use: ByteArray?, val cut: IntArray?, val cls: ByteArray?, val name: Array<String?>?, val json: Map<String, Any?>)

    /**
     * T524, the border join (step 2b; finding 2026-12-14): a line's end cut at a tile border ([Accumulator.cutStart],
     * [Accumulator.cutEnd]) whose vertex no other line uses is a candidate; so is a [seed]'s vertex its own partition marked
     * so ([Seed.cut]) that no line here uses. Each candidate's partner is the nearest candidate on the same border line from
     * the other side, of the same level, class and name, within [BORDER_JOIN_M], the lower vertex id winning a tie; two
     * candidates that are each other's partner join: the end with the higher id moves onto the other's vertex (a seed's
     * vertex, whose line is another partition's, never moves; two seeds never join here). "Used once" keeps a divided road's
     * carriageways apart: a carriageway already joined to its own twin is no candidate. Moves the ends in [lines] in place.
     *
     * The order is the one pass's: seeds come first and a partition's vertices follow the partitions read before it, so a
     * partitioned build ([PartitionedGraphBuild.build]) joins what the one pass joins (a vertex near a partition corner seen by
     * three partitions may differ; none on the inputs measured).
     */
    private fun joinAtBorders(lines: ArrayList<IntArray>, acc: Accumulator, verts: Vertices, seeded: Int, seed: Seed?, tol: Double, present: Set<Long>?): BorderJoins {
        val nv = verts.x.size
        val occ = IntArray(nv)
        for (l in lines) if (l.size >= 2) for (v in l) occ[v]++
        fun uses(v: Int) = occ[v] + if (seed != null && v < seeded) seed.use[v].toInt() else 0
        val cV = IntList(); val cLine = IntList(); val cEnd = IntList(); val cCode = IntList(); val cCls = IntList()
        val cName = ArrayList<String?>()
        fun add(v: Int, line: Int, end: Int, code: Int, cls: Int, name: String?) {
            cV.add(v); cLine.add(line); cEnd.add(end); cCode.add(code); cCls.add(cls); cName += name
        }
        for ((li, l) in lines.withIndex()) {
            if (l.size < 2) continue
            for (end in 0..1) {
                val code = if (end == 0) acc.cutStart[li] else acc.cutEnd[li]
                if (code == NO_CUT) continue
                val v = if (end == 0) l[0] else l[l.size - 1]
                if (uses(v) != 1) continue
                add(v, li, end, code, acc.attrs[li].cls.code, acc.attrs[li].name)
            }
        }
        if (seed != null) for (s in 0 until seeded) {
            if (seed.cut[s] != NO_CUT && occ[s] == 0 && seed.use[s].toInt() == 1) add(s, -1, -1, seed.cut[s], seed.cls[s].toInt(), seed.name[s])
        }
        val n = cV.size
        val unit = acc.metersPerUnit
        val width = BORDER_JOIN_M / unit
        val reach = BORDER_BANDS_M.last() / unit
        val partner = IntArray(n) { -1 }
        val partnerD = DoubleArray(n) { Double.MAX_VALUE }
        val nearestAny = DoubleArray(n) { Double.MAX_VALUE }
        // Per border line, ordered along it; a window of the widest band either way.
        val byLine = HashMap<Int, IntList>()
        for (i in 0 until n) byLine.getOrPut(cCode[i] shr 1) { IntList(4) }.add(i)
        for ((key, list) in byLine) {
            val horizontal = key and 1 == 1
            val order = IntArray(list.size) { list[it] }.sortedBy { val v = cV[it]; if (horizontal) verts.x[v] else verts.y[v] }
            fun along(i: Int): Double = if (horizontal) verts.x[cV[i]] else verts.y[cV[i]]
            for ((oi, i) in order.withIndex()) {
                val vi = cV[i]
                for (dir in intArrayOf(-1, 1)) {
                    var oj = oi + dir
                    while (oj in order.indices && abs(along(order[oj]) - along(i)) <= reach) {
                        val j = order[oj]
                        oj += dir
                        if (cCode[j] and 1 == cCode[i] and 1) continue // the same side
                        val vj = cV[j]
                        val ddx = verts.x[vj] - verts.x[vi]; val ddy = verts.y[vj] - verts.y[vi]
                        val d = sqrt(ddx * ddx + ddy * ddy)
                        if (d < nearestAny[i]) nearestAny[i] = d
                        if (verts.level[vj] != verts.level[vi] || cCls[j] != cCls[i] || cName[j] != cName[i]) continue
                        if (d < partnerD[i] || (d == partnerD[i] && vj < cV[partner[i]])) { partnerD[i] = d; partner[i] = j }
                    }
                }
            }
        }
        var joins = 0
        val joined = BooleanArray(n)
        for (i in 0 until n) {
            val j = partner[i]
            if (j < i || partnerD[i] > width || partner[j] != i) continue
            if (cLine[i] < 0 && cLine[j] < 0) continue // two other partitions' ends: theirs to join
            // The vertex that stays: a seed's (its line is elsewhere), else the lower id (the one pass's first).
            val (keep, move) = when {
                cLine[i] < 0 -> i to j
                cLine[j] < 0 -> j to i
                cV[i] < cV[j] -> i to j
                else -> j to i
            }
            val li = cLine[move]
            val l = lines[li]
            if (cEnd[move] == 0) l[0] = cV[keep] else l[l.size - 1] = cV[keep]
            if (l.size >= 2 && (l[0] == l[1] || l[l.size - 1] == l[l.size - 2])) {
                val out = IntList(l.size)
                for (v in l) if (out.size == 0 || out[out.size - 1] != v) out.add(v)
                lines[li] = out.toArray()
            }
            joined[i] = true; joined[j] = true
            joins++
        }
        // What a seed carries of this build's vertices (a seeded build only): their uses now and the candidates left.
        var use: ByteArray? = null
        var cut: IntArray? = null
        var cls: ByteArray? = null
        var name: Array<String?>? = null
        if (seed != null) {
            val u = ByteArray(nv)
            for (l in lines) if (l.size >= 2) for (v in l) if (u[v] < 2) u[v]++
            val c = IntArray(nv) { NO_CUT }
            val k = ByteArray(nv)
            val nm = arrayOfNulls<String>(nv)
            for (i in 0 until n) {
                if (joined[i] || cLine[i] < 0) continue
                val v = cV[i]
                if (v < seeded || u[v].toInt() != 1) continue
                c[v] = cCode[i]; k[v] = cCls[i].toByte(); nm[v] = cName[i]
            }
            use = u; cut = c; cls = k; name = nm
        }
        // The report: this build's own ends with a held tile across the border.
        val world = UNITS.toDouble() * (1 shl acc.z)
        var ends = 0
        var endsJoined = 0
        val near = IntArray(BORDER_BANDS_M.size + 1)
        val any = IntArray(BORDER_BANDS_M.size + 1)
        val samples = ArrayList<List<Double>>()
        fun band(d: Double, into: IntArray) {
            val k = BORDER_BANDS_M.indexOfFirst { d * unit <= it }
            into[if (k < 0) BORDER_BANDS_M.size else k]++
        }
        for (i in 0 until n) {
            if (cLine[i] < 0) continue
            val code = cCode[i]
            val v = cV[i]
            val index = code shr 2
            val horizontal = (code shr 1) and 1 == 1
            val across = if (code and 1 == 1) index - 1 else index
            val tx = if (horizontal) floor(verts.x[v] / UNITS).toInt() else across
            val ty = if (horizontal) across else floor(verts.y[v] / UNITS).toInt()
            if (present != null && tileKey(tx, ty) !in present) continue
            ends++
            band(partnerD[i], near)
            band(nearestAny[i], any)
            if (joined[i]) endsJoined++
            else if (samples.size < BORDER_SAMPLES) {
                samples += listOf(round6(unmercY(verts.y[v] / world)), round6(verts.x[v] / world * 360.0 - 180.0))
            }
        }
        fun bands(c: IntArray): Map<String, Int> = linkedMapOf<String, Int>().also { m ->
            BORDER_BANDS_M.forEachIndexed { k, b -> m["upTo${b.toInt()}m"] = c[k] }
            m["fartherOrNone"] = c[BORDER_BANDS_M.size]
        }
        val json = linkedMapOf<String, Any?>(
            "widthM" to BORDER_JOIN_M, "ends" to ends, "joins" to joins, "endsJoined" to endsJoined, "unjoined" to ends - endsJoined,
            "nearestSameRoad" to bands(near), "nearestAny" to bands(any), "unjoinedSamples" to samples,
        )
        return BorderJoins(use, cut, cls, name, json)
    }

    private fun round6(v: Double): Double = kotlin.math.round(v * 1e6) / 1e6

    /**
     * T433 (the coarse mode's interchange heal; T412's spike): each end of a line used by no other line (a dangling end)
     * is joined by a new straight line, with its own line's attributes, to the nearest point within [COARSE_HEAL_M] of
     * another line's segment that lies ahead of it (within [COARSE_HEAL_MAX_DEG] of the heading of the line's last
     * segment); that point becomes a vertex of the segment. Every line here is a major road (the coarse mode reads no other).
     * The reach is converted to world units ([world] per world width) at each end's own latitude (T412's spike used the
     * box's middle latitude; a phone-wide graph spans too many degrees for one).
     */
    private fun heal(lines: List<IntArray>, attrs: ArrayList<WayAttrs>, verts: Vertices, world: Double): List<IntArray> {
        val use = IntArray(verts.x.size)
        for (l in lines) if (l.size >= 2) for (v in l) use[v]++
        fun reachU(y: Double): Double = COARSE_HEAL_M * world / (40_075_016.686 * cos(unmercY(y / world) * PI / 180))
        var cell = 0.0 // the widest reach: at the vertex farthest from the equator
        for (i in 0 until verts.y.size) cell = max(cell, reachU(verts.y[i]))
        if (cell == 0.0) return lines
        val minCos = cos(COARSE_HEAL_MAX_DEG * PI / 180)
        fun key(cx: Long, cy: Long) = (cx shl 32) xor (cy and 0xFFFFFFFFL)
        fun seg(li: Int, k: Int) = (li.toLong() shl 32) or k.toLong()
        // The dangling ends (few) in a grid of the widest reach; each segment then visits the cells round its box. A grid
        // of the segments instead (T412's spike) held every long coarse segment in hundreds of cells.
        val endLine = IntList(); val endV = IntList(); val endDx = DoubleList(); val endDy = DoubleList(); val endReach = DoubleList()
        val grid = HashMap<Long, IntList>()
        for ((li, l) in lines.withIndex()) {
            if (l.size < 2) continue
            for (end in intArrayOf(0, l.size - 1)) {
                val v = l[end]
                if (use[v] != 1) continue
                val prev = l[if (end == 0) 1 else l.size - 2]
                val dx = verts.x[v] - verts.x[prev]; val dy = verts.y[v] - verts.y[prev]
                val dl = sqrt(dx * dx + dy * dy)
                if (dl == 0.0) continue
                val i = endLine.size
                endLine.add(li); endV.add(v); endDx.add(dx / dl); endDy.add(dy / dl); endReach.add(reachU(verts.y[v]))
                grid.getOrPut(key(floor(verts.x[v] / cell).toLong(), floor(verts.y[v] / cell).toLong())) { IntList(2) }.add(i)
            }
        }
        val ends = endLine.size
        val best = DoubleArray(ends) { endReach[it] }
        val bestSeg = LongArray(ends) { -1L }
        val bestT = DoubleArray(ends)
        for ((lj, l) in lines.withIndex()) {
            for (k in 0 until l.size - 1) {
                val a = l[k]; val b = l[k + 1]
                val ax = verts.x[a]; val ay = verts.y[a]; val rx = verts.x[b] - ax; val ry = verts.y[b] - ay
                val len2 = rx * rx + ry * ry
                if (len2 == 0.0) continue
                val cx0 = floor(min(ax, ax + rx) / cell).toLong() - 1; val cx1 = floor(max(ax, ax + rx) / cell).toLong() + 1
                val cy0 = floor(min(ay, ay + ry) / cell).toLong() - 1; val cy1 = floor(max(ay, ay + ry) / cell).toLong() + 1
                for (cy in cy0..cy1) for (cx in cx0..cx1) {
                    val list = grid[key(cx, cy)] ?: continue
                    for (j in 0 until list.size) {
                        val i = list[j]
                        if (endLine[i] == lj) continue
                        val v = endV[i]
                        if (a == v || b == v) continue
                        val px = verts.x[v]; val py = verts.y[v]
                        val t = (((px - ax) * rx + (py - ay) * ry) / len2).coerceIn(0.0, 1.0)
                        val qx = ax + t * rx - px; val qy = ay + t * ry - py
                        val d = sqrt(qx * qx + qy * qy)
                        if (d >= best[i] || d == 0.0) continue
                        if ((qx * endDx[i] + qy * endDy[i]) / d < minCos) continue // not ahead of the end
                        best[i] = d; bestSeg[i] = seg(lj, k); bestT[i] = t
                    }
                }
            }
        }
        val inserts = HashMap<Long, MutableList<Pair<Double, Int>>>()
        val extra = ArrayList<IntArray>()
        for (i in 0 until ends) {
            val sg = bestSeg[i]
            if (sg < 0) continue
            val v = endV[i]
            val lj = (sg shr 32).toInt(); val k = (sg and 0xFFFFFFFFL).toInt()
            val a = lines[lj][k]; val b = lines[lj][k + 1]
            val w = verts.id(verts.x[a] + bestT[i] * (verts.x[b] - verts.x[a]), verts.y[a] + bestT[i] * (verts.y[b] - verts.y[a]))
            if (w == v) continue
            if (w != a && w != b) inserts.getOrPut(sg) { ArrayList(1) } += bestT[i] to w
            extra += intArrayOf(v, w)
            attrs += attrs[endLine[i]]
            healed++
        }
        if (extra.isEmpty()) return lines
        val out = lines.mapIndexed { li, l ->
            val o = IntList(l.size + 2)
            for (k in l.indices) {
                if (o.size == 0 || o[o.size - 1] != l[k]) o.add(l[k])
                if (k == l.size - 1) break
                inserts[seg(li, k)]?.sortedBy { it.first }?.forEach { (_, w) -> if (o[o.size - 1] != w) o.add(w) }
            }
            o.toArray()
        }
        return out + extra
    }

    /**
     * Adds a shared vertex where two segments cross or touch (within the snap tolerance) without
     * sharing one. Segments are bucketed in a grid; a pair is handled in the cell holding its
     * intersection point only, so each crossing is found once.
     */
    private fun addCrossings(lines: List<IntArray>, attrs: List<WayAttrs>, verts: Vertices, tol: Double): List<IntArray> {
        // T433: at coarse zooms 60 m is a fraction of a tile unit and a long segment would span millions of cells.
        val cell = max(CROSSING_CELL_M / (SNAP_M / tol), tol * 4).let { if (coarse) max(it, COARSE_CELL_FLOOR_UNITS) else it }
        val segLine = IntList()
        val segK = IntList()
        val grid = HashMap<Long, IntList>()
        fun key(cx: Long, cy: Long) = (cx shl 32) xor (cy and 0xFFFFFFFFL)
        for ((li, l) in lines.withIndex()) {
            if (attrs[li].brunnel) continue
            for (k in 0 until l.size - 1) {
                val s = segLine.size
                segLine.add(li); segK.add(k)
                val ax = verts.x[l[k]]; val ay = verts.y[l[k]]; val bx = verts.x[l[k + 1]]; val by = verts.y[l[k + 1]]
                val cx0 = floor((min(ax, bx) - tol) / cell).toLong(); val cx1 = floor((max(ax, bx) + tol) / cell).toLong()
                val cy0 = floor((min(ay, by) - tol) / cell).toLong(); val cy1 = floor((max(ay, by) + tol) / cell).toLong()
                for (cy in cy0..cy1) for (cx in cx0..cx1) grid.getOrPut(key(cx, cy)) { IntList(4) }.add(s)
            }
        }
        // Inserted vertices per segment: (t along the segment, vertex).
        val inserts = HashMap<Int, MutableList<Pair<Double, Int>>>()
        var existing = 0
        for ((k, list) in grid) {
            val cx = k shr 32
            val cy = (k and 0xFFFFFFFFL).toInt().toLong()
            for (i in 0 until list.size) {
                val s1 = list[i]
                val l1 = lines[segLine[s1]]
                val a = l1[segK[s1]]; val b = l1[segK[s1] + 1]
                val ax = verts.x[a]; val ay = verts.y[a]; val bx = verts.x[b]; val by = verts.y[b]
                for (j in i + 1 until list.size) {
                    val s2 = list[j]
                    val l2 = lines[segLine[s2]]
                    val c = l2[segK[s2]]; val d = l2[segK[s2] + 1]
                    if (a == c || a == d || b == c || b == d) continue
                    if (!mayJoin(attrs[segLine[s1]].cls, attrs[segLine[s2]].cls)) continue
                    val cxx = verts.x[c]; val cyy = verts.y[c]; val dx = verts.x[d]; val dy = verts.y[d]
                    val rx = bx - ax; val ry = by - ay
                    val sx = dx - cxx; val sy = dy - cyy
                    val denom = rx * sy - ry * sx
                    val len1 = sqrt(rx * rx + ry * ry)
                    val len2 = sqrt(sx * sx + sy * sy)
                    if (len1 == 0.0 || len2 == 0.0) continue
                    if (abs(denom) < 1e-9 * len1 * len2) continue // parallel
                    val qx = cxx - ax; val qy = cyy - ay
                    val t = (qx * sy - qy * sx) / denom
                    val u = (qx * ry - qy * rx) / denom
                    val e1 = tol / len1
                    val e2 = tol / len2
                    if (t < -e1 || t > 1 + e1 || u < -e2 || u > 1 + e2) continue
                    val px = ax + t * rx
                    val py = ay + t * ry
                    if (floor(px / cell).toLong() != cx || floor(py / cell).toLong() != cy) continue
                    val before = verts.x.size
                    val v = verts.id(px, py)
                    if (v < before) existing++
                    if (v != a && v != b) inserts.getOrPut(s1) { ArrayList(1) } += t.coerceIn(0.0, 1.0) to v
                    if (v != c && v != d) inserts.getOrPut(s2) { ArrayList(1) } += u.coerceIn(0.0, 1.0) to v
                }
            }
        }
        crossingsOnExisting = existing
        if (inserts.isEmpty()) return lines
        // Rebuild the lines with the inserted vertices in order along each segment.
        val bySeg = HashMap<Long, List<Pair<Double, Int>>>()
        for ((s, list) in inserts) bySeg[(segLine[s].toLong() shl 32) or segK[s].toLong()] = list.sortedBy { it.first }
        return lines.mapIndexed { li, l ->
            if (attrs[li].brunnel) return@mapIndexed l
            val out = IntList(l.size + 2)
            for (k in l.indices) {
                if (out.size == 0 || out[out.size - 1] != l[k]) out.add(l[k])
                if (k == l.size - 1) break
                bySeg[(li.toLong() shl 32) or k.toLong()]?.forEach { (_, v) -> if (out[out.size - 1] != v) out.add(v) }
            }
            out.toArray()
        }
    }

    companion object {
        /** A tile's key in the open flag's set of tiles present (x high, y low). T456: public for the partitioned build and `route --partitioned`. */
        fun tileKey(x: Int, y: Int): Long = (x.toLong() shl 32) or (y.toLong() and 0xFFFFFFFFL)

        /** T73: the first outdoors profile version whose packs carry one-ways, motor access and speed limits. */
        const val DRIVE_PROFILE_VERSION = 2

        /**
         * T73: whether a vector archive with [metadata] carries what drive mode needs: the outdoors profile
         * from [DRIVE_PROFILE_VERSION] (`dystopo:profile_version`, else `version`), or the OpenMapTiles schema
         * (`oneway` on roads and `access=no`; no speed limits, so class speeds).
         */
        fun driveCapable(metadata: Map<String, Any?>): Boolean = when (PackPrecedence.vectorProfile(metadata)) {
            VectorProfile.OPENMAPTILES -> true
            VectorProfile.OUTDOORS -> {
                val v = (metadata["dystopo:profile_version"] ?: metadata["version"])?.toString()?.trim()
                (v?.substringBefore('.')?.toIntOrNull() ?: 0) >= DRIVE_PROFILE_VERSION
            }
            VectorProfile.UNKNOWN -> false
        }

        /** T73: trunks and motorways join only other roads where they cross without a shared vertex. */
        private fun mayJoin(a: WayClass, b: WayClass): Boolean {
            val ha = a == WayClass.TRUNK || a == WayClass.MOTORWAY
            val hb = b == WayClass.TRUNK || b == WayClass.MOTORWAY
            return (!ha && !hb) || (a.code >= WayClass.SERVICE.code && b.code >= WayClass.SERVICE.code)
        }

        /**
         * T73: the drive flags of one edge drawn twice ([existing] kept, [dup] the other copy, [sameDirection]
         * when it runs the same way): it may be driven wherever either copy may.
         */
        internal fun mergeDriveFlags(existing: Int, dup: Int, sameDirection: Boolean): Int {
            fun dirs(f: Int, same: Boolean): Int { // bit 1: forward allowed, bit 2: backward allowed
                val fwd = f and WayAttrs.ONEWAY_REVERSE == 0
                val back = f and WayAttrs.ONEWAY == 0
                val x = if (same) fwd else back
                val y = if (same) back else fwd
                return (if (x) 1 else 0) or (if (y) 2 else 0)
            }
            val d = dirs(existing, true) or dirs(dup, sameDirection)
            var out = existing and WayAttrs.DRIVE_FLAGS.inv()
            if (d == 1) out = out or WayAttrs.ONEWAY
            if (d == 2) out = out or WayAttrs.ONEWAY_REVERSE
            val motor = minOf(motorRank(existing), motorRank(dup))
            if (motor == 1) out = out or WayAttrs.MOTOR_DESTINATION
            if (motor == 2) out = out or WayAttrs.MOTOR_NO
            return out
        }

        private fun motorRank(f: Int) = if (f and WayAttrs.MOTOR_NO != 0) 2 else if (f and WayAttrs.MOTOR_DESTINATION != 0) 1 else 0

        // ---- T433: the coarse mode (ADR 0073 layer B) ----

        /** The zoom layer B reads: the public source's z7 carries motorway, trunk and primary (z6 misses I-82; ADR 0073). */
        const val COARSE_ZOOM = 7

        /** The coarse mode's snap and crossing tolerance, in tile units (4096 per tile) of the read zoom (about 104 m at 47 N on z7). */
        const val COARSE_SNAP_UNITS = 2.0

        /** The coarse mode's floor on the crossing grid's cell, in tile units (without it a z6 build ran out of a 2 GB heap; T412). */
        const val COARSE_CELL_FLOOR_UNITS = 16.0

        /** The interchange heal's reach in metres (T412: 2 km joined more ends and changed no drive). */
        const val COARSE_HEAL_M = 1000.0

        /** The interchange heal's cone: the joined point lies within this many degrees of the dangling end's heading. */
        const val COARSE_HEAL_MAX_DEG = 60.0

        /**
         * T433: what the coarse mode reads of a line, or null for one it leaves out: motorway, trunk and primary only, with
         * the one-way flags and the speed limit cleared (layer B is undirected and timed by class speeds; ADR 0073).
         */
        fun coarseAttrs(a: WayAttrs): WayAttrs? =
            if (a.cls.code < WayClass.PRIMARY.code) null
            else a.copy(flags = a.flags and (WayAttrs.ONEWAY or WayAttrs.ONEWAY_REVERSE).inv(), maxspeedKmh = 0)

        private fun readAttrs(props: Map<String, io.github.jasondorjeshort.dystopo.mvt.Value>, openMapTiles: Boolean, coarse: Boolean): WayAttrs? {
            val a = WayAttrs.of(props, openMapTiles) ?: return null
            return if (coarse) coarseAttrs(a) else a
        }

        /**
         * The coarse estimate's fixed part. ADR 0073 proposed `48 MiB + 250 B x vertices, x1.2`; T433 fitted it against the
         * smallest heap a coarse build passes (the builder alone, tiles read from disk as they are needed): on an API 35
         * emulator under ART the contiguous US at z7 (287 tiles, 609,381 input vertices) passes in 112 MiB and fails in 108;
         * on the desktop JVM, less the tiles it holds, 24,506 vertices 8.8 MB, 68,177 15.8 MB, 240,688 61.0 MB, 598,975
         * 149.2 MB (3 MB + 244 B a vertex). The per-vertex 250 B covers both; the fixed part is 8 MiB, not 48 (the estimate
         * for the US, 193 MB, is 1.65 times ART's peak and 1.3 times the desktop's; with 48 MiB it would be 2.1 times ART's).
         */
        const val COARSE_ESTIMATE_BASE_BYTES = 8L shl 20

        /** The coarse estimate's part per input vertex ([measureTiles] with `coarse = true`; see [COARSE_ESTIMATE_BASE_BYTES]). */
        const val COARSE_ESTIMATE_BYTES_PER_VERTEX = 250L

        /** What [coarseEstimatePeakBytes] adds on top of [coarseFittedPeakBytes]. */
        const val COARSE_ESTIMATE_MARGIN = 1.2

        /** T433: the peak heap a coarse build of [vertices] input vertices takes, fitted. Pure. */
        fun coarseFittedPeakBytes(vertices: Long): Long = COARSE_ESTIMATE_BASE_BYTES + COARSE_ESTIMATE_BYTES_PER_VERTEX * vertices

        /** T433: [coarseFittedPeakBytes] with [COARSE_ESTIMATE_MARGIN]: what layer B's heap guard compares with the heap free now. Pure. */
        fun coarseEstimatePeakBytes(vertices: Long): Long = (coarseFittedPeakBytes(vertices) * COARSE_ESTIMATE_MARGIN).toLong()

        const val LAYER = "transportation"
        private val LAYERS = setOf(LAYER)
        /** Tile width in the snapping frame. */
        const val UNITS = 4096
        const val MAX_ZOOM = 14
        /** Vertices closer than this are one (line pieces across tile borders, shared OSM nodes). */
        const val SNAP_M = 1.0

        /**
         * T524: how far apart a line's two ends cut at a tile border may lie and still join ([joinAtBorders]). Chosen from the
         * `borderEnds` bands of `route area` ([BORDER_BANDS_M]): on `rainier-park` and `mont-blanc`, and on `sea-tac` and boxes
         * round Spokane, Portland and Yakima, no cut end had an end of its road across the border within 5 m; the cut pairs
         * of the owner's report lay 1.0 to 1.2 m apart; the one pair at 5 to 10 m (Yakima, 5.3 m) was two different service
         * ways each ending just past the border, which must not join. 3 m sits between the two.
         */
        const val BORDER_JOIN_M = 3.0

        /** T524: the bands of `borderEnds` (metres): each end's nearest end across the border, of its road and of any. */
        internal val BORDER_BANDS_M = doubleArrayOf(1.0, 2.0, 5.0, 10.0, 25.0)

        /** T524: unjoined border ends listed in `borderEnds`. */
        private const val BORDER_SAMPLES = 10

        /** T524: no tile border ([Accumulator.cutStart]). */
        internal const val NO_CUT = -1

        /**
         * T524: a tile border in the snapping frame and which side of it a piece lies: the line x = [c] (or y = [c] when
         * [horizontal]), [c] a multiple of [UNITS], and [side] 1 for the square east (south) of it, 0 west (north).
         */
        internal fun borderCode(c: Double, horizontal: Boolean, side: Int): Int =
            ((floor(c / UNITS + 0.5).toInt() * 2 + if (horizontal) 1 else 0) * 2) + side
        /** Elevation sample spacing along an edge for ascent and descent. */
        const val SAMPLE_M = 25.0
        /** Grid cell for the crossing search. */
        private const val CROSSING_CELL_M = 60.0
        /** Elevation samples are taken in the row-major order of this zoom's tiles. */
        private const val SORT_ZOOM = 13
        private const val E6 = 1e6

        /** Identifies the vector archive's content: the graph is rebuilt when this changes. */
        fun fingerprint(h: PmtilesHeader): String =
            "v1:${h.tileDataLength}:${h.addressedTiles}:${h.tileContents}:${h.rootDirectoryOffset}:${h.metadataLength}:${h.minZoom}-${h.maxZoom}"

        // ---- T149: the heap a build takes, estimated before it starts ----

        /** Tiles read for the estimate: an even spread over the archive's tile order (a Hilbert curve, so over its area too). */
        const val ESTIMATE_SAMPLE_TILES = 256

        /**
         * The fitted peak's fixed part: the reader, the DEM cache and the builder's own tables. T149 measured the heap's
         * growth through a build (used bytes, garbage included, from the build's start to its peak) on an API 35
         * emulator with a 576 MB heap: the Rainier outdoors pack (57,826 vertices by [measure]) 65.1 MB, a 1 x 0.7
         * degree box around Rainier from the Washington extract (346,512) 143.2 MB; the Washington 3 degree box
         * (7,910,526) does not fit that heap and needed a JVM heap of 2 to 2.25 GB (`GraphBuildEstimateTest`).
         */
        const val ESTIMATE_BASE_BYTES = 48L shl 20

        /** The fitted peak's part per routable input vertex (T149's measurement; see [ESTIMATE_BASE_BYTES]). */
        const val ESTIMATE_BYTES_PER_VERTEX = 300L

        /** What [estimatePeakBytes] adds on top of the fitted peak (the research's "about 1.5x"; T149). */
        const val ESTIMATE_MARGIN = 1.5

        /** The peak heap a build of [vertices] routable input vertices took in T149's measurement, fitted. Pure. */
        fun fittedPeakBytes(vertices: Long): Long = ESTIMATE_BASE_BYTES + ESTIMATE_BYTES_PER_VERTEX * vertices

        /** [fittedPeakBytes] with [ESTIMATE_MARGIN]: what a heap guard compares with the heap free now. Pure. */
        fun estimatePeakBytes(vertices: Long): Long = (fittedPeakBytes(vertices) * ESTIMATE_MARGIN).toLong()

        /**
         * T149: the size of a build of [reader] (the archive of [archiveBytes]) without building: the tiles at the read
         * zoom are counted from the directory, and the routable vertices of up to [sample] of them, spread evenly over
         * the tile order, are decoded and scaled to all. Reads [sample] tiles at most; holds no per-tile list.
         */
        fun measure(reader: PmtilesReader, archiveBytes: Long, sample: Int = ESTIMATE_SAMPLE_TILES): GraphBuildSize {
            val h = reader.header
            val z = min(h.maxZoom, MAX_ZOOM)
            val start = TileIds.zoomStart(z)
            val end = TileIds.zoomStart(z + 1)
            fun forEachTile(each: (Long) -> Boolean) {
                for (e in reader.tileEntries()) {
                    if (e.tileId >= end) break
                    if (e.tileId + e.runLength <= start) continue
                    for (k in 0 until e.runLength) {
                        val id = e.tileId + k
                        if (id in start until end && !each(id)) return
                    }
                }
            }
            var tiles = 0
            forEachTile { tiles++; true }
            val n = min(tiles, sample.coerceAtLeast(1))
            val openMapTiles = PackPrecedence.vectorProfile(runCatching { reader.metadata() }.getOrDefault(emptyMap())) == VectorProfile.OPENMAPTILES
            var picked = 0
            var index = 0
            var sampled = 0L
            if (n > 0) forEachTile { id ->
                // The picked-th of n sits at index picked * tiles / n.
                if (index.toLong() == picked.toLong() * tiles / n) {
                    sampled += routableVertices(reader, id, openMapTiles)
                    picked++
                }
                index++
                picked < n
            }
            val vertices = if (picked == 0) 0L else sampled * tiles / picked
            return GraphBuildSize(z, tiles, archiveBytes, picked, sampled, vertices)
        }

        /**
         * T432: [measure] for tiles held elsewhere (an area kept as tiles): [ids] at zoom [z], up to [sample] of them read through
         * [read], spread evenly over the list, and their routable vertices scaled to all. No archive: `archiveBytes` is 0.
         * T433: [coarse] counts what the coarse mode reads, and the result's estimate is [coarseEstimatePeakBytes].
         */
        fun measureTiles(
            z: Int, ids: List<Long>, sample: Int = ESTIMATE_SAMPLE_TILES, openMapTiles: Boolean = true, coarse: Boolean = false,
            read: (Int, Int, Int) -> ByteArray?,
        ): GraphBuildSize {
            val tiles = ids.size
            val n = min(tiles, sample.coerceAtLeast(1))
            var sampled = 0L
            for (k in 0 until n) {
                val t = TileIds.toZxy(ids[(k.toLong() * tiles / n).toInt()])
                sampled += routableVertices(runCatching { read(t.z, t.x, t.y) }.getOrNull(), openMapTiles, coarse)
            }
            return GraphBuildSize(z, tiles, 0L, n, sampled, if (n == 0) 0L else sampled * tiles / n, coarse)
        }

        /** T432: the routable vertices of one tile's bytes ([bytes] null or undecodable: 0), as [build] reads them ([coarse]: T433's classes). */
        fun routableVertices(bytes: ByteArray?, openMapTiles: Boolean, coarse: Boolean = false): Long {
            if (bytes == null) return 0
            return try {
                var n = 0L
                for (layer in MvtDecoder.decode(LayerFilter.filter(bytes, LAYERS)).layers) {
                    if (layer.name != LAYER) continue
                    for (f in layer.features) {
                        val g = f.geometry as? Geometry.Lines ?: continue
                        if (readAttrs(f.properties, openMapTiles, coarse) == null) continue
                        for (line in g.lines) n += line.size
                    }
                }
                n
            } catch (e: IllegalArgumentException) {
                0
            }
        }

        /** The vertices of tile [id]'s routable lines, as [build] reads them (0 for a tile that does not decode). */
        private fun routableVertices(reader: PmtilesReader, id: Long, openMapTiles: Boolean): Long {
            val t = TileIds.toZxy(id)
            return routableVertices(try { reader.tile(t.z, t.x, t.y) } catch (e: IllegalArgumentException) { null }, openMapTiles)
        }

        /** Tile ids present at zoom [z] (run-length entries expanded), in id order. */
        fun tileIdsAt(reader: PmtilesReader, z: Int): List<Long> {
            val start = TileIds.zoomStart(z)
            val end = TileIds.zoomStart(z + 1)
            val out = ArrayList<Long>()
            for (e in reader.tileEntries()) {
                if (e.tileId >= end) break
                if (e.tileId + e.runLength <= start) continue
                for (k in 0 until e.runLength) {
                    val id = e.tileId + k
                    if (id in start until end) out += id
                }
            }
            return out
        }

        internal fun mercY(lat: Double): Double {
            val r = lat.coerceIn(-85.051129, 85.051129) * PI / 180
            return (1 - ln(tan(r) + 1 / cos(r)) / PI) / 2
        }

        internal fun unmercY(y: Double): Double {
            val v = PI * (1 - 2 * y)
            return atan((exp(v) - exp(-v)) / 2) * 180 / PI
        }
    }
}

