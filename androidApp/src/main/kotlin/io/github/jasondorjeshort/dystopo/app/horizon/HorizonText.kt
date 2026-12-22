package io.github.jasondorjeshort.dystopo.app.horizon

import io.github.jasondorjeshort.dystopo.app.gnss.GnssText
import io.github.jasondorjeshort.dystopo.render.ContourUnits
import io.github.jasondorjeshort.dystopo.render.UnitFormat

/**
 * T308: the Horizon view's words (ADR 0031: built in alpha, the owner adjusts them; no other product named). The
 * satellites layer keeps T307's words ([GnssText]).
 */
object HorizonText {
    const val TITLE = "Horizon view"
    const val LAYERS = "Show"
    const val NO_LAYERS = "Every layer is off: the plot shows the land's skyline only."

    // Peaks.
    const val PEAKS = "Peaks"
    const val PEAKS_WORKING = "Finding the peaks in view..."
    /** T403: no offline map, downloaded area or online read gave names (and no refusal said why). */
    const val PEAKS_NO_MAP = "No peak names here: no offline map, downloaded area or online map has any."
    /** T403: the start of the line when an online read was refused ([noPeakNames]). */
    const val PEAKS_NO_NAMES = "No peak names"
    /** T403: the names came from a kept online read ([HorizonData.namesFrom]). */
    const val NAMES_ONLINE = "Names from the online map, kept on this phone."
    /** T425: the names came from the online map's tiles viewed earlier, read offline ([HorizonData.namesFrom]). */
    const val NAMES_CACHE = "Names from the map viewed earlier."

    /** T403: the line with no names: why an online read was refused ([OnlinePeaks.Result.reason]), else [PEAKS_NO_MAP]. */
    fun noPeakNames(reason: String?): String = reason?.let { "$PEAKS_NO_NAMES: $it" } ?: PEAKS_NO_MAP
    const val PEAKS_NO_TERRAIN = "No terrain horizon here, so no peaks on it."
    /** The reason code for no peak in view or just out of sight; shown as [peaksNone] in the user's units. */
    const val PEAKS_NONE = "none in view"

    /** The plot's reach (`Horizon.DEFAULT_RANGE_M`, 30 km) in the user's units: "30 km" or "18.6 mi". */
    fun range(units: ContourUnits, rangeM: Double = io.github.jasondorjeshort.dystopo.dem.Horizon.DEFAULT_RANGE_M): String = UnitFormat.distance(rangeM, units)

    /** T326: [rangeM] the host's reach (the Panorama's is the view range). */
    fun peaksNone(units: ContourUnits, rangeM: Double = io.github.jasondorjeshort.dystopo.dem.Horizon.DEFAULT_RANGE_M) = "No named peak in view or just out of sight within ${range(units, rangeM)}."

    /** T309: "12 peaks in view or just out of sight within 30 km, closest first." */
    fun peaksCount(n: Int, units: ContourUnits, rangeM: Double = io.github.jasondorjeshort.dystopo.dem.Horizon.DEFAULT_RANGE_M) =
        "$n ${if (n == 1) "peak" else "peaks"} in view or just out of sight within ${range(units, rangeM)}, closest first."

    /** T309: a peak hidden by less than [io.github.jasondorjeshort.dystopo.horizon.PeakRim.HIDDEN_M]: its row and its pick say so. */
    const val JUST_OUT_OF_SIGHT = "just out of sight"

    /** One peak: "Little Tahoma, 3,410 m, 7.2 km, ESE 112°". */
    fun peakLine(name: String, eleM: Double, distanceM: Double, bearingDeg: Double, units: ContourUnits, outOfSight: Boolean = false): String =
        "$name, ${UnitFormat.elevation(eleM, units)}, ${UnitFormat.distance(distanceM, units)}, ${GnssText.compassPoint(bearingDeg)} ${Math.round(bearingDeg) % 360}°" +
            if (outOfSight) ", $JUST_OUT_OF_SIGHT" else ""

    const val PEAK_CLEAR = "Clear the peak"

    // T419: towns and cities.
    /** The section's title, the toggle's label ([io.github.jasondorjeshort.dystopo.horizon.HorizonLayer.TOWNS]) and the help's. */
    const val TOWNS = "Towns and cities"
    const val TOWNS_WORKING = "Finding the towns in view..."

    /** "3 towns and cities in view or just out of sight within 30 km, closest first." */
    fun townsCount(n: Int, units: ContourUnits, rangeM: Double = io.github.jasondorjeshort.dystopo.dem.Horizon.DEFAULT_RANGE_M) =
        "$n ${if (n == 1) "town or city" else "towns and cities"} in view or just out of sight within ${range(units, rangeM)}, closest first."

    /** "No town or city in view or just out of sight within 30 km." */
    fun townsNone(units: ContourUnits, rangeM: Double = io.github.jasondorjeshort.dystopo.dem.Horizon.DEFAULT_RANGE_M) = "No town or city in view or just out of sight within ${range(units, rangeM)}."

    /** A town's kind as its row says it: "City", "Town", "Village"; a capital "City, capital". */
    fun townKind(kind: String, capital: Int?): String =
        (when (kind) { "city" -> "City"; "town" -> "Town"; "village" -> "Village"; else -> kind.replaceFirstChar { it.uppercase() } }) +
            if (capital != null) ", capital" else ""

    // The sun.
    const val SUN = "Sun"
    const val SUN_NO_POSITION = "No position yet, so no sun path."
    const val TODAY = "Today"

    /**
     * "Now 23° up toward SSW", "Now below the horizon", "Now behind the terrain, 4° up toward SW". T533 (T499's follow-up):
     * by the drawn horizon at the sun's bearing ([edgeDeg], its angle there; null without one: the level): from a height the
     * land's edge lies below the level, and the sun between them is in view ("Now in view, 1.2° below the level, toward SW").
     */
    fun sunNow(altDeg: Double, azDeg: Double, edgeDeg: Double?): String = when {
        !sunUp(altDeg, edgeDeg) -> "Now below the horizon."
        edgeDeg != null && edgeDeg < 0 && altDeg < 0 -> "Now in view, ${angle(-altDeg)}° below the level, toward ${GnssText.compassPoint(azDeg)}."
        edgeDeg != null && altDeg < edgeDeg -> "Now behind the terrain, ${Math.round(altDeg)}° up toward ${GnssText.compassPoint(azDeg)}."
        else -> "Now ${Math.round(altDeg)}° up toward ${GnssText.compassPoint(azDeg)}."
    }

    /**
     * T327: the sun is up (as [sunNow] and the plots' marks say): its row turns the Panorama. T533: above the drawn horizon
     * at its bearing ([edgeDeg]) where that lies below the level, else above the level, less half a degree (its upper limb).
     */
    fun sunUp(altDeg: Double, edgeDeg: Double? = null): Boolean = altDeg >= minOf(0.0, edgeDeg ?: 0.0) - 0.5

    /** T327: a satellite as its edge arrow and target name it ("GPS 12"). */
    fun satelliteName(s: io.github.jasondorjeshort.dystopo.gnss.Satellite): String = "${s.constellation.label} ${s.svid}"

    /** "7 h 28 min of sun here." */
    fun sunMinutes(minutes: Double) = "${hoursMinutes(minutes)} of sun here."
    const val SUN_ALL_DAY = "The sun stays above the terrain all day."
    const val SUN_NEVER = "The sun stays behind the terrain all day."

    /** "Behind the terrain 12:10 to 12:40, toward S." */
    fun gap(fromText: String, toText: String, bearingDeg: Double) = "Behind the terrain $fromText to $toText, toward ${GnssText.compassPoint(bearingDeg)}."

    /** "Clears the terrain at 07:55, goes behind it at 15:40." (the first time it comes out, the last time it goes). */
    fun terrainTimes(riseText: String?, setText: String?) = listOfNotNull(
        riseText?.let { "clears the terrain at $it" }, setText?.let { "goes behind it at $it" },
    ).joinToString(", ").replaceFirstChar { it.uppercase() } + "."

    fun flat(riseText: String?, setText: String?) = "Over a flat horizon: " + listOfNotNull(
        riseText?.let { "sunrise $it" }, setText?.let { "sunset $it" },
    ).ifEmpty { listOf("no sunrise or sunset") }.joinToString(", ") + "."

    const val SUN_FLAT_ONLY = "No terrain horizon here: the times are over a flat horizon."
    const val SUN_LEGEND = "Solid: the sun's path in view; dashed: behind the terrain; dots each hour."

    fun hoursMinutes(minutes: Double): String {
        val m = Math.round(minutes).toInt()
        return if (m >= 60) "${m / 60} h ${m % 60} min" else "$m min"
    }

    // T312: the Flights layer (user-visible text says flights; code says aircraft).
    const val FLIGHTS = io.github.jasondorjeshort.dystopo.aircraft.AircraftText.LAYER
    const val SKY_RANGE = "Sky range"
    const val SKY_RANGE_LINE = "which flights the Horizon view shows: overhead, near or all"
    const val BEHIND_TERRAIN = "behind the terrain"
    const val FLIGHTS_NO_POSITION = "No position yet, so no flights."

    /** The "Near" sky range in the user's units: "31.1 mi" or "50 km". */
    fun near(units: ContourUnits) = UnitFormat.distance(io.github.jasondorjeshort.dystopo.horizon.HorizonFlights.NEAR_M, units)

    private val overheadDeg get() = Math.round(io.github.jasondorjeshort.dystopo.horizon.HorizonFlights.OVERHEAD_DEG)

    fun skyRangeHelp(units: ContourUnits) =
        "Which flights the Horizon view shows while Flight tracking is on. Overhead: only those more than ${overheadDeg}° up " +
            "(looking down, more than ${overheadDeg}° below). Near: those within ${near(units)} of you. All: every flight the feed reports around you."

    /**
     * "3 flights in the air around you, closest first."; with Overhead or Near the range in place of "in the air around you".
     * T499: looking down ([down]) the layer holds the flights below you: "3 flights below you, closest first.", "... straight
     * below (more than 45° down) ...", "... below you within 50 km ...".
     */
    fun flightsCount(n: Int, range: io.github.jasondorjeshort.dystopo.horizon.SkyRange, units: ContourUnits, down: Boolean = false): String {
        val what = "$n ${if (n == 1) "flight" else "flights"}"
        return when (range) {
            io.github.jasondorjeshort.dystopo.horizon.SkyRange.OVERHEAD -> if (down) "$what straight below (more than ${overheadDeg}° down), closest first." else "$what overhead (above ${overheadDeg}°), closest first."
            io.github.jasondorjeshort.dystopo.horizon.SkyRange.NEAR -> if (down) "$what below you within ${near(units)}, closest first." else "$what within ${near(units)}, closest first."
            io.github.jasondorjeshort.dystopo.horizon.SkyRange.ALL -> if (down) "$what below you, closest first." else "$what in the air around you, closest first."
        }
    }

    fun flightsNone(range: io.github.jasondorjeshort.dystopo.horizon.SkyRange, units: ContourUnits, down: Boolean = false): String = when (range) {
        io.github.jasondorjeshort.dystopo.horizon.SkyRange.OVERHEAD -> if (down) "No flight straight below now (more than ${overheadDeg}° down)." else "No flight overhead now (above ${overheadDeg}°)."
        io.github.jasondorjeshort.dystopo.horizon.SkyRange.NEAR -> if (down) "No flight below you within ${near(units)} now." else "No flight within ${near(units)} now."
        io.github.jasondorjeshort.dystopo.horizon.SkyRange.ALL -> if (down) "No flight below you now." else "No flight in the air around you now."
    }

    /** A row's second line: "12.4 mi · NE 45° · 11° up · 35,000 ft", then "behind the terrain" or the stale age. */
    fun flightLine(distanceM: Double, bearingDeg: Double, elevationDeg: Double, altitude: String?, hidden: Boolean, staleAgeS: Double?, units: ContourUnits): String {
        val up = if (elevationDeg >= 0) "${angle(elevationDeg)}° up" else "${angle(-elevationDeg)}° below level"
        return listOfNotNull(
            UnitFormat.distance(distanceM, units), "${GnssText.compassPoint(bearingDeg)} ${Math.round(bearingDeg) % 360}°", up, altitude,
            if (hidden) BEHIND_TERRAIN else null, staleAgeS?.let { "${Math.round(it)} s ago" },
        ).joinToString(" · ")
    }

    /** The kind a row names, from the emitter category ("Helicopter"); null when the feed says nothing. */
    fun kind(k: io.github.jasondorjeshort.dystopo.aircraft.AircraftKind): String? = when (k) {
        io.github.jasondorjeshort.dystopo.aircraft.AircraftKind.LIGHT -> "Light aircraft"
        io.github.jasondorjeshort.dystopo.aircraft.AircraftKind.AIRLINER -> "Airliner"
        io.github.jasondorjeshort.dystopo.aircraft.AircraftKind.HEAVY -> "Heavy jet"
        io.github.jasondorjeshort.dystopo.aircraft.AircraftKind.ROTORCRAFT -> "Helicopter"
        io.github.jasondorjeshort.dystopo.aircraft.AircraftKind.GLIDER -> "Glider"
        io.github.jasondorjeshort.dystopo.aircraft.AircraftKind.BALLOON -> "Balloon"
        io.github.jasondorjeshort.dystopo.aircraft.AircraftKind.UAV -> "Drone"
        io.github.jasondorjeshort.dystopo.aircraft.AircraftKind.GENERIC -> null
    }

    private fun angle(d: Double) = if (d < 10) UnitFormat.fixed(d, 1) else Math.round(d).toString()

    // T317: the sky from another place (the place line's own words are shared `horizon/HorizonPlace`).
    /** The long-press card's action, beside "What can I see from here". */
    const val SKY_FROM_HERE = "Sky from here"
    const val BACK = io.github.jasondorjeshort.dystopo.horizon.HorizonPlace.BACK
    /** Under the toggles at a chosen point, where Satellites and Flights are disabled (T499: shared, a muted button's reason too). */
    const val MOVED_LAYERS = io.github.jasondorjeshort.dystopo.horizon.HorizonPlace.HERE_ONLY
    /** T321: a picked peak's action: the view moves to stand on the peak. */
    const val VIEW_FROM_HERE = "View from here"
    /** The place line's label for screen readers, before its text ("Horizon from: At Mount Rainier, ..."). */
    const val PLACE_LABEL = "Horizon from"

    // The plot's description for screen readers.
    const val PLOT_LABEL = "Horizon plot"
    fun plotLabel(parts: List<String>) = (listOf(PLOT_LABEL) + parts).joinToString("; ")

    // ---- T408: looking down from the air ----

    /** The toggle's two segments (the view follows the activity: down while Flying). */
    const val LOOKING_UP = "Looking up"
    const val LOOKING_DOWN = "Looking down"

    /** A peak's angle below the level in its row looking down: "8° below". */
    fun below(angleDeg: Double): String = "${Math.round(-angleDeg)}° below"

    const val LOOK_NO_ALTITUDE = "No altitude from the GPS yet: looking down from eye height."
    const val LOOK_FROM_GROUND = "Looking down from eye height: the centre is straight down."
    const val LOOK_WORKING = "Working out the land below..."

    // ---- T499: the sun looking down ----

    /** T499: looking down with the Sun layer on and the sun at or above the level (it is not drawn on the flipped plot). */
    const val SUN_ABOVE = "The sun is above you: see Looking up."

    /** T499: looking down with the sun drawn below the level: "The sun is 2.1° below the level, toward SW." */
    fun sunBelowLevel(altDeg: Double, azDeg: Double): String = "The sun is ${angle(-altDeg)}° below the level, toward ${GnssText.compassPoint(azDeg)}."

    // ---- T533: the height control (ADR 0085 stage 2) ----

    /** The control's label, before its entries, and its help's title. */
    const val HEIGHT = "Height"

    /** The button that sets a typed height. */
    const val HEIGHT_SET = "Set"

    /** The help's title. */
    const val HEIGHT_TITLE = "Height of the view"

    /** An entry's label: "Ground", "Above ground", "Above sea level", "In the air". */
    fun heightEntry(e: io.github.jasondorjeshort.dystopo.horizon.HeightEntry): String = when (e) {
        io.github.jasondorjeshort.dystopo.horizon.HeightEntry.GROUND -> "Ground"
        io.github.jasondorjeshort.dystopo.horizon.HeightEntry.ABOVE_GROUND -> "Above ground"
        io.github.jasondorjeshort.dystopo.horizon.HeightEntry.ABOVE_SEA -> "Above sea level"
        io.github.jasondorjeshort.dystopo.horizon.HeightEntry.IN_THE_AIR -> "In the air"
    }

    /** The field's label for screen readers: "Height above sea level". */
    fun heightField(e: io.github.jasondorjeshort.dystopo.horizon.HeightEntry): String =
        if (e == io.github.jasondorjeshort.dystopo.horizon.HeightEntry.ABOVE_SEA) "Height above sea level" else "Height above the ground"

    /**
     * The line under the control: what the height set comes to at the place [f] ([level] when it was typed as a flight level):
     * "That is 7100 m above sea level here.", "That is 1608 m above the ground here.", "FL350 is about 10668 m above sea level,
     * 6274 m above the ground here."; a height under the ground says where the view stands; one waiting for the ground says so.
     * Null on the ground, and with nothing to add.
     */
    fun heightLine(f: io.github.jasondorjeshort.dystopo.horizon.ViewFix, level: Int?, units: ContourUnits): String? {
        val m = { v: Double -> UnitFormat.elevation(v, units) }
        val h = f.height
        val alt = f.altM
        val above = f.groundM?.let { g -> alt?.minus(g) }
        return when {
            f.waits -> "The ground's height is not known here yet: the view stands at eye height until it is."
            h is io.github.jasondorjeshort.dystopo.horizon.Height.AboveSea && f.clamped -> "That is under the ground here: the view stands at eye height, ${m(f.eyeM)} above sea level."
            alt == null -> null
            level != null -> "FL${level.toString().padStart(3, '0')} is about ${m(alt)} above sea level" + (above?.let { ", ${m(it)} above the ground here" } ?: "") + "."
            h is io.github.jasondorjeshort.dystopo.horizon.Height.AboveGround -> "That is ${m(alt)} above sea level here."
            else -> above?.let { "That is ${m(it)} above the ground here." }
        }
    }

    /**
     * How far the Panorama and the List reach, true at any height ([rangeM] the view range, [aloftM] the reach in the air):
     * "62.1 mi, your view range (124 mi in the air)".
     */
    fun reach(rangeM: Double, aloftM: Double, units: ContourUnits): String =
        "${UnitFormat.distance(rangeM, units)}, your view range (${UnitFormat.distance(aloftM, units)} in the air)"

    /** T424: drawn in the plot's centre when the sweep found no land to draw (the terrain line says why). */
    const val NO_LAND = "No land data here"

    /**
     * The line under the toggles looking down: where the eye stands. [h] the horizon the view stands on, [altM] the altitude
     * asked (null: none, eye height), [atPoint] the view at a chosen point (no GPS altitude asked there).
     * "From 10,000 m, 9,610 m above the ground: the land to 200 km and the peak names to 120 km; the centre is straight down."
     */
    fun lookLine(h: io.github.jasondorjeshort.dystopo.app.gnss.Gnss.HorizonState?, altM: Double?, atPoint: Boolean, units: ContourUnits): String {
        val l = io.github.jasondorjeshort.dystopo.horizon.LookDown
        return when {
            altM == null -> if (atPoint) LOOK_FROM_GROUND else LOOK_NO_ALTITUDE
            h == null -> LOOK_WORKING
            // T424: no land swept (before, this read "Under 300 m above the ground" at any height): the sweep's own reason.
            h.profile == null -> h.reason ?: "$NO_LAND."
            h.aloft -> "From ${UnitFormat.elevation(altM, units)}, ${UnitFormat.elevation(h.heightM ?: 0.0, units)} above the ground: " +
                "the land to ${UnitFormat.distance(l.RANGE_M, units)} and the peak names to ${UnitFormat.distance(l.NAMES_M, units)}; the centre is straight down."
            else -> "Under ${UnitFormat.elevation(l.AIR_MIN_M, units)} above the ground: looking down from eye height."
        }
    }

}
