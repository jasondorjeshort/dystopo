package io.github.jasondorjeshort.dystopo.aircraft

import io.github.jasondorjeshort.dystopo.aircraft.AircraftRequestRule.Circle
import io.github.jasondorjeshort.dystopo.aircraft.AircraftRequestRule.Inputs
import io.github.jasondorjeshort.dystopo.aircraft.AircraftRequestRule.Out
import io.github.jasondorjeshort.dystopo.aircraft.AircraftRequestRule.Why
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * T530 (ADR 0085's amendment sections 1 and 7, section 5's P1a row): the feed-neutral request rule, time and distance.
 * A small simulator stands in for the poller's once-a-second tick: it asks the rule each second and records a request
 * when it answers now; every request is answered at once with the asked circle.
 */
class AircraftRequestRuleTest {
    /** Paradise at Mount Rainier (the `rainier` area), and places east of it, kilometres apart along a parallel. */
    private val lat = 46.8
    private val lon = -121.7
    private fun east(km: Double, radiusNm: Int = 30) = Circle(lat, lon + km / (111.32 * kotlin.math.cos(lat * kotlin.math.PI / 180)), radiusNm)

    /** One event at second [t]: the ask moves to [ask], or the app goes to ([background] true) or back from the background. */
    private data class Ev(val t: Int, val ask: Circle? = null, val background: Boolean? = null)

    /** Runs [seconds] ticks from t = 0 with the events, the interval and the distance; the seconds requests were made at. */
    private fun run(seconds: Int, intervalS: Int, distanceKm: Int, events: List<Ev>, start: Circle = east(0.0), answer: Boolean = true): List<Pair<Int, Why>> {
        val out = ArrayList<Pair<Int, Why>>()
        var ask = start
        var askChangedMs = 0L
        var bg = false
        var last: Long? = null
        var answered: Circle? = null
        for (t in 0..seconds) {
            val now = t * 1000L
            for (e in events.filter { it.t == t }) {
                e.ask?.let { if (it != ask) { ask = it; askChangedMs = now } }
                e.background?.let { bg = it }
            }
            val d = AircraftRequestRule.decide(Inputs(now, intervalS, last, answered, ask, askChangedMs, distanceKm, paused = bg))
            if (d is Out.Now) {
                out += t to d.why
                last = now
                if (answer) answered = ask
            }
        }
        return out
    }

    private fun neverTwoWithin10s(polls: List<Pair<Int, Why>>) {
        for ((a, b) in polls.zipWithNext()) assertTrue(b.first - a.first >= 10, "two requests within 10 s: $polls")
    }

    @Test
    fun withoutHopsTheRequestsAreTheIntervalsTicks() {
        val polls = run(120, 20, 50, emptyList())
        assertEquals(listOf(0, 20, 40, 60, 80, 100, 120), polls.map { it.first })
        assertEquals(Why.FIRST, polls.first().second)
        assertTrue(polls.drop(1).all { it.second == Why.INTERVAL })
    }

    @Test
    fun hopsPastTheDistanceAddOneEachAfterTheSettleAndNeverTwoWithin10s() {
        // Two hops past 50 km (60 km each, the radius 100 nm so the centre stays inside the answered circle: distance, not fit).
        val hops = listOf(Ev(30, east(60.0, 100)), Ev(75, east(120.0, 100)))
        val polls = run(120, 20, 50, hops, start = east(0.0, 100))
        assertEquals(listOf(0, 20, 32, 52, 72, 82, 102), polls.map { it.first }, "32: the settle after 30; 82: the floor after 72")
        // The requests are the interval's ticks plus one per hop past the distance: each early request is one hop's, and
        // every other request comes exactly one interval after the one before it (an early request restarts the interval).
        assertEquals(listOf(Why.DISTANCE, Why.DISTANCE), polls.filter { it.second == Why.DISTANCE || it.second == Why.FIT }.map { it.second })
        for ((a, b) in polls.zipWithNext()) if (b.second == Why.INTERVAL) assertEquals(20, b.first - a.first, "$polls")
        neverTwoWithin10s(polls)
    }

    @Test
    fun hopsInsideTheDistanceAndTheCircleAddNone() {
        val hops = (1..10).map { Ev(it * 7, east(it * 4.0)) } // ten hops, 4 km apart, all within 50 km and inside 30 nm (55 km)
        val polls = run(120, 20, 50, hops)
        assertEquals(listOf(0, 20, 40, 60, 80, 100, 120), polls.map { it.first })
    }

    @Test
    fun fourCentreChangesInOneIntervalMakeOneRequest() {
        // ADR 0085's prediction: four changes within one 20 s interval make one feed request (here each past the distance).
        val hops = listOf(Ev(21, east(60.0, 100)), Ev(22, east(120.0, 100)), Ev(23, east(180.0, 100)), Ev(24, east(240.0, 100)))
        val polls = run(39, 20, 50, hops, start = east(0.0, 100))
        assertEquals(listOf(0, 20, 30), polls.map { it.first }, "the settle (2 s after the last) and the floor (10 s after 20) agree on 30")
        neverTwoWithin10s(polls)
    }

    @Test
    fun theCircleFitTriggerHoldsWithTheDistanceOff() {
        // Distance Off: a hop of 70 km with a 15 nm (28 km) circle leaves the answered circle, so it asks early anyway.
        val polls = run(60, 60, 0, listOf(Ev(15, east(70.0, 15))), start = east(0.0, 15))
        assertEquals(listOf(0 to Why.FIRST, 17 to Why.FIT), polls.take(2))
        // A wider radius (the view zoomed out, or a longer Sky range) no longer fits either.
        assertEquals(Why.FIT, AircraftRequestRule.moved(east(0.0, 15), east(0.0, 30), 0))
        // Within the circle, with the distance off, nothing moves the request.
        assertNull(AircraftRequestRule.moved(east(0.0, 30), east(40.0, 30), 0))
        assertEquals(Why.DISTANCE, AircraftRequestRule.moved(east(0.0, 100), east(60.0, 100), 50))
    }

    @Test
    fun aBackgroundAndReturnAddsNone() {
        // Background at 25 s, back at 33 s: the next request stays at 40 s.
        val polls = run(120, 20, 50, listOf(Ev(25, background = true), Ev(33, background = false)))
        assertEquals(listOf(0, 20, 40, 60, 80, 100, 120), polls.map { it.first })
        // Away longer than the interval: the return makes the one missed tick, never more.
        val long = run(120, 20, 50, listOf(Ev(25, background = true), Ev(75, background = false)))
        assertEquals(listOf(0, 20, 75, 95, 115), long.map { it.first })
    }

    @Test
    fun aFirstAskInsideTheIntervalWaitsAndTheWaitIsTheLinesN() {
        // The sky views release and ask again (a new owner): the rule only sees the ask, so a request 5 s ago still holds.
        val i = Inputs(25_000, 20, 20_000, east(0.0), east(10.0), 24_000, 50)
        val out = AircraftRequestRule.decide(i)
        assertEquals(Out.At(40_000, Why.INTERVAL), out)
        assertEquals(15, AircraftRequestRule.waitS(out, 25_000))
        assertTrue(AircraftRequestRule.answeredHere(east(0.0), east(10.0), 50))
        // Past the distance: the line's N is the settle's or the floor's, whichever is later.
        val far = AircraftRequestRule.decide(i.copy(ask = east(60.0, 30)))
        assertEquals(Out.At(30_000, Why.FIT), far)
        assertEquals(5, AircraftRequestRule.waitS(far, 25_000))
        assertEquals(false, AircraftRequestRule.answeredHere(east(0.0), east(60.0), 50))
        assertNull(AircraftRequestRule.waitS(AircraftRequestRule.decide(i.copy(paused = true)), 25_000))
    }

    @Test
    fun aFailedEarlyRequestDoesNotRepeatEvery10s() {
        // Offline: no answer ever comes, so the answered centre stays behind; one early request per change of the ask.
        val polls = run(120, 60, 50, listOf(Ev(5, east(80.0, 100))), start = east(0.0, 100), answer = false)
        assertEquals(listOf(0 to Why.FIRST, 10 to Why.FIT, 70 to Why.INTERVAL), polls, "nothing answered, so the hop reads as not fitting")
    }

    @Test
    fun aHoldIsTheAnswerUntilItEnds() {
        val i = Inputs(50_000, 20, 20_000, east(0.0), east(60.0, 100), 45_000, 50, holdUntilMs = 90_000)
        assertEquals(Out.At(90_000, Why.HOLD), AircraftRequestRule.decide(i))
        assertEquals(Out.Now(Why.INTERVAL), AircraftRequestRule.decide(i.copy(nowMs = 90_000)))
        assertEquals(Out.No(), AircraftRequestRule.decide(i.copy(ask = null)))
    }

    @Test
    fun theDistanceChoicesAndDefault() {
        assertEquals(listOf(25, 50, 100, 200, 0), AircraftRequestRule.DISTANCE_CHOICES_KM)
        assertEquals(50, AircraftRequestRule.DISTANCE_DEFAULT_KM)
        assertTrue(AircraftRequestRule.DISTANCE_DEFAULT_KM * 1000.0 > 15 * AircraftQuery.NM_M, "not below the smallest sky-view radius")
    }
}
