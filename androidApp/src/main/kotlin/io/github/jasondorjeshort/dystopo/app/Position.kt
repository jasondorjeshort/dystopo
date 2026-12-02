package io.github.jasondorjeshort.dystopo.app

import android.location.Location
import android.os.SystemClock
import io.github.jasondorjeshort.dystopo.readout.FixKind
import io.github.jasondorjeshort.dystopo.readout.PositionFix
import io.github.jasondorjeshort.dystopo.readout.PositionRule

/**
 * T429 (ADR 0077, decision 2): the one position every view reads. Every listener offers its fixes here ([offer]): the
 * map's own (`map`, GPS and network), the GNSS view's GPS listener (`gnss`), the recorder's kept fixes (`recorder`),
 * navigation's own GPS (`nav`), the debug injection (`inject`) and the terrain estimate (`estimate`, kept to be named
 * and never chosen). The newest fix of each listener and kind is kept; [PositionRule.choose] picks among them (newest
 * wins; a GPS fix younger than 10 s beats a network fix; the estimate never; while fixes are injected only injected ones).
 *
 * Readers: [location] (the chosen fix as taken: the viewshed's origin, navigation's seed, the readout's glance line) and
 * [now] (the same moved up to now under Flying, T409, a GPS-class fix only: the Horizon view, the Panorama, the List, the
 * GNSS screen through `Gnss.position()`, `MapController.positionNow()`, the flights' poller and layer). The map's puck,
 * the recorder and navigation keep their own capture and rules (T251's one position on the map, T203's estimate).
 * [note] is the sky views' place line on a coarse or old fix. `GET /position` is [json]. Any thread.
 */
object Position {
    private class Entry(val fix: PositionFix, val loc: Location)

    private val entries = LinkedHashMap<String, Entry>()

    /** Fixes offered, per listener (`GET /position` › `offered`). */
    private val offered = java.util.concurrent.ConcurrentHashMap<String, Long>()

    private val app get() = DystopoApp.instance

    /** While injected fixes drive the map (debug): then only injected fixes count. */
    private fun injecting(): Boolean = runCatching { app.map.injectedLocation }.getOrDefault(false)

    private fun flying(): Boolean = runCatching { app.map.flying() }.getOrDefault(false)

    /**
     * When [loc] was taken, elapsed realtime: its own stamp (negative for a fix older than the phone's uptime, as an
     * injected `lagMs` may be), else its wall time's age before [now], else [now].
     */
    private fun stampMs(loc: Location, now: Long): Long = when {
        loc.elapsedRealtimeNanos != 0L -> loc.elapsedRealtimeNanos / 1_000_000
        loc.time > 0L -> now - (System.currentTimeMillis() - loc.time).coerceAtLeast(0L)
        else -> now
    }

    /**
     * A fix [loc] heard by [listener] (`map`, `gnss`, `recorder`, `nav`, `inject`, `estimate`); [injected] for a debug
     * injection (and the fixes made from one while injecting).
     */
    fun offer(loc: Location, listener: String, injected: Boolean = false) {
        val now = SystemClock.elapsedRealtime()
        val estimate = listener == "estimate" || loc.provider == io.github.jasondorjeshort.dystopo.app.tracking.TerrainSource.SOURCE
        val f = PositionFix(
            loc.latitude, loc.longitude, FixKind.of(loc.provider, listener, estimate), listener,
            if (loc.hasAccuracy()) loc.accuracy.toDouble() else null, stampMs(loc, now), now, injected,
            if (loc.hasSpeed()) loc.speed.toDouble() else null, if (loc.hasBearing()) loc.bearing.toDouble() else null,
        )
        offered.merge(listener, 1L, Long::plus)
        synchronized(entries) { entries[f.key] = Entry(f, loc) }
    }

    /** Injection ended (`POST /location?device=1`): the injected fixes are let go. */
    fun clearInjected() {
        synchronized(entries) { entries.values.removeAll { it.fix.injected } }
    }

    /** The rule's choice now, with the location of the chosen fix. */
    private fun pick(now: Long = SystemClock.elapsedRealtime()): Pair<PositionRule.Choice, Location?> {
        val list = synchronized(entries) { entries.values.toList() }
        val c = PositionRule.choose(list.map { it.fix }, now, injecting())
        return c to c.chosen?.let { ch -> list.firstOrNull { it.fix === ch }?.loc }
    }

    /** The chosen fix as the rule sees it (kind, accuracy, ages), or null before any. */
    fun chosen(): PositionFix? = pick().first.chosen

    /** The chosen fix as the rule sees it with its location as taken, or null before any (one read: the two agree). */
    fun chosenWithLocation(): Pair<PositionFix, Location>? = pick().let { (c, l) -> c.chosen?.let { f -> l?.let { f to it } } }

    /** The chosen fix as taken (never moved), or null before any. */
    fun location(): Location? = pick().second

    /**
     * The chosen fix moved up to now under Flying (T409's `FixAhead`: along its course for its age, capped at 10 s, at
     * 20 m/s or more), a GPS-class fix only: a network fix is never moved ahead. Off Flying, or not moved, [location].
     */
    fun now(): Location? {
        val t = SystemClock.elapsedRealtime()
        val (c, loc) = pick(t)
        val f = c.chosen ?: return null
        loc ?: return null
        val a = f.ahead(t, flying())
        if (!a.moved) return loc
        return Location(loc).apply {
            latitude = a.lat
            longitude = a.lon
            time = loc.time + a.usedMs
            elapsedRealtimeNanos = loc.elapsedRealtimeNanos + a.usedMs * 1_000_000
        }
    }

    /** Whether [loc] (a fix the map's listener heard) is of the class the rule chose: a network fix while a GPS fix wins is not. */
    fun sameClassAsChosen(loc: Location): Boolean {
        val c = chosen() ?: return true
        val k = FixKind.of(loc.provider, "map")
        return k.gpsClass == c.kind.gpsClass
    }

    /** The sky views' place line at the fix on a coarse or old fix ([PositionRule.note]), in the user's units; else null. */
    fun note(): String? = PositionRule.note(chosen(), SystemClock.elapsedRealtime(), AppSettings.units)

    /** A provider as the views report it: `gps`, `network`, `passive`, `debug` (an injected fix with none), `estimate`, else as given. */
    fun provider(loc: Location?): String? = when (val p = loc?.provider) {
        null -> null
        "dystopo-debug" -> "debug"
        io.github.jasondorjeshort.dystopo.app.tracking.TerrainSource.SOURCE -> "estimate"
        else -> p
    }

    /** What a view stood on, for its debug route: `lat`, `lon` (6 decimals), `provider`; null without a fix. */
    fun brief(loc: Location?): Map<String, Any?>? = loc?.let {
        linkedMapOf("lat" to r6(it.latitude), "lon" to r6(it.longitude), "provider" to provider(it))
    }

    private fun r6(v: Double) = Math.round(v * 1e6) / 1e6

    private fun fixJson(f: PositionFix, now: Long, loc: Location?): Map<String, Any?> = linkedMapOf(
        "lat" to r6(f.lat), "lon" to r6(f.lon), "provider" to provider(loc), "kind" to f.kind.code, "listener" to f.listener,
        "accuracyM" to f.accuracyM?.let { Math.round(it * 10) / 10.0 }, "ageMs" to f.ageMs(now), "arrivedAgoMs" to (now - f.arrivedAtMs),
        "injected" to f.injected, "coarse" to PositionRule.coarse(f),
    )

    /** `GET /position`: the choice (and where it stands now under Flying), the rejected candidates with their reasons, the rule. */
    fun json(): Map<String, Any?> {
        val t = SystemClock.elapsedRealtime()
        val list = synchronized(entries) { entries.values.toList() }
        val c = PositionRule.choose(list.map { it.fix }, t, injecting())
        fun locOf(f: PositionFix) = list.firstOrNull { it.fix === f }?.loc
        val chosen = c.chosen
        val moved = now()
        val ahead = chosen?.ahead(t, flying())
        return linkedMapOf(
            "chosen" to chosen?.let { fixJson(it, t, locOf(it)) },
            "now" to moved?.let { brief(it) },
            "movedAhead" to (ahead?.moved == true), "aheadM" to ahead?.takeIf { it.moved }?.let { Math.round(it.distanceM * 10) / 10.0 },
            "note" to note(),
            "rejected" to c.rejected.map { r -> fixJson(r.fix, t, locOf(r.fix)) + mapOf("reason" to r.reason.code, "why" to r.reason.text) },
            "injecting" to injecting(), "flying" to flying(),
            "offered" to offered.toSortedMap(),
            "rule" to linkedMapOf("gpsPrecedenceMs" to PositionRule.GPS_PRECEDENCE_MS, "coarseM" to PositionRule.COARSE_M, "oldMs" to PositionRule.OLD_MS),
        )
    }
}
