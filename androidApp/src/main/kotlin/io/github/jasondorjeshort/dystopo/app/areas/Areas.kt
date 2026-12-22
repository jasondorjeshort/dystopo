package io.github.jasondorjeshort.dystopo.app.areas

import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import io.github.jasondorjeshort.dystopo.app.DystopoApp
import io.github.jasondorjeshort.dystopo.app.PackSet
import io.github.jasondorjeshort.dystopo.app.online.OnlineFetcher
import io.github.jasondorjeshort.dystopo.app.online.OnlineService
import io.github.jasondorjeshort.dystopo.app.online.VersionPins
import io.github.jasondorjeshort.dystopo.app.packs.PackManager
import io.github.jasondorjeshort.dystopo.app.storage.ReplaceFile
import io.github.jasondorjeshort.dystopo.areas.AreaManifest
import io.github.jasondorjeshort.dystopo.areas.AreaOfInterest
import io.github.jasondorjeshort.dystopo.areas.AreaPins
import io.github.jasondorjeshort.dystopo.areas.AreaShape
import io.github.jasondorjeshort.dystopo.areas.NeedsNewerApp
import io.github.jasondorjeshort.dystopo.areas.PolygonRings
import io.github.jasondorjeshort.dystopo.areas.TileSet
import io.github.jasondorjeshort.dystopo.areas.TilesItem
import io.github.jasondorjeshort.dystopo.areas.WantStore
import io.github.jasondorjeshort.dystopo.packs.HeldHere
import io.github.jasondorjeshort.dystopo.pmtiles.MiniJson
import java.io.File
import io.github.jasondorjeshort.dystopo.app.objectStateOf

/**
 * T75: the phone's areas of interest (design principle 4). An area is a box or a route corridor with a zoom range
 * whose data the user asked to have offline; it is recorded here with what its download fetched and is **pinned**:
 * the online tile cache's eviction skips its tiles ([TileCache.keep] is [isPinned], one hook line in
 * `online/TileCache.kt`) until the user unpins it, after which they are ordinary least-recently-used entries.
 *
 * Two kinds of content (see [AreaManifest]):
 * - a box downloads a region pack ("Download this region", [io.github.jasondorjeshort.dystopo.app.online.RegionDownload]):
 *   archives are never evicted, so a pack-backed area stays until it is removed (which deletes the pack);
 * - a corridor (a trip's "Download for offline", `POST /areas/download`) fetches the DEM and vector tiles within its
 *   buffer into the tile cache ([AreaDownload]), where the pins keep them.
 *
 * Records live in `files/areas/areas.json`; each area's manifest (with its tile lists) in `files/areas/<id>.json`.
 * T140 (ADR 0041 §2): records a version-1 reader (v0.1.10 and earlier) cannot parse whole, polygons (T157: and version 3
 * records, an area with a `demMaxZoom`, which v0.1.11 to v0.1.14 keep opaque) and records this
 * build cannot read itself, live in the sibling `files/areas/areas2.json` ([AreaFiles]), so a downgraded build's save
 * loses nothing; this build reads both. A record it cannot read is kept opaque ([Record.opaque]): written back
 * unchanged, pinned by its record-level `bounds` and `zooms`, its card saying the phone needs a newer app.
 * [AheadPrefetch] adds transient pins for the segments ahead during navigation. [coverage] counts what is on the
 * device now: a tile counts when a pack holds it or the cache has it under the area's source.
 *
 * T95: each record keeps the content versions its tiles were fetched at ([Record.versions], per source); the pins
 * carry them ([VersionPins], read by [OnlineFetcher]), so a source's version change keeps the area's tiles and
 * lookups serve them at that version until the area is downloaded again ("Update" when [older] says the source
 * has moved on, or the prefetch ahead on the route).
 */
object Areas : VersionPins {
    const val TAG = "DystopoAreas"

    /** T242: [coverage]'s `why` while the online cache's index is built (the share is unknown until it is whole). */
    const val INDEXING = "indexing"
    private val app: DystopoApp get() = DystopoApp.instance
    /** T342: the records' folder under the app's files dir ([offPacksIn] reads it before the records are loaded). */
    const val DIR = "areas"
    private val dir: File by lazy { File(app.filesDir, DIR).apply { mkdirs() } }
    private val file: File get() = File(dir, "areas.json")
    /** T140 (ADR 0041 §2): what a version-1 reader cannot parse whole. */
    private val sibling: File get() = File(dir, "areas2.json")

    /** One area. [pack] is the region pack of a box; [source] the tile source a corridor's tiles were fetched from. */
    data class Record(
        val id: String,
        val name: String,
        val area: AreaOfInterest,
        val createdAt: Long,
        val pinned: Boolean = true,
        val state: String = "pending",
        val source: String? = null,
        val pack: String? = null,
        val tripId: String? = null,
        val bytes: Long = 0,
        val estimateBytes: Long = 0,
        val tiles: Int = 0,
        val error: String? = null,
        val downloadMs: Long? = null,
        /** T95: per source (cache key) the content versions (`dem`, `osm`; "" for none) the tiles were fetched at. */
        val versions: Map<String, Map<String, String>> = emptyMap(),
        /**
         * T140 (ADR 0041 §2): a record this build cannot read (a newer version or kind): its JSON, written back unchanged,
         * and why. [area] is then the box of its record-level `bounds` and `zooms`, which pins it; nothing downloads it.
         */
        val opaque: Opaque? = null,
        /** T151: where an unfinished download got to ([DownloadCursor]); null when it finished whole or never started. */
        val cursor: DownloadCursor? = null,
        /** T151: the user cancelled its download: never resumed by itself (Retry or Download again clears it). */
        val cancelled: Boolean = false,
        /** T151: the automatic resume's state ([AutoResume]: failures, the next try, why it stopped); null when none. */
        val autoResume: AutoResume? = null,
        /** T170 (T151's follow-up): the download makes the contour tiles too (`contours=1`), kept for its resume and Retry. */
        val contours: Boolean = false,
        /**
         * T342: the map this record names ([pack]) is off: kept on the phone and in the list, read by nothing ([offPacksIn]).
         * Written only when set; a record without it reads on (ADR 0033: an older build's save drops it, the map then reads on).
         */
        val off: Boolean = false,
        /**
         * T386: a raise of detail not finished ([Raise]: the zooms the area holds whole, and whether the user chose Later). Written
         * only when set; a record without it (every record before T386) has none (ADR 0033: an older build's save drops it, and
         * the record then reads as its new detail with its coverage short until it is downloaded again).
         */
        val raise: Raise? = null,
        /**
         * T417 (ADR 0074): an area downloaded in parts in direct mode ([Parts]: how many, how many saved, whether the part after
         * them is started). Written only when set; a record without it (every record before T417) is one part (ADR 0033).
         */
        val parts: Parts? = null,
    ) {
        val kind: String get() = if (pack != null) "pack" else "tiles"

        /** T386: the area at the zooms it holds whole: [area] at [Raise]'s zooms while a raise waits or runs, else [area]. */
        val heldArea: AreaOfInterest get() = raise?.let { area.withZooms(it.minZoom, it.maxZoom, it.demMaxZoom) } ?: area

        /** T140: an opaque record ([opaque]); its card says the phone needs a newer app. */
        val needsNewerApp: Boolean get() = opaque != null

        /** T140: a version-1 reader (v0.1.10) parses this record whole, so it belongs in `areas.json`. */
        val readableByV1: Boolean get() = opaque == null && area.manifestVersion == 1

        fun json(): Map<String, Any?> = opaque?.raw ?: recordJson().also { if (area.manifestVersion > 1) it["version"] = area.manifestVersion }

        private fun recordJson(): LinkedHashMap<String, Any?> = linkedMapOf(
            "id" to id, "name" to name, "kind" to area.kind, "content" to kind, "pinned" to pinned, "state" to state,
            "source" to source, "pack" to pack, "tripId" to tripId, "bytes" to bytes, "estimateBytes" to estimateBytes, "tiles" to tiles,
            "error" to error, "downloadMs" to downloadMs, "createdAt" to createdAt, "bounds" to area.bounds.toList(),
            "lengthM" to area.lengthM.takeIf { it > 0 }, "zooms" to listOf(area.minZoom, area.maxZoom), "area" to area.json(),
            "versions" to versions,
        ).also { m -> // T151: only when set, so a finished record is written as before
            cursor?.let { m["cursor"] = it.json() }
            if (cancelled) m["cancelled"] = true
            autoResume?.let { m["autoResume"] = it.json() }
            if (contours) m["contours"] = true // T170: only when set, so other records are written as before
            if (off) m["off"] = true // T342: the same
            raise?.let { m["raise"] = it.json() } // T386: the same
            parts?.let { m["parts"] = it.json() } // T417: the same
        }

        /** T140: an unreadable record's raw JSON and the sentence that refused it. */
        data class Opaque(val raw: Map<String, Any?>, val reason: String)

        /**
         * T386: a raise of detail not finished. The record already has the new id and zooms ([area]); it holds [minZoom] to
         * [maxZoom] (elevation to [demMaxZoom]) whole, which the lookups read meanwhile ([heldArea]); the added tiles are fetched
         * from `files/areas/<id>.raise.json` ([raiseManifest]). [deferred]: the user chose Later (or stopped it), so nothing
         * starts it but Start ([ResumeCheck] never does).
         */
        data class Raise(val minZoom: Int, val maxZoom: Int, val demMaxZoom: Int?, val deferred: Boolean) {
            fun json(): Map<String, Any?> = linkedMapOf("minZoom" to minZoom, "maxZoom" to maxZoom, "demMaxZoom" to demMaxZoom, "deferred" to deferred)

            companion object {
                fun of(held: AreaOfInterest, deferred: Boolean) = Raise(held.minZoom, held.maxZoom, held.demMaxZoom, deferred)

                /** Null when [m] is not one (the record then reads as its own zooms). */
                fun parse(m: Map<*, *>): Raise? {
                    val lo = (m["minZoom"] as? Number)?.toInt() ?: return null
                    val hi = (m["maxZoom"] as? Number)?.toInt() ?: return null
                    return Raise(lo, hi, (m["demMaxZoom"] as? Number)?.toInt(), m["deferred"] == true)
                }
            }
        }

        /**
         * T417 (ADR 0074): a large area in direct mode, cut into [count] parts ([io.github.jasondorjeshort.dystopo.areas.AreaParts],
         * stable for the area). Parts are saved in order: the first [saved] are held; the part after them (index [saved]) is
         * running or cut short when [started], else it waits for its tap ("Download part k+1"). [updating]: the pass is an Update
         * of an area held whole (it stays whole meanwhile, at mixed versions until the last part); else the first download.
         * [passVersions]: the source's versions when the pass's first part started; the last part records them only if the
         * source still serves them. The part running has its manifest in `<id>.part.json` (its cursor's).
         */
        data class Parts(val count: Int, val saved: Int = 0, val started: Boolean = false, val updating: Boolean = false, val passVersions: Map<String, Map<String, String>>? = null) {
            /** The parts the map and search read: all of them during an Update (the area is whole), else those saved. */
            val held: Int get() = if (updating) count else saved

            /** The state of each part: `saved`, then the record's [state] for a started part (else `waiting`), then `waiting`. */
            fun states(state: String): List<String> = (0 until count).map { k ->
                when {
                    k < saved -> "saved"
                    k == saved && started -> state
                    else -> "waiting"
                }
            }

            fun json(): Map<String, Any?> = linkedMapOf<String, Any?>("count" to count, "saved" to saved, "started" to started, "updating" to updating).also { m ->
                passVersions?.let { m["passVersions"] = it }
            }

            companion object {
                /** Null when [m] is not one (the record then reads as one part). */
                fun parse(m: Map<*, *>): Parts? {
                    val n = (m["count"] as? Number)?.toInt()?.takeIf { it > 0 } ?: return null
                    val pv = (m["passVersions"] as? Map<*, *>)?.mapNotNull { (k, v) ->
                        if (k !is String || v !is Map<*, *>) null else k to v.mapNotNull { (a, b) -> if (a is String && b is String) a to b else null }.toMap()
                    }?.toMap()
                    return Parts(n, ((m["saved"] as? Number)?.toInt() ?: 0).coerceIn(0, n), m["started"] == true, m["updating"] == true, pv)
                }
            }
        }

        companion object {
            /**
             * T140 (ADR 0041 §2): checks the record's `version`, then its area's `kind`, then the fields. A record that
             * fails any of them is kept opaque ([opaqueOf]) when it has an id and bounds to pin it by; else this throws.
             */
            @Suppress("UNCHECKED_CAST")
            fun parse(m: Map<String, Any?>): Record = try {
                AreaManifest.checkVersion((m["version"] as? Number)?.toInt() ?: 1)
                read(m, AreaOfInterest.parse(m["area"] as? Map<String, Any?> ?: throw IllegalArgumentException("area record without area")))
            } catch (e: IllegalArgumentException) {
                opaqueOf(m, e.message ?: "unreadable")
            } catch (e: ClassCastException) {
                opaqueOf(m, "unreadable: ${e.message}")
            }

            /** T140: [m] kept as it is, pinned by its record-level `bounds` and `zooms`; throws when it has no id or bounds. */
            fun opaqueOf(m: Map<String, Any?>, reason: String): Record {
                val id = m["id"] as? String ?: throw IllegalArgumentException("area record without id")
                val b = (m["bounds"] as? List<*>)?.map { (it as? Number)?.toDouble() }
                require(b != null && b.size == 4 && b.all { it != null }) { "area record $id without bounds" }
                val z = (m["zooms"] as? List<*>)?.map { (it as? Number)?.toInt() }
                val lo = (z?.getOrNull(0) ?: 8).coerceIn(0, AreaOfInterest.MAX_ZOOM)
                val hi = (z?.getOrNull(1) ?: 15).coerceIn(lo, AreaOfInterest.MAX_ZOOM)
                val name = m["name"] as? String ?: id
                return Record(
                    id = id, name = name, area = AreaOfInterest(AreaShape.Box(b[0]!!, b[1]!!, b[2]!!, b[3]!!), lo, hi, name),
                    createdAt = (m["createdAt"] as? Number)?.toLong() ?: 0L, pinned = m["pinned"] != false, state = m["state"] as? String ?: "done",
                    source = m["source"] as? String, pack = m["pack"] as? String, bytes = (m["bytes"] as? Number)?.toLong() ?: 0L,
                    estimateBytes = (m["estimateBytes"] as? Number)?.toLong() ?: 0L, tiles = (m["tiles"] as? Number)?.toInt() ?: 0,
                    downloadMs = (m["downloadMs"] as? Number)?.toLong(), versions = versionsOf(m["versions"]), opaque = Opaque(m, reason),
                )
            }

            private fun versionsOf(v: Any?): Map<String, Map<String, String>> = (v as? Map<*, *>).orEmpty().mapNotNull { (k, v) ->
                if (k !is String || v !is Map<*, *>) null else k to v.mapNotNull { (n, ver) -> if (n is String && ver is String) n to ver else null }.toMap()
            }.toMap()

            private fun read(m: Map<String, Any?>, area: AreaOfInterest): Record = Record(
                id = m["id"] as String, name = m["name"] as? String ?: m["id"] as String,
                area = area,
                createdAt = (m["createdAt"] as? Number)?.toLong() ?: 0L, pinned = m["pinned"] != false,
                state = m["state"] as? String ?: "pending", source = m["source"] as? String, pack = m["pack"] as? String,
                tripId = m["tripId"] as? String, bytes = (m["bytes"] as? Number)?.toLong() ?: 0L,
                estimateBytes = (m["estimateBytes"] as? Number)?.toLong() ?: 0L, tiles = (m["tiles"] as? Number)?.toInt() ?: 0,
                error = m["error"] as? String, downloadMs = (m["downloadMs"] as? Number)?.toLong(),
                versions = versionsOf(m["versions"]),
                cursor = (m["cursor"] as? Map<*, *>)?.let { DownloadCursor.parse(it) }, // T151
                cancelled = m["cancelled"] == true,
                autoResume = (m["autoResume"] as? Map<*, *>)?.let { AutoResume.parse(it) },
                contours = m["contours"] == true, // T170
                off = m["off"] == true, // T342: absent reads on
                raise = (m["raise"] as? Map<*, *>)?.let { Raise.parse(it) }, // T386: absent reads none
                parts = (m["parts"] as? Map<*, *>)?.let { Parts.parse(it) }, // T417: absent reads one part
            )
        }
    }

    private val records = LinkedHashMap<String, Record>()
    /** T140: records without even an id or bounds, kept as they were in the sibling file. */
    private val unreadable = ArrayList<Map<String, Any?>>()

    // T444c
    /** T444c: the want store's files ([WantFiles]: `wants.json`, the stubs under the old names, the copies aside). */
    private val wantFiles: WantFiles by lazy { WantFiles(dir) }
    /** T444c: the wants behind [records] ([WantBook]: the two-way view); written at every [changed] that saves. */
    private val book = WantBook()
    /** T444c: what the import at this start did (`GET /wants`); null before it or when it failed ([legacy]). */
    @Volatile private var lastImport: WantFiles.Loaded? = null
    /** T444c: the import failed, so the records were read from and are saved to the old files as before (logged). */
    @Volatile private var legacy = false
    // end T444c
    private val coverMemo = HashMap<String, Map<Int, TileSet>>()
    private var loaded = false
    /**
     * T267: [load] has finished ([current] holds the records' pins). [loaded] is set at its start, so a lookup on another
     * thread that read only [loaded] got [AreaPins.NONE] while the main thread was still reading the records: every kept
     * tile asked then read as unpinned (the tile cache's first recount after its snapshot). The lookups below test this
     * flag and otherwise wait for [load] to end ([awaitLoaded]; a latch, not [load]'s lock, which a lookup under the tile
     * cache's lock must not wait on).
     */
    @Volatile private var ready = false
    /** T332: the records have been read ([list] holds them); the map's message waits for it. */
    val isRead: Boolean get() = ready
    private val readyLatch = java.util.concurrent.CountDownLatch(1)
    @Volatile private var loader: Thread? = null

    /** T267: [load] run or waited for (at most 10 s; not on the thread inside it), so [current] holds the records' pins. */
    private fun awaitLoaded() {
        if (ready) return
        if (!loaded) runCatching { load() }
        if (!loaded || ready || loader === Thread.currentThread()) return // no app yet (unit tests), or the loader itself
        runCatching { readyLatch.await(10, java.util.concurrent.TimeUnit.SECONDS) }
    }

    /**
     * T87: loads this object, and so creates its Compose state ([list], [screenOpen]), on the main thread from
     * `Application.onCreate` before any composition, as `NavSession.prepare()` does (T86): [AheadPrefetch]'s
     * thread could otherwise be the first to touch it while a composition snapshot is open.
     */
    fun prepare() {
        // T157: the country list's and the picker's Compose state too: a debug route's thread (`GET /areas/countries`) touching
        // CountrySizes first while the list composed crashed the app ("Reading a state that was created after the snapshot").
        CountrySizes.revision
        AreaPicker.mode
    }

    /** For the Areas screen (Compose state, replaced on every change). */
    var list by objectStateOf<List<Record>>(emptyList())
        private set

    /** The Areas screen is open. */
    var screenOpen by objectStateOf(false)

    /**
     * T221: an area on its way out, for its row: [record] as it was, the tiles deleted so far of [total] (null until they
     * are counted, and for an area with no tiles to count, a pack). In memory only ([remove] says what a kill leaves).
     */
    data class Removal(val record: Record, val startedAt: Long, val done: Int = 0, val total: Int? = null)

    /** T221: the removals under way, oldest first, for the Areas screen and `GET /areas` (Compose state, replaced on every chunk). */
    var removals by objectStateOf<List<Removal>>(emptyList())
        private set

    /** T221: the ids of the rows whose detail (zooms, bounds) a tap has opened; screen state, never saved. */
    var detailOpen by objectStateOf<Set<String>>(emptySet())

    /** T221: a row tapped: its detail opens, or closes. */
    fun toggleDetail(id: String) {
        detailOpen = if (id in detailOpen) detailOpen - id else detailOpen + id
    }

    @Volatile private var current: AreaPins = AreaPins.NONE
    /** Covers pinned for a while by [AheadPrefetch] (navigation), by key, with the versions they were fetched at (T95). */
    private val transient = LinkedHashMap<String, Pair<Map<Int, TileSet>, Map<String, Map<String, String>>>>()

    /**
     * The tile cache hook (the default of [TileCache.keep], so it holds from the cache's first trim at start-up):
     * true for tiles of a pinned area (and of the segments ahead while navigating).
     */
    fun isPinned(key: String): Boolean {
        awaitLoaded() // before the app is up (unit tests) nothing is pinned; T267: the records read, not only begun
        // T403: a peak names row pins only its own route's tiles (`<source>/peaks/...`), never the map's tiles in its disc.
        return current.isPinned(key) || (key.split('/').getOrNull(1) == io.github.jasondorjeshort.dystopo.app.horizon.OnlinePeaks.ROUTE && peakPins.isPinned(key))
    }

    /** T403: the covers of the peak names rows ([peakNames]), which pin their own route only ([isPinned]). */
    @Volatile private var peakPins: AreaPins = AreaPins.NONE

    /** T236: the covers of the tile areas on the one list, built again only when [list] changes ([isRecorded]). */
    @Volatile private var recordedPins: Pair<List<Record>, AreaPins>? = null

    /**
     * T236 (ADR 0056 B3): true when the cache entry [key] is a tile of an offline map on the list (a tile area, kept or
     * "May be cleared"), for the status chip's "on this phone". Unlike [isPinned] it asks the records' covers only, not
     * navigation's transient pins, which have no row to link to. Takes no lock; any thread (the chip asks from a worker).
     */
    fun isRecorded(key: String): Boolean {
        awaitLoaded()
        val all = list
        val memo = recordedPins
        val pins = if (memo != null && memo.first === all) memo.second else {
            val tiles = all.filter { it.pack == null && !peakNames(it) && !RoadsRows.routingOnly(it) } // T403: a peak names row is no map; T434: nor a roads row
            AreaPins(
                tiles.map { r -> if (r.opaque != null) AreaPins.cover(opaquePinArea(r.area, AreaDownload.heapTiles())) else pinCover(r.area) }, // T443b: whole cells
                demTops = tiles.map { r -> r.area.demMaxZoom.takeIf { r.opaque == null } },
            ).also { recordedPins = all to it }
        }
        return pins.isPinned(key)
    }

    /** T343: the finished tile areas as holdings, built again only when [list] changes ([holdings]). */
    @Volatile private var heldAreas: Pair<List<Record>, List<HeldHere.Holding>>? = null

    /**
     * T343: everything on the phone as [HeldHere] holdings, for the status chip, the map's
     * Download button and the Download card: each offline map on the phone (its box and its archives' deepest zooms; with
     * a map archive it brings routing and place search, as its row says; T342: [HeldHere.Holding.off] when it is off), and
     * each finished tile area (its own cells at its zooms, map only). A map that does not open (T352) holds nothing. Any
     * thread but the UI one (it reads the maps' headers, cached by [PackManager]).
     */
    fun holdings(): List<HeldHere.Holding> {
        val pm = PackManager.get(app)
        val inUse = pm.inUse().toSet()
        val off = pm.offNames()
        val maps = pm.list().filter { it.info.name in inUse || it.info.name in off }.mapNotNull { l ->
            val box = l.info.bounds ?: return@mapNotNull null
            HeldHere.Holding(
                l.info.name, HeldHere.Kind.MAP, box, l.info.vector?.maxZoom, l.info.dem?.maxZoom, routing = l.info.vector != null, off = l.info.name in off,
            )
        }
        awaitLoaded()
        val all = list
        val areas = heldAreas?.takeIf { it.first === all }?.second ?: all.filter { keptWhole(it) && !peakNames(it) && !RoadsRows.routingOnly(it) }.map { r -> // T403; T434: a roads row is routing data, no map
            val sets = java.util.concurrent.ConcurrentHashMap<Int, TileSet>()
            val a = r.heldArea // T386: what it holds whole while a raise waits or runs
            val parts = heldCells(r) // T417: an area in parts, where its parts are saved
            HeldHere.Holding(
                r.name, HeldHere.Kind.AREA, a.bounds, a.maxZoom, a.demMaxZoom ?: a.maxZoom, routing = false,
                cells = { z, x, y -> sets.getOrPut(z) { io.github.jasondorjeshort.dystopo.areas.TileCover.of(a, z) }.contains(x, y) && parts?.invoke(z, x, y) != false }, // T417
            )
        }.also { heldAreas = all to it }
        return maps + areas
    }

    /** T354: [lookupHoldings]' areas, built again only when [list] changes. */
    @Volatile private var lookupAreas: Pair<List<Record>, List<io.github.jasondorjeshort.dystopo.packs.Holdings.Holding>>? = null

    /**
     * T354 (ADR 0066's lookup): the inputs [holdings] builds for [HeldHere], as the lookup's
     * [io.github.jasondorjeshort.dystopo.packs.Holdings.Holding]s, except the maps that are open, which
     * `PackSet.holdings` gives from the archives the tile service ranks: each map that is off (T342: listed, holding nothing;
     * its archives' zooms and boxes from [PackManager]'s headers) and each finished tile area (its own cells at its zooms,
     * the map from its first zoom to its deepest, the elevation to its `demMaxZoom`; the vector profile OpenMapTiles, the
     * online source's). Any thread but the UI one.
     */
    fun lookupHoldings(): List<io.github.jasondorjeshort.dystopo.packs.Holdings.Holding> {
        val pm = PackManager.get(app)
        val off = pm.offNames()
        fun stored(a: io.github.jasondorjeshort.dystopo.packs.PackArchiveInfo?) = a?.let { io.github.jasondorjeshort.dystopo.packs.Holdings.Stored(it.minZoom, it.maxZoom, it.bounds) }
        val offMaps = pm.list().filter { it.info.name in off }.map { l ->
            io.github.jasondorjeshort.dystopo.packs.Holdings.Holding(l.info.name, io.github.jasondorjeshort.dystopo.packs.Holdings.Kind.MAP, stored(l.info.vector), stored(l.info.dem), off = true)
        }
        awaitLoaded()
        val all = list
        val areas = lookupAreas?.takeIf { it.first === all }?.second ?: all.filter { keptWhole(it) && !peakNames(it) && !RoadsRows.routingOnly(it) }.map { r -> // T403; T434: a roads row is routing data, no map
            val sets = java.util.concurrent.ConcurrentHashMap<Int, TileSet>()
            val a = r.heldArea // T386
            val parts = heldCells(r) // T417
            io.github.jasondorjeshort.dystopo.packs.Holdings.Holding(
                r.name, io.github.jasondorjeshort.dystopo.packs.Holdings.Kind.AREA,
                io.github.jasondorjeshort.dystopo.packs.Holdings.Stored(a.minZoom, a.maxZoom, a.bounds),
                // T403: an elevation cap below its first zoom (a kept peak names read, `OnlinePeaks.areaFor`) holds no elevation.
                io.github.jasondorjeshort.dystopo.packs.Holdings.Stored(a.minZoom, a.demMaxZoom ?: a.maxZoom, a.bounds).takeIf { a.demTop >= a.minZoom },
                io.github.jasondorjeshort.dystopo.packs.VectorProfile.OPENMAPTILES,
                cells = { _, z, x, y -> sets.getOrPut(z) { io.github.jasondorjeshort.dystopo.areas.TileCover.of(a, z) }.contains(x, y) && parts?.invoke(z, x, y) != false }, // T417
            )
        }.also { lookupAreas = all to it }
        return offMaps + areas
    }

    /** T95 ([VersionPins]): the pins with their versions, for the fetcher's lookups and version changes. */
    override fun pins(): AreaPins {
        awaitLoaded()
        return current
    }

    /**
     * T95 ([VersionPins]): [source]'s version of [name] moves on from [old] (a known one). A pinned record (or transient pin) that
     * never recorded one for that source (made before T95) takes [old], the version its tiles were fetched at.
     */
    @Synchronized
    override fun adopt(source: String, name: String, old: String) {
        if (!loaded) runCatching { load() }.onFailure { return }
        var n = 0
        fun take(v: Map<String, Map<String, String>>): Map<String, Map<String, String>>? =
            if (v[source]?.containsKey(name) == true) null else v + (source to (v[source].orEmpty() + (name to old)))
        for ((id, r) in records.toList()) if (r.pinned && r.pack == null && r.opaque == null) take(r.versions)?.let { records[id] = r.copy(versions = it); n++ }
        for ((k, t) in transient.toList()) take(t.second)?.let { transient[k] = t.first to it; n++ }
        if (n > 0) {
            Log.i(TAG, "$n areas take $name version '$old' of $source")
            changed()
        }
    }

    /**
     * T95: the content names (`dem`, `osm`) whose version [r] was fetched at differs from what its source serves
     * now ("older than the source"); empty when they agree, null when not known (no online source, or none recorded).
     * T106 (ADR 0030's deferred item): an area fetched from another source than the one the phone uses now
     * ([fromOtherSource]) is older too, in every name it holds: its tiles sit under that source's key, which no lookup
     * reads any more, so the map finds none of them and Update fetches them from the source set now.
     */
    fun older(r: Record): List<String>? {
        if (r.pack != null || r.source == null || r.opaque != null) return null
        val f = runCatching { OnlineService.get(app).fetcher }.getOrNull() ?: return null
        val key = OnlineFetcher.keyFor(r.source)
        val s = f.sourceList.firstOrNull { it.key == key } ?: return otherSourceNames(r.versions[key])
        val recorded = r.versions[key] ?: return null
        val current = HashMap(s.versions)
        // T443c (ADR 0060, S1): by the want's per-cell summary ([cellSummary], never a ledger read: this runs during composition),
        // which without its key reads as the record's versions over every cell.
        val byCells = cellSummary(r)?.takeIf { key in it.sources }?.older(key, current) ?: AreaPins.older(recorded, current)
        // T398: an area the phone's readers filled before their DEM had a version holds z12 data copied deeper.
        return (byCells + io.github.jasondorjeshort.dystopo.app.online.DirectSources.unversionedDemOlder(key, recorded, current)).distinct().sorted()
    }

    /** T106: [r] was fetched from a source the phone no longer uses (its server changed, or no server became one). */
    fun fromOtherSource(r: Record): Boolean {
        if (r.pack != null || r.source == null) return false
        val f = runCatching { OnlineService.get(app).fetcher }.getOrNull() ?: return false
        val key = OnlineFetcher.keyFor(r.source)
        return f.sourceList.none { it.key == key }
    }

    @Synchronized
    private fun load() {
        if (loaded) return
        dir // the app's files dir; throws before the app exists, leaving [loaded] false
        loaded = true
        loader = Thread.currentThread()
        try {
            loadRecords()
        } finally { // T267: the lookups waiting in awaitLoaded go on (with what was read, as before when it failed)
            ready = true
            loader = null
            readyLatch.countDown()
        }
    }

    private fun loadRecords() {
        // T444c (the want's specification §3): the want store, imported at every start over the old files and the pack files on the
        // phone, then written in its order; the records are its area-shaped view. T140's two files are read as they were only when
        // the import itself fails ([legacy]), so the app still opens.
        val imported = runCatching {
            val roots = app.packRoots()
            wantFiles.load(WantFiles.packFilesIn(roots), PackSet.storedOff(roots), kotlin.random.Random.Default).also { l ->
                for (name in WantBook.offPacksOf(l.store)) PackSet.storeOff(roots, name, true) // spec §3: an off map stays off in an old build
            }
        }.onFailure { Log.w(TAG, "the want store could not be imported; the area files are read as they are", it) }.getOrNull()
        lastImport = imported
        if (imported != null) {
            for (r in book.adopt(imported.store)) records[r.id] = r
            unreadable += imported.store.unreadable
            Log.i(TAG, "wants: ${imported.store.wants.size} (first import ${imported.first}, ${imported.ms} ms): ${MiniJson.encode(imported.counters.json())}")
        } else {
            legacy = true
            // T140: both files (the sibling holds what a version-1 reader cannot parse), each record by version, kind, fields.
            fun text(f: File) = runCatching { f.takeIf { it.isFile }?.readText() }.onFailure { Log.w(TAG, "${f.name} unreadable", it) }.getOrNull()
            val files = AreaFiles.decode(text(file), text(sibling)) { what, e -> Log.w(TAG, what, e) }
            for (r in files.records) records[r.id] = r
            unreadable += files.unreadable
        }
        records.values.count { it.opaque != null }.takeIf { it > 0 }?.let { Log.i(TAG, "$it areas need a newer app; kept as they are") }
        // T151: the repair at start. A record left "downloading" by a process that ended has no live job: it becomes partial
        // (Retry shows at once, and the resume check picks it up) or cancelled when the user had cancelled it.
        val live = AreaDownload.job?.takeIf { it.running }?.id
        for (r in records.values.toList()) repairedAtStart(r, live)?.let { records[r.id] = it; repaired += r.id }
        if (repaired.isNotEmpty()) Log.i(TAG, "repaired ${repaired.size} interrupted downloads: $repaired")
        changed(save = repaired.isNotEmpty())
    }

    /** T151: the ids [load] found left "downloading" with no live job and repaired (`GET /areas/resume`). */
    val repaired: MutableList<String> = java.util.Collections.synchronizedList(ArrayList())

    /** Installs the cache hook (called when the online service starts) and reads the records. */
    fun attach(service: OnlineService) {
        ledger = service.cells // T443c: the pins' per-cell view ([cellView])
        load()
        onPinsChanged = { service.cache.recountPinned() }
        service.cache.attachPins(::isPinned) // T267: eviction waits for this; the pinned counts are taken again once the index is whole // T91: pinned bytes have their own budget; T242: on its thread, once the index is whole
        // T151: the cache's keys as rows, for coverage; T242: once the index is whole, on its thread (it walked the keys here on the main thread)
        service.cache.whenReady("areas-rows") { rowsOf(service.cache) }
        AheadPrefetch.start()
        // T387 (ADR 0071): T130's corridors at the start and T151's resume check with its foreground trigger are the launch's
        // `pending` stage (`DystopoApp.resumePendingWork`), at the first screen.
    }

    /**
     * T151: the online cache's keys as rows ([CachedRows]), kept by its [TileCache.onIndex] hook; one per cache. T242: built
     * once the cache's index is whole ([TileCache.forEachKey] waits for it, off the main thread); [coverage] answers
     * `indexing` until then.
     */
    @Volatile private var cacheRows: Pair<io.github.jasondorjeshort.dystopo.app.online.TileCache, CachedRows>? = null

    private val rowsLock = Any() // not the object's lock: the cache calls [isPinned] under its own lock

    private fun rowsOf(cache: io.github.jasondorjeshort.dystopo.app.online.TileCache): CachedRows = synchronized(rowsLock) {
        cacheRows?.takeIf { it.first === cache }?.second ?: CachedRows().also { rows ->
            // The hook first, then every key already there (under the cache's lock: a key added meanwhile is added twice, which is harmless).
            cache.onIndex += { key, present -> if (present) rows.add(key) else rows.remove(key) } // T443b: one hook of the list
            cache.forEachKey { rows.add(it) }
            cacheRows = cache to rows
        }
    }

    // T443b
    /**
     * T443b (ADR 0060, the walk by cell): the tiles of cell [key] the online cache holds under any of [prefixes] (`<source>/<route>[@<version>]`,
     * [keyPrefixes]) with extension [ext], as the cell's mask ([io.github.jasondorjeshort.dystopo.areas.Cells.bit]), read from the index's
     * rows ([CachedRows], built once the index is whole: call it off the main thread).
     */
    fun cellMask(prefixes: List<String>, ext: String, key: io.github.jasondorjeshort.dystopo.areas.CellKey): Long {
        val rows = rowsOf(OnlineService.get(app).cache)
        var m = 0L
        for (p in prefixes) m = m or rows.mask(p, ext, key.z, key.cx shl key.shift, key.cy shl key.shift, key.side)
        return m
    }

    /**
     * T443b (T466's follow-up: the walk fetches whole cells, so the pins hold them): [area]'s pinned cover ([AreaPins.cover]) with every
     * cell it reaches taken whole from z10 ([wholeCellCover]); a roads row's z7 and a map's z8 and z9 are as before (a cell there is a tile).
     */
    fun pinCover(area: AreaOfInterest): Map<Int, TileSet> = wholeCellCover(AreaPins.cover(area))
    // end T443b

    fun all(): List<Record> {
        load()
        return synchronized(this) { records.values.toList() }
    }

    fun get(id: String): Record? = all().firstOrNull { it.id == id || (id.length >= 4 && it.id.startsWith(id)) }

    @Synchronized
    fun put(r: Record) {
        load()
        records[r.id] = r
        changed()
    }

    @Synchronized
    fun update(id: String, f: (Record) -> Record): Record? {
        load()
        val r = records[id] ?: return null
        val n = f(r)
        records[id] = n
        changed()
        return n
    }

    /**
     * T342: sets [Record.off] on every readable record naming the map [pack]; the number of records changed or already so
     * (0: no record names it, and the caller keeps the state in the list beside the primary, [io.github.jasondorjeshort.dystopo.app.PackSet.storeOff]).
     */
    @Synchronized
    fun setPackOff(pack: String, off: Boolean): Int {
        load()
        val ids = records.values.filter { it.pack == pack && it.opaque == null }.map { it.id }
        for (id in ids) records[id] = records[id]!!.copy(off = off)
        val fileOnly = !legacy && book.setFileOnlyOff(pack, off) // T444c: a map no record names has a want of its own
        if (ids.isNotEmpty()) changed() else if (fileOnly) saveWants()
        return ids.size
    }

    // T444c
    /** T444c: the want store saved as it is (a change no record shows: a pack's want found by its file). */
    private fun saveWants() {
        if (!legacy && loaded) runCatching { wantFiles.save(book.store) }.onFailure { Log.w(TAG, "saving the wants failed", it) }
    }

    /** T444c: the names of the pack files the last reconcile saw ([packsListed]). */
    @Volatile private var reconciledPacks: Set<String>? = null

    /**
     * T444c (spec §5, the reconcile): `PackManager.list` read the pack files anew ([listed]); a file without a want gets its own
     * and a pack's want found by its file whose file is gone goes. Only when the names changed since the last time; never before
     * the import at start (which folds the files itself).
     */
    fun packsListed(listed: List<PackManager.Listed>) {
        if (!ready || legacy) return
        val names = listed.map { it.info.name }.toSet()
        if (names == reconciledPacks) return
        val files = listed.mapNotNull { l -> WantFiles.packFileOf(l.info, l.files.files.maxOfOrNull { it.lastModified() } ?: 0L) }
        synchronized(this) {
            if (book.reconcilePacks(files, PackSet.storedOff(app.packRoots()))) saveWants()
            reconciledPacks = names
        }
    }

    /** T444c: the row of a stub adopted after the store was lost (spec §3 and its table of strings). */
    const val DETAILS_LOST = "This area's details could not be read. Its tiles are kept."

    /** T444c: [r] is a stub adopted as an opaque record (its details lost, its box and versions kept): its row says [DETAILS_LOST]. */
    fun detailsLost(r: Record): Boolean = r.opaque?.raw?.containsKey(io.github.jasondorjeshort.dystopo.areas.WantStubs.STUB) == true

    /**
     * T444c: `GET /wants` (`AreaRoutes`' comment): every want with its local and content ids, asks and kind; the counts; what the
     * import at this start did (`stubsAdopted`, `storeLost` and the rest of its counters); the save count, the saves' times, the
     * copies aside and the stubs written. [packs] is the pack list just read (which runs the reconcile).
     */
    fun wantsJson(): Map<String, Any?> {
        load()
        val (s, shown) = synchronized(this) { book.store to records.keys.associateBy { book.localIdOf(it) } }
        val imp = lastImport
        val wants = s.wants.map { WantBook.wantJson(it, shown[it.id]) }
        val stubs = s.wants.sumOf { io.github.jasondorjeshort.dystopo.areas.WantStubs.of(it, WantBook.stubMaps(it)).size } // T443c
        return linkedMapOf(
            "store" to if (legacy) "legacy" else WantStore.FILE, "count" to wants.size,
            "counts" to wants.groupingBy { it["kind"] as String }.eachCount(),
            "asks" to s.wants.flatMap { w -> w.asks.filter { it.reason.stored }.map { it.reason.key } }.groupingBy { it }.eachCount(),
            "records" to records.size, "packFiles" to reconciledPacks?.size,
            "stubsAdopted" to imp?.counters?.stubsAdopted, "storeLost" to imp?.counters?.storeLost,
            "import" to imp?.let { linkedMapOf("first" to it.first, "ms" to it.ms, "copied" to it.copied, "copiesDeleted" to it.copiesDeleted) + it.counters.json() },
            "saveCount" to s.saveCount, "saves" to wantFiles.saves, "lastSaveMs" to wantFiles.lastSaveMs, "maxSaveMs" to wantFiles.maxSaveMs,
            "fileBytes" to wantFiles.store.length(), "stubs" to stubs, "copies" to wantFiles.copiesJson(), "unreadable" to s.unreadable.size,
            "offPacks" to book.offPacks().sorted(), "frozen" to wantFiles.frozen,
            "wants" to wants,
        )
    }

    /**
     * T444c's fixture (`POST /wants/fixture/unreadable`, debug builds): a stub adopted as after a lost store, an area named [name]
     * over [box] at zooms 8 to [maxZoom] (its row reads [DETAILS_LOST]); the record. Through [put], as the import adopts one.
     */
    fun adoptStubFixture(name: String, box: io.github.jasondorjeshort.dystopo.packs.PackBounds, maxZoom: Int): Record {
        check(!legacy) { "the want store is not in use (the import failed)" }
        val area = AreaOfInterest(AreaShape.Box(box.minLon, box.minLat, box.maxLon, box.maxLat), 8, maxZoom, name)
        val stub = linkedMapOf<String, Any?>(
            "id" to area.id, "name" to name, "bounds" to box.toList(), "zooms" to listOf(8, maxZoom), "pinned" to true, "state" to "done",
            "source" to null, "versions" to emptyMap<String, Any?>(), "bytes" to 0L, "estimateBytes" to 0L, "tiles" to 0, "createdAt" to System.currentTimeMillis(),
            "downloadMs" to null, io.github.jasondorjeshort.dystopo.areas.WantStubs.STUB to 1,
        )
        val r = Record.parse(MiniJson.parseObject(MiniJson.encode(stub)))
        put(r)
        return r
    }

    /** T444c's fixture with `lose=1`: the store cut in half and no save after it in this process, so the next start loses it. */
    fun breakStoreFixture(): Map<String, Any?> {
        check(!legacy) { "the want store is not in use (the import failed)" }
        synchronized(this) { wantFiles.breakStore() }
        return linkedMapOf("broken" to wantFiles.store.name, "bytes" to wantFiles.store.length(), "frozen" to true, "next" to "restart the app: every stub is adopted")
    }
    // end T444c

    // T443c
    /** T443c: the cell ledger the pins' per-cell view reads ([attach]); null before the online service starts (unit tests). */
    @Volatile private var ledger: io.github.jasondorjeshort.dystopo.app.online.CellLedger? = null

    /**
     * T443c (ADR 0060, S1: "the per-cell version is the truth for `AreaPins.holds`"): T443h's view the pins read, from the ledger
     * ([OnlineFetcher.newestHeld]: a cell is held at its newest version made whole); a cell the ledger does not know, or a ledger
     * not ready (building, T443j), keeps the covers' versions. An in-memory lookup per tile, no file read.
     */
    private val cellView = io.github.jasondorjeshort.dystopo.areas.CellVersionView { key ->
        ledger?.takeIf { it.ready }?.let { OnlineFetcher.newestHeld(key, it.records(key)) }
    }

    /** T443c: each record id to the want it shows ([WantBook]), rebuilt at every [changed]; read without a lock (composition). */
    @Volatile private var wantMemo: Map<String, io.github.jasondorjeshort.dystopo.areas.Want> = emptyMap()

    private fun wantsByRecord(): Map<String, io.github.jasondorjeshort.dystopo.areas.Want> {
        if (legacy) return emptyMap()
        val byLocal = book.store.wants.associateBy { it.id }
        return records.keys.mapNotNull { id -> book.localIdOf(id)?.let { byLocal[it] }?.let { id to it } }.toMap()
    }

    /** T443c: a walk by cell of an area's whole manifest under way, its summary moved at each cell's end ([cellEnded]). */
    private class CellWalk(val source: String, val current: Map<String, String>) {
        @Volatile var summary: io.github.jasondorjeshort.dystopo.areas.CellVersionSummary = io.github.jasondorjeshort.dystopo.areas.CellVersionSummary.EMPTY
        @Volatile var lastFetchedAt = 0L
        @Volatile var savedAt = 0L
        @Volatile var dirty = false
    }

    private val walks = java.util.concurrent.ConcurrentHashMap<String, CellWalk>()

    /** T443c: how often a walk's summary is written into its want while it runs (and once at its end). */
    const val SUMMARY_SAVE_MS = 2_000L

    /**
     * T443c (T443h's follow-ups): the walk by cell of record [id]'s whole manifest starts ([AreaDownload]'s walk; not a part's nor a
     * raise's, whose cells are a share of the area's). [wanted] are its cells from [source], [present] those present at [current]
     * versions now. The summary starts from the want's own ([cellSummaryAtStart]: a want without the key has [wanted] passed to
     * `fromProgress`), and each cell the walk makes whole moves one cell to the current version ([cellEnded]).
     */
    fun cellWalkStarted(id: String, source: String, wanted: io.github.jasondorjeshort.dystopo.areas.CellSet, present: Map<String, Int>, current: Map<String, String>) {
        val w = CellWalk(source, current)
        val want = wantMemo[id]
        val recorded = get(id)?.versions?.get(source).orEmpty()
        w.summary = cellSummaryAtStart(want?.progress.orEmpty(), wanted, source, recorded, current, present)
        w.lastFetchedAt = (want?.progress?.get(io.github.jasondorjeshort.dystopo.areas.WantView.LAST_FETCHED_AT) as? Number)?.toLong() ?: 0L
        w.dirty = true
        walks[id] = w
        saveWalk(id, w)
    }

    /**
     * T443c: the walk of [id] made cell [key] whole at [version] at [fetchedAt] (the ledger's record): one cell moves to [version]
     * from the version it was counted under (its newest before this, else the oldest other one held). Written into the want every
     * [SUMMARY_SAVE_MS] and at the walk's end.
     */
    fun cellEnded(id: String, key: io.github.jasondorjeshort.dystopo.areas.CellKey, version: String, fetchedAt: Long) {
        val w = walks[id] ?: return
        if (key.source != w.source) return
        val before = ledger?.records(key)?.filter { it.version != version && it.fetchedAtMs > 0 && !it.removed }?.maxByOrNull { it.fetchedAtMs }?.version
        synchronized(w) {
            w.summary = cellMovedTo(w.summary, w.source, key.route, before, version)
            w.lastFetchedAt = maxOf(w.lastFetchedAt, fetchedAt)
            w.dirty = true
        }
        if (fetchedAt - w.savedAt >= SUMMARY_SAVE_MS) saveWalk(id, w)
    }

    /** T443c: the walk of [id] ended: its summary written, the walk forgotten. */
    fun cellWalkEnded(id: String) {
        val w = walks.remove(id) ?: return
        saveWalk(id, w)
    }

    private fun saveWalk(id: String, w: CellWalk) {
        if (!w.dirty || legacy || !loaded) return
        val values = synchronized(w) {
            w.dirty = false
            w.savedAt = System.currentTimeMillis()
            linkedMapOf<String, Any?>(io.github.jasondorjeshort.dystopo.areas.CellVersionSummary.KEY to w.summary.json()).also {
                if (w.lastFetchedAt > 0) it[io.github.jasondorjeshort.dystopo.areas.WantView.LAST_FETCHED_AT] = w.lastFetchedAt
            }
        }
        setWantOnly(id, values)
    }

    /** T443c: [values] (keys only the want holds) set in the want record [id] shows, and the store saved. */
    @Synchronized
    internal fun setWantOnly(id: String, values: Map<String, Any?>): Boolean {
        load()
        if (legacy) return false
        val local = book.localIdOf(id) ?: return false
        if (!book.setWantOnly(local, values)) return false
        runCatching { wantFiles.save(book.store) }.onFailure { Log.w(TAG, "saving the wants failed", it) }
        wantMemo = wantsByRecord()
        return true
    }

    /**
     * T443c: [r]'s per-cell summary: the walk's under way, else the one its want keeps (`cellVersions`); null without one (a want
     * that never walked by cell since T443c, a pack's, an opaque one, the legacy files), and the readers keep the record's versions.
     */
    fun cellSummary(r: Record): io.github.jasondorjeshort.dystopo.areas.CellVersionSummary? =
        walks[r.id]?.summary ?: wantMemo[r.id]?.progress?.get(io.github.jasondorjeshort.dystopo.areas.CellVersionSummary.KEY)?.let { io.github.jasondorjeshort.dystopo.areas.CellVersionSummary.parse(it) }

    /**
     * T443c: "N of M places current" for [r] from its summary alone (never the ledger): its source's cells, those at the version the
     * source serves now; null without a summary or a source.
     */
    fun placesCurrent(r: Record): io.github.jasondorjeshort.dystopo.areas.CurrentCells? {
        if (r.pack != null || r.source == null || r.opaque != null) return null
        val f = runCatching { OnlineService.get(app).fetcher }.getOrNull() ?: return null
        val key = OnlineFetcher.keyFor(r.source)
        val s = f.sourceList.firstOrNull { it.key == key } ?: return null
        val summary = cellSummary(r)?.takeIf { key in it.sources } ?: return null
        return summary.current(key, HashMap(s.versions)).takeIf { it.cells > 0 }
    }

    /**
     * T443c (T443j's follow-up): [r]'s last download: its want's `lastFetchedAt` (the ledger's fetched-at of the newest cell its own
     * walk made whole), else the record's estimate ([io.github.jasondorjeshort.dystopo.app.online.CellLedger.lastDownloadAt]).
     */
    fun lastDownloadAt(r: Record): Long =
        (walks[r.id]?.lastFetchedAt?.takeIf { it > 0 } ?: (wantMemo[r.id]?.progress?.get(io.github.jasondorjeshort.dystopo.areas.WantView.LAST_FETCHED_AT) as? Number)?.toLong()?.takeIf { it > 0 })
            ?: io.github.jasondorjeshort.dystopo.app.online.CellLedger.lastDownloadAt(r.createdAt, r.downloadMs, r.cursor?.savedAt)

    /**
     * T443c: the summary a walk of [wanted] (cells from [source]) starts from, pure: the want's own ([progress]'s `cellVersions`, or
     * without it one version over [wanted]: `fromProgress` given the cells); a name whose cell counts no longer add up to the cells
     * walked (the shape changed) is one version again ([recorded]'s, else [current]'s). Then the cells [present] at the current
     * version now (per name) are counted there: more than the summary has move from the oldest other versions; fewer move back to
     * the oldest other version held (or [recorded]'s). Names not walked are kept as they were.
     */
    fun cellSummaryAtStart(
        progress: Map<String, Any?>, wanted: io.github.jasondorjeshort.dystopo.areas.CellSet, source: String,
        recorded: Map<String, String>, current: Map<String, String>, present: Map<String, Int>,
    ): io.github.jasondorjeshort.dystopo.areas.CellVersionSummary {
        val counts = HashMap<String, Int>()
        wanted.forEach { c -> if (c.key.source == source) counts[c.key.route] = (counts[c.key.route] ?: 0) + 1 }
        val base = io.github.jasondorjeshort.dystopo.areas.CellVersionSummary.fromProgress(progress, wanted)
        val names = LinkedHashMap(base.sources[source].orEmpty())
        for ((name, m) in counts) {
            val cur = current[name] ?: ""
            var held = names[name].orEmpty().takeIf { h -> h.sumOf { it.cells } == m }?.toMutableList()
                ?: mutableListOf(io.github.jasondorjeshort.dystopo.areas.CellVersionSummary.Held(recorded[name] ?: cur, m))
            val p = (present[name] ?: 0).coerceIn(0, m)
            var c = held.firstOrNull { it.version == cur }?.cells ?: 0
            fun add(v: String, n: Int) {
                val i = held.indexOfFirst { it.version == v }
                if (i >= 0) held[i] = held[i].copy(cells = held[i].cells + n) else held.add(io.github.jasondorjeshort.dystopo.areas.CellVersionSummary.Held(v, n))
            }
            while (p > c) { // from the oldest other version
                val i = held.indexOfFirst { it.version != cur && it.cells > 0 }
                if (i < 0) break
                val n = minOf(p - c, held[i].cells)
                held[i] = held[i].copy(cells = held[i].cells - n)
                add(cur, n)
                c += n
            }
            if (p < c) {
                val back = held.firstOrNull { it.version != cur && it.cells > 0 }?.version ?: recorded[name]?.takeIf { it != cur }
                if (back != null) {
                    add(cur, p - c)
                    add(back, c - p)
                }
            }
            held = held.filter { it.cells > 0 }.toMutableList()
            names[name] = held.toList()
        }
        return io.github.jasondorjeshort.dystopo.areas.CellVersionSummary(mapOf(source to names.toMap()))
    }

    /**
     * T443c: [s] with one cell of [name] at [source] moved to [to]: from [from] (the cell's newest version before) when [s] counts a
     * cell there, else from the oldest other version it counts; unchanged when no other version has a cell left. Pure.
     */
    fun cellMovedTo(s: io.github.jasondorjeshort.dystopo.areas.CellVersionSummary, source: String, name: String, from: String?, to: String): io.github.jasondorjeshort.dystopo.areas.CellVersionSummary {
        val held = s.sources[source]?.get(name).orEmpty()
        val f = from?.takeIf { v -> v != to && held.any { it.version == v && it.cells > 0 } } ?: held.firstOrNull { it.version != to && it.cells > 0 }?.version ?: return s
        return s.moved(source, name, f, to)
    }

    /**
     * T443c's fixture (`POST /areas/fixture/older?id=&cells=<n>`, debug builds; for T457 and T458): the first [n] of record [id]'s
     * cells (the walk's order) marked older: each cell's record at the version it must carry taken off the ledger and one appended
     * at [version] (made whole an hour ago), and the want's summary moved to match, so the cells read stale and the row "N of M places
     * current". The tiles stay where they are (an Update then records those cells again and fetches nothing). Answers what it did.
     */
    fun markCellsOlder(id: String, n: Int, version: String = "0"): Map<String, Any?> {
        val r = get(id) ?: throw NoSuchElementException("no area '$id'")
        val l = ledger?.takeIf { it.ready } ?: throw IllegalStateException("the cell ledger is ${ledger?.state ?: "not started"}")
        val p = AreaDownload.cellProgressOf(r) ?: throw IllegalStateException("area ${r.name} has no manifest or no source")
        val statuses = p.statuses().toList()
        val source = statuses.firstOrNull()?.key?.source ?: throw IllegalStateException("area ${r.name} wants no cell")
        val current = p.freshness.versions
        val present = statuses.filter { it.state == io.github.jasondorjeshort.dystopo.areas.CellState.PRESENT }.groupingBy { it.key.route }.eachCount()
        var summary = cellSummaryAtStart(wantMemo[r.id]?.progress.orEmpty(), p.wanted, source, r.versions[source].orEmpty(), current, present)
        val at = System.currentTimeMillis() - 3_600_000L
        val chosen = statuses.take(n)
        for (s in chosen) {
            val v = p.freshness.version(s.key)
            l.records(s.key).filter { it.version == v && !it.removed }.forEach { rec -> l.append(io.github.jasondorjeshort.dystopo.areas.CellRecord(rec.key, rec.version, rec.fetchedAtMs, rec.failures, removed = true)) }
            l.append(io.github.jasondorjeshort.dystopo.areas.CellRecord(s.key, version, at))
            summary = cellMovedTo(summary, source, s.key.route, v, version)
        }
        // the older version first, as a summary lists its versions oldest first
        summary = io.github.jasondorjeshort.dystopo.areas.CellVersionSummary(summary.sources.mapValues { (_, names) -> names.mapValues { (_, h) -> h.sortedBy { if (it.version == version) 0 else 1 } } })
        l.flush()
        setWantOnly(r.id, mapOf(io.github.jasondorjeshort.dystopo.areas.CellVersionSummary.KEY to summary.json()))
        return linkedMapOf("id" to r.id, "cells" to chosen.map { it.key.toString() }, "older" to version, "summary" to summary.json(), "current" to placesCurrent(r)?.json(), "olderThanSource" to older(r))
    }
    // end T443c

    // T443d
    /** T443d: the wants of the store now and each record id to the want it shows (the opening's refresh plans over them); empty in a legacy read. */
    fun wantsForRefresh(): Pair<List<io.github.jasondorjeshort.dystopo.areas.Want>, Map<String, io.github.jasondorjeshort.dystopo.areas.Want>> =
        synchronized(this) { load(); if (legacy) emptyList<io.github.jasondorjeshort.dystopo.areas.Want>() to emptyMap() else book.store.wants to wantsByRecord() } // fresh: the memo follows the pins' rebuild
    // end T443d

    /** Pins or unpins [id]; unpinned tiles rejoin the cache's LRU order (and go first when it is over its cap). */
    fun pin(id: String, on: Boolean): Record {
        val r = get(id) ?: throw NoSuchElementException("no area '$id'")
        check(r.opaque == null) { "area ${r.name}: ${NeedsNewerApp.USER_SENTENCE}" } // T140: kept as it is
        check(r.pack == null) { "area ${r.name} is the pack ${r.pack}: $PACK_NOTE" } // T91: pinning one did nothing either
        val n = update(r.id) { it.copy(pinned = on) }!!
        if (!on) dropUnheld() // T95: its tiles of an older version are reachable no more
        return n
    }

    /**
     * T106 (a T91 follow-up): Dismiss on an area whose download failed, was cut short or was refused: the message goes. An
     * area with nothing on the phone (no tile of its manifest) is removed; any other keeps what it has, `done` when every
     * tile is there, else `partial` (Retry finishes it). Returns the record, or null when it was removed.
     */
    fun dismiss(id: String): Record? {
        val r = get(id) ?: throw NoSuchElementException("no area '$id'")
        check(r.opaque == null) { "area ${r.name}: ${NeedsNewerApp.USER_SENTENCE}" } // T140
        check(r.state != "downloading" || AreaDownload.job?.let { it.id == r.id && it.running } != true) { "area ${r.name} is downloading; DELETE /areas/download first" }
        // T386: a raise's message goes and the area stays at the detail it holds whole, the raise left to Start.
        if (r.raise != null) return update(r.id) { it.copy(state = "done", error = null, cancelled = false, raise = it.raise?.copy(deferred = true)) }
        val share = (coverage(r)["share"] as? Number)?.toDouble()
        return when (val next = dismissedState(r.pack != null, share, r.bytes, r.state)) {
            null -> { remove(r.id); null }
            else -> update(r.id) { it.copy(state = next, error = null) }
        }
    }

    /** T95: the fetcher's [OnlineFetcher.dropUnheld] after the pins changed (an area refreshed, unpinned or removed). */
    fun dropUnheld(): Int = runCatching { OnlineService.get(app).fetcher?.dropUnheld() ?: 0 }.getOrDefault(0)

    /**
     * Removes [id]: a pack-backed area deletes its pack; a corridor's tiles that no other pinned area holds are
     * dropped from the cache. Returns what went; the caller's thread does the work, so this takes as long as the deletes.
     *
     * T221: the row stays, reading "Removing" with its progress ([removals]), until the tiles are gone; they go in chunks
     * with a counter ([TileCache.clearWhere]), and each chunk asks the pins again, so a tile another pinned area holds stays,
     * even one it pinned during the removal. The record leaves the areas file first and the removal is in memory only:
     * **a kill mid-removal** forgets the row, the area is gone from the list at the next launch, and the tiles not deleted
     * yet are no longer pinned, so they are ordinary entries the cache budget evicts, as a kill left them before T221.
     * [chunkDelayMs] waits after each chunk (`DELETE /areas/{id}?chunkDelayMs=` only), so a screenshot can catch the row.
     */
    fun remove(id: String, chunkDelayMs: Long = 0): Map<String, Any?> {
        val r = get(id) ?: throw NoSuchElementException("no area '$id'")
        AreaDownload.cancel(r.id)
        val t0 = System.currentTimeMillis()
        synchronized(this) {
            removals = removals + Removal(r, t0) // before the record leaves [list], so the row never blinks
            records.remove(r.id)
            changed()
        }
        try {
            val m = manifest(r.id) ?: manifestOf(r) // T151: read before the file goes (it was deleted first, so the manifest was always remade)
            manifestFile(r.id).delete()
            AreaDownload.fetchedFile(r.id).delete() // T443b
            raiseManifestFile(r.id).delete() // T386
            AreaDownload.updateManifestFile(r.id).delete() // T407
            AreaDownload.partManifestFile(r.id).delete() // T417
            synchronized(manifestMemo) { manifestMemo.remove(r.id) }
            var tilesDeleted = 0
            var pack: Map<String, Any?>? = null
            if (r.pack != null && PackManager.get(app).find(r.pack) != null) pack = runCatching { PackManager.get(app).delete(r.pack) }.getOrElse { mapOf("error" to it.message) }
            val cache = OnlineService.get(app).cache
            if (m != null) {
                // T151: one pass over the cache's index, each key looked up in the manifest's rows; before, every tile of the
                // manifest was a prefix scan of the whole index (123 s for a cancelled France download of 934 tiles).
                val items = m.items.filterIsInstance<TilesItem>()
                val byPrefix = HashMap<String, TilesItem>()
                for (item in items) for (p in keyPrefixes(item.route, r.source)) byPrefix[p] = item
                tilesDeleted = cache.clearWhere(
                    onChunk = { done, total ->
                        progress(r, done, total)
                        if (chunkDelayMs > 0 && total > 0) Thread.sleep(chunkDelayMs)
                    },
                    matches = removalMatcher(byPrefix, ::isPinned),
                )
            }
            val unheld = dropUnheld() // T95: and its tiles of an older version that no other area holds
            // T434: a record that held z7 tiles (a roads row) leaves B's fingerprint: B is built again without them, or dropped.
            if (r.pack == null && r.area.osmZooms()?.contains(io.github.jasondorjeshort.dystopo.routing.RoadsLayer.ZOOM) == true) {
                runCatching { io.github.jasondorjeshort.dystopo.app.routing.AreaRouting.Roads.changed(app) }
            }
            runCatching { RoadsRows.afterAreaRemoved(r) } // T434: a row its tap brought, not yet on the phone, goes with the last area
            return linkedMapOf("removed" to r.id, "tilesDeleted" to tilesDeleted + unheld, "pack" to pack, "ms" to System.currentTimeMillis() - t0)
        } finally {
            synchronized(this) { removals = removals.filter { it.record !== r } }
        }
    }

    /** T221: the counter of [r]'s removal, from [TileCache.clearWhere]. */
    private fun progress(r: Record, done: Int, total: Int) = synchronized(this) {
        removals = removals.map { if (it.record === r) it.copy(done = done, total = total) else it }
    }

    // T386
    /**
     * T386: an area whose detail is being changed with tiles to free, for its row ([id] the new record's): the tiles freed so
     * far of [total] (null until they are counted: the tile cache's index is walked first when it is not whole). In memory only.
     */
    data class Lowering(val id: String, val to: String, val startedAt: Long, val done: Int = 0, val total: Int? = null)

    /** T386: the lowerings under way (Compose state, replaced on every chunk), for the rows and `GET /areas`. */
    var lowerings by objectStateOf<List<Lowering>>(emptyList())
        private set

    /** T386: the record whose Detail sheet is open on its row (screen state, never saved; null for none). */
    var detailSheet by objectStateOf<String?>(null)

    /** T386: the detail chosen on the open sheet ([io.github.jasondorjeshort.dystopo.areas.AreaDetail.key]; null: none yet), whose confirm shows. */
    var detailChoice by objectStateOf<String?>(null)

    /**
     * T386: a record kept whole for the lookups: a finished one, or one whose raise waits or runs (at its held zooms, [Record.heldArea]).
     * T407: or one whose elevation update runs or waits to go on (its vector tiles current, its older elevation kept until then).
     */
    fun keptWhole(r: Record): Boolean = r.pack == null && r.opaque == null && (r.state == "done" || r.raise != null || AreaDownload.updatingElevation(r.id) || partsHeld(r))

    /**
     * T417: [r] is an area in parts with at least one part held ([Record.Parts.held]): the map and search read it where its parts
     * are held ([heldCells]), whatever its state while the next part downloads.
     */
    fun partsHeld(r: Record): Boolean = r.pack == null && r.opaque == null && (r.parts?.held ?: 0) > 0

    /** T417: the cut of [r]'s parts, made again only when its manifest changes; null for a record in one part. */
    fun partsOf(r: Record): io.github.jasondorjeshort.dystopo.areas.AreaParts? {
        val p = r.parts ?: return null
        val m = manifest(r.id) ?: return null
        synchronized(partsMemo) { partsMemo[r.id]?.takeIf { it.first === m }?.let { return it.second } }
        val cut = io.github.jasondorjeshort.dystopo.areas.AreaParts.of(m).takeIf { it.count == p.count } ?: return null
        synchronized(partsMemo) { partsMemo[r.id] = m to cut }
        return cut
    }

    /** T417: [r]'s parts for the debug routes (`GET /areas/{id}` `partsDetail`): its figures, each part's state and the cut; null in one part. */
    fun partsJson(r: Record): Map<String, Any?>? {
        val p = r.parts ?: return null
        return linkedMapOf<String, Any?>("count" to p.count, "saved" to p.saved, "started" to p.started, "updating" to p.updating, "held" to p.held, "states" to p.states(r.state)) +
            (partsOf(r)?.json()?.minus("count") ?: mapOf("cut" to "no manifest, or its cut gives another count"))
    }

    private val partsMemo = HashMap<String, Pair<AreaManifest, io.github.jasondorjeshort.dystopo.areas.AreaParts>>()

    /**
     * T417: whether a tile z/x/y of [r] is held as far as its parts go, as a test made once (the cut read now): null for a record
     * in one part or held whole, else true for a tile in a saved part.
     */
    fun heldCells(r: Record): ((Int, Int, Int) -> Boolean)? {
        val p = r.parts ?: return null
        if (p.held >= p.count) return null
        if (p.held <= 0) return { _, _, _ -> false }
        val cut = partsOf(r) ?: return null
        return { z, x, y -> cut.held(z, x, y, p.held) }
    }

    /**
     * T403: [r] keeps an online read of peak names (`OnlinePeaks.isPeakRecord`): a row of its own kind, listed in Offline maps
     * (T421: under "Downloaded by the app", Show on map and Remove) and read by the sky views' names (`HorizonData.sourcesOf`), but no map: the holdings, the lookup,
     * the chip's "on this phone", search and the no-map message leave it out.
     */
    fun peakNames(r: Record): Boolean = io.github.jasondorjeshort.dystopo.app.horizon.OnlinePeaks.isPeakRecord(r)

    /** T386: where a raise's manifest of the added tiles lives (beside the area's whole manifest). */
    fun raiseManifestFile(id: String) = File(dir, "$id.raise.json")

    fun saveRaiseManifest(m: AreaManifest) {
        runCatching { raiseManifestFile(m.id).writeText(MiniJson.encode(m.json())) }.onFailure { Log.w(TAG, "saving the raise manifest ${m.id} failed", it) }
    }

    /** The raise manifest of [id], or null; read again only when its file changed (the list's poll asks every 1.5 s). */
    fun raiseManifest(id: String): AreaManifest? {
        val f = raiseManifestFile(id).takeIf { it.isFile } ?: return null
        val stamp = f.lastModified() to f.length()
        synchronized(raiseMemo) { raiseMemo[id]?.takeIf { it.first == stamp }?.let { return it.second } }
        val m = runCatching { AreaManifest.parse(f.readText()) }.getOrNull() ?: return null
        synchronized(raiseMemo) { raiseMemo[id] = stamp to m }
        return m
    }

    private val raiseMemo = HashMap<String, Pair<Pair<Long, Long>, AreaManifest>>()

    /**
     * T386: [old] under the id of [area] (its zooms changed, its shape kept): the name, creation time, pin, off state, versions,
     * contours, source and sizes carried over, [raise] set, no cursor, resume state or message; [manifest] written under the
     * new id and the old id's manifests deleted. No tile is touched (the pins follow the new zooms at once). The row keeps
     * its place and stays open. Refused when a record of that id is on the phone already (the same shape kept at that detail).
     */
    fun rekey(old: Record, area: AreaOfInterest, manifest: AreaManifest, raise: Record.Raise?): Record {
        val id = area.id
        val n: Record
        synchronized(this) {
            load()
            check(records.containsKey(old.id)) { "no area '${old.id}'" }
            check(id == old.id || !records.containsKey(id)) { DETAIL_TAKEN }
            n = old.copy(id = id, area = area.withName(old.name), state = "done", raise = raise, cursor = null, autoResume = null, error = null, cancelled = false, parts = null) // T417: a new detail is cut again at its next tap
            val kept = LinkedHashMap(records)
            records.clear()
            for ((k, v) in kept) if (k == old.id) records[id] = n else records[k] = v
            book.rekeyed(old.id, id) // T444c: the same want, edited (its local id kept; a raise held in `holding`)
            coverMemo.remove(old.id)
            saveManifest(manifest)
            if (old.id in detailOpen) detailOpen = detailOpen - old.id + id
            if (detailSheet == old.id) detailSheet = null
            changed()
        }
        if (id != old.id) {
            manifestFile(old.id).delete()
            raiseManifestFile(old.id).delete()
            AreaDownload.updateManifestFile(old.id).delete() // T407: an elevation update's rows were the old zooms'
            AreaDownload.partManifestFile(old.id).delete() // T417
            synchronized(manifestMemo) { manifestMemo.remove(old.id) }
        }
        return n
    }

    /** T386: the key prefixes of [items]' routes for [r]'s source, to the item ([removalMatcher]'s input). */
    private fun byPrefixOf(items: List<TilesItem>, r: Record): Map<String, TilesItem> {
        val out = HashMap<String, TilesItem>()
        for (item in items) for (p in keyPrefixes(item.route, r.source)) out[p] = item
        return out
    }

    /** T386: what [current] was made from ([changed]): the pinned records' ids, then every cover (theirs, then navigation's). */
    private class PinInputs(val ids: List<String>, val covers: List<Map<Int, TileSet>>, val versions: List<Map<String, Map<String, String>>>, val demTops: List<Int?>, val shallow: List<Boolean> = emptyList())

    @Volatile private var pinInputs = PinInputs(emptyList(), emptyList(), emptyList(), emptyList())

    /**
     * T386: the pins of every pinned area but [id] (and navigation's), so a tile only [id] holds reads unpinned. Takes no lock:
     * the tile cache asks it under its own lock (as it asks [isPinned]).
     */
    private fun pinsWithout(id: String): AreaPins {
        awaitLoaded()
        val p = pinInputs
        val keep = p.covers.indices.filter { i -> i >= p.ids.size || p.ids[i] != id }
        return AreaPins(keep.map { p.covers[it] }, keep.map { p.versions.getOrElse(it) { emptyMap() } }, keep.map { p.demTops.getOrNull(it) }, keep.map { p.shallow.getOrNull(it) == true })
    }

    /** T386: [pinsWithout] of [id], made again only when the pins changed (a new [current]), so a chunk's second ask sees new pins. */
    @Volatile private var othersMemo: Triple<String, AreaPins, AreaPins>? = null

    private fun pinnedByOthers(id: String): AreaPins {
        val now = current
        othersMemo?.takeIf { it.first == id && it.second === now }?.let { return it.third }
        return pinsWithout(id).also { othersMemo = Triple(id, now, it) }
    }

    /**
     * T386: the bytes of [r]'s manifest tiles in the cache (any pin), or null when they cannot be counted now. Waits for the
     * cache's index to be whole (off the main thread): a lower or a raise counts the area again after it.
     */
    fun countBytes(r: Record): Long? = runCatching {
        val m = manifest(r.id) ?: return null
        OnlineService.get(app).cache.bytesWhere(pinned = null, matches = removalMatcher(byPrefixOf(m.items.filterIsInstance<TilesItem>(), r)) { false })
    }.onFailure { Log.w(TAG, "counting ${r.name} failed", it) }.getOrNull()

    /**
     * T413 (the owner's "count the net change"): the bytes of [r]'s elevation tiles in the cache (its manifest's `dem` item, at every
     * version it is kept at), what an elevation update replaces; 0 for a manifest with none, null when they cannot be counted now.
     * Waits for the cache's index (off the main thread).
     */
    fun elevationBytes(r: Record): Long? = runCatching {
        val dem = (manifest(r.id) ?: return null).items.filterIsInstance<TilesItem>().filter { it.route == io.github.jasondorjeshort.dystopo.areas.AreaManifest.ROUTE_DEM }
        if (dem.isEmpty()) return 0L
        OnlineService.get(app).cache.bytesWhere(pinned = null, matches = removalMatcher(byPrefixOf(dem, r)) { false })
    }.onFailure { Log.w(TAG, "counting ${r.name}'s elevation failed", it) }.getOrNull()

    /**
     * T386: what freeing [dropped] of [r] takes, before anything changes: `own` the bytes of those tiles in the cache, `freed` the
     * ones no other area or pin holds (what goes). From the cache when its index is whole (and [count]), else the estimate
     * ([io.github.jasondorjeshort.dystopo.areas.DetailChange.estimateOf]) for both, `counted` false.
     */
    fun droppedBytes(r: Record, dropped: List<TilesItem>, count: Boolean = true): Map<String, Any?> {
        val cache = OnlineService.get(app).cache
        if (dropped.isEmpty()) return linkedMapOf("own" to 0L, "freed" to 0L, "counted" to true)
        if (count && cache.ready) runCatching {
            val byPrefix = byPrefixOf(dropped, r)
            val others = pinsWithout(r.id)
            val own = cache.bytesWhere(pinned = null, matches = removalMatcher(byPrefix) { false })
            val freed = cache.bytesWhere(pinned = null, matches = removalMatcher(byPrefix) { others.isPinned(it) })
            return linkedMapOf("own" to own, "freed" to freed, "counted" to true)
        }.onFailure { Log.w(TAG, "counting the tiles a change frees failed", it) }
        val est = dropped.sumOf { io.github.jasondorjeshort.dystopo.areas.DetailChange.estimateOf(it.route, it.tiles) }
        return linkedMapOf("own" to est, "freed" to est, "counted" to false)
    }

    /**
     * T386: [r] at [change]'s target, its shape kept: what the change frees is counted first (the cache's index waited for when it
     * is not whole: the row reads "Counting the map tiles" meanwhile, and a walk held while the app is off the screen waits, not
     * fails), then the record is re-keyed ([rekey], with [raise] for a raise) and the tiles of the dropped zooms that no other
     * area or pin holds leave the cache in chunks ([TileCache.clearWhere], the pins asked again for each chunk), then the area's
     * bytes are counted again. Nothing is fetched. A kill midway leaves the record re-keyed and the tiles not yet deleted
     * unpinned (the cache budget evicts them, as an area's removal leaves them). [chunkDelayMs] slows the deletes for a frame.
     */
    fun applyDetail(r: Record, change: io.github.jasondorjeshort.dystopo.areas.DetailChange.Change, raise: Record.Raise?, chunkDelayMs: Long = 0): Pair<Record, Map<String, Any?>> {
        val t0 = System.currentTimeMillis()
        val old = manifest(r.id) ?: manifestOf(r) ?: throw IllegalStateException("area ${r.name} has no manifest")
        val dropped = io.github.jasondorjeshort.dystopo.areas.DetailChange.droppedItems(old, change)
        val target = change.target
        val label = io.github.jasondorjeshort.dystopo.app.areas.detailLabel(target)
        val lowering = dropped.isNotEmpty()
        if (lowering) synchronized(this) { lowerings = lowerings + Lowering(target.id, label, t0) }
        try {
            val cache = OnlineService.get(app).cache
            val waitedForIndex = !cache.ready
            val before = if (lowering) try {
                cache.awaitReady("a change of detail") // T379: a held walk is no stall; the row says the tiles are counted
                droppedBytes(r, dropped)
            } catch (e: Exception) {
                throw IllegalStateException("the map tiles could not be counted: ${e.message}")
            } else droppedBytes(r, dropped)
            val bytesBefore = r.bytes
            val n = rekey(r, target, io.github.jasondorjeshort.dystopo.areas.DetailChange.rekeyed(old, change), raise)
            var deleted = 0
            if (lowering) deleted = cache.clearWhere(
                onChunk = { done, total ->
                    synchronized(this) { lowerings = lowerings.map { if (it.id == n.id) it.copy(done = done, total = total) else it } }
                    if (chunkDelayMs > 0 && total > 0) Thread.sleep(chunkDelayMs)
                },
                // Not [isPinned]: the area's own cover still holds the tiles below its new deepest zoom (an overzoomed view,
                // AreaPins), so the dropped zooms' tiles are asked of every other pin, read again whenever the pins change.
                matches = removalMatcher(byPrefixOf(dropped, n)) { k -> pinnedByOthers(n.id).isPinned(k) },
            )
            val m = manifest(n.id)
            val counted = if (lowering || raise != null) countBytes(n) else null
            val after = update(n.id) { it.copy(bytes = counted ?: (it.bytes - ((before["own"] as? Long) ?: 0L)).coerceAtLeast(0L), tiles = m?.tileCount ?: it.tiles, estimateBytes = m?.bytes ?: it.estimateBytes) } ?: n
            val unheld = if (lowering) dropUnheld() else 0
            return after to linkedMapOf(
                "id" to after.id, "fromId" to r.id, "detail" to io.github.jasondorjeshort.dystopo.areas.AreaDetail.of(after.area)?.key, "zooms" to listOf(after.area.minZoom, after.area.maxZoom),
                "demMaxZoom" to after.area.demMaxZoom, "bytesBefore" to bytesBefore, "bytes" to after.bytes, "bytesCounted" to (counted != null),
                "freedBytes" to before["freed"], "ownDroppedBytes" to before["own"], "tilesDeleted" to deleted + unheld, "waitedForIndex" to waitedForIndex,
                "dropped" to dropped.associate { it.route to it.tiles.keys.sorted() }, "ms" to System.currentTimeMillis() - t0,
            )
        } finally {
            if (lowering) synchronized(this) { lowerings = lowerings.filter { it.id != target.id } }
        }
    }
    // end T386

    /** T91: told (on its own thread, so no lock is held) when the pins change, so the cache recounts its pinned bytes. */
    @Volatile private var onPinsChanged: (() -> Unit)? = null
    private var pinCovers: List<Map<Int, TileSet>> = emptyList()

    private fun changed(save: Boolean = true) {
        val all = records.values.toList()
        val pinned = all.filter { it.pinned && it.pack == null && !peakNames(it) } // T403: a peak names row pins apart ([peakPins])
        val peakCovers = all.filter { it.pinned && peakNames(it) }.map { r -> coverMemo.getOrPut(r.id) { AreaPins.cover(r.area) } }
        peakPins = AreaPins(peakCovers)
        peakEach = all.filter { it.pinned && peakNames(it) }.zip(peakCovers) { r, c -> r.id to AreaPins(listOf(c)) } // T421b: per row
        // T140: an opaque record pins its box at the zooms the heap allows ([opaquePinArea]): a newer kind may be far larger.
        val covers = pinned.map { r -> coverMemo.getOrPut(r.id) { if (r.opaque != null) AreaPins.cover(opaquePinArea(r.area, AreaDownload.heapTiles())) else pinCover(r.area) } } + // T443b: whole cells
            transient.values.map { it.first }
        val same = covers + peakCovers == pinCovers // T403: the peak names rows' covers count too (the pinned bytes)
        pinCovers = covers + peakCovers
        // T95: with the versions; T170: and a medium area's elevation cap (DEM tiles past it are not pinned).
        val versions = pinned.map { it.versions } + transient.values.map { it.second }
        // T434: an area at z7 alone (a roads row) holds no elevation: it pins none, so an area removed beside it leaves none behind.
        val demTops = pinned.map { r -> if (r.opaque == null && io.github.jasondorjeshort.dystopo.routing.RoadsLayer.roadsOnly(r.area)) -1 else r.area.demMaxZoom.takeIf { r.opaque == null } }
        val shallow = pinned.map { r -> r.opaque == null && io.github.jasondorjeshort.dystopo.routing.RoadsLayer.roadsOnly(r.area) } // T434: no deeper tile
        pinInputs = PinInputs(pinned.map { it.id }, covers, versions, demTops, shallow) // T386: before [current], which [pinnedByOthers] keys on
        current = AreaPins(covers, versions, demTops, shallow, cellView) // T443c: the per-cell version is the truth for `holds`
        wantMemo = wantsByRecord() // T443c
        // T421: the trip's stretch apart from the records, for its row's size ([tripBytes])
        recordPins = AreaPins(covers.take(pinned.size), versions.take(pinned.size), demTops, shallow)
        transientPins = if (transient.isEmpty()) AreaPins.NONE else AreaPins(transient.values.map { it.first }, transient.values.map { it.second })
        if (!same) onPinsChanged?.let { hook -> Thread(hook, "areas-recount").apply { isDaemon = true }.start() }
        list = all
        if (save && legacy) runCatching {
            // T140 (ADR 0041 §2): the sibling first, so a record moving into it is never in neither file; each written whole.
            val files = AreaFiles(all, unreadable.toList())
            // T592: a sibling no longer needed goes last, so a record moving out of it is in one of the two as well.
            val siblingText = files.siblingText()
            siblingText?.let { ReplaceFile.write(sibling, it) }
            ReplaceFile.write(file, files.mainText())
            if (siblingText == null) sibling.delete()
        }.onFailure { Log.w(TAG, "saving areas failed", it) }
        // T444c: the records written into the want store, then the store and the stubs in their order ([WantFiles.save]).
        if (save && !legacy && loaded) runCatching { if (book.sync(all)) wantFiles.save(book.store) }.onFailure { Log.w(TAG, "saving the wants failed", it) }
    }

    /** [AheadPrefetch]: pins [cover] (fetched at [versions], T95) under [key] until [unpinTransient]. */
    @Synchronized
    fun pinTransient(key: String, cover: Map<Int, TileSet>, versions: Map<String, Map<String, String>> = emptyMap()) {
        load()
        transient[key] = cover to versions
        changed(save = false)
    }

    @Synchronized
    fun unpinTransient(prefix: String = "") {
        if (transient.keys.removeAll { it.startsWith(prefix) }) changed(save = false)
    }

    val transientCount: Int @Synchronized get() = transient.size

    // T421 (ADR 0075, "Every holding listed")
    /** T421: the records' pins alone, and navigation's transient pins alone ([changed]), for [tripBytes]. */
    @Volatile private var recordPins: AreaPins = AreaPins.NONE
    @Volatile private var transientPins: AreaPins = AreaPins.NONE
    @Volatile private var tripMemo: Triple<AreaPins, Long, Long>? = null

    /**
     * T421: the bytes in the online cache that only navigation's transient pins hold ([AheadPrefetch]'s stretch ahead, less what a
     * pinned record or a kept peak read holds too), so "Held for this trip" and the rows above it add up to [budgetBytes]. Null while
     * the cache's index is built (never waits for it); counted again only when the pins or the pinned bytes change. Any thread but
     * the UI one.
     */
    /** T421b: each kept peak read's own pins (its id first), for [peakBytes]. */
    @Volatile private var peakEach: List<Pair<String, AreaPins>> = emptyList()
    @Volatile private var peakMemo: Triple<List<Pair<String, AreaPins>>, Long, Map<String, Long>>? = null

    /**
     * T421b: the bytes each kept peak read's pins hold in the online cache (its tiles under [OnlinePeaks.ROUTE]), by record id: the
     * size of its Offline maps row, so the rows add up to [budgetBytes]. A tile two reads share counts for the first of them only.
     * Its record's `bytes` counted what the read fetched and copied, which drifted from what the cache holds (a viewshed read of
     * 378 kB held 1.47 MB). Null while the cache's index is built (never waits); counted again only when the reads or the pinned
     * bytes change. Any thread but the UI one.
     */
    fun peakBytes(): Map<String, Long>? {
        val each = peakEach
        if (each.isEmpty()) return emptyMap()
        val cache = OnlineService.get(app).cache
        if (!cache.ready) return null
        val pinnedNow = cache.pinnedBytes
        peakMemo?.takeIf { it.first === each && it.second == pinnedNow }?.let { return it.third }
        val route = io.github.jasondorjeshort.dystopo.app.horizon.OnlinePeaks.ROUTE
        val out = LinkedHashMap<String, Long>()
        for ((i, e) in each.withIndex()) {
            val earlier = each.subList(0, i).map { it.second }
            out[e.first] = cache.bytesWhere(pinned = true) { k -> k.split('/').getOrNull(1) == route && e.second.isPinned(k) && earlier.none { it.isPinned(k) } }
        }
        peakMemo = Triple(each, pinnedNow, out)
        return out
    }

    fun tripBytes(): Long? {
        val pins = transientPins
        if (pins === AreaPins.NONE) return 0L
        val cache = OnlineService.get(app).cache
        if (!cache.ready) return null
        val pinnedNow = cache.pinnedBytes
        tripMemo?.takeIf { it.first === pins && it.second == pinnedNow }?.let { return it.third }
        val records = recordPins
        val peaks = peakPins
        val n = cache.bytesWhere(pinned = true) { k ->
            pins.isPinned(k) && !records.isPinned(k) && !(k.split('/').getOrNull(1) == io.github.jasondorjeshort.dystopo.app.horizon.OnlinePeaks.ROUTE && peaks.isPinned(k))
        }
        tripMemo = Triple(pins, pinnedNow, n)
        return n
    }

    /**
     * T421 (ADR 0075: "counted against the offline budget as an area is"): the offline budget in use, the figure every budget test
     * and Settings › Storage read: the tiles the pins hold in the online cache (the areas kept, the sky views' kept reads, the trip's
     * stretch) and the world overview's copy on storage ([io.github.jasondorjeshort.dystopo.app.firstrun.WorldOverview.storedBytes]).
     * Before T421 the budget was the pinned tiles alone. Never waits.
     */
    fun budgetBytes(): Long =
        OnlineService.get(app).cache.pinnedBytes + io.github.jasondorjeshort.dystopo.app.firstrun.WorldOverview.storedBytes(app.filesDir)
    // end T421

    /**
     * The cache keys tile [path] of [route] may sit under: every source of the current fetcher with its content
     * version (T74: `<source>/<route>@<version>/...`), else the recorded [source] unversioned; T95: with [held], also
     * under every older version a pin holds for that source (the keys a lookup tries after a miss).
     */
    fun cacheKeys(route: String, path: String, source: String? = null, held: Boolean = true): List<String> =
        keyPrefixes(route, source, held).map { "$it/$path" }

    /** T151: the key prefixes (`<source>/<route>[@<version>]`) of [cacheKeys], without the tile's path. */
    fun keyPrefixes(route: String, source: String? = null, held: Boolean = true): List<String> {
        val f = OnlineService.get(app).fetcher
        val keys = f?.sourceList?.map { it.prefix(route) }.orEmpty()
        val older = if (!held || f == null) emptyList() else OnlineFetcher.VERSION_OF[route]?.let { name ->
            val p = pins()
            f.sourceList.flatMap { s -> p.versions(s.key, name).filter { it != (s.versions[name] ?: "") }.map { s.prefixAt(route, it) } }
        }.orEmpty()
        return (keys + older).ifEmpty { listOfNotNull(source?.let { "${OnlineFetcher.keyFor(it)}/$route" }) }
    }

    fun cached(route: String, path: String, source: String? = null): Boolean {
        val cache = OnlineService.get(app).cache
        return cacheKeys(route, path, source).any { cache.contains(it) }
    }

    /** T95: whether tile [path] of [route] is cached at the current version of some source (not only at an older one a pin holds). */
    fun cachedCurrent(route: String, path: String, source: String? = null): Boolean {
        val cache = OnlineService.get(app).cache
        return cacheKeys(route, path, source, held = false).any { cache.contains(it) }
    }

    fun manifestFile(id: String) = File(dir, "$id.json")

    fun saveManifest(m: AreaManifest) {
        runCatching {
            val f = manifestFile(m.id)
            f.writeText(MiniJson.encode(m.json()))
            synchronized(manifestMemo) { manifestMemo[m.id] = Triple(f.lastModified(), f.length(), m) }
        }.onFailure { Log.w(TAG, "saving manifest ${m.id} failed", it) }
    }

    /** T151: the manifests read, by id, with the file's time and length they were read at (the sheet asked for each every 1.5 s, parsing it). */
    private val manifestMemo = HashMap<String, Triple<Long, Long, AreaManifest>>()

    fun manifest(id: String): AreaManifest? {
        val f = manifestFile(id).takeIf { it.isFile } ?: return null
        val time = f.lastModified()
        val length = f.length()
        synchronized(manifestMemo) { manifestMemo[id]?.takeIf { it.first == time && it.second == length }?.let { return it.third } }
        val m = runCatching { AreaManifest.parse(f.readText()) }.getOrNull() ?: return null
        synchronized(manifestMemo) { manifestMemo[id] = Triple(time, length, m) }
        return m
    }

    /** A tile manifest computed on the phone for a record whose file is gone. */
    private fun manifestOf(r: Record): AreaManifest? = if (r.pack != null || r.opaque != null) null else AreaDownload.localManifest(r.area, r.source)

    /**
     * What of [r] is on the device now: tiles present (in a pack, or in the cache under the area's source) out of
     * the manifest's tiles; a pack-backed area is complete while its pack is installed. T242: while the online cache's
     * index is built, `share` null, `why` [INDEXING] and `indexing` true, at once (it waited for the walk before).
     * T443b: [withCells] adds `cells`, the area's standing by cell (T443g's summary: cells present, absent, stale, held back, and
     * their tiles) when the cell ledger is ready, else its state (`GET /areas/cells`); the share stays counted in tiles by row.
     */
    fun coverage(r: Record, withCells: Boolean = false): Map<String, Any?> {
        if (withCells) return coverage(r) + ("cells" to cellsCoverage(r)) // T443b
        if (r.pack != null) {
            val p = PackManager.get(app).find(r.pack)
            return linkedMapOf("present" to (p != null), "share" to if (p != null) 1.0 else 0.0, "packBytes" to p?.files?.files?.sumOf { it.length() })
        }
        val t0 = System.nanoTime()
        val m = manifest(r.id) ?: return linkedMapOf("share" to null, "why" to "no manifest")
        val cache = OnlineService.get(app).cache
        // T242: no waiting for the cache's index (minutes over a large cache): the share is unknown until it is whole.
        if (!cache.ready) return linkedMapOf("share" to null, "why" to INDEXING, "indexing" to true)
        val packs = runCatching { app.tiles.packs }.getOrNull()
        val rows = rowsOf(cache)
        var have = 0L
        var total = 0L
        var inPacks = 0L
        var olderOnly = 0L
        var rowCount = 0
        val perRoute = LinkedHashMap<String, Map<String, Long>>()
        val iv = SpanList()
        // T151: row by row. Per manifest row, the x spans the packs overlap, the spans cached at the current version and
        // those cached only at an older version a pin holds; their unions give what the per-tile walk counted (a tile in a
        // pack first, then cached now, then cached at the version it was fetched at), at the cost of rows and spans.
        for (item in m.items.filterIsInstance<TilesItem>()) {
            var h = 0L
            var t = 0L
            val current = keyPrefixes(item.route, r.source, held = false)
            val older = keyPrefixes(item.route, r.source, held = true) - current.toSet()
            val (role, covers) = when (item.route) {
                AreaManifest.ROUTE_DEM -> io.github.jasondorjeshort.dystopo.packs.PackRoleZooms.DEM to packs?.regions?.mapNotNull { it.demCoverage }.orEmpty()
                AreaManifest.ROUTE_OSM -> io.github.jasondorjeshort.dystopo.packs.PackRoleZooms.VECTOR to packs?.regions?.mapNotNull { it.osmCoverage }.orEmpty()
                else -> io.github.jasondorjeshort.dystopo.packs.PackRoleZooms.DEM to emptyList()
            }
            for ((z, set) in item.tiles) set.forEachRow { y, x0, x1 ->
                rowCount++
                t += x1 - x0 + 1
                iv.clear()
                for (c in covers) packSpan(c, role, z, y, x0, x1)?.let { iv.add(it.first, it.last) }
                val p = iv.unionLength()
                for (prefix in current) rows.spans(prefix, item.ext, z, y, x0, x1, iv)
                val pc = iv.unionLength()
                for (prefix in older) rows.spans(prefix, item.ext, z, y, x0, x1, iv)
                val all = iv.unionLength()
                h += all
                inPacks += p
                olderOnly += all - pc // T95: kept at the version it was fetched at
            }
            perRoute[item.route] = mapOf("have" to h, "tiles" to t)
            have += h
            total += t
        }
        return linkedMapOf(
            "share" to if (total == 0L) null else Math.round(have * 1000.0 / total) / 1000.0, "have" to have, "tiles" to total, "inPacks" to inPacks,
            "atOlderVersion" to olderOnly, "routes" to perRoute, "rows" to rowCount, "ms" to Math.round((System.nanoTime() - t0) / 1e5) / 10.0,
        )
    }

    /** T443b: [coverage]'s `cells`: the summary by cell, or the ledger's state while it is not ready. */
    private fun cellsCoverage(r: Record): Map<String, Any?> {
        val ledger = OnlineService.get(app).cells
        if (!ledger.ready) return linkedMapOf("ledger" to ledger.state)
        val t0 = System.nanoTime()
        val p = runCatching { AreaDownload.cellProgressOf(r) }.getOrNull() ?: return linkedMapOf("ledger" to ledger.state, "why" to "no manifest or no source")
        return linkedMapOf<String, Any?>("ledger" to ledger.state) + p.summary().json() + ("ms" to Math.round((System.nanoTime() - t0) / 1e5) / 10.0)
    }

    fun json(withCoverage: Boolean = true): Map<String, Any?> {
        val all = all()
        val service = OnlineService.get(app)
        val cache = service.cache
        val current = runCatching { service.fetcher?.sourceList?.map { it.key } }.getOrNull().orEmpty()
        return linkedMapOf(
            "areas" to all.map { r ->
                r.json() + mapOf("olderThanSource" to older(r), "fromOtherSource" to fromOtherSource(r)) + shapeJson(r) +
                    mapOf("detailOpen" to (r.id in detailOpen), "detailLines" to areaDetailLines(r.area)) + // T221: behind a tap on the row
                    if (withCoverage) mapOf("coverage" to coverage(r)) else emptyMap()
            } + removals.map { removalJson(it) }, // T221: until its tiles are gone
            "pinned" to all.count { it.pinned }, "transientPins" to transientCount,
            // T140 (ADR 0041 §2): the records in each file, and the entries kept as they were (no id or bounds).
            "files" to mapOf("areas" to all.count { it.readableByV1 }, "areas2" to all.count { !it.readableByV1 } + unreadable.size), "unreadable" to unreadable.size,
            // T106 (ADR 0030's deferred item); T242: null while the cache's index is built (`cache.state`)
            "pinnedBySource" to if (cache.ready) pinnedBySource(cache.byPrefix(1, pinned = true), current) else null,
            "cache" to cache.json(), "download" to AreaDownload.json(), "prefetch" to AheadPrefetch.json(),
            "cacheRows" to cacheRows?.second?.let { mapOf("tiles" to it.size, "spans" to it.spanCount) }, // T151: the cache's keys as rows (coverage)
            "outline" to AreaOutlines.json(all), // T106: the corridor polygons; T136: of every kept corridor, drawn or not
            "lowerings" to lowerings.map { linkedMapOf("id" to it.id, "to" to it.to, "done" to it.done, "total" to it.total) }, // T386
        )
    }
}

/**
 * T106 (ADR 0030's deferred item): the pinned tiles per source cache key ([TileCache.byPrefix] of the pinned entries:
 * key to tiles and bytes), with whether the phone reads that source now ([current]): after a server switch the old
 * source's pinned tiles stay on the phone, counted against the offline areas' budget, until their area is updated
 * (then they go) or unpinned. Biggest first. Pure, tested.
 */
internal fun pinnedBySource(byKey: Map<String, Pair<Int, Long>>, current: Collection<String>): List<Map<String, Any?>> =
    byKey.entries.sortedByDescending { it.value.second }.map { (key, v) ->
        linkedMapOf("source" to key, "tiles" to v.first, "bytes" to v.second, "inUse" to (key in current))
    }

/**
 * T106: the state an area takes when its failure is dismissed, from whether it is a pack, the share of its manifest's
 * tiles the map finds now ([share], null when unknown), the bytes it recorded and its [state]: `done` for a pack or a
 * whole corridor, `partial` for some tiles; null (remove it) when nothing of it was ever downloaded. An area whose tiles
 * the map does not find although it has bytes (fetched from another source, its Update refused) keeps them and its state.
 * Pure, tested.
 */
internal fun dismissedState(isPack: Boolean, share: Double?, bytes: Long, state: String): String? = when {
    isPack -> "done"
    share != null && share >= 1.0 -> "done"
    share != null && share > 0.0 -> "partial"
    bytes <= 0 -> null
    state == "done" || state == "partial" -> state
    else -> "partial"
}

/**
 * T106: the names an area fetched from a source the phone no longer reads is older in: the ones it recorded for that
 * source ([recorded]), else `dem` and `osm` (an area from before T95 recorded none). Pure, tested.
 */
internal fun otherSourceNames(recorded: Map<String, String>?): List<String> =
    recorded?.keys?.sorted()?.takeIf { it.isNotEmpty() } ?: listOf("dem", "osm")

/**
 * T140: the box an opaque record is pinned by ([area], its record-level bounds and zooms), its deepest zoom lowered
 * until the pin's cover (zooms 0 to the deepest, a tile of margin) fits half of [maxTiles]: the cover is filled in
 * memory at start-up, and a record of a kind this build does not know may span a country. Pure, tested.
 */
internal fun opaquePinArea(area: AreaOfInterest, maxTiles: Long): AreaOfInterest {
    var z = area.maxZoom
    while (z > area.minZoom && io.github.jasondorjeshort.dystopo.areas.AreaLimit.upperBound(area, 0..z, null, 1) > maxTiles / 2) z--
    return if (z == area.maxZoom) area else area.copy(maxZoom = z)
}

/**
 * T140 (ADR 0041 §2): the per-area extras of `GET /areas`: `needsNewerApp` (and `needsNewerAppReason`, the raw
 * sentence) for an opaque record; for a polygon its rings, vertices and area; for a disc (a one-point corridor) its radius.
 */
internal fun shapeJson(r: Areas.Record): Map<String, Any?> {
    val m = linkedMapOf<String, Any?>("needsNewerApp" to r.needsNewerApp)
    r.opaque?.let { m["needsNewerAppReason"] = it.reason; return m }
    when (val s = r.area.shape) {
        is AreaShape.Polygon -> {
            m["rings"] = s.rings.size
            m["vertices"] = s.rings.sumOf { it.size }
            m["areaKm2"] = Math.round(PolygonRings.areaM2(s.rings) / 1e4) / 100.0
        }
        is AreaShape.Corridor -> if (s.points.size == 1) m["radiusM"] = s.bufferM
        else -> Unit
    }
    return m
}

/**
 * T140 (ADR 0041 §2): the two record files. `areas.json` keeps what a version-1 reader (v0.1.10 and earlier) parses
 * whole, written as that reader writes it, so its own save loses nothing; `areas2.json` (the sibling) holds the rest:
 * polygon records, records this build keeps opaque, and entries without even an id or bounds ([unreadable]). The
 * sibling is retired (folded back) one release after the first polygon build is the oldest alpha supported. Pure, tested.
 */
internal class AreaFiles(val records: List<Areas.Record>, val unreadable: List<Map<String, Any?>> = emptyList()) {
    fun mainText(): String = MiniJson.encode(mapOf("version" to 1, "areas" to records.filter { it.readableByV1 }.map { it.json() }))

    /**
     * The sibling file's text, or null when every record is in `areas.json` (then the sibling is deleted). T157: its
     * `version` is the newest its readable records need (2, or 3 with a medium-detail record), so a file of polygons is
     * written as v0.1.13 wrote it; no reader checks it (each record carries its own).
     */
    fun siblingText(): String? {
        val sibling = records.filterNot { it.readableByV1 }
        val rest = sibling.map { it.json() } + unreadable
        val version = maxOf(2, sibling.filter { it.opaque == null }.maxOfOrNull { it.area.manifestVersion } ?: 2)
        return if (rest.isEmpty()) null else MiniJson.encode(mapOf("version" to version, "areas" to rest))
    }

    companion object {
        /** Both files' records ([main] first; an id in both is taken from [sibling]); [log] hears what could not be read. */
        @Suppress("UNCHECKED_CAST")
        fun decode(main: String?, sibling: String?, log: (String, Throwable) -> Unit = { _, _ -> }): AreaFiles {
            val records = LinkedHashMap<String, Areas.Record>()
            val unreadable = ArrayList<Map<String, Any?>>()
            for ((name, text) in listOf("areas.json" to main, "areas2.json" to sibling)) {
                if (text == null) continue
                val doc = runCatching { MiniJson.parseObject(text) }.onFailure { log("$name unreadable", it) }.getOrNull() ?: continue
                for (m in (doc["areas"] as? List<*>).orEmpty()) {
                    val map = m as? Map<String, Any?> ?: continue
                    runCatching { Areas.Record.parse(map) }.onSuccess { records[it.id] = it }.onFailure { log("an area in $name kept as it is", it); unreadable += map }
                }
            }
            return AreaFiles(records.values.toList(), unreadable)
        }
    }
}

/**
 * T342: the maps the records in [dir] (the app's `areas/`) turn off: those a readable record names with `off`; T444c: the pack
 * wants with `off` in `wants.json` once it exists (an unreadable store falls back to the old files). Read from the files, so [io.github.jasondorjeshort.dystopo.app.PackSet.open] has it at start before the records are loaded, and each
 * reload sees the last save ([Areas] writes on every change). Pure on files, tested.
 */
internal fun offPacksIn(dir: File): Set<String> {
    fun text(name: String) = runCatching { File(dir, name).takeIf { it.isFile }?.readText() }.getOrNull()
    // T444c (spec §3): the want store once it exists (its pack wants with `off`); the old files before the first import.
    text(WantStore.FILE)?.let { t -> runCatching { return WantBook.offPacksOf(WantStore.decode(t)) } }
    val main = text("areas.json")
    val sibling = text("areas2.json")
    if (main == null && sibling == null) return emptySet()
    return AreaFiles.decode(main, sibling).records.filter { it.off && it.opaque == null }.mapNotNull { it.pack }.toSet()
}

/**
 * T221: which cache keys removing an area deletes: a tile of its manifest ([byPrefix]: the key prefixes `<source>/<route>`
 * it may sit under, to the manifest's item) that no pinned area holds ([pinned]; the area itself has left the pins by
 * then). Pure, tested.
 */
internal fun removalMatcher(byPrefix: Map<String, TilesItem>, pinned: (String) -> Boolean): (String) -> Boolean = { k ->
    val t = parseTileKey(k)
    val item = t?.let { byPrefix[it.prefix] }
    item != null && t.ext == item.ext && item.tiles[t.z]?.contains(t.x, t.y) == true && !pinned(k)
}

/** T221: a removal in `GET /areas` and `GET /areas/{id}`: the record with `state` "removing" and the counter, as the row reads it. */
internal fun removalJson(x: Areas.Removal, now: Long = System.currentTimeMillis()): Map<String, Any?> = x.record.json() + mapOf(
    "state" to "removing", "removing" to linkedMapOf("done" to x.done, "total" to x.total, "line" to removingLine(x.done, x.total), "ms" to now - x.startedAt),
)

/** T151: a tile cache key `<prefix>/<z>/<x>/<y>.<ext>` taken apart; null for any other key (a halo variant, a non-tile). */
internal class TileKey(val prefix: String, val z: Int, val x: Int, val y: Int, val ext: String)

/** T151: [TileKey] of [k], or null. Pure, tested. */
internal fun parseTileKey(k: String): TileKey? {
    val s3 = k.lastIndexOf('/')
    if (s3 <= 0) return null
    val s2 = k.lastIndexOf('/', s3 - 1)
    if (s2 <= 0) return null
    val s1 = k.lastIndexOf('/', s2 - 1)
    if (s1 <= 0) return null
    val dot = k.indexOf('.', s3 + 1)
    if (dot < 0 || k.indexOf('.', dot + 1) >= 0) return null
    val y = digits(k, s3 + 1, dot) ?: return null
    val x = digits(k, s2 + 1, s3) ?: return null
    val z = digits(k, s1 + 1, s2) ?: return null
    return TileKey(k.substring(0, s1), z, x, y, k.substring(dot + 1))
}

private fun digits(s: String, from: Int, to: Int): Int? {
    if (to <= from || to - from > 9) return null
    var n = 0
    for (i in from until to) {
        val c = s[i]
        if (c !in '0'..'9') return null
        n = n * 10 + (c - '0')
    }
    return n
}

/**
 * T151: a list of x spans (inclusive), filled per row and measured as a union. Reused across rows (no allocation per
 * row once it has grown). Not thread-safe.
 */
internal class SpanList {
    private var a = LongArray(16)
    private var n = 0

    fun clear() { n = 0 }

    fun add(lo: Int, hi: Int) {
        if (hi < lo) return
        if (n == a.size) a = a.copyOf(n * 2)
        a[n++] = (lo.toLong() shl 32) or (hi.toLong() and 0xffffffffL) // x is never negative, so the order is by lo, then hi
    }

    /** The tiles in the union of the spans held. */
    fun unionLength(): Long {
        if (n == 0) return 0
        java.util.Arrays.sort(a, 0, n)
        var total = 0L
        var lo = (a[0] ushr 32).toInt()
        var hi = a[0].toInt()
        for (i in 1 until n) {
            val l = (a[i] ushr 32).toInt()
            val h = a[i].toInt()
            if (l > hi + 1) { total += hi - lo + 1L; lo = l; hi = h } else if (h > hi) hi = h
        }
        return total + (hi - lo + 1L)
    }
}

/**
 * T151: the online tile cache's keys as rows: per key prefix and extension, per zoom and tile row, the sorted, disjoint
 * spans of x cached. Kept by the cache's [io.github.jasondorjeshort.dystopo.app.online.TileCache.onIndex] hook (every key
 * added or removed), so [Areas.coverage] asks it per manifest row and span instead of per tile. It costs the rows of what
 * is cached: a downloaded area's tiles are a few spans per row; a browsed cache's scattered tiles a span each.
 * Thread-safe.
 */
internal class CachedRows {
    /** One tile row's spans as pairs in [a] (`a[2i]` first x, `a[2i + 1]` last), sorted, disjoint and not adjacent. */
    private class Row {
        var a = IntArray(4)
        var n = 0
        fun lo(i: Int) = a[2 * i]
        fun hi(i: Int) = a[2 * i + 1]

        /** The first span whose end is at least [x]; [n] when none. */
        fun firstEndingAtOrAfter(x: Int): Int {
            var l = 0
            var h = n
            while (l < h) {
                val m = (l + h) ushr 1
                if (hi(m) < x) l = m + 1 else h = m
            }
            return l
        }

        /** Adds [x], which is not held (the caller checks), merging with a span ending at x - 1 or starting at x + 1. */
        fun add(x: Int) {
            val i = firstEndingAtOrAfter(x - 1)
            val joinsLeft = i < n && hi(i) == x - 1
            val joinsRight = if (joinsLeft) i + 1 < n && lo(i + 1) == x + 1 else i < n && lo(i) == x + 1
            when {
                joinsLeft && joinsRight -> { a[2 * i + 1] = hi(i + 1); a.copyInto(a, 2 * (i + 1), 2 * (i + 2), 2 * n); n-- }
                joinsLeft -> a[2 * i + 1] = x
                joinsRight -> a[2 * i] = x
                else -> {
                    if (2 * (n + 1) > a.size) a = a.copyOf(a.size * 2)
                    a.copyInto(a, 2 * (i + 1), 2 * i, 2 * n)
                    a[2 * i] = x
                    a[2 * i + 1] = x
                    n++
                }
            }
        }

        fun remove(x: Int) {
            val i = firstEndingAtOrAfter(x)
            if (i >= n || lo(i) > x) return // not held
            val l = lo(i)
            val h = hi(i)
            when {
                l == h -> { a.copyInto(a, 2 * i, 2 * (i + 1), 2 * n); n-- }
                x == l -> a[2 * i] = x + 1
                x == h -> a[2 * i + 1] = x - 1
                else -> { // split in two
                    if (2 * (n + 1) > a.size) a = a.copyOf(a.size * 2)
                    a.copyInto(a, 2 * (i + 1), 2 * i, 2 * n)
                    a[2 * i + 1] = x - 1
                    a[2 * (i + 1)] = x + 1
                    n++
                }
            }
        }
    }

    private val byKey = HashMap<String, HashMap<Long, Row>>() // "<prefix>|<ext>" -> (z << 32 | y) -> row
    private var tiles = 0L

    private fun group(prefix: String, ext: String) = "$prefix|$ext"

    @Synchronized
    fun add(key: String) {
        val t = parseTileKey(key) ?: return
        val row = byKey.getOrPut(group(t.prefix, t.ext)) { HashMap() }.getOrPut((t.z.toLong() shl 32) or t.y.toLong()) { Row() }
        if (contains(row, t.x)) return
        row.add(t.x)
        tiles++
    }

    @Synchronized
    fun remove(key: String) {
        val t = parseTileKey(key) ?: return
        val rows = byKey[group(t.prefix, t.ext)] ?: return
        val k = (t.z.toLong() shl 32) or t.y.toLong()
        val row = rows[k] ?: return
        if (!contains(row, t.x)) return
        row.remove(t.x)
        tiles--
        if (row.n == 0) rows.remove(k)
        if (rows.isEmpty()) byKey.remove(group(t.prefix, t.ext))
    }

    private fun contains(row: Row, x: Int): Boolean {
        val i = row.firstEndingAtOrAfter(x)
        return i < row.n && row.lo(i) <= x
    }

    @Synchronized
    fun contains(key: String): Boolean {
        val t = parseTileKey(key) ?: return false
        return byKey[group(t.prefix, t.ext)]?.get((t.z.toLong() shl 32) or t.y.toLong())?.let { contains(it, t.x) } == true
    }

    /** Adds to [out] the spans of [prefix] ([ext]) cached on row [y] of zoom [z], clipped to [x0]..[x1]. */
    @Synchronized
    fun spans(prefix: String, ext: String, z: Int, y: Int, x0: Int, x1: Int, out: SpanList) {
        val row = byKey[group(prefix, ext)]?.get((z.toLong() shl 32) or y.toLong()) ?: return
        var i = row.firstEndingAtOrAfter(x0)
        while (i < row.n && row.lo(i) <= x1) {
            out.add(maxOf(row.lo(i), x0), minOf(row.hi(i), x1))
            i++
        }
    }

    /**
     * T443b: the tiles of the [side] by [side] block whose top left tile is [x0], [y0] at zoom [z] held under [prefix] ([ext]), as a
     * cell's mask: bit `(y - y0) * side + (x - x0)`, row by row.
     */
    @Synchronized
    fun mask(prefix: String, ext: String, z: Int, x0: Int, y0: Int, side: Int): Long {
        val rows = byKey[group(prefix, ext)] ?: return 0L
        var m = 0L
        val x1 = x0 + side - 1
        for (r in 0 until side) {
            val row = rows[(z.toLong() shl 32) or (y0 + r).toLong()] ?: continue
            var i = row.firstEndingAtOrAfter(x0)
            while (i < row.n && row.lo(i) <= x1) {
                val lo = maxOf(row.lo(i), x0) - x0
                val hi = minOf(row.hi(i), x1) - x0
                m = m or ((((1L shl (hi - lo)) shl 1) - 1) shl (r * side + lo))
                i++
            }
        }
        return m
    }

    /** Tiles and spans held (`GET /areas` reports them with the cache). */
    @get:Synchronized val size: Long get() = tiles
    @get:Synchronized val spanCount: Int get() = byKey.values.sumOf { rows -> rows.values.sumOf { it.n } }
}

/**
 * T151: the x span of tile row [y] at zoom [z], within [x0]..[x1], whose tiles pack coverage [c] overlaps for [role]
 * (what `PackSet.demFor` and `osmFor` answer per tile: a tile is in a pack when one overlaps it); null when none. The
 * overlap in x is one interval (the tile's longitudes grow with x), found from the bounds and checked with
 * [io.github.jasondorjeshort.dystopo.packs.PackPrecedence.overlaps] at its ends, so it agrees with the per-tile test
 * exactly. Pure, tested.
 */
internal fun packSpan(c: io.github.jasondorjeshort.dystopo.packs.PackCoverage, role: io.github.jasondorjeshort.dystopo.packs.PackRoleZooms, z: Int, y: Int, x0: Int, x1: Int): IntRange? {
    fun ov(x: Int) = io.github.jasondorjeshort.dystopo.packs.PackPrecedence.overlaps(c, z, x, y, role)
    val a = kotlin.math.floor(io.github.jasondorjeshort.dystopo.geo.WebMercator.lonToX(c.bounds.minLon, z)).toInt()
    val b = kotlin.math.floor(io.github.jasondorjeshort.dystopo.geo.WebMercator.lonToX(c.bounds.maxLon, z)).toInt()
    var lo = maxOf(x0, a - 1)
    var hi = minOf(x1, b + 1)
    if (lo > hi) return null
    var n = 0
    while (lo <= hi && !ov(lo) && n++ < 3) lo++
    n = 0
    while (hi >= lo && !ov(hi) && n++ < 3) hi--
    return if (lo <= hi && ov(lo) && ov(hi)) lo..hi else null
}

/**
 * T443b (T466's follow-up): [cover] with every z10-and-deeper tile set rounded out to whole 8 by 8 blocks of tiles (a vector cell; it holds
 * the DEM's 4 by 4 cells too), the shallower zooms as they are (a tile there is its own cell). Pure, tested.
 */
internal fun wholeCellCover(cover: Map<Int, TileSet>): Map<Int, TileSet> = cover.mapValues { (z, t) ->
    if (z < io.github.jasondorjeshort.dystopo.areas.Cells.MIN_CELL_ZOOM) t else TileSet(z).also { out ->
        val s = io.github.jasondorjeshort.dystopo.areas.Cells.VECTOR_SHIFT
        t.forEachRow { y, x0, x1 ->
            val by = (y shr s) shl s
            for (yy in by until by + (1 shl s)) out.addRow(yy, (x0 shr s) shl s, (((x1 shr s) + 1) shl s) - 1)
        }
    }
}
