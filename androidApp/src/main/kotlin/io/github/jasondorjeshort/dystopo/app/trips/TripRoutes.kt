package io.github.jasondorjeshort.dystopo.app.trips

import io.github.jasondorjeshort.dystopo.app.DystopoApp
import io.github.jasondorjeshort.dystopo.app.Request
import io.github.jasondorjeshort.dystopo.app.Response
import android.os.Handler
import android.os.Looper
import io.github.jasondorjeshort.dystopo.app.routing.RouteSession
import io.github.jasondorjeshort.dystopo.app.routing.UiPublish
import io.github.jasondorjeshort.dystopo.app.sync.ShareLinkClient
import io.github.jasondorjeshort.dystopo.model.RouteGpx
import io.github.jasondorjeshort.dystopo.model.RoutePlan
import io.github.jasondorjeshort.dystopo.model.RouteSummary
import java.security.MessageDigest

/**
 * Debug routes for trips (T60; reached through one line in RouteRoutes). Every change goes through the
 * same [Trips] calls as the UI, so through the store's operation log and sync.
 * - `GET /routes`: the Routes list (summary numbers) and the editor state (open route, tool, last edit,
 *   overlay with drag counts).
 * - `POST /routes?points=lat,lon;lat,lon[;...][&name=][&mode=hike|bike|drive|crow][&wait=ms]` (or `from=`/`to=`):
 *   creates a route through those via points (snapped to trails, legs routed, straight where there is
 *   no trail), stores it and opens it in the editor. `POST /routes/keep[?name=]`: keeps the current
 *   long-press route (T45 card) as a trip.
 * - `GET /routes/{id}[?profile=1]`: the route (via points, legs with kind and point count, waypoints,
 *   summary, GPX size and SHA-256). `GET /routes/{id}.gpx`: its GPX (`rte`/`rtept` with via marks,
 *   `wpt`, our ids).
 * - `POST /routes/{id}/via?op=add|insert|move|remove[&index=][&lat=&lon=]`: edit via points (add: where
 *   it fits, else at the end; insert: before `index`).
 * - `POST /routes/{id}/drag?index=&lat=&lon=`: drags via point `index` to the place with touch events
 *   sent to the map view (the finger path: the route must be open and the point on screen).
 * - `POST /routes/{id}/waypoint?lat=&lon=&name=[&sym=]`, `DELETE /routes/{id}/waypoint/{wid}`.
 * - `POST /routes/{id}/mode?mode=`, `/rename?name=`, `/reroute`, `/open`, `/export`; `DELETE /routes/{id}`.
 * - T278: the kind a trip was kept as (the synced `tripKind` field): each row of `GET /routes` `routes` has `tripKind`
 *   (`everyday`, `backcountry`, null when none was kept: it reads as by the mode); `GET /routes/{id}` has `tripKind` (the
 *   stored value), `kind` (as the card reads it, [io.github.jasondorjeshort.dystopo.routing.TripKinds.kept]), `chip` (the
 *   chip lit: `walk`, `hike`, `bike`, `drive`, `line`), `chipLabel` and `water` (whether the card shows its water line:
 *   [io.github.jasondorjeshort.dystopo.routing.TripKinds.hasDetails]). `POST /routes/keep` keeps the card's kind.
 *   `POST /routes/{id}/chip?chip=walk|hike|bike|drive|line` taps the trip card's chip ([Trips.tapChip]).
 * - T106: `GET /routes/{id}` has each leg's `timeS` and `untimedDriveLegs` (a drive planned before T89: routed legs
 *   with no router time, so the flat 45 km/h estimate; the trip card says so with Re-plan); `POST /routes/{id}/replan`
 *   is that Re-plan (trail and straight legs routed again in the same mode, fixed legs kept).
 * - T67: `POST /routes/{id}/share`: the trip card's "Share link" (syncs with the sync peer, asks it for a
 *   read-only link, copies it; answers `url`, `gpx`, `token`, `existing`, `copied`, `sync`);
 *   `GET /routes/{id}/share`: the last link made here; `DELETE /routes/{id}/share`: revokes it.
 * - T95: `POST /routes/{id}/offline` is the card's Offline button (opens the route if it is not open, works out the
 *   corridor's size and shows it with Download and Cancel, or Close over the pinned budget; answers the offer with its
 *   `plan`); `?go=1` is Download, `?cancel=1` Cancel or Close; `GET /routes/{id}/offline`: the offer shown now.
 * - T108: `GET /routes/{id}` has `directions`: `saved` (the trip carries directions made for its path), `count`,
 *   `shown` (the default detail level), `text` (the shown ones, as the card lists them) and `modeLabel` (an unknown mode
 *   by its own name); `GET /routes` has `directionsMigrated` (trips given their directions on open since start-up).
 *   `POST /routes/{id}/directions?open=1|0` opens or closes the card's list (opening the trip first);
 *   `POST /routes/{id}/directions?save=1` makes and saves them now where the packs allow ([Trips.migrateDirections]).
 *   Opening a trip without them (the card, `POST /routes/{id}/open`) makes them in the background (`directions.working`
 *   meanwhile); `POST /routes/{id}/open?wait=1` answers after that.
 * - T136: `GET /routes` has `cardShown`: the trip card is drawn (a trip open, and neither the Routes list nor the
 *   Offline areas sheet stands in for it; either keeps the trip open behind it, and Close brings the card back).
 * - T538: `GET /routes` has `card`, the trip card as last laid out: `capDp`, `mode` (`fixed` while its header row stays in
 *   view), `headerDp`, `bodyPx`, `scrollPx`, `scrollMaxPx`, `scrolls`, `description`, as the route card's (`GET /route`
 *   `layout.routeCard`), with `topDp`, `topRowBottomDp`, `chipsBottomDp` and `clearOfTopRow`.
 * - T130: `GET /routes/{id}` has `corridor`, the trip card's corridor line (`state`: kept, downloading, queued, partial,
 *   refused, notKept, off, none; `text` as shown; `actions`; the trip's `areas`); `POST /routes/{id}/corridor?keep=1|0[&wait=ms]`
 *   is Keep offline or Stop keeping (`wait` answers after the corridors' thread is done). `GET /routes` has `tripFit`
 *   (T122's follow-up: the editor's last camera fit, as `GET /route` `ui.tripFit`). Every trip saved, edited or deleted
 *   here moves its corridor (`GET /areas/trips`).
 * - `POST /routes/import[?replace=1]` with a GPX body. `POST /routes/ui?open=1|0` (the Routes list),
 *   `POST /routes/close` (closes the editor), T422: `POST /routes/zoom` (the trip card's "Zoom to route"; 409 with no trip
 *   open; `tripFit.via` `zoom`, a pick or `/open` is `open`; `tripFit` also has `count`, `atMs`, `framed`, `widened` and
 *   `landed`, as `GET /tracks` `overlay.lastFit`), `POST /routes/tool?tool=none|via|waypoint`,
 *   `POST /routes/tap?lat=&lon=` (a tap on the map with the current tool).
 * - T124: every route but a GET answers only once the main thread has run what the change posted to it ([answerSettled]):
 *   the editor's state ([Trips] writes it on the main thread) is then the answer's for the next request, so `GET /routes`
 *   right after `POST /routes/{id}/open` names the trip in `editing`, and `?go=1` right after `POST /routes/{id}/offline`
 *   finds the offer. Work a change leaves on the trips worker (an open's background directions, a tap's edit) is not
 *   waited for; `?wait=1` and the drag route wait for it first.
 */
object TripRoutes {
    private val item = Regex("^/routes/([0-9a-fA-F-]{8,64})(\\.gpx|/[a-z]+(?:/[0-9a-fA-F-]+)?)?$")

    private val main by lazy { Handler(Looper.getMainLooper()) }
    private val ui by lazy { UiPublish({ Looper.myLooper() == Looper.getMainLooper() }, { main.post(it) }) }

    /** T124: how long a route waits for the main thread before it answers anyway (a stuck main thread). */
    private const val SETTLE_MS = 5_000L

    fun handle(app: DystopoApp, r: Request): Response? {
        if (r.path != "/routes" && !r.path.startsWith("/routes/")) return null
        return answerSettled(r.method, ui, SETTLE_MS) {
            try {
                route(app, r)
            } catch (e: NoSuchElementException) {
                Response.json(mapOf("error" to e.message), 404)
            } catch (e: IllegalArgumentException) {
                Response.json(mapOf("error" to e.message), 400)
            } catch (e: IllegalStateException) {
                Response.json(mapOf("error" to e.message), 409)
            }
        }
    }

    private fun route(app: DystopoApp, r: Request): Response {
        val q = r.query
        when (r.method to r.path) {
            "GET" to "/routes" -> return Response.json(state())
            "POST" to "/routes" -> {
                val pts = q["points"]?.split(';')?.map { latLon(it) ?: throw IllegalArgumentException("bad point '$it'") }
                    ?: listOfNotNull(q["from"]?.let(::latLon), q["to"]?.let(::latLon)).takeIf { it.size == 2 }
                    ?: throw IllegalArgumentException("points=lat,lon;lat,lon or from= and to= required")
                require(pts.size in 2..50) { "2 to 50 points" }
                val mode = q["mode"] ?: "hike"
                require(io.github.jasondorjeshort.dystopo.routing.TravelMode.known(mode)) { "mode must be ${io.github.jasondorjeshort.dystopo.routing.TravelMode.labels}" }
                val wait = q["wait"]?.toLongOrNull()?.coerceIn(0, 300_000) ?: 120_000
                val p = Trips.create(pts, q["name"] ?: "Route", mode, wait)
                return Response.json(planJson(p, q["profile"] == "1") + mapOf("edit" to Trips.lastEdit))
            }
            "POST" to "/routes/keep" -> {
                val planned = RouteSession.plan ?: return Response.json(mapOf("error" to "no planned route"), 404)
                return Response.json(planJson(Trips.keep(planned, q["name"], io.github.jasondorjeshort.dystopo.app.routing.RouteSession.from, io.github.jasondorjeshort.dystopo.app.routing.RouteSession.to, RouteSession.tripKind), false)) // T278: the card's kind
            }
            "POST" to "/routes/import" -> {
                require(r.body.isNotEmpty()) { "POST a GPX file as the body" }
                val res = Trips.import(r.bodyText, q["replace"] == "1")
                return Response.json(linkedMapOf("imported" to res.imported.map { it.id }, "skipped" to res.skipped, "waypoints" to res.waypoints, "ignored" to res.ignored))
            }
            "POST" to "/routes/ui" -> {
                val open = q["open"] != "0"
                app.map.onMain { Trips.listOpen = open }
                if (open) Trips.refresh()
                return Response.json(state())
            }
            "POST" to "/routes/zoom" -> {
                // T422: the trip card's "Zoom to route" (409 with no trip open).
                if (!app.map.onMain { Trips.zoom() }) return Response.json(mapOf("error" to "no trip open (POST /routes/{id}/open)"), 409)
                return Response.json(state())
            }
            "POST" to "/routes/close" -> {
                Trips.close()
                app.map.onMain { }
                return Response.json(state())
            }
            "POST" to "/routes/tool" -> {
                val t = q["tool"] ?: "none"
                require(t in listOf("none", "via", "waypoint")) { "tool must be none, via or waypoint" }
                app.map.onMain { Trips.tool = t }
                return Response.json(state())
            }
            "POST" to "/routes/tap" -> {
                val lat = q["lat"]?.toDoubleOrNull() ?: throw IllegalArgumentException("lat and lon required")
                val lon = q["lon"]?.toDoubleOrNull() ?: throw IllegalArgumentException("lat and lon required")
                val used = app.map.onMain { Trips.overlay.onTap?.invoke(lat, lon) ?: false }
                return Response.json(mapOf("used" to used) + state())
            }
        }
        val m = item.matchEntire(r.path) ?: return Response.notFound()
        val id = m.groupValues[1].lowercase()
        val suffix = m.groupValues[2]
        when {
            suffix == ".gpx" && r.method == "GET" -> {
                val text = Trips.gpx(id) ?: throw NoSuchElementException("no route $id")
                return Response(200, "application/gpx+xml; charset=utf-8", text.toByteArray())
            }
            suffix.isEmpty() && r.method == "GET" -> return Response.json(planJson(Trips.plan(id) ?: throw NoSuchElementException("no route $id"), q["profile"] == "1"))
            suffix.isEmpty() && r.method == "DELETE" -> return Response.json(mapOf("deleted" to Trips.delete(id)))
            r.method == "POST" && suffix == "/via" -> {
                val index = q["index"]?.toIntOrNull()
                val lat = q["lat"]?.toDoubleOrNull()
                val lon = q["lon"]?.toDoubleOrNull()
                fun need() = require(lat != null && lon != null) { "lat and lon required" }
                val p = when (q["op"]) {
                    "add" -> { need(); Trips.addVia(id, lat!!, lon!!) }
                    "insert" -> { need(); Trips.insertVia(id, index ?: throw IllegalArgumentException("index required"), lat!!, lon!!) }
                    "move" -> { need(); Trips.moveVia(id, index ?: throw IllegalArgumentException("index required"), lat!!, lon!!) }
                    "remove" -> Trips.removeVia(id, index ?: throw IllegalArgumentException("index required"))
                    else -> throw IllegalArgumentException("op must be add, insert, move or remove")
                }
                return Response.json(planJson(p, false) + mapOf("edit" to Trips.lastEdit))
            }
            r.method == "POST" && suffix == "/drag" -> {
                val index = q["index"]?.toIntOrNull() ?: throw IllegalArgumentException("index required")
                val lat = q["lat"]?.toDoubleOrNull() ?: throw IllegalArgumentException("lat and lon required")
                val lon = q["lon"]?.toDoubleOrNull() ?: throw IllegalArgumentException("lat and lon required")
                if (Trips.editingId != id) Trips.open(id, fit = false)
                val before = Trips.overlay.drags
                val sent = app.map.onMain { Trips.overlay.simulateDrag(index, lat, lon) }
                if (!sent) return Response.json(mapOf("error" to "via point $index is not on screen (open the route and show it first)"), 409)
                // The drag's reroute runs on the trips worker: wait for it to land in the store.
                val t0 = System.currentTimeMillis()
                while (Trips.overlay.drags == before && System.currentTimeMillis() - t0 < 5000) Thread.sleep(20)
                Trips.drain()
                val p = Trips.plan(id) ?: throw NoSuchElementException("no route $id")
                return Response.json(planJson(p, false) + mapOf("drag" to Trips.overlay.lastDrag, "edit" to Trips.lastEdit))
            }
            r.method == "POST" && suffix == "/waypoint" -> {
                val lat = q["lat"]?.toDoubleOrNull() ?: throw IllegalArgumentException("lat and lon required")
                val lon = q["lon"]?.toDoubleOrNull() ?: throw IllegalArgumentException("lat and lon required")
                val w = Trips.addWaypoint(id, lat, lon, q["name"] ?: "Waypoint", q["sym"])
                return Response.json(mapOf("waypoint" to w.id) + planJson(Trips.plan(id)!!, false))
            }
            r.method == "DELETE" && suffix.startsWith("/waypoint/") -> return Response.json(mapOf("deleted" to Trips.removeWaypoint(id, suffix.removePrefix("/waypoint/").lowercase())))
            r.method == "POST" && suffix == "/mode" -> {
                val mode = q["mode"]
                require(io.github.jasondorjeshort.dystopo.routing.TravelMode.known(mode)) { "mode must be ${io.github.jasondorjeshort.dystopo.routing.TravelMode.labels}" }
                return Response.json(planJson(Trips.setMode(id, mode!!), false))
            }
            r.method == "POST" && suffix == "/chip" -> { // T278: the trip card's chip
                val chip = io.github.jasondorjeshort.dystopo.routing.RouteChip.entries.firstOrNull { it.key == q["chip"] }
                    ?: throw IllegalArgumentException("chip must be ${io.github.jasondorjeshort.dystopo.routing.RouteChip.entries.joinToString("|") { it.key }}")
                return Response.json(planJson(Trips.tapChip(id, chip), false))
            }
            r.method == "POST" && suffix == "/directions" -> { // T108
                val p = Trips.plan(id) ?: throw NoSuchElementException("no route $id")
                if (q["save"] == "1") Trips.migrateDirections(p, q["wait"]?.toLongOrNull()?.coerceIn(0, 120_000) ?: 30_000)
                q["open"]?.let { o ->
                    if (Trips.editingId != p.id) Trips.open(p.id, fit = false)
                    app.map.onMain { Trips.directionsOpen = o != "0" }
                }
                return Response.json(planJson(Trips.plan(id)!!, false) + mapOf("directionsOpen" to Trips.directionsOpen))
            }
            r.method == "POST" && suffix == "/reroute" -> return Response.json(planJson(Trips.reroute(id), false) + mapOf("edit" to Trips.lastEdit))
            r.method == "POST" && suffix == "/replan" -> return Response.json(planJson(Trips.replan(id), false) + mapOf("edit" to Trips.lastEdit)) // T106
            r.method == "POST" && suffix == "/rename" -> {
                val name = q["name"]?.takeIf { it.isNotBlank() } ?: throw IllegalArgumentException("name required")
                return Response.json(mapOf("renamed" to Trips.rename(id, name)))
            }
            r.method == "POST" && suffix == "/open" -> {
                val p = Trips.open(id) ?: throw NoSuchElementException("no route $id")
                if (q["wait"] == "1") Trips.drain() // T108: the answer after the background directions (if any)
                return Response.json(planJson(Trips.plan(p.id) ?: p, false))
            }
            r.method == "POST" && suffix == "/offline" -> return Response.json(
                when {
                    q["go"] == "1" -> Trips.confirmOffline(id)
                    q["cancel"] == "1" -> { Trips.cancelOffline(); mapOf("offer" to null) }
                    else -> {
                        if (Trips.editingId?.startsWith(id) != true) Trips.open(id) ?: throw NoSuchElementException("no route $id")
                        Trips.planOffline(id)
                    }
                },
            )
            r.method == "GET" && suffix == "/offline" -> return Response.json(mapOf("offer" to Trips.offline?.json()))
            r.method == "POST" && suffix == "/corridor" -> { // T130: the card's Keep offline (keep=1) or Stop keeping (keep=0)
                val p = Trips.plan(id) ?: throw NoSuchElementException("no route $id")
                q["keep"]?.let { k -> io.github.jasondorjeshort.dystopo.app.areas.TripCorridors.keep(p.id, k != "0") }
                q["wait"]?.toLongOrNull()?.let { io.github.jasondorjeshort.dystopo.app.areas.TripCorridors.drain(it.coerceIn(0, 600_000)) }
                return Response.json(linkedMapOf("id" to p.id, "corridor" to corridorJson(p)))
            }
            r.method == "POST" && suffix == "/share" -> return Response.json(Trips.shareLink(id))
            r.method == "GET" && suffix == "/share" -> return Response.json(mapOf("link" to ShareLinkClient.of(app).last(id)))
            r.method == "DELETE" && suffix == "/share" -> return Response.json(Trips.revokeShareLink(id))
            r.method == "POST" && suffix == "/export" -> {
                val f = Trips.export(id) ?: throw NoSuchElementException("no route $id")
                return Response.json(mapOf("file" to f.path, "bytes" to f.length()))
            }
        }
        return Response.notFound()
    }

    fun state(): Map<String, Any?> = linkedMapOf(
        "routes" to Trips.store { it.routeList() }.map { it.json() },
        "listOpen" to Trips.listOpen, "editing" to Trips.editingId, "tool" to Trips.tool, "message" to Trips.message,
        "lastEdit" to Trips.lastEdit, "overlay" to Trips.overlay.json(), "directionsMigrated" to Trips.directionsMigrated, // T108
        "tripFit" to Trips.lastFit, // T130 (T122's follow-up): the editor's last fit, as `GET /route` `ui.tripFit`
        // T136: the trip card is drawn (a trip open, neither the Routes list nor the Offline areas sheet over it)
        "cardShown" to (Trips.editingId != null && !Trips.listOpen && !io.github.jasondorjeshort.dystopo.app.areas.Areas.screenOpen),
        "card" to TripCardUi.json(), // T538: its cap, its header, its scrolling lines, whether it clears the top row
    )

    /** T130: the trip card's corridor line ([io.github.jasondorjeshort.dystopo.app.areas.TripCorridors.status]) and the trip's areas. */
    fun corridorJson(p: RoutePlan): Map<String, Any?> =
        io.github.jasondorjeshort.dystopo.app.areas.TripCorridors.status(p).json() + mapOf(
            "areas" to io.github.jasondorjeshort.dystopo.app.areas.Areas.all().filter { p.id in io.github.jasondorjeshort.dystopo.app.areas.Areas.tripsFor(it) }.map { mapOf("id" to it.id, "state" to it.state, "pinned" to it.pinned, "bytes" to it.bytes) },
        )

    fun planJson(p: RoutePlan, profile: Boolean): Map<String, Any?> {
        val gpx = RouteGpx.gpx(p).toByteArray()
        return linkedMapOf(
            "id" to p.id, "name" to p.name, "mode" to p.path.mode, "type" to p.type, "description" to p.description,
            "via" to p.path.via.map { listOf(it.lat, it.lon) },
            "legs" to p.path.legs.map { linkedMapOf("kind" to it.kind.label, "points" to it.points.size, "timeS" to it.timeS) },
            "untimedDriveLegs" to untimedDriveLegs(p.path), // T106: a drive planned before T89 (the card says so and offers Re-plan)
            "waypoints" to p.waypoints.map { linkedMapOf("id" to it.id, "name" to it.name, "lat" to it.lat, "lon" to it.lon, "ele" to it.ele, "sym" to it.symbol) },
            "summary" to RouteSummary.of(p).json(profile),
            "modeLabel" to io.github.jasondorjeshort.dystopo.routing.TravelMode.labelOf(p.path.mode), // T108
            "tripKind" to p.tripKind?.key, // T278: as stored (null: none kept)
            "kind" to io.github.jasondorjeshort.dystopo.routing.TripKinds.kept(io.github.jasondorjeshort.dystopo.routing.TravelMode.of(p.path.mode), p.tripKind).key,
            "chip" to io.github.jasondorjeshort.dystopo.routing.TripKinds.chipOf(io.github.jasondorjeshort.dystopo.routing.TravelMode.of(p.path.mode), p.tripKind)?.key,
            "chipLabel" to tripModeWord(p.path.mode, p.tripKind),
            "water" to io.github.jasondorjeshort.dystopo.routing.TripKinds.hasDetails(io.github.jasondorjeshort.dystopo.routing.TravelMode.of(p.path.mode), io.github.jasondorjeshort.dystopo.routing.TripKinds.kept(io.github.jasondorjeshort.dystopo.routing.TravelMode.of(p.path.mode), p.tripKind)),
            "directions" to directionsJson(p), // T108
            "corridor" to corridorJson(p), // T130
            "gpxBytes" to gpx.size, "gpxSha256" to MessageDigest.getInstance("SHA-256").digest(gpx).joinToString("") { "%02x".format(it) },
        )
    }

    /** T108: the directions saved with [p] (`saved` false: none for its path; the card says so). */
    fun directionsJson(p: RoutePlan): Map<String, Any?> {
        val list = p.savedDirections ?: return linkedMapOf("saved" to false, "working" to (Trips.directionsWorking == p.id), "text" to DIRECTIONS_NOT_SAVED)
        val mode = io.github.jasondorjeshort.dystopo.routing.TravelMode.of(p.path.mode) ?: io.github.jasondorjeshort.dystopo.routing.TravelMode.HIKE
        val shown = io.github.jasondorjeshort.dystopo.routing.Directions.shown(list)
        return linkedMapOf(
            "saved" to true, "count" to list.size, "shown" to shown.size,
            "byPriority" to list.groupingBy { "P${it.priority}" }.eachCount().toSortedMap(),
            "text" to shown.map { io.github.jasondorjeshort.dystopo.routing.DirectionsText.of(it, mode) },
        )
    }

    private fun latLon(s: String): Pair<Double, Double>? {
        val p = s.split(',').map { it.trim().toDoubleOrNull() }
        val lat = p.getOrNull(0) ?: return null
        val lon = p.getOrNull(1) ?: return null
        if (p.size != 2 || lat !in -90.0..90.0 || lon !in -180.0..180.0) return null
        return lat to lon
    }
}

/**
 * T124 (T119's audit of this file): [answer]s a request and, for any method but GET, waits at most [timeoutMs] until the
 * main thread has run everything posted before the answer ([UiPublish.publish] with nothing to do). [Trips] posts the
 * editor's state (the open trip, the offline offer, the message) to the main thread and returns, so before T124 a route
 * could answer while those posts still waited behind a long frame: with the main thread kept busy, `GET /routes` right
 * after `POST /routes/{id}/open` had the previous trip in `editing` 148 times in 300, and `GET /routes/{id}/offline` right
 * after `POST /routes/{id}/offline` had no offer 53 times in 60 (so `?go=1` would have answered 409).
 */
internal fun <T> answerSettled(method: String, ui: UiPublish, timeoutMs: Long, answer: () -> T): T {
    val a = answer()
    if (method != "GET") ui.publish(timeoutMs) { }
    return a
}
