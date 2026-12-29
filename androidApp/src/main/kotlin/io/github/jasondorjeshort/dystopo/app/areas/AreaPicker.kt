package io.github.jasondorjeshort.dystopo.app.areas

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.jasondorjeshort.dystopo.app.AppSettings
import io.github.jasondorjeshort.dystopo.app.controls.MapOrientation
import io.github.jasondorjeshort.dystopo.app.DystopoApp
import io.github.jasondorjeshort.dystopo.app.MapController
import io.github.jasondorjeshort.dystopo.app.objectStateOf
import io.github.jasondorjeshort.dystopo.app.online.DirectSources
import io.github.jasondorjeshort.dystopo.app.online.OnlineUi
import io.github.jasondorjeshort.dystopo.app.online.OnlineView
import io.github.jasondorjeshort.dystopo.areas.AreaAsk
import io.github.jasondorjeshort.dystopo.areas.AreaDetail
import io.github.jasondorjeshort.dystopo.areas.AreaLimit
import io.github.jasondorjeshort.dystopo.areas.AreaManifest
import io.github.jasondorjeshort.dystopo.areas.AreaOfInterest
import io.github.jasondorjeshort.dystopo.areas.AreaPoint
import io.github.jasondorjeshort.dystopo.areas.BlockLayer
import io.github.jasondorjeshort.dystopo.areas.BlockSet
import io.github.jasondorjeshort.dystopo.areas.Blocks
import io.github.jasondorjeshort.dystopo.areas.PolygonRings
import io.github.jasondorjeshort.dystopo.areas.TilesItem
import io.github.jasondorjeshort.dystopo.boundaries.Countries
import io.github.jasondorjeshort.dystopo.boundaries.Country
import io.github.jasondorjeshort.dystopo.packs.HeldHere
import io.github.jasondorjeshort.dystopo.packs.PackBounds
import io.github.jasondorjeshort.dystopo.render.ContourUnits
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.geometry.LatLng
import java.util.concurrent.Executors
import kotlin.concurrent.thread

/**
 * T142 (ADR 0041 §5), T574 (ADR 0089 item 12): the one editor every download of an area goes through, a card over the map
 * ([PickerCard]) that holds the area's shape and its detail with one live line of what Download fetches. It opens four ways:
 * - **a polygon on the view** ([Mode.Draw], [startDraw]): the map's "Download this area" and the Offline maps list's "Draw an area";
 *   its points are [AreaDraw]'s handles; the detail starts at the view's ([regionDetail]);
 * - **a circle** ([Mode.Around], [startAround]): the long-press card's "Download around here" and a search result's "Download around
 *   ..." (5 km or 3 mi to start, 20 km at most); one handle on its edge ([AreaDraw]) and its radius as text, which TalkBack and
 *   switch access step up and down without a drag ([stepRadius]);
 * - **a country** ([Mode.Country], [openCountry], from the list in [CountryListPane]): its outline, no handles, its detail to choose.
 *
 * T575: it also edits an area on the phone ([startEdit], a row's "Edit shape"), as the polygon or the circle it is: the line says what
 * Save fetches and frees ([EditCount]), and the squares of the map that the area holds are tinted.
 *
 * Every shape downloads as an area of tiles ([AreaDownload]), at one of four details ([PICKER_DETAILS]): full, medium (T157:
 * elevation to z13, vector to z14), less, and (T449) main roads only (z7 alone, its major roads and no terrain). A polygon and a
 * circle open at the detail for their size ([regionDetail], [circleDetail]), a country at the deepest that fits the budget ([countryDetail]).
 *
 * **The live line** ([fetchLineOf], "Downloads about 128 MB (1,414 tiles)") is [AreaFetch]: the tiles the download's walk would take
 * now, the blocks the shape reaches with their overview ([AreaLoop.asked]) less what the phone holds, so it agrees with the download (before
 * T574 the card counted the shape's own tiles: 554 where 1,414 came). All four details are counted at once on one worker thread, newest shape
 * first (a stale one is skipped), and published to the UI thread, so a tap on a detail shows its line at once and a drag moves the
 * line as it goes. Download waits for the line of the shape in view ([ready]): the refusals below are decided from the same count,
 * before anything is fetched.
 *
 * In Download's place: the budget's refusal ([budgetRefusalOf]; it counts what the line says), the public map source's cap for a
 * country's main roads (T369), or that this very area is on the phone already ([nothingNewOf]; held by a map or another area it is
 * downloaded all the same: ADR 0089, an area keeps what it names). T573b: with no server set, any other area over that cap is
 * downloaded by several taps, which the card says ([tapsLineOf]). T343: the card's first line
 * says what the phone holds here ([heldLineOf]). T152: the heap refuses nothing.
 */
object AreaPicker {
    private const val TAG = "DystopoPicker"
    const val MIN_ZOOM = 8
    const val FULL_MAX_ZOOM = 15
    const val LESS_MAX_ZOOM = AreaDownload.LESS_DETAIL_MAX_ZOOM

    /** [shape]: what is edited, for `GET /areas/picker`. */
    sealed class Mode(val key: String, val shape: String?) {
        object Countries : Mode("countries", null)
        object Draw : Mode("draw", "polygon")
        /** T574: the circle; [bearingDeg] is where on its edge the handle is, [place] the search result it is around. */
        data class Around(val center: AreaPoint, val radiusM: Double, val bearingDeg: Double = 90.0, val place: String? = null) : Mode("around", "circle")
        data class Country(val code: String) : Mode("country", "country")
    }

    /** What the picker shows (null: the sheet's list of areas). Main thread writes. */
    var mode by objectStateOf<Mode?>(null)
        private set
    /** The country list's filter text. */
    var filter by objectStateOf("")
    /** The area's name (renamable before Download). */
    var name by objectStateOf("")
    /** The detail the user chose (`full`, `medium`, `less`, T449 `roads`), null for the default ([detailOf]). */
    var detailChoice by objectStateOf<String?>(null)
    /** The newest count published: of the shape in view when [ready], else of the shape a moment ago (a drag). */
    var summary by objectStateOf<Summary?>(null)
        private set
    /** Why the last Download did not start. */
    var downloadError by objectStateOf<String?>(null)
        private set
    /** T575: the area on the phone whose shape and detail are edited ([startEdit]); null: a new one is made. */
    internal var editing by objectStateOf<Editing?>(null)
        private set
    /** T575: Save was tapped and the list is not yet saved. */
    var saving by objectStateOf(false)
        private set
    /** T575: the row ([OfflineMapList.Row.id]) whose "Edit shape" was refused, and why: said under its actions. */
    var editRefused by objectStateOf<Pair<String, String>?>(null)

    /** T575: what the editor opened on: the area [id] as [stored], its [form] as the handles show it, its [detail] (the nearest of the choices) and its [name]. */
    internal class Editing(val id: String, val stored: AreaOfInterest, val form: EditForm, val detail: String, val name: String)

    /** T366: the levels the card's key lists ([PickerKey]: the outlines in view, and the area being drawn), as last drawn. */
    var keyLevels by objectStateOf<List<DetailOutline.Level>>(emptyList())
        internal set

    /** Whether Cancel goes back to the sheet's list (opened from the sheet) or to the map (the map's button, the long-press card, search). */
    private var backToSheet = true
    /** T574: the detail a polygon opens at, the view's ([regionDetail]). */
    private var drawDetail = DETAIL_FULL
    @Volatile private var revision = 0L
    /** [revision] for the card (Compose state, main thread): a new shape greys Download until its count is in. */
    private var asked by objectStateOf(0L)
    /** One opening of the editor: a count of an earlier one is never published. */
    @Volatile private var session = 0L
    private val main by lazy { Handler(Looper.getMainLooper()) }
    private val planner = Executors.newSingleThreadExecutor { r -> Thread(r, "area-picker-plan").apply { isDaemon = true; priority = Thread.NORM_PRIORITY - 1 } }

    /**
     * One count of a shape: its plan at each detail, [fullPending] while a country's deeper details are measured, and per detail what
     * Download fetches ([fetch], T574), what the phone holds here ([held], T343; not for a country, whose box is not its shape) and
     * whether this very area is saved already ([kept]).
     */
    class Summary(
        val revision: Long, val full: AreaDownload.Plan?, val less: AreaDownload.Plan?, val fullPending: Boolean, val error: String?,
        val medium: AreaDownload.Plan? = null,
        val held: Map<String, HeldHere.Held>? = null,
        val roads: AreaDownload.Plan? = null,
        val fetch: Map<String, AreaFetch> = emptyMap(),
        val kept: Set<String> = emptySet(),
        /** T575: of an area being edited: what Save does. The plans are not made then. */
        val edit: EditCount? = null,
    ) {
        /** T157: the plan of [detail] (`full`, `medium`, `less`; T449 `roads`). */
        fun plan(detail: String): AreaDownload.Plan? = when (detail) {
            DETAIL_LESS -> less
            DETAIL_MEDIUM -> medium
            DETAIL_ROADS -> roads
            else -> full
        }
    }

    // ---- entering and leaving (main thread) ----

    fun openCountries() {
        leaveMode()
        backToSheet = true
        Areas.screenOpen = true
        mode = Mode.Countries
    }

    /** A country's outline, at [detail] or the default. */
    fun openCountry(code: String, detail: String?) {
        val c = Countries.byCode(code) ?: throw NoSuchElementException("no country '$code' (GET /areas/countries)")
        val fromList = mode == Mode.Countries
        leaveMode()
        backToSheet = true
        Areas.screenOpen = true
        name = c.name
        detailChoice = detail
        mode = Mode.Country(c.code)
        if (!fromList) filter = ""
        countryArea(c, LESS_MAX_ZOOM)?.let { PickerLayer.area(it) }
        remember()
        fit(countryBox(c.rings.map { AreaOfInterest.openRing(it) }))
        replan()
    }

    /**
     * Starts drawing [ring] (null: what the user sees, at the detail for its zoom, the camera going out to show it with its handles).
     * [fromMap]: the map's "Download this area", so Cancel goes back to the map, not to the list. False when the view gives no polygon
     * ([AreaDraw.fromView]).
     */
    fun startDraw(ring: List<AreaPoint>?, fromMap: Boolean = false): Boolean {
        val opening = if (ring == null) AreaDraw.fromView() ?: return false else null
        val start = ring ?: opening!!.ring
        val zoom = if (ring == null) DystopoApp.instance.map.map?.cameraPosition?.zoom else null // as it was tapped, before the camera goes out
        val area = AreaDraw.area(start)
        leaveMode()
        backToSheet = !fromMap
        Areas.screenOpen = true
        detailChoice = null
        drawDetail = zoom?.let { regionDetail(it) } ?: DETAIL_FULL
        name = defaultName(area, java.time.LocalDate.now())
        mode = Mode.Draw
        remember()
        if (opening == null) fit(area.bounds) else { lastFit = area.bounds; opening.camera?.let { ease(it) } }
        AreaDraw.begin(start) // replans
        return true
    }

    /** "Download around here" at ([lat], [lon]): from the long-press card ([placeName] null) or a search result (its name). */
    fun startAround(lat: Double, lon: Double, placeName: String?, fromSheet: Boolean = false, radiusM: Double? = null) {
        leaveMode()
        backToSheet = fromSheet
        Areas.screenOpen = true
        detailChoice = null
        val a = Mode.Around(AreaPoint(lat, lon), (radiusM ?: defaultRadius(AppSettings.units)).coerceIn(AreaOfInterest.MIN_BUFFER_M, MAX_RADIUS_M), place = placeName)
        name = placeName ?: defaultName(aroundArea(a), java.time.LocalDate.now())
        mode = a
        AreaDraw.beginCircle()
        PickerLayer.circle(aroundArea(a), edgeOf(a))
        remember()
        fit(circleFit(aroundArea(a).bounds))
        replan()
    }

    // T575
    /**
     * T575: "Edit shape" on the row of area [id]: the editor on its shape and detail as they are stored. Throws, with the sentence for the
     * user, where that cannot be edited ([editRefusal]). It looks through the blocks on the phone: not on the UI thread.
     */
    fun startEdit(id: String) {
        val r = Areas.get(id)?.takeIf { it.id == id } ?: throw NoSuchElementException(EDIT_GONE)
        Areas.editRefusal(r)?.let { throw IllegalStateException(it) }
        val stored = r.stored
        val form = EditForm.of(stored.shape) ?: throw IllegalStateException(EDIT_OUTLINES)
        val detail = AreaDetail.of(stored)?.key ?: OfflineMapList.recordLevel(r).key.takeIf { it in PICKER_DETAILS } ?: DETAIL_LESS
        DystopoApp.instance.map.onMain {
            leaveMode()
            backToSheet = true
            Areas.screenOpen = true
            editRefused = null
            detailChoice = null
            name = r.name
            editing = Editing(r.id, stored, form, detail, r.name)
            remember()
            when (form) {
                is EditForm.Ring -> {
                    mode = Mode.Draw
                    fit(stored.bounds)
                    AreaDraw.begin(form.points) // replans
                }
                is EditForm.Circle -> {
                    val a = Mode.Around(form.center, form.radiusM)
                    mode = a
                    AreaDraw.beginCircle()
                    PickerLayer.circle(aroundArea(a), edgeOf(a))
                    fit(circleFit(aroundArea(a).bounds))
                    replan()
                }
            }
        }
    }

    /** T575: the shape in view with the detail chosen, as what it makes of the area being edited [e]. */
    private fun editedNow(e: Editing, m: Mode, ring: List<AreaPoint>, detail: String?): AreaOfInterest {
        val now = if (m is Mode.Around) EditForm.Circle(m.center, m.radiusM) else EditForm.Ring(ring)
        return editedArea(e.stored, e.form, now, detail?.takeIf { it != e.detail }?.let { AreaDetail.byKey(it) })
    }

    /** T575: a detail is tapped. An edit's figures are of the one shown, so they are counted again. */
    fun choose(detail: String) {
        detailChoice = detail
        if (editing != null) replan()
    }

    /** T575: the name in the field is another than the area has. */
    private fun renamed(): Boolean = editing.let { e -> e != null && name.trim().let { it.isNotEmpty() && it != e.name } }

    /** T575: the edit's live line, "Downloads 40 MB, frees 12 MB"; null while the shape in view is counted. */
    fun editLineOf(s: Summary?): String? = s?.edit?.takeIf { current(s) }?.line(renamed())

    /** T575: Save may go: what is shown is of the shape in view, something is changed, and nothing refuses it. */
    fun canSave(s: Summary?): Boolean = editing != null && !saving && s != null && s.revision == asked && s.edit.let { it != null && it.refusal == null && (it.changed || renamed()) }

    /** T575: the edit in view is saved ([reshape]); the card goes once the list is on the disk. */
    private fun save(): Map<String, Any?> {
        class Pick(val e: Editing?, val count: EditCount?, val label: String, val goes: Boolean)
        val app = DystopoApp.instance
        val k = app.map.onMain {
            val s = summary
            Pick(editing, s?.edit?.takeIf { s.revision == asked && !saving }, name.trim(), canSave(s)).also { if (it.goes) { saving = true; downloadError = null } }
        }
        check(k.e != null && k.count != null) { "nothing planned yet: the shape in view is still being measured" }
        check(k.goes) { k.count.refusal ?: EDIT_NOTHING }
        fun over() = app.map.onMain { if (editing === k.e) { close(); Areas.screenOpen = true } }
        return try {
            Areas.reshape(k.e.id, k.count.area, k.label, onSaved = ::over).also { over() }
        } catch (e: RuntimeException) {
            main.post { if (editing === k.e) { saving = false; downloadError = e.message } }
            throw e
        }
    }
    // end T575

    /** The circle's radius (10 m to 20 km), the camera fitted again. */
    fun setRadius(m: Double) {
        val a = mode as? Mode.Around ?: return
        moveEdge(a.copy(radiusM = m.coerceIn(AreaOfInterest.MIN_BUFFER_M, MAX_RADIUS_M)))
        edgeDropped()
    }

    /** T574: the next radius up or down ([radiusSteps]): the radius's way without a drag (TalkBack, switch access, the arrow keys). */
    fun stepRadius(up: Boolean) {
        val a = mode as? Mode.Around ?: return
        setRadius(nextRadius(a.radiusM, up, AppSettings.units))
    }

    /** T574: the circle's handle dragged to [p] ([AreaDraw]): the radius follows it, in tenths of the unit; the camera stays. */
    fun dragEdge(p: AreaPoint) {
        val a = mode as? Mode.Around ?: return
        moveEdge(a.copy(radiusM = snapRadius(CircleEdge.distanceM(a.center, p), AppSettings.units), bearingDeg = CircleEdge.bearingDeg(a.center, p)))
    }

    /** T574: the handle let go (or the radius set): the camera follows only a circle that grew to the last fit's edge or shrank under half of it. */
    fun edgeDropped() {
        val a = mode as? Mode.Around ?: return
        val b = aroundArea(a).bounds
        if (fitNeeded(lastFit, b)) fit(circleFit(b))
    }

    private fun moveEdge(next: Mode.Around) {
        val before = mode as? Mode.Around ?: return
        if (next == before) return
        mode = next
        PickerLayer.circle(aroundArea(next), edgeOf(next))
        if (next.radiusM != before.radiusM) replan()
    }

    /** The handle's place on [a]'s edge. */
    fun edgeOf(a: Mode.Around): AreaPoint = CircleEdge.point(a.center, a.radiusM, a.bearingDeg)

    private fun aroundArea(a: Mode.Around, label: String? = null): AreaOfInterest = AreaOfInterest.around(a.center, a.radiusM, MIN_ZOOM, FULL_MAX_ZOOM, label)

    /** Cancel and Back: from a country to the list it came from, else out of the picker; the camera goes back to where it was (T574). */
    fun back() {
        goBack()
        if (mode is Mode.Country && backToSheet) { leaveMode(); mode = Mode.Countries; return }
        close()
    }

    /** Leaves the picker: to the sheet's list when it was opened from the sheet, else to the map. */
    fun close() {
        leaveMode()
        before = null
        mode = null
        if (!backToSheet) Areas.screenOpen = false
        backToSheet = true
    }

    private fun leaveMode() {
        revision++
        session++
        AreaDraw.end()
        PickerLayer.clear()
        editing = null // T575
        saving = false
        PickerLayer.held(emptyList())
        summary = null
        lastFit = null
        downloadError = null
        keyLevels = emptyList() // T366
    }

    /** True while a picker card stands over the map (the long-press card stays shut then). */
    fun onMap(): Boolean = Areas.screenOpen && mode.let { it != null && it != Mode.Countries }

    /** [AreaDraw]'s ring changed: redrawn, and counted again. */
    fun drawingChanged() {
        if (mode != Mode.Draw) return
        PickerLayer.drawing(AreaDraw.ring, AreaDraw.chosen)
        replan()
    }

    // ---- the count (the planner's thread) ----

    private fun replan() {
        val rev = ++revision
        val open = session
        asked = rev
        val m = mode ?: return
        val ring = AreaDraw.ring
        val label = name.ifBlank { null }
        val e = editing // T575
        val chosen = detailChoice
        planner.execute {
            if (rev != revision) return@execute // a newer shape is waiting
            try {
                if (e != null) return@execute publish(open, Summary(rev, null, null, false, null, edit = Areas.editCount(e.id, editedNow(e, m, ring, chosen))))
                when (m) {
                    Mode.Draw -> countAll(rev, open, AreaDraw.area(ring, label))
                    is Mode.Around -> countAll(rev, open, aroundArea(m, label))
                    is Mode.Country -> countCountry(rev, open, Countries.byCode(m.code)!!)
                    Mode.Countries -> Unit
                }
            } catch (e: Exception) {
                Log.w(TAG, "planning failed", e)
                publish(open, Summary(rev, null, null, false, e.message ?: e.javaClass.simpleName))
            }
        }
    }

    /** A polygon or a circle [area]: the four details counted, then published together. */
    private fun countAll(rev: Long, open: Long, area: AreaOfInterest) {
        val p = AreaDownload.plan(area)
        val plans = linkedMapOf(DETAIL_FULL to p, DETAIL_MEDIUM to p.mediumDetail, DETAIL_LESS to p.lessDetail, DETAIL_ROADS to roadsPlan(area))
        val held = holdings()?.let { h -> DETAILS.associateWith { d -> HeldHere.held(area.bounds, HeldHere.Ask(d, routing = false), h, OnlineUi.CHIP_CELLS) } }
        fun send(fetch: Map<String, AreaFetch>) =
            publish(open, Summary(rev, p, p.lessDetail, false, null, medium = p.mediumDetail, held = held, roads = plans[DETAIL_ROADS], fetch = fetch, kept = keptOf(plans, fetch)))
        val whole = plans.mapNotNull { (d, x) -> x?.let { d to fetchOf(it, held = false) } }.toMap()
        if (whole.values.sumOf { it.tiles } > FIRST_TILES) {
            send(whole) // a large shape: its size now, less what is held in a moment
            if (rev != revision) return
        }
        // A smaller one is published even when the drag has gone on meanwhile, so the line moves with it.
        send(plans.mapNotNull { (d, x) -> x?.let { d to fetchOf(it, held = true) } }.toMap())
    }

    /** A country's details one after the other, less detail first: each is published as it is counted. */
    private fun countCountry(rev: Long, open: Long, c: Country) {
        val lessArea = countryArea(c, AreaDetail.LESS)
        if (lessArea == null) { publish(open, Summary(rev, null, null, false, TOO_LARGE_ROW)); return }
        val plans = LinkedHashMap<String, AreaDownload.Plan>()
        val fetch = LinkedHashMap<String, AreaFetch>()
        fun send(pending: Boolean) =
            publish(open, Summary(rev, plans[DETAIL_FULL], plans[DETAIL_LESS], pending, null, medium = plans[DETAIL_MEDIUM], roads = plans[DETAIL_ROADS], fetch = HashMap(fetch), kept = keptOf(plans, fetch)))
        fun count(d: String, make: () -> AreaDownload.Plan) { plans[d] = make().also { fetch[d] = fetchOf(it, held = false) } }
        count(DETAIL_LESS) { AreaDownload.plan(lessArea, withLessDetail = false) }
        count(DETAIL_ROADS) { roadsPlan(lessArea) } // T449: the country's roads row's shape and zooms (its id)
        send(true)
        for (d in listOf(AreaDetail.MEDIUM, AreaDetail.FULL)) {
            if (rev != revision) return
            count(d.key) { AreaDownload.plan(countryArea(c, d)!!, withLessDetail = false) }
            send(d != AreaDetail.FULL)
        }
        // Less what the phone holds, once every size is on the card (the tiles held are looked up block by block).
        for ((d, p) in plans) {
            if (rev != revision) return
            fetch[d] = fetchOf(p, held = true)
        }
        send(false)
    }

    private fun publish(open: Long, s: Summary) {
        main.post {
            if (open != session || s.revision < (summary?.revision ?: 0L)) return@post
            summary = s
            s.edit?.let { PickerLayer.held(it.held) } // T575
        }
    }

    /** T449: [area]'s shape at "Main roads only" ([AreaDetail.ROADS]), planned as the other details are. */
    private fun roadsPlan(area: AreaOfInterest): AreaDownload.Plan = AreaDownload.plan(area.at(AreaDetail.ROADS), withLessDetail = false)

    /** T574: what downloading [p] fetches now ([areaFetch]); without [held], or for more than [HELD_TILES], as if nothing were held. */
    private fun fetchOf(p: AreaDownload.Plan, held: Boolean): AreaFetch = fetchNow(p.area, held)

    /** T574: the details at which this very area is saved, done and whole ([alreadyKept]). */
    private fun keptOf(plans: Map<String, AreaDownload.Plan?>, fetch: Map<String, AreaFetch>): Set<String> =
        plans.filter { (d, p) -> p != null && alreadyKept(fetch[d], Areas.of(p.area)?.state) }.keys

    /** Everything on the phone ([Areas.holdings]), read again every 2 s at most: a drag asks many times a second. */
    private fun holdings(): List<HeldHere.Holding>? {
        val now = System.currentTimeMillis()
        holdingsRead?.let { (at, h) -> if (now - at in 0..2_000) return h }
        return runCatching { Areas.holdings() }.onFailure { Log.w(TAG, "holdings", it) }.getOrNull()?.also { holdingsRead = now to it }
    }
    @Volatile private var holdingsRead: Pair<Long, List<HeldHere.Holding>>? = null

    // ---- what the card says ----

    /** The detail shown: the user's choice, else the opening rule's ([regionDetail], [circleDetail]), for a country the deepest that fits. */
    fun detailOf(s: Summary?): String = detailChoice ?: editing?.detail ?: when (val m = mode) {
        Mode.Draw -> drawDetail
        is Mode.Around -> circleDetail(m.radiusM)
        Mode.Countries, null -> DETAIL_FULL
        // By the whole country's size, not what is left to fetch: the tiles held are looked up after the sizes, and the detail would change under a tap.
        is Mode.Country -> countryDetail(s?.full?.let { sizeRefusalOf(s, DETAIL_FULL) == null }, s?.medium?.let { sizeRefusalOf(s, DETAIL_MEDIUM) == null })
    }

    private fun sizeRefusalOf(s: Summary, detail: String): String? {
        val p = s.plan(detail) ?: return null
        return areaBudgetError(p.pinnedBytes, maxOf(p.bytes, s.fetch[detail]?.areaBytes ?: 0L), p.alreadyBytes, p.budgetMb)
    }

    fun planOf(s: Summary?): AreaDownload.Plan? = s?.plan(detailOf(s))

    /** T574: what Download fetches at the detail shown. */
    fun fetchOf(s: Summary?): AreaFetch? = s?.fetch?.get(detailOf(s))

    /**
     * T574: the live line ([fetchLine]); null while the shape in view is counted ([MEASURING]). In a drag the last figure stays until the
     * next is in; once the drag has ended the former shape's is not shown.
     */
    fun fetchLineOf(s: Summary?): String? = fetchOf(s)?.takeIf { current(s) }?.let { fetchLine(it, keeps = refusalOf(s) == null) }

    /** T574: [s] may be shown as the shape in view's: it is, or a drag is under way. */
    fun current(s: Summary?): Boolean = s != null && (s.revision == asked || AreaDraw.dragging)

    /** T574: the count shown is of the shape in view, so Download may go ([download]) and its refusals are this shape's. */
    fun ready(s: Summary?): Boolean = s != null && s.revision == asked && planOf(s) != null && fetchOf(s) != null &&
        !(s.fullPending && detailChoice == null) // a country's own detail is not known before its sizes: it would change under the tap

    /** The budget's refusal at [detail] (T140's sentence), by what the live line says where that is more than the plan's own tiles: of the whole area, however many taps it takes. */
    private fun budgetRefusalOf(s: Summary, detail: String): String? {
        val p = s.plan(detail) ?: return null
        return areaBudgetError(p.pinnedBytes, maxOf(p.bytes, s.fetch[detail]?.bytes ?: 0L), p.alreadyBytes, p.budgetMb)
    }

    /** Why the detail shown cannot be downloaded: nothing new (T343), the public map source's cap (T369), the budget. */
    fun refusalOf(s: Summary?): String? {
        val p = planOf(s) ?: return null
        return nothingNewOf(s) ?: p.capRefusal ?: budgetRefusalOf(s!!, detailOf(s))
    }

    /** T573b: the card's sentence for an area that takes more than one tap ([tapsCardLine]); null for any other. */
    fun tapsLineOf(s: Summary?): String? = tapsOf(s)?.let { f -> tapsCardLine(f.vectorTiles, f.vectorBytes) }

    /** What the taps are counted of: the fetch shown, where the public map source brings it and Download is offered. */
    private fun tapsOf(s: Summary?): AreaFetch? = if (planOf(s)?.direct == true && refusalOf(s) == null) fetchOf(s) else null

    /** T369: true when the refusal shown is the public vector source's cap ([AreaDownload.Plan.capRefusal]; `GET /areas/picker` `overCap`). */
    fun capRefusalOf(s: Summary?): Boolean = planOf(s)?.capRefusal.let { it != null && it == refusalOf(s) }

    /** T343: [HeldHere]'s answer over the shape's box at the detail shown; null for a country and for main roads. */
    fun heldOf(s: Summary?): HeldHere.Held? = s?.held?.get(detailOf(s))

    /**
     * T343: the card's first line, what the phone holds here ([heldLine]). T574: none where what is held lies in the shape's box beside the
     * shape itself, which has no tile of it; what holds the whole box holds the shape, also at less detail than is asked for.
     */
    fun heldLineOf(s: Summary?): String? {
        val held = heldOf(s) ?: return null
        val under = held.holders.any { it.share >= HeldHere.WHOLE } || held.verdict == HeldHere.Verdict.COARSER && held.share >= HeldHere.WHOLE
        val beside = !under && fetchOf(s)?.let { it.heldKnown && it.heldTiles == 0L && nothingNewOf(s) == null } == true
        return heldLine(held).takeUnless { beside }
    }

    /** T343, T574: the line in place of Download where this very area is saved already ([alreadyKept]); held by another, it is still downloaded. */
    fun nothingNewOf(s: Summary?): String? = if (s != null && detailOf(s) in s.kept) NOTHING_NEW else null

    /** T192: the estimated trail graph of [p]'s vector tiles ([graphEstimateBytes]), for the first run's map. */
    fun graphBytesOf(p: AreaDownload.Plan): Long =
        graphEstimateBytes(p.manifest.items.filterIsInstance<TilesItem>().filter { it.route == AreaManifest.ROUTE_OSM }.sumOf { it.bytes })

    /** T157: the line under the live line: what the medium detail keeps and drops (T449: what main roads only holds); null at the other details. */
    fun hintOf(s: Summary?): String? = if (s == null || s.error != null) null else when (detailOf(s)) {
        DETAIL_MEDIUM -> MEDIUM_DETAIL_HINT
        DETAIL_ROADS -> ROADS_DETAIL_HINT
        else -> null
    }

    /**
     * T574: a detail's words in the choice. A country's carries its size ("Full (about 230 MB)"), the list's estimate until its own count
     * is in, since a large country's deeper details take a moment; a polygon's and a circle's are counted together, so a tap shows the line.
     */
    fun detailLabelOf(s: Summary?, detail: String): String {
        val c = mode as? Mode.Country ?: return pickerDetailLabel(detail, null)
        val e = CountrySizes.entries[c.code]
        val measured = when (detail) { DETAIL_FULL -> e?.full; DETAIL_MEDIUM -> e?.medium; DETAIL_LESS -> e?.less; else -> null }
        return pickerDetailLabel(detail, s?.fetch?.get(detail)?.bytes ?: measured?.takeUnless { it.tooLarge }?.bytes)
    }

    /** The card's title: what the entrance said, or the country's name. */
    fun titleOf(m: Mode): String = if (editing != null) OfflineMapList.EDIT_SHAPE else when (m) {
        is Mode.Around -> m.place?.let { "$AROUND_PLACE $it" } ?: AROUND_HERE
        is Mode.Country -> Countries.byCode(m.code)?.name ?: CHOOSE_COUNTRY
        Mode.Countries -> CHOOSE_COUNTRY
        Mode.Draw -> DOWNLOAD_THIS_AREA
    }

    /**
     * Downloads the detail shown as an area of tiles (any thread but the UI's: it records the area); T573b: over the public map source's
     * cap, this tap's share of it. Throws, with nothing recorded or fetched, while the shape in view is still counted and where it is refused.
     */
    fun download(): Map<String, Any?> {
        if (editing != null) return save() // T575
        class Pick(val plan: AreaDownload.Plan?, val ready: Boolean, val label: String, val refusal: String?)
        val app = DystopoApp.instance
        val k = app.map.onMain { summary.let { s -> Pick(planOf(s), ready(s), name.trim(), refusalOf(s)) } }
        val p = k.plan
        check(p != null && k.ready) { "nothing planned yet: the shape in view is still being measured" }
        k.refusal?.let { throw IllegalStateException(it) }
        return try {
            val n = k.label.ifEmpty { p.area.name ?: defaultName(p.area, java.time.LocalDate.now()) }
            AreaDownload.start(p.area.withName(n), n).also { app.map.onMain { close(); Areas.screenOpen = true } }
        } catch (e: RuntimeException) {
            main.post { downloadError = e.message }
            throw e
        }
    }

    /** The picker's state for `GET /areas/picker` (main thread). */
    fun json(): Map<String, Any?> {
        val s = summary
        val p = planOf(s)
        val m = mode
        val out = linkedMapOf<String, Any?>(
            "mode" to m?.key, "shape" to m?.shape, "title" to m?.let { titleOf(it) }, "sheetOpen" to Areas.screenOpen, "backToSheet" to backToSheet,
            "name" to name, "detail" to detailOf(s), "detailChosen" to detailChoice,
            "revision" to revision, "plannedRevision" to s?.revision, "planned" to (s != null && s.revision == revision && !s.fullPending),
            "error" to (downloadError ?: s?.error),
            // T574: the live line and its figures: to fetch, held of it, and the whole area's.
            "fetchLine" to fetchLineOf(s), "fetch" to fetchOf(s)?.json(),
            "details" to PICKER_DETAILS.map { d -> linkedMapOf("detail" to d, "label" to detailLabelOf(s, d), "tiles" to s?.fetch?.get(d)?.tiles, "bytes" to s?.fetch?.get(d)?.bytes) },
            "timeLine" to timeLineOf(s), "hint" to hintOf(s),
            "refusal" to refusalOf(s), "refused" to (refusalOf(s) != null), "canDownload" to (ready(s) && refusalOf(s) == null),
            "overCap" to capRefusalOf(s), "cap" to p?.json(fetchOf(s))?.get("cap"), // T369: the public vector source's cap, for the plan shown
            "taps" to tapsOf(s)?.let { f -> AreaLimit.taps(f.vectorTiles, f.vectorBytes).count }, "tapsLine" to tapsLineOf(s), "button" to DOWNLOAD, // T573b
            // T343: what the phone holds here (the card's first line), the line in place of Download, and the rule's answer per detail.
            "heldLine" to heldLineOf(s), "nothingNew" to nothingNewOf(s), "held" to s?.held?.mapValues { it.value.json() },
            "pastHeapLimit" to p?.pastHeapLimit, "heapTiles" to p?.heapTiles, // T152: said, never a refusal
            "zooms" to p?.let { listOf(it.area.minZoom, it.area.maxZoom) }, "demMaxZoom" to p?.area?.demMaxZoom,
            "id" to p?.area?.id, // T157: the id of the area Download would record (each detail's differs)
            "full" to s?.full?.json(s.fetch[DETAIL_FULL]), "medium" to s?.medium?.json(s.fetch[DETAIL_MEDIUM]), "less" to s?.less?.json(s.fetch[DETAIL_LESS]), "roads" to s?.roads?.json(s.fetch[DETAIL_ROADS]), "layerFeatures" to PickerLayer.features, // T449: roads
            "drawing" to AreaDraw.json(),
            "key" to keyLevels.map { linkedMapOf("level" to it.key, "label" to it.label) }, // T366: the card's key, as drawn
            "circle" to (m as? Mode.Around)?.let { a ->
                val h = edgeOf(a)
                linkedMapOf("lat" to a.center.lat, "lon" to a.center.lon, "radiusM" to a.radiusM, "radiusText" to radiusText(a.radiusM, AppSettings.units), "handle" to listOf(h.lat, h.lon), "place" to a.place)
            },
            "country" to (m as? Mode.Country)?.let { c -> Countries.byCode(c.code)?.let { linkedMapOf("code" to it.code, "name" to it.name, "nameLong" to it.nameLong, "toleranceM" to it.toleranceM) } },
            "filter" to filter,
            // T221: what the camera fitted, and the point at the middle of the band above the card (`GET /camera`'s centre lies below it, under the card's share).
            // T574: the camera the editor moves: `easing`, the view Cancel goes back to, and whether every handle is where a finger reaches it.
            "camera" to linkedMapOf("easing" to easing(), "back" to before?.camera?.let { c -> listOf(c.target?.latitude, c.target?.longitude, c.zoom) }, "handlesInReach" to AreaDraw.handlesInReach()),
            "fit" to lastFit?.let { linkedMapOf("box" to listOf(it.minLon, it.minLat, it.maxLon, it.maxLat), "centre" to listOf(it.centerLat, it.centerLon)) },
        )
        editRefused?.let { out["editRefused"] = it.second } // T575
        editing?.let { e -> // T575: the same names where they mean the same
            val c = s?.edit
            out += linkedMapOf(
                "editing" to linkedMapOf("id" to e.id, "name" to e.name, "detail" to e.detail) + c?.json().orEmpty().mapKeys { (k, _) -> if (k == "id") "newId" else k },
                "fetchLine" to editLineOf(s), "refusal" to c?.refusal, "refused" to (c?.refusal != null), "canDownload" to canSave(s), "tapsLine" to c?.tapsLine, "button" to SAVE, "id" to c?.id, "saving" to saving,
            )
        }
        return out
    }

    /** T140: how long the fetch takes at the last download's speed; null before the first, and with nothing to fetch. */
    fun timeLineOf(s: Summary?): String? = fetchOf(s)?.takeIf { it.tiles > 0 && current(s) }?.let { f -> timeLine(f.bytes, planOf(s)?.bytesPerMs) }

    /** T221: the box of the last [fit], for `GET /areas/picker` `fit`. */
    @Volatile private var lastFit: PackBounds? = null

    /** T574: the camera on [b] where its handles are in reach above the card ([cameraFor]), nearer or further out as it needs. Main thread. */
    private fun fit(b: PackBounds) {
        lastFit = b
        val pane = AreaDraw.pane() ?: return
        val bearing = DystopoApp.instance.map.map?.cameraPosition?.bearing ?: return
        val corners = listOf(AreaPoint(b.maxLat, b.minLon), AreaPoint(b.minLat, b.minLon), AreaPoint(b.minLat, b.maxLon), AreaPoint(b.maxLat, b.maxLon))
        ease(cameraFor(corners, bearing, pane, AreaDraw.reach(pane), MapController.MIN_ZOOM, FIT_MAX_ZOOM))
    }

    /** T574: the camera before the editor moved it, and whether the map followed the position ([followed]: how); Cancel puts it back. */
    private class Before(val camera: CameraPosition, val followed: MapController.CameraMode?)
    private var before: Before? = null
    /** The camera move under way: its number, and when it is over at the latest (a map in the background draws none). */
    private var eases = 0
    private var easeEnds = 0L

    /** Keeps the camera for Cancel, once an opening: another shape opened over this one goes back to the first. Main thread. */
    private fun remember() {
        if (before != null) return
        val map = DystopoApp.instance.map
        before = map.map?.cameraPosition?.let { c -> Before(c, MapOrientation.cameraMode.takeIf { MapOrientation.following }) }
    }

    private fun goBack() {
        val b = before ?: return
        before = null
        ease(b.camera) { landed -> if (landed) b.followed?.let { MapOrientation.setCameraMode(it, "editorCancel") } }
    }

    private fun ease(c: EditorCamera) =
        ease(CameraPosition.Builder().target(LatLng(c.lat, c.lon)).zoom(c.zoom).bearing(c.bearing).tilt(0.0).padding(0.0, 0.0, 0.0, 0.0).build())

    private fun ease(to: CameraPosition, landed: (Boolean) -> Unit = {}) {
        val n = ++eases
        easeEnds = SystemClock.elapsedRealtime() + EASE_MS + 500
        DystopoApp.instance.map.easeCamera(to, EASE_MS) { ok -> if (n == eases) { easeEnds = 0L; landed(ok) } }
    }

    /** The editor moves the camera now. Main thread. */
    private fun easing(): Boolean = SystemClock.elapsedRealtime() < easeEnds

    private const val EASE_MS = 400
    /** The nearest a fit goes (a circle of 10 m, a small drawing). */
    private const val FIT_MAX_ZOOM = 16.0

    /** The share of the screen the picker card may take (its height cap); the camera fits in the rest. */
    const val CARD_SHARE = 0.48

    /** The largest circle: a drag, a step and `radiusM=` stop there. */
    const val MAX_RADIUS_M = AreaOfInterest.MAX_BUFFER_M

    /** T574: past this many tiles (all details) the sizes are published before the tiles held are looked up. */
    private const val FIRST_TILES = 40_000L
    /** T574: past this many tiles at one detail the tiles held are not looked up. */
    internal const val HELD_TILES = 4_000_000L
}

/**
 * T574: what a download of an area fetches now: [tiles] and their estimated [bytes] ([io.github.jasondorjeshort.dystopo.areas.TileSizes]), of [areaTiles] in all,
 * [heldTiles] of them on the phone ([heldKnown]: looked up), [mapTiles] of those only in a map; [areaBytes] the estimate of all. T573b:
 * [vectorTiles] of the [tiles], about [vectorBytes], are the map's, which the public map source counts per tap. T619: [renews] of the [tiles] take the place of older ones.
 */
class AreaFetch(val tiles: Long, val bytes: Long, val areaTiles: Long, val heldTiles: Long, val heldKnown: Boolean, val mapTiles: Long = 0L, val areaBytes: Long = bytes, val vectorTiles: Long = 0L, val vectorBytes: Long = 0L, val renews: Long = 0L) {
    fun json(): Map<String, Any?> = linkedMapOf("tiles" to tiles, "bytes" to bytes, "areaTiles" to areaTiles, "areaBytes" to areaBytes, "heldTiles" to heldTiles, "mapTiles" to mapTiles, "heldKnown" to heldKnown, "vectorTiles" to vectorTiles, "vectorBytes" to vectorBytes, "renews" to renews)
}

/** T573b: the tiles that the loop asks [server] for, for [area]: whole blocks and the overview above them. Every size and count shown of an area is theirs. Pure. */
internal fun askedOf(area: AreaOfInterest, server: String?): BlockSet =
    Blocks.wanted(listOf(AreaAsk.of(area)), if (server == DirectSources.SERVER) Blocks.TRUNK_TOP else Blocks.ELEVATION_TOP)

/** T574, T573b: what a download of [area] fetches now; without [held], or for more than [AreaPicker.HELD_TILES], as if nothing were held. Not for a thread that draws. */
internal fun fetchNow(area: AreaOfInterest, held: Boolean = true): AreaFetch {
    val ask = AreaAsk.of(area)
    val own = AreaLoop.asked(ask)
    val whole = areaFetch(own, null)
    return if (!held || whole.tiles > AreaPicker.HELD_TILES) whole else areaFetch(own, AreaLoop.cost(ask))
}

/**
 * T574, T573a: what a download of an area that asks for [own] fetches, [cost] being what its pass would bring now (null: not looked up, nothing
 * taken off). Blocks and the overview's tiles come whole, so it is more than the shape's own tiles. Pure, tested.
 */
internal fun areaFetch(own: BlockSet, cost: LoopApp.Cost?): AreaFetch {
    val tiles = BlockLayer.entries.sumOf { own.tiles(it) }
    val bytes = BlockLayer.entries.sumOf { own.bytes(it) }
    if (cost == null) return AreaFetch(tiles, bytes, tiles, 0L, heldKnown = false, vectorTiles = own.tiles(BlockLayer.MAP), vectorBytes = own.bytes(BlockLayer.MAP))
    // A block that its source gave deeper before is asked that deep again.
    return AreaFetch(cost.tiles, cost.adds, tiles, maxOf(0L, tiles - cost.tiles), heldKnown = true, mapTiles = cost.ofMaps, areaBytes = bytes, vectorTiles = cost.mapTiles, vectorBytes = cost.mapBytes, renews = cost.renews)
}

/** T574 (ADR 0031: the owner's words to adjust): the editor's live line, "Downloads about 128 MB (1,414 tiles)"; with nothing to fetch, "All 40 tiles are on this phone already", and "; Download keeps them" where a Download is offered ([keeps]) and does (a map's own tiles go with the map). Pure, tested. */
internal fun fetchLine(f: AreaFetch, keeps: Boolean = true): String {
    fun n(v: Long) = String.format(java.util.Locale.US, "%,d", v) + if (v == 1L) " tile" else " tiles"
    if (f.tiles == 0L) return "All ${n(f.areaTiles)} are on this phone already" + if (keeps && f.mapTiles == 0L) "; Download keeps them" else ""
    return "Downloads about ${aboutSize(f.bytes)} (${n(f.tiles)})"
}

/** T574: a detail's words in the editor's choice, "Full", "Medium", "Less", "Main roads only", with a size "Full (about 230 MB)". Pure, tested. */
internal fun pickerDetailLabel(detail: String, bytes: Long?): String =
    detailWord(AreaDetail.byKey(detail)!!).replaceFirstChar { it.uppercase() } + if (bytes == null) "" else " (about ${aboutSize(bytes)})"

/**
 * T153 (ADR 0041 §5, "a detail level chosen for the view"), T170, T574: **the detail the editor opens with**, one rule for every
 * entrance: Full for a shape of a few km (a view from z12, a circle to 5 km: tens of MB), Medium for a county (every path and place of
 * Full with coarser terrain), Less for a state. At Full an area of tiles is several times the size of the map a server builds for
 * the same box, which is why Full starts no wider. The map's button asks the phone about the same detail (`OnlineUi.heldFor`), as does
 * a search result's offer ([circleDetail], `aroundHeld`). It holds until the user taps a detail; a tapped one stays while the shape
 * changes ([AreaPicker.detailOf]). A country's is [countryDetail]. Pure, tested.
 */
internal fun regionDetail(viewZoom: Double): String = when {
    viewZoom + ZOOM_EPS >= REGION_FULL_FROM_ZOOM -> DETAIL_FULL
    viewZoom + ZOOM_EPS >= REGION_MEDIUM_FROM_ZOOM -> DETAIL_MEDIUM
    else -> DETAIL_LESS
}

/** T574: the same rule for a circle, by its radius: Full to [CIRCLE_FULL_TO_M] (5 km, so 3 mi too), Medium above. Pure, tested. */
internal fun circleDetail(radiusM: Double): String = if (radiusM <= CIRCLE_FULL_TO_M + 1) DETAIL_FULL else DETAIL_MEDIUM

/** T153, T574 (10 before): the view zoom from which a polygon opens at full detail. */
internal const val REGION_FULL_FROM_ZOOM = 12.0
/** T170: the view zoom from which a polygon opens at medium detail (below [REGION_FULL_FROM_ZOOM]). */
internal const val REGION_MEDIUM_FROM_ZOOM = 8.0
/** T574: the largest circle that opens at full detail. */
internal const val CIRCLE_FULL_TO_M = 5_000.0
/** A camera set to z12 may read back a hair under it. */
private const val ZOOM_EPS = 1e-3

/** T343: "full detail", "medium detail", "less detail", "low detail" ([HeldHere.LOW]). */
internal fun detailWords(detail: String): String = "$detail detail"

/**
 * T343 (ADR 0031: the coordinator's words, listed for the owner): the card's first line, what the phone holds over the shape's box.
 * The finest holding that holds the whole box: "On this phone at medium detail"; else the finest that holds part of it: "Part of this
 * area is on this phone at full detail"; null when nothing is held. T574: without what it is good for: a map and an area answer
 * alike. Pure, tested.
 */
internal fun heldLine(h: HeldHere.Held?): String? {
    if (h == null || h.verdict == HeldHere.Verdict.NOTHING) return null
    val whole = h.holders.firstOrNull { it.share >= HeldHere.WHOLE }
    if (whole != null) return "$HELD_WHOLE ${detailWords(whole.detail)}"
    val part = h.finest ?: return null
    return "$HELD_PART ${detailWords(part.detail)}"
}

/**
 * T574: whether an area is on the phone already, so its Download has nothing to do: its own record ([state], null: none) is done and no
 * tile of it ([f]) is left to fetch. Tiles another area or a map holds, or only seen earlier, do not count: ADR 0089, an area keeps
 * what it names, whatever happens to the other. Pure, tested.
 */
internal fun alreadyKept(f: AreaFetch?, state: String?): Boolean = state == "done" && f != null && f.heldKnown && f.tiles == 0L

/** T343: the card's held lines (ADR 0031). */
internal const val HELD_WHOLE = "On this phone at"
internal const val HELD_PART = "Part of this area is on this phone at"
internal const val NOTHING_NEW = "Already on this phone: nothing new at this detail"

/** T153: the rectangle of [box] as an area (a polygon, counter-clockwise) at z8 to [maxZoom]. */
internal fun regionArea(box: PackBounds, maxZoom: Int, name: String?): AreaOfInterest =
    AreaDraw.area(regionRing(box), name).let { it.withZooms(it.minZoom, maxZoom) }

/** T157: the rectangle of [box] as an area at [detail] (the medium detail's elevation cap included). */
internal fun regionArea(box: PackBounds, detail: AreaDetail, name: String?): AreaOfInterest = AreaDraw.area(regionRing(box), name).at(detail)

/** T153: [box]'s corners as a ring. Pure, tested. */
internal fun regionRing(box: PackBounds): List<AreaPoint> {
    require(box.maxLon > box.minLon && box.maxLat > box.minLat) { "the view's box is empty or crosses the 180th meridian" }
    return listOf(AreaPoint(box.minLat, box.minLon), AreaPoint(box.minLat, box.maxLon), AreaPoint(box.maxLat, box.maxLon), AreaPoint(box.maxLat, box.minLon))
}

/** T142: the detail a country opens at: full only when [fullFits], else (T157) medium when [mediumFits], else less. Pure, tested. */
internal fun countryDetail(fullFits: Boolean?, mediumFits: Boolean? = null): String = when {
    fullFits == true -> DETAIL_FULL
    mediumFits == true -> DETAIL_MEDIUM
    else -> DETAIL_LESS
}

/** T142: the circle's radius to start with: 5 km, or 3 mi. Pure, tested. */
internal fun defaultRadius(units: ContourUnits): Double = if (units == ContourUnits.FEET) 3 * MILE_M else 5_000.0

private fun unitM(units: ContourUnits): Double = if (units == ContourUnits.FEET) MILE_M else 1_000.0

/** T574: a dragged radius in tenths of the unit (what [radiusText] says is what is downloaded), 0.1 to the most 20 km holds. Pure, tested. */
internal fun snapRadius(m: Double, units: ContourUnits): Double {
    val tenth = unitM(units) / 10
    val most = kotlin.math.floor(AreaPicker.MAX_RADIUS_M / tenth + 1e-9)
    return Math.round(m / tenth).toDouble().coerceIn(1.0, most) * tenth
}

/** T574: "5 km", "5.2 km", "3 mi", "0.4 mi". Pure, tested. */
internal fun radiusText(m: Double, units: ContourUnits): String {
    val v = Math.round(m / unitM(units) * 10) / 10.0
    return (if (v == Math.floor(v)) "${v.toLong()}" else "$v") + if (units == ContourUnits.FEET) " mi" else " km"
}

/** T574: the radii stepped through without a drag: half a unit, then each whole kilometre or mile to 20 km. Pure, tested. */
internal fun radiusSteps(units: ContourUnits): List<Double> =
    listOf(0.5 * unitM(units)) + (1..(AreaPicker.MAX_RADIUS_M / unitM(units) + 1e-9).toInt()).map { it * unitM(units) }

/** T574: the next of [radiusSteps] above or below [m]; past either end [m] itself. Pure, tested. */
internal fun nextRadius(m: Double, up: Boolean, units: ContourUnits): Double = radiusSteps(units).let { s ->
    if (up) s.firstOrNull { it > m + 1 } ?: maxOf(m, s.last()) else s.lastOrNull { it < m - 1 } ?: minOf(m, s.first())
}

/**
 * T574: the radius for the value [v] an accessibility service asks for (a place among [radiusSteps], clamped to them) while the
 * radius is [m]: one step for a value a step away, the radius there for any other, and [m] as it is where [v] is where it stands (a
 * radius dragged past the last step stays). Pure, tested.
 */
internal fun radiusAsked(m: Double, v: Float, units: ContourUnits): Double {
    val at = radiusPosition(m, units)
    val s = radiusSteps(units)
    return when {
        kotlin.math.abs(v - at) < 1e-3f -> m
        kotlin.math.abs(v - at) <= 1.01f -> nextRadius(m, up = v > at, units)
        else -> s[Math.round(v).coerceIn(0, s.size - 1)]
    }
}

/** T574: where [m] lies among [radiusSteps], as an index with its fraction between two of them. Pure, tested. */
internal fun radiusPosition(m: Double, units: ContourUnits): Float {
    val s = radiusSteps(units)
    val i = s.indexOfLast { it <= m + 1 }
    if (i < 0) return 0f
    if (i == s.size - 1) return i.toFloat()
    return (i + ((m - s[i]) / (s[i + 1] - s[i])).coerceIn(0.0, 1.0)).toFloat()
}

/** T574: the box the camera fits for a circle in [b]: its handle stays off the screen's edge, where a drag is the system's back gesture. Pure, tested. */
internal fun circleFit(b: PackBounds): PackBounds {
    val w = (b.maxLon - b.minLon) * CIRCLE_PAD
    val h = (b.maxLat - b.minLat) * CIRCLE_PAD
    return PackBounds(b.minLon - w, b.minLat - h, b.maxLon + w, b.maxLat + h)
}
private const val CIRCLE_PAD = 0.15

/** T574: the camera is to follow a circle that now takes [now]: it comes near the edge of the last fit [last] or is under half of it. Pure, tested. */
internal fun fitNeeded(last: PackBounds?, now: PackBounds): Boolean {
    if (last == null) return true
    val w = last.maxLon - last.minLon
    return now.minLon < last.minLon + w / 20 || now.maxLon > last.maxLon - w / 20 || now.maxLon - now.minLon < w * 0.45
}

/**
 * T142: the box to fit a country to. T221: its largest part plus every part within one span of it (the gap between the two
 * boxes, per axis, is at most the largest part's width and height), so France opens on the mainland and Corsica while New
 * Zealand, Japan, Indonesia and the United States keep their main group; what lies further stays in the download, only out
 * of the first view. Across the antimeridian a part on the far side counts as far (T142's case: a box must not wrap the
 * world). Pure, tested.
 */
internal fun countryBox(rings: List<List<AreaPoint>>): PackBounds {
    val parts = PolygonRings.outer(rings)
    val big = PolygonRings.bounds(listOf(parts.maxByOrNull { PolygonRings.ringAreaM2(it) }!!), 0.0)
    val near = parts.filter { part ->
        val b = PolygonRings.bounds(listOf(part), 0.0)
        maxOf(b.minLon - big.maxLon, big.minLon - b.maxLon) <= big.maxLon - big.minLon &&
            maxOf(b.minLat - big.maxLat, big.minLat - b.maxLat) <= big.maxLat - big.minLat
    }
    return PolygonRings.bounds(near, 0.0).let { PackBounds(it.minLon, it.minLat, it.maxLon, it.maxLat) }
}

private const val MILE_M = 1609.344

/** T449 (ADR 0075): the fourth detail's key ([AreaDetail.ROADS]), below Less. */
const val DETAIL_ROADS = "roads"

/** T449: the picker's choices: the three map details ([DETAILS]) and [DETAIL_ROADS]. */
val PICKER_DETAILS = DETAILS + DETAIL_ROADS

/** T449 (ADR 0031: the coordinator's words, listed for the owner): what "Main roads only" holds, under its live line. */
internal const val ROADS_DETAIL_HINT = "Major roads (motorways, trunk and primary roads) for long routes; no terrain, paths or places"

/** T142: the list's button, and the titles by the entrance (T574: the polygon's is the map button's words). */
internal const val DRAW_AREA = "Draw an area"
/** The card's button. */
private const val DOWNLOAD = "Download"
internal const val DOWNLOAD_THIS_AREA = "Download this area"
internal const val AROUND_HERE = "Download around here"
internal const val AROUND_PLACE = "Download around"
/** T142: the polygon's hint. */
internal const val DRAW_HINT = "Tap the map to add a corner. Drag a corner or a midpoint to move it; long-press a corner to remove it."
/** T574: the circle's hint and its radius's name ("Radius 5 km"). */
internal const val CIRCLE_HINT = "Drag the dot on the edge to change the size."
internal const val RADIUS_LABEL = "Radius"
internal const val NAME_LABEL = "Name"

private val Ink = Color(0xFF2B2420)
private val Muted = Color(0xFF6B5A4A)
private val Paper = Color(0xFFFFFCF5)
/** T343: the links' blue, darkened from 0xFF2C7BB6 (4.4:1 on [Paper], under 4.5) to 5.7:1 (the a11y screen download-card). */
private val Link = Color(0xFF1F6A9E)
private val Teal = Color(0xFF00796B)
private val Red = Color(0xFFB0302A)
private val Line = Color(0xFFE2D8C6)
/** T574: Download's ground while the shape in view is counted (5:1 under its white words). */
private val Waiting = Color(0xFF7A6E62)

/**
 * T142, T574: the editor's card at the bottom of the map: the shape's own controls, the name, the detail, the live line and Download.
 * Capped at [AreaPicker.CARD_SHARE] of the screen, scrolling past it.
 */
@Composable
internal fun PickerCard() {
    val m = AreaPicker.mode ?: return
    val app = DystopoApp.instance
    LaunchedEffect(Unit) { app.map.mapView?.let { PickerLayer.bind(it) } }
    BackHandler { AreaPicker.back() }
    val maxH = (LocalConfiguration.current.screenHeightDp * AreaPicker.CARD_SHARE).dp
    Box(Modifier.fillMaxSize()) {
        Column(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().heightIn(max = maxH)
                .background(Paper, RoundedCornerShape(topStart = 14.dp, topEnd = 14.dp)).navigationBarsPadding()
                .pointerInput(Unit) { detectTapGestures { } } // T235 (T226's guard): a tap on its paper added a corner to the drawing beneath
                .verticalScroll(rememberScrollState()).padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                BasicText(AreaPicker.titleOf(m), Modifier.weight(1f), style = TextStyle(color = Ink, fontSize = 18.sp, fontWeight = FontWeight.Bold))
                CardAction("Cancel", Muted) { AreaPicker.back() }
            }
            when (m) {
                AreaPicker.Mode.Draw -> {
                    BasicText(DRAW_HINT, style = TextStyle(color = Muted, fontSize = 12.sp))
                    CardAction("Undo", if (AreaDraw.canUndo) Link else Muted) { AreaDraw.undo() }
                    PointLine() // T575
                }
                is AreaPicker.Mode.Around -> {
                    BasicText(CIRCLE_HINT, style = TextStyle(color = Muted, fontSize = 12.sp))
                    RadiusLine(m)
                }
                is AreaPicker.Mode.Country -> Countries.byCode(m.code)?.let { c -> c.nameLong.takeIf { it != c.name } }?.let { BasicText(it, style = TextStyle(color = Muted, fontSize = 12.sp)) }
                AreaPicker.Mode.Countries -> Unit
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                BasicText(NAME_LABEL, style = TextStyle(color = Muted, fontSize = 13.sp))
                Box(Modifier.weight(1f).background(Color.White, RoundedCornerShape(8.dp)).border(1.dp, Line, RoundedCornerShape(8.dp)).padding(horizontal = 10.dp, vertical = 6.dp)) {
                    BasicTextField(AreaPicker.name, { AreaPicker.name = it }, singleLine = true, textStyle = TextStyle(color = Ink, fontSize = 14.sp), modifier = Modifier.fillMaxWidth())
                }
            }
            SummaryLines()
            PickerKey() // T366
        }
    }
}

/**
 * T366 (finding 2026-11-23-outline-colours-by-map-detail): the card's key, the levels on screen: the area being drawn and every
 * level whose outline crosses the view ([AreaOutlines.levelsIn]), each a swatch in its outline's look and its name, the area
 * being drawn first, then finest to coarsest, a map not used last ([DetailOutline.keyOrder]). Read again every second while the
 * card is up (the camera moves under it); the outlines take the night palette when the map's style turns to it. Nothing when
 * only the area being drawn would be listed.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PickerKey() {
    val app = DystopoApp.instance
    var night by androidx.compose.runtime.remember { mutableStateOf(AppSettings.mapOptions.night) }
    LaunchedEffect(Unit) {
        while (true) {
            night = AppSettings.mapOptions.night
            AreaOutlines.restyle()
            val box = OnlineView.currentOnMain(app)?.bounds
            val saved = box?.let { AreaOutlines.levelsIn(it) }.orEmpty()
            val levels = if (saved.isEmpty()) emptyList() else DetailOutline.keyOrder(saved + listOfNotNull(DetailOutline.Level.DRAFT.takeIf { PickerLayer.features > 0 }))
            if (levels != AreaPicker.keyLevels) AreaPicker.keyLevels = levels
            io.github.jasondorjeshort.dystopo.app.Foreground.delay(1000)
        }
    }
    val levels = AreaPicker.keyLevels
    val held = AreaPicker.summary?.edit?.held.orEmpty().isNotEmpty() // T575: the tinted squares
    if (levels.isEmpty() && !held) return
    FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (held) Row(verticalAlignment = Alignment.CenterVertically) {
            LookSwatch(DetailOutline.held(night), night)
            BasicText(DetailOutline.HELD_LABEL, style = TextStyle(color = Muted, fontSize = 12.sp))
        }
        for (l in levels) Row(verticalAlignment = Alignment.CenterVertically) {
            LevelSwatch(l, night)
            BasicText(l.label, style = TextStyle(color = Muted, fontSize = 12.sp))
        }
    }
}

/**
 * T574: the circle's radius, "Radius 5 km". The handle on the map changes it by a drag; this line is the way without one: it is
 * adjustable, so TalkBack (volume keys, swipe up and down) and switch access step it ([AreaPicker.stepRadius]), as do the left and
 * right arrow keys of a keyboard. Its value is spoken as the text.
 */
@Composable
private fun RadiusLine(a: AreaPicker.Mode.Around) {
    val units = AppSettings.units
    val text = radiusText(a.radiusM, units)
    val at = radiusPosition(a.radiusM, units)
    val last = radiusSteps(units).size - 1
    Box(
        Modifier.fillMaxWidth().heightIn(min = 48.dp)
            .onKeyEvent { e ->
                val up = when (e.key) { Key.DirectionRight -> true; Key.DirectionLeft -> false; else -> return@onKeyEvent false }
                if (e.type == KeyEventType.KeyDown) AreaPicker.stepRadius(up)
                true
            }
            .semantics(mergeDescendants = true) {
                contentDescription = RADIUS_LABEL
                stateDescription = text
                progressBarRangeInfo = ProgressBarRangeInfo(at, 0f..last.toFloat(), last - 1)
                setProgress { v ->
                    AreaPicker.setRadius(radiusAsked(a.radiusM, v, units))
                    true
                }
            }
            .focusable(),
        contentAlignment = Alignment.CenterStart,
    ) { BasicText("$RADIUS_LABEL $text", style = TextStyle(color = Ink, fontSize = 15.sp, fontWeight = FontWeight.Bold)) }
}

/** T574: the detail, one choice of four ([PICKER_DETAILS]); a tap shows its live line. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DetailChoice(s: AreaPicker.Summary?) {
    val shown = AreaPicker.detailOf(s)
    CountrySizes.revision // a country's sizes come from the list's until its own are counted
    FlowRow(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (d in PICKER_DETAILS) {
            val on = d == shown
            Box(Modifier.heightIn(min = 48.dp).selectable(selected = on, role = Role.RadioButton) { AreaPicker.choose(d) }.testTag("pickerDetail:$d"), contentAlignment = Alignment.Center) {
                BasicText(
                    AreaPicker.detailLabelOf(s, d),
                    style = TextStyle(color = if (on) Color.White else Ink, fontSize = 13.sp, fontWeight = FontWeight.Bold),
                    modifier = Modifier.background(if (on) Teal else Color.White, RoundedCornerShape(14.dp)).border(1.dp, if (on) Teal else Line, RoundedCornerShape(14.dp))
                        .padding(horizontal = 12.dp, vertical = 7.dp),
                )
            }
        }
    }
}

/** What is held here, the detail, the live line of what Download fetches, and Download or why not. */
@Composable
private fun SummaryLines() {
    // T156: POST_NOTIFICATIONS (Android 13+) asked once, at the first Download (the download's notification); denied, the download still runs.
    val context = androidx.compose.ui.platform.LocalContext.current
    val notificationAsk = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.RequestPermission()) { }
    val s = AreaPicker.summary
    AreaPicker.downloadError?.let { BasicText(it, style = TextStyle(color = Red, fontSize = 12.sp)) }
    s?.error?.let { BasicText(it, style = TextStyle(color = Red, fontSize = 13.sp)); return }
    if (AreaPicker.editing != null) { EditLines(s) { if (io.github.jasondorjeshort.dystopo.app.tracking.NotificationPrompt.shouldAsk(context)) notificationAsk.launch(io.github.jasondorjeshort.dystopo.app.tracking.NotificationPrompt.PERMISSION) }; return } // T575
    AreaPicker.heldLineOf(s)?.let { BasicText(it, style = TextStyle(color = Ink, fontSize = 13.sp)) } // T343: what the phone holds here, first
    DetailChoice(s)
    val current = AreaPicker.current(s) // T574: after a drag, not the former shape's refusals either
    val nothingNew = AreaPicker.nothingNewOf(s).takeIf { current }
    if (nothingNew == null) BasicText(
        AreaPicker.fetchLineOf(s) ?: MEASURING, Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        style = TextStyle(color = Ink, fontSize = 15.sp, fontWeight = FontWeight.Bold),
    )
    AreaPicker.hintOf(s)?.let { BasicText(it, style = TextStyle(color = Muted, fontSize = 12.sp)) } // T157: what medium detail drops
    if (AreaPicker.planOf(s) == null) return
    if (nothingNew != null) { BasicText(nothingNew, style = TextStyle(color = Muted, fontSize = 13.sp)); return } // T343: no error: said in the muted ink, where Download would be
    AreaPicker.timeLineOf(s)?.let { BasicText(it, style = TextStyle(color = Muted, fontSize = 12.sp)) }
    val refusal = AreaPicker.refusalOf(s).takeIf { current }
    refusal?.let { BasicText(it, style = TextStyle(color = Red, fontSize = 12.sp)) }
    AreaPicker.tapsLineOf(s)?.takeIf { current }?.let { BasicText(it, style = TextStyle(color = Ink, fontSize = 13.sp)) } // T573b: how many taps it takes
    if (refusal == null) {
        val ready = AreaPicker.ready(s) // T574: greyed while the shape in view is counted: its refusal is not known yet
        BasicText(
            DOWNLOAD,
            style = TextStyle(color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold),
            modifier = Modifier.background(if (ready) Teal else Waiting, RoundedCornerShape(16.dp)).clickable(enabled = ready) {
                if (io.github.jasondorjeshort.dystopo.app.tracking.NotificationPrompt.shouldAsk(context)) notificationAsk.launch(io.github.jasondorjeshort.dystopo.app.tracking.NotificationPrompt.PERMISSION)
                thread(name = "picker-download") { runCatching { AreaPicker.download() } }
            }
                .padding(horizontal = 18.dp, vertical = 7.dp),
        )
    }
}

// T575
/** T575: an edit's detail, its live line of what Save fetches and frees, and Save or why not. [asks]: the notification's permission, before the first download. */
@Composable
private fun EditLines(s: AreaPicker.Summary?, asks: () -> Unit) {
    DetailChoice(s)
    val current = AreaPicker.current(s)
    val count = s?.edit?.takeIf { current }
    BasicText(AreaPicker.editLineOf(s) ?: EDIT_SIZES, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, style = TextStyle(color = Ink, fontSize = 15.sp, fontWeight = FontWeight.Bold))
    if (count?.waits == true) BasicText(EDIT_WAITS, style = TextStyle(color = Ink, fontSize = 13.sp))
    count?.cost?.renewsLine?.let { BasicText(it, style = TextStyle(color = Ink, fontSize = 13.sp)) } // T619
    count?.tapsLine?.let { BasicText(it, style = TextStyle(color = Ink, fontSize = 13.sp)) }
    count?.refusal?.let { BasicText(it, style = TextStyle(color = Red, fontSize = 12.sp)); return }
    val ready = AreaPicker.canSave(s)
    Box(
        Modifier.heightIn(min = 48.dp).clickable(enabled = ready, role = Role.Button) {
            if ((s?.edit?.cost?.downloads?.tiles ?: 0L) > 0L) asks()
            thread(name = "picker-save") { runCatching { AreaPicker.download() } }
        },
        contentAlignment = Alignment.CenterStart,
    ) {
        BasicText(
            SAVE, style = TextStyle(color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold),
            modifier = Modifier.background(if (ready) Teal else Waiting, RoundedCornerShape(16.dp)).padding(horizontal = 18.dp, vertical = 7.dp),
        )
    }
}

/**
 * T575: a polygon's corners without a drag, for TalkBack and switch access: one is chosen by Previous and Next and moved a step to one side
 * ([AreaDraw.step]). What each did is spoken.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PointLine() {
    val units = AppSettings.units
    val ring = AreaDraw.ring
    if (ring.size < 3) return
    BasicText(AreaDraw.pointLine ?: pointsLine(ring.size), Modifier.semantics { liveRegion = LiveRegionMode.Polite }, style = TextStyle(color = Ink, fontSize = 13.sp))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        PointButton(POINT_PREVIOUS) { AreaDraw.choose(-1) }
        PointButton(POINT_NEXT) { AreaDraw.choose(1) }
        if (AreaDraw.chosen != null) for (d in PointStep.entries) PointButton(d.label) { AreaDraw.step(d, units) }
    }
    if (AreaDraw.chosen != null) BasicText("$POINT_STEP ${stepText(stepM(ring, units), units)}", style = TextStyle(color = Muted, fontSize = 12.sp))
}

@Composable
private fun PointButton(text: String, onClick: () -> Unit) {
    Box(Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp).clickable(role = Role.Button, onClick = onClick).padding(horizontal = 6.dp), contentAlignment = Alignment.Center) {
        BasicText(text, style = TextStyle(color = Link, fontSize = 13.sp, fontWeight = FontWeight.Bold))
    }
}
// end T575

@Composable
private fun CardAction(text: String, color: Color = Link, onClick: () -> Unit) {
    BasicText(text, style = TextStyle(color = color, fontSize = 13.sp, fontWeight = FontWeight.Bold), modifier = Modifier.clickable(onClick = onClick).padding(vertical = 4.dp))
}
