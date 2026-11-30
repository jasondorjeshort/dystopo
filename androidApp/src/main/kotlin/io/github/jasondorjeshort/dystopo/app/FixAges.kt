package io.github.jasondorjeshort.dystopo.app

import android.location.Location
import android.os.SystemClock
import io.github.jasondorjeshort.dystopo.readout.FixAgeStats

/**
 * T409: how old each fix was when it reached the app, by provider, so a dump from a real flight says whether the lag the
 * owner saw is the receiver's (a `gps` fix already old on arrival) or a provider's delivery. Every device fix of every
 * listener passes here ([io.github.jasondorjeshort.dystopo.app.tracking.locationListener]), and the debug injections
 * ([MapController.injectLocation]); a fix delivered to two listeners counts once (same provider and elapsed stamp).
 *
 * Per provider the newest [KEEP] fixes: `ageMs` (on arrival, the phone's monotonic clock minus the fix's own
 * `elapsedRealtimeNanos`) and `wallAgeMs` (the phone's wall clock minus the fix's own time: the GNSS time for a `gps`
 * fix, so it also carries the phone clock's error). `GET /readout` › `fixAges` and the diagnostic dump's `fixes`
 * section ([dumpLines]) read them. Any thread.
 */
object FixAges {
    const val KEEP = 60

    private class Entry(val atMs: Long, val stampMs: Long, val ageMs: Long, val wallAgeMs: Long, val speedMps: Float?, val accuracyM: Float?)

    private val byProvider = LinkedHashMap<String, ArrayDeque<Entry>>()

    fun record(loc: Location) {
        val now = SystemClock.elapsedRealtime()
        val stamp = if (loc.elapsedRealtimeNanos > 0) loc.elapsedRealtimeNanos / 1_000_000 else return
        val e = Entry(now, stamp, now - stamp, System.currentTimeMillis() - loc.time,
            if (loc.hasSpeed()) loc.speed else null, if (loc.hasAccuracy()) loc.accuracy else null)
        synchronized(this) {
            val q = byProvider.getOrPut(loc.provider ?: "unknown") { ArrayDeque() }
            if (q.any { it.stampMs == stamp }) return
            q.addLast(e)
            while (q.size > KEEP) q.removeFirst()
        }
    }

    /** `GET /readout` › `fixAges`: per provider, the summary of the arrival ages and of the wall-clock ages, and the last one's. */
    fun json(): Map<String, Any?> = synchronized(this) {
        byProvider.mapValues { (_, q) ->
            linkedMapOf(
                "age" to FixAgeStats.summary(q.map { it.ageMs }),
                "wallAge" to FixAgeStats.summary(q.map { it.wallAgeMs }),
                "lastAgeMs" to q.lastOrNull()?.ageMs,
                "lastSeenS" to q.lastOrNull()?.let { (SystemClock.elapsedRealtime() - it.atMs) / 1000 },
            )
        }
    }

    /** The dump's `fixes` section: a summary line per provider, then its fixes, newest last (`s` before now, ages in ms). */
    fun dumpLines(): List<String> = synchronized(this) {
        val now = SystemClock.elapsedRealtime()
        if (byProvider.isEmpty()) return listOf("none")
        byProvider.flatMap { (p, q) ->
            val a = FixAgeStats.summary(q.map { it.ageMs })
            val w = FixAgeStats.summary(q.map { it.wallAgeMs })
            listOf("provider=$p n=${a["n"]} ageMedianMs=${a["medianMs"]} ageP90Ms=${a["p90Ms"]} ageMaxMs=${a["maxMs"]} wallAgeMedianMs=${w["medianMs"]} wallAgeP90Ms=${w["p90Ms"]}") +
                q.map { "fix provider=$p atS=-${(now - it.atMs) / 1000} ageMs=${it.ageMs} wallAgeMs=${it.wallAgeMs} speedMps=${it.speedMps ?: "-"} accM=${it.accuracyM ?: "-"}" }
        }
    }
}
