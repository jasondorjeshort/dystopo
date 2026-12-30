package io.github.jasondorjeshort.dystopo.routing

import io.github.jasondorjeshort.dystopo.geo.WebMercator
import io.github.jasondorjeshort.dystopo.gpx.TrackStats
import io.github.jasondorjeshort.dystopo.model.UuidGenerator
import io.github.jasondorjeshort.dystopo.pmtiles.TileIds
import io.github.jasondorjeshort.dystopo.render.ContourUnits
import io.github.jasondorjeshort.dystopo.render.UnitFormat
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * T435 (ADR 0073, layer A): one detailed map a joined route may start or end on: its graph [pieces] (a pack's graph, an
 * area's A, or an end disc) and the tiles at [zoom] it holds ([tiles], ids as [TileIds] makes them), which are where it
 * has full detail: B is clipped by them ([JoinedRouter]). [name] is for reports.
 */
class DetailLayer(val name: String, val pieces: GraphPieces, val zoom: Int, tiles: Collection<Long>) {
    val tiles: Set<Long> = tiles.toHashSet()

    /** The tiles' box: west, south, east, north. */
    val bounds: DoubleArray = run {
        var x0 = Int.MAX_VALUE; var x1 = Int.MIN_VALUE; var y0 = Int.MAX_VALUE; var y1 = Int.MIN_VALUE
        for (id in this.tiles) { val t = TileIds.toZxy(id); x0 = min(x0, t.x); x1 = max(x1, t.x); y0 = min(y0, t.y); y1 = max(y1, t.y) }
        if (this.tiles.isEmpty()) doubleArrayOf(0.0, 0.0, 0.0, 0.0)
        else doubleArrayOf(WebMercator.xToLon(x0.toDouble(), zoom), WebMercator.yToLat(y1 + 1.0, zoom), WebMercator.xToLon(x1 + 1.0, zoom), WebMercator.yToLat(y0.toDouble(), zoom))
    }

    /** Whether ([lat], [lon]) lies in a tile this map holds. */
    fun covers(lat: Double, lon: Double): Boolean {
        val n = 1 shl zoom
        val x = floor(WebMercator.lonToX(lon, zoom)).toInt()
        val y = floor(WebMercator.latToY(lat, zoom)).toInt()
        return x in 0 until n && y in 0 until n && TileIds.fromZxy(zoom, x, y) in tiles
    }

    /**
     * T613: this map with the ground alone that hangs together, tile beside tile or corner to corner, with the tile of ([lat], [lon]);
     * this map itself where that is all of it. Areas in blocks that touch are one map ([pieces] lead from one to the next), but the
     * ground between them is not held, and the major roads go on through an area that a drive only passes.
     */
    fun groundAt(lat: Double, lon: Double): DetailLayer {
        val n = 1 shl zoom
        val first = TileIds.fromZxy(zoom, floor(WebMercator.lonToX(lon, zoom)).toInt().coerceIn(0, n - 1), floor(WebMercator.latToY(lat, zoom)).toInt().coerceIn(0, n - 1))
        if (first !in tiles) return this
        val seen = hashSetOf(first)
        val queue = ArrayDeque(listOf(first))
        while (queue.isNotEmpty()) {
            val t = TileIds.toZxy(queue.removeFirst())
            for (y in max(0, t.y - 1)..min(n - 1, t.y + 1)) for (x in max(0, t.x - 1)..min(n - 1, t.x + 1)) {
                val id = TileIds.fromZxy(zoom, x, y)
                if (id in tiles && seen.add(id)) queue.addLast(id)
            }
        }
        return if (seen.size == tiles.size) this else DetailLayer(name, pieces, zoom, seen)
    }

    /** Whether a point within [m] of ([lat], [lon]) north, south, east or west lies outside the held tiles. */
    fun nearEdge(lat: Double, lon: Double, m: Double): Boolean {
        val dLat = m / M_PER_DEG
        val dLon = m / (M_PER_DEG * max(0.01, cos(lat * PI / 180)))
        return !covers(lat + dLat, lon) || !covers(lat - dLat, lon) || !covers(lat, lon + dLon) || !covers(lat, lon - dLon)
    }

    /**
     * T435 (the map-edge transition): whether a road at ([lat], [lon]) heading [headingDeg] leaves the held tiles there: the
     * point [JoinedRouter.LEAVES_M] ahead lies outside them and the point as far behind inside (a node at the tiles' outer
     * boundary with the road going on outward, never a dead end inside the map).
     */
    fun leaves(lat: Double, lon: Double, headingDeg: Double): Boolean {
        val m = JoinedRouter.LEAVES_M
        fun at(d: Double): Pair<Double, Double> {
            val a = headingDeg * PI / 180
            return (lat + d * cos(a) / M_PER_DEG) to (lon + d * kotlin.math.sin(a) / (M_PER_DEG * max(0.01, cos(lat * PI / 180))))
        }
        val (aLat, aLon) = at(m)
        val (bLat, bLon) = at(-m)
        return !covers(aLat, aLon) && covers(bLat, bLon)
    }

    override fun toString() = "$name (${tiles.size} tiles at z$zoom)"
}

/**
 * T435: one crossing between the layers of a joined route. [side] `out` (A to B, at the start's map) or `in` (B to A, at
 * the end's); [kind] the connector's layer: [RouteLayer.CONNECTOR] (a transition within 150 m), [RouteLayer.EDGE] (a
 * map-edge transition) or [RouteLayer.STRAIGHT] (the named fallback); [lengthM] the connector's length; [angleDeg]
 * the angle between the A heading and the B direction taken (null for a straight connector, which has no heading rule);
 * the A road's class ([aClass], null at a straight connector's A end when it was reached by no edge) and B's ([bClass]); the
 * point on B ([bLat], [bLon]) and on A ([aLat], [aLon]).
 */
data class Handover(
    val side: String, val kind: RouteLayer, val lengthM: Double, val angleDeg: Double?, val aClass: WayClass?, val bClass: WayClass,
    val bLat: Double, val bLon: Double, val aLat: Double, val aLon: Double,
) {
    /** The named fallback ([RouteLayer.STRAIGHT]). */
    val straight: Boolean get() = kind == RouteLayer.STRAIGHT

    /** A map-edge transition ([RouteLayer.EDGE]). */
    val edge: Boolean get() = kind == RouteLayer.EDGE

    fun json(): Map<String, Any?> = linkedMapOf(
        "side" to side, "kind" to kind.key, "straight" to straight, "edge" to edge, "lengthM" to PlannedRoute.r1(lengthM), "angleDeg" to angleDeg?.let { PlannedRoute.r1(it) },
        "aClass" to aClass?.label, "bClass" to bClass.label, "b" to listOf(r6(bLat), r6(bLon)), "a" to listOf(r6(aLat), r6(aLon)),
    )

    private fun r6(v: Double) = kotlin.math.round(v * 1e6) / 1e6
}

/**
 * T435: how a joined route crossed its layers: the maps at each end ([startMap], [endMap]), its [handovers] (one `out`,
 * one `in`), whether either is a straight connector ([straight]: the card names it, ADR 0073), the B edges it used
 * ([bEdges]) and whether any was used twice or travelled back ([bUTurn]: never, by the rule; reported as a check), the
 * A-to-B candidates the search tried ([entriesTried], [entries]) and the B-to-A transitions it could take ([exits]). T613:
 * [endRoads]: what the walk back from the end found, where the first search failed and one was made.
 */
data class RouteJoin(
    val startMap: String, val endMap: String, val handovers: List<Handover>, val bEdges: Int, val bUTurn: Boolean,
    val entriesTried: Int, val entries: Int, val exits: Int, val straightRetry: Boolean,
    val endRoads: EndRoads? = null,
) {
    val straight: Boolean get() = handovers.any { it.straight }

    /** The map-edge connectors' lengths (T435's ruling), out first. */
    val edgeM: List<Double> get() = handovers.filter { it.edge }.map { it.lengthM }

    fun json(): Map<String, Any?> = linkedMapOf(
        "startMap" to startMap, "endMap" to endMap, "straight" to straight, "straightRetry" to straightRetry, "edgeM" to edgeM.map { PlannedRoute.r1(it) },
        "handovers" to handovers.map { it.json() }, "bEdges" to bEdges, "bUTurn" to bUTurn,
        "entriesTried" to entriesTried, "entries" to entries, "exits" to exits,
    ) + (endRoads?.json() ?: emptyMap())
}

/**
 * T613: the walk from the end of a drive back over the roads that lead to it, made when a search across the major roads failed though
 * the end's map has transitions from them: [result] is [ISLAND] when the roads end with no such transition and no missing piece among
 * them, else what stopped it: [EXIT], a transition; [MISSING], a piece still to be built; [LIMIT], its bound; [MEMORY], no room for it.
 * Only [ISLAND] allows the straight line at the end. [nodes]: the junctions it took; [read]: the pieces it read that the search had not.
 */
data class EndRoads(val result: String, val nodes: Int, val read: Int) {
    fun json(): Map<String, Any?> = linkedMapOf("endRoads" to result, "endRoadsNodes" to nodes, "endRoadsRead" to read)

    companion object {
        const val ISLAND = "island"
        const val EXIT = "exit"
        const val MISSING = "missing"
        const val LIMIT = "limit"
        const val MEMORY = "memory"
    }
}

/**
 * T435 (ADR 0073, The join): routes between detailed maps ([details], ranked: a pack's graph, then an area's A, then an end
 * disc) across the major-roads layer B ([roads], the phone-wide `roads-z7-graph.idx`).
 *
 * - An end lies on the first detailed map that holds it and has a line within the snap distance. **One map holding both ends
 *   routes alone**, as a [TileRouter] on it does today; only a drive whose search there finds nothing goes on to the join.
 * - **The join** is one search with a phase bit: A from the start on the start's map; **one** A-to-B transition from an A
 *   node reached on a primary-or-larger road onto the nearest point of a B edge within [connectorM] (150 m), in a B
 *   direction within [MAX_ANGLE_DEG] (90) of the A heading there; B; **one** B-to-A transition by the same rule onto an A
 *   road of primary or larger leaving within 90 degrees of the B direction; A to the end on the end's map. The B edge
 *   entered is never travelled back (each B node remembers the edge it was reached by and never leaves along it; an exit
 *   never leaves along the edge its B node was reached by). B is **clipped** by the two end maps' held tiles: a B edge with
 *   any part inside them is never travelled whole, and a transition travels only the part of its edge outside them.
 *   Connectors cost their length at [CONNECTOR_KMH] (50 km/h); B at its class speeds; A as a drive on the node search
 *   ([CostModel], one-ways kept, no turn seconds).
 * - **The map-edge transition** (the coordinator's ruling on ADR 0073's 2a trigger, T435): where a road of secondary or
 *   larger leaves a map's held tiles (its node a dead end of the piece at the tiles' outer boundary, the road going on
 *   outward: [DetailLayer.leaves]), it may hand over to the nearest point of B outside the maps within
 *   [EDGE_CONNECTOR_M] (5 km) by an edge connector ([RouteLayer.EDGE]), the B direction within 90 degrees of the road's
 *   heading there, at 50 km/h; at the end's map the same from B onto such a road heading in. Beside the 150 m transition,
 *   not instead of it; not the named fallback.
 * - **The fallback**: when an end's map gives the search no transition at all (no primary-or-larger road within 150 m of
 *   B outside it), the search runs once more with a **straight connector** at that end: from any A node within
 *   [STRAIGHT_EDGE_M] of the edge of the map's tiles to the nearest point of B outside them, up to [straightMaxM] (40 km), any
 *   direction, at 50 km/h; the plan names it ([RouteJoin.straight], [RouteLayer.STRAIGHT]).
 *   T613: at the end also where the map has transitions but none of them leads to it: transitions are counted over the whole map, and
 *   areas in blocks that touch are one map. After a failed search a walk goes back from the end over the roads a car may take to it,
 *   and only if it meets no transition and no piece still to be built is the line allowed ([EndRoads]). At the start none is needed:
 *   there only the transitions the search came to are counted.
 * - **Ground that only lies between** (T613): when all that fails and the ends' maps hold ground apart from the ground at the ends (a
 *   third area in the blocks between), the search runs once more with B clipped only by the ground that hangs together with each end
 *   ([DetailLayer.groundAt]): the major roads go on through the rest. A drive found before is as it was.
 * - **An end on no map** (T465, ADR 0073 as amended 2026-12-05): a drive's end that no detailed map covers at all (with B held)
 *   joins B by the same straight connector, from the end's point to the nearest point of B within [straightMaxM], any
 *   direction, at 50 km/h, named the same way; the join reports its map as [NO_MAP]. An end inside a map with no road
 *   within the snap distance stays off the network.
 *
 * T578d: with [met], the pieces still to be built that could better the route, or give one, are noted ([MetGaps]): those that the roads
 * of the start's map run into, and of the end's, as the one search settles them, and those the walk back from the end met. T578e: then a
 * second search ([MetGaps.hope]) goes over the missing pieces too, so it also names those on the end's map that no way from the start came
 * to. It takes the 150 m transitions and the map-edge ones of the pieces that are there, and the major roads that run over a missing one;
 * it draws no straight line between a map and B, and takes no road of a missing piece onto a major road outside that piece.
 *
 * The plan carries its layer per stretch ([PlannedRoute.layers]) and the join's report ([PlannedRoute.join]). Pure: the
 * maps and B come in as graphs, so the tour (`devtool route --tour`) and the phone (T448) share it.
 */
class JoinedRouter(
    val details: List<DetailLayer>,
    val roads: RoutingGraph?,
    val units: ContourUnits = ContourUnits.METERS,
    val maxSettled: Int = Router.DEFAULT_MAX_SETTLED,
    val connectorM: Double = CONNECTOR_M,
    val straightMaxM: Double = STRAIGHT_MAX_M,
    /** T476: the turn directions' road names ([TileRouter.roadNames]), one lookup per plan. */
    val roadNames: (() -> RoadNameLookup?)? = null,
    /** T578d: the pieces still to be built that a route's search came to, as [TileRouter]'s: of the last route's last search. */
    val met: MetGaps? = null,
    /**
     * T578d: whether so many more bytes of heap are to be had for the join's search ([PlanHeap.fits]). It looks at every piece
     * of the end's map once and holds until it is over those with a way in from the major roads and those it comes to, there and at the
     * start (T578e); it asks before it reads one and before its arrays grow. At the first no it ends, as [NO_MEMORY].
     */
    val fits: (bytes: Long) -> Boolean = { true },
    /** T578e: whether a way over the missing pieces ([MetGaps.hope]) is to be looked for beside this answer: false where who plans knows that there is none ([MetGaps.Hope.none]). Asked once, before that search. */
    val hoping: (RouteResult) -> Boolean = { true },
) : Router {
    private val routers = HashMap<DetailLayer, TileRouter>()

    /** The [TileRouter] of one detailed map (as it routes alone). */
    fun router(l: DetailLayer): TileRouter = routers.getOrPut(l) { TileRouter(l.pieces, maxSettled = maxSettled, units = units, roadNames = roadNames, met = met) }

    /** The map an end at ([lat], [lon]) lies on: the first holding it with a line [mode] may use within [maxSnapM]. */
    fun mapAt(lat: Double, lon: Double, maxSnapM: Double, mode: TravelMode): DetailLayer? =
        details.firstOrNull { it.covers(lat, lon) && router(it).nearest(lat, lon, maxSnapM, mode) != null }

    override fun nearest(lat: Double, lon: Double, maxDistanceM: Double): EdgeSnap? =
        details.firstOrNull { it.covers(lat, lon) }?.let { router(it).nearest(lat, lon, maxDistanceM) }

    override fun nearest(lat: Double, lon: Double, maxDistanceM: Double, mode: TravelMode): EdgeSnap? =
        details.firstOrNull { it.covers(lat, lon) }?.let { router(it).nearest(lat, lon, maxDistanceM, mode) }

    override val junctions: JunctionSource get() = JunctionSource { lon, lat, mode -> details.firstNotNullOfOrNull { router(it).junction(lon, lat, mode) } }

    private fun d(m: Double) = UnitFormat.distance(m, units)

    override fun route(
        fromLat: Double, fromLon: Double, toLat: Double, toLon: Double,
        mode: TravelMode, maxSnapM: Double, name: String, ids: UuidGenerator,
    ): RouteResult {
        if (mode == TravelMode.CROW) return RouteResult.Found(Crow.plan(fromLat, fromLon, toLat, toLon, null, name, ids, units))
        // T465: a drive's end on no detailed map at all joins B by the named straight connector (with B held); an end inside a
        // map with no road near it stays off the network.
        fun onNoMap(lat: Double, lon: Double) = mode == TravelMode.DRIVE && roads != null && details.none { it.covers(lat, lon) }
        val sMap = mapAt(fromLat, fromLon, maxSnapM, mode)
        if (sMap == null && !onNoMap(fromLat, fromLon)) return RouteResult.Failed(
            RouteFailure.START_OFF_NETWORK, "no detailed map holds a ${if (mode == TravelMode.DRIVE) "road" else "trail or road"} within ${d(maxSnapM)} of the start",
            linkedMapOf("maxSnapM" to maxSnapM),
        )
        val eMap = mapAt(toLat, toLon, maxSnapM, mode)
        if (eMap == null && !onNoMap(toLat, toLon)) return RouteResult.Failed(
            RouteFailure.END_OFF_NETWORK, "no detailed map holds a ${if (mode == TravelMode.DRIVE) "road" else "trail or road"} within ${d(maxSnapM)} of the end",
            linkedMapOf("maxSnapM" to maxSnapM),
        )
        if (sMap != null && sMap === eMap) {
            val r = router(sMap).route(fromLat, fromLon, toLat, toLon, mode, maxSnapM, name, ids)
            if (r is RouteResult.Found || mode != TravelMode.DRIVE || roads == null) return r
            r as RouteResult.Failed
            if (r.reason != RouteFailure.NOT_CONNECTED && r.reason != RouteFailure.SEARCH_LIMIT) return r
        }
        if (mode != TravelMode.DRIVE) return RouteResult.Failed(
            RouteFailure.NOT_CONNECTED, "the start and the end are on different maps: only a drive crosses between them, on the major roads",
            linkedMapOf("startMap" to sMap?.name, "endMap" to eMap?.name),
        )
        val b = roads ?: return RouteResult.Failed(
            RouteFailure.ROADS_MISSING, "the start and the end are on different maps and the major roads between them are not on this phone",
            linkedMapOf("startMap" to sMap?.name, "endMap" to eMap?.name),
        )
        // T578d: only what a search says is kept, not the pieces it holds, or the next would have them beside its own.
        class Said(val r: RouteResult, val last: Boolean, val noEntry: Boolean, val noExit: Boolean, val endRoads: EndRoads?)
        var latest: Join? = null
        var walked: List<Pair<Int, Int>> = emptyList()
        met?.hope = null
        /** T578e: [r], the answer, with the way there could be over the missing pieces noted beside it ([MetGaps.hope]). */
        fun hoped(r: RouteResult): RouteResult {
            val j = latest
            latest = null
            if (met == null || j == null || short(r) || j.failedBefore != null || met.gaps.isEmpty() && !j.lacksAtEnd()) return r
            if (r is RouteResult.Failed) met.also(walked)
            val cost = (r as? RouteResult.Found)?.plan?.cost
            if (!hoping(r)) { met.hope = MetGaps.Hope(null, emptyList(), emptyList(), 0); return r }
            val h = try {
                j.hope(if (cost == null || r.plan.join?.straight == true) Double.POSITIVE_INFINITY else cost * (1 - LEAST_HOPED))
            } catch (e: NoRoom) {
                null
            } catch (e: Error) { // the heap was full all the same: what the first search found stands
                null
            }
            met.hope = h
            return r
        }
        fun search(from: DetailLayer?, to: DetailLayer?, out: Boolean, `in`: Boolean, retry: Boolean, walkedAs: EndRoads? = null): Said {
            latest = null
            val j = Join(from, to, b, fromLat, fromLon, toLat, toLon, maxSnapM, straightOut = out, straightIn = `in`, endRoads = walkedAs)
            latest = j
            val r = j.run(name, ids, retry)
            val last = r is RouteResult.Found || j.failedBefore != null || short(r)
            if (!last && !retry && walkedAs == null && j.exitCount > 0) { j.walkBack(); walked = j.metByWalk } // T613, T578e
            return Said(r, last, !last && j.entries == 0, !last && j.exitCount == 0, j.endRoads)
        }
        val one = search(sMap, eMap, out = false, `in` = false, retry = false)
        if (one.last) return hoped(one.r)
        // T613: the ground at each end, without what only lies in blocks that touch its own.
        val sGround = sMap?.groundAt(fromLat, fromLon)
        val eGround = if (eMap === sMap && sGround?.covers(toLat, toLon) == true) sGround else eMap?.groundAt(toLat, toLon)
        val whole = sGround === sMap && eGround === eMap
        val island = one.endRoads?.result == EndRoads.ISLAND
        val straightIn = one.noExit || island
        var r = one.r
        if (one.noEntry || one.noExit || whole && island) {
            val two = search(sMap, eMap, one.noEntry, if (whole) straightIn else one.noExit, retry = true, walkedAs = one.endRoads)
            if (two.last) return hoped(two.r)
            r = two.r
        }
        if (!whole) search(sGround, eGround, one.noEntry, straightIn, retry = one.noEntry || straightIn, walkedAs = one.endRoads).let { if (it.last) return hoped(it.r) }
        return hoped(if (r is RouteResult.Failed && one.endRoads != null) r.copy(details = r.details + one.endRoads.json()) else r)
    }

    /** T578d: the join's search ends for want of memory ([fits]) before it has or reads [what]. */
    private class NoRoom(val what: String, val bytes: Long) : RuntimeException()

    private fun need(bytes: Long, what: String) { if (!fits(bytes)) throw NoRoom(what, bytes) }

    /** One step of a joined route: part of an edge of a piece, or a connector line. */
    private sealed class JStep {
        class Edge(val piece: GraphPiece, val e: Int, val f0: Double, val f1: Double, val layer: RouteLayer) : JStep()
        class Line(val lat0: Double, val lon0: Double, val lat1: Double, val lon1: Double, val layer: RouteLayer) : JStep()
    }

    /**
     * A B-to-A transition from B node [bNode] (reached by any edge but [bEdge]). T465: [aPiece] null for an end on no map, a
     * straight connector from B to the end's point itself ([toGoal]).
     */
    private class Exit(
        val bEdge: Int, val forward: Boolean, val frac: Double, val bLat: Double, val bLon: Double,
        val aPiece: GraphPiece?, val aNode: Int, val aEdge: Int, val aForward: Boolean, val toGoal: Boolean,
        val connM: Double, val connCost: Double, val tailCost: Double, val tailF0: Double, val tailF1: Double, val angle: Double?, val kind: RouteLayer,
    )

    /** T578e: a missing tile as one junction of the search ([Join.hope]), come to at ([lat], [lon]); [side] 0 on the start's ground, 1 on the end's. */
    private class Hole(val side: Int, val x: Int, val y: Int, val id: Int) { var lat = 0.0; var lon = 0.0 }

    /** T578e: a point of B edge [e], [along] metres and [frac] of it from its first one, where it comes into missing tile ([x], [y]). */
    private class Over(val e: Int, val x: Int, val y: Int, val along: Double, val frac: Double, val lat: Double, val lon: Double)

    /** Pieces of one map, each tile looked up once (a search never meets one node in two reloaded copies). */
    private inner class MapView(val map: DetailLayer) {
        private val memo = HashMap<Long, List<GraphPiece>>()
        val size: Int get() = memo.values.sumOf { it.size }
        private fun key(x: Int, y: Int) = (y.toLong() shl 32) or (x.toLong() and 0xFFFFFFFFL)
        private fun read(x: Int, y: Int) = memo.getOrPut(key(x, y)) { map.pieces.pieces(x, y) }
        fun pieces(x: Int, y: Int): List<GraphPiece> {
            if (key(x, y) !in memo) heapOf(x, y).let { if (it > 0) need(it, "a piece of ${map.name}") } // T578d
            return read(x, y)
        }

        /** T578d: the heap the tile's pieces will take, by their headers: this reads none of them. */
        private fun heapOf(x: Int, y: Int): Long = (map.pieces.fileBytes(x, y) * HEAP_PER_FILE_BYTE).toLong()
        private fun tiles(lonE6: Int, latE6: Int): List<Pair<Int, Int>> {
            val box = TiledGraph.around(latE6 / E6, lonE6 / E6, GraphPieces.JOIN_M * 2)
            return map.pieces.tilesIn(box[0], box[1], box[2], box[3])
        }
        fun around(lonE6: Int, latE6: Int): List<GraphPiece> {
            val tl = tiles(lonE6, latE6)
            return if (tl.size == 1) pieces(tl[0].first, tl[0].second) else tl.flatMap { (x, y) -> pieces(x, y) }
        }

        /** T578d: the tiles still to be built that a node at the point runs into; asked after [around], which finds a piece that cannot be read. */
        fun lacking(lonE6: Int, latE6: Int): List<Pair<Int, Int>> =
            tiles(lonE6, latE6).let { tl -> if (tl.size < 2) emptyList() else tl.filter { (x, y) -> map.pieces.lacks(x, y) } }

        /**
         * T578e: each piece of the map once, by [look], which says whether the search will come back to it. Only such a piece is held from here on:
         * the others are read again if a road leads there. Before, all of them were held until the plan was over.
         */
        fun each(look: (GraphPiece) -> Boolean) {
            val b = map.bounds
            val seen = HashSet<Triple<Int, Int, Int>>()
            for ((x, y) in map.pieces.tilesIn(b[0], b[1], b[2], b[3])) {
                val held = memo[key(x, y)]
                if (held == null) heapOf(x, y).let { if (it > 0) need(it, "a piece of ${map.name}") } // T578d
                val here = held ?: map.pieces.pieces(x, y)
                var keep = false
                for (p in here) if (seen.add(Triple(p.archive, p.x, p.y)) && look(p)) keep = true
                if (keep && held == null) memo[key(x, y)] = here
            }
        }
    }

    /**
     * B near the two end maps: its segments in a grid of [CELL_M] cells over the maps' boxes widened by the farthest a
     * transition reaches, and per B edge that touches a map's tiles the parts of it outside both maps (along-metre
     * intervals, found every [CLIP_STEP_M]).
     */
    private class BIndex(val b: RoutingGraph, val maps: List<DetailLayer>, reachM: Double, points: List<Pair<Double, Double>> = emptyList(), pointReachM: Double = 0.0) {
        private val clip = HashMap<Int, List<DoubleArray>>()
        private val cells = HashMap<Long, IntList>()
        private val segE = IntList()
        private val segK = IntList()
        private val lat0: Double
        private val mPerLon: Double

        init {
            // T465: an end on no map ([points]) is indexed around its point, as far as its straight connector reaches.
            val boxes = maps.map { grow(it.bounds, reachM) } + points.map { (la, lo) -> grow(doubleArrayOf(lo, la, lo, la), pointReachM) }
            val tight = maps.map { grow(it.bounds, CLIP_STEP_M) }
            lat0 = (maps.sumOf { it.bounds[1] + it.bounds[3] } + points.sumOf { 2 * it.first }) / (2 * (maps.size + points.size)).coerceAtLeast(1)
            mPerLon = M_PER_DEG * cos(lat0 * PI / 180)
            for (e in 0 until b.edgeCount) {
                val n = b.pointCount(e)
                var touchesClip = false
                for (k in 0 until n - 1) {
                    val la0 = b.pointLatE6(e, k) / E6; val lo0 = b.pointLonE6(e, k) / E6
                    val la1 = b.pointLatE6(e, k + 1) / E6; val lo1 = b.pointLonE6(e, k + 1) / E6
                    val sb = doubleArrayOf(min(lo0, lo1), min(la0, la1), max(lo0, lo1), max(la0, la1))
                    if (tight.any { meet(it, sb) }) touchesClip = true
                    if (boxes.none { meet(it, sb) }) continue
                    val id = segE.size
                    segE.add(e); segK.add(k)
                    val cx0 = floor(x(sb[0]) / CELL_M).toInt(); val cx1 = floor(x(sb[2]) / CELL_M).toInt()
                    val cy0 = floor(y(sb[1]) / CELL_M).toInt(); val cy1 = floor(y(sb[3]) / CELL_M).toInt()
                    for (cy in cy0..cy1) for (cx in cx0..cx1) cells.getOrPut(key(cx, cy)) { IntList(4) }.add(id)
                }
                if (touchesClip) clipEdge(e)
            }
        }

        private fun grow(b: DoubleArray, m: Double): DoubleArray {
            val dLat = m / M_PER_DEG
            val dLon = m / (M_PER_DEG * max(0.01, cos((b[1] + b[3]) / 2 * PI / 180)))
            return doubleArrayOf(b[0] - dLon, b[1] - dLat, b[2] + dLon, b[3] + dLat)
        }

        private fun meet(a: DoubleArray, b: DoubleArray) = a[0] <= b[2] && b[0] <= a[2] && a[1] <= b[3] && b[1] <= a[3]
        private fun x(lon: Double) = lon * mPerLon
        private fun y(lat: Double) = lat * M_PER_DEG
        private fun key(cx: Int, cy: Int): Long = (cx.toLong() shl 32) xor (cy.toLong() and 0xFFFFFFFFL)
        private fun inside(lat: Double, lon: Double) = maps.any { it.covers(lat, lon) }

        /** The parts of edge [e] outside both maps, from samples every [CLIP_STEP_M]; nothing kept when it lies wholly outside. */
        private fun clipEdge(e: Int) {
            val cum = b.cumulative(e)
            val out = ArrayList<DoubleArray>()
            var start = -1.0
            var prevAlong = 0.0
            var prevIn = true
            var first = true
            for (k in 0 until b.pointCount(e) - 1) {
                val seg = cum[k + 1] - cum[k]
                val steps = max(1, ceil(seg / CLIP_STEP_M).toInt())
                for (i in 0..steps) {
                    if (i == 0 && k > 0) continue
                    val f = i.toDouble() / steps
                    val la = (b.pointLatE6(e, k) + f * (b.pointLatE6(e, k + 1) - b.pointLatE6(e, k))) / E6
                    val lo = (b.pointLonE6(e, k) + f * (b.pointLonE6(e, k + 1) - b.pointLonE6(e, k))) / E6
                    val along = cum[k] + f * seg
                    val inn = inside(la, lo)
                    if (first) { if (!inn) start = 0.0; first = false }
                    else if (inn != prevIn) {
                        val mid = (prevAlong + along) / 2
                        if (inn) { out += doubleArrayOf(start, mid); start = -1.0 } else start = mid
                    }
                    prevIn = inn
                    prevAlong = along
                }
            }
            if (start >= 0) out += doubleArrayOf(start, cum.last())
            if (out.size == 1 && out[0][0] == 0.0 && out[0][1] == cum.last()) return // wholly outside
            clip[e] = out
        }

        /** Whether edge [e] may be travelled whole (no part of it inside the end maps). */
        fun whole(e: Int): Boolean = e !in clip

        /** Whether the part of edge [e] between along-metres [a0] and [a1] lies outside both maps. */
        fun outside(e: Int, a0: Double, a1: Double): Boolean {
            val iv = clip[e] ?: return true
            val lo = min(a0, a1); val hi = max(a0, a1)
            return iv.any { it[0] <= lo + 0.5 && it[1] >= hi - 0.5 }
        }

        class Proj(val e: Int, val along: Double, val frac: Double, val lat: Double, val lon: Double, val m: Double, val heading: Double)

        /** The nearest point of B outside both maps within [maxM] of ([lat], [lon]); null when there is none. */
        fun project(lat: Double, lon: Double, maxM: Double): Proj? {
            val px = x(lon); val py = y(lat)
            val cx = floor(px / CELL_M).toInt(); val cy = floor(py / CELL_M).toInt()
            val rings = ceil(maxM / CELL_M).toInt() + 1
            var best = Double.MAX_VALUE
            var bs = -1
            var bAlong = 0.0
            val seen = HashSet<Int>()
            for (r in 0..rings) {
                if (bs >= 0 && best <= (r - 1) * CELL_M) break
                for (dy in -r..r) for (dx in -r..r) {
                    if (max(abs(dx), abs(dy)) != r) continue
                    val list = cells[key(cx + dx, cy + dy)] ?: continue
                    for (i in 0 until list.size) {
                        val s = list[i]
                        if (!seen.add(s)) continue
                        val e = segE[s]; val k = segK[s]
                        val ax = x(b.pointLonE6(e, k) / E6) - px; val ay = y(b.pointLatE6(e, k) / E6) - py
                        val bx = x(b.pointLonE6(e, k + 1) / E6) - px; val by = y(b.pointLatE6(e, k + 1) / E6) - py
                        val vx = bx - ax; val vy = by - ay
                        val l2 = vx * vx + vy * vy
                        val cum = b.cumulative(e)
                        val c0 = cum[k]; val c1 = cum[k + 1]
                        val ranges = clip[e]?.mapNotNull { iv -> val lo = max(iv[0], c0); val hi = min(iv[1], c1); if (lo <= hi) doubleArrayOf(lo, hi) else null }
                            ?: listOf(doubleArrayOf(c0, c1))
                        val t0 = if (l2 > 0) (-(ax * vx + ay * vy) / l2).coerceIn(0.0, 1.0) else 0.0
                        for (rg in ranges) {
                            val tLo = if (c1 > c0) (rg[0] - c0) / (c1 - c0) else 0.0
                            val tHi = if (c1 > c0) (rg[1] - c0) / (c1 - c0) else 0.0
                            val t = t0.coerceIn(tLo, tHi)
                            val qx = ax + t * vx; val qy = ay + t * vy
                            val dd = sqrt(qx * qx + qy * qy)
                            if (dd < best) { best = dd; bs = s; bAlong = c0 + t * (c1 - c0) }
                        }
                    }
                }
            }
            if (bs < 0 || best > maxM) return null
            val e = segE[bs]; val k = segK[bs]
            val cum = b.cumulative(e)
            val c0 = cum[k]; val c1 = cum[k + 1]
            val t = if (c1 > c0) (bAlong - c0) / (c1 - c0) else 0.0
            val la = (b.pointLatE6(e, k) + t * (b.pointLatE6(e, k + 1) - b.pointLatE6(e, k))) / E6
            val lo = (b.pointLonE6(e, k) + t * (b.pointLonE6(e, k + 1) - b.pointLonE6(e, k))) / E6
            val h = TrackStats.bearingDeg(b.pointLatE6(e, k) / E6, b.pointLonE6(e, k) / E6, b.pointLatE6(e, k + 1) / E6, b.pointLonE6(e, k + 1) / E6)
            val total = cum.last()
            return Proj(e, bAlong, if (total > 0) (bAlong / total).coerceIn(0.0, 1.0) else 0.0, la, lo, best, h)
        }
    }

    /**
     * One joined search between [sMap] and [eMap] over [b]; [straightOut] and [straightIn] allow the fallback at that end. T465: a
     * null map is an end on no map, joined to B by a straight connector from its point.
     */
    private inner class Join(
        val sMap: DetailLayer?, val eMap: DetailLayer?, val b: RoutingGraph,
        val fromLat: Double, val fromLon: Double, val toLat: Double, val toLon: Double, val maxSnapM: Double,
        val straightOut: Boolean, val straightIn: Boolean, var endRoads: EndRoads? = null,
    ) {
        val model = CostModel(TravelMode.DRIVE)
        val sView = sMap?.let { MapView(it) }
        val eView = eMap?.let { MapView(it) }
        val bPiece = WholeGraph(b).pieces(0, 0).single()
        val bIdx = BIndex(
            b, listOfNotNull(sMap, eMap).distinct(), max(EDGE_CONNECTOR_M, if (straightOut || straightIn) straightMaxM else 0.0) + CELL_M,
            listOfNotNull((fromLat to fromLon).takeIf { sMap == null }, (toLat to toLon).takeIf { eMap == null }), straightMaxM + CELL_M,
        )
        var entries = 0
        var entriesTried = 0
        var exitCount = 0
        /** A failure before any search (an end off the network): the retry would fail the same way. */
        var failedBefore: RouteResult.Failed? = null

        private var distA = DoubleArray(0)
        private var parent = IntArray(0)
        private var how = IntArray(0)
        private var closed = BooleanArray(0)
        private var arrHead = DoubleArray(0)
        private var arrClass = IntArray(0)
        private var lastB = IntArray(0)
        private var pot = DoubleArray(0)
        private var cap = 0
        private var size = 2
        private val baseOf = Array(3) { HashMap<GraphPiece, Int>() }
        private var bases = IntList()
        private var basePhase = IntList()
        private val basePiece = ArrayList<GraphPiece>()
        private val links = ArrayList<List<JStep>>()
        private val linkHandover = ArrayList<Handover?>()
        private var heap = MinHeap()
        private val exitsFrom = HashMap<Int, MutableList<Exit>>()
        private val exitsOnEdge = HashMap<Int, MutableList<Exit>>()
        private val destOk = HashMap<GraphPiece, HashSet<Int>>()
        private lateinit var s: TileRouter.End
        private lateinit var t: TileRouter.End

        private fun grow(n: Int) {
            if (n <= cap) return
            val c = maxOf(n, if (hoping) cap + cap / 8 else cap * 2, 64)
            val old = cap
            need(growthBytes(old, c), "the search") // T578d
            distA = distA.copyOf(c).also { it.fill(Double.POSITIVE_INFINITY, old, c) }
            parent = parent.copyOf(c).also { it.fill(-1, old, c) }
            how = how.copyOf(c)
            closed = closed.copyOf(c)
            arrHead = arrHead.copyOf(c).also { it.fill(Double.NaN, old, c) }
            arrClass = arrClass.copyOf(c)
            lastB = lastB.copyOf(c).also { it.fill(-1, old, c) }
            pot = pot.copyOf(c).also { it.fill(Double.NaN, old, c) }
            cap = c
        }

        private fun base(phase: Int, p: GraphPiece): Int = baseOf[phase].getOrPut(p) {
            val bs = size
            size += p.graph.nodeCount
            grow(size)
            bases.add(bs); basePhase.add(phase); basePiece += p
            bs
        }

        private fun block(v: Int): Int {
            var lo = 0
            var hi = bases.size - 1
            while (lo < hi) {
                val mid = (lo + hi + 1) / 2
                if (bases[mid] <= v) lo = mid else hi = mid - 1
            }
            return lo
        }

        private fun potential(v: Int): Double {
            if (v == GOAL) return 0.0
            val p = pot[v]
            if (!p.isNaN()) return p
            val (lat, lon) = if (v == START) s.snap.lat to s.snap.lon else {
                val bl = block(v); val g = basePiece[bl].graph; val n = v - bases[bl]
                g.nodeLat[n] / E6 to g.nodeLon[n] / E6
            }
            return (model.minWeight * TrackStats.distanceM(lat, lon, t.snap.lat, t.snap.lon)).also { pot[v] = it }
        }

        private fun relax(v: Int, c: Double, from: Int, h: Int, head: Double, cls: Int, bEdge: Int) {
            if (closed[v] || c >= distA[v]) return
            distA[v] = c; parent[v] = from; how[v] = h; arrHead[v] = head; arrClass[v] = cls; lastB[v] = bEdge
            heap.push(c + potential(v), v)
        }

        private fun link(steps: List<JStep>, h: Handover?): Int { links += steps; linkHandover += h; return LINK - (links.size - 1) }

        private fun usableA(p: GraphPiece, e: Int, endEdge: Boolean): Boolean {
            val g = p.graph
            if (!g.source.drive || !model.usable(g, e)) return false
            if (g.flags(e) and WayAttrs.MOTOR_DESTINATION != 0 && !endEdge && destOk[p]?.contains(e) != true) return false
            return true
        }

        /** T73's rule, as [TileRouter]'s search keeps it: destination-only roads joined to an end through others (within one piece). */
        private fun destinationZone(end: TileRouter.End) {
            val g = end.piece.graph
            val e0 = end.snap.edge
            if (g.flags(e0) and WayAttrs.MOTOR_DESTINATION == 0) return
            val set = destOk.getOrPut(end.piece) { HashSet() }
            set += e0
            val queue = ArrayDeque(listOf(g.edgeFrom[e0], g.edgeTo[e0]))
            val seen = HashSet<Int>()
            while (queue.isNotEmpty() && set.size < 5000) {
                val n = queue.removeFirst()
                if (!seen.add(n)) continue
                for (i in g.adjStart[n] until g.adjStart[n + 1]) {
                    val e = g.adjEdge[i] shr 1
                    if (g.flags(e) and WayAttrs.MOTOR_DESTINATION == 0 || !model.usable(g, e)) continue
                    if (set.add(e)) { queue.addLast(g.edgeFrom[e]); queue.addLast(g.edgeTo[e]) }
                }
            }
        }

        private fun snap(view: MapView, map: DetailLayer, lat: Double, lon: Double): TileRouter.End? {
            val box = TiledGraph.around(lat, lon, maxSnapM)
            var best: TileRouter.End? = null
            for ((x, y) in map.pieces.tilesIn(box[0], box[1], box[2], box[3])) for (p in view.pieces(x, y)) {
                if (!p.graph.source.drive) continue
                val sn = p.graph.nearest(lat, lon, maxSnapM) { e -> model.usable(p.graph, e) } ?: continue
                if (best == null || sn.distanceM < best.snap.distanceM) best = TileRouter.End(p, sn)
            }
            return best
        }

        private fun connCost(m: Double) = model.secondsCost(m / (CONNECTOR_KMH / 3.6))

        /** The heading of edge [e] of [g] where it arrives travelled [forward] (its last segment that way). */
        private fun arriveHeading(g: RoutingGraph, e: Int, forward: Boolean): Double {
            val n = g.pointCount(e)
            val (a, c) = if (forward) n - 2 to n - 1 else 1 to 0
            return TrackStats.bearingDeg(g.pointLatE6(e, a) / E6, g.pointLonE6(e, a) / E6, g.pointLatE6(e, c) / E6, g.pointLonE6(e, c) / E6)
        }

        private fun leaveHeading(g: RoutingGraph, e: Int, forward: Boolean): Double {
            val n = g.pointCount(e)
            val (a, c) = if (forward) 0 to 1 else n - 1 to n - 2
            return TrackStats.bearingDeg(g.pointLatE6(e, a) / E6, g.pointLonE6(e, a) / E6, g.pointLatE6(e, c) / E6, g.pointLonE6(e, c) / E6)
        }

        /** The B-to-A transitions into the end's map (and with [straightIn] its straight connectors), by B node and B edge. */
        private fun buildExits() {
            if (eView == null) {
                // T465: the end on no map: from the nearest point of B within the straight connector's reach, straight to it.
                val pr = bIdx.project(toLat, toLon, straightMaxM) ?: return
                for (fwd in listOf(true, false)) {
                    if (!bIdx.outside(pr.e, if (fwd) 0.0 else b.edgeLength[pr.e].toDouble(), pr.along)) continue
                    addExit(Exit(pr.e, fwd, pr.frac, pr.lat, pr.lon, null, -1, -1, true, true, pr.m, connCost(pr.m), 0.0, 0.0, 0.0, null, RouteLayer.STRAIGHT))
                }
                return
            }
            val eMap = eMap!!
            val te = t.snap.edge
            eView.each { p ->
                val before = exitCount
                val g = p.graph
                if (g.source.drive) for (n in 0 until g.nodeCount) {
                    val lat = g.nodeLat[n] / E6; val lon = g.nodeLon[n] / E6
                    var major = false
                    for (i in g.adjStart[n] until g.adjStart[n + 1]) {
                        val e = g.adjEdge[i] shr 1
                        if (g.wayClass(e).code >= WayClass.PRIMARY.code && usableA(p, e, p === t.piece && e == te)) { major = true; break }
                    }
                    if (major) bIdx.project(lat, lon, connectorM)?.let { pr ->
                        for (i in g.adjStart[n] until g.adjStart[n + 1]) {
                            val a = g.adjEdge[i]
                            val e = a shr 1
                            val atFrom = a and 1 == 0
                            val endEdge = p === t.piece && e == te
                            if (g.wayClass(e).code < WayClass.PRIMARY.code || !usableA(p, e, endEdge)) continue
                            val hl = leaveHeading(g, e, atFrom)
                            val nf = if (atFrom) 0.0 else 1.0
                            val tail = if (endEdge) model.partCost(g, e, nf, t.snap.fraction) else model.partCost(g, e, nf, 1.0 - nf)
                            if (tail.isInfinite()) continue
                            for (fwd in listOf(true, false)) {
                                val bh = if (fwd) pr.heading else (pr.heading + 180) % 360
                                val ang = angle(hl, bh)
                                if (ang > MAX_ANGLE_DEG) continue
                                if (!bIdx.outside(pr.e, if (fwd) 0.0 else b.edgeLength[pr.e].toDouble(), pr.along)) continue
                                addExit(Exit(pr.e, fwd, pr.frac, pr.lat, pr.lon, p, n, e, atFrom, endEdge, pr.m, connCost(pr.m), tail,
                                    nf, if (endEdge) t.snap.fraction else 1.0 - nf, ang, RouteLayer.CONNECTOR))
                            }
                        }
                    }
                    // T435's ruling: a road of secondary or larger that leaves the map here (a dead end of the piece at the
                    // tiles' outer boundary) takes B within 5 km, the B direction within 90 degrees of its heading in.
                    if (g.adjStart[n + 1] - g.adjStart[n] == 1) {
                        val a = g.adjEdge[g.adjStart[n]]
                        val e = a shr 1
                        val atFrom = a and 1 == 0
                        val endEdge = p === t.piece && e == te
                        val hl = leaveHeading(g, e, atFrom)
                        if (g.wayClass(e).code >= WayClass.SECONDARY.code && usableA(p, e, endEdge) && eMap.leaves(lat, lon, (hl + 180) % 360)) {
                            val nf = if (atFrom) 0.0 else 1.0
                            val tail = if (endEdge) model.partCost(g, e, nf, t.snap.fraction) else model.partCost(g, e, nf, 1.0 - nf)
                            val pr = if (tail.isInfinite()) null else bIdx.project(lat, lon, EDGE_CONNECTOR_M)
                            if (pr != null) for (fwd in listOf(true, false)) {
                                val ang = angle(hl, if (fwd) pr.heading else (pr.heading + 180) % 360)
                                if (ang > MAX_ANGLE_DEG) continue
                                if (!bIdx.outside(pr.e, if (fwd) 0.0 else b.edgeLength[pr.e].toDouble(), pr.along)) continue
                                addExit(Exit(pr.e, fwd, pr.frac, pr.lat, pr.lon, p, n, e, atFrom, endEdge, pr.m, connCost(pr.m), tail,
                                    nf, if (endEdge) t.snap.fraction else 1.0 - nf, ang, RouteLayer.EDGE))
                            }
                        }
                    }
                    if (straightIn && eMap.nearEdge(lat, lon, STRAIGHT_EDGE_M)) {
                        var drivable = false
                        for (i in g.adjStart[n] until g.adjStart[n + 1]) if (usableA(p, g.adjEdge[i] shr 1, false)) { drivable = true; break }
                        if (!drivable) continue
                        val pr = bIdx.project(lat, lon, straightMaxM) ?: continue
                        for (fwd in listOf(true, false)) {
                            if (!bIdx.outside(pr.e, if (fwd) 0.0 else b.edgeLength[pr.e].toDouble(), pr.along)) continue
                            addExit(Exit(pr.e, fwd, pr.frac, pr.lat, pr.lon, p, n, -1, true, false, pr.m, connCost(pr.m), 0.0, 0.0, 0.0, null, RouteLayer.STRAIGHT))
                        }
                    }
                }
                exitCount > before
            }
        }

        private fun addExit(x: Exit) {
            val bNode = if (x.forward) b.edgeFrom[x.bEdge] else b.edgeTo[x.bEdge]
            exitsFrom.getOrPut(bNode) { ArrayList() } += x
            exitsOnEdge.getOrPut(x.bEdge) { ArrayList() } += x
            exitCount++
        }

        private fun exitSteps(x: Exit): List<JStep> {
            val out = ArrayList<JStep>(2)
            val g = x.aPiece?.graph ?: return listOf(JStep.Line(x.bLat, x.bLon, toLat, toLon, x.kind)) // T465: to an end on no map
            out += JStep.Line(x.bLat, x.bLon, g.nodeLat[x.aNode] / E6, g.nodeLon[x.aNode] / E6, x.kind)
            if (x.aEdge >= 0) out += JStep.Edge(x.aPiece, x.aEdge, x.tailF0, x.tailF1, RouteLayer.DETAIL)
            return out
        }

        private fun exitTarget(x: Exit): Int = when {
            x.toGoal -> GOAL
            x.aEdge < 0 -> base(2, x.aPiece!!) + x.aNode
            else -> base(2, x.aPiece!!) + if (x.aForward) x.aPiece.graph.edgeTo[x.aEdge] else x.aPiece.graph.edgeFrom[x.aEdge]
        }

        private fun exitHandover(x: Exit): Handover {
            val g = x.aPiece?.graph ?: return Handover("in", x.kind, x.connM, null, null, b.wayClass(x.bEdge), x.bLat, x.bLon, toLat, toLon)
            return Handover("in", x.kind, x.connM, x.angle, if (x.aEdge >= 0) g.wayClass(x.aEdge) else null, b.wayClass(x.bEdge),
                x.bLat, x.bLon, g.nodeLat[x.aNode] / E6, g.nodeLon[x.aNode] / E6)
        }

        private fun takeExit(u: Int, du: Double, bStepF0: Double, bEdgeFirst: List<JStep>, x: Exit, bCost: Double) {
            if (hoping && x.kind == RouteLayer.STRAIGHT && x.aPiece != null) return
            val target = exitTarget(x)
            val g = x.aPiece?.graph
            val head = if (g != null && x.aEdge >= 0) arriveHeading(g, x.aEdge, x.aForward) else Double.NaN
            val cls = if (g != null && x.aEdge >= 0) g.wayClass(x.aEdge).code else 0
            val steps = bEdgeFirst + JStep.Edge(bPiece, x.bEdge, bStepF0, x.frac, RouteLayer.ROADS) + exitSteps(x)
            relax(target, du + bCost + x.connCost + x.tailCost, u, link(steps, exitHandover(x)), head, cls, -1)
        }

        /** The A-to-B transitions from phase-0 node [u] at ([lat], [lon]). */
        private fun entries(u: Int, du: Double, lat: Double, lon: Double, kind: RouteLayer) {
            val straight = kind == RouteLayer.STRAIGHT
            if (straight && hoping && sMap != null) return
            val pr = bIdx.project(lat, lon, when (kind) { RouteLayer.STRAIGHT -> straightMaxM; RouteLayer.EDGE -> EDGE_CONNECTOR_M; else -> connectorM }) ?: return
            entriesTried++
            val len = b.edgeLength[pr.e].toDouble()
            for (fwd in listOf(true, false)) {
                val ang = if (straight) null else angle(arrHead[u], if (fwd) pr.heading else (pr.heading + 180) % 360)
                if (ang != null && ang > MAX_ANGLE_DEG) continue
                if (!bIdx.outside(pr.e, pr.along, if (fwd) len else 0.0)) continue
                val tip = if (fwd) 1.0 else 0.0
                val bCost = model.partCost(b, pr.e, pr.frac, tip)
                if (bCost.isInfinite()) continue
                val conn = connCost(pr.m)
                val line = JStep.Line(lat, lon, pr.lat, pr.lon, kind)
                val h = Handover("out", kind, pr.m, ang, if (arrClass[u] > 0) WayClass.ofCode(arrClass[u]) else null, b.wayClass(pr.e), pr.lat, pr.lon, lat, lon)
                val bNode = if (fwd) b.edgeTo[pr.e] else b.edgeFrom[pr.e]
                entries++
                relax(base(1, bPiece) + bNode, du + conn + bCost, u, link(listOf(line, JStep.Edge(bPiece, pr.e, pr.frac, tip, RouteLayer.ROADS)), h), Double.NaN, 0, pr.e)
                // Entry and exit on the same B edge, the exit ahead the same way: one stretch of it.
                exitsOnEdge[pr.e]?.forEach { x ->
                    if (x.forward != fwd || (if (fwd) x.frac <= pr.frac else x.frac >= pr.frac)) return@forEach
                    val part = model.partCost(b, pr.e, pr.frac, x.frac)
                    if (part.isInfinite()) return@forEach
                    takeExit(u, du + conn, pr.frac, listOf(line), x, part)
                    directEntry[links.size - 1] = h // the link holds the exit's handover; the entry's beside it
                }
                if (hoping) offRoad(pr.e, pr.frac, fwd, u, du + conn, listOf(line)) // T578e
            }
        }

        /** Links that hold both transitions (entry and exit on one B edge): the entry's handover. */
        private val directEntry = HashMap<Int, Handover>()

        private fun expand(u: Int) {
            val du = distA[u]
            if (u == START && sMap == null) { entries(START, du, fromLat, fromLon, RouteLayer.STRAIGHT); return } // T465: the start on no map
            if (u == START) {
                val g = s.piece.graph; val e = s.snap.edge; val f = s.snap.fraction
                val bs = base(0, s.piece)
                val cls = g.wayClass(e).code
                relax(bs + g.edgeFrom[e], model.partCost(g, e, f, 0.0), START, -2, arriveHeading(g, e, false), cls, -1)
                relax(bs + g.edgeTo[e], model.partCost(g, e, f, 1.0), START, -3, arriveHeading(g, e, true), cls, -1)
                return
            }
            val bl = block(u)
            val phase = basePhase[bl]
            if (phase >= HOLE) { cross(u, holes.getValue(u)); return } // T578e
            val p = basePiece[bl]
            val g = p.graph
            val lu = u - bases[bl]
            val bs = bases[bl]
            for (i in g.adjStart[lu] until g.adjStart[lu + 1]) {
                val a = g.adjEdge[i]
                val e = a shr 1
                val fwd = a and 1 == 0
                if (phase == 1) {
                    if (hoping && e != lastB[u]) offRoad(e, if (fwd) 0.0 else 1.0, fwd, u, du) // T578e
                    if (e == lastB[u] || !bIdx.whole(e)) continue
                } else if (!usableA(p, e, false)) continue
                val c = model.partCost(g, e, if (fwd) 0.0 else 1.0, if (fwd) 1.0 else 0.0)
                if (c.isInfinite()) continue
                val v = bs + if (fwd) g.edgeTo[e] else g.edgeFrom[e]
                relax(v, du + c, u, e * 2 + if (fwd) 0 else 1, arriveHeading(g, e, fwd), g.wayClass(e).code, if (phase == 1) e else -1)
            }
            if (phase != 1 && p.boundary[lu]) {
                val view = (if (phase == 0) sView else eView)!!
                for (q in view.around(g.nodeLon[lu], g.nodeLat[lu])) {
                    if (q === p || !q.graph.source.drive) continue
                    val lq = q.twinOf(p, lu)
                    if (lq >= 0) relax(base(phase, q) + lq, du, u, -1, arrHead[u], arrClass[u], -1)
                }
                if (hoping) for ((x, y) in view.lacking(g.nodeLon[lu], g.nodeLat[lu])) into(phase / 2, x, y, g.nodeLat[lu] / E6, g.nodeLon[lu] / E6, u, du)
                else if (met != null) noteGaps(view, g, lu, du) // T578d
            }
            when (phase) {
                0 -> {
                    val lat = g.nodeLat[lu] / E6; val lon = g.nodeLon[lu] / E6
                    if (arrClass[u] >= WayClass.PRIMARY.code && !arrHead[u].isNaN()) entries(u, du, lat, lon, RouteLayer.CONNECTOR)
                    // T435's ruling, the map-edge transition: a road of secondary or larger leaving the map here (a dead end of
                    // the piece at the tiles' outer boundary, the road going on outward) takes B within 5 km.
                    if (arrClass[u] >= WayClass.SECONDARY.code && !arrHead[u].isNaN() && g.adjStart[lu + 1] - g.adjStart[lu] == 1 &&
                        sMap!!.leaves(lat, lon, arrHead[u])) entries(u, du, lat, lon, RouteLayer.EDGE)
                    if (straightOut && sMap!!.nearEdge(lat, lon, STRAIGHT_EDGE_M)) entries(u, du, lat, lon, RouteLayer.STRAIGHT)
                }
                1 -> exitsFrom[lu]?.forEach { x ->
                    if (x.bEdge == lastB[u]) return@forEach
                    val tip = if (x.forward) 0.0 else 1.0
                    val bc = model.partCost(b, x.bEdge, tip, x.frac)
                    if (!bc.isInfinite()) takeExit(u, du, tip, emptyList(), x, bc)
                }
                2 -> if (p === t.piece && eMap != null) {
                    val te = t.snap.edge
                    if (lu == g.edgeFrom[te]) relax(GOAL, du + model.partCost(g, te, 0.0, t.snap.fraction), u, -4, Double.NaN, 0, -1)
                    if (lu == g.edgeTo[te]) relax(GOAL, du + model.partCost(g, te, 1.0, t.snap.fraction), u, -5, Double.NaN, 0, -1)
                }
            }
        }

        /** T578d: node [n] of [g], reached at cost [c], runs into the missing tiles beside it. */
        private fun noteGaps(view: MapView, g: RoutingGraph, n: Int, c: Double) {
            for ((x, y) in view.lacking(g.nodeLon[n], g.nodeLat[n])) met!!.note(0, x, y, g.nodeLat[n] / E6, g.nodeLon[n] / E6, c, model.minWeight, t.snap.lat, t.snap.lon)
        }

        // ---- T578e: the way there could be over the pieces still to be built ([MetGaps.Hope]) ----

        /** The search goes over missing tiles too. */
        private var hoping = false
        private var hopeSettled = 0
        private val holes = HashMap<Int, Hole>()
        private val holeAt = Array(2) { HashMap<Long, Hole>() }

        /** Where the major roads run over missing tiles: by B edge, in the order of its points, and by tile. */
        private val overEdge = HashMap<Int, List<Over>>()
        private val overTile = HashMap<Long, MutableList<Over>>()

        private fun lacks(x: Int, y: Int): Boolean = (sMap ?: eMap)?.pieces?.lacks(x, y) == true || sMap != null && eMap?.pieces?.lacks(x, y) == true

        private fun layRoads() {
            val seen = HashMap<Long, Boolean>()
            for (e in 0 until b.edgeCount) {
                var out: ArrayList<Over>? = null
                var x0 = -1; var y0 = -1
                val cum = b.cumulative(e)
                fun at(lat: Double, lon: Double, along: Double) {
                    val x = blockX(lon); val y = blockY(lat)
                    if (x == x0 && y == y0) return
                    x0 = x; y0 = y
                    if (!seen.getOrPut(GraphTileArchive.key(x, y)) { lacks(x, y) }) return
                    val o = Over(e, x, y, along, if (cum.last() > 0) along / cum.last() else 0.0, lat, lon)
                    (out ?: ArrayList<Over>(2).also { out = it }) += o
                    overTile.getOrPut(GraphTileArchive.key(x, y)) { ArrayList(2) } += o
                }
                for (i in 0 until b.pointCount(e)) {
                    val lat = b.pointLatE6(e, i) / E6; val lon = b.pointLonE6(e, i) / E6
                    if (i > 0) { // a straight stretch may cross a tile with no point in it
                        val la = b.pointLatE6(e, i - 1) / E6; val lo = b.pointLonE6(e, i - 1) / E6
                        val seg = cum[i] - cum[i - 1]
                        val n = ceil(seg / OVER_STEP_M).toInt()
                        for (k in 1 until n) (k.toDouble() / n).let { f -> at(la + f * (lat - la), lo + f * (lon - lo), cum[i - 1] + f * seg) }
                    }
                    at(lat, lon, cum[i].toDouble())
                }
                out?.let { overEdge[e] = it }
            }
        }

        /** Comes to missing tile ([x], [y]) at ([lat], [lon]) from [from], at cost [c]; [side] 0 on the start's ground, 1 on the end's. */
        private fun into(side: Int, x: Int, y: Int, lat: Double, lon: Double, from: Int, c: Double, h: () -> Int = { HOPED }) {
            val hole = holeAt[side].getOrPut(GraphTileArchive.key(x, y)) {
                val id = size++
                grow(size)
                bases.add(id); basePhase.add(HOLE + side); basePiece += bPiece
                Hole(side, x, y, id).also { holes[id] = it }
            }
            if (closed[hole.id] || c >= distA[hole.id]) return
            hole.lat = lat; hole.lon = lon
            pot[hole.id] = model.minWeight * TrackStats.distanceM(lat, lon, t.snap.lat, t.snap.lon)
            relax(hole.id, c, from, h(), Double.NaN, 0, -1)
        }

        /** On B edge [e] from [frac] on, [forward] or back, at cost [c]: down into the missing tiles of the end's ground that it runs over. */
        private fun offRoad(e: Int, frac: Double, forward: Boolean, from: Int, c: Double, first: List<JStep> = emptyList()) {
            if (eMap == null) return
            val at = frac * b.edgeLength[e]
            for (o in overEdge[e] ?: return) {
                if (if (forward) o.frac < frac else o.frac > frac) continue
                val part = model.partCost(b, e, frac, o.frac)
                if (part.isInfinite() || !bIdx.outside(e, at, o.along)) continue
                into(1, o.x, o.y, o.lat, o.lon, from, c + part) { link(first + JStep.Edge(bPiece, e, frac, o.frac, RouteLayer.ROADS), null) }
            }
        }

        /** From missing tile [h] to the roads that run into it, the missing tiles beside it and, on the start's ground, the major roads over it. */
        private fun cross(u: Int, h: Hole) {
            val du = distA[u]
            val view = (if (h.side == 0) sView else eView)!!
            fun cost(lat: Double, lon: Double) = du + TrackStats.distanceM(h.lat, h.lon, lat, lon) * model.minWeight * HOPE_WEIGHT
            for (dy in -1..1) for (dx in -1..1) {
                if (dx == 0 && dy == 0) continue
                val x = h.x + dx; val y = h.y + dy
                if ((dx == 0 || dy == 0) && view.map.pieces.lacks(x, y)) {
                    val lat = WebMercator.yToLat(h.y + 0.5 + dy / 2.0, PartitionedGraphBuild.ZOOM); val lon = WebMercator.xToLon(h.x + 0.5 + dx / 2.0, PartitionedGraphBuild.ZOOM)
                    into(h.side, x, y, lat, lon, u, cost(lat, lon))
                    continue
                }
                for (p in view.pieces(x, y)) {
                    val g = p.graph
                    if (!g.source.drive) continue
                    for (n in 0 until g.nodeCount) if (p.boundary[n] && view.lacking(g.nodeLon[n], g.nodeLat[n]).any { it.first == h.x && it.second == h.y })
                        relax(base(h.side * 2, p) + n, cost(g.nodeLat[n] / E6, g.nodeLon[n] / E6), u, HOPED, Double.NaN, 0, -1)
                }
            }
            if (h.side == 1) return
            if (eMap != null) into(1, h.x, h.y, h.lat, h.lon, u, du)
            for (o in overTile[GraphTileArchive.key(h.x, h.y)].orEmpty()) for (fwd in listOf(true, false)) {
                val c = cost(o.lat, o.lon)
                val tip = if (fwd) 1.0 else 0.0
                val part = model.partCost(b, o.e, o.frac, tip)
                if (part.isInfinite()) continue
                offRoad(o.e, o.frac, fwd, u, c)
                exitsOnEdge[o.e]?.forEach { x ->
                    if (x.forward != fwd || (if (fwd) x.frac <= o.frac else x.frac >= o.frac)) return@forEach
                    val b1 = model.partCost(b, o.e, o.frac, x.frac)
                    if (!b1.isInfinite() && bIdx.outside(o.e, o.along, x.frac * b.edgeLength[o.e])) takeExit(u, c, o.frac, emptyList(), x, b1)
                }
                if (!bIdx.outside(o.e, o.along, tip * b.edgeLength[o.e])) continue
                val v = base(1, bPiece) + if (fwd) b.edgeTo[o.e] else b.edgeFrom[o.e]
                if (!closed[v] && c + part < distA[v]) relax(v, c + part, u, link(listOf(JStep.Edge(bPiece, o.e, o.frac, tip, RouteLayer.ROADS)), null), Double.NaN, 0, o.e)
            }
        }

        /**
         * T578e: after [run], the search once more, over the missing tiles too, for a way that costs less than [under]. Its arrays take the
         * place of the first one's. Null: its bound was met first.
         */
        fun hope(under: Double): MetGaps.Hope? {
            distA = DoubleArray(0); parent = IntArray(0); how = IntArray(0); closed = BooleanArray(0)
            arrHead = DoubleArray(0); arrClass = IntArray(0); lastB = IntArray(0); pot = DoubleArray(0)
            val room = size + size / 16
            cap = 0; size = 2
            baseOf.forEach { it.clear() }
            bases = IntList(); basePhase = IntList(); basePiece.clear()
            links.clear(); linkHandover.clear(); directEntry.clear()
            heap = MinHeap()
            hoping = true
            val ends = listOf(fromLat to fromLon, toLat to toLon)
            layRoads()
            grow(room) // at once: doubled on the way, as the first search's, the old and the new ones would lie side by side
            distA[START] = 0.0
            heap.push(potential(START), START)
            while (heap.size > 0) {
                val u = heap.pop()
                if (closed[u]) continue
                closed[u] = true
                if (distA[u] + potential(u) >= under) return MetGaps.Hope(null, emptyList(), ends, hopeSettled)
                if (u == GOAL) break
                if (++hopeSettled > maxSettled) return null
                expand(u)
            }
            if (distA[GOAL] == Double.POSITIVE_INFINITY) return MetGaps.Hope(null, emptyList(), ends, hopeSettled)
            val out = LinkedHashSet<Pair<Int, Int>>()
            fun along(e: Int, f0: Double, f1: Double) {
                val l = overEdge[e]?.filter { it.frac in min(f0, f1)..max(f0, f1) } ?: return
                for (o in if (f0 < f1) l.asReversed() else l) out += o.x to o.y
            }
            var v = GOAL
            while (v != START) {
                val h = how[v]
                holes[v]?.let { out += it.x to it.y }
                if (h >= 0 && basePhase[block(v)] == 1) along(h shr 1, if (h and 1 == 0) 0.0 else 1.0, if (h and 1 == 0) 1.0 else 0.0)
                if (h <= LINK) for (st in links[LINK - h]) if (st is JStep.Edge && st.layer == RouteLayer.ROADS) along(st.e, st.f0, st.f1)
                v = parent[v]
            }
            return MetGaps.Hope(distA[GOAL], MetGaps.fromBothEnds(out.toList()), ends, hopeSettled)
        }

        /**
         * T613: [endRoads], after a search that found nothing: from the end back over the edges the search may take, each against the way
         * a car goes on it, and over the borders of the pieces. Of the end map's pieces those with an exit are held since [buildExits]; any
         * other it comes to, and the walk's own lists, 5 bytes a junction of each piece, are asked for first ([fits]). It ends at the first
         * missing pieces it meets ([metByWalk]).
         */
        fun walkBack() {
            val view = eView ?: return
            val seen = HashMap<GraphPiece, BooleanArray>()
            val queue = ArrayDeque<Pair<GraphPiece, IntList>>() // by piece, so that a junction takes no object
            val open = HashMap<GraphPiece, IntList>()
            val exitAt = HashMap<GraphPiece, HashSet<Int>>()
            var toEnd = false
            for (x in exitsFrom.values.flatten()) {
                if (x.toGoal) toEnd = true
                val p = x.aPiece ?: continue
                exitAt.getOrPut(p) { HashSet() } += if (x.aEdge < 0) x.aNode else if (x.aForward) p.graph.edgeTo[x.aEdge] else p.graph.edgeFrom[x.aEdge]
            }
            var nodes = 0
            val held = view.size
            fun add(p: GraphPiece, n: Int) {
                val s = seen.getOrPut(p) { need(5L * p.graph.nodeCount, "the walk from the end"); BooleanArray(p.graph.nodeCount) }
                if (s[n]) return
                s[n] = true
                open.getOrPut(p) { IntList().also { queue.addLast(p to it) } }.add(n)
            }
            fun walk(): String {
                if (toEnd) return EndRoads.EXIT
                val te = t.snap.edge
                val g0 = t.piece.graph
                if (!model.partCost(g0, te, 0.0, t.snap.fraction).isInfinite()) add(t.piece, g0.edgeFrom[te])
                if (!model.partCost(g0, te, 1.0, t.snap.fraction).isInfinite()) add(t.piece, g0.edgeTo[te])
                while (queue.isNotEmpty()) {
                    val (p, list) = queue.removeFirst()
                    val g = p.graph
                    val exits = exitAt[p]
                    var k = 0
                    while (k < list.size) {
                        val v = list[k++]
                        if (exits != null && v in exits) return EndRoads.EXIT
                        if (++nodes > maxSettled) return EndRoads.LIMIT
                        for (i in g.adjStart[v] until g.adjStart[v + 1]) {
                            val e = g.adjEdge[i] shr 1
                            val atFrom = g.adjEdge[i] and 1 == 0
                            if (!usableA(p, e, false) || model.partCost(g, e, if (atFrom) 1.0 else 0.0, if (atFrom) 0.0 else 1.0).isInfinite()) continue
                            add(p, if (atFrom) g.edgeTo[e] else g.edgeFrom[e])
                        }
                        if (!p.boundary[v]) continue
                        for (q in view.around(g.nodeLon[v], g.nodeLat[v])) {
                            if (q === p || !q.graph.source.drive) continue
                            val n = q.twinOf(p, v)
                            if (n >= 0) add(q, n)
                        }
                        view.lacking(g.nodeLon[v], g.nodeLat[v]).takeIf { it.isNotEmpty() }?.let { metByWalk = it; return EndRoads.MISSING }
                    }
                    open.remove(p)
                }
                return EndRoads.ISLAND
            }
            val result = try { walk() } catch (e: NoRoom) { EndRoads.MEMORY }
            endRoads = EndRoads(result, nodes, view.size - held)
        }

        /** T578e: the missing tiles that stopped [walkBack]. */
        var metByWalk: List<Pair<Int, Int>> = emptyList()
            private set

        /** T578e: whether a tile on or beside the end's map is still to be built; true where that is not known. */
        fun lacksAtEnd(): Boolean {
            val m = eMap ?: return false
            if (m.zoom < PartitionedGraphBuild.ZOOM) return true
            val by = m.zoom - PartitionedGraphBuild.ZOOM
            val blocks = HashSet<Pair<Int, Int>>()
            for (id in m.tiles) TileIds.toZxy(id).let { blocks += (it.x shr by) to (it.y shr by) }
            return blocks.any { (x, y) -> (-1..1).any { dy -> (-1..1).any { dx -> m.pieces.lacks(x + dx, y + dy) } } }
        }

        private var settled = 0

        /** T578d: [search], or a failure for want of memory ([fits]); that one asks for no more pieces, which would need more of it. */
        fun run(name: String, ids: UuidGenerator, retry: Boolean): RouteResult = try {
            search(name, ids, retry)
        } catch (e: NoRoom) {
            met?.begin()
            RouteResult.Failed(RouteFailure.SEARCH_LIMIT, "not enough free memory for ${e.what}", linkedMapOf("reason" to NO_MEMORY, "expanded" to settled, "needBytes" to e.bytes))
        }

        private fun search(name: String, ids: UuidGenerator, retry: Boolean): RouteResult {
            met?.begin()
            s = (if (sMap != null) snap(sView!!, sMap, fromLat, fromLon) else onB(fromLat, fromLon)) ?: return RouteResult.Failed(RouteFailure.START_OFF_NETWORK,
                if (sMap != null) "no road open to cars within ${d(maxSnapM)} of the start on ${sMap.name}" else "the start is on no downloaded map and more than ${d(straightMaxM)} from the major roads",
                linkedMapOf("maxSnapM" to maxSnapM)).also { failedBefore = it }
            t = (if (eMap != null) snap(eView!!, eMap, toLat, toLon) else onB(toLat, toLon)) ?: return RouteResult.Failed(RouteFailure.END_OFF_NETWORK,
                if (eMap != null) "no road open to cars within ${d(maxSnapM)} of the end on ${eMap.name}" else "the end is on no downloaded map and more than ${d(straightMaxM)} from the major roads",
                linkedMapOf("maxSnapM" to maxSnapM)).also { failedBefore = it }
            if (sMap != null) destinationZone(s)
            if (eMap != null) destinationZone(t)
            grow(2)
            buildExits()
            distA[START] = 0.0
            heap.push(potential(START), START)
            while (heap.size > 0) {
                val u = heap.pop()
                if (closed[u]) continue
                closed[u] = true
                if (u == GOAL) break
                if (++settled > maxSettled) return RouteResult.Failed(RouteFailure.SEARCH_LIMIT,
                    "no route found within the search limit ($maxSettled junctions settled) across the major roads",
                    linkedMapOf("expanded" to settled, "maxSettled" to maxSettled)).also { met?.limit() }
                expand(u)
            }
            if (distA[GOAL] == Double.POSITIVE_INFINITY) {
                met?.limit() // T578d: any of them may join the two
                return RouteResult.Failed(
                    RouteFailure.NOT_CONNECTED,
                    "no route across the major roads joins ${if (sMap?.name == eMap?.name) "the two ends" else "${sMap?.name ?: NO_MAP} and ${eMap?.name ?: NO_MAP}"}" + when {
                        entries == 0 && exitCount == 0 && sMap?.name == eMap?.name -> ": the map has no major road within ${d(connectorM)} of the major roads outside it" // T613
                        entries == 0 && exitCount == 0 -> ": neither map has a major road within ${d(connectorM)} of the major roads outside it"
                        entries == 0 -> ": the start's map has no major road within ${d(connectorM)} of the major roads outside it"
                        exitCount == 0 -> ": the end's map has no major road within ${d(connectorM)} of the major roads outside it"
                        else -> ""
                    },
                    linkedMapOf("expanded" to settled, "entries" to entries, "exits" to exitCount, "straight" to retry),
                )
            }
            met?.found(distA[GOAL])
            // The steps, end to start, then turned round.
            val chunks = ArrayList<List<JStep>>()
            val hands = ArrayList<Handover>()
            var v = GOAL
            while (v != START) {
                val h = how[v]
                val chunk: List<JStep> = when {
                    h >= 0 -> {
                        val bl = block(v); val e = h shr 1; val rev = h and 1 == 1
                        listOf(JStep.Edge(basePiece[bl], e, if (rev) 1.0 else 0.0, if (rev) 0.0 else 1.0, if (basePhase[bl] == 1) RouteLayer.ROADS else RouteLayer.DETAIL))
                    }
                    h == -1 -> emptyList()
                    h == -2 || h == -3 -> listOf(JStep.Edge(s.piece, s.snap.edge, s.snap.fraction, if (h == -2) 0.0 else 1.0, RouteLayer.DETAIL))
                    h == -4 || h == -5 -> listOf(JStep.Edge(t.piece, t.snap.edge, if (h == -4) 0.0 else 1.0, t.snap.fraction, RouteLayer.DETAIL))
                    else -> {
                        val li = LINK - h
                        linkHandover[li]?.let { hands += it }
                        directEntry[li]?.let { hands += it }
                        links[li]
                    }
                }
                chunks += chunk
                v = parent[v]
            }
            chunks.reverse()
            hands.sortBy { if (it.side == "out") 0 else 1 }
            val steps = chunks.flatten()
            // Each B edge used once, never travelled back (the rule; checked here for the report).
            val bUsed = steps.filterIsInstance<JStep.Edge>().filter { it.layer == RouteLayer.ROADS && it.f0 != it.f1 }.map { it.e }
            val uTurn = bUsed.size != bUsed.toSet().size
            val join = RouteJoin(sMap?.name ?: NO_MAP, eMap?.name ?: NO_MAP, hands, bUsed.size, uTurn, entriesTried, entries, exitCount, retry, endRoads)
            val rs = ArrayList<TileRouter.Step>(steps.size)
            val layerOf = HashMap<TileRouter.Step, RouteLayer>()
            for (st in steps) {
                val step = when (st) {
                    is JStep.Edge -> if (st.f0 == st.f1) null else TileRouter.Step(st.piece, st.e, st.f0, st.f1)
                    is JStep.Line -> connector(st)
                } ?: continue
                rs += step
                layerOf[step] = when (st) { is JStep.Edge -> st.layer; is JStep.Line -> st.layer }
            }
            val sRouter = sMap?.let { router(it) }
            val eRouter = eMap?.let { router(it) }
            val junctions = JunctionSource { lon, lat, mode -> sRouter?.junction(lon, lat, mode) ?: eRouter?.junction(lon, lat, mode) }
            val planner = sRouter ?: eRouter ?: TileRouter(WholeGraph(b), maxSettled = maxSettled, units = units, roadNames = roadNames)
            val memory = linkedMapOf<String, Any?>("searchNodes" to size, "bNodes" to b.nodeCount, "graphBytes" to basePiece.distinct().sumOf { it.graph.approxBytes() })
            return RouteResult.Found(planner.plan(model, rs, distA[GOAL], s, t, settled, name, ids, memory,
                layerOf = { layerOf[it] ?: RouteLayer.DETAIL }, junctionSource = junctions, join = join))
        }

        /**
         * T465: an end on no map as an end of the search: its own point, on the B edge nearest to it within the straight
         * connector's reach (the edge names the end in the plan); null when B is farther.
         */
        private fun onB(lat: Double, lon: Double): TileRouter.End? {
            val pr = bIdx.project(lat, lon, straightMaxM) ?: return null
            return TileRouter.End(bPiece, EdgeSnap(pr.e, 0, pr.frac, lat, lon, 0.0))
        }

        /** A connector as a step on a one-line graph of its own (class minor at [CONNECTOR_KMH], so the plan times it so). */
        private fun connector(l: JStep.Line): TileRouter.Step? {
            if (TrackStats.distanceM(l.lat0, l.lon0, l.lat1, l.lon1) < 0.5) return null
            val attrs = WayAttrs(WayClass.MINOR, Surface.PAVED, maxspeedKmh = CONNECTOR_KMH.toInt())
            val g = RoutingGraphBuilder().build(listOf(WayLine.of(attrs, l.lat0 to l.lon0, l.lat1 to l.lon1)), CONNECTOR_SOURCE)
            if (g.edgeCount != 1) return null
            val piece = WholeGraph(g).pieces(0, 0).single()
            val fromFirst = TrackStats.distanceM(g.nodeLat[g.edgeFrom[0]] / E6, g.nodeLon[g.edgeFrom[0]] / E6, l.lat0, l.lon0) <
                TrackStats.distanceM(g.nodeLat[g.edgeTo[0]] / E6, g.nodeLon[g.edgeTo[0]] / E6, l.lat0, l.lon0)
            return if (fromFirst) TileRouter.Step(piece, 0, 0.0, 1.0) else TileRouter.Step(piece, 0, 1.0, 0.0)
        }
    }

    /** A binary min-heap of (priority, node) with lazy deletion. */
    private class MinHeap {
        private var pri = DoubleArray(256)
        private var node = IntArray(256)
        var size = 0
            private set

        fun push(p: Double, v: Int) {
            if (size == pri.size) { pri = pri.copyOf(size * 2); node = node.copyOf(size * 2) }
            var i = size++
            while (i > 0) {
                val up = (i - 1) / 2
                if (pri[up] <= p) break
                pri[i] = pri[up]; node[i] = node[up]
                i = up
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

    companion object {
        /** T578d: `reason` in the details of a failure for want of memory ([fits]). */
        const val NO_MEMORY = "memory"

        /**
         * T578d: the heap a piece takes once it is read, with the lists a search derives from it, by the bytes of its file: 222 MB for
         * 72 MB of files, 411 pieces of a map of 3 by 3 degrees, on a PC.
         */
        const val HEAP_PER_FILE_BYTE = 3.1

        /**
         * T578d: the most heap the join's arrays take over what they have while they grow from [old] to [new] junctions, 41 bytes each:
         * they are copied one after the other, so before the last one, of 8 bytes, only that one is there twice.
         */
        internal fun growthBytes(old: Int, new: Int): Long = 41L * new - 33L * old

        /** T578d: whether [r] failed for want of memory. */
        fun short(r: RouteResult): Boolean = r is RouteResult.Failed && r.details["reason"] == NO_MEMORY

        /** ADR 0073: how far a transition's connector may reach from an A node to B. */
        const val CONNECTOR_M = 150.0
        /** ADR 0073: the most a transition may turn between the A heading and the B direction. */
        const val MAX_ANGLE_DEG = 90.0
        /** ADR 0073: connectors (a transition's and the straight fallback) cost their length at this speed. */
        const val CONNECTOR_KMH = 50.0
        /** ADR 0073: the farthest the straight fallback reaches from a map to B (the end disc's largest radius). */
        const val STRAIGHT_MAX_M = EndDiscs.MAX_M
        /** The straight fallback leaves a map from A nodes this close to the edge of its tiles. */
        const val STRAIGHT_EDGE_M = 300.0
        /** The coordinator's ruling on ADR 0073's 2a trigger (T435): how far a map-edge transition's connector may reach to B. */
        const val EDGE_CONNECTOR_M = 5_000.0
        /** How far ahead of a map-edge node (along its road) the held tiles must have ended: the road leaves the map there. */
        const val LEAVES_M = 5.0

        private const val START = 0
        private const val GOAL = 1
        private const val LINK = -10
        /** T578e: how a junction was come to over a missing tile, and the first phase of those tiles themselves. */
        private const val HOPED = -6
        private const val HOLE = 3

        /** T578e: the cost of a metre in a straight line over a missing tile, by the least a metre can cost: a road of some 50 km/h. */
        private const val HOPE_WEIGHT = 2.0

        /** T578e: how close together the points of a major road are that are asked which tile they lie in. */
        private const val OVER_STEP_M = 2_000.0

        /** T578e: the part of its cost by which a way over missing pieces has to better the route found. */
        private const val LEAST_HOPED = 1e-6

        private fun blockX(lon: Double): Int = floor(WebMercator.lonToX(lon, PartitionedGraphBuild.ZOOM)).toInt()
        private fun blockY(lat: Double): Int = floor(WebMercator.latToY(lat, PartitionedGraphBuild.ZOOM)).toInt()
        private const val CELL_M = 1_000.0
        private const val CLIP_STEP_M = 20.0
        private const val E6 = 1e6
        /** T465: the name of an end on no map in the join's report. */
        const val NO_MAP = "no map"
        private val CONNECTOR_SOURCE = GraphSource("connector", "connector", "", 14, 0, drive = true)

        /** The angle between two headings, 0 to 180 degrees. */
        fun angle(a: Double, b: Double): Double = abs(((a - b) % 360 + 540) % 360 - 180)
    }
}

private const val M_PER_DEG = 111_195.0
