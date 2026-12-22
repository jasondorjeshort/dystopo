package io.github.jasondorjeshort.dystopo.app.horizon

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.liveRegion // T515
import androidx.compose.ui.semantics.stateDescription // T515
import androidx.compose.ui.text.font.FontWeight
import io.github.jasondorjeshort.dystopo.app.help.HelpIcon
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.platform.testTag
import io.github.jasondorjeshort.dystopo.app.AppSettings
import io.github.jasondorjeshort.dystopo.app.DystopoApp
import io.github.jasondorjeshort.dystopo.app.SettingsRoutes
import io.github.jasondorjeshort.dystopo.app.SettingsUi
import io.github.jasondorjeshort.dystopo.app.firstrun.Screens
import io.github.jasondorjeshort.dystopo.app.gnss.Gnss
import io.github.jasondorjeshort.dystopo.app.gnss.GnssPalette
import io.github.jasondorjeshort.dystopo.app.gnss.GnssText
import io.github.jasondorjeshort.dystopo.app.gnss.GnssUi
import io.github.jasondorjeshort.dystopo.app.gnss.OrientationRow
import io.github.jasondorjeshort.dystopo.app.gnss.PlotGeometry
import io.github.jasondorjeshort.dystopo.app.gnss.SatellitesSection
import io.github.jasondorjeshort.dystopo.app.gnss.SkyPlot
import io.github.jasondorjeshort.dystopo.app.gnss.plotSats
import io.github.jasondorjeshort.dystopo.app.gnss.sunMark
import io.github.jasondorjeshort.dystopo.app.help.HelpText
import io.github.jasondorjeshort.dystopo.app.settings.SettingsGroup
import io.github.jasondorjeshort.dystopo.dem.PeakView
import io.github.jasondorjeshort.dystopo.gnss.GnssHealth
import io.github.jasondorjeshort.dystopo.gnss.SkyPlotOrientation
import io.github.jasondorjeshort.dystopo.horizon.HorizonLayer
import io.github.jasondorjeshort.dystopo.horizon.HorizonLabels
import io.github.jasondorjeshort.dystopo.horizon.HorizonLayers
import io.github.jasondorjeshort.dystopo.horizon.HorizonPlace
import io.github.jasondorjeshort.dystopo.horizon.LookDown
import io.github.jasondorjeshort.dystopo.horizon.PeakRim
import io.github.jasondorjeshort.dystopo.horizon.RimBox
import io.github.jasondorjeshort.dystopo.horizon.RimGeometry
import io.github.jasondorjeshort.dystopo.horizon.SkyNames
import io.github.jasondorjeshort.dystopo.horizon.RimPt
import io.github.jasondorjeshort.dystopo.horizon.TownRim
import io.github.jasondorjeshort.dystopo.render.UnitFormat
import java.time.LocalDate
import kotlin.math.abs
import kotlin.math.hypot
import io.github.jasondorjeshort.dystopo.app.objectStateOf

/**
 * T308: whether the Horizon view is open (Settings › Navigation and tracking › "Horizon view ›", `POST /horizon/ui?open=1`
 * or `POST /gnss/ui?open=1` in debug builds), the peak a tap picked, the day the Sun layer shows, a scroll a debug route
 * asked for, and what the view last drew ([drawn], `GET /horizon` `drawn`).
 */
object HorizonUi {
    /** Whether a sky view is open; T326 (wave 45's choice (i)): true for either, the Horizon view or the Panorama ([view]). */
    var open by objectStateOf(false)
        private set

    /**
     * T326: which sky view shows while [open]: the Horizon view (the round plot) or the Panorama (`app/panorama/`). The
     * switch sets it ([show]); [close] returns it to the Horizon view, so the settings row and "Sky from here" open that.
     */
    var view by objectStateOf(io.github.jasondorjeshort.dystopo.horizon.SkyView.HORIZON)
        private set

    /** T326: shows sky view [v] (the switch, main thread): the place and a pick stay; opening is [open]'s or [openAt]'s. */
    fun show(v: io.github.jasondorjeshort.dystopo.horizon.SkyView) {
        if (v == io.github.jasondorjeshort.dystopo.horizon.SkyView.MAP || v == view) return
        view = v
        layerReason = null // T499
        drawn = null
        names = emptyList()
        townNames = emptyList()
        flightMarks = emptyList()
        scrollTo = 0
    }

    /** The peak a tap on its label or its row picked (its name and bearing), or null. */
    var selected by objectStateOf<String?>(null)

    /** The day the Sun layer shows: null for today at the point (debug: `POST /horizon?date=`). */
    var date by objectStateOf<LocalDate?>(null)

    /** A scroll of the control area a debug route asked for (px from its top), done once. */
    var scrollTo by objectStateOf<Int?>(null)

    /**
     * T499: the muted layer button a tap asked about (its reason shows under the toggles, `LayerToggles`), or null. Every sky
     * view's toggles read it; let go by a second tap, and when the view opens, moves or closes.
     */
    var layerReason by objectStateOf<HorizonLayer?>(null)

    /**
     * T499, debug only (`POST /horizon?sunAt=`): the instant the Horizon view's Sun layer is drawn for (the sun now and its
     * day), or null for the clock; as the Panorama's `PanoramaUi.sunAtMs`. In memory only.
     */
    var sunAtMs by objectStateOf<Long?>(null)

    @Volatile var drawn: Map<String, Any?>? = null

    /**
     * T309: where the view's "Map | Horizon" switch was last laid out (left, top, right, bottom), or null. T315: px in the
     * Compose root, as the map's elements are in `GET /layout`, so the two rectangles compare as they are.
     */
    @Volatile var switchPx: List<Int>? = null

    /** T514: counts the round plot's layouts landed (Compose state: the view draws a new one at once). */
    var namesLanded by objectStateOf(0)

    /** The rim's names as last drawn (the plot's taps read them). */
    @Volatile var names: List<PlacedName> = emptyList()

    /** T309: the keys of the names last drawn, as Compose state (the list's bold rows read it; written from the draw only on a change). */
    var namedKeys by objectStateOf<Set<String>>(emptySet())

    /** T419: the towns the round plot last named (`HorizonData.townKey`), for `GET /horizon` `towns.named` and `drawn.townsDrawn`. */
    @Volatile var townNames: List<io.github.jasondorjeshort.dystopo.horizon.TownView> = emptyList()

    /** T312: the flight a tap on its dot, its name or its row picked (its hex code), whose card shows; or null. */
    var selectedFlight by objectStateOf<String?>(null)

    /** T312: the flights as last drawn: each dot, its name's box when named (the plot's taps and `drawn` read them). */
    @Volatile var flightMarks: List<FlightMark> = emptyList()

    /**
     * T317: the point the view is drawn for in place of the fix ("Sky from here" on the long-press card, `POST /horizon/ui?lat=&lon=`),
     * or null at the fix. In memory only (the app reopens at the fix), never snapped back on a timer. T321: also a picked
     * peak's "View from here" ([viewFrom]) and the switch's "Horizon" with a place selected on the map
     * (`ViewSwitch.openAtSelection`). T510: read from the one holder, [ViewLocationHolder] (written through [openAt], [back], [open]
     * and [setAltitude]): the place outlives the view, so the switch's "Map" and system Back keep it (the map marks it,
     * `ViewLocationOverlay`, and the switch with nothing selected reopens there); "Back to here" and an opening at the fix let it go.
     */
    val point: io.github.jasondorjeshort.dystopo.horizon.HorizonPoint?
        get() = ViewLocationHolder.point

    /**
     * T408: the session's choice of "Looking up" (false) or "Looking down" (true) made on the view, or null to follow the
     * activity (down while Flying). In memory only: the app restarts following the activity again. Not a setting (ADR 0044:
     * one practice, the view follows the activity, overridden in place).
     */
    var lookOverride by objectStateOf<Boolean?>(null)

    /** T424: when the view was last opened (`elapsedRealtime`), and its first frames: what the plot drew, for `drawn.firstFrames`. */
    @Volatile private var openedMs = 0L
    private val frames = java.util.concurrent.ConcurrentLinkedQueue<Map<String, Any?>>()

    /**
     * T424: notes one composed frame of the plot within 3 s of opening (looking down, land drawn, the land pending, the rim).
     * T534: how far from the view's place [pos] the horizon drawn, [h], was swept (`fromM`, metres; null: no land drawn) and
     * the [water] spans drawn on it, and the same for the horizon the [names] drawn were read on (`namesFromM`); the Panorama
     * notes its own frames here too.
     */
    fun noteFrame(down: Boolean, land: Boolean, pending: Boolean, beyondDeg: Double, h: Gnss.HorizonState? = null, pos: Pair<Double, Double>? = null, water: Int = 0, names: Gnss.HorizonState? = null) {
        val t = android.os.SystemClock.elapsedRealtime() - openedMs
        if (t > 3000 || frames.size >= 40) return
        fun fromM(s: Gnss.HorizonState?): Long? = if (s == null || pos == null) null else Math.round(io.github.jasondorjeshort.dystopo.gpx.TrackStats.distanceM(s.lat, s.lon, pos.first, pos.second))
        frames += linkedMapOf("ms" to t, "down" to down, "land" to land, "pending" to pending, "sky" to (!land && !pending), "beyondDeg" to beyondDeg,
            "fromM" to if (land) fromM(h) else null, "waterSpans" to water, "namesFromM" to fromM(names)) // T534
    }

    /** T424: the frames noted since the view was last opened. */
    fun firstFrames(): List<Map<String, Any?>> = frames.toList()

    /**
     * T424: sky view [v] came on screen at [ms] (its first composition): the frames count from here. T534: and what it drew
     * before stands in no more ([SkyOpening]). Main thread.
     */
    fun markOpened(v: io.github.jasondorjeshort.dystopo.horizon.SkyView, ms: Long) {
        openedMs = ms
        frames.clear()
        SkyOpening.opened(v, ms)
    }

    /** T534: how often a sky view was opened again in place ([openedAgain]): the views read it, so they draw at once. */
    var openings by objectStateOf(0)
        private set

    /**
     * T534: the app came back with a sky view open, or the views went to another place (`ViewLocationHolder`): as an opening,
     * the last place's land, names and water stand in no more, and the first frames count from here. Main thread.
     */
    fun openedAgain() {
        val ms = android.os.SystemClock.elapsedRealtime()
        openedMs = ms
        frames.clear()
        SkyOpening.afresh(ms)
        openings++
    }

    /** T408: whether the view looks down now ([LookDown.down]: the activity, picked or remembered, and [lookOverride]). */
    fun lookingDown(): Boolean = LookDown.down(io.github.jasondorjeshort.dystopo.app.readout.LiveReadout.activity(), lookOverride)

    /** T408: whether the activity is Flying (the fix's altitude then stands the view in the air, whichever way it looks). */
    fun flying(): Boolean = io.github.jasondorjeshort.dystopo.app.readout.LiveReadout.activity() == io.github.jasondorjeshort.dystopo.model.Activity.AIR

    /**
     * T408: the altitude (metres above sea level) the view stands at: a chosen point's own (debug `altM=`; null on the
     * ground), else at the fix the fix's altitude while Flying or looking down ([down]), else null (eye height).
     */
    fun altitudeFor(point: io.github.jasondorjeshort.dystopo.horizon.HorizonPoint?, fix: android.location.Location?, down: Boolean): Double? =
        if (point != null) point.altM else if (down || flying()) Gnss.altitudeM(fix) else null

    /** T408: the horizon the view stands on: at [point] (else the fix) under its summit rule, at its altitude ([altitudeFor]); null while swept. */
    fun horizonFor(point: io.github.jasondorjeshort.dystopo.horizon.HorizonPoint?, fix: android.location.Location?, down: Boolean): Gnss.HorizonState? {
        val pos = HorizonPlace.source(point, fix?.latitude, fix?.longitude) ?: return null
        // T415: at the fix the view follows it (the last horizon stands in while the next is swept, the sweeps paced).
        return Gnss.horizonAt(pos.first, pos.second, HorizonPlace.summitRule(point), altitudeFor(point, fix, down), follow = point == null)
    }

    /** T415: the horizon the view draws now with its peaks (the swap waits for the new one's names). */
    @Volatile private var shown: Gnss.HorizonState? = null

    /** T415: frames where the last skyline and its names stayed up while the new one's names were read. */
    val namesHeld = java.util.concurrent.atomic.AtomicLong()

    /**
     * T415: the horizon to draw and its peaks ([wantPeaks]: the Peaks layer on). A new horizon followed from the fix is
     * drawn once its peaks are read, so the skyline, the names and the list change in one frame; meanwhile the last one
     * and its names stay up (T534: not across an opening, [SkyOpening]). A chosen point's, the first one, or one without a profile is drawn as it comes.
     */
    fun settle(fresh: Gnss.HorizonState?, wantPeaks: Boolean): Pair<Gnss.HorizonState?, HorizonData.Peaks?> {
        if (fresh == null) {
            shown = null
            return null to null
        }
        val freshPeaks = if (wantPeaks) HorizonData.peaksFor(fresh) else null
        val s = shown
        if (!wantPeaks || freshPeaks != null || s == null || s === fresh || !SkyOpening.drew(s) || fresh.profile == null || !fresh.follow || !s.follow || s.aloft != fresh.aloft) {
            shown = fresh
            return fresh to freshPeaks
        }
        val kept = HorizonData.peaksKept(s) ?: run {
            shown = fresh
            return fresh to null
        }
        namesHeld.incrementAndGet()
        return s to kept
    }

    /** T408: sets the chosen point's altitude (debug `altM=`; null: on the ground), the view staying where it stands. Main thread. */
    fun setAltitude(altM: Double?) {
        ViewLocationHolder.setAltitude(altM) // T510
    }

    /** Makes the Compose state on the main thread (`MainActivity.onCreate`), before a debug route's thread reads it (T226). */
    fun prepare() {
        open; view; selected; date; scrollTo; namedKeys; selectedFlight; point; lookOverride; layerReason; sunAtMs; namesLanded; openings
        ViewLocationHolder.prepare() // T510
    }

    /**
     * Opens the view at the fix: the Settings row, the weak-signal line (the phone's own sky), the help's `show`, debug
     * `open=1`. T510: an opening at the fix lets a kept place go ([ViewLocationHolder.release]).
     */
    fun open() {
        GnssUi.resetUi()
        layerReason = null // T499
        selected = null
        ViewLocationHolder.release(io.github.jasondorjeshort.dystopo.horizon.ViewEvent.OPEN_AT_FIX) // T317: at the fix; T510: the kept place let go
        open = true
    }

    /**
     * T317: opens the view at [p] (main thread): the satellites and flights hidden, the place line saying where it stands.
     * T510: [via] the way in (`GET /horizon` `marker.via`); a point within 50 m of the fix with no height of its own is the fix.
     */
    fun openAt(p: io.github.jasondorjeshort.dystopo.horizon.HorizonPoint, via: io.github.jasondorjeshort.dystopo.horizon.ViewVia) {
        GnssUi.resetUi()
        layerReason = null // T499
        selected = null
        selectedFlight = null
        flightMarks = emptyList()
        ViewLocationHolder.set(p, via) // T510
        open = true
    }

    /**
     * T317: "Sky from here" for a press at [lat], [lon]: the named feature within [radiusM] looked up off the main thread,
     * then the view opened there ([openAt]); [then] after it opened (main thread).
     */
    fun openFrom(lat: Double, lon: Double, radiusM: Double, then: () -> Unit = {}) {
        val app = DystopoApp.instance
        Thread({
            val p = HorizonData.pointFor(lat, lon, radiusM)
            app.map.onMain {
                openAt(p, io.github.jasondorjeshort.dystopo.horizon.ViewVia.LONG_PRESS) // T510
                then()
            }
        }, "dystopo-horizon-point").apply { isDaemon = true }.start()
    }

    /**
     * T321: "View from here" on a picked peak: the view moves to stand on it, named (the place line reads "At <peak>, ...").
     * The same as [openAt]: the pick is let go, the scroll goes to the top. Main thread. T469: the point carries the peak's
     * tag (`HorizonPlace.pointOf`), so the summit rule may stand the view on it (`chosenBy` `tag`), as "Sky from here" does.
     */
    fun viewFrom(p: PeakView) {
        openAt(HorizonPlace.pointOf(p.peak), io.github.jasondorjeshort.dystopo.horizon.ViewVia.PEAK) // T510
        scrollTo = 0
    }

    /** T317: "Back to here": the view returns to the phone's fix (main thread). T510: the kept place let go. */
    fun back() {
        selected = null
        layerReason = null // T499
        ViewLocationHolder.release(io.github.jasondorjeshort.dystopo.horizon.ViewEvent.BACK_TO_HERE)
        scrollTo = 0
    }

    /** Closes the sky views (the switch's "Map", system Back). T510: the place is kept ([ViewLocationHolder]); the map marks it. */
    fun close() {
        open = false
        SkyOpening.closed() // T534
        layerReason = null // T499
        view = io.github.jasondorjeshort.dystopo.horizon.SkyView.HORIZON // T326: the next opening by the settings row is the Horizon view's
        selected = null
        selectedFlight = null // T312
        flightMarks = emptyList()
        io.github.jasondorjeshort.dystopo.app.aircraft.AircraftPoller.release(HorizonData.FLIGHTS_OWNER)
        scrollTo = null
        GnssUi.resetUi()
        drawn = null
        switchPx = null
    }

    /**
     * Turns [layer] [on] (stored and synced as a setting, off the main thread), then redraws ([SettingsRoutes.apply] bumps the
     * settings' revision on the main thread, T431). T431 (ADR 0078): Flights is the one show key for flights of every view,
     * the map's Flights toggle and the Settings row included.
     */
    fun setLayer(layer: HorizonLayer, on: Boolean, then: () -> Unit = {}) {
        val app = DystopoApp.instance
        Thread({
            SettingsRoutes(app).applyByUser(SettingsRoutes.Parsed.Ok.of(AppSettings.horizonLayer(layer), on)) // T431: Flights on turns tracking on
            then()
        }, "dystopo-horizon-layer").start()
    }

    /** The key a peak is picked by: its name and its bearing to a tenth of a degree (two peaks may share a name). */
    fun keyOf(p: PeakView): String = "${p.peak.name}@${Math.round(p.bearingDeg * 10)}"
}

/**
 * T308: the Horizon view, the map view's counterpart (the owner, 2026-11-19): the sky around the point as a square plot
 * with its circle ([SkyPlot]: the land's skyline, rings, N E S W, turned by the "Sky plot" setting), fixed at the top in
 * portrait and at the left in landscape, its side `min(width, height)` of the window inside the system bars; the rest of
 * the screen a heading that stays (T325: no Close; the switch's "Map" and Back leave), over an area that scrolls: the layer toggles (Satellites, Peaks, Sun; each
 * a synced setting, all on by default), the plot's orientation and terrain line, then each layer's content: the peaks on
 * the skyline, the sun's day, and the satellites (T307's summary, "Check my GPS" and list, last because the list is long).
 * While open and started it holds the compass for "Follow the phone"; it holds the GNSS only while Satellites is on (off,
 * the position is the map's own fix). A second each it reads everything again. T317: at a chosen point ([HorizonUi.point])
 * the horizon, peaks and sun are the point's, Satellites and Flights do not draw, and the place line ([PlaceRow]) says where
 * the view stands, with "Back to here". T325: the pane is built of parts a second sky view hosts around its own plot
 * (`SkyViewParts.kt`, `SkyViewSections.kt`) and the effects are one call ([SkyViewEffects]); this screen keeps the round
 * plot, its names and marks, the "Sky plot" row and `GET /horizon`'s `drawn`.
 */
@Composable
fun HorizonScreen() {
    if (!HorizonUi.open || HorizonUi.view != io.github.jasondorjeshort.dystopo.horizon.SkyView.HORIZON) return // T326: the Panorama hosts the same pane
    @Suppress("UNUSED_VARIABLE") val rev = SettingsUi.revision
    @Suppress("UNUSED_VARIABLE") val again = HorizonUi.openings // T534
    // T312: the Flights layer and its button only while Flight tracking (T311's setting) is on.
    val tracking = AppSettings.AIRCRAFT.value
    // T317: at a chosen point the Satellites and Flights layers do not draw (the phone's own sky), their settings untouched.
    val point = HorizonUi.point
    val moved = point != null
    // T408: turned over (looking down) while Flying or by the session's toggle. T499: all but Satellites draw, below the level.
    val down = HorizonUi.lookingDown()
    remember { android.os.SystemClock.elapsedRealtime().also { HorizonUi.markOpened(io.github.jasondorjeshort.dystopo.horizon.SkyView.HORIZON, it) } } // T424: the first frames count from here
    val layers = HorizonPlace.layers(AppSettings.horizonLayers.effective(tracking), moved, down)
    val skyRange = AppSettings.skyRange
    val namesLevel = AppSettings.skyPeakNames // T515: the level the round plot's names are laid out at
    val night = AppSettings.mapOptions.night
    val pal = remember(night) { GnssPalette(night) }
    val units = AppSettings.units
    val orientation = AppSettings.skyPlot
    val fix = Gnss.position()
    // T325: the effects (the compass, the GNSS hold, Back's ladder, the clock, the status bar's icons, the flights' poller),
    // one call a second view makes too; its tick, read here, reads everything again each second.
    val clock = SkyViewEffects(
        // T531 (ADR 0085 stage 1): the flights poll at the resolved view location, the chosen place included.
        SkyViewHolds(satellites = layers.satellites, flightsAt = ViewLocationHolder.centre(fix)?.takeIf { layers.flights }, skyRange = skyRange), night,
    )
    val tick = clock.tick
    // T317: the point the view describes (the chosen one, else the fix), and the place line saying which.
    val pos = HorizonPlace.source(point, fix?.latitude, fix?.longitude)
    // T531: at a chosen point the place, the height when not the ground and "Flights as of" (ViewLocationHolder.line).
    val place = ViewLocationHolder.line(fix, units, io.github.jasondorjeshort.dystopo.app.Position.note(), layers.flights, HorizonData.radiusNm(skyRange)) // T429: a coarse or old fix says so
    // T397: a chosen point stands on its top; T408: at the altitude while flying; T415: the skyline and its names swap together.
    // T419: the towns come with the peaks' read, so either layer asks for it; each draws only while its own layer is on.
    val (h, settledNames) = HorizonUi.settle(HorizonUi.horizonFor(point, fix, down), layers.peaks || layers.towns)
    h?.profile?.let { ViewLocationHolder.noteGround(it.lat, it.lon, it.groundM) } // T531: the ground the view location stands on
    val altM = HorizonUi.altitudeFor(point, fix, down)
    val horizon = h?.profile
    // T546: the water on the horizon's record (worked out after its peaks), drawn again when it lands or a switch changes.
    @Suppress("UNUSED_VARIABLE") val waterRevision = SkyWater.revision
    val water = HorizonData.waterFor(h)
    if (water == null) SkyWater.rimDrawn = 0
    // T424: the rim stands past the level, at the lowest skyline in view (the highest looking down) plus a margin.
    val beyond = LookDown.beyondDeg(horizon?.angleDeg, down)
    // T424: looking down with nothing swept yet the disc is the land (no white sky first); swept with no land, it says so.
    val landPending = down && h == null && pos != null
    val noLand = if (h != null && horizon == null) HorizonText.NO_LAND else null
    HorizonUi.noteFrame(down, horizon != null, landPending, beyond, h, pos, water?.spans?.spans?.size ?: 0, settledNames?.horizon)
    val fn = horizon?.let { p -> { az: Double -> p.angleAt(az) } }
    val sats = if (layers.satellites) Gnss.satellites else emptyList()
    val plotted = plotSats(sats)
    val summary = GnssHealth.summarize(sats)
    val heading = GnssUi.headingDeg()
    val rotation = GnssUi.rotationDeg(orientation)
    val now = System.currentTimeMillis()
    val sunMs = HorizonUi.sunAtMs ?: now // T499: debug, the Sun layer pinned to one instant
    val sunNow = pos?.let { io.github.jasondorjeshort.dystopo.nav.Sun.position(it.first, it.second, sunMs) }
    val sunDay = if (layers.sun && pos != null) HorizonData.sunFor(h?.takeIf { it.profile != null }, pos.first, pos.second, HorizonUi.date, sunMs) else null
    // T499: looking down, the sun where it stands below the level (to the land's edge at its azimuth) and its path there.
    val sunBelow = if (down && layers.sun) sunNow?.let { s -> HorizonPlace.sunBelow(s.apparentAltitudeDeg, fn?.invoke(s.azimuthDeg)) } else null
    val belowPath = if (down && sunDay != null && pos != null) remember(sunDay.key, horizon) {
        HorizonPlace.sunPathBelow(horizon?.lat ?: pos.first, horizon?.lon ?: pos.second, sunDay.sun.terrain.flat.noonMs, fn)
    } else null
    val peaks = settledNames?.takeIf { layers.peaks }
    val towns = settledNames?.takeIf { layers.towns }
    val flights = if (layers.flights) HorizonData.flightsFor(h, fix, skyRange, now, down) else null // T499: below the level looking down
    val pickedFlight = pickedFlight()
    val selected = HorizonUi.selected
    val picked = peaks?.candidates?.firstOrNull { HorizonUi.keyOf(it) == selected }
    val scroll = rememberScrollState()
    HorizonUi.scrollTo?.let { px ->
        LaunchedEffect(px) {
            scroll.scrollTo(px.coerceAtMost(scroll.maxValue))
            HorizonUi.scrollTo = null
        }
    }
    val density = LocalDensity.current
    Box(Modifier.fillMaxSize().background(pal.paper).pointerInput(Unit) { detectTapGestures { } }) {
        BoxWithConstraints(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().displayCutoutPadding()) {
            val landscape = maxWidth > maxHeight
            // T315: the "Map | Horizon" switch stands at its anchor in the window's bottom-left corner (`controls/ViewSwitch.kt`),
            // the same place as on the map. In landscape the plot, which fills the left, ends above it; in portrait the scroll
            // area runs under it and ends with room for it, so its last row clears the switch at the end of the scroll.
            val switchW = io.github.jasondorjeshort.dystopo.app.controls.ViewSwitch.widthDp.dp
            val switchRoom = io.github.jasondorjeshort.dystopo.app.controls.ViewSwitch.reserveDp.dp + SWITCH_GAP
            val side = if (landscape) minOf(maxWidth, maxHeight - switchRoom) else minOf(maxWidth, maxHeight)
            val paneOverSwitch = !landscape || side < switchW + io.github.jasondorjeshort.dystopo.app.controls.ViewSwitch.EDGE_DP.dp + SWITCH_GAP
            val sunDrawn = if (down) sunBelow == io.github.jasondorjeshort.dystopo.horizon.SunBelow.SHOWN else layers.sun && sunNow != null && HorizonText.sunUp(sunNow.apparentAltitudeDeg, fn?.invoke(sunNow.azimuthDeg)) // T533: from a height, above the land's edge below the level
            val description = HorizonText.plotLabel(
                listOfNotNull(
                    "${HorizonText.PLACE_LABEL}: ${place.text}", // T317: where the plot stands, first
                    if (down) HorizonText.LOOKING_DOWN else null, // T408
                    horizon?.let { p -> GnssText.horizonLine(p.angleDeg[p.highest], p.bearingDeg(p.highest), p.distanceM[p.highest], h.source, units) },
                    peaks?.ranked?.takeIf { it.isNotEmpty() }?.let { l -> "${HorizonText.PEAKS}: " + l.take(5).joinToString(", ") { it.label.name } },
                    towns?.townsRanked?.takeIf { it.isNotEmpty() }?.let { l -> "${HorizonText.TOWNS}: " + l.take(TownRim.MAX_NAMED).joinToString(", ") { it.label.name } }, // T419
                    sunNow?.takeIf { layers.sun }?.let { s ->
                        when (sunBelow) { // T499: looking down, where it stands for the flipped plot
                            io.github.jasondorjeshort.dystopo.horizon.SunBelow.SHOWN -> HorizonText.sunBelowLevel(s.apparentAltitudeDeg, s.azimuthDeg)
                            io.github.jasondorjeshort.dystopo.horizon.SunBelow.ABOVE -> HorizonText.SUN_ABOVE
                            else -> HorizonText.sunNow(s.apparentAltitudeDeg, s.azimuthDeg, fn?.invoke(s.azimuthDeg)) // T533
                        }
                    },
                    flights?.let { f -> "${HorizonText.FLIGHTS}: " + (f.list.take(5).joinToString(", ") { it.label }.ifEmpty { "0" }) },
                    if (layers.satellites) "${GnssText.SATELLITES}: ${GnssText.usedOf(summary.used, summary.inView)}" else null,
                ),
            )
            val plot: @Composable () -> Unit = {
                Box(Modifier.size(side)) {
                    SkyPlot(
                        // T499: looking down the sun is drawn below the level by `extra` (SkyPlot's own mark stands above it).
                        plotted, horizon, rotation, sunNow?.azimuthDeg?.takeIf { layers.sun && !down }, sunNow?.apparentAltitudeDeg?.takeIf { layers.sun && !down }, pal, description,
                        down = down, // T408: turned over, the centre the nadir
                        beyondDeg = beyond, landPending = landPending, noLand = noLand, // T424
                        modifier = Modifier.fillMaxSize().pointerInput(Unit) {
                            detectTapGestures { tap ->
                                // The nearest name drawn (its box, or within 24 dp of it) picks its peak; a tap elsewhere lets it go.
                                val hit = HorizonUi.names.minByOrNull { n -> hypot((n.box.center.x - tap.x).toDouble(), (n.box.center.y - tap.y).toDouble()) }
                                    ?.takeIf { n -> n.box.inflate(24 * density.density).contains(tap) }
                                // T312: a flight's dot (within 24 dp) or its name; the nearer of a flight and a peak name wins.
                                val reach = 24 * density.density
                                val flight = HorizonUi.flightMarks.map { m -> m to m.distanceTo(tap) }.filter { (m, d) -> d <= reach || m.box?.contains(tap) == true }.minByOrNull { it.second }
                                val peakD = hit?.let { n -> hypot((n.box.center.x - tap.x).toDouble(), (n.box.center.y - tap.y).toDouble()).toFloat() }
                                if (flight != null && (peakD == null || flight.second <= peakD)) {
                                    HorizonUi.selectedFlight = flight.first.hex.takeIf { it != HorizonUi.selectedFlight }
                                } else {
                                    HorizonUi.selected = hit?.let { HorizonUi.keyOf(it.peak) }?.takeIf { it != HorizonUi.selected }
                                    if (hit == null) HorizonUi.selectedFlight = null
                                }
                            }
                        },
                        // T546: the water seen on the land, over the skyline band (its grey), under the rings.
                        ground = water?.spans?.let { sp ->
                            fun DrawScope.(g: io.github.jasondorjeshort.dystopo.app.gnss.PlotGeometry) {
                                val grey = androidx.compose.ui.graphics.lerp(pal.sky, pal.band.copy(alpha = 1f), pal.band.alpha)
                                SkyWater.rimDrawn = with(SkyWater) { drawRimWater(g, sp, grey, water.rangeM, night) }
                            }
                        },
                        extra = { g ->
                            if (!down) {
                                sunDay?.let { drawSunPath(g, it.sun.path, it.marks, pal, night) }
                                // T533: from a height, the sun between the level and the land's edge (SkyPlot's own mark stops at the level).
                                if (sunDrawn) sunNow?.takeIf { it.apparentAltitudeDeg < -0.5 }?.let { s -> sunMark(g.at(s.apparentAltitudeDeg, s.azimuthDeg), pal) }
                            }
                            else { // T499: the sun's path below the level (sunset's run and sunrise's) and the sun where it stands
                                belowPath?.let { drawSunPath(g, it, emptyList(), pal, night, breakMs = HorizonPlace.SUN_BELOW_STEP_MS) }
                                if (sunDrawn) sunNow?.let { s -> sunMark(g.at(s.apparentAltitudeDeg, s.azimuthDeg), pal) }
                            }
                        },
                        // T309: the names placed by rank and density, the picked peak first (a row of the list may pick one the plot did not name).
                        // T312: the flights' tails and dots, then the names in two passes (peaks as before, flights around them).
                        // T514: the peaks' names from the place's layout (HorizonData.rimNamesFor), upright as the plot turns.
                        over = { g -> drawNames(g, peaks, picked, selected, sunDay?.takeIf { !down }, flights, HorizonUi.selectedFlight, pal, towns?.townsRanked.orEmpty(), turning = orientation == io.github.jasondorjeshort.dystopo.gnss.SkyPlotOrientation.PHONE, here = !moved, level = namesLevel) },
                    )
                    // T470: the Settings gear upright in the square's upper right corner (outside the circle), the view's top right.
                    if (!landscape) io.github.jasondorjeshort.dystopo.app.SettingsGear(
                        io.github.jasondorjeshort.dystopo.horizon.SkyView.HORIZON, Modifier.align(Alignment.TopEnd).padding(6.dp),
                        ink = pal.ink, plate = pal.card, edge = pal.line,
                    )
                    // T312: the feed's credit while the Flights layer draws, in the square's lower left corner (outside the circle).
                    flights?.let { f ->
                        BasicText(
                            f.credit, Modifier.align(Alignment.BottomStart).padding(start = 6.dp, bottom = 4.dp).fillMaxWidth(0.45f).testTag("horizonFlightsCredit"),
                            // Round 2: sized in dp like the plot's own labels (at font scale 2.0 a 10 sp line wrapped onto the plot), two lines at most.
                            style = TextStyle(color = pal.muted, fontSize = with(density) { 10.dp.toSp() }, lineHeight = with(density) { 12.dp.toSp() }),
                            maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            val pane: @Composable (Modifier) -> Unit = { m ->
                Column(m) {
                    // T317: the place line, just below the horizon (the plot) in portrait and at the pane's top in landscape,
                    // always shown; at a chosen point tinted apart with "Back to here", so another place's sky is never read as yours.
                    PlaceRow(place, moved, pal, night)
                    // The heading stays while the rest scrolls: the title and its help. T325: no Close (the owner, 2026-11-21): the
                    // switch's "Map" and Back are the ways out.
                    // T470: on its side the pane's top is the view's top right: the Settings gear at the heading's end.
                    SkyViewHeading(HorizonText.TITLE, help = "horizon.view", pal = pal) {
                        if (landscape) io.github.jasondorjeshort.dystopo.app.SettingsGear(io.github.jasondorjeshort.dystopo.horizon.SkyView.HORIZON, ink = pal.ink, plate = pal.card, edge = pal.line)
                    }
                    picked?.let { p -> PickedPeak(p, pal, units) }
                    Column(
                        // T344 (T325's follow-up: the Sky plot row passed under the switch mid-scroll): the viewport ends above
                        // the switch where the pane runs over it, so no row passes under it.
                        Modifier.weight(1f).fillMaxWidth().padding(bottom = if (paneOverSwitch) switchRoom else 0.dp).verticalScroll(scroll)
                            .padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        // T408: "Looking up | Looking down" first: the view follows the activity, this overrides it for the session.
                        LookToggle(down, pal)
                        if (moved) HeightControl(pal, units, help = "horizon.height") // T533: how high the views stand at the chosen place
                        LayerToggles(layers, HorizonLayers.buttons(tracking), HorizonPlace.disabled(moved, down), moved, pal, down, extra = { WaterToggle(pal) }, under = { WaterLine(water, pal, units) }) // T499: a muted button says why; T548: Water in the row, why none under it
                        NamesLevelToggle(namesLevel, layers.peaks, pal) // T515: beside the toggles, not inside (they are also the List's)
                        if (down) BasicText(HorizonText.lookLine(h, altM, point != null, units), Modifier.testTag("horizonLookLine"), style = TextStyle(color = pal.muted, fontSize = 13.sp))
                        // T499: looking down, where the sun stands: drawn below the level, or above you (the looking-up view's).
                        sunNow?.let { s ->
                            when (sunBelow) {
                                io.github.jasondorjeshort.dystopo.horizon.SunBelow.ABOVE -> HorizonText.SUN_ABOVE
                                io.github.jasondorjeshort.dystopo.horizon.SunBelow.SHOWN -> HorizonText.sunBelowLevel(s.apparentAltitudeDeg, s.azimuthDeg)
                                else -> null
                            }
                        }?.let { BasicText(it, Modifier.testTag("horizonSunBelowLine"), style = TextStyle(color = pal.ink, fontSize = 13.sp)) }
                        OrientationRow(orientation, pal)
                        if (orientation == SkyPlotOrientation.PHONE && heading == null) BasicText(GnssText.NORTH_UP_NO_COMPASS, style = TextStyle(color = pal.muted, fontSize = 13.sp))
                        TerrainLine(h, pos, units, pal)
                        // T312: Flights before Peaks: a short live list, where the Peaks list runs to dozens of rows.
                        flights?.let { FlightsSection(it, fix != null, HorizonUi.selectedFlight, pal, units, help = "horizon.flights") }
                        if (layers.towns) TownsSection(h, towns, pal, units, help = "horizon.towns", rangeM = HorizonData.namesRangeM(h), down = down) // T419: before Peaks, a short list where Peaks runs to dozens of rows
                        if (layers.peaks) PeaksSection(h, peaks, selected, pal, units, help = "horizon.peaks", rangeM = HorizonData.namesRangeM(h), down = down)
                        if (layers.sun) SunSection(pos != null, sunDay, sunNow, fn, pal, night, tick, help = "horizon.sun")
                        if (layers.satellites) SatellitesSection(sats, plotted, summary, fn, pal, units, tick) { clock.bump() }
                        if (layers.on.isEmpty()) BasicText(HorizonText.NO_LAYERS, style = TextStyle(color = pal.muted, fontSize = 14.sp))
                    }
                }
            }
            if (landscape) Row(Modifier.fillMaxSize()) {
                plot()
                pane(Modifier.weight(1f).fillMaxHeight().padding(top = 8.dp))
            } else Column(Modifier.fillMaxSize()) {
                plot()
                pane(Modifier.weight(1f).fillMaxWidth())
            }
            // T312: T311's flight card, hosted here (the view is drawn above the map, so the map's card would open underneath):
            // over the content pane's lower part, beside or under the square, so the dot it names stays in view.
            pickedFlight?.let { a ->
                FlightCardHost(
                    a,
                    (if (landscape) Modifier.align(Alignment.BottomEnd).width(maxWidth - side) else Modifier.align(Alignment.BottomCenter).fillMaxWidth())
                        .heightIn(max = (if (landscape) maxHeight else maxHeight - side) * 0.9f).padding(8.dp)
                        .padding(bottom = if (landscape) 0.dp else switchRoom - 8.dp), // T315: above the switch in portrait
                    flights?.eye,
                )
            }
            SideEffect {
                GnssUi.noteDrawn(plotted, fn, rotation, orientation, heading, horizon != null, sunDrawn, night, layers.satellites)
                HorizonUi.drawn = linkedMapOf(
                    "layers" to layers.json(), "landscape" to landscape, "squareDp" to Math.round(side.value),
                    "windowDp" to listOf(Math.round(maxWidth.value), Math.round(maxHeight.value)), "fontScale" to density.fontScale,
                    "rotationDeg" to Math.round(rotation * 10) / 10.0, "orientation" to orientation.key, "night" to night,
                    "horizonDrawn" to (horizon != null), "satellitesDrawn" to plotted.size, "gnssHeld" to Gnss.held,
                    "peaksDrawn" to HorizonUi.names.map { it.peak.peak.name }, "namesDrawn" to HorizonUi.names.size, "peaksListed" to (peaks?.candidates?.size ?: 0),
                    // T419: the towns named on the plot, and those listed (in sight).
                    "townsDrawn" to HorizonUi.townNames.map { it.town.name }, "townsListed" to (towns?.towns?.size ?: 0),
                    "hollowDrawn" to HorizonUi.names.filter { !PeakRim.inSight(it.peak) }.map { it.peak.peak.name },
                    "leadersDrawn" to HorizonUi.names.filter { it.leader != null }.map { it.peak.peak.name },
                    "sunPathDrawn" to (sunDay?.sun?.path?.size ?: 0), "sunHourMarks" to (sunDay?.marks?.size ?: 0), "sunNowDrawn" to sunDrawn,
                    "selected" to picked?.peak?.name, "scrollPx" to scroll.value, "scrollMaxPx" to scroll.maxValue,
                    "switchPx" to HorizonUi.switchPx, "switchSelected" to "horizon",
                    // T312
                    "flightTracking" to tracking, "buttons" to HorizonLayers.buttons(tracking).map { it.key }, "skyRange" to skyRange.key,
                    "flightsDrawn" to HorizonUi.flightMarks.map { it.hex }, "flightNames" to HorizonUi.flightMarks.filter { it.box != null }.map { it.label },
                    "flightsHollow" to HorizonUi.flightMarks.filter { it.hollow }.map { it.hex }, "flightsEmergency" to HorizonUi.flightMarks.filter { it.emergency }.map { it.hex },
                    "flightTailPoints" to HorizonUi.flightMarks.sumOf { it.tailPoints }, "flightsListed" to (flights?.list?.size ?: 0),
                    "selectedFlight" to pickedFlight?.hex, "flightCard" to (pickedFlight != null), "creditShown" to flights?.credit,
                    // T315: what the switch's place costs the view: the square's side and whether the pane runs under the switch.
                    "paneOverSwitch" to paneOverSwitch, "switchRoomDp" to Math.round(switchRoom.value),
                    // T317: the point and the place line as drawn.
                    "point" to point?.let { p -> linkedMapOf("lat" to p.lat, "lon" to p.lon, "name" to p.name) }, "placeLine" to place.text,
                    "placeKind" to place.kind, "moved" to place.moved, "backShown" to moved,
                    "placeNote" to place.note, "position" to io.github.jasondorjeshort.dystopo.app.Position.brief(fix), // T429
                    "disabledButtons" to HorizonPlace.disabled(moved, down).map { it.key },
                    // T499: each muted button's reason, the one a tap asked for (shown under the toggles), and the sun looking down.
                    "disabledReasons" to HorizonPlace.reasons(moved, down).mapKeys { it.key.key },
                    "layerReason" to HorizonUi.layerReason?.takeIf { it in HorizonPlace.disabled(moved, down) }?.let { HorizonPlace.reason(it, moved, down) },
                    "sunBelow" to sunBelow?.key, "sunBelowPathDrawn" to (belowPath?.size ?: 0),
                    "sunAt" to HorizonUi.sunAtMs?.let { java.time.Instant.ofEpochMilli(it).toString() },
                    "flightsDown" to (flights?.down == true),
                    // T408: which way the view looks and why, and the altitude it stands at.
                    "down" to down, "lookOverride" to HorizonUi.lookOverride, "flying" to HorizonUi.flying(),
                    "altM" to altM?.let { Math.round(it) }, "aloft" to (h?.aloft == true), "heightM" to h?.heightM?.let { Math.round(it) },
                    "ringLabels" to (listOf(0.0) + LookDown.RINGS).map { LookDown.ringLabel(it, down) },
                    // T424: the rim past the level, the skyline's extremes it was drawn from, and the first frames after opening.
                    "beyondDeg" to beyond, "rimLabel" to LookDown.rimLabel(beyond, down),
                    "levelFraction" to LookDown.plotFraction(0.0, down, beyond),
                    "skylineMinDeg" to horizon?.angleDeg?.minOrNull()?.let { Math.round(it * 100) / 100.0 },
                    "skylineMaxDeg" to horizon?.angleDeg?.maxOrNull()?.let { Math.round(it * 100) / 100.0 },
                    "landPending" to landPending, "noLand" to noLand, "firstFrames" to HorizonUi.firstFrames(), "openings" to HorizonUi.openings,
                )
            }
        }
        // T315: the "Map | Horizon" switch at its anchor (the map's own place for it), Horizon selected, over the content.
        io.github.jasondorjeshort.dystopo.app.controls.AnchoredViewSwitch(
            io.github.jasondorjeshort.dystopo.horizon.SkyView.HORIZON, io.github.jasondorjeshort.dystopo.app.controls.ViewSwitchColours(pal.card, pal.ink, pal.line),
            Modifier.testTag(io.github.jasondorjeshort.dystopo.app.controls.ViewSwitch.TAG_ON_VIEW),
        ) { r, _ -> HorizonUi.switchPx = r.map { Math.round(it) } }
    }
}

/** T315: the room between the switch's top and what stands above it on the Horizon view (the plot in landscape, the last row). */
private val SWITCH_GAP = 8.dp

/** A rim name as last drawn: the peak, the text's baseline centre and its box (px), for the tap and `drawn`; T309: its leader line. */
class PlacedName(val peak: PeakView, val anchor: Offset, val box: androidx.compose.ui.geometry.Rect, val leader: Pair<Offset, Offset>? = null)

/**
 * T309: the rim's names, each with its triangle at its peak's apparent angle: solid in sight, hollow just out of sight.
 * T514: the peaks' names are the place's layout ([HorizonData.rimNamesFor], [SkyNames]): made once per place on the peaks'
 * worker, keeping off the ring labels (not the sun's arc or its hour labels, which they draw over), each at a fixed offset
 * from its triangle, upright as the plot turns ([turning], the Phone orientation: laid out again only past
 * [SkyNames.TURN_ARC_DEG] of turn, the last layout's names and places kept). The picked peak is drawn on top, at its
 * layout place or, when the layout has none, at the first free place. The towns and the flights are placed around the
 * peaks' names as before. A name set away from its triangle has a thin leader line to it (the ink at reduced alpha, 1 dp);
 * each name sits on a plate of the sky's colour (T309: the stroke halo before it showed as a ghost "M" where "Mount
 * Rainier" crossed the skyline band's edge).
 */
private fun DrawScope.drawNames(
    g: PlotGeometry, peaks: HorizonData.Peaks?, picked: PeakView?, selected: String?, sunDay: HorizonData.SunDay?,
    flights: HorizonData.Flights?, pickedFlight: String?, pal: GnssPalette,
    /** T419: the towns ranked ([TownRim.rank]); empty while the layer is off. */
    towns: List<HorizonLabels.Scored> = emptyList(),
    /** T514: the plot turns with the phone (its names stay upright), and the view stands at the phone's position. */
    turning: Boolean = false, here: Boolean = true,
    /** T515: the Peak names level (`skyPeakNames`). */
    level: io.github.jasondorjeshort.dystopo.horizon.NameLevel = io.github.jasondorjeshort.dystopo.horizon.NameLevel.DEFAULT,
) {
    @Suppress("UNUSED_VARIABLE") val landed = HorizonUi.namesLanded // T514: draw again when a layout lands
    val text = android.graphics.Paint().apply { isAntiAlias = true; textSize = 12.dp.toPx(); color = pal.ink.toArgb(); textAlign = android.graphics.Paint.Align.CENTER }
    val rim = RimGeometry(g.c.x.toDouble(), g.c.y.toDouble(), g.radius.toDouble(), g.rotationDeg, density.toDouble(), g.down, g.beyondDeg) // T408: turned over; T424: past the level
    // What the towns' and flights' names keep off: the ring labels (SkyPlot's, 12 dp) and, with the Sun layer, its hour labels (10 dp) and arc.
    val blocked = ArrayList(HorizonData.ringLabels(rim, density.toDouble()))
    val lines = ArrayList<List<RimPt>>()
    sunDay?.let { day ->
        val hourPaint = android.graphics.Paint().apply { textSize = 10.dp.toPx() }
        val hfm = hourPaint.fontMetrics
        val cal = java.util.Calendar.getInstance()
        for (m in day.marks) {
            cal.timeInMillis = m.timeMs
            blocked += rim.hourLabel(m.altitudeDeg, m.azimuthDeg, hourPaint.measureText(cal.get(java.util.Calendar.HOUR_OF_DAY).toString()).toDouble(), hfm.ascent.toDouble(), hfm.descent.toDouble())
        }
        lines += day.sun.path.map { rim.at(it.altitudeDeg, it.azimuthDeg) }
    }
    val fm = text.fontMetrics
    val measure = { s: String -> text.measureText(s).toDouble() }
    // T514: the layout, made at the turn the plot had (turning: kept while the plot stays within the arc of it).
    val last = HorizonData.rimNames?.inputs
    val turnAt = if (!turning) g.rotationDeg.toDouble() else last?.takeIf { it.turning && abs(((g.rotationDeg - it.rotationDeg) % 360 + 540) % 360 - 180) <= SkyNames.TURN_ARC_DEG }?.rotationDeg
        ?: Math.round(g.rotationDeg).toDouble()
    val inputs = HorizonData.RimInputs(rim.cx, rim.cy, rim.radius, density.toDouble(), g.down, g.beyondDeg, turning, turnAt, here, level) // T515: the level
    val laid = peaks?.let { HorizonData.rimNamesFor(it, inputs) }
    val fixed = laid?.layout?.onRim(rim)?.map { (n, m) -> n.at(m, density.toDouble()) }.orEmpty()
    // The pick: on top, at its layout place, else at the first place clear of the names (as `HorizonLabels.place` puts one).
    val first = picked?.let { p -> laid?.ranked?.firstOrNull { it.label.ref === p } ?: peaks?.scoreOf(p) }
    val pickOwn = first?.let { f -> fixed.firstOrNull { it.label.key == f.label.key } }
    val pickExtra = if (first == null || pickOwn != null) null
        else HorizonLabels.place(rim, listOf(first), measure, fm.ascent.toDouble(), fm.descent.toDouble(), blocked + fixed.flatMap { listOf(it.box, it.mark) }, lines).firstOrNull()
    val peakNames = fixed.filter { it !== pickOwn } + listOfNotNull(pickOwn ?: pickExtra)
    // T312: the flights first under everything: their tails and dots; then the towns and the flights placed around the peaks' names.
    val flightList = flights?.list.orEmpty()
    val flightRanked = HorizonLabels.rank(io.github.jasondorjeshort.dystopo.horizon.HorizonFlights.labels(flightList))
    val firstFlight = flightRanked.firstOrNull { (it.label.ref as io.github.jasondorjeshort.dystopo.horizon.SkyFlight).hex == pickedFlight }?.label
    // Round 2: flight names also keep off N E S W and the north mark (the second pass only; peak names stay where they were).
    val compassPaint = android.graphics.Paint().apply { textSize = (RimGeometry.COMPASS_DP * density).toFloat(); isFakeBoldText = true }
    val cfm = compassPaint.fontMetrics
    val compass = rim.compassBoxes({ compassPaint.measureText(it).toDouble() }, cfm.ascent.toDouble(), cfm.descent.toDouble())
    val layers = HorizonLabels.layersAround(
        rim, peakNames, flightRanked, measure, fm.ascent.toDouble(), fm.descent.toDouble(), blocked, lines, firstFlight,
        aircraftBlocked = compass, towns = towns,
    )
    HorizonUi.flightMarks = drawFlightLayer(flightList, layers.aircraft, pickedFlight, text, pal) { el, az -> g.at(el, az) }
    // T419: the towns' squares and names, after the flights and under the peaks' (placed around the peaks: never over one).
    HorizonUi.townNames = layers.towns.map { it.label.ref as io.github.jasondorjeshort.dystopo.horizon.TownView }
    drawTownNames(layers.towns, text, pal) { el, az -> g.at(el, az) }
    val placed = layers.peaks
    val names = placed.map { n ->
        PlacedName(
            n.label.ref as PeakView, Offset(n.x.toFloat(), n.y.toFloat()),
            androidx.compose.ui.geometry.Rect(n.box.left.toFloat(), n.box.top.toFloat(), n.box.right.toFloat(), n.box.bottom.toFloat()),
            n.leader?.let { l -> Offset(l[0].x.toFloat(), l[0].y.toFloat()) to Offset(l[1].x.toFloat(), l[1].y.toFloat()) },
        )
    }
    HorizonUi.names = names
    val keys = names.map { HorizonUi.keyOf(it.peak) }.toSet()
    if (keys != HorizonUi.namedKeys) HorizonUi.namedKeys = keys
    val s = 5.dp.toPx()
    // The leader lines first, T468: from the triangle's tip (the mark, `a`, is the middle of its base) to the name's box.
    for (n in names) n.leader?.let { (a, b) ->
        drawLine(pal.ink.copy(alpha = 0.55f), Offset(a.x, a.y - s * 1.7f), b, 1.dp.toPx())
    }
    for (n in names) {
        val p = n.peak
        val at = g.at(p.markAngleDeg, p.markBearingDeg) // the plot clamps to its rim (T408: below the level looking down); T437: on the drawn skyline
        // T437: the triangle stands on the mark, its base at the point.
        val tri = Path().apply { moveTo(at.x, at.y - s * 1.7f); lineTo(at.x + s, at.y); lineTo(at.x - s, at.y); close() }
        val colour = if (HorizonUi.keyOf(p) == selected) pal.link else pal.ink
        if (PeakRim.inSight(p)) drawPath(tri, colour)
        else {
            drawPath(tri, pal.sky)
            drawPath(tri, colour, style = Stroke(1.5.dp.toPx()))
        }
    }
    for (n in names) {
        val chosen = HorizonUi.keyOf(n.peak) == selected
        text.isFakeBoldText = chosen
        text.color = (if (chosen) pal.link else pal.ink).toArgb()
        drawRoundRect(pal.sky.copy(alpha = 0.85f), n.box.topLeft, n.box.size, androidx.compose.ui.geometry.CornerRadius(3.dp.toPx()))
        drawContext.canvas.nativeCanvas.drawText(n.peak.peak.name, n.anchor.x, n.anchor.y, text)
    }
}

/**
 * T419: the towns named ([placed], `HorizonLabels.placeLayers`' towns): each a small square at its place (the ink, edged in
 * the sky's colour, so it reads on the skyline band and off it, in both themes), a thin leader when its name stands away,
 * and its name in italics on the plate the peaks' names use: a square and italics against a peak's triangle and upright
 * name. [at] places an angle and a bearing on the view (the round plot's or the lens'). Shared with the Panorama.
 */
internal fun DrawScope.drawTownNames(placed: List<HorizonLabels.Placed>, text: android.graphics.Paint, pal: GnssPalette, plate: Color = pal.sky, edge: Color? = null, at: (Double, Double) -> Offset?) {
    if (placed.isEmpty()) return
    val half = 3.5.dp.toPx()
    for (n in placed) n.leader?.let { l ->
        drawLine(pal.ink.copy(alpha = 0.55f), Offset(l[0].x.toFloat(), l[0].y.toFloat()), Offset(l[1].x.toFloat(), l[1].y.toFloat()), 1.dp.toPx())
    }
    for (n in placed) {
        val p = at(n.label.angleDeg, n.label.bearingDeg) ?: continue
        val tl = Offset(p.x - half, p.y - half)
        val sz = androidx.compose.ui.geometry.Size(2 * half, 2 * half)
        drawRect(plate, Offset(tl.x - 1.dp.toPx(), tl.y - 1.dp.toPx()), androidx.compose.ui.geometry.Size(sz.width + 2.dp.toPx(), sz.height + 2.dp.toPx()))
        // Just out of sight (as a peak's hollow triangle): an outline, the plate's colour inside.
        if (n.label.outOfSight) drawRect(pal.ink, Offset(tl.x + 0.75.dp.toPx(), tl.y + 0.75.dp.toPx()), androidx.compose.ui.geometry.Size(sz.width - 1.5.dp.toPx(), sz.height - 1.5.dp.toPx()), style = Stroke(1.5.dp.toPx()))
        else drawRect(pal.ink, tl, sz)
    }
    val upright = text.typeface
    val align = text.textAlign
    text.typeface = android.graphics.Typeface.create(upright ?: android.graphics.Typeface.DEFAULT, android.graphics.Typeface.ITALIC)
    text.isFakeBoldText = false
    text.color = pal.ink.toArgb()
    text.textAlign = android.graphics.Paint.Align.CENTER
    for (n in placed) {
        val b = n.box
        val tl = Offset(b.left.toFloat(), b.top.toFloat())
        val sz = androidx.compose.ui.geometry.Size((b.right - b.left).toFloat(), (b.bottom - b.top).toFloat())
        drawRoundRect(plate.copy(alpha = if (edge == null) 0.85f else 0.92f), tl, sz, androidx.compose.ui.geometry.CornerRadius(3.dp.toPx()))
        edge?.let { drawRoundRect(it, tl, sz, androidx.compose.ui.geometry.CornerRadius(3.dp.toPx()), style = Stroke(1.dp.toPx())) }
        drawContext.canvas.nativeCanvas.drawText(n.label.name, n.x.toFloat(), n.y.toFloat(), text)
    }
    text.typeface = upright
    text.textAlign = align
}

/**
 * The sun's [path] on the plot, solid in view and dashed behind the terrain, with its hour [marks]. T499: [breakMs], a gap
 * between two samples longer than this breaks the line (the path below the level is two runs, sunset's and sunrise's).
 */
private fun DrawScope.drawSunPath(
    g: PlotGeometry, path: List<io.github.jasondorjeshort.dystopo.horizon.SunSample>, marks: List<io.github.jasondorjeshort.dystopo.horizon.SunSample>,
    pal: GnssPalette, night: Boolean, breakMs: Long? = null,
) {
    if (path.size < 2) return
    val colour = sunColour(night)
    val solid = Stroke(2.5.dp.toPx(), cap = StrokeCap.Round)
    val dashed = Stroke(1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 4.dp.toPx())))
    // Runs of samples on the same side of the skyline, each drawn as one line (solid in view, dashed behind the terrain),
    // each run reaching the first sample of the next so the arc has no break.
    var i = 0
    while (i < path.size - 1) {
        val clear = path[i].clear
        if (breakMs != null && path[i + 1].timeMs - path[i].timeMs > breakMs) { i++; continue } // T499: a break, not a line across the plot
        var j = i
        while (j < path.size - 1 && path[j].clear == clear && (breakMs == null || path[j + 1].timeMs - path[j].timeMs <= breakMs)) j++
        val line = Path()
        for (k in i..j) {
            val p = g.at(path[k].altitudeDeg, path[k].azimuthDeg)
            if (k == i) line.moveTo(p.x, p.y) else line.lineTo(p.x, p.y)
        }
        drawPath(line, if (clear) colour else pal.muted, style = if (clear) solid else dashed)
        i = j
    }
    val label = android.graphics.Paint().apply { isAntiAlias = true; textSize = 10.dp.toPx(); color = pal.muted.toArgb(); textAlign = android.graphics.Paint.Align.CENTER }
    val cal = java.util.Calendar.getInstance()
    for (m in marks) {
        val p = g.at(m.altitudeDeg, m.azimuthDeg)
        drawCircle(if (m.clear) colour else pal.muted, 3.dp.toPx(), p)
        cal.timeInMillis = m.timeMs
        drawContext.canvas.nativeCanvas.drawText(cal.get(java.util.Calendar.HOUR_OF_DAY).toString(), p.x, p.y - 6.dp.toPx(), label)
    }
}

/**
 * T312: a flight as last drawn: its [hex], its dot's centre, its name's [box] when named, whether [hollow] or an
 * [emergency], its [tailPoints] (for the tap and `GET /horizon` `drawn`).
 */
class FlightMark(val hex: String, val label: String, val dot: Offset, val box: androidx.compose.ui.geometry.Rect?, val hollow: Boolean, val emergency: Boolean, val tailPoints: Int) {
    fun distanceTo(p: Offset): Float = minOf(
        (dot - p).getDistance(),
        box?.let { b -> if (b.contains(p)) 0f else Float.MAX_VALUE } ?: Float.MAX_VALUE,
    )
}

/** T312: T311's one altitude colour scale (metres above EGM2008), linear between its stops, as the map's trails. */
internal fun altitudeColour(m: Double?): Color {
    val stops = io.github.jasondorjeshort.dystopo.aircraft.AircraftText.ALTITUDE_COLOURS
    fun c(hex: String) = Color(android.graphics.Color.parseColor(hex))
    m ?: return c(io.github.jasondorjeshort.dystopo.aircraft.AircraftText.UNKNOWN_COLOUR)
    if (m <= stops.first().first) return c(stops.first().second)
    for (i in 0 until stops.size - 1) {
        val (a, ca) = stops[i]
        val (b, cb) = stops[i + 1]
        if (m <= b) return androidx.compose.ui.graphics.lerp(c(ca), c(cb), ((m - a) / (b - a)).toFloat())
    }
    return c(stops.last().second)
}

/**
 * T312: the Flights layer on the plot: each flight's tail (its last 90 s, thin, in its altitude colour; dashed while
 * hollow), its dot (filled in the altitude colour with an ink edge; hollow, the sky's colour inside an altitude-coloured
 * ring, when hidden by the terrain or stale), a red ring around an emergency's dot, a link-coloured ring around the picked
 * one, then the names [named] placed (on a plate, muted when hollow). Writes [HorizonUi.flightMarks].
 */
internal fun DrawScope.drawFlightLayer(
    list: List<io.github.jasondorjeshort.dystopo.horizon.SkyFlight>, named: List<HorizonLabels.Placed>, picked: String?, text: android.graphics.Paint, pal: GnssPalette,
    at: (Double, Double) -> Offset?,
): List<FlightMark> {
    val r = 4.5.dp.toPx()
    val boxes = named.associate { n -> (n.label.ref as io.github.jasondorjeshort.dystopo.horizon.SkyFlight).hex to n }
    val marks = ArrayList<FlightMark>()
    for (f in list) {
        if (f.tail.size < 2) continue
        val colour = altitudeColour(f.aircraft.altitudeM)
        val path = Path()
        var open = false
        for (p in f.tail) {
            val q = at(p.elevationDeg, p.bearingDeg)
            if (q == null) { open = false; continue }
            if (!open) path.moveTo(q.x, q.y) else path.lineTo(q.x, q.y)
            open = true
        }
        drawPath(
            path, colour.copy(alpha = 0.7f),
            style = Stroke(1.5.dp.toPx(), cap = StrokeCap.Round, pathEffect = if (f.hollow) PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 3.dp.toPx())) else null),
        )
    }
    for (f in list) {
        val dot = at(f.elevationDeg, f.bearingDeg) ?: continue
        val colour = altitudeColour(f.aircraft.altitudeM)
        val emergency = f.aircraft.report.emergency != null
        if (f.hollow) {
            drawCircle(pal.sky, r, dot)
            drawCircle(colour, r - 1.dp.toPx(), dot, style = Stroke(2.dp.toPx()))
        } else {
            drawCircle(colour, r, dot)
            drawCircle(pal.ink, r, dot, style = Stroke(1.dp.toPx()))
        }
        if (emergency) drawCircle(EMERGENCY, r + 4.dp.toPx(), dot, style = Stroke(2.dp.toPx()))
        if (f.hex == picked) drawCircle(pal.link, r + 7.5.dp.toPx(), dot, style = Stroke(2.dp.toPx()))
        val n = boxes[f.hex]
        marks += FlightMark(
            f.hex, f.label, dot, n?.let { androidx.compose.ui.geometry.Rect(it.box.left.toFloat(), it.box.top.toFloat(), it.box.right.toFloat(), it.box.bottom.toFloat()) },
            f.hollow, emergency, f.tail.size,
        )
    }
    for (n in named) {
        val f = n.label.ref as io.github.jasondorjeshort.dystopo.horizon.SkyFlight
        n.leader?.let { l -> drawLine(pal.ink.copy(alpha = 0.45f), Offset(l[0].x.toFloat(), l[0].y.toFloat()), Offset(l[1].x.toFloat(), l[1].y.toFloat()), 1.dp.toPx()) }
        drawRoundRect(pal.sky.copy(alpha = 0.85f), Offset(n.box.left.toFloat(), n.box.top.toFloat()), androidx.compose.ui.geometry.Size((n.box.right - n.box.left).toFloat(), (n.box.bottom - n.box.top).toFloat()), androidx.compose.ui.geometry.CornerRadius(3.dp.toPx()))
        text.isFakeBoldText = f.hex == picked
        text.color = (if (f.hex == picked) pal.link else if (f.hollow) pal.muted else pal.ink).toArgb()
        drawContext.canvas.nativeCanvas.drawText(n.label.name, n.x.toFloat(), n.y.toFloat(), text)
    }
    text.isFakeBoldText = false
    text.color = pal.ink.toArgb()
    return marks
}


/** T308: the Horizon view's help pop-ups (one paragraph each, no app named). */
internal val HORIZON_HELP: List<HelpText> = run {
    val placed = "${Screens.SETTINGS} › ${SettingsGroup.NAVIGATION.title} › ${HorizonText.TITLE}"
    val show: () -> Unit = { HorizonUi.open() }
    listOf(
        HelpText("horizon.view", HorizonText.TITLE, placed, show = show) { units ->
            "The sky around you as a circle: its edge the horizon, its centre overhead, the shaded band the land's skyline " +
                "within ${HorizonText.range(units, HorizonData.viewRangeM())}. Show turns the layers on and off: the satellites, the peaks in view and the sun's path. " +
                "${HorizonText.SKY_FROM_HERE} on the map's long-press card, or Horizon with a place selected on the map, shows another place's." // T317, T321
        },
        // T408
        HelpText("horizon.look", HorizonText.LOOKING_DOWN, "$placed › ${HorizonText.LOOKING_DOWN}", show = show) { units ->
            "While Flying the plot looks down: the centre straight below, the rings angles below the level, the land to " +
                "${HorizonText.range(units, LookDown.RANGE_M)} and the named peaks to ${HorizonText.range(units, LookDown.NAMES_M)} from the GPS's altitude " +
                "(names from offline maps and downloaded areas). Flights and the sun below the level show; satellites only looking up. " +
                "The buttons change it until a restart." // T499
        },
        // T533
        HelpText(
            "horizon.height", HorizonText.HEIGHT_TITLE, "$placed › ${HorizonText.HEIGHT}", needs = "a chosen place",
            show = { if (HorizonUi.point == null) HorizonUi.open() else io.github.jasondorjeshort.dystopo.app.controls.ViewSwitch.select(io.github.jasondorjeshort.dystopo.horizon.SkyView.HORIZON) },
            keywords = listOf("altitude", "flight level", "elevation"),
        ) { units ->
            "How high the sky views stand at a chosen place, one height for all of them. A number alone is in " +
                "${if (units == io.github.jasondorjeshort.dystopo.render.ContourUnits.FEET) "feet" else "metres"}; you can also add a unit, or type a flight level such as FL350, which goes by air pressure, so " +
                "its height is approximate. Tap In the air to stand ${UnitFormat.elevation(io.github.jasondorjeshort.dystopo.horizon.HeightEntry.IN_THE_AIR_M, units)} above the ground."
        },
        // end T533
        HelpText("horizon.peaks", HorizonText.PEAKS, "$placed › ${HorizonText.PEAKS}", show = show) { units ->
            "Named peaks within ${HorizonText.range(units, HorizonData.viewRangeM())} in view, or just out of sight (hidden by under " +
                "${UnitFormat.elevation(PeakRim.HIDDEN_M, units)}: a hollow triangle). The plot names the highest on the skyline, then the closest " +
                "and most in view, spaced out where crowded; the list has all, closest first. Tap one for its height, distance and bearing; " +
                "${HorizonText.VIEW_FROM_HERE} shows the sky from its top." // T321
        },
        // T419
        HelpText("horizon.towns", HorizonText.TOWNS, "$placed › ${HorizonText.TOWNS}", show = show) { units ->
            "Towns and villages in view, from the place names of your maps. A square marks each, hollow when just out of sight " +
                "(hidden by under ${UnitFormat.elevation(PeakRim.HIDDEN_M, units)}). The plot names up to ${TownRim.MAX_NAMED}, cities first, " +
                "never over a peak's name; the list has all, closest first."
        },
        HelpText("horizon.sun", HorizonText.SUN, "$placed › ${HorizonText.SUN}", show = show) { _ ->
            "Today's path of the sun, with the hours, dashed where the terrain hides it. The times are when the top of the " +
                "sun clears the terrain and goes behind it, as the turn-back time uses; the flat horizon's are for comparison."
        },
        // T312
        HelpText("horizon.flights", HorizonText.FLIGHTS, "$placed › ${HorizonText.FLIGHTS}", show = show) { _ ->
            // T317 (T316's follow-up): the stale age scales with the refresh interval, as the tracker's rule does.
            val refreshS = AppSettings.AIRCRAFT_REFRESH_S.value
            "Each flight in the air is a dot where it is in the sky, with a tail of its last 90 s. Hollow: hidden by the " +
                "terrain or its position over ${io.github.jasondorjeshort.dystopo.aircraft.AircraftText.seconds(io.github.jasondorjeshort.dystopo.aircraft.AircraftRules.staleS(refreshS))} old " +
                "(${io.github.jasondorjeshort.dystopo.aircraft.AircraftText.refreshLabel(refreshS)} refresh). " +
                "A ring marks an emergency code. The list has all, closest first; tap a dot or a row for its card. " +
                "${HorizonText.SKY_RANGE} in Settings picks overhead, near or all."
        },
        // end T312
    )
}

/**
 * T408: "Looking up | Looking down": which way the Horizon view looks, the selected one filled (as the layer toggles). The
 * view follows the activity (down while Flying); a tap here overrides it until the app restarts ([HorizonUi.lookOverride]).
 * Each segment at least 48 dp tall; tags `horizonLookUp` and `horizonLookDown`.
 */
@Composable
fun LookToggle(down: Boolean, pal: GnssPalette) {
    @OptIn(ExperimentalLayoutApi::class)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        for ((wantDown, label, tag) in listOf(Triple(false, HorizonText.LOOKING_UP, "horizonLookUp"), Triple(true, HorizonText.LOOKING_DOWN, "horizonLookDown"))) {
            val on = wantDown == down
            Box(
                Modifier.heightIn(min = 48.dp).testTag(tag).semantics { this.selected = on }
                    .clickable(role = Role.Tab) { HorizonUi.lookOverride = wantDown },
                contentAlignment = Alignment.Center,
            ) {
                BasicText(
                    label,
                    style = TextStyle(color = if (on) pal.paper else pal.ink, fontSize = 14.sp, fontWeight = if (on) FontWeight.Bold else FontWeight.Medium),
                    modifier = Modifier.background(if (on) pal.ink else pal.card, RoundedCornerShape(16.dp))
                        .border(1.dp, if (on) pal.ink else pal.line, RoundedCornerShape(16.dp))
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                )
            }
        }
        Box(Modifier.heightIn(min = 48.dp), contentAlignment = Alignment.Center) { HelpIcon("horizon.look") }
    }
}

// T515
/** T515: the Peak names setting's words (ADR 0031: built in alpha, the owner adjusts them; the owner, 2026-12-14: "Those choices are fine"). */
object PeakNamesText {
    const val LABEL = "Peak names"
    const val LINE = "how many peaks the Panorama and Horizon views name"
    const val PEAKS_OFF = "Turn on Peaks to choose how many names show."
    const val HELP = "How many peaks the Panorama and Horizon views name. Normal names the peaks that stand out without " +
        "crowding. Fewer keeps the most prominent ones; More adds names stacked above the others, each with a line to its peak. " +
        "The names stay put as you turn or zoom the view. The Peaks button hides them all."

    /** A level's segment: "Fewer", "Normal", "More". */
    fun label(l: io.github.jasondorjeshort.dystopo.horizon.NameLevel): String = when (l) {
        io.github.jasondorjeshort.dystopo.horizon.NameLevel.FEWER -> "Fewer"
        io.github.jasondorjeshort.dystopo.horizon.NameLevel.NORMAL -> "Normal"
        io.github.jasondorjeshort.dystopo.horizon.NameLevel.MORE -> "More"
    }

    /** Why the control is muted (T499's rule: a muted control says why when tapped): the Peaks layer off; null while on. */
    fun reason(peaksOn: Boolean): String? = PEAKS_OFF.takeUnless { peaksOn }
}

/** T515: sets `skyPeakNames` as its row does (off the main thread, then the screens read it again and lay the names out once). */
fun setPeakNames(to: io.github.jasondorjeshort.dystopo.horizon.NameLevel) {
    Thread({
        SettingsRoutes(DystopoApp.instance).apply(SettingsRoutes.Parsed.Ok.of(AppSettings.SKY_PEAK_NAMES, to))
        DystopoApp.instance.map.onMain { SettingsUi.revision++ }
    }, "dystopo-peak-names").start()
}

/**
 * T515: "Peak names: Fewer | Normal | More", the synced `skyPeakNames` (one key for both sky views, ADR 0068), drawn as
 * [LookToggle]'s segments (the shape the other density layers copy): the chosen one filled, each at least 48 dp tall, tags
 * `peakNames.fewer`, `.normal`, `.more`. In the Horizon pane beside (not inside) the layer toggles and in the Panorama's
 * Layers panel under them. With [peaksOn] false (the Peaks layer off) the segments are muted, keep the choice, and a tap
 * says why under them (T499's rule: `peakNamesReason`, read out as it shows; a second tap lets it go); the reason is also
 * their state to screen readers.
 */
@Composable
fun NamesLevelToggle(level: io.github.jasondorjeshort.dystopo.horizon.NameLevel, peaksOn: Boolean, pal: GnssPalette) {
    var asked by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    val why = PeakNamesText.reason(peaksOn)
    @OptIn(ExperimentalLayoutApi::class)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(Modifier.heightIn(min = 48.dp), contentAlignment = Alignment.Center) {
            BasicText("${PeakNamesText.LABEL}:", style = TextStyle(color = if (why == null) pal.ink else pal.muted, fontSize = 14.sp, fontWeight = FontWeight.Medium))
        }
        for (l in io.github.jasondorjeshort.dystopo.horizon.NameLevel.entries) {
            val on = l == level
            Box(
                Modifier.heightIn(min = 48.dp).testTag("peakNames.${l.key}")
                    .semantics { this.selected = on; why?.let { stateDescription = it } }
                    .clickable(role = if (why == null) Role.Tab else Role.Button) {
                        if (why == null) { if (!on) setPeakNames(l) } else asked = !asked
                    },
                contentAlignment = Alignment.Center,
            ) {
                val fill = when {
                    why != null -> if (on) pal.line else pal.paper
                    on -> pal.ink
                    else -> pal.card
                }
                BasicText(
                    PeakNamesText.label(l),
                    style = TextStyle(
                        color = when { why != null -> pal.muted; on -> pal.paper; else -> pal.ink },
                        fontSize = 14.sp, fontWeight = if (on) FontWeight.Bold else FontWeight.Medium,
                    ),
                    modifier = Modifier.background(fill, RoundedCornerShape(16.dp))
                        .border(1.dp, if (on && why == null) pal.ink else pal.line, RoundedCornerShape(16.dp))
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                )
            }
        }
    }
    if (asked && why != null) {
        BasicText(why, Modifier.testTag("peakNamesReason").semantics { liveRegion = androidx.compose.ui.semantics.LiveRegionMode.Polite }, style = TextStyle(color = pal.ink, fontSize = 13.sp, fontWeight = FontWeight.Medium))
    }
}
// end T515
