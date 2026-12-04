package io.github.jasondorjeshort.dystopo.app.routing

import io.github.jasondorjeshort.dystopo.gpx.TrackStats
import io.github.jasondorjeshort.dystopo.maplibre.JsonWriter
import io.github.jasondorjeshort.dystopo.model.Route
import io.github.jasondorjeshort.dystopo.model.RoutePath
import io.github.jasondorjeshort.dystopo.model.TrackPoint
import io.github.jasondorjeshort.dystopo.pmtiles.MiniJson
import io.github.jasondorjeshort.dystopo.routing.EdgeSnap
import io.github.jasondorjeshort.dystopo.routing.Instruction
import io.github.jasondorjeshort.dystopo.routing.PlannedRoute
import io.github.jasondorjeshort.dystopo.routing.Router
import io.github.jasondorjeshort.dystopo.routing.TravelMode
import io.github.jasondorjeshort.dystopo.routing.KindReason
import io.github.jasondorjeshort.dystopo.routing.TripKind

/**
 * T108 (a T102 follow-up): the route on the route card that has not been kept, as a small file
 * (`files/route-session.json`), so it outlives the process. The card's state already lives in [RouteSession], an
 * object of the process, so an activity recreated for a configuration change (the system font scale; the manifest
 * does not list `fontScale` in `configChanges`, on purpose) finds it there; but when the process goes (Android stops a
 * background app while its user is in the system settings changing the font size, a reinstall, a force stop) the
 * route went with it. [RouteSession] writes this after every plan and deletes it on Clear and Keep, and reads it back
 * once per process.
 *
 * What is kept: the route's points as a trip path value (the [RoutePath.encode] codec, 1e-7 degrees and centimetres),
 * its id, name, description and mode, the summary numbers, the trails it follows, the turn directions (the server's
 * JSON form, [Instruction.json]) and the start and end the user pressed. Pure: [encode] and [decode] are tested.
 *
 * T114: an end that was the phone's fix also keeps that fix (`startFix`, `endFix`: its time, source and age when planned),
 * so the card still says "From: Your location" after a restart. Optional keys in version 1: a file without them reads as
 * two placed points, and a build before T114 ignores them.
 *
 * T276: two more optional keys, `tripKind` (`everyday`, `backcountry`) and `tripKindReason` (`mode`, `share`, `tap`,
 * `unknown`; `tap` when a tapped Walk or Hike chose it), so a relaunch restores the kind and a held tap. A restored plan
 * has no share in town to guess from again; a file without the keys reads by the mode (on foot: Hike, `unknown`).
 *
 * T285 (ADR 0063 Decision 7), optional keys on a drive: `metric` (`time`, `fuel`) and `fuelIndex` (the plan's), and
 * `fuel`: what it was asked for (`prefer`), whether a server planned it (`remote`), and the least-time plan's
 * `leastTimeFuelIndex` and `leastTimeS` once the phone has planned it (with that plan's `ms` and `searchBytes`), so the
 * card's line survives a restart. A file without them reads as before T285: no line.
 *
 * T448 (ADR 0073): a joined route's `path` is version 3 ([RoutePath.VERSION_LAYERS]) with its layer per stretch, so a restored
 * route is drawn dashed where it was and navigated with B's thresholds; a file written by v0.1.53 (version 2 or 1) reads as
 * before, every point detailed.
 */
object SessionRoute {
    const val VERSION = 1
    const val FILE_NAME = "route-session.json"

    /**
     * What [decode] gives back: the plan and the start and end the card was planned from; T114: [from] and [to] when the
     * file names an end as the phone's fix (null for a placed point).
     */
    class Restored(
        val plan: PlannedRoute, val start: Pair<Double, Double>, val end: Pair<Double, Double>, val savedAt: Long,
        val from: RouteOrigin.End? = null, val to: RouteOrigin.End? = null,
        /** T276: the kind and its reason, when the file has them. */
        val kind: TripKind? = null, val kindReason: KindReason? = null,
        /** T285: the drive's comparison with least time, when the file has it (`working` reads as `none`: it never finished). */
        val fuel: FuelComparison? = null,
    )

    fun encode(
        p: PlannedRoute, start: Pair<Double, Double>, end: Pair<Double, Double>, now: Long,
        from: RouteOrigin.End? = null, to: RouteOrigin.End? = null,
        kind: TripKind? = null, kindReason: KindReason? = null,
        fuel: FuelComparison? = null,
    ): String = JsonWriter.write(
        linkedMapOf(
            "version" to VERSION, "savedAt" to now, "id" to p.route.id, "name" to p.route.name, "description" to p.route.description,
            "mode" to p.mode.label,
            "path" to RoutePath.planned(p.route.points, p.mode.label, p.timeS, p.layers).encode(), // T448: version 3 with a joined route's layers
            "distanceM" to p.distanceM, "ascentM" to p.ascentM, "descentM" to p.descentM, "timeS" to p.timeS,
            "via" to p.via.map { listOf(it.first, it.second) },
            "instructions" to p.instructions.map { it.json(p.mode) },
            "start" to listOf(start.first, start.second), "end" to listOf(end.first, end.second),
        ) + listOfNotNull(
            fixJson("startFix", from), fixJson("endFix", to), kind?.let { "tripKind" to it.key }, kindReason?.let { "tripKindReason" to it.key },
            p.metric?.let { "metric" to it.key }, p.fuelIndex?.let { "fuelIndex" to it }, fuel?.let { "fuel" to fuelJson(it) }, // T285
        ),
    )

    /** T285: the comparison as the file keeps it. */
    private fun fuelJson(f: FuelComparison): Map<String, Any?> = linkedMapOf<String, Any?>(
        "prefer" to f.prefer?.key, "remote" to f.remote, "state" to f.state,
        "leastTimeFuelIndex" to f.leastTimeFuelIndex, "leastTimeS" to f.leastTimeS, "ms" to f.ms, "searchBytes" to f.searchBytes,
    ).filterValues { it != null }

    private fun fuelOf(m: Map<*, *>?, plan: PlannedRoute): FuelComparison? {
        if (m == null || plan.mode != TravelMode.DRIVE) return null
        fun num(k: String) = (m[k] as? Number)?.toDouble()
        val state = (m["state"] as? String)?.takeIf { it == LineState.READY } ?: LineState.NONE
        return FuelComparison(
            io.github.jasondorjeshort.dystopo.routing.DrivePreference.of(m["prefer"] as? String), plan.metric, m["remote"] == true,
            plan.fuelIndex, plan.timeS, num("leastTimeFuelIndex"), num("leastTimeS"), state, num("ms")?.toLong(), num("searchBytes")?.toLong(),
        )
    }

    private fun fixJson(key: String, e: RouteOrigin.End?): Pair<String, Any?>? {
        val f = e?.fix ?: return null
        return key to linkedMapOf("time" to f.timeMs, "source" to f.source, "ageS" to e.ageS)
    }

    private fun fixEnd(m: Map<*, *>?, at: Pair<Double, Double>): RouteOrigin.End? {
        if (m == null) return null
        val time = (m["time"] as? Number)?.toLong() ?: return null
        val fix = RouteOrigin.Fix(at.first, at.second, time, m["source"] as? String ?: "recorder")
        return RouteOrigin.End(at.first, at.second, fix, (m["ageS"] as? Number)?.toLong())
    }

    /** T448: a one-leg path's layer spans as the plan carries them (their metres measured along the points). */
    internal fun layersOf(path: RoutePath): List<io.github.jasondorjeshort.dystopo.routing.LayerSpan> {
        val leg = path.legs.singleOrNull() ?: return emptyList()
        val pts = leg.points
        return leg.layers.map { sp ->
            var m = 0.0
            for (k in sp.first until sp.last) m += TrackStats.distanceM(pts[k].lat, pts[k].lon, pts[k + 1].lat, pts[k + 1].lon)
            io.github.jasondorjeshort.dystopo.routing.LayerSpan(sp.layer, sp.first, sp.last, m)
        }
    }

    /** The route [text] holds; null for anything else (another version, a mode this build does not know, damage). */
    fun decode(text: String): Restored? = runCatching {
        val m = MiniJson.parseObject(text)
        if ((m["version"] as? Number)?.toInt() != VERSION) return null
        val mode = TravelMode.of(m["mode"] as? String) ?: return null
        val path = RoutePath.decode(m["path"] as String)
        val pts = path.points
        if (pts.size < 2) return null
        fun num(k: String) = (m[k] as? Number)?.toDouble()
        fun pair(k: String) = (m[k] as List<*>).let { (it[0] as Number).toDouble() to (it[1] as Number).toDouble() }
        val route = Route(m["id"] as String, m["name"] as? String ?: "Route", pts, description = m["description"] as? String, type = mode.label)
        val track = listOf(pts.map { TrackPoint(it.lat, it.lon, it.ele) })
        fun snap(lat: Double, lon: Double) = EdgeSnap(-1, 0, 0.0, lat, lon, 0.0)
        val plan = PlannedRoute(
            route, mode, num("distanceM") ?: TrackStats.of(track).distanceM, num("ascentM"), num("descentM"), num("timeS") ?: 0.0,
            TrackStats.profile(track, Router.PROFILE_SAMPLES), cost = 0.0, edges = 0,
            start = snap(pts.first().lat, pts.first().lon), end = snap(pts.last().lat, pts.last().lon), expanded = 0, metersByClass = emptyMap(),
            via = (m["via"] as? List<*>).orEmpty().mapNotNull { v -> (v as? List<*>)?.let { (it[0] as String) to (it[1] as Number).toDouble() } },
            memory = linkedMapOf("restored" to true),
            instructions = (m["instructions"] as? List<*>).orEmpty().mapNotNull { Instruction.parse(it as? Map<*, *>) },
            metric = if (mode == TravelMode.DRIVE) io.github.jasondorjeshort.dystopo.routing.DriveMetric.of(m["metric"] as? String) else null, // T285
            fuelIndex = if (mode == TravelMode.DRIVE) num("fuelIndex") else null,
            layers = layersOf(path), // T448
        )
        val start = pair("start")
        val end = pair("end")
        Restored(
            plan, start, end, (num("savedAt") ?: 0.0).toLong(), fixEnd(m["startFix"] as? Map<*, *>, start), fixEnd(m["endFix"] as? Map<*, *>, end),
            TripKind.of(m["tripKind"] as? String), KindReason.of(m["tripKindReason"] as? String),
            fuelOf(m["fuel"] as? Map<*, *>, plan),
        )
    }.getOrNull()
}
