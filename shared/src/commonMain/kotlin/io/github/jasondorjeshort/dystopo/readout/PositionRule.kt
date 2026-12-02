package io.github.jasondorjeshort.dystopo.readout

import io.github.jasondorjeshort.dystopo.render.ContourUnits
import io.github.jasondorjeshort.dystopo.render.UnitFormat
import kotlin.math.roundToLong

/**
 * T429 (ADR 0077, decision 2): which of the phone's fixes is "where I am" for every view. Before it five readers had five
 * rules (the map's last fix of any provider, the GNSS view's GPS-only fix never aged, the readout's 10 s GPS precedence,
 * the recorder's and navigation's own), and after a flight the map showed a network position while the Horizon view and
 * the Panorama kept a GPS fix an hour old and about 1,000 km away (finding 2026-12-02). One rule, here, pure; the app's
 * holder (`app/Position.kt`) keeps the newest fix of each listener and kind and asks [choose].
 *
 * - **Newest wins**, by the fix's own time ([PositionFix.fixAtMs], elapsed realtime), not its arrival.
 * - **GPS precedence:** a GPS-class fix ([FixKind.gpsClass]: the receiver's, an injected one, the recorder's) younger than
 *   [GPS_PRECEDENCE_MS] beats any network or passive fix, however newer (the readout's rule since T161: a network fix
 *   between two GPS fixes would pull a walking speed about). An older GPS fix has no precedence: the newest wins.
 * - **The terrain estimate** (T203) is never chosen: it is not a fix, and it never feeds the sky views.
 * - **While fixes are injected** (debug, `POST /location`) only injected fixes count, as before T429 (an emulator's own
 *   fixes would pull the views to its default place).
 * - **Moved ahead** under Flying (T409's `FixAhead`) only for a GPS-class fix: a network fix is never moved ahead
 *   ([movesAhead]); its speed and course, when it has any, are not good enough to carry a coarse position.
 *
 * [note] is the sky views' place line on a coarse or old fix: "Approximate position, ±3 km", "Last fix 1 h ago".
 */
object PositionRule {
    /** A GPS fix this young beats a network fix (the readout's `GPS_PRECEDENCE_MS`, now one constant). */
    const val GPS_PRECEDENCE_MS = 10_000L

    /** A fix whose accuracy (68 %) is coarser than this is "approximate" in the sky views' place line, metres. */
    const val COARSE_M = 100.0

    /** A fix at least this old has its age said in the sky views' place line, ms. */
    const val OLD_MS = 60_000L

    const val APPROXIMATE = "Approximate position"
    const val LAST_FIX = "Last fix"

    /**
     * Why a fix was not chosen, as `GET /position` lists them ([code]), with [text] for a person.
     */
    enum class Reason(val code: String, val text: String) {
        ESTIMATE("estimate", "the terrain estimate is not a fix"),
        INJECTING("injecting", "device fixes are ignored while fixes are injected"),
        GPS_PRECEDENCE("gpsPrecedence", "a GPS fix younger than 10 s wins over a network fix"),
        OLDER("older", "older than the chosen fix"),
    }

    class Rejected(val fix: PositionFix, val reason: Reason)

    /** [chosen] (null with no usable fix) and every other candidate with its [Reason]. */
    class Choice(val chosen: PositionFix?, val rejected: List<Rejected>)

    /** The fix every view stands on among [fixes] at [nowMs] (elapsed realtime), [injecting] while fixes are injected. */
    fun choose(fixes: Collection<PositionFix>, nowMs: Long, injecting: Boolean): Choice {
        val rejected = ArrayList<Rejected>()
        val candidates = ArrayList<PositionFix>()
        for (f in fixes) when {
            f.kind == FixKind.ESTIMATE -> rejected += Rejected(f, Reason.ESTIMATE)
            injecting && !f.injected -> rejected += Rejected(f, Reason.INJECTING)
            else -> candidates += f
        }
        val newest = compareBy<PositionFix>({ it.fixAtMs }, { it.arrivedAtMs }, { if (it.kind.gpsClass) 1 else 0 })
        val freshGps = candidates.filter { it.kind.gpsClass && nowMs - it.fixAtMs < GPS_PRECEDENCE_MS }
        val chosen = (freshGps.maxWithOrNull(newest)) ?: candidates.maxWithOrNull(newest)
        for (f in candidates) if (f !== chosen) {
            val gpsWon = chosen != null && chosen.kind.gpsClass && !f.kind.gpsClass && newest.compare(f, chosen) > 0
            rejected += Rejected(f, if (gpsWon) Reason.GPS_PRECEDENCE else Reason.OLDER)
        }
        return Choice(chosen, rejected)
    }

    /** Whether a fix of [kind] is moved ahead under Flying (T409): GPS-class only, never a network or passive fix nor the estimate. */
    fun movesAhead(kind: FixKind): Boolean = kind.gpsClass

    /** Whether [fix] is coarse: its accuracy past [COARSE_M], or a network or passive fix with none. */
    fun coarse(fix: PositionFix): Boolean = fix.accuracyM?.let { it > COARSE_M } ?: !fix.kind.gpsClass

    /**
     * The sky views' place line at the fix when [fix] is coarse or old, else null (the line stays "Your location"):
     * "Approximate position, ±3 km" (the accuracy in [units]), "Last fix 1 h ago", or both: "Approximate position,
     * ±3 km, 1 h ago". [nowMs] on the fix's clock (elapsed realtime).
     */
    fun note(fix: PositionFix?, nowMs: Long, units: ContourUnits): String? {
        fix ?: return null
        val ageMs = (nowMs - fix.fixAtMs).coerceAtLeast(0L)
        val old = ageMs >= OLD_MS
        val age = if (old) ReadoutText.age(ageMs / 1000.0).let { "${it.text} ${it.unit} ago" } else null
        if (!coarse(fix)) return age?.let { "$LAST_FIX $it" }
        val pm = fix.accuracyM?.let { ", ±" + accuracy(it, units) } ?: ""
        return "$APPROXIMATE$pm" + (age?.let { ", $it" } ?: "")
    }

    /**
     * An accuracy as the place line says it, rounded to what it means: "40 m", "350 m", "3 km", "12 km"; "130 ft",
     * "0.4 mi", "2 mi". Metres to 10 below 1 km, whole kilometres from there (at least 1); feet to 10 below a tenth of a
     * mile, miles to a tenth below 1 and whole from there.
     */
    fun accuracy(m: Double, units: ContourUnits): String {
        if (units == ContourUnits.FEET) {
            val ft = m * UnitFormat.FEET_PER_METER
            val mi = m / UnitFormat.METERS_PER_MILE
            return when {
                mi < 0.1 -> "${maxOf(10L, (ft / 10).roundToLong() * 10)} ft"
                mi < 0.95 -> "0.${(mi * 10).roundToLong().coerceIn(1L, 9L)} mi"
                else -> "${maxOf(1L, mi.roundToLong())} mi"
            }
        }
        return if (m < 995.0) "${maxOf(10L, (m / 10).roundToLong() * 10)} m" else "${maxOf(1L, (m / 1000).roundToLong())} km"
    }
}

/**
 * T429: a fix's provider as the rule sees it. [code] as `GET /position` reports it; [gpsClass] the fixes that carry GPS
 * precedence (the receiver's, an injected one standing in for it, the recorder's own kept fix).
 */
enum class FixKind(val code: String, val gpsClass: Boolean) {
    GPS("gps", true), NETWORK("network", false), PASSIVE("passive", false), INJECTED("injected", true),
    ESTIMATE("estimate", false), RECORDER("recorder", true);

    companion object {
        /**
         * The kind of a fix from [provider] (Android's `Location.getProvider`, or a recorded fix's source) as [listener]
         * heard it: `gps`, `network`, `passive` as named; `dystopo-debug` and `debug` injected; [estimate] the terrain
         * estimate; from the recorder anything else is its own kept fix; else GPS (a fused or test provider).
         */
        fun of(provider: String?, listener: String, estimate: Boolean = false): FixKind = when {
            estimate -> ESTIMATE
            provider == "gps" -> GPS
            provider == "network" -> NETWORK
            provider == "passive" -> PASSIVE
            provider == "dystopo-debug" || provider == "debug" -> INJECTED
            listener == "recorder" -> RECORDER
            else -> GPS
        }
    }
}

/**
 * T429: one fix as the holder offers it to [PositionRule]: where ([lat], [lon]), what kind ([kind]), which listener heard
 * it ([listener]: `map`, `gnss`, `recorder`, `inject`, `nav`), its accuracy (metres, 68 %; null unknown), when it was
 * taken ([fixAtMs]) and when it reached the holder ([arrivedAtMs]), both elapsed realtime, and whether it was [injected]
 * (debug). [speedMps] and [courseDeg] for moving it ahead (T409).
 */
data class PositionFix(
    val lat: Double, val lon: Double, val kind: FixKind, val listener: String, val accuracyM: Double?,
    val fixAtMs: Long, val arrivedAtMs: Long, val injected: Boolean = false,
    val speedMps: Double? = null, val courseDeg: Double? = null,
) {
    /** The holder keeps the newest fix per key: one per listener and kind. */
    val key: String get() = "$listener:${kind.code}"

    /** The fix's age at [nowMs]. */
    fun ageMs(nowMs: Long): Long = (nowMs - fixAtMs).coerceAtLeast(0L)

    /** T409 with T429: the position at [nowMs] under [flying]: moved along its course for its age, GPS-class fixes only. */
    fun ahead(nowMs: Long, flying: Boolean): FixAhead.Ahead =
        FixAhead.of(lat, lon, speedMps, courseDeg, nowMs - fixAtMs, flying && PositionRule.movesAhead(kind))
}
