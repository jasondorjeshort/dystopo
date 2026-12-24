package io.github.jasondorjeshort.dystopo.routing

import io.github.jasondorjeshort.dystopo.geo.TileId
import io.github.jasondorjeshort.dystopo.geo.WebMercator
import io.github.jasondorjeshort.dystopo.gpx.TrackStats
import io.github.jasondorjeshort.dystopo.pmtiles.ByteReader
import io.github.jasondorjeshort.dystopo.pmtiles.ByteSink
import io.github.jasondorjeshort.dystopo.pmtiles.ByteWriter
import io.github.jasondorjeshort.dystopo.pmtiles.TileIds
import io.github.jasondorjeshort.dystopo.tiles.DemPyramid
import io.github.jasondorjeshort.dystopo.tiles.ImageDecoder
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * T456 (ADR 0049's C; proposal 0081 as adopted in ADR 0073 and ADR 0079's amendments of 2026-12-05): the routing graph built one
 * z11 partition ([ZOOM], the graph tile, [GraphTiler.ZOOM]) at a time. The graph file is the one pass's format: every piece
 * is written by [GraphTileFile] as before.
 *
 * Two entry points.
 *
 * - **One build over a tile source** ([build]): a pack's tiles or an area's, as [RoutingGraphBuilder.build] reads them in one
 *   pass, built partition by partition in the order of their tiles' ids. Tile ids follow a Hilbert curve, whose order keeps
 *   each z11 tile's z14 tiles together, so the partitions taken in that order read the lines in exactly the one pass's order.
 *   A **border table** holds each built partition's vertices within two snap tolerances of its edge; a later neighbour puts
 *   them into its snap first, so a line's end at the border lands on the vertex the neighbour already has (the one pass's
 *   own snap), and the twins across the border sit at the same microdegrees. T524: the band reaches the border join's width
 *   too and carries, per vertex, its uses and whether it is a line's end cut at the border still unjoined (with its class and
 *   name), so the neighbour's border join pairs its own cut ends with them as the one pass does. The component labels are first the
 *   partition's own; the table records which of them meet a neighbour's at a border vertex, and at the end one union over
 *   every partition's components gives the one pass's labels and open flags, numbered as it numbers them. Each partition's
 *   body is staged ([GraphStaging]: a record per partition, the cursor being the number of records) as soon as it is
 *   built, so a refused or interrupted build resumes after the last whole record; when every partition is staged the
 *   file is written body by body (each relabelled) after its header. On the inputs measured the file is byte for byte
 *   the one pass's ([Result.json] says so when the caller compares); what can differ is listed in [PartReport]: a
 *   junction the one pass makes between a line within a snap of the border and the neighbour's line (`interiorJoins`),
 *   an edge lying exactly on the partition's east or south edge, which the tiler files in the neighbour (`spilledEdges`), and
 *   T596: an edge whose end lies on the neighbour's vertex a little across the border, which the one pass cuts at the border and
 *   a partition keeps whole ([own]); the same way, one node fewer.
 * - **One partition from its own tiles alone** ([partition]; proposal 0081's B, the phone's partition store in T457): no
 *   seed, its own middle latitude, its own tiles as the open flag's set, so its bytes depend on its tiles, the elevation and
 *   the build time only, and two partitions built apart, in either order, give the same files. Each file is its own
 *   [GraphSource], so the router joins two of them by the tolerant twin ([GraphPiece.twin], within [GraphPieces.JOIN_M]);
 *   [twinStats] measures those joins. [cutPiece] is rule (iii)'s z13 piece: the z13 tiles' lines cut to the z14 squares no
 *   held z14 tile covers, in the z14 frame, so its header's zoom is 14 (the zoom whose borders the reader treats as joins,
 *   [GraphTileCache.get]) and no byte of the format changes; its fingerprint says it was read from z13.
 *   T577 (ADR 0089 item 11): a routing piece is a [partition] of one map block, its fingerprint the [PieceKey] of the tiles
 *   given, its heights [ownHeights] (an elevation of its own tiles only, so nothing outside the key reaches the bytes) and
 *   `demFingerprint` empty, since the key has the heights. The build's border join (T524) sees one side of a z11 border only,
 *   so there the router makes it at load ([GraphPiece.cutTwin], the same width and rule); [TwinStats.lost] counts the ends
 *   within that width it leaves apart.
 */
class PartitionedGraphBuild(
    private val elevation: ElevationSampler? = null,
    private val demFingerprint: String = "",
    private val clock: () -> Long = { 0L },
    /** Wraps each partition's build (the devtool samples the heap through it); its figures go into that partition's report. */
    private val around: (() -> Unit) -> Map<String, Any?> = { it(); emptyMap() },
) {
    /** A z11 partition: its position and its tiles (ids at the read zoom, ascending). */
    class Partition(val x: Int, val y: Int, val ids: List<Long>)

    /** One build's input: the tiles [ids] at zoom [z] read through [read], as [RoutingGraphBuilder.build] takes them. */
    class Input(
        val z: Int, val ids: List<Long>, val midLat: Double, val source: GraphSource, val openMapTiles: Boolean = true,
        val read: (Int, Int, Int) -> ByteArray?,
    )

    /** One partition's figures. */
    class PartReport(
        val index: Int, val x: Int, val y: Int, val tiles: Int, val inputVertices: Int, val nodes: Int, val edges: Int,
        val bodyBytes: Int,
        /** [RoutingGraph.approxBytes] with its adjacency and nearest-edge grid derived, as [GraphTileCache] counts a loaded piece. */
        val approxBytes: Long,
        val buildMs: Long,
        /** Seeded border vertices this partition's lines used as nodes: the exact twins with the partitions built before it. */
        val joins: Int,
        /** Seeded vertices this partition made a node of where the neighbour has no node (the one pass would split there). */
        val interiorJoins: Int,
        /** Edges running along the partition's edge that belong to the neighbour's tile; left to that tile's own copy ([own]). */
        val spilledEdges: Int,
        val extra: Map<String, Any?> = emptyMap(),
    ) {
        fun json(): Map<String, Any?> = linkedMapOf(
            "index" to index, "x" to x, "y" to y, "tiles" to tiles, "inputVertices" to inputVertices, "nodes" to nodes, "edges" to edges,
            "bodyBytes" to bodyBytes, "approxBytes" to approxBytes, "buildMs" to buildMs, "joins" to joins, "interiorJoins" to interiorJoins,
            "spilledEdges" to spilledEdges,
        ) + extra
    }

    /** What [build] did: [complete] when the file was written. */
    class Result(
        val complete: Boolean, val partitions: Int, val resumedFrom: Int, val builtThisRun: Int, val onePassOrder: Boolean,
        val fileBytes: Long?, val tiles: Int?, val nodes: Long, val edges: Long, val footComponents: Int?, val driveComponents: Int?,
        val reports: List<PartReport>,
    ) {
        fun json(): Map<String, Any?> = linkedMapOf(
            "complete" to complete, "partitions" to partitions, "resumedFrom" to resumedFrom, "builtThisRun" to builtThisRun,
            "onePassOrder" to onePassOrder, "fileBytes" to fileBytes, "graphTiles" to tiles, "nodes" to nodes, "edges" to edges,
            "footComponents" to footComponents, "driveComponents" to driveComponents,
            "joins" to reports.sumOf { it.joins }, "interiorJoins" to reports.sumOf { it.interiorJoins }, "spilledEdges" to reports.sumOf { it.spilledEdges },
        )
    }

    /** One piece built alone ([partition], [cutPiece]): its graph tile (null when it has no edge) and its graph file. */
    class Piece(val x: Int, val y: Int, val tile: GraphTile?, val file: ByteArray, val stats: GraphBuildStats?, val spilledEdges: Int, val buildMs: Long)

    // ---- one build over a tile source ----

    /**
     * Builds [input] partition by partition into [staging] (resuming after its last whole record when it holds this build's),
     * then, when every partition is staged, writes the graph file to [sink]. Stops after [stopAfter] partitions built in this
     * call (a test's interruption) with [Result.complete] false. [onPartition] hears each partition's report as it is staged;
     * T472: [onStart] hears each partition (its index and itself) before it is built (the phone admits it there, or stops).
     */
    fun build(
        input: Input, staging: GraphStaging, sink: ByteSink, stopAfter: Int = Int.MAX_VALUE, onPartition: (PartReport) -> Unit = {},
        onStart: (Int, Partition) -> Unit = { _, _ -> },
    ): Result {
        require(input.z in ZOOM..RoutingGraphBuilder.MAX_ZOOM) { "partitions need tiles at z$ZOOM to z${RoutingGraphBuilder.MAX_ZOOM}" }
        val parts = partitions(input.z, input.ids)
        val onePass = onePassOrder(input.z, input.ids)
        val key = buildKey(input, parts.size)
        if (staging.size > 0 && !staging.record(0).contentEquals(key)) staging.clear()
        if (staging.size == 0) staging.append(key)
        val present = HashSet<Long>(input.ids.size * 2)
        for (id in input.ids) { val t = TileIds.toZxy(id); present += RoutingGraphBuilder.tileKey(t.x, t.y) }
        val index = HashMap<Long, Int>()
        parts.forEachIndexed { i, p -> index[pkey(p.x, p.y)] = i }
        // The border table and the component records of the partitions already staged (a resume reads them back).
        val records = ArrayList<StagedPart>(parts.size)
        val resumed = staging.size - 1
        for (r in 1 until staging.size) records += StagedPart.read(staging.record(r), withBody = false)
        require(records.withIndex().all { (i, r) -> r.index == i && parts[i].x == r.x && parts[i].y == r.y }) { "staging does not match this build's partitions" }
        val reports = ArrayList<PartReport>()
        var built = 0
        val shift = input.z - ZOOM
        for (i in records.size until parts.size) {
            if (built >= stopAfter) return Result(false, parts.size, resumed, built, onePass, null, null, 0, 0, null, null, reports)
            val p = parts[i]
            onStart(i, p)
            // The seed: the band vertices of the neighbours already built, in their build order (the one pass's vertex order).
            val x0 = (p.x.toLong() shl shift) * RoutingGraphBuilder.UNITS.toDouble()
            val y0 = (p.y.toLong() shl shift) * RoutingGraphBuilder.UNITS.toDouble()
            val side = (1L shl shift) * RoutingGraphBuilder.UNITS.toDouble()
            val near = ArrayList<StagedPart>(8)
            for (dy in -1..1) for (dx in -1..1) {
                if (dx == 0 && dy == 0) continue
                val j = index[pkey(p.x + dx, p.y + dy)] ?: continue
                if (j < records.size) near += records[j]
            }
            near.sortBy { it.index }
            val sx = DoubleList(); val sy = DoubleList(); val sl = ArrayList<Byte>()
            val su = ArrayList<Byte>(); val sc = IntList(); val scls = ArrayList<Byte>(); val sn = ArrayList<String?>()
            val from = IntList(); val fromFoot = IntList(); val fromDrive = IntList()
            for (r in near) for (k in 0 until r.bandX.size) {
                val bx = r.bandX[k]; val by = r.bandY[k]
                val reach = max(3 * r.tol, r.band + r.tol)
                if (bx < x0 - reach || bx > x0 + side + reach || by < y0 - reach || by > y0 + side + reach) continue
                sx.add(bx); sy.add(by); sl += r.bandLevel[k]
                su += r.bandUse[k]; sc.add(r.bandCut[k]); scls += r.bandCls[k]; sn += r.bandName[k]
                from.add(r.index); fromFoot.add(r.bandFoot[k]); fromDrive.add(r.bandDrive[k])
            }
            var staged: StagedPart? = null
            var report: PartReport? = null
            val extra = around {
                val t0 = clock()
                val builder = RoutingGraphBuilder(elevation, demFingerprint).withClock(clock)
                val graph = builder.buildPiece(
                    input.z, p.ids, input.midLat, input.source, input.openMapTiles, present,
                    RoutingGraphBuilder.Seed(sx.toArray(), sy.toArray(), sl.toByteArray(), su.toByteArray(), sc.toArray(), scls.toByteArray(), sn.toTypedArray()),
                    read = input.read,
                )
                val asm = builder.assembly!!
                val (tile, spilled) = own(graph, p.x, p.y)
                val local = tile?.graph?.let { canonical(it) }
                val nodeAt = HashMap<Long, Int>()
                if (local != null) for (n in 0 until local.nodeCount) nodeAt.getOrPut(nodeKey(local.nodeLon[n], local.nodeLat[n], local.nodeLevel[n].toInt())) { n }
                fun localNode(v: Int): Int {
                    val n = asm.nodeOf[v]
                    if (n < 0 || local == null) return -1
                    return nodeAt[nodeKey(graph.nodeLon[n], graph.nodeLat[n], graph.nodeLevel[n].toInt())] ?: -1
                }
                // The joins with the partitions built before: a seeded vertex this partition made a node of.
                val pairs = IntList()
                var joins = 0
                var interior = 0
                for (s in 0 until asm.seeded) {
                    val ln = localNode(s)
                    if (ln < 0) continue
                    joins++
                    if (fromFoot[s] < 0) { interior++; continue }
                    pairs.add(from[s]); pairs.add(fromFoot[s]); pairs.add(fromDrive[s]); pairs.add(local!!.footComponent!![ln]); pairs.add(local.driveComponent!![ln])
                }
                // This partition's band: its own vertices of the snap within two tolerances of its edge, or (T524) within the
                // border join's width, with what the neighbours' border join needs of each.
                val bx = DoubleList(); val by = DoubleList(); val bl = ArrayList<Byte>(); val bf = IntList(); val bd = IntList()
                val bu = ArrayList<Byte>(); val bc = IntList(); val bcls = ArrayList<Byte>(); val bn = ArrayList<String?>()
                val band = max(2 * asm.tol, asm.joinWidth)
                for (v in asm.seeded until asm.snapVertices) {
                    val vx = asm.x[v]; val vy = asm.y[v]
                    if (vx - x0 > band && x0 + side - vx > band && vy - y0 > band && y0 + side - vy > band) continue
                    bx.add(vx); by.add(vy); bl += asm.level[v]
                    bu += asm.use[v]; bc.add(asm.cut[v]); bcls += asm.cls[v]; bn += asm.name[v]
                    val ln = localNode(v)
                    bf.add(if (ln < 0) -1 else local!!.footComponent!![ln]); bd.add(if (ln < 0) -1 else local!!.driveComponent!![ln])
                }
                val body = local?.let { GraphTileFile.body(it) } ?: ByteArray(0)
                val sp = StagedPart(
                    i, p.x, p.y, local?.nodeCount ?: 0, local?.edgeCount ?: 0, asm.tol, band,
                    comps(local?.footComponent), comps(local?.driveComponent), opens(local?.footComponent), opens(local?.driveComponent),
                    bx.toArray(), by.toArray(), bl.toByteArray(), bf.toArray(), bd.toArray(),
                    bu.toByteArray(), bc.toArray(), bcls.toByteArray(), bn.toTypedArray(), pairs.toArray(), body,
                )
                staging.append(sp.write())
                staged = sp.withoutBody()
                local?.let { g -> g.adjStart; g.nearest(0.0, 0.0, 1.0) }
                report = PartReport(
                    i, p.x, p.y, p.ids.size, builder.stats?.inputVertices ?: 0, local?.nodeCount ?: 0, local?.edgeCount ?: 0, body.size,
                    local?.approxBytes() ?: 0L, clock() - t0, joins, interior, spilled,
                )
            }
            records += staged!!
            val rep = report!!.let { r -> PartReport(r.index, r.x, r.y, r.tiles, r.inputVertices, r.nodes, r.edges, r.bodyBytes, r.approxBytes, r.buildMs, r.joins, r.interiorJoins, r.spilledEdges, extra) }
            reports += rep
            onPartition(rep)
            built++
        }
        // Every partition staged: one union over the components, then the file, body by body.
        val labels = GlobalLabels(records)
        val order = records.filter { it.edges > 0 }.sortedWith(compareBy({ it.y }, { it.x }))
        fun relabelled(r: StagedPart): ByteArray {
            val body = StagedPart.read(staging.record(r.index + 1), withBody = true).body
            val g = RoutingGraph.readBody(ByteReader(body.copyOfRange(0, body.size - 4)), input.source)
            return GraphTileFile.body(withLabels(g, labels.foot(r, g.footComponent!!), labels.drive(r, g.driveComponent!!)))
        }
        val entries = order.map { r -> GraphTileFile.DirectoryEntry(r.x, r.y, relabelled(r).size, r.nodes, r.edges) }
        val header = GraphTileFile.header(input.source, ZOOM, entries)
        sink.write(header)
        var total = header.size.toLong()
        for (r in order) { val b = relabelled(r); sink.write(b); total += b.size }
        return Result(
            true, parts.size, resumed, built, onePass, total, order.size, records.sumOf { it.nodes.toLong() }, records.sumOf { it.edges.toLong() },
            labels.footCount, labels.driveCount, reports,
        )
    }

    // ---- one partition from its own tiles ----

    /**
     * Proposal 0081's B: the partition ([px], [py]) at [ZOOM] from its own tiles [ids] (at zoom [z]) alone, written as a [GraphTileFile.VERSION]
     * file with one tile entry, or none when no routable line lies in it. Its source is ([fileName], [fingerprint]).
     * T578a: with [openMapTiles], the tiles [outdoors] are of the outdoors schema all the same.
     */
    fun partition(
        z: Int, px: Int, py: Int, ids: List<Long>, fileName: String, fingerprint: String, builtAtMs: Long = 0L, openMapTiles: Boolean = true,
        drive: Boolean = true, outdoors: Set<Long> = emptySet(), read: (Int, Int, Int) -> ByteArray?,
    ): Piece {
        require(z in ZOOM..RoutingGraphBuilder.MAX_ZOOM) { "partitions need tiles at z$ZOOM to z${RoutingGraphBuilder.MAX_ZOOM}" }
        val shift = z - ZOOM
        val own = ids.filter { val t = TileIds.toZxy(it); t.z == z && t.x shr shift == px && t.y shr shift == py }.sorted()
        require(own.size == ids.size) { "a tile outside partition $px/$py" }
        val present = own.mapTo(HashSet()) { val t = TileIds.toZxy(it); RoutingGraphBuilder.tileKey(t.x, t.y) }
        return piece(z, px, py, own, present, null, GraphSource(fileName, fingerprint, demFingerprint, z, builtAtMs, drive), openMapTiles, outdoors, read)
    }

    /**
     * Rule (iii)'s z13 piece of partition ([px], [py]): the lines of its z13 tiles [ids13] cut to the z14 squares that no tile of
     * [heldZ14] (tile ids at z14) covers, built in the z14 frame (snap and borders of z14), so the reader joins it to the z14 piece
     * at the seam like any two files (the tolerant twin). Its header's zoom is 14; [fingerprint] should say it was read from z13.
     */
    fun cutPiece(
        px: Int, py: Int, ids13: List<Long>, heldZ14: Set<Long>, fileName: String, fingerprint: String, builtAtMs: Long = 0L,
        openMapTiles: Boolean = true, drive: Boolean = true, read: (Int, Int, Int) -> ByteArray?,
    ): Piece {
        val held = heldZ14.mapTo(HashSet()) { val t = TileIds.toZxy(it); require(t.z == CUT_FRAME) { "held tiles at z$CUT_FRAME only" }; RoutingGraphBuilder.tileKey(t.x, t.y) }
        val shift = CUT_FRAME - ZOOM
        val own = ids13.filter { val t = TileIds.toZxy(it); t.z == CUT_FRAME - 1 && (t.x shl 1) shr shift == px && (t.y shl 1) shr shift == py }.sorted()
        require(own.size == ids13.size) { "a z13 tile outside partition $px/$py" }
        fun cut(t: TileId): List<IntArray> {
            val out = ArrayList<IntArray>(4)
            for (j in 0..1) for (i in 0..1) {
                val cx = 2 * t.x + i; val cy = 2 * t.y + j
                if (RoutingGraphBuilder.tileKey(cx, cy) !in held) out += intArrayOf(cx, cy)
            }
            return out
        }
        val present = HashSet<Long>()
        for (id in own) for (sq in cut(TileIds.toZxy(id))) present += RoutingGraphBuilder.tileKey(sq[0], sq[1])
        return piece(CUT_FRAME, px, py, own, present, ::cut, GraphSource(fileName, fingerprint, demFingerprint, CUT_FRAME, builtAtMs, drive), openMapTiles, emptySet(), read)
    }

    private fun piece(
        frame: Int, px: Int, py: Int, ids: List<Long>, present: Set<Long>, squares: ((TileId) -> List<IntArray>)?, source: GraphSource,
        openMapTiles: Boolean, outdoors: Set<Long>, read: (Int, Int, Int) -> ByteArray?,
    ): Piece {
        val t0 = clock()
        val builder = RoutingGraphBuilder(elevation, demFingerprint).withClock(clock)
        val graph = builder.buildPiece(frame, ids, middleLat(py), source, openMapTiles, present, NO_SEED, squares, outdoors, read)
        val (tile, spilled) = own(graph, px, py)
        val t = tile?.let { GraphTile(ZOOM, px, py, canonical(it.graph)) }
        return Piece(px, py, t, GraphTileFile.encode(source, ZOOM, listOfNotNull(t)), builder.stats, spilled, clock() - t0)
    }

    companion object {
        /** The partition zoom: the graph tile ([GraphTiler.ZOOM]); a z14 `osm` cell is one such tile (ADR 0079's amendment). */
        const val ZOOM = GraphTiler.ZOOM

        /** The frame of rule (iii)'s cut piece: the z14 squares it is cut to. */
        const val CUT_FRAME = 14

        private val NO_SEED = RoutingGraphBuilder.Seed(DoubleArray(0), DoubleArray(0), ByteArray(0), ByteArray(0), IntArray(0), ByteArray(0), arrayOfNulls(0))

        /** The partitions of tiles [ids] at zoom [z], in the order of their first tile id (each partition's ids ascending). */
        fun partitions(z: Int, ids: Collection<Long>): List<Partition> {
            val shift = z - ZOOM
            require(shift >= 0) { "tiles above z$ZOOM" }
            val by = LinkedHashMap<Long, ArrayList<Long>>()
            for (id in ids.sorted()) { val t = TileIds.toZxy(id); by.getOrPut(pkey(t.x shr shift, t.y shr shift)) { ArrayList() } += id }
            return by.map { (k, v) -> Partition((k shr 32).toInt(), (k and 0xFFFFFFFFL).toInt(), v) }
        }

        /** Whether each partition's tiles are consecutive in id order (the Hilbert curve's promise), so [build] reads in the one pass's order. */
        fun onePassOrder(z: Int, ids: Collection<Long>): Boolean {
            val shift = z - ZOOM
            val seen = HashSet<Long>()
            var last = Long.MIN_VALUE
            for (id in ids.sorted()) {
                val t = TileIds.toZxy(id)
                val k = pkey(t.x shr shift, t.y shr shift)
                if (k != last) { if (!seen.add(k)) return false; last = k }
            }
            return true
        }

        /**
         * T577: the heights a piece of partition ([px], [py]) is built with: its own elevation tiles at [zoom] ([PieceKey.tiles];
         * z13, or less where elevation stops shallower) read through [read], Terrarium images of [tileSize] pixels a side. A point
         * nearer the partition's edge than half a pixel, a road's end cut there among them, takes the edge pixel's height: the
         * pixel beyond is a neighbour's and never read. [DemElevation] would have none there. NaN where a tile is not held.
         */
        fun ownHeights(px: Int, py: Int, zoom: Int, decoder: ImageDecoder, tileSize: Int = 256, read: (z: Int, x: Int, y: Int) -> ByteArray?): ElevationSampler {
            require(zoom in 0..PieceKey.MAX_HEIGHT_ZOOM) { "heights at z$zoom" }
            val own = PieceKey.tiles(px, py, zoom).toHashSet()
            val dem = DemElevation(DemPyramid(zoom, zoom, decoder, cacheTiles = own.size.coerceAtLeast(4), tileSize = tileSize) { z, x, y -> if (x to y in own) read(z, x, y) else null }, zoom)
            // Half a pixel in from the edge of the tiles, and a hair more, so the pixel beyond has no weight and is not asked for.
            val inset = (0.5 + 1e-6) / tileSize
            val x0 = own.minOf { it.first } + inset; val x1 = own.maxOf { it.first } + 1 - inset
            val y0 = own.minOf { it.second } + inset; val y1 = own.maxOf { it.second } + 1 - inset
            return ElevationSampler { lat, lon ->
                val x = WebMercator.lonToX(lon, zoom); val y = WebMercator.latToY(lat, zoom)
                if (x in x0..x1 && y in y0..y1) dem.elevation(lat, lon)
                else dem.elevation(WebMercator.yToLat(y.coerceIn(y0, y1), zoom), WebMercator.xToLon(x.coerceIn(x0, x1), zoom))
            }
        }

        /** The middle latitude of z11 row [py]: a partition built alone takes its snap's metres per unit there. */
        fun middleLat(py: Int): Double = WebMercator.yToLat(py + 0.5, ZOOM)

        private fun pkey(x: Int, y: Int): Long = (x.toLong() shl 32) or (y.toLong() and 0xFFFFFFFFL)

        private fun nodeKey(lon: Int, lat: Int, level: Int): Long = (lon.toLong() shl 32) xor (lat.toLong() and 0xFFFFFFFFL) xor (level.toLong() shl 62)

        private fun buildKey(input: Input, parts: Int): ByteArray {
            val s = input.source
            // The build time is not part of the key: it is written only into the header, at the end. T524: DYSP2, the staged
            // record carries the border join's band (a half-staged build of the record before it starts over). T596: DYSP3, the
            // same record whose body keeps its edges whole across the partition's edge ([own]).
            return "DYSP3|${s.file}|${s.fingerprint}|${s.demFingerprint}|${s.zoom}|${s.drive}|${input.z}|${input.ids.size}|$parts|${input.midLat}|${input.openMapTiles}".encodeToByteArray()
        }

        /**
         * T596: the graph tile of partition ([px], [py]) from [graph], built from its tiles alone, and how many edges are left out.
         * Every edge stays whole and here, also where its end lies a little across the partition's edge: the snap puts a cut end
         * on the neighbour's vertex up to [RoutingGraphBuilder.SNAP_M] inside the neighbour, and the rounding to microdegrees
         * moves one a few centimetres. That node is the neighbour's own to the microdegree, so the router steps over there.
         * [GraphTiler.split] would cut such an edge at the border and file the stub under the neighbour's tile, which this build
         * does not write: the road ended at the border (finding 2026-12-23). Left out are the edges running along the partition's
         * edge that the tiler files in the neighbour: its tiles hold the same line.
         */
        private fun own(graph: RoutingGraph, px: Int, py: Int): Pair<GraphTile?, Int> {
            val keep = (0 until graph.edgeCount).filter { !alongNeighbour(graph, it, px, py) }
            val left = graph.edgeCount - keep.size
            if (keep.isEmpty()) return null to left
            return GraphTile(ZOOM, px, py, if (left == 0) graph else only(graph, keep)) to left
        }

        /** Whether edge [e] runs along the edge of partition ([px], [py]) and every part of it is the neighbour's by the tiler's rule. */
        private fun alongNeighbour(g: RoutingGraph, e: Int, px: Int, py: Int): Boolean {
            var lastX = 0.0; var lastY = 0.0
            for (k in 0 until g.pointCount(e)) {
                val lat = g.pointLatE6(e, k) / E6
                val x = WebMercator.lonToX(g.pointLonE6(e, k) / E6, ZOOM) - px
                val y = WebMercator.latToY(lat, ZOOM) - py
                val tileM = WebMercator.EARTH_CIRCUMFERENCE_M * kotlin.math.cos(lat * kotlin.math.PI / 180) / (1L shl ZOOM)
                if (abs(min(min(x, 1 - x), min(y, 1 - y))) * tileM > ALONG_M) return false
                if (k > 0 && floor((x + lastX) / 2) == 0.0 && floor((y + lastY) / 2) == 0.0) return false
                lastX = x; lastY = y
            }
            return true
        }

        /** [g] with the edges [keep] alone, its nodes and names in the order they are first used, as [GraphTiler.split] orders a tile's. */
        private fun only(g: RoutingGraph, keep: List<Int>): RoutingGraph {
            val nodes = IntList(); val nodeOf = IntArray(g.nodeCount) { -1 }
            fun node(n: Int): Int { if (nodeOf[n] < 0) { nodeOf[n] = nodes.size; nodes.add(n) }; return nodeOf[n] }
            val names = ArrayList<String>(); val nameIds = HashMap<String, Int>()
            val m = keep.size
            val from = IntArray(m); val to = IntArray(m); val name = IntArray(m)
            val starts = IntArray(m + 1); val points = IntList()
            keep.forEachIndexed { i, e ->
                from[i] = node(g.edgeFrom[e]); to[i] = node(g.edgeTo[e])
                name[i] = g.name(e)?.let { nm -> nameIds.getOrPut(nm) { names += nm; names.size } } ?: 0
                for (p in g.geomStart[e] until g.geomStart[e + 1]) points.add(p)
                starts[i + 1] = points.size
            }
            val n = nodes.size; val np = points.size
            return RoutingGraph(
                g.source, IntArray(n) { g.nodeLon[nodes[it]] }, IntArray(n) { g.nodeLat[nodes[it]] }, FloatArray(n) { g.nodeEle[nodes[it]] }, from, to,
                FloatArray(m) { g.edgeLength[keep[it]] }, FloatArray(m) { g.edgeAscent[keep[it]] }, FloatArray(m) { g.edgeDescent[keep[it]] },
                ByteArray(m) { g.edgeClass[keep[it]] }, ByteArray(m) { g.edgeAttrs[keep[it]] }, ByteArray(m) { g.edgeFlags[keep[it]] },
                starts, IntArray(np) { g.geomLon[points[it]] }, IntArray(np) { g.geomLat[points[it]] }, FloatArray(np) { g.geomEle[points[it]] },
                name, names, ByteArray(m) { g.edgeSpeed[keep[it]] }, ByteArray(n) { g.nodeLevel[nodes[it]] },
                g.footComponent?.let { c -> IntArray(n) { c[nodes[it]] } }, g.driveComponent?.let { c -> IntArray(n) { c[nodes[it]] } },
            )
        }

        /** [g] with its component labels renumbered in the order of their first node (the order the builder gives a whole graph). */
        private fun canonical(g: RoutingGraph): RoutingGraph {
            fun renumber(c: IntArray?): IntArray? {
                if (c == null) return null
                val ids = HashMap<Int, Int>()
                return IntArray(c.size) { n -> ids.getOrPut(c[n] shr 1) { ids.size } * 2 + (c[n] and 1) }
            }
            return withLabels(g, renumber(g.footComponent), renumber(g.driveComponent))
        }

        private fun withLabels(g: RoutingGraph, foot: IntArray?, drive: IntArray?): RoutingGraph = RoutingGraph(
            g.source, g.nodeLon, g.nodeLat, g.nodeEle, g.edgeFrom, g.edgeTo, g.edgeLength, g.edgeAscent, g.edgeDescent,
            g.edgeClass, g.edgeAttrs, g.edgeFlags, g.geomStart, g.geomLon, g.geomLat, g.geomEle, g.edgeName, g.names,
            g.edgeSpeed, g.nodeLevel, foot, drive,
        )

        private fun comps(c: IntArray?): Int = if (c == null || c.isEmpty()) 0 else c.maxOf { it shr 1 } + 1

        private fun opens(c: IntArray?): BooleanArray {
            val out = BooleanArray(comps(c))
            if (c != null) for (l in c) if (l and 1 == 1) out[l shr 1] = true
            return out
        }

        // ---- the joins between pieces built apart ----

        /**
         * The twins across the borders of pieces built apart (proposal 0081's B and rule (iii)'s seam): every node of a piece
         * lying on the edge of its coverage ([pieces]: a graph and the squares it covers at [squareZoom], as
         * [RoutingGraphBuilder.tileKey]s) where the square across is another piece's, against that piece's nodes of the same
         * level: at the same microdegrees, within 1 m, within [GraphPieces.JOIN_M] (what the router joins), none within it (a
         * dead end at the border) or more than one within it (the router takes the nearest). Corner nodes are counted apart.
         */
        fun twinStats(pieces: List<Pair<RoutingGraph, Set<Long>>>, squareZoom: Int): TwinStats {
            val owner = HashMap<Long, Int>()
            pieces.forEachIndexed { i, (_, cover) -> for (k in cover) owner[k] = i }
            val grids = pieces.map { (g, _) ->
                HashMap<Long, IntList>().also { m -> for (n in 0 until g.nodeCount) m.getOrPut(cell(g.nodeLon[n], g.nodeLat[n])) { IntList(2) }.add(n) }
            }
            // As the router holds them; the squares only tell them apart.
            val whole = pieces.mapIndexed { i, (g, _) -> GraphPiece(i, i, 0, g, joinZoom = max(g.source.zoom, squareZoom)) }
            val st = TwinStats()
            pieces.forEachIndexed { i, (g, cover) ->
                for (n in 0 until g.nodeCount) {
                    val lat = g.nodeLat[n] / E6
                    val lon = g.nodeLon[n] / E6
                    val fx = WebMercator.lonToX(lon, squareZoom)
                    val fy = WebMercator.latToY(lat, squareZoom)
                    val tileM = WebMercator.EARTH_CIRCUMFERENCE_M * kotlin.math.cos(lat * kotlin.math.PI / 180) / (1L shl squareZoom)
                    val lx = fx.roundToInt(); val ly = fy.roundToInt()
                    val onX = abs(fx - lx) * tileM <= BORDER_M
                    val onY = abs(fy - ly) * tileM <= BORDER_M
                    if (!onX && !onY) continue
                    // The square across: on a vertical line the squares lx - 1 and lx of row floor(fy); on a horizontal one likewise.
                    val (a, b) = if (onX) RoutingGraphBuilder.tileKey(lx - 1, floor(fy).toInt()) to RoutingGraphBuilder.tileKey(lx, floor(fy).toInt())
                        else RoutingGraphBuilder.tileKey(floor(fx).toInt(), ly - 1) to RoutingGraphBuilder.tileKey(floor(fx).toInt(), ly)
                    val across = when { a in cover && b !in cover -> b; b in cover && a !in cover -> a; else -> null } ?: continue
                    val j = owner[across] ?: continue
                    if (j == i) continue
                    if (onX && onY) { st.corners++; continue }
                    st.borderNodes++
                    val h = pieces[j].first
                    val level = g.nodeLevel[n].toInt()
                    var best = Double.MAX_VALUE
                    var within = 0
                    var exact = false
                    val cx = floor(g.nodeLon[n] / CELL_E6).toLong(); val cy = floor(g.nodeLat[n] / CELL_E6).toLong()
                    for (dy in -1L..1L) for (dx in -1L..1L) {
                        val list = grids[j][((cx + dx) shl 32) xor ((cy + dy) and 0xFFFFFFFFL)] ?: continue
                        for (k in 0 until list.size) {
                            val m = list[k]
                            if (h.nodeLevel[m].toInt() != level) continue
                            if (h.nodeLon[m] == g.nodeLon[n] && h.nodeLat[m] == g.nodeLat[n]) exact = true
                            val d = TrackStats.distanceM(lat, lon, h.nodeLat[m] / E6, h.nodeLon[m] / E6)
                            if (d <= GraphPieces.JOIN_M) within++
                            best = min(best, d)
                        }
                    }
                    when {
                        exact -> st.exact++
                        best <= 1.0 -> st.within1m++
                        best <= GraphPieces.JOIN_M && whole[j].twinOf(whole[i], n) >= 0 -> st.within2m++
                        else -> {
                            if (best > GraphPieces.JOIN_M && whole[j].cutTwin(whole[i], n) >= 0) { st.within3m++; st.maxJoinedM = max(st.maxJoinedM, best); continue }
                            st.none++
                            if (i == 0) st.noneFromFirst++
                            if (best <= GraphPieces.JOIN_M) st.refused++
                            else if (best <= GraphPieces.CUT_JOIN_M) { st.lost++; if (st.lostAt.size < LOST_SAMPLES) st.lostAt += lat to lon }
                        }
                    }
                    if (within > 1) st.ambiguous++
                    if (best <= GraphPieces.JOIN_M) st.maxJoinedM = max(st.maxJoinedM, best)
                }
            }
            return st
        }

        private const val E6 = 1e6
        /** A node this close to a square's edge (metres) lies on it: a clipped end, moved only by the microdegree rounding. */
        private const val BORDER_M = 0.5
        /** T596: an edge no farther than this (metres) from the partition's edge runs along it; what the rounding to microdegrees leaves, and a hair more. */
        private const val ALONG_M = 0.1
        private const val CELL_E6 = 100.0 // 0.0001 degree cells, as GraphPiece's tolerant match
        /** T577: places kept in [TwinStats.lostAt]. */
        private const val LOST_SAMPLES = 20
        private fun cell(lon: Int, lat: Int): Long = (floor(lon / CELL_E6).toLong() shl 32) xor (floor(lat / CELL_E6).toLong() and 0xFFFFFFFFL)
    }

    /** The union of every staged partition's components (the border table's pairs), numbered as the one pass numbers them. */
    private class GlobalLabels(records: List<StagedPart>) {
        private val offF = IntArray(records.size)
        private val offD = IntArray(records.size)
        private val gidF: IntArray
        private val gidD: IntArray
        private val openF: BooleanArray
        private val openD: BooleanArray
        private val rootF: IntArray
        private val rootD: IntArray
        val footCount: Int
        val driveCount: Int

        init {
            var tf = 0; var td = 0
            records.forEachIndexed { i, r -> offF[i] = tf; offD[i] = td; tf += r.footComps; td += r.driveComps }
            val pf = IntArray(tf) { it }; val pd = IntArray(td) { it }
            fun find(p: IntArray, i: Int): Int {
                var r = i
                while (p[r] != r) r = p[r]
                var j = i
                while (p[j] != r) { val nx = p[j]; p[j] = r; j = nx }
                return r
            }
            fun union(p: IntArray, a: Int, b: Int) { val x = find(p, a); val y = find(p, b); if (x != y) p[max(x, y)] = min(x, y) }
            for ((i, r) in records.withIndex()) {
                var k = 0
                while (k < r.pairs.size) {
                    val other = r.pairs[k]; val of = r.pairs[k + 1]; val od = r.pairs[k + 2]; val mf = r.pairs[k + 3]; val md = r.pairs[k + 4]
                    union(pf, offF[other] + (of shr 1), offF[i] + (mf shr 1))
                    union(pd, offD[other] + (od shr 1), offD[i] + (md shr 1))
                    k += 5
                }
            }
            rootF = IntArray(tf) { find(pf, it) }; rootD = IntArray(td) { find(pd, it) }
            openF = BooleanArray(tf); openD = BooleanArray(td)
            for ((i, r) in records.withIndex()) {
                for (c in 0 until r.footComps) if (r.openFoot[c]) openF[rootF[offF[i] + c]] = true
                for (c in 0 until r.driveComps) if (r.openDrive[c]) openD[rootD[offD[i] + c]] = true
            }
            gidF = IntArray(tf) { -1 }; gidD = IntArray(td) { -1 }
            var nf = 0; var nd = 0
            for ((i, r) in records.withIndex()) {
                for (c in 0 until r.footComps) { val x = rootF[offF[i] + c]; if (gidF[x] < 0) gidF[x] = nf++ }
                for (c in 0 until r.driveComps) { val x = rootD[offD[i] + c]; if (gidD[x] < 0) gidD[x] = nd++ }
            }
            footCount = nf; driveCount = nd
        }

        fun foot(r: StagedPart, local: IntArray): IntArray = IntArray(local.size) { val x = rootF[offF[r.index] + (local[it] shr 1)]; gidF[x] * 2 + if (openF[x]) 1 else 0 }
        fun drive(r: StagedPart, local: IntArray): IntArray = IntArray(local.size) { val x = rootD[offD[r.index] + (local[it] shr 1)]; gidD[x] * 2 + if (openD[x]) 1 else 0 }
    }

    /**
     * One partition as the staging keeps it: its counts, its components' open flags, its border band, its joins and its body.
     * T524 (record 2): the band's width ([band]) and, per band vertex, what [RoutingGraphBuilder.Seed] carries for the border
     * join (uses, cut border, class, name).
     */
    private class StagedPart(
        val index: Int, val x: Int, val y: Int, val nodes: Int, val edges: Int, val tol: Double, val band: Double,
        val footComps: Int, val driveComps: Int, val openFoot: BooleanArray, val openDrive: BooleanArray,
        val bandX: DoubleArray, val bandY: DoubleArray, val bandLevel: ByteArray, val bandFoot: IntArray, val bandDrive: IntArray,
        val bandUse: ByteArray, val bandCut: IntArray, val bandCls: ByteArray, val bandName: Array<String?>,
        /** Per join five ints: the earlier partition's index, its foot and drive labels there, this partition's two labels. */
        val pairs: IntArray,
        val body: ByteArray,
    ) {
        fun withoutBody() = StagedPart(
            index, x, y, nodes, edges, tol, band, footComps, driveComps, openFoot, openDrive, bandX, bandY, bandLevel, bandFoot, bandDrive,
            bandUse, bandCut, bandCls, bandName, pairs, ByteArray(0),
        )

        fun write(): ByteArray {
            val w = ByteWriter(64 + bandX.size * 26 + pairs.size * 3 + body.size)
            w.u8(RECORD); w.varint(index.toLong()); w.varint(x.toLong()); w.varint(y.toLong()); w.varint(nodes.toLong()); w.varint(edges.toLong())
            w.u64(tol.toRawBits()); w.u64(band.toRawBits())
            w.varint(footComps.toLong()); for (b in openFoot) w.u8(if (b) 1 else 0)
            w.varint(driveComps.toLong()); for (b in openDrive) w.u8(if (b) 1 else 0)
            w.varint(bandX.size.toLong())
            for (k in bandX.indices) {
                w.u64(bandX[k].toRawBits()); w.u64(bandY[k].toRawBits()); w.u8(bandLevel[k].toInt() and 0xFF)
                w.varint(bandFoot[k] + 1L); w.varint(bandDrive[k] + 1L)
                w.u8(bandUse[k].toInt() and 0xFF); w.varint(bandCut[k] + 1L)
                if (bandCut[k] != RoutingGraphBuilder.NO_CUT) {
                    w.u8(bandCls[k].toInt() and 0xFF)
                    val nm = bandName[k]?.encodeToByteArray()
                    w.varint(if (nm == null) 0L else nm.size + 1L); if (nm != null) w.bytes(nm)
                }
            }
            w.varint(pairs.size.toLong()); for (p in pairs) w.varint(p.toLong())
            w.varint(body.size.toLong()); w.bytes(body)
            return w.toByteArray()
        }

        companion object {
            /** The record's format: 2 since T524 (the border join's band). */
            const val RECORD = 2

            fun read(bytes: ByteArray, withBody: Boolean): StagedPart {
                val r = ByteReader(bytes)
                require(r.u8() == RECORD) { "not a staged partition" }
                val index = r.varint().toInt(); val x = r.varint().toInt(); val y = r.varint().toInt()
                val nodes = r.varint().toInt(); val edges = r.varint().toInt()
                val tol = Double.fromBits(r.u64())
                val band = Double.fromBits(r.u64())
                val fc = r.varint().toInt(); val of = BooleanArray(fc) { r.u8() == 1 }
                val dc = r.varint().toInt(); val od = BooleanArray(dc) { r.u8() == 1 }
                val nb = r.varint().toInt()
                val bx = DoubleArray(nb); val by = DoubleArray(nb); val bl = ByteArray(nb); val bf = IntArray(nb); val bd = IntArray(nb)
                val bu = ByteArray(nb); val bc = IntArray(nb); val bcls = ByteArray(nb); val bn = arrayOfNulls<String>(nb)
                for (k in 0 until nb) {
                    bx[k] = Double.fromBits(r.u64()); by[k] = Double.fromBits(r.u64()); bl[k] = r.u8().toByte()
                    bf[k] = r.varint().toInt() - 1; bd[k] = r.varint().toInt() - 1
                    bu[k] = r.u8().toByte(); bc[k] = r.varint().toInt() - 1
                    if (bc[k] != RoutingGraphBuilder.NO_CUT) {
                        bcls[k] = r.u8().toByte()
                        val len = r.varint().toInt()
                        bn[k] = if (len == 0) null else r.bytes(len - 1).decodeToString()
                    }
                }
                val np = r.varint().toInt()
                val pairs = IntArray(np) { r.varint().toInt() }
                val bodyLength = r.varint().toInt()
                val body = if (withBody) r.bytes(bodyLength) else ByteArray(0)
                return StagedPart(index, x, y, nodes, edges, tol, band, fc, dc, of, od, bx, by, bl, bf, bd, bu, bc, bcls, bn, pairs, body)
            }
        }
    }
}

/** T456: the borders between pieces built apart ([PartitionedGraphBuild.twinStats]). */
class TwinStats {
    var borderNodes = 0
    var exact = 0
    var within1m = 0
    var within2m = 0
    /** T577: joined as a road's two cut ends, farther apart than [GraphPieces.JOIN_M] ([GraphPiece.cutTwin]). */
    var within3m = 0
    /** T577: of [none], the nodes with another within [GraphPieces.JOIN_M] that is no place they meet ([GraphPiece.twinOf]'s rule for routing pieces). */
    var refused = 0
    var none = 0
    /** Of [none], the nodes of the first piece (the seam: the z14 side, where a way z13 leaves out has no twin). */
    var noneFromFirst = 0
    var ambiguous = 0
    var corners = 0
    var maxJoinedM = 0.0
    /**
     * T577: of [none], the nodes whose nearest across the border lies within [GraphPieces.CUT_JOIN_M] and is not its own road's
     * other cut end by [GraphPiece.cutTwin]. Each end counts, so a pair is two.
     */
    var lost = 0
    /** T577: where the first of [lost] lie (lat, lon). */
    val lostAt = ArrayList<Pair<Double, Double>>()

    operator fun plusAssign(o: TwinStats) {
        borderNodes += o.borderNodes; exact += o.exact; within1m += o.within1m; within2m += o.within2m; within3m += o.within3m; refused += o.refused; none += o.none; noneFromFirst += o.noneFromFirst
        ambiguous += o.ambiguous; corners += o.corners; maxJoinedM = max(maxJoinedM, o.maxJoinedM)
        lost += o.lost; lostAt += o.lostAt
    }

    fun json(): Map<String, Any?> = linkedMapOf(
        "borderNodes" to borderNodes, "exact" to exact, "within1m" to within1m, "within2m" to within2m, "within3m" to within3m, "noTwin" to none, "refused" to refused,
        "lost2to3m" to lost, "lostAt" to lostAt.map { listOf(it.first, it.second) },
        "ambiguous" to ambiguous, "corners" to corners, "maxJoinedM" to (kotlin.math.round(maxJoinedM * 1000) / 1000.0),
        "noTwinPer200" to if (borderNodes == 0) null else kotlin.math.round(none * 200_000.0 / borderNodes) / 1000.0,
        "ambiguousPer200" to if (borderNodes == 0) null else kotlin.math.round(ambiguous * 200_000.0 / borderNodes) / 1000.0,
    )
}

/**
 * T456: where [PartitionedGraphBuild.build] keeps one record per partition as it goes (the first is the build's key), so a
 * build that stops resumes after the last whole record. A file-backed staging drops a torn last record when it opens.
 */
interface GraphStaging {
    /** Whole records appended so far. */
    val size: Int
    fun record(index: Int): ByteArray
    fun append(record: ByteArray)
    /** Drops every record (another build's staging). */
    fun clear()
}

/** T456: a [GraphStaging] in memory (tests). */
class MemoryGraphStaging : GraphStaging {
    private val records = ArrayList<ByteArray>()
    override val size: Int get() = records.size
    override fun record(index: Int): ByteArray = records[index]
    override fun append(record: ByteArray) { records += record.copyOf() }
    override fun clear() = records.clear()
}
