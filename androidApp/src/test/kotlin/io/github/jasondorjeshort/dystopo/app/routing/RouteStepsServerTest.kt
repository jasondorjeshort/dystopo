package io.github.jasondorjeshort.dystopo.app.routing

import io.github.jasondorjeshort.dystopo.routing.Crow
import io.github.jasondorjeshort.dystopo.routing.PlannedRoute
import io.github.jasondorjeshort.dystopo.routing.RemoteRouter
import io.github.jasondorjeshort.dystopo.routing.RouteFailure
import io.github.jasondorjeshort.dystopo.routing.RouteResult
import io.github.jasondorjeshort.dystopo.routing.TravelMode
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** T630a: a route planned beside a server that is silent, slow, quick or fails ([ServerAsk], [RouteSteps]), over a real connection. */
class RouteStepsServerTest {
    private val reply = """{"legs":[{"kind":"trail","points":2,"coordinates":[[-121.7366,46.7864],[-120.5059,46.6021]]}],"summary":{"distanceM":120000.0},"notes":[],"messages":{}}"""
    private val stopped = RouteResult.Failed(RouteFailure.NOT_CONNECTED, "stopped")
    private val own = RouteResult.Found(Crow.plan(46.78, -121.74, 46.60, -120.51, null))

    /** A server that reads what it is asked and answers it after [waitMs]; null: never. */
    private inner class Stub(val waitMs: Long?, val status: Int = 200, val body: String = reply) {
        private val socket = ServerSocket(0)
        val url = "http://127.0.0.1:${socket.localPort}"
        val asked = CopyOnWriteArrayList<String>()

        /** Counted down once the phone has closed a connection that had no answer. */
        val closed = CountDownLatch(1)

        init {
            stubs += this
            thread { while (true) { val s = socket.accept(); thread { serve(s) } } }
        }

        private fun thread(block: () -> Unit) { Thread { runCatching(block) }.apply { isDaemon = true }.start() }

        private fun serve(s: Socket) = s.use {
            val lines = s.getInputStream().bufferedReader()
            asked += lines.readLine()
            while (lines.readLine().isNotEmpty()) Unit
            if (waitMs == null) { runCatching { lines.read() }; closed.countDown(); return@use }
            Thread.sleep(waitMs)
            s.getOutputStream().write("HTTP/1.1 $status x\r\nContent-Length: ${body.length}\r\nConnection: close\r\n\r\n$body".toByteArray())
        }

        fun stop() = socket.close()
    }

    private val stubs = ArrayList<Stub>()

    @AfterTest
    fun stop() = stubs.forEach { it.stop() }

    /** The app: no route until [findsAt] plans, with [gaps] blocks still to be built, each of which takes [pieceMs]. */
    private inner class App(
        stub: Stub, val gaps: Int, val pieceMs: Long = 0, val findsAt: Int = Int.MAX_VALUE, val network: Boolean = true,
        val onPiece: App.(Int) -> Unit = {}, val late: Boolean = false,
    ) : RouteSteps.On<Int> {
        private val t0 = System.nanoTime()
        fun ms() = (System.nanoTime() - t0) / 1_000_000
        @Volatile var wanted = true
        @Volatile var cancelled = false
        val remote = RemoteRouter(stub.url, { error("only through the ask") })
        val ask = ServerAsk({ cancelled || !wanted })
        var routes = 0
        var failedAt: Long? = null
        val pieces = ArrayList<Long>()
        val rests = ArrayList<Boolean>()
        override fun network(checked: Set<Square>) = 0
        override fun waiting(net: Int): RouteAsk.State? = null
        override fun route(net: Int): RouteResult {
            if (++routes >= findsAt) { ask.close(); return own }
            if (failedAt == null) failedAt = ms()
            ask.phoneFailed()
            return stopped
        }
        override fun server(net: Int, r: RouteResult, rest: Boolean): RouteResult? {
            ask.begin { fetch -> remote.through(fetch).route(46.7864, -121.7366, 46.6021, -120.5059, TravelMode.DRIVE) }
            rests += rest
            return ask.answer(rest)?.takeIf { it is RouteResult.Found || !network }
        }
        override fun wanted() = wanted
        override fun joined(net: Int, r: RouteResult): RouteSteps.Joined? = null
        override fun gaps(net: Int, r: RouteResult) = if (r is RouteResult.Found || pieces.size >= gaps) emptyList() else listOf(Square(300 + pieces.size, 700))
        override fun left(net: Int, r: RouteResult): List<Square>? = null
        override fun lacks(net: Int, blocks: Collection<Square>) = emptyList<Square>()
        override fun stands(was: Int, r: RouteResult.Found, now: Int) = true
        override fun soon(blocks: Collection<Square>) = true
        override fun check(net: Int, r: RouteResult): PieceFinder.Check? = null
        override fun ask(blocks: Collection<Square>): RouteAsk.State? {
            if (cancelled) return null
            pieces += ms()
            ask.round()
            return RouteAsk.State(blocks.toList(), RouteAsk.Plan(true))
        }
        override fun await(s: RouteAsk.State) {
            onPiece(pieces.size)
            Thread.sleep(pieceMs)
            if (late) return
            s.done = s.total
            s.status = "ready"
        }
        fun run() = try { RouteSteps(this, user = true).run() } finally { ask.close() }
    }

    private fun isServers(r: RouteResult) = assertEquals(120_000.0, assertIs<RouteResult.Found>(r).plan.distanceM, 30_000.0)

    @Test
    fun aSilentServerHoldsUpNoPiece() {
        val stub = Stub(null)
        val app = App(stub, gaps = 2, findsAt = 3)
        assertSame(own, app.run().result)
        val after = app.pieces.first() - app.failedAt!!
        assertTrue(after < 2_000, "the first piece was asked for $after ms after the phone's own search had failed")
        assertEquals(1, stub.asked.size, "once a plan, not once a round")
        assertTrue(stub.closed.await(5, TimeUnit.SECONDS), "the phone has its route: the connection is closed")
        assertEquals("closed", app.ask.json()["state"])
    }

    @Test
    fun aSlowServersRouteIsTakenBetweenTwoRounds() {
        val app = App(Stub(2_500), gaps = 100, pieceMs = 700)
        val out = app.run()
        isServers(out.result)
        assertTrue(app.pieces.size in 1..3, "the rounds end with it: ${app.pieces}")
        assertEquals(true, out.did.last()["server"])
        assertEquals("route", app.ask.json()["state"])
    }

    @Test
    fun aRouteThePhoneFoundStands() {
        val app = App(Stub(2_000), gaps = 2, pieceMs = 1_500, findsAt = 2)
        assertSame(own, app.run().result)
        assertEquals("route", app.ask.json()["state"], "the server's came while the piece was built, before the phone's")
    }

    @Test
    fun aServerThatAnswersAtOnceIsTheAnswerBeforeAnyPiece() {
        val app = App(Stub(0), gaps = 2)
        isServers(app.run().result)
        assertEquals(emptyList(), app.pieces)
        val fails = App(Stub(0, status = 500, body = """{"error":"no memory"}"""), gaps = 2)
        assertEquals(stopped, fails.run().result, "the phone's own reason stands")
        assertEquals(2, fails.pieces.size)
        assertTrue(fails.pieces.first() - fails.failedAt!! < 1_400, "nothing is waited for once it has failed")
    }

    @Test
    fun whenTheRoundsEndWithoutARouteTheRestOfItsTimeIsWaitedFor() {
        val app = App(Stub(3_000), gaps = 1)
        isServers(app.run().result)
        assertEquals(1, app.pieces.size)
        assertEquals(true, app.rests.last())
    }

    /** The time the card gives a plan is over and its pieces are still at work: it is planned again once they are there, and the server is not waited for. */
    @Test
    fun aRoundStillAtWorkDoesNotWaitForTheServer() {
        val app = App(Stub(null), gaps = 1, late = true)
        val out = app.run()
        assertEquals(stopped, out.result)
        assertTrue(out.ask?.busy == true && app.ms() < 4_000, "${app.ms()} ms")
    }

    /** With no piece missing all is as it was: the answer is waited for to its end, before anything else. */
    @Test
    fun withNoPieceMissingTheServerIsWaitedFor() {
        val app = App(Stub(2_500), gaps = 0)
        isServers(app.run().result)
        assertEquals(listOf(true), app.rests)
        assertEquals(false, app.ask.beside, "the card's line stays as it was")
        val none = App(Stub(0, status = 500, body = "{}"), gaps = 0, network = false)
        assertEquals(RouteFailure.REMOTE_UNAVAILABLE, assertIs<RouteResult.Failed>(none.run().result).reason, "no network on the phone: the server's own failure")
    }

    /** The user cancels the pieces, or clears the card, while the server is silent: the plan is over at once, and so is the connection. */
    @Test
    fun aCancelEndsBoth() {
        for (how in listOf<App.() -> Unit>({ cancelled = true }, { wanted = false })) {
            val stub = Stub(null)
            val app = App(stub, gaps = 5, onPiece = { if (it == 2) how() })
            assertEquals(stopped, app.run().result)
            assertTrue(app.ms() < 5_000, "${app.ms()} ms")
            assertEquals(2, app.pieces.size)
            assertTrue(stub.closed.await(5, TimeUnit.SECONDS))
        }
    }

    /** The ends are changed while the server is silent; its answer comes later, and the card hears nothing of it. */
    @Test
    fun aLateAnswerForOtherEndsChangesNothing() {
        val stub = Stub(3_000)
        val app = App(stub, gaps = 1)
        Thread { Thread.sleep(2_000); app.wanted = false }.start()
        val out = app.run()
        assertEquals(stopped, out.result)
        assertTrue(app.ms() < 2_900, "the plan for the new ends need not wait behind it: ${app.ms()} ms")
        Thread.sleep(1_500)
        assertNull(app.ask.answer(rest = true), "nor is it found later")
        val did = ArrayList<String>()
        val card = object : PlanEnd.On {
            override fun mine() = app.wanted
            override fun found(p: PlannedRoute) { did += "found" }
            override fun putBack(s: ShownRoute, line: String) { did += "back" }
            override fun failed(r: RouteResult.Failed) { did += "failed" }
            override fun wait(planId: String?, line: String?) { did += "wait" }
        }
        assertSame(out.result, PlanEnd(card).end(out.result, "line", null))
        assertSame(own, PlanEnd(card).end(own, null, null))
        assertEquals(emptyList(), did)
    }

    @Test
    fun theCardSaysWhatItWaitsFor() {
        fun says(phase: String, asked: Pair<Int, Int>? = null, again: Boolean = false) = cardSays(phase, PLANNING_ROUTE, asked, null, again, awaits = false, server = true).let { it.heading to it.line }
        assertEquals("Route: planning" to "Waiting for your server to answer...", says("planning"))
        assertEquals("Route: preparing" to "Preparing routes: 1 of 3 pieces", says("planning", 1 to 3), "the phone is still at work")
        assertEquals("Route: planning" to WAITING_SERVER, says("failed", again = true))
        assertEquals(null to PLANNING_AGAIN, says("route", again = true), "a route stands")
    }
}
