package io.github.jasondorjeshort.dystopo.routing

import io.github.jasondorjeshort.dystopo.geo.WebMercator
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** T578b: the blocks still to be built that a search meets ([MetGaps]), on synthetic roads over z11 blocks, each block its own piece. */
class MetGapsTest {
    /** Roads given by their corners in blocks (x to the east, y to the south, from a corner far from any real place's data), and the pieces that are [built]. */
    private class World(roads: List<Pair<WayClass, List<Pair<Double, Double>>>>) {
        private val files: Map<Pair<Int, Int>, PieceFile>
        init {
            val lines = roads.mapIndexed { i, (cls, corners) ->
                val p = ArrayList<Pair<Double, Double>>()
                for ((a, b) in corners.zipWithNext()) {
                    val n = max(1, (max(abs(b.first - a.first), abs(b.second - a.second)) * 8).roundToInt())
                    for (k in (if (p.isEmpty()) 0 else 1)..n) p += (a.first + (b.first - a.first) * k / n) to (a.second + (b.second - a.second) * k / n)
                }
                WayLine(p.map { lon(it.first) }.toDoubleArray(), p.map { lat(it.second) }.toDoubleArray(), WayAttrs(cls, name = "Road $i"))
            }
            val whole = RoutingGraphBuilder().build(lines, GraphSource("grid", "one", "", 14, 0L, drive = true))
            files = GraphTiler.split(whole).associate { t ->
                val bytes = GraphTileFile.encode(GraphSource("piece-${t.x}-${t.y}", "p1-${t.x}-${t.y}", "", 14, 0L, drive = true), GraphTiler.ZOOM, listOf(t))
                (t.x - X0 to t.y - Y0) to PieceFile(t.x, t.y) { offset, length -> bytes.copyOfRange(offset.toInt().coerceAtMost(bytes.size), minOf(bytes.size.toLong(), offset + length).toInt()) }
            }
        }
        /** Every block with a road. */
        val held: Set<Pair<Int, Int>> get() = files.keys
        val built = HashSet<Pair<Int, Int>>()
        val met = MetGaps()

        fun router(quick: Boolean = false, overlay: DriveOverlay? = null, maxSettled: Int = Router.DEFAULT_MAX_SETTLED, metric: DriveMetric = DriveMetric.TIME) = TileRouter(
            TiledGraph(emptyList(), find = { x, y -> files[x - X0 to y - Y0]?.takeIf { (x - X0 to y - Y0) in built } }, lacking = { x, y -> (x - X0 to y - Y0).let { it in held && it !in built } }),
            overlay, maxSettled, driveTurns = !quick, turns = TurnCost(TurnTable.ZERO), metric = metric, met = met,
        )

        fun gaps() = met.gaps.map { it.x - X0 to it.y - Y0 }
    }

    /** A plan, the blocks it met built, planned again, until it meets none: the last result, how often blocks were built, and which. */
    private class Rounds(val result: RouteResult, val rounds: Int, val asked: List<Pair<Int, Int>>)

    private fun World.rounds(from: Pair<Double, Double>, to: Pair<Double, Double>, mode: TravelMode, router: TileRouter = router()): Rounds {
        val asked = ArrayList<Pair<Int, Int>>()
        var n = 0
        while (true) {
            val r = router.route(lat(from.second), lon(from.first), lat(to.second), lon(to.first), mode)
            val next = gaps()
            if (next.isEmpty() || n == 40) return Rounds(r, n, asked)
            assertTrue(next.none { it in built } && next.all { it in held }, "only what is still to be built: $next")
            asked += next
            built += next
            n++
        }
    }

    private fun found(r: RouteResult) = assertIs<RouteResult.Found>(r).plan

    private val modes = listOf(TravelMode.HIKE, TravelMode.BIKE, TravelMode.DRIVE)

    /** The case of the first drive on a map: the blocks between the ends are built and do not join, and the way goes round by others. */
    @Test
    fun aWayThatLeavesTheBuiltBlocksIsFoundPieceByPiece() {
        fun world(w: Double) = World(listOf(
            WayClass.TERTIARY to listOf(0.5 to 1.5, 0.9 to 1.5), WayClass.TERTIARY to listOf(w - 0.4 to 1.5, w to 1.5),
            WayClass.TERTIARY to listOf(0.5 to 1.5, 0.5 to 0.5, w to 0.5, w to 1.5),
        ) + (1 until w.toInt()).map { WayClass.TERTIARY to listOf(it + 0.25 to 1.25, it + 0.75 to 1.75) })
        for (mode in modes) for (quick in if (mode == TravelMode.DRIVE) listOf(false, true) else listOf(false)) {
            val w = world(2.5)
            w.built += w.held.filter { it.second == 1 }
            val first = assertIs<RouteResult.Failed>(w.router(quick).route(lat(1.5), lon(0.5), lat(1.5), lon(2.5), mode), "$mode")
            assertEquals(RouteFailure.NOT_CONNECTED, first.reason)
            assertTrue(w.gaps().isNotEmpty() && w.gaps().all { it in setOf(0 to 0, 2 to 0) }, "$mode: beside an end, not between them: ${w.gaps()}")
            val all = w.rounds(0.5 to 1.5, 2.5 to 1.5, mode, w.router(quick))
            assertEquals(setOf(0 to 0, 1 to 0, 2 to 0), all.asked.toSet(), "$mode")
            assertTrue(all.rounds in 2..3, "$mode: ${all.rounds} rounds")
            val long = world(4.5)
            long.built += long.held.filter { it.second == 1 }
            val r = long.rounds(0.5 to 1.5, 4.5 to 1.5, mode, long.router(quick))
            assertTrue(r.rounds in 3..5, "$mode: ${r.rounds} rounds for five blocks in a row")
            assertEquals(5, r.asked.size)
            found(r.result)
        }
    }

    /** The case of the six blocks removed: a route is found round them, and nothing else says that it is not the best. */
    @Test
    fun aLongerRouteMeetsTheBlocksThatWouldShortenIt() {
        val roads = listOf(
            WayClass.TERTIARY to listOf(0.5 to 1.5, 0.5 to 3.5, 4.5 to 3.5, 4.5 to 1.5), WayClass.TERTIARY to listOf(0.5 to 1.5, 0.5 to 0.5, 4.5 to 0.5, 4.5 to 1.5),
            WayClass.TERTIARY to listOf(4.5 to 3.5, 9.5 to 3.5),
        )
        for (mode in modes) for (quick in if (mode == TravelMode.DRIVE) listOf(false, true) else listOf(false)) {
            val w = World(roads)
            w.built += w.held.filter { it.second != 0 && it.first < 8 }
            val far = found(w.router(quick).route(lat(1.5), lon(0.5), lat(1.5), lon(4.5), mode))
            assertTrue(w.gaps().toSet().let { 0 to 0 in it || 4 to 0 in it } && 8 to 3 !in w.gaps(), "$mode: ${w.gaps()}")
            assertTrue(w.met.gaps.all { it.bound < far.cost } && w.met.gaps.zipWithNext().all { (a, b) -> a.bound <= b.bound })
            val r = w.rounds(0.5 to 1.5, 4.5 to 1.5, mode, w.router(quick))
            assertEquals(0.75, found(r.result).distanceM / far.distanceM, 0.02, "$mode")
            assertEquals((0..4).map { it to 0 }.toSet(), r.asked.toSet(), "$mode: not the road that leads away")
        }
    }

    @Test
    fun whereNoPieceCouldJoinTheEndsNoneIsMet() {
        // The start's road ends in its block; the end's runs into a block still to be built.
        val w = World(listOf(WayClass.TERTIARY to listOf(0.4 to 0.5, 0.6 to 0.5), WayClass.TERTIARY to listOf(2.5 to 0.5, 5.5 to 0.5), WayClass.TERTIARY to listOf(2.5 to 0.5, 2.5 to 3.5)))
        w.built += w.held - setOf(2 to 1, 5 to 0)
        for (mode in modes) {
            assertEquals(RouteFailure.NOT_CONNECTED, assertIs<RouteResult.Failed>(w.router().route(lat(0.5), lon(0.5), lat(0.5), lon(2.6), mode)).reason)
            assertEquals(emptyList(), w.gaps(), "$mode")
        }
        // The last search's alone, and none for one that began nowhere.
        found(w.router().route(lat(0.5), lon(2.6), lat(0.5), lon(4.4), TravelMode.HIKE))
        assertIs<RouteResult.Failed>(w.router().route(lat(9.5), lon(9.5), lat(0.5), lon(2.6), TravelMode.HIKE))
        assertEquals(emptyList(), w.gaps())
    }

    /** 20 by 14 blocks, a road through the middle of each row and column, every third a fast one. */
    private fun grid() = World(
        (0 until 14).map { (if (it % 3 == 0) WayClass.PRIMARY else WayClass.TERTIARY) to listOf(0.125 to it + 0.5, 19.875 to it + 0.5) } +
            (0 until 20).map { (if (it % 3 == 0) WayClass.PRIMARY else WayClass.TERTIARY) to listOf(it + 0.5 to 0.125, it + 0.5 to 13.875) },
    )
    private val a = 5.5 to 6.3
    private val b = 13.5 to 7.7

    private fun overlay() = DriveOverlay(turns = TurnCost(TurnTable.ZERO))

    private fun searches(w: World): List<Pair<String, Pair<TravelMode, TileRouter>>> = listOf(
        "hike" to (TravelMode.HIKE to w.router()), "bike" to (TravelMode.BIKE to w.router()), "drive" to (TravelMode.DRIVE to w.router()),
        "quick drive" to (TravelMode.DRIVE to w.router(quick = true)), "long drive" to (TravelMode.DRIVE to w.router(overlay = overlay())),
        "least fuel" to (TravelMode.DRIVE to w.router(metric = DriveMetric.FUEL)), "long drive on least fuel" to (TravelMode.DRIVE to w.router(overlay = overlay(), metric = DriveMetric.FUEL)),
    )

    /** What it is all for: the last route is the one with every piece there, for a part of the pieces. */
    @Test
    fun theLastRouteIsTheOneWithEveryPieceForAPartOfThem() {
        for (i in searches(grid()).indices) {
            val full = grid()
            full.built += full.held
            val (name, by) = searches(full)[i]
            val best = found(by.second.route(lat(a.second), lon(a.first), lat(b.second), lon(b.first), by.first))
            assertEquals(emptyList(), full.gaps(), name)
            val w = grid()
            w.built += (5..13).map { it to 6 } + (13 to 7) // the first guess: the blocks between the ends
            val r = w.rounds(a, b, by.first, searches(w)[i].second.second)
            assertEquals(best.cost, found(r.result).cost, best.cost * 1e-6, name)
            assertTrue(r.rounds <= 8, "$name: ${r.rounds} rounds")
            assertTrue(r.asked.size < w.held.size / 2, "$name: ${r.asked.size} of ${w.held.size} blocks built")
        }
    }

    /** Six blocks of the best way gone, and six far from it: the first are built, the others never. */
    @Test
    fun sixBlocksRemovedAreAskedForAndNoOther() {
        for (i in searches(grid()).indices) {
            val w = grid()
            w.built += w.held
            val (name, by) = searches(w)[i]
            fun route() = found(by.second.route(lat(a.second), lon(a.first), lat(b.second), lon(b.first), by.first))
            val best = route()
            val on = best.route.points.map { (WebMercator.lonToX(it.lon, 11) - X0).toInt() to (WebMercator.latToY(it.lat, 11) - Y0).toInt() }.distinct().drop(1).dropLast(1).take(6)
            val off = (0..5).map { it to 0 }
            w.built -= (on + off).toSet()
            assertTrue(route().cost > best.cost * (1 - 1e-9), name)
            val r = w.rounds(a, b, by.first, by.second)
            assertEquals(best.cost, found(r.result).cost, best.cost * 1e-6, name)
            assertTrue(r.asked.none { it in off } && r.rounds in 0..6, "$name: ${r.asked} in ${r.rounds} rounds")
        }
    }

    /** Two large networks and one column of blocks between them: neither is searched to its end before the limit, and what would join them was met. */
    @Test
    fun aSearchThatEndsAtItsLimitKeepsTheBlocksItMet() {
        for ((name, mode, quick) in listOf(Triple("hike", TravelMode.HIKE, false), Triple("bike", TravelMode.BIKE, false), Triple("drive", TravelMode.DRIVE, false), Triple("quick drive", TravelMode.DRIVE, true))) {
            val w = grid()
            w.built += w.held.filter { it.first != 9 }
            fun route(maxSettled: Int) = w.router(quick, maxSettled = maxSettled).route(lat(6.3), lon(8.5), lat(7.7), lon(10.5), mode)
            assertEquals(RouteFailure.SEARCH_LIMIT, assertIs<RouteResult.Failed>(route(250), name).reason, name)
            assertTrue(w.gaps().isNotEmpty() && w.gaps().all { it.first == 9 }, "$name: ${w.gaps()}")
            assertTrue(w.met.gaps.zipWithNext().all { (a, b) -> a.bound <= b.bound }, name)
            w.built += w.gaps()
            found(route(Router.DEFAULT_MAX_SETTLED))
        }
    }

    /** The long drive: the search over the overlay finds that the ends are apart, and the one in full, lost in a town on each side, ends at its limit. */
    @Test
    fun aLongDriveWhoseSearchInFullEndsAtItsLimitKeepsTheBlocksItMet() {
        fun town(x: Int): List<Pair<WayClass, List<Pair<Double, Double>>>> = (4..28).flatMap { k ->
            listOf(WayClass.MINOR to (4..28).map { x + it / 32.0 to k / 32.0 }, WayClass.MINOR to (4..28).map { x + k / 32.0 to it / 32.0 })
        }
        val roads = listOf(0.5 to 5.125, 5.875 to 11.125, 11.875 to 16.5).map { (a, b) -> WayClass.TERTIARY to listOf(a to 0.5, b to 0.5) }
        for (quick in listOf(false, true)) {
            val w = World(roads + town(5) + town(11))
            w.built += w.held - (8 to 0)
            fun route() = w.router(quick, overlay(), maxSettled = 300).route(lat(0.5), lon(1.5), lat(0.5), lon(15.5), TravelMode.DRIVE)
            assertEquals(RouteFailure.SEARCH_LIMIT, assertIs<RouteResult.Failed>(route(), "quick $quick").reason)
            assertEquals(listOf(8 to 0), w.gaps(), "quick $quick")
            w.built += w.gaps()
            found(route()) // over the overlay, within the same limit
        }
    }

    private companion object {
        const val X0 = 300
        const val Y0 = 700
        fun lon(x: Double) = (X0 + x) / 2048 * 360 - 180
        fun lat(y: Double) = WebMercator.yToLat(Y0 + y, 11)
    }
}
