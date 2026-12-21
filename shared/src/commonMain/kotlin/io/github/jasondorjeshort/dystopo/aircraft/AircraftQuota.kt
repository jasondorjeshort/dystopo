package io.github.jasondorjeshort.dystopo.aircraft

/**
 * T530 (ADR 0085's amendment section 7): the feed's windows a 429 can name. Keyless traffic has 30-second, 1-minute,
 * 1-hour and 1-day windows (numbers unpublished); the 429's body names the one that tripped. [code] is the stored and
 * JSON form.
 */
enum class HoldWindow(val code: String, val seconds: Long) {
    S30("30s", 30), MINUTE("1m", 60), HOUR("1h", 3_600), DAY("1d", 86_400);

    companion object {
        fun of(code: String?): HoldWindow? = entries.firstOrNull { it.code == code }

        /** The window of a span in seconds (an `x-ratelimit-limit` `w=`), or null when it is none of the four. */
        fun ofSeconds(s: Long?): HoldWindow? = entries.firstOrNull { it.seconds == s }

        /**
         * The window a 429's body names (the feed's OpenAPI: "the window that tripped is named in the body (30-second,
         * 1-minute, 1-hour or 1-day...)"). Read loosely, as the exact form is not published: the earliest in the text of
         * "30-second" (or "30s", "30 s", "30 seconds"), "1-minute" ("minute", "60 s"), "1-hour" ("hour", "3600"), "1-day"
         * ("day", "daily", "24h", "86400"), case-insensitive; null when none is.
         */
        fun fromBody(body: String?): HoldWindow? {
            val t = body?.lowercase() ?: return null
            if (t.isBlank()) return null
            val tests = listOf(
                S30 to Regex("""\b30[- ]?(s|sec|secs|second|seconds)\b"""),
                MINUTE to Regex("""\b(1[- ]?(m|min|minute)|minute|minutely|60[- ]?(s|sec|second|seconds))\b"""),
                HOUR to Regex("""\b(1[- ]?(h|hr|hour)|hour|hourly|3600[- ]?s?)\b"""),
                DAY to Regex("""\b(1[- ]?(d|day)|day|daily|24[- ]?(h|hour)|86400[- ]?s?)\b"""),
            )
            return tests.mapNotNull { (w, re) -> re.find(t)?.let { w to it.range.first } }.minByOrNull { it.second }?.first
        }
    }
}

/**
 * T530: the feed's own budget from an answer's undocumented rate-limit headers (`x-ratelimit-limit: 500, 500;w=86400`,
 * `x-ratelimit-remaining: 228`, `x-ratelimit-reset: 1158`, observed 2026-12-18 on a metered answer): the [limit], the
 * requests [remaining], seconds to the window's [resetS], the window ([windowS], from `w=`), read at [atMs].
 */
data class RateBudget(val limit: Int?, val remaining: Int?, val resetS: Long?, val windowS: Long?, val atMs: Long) {
    val window: HoldWindow? get() = HoldWindow.ofSeconds(windowS)

    /** Whether the budget still describes the window at [nowMs] (its reset not passed). */
    fun fresh(nowMs: Long): Boolean = resetS != null && nowMs < atMs + resetS * 1000

    fun json(nowMs: Long): Map<String, Any?> = linkedMapOf(
        "limit" to limit, "remaining" to remaining, "resetS" to resetS, "windowS" to windowS, "window" to window?.code,
        "ageS" to (nowMs - atMs) / 1000, "fresh" to fresh(nowMs),
    )

    companion object {
        /** The budget in [headers] (lower-case names), or null when the answer carries none. */
        fun of(headers: Map<String, String>, atMs: Long): RateBudget? {
            val limitH = headers["x-ratelimit-limit"]
            val remaining = headers["x-ratelimit-remaining"]?.trim()?.toIntOrNull()
            val reset = headers["x-ratelimit-reset"]?.trim()?.toLongOrNull()?.takeIf { it >= 0 }
            if (limitH == null && remaining == null && reset == null) return null
            val limit = limitH?.split(',', ';')?.firstOrNull()?.trim()?.toIntOrNull()
            val w = limitH?.let { Regex("""w\s*=\s*(\d+)""").find(it)?.groupValues?.get(1)?.toLongOrNull() }
            return RateBudget(limit, remaining, reset, w, atMs)
        }
    }
}

/**
 * T311: the live feed's requests the phone spent today (the feed counts per IP: 500 a day without a key), and the hold a
 * 429 asks for. The count is the phone's own, so the remaining figure is "about" (other devices behind the same address
 * spend the same allowance). Stored on the phone as [encode] (a count, a day and the hold; no position, no feed data).
 * Pure: every time is epoch ms passed in.
 *
 * T530 (section 7's holds): a 429 holds for its `Retry-After`, remembering the window its body names ([window]); a 429
 * without a usable header holds for a doubling backoff, 60 s to 900 s, jittered ([backoffS], reset by an answer); never
 * until a computed midnight. An answer's rate-limit headers ([budget]) are read first: `remaining` 0 sets the same hold
 * from `reset` before any 429, and the requests left are the feed's figure while it is fresh, the local count otherwise.
 * The stored form gained the window and the backoff step; an old three-field form reads as a hold with no window.
 */
class AircraftQuota(
    var day: Long = -1,
    var spent: Int = 0,
    var limitedUntilMs: Long = 0,
    var window: HoldWindow? = null,
    var backoffS: Int = 0,
) {
    /** The feed's last budget (from an answer's headers; in memory only). */
    var budget: RateBudget? = null

    /** Counts one request at [nowMs], starting a new count when the UTC day changed. */
    fun spend(nowMs: Long) {
        roll(nowMs)
        spent++
    }

    /** Requests left today: the feed's daily figure while its budget is fresh, else the phone's own count (never below 0). */
    fun left(nowMs: Long, daily: Int = AircraftRules.DAILY_REQUESTS): Int {
        roll(nowMs)
        val b = budget
        if (b != null && b.fresh(nowMs) && b.remaining != null && (b.window == null || b.window == HoldWindow.DAY)) return b.remaining.coerceAtLeast(0)
        return (daily - spent).coerceAtLeast(0)
    }

    /**
     * A 429 at [nowMs]: held for [retryAfterS] when usable (above 0), with the window the body named ([named]); else for
     * the next backoff step ([nextBackoffS]) times a jitter of 0.8 to 1.2 ([jitter], 0 to 1), within 60 to 900 s.
     */
    fun limited(nowMs: Long, retryAfterS: Long?, named: HoldWindow? = null, jitter: Double = 0.5) {
        roll(nowMs)
        window = named
        if (retryAfterS != null && retryAfterS > 0) {
            limitedUntilMs = nowMs + retryAfterS * 1000
            backoffS = 0
        } else {
            backoffS = nextBackoffS(backoffS)
            val s = (backoffS * (0.8 + 0.4 * jitter.coerceIn(0.0, 1.0))).coerceIn(BACKOFF_MIN_S.toDouble(), BACKOFF_MAX_S.toDouble())
            limitedUntilMs = nowMs + (s * 1000).toLong()
        }
    }

    /**
     * An answer at [nowMs] with its [budget] (null: no rate-limit headers): the backoff resets; a budget at 0 remaining
     * holds until its reset, worded by its window.
     */
    fun answered(nowMs: Long, budget: RateBudget?) {
        roll(nowMs)
        backoffS = 0
        if (budget == null) return
        this.budget = budget
        val reset = budget.resetS
        if (budget.remaining != null && budget.remaining <= 0 && reset != null && reset > 0) {
            limitedUntilMs = nowMs + reset * 1000
            window = budget.window
        }
    }

    /** Whether a hold still stands at [nowMs]. */
    fun isLimited(nowMs: Long): Boolean = nowMs < limitedUntilMs

    /** Whether the standing hold is the backoff's (a 429 without a usable header). */
    fun isBackoff(nowMs: Long): Boolean = isLimited(nowMs) && backoffS > 0

    /** Lifts any hold (debug `POST /aircraft?limit=0`). */
    fun lift() {
        limitedUntilMs = 0
        window = null
        backoffS = 0
    }

    private fun roll(nowMs: Long) {
        val d = dayOf(nowMs)
        if (d != day) {
            day = d
            spent = 0
        }
    }

    fun encode(): String = "$day:$spent:$limitedUntilMs:${window?.code ?: ""}:$backoffS"

    fun json(nowMs: Long): Map<String, Any?> = linkedMapOf(
        "utcDay" to dayOf(nowMs), "spentToday" to (if (dayOf(nowMs) == day) spent else 0), "leftToday" to left(nowMs),
        "daily" to AircraftRules.DAILY_REQUESTS, "limited" to isLimited(nowMs),
        "limitedForS" to if (isLimited(nowMs)) (limitedUntilMs - nowMs + 999) / 1000 else 0,
        "holdUntilMs" to limitedUntilMs.takeIf { isLimited(nowMs) }, "window" to window?.code?.takeIf { isLimited(nowMs) },
        "backoff" to isBackoff(nowMs), "backoffS" to backoffS, "budget" to budget?.json(nowMs), "stored" to encode(),
    )

    companion object {
        const val DAY_MS = 86_400_000L
        const val BACKOFF_MIN_S = 60
        const val BACKOFF_MAX_S = 900

        fun dayOf(ms: Long): Long = ms.floorDiv(DAY_MS)

        /** The backoff's next step after [s]: 60, 120, 240, 480, 900, 900... */
        fun nextBackoffS(s: Int): Int = if (s <= 0) BACKOFF_MIN_S else (s * 2).coerceAtMost(BACKOFF_MAX_S)

        /** The stored form: `day:spent:until` (before T530: a hold with no window) or `day:spent:until:window:backoffS`. */
        fun decode(s: String?): AircraftQuota {
            val f = s?.split(':') ?: return AircraftQuota()
            if (f.size != 3 && f.size != 5) return AircraftQuota()
            val q = AircraftQuota(f[0].toLongOrNull() ?: -1, f[1].toIntOrNull() ?: 0, f[2].toLongOrNull() ?: 0)
            if (f.size == 5) {
                q.window = HoldWindow.of(f[3])
                q.backoffS = f[4].toIntOrNull()?.coerceIn(0, BACKOFF_MAX_S) ?: 0
            }
            return q
        }

        /** A Retry-After header's seconds (the delta form; an HTTP date is not parsed and reads as null). */
        fun retryAfter(header: String?): Long? = header?.trim()?.toLongOrNull()?.takeIf { it >= 0 }
    }
}
