package io.github.jasondorjeshort.dystopo.app.horizon

import androidx.compose.foundation.background // T548
import androidx.compose.foundation.border // T548
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.jasondorjeshort.dystopo.app.ClockFormat
import io.github.jasondorjeshort.dystopo.app.firstrun.Screens // T548
import io.github.jasondorjeshort.dystopo.app.gnss.Gnss
import io.github.jasondorjeshort.dystopo.app.gnss.GnssPalette
import io.github.jasondorjeshort.dystopo.app.gnss.GnssText
import io.github.jasondorjeshort.dystopo.app.help.HelpIcon
import io.github.jasondorjeshort.dystopo.horizon.PeakRim
import io.github.jasondorjeshort.dystopo.render.ContourUnits
import io.github.jasondorjeshort.dystopo.render.UnitFormat
import java.time.LocalDate

// T325: the sections of the sky view's scrolling area, each on its own, cut from HorizonScreen.kt with no change in what
// they draw (the Satellites section is `app/gnss/`'s SatellitesSection). A host shows a section for each layer it offers.
// Each takes its help key as `help` (the registry's test finds a text by `help = "key"` in the file that declares it,
// the host's: HORIZON_HELP's `horizon.peaks`, `horizon.sun` and `horizon.flights` are HorizonScreen.kt's).

/** T308: the sun's path colour: a warm amber, legible on the day and the night paper (the plot's path and the Sun section's legend). */
internal fun sunColour(night: Boolean): Color = if (night) Color(0xFFE6A84E) else Color(0xFFB8641A)

/** T312: the emergency ring's colour (the shape carries the meaning; the red adds to it). */
internal val EMERGENCY = Color(0xFFD0021B)

@Composable
private fun SectionHead(title: String, pal: GnssPalette, extra: String? = null, help: @Composable () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        BasicText(title, style = TextStyle(color = pal.ink, fontSize = 18.sp, fontWeight = FontWeight.SemiBold))
        extra?.let { BasicText("  $it", style = TextStyle(color = pal.muted, fontSize = 14.sp)) }
        help()
    }
}

/** The Peaks section's first line (T340: one function, so `GET /panorama` `peaksLine` reads what the section says). */
fun peaksLine(h: Gnss.HorizonState?, peaks: HorizonData.Peaks?, units: ContourUnits, rangeM: Double): String = when {
    h == null -> HorizonText.PEAKS_WORKING
    h.profile == null -> HorizonText.PEAKS_NO_TERRAIN
    peaks == null -> HorizonText.PEAKS_WORKING
    peaks.reason == HorizonText.PEAKS_NONE -> listOfNotNull(HorizonText.peaksNone(units, rangeM), HorizonData.namesFrom(peaks.maps, peaks.kinds)).joinToString(" ")
    peaks.reason != null -> peaks.reason
    else -> listOfNotNull(HorizonText.peaksCount(peaks.candidates.size, units, rangeM), HorizonData.namesFrom(peaks.maps, peaks.kinds)).joinToString(" ") // T352
}

/**
 * T309: the peaks in view or just out of sight: how many, then each (name, height, distance, bearing) closest first; a tap
 * picks one ([HorizonUi.selected], the key [HorizonUi.keyOf]), bold while the plot names it ([HorizonUi.namedKeys]).
 * T325: [h] the horizon the peaks were found on, [peaks] those found, [selected] the picked key. T326: [rangeM] the host's
 * reach, as the count's line says it (the Horizon view's 30 km, the Panorama's view range). T344: [onRow] a row's tap in
 * place of the pick's toggle (the List view: the peak picked and shown in the Panorama); null: the toggle.
 */
@Composable
fun PeaksSection(
    h: Gnss.HorizonState?, peaks: HorizonData.Peaks?, selected: String?, pal: GnssPalette, units: ContourUnits, help: String,
    rangeM: Double = io.github.jasondorjeshort.dystopo.dem.Horizon.DEFAULT_RANGE_M,
    onRow: ((key: String, p: io.github.jasondorjeshort.dystopo.dem.PeakView) -> Unit)? = null, // T344
    /** T408: the view looks down: each row says how far below the level the peak stands ("8° below"). */
    down: Boolean = false,
) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        SectionHead(HorizonText.PEAKS, pal) { HelpIcon(help) }
        BasicText(peaksLine(h, peaks, units, rangeM), style = TextStyle(color = pal.ink, fontSize = 14.sp))
        val named = HorizonUi.namedKeys
        for (p in peaks?.candidates.orEmpty()) {
            val key = HorizonUi.keyOf(p)
            val chosen = key == selected
            Column(
                Modifier.fillMaxWidth().heightIn(min = 48.dp).semantics { this.selected = chosen }
                    .clickable(role = Role.Button) { if (onRow != null) onRow(key, p) else HorizonUi.selected = if (chosen) null else key }.padding(vertical = 4.dp),
            ) {
                BasicText(
                    p.peak.name, style = TextStyle(color = if (chosen) pal.link else pal.ink, fontSize = 15.sp, fontWeight = if (key in named || chosen) FontWeight.Bold else FontWeight.Normal),
                )
                BasicText(
                    "${UnitFormat.elevation(p.eleM, units)} · ${UnitFormat.distance(p.distanceM, units)} · ${GnssText.compassPoint(p.bearingDeg)} ${Math.round(p.bearingDeg) % 360}°" +
                        (if (down) " · ${HorizonText.below(p.angleDeg)}" else "") +
                        if (PeakRim.inSight(p)) "" else " · ${HorizonText.JUST_OUT_OF_SIGHT}",
                    style = TextStyle(color = pal.muted, fontSize = 13.sp),
                )
            }
        }
    }
}

/** T419: the Towns and cities section's first line (one function, so the routes read what the section says). */
fun townsLine(h: Gnss.HorizonState?, peaks: HorizonData.Peaks?, units: ContourUnits, rangeM: Double): String = when {
    h == null || peaks == null -> HorizonText.TOWNS_WORKING
    h.profile == null -> HorizonText.PEAKS_NO_TERRAIN
    peaks.reason != null && peaks.reason != HorizonText.PEAKS_NONE -> peaks.reason
    peaks.towns.isEmpty() -> HorizonText.townsNone(units, rangeM)
    else -> HorizonText.townsCount(peaks.towns.size, units, rangeM)
}

/**
 * T419: the towns and cities in view, closest first: how many, then each (name; kind, distance, bearing, and how far below
 * the level when the view looks down), bold while the view names it ([named]: `HorizonData.townKey`s). A row is a line to
 * read, not a pick (a town has no card yet). [h] the horizon they were found on, [peaks] the read that carried them.
 */
@Composable
fun TownsSection(
    h: Gnss.HorizonState?, peaks: HorizonData.Peaks?, pal: GnssPalette, units: ContourUnits, help: String,
    rangeM: Double = io.github.jasondorjeshort.dystopo.dem.Horizon.DEFAULT_RANGE_M,
    named: Set<String> = HorizonUi.townNames.map { HorizonData.townKey(it) }.toSet(),
    down: Boolean = false,
) {
    Column(Modifier.fillMaxWidth().testTag("townsSection"), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        SectionHead(HorizonText.TOWNS, pal) { HelpIcon(help) }
        BasicText(townsLine(h, peaks, units, rangeM), style = TextStyle(color = pal.ink, fontSize = 14.sp))
        for (t in peaks?.towns.orEmpty()) {
            Column(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(vertical = 4.dp)) {
                BasicText(
                    t.town.name,
                    style = TextStyle(color = pal.ink, fontSize = 15.sp, fontStyle = androidx.compose.ui.text.font.FontStyle.Italic, fontWeight = if (HorizonData.townKey(t) in named) FontWeight.Bold else FontWeight.Normal),
                )
                BasicText(
                    "${HorizonText.townKind(t.town.kind, t.town.capital)} · ${UnitFormat.distance(t.view.distanceM, units)} · ${GnssText.compassPoint(t.view.bearingDeg)} ${Math.round(t.view.bearingDeg) % 360}°" +
                        (if (down) " · ${HorizonText.below(t.view.angleDeg)}" else "") +
                        if (t.inSight) "" else " · ${HorizonText.JUST_OUT_OF_SIGHT}",
                    style = TextStyle(color = pal.muted, fontSize = 13.sp),
                )
            }
        }
    }
}

/**
 * T312: the flights on the plot, closest first (as the Peaks list): how many, or the feed's state; then each: a dot as the
 * plot draws it (an emergency's ring too), the label (bold when picked), and distance, bearing, angle, altitude in the
 * user's units, the kind and an emergency's line; a tap opens its card ([HorizonUi.selectedFlight], [selected] its hex).
 */
@Composable
fun FlightsSection(f: HorizonData.Flights, havePosition: Boolean, selected: String?, pal: GnssPalette, units: ContourUnits, help: String) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        SectionHead(HorizonText.FLIGHTS, pal) { HelpIcon(help) }
        val line = when {
            !havePosition -> HorizonText.FLIGHTS_NO_POSITION
            f.list.isNotEmpty() -> HorizonText.flightsCount(f.list.size, f.range, units, f.down) // T499: below you, looking down
            f.message != null -> f.message
            else -> HorizonText.flightsNone(f.range, units, f.down)
        }
        BasicText(line, style = TextStyle(color = pal.ink, fontSize = 14.sp))
        // A feed that is offline, stopped or limited says so above the rows it still holds.
        if (f.list.isNotEmpty() && f.message != null) BasicText(f.message, style = TextStyle(color = pal.muted, fontSize = 13.sp))
        for (s in f.list) {
            val chosen = s.hex == selected
            val emergency = s.aircraft.report.emergency
            Row(
                Modifier.fillMaxWidth().heightIn(min = 48.dp).semantics { this.selected = chosen }
                    .clickable(role = Role.Button) { HorizonUi.selectedFlight = if (chosen) null else s.hex }.padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                androidx.compose.foundation.Canvas(Modifier.size(24.dp)) {
                    val c = Offset(size.width / 2, size.height / 2)
                    val r = 4.5.dp.toPx()
                    val colour = altitudeColour(s.aircraft.altitudeM)
                    if (s.hollow) {
                        drawCircle(pal.sky, r, c)
                        drawCircle(colour, r - 1.dp.toPx(), c, style = Stroke(2.dp.toPx()))
                    } else {
                        drawCircle(colour, r, c)
                        drawCircle(pal.ink, r, c, style = Stroke(1.dp.toPx()))
                    }
                    if (emergency != null) drawCircle(EMERGENCY, r + 4.dp.toPx(), c, style = Stroke(2.dp.toPx()))
                }
                Column(Modifier.weight(1f).padding(start = 6.dp)) {
                    BasicText(
                        s.label + (emergency?.let { " · ${it.line} (${it.squawk})" } ?: ""),
                        style = TextStyle(color = if (chosen) pal.link else pal.ink, fontSize = 15.sp, fontWeight = if (chosen || emergency != null) FontWeight.Bold else FontWeight.Normal),
                    )
                    BasicText(
                        listOfNotNull(
                            HorizonText.kind(s.aircraft.report.kind),
                            HorizonText.flightLine(s.distanceM, s.bearingDeg, s.elevationDeg, HorizonData.altitudeText(s, units), s.hidden, s.aircraft.ageS.takeIf { s.stale }, units),
                        ).joinToString(" · "),
                        style = TextStyle(color = pal.muted, fontSize = 13.sp),
                    )
                }
            }
        }
    }
}

/**
 * The sun's day: where it is now, when it clears and leaves the terrain (and any gaps), and the flat horizon's times.
 * T325: [havePosition] whether the view has a point, [day] the sun's day there ([HorizonData.sunFor]), [now] the sun now,
 * [fn] the horizon's angle at a bearing (null: no terrain), [tick] the view's clock (read so the section is read again).
 */
@Composable
fun SunSection(
    havePosition: Boolean, day: HorizonData.SunDay?, now: io.github.jasondorjeshort.dystopo.nav.Sun.Position?, fn: ((Double) -> Double)?, pal: GnssPalette, night: Boolean, tick: Int, help: String,
    /** T327: the sun now's line as a row (48 dp) whose tap calls this while the sun is up (the Panorama's target); null: a plain line. */
    onNow: (() -> Unit)? = null,
    /** T327: the sun is the host's target (the row reads selected, in the link colour). */
    nowChosen: Boolean = false,
) {
    @Suppress("UNUSED_VARIABLE") val t = tick
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        val dateText = day?.let { d ->
            val date = LocalDate.of(d.sun.year, d.sun.month, d.sun.day)
            if (HorizonUi.date == null) HorizonText.TODAY else date.format(java.time.format.DateTimeFormatter.ofPattern("d MMM yyyy", java.util.Locale.getDefault()))
        }
        SectionHead(HorizonText.SUN, pal, dateText) { HelpIcon(help) }
        if (!havePosition || day == null) {
            BasicText(HorizonText.SUN_NO_POSITION, style = TextStyle(color = pal.ink, fontSize = 14.sp))
            return@Column
        }
        val style = TextStyle(color = pal.ink, fontSize = 14.sp)
        val c = { ms: Long -> ClockFormat.text(ms) }
        if (HorizonUi.date == null && now != null) {
            val line = HorizonText.sunNow(now.apparentAltitudeDeg, now.azimuthDeg, fn?.invoke(now.azimuthDeg)) // T533: by the drawn horizon there
            if (onNow != null && HorizonText.sunUp(now.apparentAltitudeDeg, fn?.invoke(now.azimuthDeg))) {
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 48.dp).semantics { this.selected = nowChosen }.clickable(role = Role.Button) { onNow() }.padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    BasicText(line, Modifier.weight(1f), style = style.copy(color = if (nowChosen) pal.link else pal.ink, fontWeight = if (nowChosen) FontWeight.Bold else FontWeight.Normal))
                }
            } else BasicText(line, style = style)
        }
        val td = day.sun.terrain
        if (day.sun.onTerrain) {
            when {
                td.alwaysUp -> BasicText(HorizonText.SUN_ALL_DAY, style = style)
                td.sunlit.isEmpty() -> BasicText(HorizonText.SUN_NEVER, style = style)
                else -> {
                    BasicText(HorizonText.terrainTimes(td.sunriseMs?.let(c), td.sunsetMs?.let(c)), style = style.copy(fontWeight = FontWeight.SemiBold))
                    for (g in td.gaps) BasicText(HorizonText.gap(c(g.span.startMs), c(g.span.endMs), g.bearingDeg), style = style)
                    BasicText(HorizonText.sunMinutes(td.sunMinutes), style = style)
                }
            }
        } else BasicText(HorizonText.SUN_FLAT_ONLY, style = TextStyle(color = pal.muted, fontSize = 13.sp))
        BasicText(HorizonText.flat(td.flat.sunriseMs?.let(c), td.flat.sunsetMs?.let(c)), style = style)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            androidx.compose.foundation.Canvas(Modifier.width(28.dp).heightIn(min = 14.dp)) {
                drawLine(sunColour(night), Offset(0f, size.height / 2), Offset(size.width, size.height / 2), 2.5.dp.toPx(), cap = StrokeCap.Round)
            }
            BasicText(HorizonText.SUN_LEGEND, Modifier.weight(1f), style = TextStyle(color = pal.muted, fontSize = 13.sp))
        }
    }
}

// T548
/**
 * T548 (ADR 0087 item 7; ADR 0031: built in alpha, the owner adjusts the words): the Water layer's words, and the line under
 * its button naming why no water is drawn, with its lift. The line's cases are `water.reason`'s in `GET /panorama` and
 * `GET /horizon` ([reason] refines T546's `noMap` into the two cases a lift differs for): `none` (none in sight), `noMap`
 * (no map here holds water: Offline maps, or Settings › Sources), [REASON_PAUSED] (the online map paused: the session's data
 * limit or mobile data, Settings › Sources) and [REASON_ALOFT] (in the air the views read downloaded maps only, to
 * [io.github.jasondorjeshort.dystopo.horizon.LookDown.NAMES_M]: download a map, or land). `off` and `waiting` show no line
 * (the button says the first; the second passes). ADR 0087's `range` (water to 30 km) is not built: T546 stayed under the line.
 */
object WaterText {
    /** The layer button's label in each sky view. */
    const val LABEL = "Water"

    /** The Settings row's label and its line. */
    const val SETTINGS_LABEL = "Water in the sky views"
    const val SETTINGS_LINE = "lakes, rivers and the sea in the Panorama and Horizon views"

    const val HELP = "Lakes, rivers and the sea in the Panorama and the Horizon view, drawn only where you can see them and " +
        "paler with distance. They come from the maps the views read peak names from; nothing more is downloaded. When none " +
        "shows, a line under the Water button says why. The Water button in each view turns this setting."

    /** `water.reason`: the online map paused (the session's data limit reached, or mobile data off for it). */
    const val REASON_PAUSED = "paused"

    /** `water.reason`: in the air, from downloaded maps only. */
    const val REASON_ALOFT = "aloft"

    const val NO_MAP = "No map here holds water. Download one in ${Screens.OFFLINE_MAPS}, or let the phone read the online map in ${Screens.SETTINGS} › ${Screens.SOURCES}."
    const val PAUSED_LIMIT = "Online map paused: this session's data limit is reached. Raise it in ${Screens.SETTINGS} › ${Screens.SOURCES}."
    const val PAUSED_MOBILE = "Online map paused: mobile data is off for it. Turn it on in ${Screens.SETTINGS} › ${Screens.SOURCES}."

    /** "No water in sight within 30.0 km." (the Peaks line's distance, [HorizonText.range]) */
    fun none(units: ContourUnits, rangeM: Double): String = "No water in sight within ${HorizonText.range(units, rangeM)}."

    /** "In the air, water comes from downloaded maps only, to 120 km. Download a map here, or land." */
    fun aloft(units: ContourUnits): String =
        "In the air, water comes from downloaded maps only, to ${HorizonText.range(units, io.github.jasondorjeshort.dystopo.horizon.LookDown.NAMES_M)}. Download a map here, or land."

    /**
     * Pure: `water.reason` for a worked-out water whose own reason is [found] (T546's `none`, `noMap` or null), [aloft] and
     * the online map's refusal now [paused]: `noMap` aloft is [REASON_ALOFT], with the online map paused [REASON_PAUSED].
     */
    fun reason(found: String?, aloft: Boolean, paused: OnlinePeaks.Refusal?): String? = when {
        found != SkyWater.REASON_NO_MAP -> found
        aloft -> REASON_ALOFT
        paused != null -> REASON_PAUSED
        else -> found
    }

    /** [reason] for [w] with the online map's state now. */
    fun reason(w: SkyWater.Water): String? = reason(w.reason, w.aloft, if (w.reason == SkyWater.REASON_NO_MAP && !w.aloft) paused() else null)

    /** Pure: the line for [reason] ([paused] the refusal behind [REASON_PAUSED]), or null for none. */
    fun line(reason: String?, rangeM: Double, units: ContourUnits, paused: OnlinePeaks.Refusal?): String? = when (reason) {
        SkyWater.REASON_NONE -> none(units, rangeM)
        SkyWater.REASON_NO_MAP -> NO_MAP
        REASON_PAUSED -> if (paused == OnlinePeaks.Refusal.LIMIT) PAUSED_LIMIT else PAUSED_MOBILE
        REASON_ALOFT -> aloft(units)
        else -> null
    }

    /** The line under the Water button for [w] (null: the layer off, still working, or water drawn). */
    fun lineFor(w: SkyWater.Water?, units: ContourUnits): String? {
        if (!SkyWater.on || w == null) return null
        val p = if (w.reason == SkyWater.REASON_NO_MAP && !w.aloft) paused() else null
        return line(reason(w.reason, w.aloft, p), w.rangeM, units, p)
    }

    /**
     * The online map's refusal now that a lift in Settings › Sources clears: the public sources' session data limit reached,
     * or mobile data off for them on a mobile network (`OnlinePeaks.refusalOf`'s two; a server set has neither); else null.
     */
    fun paused(): OnlinePeaks.Refusal? = runCatching {
        val service = io.github.jasondorjeshort.dystopo.app.online.OnlineService.get()
        if (service.fetcher?.server != io.github.jasondorjeshort.dystopo.app.online.DirectSources.SERVER) return@runCatching null
        val ds = service.direct
        when {
            ds.blockedOnMobile() -> OnlinePeaks.Refusal.MOBILE_OFF
            ds.http.sessionBytes >= ds.sessionCapBytes -> OnlinePeaks.Refusal.LIMIT
            else -> null
        }
    }.getOrNull()
}

/** T548: sets `skyWater` as its row does (off the main thread; the apply writes `SkyWater.on` and both views draw again). */
fun setSkyWater(on: Boolean) {
    Thread({
        io.github.jasondorjeshort.dystopo.app.SettingsRoutes(io.github.jasondorjeshort.dystopo.app.DystopoApp.instance)
            .applyByUser(io.github.jasondorjeshort.dystopo.app.SettingsRoutes.Parsed.Ok.of(io.github.jasondorjeshort.dystopo.app.AppSettings.SKY_WATER, on))
    }, "dystopo-sky-water").start()
}

/**
 * T548: the Water button, drawn as the layer toggles' buttons are (`LayerToggles`: "✓ Water" filled while on, at least
 * 48 dp tall, tag `horizonLayer.water`, a switch to screen readers) and standing in their row (its `extra`): the synced
 * `skyWater` (one key for every sky view, ADR 0068). Never muted: water is drawn at a chosen point and looking down too.
 */
@Composable
fun WaterToggle(pal: GnssPalette) {
    @Suppress("UNUSED_VARIABLE") val rev = io.github.jasondorjeshort.dystopo.app.SettingsUi.revision
    val on = io.github.jasondorjeshort.dystopo.app.AppSettings.skyWater
    androidx.compose.foundation.layout.Box(
        Modifier.heightIn(min = 48.dp).testTag("horizonLayer.water")
            .semantics { this.selected = on }
            .clickable(role = Role.Switch) { setSkyWater(!on) },
        contentAlignment = Alignment.Center,
    ) {
        val shape = androidx.compose.foundation.shape.RoundedCornerShape(16.dp)
        BasicText(
            (if (on) "✓ " else "") + WaterText.LABEL,
            style = TextStyle(color = if (on) pal.paper else pal.ink, fontSize = 14.sp, fontWeight = if (on) FontWeight.Bold else FontWeight.Medium),
            modifier = Modifier.background(if (on) pal.ink else pal.card, shape)
                .border(1.dp, if (on) pal.ink else pal.line, shape)
                .padding(horizontal = 10.dp, vertical = 8.dp),
        )
    }
}

/**
 * T548: the line under the layer toggles naming why no water is drawn, with its lift ([WaterText.lineFor]; tag
 * `skyWaterLine`, muted 13 sp as the toggles' sentence); nothing while the layer is off, working, or drawing water.
 */
@Composable
fun WaterLine(water: SkyWater.Water?, pal: GnssPalette, units: ContourUnits) {
    @Suppress("UNUSED_VARIABLE") val r = SkyWater.revision
    @Suppress("UNUSED_VARIABLE") val s = io.github.jasondorjeshort.dystopo.app.SettingsUi.revision
    val text = WaterText.lineFor(water, units) ?: return
    BasicText(text, Modifier.testTag("skyWaterLine"), style = TextStyle(color = pal.muted, fontSize = 13.sp))
}
// end T548
