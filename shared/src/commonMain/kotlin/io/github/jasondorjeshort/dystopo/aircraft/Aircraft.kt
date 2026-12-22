package io.github.jasondorjeshort.dystopo.aircraft

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.tan

/**
 * T311: one aircraft as a feed reported it (the readsb "v2" JSON that adsb.lol answers; [ReadsbParser]). Heights are the
 * feed's own, in feet: [altGeomFt] above the WGS84 ellipsoid (readsb's `alt_geom`), [altBaroFt] pressure altitude
 * (`alt_baro`). [seenPosS] is how old the position was when the feed answered.
 *
 * Feed data lives in memory only (ODbL, the finding `docs/findings/2026-11-20-aircraft-layer-sources-and-display.md`):
 * nothing in this package writes it to disk, a cache or an export.
 */
data class AircraftReport(
    val hex: String,
    val callSign: String?,
    val registration: String?,
    val type: String?,
    val description: String?,
    val lat: Double,
    val lon: Double,
    val altGeomFt: Double?,
    val altBaroFt: Double?,
    val onGround: Boolean,
    val trackDeg: Double?,
    val groundSpeedKt: Double?,
    val verticalRateFpm: Double?,
    val seenPosS: Double,
    /** The transponder code (`squawk`, four octal digits), when sent. */
    val squawk: String? = null,
    /** readsb's `emergency` (`none`, `general`, `lifeguard`, `minfuel`, `nordo`, `unlawful`, `downed`, `reserved`), when sent. */
    val emergencyField: String? = null,
    /** The ADS-B emitter category (`category`: A0 to A7, B0 to B7, C0 to C7), when sent. */
    val category: String? = null,
) {
    /** What kind of aircraft the emitter category says ([AircraftKind.of]). */
    val kind: AircraftKind get() = AircraftKind.of(category)

    /** The emergency the squawk or the emergency field declares, or null ([Emergency.of]). */
    val emergency: Emergency? get() = Emergency.of(squawk, emergencyField)
}

/**
 * T311: what kind of aircraft, from the ADS-B emitter category (DO-260B: A1 light, A2 small, A3 large, A4 high-vortex
 * large, A5 heavy, A6 high performance, A7 rotorcraft; B1 glider, B2 lighter than air, B4 ultralight, B6 unmanned).
 * The map draws a silhouette per kind; [GENERIC] when the category is missing or says nothing.
 */
enum class AircraftKind(val json: String) {
    LIGHT("light"),
    AIRLINER("airliner"),
    HEAVY("heavy"),
    ROTORCRAFT("rotorcraft"),
    GLIDER("glider"),
    BALLOON("balloon"),
    UAV("uav"),
    GENERIC("generic");

    companion object {
        fun of(category: String?): AircraftKind = when (category?.trim()?.uppercase()) {
            "A1", "B4" -> LIGHT
            "A2", "A3", "A6" -> AIRLINER
            "A4", "A5" -> HEAVY
            "A7" -> ROTORCRAFT
            "B1" -> GLIDER
            "B2" -> BALLOON
            "B6" -> UAV
            else -> GENERIC
        }
    }
}

/** T311: an emergency an aircraft declares: squawk 7700 (or a general emergency), 7600 (radio failure), 7500 (hijack). */
enum class Emergency(val json: String, val squawk: String, val line: String) {
    GENERAL("general", "7700", "Emergency"),
    RADIO("nordo", "7600", "Radio failure"),
    HIJACK("unlawful", "7500", "Hijack code");

    companion object {
        fun of(squawk: String?, field: String?): Emergency? = when (squawk?.trim()) {
            "7700" -> GENERAL
            "7600" -> RADIO
            "7500" -> HIJACK
            else -> when (field?.trim()?.lowercase()) {
                "general", "downed", "lifeguard", "minfuel" -> GENERAL
                "nordo" -> RADIO
                "unlawful" -> HIJACK
                else -> null
            }
        }
    }
}

/** One answer of a feed: what it reported, and when the phone received it ([atMs], epoch ms on the phone's clock). */
data class AircraftPoll(val atMs: Long, val aircraft: List<AircraftReport>, val bytes: Int = 0)

/** Which height an aircraft's altitude is: geometric (converted to EGM2008 by the phone's undulation), pressure, or none. */
enum class AltitudeKind(val json: String) {
    GEOMETRIC("geometric"),
    BAROMETRIC("barometric"),
    GROUND("ground"),
    NONE("none"),
}

/**
 * T316: an aircraft's height above the ground under it, in metres: its altitude above EGM2008 less the ground's (the
 * elevation data's, EGM2008). [approximate] when the altitude is pressure altitude, which the day's air pressure can
 * put hundreds of metres off (the card says "About").
 */
data class AboveGround(val meters: Double, val approximate: Boolean) {
    companion object {
        /**
         * The height of an aircraft at [altitudeM] of [kind] over ground at [groundM]; null with no altitude, no ground
         * (no elevation data there, or NaN), on the ground or with no altitude kind, or at or below the ground.
         */
        fun of(altitudeM: Double?, kind: AltitudeKind, groundM: Double?): AboveGround? {
            if (altitudeM == null || groundM == null || altitudeM.isNaN() || groundM.isNaN()) return null
            val approximate = when (kind) {
                AltitudeKind.GEOMETRIC -> false
                AltitudeKind.BAROMETRIC -> true
                AltitudeKind.GROUND, AltitudeKind.NONE -> return null
            }
            val h = altitudeM - groundM
            return if (h > 0.0) AboveGround(h, approximate) else null
        }
    }
}

/** The layer's fixed rules (the finding's common practice; T311's task text). */
object AircraftRules {
    /** A position older than this is drawn hollow, with its age (seconds): the floor of [staleS]. */
    const val STALE_S = 30.0

    /** A position older than this is dropped (seconds; tar1090 drops at 58 s): the floor of [dropS]. */
    const val DROP_S = 60.0

    /** Between polls an aircraft is moved along its track by its speed for at most this long (seconds): the floor of [moveCapS]. */
    const val MOVE_CAP_S = 30.0

    /** T316: a position is stale after this many refresh intervals, dropped after [DROP_INTERVALS] (the idea's Plan). */
    const val STALE_INTERVALS = 1.5
    const val DROP_INTERVALS = 2.5

    /**
     * T316: the position's age past which it is drawn hollow at a refresh of [refreshS] seconds: 1.5 intervals, at least
     * [STALE_S] (30 s at 10 and 20 s, 45 s at 30 s, 90 s at 60 s, 180 s at 120 s, 270 s at 180 s).
     */
    fun staleS(refreshS: Int = REFRESH_DEFAULT_S): Double = maxOf(STALE_S, STALE_INTERVALS * refreshS)

    /** T316: the age past which an aircraft is dropped: 2.5 intervals, at least [DROP_S] (60 s at 20 s, 450 s at 180 s). */
    fun dropS(refreshS: Int = REFRESH_DEFAULT_S): Double = maxOf(DROP_S, DROP_INTERVALS * refreshS)

    /** T316: how long an aircraft is moved along its track between polls: one interval, at least [MOVE_CAP_S]. */
    fun moveCapS(refreshS: Int = REFRESH_DEFAULT_S): Double = maxOf(MOVE_CAP_S, refreshS.toDouble())

    /** A feed with no answer for this many refresh intervals (and at least this long) reads "Flight data stopped". */
    const val STOPPED_INTERVALS = 3
    const val STOPPED_MIN_S = 60.0

    /** The trail drawn behind each aircraft (seconds; tar1090's temporary trails are 90 s). */
    const val TRAIL_S = 90.0

    /** T316: the trail's span at a refresh of [refreshS]: two intervals, at least [TRAIL_S], so it always reaches the last report. */
    fun trailS(refreshS: Int = REFRESH_DEFAULT_S): Double = maxOf(TRAIL_S, 2.0 * refreshS)

    /** At most this many positions kept per aircraft for the tapped one's track (a 20 s poll: 4 hours): the floor of [historyMax]. */
    const val HISTORY_MAX = 720

    /** T316: the span the tapped aircraft's track keeps at any refresh (seconds: 4 hours). */
    const val HISTORY_S = 4 * 3600

    /** T316: positions kept per aircraft at a refresh of [refreshS]: 4 hours of polls, at least [HISTORY_MAX] (1,440 at 10 s). */
    fun historyMax(refreshS: Int = REFRESH_DEFAULT_S): Int = maxOf(HISTORY_MAX, HISTORY_S / refreshS.coerceAtLeast(1))

    /** Labels from this map zoom (tar1090 shows labels from zoom 8) or while at most [LABEL_MAX_COUNT] are in view (RadarBox: 250). */
    const val LABEL_MIN_ZOOM = 8.0
    const val LABEL_MAX_COUNT = 250

    /** T539: how many labels a view gets ([labelCap]): this many at z8, times [LABEL_CAP_GROWTH] a zoom, never under [LABEL_CAP_MIN]. */
    const val LABEL_CAP_Z8 = 12
    const val LABEL_CAP_GROWTH = 1.6
    const val LABEL_CAP_MIN = 6

    /**
     * T539: at most this many flights are labelled at map zoom [zoom]: 6 to z6, 7 at z7, 12 at z8, 14 at z8.4, 30 at z10,
     * 78 at z12, up to [LABEL_MAX_COUNT]. Near a busy airport sixty labels at z8.4 covered one another and the town names.
     */
    fun labelCap(zoom: Double): Int =
        (LABEL_CAP_Z8 * LABEL_CAP_GROWTH.pow(zoom - LABEL_MIN_ZOOM)).coerceIn(LABEL_CAP_MIN.toDouble(), LABEL_MAX_COUNT.toDouble()).toInt()

    /** T539: the map view's box as [labelled] reads it (degrees; across the antimeridian [maxLon] is past 180 or below [minLon]). */
    data class LabelView(val minLat: Double, val minLon: Double, val maxLat: Double, val maxLon: Double)

    // T539: a label's room on the screen in dp, as the layer draws it (12 dp text, 1.3 em from the silhouette's middle).
    private const val PLANE_HALF_DP = 10.0
    private const val LABEL_CHAR_DP = 6.6
    private const val LABEL_LINE_DP = 15.0
    private const val LABEL_WRAP_DP = 120.0
    private const val LABEL_OFF_Y_DP = 12.0
    private const val LABEL_OFF_X_DP = 15.6
    /** A flight not labelled before needs this much clear room round its label, and one labelled before counts as this much nearer. */
    private const val LABEL_NEW_MARGIN_DP = 4.0
    private const val LABEL_KEPT_NEARER = 0.85

    private class Box(val x0: Double, val y0: Double, val x1: Double, val y1: Double) {
        fun meets(o: Box, margin: Double) = x0 - margin < o.x1 && o.x0 < x1 + margin && y0 - margin < o.y1 && o.y0 < y1 + margin
    }

    /** One aircraft on the screen: dp right of and below the view's centre. */
    private class Spot(val a: AircraftNow, val x: Double, val y: Double, val inView: Boolean) {
        val far: Double get() = x * x + y * y
        val plane = Box(x - PLANE_HALF_DP, y - PLANE_HALF_DP, x + PLANE_HALF_DP, y + PLANE_HALF_DP)

        /** Where its label may stand, in the order the map tries the sides: below, above, right, left. */
        fun sides(): List<Box> {
            val full = a.label.length * LABEL_CHAR_DP
            val lines = ceil(full / LABEL_WRAP_DP).coerceAtLeast(1.0)
            val w = min(full, LABEL_WRAP_DP)
            val h = lines * LABEL_LINE_DP
            return listOf(
                Box(x - w / 2, y + LABEL_OFF_Y_DP, x + w / 2, y + LABEL_OFF_Y_DP + h),
                Box(x - w / 2, y - LABEL_OFF_Y_DP - h, x + w / 2, y - LABEL_OFF_Y_DP),
                Box(x + LABEL_OFF_X_DP, y - h / 2, x + LABEL_OFF_X_DP + w, y + h / 2),
                Box(x - LABEL_OFF_X_DP - w, y - h / 2, x - LABEL_OFF_X_DP, y + h / 2),
            )
        }
    }

    private fun mercatorY(lat: Double): Double = ln(tan(PI / 4 + lat.coerceIn(-85.0, 85.0) * PI / 360)) / (2 * PI)

    /**
     * T539: the hex codes of the flights that get a label at [zoom], the most important first (the order they claim room on
     * the map in): the [selected] one, wherever it is; then every one in the air inside [view] with an emergency, whatever
     * [labelCap] says; then those in the air inside [view], the nearest its centre first, up to [labelCap] in all. One of
     * the last kind is passed over when every side of it is taken by another silhouette or a label already picked, so a
     * flight farther out gets the label a crowded one could not use. (The map's names are not known here: a label with no
     * side clear of them is left out by the map, so fewer may be drawn, never more.)
     *
     * [kept] is the last answer: those stay while their label has room and count as a little nearer, and a new one needs
     * a margin, so the picks do not change back and forth as the aircraft move. [bearingDeg] is the map's bearing.
     *
     * An aircraft on the ground is labelled only when selected (the owner, 2026-11-20). Below [LABEL_MIN_ZOOM] with more
     * than [LABEL_MAX_COUNT] in view, only the selected one and the emergencies. With no [view] yet all are in view.
     */
    fun labelled(
        aircraft: List<AircraftNow>, zoom: Double, view: LabelView?, selected: String?,
        bearingDeg: Double = 0.0, kept: Set<String> = emptySet(),
    ): List<String> {
        if (aircraft.isEmpty()) return emptyList()
        val midLat = view?.let { (it.minLat + it.maxLat) / 2 } ?: aircraft[0].lat
        val lonSpan = view?.let { it.maxLon - it.minLon + if (it.maxLon < it.minLon) 360.0 else 0.0 } ?: 360.0
        val midLon = view?.let { it.minLon + lonSpan / 2 } ?: aircraft[0].lon
        val world = 512 * 2.0.pow(zoom)
        val turn = bearingDeg * PI / 180
        val midY = mercatorY(midLat)
        val spots = aircraft.map { a ->
            val east = (a.lon - midLon + 540.0).mod(360.0) - 180.0
            val inView = view == null || a.lat in view.minLat..view.maxLat && abs(east) <= lonSpan / 2
            val x = east / 360 * world
            val y = (midY - mercatorY(a.lat)) * world
            Spot(a, x * cos(turn) + y * sin(turn), y * cos(turn) - x * sin(turn), inView)
        }
        val picked = ArrayList<String>()
        val taken = ArrayList<Box>()
        fun pick(s: Spot, label: Box) { picked += s.a.hex; taken += label }

        spots.firstOrNull { it.a.hex == selected }?.let { pick(it, it.sides()[0]) }
        val others = spots.filter { it.inView && !it.a.report.onGround && it.a.hex != selected }
        val (urgent, rest) = others.partition { it.a.report.emergency != null }
        for (s in urgent.sortedWith(compareBy({ it.far }, { it.a.hex }))) pick(s, s.sides()[0])
        if (zoom < LABEL_MIN_ZOOM && others.size > LABEL_MAX_COUNT) return picked

        val cap = labelCap(zoom)
        fun rank(s: Spot) = if (s.a.hex in kept) s.far * LABEL_KEPT_NEARER * LABEL_KEPT_NEARER else s.far
        for (s in rest.sortedWith(compareBy({ rank(it) }, { it.a.hex }))) {
            if (picked.size >= cap) break
            val margin = if (s.a.hex in kept) 0.0 else LABEL_NEW_MARGIN_DP
            val free = s.sides().firstOrNull { b -> taken.none { b.meets(it, margin) } && spots.none { it !== s && b.meets(it.plane, margin) } }
            if (free != null) pick(s, free)
        }
        return picked
    }

    /** The refresh interval's choices and default (seconds; the finding's recommendation 7; T316: 2 and 3 minutes, the owner's). */
    val REFRESH_CHOICES_S = listOf(10, 20, 30, 60, 120, 180)
    const val REFRESH_DEFAULT_S = 20

    /** adsb.lol's daily allowance without a key, per IP (requests a UTC day). */
    const val DAILY_REQUESTS = 500

    /** T316: how long [requests] last at one every [refreshS] seconds, in hours (500 at 20 s: 2.78). */
    fun hoursLeft(requests: Int, refreshS: Int): Double = requests.coerceAtLeast(0) * refreshS.toDouble() / 3600.0

    /** Aircraft on the ground are drawn only from this map zoom (an airport's apron reads at about z13). */
    const val GROUND_MIN_ZOOM = 13.0

    /** The default transition altitude (feet, the US and Canada): above it the card adds the flight level. */
    const val TRANSITION_FT = 18_000.0

    /** The query's largest radius, nautical miles (adsb.lol's limit). */
    const val MAX_RADIUS_NM = 250

    const val FEET_TO_M = 0.3048
    const val KNOT_TO_MPS = 0.514444
}
