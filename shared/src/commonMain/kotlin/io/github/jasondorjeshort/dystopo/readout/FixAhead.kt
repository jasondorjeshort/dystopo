package io.github.jasondorjeshort.dystopo.readout

import io.github.jasondorjeshort.dystopo.geo.Geodesic

/**
 * T409 (the window-seat idea's pass one): a fix moved up to now. A fix is a little in the past when it arrives (the
 * receiver's solution, then the provider's delivery); at airliner speed a few seconds is a kilometre, which the owner
 * saw over sharp mountains. So, in the air, the position now is the fix carried along its own course at its own speed
 * for its age: dead reckoning over a few seconds, on the geodesic ([Geodesic.direct]).
 *
 * Moved only when [flying] (the readout's activity is Flying), the fix has a course and a speed of at least
 * [SPEED_FLOOR_MPS], and its age is positive; the age used is capped at [MAX_AGE_MS] (an older fix is carried that far
 * at most: beyond it a straight line at constant speed is a guess, and the puck turns stale long before it matters).
 * Otherwise [Ahead.moved] is false, the position is the fix's and [Ahead.reason] says why. Pure; `FixAheadTest`.
 */
object FixAhead {
    /** The most a fix is carried forward. */
    const val MAX_AGE_MS = 10_000L

    /**
     * Below this the fix is not moved (20 m/s, 72 km/h, 39 kt): above an airliner's taxiing speed and the GPS speed's
     * noise at a gate, below the stall speed of light aircraft; at lower speeds the lag is tens of metres anyway.
     */
    const val SPEED_FLOOR_MPS = 20.0

    /** Why a fix was or was not moved, for `GET /readout` › `ahead.reason`. */
    enum class Reason(val code: String) {
        MOVED("moved"), NOT_FLYING("notFlying"), NO_SPEED("noSpeed"), SLOW("belowSpeedFloor"), NO_COURSE("noCourse"), NO_AGE("noAge")
    }

    /**
     * The position now: [lat], [lon] ([moved]) or the fix's own; [distanceM] how far it was carried; [ageMs] the fix's
     * age as given, [usedMs] the age carried for (capped).
     */
    data class Ahead(
        val lat: Double, val lon: Double, val moved: Boolean, val distanceM: Double, val ageMs: Long, val usedMs: Long,
        val reason: Reason,
    ) {
        val capped: Boolean get() = moved && usedMs < ageMs
    }

    /**
     * The fix at [lat], [lon] with [speedMps] and [courseDeg] (true, degrees; null when unknown), [ageMs] old now, moved
     * when [flying] (above).
     */
    fun of(lat: Double, lon: Double, speedMps: Double?, courseDeg: Double?, ageMs: Long, flying: Boolean): Ahead {
        fun stay(r: Reason) = Ahead(lat, lon, false, 0.0, ageMs, 0L, r)
        return when {
            !flying -> stay(Reason.NOT_FLYING)
            speedMps == null || !speedMps.isFinite() -> stay(Reason.NO_SPEED)
            speedMps < SPEED_FLOOR_MPS -> stay(Reason.SLOW)
            courseDeg == null || !courseDeg.isFinite() -> stay(Reason.NO_COURSE)
            ageMs <= 0 -> stay(Reason.NO_AGE)
            else -> {
                val used = minOf(ageMs, MAX_AGE_MS)
                val d = speedMps * used / 1000.0
                val p = Geodesic.direct(lat, lon, courseDeg, d)
                Ahead(p.lat, Geodesic.normalizeLon(p.lon), true, d, ageMs, used, Reason.MOVED)
            }
        }
    }
}

/**
 * T409: the ages of recent fixes, one provider's, summarised for the diagnostic dump and `GET /readout` › `fixAges`
 * (whether the lag seen in flight is the receiver's or the provider's delivery). Pure; `FixAheadTest`.
 */
object FixAgeStats {
    /** Count, median, 90th percentile and maximum of [ages] (ms); all null but the count when there are none. */
    fun summary(ages: List<Long>): Map<String, Any?> {
        val s = ages.sorted()
        fun at(q: Double): Long? = if (s.isEmpty()) null else s[((s.size - 1) * q).let { kotlin.math.round(it).toInt() }]
        return linkedMapOf("n" to s.size, "medianMs" to at(0.5), "p90Ms" to at(0.9), "maxMs" to s.lastOrNull())
    }
}
