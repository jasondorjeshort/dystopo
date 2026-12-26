package io.github.jasondorjeshort.dystopo.app.routing

import android.os.SystemClock
import android.util.Log
import io.github.jasondorjeshort.dystopo.app.AppSettings
import io.github.jasondorjeshort.dystopo.app.DystopoApp
import io.github.jasondorjeshort.dystopo.app.HeldTile
import io.github.jasondorjeshort.dystopo.app.TileService
import io.github.jasondorjeshort.dystopo.app.online.AreaReaders
import io.github.jasondorjeshort.dystopo.app.online.GroundMemo
import io.github.jasondorjeshort.dystopo.areas.BlockLayer
import io.github.jasondorjeshort.dystopo.gpx.TrackStats
import io.github.jasondorjeshort.dystopo.model.RoutePoint
import io.github.jasondorjeshort.dystopo.render.ContourUnits
import io.github.jasondorjeshort.dystopo.render.UnitFormat
import io.github.jasondorjeshort.dystopo.routing.TravelMode
import io.github.jasondorjeshort.dystopo.routing.WaterAlong
import io.github.jasondorjeshort.dystopo.routing.WaterAlongResult
import io.github.jasondorjeshort.dystopo.routing.WaterClass
import io.github.jasondorjeshort.dystopo.routing.WaterGaps
import io.github.jasondorjeshort.dystopo.routing.WaterItem
import io.github.jasondorjeshort.dystopo.routing.WaterKind
import io.github.jasondorjeshort.dystopo.routing.WaterStats
import io.github.jasondorjeshort.dystopo.routing.isSource
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit

/**
 * T187: water along a planned, kept or navigated route on the phone, over T179's [WaterAlong]: computed from the map
 * tiles the phone holds when a route is planned ([RouteOverlay.show], the route card, `GET /route`), a trip opens
 * ([io.github.jasondorjeshort.dystopo.app.trips.TripOverlay.show]) or navigation starts
 * ([io.github.jasondorjeshort.dystopo.app.nav.NavSession]); never stored in the synced `path` or `directions` (no format
 * change). One worker thread; the last [CACHE] results are kept by the route's points and what the phone holds under them
 * ([GroundMemo]), so the card, the markers and the debug route share one computation.
 *
 * Tiles: each z14 tile under the route from the copy the map draws ([AreaReaders.water]: T567, a downloaded area's as an offline
 * map's), or the wider one of a copy that stops before z14; the `drainage` layer comes from the same copy
 * (present in a `devtool drainage-pack` map only). A tile kept from browsing counts too, but one that lands after the answer
 * does not make it anew. With the `waterAlongRoute` setting off nothing is computed.
 * The words are [WaterText]'s (pure, `RouteWaterTest`).
 */
object RouteWater {
    /** One route's water: the items in route order, the route's length (haversine, as `alongM`), the counters. */
    class Result(
        val items: List<WaterItem>,
        val lengthM: Double,
        val stats: WaterStats?,
        val ms: Long,
        val packs: List<String>,
        val zoom: Int?,
        val error: String? = null,
        /** T567: the copies the tiles came from ([HeldTile.copy]). */
        val copies: List<String> = emptyList(),
        /** T567: the stretches no map here lists the water of ([WaterAlongResult.unread]): nothing is said of them. */
        val unread: List<Pair<Double, Double>> = emptyList(),
    ) {
        val longest: Pair<Double, Double> get() = WaterGaps.longest(items, lengthM, unread)
        val unreadM: Double get() = unread.sumOf { (a, b) -> b - a }

        /** Whether some of the ground from [fromM] on, [lengthM] metres of it, is unread. */
        fun unreadIn(fromM: Double, lengthM: Double): Boolean = unread.any { (a, b) -> minOf(b, fromM + lengthM) - maxOf(a, fromM) >= WaterText.UNREAD_M }
    }

    private const val CACHE = 6
    private const val TAG = "DystopoWater"

    private val worker = Executors.newSingleThreadExecutor { r -> Thread(r, "dystopo-water").apply { isDaemon = true } }
    private val memo = GroundMemo<List<RoutePoint>, Result>(
        CACHE, worker, { AreaReaders.state(DystopoApp.instance.tiles) },
        { points -> AreaReaders.ground(DystopoApp.instance.tiles, BlockLayer.MAP, points.map { it.lat to it.lon }) },
    ) { points -> DystopoApp.instance.leaseTiles().use { compute(points, DystopoApp.instance.tiles) } } // T578b: a map switched meanwhile closes no file under it

    @Volatile var computed = 0
        private set

    /**
     * The computation for [points] (started now when new); null with the setting off, fewer than two points or before the tiles are up.
     * T276: null for the session's everyday route ([RouteSession.isEveryday]): nothing is computed for it.
     */
    fun start(points: List<RoutePoint>): Future<Result>? {
        if (!applies(points)) return null
        return runCatching { memo.shown(points) }.getOrNull()
    }

    /** Whether water is worked out for [points] at all ([start]). */
    fun applies(points: List<RoutePoint>): Boolean = AppSettings.waterAlongRoute && points.size >= 2 && !RouteSession.isEveryday(points)

    /** [start], for the ground as it is now: for who waits. */
    private fun fresh(points: List<RoutePoint>): Future<Result>? = if (start(points) == null) null else runCatching { memo.fresh(points) }.getOrNull()

    /** The result for [points] when it is ready now, else null (and the computation runs). */
    fun cached(points: List<RoutePoint>): Result? = start(points)?.takeIf { it.isDone }?.let { runCatching { it.get() }.getOrNull() }

    /** Waits up to [ms] for [points]' result (off the main thread); null with the setting off or on a timeout. */
    fun await(points: List<RoutePoint>, ms: Long = 10_000): Result? =
        runCatching { fresh(points)?.get(ms, TimeUnit.MILLISECONDS) }.getOrNull()

    /** Calls [then] on the water worker with [points]' result once it is ready (not with the setting off). */
    fun async(points: List<RoutePoint>, then: (Result) -> Unit) {
        val f = fresh(points) ?: return
        worker.execute { runCatching { f.get() }.getOrNull()?.let(then) }
    }

    /** The setting changed: the route and trip markers redraw from it (or leave the map). */
    fun onSettings() = redraw()

    /** The markers of the route and the trip shown, from the answer of now (T567: another was made for the ground of a card's line). */
    fun redraw() {
        RouteSession.overlay.refreshWater()
        io.github.jasondorjeshort.dystopo.app.trips.Trips.overlay.refreshWater()
    }

    /** The vector tiles' deepest zoom. */
    private const val MAX_ZOOM = 14

    private fun compute(points: List<RoutePoint>, tiles: TileService): Result {
        val packs = tiles.packs
        LineState.hold()
        val t0 = SystemClock.elapsedRealtime()
        val lengthM = (1 until points.size).sumOf { TrackStats.distanceM(points[it - 1].lat, points[it - 1].lon, points[it].lat, points[it].lon) }
        val lat0 = points.minOf { it.lat }; val lat1 = points.maxOf { it.lat }
        val lon0 = points.minOf { it.lon }; val lon1 = points.maxOf { it.lon }
        val near = packs.osmPacks.filter { a -> a.header.let { h -> h.maxLon >= lon0 && h.minLon <= lon1 && h.maxLat >= lat0 && h.minLat <= lat1 } }
        val names = near.mapNotNull { packs.packOf(it) }
        return try {
            val copies = LinkedHashSet<String>()
            val r = WaterAlong.findHeld(points, AreaReaders.water(tiles) { copies += it.copy }, MAX_ZOOM)
            val ms = SystemClock.elapsedRealtime() - t0
            val zoom = r.stats.zoom.takeIf { copies.isNotEmpty() || r.unread.sumOf { (a, b) -> b - a } < lengthM }
            Log.i(TAG, "${r.items.size} items along ${lengthM.toInt()} m in $ms ms (z$zoom, ${r.stats.tiles} tiles, drainage ${r.stats.drainageLayer}, ${r.unread.size} stretches unread)")
            Result(r.items, lengthM, r.stats, ms, names, zoom, copies = copies.toList(), unread = r.unread)
        } catch (e: Exception) {
            Log.w(TAG, "water along the route failed", e)
            Result(emptyList(), lengthM, null, SystemClock.elapsedRealtime() - t0, names, null, "${e.javaClass.simpleName}: ${e.message}")
        } finally {
            computed++
        }
    }

    /** T217: `GET /route` `card.lines.water`: the card's line now ([LineState]); never waits. */
    fun lineJson(points: List<RoutePoint>, units: ContourUnits): Map<String, Any?> =
        LineState.of(start(points), WORKING) { if (it.error != null) null else WaterText.cardLine(it.items, units, it.lengthM, it.unreadM) }

    /** T217: the card's line from the plan's first frame until the answer. */
    const val WORKING = "Looking for water along the route"

    /** `GET /route` `water` and `GET /route/water`: the card's words, the list with each row's gap, the counters. */
    fun json(points: List<RoutePoint>?, open: Boolean, waitMs: Long = 10_000): Map<String, Any?> {
        if (!AppSettings.waterAlongRoute) return linkedMapOf("enabled" to false)
        if (points == null || points.size < 2) return linkedMapOf("enabled" to true, "state" to "noRoute")
        if (RouteSession.isEveryday(points)) return linkedMapOf("enabled" to true, "state" to "everyday", "computed" to computed) // T276
        val r = await(points, waitMs) ?: return linkedMapOf("enabled" to true, "state" to "computing")
        return linkedMapOf("enabled" to true, "state" to if (r.error != null) "error" else "ready") + resultJson(r, AppSettings.units) +
            mapOf("open" to open, "list" to if (open) WaterListLayout.json(points) else null) // T192: the rows as drawn
    }

    fun resultJson(r: Result, units: ContourUnits): Map<String, Any?> {
        val (gapFrom, gapTo) = r.longest
        return linkedMapOf(
            "card" to if (r.error != null) null else WaterText.cardLine(r.items, units, r.lengthM, r.unreadM), "longest" to WaterText.longestLine(r.items, r.lengthM, units, r.unread),
            "hint" to WaterText.HINT,
            "lengthM" to r1(r.lengthM), "count" to r.items.size, "sources" to r.items.count { it.isSource },
            "longestGapM" to r1(gapTo - gapFrom), "longestGap" to linkedMapOf("fromM" to r1(gapFrom), "toM" to r1(gapTo)),
            "unreadM" to r1(r.unreadM), "unread" to r.unread.map { (a, b) -> listOf(r1(a), r1(b)) }, // T567
            "zoom" to r.zoom, "packs" to r.packs, "copies" to r.copies, "ms" to r.ms, "error" to r.error, "stats" to r.stats?.json(),
            "items" to r.items.mapIndexed { i, it ->
                linkedMapOf<String, Any?>("n" to i + 1) + it.json() +
                    linkedMapOf("source" to it.isSource, "gapToNextM" to r1(WaterText.gapToNext(r.items, i, r.lengthM)), "gapUnreadM" to r1(WaterText.unreadToNext(r.items, i, r.lengthM, r.unread)), "row" to WaterText.row(r.items, i, r.lengthM, units, r.unread))
            },
        )
    }

    private fun r1(v: Double) = Math.round(v * 10) / 10.0
}

/**
 * T187: the words of water along a route (pure; `RouteWaterTest`; ADR 0031, the owner adjusts them). The class labels are
 * T179's ([WaterItem.label]); nothing here says "reliable", "safe" or "drinking water".
 */
object WaterText {
    /** Under the list: where the words come from. */
    const val HINT = "From the map and the terrain, not reports: check locally, conditions change."

    /**
     * The route card's line, which opens the list: "Water: 3 crossings, the next is likely flowing in 1.2 km", "Water: 2
     * places, the next is a mapped water tap at the start". With one item there is no "next": "Water: 1 place, a mapped
     * spring in 1.2 km", "Water: 1 crossing, not likely flowing". Only streams can be without a source, so that form is
     * always crossings.
     *
     * T567: with [unreadM] of the route's [lengthM] on no map that lists water, none found there is no answer, and the line says so:
     * "Water: no detailed map along the route", "Water: none found, no detailed map for 2.40 km", "Water: 3 crossings, ...; no
     * detailed map for 2.40 km".
     */
    fun cardLine(items: List<WaterItem>, units: ContourUnits, lengthM: Double = 0.0, unreadM: Double = 0.0): String {
        if (unreadM < UNREAD_M) return found(items, units)
        val part = "no detailed map for ${UnitFormat.distance(unreadM, units)}"
        return when {
            items.isNotEmpty() -> "${found(items, units)}; $part"
            unreadM > lengthM - UNREAD_M -> "Water: no detailed map along the route"
            else -> "Water: none found, $part"
        }
    }

    /** Less of a route than this on no detailed map is not told, metres. */
    const val UNREAD_M = 50.0

    private fun found(items: List<WaterItem>, units: ContourUnits): String {
        if (items.isEmpty()) return "Water: none found along the route"
        val n = items.size
        val noun = if (items.all { it.kind == WaterKind.STREAM }) (if (n == 1) "crossing" else "crossings") else (if (n == 1) "place" else "places")
        val next = items.firstOrNull { it.isSource } ?: return "Water: $n $noun, " + if (n == 1) "not likely flowing" else "none likely flowing"
        val at = if (next.alongM < PASS_M) "at the start" else "in ${UnitFormat.distance(next.alongM, units)}"
        return "Water: $n $noun, " + (if (n == 1) "" else "the next is ") + "${sourceWords(next)} $at"
    }

    /**
     * The route card's second line: "Longest stretch without water: 6.2 km" (null with no source at all, the card says so). T567: with
     * a part of the route [unread], "Longest mapped stretch without water: 3.1 km", which never runs over that part.
     */
    fun longestLine(items: List<WaterItem>, lengthM: Double, units: ContourUnits, unread: List<Pair<Double, Double>> = emptyList()): String? {
        if (items.none { it.isSource }) return null
        val whole = unread.sumOf { (a, b) -> b - a } < UNREAD_M
        val (a, b) = WaterGaps.longest(items, lengthM, if (whole) emptyList() else unread)
        if (!whole && b - a < UNREAD_M) return null // hardly any of it is mapped
        return "Longest ${if (whole) "" else "mapped "}stretch without water: ${UnitFormat.distance(b - a, units)}"
    }

    /** "likely flowing", "a mapped spring": a source in the card's sentence. */
    fun sourceWords(i: WaterItem): String = when (i.kind) {
        WaterKind.STREAM -> if (i.waterClass == WaterClass.LIKELY_FLOWING) "likely flowing" else i.label.lowercase()
        WaterKind.SPRING -> "a mapped spring"
        WaterKind.TAP -> "a mapped water tap"
        WaterKind.LAKE -> "a lake or pond"
    }

    /** From item [index] to the next item listed, or to the route's end. */
    fun gapToNext(items: List<WaterItem>, index: Int, lengthM: Double): Double =
        ((items.getOrNull(index + 1)?.alongM ?: lengthM) - items[index].alongM).coerceAtLeast(0.0)

    /** T567: how much of that lies on no detailed map ([unread]), metres. */
    fun unreadToNext(items: List<WaterItem>, index: Int, lengthM: Double, unread: List<Pair<Double, Double>>): Double {
        val from = items[index].alongM
        val to = from + gapToNext(items, index, lengthM)
        return unread.sumOf { (a, b) -> (minOf(b, to) - maxOf(a, from)).coerceAtLeast(0.0) }
    }

    /**
     * One row of the list: "3. 2.4 km  Stream, likely flowing (mapped) · Paradise River · bridge · next 0.8 km", the
     * last row "· end 1.1 km"; a spring, tap or lake off the route says how far ("· 60 m off the route"). T567: with a
     * part of the way to the next on no detailed map "· next 6.2 km, 2.4 km unmapped".
     */
    fun row(items: List<WaterItem>, index: Int, lengthM: Double, units: ContourUnits, unread: List<Pair<Double, Double>> = emptyList()): String {
        val it = items[index]
        val sb = StringBuilder()
        sb.append(index + 1).append(". ").append(UnitFormat.distance(it.alongM, units)).append("  ").append(it.label).append(" (").append(it.basis.label).append(")")
        it.name?.let { n -> sb.append(" · ").append(n) }
        if (it.bridge) sb.append(" · bridge")
        if (it.offsetM >= 10) sb.append(" · ").append(UnitFormat.distance(it.offsetM, units)).append(" off the route")
        val gap = UnitFormat.distance(gapToNext(items, index, lengthM), units)
        sb.append(if (index == items.size - 1) " · end $gap" else " · next $gap")
        val unmapped = unreadToNext(items, index, lengthM, unread)
        if (unmapped >= UNREAD_M) sb.append(", ").append(UnitFormat.distance(unmapped, units)).append(" unmapped")
        return sb.toString()
    }

    /** Navigating: an item this far behind still counts as next (the walker is at it), metres. */
    const val PASS_M = 30.0

    /** Navigating: the index of the next item the card names at [progressM] (not a gully, usually dry), -1 when none is left. */
    fun nextOnCard(items: List<WaterItem>, progressM: Double): Int =
        items.indexOfFirst { it.alongM >= progressM - PASS_M && !(it.kind == WaterKind.STREAM && it.waterClass == WaterClass.USUALLY_DRY) }

    /**
     * The navigation card's line: "Water in 1.2 km: stream, likely flowing". T192: the label in lower case after the
     * colon, as the route card's line ("the next is likely flowing") and the spoken line ("water: stream, ...") have it.
     */
    fun navLine(item: WaterItem, aheadM: Double, units: ContourUnits): String {
        val what = item.label.replaceFirstChar { it.lowercase() }
        return if (aheadM < PASS_M) "Water here: $what" else "Water in ${UnitFormat.distance(aheadM, units)}: $what"
    }

    /** How far ahead the spoken line is said, by travel mode, metres. */
    fun leadM(mode: TravelMode): Double = when (mode) {
        TravelMode.BIKE -> 1_000.0
        TravelMode.DRIVE -> 2_000.0
        else -> 400.0
    }

    /**
     * Navigating: the item to say now, or -1: the next source with a stretch of more than [WaterGaps.LONG_M] after it,
     * within [leadM] ahead of [progressM] (or up to [PASS_M] behind) and not said before ([said]); only the next such
     * source is ever considered, so a passed one is never said late.
     */
    fun dueSpoken(items: List<WaterItem>, lengthM: Double, progressM: Double, leadM: Double, said: Set<Int>): Int {
        val k = items.indices.firstOrNull { i -> items[i].isSource && items[i].alongM >= progressM - PASS_M && WaterGaps.after(items, i, lengthM) > WaterGaps.LONG_M } ?: return -1
        if (k in said || items[k].alongM - progressM > leadM) return -1
        return k
    }

    /**
     * The spoken line: "In 400 m, water: stream, likely flowing. Then none for 6.2 km." (or "Then none to the end,
     * 6.2 km."); at the water itself "Water here: ...". T567: with a part of the stretch on no detailed map ([unknown]) "Then none
     * known for 6.2 km.".
     */
    fun spoken(item: WaterItem, aheadM: Double, gapM: Double, toEnd: Boolean, units: ContourUnits, unknown: Boolean = false): String {
        val what = item.label.replaceFirstChar { it.lowercase() }
        val head = if (aheadM < PASS_M) "Water here: $what." else "In ${UnitFormat.distance(aheadM, units)}, water: $what."
        val gap = UnitFormat.distance(gapM, units)
        val none = if (unknown) "Then none known" else "Then none"
        return "$head $none " + if (toEnd) "to the end, $gap." else "for $gap."
    }
}
