package io.github.jasondorjeshort.dystopo.readout

import kotlin.math.abs

/**
 * T477: one input source's clock checked at arrival (pure; `SourceClockTest`). Each sample's own stamp is compared with
 * the time it arrived, both on one clock (the phone's elapsed realtime for a sensor event); the difference is the
 * sample's lag. A batched sensor's samples lag by up to their batch time (seconds); a source whose own clock runs on
 * another base lags by the same large amount every time (a pressure sensor's `SensorEvent.timestamp` about 1,289 s
 * behind `elapsedRealtimeNanos()` on the owner's phone, 2026-12-10), and stamped as it says it would look stale beside
 * every fix, so the readout went back and restarted once a second.
 *
 * - **Learning:** the first [LEARN] samples' lags give the offset, their median (as T385 takes one base for fixes); a
 *   median within [FAR_MS] either way is a clock on the right base and the offset is 0, so a batch's normal lag is never "learned".
 *   While learning, a sample within [FAR_MS] of its arrival keeps its own stamp and one further off is stamped at arrival.
 * - **Applied:** after that each stamp is moved by the offset ([behindMs]: how far the source's clock runs behind the
 *   arrival clock; negative, ahead). A corrected sample still further than [FAR_MS] from its arrival is stamped at
 *   arrival; [LEARN] such samples in a row are a new steady offset, learned again from their lags
 *   ([relearns]). No sample is ever stamped after its arrival.
 *
 * [version] counts changes of [behindMs], so a caller tells the readout once per new offset. Not thread-safe: one caller
 * thread, or the caller's lock. Written for any source ([source] names it, as the readout's clock check does:
 * `pressure:sensor`), so a second source can use it.
 */
class SourceClock(val source: String) {
    /** The learned offset, arrival minus stamp (positive: the source's clock runs behind), or null while learning. */
    var behindMs: Long? = null
        private set

    /** Changes of [behindMs] (learned, then learned again). */
    var version = 0
        private set

    var samples = 0L
        private set

    /** Samples stamped at their arrival (too far from it, before or after the offset was applied). */
    var atArrival = 0L
        private set

    /** Times the offset was learned again from a run of samples that no longer fit it. */
    var relearns = 0L
        private set

    /** The last sample's lag before correction (arrival minus its own stamp). */
    var lastLagMs: Long? = null
        private set

    private val lags = ArrayList<Long>()

    /** The sample stamped [stampMs] by its source and arriving at [arrivalMs] (one clock): its time to use. */
    fun stamp(stampMs: Long, arrivalMs: Long): Long {
        samples++
        val lag = arrivalMs - stampMs
        lastLagMs = lag
        val offset = behindMs
        if (offset == null) {
            lags += lag
            if (lags.size >= LEARN) adopt(steady(median(lags)))
            return if (abs(lag) <= FAR_MS) minOf(stampMs, arrivalMs) else arrival(arrivalMs)
        }
        val t = stampMs + offset
        val off = arrivalMs - t
        if (abs(off) <= FAR_MS) {
            lags.clear()
            return minOf(t, arrivalMs)
        }
        lags += lag
        if (lags.size >= LEARN) {
            relearns++
            adopt(steady(median(lags)))
            val again = stampMs + behindMs!!
            if (abs(arrivalMs - again) <= FAR_MS) return minOf(again, arrivalMs)
        }
        return arrival(arrivalMs)
    }

    /** Forgets what was learned (a listener registered again may be another sensor). */
    fun reset() {
        lags.clear()
        if (behindMs != null) version++
        behindMs = null
        lastLagMs = null
    }

    fun json(): Map<String, Any?> = linkedMapOf(
        "source" to source, "behindMs" to behindMs, "learned" to (behindMs != null), "samples" to samples,
        "atArrival" to atArrival, "relearns" to relearns, "lastLagMs" to lastLagMs,
    )

    /** One line for the diagnostics dump: whole numbers only, so the report scrubber leaves it as it is. */
    fun dumpLine(): String =
        "source=$source behindMs=${behindMs ?: "-"} samples=$samples atArrival=$atArrival relearns=$relearns lastLagMs=${lastLagMs ?: "-"}"

    private fun arrival(arrivalMs: Long): Long {
        atArrival++
        return arrivalMs
    }

    private fun adopt(offset: Long) {
        lags.clear()
        if (offset != behindMs) {
            behindMs = offset
            version++
        }
    }

    companion object {
        /** Samples the offset is learned from (about 5 s at one sample a second). */
        const val LEARN = 5

        /**
         * A sample further than this from its arrival is not on the arrival clock: above a sensor batch's lag (4 s for the
         * barometer, `Barometer.BATCH_US`) with room, below the readout's [ReadoutEstimator.CLOCK_BACK_MS].
         */
        const val FAR_MS = 30_000L

        /** The steady offset from a run's median lag: 0 for a clock on the arrival's base (within [FAR_MS]). */
        fun steady(medianLagMs: Long): Long = if (abs(medianLagMs) <= FAR_MS) 0L else medianLagMs

        fun median(xs: List<Long>): Long {
            val s = xs.sorted()
            return s[s.size / 2]
        }
    }
}
