package io.github.jasondorjeshort.dystopo.app.settings

import io.github.jasondorjeshort.dystopo.app.DystopoApp
import io.github.jasondorjeshort.dystopo.app.areas.AreaDownload
import io.github.jasondorjeshort.dystopo.app.areas.Areas
import io.github.jasondorjeshort.dystopo.app.areas.OfflineMapList
import io.github.jasondorjeshort.dystopo.app.cachebudget.CacheBudget
import io.github.jasondorjeshort.dystopo.app.packs.PackManager
import io.github.jasondorjeshort.dystopo.app.routing.AreaRouting
import io.github.jasondorjeshort.dystopo.app.search.AreaTiles
import io.github.jasondorjeshort.dystopo.app.search.PlaceSearch

/**
 * T478 (the idea of 2026-12-10, ADR 0031: the strings listed for the owner): what the app's background work is doing, said in a
 * release build, before and after the work's own notification (T473). Three readers of the same figures: each held area's row in
 * Offline maps ([routesLine], "Routes: ready", "Routes: building 40 %", "Routes: not built", "Routes: cancelled", in place of
 * T473's build line), the "Background work" list under Settings › Data and storage › Offline maps ([lines]: Routes, Search index,
 * Downloads, Tile cache upkeep, one line each), and the diagnostics dump's `work` section and `GET /diagnostics`
 * `backgroundWork` ([dumpLines], [json]). Pure: [BackgroundWorkState] reads the state the app already keeps (no new polling).
 */
object BackgroundWork {
    const val TITLE = "Background work"

    // ---- Routes ----

    /** A route network's state as the row and the list read it. */
    const val READY = "ready"
    const val BUILDING = "building"
    const val PAUSED = "paused"
    const val NOT_BUILT = "not built"
    const val CANCELLED = "cancelled"

    /** One held area's route network: [state] one of [READY], [BUILDING], [PAUSED], [NOT_BUILT], [CANCELLED]; [done] of [total] pieces. */
    data class AreaRoutes(val id: String, val name: String, val state: String, val done: Int = 0, val total: Int = 0)

    /** Whole percent of [done] of [total], rounded down so 100 % means done; 0 while the pieces are not counted. Pure. */
    fun percent(done: Int, total: Int): Int = if (total <= 0) 0 else (done.toLong() * 100 / total).toInt().coerceIn(0, 100)

    /** The row's line: "Routes: ready", "Routes: building 40 %", "... , paused until Dystopo is open", "Routes: not built", "Routes: cancelled". */
    fun routesLine(state: String, done: Int = 0, total: Int = 0): String = "Routes: " + routesWords(state, done, total)

    private fun routesWords(state: String, done: Int, total: Int): String = when (state) {
        READY -> "ready"
        BUILDING -> "building ${percent(done, total)} %"
        PAUSED -> "building ${percent(done, total)} %, paused until Dystopo is open"
        CANCELLED -> "cancelled"
        else -> "not built"
    }

    /**
     * The list's Routes line over every held area: a build under way first ("Routes: building 40 % for Rainier"); one area by
     * name ("Routes: ready for Rainier"); more by count, ready first ("Routes: ready for 2 areas, not built for 1"). Pure.
     */
    fun routesSummary(areas: List<AreaRoutes>): String {
        if (areas.isEmpty()) return "Routes: no offline maps"
        areas.firstOrNull { it.state == BUILDING || it.state == PAUSED }?.let { b ->
            val more = areas.size - 1
            val w = if (b.state == PAUSED) "building ${percent(b.done, b.total)} % for ${b.name}, paused until Dystopo is open" else "building ${percent(b.done, b.total)} % for ${b.name}"
            return "Routes: $w" + if (more > 0) " (${plural(more, "more area")})" else ""
        }
        if (areas.size == 1) return "Routes: ${routesWords(areas[0].state, 0, 0)} for ${areas[0].name}"
        val groups = listOf(READY, NOT_BUILT, CANCELLED).mapNotNull { s -> areas.count { it.state == s }.takeIf { it > 0 }?.let { s to it } }
        return "Routes: " + groups.mapIndexed { i, (s, n) -> "$s for " + if (i == 0) plural(n, "area") else n.toString() }.joinToString(", ")
    }

    // ---- Search index ----

    /** One map's place-search index ([PlaceSearch.State]): its status and [done] of [total] tiles. */
    data class SearchIndex(val status: String, val done: Int = 0, val total: Int = 0)

    /** The list's Search index line from every map's index state. Pure. */
    fun searchLine(maps: List<SearchIndex>): String = "Search index: " + when {
        maps.isEmpty() -> "no maps to search"
        maps.any { it.status == "building" } -> maps.first { it.status == "building" }.let { if (it.total > 0) "building ${percent(it.done, it.total)} %" else "building" }
        maps.any { it.status == "waiting" } -> "waiting for memory"
        maps.any { it.status == "queued" || it.status == "loading" } -> "loading"
        maps.all { it.status == "ready" } -> "ready"
        maps.any { it.status == "ready" } -> "ready for ${maps.count { it.status == "ready" }} of ${plural(maps.size, "map")}"
        maps.any { it.status == "idle" } -> "built at the first search"
        maps.any { it.status == "refused" } -> "not built (not enough memory)"
        else -> "failed"
    }

    // ---- Downloads ----

    /** The downloads now: an area's ([area] its name, [areaPercent] whole), the areas waiting, the map packs running and waiting. */
    data class Downloads(val area: String? = null, val areaPercent: Int? = null, val areasWaiting: Int = 0, val packsRunning: Int = 0, val packsWaiting: Int = 0)

    /** "Downloads: none", "Downloads: Rainier 40 %, 2 waiting", "Downloads: 1 map downloading". Pure. */
    fun downloadsLine(d: Downloads): String {
        val parts = ArrayList<String>()
        d.area?.let { parts += if (d.areaPercent != null) "$it ${d.areaPercent} %" else "$it starting" }
        if (d.packsRunning > 0) parts += plural(d.packsRunning, "map") + " downloading"
        val waiting = d.areasWaiting + d.packsWaiting
        if (waiting > 0) parts += "$waiting waiting"
        return "Downloads: " + parts.joinToString(", ").ifEmpty { "none" }
    }

    // ---- Tile cache upkeep ----

    /**
     * The cache budget ([CacheBudget]): [loaded] its check started, [indexing] the caches still counted, [budgetMb] the total, the last
     * run's time ([lastAt], epoch ms), [steps] (0: nothing trimmed), [usedAfterBytes] and [fits]; [now] for the age.
     */
    data class Cache(
        val loaded: Boolean, val indexing: Boolean, val budgetMb: Long, val lastAt: Long? = null, val steps: Int = 0,
        val usedAfterBytes: Long? = null, val fits: Boolean = true, val runs: Long = 0, val now: Long = 0,
    )

    /** "Tile cache upkeep: last trimmed 5 min ago, to 120 MB of 500 MB", or why there is no run yet. Pure. */
    fun cacheLine(c: Cache): String = "Tile cache upkeep: " + when {
        !c.loaded -> "starts with the map"
        c.indexing -> "waiting while the map tiles are counted"
        c.lastAt == null -> "no check yet (${c.budgetMb} MB budget)"
        c.steps == 0 -> "within the ${c.budgetMb} MB budget"
        else -> "last trimmed ${ago(c.now - c.lastAt)}, to ${(c.usedAfterBytes ?: 0) shr 20} MB of ${c.budgetMb} MB" +
            if (!c.fits) "; the rest is on screen or kept" else ""
    }

    /** "just now", "5 min ago", "3 h ago", "2 days ago". Pure. */
    fun ago(ms: Long): String {
        val min = ms.coerceAtLeast(0) / 60_000
        return when {
            min < 1 -> "just now"
            min < 60 -> "$min min ago"
            min < 48 * 60 -> "${min / 60} h ago"
            else -> "${min / (24 * 60)} days ago"
        }
    }

    // ---- The whole ----

    /** Everything the list, the dump and `GET /diagnostics` read, at one time. */
    data class Snapshot(val routes: List<AreaRoutes>, val search: List<SearchIndex>, val downloads: Downloads, val cache: Cache, val summits: String? = null)

    /** The list's lines, in order: Routes, Search index, Downloads, Tile cache upkeep, then T506's Summits line when given. Pure. */
    fun lines(s: Snapshot): List<String> = listOf(routesSummary(s.routes), searchLine(s.search), downloadsLine(s.downloads), cacheLine(s.cache)) + listOfNotNull(s.summits)

    /**
     * The dump's `work` section: the list's lines (`line ...`; the dump's scrub turns area names into `<area>`), then one figures
     * line per area by its place in the list (no name) and one each for search, downloads and the cache; whole numbers and words. Pure.
     */
    fun dumpLines(s: Snapshot): List<String> {
        val out = ArrayList<String>()
        for (l in lines(s)) out += "line $l"
        s.routes.forEachIndexed { i, a -> out += "routes area=${i + 1} state=${word(a.state)} percent=${percent(a.done, a.total)} done=${a.done} of=${a.total}" }
        val b = s.search.firstOrNull { it.status == "building" }
        out += "search maps=${s.search.size} ready=${s.search.count { it.status == "ready" }} building=${s.search.count { it.status == "building" }}" +
            " percent=${b?.let { percent(it.done, it.total) } ?: "-"}"
        val d = s.downloads
        out += "downloads area=${if (d.area != null) "running" else "-"} percent=${d.areaPercent ?: "-"} areasWaiting=${d.areasWaiting} maps=${d.packsRunning} mapsWaiting=${d.packsWaiting}"
        val c = s.cache
        out += "cache loaded=${if (c.loaded) 1 else 0} indexing=${if (c.indexing) 1 else 0} budgetMb=${c.budgetMb} runs=${c.runs}" +
            " lastAgoS=${c.lastAt?.let { ((c.now - it) / 1000).coerceAtLeast(0) } ?: "-"} steps=${c.steps} usedMb=${c.usedAfterBytes?.let { it shr 20 } ?: "-"} fits=${if (c.fits) 1 else 0}"
        return out
    }

    /** `GET /diagnostics` `backgroundWork`: the lines and the figures behind them. Pure. */
    fun json(s: Snapshot): Map<String, Any?> = linkedMapOf(
        "lines" to lines(s),
        "routes" to s.routes.map { a ->
            linkedMapOf("area" to a.id, "name" to a.name, "state" to word(a.state), "percent" to percent(a.done, a.total), "done" to a.done, "of" to a.total, "line" to routesLine(a.state, a.done, a.total))
        },
        "search" to linkedMapOf("maps" to s.search.size, "states" to s.search.map { it.status }, "line" to searchLine(s.search)),
        "downloads" to linkedMapOf(
            "area" to s.downloads.area, "areaPercent" to s.downloads.areaPercent, "areasWaiting" to s.downloads.areasWaiting,
            "mapsRunning" to s.downloads.packsRunning, "mapsWaiting" to s.downloads.packsWaiting, "line" to downloadsLine(s.downloads),
        ),
        "cache" to linkedMapOf(
            "loaded" to s.cache.loaded, "indexing" to s.cache.indexing, "budgetMb" to s.cache.budgetMb, "lastAt" to s.cache.lastAt, "steps" to s.cache.steps,
            "usedAfterBytes" to s.cache.usedAfterBytes, "fits" to s.cache.fits, "runs" to s.cache.runs, "line" to cacheLine(s.cache),
        ),
    )

    /** A state as one word for the dump and the JSON (`not-built`). */
    fun word(state: String): String = state.replace(' ', '-')

    private fun plural(n: Int, noun: String): String = if (n == 1) "1 $noun" else "$n ${noun}s"
}

/** T478: reads [BackgroundWork]'s figures from the state the app keeps (a few file reads: run off the main thread). */
object BackgroundWorkState {
    /** The Settings list's last lines, shown at once when the page opens again (empty before the first read). */
    @Volatile var lastLines: List<String> = emptyList()

    /**
     * Each finished area's route network ([AreaTiles.areas], the areas a route plans on): a build under way or paused this process; a
     * cancel (this process, or its mark at the area's content); ready (built this process, or its file with a `built` mark at the
     * area's stamp, or with no mark, a graph from before marks); not built otherwise (missing, stale, refused or failed).
     */
    fun routes(app: DystopoApp, records: List<Areas.Record> = AreaTiles.areas().filter(AreaTiles::keptAsTiles)): List<BackgroundWork.AreaRoutes> = records.map { r -> routesOf(app, r) }

    fun routesOf(app: DystopoApp, r: Areas.Record): BackgroundWork.AreaRoutes {
        val s = AreaRouting.stateOf(r)
        val mark = AreaRouting.readMark(app, r.id)
        val state = when {
            s != null && s.busy && s.status != "loading" -> if (s.status == "paused") BackgroundWork.PAUSED else BackgroundWork.BUILDING
            s?.status == "cancelled" -> BackgroundWork.CANCELLED
            s?.status == "ready" -> BackgroundWork.READY
            mark?.word == AreaRouting.BuildMark.CANCELLED && mark.holds(r) -> BackgroundWork.CANCELLED
            s?.status == "refused" || s?.status == "error" -> BackgroundWork.NOT_BUILT
            mark?.word == AreaRouting.BuildMark.REFUSED && mark.holds(r) -> BackgroundWork.NOT_BUILT
            AreaRouting.current(app, r) -> BackgroundWork.READY // T578a
            r.id in AreaRouting.marks.looking -> BackgroundWork.READY // T617: built, and only its area was counted anew, as far as is known
            else -> BackgroundWork.NOT_BUILT
        }
        val busy = state == BackgroundWork.BUILDING || state == BackgroundWork.PAUSED
        return BackgroundWork.AreaRoutes(r.id, r.name, state, if (busy) s?.done ?: 0 else 0, if (busy) s?.total ?: 0 else 0)
    }

    /** The rows' route lines ([OfflineMapList.Inputs.routeBuilds]) of [records] that plan routes, by record id. */
    fun rowRoutes(app: DystopoApp, records: List<Areas.Record>): Map<String, OfflineMapList.RouteBuild> {
        val routable = AreaTiles.areas().filter(AreaTiles::keptAsTiles).map { it.id }.toSet() // T573b: nothing is built for an unfinished one by itself
        return records.filter { it.id in routable }.associate { r ->
            val a = routesOf(app, r)
            r.id to OfflineMapList.RouteBuild(rowWord(a.state), a.done, a.total)
        }
    }

    /** The row's build word ([OfflineMapList.RouteBuild.state]: `running` and `paused` read Building, `cancelled` offers Build routes). */
    private fun rowWord(state: String): String = when (state) {
        BackgroundWork.BUILDING -> "running"
        else -> state
    }

    fun read(app: DystopoApp = DystopoApp.instance): BackgroundWork.Snapshot {
        val routes = runCatching { routes(app) }.getOrDefault(emptyList())
        val search = runCatching { PlaceSearch.peek(app).map { BackgroundWork.SearchIndex(it.status, it.done, it.total) } }.getOrDefault(emptyList())
        val job = AreaDownload.job?.takeIf { it.running }
        val packs = runCatching { PackManager.get(app).downloads.snapshot() }.getOrDefault(emptyList()).filter { it["graphOnly"] != true }
        val downloads = BackgroundWork.Downloads(
            area = job?.name, areaPercent = job?.let { (it.json()["percent"] as? Number)?.toInt() }, areasWaiting = AreaDownload.queued.size,
            packsRunning = packs.count { it["state"] == "running" }, packsWaiting = packs.count { it["state"] == "queued" },
        )
        val last = CacheBudget.lastRun
        val cache = BackgroundWork.Cache(
            loaded = CacheBudget.engine != null, indexing = CacheBudget.indexing(), budgetMb = io.github.jasondorjeshort.dystopo.app.AppSettings.cacheBudgetMb,
            lastAt = last?.at, steps = last?.steps ?: 0, usedAfterBytes = last?.usedAfter, fits = last?.fits ?: true, runs = CacheBudget.runs.get(),
            now = System.currentTimeMillis(),
        )
        val summits = runCatching { io.github.jasondorjeshort.dystopo.app.beenthere.BeenThereStore.workLine() }.getOrNull() // T506: the summit index
        return BackgroundWork.Snapshot(routes, search, downloads, cache, summits)
    }
}
