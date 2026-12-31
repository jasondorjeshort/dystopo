package io.github.jasondorjeshort.dystopo.app.routing

import io.github.jasondorjeshort.dystopo.routing.Crow
import io.github.jasondorjeshort.dystopo.routing.GraphGone
import io.github.jasondorjeshort.dystopo.routing.MetGaps
import io.github.jasondorjeshort.dystopo.routing.PlannedRoute
import io.github.jasondorjeshort.dystopo.routing.RouteFailure
import io.github.jasondorjeshort.dystopo.routing.RouteResult
import io.github.jasondorjeshort.dystopo.routing.TravelMode
import io.github.jasondorjeshort.dystopo.routing.DrivePreference
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** T578b: the order a route is planned in over pieces ([RouteSteps]). */
class RouteStepsTest {
    private val a = Square(300, 700)
    private val b = Square(301, 700)
    private val found = RouteResult.Found(Crow.plan(46.78, -121.74, 46.79, -121.73, null))
    private val stopped = RouteResult.Failed(RouteFailure.NOT_CONNECTED, "stopped")

    /** The app: a network is the blocks it was told to look at; each step is written to [did]. */
    private inner class App(
        route: App.(Set<Square>) -> RouteResult, gaps: App.(Set<Square>) -> List<Square> = { emptyList() }, check: App.(Set<Square>, RouteResult) -> PieceFinder.Check? = { _, _ -> null },
        waiting: App.() -> RouteAsk.State? = { null }, val builds: Boolean = true, val slow: Boolean = false,
        /** The blocks under a route that was found; how many pieces a step brings; whether a found route waits for them. */
        better: App.(Set<Square>) -> List<Square> = { emptyList() }, val brings: (Collection<Square>) -> Int = { it.size }, val soon: Boolean = true,
        /** The pieces are made by another build meanwhile, an area's. */
        val byOthers: Boolean = false,
        /** T578c: all the blocks a better route could run through; the step that is cancelled when its first three pieces are there. */
        left: App.(Set<Square>) -> List<Square>? = better, val cancelled: Int = 0,
        /** T578c: the blocks that have a piece from before, and those that cannot be built. */
        held: Set<Square> = emptySet(), val failing: Set<Square> = emptySet(),
        /** T578d: what a drive over the major roads is like that is planned on these blocks. */
        joined: App.(Set<Square>) -> RouteSteps.Joined? = { null },
        /** T578d: whether the pieces under a route that was found are there as they were. */
        val stands: Boolean = true,
        /** T578d: after so many steps nothing more is there soon. */
        val soonFor: Int = Int.MAX_VALUE,
    ) : RouteSteps.On<Set<Square>> {
        private val onRoute = route
        private val onGaps = gaps
        private val onBetter = better
        private val onLeft = left
        private val onCheck = check
        private val onWaiting = waiting
        private val onJoined = joined
        val did = ArrayList<String>()
        val asked = ArrayList<Square>()
        val pieces = held.toMutableSet()
        var routes = 0
        override fun network(checked: Set<Square>) = checked
        override fun waiting(net: Set<Square>) = onWaiting(this)
        override fun route(net: Set<Square>): RouteResult {
            routes++
            did += "route"
            return onRoute(this, net)
        }
        override fun joined(net: Set<Square>, r: RouteResult) = onJoined(this, net)
        override fun gaps(net: Set<Square>, r: RouteResult) = if (r is RouteResult.Failed) onGaps(this, net) else onBetter(this, net)
        override fun left(net: Set<Square>, r: RouteResult) = onLeft(this, net)
        override fun lacks(net: Set<Square>, blocks: Collection<Square>) = blocks.filter { it !in pieces }
        override fun soon(blocks: Collection<Square>) = soon && steps <= soonFor
        override fun stands(was: Set<Square>, r: RouteResult.Found, now: Set<Square>) = stands
        override fun check(net: Set<Square>, r: RouteResult) = onCheck(this, net, r)
        private var steps = 0
        override fun ask(blocks: Collection<Square>): RouteAsk.State? = if (!builds || cancelled in 1..steps) null else { steps++; did += "ask"; asked += blocks; RouteAsk.State(blocks.toList(), RouteAsk.Plan(true)) }
        override fun await(s: RouteAsk.State) {
            did += "await"
            if (slow) return
            val came = s.blocks.filter { it !in failing }.take(if (steps == cancelled) 3 else brings(s.blocks))
            pieces += came
            s.done = came.size
            s.built.set(if (byOthers) 0 else s.done)
            s.status = if (steps == cancelled) "cancelled" else "ready"
            if (steps == cancelled) s.plan.cancelled = true
        }
        fun run(user: Boolean = true, before: RouteSteps.Course = RouteSteps.Course()) = RouteSteps(this, user, before).run()
    }

    @Test
    fun whereTheWayStopsTheBlocksBeyondAreBuiltUntilItGetsThere() {
        val app = App({ if (routes == 3) found else stopped }, gaps = { listOf(Square(300 + routes, 700)) })
        val out = app.run()
        assertSame(found, out.result)
        assertNull(out.ask)
        assertEquals(listOf("route", "ask", "await", "route", "ask", "await", "route"), app.did)
        assertEquals(setOf(Square(301, 700), Square(302, 700)), out.net, "looked at anew")
    }

    @Test
    fun onePlanBuildsOnlySoManyGaps() {
        val app = App({ stopped }, gaps = { List(5) { Square(300 + routes * 5 + it, 700) } })
        app.run()
        assertEquals(5 * RouteSteps.MOST_ROUNDS, app.asked.size)
        val many = App({ stopped }, gaps = { List(100) { Square(300 + it, 700) }.filter { it !in this.asked } })
        many.run()
        assertEquals(List(100) { Square(300 + it, 700) }, many.asked, "all of them, in their order")
        assertEquals(1 + 5, many.routes, "${RouteSteps.MOST_GAPS} at a time")
        val same = App({ stopped }, gaps = { listOf(b) })
        same.run()
        assertEquals(listOf(b), same.asked, "a block that stays a hole is asked for once")
        val none = App({ stopped }, gaps = { listOf(b) }, builds = false)
        assertNull(none.run().ask)
        assertEquals(1, none.routes, "cancelled, or left out: nothing is built and nothing planned again")
    }

    /** The blocks of the first drive on a map: no route, then one round after the other, some of them blocks that cannot be built. */
    @Test
    fun eachRoundNeedsAPieceThatCameOfTheLast() {
        val three = App({ if (routes == 4) found else stopped }, gaps = { listOf(Square(300 + routes, 700)) })
        val end = three.run()
        assertEquals(3, end.rounds)
        assertSame(found, end.result)
        val none = App({ stopped }, gaps = { listOf(a, b) }, brings = { 0 })
        val out = none.run()
        assertEquals(1, none.routes, "no piece came: the same plan would end the same way")
        assertEquals(listOf(a, b), none.asked)
        assertEquals(listOf(a, b), out.gaps, "and the card can say so")
        assertNull(out.ask)
        val one = App({ stopped }, gaps = { listOf(a, b) }, brings = { 1 })
        one.run()
        assertEquals(2, one.routes, "one could not be built: planned on the other, and not asked for again")
        assertEquals(listOf(a, b), one.asked)
    }

    /** An area's own build was at the same block when the route asked for it: "1 of 1 pieces, 0 built", and the route is planned on it. */
    @Test
    fun aPieceAnotherBuildMadeMeanwhileIsPlannedOnToo() {
        for (first in listOf(stopped, RouteResult.Found(Crow.plan(46.78, -121.74, 46.80, -121.73, null)))) {
            val left: App.(Set<Square>) -> List<Square> = { net -> listOf(b).filter { it !in net } }
            val app = App({ net -> if (b in net) found else first }, gaps = left, better = left, byOthers = true)
            val out = app.run()
            assertSame(found, out.result)
            assertEquals(listOf(b), app.asked)
            assertEquals(emptyList(), out.gaps, "nothing says that it was not prepared")
            val leftOut = App({ first }, gaps = left, better = left, brings = { 0 }, byOthers = true)
            assertEquals(listOf(b), leftOut.run().gaps, "left out: the card can say so")
            assertEquals(1, leftOut.routes, "and nothing is planned again")
        }
    }

    /** The route over six blocks removed: found, longer, and planned again on the blocks it met. */
    @Test
    fun aRouteThatMetBlocksUnderItsCostIsPlannedAgainOnThem() {
        val long = RouteResult.Found(Crow.plan(46.78, -121.74, 46.80, -121.73, null))
        val better: App.(Set<Square>) -> List<Square> = { net -> listOf(a, b).filter { it !in net } }
        val app = App({ net -> if (b in net) found else long }, better = better)
        val out = app.run()
        assertSame(found, out.result)
        assertEquals(listOf(a, b), app.asked)
        assertEquals(emptyList(), out.gaps)
        // Not within the wait: the long one is shown meanwhile, and the card plans again once they are built.
        val later = App({ long }, better = better, soon = false)
        val shown = later.run()
        assertSame(long, shown.result)
        assertEquals(listOf("route", "ask"), later.did)
        assertEquals(listOf(a, b), shown.ask?.blocks)
        assertEquals(1, shown.rounds)
        // Its last round: nothing more is asked for, and it is known that it does without them.
        val last = App({ long }, better = better).run(user = false, before = RouteSteps.Course(RouteSteps.MOST_ROUNDS))
        assertNull(last.ask)
        assertEquals(listOf(a, b), last.gaps)
        assertEquals(RouteSteps.MOST_ROUNDS, last.rounds)
        val declined = App({ long }, better = better, builds = false).run()
        assertEquals(listOf(a, b) to 0, declined.gaps to declined.rounds, "cancelled: the route stands, and says so")
    }

    // T578c: a route of the first use, by its cost: long, then the best one, which no later piece makes any better.
    private fun line(lat: Double) = RouteResult.Found(Crow.plan(46.78, -121.74, lat, -121.73, null))
    private val long = line(46.80)
    private fun far(n: Int) = List(n) { Square(400 + it, 700) }

    /** The bike route: each search met a block or two more under the route's cost, and it was planned six more times for nothing. */
    @Test
    fun onceARoundGainedNothingAllThatIsLeftIsOneRoundAndOnePlan() {
        val next: App.(Set<Square>) -> List<Square> = { listOf(Square(300 + routes, 700)) } // however many are built, one more
        val app = App({ if (routes == 1) long else found }, better = next, left = { far(30) })
        val out = app.run()
        assertEquals(listOf("route", "ask", "await", "route", "ask", "await", "route", "ask", "await", "route"), app.did, "it gained, it gained nothing, all that is left")
        assertEquals(1 + 1 + 30, app.asked.size)
        assertSame(found, out.result)
        assertTrue(out.course.last!!.whole)
        assertEquals(emptyList(), out.gaps, "the best there is, though a longer way still meets a block")
        assertEquals(listOf(null, 1, null, 1, null, 30, null), out.did.map { it["asked"] })
        assertEquals(listOf(false, false, true), out.did.mapNotNull { it["last"] })
        // As long as it gains, a round is the blocks that were met.
        val better = App({ line(46.90 - routes * 0.01) }, better = { if (routes < 5) listOf(Square(300 + routes, 700)) else emptyList() }, left = { error("not asked") })
        assertEquals(4, better.run().rounds)
        assertEquals(5, better.routes)
    }

    /** A drive on one map: its bound is a motorway's, so what one search meets is not all there is, and its rounds are those of T578b. */
    @Test
    fun aDriveOnOneMapThatMeetsNewBlocksAfterARoundWithoutGainStillAsksForThem() {
        val app = App({ long }, better = { if (routes < 5) listOf(Square(300 + routes, 700)) else emptyList() }, left = { null })
        val out = app.run()
        assertEquals(List(4) { Square(301 + it, 700) }, app.asked)
        assertEquals(4 to 5, out.rounds to app.routes)
        assertNull(out.course.last)
        assertEquals(List(4) { false }, out.did.mapNotNull { it["last"] })
        // And the card's own next plan of it goes on the same way.
        val shown = App({ long }, better = { listOf(b) }, left = { null }, soon = false).run(user = false, before = RouteSteps.Course(1, long.plan.cost))
        assertEquals(listOf(b), shown.ask?.blocks)
        assertNull(shown.course.last)
        // T578d: the rules of a joined drive are not its own, nor is what such a one has tried.
        assertTrue(out.did.none { "rule" in it })
        assertEquals(listOf(b), App({ long }, better = { listOf(b) }, left = { null }).also { it.run(user = false, before = RouteSteps.Course(1, tried = setOf(b), settled = 1.0)) }.asked)
    }

    // T578d: the rounds of a drive over the major roads, by what its route is like; the lines are cheaper the shorter they are.
    private fun clear(vararg unbuilt: Square) = RouteSteps.Joined(straight = false, unbuilt.toList())
    private fun clear(unbuilt: List<Square>) = RouteSteps.Joined(straight = false, unbuilt)
    private val straight = RouteSteps.Joined(straight = true, emptyList())
    private fun rules(out: RouteSteps.Outcome<*>) = out.did.mapNotNull { it["rule"] }

    /** A straight line: what the search met. Then the route's own blocks. Then the likeliest others, as long as they make it cheaper. */
    @Test
    fun aJoinedDriveIsBuiltAlongItsWayBeforeAnythingBesideIt() {
        val c = Square(302, 700)
        val app = App(
            { line(when (routes) { 1 -> 46.90; 2 -> 46.84; 3 -> 46.86; else -> 46.82 }) }, joined = { when (routes) { 1 -> straight; 2 -> clear(b, c); else -> clear() } },
            better = { if (routes == 1) listOf(a) else far(60) },
        )
        val out = app.run()
        assertEquals(listOf(1, 2, 3, 3), rules(out))
        assertEquals(listOf(a, b, c) + far(48), app.asked)
        assertEquals(listOf(1, 2, 24, 24), out.did.mapNotNull { it["asked"] })
        assertEquals(5, app.routes, "the last round gained nothing")
        assertEquals(emptyList(), out.gaps, "so the card has no line, whatever the search still meets")
        assertEquals(listOf(true, false, false, false, false), out.did.filter { "cost" in it }.map { it["straight"] })
        assertEquals(listOf(0, 2, 0, 0, 0), out.did.filter { "cost" in it }.map { it["unbuilt"] })
        val none = App({ stopped }, joined = { clear() }, gaps = { listOf(Square(300 + routes, 700)).filter { routes < 3 } }).run()
        assertEquals(listOf(1, 1), rules(none), "no route: what the search met")
    }

    // T578e
    /** A drive with a straight line in it. */
    private val straightLine = RouteResult.Found(long.plan.copy(join = joinOf(straight = true)))
    private fun hoped(vararg b: Square, unbuilt: List<Square> = emptyList(), straight: Boolean = false) = RouteSteps.Joined(straight, unbuilt, b.toList())

    /** The blocks of the way there could be, whatever the route is like; when there is no better way those the route runs over, and none it only met. */
    @Test
    fun theBlocksOfTheWayHopedForAreBuiltAndNoOthers() {
        val c = Square(302, 700)
        val app = App(
            { if (routes == 1) stopped else line(if (routes == 2) 46.90 else 46.95) }, gaps = { far(60) }, better = { far(60) },
            joined = { when (routes) { 1 -> hoped(a); 2 -> hoped(b, unbuilt = listOf(c), straight = true); 3 -> hoped(unbuilt = listOf(c)); else -> hoped() } },
        )
        val out = app.run()
        assertEquals(listOf(4, 4, 2), rules(out))
        assertEquals(listOf(a, b, c), app.asked, "a round that gained nothing is not the last one")
        assertTrue(out.settled)
        assertEquals(emptyList(), out.gaps)
    }

    /** No way hoped for is no proof beside a failure or a straight line: the drive goes on by what the search met, and says what is missing. */
    @Test
    fun aDriveWithNoRouteOrAStraightLineAsksOnThoughNoWayIsHopedFor() {
        fun none(r: RouteResult) = RouteStop.joined(r, LongRoutes.Pieces(listOf(true, true), MetGaps.Hope(null, emptyList(), listOf(46.78 to -121.74, 46.79 to -121.73), 9))) { PieceFinder.At(true, null) }
        val app = App(
            { listOf(stopped, straightLine, long)[routes - 1] }, gaps = { listOf(a) }, better = { if (routes == 2) listOf(b) else far(60) },
            joined = { none(listOf(stopped, straightLine, long)[routes - 1]).let { if (routes == 3) hoped() else it } },
        )
        val out = app.run()
        assertEquals(listOf(1, 1), rules(out))
        assertEquals(listOf(a, b), app.asked, "and nothing more once the route is found on roads alone")
        assertEquals(3, app.routes)
        val alone = App({ stopped }, gaps = { listOf(a) }, joined = { none(stopped) }, failing = setOf(a)).run()
        assertEquals(listOf(a), alone.gaps, "the card says that a part of the map is missing")
    }

    /** One that failed is not asked for again; what the search met is, as before. */
    @Test
    fun aWayHopedForOverABlockThatFailedLeavesTheOtherRules() {
        val app = App({ long }, better = { listOf(b).filter { it !in pieces } }, joined = { hoped(a) }, failing = setOf(a))
        val out = app.run()
        assertEquals(listOf(4, 3), rules(out))
        assertEquals(listOf(a, b), app.asked)
        assertEquals(listOf(a), out.gaps)
        assertFalse(out.settled)
    }

    @Test
    fun aLaterRoundIsFilledUpWithWhatTheSearchMet() {
        val app = App({ long }, better = { far(60).filter { it !in pieces } }, joined = { if (routes <= 4) hoped(Square(300 + routes, 700)) else hoped() })
        assertEquals(listOf(1, 1, 1, RouteSteps.MOST_GAPS), app.run().did.mapNotNull { it["asked"] })
    }

    /** The user plans the same drive again: the bound names other blocks for ever, and no round of them gains anything. */
    @Test
    fun aDriveWhoseRoundsAreOverIsPlannedOnceTheNextTime() {
        var n = 0
        fun app(joined: App.() -> RouteSteps.Joined = { clear() }, failing: Set<Square> = emptySet(), cancelled: Int = 0) =
            App({ long }, joined = { joined() }, better = { listOf(Square(400 + n++, 700)) }, failing = failing, cancelled = cancelled)
        val first = app()
        assertTrue(first.run().settled)
        val over = RouteSteps.Course(over = true)
        val again = app()
        val out = again.run(before = over)
        assertEquals(emptyList(), again.asked, "nothing is asked for")
        assertEquals(1, again.routes, "and one search does")
        assertTrue(out.settled, "so the third time is as the second")
        assertEquals(emptyList(), out.gaps, "the card has no line")
        val own = app().also { it.run(user = false, before = out.course) }
        assertEquals(emptyList(), own.asked, "nor does the card's own plan after it ask")

        // The way itself is still built, and what lies beside it is looked for again after that.
        val way = app({ clear(listOf(b).filter { it !in pieces }) })
        assertEquals(listOf(2, 3), rules(way.run(before = over)))
        val line = App({ long }, joined = { if (routes == 1) straight else clear() }, better = { if (routes == 1) listOf(a) else emptyList() })
        assertEquals(listOf(1), rules(line.run(before = over)))

        val lost = App({ if (routes == 1) stopped else long }, joined = { clear() }, gaps = { listOf(a) })
        assertEquals(listOf(1), rules(lost.run(before = over)), "no way without a piece that is gone")
    }

    /** Only rounds that ended by themselves are remembered: whatever cut them short, the next plan asks again. */
    @Test
    fun aDriveWhoseRoundsWereCutShortIsAskedForAgain() {
        var n = 0
        fun app(joined: App.() -> RouteSteps.Joined = { clear() }, failing: Set<Square> = emptySet(), cancelled: Int = 0, slow: Boolean = false, soon: Boolean = true, check: PieceFinder.Check? = null) =
            App({ long }, joined = { joined() }, better = { listOf(Square(400 + n++, 700)) }, check = { _, _ -> check }, failing = failing, cancelled = cancelled, slow = slow, soon = soon)
        assertTrue(app(check = PieceFinder.Check(listOf(a), false, emptyList(), emptyList())).run().settled)
        assertFalse(app(check = PieceFinder.Check(listOf(a), false, listOf(a), emptyList())).run().settled, "a piece under it is out of date, or was unreadable")
        assertFalse(app(slow = true).run().settled, "the time was over with a round at work")
        assertFalse(app(soon = false).run().settled, "a round too long to wait for")
        assertFalse(app(failing = setOf(Square(400 + n, 700))).run().settled, "a piece that failed is asked for the next time")
        assertFalse(app({ clear(b) }, failing = setOf(b)).run().settled, "one of its own way too")
        assertFalse(App({ long }, joined = { clear() }, better = { far(5) }, cancelled = 1).run().settled, "so is what a cancel left")
        assertFalse(App({ long }, joined = { clear(far(5).filter { it !in pieces }) }, better = { listOf(a) }, cancelled = 1).run().settled)
        assertFalse(App({ stopped }, joined = { clear() }).run().settled, "no route")
        assertFalse(App({ long }).run().settled, "no joined drive")
        assertFalse(App({ line(46.99 - routes * 0.01) }, joined = { clear() }, better = { far(300) }).run().settled, "the bound ended them")
    }

    @Test
    fun aSettledDriveIsKnownUntilItsGroundIsAnother() {
        val drives = DrivesSettled { x, y -> x == y }
        assertFalse(drives.has("d", 1, 5))
        drives.note("d", true, 1, 5)
        assertTrue(drives.has("d", 1, 5))
        assertTrue(drives.has("d", 1, 9), "its own rounds' pieces, or an area's, came")
        assertFalse(drives.has("d", 1, 4), "pieces are gone")
        assertFalse(drives.has("d", 2, 5), "other tiles, or a setting")
        assertFalse(drives.has("e", 1, 5))
        drives.note("d", false, 1, 5)
        assertFalse(drives.has("d", 1, 5))
        for (i in 0..DrivesSettled.MOST) drives.note(i, true, 1, 5)
        assertFalse(drives.has(0, 1, 5), "only the last ones are kept")
        assertTrue(drives.has(1, 1, 5) && drives.has(DrivesSettled.MOST, 1, 5))
    }

    /** What the last round gained is judged by two routes that both run on what is built. */
    @Test
    fun aJoinedDriveNeverEndsOnAStraightLineOrABlockItCouldStillBuild() {
        for (then in listOf(straight, clear(b))) {
            val app = App({ line(if (routes == 1) 46.82 else 46.90) }, joined = { if (routes == 2) then else clear() }, better = { if (routes == 2) listOf(a) else far(60) })
            val out = app.run()
            assertEquals(listOf(3, if (then === straight) 1 else 2), rules(out))
            assertEquals(3, app.routes, "then it runs on what is built again, and is no cheaper than before")
            assertEquals(emptyList(), out.gaps)
        }
    }

    /**
     * A piece that came can only add ways: a plan on more of them that ends without one does not take the route away. It stands meanwhile,
     * and the rounds go on by what the plan without a way met, joined drive or not.
     */
    @Test
    fun aRouteThatWasFoundIsNotLostToAPieceBuiltAfterIt() {
        val own = line(46.84)
        val nearer = line(46.82)
        for (cross in listOf(true, false)) {
            fun app(then: App.() -> RouteResult) = App({ if (routes == 1) own else then() }, joined = { if (cross) clear(listOf(b).filter { it !in pieces }) else null }, better = { listOf(b).filter { it !in pieces } }, gaps = { listOf(a).filter { it !in pieces } })
            val better = app { if (routes == 2) stopped else nearer }
            val found = better.run()
            assertSame(nearer, found.result, "joined: $cross")
            assertEquals(listOf(b, a), better.asked)
            assertEquals(emptyList(), found.did.filter { "kept" in it }, "it has the better one now")

            val never = app { stopped }
            val out = never.run()
            assertSame(own, out.result, "joined: $cross")
            assertEquals(listOf(b, a), never.asked, "what the plan without a way met is built too")
            assertEquals(3, never.routes)
            assertEquals(emptyList(), out.gaps, "all of it is prepared, so no line says that it is not")
            assertEquals(own.plan.cost to true, out.did.last().let { it["cost"] to it["kept"] }, "the last entry is that of the route shown")
        }
        val gone = App({ if (routes == 1) own else stopped }, joined = { clear(b) }, stands = false).run()
        assertSame(stopped, gone.result, "its ground left the phone, or its pieces are others now: there is no route")
    }

    /** T578d: more pieces need more memory, not less: a plan that ran out of it asks for none, and is over. */
    @Test
    fun aPlanThatRanOutOfMemoryIsAFailedOneAndTheNextIsPlanned() {
        var freed = 0
        val refused = RouteResult.Failed(RouteFailure.SEARCH_LIMIT, MEMORY_SHORT, mapOf("reason" to io.github.jasondorjeshort.dystopo.routing.JoinedRouter.NO_MEMORY))
        for ((times, out) in listOf<Pair<Int, () -> RouteResult>>(0 to { refused }, 1 to { throw OutOfMemoryError("a test's") })) {
            val app = App({ LongRoutes.held({ freed++ }) { out() } }, joined = { clear() }, gaps = { far(60) })
            val r = app.run()
            assertEquals(MEMORY_SHORT, assertIs<RouteResult.Failed>(r.result).message)
            assertTrue(LongRoutes.short(r.result) && r.short)
            assertEquals(times, freed, "what it held is freed before it answers")
            assertEquals(listOf("route"), app.did, "it asks for no piece and is planned once")
            assertEquals(emptyList(), r.gaps)
            assertSame(found, App({ LongRoutes.held({ freed++ }) { found } }).run().result)
        }
        // A route found before stands, and its line says what it is.
        val own = line(46.84)
        val app = App({ LongRoutes.held({ freed++ }) { if (routes == 1) own else throw OutOfMemoryError("a test's") } }, joined = { clear() }, better = { far(60) }, gaps = { far(60) })
        val r = app.run()
        assertSame(own, r.result)
        assertTrue(r.short)
        assertEquals(24, app.asked.size, "the one round before it ran out")
        assertEquals(MEMORY_KEPT, foundLine(changed = false, preparing = false, pack = null, area = null, unbuilt = r.gaps.isNotEmpty(), short = r.short))
    }

    /** T578d: the user has a route planned again, and there is not the memory for it: the card keeps the route it has, where it is the same way. */
    /** The card, as [PlanEnd] has it do: what was done, in order. */
    private class Card : PlanEnd.On {
        val did = ArrayList<String>()
        override fun found(p: PlannedRoute) { did += "found" }
        override fun putBack(s: ShownRoute, line: String) { did += "back ${s.plan.route.id}: $line" }
        override fun failed(r: RouteResult.Failed) { did += "failed: ${r.message}" }
        override fun wait(planId: String?, line: String?) { did += "wait $planId: $line" }
    }

    /** Whoever asked hears that the plan failed; the card has its route back, and nothing is saved, planned or moved as for a new one. */
    @Test
    fun aPlanShortOfMemoryIsAFailureAndTheRouteStays() {
        val own = line(46.84).plan; val id = own.route.id
        val shown = ShownRoute(own, a1, b1)
        val short = LongRoutes.memoryShort()
        val card = Card()
        val r = PlanEnd(card).end(short, short.message, shown)
        assertEquals(listOf("back $id: $MEMORY_KEPT", "wait $id: $MEMORY_KEPT"), card.did)
        assertTrue(r is RouteResult.Failed && LongRoutes.short(r) && r.details["routeStays"] == id, "$r")
        val none = Card()
        assertEquals(short, PlanEnd(none).end(short, short.message, null))
        assertEquals(listOf("failed: $MEMORY_SHORT", "wait null: $MEMORY_SHORT"), none.did, "no route of this way on the card")
        val other = Card()
        assertEquals(stopped, PlanEnd(other).end(stopped, "line", shown))
        assertEquals(listOf("failed: ${stopped.message}", "wait null: line"), other.did, "no route is another answer")
        val found = Card()
        PlanEnd(found).end(line(46.84), null, shown)
        assertEquals(listOf("found"), found.did)
    }

    @Test
    fun theSameWayIsTheSameEndsModeAndPreference() {
        val own = line(46.84).plan
        fun fix(lat: Double) = RouteOrigin.End(lat, -121.7, RouteOrigin.Fix(lat, -121.7, 0L, "device"))
        val time = DrivePreference.TIME
        fun same(from: RouteOrigin.End, now: RouteOrigin.End, to: RouteOrigin.End = b1, mode: TravelMode = own.mode, asked: DrivePreference? = null) =
            ShownRoute(own, from, b1, asked?.let { SessionFuel(own.route.id, FuelComparison(it, null, false, null, null)) }).sameWay(now, to, mode, time)
        assertTrue(same(a1, a1))
        assertTrue(same(fix(46.84), fix(46.8402)), "a fix 22 m on")
        assertFalse(same(fix(46.84), fix(46.842)), "a fix 220 m on")
        assertFalse(same(a1, RouteOrigin.End(46.8402, -121.7)), "a point the user moved")
        assertFalse(same(a1, b1, a1), "the way back")
        assertFalse(same(a1, a1, mode = TravelMode.entries.first { it != own.mode }), "another mode")
        assertTrue(same(a1, a1, asked = time))
        assertFalse(same(a1, a1, asked = DrivePreference.FUEL), "asked for least fuel then, for least time now")
    }

    private val a1 = RouteOrigin.End(46.84, -121.7)
    private val b1 = RouteOrigin.End(46.85, -121.6)

    @Test
    fun aRouteThatStandsHasTheCardsLineWhereTheRoundsWereUsedUpOrAPieceFailed() {
        val own = line(46.84)
        val ever = App({ if (routes == 1) own else stopped }, joined = { clear(if (routes == 1) listOf(b) else emptyList()) }, gaps = { listOf(Square(300 + routes, 701)) })
        val out = ever.run()
        assertSame(own, out.result)
        assertEquals(listOf(2) + List(RouteSteps.MOST_ROUNDS - 1) { 1 }, rules(out), "no more rounds than for any route")
        assertEquals(listOf(Square(300 + ever.routes, 701)), out.gaps, "it does without what the last plan met")
        assertEquals(true, out.did.last()["kept"])
        val failed = App({ if (routes == 1) own else stopped }, joined = { clear(if (routes == 1) listOf(b) else emptyList()) }, gaps = { listOf(a).filter { it !in asked } }, failing = setOf(a))
        assertEquals(listOf(a), failed.run().gaps)
        // The user has a route to look at: a round behind it that takes long is not waited for.
        val slow = App({ if (routes == 1) own else stopped }, joined = { clear(if (routes == 1) listOf(b) else emptyList()) }, gaps = { listOf(a) }, soonFor = 1)
        val shown = slow.run()
        assertSame(own, shown.result)
        assertEquals(listOf(a), shown.ask?.blocks)
        assertEquals(2, slow.routes)
    }

    @Test
    fun aPieceThatFailedIsAskedForOnceAndLeavesTheCardsLine() {
        val way = App({ long }, joined = { clear(b) }, better = { listOf(b) + far(3) }, failing = setOf(b))
        val out = way.run()
        assertEquals(listOf(b) + far(3), way.asked)
        assertEquals(listOf(2, 3), rules(out), "its own block failed: the likeliest others")
        assertEquals(listOf(b), out.gaps)
        val line = App({ long }, joined = { straight }, better = { listOf(b) }, failing = setOf(b))
        assertEquals(listOf(b), line.run().gaps)
        assertEquals(1 to listOf(b), line.routes to line.asked.toList())
        // Built, and then it could not be read: no better than one that failed. And the card's own plans after this one know it too.
        val unread = App({ long }, joined = { clear(b) }, better = { listOf(b) })
        val first = unread.run()
        assertEquals(listOf(b), unread.asked)
        for (o in listOf(out, first)) {
            val next = App({ long }, joined = { clear(b) }, better = { listOf(b) }, held = far(3).toSet())
            assertEquals(listOf(b), next.run(user = false, before = o.course).gaps)
            assertEquals(emptyList(), next.asked)
        }
        // On another map they are asked for again.
        assertEquals(listOf(b), App({ long }, joined = { clear(b) }).also { it.run(user = false, before = out.course.anew()) }.asked)
    }

    @Test
    fun aJoinedDriveThatWasStoppedSaysSo() {
        val app = App({ long }, joined = { clear(Square(300 + routes, 700)) })
        val out = app.run()
        assertEquals(RouteSteps.MOST_ROUNDS to RouteSteps.MOST_ROUNDS + 1, out.rounds to app.routes)
        assertEquals(listOf(Square(309, 700)), out.gaps, "by the bound, with a block of its way still to build")
        assertEquals(listOf(b), App({ long }, joined = { clear(b) }, builds = false).run().gaps, "by a cancel")
        val stopped = App({ long }, joined = { clear(b) }, better = { far(3) }, failing = setOf(b), cancelled = 1)
        assertEquals(listOf(b), stopped.run().gaps)
        assertEquals(1, stopped.routes, "a cancelled round that brought nothing has the drive planned no more")
        // Shown while its round is built: the next plan of the card knows what the round is measured by.
        val shown = App({ long }, joined = { clear() }, better = { far(30) }, soon = false).run()
        assertEquals(far(24), shown.ask?.blocks)
        val same = App({ long }, joined = { clear() }, better = { far(30) }, held = far(24).toSet())
        val end = same.run(user = false, before = shown.course)
        assertEquals(1 to emptyList<Square>(), same.routes to same.asked.toList())
        assertEquals(emptyList(), end.gaps)
        assertEquals(far(30).drop(24), App({ found }, joined = { clear() }, better = { far(30) }).also { it.run(user = false, before = shown.course) }.asked, "it gained: the next")
    }

    @Test
    fun aListThatWasCutNeverReadsAsWhole() {
        val app = App({ long }, better = { far(500).filter { it !in asked } }, left = { null })
        val out = app.run()
        assertNull(out.course.last)
        assertEquals(RouteSteps.MOST_ROUNDS to RouteSteps.MOST_ROUNDS + 1, out.rounds to app.routes, "the rounds as they are, ${RouteSteps.MOST_GAPS} blocks each")
        assertEquals(far(RouteSteps.MOST_GAPS * RouteSteps.MOST_ROUNDS), app.asked)
        assertTrue(out.gaps.isNotEmpty(), "and the card says that it does without the others")
    }

    /** One of the last round's cannot be built, and lies behind others, so that no search meets it: the route may be better through it. */
    @Test
    fun aLastRoundWithABlockThatFailedSaysThatTheRouteDoesWithoutIt() {
        val one = far(30).drop(20).take(1)
        val app = App({ if (routes == 1) long else found }, better = { if (routes < 4) listOf(Square(300 + routes, 700)) else emptyList() }, left = { far(30) }, failing = one.toSet())
        val out = app.run()
        assertTrue(out.course.last!!.whole)
        assertEquals(one, out.gaps)
        assertEquals(WAY_UNBUILT, foundLine(changed = false, preparing = false, pack = null, area = null, unbuilt = out.gaps.isNotEmpty()))
        // The same where the round took longer than the wait, and the card plans the route once it is over.
        val later = App({ found }, held = far(30).toSet() - one.toSet()).run(user = false, before = RouteSteps.Course(3, null, RouteSteps.Last(far(30).toSet(), whole = true)))
        assertEquals(one, later.gaps)
        assertNull(later.ask)
    }

    /** More is left than the rounds not used yet could have asked for: the route is not called the best. */
    @Test
    fun theLastRoundIsNoLargerThanTheRoundsItStandsFor() {
        val app = App({ long }, better = { far(500).filter { it !in asked } }, left = { far(500).filter { it !in asked } })
        val out = app.run()
        assertEquals(3, app.routes, "found, planned again for nothing, planned once more")
        assertEquals(RouteSteps.MOST_GAPS * RouteSteps.MOST_ROUNDS, app.asked.size, "as many pieces as ever, the likeliest first")
        assertEquals(far(192), app.asked)
        assertFalse(out.course.last!!.whole)
        assertTrue(out.gaps.isNotEmpty())
        assertEquals(WAY_UNBUILT, foundLine(changed = false, preparing = false, pack = null, area = null, unbuilt = out.gaps.isNotEmpty()))
    }

    /** The rounds are shown between the card's own plans when they take longer than the wait: what they came to goes with them. */
    @Test
    fun theCardsNextPlanKnowsThatTheLastRoundGainedNothing() {
        val all: App.(Set<Square>) -> List<Square> = { far(30) }
        val met: App.(Set<Square>) -> List<Square> = { listOf(a) }
        val first = App({ long }, better = met, left = all, soon = false).run()
        assertEquals(listOf(a), first.ask?.blocks)
        assertNull(first.course.last)
        val same = App({ long }, better = { listOf(b) }, left = all, soon = false).run(user = false, before = first.course)
        assertEquals(far(30), same.ask?.blocks, "all that is left")
        assertEquals(listOf("cost", "asked"), same.did.map { it.keys.first() }, "not waited for, so a Cancel in it plans nothing (GraphBuildsTest.aCancelBehindTheRoutePlansNothing)")
        val end = App({ long }, better = { listOf(b) }, left = all, soon = false, held = far(30).toSet())
        val out = end.run(user = false, before = same.course)
        assertEquals(1 to emptyList<Square>(), end.routes to end.asked.toList(), "planned once more, and no more")
        assertNull(out.ask)
        assertEquals(emptyList(), out.gaps)
        val gained = App({ found }, better = { listOf(b) }, left = all, soon = false).run(user = false, before = first.course)
        assertEquals(listOf(b), gained.ask?.blocks, "it gained: the next few")
        // On another map, or under other settings, that is forgotten; how many rounds there were is not.
        for (c in listOf(first.course, same.course)) assertEquals(listOf(b), App({ long }, better = { listOf(b) }, left = all, soon = false).run(user = false, before = c.anew()).ask?.blocks)
        assertEquals(2, same.course.anew().rounds)
    }

    @Test
    fun aCancelInTheLastRoundEndsIt() {
        val app = App({ long }, better = { listOf(if (routes == 1) a else b) }, left = { listOf(b) + far(100) }, cancelled = 2)
        val out = app.run()
        assertEquals(listOf("route", "ask", "await", "route", "ask", "await", "route"), app.did, "planned on the three that are there, and nothing more asked for")
        assertNull(out.ask)
        assertEquals(far(100).drop(2), out.gaps, "the card says that it does without them")
    }

    @Test
    fun aStepStillAtWorkIsWhatTheRouteWaitsFor() {
        val app = App({ stopped }, gaps = { listOf(b) }, slow = true)
        assertEquals(listOf(b), app.run().ask?.blocks)
        assertEquals(1, app.routes)
        val s = RouteAsk.State(listOf(a), RouteAsk.Plan(true))
        val way = App({ found }, waiting = { s }, check = { _, _ -> PieceFinder.Check(listOf(b), false, listOf(b), listOf(b)) })
        assertSame(s, way.run().ask, "and nothing else is asked for meanwhile")
        assertEquals(emptyList(), way.asked)
    }

    @Test
    fun aStepThatEndsWhileTheRouteIsSearchedForHasItPlannedAgain() {
        val s = RouteAsk.State(listOf(a), RouteAsk.Plan(true))
        val app = App({ s.status = "ready"; found }, waiting = { s.takeIf { routes < 2 } })
        val out = app.run()
        assertEquals(2, app.routes)
        assertEquals(setOf(a), out.net)
        assertNull(out.ask)
    }

    @Test
    fun aBlockWithANewerPieceIsLookedAtOnceMore() {
        val app = App({ found }, check = { net, _ -> PieceFinder.Check(listOf(a, b), newer = a !in net, emptyList(), emptyList()) })
        val out = app.run()
        assertEquals(2, app.routes)
        assertEquals(setOf(a, b), out.net)
        assertFalse(out.changed)
    }

    @Test
    fun aRouteThatFailsBuildsWhatChangedAtItsEndsAndItsStop() {
        val check: App.(Set<Square>, RouteResult) -> PieceFinder.Check? = { net, _ -> (if (a in net) emptyList() else listOf(a)).let { PieceFinder.Check(listOf(a, b), false, changed = it, due = emptyList()) } }
        val app = App({ net -> if (a in net) found else stopped }, check = check)
        val out = app.run()
        assertSame(found, out.result, "the trail came with the refresh, whose blocks wait a day")
        assertEquals(listOf(a), app.asked)
        assertFalse(out.changed)
        val slow = App({ stopped }, check = check, slow = true).run()
        assertTrue(slow.changed)
        assertEquals(listOf(a), slow.ask?.blocks)
        // The app's own re-plan keeps to what is due, so that a refresh under way does not have it build each block again and again.
        val own = App({ stopped }, check = check)
        assertTrue(own.run(user = false).changed)
        assertEquals(emptyList(), own.asked)
    }

    @Test
    fun whatChangedUnderARouteIsAskedForAndNotWaitedFor() {
        val app = App({ found }, check = { _, _ -> PieceFinder.Check(listOf(a, b), false, listOf(a, b), listOf(b)) })
        val out = app.run()
        assertTrue(out.changed)
        assertEquals(listOf("route", "ask"), app.did)
        assertEquals(listOf(b), out.ask?.blocks, "the other waits for its day")
    }

    /** Every tile of a download changes the block again: the app asks for nothing until it has ended, and says what to build then. */
    @Test
    fun whatADownloadGoesOnChangingIsLeftUntilItHasEnded() {
        for (r in listOf(found, stopped)) {
            val app = App({ r }, check = { _, _ -> PieceFinder.Check(listOf(a, b), false, listOf(b), emptyList(), mapOf(b to "a0001")) })
            val out = app.run(user = false)
            assertEquals(listOf("route"), app.did)
            assertEquals(mapOf(b to "a0001"), out.loading)
            assertTrue(out.changed)
        }
    }

    @Test
    fun aPieceBuiltAnewUnderTheRouteIsNoCrash() {
        val twice = App({ if (routes < 3) throw GraphGone("gone") else found })
        assertSame(found, twice.run().result)
        val always = App({ throw GraphGone("gone") })
        assertEquals(MAP_CHANGING, assertIs<RouteResult.Failed>(always.run().result).message)
        assertEquals(RouteSteps.MOST_GONE, always.routes)
        // The least-time drive and the look at an avoided road run through the same.
        var n = 0
        assertEquals("ready", RouteSteps.overGone { if (++n < 3) throw GraphGone("gone") else "ready" })
        assertFailsWith<GraphGone> { RouteSteps.overGone<Unit> { throw GraphGone("gone") } }
    }
}
