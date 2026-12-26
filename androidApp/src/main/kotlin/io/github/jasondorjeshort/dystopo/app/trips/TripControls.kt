package io.github.jasondorjeshort.dystopo.app.trips

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.jasondorjeshort.dystopo.app.AppSettings
import io.github.jasondorjeshort.dystopo.app.DystopoApp
import io.github.jasondorjeshort.dystopo.app.about.AttributionInsets
import io.github.jasondorjeshort.dystopo.app.control
import io.github.jasondorjeshort.dystopo.app.routing.CappedCard
import io.github.jasondorjeshort.dystopo.app.routing.CardBands
import io.github.jasondorjeshort.dystopo.app.routing.CardLayout
import io.github.jasondorjeshort.dystopo.app.routing.ROUTE_DETAILS
import io.github.jasondorjeshort.dystopo.gpx.ProfileSample
import io.github.jasondorjeshort.dystopo.model.RouteSummary
import io.github.jasondorjeshort.dystopo.model.WaypointAt
import io.github.jasondorjeshort.dystopo.render.UnitFormat
import io.github.jasondorjeshort.dystopo.routing.RouteChip
import io.github.jasondorjeshort.dystopo.routing.TravelMode
import io.github.jasondorjeshort.dystopo.routing.TripKind
import io.github.jasondorjeshort.dystopo.routing.TripKinds
import io.github.jasondorjeshort.dystopo.sync.RouteListItem

private val Ink = Color(0xFF2B2420)
private val Paper = Color(0xF2FFFCF5)
private val Link = Color(0xFF2C7BB6)

/** T422: the card's header actions (Zoom to route, Done), darker than [Link] for 4.5 to 1 on its paper. */
private val HeaderLink = Color(0xFF1B5E91)
private val Violet = Color(0xFF7B3294)
private val Flag = Color(0xFFC79A00)

/**
 * Trips UI (T60), drawn over the map by one line in MainActivity: a "Routes" chip (third row of the
 * top-right chips; T262: it opens the Tracks and routes screen on its Routes filter, which replaced the Routes list),
 * and, while a route is open, the trip card at the bottom: totals, the elevation profile with waypoint
 * markers, and the editor's tools (drag the numbered via points on the map; Via adds a via point where
 * you tap, Waypoint adds a waypoint; Hike/Bike reroutes; the via chips remove one). T67: "Share link"
 * asks the sync server for a read-only link to the trip and copies it. T108: the card shows the directions saved with
 * the trip ("Show N directions", the default detail level) or says they were not saved; Crow joins the modes with its
 * one line; a mode this build does not know is named as it is, not as hike, and the trip is not edited. T187: under the
 * directions, the water along the trip (the route card's [io.github.jasondorjeshort.dystopo.app.routing.WaterAlongLine]). T538: the card is
 * capped under the top row, its header row (the name, Zoom to route, Done) in view and its other lines scrolling.
 */
@Composable
fun TripControls() {
    val app = DystopoApp.instance
    val mapView = app.map.mapView
    DisposableEffect(mapView) {
        mapView?.let { Trips.overlay.bind(it) }
        onDispose { Trips.overlay.unbind() }
    }
    // The list and the open route follow the store (syncs, other screens) while either is shown.
    val watching = Trips.listOpen || Trips.editing != null
    LaunchedEffect(watching) {
        while (watching) {
            Trips.background { Trips.refresh() }
            io.github.jasondorjeshort.dystopo.app.Foreground.delay(3000) // T150: paused in the background
        }
    }
    Box(Modifier.fillMaxSize()) {
        if (Trips.listOpen) return@Box // T219: the Routes list is its own sheet; T262: the Tracks and routes screen (tracks/TracksScreen.kt)
        if (Trips.editing == null) {
            io.github.jasondorjeshort.dystopo.app.MapChrome { // T91: capped font scale
                Box(Modifier.fillMaxSize()) {
                    Chip("Routes", Modifier.align(Alignment.TopEnd).padding(end = 8.dp).control("routesChip").then(io.github.jasondorjeshort.dystopo.app.TopChips.routesChipEdges())) { // T238; T65, T239: under the track controls, where the layout rule puts it
                        Trips.listOpen = true
                        Trips.background { Trips.refresh() }
                    }
                }
            }
        } else if (!io.github.jasondorjeshort.dystopo.app.areas.Areas.screenOpen) {
            // T136: the Offline areas sheet stands in for the card while open, as the Routes list does (the editor stays open behind it).
            BackHandler { Trips.close() }
            TripCard()
        }
    }
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun TripCard() {
    val p = Trips.editing ?: return
    val s = Trips.summary ?: return
    val u = AppSettings.units
    val b = AttributionInsets.bottom // T106: the update offer waits while this card is open (UpdateOverlay)
    val density = LocalDensity.current
    // T106 (a T93 follow-up): the card reports its top edge, so the recentre button rides above it instead of hiding.
    DisposableEffect(Unit) { onDispose { io.github.jasondorjeshort.dystopo.app.MapInsets.tripCardTop = 0.dp } }
    val scroll = androidx.compose.runtime.key(p.id) { rememberScrollState() } // another trip starts at its top
    BoxWithConstraints(Modifier.fillMaxSize()) {
        // T538: the card stays under the top row at any font scale ([tripCardCap]); its header row stays in view and the rest
        // scrolls, as the route card's does ([CappedCard]). At font scale 2.0 it stood as tall as its lines, its header under
        // the search box and its last action past its edge.
        val bottomGap = if (b > 0.dp) b + 6.dp else with(density) { WindowInsets.navigationBars.getBottom(this).toDp() } + 28.dp
        val chips = io.github.jasondorjeshort.dystopo.app.TopChips
        val statusBar = with(density) { WindowInsets.statusBars.getTop(this).toDp() }
        val topRow = maxOf(chips.searchBottom, statusBar, with(density) { io.github.jasondorjeshort.dystopo.app.MapLayout.topRowBottomPx().toDp() })
        // The track bar by its row: what hangs under it (the open Tracks list) takes the room the card leaves, not the reverse.
        val trackRow = if (chips.trackColumnBottom > 0.dp) minOf(chips.trackColumnBottom, chips.trackColumnTop + with(density) { io.github.jasondorjeshort.dystopo.app.tracking.TrackRow.rowHeightPx.toDp() }) else 0.dp
        val panels = io.github.jasondorjeshort.dystopo.app.routing.BottomPanels
        // The scale bar's line and the position button over the card, as over the route card (the row's height has the gap in it).
        val mapRow = maxOf(panels.topLeftBottom(density), statusBar) + panels.mapRowDp(density) - TOP_GAP_DP.dp
        val chipsBottom = maxOf(topRow, maxOf(trackRow, chips.routesChipBottom, with(density) { chips.onlineBottomPx.toDp() }))
        val least = with(density) { TripCardUi.layout.headerPx.toDp() + 36.sp.toDp() } + CARD_SPACING * 2 + CARD_PAD * 2
        val cap = tripCardCap(maxHeight.value, bottomGap.value, statusBar.value, topRow.value, chipsBottom.value, mapRow.value, least.value).dp
        SideEffect { TripCardUi.topRowBottomDp = topRow.value; TripCardUi.chipsBottomDp = chipsBottom.value }
        CappedCard(
            cap = (cap - CARD_PAD * 2 + CARD_SPACING).coerceAtLeast(0.dp), layout = TripCardUi.layout, scroll = scroll, description = ROUTE_DETAILS,
            paper = Paper.copy(alpha = 1f), spacing = CARD_SPACING,
            modifier = Modifier.align(Alignment.BottomCenter).padding(start = 8.dp, end = 8.dp, bottom = bottomGap)
                .widthIn(max = 440.dp)
                .control("tripCard") // T238
                .onGloballyPositioned { c ->
                    io.github.jasondorjeshort.dystopo.app.MapInsets.let { i -> i.topFromWindowBottom(c, density).let { if (it != i.tripCardTop) i.tripCardTop = it } }
                    TripCardUi.topDp = with(density) { c.positionInRoot().y.toDp().value }
                }
                // The card has no actions under its scrolling lines: the gap CappedCard leaves over them is part of the padding.
                .background(Paper, RoundedCornerShape(10.dp)).padding(start = 12.dp, end = 12.dp, top = CARD_PAD, bottom = CARD_PAD - CARD_SPACING),
            header = {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    BasicText(p.name.ifBlank { "Route" }, style = TextStyle(color = Violet, fontSize = 15.sp, fontWeight = FontWeight.Bold), maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    // T422: the whole trip again; it and Done in a darker blue that reads at 4.5 to 1 on the card.
                    Action(io.github.jasondorjeshort.dystopo.app.tracks.ZOOM_TO_ROUTE, HeaderLink) { Trips.zoom() }
                    Spacer(Modifier.width(14.dp))
                    Action("Done", HeaderLink) { Trips.close() }
                }
            },
            body = {
                BasicText(
                    // T219: the figures of the route card and the list (T217's formatter); T108: an unknown mode by its own name.
                    // T278: a kept Walk reads "walk" (the chip's word for the kept kind).
                    io.github.jasondorjeshort.dystopo.app.routing.PaceSettings.figures(s.distanceM, s.ascentM, s.descentM, s.timeS, TravelMode.of(s.mode)) + " " + tripModeWord(s.mode, p.tripKind).lowercase(),
                    style = TextStyle(color = Ink, fontSize = 15.sp, fontWeight = FontWeight.Bold),
                )
                val known = TravelMode.known(s.mode)
                if (!known) BasicText(TravelMode.unknownModeMessage(s.mode).replaceFirstChar { it.uppercase() } + ".", style = TextStyle(color = Ink, fontSize = 12.sp)) // T108
                if (s.mode == "crow") {
                    // T108: the line's bearing (each leg's, for a trip with via points) and what a crow route is.
                    BasicText(crowBearings(s), style = TextStyle(color = Ink, fontSize = 12.sp))
                    BasicText(TravelMode.CROW_NOTICE, style = TextStyle(color = Ink, fontSize = 11.sp))
                } else if (s.straightM > 0) BasicText(UnitFormat.distance(s.straightM, u) + (if (s.mode == "drive") " off road (dashed)" else " off trail (dashed)"), style = TextStyle(color = Ink, fontSize = 12.sp))
                if (s.mode == "drive") BasicText(io.github.jasondorjeshort.dystopo.routing.Router.DRIVE_NOTICE, style = TextStyle(color = Ink, fontSize = 11.sp)) // T73
                // T106 (a T89 follow-up): a drive planned before road speeds says its time is the flat estimate, and offers Re-plan.
                if (untimedDriveLegs(p.path) > 0) {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                        BasicText(driveTimeEstimated(u), style = TextStyle(color = Ink, fontSize = 12.sp), modifier = Modifier.weight(1f))
                        Action("Re-plan") { Trips.background { Trips.replan(p.id) } }
                    }
                }
                Profile(s.profile, s.waypoints, Modifier.fillMaxWidth().height(84.dp))
                if (s.waypoints.isNotEmpty()) {
                    BasicText(
                        s.waypoints.sortedBy { it.alongM }.joinToString("  ") { "⚑ ${it.name} " + UnitFormat.distance(it.alongM, u) },
                        style = TextStyle(color = Ink, fontSize = 11.sp), maxLines = 2, overflow = TextOverflow.Ellipsis,
                    )
                }
                TripDirections(p)
                // T187: the water along the trip, in order with the distance along it and the gap to the next (a list under the line).
                // T278: by the kept kind: none on a kept Walk or Drive; a Bike keeps it whatever its kind (its override).
                val mode = TravelMode.of(s.mode)
                if (TripKinds.hasDetails(mode, TripKinds.kept(mode, p.tripKind))) {
                    io.github.jasondorjeshort.dystopo.app.routing.WaterAlongLine(p.path.points, io.github.jasondorjeshort.dystopo.app.routing.WaterUi.tripOpen) {
                        io.github.jasondorjeshort.dystopo.app.routing.WaterUi.tripOpen = !io.github.jasondorjeshort.dystopo.app.routing.WaterUi.tripOpen
                    }
                }
                TripCorridorLine(p) // T130: the corridor kept offline around the trip
                Trips.message?.let { BasicText(it, style = TextStyle(color = Ink, fontSize = 12.sp)) }
                // T95: the Offline button's offer: the size first, then Download and Cancel, or Close when it does not fit.
                Trips.offline?.takeIf { it.tripId == p.id }?.let { o ->
                    BasicText(o.text, style = TextStyle(color = Ink, fontSize = 12.sp, fontWeight = FontWeight.Bold))
                    Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (o.canDownload) Action("Download") { Trips.background { Trips.confirmOffline(p.id) } }
                        Action(if (o.canDownload) "Cancel" else "Close") { Trips.cancelOffline() }
                    }
                }
                // T106: the tools and the actions wrap (at font scale 2.0 they were squeezed into columns of letters).
                FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    for ((t, label) in listOf("none" to "Drag", "via" to "+Via", "waypoint" to "+Waypoint")) {
                        if (known || t != "via") Toggle(label, Trips.tool == t) { Trips.tool = t } // T108: no via edits in an unknown mode
                    }
                    // T108: crow too. T278: the route card's five chips; Walk and Hike set the kept kind on the same path ([Trips.tapChip]).
                    val lit = TripKinds.chipOf(TravelMode.of(s.mode), p.tripKind)
                    for (c in RouteChip.entries) Toggle(c.label, lit == c) { if (lit != c) Trips.background { Trips.tapChip(p.id, c) } }
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    if (p.path.via.size > 2) {
                        BasicText("Remove via:", style = TextStyle(color = Ink, fontSize = 12.sp))
                        for (i in 1 until p.path.via.size - 1) Action("${i + 1}") { Trips.background { Trips.removeVia(p.id, i) } }
                    }
                    Action("Go") { Thread { io.github.jasondorjeshort.dystopo.app.nav.NavSession.startTrip(p.id) }.start() } // T65: navigate this route
                    Action("Export GPX") { io.github.jasondorjeshort.dystopo.app.SaveFile.route(p) } // T219: the system's save dialog
                    Action("Share link") { Trips.background { Trips.shareLink(p.id) } } // T67: a read-only link from the sync server
                    Action("Delete", Color(0xFFD73027)) { Trips.background { Trips.delete(p.id) } }
                }
            },
            footer = {},
        )
    }
}

/** T538: the trip card's padding above and below, and the gap between its lines. */
private val CARD_PAD = 10.dp
private val CARD_SPACING = 5.dp

/**
 * T538: the trip card's greatest height, dp ([windowHeight] and the tops from the window's top; [bottomGap], the credit line
 * and the gap under the card). Its top stays under the first of these that leaves it its [least] (its header row and two
 * lines): the scale bar's line under the chips ([mapRowBottom], as the route card keeps it), the chips below the top row
 * ([chipsBottom]), the top row alone ([topRowBottom]: the search box and the settings row), what is covered hiding as the
 * layout rule has it. Where not even that is room enough, its least, up to the [statusBar] at most. The route card's
 * arithmetic ([CardBands]). Pure, `TripCardCapTest`.
 */
internal fun tripCardCap(windowHeight: Float, bottomGap: Float, statusBar: Float, topRowBottom: Float, chipsBottom: Float, mapRowBottom: Float, least: Float): Float {
    val band = (windowHeight - bottomGap - topRowBottom - TOP_GAP_DP).coerceAtLeast(0f)
    val chips = (chipsBottom - topRowBottom).coerceAtLeast(0f)
    val (withRow, kept) = CardBands.planningCap(band, maxOf(chips, mapRowBottom - topRowBottom), least)
    val cap = if (kept) withRow else CardBands.planningCap(band, chips, least).first
    return CardBands.atLeast(cap, least, (windowHeight - bottomGap - statusBar).coerceAtLeast(0f))
}

/** T538: the gap between the top row (or the chips under it) and the trip card. */
private const val TOP_GAP_DP = 8f

/** T538: the trip card as last laid out, for `GET /routes` `card`. */
internal object TripCardUi {
    val layout = CardLayout()
    @Volatile var topDp = 0f
    @Volatile var topRowBottomDp = 0f
    @Volatile var chipsBottomDp = 0f

    fun json(): Map<String, Any?> = layout.json() + linkedMapOf(
        "topDp" to topDp, "topRowBottomDp" to topRowBottomDp, "chipsBottomDp" to chipsBottomDp,
        "clearOfTopRow" to (!layout.shown || topDp >= topRowBottomDp - 0.5f),
    )
}

/**
 * T278: a kept trip's mode as its chip names it ("Walk", "Hike", "Bike", "Drive", "Line"; the kept kind on foot, a trip
 * without one as by its mode); a mode this build does not know by its own name. Pure, tested.
 */
internal fun tripModeWord(mode: String?, kind: TripKind?): String =
    TripKinds.chipOf(TravelMode.of(mode), kind)?.label ?: TravelMode.labelOf(mode).replaceFirstChar { it.uppercase() }

/** T219: the Routes list with nothing in it (no HTTP route; the card's verb is T217's "Save"). */
internal const val ROUTES_EMPTY = "No saved routes yet. Long-press the map to set a start and an end, then tap Save."

/**
 * T219: a route row's third line, only what is not zero: the via points between its ends (the store counts the two ends
 * as via points too), its waypoints, the distance off trail. Null when there is nothing to say. Pure, tested.
 */
internal fun routeRowCounts(viaPoints: Int, waypoints: Int, offTrail: String?): String? {
    val between = (viaPoints - 2).coerceAtLeast(0)
    return listOfNotNull(
        between.takeIf { it > 0 }?.let { if (it == 1) "1 via point" else "$it via points" },
        waypoints.takeIf { it > 0 }?.let { if (it == 1) "1 waypoint" else "$it waypoints" },
        offTrail?.let { "$it off trail" },
    ).joinToString(" · ").ifEmpty { null }
}

/**
 * T130: the trip's corridor kept offline ([io.github.jasondorjeshort.dystopo.app.areas.TripCorridors]): one line saying
 * whether it is kept, with its width and size or progress, or why not, and its action (Stop keeping, Keep offline,
 * Retry, Offline areas). It replaces T75's Offline button: a trip is kept without being asked (T95's size-first offer
 * stays behind `POST /routes/{id}/offline`). Redrawn every 1.5 s for a running download's progress.
 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun TripCorridorLine(p: io.github.jasondorjeshort.dystopo.model.RoutePlan) {
    var tick by androidx.compose.runtime.remember { androidx.compose.runtime.mutableIntStateOf(0) }
    LaunchedEffect(p.id) { while (true) { io.github.jasondorjeshort.dystopo.app.Foreground.delay(1500); tick++ } } // T150: paused in the background
    tick.let { } // read, so the line follows the download
    val c = io.github.jasondorjeshort.dystopo.app.areas.TripCorridors
    val st = c.status(p)
    // The text over its own row (the budget message runs to three lines), the actions after it, wrapping.
    BasicText(
        st.text,
        style = TextStyle(color = if (st.state == "kept" || st.state == "downloading") Color(0xFF00796B) else Ink, fontSize = 12.sp, fontWeight = if (st.state == "kept") FontWeight.Bold else FontWeight.Normal),
    )
    FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        for (a in st.actions) when (a) {
            "stop" -> Action(CORRIDOR_STOP) { Trips.background { c.keep(p.id, false) } }
            "keep" -> Action(CORRIDOR_KEEP) { Trips.background { c.keep(p.id, true) } }
            "retry" -> Action(CORRIDOR_RETRY) { Trips.background { c.keep(p.id, true); io.github.jasondorjeshort.dystopo.app.areas.Areas.list.firstOrNull { p.id in io.github.jasondorjeshort.dystopo.app.areas.Areas.tripsFor(it) }?.let { r -> io.github.jasondorjeshort.dystopo.app.areas.AreaDownload.start(r.area, r.name, r.tripId) } } }
            "areas" -> Action(CORRIDOR_AREAS) { io.github.jasondorjeshort.dystopo.app.areas.Areas.screenOpen = true }
        }
    }
}

/** T130: the corridor line's actions. */
internal const val CORRIDOR_STOP = "Remove offline map"
internal const val CORRIDOR_KEEP = "Download for offline"
internal const val CORRIDOR_RETRY = "Retry"
internal const val CORRIDOR_AREAS = "Offline maps"

/**
 * T108: the directions saved with the trip: "Show N directions" opening their list (the default detail level, each with
 * the distance it then runs), or the line that they were not saved (a trip from before T108 or the browser, with no
 * graph here to make them).
 */
@Composable
private fun TripDirections(p: io.github.jasondorjeshort.dystopo.model.RoutePlan) {
    val saved = p.savedDirections
    if (saved == null) {
        BasicText(if (Trips.directionsWorking == p.id) DIRECTIONS_WORKING else DIRECTIONS_NOT_SAVED, style = TextStyle(color = Ink, fontSize = 12.sp))
        return
    }
    val list = io.github.jasondorjeshort.dystopo.routing.Directions.shown(saved)
    if (list.isEmpty()) return
    val open = Trips.directionsOpen
    Action(if (open) "Hide directions" else showDirectionsLabel(list.size)) { Trips.directionsOpen = !open }
    if (!open) return
    val units = AppSettings.units
    val mode = TravelMode.of(p.path.mode) ?: TravelMode.HIKE
    Column(Modifier.heightIn(max = 160.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        for ((k, ins) in list.withIndex()) {
            val then = if (ins.stretchM > 0) "  " + UnitFormat.distance(ins.stretchM, units) else ""
            BasicText("${k + 1}. ${io.github.jasondorjeshort.dystopo.routing.DirectionsText.of(ins, mode)}$then", style = TextStyle(color = Ink, fontSize = 13.sp))
        }
    }
}

/** T108: a crow trip's bearings: "Bearing 47° (northeast)", or one per leg for a trip with via points. */
internal fun crowBearings(s: RouteSummary): String {
    val b = s.bearings
    fun one(x: io.github.jasondorjeshort.dystopo.model.LegBearing) = "${x.bearingDeg}° (${io.github.jasondorjeshort.dystopo.routing.Directions.compass(x.bearingDeg.toDouble())})"
    return when (b.size) {
        0 -> "Straight line"
        1 -> "Bearing " + one(b[0])
        else -> "Bearings " + b.joinToString(", ") { one(it) }
    }
}

/** An elevation profile with waypoint markers (flags at their distance along the route). */
@Composable
private fun Profile(samples: List<ProfileSample>, marks: List<WaypointAt>, modifier: Modifier, thin: Boolean = false) {
    val eles = samples.mapNotNull { it.eleM }
    if (eles.size < 2) {
        if (!thin) BasicText("No elevation along this route", style = TextStyle(color = Ink, fontSize = 12.sp))
        return
    }
    val lo = eles.min()
    val hi = eles.max()
    val total = samples.last().distanceM.takeIf { it > 0 } ?: 1.0
    Column {
        Canvas(modifier) {
            val span = (hi - lo).takeIf { it > 1.0 } ?: 1.0
            fun x(d: Double) = (d / total * size.width).toFloat()
            fun y(e: Double) = (size.height - (e - lo) / span * (size.height * 0.85) - size.height * 0.05).toFloat()
            val line = Path()
            val area = Path()
            var started = false
            for (smp in samples) {
                val e = smp.eleM ?: continue
                if (!started) { line.moveTo(x(smp.distanceM), y(e)); area.moveTo(x(smp.distanceM), size.height); started = true } else line.lineTo(x(smp.distanceM), y(e))
                area.lineTo(x(smp.distanceM), y(e))
            }
            area.lineTo(x(samples.last().distanceM), size.height)
            area.close()
            drawPath(area, Violet.copy(alpha = 0.16f))
            drawPath(line, Violet, style = Stroke(width = (if (thin) 1.5 else 2.5).dp.toPx()))
            for (m in marks) {
                val mx = x(m.alongM)
                drawLine(Flag, Offset(mx, 0f), Offset(mx, size.height), strokeWidth = 2.dp.toPx())
                m.eleM?.let { drawCircle(Flag, 4.dp.toPx(), Offset(mx, y(it))) }
            }
            drawLine(Ink.copy(alpha = 0.3f), Offset(0f, size.height), Offset(size.width, size.height), strokeWidth = 1.dp.toPx())
        }
        if (!thin) {
            val u = AppSettings.units
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                BasicText(UnitFormat.elevation(lo, u) + " low", style = TextStyle(color = Ink, fontSize = 10.sp))
                BasicText(UnitFormat.elevation(hi, u) + " high  |  " + UnitFormat.distance(total, u), style = TextStyle(color = Ink, fontSize = 10.sp))
            }
        }
    }
}

@Composable
private fun Chip(text: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    BasicText(
        text,
        style = TextStyle(color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold),
        modifier = modifier.background(Violet, RoundedCornerShape(16.dp)).clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 8.dp),
    )
}

@Composable
private fun Toggle(text: String, on: Boolean, onClick: () -> Unit) {
    BasicText(
        text,
        style = TextStyle(color = if (on) Color.White else Ink, fontSize = 13.sp, fontWeight = FontWeight.Bold),
        modifier = Modifier.background(if (on) Ink else Color.Transparent, RoundedCornerShape(12.dp)).clickable(onClick = onClick).padding(horizontal = 9.dp, vertical = 4.dp),
    )
}

@Composable
private fun Action(text: String, color: Color = Link, onClick: () -> Unit) {
    BasicText(
        text,
        style = TextStyle(color = color, fontSize = 13.sp, fontWeight = FontWeight.Bold),
        modifier = Modifier.clickable(onClick = onClick).padding(vertical = 4.dp),
    )
}
