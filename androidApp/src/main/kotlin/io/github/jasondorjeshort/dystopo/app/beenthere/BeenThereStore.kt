package io.github.jasondorjeshort.dystopo.app.beenthere

import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import io.github.jasondorjeshort.dystopo.app.DystopoApp
import io.github.jasondorjeshort.dystopo.app.Foreground
import io.github.jasondorjeshort.dystopo.app.PackSet
import io.github.jasondorjeshort.dystopo.app.objectIntStateOf
import io.github.jasondorjeshort.dystopo.app.terrain.PointRead
import io.github.jasondorjeshort.dystopo.app.tracking.Tracking
import io.github.jasondorjeshort.dystopo.geo.WebMercator
import io.github.jasondorjeshort.dystopo.pmtiles.MiniJson
import io.github.jasondorjeshort.dystopo.routing.BeenThere
import io.github.jasondorjeshort.dystopo.store.TrackSummary
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.io.File
import java.util.TimeZone
import java.util.concurrent.Executors
import kotlin.math.floor

/**
 * T506: the summit index, the summits each stored track reached ([BeenThere]), kept on the phone (`files/beenthere.json`):
 * derived from the tracks and the held maps, versioned ([BeenThere.VERSION]), rebuilt whole when the version or the held
 * vector maps change, never synced or sent anywhere (it is not in the track store).
 *
 * **The read API** (T507's Summits list and a track's details; any thread, in memory, empty until the file is loaded):
 * - [summits]: one [BeenThere.Logged] per summit over every track (name, height, first and last date, how many tracks, their
 *   ids), the latest first;
 * - [reachesOf]: the summits one track reached ([BeenThere.Reach]: the summit, the moment and date, how close, the DEM there);
 * - [revision]: Compose state bumped on the main thread after the index changes; read it to recompose.
 *
 * **Where its work runs** (ADR 0071): on its own low-priority thread, only while the app is on screen. A pass starts a few
 * seconds after the map's first frame ([start]), at each return to the screen, and after a recording ends ([runSoon]); it
 * matches only the tracks that are new or changed since the last pass (by id, update time and point count), or every track
 * when the version or the held maps changed. Leaving the screen stops the pass after the track in hand; what was matched is
 * kept, and the next return to the screen goes on. No notification of its own (ADR 0071 decision 5). The Background work list
 * shows it ([workLine]).
 *
 * **Coverage**: a track none of whose fixes lies in a held vector map (the world overview does not count) is `outside` and is
 * matched again when the held maps change; one partly inside is matched where it is and marked `partial`. The DEM is the held
 * one ([PointRead.Mode.HELD]: nothing is fetched). A track recorded as Flying is never matched (`flight`, [BeenThere.counts]).
 */
object BeenThereStore {
    private const val TAG = "DystopoBeenThere"
    private const val FILE = "beenthere.json"

    /** A pass starts this long after the map's first frame (the launch's own work first). */
    const val START_DELAY_MS = 5_000L

    /** Matched tracks between two saves of the file during a pass. */
    private const val SAVE_EVERY = 10

    const val MATCHED = "matched"
    const val PARTIAL = "partial"
    const val OUTSIDE = "outside"
    /** A flight ([BeenThere.counts]): never matched. */
    const val FLIGHT = "flight"

    /** One track's entry: [sig] its id, update time and points when matched, [status] one of [MATCHED], [PARTIAL], [OUTSIDE], [FLIGHT]. */
    class Entry(val sig: String, val status: String, val startMs: Long, val reaches: List<BeenThere.Reach>) {
        fun json(): Map<String, Any?> = linkedMapOf("sig" to sig, "status" to status, "startMs" to startMs, "reaches" to reaches.map { it.json() })
    }

    private val worker = Executors.newSingleThreadExecutor { r -> Thread(r, "dystopo-beenthere").apply { isDaemon = true; priority = Thread.MIN_PRIORITY } }
    private val main by lazy { Handler(Looper.getMainLooper()) }
    private val lock = Any()

    /** Bumped on the main thread after the index changes (Compose state). */
    var revision by objectIntStateOf(0)
        private set

    @Volatile private var entries: Map<String, Entry> = emptyMap()
    @Volatile private var packsSig: String? = null
    @Volatile private var loaded = false
    @Volatile private var started = false
    @Volatile private var file: File? = null

    @Volatile var running = false
        private set
    /** Why a pass waits for the screen (null: none waits). */
    @Volatile var pending: String? = null
        private set
    @Volatile var done = 0
        private set
    @Volatile var total = 0
        private set
    @Volatile var lastRun: Map<String, Any?>? = null
        private set
    @Volatile var runs = 0
        private set

    // ---- the read API ----

    /** Every summit reached, one per summit over all tracks, the latest first. */
    fun summits(): List<BeenThere.Logged> {
        val e = entries
        return BeenThere.log(e.mapValues { it.value.reaches }) { id -> e[id]?.startMs ?: 0L }
    }

    /** The summits track [trackId] reached, nearest first (empty when none, or not matched yet). */
    fun reachesOf(trackId: String): List<BeenThere.Reach> = entries[trackId]?.reaches.orEmpty()

    // ---- running ----

    /** After the map's first frame (`MapController`): loads the file, watches the screen, and runs a pass shortly (once; any thread). */
    fun start(app: DystopoApp) {
        if (started) return
        synchronized(this) {
            if (started) return
            started = true
            file = File(app.filesDir, FILE)
        }
        worker.execute { load() }
        CoroutineScope(Dispatchers.Default).launch {
            kotlinx.coroutines.delay(START_DELAY_MS)
            runSoon(app, "start")
            var was = true
            Foreground.flow.collect { on ->
                if (on && !was) runSoon(app, pending ?: "screen")
                was = on
            }
        }
    }

    /** A pass on the worker when the app is on screen; in the background it waits for the next return (ADR 0071). */
    fun runSoon(app: DystopoApp, why: String) {
        if (!started) return
        if (!Foreground.started) { pending = why; return }
        worker.execute { runCatching { run(app, why, force = false, screen = true, holdMs = 0) }.onFailure { Log.w(TAG, "pass ($why) failed", it) } }
    }

    /** `POST /beenthere/run?async=1`: a pass on the worker whatever the screen (the debug route's). */
    fun runAsync(app: DystopoApp, why: String, force: Boolean, holdMs: Long) {
        ensureFile(app)
        worker.execute { runCatching { run(app, why, force, screen = false, holdMs = holdMs) }.onFailure { Log.w(TAG, "pass ($why) failed", it) } }
    }

    private fun ensureFile(app: DystopoApp) {
        if (file == null) synchronized(this) { if (file == null) file = File(app.filesDir, FILE) }
        if (!loaded) synchronized(lock) { if (!loaded) load() }
    }

    /**
     * One pass now on the calling thread (never the main one); returns the `lastRun` entry. [force] matches every track again;
     * [screen] stops the pass when the app leaves the screen (the debug route's passes run whatever the screen); [holdMs] waits
     * that long before each track (debug: to see the pass in the Background work list).
     */
    fun run(app: DystopoApp, why: String, force: Boolean, screen: Boolean, holdMs: Long): Map<String, Any?> = synchronized(lock) {
        ensureFile(app)
        val t0 = System.currentTimeMillis()
        running = true
        done = 0
        total = 0
        try {
            val t = Tracking.of(app)
            val list = t.call { t.store.list() }.filter { !it.recording }
            val packs = runCatching { app.tiles.packs }.getOrNull()
            val sig = packs?.let(::packsSignature) ?: ""
            var kept = entries
            val rebuild = force || sig != packsSig
            if (rebuild) kept = emptyMap()
            val ids = list.map { it.id }.toSet()
            val next = LinkedHashMap(kept.filterKeys { it in ids })
            val todo = list.filter { next[it.id]?.sig != sigOf(it) }.sortedByDescending { it.createdAt }
            total = todo.size
            packsSig = sig
            var stopped = false
            val dem = PointRead.sampler(PointRead.Mode.HELD, "beenthere")
            for (s in todo) {
                if (holdMs > 0) Thread.sleep(holdMs)
                if (screen && !Foreground.started) { pending = why; stopped = true; break }
                val track = t.call { t.store.track(s.id) } ?: continue
                next[s.id] = matchOne(track, s, packs, dem)
                done++
                entries = LinkedHashMap(next)
                if (done % SAVE_EVERY == 0) save()
            }
            entries = LinkedHashMap(next)
            if (!stopped) pending = null
            runs++
            save()
            publish()
            val ms = System.currentTimeMillis() - t0
            val e = entries.values
            Log.i(TAG, "pass ($why): ${list.size} tracks, $done matched of ${todo.size} in $ms ms${if (stopped) ", stopped (left the screen)" else ""}")
            linkedMapOf<String, Any?>(
                "at" to t0, "why" to why, "ms" to ms, "tracks" to list.size, "matched" to done, "todo" to todo.size, "rebuilt" to rebuild,
                "stopped" to stopped, "outside" to e.count { it.status == OUTSIDE }, "partial" to e.count { it.status == PARTIAL },
                "summits" to summits().size,
            ).also { lastRun = it }
        } finally {
            running = false
        }
    }

    /** One track: its fixes by segment, how many lie in a held vector map, the peaks along it and the summits it reached. */
    private fun matchOne(track: io.github.jasondorjeshort.dystopo.model.Track, s: TrackSummary, packs: PackSet?, dem: io.github.jasondorjeshort.dystopo.routing.ElevationSampler): Entry {
        val segments = track.segments.map { seg -> seg.points.map { BeenThere.Fix(it.lat, it.lon, it.time) } }.filter { it.isNotEmpty() }
        val fixes = segments.flatten()
        if (!BeenThere.counts(track.activity)) return Entry(sigOf(s), FLIGHT, s.createdAt, emptyList())
        if (packs == null || fixes.isEmpty()) return Entry(sigOf(s), OUTSIDE, s.createdAt, emptyList())
        val inside = fixes.count { f -> held(packs, f.lat, f.lon) }
        if (inside == 0) return Entry(sigOf(s), OUTSIDE, s.createdAt, emptyList())
        val tiles = { z: Int, x: Int, y: Int -> packs.osmCandidates(z, x, y).filter { it !== packs.world }.firstNotNullOfOrNull { it.tile(z, x, y) } }
        val peaks = BeenThere.peaksAlong(tiles, segments)
        val tz = TimeZone.getDefault()
        val reaches = BeenThere.match(segments, peaks, dem, { ms -> tz.getOffset(ms).toLong() }, s.createdAt)
        return Entry(sigOf(s), if (inside == fixes.size) MATCHED else PARTIAL, s.createdAt, reaches)
    }

    /** Whether a held vector map (not the world overview) covers the z13 tile at ([lat], [lon]). */
    private fun held(packs: PackSet, lat: Double, lon: Double): Boolean {
        val x = floor(WebMercator.lonToX(lon, 13)).toInt()
        val y = floor(WebMercator.latToY(lat, 13)).toInt()
        return packs.osmCandidates(13, x, y).any { it !== packs.world }
    }

    /** The held vector maps by name and size: when it changes, every track is matched again. */
    private fun packsSignature(p: PackSet): String =
        p.regions.filter { it.osm != null }.map { "${it.name}:${it.osm!!.file.length()}" }.sorted().joinToString("|")

    private fun sigOf(s: TrackSummary) = "${s.id}:${s.updatedAt}:${s.points}"

    // ---- the Background work list ----

    /** The list's line ([BeenThere.workLine]): the pass under way, waiting for the screen, or what the index holds. */
    fun workLine(): String {
        val e = entries.values
        val stoppedPartWay = pending != null && !running && done < total
        return BeenThere.workLine(
            BeenThere.Work(
                checked = loaded && (runs > 0 || e.isNotEmpty()), running = running || stoppedPartWay, paused = stoppedPartWay,
                done = done, total = total, summits = summits().size, tracks = e.size, outside = e.count { it.status == OUTSIDE },
            ),
        )
    }

    // ---- the file ----

    private fun publish() {
        main.post { revision++ }
    }

    private fun save() {
        val f = file ?: return
        runCatching {
            val body = linkedMapOf(
                "v" to BeenThere.VERSION, "packs" to packsSig, "savedAt" to System.currentTimeMillis(),
                "tracks" to entries.mapValues { it.value.json() },
            )
            val tmp = File(f.parentFile, "$FILE.tmp")
            tmp.writeText(MiniJson.encode(body), Charsets.UTF_8)
            if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f) }
        }.onFailure { Log.w(TAG, "save failed", it) }
    }

    /** Reads the file; another version, or one that does not parse, is left to the next pass to rebuild. */
    @Suppress("UNCHECKED_CAST")
    private fun load() {
        val f = file ?: return
        try {
            if (!f.isFile) return
            val m = MiniJson.parseObject(f.readText(Charsets.UTF_8))
            if ((m["v"] as Number?)?.toInt() != BeenThere.VERSION) return
            packsSig = m["packs"] as String?
            entries = (m["tracks"] as Map<String, Map<String, Any?>>?).orEmpty().mapNotNull { (id, e) ->
                runCatching {
                    id to Entry(
                        e["sig"] as String, e["status"] as String, (e["startMs"] as Number).toLong(),
                        (e["reaches"] as List<Map<String, Any?>>).mapNotNull { BeenThere.Reach.fromJson(it) },
                    )
                }.getOrNull()
            }.toMap()
        } catch (e: Exception) {
            Log.w(TAG, "load failed", e)
        } finally {
            loaded = true
            publish()
        }
    }

    /** `GET /beenthere`: the state, the summits, each track's entry, the thresholds and the Background work line. */
    fun json(): Map<String, Any?> = linkedMapOf(
        "version" to BeenThere.VERSION, "loaded" to loaded, "started" to started, "running" to running, "pending" to pending,
        "done" to done, "total" to total, "runs" to runs, "packs" to packsSig, "line" to workLine(), "lastRun" to lastRun,
        "summits" to summits().map { it.json() },
        "tracks" to entries.map { (id, e) -> linkedMapOf("id" to id, "status" to e.status, "reaches" to e.reaches.map { it.json() }) },
        "thresholds" to linkedMapOf(
            "reachM" to BeenThere.REACH_M, "heightM" to BeenThere.HEIGHT_M, "tagOffDemM" to BeenThere.TAG_OFF_DEM_M,
            "zooms" to listOf(BeenThere.FINEST_ZOOM, BeenThere.COARSEST_ZOOM), "chunkM" to BeenThere.CHUNK_M,
        ),
        "file" to file?.let { linkedMapOf("name" to it.name, "bytes" to if (it.isFile) it.length() else null) },
    )
}
