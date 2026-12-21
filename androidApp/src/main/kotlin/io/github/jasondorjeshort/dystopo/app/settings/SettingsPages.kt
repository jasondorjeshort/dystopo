package io.github.jasondorjeshort.dystopo.app.settings

import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.jasondorjeshort.dystopo.app.AppSettings
import io.github.jasondorjeshort.dystopo.app.SettingsRoutes
import io.github.jasondorjeshort.dystopo.app.SettingsUi
import io.github.jasondorjeshort.dystopo.app.firstrun.FirstRun
import io.github.jasondorjeshort.dystopo.app.firstrun.Screens
import io.github.jasondorjeshort.dystopo.app.firstrun.Sources
import io.github.jasondorjeshort.dystopo.app.help.HelpIcon
import io.github.jasondorjeshort.dystopo.app.help.HelpText
import io.github.jasondorjeshort.dystopo.app.tracking.BatteryExemption
import io.github.jasondorjeshort.dystopo.app.tracking.RecordingProfiles
import io.github.jasondorjeshort.dystopo.model.Activity
import io.github.jasondorjeshort.dystopo.maplibre.MapLibreStyle
import io.github.jasondorjeshort.dystopo.render.ContourUnits
import java.util.Locale
import kotlin.concurrent.thread

/**
 * T103: the settings sheet's list of groups. Each row is the group's title and a line naming what it holds;
 * a tap opens the group's page ([GroupPage]). [selected] marks the open page when list and page sit side by side.
 */
@Composable
internal fun GroupList(selected: SettingsGroup?, onOpen: (SettingsGroup) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        for (g in SettingsGroup.entries) {
            Row(
                Modifier.fillMaxWidth()
                    .background(if (g == selected) Selected else Color.Transparent, RoundedCornerShape(8.dp))
                    .clickable { onOpen(g) }
                    .padding(horizontal = 10.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    BasicText(g.title, style = TextStyle(color = Ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold))
                    BasicText(SettingsLayout.summary(g, AppSettings.cacheBudgetMb), style = TextStyle(color = Muted, fontSize = 12.sp)) // T115: Data and storage names the budget
                }
                BasicText("›", Modifier.padding(start = 8.dp), style = TextStyle(color = Muted, fontSize = 20.sp))
            }
        }
    }
}

/** T103: one group's rows, in [SettingsLayout.rows] order (the same list `GET /settings/layout` returns). */
@Composable
internal fun GroupPage(group: SettingsGroup, change: (SettingsRoutes.Parsed.Ok) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        // T503: each row in a column of its own that notes where it is, so a search hit's page can scroll to it.
        for (row in SettingsLayout.rows(group)) Column(Modifier.searchRow(row), verticalArrangement = Arrangement.spacedBy(14.dp)) { RowContent(row, change) }
    }
}

/**
 * Opens another screen from Settings (the Storage screen, Offline maps, the sync sheet, Share). T470: Settings waits behind it
 * and comes back on that screen's Back ([SettingsUi.leave]); [toMap] for a screen of the map's (Offline maps), which closes a
 * sky view first.
 */
private fun leaveFor(toMap: Boolean = false, open: () -> Unit) = SettingsUi.leave(toMap, open)

@Composable
private fun RowContent(row: SettingsRow, change: (SettingsRoutes.Parsed.Ok) -> Unit) {
    // T431 (ADR 0078 §4): every row reads its values again after each applied change (the settings-mirrors step found
    // Units and Recording: Activity unchanged in an open page after a tap: they read plain fields with no revision).
    @Suppress("UNUSED_VARIABLE") val rev = SettingsUi.revision
    val units = AppSettings.units
    when (row) {
        SettingsRow.SOURCES -> SourcesSection() // T79: first on the first page, so a fresh install finds the server field at once
        SettingsRow.STORAGE -> Setting(row.label, "offline maps, online tiles and contours on this phone, with their budgets") { // T74
            Option("${Screens.STORAGE} ›", false) { leaveFor { io.github.jasondorjeshort.dystopo.app.storage.StorageUi.visible = true } }
        }
        SettingsRow.OFFLINE_AREAS -> {
            Setting(row.label, "maps kept on this phone for use with no signal: their size, update or remove") {
                Option("${row.label} ›", false) { leaveFor(toMap = true) { io.github.jasondorjeshort.dystopo.app.areas.Areas.screenOpen = true } }
            }
            BackgroundWorkList() // T478
        }
        SettingsRow.MAP_OPTIONS -> io.github.jasondorjeshort.dystopo.app.options.MapOptionsSection { change(SettingsRoutes.Parsed.Ok(null, false, null, null, it)) } // T47, placed whole
        SettingsRow.UNITS -> Setting(row.label, if (AppSettings.unitPreference.units == null) "from your region until you choose" else null, help = "settings.units") {
            Option("Feet", units == ContourUnits.FEET) { change(SettingsRoutes.Parsed.Ok(null, true, ContourUnits.FEET, null)) }
            Option("Metres", units == ContourUnits.METERS) { change(SettingsRoutes.Parsed.Ok(null, true, ContourUnits.METERS, null)) }
        }
        // T337: the unit air pressure reads in, its own choice under Units (mbar by default whatever Units says).
        SettingsRow.PRESSURE_UNIT -> {
            @Suppress("UNUSED_VARIABLE") val rev = SettingsUi.revision
            val v = AppSettings.pressureUnit
            Setting(row.label, PRESSURE_UNIT_LINE, help = "settings.pressureUnit") {
                for (p in io.github.jasondorjeshort.dystopo.render.PressureUnit.entries) Option(p.label, v == p) { change(SettingsRoutes.Parsed.Ok.of(AppSettings.PRESSURE_UNIT, p)) }
            }
        }
        // end T337
        SettingsRow.TEXT_SIZE -> {
            val scale = AppSettings.textScale
            Setting(row.label, null, help = "settings.textSize") {
                Option("-", false) { change(SettingsRoutes.Parsed.Ok(stepScale(scale, -1), false, null, null)) }
                BasicText(String.format(Locale.US, "%.1fx", scale), Modifier.padding(horizontal = 6.dp, vertical = 8.dp), style = TextStyle(color = Ink, fontSize = 14.sp))
                Option("+", false) { change(SettingsRoutes.Parsed.Ok(stepScale(scale, 1), false, null, null)) }
            }
        }
        // T388: how every position the app prints reads (decimal degrees by default, never seeded by region).
        SettingsRow.COORDINATE_FORMAT -> {
            @Suppress("UNUSED_VARIABLE") val rev = SettingsUi.revision
            val v = AppSettings.coordinateFormat
            Setting(row.label, COORDINATE_FORMAT_LINE, help = "settings.coordinateFormat") {
                for (f in io.github.jasondorjeshort.dystopo.geo.CoordinateFormat.entries) Option(coordinateFormatLabel(f), v == f) { change(SettingsRoutes.Parsed.Ok.of(AppSettings.COORDINATE_FORMAT, f)) }
            }
        }
        // end T388
        SettingsRow.ROUTE_SNAP -> {
            // T57: how far a long-pressed route start or end may be from the nearest trail or road.
            val snap = AppSettings.routeSnapM
            Setting(row.label, "how far a route's start or end may be from a trail or road", help = "settings.routeSnap") {
                for (m in SNAP_CHOICES) {
                    Option(io.github.jasondorjeshort.dystopo.render.UnitFormat.distance(m.toDouble(), units), snap == m) {
                        change(SettingsRoutes.Parsed.Ok.of(AppSettings.ROUTE_SNAP_M, m))
                    }
                }
            }
        }
        // T282: how a drive is planned (ADR 0063 Decision 1): the line under the title describes the choice made.
        SettingsRow.DRIVE_PREFERENCE -> {
            @Suppress("UNUSED_VARIABLE") val rev = SettingsUi.revision
            val v = AppSettings.drivePreference
            Setting(row.label, DRIVE_PREFERENCE_CHOICES.first { it.first == v }.third, help = "settings.drivePreference") {
                for ((p, label, _) in DRIVE_PREFERENCE_CHOICES) Option(label, v == p) { change(SettingsRoutes.Parsed.Ok.of(AppSettings.DRIVE_PREFERENCE, p)) }
            }
        }
        // end T282
        // T307: the GPS view (a link) and its sky plot's orientation (ADR 0044: the apps split, the survey of 2026-11-19).
        // T308: the link opens the Horizon view, the GPS view's successor (its label "Horizon view").
        SettingsRow.GNSS_STATUS -> Setting(row.label, io.github.jasondorjeshort.dystopo.app.gnss.GnssText.ROW_LINE, help = "settings.gnssStatus") {
            Option("${row.label} ›", false) { SettingsUi.visible = false; io.github.jasondorjeshort.dystopo.app.gnss.GnssUi.open() } // T470: the view itself, not a screen over it
        }
        SettingsRow.SKY_PLOT -> {
            @Suppress("UNUSED_VARIABLE") val rev = SettingsUi.revision
            val v = AppSettings.skyPlot
            Setting(row.label, io.github.jasondorjeshort.dystopo.app.gnss.GnssText.SKY_PLOT_LINE, help = "settings.skyPlot") {
                for ((o, label) in io.github.jasondorjeshort.dystopo.app.gnss.SKY_PLOT_CHOICES) Option(label, v == o) { change(SettingsRoutes.Parsed.Ok.of(AppSettings.SKY_PLOT, o)) }
            }
        }
        // end T307
        // T312: which flights the Horizon view draws (ADR 0044: the apps split; the finding of 2026-11-20).
        SettingsRow.SKY_RANGE -> {
            @Suppress("UNUSED_VARIABLE") val rev = SettingsUi.revision
            val v = AppSettings.skyRange
            Setting(row.label, io.github.jasondorjeshort.dystopo.app.horizon.HorizonText.SKY_RANGE_LINE, help = "settings.skyRange") {
                for (r in io.github.jasondorjeshort.dystopo.horizon.SkyRange.entries) Option(r.label, v == r) { change(SettingsRoutes.Parsed.Ok.of(AppSettings.SKY_RANGE, r)) }
            }
        }
        // end T312
        // T330: how the Panorama view is steered (wave 46's choice (g); ADR 0044: the apps split). With no attitude sensor
        // the line says why the view turns by drag (a synced Follow acts as Drag there; the setting is left as it is).
        SettingsRow.PANORAMA_STEERING -> {
            @Suppress("UNUSED_VARIABLE") val rev = SettingsUi.revision
            val v = AppSettings.panoramaSteering
            val sensor = io.github.jasondorjeshort.dystopo.app.controls.Heading.attitudeAvailable
            val line = if (sensor) io.github.jasondorjeshort.dystopo.app.panorama.PanoramaStrings.STEERING_LINE else io.github.jasondorjeshort.dystopo.app.panorama.PanoramaStrings.STEERING_NO_SENSOR
            Setting(row.label, line, help = "settings.panoramaSteering") {
                for (s in io.github.jasondorjeshort.dystopo.app.panorama.PanoramaSteering.entries) Option(s.label, v == s) { change(SettingsRoutes.Parsed.Ok.of(AppSettings.PANORAMA_STEERING, s)) }
            }
        }
        // end T330
        // T515: how many peak names the sky views show (T514's level; ADR 0044, the owner, 2026-12-08 and 2026-12-14).
        SettingsRow.SKY_PEAK_NAMES -> {
            @Suppress("UNUSED_VARIABLE") val rev = SettingsUi.revision
            val v = AppSettings.skyPeakNames
            Setting(row.label, io.github.jasondorjeshort.dystopo.app.horizon.PeakNamesText.LINE, help = "settings.skyPeakNames") {
                for (l in io.github.jasondorjeshort.dystopo.horizon.NameLevel.entries) Option(io.github.jasondorjeshort.dystopo.app.horizon.PeakNamesText.label(l), v == l) { change(SettingsRoutes.Parsed.Ok.of(AppSettings.SKY_PEAK_NAMES, l)) }
            }
        }
        // end T515
        SettingsRow.NAV_SPEECH -> {
            // T126: spoken turn directions (nav/NavSpeech), off by default.
            val on = AppSettings.navSpeech
            Setting(row.label, "says each turn aloud as the card shows it", help = "settings.navSpeech") {
                OnOff(on) { change(SettingsRoutes.Parsed.Ok.of(AppSettings.NAV_SPEECH, it)) }
            }
        }
        SettingsRow.NAV_STALE -> {
            // T91: the navigation thresholds (T65's constants).
            val stale = AppSettings.navStaleS
            Setting(row.label, "an older fix is not used, and the bar says the fix is lost", help = "settings.navStale") {
                for (s in STALE_CHOICES) Option("$s s", stale == s) { change(SettingsRoutes.Parsed.Ok.of(AppSettings.NAV_STALE_S, s)) }
            }
        }
        SettingsRow.NAV_SNOOZE -> {
            val snoozeMin = AppSettings.navSnoozeMin
            Setting(row.label, "how long the off-route banner's Snooze holds the alert", help = "settings.navSnooze") {
                for (m in SNOOZE_CHOICES) Option("$m min", snoozeMin == m) { change(SettingsRoutes.Parsed.Ok.of(AppSettings.NAV_SNOOZE_MIN, m)) }
            }
        }
        // T163: the turn-around clock's deadline and margin (ADR 0044: the researched defaults, sunset and 30 minutes).
        SettingsRow.TURN_DEADLINE -> {
            val d = io.github.jasondorjeshort.dystopo.nav.DeadlineSetting.parse(AppSettings.turnDeadline) ?: io.github.jasondorjeshort.dystopo.nav.DeadlineSetting.SUNSET
            val typed = d.kind == io.github.jasondorjeshort.dystopo.nav.DeadlineKind.TIME
            Setting(row.label, "what the navigation card's turn-back time counts to", help = "settings.turnDeadline") {
                Option("Sunset", d.kind == io.github.jasondorjeshort.dystopo.nav.DeadlineKind.SUNSET) { change(SettingsRoutes.Parsed.Ok(null, false, null, null, turnDeadline = "sunset")) }
                Option("Civil twilight", d.kind == io.github.jasondorjeshort.dystopo.nav.DeadlineKind.CIVIL) { change(SettingsRoutes.Parsed.Ok(null, false, null, null, turnDeadline = "civil")) }
                // T193: the sun behind the ridge at the route's end (a choice: the survey found no navigation app counting to it, ADR 0044).
                // Its own help beside it (the row's would pass the one-paragraph cap with the survey's text).
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Option("Terrain sunset", d.kind == io.github.jasondorjeshort.dystopo.nav.DeadlineKind.TERRAIN) { change(SettingsRoutes.Parsed.Ok(null, false, null, null, turnDeadline = "terrain")) }
                    HelpIcon("settings.turnTerrain")
                }
                Option("A time I type", typed) { if (!typed) change(SettingsRoutes.Parsed.Ok(null, false, null, null, turnDeadline = AppSettings.turnTypedTime)) }
                if (typed) TypedValue(d.value, "HH:MM", KeyboardType.Number) { raw ->
                    val v = io.github.jasondorjeshort.dystopo.nav.DeadlineSetting.parse(raw)?.takeIf { it.kind == io.github.jasondorjeshort.dystopo.nav.DeadlineKind.TIME }
                        ?: return@TypedValue "a time like 18:30"
                    change(SettingsRoutes.Parsed.Ok(null, false, null, null, turnDeadline = v.value))
                    null
                }
            }
        }
        SettingsRow.TURN_MARGIN -> {
            val margin = AppSettings.turnMarginMin
            val presets = io.github.jasondorjeshort.dystopo.nav.TurnAround.MARGIN_PRESETS
            Setting(row.label, "how long before the deadline to be back out", help = "settings.turnMargin") {
                for (m in presets) Option("$m min", margin == m) { change(SettingsRoutes.Parsed.Ok.of(AppSettings.TURN_MARGIN_MIN, m)) }
                TypedValue(if (margin in presets) "" else margin.toString(), "other", KeyboardType.Number, suffix = "min") { raw ->
                    val r = io.github.jasondorjeshort.dystopo.nav.TurnAround.MARGIN_RANGE
                    val v = raw.trim().toIntOrNull()?.takeIf { it in r } ?: return@TypedValue "${r.first} to ${r.last} minutes"
                    change(SettingsRoutes.Parsed.Ok.of(AppSettings.TURN_MARGIN_MIN, v))
                    null
                }
            }
        }
        SettingsRow.SYNC_STATUS -> Setting(row.label, "the last sync of tracks and routes, what it moved and what is still waiting", help = "settings.syncStatus") {
            Option("${row.label} ›", false) {
                leaveFor { io.github.jasondorjeshort.dystopo.app.sync.SyncUi.visible = true; io.github.jasondorjeshort.dystopo.app.sync.SyncUi.refresh() }
            }
        }
        SettingsRow.SHARE -> Setting(row.label, "sync tracks and routes with a nearby phone, and send or receive maps", help = "settings.share") {
            Option("${row.label} ›", false) { leaveFor { io.github.jasondorjeshort.dystopo.app.share.ShareUi.visible = true } }
        }
        SettingsRow.UPDATES -> io.github.jasondorjeshort.dystopo.app.update.UpdateRow() // T83: version, Check for updates, Install
        SettingsRow.DIAGNOSTICS -> DiagnosticsRow() // T143: memory now and the last session's, Copy report; T223: folded
        SettingsRow.REPORTS -> io.github.jasondorjeshort.dystopo.app.reports.ReportRow() // T145: crashes, freezes and kills, Open GitHub issue
        SettingsRow.WARMUP -> {
            val warmup = AppSettings.warmup
            Setting(row.label, "prepares contours in the background after a map opens", help = "settings.warmup") {
                OnOff(warmup) { change(SettingsRoutes.Parsed.Ok(null, false, null, it)) }
            }
        }
        SettingsRow.CREDITS -> {
            val context = LocalContext.current
            Setting(row.label, "where the map, the elevation and the labels come from, and their licenses") {
                Option("Map data and sources ›", false) {
                    context.startActivity(Intent(context, io.github.jasondorjeshort.dystopo.app.about.AboutActivity::class.java)) // T470: Settings stays open under it, so Back returns here
                }
            }
        }
        SettingsRow.PACE -> {
            // T164: route times fitted to the user's tracks; a refit when the track list changed (only with a trail network loaded).
            val app = io.github.jasondorjeshort.dystopo.app.DystopoApp.instance
            androidx.compose.runtime.LaunchedEffect(Unit) { io.github.jasondorjeshort.dystopo.app.routing.PaceSettings.refitSoon(app, "settings") }
            val standard = AppSettings.paceStandard
            val pace = io.github.jasondorjeshort.dystopo.app.routing.PaceSettings
            Setting(row.label, pace.rowText(units), help = "settings.pace") {
                Option(pace.YOUR_PACE, !standard) { change(SettingsRoutes.Parsed.Ok.of(AppSettings.PACE_STANDARD, false)) }
                Option(pace.USE_STANDARD, standard) { change(SettingsRoutes.Parsed.Ok.of(AppSettings.PACE_STANDARD, true)) }
                Option(pace.RESET, false) { Thread { pace.reset(app) }.start() }
            }
        }
        // T172: recording per activity; the four choice rows edit the remembered activity's profile.
        SettingsRow.TRACK_ACTIVITY -> {
            val a = AppSettings.trackActivity
            Setting(row.label, TRACK_ACTIVITY_LINE, help = "settings.trackActivity") { // T263: the app's current activity
                for (x in Activity.entries) Option(RecordingProfiles.label(x), a == x) { change(SettingsRoutes.Parsed.Ok.of(AppSettings.TRACK_ACTIVITY, x)) }
            }
        }
        // T263: Record asks which activity, or starts with the current one.
        SettingsRow.RECORD_ASK_ACTIVITY -> {
            val on = AppSettings.recordAskActivity
            Setting(row.label, RECORD_ASK_ACTIVITY_LINE, help = "settings.recordAskActivity") {
                OnOff(on) { change(SettingsRoutes.Parsed.Ok.of(AppSettings.RECORD_ASK_ACTIVITY, it)) }
            }
        }
        // end T263
        SettingsRow.TRACK_ACCURACY -> {
            val p = AppSettings.trackProfile()
            Setting(row.label, "${RecordingProfiles.label(p.activity)}: fixes less accurate than this are kept but marked, and left out of the distance", help = "settings.trackAccuracy") {
                for (m in RecordingProfiles.ACCURACY_CHOICES) {
                    Option(RecordingProfiles.accuracyLabel(m, units), p.accuracyBoundM == m) { // T223: round numbers in feet, the stored metres unchanged
                        change(SettingsRoutes.Parsed.Ok(null, false, null, null, trackEdit = RecordingProfiles.Edit(accuracyGiven = true, accuracyM = m)))
                    }
                }
            }
        }
        SettingsRow.TRACK_AUTO_PAUSE -> {
            val p = AppSettings.trackProfile()
            val hint = "${RecordingProfiles.label(p.activity)}: holds the recording while you stand still and goes on when you move" +
                if (p.activity.suggestsAutoPause && !p.autoPause) " (suggested for this activity)" else ""
            Setting(row.label, hint, help = "settings.trackAutoPause") {
                OnOff(p.autoPause) { change(SettingsRoutes.Parsed.Ok(null, false, null, null, trackEdit = RecordingProfiles.Edit(autoPause = it))) }
            }
        }
        SettingsRow.TRACK_FALLBACK -> {
            val p = AppSettings.trackProfile()
            Setting(row.label, "${RecordingProfiles.label(p.activity)}: while the GPS is silent, rough positions from mobile networks and Wi-Fi are recorded and marked", help = "settings.trackFallback") {
                OnOff(p.networkFallback) { change(SettingsRoutes.Parsed.Ok(null, false, null, null, trackEdit = RecordingProfiles.Edit(networkFallback = it))) }
            }
        }
        SettingsRow.TRACK_INTERVAL -> {
            val p = AppSettings.trackProfile()
            Setting(row.label, "${RecordingProfiles.label(p.activity)}: how often a point is recorded", help = "settings.trackInterval") {
                for (s in RecordingProfiles.INTERVAL_CHOICES_S) {
                    Option(if (s < 60) "$s s" else "${s / 60} min", p.intervalMs == s * 1000L) {
                        change(SettingsRoutes.Parsed.Ok(null, false, null, null, trackEdit = RecordingProfiles.Edit(intervalMs = s * 1000L)))
                    }
                }
            }
        }
        SettingsRow.TRACK_BATTERY -> {
            val context = LocalContext.current
            val exempt = remember(SettingsUi.revision) { BatteryExemption.exempt(context) }
            Setting(row.label, if (exempt) "not limited: recording goes on with the screen off" else "Android may stop a long recording to save battery", help = "settings.trackBattery") {
                Option("Battery settings ›", false) { BatteryExemption.openSettings(context) }
            }
        }
        // T161: the live readout beside the scale bar; the entry rows edit the remembered activity's options.
        SettingsRow.READOUT_SPEED -> ReadoutEntryRow(row, io.github.jasondorjeshort.dystopo.readout.ReadoutEntry.SPEED, change, help = "settings.readoutSpeed")
        SettingsRow.READOUT_CLIMB -> ReadoutEntryRow(row, io.github.jasondorjeshort.dystopo.readout.ReadoutEntry.CLIMB, change, help = "settings.readoutClimb")
        SettingsRow.READOUT_COURSE -> ReadoutEntryRow(row, io.github.jasondorjeshort.dystopo.readout.ReadoutEntry.COURSE, change, help = "settings.readoutCourse")
        SettingsRow.READOUT_ELEVATION -> ReadoutEntryRow(row, io.github.jasondorjeshort.dystopo.readout.ReadoutEntry.ELEVATION, change, help = "settings.readoutElevation")
        // T257: the extended readout (GPS accuracy and fix age together) and the pressure, for the remembered activity.
        SettingsRow.READOUT_EXTENDED -> ReadoutExtendedRow(row, change)
        SettingsRow.READOUT_BAROMETER -> {
            @Suppress("UNUSED_VARIABLE") val rev = SettingsUi.revision
            // T250: Automatic, Always or Never (was T161's on/off switch).
            val mode = AppSettings.barometerMode
            val present = remember { io.github.jasondorjeshort.dystopo.app.readout.Barometer.present }
            Setting(row.label, if (present) BAROMETER_ROW_LINE else "this phone has no barometer: the elevation comes from GPS and the map", help = "settings.readoutBarometer") {
                for (m in io.github.jasondorjeshort.dystopo.readout.BarometerMode.entries) {
                    Option(io.github.jasondorjeshort.dystopo.app.readout.ReadoutSettings.barometerLabel(m), mode == m) { change(SettingsRoutes.Parsed.Ok.of(AppSettings.READOUT_BAROMETER, m)) }
                }
            }
        }
        // T176: the position button (controls/RecenterButton): its layout, its close zoom and the orientation lock.
        SettingsRow.MAP_CONTROLS -> {
            @Suppress("UNUSED_VARIABLE") val rev = SettingsUi.revision
            val n = AppSettings.mapControls
            Setting(row.label, "one button that centres and turns the map; two add an orientation button; three add a lock", help = "settings.mapControls") {
                for (k in io.github.jasondorjeshort.dystopo.app.controls.OrientationRules.LAYOUTS) {
                    Option(if (k == 1) "1 button" else "$k buttons", n == k) { change(SettingsRoutes.Parsed.Ok.of(AppSettings.MAP_CONTROLS, k)) }
                }
            }
        }
        SettingsRow.RECENTER_ZOOM -> {
            @Suppress("UNUSED_VARIABLE") val rev = SettingsUi.revision
            val z = AppSettings.recenterZoom
            Setting(row.label, "how close a tap brings the map to you; higher is closer, and a tap never zooms out", help = "settings.recenterZoom") {
                for (k in io.github.jasondorjeshort.dystopo.app.controls.OrientationRules.CLOSE_ZOOM_CHOICES) {
                    Option("$k", z == k) { change(SettingsRoutes.Parsed.Ok.of(AppSettings.RECENTER_ZOOM, k)) }
                }
            }
        }
        SettingsRow.ORIENTATION_LOCK -> {
            @Suppress("UNUSED_VARIABLE") val rev = SettingsUi.revision
            val on = AppSettings.orientationLock
            Setting(row.label, "two-finger turns no longer rotate the map", help = "settings.orientationLock") {
                OnOff(on) { change(SettingsRoutes.Parsed.Ok.of(AppSettings.ORIENTATION_LOCK, it)) }
            }
        }
        // T177: the readout bar's switch and the climb window.
        SettingsRow.READOUT_BAR -> {
            @Suppress("UNUSED_VARIABLE") val rev = SettingsUi.revision
            val on = AppSettings.readoutBar
            Setting(row.label, "elevation and climb beside the scale bar, always shown", help = "settings.readoutBar") {
                OnOff(on) { change(SettingsRoutes.Parsed.Ok.of(AppSettings.READOUT_BAR, it)) }
            }
        }
        SettingsRow.CLIMB_WINDOW -> {
            @Suppress("UNUSED_VARIABLE") val rev = SettingsUi.revision
            val w = AppSettings.climbWindowS
            Setting(row.label, "the climb is your average over this long; longer is steadier but slower to follow", help = "settings.climbWindow") {
                for (s in io.github.jasondorjeshort.dystopo.readout.ReadoutOptions.CLIMB_WINDOWS_S) {
                    Option(io.github.jasondorjeshort.dystopo.readout.ReadoutOptions.windowLabel(s), w == s) { change(SettingsRoutes.Parsed.Ok.of(AppSettings.CLIMB_WINDOW, s)) }
                }
            }
        }
        // T178: the pressure-fall warning, in words (the numbers are in the help text, T337: in the pressure unit).
        SettingsRow.PRESSURE_FALL_WARNING -> {
            @Suppress("UNUSED_VARIABLE") val rev = SettingsUi.revision
            val w = AppSettings.pressureFallWarning
            Setting(row.label, "a card and a spoken line when the barometer falls fast while you record", help = "settings.pressureFallWarning") {
                for (o in io.github.jasondorjeshort.dystopo.readout.FallWarning.entries) {
                    Option(o.label, w == o) { change(SettingsRoutes.Parsed.Ok.of(AppSettings.PRESSURE_FALL_WARNING, o)) }
                }
            }
        }
        // T187: water along the route and its spoken line.
        SettingsRow.WATER_ALONG_ROUTE -> {
            @Suppress("UNUSED_VARIABLE") val rev = SettingsUi.revision
            val on = AppSettings.waterAlongRoute
            Setting(row.label, "streams, springs and lakes on a route's card, the map and the navigation card", help = "settings.waterAlongRoute") {
                OnOff(on) { change(SettingsRoutes.Parsed.Ok.of(AppSettings.WATER_ALONG_ROUTE, it)) }
            }
        }
        SettingsRow.WATER_SPOKEN -> {
            @Suppress("UNUSED_VARIABLE") val rev = SettingsUi.revision
            val on = AppSettings.waterSpoken
            Setting(row.label, "says the last water before a long stretch without any", help = "settings.waterSpoken") {
                OnOff(on) { change(SettingsRoutes.Parsed.Ok.of(AppSettings.WATER_SPOKEN, it)) }
            }
        }
        // T182: how far "What can I see from here" looks (viewshed/ViewshedSession).
        SettingsRow.VIEW_RANGE -> {
            @Suppress("UNUSED_VARIABLE") val rev = SettingsUi.revision
            val km = AppSettings.viewRangeKm
            Setting(row.label, "how far to look when you ask what you can see; farther takes longer", help = "settings.viewRange") {
                for (k in io.github.jasondorjeshort.dystopo.dem.Viewshed.RANGES_KM) {
                    Option(io.github.jasondorjeshort.dystopo.app.viewshed.ViewshedText.range(k, AppSettings.units), km == k) {
                        change(SettingsRoutes.Parsed.Ok.of(AppSettings.VIEW_RANGE, k))
                    }
                }
            }
        }
        // T183: the printed sheet: each scale opens the system print dialog for the current view (paper in the dialog).
        SettingsRow.PRINT_SHEET -> Setting(row.label, "the map you see as a page at a true scale, with a grid and the north diagram", help = "settings.printSheet") {
            val context = LocalContext.current
            for ((label, scale) in io.github.jasondorjeshort.dystopo.app.print.PRINT_SCALES) {
                Option(label, false) {
                    // T470: the system's print dialog opens over Settings, which stays open, so Back returns here
                    io.github.jasondorjeshort.dystopo.app.print.SheetPrint.printCurrentView(io.github.jasondorjeshort.dystopo.app.DystopoApp.instance, scale)
                        ?.let { android.widget.Toast.makeText(context, "Could not print: $it", android.widget.Toast.LENGTH_LONG).show() }
                }
            }
        }
        // T184: the route card's time as a range or one number.
        SettingsRow.TIME_ESTIMATE_FORM -> {
            @Suppress("UNUSED_VARIABLE") val rev = SettingsUi.revision
            val form = AppSettings.timeEstimateForm
            Setting(row.label, "a route's time as a range from your recorded hikes, or one number", help = "settings.timeEstimateForm") {
                Option(TIME_FORM_RANGE, form == AppSettings.TIME_RANGE) { change(SettingsRoutes.Parsed.Ok.of(AppSettings.TIME_ESTIMATE_FORM, AppSettings.TIME_RANGE)) }
                Option(TIME_FORM_ONE, form == AppSettings.TIME_ONE) { change(SettingsRoutes.Parsed.Ok.of(AppSettings.TIME_ESTIMATE_FORM, AppSettings.TIME_ONE)) }
            }
        }
        // T194: the spoken terrain shade line (ADR 0044: three choices, the default On hot days).
        SettingsRow.SHADE_SPOKEN -> {
            @Suppress("UNUSED_VARIABLE") val rev = SettingsUi.revision
            val v = AppSettings.shadeSpoken
            Setting(row.label, "says when terrain shade ends before a long sunny stretch while you navigate", help = "settings.shadeSpoken") {
                for (o in io.github.jasondorjeshort.dystopo.routing.ShadeSpoken.entries) {
                    Option(o.label, v == o) { change(SettingsRoutes.Parsed.Ok.of(AppSettings.SHADE_SPOKEN, o)) }
                }
            }
        }
        // end T194
        // T197: "Set my height now": a height typed from a sign, a map or a marker sets the readout's elevation (an action).
        SettingsRow.SET_HEIGHT -> Setting(row.label, io.github.jasondorjeshort.dystopo.readout.KnownHeights.FIELD_HINT, help = "settings.setHeight") {
            val context = LocalContext.current
            val units = AppSettings.units
            TypedValue("", "height", KeyboardType.Number, suffix = if (units == ContourUnits.FEET) "ft" else "m") { raw ->
                val m = io.github.jasondorjeshort.dystopo.readout.KnownHeights.parseTyped(raw, units) ?: return@TypedValue if (units == ContourUnits.FEET) "a height like 5420" else "a height like 1652"
                io.github.jasondorjeshort.dystopo.app.readout.LiveReadout.pinThen(null, m, io.github.jasondorjeshort.dystopo.readout.KnownHeights.SIGN_SIGMA_M, "settings") { line ->
                    line?.let { android.widget.Toast.makeText(context, it, android.widget.Toast.LENGTH_SHORT).show() }
                }
                null
            }
        }
        // end T197
        // T203: the terrain estimate (ADR 0044: a setting, on by default; the survey of 2026-11-01).
        SettingsRow.ESTIMATE_POSITION -> {
            @Suppress("UNUSED_VARIABLE") val rev = SettingsUi.revision
            val on = AppSettings.estimatePosition
            Setting(row.label, ESTIMATE_POSITION_LINE, help = "settings.estimatePosition") {
                OnOff(on) { change(SettingsRoutes.Parsed.Ok.of(AppSettings.ESTIMATE_POSITION, it)) }
            }
        }
        // end T203
        // T213: the trail disagreements' layer switch (the survey of 2026-11-02: a layer switch, on, as every overlay has).
        SettingsRow.SHOW_DIVERGENCE -> {
            @Suppress("UNUSED_VARIABLE") val rev = SettingsUi.revision
            val on = AppSettings.showDivergence
            Setting(row.label, SHOW_DIVERGENCE_LINE, help = "settings.showDivergence") {
                OnOff(on) { change(SettingsRoutes.Parsed.Ok.of(AppSettings.SHOW_DIVERGENCE, it)) }
            }
        }
        // end T213
        // T311: the Flights layer (ADR 0044: off by default as a new data flow; the refresh and the names are settings
        // because the surveyed apps split; the research finding of 2026-11-20). T370: drawn on the Data and storage page.
        SettingsRow.AIRCRAFT -> {
            @Suppress("UNUSED_VARIABLE") val rev = SettingsUi.revision
            val on = AppSettings.AIRCRAFT.value
            Setting(row.label, AIRCRAFT_LINE, help = "settings.aircraft") {
                OnOff(on) { change(SettingsRoutes.Parsed.Ok.of(AppSettings.AIRCRAFT, it)) }
            }
        }
        SettingsRow.AIRCRAFT_REFRESH -> {
            @Suppress("UNUSED_VARIABLE") val rev = SettingsUi.revision
            @Suppress("UNUSED_VARIABLE") val tick = io.github.jasondorjeshort.dystopo.app.aircraft.AircraftLayer.revision
            val s = AppSettings.AIRCRAFT_REFRESH_S.value
            Setting(row.label, io.github.jasondorjeshort.dystopo.app.aircraft.AircraftPoller.quotaLine(), help = "settings.aircraftRefresh") {
                // T316: "2 min" and "3 min" (the owner's choices) beside 10 to 60 s.
                for (c in io.github.jasondorjeshort.dystopo.aircraft.AircraftRules.REFRESH_CHOICES_S) Option(io.github.jasondorjeshort.dystopo.aircraft.AircraftText.refreshLabel(c), s == c) { change(SettingsRoutes.Parsed.Ok.of(AppSettings.AIRCRAFT_REFRESH_S, c)) }
            }
        }
        SettingsRow.AIRCRAFT_AIRPORTS -> {
            @Suppress("UNUSED_VARIABLE") val rev = SettingsUi.revision
            val v = AppSettings.AIRCRAFT_AIRPORTS.value
            Setting(row.label, AIRCRAFT_AIRPORTS_LINE, help = "settings.aircraftAirports") {
                for (n in io.github.jasondorjeshort.dystopo.aircraft.AirportNaming.entries) Option(n.label, v == n) { change(SettingsRoutes.Parsed.Ok.of(AppSettings.AIRCRAFT_AIRPORTS, n)) }
            }
        }
        // end T311
        // T314: which flights show route lines (ADR 0044: the owner asked for an option to compare).
        SettingsRow.AIRCRAFT_ROUTE_LINES -> {
            @Suppress("UNUSED_VARIABLE") val rev = SettingsUi.revision
            val v = AppSettings.AIRCRAFT_ROUTE_LINES.value
            Setting(row.label, AIRCRAFT_ROUTE_LINES_LINE, help = "settings.aircraftRouteLines") {
                for (m in io.github.jasondorjeshort.dystopo.aircraft.RouteLinesMode.entries) Option(m.label, v == m) { change(SettingsRoutes.Parsed.Ok.of(AppSettings.AIRCRAFT_ROUTE_LINES, m)) }
            }
        }
        // end T314
        // T471: the volume keys zoom the map (off by default: an opt-in that takes over system keys; ADR 0031).
        SettingsRow.VOLUME_KEYS_ZOOM -> {
            @Suppress("UNUSED_VARIABLE") val rev = SettingsUi.revision
            val on = AppSettings.VOLUME_KEYS_ZOOM.value
            Setting(row.label, VOLUME_KEYS_ZOOM_LINE, help = "settings.volumeKeysZoom") {
                OnOff(on) { change(SettingsRoutes.Parsed.Ok.of(AppSettings.VOLUME_KEYS_ZOOM, it)) }
            }
        }
        // end T471
        // T526: how walking and bike routes weigh busy roads (idea 2026-12-10, Plan item 3; ADR 0044: practice splits). The
        // line under the title describes the choice made, as Plan drives for does.
        SettingsRow.BUSY_ROADS -> {
            @Suppress("UNUSED_VARIABLE") val rev = SettingsUi.revision
            val v = AppSettings.busyRoads
            Setting(row.label, BUSY_ROADS_CHOICES.first { it.first == v }.third, help = "settings.busyRoads") {
                for ((b, label, _) in BUSY_ROADS_CHOICES) Option(label, v == b) { change(SettingsRoutes.Parsed.Ok.of(AppSettings.BUSY_ROADS, b)) }
            }
        }
        // end T526
        // T548: water in the sky views (ADR 0087 item 7; ADR 0044: the apps split), the views' Water button's setting.
        SettingsRow.SKY_WATER -> {
            @Suppress("UNUSED_VARIABLE") val rev = SettingsUi.revision
            val on = AppSettings.skyWater
            Setting(row.label, io.github.jasondorjeshort.dystopo.app.horizon.WaterText.SETTINGS_LINE, help = "settings.skyWater") {
                OnOff(on) { change(SettingsRoutes.Parsed.Ok.of(AppSettings.SKY_WATER, it)) }
            }
        }
        // end T548
        // T530: how far the view moves before flights are asked for again (ADR 0085's amendment section 7: the owner asked
        // for both a distance and a time setting; the default designed, 50 km, the wave 60 paragraph's [C8]).
        SettingsRow.AIRCRAFT_DISTANCE -> {
            @Suppress("UNUSED_VARIABLE") val rev = SettingsUi.revision
            val v = AppSettings.AIRCRAFT_DISTANCE_KM.value
            Setting(row.label, AIRCRAFT_DISTANCE_LINE, help = "settings.aircraftDistance") {
                for (km in io.github.jasondorjeshort.dystopo.aircraft.AircraftRequestRule.DISTANCE_CHOICES_KM) Option(io.github.jasondorjeshort.dystopo.aircraft.AircraftText.distanceLabel(km, AppSettings.units), v == km) { change(SettingsRoutes.Parsed.Ok.of(AppSettings.AIRCRAFT_DISTANCE_KM, km)) }
            }
        }
        // end T530
    }
}

/** T213: the Show trail disagreements row's line under its title (ADR 0031 string). */
// T282: Plan drives for's choices, their labels and lines (ADR 0063 Decision 1's first wording; ADR 0031: the owner's to
// adjust), in the order the row shows them (Quicker planning last; T285: Least fuel second).
internal val DRIVE_PREFERENCE_CHOICES: List<Triple<io.github.jasondorjeshort.dystopo.routing.DrivePreference, String, String>> = listOf(
    Triple(io.github.jasondorjeshort.dystopo.routing.DrivePreference.TIME, "Least time", "The quickest drive, counting the seconds turns cost."),
    // T285: the third value, least fuel (ADR 0063 Decisions 1 and 7).
    Triple(io.github.jasondorjeshort.dystopo.routing.DrivePreference.FUEL, "Least fuel", "Favours steady roads and fewer climbs and turns. An estimate for an average car; it can take longer."),
    Triple(io.github.jasondorjeshort.dystopo.routing.DrivePreference.QUICK, "Quicker planning", "Least time without counting turns. Long routes appear sooner; the drive may be a little slower."),
)
// end T282
// T263: the activity rows' lines (ADR 0031: the owner's to adjust).
internal const val TRACK_ACTIVITY_LINE = "what you are doing now, shown on the map's activity chip: Record and new routes start from it, and the rows below set its recording"
internal const val RECORD_ASK_ACTIVITY_LINE = "Record shows the activities first; off, it starts at once with the current activity"
// end T263
internal const val SHOW_DIVERGENCE_LINE = "where your recorded tracks keep leaving the mapped trail, worked out on this phone"
// T311: the Flights rows' lines under their titles (ADR 0031 strings).
internal const val AIRCRAFT_LINE = "live aircraft around the map you are viewing; needs a connection"
internal const val AIRCRAFT_AIRPORTS_LINE = "on the map's labels and the flight card"
// end T311
// T314: the Route lines row's line (ADR 0031 string).
internal const val AIRCRAFT_ROUTE_LINES_LINE = "the tapped flight only, or a faint line on every flight with a known route"
// end T314
// T471: the Volume keys zoom the map row's label, line and help (ADR 0031 strings, the owner's to adjust).
internal const val VOLUME_KEYS_ZOOM_LABEL = "Volume keys zoom the map"
internal const val VOLUME_KEYS_ZOOM_LINE = "volume up zooms in, volume down zooms out, while the map is in front"
internal const val VOLUME_KEYS_ZOOM_HELP = "With this on and the map in front, volume up zooms in one level and volume down one out; hold " +
    "to keep zooming. In Settings, another screen or the Horizon, Panorama or List view the keys set the volume. While you " +
    "navigate with spoken directions they still zoom: set the volume from the phone's volume panel or another view."
// end T471

/** T203: the Estimate position row's line under its title (ADR 0031 string). */
/** T250: the Barometer row's line under its title. */
internal const val BAROMETER_ROW_LINE = "steadies the elevation and the climb; automatic leaves it out when flying and when it disagrees with the GPS"

internal const val ESTIMATE_POSITION_LINE = "a position from the barometer and the trails while the GPS is poor or lost"

/** T184: the Route times: Show as row's choices (ADR 0031 strings). */
internal const val TIME_FORM_RANGE = "Range"
internal const val TIME_FORM_ONE = "One number"

/**
 * T257: the "Extended readout" row for the remembered activity: On adds the GPS accuracy and the fix age to the bar
 * (both stored as that activity's entries, `readout.<activity>.accuracy` and `.fixAge`), and "Pressure" turns the
 * barometer's pressure entry on or off (shown by default where the phone has a barometer). ADR 0044: the survey of
 * 2026-11-09 found every app that offers these fields lets the user choose them.
 */
@Composable
private fun ReadoutExtendedRow(row: SettingsRow, change: (SettingsRoutes.Parsed.Ok) -> Unit) {
    @Suppress("UNUSED_VARIABLE") val rev = SettingsUi.revision
    val rs = io.github.jasondorjeshort.dystopo.app.readout.ReadoutSettings
    val a = AppSettings.trackActivity
    val o = AppSettings.readoutOptions(a)
    fun edit(m: Map<io.github.jasondorjeshort.dystopo.readout.ReadoutEntry, String>) = change(SettingsRoutes.Parsed.Ok(null, false, null, null, readoutEdits = m))
    val present = remember { io.github.jasondorjeshort.dystopo.app.readout.Barometer.present }
    Setting(row.label, "${RecordingProfiles.label(a)}: ${if (present) EXTENDED_ROW_LINE else EXTENDED_ROW_LINE_NO_BAROMETER}", help = "settings.readoutExtended") {
        OnOff(o.extended) { on -> edit(rs.EXTENDED.associateWith { if (on) "shown=1" else "shown=0" }) }
        Option(rs.label(io.github.jasondorjeshort.dystopo.readout.ReadoutEntry.PRESSURE), o.pressure.shown) {
            edit(mapOf(io.github.jasondorjeshort.dystopo.readout.ReadoutEntry.PRESSURE to if (o.pressure.shown) "shown=0" else "shown=1"))
        }
    }
}

/** T257: the Extended readout row's hint, after the activity's name (ADR 0031: the owner adjusts). */
internal const val EXTENDED_ROW_LINE = "GPS accuracy and fix age in the readout bar; the air pressure where the phone has a barometer"
internal const val EXTENDED_ROW_LINE_NO_BAROMETER = "GPS accuracy and fix age in the readout bar"
// end T257

/**
 * T161: one readout entry's row for the remembered activity (T172's, named in the hint): shown or not, then for a
 * shown entry the speed's unit (km/h or mph, pace, and knots for boat and flying), the smoothing and the ±.
 * T257: the course's "Degrees" (after the compass point, on by default) and its north, "True north" (the default) or
 * "Magnetic" (marked "M" in the bar where the magnetic model gives a declination).
 */
@Composable
private fun ReadoutEntryRow(row: SettingsRow, e: io.github.jasondorjeshort.dystopo.readout.ReadoutEntry, change: (SettingsRoutes.Parsed.Ok) -> Unit, help: String) {
    @Suppress("UNUSED_VARIABLE") val rev = SettingsUi.revision // a skippable composable: recompose after apply
    val rs = io.github.jasondorjeshort.dystopo.app.readout.ReadoutSettings
    val a = AppSettings.trackActivity
    val o = AppSettings.readoutOptions(a)[e]
    fun edit(v: String) = change(SettingsRoutes.Parsed.Ok(null, false, null, null, readoutEdits = mapOf(e to v)))
    val what = when (e) {
        io.github.jasondorjeshort.dystopo.readout.ReadoutEntry.SPEED -> "your speed or pace beside the scale bar"
        io.github.jasondorjeshort.dystopo.readout.ReadoutEntry.CLIMB -> "how fast you climb or descend, 0 when level" // T177
        io.github.jasondorjeshort.dystopo.readout.ReadoutEntry.COURSE -> "the direction you travel, held while you stand"
        io.github.jasondorjeshort.dystopo.readout.ReadoutEntry.ELEVATION -> "your height above sea level"
        // T257: no row of their own (the Extended readout row), named for completeness.
        io.github.jasondorjeshort.dystopo.readout.ReadoutEntry.PRESSURE -> "the air pressure the barometer reads"
        io.github.jasondorjeshort.dystopo.readout.ReadoutEntry.ACCURACY -> "how far off the GPS position may be"
        io.github.jasondorjeshort.dystopo.readout.ReadoutEntry.FIX_AGE -> "how long ago the GPS gave a position"
    }
    Setting(row.label, "${RecordingProfiles.label(a)}: $what", help = help) {
        OnOff(o.shown) { edit(if (it) "shown=1" else "shown=0") }
        if (o.shown) {
            if (rs.offersPace(e)) {
                Option(if (AppSettings.units == ContourUnits.FEET) "mph" else "km/h", !o.pace && !(o.knots && rs.offersKnots(a, e))) { edit("pace=0;knots=0") }
                Option("Pace", o.pace) { edit("pace=1;knots=0") }
                if (rs.offersKnots(a, e)) Option("Knots", o.knots && !o.pace) { edit("pace=0;knots=1") }
            }
            // T257: the course's degrees and its north.
            if (rs.offersNorth(e)) {
                Option(rs.DEGREES, o.degrees) { edit(if (o.degrees) "deg=0" else "deg=1") }
                Option(rs.TRUE_NORTH, !o.magnetic) { edit("mag=0") }
                Option(rs.MAGNETIC_NORTH, o.magnetic) { edit("mag=1") }
            }
            // T177: on the ground the climb's smoothing is the climb window's row; flying keeps its lag.
            if (rs.offersSmoothing(e) && (e != io.github.jasondorjeshort.dystopo.readout.ReadoutEntry.CLIMB || a == io.github.jasondorjeshort.dystopo.model.Activity.AIR)) {
                BasicText("Smoothing", Modifier.padding(vertical = 8.dp), style = TextStyle(color = Muted, fontSize = 13.sp))
                for (d in io.github.jasondorjeshort.dystopo.readout.Damping.entries) {
                    Option(d.code.replaceFirstChar { it.uppercase() }, o.damping == d) { edit("damping=${d.code}") }
                }
            }
            if (rs.offersSmoothing(e)) Option("±", o.plusMinus) { edit(if (o.plusMinus) "pm=0" else "pm=1") }
        }
    }
}

// T478
/**
 * T478: the "Background work" list under Offline maps on the Data and storage page ([BackgroundWork.lines]: Routes, Search index,
 * Downloads, Tile cache upkeep), read off the main thread while the page shows (each 1.5 s, paused in the background, as the
 * Offline maps list reads its rows); no new background work, nothing read while Settings is closed.
 */
@Composable
private fun BackgroundWorkList() {
    var lines by remember { mutableStateOf(BackgroundWorkState.lastLines) }
    LaunchedEffect(Unit) {
        while (true) {
            lines = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                runCatching { BackgroundWork.lines(BackgroundWorkState.read()) }.getOrNull()
            }?.also { BackgroundWorkState.lastLines = it } ?: lines
            io.github.jasondorjeshort.dystopo.app.Foreground.delay(1500)
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        BasicText(BackgroundWork.TITLE, style = TextStyle(color = Ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold))
        for (l in lines) BasicText(l, style = TextStyle(color = Ink, fontSize = 13.sp))
    }
}
// end T478

/**
 * T79: Settings › Sources: the Dystopo server (online tiles where no pack covers the view, the pack catalog,
 * "Download the map around me"). Save applies it like `POST /settings?server=` (validated; plain http only to a
 * home-network address, [io.github.jasondorjeshort.dystopo.app.firstrun.CleartextPolicy]) and then tests it;
 * Test fetches the catalog of what is typed and shows the pack count or the error; "Choose from server ›" (T235; "Packs ›"
 * before) opens the Offline maps list with the server's catalog. T103: the first row of Settings › Data and storage.
 */
@Composable
@OptIn(ExperimentalLayoutApi::class)
private fun SourcesSection() {
    var text by remember { mutableStateOf(AppSettings.server) }
    var error by remember { mutableStateOf<String?>(null) }
    var tick by remember { mutableStateOf(0) }
    LaunchedEffect(Unit) { while (true) { io.github.jasondorjeshort.dystopo.app.Foreground.delay(500); tick++ } } // T150: paused in the background
    val testLine = remember(tick, SettingsUi.revision) { Sources.summary() }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) { // T109: the heading and its help
            BasicText(Screens.SOURCES, Modifier.weight(1f, fill = false), style = TextStyle(color = Ink, fontSize = 15.sp, fontWeight = FontWeight.Bold))
            HelpIcon("settings.sources")
        }
        BasicText("Dystopo server, for example http://192.168.1.20:8080. Plain http only on your home network; https anywhere.", style = TextStyle(color = Muted, fontSize = 11.sp))
        BasicTextField(
            text, { text = it; error = null },
            singleLine = true,
            textStyle = TextStyle(color = Ink, fontSize = 14.sp),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done, autoCorrect = false),
            decorationBox = { inner ->
                Box {
                    if (text.isEmpty()) BasicText("http://host:port", style = TextStyle(color = Muted, fontSize = 14.sp))
                    inner()
                }
            },
            modifier = Modifier.fillMaxWidth().background(Color.White, RoundedCornerShape(6.dp)).border(1.dp, Line, RoundedCornerShape(6.dp)).padding(10.dp),
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Option("Save", false) {
                if (!SettingsUi.busy) {
                    SettingsUi.busy = true
                    val value = text
                    thread(name = "dystopo-settings-server") {
                        try {
                            error = FirstRun.setServer(value)
                            if (error == null) {
                                text = AppSettings.server
                                if (AppSettings.server.isNotEmpty()) Sources.test(AppSettings.server)
                            }
                        } finally {
                            SettingsUi.busy = false
                            SettingsUi.bump() // T431: on the main thread
                        }
                    }
                }
            }
            Option("Test", false) { val value = text; thread(name = "dystopo-server-test") { Sources.test(value) } }
            Option("Choose from server ›", false) { // T235 (ADR 0056): the first-run card's words for the same act, and its code
                SettingsUi.closeToMap() // T470: the catalog is the map's
                FirstRun.chooseFromServer()
            }
        }
        val saved = AppSettings.server
        BasicText(if (saved.isEmpty()) "Saved: none (offline only)" else "Saved: $saved", style = TextStyle(color = Muted, fontSize = 12.sp))
        error?.let { BasicText(it, style = TextStyle(color = Color(0xFFB0302A), fontSize = 12.sp)) }
        testLine?.let { BasicText(it, style = TextStyle(color = if (it.startsWith("Test failed")) Color(0xFFB0302A) else Accent, fontSize = 13.sp, fontWeight = FontWeight.Medium)) }
        FirstRun.message?.let { BasicText(it, style = TextStyle(color = Accent, fontSize = 12.sp)) }
        if (saved.isEmpty()) io.github.jasondorjeshort.dystopo.app.firstrun.DirectSourcesRows() // T80: mobile data, limit per session
        else io.github.jasondorjeshort.dystopo.app.firstrun.OnlineDetailRow() // T341: with a server, More detail from online alone
    }
}

/**
 * T109: the help pop-ups of the rows on these pages, by the key each row's [HelpIcon] names (`help = "settings.…"` in
 * its [Setting], and the Sources heading); a row removed here takes its text with it. Each opens its group's page for
 * `POST /help/open`. Rows that link to a screen named for what it holds (Storage, Offline areas, Credits) and Updates
 * have none.
 */
internal val SETTINGS_HELP: List<HelpText> = run {
    fun page(g: SettingsGroup): () -> Unit = { SettingsUi.open(g) }
    fun at(g: SettingsGroup, row: String) = "${Screens.SETTINGS} › ${g.title} › $row" // T115: groups are sections (Screens)
    listOf(
        HelpText("settings.sources", "Server", at(SettingsGroup.DATA, Screens.SOURCES), show = page(SettingsGroup.DATA), keywords = listOf("offline", "online", "download")) { // T503: keywords
            "A Dystopo server (your own computer, or one you trust) sends map tiles where no offline map covers the view, " +
                "offline maps to download, and Download the map around me. Test checks an address; Save keeps it. Plain http " +
                "works only on your home network, https anywhere. With no server, the phone reads the public sources itself."
        },
        HelpText("settings.units", "Units", at(SettingsGroup.DISPLAY, "Units"), show = page(SettingsGroup.DISPLAY), keywords = listOf("feet", "miles", "metres", "meters", "kilometres", "imperial", "metric")) { units -> // T503: keywords
            "Feet or metres for elevations and contours everywhere in the app; long distances read in " +
                "${if (units == ContourUnits.FEET) "miles" else "kilometres"}. Until you choose, the units come from the " +
                "region of your first map or GPS fix, and they do not change when you travel."
        },
        HelpText("settings.textSize", "Text size", at(SettingsGroup.DISPLAY, "Text size"), show = page(SettingsGroup.DISPLAY), keywords = listOf("font", "larger", "bigger", "smaller")) { // T503: keywords
            "Makes the map's labels and markers larger or smaller. Menus and sheets follow the phone's own font size " +
                "setting instead."
        },
        HelpText("settings.routeSnap", "Route snap", at(SettingsGroup.NAVIGATION, "Route snap"), show = page(SettingsGroup.NAVIGATION)) {
            "A route follows trails and roads, so its start and end move to the nearest one. Route snap is how far they " +
                "may move: a point farther off is refused, and the card names the nearest trail and how far away it is."
        },
        // T282
        HelpText("settings.drivePreference", "Plan drives for", at(SettingsGroup.NAVIGATION, "Plan drives for"), show = page(SettingsGroup.NAVIGATION)) {
            "How the phone plans a drive. Least time is the quickest, counting the seconds turns cost. Least fuel favours " +
                "steady roads and fewer climbs and turns; the route card says how much fuel it saves and the minutes it adds. " +
                "Quicker planning skips the turns, so long routes appear sooner. Drives your server plans follow it too."
        },
        // end T282
        // T307
        HelpText("settings.gnssStatus", io.github.jasondorjeshort.dystopo.app.gnss.GnssText.TITLE, at(SettingsGroup.NAVIGATION, io.github.jasondorjeshort.dystopo.app.gnss.GnssText.TITLE), show = page(SettingsGroup.NAVIGATION), keywords = listOf("GPS", "satellites", "GNSS", "signal")) { // T503: keywords
            "The sky around you on one plot with the land's skyline: the named peaks on it, the sun's path today with when it " +
                "goes behind the terrain, and the satellites your phone hears. Check my GPS there says whether the GPS looks healthy."
        },
        HelpText("settings.skyPlot", "Sky plot", at(SettingsGroup.NAVIGATION, "Sky plot"), show = page(SettingsGroup.NAVIGATION)) {
            "How the Horizon view's plot is turned. Follow the phone turns it with the compass, so the peaks ahead of you " +
                "are at the top. North up keeps north at the top, as printed sky charts do. N marks north either way."
        },
        // end T307
        // T312
        HelpText("settings.skyRange", io.github.jasondorjeshort.dystopo.app.horizon.HorizonText.SKY_RANGE, at(SettingsGroup.NAVIGATION, io.github.jasondorjeshort.dystopo.app.horizon.HorizonText.SKY_RANGE), show = page(SettingsGroup.NAVIGATION)) { units ->
            io.github.jasondorjeshort.dystopo.app.horizon.HorizonText.skyRangeHelp(units)
        },
        // end T312
        HelpText("settings.navSpeech", "Spoken directions", at(SettingsGroup.NAVIGATION, "Navigation: Spoken directions"), show = page(SettingsGroup.NAVIGATION), keywords = listOf("voice", "audio", "aloud")) { units -> // T503: keywords
            "While you navigate a route, the phone says each turn aloud once, as the card shows it, with the distance " +
                "in your units: \"In ${if (units == ContourUnits.FEET) "500 ft" else "150 m"}, turn left onto the trail\". Other audio is turned down while it speaks. It " +
                "uses the phone's own text-to-speech voice, which works with no signal once it is installed."
        },
        HelpText("settings.navStale", "GPS fix stale after", at(SettingsGroup.NAVIGATION, "Navigation: GPS fix stale after"), show = page(SettingsGroup.NAVIGATION)) {
            "While you navigate, a position older than this is not used: the bar says the fix is lost rather than " +
                "measuring from where you were. Raise it if your phone's GPS updates slowly, under heavy tree cover for example."
        },
        HelpText("settings.navSnooze", "Snooze", at(SettingsGroup.NAVIGATION, "Navigation: Snooze"), show = page(SettingsGroup.NAVIGATION)) {
            "When you leave the route while navigating, a banner warns you. Its Snooze button silences the warning for " +
                "this long, while you take a detour on purpose for example."
        },
        // T163: the turn-around clock's two rows.
        HelpText("settings.turnDeadline", "Turn back by", at(SettingsGroup.NAVIGATION, "Navigation: Turn back by"), show = page(SettingsGroup.NAVIGATION)) {
            "While you navigate a loop or an out-and-back, the card says when to turn back to be out by this. Sunset uses " +
                "a flat horizon, Terrain sunset the ridges around the route's end. Civil twilight ends about half an " +
                "hour later and relies on a headlamp: under trees a trail is dark before it ends. Or type a time."
        },
        HelpText("settings.turnMargin", "Turn-back margin", at(SettingsGroup.NAVIGATION, "Navigation: Turn-back margin"), show = page(SettingsGroup.NAVIGATION)) {
            "How long before the deadline you want to be out. The turn-back time leaves this much spare, and the card " +
                "turns amber this long before it. 30 minutes covers a slow descent; raise it in steep or unfamiliar ground."
        },
        // T193: the terrain sunset choice of the Turn back by row (the survey's wording, with the valley's afterglow).
        HelpText("settings.turnTerrain", "Terrain sunset", at(SettingsGroup.NAVIGATION, "Navigation: Turn back by"), show = page(SettingsGroup.NAVIGATION)) {
            "The time the sun drops behind the ridge or horizon as seen from the route's end, worked out from elevation " +
                "data. Usually earlier than the listed sunset in valleys and on north-facing slopes; a valley stays light a " +
                "while after. Sunset uses a flat horizon. Trees and buildings are not counted."
        },
        // end T193
        // T197: Set my height now (the survey's wording: what it does, and that the mark goes when the height is no longer trusted).
        HelpText("settings.setHeight", "Set my height now", at(SettingsGroup.NAVIGATION, io.github.jasondorjeshort.dystopo.readout.KnownHeights.SET_NOW), show = page(SettingsGroup.NAVIGATION)) {
            "Type the height on a sign, map or survey marker where you stand to correct the readout's elevation. A small " +
                "triangle beside the elevation shows it is in use; it goes when the barometer has drifted too far to trust " +
                "the height. Long-press a summit or pass you stand on to set it from the map."
        },
        // end T197
        HelpText("settings.syncStatus", "Sync status", at(SettingsGroup.SYNC, "Sync status"), show = page(SettingsGroup.SYNC), keywords = listOf("backup")) { // T503: keywords
            "Tracks, waypoints, routes and your settings sync with your server when one is set, and with the phones " +
                "you share with. This shows when the last sync ran, what it sent and received, and what is still waiting."
        },
        HelpText("settings.share", "Share", at(SettingsGroup.SYNC, Screens.SHARE), show = page(SettingsGroup.SYNC)) {
            "Syncs tracks and routes with a phone nearby and sends or receives maps over the same Wi-Fi, no internet " +
                "needed: one phone shows a code and a QR code, the other scans or types it. Via server reaches a phone " +
                "elsewhere through your server."
        },
        HelpText("settings.warmup", "Contour warm-up", at(SettingsGroup.ABOUT, "Contour warm-up"), show = page(SettingsGroup.ABOUT)) {
            "After a map opens, the phone prepares its contour lines in the background, so the map draws faster as you " +
                "move around. Turn it off to save battery; contours are then made when they are first shown."
        },
        // T164
        HelpText("settings.pace", "Route times", at(SettingsGroup.NAVIGATION, "Route times"), show = page(SettingsGroup.NAVIGATION)) { units ->
            "Route times use a standard estimate until you have ${io.github.jasondorjeshort.dystopo.routing.PaceFits.MIN_TRACKS} hikes over " +
                "${io.github.jasondorjeshort.dystopo.render.UnitFormat.distance(io.github.jasondorjeshort.dystopo.routing.PaceFits.MIN_METRES, units)} on mapped trails, " +
                "then your own pace on flat, up and down, from your recent hikes (rides for bike routes), stops left out. Reset " +
                "forgets it and counts only tracks from now on."
        },
        // T172: the recording rows
        HelpText("settings.trackActivity", "Activity", at(SettingsGroup.NAVIGATION, "Recording: Activity"), show = page(SettingsGroup.NAVIGATION)) {
            // T263: the app's current activity (the map's chip), not only the recording's.
            "What you are doing now, also on the map's activity chip: the readout, the turn-back time and a new route's " +
                "mode follow it, and Record starts with it. Each activity keeps its own accuracy limit, auto-pause, network " +
                "location and interval: the rows below change those of the activity chosen here."
        },
        // T263
        HelpText("settings.recordAskActivity", "Ask which activity", at(SettingsGroup.NAVIGATION, "Ask which activity when a recording starts"), show = page(SettingsGroup.NAVIGATION)) {
            "On, Record first shows the activities, with the current one marked, and a tap starts the recording. Off, " +
                "Record starts at once with the current activity, the one the map's activity chip shows; change it there " +
                "or on the recording panel."
        },
        // end T263
        HelpText("settings.trackAccuracy", "Accuracy limit", at(SettingsGroup.NAVIGATION, "Recording: Accuracy limit"), show = page(SettingsGroup.NAVIGATION)) {
            "Every position is kept with its accuracy. Those less accurate than the limit are marked: they still show where " +
                "you were, but they do not add to the distance or the climb. Off counts every position, which suits flying."
        },
        HelpText("settings.trackAutoPause", "Auto-pause", at(SettingsGroup.NAVIGATION, "Recording: Auto-pause"), show = page(SettingsGroup.NAVIGATION)) {
            "When on, the recording holds by itself while you stand still and goes on when you move again, so a stop at a " +
                "light or a long lunch adds no wandering points. The pause is kept in the track as a gap."
        },
        HelpText("settings.trackFallback", "Network location", at(SettingsGroup.NAVIGATION, "Recording: Network location"), show = page(SettingsGroup.NAVIGATION), keywords = listOf("GPS", "Wi-Fi", "cell towers")) { // T503: keywords
            "When the GPS goes quiet, in a building or a deep valley, the phone's rough position from mobile networks and " +
                "Wi-Fi is recorded instead, marked as less accurate, until the GPS answers again. Off leaves a gap instead."
        },
        HelpText("settings.trackInterval", "Interval", at(SettingsGroup.NAVIGATION, "Recording: Interval"), show = page(SettingsGroup.NAVIGATION)) {
            "How often a point is recorded. Every second follows each bend; a longer interval makes smaller tracks for long " +
                "drives or flights. It saves little battery, since the GPS stays on either way."
        },
        HelpText("settings.trackBattery", "Battery", at(SettingsGroup.NAVIGATION, "Recording: Battery"), show = page(SettingsGroup.NAVIGATION), keywords = listOf("battery saver", "power", "optimisation", "optimization", "background")) { // T503: keywords
            "Android may stop an app working with the screen off to save battery. In the list this opens, choose Dystopo and " +
                "allow it unrestricted battery use. Some phones also have their own setting for sleeping apps under Battery or Apps."
        },
        // T161: the readout rows
        HelpText("settings.readoutSpeed", "Speed", at(SettingsGroup.NAVIGATION, "Readout: Speed"), show = page(SettingsGroup.NAVIGATION)) { units ->
            "Your speed from the GPS over the last few seconds (more with more smoothing), or a dash while you stand. Pace is " +
                "the time per ${if (units == ContourUnits.FEET) "mile" else "kilometre"}; boats and aircraft can use knots. Following " +
                "a route on foot or by bike, it is your speed along the route. Each activity keeps its own; these rows set the one Record uses."
        },
        HelpText("settings.readoutClimb", "Climb", at(SettingsGroup.NAVIGATION, "Readout: Climb"), show = page(SettingsGroup.NAVIGATION)) { units ->
            "How fast you go up or down: per hour on the ground (${if (units == ContourUnits.FEET) "ft/h" else "m/h"}), its average " +
                "over the climb window, and per minute when flying. It reads 0 on the level when it can tell, ? when it has " +
                "too little data to tell, and a dash while the barometer and the GPS contradict each other."
        },
        HelpText("settings.readoutCourse", "Course", at(SettingsGroup.NAVIGATION, "Readout: Course"), show = page(SettingsGroup.NAVIGATION)) {
            // T257: the point and the degrees, and the north.
            "The direction you move over the ground, from the GPS, as a compass point and degrees: SSE 163°. The degrees go " +
                "first when the bar is short of room. Degrees are from true north; Magnetic counts from magnetic north, marked " +
                "M (T where the magnetic model has no answer). It holds the last direction while you stand still."
        },
        HelpText("settings.readoutElevation", "Elevation", at(SettingsGroup.NAVIGATION, "Readout: Elevation"), show = page(SettingsGroup.NAVIGATION), keywords = listOf("altitude", "height")) { // T503: keywords
            "Your height above sea level, from the GPS, the elevation map on foot, and the barometer when the phone has one. " +
                "± shows how far off it may be. The GPS alone can be off by tens of metres in a canyon."
        },
        // T257: the extended readout row.
        HelpText("settings.readoutExtended", "Extended readout", at(SettingsGroup.NAVIGATION, "Extended readout"), show = page(SettingsGroup.NAVIGATION)) { units ->
            "On adds the GPS accuracy, how far off the position may be, and the fix age, how long ago the GPS gave one. " +
                "Pressure shows the barometer's air pressure in ${AppSettings.pressureUnit.symbol}, with the trend " + // T337: its own unit
                "arrow while a track records, whether or not the elevation uses it. These go first when the bar is short of room."
        },
        // end T257
        HelpText("settings.readoutBarometer", "Barometer", at(SettingsGroup.NAVIGATION, "Readout: Barometer"), show = page(SettingsGroup.NAVIGATION), keywords = listOf("altimeter", "air pressure")) { units -> // T503: keywords
            "Air pressure falls about ${pressurePerClimb(AppSettings.pressureUnit, units)} you climb. Automatic uses the " + // T337: in the pressure unit
                "barometer on foot, by bike and by boat, not in a car, train or aircraft, and drops it at once while it disagrees " +
                "with the GPS. Always uses it whatever you do: in a pressurised cabin it is wrong by design. Never uses the GPS " +
                "and the elevation map."
        },
        // T176: the position button's rows.
        HelpText("settings.mapControls", "Position button", at(SettingsGroup.MAP, "Position button"), show = page(SettingsGroup.MAP), keywords = listOf("my location", "recenter", "locate")) { // T503: keywords
            "A tap on the position button brings the map onto you and zooms in. With one button, a tap on a map already on " +
                "you turns it to face the way you point and back. Two buttons put that on its own button; three add a lock. " +
                "With one or two, a long press locks the orientation."
        },
        HelpText("settings.recenterZoom", "Close zoom", at(SettingsGroup.MAP, "Position button: Close zoom"), show = page(SettingsGroup.MAP)) {
            "The zoom level a tap on the position button brings the map to: 14 shows trails and contours around you. " +
                "A map you zoomed in closer stays as it is, and the map keeps its own zoom while you navigate a route."
        },
        HelpText("settings.orientationLock", "Keep north up", at(SettingsGroup.MAP, "Keep north up"), show = page(SettingsGroup.MAP), keywords = listOf("rotate", "rotation", "compass")) { // T503: keywords
            "Keeps the map the way you set it, north up unless you chose heading up: two-finger turns no longer rotate it, and " +
                "a tap on the position button no longer turns it. The orientation button still changes it; a padlock shows the lock."
        },
        // T177: the readout bar's rows.
        HelpText("settings.readoutBar", "Readout bar", at(SettingsGroup.NAVIGATION, "Readout bar"), show = page(SettingsGroup.NAVIGATION)) {
            "A bar beside the scale bar with your elevation and climb rate, and speed or course if you turn them on above. " +
                "It is always there while on, so nothing jumps about. A small \"?\" marks a value that is missing or out of " +
                "date; tap the bar to see why. Off leaves the scale bar alone and stops reading the barometer." // T363
        },
        HelpText("settings.climbWindow", "Climb window", at(SettingsGroup.NAVIGATION, "Readout: Climb window"), show = page(SettingsGroup.NAVIGATION)) {
            "The climb rate is your average climb over this window. 30 seconds follows each switchback; 5 or 10 minutes " +
                "gives a steady figure for the whole slope, but takes that long to catch up after a change. Flying keeps a " +
                "few seconds' lag whatever the window."
        },
        // T182: the viewshed's range.
        HelpText("settings.viewRange", "View range", at(SettingsGroup.MAP, "View range"), show = page(SettingsGroup.MAP)) { units ->
            val t = io.github.jasondorjeshort.dystopo.app.viewshed.ViewshedText
            "How far to look when you ask what you can see, from a long-pressed point or from where you are. ${t.range(30, units)} covers the ridges and " +
                "summits around a valley; ${t.range(100, units)} reaches distant peaks but takes longer on the phone. Ground past the edge of " +
                "your offline maps is hatched: there is no elevation data there to look across."
        },
        // T178: the pressure-fall warning's row.
        HelpText("settings.pressureFallWarning", "Pressure-fall warning", at(SettingsGroup.NAVIGATION, "Pressure-fall warning"), show = page(SettingsGroup.NAVIGATION)) {
            "A phone barometer gives a trend, not a forecast. While you record, a fast fall in air pressure over 3 hours " +
                "(sea-level equivalent, your climbing allowed for) brings a card and a spoken line: More warnings at " +
                io.github.jasondorjeshort.dystopo.readout.PressureText.thresholds(AppSettings.pressureUnit) + "." + // T337: in the pressure unit
                " It is a hint to check the weather, not a safety alarm."
        },
        // T187: water along the route and its spoken line.
        HelpText("settings.waterAlongRoute", "Water along the route", at(SettingsGroup.NAVIGATION, "Water along the route"), show = page(SettingsGroup.NAVIGATION)) {
            "Marks streams a route crosses and springs, taps and lakes beside it. A stream's class is a hint from its map tags " +
                "or the size of the slope draining into it, never a report of water: check locally, conditions change."
        },
        HelpText("settings.waterSpoken", "Spoken water", at(SettingsGroup.NAVIGATION, "Water: Spoken"), show = page(SettingsGroup.NAVIGATION)) { units ->
            "While you navigate, the phone says the last water before a stretch of more than " +
                "${if (units == ContourUnits.FEET) "3 mi" else "5 km"} without any, once, as you near it, so you can fill up. It uses " +
                "the phone's text-to-speech voice, as spoken directions do."
        },
        // T183: the printed sheet's row.
        HelpText("settings.printSheet", "Print a map sheet", at(SettingsGroup.MAP, "Print a map sheet"), show = page(SettingsGroup.MAP)) { units ->
            "One page of the map you see at a true scale: 1:25,000 is " +
                (if (units == ContourUnits.FEET) "about 2.5 inches to the mile" else "4 cm to the kilometre") +
                ", as on printed topographic maps. It has a UTM grid, scale bars, the north diagram, the contour interval, " +
                "the sources, and your route and track. Pick the paper in the print dialog and print at 100 percent, not fit to page."
        },
        // T184: the route card's time as a range or one number.
        HelpText("settings.timeEstimateForm", "Range or one number", at(SettingsGroup.NAVIGATION, "Route times: Show as"), show = page(SettingsGroup.NAVIGATION)) {
            "Range shows about one time with a range under it: how much faster or slower your recorded hikes ran than your " +
                "pace predicted. It needs ${io.github.jasondorjeshort.dystopo.routing.PaceRange.MIN_TRACKS} hikes; until then, or when " +
                "they vary too much, one typical time shows. One number shows the estimate alone."
        },
        // T194: the spoken terrain shade line.
        HelpText("settings.shadeSpoken", "Spoken terrain shade", at(SettingsGroup.NAVIGATION, "Terrain shade: Spoken"), show = page(SettingsGroup.NAVIGATION)) { units ->
            "While you navigate, the phone says when terrain shade ends before more than 20 minutes of sun, from the ridges " +
                "and slopes only, not trees or clouds. On hot days speaks when the air at your height is " +
                (if (units == ContourUnits.FEET) "77 F" else "25 C") + " or more, from the nearest weather station; Always speaks every time."
        },
        // end T194
        // T203: the terrain estimate.
        HelpText("settings.estimatePosition", "Estimated position", at(SettingsGroup.NAVIGATION, "Estimate position when GPS is poor"), show = page(SettingsGroup.NAVIGATION)) { units ->
            "When the GPS has been poor or lost for a minute on foot, the phone estimates where you are from the barometer, " +
                "your offline trails and your recent pace, shown as a hollow dot with a dashed ring. It needs a barometer and a " +
                "recent good GPS fix. Past " + (if (units == ContourUnits.FEET) "1,000 ft" else "300 m") +
                " of doubt it stops, and a grey dot stays where you were last known."
        },
        // end T203
        // T213: the trail disagreements' layer switch.
        HelpText("settings.showDivergence", "Trail disagreements", at(SettingsGroup.MAP, io.github.jasondorjeshort.dystopo.routing.DivergenceText.SETTING), show = page(SettingsGroup.MAP)) {
            "Marks where your recorded tracks keep following a line that is not on the map, such as a reroute or an unmapped " +
                "path: two tracks on different days, or one with a good GPS fix all the way. Long-press a mark to read it or " +
                "dismiss it. It is worked out on this phone and sends nothing."
        },
        // end T213
        // T311: the Flights layer's three rows (T370: on the Data and storage page; the first reworded for ADR 0068's split).
        HelpText("settings.aircraft", io.github.jasondorjeshort.dystopo.aircraft.AircraftText.SETTING, at(SettingsGroup.DATA, io.github.jasondorjeshort.dystopo.aircraft.AircraftText.SETTING), show = page(SettingsGroup.DATA)) { units ->
            "Gets live aircraft near the map; where they show is chosen by Show flights in Map options and the sky views' " +
                "Flights button. While shown, the map's centre, rounded to " +
                "about ${io.github.jasondorjeshort.dystopo.render.UnitFormat.distance(11_000.0, units)}, goes to the flight data source named in the credits; in the Horizon view, your position rounded the " +
                "same way. Nothing is asked in the background."
        },
        HelpText("settings.aircraftRefresh", "Flight tracking: Refresh", at(SettingsGroup.DATA, "Flight tracking: Refresh"), show = page(SettingsGroup.DATA)) {
            // T316: how long the day's requests last at each choice.
            "How often flight positions are asked for while the map shows. The source allows about 500 requests a UTC day " +
                "from one internet address; the line under the title counts this phone's. They last about " +
                io.github.jasondorjeshort.dystopo.aircraft.AircraftText.lastsList() + "."
        },
        HelpText("settings.aircraftAirports", "Flight tracking: Airport names", at(SettingsGroup.DATA, "Flight tracking: Airport names"), show = page(SettingsGroup.DATA)) {
            "How airports read. Codes and cities puts codes on the map's labels (SEA > DEN) and both on the flight card " +
                "(SEA Seattle > DEN Denver). Codes puts codes on both; Cities, city names on both."
        },
        // end T311
        // T314: which flights show route lines.
        HelpText("settings.aircraftRouteLines", "Flight tracking: Route lines", at(SettingsGroup.DATA, "Flight tracking: Route lines"), show = page(SettingsGroup.DATA)) {
            "Selected flight: route lines only for the flight you tap. All flights: also a faint line from origin through the " +
                "aircraft to destination on every other flight whose route fits, for the " +
                "${io.github.jasondorjeshort.dystopo.aircraft.RouteLines.CAP} nearest the map's centre. Worked out on this " +
                "phone from schedule data; nothing more is sent."
        },
        // end T314
        // T330
        HelpText("settings.panoramaSteering", io.github.jasondorjeshort.dystopo.app.panorama.PanoramaStrings.STEERING, at(SettingsGroup.NAVIGATION, io.github.jasondorjeshort.dystopo.app.panorama.PanoramaStrings.STEERING), show = page(SettingsGroup.NAVIGATION)) {
            io.github.jasondorjeshort.dystopo.app.panorama.PanoramaStrings.STEERING_HELP
        },
        // end T330
        // T337
        HelpText("settings.pressureUnit", "Pressure units", at(SettingsGroup.DISPLAY, "Pressure units"), show = page(SettingsGroup.DISPLAY)) {
            PRESSURE_UNIT_HELP
        },
        // end T337
        // T388
        HelpText("settings.coordinateFormat", "Coordinate format", at(SettingsGroup.DISPLAY, "Coordinate format"), show = page(SettingsGroup.DISPLAY)) {
            COORDINATE_FORMAT_HELP
        },
        // end T388
        // T471
        HelpText("settings.volumeKeysZoom", VOLUME_KEYS_ZOOM_LABEL, at(SettingsGroup.MAP, VOLUME_KEYS_ZOOM_LABEL), show = page(SettingsGroup.MAP)) {
            VOLUME_KEYS_ZOOM_HELP
        },
        // end T471
        // T515
        HelpText("settings.skyPeakNames", io.github.jasondorjeshort.dystopo.app.horizon.PeakNamesText.LABEL, at(SettingsGroup.NAVIGATION, io.github.jasondorjeshort.dystopo.app.horizon.PeakNamesText.LABEL), show = page(SettingsGroup.NAVIGATION), keywords = listOf("labels", "density", "summits", "mountains")) {
            io.github.jasondorjeshort.dystopo.app.horizon.PeakNamesText.HELP
        },
        // end T515
        // T526
        HelpText("settings.busyRoads", BUSY_ROADS_LABEL, at(SettingsGroup.NAVIGATION, BUSY_ROADS_LABEL), show = page(SettingsGroup.NAVIGATION), keywords = listOf("traffic", "highway", "cycling", "walking", "hiking")) {
            BUSY_ROADS_HELP
        },
        // end T526
        // T530
        HelpText("settings.aircraftDistance", AIRCRAFT_DISTANCE_LABEL, at(SettingsGroup.DATA, AIRCRAFT_DISTANCE_LABEL), show = page(SettingsGroup.DATA), keywords = listOf("flights", "aircraft", "planes", "update", "move", "interval", "requests")) {
            AIRCRAFT_DISTANCE_HELP
        },
        // end T530
        // T548
        HelpText("settings.skyWater", io.github.jasondorjeshort.dystopo.app.horizon.WaterText.SETTINGS_LABEL, at(SettingsGroup.NAVIGATION, io.github.jasondorjeshort.dystopo.app.horizon.WaterText.SETTINGS_LABEL), show = page(SettingsGroup.NAVIGATION), keywords = listOf("lake", "river", "sea", "ocean", "panorama", "horizon")) {
            io.github.jasondorjeshort.dystopo.app.horizon.WaterText.HELP
        },
        // end T548
    )
}

// T337: the Pressure units row's line and help (the help's first sentence is the Plan's).
internal const val PRESSURE_UNIT_LINE = "air pressure on the readout bar and in the pressure-fall warning"
internal const val PRESSURE_UNIT_HELP = "Pressure is separate from feet and metres: this sets the unit of the air pressure on the readout bar, " +
    "the pressure-fall warning and its help. mbar and hPa are the same number; inHg is inches of mercury, mmHg millimetres of mercury."

/**
 * T337: how far a climb drops the pressure by a round step in [p], for the barometer's help: "1 mbar every 8 m" (or
 * 27 ft), "0.1 inHg every 28 m" (92 ft), "1 mmHg every 11 m" (36 ft): about 8.3 m a hPa low down, in the user's [units].
 */
internal fun pressurePerClimb(p: io.github.jasondorjeshort.dystopo.render.PressureUnit, units: ContourUnits): String {
    val step = if (p == io.github.jasondorjeshort.dystopo.render.PressureUnit.INHG) 0.1 else 1.0
    val metres = step * p.hPaPer * 8.3
    val amount = if (step < 1) "0.1" else "1"
    return "$amount ${p.symbol} every ${io.github.jasondorjeshort.dystopo.render.UnitFormat.elevation(metres, units)}"
}
// end T337

// T388: the Coordinate format row's choices, line and help (WGS 84 named once; the examples are Paradise at Mount Rainier).
internal fun coordinateFormatLabel(f: io.github.jasondorjeshort.dystopo.geo.CoordinateFormat): String = when (f) {
    io.github.jasondorjeshort.dystopo.geo.CoordinateFormat.DECIMAL -> "Decimal degrees"
    io.github.jasondorjeshort.dystopo.geo.CoordinateFormat.DEGREES_MINUTES -> "Degrees, minutes"
    io.github.jasondorjeshort.dystopo.geo.CoordinateFormat.DMS -> "Deg, min, sec"
    io.github.jasondorjeshort.dystopo.geo.CoordinateFormat.UTM -> "UTM"
}
internal const val COORDINATE_FORMAT_LINE = "how a position reads on the glance view, a long press and a waypoint"

/** The help's examples are the formatter's own text at Paradise, so they cannot drift from what the app shows. */
internal val COORDINATE_FORMAT_HELP: String = run {
    val f = io.github.jasondorjeshort.dystopo.geo.CoordinateFormat.entries.associateWith { it.format(46.786, -121.735) }
    "Every position the app shows reads in this format, in WGS 84, the GPS standard. Paradise at Mount Rainier reads " +
        "${f[io.github.jasondorjeshort.dystopo.geo.CoordinateFormat.DECIMAL]}; ${f[io.github.jasondorjeshort.dystopo.geo.CoordinateFormat.DEGREES_MINUTES]}; " +
        "${f[io.github.jasondorjeshort.dystopo.geo.CoordinateFormat.DMS]}; or ${f[io.github.jasondorjeshort.dystopo.geo.CoordinateFormat.UTM]} " +
        "(UTM: zone, band, metres east, metres north)."
}
// end T388

/** T57: the snap distances the sheet offers (any value in [AppSettings.ROUTE_SNAP_RANGE] through `/settings`). */
private val SNAP_CHOICES = listOf(300, 500, 1000)
private val STALE_CHOICES = listOf(15, 30, 60, 120) // T91
private val SNOOZE_CHOICES = listOf(5, 10, 30)

/**
 * T163: a value typed into a row (the deadline's time, a margin outside the presets): a small field and Set. [submit]
 * applies the text and returns null, or returns what is wrong with it, shown under the field.
 */
@Composable
private fun TypedValue(initial: String, placeholder: String, keyboard: KeyboardType, suffix: String? = null, submit: (String) -> String?) {
    var text by remember(initial) { mutableStateOf(initial) }
    var error by remember { mutableStateOf<String?>(null) }
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            BasicTextField(
                text, { text = it; error = null },
                singleLine = true,
                textStyle = TextStyle(color = Ink, fontSize = 14.sp),
                keyboardOptions = KeyboardOptions(keyboardType = keyboard, imeAction = ImeAction.Done),
                keyboardActions = androidx.compose.foundation.text.KeyboardActions(onDone = { error = submit(text) }),
                decorationBox = { inner ->
                    Box {
                        if (text.isEmpty()) BasicText(placeholder, style = TextStyle(color = Muted, fontSize = 14.sp))
                        inner()
                    }
                },
                modifier = Modifier.widthIn(min = 64.dp, max = 96.dp).background(Color.White, RoundedCornerShape(6.dp)).border(1.dp, Line, RoundedCornerShape(6.dp)).padding(horizontal = 10.dp, vertical = 8.dp),
            )
            suffix?.let { BasicText(it, Modifier.padding(horizontal = 6.dp), style = TextStyle(color = Ink, fontSize = 14.sp)) }
            Option("Set", false) { error = submit(text) }
        }
        error?.let { BasicText(it, style = TextStyle(color = Color(0xFFB0302A), fontSize = 12.sp)) }
    }
}

private fun stepScale(scale: Double, dir: Int): Double =
    (Math.round((scale + 0.1 * dir) * 10) / 10.0).coerceIn(MapLibreStyle.MIN_TEXT_SCALE, MapLibreStyle.MAX_TEXT_SCALE)

/**
 * A row: its label, the hint under it, then its choices. T103: the choices wrap onto further lines instead of
 * running off the right edge (the label used to sit in a fixed column to their left, which at font scale 2.0
 * pushed "1 km" and "120 s" out of the sheet). T109: [help] is the key of the row's help pop-up ([SETTINGS_HELP]);
 * its question mark sits right after the label, clear of the choices.
 */
@Composable
@OptIn(ExperimentalLayoutApi::class)
private fun Setting(label: String, hint: String?, help: String? = null, options: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            BasicText(label, Modifier.weight(1f, fill = false), style = TextStyle(color = Ink, fontSize = 14.sp, fontWeight = FontWeight.Medium))
            help?.let { HelpIcon(it) }
        }
        hint?.let { BasicText(it, style = TextStyle(color = Muted, fontSize = 11.sp)) }
        // T109: 6 dp more under a help icon, so its 48 dp target stays clear of the choices' own touch targets.
        FlowRow(Modifier.padding(top = if (help != null) 8.dp else 2.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) { options() }
    }
}

/**
 * T223: the one control for a boolean, on every settings page and the Map page: On then Off, the state shown by which of
 * the two named buttons is filled (and, for a screen reader, is selected), never by the colour of one button alone.
 */
@Composable
internal fun OnOff(on: Boolean, set: (Boolean) -> Unit) {
    Option("On", on) { set(true) }
    Option("Off", !on) { set(false) }
}

@Composable
internal fun Option(label: String, selected: Boolean, onClick: () -> Unit) {
    BasicText(
        label,
        softWrap = false, // T57: "0.62 mi" on one line
        style = TextStyle(color = if (selected) Paper else Ink, fontSize = 14.sp, fontWeight = FontWeight.Medium),
        modifier = Modifier
            .background(if (selected) Accent else Color(0xEEFFFCF5), RoundedCornerShape(16.dp))
            .border(1.dp, if (selected) Accent else Line, RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .then(if (selected) Modifier.semantics { this.selected = true } else Modifier) // T223: a state that is not only a colour
            .padding(horizontal = 14.dp, vertical = 8.dp),
    )
}

/** A link in the sheet's header ("‹ Settings"). */
@Composable
internal fun HeaderLink(label: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    BasicText(label, modifier.clickable(onClick = onClick).padding(vertical = 6.dp).widthIn(min = 48.dp), style = TextStyle(color = LinkBlue, fontSize = 15.sp, fontWeight = FontWeight.SemiBold))
}

internal val Ink = Color(0xFF2B2420)
internal val Muted = Color(0xFF6B5A4A)
internal val Paper = Color(0xFFFFFCF5)
internal val Accent = Color(0xFF7A4E2D)
internal val Line = Color(0xFFE2D8C6)
private val Selected = Color(0xFFF1E6D3)
internal val LinkBlue = Color(0xFF2C7BB6)

// T526: the Busy roads row's label, choices (label and the line under the title) and help (ADR 0031 strings, the owner's
// to adjust), in the order the row shows them.
internal const val BUSY_ROADS_LABEL = "Busy roads"
internal val BUSY_ROADS_CHOICES: List<Triple<io.github.jasondorjeshort.dystopo.routing.BusyRoads, String, String>> = listOf(
    Triple(io.github.jasondorjeshort.dystopo.routing.BusyRoads.AVOID, "Avoid", "Walks and rides keep to quieter roads and trails unless the way round is much longer."),
    Triple(io.github.jasondorjeshort.dystopo.routing.BusyRoads.BALANCED, "Balanced", "Main roads where they save real distance or climb; quieter roads and trails otherwise."),
    Triple(io.github.jasondorjeshort.dystopo.routing.BusyRoads.PREFER, "Prefer", "Walks and rides take main roads more readily, for a shorter or flatter way."),
)
internal const val BUSY_ROADS_HELP = "How routes on foot and by bike treat busy roads, highways and main roads. Balanced weighs their " +
    "traffic against the distance and climb they save. Avoid keeps to quieter roads and trails unless the detour is much " +
    "longer; Prefer takes main roads more readily. Drives are not affected. Routes your server plans follow it too."
// end T526
// T530: the Flight tracking: Distance row's label, line and help (ADR 0031 strings, the owner's to adjust).
internal const val AIRCRAFT_DISTANCE_LABEL = "Flight tracking: Distance"
internal const val AIRCRAFT_DISTANCE_LINE = "after the view moves this far, flights are asked for again without waiting for the refresh"
internal const val AIRCRAFT_DISTANCE_HELP = "Besides each refresh, flights are asked for again once the place you look at moves " +
    "this far from the last answer, or leaves the area last asked for. A move asks after 2 seconds of rest, never within 10 " +
    "seconds of the last request, and counts toward the daily allowance. Off: the refresh alone."
// end T530
