package io.github.jasondorjeshort.dystopo.app.search

import android.os.Process
import android.os.SystemClock
import android.util.Log
import io.github.jasondorjeshort.dystopo.app.DystopoApp
import io.github.jasondorjeshort.dystopo.app.Foreground
import io.github.jasondorjeshort.dystopo.app.areas.Areas
import io.github.jasondorjeshort.dystopo.app.packs.FileAreas
import io.github.jasondorjeshort.dystopo.app.online.HeapGuard
import io.github.jasondorjeshort.dystopo.app.online.OnlineService
import io.github.jasondorjeshort.dystopo.app.online.OnlineTiles
import io.github.jasondorjeshort.dystopo.app.online.OnlineView
import io.github.jasondorjeshort.dystopo.app.routing.RoutePieces
import io.github.jasondorjeshort.dystopo.app.storage.ReplaceFile
import io.github.jasondorjeshort.dystopo.areas.TileSet
import io.github.jasondorjeshort.dystopo.packs.Holdings
import io.github.jasondorjeshort.dystopo.packs.PackBounds
import io.github.jasondorjeshort.dystopo.packs.PackPrecedence
import io.github.jasondorjeshort.dystopo.search.ByteFeed
import io.github.jasondorjeshort.dystopo.search.MultiPackSearch
import io.github.jasondorjeshort.dystopo.search.PackHit
import io.github.jasondorjeshort.dystopo.search.PlaceKind
import io.github.jasondorjeshort.dystopo.search.SearchIndex
import io.github.jasondorjeshort.dystopo.search.SearchIndexBuilder
import io.github.jasondorjeshort.dystopo.search.SearchShard
import io.github.jasondorjeshort.dystopo.search.SearchShards
import io.github.jasondorjeshort.dystopo.search.ShardKey
import io.github.jasondorjeshort.dystopo.search.ShardSummary
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Place search over everything the phone holds (T39, T41, T377, T439, T580): the offline maps, the areas kept as tiles and, last, the
 * map viewed earlier; never the network ([members]).
 *
 * **The shards** (T580, ADR 0089 items 5 and 11). What the maps and areas hold is one set of tiles, each place's ground from the one
 * copy that is the pick there ([PickedPlaces]), cut into shards of at most [shardBudget] of tiles ([SearchShards]): a z8 tile, a
 * dense one split to z9 or z10. Each has an index file ([ShardStore]) and a summary of a few KB kept in memory, which says whether
 * it can answer a query. A query reads only those that can, the nearest first, into a cache of at most [cache]`.limit`; one that the
 * heap has no room for is read through from its file and not kept ([PlaceFinder]). After [QUERY_MS] no more is read and the list
 * says so ([Found][MultiPackSearch.Found]).
 *
 * **When it is built.** Nothing is loaded or built until a use asks (T149; ADR 0071): [ensure] is called by a query and by the search
 * box while it is open or holds text; [peek] and [json] only read the state. [ShardRun] then looks at what the phone holds and builds
 * the shards whose tiles changed, nearest first, one at a time in the app's build turn, waiting while the app is off the screen. A
 * change is looked for again at once after a map was switched, installed or deleted or an area came or went, else a minute or more
 * after the last look. Each build asks the heap guard first ([estimateBytes]); with no room a shard that has no index is read at
 * fewer zooms (larger places only), else its old one goes on answering, and the build is tried again later, as is a fuller one.
 *
 * **From before the shards**: a map's `<name>-search.idx` and an area's `files/areas/<id>-search.idx` answer from the first query on
 * ([Old]), each until every shard over its holder's ground is there, whole and saved, and has its places or its holder's tiles are
 * others by now ([ShardRules.retires]); then it is deleted.
 *
 * **The map viewed earlier** (T439, ADR 0077): the tile cache's vector tiles that no area holds, one index of its own ([Viewed],
 * `files/search/viewed-earlier-search.idx`), rebuilt when its tiles change; its places come after every other. A hit there does not
 * count in [searchCoverage].
 *
 * T170, T509: the UI thread reads no file here: [ensure] and [peek] look at what is in memory, and the box asks through [ask].
 */
object PlaceSearch {
    /** T377: an area kept as tiles: its record and its shape for [searchCoverage]. */
    class AreaRef(val record: Areas.Record, old: AreaRef? = null) {
        val id: String get() = record.id
        private val shape: Lazy<TileSet> = old?.takeIf { it.record.area == record.area }?.shape ?: lazy { io.github.jasondorjeshort.dystopo.areas.TileCover.of(record.area, COVER_ZOOM) }

        /** The area's cells at [COVER_ZOOM], made on first use (any thread). */
        val cover: TileSet get() = shape.value

        /** Whether [lat], [lon] lies in the area's cells at [COVER_ZOOM]. */
        fun covers(lat: Double, lon: Double): Boolean {
            val b = record.area.bounds
            if (lon < b.minLon || lon > b.maxLon || lat < b.minLat || lat > b.maxLat) return false
            val n = 1 shl COVER_ZOOM
            val x = ((lon + 180) / 360 * n).toInt().coerceIn(0, n - 1)
            val r = Math.toRadians(lat)
            val y = ((1 - Math.log(Math.tan(r) + 1 / Math.cos(r)) / Math.PI) / 2 * n).toInt().coerceIn(0, n - 1)
            return cover.contains(x, y)
        }
    }

    /**
     * How search stands for one offline map, area kept as tiles ([area]) or the map viewed earlier ([viewed]) at a moment: [pack] is
     * its name, as a hit names it. A map or area is what the shards over its ground are; a shard may count for several.
     */
    class State(
        val pack: String, val key: String, val area: AreaRef?, val viewed: Boolean,
        /** `idle` (not asked for yet), `queued`, `loading`, `waiting` (for the heap guard), `building`, `ready`, `refused`, `error`. */
        val status: String,
        val done: Int = 0, val total: Int = 0,
        /** Its ground's places; null while no index is there. */
        val entries: Int? = null,
        /** T405: some of it is indexed at fewer zooms for want of memory: larger places only. */
        val fewerZooms: Boolean = false,
        val error: String? = null,
        /** An index for its ground answers queries already, an old one too. */
        val answers: Boolean = entries != null,
        private val more: () -> Map<String, Any?> = { emptyMap() },
    ) {
        /** T439: where a hit named [pack] comes from, as `GET /search` says: `map`, `area` or `cache`. */
        val source: String get() = if (viewed) "cache" else if (area != null) "area" else "map"
        val busy: Boolean get() = status in BUSY

        fun json(): Map<String, Any?> = linkedMapOf(
            "pack" to pack, "kind" to if (viewed) "cache" else if (area != null) "area" else "map", "status" to status,
            "progress" to if (busy && total > 0) linkedMapOf("tiles" to done, "of" to total, "percent" to done * 100L / total) else null,
            "entries" to entries, "answers" to answers, "error" to error,
        ) + more()
    }

    private val BUSY = setOf("queued", "loading", "waiting", "building")

    // ---- the shards ----

    private val store: ShardStore by lazy { ShardStore(File(filesRoot(DystopoApp.instance), ShardStore.DIR), lost = { k -> current -= k; soon = true }) }

    /** What the last look counted, kept over a restart. */
    private val sizes: LookSizes by lazy { LookSizes(File(store.dir, LookSizes.NAME)) }

    /** The indexes in memory: at most 64 MB, an eighth of a smaller heap. */
    val cache = IndexCache(minOf(64L shl 20, Runtime.getRuntime().maxMemory() / 8))

    /** The stored bytes of tiles a shard splits at: a build takes about one and a half times as much of the heap. */
    val shardBudget: Long = minOf(SearchShards.DEFAULT_BUDGET, Runtime.getRuntime().maxMemory() / 8)

    /** The last look at what the phone holds: [planned] the tiles each area was to have, by its holding's id and zoom. */
    private class Seen(val look: PickedPlaces.Look, val planned: Map<String, Map<Int, Int>>, val at: Long)

    /** What the shards are up to date with: the open maps, the areas, and the count of changes to what the phone holds. */
    private class Under(val tiles: Any, val areas: List<String>, val generation: Long)

    private class Building(val shard: SearchShard, val done: Int, val total: Int)

    @Volatile private var seen: Seen? = null
    @Volatile private var under: Under? = null
    @Volatile private var phase: String? = null
    @Volatile private var building: Building? = null
    @Volatile private var runError: String? = null
    @Volatile private var endedAt = 0L
    @Volatile private var runMs = 0L
    @Volatile private var soon = false
    @Volatile private var rebuildNext = false
    @Volatile private var near: Pair<Double, Double>? = null
    private val queued = AtomicBoolean()
    private val current: MutableSet<ShardKey> = ConcurrentHashMap.newKeySet()
    private val refused: MutableMap<ShardKey, HeapGuard.Admission> = ConcurrentHashMap<ShardKey, HeapGuard.Admission>()
    private val failed: MutableMap<ShardKey, String> = ConcurrentHashMap<ShardKey, String>()
    private val builds = AtomicLong()
    private val compared = AtomicLong()
    private val runs = AtomicLong()
    private val forgotten = AtomicLong()
    private val recent = ArrayDeque<Map<String, Any?>>()

    private val worker: ExecutorService = Executors.newSingleThreadExecutor { r ->
        Thread({ Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND); r.run() }, "dystopo-search").apply { isDaemon = true }
    }

    /** The states as [ensure] or [peek] last gave them. */
    @Volatile var states: List<State> = emptyList()
        private set

    /** T572b: whether a run goes on now, asked of the run itself; [busy] is as the last question found it. */
    val running: Boolean get() = phase != null

    /** Whether something is loaded or built now. */
    val busy: Boolean get() = states.any { it.busy }

    /** T620: without an area nobody has counted yet: it comes in once it has a block whole, as before. */
    private fun areaKeys(): List<String> = areaRecords { AreaTiles.counted(uncounted = false) }.map(AreaTiles::searchKey)

    /**
     * Has the shards and the map viewed earlier's index brought up to date in the background when that is due; cheap when it is not,
     * and it reads no file. Returns the states (empty when the phone holds no map tile to search). [rebuild] builds everything anew.
     */
    @Synchronized
    fun ensure(app: DystopoApp = DystopoApp.instance, rebuild: Boolean = false): List<State> {
        if (rebuild) rebuildNext = true
        val now = SystemClock.elapsedRealtime()
        if ((rebuild || due(app, now)) && queued.compareAndSet(false, true)) worker.execute { queued.set(false); run(app) }
        if (Holdings.From.CACHE in members() && (rebuild || viewed.due(now)) && viewed.queued.compareAndSet(false, true)) {
            if (viewed.status == "idle") viewed.status = "queued"
            worker.execute { viewed.queued.set(false); checkViewed(app, rebuild) }
        }
        return peek(app)
    }

    private fun due(app: DystopoApp, now: Long): Boolean {
        val u = under
        val there = store.shards
        return ShardRules.due(
            asked = soon, other = u != null && (u.tiles !== app.tiles || u.areas != areaKeys()), running = phase != null, known = u != null, since = now - endedAt, tookMs = runMs,
            missing = runError != null || refused.keys.any { it !in there },
            lacking = refused.isNotEmpty() || failed.isNotEmpty() || seen?.look?.plan?.keys?.any { there[it]?.fewerZooms == true } == true,
            changed = u?.generation != app.tiles.picks.generation,
        )
    }

    /** What the phone holds now, as search reads it. */
    private fun picked(app: DystopoApp): PickedPlaces {
        val t = app.tiles
        val kept = areaRecords(AreaTiles::areas).associate { "area:${it.id}" to it.heldArea.maxZoom } // less than its own while a raise of its detail is not finished
        val held = OnlineService.get(app).heldReader
        return PickedPlaces(t.held, { AreaTiles.whole.without(t.picks.block(it)) }, t.picks.holdings.filter { it.kind != Holdings.Kind.AREA || it.id in kept }, { h -> h.vector!!.maxZoom.let { minOf(it, kept[h.id] ?: it) } }, sizes) { h ->
            if (h.ofMap) t.packs.sizeOf(h.copy, h.z, h.x, h.y) else held.size(h.copy, h.z, h.x, h.y, AreaTiles.EXT)
        }
    }

    /** One run of [ShardRun], then what is left over goes. On the worker. */
    private fun run(app: DystopoApp) {
        val rebuild = rebuildNext
        rebuildNext = false
        soon = false
        val t0 = SystemClock.elapsedRealtime()
        phase = "loading"
        runs.incrementAndGet()
        try {
            olds = findOlds(app)
            val asked = areaRecords(AreaTiles::areas).associate { r ->
                val tiles = AreaTiles.vectorItem(r)?.tiles.orEmpty()
                "area:${r.id}" to if (tiles.isEmpty()) emptyMap() else SearchIndexBuilder.zoomsFor(tiles.keys.min(), tiles.keys.max()).mapNotNull { z -> tiles[z]?.let { z to it } }.toMap()
            }
            val planned = asked.mapValues { (_, m) -> m.mapValues { it.value.size } }
            val look = ShardRun(store, {
                under = Under(app.tiles, areaKeys(), app.tiles.picks.generation) // before anything is asked: a change meanwhile is seen
                picked(app)
            }, { app.tiles }, { p, step -> p.look(store.shards.keys, shardBudget, asked, step) }, Work(planned)).all(rebuild)
            retire(app, look)
            sweep(app, look)
            runError = null
        } catch (e: Exception) {
            runError = "${e.javaClass.simpleName}: ${e.message}"
            Log.w(TAG, "the search shards could not be brought up to date", e)
        } finally {
            building = null
            phase = null
            endedAt = SystemClock.elapsedRealtime()
            runMs = endedAt - t0
        }
    }

    private class Work(private val planned: Map<String, Map<Int, Int>>) : ShardRun.Work {
        private var admission: HeapGuard.Admission? = null
        private var full = false // the last build was refused: the next one does not wait for room again
        private var watch: HeapGuard.Watch? = null

        override fun checkpoint() { Foreground.block() } // ADR 0071: off the screen the work waits

        override fun looked(look: PickedPlaces.Look) {
            val there = store.all()
            current.clear()
            current += look.plan.shards.filter { there[it.key]?.stamp == look.stamps[it.key] }.map { it.key }
            refused.clear()
            failed.clear()
            seen = Seen(look, planned, SystemClock.elapsedRealtime())
        }

        override fun order(s: SearchShard): Double = distance(boxOf(s.key))

        override fun turn(block: () -> Unit) = HeapGuard.buildTurn {
            val w = HeapGuard.watch("search").also { watch = it }
            try { block() } finally {
                w.close()
                phase = "loading"
                building = null
            }
        }

        override fun admit(s: SearchShard, bytes: Map<Int, Long>): List<Int>? {
            phase = "waiting"
            fun at(z: List<Int>) = z.sumOf { bytes[it] ?: 0L }
            var a = HeapGuard.admitBuild("search ${s.key}", estimateBytes(at(s.zooms)), testLimit = guardMaxBytes, waitMs = if (full) 0 else HeapGuard.BUILD_WAIT_MS)
            full = a.refused
            var zooms = s.zooms
            // T405: a shard too large for the heap reads fewer zooms rather than nothing, but not in place of a fuller index it has.
            if (a.refused && store.shards[s.key]?.fewerZooms != false) for (z in fewerZoomsThatFit(s.zooms, ::at, a.limitBytes)) {
                val b = HeapGuard.admitBuild("search ${s.key} (fewer zooms)", estimateBytes(at(z)), testLimit = guardMaxBytes, waitMs = 0)
                if (b.admitted) { a = b; zooms = z; break }
            }
            admission = a
            if (a.refused) return null
            phase = "building"
            return zooms
        }

        override fun refused(s: SearchShard) { admission?.let { refused[s.key] = it } }

        override fun building(s: SearchShard, done: Int, total: Int) { building = Building(s, done, total) }

        override fun built(s: SearchShard, index: SearchIndex, why: String, ms: Long) {
            cache.put(nameOf(s.key, index.source.fingerprint), index)
            builds.incrementAndGet()
            synchronized(recent) {
                recent += linkedMapOf(
                    "shard" to s.key.toString(), "why" to why, "ms" to ms, "tiles" to s.tiles, "tilesBytes" to s.bytes, "zooms" to index.source.zooms, "entries" to index.entries.size,
                    "heapStartBytes" to watch?.startBytes, "peakHeapBytes" to maxOf(watch?.peakBytes ?: 0L, HeapGuard.Heap.now().usedBytes), "indexHeapBytes" to index.heapBytes, "guard" to admission?.json(),
                )
                while (recent.size > 20) recent.removeFirst()
            }
            Log.i(TAG, "built the search shard ${s.key} ($why): ${index.entries.size} places of ${s.tiles} tiles in $ms ms, zooms ${index.source.zooms}")
        }

        override fun current(s: SearchShard, read: Boolean) { current += s.key; if (read) compared.incrementAndGet() }

        override fun failed(s: SearchShard, e: Exception) {
            failed[s.key] = "${e.javaClass.simpleName}: ${e.message}"
            Log.w(TAG, "the search shard ${s.key} failed", e)
        }
    }

    private fun nameOf(k: ShardKey, content: String) = "$k $content"

    /** The square [k] is over; the whole world for the overview. */
    private fun boxOf(k: ShardKey): PackBounds = PackPrecedence.tileBounds(k.z, k.x, k.y)

    /** How far [b] is from where the last query was asked, for ordering; 0 inside it. */
    private fun distance(b: PackBounds?): Double {
        val (lat, lon) = near ?: return 0.0
        if (b == null) return 0.0
        val dy = maxOf(b.minLat - lat, lat - b.maxLat, 0.0)
        val dx = maxOf(b.minLon - lon, lon - b.maxLon, 0.0).let { minOf(it, maxOf(0.0, 360 - (b.maxLon - b.minLon) - it)) } * Math.cos(Math.toRadians(lat))
        return dx * dx + dy * dy
    }

    private fun meets(a: PackBounds, b: PackBounds) = a.minLon < b.maxLon && b.minLon < a.maxLon && a.minLat < b.maxLat && b.minLat < a.maxLat

    /** Deletes the shards nothing on the phone lies over any more, in use or not, by boxes; none on any doubt ([RoutePieces.boxes]). */
    private fun sweep(app: DystopoApp, look: PickedPlaces.Look) {
        runCatching { ShardRules.orphans(store.all().keys, look.plan.keys) { RoutePieces.boxes(app) }.forEach(store::remove) }.onFailure { Log.w(TAG, "sweeping the search shards failed", it) }
        sweepOrphans(app)
    }

    /** Debug ([SearchFixtures.oldIndex]): every shard goes and nothing is known, as at a start with none. */
    fun restart() {
        worker.submit {
            store.all().keys.forEach(store::remove)
            sizes.forget()
            cache.clear()
            current.clear(); refused.clear(); failed.clear()
            seen = null; under = null; olds = null
            synchronized(recent) { recent.clear() }
        }.get()
    }

    /** Debug ([SearchFixtures.damage]). */
    fun damage(shard: String): Boolean {
        val k = store.all().keys.firstOrNull { it.toString() == shard } ?: throw NoSuchElementException("no shard '$shard'")
        val f = File(store.dir, k.fileName)
        java.io.RandomAccessFile(f, "rw").use { it.seek(f.length() / 2); val b = it.read(); it.seek(f.length() / 2); it.write(b xor 0x55) }
        cache.clear()
        return true
    }

    /** Debug (`POST /search/fixture/full`): no index can be saved, as with a full storage. */
    var noSpace: Boolean
        get() = store.noSpace
        set(on) { store.noSpace = on }

    /** The shards' files, for the storage row. */
    fun bytes(): Long = store.bytes()

    // ---- the indexes from before the shards ----

    /** An index file of one map or area ([id], its holding's) from before T580. */
    private class Old(val id: String, val name: String, val file: File, val box: PackBounds?) {
        /** Known once it was read. */
        @Volatile var summary: ShardSummary? = null
        val bytes = file.length()
    }

    /** By holding; null before they were looked for. */
    @Volatile private var olds: Map<String, Old>? = null

    private fun findOlds(app: DystopoApp): Map<String, Old> {
        val was = olds.orEmpty()
        val maps = app.tiles.packs.regions.mapNotNull { r -> r.osm?.file?.let { f -> Old("map:${r.name}", r.name, File(f.absoluteFile.parentFile, SearchIndex.fileNameFor(f.name)), r.osmCoverage?.bounds) } }
        val areas = areaRecords().map { r -> Old("area:${r.id}", r.name, areaFile(app, r.id), r.area.bounds) }
        return (maps + areas).filter { it.file.isFile }.associate { o -> o.id to (was[o.id]?.takeIf { it.file == o.file && it.bytes == o.bytes } ?: o) }
    }

    private fun areaFile(app: DystopoApp, id: String) = File(File(filesRoot(app), Areas.DIR), SearchIndex.fileNameForArea(id))

    /** Deletes the old index of each holder whose ground has all its shards now. */
    private fun retire(app: DystopoApp, look: PickedPlaces.Look) {
        val gone = olds.orEmpty().values.filter { o -> ShardRules.retires(o.id, o.file, look, current, store) { was -> runCatching { changed(app, o, was) }.getOrDefault(false) } }
        for (o in gone) if (o.file.delete()) {
            cache.drop(o.file.path)
            olds = olds.orEmpty() - o.id
            Log.i(TAG, "deleted ${o.file.name}: ${look.holders[o.id].orEmpty().size} shards have its places")
        }
    }

    /** Whether [o]'s map or area has other tiles than those that [was] names, its file's fingerprint; false when that cannot be told. */
    private fun changed(app: DystopoApp, o: Old, was: String): Boolean {
        areaRecords().firstOrNull { "area:${it.id}" == o.id }?.let { r -> return AreaTiles.source(r)?.let { !AreaTiles.sameTiles(was, it.source.fingerprint) } ?: false }
        return app.tiles.packs.regions.firstOrNull { "map:${it.name}" == o.id }?.osm?.let { SearchIndexBuilder.fingerprint(it.header) != was } ?: false
    }

    /** Deletes each `<area id>-search.idx` (and a `.tmp` left by a kill) beside the areas' manifests whose area is gone. On the worker. */
    private fun sweepOrphans(app: DystopoApp) {
        try {
            val dir = File(app.filesDir, Areas.DIR)
            val keep = Areas.all().map { it.id }.toSet()
            for (f in dir.listFiles().orEmpty()) {
                val id = AREA_INDEX.matchEntire(f.name)?.groupValues?.get(1) ?: continue
                if (id !in keep && f.delete()) {
                    orphansSwept++
                    Log.i(TAG, "deleted ${f.name}: its area is gone")
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "sweeping the areas' index files failed", e)
        }
    }

    private val AREA_INDEX = Regex("^(a[0-9a-f]{16})" + Regex.escape(SearchIndex.SUFFIX) + "(\\.tmp)?$")

    /** T377: index files deleted because their area was gone (`GET /search/status` `orphansSwept`). */
    @Volatile var orphansSwept = 0
        private set

    /** A deleted pack's old index is let go (the pack manager deletes its file); its shards go with the next look. */
    fun forget(pack: String) {
        olds?.get("map:$pack")?.let { cache.drop(it.file.path); olds = olds.orEmpty() - it.id }
        forgotten.incrementAndGet()
        soon = true
    }

    // ---- the map viewed earlier ----

    /** T439: the index of the map viewed earlier. Its fields are the worker's. */
    private class Viewed(val file: File) {
        @Volatile var status = "idle"
        @Volatile var summary: ShardSummary? = null
        @Volatile var found: CacheTiles.Found? = null
        @Volatile var admission: HeapGuard.Admission? = null
        @Volatile var done = 0
        @Volatile var total = 0
        @Volatile var buildMs: Long? = null
        @Volatile var peakHeapBytes: Long? = null
        @Volatile var error: String? = null
        @Volatile var why: String? = null
        @Volatile var checkedAt = 0L
        @Volatile var checks = 0
        /** The index is of other tiles than the cache holds now, and answers until a build is allowed. */
        @Volatile var stale = false
        val queued = AtomicBoolean()

        fun due(now: Long): Boolean = when (status) {
            "idle" -> true
            "ready" -> now - checkedAt >= if (stale) REFUSED_RECHECK_MS else RECHECK_MS
            "refused" -> now - checkedAt >= if (summary == null) REFUSED_RETRY_MS else REFUSED_RECHECK_MS
            else -> false // a failed build is tried again by POST /search/build
        }
    }

    private val viewed: Viewed by lazy { Viewed(viewedIndexFile(filesRoot(DystopoApp.instance))) }

    /** Reads the file kept from before, if any; it answers whatever the cache holds now, until a new one is built. */
    private fun readViewed(v: Viewed): SearchIndex? = try {
        v.file.takeIf { it.isFile }?.let { f -> SearchIndex.decode(f.readBytes()).also { v.summary = ShardSummary.of(it, f.length(), "") } }
    } catch (e: IllegalArgumentException) {
        v.file.delete()
        null
    }

    /** The cache's tiles counted ([CacheTiles.scan], less the areas' own), and the index built when they are not those it is of. */
    private fun checkViewed(app: DystopoApp, rebuild: Boolean) {
        val v = viewed
        try {
            if (v.summary == null) {
                v.status = "loading"
                readViewed(v)?.let { cache.put(viewedName(v), it) }
            }
            val found = CacheTiles.scan(app, areaRecords(AreaTiles::areas))
            v.found = found
            v.checks++
            v.checkedAt = SystemClock.elapsedRealtime()
            val scan = found.scan
            if (scan == null) { // no vector tile there
                cache.drop(viewedName(v))
                v.summary = null
                v.file.delete()
                v.stale = false
                v.status = "ready"
                return
            }
            v.stale = v.summary?.let { it.key != scan.source.fingerprint } ?: false
            if (v.summary != null && !v.stale && !rebuild) { v.status = "ready"; return }
            v.why = if (rebuild) "requested" else if (v.stale) "its tiles changed" else "missing"
            buildViewed(v, scan)
        } catch (e: Exception) {
            v.error = "${e.javaClass.simpleName}: ${e.message}"
            v.status = "error"
            Log.w(TAG, "search index for the map viewed earlier failed", e)
        }
    }

    private fun viewedName(v: Viewed) = nameOf(ShardKey.OVERVIEW, "viewed ${v.summary?.key}")

    private fun buildViewed(v: Viewed, scan: AreaTiles.Scan): Unit = HeapGuard.buildTurn {
        if (v.summary == null) v.status = "waiting"
        var a = HeapGuard.admitBuild("search ${CacheTiles.NAME}", estimateBytes(scan.bytesAt()), testLimit = guardMaxBytes)
        var source = scan.source
        if (a.refused) for (z in fewerZoomsThatFit(scan.zooms, scan::bytesAt, a.limitBytes)) {
            val b = HeapGuard.admitBuild("search ${CacheTiles.NAME} (fewer zooms)", estimateBytes(scan.bytesAt(z)), testLimit = guardMaxBytes, waitMs = 0)
            if (b.admitted) { a = b; source = scan.source.scanningOnly(z); break }
        }
        v.admission = a
        if (a.refused) { v.status = "refused"; return@buildTurn }
        v.status = "building"
        val w = HeapGuard.watch("search")
        try {
            val t0 = SystemClock.elapsedRealtime()
            val idx = SearchIndexBuilder(source, v.file.name) { d, n -> v.done = d; v.total = n }.build(System.currentTimeMillis())
            val bytes = idx.encode()
            cache.drop(viewedName(v))
            v.summary = ShardSummary.of(idx, bytes.size.toLong(), "")
            cache.put(viewedName(v), idx)
            runCatching {
                v.file.parentFile?.mkdirs()
                val tmp = File(v.file.path + ReplaceFile.TMP_SUFFIX)
                tmp.writeBytes(bytes)
                ReplaceFile.replace(tmp, v.file)
            }.onFailure { Log.w(TAG, "the index ${v.file.name} could not be saved", it) } // T593: this process searches it all the same
            v.buildMs = SystemClock.elapsedRealtime() - t0
            v.stale = false
            v.error = null
            v.status = "ready"
            Log.i(TAG, "built ${v.file.name}: ${idx.entries.size} entries, ${bytes.size} bytes in ${v.buildMs} ms, zooms ${idx.source.zooms}")
        } finally {
            w.close()
            v.peakHeapBytes = w.peakBytes
        }
    }

    // ---- a query ----

    private val finder = PlaceFinder(cache, { if (noRoom) 0L else HeapGuard.Heap.now().spareBytes }, SystemClock::elapsedRealtime, QUERY_MS)

    /** Debug (`POST /search/fixture/no-room`): the heap has room for no index, so each query reads the files through. */
    @Volatile var noRoom = false
        set(on) { field = on; if (on) cache.clear() }

    /** What the answers were made of: another one than before says that the same text may find something else now. No file is read. */
    fun answersState(app: DystopoApp = DystopoApp.instance): Any = listOf(builds.get(), forgotten.get(), viewed.summary?.key, System.identityHashCode(app.tiles), areaKeys())

    /** How long a query reads indexes that are not in memory, one read through for it too; then it lists what it has. */
    const val QUERY_MS = 1_500L

    /**
     * The places [query] names, from every index there is now, the shards that wait for a build and the old files too; null while none
     * is there yet and one is coming. Never on the UI's thread ([ask]). [stop]: no more is read.
     */
    fun find(query: String, lat: Double?, lon: Double?, limit: Int = 20, kinds: Set<PlaceKind>? = null, stop: () -> Boolean = { false }): MultiPackSearch.Found? {
        val app = DystopoApp.instance
        if (lat != null && lon != null) near = lat to lon
        val all = ensure(app)
        val holdings = app.tiles.picks.holdings.filter { it.vector != null }
        val look = seen?.look
        var none = false
        val found = finder.find(query, lat, lon, limit, kinds, stop) {
            val shards = store.all().filterKeys { answers(it, look, holdings) }.map { (k, sum) ->
                distance(boxOf(k)) to PlaceFinder.Held(SHARD + k, nameOf(k, sum.key), { sum }, sum.weight + 2 * sum.fileBytes, { store.read(k) }) { store.scan(k, it) }
            }
            val old = (olds ?: findOlds(app).also { olds = it }).values.map { o ->
                distance(o.box) to PlaceFinder.Held(o.name, o.file.path, { o.summary }, o.summary?.let { it.weight + 2 * o.bytes } ?: (OLD_WEIGHT * o.bytes), {
                    runCatching { SearchIndex.decode(o.file.readBytes()) }.getOrNull()?.also { o.summary = ShardSummary.of(it, o.bytes, "") }
                }) { scanFile(o.file, it) }
            }
            ((shards + old).sortedBy { it.first }.map { it.second } to listOfNotNull(viewedHeld())).also { (a, b) -> none = a.isEmpty() && b.isEmpty() }
        }
        if (none && all.any { it.status != "ready" }) return null
        val areas = areaRecords().map(::refOf)
        val records = runCatching { Areas.all() }.getOrDefault(emptyList())
        val hits = found.hits.map { h -> PackHit(shownName(if (h.pack.startsWith(SHARD)) nameAt(h, areas, holdings, look) else h.pack, records), h.hit) }
        return MultiPackSearch.Found(hits, found.cutShort)
    }

    /** The map viewed earlier's index, the file of the last start before it was looked at; null when there is none. */
    private fun viewedHeld(): PlaceFinder.Held? {
        val v = viewed.takeIf { Holdings.From.CACHE in members() } ?: return null
        val sum = v.summary
        val bytes = sum?.fileBytes ?: v.file.length()
        if (sum == null && (v.status == "ready" || bytes == 0L)) return null
        return PlaceFinder.Held(CacheTiles.NAME, if (sum == null) v.file.path else viewedName(v), { sum }, sum?.let { it.weight + 2 * bytes } ?: (OLD_WEIGHT * bytes), { readViewed(v) }) { scanFile(v.file, it) }
    }

    private fun scanFile(f: File, ask: (open: () -> ByteFeed) -> SearchIndex?): SearchIndex? =
        try { PlaceFinder.lend(f, ask) } catch (e: IllegalArgumentException) { null.also { Log.w(TAG, "${f.name} does not read", e) } }

    /** [find]'s hits. */
    fun search(query: String, lat: Double?, lon: Double?, limit: Int = 20, kinds: Set<PlaceKind>? = null): List<PackHit>? = find(query, lat, lon, limit, kinds)?.hits

    /** What names a shard while a query runs: no map's or area's name begins so. */
    private const val SHARD = "\u0000"

    /** Reading a whole index takes at most so many times its file of the heap, the file's bytes twice among them (measured: `AreaIndexMemoryTest`). */
    const val OLD_WEIGHT = 12L

    /** Whether shard [k] has places of a map or area in use: those planned over its ground, or before the first look those whose box touches it. */
    private fun answers(k: ShardKey, look: PickedPlaces.Look?, holdings: List<Holdings.Holding>): Boolean =
        if (look != null) look.plan.keys.any { it.meets(k) } else k.overview || boxOf(k).let { b -> holdings.any { h -> h.vector?.bounds?.let { meets(it, b) } ?: true } }

    /** T587b: the name the user knows the map [name] by: a file's area is mounted under a name no map can have ([FileAreas.isMount]), its record on the list has its own. Pure. */
    fun shownName(name: String, records: List<Areas.Record>): String =
        if (!FileAreas.isMount(name)) name else records.filter { it.pack == name && it.opaque == null }.maxByOrNull { it.createdAt }?.name ?: name

    /** What the map or area is called that a shard's hit is shown to be from: the smallest area there, else a map there, else one the shard is over. */
    private fun nameAt(h: PackHit, areas: List<AreaRef>, holdings: List<Holdings.Holding>, look: PickedPlaces.Look?): String {
        val e = h.hit.entry
        areas.firstOrNull { it.covers(e.lat, e.lon) }?.let { return it.record.name }
        val maps = holdings.filter { it.kind == Holdings.Kind.MAP }
        maps.firstOrNull { m -> m.vector?.bounds?.let { MapCoverage.inside(listOf(it), e.lat, e.lon) } == true }?.let { return it.name }
        val key = h.pack.removePrefix(SHARD)
        return look?.holders?.entries?.firstOrNull { (_, keys) -> keys.any { it.toString() == key } }?.let { look.names[it.key] } ?: holdings.firstOrNull()?.name.orEmpty()
    }

    private val asker: ExecutorService = Executors.newSingleThreadExecutor { r -> Thread(r, "dystopo-search-query").apply { isDaemon = true } }
    private val asked = AtomicLong()

    /**
     * [find] off the UI's thread, for the box: only the newest question is answered; [then] is called on the query's thread, with null
     * when there is no index yet or the app went off the screen meanwhile.
     */
    fun ask(query: String, lat: Double?, lon: Double?, limit: Int, then: (MultiPackSearch.Found?) -> Unit) {
        val mine = asked.incrementAndGet()
        asker.execute {
            if (asked.get() != mine) return@execute
            val found = runCatching { find(query, lat, lon, limit) { asked.get() != mine || !Foreground.started } }
                .getOrElse { Log.w(TAG, "the search failed", it); MultiPackSearch.Found(emptyList(), false) }
            if (asked.get() == mine) then(found.takeIf { Foreground.started })
        }
    }

    /** Waits until what was asked by now is answered, at most [ms] (the debug routes read the box after it). */
    fun settle(ms: Long) { runCatching { asker.submit {}.get(ms, java.util.concurrent.TimeUnit.MILLISECONDS) } }

    // T559 (issue #39): the heap guard's trim drops every index; the next query reads those it needs again.
    init { HeapGuard.register("searchIndexes") { cache.clear() } }

    // ---- the states ----

    /** T439 (ADR 0077 decision 3): the members search reads, from the source resolver ([Holdings.Purpose.SEARCH]): the network is never one. */
    fun members(): List<Holdings.From> = Holdings.resolve(Holdings.Purpose.SEARCH, null).members

    /** The states without starting anything, from memory alone. */
    fun peek(app: DystopoApp = DystopoApp.instance): List<State> {
        val records = runCatching { Areas.all() }.getOrDefault(emptyList())
        val maps = app.tiles.packs.regions.filter { it.osm != null }.map { r -> stateOf("map:${r.name}", shownName(r.name, records), null, r.osmCoverage?.bounds) }
        val last = if (Holdings.From.CACHE in members()) listOf(viewedState()) else emptyList()
        return (maps + areaRecords().map { stateOf(refOf(it)) } + last).also { states = it }
    }

    private fun stateOf(a: AreaRef): State = stateOf("area:${a.id}", a.record.name, a, a.record.area.bounds)

    private fun stateOf(id: String, name: String, area: AreaRef?, box: PackBounds?): State {
        val seen = seen
        val look = seen?.look
        val there = store.shards
        val old = olds?.get(id)
        val keys = look?.holders?.get(id).orEmpty()
        val known = look != null && id in look.names
        val left = keys.filter { it !in current && it !in refused && it !in failed }
        val phase = phase
        val work = phase ?: if (queued.get()) "queued" else null
        val status = when {
            !known -> work ?: if (runError != null) "error" else "idle"
            left.isNotEmpty() -> work ?: if (runError != null) "error" else "queued"
            keys.any { it in refused } -> "refused"
            keys.any { it in failed } -> "error"
            else -> "ready"
        }
        val has = if (known) keys.mapNotNull { there[it] } else there.filterKeys { k -> !k.overview && box != null && meets(boxOf(k), box) }.values
        val b = building
        val plan = look?.plan
        return State(
            name, id, area, false, status,
            done = keys.sumOf { k -> if (b?.shard?.key == k) (b.done.toLong() * b.shard.tiles / maxOf(1, b.total)).toInt() else if (k in current) plan?.get(k)?.tiles ?: 0 else 0 },
            total = keys.sumOf { plan?.get(it)?.tiles ?: 0 },
            entries = if (has.isNotEmpty() || known && keys.isEmpty()) has.sumOf { it.entries } else old?.summary?.entries,
            fewerZooms = area != null && has.any { it.fewerZooms },
            error = keys.firstNotNullOfOrNull { failed[it] } ?: runError.takeIf { status == "error" },
            answers = has.isNotEmpty() || old != null || known && keys.isEmpty(),
        ) {
            val m = linkedMapOf<String, Any?>(
                "shards" to keys.size, "shardsCurrent" to keys.count { it in current }, "shardsRefused" to keys.count { it in refused }, "bytes" to has.sumOf { it.fileBytes },
                "oldIndexBytes" to old?.bytes, "tilesBytes" to keys.sumOf { plan?.get(it)?.bytes ?: 0L }, "indexedZooms" to has.flatMap { it.zooms }.distinct().sorted(), "stale" to left.isNotEmpty(),
            )
            if (area != null) {
                // T377: the area's own tiles at the zooms read: planned by its shape, present, missing (a download skips one an open map has).
                val planned = seen?.planned?.get(id).orEmpty()
                val present = look?.present?.get(id).orEmpty()
                val deepest = planned.keys.maxOrNull()
                m["areaId"] = area.id
                m["versions"] = AreaTiles.versionsKey(area.record)
                m["zooms"] = planned.keys.sorted()
                m["deepestZoom"] = deepest
                m["lessDetail"] = deepest?.let { it < SearchShards.DEEPEST } // no z14: fewer places
                m["tilesPlanned"] = planned.values.sum()
                m["tilesPresent"] = present.values.sum()
                m["tilesMissing"] = if (known) planned.values.sum() - present.values.sum() else null
                m["plannedByZoom"] = planned.mapKeys { it.key.toString() }
                m["missingByZoom"] = if (known) planned.entries.associate { (z, n) -> z.toString() to n - (present[z] ?: 0) } else null
                m["fewerZooms"] = has.any { it.fewerZooms }
            }
            m
        }
    }

    private fun viewedState(): State {
        val v = viewed
        val sum = v.summary
        return State(CacheTiles.NAME, CACHE_KEY, null, true, v.status, v.done, v.total, sum?.entries ?: 0.takeIf { v.status == "ready" }, error = v.error) {
            val f = v.found
            val sc = f?.scan
            linkedMapOf(
                "file" to v.file.path, "bytes" to sum?.fileBytes, "buildMs" to v.buildMs, "rebuildReason" to v.why, "guard" to v.admission?.json(), "peakHeapBytes" to v.peakHeapBytes,
                "prefixes" to f?.prefixes, "keysWalked" to f?.keysWalked, "skippedForAreas" to f?.skippedForAreas, "zooms" to sc?.zooms,
                "tilesPresent" to (sc?.source?.tileCount ?: f?.let { 0 }), "presentByZoom" to sc?.planned?.mapKeys { it.key.toString() }, "tilesBytes" to sc?.bytesAt(), "scanMs" to sc?.ms,
                "fingerprint" to sc?.source?.fingerprint, "indexFingerprint" to sum?.key, "indexedZooms" to sum?.zooms, "stale" to v.stale,
                "checks" to v.checks, "checkedAgoMs" to if (v.checkedAt > 0) SystemClock.elapsedRealtime() - v.checkedAt else null,
            )
        }
    }

    /**
     * Overall state: `none` (nothing to search), `ready` (all), `partial` (some ready, others coming), the first busy
     * state, T149 `idle` (none asked for yet), `refused` (the heap guard refused every build left), or `error`.
     */
    fun status(states: List<State> = this.states): String = when {
        states.isEmpty() -> "none"
        states.all { it.status == "ready" } -> "ready"
        states.any { it.status == "ready" } -> "partial"
        states.any { it.busy } -> states.first { it.busy }.status
        states.any { it.status == "idle" } -> "idle"
        states.any { it.status == "refused" } -> "refused"
        else -> "error"
    }

    /** `GET /search/status` `index` and `GET /packs` `search`: reads only ([peek]), starts nothing. */
    fun json(app: DystopoApp = DystopoApp.instance): Map<String, Any?> {
        val s = peek(app)
        val look = seen?.look
        val there = store.shards
        return linkedMapOf(
            "status" to status(s), "ready" to s.count { it.answers }, "packs" to s.filter { it.area == null && !it.viewed }.map { it.json() },
            "areas" to s.filter { it.area != null }.map { it.json() }, "orphansSwept" to orphansSwept, // T377
            "members" to members().map { it.word }, "cache" to s.firstOrNull { it.viewed }?.json(), // T439: the resolver's members; the map viewed earlier
            "shards" to linkedMapOf(
                "planned" to look?.plan?.shards?.size, "files" to there.size, "bytes" to there.values.sumOf { it.fileBytes }, "entries" to there.values.sumOf { it.entries },
                "current" to look?.plan?.keys?.count { it in current }, "refused" to refused.keys.map { it.toString() }, "failed" to failed.mapKeys { it.key.toString() }, "error" to runError,
                "split" to look?.plan?.shards?.count { it.key.z > SearchShards.SHARD_ZOOM }, "fewerZooms" to there.values.count { it.fewerZooms }, "budgetBytes" to shardBudget,
                "phase" to phase, "building" to building?.let { linkedMapOf("shard" to it.shard.key.toString(), "tiles" to it.done, "of" to it.total) },
                "runs" to runs.get(), "runMs" to runMs, "lookMs" to look?.ms, "blocks" to look?.blocks, "blocksCounted" to sizes.counted, "noSpace" to noSpace,
                "rebuilt" to builds.get(), "compared" to compared.get(), "recent" to synchronized(recent) { recent.toList() },
                "summaryBytes" to there.values.sumOf { it.filterBytes.toLong() + 200 }, "inMemory" to linkedMapOf("indexes" to cache.count, "bytes" to cache.bytes, "limitBytes" to cache.limit, "reads" to cache.reads),
                "list" to look?.plan?.shards?.map { p -> linkedMapOf("shard" to p.key.toString(), "tiles" to p.tiles, "tilesBytes" to p.bytes, "current" to (p.key in current), "entries" to there[p.key]?.entries, "content" to there[p.key]?.key) },
            ),
            "old" to olds?.values?.map { linkedMapOf("file" to it.file.name, "bytes" to it.bytes) },
        )
    }

    // ---- shared ----

    /** T439: the key of the map viewed earlier's state. */
    const val CACHE_KEY = "cache"

    /** T509: the map viewed earlier's index file under the app's files dir [root]. Pure. */
    fun viewedIndexFile(root: File): File = File(File(root, "search"), "viewed-earlier" + SearchIndex.SUFFIX)

    /** T509: the app's files dir, named once from the package's data dir ([filesRootOf]); no disk read, so the UI thread may ask. */
    @Volatile private var filesRoot: File? = null

    private fun filesRoot(app: DystopoApp): File =
        filesRoot ?: filesRootOf(app.applicationInfo.dataDir).also { filesRoot = it }

    /**
     * T509: the files dir `Context.getFilesDir` returns (`<data dir>/files`, the data dir being the package's
     * `ApplicationInfo.dataDir`), named without its existence check, which `getFilesDir` would make: the index writer
     * makes the folders it writes into (on the worker). Pure.
     */
    fun filesRootOf(dataDir: String): File = File(dataDir, "files")

    /** Debug (`POST /search/recheck`): what the phone holds and the cache's tiles are looked at again at the next use. */
    fun recheckSoon() {
        soon = true
        if (viewed.status != "idle") viewed.checkedAt = -REFUSED_RECHECK_MS
    }

    /**
     * T377: the area records kept as tiles, or none when the records cannot be read (before the app is up). T405: smallest
     * first ([smallestFirst]), so a small area inside a large one is the one [areaAt] names. T620: nobody waits here for a large area to be counted;
     * only the worker does ([AreaTiles.areas]), before it reads the tiles.
     */
    private fun areaRecords(of: () -> List<Areas.Record> = { AreaTiles.counted() }): List<Areas.Record> = runCatching { smallestFirst(of()) { it.area.bounds } }.getOrDefault(emptyList())

    /** T405: [items] by the size of their box ([bounds]), smallest first (stable). Pure. */
    fun <T> smallestFirst(items: List<T>, bounds: (T) -> PackBounds): List<T> =
        items.sortedBy { r -> runCatching { bounds(r).let { b -> (b.maxLon - b.minLon) * (b.maxLat - b.minLat) } }.getOrDefault(Double.MAX_VALUE) }

    /** T377: one [AreaRef] per area id and shape, so its cover is made once (the search box peeks every 2 s). */
    private val refs = ConcurrentHashMap<String, AreaRef>()

    private fun refOf(r: Areas.Record): AreaRef = refs[r.id].let { old -> old?.takeIf { it.record == r } ?: AreaRef(r, old) }.also { if (refs.size > 64) refs.clear(); refs[r.id] = it }

    /**
     * T405, debug (`POST /search/guard?maxBytes=N|off`): the heap guard's limit for the index builds, fixed for tests (no wait),
     * as the route graph's `guardMaxBytes`; null reads the heap.
     */
    @Volatile var guardMaxBytes: Long? = null

    /** How long after the last look a use looks again when what the phone holds has changed (ten times as long as that look took, if that is more). */
    const val RECHECK_MS = 60_000L

    /** T405: after a refused build whose old index answers, or a failed one, a use tries again after this long. */
    const val REFUSED_RECHECK_MS = 10 * 60_000L

    /** T149: a refused build with no index to answer meanwhile is tried again by a use after this long. */
    const val REFUSED_RETRY_MS = 30_000L

    /** T377: the cells an area's cover is read at for [searchCoverage]. */
    const val COVER_ZOOM = 13

    /**
     * T149: the heap an index build from [tileBytes] of stored map tiles may take at its peak, with the margin the graph's estimate has
     * ([io.github.jasondorjeshort.dystopo.routing.RoutingGraphBuilder.ESTIMATE_MARGIN]): the builder decodes every tile it reads and
     * keeps every named occurrence, which grows with the tiles. Constants measured in T149 (`PlaceSearchEstimateTest`). Pure.
     *
     * T405's measure (live heap after collection, JVM, each set repeated 20 times): Greenwich (urban, 207 KB a tile unpacked) kept 0.26
     * of the tiles' bytes at the end of the scan and an index of 0.24; tiles around Paradise on Rainier (4.5 KB a tile) 0.31 and 0.07.
     * With the merge's groups on top the peak stays under 0.8 of the bytes, which the weight 1.0 and the margin cover about twice.
     */
    fun estimateBytes(tileBytes: Long): Long =
        ((SEARCH_BASE_BYTES + tileBytes * SEARCH_BYTES_PER_ARCHIVE_BYTE) * io.github.jasondorjeshort.dystopo.routing.RoutingGraphBuilder.ESTIMATE_MARGIN).toLong()

    /**
     * T149's measurement (the heap's growth through an index build, used bytes from the start to the peak, on an API 35
     * emulator): the Rainier outdoors pack (2.6 MB) 5.1 MB, a 1 x 0.7 degree box around Rainier (8.9 MB) 20.4 MB, the
     * Washington 3 degree box (124 MB) 132.6 MB in 55 s.
     */
    const val SEARCH_BASE_BYTES = 12L shl 20
    const val SEARCH_BYTES_PER_ARCHIVE_BYTE = 1.0

    /**
     * T405: the zooms a shard can be read at when all of [zooms] do not fit: the shallower ones, dropping the deepest one at
     * a time (a deeper zoom holds about four times the tiles), each set whose estimate ([estimateBytes] of [bytesAt]) is
     * within [limit], from the most zooms to the fewest. Pure.
     */
    fun fewerZoomsThatFit(zooms: List<Int>, bytesAt: (List<Int>) -> Long, limit: Long): List<List<Int>> {
        val out = ArrayList<List<Int>>()
        var z = zooms.sorted().dropLast(1)
        while (z.isNotEmpty()) {
            if (estimateBytes(bytesAt(z)) <= limit) out += z
            z = z.dropLast(1)
        }
        return out
    }

    // ---- what is there to search ----

    /**
     * T255: what the offline maps hold at [lat], [lon] for search and routes ([MapCoverage]): an offline map's vector archive
     * covers it, or only map tiles draw there, or nothing on the phone does. [source] is the view's source as
     * [OnlineTiles.viewSource] names it (the online chip's, [OnlineView.currentOnMain], on the UI thread); null reads it now
     * at [zoom], which takes the online tiles' locks, so never on the UI thread then. T359 (ADR 0066 build task 5): the maps are
     * the lookup's holdings ([io.github.jasondorjeshort.dystopo.app.PackSet.holdings], in memory: the maps that are on, each
     * archive's box), and the source read here is the chip's, from the lookup ([OnlineView.resolve]).
     *
     * T391 (the closing sweep of wave 49): an area kept as tiles that covers the place ([areaAt]) makes it [MapCoverage.TILES_ONLY]
     * whatever the network: the source word names an area only where it serves ahead of a map (with a server set and no map
     * there, `HeldTiles.deeper` leaves it to the online path), so offline it read nothing and a route inside the area said
     * "no-map", online "tiles-only" only through the network's own word.
     */
    fun coverage(app: DystopoApp, lat: Double, lon: Double, zoom: Double, source: String? = null): MapCoverage {
        val maps = app.tiles.packs.holdings().filter { it.kind == io.github.jasondorjeshort.dystopo.packs.Holdings.Kind.MAP }
        if (MapCoverage.inside(maps.mapNotNull { it.vector?.bounds }, lat, lon)) return MapCoverage.VECTOR
        // T264: the world overview draws but holds nothing to search or route on: read as if it were not there.
        val s = (source ?: runCatching { OnlineView.sourceAt(app, lat, lon, zoom) }.getOrNull())?.takeUnless { it == OnlineTiles.WORLD }
        // With no online tiles (or before the chip has read the view) the source says only that some map exists: ask its box.
        val pack = MapCoverage.inside(maps.mapNotNull { it.dem?.bounds }, lat, lon)
        val word = if (s == null || s == OnlineTiles.PACK) (if (pack) OnlineTiles.PACK else OnlineTiles.NONE) else s
        return MapCoverage.ofPlace(false, areaHolds = { runCatching { areaAt(app, lat, lon) != null }.getOrDefault(false) }, word)
    }

    /**
     * T377: search's own coverage at [lat], [lon]: [coverage], except that an area kept as tiles covering the place makes it
     * searchable ([MapCoverage.forSearch]); T432: routes read the same through [routeCoverage].
     */
    fun searchCoverage(app: DystopoApp, lat: Double, lon: Double, zoom: Double, source: String? = null): MapCoverage =
        MapCoverage.forSearch(coverage(app, lat, lon, zoom, source), areaAt(app, lat, lon) != null)

    /**
     * T432 (ADR 0073, layer A): the route's coverage at [lat], [lon]: [coverage], except that an area kept as tiles covering the
     * place routes there (its graph, or an end disc: [io.github.jasondorjeshort.dystopo.app.routing.AreaRouting]), so it is
     * [MapCoverage.VECTOR] for routes too ([MapCoverage.forRoute]).
     */
    fun routeCoverage(app: DystopoApp, lat: Double, lon: Double, zoom: Double, source: String? = null): MapCoverage =
        coverage(app, lat, lon, zoom, source).let { c ->
            MapCoverage.forRoute(c, areaAt(app, lat, lon) != null, c != MapCoverage.VECTOR || io.github.jasondorjeshort.dystopo.app.routing.RoutePlanner.routesAt(app, lat, lon))
        }

    /** T377: the state of the smallest area kept as tiles that covers [lat], [lon], or null. */
    @Suppress("UNUSED_PARAMETER")
    fun areaAt(app: DystopoApp, lat: Double, lon: Double): State? = areaOver(lat, lon).first

    /** T620: [areaAt], and whether an area over the place is still being looked at there (on the UI's thread only, [AreaTiles.holds]): then no area says nothing yet. */
    private fun areaOver(lat: Double, lon: Double): Pair<State?, Boolean> {
        var looking = false
        val here = io.github.jasondorjeshort.dystopo.app.routing.RouteBlocks.at(lat, lon)
        val found = areaRecords(AreaTiles::tiled).map(::refOf).firstOrNull { a -> a.covers(lat, lon) && AreaTiles.holds(a.record, here).also { if (it == null) looking = true } == true }
        return found?.let(::stateOf) to looking
    }

    /** T255: [coverage] at the camera's centre on the UI thread, with the chip's last source; null while the map is not up. */
    fun coverageOnMain(app: DystopoApp = DystopoApp.instance): MapCoverage? {
        val v = OnlineView.currentOnMain(app) ?: return null
        return coverage(app, v.lat, v.lon, v.zoom, v.source)
    }

    /** T377: [searchCoverage] at the camera's centre on the UI thread, and the area there; null while the map is not up. */
    fun searchCoverageOnMain(app: DystopoApp = DystopoApp.instance): Pair<MapCoverage, State?>? {
        val v = OnlineView.currentOnMain(app) ?: return null
        val (area, looking) = areaOver(v.lat, v.lon)
        return MapCoverage.forSearch(coverage(app, v.lat, v.lon, v.zoom, v.source), area != null, looking) to area
    }

    const val TAG = "DystopoSearch"
}

/**
 * T255 (the idea of 2026-11-07, search and routes finding nothing outside a pack): whether search and routes can answer at a
 * place. T377: search has a coverage of its own ([forSearch], [PlaceSearch.searchCoverage]): an area kept as tiles is
 * searchable; T432: and routable ([forRoute], [PlaceSearch.routeCoverage]). Both read an offline map's vector archive (the search index and the trail network are built from it); a map the
 * phone draws from tiles alone (viewed earlier, a map-only download, cut from a wider zoom, a terrain-only map) has neither,
 * so a search or a route there says so instead of "No places match" or a route not found. [code] is the reason code of
 * `GET /search` and of a failed route's reply.
 */
enum class MapCoverage(val code: String) {
    /** An offline map with a vector archive covers the place: search and routes read it. */
    VECTOR("vector"),
    /** Only map tiles draw there: nothing to search or to route on. */
    TILES_ONLY("tiles-only"),
    /** Nothing on the phone draws there. */
    NO_MAP("no-map"),
    /** T620, for the search box alone: a downloaded area covers the place and whether it has all of it here is not known yet. */
    LOOKING("looking");

    companion object {
        /** Pure, tested: a vector archive's cover wins; else the view's source ([OnlineTiles.viewSource]) says whether tiles draw there. */
        fun of(vectorCovers: Boolean, source: String): MapCoverage = when {
            vectorCovers -> VECTOR
            source == OnlineTiles.NONE -> NO_MAP
            else -> TILES_ONLY
        }

        /**
         * T391, pure, tested: [of], except that an area kept as tiles holding the place ([areaHolds], asked only where the
         * source word says nothing is there) makes it [TILES_ONLY]: the area's tiles draw there with or without a network.
         */
        fun ofPlace(vectorCovers: Boolean, areaHolds: () -> Boolean, source: String): MapCoverage {
            val c = of(vectorCovers, source)
            return if (c == NO_MAP && areaHolds()) TILES_ONLY else c
        }

        /** Pure, tested: [lat], [lon] lies in one of [boxes] (edges included). */
        fun inside(boxes: List<PackBounds>, lat: Double, lon: Double): Boolean =
            boxes.any { b -> lon >= b.minLon && lon <= b.maxLon && lat >= b.minLat && lat <= b.maxLat }

        /** Pure, tested: the coverage of a route between two places: the first end without a vector archive, tiles before nothing. */
        fun ofRoute(a: MapCoverage, b: MapCoverage): MapCoverage = when {
            a == TILES_ONLY || b == TILES_ONLY -> TILES_ONLY
            a == NO_MAP || b == NO_MAP -> NO_MAP
            else -> VECTOR
        }

        /**
         * Pure, tested: `GET /search`'s `reason`: `found` or `no-match` where a vector archive covers the place, else the coverage's
         * code; T377: `indexing` for no hits yet where the area there is still being indexed ([indexing]).
         */
        fun searchReason(c: MapCoverage, hits: Int, indexing: Boolean = false): String =
            if (c != VECTOR) c.code else if (hits > 0) "found" else if (indexing) "indexing" else "no-match"

        /**
         * T377, pure, tested: search's coverage from the route's [c]: where an area kept as tiles covers the place ([areaCovers])
         * search reads its index, so it is [VECTOR] for search; the route keeps [c] ([ofRoute] of the route's two ends). T620: [LOOKING] while
         * that is still being looked at.
         */
        fun forSearch(c: MapCoverage, areaCovers: Boolean, looking: Boolean = false): MapCoverage = if (areaCovers) VECTOR else if (looking && c != VECTOR) LOOKING else c

        /**
         * T432, pure, tested: the route's coverage at one end from [c] ([coverage]): where an area kept as tiles covers it
         * ([areaCovers]) routes read its graph or an end disc (ADR 0073, layer A), so it is [VECTOR] for routes as for search.
         * T578a: a map without [roads] there (its tiles end above z11, `RoutePlanner.SHALLOW`) is [TILES_ONLY] for routes.
         */
        fun forRoute(c: MapCoverage, areaCovers: Boolean, roads: Boolean = true): MapCoverage = if (areaCovers) VECTOR else if (c == VECTOR && !roads) TILES_ONLY else c

        /** Pure, tested: the search box's sentence for [c] with [hits] results (null: the results speak for themselves; T639: also where no map covers the view). */
        fun searchSentence(c: MapCoverage, hits: Int): String? = when (c) {
            VECTOR -> if (hits > 0) null else SEARCH_NO_MATCH
            TILES_ONLY -> if (hits > 0) null else SEARCH_TILES_ONLY
            NO_MAP -> if (hits > 0) null else SEARCH_NO_MAP
            LOOKING -> SEARCH_LOOKING
        }
    }
}
