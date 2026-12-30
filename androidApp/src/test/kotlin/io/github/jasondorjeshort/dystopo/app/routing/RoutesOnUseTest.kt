package io.github.jasondorjeshort.dystopo.app.routing

import io.github.jasondorjeshort.dystopo.geo.WebMercator
import io.github.jasondorjeshort.dystopo.render.ContourUnits
import io.github.jasondorjeshort.dystopo.render.UnitFormat
import io.github.jasondorjeshort.dystopo.routing.Crow
import io.github.jasondorjeshort.dystopo.routing.Handover
import io.github.jasondorjeshort.dystopo.routing.MetGaps
import io.github.jasondorjeshort.dystopo.routing.PieceFile
import io.github.jasondorjeshort.dystopo.routing.RouteFailure
import io.github.jasondorjeshort.dystopo.routing.RouteJoin
import io.github.jasondorjeshort.dystopo.routing.RouteLayer
import io.github.jasondorjeshort.dystopo.routing.RouteResult
import io.github.jasondorjeshort.dystopo.routing.TravelMode
import io.github.jasondorjeshort.dystopo.routing.WayClass
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** T578e: a drive over the major roads, with a [straight] line for one of its ways on or off them, or without. */
internal fun joinOf(straight: Boolean) = RouteJoin("a", "b", listOf(Handover("in", if (straight) RouteLayer.STRAIGHT else RouteLayer.CONNECTOR, 9.0, null, null, WayClass.PRIMARY, 46.0, -121.0, 46.0, -121.0)), 1, false, 1, 1, 1, straight)

/** T578b: the way over map blocks ([RouteBlocks]) and what a route that stops says ([RouteStop]). Paradise and its road are public places. */
class RoutesOnUseTest {
    /** Squares drawn as a map: `#` a piece, `o` a hole (held, no piece), anything else not held. */
    private class Ground(vararg val rows: String) {
        private fun at(s: Square) = rows.getOrNull(s.y - 700)?.getOrNull(s.x - 300)
        fun has(s: Square) = at(s) == '#'
        fun held(s: Square) = at(s) == '#' || at(s) == 'o'
    }
    private fun sq(x: Int, y: Int) = Square(300 + x, 700 + y)

    @Test
    fun aThirdMapBetweenTwoJoinsThemAndAGapPartsThem() {
        val g = Ground("##.....##", "########.", "..#...##.")
        assertTrue(RouteBlocks.chain(listOf(sq(0, 0)), listOf(sq(7, 0)), g::has).found)
        assertEquals(10, RouteBlocks.chain(listOf(sq(0, 0)), listOf(sq(7, 0)), g::has).blocks.size)
        val gap = Ground("##..##")
        assertFalse(RouteBlocks.chain(listOf(sq(0, 0)), listOf(sq(5, 0)), gap::has).found)
        assertFalse(RouteBlocks.chain(listOf(sq(0, 0)), listOf(sq(1, 1)), Ground("#.", ".#")::has).found, "a corner is no way")
        assertFalse(RouteBlocks.chain(listOf(sq(0, 0)), listOf(sq(9, 9)), g::has).found, "an end on no map")
    }

    @Test
    fun theHolesOnTheWayAreTheFewestThatGiveAShortOne() {
        val short = Ground("##oo##", "#....#", "######")
        val way = RouteBlocks.chain(listOf(sq(0, 0)), listOf(sq(5, 0)), short::held, short::has).blocks
        assertEquals(listOf(sq(2, 0), sq(3, 0)), way.filterNot(short::has), "two pieces built save four blocks round")
        val long = Ground("#ooooo#", "#######")
        val round = RouteBlocks.chain(listOf(sq(0, 0)), listOf(sq(6, 0)), long::held, long::has)
        assertTrue(round.found && round.blocks.all(long::has), "five built save one block round")
    }

    @Test
    fun aMapsFirstRoutesDoNotKeepToWhatEarlierOnesBuilt() {
        val g = Ground("#oo#", "#..#", "####")
        fun way(g: Ground, to: Square) = RouteBlocks.way(sq(0, 0), to, { true }, at(g))
        val w = way(g, sq(3, 0))
        assertTrue(w.connected, "a route is found meanwhile")
        assertEquals(listOf(sq(1, 0), sq(2, 0)), w.holes, "though pieces lead round")
        assertEquals(false to 2, way(Ground("#oo#"), sq(3, 0)).let { it.connected to it.holes.size })
        assertEquals(true to 0, way(Ground("####"), sq(3, 0)).let { it.connected to it.holes.size })
        assertEquals(false to 0, way(Ground("#..#"), sq(3, 0)).let { it.connected to it.holes.size }, "no ground between, nothing to build")
        assertFalse(RouteBlocks.way(sq(0, 0), sq(3, 0), { it.x != 301 || it.y != 700 }, at(Ground("####"))).connected, "no map lies there")
    }

    @Test
    fun aRouteWaitsForItsWayWhenItIsShortOrThereIsNoOther() {
        val ten = 10 * RouteBlocks.PIECE_MS
        assertTrue(RouteBlocks.awaits(drive = false, connected = false, pieces = 500, leftMs = 0), "a walk crosses on nothing else")
        assertFalse(RouteBlocks.awaits(drive = false, connected = true, pieces = 11, leftMs = ten), "one round is shown meanwhile")
        assertFalse(RouteBlocks.awaits(drive = true, connected = false, pieces = 11, leftMs = ten), "a drive crosses on the major roads")
        assertTrue(RouteBlocks.awaits(drive = true, connected = false, pieces = 10, leftMs = ten))
        assertTrue(RouteBlocks.awaits(drive = true, connected = true, pieces = 10, leftMs = ten))
    }

    /** T573b: what a download still brings on the straight way between the ends, and only that. */
    @Test
    fun theGroundThatADownloadBringsOnTheWay() {
        val line = (0..5).map { sq(it, 0) }
        val asked = setOf(sq(1, 0), sq(2, 0), sq(3, 0), sq(2, 1))
        val looked = ArrayList<Square>()
        assertTrue(RouteBlocks.coming(line, asked) { looked += it; it == sq(1, 0) })
        assertEquals(listOf(sq(1, 0), sq(2, 0)), looked, "of the line, up to the first that it brings")
        assertFalse(RouteBlocks.coming(line, asked) { true })
    }

    @Test
    fun aSearchThatGivesUpSaysSo() {
        val c = RouteBlocks.chain(listOf(sq(0, 0)), listOf(sq(500, 0)), { it.y == 700 }, most = 100)
        assertTrue(c.gaveUp && !c.found)
        assertEquals(100, RouteBlocks.group(listOf(sq(0, 0)), most = 100) { true }.size)
        val g = Ground("##.#")
        assertEquals(setOf(sq(0, 0), sq(1, 0)), RouteBlocks.group(listOf(sq(0, 0)), has = g::has))
    }

    @Test
    fun aRoutesBlocksAreThoseItsLineRunsThrough() {
        fun p(x: Double, y: Double) = WebMercator.yToLat(y, 11) to WebMercator.xToLon(x, 11)
        assertEquals(listOf(sq(0, 0), sq(1, 0), sq(2, 0), sq(2, 1)), RouteBlocks.along(listOf(p(300.5, 700.5), p(302.5, 700.5), p(302.5, 701.2))).toList())
        assertEquals(listOf(sq(0, 0)), RouteBlocks.along(listOf(p(300.5, 700.5))).toList())
        val (la, lo) = p(300.999, 700.5)
        assertEquals(setOf(sq(0, 0), sq(1, 0)), RouteBlocks.near(la, lo, 500.0).toSet())
        assertEquals(sq(0, 0), RouteBlocks.near(la, lo, 500.0).first())
    }

    // ---- where a route stops ----

    private val piece = PieceFile(0, 0) { _, _ -> ByteArray(0) }
    private fun at(g: Ground): (Square) -> PieceFinder.At = { s -> PieceFinder.At(g.held(s), piece.takeIf { g.has(s) }) }
    private val edge = WebMercator.yToLat(700.5, 11) to WebMercator.xToLon(300.99, 11) // 200 m short of the next block

    @Test
    fun aWayStopsForWhatLiesBeyondIt() {
        fun why(g: Ground, p: Pair<Double, Double> = edge, out: Boolean = false, building: Boolean = false, refused: Boolean = false) = RouteStop.why(p.first, p.second, at(g), { out }, { refused }) { building }
        assertEquals(RouteStop.Why.PREPARING, why(Ground("#o"), building = true))
        assertEquals(RouteStop.Why.UNBUILT, why(Ground("#o")), "cancelled, or past what one plan builds")
        assertEquals(RouteStop.Why.UNREAD, why(Ground("#o"), out = true))
        assertEquals(RouteStop.Why.REFUSED, why(Ground("#o"), refused = true), "to plan again would not help")
        assertEquals(RouteStop.Why.PREPARING, why(Ground("#o"), refused = true, building = true))
        assertEquals(RouteStop.Why.UNREAD, why(Ground("#o"), out = true, refused = true))
        assertEquals(RouteStop.Why.EDGE, why(Ground("#")))
        assertEquals(RouteStop.Why.ENDS, why(Ground("##")))
        assertEquals(RouteStop.Why.ENDS, why(Ground("#o"), WebMercator.yToLat(700.5, 11) to WebMercator.xToLon(300.5, 11)), "in the middle of a block")
    }

    @Test
    fun aRouteThatStopsNamesThePlace() {
        val km = UnitFormat.distance(3200.0, ContourUnits.METERS)
        assertEquals("No way through: the trails and roads from the start stop near Paradise, $km from the end. The downloaded map ends there.", RouteStop.sentence(true, "Paradise", 3200.0, RouteStop.Why.EDGE, ContourUnits.METERS, drive = false))
        assertEquals("No route yet: the roads open to cars to the end begin $km from the start. Part of the map is still being prepared.", RouteStop.sentence(false, null, 3200.0, RouteStop.Why.PREPARING, ContourUnits.METERS, drive = true))
        assertTrue(RouteStop.sentence(true, null, 3200.0, RouteStop.Why.UNBUILT, ContourUnits.METERS, drive = false).endsWith("from the end. Part of the map was not prepared; plan the route again to go on."))
        assertTrue(RouteStop.sentence(true, null, 3200.0, RouteStop.Why.REFUSED, ContourUnits.METERS, drive = false).endsWith("from the end. Part of the map was not prepared: it needs more memory than this phone has free."))
        val f = RouteResult.Failed(RouteFailure.NOT_CONNECTED, "the search's words", mapOf("stopLat" to edge.first, "stopLon" to edge.second, "stopRoad" to "Stevens Canyon Road", "stopM" to 3200.0, "stopSide" to "start"))
        fun named(f: RouteResult.Failed, place: String?) = RouteStop.named(f, at(Ground("##")), { false }, { false }, { false }, { _, _ -> place }, ContourUnits.METERS, drive = false)
        val r = named(f, null)
        assertEquals("No way through: the trails and roads from the start stop near Stevens Canyon Road, $km from the end.", r.message)
        assertEquals(listOf("Stevens Canyon Road", "ends", "the search's words"), listOf("stopPlace", "stopWhy", "search").map { r.details[it] })
        assertTrue("near Paradise," in named(f, "Paradise").message)
        assertEquals(listOf(sq(1, 0)), RouteStop.gap(f, at(Ground("#o"))), "built next, the way may go on")
        for (g in listOf(Ground("#"), Ground("##"))) assertEquals(emptyList(), RouteStop.gap(f, at(g)))
        assertEquals(emptyList(), RouteStop.gap(f.copy(reason = RouteFailure.SEARCH_LIMIT), at(Ground("#o"))))
        assertEquals(setOf(sq(9, 9), sq(0, 0), sq(1, 0)), RouteStop.looked(f, listOf(sq(9, 9))), "what may have changed: its ends, and round its stop")
        assertEquals(setOf(sq(9, 9)), RouteStop.looked(f.copy(details = emptyMap()), listOf(sq(9, 9))))
        // Any other failure, and one with no place, keeps its words.
        for (other in listOf(f.copy(reason = RouteFailure.SEARCH_LIMIT), f.copy(details = emptyMap()))) assertSame(other, named(other, "Paradise"))
    }

    /** T578b: "No way through" never stands while a block the search met is still to be built, wherever it lies. */
    @Test
    fun whatASearchMetIsWhatIsBuiltAndWhatIsSaid() {
        val g = Ground("##.", "ooo", "##o")
        fun met(vararg s: Pair<Square, Double>) = s.map { (q, b) -> MetGaps.Gap(q.x, q.y, b) }
        val f = RouteResult.Failed(RouteFailure.NOT_CONNECTED, "the search's words", mapOf("stopLat" to edge.first, "stopLon" to edge.second, "stopM" to 3200.0, "stopSide" to "start"))
        val blocks = met(sq(2, 1) to 10.0, sq(0, 0) to 11.0, sq(0, 1) to 12.0)
        assertEquals(listOf(sq(2, 1), sq(0, 1)), RouteStop.gaps(f, blocks, true, at(g)), "in their order, without the one built since")
        assertEquals(emptyList(), RouteStop.gaps(f.copy(reason = RouteFailure.END_OFF_NETWORK), blocks, true, at(g)))
        assertEquals(listOf(sq(1, 0)), RouteStop.gaps(f, emptyList(), true, at(Ground("#o"))), "a road drawn short of the border meets none")
        val route = RouteResult.Found(Crow.plan(46.78, -121.74, 46.79, -121.73, null))
        val under = met(sq(2, 1) to route.plan.cost - 1, sq(0, 1) to route.plan.cost + 1)
        assertEquals(listOf(sq(2, 1)), RouteStop.gaps(route, under, true, at(g)), "one past its cost cannot better it")
        assertEquals(2, RouteStop.gaps(route, under, false, at(g)).size, "priced in another measure")
        fun said(leftOut: Boolean = false, refused: Boolean = false, building: Boolean = false, gaps: List<Square> = listOf(sq(2, 1))) =
            RouteStop.named(f, at(Ground("##")), { leftOut }, { refused }, { building }, { _, _ -> null }, ContourUnits.METERS, drive = false, gaps = gaps)
        assertEquals(listOf("unbuilt", "unread", "refused", "preparing", "ends"), listOf(said(), said(leftOut = true), said(refused = true), said(building = true), said(gaps = emptyList())).map { it.details["stopWhy"] })
        for (r in listOf(said(), said(leftOut = true), said(refused = true), said(building = true))) assertTrue(r.message.startsWith("No route yet: ") && "art of the map" in r.message, r.message)
        assertTrue(said(gaps = emptyList()).message.startsWith("No way through: "))
        // T578d: it ended for want of memory, whatever pieces it met until then.
        val short = f.copy(reason = RouteFailure.SEARCH_LIMIT, message = MEMORY_SHORT, details = mapOf("reason" to "memory"))
        assertSame(short, RouteStop.named(short, at(Ground("##")), { false }, { false }, { false }, { _, _ -> null }, ContourUnits.METERS, drive = true, gaps = listOf(sq(2, 1))))
    }

    /** T578c. */
    @Test
    fun allThatIsLeftIsByTheSearchsBoundWhereItHolds() {
        val g = Ground("##.", "ooo", "##o")
        val far = listOf(MetGaps.Gap(302, 701, 10.0), MetGaps.Gap(300, 700, 11.0), MetGaps.Gap(302, 702, 12.0))
        val route = RouteResult.Found(Crow.plan(46.78, -121.74, 46.79, -121.73, null).copy(mode = TravelMode.BIKE))
        assertEquals(listOf(sq(2, 1), sq(2, 2), sq(0, 1)), RouteStop.left(route, listOf(sq(2, 1), sq(0, 1)), { far }, at(g)), "those that were met with them, none that has its piece")
        assertNull(RouteStop.left(route, listOf(sq(2, 1)), { null }, at(g)), "it was cut short: not known to be all")
        // A drive's bound is a motorway's all the way, and of one joined over the major roads it does not know the ends: it keeps to what it meets, and nothing is looked for.
        assertNull(RouteStop.left(RouteResult.Found(route.plan.copy(mode = TravelMode.DRIVE)), listOf(sq(2, 1)), { error("not asked") }, at(g)))
        assertNull(RouteStop.left(RouteResult.Failed(RouteFailure.NOT_CONNECTED, "stopped"), listOf(sq(2, 1)), { error("not asked") }, at(g)))
    }

    /** T578b: a search that ended at its limit, or a drive with no major roads to go on over, may have met what joins the ends. */
    @Test
    fun aSearchThatEndedAtItsLimitAsksForWhatItMet() {
        val g = Ground("##.", "ooo", "##o")
        val blocks = listOf(MetGaps.Gap(302, 701, 10.0), MetGaps.Gap(300, 700, 11.0), MetGaps.Gap(300, 701, 12.0))
        for (reason in listOf(RouteFailure.SEARCH_LIMIT, RouteFailure.ROADS_MISSING)) {
            val f = RouteResult.Failed(reason, "the search's words")
            assertEquals(listOf(sq(2, 1), sq(0, 1)), RouteStop.gaps(f, blocks, true, at(g)), "$reason")
            assertEquals(emptyList(), RouteStop.gaps(f, emptyList(), true, at(g)), "$reason: it met none, so nothing is known to help")
        }
        val f = RouteResult.Failed(RouteFailure.SEARCH_LIMIT, "the search's words", mapOf("expanded" to 600_000))
        fun said(leftOut: Boolean = false, refused: Boolean = false, building: Boolean = false, gaps: List<Square> = listOf(sq(2, 1))) =
            RouteStop.named(f, at(g), { leftOut }, { refused }, { building }, { _, _ -> null }, ContourUnits.METERS, drive = false, gaps = gaps)
        assertEquals("No route yet. Part of the map was not prepared; plan the route again to go on.", said().message)
        assertEquals("No route yet. Part of the map could not be read.", said(leftOut = true).message)
        assertEquals(listOf("unbuilt", "unread", "refused", "preparing"), listOf(said(), said(leftOut = true), said(refused = true), said(building = true)).map { it.details["stopWhy"] })
        assertEquals("the search's words", said().details["search"])
        assertSame(f, said(gaps = emptyList()), "too long, or not joined: its own words")
    }

    /** T578d: the blocks to build that a joined drive runs over: from each end on, as far as the ground there is held, in its order. */
    @Test
    fun aJoinedDrivesOwnBlocksAreThoseOfTheMapsAtItsEnds() {
        fun mid(x: Int) = WebMercator.yToLat(700.5, 11) to WebMercator.xToLon(300.5 + x, 11)
        fun unbuilt(vararg rows: String, start: Boolean = true, end: Boolean = true): List<Square> {
            val (a, b) = mid(0) to mid(rows[0].length - 1)
            val r = RouteResult.Found(Crow.plan(a.first, a.second, b.first, b.second, null))
            return RouteStop.joined(r, LongRoutes.Pieces(listOf(start, end)), at(Ground(*rows))).also { assertFalse(it.straight) }.unbuilt
        }
        assertEquals(listOf(sq(1, 0), sq(3, 0), sq(6, 0)), unbuilt("#o#o..o#"))
        assertEquals(listOf(sq(1, 0)), unbuilt("#o.o.##"), "another map's ground on the way does not hang together with either end")
        assertEquals(listOf(sq(5, 0)), unbuilt("#o...o#", start = false), "nor is there anything to build at an end whose map is no pieces")
        assertEquals(emptyList(), unbuilt("##..##"))
        // The ground of an end's map that the route leaves and comes back to hangs together beside it.
        assertEquals(listOf(sq(1, 0), sq(3, 0), sq(6, 0)), unbuilt("#o.o..o#", "####...."))
        assertEquals(listOf(sq(3, 0), sq(5, 0)), unbuilt("#..o.o#", "...oooo", start = false))
        val failed = RouteStop.joined(RouteResult.Failed(RouteFailure.NOT_CONNECTED, "no route"), LongRoutes.Pieces(listOf(true, true)), at(Ground("#o")))
        assertEquals(false to emptyList<Square>(), failed.straight to failed.unbuilt)
        assertNull(failed.hoped, "nothing was looked for")
    }

    /** T578e: of the way there could be, the blocks still to be built on the ground that hangs together with an end's, in its order, with a route or without; that there are none is said beside a route alone. */
    @Test
    fun theBlocksOfTheWayHopedForAreThoseOfTheMapsAtItsEnds() {
        fun mid(x: Int) = WebMercator.yToLat(700.5, 11) to WebMercator.xToLon(300.5 + x, 11)
        fun hoped(row: String, vararg tiles: Int): List<Square>? {
            val (a, b) = mid(0) to mid(row.length - 1)
            val of = LongRoutes.Pieces(listOf(true, true), MetGaps.Hope(1.0, tiles.map { sq(it, 0).x to sq(it, 0).y }, listOf(a, b), 9))
            val found = RouteStop.joined(RouteResult.Found(Crow.plan(a.first, a.second, b.first, b.second, null)), of, at(Ground(row))).hoped
            assertEquals(found?.ifEmpty { null }, RouteStop.joined(RouteResult.Failed(RouteFailure.NOT_CONNECTED, "no route"), of, at(Ground(row))).hoped, "without a route none is no answer")
            return found
        }
        assertEquals(listOf(sq(6, 0), sq(1, 0)), hoped("#o.o..o#", 6, 1, 3), "not the ground of another map halfway")
        assertEquals(listOf(sq(1, 0)), hoped("#o..#", 1, 4), "one that has come since is not asked for")
        assertEquals(emptyList(), hoped("#o..#"))
    }

    /** T578e: that no way is hoped for is an answer beside a route on roads alone; beside a straight line or no route it is none, and is not kept for the next plan. */
    @Test
    fun noWayHopedForSettlesOnlyARouteOnRoadsAlone() {
        fun mid(x: Int) = WebMercator.yToLat(700.5, 11) to WebMercator.xToLon(300.5 + x, 11)
        val (a, b) = mid(0) to mid(4)
        val plan = Crow.plan(a.first, a.second, b.first, b.second, null)
        val none = MetGaps.Hope(null, emptyList(), listOf(a, b), 9)
        val elsewhere = MetGaps.Hope(1.0, listOf(sq(2, 0).x to sq(2, 0).y), listOf(a, b), 9) // on no end's ground
        for ((r, settles) in listOf(
            RouteResult.Found(plan.copy(join = joinOf(straight = false))) to true, RouteResult.Found(plan.copy(join = joinOf(straight = true))) to false,
            RouteResult.Failed(RouteFailure.NOT_CONNECTED, "no route") to false,
        )) {
            for (h in listOf(none, elsewhere)) assertEquals(if (settles) emptyList<Square>() else null, RouteStop.joined(r, LongRoutes.Pieces(listOf(true, true), h), at(Ground("#...o"))).hoped)
            val kept = DrivesSettled { x, y -> x == y }
            LongRoutes.noteHope(kept, "drive", r, none, "ground", 5)
            assertEquals(settles, kept.has("drive", "ground", 5))
            LongRoutes.noteHope(kept, "other", r, elsewhere, "ground", 5)
            LongRoutes.noteHope(kept, "other", r, null, "ground", 5)
            assertFalse(kept.has("other", "ground", 5))
        }
    }

    /** T578d: a route found before goes on standing only on the pieces it was planned on: an area removed or a piece built anew may have taken its way. */
    @Test
    fun aRouteStandsWhileThePiecesItRunsOnAreThere() {
        fun mid(x: Int) = WebMercator.yToLat(700.5, 11) to WebMercator.xToLon(300.5 + x, 11)
        val (a, b) = mid(0) to mid(4)
        val r = RouteResult.Found(Crow.plan(a.first, a.second, b.first, b.second, null))
        fun over(rows: String, key: String = "k1"): (Square) -> PieceFinder.At = at(Ground(rows)).let { g -> { s -> g(s).let { PieceFinder.At(it.held, it.file, key) } } }
        val was = over("##..#")
        assertTrue(RouteStop.stands(r, was, over("##..#")))
        assertTrue(RouteStop.stands(r, was, over("####o")).not(), "a piece it ran on is gone")
        assertTrue(RouteStop.stands(r, was, over("#####")), "pieces that came beside those it ran on")
        assertFalse(RouteStop.stands(r, was, over("##...")), "the area at its end was removed")
        assertFalse(RouteStop.stands(r, was, over("##..#", key = "k2")), "built anew of other tiles")
    }

    /** T578d: a drive between two maps apart knows no place where its way stops, and says "No route" for good only with every piece it met. */
    @Test
    fun aDriveOverTheMajorRoadsSaysWhatIsMissing() {
        val g = Ground("##.", "ooo", "##o")
        val f = RouteResult.Failed(RouteFailure.NOT_CONNECTED, "no route across the major roads joins A and B", mapOf("expanded" to 277_125, "entries" to 85, "exits" to 4))
        assertEquals(listOf(sq(2, 1)), RouteStop.gaps(f, listOf(MetGaps.Gap(302, 701, 10.0)), true, at(g)))
        fun said(refused: Boolean = false, building: Boolean = false, gaps: List<Square> = listOf(sq(2, 1))) =
            RouteStop.named(f, at(g), { false }, { refused }, { building }, { _, _ -> error("no place to name") }, ContourUnits.METERS, drive = true, gaps = gaps)
        assertEquals("No route yet. Part of the map was not prepared; plan the route again to go on.", said().message)
        assertEquals(listOf("unbuilt", "refused", "preparing"), listOf(said(), said(refused = true), said(building = true)).map { it.details["stopWhy"] })
        assertEquals(f.message, said().details["search"])
        assertSame(f, said(gaps = emptyList()))
    }

    @Test
    fun aBlockWithoutAPieceNearerThanTheRoadTakenIsSaid() {
        val far = WebMercator.yToLat(700.5, 11) to WebMercator.xToLon(300.5, 11) // in the middle of a block
        fun route(startM: Double) = Crow.plan(edge.first, edge.second, far.first, far.second, null).let { RouteResult.Found(it.copy(start = it.start.copy(distanceM = startM))) }
        fun beside(r: RouteResult, g: Ground = Ground("#o"), from: Pair<Double, Double> = edge, to: Pair<Double, Double> = far) = RouteStop.beside(r, from, to, 300.0, at(g))
        assertTrue(beside(route(250.0)), "the border is some 130 m away: a nearer road may lie past it")
        assertFalse(beside(route(20.0)))
        assertFalse(beside(route(250.0), Ground("##")) || beside(route(250.0), Ground("#")), "a piece, or no map there")
        assertTrue(beside(RouteResult.Failed(RouteFailure.START_OFF_NETWORK, "off")))
        assertFalse(beside(RouteResult.Failed(RouteFailure.END_OFF_NETWORK, "off")), "the other end")
        assertTrue(beside(RouteResult.Failed(RouteFailure.END_OFF_NETWORK, "off"), from = far, to = edge))
        assertFalse(beside(RouteResult.Failed(RouteFailure.NOT_CONNECTED, "apart")))
        assertEquals("No trail or road within 300 m of the start. Preparing routes was cancelled; plan the route again to go on", twoLines("No trail or road within 300 m of the start.", askEndedLine(GraphBuilds.End.CANCELLED, found = false)))
        assertEquals(WAY_UNBUILT, RoutePlanner.Planned(route(250.0), beside = true).let { foundLine(it.changed, it.ask != null, it.packName, it.areaBuilding?.name, it.unbuilt) })
    }

    // ---- the card's lines ----

    @Test
    fun theFirstLineThatHoldsIsShownUnderARoute() {
        fun line(changed: Boolean = false, preparing: Boolean = false, pack: String? = null, area: String? = null, unbuilt: Boolean = false) = foundLine(changed, preparing, pack, area, unbuilt)
        assertEquals(MAP_UPDATED, line(changed = true, preparing = true, pack = "Rainier", area = "Rainier", unbuilt = true))
        assertEquals(WAY_PREPARING, line(preparing = true, pack = "Rainier", unbuilt = true))
        assertEquals(packBuildingLine("Rainier"), line(pack = "Rainier", unbuilt = true))
        assertEquals(stillBuildingLine("Rainier"), line(preparing = true, area = "Rainier", unbuilt = true), "it runs on the roads near each end")
        assertEquals("Part of the map was not prepared; this route does without it", line(unbuilt = true))
        assertEquals(null, line())
    }

    @Test
    fun aRouteWithNothingAtAnEndSaysWhatBecameOfItsPieces() {
        assertEquals(stillPreparingLine(1, 4), noPiecesLine(1 to 4, null))
        assertEquals("Preparing routes was cancelled; plan the route again to go on", noPiecesLine(null, GraphBuilds.End.CANCELLED))
        assertEquals("Routes here could not be prepared", noPiecesLine(null, GraphBuilds.End.FAILED))
        assertEquals(null, noPiecesLine(null, null), "the map's own state says it")
        assertEquals("The start is off the network. Map updated since this was built", updatedLine("The start is off the network"))
        assertEquals("It stops there. Map updated since this was built", updatedLine("It stops there."))
    }

    @Test
    fun aLongDrivesCellsHaveTheirBound() {
        assertEquals(32L shl 20, RoutePlanner.driveOverlay.maxBytes, "kept between drives, on a phone")
    }
}
