package io.github.jasondorjeshort.dystopo.app.viewshed

import android.os.Handler
import android.os.Looper
import android.os.Process
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import io.github.jasondorjeshort.dystopo.app.AppSettings
import io.github.jasondorjeshort.dystopo.app.DystopoApp
import io.github.jasondorjeshort.dystopo.app.horizon.HorizonData
import io.github.jasondorjeshort.dystopo.app.terrain.TerrainRead
import io.github.jasondorjeshort.dystopo.dem.PeakSort
import io.github.jasondorjeshort.dystopo.dem.PeakView
import io.github.jasondorjeshort.dystopo.dem.Viewshed
import io.github.jasondorjeshort.dystopo.dem.ViewshedResult
import io.github.jasondorjeshort.dystopo.horizon.HorizonPlace
import io.github.jasondorjeshort.dystopo.horizon.HorizonPoint
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import io.github.jasondorjeshort.dystopo.app.objectStateOf

/**
 * T182: "What can I see from here" on the phone: [start] from a long-pressed point or [startAtPosition] from the fix,
 * the sweep ([Viewshed.compute]) and the peaks ([Viewshed.readPeaks], [Viewshed.peaks]) on one background thread at
 * background priority, never the UI thread; the result drawn by [overlay] and listed by the sheet ([ViewshedSheet]).
 *
 * The DEM is T340's merged read ([TerrainRead]), as the Horizon view and the Panorama read it: per cell the deepest offline
 * map or downloaded area that holds it first, a coarser one where it ends, then (T396, the owner, 2026-11-29: "Read online")
 * the online source under the fetcher's rules (its cache first, then the network within the Mobile data and session limits),
 * each map through its own small pyramid made for the sweep and dropped after it. The read is the Panorama's: the
 * [Viewshed.plan]'s three windows for the range, nothing more. Where nothing answered the overlay hatches the ground (no data,
 * nothing known beyond). T396: the peaks are [HorizonData.readPeaksAt]'s, the Horizon view's (the open maps and the areas
 * kept as tiles, T569: in the order the map draws them), at [Viewshed.peakZoom]. The range is [AppSettings.viewRangeKm].
 *
 * T396 (T397's rule): a press (`longpress`, `route`) on a named feature within [pressRadiusM] stands on it, as the Horizon
 * view's "Sky from here" does ([HorizonData.pointFor]), and the sweep runs under the summit rule
 * ([io.github.jasondorjeshort.dystopo.dem.SummitRule]: the feature's name and tag; an unnamed press gets the rule with
 * neither, as the Horizon view's chosen point does, so a press near an unnamed top stands on it and one on a slope stays
 * within a metre). The phone's position (`position`) is never moved nor raised.
 *
 * Compose state is written on the main thread; a newer [start] supersedes a running one (its result is dropped).
 */
object ViewshedSession {
    /**
     * One finished viewshed: the inputs, the result, the peaks (all tested; [inView] those seen) and the timings. T396:
     * [lat], [lon] where it stood ([point]: the named feature a press stood on, with its tag, or the press itself), [pressLat],
     * [pressLon] the press, [pressRadiusM] how far it looked for a feature (null: it did not), [summit] whether the summit
     * rule was on, [terrain] what the read took its cells from, [peakMaps] and [peakKinds] the sources that gave the names.
     */
    class Done(
        val lat: Double, val lon: Double, val rangeKm: Int, val source: String, val result: ViewshedResult,
        val peaks: List<PeakView>, val peakZoom: Int, val peakTiles: Int, val timingsMs: Map<String, Double>, val demPacks: List<String>,
        val point: HorizonPoint = HorizonPoint(lat, lon), val pressLat: Double = lat, val pressLon: Double = lon, val pressRadiusM: Double? = null,
        val summit: Boolean = false, val terrain: TerrainRead.Answered? = null, val peakMaps: List<String> = emptyList(), val peakKinds: List<String> = emptyList(),
        val peakOnline: io.github.jasondorjeshort.dystopo.app.horizon.OnlinePeaks.Result? = null, // T403: the online read of the names
    ) {
        val inView: List<PeakView> get() = peaks.filter { it.visible }

        /** T396: the sheet's line of what was read ([ViewshedText.readFrom]). */
        val readLine: String? get() = ViewshedText.readFrom(terrain?.text, HorizonData.namesFrom(peakMaps, peakKinds))
    }

    /** T396: a press within this many dp of a named feature stands on it (a fingertip, as the long-press card's own reach), when wider than [HorizonData.FEATURE_PRESS_M]. */
    const val PRESS_DP = 24.0

    /**
     * T396: how far from a press at [lat] a named feature is looked for: [HorizonData.FEATURE_PRESS_M] (T197's 100 m), or a
     * fingertip ([PRESS_DP]) at the map's zoom when wider. The map's projection is read on the main thread only; elsewhere
     * (a debug route's thread) the 100 m.
     */
    fun pressRadiusM(lat: Double): Double {
        val perDp = if (Looper.myLooper() == Looper.getMainLooper()) runCatching { DystopoApp.instance.map.map?.projection?.getMetersPerPixelAtLatitude(lat) }.getOrNull() else null
        return maxOf(HorizonData.FEATURE_PRESS_M, (perDp ?: 0.0) * PRESS_DP)
    }

    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor { r ->
        Thread({ Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND); r.run() }, "viewshed").apply { isDaemon = true }
    }
    private val generation = AtomicInteger()

    val overlay = ViewshedOverlay()

    /** The sheet is up (a viewshed asked for and not closed). */
    var open by objectStateOf(false)
        private set

    /** A sweep is running. */
    var running by objectStateOf(false)
        private set

    /** The range the running or last sweep looks, km. */
    var rangeKm by objectStateOf(AppSettings.viewRangeKm)
        private set

    var done by objectStateOf<Done?>(null)
        private set

    /** What went wrong with the last request (no DEM there, no fix), shown in the sheet; null when fine. */
    var error by objectStateOf<String?>(null)
        private set

    var sort by objectStateOf(PeakSort.DISTANCE)
        private set

    /** The peak the sheet's tap showed on the map, or null. */
    var selected by objectStateOf<PeakView?>(null)
        private set

    @Volatile var requests = 0
        private set
    @Volatile var lastSource: String? = null
        private set

    /** T429: where the last viewshed from the position stood (`lat`, `lon`, `provider`, `from`: `position` read from the one position, `lastFix` from the open view's last fix). */
    @Volatile var lastOrigin: Map<String, Any?>? = null
        private set

    /**
     * Starts a viewshed from ([lat], [lon]); [source] is `longpress`, `position` or `route`. Any thread. T396: [radiusM] how far
     * a named feature is looked for (null: [pressRadiusM] for a press, none from the position; 0: none); [fix] the point is the
     * phone's position (no feature looked for, no summit rule).
     */
    fun start(lat: Double, lon: Double, source: String, km: Int = AppSettings.viewRangeKm, radiusM: Double? = null, fix: Boolean = source == POSITION) {
        requests++
        lastSource = source
        val radius = if (fix) null else radiusM ?: pressRadiusM(lat)
        val gen = generation.incrementAndGet()
        ui {
            open = true
            running = true
            rangeKm = km
            error = null
            selected = null
            done = null
            overlay.clear()
            DystopoApp.instance.map.mapView?.let { overlay.bind(it) }
        }
        worker.execute {
            val out = runCatching { compute(lat, lon, km, source, radius, fix) }
            ui {
                if (gen != generation.get()) return@ui
                running = false
                out.onSuccess { d ->
                    done = d
                    overlay.show(d)
                }.onFailure { e -> error = e.message ?: e.toString() }
            }
        }
    }

    /**
     * From the phone's position (T429: the one position's fix as taken, `app/Position.kt`, as the sky views stand on, never
     * the terrain estimate; else the open view's last fix); false (and the sheet says so) without one.
     */
    fun startAtPosition(source: String = POSITION): Boolean {
        val loc = io.github.jasondorjeshort.dystopo.app.Position.location()
        val fix = loc?.let { it.latitude to it.longitude } ?: runCatching { io.github.jasondorjeshort.dystopo.app.LastFix.get() }.getOrNull()?.let { it.lat to it.lon }
        lastOrigin = io.github.jasondorjeshort.dystopo.app.Position.brief(loc)?.plus("from" to "position")
            ?: fix?.let { linkedMapOf("lat" to it.first, "lon" to it.second, "provider" to null, "from" to "lastFix") }
        if (fix == null) {
            ui { open = true; running = false; done = null; error = ViewshedText.NO_FIX }
            return false
        }
        start(fix.first, fix.second, source, fix = true)
        return true
    }

    /** The source of a viewshed from the phone's position (never moved nor raised: T397). */
    const val POSITION = "position"

    fun close() {
        generation.incrementAndGet()
        ui {
            open = false
            running = false
            done = null
            error = null
            selected = null
            overlay.clear()
        }
    }

    fun sortBy(s: PeakSort) = ui { sort = s }

    /** The view range chosen in Map options: through the settings parser, so it is stored and synced like the Settings row. */
    fun setRange(km: Int) {
        Thread({
            try {
                io.github.jasondorjeshort.dystopo.app.SettingsRoutes(DystopoApp.instance).apply(io.github.jasondorjeshort.dystopo.app.SettingsRoutes.Parsed.Ok.of(io.github.jasondorjeshort.dystopo.app.AppSettings.VIEW_RANGE, km))
            } finally {
                ui { io.github.jasondorjeshort.dystopo.app.SettingsUi.revision++ }
            }
        }, "viewshed-range").start()
    }

    /** The sheet's top edge in window pixels (0: not drawn), so a shown peak lands in the map above it. */
    @Volatile var sheetTopPx = 0f

    /**
     * Shows [p] on the map: a marker with its name, the camera moved onto it (the zoom kept, at least 11), the peak in the
     * middle of the map above the sheet rather than under it. Main thread.
     */
    fun select(p: PeakView) {
        selected = p
        overlay.mark(p)
        val app = DystopoApp.instance
        val map = app.map.map ?: return
        val zoom = maxOf(map.cameraPosition.zoom, 11.0)
        val view = app.map.mapView
        val density = view?.resources?.displayMetrics?.density ?: 1f
        val heightPx = view?.height?.toFloat() ?: 0f
        val shiftDp = if (sheetTopPx > 0 && heightPx > sheetTopPx) (heightPx / 2 - sheetTopPx / 2) / density else 0f
        val mpp = map.projection.getMetersPerPixelAtLatitude(p.peak.lat) * Math.pow(2.0, map.cameraPosition.zoom - zoom)
        val centreLat = p.peak.lat - shiftDp * mpp / 111_320.0
        map.animateCamera(CameraUpdateFactory.newLatLngZoom(LatLng(centreLat, p.peak.lon), zoom), 600)
    }

    /** The peaks in view in the sheet's order. */
    fun listed(): List<PeakView> = done?.let { sort.sort(it.inView) } ?: emptyList()

    /**
     * The sweep itself (the worker, or a debug route's thread). T396: [radiusM] how far from the press a named feature is
     * looked for (null or 0: none); [fix] the phone's position (no summit rule). Throws with [ViewshedText.NO_DEM] where
     * nothing could answer, [ViewshedText.NO_DEM_ONLINE] where the online source was asked and nothing answered at the point.
     */
    fun compute(lat: Double, lon: Double, km: Int, source: String = "bench", radiusM: Double? = null, fix: Boolean = source == POSITION): Done {
        val t = LinkedHashMap<String, Double>()
        var t0 = System.nanoTime()
        fun lap(name: String) { val n = System.nanoTime(); t[name] = Math.round((n - t0) / 1e5) / 10.0; t0 = n }
        val rangeM = km * 1000.0
        // T396: on a named feature within the press's reach, as "Sky from here" stands (its name and tag for the rule).
        val point = if (!fix && radiusM != null && radiusM > 0) HorizonData.pointFor(lat, lon, radiusM) else HorizonPoint(lat, lon)
        lap("featureMs")
        val summit = if (fix) null else HorizonPlace.summitRule(point)
        val plan = Viewshed.plan(point.lat, point.lon, rangeM)
        val (terrain, answered) = TerrainRead.open().use { r -> // T340's merged read; T396: with the online source, as the Panorama's
            if (r.sources.isEmpty()) throw IllegalStateException(ViewshedText.NO_DEM)
            Viewshed.terrain(plan) { w -> r.read(w) } to r.answered()
        }
        lap("demMs")
        if (terrain.elevationAt(point.lat, point.lon).isNaN()) {
            throw IllegalStateException(if (answered.counts["onlineAsked"] == true) ViewshedText.NO_DEM_ONLINE else ViewshedText.NO_DEM)
        }
        val result = Viewshed.compute(terrain, plan, summit = summit)
        lap("sweepMs")
        val peakZoom = Viewshed.peakZoom(point.lat, rangeM)
        val read = HorizonData.readPeaksAt(point.lat, point.lon, rangeM, peakZoom, io.github.jasondorjeshort.dystopo.packs.Holdings.Purpose.NAMES, label = point.name, view = io.github.jasondorjeshort.dystopo.app.horizon.OnlinePeaks.View.VIEWSHED) // T421: its row's title; T396: the Horizon view's sources and order; T403: online, kept
        lap("peakReadMs")
        val peaks = Viewshed.peaks(terrain, result, read.found)
        lap("peakTestMs")
        return Done(
            point.lat, point.lon, km, source, result, peaks, peakZoom, read.tiles, t, answered.maps,
            point, lat, lon, radiusM?.takeIf { !fix && it > 0 }, summit != null, answered, read.maps, read.kinds, read.online,
        )
    }

    private fun ui(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) block() else main.post(block)
    }

    /** `GET /viewshed`. */
    fun json(): Map<String, Any?> {
        val d = done
        return linkedMapOf(
            "open" to open, "running" to running, "rangeKm" to rangeKm, "setting" to AppSettings.viewRangeKm,
            "error" to error, "requests" to requests, "lastSource" to lastSource, "lastOrigin" to lastOrigin, "sort" to sort.key, // T429: lastOrigin
            "selected" to selected?.peak?.name,
            "result" to d?.let { r ->
                linkedMapOf(
                    "lat" to r.lat, "lon" to r.lon, "rangeKm" to r.rangeKm, "source" to r.source,
                    // T396: the press, the feature it stood on (name, tag) and whether the summit rule was on (`viewshed.observer`).
                    "point" to linkedMapOf("name" to r.point.name, "tagM" to r.point.tagM, "pressLat" to r.pressLat, "pressLon" to r.pressLon, "radiusM" to r.pressRadiusM, "summitRule" to r.summit),
                    "viewshed" to r.result.json(), "timingsMs" to r.timingsMs, "demPacks" to r.demPacks,
                    "seenWithin300mPct" to r.result.seenWithinPct(300.0).takeIf { it.isFinite() }?.let { Math.round(it * 10) / 10.0 }, "nearRingBearings" to r.result.nearRingBearings, // T397's figures
                    "terrain" to r.terrain?.json(), // T396: the merged read (`text`, `maps`, `online`, `complete`, `cells`, `tiles`, `bytes`, `onlineTiles`, `onlineBytes`)
                    "peakZoom" to r.peakZoom, "peakTiles" to r.peakTiles, "peakMaps" to r.peakMaps,
                    "peakSources" to r.peakMaps.mapIndexed { i, m -> linkedMapOf("name" to m, "kind" to r.peakKinds.getOrNull(i)) },
                    "peakOnline" to r.peakOnline?.json(), // T403
                    "peaksConsidered" to r.peaks.size, "peaksInView" to r.inView.size,
                    "listed" to listed().map { it.json() },
                )
            },
            "overlay" to overlay.json(),
            "strings" to linkedMapOf(
                "title" to ViewshedText.TITLE, "legend" to ViewshedText.LEGEND, "dataStopped" to ViewshedText.DATA_STOPPED,
                "status" to d?.let { ViewshedText.done(it.rangeKm, AppSettings.units, it.result.ms, it.inView.size, it.point.name) },
                "read" to d?.readLine, // T396
                "noPeaks" to d?.takeIf { it.inView.isEmpty() }?.let { ViewshedText.noPeaks(it.peakTiles, it.peakMaps.size, it.peakOnline?.reason) }, // T396; T403
                "rows" to listed().map { "${it.peak.name}: ${ViewshedText.peakLine(it, AppSettings.units)}" },
            ),
        )
    }
}
