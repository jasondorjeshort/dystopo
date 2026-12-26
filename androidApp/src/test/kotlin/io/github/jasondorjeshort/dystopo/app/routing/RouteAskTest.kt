package io.github.jasondorjeshort.dystopo.app.routing

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** T578b: the asks for one route's pieces ([RouteAsk.Asks]) and what the notification shows of them ([RouteAsk.Plan]). */
class RouteAskTest {
    private val a = Square(300, 700)
    private val b = Square(301, 700)
    private val c = Square(302, 700)
    private val out = HashSet<Square>()
    private val begun = ArrayList<RouteAsk.State>()
    private val asks = RouteAsk.Asks({ blocks -> blocks.filter { it in out }.toSet() }) { begun += it }

    private fun RouteAsk.State.end(how: String = "ready") { if (how == "ready") done = total; status = how }

    @Test
    fun aCancelHoldsUntilTheUserPlansThereAgain() {
        val plan = RouteAsk.Plan(user = true)
        val s = asks.ask(listOf(a, b), plan)!!
        assertTrue(asks.cancel())
        assertTrue(s.cancelled)
        s.end("cancelled")
        assertNull(asks.ask(listOf(b), plan), "the same plan asks for nothing more")
        assertNull(asks.ask(listOf(c), plan), "whatever it is")
        plan.close()
        assertNull(asks.ask(listOf(a, c), RouteAsk.Plan(user = false)), "nor does the app's own re-plan")
        assertEquals(listOf(a), asks.ask(listOf(a), RouteAsk.Plan(user = true))?.blocks)
        begun.last().let { it.end(); it.plan.close() }
        assertFalse(asks.cancel(), "nothing at work, and no plan going on asks")
    }

    @Test
    fun aCancelBetweenTwoStepsOfAPlanHoldsToo() {
        val plan = RouteAsk.Plan(user = true)
        asks.ask(listOf(a), plan)!!.end()
        assertTrue(asks.cancel())
        assertFalse(plan.busy)
        assertEquals("cancelled", plan.status)
        assertNull(asks.ask(listOf(b), plan))
    }

    @Test
    fun aBlockThereWasNoMemoryForIsLeftAloneUntilTheUserPlansThereAgain() {
        val plan = RouteAsk.Plan(user = true)
        asks.ask(listOf(a), plan)!!.end("refused")
        plan.refused += a
        asks.refuse(listOf(a))
        assertTrue(asks.refused(a) && !asks.refused(b))
        assertEquals(listOf(b), asks.ask(listOf(a, b), plan)?.blocks, "not again in the same plan")
        begun.last().end()
        assertNull(asks.ask(listOf(a), RouteAsk.Plan(user = false)), "nor by the app's own")
        assertEquals(listOf(a), asks.ask(listOf(a), RouteAsk.Plan(user = true))?.blocks)
        assertFalse(asks.refused(a))
    }

    @Test
    fun aBlockThatFailedIsNotAskedForAndTheRestIs() {
        out += a
        assertNull(asks.ask(listOf(a), RouteAsk.Plan(user = true)))
        assertEquals(listOf(b), asks.ask(listOf(a, b, b), RouteAsk.Plan(user = true))?.blocks)
        assertEquals(1, begun.size)
    }

    @Test
    fun aLaterRoutesAskTakesThePlaceOfTheOneAtWork() {
        val first = asks.ask(listOf(a, b), RouteAsk.Plan(user = true))!!
        assertSame(first, asks.ask(listOf(b), RouteAsk.Plan(user = true)), "it has them already")
        assertFalse(first.replaced)
        val second = asks.ask(listOf(b, c), RouteAsk.Plan(user = true))!!
        assertTrue(first.replaced)
        assertFalse(second.replaced)
        assertSame(second, asks.now)
        first.end("cancelled")
        assertFalse(first.plan.busy, "its notification ends")
        assertTrue(second.plan.busy)
    }

    @Test
    fun anotherBuildWaitsForARoutesPiecesAndEndsWhenItIsTo() {
        var checks = 0
        asks.yieldTo(1) { checks++ }
        assertEquals(0, checks)
        val s = asks.ask(listOf(a), RouteAsk.Plan(user = true))!!
        asks.yieldTo(1) { if (++checks == 3) s.end() }
        assertEquals(3, checks)
        asks.yieldTo(1) { checks++ } // the plan goes on, with nothing to build
        assertEquals(3, checks)
        asks.ask(listOf(b), s.plan)
        assertFailsWith<IllegalStateException> { asks.yieldTo(1) { throw IllegalStateException("cancelled") } }
    }

    @Test
    fun onePlanIsOneBuildWhoseCountGoesOn() {
        val plan = RouteAsk.Plan(user = true)
        assertFalse(plan.busy, "nothing asked for, nothing shown")
        val ends = asks.ask(listOf(a, b), plan)!!
        assertEquals("queued", plan.status)
        ends.status = "building"; ends.done = 1
        assertEquals(1 to 2, plan.done to plan.total)
        ends.end()
        assertTrue(plan.busy, "between two steps the notification stays")
        assertEquals("building", plan.status)
        val way = assertNotNull(asks.ask(listOf(c), plan))
        assertEquals(2 to 3, plan.done to plan.total)
        assertEquals(2, plan.asks)
        plan.close()
        assertTrue(plan.busy, "the card waits for what is still at work")
        way.end()
        assertFalse(plan.busy)
        assertEquals("ready", plan.status)
        assertEquals(3 to 3, plan.done to plan.total)
    }
}
