package io.github.jasondorjeshort.dystopo.app.horizon

import android.os.SystemClock
import io.github.jasondorjeshort.dystopo.app.AppSettings
import io.github.jasondorjeshort.dystopo.app.DystopoApp
import io.github.jasondorjeshort.dystopo.app.Request
import io.github.jasondorjeshort.dystopo.app.Response
import io.github.jasondorjeshort.dystopo.app.SettingsRoutes
import io.github.jasondorjeshort.dystopo.app.gnss.Gnss
import io.github.jasondorjeshort.dystopo.dem.PeakView
import io.github.jasondorjeshort.dystopo.horizon.HorizonLayer
import io.github.jasondorjeshort.dystopo.horizon.HorizonLayers
import java.time.LocalDate

/**
 * T308: the Horizon view's debug routes (debug builds, behind the loopback token). The satellites layer keeps T307's
 * `/gnss*` routes (`GnssRoutes.kt`).
 * - `GET /horizon`: `open`, `layers` (`satellites`, `peaks`, `sun`: the three synced settings), T514: `names` (the round
 *   plot's names: `level`, `layouts` made since the app started, `layoutMs` the last one's, `turning`, `turnDeg` the turn
 *   the layout was made at, `here`, `layoutNames`, `noRoom`, `considered`, `shown` the names last drawn), `gnss` (`held`,
 *   `holders`, `engine`: Satellites off releases the GNSS), `drawn` (what the screen last drew: `landscape`, `squareDp`,
 *   `windowDp`, `fontScale`, `rotationDeg`, `orientation`, `night`, `horizonDrawn`, `satellitesDrawn`, `peaksDrawn`
 *   (the rim's names), `namesDrawn`, `peaksListed`, `hollowDrawn` (T309: the names whose peak is just out of sight), `leadersDrawn` (the names with a leader line),
 *   `sunPathDrawn` (samples), `sunHourMarks`, `sunNowDrawn`, `selected`, `scrollPx`, `scrollMaxPx`, `switchPx` and
 *   `switchSelected` (T309: the view's "Map | Horizon" switch)), `horizon` (as `GET /gnss`'s, without the per-degree
 *   angles) or null with `horizonReason`, `peaks` (T309: `reason`, `ms`, `tilesRead`, `tested`, `visible`, `skyline`,
 *   `candidates` (in sight or out of sight by no more than `hiddenM`), `outOfSight`, `hiddenM`, `named` (null before the
 *   plot drew), and each candidate, closest first: `name`, `eleM`, `distanceM`, `bearingDeg`, `compass`, `angleDeg`,
 *   `clearanceDeg`, `inSight`, `skyline`, `dominant`, `promM`, `score` and `rank` (`HorizonLabels`), `named`; T352 `maps`; T378 `sources`
 *   (each map's `name` and `kind`: `map`, `area` (kept as tiles), `overview`; T403: `online`) and `areaTilesRead`; T403: `online`, the online
 *   read of the names, `OnlinePeaks.Result.json`, null when none ran), `sun` (`date`, `onTerrain`, the terrain
 *   and flat `…SunriseMs`/`…SunsetMs` with their clock times and UTC, `noonMs`, `sunMinutes`, `alwaysUp`, `sunlit`,
 *   `gaps`, `pathSamples`, `pathClear`, `highestDeg`, `hourMarks`; `nowAltitudeDeg`, `nowAzimuthDeg`). No position.
 *   T312: `layers` has `flights` (the stored toggle; T431: `mapFlights`, the one show key for flights of every view, ADR 0078) and `flightTracking` (T311's setting: the layer and
 *   its button only while on); `skyRange`; `flights` (null while the layer does not draw): `state`, `message`, `range`,
 *   `credit`, `owners` (the poller's askers: `horizon` while the view asks), `held` (the poller's aircraft), `listed`,
 *   `onGround` and `noAltitude` (left out), `hollow`, `named` (null before the plot drew), and each flight listed, closest
 *   first: `hex`, `label`, `kind`, `emergency`, `bearingDeg`, `elevationDeg`, `distanceM`, `altitudeM`, `altitudeKind`,
 *   `horizonDeg` (the terrain's angle at its bearing), `hidden`, `stale`, `hollow`, `ageS`, `tailPoints`, `tailS`, `named`;
 *   `drawn` adds `flightTracking`, `buttons`, `skyRange`, `flightsDrawn`, `flightNames`, `flightsHollow`,
 *   `flightsEmergency`, `flightTailPoints`, `flightsListed`, `selectedFlight`, `flightCard`, `creditShown`.
 *   `date=YYYY-MM-DD` answers for that day (the screen keeps its own); `wait=<ms>` waits that long for the horizon and the
 *   peaks; `compare=1` adds `turnaround`: the turn-around clock's terrain day for the same point and day
 *   (`ShadeService.terrainAt`, waited up to 90 s) with `sunsetAgrees` and `sunriseAgrees`.
 * - `POST /horizon?layers=satellites,peaks,sun,flights|all|none` or `satellites=1|0`, `peaks=`, `sun=`, `flights=`: the
 *   toggles, as a tap sets them (stored, synced); `date=YYYY-MM-DD|today`: the day the Sun layer shows; `select=<peak name>|none`:
 *   picks a candidate peak as a tap does; T312: `flight=<hex or call sign>|none` picks a listed flight as a tap on its dot
 *   or row does (its card opens), `skyRange=overhead|near|all` sets Sky range as its row does; `scroll=<px>`: scrolls the
 *   control area. Answers `GET /horizon` (with `wait`). T321: `viewFrom=<peak name>` is a picked peak's "View from here"
 *   on a candidate of the view as it stands (404 when none is named so; T542: of the peaks this route lists for that view, read online
 *   or not, waiting up to 5 s, or `wait=`, while they are read; `select=` too): the view stands on the peak, named ("At <peak>", T531); T469: with
 *   the peak's tag (`point.tagM`), so `horizon.observer.chosenBy` may read `tag` (the summit rule's tag branch).
 *   T321: `horizonSweeps` (the sweeps since launch) and `horizonsKept` (`Gnss.HORIZON_KEEP` at most: the fix's beside the points').
 *   T415: `pacing` (`Gnss.pacingJson`, also in `GET /gnss`): `sweeps`, `lastSweepMs`, `intervalMs` (the least time between
 *   two sweeps' starts: 1.5 times the last sweep, at least 1 s, 5 s while Flying), `thresholdM` (the move the horizon
 *   followed answers within: 100 m to 1 km by its nearest ridge; aloft by the height), `replaced` (asks overtaken by a newer
 *   position before their sweep), `held` (sweeps that waited out the interval), `skipped`, `standIns` (calls the last horizon
 *   answered while the next was swept: the view never clears), `flying`, `kept`, and `namesHeld` (frames the last skyline
 *   and its names stayed up while the new one's names were read).
 *   T419: `layers.towns` (the synced `horizonTowns`, "Towns and cities"; `POST /horizon?towns=1|0` or `layers=...,towns`);
 *   `towns` (null while the read runs; `HorizonData.townsJson`): `tested`, `candidates` (in sight), `maxNamed`, `named`
 *   (null before the plot drew) and each candidate closest first with `name`, `kind`, `capital`, `rank`, `distanceM`,
 *   `bearingDeg`, `angleDeg`, `clearanceDeg`, `score`, `order`, `named`; `hidden` (the names tested and not in sight);
 *   `drawn` adds `townsDrawn` (the names on the plot) and `townsListed`.
 *   T317: `point` (`lat`, `lon`, `name`: the chosen point, null at the fix), `placeLine` (`text`, `moved`, `kind`
 *   `here|named|near|coords`, `distanceM` from the fix, `bearingDeg` null since T531: the line names no distance or
 *   direction from the phone; at a chosen point "At <name>", "Near <name>" or the coordinates, the height when not the
 *   ground, "Flights as of <time> UTC<offset>", `ViewLocationHolder.line`); `horizon`, `peaks` and `sun` are the point's, and
 *   `drawn` adds `point`, `placeLine`, `placeKind`, `moved`, `backShown`, `disabledButtons`. T429: `positionUsed` (`lat`,
 *   `lon`, `provider`: the one position the view stands on, `app/Position.kt`), `placeLine.note` and `drawn` `placeNote`
 *   (on a coarse or old fix the line's text: "Approximate position, ±3 km", "Last fix 1 h ago"; else null) and `drawn`
 *   `position`. T397: at a chosen point the
 *   horizon is swept under the summit rule (`SummitRule`, `HorizonPlace.summitRule`): `horizon.observer` (`groundM`,
 *   `chosenBy` `bilinear|localTop|tag`, `bilinearM`, `topM`, `topDistanceM`, `tagM`, `summitRule`) and
 *   `horizon.nearRingBearings` (bearings whose highest ground lies within two fine cells and above level); `point` adds `tagM`.
 * - `POST /horizon/ui?open=1|0`: opens or closes the Horizon view, as the settings row and the switch's "Map" do (open at the fix;
 *   T510: both let a kept place go, `open=0` unlike the switch's "Map", so a tour step starts clean);
 *   answers `GET /horizon`. T317: `lat=&lon=` opens it for that point as the long-press card's "Sky from here" does (on a
 *   named feature within `radius=` metres, default 100, at the feature and named); `back=1` returns to the fix as
 *   "Back to here" does. With `wait=<ms>` the answer waits for the point's horizon and peaks.
 * - `POST /horizon/switch?to=map|horizon` (T309): selects a segment of the "Map | Horizon" switch, as a tap on it does (on the
 *   map or on the view); answers `{to, open}` and the switch's place: `map` (the map's switch as `GET /layout` reads it:
 *   `rectPx`, `state`, `reason`) and `view` (the view's own, `drawn.switchPx`). T321: "Horizon" opens the view at the map's
 *   selection as a tap does (`ViewSwitch.openAtSelection`: an open long-press card, else a search result's marker, else the
 *   fix); the answer adds `from` (`longPress`, `search` or `fix`) and `point` (null at the fix). T326: `to=panorama` too, the
 *   switch's third segment ("Map | Horizon | Panorama"): from the map it opens the Panorama at the map's selection by the
 *   same call, from the Horizon view it changes the view and keeps the place and a picked peak; the answer adds `showing`
 *   (`map`, `horizon` or `panorama`) and `viewPx` (the showing sky view's own switch; `view` stays the Horizon view's).
 *   `open` stays true for either sky view (`HorizonUi.open`, the one open state); the Panorama's own routes are
 *   `app/panorama/PanoramaRoutes.kt`'s.
 * - T408, looking down from the air: `down=1|0|auto` (on `GET` and `POST /horizon` and `POST /horizon/ui`) is the view's
 *   "Looking down" / "Looking up" toggle (`auto`: follow the activity again, down while Flying); `altM=<metres above sea
 *   level>|none` stands a chosen point in the air (`POST /horizon/ui?lat=&lon=&altM=`, or on `GET`/`POST /horizon` for the
 *   point the view stands on; 400 at the fix, whose altitude is the GPS's). The answer adds `look` (`down`, `override`,
 *   `flying`, `activity`, `activitySource`, `altM`; with T409, `aheadOfRawFixM` and `aheadBearingDeg`, how far and which way
 *   the view's position (under Flying the fix moved up to now) stands from the map's raw fix, and `sweptFromViewM`, how far
 *   the horizon shown was swept from it), `horizon` adds `altM`, `aloft`, `rangeM`, `heightM` and
 *   `terrainLayers` (each layer's `zoom` and `cells`), `peaks.rangeM`; each candidate's `angleDeg` is negative below the
 *   level; `drawn` adds `down`, `lookOverride`, `flying`, `altM`, `aloft`, `heightM` and `ringLabels`.
 *   T424, the rim past the level: `drawn` adds `beyondDeg` (how far past the level the rim stands), `rimLabel`,
 *   `levelFraction` (the level ring's share of the rim's radius), `skylineMinDeg`, `skylineMaxDeg`, `landPending` (looking
 *   down, the disc drawn as land while it is swept), `noLand` (the plot's caption when the sweep found no land) and
 *   `firstFrames` (the plot's frames in the first 3 s after the view came on screen: `ms`, `down`, `land`, `pending`, `sky`,
 *   `beyondDeg`; T534: `fromM`, how far from the view's place the land drawn was swept, null with none, `waterSpans` and `namesFromM`, the same for its names)
 *   and T534 `openings` (how often a sky view on screen counted as opened again: the app brought back, another place, "Back to here").
 *   `memory` (`GET /horizon?memory=1`): the process's Java heap in use and the native heap, MB, with `horizonsKept`.
 * - T499, flights and the sun below you, a muted button says why: looking down only Satellites is muted
 *   (`HorizonPlace.layers`/`disabled` with `down`), so `flights` is reported looking down too, holding the aircraft below the
 *   level (Sky range's Overhead mirrored: 45° and more below), each `hidden` tested along its own ray over the sweep's
 *   terrain (`HorizonFlights.hiddenOver`), and adds `down`. `disabled`: each muted button's reason by its case
 *   (`HorizonPlace.reasons`: looking down, at a chosen point, both), keyed by layer. `sunBelow` (looking down, null up):
 *   `state` (`shown` drawn below the level, `above` the line "The sun is above you: see Looking up." instead, `under`
 *   past the land's edge), `altitudeDeg`, `azimuthDeg`, `edgeDeg` (the skyline's angle at its azimuth), `pathSamples` (the
 *   path below the level, every minute), `line`. `POST /horizon?sunAt=<ISO instant, e.g. 2026-12-16T00:40:00Z>|none` pins
 *   the Sun layer to one instant (the sun now and its day; debug, in memory) as the Panorama's `sunAt=` does; `sun` and
 *   `sunBelow` answer for it. `drawn` adds `disabledReasons`, `layerReason` (the reason a tap on a muted button shows under
 *   the toggles, tag `horizonLayerReason`; null when none), `sunBelow`, `sunBelowPathDrawn`, `sunAt` and `flightsDown`.
 * - T510, the current view marked on the map: the views' place is [ViewLocationHolder]'s (`Here` follows the fix, `At` a fixed
 *   place), kept after the switch's "Map" and system Back, let go by "Back to here", by an opening at the fix and by
 *   `open=0`. `GET /horizon` and `POST /horizon/switch` add `marker` (`ViewLocationOverlay.json`; null with no mark, the source
 *   `here` and no fix): `lat`, `lon`, `source` (`here|at`), `atFix`, `via` (`longPress|search|peak|kept|debug`, null at the
 *   fix), `name`, `installedOnStyle`, `layer`, `layerIndex` (`mark`, `puckDot`, `puckRing`, `searchDot`, `above`: the
 *   layers other than the puck's drawn over the mark), `drawn` (the rendered feature's `lat`, `lon`; null when nothing is
 *   drawn), `screenPx` (the point in the map view), `tipOffsetDp`, `sizeDp`, `raised`, `lastChange`. The switch's `from` adds
 *   `kept` (the switch with nothing selected reopening at the kept place). `lat=&lon=` stands the views there `via` `debug`.
 * - T531 (ADR 0085 stage 1): at a chosen point Flights draw, polled at the place (`flights.owners` holds `horizon`), the eye
 *   the resolved view location's (`HorizonData.flightsFor`); Satellites stay off with "Satellites show only at your
 *   location: they are the ones your phone hears." (`disabled`, `HorizonPlace.layersOff`). The view location itself, its
 *   height and the flights' centre: `GET|POST /viewlocation` (`ViewLocationRoutes.kt`).
 * - T546 (ADR 0087, water): `GET /horizon` adds `water` as `GET /panorama`'s (`SkyWater.json`) on the horizon's 1 degree
 *   record, `drawn` the plot's quads on its last frame; `wait=` waits for it too. The switches (`water=`, `classes=`, `tint=`)
 *   are `POST /panorama`'s and act on both views.
 */
object HorizonRoutes {
    fun handle(app: DystopoApp, r: Request): Response? {
        if (r.path != "/horizon" && !r.path.startsWith("/horizon/")) return null
        return when (r.method to r.path) {
            "GET" to "/horizon" -> look(app, r) ?: answer(app, r)
            "POST" to "/horizon" -> {
                look(app, r)?.let { return it }
                val q = r.query
                val set = LinkedHashMap<HorizonLayer, Boolean>()
                q["layers"]?.let { spec ->
                    val l = HorizonLayers.parse(spec) ?: return Response.json(mapOf("error" to "layers must be satellites, peaks, towns, sun and flights, comma-separated, or all or none"), 400)
                    for (layer in HorizonLayer.entries) set[layer] = l[layer]
                }
                for (layer in HorizonLayer.entries) q[layer.key]?.let { v ->
                    set[layer] = when (v) {
                        "1", "true", "on" -> true
                        "0", "false", "off" -> false
                        else -> return Response.json(mapOf("error" to "${layer.key} must be 1 or 0"), 400)
                    }
                }
                val date = q["date"]?.let { d ->
                    if (d == "today") null else runCatching { LocalDate.parse(d) }.getOrElse { return Response.json(mapOf("error" to "date must be YYYY-MM-DD or today"), 400) }
                }
                val range = q["skyRange"]?.let { io.github.jasondorjeshort.dystopo.horizon.SkyRange.of(it) ?: return Response.json(mapOf("error" to "skyRange must be overhead, near or all"), 400) }
                range?.let { SettingsRoutes(app).apply(SettingsRoutes.Parsed.Ok.of(AppSettings.SKY_RANGE, it)); app.map.onMain { io.github.jasondorjeshort.dystopo.app.SettingsUi.revision++ } }
                // T321: "View from here" on a candidate peak of the view as it stands (a tap on the picked peak's button).
                // T542: of the horizon the view stands on, as `GET /horizon` lists them, `select=` too.
                val pickMs = (q["wait"]?.toLongOrNull() ?: 0L).coerceIn(PICK_WAIT_MS, 300_000)
                val shown = if (q["viewFrom"] != null || q["select"].let { it != null && it != "none" }) shownHorizon(app, pickMs) else null
                val picked = q["select"]?.takeIf { it != "none" }?.let { candidate(it, shown, pickMs) }
                val viewFrom = q["viewFrom"]?.let { name ->
                    candidate(name, shown, pickMs)
                        ?: return Response.json(mapOf("error" to "no candidate peak named $name in the view as it stands"), 404)
                }
                val scroll = q["scroll"]?.let { it.toIntOrNull()?.takeIf { px -> px >= 0 } ?: return Response.json(mapOf("error" to "scroll must be a whole number of px"), 400) }
                // T499: the Sun layer pinned to one instant (debug), as the Panorama's sunAt=.
                val sunAt = q["sunAt"]?.let { v ->
                    if (v == "none") null else runCatching { java.time.Instant.parse(v).toEpochMilli() }.getOrNull()
                        ?: return Response.json(mapOf("error" to "sunAt must be an ISO instant (2026-12-16T00:40:00Z) or none"), 400)
                }
                for ((layer, on) in set) if (AppSettings.horizonLayer(layer).value != on) {
                    val latch = java.util.concurrent.CountDownLatch(1)
                    HorizonUi.setLayer(layer, on) { latch.countDown() }
                    latch.await(5, java.util.concurrent.TimeUnit.SECONDS)
                }
                app.map.onMain {
                    if (q.containsKey("date")) HorizonUi.date = date
                    if (q.containsKey("sunAt")) HorizonUi.sunAtMs = sunAt // T499
                    q["select"]?.let { name ->
                        HorizonUi.selected = if (name == "none") null else picked?.let { HorizonUi.keyOf(it) }
                    }
                    scroll?.let { HorizonUi.scrollTo = it }
                    viewFrom?.let { HorizonUi.viewFrom(it) }
                    q["flight"]?.let { want ->
                        HorizonUi.selectedFlight = if (want == "none") null else {
                            val f = HorizonData.flightsFor(HorizonUi.horizonFor(HorizonUi.point, Gnss.position(), HorizonUi.lookingDown()), Gnss.position(), AppSettings.skyRange).list // T531: from the view location
                            f.firstOrNull { it.hex.equals(want, true) || it.aircraft.title.equals(want, true) }?.hex
                        }
                    }
                }
                Thread.sleep(700) // the composition and the GNSS hold following the toggles
                answer(app, r)
            }
            "POST" to "/horizon/switch" -> {
                val to = io.github.jasondorjeshort.dystopo.horizon.SkyView.of(r.query["to"])
                    ?: return Response.json(mapOf("error" to "to=map, to=horizon, to=panorama or to=list"), 400) // T344: list
                val horizon = to != io.github.jasondorjeshort.dystopo.horizon.SkyView.MAP
                app.map.onMain { io.github.jasondorjeshort.dystopo.app.controls.ViewSwitch.select(to) }
                // T321: from a long-press card the view opens once its named feature is looked up (a thread of its own).
                val until = SystemClock.elapsedRealtime() + 10_000
                while (horizon && !app.map.onMain { HorizonUi.open } && SystemClock.elapsedRealtime() < until) Thread.sleep(100)
                Thread.sleep(800)
                Response.json(switchJson(app, r.query["to"]!!))
            }
            "POST" to "/horizon/ui" -> {
                val q = r.query
                val lat = q["lat"]?.let { it.toDoubleOrNull()?.takeIf { v -> v in -85.0..85.0 } ?: return Response.json(mapOf("error" to "lat must be degrees"), 400) }
                val lon = q["lon"]?.let { it.toDoubleOrNull()?.takeIf { v -> v in -180.0..180.0 } ?: return Response.json(mapOf("error" to "lon must be degrees"), 400) }
                val radius = q["radius"]?.let { it.toDoubleOrNull()?.takeIf { v -> v >= 0 } ?: return Response.json(mapOf("error" to "radius must be metres"), 400) } ?: HorizonData.FEATURE_PRESS_M
                when {
                    (lat == null) != (lon == null) -> return Response.json(mapOf("error" to "lat and lon go together"), 400)
                    lat != null && lon != null -> {
                        // T408: altM= stands the point in the air.
                        val altM = q["altM"]?.let { it.toDoubleOrNull()?.takeIf { v -> v in -500.0..20_000.0 } ?: return Response.json(mapOf("error" to "altM must be metres above sea level, -500 to 20000"), 400) }
                        val p = HorizonData.pointFor(lat, lon, radius).copy(altM = altM) // T317: as "Sky from here" looks it up
                        app.map.onMain { HorizonUi.openAt(p, io.github.jasondorjeshort.dystopo.horizon.ViewVia.DEBUG) } // T510: via debug
                    }
                    q["back"] == "1" -> app.map.onMain { HorizonUi.back() }
                    q["open"] == "1" || q["open"] == "true" -> app.map.onMain { HorizonUi.open() }
                    q["open"] == "0" || q["open"] == "false" -> app.map.onMain {
                        HorizonUi.close()
                        ViewLocationHolder.release(io.github.jasondorjeshort.dystopo.horizon.ViewEvent.DEBUG_CLOSE) // T510: a tour step starts clean
                    }
                    else -> return Response.json(mapOf("error" to "open=1, open=0, lat=&lon= or back=1"), 400)
                }
                look(app, r, altM = false)?.let { return it } // T408: down= (altM= went with the point)
                Thread.sleep(600)
                answer(app, r)
            }
            else -> null
        }
    }

    // T542
    /** T542: the horizon the view stands on now, as [answer] reads it (waiting up to [ms] for its sweep). */
    private fun shownHorizon(app: DystopoApp, ms: Long): Gnss.HorizonState? {
        val (point, down) = app.map.onMain { HorizonUi.point to HorizonUi.lookingDown() }
        return awaitView(point, Gnss.position(), down, ms)
    }

    /**
     * T542: the candidate peak named [name] of the view on [h], from [h]'s own peaks as `GET /horizon` lists them (waiting up to
     * [ms] while they are read). Not from `HorizonData.peaks`, the last read's: back at the fix from a chosen place that is the
     * place's, where the summit stood on is no candidate.
     */
    internal fun candidate(name: String, h: Gnss.HorizonState?, ms: Long = PICK_WAIT_MS): PeakView? =
        h?.let { HorizonData.peaksKept(it) ?: HorizonData.awaitPeaks(it, ms) }?.candidates?.firstOrNull { it.peak.name.equals(name, ignoreCase = true) }

    /** T542: how long a pick by name waits for the view's horizon to be swept and its peaks read without `wait=`, ms. */
    private const val PICK_WAIT_MS = 5_000L
    // end T542

    /** T309: the switch's two places after a selection: the map's (by its layout id) and the view's own. */
    private fun switchJson(app: DystopoApp, to: String): Map<String, Any?> = app.map.onMain {
        val id = io.github.jasondorjeshort.dystopo.ui.OverlayIds.HORIZON_SWITCH
        val map = io.github.jasondorjeshort.dystopo.app.MapLayout.observed().firstOrNull { it.id == id }
        linkedMapOf(
            "to" to to, "open" to HorizonUi.open,
            // T321: what the last "Horizon" stood on (`longPress`, `search` or `fix`) and the view's point (null at the fix).
            "from" to io.github.jasondorjeshort.dystopo.app.controls.ViewSwitch.lastFrom?.key,
            "point" to HorizonUi.point?.let { p -> linkedMapOf("lat" to p.lat, "lon" to p.lon, "name" to p.name) },
            "marker" to ViewLocationOverlay.json(), // T510
            "map" to map?.let { s -> linkedMapOf("rectPx" to s.rectPx?.map { Math.round(it) }, "state" to s.state, "reason" to s.reason) },
            "view" to if (HorizonUi.open) HorizonUi.switchPx else null,
            // T326: the view showing and the sky view's own switch (the Horizon view's or the Panorama's).
            "showing" to io.github.jasondorjeshort.dystopo.app.controls.ViewSwitch.showing.key,
            "viewPx" to if (!HorizonUi.open) null else when (HorizonUi.view) {
                io.github.jasondorjeshort.dystopo.horizon.SkyView.PANORAMA -> io.github.jasondorjeshort.dystopo.app.panorama.PanoramaUi.switchPx
                io.github.jasondorjeshort.dystopo.horizon.SkyView.LIST -> io.github.jasondorjeshort.dystopo.app.skylist.SkyList.switchPx // T344
                else -> HorizonUi.switchPx
            },
        )
    }

    private fun answer(app: DystopoApp, r: Request): Response {
        val q = r.query
        val wait = q["wait"]?.let { it.toLongOrNull()?.coerceIn(0, 300_000) ?: return Response.json(mapOf("error" to "wait must be ms"), 400) } ?: 0L
        val date = q["date"]?.takeIf { r.method == "GET" && it != "today" }?.let { d ->
            runCatching { LocalDate.parse(d) }.getOrElse { return Response.json(mapOf("error" to "date must be YYYY-MM-DD or today"), 400) }
        } ?: app.map.onMain { HorizonUi.date }
        // T317: the view's point (the chosen one, else the fix) and the place line, as the screen works them out.
        val point = app.map.onMain { HorizonUi.point }
        val raw = io.github.jasondorjeshort.dystopo.app.Position.location() // T408: read with the view's position, so the two compare at one moment; T429: the one position's fix as taken
        val fix = Gnss.position()
        val src = io.github.jasondorjeshort.dystopo.horizon.HorizonPlace.source(point, fix?.latitude, fix?.longitude)
        val place = ViewLocationHolder.line(fix, AppSettings.units, io.github.jasondorjeshort.dystopo.app.Position.note(), AppSettings.horizonLayers.effective(AppSettings.AIRCRAFT.value).flights, HorizonData.radiusNm(AppSettings.skyRange)) // T429; T531
        // T408: the horizon the screen stands on (at its altitude when looking down or flying).
        val down = app.map.onMain { HorizonUi.lookingDown() }
        val h = awaitView(point, fix, down, wait)
        val moved = point != null
        val layers = AppSettings.horizonLayers
        val tracking = AppSettings.AIRCRAFT.value
        val peaks = h?.let { if (wait > 0) HorizonData.awaitPeaks(it, wait) else HorizonData.peaksFor(it) }
        val pos = fix
        val now = System.currentTimeMillis()
        val sunMs = app.map.onMain { HorizonUi.sunAtMs } ?: now // T499: debug, pinned
        val sun = src?.let { HorizonData.sunFor(h?.takeIf { s -> s.profile != null }, it.first, it.second, date, sunMs) }
        val sunNow = src?.let { io.github.jasondorjeshort.dystopo.nav.Sun.position(it.first, it.second, sunMs) }
        val out = linkedMapOf<String, Any?>(
            "open" to HorizonUi.open, "layers" to layers.json(), "flightTracking" to tracking, "skyRange" to AppSettings.skyRange.key,
            "gnss" to linkedMapOf("held" to Gnss.held, "holders" to Gnss.holders(), "engine" to Gnss.engine),
            "position" to (pos != null), "drawn" to HorizonUi.drawn,
            // T514: the round plot's names: the level, the layouts made since the app started and the last one's time (ms),
            // the layout drawn (its turn, whether the plot turns, its names) and the names shown as last drawn.
            "names" to HorizonData.rimNames.let { n ->
                linkedMapOf(
                    "level" to (n?.inputs?.level ?: io.github.jasondorjeshort.dystopo.horizon.NameLevel.DEFAULT).key, "layouts" to HorizonData.rimLayouts.get(),
                    "layoutMs" to HorizonData.rimLayoutMs, "turning" to n?.inputs?.turning, "turnDeg" to n?.inputs?.rotationDeg, "here" to n?.inputs?.here,
                    "layoutNames" to n?.layout?.names?.map { it.label.name },
                    "places" to n?.layout?.names?.associate { it.label.name to it.place }, "noRoom" to n?.layout?.noRoom, "considered" to n?.layout?.considered,
                    "shown" to HorizonUi.names.map { it.peak.peak.name },
                )
            },
            "positionUsed" to io.github.jasondorjeshort.dystopo.app.Position.brief(fix), // T429: the one position the view stands on
            "look" to linkedMapOf( // T408
                "down" to down, "override" to app.map.onMain { HorizonUi.lookOverride }, "flying" to HorizonUi.flying(),
                "activity" to io.github.jasondorjeshort.dystopo.app.readout.LiveReadout.activity().code,
                "activitySource" to io.github.jasondorjeshort.dystopo.app.readout.LiveReadout.activitySource,
                "altM" to HorizonUi.altitudeFor(point, fix, down)?.let { Math.round(it) },
                // T408 with T409: how far the view's position stands from the map's raw fix (metres; under Flying the fix moved
                // up to now, as `GET /readout` `ahead`), and the bearing from the one to the other. No position.
                "aheadOfRawFixM" to fix?.let { f -> raw?.let { r -> Math.round(io.github.jasondorjeshort.dystopo.gpx.TrackStats.distanceM(r.latitude, r.longitude, f.latitude, f.longitude) * 10) / 10.0 } },
                "aheadBearingDeg" to fix?.let { f -> raw?.takeIf { r -> r.latitude != f.latitude || r.longitude != f.longitude }?.let { r -> Math.round(io.github.jasondorjeshort.dystopo.gpx.TrackStats.bearingDeg(r.latitude, r.longitude, f.latitude, f.longitude)) } },
                "sweptFromViewM" to h?.let { s -> fix?.takeIf { point == null }?.let { f -> Math.round(io.github.jasondorjeshort.dystopo.gpx.TrackStats.distanceM(s.lat, s.lon, f.latitude, f.longitude)) } },
            ),
            "point" to point?.let { p -> linkedMapOf("lat" to p.lat, "lon" to p.lon, "name" to p.name, "tagM" to p.tagM, "altM" to p.altM) },
            "marker" to app.map.onMain { ViewLocationOverlay.json() }, // T510: the current view's mark on the map
            "placeLine" to linkedMapOf(
                "text" to place.text, "moved" to place.moved, "kind" to place.kind, "note" to place.note, // T429
                "distanceM" to place.distanceM?.let { Math.round(it) }, "bearingDeg" to place.bearingDeg?.let { Math.round(it * 10) / 10.0 },
            ),
            "horizon" to Gnss.horizonJson(h)?.filterKeys { it != "angleDeg" },
            "horizonReason" to if (h == null) (if (src == null) io.github.jasondorjeshort.dystopo.app.gnss.GnssText.NO_POSITION else io.github.jasondorjeshort.dystopo.app.gnss.GnssText.HORIZON_WORKING) else h.reason,
            "peaks" to HorizonData.peaksJson(peaks, HorizonUi.drawn?.let { HorizonUi.names.map { n -> HorizonUi.keyOf(n.peak) }.toSet() }), "peakRuns" to HorizonData.peakRuns.get(),
            // T419: the towns and cities of the same read (null while it runs), `named` the plot's last.
            "towns" to HorizonData.townsJson(peaks, HorizonUi.drawn?.let { HorizonUi.townNames.map { t -> HorizonData.townKey(t) }.toSet() }),
            "horizonSweeps" to Gnss.horizonSweeps.get(), "horizonsKept" to Gnss.horizonsKept, // T321: back to the fix sweeps nothing
            "pacing" to Gnss.pacingJson() + ("namesHeld" to HorizonUi.namesHeld.get()), // T415
            // T499: looking down too (the aircraft below the level), the reasons each muted button gives, and the sun below.
            "flights" to if (io.github.jasondorjeshort.dystopo.horizon.HorizonPlace.layers(layers.effective(tracking), moved, down).flights) HorizonData.flightsJson(HorizonData.flightsFor(h, pos, AppSettings.skyRange, now, down), HorizonUi.drawn?.let { HorizonUi.flightMarks.filter { m -> m.box != null }.map { m -> m.hex } })?.let { it + ("down" to down) } else null,
            "disabled" to io.github.jasondorjeshort.dystopo.horizon.HorizonPlace.reasons(moved, down).mapKeys { it.key.key },
            "sunBelow" to if (!down || src == null) null else sunNow?.let { s -> sunBelowJson(s, h, sun, src.first, src.second) },
            "sun" to sun?.let { HorizonData.sunJson(it) + mapOf("nowAltitudeDeg" to sunNow?.apparentAltitudeDeg?.let { a -> Math.round(a * 10) / 10.0 }, "nowAzimuthDeg" to sunNow?.azimuthDeg?.let { a -> Math.round(a * 10) / 10.0 }) },
            // T546
            "water" to HorizonData.waterKept(h).let { (w, pending) ->
                val water = w ?: if (wait > 0 && h != null) awaitWater(h, wait) else HorizonData.waterFor(h)
                SkyWater.json(water, waiting = pending || (water == null && h?.profile?.ground != null && SkyWater.on), drawn = SkyWater.rimDrawn)
            },
            // end T546
        )
        if (q["compare"] == "1" && sun != null && src != null) out["turnaround"] = compare(app, h, src.first, src.second, sun)
        if (q["memory"] == "1") out["memory"] = memory() // T408
        (out["peaks"] as? MutableMap<String, Any?>)?.put("rangeM", Math.round(HorizonData.namesRangeM(h))) // T408
        return Response.json(out)
    }

    // T546
    /** T546: waits up to [ms] for [h]'s water (`wait=`). */
    private fun awaitWater(h: Gnss.HorizonState, ms: Long): SkyWater.Water? {
        val until = SystemClock.elapsedRealtime() + ms
        while (true) {
            HorizonData.waterFor(h)?.let { return it }
            if (SystemClock.elapsedRealtime() > until || !SkyWater.on || h.profile?.ground == null) return null
            Thread.sleep(100)
        }
    }
    // end T546

    /** T499: where the sun stands for the view looking down ([s] now, over [h]'s skyline), and its path below the level at [lat], [lon] (the profile's point when swept). */
    private fun sunBelowJson(s: io.github.jasondorjeshort.dystopo.nav.Sun.Position, h: Gnss.HorizonState?, day: HorizonData.SunDay?, lat: Double, lon: Double): Map<String, Any?> {
        val p = h?.profile
        val edge = p?.angleAt(s.azimuthDeg)
        val state = io.github.jasondorjeshort.dystopo.horizon.HorizonPlace.sunBelow(s.apparentAltitudeDeg, edge)
        val path = day?.let { d -> io.github.jasondorjeshort.dystopo.horizon.HorizonPlace.sunPathBelow(p?.lat ?: lat, p?.lon ?: lon, d.sun.terrain.flat.noonMs, p?.let { pr -> { az: Double -> pr.angleAt(az) } }) }
        return linkedMapOf(
            "state" to state.key, "altitudeDeg" to Math.round(s.apparentAltitudeDeg * 100) / 100.0, "azimuthDeg" to Math.round(s.azimuthDeg * 10) / 10.0,
            "edgeDeg" to edge?.let { Math.round(it * 100) / 100.0 }, "pathSamples" to path?.size,
            "line" to when (state) {
                io.github.jasondorjeshort.dystopo.horizon.SunBelow.ABOVE -> HorizonText.SUN_ABOVE
                io.github.jasondorjeshort.dystopo.horizon.SunBelow.SHOWN -> HorizonText.sunBelowLevel(s.apparentAltitudeDeg, s.azimuthDeg)
                else -> null
            },
        )
    }

    /**
     * T408: the view's toggle and a chosen point's altitude from `down=` and `altM=` ([altM] false: the point was just
     * placed with its own); null when both are absent or applied, else the 400 answer.
     */
    private fun look(app: DystopoApp, r: Request, altM: Boolean = true): Response? {
        val q = r.query
        q["down"]?.let { d ->
            val v: Boolean? = when (d) {
                "1", "true", "down" -> true
                "0", "false", "up" -> false
                "auto" -> null
                else -> return Response.json(mapOf("error" to "down must be 1, 0 or auto"), 400)
            }
            app.map.onMain { HorizonUi.lookOverride = v }
        }
        if (altM) q["altM"]?.let { a ->
            val v = if (a == "none") null else a.toDoubleOrNull()?.takeIf { it in -500.0..20_000.0 } ?: return Response.json(mapOf("error" to "altM must be metres above sea level, -500 to 20000, or none"), 400)
            if (app.map.onMain { HorizonUi.point } == null) return Response.json(mapOf("error" to "altM needs a chosen point (POST /horizon/ui?lat=&lon=); at the fix the altitude is the GPS's"), 400)
            app.map.onMain { HorizonUi.setAltitude(v) }
        }
        return null
    }

    /** T408: the horizon the view stands on ([HorizonUi.horizonFor]), waiting up to [ms] for the one swept there (none: as it stands now). */
    private fun awaitView(point: io.github.jasondorjeshort.dystopo.horizon.HorizonPoint?, fix: android.location.Location?, down: Boolean, ms: Long): Gnss.HorizonState? {
        val until = SystemClock.elapsedRealtime() + ms
        val pos = io.github.jasondorjeshort.dystopo.horizon.HorizonPlace.source(point, fix?.latitude, fix?.longitude)
        val summit = io.github.jasondorjeshort.dystopo.horizon.HorizonPlace.summitRule(point)
        val altM = HorizonUi.altitudeFor(point, fix, down)
        while (true) {
            val h = HorizonUi.horizonFor(point, fix, down)
            // Aloft the last horizon from the air stands in at once; wait for the one swept at this point and height.
            if (h != null && (ms <= 0 || pos == null || h.answers(pos.first, pos.second, summit, altM, follow = point == null))) return h
            if (SystemClock.elapsedRealtime() > until) return h
            Thread.sleep(100)
        }
    }

    /** T408: the process's memory now, MB: the Java heap in use and the native heap allocated. */
    private fun memory(): Map<String, Any?> {
        val rt = Runtime.getRuntime()
        return linkedMapOf(
            "javaHeapMb" to Math.round((rt.totalMemory() - rt.freeMemory()) / 1e5) / 10.0,
            "nativeHeapMb" to Math.round(android.os.Debug.getNativeHeapAllocatedSize() / 1e5) / 10.0,
            "pssMb" to runCatching { val mi = android.os.Debug.MemoryInfo(); android.os.Debug.getMemoryInfo(mi); Math.round(mi.totalPss / 102.4) / 10.0 }.getOrNull(),
            "horizonsKept" to Gnss.horizonsKept,
        )
    }

    /** The turn-around clock's terrain day for the same point and day, beside the view's (`compare=1`). */
    private fun compare(app: DystopoApp, h: Gnss.HorizonState?, lat: Double, lon: Double, sun: HorizonData.SunDay): Map<String, Any?> {
        val pLat = h?.profile?.lat ?: lat
        val pLon = h?.profile?.lon ?: lon
        val at = sun.sun.terrain.flat.noonMs
        val until = SystemClock.elapsedRealtime() + 90_000
        var t = app.tiles.shade.terrainAt(pLat, pLon, at)
        while (t == null && SystemClock.elapsedRealtime() < until) {
            Thread.sleep(250)
            t = app.tiles.shade.terrainAt(pLat, pLon, at)
        }
        val d = t?.day
        return linkedMapOf(
            "answered" to (t != null), "noData" to t?.noData, "terrainSunriseMs" to d?.sunriseMs, "terrainSunsetMs" to d?.sunsetMs,
            "sunriseAgrees" to (d != null && d.sunriseMs == sun.sun.terrain.sunriseMs),
            "sunsetAgrees" to (d != null && d.sunsetMs == sun.sun.terrain.sunsetMs),
            "sunsetDifferenceMs" to if (d?.sunsetMs != null && sun.sun.terrain.sunsetMs != null) d.sunsetMs!! - sun.sun.terrain.sunsetMs!! else null,
        )
    }
}
