package io.github.jasondorjeshort.dystopo.app

import io.github.jasondorjeshort.dystopo.app.search.MapCoverage
import io.github.jasondorjeshort.dystopo.app.search.PlaceSearch
import io.github.jasondorjeshort.dystopo.app.search.SearchMarker
import io.github.jasondorjeshort.dystopo.app.search.SearchUi
import io.github.jasondorjeshort.dystopo.search.PlaceKind

/**
 * Debug routes for place search (T39; registered with one line in [Routes]):
 * - `GET /search?q=&lat=&lon=[&limit=][&kind=peak,hut]`: hits from every pack's index (T41; each hit names its `pack`), ranked
 *   around lat/lon (default: the camera centre). 503 while the index is still loading or building. T255: `reason`, why the
 *   hits are what they are at lat/lon: `found` and `no-match` where an offline map with a vector archive covers it,
 *   `tiles-only` where only map tiles draw there (viewed earlier, a map-only download, cut from a wider zoom, a terrain-only
 *   map: no index there; hits of other maps still listed), `no-map` where nothing on the phone does; `coverage` (`vector`,
 *   `tiles-only`, `no-map`) and `sentence`, the search box's line for it (null when the hits speak for themselves).
 * - `GET /search/status`: index state per pack on the map (status, build progress, timings, entries). T149: it only reads
 *   (as `GET /packs` `search` does): a pack whose index nobody asked for yet is `idle`, and nothing is loaded or built
 *   until a use (`GET /search`, `POST /search/select`, `POST /search/build`, or the search box open or holding text,
 *   `ui.wanted`); per pack `guard` (the heap guard's admission of the build), `heapStartBytes`, `peakHeapBytes`; states
 *   `waiting` (for the guard) and `refused`. T255: `ui.coverage`, the camera centre's as the box last read it while wanted
 *   (`vector`, `tiles-only`, `no-map`, null), and `ui.offerOfflineMaps`, the box shows the Offline maps link under its line.
 *   T377: the hits come from the areas kept as tiles too (a downloaded area with no pack: each hit's `pack` is then the
 *   area's name), and `coverage` is search's own: `vector` also where such an area covers lat/lon, while `routeCoverage` is
 *   what a route there reads (T432: `vector` inside such an area too, which routes on its tiles); `searchFrom` `map`, `area` or
 *   null says which; `reason` `indexing` (and the box's line as `sentence`) while that area's first index is being built.
 *   `GET /search/status` `index.areas`: one entry per area kept as tiles, as a pack's (`status`, `progress`, `buildMs`,
 *   `loadMs`, `entries`, `bytes` of the index file, `guard`, `peakHeapBytes`, `rebuildReason`) with `kind` `area`, `areaId`,
 *   `versions`, `zooms` scanned and `deepestZoom` (13 for an area at Less detail, `lessDetail` true: it has no z14 and
 *   finds fewer places), `tilesPlanned`, `tilesPresent` and `tilesMissing` at those zooms (`plannedByZoom`, `missingByZoom`;
 *   a download skips a tile an open map answers), `scanMs`, `fingerprint`, `checks` and `checkedAgoMs` (a use counts the
 *   tiles again after a minute; a change rebuilds the index); `index.orphansSwept`, index files deleted because their area
 *   was gone. An area's index is built on use only, its file beside the area's manifest (`files/areas/<id>-search.idx`).
 * - `POST /search/build`: rebuild every pack index (progress in `/search/status` and `/packs`); T377: and every area's.
 *   T405: an area's index is weighed by the stored bytes of its tiles (`tilesBytes`); one too large for the heap is built at
 *   fewer zooms (`indexedZooms`, `fewerZooms` true; the box says so), and an index made from other tiles (`stale` true) stays
 *   searchable until a rebuild is admitted. `POST /search/guard?maxBytes=N|off` fixes the guard's limit for the index builds
 *   (no wait; `off` reads the heap again), so a refusal and the fewer-zoom build can be tried on an emulator.
 * - `POST /search/ui?q=`: type [q] into the search box (opens the result list), as a user would. T149: `?focus=1|0`
 *   gives the text field the focus or takes it away, as a tap in the box or Back does (`ui.focused`).
 * - `POST /search/select?q=[&i=0]`: choose result i for q, as a tap does: camera move and marker.
 * - `POST /search/clear`: clear the box, the results and the marker.
 * - T414: `ui.offer` in `GET /search/status`: what shows under the box for the chosen result: `around` ("Download around
 *   <name>", the result in or near the view), `far` (its name, "<distance> away", Show and Clear) or null; `ui.offerText`
 *   its words. `POST /search/show`: the far row's Show (the camera back to the result).
 * - T475: `ui.offer` is `held` ("Already on this phone" in the offer's place) when the phone holds every cell the circle the
 *   offer would open covers, at the detail it would fetch (`packs/HeldAround.kt`; asked once as the result is chosen);
 *   `ui.aroundHeld` (true, false, null with no result chosen) and `ui.around` (`held`, `detail`, `zoom`, `cells`, `heldCells`).
 *   `GET /search` gives each hit's `aroundHeld`, asked now of the same rule.
 * - T439 (ADR 0077): search also reads the map viewed earlier (the tile cache's vector tiles, `search/CacheTiles.kt`): each hit
 *   of `GET /search` has `source` (`map`, `area`, `cache`; a cache hit's `pack` is "map viewed earlier"), and `coverage` is
 *   unchanged by a cache hit. `GET /search/status` `index.members` (the resolver's `SEARCH` members) and `index.cache` (the
 *   cache's index: `status`, `tilesPresent`, `presentByZoom`, `skippedForAreas`, `fingerprint`, `indexFingerprint`, `stale`,
 *   `checks`, build figures). `POST /search/recheck`: the areas' and the cache's tiles counted again now. `POST
 *   /search/fixture/viewed?pack=&bbox=minLon,minLat,maxLon,maxLat[&zooms=]`: the pack's vector tiles of the box put in the cache
 *   as the map keeps what it showed (nothing fetched); `DELETE /search/fixture/viewed` removes them, as an eviction.
 */
object SearchRoutes {
    fun handle(app: DystopoApp, r: Request): Response? {
        if (r.path != "/search" && !r.path.startsWith("/search/")) return null
        return when (r.method to r.path) {
            "GET" to "/search" -> {
                val q = r.query["q"] ?: return bad("q required")
                val kinds = r.query["kind"]?.split(',')?.map { PlaceKind.ofLabel(it.trim()) ?: return bad("unknown kind '$it'") }?.toSet()
                val limit = r.query["limit"]?.toIntOrNull()?.coerceIn(1, 200) ?: 20
                val (lat, lon) = center(app, r) ?: return bad("lat and lon must be numbers")
                val t0 = System.nanoTime()
                val hits = PlaceSearch.search(q, lat, lon, limit, kinds)
                    ?: return Response.json(mapOf("error" to "search index not ready", "index" to PlaceSearch.json(app)), 503)
                val queryMs = (System.nanoTime() - t0) / 10_000 / 100.0
                val holdings = runCatching { io.github.jasondorjeshort.dystopo.app.areas.Areas.holdings() }.getOrNull() // T475: read once for every hit
                val sources = PlaceSearch.states.associate { it.pack to it.source } // T439
                // T255: why, at the centre (the view's source read now, at the camera's zoom).
                val zoom = runCatching { app.map.onMain { app.map.map?.cameraPosition?.zoom } }.getOrNull() ?: 12.0
                val route = if (lat != null && lon != null) PlaceSearch.coverage(app, lat, lon, zoom) else null
                // T377: search's own coverage: an area kept as tiles covering the centre is searchable; T432: and routable.
                val area = if (lat != null && lon != null) PlaceSearch.areaAt(app, lat, lon) else null
                val cov = route?.let { MapCoverage.forSearch(it, area != null) }
                val indexing = area != null && route != MapCoverage.VECTOR && area.index == null
                Response.json(linkedMapOf(
                    "query" to q, "center" to listOf(lat, lon), "queryMs" to queryMs,
                    "count" to hits.size, "hits" to hits.map { h -> h.json() + ("source" to sources[h.pack]) + ("aroundHeld" to aroundHeld(h, holdings)) }, // T439: map, area or cache; T475
                    "reason" to cov?.let { MapCoverage.searchReason(it, hits.size, indexing) }, "coverage" to cov?.code,
                    "routeCoverage" to (if (lat != null && lon != null) PlaceSearch.routeCoverage(app, lat, lon, zoom).code else null), "searchFrom" to when { route == MapCoverage.VECTOR -> "map"; area != null -> "area"; else -> null },
                    "area" to area?.let { mapOf("name" to it.pack, "id" to it.area?.id, "status" to it.status) },
                    "sentence" to cov?.let { if (indexing && hits.isEmpty()) io.github.jasondorjeshort.dystopo.app.search.areaIndexingLine(area!!.pack, area.done, area.total) else MapCoverage.searchSentence(it, hits.size) },
                ))
            }
            "GET" to "/search/status" -> Response.json(status(app))
            "POST" to "/search/guard" -> { // T405
                val v = r.query["maxBytes"] ?: return bad("maxBytes=N or off")
                PlaceSearch.guardMaxBytes = if (v == "off") null else v.toLongOrNull()?.takeIf { it >= 0 } ?: return bad("maxBytes must be a number of bytes or off")
                Response.json(mapOf("maxBytes" to PlaceSearch.guardMaxBytes))
            }
            "POST" to "/search/recheck" -> { // T439: the areas' and the cache's tiles counted again at this use
                PlaceSearch.recheckSoon()
                PlaceSearch.ensure(app)
                Response.json(mapOf("index" to PlaceSearch.json(app)))
            }
            "POST" to "/search/fixture/viewed" -> Response.json(seedViewed(app, r.query)) // T439
            "DELETE" to "/search/fixture/viewed" -> Response.json(evictViewed(app)) // T439
            "POST" to "/search/build" -> Response.json(PlaceSearch.ensure(app, rebuild = true).takeIf { it.isNotEmpty() }?.let { l -> mapOf("packs" to l.map { it.json() }) } ?: mapOf("error" to "no pack on the map has a vector archive, and no area is kept as tiles"))
            "POST" to "/search/ui" -> {
                val focus = r.query["focus"]
                app.map.onMain {
                    if (focus != null) SearchUi.focused = focus == "1" // T149: the box opened (or closed) without typing
                    if (focus == null || r.query.containsKey("q")) r.query["q"].orEmpty().let { q -> SearchUi.query = q; SearchUi.open = q.isNotBlank() }
                    SearchUi.refresh()
                }
                Response.json(status(app))
            }
            "POST" to "/search/select" -> {
                val q = r.query["q"] ?: return bad("q required")
                val i = r.query["i"]?.toIntOrNull() ?: 0
                val (lat, lon) = center(app, r) ?: return bad("lat and lon must be numbers")
                val hits = PlaceSearch.search(q, lat, lon, maxOf(i + 1, 8))
                    ?: return Response.json(mapOf("error" to "search index not ready", "index" to PlaceSearch.json(app)), 503)
                val hit = hits.getOrNull(i) ?: return Response.json(mapOf("error" to "no result $i for '$q'", "count" to hits.size), 404)
                app.map.onMain { SearchUi.query = q; SearchUi.refresh() }
                Response.json(SearchUi.select(hit))
            }
            "POST" to "/search/show" -> Response.json(linkedMapOf("camera" to SearchUi.showSelected())) // T414
            "POST" to "/search/clear" -> {
                app.map.onMain { SearchUi.clear() }
                Response.json(status(app))
            }
            else -> Response.notFound()
        }
    }

    private fun status(app: DystopoApp): Map<String, Any?> {
        val ui = app.map.onMain {
            linkedMapOf(
                "query" to SearchUi.query, "open" to SearchUi.open, "status" to SearchUi.status,
                "focused" to SearchUi.focused, "wanted" to SearchUi.wanted, // T149
                "coverage" to SearchUi.coverage?.code, // T255
                "offerOfflineMaps" to (SearchUi.coverage == MapCoverage.TILES_ONLY && SearchUi.status == io.github.jasondorjeshort.dystopo.app.search.SEARCH_TILES_ONLY),
                "hits" to SearchUi.hits.map { it.hit.entry.name }, "selected" to SearchUi.selected?.json(),
                "markerInstalled" to SearchMarker.installed(app.map.map?.style),
                "labelInstalled" to SearchMarker.labelInstalled(app.map.map?.style), // T41
            ).also { m -> // T414: the chosen result's offer, as the box shows it
                val e = SearchUi.selected?.takeIf { !SearchUi.open }?.hit?.entry
                val offer = SearchUi.offer // T475: the overlay's own decision
                m["offer"] = offer?.code
                m["offerText"] = e?.let {
                    if (offer == SearchUi.Offer.HELD) io.github.jasondorjeshort.dystopo.app.search.AROUND_HELD
                    else if (offer == SearchUi.Offer.AROUND) io.github.jasondorjeshort.dystopo.app.search.aroundLine(it.name)
                    else listOfNotNull(it.name, io.github.jasondorjeshort.dystopo.app.search.distanceFromView(SearchUi.viewBox, it.lat, it.lon)
                        ?.let { d -> io.github.jasondorjeshort.dystopo.app.search.awayLine(d, io.github.jasondorjeshort.dystopo.app.AppSettings.units) }).joinToString(" · ")
                }
                m["aroundHeld"] = SearchUi.selected?.let { SearchUi.around?.held } // T475
                m["around"] = SearchUi.selected?.let { SearchUi.around?.json() }
            }
        }
        return linkedMapOf("index" to PlaceSearch.json(app), "ui" to ui)
    }

    /** T475: whether the phone holds the circle "Download around" would open at [h] (null when the holdings could not be read). */
    private fun aroundHeld(h: io.github.jasondorjeshort.dystopo.search.PackHit, holdings: List<io.github.jasondorjeshort.dystopo.packs.HeldHere.Holding>?): Boolean? =
        holdings?.let { runCatching { io.github.jasondorjeshort.dystopo.app.search.aroundHeld(h.hit.entry.lat, h.hit.entry.lon, it).held }.getOrNull() }

    /** lat/lon from the query, else the camera centre; null when given but not numbers. */
    private fun center(app: DystopoApp, r: Request): Pair<Double?, Double?>? {
        val lat = r.query["lat"]
        val lon = r.query["lon"]
        if (lat != null || lon != null) {
            val a = lat?.toDoubleOrNull() ?: return null
            val b = lon?.toDoubleOrNull() ?: return null
            return a to b
        }
        val c = runCatching { app.map.onMain { app.map.map?.cameraPosition?.target } }.getOrNull()
        return c?.latitude to c?.longitude
    }

    private fun bad(message: String) = Response.json(mapOf("error" to message), 400)

    /** T439: the keys [seedViewed] put in the cache, for [evictViewed]. */
    @Volatile private var seeded: List<String> = emptyList()

    /**
     * T439, the fixture of "a tile browsed earlier": pack [q] `pack`'s vector tiles inside `bbox=minLon,minLat,maxLon,maxLat` at
     * `zooms` (default 10 to 14) copied into the tile cache under the online source's current `osm` keys, as the map keeps the
     * tiles it showed (no area is recorded, nothing is fetched). Replaces an earlier seeding's list.
     */
    private fun seedViewed(app: DystopoApp, q: Map<String, String>): Map<String, Any?> {
        val t0 = System.currentTimeMillis()
        val name = q["pack"] ?: throw IllegalArgumentException("pack=<name> (GET /areas/rows: pack:<name>)")
        val vector = io.github.jasondorjeshort.dystopo.app.packs.PackManager.get(app).find(name)?.files?.vector ?: throw NoSuchElementException("no pack '$name' with a vector archive")
        val b = q["bbox"]?.split(',')?.map { it.trim().toDouble() }?.takeIf { it.size == 4 } ?: throw IllegalArgumentException("bbox=minLon,minLat,maxLon,maxLat")
        val zooms = q["zooms"]?.split(',')?.map { it.trim().toInt() } ?: (10..14).toList()
        val service = io.github.jasondorjeshort.dystopo.app.online.OnlineService.get(app)
        val fetcher = service.fetcher ?: throw IllegalStateException("no online source in use (the map keeps tiles under its keys)")
        val ad = io.github.jasondorjeshort.dystopo.areas.AreaManifest.ROUTE_OSM
        val prefix = io.github.jasondorjeshort.dystopo.app.areas.Areas.keyPrefixes(ad, fetcher.server, held = false).first()
        val keys = ArrayList<String>()
        val copied = sortedMapOf<Int, Int>()
        var bytes = 0L
        FileRangeSource(vector).use { src ->
            val reader = io.github.jasondorjeshort.dystopo.pmtiles.PmtilesReader.open(src, mapOf(io.github.jasondorjeshort.dystopo.pmtiles.Compression.GZIP to gunzip))
            for (z in zooms) {
                val n = 1 shl z
                val x0 = kotlin.math.floor(io.github.jasondorjeshort.dystopo.geo.WebMercator.lonToX(b[0], z)).toInt().coerceIn(0, n - 1)
                val x1 = kotlin.math.floor(io.github.jasondorjeshort.dystopo.geo.WebMercator.lonToX(b[2], z)).toInt().coerceIn(0, n - 1)
                val y0 = kotlin.math.floor(io.github.jasondorjeshort.dystopo.geo.WebMercator.latToY(b[3], z)).toInt().coerceIn(0, n - 1)
                val y1 = kotlin.math.floor(io.github.jasondorjeshort.dystopo.geo.WebMercator.latToY(b[1], z)).toInt().coerceIn(0, n - 1)
                for (x in x0..x1) for (y in y0..y1) {
                    val tile = reader.tile(z, x, y) ?: continue
                    val key = "$prefix/$z/$x/$y.${io.github.jasondorjeshort.dystopo.app.search.AreaTiles.EXT}"
                    service.cache.put(key, tile)
                    keys += key
                    bytes += tile.size
                    copied[z] = (copied[z] ?: 0) + 1
                }
            }
        }
        seeded = keys
        return linkedMapOf("pack" to name, "prefix" to prefix, "copied" to copied.mapKeys { it.key.toString() }, "tiles" to keys.size, "bytes" to bytes, "ms" to System.currentTimeMillis() - t0)
    }

    /** T439: the tiles [seedViewed] put in the cache removed, as an eviction does. */
    private fun evictViewed(app: DystopoApp): Map<String, Any?> {
        val cache = io.github.jasondorjeshort.dystopo.app.online.OnlineService.get(app).cache
        val removed = seeded.count { cache.remove(it) }
        val n = seeded.size
        seeded = emptyList()
        return linkedMapOf("removed" to removed, "of" to n)
    }
}
