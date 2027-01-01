package io.github.jasondorjeshort.dystopo.app.routing

import android.os.Process
import android.util.Log
import io.github.jasondorjeshort.dystopo.app.DystopoApp
import io.github.jasondorjeshort.dystopo.app.Foreground
import io.github.jasondorjeshort.dystopo.app.online.HeapGuard
import io.github.jasondorjeshort.dystopo.geo.WebMercator
import io.github.jasondorjeshort.dystopo.gpx.TrackStats
import io.github.jasondorjeshort.dystopo.render.ContourUnits
import io.github.jasondorjeshort.dystopo.render.UnitFormat
import io.github.jasondorjeshort.dystopo.routing.GraphGone
import io.github.jasondorjeshort.dystopo.routing.MetGaps
import io.github.jasondorjeshort.dystopo.routing.PartitionedGraphBuild
import io.github.jasondorjeshort.dystopo.routing.PieceFile
import io.github.jasondorjeshort.dystopo.routing.PlanHeap
import io.github.jasondorjeshort.dystopo.routing.DrivePreference
import io.github.jasondorjeshort.dystopo.routing.KindReason
import io.github.jasondorjeshort.dystopo.routing.PlannedRoute
import io.github.jasondorjeshort.dystopo.routing.RouteFailure
import io.github.jasondorjeshort.dystopo.routing.RouteResult
import io.github.jasondorjeshort.dystopo.routing.TiledGraph
import io.github.jasondorjeshort.dystopo.routing.TravelMode
import io.github.jasondorjeshort.dystopo.routing.TripKind
import java.net.HttpURLConnection
import java.util.PriorityQueue
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max

/**
 * T578b (ADR 0089 item 11): the routing pieces as a route uses them.
 *
 * - [PieceFinder] gives a route the piece of each block its search comes to: the current one, else the one the block had before its
 *   tiles changed, else the graph from before there were pieces. Nothing is listed or opened beforehand.
 * - [RouteAsk] builds what one route lacks before anything else is built: the blocks at its ends, then those missing on the way
 *   ([RouteBlocks.chain]), under the notification of every other build.
 * - [RouteSteps] is the order it all goes in: plan, build what the search met and could not enter ([MetGaps]), look at what changed,
 *   plan again.
 * - [RouteStop] says where a route that finds no way stops, and why.
 */
object RouteBlocks {
    /** The map block a point lies in. */
    fun at(lat: Double, lon: Double): Square = Square(WebMercator.lonToX(lon, PartitionedGraphBuild.ZOOM).toInt(), WebMercator.latToY(lat, PartitionedGraphBuild.ZOOM).toInt())

    /** The blocks within about [m] metres of a point, its own first. */
    fun near(lat: Double, lon: Double, m: Double): List<Square> {
        val (w, s, e, n) = TiledGraph.around(lat, lon, m)
        return listOf(at(lat, lon), at(n, w), at(n, e), at(s, w), at(s, e)).distinct()
    }

    /** The blocks the line [points] (lat, lon) runs through, in its order. */
    fun along(points: List<Pair<Double, Double>>): Set<Square> {
        val out = LinkedHashSet<Square>()
        var ax = 0.0
        var ay = 0.0
        for ((i, p) in points.withIndex()) {
            val bx = WebMercator.lonToX(p.second, PartitionedGraphBuild.ZOOM)
            val by = WebMercator.latToY(p.first, PartitionedGraphBuild.ZOOM)
            val steps = if (i == 0) 1 else max(1, ceil(max(abs(bx - ax), abs(by - ay)) * 50).toInt())
            for (k in 1..steps) out += if (i == 0) Square(bx.toInt(), by.toInt()) else Square((ax + (bx - ax) * k / steps).toInt(), (ay + (by - ay) * k / steps).toInt())
            ax = bx
            ay = by
        }
        return out
    }

    /** Pure (`RoutesOnUseTest`): whether a download still brings a block on the straight [line] between two ends: [asked] for by its area and not [whole] yet. T620: only those are looked at, up to the first. */
    fun coming(line: Collection<Square>, asked: Set<Square>, whole: (Square) -> Boolean): Boolean = line.any { it in asked && !whole(it) }

    /** The answer of [chain]: the [blocks] in order, empty when there is no way; [gaveUp]: it looked at as many blocks as it may, and does not know. */
    class Chain(val blocks: List<Square>, val gaveUp: Boolean) {
        val found: Boolean get() = blocks.isNotEmpty()
    }

    /** Blocks looked at, at most, for one chain: some 300 km by 300 km at 47 degrees north. */
    const val MOST = 4_000

    /**
     * Pure (`RoutesOnUseTest`): the way from one of [from] to one of [to] over blocks that are [held], each sharing a side with the
     * next: the shortest, a block that has no piece ([has]) counted half as long again, so a short gap is filled and not gone round.
     */
    fun chain(from: List<Square>, to: List<Square>, held: (Square) -> Boolean, has: (Square) -> Boolean = { true }, most: Int = MOST): Chain {
        val goals = to.filter(held).toSet()
        if (goals.isEmpty()) return Chain(emptyList(), false)
        fun left(s: Square) = goals.minOf { abs(it.x - s.x) + abs(it.y - s.y) }.toDouble()
        val cost = HashMap<Square, Double>()
        val before = HashMap<Square, Square?>()
        val done = HashSet<Square>()
        val open = PriorityQueue<Pair<Double, Square>>(compareBy { it.first })
        val known = HashMap<Square, Boolean>()
        fun step(s: Square, by: Square?, c: Double) {
            if (s in done || c >= (cost[s] ?: Double.POSITIVE_INFINITY) || !known.getOrPut(s) { held(s) }) return
            cost[s] = c
            before[s] = by
            open += c + left(s) to s
        }
        for (s in from) step(s, null, 0.0)
        while (true) {
            val s = open.poll()?.second ?: return Chain(emptyList(), false)
            if (!done.add(s)) continue
            if (s in goals) return Chain(generateSequence(s) { before[it] }.toList().reversed(), false)
            if (done.size >= most) return Chain(emptyList(), true)
            for (q in sides(s)) step(q, s, cost.getValue(s) + if (has(q)) 1.0 else 1.5)
        }
    }

    /** What lies between two ends ([way]): whether pieces lead from one to the other, and the [holes] on the short way, held ground with no piece yet. */
    class Way(val connected: Boolean, val holes: List<Square>)

    /**
     * Pure (`RoutesOnUseTest`): the way between blocks [from] and [to] as [at] says they are. The holes are looked for whether or not
     * pieces lead round them: a map's first routes would else keep to what earlier ones left there. [within]: a cheap first answer to
     * whether a block is held at all. One too far to be known counts as connected.
     */
    fun way(from: Square, to: Square, within: (Square) -> Boolean, at: (Square) -> PieceFinder.At): Way {
        val short = chain(listOf(from), listOf(to), { s -> within(s) && at(s).let { it.held && it.road } }, { at(it).file != null })
        val holes = short.blocks.filter { at(it).missing }
        if (short.found && holes.isEmpty()) return Way(true, holes)
        return Way(chain(listOf(from), listOf(to), { within(it) && at(it).file != null }).let { it.found || it.gaveUp }, holes)
    }

    /** What a piece takes to build on a phone, for whether a route waits for those on its way (4.9 s on the emulator, ADR 0089). */
    const val PIECE_MS = 6_000L

    /**
     * Pure (`RoutesOnUseTest`): whether a route waits for the [pieces] on its way before it is planned: when they are built within
     * [leftMs], and always where it has no other way, which only a [drive] has without them, on the major roads.
     */
    fun awaits(drive: Boolean, connected: Boolean, pieces: Int, leftMs: Long): Boolean = !drive && !connected || pieces * PIECE_MS <= leftMs

    /** The blocks with a piece ([has]) that hang together with [from] by their sides, nearest first, at most [most]. */
    fun group(from: List<Square>, most: Int = 1_500, has: (Square) -> Boolean): Set<Square> {
        val out = LinkedHashSet(from.filter(has))
        val open = ArrayDeque(out)
        while (open.isNotEmpty() && out.size < most) for (q in sides(open.removeFirst())) if (out.size < most && q !in out && has(q)) { out += q; open += q }
        return out
    }

    private fun sides(s: Square): List<Square> {
        val n = 1 shl PartitionedGraphBuild.ZOOM
        return listOf(Square((s.x + 1) % n, s.y), Square((s.x + n - 1) % n, s.y), Square(s.x, s.y + 1), Square(s.x, s.y - 1)).filter { it.y in 0 until n }
    }
}

/**
 * T578b: one route's pieces. Asked for a block, it gives the piece that answers there, the same one for as long as the route runs:
 *
 * - none, or the [wide] graph of a map that ends above the blocks' zoom, where no map or area holds a road tile of the block (any
 *   more): a piece outlives the map it was built from, and answers only while the ground is held;
 * - the current piece, where the block's [PickedTiles.stamp] is known: worked out now for the blocks of [checked], for the others
 *   only when it is [known] from before (a stamp costs 23 picks, too much for each block of a long route);
 * - else the piece used there last: of the tiles as they were, or as they still are ([check] tells);
 * - else the piece of a graph from before there were pieces ([olds]).
 *
 * T578d: a stored piece or an old graph's that a search could not read ([broken]) answers nothing from then on: the block is [At.missing] and
 * is built again. Until then it was a hole the route knew nothing of.
 */
class PieceFinder(
    private val store: PieceStore, private val picked: PickedTiles, private val checked: Set<Square>, private val known: (Square) -> String? = { null },
    private val waits: (Square, String) -> Boolean = { _, _ -> false }, private val olds: (Square) -> PieceFile? = { null }, private val wide: (Square) -> PieceFile? = { null },
    private val loading: (Square) -> String? = { null }, private val broken: (PieceFile) -> Boolean = { false },
) : (Int, Int) -> PieceFile? {
    /**
     * What answers in a block: its [file] (null: none), the [key] of a stored piece, whether the ground is [held] and has a [road].
     * [current]: true for a piece of the tiles held now, false for one of the tiles before, null where nobody looked.
     */
    class At(val held: Boolean, val file: PieceFile?, val key: String? = null, val current: Boolean? = null, val road: Boolean = true) {
        /** Held ground with roads and no piece: to be built. */
        val missing: Boolean get() = held && road && file == null
    }

    private val looked = ConcurrentHashMap<Square, At>()

    private companion object {
        /** T578d: held ground whose piece cannot be read. */
        val UNREAD = At(true, null)
    }

    override fun invoke(x: Int, y: Int): PieceFile? = at(Square(x, y)).file

    fun at(s: Square): At = (looked[s] ?: look(s).let { looked.putIfAbsent(s, it) ?: it }).let { a -> if (a.held && a.file != null && broken(a.file)) UNREAD else a }

    fun has(s: Square): Boolean = at(s).file != null
    fun has(lat: Double, lon: Double): Boolean = has(RouteBlocks.at(lat, lon))

    /** The z14 tiles of the ground held in [s] ([PickedTiles.ground]). */
    fun ground(s: Square): List<Long> = picked.ground(s)

    private fun look(s: Square): At {
        if (!picked.holds(s)) return At(false, wide(s))
        val stamp = if (s in checked) picked.stamp(s) else known(s)
        if (stamp != null) {
            if (store.keyAt(s, stamp) == PieceRun.NONE) return At(true, null, current = true, road = false)
            store.current(s, stamp)?.let { return At(true, it.graph, it.key, true) }
        }
        val current = if (stamp == null) null else false
        store.last(s)?.let { return At(true, it.graph, it.key, current) }
        val old = olds(s)
        // Ground with no road in it is no hole: known once a build has read it.
        if (old == null && stamp == null && store.empty(s) && picked.stamp(s)?.let { store.keyAt(s, it) } == PieceRun.NONE) return At(true, null, current = true, road = false)
        return At(true, old, null, current)
    }

    /**
     * What a route that ran through [blocks], or stopped in one, should know: [newer]: some block has a current piece that did not answer, so it is
     * planned again with these blocks checked; [changed]: blocks whose tiles changed since their piece was built; [due]: those of
     * them to be built now, and not left for the next day. [loading]: those the app leaves until the download at work over them ends, by
     * that download's area: each tile that comes changes them again, and would have them built and the route planned once more.
     */
    class Check(val blocks: Collection<Square>, val newer: Boolean, val changed: List<Square>, val due: List<Square>, val loading: Map<Square, String> = emptyMap())

    fun check(blocks: Collection<Square>): Check {
        var newer = false
        val changed = ArrayList<Square>()
        val due = ArrayList<Square>()
        val coming = LinkedHashMap<Square, String>()
        for (s in blocks) {
            val a = at(s)
            if (a.key == null || a.current == true) continue // no stored piece answered there: a hole, or a graph being taken over
            val stamp = picked.stamp(s) ?: continue
            val now = store.current(s, stamp)
            if (now != null) { if (now.key != a.key) newer = true; continue }
            if (store.keyAt(s, stamp) == PieceRun.NONE) { newer = true; continue }
            changed += s
            if (waits(s, stamp)) continue
            val by = loading(s)
            if (by == null) due += s else coming[s] = by
        }
        return Check(blocks, newer, changed, due, coming)
    }
}

/**
 * T578b: the pieces one route needs, built before those of any area or map ([yieldTo]), by one worker of its own. One ask at a
 * time: a later route's replaces it, what is built stays. A Cancel stops it, and its blocks are not asked for again until the user
 * plans a route there ([Asks]).
 *
 * One plan asks several times: for its ends, for its way, for where it stops. To the notification that is one build ([Plan]).
 */
object RouteAsk {
    /** Its id among the builds ([GraphBuilds]). */
    const val ID = "route"

    /** One step of [plan]: these [blocks], in their order. */
    class State(val blocks: List<Square>, val plan: Plan) {
        @Volatile var status = "queued" // queued, waiting, building, paused, ready, refused, cancelled, error
        @Volatile var done = 0
        val total: Int get() = blocks.size
        val busy: Boolean get() = status in BUSY
        @Volatile var cancelled = false
        /** A later route's ask took its place. */
        @Volatile var replaced = false
        val built = AtomicInteger()
        /** The pieces it took over from an older graph. */
        val adopted = AtomicInteger()

        /** T583a: those the server had ready. */
        val fetched = AtomicInteger()

        /**
         * Whether any block has its piece now, whoever made it (an area's own build may be at the same block): else a plan after it would
         * end as the one before. [done] counts no block that was left out.
         */
        val brought: Boolean get() = done > 0
        val finished = CountDownLatch(1)

        /** Has [run] make what [blocks] lack; the answer names those left out, which [done] does not count. */
        fun bring(run: PieceRun): Map<Square, PieceRun.Fault> {
            val lacking = blocks.filter(run::lacks)
            done = total - lacking.size
            status = "building"
            val faults = run.all(null, lacking) { done++ }
            status = if (faults.isNotEmpty() && faults.size == lacking.size) "error" else "ready"
            return faults
        }

        fun json(): Map<String, Any?> = linkedMapOf("status" to status, "done" to done, "of" to total, "built" to built.get(), "fetched" to fetched.get(), "blocks" to blocks.map { "$it" }, "replaced" to replaced,
            "plan" to linkedMapOf("asks" to plan.asks, "done" to plan.done, "of" to plan.total, "busy" to plan.busy))
    }

    private val BUSY = listOf("queued", "waiting", "building", "paused")

    /**
     * All that one plan of a route asks for: one build with one notification, whose count goes on from step to step. It lasts from the
     * first piece asked for until the plan is over ([close]) and the last step has ended. [user]: planned by the user, not again by the app.
     */
    class Plan(val user: Boolean) : GraphBuild {
        @Volatile private var step: State? = null
        @Volatile private var before = 0
        @Volatile private var open = true

        /** The user's Cancel: nothing more is asked for in this plan. */
        @Volatile var cancelled = false

        /** T583a: how long the route bears with a server, over all its steps ([Asks.ask]). */
        @Volatile var patience: PieceAsks.Patience = PieceAsks.Patience.route()
            internal set

        /** The blocks a step was refused the memory for. */
        val refused: MutableSet<Square> = ConcurrentHashMap.newKeySet()

        /** T578d: what its long drives ask before they take more memory. */
        val heap: PlanHeap by lazy { LongRoutes.heap() }

        /** How many steps it asked for. */
        @Volatile var asks = 0
            private set

        internal fun next(s: State) { step?.let { before += it.done }; step = s; asks++ }
        fun close() { open = false }

        override val buildId: String get() = ID
        override val buildName: String get() = ROUTE_ASK_NAME
        override val done: Int get() = before + (step?.done ?: 0)
        override val total: Int get() = before + (step?.total ?: 0)
        override val status: String get() = step.let { s -> if (s?.busy == true) s.status else if (cancelled) "cancelled" else if (busy) "building" else s?.status ?: "ready" }
        override val busy: Boolean get() = step.let { s -> s != null && (s.busy || open && !cancelled && !s.replaced) }
    }

    /**
     * The rules of the asks, apart from the app (`RouteAskTest`): [leftOut] those of some blocks that failed a while ago, [begin]
     * starts the build of a step.
     */
    class Asks(private val leftOut: (Collection<Square>) -> Set<Square>, private val begin: (State) -> Unit) {
        /** The step at work, else the last one. */
        @Volatile var now: State? = null
            private set

        private val declined: MutableSet<Square> = ConcurrentHashMap.newKeySet()

        /** Those there was no memory for: as [declined], left alone until the user plans a route there. */
        private val refused: MutableSet<Square> = ConcurrentHashMap.newKeySet()

        /** T583a: that of the route the user planned last, or of the app's first own plan before there was one: the app's plans after it go on with it. */
        private var patience: PieceAsks.Patience? = null

        fun refuse(blocks: Collection<Square>) { refused += blocks }
        fun refused(s: Square): Boolean = s in refused

        /**
         * Starts building [blocks] in their order, or goes on with the step that has them; null when none is to be built: each failed a
         * while ago, or was cancelled or refused the memory, in this plan or before one the user did not ask for.
         */
        fun ask(blocks: Collection<Square>, plan: Plan): State? {
            if (plan.cancelled) { declined += blocks; return null }
            if (plan.user) {
                val fresh = blocks.filter { it !in plan.refused }.toSet()
                declined.removeAll(fresh)
                refused.removeAll(fresh)
            }
            val out = leftOut(blocks)
            val want = blocks.filter { it !in out && it !in declined && it !in refused }.distinct()
            if (want.isEmpty()) return null
            val s = synchronized(this) {
                patience?.takeUnless { plan.user }?.let { plan.patience = it }
                patience = plan.patience
                val was = now?.takeIf { it.busy }
                if (was != null && !was.cancelled && was.blocks.containsAll(want)) return was
                was?.replaced = true
                State(want, plan).also { plan.next(it); now = it }
            }
            begin(s)
            return s
        }

        /** The user's Cancel; true when a step was at work, or its plan between two. */
        @Synchronized
        fun cancel(): Boolean {
            val s = now?.takeIf { it.busy || it.plan.busy } ?: return false
            if (s.busy) { declined += s.blocks; s.cancelled = true }
            s.plan.cancelled = true
            return true
        }

        /** Another build's stop before each of its pieces: a route's go first. [check] throws when that build is to end. */
        fun yieldTo(pauseMs: Long = 200, check: () -> Unit) {
            while (now?.busy == true) { check(); Thread.sleep(pauseMs) }
        }
    }

    private val asks: Asks = Asks({ RoutePieces.leftOut(DystopoApp.instance, it) }) { s ->
        worker.execute { run(DystopoApp.instance, s) }
        GraphBuilds.askUnlessWatched(ID, "a route")
    }

    /** The step at work, else the last one. */
    val now: State? get() = asks.now

    /** [Asks.ask], [Asks.cancel] and [Asks.yieldTo] of the app's one. */
    fun ask(blocks: Collection<Square>, plan: Plan): State? = asks.ask(blocks, plan)
    fun cancel(): Boolean = asks.cancel()

    /** Whether [s] was refused the memory, and no route the user planned since has asked for it. */
    fun refused(s: Square): Boolean = asks.refused(s)
    fun yieldTo(check: () -> Unit) = asks.yieldTo(check = check)

    private val worker = Executors.newSingleThreadExecutor { r ->
        Thread({ Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND); r.run() }, "dystopo-route-ask").apply { isDaemon = true }
    }

    private class Stopped : Exception("the ask was cancelled or replaced")

    private fun stopPoint(s: State) {
        if (s.cancelled || s.replaced) throw Stopped()
        if (Foreground.workAllowed) return
        val was = s.status
        s.status = "paused"
        Foreground.blockForWork()
        s.status = was
        if (s.cancelled || s.replaced) throw Stopped()
    }

    private fun run(app: DystopoApp, s: State) {
        val t0 = System.nanoTime()
        try {
            val run = RoutePieces.run(app, waits = { _, _ -> false }, work = object : PieceRun.Work { // a block is asked for because the route needs it now
                override fun checkpoint() = stopPoint(s)
                override fun begin(s0: Square) { stopPoint(s); if (AreaRouting.holdMs > 0) Thread.sleep(AreaRouting.holdMs); stopPoint(s) } // T473's test hold
                override fun admit(s0: Square, size: Sizes) { RoutePieces.admit(ROUTE_ASK_NAME, s0, size, false) }
                override fun turn(block: () -> Unit) = HeapGuard.buildTurn(block)
                override fun built(s0: Square, piece: PartitionedGraphBuild.Piece?, ms: Long) { s.built.incrementAndGet(); RoutePieces.noteBuilt(s0, ms) }
                override fun adopted(s0: Square, ms: Long) { s.adopted.incrementAndGet(); RoutePieces.noteAdopted(ms) }
                override fun fetched(s0: Square, ms: Long) { s.fetched.incrementAndGet(); RoutePieces.noteFetched(s0, ms) }
                override val patience get() = s.plan.patience
                override fun again(s0: Square, why: java.io.IOException) = RoutePieces.noteAgain(ROUTE_ASK_NAME, s0, why)
            })
            val faults = s.bring(run)
            Log.i(RoutePlanner.TAG, "routes for a route: ${s.done} of ${s.total} pieces, ${s.built} built, ${s.fetched} from the server, in ${(System.nanoTime() - t0) / 1_000_000} ms" + if (faults.isEmpty()) "" else "; ${faults.keys} left out")
        } catch (_: Stopped) {
            s.status = "cancelled"
            Log.i(RoutePlanner.TAG, "routes for a route: ${if (s.replaced) "another route's come first" else "cancelled"} at ${s.done} of ${s.total} pieces; those built are kept")
        } catch (e: RoutePieces.Refused) {
            s.plan.refused += s.blocks
            asks.refuse(s.blocks)
            s.status = "refused"
            Log.i(RoutePlanner.TAG, "routes for a route: ${e.message}")
        } catch (e: Exception) {
            s.status = "error"
            Log.w(RoutePlanner.TAG, "routes for a route failed", e)
        } finally {
            s.finished.countDown()
            if (now === s) GraphBuilds.ended(ID, GraphBuilds.endOf(s.status) ?: GraphBuilds.End.FAILED)
        }
    }

    /** Waits up to [ms] for [s] to end. */
    fun await(s: State, ms: Long) { if (ms > 0) s.finished.await(ms, TimeUnit.MILLISECONDS) }

    /** `GET /route/status` `ask`. */
    fun json(): Map<String, Any?>? = now?.json()
}

/** T578b: where a route that finds no way stops ([io.github.jasondorjeshort.dystopo.routing.StopPlace]'s details) and why. */
object RouteStop {
    enum class Why(val code: String) {
        /** Held ground goes on there whose routes are being built now. */
        PREPARING("preparing"),

        /** The same, and nobody builds them: cancelled, or more than one plan builds. */
        UNBUILT("unbuilt"),

        /** The same: the phone has not the memory for them, so that planning again helps nothing. */
        REFUSED("refused"),

        /** The same, and its tiles could not be read. */
        UNREAD("unread"),

        /** No map or area holds the ground beyond. */
        EDGE("edge"),

        /** The ground beyond is there: no road or trail goes on. */
        ENDS("ends"),
    }

    /** How near to a block's border a road that stops is taken to stop for what lies beyond it: one drawn at z11 may end that short of its map's edge. */
    const val BORDER_M = 1_000.0

    /** The blocks a failed route may owe to a piece of tiles that changed since: those at its two [ends], and at the place it stops. */
    fun looked(f: RouteResult.Failed, ends: Collection<Square>): Set<Square> {
        val lat = f.details["stopLat"] as? Double
        val lon = f.details["stopLon"] as? Double
        return ends.toSet() + if (lat == null || lon == null) emptyList() else RouteBlocks.near(lat, lon, BORDER_M)
    }

    private fun beyond(lat: Double, lon: Double): List<Square> = RouteBlocks.near(lat, lon, BORDER_M).drop(1)

    /**
     * Pure (`RoutesOnUseTest`): the blocks without a piece that may better [r], the likeliest first, by the search's own account
     * ([met], [MetGaps]): of a route those it met under its cost ([comparable]: the cost is in the measure they were met in); where it
     * found none, or ended at its limit, or a drive had no major roads to go on over, those the ends' roads run into, and [gap].
     * None of any other failure.
     */
    fun gaps(r: RouteResult, met: List<MetGaps.Gap>, comparable: Boolean = true, at: (Square) -> PieceFinder.At): List<Square> = when {
        r is RouteResult.Found -> met.filter { !comparable || it.bound < r.plan.cost }.map { Square(it.x, it.y) }
        (r as RouteResult.Failed).reason in UNJOINED -> (met.map { Square(it.x, it.y) } + gap(r, at)).distinct()
        else -> emptyList()
    }.filter { at(it).missing }

    /**
     * T578c, pure (`RoutesOnUseTest`): every block without a piece that may better the route [r], the likeliest first: [left], by the
     * search's own bound ([MetGaps.left]). Null where that is not known to be all: of a failure; where the bound's own answer was cut
     * short; and of a drive. A drive's bound is that of a motorway all the way, so far more would be built than the drive needs. Of
     * these the next round is what was met ([gaps]).
     */
    fun left(r: RouteResult, gaps: List<Square>, left: () -> List<MetGaps.Gap>?, at: (Square) -> PieceFinder.At): List<Square>? =
        if (r !is RouteResult.Found || r.plan.mode == TravelMode.DRIVE) null
        else left()?.let { all -> (all.map { Square(it.x, it.y) } + gaps).distinct().filter { at(it).missing } }

    /**
     * T578d, pure (`RoutesOnUseTest`): what the next round of the joined drive [r] goes by. Its blocks still to be built are those its line
     * runs through on held ground that hangs together with an end's ([RouteBlocks.group]), in its order, also where it leaves that ground and
     * comes back: a piece counts at an end only where it hangs together with that end's ([LongRoutes.pieceMap]), so the ground of another
     * map halfway would be built in vain. [of]: of each end, whether its detail is pieces at all; T578e: and the way there could be over
     * the pieces still to be built, of which those on the same ground are asked for. That there is no such way is passed on only where it
     * is an answer ([MetGaps.sure]): beside no route or a straight line the drive goes by the other rules.
     */
    fun joined(r: RouteResult, of: LongRoutes.Pieces, at: (Square) -> PieceFinder.At): RouteSteps.Joined {
        fun own(ends: List<Square>, holes: List<Square>): List<Square> {
            if (holes.isEmpty()) return holes
            val own = RouteBlocks.group(ends.filterIndexed { i, _ -> of.pieces[i] }) { at(it).held }
            return holes.filter { it in own }
        }
        val hoped = of.hope?.let { h -> own(h.ends.map { (la, lo) -> RouteBlocks.at(la, lo) }, h.tiles.map { Square(it.first, it.second) }.filter { at(it).missing }) }?.takeIf { it.isNotEmpty() || MetGaps.sure(r) }
        val p = (r as? RouteResult.Found)?.plan ?: return RouteSteps.Joined(false, emptyList(), hoped)
        val way = RouteBlocks.along(p.route.points.map { it.lat to it.lon }).toList()
        return RouteSteps.Joined(p.join?.straight == true, own(listOf(way.first(), way.last()), way.distinct().filter { at(it).missing }), hoped)
    }

    /** T578d, pure (`RoutesOnUseTest`): whether the held blocks that [r] ran through with a piece ([was]) are all still held, with the same piece ([now]). */
    fun stands(r: RouteResult.Found, was: (Square) -> PieceFinder.At, now: (Square) -> PieceFinder.At): Boolean =
        RouteBlocks.along(r.plan.route.points.map { it.lat to it.lon }).all { s ->
            val a = was(s)
            !a.held || a.file == null || now(s).let { b -> b.held && b.file != null && b.key == a.key }
        }

    /** The failures of two ends that are on the network and were not joined: a piece still to be built may join them. */
    val UNJOINED = setOf(RouteFailure.NOT_CONNECTED, RouteFailure.SEARCH_LIMIT, RouteFailure.ROADS_MISSING)

    /**
     * Pure (`RoutesOnUseTest`): whether a block without a piece lies nearer to an end of [r] than the network it was planned on: within
     * [snapM] of the end that is off the network, or nearer than where the route joins it. A better road may lie there.
     */
    fun beside(r: RouteResult, from: Pair<Double, Double>, to: Pair<Double, Double>, snapM: Double, at: (Square) -> PieceFinder.At): Boolean {
        fun lacks(p: Pair<Double, Double>, m: Double) = RouteBlocks.near(p.first, p.second, m).any { at(it).missing }
        return when (r) {
            is RouteResult.Found -> lacks(from, r.plan.start.distanceM) || lacks(to, r.plan.end.distanceM)
            is RouteResult.Failed -> r.reason == RouteFailure.START_OFF_NETWORK && lacks(from, snapM) || r.reason == RouteFailure.END_OFF_NETWORK && lacks(to, snapM)
        }
    }

    /** Pure (`RoutesOnUseTest`): the blocks without a piece just beyond where [f]'s way stops: a road drawn to end short of the border runs into none. */
    fun gap(f: RouteResult.Failed, at: (Square) -> PieceFinder.At): List<Square> {
        if (f.reason != RouteFailure.NOT_CONNECTED) return emptyList()
        return beyond(f.details["stopLat"] as? Double ?: return emptyList(), f.details["stopLon"] as? Double ?: return emptyList()).filter { at(it).missing }
    }

    /** Pure (`RoutesOnUseTest`): why the way stops at the point, by what [at] says of the blocks around it; [leftOut]: those that failed, [refused]: those there was no memory for, [building]: those at work now. [gaps]: the blocks still to be built that the ends' roads run into, wherever ([gaps]). */
    fun why(lat: Double, lon: Double, at: (Square) -> PieceFinder.At, leftOut: (Square) -> Boolean, refused: (Square) -> Boolean, gaps: Collection<Square> = emptyList(), building: (Square) -> Boolean): Why {
        val beyond = beyond(lat, lon).map { it to at(it) }
        return missing((beyond.filter { it.second.missing }.map { it.first } + gaps).distinct(), leftOut, refused, building)
            ?: if (beyond.any { !it.second.held }) Why.EDGE else Why.ENDS
    }

    /** What became of the blocks [missing]; null: there are none. */
    private fun missing(missing: Collection<Square>, leftOut: (Square) -> Boolean, refused: (Square) -> Boolean, building: (Square) -> Boolean): Why? = when {
        missing.isEmpty() -> null
        missing.any(building) -> Why.PREPARING
        missing.all(leftOut) -> Why.UNREAD
        missing.all { leftOut(it) || refused(it) } -> Why.REFUSED
        else -> Why.UNBUILT
    }

    /**
     * Pure (`RoutesOnUseTest`; new strings, ADR 0031): "No way through: the trails and roads from the start stop near Paradise, 3.2 km
     * from the end. The downloaded map ends there." [place]: the nearest name, or the road's; null: none. While part of the map has no
     * routes there may be a way, so it says "No route yet" and what is missing.
     */
    fun sentence(fromStart: Boolean, place: String?, m: Double, why: Why, units: ContourUnits, drive: Boolean): String {
        val ways = if (drive) "roads open to cars" else "trails and roads"
        val where = (place?.let { "near $it, " } ?: "") + UnitFormat.distance(m, units)
        val head = if (why == Why.EDGE || why == Why.ENDS) "No way through" else NO_ROUTE_YET
        return head + (if (fromStart) ": the $ways from the start stop $where from the end." else ": the $ways to the end begin $where from the start.") + tail(why)
    }

    private const val NO_ROUTE_YET = "No route yet"

    private fun tail(why: Why): String = when (why) {
        Why.PREPARING -> " Part of the map is still being prepared."
        Why.UNBUILT -> " Part of the map was not prepared; plan the route again to go on."
        Why.REFUSED -> " Part of the map was not prepared: it needs more memory than this phone has free."
        Why.UNREAD -> " Part of the map could not be read."
        Why.EDGE -> " The downloaded map ends there."
        Why.ENDS -> ""
    }

    /**
     * [f] with [sentence] for its line, where it says where the way stops; any other as it is. [name]: the nearest named place to a point.
     * A search that ended at its limit, or a drive over the major roads (T578d), knows no such place: "No route yet" and why, while there are [gaps].
     */
    fun named(f: RouteResult.Failed, at: (Square) -> PieceFinder.At, leftOut: (Square) -> Boolean, refused: (Square) -> Boolean, building: (Square) -> Boolean, name: (Double, Double) -> String?, units: ContourUnits, drive: Boolean, gaps: Collection<Square> = emptyList()): RouteResult.Failed {
        if (LongRoutes.short(f)) return f // T578d
        if (f.reason == RouteFailure.SEARCH_LIMIT || f.reason == RouteFailure.NOT_CONNECTED && "stopLat" !in f.details) return missing(gaps, leftOut, refused, building)?.let { f.copy(message = "$NO_ROUTE_YET." + tail(it), details = f.details + linkedMapOf("stopWhy" to it.code, "search" to f.message)) } ?: f
        val lat = f.details["stopLat"] as? Double ?: return f
        val lon = f.details["stopLon"] as? Double ?: return f
        val m = f.details["stopM"] as? Double ?: return f
        if (f.reason != RouteFailure.NOT_CONNECTED) return f
        val why = why(lat, lon, at, leftOut, refused, gaps, building)
        val place = name(lat, lon) ?: f.details["stopRoad"] as? String
        return f.copy(message = sentence(f.details["stopSide"] == "start", place, m, why, units, drive), details = f.details + linkedMapOf("stopPlace" to place, "stopWhy" to why.code, "search" to f.message))
    }
}

/**
 * T578b: the order a route is planned in over pieces, apart from the app (`RouteStepsTest`), over a network [N] of the app's:
 *
 * 1. the network, which asks for what the ends and the way lack, and the route on it;
 * 2. the blocks with no piece that the search met ([On.gaps]: they may lead to the end, or better the route), [MOST_GAPS] at a time:
 *    built, and planned again, as long as there are any and a piece came of the last, [MOST_ROUNDS] times at most. A route that was
 *    found is shown meanwhile, unless they are built at once ([On.soon]). T578c: once a round's new pieces have not made the route any
 *    better, all that is left ([On.left]) is one last round, and the route is planned once more ([Last]). Where it is not known what all
 *    of it is, a drive for one, the rounds go on as they were. T578d: a drive over the major roads has rounds of its own, below;
 * 3. a block that has a newer piece than the one that answered: planned once more with that one;
 * 4. no route: the blocks at its ends and at its stop whose tiles changed are built, and it is planned again. When the user planned it
 *    that is whatever they would wait ([PieceStore.waits]), as the trail an end lies on may have come with the change;
 * 5. a route: what changed under it is asked for, and not waited for.
 *
 * What a download at work may change again is not asked for by the app: it is built once that has ended ([Outcome.loading]), and the
 * route planned again then, once.
 *
 * A step still at work when the plan's time is over ends it: the card plans again once that is done. One that is done while the route
 * is searched for without it has it planned again here.
 *
 * [before]: what the plans before this one came to in step 2, when the card plans the same route again.
 *
 * T578d: **the rounds of a drive joined over the major roads** ([Joined]). Its bound filters nothing there: some 1,000 km away every block
 * beside the pieces passes, and each piece that is built takes a little ground from the major roads, which are priced a little under the
 * detail, so a round mostly makes the route dearer whether or not it brought it nearer to the best one. So each round goes by one of three rules:
 *
 * 1. no route, or a straight line in it: the blocks that its search met, the likeliest first;
 * 2. else the blocks still to be built that the route itself runs over: as long as there are any, its cost is not that of its roads;
 * 3. else the likeliest that its search met. Two routes that both run on what is built are compared: when the round has not made it
 *    any cheaper the rounds are over, and the route has no line on its card. When it has, or while it is under 1 or 2 again, they go on.
 *
 * A round that ends without a route takes none away: the one found before is the answer and stays on the card, and the rounds go on by rule
 * 1. That holds for the routes on one map too. [MOST_GAPS] and [MOST_ROUNDS] hold for these too. Each block is asked for once in all the
 * plans of one ask ([Course.tried]): one that failed, was refused or could not be read once built would else come back for ever. The line
 * stays for such a block, for a cancel, and where the rounds were used up with something still to ask for. The figures are of a replay on a
 * PC, not of a phone, over 68 drives between a map of 3 by 3 degrees and a small one some 1,000 km off, both ways: 57 ended at the cost they
 * have with every piece there, ten up to 2.7 % over it and one 6.2 %, none on a straight line, after 4 rounds and 52 pieces in the median and
 * 8 and 123 at most. Two rounds of rule 3 without gain instead of one: 60 at that cost, the same worst, 71 pieces.
 *
 * What rule 3 found out outlasts the plan: once the rounds have come to their end by themselves, the user's next plan of the same drive
 * asks by rules 1 and 2 alone ([DrivesSettled]).
 *
 * T578e: **rule 4 stands before the three** where the search says over which missing blocks the best way could run ([Joined.hoped]): those are the
 * round, after [FILLED_FROM] rounds filled up with the likeliest it met. Once it says that none is better than a route on roads alone, the
 * blocks the route itself runs over are left to build (2), and then the rounds are over. The three rules above are for a search without the
 * memory to say so, for a way over blocks that were asked for and did not come, and for no route or a straight line beside which it found
 * no way: that is no proof that no block can help ([MetGaps.sure]).
 *
 * T578d: a plan that ended for want of memory ([LongRoutes.short]) is the last one, whatever it met: more pieces would need more of it.
 *
 * T630a: **the user's server** ([On.server]) is asked once a plan, when the phone has no route: beside step 2 where there is a round to ask
 * for, and its answer looked at before each round. A route of it is taken and the rounds end; one the phone found stands. Only when the
 * rounds are over without a route, or there is none to ask for, is the rest of its time waited for.
 */
class RouteSteps<N>(private val on: On<N>, private val user: Boolean, private val before: Course = Course()) {
    interface On<N> {
        /** A new network, the blocks of [checked] looked at for changes before their piece answers. */
        fun network(checked: Set<Square>): N

        /** What [net] asked for and did not get in time, or null. */
        fun waiting(net: N): RouteAsk.State?

        fun route(net: N): RouteResult

        /** T578d: of a drive that the major roads were asked for ([LongRoutes.Joined]), found or not: what its next round goes by. Null: any other route. */
        fun joined(net: N, r: RouteResult): Joined?

        /** The blocks to build that may better [r], or lead to the end it did not reach ([RouteStop.gaps]). */
        fun gaps(net: N, r: RouteResult): List<Square>

        /** T578c: of a route that was found: every such block, also those its search did not come to because they lie behind the others ([RouteStop.left]). Null: not known to be all of them. */
        fun left(net: N, r: RouteResult): List<Square>?

        /** T578c: those of [blocks] that still have no piece. */
        fun lacks(net: N, blocks: Collection<Square>): List<Square>

        /** T578d: whether every piece that [r] runs on, planned over [was], still answers over [now], the same one: then the way it goes is still there. */
        fun stands(was: N, r: RouteResult.Found, now: N): Boolean

        /** Whether [blocks] are built before a route that was found without them needs to be shown. */
        fun soon(blocks: Collection<Square>): Boolean

        /** What [r] should know of the blocks it ran through, or, when it failed, may have failed for ([PieceFinder.check]). */
        fun check(net: N, r: RouteResult): PieceFinder.Check?
        fun ask(blocks: Collection<Square>): RouteAsk.State?
        fun await(s: RouteAsk.State)

        /**
         * T630a: what the user's server says of the route that the phone's [r] is a failure of ([ServerAsk]), asked once a plan. [rest]: waited
         * for until it has answered; else only for [ServerAsk.GRACE_MS] after it was asked, as the phone can still help itself. Null: no
         * route of it, or not yet. A failure only where the phone has no network of its own to have failed on.
         */
        fun server(net: N, r: RouteResult, rest: Boolean): RouteResult? = null

        /** T630a: whether anyone still waits for this plan: false once the card has other ends, or none. */
        fun wanted(): Boolean = true
    }

    /** The last [net] and its [result]; [ask]: what was still being built for it when it was planned; [changed]: a piece it ran on, or failed on, is of tiles that have changed since; [loading]: such blocks as a download at work goes on changing, by its area; [gaps]: the blocks it met that still have no piece; [course]: how far step 2 has come, for the card's next plan of the same route; [did]: what was done, for `GET /route/status`. */
    class Outcome<N>(
        val net: N, val result: RouteResult, val ask: RouteAsk.State?, val changed: Boolean, val loading: Map<Square, String> = emptyMap(),
        val gaps: List<Square> = emptyList(), val course: Course = Course(), val did: List<Map<String, Any?>> = emptyList(),
        /** T578d: a joined drive that was found, and its rounds have come to their end by themselves, with every piece they asked for there and none under it out of date. */
        val settled: Boolean = false,
        /** T578d: the last plan ended for want of memory ([LongRoutes.short]), whether or not an earlier one's route stands. */
        val short: Boolean = false,
    ) {
        val rounds: Int get() = course.rounds
    }

    /**
     * T578c: how far step 2 of a route has come: the [rounds] so far; [cost], that of the route found before the round now being built,
     * else null; [last], once that round is the last one. T578d, of a joined drive: [tried], the blocks asked for so far, and [settled], the
     * cost of the route that the last round of rule 3 was to better; [over], the user's earlier plan of this drive had nothing more to ask for ([DrivesSettled]).
     */
    class Course(val rounds: Int = 0, val cost: Double? = null, val last: Last? = null, val tried: Set<Square> = emptySet(), val settled: Double? = null, val over: Boolean = false) {
        /**
         * The map or a setting has changed since: what was found out about the route is forgotten, the rounds are not, or a map that keeps
         * changing would have it planned without end. A [Last] round may then follow another one, for the rounds still not used: 192 pieces
         * ([MOST_ROUNDS] of [MOST_GAPS]) are the most for one state of the map, not for a route whose map changes as it is planned.
         */
        fun anew(): Course = Course(rounds)
    }

    /**
     * T578c: the last round: its [blocks] are all that a better route than the one found could run through ([whole]), so the route planned
     * once they are built is the best there is, and none is planned after it. Not [whole]: more were left than the rounds not used yet
     * could have asked for ([MOST_ROUNDS] of [MOST_GAPS]). Then that route is not known to be the best: it stays with [WAY_UNBUILT], and
     * the user's next plan goes on from there.
     *
     * What it takes: never more pieces than the rounds it stands for, 168 after the first. They are built one after another, each admitted
     * by the heap guard on its own, so the memory is that of the one densest block, as in any round, and of the names of the others. All
     * 421 pieces of the 3 degree map took 122 to 232 s, so 168 of its take some 50 to 95 s, and at the 4.9 s of the densest blocks measured
     * no more than 14 minutes. The route found stands on the card all the while, the notification counts, and its Cancel ends the round
     * before the next piece. Those built are kept, and nothing more is asked for. In a round behind a route that is shown, which any of
     * more than some 20 pieces is ([On.soon]), the app plans nothing after a Cancel: the route stands with [WAY_UNBUILT], and the user's
     * next plan has the pieces. Only a round the plan itself waits for has the route planned on them, that once.
     */
    class Last(val blocks: Set<Square>, val whole: Boolean)

    /**
     * T578d: of a joined drive that was found: whether a [straight] line stands for a road in it, and the blocks still to be built that it runs over on the major roads.
     * T578e: [hoped], found or not: the blocks still to be built of the best way there could be over them ([MetGaps.Hope]), from its ends inwards; none: no such way
     * is better than the route, which is found and runs on roads alone. Null: it was not looked for, there was no memory for it, or that none was found says nothing.
     */
    class Joined(val straight: Boolean, val unbuilt: List<Square>, val hoped: List<Square>? = null)

    private val checked = HashSet<Square>()
    private var net = on.network(emptySet())
    private lateinit var r: RouteResult
    private var ask: RouteAsk.State? = null
    private var rounds = before.rounds
    private var last = before.last

    /** T578c: the last round's pieces are there and the route is no better for them. */
    private var flat = false

    /** T578c: the step of [fill] still at work, and what was done so far. */
    private var filling: RouteAsk.State? = null
    private val did = ArrayList<Map<String, Any?>>()

    /** T578d: [Course.settled]. */
    private var settled = before.settled

    /** T578d: what the rounds of a joined drive are asked for in: once it is cancelled there are no more. */
    private var crossing: RouteAsk.Plan? = null

    /** What [ask] was, when it ended while the route was planned without it. */
    private var came: RouteAsk.State? = null

    private fun plan() {
        r = try {
            overGone({ net = on.network(checked.toSet()) }) { on.route(net) }
        } catch (e: GraphGone) {
            RouteResult.Failed(RouteFailure.EMPTY_GRAPH, MAP_CHANGING)
        }
        served = false
        did += planned()
        val s = on.waiting(net)
        ask = s?.takeIf { it.busy }
        came = s?.takeIf { !it.busy }
    }

    /** What [did] says of the plan that came to [r]. */
    private fun planned(): Map<String, Any?> = mapOf("cost" to cost()) + on.joined(net, r)?.takeIf { r is RouteResult.Found }?.let { mapOf("straight" to it.straight, "unbuilt" to it.unbuilt.size) }.orEmpty()

    /** T578d: the route found before [r], which is a failure, while the pieces it runs on are there: it is the answer until a round finds a better one. */
    private var stood: RouteResult.Found? = null

    /**
     * Plans anew with [blocks] looked at. T578d: pieces that came only add ways, so a route found before is not lost to a plan that ends
     * without one, as long as those it runs on are there ([On.stands]). The rounds go on from the plan that failed, by what it met.
     */
    private fun again(blocks: Collection<Square>) {
        val was = net
        val found = (r as? RouteResult.Found)?.takeUnless { served } ?: stood
        checked += blocks
        net = on.network(checked.toSet())
        plan()
        stood = found?.takeIf { r is RouteResult.Failed && on.stands(was, it, net) }
    }

    /** T630a: [r] is the server's route: planned again, it is no route the phone found before. */
    private var served = false

    /** T630a: whether the server has a route where the phone has none ([On.server]): it is the answer then. */
    private fun server(rest: Boolean): Boolean {
        if (!nothing()) return false
        r = on.server(net, r, rest) ?: return false
        served = r is RouteResult.Found
        if (served) did += planned() + ("server" to true)
        return served
    }

    /** Builds [blocks]; true when they are, false when none is to be or they are still at work ([ask]). */
    private fun build(blocks: Collection<Square>): Boolean {
        val s = on.ask(blocks) ?: return false
        on.await(s)
        if (s.busy) ask = s
        return !s.busy
    }

    /** The blocks asked for in [fill]: each once, in the order they were asked for. */
    private val asked = LinkedHashSet<Square>()

    private fun cost(): Double? = (r as? RouteResult.Found)?.plan?.cost

    /** Whether the route found now is no better than one of cost [was]. */
    private fun noBetter(was: Double?, now: Double? = cost()): Boolean = was != null && now != null && now >= was * (1 - LEAST_GAIN)

    /** T578d: whether rule 3 has nothing more to try for a joined drive of cost [c]: its last round gained nothing, in this plan, or in an earlier one of the same drive as long as this plan asked for nothing. */
    private fun enough(c: Double? = cost()): Boolean = before.over && asked.isEmpty() || noBetter(settled, c)

    /** T578d: a round of a joined drive: its [rule] and what it asks for. */
    private class Round(val rule: Int, val blocks: List<Square>)

    private fun open(blocks: List<Square>): List<Square> = blocks.filter { it !in asked && it !in before.tried }

    /** The next round of a joined drive, or null: the route stands. */
    private fun next(j: Joined): Round? {
        fun round(rule: Int, blocks: List<Square>) = open(blocks).take(MOST_GAPS).takeIf { it.isNotEmpty() }?.let { Round(rule, it) }
        if (j.hoped != null) { // T578e
            val hoped = open(j.hoped)
            if (hoped.isNotEmpty()) return round(4, if (rounds < FILLED_FROM) hoped else (hoped + on.gaps(net, r)).distinct())
            if (j.hoped.isEmpty()) return round(2, j.unbuilt)
        }
        if (r is RouteResult.Failed || j.straight) return round(1, on.gaps(net, r))
        return round(2, j.unbuilt) ?: if (enough()) null else round(3, on.gaps(net, r))
    }

    /** Whether there is no route to show meanwhile: then a round is waited for. */
    private fun nothing(): Boolean = r is RouteResult.Failed && stood == null

    /** Step 2 of a joined drive, one round; false: there is none. */
    private fun cross(j: Joined): Boolean {
        if (crossing?.cancelled == true) return false
        val next = next(j) ?: return false
        if (server(rest = false)) return false
        asked += next.blocks
        val s = on.ask(next.blocks) ?: return true // cancelled, or left out: the next ones may not be
        crossing = s.plan
        rounds++
        if (next.rule == 3) settled = cost()
        did += mapOf("asked" to s.blocks.size, "rule" to next.rule, "blocks" to s.blocks.map { "${it.x}/${it.y}" })
        if (nothing() || on.soon(s.blocks)) on.await(s)
        if (s.busy) { ask = s; filling = s } else if (s.brought) again(next.blocks)
        return true
    }

    /** T578d: the last plan ended for want of memory. */
    private fun short(): Boolean = LongRoutes.short(r)

    /** Step 2, and what is left of the server's time where there is no route then. */
    private fun fill() {
        rounds()
        server(rest = ask == null) // a round still at work is planned again once it ends: the phone is not done
    }

    private fun rounds() {
        while (on.wanted() && !short() && ask == null && last == null && rounds < MOST_ROUNDS) {
            val j = on.joined(net, r)
            if (j != null) { if (cross(j)) continue else return }
            val from = System.nanoTime()
            val left = if (flat) on.left(net, r) else null
            val ms = (System.nanoTime() - from) / 1_000_000
            val all = (left ?: on.gaps(net, r)).filter { it !in asked }
            val holes = all.take(if (left != null) (MOST_ROUNDS - rounds) * MOST_GAPS else MOST_GAPS)
            if (holes.isEmpty() || server(rest = false)) return
            asked += holes
            if (left != null) last = Last(asked.toSet(), whole = holes.size == all.size)
            val s = on.ask(holes) ?: continue // cancelled, or left out: the next ones may not be
            rounds++
            did += mapOf<String, Any?>("asked" to s.blocks.size, "last" to (last != null), "leftMs" to ms.takeIf { flat }).filterValues { it != null }
            if (nothing() || on.soon(s.blocks)) on.await(s)
            if (s.busy) { ask = s; filling = s } else if (s.brought) { val was = cost(); again(holes); flat = noBetter(was) }
        }
    }

    /**
     * The blocks a better route might still run through: those the search met. After a [Last] round that was whole, those of it that could
     * not be built, whether or not they were met: they may lie behind each other. Any other is met on ways that cost more.
     * T578d: of a joined drive, those asked for that have no piece, and what the next round would be of when it was the bound that ended
     * them, or a step is still at work. Of a route that stands for a plan that failed ([stood]), what that plan met too. After a plan
     * short of memory none: it is not for want of a block.
     */
    private fun without(): List<Square> {
        if (short()) return emptyList()
        val j = on.joined(net, r)
        if (stood != null) return (on.lacks(net, before.tried + asked) + (j?.hoped ?: on.gaps(net, r))).distinct()
        if (j == null || r is RouteResult.Failed && j.hoped == null) return unmet()
        val more = if (ask != null || rounds >= MOST_ROUNDS) next(j)?.blocks.orEmpty() else emptyList()
        return (on.lacks(net, before.tried + asked) + more).distinct()
    }

    private fun unmet(): List<Square> = last?.takeIf { it.whole && r is RouteResult.Found }?.let { on.lacks(net, it.blocks) } ?: on.gaps(net, r)

    fun run(): Outcome<N> {
        plan()
        for (i in 1..2) came?.let { again(it.blocks) } // its ends' pieces, then its way's
        flat = noBetter(before.cost)
        fill()
        var seen = on.check(net, r)
        if (seen?.newer == true) { again(seen.blocks); fill(); seen = on.check(net, r) }
        if (nothing() && ask == null && !short() && on.wanted()) (if (user) seen?.changed else seen?.due)?.takeIf { it.isNotEmpty() }?.let { if (build(it)) { again(it); fill(); seen = on.check(net, r) } }
        val gaps = without()
        val course = Course(rounds, cost().takeIf { ask != null && ask === filling && !served }, last, before.tried + asked, settled, before.over && asked.isEmpty())
        val short = short()
        // A piece of tiles that have changed since is to be built anew.
        val over = r is RouteResult.Found && ask == null && gaps.isEmpty() && seen?.changed.isNullOrEmpty() && seen?.loading.isNullOrEmpty() && on.joined(net, r)?.let { !it.straight && next(it) == null } == true
        stood?.let {
            r = it
            did += planned() + ("kept" to true)
            seen = on.check(net, it)
        }
        val due = if (r is RouteResult.Found && ask == null) seen?.due?.takeIf { it.isNotEmpty() && on.wanted() }?.let(on::ask) else null
        return Outcome(net, r, ask ?: due, seen?.changed?.isNotEmpty() == true, seen?.loading.orEmpty(), gaps, course, did, over, short)
    }

    companion object {
        /** How many of the blocks a search met are built before it is planned again, at most: the likeliest first. */
        const val MOST_GAPS = 24

        /**
         * How often that is done for one route the user planned, at most, the card's own plans after it included. Each round goes a block
         * further from the ends' roads, some 13 km at 47 degrees north; past it the route stands as it is, with [WAY_UNBUILT], or says
         * [RouteStop.Why.UNBUILT].
         */
        const val MOST_ROUNDS = 8

        /** T578e: after so many rounds a round of rule 4 is filled up with the likeliest blocks the search met: few are left, and each may show that the way hoped for goes elsewhere. */
        const val FILLED_FROM = 3

        /** T578c: a route is better than another when it costs less by this part of it at least: 0.1 m in 100 km. */
        const val LEAST_GAIN = 1e-6

        /** How often a route is planned when the pieces under it are replaced as it runs ([GraphGone]). */
        const val MOST_GONE = 3

        /** Pure: [route], again after [renew] when a piece it ran on was built anew under it; the last failure is thrown. */
        fun <T> overGone(renew: () -> Unit = {}, route: () -> T): T {
            repeat(MOST_GONE - 1) { try { return route() } catch (_: GraphGone) { renew() } }
            return route()
        }
    }
}

/**
 * T630a: the one ask of a plan at the user's server, on a thread of its own, so that the phone goes on building what it lacks while a server
 * is silent ([RouteSteps.On.server]). It is [over] once the user has cancelled the plan or the card has other ends; then, and once the phone
 * has a route, it is closed: an answer that comes after that is nobody's. [run] starts a thread, of a name.
 */
class ServerAsk(
    private val over: () -> Boolean, private val clock: () -> Long = { System.nanoTime() / 1_000_000 },
    private val run: (String, () -> Unit) -> Unit = { name, block -> Thread(block, name).apply { isDaemon = true }.start() },
) {
    private val began = clock()
    private val done = CountDownLatch(1)
    @Volatile private var askedMs: Long? = null
    @Volatile private var endMs: Long? = null
    @Volatile private var failedMs: Long? = null
    @Volatile private var firstRoundMs: Long? = null
    @Volatile private var closed = false
    @Volatile private var conn: HttpURLConnection? = null
    @Volatile private var result: RouteResult? = null

    /** Whether the phone had rounds of its own to go on with when this was asked. */
    @Volatile var beside = false
        private set

    private fun now() = clock() - began

    /** The phone's own search has failed; its first round is asked for: for [json]. */
    fun phoneFailed() { if (failedMs == null) failedMs = now() }
    fun round() { if (failedMs != null && firstRoundMs == null) firstRoundMs = now() }

    /** Asks, once: [route] plans through the fetch it is given, which [close] ends. */
    fun begin(route: (fetch: (String) -> Pair<Int, String>) -> RouteResult) {
        if (askedMs != null || over()) return
        askedMs = now()
        run("dystopo-server-route") {
            result = try { route(::fetch) } catch (e: Throwable) { RouteResult.Failed(RouteFailure.REMOTE_UNAVAILABLE, "the server could not be asked (${e.javaClass.simpleName})") } // also an answer too large for the memory: it ends no more than this ask
            endMs = now()
            done.countDown()
        }
    }

    private fun fetch(url: String): Pair<Int, String> = try {
        get(url) { c -> conn = c; if (closed) throw java.io.IOException("given up") }
    } finally {
        conn = null
    }

    /** The answer, waited for to its end ([rest]) or to [GRACE_MS] after it was asked; null: none yet, or [over]. */
    fun answer(rest: Boolean): RouteResult? {
        val asked = askedMs ?: return null
        if (!rest) beside = true
        while (done.count > 0 && !over()) {
            val left = if (rest) LOOK_MS else asked + GRACE_MS - now()
            if (left <= 0) break
            done.await(minOf(left, LOOK_MS), TimeUnit.MILLISECONDS)
        }
        return result?.takeUnless { closed || over() }
    }

    /** Nobody waits for the answer any more: the connection is closed, from another thread, and again while it was only being made. */
    fun close() {
        if (askedMs == null || done.count == 0L || closed) return
        closed = true
        run("dystopo-server-close") {
            for (i in 1..CLOSES) {
                runCatching { conn?.disconnect() }
                if (done.await(LOOK_MS, TimeUnit.MILLISECONDS)) break
            }
        }
    }

    /** `GET /route/status` `serverAsk`: milliseconds since the plan began. */
    fun json(): Map<String, Any?> = linkedMapOf(
        "phoneFailedMs" to failedMs, "askedMs" to askedMs, "firstRoundMs" to firstRoundMs, "endMs" to endMs, "beside" to beside,
        "state" to when { askedMs == null -> "not-asked"; closed -> "closed"; done.count > 0 -> "waiting"; result is RouteResult.Found -> "route"; else -> "none" },
    )

    companion object {
        /** How long a round waits for the server before it begins beside it: one that works has mostly answered, and the first piece is asked for within 2 s. */
        const val GRACE_MS = 1_500L
        private const val LOOK_MS = 100L
        private const val CLOSES = 60 // past the time a connection is given to be made
        private const val CONNECT_MS = 5_000
        private const val READ_MS = 90_000 // a server builds a pack's graph on its first route there

        /** GET through the cleartext policy (T79: plain http only to home-network hosts); [opened] has the connection before it is made. */
        fun get(url: String, opened: (HttpURLConnection) -> Unit = {}): Pair<Int, String> {
            val conn = io.github.jasondorjeshort.dystopo.app.firstrun.CleartextPolicy.open(url)
            conn.connectTimeout = CONNECT_MS
            conn.readTimeout = READ_MS
            try {
                opened(conn)
                val status = conn.responseCode
                val text = (if (status < 400) conn.inputStream else conn.errorStream)?.use { it.readBytes().decodeToString() }.orEmpty()
                return status to text
            } finally {
                conn.disconnect()
            }
        }
    }
}

// ---- The lines (ADR 0031, listed for the owner) ----

/** T630a: the card's line while the phone has done what it could for a route and the user's server has not answered yet. */
const val WAITING_SERVER = "Waiting for your server to answer..."

/** The notification's title while a route's own pieces are built. */
const val ROUTE_ASK_NAME = "Your route"

/** The card's line while a route waits for its pieces. Pure, tested. */
fun preparingLine(done: Int, total: Int): String = String.format(java.util.Locale.US, "Preparing routes: %,d of %,d pieces", done.coerceIn(0, total), total)

/** T578c: the card's line while a route is searched for and no piece of it is being built. */
const val PLANNING_ROUTE = "Planning the route..."

/** T578c: the same while a route stands on the card and is planned again. */
const val PLANNING_AGAIN = "Planning again..."

/** T578c: the card's heading while what its route needs is being built. */
const val HEADING_PREPARING = "Route: preparing"

/** What the card says of its route: [heading], null for the route's own name, and [line]. */
data class CardSays(val heading: String?, val line: String?)

/**
 * T578c, pure (`GraphBuildsTest`): what the card says in [phase] with its [message]. [asked]: how many of how many of the route's own
 * pieces are there, while they are being built, and null while none is; [building]: the line of an area's build that the plan waits
 * for; [again]: the app plans the card's route again now, which leaves the phase and the message as they were; [awaits]: the card's
 * failure stands for a build that goes on, after which the app plans the route again: whatever its line is, that is no "No route".
 * T578d: nor is a plan that ended for want of memory ([MEMORY_SHORT]): there may well be a route. T630a: [server]: the plan waits for
 * the user's server alone, with no route so far.
 */
fun cardSays(phase: String, message: String?, asked: Pair<Int, Int>?, building: String?, again: Boolean, awaits: Boolean, server: Boolean = false): CardSays {
    val waits = phase == "failed" && awaits
    return CardSays(
        when {
            phase == "planning" || phase == "failed" && again -> if (asked != null || building != null) HEADING_PREPARING else "Route: planning"
            waits -> HEADING_PREPARING
            phase == "failed" -> if (message == MEMORY_SHORT) HEADING_NOT_PLANNED else "No route"
            else -> null
        },
        when {
            phase == "planning" -> asked?.let { (n, of) -> preparingLine(n, of) } ?: building ?: if (server) WAITING_SERVER else message
            again && asked == null && building == null -> if (phase == "route") PLANNING_AGAIN else if (server) WAITING_SERVER else PLANNING_ROUTE
            waits && asked != null -> stillPreparingLine(asked.first, asked.second)
            else -> message
        },
    )
}

/** Under a route that ran on a piece of the tiles from before a change. */
const val MAP_UPDATED = "Map updated since this was built"

/** Pure, tested: a failure's [message], and that a piece it came from is of tiles that have changed since. */
fun updatedLine(message: String): String = twoLines(message, MAP_UPDATED)

/** Pure, tested: [message], and [more] after it. */
fun twoLines(message: String, more: String): String = message.trimEnd().let { if (it.endsWith('.')) it else "$it." } + " $more"

/**
 * T578d: the drives over the major roads whose rounds are over ([RouteSteps.Outcome.settled]), in memory, the last [MOST] of them. The rounds'
 * bound names some block or other for nearly ever, so without this each plan of a drive builds a few more pieces and waits for them, for the
 * same route. A drive is told by the blocks of its ends. It is forgotten when the tiles or a setting are
 * others ([same]), and when pieces are gone; not when pieces came, its own rounds' among them.
 */
class DrivesSettled(private val same: (Any?, Any?) -> Boolean) {
    private class On(val standing: Any?, val pieces: Int)
    private val drives = LinkedHashMap<Any, On>()

    /** Whether [drive] is known to be settled on the ground [standing] with so many [pieces]. */
    @Synchronized fun has(drive: Any, standing: Any?, pieces: Int): Boolean = drives[drive]?.let { same(it.standing, standing) && pieces >= it.pieces } == true

    /** A plan of [drive] that began on [standing] is over, with [pieces] there now: it is [settled] or not. */
    @Synchronized fun note(drive: Any, settled: Boolean, standing: Any?, pieces: Int) {
        drives.remove(drive)
        if (settled) drives[drive] = On(standing, pieces)
        if (drives.size > MOST) drives.remove(drives.keys.first())
    }

    companion object { const val MOST = 16 }
}

/** T578d: the card's heading and line for a route that there was not enough memory for. */
const val HEADING_NOT_PLANNED = "Route not planned"
const val MEMORY_SHORT = "This route needs more memory than this phone has free now. Close other apps and try again, or plan it in shorter parts."

/** T578d: under a route that was found, when there was not enough memory to look for a better one. */
const val MEMORY_KEPT = "Not enough free memory to look for a better route"

/** Under a route that does without a piece still being built, on its way or beside an end. */
const val WAY_PREPARING = "Part of the map is still being prepared; this route is planned again once it is"

/** Under a route that does without a piece nobody builds: it failed, or the user cancelled it. */
const val WAY_UNBUILT = "Part of the map was not prepared; this route does without it"

/** Pure, tested: the line of a route that stays when its next plan failed, where [line] stood under it: it is still the one that does without. T578d: or that plan was [short] of memory. */
fun keptLine(line: String?, short: Boolean = false): String? = if (short) MEMORY_KEPT else if (line == null || line == MAP_UPDATED) line else WAY_UNBUILT

/**
 * T578d: what the card shows with a route, put back when the user has the same way planned again and there is not the memory for it. Of a
 * drive [fuel] says what it was asked for.
 */
data class ShownRoute(
    val plan: PlannedRoute, val from: RouteOrigin.End?, val to: RouteOrigin.End?, val fuel: SessionFuel? = null, val avoided: SessionAvoided? = null,
    val kind: TripKind? = null, val reason: KindReason? = null, val everyday: Boolean = false, val awaited: String? = null,
) {
    /**
     * Pure, tested: a plan from [f] to [t] in [travel], a drive as [prefer], would be the same way: the points are the same, the phone's
     * position within [SAME_FIX_M]. A drive saved by an older app does not say what it was asked for, and counts as the same.
     */
    fun sameWay(f: RouteOrigin.End, t: RouteOrigin.End, travel: TravelMode, prefer: DrivePreference): Boolean =
        plan.mode == travel && near(from, f) && near(to, t) && (fuel?.comparison?.prefer ?: prefer) == prefer

    private fun near(a: RouteOrigin.End?, b: RouteOrigin.End) =
        a != null && TrackStats.distanceM(a.lat, a.lon, b.lat, b.lon) <= if (a.isFix && b.isFix) SAME_FIX_M else 0.0
}

/**
 * T578d: what the card does with the answer of a plan the user asked for, apart from the app (`RouteStepsTest`). Whoever asked is told
 * that a plan failed also where the route before it stays: `routeStays` in the failure's details is that one's id.
 */
internal class PlanEnd(private val on: On) {
    interface On {
        /** T630a: whether the card still has the ends this was planned for; else the answer changes nothing. */
        fun mine(): Boolean = true

        /** The route made the card's: saved, drawn, the camera on it, the plans that follow it started. */
        fun found(p: PlannedRoute)

        /** The card as it was, with [line]: nothing saved, planned or moved. */
        fun putBack(s: ShownRoute, line: String)
        fun failed(r: RouteResult.Failed)

        /** Plans again once the builds the answer waits for have ended, for the route [planId] or the failure (null) under [line]. */
        fun wait(planId: String?, line: String?)
    }

    /** [r] with the card's [line]; [shown]: the route on the card before it, when that was of the same way. */
    fun end(r: RouteResult, line: String?, shown: ShownRoute?): RouteResult = if (!on.mine()) r else when (r) {
        is RouteResult.Found -> { on.found(r.plan); r }
        is RouteResult.Failed -> if (shown != null && LongRoutes.short(r)) {
            on.putBack(shown, MEMORY_KEPT)
            on.wait(shown.plan.route.id, MEMORY_KEPT)
            r.copy(details = r.details + ("routeStays" to shown.plan.route.id))
        } else {
            on.failed(r)
            on.wait(null, line)
            r
        }
    }
}

private const val SAME_FIX_M = 50.0

/** A route whose pieces were built anew each time it was planned. */
const val MAP_CHANGING = "The map changed while this route was planned; plan it again"

/** A route with held ground at an end, and nothing there to plan on. */
const val NO_WAYS_HERE = "The map has no roads or trails here"

/**
 * Pure, tested: the line under a route that was found, the first that holds: it ran on tiles from before a change; it is planned again
 * once its own pieces are built ([preparing]); an end's [pack] is still being built, or its [area], whose line goes before a piece's;
 * it does without pieces nobody builds ([unbuilt]). T578d: before all of these, the plan after it was [short] of memory. Null: nothing to say.
 */
fun foundLine(changed: Boolean, preparing: Boolean, pack: String?, area: String?, unbuilt: Boolean, short: Boolean = false): String? = when {
    short -> MEMORY_KEPT
    changed -> MAP_UPDATED
    preparing && area == null -> WAY_PREPARING
    pack != null -> packBuildingLine(pack)
    area != null -> stillBuildingLine(area)
    unbuilt -> WAY_UNBUILT
    else -> null
}

/**
 * Pure, tested: the line of a route with no piece at either end: its own are still being built ([asked]: how many of how many), or
 * their building has [ended] without them; null: an end's map says it.
 */
fun noPiecesLine(asked: Pair<Int, Int>?, ended: GraphBuilds.End?): String? =
    asked?.let { (done, total) -> stillPreparingLine(done, total) } ?: ended?.let { askEndedLine(it, found = false) }

/** Pure, tested: the line of a route that waited past its wait for its pieces and has none. */
fun stillPreparingLine(done: Int, total: Int): String = preparingLine(done, total) + ONCE_READY

private const val ONCE_READY = "; this route is planned once they are ready"

/**
 * T614: the end of a line that says the memory was refused, by whether another route is an answer ([refusedWayOut]). No "close other apps":
 * what is short is this app's own heap, whose limit the phone sets for each app.
 */
internal const val TRY_LATER = "; try again in a minute"
internal const val PLAN_CLOSER = ". Plan between closer points"
internal const val PLAN_CLOSER_OR_DRIVE = "$PLAN_CLOSER, or plan it as a drive on the major roads"

/**
 * T614, pure, tested: what to do about a route in [mode] whose pieces the memory was refused for, in the words of [DISCS_APART] and
 * [GRAPH_TOO_LARGE]. [failed]: why it found no way on what there is; null: there was nothing to plan on. Where its ends had a network each
 * that did not join, closer ends share one, and a drive crosses between them ([LongRoutes]); where an end had none, a drive has none there either.
 */
fun refusedWayOut(mode: TravelMode, failed: RouteFailure?): String = when {
    failed !in RouteStop.UNJOINED -> TRY_LATER
    mode == TravelMode.DRIVE -> PLAN_CLOSER
    else -> PLAN_CLOSER_OR_DRIVE
}

/** Pure, tested: the card's line once the building of a route's pieces has ended without them ([buildEndedLine]'s, for no one map). T614: [wayOut]: [refusedWayOut]. */
fun askEndedLine(how: GraphBuilds.End, found: Boolean, wayOut: String = TRY_LATER): String = when {
    found -> WAY_UNBUILT
    how == GraphBuilds.End.CANCELLED -> "Preparing routes was cancelled; plan the route again to go on"
    how == GraphBuilds.End.REFUSED -> "Preparing routes needs more memory than this phone has free$wayOut"
    else -> "Routes here could not be prepared"
}

/**
 * Pure, tested: the card's line while a map's routes are built. [first]: they were never whole, which alone is the map's first use: a
 * later build is of a changed map.
 */
fun trailNetworkLine(done: Int, total: Int, first: Boolean): String =
    "Building the trail network" + (if (total > 0) " ${done * 100 / total}%" else "") + if (first) " (first use of this map)" else ""
