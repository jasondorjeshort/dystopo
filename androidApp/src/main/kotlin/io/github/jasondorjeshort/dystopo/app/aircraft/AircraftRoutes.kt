package io.github.jasondorjeshort.dystopo.app.aircraft

import io.github.jasondorjeshort.dystopo.app.AppSettings
import io.github.jasondorjeshort.dystopo.app.DystopoApp
import io.github.jasondorjeshort.dystopo.app.Request
import io.github.jasondorjeshort.dystopo.app.Response
import io.github.jasondorjeshort.dystopo.app.SettingsRoutes

/**
 * T311: the Flights layer's debug routes (debug builds, behind the loopback token). Its three settings are `POST
 * /settings` keys (`aircraft`, `aircraftRefreshS`, `aircraftAirports`; `SettingsRoutes.kt`).
 * - `GET /aircraft`: `on`, `state` (`waiting`, `live`, `offline`, `stopped`, `limited`) and its `message` (the status line
 *   shown, null when none), `pausedBecause` (`off`, `stopped (<state>)` in the background, `horizonViewOpen`, null while
 *   it polls), `source` (`adsb.lol` or the replay's name) and `credit`, `refreshS` (T316: with the interval's `staleS`,
 *   `dropS` and `moveCapS`, and `hoursLeft`, how long the day's requests left last at it), `airportNames`, `query` (the last
 *   request's rounded centre, radius and path), `lastUrl`, `lastResponseMs`, `lastCount`, `requests` (live requests this
 *   run), `skippedLimited`, `quota` (`utcDay`, `spentToday`, `leftToday`, `daily`, `limited`, `limitedForS`) and
 *   `quotaLine` (the settings row's line), `observer` (`heightM`, `undulationM`, `undulationOverride`; no position),
 *   `routes` (the table's counts and `loadMs`), `count`, `stale`, `labelled` (any flight given a label;
 *   T539: `labelCap`, the most at this zoom, and `labelledHexes`, the ones picked, first the first placed; one that would
 *   touch a place name or a silhouette on every side is still left out), `selected`, `drawing` (the credit line
 *   names the feed), `installedOnStyle`, `pushes`, `ticks`, `card` (the card's `lines` and `heightPx` while one is
 *   selected), and `aircraft`, closest first: `hex`, `callSign`, `registration`, `type`, `lat`, `lon` (moved up),
 *   `reportedLat`, `reportedLon`, `movedS`, `altitudeM` (EGM2008), `altitudeKind` (`geometric`, `barometric`, `ground`,
 *   `none`), `altGeomFt`, `altBaroFt`, `onGround`, `trackDeg`, `groundSpeedKt`, `verticalRateFpm`, `ageS`, `stale`,
 *   `distanceKm`, `bearingDeg`, `elevationDeg` (from the phone), `route` (`airports`, `plausible`, `leg`, `origin`,
 *   `destination`, `crossTrackKm`, `toleranceKm`, `reason`), `label`, `trailPoints`; T316: `groundM` (the DEM pack's
 *   ground where it last reported, EGM2008; null without a tile there), `aboveGroundM` and `aboveGroundApproximate` (the
 *   card's "above the ground" line: null with no ground, on or below it; approximate from pressure altitude), with the
 *   poller's `groundSamples` and `lastGroundMs` (the last poll's sampling time). Feed data is answered from memory;
 *   nothing of it is stored. T314, the route lines: `routeLines` (the setting, `selected` or `all`; `POST /settings`
 *   key `aircraftRouteLines`), `estimatedPastPoints` (the selected flight's dotted estimate, 0 when none), `estimatedFrom`
 *   (its origin's code) and `estimatedPastWhyNot` (why none: `route not plausible`, `track starts at the origin`,
 *   `track starts on an earlier leg`, `track passed the origin after it began`, ...), `remainingPoints`, `routeLinesDrawn`
 *   (flights with route lines: the selected one and each faint line), `routeLinesCapped` (plausible flights left without
 *   a faint line by `routeLinesCap`, 50), `faintLines`, `faintPointsMax`, and the faint source's `faintUpdatedAtMs`
 *   (built), `faintPushedAtMs` (set on the map), `faintUpdates` and `faintPushes` (they move on a poll, a selection or a
 *   setting change, not each second); `offMainCalls` (MapLibre calls that arrived off the main thread, reposted: 0 is
 *   the rule), `lastOffMain` (the last one's caller, with a stack in a debug build) and `skippedDetached` (pushes skipped
 *   for a destroyed activity's view).
 *   T431 (ADR 0078): `toggle`, the map's Flights toggle: `up` (Flight tracking on), `drawn` (up and the map showing, not under a sky view; T438), `on` (the show key), `text` and `state`
 *   as drawn and read aloud; `mapShown` is the one show key of every view.
 *   T364, who asks and what an idle layer costs: `mapShown` ("Show flights", `mapFlights`), `mapAsksBecause` (why the map
 *   does not ask: `off`, `hidden`, the lifecycle's `stopped (<state>)`, `horizonViewOpen` for any sky view over it,
 *   `noView`; null while it asks), `pausedBecause` adds `nobodyAsks`; `tickerRunning` (the once-a-second ticker: only while
 *   Flight tracking is on), `polls` (polls made, the feed's or a replay's; `requests` counts the feed's alone), `rebuilds`
 *   and `publishes` (views built and handed to the map and the sky views: none while nobody asks), `pushes` (views set on
 *   the map), `pushesSkipped` (views the map did not push: covered, in the background or hidden) and `clears` (the map's
 *   marks cleared on hiding or turning off).
 * - `POST /aircraft`: `on=1|0` (Flight tracking, as the row sets it: stored, synced), T364: `map=1|0` ("Show flights", as
 *   its row in Map options sets it: stored, synced, acted on at once; T431: in every view, and `map=1` with Flight tracking
 *   off turns tracking on), `select=<hex>|nearest|none` (as a
 *   tap on the map does), `offline=1|0` (polls fail as with no connection, without a request), `spent=<n>` (the day's
 *   count), `limit=<s>` (a 429 with Retry-After `s`; 0 lifts it). Answers `GET /aircraft` after `wait=<ms>` (default 800).
 * - `POST /aircraft/replay`: the body is a replay file (`{"loopS", "frames": [{"t", "ac": [readsb aircraft]}]}`; the
 *   fixture `shared/src/commonTest/resources/aircraft/rainier-replay.json`), played from now instead of the live feed;
 *   `name=` labels it; `undulationM=` stands for the fix's undulation (an emulator fix has none); `on=0` leaves Flight
 *   tracking as it is (default: turned on). `stop=1` (no body) goes back to the live feed. Answers `GET /aircraft` after
 *   `wait=<ms>` (default 2500, two ticks and a poll).
 * - T530, the request rule (ADR 0085's amendment sections 1 and 7; `shared/.../aircraft/AircraftRequestRule.kt`): `GET
 *   /aircraft` adds `distanceKm` (the setting `aircraftDistanceKm`, 0 Off), `lastRequestAgoS`, `answered` (the last
 *   answered query's `lat`, `lon`, `radiusNm` and `agoS`), `answeredHere` (the deciding ask's place answered: no waiting
 *   line), `next` (the rule's answer: `kind` `now`, `at` or `no`, `why` `first`, `interval`, `distance`, `fit`, `hold` or
 *   `paused`, `inS`), `waitS` (the waiting line's N), `holdLine` (the hold's words, null without one), `pollLog` (the last 64
 *   requests: `atMs`, `why`, `lat`, `lon`, `radiusNm`), `hops` (the scenario below) and the debug flags `debugBackground`,
 *   `debugFeedOnly`, `debugRepliesLeft`; `quota` adds `holdUntilMs`, `window` (`30s`, `1m`, `1h`, `1d`: the one the 429's
 *   body named), `backoff`, `backoffS`, `budget` (the feed's `x-ratelimit-*`: `limit`, `remaining`, `resetS`, `windowS`,
 *   `window`, `ageS`, `fresh`) and `stored` (the stored form, `day:spent:until:window:backoffS`). `message` is the status
 *   line: the hold's words while the feed holds, "Flights here in about N s" at a place not yet answered.
 * - T530: `POST /aircraft/hops`: a replayed hop sequence in real time on the poller itself (use with a replay, so no
 *   request leaves): the body `{"owner": "horizon", "hops": [{"t": <s>, "lat", "lon", "radiusNm"} | {"t", "background":
 *   true|false} | {"t", "release": true}], "endS": <s>}`; each hop is applied at its second from the start as
 *   [AircraftPoller.request] (or the poller reading as in the background, or a release); at `endS` the owner is released.
 *   Answers at once; `GET /aircraft` › `hops` reports `running`, `startedAtMs`, `applied`, and `polls` (the requests made
 *   since the start: `atS`, `why`, `lat`, `lon`, `radiusNm`) with `count`. `stop=1` ends it.
 * - T530: `POST /aircraft/feed`: scripted feed replies, answered in turn by the live path instead of the network (the
 *   count, the holds and the budget as for a real answer): the body `{"replies": [{"status": 429, "retryAfter": "25",
 *   "body": "...", "headers": {"x-ratelimit-remaining": "0", ...}}]}`; with `only=1` (the default) no real request is
 *   made when they run out (no connection); `now=1` forgets the last request's time and ends any hold's time (the backoff step kept), so the next tick
 *   requests at once; `stop=1` clears the script. Answers `GET /aircraft` after `wait=<ms>` (default 2500).
 */
object AircraftRoutes {
    fun handle(app: DystopoApp, r: Request): Response? {
        if (r.path != "/aircraft" && !r.path.startsWith("/aircraft/")) return null
        return when (r.method to r.path) {
            "GET" to "/aircraft" -> Response.json(answer(app))
            "POST" to "/aircraft" -> {
                val q = r.query
                q["on"]?.let { v -> setOn(app, flag(v) ?: return bad("on=1 or on=0")) }
                q["map"]?.let { v -> SettingsRoutes(app).applyByUser(SettingsRoutes.Parsed.Ok.of(AppSettings.MAP_FLIGHTS, flag(v) ?: return bad("map=1 or map=0"))) } // T364; T431: as a tap
                q["offline"]?.let { v -> AircraftPoller.forceOffline = flag(v) ?: return bad("offline=1 or offline=0") }
                q["spent"]?.let { v -> AircraftPoller.setSpent(v.toIntOrNull()?.takeIf { it >= 0 } ?: return bad("spent must be a whole number")) }
                q["limit"]?.let { v -> AircraftPoller.limit(v.toLongOrNull()?.takeIf { it >= 0 } ?: return bad("limit must be seconds")) }
                q["select"]?.let { v ->
                    val hex = when (v) {
                        "none" -> null
                        "nearest" -> AircraftLayer.drawn.minByOrNull { it.distanceM ?: 0.0 }?.hex ?: return bad("no aircraft drawn")
                        else -> v.lowercase().takeIf { h -> AircraftLayer.drawn.any { it.hex == h } } ?: return bad("no aircraft $v drawn")
                    }
                    app.map.onMain { AircraftLayer.select(hex) }
                }
                Thread.sleep(wait(q, 800) ?: return bad("wait must be ms"))
                Response.json(answer(app))
            }
            "POST" to "/aircraft/hops" -> hops(app, r) // T530
            "POST" to "/aircraft/feed" -> feed(app, r) // T530
            "POST" to "/aircraft/replay" -> {
                val q = r.query
                q["undulationM"]?.let { v -> AircraftPoller.undulationOverride = if (v == "none") null else v.toDoubleOrNull() ?: return bad("undulationM must be metres or none") }
                if (q["stop"] == "1") {
                    AircraftPoller.setReplay(null)
                } else {
                    if (r.body.isEmpty()) return bad("the body is the replay file (or stop=1)")
                    try {
                        AircraftPoller.setReplay(r.bodyText, q["name"] ?: "replay")
                    } catch (e: IllegalArgumentException) {
                        return bad("not a replay file: ${e.message}")
                    }
                    if (q["on"] != "0" && !AppSettings.AIRCRAFT.value) setOn(app, true)
                }
                Thread.sleep(wait(q, 2500) ?: return bad("wait must be ms"))
                Response.json(answer(app))
            }
            else -> null
        }
    }

    private fun answer(app: DystopoApp): Map<String, Any?> {
        val out = LinkedHashMap(AircraftLayer.json())
        out["toggle"] = FlightsToggle.json() // T431
        out["hops"] = Hops.json() // T530
        val sel = app.map.onMain { AircraftLayer.selected }
        out["card"] = sel?.let { h ->
            AircraftLayer.drawn.firstOrNull { it.hex == h }?.let { a ->
                linkedMapOf(
                    "title" to a.title,
                    "lines" to io.github.jasondorjeshort.dystopo.aircraft.AircraftText.card(a, AppSettings.units, AppSettings.AIRCRAFT_AIRPORTS.value, AircraftPoller.credit, AircraftLayer.estimatedFrom),
                    "heightPx" to AircraftCardLayout.heightPx,
                )
            }
        }
        return out
    }

    /** Flight tracking on or off as the settings row sets it (stored, synced, acted on). */
    private fun setOn(app: DystopoApp, on: Boolean) {
        SettingsRoutes(app).apply(SettingsRoutes.Parsed.Ok.of(AppSettings.AIRCRAFT, on))
    }

    private fun flag(v: String): Boolean? = when (v) {
        "1", "true", "on" -> true
        "0", "false", "off" -> false
        else -> null
    }

    private fun wait(q: Map<String, String>, default: Long): Long? = q["wait"]?.let { it.toLongOrNull()?.coerceIn(0, 60_000) } ?: if (q.containsKey("wait")) null else default

    private fun bad(msg: String) = Response.json(mapOf("error" to msg), 400)

    // T530
    /** `POST /aircraft/feed`: scripted replies for the live path. */
    private fun feed(app: DystopoApp, r: Request): Response {
        val q = r.query
        if (q["stop"] == "1") {
            AircraftPoller.debugReplies.clear()
            AircraftPoller.debugFeedOnly = false
            return Response.json(answer(app))
        }
        if (r.body.isNotEmpty()) {
            val root = try { io.github.jasondorjeshort.dystopo.pmtiles.MiniJson.parseObject(r.bodyText) } catch (e: Exception) { return bad("the body is {\"replies\": [...]}: ${e.message}") }
            val list = root["replies"] as? List<*> ?: return bad("the body is {\"replies\": [...]}")
            for (e in list) {
                val m = e as? Map<*, *> ?: return bad("a reply is an object")
                val status = (m["status"] as? Number)?.toInt() ?: return bad("a reply needs a status")
                val headers = (m["headers"] as? Map<*, *>).orEmpty().entries.associate { (k, v) -> k.toString().lowercase() to v.toString() }
                AircraftPoller.debugReplies += io.github.jasondorjeshort.dystopo.aircraft.AircraftHttpReply(status, (m["body"]?.toString() ?: "").encodeToByteArray(), m["retryAfter"]?.toString(), headers)
            }
        }
        AircraftPoller.debugFeedOnly = q["only"] != "0"
        if (q["now"] == "1") AircraftPoller.requestNow()
        Thread.sleep(wait(q, 2500) ?: return bad("wait must be ms"))
        return Response.json(answer(app))
    }

    /** `POST /aircraft/hops`: starts the scenario thread. */
    private fun hops(app: DystopoApp, r: Request): Response {
        if (r.query["stop"] == "1") { Hops.stop(); return Response.json(answer(app)) }
        val root = try { io.github.jasondorjeshort.dystopo.pmtiles.MiniJson.parseObject(r.bodyText) } catch (e: Exception) { return bad("the body is {\"hops\": [...]}: ${e.message}") }
        val owner = root["owner"]?.toString() ?: io.github.jasondorjeshort.dystopo.aircraft.FlightAsks.SKY
        val list = (root["hops"] as? List<*>)?.map { it as? Map<*, *> ?: return bad("a hop is an object") } ?: return bad("the body needs hops")
        val endS = (root["endS"] as? Number)?.toDouble() ?: ((list.maxOfOrNull { (it["t"] as? Number)?.toDouble() ?: 0.0 } ?: 0.0) + 30.0)
        if (!Hops.start(owner, list, endS)) return bad("a scenario is running (stop=1 ends it)")
        return Response.json(linkedMapOf("started" to true, "owner" to owner, "hops" to list.size, "endS" to endS))
    }

    /** T530: the hop scenario's thread and its report. */
    private object Hops {
        @Volatile private var thread: Thread? = null
        @Volatile private var startedAtMs: Long? = null
        @Volatile private var owner: String? = null
        @Volatile private var endS = 0.0
        private val applied = java.util.concurrent.CopyOnWriteArrayList<Map<String, Any?>>()

        fun start(owner: String, hops: List<Map<*, *>>, endS: Double): Boolean = synchronized(this) {
            if (thread?.isAlive == true) return false
            applied.clear()
            this.owner = owner
            this.endS = endS
            val t0 = System.currentTimeMillis()
            startedAtMs = t0
            thread = Thread({
                try {
                    for (h in hops.sortedBy { (it["t"] as? Number)?.toDouble() ?: 0.0 }) {
                        val at = t0 + (((h["t"] as? Number)?.toDouble() ?: 0.0) * 1000).toLong()
                        while (System.currentTimeMillis() < at) Thread.sleep(50)
                        val lat = (h["lat"] as? Number)?.toDouble()
                        val lon = (h["lon"] as? Number)?.toDouble()
                        when {
                            h["background"] != null -> AircraftPoller.debugBackground = h["background"] == true
                            h["release"] == true -> AircraftPoller.release(owner)
                            lat != null && lon != null -> AircraftPoller.request(owner, lat, lon, (h["radiusNm"] as? Number)?.toInt() ?: 30)
                        }
                        applied += linkedMapOf("atS" to (System.currentTimeMillis() - t0) / 1000.0) + h.entries.associate { (k, v) -> k.toString() to v }
                    }
                    val end = t0 + (endS * 1000).toLong()
                    while (System.currentTimeMillis() < end) Thread.sleep(50)
                } catch (_: InterruptedException) {
                } finally {
                    AircraftPoller.debugBackground = false
                    AircraftPoller.release(owner)
                }
            }, "dystopo-aircraft-hops").apply { isDaemon = true; start() }
            true
        }

        fun stop() { thread?.interrupt() }

        fun json(): Map<String, Any?>? {
            val t0 = startedAtMs ?: return null
            val polls = AircraftPoller.pollLog(t0).map { p -> linkedMapOf<String, Any?>("atS" to ((p["atMs"] as Long) - t0) / 1000.0) + p.filterKeys { it != "atMs" } }
            return linkedMapOf(
                "running" to (thread?.isAlive == true), "owner" to owner, "startedAtMs" to t0, "endS" to endS,
                "elapsedS" to (System.currentTimeMillis() - t0) / 1000.0, "applied" to applied.toList(),
                "count" to polls.size, "polls" to polls,
            )
        }
    }
    // end T530
}
