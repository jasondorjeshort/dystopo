package io.github.jasondorjeshort.dystopo.app.search

import io.github.jasondorjeshort.dystopo.app.AppSettings
import io.github.jasondorjeshort.dystopo.app.control
import io.github.jasondorjeshort.dystopo.render.UnitFormat
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.jasondorjeshort.dystopo.app.DystopoApp
import io.github.jasondorjeshort.dystopo.search.PackHit
import java.util.Locale
import kotlin.concurrent.thread
import io.github.jasondorjeshort.dystopo.app.objectStateOf

private val Ink = Color(0xFF2B2420)
private val Muted = Color(0xFF6B5A4A)
private val Paper = Color(0xF2FFFCF5)
private val Line = Color(0xFFE2D8C6)
private val Accent = Color(0xFF7A4E2D)
/** T414: the offer's and the far row's links (the search box's old blue, 0xFF2C7BB6). */
private val Link = Color(0xFF2C7BB6)

/** Search box state (main thread; the debug routes change it through `onMain`). */
object SearchUi {
    var query by objectStateOf("")
    var hits by objectStateOf<List<PackHit>>(emptyList())
    /** The result list is open (typing opens it, choosing a result closes it). */
    var open by objectStateOf(false)
    var status by objectStateOf<String?>(null)
    var selected by objectStateOf<PackHit?>(null)
    /** T149: the text field has the focus (the box is open for typing). */
    var focused by objectStateOf(false)
    /** T580: the text [hits] answer (they come a moment after it was typed), and whether more may match in indexes there was no time to read. */
    var answered by objectStateOf<String?>(null)
    private var cutShort = false
    /** T639: the line of the last [refresh] for a number of results, so that it changes with them as they come. */
    private var says: (Int) -> String? = { null }
    private val box = BoxAsk()

    /** T255: what the offline maps hold at the camera's centre, read while the box is [wanted] (null otherwise). */
    var coverage by objectStateOf<MapCoverage?>(null)

    /**
     * T414: the camera's visible box, read with each [refresh] (main thread), so the chosen result's offer knows whether its
     * point is in view ([pointNear]); null before a first read.
     */
    var viewBox by objectStateOf<io.github.jasondorjeshort.dystopo.packs.PackBounds?>(null)

    /** T414: the chosen result is in or near the view (its download offer), else far from it (where it is, Show and Clear). */
    val selectedNear: Boolean get() = selected?.hit?.entry?.let { pointNear(viewBox, it.lat, it.lon) } ?: false

    /**
     * T475: what the phone holds of the circle "Download around" would open for [selected], asked once as it is chosen ([select],
     * off the main thread, [aroundHeld]); null before, or when the ask failed (the offer then shows, as before T475).
     */
    var around by objectStateOf<io.github.jasondorjeshort.dystopo.packs.HeldAround.Result?>(null)

    /** T414, T475: what shows under the box for the chosen result. */
    enum class Offer(val code: String) {
        /** "Download around <name>" ([aroundLine]): the result in or near the view, its circle not wholly held. */
        AROUND("around"),
        /** T475: the muted [AROUND_HELD] in the offer's place: the phone holds every cell the circle would fetch. */
        HELD("held"),
        /** Its name, "<distance> away", Show and Clear: the result far from the view. */
        FAR("far"),
    }

    /**
     * T475: the one decision of the offer under the box (the overlay draws it, `GET /search/status` `ui.offer` reports it): null
     * with no chosen result or while the result list is open.
     */
    val offer: Offer? get() = offerOf(selected != null, open, selectedNear, around?.held)

    /** T149: the indexes are wanted: the box is open (focused, or its result list open) or holds text. */
    val wanted: Boolean get() = focused || open || query.isNotBlank()

    /**
     * Asks for the places the text names ([PlaceSearch.ask]), nearest the camera's centre first; they are shown when they come. Main
     * thread, no file read. T149: loads or builds the indexes only while they are [wanted] (else it reads their states and starts
     * nothing), so no index is built at launch or after a download until the search box is used.
     */
    fun refresh() {
        viewBox = runCatching { DystopoApp.instance.map.map?.projection?.visibleRegion?.latLngBounds }.getOrNull()
            ?.let { io.github.jasondorjeshort.dystopo.packs.PackBounds(it.longitudeWest, it.latitudeSouth, it.longitudeEast, it.latitudeNorth) } // T414
        val q = query.trim()
        val want = wanted
        val states = if (want) PlaceSearch.ensure() else PlaceSearch.peek()
        val building = states.filter { it.status == "building" }
        // T255: where no offline map with a vector archive covers the view, why search finds nothing here comes first.
        // T377: search's own coverage: an area kept as tiles there is searchable (the route card's coverage is not changed).
        val sc = if (want) PlaceSearch.searchCoverageOnMain() else null
        val cov = sc?.first
        coverage = cov
        val here = sc?.second?.let { h -> states.firstOrNull { it.key == h.key } ?: h }
        fun line(found: Int): String? = when {
            !want && states.none { it.busy } -> null // not asked for yet: nothing to say
            // T639: above results no word of a missing map; what else there is to say of the indexes then follows
            cov != null && cov != MapCoverage.VECTOR && MapCoverage.searchSentence(cov, found) != null -> MapCoverage.searchSentence(cov, found)
            states.isEmpty() -> MapCoverage.searchSentence(MapCoverage.NO_MAP, found)
            // T377: the area in view is being indexed (its first index; a rebuild keeps the old one searchable)
            here != null && !here.answers && here.busy -> areaIndexingLine(here.pack, here.done, here.total)
            // T405: the area in view has an index of fewer zooms (the heap could not take them all): it finds fewer places
            here != null && here.fewerZooms -> areaFewerZoomsLine(here.pack)
            building.isNotEmpty() -> "Indexing places" + building.sumOf { it.total }.let { t -> if (t > 0) " ${building.sumOf { it.done } * 100 / t}%" else "..." } +
                if (building.size > 1) " (${building.size} maps)" else ""
            states.all { it.status == "error" } -> "Search index failed: ${states.first().error}"
            states.none { it.answers } && states.any { it.status == "refused" } -> SEARCH_NO_MEMORY // T149
            states.none { it.answers } -> "Loading search index..."
            cutShort && q.isNotEmpty() -> SEARCH_CUT_SHORT
            else -> null
        }
        says = ::line
        status = line(if (q.isEmpty()) 0 else hits.size)
        if (q.isEmpty()) { box.forget(); hits = emptyList(); answered = null; cutShort = false; return }
        val target = DystopoApp.instance.map.map?.cameraPosition?.target
        val state = PlaceSearch.answersState()
        if (!box.due(q, target?.latitude, target?.longitude, state, io.github.jasondorjeshort.dystopo.app.Foreground.started)) return // T580
        val asked = box.asked(q, target?.latitude, target?.longitude, state)
        PlaceSearch.ask(q, target?.latitude, target?.longitude, limit = 8) { found ->
            android.os.Handler(android.os.Looper.getMainLooper()).post {
                if (!box.over(asked, found != null, found?.cutShort == true) || query.trim() != q) return@post
                if (found == null && answered == q) return@post // what it had stays till it is asked again
                hits = found?.hits.orEmpty()
                answered = q
                cutShort = found?.cutShort == true
                status = says(hits.size)
            }
        }
    }

    /**
     * Shows [hit]: moves the camera there at the zoom its kind calls for (never zooming out of a closer
     * view), drops the marker and closes the list. Any thread.
     */
    fun select(hit: PackHit): Map<String, Any?> {
        val app = DystopoApp.instance
        val e = hit.hit.entry
        val zoom = maxOf(e.kind.zoom, app.map.map?.let { m -> app.map.onMain { m.cameraPosition.zoom } } ?: 0.0).coerceAtMost(16.0)
        val camera = app.map.setCamera(e.lat, e.lon, zoom, null, null)
        val held = runCatching { aroundHeld(e.lat, e.lon) }.onFailure { android.util.Log.w("dystopo-search", "the around offer's held check", it) }.getOrNull() // T475
        app.map.onMain {
            app.map.map?.style?.let { SearchMarker.show(it, e.lat, e.lon, e.name) } // T41: with its name
            selected = hit
            around = held
            open = false
        }
        return linkedMapOf("selected" to hit.json(), "camera" to camera)
    }

    /**
     * T414: moves the camera back to the chosen result (the far row's [SHOW]) at the zoom [select] used, never zooming out of a
     * closer view. Any thread; null when nothing is chosen.
     */
    fun showSelected(): Map<String, Any?>? {
        val app = DystopoApp.instance
        val e = app.map.onMain { selected }?.hit?.entry ?: return null
        val zoom = maxOf(e.kind.zoom, app.map.map?.let { m -> app.map.onMain { m.cameraPosition.zoom } } ?: 0.0).coerceAtMost(16.0)
        val camera = app.map.setCamera(e.lat, e.lon, zoom, null, null)
        app.map.onMain { refresh() }
        return camera
    }

    /** Clears the text, the results and the marker. Main thread. */
    fun clear() {
        query = ""
        box.forget()
        hits = emptyList()
        answered = null
        open = false
        selected = null
        around = null // T475
        DystopoApp.instance.map.map?.style?.let { SearchMarker.clear(it) }
    }
}

/**
 * T414: whether a chosen search result at [lat], [lon] is in or near the view [box]: inside the box grown by half its width and
 * height on each side (a point just off the screen's edge still counts). A box across the 180th meridian (west east of east) is
 * read across it. With no box yet, near. Pure, tested.
 */
internal fun pointNear(box: io.github.jasondorjeshort.dystopo.packs.PackBounds?, lat: Double, lon: Double): Boolean {
    if (box == null) return true
    val h = (box.maxLat - box.minLat).coerceAtLeast(0.0)
    if (lat < box.minLat - h / 2 || lat > box.maxLat + h / 2) return false
    val w = (box.maxLon - box.minLon) + if (box.maxLon < box.minLon) 360.0 else 0.0
    if (w * 2 >= 360.0) return true
    val east = ((lon - box.minLon) % 360.0 + 360.0) % 360.0 // degrees east of the box's west edge
    return east <= w + w / 2 || east >= 360.0 - w / 2
}

/**
 * T475: [SearchUi.offer] from its inputs: a result [chosen], the result list [open], the result [near] the view, its circle
 * [held] (null: not known, so offered). Pure, tested.
 */
internal fun offerOf(chosen: Boolean, open: Boolean, near: Boolean, held: Boolean?): SearchUi.Offer? = when {
    !chosen || open -> null
    !near -> SearchUi.Offer.FAR
    held == true -> SearchUi.Offer.HELD
    else -> SearchUi.Offer.AROUND
}

/**
 * T414 (ADR 0031: listed for the owner): the offer under a chosen result near the view, naming it: "Download around Paradise".
 * It opens the area picker's circle around the result, as "Download around here" did. Pure, tested.
 */
internal fun aroundLine(name: String): String = "Download around $name"

/**
 * T475 (ADR 0031: listed for the owner): the muted line in the offer's place when the phone already holds every cell the circle
 * would fetch at the detail it would fetch ([SearchUi.Offer.HELD]); the words of T343's map button in the same case.
 */
internal const val AROUND_HELD = "Already on this phone"

/**
 * T475: what the phone holds of the circle [aroundLine]'s offer opens around [lat], [lon]: the circle and detail
 * `AreaPicker.startAround` uses (the default radius for the units, z8 to z15, that circle's opening detail), asked of
 * [io.github.jasondorjeshort.dystopo.packs.HeldAround] against [holdings] (the offline maps and finished areas, T343's).
 * Any thread but the UI one (the holdings read the maps' headers).
 */
internal fun aroundHeld(
    lat: Double, lon: Double,
    holdings: List<io.github.jasondorjeshort.dystopo.packs.HeldHere.Holding> = io.github.jasondorjeshort.dystopo.app.areas.Areas.holdings(),
): io.github.jasondorjeshort.dystopo.packs.HeldAround.Result {
    val picker = io.github.jasondorjeshort.dystopo.app.areas.AreaPicker
    val r = io.github.jasondorjeshort.dystopo.app.areas.defaultRadius(AppSettings.units)
        .coerceIn(io.github.jasondorjeshort.dystopo.areas.AreaOfInterest.MIN_BUFFER_M, picker.MAX_RADIUS_M)
    val circle = io.github.jasondorjeshort.dystopo.areas.AreaOfInterest.around(io.github.jasondorjeshort.dystopo.areas.AreaPoint(lat, lon), r, picker.MIN_ZOOM, picker.FULL_MAX_ZOOM)
    return io.github.jasondorjeshort.dystopo.packs.HeldAround.held(circle, io.github.jasondorjeshort.dystopo.app.areas.circleDetail(r), holdings)
}

/**
 * T414 (ADR 0031): the row under the search box while the chosen result is far from the view, so its marker is off the screen:
 * the result's name over "7912 km away" (from the view's centre), with [SHOW] and [CLEAR] beside them. Pure, tested.
 */
internal fun awayLine(distanceM: Double, units: io.github.jasondorjeshort.dystopo.render.ContourUnits): String =
    "${UnitFormat.distance(distanceM, units)} away"

/** T414: the chosen result's distance from the centre of [box], or null without a box. Pure. */
internal fun distanceFromView(box: io.github.jasondorjeshort.dystopo.packs.PackBounds?, lat: Double, lon: Double): Double? =
    box?.let { b -> io.github.jasondorjeshort.dystopo.geo.Geodesic.distanceM((b.minLat + b.maxLat) / 2, (b.minLon + b.maxLon) / 2, lat, lon) }

/** T414: the far row's actions: move the map back to the result, and clear it (as the search box's × does). */
internal const val SHOW = "Show"
internal const val CLEAR = "Clear"

/** T149: the box's line when the heap guard refused every index build (asked again after a while). */
internal const val SEARCH_NO_MEMORY = "Not enough memory to index places now; try again in a minute"

/**
 * T255 (ADR 0031: listed for the owner): the box's line over a view that only map tiles cover ([MapCoverage.TILES_ONLY]).
 * T377: a downloaded area kept as tiles is searchable now, so the line names it: the tiles here were viewed earlier, cut
 * from a wider zoom, or are terrain only.
 */
const val SEARCH_TILES_ONLY = "Search needs an offline map or a downloaded area here; this view has map tiles only"

/**
 * T377 (ADR 0031: listed for the owner): the box's line while the area kept as tiles in view gets its first index, with
 * the share of its tiles read ("Indexing places in Paradise 40%"). Pure, tested.
 */
internal fun areaIndexingLine(name: String, done: Int, total: Int): String =
    "Indexing places in $name" + if (total > 0) " ${done * 100 / total}%" else "..."

/**
 * T405 (ADR 0031: listed for the owner): the box's line when the area in view is too large for the phone's memory to index
 * at every zoom and was indexed at the shallower ones ([PlaceSearch.State.fewerZooms]): towns, peaks and other larger places
 * are found, smaller ones not. Pure, tested.
 */
internal fun areaFewerZoomsLine(name: String): String = "Larger places only in $name: too big to index them all"

/** T580 (ADR 0031: listed for the owner): the box's line when the time was up before every index that may hold the name was read. */
internal const val SEARCH_CUT_SHORT = "More places may match farther away"

/** T620 (ADR 0031: listed for the owner): the box's line, for a moment, while the downloaded area in view is looked at ([MapCoverage.LOOKING]). */
const val SEARCH_LOOKING = "Checking the downloaded area here..."

/** The box's line where nothing on the phone covers the view ([MapCoverage.NO_MAP]). */
const val SEARCH_NO_MAP = "No map data here to search"

/** The result list's line where an offline map covers the view and nothing matches. */
const val SEARCH_NO_MATCH = "No places match"

/**
 * T255: the link under a "needs an offline map here" line (the search box's and the route card's): opens Offline maps, as
 * the online chip's card link does ([io.github.jasondorjeshort.dystopo.app.online.OnlineUi.Link.OFFLINE_MAPS]).
 */
@Composable
internal fun OfflineMapsLink(onOpen: () -> Unit = {}) {
    BasicText(
        io.github.jasondorjeshort.dystopo.app.online.OnlineUi.Link.OFFLINE_MAPS.text,
        Modifier.background(Paper, RoundedCornerShape(8.dp)).clickable {
            onOpen()
            io.github.jasondorjeshort.dystopo.app.packs.PacksUi.visible = true
        }.padding(8.dp, 5.dp),
        style = TextStyle(color = Color(0xFF2C7BB6), fontSize = 13.sp, fontWeight = FontWeight.Bold),
    )
}

/** T255: what search and routes need, beside the search box's "needs an offline map here" line; gathered by `HelpRegistry`. */
internal val SEARCH_COVERAGE_HELP: List<io.github.jasondorjeshort.dystopo.app.help.HelpText> = listOf(
    io.github.jasondorjeshort.dystopo.app.help.HelpText("search.offlineMap", "What search and routes need", "The map: the search box", needs = "a view with map tiles only") {
        // T574: an area is searched (T377, T580) and routed on (T432, T578a) as a map is; Less has no z14; "Main roads only" is for
        // drives over the major roads (T449); the map viewed earlier is searched (T439), never routed on.
        "Search and routes work in offline maps and in the areas you downloaded. An area at Less detail has fewer places and " +
            "lacks some paths; at Main roads only it serves long drives alone. Where you only viewed the map, search may find " +
            "some places, but routes do not work. Tap Download this area on the map."
    },
)

/**
 * The search box over the map (top left): type a place name, pick a result, and the camera moves
 * there with a temporary marker. Drawn by one line in MainActivity's map screen. While the active
 * pack's index is still being built the box says so, with progress.
 */
@Composable
fun SearchOverlay() {
    val ui = SearchUi
    val focus = LocalFocusManager.current
    LaunchedEffect(Unit) {
        // Follows the indexes of the packs on the map; T149: starts them only while the box is open or holds text.
        while (true) {
            ui.refresh()
            io.github.jasondorjeshort.dystopo.app.Foreground.delay(if (PlaceSearch.busy) 500 else 2000) // T150: paused in the background
        }
    }
    LaunchedEffect(ui.focused) { ui.refresh() } // T149: opening the box starts the indexes at once
    LaunchedEffect(ui.query) { ui.refresh() }

    val density = androidx.compose.ui.platform.LocalDensity.current
    io.github.jasondorjeshort.dystopo.app.MapChrome { Box(Modifier.fillMaxSize()) { // T91: capped font scale
        Column(
            // T91: ends before the Settings chip; its bottom edge places the online indicator below it.
            Modifier.align(Alignment.TopStart).statusBarsPadding().padding(8.dp).width(io.github.jasondorjeshort.dystopo.app.TopChips.searchWidth())
                .control("search") // T238
                .onGloballyPositioned { c ->
                    // Without the open result list, which covers the indicator on purpose.
                    if (!ui.open || ui.hits.isEmpty()) io.github.jasondorjeshort.dystopo.app.TopChips.edge(c, density).let { if (it != io.github.jasondorjeshort.dystopo.app.TopChips.searchBottom) io.github.jasondorjeshort.dystopo.app.TopChips.searchBottom = it }
                },
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(
                Modifier.fillMaxWidth().background(Paper, RoundedCornerShape(18.dp)).border(1.dp, Line, RoundedCornerShape(18.dp))
                    .padding(horizontal = 14.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.weight(1f)) {
                    if (ui.query.isEmpty()) BasicText("Search places", style = TextStyle(color = Muted, fontSize = 15.sp))
                    BasicTextField(
                        ui.query,
                        { ui.query = it; ui.open = true },
                        singleLine = true,
                        textStyle = TextStyle(color = Ink, fontSize = 15.sp),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = {
                            thread(name = "dystopo-search-select") { // T580: what was typed last may not be answered yet
                                PlaceSearch.settle(PlaceSearch.QUERY_MS)
                                DystopoApp.instance.map.onMain { ui.hits.firstOrNull().takeIf { ui.answered == ui.query.trim() } }?.let { ui.select(it) }
                            }
                            focus.clearFocus()
                        }),
                        modifier = Modifier.fillMaxWidth().onFocusChanged { ui.focused = it.isFocused },
                    )
                }
                if (ui.query.isNotEmpty() || ui.selected != null) {
                    BasicText(
                        "×",
                        style = TextStyle(color = Muted, fontSize = 15.sp),
                        modifier = Modifier.clickable { ui.clear(); focus.clearFocus() }.padding(start = 10.dp),
                    )
                }
            }
            // T142 (ADR 0041 §5): a chosen result offers its surroundings offline, named after it. T414: only while it is in or
            // near the view, its name on the offer; far from it, a row says where it is, with Show and Clear. T475: where the phone
            // already holds the circle the offer would open, a muted line in its place ([SearchUi.offer] decides).
            val offer = ui.offer
            // T479: while a route card shows the column folds to the box (and its results): the offer, the status line and the
            // Offline maps link come back when the card closes (`GET /route` `ui.layout.card.columnFolded`).
            val folded = io.github.jasondorjeshort.dystopo.app.routing.RouteCardUi.columnFolded
            ui.selected?.takeIf { !ui.open && !folded }?.hit?.entry?.let { e ->
                if (offer == SearchUi.Offer.HELD) BasicText(
                    AROUND_HELD,
                    Modifier.background(Paper, RoundedCornerShape(8.dp)).padding(8.dp, 5.dp),
                    style = TextStyle(color = Muted, fontSize = 13.sp),
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                ) else if (offer == SearchUi.Offer.AROUND) BasicText(
                    aroundLine(e.name),
                    Modifier.background(Paper, RoundedCornerShape(8.dp)).clickable { io.github.jasondorjeshort.dystopo.app.areas.AreaPicker.startAround(e.lat, e.lon, e.name) }
                        .padding(8.dp, 5.dp),
                    style = TextStyle(color = Link, fontSize = 13.sp, fontWeight = FontWeight.Bold),
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                ) else {
                    val far = distanceFromView(ui.viewBox, e.lat, e.lon)
                    Row(
                        Modifier.background(Paper, RoundedCornerShape(8.dp)).border(1.dp, Line, RoundedCornerShape(8.dp)).padding(start = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f, fill = false).padding(vertical = 4.dp)) {
                            BasicText(e.name, style = TextStyle(color = Ink, fontSize = 13.sp, fontWeight = FontWeight.SemiBold), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            far?.let { BasicText(awayLine(it, AppSettings.units), style = TextStyle(color = Muted, fontSize = 12.sp), maxLines = 1) }
                        }
                        BasicText(
                            SHOW, Modifier.clickable { focus.clearFocus(); thread(name = "dystopo-search-show") { ui.showSelected() } }.padding(10.dp, 5.dp),
                            style = TextStyle(color = Link, fontSize = 13.sp, fontWeight = FontWeight.Bold),
                        )
                        BasicText(
                            CLEAR, Modifier.clickable { ui.clear(); focus.clearFocus() }.padding(end = 10.dp, top = 5.dp, bottom = 5.dp),
                            style = TextStyle(color = Link, fontSize = 13.sp, fontWeight = FontWeight.Bold),
                        )
                    }
                }
            }
            ui.status?.takeIf { !folded }?.let { BasicText(it, Modifier.background(Paper, RoundedCornerShape(8.dp)).padding(8.dp, 4.dp), style = TextStyle(color = Accent, fontSize = 12.sp)) }
            // T255: over a view with map tiles only, the way to an offline map, and what search and routes need.
            if (!folded && ui.coverage == MapCoverage.TILES_ONLY && ui.status == SEARCH_TILES_ONLY) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OfflineMapsLink { focus.clearFocus(); ui.open = false }
                    io.github.jasondorjeshort.dystopo.app.help.HelpIcon("search.offlineMap")
                }
            }
            if (ui.open && ui.query.isNotBlank()) {
                Column(Modifier.fillMaxWidth().background(Paper, RoundedCornerShape(10.dp)).border(1.dp, Line, RoundedCornerShape(10.dp))) {
                    if (ui.hits.isEmpty() && ui.status == null && ui.answered == ui.query.trim()) {
                        BasicText(SEARCH_NO_MATCH, Modifier.padding(12.dp), style = TextStyle(color = Muted, fontSize = 14.sp))
                    }
                    LazyColumn(Modifier.heightIn(max = 340.dp)) {
                        itemsIndexed(ui.hits) { i, h ->
                            ResultRow(h, first = i == 0) {
                                focus.clearFocus()
                                thread(name = "dystopo-search-select") { ui.select(h) }
                            }
                        }
                    }
                }
            }
        }
    } }
}

@Composable
private fun ResultRow(p: PackHit, first: Boolean, onClick: () -> Unit) {
    val h = p.hit
    val e = h.entry
    Column(
        Modifier.fillMaxWidth().clickable(onClick = onClick).let { if (first) it else it.border(0.5.dp, Line) }.padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        BasicText(e.name, style = TextStyle(color = Ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold), maxLines = 1, overflow = TextOverflow.Ellipsis)
        val parts = listOfNotNull(
            e.kind.label.replaceFirstChar { it.uppercase() },
            e.alt,
            e.ele?.let { UnitFormat.elevation(it.toDouble(), AppSettings.units) },
            h.distanceKm?.let { UnitFormat.distance(it * 1000, AppSettings.units) },
            // T41: which pack, when there are several; T439: the map viewed earlier's hits read "map viewed earlier" (an empty index is none)
            p.pack.takeIf { PlaceSearch.states.count { it.entries != 0 } > 1 },
        )
        BasicText(parts.joinToString("  ·  "), style = TextStyle(color = Muted, fontSize = 12.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
