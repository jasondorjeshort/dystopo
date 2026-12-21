package io.github.jasondorjeshort.dystopo.aircraft

import io.github.jasondorjeshort.dystopo.render.ContourUnits
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * T530 (ADR 0085's amendment section 7): the holds. A 429 with `Retry-After` holds for it, worded by the window its body
 * names; without a usable header, a doubling backoff of 60 to 900 s, jittered; never a computed midnight. The feed's
 * rate-limit headers are the budget, the local count the fallback. An old stored form reads back.
 */
class AircraftQuotaTest {
    private val noon = 20_000L * AircraftQuota.DAY_MS + 12 * 3_600_000L // 12:00 UTC
    private val q = AircraftQuery(46.8, -121.7, 30)

    /** A feed that answers [status] with [headers] and [body], through the same source the phone uses. */
    private fun feed(status: Int, body: String = "", headers: Map<String, String> = emptyMap(), retryAfter: String? = null) =
        AdsbLolSource({ _, _ -> AircraftHttpReply(status, body.encodeToByteArray(), retryAfter, headers) }, "x", { noon })

    @Test
    fun a429WithRetryAfterHoldsForItWithTheWindowItsBodyNames() {
        val f = assertIs<AircraftFetch.Limited>(feed(429, """{"error":"rate limited","window":"30-second"}""", retryAfter = "25").poll(q, noon))
        assertEquals(AircraftFetch.Limited(25, HoldWindow.S30), f)
        val qt = AircraftQuota()
        qt.limited(noon, f.retryAfterS, f.window)
        assertTrue(qt.isLimited(noon + 24_000))
        assertFalse(qt.isLimited(noon + 25_000))
        assertFalse(qt.isBackoff(noon))
        assertEquals("Flight data limit for 30 seconds reached; back in about 25 s", AircraftText.holdLine(qt.window, false, qt.limitedUntilMs, noon, 0))
        // The day's window, an hour from midnight: the clock time and the lever, never "midnight" computed.
        qt.limited(noon, 3_600, HoldWindow.fromBody("Quota exceeded for the 1-day window"))
        assertEquals(HoldWindow.DAY, qt.window)
        assertEquals("Daily flight data limit reached; back at 13:00; another network has its own allowance", AircraftText.holdLine(qt.window, false, qt.limitedUntilMs, noon, 0))
        assertEquals("Daily flight data limit reached; back at 06:00; another network has its own allowance", AircraftText.holdLine(qt.window, false, qt.limitedUntilMs, noon, -7 * 60), "UTC-7")
        // A 1-hour window, short: the seconds; a hold whose body names no window.
        assertEquals("Hourly flight data limit reached; back in about 90 s", AircraftText.holdLine(HoldWindow.HOUR, false, noon + 90_000, noon, 0))
        assertEquals("Flight data limit for the minute reached; back in about 40 s", AircraftText.holdLine(HoldWindow.MINUTE, false, noon + 40_000, noon, 0))
        assertEquals("Flight data limit reached; back in about 2 min", AircraftText.holdLine(null, false, noon + 120_000, noon, 0))
    }

    @Test
    fun theBodysWindowIsReadLoosely() {
        assertEquals(HoldWindow.S30, HoldWindow.fromBody("Too many requests: 30-second window exceeded"))
        assertEquals(HoldWindow.S30, HoldWindow.fromBody("""{"detail":"limit 30s"}"""))
        assertEquals(HoldWindow.MINUTE, HoldWindow.fromBody("""{"window": "1-minute"}"""))
        assertEquals(HoldWindow.MINUTE, HoldWindow.fromBody("per minute"))
        assertEquals(HoldWindow.HOUR, HoldWindow.fromBody("""{"window":"1-hour","retry_after":120}"""))
        assertEquals(HoldWindow.DAY, HoldWindow.fromBody("Daily quota exceeded"))
        assertEquals(HoldWindow.DAY, HoldWindow.fromBody("""{"window":"86400"}"""))
        assertNull(HoldWindow.fromBody("Too Many Requests"))
        assertNull(HoldWindow.fromBody("try again today"))
        assertNull(HoldWindow.fromBody(""))
        assertNull(HoldWindow.fromBody(null))
    }

    @Test
    fun a429WithoutAUsableHeaderBacksOffDoubling60To900Jittered() {
        // No header, and an HTTP date the delta form does not read: both unusable.
        assertEquals(AircraftFetch.Limited(null, null), feed(429).poll(q, noon))
        assertEquals(AircraftFetch.Limited(null, null), feed(429, retryAfter = "Wed, 21 Oct 2026 07:28:00 GMT").poll(q, noon))
        assertEquals(listOf(60, 120, 240, 480, 900, 900), generateSequence(AircraftQuota.nextBackoffS(0)) { AircraftQuota.nextBackoffS(it) }.take(6).toList())
        val qt = AircraftQuota()
        val holds = (0 until 6).map { qt.limited(noon, null, jitter = 0.5); (qt.limitedUntilMs - noon) / 1000 }
        assertEquals(listOf(60L, 120L, 240L, 480L, 900L, 900L), holds, "jitter 0.5 is the step itself")
        assertTrue(qt.isBackoff(noon))
        assertEquals("Flight data source busy; trying again in about 15 min", AircraftText.holdLine(qt.window, true, qt.limitedUntilMs, noon, 0))
        // The jitter spreads a step by 0.8 to 1.2, held within 60 to 900 s.
        val a = AircraftQuota().apply { limited(noon, null, jitter = 0.0) }
        val b = AircraftQuota().apply { limited(noon, null, jitter = 1.0) }
        assertEquals(60_000L, a.limitedUntilMs - noon, "0.8 of 60 s is held at 60 s")
        assertEquals(72_000L, b.limitedUntilMs - noon)
        val c = AircraftQuota(backoffS = 240).apply { limited(noon, null, jitter = 1.0) }
        assertEquals(576_000L, c.limitedUntilMs - noon, "480 x 1.2")
        // An answer resets the backoff; the next 429 starts at 60 s again.
        qt.answered(noon + 1_000_000, null)
        assertEquals(0, qt.backoffS)
        qt.limited(noon + 1_000_000, null, jitter = 0.5)
        assertEquals(60_000L, qt.limitedUntilMs - (noon + 1_000_000))
        // A usable header ends the backoff too.
        qt.limited(noon, 30, null)
        assertEquals(0, qt.backoffS)
        assertFalse(qt.isBackoff(noon))
    }

    @Test
    fun neverAComputedMidnight() {
        val beforeMidnight = 20_000L * AircraftQuota.DAY_MS - 60_000 // 23:59 UTC
        val qt = AircraftQuota()
        qt.limited(beforeMidnight, null, jitter = 0.5)
        assertEquals(60_000L, qt.limitedUntilMs - beforeMidnight, "the backoff's first step, which happens to be midnight here")
        val qt2 = AircraftQuota()
        qt2.limited(beforeMidnight - 3_600_000, null, jitter = 0.5)
        assertEquals(60_000L, qt2.limitedUntilMs - (beforeMidnight - 3_600_000), "an hour before: 60 s, not midnight")
    }

    @Test
    fun theFeedsRateLimitHeadersAreTheBudgetAndZeroHolds() {
        val headers = mapOf("x-ratelimit-limit" to "500, 500;w=86400", "x-ratelimit-remaining" to "228", "x-ratelimit-reset" to "1158")
        val ok = assertIs<AircraftFetch.Ok>(feed(200, """{"ac":[],"now":$noon}""", headers).poll(q, noon))
        assertEquals(RateBudget(500, 228, 1158, 86_400, noon), ok.budget)
        assertEquals(HoldWindow.DAY, ok.budget!!.window)
        val qt = AircraftQuota()
        repeat(5) { qt.spend(noon) }
        assertEquals(495, qt.left(noon), "no budget yet: the local count")
        qt.answered(noon, ok.budget)
        assertEquals(228, qt.left(noon + 1000), "the feed's figure while fresh")
        assertEquals(495, qt.left(noon + 1_159_000), "past its reset: the local count again")
        assertFalse(qt.isLimited(noon))
        // Remaining 0: held until the reset before any 429, worded by the window.
        val spent = RateBudget.of(mapOf("x-ratelimit-limit" to "500;w=86400", "x-ratelimit-remaining" to "0", "x-ratelimit-reset" to "1158"), noon)
        qt.answered(noon, spent)
        assertTrue(qt.isLimited(noon + 1_157_000))
        assertFalse(qt.isLimited(noon + 1_158_000))
        assertEquals(HoldWindow.DAY, qt.window)
        assertNull(RateBudget.of(emptyMap(), noon), "an answer without the headers")
        assertNull(assertIs<AircraftFetch.Ok>(feed(200, """{"ac":[],"now":$noon}""").poll(q, noon)).budget)
    }

    @Test
    fun anOldStoredQuotaReadsBackAsAHoldWithNoWindow() {
        val old = AircraftQuota.decode("20000:37:${noon + 90_000}") // T311's three fields
        assertEquals(20_000L, old.day)
        assertEquals(463, old.left(noon))
        assertTrue(old.isLimited(noon + 89_000))
        assertFalse(old.isLimited(noon + 90_000))
        assertNull(old.window)
        assertEquals(0, old.backoffS)
        assertFalse(old.isBackoff(noon))
        // The new form round-trips the window and the backoff step.
        val n = AircraftQuota()
        n.spend(noon)
        n.limited(noon, 45, HoldWindow.MINUTE)
        val back = AircraftQuota.decode(n.encode())
        assertEquals(n.encode(), back.encode())
        assertEquals(HoldWindow.MINUTE, back.window)
        val b = AircraftQuota().apply { limited(noon, null, jitter = 0.5); limited(noon, null, jitter = 0.5) }
        assertEquals(120, AircraftQuota.decode(b.encode()).backoffS)
        assertEquals("20000:1:${noon + 45_000}:1m:0", n.encode())
        // Anything else reads as nothing held.
        assertEquals(500, AircraftQuota.decode("garbage").left(noon))
        assertFalse(AircraftQuota.decode("1:2:3:4").isLimited(0))
    }

    @Test
    fun theWaitingLineAndTheDistanceLabels() {
        assertEquals("Flights here in about 8 s", AircraftText.waitingLine(8))
        assertEquals("Flights here in about 1 s", AircraftText.waitingLine(0))
        assertEquals("Flights here in about 3 min", AircraftText.waitingLine(170))
        assertEquals(listOf("25 km", "50 km", "100 km", "200 km", "Off"), AircraftRequestRule.DISTANCE_CHOICES_KM.map { AircraftText.distanceLabel(it, ContourUnits.METERS) })
        assertEquals(listOf("16 mi", "31 mi", "62 mi", "124 mi", "Off"), AircraftRequestRule.DISTANCE_CHOICES_KM.map { AircraftText.distanceLabel(it, ContourUnits.FEET) })
        assertEquals("about 228 requests left today (UTC), about 1 h at this rate", AircraftText.quotaLine(228, false, 20, noon))
        assertEquals("Hourly flight data limit reached; back in about 90 s", AircraftText.quotaLine(0, true, 20, noon, AircraftText.holdLine(HoldWindow.HOUR, false, noon + 90_000, noon, 0)))
    }
}
