package io.github.jasondorjeshort.dystopo.horizon

import io.github.jasondorjeshort.dystopo.gpx.TrackStats
import io.github.jasondorjeshort.dystopo.render.ContourUnits
import io.github.jasondorjeshort.dystopo.render.UnitFormat
import kotlin.math.abs
import kotlin.math.roundToLong

/**
 * T317: a point the Horizon view is drawn for in place of the phone's fix ("Sky from here" on the long-press card, or
 * `POST /horizon/ui?lat=&lon=`): [name] the named feature the press was on (a peak, a saddle, a pass), else null. Held in
 * memory only: the app reopens at the fix. T397: [tagM] the feature's tagged height (metres), when the press found one
 * (T396's `pointFor` passes it): the summit rule may stand the view on it ([HorizonPlace.summitRule]). T408: [altM] an
 * altitude (metres above sea level, EGM2008) the view stands at in the air (debug: `altM=`), null on the ground.
 */
data class HorizonPoint(val lat: Double, val lon: Double, val name: String? = null, val tagM: Double? = null, val altM: Double? = null)

/** T499: where the sun stands for the Horizon view looking down ([HorizonPlace.sunBelow]); [key] as `GET /horizon` reports it. */
enum class SunBelow(val key: String) { SHOWN("shown"), ABOVE("above"), UNDER("under") }

/**
 * T321: what a view opened by the switch stands on ([HorizonPlace.switchFrom]); [key] as `GET /horizon` reports it. T510:
 * [KEPT], the place the views last stood at, kept after returning to the map.
 */
enum class SwitchFrom(val key: String) { LONG_PRESS("longPress"), SEARCH("search"), KEPT("kept"), FIX("fix") }

/**
 * T326: the views of the switch, left to right ("Map | Horizon | Panorama"): [key] as the debug routes name them,
 * [label] the segment's text. T344: the fourth, the List view ("Map | Horizon | Panorama | List"): the Panorama's pane as a
 * page of its own; it stands on the same place as the other sky views ([switchAction] keeps it between them).
 */
enum class SkyView(val key: String, val label: String) {
    MAP("map", "Map"), HORIZON("horizon", "Horizon"), PANORAMA("panorama", "Panorama"), LIST("list", "List");

    companion object {
        fun of(key: String?): SkyView? = entries.firstOrNull { it.key == key }
    }
}

/** T326: what a tap on a segment does ([HorizonPlace.switchAction]). */
enum class SwitchAction { NONE, CLOSE, OPEN_AT_SELECTION, KEEP_PLACE }

/** T326: the sky views as the switch sees them: which [view] shows, the [point] it stands on (null: the fix) and the [picked] peak's key. */
data class SkyState(val view: SkyView, val point: HorizonPoint?, val picked: String?)

/**
 * T317: the place line under the horizon: [text] as shown, [moved] true when the view is not where the phone is (tinted
 * apart, with "Back to here"), [kind] `here`, `named`, `offset` or `unknown` (no fix to measure from), [distanceM] and
 * [bearingDeg] from the fix to the point (null at the fix or without one). T429: [note] the fix's own note when the view
 * stands on a coarse or old fix ("Approximate position, ±3 km", `PositionRule.note`), then also its [text]; else null.
 */
data class PlaceLine(val text: String, val moved: Boolean, val kind: String, val distanceM: Double?, val bearingDeg: Double?, val note: String? = null)

/**
 * T317: where the Horizon view stands, said so it is never read as the phone's own sky (the owner, 2026-11-20). Pure.
 *
 * - **The point source** ([source], [layers]): the view's point is the chosen [HorizonPoint] while there is one, else the
 *   fix; at a chosen point the Satellites and Flights layers do not draw (both are about the phone's own sky: the GNSS it
 *   hears, the poll centred on its fix) and their buttons are disabled, the synced settings untouched. T499: a muted
 *   button says why when tapped ([reason]).
 * - **The place line** ([line]): "Your location" when the point is the fix or within [HERE_M] of it; "At <name>, <distance>
 *   <compass> of you" on a named feature ("At <name>" with no fix); "<distance> <compass> of you" otherwise (16-point
 *   compass, the distance in the user's units, ADR 0022); without a fix, the point's coordinates. T429: at the fix on a
 *   coarse or old fix, the fix's note in place of "Your location" ("Approximate position, ±3 km", "Last fix 1 h ago").
 */
object HorizonPlace {
    /** A point this close to the fix (metres) is the fix: the line says "Your location" (the idea's 50 m). */
    const val HERE_M = 50.0

    const val YOUR_LOCATION = "Your location"
    const val BACK = "Back to here"

    /** The 16 compass points, from north clockwise. */
    val POINTS = listOf("N", "NNE", "NE", "ENE", "E", "ESE", "SE", "SSE", "S", "SSW", "SW", "WSW", "W", "WNW", "NW", "NNW")

    fun compass16(deg: Double): String = POINTS[(((deg % 360 + 360) % 360) / 22.5 + 0.5).toInt() % 16]

    /** The point the view describes: [point] while chosen, else the fix ([fixLat], [fixLon]; null without one). */
    fun source(point: HorizonPoint?, fixLat: Double?, fixLon: Double?): Pair<Double, Double>? =
        point?.let { it.lat to it.lon } ?: if (fixLat != null && fixLon != null) fixLat to fixLon else null

    /**
     * T397: the summit rule a view stands under ([io.github.jasondorjeshort.dystopo.dem.SummitRule]): on at a chosen
     * [point] (its name and tag passed), off (null) at the fix, the phone's own position.
     */
    fun summitRule(point: HorizonPoint?): io.github.jasondorjeshort.dystopo.dem.SummitRule? =
        point?.let { io.github.jasondorjeshort.dystopo.dem.SummitRule(it.tagM, it.name) }

    /**
     * The layers that draw: at a chosen point ([moved]) Satellites and Flights off, the rest as set. T408 made looking down
     * ([down]) the peaks alone; T499 (the owner, 2026-12-07: "Should be able to see flights below me though", and of the sun
     * "No need to gray it out anyway"): looking down only Satellites is off (the GNSS the phone hears is the sky above it);
     * the sun and the aircraft draw where they stand below the level ([sunBelow], `HorizonFlights.of`'s `down`).
     */
    fun layers(effective: HorizonLayers, moved: Boolean, down: Boolean = false): HorizonLayers {
        val off = disabled(moved, down)
        return effective.copy(satellites = effective.satellites && HorizonLayer.SATELLITES !in off, flights = effective.flights && HorizonLayer.FLIGHTS !in off)
    }

    /** The layers whose buttons are disabled at a chosen point ([moved]); T499: Satellites looking down ([down]). */
    fun disabled(moved: Boolean, down: Boolean = false): Set<HorizonLayer> = buildSet {
        if (down || moved) add(HorizonLayer.SATELLITES)
        if (moved) add(HorizonLayer.FLIGHTS)
    }

    // ---- T499: a muted button says why ----

    /** T499: the reason a muted Satellites button gives looking down. */
    const val UP_ONLY = "Satellites show only when looking up."

    /** T317's sentence under the toggles at a chosen point; T499: also the reason a muted Satellites or Flights button gives there. */
    const val HERE_ONLY = "Satellites and flights show only at your location."

    /**
     * T499 (the owner, 2026-12-07: "Clicking on them should tell you"): why [layer]'s button is muted, by its case: looking
     * down ([down]) [UP_ONLY], at a chosen point ([moved]) [HERE_ONLY], both when both apply; null when it is not muted. The
     * same words in every sky view (the Horizon view, the Panorama's Layers panel, the List) and to screen readers.
     */
    fun reason(layer: HorizonLayer, moved: Boolean, down: Boolean = false): String? = when (layer) {
        HorizonLayer.SATELLITES -> listOfNotNull(UP_ONLY.takeIf { down }, HERE_ONLY.takeIf { moved }).joinToString(" ").ifEmpty { null }
        HorizonLayer.FLIGHTS -> HERE_ONLY.takeIf { moved }
        else -> null
    }

    /** T499: each muted layer's reason ([reason]), in button order: `GET /horizon` `disabled`. */
    fun reasons(moved: Boolean, down: Boolean = false): Map<HorizonLayer, String> =
        HorizonLayer.entries.mapNotNull { l -> reason(l, moved, down)?.let { l to it } }.toMap()

    // ---- T499: the sun looking down ----

    /**
     * T499: the sun looking down is drawn this far (degrees) below the land's edge at its azimuth, its upper limb still in
     * view; the looking-up mark's half a degree below the flat horizon, mirrored.
     */
    const val SUN_EDGE_MARGIN_DEG = 0.5

    /** T499: the path looking down runs from a degree below the land's edge to a degree above the level (as `SunPath.LOWEST_DEG`). */
    const val SUN_PATH_PAST_DEG = 1.0

    /** T499: the path looking down is sampled every minute: the sun crosses the few degrees under the level in a quarter hour. */
    const val SUN_BELOW_STEP_MS = 60_000L

    /**
     * T499: where the sun at [altDeg] (apparent) stands for the view looking down, the land's edge at its azimuth at
     * [edgeDeg] (the skyline's angle there; null without one: the level): [SunBelow.ABOVE] at or above the level (a line
     * says so; it is the looking-up view's), [SunBelow.SHOWN] below the level and no more than [SUN_EDGE_MARGIN_DEG] under
     * the edge (drawn where it stands), else [SunBelow.UNDER] (below the land's edge: the night, nothing drawn).
     */
    fun sunBelow(altDeg: Double, edgeDeg: Double?): SunBelow = when {
        altDeg >= 0.0 -> SunBelow.ABOVE
        altDeg >= (edgeDeg ?: 0.0) - SUN_EDGE_MARGIN_DEG -> SunBelow.SHOWN
        else -> SunBelow.UNDER
    }

    /**
     * T499: the sun's path looking down at [lat], [lon] over the 24 hours around [noonMs] (the day's solar noon, the up
     * path's day), every [stepMs]: the samples from [SUN_PATH_PAST_DEG] under the land's edge ([edgeDeg] at the azimuth, a
     * `HorizonProfile::angleAt`; null: the level) to as far above the level, each [SunSample.clear] when at or above the
     * edge. Sunset's and sunrise's runs are apart in time: a gap over one step is a break in the line.
     */
    fun sunPathBelow(lat: Double, lon: Double, noonMs: Long, edgeDeg: ((Double) -> Double)?, stepMs: Long = SUN_BELOW_STEP_MS): List<SunSample> {
        val out = ArrayList<SunSample>()
        var t = noonMs - 43_200_000L
        while (t <= noonMs + 43_200_000L) {
            val p = io.github.jasondorjeshort.dystopo.nav.Sun.position(lat, lon, t)
            val edge = edgeDeg?.invoke(p.azimuthDeg) ?: 0.0
            if (p.apparentAltitudeDeg <= SUN_PATH_PAST_DEG && p.apparentAltitudeDeg >= edge - SUN_PATH_PAST_DEG) {
                out += SunSample(t, p.azimuthDeg, p.apparentAltitudeDeg, p.apparentAltitudeDeg >= edge)
            }
            t += stepMs
        }
        return out
    }

    /**
     * The line for [point] (null: the fix) seen from the fix ([fixLat], [fixLon]; null without one) in [units]. T429:
     * [fixNote] the fix's note (`PositionRule.note`: coarse or old), said at the fix in place of "Your location".
     */
    fun line(point: HorizonPoint?, fixLat: Double?, fixLon: Double?, units: ContourUnits, fixNote: String? = null): PlaceLine {
        if (point == null) return PlaceLine(fixNote ?: YOUR_LOCATION, false, "here", null, null, fixNote)
        if (fixLat == null || fixLon == null) {
            val text = point.name?.let { "At $it" } ?: "${coord(point.lat)}, ${coord(point.lon)}"
            return PlaceLine(text, true, if (point.name != null) "named" else "unknown", null, null)
        }
        val d = TrackStats.distanceM(fixLat, fixLon, point.lat, point.lon)
        if (d <= HERE_M) return PlaceLine(YOUR_LOCATION, false, "here", d, null)
        val b = TrackStats.bearingDeg(fixLat, fixLon, point.lat, point.lon)
        val offset = "${UnitFormat.distance(d, units)} ${compass16(b)} of you"
        return if (point.name != null) PlaceLine("At ${point.name}, $offset", true, "named", d, b)
        else PlaceLine(offset, true, "offset", d, b)
    }

    // ---- T321: two more ways in ----

    /**
     * T321: "View from here" on a picked peak: the view stands on the peak, named ("At <peak>, ..."). T469: with its tagged
     * height ([HorizonPoint.tagM], the feature's `ele`), so the summit rule's tag branch applies ([summitRule]).
     */
    fun pointOf(peak: io.github.jasondorjeshort.dystopo.dem.Peak): HorizonPoint = HorizonPoint(peak.lat, peak.lon, peak.name, peak.eleM)

    /**
     * T321 (the owner, 2026-11-21: "If we select a different location on the map and switch to horizon view we want the
     * horizon from THAT location, not ours"): where a view the switch opens stands. The map's selection is an open
     * long-press card ([longPressOpen]; on a named peak it is that peak, as "Sky from here" finds it), else a search result's
     * marker ([searchMarker]); with neither, the fix. The card wins: it is the newer, deliberate choice, and the marker
     * stays on the map until the search is cleared. One rule for every view the switch opens (the Panorama view later).
     *
     * T510 (the owner, 2026-12-13: the place is kept after returning to the map, and the switch with nothing selected
     * reopens there): a [kept] place (null: the views stand at the fix) comes after the card and before the fix; a search
     * marker wins over it only when the result was chosen after the place was kept ([searchNewer]), so an older marker
     * left on the map does not take the views away from the place they were left at.
     */
    fun switchFrom(longPressOpen: Boolean, searchMarker: HorizonPoint?, kept: HorizonPoint? = null, searchNewer: Boolean = true): SwitchFrom = when {
        longPressOpen -> SwitchFrom.LONG_PRESS
        searchMarker != null && (kept == null || searchNewer) -> SwitchFrom.SEARCH
        kept != null -> SwitchFrom.KEPT
        else -> SwitchFrom.FIX
    }

    // ---- T326: the switch for three views ----

    /**
     * T326: what a tap on the switch's segment [to] does with [from] showing (wave 45's choices (a) and (b)): nothing on
     * the segment already shown; "Map" closes either sky view (a pick let go; T510: the place kept); from the map a sky view opens
     * at the map's selection ([switchFrom], `ViewSwitch.openAtSelection`); between the two sky views the view changes and
     * keeps the place it stands on and a picked peak (the long-press card is not read again).
     */
    fun switchAction(from: SkyView, to: SkyView): SwitchAction = when {
        from == to -> SwitchAction.NONE
        to == SkyView.MAP -> SwitchAction.CLOSE
        from == SkyView.MAP -> SwitchAction.OPEN_AT_SELECTION
        else -> SwitchAction.KEEP_PLACE
    }

    /**
     * T326: the sky views' state after a tap on [to], from [state]: [selection] is where the map's selection stands (the
     * point [switchFrom] picks, null for the fix), read only when a sky view opens from the map. Pure, as the app applies it.
     * T510: "Map" keeps the place ([ViewLocationRule.after]), so the map marks it and the switch can reopen there.
     */
    fun switched(state: SkyState, to: SkyView, selection: HorizonPoint?): SkyState = when (switchAction(state.view, to)) {
        SwitchAction.NONE -> state
        SwitchAction.CLOSE -> SkyState(SkyView.MAP, state.point, null)
        SwitchAction.OPEN_AT_SELECTION -> SkyState(to, selection, null)
        SwitchAction.KEEP_PLACE -> state.copy(view = to)
    }

    /**
     * T326: the Panorama's bearing at an opening (wave 45's choice (c)): toward a picked peak when one is kept
     * ([pickedBearingDeg]); else, when the view stands at the fix ([atFix]), the compass [headingDeg] (its first reading,
     * taken once); else north.
     */
    fun openingBearing(pickedBearingDeg: Double?, atFix: Boolean, headingDeg: Double?): Double = when {
        pickedBearingDeg != null -> wrap(pickedBearingDeg)
        atFix && headingDeg != null -> wrap(headingDeg)
        else -> 0.0
    }

    /** T326: the bearing a picked peak's key holds ("<name>@<bearing in tenths>", the sky views' key), or null. */
    fun bearingOfKey(key: String?): Double? = key?.substringAfterLast('@', "")?.toLongOrNull()?.let { wrap(it / 10.0) }

    private fun wrap(deg: Double): Double = ((deg % 360) + 360) % 360

    /** A coordinate to 4 decimals ("46.8530", "-121.7600"). */
    private fun coord(v: Double): String {
        val n = (abs(v) * 10_000).roundToLong()
        return "${if (v < 0) "-" else ""}${n / 10_000}.${(n % 10_000).toString().padStart(4, '0')}"
    }
}
