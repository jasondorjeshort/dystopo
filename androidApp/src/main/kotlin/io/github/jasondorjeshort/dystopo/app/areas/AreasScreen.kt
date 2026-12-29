package io.github.jasondorjeshort.dystopo.app.areas

import android.os.Handler
import android.os.Looper
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.jasondorjeshort.dystopo.app.AppSettings
import io.github.jasondorjeshort.dystopo.app.DystopoApp
import io.github.jasondorjeshort.dystopo.app.help.HelpIcon
import io.github.jasondorjeshort.dystopo.app.help.HelpText
import io.github.jasondorjeshort.dystopo.app.packs.FileAreas
import io.github.jasondorjeshort.dystopo.app.packs.MapFiles
import io.github.jasondorjeshort.dystopo.app.packs.PackManager
import io.github.jasondorjeshort.dystopo.areas.AreaOfInterest
import io.github.jasondorjeshort.dystopo.areas.AreaPoint
import io.github.jasondorjeshort.dystopo.areas.AreaShape
import io.github.jasondorjeshort.dystopo.areas.BlockKey
import io.github.jasondorjeshort.dystopo.areas.BlockState
import io.github.jasondorjeshort.dystopo.areas.PolygonRings
import io.github.jasondorjeshort.dystopo.areas.TripCorridor
import io.github.jasondorjeshort.dystopo.packs.PackBounds
import io.github.jasondorjeshort.dystopo.render.ContourUnits
import io.github.jasondorjeshort.dystopo.render.UnitFormat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.FillLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point
import org.maplibre.geojson.Polygon
import java.util.Locale
import kotlin.concurrent.thread

private val Ink = Color(0xFF2B2420)
private val Muted = Color(0xFF6B5A4A)
/** T136: opaque (it was 95%): the trip card under the sheet showed through it. */
private val Paper = Color(0xFFFFFCF5)
private val Link = Color(0xFF2C7BB6)
private val Teal = Color(0xFF00796B)

/**
 * T75: the areas on the device ("Offline areas", opened from the pack list or `POST /areas/ui?open=1`): each
 * with its kind, state, bytes on the device (and the estimate), coverage now, a pin toggle, Show (camera to it)
 * and Remove; the running corridor download's progress on top. While open, every area's outline is on the map
 * ([AreaOutlines]): a box as a rectangle, a corridor as a translucent band as wide as its buffer. Drawn over the
 * map by one line in MainActivity.
 *
 * T95: an area whose source has moved on to a newer version says [OLDER_NOTE] and offers Update (a download again
 * at the current version) instead of "Download again"; until then its tiles are served at the version they were
 * fetched at.
 *
 * T140 (ADR 0041): a polygon area's card says its size on the ground ([polygonLine]), a disc's its radius ([discLine]),
 * and its outline is the rings, filled; a record this build cannot read ([Areas.Record.opaque]) reads "Needs a newer app" with
 * the sentence and the raw reason behind its tap, Show on map and Remove only (T234).
 *
 * T151: an interrupted download (the app closed, the network stopped answering) is partial, so Retry shows at once, and
 * its card adds [resumeLine] ("Continues by itself", with the minutes during a backoff) while [ResumeCheck] will carry it on.
 * The coverage the sheet polls every 1.5 s is counted row by row ([Areas.coverage]).
 *
 * T221: a row keeps its name, kind, state and size; a tap on it opens its zooms and bounds ([areaDetailLines]). Remove leaves
 * the row where it is, reading "Removing" with no actions, until the tiles are gone.
 *
 * T234 (ADR 0056, B1a): the list is the one list of offline maps ([OfflineMapList]): every pack on the phone, however it
 * arrived, joined with the area records, the downloads and the removals, one row each ([MapRow]: a name, a state word, a
 * size; a tap opens the rest and the actions). `GET /areas/rows` reports it.
 *
 * T235 (ADR 0056 B1b): the list is drawn by the Offline maps screen (`packs/PacksScreen.kt`, full screen on opening) from the
 * parts here ([MapRow], [PickerButton], [CorridorWidthRow], [rowAction]); this overlay keeps the picker's card over the map and
 * the country list's sheet, both with T226's tap guard, and the outlines.
 */
@Composable
fun AreasOverlay() {
    AreasSheet() // T115: the help pop-up ([io.github.jasondorjeshort.dystopo.app.help.HelpHost]) moved to the end of MainActivity's MapScreen
}

@Composable
private fun AreasSheet() {
    val app = DystopoApp.instance
    val open = Areas.screenOpen
    LaunchedEffect(open) {
        app.map.mapView?.let { AreaOutlines.bind(it); PickerLayer.bind(it) }
        // T366: every map's outline by its level, read off the UI thread (the list's poll redraws them while it is up)
        if (open) withContext(Dispatchers.IO) { AreaOutlines.showAll(app) } else AreaOutlines.show(emptyList())
        if (!open && AreaPicker.mode != null) AreaPicker.close() // T142: closed from elsewhere (help, settings): the picker goes too
        if (!open) { Areas.removeAsk = null; Areas.updateAsk = null } // T576, T585
    }
    if (!open) return
    // T142: drawing, around a point and a country's summary are a card over the map; the country list is a sheet of its own.
    // T235 (ADR 0056 B1b): the list itself is the Offline maps screen's (`packs/PacksScreen.kt`), which `Areas.screenOpen` opens.
    val picker = AreaPicker.mode
    if (picker != null && picker != AreaPicker.Mode.Countries) {
        PickerCard()
        return
    }
    if (picker == AreaPicker.Mode.Countries) CountrySheet()
}

/** T142: the country list's sheet ([COUNTRY_SHEET] of the window), over the map; Back returns to the list it came from. */
@Composable
private fun CountrySheet() {
    val app = DystopoApp.instance
    var pinned by remember { mutableStateOf(0L) } // T142: the country rows' budget test (read here: the UI thread takes no lock)
    LaunchedEffect(Unit) {
        while (true) {
            pinned = withContext(Dispatchers.IO) { runCatching { Areas.budgetBytes() }.getOrDefault(0L) } // T421: the budget in use
            io.github.jasondorjeshort.dystopo.app.Foreground.delay(1500) // T150: paused in the background
        }
    }
    BackHandler { AreaPicker.close() }
    Box(Modifier.fillMaxSize()) {
        Column(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().fillMaxHeight(COUNTRY_SHEET)
                .background(Paper, RoundedCornerShape(topStart = 14.dp, topEnd = 14.dp))
                .pointerInput(Unit) { detectTapGestures { } } // T235 (T226's guard): a tap on its paper stays out of the map and the controls beneath
                .navigationBarsPadding().padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                BasicText(CHOOSE_COUNTRY, Modifier.weight(1f), style = TextStyle(color = Ink, fontSize = 20.sp, fontWeight = FontWeight.Bold))
                Action("Back") { AreaPicker.close() }
            }
            CountryListPane(pinned)
        }
    }
}

/**
 * T235 (ADR 0056 B1b): a tap on a row's action ([MapRow]) on the Offline maps screen: Storage opens it, anything else runs on a
 * worker ([runRowAction]); [removing] marks a Remove while it runs, and [done] is called on the UI thread after.
 */
internal fun rowAction(row: OfflineMapList.Row, action: String, inputs: OfflineMapList.Inputs?, removing: (String, Boolean) -> Unit, done: () -> Unit) {
    val app = DystopoApp.instance
    if (action == USE_ON_PHONE) { // T342: the row's switch
        val pack = row.pack ?: return
        thread(name = "dystopo-offline-map-off") {
            runCatching { PackManager.get(app).setOff(pack, row.off != true) }.exceptionOrNull()?.let { android.util.Log.w(Areas.TAG, "${row.id}: $action failed", it) }
            app.map.onMain { done() }
        }
        return
    }
    if (action == OfflineMapList.STORAGE) {
        Areas.screenOpen = false
        io.github.jasondorjeshort.dystopo.app.storage.StorageUi.visible = true
        return
    }
    if (action == OfflineMapList.REMOVE) removing(row.id, true)
    AreaPicker.editRefused = null // T575
    thread(name = "dystopo-offline-map-row") {
        val result = runCatching { runRowAction(row, action, inputs ?: OfflineMapList.Inputs(), app) }
        result.exceptionOrNull()?.let { android.util.Log.w(Areas.TAG, "${row.id}: $action failed", it) }
        app.map.onMain {
            if (action == OfflineMapList.REMOVE) removing(row.id, false)
            // T573a: the row stands as it did, so it cannot say why.
            result.exceptionOrNull()?.message?.takeIf { it == NOTHING_CHANGED }?.let { android.widget.Toast.makeText(app, it, android.widget.Toast.LENGTH_LONG).show() }
            done()
        }
    }
}

/** T235: the outlines of the rows a record does not draw: a pack with no record, by its bounds (west, south, east, north). */
internal fun packBoxes(rows: List<OfflineMapList.Row>): Map<String, List<Double>> =
    rows.filter { it.pack != null && it.recordId == null && it.bounds?.size == 4 }.associate { it.id to it.bounds!! }

/** T235: the list's title help ([AREAS_HELP]'s first text, kept beside it); the Offline maps screen places it after its title. */
@Composable
internal fun OfflineMapsHelpIcon() {
    HelpIcon("areas.offline") // T109
}

/** T130, T235: the list's line under the title, with the corridors' help ([AREAS_HELP]'s second text). */
@Composable
internal fun IntroLine() {
    Row(verticalAlignment = Alignment.CenterVertically) {
        BasicText(AREAS_INTRO, Modifier.weight(1f, fill = false), style = TextStyle(color = Muted, fontSize = 12.sp))
        HelpIcon("areas.corridor") // T109
    }
}

/** T142: a picker button of the list (outlined, so it reads as a way in rather than a map's action). */
@Composable
internal fun PickerButton(text: String, onClick: () -> Unit) {
    BasicText(
        text,
        style = TextStyle(color = Teal, fontSize = 14.sp, fontWeight = FontWeight.Bold),
        modifier = Modifier.border(1.5.dp, Teal, RoundedCornerShape(16.dp)).clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 6.dp),
    )
}

/**
 * T234 (ADR 0056, B1a): one row of the one list ([OfflineMapList.Row]): its name, its state word and its size; a tap opens what
 * it holds, whether it counts in the budget, its shape, zooms and bounds, where it came from, and its actions (Show on map,
 * Start here, Update, Retry, Keep on this phone or Allow clearing, Rename, Remove ...). Rename edits here; [onAction] runs the
 * rest ([runRowAction]). Replaces T75's area card, T91's pack note on it and T140's needs-newer card (the state word says it).
 * T361: the help icon of Start here ([START_HERE_HELP]) follows the action, or, on the map it chose, the line that says so;
 * T366: on the row that carries [startHelp] (the list's first open row with either), and the chosen map's line is never cut.
 * T366: under the name, a swatch in the outline's look and the level's name ([LevelSwatch]) before the size.
 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
internal fun MapRow(row: OfflineMapList.Row, open: Boolean, help: Boolean = false, startHelp: Boolean = false, onAction: (String) -> Unit) {
    var renaming by remember(row.id) { mutableStateOf<String?>(null) } // T142: the card's Rename
    Column(
        Modifier.fillMaxWidth().background(Color.White, RoundedCornerShape(8.dp)).clickable { Areas.toggleDetail(row.detailKey) }.padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        renaming?.let { t ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(Modifier.weight(1f).border(1.dp, Color(0xFFE2D8C6), RoundedCornerShape(6.dp)).padding(horizontal = 8.dp, vertical = 5.dp)) {
                    BasicTextField(t, { renaming = it }, singleLine = true, textStyle = TextStyle(color = Ink, fontSize = 15.sp), modifier = Modifier.fillMaxWidth())
                }
                val id = row.recordId
                Action("Save") { val n = t.trim(); renaming = null; if (n.isNotEmpty() && id != null) thread { runCatching { rename(id, n) } } }
            }
        }
        if (renaming == null) Row(verticalAlignment = Alignment.CenterVertically) {
            // T421: an app row's long title ("Seen from the Horizon view, 30 km around <place>") wraps, so the place shows
            BasicText(row.name, Modifier.weight(1f), style = TextStyle(color = Ink, fontSize = 15.sp, fontWeight = FontWeight.Bold), maxLines = if (row.section == OfflineMapList.Section.APP) 3 else 1, overflow = TextOverflow.Ellipsis)
            BasicText(if (open) " ▾" else " ▸", style = TextStyle(color = Muted, fontSize = 13.sp)) // T221: the row opens
        }
        Row(verticalAlignment = Alignment.CenterVertically) { // T366: the level's swatch and name, then the size
            row.level?.let { LevelSwatch(it); BasicText("${it.label} · ", style = TextStyle(color = Muted, fontSize = 12.sp)) }
            BasicText(row.sizeLine ?: OfflineMapList.sizeText(row.bytes), style = TextStyle(color = Muted, fontSize = 12.sp)) // T434: an offer's size to get
        }
        // T576: on a line of its own, so a longer one never squeezes the name
        row.stateLine?.let { BasicText(it, style = TextStyle(color = toneColor(row.tone), fontSize = 13.sp, fontWeight = FontWeight.Bold)) }
        // T342: "Use on this phone" on every map that opens, so whether it is used shows without opening the row.
        row.off?.let { off -> UseOnPhone(row.id, off, help) { onAction(USE_ON_PHONE) } }
        // T576: Remove's question in place of the row's lines and actions while it is asked
        val asks = row.recordId?.takeIf { open && it == Areas.removeAsk && OfflineMapList.asksBeforeRemove(row) }
        if (asks != null) RemoveAsk(asks, row.name, row.removeWarns) { onAction(OfflineMapList.REMOVE) }
        val updates = row.recordId?.takeIf { asks == null && open && it == Areas.updateAsk } // T585
        val update = row.actions.firstOrNull { it.startsWith(OfflineMapList.UPDATE_FROM) }
        if (updates != null && update != null) UpdateAsk(updates, row.name, update.removePrefix(OfflineMapList.UPDATE_FROM)) { onAction(update) }
        if (open && asks == null && (updates == null || update == null)) {
            for (line in row.detail) {
                if (line == OfflineMapList.STARTS_HERE) Row(verticalAlignment = Alignment.CenterVertically) { // T361; T366: never cut
                    BasicText(line, Modifier.weight(1f, fill = false), style = TextStyle(color = Muted, fontSize = 12.sp))
                    if (startHelp) HelpIcon("areas.startHere", flat = true) // [START_HERE_KEY]
                } else BasicText(line, style = TextStyle(color = Muted, fontSize = 12.sp), maxLines = 3, overflow = TextOverflow.Ellipsis)
            }
            androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                for (a in row.actions) when (a) {
                    OfflineMapList.RENAME -> Action(a) { renaming = row.name }
                    OfflineMapList.REMOVE -> Action(a, Color(0xFFD73027)) { if (OfflineMapList.asksBeforeRemove(row)) Areas.removeAsk = row.recordId else onAction(a) } // T576
                    OfflineMapList.DISMISS -> Action(a, Muted) { onAction(a) }
                    OfflineMapList.START_HERE -> Row(verticalAlignment = Alignment.CenterVertically) { // T361
                        Action(a) { onAction(a) }
                        if (startHelp) HelpIcon("areas.startHere", flat = true) // [START_HERE_KEY]
                    }
                    else -> Action(a) { if (a.startsWith(OfflineMapList.UPDATE_FROM)) Areas.updateAsk = row.recordId else onAction(a) } // T585
                }
            }
            AreaPicker.editRefused?.takeIf { it.first == row.id }?.let { (_, why) -> // T575
                BasicText(why, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, style = TextStyle(color = Color(0xFFB0302A), fontSize = 13.sp))
            }
        }
    }
}

// T576
/**
 * T576 (ADR 0089, ADR 0031): Remove's question on an area's row, with what it frees and what stays ([removeFigure], worked out off the UI thread,
 * once, and again when the list of areas changed, [figureFrom], or the blocks did, [followFigure]). The first figure is spoken, a later one only shown. Remove never waits for the figure. `POST /areas/ui?remove=<id>` asks it, for frames.
 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun RemoveAsk(id: String, name: String, warns: String?, onRemove: () -> Unit) {
    var line by remember(id) { mutableStateOf(RemoveFigure.WORKING) }
    var told by remember(id) { mutableStateOf(0) }
    val all = Areas.list
    LaunchedEffect(remember(all, id) { figureFrom(all, id) }) {
        val blocks = io.github.jasondorjeshort.dystopo.app.online.OnlineService.get().blocks
        followFigure({ blocks.changes }, {
            withContext(Dispatchers.IO) {
                runCatching { Areas.get(id)?.let { Areas.removeFigure(it).line } }.onFailure { android.util.Log.w(Areas.TAG, "$id: no figure", it) }.getOrNull() ?: RemoveFigure.UNKNOWN
            }
        }) { if (it != line) { line = it; told++ } }
    }
    Column(Modifier.fillMaxWidth().testTag("removeAsk:$id"), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        BasicText(RemoveFigure.question(name), style = TextStyle(color = Ink, fontSize = 14.sp, fontWeight = FontWeight.Bold))
        warns?.let { BasicText(it, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, style = TextStyle(color = Ink, fontSize = 13.sp)) } // T587
        BasicText(line, Modifier.semantics { if (told <= 1) liveRegion = LiveRegionMode.Polite }, style = TextStyle(color = Muted, fontSize = 13.sp))
        androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Action(OfflineMapList.REMOVE, Color(0xFFD73027)) { Areas.removeAsk = null; onRemove() }
            Action(CANCEL, Muted) { Areas.removeAsk = null }
        }
    }
}
// end T576

/** T585: the question of "Update from ..." on a file's area: what comes and what goes. `POST /areas/ui?updateFrom=<id>` asks it, for frames. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun UpdateAsk(id: String, name: String, source: String, onUpdate: () -> Unit) {
    val line = remember(id) { MapFiles.files.get(id)?.let { OfflineMapList.updateLoses(it, MapFiles.successorOf(it)) } } ?: return
    Column(Modifier.fillMaxWidth().testTag("updateAsk:$id"), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        BasicText(OfflineMapList.updateQuestion(name, source), style = TextStyle(color = Ink, fontSize = 14.sp, fontWeight = FontWeight.Bold))
        BasicText(line, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, style = TextStyle(color = Muted, fontSize = 13.sp))
        androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Action(OfflineMapList.UPDATE) { Areas.updateAsk = null; onUpdate() }
            Action(CANCEL, Muted) { Areas.updateAsk = null }
        }
    }
}

/**
 * T342: the row's switch, "Use on this phone", on by default; the whole line toggles it (a 48 dp target, role Switch). Off, the
 * line [OFF_LINE] follows. The switch shows the tapped state at once ([pending]) until the rows are read again. [help]: the
 * help icon ([USE_ON_PHONE_HELP]) on this row (the list's first switch only: one icon per key on a screen).
 */
@Composable
private fun UseOnPhone(id: String, off: Boolean, help: Boolean, onToggle: () -> Unit) {
    var pending by remember(id, off) { mutableStateOf<Boolean?>(null) }
    val on = !(pending ?: off)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Row(
            Modifier.weight(1f, fill = false).heightIn(min = 48.dp)
                .toggleable(value = on, role = androidx.compose.ui.semantics.Role.Switch) { pending = !it; onToggle() }
                .testTag("useOnPhone:$id"),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                Modifier.size(width = 40.dp, height = 22.dp).background(if (on) Teal else Color(0xFFD8CEBE), RoundedCornerShape(11.dp)).padding(3.dp),
                contentAlignment = if (on) Alignment.CenterEnd else Alignment.CenterStart,
            ) { Box(Modifier.size(16.dp).background(Color.White, CircleShape)) }
            BasicText(USE_ON_PHONE, style = TextStyle(color = Ink, fontSize = 14.sp))
        }
        if (help) HelpIcon("areas.useOnPhone") // [USE_ON_PHONE_KEY]
    }
    if (!on) BasicText(OFF_LINE, style = TextStyle(color = Color(0xFF8A5A00), fontSize = 12.sp))
}

/**
 * T366: a level's swatch, a short stretch of its outline (colour, width and dash as the map draws it, on the paper-coloured
 * casing) in the palette of the map's style; the Offline maps rows and the picker card's key. Decorative: the name beside it says it.
 */
@Composable
internal fun LevelSwatch(level: DetailOutline.Level, night: Boolean = AppSettings.mapOptions.night) = LookSwatch(DetailOutline.look(level, night), night)

/** T575: the same of any look. */
@Composable
internal fun LookSwatch(look: DetailOutline.Look, night: Boolean) {
    val colour = Color(android.graphics.Color.parseColor(look.colour))
    val paper = Color(android.graphics.Color.parseColor(DetailOutline.paper(night)))
    androidx.compose.foundation.Canvas(Modifier.padding(end = 6.dp).size(width = 28.dp, height = 12.dp).background(paper, RoundedCornerShape(3.dp))) {
        val w = look.width.dp.toPx()
        val y = size.height / 2
        val cap = if (look.dots) androidx.compose.ui.graphics.StrokeCap.Round else androidx.compose.ui.graphics.StrokeCap.Butt
        val effect = look.dash?.let { d -> androidx.compose.ui.graphics.PathEffect.dashPathEffect(d.map { (it * w).coerceAtLeast(0.01f) }.toFloatArray()) }
        if (look.fill > 0f) drawRect(colour.copy(alpha = look.fill), size = size)
        if (look.width > 0f) drawLine(colour, androidx.compose.ui.geometry.Offset(3.dp.toPx(), y), androidx.compose.ui.geometry.Offset(size.width - 3.dp.toPx(), y), strokeWidth = w, cap = cap, pathEffect = effect)
    }
}

/** T234: a state word's colour by its tone. */
private fun toneColor(t: OfflineMapList.Tone): Color = when (t) {
    OfflineMapList.Tone.BUSY -> Teal
    OfflineMapList.Tone.BAD -> Color(0xFFB0302A)
    OfflineMapList.Tone.GOOD -> Teal
    OfflineMapList.Tone.PLAIN -> Muted
}

/**
 * T234: the inputs of the one list ([OfflineMapList.rows]), read off the UI thread by the sheet's 1.5 s poll and `GET /areas/rows`:
 * the packs ([PackManager.list], cached by size and time), the records, the downloads, the region job, the tile area job, the
 * catalog held ([io.github.jasondorjeshort.dystopo.app.packs.PackCatalogClient.rows], which fetches nothing), and the coverage of
 * the records with no pack only (a pack-backed record's is a find over the same list). T618: what of that is counted is waited for only with [wait]; without
 * it the rows of the areas that nobody has counted yet say so ([OfflineMapList.Inputs.counting]). [quick]: from the records alone, all of them as not counted.
 */
internal fun offlineMapInputs(app: DystopoApp = DystopoApp.instance, t: SheetTimes.Parts = SheetTimes.Parts(), wait: Boolean = true, quick: Boolean = false): OfflineMapList.Inputs {
    val manager = PackManager.get(app)
    val now = System.currentTimeMillis()
    val records = Areas.all()
    val packs = t.of("packs") { manager.list() }.map { l ->
        val i = l.info
        OfflineMapList.Pack(
            i.name, i.bytes, i.usable, i.dem != null, i.vector != null, i.bounds?.toList(), i.minZoom, i.maxZoom, i.attribution,
            listOfNotNull(l.files.dem, l.files.vector).maxOfOrNull { it.lastModified() } ?: 0L, l.errors,
            vectorMaxZoom = i.vector?.maxZoom, demMaxZoom = i.dem?.maxZoom, // T366: its level
        )
    }
    val service = io.github.jasondorjeshort.dystopo.app.online.OnlineService.get(app)
    if (wait && !quick) t.of("count") { AreaCounts.countAll(records) } // T618
    val known = t.of("known") { AreaCounts.Look().let { look -> records.filter(AreaCounts::counts).associate { it.id to if (quick) null else look.known(it) } } }
    val counting = known.filterValues { it == null }.keys
    val counted = known.mapNotNull { (id, c) -> c?.let { id to it.coverage } }.toMap()
    val standings = known.mapNotNull { (id, c) -> c?.standing?.let { id to it } }.toMap() // T573a
    val older = records.associate { it.id to (outdatedBy(standings[it.id]) ?: Areas.older(it)) }
    // T413: an area behind only in its elevation, with no elevation update under way (counted from the coverage just read)
    // T416: and, while the index is built, one an earlier whole-area run stopped (its vector tiles counted when its Update starts)
    val indexing = !service.cache.ready
    val behind = t.of("behind") { records.filter { r ->
        r.id !in counting && !AreaDownload.updatingElevation(r.id) &&
            (AreaDownload.elevationOnly(r, counted[r.id], older = older[r.id]) || behindWhileCounting(r, older[r.id], indexing))
    }.map { it.id }.toSet() }
    val tidying = records.map { it.id }.filterTo(HashSet()) { io.github.jasondorjeshort.dystopo.app.blocks.BlockMigration.pending(it) } // T573a
    val (queued, cut) = OfflineMapList.waits(AreaDownload.queued, records, tidying)
    return OfflineMapList.Inputs(
        packs = packs, records = records, removals = Areas.removals,
        coverage = counted.mapValues { (_, c) -> (c["share"] as? Number)?.toDouble() } +
            records.filter { it.id in counted && !it.isWhole && it.raise == null && !Areas.peakNames(it) }.associate { it.id to known[it.id]?.saved }, // T573b
        counting = counting, // T618
        jobs = manager.downloads.snapshot().mapNotNull { OfflineMapList.Job.of(it) },
        regionJob = runCatching { OfflineMapList.RegionJob.of(service.region.json(), now) }.getOrNull(),
        areaJob = areaJobNow(),
        queued = TripCorridors.queued,
        catalog = runCatching { t.of("catalog") { manager.catalogClient.rows() } }.getOrDefault(emptyList()).associate { it.pack.name to it.status },
        older = records.mapNotNull { r -> if (older[r.id].isNullOrEmpty()) null else r.id to Areas.fromOtherSource(r) }.toMap(),
        active = manager.activeName(), units = AppSettings.units, now = now,
        indexing = indexing, // T242
        off = manager.offNames(), // T342
        lowerings = Areas.lowerings, // T386
        raiseBytes = records.filter { it.raise != null }.associate { r -> r.id to (Areas.raiseManifest(r.id)?.bytes ?: 0L) }, // T386
        areaQueued = queued, areaCut = cut, tidying = tidying, opensAt = AreaLoop.opensAt, stopped = AreaLoop.isStopped, trouble = AreaLoop.trouble, // T406, T573a
        elevationBehind = behind, // T413
        trip = AheadPrefetch.held(), // T421
        worldBytes = io.github.jasondorjeshort.dystopo.app.firstrun.WorldOverview.storedBytes(app.filesDir).takeIf { it > 0 }, // T421
        peakBytes = t.of("peakBytes") { Areas.peakBytes() }.orEmpty(), // T421b: each sky read's row by what its pins hold
        routesNearEnds = if (quick) emptySet() else t.of("routesNearEnds") { records.filter { it.pack == null && it.opaque == null && io.github.jasondorjeshort.dystopo.app.search.AreaTiles.keptAsTiles(it) && !RoadsRows.routingOnly(it) && io.github.jasondorjeshort.dystopo.app.routing.AreaRouting.nearEndsOnly(it) }.map { it.id }.toSet() }, // T432
        // T434: the roads rows (those being removed too) and the countries an area touches without one
        roads = RoadsRows.rows(records + Areas.removals.map { it.record }).associate { (r, c) -> r.id to c.name },
        roadsOffers = if (quick) emptyList() else runCatching { t.of("roadsOffers") { RoadsRows.offers(records) } }.getOrDefault(emptyList()),
        refreshDays = AutoRefresh.waiting(), // T443d: "Updating over about N days" with Update now
        routeBuilds = if (quick) emptyMap() else t.of("routeBuilds") { io.github.jasondorjeshort.dystopo.app.settings.BackgroundWorkState.rowRoutes(app, records) }, // T473; T478: every held area's routes state
        byItself = continuesByItself(android.os.Build.VERSION.SDK_INT, DownloadJobService.heldBy(app) != null), // T508
        standings = standings, // T573a
        uncounted = known.filterValues { it?.failed == true }.keys, // T618
        ofTrips = t.of("trips") { records.filter(Areas::isTrips).associate { it.id to Areas.tripsFor(it) } }, // T573c
        files = MapFiles.progress().let { p -> MapFiles.files.all().associate { it.id to OfflineMapList.FileRow(it, p?.takeIf { (id, _) -> id == it.id }?.second) } }, updateFrom = MapFiles.sourceName(), // T585
        unreadableFiles = MapFiles.files.unreadable.toSet(), // T587
        public = service.fetcher?.server == io.github.jasondorjeshort.dystopo.app.online.DirectSources.SERVER, // T573b
    )
}

/** The download that runs now, or ran last. T618: one that got everything runs until all is written of it: till then its row would say that the area is being counted. */
internal fun areaJobNow(): OfflineMapList.AreaJob? =
    AreaDownload.job?.let { j -> OfflineMapList.AreaJob(j.id, j.running || j.state == "done" && !j.handedOn, (j.json()["percent"] as? Number)?.toDouble(), j.isNew, wasDone = j.stateBefore == "done", saved = j.standing?.saved) }

/**
 * T234: [action] on [row] as its tap does, on the caller's thread (never the UI thread: the deletes take as long as they take):
 * the sheet's taps and `POST /areas/rows/action`. Remove follows [OfflineMapList.removePlan]; Storage and Rename are the sheet's
 * own (the route answers Storage by opening it, and Rename is `POST /areas/{id}/rename`).
 */
internal fun runRowAction(row: OfflineMapList.Row, action: String, inputs: OfflineMapList.Inputs, app: DystopoApp = DystopoApp.instance): Map<String, Any?> {
    require(action in row.actions) { "${row.id} offers ${row.actions}, not '$action'" }
    val manager = PackManager.get(app)
    val region = io.github.jasondorjeshort.dystopo.app.online.OnlineService.get(app).region
    val p = row.pack
    fun record() = row.recordId?.let { Areas.get(it) } ?: throw NoSuchElementException("no area for ${row.id}")
    fun hasJob(name: String) = manager.downloads.job(name)?.state.let { it == "queued" || it == "running" || it == "paused" || it == "failed" }
    return when (action) {
        OfflineMapList.SHOW_ON_MAP -> {
            val b = row.bounds ?: throw IllegalStateException("${row.id} has no bounds")
            // T235 (ADR 0056): the list drops to its lower height, the map above it fitted to the row, and "Full list" goes back.
            app.map.onMain { io.github.jasondorjeshort.dystopo.app.packs.PacksUi.lowered = true }
            linkedMapOf("camera" to io.github.jasondorjeshort.dystopo.app.packs.fitAbove(PackBounds(b[0], b[1], b[2], b[3])))
        }
        // T361: the list stays open and the camera stays; the app opens on this map next time (the open view's pack candidate).
        OfflineMapList.START_HERE -> manager.activate(p ?: throw IllegalStateException("${row.id} is not a pack"), moveCamera = false)
            .also { io.github.jasondorjeshort.dystopo.app.PackView.activated(p) }
        // T406: an area's Update, Download again and Retry wait behind another area's download instead of failing
        OfflineMapList.UPDATE -> if (p != null) manager.catalogClient.update(p).json() else AreaDownload.startOrQueue(record())
        OfflineMapList.DOWNLOAD_AGAIN -> AreaDownload.startOrQueue(record())
        OfflineMapList.UPDATE_NOW -> AreaDownload.startOrQueue(record()) // T443d: a tap finishes the automatic refresh at once, uncounted
        OfflineMapList.RETRY, OfflineMapList.RESUME_NOW -> when {
            p == null -> AreaDownload.startOrQueue(record())
            hasJob(p) -> manager.downloads.retry(p).json()
            else -> region.retry()
        }
        OfflineMapList.DISMISS -> linkedMapOf("area" to Areas.dismiss(record().id)?.json())
        OfflineMapList.BUILD_ROUTES -> DownloadWorker.buildFromRow(record()) // T473
        OfflineMapList.KEEP, OfflineMapList.ALLOW_CLEARING -> TripCorridors.userPin(record().id, action == OfflineMapList.KEEP).json()
        OfflineMapList.STORAGE -> {
            app.map.onMain { Areas.screenOpen = false; io.github.jasondorjeshort.dystopo.app.storage.StorageUi.visible = true }
            linkedMapOf("storage" to true)
        }
        // T386: Start begins a raise that waits.
        OfflineMapList.START -> AreaDownload.startRaise(record().id)
        OfflineMapList.EDIT_SHAPE -> try { // T575: why not is said on the row
            AreaPicker.editRefused = null
            if (row.recordId == null) throw IllegalStateException(EDIT_PACK)
            AreaPicker.startEdit(record().id)
            linkedMapOf("editing" to row.recordId)
        } catch (e: RuntimeException) {
            AreaPicker.editRefused = row.id to e.message.orEmpty()
            throw e
        }
        OfflineMapList.REMOVE -> {
            val plan = OfflineMapList.removePlan(row, inputs) ?: throw IllegalStateException("${row.id} offers no Remove")
            val out = linkedMapOf<String, Any?>("plan" to plan.toString())
            plan.cancelArea?.let { id -> out["areaStopped"] = AreaDownload.unqueue(id) || AreaDownload.cancel(id) } // T406: the area stays
            plan.tripRemove?.let { out["area"] = TripCorridors.userRemove(it) }
            plan.cancelJob?.let { out["jobCancelled"] = manager.downloads.cancel(it) }
            if (plan.cancelRegion) out["region"] = region.cancel()
            out["records"] = plan.records.mapNotNull { id -> Areas.get(id)?.let { Areas.remove(it.id) } }
            plan.deletePack?.let { name -> if (manager.find(name) != null || hasJob(name)) out["pack"] = manager.delete(name) }
            plan.dismissRegion?.let { region.dismiss(it) }
            out
        }
        // T464 (ADR 0074's amendment): Continue goes on from where the limit of one tap stopped it, as a new download
        else -> if (action.startsWith(OfflineMapList.CONTINUE)) AreaDownload.startOrQueue(record())
            else if (action.startsWith(OfflineMapList.UPDATE_FROM)) MapFiles.update(record().id) // T585
            // T434 (ADR 0073): a roads row offered: Get records it and starts it (queued behind a download running)
            else if (action.startsWith(OfflineMapList.ROADS_GET) && row.id.startsWith(OfflineMapList.ROADS_OFFER)) RoadsRows.get(row.id.removePrefix(OfflineMapList.ROADS_OFFER))
            else throw IllegalArgumentException("'$action' is the sheet's own (Rename: POST /areas/{id}/rename)")
    }
}

/**
 * T221: a removing row's state: "Removing" until the tiles are counted (and for an area with none to count, a pack), then
 * "Removing: 1,200 of 4,000 tiles". Pure, tested.
 */
internal fun removingLine(done: Int, total: Int?): String = when {
    total == null || total == 0 -> "Removing"
    else -> String.format(Locale.US, "Removing: %,d of %,d %s", done, total, if (total == 1) "tile" else "tiles")
}

/**
 * T221: the rows in order: [records] as they are, each of the [removals] (out of the list by then) back where it was by the
 * time it was made, so a row that stays does not jump. Pure, tested.
 */
internal fun rowsInPlace(records: List<Areas.Record>, removals: List<Areas.Removal>): List<Any> {
    val rows = ArrayList<Any>(records)
    for (x in removals) {
        val at = rows.indexOfFirst { row -> (if (row is Areas.Removal) row.record.createdAt else (row as Areas.Record).createdAt) > x.record.createdAt }
        if (at < 0) rows += x else rows.add(at, x)
    }
    return rows
}

/**
 * T140 (ADR 0041 §4): a disc's card line, "Within 5 km of a point" or "Within 3 mi of a point" in the units setting: a
 * whole number of kilometres or miles (the presets) without decimals, else [UnitFormat.distance]. Pure, tested.
 */
internal fun discLine(radiusM: Double, units: ContourUnits): String {
    val (per, unit) = if (units == ContourUnits.FEET) 1609.344 to "mi" else 1000.0 to "km"
    val v = radiusM / per
    val text = if (v >= 1 && kotlin.math.abs(v - Math.round(v)) < 0.01) "${Math.round(v)} $unit" else UnitFormat.distance(radiusM, units)
    return "Within $text of a point"
}

/** T140: a polygon area's card line, "Area of 12.7 km²" or "Area of 4.9 sq mi" in the units setting. Pure, tested. */
internal fun polygonLine(areaM2: Double, units: ContourUnits): String {
    val (v, unit) = if (units == ContourUnits.FEET) areaM2 / 2_589_988.110336 to "sq mi" else areaM2 / 1e6 to "km²"
    val n = if (v >= 100) String.format(Locale.US, "%,.0f", v) else String.format(Locale.US, "%.1f", v)
    return "Area of $n $unit"
}

/** T142: the country list's sheet (taller: the map above it shows nothing the list needs). */
private const val COUNTRY_SHEET = 0.8f

/** T142 (ADR 0041 §5, "renamable"): an area's new name, in its record and its area (the id stays: it is the geometry's). */
fun rename(id: String, name: String): Areas.Record {
    val n = name.trim()
    require(n.isNotEmpty()) { "a name is needed" }
    return Areas.update(Areas.get(id)?.id ?: throw NoSuchElementException("no area '$id'")) { it.copy(name = n, area = it.area.withName(n)) }!!.also { if (FileAreas.isMount(it.pack)) MapFiles.rename(it.id, n) }
}

/** T95: an area whose source serves a newer version than its tiles were fetched at. */
internal const val OLDER_NOTE = "Older than the source. Update downloads the newer data."

/** T106: an area fetched from another source than the one set now (the map does not read its tiles any more). */
internal const val OTHER_SOURCE_NOTE = "Downloaded from another source. Update downloads it from the one set now."

/**
 * T106 (a T95 follow-up): the area card's corridor line in the units setting, "Corridor 12.4 km, 500 m each side" or
 * "Corridor 7.7 mi, 1640 ft each side" ([UnitFormat.distance]; it was metric whatever the setting). Pure, tested.
 */
internal fun corridorLine(lengthM: Double, bufferM: Double, units: ContourUnits, trip: Boolean = false): String =
    (if (trip) "Trip corridor " else "Corridor ") + "${UnitFormat.distance(lengthM, units)}, ${UnitFormat.distance(bufferM, units)} each side"

/** T130: the sheet's line under the title. */
internal const val AREAS_INTRO = "Saved maps stay on this phone until you remove them. Every trip keeps the map along its route here."

/** T130: the width row's label, and a width chip's text ([TripCorridor.WIDTH_CHOICES_M]; 0 is Off) in the units setting. Pure, tested. */
internal const val CORRIDOR_WIDTH_LABEL = "Download each trip's map:"
internal fun corridorWidthChip(m: Int, units: ContourUnits): String = if (m == 0) "Off" else UnitFormat.distance(m.toDouble(), units)

/** T136: applies settings the sheet changed as `POST /settings` does (validated, saved, synced). */
private fun settingsApply(params: Map<String, Any?>) {
    val parsed = io.github.jasondorjeshort.dystopo.app.SettingsRoutes.parse(params, AppSettings.units) as? io.github.jasondorjeshort.dystopo.app.SettingsRoutes.Parsed.Ok ?: return
    io.github.jasondorjeshort.dystopo.app.SettingsRoutes(DystopoApp.instance).apply(parsed)
}

/** T130: the trip corridor's width, each side of the route ([TripCorridors.applyWidth]; `POST /settings?tripCorridorM=`). */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
internal fun CorridorWidthRow() {
    var width by remember(io.github.jasondorjeshort.dystopo.app.SettingsUi.revision) { mutableStateOf(AppSettings.tripCorridorM) } // T136: a synced width shows
    val units = AppSettings.units
    androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        BasicText(CORRIDOR_WIDTH_LABEL, Modifier.padding(vertical = 4.dp), style = TextStyle(color = Ink, fontSize = 13.sp, fontWeight = FontWeight.Bold))
        for (m in (TripCorridor.WIDTH_CHOICES_M + width).distinct().sorted()) {
            val on = m == width
            BasicText(
                corridorWidthChip(m, units),
                style = TextStyle(color = if (on) Color.White else Ink, fontSize = 13.sp, fontWeight = FontWeight.Bold),
                modifier = Modifier.background(if (on) Teal else Color.Transparent, RoundedCornerShape(12.dp)).clickable {
                    width = m
                    thread { settingsApply(mapOf("tripCorridorM" to m)) } // T136: through the settings, so it syncs
                }.padding(horizontal = 9.dp, vertical = 4.dp),
            )
        }
        BasicText(if (width == 0) "" else "each side", Modifier.padding(vertical = 4.dp), style = TextStyle(color = Muted, fontSize = 12.sp))
    }
}

/**
 * T109: the help pop-ups of the sheet's header and its first line, by the key each [HelpIcon] names; a control removed
 * here takes its text with it. `POST /help/open` opens the sheet. The budget and the corridor width are read when the
 * pop-up opens: the pinned budget as set, the corridor in the units setting ([UnitFormat.distance]).
 */
/** T342 (R2 in docs/TASKS.md; ADR 0031: listed for the owner): the row's switch, its line when off, and its help. */
internal const val USE_ON_PHONE = "Use on this phone"
internal const val OFF_LINE = "Off: not used. Still stored, still counts toward the limit."
internal const val USE_ON_PHONE_KEY = "areas.useOnPhone"
internal val USE_ON_PHONE_HELP: List<HelpText> = listOf(
    HelpText("areas.useOnPhone", USE_ON_PHONE, "${io.github.jasondorjeshort.dystopo.app.firstrun.Screens.OFFLINE_MAPS}, a map's row", show = { Areas.screenOpen = true }) {
        "Turn off to stop the app using this map without deleting it. You can turn it on again at any time."
    },
)

/**
 * T361 (ADR 0066, ADR 0031: listed for the owner): the help of a map's Start here, by what a user notices since depth comes
 * first (T354): where the app opens, the contours made ready first, and the map shown between two of equal detail.
 */
internal const val START_HERE_KEY = "areas.startHere"
internal val START_HERE_HELP: List<HelpText> = listOf(
    HelpText("areas.startHere", OfflineMapList.START_HERE, "${io.github.jasondorjeshort.dystopo.app.firstrun.Screens.OFFLINE_MAPS}, a map's row", show = { Areas.screenOpen = true }) {
        "The app opens on the map you start here, and its contour lines are made ready first. Where two maps cover a place " +
            "in the same detail, this one is shown. Where another map is more detailed, that one is shown, whichever map you start here."
    },
)

internal val AREAS_HELP: List<HelpText> = run {
    val show = { Areas.screenOpen = true }
    listOf(
        HelpText("areas.offline", io.github.jasondorjeshort.dystopo.app.firstrun.Screens.OFFLINE_MAPS, "${io.github.jasondorjeshort.dystopo.app.firstrun.Screens.OFFLINE_MAPS} (${io.github.jasondorjeshort.dystopo.app.firstrun.Screens.SETTINGS} › ${io.github.jasondorjeshort.dystopo.app.firstrun.Screens.DATA_AND_STORAGE}, or the chip on the map)", show = show) {
            "Offline maps keep the map on this phone for use with no signal. A map from your server or a file, or one that reads " +
                "Never cleared, stays until you remove it. A drawn area, a country or a trip's map counts in a budget of " +
                "${io.github.jasondorjeshort.dystopo.app.storage.Storage.sizeLabel(AppSettings.pinnedCacheMb)}, set in ${io.github.jasondorjeshort.dystopo.app.firstrun.Screens.SETTINGS} › ${io.github.jasondorjeshort.dystopo.app.firstrun.Screens.STORAGE}; one that reads May be cleared goes first when space runs short."
        },
        HelpText("areas.corridor", "Corridors", "${io.github.jasondorjeshort.dystopo.app.firstrun.Screens.OFFLINE_MAPS}, the line under the title", show = show) { units ->
            corridorHelp(AppSettings.tripCorridorM, units)
        },
    ) + START_HERE_HELP // T361
}

/**
 * T130: the corridors' help text: every trip keeps the map within the width each side (or, off, only the trips you keep by
 * hand), counted in the budget; Remove lets it go. In the units setting. Pure, tested. T235: in ADR 0056's words, naming no
 * button of the trip card (B2 renames them).
 */
internal fun corridorHelp(widthM: Int, units: ContourUnits): String {
    val w = UnitFormat.distance((if (widthM > 0) widthM else TripCorridor.DEFAULT_WIDTH_M).toDouble(), units)
    val head = if (widthM > 0) "Every trip downloads the map within $w each side of its route; editing the trip updates it, deleting it frees it."
    else "Trips do not download their map on their own; a trip's card can download the map within $w each side."
    return "$head It counts in the offline maps' budget, and the trip says when it does not fit. Remove it on the trip's card or here to let it go."
}

/** T91: why a pack-backed area has no Pin or Unpin (also the 409 of `POST /areas/{id}/pin?on=0`). T235: in ADR 0056's words. */
internal const val PACK_NOTE = "This offline map is never cleared, so it has no Keep on this phone; it stays until you remove it."

@Composable
private fun Action(text: String, color: Color = Link, onClick: () -> Unit) {
    BasicText(text, style = TextStyle(color = color, fontSize = 13.sp, fontWeight = FontWeight.Bold), modifier = Modifier.clickable(onClick = onClick).padding(vertical = 4.dp))
}

/**
 * The offline maps' outlines on the map while the Areas sheet (the Offline maps screen, or a picker card) is open: a box as a
 * rectangle; a corridor by the outline of its band, as wide as its buffer on the ground; a polygon by its rings. Survives style
 * reloads (re-added when a style finishes loading).
 *
 * T366 (finding 2026-11-23-outline-colours-by-map-detail): each outline is drawn by its map's level ([DetailOutline]: the
 * colour, width and dash of its detail, by day or by night as the map's style is, a map that is off grey and dotted), on a
 * paper-coloured casing, with no fill (stacked fills darkened where maps overlap; the area being drawn, [PickerLayer], is the
 * only filled shape). One casing and one line layer per level, coarse first and the finest on top (a map not used under all),
 * so where two edges coincide the finer covers the coarser. A label rides each outline: the level's name and the map's where
 * it fits, else the level's name alone, the finest placed first where labels collide. [levelsIn] gives the picker's key.
 *
 * T576: the squares of an area that could not be fetched ([heldSquares]) are tinted under the outlines; a tap on one opens the area's row,
 * where Retry is.
 */
object AreaOutlines {
    private const val SOURCE = "dystopo-areas"
    private const val HELD = "dystopo-areas-held"
    private const val HELD_LINE = "dystopo-areas-held-line"
    private const val LABEL = "dystopo-areas-label"
    private const val LABEL_SHORT = "dystopo-areas-label-short"
    private fun casingId(l: DetailOutline.Level) = "dystopo-areas-casing-${l.key}"
    private fun lineId(l: DetailOutline.Level) = "dystopo-areas-line-${l.key}"

    /** The saved levels, in drawing order: a map not used first, then coarse to fine. */
    private val DRAWN = DetailOutline.Level.values().filter { it != DetailOutline.Level.DRAFT }.sortedBy { it.order }
    private val main = Handler(Looper.getMainLooper())
    private var view: MapView? = null
    private val styleListener = MapView.OnDidFinishLoadingStyleListener { install() }
    @Volatile private var data: FeatureCollection = FeatureCollection.fromFeatures(emptyList())
    // T576
    @Volatile private var heldData: FeatureCollection = FeatureCollection.fromFeatures(emptyList())
    private var clickMap: MapLibreMap? = null
    private val click = MapLibreMap.OnMapClickListener { p -> openHeld(p) }
    // end T576
    @Volatile var features = 0
        private set

    /** T366: the palette the layers were last given (null: not styled yet), and the shapes drawn now with their level and box. */
    @Volatile private var styledNight: Boolean? = null
    @Volatile private var shapes: List<Pair<DetailOutline.Level, PackBounds>> = emptyList()

    fun bind(mapView: MapView) {
        if (view === mapView) return
        view?.removeOnDidFinishLoadingStyleListener(styleListener)
        view = mapView
        styledNight = null
        mapView.addOnDidFinishLoadingStyleListener(styleListener)
        clickMap?.removeOnMapClickListener(click)
        mapView.getMapAsync { map -> if (view === mapView) { map.addOnMapClickListener(click); clickMap = map } } // T576
        install()
    }

    /** T576: a tap on a square that could not be fetched opens its area's row in the list; not while a card of the picker is up. */
    private fun openHeld(p: org.maplibre.android.geometry.LatLng): Boolean {
        val map = clickMap ?: return false
        if (heldData.features().isNullOrEmpty() || AreaPicker.mode != null) return false
        val id = runCatching { map.queryRenderedFeatures(map.projection.toScreenLocation(p), HELD) }.getOrNull()?.firstOrNull()?.getStringProperty("id") ?: return false
        Areas.detailOpen = Areas.detailOpen + id
        Areas.rowWanted = id
        Areas.screenOpen = true
        return true
    }

    /** T136: the ids drawn now (empty while the sheet is closed). */
    @Volatile private var drawn: Set<String> = emptySet()

    /** T235: the boxes of packs with no record drawn now ([packBoxes]: row id to west, south, east, north). */
    @Volatile var boxes = 0
        private set

    /**
     * Every outline of [records] and of [rows]' packs with no record ([packBoxes]), each by its row's level ([OfflineMapList.Row.level]:
     * a record by the row that shows it, the pack's row for a record naming a pack; a record with no row by its own zooms).
     */
    fun show(records: List<Areas.Record>, rows: List<OfflineMapList.Row> = emptyList(), held: Map<String, List<PackBounds>> = emptyMap()) {
        heldData = FeatureCollection.fromFeatures(held.flatMap { (id, boxes) -> // T576
            boxes.map { b ->
                val ring = listOf(b.minLon to b.minLat, b.maxLon to b.minLat, b.maxLon to b.maxLat, b.minLon to b.maxLat, b.minLon to b.minLat)
                Feature.fromGeometry(Polygon.fromLngLats(listOf(ring.map { (x, y) -> Point.fromLngLat(x, y) }))).apply { addStringProperty("id", id) }
            }
        })
        drawn = records.map { it.id }.toSet()
        val fs = ArrayList<Feature>()
        val kept = ArrayList<Pair<DetailOutline.Level, PackBounds>>()
        fun edge(points: List<Point>, id: String, level: DetailOutline.Level, name: String) {
            fs += Feature.fromGeometry(LineString.fromLngLats(points)).apply {
                addStringProperty("kind", "line"); addStringProperty("id", id); addStringProperty("level", level.key)
                addStringProperty("label", level.label); addStringProperty("labelLong", DetailOutline.longLabel(level, name))
                addNumberProperty("sort", 10 - level.order) // the finest placed first
            }
        }
        val boxRows = packBoxes(rows)
        for ((id, b) in boxRows) { // T235 (ADR 0056): a pack with no record is outlined by its bounds, as a box area is
            val row = rows.first { it.id == id }
            val level = row.level ?: DetailOutline.Level.LOW
            val ring = listOf(
                Point.fromLngLat(b[0], b[1]), Point.fromLngLat(b[2], b[1]), Point.fromLngLat(b[2], b[3]),
                Point.fromLngLat(b[0], b[3]), Point.fromLngLat(b[0], b[1]),
            )
            edge(ring, id, level, row.name)
            kept += level to PackBounds(b[0], b[1], b[2], b[3])
        }
        boxes = boxRows.size
        for (r in records) {
            val row = rows.firstOrNull { it.recordId == r.id } ?: r.pack?.let { p -> rows.firstOrNull { it.pack == p } }
            val level = row?.level ?: OfflineMapList.recordLevel(r)
            val name = row?.name ?: r.name
            when (val s = r.area.shape) {
                is AreaShape.Box -> edge(
                    listOf(
                        Point.fromLngLat(s.west, s.south), Point.fromLngLat(s.east, s.south), Point.fromLngLat(s.east, s.north),
                        Point.fromLngLat(s.west, s.north), Point.fromLngLat(s.west, s.south),
                    ),
                    r.id, level, name,
                )
                // T106: the corridor's outline polygons; T366: their rings outlined, no band filled
                is AreaShape.Corridor -> for (p in outline(r.id, s)) for (ring in listOf(p.outer) + p.holes) {
                    val pts = ring.map { Point.fromLngLat(it.lon, it.lat) }
                    edge(if (pts.first() == pts.last()) pts else pts + pts.first(), r.id, level, name)
                }
                is AreaShape.Polygon -> for ((outer, holes) in polygonParts(s.rings)) { // T140: every ring of each part
                    for (ring in listOf(outer) + holes) edge((ring + ring.first()).map { Point.fromLngLat(it.lon, it.lat) }, r.id, level, name)
                }
            }
            val b = r.area.bounds
            kept += level to PackBounds(b.minLon, b.minLat, b.maxLon, b.maxLat)
        }
        data = FeatureCollection.fromFeatures(fs)
        features = fs.size
        shapes = kept
        main.post { apply() }
    }

    /**
     * T366: every offline map's outline, its level by the one list's rows ([offlineMapInputs], read here: any thread but the UI
     * one): the picker card's outlines when it opens straight from the map, with no list polling beneath it.
     */
    fun showAll(app: DystopoApp = DystopoApp.instance) {
        val records = Areas.list
        val inputs = runCatching { offlineMapInputs(app) }.getOrNull()
        val rows = runCatching { inputs?.let { OfflineMapList.rows(it.copy(records = records, removals = Areas.removals)) } }.getOrNull().orEmpty()
        show(records, rows, inputs?.let(::heldOf).orEmpty())
    }

    /** T366: the levels of the outlines that cross [box] (the view), for the picker card's key. */
    fun levelsIn(box: PackBounds): Set<DetailOutline.Level> =
        shapes.filter { (_, b) -> b.minLon < box.maxLon && box.minLon < b.maxLon && b.minLat < box.maxLat && box.minLat < b.maxLat }.map { it.first }.toSet()

    /** T366: the layers in the night palette when the map's style turned to it (or back); the picker's key calls it as it polls. */
    fun restyle() {
        main.post { apply() }
    }

    /** T106: each corridor's outline polygons, made once per area and shape (the sheet redraws every 1.5 s). */
    private val outlines = HashMap<String, Pair<AreaShape.Corridor, List<CorridorOutline.Polygon>>>()

    @Synchronized
    private fun outline(id: String, s: AreaShape.Corridor): List<CorridorOutline.Polygon> {
        outlines[id]?.takeIf { it.first == s }?.let { return it.second }
        return CorridorOutline.polygons(s.points, s.bufferM).also { outlines[id] = s to it }
    }

    /**
     * T106: the corridors' outline polygons, for `GET /areas` checks of the outline (`outline` there). T136: every corridor
     * the app keeps ([records], made here when the sheet has not drawn it yet), with `drawn` (on the map now, while the
     * sheet is open) and its `tripId`; it listed only the ones the sheet had drawn, so nothing while it stayed closed.
     * T366: `levels`, the shapes drawn per level, and `night`, the palette the layers have.
     */
    fun json(records: List<Areas.Record>): Map<String, Any?> {
        val shown = drawn
        val corridors = records.mapNotNull { r ->
            val s = r.area.shape as? AreaShape.Corridor ?: return@mapNotNull null
            if (r.pack != null) return@mapNotNull null
            val polys = outline(r.id, s)
            linkedMapOf(
                "id" to r.id, "tripId" to r.tripId, "drawn" to (r.id in shown), "polygons" to polys.size,
                "holes" to polys.sumOf { it.holes.size }, "points" to polys.sumOf { p -> p.outer.size + p.holes.sumOf { it.size } },
            )
        }
        synchronized(this) { outlines.keys.retainAll(records.map { it.id }.toSet()) }
        // T140: the polygon areas' outlines (each part with its holes, as drawn).
        val polygons = records.mapNotNull { r ->
            val s = r.area.shape as? AreaShape.Polygon ?: return@mapNotNull null
            val parts = polygonParts(s.rings)
            linkedMapOf("id" to r.id, "drawn" to (r.id in shown), "parts" to parts.size, "holes" to parts.sumOf { it.second.size }, "points" to s.rings.sumOf { it.size })
        }
        val levels = shapes.groupingBy { it.first.key }.eachCount()
        return linkedMapOf("features" to features, "packBoxes" to boxes, "corridors" to corridors, "polygons" to polygons, "levels" to levels, "night" to styledNight, "heldSquares" to heldData.features()?.size)
    }

    private fun install() {
        val v = view ?: return
        v.getMapAsync { map -> map.getStyle { style -> addTo(style) } }
    }

    private fun addTo(style: Style) {
        if (style.getSource(SOURCE) == null) {
            style.addSource(GeoJsonSource(HELD, heldData)) // T576
            style.addLayer(FillLayer(HELD, HELD))
            style.addLayer(LineLayer(HELD_LINE, HELD))
            style.addSource(GeoJsonSource(SOURCE, data))
            for (l in DRAWN) {
                val only = Expression.eq(Expression.get("level"), Expression.literal(l.key))
                style.addLayer(LineLayer(casingId(l), SOURCE).withFilter(only))
                style.addLayer(LineLayer(lineId(l), SOURCE).withFilter(only))
            }
            // T366: the long label above the short one, so where the long one fits the short one gives way to it
            style.addLayer(SymbolLayer(LABEL_SHORT, SOURCE).withProperties(PropertyFactory.textField(Expression.get("label"))))
            style.addLayer(SymbolLayer(LABEL, SOURCE).withProperties(PropertyFactory.textField(Expression.get("labelLong"))))
            styledNight = null
        }
        apply()
    }

    /** T366: the layers' looks in the palette of [night]. */
    private fun style(style: Style, night: Boolean) {
        val failed = if (night) "#FF8A80" else "#B0302A" // T576
        style.getLayer(HELD)?.setProperties(PropertyFactory.fillColor(failed), PropertyFactory.fillOpacity(0.22f))
        style.getLayer(HELD_LINE)?.setProperties(PropertyFactory.lineColor(failed), PropertyFactory.lineWidth(1.5f))
        val paper = DetailOutline.paper(night)
        for (l in DRAWN) {
            val look = DetailOutline.look(l, night)
            val cap = if (look.dots) Property.LINE_CAP_ROUND else Property.LINE_CAP_BUTT
            val casingDash = DetailOutline.casingDash(look)
            style.getLayer(casingId(l))?.setProperties(
                PropertyFactory.lineColor(paper), PropertyFactory.lineWidth(DetailOutline.casingWidth(look)), PropertyFactory.lineCap(cap),
                PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
            )
            if (casingDash != null) style.getLayer(casingId(l))?.setProperties(PropertyFactory.lineDasharray(casingDash.toTypedArray()))
            style.getLayer(lineId(l))?.setProperties(
                PropertyFactory.lineColor(look.colour), PropertyFactory.lineWidth(look.width), PropertyFactory.lineCap(cap),
                PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
            )
            look.dash?.let { d -> style.getLayer(lineId(l))?.setProperties(PropertyFactory.lineDasharray(d.toTypedArray())) }
        }
        val colour = Expression.match(
            Expression.get("level"), Expression.color(android.graphics.Color.parseColor(DetailOutline.look(DetailOutline.Level.LOW, night).colour)),
            *DRAWN.map { Expression.stop(it.key, Expression.color(android.graphics.Color.parseColor(DetailOutline.look(it, night).colour))) }.toTypedArray(),
        )
        for (id in listOf(LABEL, LABEL_SHORT)) style.getLayer(id)?.setProperties(
            PropertyFactory.symbolPlacement(Property.SYMBOL_PLACEMENT_LINE), PropertyFactory.symbolSpacing(320f),
            PropertyFactory.symbolSortKey(Expression.get("sort")),
            PropertyFactory.textFont(arrayOf(io.github.jasondorjeshort.dystopo.maplibre.MapLibreStyle.FONT_MEDIUM)),
            PropertyFactory.textSize((12.0 * AppSettings.textScale).toFloat()), PropertyFactory.textOffset(arrayOf(0f, -0.9f)),
            PropertyFactory.textColor(colour), PropertyFactory.textHaloColor(paper), PropertyFactory.textHaloWidth(1.8f),
        )
    }

    private fun apply() {
        val v = view ?: return
        v.getMapAsync { map ->
            val style = map.style ?: return@getMapAsync
            if (!style.isFullyLoaded) return@getMapAsync
            val night = AppSettings.mapOptions.night
            if (styledNight != night && style.getSource(SOURCE) != null) { style(style, night); styledNight = night }
            (style.getSource(SOURCE) as? GeoJsonSource)?.setGeoJson(data)
            (style.getSource(HELD) as? GeoJsonSource)?.setGeoJson(heldData) // T576
        }
    }
}

// T576
/** T576: per area whose row says that places could not be fetched, their squares ([heldSquares]). Waits for the area list's lock: not on the UI thread. */
internal fun heldOf(
    i: OfflineMapList.Inputs, blocks: (String) -> List<io.github.jasondorjeshort.dystopo.areas.BlockNeed> = AreaLoop::blocksOf, isHeldBack: (BlockKey) -> Boolean = AreaLoop::isHeldBack,
): Map<String, List<PackBounds>> = i.standings.filterValues { it.heldBack > 0 }.keys.associateWith { id ->
    heldSquares(blocks(id).filter { it.state != BlockState.MET && isHeldBack(it.key) }.map { it.key })
}

/** T576: the squares of [keys], map and elevation alike, each row's neighbours joined, so that a large failure is a few boxes. Pure, tested. */
internal fun heldSquares(keys: Collection<BlockKey>): List<PackBounds> {
    val out = ArrayList<PackBounds>()
    for ((at, xs) in keys.groupBy({ it.z to it.y }, { it.x })) {
        val (z, y) = at
        fun lon(x: Int) = x.toDouble() / (1 shl z) * 360 - 180
        fun lat(row: Int) = Math.toDegrees(kotlin.math.atan(kotlin.math.sinh(Math.PI * (1 - 2.0 * row / (1 shl z)))))
        val sorted = xs.distinct().sorted()
        var from = sorted.first()
        for ((k, x) in sorted.withIndex()) if (sorted.getOrNull(k + 1) != x + 1) {
            out += PackBounds(lon(from), lat(y + 1), lon(x + 1), lat(y))
            from = sorted.getOrNull(k + 1) ?: 0
        }
    }
    return out
}
// end T576

/**
 * T140: [rings] (even-odd, never overlapping) as the polygons a map draws: each outer ring with the holes directly in it
 * (a ring held by an odd number of others is a hole of the outer ring one level up that holds it). Pure, tested.
 */
internal fun polygonParts(rings: List<List<AreaPoint>>): List<Pair<List<AreaPoint>, List<List<AreaPoint>>>> {
    val depth = PolygonRings.depths(rings)
    val outers = rings.indices.filter { depth[it] % 2 == 0 }
    val holes = outers.associateWith { ArrayList<List<AreaPoint>>() }
    for (i in rings.indices) {
        if (depth[i] % 2 == 0) continue
        val p = rings[i].first()
        outers.firstOrNull { depth[it] == depth[i] - 1 && PolygonRings.contains(rings[it], p.lat, p.lon) }?.let { holes.getValue(it) += rings[i] }
    }
    return outers.map { rings[it] to holes.getValue(it).toList() }
}

/**
 * T170 (T157's follow-up; ADR 0031, the owner's words to adjust): an area card's zooms, "z8-15", and for an area whose
 * elevation stops below its deepest zoom (the medium detail) "z8-14, elevation to z13". Pure, tested.
 */
internal fun zoomText(area: io.github.jasondorjeshort.dystopo.areas.AreaOfInterest): String =
    "z${area.minZoom}-${area.maxZoom}" + (area.demMaxZoom?.let { ", elevation to z$it" } ?: "")

/**
 * T221: what a tap on an area's row opens: "Zooms z8-14, elevation to z13" ([zoomText]) and "Bounds 46.70, -121.90 to 46.95,
 * -121.50" (south-west to north-east, latitude first, as the catalog's rows print a box). Pure, tested.
 */
internal fun areaDetailLines(area: io.github.jasondorjeshort.dystopo.areas.AreaOfInterest): List<String> = area.bounds.let { b ->
    listOf("Zooms ${zoomText(area)}", String.format(Locale.US, "Bounds %.2f, %.2f to %.2f, %.2f", b.minLat, b.minLon, b.maxLat, b.maxLon))
}
