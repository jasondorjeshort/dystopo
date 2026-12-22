package io.github.jasondorjeshort.dystopo.horizon

import io.github.jasondorjeshort.dystopo.nav.ClockStyle
import io.github.jasondorjeshort.dystopo.nav.ClockText
import io.github.jasondorjeshort.dystopo.gpx.TrackStats
import io.github.jasondorjeshort.dystopo.render.ContourUnits
import io.github.jasondorjeshort.dystopo.render.UnitFormat
import kotlin.math.abs
import kotlin.math.roundToLong

/**
 * T531 (ADR 0085's specification section 4; the owner, 2026-12-18: "No 'of you', coarse place"): the place line of a sky
 * view standing at a non-`Here` source, pure (`ViewLocationPlaceLineTest`). One shape whatever layers draw, its parts
 * joined by [SEP]:
 *
 * 1. **The place** ([place]): "At <name>" when chosen by name; else "Near <name>", the nearest named peak or town already
 *    held offline within [NEAR_M] ([Named], no new read); else the coordinates to two decimals (about 1 km).
 * 2. **The height** ([height]) when it is not the ground: "3000 m above sea level", "300 m above ground"; "Height
 *    unknown" where no ground is held (the eye then stands at sea level plus eye height, section 1). T533: a typed flight
 *    level's with "About" before it (section 2: a pressure altitude, several hundred metres off the geometric one).
 *    T532: then "Land drawn to 60 km" ([landTo]) while the Panorama's or the List's far land is still being read.
 * 3. **The flights' time** ([asOf]) when flights draw and the poll at this centre answered: "Flights as of 14:05 UTC-7",
 *   the phone's local clock with its numeric UTC offset (section 4 settles ADR 0085's open time basis).
 *
 * No distance or direction from the phone. At `Here` the line is [HorizonPlace.line]'s, unchanged.
 */
object ViewLocationPlaceLine {
    /** "Near <name>" reaches this far (metres; the specification's 5 km, a draft for the owner, ADR 0031). */
    const val NEAR_M = 5_000.0

    /** Between the line's parts. */
    const val SEP = " · "

    const val HEIGHT_UNKNOWN = "Height unknown"

    /** A named peak or town already held offline (the sky views' last read), a candidate for "Near <name>". */
    data class Named(val name: String, val lat: Double, val lon: Double)

    /** The place part and its kind (`named`, `near`, `coords`) for [point], with the names [held] offline. */
    fun place(point: HorizonPoint, held: List<Named>): Pair<String, String> {
        point.name?.takeIf { it.isNotBlank() }?.let { return "At $it" to "named" }
        val near = held.asSequence().filter { it.name.isNotBlank() }
            .map { it to TrackStats.distanceM(point.lat, point.lon, it.lat, it.lon) }
            .filter { it.second <= NEAR_M }.minByOrNull { it.second }?.first
        if (near != null) return "Near ${near.name}" to "near"
        return coords(point.lat, point.lon) to "coords"
    }

    /** Coordinates to two decimals ("46.85, -121.76"). */
    fun coords(lat: Double, lon: Double): String = "${two(lat)}, ${two(lon)}"

    /**
     * The height part for [fix] in [units], or null on the ground: [HEIGHT_UNKNOWN] while no ground is held (or an
     * above-ground height waits for it); an altitude above sea level as the height in effect (a clamped one is on the
     * ground: null); an above-ground height as set. T533: [about] the height was typed as a flight level ("About 35000 ft above sea level").
     */
    fun height(fix: ViewFix, units: ContourUnits, about: Boolean = false): String? = when {
        fix.heightUnknown -> HEIGHT_UNKNOWN
        fix.altM == null -> null
        fix.height is Height.AboveGround -> "${UnitFormat.elevation((fix.height as Height.AboveGround).m.coerceAtLeast(io.github.jasondorjeshort.dystopo.dem.Horizon.EYE_HEIGHT_M), units)} above ground"
        else -> "${if (about) "About " else ""}${UnitFormat.elevation(fix.altM, units)} above sea level"
    }

    /**
     * A numeric UTC offset ("UTC-7", "UTC+5:30"; "UTC" at zero) for [offsetMs] east of UTC: CLDR's short GMT form (no
     * zero padding, the minutes only when not whole) with UTC for GMT, and its bare zero form (T531's survey).
     */
    fun utcOffset(offsetMs: Long): String {
        val min = offsetMs / 60_000
        if (min == 0L) return "UTC"
        val sign = if (min < 0) "-" else "+"
        val h = abs(min) / 60
        val m = abs(min) % 60
        return "UTC$sign$h${if (m != 0L) ":${m.toString().padStart(2, '0')}" else ""}"
    }

    /** The clock time ("14:05", or "2:05 PM" in [style] H12, as every clock the app shows, T218) of [ms] at [offsetMs] east of UTC. */
    fun clock(ms: Long, offsetMs: Long, style: ClockStyle = ClockStyle.H24): String {
        val dayMin = (((ms + offsetMs) / 60_000) % 1440 + 1440) % 1440
        return ClockText.of((dayMin / 60).toInt(), (dayMin % 60).toInt(), style)
    }

    /** "Flights as of 14:05 UTC-7": the answered poll at [atMs], the phone's clock at [offsetMs] east of UTC. */
    fun asOf(atMs: Long, offsetMs: Long, style: ClockStyle = ClockStyle.H24): String = "Flights as of ${clock(atMs, offsetMs, style)} ${utcOffset(offsetMs)}"

    /** T532: "Land drawn to 60 km": the land of a sky view aloft while its far part is still being read ([PanoramaReach.CAP_MS]). */
    fun landTo(landM: Double, units: ContourUnits): String = "Land drawn to ${UnitFormat.distance(landM, units)}"

    /**
     * The line at [fix] standing on [point] (a non-`Here` source): the place ([place] with [held]), the height ([height]),
     * and "Flights as of" when [flightsAtMs] (the answered poll at this centre; null while flights do not draw or have not
     * answered here) is given, the phone's offset [offsetMs]. T532: [landM] how far the land is drawn while that is less than
     * the view's reach ([landTo], after the height), else null. T533: [about] as [height]'s.
     */
    fun line(fix: ViewFix, point: HorizonPoint, held: List<Named>, units: ContourUnits, flightsAtMs: Long?, offsetMs: Long, style: ClockStyle = ClockStyle.H24, landM: Double? = null, about: Boolean = false): PlaceLine {
        val (place, kind) = place(point, held)
        val text = listOfNotNull(place, height(fix, units, about), landM?.let { landTo(it, units) }, flightsAtMs?.let { asOf(it, offsetMs, style) }).joinToString(SEP)
        return PlaceLine(text, true, kind, null, null)
    }

    private fun two(v: Double): String {
        val n = (abs(v) * 100).roundToLong()
        return "${if (v < 0 && n != 0L) "-" else ""}${n / 100}.${(n % 100).toString().padStart(2, '0')}"
    }
}
