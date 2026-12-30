package io.github.jasondorjeshort.dystopo.app.storage

import io.github.jasondorjeshort.dystopo.app.AppSettings
import io.github.jasondorjeshort.dystopo.app.ContourCache
import io.github.jasondorjeshort.dystopo.app.DystopoApp
import io.github.jasondorjeshort.dystopo.app.Request
import io.github.jasondorjeshort.dystopo.app.Response
import io.github.jasondorjeshort.dystopo.app.SettingsRoutes
import io.github.jasondorjeshort.dystopo.app.areas.removeUnused
import io.github.jasondorjeshort.dystopo.app.areas.unusedMaps
import io.github.jasondorjeshort.dystopo.app.online.OnlineFetcher
import io.github.jasondorjeshort.dystopo.app.online.OnlineService
import io.github.jasondorjeshort.dystopo.app.online.TileCache
import io.github.jasondorjeshort.dystopo.app.PackSet
import io.github.jasondorjeshort.dystopo.app.cachebudget.BudgetPlan
import io.github.jasondorjeshort.dystopo.app.cachebudget.CacheBudget
import io.github.jasondorjeshort.dystopo.app.cachebudget.CacheKind
import java.io.File

/**
 * T74: what the app keeps on disk, per store, with the budgets the user sets (PLANNING › Design goals, principle 3):
 * - `mapFiles` (T590; `packs` before): the maps that came as a file, outside the budget: the files that lie in the map folders still (`files/packs/` and
 *   the external files dir), the copies of opened ones and what is unpacked of either ([FileBytes]); removed in Offline maps, so no clear here. With the
 *   routing pieces (T578a, `routingPieces`) and search shards (T580) of every map on the phone, which the screen counts with the offline maps.
 * - `online`: tiles fetched from the server (DEM, map, glyphs) (T267: `no_backup/tiles/`, `cache/online/tiles/` before the
 *   move of ADR 0060 W2, both while a copy runs; `location` and `moveState` on the row; one LRU capped by
 *   `onlineCacheMb`); T91: the bytes and the cap count only unpinned tiles. T112: the contour and shade tiles made on
 *   the phone from them sit in the same directory but count with `derived` (bytes, holds, Clear).
 * - `pinned` (T91): the tiles of pinned offline areas in that same directory, with their own budget
 *   `pinnedCacheMb` (default 2 GB, T115: up to 1 TB), checked when an area downloads; Pin, Unpin and Remove are in Offline areas.
 *   T95: each row's `holds` and `entries` count its own tiles (the online row's held pinned tiles before), and
 *   `olderThanSource` names the pinned areas whose source has moved on to a newer version (Update in Offline areas).
 *   Clear on the online row deletes its own tiles only ([TileCache.clearUnkept]); pinned tiles go with their area.
 * - `derived`: contour, shade and cliff tiles made from packs (`cache/contours/`, one LRU capped by `contourCacheMb`);
 *   T112: plus those made from downloaded DEM tiles (`fromOnlineBytes`).
 * - `sources`: what the phone's own readers downloaded from the public elevation sources when no server is set
 *   (`cache/sources/`, trimmed to its own cap by the readers).
 * The cache numbers are the LRU indexes' (what eviction counts); `walk=1` also walks each directory and reports
 * the bytes of its files (`apparentBytes`, as `du -b`) and the space they take (`diskBytes`, as `du -k` x 1024).
 * T242: while a cache's index is built (`TileCache.state`), its rows carry `indexing: true`, their bytes are what is
 * indexed so far, `holds` is empty or null, and the screen says [TileCache.INDEXING_LINE] where a figure would be.
 *
 * T112: `online`, `derived` and `sources` share one total budget ([CacheBudget], `budget` in the JSON: a preset or a
 * custom size, set with [setBudget]); each such row says its `floorBytes` and `share` of the total, and its own cap
 * (`capMb`, the `onlineCacheMb` and `contourCacheMb` settings) is a ceiling under it. Pinned areas and map files stay outside.
 */
object Storage {
    const val ONLINE = "online"
    const val DERIVED = "derived"
    const val SOURCES = "sources"
    const val MAP_FILES = "mapFiles"
    const val PINNED = "pinned"
    val CLEARABLE = listOf(ONLINE, DERIVED, SOURCES)

    /** A budget in MB as the screen's chips and the settings list say it: whole GB where it is one, else MB (pure). */
    fun sizeLabel(mb: Long): String = when {
        mb >= 1024 && mb % 1024 == 0L -> "${mb / 1024} GB"
        mb >= 1024 -> String.format(java.util.Locale.US, "%.1f GB", mb / 1024.0)
        else -> "$mb MB"
    }

    /**
     * The pinned budgets the screen offers (any value in [AppSettings.PINNED_CACHE_MB_RANGE] through `POST /storage`);
     * T115: up to the Large preset's 128 GB, as the range now allows.
     */
    val BUDGET_CHOICES_MB = listOf(128L, 256L, 512L, 1024L, 2048L, 8192L, 32768L, 131072L)

    /** T112: a budgeted row's floor and share of the total. */
    private fun budgetFields(kind: CacheKind, bytes: Long): Map<String, Any?> {
        val total = AppSettings.cacheBudgetMb * BudgetPlan.MB
        return linkedMapOf(
            "inBudget" to true, "kind" to kind.key,
            "floorBytes" to BudgetPlan.floorBytes(kind, total),
            "share" to if (total > 0) bytes.toDouble() / total else null,
        )
    }

    fun packDirs(app: DystopoApp): List<File> = app.packRoots().map { File(it, PackSet.PACKS_DIR) }.filter { it.isDirectory }

    fun dirs(app: DystopoApp): Map<String, List<File>> = linkedMapOf(
        MAP_FILES to packDirs(app),
        ONLINE to OnlineService.get(app).cache.let { c -> listOfNotNull(c.dir, c.moveRoot) }, // T267: the store's root (and the old one while it is served)
        DERIVED to listOf(File(app.cacheDir, "contours")),
        SOURCES to listOf(File(app.cacheDir, "sources")),
    )

    /** Files and bytes under [dir]: count, apparent bytes, allocated bytes (st_blocks x 512). */
    data class Walk(val files: Long, val apparentBytes: Long, val diskBytes: Long)

    fun walk(dir: File): Walk {
        var n = 0L
        var bytes = 0L
        var disk = 0L
        FileTrees.forEachFile(dir) { f -> // T328: a directory deleted meanwhile is skipped
            n++
            bytes += f.length()
            disk += runCatching { android.system.Os.stat(f.path).st_blocks * 512 }.getOrDefault(f.length())
        }
        return Walk(n, bytes, disk)
    }

    private fun walkAll(dirs: List<File>): Walk = dirs.map(::walk).fold(Walk(0, 0, 0)) { a, b -> Walk(a.files + b.files, a.apparentBytes + b.apparentBytes, a.diskBytes + b.diskBytes) }

    /**
     * The online cache split by what it holds: fetched tiles per route, and tiles made on the phone from them. T95:
     * only the unpinned entries ([pinned] false, the online row, whose bytes count them alone) or only the pinned ones.
     */
    internal fun onlineBreakdown(cache: TileCache, pinned: Boolean): Map<String, Map<String, Long>> {
        val out = LinkedHashMap<String, LongArray>()
        for ((prefix, v) in cache.byPrefix(2, pinned)) {
            val route = prefix.substringAfter('/').substringBefore('@')
            val kind = when {
                OnlineFetcher.DERIVED_FROM_DEM.any { route.startsWith(it) } -> route.substringBefore('-') // contours, shade
                else -> route
            }
            val a = out.getOrPut(kind) { LongArray(2) }
            a[0] += v.first
            a[1] += v.second
        }
        return out.mapValues { mapOf("tiles" to it.value[0], "bytes" to it.value[1]) }
    }

    /** The derived cache split into contours, shade and cliffs (by directory name). */
    private fun derivedBreakdown(cache: TileCache): Map<String, Map<String, Long>> {
        val out = LinkedHashMap<String, LongArray>()
        for ((dir, v) in cache.byPrefix()) {
            val kind = when (dir.substringBefore('-')) {
                ContourCache.SHADE_VERSION -> "shade"
                ContourCache.CLIFF_VERSION -> "cliffs"
                else -> "contours"
            }
            val a = out.getOrPut(kind) { LongArray(2) }
            a[0] += v.first
            a[1] += v.second
        }
        return out.mapValues { mapOf("tiles" to it.value[0], "bytes" to it.value[1]) }
    }

    /**
     * T112: the rows by what they hold, as the budget counts kinds: the online row the downloaded tiles (DEM, map,
     * glyphs), the derived row every contour, shade and cliff tile the phone made, from packs (the contour cache) or
     * from downloaded DEM tiles (the online cache's contour and shade entries, which the online row listed before).
     */
    internal fun splitHolds(online: Map<String, Map<String, Long>>, derived: Map<String, Map<String, Long>>): Pair<Map<String, Map<String, Long>>, Map<String, Map<String, Long>>> {
        val derivedNames = OnlineFetcher.DERIVED_FROM_DEM.map { it.substringBefore('-') }.toSet()
        val fetched = online.filterKeys { it !in derivedNames }
        val made = LinkedHashMap<String, LongArray>()
        for ((k, v) in derived.entries + online.filterKeys { it in derivedNames }.entries) {
            val a = made.getOrPut(k) { LongArray(2) }
            a[0] += v["tiles"] ?: 0L
            a[1] += v["bytes"] ?: 0L
        }
        return fetched to made.mapValues { mapOf("tiles" to it.value[0], "bytes" to it.value[1]) }
    }

    /**
     * T590: the bytes of the maps that came as a file: [inFolders] those that are no areas yet or whose file is not deleted yet, with what lies beside them;
     * [copies] of opened files, and every such area's notes; [unpacked] their blocks in the store. A map is counted wherever it lies, twice while it does twice.
     */
    internal class FileBytes(val inFolders: Long, val copies: Long, val unpacked: Long) {
        val all: Long get() = inFolders + copies + unpacked

        /** What of the store's [blocks] is the other areas'. */
        fun rest(blocks: io.github.jasondorjeshort.dystopo.app.blocks.BlockStore.Bytes): Long = blocks.saved - unpacked + blocks.staged

        companion object {
            fun of(folders: List<File>, imports: File, unpacked: Long) = FileBytes(walkAll(folders).apparentBytes, walk(imports).apparentBytes, unpacked)
        }
    }

    /** `GET /storage` and the screen: every store with its bytes, budget and what it holds. */
    /** T406: the areas whose update runs or waits now: the "Older than the source" line leaves them out. */
    private fun updating(): Set<String> = io.github.jasondorjeshort.dystopo.app.areas.AreaDownload.let { d ->
        d.queued.toSet() + listOfNotNull(d.job?.takeIf { it.running }?.id)
    }

    fun json(app: DystopoApp, walk: Boolean = false): Map<String, Any?> {
        val online = OnlineService.get(app).cache
        val pinned = online.pinnedBytes // T91
        val world = io.github.jasondorjeshort.dystopo.app.firstrun.WorldOverview.storedBytes(app.filesDir) // T421: in the offline budget
        val blocks = io.github.jasondorjeshort.dystopo.app.areas.Areas.blockTotals() // T572a: the areas' tiles in blocks, in the offline budget too
        val derived = ContourCache.get(app)
        // T242: while a cache's index is built its rows carry `indexing` (the screen says so where the figure goes), the
        // figures are what is indexed so far, and nothing here waits for the walk (the breakdowns read the whole index).
        val onlineReady = online.ready
        val derivedReady = derived.ready && onlineReady
        // T112: the online cache's contour and shade tiles count with the derived row.
        val (onlineHolds, derivedHolds) = splitHolds(
            if (onlineReady) onlineBreakdown(online, pinned = false) else emptyMap(), if (derived.ready) derivedBreakdown(derived) else emptyMap(),
        )
        val onlineMadeBytes = if (onlineReady) online.bytesWhere(pinned = false, matches = CacheBudget::onlineDerived) else 0L
        val onlineFetchedBytes = online.bytes - pinned - onlineMadeBytes
        val onlineFetchedTiles = onlineHolds.values.sumOf { it["tiles"] ?: 0L }
        val derivedBytes = derived.bytes - derived.pinnedBytes + onlineMadeBytes
        val dirs = dirs(app)
        val pieces = io.github.jasondorjeshort.dystopo.app.routing.RoutePieces.store // T578a
        val searchShards = io.github.jasondorjeshort.dystopo.app.search.PlaceSearch.bytes() // T580: in the maps' row too, as the indexes beside the maps were
        val ofFiles = FileBytes.of(dirs.getValue(MAP_FILES), File(app.noBackupFilesDir, io.github.jasondorjeshort.dystopo.app.packs.FileAreas.DIR), io.github.jasondorjeshort.dystopo.app.packs.MapFiles.blockBytes())
        val sourcesWalk = walkAll(dirs.getValue(SOURCES))
        fun dirsJson(k: String) = dirs.getValue(k).map { d ->
            val m = linkedMapOf<String, Any?>("path" to d.path)
            if (walk || k == MAP_FILES || k == SOURCES) {
                val w = walk(d)
                m["files"] = w.files; m["apparentBytes"] = w.apparentBytes; m["diskBytes"] = w.diskBytes
            }
            m
        }
        val areas = runCatching { io.github.jasondorjeshort.dystopo.app.areas.Areas.all() }.getOrDefault(emptyList())
        val stores = linkedMapOf<String, Map<String, Any?>>(
            MAP_FILES to linkedMapOf(
                // T578a: and the routing pieces, which the maps' and areas' graph files became (they lay in these folders before)
                "label" to STORE_OUTSIDE, "bytes" to ofFiles.all + pieces.bytes() + searchShards, "importsBytes" to ofFiles.unpacked + ofFiles.copies, // T585
                 "budgetMb" to null, "clearable" to false,
                "routingPieces" to linkedMapOf("bytes" to pieces.bytes(), "files" to pieces.count()), "searchShardsBytes" to searchShards,
                "dirs" to dirsJson(MAP_FILES),
            ),
            ONLINE to linkedMapOf<String, Any?>(
                // T95: the entries and what they hold count the unpinned tiles only, like the bytes (T91). T112: downloaded tiles only.
                "label" to "Online tiles", "bytes" to onlineFetchedBytes, "entries" to onlineFetchedTiles, "capMb" to AppSettings.onlineCacheMb,
                "setting" to "onlineCacheMb", "clearable" to true, "holds" to onlineHolds, "evictions" to online.evictions.get(),
                "budgetEvictions" to online.budgetEvictions.get(), // T112
                "allBytes" to online.bytes, "dirs" to dirsJson(ONLINE),
                "indexing" to !onlineReady, // T242
                "location" to online.moveJson()?.get("location"), "moveState" to online.moveJson()?.get("moveState"), // T267
            ) + budgetFields(CacheKind.ONLINE, onlineFetchedBytes),
            PINNED to linkedMapOf(
                "label" to STORE_IN_BUDGET, "bytes" to pinned + world + ofFiles.rest(blocks), "entries" to online.pinnedSize, "worldOverviewBytes" to world,
                "blocksBytes" to blocks.saved - ofFiles.unpacked, "stagedBytes" to blocks.staged, // T572a: what stopped downloads left, not shown as saved
                "budgetMb" to AppSettings.pinnedCacheMb, // T421: the overview counts (ADR 0075)
                "setting" to "pinnedCacheMb", "clearable" to false, "areas" to areas.count { it.pinned && it.pack == null },
                "holds" to if (onlineReady) onlineBreakdown(online, pinned = true) else null, // T95
                "indexing" to !onlineReady, // T242
                "olderThanSource" to areas.filter { it.pinned && it.id !in updating() && !io.github.jasondorjeshort.dystopo.app.areas.Areas.outdated(it).isNullOrEmpty() }.map { it.name }, // T95; T406: not while its update runs or waits
            ),
            DERIVED to linkedMapOf<String, Any?>(
                // T112: from packs (the contour cache) and from downloaded DEM tiles (in the online cache).
                "label" to "Contours and shading", "bytes" to derivedBytes, "entries" to derivedHolds.values.sumOf { it["tiles"] ?: 0L },
                "fromPacksBytes" to derived.bytes, "fromOnlineBytes" to onlineMadeBytes, "capMb" to AppSettings.contourCacheMb,
                "setting" to "contourCacheMb", "clearable" to true, "holds" to derivedHolds, "evictions" to derived.evictions.get(),
                "budgetEvictions" to derived.budgetEvictions.get(), // T112
                "dirs" to dirsJson(DERIVED),
                "indexing" to !derivedReady, // T242: either cache (it counts the online cache's contour and shade tiles)
            ) + budgetFields(CacheKind.DERIVED, derivedBytes),
            SOURCES to linkedMapOf<String, Any?>(
                "label" to "Source data (no server)", "bytes" to sourcesWalk.apparentBytes, "clearable" to true,
                "dirs" to dirsJson(SOURCES),
            ) + budgetFields(CacheKind.SOURCES, sourcesWalk.apparentBytes),
        )
        val total = totalOf(stores.values, derivedPinned = derived.pinnedBytes)
        return linkedMapOf(
            "totalBytes" to total,
            "budget" to CacheBudget.json(), // T112
            "budgetChoicesMb" to BUDGET_CHOICES_MB,
            "budgetRangeMb" to listOf(AppSettings.CACHE_MB_RANGE.first, AppSettings.CACHE_MB_RANGE.last),
            "pinnedRangeMb" to listOf(AppSettings.PINNED_CACHE_MB_RANGE.first, AppSettings.PINNED_CACHE_MB_RANGE.last), // T115
            "freeBytes" to app.cacheDir.usableSpace,
            "stores" to stores,
            "lastClear" to lastClear,
            "refresh" to refreshJson(), // T443d
            // T576
            "offlineMaps" to OfflineMapsLine.of(stores).let { linkedMapOf("bytes" to it.bytes, "filesBytes" to it.files, "line" to it.line, "filesLine" to it.filesLine) },
            "unusedMaps" to runCatching { io.github.jasondorjeshort.dystopo.app.areas.Areas.unusedMaps() }.getOrNull().also { unused = it }?.let { linkedMapOf("bytes" to it.bytes, "line" to it.line, "question" to it.question) },
        )
    }

    /** T572a: every row of [stores] once, and the pinned contour tiles no row counts: what the app takes, so the rows never add up to more. */
    internal fun totalOf(stores: Collection<Map<String, Any?>>, derivedPinned: Long): Long = stores.sumOf { it["bytes"] as Long } + derivedPinned

    // T443d
    /**
     * T443d: `GET /storage` `refresh`, the screen's "Keep offline maps up to date" and "Background updates up to": `keepMapsUpToDate`
     * (`auto`, `tap`), `backgroundUpdatesMb` (0: Unlimited) with its `choicesMb`, and the day's count ([io.github.jasondorjeshort.dystopo.app.areas.RefreshCount.json]:
     * `usedTodayBytes`, `limitBytes`, `resetsAt`, `line` as drawn).
     */
    fun refreshJson(): Map<String, Any?> = linkedMapOf<String, Any?>(
        "keepMapsUpToDate" to AppSettings.KEEP_MAPS_UP_TO_DATE.value, "backgroundUpdatesMb" to AppSettings.BACKGROUND_UPDATES_MB.value,
        "choicesMb" to AppSettings.BACKGROUND_UPDATE_CHOICES_MB,
    ) + io.github.jasondorjeshort.dystopo.app.areas.RefreshCount.json()
    // end T443d

    // T576
    /** T576: the maps no saved area uses, as [json] last counted them; null: none, or nobody can say. */
    @Volatile internal var unused: io.github.jasondorjeshort.dystopo.app.areas.UnusedMaps? = null
        private set

    /** T576: frees exactly what [u] counted, less what an area wants by now; the line that says how much. Not on the UI thread. */
    internal fun clearUnused(u: io.github.jasondorjeshort.dystopo.app.areas.UnusedMaps): String {
        val at = System.currentTimeMillis()
        val bytes = io.github.jasondorjeshort.dystopo.app.areas.Areas.removeUnused(u)
        lastClear = mapOf("store" to UNUSED, "bytes" to bytes, "ms" to System.currentTimeMillis() - at, "at" to at)
        return if (bytes > 0) io.github.jasondorjeshort.dystopo.app.areas.UnusedMaps.done(bytes) else io.github.jasondorjeshort.dystopo.app.areas.UnusedMaps.NONE
    }

    const val UNUSED = "unused"
    // end T576

    @Volatile var lastClear: Map<String, Any?>? = null
        private set

    /** Empties [store] (`online`, `derived`, `sources`); returns what went. Map files are removed in Offline maps. */
    fun clear(app: DystopoApp, store: String): Map<String, Any?> {
        val before = System.currentTimeMillis()
        val result: Map<String, Any?> = when (store) {
            ONLINE -> {
                // T95: the row's own tiles only; the pinned tiles of offline areas stay (they went too before).
                // T112: and the contour and shade tiles made from them stay too (the derived row's).
                val c = OnlineService.get(app).cache
                val bytes = c.bytesWhere(pinned = false) { !CacheBudget.onlineDerived(it) }
                mapOf("store" to store, "tiles" to c.clearWhere { k -> !CacheBudget.onlineDerived(k) && !c.keep(k) }, "bytes" to bytes, "pinnedKept" to c.pinnedSize)
            }
            DERIVED -> {
                // T112: every tile the phone made: the contour cache, and the online cache's unpinned contour and shade tiles.
                val c = ContourCache.get(app)
                val online = OnlineService.get(app).cache
                val bytes = c.bytes + online.bytesWhere(pinned = false, matches = CacheBudget::onlineDerived)
                val tiles = ContourCache.clear() + online.clearWhere { k -> CacheBudget.onlineDerived(k) && !online.keep(k) }
                mapOf("store" to store, "tiles" to tiles, "bytes" to bytes)
            }
            SOURCES -> {
                val dir = File(app.cacheDir, "sources")
                val w = walk(dir)
                FileTrees.deleteTree(dir, keepRoot = true)
                mapOf("store" to store, "files" to w.files, "bytes" to w.apparentBytes)
            }
            else -> throw IllegalArgumentException("store must be one of $CLEARABLE (got '$store'); map files are removed in Offline maps")
        }
        lastClear = result + mapOf("ms" to System.currentTimeMillis() - before, "at" to before)
        if (store != SOURCES) app.reload() // the map asks again for what it showed from the cleared store
        return lastClear!!
    }

    /**
     * T112: sets the one cache budget from [params]: `budgetMb` (a size), `preset` (small, medium, large) or
     * `percentFree` (that share of the free space plus what the budgeted caches hold, picked once). Returns an error
     * message, or null with the run in [lastBudgetRun]; null too when none of the three is given.
     */
    fun setBudget(app: DystopoApp, params: Map<String, Any?>): String? {
        val given = params.keys.filter { it in BUDGET_KEYS }
        if (given.isEmpty()) return null
        if (given.size > 1) return "give one of budgetMb, preset, percentFree (got ${given.sorted()})"
        val raw = params.getValue(given.single()).toString().trim()
        val mb = when (given.single()) {
            "budgetMb" -> raw.toLongOrNull()?.takeIf { it in BudgetPlan.RANGE_MB }
                ?: return "budgetMb must be a whole number of MB from ${BudgetPlan.RANGE_MB.first} to ${BudgetPlan.RANGE_MB.last} (got '$raw')"
            "preset" -> BudgetPlan.Preset.of(raw)?.mb ?: return "preset must be one of ${BudgetPlan.Preset.entries.map { it.key }} (got '$raw')"
            else -> {
                val pct = raw.toIntOrNull()?.takeIf { it in 1..90 } ?: return "percentFree must be a whole number from 1 to 90 (got '$raw')"
                // T242: what the caches hold is read from their indexes; while one is built, its partial total (no wait)
                BudgetPlan.percentOfFreeMb(pct, app.cacheDir.usableSpace, (if (CacheBudget.indexing()) null else CacheBudget.engine?.used()?.values?.sum()) ?: (OnlineService.get(app).cache.let { it.bytes - it.pinnedBytes } + ContourCache.get(app).bytes))
            }
        }
        lastBudgetRun = linkedMapOf<String, Any?>("budgetMb" to mb) + (CacheBudget.set(app, mb)?.json() ?: emptyMap())
        return null
    }

    val BUDGET_KEYS = setOf("budgetMb", "preset", "percentFree")

    @Volatile var lastBudgetRun: Map<String, Any?>? = null
        private set

    /** Sets budgets (`onlineCacheMb`, `contourCacheMb`) through the settings path (validated, persisted, applied, synced). */
    fun setBudgets(app: DystopoApp, params: Map<String, Any?>): String? {
        val budgets = params.filterKeys { it in SettingsRoutes.CACHE_KEYS }
        if (budgets.isEmpty()) return null
        return when (val p = SettingsRoutes.parse(budgets, AppSettings.units)) {
            is SettingsRoutes.Parsed.Error -> p.message
            is SettingsRoutes.Parsed.Ok -> { SettingsRoutes(app).apply(p); null }
        }
    }
}

/**
 * T74 debug routes (registered with one line in [io.github.jasondorjeshort.dystopo.app.Routes]):
 * - `GET /storage[?walk=1]`: every store ([Storage]) with bytes, budget and contents; `walk=1` adds each
 *   directory's file count, apparent and allocated bytes (to compare with `adb shell du`).
 * - `POST /storage?onlineCacheMb=&contourCacheMb=`: sets the per-kind caps (as `POST /settings`; 400 for a bad value).
 * - `POST /storage?budgetMb=<MB>|preset=small|medium|large|percentFree=<1-90>` (T112): sets the one cache budget and
 *   evicts down to it at once, derived first, never the view or the route ahead ([CacheBudget]); the answer is
 *   `GET /storage` plus `budgetRun` (bytes freed per kind, whether the kinds fit).
 * - `POST /storage/clear?store=online|derived|sources`: empties one store.
 * - T576: `GET /storage` adds `offlineMaps` (`bytes`, `line`; `filesBytes`, `filesLine`: the map files) and `unusedMaps` (`bytes`, `line`,
 *   `question`; null: none, or the area list cannot be read whole). `POST /storage/clear?store=unused` is the Remove of those maps, as confirmed:
 *   `counted`, `line` and `cleared`. `POST /storage/ui?open=1&unused=1` asks its question.
 * - `POST /storage/ui?open=1|0[&custom=1]`: opens or closes the Storage screen (T112: `custom=1` with the custom size row open).
 */
object StorageRoutes {
    fun handle(app: DystopoApp, r: Request): Response? {
        if (r.path != "/storage" && !r.path.startsWith("/storage/")) return null
        return try {
            when (r.method to r.path) {
                "GET" to "/storage" -> Response.json(Storage.json(app, walk = r.query["walk"] == "1"))
                "POST" to "/storage" -> {
                    val unknown = r.query.keys - SettingsRoutes.CACHE_KEYS - Storage.BUDGET_KEYS
                    if (unknown.isNotEmpty()) return Response.json(mapOf("error" to "unknown parameters $unknown (onlineCacheMb, contourCacheMb, pinnedCacheMb, budgetMb, preset, percentFree)"), 400)
                    Storage.setBudget(app, r.query)?.let { return Response.json(mapOf("error" to it), 400) } // T112
                    Storage.setBudgets(app, r.query)?.let { return Response.json(mapOf("error" to it), 400) }
                    app.map.onMain { StorageUi.revision++ }
                    val run = if (r.query.keys.any { it in Storage.BUDGET_KEYS }) mapOf("budgetRun" to Storage.lastBudgetRun) else emptyMap()
                    Response.json(Storage.json(app) + run)
                }
                "POST" to "/storage/clear" -> if (r.query["store"] == Storage.UNUSED) { // T576
                    val u = io.github.jasondorjeshort.dystopo.app.areas.Areas.unusedMaps()
                    Response.json(linkedMapOf("counted" to (u?.bytes ?: 0L), "line" to u?.let { Storage.clearUnused(it) }, "cleared" to u?.let { Storage.lastClear }))
                } else Response.json(Storage.clear(app, r.query["store"] ?: ""))
                "POST" to "/storage/ui" -> {
                    val open = r.query["open"] != "0"
                    val custom = r.query["custom"] == "1"
                    app.map.onMain { StorageUi.visible = open; StorageUi.custom = custom }
                    if (open && r.query["unused"] == "1") { // T576: its question asked, after the screen's own opening
                        Thread.sleep(500)
                        val u = io.github.jasondorjeshort.dystopo.app.areas.Areas.unusedMaps()
                        app.map.onMain { StorageUi.unused = u }
                    }
                    Response.json(mapOf("open" to open, "custom" to custom))
                }
                else -> Response.notFound()
            }
        } catch (e: IllegalArgumentException) {
            Response.json(mapOf("error" to e.message), 400)
        }
    }
}
