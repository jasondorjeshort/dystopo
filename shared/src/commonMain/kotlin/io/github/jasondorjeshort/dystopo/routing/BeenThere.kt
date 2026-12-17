package io.github.jasondorjeshort.dystopo.routing

import io.github.jasondorjeshort.dystopo.dem.Peak
import io.github.jasondorjeshort.dystopo.dem.Viewshed
import io.github.jasondorjeshort.dystopo.gpx.TrackStats
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.round
import kotlin.math.sqrt

/**
 * T506 (the idea of 2026-12-11, "a been-there index"; the owner: "We should definitely build our own summit log."): which
 * summits a track reached, matched once per track and kept on the phone as derived data (the app's `beenthere/BeenThereStore.kt`).
 * Pure; the app feeds it the track's fixes, the packs' `mountain_peak` features ([peaksAlong], through [Viewshed.readPeaks]) and
 * the held DEM.
 *
 * - **The peaks**: the packs' own `mountain_peak` layer (OSM; no new source), classes [Viewshed.PEAK_CLASSES] (peak, volcano,
 *   hill), named ones only, read at z14 and z13 (every named feature; the layer is thinned below z13) and z12 for a pack that
 *   stops there, around stretches of the track at most [CHUNK_M] across ([peaksAlong]).
 * - **The summit's height** ([summitHeightM]): the `ele` tag, unless the DEM at the summit differs by more than
 *   [TAG_OFF_DEM_M] (a wrong tag) or there is no tag, then the DEM's; neither: the peak is left out.
 * - **Reached** ([match]): the track's closest approach to the summit (along its segments, between fixes; never across a gap
 *   between two segments) lies within [REACH_M] horizontally, and the DEM's height at that point is within [HEIGHT_M] of the
 *   summit's. The DEM, never the fix's GPS altitude. Starting values (the task's), to be tuned on public tracks.
 * - **One date per peak per track**: a track that reaches a summit twice (out and back) counts it once, at its closest
 *   approach; the date is that moment's local date ([localDate]), the track's start when its fixes carry no time.
 * - **The key** ([key]): the layer has no stable id, so a summit is its name plus its position rounded to 1e-4 degree
 *   (about 10 m), the key the index and its readers (T507) join on.
 */
object BeenThere {
    /** The index's format; a store holding another version rebuilds from the tracks. */
    const val VERSION = 1

    /** Reached: the closest approach within this horizontal distance of the summit (m). */
    const val REACH_M = 75.0

    /** Reached: the DEM at the closest approach within this height of the summit's (m). */
    const val HEIGHT_M = 25.0

    /** The tag is wrong where the DEM at the summit differs by more than this (Viewshed's rule, m). */
    const val TAG_OFF_DEM_M = 150.0

    /** The zooms the peaks are read at: [FINEST_ZOOM] down to [COARSEST_ZOOM]. */
    const val FINEST_ZOOM = 14
    const val COARSEST_ZOOM = 12

    /** A stretch of the track read for peaks at once spans at most this from its first fix (m). */
    const val CHUNK_M = 2_500.0

    /** One fix: [timeMs] epoch ms, null when the file has none. */
    data class Fix(val lat: Double, val lon: Double, val timeMs: Long? = null)

    /** A summit as the index keeps it: [eleM] the height used ([summitHeightM]), [heightFrom] `tag` or `dem`. */
    data class Summit(val key: String, val name: String, val kind: String, val lat: Double, val lon: Double, val eleM: Double, val heightFrom: String) {
        fun json(): Map<String, Any?> = linkedMapOf(
            "key" to key, "name" to name, "kind" to kind, "lat" to r6(lat), "lon" to r6(lon), "eleM" to r1(eleM), "heightFrom" to heightFrom,
        )
    }

    /**
     * One summit a track reached: [atMs] the moment of the closest approach (null without times), [date] its local date
     * (`yyyy-MM-dd`), [distanceM] how far from the summit, [demM] the DEM there.
     */
    data class Reach(val summit: Summit, val atMs: Long?, val date: String, val distanceM: Double, val demM: Double) {
        val belowM: Double get() = summit.eleM - demM

        fun json(): Map<String, Any?> = summit.json() + linkedMapOf(
            "atMs" to atMs, "date" to date, "distanceM" to r1(distanceM), "demM" to r1(demM), "belowM" to r1(belowM),
        )

        companion object {
            fun fromJson(m: Map<String, Any?>): Reach? = runCatching {
                Reach(
                    Summit(
                        m["key"] as String, m["name"] as String, m["kind"] as String, (m["lat"] as Number).toDouble(), (m["lon"] as Number).toDouble(),
                        (m["eleM"] as Number).toDouble(), m["heightFrom"] as String,
                    ),
                    (m["atMs"] as Number?)?.toLong(), m["date"] as String, (m["distanceM"] as Number).toDouble(), (m["demM"] as Number).toDouble(),
                )
            }.getOrNull()
        }
    }

    /** A summit over every track: its [first] and [last] dates, [count] the tracks that reached it, [trackIds] newest first. */
    data class Logged(val summit: Summit, val first: String, val last: String, val count: Int, val trackIds: List<String>) {
        fun json(): Map<String, Any?> = summit.json() + linkedMapOf("first" to first, "last" to last, "count" to count, "trackIds" to trackIds)
    }

    /** Whether a track travelled as [activity] is matched at all: not a flight (a plane over a summit has not been there). */
    fun counts(activity: io.github.jasondorjeshort.dystopo.model.Activity?): Boolean = activity != io.github.jasondorjeshort.dystopo.model.Activity.AIR

    /** The summit's key: its name and its position rounded to 1e-4 degree (about 10 m). */
    fun key(name: String, lat: Double, lon: Double): String = "$name@${fmt4(lat)},${fmt4(lon)}"

    /** The height used for [p]: the tag, else (no tag, or the DEM off it by more than [TAG_OFF_DEM_M]) the DEM; null with neither. */
    fun summitHeightM(p: Peak, dem: ElevationSampler): Pair<Double, String>? {
        val tag = p.eleM?.takeIf { it.isFinite() }
        val d = dem.elevation(p.lat, p.lon).takeIf { it.isFinite() }
        return when {
            tag != null && (d == null || abs(tag - d) <= TAG_OFF_DEM_M) -> tag to "tag"
            d != null -> d to "dem"
            else -> null
        }
    }

    /**
     * The summits of [peaks] that [segments] reached (one [Reach] per summit, nearest first), by the rule above. [offsetMs] is
     * the time zone's offset at an instant (the date is local); [startMs] dates a track whose fixes carry no time.
     */
    fun match(segments: List<List<Fix>>, peaks: List<Peak>, dem: ElevationSampler, offsetMs: (Long) -> Long, startMs: Long): List<Reach> {
        val fixes = segments.flatten()
        if (fixes.isEmpty()) return emptyList()
        val margin = REACH_M / 111_000.0 * 2
        val minLat = fixes.minOf { it.lat } - margin
        val maxLat = fixes.maxOf { it.lat } + margin
        val minLon = fixes.minOf { it.lon }
        val maxLon = fixes.maxOf { it.lon }
        val out = HashMap<String, Reach>()
        for (p in peaks) {
            if (p.kind !in Viewshed.PEAK_CLASSES || p.name.isBlank()) continue
            val lonMargin = margin / cos(p.lat * PI / 180).coerceAtLeast(0.01)
            if (p.lat !in minLat..maxLat || p.lon !in (minLon - lonMargin)..(maxLon + lonMargin)) continue
            val near = closest(segments, p.lat, p.lon) ?: continue
            if (near.distanceM > REACH_M) continue
            val (eleM, from) = summitHeightM(p, dem) ?: continue
            val demM = dem.elevation(near.lat, near.lon)
            if (!demM.isFinite() || abs(eleM - demM) > HEIGHT_M) continue
            val summit = Summit(key(p.name, p.lat, p.lon), p.name, p.kind, p.lat, p.lon, eleM, from)
            val at = near.timeMs
            val reach = Reach(summit, at, localDate(at ?: startMs, offsetMs(at ?: startMs)), near.distanceM, demM)
            val had = out[summit.key]
            if (had == null || reach.distanceM < had.distanceM) out[summit.key] = reach
        }
        return out.values.sortedBy { it.distanceM }
    }

    /** The point of [segments] nearest ([lat], [lon]), between fixes, with its interpolated time. */
    class Near(val lat: Double, val lon: Double, val timeMs: Long?, val distanceM: Double)

    fun closest(segments: List<List<Fix>>, lat: Double, lon: Double): Near? {
        val my = 6_371_008.8 * PI / 180
        val mx = my * cos(lat * PI / 180)
        var best: Near? = null
        for (seg in segments) {
            if (seg.isEmpty()) continue
            for (i in seg.indices) {
                val a = seg[i]
                val b = if (i + 1 < seg.size) seg[i + 1] else a
                val ax = (a.lon - lon) * mx
                val ay = (a.lat - lat) * my
                val dx = (b.lon - a.lon) * mx
                val dy = (b.lat - a.lat) * my
                val len2 = dx * dx + dy * dy
                val t = if (len2 <= 0.0) 0.0 else (-(ax * dx + ay * dy) / len2).coerceIn(0.0, 1.0)
                val px = ax + t * dx
                val py = ay + t * dy
                val d = sqrt(px * px + py * py)
                if (best == null || d < best.distanceM) {
                    val time = if (a.timeMs != null && b.timeMs != null) a.timeMs + round((b.timeMs - a.timeMs) * t).toLong() else a.timeMs ?: b.timeMs
                    best = Near(a.lat + t * (b.lat - a.lat), a.lon + t * (b.lon - a.lon), time, d)
                }
            }
        }
        return best
    }

    /**
     * The named peaks ([Viewshed.PEAK_CLASSES]) near [segments] from [tiles] (a vector pack's `tile(z, x, y)`): the track cut into
     * stretches of at most [CHUNK_M] from their first fix, each read through [Viewshed.readPeaks] at [FINEST_ZOOM] down to
     * [COARSEST_ZOOM] out to the stretch plus [REACH_M]; each tile is read once; one peak per [key].
     */
    fun peaksAlong(tiles: (Int, Int, Int) -> ByteArray?, segments: List<List<Fix>>): List<Peak> {
        val cache = HashMap<Triple<Int, Int, Int>, ByteArray?>()
        val read = { z: Int, x: Int, y: Int ->
            val k = Triple(z, x, y)
            if (k in cache) cache[k] else tiles(z, x, y).also { cache[k] = it } // a missing tile is remembered too
        }
        val out = LinkedHashMap<String, Peak>()
        for ((lat, lon) in chunks(segments.flatten())) {
            for (p in Viewshed.readPeaks(read, lat, lon, CHUNK_M + REACH_M * 2, zoom = COARSEST_ZOOM, finest = FINEST_ZOOM)) {
                val k = key(p.name, p.lat, p.lon)
                if (k !in out && out.values.none { it.name == p.name && TrackStats.distanceM(it.lat, it.lon, p.lat, p.lon) < 200 }) out[k] = p
            }
        }
        return out.values.toList()
    }

    /** The first fix of each stretch of [fixes] at most [CHUNK_M] from it (the centres [peaksAlong] reads around). */
    fun chunks(fixes: List<Fix>): List<Pair<Double, Double>> {
        val out = ArrayList<Pair<Double, Double>>()
        var at: Fix? = null
        for (f in fixes) {
            val c = at
            if (c == null || TrackStats.distanceM(c.lat, c.lon, f.lat, f.lon) > CHUNK_M) {
                at = f
                out += f.lat to f.lon
            }
        }
        return out
    }

    /** Every track's reaches ([byTrack], track id to its reaches, [startOf] each track's start for the order) as one list per summit, the latest first. */
    fun log(byTrack: Map<String, List<Reach>>, startOf: (String) -> Long = { 0L }): List<Logged> {
        val bySummit = LinkedHashMap<String, MutableList<Pair<String, Reach>>>()
        for ((id, reaches) in byTrack) for (r in reaches) bySummit.getOrPut(r.summit.key) { ArrayList() } += id to r
        return bySummit.values.map { visits ->
            val sorted = visits.sortedWith(compareByDescending<Pair<String, Reach>> { it.second.date }.thenByDescending { it.second.atMs ?: startOf(it.first) })
            Logged(sorted.first().second.summit, sorted.last().second.date, sorted.first().second.date, sorted.size, sorted.map { it.first })
        }.sortedWith(compareByDescending<Logged> { it.last }.thenBy { it.summit.name })
    }

    // ---- The Background work line (T478's list) ----

    /** The backfill now: [running] a pass is under way, [paused] it waits for the screen, [done] of [total] tracks this pass. */
    data class Work(
        val checked: Boolean, val running: Boolean = false, val paused: Boolean = false, val done: Int = 0, val total: Int = 0,
        val summits: Int = 0, val tracks: Int = 0, val outside: Int = 0,
    )

    /**
     * The Background work list's line: "Summits: matching tracks, 3 of 12", "..., paused until Dystopo is open", "Summits: 4
     * reached in 12 tracks", with ", 2 tracks outside your offline maps"; "Summits: not checked yet" before the first pass,
     * "Summits: no tracks yet" with none stored. Pure.
     */
    fun workLine(w: Work): String = "Summits: " + when {
        w.paused -> "matching tracks, ${w.done} of ${w.total}, paused until Dystopo is open"
        w.running -> "matching tracks, ${w.done} of ${w.total}"
        !w.checked -> "not checked yet"
        w.tracks == 0 -> "no tracks yet"
        else -> "${w.summits} reached in ${plural(w.tracks, "track")}" + if (w.outside > 0) ", ${plural(w.outside, "track")} outside your offline maps" else ""
    }

    // ---- Dates and numbers ----

    /** The local date (`yyyy-MM-dd`) of [epochMs] at [offsetMs] from UTC. */
    fun localDate(epochMs: Long, offsetMs: Long): String {
        val day = floor((epochMs + offsetMs) / 86_400_000.0).toLong()
        // Days to civil (the proleptic Gregorian calendar), Howard Hinnant's algorithm.
        val z = day + 719_468
        val era = (if (z >= 0) z else z - 146_096) / 146_097
        val doe = z - era * 146_097
        val yoe = (doe - doe / 1460 + doe / 36_524 - doe / 146_096) / 365
        val doy = doe - (365 * yoe + yoe / 4 - yoe / 100)
        val mp = (5 * doy + 2) / 153
        val d = doy - (153 * mp + 2) / 5 + 1
        val m = if (mp < 10) mp + 3 else mp - 9
        val y = yoe + era * 400 + if (m <= 2) 1 else 0
        return "${y.toString().padStart(4, '0')}-${m.toString().padStart(2, '0')}-${d.toString().padStart(2, '0')}"
    }

    private fun plural(n: Int, noun: String) = if (n == 1) "1 $noun" else "$n ${noun}s"

    private fun fmt4(v: Double): String {
        val n = round(v * 10_000).toLong()
        val sign = if (n < 0) "-" else ""
        val a = abs(n)
        return "$sign${a / 10_000}.${(a % 10_000).toString().padStart(4, '0')}"
    }

    private fun r1(v: Double) = round(v * 10) / 10.0
    private fun r6(v: Double) = round(v * 1e6) / 1e6
}
