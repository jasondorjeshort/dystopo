package io.github.jasondorjeshort.dystopo.app.routing

import android.os.SystemClock
import android.util.Log
import io.github.jasondorjeshort.dystopo.app.AppSettings
import io.github.jasondorjeshort.dystopo.app.DystopoApp
import io.github.jasondorjeshort.dystopo.app.online.AreaReaders
import io.github.jasondorjeshort.dystopo.app.online.GroundMemo
import io.github.jasondorjeshort.dystopo.app.terrain.PointRead
import io.github.jasondorjeshort.dystopo.areas.BlockLayer
import io.github.jasondorjeshort.dystopo.model.RoutePoint
import io.github.jasondorjeshort.dystopo.render.ContourUnits
import io.github.jasondorjeshort.dystopo.routing.CostModel
import io.github.jasondorjeshort.dystopo.routing.DemElevation
import io.github.jasondorjeshort.dystopo.routing.ElevationSampler
import io.github.jasondorjeshort.dystopo.routing.ExposureAlong
import io.github.jasondorjeshort.dystopo.routing.ExposureParams
import io.github.jasondorjeshort.dystopo.routing.ExposureResult
import io.github.jasondorjeshort.dystopo.routing.ExposureText
import io.github.jasondorjeshort.dystopo.routing.TravelMode
import io.github.jasondorjeshort.dystopo.tiles.DemPyramid
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit

/**
 * T195: a planned route's terrain on the phone, over `shared`'s [ExposureAlong]: computed from the DEM pack that covers
 * the route (the first in precedence order whose box holds the route's, else the primary pack's) at z14, when a route is
 * planned (the route card, `GET /route`, the printed sheet's margin); never stored (no format change). One worker
 * thread; the last [CACHE] results are kept by the route's points, its mode and what the phone holds under it, so the card, the
 * sheet and the debug route share one computation. T567: that is the opened maps and the number of each elevation block under
 * the route (`HeldPicks.generationOf`, [GroundMemo]): a new number where an area's tiles came, none for a download elsewhere. Not for drive routes (the ground beside a road says little). The words
 * are [ExposureText]'s (pure, `ExposureAlongTest`). No setting (the survey: one practice, ADR 0044). T358: the DEM is the
 * one point read's composed pyramid ([demFor]), no longer one pack's.
 */
object RouteExposure {
    /** One route's terrain, the DEM pack read, the time taken, or the error. */
    class Result(val exposure: ExposureResult?, val ms: Long, val pack: String?, val error: String? = null)

    private const val CACHE = 6
    private const val TAG = "DystopoExposure"

    private val worker = Executors.newSingleThreadExecutor { r -> Thread(r, "dystopo-exposure").apply { isDaemon = true } }
    private val memo = GroundMemo<Pair<List<RoutePoint>, TravelMode>, Result>(
        CACHE, worker, { AreaReaders.state(DystopoApp.instance.tiles) },
        { (points, _) -> AreaReaders.ground(DystopoApp.instance.tiles, BlockLayer.ELEVATION, points.map { it.lat to it.lon }) },
    ) { (points, mode) ->
        PointRead.forget() // it keeps what it read, and which tiles were missing, for up to half a minute: older than the numbers just taken
        compute(points, mode)
    }

    /** One sampler per composed pyramid (T358), read under a lock on the worker. */
    private val samplers = java.util.WeakHashMap<DemPyramid, ElevationSampler>()

    @Volatile var computed = 0
        private set

    /** Whether [mode] gets the line: hike, bike and crow; not drive. */
    fun applies(mode: TravelMode): Boolean = mode != TravelMode.DRIVE

    /** The computation for [points] in [mode] (started now when new); null for drive, fewer than two points or before the tiles are up. */
    fun start(points: List<RoutePoint>, mode: TravelMode): Future<Result>? {
        if (!applies(mode) || points.size < 2) return null
        if (RouteSession.isEveryday(points)) return null // T276: nothing is computed for an everyday route
        return runCatching { memo.shown(points to mode) }.getOrNull()
    }

    /** The result when it is ready now, else null (and the computation runs). */
    fun cached(points: List<RoutePoint>, mode: TravelMode): Result? = start(points, mode)?.takeIf { it.isDone }?.let { runCatching { it.get() }.getOrNull() }

    /** Waits up to [ms] for the result (off the main thread); null for drive or on a timeout. */
    fun await(points: List<RoutePoint>, mode: TravelMode, ms: Long = 10_000): Result? =
        runCatching { start(points, mode)?.get(ms, TimeUnit.MILLISECONDS) }.getOrNull()

    /**
     * T358 (ADR 0066 build task 4): the terrain along the route by the map's rule, what the phone holds composed at the route's
     * first point (else its middle, else its end) with that point's tile fetched behind where the network is deeper
     * ([io.github.jasondorjeshort.dystopo.app.terrain.PointRead.pyramidAt]); before, the one map whose box held the route. The
     * source named is what answers at that point.
     */
    private fun demFor(points: List<RoutePoint>): Pair<DemPyramid, String?>? =
        listOf(points.first(), points[points.size / 2], points.last()).firstNotNullOfOrNull { p ->
            io.github.jasondorjeshort.dystopo.app.terrain.PointRead.pyramidAt(p.lat, p.lon, io.github.jasondorjeshort.dystopo.app.terrain.PointRead.Mode.BEHIND, "exposure")
                ?.let { it to io.github.jasondorjeshort.dystopo.app.terrain.PointRead.sourceAt(p.lat, p.lon) }
        }

    private fun compute(points: List<RoutePoint>, mode: TravelMode): Result {
        LineState.hold()
        val t0 = SystemClock.elapsedRealtime()
        val (pyramid, source) = runCatching { demFor(points) }.getOrNull() ?: return Result(null, SystemClock.elapsedRealtime() - t0, null).also { computed++ }
        return try {
            val params = ExposureParams()
            val sampler = synchronized(samplers) {
                samplers.getOrPut(pyramid) {
                    val s = DemElevation(pyramid, zoom = params.zoom)
                    val lock = Any()
                    ElevationSampler { lat, lon -> synchronized(lock) { s.elevation(lat, lon) } }
                }
            }
            val r = ExposureAlong.find(points, sampler, CostModel(mode), params)
            val ms = SystemClock.elapsedRealtime() - t0
            Log.i(TAG, "${r.samples.size} samples along ${r.lengthM.toInt()} m in $ms ms: over 30 ${r.over30.distanceM.toInt()} m, ridges ${r.ridge.distanceM.toInt()} m")
            Result(r, ms, source)
        } catch (e: Exception) {
            Log.w(TAG, "terrain along the route failed", e)
            Result(null, SystemClock.elapsedRealtime() - t0, source, "${e.javaClass.simpleName}: ${e.message}")
        } finally {
            computed++
        }
    }

    /** The card's line for [points] when computed now (the printed sheet's margin), else null. */
    fun cardLine(points: List<RoutePoint>, mode: TravelMode, units: ContourUnits, waitMs: Long = 0): String? {
        val r = if (waitMs > 0) await(points, mode, waitMs) else cached(points, mode)
        return r?.exposure?.let { ExposureText.cardLine(it, units) }
    }

    /** T217: `GET /route` `card.lines.exposure`: the card's line now ([LineState]); never waits. */
    fun lineJson(points: List<RoutePoint>, mode: TravelMode, units: ContourUnits): Map<String, Any?> =
        LineState.of(start(points, mode), WORKING) { r -> r.exposure?.let { ExposureText.cardLine(it, units) } }

    /** T217: the card's line from the plan's first frame until the answer. */
    const val WORKING = "Checking exposure"

    /** `GET /route` `exposure` and `GET /route/exposure`: the card's and the sheet's words, the figures, the stretches. */
    fun json(points: List<RoutePoint>?, mode: TravelMode?, open: Boolean, waitMs: Long = 10_000): Map<String, Any?> {
        if (points == null || points.size < 2 || mode == null) return linkedMapOf("state" to "noRoute")
        if (!applies(mode)) return linkedMapOf("state" to "mode", "mode" to mode.label)
        if (RouteSession.isEveryday(points)) return linkedMapOf("state" to "everyday", "computed" to computed) // T276
        val r = await(points, mode, waitMs) ?: return linkedMapOf("state" to "computing")
        val e = r.exposure
        val state = when {
            r.error != null -> "error"
            e == null -> "noDem"
            !e.hasData -> "noData"
            else -> "ready"
        }
        val units = AppSettings.units
        return linkedMapOf<String, Any?>("state" to state, "pack" to r.pack, "ms" to r.ms, "error" to r.error, "open" to open) +
            (e?.json(units) ?: emptyMap()) + linkedMapOf("computed" to computed)
    }
}
