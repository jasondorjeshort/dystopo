package io.github.jasondorjeshort.dystopo.app.panorama

import android.os.SystemClock
import io.github.jasondorjeshort.dystopo.app.AppSettings
import io.github.jasondorjeshort.dystopo.app.DystopoApp
import io.github.jasondorjeshort.dystopo.app.Request
import io.github.jasondorjeshort.dystopo.app.Response
import io.github.jasondorjeshort.dystopo.app.SettingsRoutes
import io.github.jasondorjeshort.dystopo.app.camera.CameraBackdrop
import io.github.jasondorjeshort.dystopo.app.camera.CameraPermission
import androidx.compose.ui.graphics.asImageBitmap
import io.github.jasondorjeshort.dystopo.app.controls.ViewSwitch
import io.github.jasondorjeshort.dystopo.app.gnss.Gnss
import io.github.jasondorjeshort.dystopo.app.horizon.HorizonUi
import io.github.jasondorjeshort.dystopo.dem.PeakView
import io.github.jasondorjeshort.dystopo.horizon.HorizonPlace
import io.github.jasondorjeshort.dystopo.horizon.PanoramaAim
import io.github.jasondorjeshort.dystopo.horizon.PanoramaOverlays
import io.github.jasondorjeshort.dystopo.horizon.SkyView

/**
 * T326: the Panorama's debug routes (debug builds, behind the loopback token). The switch's `POST /horizon/switch?to=panorama`
 * is `HorizonRoutes`'; the place, a pick and "Back to here" are the Horizon view's routes too (`POST /horizon/ui?lat=&lon=`,
 * `back=1`; `POST /horizon?viewFrom=`), which act on the one open state (`HorizonUi`).
 * - `GET /panorama`: `open` (the Panorama showing), `showing` (`map`, `horizon` or `panorama`), `aim` (`bearingDeg`,
 *   `tiltDeg`, `fovDeg`, `opening`: where the opening's bearing came from, `peak`, `heading`, `heading-late`, `north`, T426 `heading-rotated`),
 *   `plot` (`rectPx` in the Compose root, `widthPx`, `heightPx`, `dp`, `widthDp`, `heightDp`, `levelY` (px from the plot's
 *   top, null off the view), `zoomButtonsPx` (in the Compose root, as `rectPx`)), `drawn` (the
 *   layout, the place line, the layers, the steps wanted; T429: `placeNote`, `position`), `place` (`point`, `placeLine`;
 *   T429: `note`, the line on a coarse or old fix, and `position`, `lat`, `lon`, `provider` of the one position), `range` (`viewRangeKm`),
 *   `names` (T514: `level`, `layouts` made since the app started, `layoutMs` the last one's, `layout` the place's
 *   (`names`, `considered`, `noRoom`, `ms`, `carried`: the state came from the fix's place before, `keys`) and `shown`, each
 *   name on the frame: `name`, `x`, `y`, `markX`, `markY`, `dominant`, `distanceKm`, `bearingDeg`, `angleDeg`, `leader`, `box`),
 *   `leftOut` (`name`, `reason`: `behind the viewer`, `off the view`, `no room`), `dominant` and `closest` (the candidates'),
 *   `tape` (`tickStepDeg`, `labelStepDeg`, `labels`), `work` (the place's terrain: `tiles`, `bytes`, `network` (T340: the
 *   online source gave cells), `ms`, `demPacks`, T340's merged read: `text`, `maps`, `online`, `complete`, `cells`,
 *   `missing`; `sweeps` done with `stepDeg`, `samples`, `ms`, `atMs`; `pending`; `peaks`; T469: `observer`, the observer's
 *   ground as `GET /horizon`'s `horizon.observer`, under the summit rule at a chosen point), T340: `waiting` (the plot's
 *   line while it has no skyline) and `peaksLine` (the Peaks section's first line),
 *   `kept` (the places kept, at most two), T415: `pacing` (`fixPlaces` made for the moving fix, `held` (frames a new place
 *   waited out the interval), `standIns` (frames the place drawn stood in while the next was read and swept: the view never
 *   clears), `lastPlaceMs`, `intervalMs`, `thresholdM`, `sweepsRun`, `kept`), `sceneMs` (`last`, `max`, `builds`, `offMain`), `firstSkylineMs` (from the
 *   opening to the first skyline drawn), `gnss` (`held`). `wait=<ms>` waits until the plot has drawn the step the zoom
 *   asks for and the peaks are tested (T340: or the place has no terrain and says why), or that long. T327: `layers` (what the Sun, Satellites and Flights drew through the
 *   lens: `sun` (`pathSamples`, `pathOnView`, `hourMarks`, `hoursOnView`, `nowAltDeg`, `nowAzDeg`, `nowDrawn`, `nowPx`),
 *   `satellites` (`listed`, `onView`, `ids`), `flights` (`listed`, `onView`, `names`, `hollow`, `emergency`, `tailPoints`,
 *   `credit`, `picked`, `aircraft`: hex, label, bearing and elevation of each listed); a layer that is off is absent), `buttons` and `disabledButtons` in `drawn`, `target` (`kind`,
 *   `id`, `name`, `elDeg`, `azDeg`, `onView`, `x`, `y` in the plot (px) while on the view, `third`: `left`, `middle` or
 *   `right` third of the plot's width), `arrow` (`side`, `degrees`, `text`, `x`, `y` (the edge point, plot px), `rectPx`
 *   in the Compose root), `turns` (`done`, `last`: the target, the turn's degrees and the aim it ended at), `sunAt` (the
 *   debug instant the Sun layer is drawn for, or null for the clock), `aircraftOwners` (the flights' poller's owners).
 * - `POST /panorama`: `open=1` (the switch's "Panorama", as a tap: from the map at the map's selection) or `open=0` (its
 *   "Map"); `bearing=`, `tilt=`, `fov=` set the aim (wrapped and held to its limits); `drag=dx,dy` (px) a drag through the
 *   aim, in `steps=` frames (default 1, at most 200) held as one gesture (the names keep their offsets until it ends; the
 *   scene's cost is counted from its start); `pinch=<factor>` about the plot's centre; `zoom=in|out` a button's press;
 *   `select=<peak name>|none` picks a candidate as a tap on its name does; then answers `GET /panorama` (with `wait`).
 *   T327: `target=<kind>:<name>` makes it the target as a tap on its row does and turns the view to it (`peak:<name>`,
 *   `sun`, `flight:<hex or label>`, `satellite:<id or "GPS 12">`); `target=none` lets the target and its pick go;
 *   `arrow=1` taps the edge arrow (409 when none stands); `back=1` presses Back once; `sunAt=<ISO instant, e.g.
 *   2026-06-21T20:00:00Z>|none` sets the instant the Sun layer is drawn for (the clock otherwise; `POST /horizon`'s `date=`
 *   sets only the day, and only the Horizon view's).
 * - T330 (Follow): `GET` adds `steering`, `following`, `attitude`, `resting`, `aimFollow`, `followButton`, `keepScreenOn`,
 *   `compass`, `frames`; `POST` adds `steering=drag|follow`, `attitude=`, `attitudeQ=`, `attitudeNoise=`, `attitudeRate=`
 *   ([attitude]).
 * - T331: `GET` adds `correctionDeg` (the heading correction, degrees, positive east; null: none), `correction` (`line`,
 *   `changes`, `rectPx` and `resetPx` of the line's plate and its Reset in the Compose root), `hint` (the weak-compass
 *   line: `shown`, `text`, `status` read, `simulatedStatus`, `lowForMs`, `rectPx`) and `arrow.clickable` (false in Follow:
 *   a sign). `POST` adds `correction=<deg>|none` (sets it while following, 409 in Drag; `none` is Reset),
 *   `compassStatus=<0..3>|none` (a simulated accuracy status for the weak-compass rule; `none` reads the sensor's again);
 *   in Follow `drag=` is the heading correction along the level line as a finger's, and `arrow=1` answers 409 (no tap).
 * - T351 (the lens fills the window): `GET` adds `overlays` (`boxes`: each overlay's box as `PanoramaOverlays` placed it,
 *   in the Compose root, px, by key: `tape`, `switch`, `layers`, `list`, `place`, `picked`, `hint`, `zoomIn`, `zoomOut`,
 *   `follow`, `credit`, `correction`, `arrow`, those shown; `overlap`: the first two that overlap, or null; `free`: the band
 *   between the upper and the lower overlays; `plotIsWindow`: the plot's size in dp equals the window's), `layersOpen` and
 *   `layersPx` (the layers' panel); `drawn.plotDp` equals `drawn.windowDp`. `listPx` and `headingScrolls` are gone with
 *   the pane. `POST` adds `layers=1|0` (the Layers button: the panel open or closed).
 * - T426 (always wide): `GET` adds `orientation` (`holding`: the Panorama holds the activity's orientation to the sensor's,
 *   `requested`: the activity's requested orientation now, `previous`: the request put back on leaving,
 *   `displayRotationDeg`); `PanoramaOrientation`.
 * - T497 (ADR 0083 pass 1, `0083-passes-and-debug-surface.md`): `GET` adds `backdrop` (`on`, the per-device value;
 *   `showing`, the camera's look and field of view in force; `permission`: `granted`, `denied`, `blocked` or `unasked`;
 *   `bound`, the provider's `isBound` for the backdrop's use case, never a flag; `kind` `camera` or `still` and `still`, the
 *   file; `cameraId`, `frames` (frames arrived, counted on the session), `frozen`, `binds`, `unbinds`; `streamPx` and
 *   `streamRotationDeg` (the stream in the sensor's orientation, its turn to the display), `shownPx`; `viewPx` (the plot's
 *   box) and `previewPx` (the image fitted in it), each `rectPx` in the Compose root with its `centrePx`; `imageShare`,
 *   the share of the box the image covers; `fovDeg` `sensor`, `stream`, `shown` (across and down as shown) and `box` (the
 *   drawing's angle across the box); `source` `intrinsics`, `characteristics`, `fallback` or `override`;
 *   `overrideAcrossDeg`; `camera` (the bound camera's `id`, `hardwareLevel`, `focalLengthsMm`, `sensorMm`, `pixelArray`,
 *   `activeArray`, `intrinsics`, `sensorOrientationDeg`); `filter` (the attitude filter's `restDeg`, `restMs`, `lagMs`,
 *   `stillLagMs` in force); `error`, why the backdrop is absent or unbound (for a blocked permission the `adb shell pm grant`
 *   line); `line` (`ask`, `blocked`, `frozen` or null), `linePx`, `buttonPx`) and `heading` (the compass audit's fields:
 *   `declinationApplied` and `declinationNull`, `correctionDeg`, `rawMagneticAzimuthDeg`, the raw sample's bearing before
 *   the declination, and `source`, `rotationVector` or the geomagnetic fallback). `POST` adds `backdrop=camera|none|<file>`
 *   (the camera on; off, the still and the freeze let go; or a still in place of the camera: a PNG or JPEG the app can read,
 *   an absolute path or a name in its external files folder, with `backdropFov=`), `backdropFov=<deg>|none` (the still's
 *   angle across its width, or on the camera the override across the stream's width, source `override`), `freeze=1|0`
 *   (409 unless the camera's look shows), `filterRest=<deg>` and `filterLagMs=<ms>` (the filter's rest and its lag while
 *   turning). While the camera's look shows, `fov=`, `zoom=` and `pinch=` answer 409 with the reason.
 * - T500 (ADR 0083 pass 0, "1x"): `GET` adds `oneX` (`shown`, whether "1x" stands beside Zoom in, and `buttonPx` in the
 *   Compose root; `presses` and `last`, the last press's `cameraId`, `beforeDeg`, `arcDeg`, `fovDeg` after it, `sideways`,
 *   `aspect`, `source`; `now`, the arc a press takes now: `cameraId` (the first back camera listed), `displayRotationDeg`,
 *   `sideways`, `aspect` (the sensor's own, `4:3` or `16:9`), `acrossDeg` and `downDeg` (across the display's width and
 *   down it), `fovDeg` (held to 10 to 100), `source` (`intrinsics`, `characteristics` or `fallback`); `fallbackDeg`;
 *   `cameras`, each back camera as `backdrop.camera` plus `zoomRatioRange`, `keysNeedingPermission` (of the keys the arc
 *   reads), `main`, `ownAspect` and `arcs`, by aspect, `upright` and `sideways` as [across, down] degrees with its
 *   `source`), and `overlays.boxes.oneX`. `POST` adds `oneX=1`, a press of "1x" (409 while the camera's look shows or
 *   while "1x" does not stand).
 * - T546 (ADR 0087, water): `GET` adds `water` (`SkyWater.json`): `on`, `classes` (`water` or `all`), `reason` (`off`,
 *   `waiting`, `none`: none in sight, `noMap`: no tile where the rises fall, null with spans), `spans`, `spansByClass`,
 *   `nearestKmByClass`, `farthestKmByClass`, `drawn` (quads drawn on the last frame) and `quadsOnView`, `straightDown` (T604: the
 *   bearings whose water runs from straight down), `aboveEye` (T623: the rises above the eye read as land), `rangeKm`, `record`
 *   (`stepDeg`, `bins`, `rises`, `candidates`, `bytes`), `ms` (`total`, `lookup` the lookups and the merge with the tiles'
 *   first reads, `read`, `decode`, `afterRead`: the rest, ADR 0087's line `lineMs` 300), `along` (the lookups of water since
 *   the sample before and the rises they made water), `tiles` (`read`, `missing`, `lookups`, `withoutTile`), `sources` (the
 *   maps and areas that answered: `name`, `kind`), `zooms` (each read zoom to its band's edge), `purpose`, `aloft`, `tint`
 *   (the table and the ramp in force: `fade`, `power`, `table` by class `rgb` and `opacity`, `default`). `POST` adds
 *   `water=1|0` (the layer in both views; T548's setting takes it over), `classes=all|water` and `tint=<class|water>:rrggbb[@opacity],fade:<0..1>,power:<x>|reset`
 *   (debug only, no rebuild: e.g. `tint=water:3a78c2@0.9,fade:0.4`).
 * - T534: `firstFrames`, the frames in the first 3 s after the view came on screen, as `GET /horizon` `drawn.firstFrames`.
 * - T532 (ADR 0085 stage 2, the height): `work.height` (`altM` the altitude it stands at, null on the ground; `aboveGroundM`,
 *   `aloft`, `landKm` how far the land is swept, `namesKm`, `capped` while the far land is still being read, `capMs` when the
 *   cap bit, `capAtMs` the cap); `pacing.capped` (how often it bit), `pacing.capMs`, `pacing.farHold`. `wait=` waits for the
 *   far land. `POST` adds `farHold=1|0`: the far window waits unread, so the cap bites and its line can be shown.
 */
object PanoramaRoutes {
    fun handle(app: DystopoApp, r: Request): Response? {
        if (r.path != "/panorama") return null
        return when (r.method) {
            "GET" -> answer(app, r)
            "POST" -> post(app, r)
            else -> null
        }
    }

    private fun bad(msg: String) = Response.json(mapOf("error" to msg), 400)

    private fun post(app: DystopoApp, r: Request): Response {
        val q = r.query
        backdrop(app, q)?.let { return it } // T497
        q["open"]?.let { v ->
            val to = when (v) {
                "1", "true" -> SkyView.PANORAMA
                "0", "false" -> SkyView.MAP
                else -> return bad("open must be 1 or 0")
            }
            app.map.onMain { ViewSwitch.select(to) }
            val until = SystemClock.elapsedRealtime() + 10_000
            while (to == SkyView.PANORAMA && !app.map.onMain { HorizonUi.open } && SystemClock.elapsedRealtime() < until) Thread.sleep(100)
            Thread.sleep(600)
        }
        fun num(key: String): Double? = q[key]?.let { it.toDoubleOrNull()?.takeIf { v -> v.isFinite() } ?: return null }
        for (k in listOf("bearing", "tilt", "fov", "pinch")) if (q.containsKey(k) && num(k) == null) return bad("$k must be a number")
        q["farHold"]?.let { v -> PanoramaData.farHold = when (v) { "1" -> true; "0" -> false; else -> return bad("farHold must be 1 or 0") } } // T532
        val bearing = num("bearing")
        val tilt = num("tilt")
        val fov = num("fov")
        val pinch = num("pinch")?.also { if (it <= 0) return bad("pinch must be a positive factor") }
        val drag = q["drag"]?.let { s ->
            val p = s.split(",").map { it.trim().toDoubleOrNull() }
            if (p.size != 2 || p.any { it == null }) return bad("drag must be dx,dy in px")
            p[0]!! to p[1]!!
        }
        val steps = q["steps"]?.let { it.toIntOrNull()?.takeIf { n -> n in 1..200 } ?: return bad("steps must be 1 to 200") } ?: 1
        val zoom = q["zoom"]?.let {
            when (it) { "in" -> true; "out" -> false; else -> return bad("zoom must be in or out") }
        }
        // T497 (ADR 0083 item 6): no zoom while the camera's image sets the field of view.
        val oneX = q["oneX"]?.let { if (it == "1") true else return bad("oneX must be 1") } // T500
        if ((fov != null || pinch != null || zoom != null || oneX != null) && app.map.onMain { PanoramaCamera.showing }) {
            return Response.json(mapOf("error" to "the camera is on: its image sets the field of view (no fov=, zoom=, pinch= or oneX=); backdrop=none turns it off"), 409)
        }
        if ((bearing != null || tilt != null || fov != null || drag != null || pinch != null || zoom != null) && !waitAim(app)) {
            return Response.json(mapOf("error" to "the Panorama is not open (or its plot has no size yet)"), 409)
        }
        if (bearing != null || tilt != null || fov != null) app.map.onMain {
            PanoramaUi.steer { a, _ ->
                // T330: in Follow the phone aims; only the field of view is set.
                if (a.follow) return@steer a.copy(fovDeg = (fov ?: a.fovDeg).coerceIn(PanoramaAim.MIN_FOV_DEG, PanoramaAim.MAX_FOV_DEG))
                PanoramaAim(
                    PanoramaAim.wrapDeg(bearing ?: a.bearingDeg), (tilt ?: a.tiltDeg).coerceIn(PanoramaAim.MIN_TILT_DEG, PanoramaAim.MAX_TILT_DEG),
                    (fov ?: a.fovDeg).coerceIn(PanoramaAim.MIN_FOV_DEG, PanoramaAim.MAX_FOV_DEG),
                )
            }
        }
        pinch?.let { f -> app.map.onMain { PanoramaUi.steer { a, (w, h, _) -> a.pinch(f, w / 2, h / 2, w, h) } } }
        zoom?.let { inward -> app.map.onMain { PanoramaUi.steer { a, (w, h, _) -> a.zoom(inward, w, h) } } }
        if (oneX != null) { // T500: a press of "1x", as the tap
            if (!waitAim(app)) return Response.json(mapOf("error" to "the Panorama is not open (or its plot has no size yet)"), 409)
            val ok = app.map.onMain {
                if (PanoramaUi.overlays?.get(PanoramaOverlays.Item.ONE_X) == null) false else { PanoramaOneX.press(app); true }
            }
            if (!ok) return Response.json(mapOf("error" to "\"1x\" does not stand (it stands beside the zoom buttons, which leave while the camera is on)"), 409)
        }
        drag?.let { (dx, dy) ->
            app.map.onMain { PanoramaUi.resetSceneCost(); PanoramaUi.gesturing = true }
            for (i in 0 until steps) {
                app.map.onMain {
                    // T331: in Follow a drag is the heading correction (choice (f)), as the finger's.
                    if (PanoramaUi.aim?.follow == true) PanoramaFollow.dragBy(dx / steps, dy / steps)
                    else PanoramaUi.steer { a, (w, _, _) -> a.drag(dx / steps, dy / steps, w) }
                }
                Thread.sleep(34) // about two frames: each step is drawn
            }
            app.map.onMain { PanoramaUi.gesturing = false }
        }
        q["sunAt"]?.let { v ->
            val ms = if (v == "none") null else runCatching { java.time.Instant.parse(v).toEpochMilli() }.getOrNull() ?: return bad("sunAt must be an ISO instant (2026-06-21T20:00:00Z) or none")
            app.map.onMain { PanoramaUi.sunAtMs = ms }
        }
        q["target"]?.let { v ->
            if (!waitAim(app)) return Response.json(mapOf("error" to "the Panorama is not open (or its plot has no size yet)"), 409)
            val err = app.map.onMain { target(v) }
            if (err != null) return bad(err)
            Thread.sleep(PanoramaUi.TURN_MS + 300)
        }
        if (q["arrow"] == "1") {
            if (!app.map.onMain { PanoramaUi.arrow != null }) return Response.json(mapOf("error" to "no edge arrow stands"), 409)
            // T331 (choice (i)): in Follow the arrow is a sign, with no tap.
            if (!app.map.onMain { PanoramaUi.arrowClickable }) return Response.json(mapOf("error" to "the edge arrow is a sign while following the phone (no tap)"), 409)
            app.map.onMain { PanoramaUi.turnToTarget() }
            Thread.sleep(PanoramaUi.TURN_MS + 300)
        }
        // T330
        q["steering"]?.let { v ->
            val to = PanoramaSteering.of(v) ?: return bad("steering must be drag or follow")
            SettingsRoutes(app).apply(SettingsRoutes.Parsed.Ok.of(AppSettings.PANORAMA_STEERING, to))
            app.map.onMain { io.github.jasondorjeshort.dystopo.app.SettingsUi.revision++ }
            Thread.sleep(300)
        }
        attitude(app, q)?.let { return it }
        // end T330
        // T331
        q["compassStatus"]?.let { v ->
            val s = if (v == "none") null else v.toIntOrNull()?.takeIf { it in 0..3 } ?: return bad("compassStatus must be 0 to 3 or none")
            app.map.onMain { PanoramaFollow.simulatedStatus = s; PanoramaFollow.evaluateHint() }
        }
        q["correction"]?.let { v ->
            val deg = if (v == "none") null else v.toDoubleOrNull()?.takeIf { it.isFinite() } ?: return bad("correction must be degrees (positive east) or none")
            if (!waitAim(app)) return Response.json(mapOf("error" to "the Panorama is not open (or its plot has no size yet)"), 409)
            val ok = app.map.onMain {
                if (deg == null) { PanoramaFollow.correct(PanoramaCorrection.Reset); true }
                else if (!PanoramaFollow.following) false
                else { PanoramaFollow.correct(PanoramaCorrection.Set(deg)); true }
            }
            if (!ok) return Response.json(mapOf("error" to "a correction stands only while the view follows the phone (steering=follow)"), 409)
        }
        // end T331
        // T351: the Layers button's tap (open or close the layers' panel).
        q["layers"]?.let { v ->
            val open = when (v) { "1", "true" -> true; "0", "false" -> false; else -> return bad("layers must be 1 or 0") }
            if (!waitAim(app)) return Response.json(mapOf("error" to "the Panorama is not open (or its plot has no size yet)"), 409)
            app.map.onMain { PanoramaUi.layersOpen = open }
        }
        if (q["back"] == "1") app.map.onMain { (app.map.activity as? androidx.activity.ComponentActivity)?.onBackPressedDispatcher?.onBackPressed() }
        q["select"]?.let { name ->
            app.map.onMain {
                val cands = PanoramaData.kept.firstOrNull()?.peaks?.candidates.orEmpty()
                HorizonUi.selected = if (name == "none") null else cands.firstOrNull { it.peak.name.equals(name, ignoreCase = true) }?.let { HorizonUi.keyOf(it) }
            }
        }
        // T546
        water(q)?.let { return it }
        // end T546
        Thread.sleep(400)
        return answer(app, r)
    }

    // T546
    /**
     * T546 (ADR 0087 items 8 and 9, debug only): `water=1|0` (the layer in both views, the switch T548's setting writes),
     * `classes=all|water` (land cover decoded and drawn too, or water alone) and `tint=` (`SkyWater.parseTint`: the table's
     * colours and opacities and the ramp at run time, `reset` the defaults); null, or the refusal.
     */
    private fun water(q: Map<String, String>): Response? {
        val sw = io.github.jasondorjeshort.dystopo.app.horizon.SkyWater
        val on = q["water"]?.let { when (it) { "1", "true" -> true; "0", "false" -> false; else -> return bad("water must be 1 or 0") } }
        val all = q["classes"]?.let { when (it) { "all" -> true; "water" -> false; else -> return bad("classes must be all or water") } }
        val tint = q["tint"]?.let { sw.parseTint(it) ?: return bad("tint must be class:rrggbb[@opacity], water:rrggbb[@opacity], fade:<0..1>, power:<0.1..5>, comma-separated, or reset") }
        if (on == null && all == null && tint == null) return null
        on?.let { sw.on = it }
        all?.let { sw.landCover = it }
        tint?.let { sw.setTints(it) }
        sw.changed()
        Thread.sleep(300)
        return null
    }
    // end T546

    // T497
    /** T497: `backdrop=`, `backdropFov=`, `freeze=`, `filterRest=`, `filterLagMs=` (the object's KDoc); null, or the refusal. */
    private fun backdrop(app: DystopoApp, q: Map<String, String>): Response? {
        val fovArg = q["backdropFov"]?.let { v ->
            if (v == "none") Double.NaN else v.toDoubleOrNull()?.takeIf { it.isFinite() && it > 1 && it < 170 } ?: return bad("backdropFov must be degrees (1 to 170) or none")
        }
        val rest = q["filterRest"]?.let { it.toDoubleOrNull()?.takeIf { v -> v.isFinite() && v in 0.0..10.0 } ?: return bad("filterRest must be 0 to 10 degrees") }
        val lag = q["filterLagMs"]?.let { it.toDoubleOrNull()?.takeIf { v -> v.isFinite() && v > 0 && v <= 2000 } ?: return bad("filterLagMs must be above 0 and at most 2000 ms") }
        if (rest != null || lag != null) PanoramaFollow.filterParams = PanoramaFollow.filterParams.let { p -> p.copy(restDeg = rest ?: p.restDeg, lagMs = lag ?: p.lagMs) }
        q["backdrop"]?.let { v ->
            when (v) {
                "camera" -> app.map.onMain { CameraBackdrop.still = null; CameraBackdrop.on = true }
                "none" -> app.map.onMain {
                    if (CameraBackdrop.frozen) PanoramaCamera.freeze(false)
                    CameraBackdrop.still = null
                    CameraBackdrop.on = false
                }
                else -> {
                    val across = fovArg?.takeIf { !it.isNaN() } ?: return bad("a still needs backdropFov=<degrees across its width>")
                    val f = java.io.File(v).let { if (it.isAbsolute) it else java.io.File(app.getExternalFilesDir(null), v) }
                    val bmp = android.graphics.BitmapFactory.decodeFile(f.path) ?: return bad("backdrop: cannot read a picture at ${f.path}")
                    app.map.onMain {
                        if (CameraBackdrop.frozen) PanoramaCamera.freeze(false)
                        CameraBackdrop.still = CameraBackdrop.Still(bmp.asImageBitmap(), across, f.path)
                        CameraBackdrop.on = true
                    }
                }
            }
            Thread.sleep(1200) // the bind (or the still) and its first frames
        }
        if (fovArg != null && q["backdrop"].let { it == null || it == "camera" }) app.map.onMain {
            val still = CameraBackdrop.still
            if (still != null && !fovArg.isNaN()) CameraBackdrop.still = CameraBackdrop.Still(still.bitmap, fovArg, still.file)
            else if (still == null) CameraBackdrop.overrideAcrossDeg = fovArg.takeIf { !it.isNaN() }
        }
        q["freeze"]?.let { v ->
            val on = when (v) { "1", "true" -> true; "0", "false" -> false; else -> return bad("freeze must be 1 or 0") }
            val ok = app.map.onMain { PanoramaCamera.showing.also { if (it && CameraBackdrop.frozen != on) PanoramaCamera.freeze(on) } }
            if (!ok) return Response.json(mapOf("error" to "the camera's look is not showing (backdrop=camera or <file> while following): ${PanoramaCamera.why}"), 409)
        }
        return null
    }
    // end T497

    // T330
    /**
     * T330: `attitude=<bearing>,<tilt>,<roll>|none` (a simulated attitude, true bearing), `attitudeQ=<x,y,z,w>` (a raw
     * rotation vector, as the sensor gives it), `attitudeNoise=<deg>` (a jitter on each simulated sample; alone, it changes
     * the attitude simulated now) and `attitudeRate=<deg/s>` (a steady turn about the vertical). Null, or the refusal.
     */
    private fun attitude(app: DystopoApp, q: Map<String, String>): Response? {
        val noise = q["attitudeNoise"]?.let { it.toDoubleOrNull()?.takeIf { v -> v.isFinite() && v in 0.0..30.0 } ?: return bad("attitudeNoise must be 0 to 30 degrees") }
        val rate = q["attitudeRate"]?.let { it.toDoubleOrNull()?.takeIf { v -> v.isFinite() && kotlin.math.abs(v) <= 720 } ?: return bad("attitudeRate must be -720 to 720 degrees a second") }
        val now = PanoramaFollow.simulated
        val sim: PanoramaFollow.Sim? = when {
            q["attitude"] == "none" -> null
            q["attitude"] != null -> {
                val p = q["attitude"]!!.split(",").map { it.trim().toDoubleOrNull()?.takeIf { v -> v.isFinite() } }
                if (p.size != 3 || p.any { it == null }) return bad("attitude must be bearing,tilt,roll in degrees, or none")
                if (p[1]!! !in -90.0..90.0) return bad("attitude's tilt must be -90 to 90")
                PanoramaFollow.Sim(null, p[0]!!, p[1]!!, p[2]!!, noise ?: now?.noiseDeg ?: 0.0, rate ?: 0.0)
            }
            q["attitudeQ"] != null -> {
                val v = q["attitudeQ"]!!.split(",").map { it.trim().toDoubleOrNull() ?: Double.NaN }.toDoubleArray()
                val quat = io.github.jasondorjeshort.dystopo.horizon.PhoneAttitude.quat(v) ?: return bad("attitudeQ must be x,y,z[,w] making a rotation")
                PanoramaFollow.Sim(quat, 0.0, 0.0, 0.0, noise ?: now?.noiseDeg ?: 0.0, 0.0)
            }
            noise != null || rate != null -> now?.let {
                if (rate != null && it.q == null) {
                    // A steady turn starts from the bearing the simulation has reached.
                    val t = (SystemClock.elapsedRealtime() - it.startMs) / 1000.0
                    it.copy(bearingDeg = it.bearingDeg + it.rateDegS * t, rateDegS = rate, noiseDeg = noise ?: it.noiseDeg, startMs = SystemClock.elapsedRealtime())
                } else it.copy(noiseDeg = noise ?: it.noiseDeg)
            } ?: return bad("no simulated attitude to change: set attitude= or attitudeQ= first")
            else -> return null
        }
        app.map.onMain { PanoramaFollow.simulate(sim) }
        Thread.sleep(600) // the filter's settling (its still time constant is 300 ms)
        return null
    }
    // end T330

    /** T327: `target=<kind>:<name>` on the main thread: null, or why not. */
    private fun target(v: String): String? {
        if (v == "none") {
            PanoramaUi.apply(PanoramaTargets.LetGo)
            return null
        }
        val kind = TargetKind.of(v.substringBefore(':')) ?: return "target must be peak:<name>, sun, flight:<hex or label>, satellite:<id or name>, or none"
        val name = v.substringAfter(':', "").trim()
        when (kind) {
            TargetKind.PEAK -> {
                val p = PanoramaData.kept.firstOrNull()?.peaks?.candidates.orEmpty().firstOrNull { it.peak.name.equals(name, ignoreCase = true) } ?: return "no candidate peak named $name"
                // As a tap on its row: picked (the target follows the pick); a peak already picked is turned to again.
                if (PanoramaUi.targets.target?.id == HorizonUi.keyOf(p)) PanoramaUi.turnToTarget()
                else PanoramaUi.apply(PanoramaTargets.PeakPicked(HorizonUi.keyOf(p), p.peak.name))
            }
            TargetKind.SUN -> {
                val pos = HorizonPlace.source(HorizonUi.point, Gnss.position()?.latitude, Gnss.position()?.longitude) ?: return "no position"
                val s = io.github.jasondorjeshort.dystopo.nav.Sun.position(pos.first, pos.second, PanoramaUi.sunAtMs ?: System.currentTimeMillis())
                if (PanoramaUi.targets.target?.kind == TargetKind.SUN) PanoramaUi.turnToTarget()
                else PanoramaUi.apply(PanoramaTargets.SunTapped(io.github.jasondorjeshort.dystopo.app.horizon.HorizonText.sunUp(s.apparentAltitudeDeg, PanoramaData.kept.firstOrNull()?.state?.profile?.angleAt(s.azimuthDeg)))) // T533
            }
            TargetKind.FLIGHT -> {
                val a = io.github.jasondorjeshort.dystopo.app.aircraft.AircraftPoller.view.value.aircraft.firstOrNull { it.hex.equals(name, ignoreCase = true) }
                val hex = a?.hex ?: PanoramaUi.flightMarks.firstOrNull { it.label.equals(name, ignoreCase = true) }?.hex ?: return "no flight $name"
                PanoramaUi.apply(PanoramaTargets.FlightPicked(hex, PanoramaUi.flightMarks.firstOrNull { it.hex == hex }?.label))
            }
            TargetKind.SATELLITE -> {
                val s = Gnss.satellites.firstOrNull { it.id.equals(name, ignoreCase = true) || io.github.jasondorjeshort.dystopo.app.horizon.HorizonText.satelliteName(it).equals(name, ignoreCase = true) } ?: return "no satellite $name"
                if (PanoramaUi.targets.target?.id == s.id) PanoramaUi.turnToTarget()
                else PanoramaUi.apply(PanoramaTargets.SatelliteTapped(s.id, io.github.jasondorjeshort.dystopo.app.horizon.HorizonText.satelliteName(s)))
            }
        }
        return null
    }

    /** Waits (up to 5 s) for the aim at opening; false when the Panorama is not open. */
    private fun waitAim(app: DystopoApp): Boolean {
        val until = SystemClock.elapsedRealtime() + 5_000
        while (SystemClock.elapsedRealtime() < until) {
            if (app.map.onMain { HorizonUi.open && HorizonUi.view == SkyView.PANORAMA && PanoramaUi.aim != null }) return true
            Thread.sleep(100)
        }
        return false
    }

    private fun r1(v: Double) = Math.round(v * 10) / 10.0
    private fun r2(v: Double) = Math.round(v * 100) / 100.0

    private fun answer(app: DystopoApp, r: Request): Response {
        val wait = r.query["wait"]?.let { it.toLongOrNull()?.coerceIn(0, 300_000) ?: return bad("wait must be ms") } ?: 0L
        val until = SystemClock.elapsedRealtime() + wait
        while (wait > 0 && SystemClock.elapsedRealtime() < until) {
            val ready = app.map.onMain {
                val place = PanoramaData.kept.firstOrNull()
                val s = PanoramaUi.scene
                HorizonUi.open && HorizonUi.view == SkyView.PANORAMA && place != null && place.pending.isEmpty() && (!place.capped || PanoramaData.farHold) && // T532: the far land too, unless it is held
                    place.rangeM == AppSettings.viewRangeKm * 1000.0 && (
                        place.reason != null || // T340: no terrain, its sentence said: nothing more to wait for
                            s != null && place.skylines.isNotEmpty() && place.peaks != null && (PanoramaUi.wanted.all { place.skylines.containsKey(it) } || place.altM != null && PanoramaUi.wanted.minOrNull()?.let { place.skylines.containsKey(it) } == true) && // T532: at an altitude the coarse step may be skipped
                            place.finest === place.skylines[place.skylines.keys.min()]
                        )
            }
            if (ready) {
                Thread.sleep(500) // the frame that draws the finest step and the names on it
                break
            }
            Thread.sleep(150)
        }
        return Response.json(app.map.onMain { json() })
    }

    private fun json(): Map<String, Any?> {
        val aim = PanoramaUi.aim
        val scene = PanoramaUi.scene
        val size = PanoramaUi.plotSize
        val place = PanoramaData.kept.firstOrNull()
        val fix = Gnss.position()
        val point = HorizonUi.point
        val line = io.github.jasondorjeshort.dystopo.app.horizon.ViewLocationHolder.line(fix, AppSettings.units, io.github.jasondorjeshort.dystopo.app.Position.note(), AppSettings.horizonLayers.effective(AppSettings.AIRCRAFT.value).flights, io.github.jasondorjeshort.dystopo.app.horizon.HorizonData.radiusNm(AppSettings.skyRange), landM = PanoramaData.landShortM(place)) // T429; T531: the view's own line; T532
        val ranked = place?.peaks?.ranked.orEmpty()
        val open = HorizonUi.open && HorizonUi.view == SkyView.PANORAMA
        return linkedMapOf(
            "open" to open, "showing" to ViewSwitch.showing.key,
            "aim" to aim?.let { a -> linkedMapOf("bearingDeg" to r1(a.bearingDeg), "tiltDeg" to r2(a.tiltDeg), "fovDeg" to r2(a.fovDeg), "opening" to PanoramaUi.openingSource) },
            "plot" to size?.let { (w, h, dp) ->
                linkedMapOf(
                    "rectPx" to PanoramaUi.plotPx, "widthPx" to w, "heightPx" to h, "dp" to dp,
                    "widthDp" to Math.round(w / dp), "heightDp" to Math.round(h / dp),
                    "levelY" to scene?.level?.let { r1(it[1]) },
                    // In the Compose root, as rectPx and the other rectangles.
                    // T351: the overlays' rule's zoom buttons (lifted above the switch when it reaches under them).
                    "zoomButtonsPx" to PanoramaUi.plotPx?.let { r ->
                        listOfNotNull(PanoramaUi.overlays?.get(PanoramaOverlays.Item.ZOOM_IN), PanoramaUi.overlays?.get(PanoramaOverlays.Item.ZOOM_OUT))
                            .map { b -> listOf(b.left + r[0], b.top + r[1], b.right + r[0], b.bottom + r[1]).map { Math.round(it) } }
                    },
                )
            },
            "switchPx" to PanoramaUi.switchPx,
            // T351: each overlay's box as the rule placed it (in the Compose root, px), the free band, the layers' panel.
            "overlays" to PanoramaUi.overlays?.let { o ->
                val r = PanoramaUi.plotPx ?: listOf(0, 0, 0, 0)
                fun px(b: io.github.jasondorjeshort.dystopo.horizon.RimBox) = listOf(b.left + r[0], b.top + r[1], b.right + r[0], b.bottom + r[1]).map { Math.round(it) }
                linkedMapOf(
                    "boxes" to o.boxes.entries.associate { (k, b) -> k.key to px(b) },
                    "overlap" to o.overlap()?.let { (a, b) -> listOf(a.key, b.key) },
                    "free" to px(o.free),
                    "plotIsWindow" to (PanoramaUi.drawn?.let { it["plotDp"] == it["windowDp"] }),
                )
            },
            "layersOpen" to PanoramaUi.layersOpen, "layersPx" to PanoramaUi.layersPx,
            "drawn" to PanoramaUi.drawn, "firstFrames" to HorizonUi.firstFrames(), // T534
            "place" to linkedMapOf(
                "point" to point?.let { p -> linkedMapOf("lat" to p.lat, "lon" to p.lon, "name" to p.name) },
                "placeLine" to line.text, "moved" to line.moved,
                "note" to line.note, "position" to io.github.jasondorjeshort.dystopo.app.Position.brief(fix), // T429: the one position it stands on
            ),
            "range" to linkedMapOf("viewRangeKm" to AppSettings.viewRangeKm),
            "selected" to HorizonUi.selected,
            // T514: the names: the level, the layouts made since the app started, the last one's time (ms), the place's layout
            // and the names shown on the frame (each placed as before).
            "names" to linkedMapOf(
                "level" to (place?.names?.inputs?.level ?: io.github.jasondorjeshort.dystopo.horizon.NameLevel.DEFAULT).key,
                "layouts" to PanoramaData.layouts.get(), "layoutMs" to PanoramaData.layoutMs,
                "layout" to place?.names?.let { n -> linkedMapOf("names" to n.layout.names.size, "considered" to n.layout.considered, "noRoom" to n.layout.noRoom, "ms" to n.layout.ms, "carried" to (place.carried != null), "keys" to n.layout.keys) },
                "shown" to scene?.names?.map { n ->
                    val p = n.placed
                    linkedMapOf(
                        "name" to p.label.name, "x" to r1(p.x), "y" to r1(p.y), "markX" to r1(n.markX), "markY" to r1(n.markY),
                        "dominant" to p.label.dominant, "distanceKm" to r1(p.label.distanceM / 1000), "bearingDeg" to r1(p.label.bearingDeg),
                        "angleDeg" to r2(p.label.angleDeg), "leader" to (p.leader != null),
                        "box" to listOf(p.box.left, p.box.top, p.box.right, p.box.bottom).map { r1(it) },
                    )
                },
            ),
            "leftOut" to scene?.leftOut?.map { l -> linkedMapOf("name" to l.label.name, "reason" to l.reason, "distanceKm" to r1(l.label.distanceM / 1000)) },
            "dominant" to ranked.firstOrNull { it.label.dominant }?.label?.name,
            "closest" to ranked.minByOrNull { it.label.distanceM }?.label?.name,
            "candidates" to place?.peaks?.candidates?.size,
            // T340: the plot's line while it has no skyline, and the Peaks section's first line, as the screen says them.
            "waiting" to if (scene == null) PanoramaData.waiting(place) else null,
            "peaksLine" to place?.let { pl ->
                io.github.jasondorjeshort.dystopo.app.horizon.peaksLine(pl.state ?: pl.reason?.let { Gnss.HorizonState(pl.lat, pl.lon, null, it, null, null, 0) }, pl.peaks, AppSettings.units, pl.namesM)
            },
            "pickedOnPlot" to scene?.names?.firstOrNull { (it.label.ref as? PeakView)?.let { v -> HorizonUi.keyOf(v) } == HorizonUi.selected }?.label?.name,
            "tape" to scene?.tape?.let { t -> linkedMapOf("tickStepDeg" to t.tickStepDeg, "labelStepDeg" to t.labelStepDeg, "labels" to t.labels.map { it.text }) },
            "layersDrawn" to scene?.layers?.map { l -> linkedMapOf("index" to l.index, "rangeKm" to l.rangeM / 1000, "rings" to l.rings.size) },
            "stepDrawn" to place?.finest?.stepDeg, "stepsWanted" to PanoramaUi.wanted,
            "work" to place?.json(),
            "kept" to PanoramaData.kept.map { linkedMapOf("lat" to it.lat, "lon" to it.lon, "rangeKm" to it.rangeM / 1000, "fix" to it.isFix, "steps" to it.skylines.keys.sorted()) },
            "sweepsRun" to PanoramaData.sweepsRun.get(), "terrainReads" to PanoramaData.terrainReads.get(),
            "pacing" to PanoramaData.pacingJson(), // T415
            "sceneMs" to linkedMapOf("last" to r2(PanoramaUi.sceneMsLast), "max" to r2(PanoramaUi.sceneMsMax), "builds" to PanoramaUi.sceneBuilds, "offMain" to PanoramaUi.sceneOffMain),
            "firstSkylineMs" to PanoramaUi.firstSkylineMs,
            "gnss" to linkedMapOf("held" to Gnss.held),
            // T327
            "layers" to PanoramaUi.layersDrawn,
            "target" to PanoramaUi.targets.target?.let { t ->
                val dir = PanoramaUi.targetDir
                val at = dir?.let { scene?.lens?.mark(it.first, it.second) }
                linkedMapOf(
                    "kind" to t.kind.key, "id" to t.id, "name" to t.name, "elDeg" to dir?.first?.let(::r2), "azDeg" to dir?.second?.let(::r1),
                    "onView" to (at != null), "x" to at?.let { r1(it.x) }, "y" to at?.let { r1(it.y) },
                    "third" to at?.let { p -> size?.let { (w, _, _) -> if (p.x < w / 3) "left" else if (p.x > 2 * w / 3) "right" else "middle" } },
                )
            },
            "picks" to linkedMapOf("peak" to PanoramaUi.targets.peak, "flight" to PanoramaUi.targets.flight),
            "arrow" to PanoramaUi.arrow?.let { a ->
                linkedMapOf(
                    "side" to a.side.word, "degrees" to r1(a.degrees), "text" to a.text, "x" to r1(a.x), "y" to r1(a.y), "rectPx" to PanoramaUi.arrowPx,
                    "clickable" to PanoramaUi.arrowClickable, // T331: false in Follow (a sign)
                )
            },
            "turns" to linkedMapOf("done" to PanoramaUi.turnsDone, "last" to PanoramaUi.lastTurn),
            "sunAt" to PanoramaUi.sunAtMs?.let { java.time.Instant.ofEpochMilli(it).toString() },
            "aircraftOwners" to io.github.jasondorjeshort.dystopo.app.aircraft.AircraftPoller.owners().sorted(),
            // T330
            "steering" to AppSettings.panoramaSteering.key, "following" to PanoramaFollow.following,
            "attitude" to PanoramaFollow.json(), "resting" to PanoramaFollow.state?.resting,
            "aimFollow" to aim?.let { a -> linkedMapOf("follow" to a.follow, "rollDeg" to r2(a.rollDeg)) },
            "followButton" to linkedMapOf(
                "shown" to (io.github.jasondorjeshort.dystopo.app.controls.Heading.attitudeAvailable && aim != null),
                "rectPx" to PanoramaUi.followPx,
            ),
            "keepScreenOn" to PanoramaUi.keepScreenOn,
            "orientation" to PanoramaOrientation.json(), // T426
            "compass" to io.github.jasondorjeshort.dystopo.app.controls.Heading.compassJson().let { c -> linkedMapOf("running" to c["running"], "gnssWanted" to c["gnssWanted"]) },
            "frames" to linkedMapOf(
                "drawMsLast" to r2(PanoramaUi.drawMsLast), "drawMsMax" to r2(PanoramaUi.drawMsMax), "draws" to PanoramaUi.draws,
                "drawsLastSecond" to PanoramaUi.drawsPerSecond(System.nanoTime()),
            ),
            // end T330
            // T331
            "correctionDeg" to PanoramaFollow.correctionDeg?.let(::r2),
            "correction" to linkedMapOf(
                "line" to PanoramaFollow.correctionDeg?.let { io.github.jasondorjeshort.dystopo.horizon.HeadingCorrection.line(it) },
                "changes" to PanoramaFollow.correctionChanges, "rectPx" to PanoramaUi.correctionPx, "resetPx" to PanoramaUi.resetPx,
            ),
            "hint" to linkedMapOf(
                "shown" to PanoramaFollow.hintShown, "text" to CompassHint.LINE.takeIf { PanoramaFollow.hintShown },
                "status" to PanoramaFollow.statusNow, "simulatedStatus" to PanoramaFollow.simulatedStatus,
                "lowForMs" to PanoramaFollow.hintState.lowSinceMs?.let { SystemClock.elapsedRealtime() - it }, "rectPx" to PanoramaUi.hintPx,
            ),
            // end T331
            // T497
            "backdrop" to CameraBackdrop.json(
                CameraPermission.state(DystopoApp.instance, DystopoApp.instance.map.activity).key, PanoramaCamera.showing, PanoramaUi.plotPx,
                PanoramaFollow.filterParams.let { f -> linkedMapOf("restDeg" to f.restDeg, "restMs" to f.restMs, "lagMs" to f.lagMs, "stillLagMs" to f.stillLagMs) },
                PanoramaCamera.why,
            ) + linkedMapOf(
                "line" to (PanoramaCamera.line ?: if (PanoramaCamera.showing && CameraBackdrop.frozen) CameraLineKind.FROZEN else null)?.name?.lowercase(),
                "linePx" to PanoramaCamera.linePx, "buttonPx" to PanoramaCamera.buttonPx, "live" to PanoramaCamera.live,
            ),
            "heading" to run {
                val decl = io.github.jasondorjeshort.dystopo.app.controls.Heading.compass.declinationDeg
                val raw = PanoramaFollow.lastRaw?.let { io.github.jasondorjeshort.dystopo.horizon.PhoneAttitude.axes(it, PanoramaFollow.rotationDeg).angles().bearingDeg }
                linkedMapOf(
                    "declinationApplied" to r2(decl ?: 0.0), "declinationNull" to (decl == null), "correctionDeg" to PanoramaFollow.correctionDeg?.let(::r2),
                    "rawMagneticAzimuthDeg" to raw?.let(::r2), "source" to io.github.jasondorjeshort.dystopo.app.controls.Heading.attitudeJson()["kind"],
                    "frozenRaw" to (PanoramaFollow.frozenRaw != null),
                )
            },
            // end T497
            "oneX" to PanoramaOneX.json(DystopoApp.instance), // T500
            // T546
            "water" to io.github.jasondorjeshort.dystopo.app.horizon.SkyWater.let { sw ->
                val w = place?.let { PanoramaData.water(it) }
                sw.json(w, waiting = place != null && sw.on && w == null && PanoramaData.recordOf(place) != null, drawn = scene?.ground?.let { sw.lensDrawn }) +
                    linkedMapOf("quadsOnView" to scene?.ground?.count)
            },
            // end T546
        )
    }
}
