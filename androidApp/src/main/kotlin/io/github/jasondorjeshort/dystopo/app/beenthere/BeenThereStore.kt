package io.github.jasondorjeshort.dystopo.app.beenthere

import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import io.github.jasondorjeshort.dystopo.app.DystopoApp
import io.github.jasondorjeshort.dystopo.app.Foreground
import io.github.jasondorjeshort.dystopo.app.HeldTile
import io.github.jasondorjeshort.dystopo.app.HeldTiles
import io.github.jasondorjeshort.dystopo.app.PackSet
import io.github.jasondorjeshort.dystopo.app.TileService
import io.github.jasondorjeshort.dystopo.app.areas.Areas
import io.github.jasondorjeshort.dystopo.app.areas.RoadsRows
import io.github.jasondorjeshort.dystopo.app.online.AreaReaders
import io.github.jasondorjeshort.dystopo.app.objectIntStateOf
import io.github.jasondorjeshort.dystopo.app.terrain.PointRead
import io.github.jasondorjeshort.dystopo.app.tracking.Tracking
import io.github.jasondorjeshort.dystopo.areas.TileCover
import io.github.jasondorjeshort.dystopo.areas.TileSet
import io.github.jasondorjeshort.dystopo.geo.WebMercator
import io.github.jasondorjeshort.dystopo.gpx.TrackStats
import io.github.jasondorjeshort.dystopo.packs.Holdings
import io.github.jasondorjeshort.dystopo.routing.BeenThere
import io.github.jasondorjeshort.dystopo.store.TrackSummary
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.io.File
import java.util.TimeZone
import java.util.concurrent.Executors
import java.util.zip.CRC32
import kotlin.math.floor

/**
 * T506: the summit index, the summits each stored track reached ([BeenThere]), kept on the phone (`files/beenthere.json`):
 * derived from the tracks and the maps and areas held, versioned ([BeenThere.VERSION]), never synced or sent anywhere (it is
 * not in the track store, which a pass only reads).
 *
 * **The read API** (T507's Summits list and a track's details; any thread, in memory, empty until the file is loaded):
 * - [summits]: one [BeenThere.Logged] per summit over every track (name, height, first and last date, how many tracks, their
 *   ids), the latest first;
 * - [reachesOf]: the summits one track reached ([BeenThere.Reach]: the summit, the moment and date, how close, the DEM there);
 * - [revision]: Compose state bumped on the main thread after the index changes; read it to recompose.
 *
 * **Where its work runs** (ADR 0071): on its own low-priority thread, only while the app is on screen. A pass starts a few
 * seconds after the map's first frame ([start]), at each return to the screen, and after a recording ends ([runSoon]); it
 * matches only the tracks whose entry is out of date ([outOfDate]): new or changed (by id, update time and point count), every
 * track when the offline maps changed, those not wholly inside when the downloaded areas did. Leaving the screen stops the pass after the track in hand; what was matched is
 * kept, and the next return to the screen goes on. No notification of its own (ADR 0071 decision 5). The Background work list
 * shows it ([workLine]).
 *
 * **Coverage**: a track none of whose fixes lies on map tiles held in a map or a downloaded area (T567; the world overview and
 * tiles kept from browsing do not count) is `outside` and is matched again when what is held changes; one with a stretch
 * short of its map (z14) or its elevation (z13), or with an unfinished area over it, is matched where it can be and marked `partial`. The DEM is the held one
 * ([PointRead.Mode.HELD]: nothing is fetched).
 *
 * **Matched once more, nothing lost** (T567): an entry says what it was matched against ([Entry.maps], [Entry.areas]). One made
 * before T567 says nothing, so every track is matched once more, in the background as any pass; that mark lies in each entry of
 * `files/beenthere.json`, so a pass cut off, the app killed too, goes on with the tracks still without it. Until a track's turn
 * its old entry stands, and a summit it had reached stays reached when the map that showed it is gone ([keepReached]). A track recorded as Flying is never matched (`flight`, [BeenThere.counts]).
 */
object BeenThereStore {
    private const val TAG = "DystopoBeenThere"
    private const val FILE = "beenthere.json"

    /** A pass starts this long after the map's first frame (the launch's own work first). */
    const val START_DELAY_MS = 5_000L

    const val MATCHED = "matched"
    const val PARTIAL = "partial"
    const val OUTSIDE = "outside"
    /** A flight ([BeenThere.counts]): never matched. */
    const val FLIGHT = "flight"

    /**
     * One track's entry: [sig] its id, update time and points when matched, [status] one of [MATCHED], [PARTIAL], [OUTSIDE],
     * [FLIGHT]; [maps] and [areas] the offline maps and downloaded areas of that time (null: matched before T567, by maps alone).
     */
    class Entry(val sig: String, val status: String, val startMs: Long, val reaches: List<BeenThere.Reach>, val maps: String? = null, val areas: String? = null) {
        fun json(): Map<String, Any?> = linkedMapOf("sig" to sig, "status" to status, "startMs" to startMs, "maps" to maps, "areas" to areas, "reaches" to reaches.map { it.json() })

        companion object {
            @Suppress("UNCHECKED_CAST")
            fun fromJson(e: Map<String, Any?>) = Entry(
                e["sig"] as String, e["status"] as String, (e["startMs"] as Number).toLong(),
                (e["reaches"] as List<Map<String, Any?>>).mapNotNull { BeenThere.Reach.fromJson(it) }, e["maps"] as String?, e["areas"] as String?,
            )
        }
    }

    /** Whether the track of signature [sig] is matched again with [maps] and [areas] on the phone, [had] its entry. Pure. */
    fun outOfDate(had: Entry?, sig: String, maps: String, areas: String): Boolean =
        had == null || had.sig != sig || had.maps != maps || had.areas != areas && (had.status == OUTSIDE || had.status == PARTIAL)

    /**
     * [now], a track matched again, with the summits its entry [had] and this pass no longer finds: a map or an area that went, or
     * a tile that names a peak no more, takes none back. Not when the track's points changed (a new name or a sync moves only its
     * update time) or it is a flight now, nor a summit [now] has under another key (the same name within
     * 200 m, `BeenThere.peaksAlong`'s rule, or the same spot renamed). Pure.
     */
    fun keepReached(now: Entry, had: Entry?): Entry {
        if (had == null || now.status == FLIGHT || had.sig.substringAfterLast(':') != now.sig.substringAfterLast(':')) return now
        val lost = had.reaches.filter { h -> now.reaches.none { sameSummit(it.summit, h.summit) } }
        return if (lost.isEmpty()) now else Entry(now.sig, now.status, now.startMs, (now.reaches + lost).sortedBy { it.distanceM }, now.maps, now.areas)
    }

    /**
     * [e] with each summit under the key the index [known] has it by already: two copies of the map may put one peak some metres
     * apart, which would make two summits of it and split its count. Pure.
     */
    fun alignKeys(e: Entry, known: Collection<Entry>): Entry {
        if (e.reaches.isEmpty()) return e
        val summits = known.asSequence().flatMap { it.reaches.asSequence() }.map { it.summit }.distinctBy { it.key }.groupBy { it.name }
        return Entry(e.sig, e.status, e.startMs, e.reaches.map { r ->
            val same = summits[r.summit.name]?.let { l -> l.firstOrNull { it.key == r.summit.key } ?: l.firstOrNull { near(it, r.summit) < SAME_NAME_M } }
            if (same == null || same.key == r.summit.key) r else r.copy(summit = same)
        }, e.maps, e.areas)
    }

    private fun near(a: BeenThere.Summit, b: BeenThere.Summit) = TrackStats.distanceM(a.lat, a.lon, b.lat, b.lon)
    private fun sameSummit(a: BeenThere.Summit, b: BeenThere.Summit) = near(a, b).let { it < SAME_SPOT_M || a.name == b.name && it < SAME_NAME_M }
    private const val SAME_NAME_M = 200.0
    private const val SAME_SPOT_M = 30.0

    private val worker = Executors.newSingleThreadExecutor { r -> Thread(r, "dystopo-beenthere").apply { isDaemon = true; priority = Thread.MIN_PRIORITY } }
    private val main by lazy { Handler(Looper.getMainLooper()) }
    private val lock = Any()

    /** Bumped on the main thread after the index changes (Compose state). */
    var revision by objectIntStateOf(0)
        private set

    @Volatile private var index: BeenThereIndex? = null
    private val entries: Map<String, Entry> get() = index?.entries.orEmpty()
    @Volatile private var loaded = false
    @Volatile private var started = false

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
            makeIndex(app)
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

    private fun makeIndex(app: DystopoApp) {
        if (index == null) index = BeenThereIndex(File(app.filesDir, FILE)) { what, e -> Log.w(TAG, what, e) }
    }

    private fun ensureFile(app: DystopoApp) {
        synchronized(this) { makeIndex(app) }
        if (!loaded) synchronized(lock) { if (!loaded) load() }
    }

    /**
     * One pass now on the calling thread (never the main one); returns the `lastRun` entry. [force] matches every track again as
     * if none had been (nothing kept);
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
            val tiles = app.tiles
            val index = checkNotNull(index)
            val sig = packsSignature(tiles.packs)
            val maps = crc(sig)
            val rebuild = force || sig != index.packsSig
            val kept = areasKept()
            val areas = areasSignature(kept)
            val unfinished = unfinished(kept)
            PointRead.forget() // the ground may have come to the phone a moment ago, and an answer here is kept
            val dem = PointRead.sampler(PointRead.Mode.HELD, "beenthere")
            val high = ElevationSeen(dem)
            val p = index.pass(list, sig, maps, areas, force, {
                if (holdMs > 0) Thread.sleep(holdMs)
                !screen || Foreground.started
            }, { n, of -> done = n; total = of }) { s ->
                t.call { t.store.track(s.id) }?.let { app.leaseTiles().use { _ -> matchOne(it, s, app.tiles, dem, high, unfinished, maps, areas) } } // T578b: each track on the maps open then, held while it is read
            }
            val stopped = p.stopped
            pending = if (stopped) why else null
            runs++
            publish()
            val ms = System.currentTimeMillis() - t0
            val e = entries.values
            Log.i(TAG, "pass ($why): ${list.size} tracks, $done matched of ${p.todo} in $ms ms${if (stopped) ", stopped (left the screen)" else ""}")
            linkedMapOf<String, Any?>(
                "at" to t0, "why" to why, "ms" to ms, "tracks" to list.size, "matched" to done, "todo" to p.todo, "rebuilt" to rebuild,
                "stopped" to stopped, "failed" to p.failed, "outside" to e.count { it.status == OUTSIDE }, "partial" to e.count { it.status == PARTIAL },
                "summits" to summits().size,
            ).also { lastRun = it }
        } finally {
            running = false
        }
    }

    /** One track: its fixes by segment, how many lie in a held vector map, the peaks along it and the summits it reached. */
    private fun matchOne(
        track: io.github.jasondorjeshort.dystopo.model.Track, s: TrackSummary, tiles: TileService, dem: io.github.jasondorjeshort.dystopo.routing.ElevationSampler,
        high: ElevationSeen, unfinished: (Int, Int, Int) -> Boolean, maps: String, areas: String,
    ): Entry {
        val segments = track.segments.map { seg -> seg.points.map { BeenThere.Fix(it.lat, it.lon, it.time) } }.filter { it.isNotEmpty() }
        val tz = TimeZone.getDefault()
        val (status, reaches) = if (!BeenThere.counts(track.activity)) FLIGHT to emptyList()
        else reachesOf(segments, { x, y -> held(tiles, x, y) }, tiles.held, unfinished, AreaReaders.vector(tiles), dem, { ms -> tz.getOffset(ms).toLong() }, s.createdAt, high)
        return Entry(sigOf(s), status, s.createdAt, reaches, maps, areas)
    }

    /**
     * Whether the elevation held ([dem]) answers in a z13 tile. A tile seen to answer is not read again: one of these lives for a pass,
     * whose tracks lie mostly in the same few tiles, and a read costs a decoded elevation tile. One that did not answer is asked
     * again, by the next track at a point of its own.
     */
    internal class ElevationSeen(private val dem: io.github.jasondorjeshort.dystopo.routing.ElevationSampler) {
        private val seen = HashSet<Pair<Int, Int>>()
        fun answers(tile: Pair<Int, Int>, at: BeenThere.Fix): Boolean = tile in seen || dem.elevation(at.lat, at.lon).isFinite().also { if (it) seen += tile }
    }

    /**
     * The summits [segments] reached and how much of them could be matched ([MATCHED], [PARTIAL], [OUTSIDE]): [held] says whether
     * the phone holds the map of a z13 tile, [tiles] reads it, [dem] is the elevation held (NaN: none). [MATCHED] is for good, so it
     * is only for a track with its map at the depth the peaks are read at (z14) and its elevation (z13) in [door] all along, and no
     * [unfinished] area over it (by z14 tile), whose download may bring a summit yet. [high] is the pass's.
     */
    internal fun reachesOf(
        segments: List<List<BeenThere.Fix>>, held: (x: Int, y: Int) -> Boolean, door: HeldTiles, unfinished: (z: Int, x: Int, y: Int) -> Boolean,
        tiles: (Int, Int, Int) -> ByteArray?, dem: io.github.jasondorjeshort.dystopo.routing.ElevationSampler, offsetMs: (Long) -> Long, startMs: Long,
        high: ElevationSeen = ElevationSeen(dem),
    ): Pair<String, List<BeenThere.Reach>> {
        // By z13 tile, the smallest the elevation blocks have: a track's thousands of fixes lie in a few.
        val at = segments.flatten().groupBy { f -> floor(WebMercator.lonToX(f.lon, 13)).toInt() to floor(WebMercator.latToY(f.lat, 13)).toInt() }
        if (at.keys.none { (x, y) -> held(x, y) }) return OUTSIDE to emptyList()
        val top = BeenThere.FINEST_ZOOM
        fun has(role: Holdings.Role, z: Int, x: Int, y: Int) = door.at(role, z, x, y).any { it.how == HeldTile.How.PICK || it.how == HeldTile.How.HOLDER }
        fun along(z: Int) = segments.flatMapTo(LinkedHashSet()) { s -> AreaReaders.tilesUnder(s.map { it.lat to it.lon }, z) }
        val whole = along(top).all { (x, y) -> has(Holdings.Role.VECTOR, top, x, y) && !unfinished(top, x, y) } &&
            along(13).all { (x, y) -> has(Holdings.Role.DEM, 13, x, y) } && at.all { (tile, l) -> high.answers(tile, l[l.size / 2]) }
        return (if (whole) MATCHED else PARTIAL) to BeenThere.match(segments, BeenThere.peaksAlong(tiles, segments), dem, offsetMs, startMs)
    }

    /** Whether a held vector map (not the world overview) covers the z13 tile, or a downloaded area holds it. */
    private fun held(tiles: TileService, x: Int, y: Int): Boolean = tiles.packs.let { p -> p.osmCandidates(13, x, y).any { it !== p.world } } ||
        tiles.held.at(Holdings.Role.VECTOR, 13, x, y).any { it.how == HeldTile.How.PICK || it.how == HeldTile.How.HOLDER }

    /** The downloaded areas with a map in them, not the maps' own records nor the roads and peak names kept for a wider ground. */
    private fun areasKept(): List<Areas.Record> {
        Areas.awaitLoaded()
        return Areas.list.filter { it.pack == null && it.opaque == null && !Areas.peakNames(it) && !RoadsRows.routingOnly(it) }
    }

    /** The areas and how far each is: when one comes, goes or is done, the tracks not wholly inside are matched again. */
    private fun areasSignature(kept: List<Areas.Record>): String =
        crc(kept.map { "${it.id}:${it.state}:${it.area.maxZoom}${if (it.raise != null) "+" else ""}" }.sorted().joinToString("|"))

    /** Whether tile z/x/y belongs to an area whose download, or more detail for it, is not finished. */
    private fun unfinished(kept: List<Areas.Record>): (Int, Int, Int) -> Boolean {
        val open = kept.filter { it.state != "done" || it.raise != null }
        val covers = HashMap<Pair<String, Int>, TileSet>()
        return { z, x, y -> open.any { r -> covers.getOrPut(r.id to z) { TileCover.of(r.area, z) }.contains(x, y) } }
    }

    private fun crc(s: String): String = "%08x".format(CRC32().apply { update(s.toByteArray()) }.value)

    /** The held vector maps by name and size: when it changes, every track is matched again. */
    private fun packsSignature(p: PackSet): String =
        p.regions.filter { it.osm != null }.map { "${it.name}:${it.osm!!.file.length()}" }.sorted().joinToString("|")

    internal fun sigOf(s: TrackSummary) = "${s.id}:${s.updatedAt}:${s.points}"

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

    /** Reads the file ([BeenThereIndex.load]). */
    private fun load() {
        try {
            index?.load()
        } finally {
            loaded = true
            publish()
        }
    }

    /** `GET /beenthere`: the state, the summits, each track's entry, the thresholds and the Background work line. */
    fun json(): Map<String, Any?> = linkedMapOf(
        "version" to BeenThere.VERSION, "loaded" to loaded, "started" to started, "running" to running, "pending" to pending,
        "done" to done, "total" to total, "runs" to runs, "packs" to index?.packsSig, "line" to workLine(), "lastRun" to lastRun,
        "summits" to summits().map { it.json() },
        "tracks" to entries.map { (id, e) -> linkedMapOf("id" to id, "status" to e.status, "maps" to e.maps, "areas" to e.areas, "reaches" to e.reaches.map { it.json() }) },
        "thresholds" to linkedMapOf(
            "reachM" to BeenThere.REACH_M, "heightM" to BeenThere.HEIGHT_M, "tagOffDemM" to BeenThere.TAG_OFF_DEM_M,
            "zooms" to listOf(BeenThere.FINEST_ZOOM, BeenThere.COARSEST_ZOOM), "chunkM" to BeenThere.CHUNK_M,
        ),
        "file" to index?.let { i -> linkedMapOf("name" to i.file.name, "bytes" to if (i.file.isFile) i.file.length() else null, "keptAside" to i.aside.isFile) },
    )
}
