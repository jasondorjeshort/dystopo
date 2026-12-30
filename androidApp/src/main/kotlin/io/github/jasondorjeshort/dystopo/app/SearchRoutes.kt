package io.github.jasondorjeshort.dystopo.app

import io.github.jasondorjeshort.dystopo.app.search.MapCoverage
import io.github.jasondorjeshort.dystopo.app.search.PlaceSearch
import io.github.jasondorjeshort.dystopo.app.search.SearchMarker
import io.github.jasondorjeshort.dystopo.app.search.SearchUi
import io.github.jasondorjeshort.dystopo.search.PlaceKind

/**
 * Debug routes for place search (T39; registered with one line in [Routes]):
 * - `GET /search?q=&lat=&lon=[&limit=][&kind=peak,hut]`: hits from everything the phone holds, ranked around lat/lon (default: the
 *   camera centre). Each hit's `pack` names the smallest area kept as tiles there, else the offline map there, and `source` says which it
 *   is: `map`, `area` or `cache` (the map viewed earlier, listed after every other). 503 while there is no index yet and one is
 *   coming; `cutShort`: the time ([PlaceSearch.QUERY_MS]) did not do for every index that may hold the name. T255:
 *   `reason`, why the hits are what they are at lat/lon: `found` and `no-match` where an offline map with a vector archive or an
 *   area kept as tiles covers it, `tiles-only` where only map tiles draw there (viewed earlier, cut from a wider zoom, terrain only;
 *   hits from elsewhere still listed), `no-map` where nothing on the phone does, `indexing` while that area's first index is built;
 *   `coverage` (`vector`, `tiles-only`, `no-map`), `routeCoverage` (what a route there reads), `searchFrom` `map`, `area` or null,
 *   and `sentence`, the search box's line for it (null when the hits speak for themselves).
 * - `GET /search/status`: only reads (as `GET /packs` `search` does); nothing is loaded or built until a use (`GET /search`, `POST
 *   /search/select`, `POST /search/build`, or the search box open or holding text, `ui.wanted`), and is `idle` until then. T580:
 *   `index.shards`: the shards what is held is cut into (`planned`, `current`, `files`, `bytes`, `entries`, `split`, `fewerZooms`,
 *   `list` with each one's `content`), the work (`phase`, `building`, `runs`, `lookMs`, `rebuilt` the shards built since the start,
 *   `compared` those whose tiles were only read and found the same, `recent` builds with their time, heap and `guard`), and the memory
 *   (`summaryBytes`, `inMemory` `indexes`, `bytes`, `limitBytes`, `reads`); `blocksCounted`: blocks whose tiles' sizes had to be asked. `index.old`: index files from before the shards that still
 *   answer. `index.packs` and `index.areas`: how each map and area stands, over the shards on its ground (one may count for several):
 *   `status` (`queued`, `loading`, `waiting` for the heap guard, `building`, `ready`, `refused`, `error`), `progress`, `entries`,
 *   `answers`, `shards`, `shardsCurrent`; an area also `areaId`, `zooms`, `deepestZoom`, `lessDetail` (no z14: fewer places),
 *   `tilesPlanned`, `tilesPresent`, `tilesMissing` (its own; a download skips a tile an open map has), `fewerZooms`.
 *   `index.cache` (T439): the index of the map viewed earlier: `status`, `tilesPresent`, `presentByZoom`, `skippedForAreas`,
 *   `fingerprint`, `indexFingerprint`, `stale`, `checks`, build figures. T255: `ui.coverage`, the camera centre's as the box last read it
 *   while wanted, and `ui.offerOfflineMaps`, the box shows the Offline maps link under its line.
 * - `POST /search/build`: builds every index anew. `POST /search/recheck`: what is held is looked at again now, not after a minute.
 *   `POST /search/guard?maxBytes=N|off` fixes the heap guard's limit for the index builds (no wait; `off` reads the heap again), so a
 *   refusal and a build at fewer zooms can be tried on an emulator.
 * - T580: `POST /search/fixture/old-index?pack=<name>|area=<id>`: the phone as v0.1.60 left it: that index file beside the map or
 *   area, and no shard. `POST /search/fixture/full?on=1|0`: no shard's index can be saved, as with a full storage.
 *   `POST /search/fixture/no-room?on=1|0`: the heap has room for no index, so every query reads the files through.
 *   `POST /search/fixture/damage?shard=<shard>`: that shard's file is damaged. `GET /search/bench?shards=1000`: the time and memory of a query over that many made-up shards.
 * - `POST /search/ui?q=`: type [q] into the search box (opens the result list), as a user would; it answers when the box has been,
 *   with `&wait=0` at once (T580). T149: `?focus=1|0`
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
 * - T439 (ADR 0077): `POST /search/fixture/viewed?pack=&bbox=minLon,minLat,maxLon,maxLat[&zooms=]`: the pack's vector tiles of the
 *   box put in the cache as the map keeps what it showed (nothing fetched); `DELETE /search/fixture/viewed` removes them, as an
 *   eviction.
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
                val found = PlaceSearch.find(q, lat, lon, limit, kinds)
                    ?: return Response.json(mapOf("error" to "search index not ready", "index" to PlaceSearch.json(app)), 503)
                val hits = found.hits
                val queryMs = (System.nanoTime() - t0) / 10_000 / 100.0
                val holdings = runCatching { io.github.jasondorjeshort.dystopo.app.areas.Areas.holdings() }.getOrNull() // T475: read once for every hit
                val sources = PlaceSearch.states.associate { it.pack to it.source } // T439
                // T255: why, at the centre (the view's source read now, at the camera's zoom).
                val zoom = runCatching { app.map.onMain { app.map.map?.cameraPosition?.zoom } }.getOrNull() ?: 12.0
                val route = if (lat != null && lon != null) PlaceSearch.coverage(app, lat, lon, zoom) else null
                // T377: search's own coverage: an area kept as tiles covering the centre is searchable; T432: and routable.
                val area = if (lat != null && lon != null) PlaceSearch.areaAt(app, lat, lon) else null
                val cov = route?.let { MapCoverage.forSearch(it, area != null) }
                val indexing = area != null && route != MapCoverage.VECTOR && !area.answers
                Response.json(linkedMapOf(
                    "query" to q, "center" to listOf(lat, lon), "queryMs" to queryMs, "cutShort" to found.cutShort,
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
            "POST" to "/search/fixture/old-index" -> Response.json(io.github.jasondorjeshort.dystopo.app.search.SearchFixtures.oldIndex(app, r.query["pack"], r.query["area"])) // T580
            "POST" to "/search/fixture/full" -> { // T580
                PlaceSearch.noSpace = r.query["on"] == "1"
                Response.json(mapOf("noSpace" to PlaceSearch.noSpace))
            }
            "POST" to "/search/fixture/no-room" -> { // T580
                PlaceSearch.noRoom = r.query["on"] == "1"
                Response.json(mapOf("noRoom" to PlaceSearch.noRoom))
            }
            "POST" to "/search/fixture/damage" -> Response.json(io.github.jasondorjeshort.dystopo.app.search.SearchFixtures.damage(r.query["shard"] ?: return bad("shard required"))) // T580
            "GET" to "/search/bench" -> Response.json(io.github.jasondorjeshort.dystopo.app.search.SearchFixtures.bench(r.query["shards"]?.toIntOrNull()?.coerceIn(1, 5000) ?: 1000)) // T580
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
                if (r.query["wait"] != "0") PlaceSearch.settle(5_000) // T580: the box is answered off the UI's thread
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
        val name = q["pack"] ?: throw IllegalArgumentException("pack=<name> (its files in fixture/packs of the app's external folder)")
        val vector = io.github.jasondorjeshort.dystopo.app.packs.PackManager.get(app).fixtureFiles(name)?.vector ?: throw NoSuchElementException("no pack '$name' with a vector archive")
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
