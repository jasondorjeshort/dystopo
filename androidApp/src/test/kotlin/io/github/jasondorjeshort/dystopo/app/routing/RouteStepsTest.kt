package io.github.jasondorjeshort.dystopo.app.routing

import io.github.jasondorjeshort.dystopo.routing.Crow
import io.github.jasondorjeshort.dystopo.routing.GraphGone
import io.github.jasondorjeshort.dystopo.routing.RouteFailure
import io.github.jasondorjeshort.dystopo.routing.RouteResult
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
    ) : RouteSteps.On<Set<Square>> {
        private val onRoute = route
        private val onGaps = gaps
        private val onBetter = better
        private val onLeft = left
        private val onCheck = check
        private val onWaiting = waiting
        val did = ArrayList<String>()
        val asked = ArrayList<Square>()
        val pieces = held.toMutableSet()
        var routes = 0
        override fun network(checked: Set<Square>) = checked
        override fun waiting(net: Set<Square>) = onWaiting(this)
        override fun route(net: Set<Square>): RouteResult { routes++; did += "route"; return onRoute(this, net) }
        override fun gaps(net: Set<Square>, r: RouteResult) = if (r is RouteResult.Failed) onGaps(this, net) else onBetter(this, net)
        override fun left(net: Set<Square>, r: RouteResult) = onLeft(this, net)
        override fun lacks(net: Set<Square>, blocks: Collection<Square>) = blocks.filter { it !in pieces }
        override fun soon(blocks: Collection<Square>) = soon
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

    /** A drive between two maps, joined over the major roads: its bound does not know the ends, so what one search meets is not all there is. */
    @Test
    fun aJoinedDriveThatMeetsNewBlocksAfterARoundWithoutGainStillAsksForThem() {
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
