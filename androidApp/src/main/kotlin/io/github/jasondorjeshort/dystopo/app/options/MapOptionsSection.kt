package io.github.jasondorjeshort.dystopo.app.options

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.jasondorjeshort.dystopo.app.AppSettings
import io.github.jasondorjeshort.dystopo.app.SettingsUi
import io.github.jasondorjeshort.dystopo.app.help.HelpIcon
import io.github.jasondorjeshort.dystopo.app.help.HelpText
import io.github.jasondorjeshort.dystopo.app.settings.OnOff
import io.github.jasondorjeshort.dystopo.app.settings.Option
import io.github.jasondorjeshort.dystopo.app.settings.SettingsGroup
import io.github.jasondorjeshort.dystopo.maplibre.ContourLabelDensity
import io.github.jasondorjeshort.dystopo.maplibre.MapOptions
import io.github.jasondorjeshort.dystopo.render.SlopeShading
import io.github.jasondorjeshort.dystopo.tiles.HillshadeMode
import io.github.jasondorjeshort.dystopo.tiles.ShadeTiles
import java.util.Locale
import kotlin.math.roundToInt

/**
 * T47: the map options section of the settings sheet. Every choice goes through [change] as the same
 * key/value pair `POST /settings` takes ([MapOptions.KEYS]), so the sheet and the debug route apply options
 * the same way.
 *
 * T104: the slope shading is off, avalanche slope angle or steepness, with a legend of its bands and the line
 * that it is not an avalanche forecast ([SlopeLegend]). Each row puts its label above its choices and the
 * choices in a [FlowRow], so at a large font scale they wrap instead of squeezing the last one.
 *
 * The options come from [AppSettings.mapOptions], which is not Compose state, and the caller passes the same
 * [change] lambda every time, so without more Compose skips this section when the sheet recomposes after a change:
 * a tapped chip applied its setting while the chips, caption and legend kept showing the old one until the sheet
 * was reopened. Reading [SettingsUi.revision] (bumped after every applied change) here makes the section recompose
 * with the sheet.
 *
 * T223: every boolean here is the settings rows' [OnOff] pair, and every other choice their [Option]: a layer was a chip
 * told on from off by its colour alone.
 */
@Composable
fun MapOptionsSection(change: (Map<String, Any?>) -> Unit) {
    @Suppress("UNUSED_VARIABLE") val revision = SettingsUi.revision // recompose after each applied change
    val o = AppSettings.mapOptions
    val units = AppSettings.units
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        BasicText("Map", style = TextStyle(color = Ink, fontSize = 15.sp, fontWeight = FontWeight.Bold))
        OptionRow("Hillshade", null, help = "map.hillshade") {
            for (m in HillshadeMode.entries) {
                Option(m.key.replaceFirstChar { it.uppercase() }, o.hillshade == m) { change(mapOf("hillshade" to m.key)) }
            }
        }
        if (o.hillshade != HillshadeMode.OFF) {
            OptionRow("Intensity", null, help = "map.intensity") {
                Stepper(
                    String.format(Locale.US, "%d%%", Math.round(o.hillshadeIntensity * 100)), 56,
                    { change(mapOf("hillshadeIntensity" to step(o.hillshadeIntensity, -0.1))) },
                    { change(mapOf("hillshadeIntensity" to step(o.hillshadeIntensity, 0.1))) },
                )
            }
        }
        OptionRow("Slope shading", SAFETY_LINE, help = "map.slope") {
            Option("Off", o.slope == SlopeShading.OFF) { change(mapOf("slope" to SlopeShading.OFF.key)) }
            Option("Avalanche", o.slope == SlopeShading.AVALANCHE) { change(mapOf("slope" to SlopeShading.AVALANCHE.key)) }
            Option("Steepness", o.slope == SlopeShading.STEEPNESS) { change(mapOf("slope" to SlopeShading.STEEPNESS.key)) }
        }
        if (o.slope != SlopeShading.OFF) SlopeLegend(o.slope)
        // Terrain overlays worked out on the phone for a moment or a point: T188's shade first (the viewshed, T182, after it).
        SunShadeRow()
        ViewshedRows() // T182
        val choices = MapOptions.intervals(units)
        OptionRow("Contours", "fixed interval from map zoom ${MapOptions.FIXED_INTERVAL_FROM_ZOOM}; coarser below", help = "map.contours") {
            Option("Auto", o.contourInterval == null) { change(mapOf("contourInterval" to "auto")) }
            val i = o.contourInterval?.let { choices.indexOf(it) } ?: -1
            Stepper(
                o.contourInterval?.let { MapOptions.fmt(it) + " " + units.symbol } ?: "-", 64,
                { change(mapOf("contourInterval" to MapOptions.fmt(choices[if (i <= 0) choices.size - 1 else i - 1]))) },
                { change(mapOf("contourInterval" to MapOptions.fmt(choices[if (i < 0 || i >= choices.size - 1) 0 else i + 1]))) },
                "<", ">",
            )
        }
        OptionRow("Contour labels", null, help = "map.contourLabels") {
            for (d in ContourLabelDensity.entries) {
                Option(d.key.replaceFirstChar { it.uppercase() }, o.contourLabels == d) { change(mapOf("contourLabels" to d.key)) }
            }
        }
        OptionRow("Layers", null, help = "map.layers") {
            LayerRow("Trails", o.trails) { change(mapOf("trails" to it)) }
            LayerRow("Water", o.water) { change(mapOf("water" to it)) }
            LayerRow("Land cover", o.landcover) { change(mapOf("landcover" to it)) }
            LayerRow("POIs", o.pois) { change(mapOf("pois" to it)) }
            LayerRow("Boundaries", o.boundaries) { change(mapOf("boundaries" to it)) }
        }
        // T174: the streams derived from the elevation grid, beside the layers; off unless turned on.
        OptionRow("Drainage", "streams worked out from the terrain, where an offline map has them", help = "map.drainage") {
            OnOff(o.drainage) { change(mapOf("drainage" to if (it) "on" else "off")) }
        }
        // T230: airport gate numbers; on by default. In packs made before gates were added, the line says so.
        OptionRow("Airport gates", gatesHint(), help = "map.airportGates") {
            OnOff(o.airportGates) { change(mapOf("airportGates" to if (it) "on" else "off")) }
        }
        OptionRow("Night", "dark base, dimmed relief", help = "map.night") {
            OnOff(o.night) { change(mapOf("night" to if (it) "on" else "off")) }
        }
        // T101: the scale bar lower left on the map; a device setting of its own (POST /scalebar?both=on|off).
        val both = io.github.jasondorjeshort.dystopo.app.controls.ScaleBarSettings.bothUnits
        OptionRow("Scale bar: Both units", "adds the other system below the line, as on printed maps", help = "map.scaleBar") {
            OnOff(both) { io.github.jasondorjeshort.dystopo.app.controls.ScaleBarSettings.setBothUnits(it) }
        }
        // T346: the camera's zoom beside the scale bar; a device setting like the one above (POST /scalebar?zoom=on|off).
        val zoom = io.github.jasondorjeshort.dystopo.app.controls.ScaleBarSettings.showZoom
        OptionRow("Show zoom level", ZOOM_LABEL_HINT, help = "map.zoomLabel") {
            OnOff(zoom) { io.github.jasondorjeshort.dystopo.app.controls.ScaleBarSettings.setShowZoom(it) }
        }
        // T364: the show key for flights (synced `mapFlights`). T431 (ADR 0078): the one show key of every view, shown whether
        // or not Flight tracking (the data) is on: it reads On only while flights show (tracking on and the key on), and On
        // turns tracking on too. The value is read here, outside the row's content lambda: read inside it, the memoized
        // lambda never changed, so the row skipped every recomposition and a tap left it showing the old value (the owner's
        // report of 2026-12-02).
        val flightsShown = AppSettings.AIRCRAFT.value && AppSettings.MAP_FLIGHTS.value
        OptionRow(SHOW_FLIGHTS, SHOW_FLIGHTS_HINT, help = "map.flights") {
            OnOff(flightsShown) { io.github.jasondorjeshort.dystopo.app.aircraft.AircraftLayer.setShown(it) }
        }
        // end T364
    }
}

/**
 * T188: the Shade row ([SunShade]): On and Off (off by default and at each launch); when on, the day (a step either way,
 * a tap on the date for the system's date picker, Today to come back) and the time (a quarter hour either way, and a
 * slider over the day from an hour before sunrise to an hour after sunset at the view's centre). The slider moves the
 * time shown while dragged and the map's shade when let go.
 */
@Composable
@OptIn(ExperimentalLayoutApi::class)
private fun SunShadeRow() {
    val on = SunShade.on
    OptionRow("Shade", SHADE_HINT, help = "map.shade") {
        OnOff(on) { SunShade.turn(it) }
    }
    if (!on) return
    val zone = SunShade.zone()
    val context = androidx.compose.ui.platform.LocalContext.current
    val date = SunShade.date
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        // Wraps at large font scales (Today drops to a second line).
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Option("<", false) { SunShade.pickDate(date.minusDays(1)) }
            BasicText(
                SunClock.dateLabel(date),
                Modifier.widthIn(min = 92.dp).clickable {
                    android.app.DatePickerDialog(context, { _, y, m, d -> SunShade.pickDate(java.time.LocalDate.of(y, m + 1, d)) }, date.year, date.monthValue - 1, date.dayOfMonth).show()
                }.padding(vertical = 7.dp),
                style = TextStyle(color = Accent, fontSize = 14.sp, fontWeight = FontWeight.Medium, textAlign = TextAlign.Center), softWrap = false, maxLines = 1,
            )
            Option(">", false) { SunShade.pickDate(date.plusDays(1)) }
            if (date != SunShade.today()) Option("Today", false) { SunShade.pickDate(SunShade.today()) }
        }
        var drag by remember { mutableStateOf<Long?>(null) }
        val shown = drag ?: SunShade.instantMs
        val range = SunShade.range
        Stepper(SunClock.clock(shown, zone) + " " + SunClock.zoneName(zone, shown), 92, { SunShade.step(-1) }, { SunShade.step(1) }, "<", ">")
        TimeSlider(range, shown, onMove = { drag = it }, onDone = { drag?.let { SunShade.setInstant(it, "slider") }; drag = null })
        Row(Modifier.fillMaxWidth()) {
            BasicText(SunClock.clock(range.startMs, zone), Modifier.weight(1f), style = TextStyle(color = Muted, fontSize = 11.sp))
            BasicText(SunClock.clock(range.endMs, zone), style = TextStyle(color = Muted, fontSize = 11.sp))
        }
    }
}

/**
 * T182: "What can I see from where I am" (the viewshed from the position, [ViewshedSession.startAtPosition]; the settings
 * sheet closes so the map shows it) and the view range (the synced `viewRange`, the same as Settings › Map › View range).
 */
@Composable
private fun ViewshedRows() {
    @Suppress("UNUSED_VARIABLE") val rev = SettingsUi.revision
    val t = io.github.jasondorjeshort.dystopo.app.viewshed.ViewshedText
    OptionRow(t.TITLE, t.ROW_HINT, help = "map.viewshed") {
        Option(t.FROM_POSITION, false) {
            SettingsUi.closeToMap() // T470: the viewshed shows on the map, also when Settings was opened from a sky view
            io.github.jasondorjeshort.dystopo.app.viewshed.ViewshedSession.startAtPosition("options")
        }
    }
    OptionRow(t.RANGE_ROW, null) {
        val km = io.github.jasondorjeshort.dystopo.app.AppSettings.viewRangeKm
        for (k in io.github.jasondorjeshort.dystopo.dem.Viewshed.RANGES_KM) {
            Option(t.range(k, io.github.jasondorjeshort.dystopo.app.AppSettings.units), km == k) { io.github.jasondorjeshort.dystopo.app.viewshed.ViewshedSession.setRange(k) }
        }
    }
}

// T364: the Show flights row (ADR 0031 strings).
internal const val SHOW_FLIGHTS = "Show flights"
internal const val SHOW_FLIGHTS_HINT = "aircraft on the map and in the Horizon, Panorama and List views; On also turns on Flight tracking"
// end T364

/** T346: under the Show zoom level row's On and Off. */
internal const val ZOOM_LABEL_HINT = "the map's zoom beside the scale bar, such as z8.4"

/** T188: under the Shade row's chips. */
internal const val SHADE_HINT = "blue where the terrain hides the sun at the time below; night is all shade"

/**
 * T188: a slider over [range] at [value]: a tap or a drag along it calls [onMove] with the instant there (snapped), and
 * the end of the gesture [onDone]. For accessibility it is a range with a set-progress action, as a slider is.
 */
@Composable
private fun TimeSlider(range: SunClock.Range, value: Long, onMove: (Long) -> Unit, onDone: () -> Unit) {
    var width by remember { mutableStateOf(1) }
    val thumb = 22.dp
    val thumbPx = with(androidx.compose.ui.platform.LocalDensity.current) { thumb.toPx() }
    fun at(x: Float): Long = range.at(((x - thumbPx / 2) / (width - thumbPx).coerceAtLeast(1f)).toDouble())
    val f = range.fraction(value).toFloat()
    Box(
        Modifier.fillMaxWidth().height(40.dp)
            .onSizeChanged { width = it.width.coerceAtLeast(1) }
            .pointerInput(range) { detectTapGestures { onMove(at(it.x)); onDone() } }
            .pointerInput(range) {
                detectHorizontalDragGestures(onDragEnd = onDone, onDragCancel = onDone) { change, _ ->
                    change.consume()
                    onMove(at(change.position.x))
                }
            }
            .semantics {
                contentDescription = "Time of day for the shade"
                progressBarRangeInfo = ProgressBarRangeInfo(f, 0f..1f)
                setProgress { v -> onMove(range.at(v.toDouble())); onDone(); true }
            },
        contentAlignment = Alignment.CenterStart,
    ) {
        Box(Modifier.padding(horizontal = thumb / 2).fillMaxWidth().height(4.dp).background(Line, RoundedCornerShape(2.dp)))
        Box(
            Modifier.offset { IntOffset(((width - thumbPx) * f).roundToInt(), 0) }
                .size(thumb).background(Accent, CircleShape).border(2.dp, Paper, CircleShape),
        )
    }
}

/** T104: shown under the slope shading row, whichever shading is chosen. */
internal const val SAFETY_LINE = "Slope shading is not an avalanche forecast."

/** T104: what each shading's colours mean, above its swatches. */
internal fun legendCaption(shading: SlopeShading): String = when (shading) {
    SlopeShading.AVALANCHE -> "Slope angle in degrees. Most avalanches start on 30 to 45° slopes, most often near 38° (red); " +
        "fewer on 25 to 29° (yellow) and above 45° (purple, blue). Avalanches from steeper slopes above can reach gentle ground."
    SlopeShading.STEEPNESS -> "Slope angle in degrees. Darker is steeper; no avalanche meaning."
    SlopeShading.OFF -> ""
}

/**
 * T104: the bands of [shading] as swatches, each its colour at the map's tint opacity over the paper tone (as it
 * looks on the map without hillshade), labelled in degrees.
 */
@Composable
@OptIn(ExperimentalLayoutApi::class)
private fun SlopeLegend(shading: SlopeShading) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            BasicText(legendCaption(shading), Modifier.weight(1f, fill = false), style = TextStyle(color = Muted, fontSize = 12.sp))
            HelpIcon("map.slopeLegend")
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            for (band in shading.bands) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Box(Modifier.size(16.dp).background(Color(swatch(band.rgb)), RoundedCornerShape(3.dp)).border(1.dp, Line, RoundedCornerShape(3.dp)))
                    BasicText(degrees(band.label), style = TextStyle(color = Ink, fontSize = 12.sp), softWrap = false, maxLines = 1)
                }
            }
        }
    }
}

/** A band label in degrees: "25-29" is "25-29°", "60+" is "60°+". */
internal fun degrees(label: String): String = if (label.endsWith("+")) label.removeSuffix("+") + "°+" else "$label°"

/** [rgb] at [ShadeTiles.SLOPE_OPACITY] over the paper tone, opaque ARGB. */
internal fun swatch(rgb: Int): Int {
    val a = ShadeTiles.SLOPE_OPACITY
    fun ch(shift: Int) = (((rgb shr shift) and 0xFF) * a + ((PAPER_RGB shr shift) and 0xFF) * (1 - a)).roundToInt().coerceIn(0, 255)
    return (0xFF shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
}

/** The map's paper tone under the tints (the devtool's base colour). */
private const val PAPER_RGB = 0xF6F1E4

private fun step(v: Double, d: Double): String = String.format(Locale.US, "%.1f", (Math.round((v + d) * 10) / 10.0).coerceIn(0.0, 1.0))

/**
 * Label above, choices below in a [FlowRow] that wraps at large font scales, then the hint. T109: [help] is the key of
 * the row's help pop-up ([MAP_OPTIONS_HELP]); its question mark sits right after the label, clear of the choices.
 */
@Composable
@OptIn(ExperimentalLayoutApi::class)
private fun OptionRow(label: String, hint: String?, help: String? = null, options: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            BasicText(label, Modifier.weight(1f, fill = false), style = TextStyle(color = Ink, fontSize = 14.sp, fontWeight = FontWeight.Medium))
            help?.let { HelpIcon(it) }
        }
        // T109: 6 dp more under a help icon, so its 48 dp target stays clear of the chips' own touch targets.
        FlowRow(Modifier.padding(top = if (help != null) 6.dp else 0.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) { options() }
        hint?.let { BasicText(it, style = TextStyle(color = Muted, fontSize = 11.sp)) }
    }
}

/**
 * T230: the Airport gates row's line. The vector packs the map draws from are read for the gate layer
 * ([MapOptions.hasGates], from metadata read when the packs opened); an outdoors pack made before profile 3 has none,
 * and the line says so rather than leaving an empty layer unexplained.
 */
private fun gatesHint(): String {
    val vectors = runCatching { io.github.jasondorjeshort.dystopo.app.DystopoApp.instance.tiles.packs.regions.mapNotNull { it.osm } }
        .getOrDefault(emptyList())
    val without = vectors.count { !MapOptions.hasGates(it.metadata) }
    return when {
        without == 0 -> "gate numbers at airports, when zoomed in close"
        without < vectors.size -> "some of your offline maps were made before gates were added and show none until updated"
        vectors.size == 1 -> "this offline map was made before gates were added and shows none until updated"
        else -> "your offline maps were made before gates were added and show none until updated"
    }
}

/** A value between a minus and a plus chip, kept on one line together. */
@Composable
private fun Stepper(value: String, minWidthDp: Int, minus: () -> Unit, plus: () -> Unit, minusLabel: String = "-", plusLabel: String = "+") {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Option(minusLabel, false, minus)
        BasicText(value, Modifier.widthIn(min = minWidthDp.dp), style = TextStyle(color = Ink, fontSize = 14.sp, textAlign = TextAlign.Center), softWrap = false, maxLines = 1)
        Option(plusLabel, false, plus)
    }
}

/** T223: one layer of the Layers row: its name, then [OnOff] at the row's end, so the pairs line up down the list. */
@Composable
private fun LayerRow(label: String, on: Boolean, set: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        BasicText(label, Modifier.weight(1f), style = TextStyle(color = Ink, fontSize = 14.sp))
        OnOff(on, set)
    }
}

private val Ink = Color(0xFF2B2420)
private val Muted = Color(0xFF6B5A4A)
private val Paper = Color(0xFFFFFCF5)
private val Accent = Color(0xFF7A4E2D)
private val Line = Color(0xFFE2D8C6)

/**
 * T109: the help pop-ups of the rows above, by the key each row's [HelpIcon] names (`help = "map.…"` in its
 * [OptionRow]); a row removed here takes its text with it. Each opens Settings › Map options for `POST /help/open`.
 */
internal val MAP_OPTIONS_HELP: List<HelpText> = run {
    val place = "${io.github.jasondorjeshort.dystopo.app.firstrun.Screens.SETTINGS} › ${SettingsGroup.MAP.title}" // T115: › as in messages
    val show = { SettingsUi.open(SettingsGroup.MAP) }
    listOf(
        HelpText("map.hillshade", "Hillshade", "$place › Hillshade", show = show) {
            "Shades the terrain as if lit from one side, so ridges and valleys stand out. Single lights it from the " +
                "north-west, as printed maps do; Multi blends lights from several directions, so slopes facing away " +
                "from the light keep their detail. Off leaves the map flat, with contours only."
        },
        HelpText("map.intensity", "Hillshade intensity", "$place › Intensity", needs = "hillshade on", show = show) {
            "How dark the hillshade is. Lower it when the shading makes labels, trails or the slope colours hard to read."
        },
        HelpText("map.slope", "Slope shading", "$place › Slope shading", show = show) {
            "Colours the ground by how steep it is, worked out on this phone from the elevation data. Avalanche marks " +
                "the angles where most avalanches start; Steepness just gets darker as the ground gets steeper. Neither " +
                "is an avalanche forecast: it knows nothing of snow, weather or what lies above you."
        },
        HelpText("map.slopeLegend", "Slope colours", "$place › Slope shading, the legend", needs = "slope shading on", show = show) {
            "Each colour is a band of slope angle in degrees, as the swatches show. The angle is measured over the " +
                "elevation grid at the map's zoom: zoomed out, a short steep step blurs into a gentler slope, so zoom " +
                "in before you judge a slope."
        },
        HelpText("map.shade", "Shade", "$place › Shade", show = show) { // T188
            "Tints the ground blue where the terrain keeps the sun off it at the time shown, ridges far away included, " +
                "worked out on this phone from the elevation data; at night it is all shade. It opens at now while the " +
                "sun is up today, else two hours before sunset; pick another date, or drag the time. Shown from map zoom 10 in."
        },
        HelpText("map.viewshed", "What can I see from here", "$place › What can I see from here", show = show) { // T182
            "Shades green the ground you could see from where you are, at eye height, out to the view range, and lists " +
                "the named peaks in view. Long-press the map for the same from any point. It uses the offline elevation " +
                "data; past its edge the ground is hatched."
        },
        HelpText("map.contours", "Contours", "$place › Contours", show = show, keywords = listOf("elevation lines", "topographic")) { // T503: keywords
            "Lines of equal elevation, in your units. Auto picks the interval from the zoom. A fixed interval applies " +
                "from map zoom ${MapOptions.FIXED_INTERVAL_FROM_ZOOM} in; zoomed out, coarser lines keep the map readable. " +
                "The thicker index lines carry the elevation labels."
        },
        HelpText("map.contourLabels", "Contour labels", "$place › Contour labels", show = show) {
            "How many elevation labels sit on the thicker contour lines: Sparse, Normal or Dense. A label is only " +
                "drawn where it fits along its line."
        },
        HelpText("map.layers", "Layers", "$place › Layers", show = show) {
            "Shows or hides parts of the map. Trails: paths and tracks. Water: lakes, rivers, streams. Land cover: " +
                "forest, wetland, rock and glacier. POIs: huts, trailheads, campsites, viewpoints, springs, parking. " +
                "Boundaries: parks and wilderness. Roads, peaks, places and contours always show."
        },
        HelpText("map.drainage", "Drainage", "$place › Drainage", show = show) {
            "Stream lines worked out from an offline map's elevation data, drawn lighter than and under the mapped " +
                "streams: solid where water likely runs all year, dashed where part of the year, dots where likely dry. " +
                "They come from the shape of the land alone, so a line may be dry or a stream missing."
        },
        HelpText("map.airportGates", "Airport gates", "$place › Airport gates", show = show) { // T230
            "Shows the gate numbers at airports, such as B12, when you zoom in close, from the map data. Search finds " +
                "a gate by its number whether this is on or off. An offline map made before gates were added has " +
                "none until it is updated. A wrong or missing number is fixed in the map data, not in this app."
        },
        HelpText("map.night", "Night", "$place › Night", show = show, keywords = listOf("dark mode", "dark")) { // T503: keywords
            "A dark map for use in the dark: a dark base with dimmed relief, easier on your eyes than a bright screen."
        },
        HelpText("map.scaleBar", "Scale bar", "$place › Scale bar: Both units", show = show) {
            "The bar in the lower left shows a round distance at the map's zoom, in your units. Both units adds the " +
                "other system below the line, as on printed maps."
        },
        HelpText("map.zoomLabel", "Show zoom level", "$place › Show zoom level", show = show) { // T346
            "Shows the map's zoom level beside the scale bar, such as z8.4. Zoom 0 shows the whole world; each whole " +
                "step in halves the distance across the screen. Some of what the map shows starts at a zoom level, " +
                "such as an offline map's detail, so the number tells you which you are looking at."
        },
        // T364
        HelpText("map.flights", SHOW_FLIGHTS, "$place › $SHOW_FLIGHTS", show = show) {
            "Aircraft from Flight tracking on the map and in the Horizon, Panorama and List views; the Flights buttons " +
                "there turn this same setting. Off, nothing draws or asks for flights, saving data and battery. On turns " +
                "Flight tracking on if it is off (it uses data); Flight tracking off hides flights everywhere."
        },
        // end T364
    )
}
