package io.github.jasondorjeshort.dystopo.app.tracking

import io.github.jasondorjeshort.dystopo.app.AppSettings
import io.github.jasondorjeshort.dystopo.app.control
import io.github.jasondorjeshort.dystopo.render.UnitFormat
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.constrainWidth
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.jasondorjeshort.dystopo.app.DystopoApp
import io.github.jasondorjeshort.dystopo.app.routing.ImportText
import io.github.jasondorjeshort.dystopo.app.routing.RouteNameBar
import java.io.File
import java.util.Locale
import io.github.jasondorjeshort.dystopo.app.objectStateOf

private val Ink = Color(0xFF2B2420)
private val Paper = Color(0xEEFFFCF5)
private val RecordRed = Color(0xFFC62828)
private val Link = Color(0xFF2C7BB6)
private val Magenta = Color(0xFFD01C8B)

/**
 * The track controls on the map (T31, T40; T253: Hide, then Record, or Pause, then Resume or Finish) with the live distance, point
 * count and time; a Waypoint chip, always shown (T91: at the current fix, recording or not; a long-press
 * on the map offers one too, [LongPressMenu]); the "Tracks" chip, which opens the Tracks and routes screen (T262,
 * [io.github.jasondorjeshort.dystopo.app.tracks.TracksScreen]; the Tracks sheet before); the
 * waypoint sheet (rename or delete; opened by tapping a waypoint on the map); and the elevation profile panel. Also binds the [TrackOverlay] to the map view. T180: the recording panel has
 * the way back ([WayBackLine]): the turn-around clock, where the way back goes, and "The way back starts here".
 */
@Composable
fun TrackControls() {
    // A full-size box with no input handling of its own: touches outside the controls reach the map.
    Box(Modifier.fillMaxSize()) { Controls() }
}

@Composable
private fun BoxScope.Controls() {
    val app = DystopoApp.instance
    // T229: the tracker is built on its own thread (Tracking.start); until it is ready this is null and the chips draw from
    // TrackingUiState.ui's defaults. The actions take it with Tracking.of on the threads they start, which wait for it.
    val tracking = TrackingUiState.tracking
    val mapView = app.map.mapView
    DisposableEffect(mapView) {
        mapView?.let { io.github.jasondorjeshort.dystopo.app.options.SunShadeLayer.bind(it) } // T188: the shade layer
        LongPressMenu.install() // T91: a long-press offers a waypoint or a route
        onDispose { io.github.jasondorjeshort.dystopo.app.options.SunShadeLayer.unbind() }
    }
    DisposableEffect(mapView, tracking) { // T229: bound once the tracker is ready
        if (mapView != null) tracking?.overlay?.bind(mapView)
        onDispose { tracking?.overlay?.unbind() }
    }
    val ui = TrackingUiState.ui
    // T49: the track chips fold into one chip, so they cover as little of the map (and its peak labels) as the Packs button.
    // T109: held in [TrackBar], so `POST /help/open?key=tracks.bar` can unfold it.
    var barOpen by TrackBar::open
    // T253: Back hides the unfolded bar (and its panel), as Hide does; composed first in MapScreen, so every sheet's own
    // Back handler, and the Tracks sheet's, comes before it. The recording goes on.
    androidx.activity.compose.BackHandler(enabled = barOpen && !TrackBar.listOpen) {
        if (ActivityPicker.target == ActivityPicker.NEW) ActivityPicker.close() else TrackBar.hide()
    }
    // T81: POST_NOTIFICATIONS (Android 13+), asked once at the first recording; when allowed, the running
    // recording's notification is posted at once. Refused: recording goes on without it.
    val context = androidx.compose.ui.platform.LocalContext.current
    val notificationAsk = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) TrackingUiState.tracking?.repostNotification() // T229: after a recording started, so the tracker is ready
        BatteryExemption.onRecord(context) // T172: after the system's dialog, so the two never stack
    }
    // T172: what a recording started from the activity picker asks, each at most once: the notification permission, then
    // the battery exemption card.
    val onRecordStarted = {
        if (NotificationPrompt.shouldAsk(context)) notificationAsk.launch(NotificationPrompt.PERMISSION) else BatteryExemption.onRecord(context)
    }

    KeyboardLifts(TrackBar.naming && ui.recording) // T423: the name field stays above the keyboard
    io.github.jasondorjeshort.dystopo.app.MapChrome { Box(Modifier.fillMaxSize()) { // T91: capped font scale
        val density = androidx.compose.ui.platform.LocalDensity.current
        // T381: the bar's column as one layout ([TrackRow]): the chip row flowed at the width the layout rule chose for it
        // (beside the online column or across), and under it what hangs from it, right-aligned, 6 dp apart. Before T381 the
        // row was a FlowRow capped at the online column's drawn edge, which fed the rule's own last answer back into it.
        androidx.compose.ui.layout.Layout(
            contents = listOf<@Composable () -> Unit>({
                // T253: Hide (the old "×" read as Stop) first, at the row's far edge from the record group, which comes last.
                if (barOpen) HideChip { TrackBar.hide() }
                // T91: a waypoint at the current fix at any time, folded or not, recording or not.
                Chip("Waypoint") { Thread { dropHere(tracker()) }.start() }
                if (!barOpen) {
                    // Folded: one chip; while recording it shows the live distance in red, so a hidden panel visibly records on.
                    Chip(if (ui.recording) "● " + UnitFormat.distance(ui.distanceM, AppSettings.units) else "Tracks", if (ui.recording) RecordRed else Ink) { barOpen = true }
                } else {
                    Chip("Tracks") { if (TrackBar.listOpen) TrackBar.closeList() else TrackBar.listOpen = true }
                    io.github.jasondorjeshort.dystopo.app.help.HelpIcon("tracks.bar") // T109: record, pause, finish and keep
                    // T253: the record group: Record; while recording Pause; paused Resume and Finish. Two steps end a recording
                    // (the ADR 0039 survey's common practice); Finish saves, so it asks nothing; only Discard asks.
                    for (label in recordGroup(ui.recording, ui.paused, TrackingUiState.starting)) {
                        Chip(label, recordGroupColour(label)) { recordGroupTap(label) }
                    }
                }
            }, {
                EstimateChip() // T203: the terrain estimate, recording or not
                if (barOpen && !TrackBar.listOpen) ActivityPickerPanel(onRecordStarted) // T172; T219: a track's in the Tracks sheet
                if (barOpen && ui.recording) {
                    // T253: a vertical swipe on the panel hides it, as Hide and Back do; the recording goes on. Where the rule leaves
                    // the panel less than its height (landscape at font scale 2.0) it scrolls instead, so Discard and the turn-back
                    // chip stay reachable; the chips above it (Hide and the record group) never scroll away.
                    val scroll = androidx.compose.foundation.rememberScrollState()
                    Panel((if (scroll.maxValue > 0) Modifier else Modifier.hideOnSwipe()).verticalScroll(scroll, enabled = scroll.maxValue > 0)) {
                        RecordingName(ui.activeId, ui.activeName) // T423: a tap renames it while it records
                        // T172: the recording's activity; a tap changes it (the recording then uses that activity's settings).
                        ActivityLine(ui.activeId, ui.activeName, ui.activeActivity)
                        // T260: the gaps bridged on the map, their count and time, after the live stats.
                        GapStatsLine(UnitFormat.distance(ui.distanceM, AppSettings.units) + String.format(Locale.US, "  %d pts  %s", ui.points, duration(ui.durationS)), ui.gapText, 13)
                        RecordingStateLine(ui)
                        if (ui.weakSignal) WeakSignalLine() // T333
                        // T438: while the name bar is up its Save and Cancel are the actions; the rows below the stats are left
                        // out, since at a large font they reached under the bar (TalkBack read them there, a tap in the bar's gap
                        // fell to them).
                        if (!TrackBar.naming) {
                            if (ui.paused) DiscardLine() // T253: paused only, and it asks first
                            TurnBackChip() // T252: the card off by default, on with this chip
                            WayBackLine() // T180
                        }
                    }
                }
            }),
            // Below the top row (T29), under the navigation card while navigating (T65), the Routes chip under it: T239, where
            // the layout rule puts it (its control node draws it there, app/MapLayout.kt).
            modifier = Modifier.align(Alignment.TopEnd).padding(start = 8.dp, end = 8.dp)
                .control("waypointAndTracks") // T238
                .onGloballyPositioned { c -> io.github.jasondorjeshort.dystopo.app.TopChips.trackColumnAt(c, density) },
            measurePolicy = TrackRow.policy,
        )
    } }

    Column(
        // T41: above the credit line (its measured top), so the profile panel never covers it.
        Modifier.align(Alignment.BottomCenter).let { m ->
            // T49: above the route card too; T106: and above the update offer, which covered the long-press card.
            val b = maxOf(io.github.jasondorjeshort.dystopo.app.routing.BottomPanels.trackPanelsFloor, io.github.jasondorjeshort.dystopo.app.MapInsets.updateCardTop)
            if (b > 0.dp) m.padding(start = 8.dp, end = 8.dp, bottom = b + 6.dp) else m.navigationBarsPadding().padding(start = 8.dp, end = 8.dp, bottom = 28.dp)
        }.layout { measurable, c ->
            // T277: never up under the top row (Search and the settings row): a profile taller than the room (landscape at
            // font scale 2.0) gives up its chart's height first, so its header (name, Fit, Close) stays in view.
            val room = c.maxHeight - io.github.jasondorjeshort.dystopo.app.MapLayout.topRowBottomPx().toInt() - 6.dp.roundToPx()
            val p = measurable.measure(if (c.hasBoundedHeight && room in c.minHeight until c.maxHeight) c.copy(maxHeight = room) else c)
            layout(p.width, p.height) { p.place(0, 0) }
        }.let { m -> // T49: report where the panels are (GET /route layout)
            val density = androidx.compose.ui.platform.LocalDensity.current
            m.onGloballyPositioned { c ->
                val panels = io.github.jasondorjeshort.dystopo.app.routing.BottomPanels
                val bottom = io.github.jasondorjeshort.dystopo.app.routing.fromWindowBottom(c, density, top = false)
                val top = io.github.jasondorjeshort.dystopo.app.routing.fromWindowBottom(c, density)
                val changed = bottom != panels.trackPanelsBottom || top != panels.trackPanelsTop
                panels.trackPanelsBottom = bottom
                panels.trackPanelsTop = top
                if (changed) io.github.jasondorjeshort.dystopo.app.MapLayout.invalidate() // T239: the lower columns stand on them
            }
        },
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        ui.staleQuestion?.let { StaleRecordingCard(it) } // T348: a recording left for days, asked at the next open
        BatteryExemptionCard() // T172: once, on the first Record
        LongPressCard() // T91
        io.github.jasondorjeshort.dystopo.app.viewshed.ViewshedSheet() // T182: what can I see from here
        ui.selectedWaypoint?.let { WaypointSheet(it) }
        ui.profile?.let { ProfilePanel(it) }
    }
}

/** T229: the Tracks and routes screen (the Tracks sheet before T262) before the tracker is ready, and the Record chip while a choice waits for it ([Tracking.once]). */
internal const val TRACKS_STARTING = "Starting…"
internal const val RECORD_STARTING = "Starting"

/** T253: the record group's words (ADR 0031: the owner's to adjust); Hide is the unfolded bar's fold. */
internal const val RECORD = "Record"
internal const val PAUSE = "Pause"
internal const val RESUME = "Resume"
internal const val FINISH = "Finish"
internal const val HIDE = "Hide"
internal const val HIDE_ACTION = "Hide the track controls; a recording goes on"
internal const val DISCARD = "Discard"
internal const val DISCARD_QUESTION = "Discard this recording? The track is deleted, not saved."
internal const val KEEP = "Keep"

/**
 * T253 (T229 before): the record group, last in the unfolded bar: Record, or [RECORD_STARTING] while a recording waits for
 * the tracker; while recording only Pause; paused Resume and Finish. No one-tap stop: ending takes Pause, then Finish (the
 * ADR 0039 survey, `recording-panel.md`). Pure, tested.
 */
internal fun recordGroup(recording: Boolean, paused: Boolean, starting: Boolean): List<String> = when {
    recording && paused -> listOf(RESUME, FINISH)
    recording -> listOf(PAUSE)
    starting -> listOf(RECORD_STARTING)
    else -> listOf(RECORD)
}

/** T253: red while it acts on a recording (Pause, Resume), ink for Record and for Finish, which ends it. */
private fun recordGroupColour(label: String): Color = if (label == PAUSE || label == RESUME) RecordRed else Ink

/** T253: a record-group chip's tap; the recorder's calls on a thread of their own ([tracker] waits there for it). */
private fun recordGroupTap(label: String) {
    when (label) {
        // T172: Record opens the activity picker (the remembered activity marked); a choice starts the recording.
        RECORD -> if (ActivityPicker.target == ActivityPicker.NEW) ActivityPicker.close() else { TrackBar.closeList(); ActivityPicker.openForRecord() }
        PAUSE -> Thread { tracker().pause() }.start()
        RESUME -> { TrackBar.discardAsk = false; Thread { tracker().resume() }.start() }
        FINISH -> { TrackBar.discardAsk = false; Thread { tracker().stop() }.start() } // saves at once: nothing is lost
        else -> {} // T229: "Starting" while a choice waits for the tracker (Tracking.once); a tap then changes nothing
    }
}

/** T253: Hide, with a chevron pointing where the panel goes (up, into the Tracks chip); it never ends a recording. */
@Composable
private fun HideChip(onClick: () -> Unit) {
    Row(
        Modifier.background(Ink, RoundedCornerShape(16.dp)).clickable(onClickLabel = HIDE_ACTION, onClick = onClick)
            .padding(start = 10.dp, end = 14.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Canvas(Modifier.padding(top = 1.dp).size(12.dp, 8.dp)) {
            val p = Path().apply { moveTo(0f, size.height); lineTo(size.width / 2, 0f); lineTo(size.width, size.height) }
            drawPath(p, Color.White, style = Stroke(width = 2.dp.toPx()))
        }
        BasicText(HIDE, style = TextStyle(color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold))
    }
}

/** T253: a vertical swipe of a thumb's length on the panel hides the bar, as Hide and Back do. */
private fun Modifier.hideOnSwipe(downOnly: Boolean = false, hide: () -> Unit = { TrackBar.hide() }): Modifier = pointerInput(downOnly) {
    var dragged = 0f
    detectVerticalDragGestures(
        onDragStart = { dragged = 0f },
        onDragEnd = { if (swipeHides(dragged, 48.dp.toPx(), downOnly)) hide() },
    ) { change, dy -> change.consume(); dragged += dy }
}

/**
 * T277 (pure, tested): whether a vertical drag of [draggedPx] (down positive) hides a panel: at least [thresholdPx] either
 * way, or with [downOnly] (the profile panel, which sits at the bottom: a swipe down puts it away) only down.
 */
internal fun swipeHides(draggedPx: Float, thresholdPx: Float, downOnly: Boolean): Boolean =
    if (downOnly) draggedPx >= thresholdPx else kotlin.math.abs(draggedPx) >= thresholdPx

/**
 * T253: Discard on the paused panel, in red and apart from the chips; a tap asks first ([DISCARD_QUESTION], Discard or
 * Keep), since it deletes the track. Finish never asks.
 */
@Composable
private fun DiscardLine() {
    if (!TrackBar.discardAsk) {
        Action(DISCARD, RecordRed) { TrackBar.discardAsk = true }
        return
    }
    // Wrapped at the panel's usual width, so the question does not widen the chip column (it pushed the chips down).
    BasicText(DISCARD_QUESTION, Modifier.widthIn(max = 160.dp), style = TextStyle(color = Ink, fontSize = 13.sp, fontWeight = FontWeight.Medium))
    Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
        Action(DISCARD, RecordRed) {
            TrackBar.discardAsk = false
            Thread { val t = tracker(); t.stop()?.let { t.delete(it.id) } }.start()
        }
        Action(KEEP) { TrackBar.discardAsk = false }
    }
}

/** T229: the tracker on a thread the caller started (it waits there until the tracker is ready); never on the main thread. */
private fun tracker(): Tracking = Tracking.of(DystopoApp.instance)

/** T219: the Import list with nothing in it, without the app's private path. */
internal const val IMPORT_LIST_EMPTY = "No GPX files in the app yet. Pick file to choose one on this phone."

/**
 * T159: the recording's state ([Tracking.UiState.state]) as one line under the live stats in the recording panel, the
 * same words as the notification ([RecordingStatus.controlsLine]); nothing while it records normally. Kept to this one
 * line so the activity picker (T172) can sit beside it in the panel.
 */
@Composable
private fun RecordingStateLine(ui: Tracking.UiState) {
    val line = ui.stateLine ?: return
    BasicText(line, style = TextStyle(color = if (ui.state == RecState.PAUSED || ui.state == RecState.AUTO_PAUSED) Ink else RecordRed, fontSize = 12.sp))
}

/**
 * T180: the way back on the recording panel ([io.github.jasondorjeshort.dystopo.app.nav.WayBackClock]): the clock's line
 * in its colour with "Heading back" after the flip, where the way back goes ("Way back to the recording's start", "...
 * to where the drive ended", "... to where you set it"), and the one override, "The way back starts here", which
 * re-anchors it at the current position (per device). Nothing while navigating (the navigation card has its own clock)
 * or before the first fix.
 */
/**
 * T252: the one chip that turns the turn-back card on or off for this recording (off by default: the owner's ruling, and
 * the ADR 0039 survey found no app with such a card always on). Outlined while off, filled with a tick while on; the help
 * icon beside it says what it times. `POST /tracks/wayback?on=0|1` does the same.
 */
@Composable
private fun TurnBackChip() {
    val nav = io.github.jasondorjeshort.dystopo.app.nav.WayBackClock
    val on = nav.chipOn
    Row(verticalAlignment = Alignment.CenterVertically) {
        BasicText(
            (if (on) "✓ " else "") + nav.chipText(if (on) io.github.jasondorjeshort.dystopo.app.nav.WayBackUiState.target else null), // T272: names a waypoint
            style = TextStyle(color = if (on) Color.White else Ink, fontSize = 13.sp, fontWeight = FontWeight.Bold),
            modifier = Modifier
                .background(if (on) Ink else Color.Transparent, RoundedCornerShape(14.dp))
                .border(1.dp, Ink, RoundedCornerShape(14.dp))
                .clickable(onClickLabel = if (on) TURN_BACK_OFF else TURN_BACK_ON) { Thread { nav.setOn(!on) }.start() }
                .padding(horizontal = 12.dp, vertical = 6.dp),
        )
        io.github.jasondorjeshort.dystopo.app.help.HelpIcon("tracks.turnBack")
    }
}

/** T252: the chip's action for a screen reader. */
internal const val TURN_BACK_ON = "Show the turn-back time for this recording"
internal const val TURN_BACK_OFF = "Hide the turn-back time"

/** T252: the chip's help text (ADR 0031: the owner's to adjust). */
internal val TURN_BACK_HELP: List<io.github.jasondorjeshort.dystopo.app.help.HelpText> = listOf(
    io.github.jasondorjeshort.dystopo.app.help.HelpText("tracks.turnBack", "Turn-back time", "The map, top right: Tracks, then the recording panel", needs = "recording", show = { TrackBar.open = true }) {
        // T348: shortened to take the cut-off within the paragraph's 330 characters.
        "Off until you turn it on for a recording. It times the walk or ride back to the start, or to a waypoint " +
            "(Turn back to here on its card), at the activity's pace, to be out before sunset or your deadline. No " +
            "time while driving, on a train or boat, flying, or after two hours without a location update. Tap the " +
            "card to see how."
    },
)

@Composable
private fun WayBackLine() {
    val w = io.github.jasondorjeshort.dystopo.app.nav.NavUiState.wayBack ?: return
    val (bg, ink) = when (w.colour) {
        "red" -> RecordRed to Color.White
        "amber" -> Color(0xFFFDAE61) to Ink
        else -> Color.Transparent to Ink
    }
    BasicText(
        w.text + if (w.headingBack) "  ·  " + io.github.jasondorjeshort.dystopo.app.nav.WayBackClock.HEADING_BACK else "",
        style = TextStyle(color = ink, fontSize = 13.sp, fontWeight = FontWeight.Bold),
        modifier = Modifier.background(bg, RoundedCornerShape(4.dp)).padding(horizontal = if (bg == Color.Transparent) 0.dp else 4.dp),
    )
    if (!w.clock) { BasicText(w.label, style = TextStyle(color = Ink, fontSize = 12.sp)); return } // T252: why there is no time
    BasicText(w.sourceLine, style = TextStyle(color = Ink, fontSize = 12.sp))
    Action(io.github.jasondorjeshort.dystopo.app.nav.WayBackClock.STARTS_HERE) {
        Thread {
            val ok = tracker().wayBackHere()
            android.os.Handler(android.os.Looper.getMainLooper()).post {
                android.widget.Toast.makeText(DystopoApp.instance, if (ok) WAY_BACK_SET else WAY_BACK_NO_POINT, android.widget.Toast.LENGTH_SHORT).show()
            }
        }.start()
    }
}

/**
 * T333: the recording panel's weak-signal line ([WEAK_SIGNAL_LINE]), shown once the watch fired until the recording ends; a
 * tap opens the Horizon view (the round plot, where the satellites and the terrain's rim show), with its help beside it.
 */
@Composable
private fun WeakSignalLine() {
    Row(verticalAlignment = Alignment.CenterVertically) {
        BasicText(
            WEAK_SIGNAL_LINE,
            style = TextStyle(color = RecordRed, fontSize = 12.sp, fontWeight = FontWeight.Bold),
            modifier = Modifier.weight(1f, fill = false).clickable(onClickLabel = WEAK_SIGNAL_ACTION) { openHorizonForWeakSignal() }
                .heightIn(min = 48.dp).wrapContentHeight(Alignment.CenterVertically),
        )
        io.github.jasondorjeshort.dystopo.app.help.HelpIcon("tracks.weakSignal")
    }
}

/** T333: the line's tap: the Horizon view at the fix (not the Panorama, whichever was open last). Main thread. */
internal fun openHorizonForWeakSignal() {
    io.github.jasondorjeshort.dystopo.app.horizon.HorizonUi.open()
    io.github.jasondorjeshort.dystopo.app.horizon.HorizonUi.show(io.github.jasondorjeshort.dystopo.horizon.SkyView.HORIZON)
}

/** T333: the line's spoken action (ADR 0031). */
internal const val WEAK_SIGNAL_ACTION = "Open the Horizon view"

/** T333: the line's help (ADR 0031: the owner's to adjust). */
internal val WEAK_SIGNAL_HELP: List<io.github.jasondorjeshort.dystopo.app.help.HelpText> = listOf(
    io.github.jasondorjeshort.dystopo.app.help.HelpText("tracks.weakSignal", "GPS signal unusually weak", "The map, top right: Tracks, then the recording panel", needs = "recording, with a weak GPS signal for five minutes", show = { TrackBar.open = true }) {
        "Shown once a recording when many satellites stand above the hills around you but every one has been weak " +
            "for five minutes, as a phone deep in a bag or a fault in its GPS can cause. The recording goes on; its " +
            "positions may be poor. Tap it for the Horizon view, which can show the satellites against the hills."
    },
)
// end T333

/**
 * T348: the stale recording's question ([io.github.jasondorjeshort.dystopo.store.RecordingAge.question]) as a card at the
 * bottom of the map, shown at the next open while the recording's last fix is more than a day old: "Finish it" ends the
 * recording at its last fix; "Keep recording" leaves it running and is not asked again for that fix. A discard stays Pause,
 * then Discard on the panel. Each answer runs on a thread of its own ([Tracking.answerStale]).
 */
@Composable
private fun StaleRecordingCard(question: String) {
    val age = io.github.jasondorjeshort.dystopo.store.RecordingAge
    // The map chips' capped font scale (T91): at 2.0 the card took half the map and squeezed the panels above it.
    io.github.jasondorjeshort.dystopo.app.MapChrome {
        // One flowing row: on a wide screen (landscape) the answers follow the question on its line, so the card is one
        // button high and the recording panel above it keeps its room; upright they wrap under it.
        @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
        androidx.compose.foundation.layout.FlowRow(
            Modifier.fillMaxWidth().background(Paper, RoundedCornerShape(8.dp)).padding(horizontal = 12.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(20.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            BasicText(question, Modifier.padding(vertical = 4.dp), style = TextStyle(color = Ink, fontSize = 13.sp, fontWeight = FontWeight.Medium))
            StaleAction(age.FINISH) { Thread { tracker().answerStale(finish = true) }.start() }
            StaleAction(age.KEEP) { Thread { tracker().answerStale(finish = false) }.start() }
        }
    }
}

@Composable
private fun StaleAction(text: String, onClick: () -> Unit) {
    BasicText(
        text,
        Modifier.clickable(onClick = onClick).heightIn(min = 48.dp).wrapContentHeight(Alignment.CenterVertically),
        style = TextStyle(color = StaleLink, fontSize = 14.sp, fontWeight = FontWeight.Bold),
    )
}

/** T348: the answers' blue, darker than [Link] (4.3:1 on the card), so the two buttons pass 4.5:1. */
private val StaleLink = Color(0xFF1B5E91)

/** T422: the profile header's actions (Zoom to track, Close), darker than [Link] so they read at 4.5 to 1 on the panel's paper. */
private val HeaderLink = Color(0xFF1B5E91)
// end T348

/** T272: the toast after "Turn back to here" on a waypoint (ADR 0031). Pure. */
internal fun wayBackToWaypoint(name: String): String = "The way back now goes to ${name.ifBlank { "the waypoint" }}"

/** T180: the toasts of "The way back starts here" (ADR 0031: the owner's to adjust). */
internal const val WAY_BACK_SET = "The way back now starts here"
internal const val WAY_BACK_NO_POINT = "No position recorded yet"

@Composable
internal fun ImportList(tracking: Tracking, onDone: () -> Unit) {
    var files by remember { mutableStateOf<List<File>?>(null) }
    LaunchedEffect(Unit) { Thread { files = tracking.importableFiles() }.start() }
    val list = files ?: return
    if (list.isEmpty()) BasicText(IMPORT_LIST_EMPTY, style = TextStyle(color = Ink, fontSize = 12.sp))
    for (f in list.take(8)) {
        BasicText(
            f.name,
            style = TextStyle(color = Link, fontSize = 13.sp),
            modifier = Modifier.clickable {
                Thread { importing(tracking, f.name) { tracking.importFile(f.name) } }.start()
                onDone()
            }.padding(vertical = 4.dp),
        )
    }
}

/** T423: the recording panel's name and its editor (ADR 0031: the owner's to adjust). */
internal const val RENAME_RECORDING = "Rename this recording"
internal const val RECORDING_NAME_LABEL = "Recording name"
internal const val NAME_SAVE = "Save"
internal const val NAME_CANCEL = "Cancel"

/**
 * T423 (pure, tested): what the name editor's Save stores for the recording named [current]: the typed [text] trimmed, or
 * null (nothing to store) when it is blank or unchanged.
 */
internal fun renamedTo(current: String?, text: String): String? = text.trim().takeIf { it.isNotEmpty() && it != current }

/**
 * T423 (the owner, 2026-12-02, "Tap name to rename"): the recording's name on its panel, in bold with a small pencil; a tap
 * opens it in the name bar on the keyboard ([RecordingNameBar], [NameBar]), its text selected so typing replaces it. The
 * recording starts at once with its automatic name and is never paused or asked anything: the rename is the Tracks and
 * routes screen's ([Tracking.rename], a synced field), on the recording's own id.
 */
@Composable
private fun RecordingName(id: String?, name: String?) {
    Row(
        Modifier.clickable(enabled = id != null, onClickLabel = RENAME_RECORDING) { TrackBar.discardAsk = false; TrackBar.naming = true }.padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        BasicText(name ?: "", Modifier.weight(1f, fill = false), style = TextStyle(color = Ink, fontSize = 13.sp, fontWeight = FontWeight.Bold))
        if (id != null) PencilMark()
    }
}

/**
 * T423: the name bars ([NameBar]) of the recording and of a route being saved, composed by the map screen over its controls
 * and cards (the readout strip, the compass, the update card were drawn over a bar composed inside the track controls) and
 * under the full screens. A full-size box with no input of its own: with no bar up, touches reach the map.
 */
@Composable
fun NameBarHost() {
    val ui = TrackingUiState.ui
    Box(Modifier.fillMaxSize()) {
        if (TrackBar.naming && ui.recording) RecordingNameBar(ui.activeId, ui.activeName)
        RouteNameBar()
    }
}

/** T423: the recording's name bar on the keyboard ([NameBar]); Save renames it ([renamedTo]), the recording going on. */
@Composable
private fun BoxScope.RecordingNameBar(id: String?, name: String?) {
    if (id == null) return
    val start = name ?: ""
    var field by remember(id) { mutableStateOf(androidx.compose.ui.text.input.TextFieldValue(start, androidx.compose.ui.text.TextRange(0, start.length))) }
    NameBar(
        RECORDING_NAME_LABEL, field, { field = it },
        onSave = { TrackBar.naming = false; renamedTo(name, field.text)?.let { n -> Thread { tracker().rename(id, n) }.start() } },
        onCancel = { TrackBar.naming = false },
        key = id,
    )
}

/**
 * T423: a name being given on the map (the recording's, a route's as it is saved): a bar across the bottom, standing on the
 * keyboard, with [label] over a field and the field's Save (filled) and Cancel beside it; the field takes focus, so the
 * keyboard comes up, and the keyboard's Done is Save. Drawn over the panels and the card rather than inside them: at a large
 * font or sideways the room they keep above the keyboard was too small to hold the field and its actions. [KeyboardLifts]
 * keeps the window from panning while it shows; Back closes the keyboard, then the bar's Cancel is the way out. [hint] shows
 * in an empty field. Its font is capped by the map's chrome ([io.github.jasondorjeshort.dystopo.app.MapChrome]). T438: the bar
 * is hit-tested whole, so a tap between its label, field and actions reaches nothing under it.
 */
@Composable
internal fun BoxScope.NameBar(
    label: String,
    value: androidx.compose.ui.text.input.TextFieldValue,
    onChange: (androidx.compose.ui.text.input.TextFieldValue) -> Unit,
    onSave: () -> Unit,
    onCancel: () -> Unit,
    key: Any?,
    hint: String? = null,
) {
    KeyboardLifts(true)
    val focus = remember { androidx.compose.ui.focus.FocusRequester() }
    LaunchedEffect(key) { runCatching { focus.requestFocus() } }
    io.github.jasondorjeshort.dystopo.app.MapChrome {
        Column(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().imePadding().background(Color(0xFFFFFCF5)).border(1.dp, Ink.copy(alpha = 0.15f))
                .pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent() } } // T438: a tap in the bar's gaps stays in the bar
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            BasicText(label, style = TextStyle(color = Ink, fontSize = 12.sp, fontWeight = FontWeight.Bold))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(Modifier.weight(1f).border(1.dp, Ink.copy(alpha = 0.4f), RoundedCornerShape(4.dp)).padding(horizontal = 8.dp, vertical = 8.dp)) {
                    BasicTextField(
                        value, onChange,
                        singleLine = true,
                        textStyle = TextStyle(color = Ink, fontSize = 16.sp),
                        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(capitalization = androidx.compose.ui.text.input.KeyboardCapitalization.Sentences, imeAction = androidx.compose.ui.text.input.ImeAction.Done),
                        keyboardActions = androidx.compose.foundation.text.KeyboardActions(onDone = { onSave() }),
                        modifier = Modifier.fillMaxWidth().focusRequester(focus),
                    )
                    if (value.text.isEmpty() && hint != null) BasicText(hint, style = TextStyle(color = Ink.copy(alpha = 0.6f), fontSize = 16.sp))
                }
                BasicText(
                    NAME_SAVE, style = TextStyle(color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold),
                    modifier = Modifier.heightIn(min = 48.dp).wrapContentHeight().background(HeaderLink, RoundedCornerShape(20.dp)).clickable(onClick = onSave) // HeaderLink: 4.5 to 1
                        .padding(horizontal = 18.dp, vertical = 9.dp),
                )
                BasicText(
                    NAME_CANCEL, style = TextStyle(color = HeaderLink, fontSize = 14.sp, fontWeight = FontWeight.Bold),
                    modifier = Modifier.heightIn(min = 48.dp).wrapContentHeight().clickable(onClick = onCancel).padding(horizontal = 4.dp, vertical = 9.dp),
                )
            }
        }
    }
}

/**
 * T423: while [on] (a name field open on the map: the recording panel's, the route card's), the window neither pans nor
 * resizes for the keyboard on its own (the default panned the whole map up to the field's top edge, leaving the field's
 * Save under the keys); the caller lifts its own column by the keyboard's height (`imePadding`), so the field and its
 * Save and Cancel stay in view, upright and sideways. Put back as it was when [on] ends or the caller leaves.
 */
@Composable
internal fun KeyboardLifts(on: Boolean) {
    val window = androidx.activity.compose.LocalActivity.current?.window ?: return
    DisposableEffect(on, window) {
        if (!on) return@DisposableEffect onDispose {}
        val before = window.attributes.softInputMode
        @Suppress("DEPRECATION") window.setSoftInputMode((before and android.view.WindowManager.LayoutParams.SOFT_INPUT_MASK_ADJUST.inv()) or android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        onDispose { window.setSoftInputMode(before) }
    }
}

/** T423: a small pencil after the recording's name, saying the name can be changed (the name's own node carries the label). */
@Composable
private fun PencilMark() {
    Canvas(Modifier.size(12.dp)) {
        val w = size.width
        val s = 1.6.dp.toPx()
        drawLine(Link, Offset(w * 0.15f, w * 0.85f), Offset(w * 0.8f, w * 0.2f), strokeWidth = s * 1.6f)
        drawLine(Link, Offset(w * 0.05f, w * 0.95f), Offset(w * 0.15f, w * 0.85f), strokeWidth = s)
        drawLine(Link, Offset(w * 0.05f, w), Offset(w * 0.95f, w), strokeWidth = s * 0.6f)
    }
}

/**
 * T172: a track's activity as a link ("On foot ›"; "Activity ›" when the track has none, an import for example); a tap
 * opens the activity picker for that track.
 */
@Composable
private fun ActivityLine(id: String?, name: String?, activity: io.github.jasondorjeshort.dystopo.model.Activity?) {
    if (id == null) return
    BasicText(
        (activity?.let { RecordingProfiles.label(it) } ?: "Activity") + " ›",
        style = TextStyle(color = Link, fontSize = 12.sp, fontWeight = FontWeight.Medium),
        modifier = Modifier.clickable { ActivityPicker.openForTrack(id, name ?: "", activity) }.padding(vertical = 2.dp),
    )
}

/** T109: whether the track bar is unfolded (Hide, Tracks, Record or Pause). Compose state, main thread. */
object TrackBar {
    var open by objectStateOf(false)

    /**
     * T219: the Tracks sheet is open (`POST /tracks/ui?open=1`). T262: the Tracks and routes screen
     * ([io.github.jasondorjeshort.dystopo.app.tracks.TracksUi]); set true it opens on its Tracks filter.
     */
    var listOpen: Boolean
        get() = io.github.jasondorjeshort.dystopo.app.tracks.TracksUi.open
        set(v) {
            if (v) io.github.jasondorjeshort.dystopo.app.tracks.TracksUi.show(io.github.jasondorjeshort.dystopo.app.tracks.TracksUi.Filter.TRACKS)
            else io.github.jasondorjeshort.dystopo.app.tracks.TracksUi.close()
        }

    /** T253: Discard's question is up on the paused panel. */
    var discardAsk by objectStateOf(false)

    /** T423: the recording's name is open for editing on its panel (a tap on the name; `POST /tracks/name?open=1`). */
    var naming by objectStateOf(false)

    fun closeList() {
        io.github.jasondorjeshort.dystopo.app.tracks.TracksUi.close()
    }

    /** T253: Hide, Back or a swipe: the bar folds into its one chip; a recording goes on. */
    fun hide() {
        open = false
        discardAsk = false
        naming = false
        closeList()
    }
}

/**
 * T109: the help pop-up of the unfolded track bar, by the key its [io.github.jasondorjeshort.dystopo.app.help.HelpIcon]
 * names; removing the bar's icon removes its text. `POST /help/open` unfolds the bar.
 */
internal val TRACK_BAR_HELP: List<io.github.jasondorjeshort.dystopo.app.help.HelpText> = listOf(
    io.github.jasondorjeshort.dystopo.app.help.HelpText("tracks.bar", "Recording tracks", "The map, top right: Tracks, then the bar", show = { TrackBar.open = true }) {
        "Record starts a track; it goes on with the screen off. Tap its name to rename it. Pause holds it; Resume goes on, " +
            "Finish keeps it in Tracks and routes, Discard deletes it after asking. Hide, Back or a swipe puts the bar away; " +
            "the recording goes on, its distance in red on the chip. Waypoint marks where you are."
    },
)

/** The Waypoint chip (T91): a waypoint at the current fix, or a short note when there is none yet. Off the main thread. */
internal fun dropHere(tracking: Tracking) {
    if (tracking.dropWaypoint(via = "chip") == null) {
        android.os.Handler(android.os.Looper.getMainLooper()).post {
            android.widget.Toast.makeText(DystopoApp.instance, "No location yet: long-press the map to place a waypoint", android.widget.Toast.LENGTH_LONG).show()
        }
    }
}

/** Reads a picked document and imports it (off the main thread). T219: its line from the start. */
internal fun importUri(tracking: Tracking, uri: Uri) {
    val app = DystopoApp.instance
    val file = runCatching {
        app.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
    }.getOrNull()
    val shown = file ?: ImportText.THE_FILE
    importing(tracking, shown) {
        val text = app.contentResolver.openInputStream(uri)?.use { it.readBytes().decodeToString() } ?: error("cannot open the file")
        try {
            tracking.importGpx(text, file?.substringBeforeLast('.') ?: "Imported track", shown)
        } catch (e: Exception) {
            if (!ImportText.nothingToImport(e)) throw e
            // T219: no track in it: its routes go to Routes, so "has no route or track" is true when it is said.
            val r = io.github.jasondorjeshort.dystopo.app.trips.Trips.import(text)
            tracking.refreshUi(ImportText.routes(r.imported.size, r.skipped.size, shown))
        }
    }
}

/** T219: an import's sentences around [block] ([ImportText]): the start at once, the failures; its end is the import's own. */
private fun importing(tracking: Tracking, file: String, block: () -> Unit) {
    tracking.refreshUi(ImportText.start(file))
    ImportText.hold()
    try {
        block()
    } catch (e: Exception) {
        val nothing = ImportText.nothingToImport(e)
        if (!nothing) android.util.Log.w("DystopoTracks", "import of $file failed", e)
        tracking.refreshUi(if (nothing) ImportText.NOTHING else ImportText.failed(file))
    }
}

@Composable
private fun WaypointSheet(w: io.github.jasondorjeshort.dystopo.store.StoredWaypoint) {
    var name by remember(w.waypoint.id) { mutableStateOf(w.waypoint.name) }
    Panel(Modifier.fillMaxWidth()) {
        BasicText("Waypoint", style = TextStyle(color = Ink, fontSize = 12.sp, fontWeight = FontWeight.Bold))
        BasicTextField(
            name, { name = it },
            singleLine = true,
            textStyle = TextStyle(color = Ink, fontSize = 16.sp),
            modifier = Modifier.fillMaxWidth().border(1.dp, Ink.copy(alpha = 0.4f), RoundedCornerShape(4.dp)).padding(8.dp),
        )
        val wp = w.waypoint
        BasicText(
            AppSettings.coordinateFormat.line(wp.lat, wp.lon) + (wp.ele?.let { "  " + UnitFormat.elevation(it, AppSettings.units).replace(' ', io.github.jasondorjeshort.dystopo.geo.CoordinateText.NBSP) } ?: ""), // T388: wraps only between latitude, longitude and height
            style = TextStyle(color = Ink, fontSize = 11.sp),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Action("Rename") { val n = name.trim(); if (n.isNotEmpty()) Thread { tracker().renameWaypoint(wp.id, n) }.start() }
            Action("Delete", RecordRed) { Thread { tracker().deleteWaypoint(wp.id) }.start() }
            Action("Close") { Thread { tracker().selectWaypoint(null) }.start() }
        }
        // T272: while a recording's turn-back card is on, this waypoint can be the way back's return point.
        if (io.github.jasondorjeshort.dystopo.app.nav.WayBackClock.chipOn) Action(io.github.jasondorjeshort.dystopo.app.nav.WayBackClock.TURN_BACK_TO_HERE) {
            Thread {
                val ok = tracker().wayBackToWaypoint(wp.id)
                if (ok) tracker().selectWaypoint(null)
                android.os.Handler(android.os.Looper.getMainLooper()).post {
                    android.widget.Toast.makeText(DystopoApp.instance, if (ok) wayBackToWaypoint(wp.name) else WAY_BACK_NO_POINT, android.widget.Toast.LENGTH_SHORT).show()
                }
            }.start()
        }
    }
}

/** T277: an action of the profile's header as a 48 dp target, so its touch area does not reach over its neighbour's. */
@Composable
private fun HeaderAction(text: String, label: String? = null, onClick: () -> Unit) {
    Box(
        Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp).clickable(onClickLabel = label, onClick = onClick).padding(horizontal = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        BasicText(text, style = TextStyle(color = HeaderLink, fontSize = 13.sp, fontWeight = FontWeight.Bold)) // T422: 4.5 to 1 on the panel
    }
}

/** T277: the profile panel's Close: only the profile goes; the track stays on the map. */
private fun closeProfile() { Thread { tracker().showProfile(null) }.start() }

@Composable
private fun ProfilePanel(p: Tracking.ProfileView) {
    // T277: Back closes the profile first: composed after the track bar's handler (above), so it comes before it; the
    // screens over the map (Tracks and routes, Settings) are composed after TrackControls, so their own Back comes first.
    androidx.activity.compose.BackHandler { closeProfile() }
    // T277: a swipe down on the panel closes it, as Close does (down only: the panel sits at the bottom).
    Panel(Modifier.fillMaxWidth().hideOnSwipe(downOnly = true) { closeProfile() }) {
        // T277: the header fills the width: the name takes what is left (one line, cut with an ellipsis), Zoom to track next, Close
        // at the right edge as a 48 dp target, so it stays whole at a narrow width and a large font scale. T422: where the actions
        // would leave the name under about 120 dp (a large font scale upright), the name has a line of its own above them.
        androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxWidth()) {
            val own = maxWidth.value < HEADER_ACTIONS_DP * androidx.compose.ui.platform.LocalDensity.current.fontScale + 120f
            val name = @Composable { m: Modifier ->
                BasicText(
                    p.name, style = TextStyle(color = Ink, fontSize = 13.sp, fontWeight = FontWeight.Bold),
                    modifier = m, maxLines = if (own) 2 else 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                )
            }
            Column {
                if (own) name(Modifier.fillMaxWidth())
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                    if (!own) name(Modifier.weight(1f))
                    io.github.jasondorjeshort.dystopo.app.help.HelpIcon("tracks.profile")
                    // T265: the whole track in view, the short way round; T422: named for what it does (was "Fit").
                    HeaderAction(io.github.jasondorjeshort.dystopo.app.tracks.ZOOM_TO_TRACK) { tracker().overlay.fit(p.trackId) }
                    HeaderAction(PROFILE_CLOSE, PROFILE_CLOSE_ACTION) { closeProfile() }
                }
            }
        }
        val s = p.stats
        GapStatsLine(
            UnitFormat.distance(s.distanceM, AppSettings.units) +
                (s.ascentM?.let { "  +" + UnitFormat.elevation(it, AppSettings.units) } ?: "") +
                (s.descentM?.let { " / -" + UnitFormat.elevation(it, AppSettings.units) } ?: "") +
                (if (s.minEleM != null && s.maxEleM != null) "  ${UnitFormat.elevationValue(s.minEleM!!, AppSettings.units)} to ${UnitFormat.elevation(s.maxEleM!!, AppSettings.units)}" else "") +
                (if (s.segments > 1) "  ${s.segments} segments" else ""),
            p.gapText, 12, // T260
        )
        val eles = p.samples.mapNotNull { it.eleM }
        if (eles.size < 2) {
            BasicText("No elevation in this track", style = TextStyle(color = Ink, fontSize = 12.sp))
            return@Panel
        }
        val lo = eles.min()
        val hi = eles.max()
        val total = p.samples.last().distanceM.takeIf { it > 0 } ?: 1.0
        // T277: 110 dp tall, less where the column has less room (its cap above), the axis line kept under it. T422: 56 dp in a
        // short window (a phone on its side), so a track picked from the list has room to show whole above the card.
        val chartMax = if (androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp < SHORT_WINDOW_DP) 56.dp else 110.dp
        Canvas(Modifier.weight(1f, fill = false).fillMaxWidth().heightIn(max = chartMax).fillMaxHeight()) {
            val span = (hi - lo).takeIf { it > 1.0 } ?: 1.0
            fun x(d: Double) = (d / total * size.width).toFloat()
            fun y(e: Double) = (size.height - (e - lo) / span * (size.height * 0.9) - size.height * 0.05).toFloat()
            val line = Path()
            val area = Path()
            // T41: one run per track segment, so a segment break is a gap, not a vertical step.
            var runSegment: Int? = null
            var runEndX = 0f
            for (smp in p.samples) {
                val e = smp.eleM ?: continue
                if (runSegment != smp.segment) {
                    if (runSegment != null) { area.lineTo(runEndX, size.height); area.close() }
                    line.moveTo(x(smp.distanceM), y(e))
                    area.moveTo(x(smp.distanceM), size.height)
                    runSegment = smp.segment
                } else line.lineTo(x(smp.distanceM), y(e))
                area.lineTo(x(smp.distanceM), y(e))
                runEndX = x(smp.distanceM)
            }
            area.lineTo(runEndX, size.height)
            area.close()
            drawPath(area, Magenta.copy(alpha = 0.18f))
            drawPath(line, Magenta, style = Stroke(width = 2.5.dp.toPx()))
            drawLine(Ink.copy(alpha = 0.3f), Offset(0f, size.height), Offset(size.width, size.height), strokeWidth = 1.dp.toPx())
        }
        // T277: each half takes half the width, so at a large font scale they wrap apart instead of running together.
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            BasicText("0  |  " + UnitFormat.elevation(lo.toDouble(), AppSettings.units) + " low", Modifier.weight(1f), style = TextStyle(color = Ink, fontSize = 10.sp))
            BasicText(UnitFormat.elevation(hi.toDouble(), AppSettings.units) + " high  |  " + UnitFormat.distance(total.toDouble(), AppSettings.units), Modifier.weight(1f), style = TextStyle(color = Ink, fontSize = 10.sp, textAlign = androidx.compose.ui.text.style.TextAlign.End))
        }
    }
}

/**
 * T260: a statistics line with the gaps the map bridges with a dashed line ("1 gap, 10 min", [gapText]) after it and the
 * help icon that says what the dash means; the line alone when there is no gap.
 */
@Composable
private fun GapStatsLine(stats: String, gapText: String?, size: Int) {
    if (gapText == null) {
        BasicText(stats, style = TextStyle(color = Ink, fontSize = size.sp))
        return
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        BasicText("$stats  $gapText", style = TextStyle(color = Ink, fontSize = size.sp), modifier = Modifier.weight(1f, fill = false))
        io.github.jasondorjeshort.dystopo.app.help.HelpIcon("tracks.gaps")
    }
}

/** T277: the profile panel's Close (the word the other cards use) and its spoken action. */
internal const val PROFILE_CLOSE = "Close"
internal const val PROFILE_CLOSE_ACTION = "Close the profile; the track stays on the map"

/** T422: about how wide the profile header's help, Zoom to track and Close are at font scale 1.0 (dp). */
internal const val HEADER_ACTIONS_DP = 230f

/** T422: a window shorter than this (dp) gets the profile's short chart. */
internal const val SHORT_WINDOW_DP = 480

/** T277: the profile panel's help: Zoom to track (T422), Close, the swipe and Back (ADR 0031: the owner's to adjust). */
internal val TRACK_PROFILE_HELP: List<io.github.jasondorjeshort.dystopo.app.help.HelpText> = listOf(
    io.github.jasondorjeshort.dystopo.app.help.HelpText("tracks.profile", "A track's profile", "The map, bottom: a track's profile", needs = "a track's profile open") {
        "The track's climb along its length. Zoom to track shows the whole track on the map again. Close at the right, a swipe down on " +
            "the panel or Back puts the profile away; the track stays on the map until you hide it in Tracks and routes."
    },
)

/** T260: what the dashed line means (ADR 0031: the owner's to adjust). */
internal val TRACK_GAPS_HELP: List<io.github.jasondorjeshort.dystopo.app.help.HelpText> = listOf(
    io.github.jasondorjeshort.dystopo.app.help.HelpText("tracks.gaps", "Gaps in a track", "The map, top right: Tracks, then the recording panel or a track's profile", needs = "a track with a gap", show = { TrackBar.open = true }) {
        "A dashed line joins two parts of a track where nothing was recorded for a while (no GPS fix, a pause, the app " +
            "stopped). It is straight, in the track's colour: the way taken there is not known. The figures give the gaps' " +
            "number and time; the distance leaves them out, and a GPX export keeps each part as its own segment."
    },
)

private fun duration(s: Double?): String {
    if (s == null) return ""
    val t = s.toLong()
    return String.format(Locale.US, "%d:%02d:%02d", t / 3600, t / 60 % 60, t % 60)
}

@Composable
private fun Chip(text: String, color: Color = Ink, onClick: () -> Unit) {
    BasicText(
        text,
        style = TextStyle(color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold),
        modifier = Modifier
            .background(color, RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp),
    )
}

/**
 * T203: the terrain estimate's chip under the top-right chips ([TerrainSource.display]): "Estimated position, about 80 m"
 * in the puck's blue while it estimates, "No position, last known 12 min ago" in grey after the give-up (the time redrawn
 * every 10 s); nothing otherwise. Not tappable: it says what the puck is.
 */
@Composable
private fun EstimateChip() {
    val d = TerrainSource.display ?: return
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    androidx.compose.runtime.LaunchedEffect(d) {
        while (true) {
            now = System.currentTimeMillis()
            kotlinx.coroutines.delay(10_000)
        }
    }
    val text = when (d.state) {
        io.github.jasondorjeshort.dystopo.nav.TerrainState.ESTIMATING -> d.spreadM?.let { TerrainText.estimating(it, AppSettings.units) }
        io.github.jasondorjeshort.dystopo.nav.TerrainState.GAVE_UP -> TerrainText.lost(now - d.atWallMs)
        else -> null
    } ?: return
    val lost = d.state == io.github.jasondorjeshort.dystopo.nav.TerrainState.GAVE_UP
    BasicText(
        text,
        style = TextStyle(color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold),
        modifier = Modifier
            .background(if (lost) Color(0xFF8F959E) else Color(0xFF1A66D9), RoundedCornerShape(16.dp))
            .padding(horizontal = 12.dp, vertical = 7.dp),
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

@Composable
private fun Panel(modifier: Modifier = Modifier, content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) { // T277: ColumnScope, for the chart's weight
    Column(modifier.background(Paper, RoundedCornerShape(8.dp)).padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        content()
    }
}

/**
 * T381: the track bar's column ([policy]): its chip row flowed by [io.github.jasondorjeshort.dystopo.ui.OverlayLayout.flowLines]
 * within the width the layout rule chose for it (the bar's limit `coreWidthPx`, `app/MapLayout.kt`; the column's whole
 * width before the rule's first answer), each line right-aligned and its chips centred on the line, and under the row what
 * hangs from it (the terrain estimate, the activity picker, the recording panel), right-aligned, [GAP_DP] apart, each
 * within the height the rule left (the bar's limit). What the rule reads of it ([itemsPx], [belowWidthPx], [fullPx],
 * [gapPx]) is measured here at each measure and does not depend on the width chosen, so the rule's answer cannot feed
 * back into what it reads. Plain fields, main thread (T146).
 */
internal object TrackRow {
    const val GAP_DP = 6

    /** The row's chips at their own sizes (px), in drawn order; empty before the first measure. */
    @Volatile var itemsPx: List<IntArray> = emptyList()
        private set

    /** The widest of what hangs under the row (px; 0 with nothing), the most width the row may take and the gap (px). */
    @Volatile var belowWidthPx = 0
        private set
    @Volatile var fullPx = 0
        private set
    @Volatile var gapPx = 0
        private set

    /** The row as drawn now: its height (px) and the width it was flowed within (px). */
    @Volatile var rowHeightPx = 0
        private set
    @Volatile var rowWidthPx = 0
        private set

    val policy = androidx.compose.ui.layout.MultiContentMeasurePolicy { (row, below), c ->
        val gap = GAP_DP.dp.roundToPx()
        val full = if (c.hasBoundedWidth) c.maxWidth else Int.MAX_VALUE
        val items = row.map { it.measure(androidx.compose.ui.unit.Constraints(maxWidth = full)) }
        val chosen = io.github.jasondorjeshort.dystopo.app.MapLayout.controls.lastRuled?.limits?.get("waypointAndTracks")?.coreWidthPx
        val w = (chosen ?: full).coerceIn(0, full)
        val lines = io.github.jasondorjeshort.dystopo.ui.OverlayLayout.flowLines(items.map { it.width.toFloat() }, w.toFloat(), gap.toFloat())
        val lineW = lines.map { l -> l.sumOf { items[it].width } + gap * (l.count() - 1) }
        val lineH = lines.map { l -> l.maxOf { items[it].height } }
        val rowH = lineH.sum() + gap * (lines.size - 1).coerceAtLeast(0)
        var room = if (c.hasBoundedHeight) c.maxHeight - rowH else Int.MAX_VALUE
        val under = below.map { m ->
            val maxH = if (room == Int.MAX_VALUE) androidx.compose.ui.unit.Constraints.Infinity else (room - gap).coerceAtLeast(0)
            m.measure(androidx.compose.ui.unit.Constraints(maxWidth = full, maxHeight = maxH)).also { p ->
                if (room != Int.MAX_VALUE) room -= gap + p.height
            }
        }
        val belowW = under.maxOfOrNull { it.width } ?: 0
        itemsPx = items.map { intArrayOf(it.width, it.height) }
        belowWidthPx = belowW
        fullPx = full
        gapPx = gap
        rowHeightPx = rowH
        rowWidthPx = w
        val width = c.constrainWidth(maxOf(lineW.maxOrNull() ?: 0, belowW))
        val height = c.constrainHeight(rowH + under.sumOf { gap + it.height })
        layout(width, height) {
            var y = 0
            for ((k, l) in lines.withIndex()) {
                var x = width - lineW[k]
                for (i in l) {
                    items[i].place(x, y + (lineH[k] - items[i].height) / 2)
                    x += items[i].width + gap
                }
                y += lineH[k] + gap
            }
            y = rowH
            for (p in under) {
                y += gap
                p.place(width - p.width, y)
                y += p.height
            }
        }
    }
}
