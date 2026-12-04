package io.github.jasondorjeshort.dystopo.app

import io.github.jasondorjeshort.dystopo.app.online.OnlineChip
import io.github.jasondorjeshort.dystopo.app.online.OnlineService
import io.github.jasondorjeshort.dystopo.app.online.OnlineUi
import io.github.jasondorjeshort.dystopo.app.online.OnlineView
import io.github.jasondorjeshort.dystopo.packs.PackBounds

/**
 * Debug routes for online mode (T38; registered with one line in [Routes]):
 * - `GET /online`: server, state (online / offline / unknown / none), the view and its source (pack,
 *   online, cached, none), fetcher counters (requests, cache hits, fetches, not found, errors, negative
 *   cache, backoff), the disk cache (entries, bytes, cap, evictions), contours made online, the download job.
 *   `direct`: the no-server path's record with `direct: true`, or `{direct: false, memory}` with a server (T135: the
 *   heap record, `memory`, either way). `stalledOsm` (T138, T144) and `stalledDem` (T155): tiles answered 404 after a
 *   failed fetch, fetched again and drawn by replacing their map source in place (`pending`, `recorded`, `retried`,
 *   `recovered`, `woken`, `settleMs`, `refreshes`, `lastSourceRefresh`; DEM also `canaries`, `sourcesAnswered`,
 *   `haloVariantsDropped`). `stationPressure` (T173): the live readout's weather station requests (`fetches`,
 *   `failures`, `bytes`), made only while the readout uses the barometer (`GET /readout` › `seaLevelPressure`).
 * - T236 (ADR 0056 B3): `chip` in `GET /online`, the status chip as drawn: `text` ("Online · viewed earlier"), `word`, `source`,
 *   `dot` (green, grey, red), `row` and `column` (the proposal's two tables), `open` (the card is up), `hidden`, `detail` (the
 *   card's two sentences), `figure` (the cache's line: "Viewed earlier: 120 MB of 2 GB", or "Counting the map tiles" while the
 *   cache indexes), `link` (its one link's words or null), `rectPx` (the card's rectangle while open). `view` gains `kept`.
 *   `POST /online/chip?open=1|0` opens or closes the card as a tap on the chip does, answering `chip` (`409` while hidden).
 * - `POST /online/download[?bbox=w,s,e,n][&zooms=8-13][&name=][&profile=outdoors|openmaptiles]`: "Download this region" for the box
 *   (default: the visible map) through the server's `/build` and the pack downloader. `GET /online/download`:
 *   progress. `DELETE /online/download`: cancel.
 * - `POST /online/retry`: forget the backoff and recent failures; `POST /online/cache/clear[?pinned=1]`: empty the tile
 *   cache but the pinned offline areas' tiles (T106; with `pinned=1` those too), answering `deleted` and `pinnedKept`.
 *   T355: in direct mode it empties the source block cache too (`cache/sources/`' ranges, the decoded blocks, the open
 *   GeoTIFFs, the geoid memo; the public vector source's TileJSON stays), so the next read of a block fetches again:
 *   `sourceBlocks` (`filesDeleted`, `bytesDeleted`, `decodedBytesDropped`; null with a server).
 * - T355, `GET /online` › `direct.publicVector`: the public vector source's requests by its terms, `downloads` (an offline
 *   download's: `limit` 4 over every download, `inFlight`, `maxInFlight` the most seen at once since the app started,
 *   `waiting`, `requests`, `waitMs` for a permit) and `views` (the map's own, T341's fetch behind the overview, the stall
 *   recovery: their own `limit` 16, the same fields), never waiting behind the downloads; `retryAfter` (`holdLeftMs`,
 *   `holds` answers that set one, `waits` downloads that waited one out, `refused` requests answered 429 without a request
 *   during one). `direct.userAgent`: the User-Agent every source request sends. `direct.inFlight` stays the all-sources count.
 * - The server itself is a setting: `POST /settings?server=http://10.0.2.2:8765` (empty for offline only), see [setServer].
 * - T446b (ADR 0079 item 10): `GET /online/footprint-gate` and `POST /online/footprint-gate?on=1|0`: the footprint gate of
 *   the elevation the phone composes in direct mode (`best`): a `fixed` source whose shipped masks miss a tile's window is
 *   not read. `on=0` is the bypass (every source read as before T446b) until `on=1` or the app's next start. Answers
 *   `on`, `gates` (the fixed source ids it may skip) and `skipped` (skips per source id since the app started; with the
 *   gate on, a tile rendered outside Switzerland and Austria adds one each to `swissalti3d` and `bev-als-dtm`).
 *   `GET /holdings`' `footprints` holds the masks' dates.
 */
object OnlineRoutes {
    fun handle(app: DystopoApp, r: Request): Response? {
        if (r.path != "/online" && !r.path.startsWith("/online/")) return null
        if (r.path == "/online/footprint-gate") return footprintGate(r) // T446b
        val s = OnlineService.get(app)
        return try {
            when (r.method to r.path) {
                "GET" to "/online" -> OnlineView.current(app).let { v -> // T220: `offerDownload`, the region button's rule
                    val ui = OnlineUi.make(s, app, v) // T236: `chip`
                    Response.json(s.json(v?.json()) + mapOf("offerDownload" to ui.offerDownload, "chip" to chip(ui)))
                }
                "POST" to "/online/chip" -> {
                    val open = when (r.query["open"]) { "1" -> true; "0" -> false; else -> throw IllegalArgumentException("open must be 1 or 0") }
                    val ui = OnlineUi.make(s, app, OnlineView.current(app))
                    if (open && ui.hidden) throw IllegalStateException("the chip is hidden (no server and nothing downloading)")
                    app.map.onMain { OnlineChip.open = open }
                    Thread.sleep(400) // a frame or two, so `rectPx` is the drawn card's
                    Response.json(mapOf("chip" to chip(ui)))
                }
                "GET" to "/online/download" -> Response.json(s.region.json())
                "POST" to "/online/download" -> Response.json(startDownload(app, s, r), 202)
                "DELETE" to "/online/download", "POST" to "/online/download/cancel" -> Response.json(s.region.cancel())
                "POST" to "/online/retry" -> {
                    s.fetcher?.retryNow()
                    Response.json(s.json(null))
                }
                "POST" to "/online/cache/clear" -> Response.json(
                    clearCache(s.cache, pinnedToo = r.query["pinned"] == "1") + mapOf("sourceBlocks" to if (s.isDirect) s.direct.clearSourceCache() else null), // T355
                )
                else -> Response.notFound()
            }
        } catch (e: IllegalArgumentException) {
            Response.json(mapOf("error" to e.message), 400)
        } catch (e: IllegalStateException) {
            Response.json(mapOf("error" to e.message), 409)
        }
    }

    /** T236: `chip` with the card's state and rectangle as drawn now. */
    private fun chip(ui: OnlineUi): Map<String, Any?> =
        ui.chipJson(OnlineChip.open) + mapOf("rectPx" to OnlineChip.cardPx?.map { Math.round(it) })

    /**
     * T106 (a T95 follow-up): `POST /online/cache/clear` empties the tile cache but the tiles of pinned offline areas, as
     * Settings › Storage's Clear does ([TileCache.clearUnkept]); it removed them too, so a check that cleared the cache
     * took the pinned corridor with it. `pinned=1` removes those too (the old behaviour), and the areas then report
     * the tiles missing. Answers `deleted` and `pinnedKept`.
     */
    internal fun clearCache(cache: io.github.jasondorjeshort.dystopo.app.online.TileCache, pinnedToo: Boolean): Map<String, Any?> {
        val deleted = if (pinnedToo) cache.clear() else cache.clearUnkept()
        return linkedMapOf("deleted" to deleted, "pinnedKept" to cache.size, "pinnedToo" to pinnedToo)
    }

    private fun startDownload(app: DystopoApp, s: OnlineService, r: Request): Map<String, Any?> {
        val box = r.query["bbox"]?.let { raw ->
            val v = raw.split(',').map { it.trim().toDoubleOrNull() ?: throw IllegalArgumentException("bbox must be west,south,east,north") }
            require(v.size == 4) { "bbox must be west,south,east,north" }
            PackBounds(v[0], v[1], v[2], v[3])
        } ?: OnlineView.current(app)?.bounds ?: throw IllegalStateException("map not ready; pass bbox=")
        val zooms = r.query["zooms"]?.let { z ->
            val parts = z.split('-', ',').map { it.trim().toIntOrNull() ?: throw IllegalArgumentException("zooms must be like 8-13") }
            require(parts.size == 2 && parts[0] <= parts[1]) { "zooms must be like 8-13" }
            parts[0] to parts[1]
        }
        return s.region.start(box, zooms?.first, zooms?.second, r.query["name"]?.takeIf { it.isNotBlank() }, r.query["profile"]) // T64: profile=outdoors (default) or openmaptiles
    }

    /**
     * Applies a `server` setting (from `POST /settings`): "" turns online mode off. Reopens the tiles and
     * reloads the style. Returns an error message for an invalid value, else null.
     */
    fun setServer(app: DystopoApp, value: String): String? {
        val v = AppSettings.normalizeServer(value) ?: return "server must be empty or http(s)://host[:port][/path] (got '$value')"
        if (v.isNotEmpty()) io.github.jasondorjeshort.dystopo.app.firstrun.CleartextPolicy.problem(v)?.let { return it } // T79
        AppSettings.setServer(v)
        OnlineService.get(app).configure(v)
        app.reload()
        return null
    }

    // ---- T446b ----

    /** T446b: `GET /online/footprint-gate`, and `POST` with `on=1|0` to turn the gate on or off (the class comment). */
    private fun footprintGate(r: Request): Response {
        val rank = io.github.jasondorjeshort.dystopo.sources.elevation.SourceRank
        when (r.method) {
            "GET" -> Unit
            "POST" -> rank.gateOn = when (r.query["on"]) {
                "1" -> true
                "0" -> false
                else -> return Response.json(mapOf("error" to "on must be 1 or 0"), 400)
            }
            else -> return Response.notFound()
        }
        return Response.json(rank.gateJson())
    }
    // end T446b
}
