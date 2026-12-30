package io.github.jasondorjeshort.dystopo.app.routing

import android.os.SystemClock
import android.util.Log
import io.github.jasondorjeshort.dystopo.app.DystopoApp
import io.github.jasondorjeshort.dystopo.app.online.HeapGuard
import io.github.jasondorjeshort.dystopo.model.UuidGenerator
import io.github.jasondorjeshort.dystopo.render.ContourUnits
import io.github.jasondorjeshort.dystopo.render.UnitFormat
import io.github.jasondorjeshort.dystopo.routing.DetailLayer
import io.github.jasondorjeshort.dystopo.routing.GraphTileArchive
import io.github.jasondorjeshort.dystopo.routing.GraphTileCache
import io.github.jasondorjeshort.dystopo.routing.JoinedRouter
import io.github.jasondorjeshort.dystopo.routing.MetGaps
import io.github.jasondorjeshort.dystopo.routing.PlanHeap
import io.github.jasondorjeshort.dystopo.routing.PlannedRoute
import io.github.jasondorjeshort.dystopo.routing.RoadsLayer
import io.github.jasondorjeshort.dystopo.routing.RouteFailure
import io.github.jasondorjeshort.dystopo.routing.RouteLayer
import io.github.jasondorjeshort.dystopo.routing.RouteResult
import io.github.jasondorjeshort.dystopo.routing.Router
import io.github.jasondorjeshort.dystopo.routing.RoutingGraph
import io.github.jasondorjeshort.dystopo.routing.RoutingGraphBuilder
import io.github.jasondorjeshort.dystopo.routing.TiledGraph
import io.github.jasondorjeshort.dystopo.routing.TravelMode
import java.util.concurrent.TimeUnit

/**
 * T448 (ADR 0073, task 4's phone half): long routes on the phone, across the major-roads layer B.
 *
 * **Where the join is wired** ([RoutePlanner.router]): after [AreaRouting.select] has named each end's map (a pack's graph, an
 * area's A, an end disc, or none), [of] compares the two ends' maps ([EndMap.key]). When they differ, or an end lies on no map,
 * the route goes through [Joined], a [Router] around the packs' and areas' own router:
 * - a drive whose ends' maps lie apart (their boxes more than [NEAR_M] apart, or an end on no map) goes straight to a
 *   [JoinedRouter] over the two end maps and B; a drive between maps that touch tries the one router over both first (two
 *   neighbouring packs or areas join where their roads meet, in full detail) and the join only when that finds no path;
 * - every other mode keeps the one router (only a drive crosses on B: [JoinedRouter] says so);
 * - B is made on demand ([AreaRouting.Roads.ensure], T434's trigger) and waited for within the plan's wait: still building past
 *   it, the card says [ROADS_BUILDING] ([RoadsBuilding]); refused by the heap guard, [refusedSentence] ([RoadsRefused]); with no
 *   z7 tile held [JoinedRouter] answers [RouteFailure.ROADS_MISSING], the card's [ROADS_MISSING_SENTENCE] and its Get offer.
 * - B is opened as one graph ([GraphTileArchive.whole]) once per B file and kept ([bGraph]).
 *
 * The card's sentences for a joined route are [approximateLines] (pure, `LongRoutesTest`). `GET /route/status` `longRoutes` is
 * [json]: the last join's maps, whether it went straight to the join, the B open and route times, and [lastFootAcross].
 *
 * T465 (the owner's report on v0.1.54: a route across the country "took about 20 seconds then failed" with the end-disc line):
 * a new route opens in the activity's mode (T263; on foot by default, so Hike), and only a drive crosses between maps. A walk,
 * hike or bike route whose ends lie on maps that do not touch, or with an end on no map away from the other's, is refused by
 * [footAcross] before any graph is measured or built ([RoutePlanner.plan] reads each end's map from the packs' boxes and
 * [AreaRouting.areaAt] alone), with [footAcrossSentence] and the card's "Plan as a drive" ([offersDrive]), which re-plans the
 * same ends as a drive (the Drive chip's tap).
 *
 * T578b: whether two ends hang together is asked of the ground and not of two maps' boxes: over routing pieces, whether blocks with a
 * piece lead from one end to the other ([RouteBlocks.chain], `connected` in [of]), so a third map between two others joins them and a
 * hole parts them; before any piece is looked at ([footAcross]), whether held blocks do. An end's detail is the pieces that hang
 * together with it ([pieceMap]).
 */
object LongRoutes {
    /** One end's detailed map: [key] tells two ends on one map apart; [box] (west, south, east, north); [layer] for the join. */
    class EndMap(val key: String, val box: DoubleArray, val layer: () -> DetailLayer?)

    /** Maps whose boxes come this close are neighbours: the one router over both is tried first. */
    const val NEAR_M = 1_000.0

    @Volatile private var bMemo: Pair<GraphTileArchive, RoutingGraph>? = null
    @Volatile private var bOpenMs: Long? = null

    /** B as one graph, opened once per B file ([GraphTileArchive.whole]). */
    fun bGraph(a: GraphTileArchive): RoutingGraph = synchronized(this) {
        bMemo?.takeIf { it.first === a }?.second ?: run {
            val t0 = SystemClock.elapsedRealtime()
            a.whole().also { g -> bMemo = a to g; bOpenMs = SystemClock.elapsedRealtime() - t0; Log.i(RoutePlanner.TAG, "B opened: ${g.nodeCount} nodes in $bOpenMs ms") }
        }
    }

    /** B is still being built past the plan's wait. */
    class RoadsBuilding(val state: AreaRouting.Roads.State) : Exception(ROADS_BUILDING)

    /** The heap guard refused B (ADR 0073, Refusals): [needBytes] the estimate it could not fit. */
    class RoadsRefused(val needBytes: Long?) : Exception("roads_refused")

    @Volatile var last: Map<String, Any?>? = null
        private set

    /**
     * The router for a route between [ends] whose detail is [maps] (one per end, null for none) and whose holders are [holders] (`pack:<name>`,
     * `area:<id>`): [local] when both ends lie on one map in one piece, else [Joined]. T578b: [connected]: routing pieces lead from one end
     * to the other; without them (a disc, an area read above z11) two maps that come near each other may join. T578d: [met]: [local]'s own
     * account of the pieces a search came to, which the join's search then keeps.
     */
    fun of(local: Router, ends: List<Pair<Double, Double>>, maps: List<EndMap?>, holders: List<String?>, connected: Boolean, waitUntil: Long, met: MetGaps? = null, heap: PlanHeap = heap()): Router {
        if (ends.size != 2 || maps.size != 2) return local
        val (a, b) = maps
        return when (joins(maps.map { it?.key }, holders, connected) { near(a!!.box, b!!.box, NEAR_M) }) {
            Join.ONE -> local
            Join.AREA -> SameArea(local, ends, waitUntil, heap) // T472
            Join.BESIDE -> Joined(local, maps, apart = false, waitUntil, met, heap)
            Join.APART -> Joined(local, maps, apart = true, waitUntil, met, heap)
        }
    }

    /** What [of] does: the one router alone; the same with an area's fallback; the one router, then the major roads; the major roads. */
    enum class Join { ONE, AREA, BESIDE, APART }

    /**
     * Pure (`LongRoutesTest`), T578b: [maps]: each end's detail ([EndMap.key]), null on no map; [near]: where one of them is no pieces,
     * whether their boxes come within [NEAR_M] of each other.
     */
    fun joins(maps: List<String?>, holders: List<String?>, connected: Boolean, near: () -> Boolean): Join {
        val (a, b) = maps
        if (a == null || b == null) return Join.APART
        if (a.startsWith(PIECES_KEY) && b.startsWith(PIECES_KEY)) return when {
            !connected -> Join.APART
            holders[0] == null || holders[0] != holders[1] -> Join.BESIDE
            else -> if (holders[0]!!.startsWith(AREA_KEY)) Join.AREA else Join.ONE
        }
        return if (a == b) { if (a.startsWith(AREA_KEY)) Join.AREA else Join.ONE } else if (near()) Join.BESIDE else Join.APART
    }

    /** Whether boxes [a] and [b] (west, south, east, north) come within [m] metres. */
    fun near(a: DoubleArray, b: DoubleArray, m: Double): Boolean {
        val lat = (a[1] + a[3] + b[1] + b[3]) / 4
        val dLat = m / 111_195.0
        val dLon = m / (111_195.0 * Math.cos(Math.toRadians(lat)).coerceAtLeast(0.01))
        return a[0] - dLon <= b[2] && b[0] - dLon <= a[2] && a[1] - dLat <= b[3] && b[1] - dLat <= a[3]
    }

    /** T578d: of each end, whether its detail is routing [pieces], so that those still to be built can better the route there. T578e: [hope]: the way there could be over them. */
    class Pieces(val pieces: List<Boolean>, val hope: MetGaps.Hope? = null)

    /** T578e: the drives, each with its cost, for which no way over missing pieces was found that is better: with the same ground none is looked for again. */
    private val hopeless = DrivesSettled(RoutePlanner::sameGround)

    /** T578e, pure (`RoutesOnUseTest`): [drive], answered by [r], is one of [of] where the second search made for it says that no piece can help ([MetGaps.Hope.none]). */
    internal fun noteHope(of: DrivesSettled, drive: Any, r: RouteResult, hope: MetGaps.Hope?, ground: Any?, pieces: Int) {
        if (hope?.none(r) == true) of.note(drive, true, ground, pieces)
    }

    /** The join around the packs' and areas' own router (see the object comment). */
    class Joined(private val local: Router, private val maps: List<EndMap?>, val apart: Boolean, private val waitUntil: Long, val met: MetGaps? = null, private val heap: PlanHeap = heap()) : Router by local {
        /** T578d: whether the last route was asked of the major roads, and not answered by [local]. */
        @Volatile var crossed = false
            private set

        /** T578d: what the drive's next round is told of its pieces ([RouteStop.joined]). */
        val pieces: Pieces get() = Pieces(maps.map { it?.key?.startsWith(PIECES_KEY) == true }, met?.hope)

        override fun route(
            fromLat: Double, fromLon: Double, toLat: Double, toLon: Double, mode: TravelMode, maxSnapM: Double, name: String, ids: UuidGenerator,
        ): RouteResult {
            crossed = false
            if (mode != TravelMode.DRIVE) return local.route(fromLat, fromLon, toLat, toLon, mode, maxSnapM, name, ids)
            val t0 = SystemClock.elapsedRealtime()
            var tried: RouteResult.Failed? = null
            if (!apart) {
                val r = local.route(fromLat, fromLon, toLat, toLon, mode, maxSnapM, name, ids)
                if (r is RouteResult.Found) { note("local", t0, null, r); return r }
                r as RouteResult.Failed
                if (r.reason != RouteFailure.NOT_CONNECTED && r.reason != RouteFailure.SEARCH_LIMIT) return r
                tried = r
            }
            val details = maps.filterNotNull().distinctBy { it.key }.mapNotNull { it.layer() }
            val roads = roadsGraph()
            val ground = RoutePlanner.standing()
            val there = RoutePieces.store.count()
            fun hopeKey(r: RouteResult): Any = listOf(fromLat, fromLon, toLat, toLon, (r as? RouteResult.Found)?.plan?.cost)
            val joined = JoinedRouter(details, roads, io.github.jasondorjeshort.dystopo.app.AppSettings.units, roadNames = RoutePlanner::roadNames, met = met, fits = heap::fits, hoping = { !hopeless.has(hopeKey(it), ground, there) }) // T476, T578d, T578e
            val t1 = SystemClock.elapsedRealtime()
            crossed = true
            val r = held(::free) { joined.route(fromLat, fromLon, toLat, toLon, mode, maxSnapM, name, ids) } // T578d: a failure, and its note
            noteHope(hopeless, hopeKey(r), r, met?.hope, ground, there) // T578e
            note(if (apart) "joined" else "joined-after-local", t0, t1, r, details, tried)
            return r
        }

        /** B for this route: made or read now (T434's trigger), waited for until the plan's deadline; null with no z7 tile held. */
        private fun roadsGraph(): RoutingGraph? {
            val app = DystopoApp.instance
            val s = AreaRouting.Roads.ensure(app) ?: return null
            val left = waitUntil - SystemClock.elapsedRealtime()
            if (s.busy && left > 0) s.finished.await(left, TimeUnit.MILLISECONDS)
            return when {
                s.status == "ready" -> s.archive?.let { bGraph(it) }
                s.status == "refused" -> throw RoadsRefused(s.size?.estimateBytes)
                s.busy -> throw RoadsBuilding(s)
                else -> null // error: the join answers ROADS_MISSING; the status names the error
            }
        }

        private fun note(how: String, t0: Long, t1: Long?, r: RouteResult, details: List<DetailLayer> = emptyList(), tried: RouteResult.Failed? = null) {
            val now = SystemClock.elapsedRealtime()
            last = linkedMapOf(
                "how" to how, "apart" to apart, "maps" to maps.map { it?.key }, "details" to details.map { it.toString() },
                "localFailure" to tried?.reason?.code, "bOpenMs" to bOpenMs, "prepMs" to t1?.let { it - t0 }, "routeMs" to now - (t1 ?: t0),
                "result" to when (r) { is RouteResult.Found -> "found"; is RouteResult.Failed -> r.reason.code },
                "layers" to (r as? RouteResult.Found)?.plan?.layers?.map { it.json() }, "join" to (r as? RouteResult.Found)?.plan?.join?.json(),
                "hope" to t1?.let { met?.hope }?.let { h -> linkedMapOf("cost" to h.cost, "tiles" to h.tiles.size, "settled" to h.settled) }, // T578e
                "room" to t1?.let { heap.json() }, "memoryShort" to short(r), // T578d
            )
        }
    }

    // ---- T472 (item 5): a route on one area's graph past its settle limit ----

    /** [EndMap.key]'s prefix of an area's graph ([AreaRouting.endMap]). */
    const val AREA_KEY = "area:"

    /** The failure's reason code for [AREA_SEARCH_LIMIT] (`GET /route`). */
    const val AREA_SEARCH_LIMIT_REASON = "area-search-limit"

    /** The last fallback ([SameArea]) for `GET /route/status` `longRoutes.areaFallback`. */
    @Volatile var lastAreaFallback: Map<String, Any?>? = null
        private set

    /**
     * T472: both ends on one area's graph (A, read on demand). The search runs on A with the area's settle limit
     * ([AreaRouting.areaMaxSettledNow], set by [RoutePlanner.router]); only a search past it falls back: a drive to the join
     * as before T472 for an area too large to build (a disc around each end, joined on B: [AreaRouting.fallbackEnds], [Joined]),
     * a walk, hike or bike route to [AREA_SEARCH_LIMIT] (reason [AREA_SEARCH_LIMIT_REASON], with "Plan as a drive").
     */
    class SameArea(private val local: Router, private val ends: List<Pair<Double, Double>>, private val waitUntil: Long, private val heap: PlanHeap) : Router by local {
        override fun route(
            fromLat: Double, fromLon: Double, toLat: Double, toLon: Double, mode: TravelMode, maxSnapM: Double, name: String, ids: UuidGenerator,
        ): RouteResult {
            val t0 = SystemClock.elapsedRealtime()
            val r = local.route(fromLat, fromLon, toLat, toLon, mode, maxSnapM, name, ids)
            if (r !is RouteResult.Failed || r.reason != RouteFailure.SEARCH_LIMIT) return r
            val settled = r.details["maxSettled"]
            if (mode != TravelMode.DRIVE) {
                lastAreaFallback = linkedMapOf("mode" to mode.label, "maxSettled" to settled, "fallback" to "sentence", "ms" to SystemClock.elapsedRealtime() - t0)
                return RouteResult.Failed(RouteFailure.SEARCH_LIMIT, AREA_SEARCH_LIMIT, r.details + ("reason" to AREA_SEARCH_LIMIT_REASON))
            }
            val app = DystopoApp.instance
            val area = AreaRouting.sameArea(app, ends) ?: return r
            val discEnds = AreaRouting.fallbackEnds(area, ends)
            val maps = discEnds.map { AreaRouting.endMap(it) }
            if (discEnds.size != 2 || maps.any { it == null }) return r
            val out = Joined(local, maps, apart = true, waitUntil, heap = heap).route(fromLat, fromLon, toLat, toLon, mode, maxSnapM, name, ids)
            lastAreaFallback = linkedMapOf(
                "mode" to mode.label, "maxSettled" to settled, "fallback" to "discs-and-roads", "discs" to discEnds.map { it.disc?.key },
                "result" to when (out) { is RouteResult.Found -> "found"; is RouteResult.Failed -> out.reason.code }, "ms" to SystemClock.elapsedRealtime() - t0,
            )
            return out
        }
    }

    /**
     * T472's line (a new string, ADR 0031): a walk, hike or bike route on one area's graph whose search passed the phone's
     * limit. Only a drive falls back to the major roads.
     */
    const val AREA_SEARCH_LIMIT = "This route is too long to search on foot or by bike on this phone. Plan between closer points, or plan it as a drive"

    /** A map for the join from one graph file [a] whose detail is tiles [tiles] at [zoom]. */
    fun detail(name: String, a: GraphTileArchive, zoom: Int, tiles: Collection<Long>): DetailLayer =
        DetailLayer(name, TiledGraph(listOf(a), RoutePlanner.tileCache), zoom, tiles)

    // ---- T578d: the memory a long drive needs ----

    /**
     * How one plan asks the heap ([PlanHeap]): where too little is free, the pieces read and every cache that refills itself are dropped,
     * once a plan, as that costs the map its tiles; after that only the pieces and the garbage. [RoutePlanner.guardMaxBytes], a test's, is
     * held against each question alone: it shows what a refusal does, not that the heap is read rightly.
     */
    fun heap(): PlanHeap = PlanHeap(
        free = { HeapGuard.Heap.now().let { it.maxBytes - it.usedBytes } },
        collect = { first ->
            RoutePlanner.tileCache.clear()
            if (first) HeapGuard.trim("a long drive") else { System.gc(); System.runFinalization() }
        },
        given = { RoutePlanner.guardMaxBytes },
    )

    /** [router], whose route is a failure for want of memory where it ran out of it ([held]): so a server that is set is asked after it. */
    class Held(private val router: Router, private val free: () -> Unit = LongRoutes::free) : Router by router {
        override fun route(
            fromLat: Double, fromLon: Double, toLat: Double, toLon: Double, mode: TravelMode, maxSnapM: Double, name: String, ids: UuidGenerator,
        ): RouteResult = held(free) { router.route(fromLat, fromLon, toLat, toLon, mode, maxSnapM, name, ids) }
    }

    /** Whether [r] failed for want of memory ([JoinedRouter.fits], [held]). */
    fun short(r: RouteResult): Boolean = JoinedRouter.short(r)

    /** The failure for want of memory, for the card ([MEMORY_SHORT]); [details]: what the search says of it. */
    fun memoryShort(details: Map<String, Any?> = emptyMap()) = RouteResult.Failed(RouteFailure.SEARCH_LIMIT, MEMORY_SHORT, details + ("reason" to JoinedRouter.NO_MEMORY))

    /**
     * [route], and where the memory does not suffice for it a failed route: the search said so, or ran out of it. Then nothing holds any
     * more what it held, and [free] drops what else can be, before anything answers. It is the last net: another thread may meet the full heap too.
     */
    inline fun held(free: () -> Unit, route: () -> RouteResult): RouteResult = try {
        route().let { r -> if (r is RouteResult.Failed && short(r)) memoryShort(r.details) else r }
    } catch (e: OutOfMemoryError) {
        free()
        memoryShort(mapOf("outOfMemory" to true))
    }

    /** What a route that ran out of memory leaves: the pieces read, and every cache that refills itself. */
    fun free() {
        RoutePlanner.tileCache.clear()
        HeapGuard.trim("a route ran out of memory")
    }

    /** [EndMap.key]'s prefix of a detail made of routing pieces. */
    const val PIECES_KEY = "pieces:"

    /** T578b: the map called [name] at an end in [block]: the pieces of [finder] that hang together with it, detailed on the ground held there. T578d: it knows the blocks beside them that are still to be built. T578e: and those with a piece that does not hang together with them yet. */
    fun pieceMap(name: String, box: DoubleArray, finder: PieceFinder, block: List<Square>, cache: () -> GraphTileCache = { RoutePlanner.tileCache }): EndMap = EndMap("$PIECES_KEY${block.firstOrNull()}", box) {
        val group = RouteBlocks.group(block, has = finder::has)
        DetailLayer(name, TiledGraph(
            emptyList(), cache(), find = { x, y -> if (Square(x, y) in group) finder(x, y) else null }, lacking = { x, y -> finder.at(Square(x, y)).let { it.missing || it.held && it.file != null && Square(x, y) !in group } },
        ), RoutingGraphBuilder.MAX_ZOOM, group.flatMap(finder::ground))
    }

    /** `GET /route/status` `longRoutes`. */
    fun json(): Map<String, Any?> = linkedMapOf("last" to last, "bOpenMs" to bOpenMs, "bNodes" to bMemo?.second?.nodeCount, "nearM" to NEAR_M, "footAcross" to lastFootAcross, "areaFallback" to lastAreaFallback) // T472

    // ---- T465: walks, hikes and bike routes between maps ----

    /** The key of an end on no map with held ground within [NEAR_M] of it: it may still snap onto its paths. */
    const val BESIDE = "beside"

    /** The failure's reason code for [footAcrossSentence] (`GET /route`, the card's "Plan as a drive"). */
    const val DRIVE_ONLY_REASON = "drive-only"

    /** The last refusal by [footAcross] (`GET /route/status` `longRoutes.footAcross`). */
    @Volatile var lastFootAcross: Map<String, Any?>? = null

    /**
     * Pure (`LongRoutesTest`): the failure for a route in [mode] between [ends] whose maps are [keys] (one per end: `pack:<name>`,
     * `area:<id>`, [BESIDE], null for none) that no router can plan, or null to plan it: never for a drive or a line; for a walk, hike
     * or bike route when the two ends are on different maps and no held ground leads from one to the other ([meet], T578b), or one end
     * is on no map. Both on no map: null (the planner's own failure says there is no map).
     */
    fun footAcross(mode: TravelMode, ends: List<Pair<Double, Double>>, keys: List<String?>, units: ContourUnits, meet: () -> Boolean): RouteResult.Failed? {
        if (mode == TravelMode.DRIVE || mode == TravelMode.CROW || ends.size != 2 || keys.size != 2) return null
        val (a, b) = keys
        if (a == null && b == null) return null
        if (a != null && b != null && (a == b && a != BESIDE || meet())) return null
        val apartM = io.github.jasondorjeshort.dystopo.gpx.TrackStats.distanceM(ends[0].first, ends[0].second, ends[1].first, ends[1].second)
        val noMap = when { a == null -> "start"; b == null -> "end"; else -> null }
        return RouteResult.Failed(
            RouteFailure.NOT_CONNECTED, footAcrossSentence(noMap, apartM, units),
            linkedMapOf("reason" to DRIVE_ONLY_REASON, "maps" to keys, "apartM" to Math.round(apartM).toDouble()),
        )
    }

    /**
     * T465's line (a new string, ADR 0031): both ends on maps ([noMap] null) "Walks, hikes and bike routes stay on one downloaded
     * map, and these ends are on two maps 1,180 km apart. Plan it as a drive to cross between them on the major roads."; an end
     * on no map ("start" or "end") "Walks, hikes and bike routes stay on one downloaded map, and the end is on none, 610 km from
     * the start. Plan it as a drive to reach it on the major roads."
     */
    fun footAcrossSentence(noMap: String?, apartM: Double, units: ContourUnits): String {
        val km = UnitFormat.distance(apartM, units)
        return "Walks, hikes and bike routes stay on one downloaded map, and " + if (noMap == null) {
            "these ends are on two maps $km apart. Plan it as a drive to cross between them on the major roads."
        } else {
            "the $noMap is on none, $km from the ${if (noMap == "end") "start" else "end"}. Plan it as a drive to reach it on the major roads."
        }
    }

    /** The failure's reason code once the build it waited for has ended without a graph ([notBuilt]). */
    const val NOT_BUILT_REASON = "area-not-built"

    /** T614, pure (`LongRoutesTest`): [f] with [line], once the build it waited for has ended [how] (`ended` in its details). */
    fun notBuilt(f: RouteResult.Failed, line: String, how: GraphBuilds.End): RouteResult.Failed =
        f.copy(message = line, details = f.details + mapOf("reason" to NOT_BUILT_REASON, "ended" to how.name.lowercase()))

    /**
     * Pure: whether a failed route's card offers "Plan as a drive": not a drive, failed because only a drive crosses ([DRIVE_ONLY_REASON],
     * end discs apart). T614: or because the memory was refused, where its line names the drive ([refusedWayOut]).
     */
    fun offersDrive(mode: TravelMode, failure: RouteResult.Failed?): Boolean =
        failure != null && mode != TravelMode.DRIVE && failure.details["reason"].let {
            it == DRIVE_ONLY_REASON || it == AreaRouting.DISCS_APART_REASON || it == AREA_SEARCH_LIMIT_REASON || // T472
                it == NOT_BUILT_REASON && failure.details["ended"] == "refused" && refusedWayOut(mode, failure.reason) == PLAN_CLOSER_OR_DRIVE
        }

    /** T465: the card's action (a new string, ADR 0031): the same ends planned as a drive, as the Drive chip's tap does. */
    const val PLAN_AS_DRIVE = "Plan as a drive"

    // ---- The card's words (ADR 0073, What the user sees; ADR 0031: built in alpha, listed for the owner) ----

    /**
     * The card's lines for a joined route [p] (empty for any other): "Detailed for the first 12 km and the last 8 km. In between,
     * major roads from a coarse map: distance and time are approximate.", then for each straight fallback "The start is 11.7 km
     * from the nearest major road on this map; that stretch is a straight line." and for each map-edge connector [edgeSentence].
     */
    fun approximateLines(p: PlannedRoute, units: ContourUnits): List<String> {
        if (p.layers.none { it.layer.approximate }) return emptyList()
        val out = ArrayList<String>()
        val firstM = p.layers.takeWhile { it.layer == RouteLayer.DETAIL }.sumOf { it.distanceM }
        val lastM = p.layers.takeLastWhile { it.layer == RouteLayer.DETAIL }.sumOf { it.distanceM }
        if (p.layers.any { it.layer == RouteLayer.ROADS }) out += detailedSentence(firstM, lastM, units)
        // From the spans (a restored or a kept route has no join report): a connector before B is the start's, after it the end's.
        val firstB = p.layers.indexOfFirst { it.layer == RouteLayer.ROADS }
        for ((i, sp) in p.layers.withIndex()) when (sp.layer) {
            RouteLayer.STRAIGHT -> {
                val start = firstB < 0 || i < firstB
                // T465: an end on no map (the join's report names it; a restored route has none and keeps the map's sentence).
                val noMap = p.join?.let { j -> (if (start) j.startMap else j.endMap) == JoinedRouter.NO_MAP } == true
                out += if (noMap) noMapSentence(start, sp.distanceM, units) else straightSentence(start, sp.distanceM, units)
            }
            RouteLayer.EDGE -> out += edgeSentence(firstB < 0 || i < firstB, sp.distanceM, units)
            else -> {}
        }
        return out
    }

    /** ADR 0073's sentence; an end with no detailed stretch (a connector from its first point) is left out of it. */
    fun detailedSentence(firstM: Double, lastM: Double, units: ContourUnits): String {
        val f = firstM.takeIf { it >= 1 }?.let { "the first ${UnitFormat.distance(it, units)}" }
        val l = lastM.takeIf { it >= 1 }?.let { "the last ${UnitFormat.distance(it, units)}" }
        val head = listOfNotNull(f, l).takeIf { it.isNotEmpty() }?.joinToString(" and ", "Detailed for ", ". ") ?: ""
        return head + "In between, major roads from a coarse map: distance and time are approximate."
    }

    /** ADR 0073's fallback sentence. */
    fun straightSentence(start: Boolean, m: Double, units: ContourUnits): String =
        "The ${if (start) "start" else "end"} is ${UnitFormat.distance(m, units)} from the nearest major road on this map; that stretch is a straight line."

    /** T465's sentence for an end on no map (a new string, ADR 0031; ADR 0073 as amended 2026-12-05). */
    fun noMapSentence(start: Boolean, m: Double, units: ContourUnits): String =
        "No map is downloaded at the ${if (start) "start" else "end"}; the ${UnitFormat.distance(m, units)} from it to the nearest major road is a straight line."

    /** T448's sentence for a map-edge connector (a new string, ADR 0031): the road beyond the map is not held. */
    fun edgeSentence(start: Boolean, m: Double, units: ContourUnits): String =
        "Past the edge of the downloaded map at the ${if (start) "start" else "end"} the road is not on this phone; " +
            "that ${UnitFormat.distance(m, units)} to the nearest major road is a straight line."

    /** ADR 0073: B's refusal ("Long routes need about <n> MB of memory the phone does not have free now. Close other apps and try again."). */
    fun refusedSentence(needBytes: Long?): String =
        "Long routes need about ${needBytes?.let { Math.round(it / 1_048_576.0) }?.coerceAtLeast(1) ?: "more"} MB of memory the phone does not have free now. Close other apps and try again."

    /** ADR 0073: offline with no roads row. */
    const val ROADS_MISSING_SENTENCE = "Long routes need the major roads between here and there. Get them in Offline maps."

    /** T448 (a new string): B still being built past the plan's wait. */
    const val ROADS_BUILDING = "The major roads for long routes are still being prepared; try again in a moment"

    /** T448: the card's Get offer, ADR 0073's "Roads for long routes: Get (about 28 MB)". */
    fun offerLine(bytes: Long): String = "Roads for long routes: " + io.github.jasondorjeshort.dystopo.app.areas.OfflineMapList.roadsGet(bytes)

    /**
     * Whether the card offers the roads (T434's state [s]): a Get would fetch something, and the route failed for want of B or
     * at an end no map holds (a route that leaves the areas).
     */
    fun offersGet(s: RoadsLayer.Status?, failure: RouteResult.Failed?): Boolean {
        if (s == null || s.getBytes == null || failure == null) return false
        return failure.reason == RouteFailure.ROADS_MISSING || failure.reason == RouteFailure.START_OFF_NETWORK || failure.reason == RouteFailure.END_OFF_NETWORK ||
            failure.reason == RouteFailure.EMPTY_GRAPH && failure.details["reason"].let { it == "no-map" || it == "tiles-only" }
    }
}
