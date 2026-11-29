package io.github.jasondorjeshort.dystopo.app.viewshed

import io.github.jasondorjeshort.dystopo.dem.PeakView
import io.github.jasondorjeshort.dystopo.render.ContourUnits
import io.github.jasondorjeshort.dystopo.render.UnitFormat
import java.util.Locale
import kotlin.math.roundToInt

/**
 * T182: the viewshed's user-visible strings in one place (ADR 0031: listed in the task report), so the sheet, the
 * settings row, the help and `GET /viewshed` say the same thing. No other product's name appears (owner, 2026-10-13).
 */
object ViewshedText {
    const val TITLE = "What can I see from here"
    const val ACTION = "What can I see from here"
    const val CLOSE = "Close"
    /** Map options: the row's hint, its chip and the range row's label. */
    const val ROW_HINT = "green where the ground is in sight, with the peaks in view"
    const val FROM_POSITION = "From where I am"
    const val RANGE_ROW = "View range"
    const val SORT = "Sort:"
    const val NO_PEAKS = "No named peaks in view."
    /** T396: a map or an area answered for the names and none of its tiles held a named peak. */
    const val NO_PEAKS_LAYER = "No named peaks: the maps here have no peak names."
    /** T396: no offline map, no downloaded area and (T403) no online read answered for the names, and no refusal said why. */
    const val NO_PEAK_NAMES = "No named peaks: no offline map, downloaded area or online map has names here."
    /** T403: the start of the line when the online read of the names was refused ([noPeaks]'s `online`). */
    const val NO_PEAK_NAMES_BECAUSE = "No named peaks"
    /** No source of elevation at all: no offline map, no downloaded area, no online source in use. */
    const val NO_DEM = "No elevation data here: download an offline map or an area around this point first."
    /** T396: the online source was asked and nothing (nor a map or an area) answered at the point: offline, or a limit. */
    const val NO_DEM_ONLINE = "No elevation data here: no offline map or downloaded area holds this point, and the online source did not answer."
    const val NO_FIX = "Waiting for your position."
    const val ON_SKYLINE = "on the skyline"
    const val LEGEND = "Green: ground you can see from here at eye height. Clear: hidden ground."
    const val DATA_STOPPED = "Hatched: no elevation data there, so nothing is known past it."

    /** A range choice: "30 km", or in feet units the miles it is ("19 mi"). */
    fun range(km: Int, units: ContourUnits): String =
        if (units == ContourUnits.FEET) "${(km * 1000 / UnitFormat.METERS_PER_MILE).roundToInt()} mi" else "$km km"

    /** The sheet's status line while the sweep runs. */
    fun looking(km: Int, units: ContourUnits): String = "Looking ${range(km, units)} around…"

    /**
     * The sheet's status line once done: the range and the time it took. T396: [at] the named feature the press stood on
     * ("At Liberty Cap: 30 km around, 12 peaks in view (4.1 s)"), as the Horizon view's place line names it.
     */
    fun done(km: Int, units: ContourUnits, ms: Double, peaks: Int, at: String? = null): String {
        val secs = String.format(Locale.US, "%.1f s", ms / 1000)
        val p = when (peaks) { 0 -> "no peaks in view"; 1 -> "1 peak in view"; else -> "$peaks peaks in view" }
        return (at?.let { "At $it: " } ?: "") + "${range(km, units)} around, $p ($secs)"
    }

    /**
     * T396: what the sweep read, below the legend: the elevation's sources in the terrain line's words
     * ([io.github.jasondorjeshort.dystopo.app.terrain.TerrainText.from]: "Elevation from the downloaded area.") and the names'
     * sentence ([io.github.jasondorjeshort.dystopo.app.horizon.HorizonData.namesFrom]); null when neither.
     */
    fun readFrom(elevation: String?, names: String?): String? =
        listOfNotNull(elevation?.let { "Elevation from the $it." }, names).joinToString(" ").ifEmpty { null }

    /**
     * T396: the line when no peak is listed: why, from what the names read found ([peakTiles] the places a source answered, [nameMaps]
     * those with names). T403: [online] why the online read of the names was refused ([io.github.jasondorjeshort.dystopo.app.horizon.OnlinePeaks.Result.reason]).
     */
    fun noPeaks(peakTiles: Int, nameMaps: Int, online: String? = null): String = when {
        peakTiles == 0 -> online?.let { "$NO_PEAK_NAMES_BECAUSE: $it" } ?: NO_PEAK_NAMES
        nameMaps == 0 -> NO_PEAKS_LAYER
        else -> NO_PEAKS
    }

    /** A true bearing with its compass letters: "NW 315°". */
    fun bearing(deg: Double, compass: String): String = "$compass ${deg.roundToInt() % 360}°"

    /** One row's second line: "4392 m · 7.6 km · NNW 345° · on the skyline". */
    fun peakLine(p: PeakView, units: ContourUnits): String =
        listOfNotNull(
            UnitFormat.elevation(p.eleM, units), UnitFormat.distance(p.distanceM, units), bearing(p.bearingDeg, p.compass),
            ON_SKYLINE.takeIf { p.skyline },
        ).joinToString(" · ")
}
