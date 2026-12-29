package io.github.jasondorjeshort.dystopo.app

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.PixelCopy
import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup
import io.github.jasondorjeshort.dystopo.app.controls.MapOrientation
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import java.io.ByteArrayOutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/**
 * T347: runs [block] on the main thread after the first frame is drawn: from the second frame callback on, once the start
 * trace has marked its first frame (a post after the frame that drew it; no open window, or about a second of frames,
 * runs it anyway). So the work is never counted in the first composition's step. Main thread; work the first frame does
 * not need.
 */
fun afterFirstFrame(block: () -> Unit) {
    val choreographer = android.view.Choreographer.getInstance()
    var frames = 0
    lateinit var wait: android.view.Choreographer.FrameCallback
    wait = android.view.Choreographer.FrameCallback {
        frames++
        val marked = StartupTrace.firstFrameAt() != null || !StartupTrace.isOpen
        if (frames >= 2 && (marked || frames >= AFTER_FIRST_FRAME_MAX_FRAMES)) block() else choreographer.postFrameCallback(wait)
    }
    choreographer.postFrameCallback(wait)
}

private const val AFTER_FIRST_FRAME_MAX_FRAMES = 60

/**
 * The bridge between the map on screen and the (background-thread) debug endpoints: camera, map
 * idle state, screenshots, injected locations. Everything that touches MapLibre runs on the main
 * thread through [onMain].
 */
class MapController {
    private val main = Handler(Looper.getMainLooper())

    @Volatile var mapView: MapView? = null
        private set
    @Volatile var map: MapLibreMap? = null
        private set
    @Volatile var activity: Activity? = null
    @Volatile var styleLoaded = false
        private set
    @Volatile var styleError: String? = null
        private set
    /** T138: styles set on the map since the process started (`GET /health` `map.styleLoads`): a check that a tile came without a reload. */
    val styleLoads = java.util.concurrent.atomic.AtomicLong()

    /** Tile requests the loopback server is handling or has queued; set by [Routes]. */
    @Volatile var pendingTiles: () -> Int = { 0 }

    /** elapsedRealtime of the last finished tile request; set by [Routes]. */
    @Volatile var lastTileAt: () -> Long = { 0L }

    /** T602: elapsedRealtime of the last tile request that brought its tile; set by [Routes]. */
    @Volatile var lastTileCameAt: () -> Long = { 0L }

    /** MapLibre's own idle signal (`onDidBecomeIdle`, reset when a frame starts). Diagnostic only, see [idle]. */
    @Volatile var mapLibreIdle = false
        private set
    @Volatile var framesRendered = 0L
        private set

    /** Whether the last rendered frame had every visible tile loaded (MapLibre's `fully` flag). */
    @Volatile var lastFrameFully = false
        private set
    @Volatile private var lastPartialFrameAt = 0L

    /** A camera transition (gesture, animation, or [setCamera]) is in progress. */
    @Volatile var animating = false
        private set
    @Volatile private var lastCameraAt = 0L
    @Volatile var lastLocation: Location? = null
        private set

    /** True while injected fixes drive the puck (device fixes are ignored). */
    @Volatile var injectedLocation = false
        private set

    /** MapLibre's `Map::isFullyLoaded` (style, every source and every visible tile loaded), sampled after each frame. */
    @Volatile var fullyLoaded = false
        private set
    @Volatile private var lastFrameAt = 0L
    @Volatile private var lastNotLoadedAt = 0L
    @Volatile private var lastRepaintKickAt = 0L
    @Volatile var repaintKicks = 0L
        private set
    @Volatile var idleEvents = 0L
        private set

    /**
     * Why the map is not idle right now; empty when it is. Idle means every visible tile of every source
     * is loaded and drawn and nothing changes any more:
     * - the style is loaded, no camera transition runs, no tile request is pending or queued at the server;
     * - MapLibre's own `isFullyLoaded` is true (`notFullyLoaded`) and the last frame was a full one
     *   (`frameNotFullyRendered`);
     * - no frame was drawn in the last [QUIET_MS] unless MapLibre itself declared idle after it
     *   (`rendering`: symbol fades, hillshade preparation and placement draw extra frames after the
     *   tiles arrive; a screenshot then would catch labels or hillshade half drawn);
     * - and all of that has held for [QUIET_MS] (`settling`).
     * MapLibre's idle event alone is not enough: it can stay unfired for long stretches, so it only
     * shortens the `rendering` wait. `/screenshot` adds a pixel check on top (see [stableSnapshot]).
     */
    fun idleBlockers(now: Long = SystemClock.elapsedRealtime(), repair: Boolean = true): List<String> { // T228: repair false is the start trace's look, which must not cure what it reports
        val reasons = ArrayList<String>()
        if (map == null) reasons += "mapNotReady"
        if (!styleLoaded) reasons += "styleLoading"
        if (animating) reasons += "animating"
        val pending = pendingTiles()
        if (pending > 0) reasons += "pendingTiles"
        if (!fullyLoaded) reasons += "notFullyLoaded"
        if (!lastFrameFully) reasons += "frameNotFullyRendered"
        if (now - lastFrameAt < QUIET_MS && !mapLibreIdle) reasons += "rendering"
        val busyAt = maxOf(lastCameraAt, lastTileAt(), lastPartialFrameAt, lastNotLoadedAt)
        if (reasons.isEmpty() && now - busyAt < QUIET_MS) reasons += "settling"
        if (repair && (!fullyLoaded || !lastFrameFully) && pending == 0 && !animating && now - lastFrameAt > STUCK_MS) kickRepaint(now)
        return reasons
    }

    /**
     * The renderer reported a partial frame and then stopped drawing (seen after first launch: a minute of
     * `frameNotFullyRendered` until the first camera move). Nothing is pending at the server, so ask
     * MapLibre for one more frame; it re-checks its tiles and reports the frame as full once they are.
     */
    private fun kickRepaint(now: Long) {
        if (now - lastRepaintKickAt < STUCK_MS) return
        lastRepaintKickAt = now
        repaintKicks++
        main.post { map?.triggerRepaint() }
    }

    /** The last frame was a full one with every visible tile loaded. */
    private val whole: Boolean get() = fullyLoaded && lastFrameFully

    // T602: the same repair by itself, for a phone where nobody reads `/health` ([RepaintWatch]). Main thread.
    private val repaintWatch = RepaintWatch(STUCK_MS)
    private var watching = false
    @Volatile var repaintKicksOwn = 0L
        private set

    private fun watchPicture() {
        if (watching) return
        watching = true
        main.postDelayed({
            watching = false
            // Off the screen nothing is drawn; the first frame after it looks again.
            if (map != null && backgroundReason() == null) lookAtPicture(SystemClock.elapsedRealtime())
        }, LOOK_MS)
    }

    private fun lookAtPicture(now: Long) {
        val look = repaintWatch.look(now, RepaintWatch.State(whole, pendingTiles(), animating, lastFrameAt, lastTileCameAt(), lastCameraAt))
        if (look == RepaintWatch.Look.DONE) return
        if (look == RepaintWatch.Look.DRAW) {
            lastRepaintKickAt = now
            repaintKicks++
            repaintKicksOwn++
            map?.triggerRepaint()
        }
        watchPicture()
    }

    /** T602: what the fetches behind the view wait for ([io.github.jasondorjeshort.dystopo.app.online.BehindHold]). */
    fun behindView() = io.github.jasondorjeshort.dystopo.app.online.BehindHold.View(whole, mapLibreIdle, animating, Foreground.started, pendingTiles(), lastTileAt(), lastCameraAt)

    val idle: Boolean get() = idleBlockers().isEmpty()

    /** [repair] false: a look that asks for no frame, which could cure what it reports. */
    fun idleJson(repair: Boolean = true): Map<String, Any?> {
        val now = SystemClock.elapsedRealtime()
        val blockers = idleBlockers(now, repair)
        return mapOf(
            "idle" to blockers.isEmpty(),
            "notIdleBecause" to blockers,
            "pendingTiles" to pendingTiles(),
            "animating" to animating,
            "fullyLoaded" to fullyLoaded,
            "lastFrameFully" to lastFrameFully,
            "msSinceCamera" to if (lastCameraAt == 0L) null else now - lastCameraAt,
            "msSinceTile" to lastTileAt().takeIf { it > 0 }?.let { now - it },
            "msSinceFrame" to if (lastFrameAt == 0L) null else now - lastFrameAt,
            "msSincePartialFrame" to if (lastPartialFrameAt == 0L) null else now - lastPartialFrameAt,
            "quietMs" to QUIET_MS,
            "mapLibreIdle" to mapLibreIdle,
            "mapLibreIdleEvents" to idleEvents,
            "repaintKicks" to repaintKicks,
            "repaintKicksOwn" to repaintKicksOwn, // T602
            "lastScreenshot" to lastScreenshot,
        )
    }

    /** How the last `/screenshot` went: idle reached, pixel-stable, comparison rounds, ms. */
    @Volatile var lastScreenshot: Map<String, Any?>? = null

    /** MapLibre's `NativeMap.isFullyLoaded` (the interface is package-private, so through reflection); null if unavailable. */
    private fun nativeFullyLoaded(view: MapView): Boolean? = runCatching {
        val native = NATIVE_FIELD?.get(view) ?: return null
        val method = native.javaClass.getMethod("isFullyLoaded").apply { isAccessible = true }
        method.invoke(native) as Boolean
    }.getOrNull()

    private fun sampleLoaded(view: MapView, fallback: Boolean) {
        val loaded = nativeFullyLoaded(view) ?: fallback
        fullyLoaded = loaded
        if (loaded) StartupTrace.fullyLoaded() // T228
        if (!loaded) lastNotLoadedAt = SystemClock.elapsedRealtime()
    }

    fun attach(view: MapView, styleJson: () -> String, onStyle: (Style) -> Unit = {}) {
        mapView = view
        // T347: the two layers bind after the first frame (19 and 13 ms of the launch's `map.attach` on the emulator): neither
        // draws before the style, and each installs on a style already loaded (`getMapAsync { getStyle { } }`).
        afterFirstFrame {
            if (mapView !== view) return@afterFirstFrame // a later activity's view took over meanwhile
            runCatching { io.github.jasondorjeshort.dystopo.app.divergence.DivergenceLayer.bind(view) } // T213: the trail disagreements, on every style load
            runCatching { io.github.jasondorjeshort.dystopo.app.aircraft.AircraftLayer.bind(view) } // T311: the Flights layer, on every style load
            runCatching { io.github.jasondorjeshort.dystopo.app.horizon.ViewLocationOverlay.bind(view) } // T510: the current view's mark, on every style load
            runCatching { io.github.jasondorjeshort.dystopo.app.beenthere.BeenThereStore.start(DystopoApp.instance) } // T506: the summit index's passes (once)
        }
        StartupTrace.mark("map.attach: listeners") // T347
        view.addOnWillStartRenderingFrameListener { mapLibreIdle = false }
        view.addOnDidFinishRenderingFrameListener { fully, _, _ ->
            framesRendered++
            lastFrameAt = SystemClock.elapsedRealtime()
            lastFrameFully = fully
            if (!fully) lastPartialFrameAt = lastFrameAt
            sampleLoaded(view, fully)
            if (!whole) watchPicture() // T602
        }
        view.addOnDidBecomeIdleListener {
            idleEvents++
            mapLibreIdle = true
            sampleLoaded(view, true)
            runCatching { onMapIdle() } // T110: the online credits are asked again once the view's tiles are in
        }
        view.addOnDidFailLoadingMapListener { styleError = it }
        view.getMapAsync { m ->
            map = m
            m.uiSettings.isAttributionEnabled = false // drawn by the Compose overlay from the packs' metadata
            m.uiSettings.isLogoEnabled = false
            // T239: the compass's place is the layout rule's (app/MapLayout.kt), under the chips at the right: its margins come
            // from the rule, and it is off while the rule has no room for it. The rule is asked again when the map turns from
            // north (MapLibre then shows the compass) or the map's centre leaves the fix (the position button stays then).
            m.uiSettings.compassGravity = android.view.Gravity.TOP or android.view.Gravity.END
            MapLayout.compassListener = { t -> placeCompass(view, m, t) }
            MapLayout.compassTarget?.let { placeCompass(view, m, it) }
            m.addOnCameraMoveListener { runCatching { MapLayout.cameraMoved(m.cameraPosition.bearing, atRest = false) } }
            // T265: out to z1, the whole world on one screen (a flight halfway round it in one view); z0 is one 512-px
            // tile, narrower than a phone. The terrain layers stop at their sources' zooms (MapLibreStyle's minzooms).
            m.setMinZoomPreference(MIN_ZOOM)
            m.setMaxZoomPreference(18.0)
            m.addOnCameraMoveStartedListener { reason ->
                animating = true
                MapViewport.moves(true) // T567: the credit names what may come into view
                lastCameraAt = SystemClock.elapsedRealtime()
                openEvent("move:$reason") // T382: what moved the camera in the window
                if (reason == MapLibreMap.OnCameraMoveStartedListener.REASON_API_GESTURE) endOpenWindow("gesture") // T162
            }
            m.addOnCameraIdleListener {
                animating = false
                lastCameraAt = SystemClock.elapsedRealtime()
                runCatching { onCameraIdle() } // T41: online mode retries negative-cached tiles, refreshes its credits
                runCatching { MapViewport.update(m) } // T49: the credit line covers the packs in view
                MapViewport.moves(false) // T567
                runCatching { atRest(m) } // T162: the saved view; a move elsewhere ends the open window
                runCatching { MapOrientation.onCameraIdle(m) } // T100: a move that was not ours ends following
                runCatching { MapLayout.cameraMoved(m.cameraPosition.bearing, atRest = true) } // T239: the compass and the off-centre button
            }
            MapOrientation.install(m) // T100: pan, fling and rotate gestures; the persisted orientation
            StartupTrace.mark("map ready: the style's JSON") // T228
            val style = styleJson()
            MapHttp.ready() // T586
            StartupTrace.mark("map ready: setStyle")
            loadStyle(style, onStyle)
            StartupTrace.mark("map ready: done")
        }
    }

    /**
     * T239: MapLibre's compass where the layout rule puts it ([MapLayout.CompassTarget], window px): its top and right
     * margins (gravity top end) from the map view's own edges, or off while the rule hides it. Main thread; the only place
     * a compass margin is set.
     */
    private fun placeCompass(view: MapView, m: MapLibreMap, t: MapLayout.CompassTarget) {
        val ui = m.uiSettings
        val r = t.rectPx
        if (t.hidden) {
            if (ui.isCompassEnabled) ui.isCompassEnabled = false
            return
        }
        if (r == null) return
        val at = IntArray(2)
        view.getLocationInWindow(at)
        val width = if (view.width > 0) view.width else view.rootView.width
        val top = Math.round(r[1] - at[1]).coerceAtLeast(0)
        val right = Math.round(at[0] + width - r[2]).coerceAtLeast(0)
        if (!ui.isCompassEnabled) ui.isCompassEnabled = true
        if (ui.compassMarginTop != top || ui.compassMarginRight != right) ui.setCompassMargins(ui.compassMarginLeft, top, right, ui.compassMarginBottom)
    }

    fun loadStyle(json: String, onStyle: (Style) -> Unit = {}) {
        val m = map ?: return
        styleLoads.incrementAndGet()
        styleLoaded = false
        styleError = null
        fullyLoaded = false
        mapLibreIdle = false
        m.setStyle(Style.Builder().fromJson(json)) { style ->
            styleLoaded = true
            StartupTrace.styleLoaded() // T228
            enableLocation(style)
            onStyle(style)
        }
    }

    fun detach() {
        runCatching { io.github.jasondorjeshort.dystopo.app.aircraft.AircraftLayer.unbind() } // T314: let go of the destroyed view
        stopDeviceLocation()
        puck.uninstall()
        mapView = null
        map = null
        styleLoaded = false
    }

    /**
     * T123: why the activity cannot serve a route that needs it on screen, or null when it is started (visible):
     * `noActivity` (none yet, or destroyed), `finishing`, or `stopped (<lifecycle state>)` after the app went to the
     * background (HOME, another app on top). Read from any thread: the lifecycle state is a plain field.
     */
    fun backgroundReason(): String? {
        val act = activity ?: return "noActivity"
        if (act.isFinishing || act.isDestroyed) return "finishing"
        val owner = act as? androidx.lifecycle.LifecycleOwner ?: return null
        val state = owner.lifecycle.currentState
        return if (state.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)) null else "stopped ($state)"
    }

    /** Runs [block] on the main thread and waits for its result. */
    fun <T> onMain(timeoutMs: Long = 5000, block: () -> T): T {
        if (Looper.myLooper() == Looper.getMainLooper()) return block()
        val task = FutureTask(block)
        main.post(task)
        return task.get(timeoutMs, TimeUnit.MILLISECONDS)
    }

    fun camera(): Map<String, Any?> = onMain {
        val m = map ?: return@onMain mapOf("ready" to false)
        val c = m.cameraPosition
        mapOf(
            "ready" to true,
            "lat" to c.target?.latitude, "lon" to c.target?.longitude,
            "zoom" to c.zoom, "bearing" to c.bearing, "tilt" to c.tilt,
        )
    }

    /** Moves the camera at once (no animation); null fields keep their current value. */
    fun setCamera(lat: Double?, lon: Double?, zoom: Double?, bearing: Double?, tilt: Double?): Map<String, Any?> {
        onMain {
            val m = map ?: throw IllegalStateException("map not ready")
            endOpenWindow("cameraSet") // T162: a fix after this does not take the camera back
            val c = m.cameraPosition
            val target = LatLng(lat ?: c.target?.latitude ?: 0.0, lon ?: c.target?.longitude ?: 0.0)
            lastCameraAt = SystemClock.elapsedRealtime()
            lastFrameFully = false // until MapLibre renders the new view
            fullyLoaded = false
            mapLibreIdle = false
            m.moveCamera(
                CameraUpdateFactory.newCameraPosition(
                    CameraPosition.Builder().target(target).zoom(zoom ?: c.zoom).bearing(bearing ?: c.bearing).tilt(tilt ?: c.tilt).build(),
                ),
            )
        }
        return camera()
    }

    /** T574: moves the camera to [to] over [ms]; [done] runs when it lands (true) or something else took the camera (false). Main thread. */
    fun easeCamera(to: CameraPosition, ms: Int, done: (Boolean) -> Unit) {
        val m = map ?: return done(false)
        endOpenWindow("cameraSet")
        noteCameraMove()
        m.easeCamera(CameraUpdateFactory.newCameraPosition(to), ms, object : MapLibreMap.CancelableCallback {
            override fun onCancel() = done(false)
            override fun onFinish() = done(true)
        })
    }

    /** Waits up to [timeoutMs] for the map to be idle; returns whether it got there. */
    fun awaitIdle(timeoutMs: Long): Boolean {
        val deadline = SystemClock.elapsedRealtime() + timeoutMs
        // Give MapLibre a moment to start the frames and requests a camera change triggers.
        Thread.sleep(150)
        while (SystemClock.elapsedRealtime() < deadline) {
            if (idle) return true
            Thread.sleep(50)
        }
        return idle
    }

    /** The outcome of [stableSnapshot]. */
    class Stable(val bitmap: Bitmap, val idle: Boolean, val stable: Boolean, val rounds: Int, val changedShare: Double, val ms: Long) {
        fun json(): Map<String, Any?> = mapOf(
            "idle" to idle, "stable" to stable, "rounds" to rounds, "changedShare" to round4(changedShare), "ms" to ms,
        )
    }

    /**
     * Waits for [idle], then proves it with pixels: snapshots the map, asks for one more frame, waits for idle
     * again and snapshots once more, until two snapshots in a row agree (at most [STABLE_SHARE] of the sampled
     * pixels differ) or [timeoutMs] runs out. Returns the last snapshot. This is what `/screenshot` uses by
     * default: an idle flag alone once let a half-loaded map through (no hillshade, no labels).
     */
    fun stableSnapshot(timeoutMs: Long, snapshotTimeoutMs: Long = 10_000): Stable {
        val started = SystemClock.elapsedRealtime()
        val deadline = started + timeoutMs
        var idleNow = awaitIdle(timeoutMs)
        var previous = mapSnapshot(snapshotTimeoutMs)
        var rounds = 0
        var share = 1.0
        while (true) {
            rounds++
            val before = framesRendered
            onMain { map?.triggerRepaint() }
            val frameDeadline = SystemClock.elapsedRealtime() + 1_000
            while (framesRendered == before && SystemClock.elapsedRealtime() < frameDeadline) Thread.sleep(20)
            Thread.sleep(STABLE_GAP_MS)
            idleNow = awaitIdle((deadline - SystemClock.elapsedRealtime()).coerceAtLeast(0))
            val next = mapSnapshot(snapshotTimeoutMs)
            share = changedShare(previous, next)
            previous.recycle()
            previous = next
            if ((idleNow && share <= STABLE_SHARE) || SystemClock.elapsedRealtime() >= deadline || rounds >= MAX_STABLE_ROUNDS) break
        }
        val stable = idleNow && share <= STABLE_SHARE
        return Stable(previous, idleNow, stable, rounds, share, SystemClock.elapsedRealtime() - started)
    }

    /** Share of a grid of sampled pixels whose largest channel difference exceeds 32 (antialiasing noise stays below). */
    private fun changedShare(a: Bitmap, b: Bitmap): Double {
        if (a.width != b.width || a.height != b.height) return 1.0
        val step = maxOf(1, minOf(a.width, a.height) / 200)
        var n = 0
        var changed = 0
        var y = 0
        while (y < a.height) {
            var x = 0
            while (x < a.width) {
                val p = a.getPixel(x, y)
                val q = b.getPixel(x, y)
                n++
                if (p != q && maxOf(
                        Math.abs(android.graphics.Color.red(p) - android.graphics.Color.red(q)),
                        Math.abs(android.graphics.Color.green(p) - android.graphics.Color.green(q)),
                        Math.abs(android.graphics.Color.blue(p) - android.graphics.Color.blue(q)),
                    ) > 32
                ) changed++
                x += step
            }
            y += step
        }
        return if (n == 0) 0.0 else changed.toDouble() / n
    }

    fun pngOf(bmp: Bitmap): ByteArray = png(bmp)

    /** PNG of the map surface (MapLibre snapshot: the GL content only, no Compose overlay). */
    fun mapSnapshotPng(timeoutMs: Long = 10_000): ByteArray = png(mapSnapshot(timeoutMs))

    private fun mapSnapshot(timeoutMs: Long): Bitmap {
        val result = AtomicReference<Bitmap?>()
        val latch = CountDownLatch(1)
        onMain {
            val m = map ?: throw IllegalStateException("map not ready")
            m.snapshot { bmp ->
                result.set(bmp)
                latch.countDown()
            }
        }
        check(latch.await(timeoutMs, TimeUnit.MILLISECONDS)) { "snapshot timed out" }
        return result.get() ?: throw IllegalStateException("snapshot returned no bitmap")
    }

    /**
     * PNG of the activity's content area: the map plus everything drawn over it (attribution,
     * messages). A window PixelCopy cannot do this: the map draws into its own SurfaceView, a
     * separate surface, so the window copy has only a hole where the map is. Instead the map
     * surface is copied with PixelCopy (exactly what the screen shows, puck included; MapLibre's
     * snapshot if that fails) and the view hierarchy is drawn over it in software, where the
     * SurfaceView draws as transparent.
     */
    fun windowPng(timeoutMs: Long = 10_000): ByteArray {
        val act = activity ?: throw IllegalStateException("no activity")
        class Layout(val content: View, val surface: SurfaceView?, val left: Int, val top: Int, val w: Int, val h: Int)
        val layout = onMain {
            val content = act.findViewById<ViewGroup>(android.R.id.content)
            val mv = mapView ?: throw IllegalStateException("map not attached")
            val surface = findSurface(mv)
            val target = surface ?: mv
            val a = IntArray(2).also { target.getLocationInWindow(it) }
            val b = IntArray(2).also { content.getLocationInWindow(it) }
            Layout(content, surface, a[0] - b[0], a[1] - b[1], target.width, target.height)
        }
        val mapBitmap = layout.surface?.let { copySurface(it, layout.w, layout.h, timeoutMs) } ?: mapSnapshot(timeoutMs)
        return onMain {
            val content = layout.content
            val out = Bitmap.createBitmap(content.width.coerceAtLeast(1), content.height.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
            val canvas = Canvas(out)
            canvas.drawARGB(255, 255, 255, 255)
            canvas.drawBitmap(Bitmap.createScaledBitmap(mapBitmap, layout.w, layout.h, true), layout.left.toFloat(), layout.top.toFloat(), null)
            // Overlays go to their own layer: SurfaceView.draw clears its rectangle (CLEAR mode), which
            // must punch through to the map pixels instead of erasing them.
            val overlay = Bitmap.createBitmap(out.width, out.height, Bitmap.Config.ARGB_8888)
            content.draw(Canvas(overlay))
            canvas.drawBitmap(overlay, 0f, 0f, null)
            png(out)
        }
    }

    private fun findSurface(v: View): SurfaceView? {
        if (v is SurfaceView) return v
        if (v is ViewGroup) for (i in 0 until v.childCount) findSurface(v.getChildAt(i))?.let { return it }
        return null
    }

    private fun copySurface(surface: SurfaceView, w: Int, h: Int, timeoutMs: Long): Bitmap? {
        if (w <= 0 || h <= 0) return null
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val latch = CountDownLatch(1)
        val status = AtomicInteger(-1)
        onMain {
            PixelCopy.request(surface, bmp, { s ->
                status.set(s)
                latch.countDown()
            }, main)
        }
        if (!latch.await(timeoutMs, TimeUnit.MILLISECONDS)) return null
        return bmp.takeIf { status.get() == PixelCopy.SUCCESS }
    }

    /**
     * T565b: what the map's surface shows now, puck included, a few ms later on the main thread; its snapshot, which draws the map
     * again (0.2 to 1.2 s on the emulator), where the surface gives none; null when neither does. Main thread.
     */
    fun shownFrame(then: (Bitmap?) -> Unit) {
        fun snapshot() { runCatching { map?.snapshot { then(it) } ?: then(null) }.onFailure { then(null) } }
        val surface = mapView?.let(::findSurface)?.takeIf { it.width > 0 && it.height > 0 } ?: return snapshot()
        val bmp = Bitmap.createBitmap(surface.width, surface.height, Bitmap.Config.ARGB_8888)
        runCatching { PixelCopy.request(surface, bmp, { s -> if (s == PixelCopy.SUCCESS) then(bmp) else snapshot() }, main) }.onFailure { snapshot() }
    }

    private fun png(bmp: Bitmap): ByteArray {
        val out = ByteArrayOutputStream(1 shl 20)
        bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
        return out.toByteArray()
    }

    private fun hasLocationPermission(): Boolean {
        val act = activity ?: return false
        return act.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            act.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
    }

    private val puck = LocationPuck()

    /** T539: the puck back on top of layers just added to [style] (the Flights layer's). Main thread. */
    fun raisePuck(style: Style) = puck.raise(style)
    private var deviceListener: LocationListener? = null
    @Volatile private var deviceProviders: List<String> = emptyList()

    /** Adds the puck to a freshly loaded style and starts device fixes (unless fixes are being injected). */
    fun enableLocation(style: Style) {
        puck.uninstall()
        puck.install(style, lastLocation)
        startDeviceLocation()
    }

    /** Called when the user grants location permission after the style loaded. */
    fun onLocationPermissionChanged() {
        main.post { startDeviceLocation() }
    }

    /** Called on the main thread when the camera comes to rest (T41; set by the online service). */
    @Volatile var onCameraIdle: () -> Unit = {}

    /**
     * T110: called on the main thread when MapLibre reports the map idle (every visible tile loaded and drawn, no
     * transition running); set by the online service, which asks again which sources the view's tiles came from.
     */
    @Volatile var onMapIdle: () -> Unit = {}

    /** Called (main thread) when a fix seeded the units preference and they changed; set by [DystopoApp]. */
    @Volatile var onUnitsSeeded: () -> Unit = {}

    /** T251: where a fix reached the puck from: the map's own listener (or an injected fix), the terrain estimate, the recorder. */
    private enum class Origin(val code: String) { MAP("map"), TERRAIN("estimate"), RECORDER("recorder") }

    private fun onFix(
        loc: Location,
        origin: Origin = if (loc.provider == io.github.jasondorjeshort.dystopo.app.tracking.TerrainSource.SOURCE) Origin.TERRAIN else Origin.MAP,
        flagged: Boolean = false,
    ) {
        val terrain = origin == Origin.TERRAIN
        // T429: every fix the map hears is offered to the one position (the recorder's in [onRecorder], in the background too).
        if (origin != Origin.RECORDER) Position.offer(loc, if (terrain) "estimate" else if (injectedLocation) "inject" else "map", injected = !terrain && injectedLocation)
        if (origin == Origin.MAP) {
            if (!injectedLocation) io.github.jasondorjeshort.dystopo.app.tracking.TerrainSource.onMapFix(loc) // T203
            // T251: while a recording takes fixes, the recorder's kept fixes drive the puck ([onRecorder]), so the puck and the
            // track's head are one position; this listener's fixes still seed the units. The course reaches the heading through
            // the recorder's fixes (the camera's follow mode, below).
            if (!PuckRule.takes(fromRecorder = false, estimate = false, recorderDrives = recorderDrivesPuck, holdsPuck = false, poor = false)) {
                mapFixesHeld++
                if (AppSettings.unitPreference.units == null && AppSettings.seedUnits(loc.latitude, loc.longitude, "fix")) onUnitsSeeded()
                return
            }
            // T203: while the estimate holds the puck, a poor fix does not move it (the estimate is the better guess); it
            // still reaches the readout and the course, as before.
            if (io.github.jasondorjeshort.dystopo.app.tracking.TerrainSource.holdsPuck && !goodFix(loc)) {
                terrainHeldFixes++
                runCatching { io.github.jasondorjeshort.dystopo.app.controls.Heading.onFix(loc) }
                return
            }
            lastGoodShownAt = if (goodFix(loc)) SystemClock.elapsedRealtime() else lastGoodShownAt
        } else if (origin == Origin.RECORDER) {
            // T251 with T203: a flagged fix does not take the puck from the estimate; a good one ends the estimate's hold.
            if (!PuckRule.takes(fromRecorder = true, estimate = false, recorderDrives = true, holdsPuck = io.github.jasondorjeshort.dystopo.app.tracking.TerrainSource.holdsPuck, poor = flagged)) {
                terrainHeldFixes++
                runCatching { io.github.jasondorjeshort.dystopo.app.controls.Heading.onFix(loc) }
                return
            }
            if (!flagged) lastGoodShownAt = SystemClock.elapsedRealtime()
            recorderShown++
        }
        val shown = lastLocation
        lastLocation = loc
        if (!terrain) { // T203: an estimate is not a fix for the open view or the units
            val recorded = runCatching { LastFix.record(loc) }.getOrNull() // T162: the open view's last fix
            if (recorded != null) runCatching { openFix(recorded) }
            if (AppSettings.unitPreference.units == null && AppSettings.seedUnits(loc.latitude, loc.longitude, "fix")) onUnitsSeeded()
        }
        val look = PuckRule.look(terrain, if (flagged) io.github.jasondorjeshort.dystopo.model.TrackPoint.INACCURATE else 0) // T251
        puckFixAt = fixElapsedMs(loc) // T251: the age the grey look keys on, also when the redraw is skipped
        puckOrigin = origin
        puckNetwork = flagged && (loc.provider == "network" || loc.provider == "passive")
        // T41: the half-second redraw on a still map was this: GPS and network each report the same fix every
        // second, and every update of the puck's source makes MapLibre draw a frame. Skip fixes that would not
        // move the puck or change its halo.
        // T409: under Flying the puck stands at the fix moved up to now ([positionNow]), the fix itself faint behind it.
        val ahead = if (terrain) null else aheadOf(loc).takeIf { it.moved }
        puckAhead = ahead
        val at = ahead?.let { movedTo(loc, it) } ?: loc
        if (puck.installed && (shown == null || ahead != null || puckWasAhead || movesPuck(shown, loc) || puck.mode != look)) {
            puck.show(at, look, behind = if (ahead != null) loc else null)
            puckWasAhead = ahead != null
            puckUpdates++
            if (shown == null || shown.latitude != loc.latitude || shown.longitude != loc.longitude || ahead != null) puckMovedAt = SystemClock.elapsedRealtime() // T565b
        } else {
            puckUpdatesSkipped++
        }
        scheduleStale()
        runCatching { MapOrientation.onFix(loc, at) } // T100; T409: the camera centres on the moved puck: the camera follows the puck; facing turns to the heading
    }

    // ---- T251: one position on the map ----

    /**
     * T251: true while a recording takes fixes (recording, not paused, not auto-paused): the recorder's kept fixes drive the
     * puck and the map's own listener does not move it. Set by [onRecorder].
     */
    @Volatile var recorderDrivesPuck = false
        private set
    @Volatile private var puckOrigin = Origin.MAP
    @Volatile private var puckNetwork = false
    /** Elapsed-realtime ms of the fix the puck shows (its receipt, for an injected or recorded fix). */
    @Volatile private var puckFixAt = 0L
    /** The recorder's last kept fix while the app was in the background, shown when it comes back. Main thread. */
    private var pendingRecorded: Pair<Location, Boolean>? = null
    /** Fixes of the map's own listener kept off the puck while the recorder drove it. */
    @Volatile var mapFixesHeld = 0L
        private set
    /** Recorder fixes the puck took. */
    @Volatile var recorderShown = 0L
        private set
    /** Times the puck turned grey for want of a fix within the gap rule. */
    @Volatile var staleShown = 0L
        private set

    private fun fixElapsedMs(loc: Location): Long =
        if (loc.elapsedRealtimeNanos > 0) loc.elapsedRealtimeNanos / 1_000_000 else SystemClock.elapsedRealtime()

    // ---- T409: the fix moved up to now under Flying ----

    /** T409: the puck's last draw when it stood ahead of its fix (its age on arrival, the distance), else null. */
    @Volatile private var puckAhead: io.github.jasondorjeshort.dystopo.readout.FixAhead.Ahead? = null
    /** T409: the last draw stood ahead of the fix (so the next one redraws even if the fix did not move). Main thread. */
    private var puckWasAhead = false

    /** T409: the readout's activity is Flying (the recording's, else the one picked or remembered; there is no detector). */
    fun flying(): Boolean = runCatching {
        io.github.jasondorjeshort.dystopo.app.readout.LiveReadout.activity() == io.github.jasondorjeshort.dystopo.model.Activity.AIR
    }.getOrDefault(false)

    /** T409: [loc] carried along its course for its age now ([io.github.jasondorjeshort.dystopo.readout.FixAhead]). */
    private fun aheadOf(loc: Location, flying: Boolean = flying()): io.github.jasondorjeshort.dystopo.readout.FixAhead.Ahead =
        io.github.jasondorjeshort.dystopo.readout.FixAhead.of(
            loc.latitude, loc.longitude, if (loc.hasSpeed()) loc.speed.toDouble() else null, if (loc.hasBearing()) loc.bearing.toDouble() else null,
            SystemClock.elapsedRealtime() - fixElapsedMs(loc),
            // T429 (ADR 0077): a network or passive fix is never moved ahead, on the puck as in the views.
            flying && io.github.jasondorjeshort.dystopo.readout.PositionRule.movesAhead(io.github.jasondorjeshort.dystopo.readout.FixKind.of(loc.provider, "map")),
        )

    /** T409: a copy of [loc] at [ahead]'s position, its time and elapsed stamp advanced by the age used (speed, course, accuracy and height kept). */
    private fun movedTo(loc: Location, ahead: io.github.jasondorjeshort.dystopo.readout.FixAhead.Ahead): Location = Location(loc).apply {
        latitude = ahead.lat
        longitude = ahead.lon
        time = loc.time + ahead.usedMs
        elapsedRealtimeNanos = loc.elapsedRealtimeNanos + ahead.usedMs * 1_000_000
    }

    /**
     * T409, for T408 and any reader that wants where the phone is *now* rather than where its last fix was. T429: the one
     * position's choice ([Position.now]: every listener's newest fix, a GPS fix winning over a network fix for 10 s; never
     * the terrain estimate), not [lastLocation]. Off Flying it is that fix as taken. Under Flying ([flying]: the readout's
     * activity is `Activity.AIR`) a GPS-class fix is a copy moved along its own course by its own speed for its age at this
     * call (`FixAhead`: the age capped at 10 s; moved only at 20 m/s or more and with a course; else the fix again), its
     * time and elapsed stamp advanced by the age used; a network fix is never moved ahead. [lastLocation] (the puck's) is
     * never changed. Null before the first fix. Any thread; one geodesic step.
     */
    fun positionNow(): Location? = Position.now()

    /** T409: `GET /readout` > `ahead`: the fix moved up to now, at this call and at the puck's last draw. Any thread. */
    fun aheadJson(): Map<String, Any?> {
        val loc = lastLocation
        val flying = flying()
        val a = loc?.let { aheadOf(it, flying) }
        val p = puckAhead
        fun r1(d: Double) = Math.round(d * 10) / 10.0
        return linkedMapOf(
            "flying" to flying,
            "speedFloorMps" to io.github.jasondorjeshort.dystopo.readout.FixAhead.SPEED_FLOOR_MPS,
            "maxAgeMs" to io.github.jasondorjeshort.dystopo.readout.FixAhead.MAX_AGE_MS,
            "moved" to a?.moved, "reason" to a?.reason?.code,
            "fixAgeMs" to a?.ageMs, "usedMs" to a?.usedMs, "capped" to a?.capped,
            "extrapolatedM" to a?.let { r1(it.distanceM) },
            "speedMps" to loc?.takeIf { it.hasSpeed() }?.speed, "courseDeg" to loc?.takeIf { it.hasBearing() }?.bearing,
            "fix" to loc?.let { linkedMapOf("lat" to it.latitude, "lon" to it.longitude, "provider" to it.provider) },
            "now" to a?.takeIf { it.moved }?.let { linkedMapOf("lat" to it.lat, "lon" to it.lon) },
            // The puck as last drawn: ahead of its fix by this much, for the age the fix had when it arrived.
            "puck" to linkedMapOf("ahead" to (p != null), "fixAgeMs" to p?.ageMs, "extrapolatedM" to p?.let { r1(it.distanceM) }),
        )
    }

    /**
     * T251 (the tracking thread): whether the recorder drives the puck now ([drives]), and the fix it just kept, if any, with
     * its point's [flags] (`TrackPoint`): a flagged one (over the activity's accuracy bound, or a network fix) draws in the
     * estimate's look. In the background the fix waits for the app's return (T150: no puck or camera work on a stopped map).
     * The terrain estimate's own fixes come through [showEstimate], not here.
     */
    fun onRecorder(drives: Boolean, kept: io.github.jasondorjeshort.dystopo.store.LocationFix?, flags: Int) {
        recorderDrivesPuck = drives
        if (kept == null || !drives || kept.source == io.github.jasondorjeshort.dystopo.app.tracking.TerrainSource.SOURCE) return
        val flagged = PuckRule.look(false, flags) == LocationPuck.Mode.FLAGGED
        val loc = Location(kept.source).apply {
            latitude = kept.lat
            longitude = kept.lon
            kept.accuracyM?.let { accuracy = it.toFloat() }
            kept.ele?.let { altitude = it }
            kept.speedMps?.let { speed = it.toFloat() }
            kept.courseDeg?.let { bearing = it.toFloat() }
            time = kept.time
            // T409: the fix's own elapsed stamp (the device's, or a replay's lag), else its age from its time when that is
            // plausible (a fix seconds old), else now: so a recorded flight is moved up to now as a live one is.
            elapsedRealtimeNanos = recordedElapsedMs(kept) * 1_000_000
        }
        Position.offer(loc, "recorder", injected = injectedLocation) // T429: the one position, in the background too
        main.post {
            if (!Foreground.started) {
                pendingRecorded = loc to flagged
                return@post
            }
            pendingRecorded = null
            onFix(loc, Origin.RECORDER, flagged)
        }
    }

    /** T409: when a recorder fix was taken, on the elapsed clock (see [onRecorder]). */
    private fun recordedElapsedMs(kept: io.github.jasondorjeshort.dystopo.store.LocationFix): Long {
        val now = SystemClock.elapsedRealtime()
        kept.elapsedMs?.takeIf { it in 1..now }?.let { return it }
        val age = System.currentTimeMillis() - kept.time
        return if (age in 0..RECORDED_AGE_PLAUSIBLE_MS) now - age else now
    }

    /** T251: the puck's grey look after this long without a fix: the activity's gap rule (the recording's, else the remembered one). */
    fun staleAfterMs(): Long = runCatching {
        PuckRule.staleAfterMs(io.github.jasondorjeshort.dystopo.app.tracking.Tracking.readyOrNull?.recorder?.profile ?: AppSettings.trackProfile())
    }.getOrNull() ?: PuckRule.DEFAULT_STALE_MS

    private fun puckAgeMs(): Long = SystemClock.elapsedRealtime() - puckFixAt

    private val staleCheck = Runnable { checkStale() }

    /** Main thread: checks again when the shown fix reaches the gap rule's age. */
    private fun scheduleStale() {
        main.removeCallbacks(staleCheck)
        if (lastLocation == null) return
        main.postDelayed(staleCheck, (staleAfterMs() - puckAgeMs()).coerceAtLeast(0) + 50)
    }

    private fun checkStale() {
        val last = lastLocation ?: return
        if (!puck.installed || puck.mode.grey || !Foreground.started) return // the next start schedules it again
        if (puckAgeMs() < staleAfterMs()) return scheduleStale()
        puck.show(last, LocationPuck.Mode.STALE) // T409: at the fix itself, nothing behind it
        puckAhead = null
        puckWasAhead = false
        staleShown++
    }

    /**
     * T251, the long-press card's first line: what the puck is, when [lat], [lon] is within [radiusM] of it; null otherwise.
     * Main thread.
     */
    fun puckMark(lat: Double, lon: Double, radiusM: Double): String? {
        val last = lastLocation ?: return null
        if (!puck.installed) return null
        val d = FloatArray(1)
        val at = puck.shownAt ?: last // T409: the puck may stand ahead of the fix
        Location.distanceBetween(lat, lon, at.latitude, at.longitude, d)
        if (d[0] > radiusM) return null
        val acc = if (last.hasAccuracy()) last.accuracy.toDouble() else null
        return PuckText.line(puck.mode, acc, puckAgeMs(), puckNetwork, AppSettings.units)
    }

    /** T251: the puck's state for `GET /location` and `GET /tracks` (any thread). */
    fun puckJson(): Map<String, Any?> {
        val l = lastLocation
        return linkedMapOf(
            "mode" to puck.mode.code, "source" to puckOrigin.code, "recorderDrives" to recorderDrivesPuck,
            "lat" to l?.latitude, "lon" to l?.longitude, "accuracyM" to l?.takeIf { it.hasAccuracy() }?.accuracy,
            "ageS" to if (l == null) null else puckAgeMs() / 1000.0, "staleAfterS" to staleAfterMs() / 1000.0,
            "recorderShown" to recorderShown, "mapFixesHeld" to mapFixesHeld, "staleShown" to staleShown,
            "pendingRecorded" to (pendingRecorded != null), "raised" to puck.raised,
            "aheadM" to puckAhead?.distanceM?.let { Math.round(it * 10) / 10.0 }, // T409: the puck stands this far ahead of its fix (Flying)
        )
    }

    /** T203: a GPS (or injected) fix within the activity's accuracy bound: it ends the estimate's hold on the puck. */
    private fun goodFix(loc: Location): Boolean {
        val p = loc.provider
        if (p == LocationManager.NETWORK_PROVIDER || p == LocationManager.PASSIVE_PROVIDER) return false
        return !loc.hasAccuracy() || loc.accuracy <= io.github.jasondorjeshort.dystopo.app.tracking.TerrainSource.boundM()
    }

    @Volatile private var lastGoodShownAt = 0L
    /** T203: poor fixes kept off the puck while the estimate held it. */
    @Volatile var terrainHeldFixes = 0L
        private set
    @Volatile var terrainShown = 0L
        private set

    /**
     * T203: the terrain source's estimate ([io.github.jasondorjeshort.dystopo.app.tracking.TerrainSource]): the puck as a
     * hollow dot with a dashed ring at [spreadM], the camera following as for a fix. Not within a second of a good fix
     * shown (an estimate made just before it). Any thread.
     */
    fun showEstimate(lat: Double, lon: Double, spreadM: Double, timeMs: Long) {
        main.post {
            if (SystemClock.elapsedRealtime() - lastGoodShownAt < 1_000) return@post
            val loc = Location(io.github.jasondorjeshort.dystopo.app.tracking.TerrainSource.SOURCE).apply {
                latitude = lat
                longitude = lon
                accuracy = spreadM.toFloat()
                time = timeMs
                elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos()
            }
            terrainShown++
            onFix(loc)
        }
    }

    /** T203: the estimate let go of the puck: back to the GPS look where it stands, until the next fix moves it. Any thread. */
    fun endEstimate() {
        main.post {
            val last = lastLocation
            // T251: only the estimate's own looks; a flagged or grey puck keeps its look until the next fix.
            if (last != null && puck.installed && (puck.mode == LocationPuck.Mode.ESTIMATE || puck.mode == LocationPuck.Mode.LOST)) {
                puck.show(last, if (puckAgeMs() >= staleAfterMs()) LocationPuck.Mode.STALE else LocationPuck.Mode.GPS)
                scheduleStale()
            }
        }
    }

    /** T203: the give-up: a grey dot on the last estimate, no ring, until a good fix. Any thread. */
    fun showLost() {
        main.post {
            val last = lastLocation ?: return@post
            if (puck.installed) puck.show(last, LocationPuck.Mode.LOST)
        }
    }

    /** T565b: when the shown position last moved (elapsed realtime ms; 0: not yet), and whether it moves now, in the view. */
    @Volatile var puckMovedAt = 0L
        private set

    fun movingInView(): Boolean {
        if (puckMovedAt == 0L || SystemClock.elapsedRealtime() - puckMovedAt > MOVING_MS) return false
        val at = lastLocation ?: return false
        val v = MapViewport.current ?: return true
        return at.longitude in v.minLon..v.maxLon && at.latitude in v.minLat..v.maxLat
    }

    @Volatile var puckUpdates = 0L
        private set
    @Volatile var puckUpdatesSkipped = 0L
        private set

    private fun movesPuck(a: Location, b: Location): Boolean =
        a.distanceTo(b) >= PUCK_MOVE_M || kotlin.math.abs(a.accuracy - b.accuracy) >= PUCK_MOVE_M

    /**
     * T150: the map's device fixes follow the app's foreground ([Foreground], from [MainActivity]'s `onStart` and
     * `onStop`): stopped in the background, where each fix ran the puck and follow mode on the main thread of a stopped map
     * once a second; started again at the next start (follow mode and the puck resume on the next fix). Track recording
     * (`tracking/TrackingService`, its own `LocationSource`) and navigation (`NavSession`'s own GPS listener) keep theirs.
     * Main thread.
     */
    fun setForeground(on: Boolean) {
        if (on) startDeviceLocation() else stopDeviceLocation()
        if (on) {
            // T251: the recorder's last fix from the background, then the grey look if even that is old.
            pendingRecorded?.let { (loc, flagged) -> pendingRecorded = null; if (recorderDrivesPuck) onFix(loc, Origin.RECORDER, flagged) }
            scheduleStale()
        }
    }

    /** Device fixes from GPS and network providers (main thread). No-op without permission, while injecting or in the background. */
    private fun startDeviceLocation() {
        if (injectedLocation || deviceListener != null || !Foreground.started || !hasLocationPermission()) return
        val lm = activity?.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return
        val listener = io.github.jasondorjeshort.dystopo.app.tracking.locationListener {
            if (it.provider == LocationManager.GPS_PROVIDER) io.github.jasondorjeshort.dystopo.app.gnss.Gnss.onDeviceFix() // T307: time to first fix
            if (!injectedLocation) onFix(it)
        }
        // T114: every provider the phone has, enabled or not (Android delivers once it is enabled): with the location
        // setting off at start, the map never heard a fix after it was turned on until the app restarted.
        val providers = listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER).filter {
            runCatching { it in lm.allProviders }.getOrDefault(false)
        }
        try {
            for (p in providers) lm.requestLocationUpdates(p, 1000L, 0f, listener, Looper.getMainLooper())
            deviceListener = listener
            deviceProviders = providers
            io.github.jasondorjeshort.dystopo.app.gnss.Gnss.onDeviceStart() // T307
        } catch (e: SecurityException) {
            styleError = "location: ${e.message}"
        }
    }

    private fun stopDeviceLocation() {
        val l = deviceListener ?: return
        (activity?.getSystemService(Context.LOCATION_SERVICE) as? LocationManager)?.removeUpdates(l)
        deviceListener = null
        deviceProviders = emptyList()
    }

    /**
     * Injects a location fix (tests): the puck moves there as if the GPS had reported it. Device fixes
     * are ignored from then on (an emulator reports its own default position, which would move the
     * puck away) until [useDeviceLocation].
     */
    fun injectLocation(
        lat: Double, lon: Double, accuracy: Float, bearing: Float?,
        altM: Double? = null, speed: Float? = null, lagMs: Long = 0, provider: String? = null,
    ): Map<String, Any?> {
        // T409: the height, speed and course a fix carries, and its age: [lagMs] before now, as a real fix arrives late.
        val lag = lagMs.coerceAtLeast(0)
        // T429: `provider` gps or network names the fix as that provider's (a GPS one reaches the GNSS view's own fix too).
        val name = when (provider?.lowercase()) { "gps" -> LocationManager.GPS_PROVIDER; "network" -> LocationManager.NETWORK_PROVIDER; "passive" -> LocationManager.PASSIVE_PROVIDER; else -> "dystopo-debug" }
        val loc = Location(name).apply {
            latitude = lat
            longitude = lon
            this.accuracy = accuracy
            bearing?.let { this.bearing = it }
            altM?.let { altitude = it }
            speed?.let { this.speed = it }
            time = System.currentTimeMillis() - lag
            elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos() - lag * 1_000_000
        }
        FixAges.record(loc) // T409
        injectedLocation = true
        if (name == LocationManager.GPS_PROVIDER) io.github.jasondorjeshort.dystopo.app.gnss.Gnss.injectFix(loc) // T429
        onMain {
            stopDeviceLocation()
            onFix(loc)
        }
        return locationJson()
    }

    /** Ends injection: the puck follows the device's own fixes again (when permitted). */
    fun useDeviceLocation(): Map<String, Any?> {
        injectedLocation = false
        Position.clearInjected() // T429
        onMain { startDeviceLocation() }
        return locationJson()
    }

    fun locationJson(): Map<String, Any?> {
        val layers = runCatching {
            onMain { map?.style?.layers?.map { it.id }?.let { ids -> LocationPuck.LAYERS.associateWith { ids.indexOf(it) } } }
        }.getOrNull()
        val l = lastLocation
        return mapOf(
            "puckInstalled" to puck.installed,
            "puckUpdates" to puckUpdates, "puckUpdatesSkipped" to puckUpdatesSkipped, // T41: unchanged fixes skipped
            "puckLayerIndex" to layers,
            "permission" to hasLocationPermission(),
            "injected" to injectedLocation,
            "deviceProviders" to deviceProviders,
            "deviceListening" to (deviceListener != null), // T150: false in the background
            "foreground" to Foreground.started,
            "last" to l?.let { mapOf("lat" to it.latitude, "lon" to it.longitude, "accuracy" to it.accuracy, "provider" to it.provider) },
            "puckMode" to puck.mode.code, "terrainShown" to terrainShown, "terrainHeldFixes" to terrainHeldFixes, // T203
            "puck" to puckJson(), // T251
        )
    }

    // ---- T162: the open view (OpenView in MapViewport.kt) ----

    /** What the map opened at, and what happened to the fix window after it. Main thread writes; any thread reads. */
    private class Opened(val choice: OpenView.Choice, val atWall: Long, val atElapsed: Long, val windowMs: Long, val fix: LastFix.Fix?, val saved: ViewAt?, val pack: ViewAt?) {
        @Volatile var window = if (choice.source == OpenView.Source.DEEP_LINK || choice.source == OpenView.Source.RESTORED) "none" else "open"
        @Volatile var endedAfterMs: Long? = null
        @Volatile var recentredTo: Map<String, Any?>? = null
        @Volatile var fixesInWindow = 0
        /** T382: rests taken as the app's own placement under a world open (the window kept open). */
        @Volatile var restsKept = 0
        /** T382: a fix that came in the window before the map existed (a slow cold start), taken at the map's first rest. */
        @Volatile var fixBeforeMap: LastFix.Fix? = null
        /** T382: the camera's moves and rests in the first [EVENTS_MAX] after open, each with its time since open. */
        val events: MutableList<Map<String, Any?>> = java.util.Collections.synchronizedList(ArrayList())
        fun event(what: String, sinceMs: Long) {
            if (events.size < EVENTS_MAX) events.add(linkedMapOf("what" to what, "afterMs" to sinceMs, "window" to window))
        }
    }

    private fun openEvent(what: String) {
        val o = opened ?: return
        o.event(what, SystemClock.elapsedRealtime() - o.atElapsed)
    }

    @Volatile private var opened: Opened? = null

    /** Where the app itself put the camera (the open view, its recentre, an activated pack's view): a rest there is not saved. */
    private var placed: ViewAt? = null

    /**
     * Called by [MainActivity] when it builds the map (main thread): what the camera opens at and the three candidates,
     * for `GET /camera` `openView`; starts the fix window ([OpenView.recentres]).
     */
    fun opened(choice: OpenView.Choice, fix: LastFix.Fix?, saved: ViewAt?, pack: ViewAt?) {
        val now = System.currentTimeMillis()
        opened = Opened(choice, now, SystemClock.elapsedRealtime(), OpenView.windowMs(choice.view, now), fix, saved, pack)
        placed = choice.view
    }

    /** A rest at this view is the app's own placement (`PackManager.jumpTo` for an activated pack), not saved. Main thread. */
    fun placedByApp(lat: Double, lon: Double, zoom: Double) {
        placed = ViewAt(lat, lon, zoom, 0.0, System.currentTimeMillis())
    }

    private fun endOpenWindow(why: String) {
        val o = opened ?: return
        if (o.window != "open") return
        o.window = why
        o.endedAfterMs = SystemClock.elapsedRealtime() - o.atElapsed
    }

    /** T162: a fix in the open window recentres the camera once when it is newer than the open view (main thread). */
    private fun openFix(fix: LastFix.Fix) {
        val o = opened ?: return
        if (o.window != "open") return
        val since = SystemClock.elapsedRealtime() - o.atElapsed
        o.event("fix", since)
        if (since > o.windowMs) { endOpenWindow("expired"); return }
        o.fixesInWindow++
        if (!OpenView.recentres(o.choice.view, fix, since, System.currentTimeMillis())) return
        val m = map ?: run { o.fixBeforeMap = fix; return } // T382: it was dropped; the map's first rest takes it
        recentreOnOpen(o, m, fix, since)
    }

    private fun recentreOnOpen(o: Opened, m: MapLibreMap, fix: LastFix.Fix, since: Long, beforeMap: Boolean = false) {
        placed = ViewAt(fix.lat, fix.lon, m.cameraPosition.zoom, 0.0, fix.at)
        lastCameraAt = SystemClock.elapsedRealtime()
        m.moveCamera(CameraUpdateFactory.newLatLng(LatLng(fix.lat, fix.lon)))
        o.recentredTo = linkedMapOf("lat" to fix.lat, "lon" to fix.lon, "afterMs" to since, "fixBeforeMap" to beforeMap)
        endOpenWindow("recentred")
    }

    /**
     * T162: the camera came to rest (main thread): saved unless the app put it there; a move away ends the open window.
     * T382: under a world open, a rest while the window is open is the app's own ([OpenView.restIsOwnPlacement]).
     */
    private fun atRest(m: MapLibreMap) {
        val c = m.cameraPosition
        val t = c.target ?: return
        opened?.let { o ->
            val since = SystemClock.elapsedRealtime() - o.atElapsed
            o.event("rest", since)
            if (o.window == "open" && since > o.windowMs) endOpenWindow("expired")
            val early = o.fixBeforeMap
            if (early != null && o.window == "open") {
                o.fixBeforeMap = null
                recentreOnOpen(o, m, early, since, beforeMap = true) // the map exists now (the rest under it was the open's own settling)
                return
            }
            if (OpenView.restIsOwnPlacement(o.choice.source, o.window == "open", since, o.windowMs)) {
                o.restsKept++ // the world view settling, not the user's move: not saved, the window stays open
                placed = ViewAt(t.latitude, t.longitude, c.zoom, c.bearing, System.currentTimeMillis())
                return
            }
        }
        val p = placed
        if (p != null && distanceM(p.lat, p.lon, t.latitude, t.longitude) < PLACED_TOLERANCE_M && kotlin.math.abs(p.zoom - c.zoom) < 0.01) return
        placed = null
        endOpenWindow("cameraMoved")
        SavedView.save(ViewAt(t.latitude, t.longitude, c.zoom, c.bearing, System.currentTimeMillis()))
    }

    /** `GET /camera` `openView`: which candidate won, the three candidates with their times, and the fix window. */
    fun openViewJson(): Map<String, Any?>? {
        val o = opened ?: return null
        fun view(v: ViewAt?) = v?.let { linkedMapOf("lat" to it.lat, "lon" to it.lon, "zoom" to it.zoom, "bearing" to it.bearing, "at" to it.at) }
        return linkedMapOf(
            "won" to o.choice.source.json,
            "openedAt" to o.atWall,
            "view" to view(o.choice.view),
            "fixAt" to o.fix?.movedAt, "savedAt" to o.saved?.at, "packAt" to o.pack?.at,
            "fix" to o.fix?.let { linkedMapOf("lat" to it.lat, "lon" to it.lon, "accuracy" to it.accuracyM, "at" to it.at, "movedAt" to it.movedAt) },
            "saved" to view(o.saved), "pack" to view(o.pack),
            "window" to linkedMapOf(
                "ms" to o.windowMs, "state" to o.window, "endedAfterMs" to o.endedAfterMs,
                "fixes" to o.fixesInWindow, "recentredTo" to o.recentredTo,
                "restsKept" to o.restsKept, "events" to synchronized(o.events) { o.events.toList() },
            ),
            "lastFix" to LastFix.json(),
            "savedNow" to view(SavedView.get()), "savedWrites" to SavedView.writes,
        )
    }

    private fun distanceM(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val out = FloatArray(1)
        Location.distanceBetween(lat1, lon1, lat2, lon2, out)
        return out[0].toDouble()
    }

    // ---- T93, T100: recentre (controls/Recenter, controls/MapOrientation) ----

    /** T100: our own camera moves (controls/MapOrientation) count as camera activity for [idle]. */
    fun noteCameraMove() {
        lastCameraAt = SystemClock.elapsedRealtime()
    }

    /** Screen distance (px) of the last fix from the map view's centre; null without a fix or a map. */
    fun fixOffsetPx(): Double? = onMain {
        val m = map ?: return@onMain null
        val v = mapView ?: return@onMain null
        val fix = lastLocation ?: return@onMain null
        val p = m.projection.toScreenLocation(LatLng(fix.latitude, fix.longitude))
        val c = io.github.jasondorjeshort.dystopo.app.controls.MapOrientation.centrePx(m, v.width, v.height) // T518: within the camera's padding
        Math.hypot((p.x - c.x).toDouble(), (p.y - c.y).toDouble())
    }

    // ---- T61: camera modes for navigation; T100: a view of the app's one orientation state ----

    /**
     * FREE: the user moves the map (not following). FOLLOW: centred on each fix, north up (or as the user turned
     * it). HEADING_UP: centred and turned to the heading. Since T100 these are [MapOrientation]'s state seen from
     * navigation ([io.github.jasondorjeshort.dystopo.app.controls.OrientationRules.cameraMode]); setting one sets it.
     */
    enum class CameraMode { FREE, FOLLOW, HEADING_UP }

    var cameraMode: CameraMode
        get() = MapOrientation.cameraMode
        set(v) { MapOrientation.setCameraMode(v, "nav") }

    val followMoves: Long get() = MapOrientation.followMoves

    /** Eases the camera to a fix when following, at [zoom] if given (navigation's first fix); the bearing follows the orientation. */
    @Suppress("UNUSED_PARAMETER")
    fun follow(lat: Double, lon: Double, headingDeg: Double?, zoom: Double? = null) = MapOrientation.followTo(lat, lon, zoom)

    companion object {
        /** T162: a rest this close to where the app put the camera (at the same zoom) is the app's placement, not saved. */
        const val PLACED_TOLERANCE_M = 1.0
        /** T382: how many camera moves and rests after open `GET /camera` `openView.window.events` lists. */
        const val EVENTS_MAX = 24

        /** How long everything must stay settled before the map counts as idle. */
        const val QUIET_MS = 500L

        /** T409: a recorded fix without an elapsed stamp whose time is at most this old is taken as that old (else as now). */
        const val RECORDED_AGE_PLAUSIBLE_MS = 60_000L
        /** A fix closer than this to the shown one (and with an accuracy this close) does not redraw the puck (T41). */
        const val PUCK_MOVE_M = 0.5f

        /** A partial frame with nothing pending and no new frame for this long gets a repaint ([kickRepaint]). */
        const val STUCK_MS = 2_000L

        /** T602: how often a picture that is not whole is looked at. */
        const val LOOK_MS = 500L

        /** T565b: the position moves while its last move is no older. */
        const val MOVING_MS = 15_000L

        /** T265: the map's least zoom (3 before): the world fits a phone screen. */
        const val MIN_ZOOM = 1.0

        /** Pause between the two snapshots of [stableSnapshot] (symbol fades take 300 ms). */
        const val STABLE_GAP_MS = 350L

        /** Two snapshots agree when at most this share of the sampled pixels differ. */
        const val STABLE_SHARE = 0.002
        const val MAX_STABLE_ROUNDS = 8

        private val NATIVE_FIELD = runCatching {
            MapView::class.java.getDeclaredField("nativeMapView").apply { isAccessible = true }
        }.getOrNull()

        private fun round4(d: Double) = Math.round(d * 10_000) / 10_000.0
    }
}
