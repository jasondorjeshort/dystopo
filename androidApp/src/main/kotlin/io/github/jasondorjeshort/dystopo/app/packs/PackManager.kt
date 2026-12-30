package io.github.jasondorjeshort.dystopo.app.packs

import android.util.Log
import io.github.jasondorjeshort.dystopo.app.DystopoApp
import io.github.jasondorjeshort.dystopo.app.FileRangeSource
import io.github.jasondorjeshort.dystopo.app.PackFiles
import io.github.jasondorjeshort.dystopo.app.PackSet
import io.github.jasondorjeshort.dystopo.app.blocks.PackMigration
import io.github.jasondorjeshort.dystopo.app.gunzip
import io.github.jasondorjeshort.dystopo.app.storage.ReplaceFile
import io.github.jasondorjeshort.dystopo.packs.PackArchiveInfo
import io.github.jasondorjeshort.dystopo.packs.PackBounds
import io.github.jasondorjeshort.dystopo.packs.PackInfo
import io.github.jasondorjeshort.dystopo.packs.PackNames
import io.github.jasondorjeshort.dystopo.pmtiles.Compression
import io.github.jasondorjeshort.dystopo.pmtiles.PmtilesReader
import io.github.jasondorjeshort.dystopo.app.search.PlaceSearch
import io.github.jasondorjeshort.dystopo.search.SearchIndex
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * The region packs on the device: lists them (name, bounds, zooms, size, attribution from the PMTiles
 * headers and metadata), chooses the primary one (moves the camera to it), deletes them, and owns the
 * [PackDownloader] that adds new ones.
 *
 * T41: every usable pack is on the map at once ([PackSet]); "active" in `/packs` is the primary pack
 * (where the map starts, a tie-breaker in tile precedence), `inUse` lists every pack the map draws from.
 * A finished download joins them without displacing the primary pack.
 */
class PackManager private constructor(private val app: DystopoApp) {
    /** Where downloads land (the internal files dir; pushed packs may also sit in the external one). */
    val packsDir: File = File(app.filesDir, PackSet.PACKS_DIR).apply { mkdirs() }
    val downloads = PackDownloader(this, packsDir)
    /** T53: the server's pack catalog, installed-pack hashes, downloads and updates from it. */
    val catalogClient = PackCatalogClient(this, packsDir)

    private class Cached(val size: Long, val mtime: Long, val info: PackArchiveInfo?, val error: String?)
    private val archiveCache = ConcurrentHashMap<String, Cached>()

    private fun roots() = app.packRoots()

    fun catalog(): List<PackFiles> = PackSet.catalog(roots())

    // T587
    /** The packs as [PackMigration] takes them. The name on the row is that of the newest record. */
    internal fun toMove(): List<PackMigration.Found> {
        val records = io.github.jasondorjeshort.dystopo.app.areas.Areas.all().filter { it.pack != null && it.opaque == null }
        return list().map { l ->
            val r = records.filter { it.pack == l.info.name }.maxByOrNull { it.createdAt }
            PackMigration.Found(
                l.info.name, r?.name ?: l.info.name, r?.createdAt ?: l.files.files.maxOf { it.lastModified() },
                listOfNotNull(
                    l.files.dem?.let { f -> l.info.dem?.let { incoming(f, it, io.github.jasondorjeshort.dystopo.areas.BlockLayer.ELEVATION) } },
                    l.files.vector?.let { f -> l.info.vector?.let { incoming(f, it, io.github.jasondorjeshort.dystopo.areas.BlockLayer.MAP) } },
                ),
                unusable = l.errors.firstOrNull(),
            )
        }
    }

    private fun incoming(f: File, i: PackArchiveInfo, layer: io.github.jasondorjeshort.dystopo.areas.BlockLayer) = FileAreas.Incoming(
        f.absoluteFile, layer, f.name, f.name, i.bounds, i.minZoom, i.maxZoom, i.attribution, f.lastModified(),
        if (layer == io.github.jasondorjeshort.dystopo.areas.BlockLayer.MAP) mapDateOf(f) else null,
    )

    /** Whether a download of the pack [name] runs, waits or failed: it may still change its files. */
    internal fun isBusy(name: String): Boolean = downloads.job(name)?.let { it.state != "done" && it.state != "cancelled" } == true

    /** [act] while nobody installs, updates or deletes a pack. */
    @Synchronized
    internal fun <T> alone(act: () -> T): T = act()

    /**
     * Before a pack is an area: the primary one stays it, also where it was never chosen by hand.
     */
    internal fun keepPrimary() {
        if (PackSet.storedActive(roots()) == null) activeName()?.takeIf { n -> catalog().any { it.name == n } }?.let { PackSet.storeActive(roots(), it) }
    }

    internal fun forgetOff(name: String) = PackSet.storeOff(roots(), name, false)
    // end T587

    /** The name of the primary pack, or null. */
    fun activeName(): String? = app.tiles.packs.name

    /** T41: every pack the map draws from now. */
    fun inUse(): List<String> = app.tiles.packs.regions.map { it.name }

    /** T342: the maps on the phone that are off ("Use on this phone" off): kept, listed, counted, read by nothing. */
    fun offNames(): Set<String> = PackSet.offNames(roots())

    /**
     * T342: turns map [name] on or off for this phone, without a restart: the state goes on every area record naming it (T444c: and
     * on its want) and in the list beside the primary ([PackSet.storeOff]); turning on clears both. The packs are opened again ([DystopoApp.reload]),
     * so the tile server, the terrain reads, search and routing stop or start reading it. The stored primary is left alone.
     */
    @Synchronized
    fun setOff(name: String, off: Boolean): Map<String, Any?> {
        find(name) ?: throw NoSuchElementException("no map '$name'")
        val records = io.github.jasondorjeshort.dystopo.app.areas.Areas.setPackOff(name, off)
        PackSet.storeOff(roots(), name, off) // T444c (spec §3): every off map listed, so it stays off in an older build too
        val was = name in inUse()
        if (was == off) app.reload()
        Log.i(TAG, "map $name ${if (off) "off" else "on"} (records $records)")
        return linkedMapOf("name" to name, "off" to off, "records" to records, "listed" to (name in PackSet.storedOff(roots())), "offNames" to offNames().sorted(), "active" to activeName(), "inUse" to inUse())
    }

    /** Header and metadata of one archive, cached by path, size and mtime. Errors are reported, not thrown. */
    private fun archive(file: File?): Cached? {
        file ?: return null
        val size = file.length()
        val mtime = file.lastModified()
        archiveCache[file.path]?.takeIf { it.size == size && it.mtime == mtime }?.let { return it }
        val c = try {
            FileRangeSource(file).use { src ->
                Cached(size, mtime, PackArchiveInfo.read(file.name, size, PmtilesReader.open(src, mapOf(Compression.GZIP to gunzip))), null)
            }
        } catch (e: Exception) {
            Cached(size, mtime, null, "${file.name}: ${e.message ?: e.javaClass.simpleName}")
        }
        archiveCache[file.path] = c
        return c
    }

    /** One pack with any read errors. */
    class Listed(val info: PackInfo, val files: PackFiles, val errors: List<String>) {
        fun json(active: Boolean): Map<String, Any?> =
            info.json(active) + mapOf("files" to files.files.map { it.path }, "errors" to errors.ifEmpty { null })
    }

    fun list(): List<Listed> = catalog().map { files ->
        val d = archive(files.dem)
        val v = archive(files.vector)
        Listed(PackInfo(files.name, d?.info, v?.info), files, listOfNotNull(d?.error, v?.error))
    }.also { listed -> runCatching { io.github.jasondorjeshort.dystopo.app.areas.Areas.packsListed(listed) } } // T444c: the reconcile (a file gets a want)

    fun find(name: String): Listed? = list().firstOrNull { it.info.name == name }

    fun json(): Map<String, Any?> {
        val active = activeName()
        val used = inUse().toSet()
        val off = offNames()
        val packs = list()
        return linkedMapOf(
            "active" to active,
            "inUse" to app.tiles.packs.json(), // T41: in precedence order, with profile and ranks
            "dir" to packsDir.path,
            "roots" to roots().map { File(it, PackSet.PACKS_DIR).path },
            "count" to packs.size,
            "packs" to packs.map { it.json(it.info.name == active) + mapOf("inUse" to (it.info.name in used), "off" to (it.info.name in off)) }, // T342: off
            "downloads" to downloads.activeCount(),
            "search" to io.github.jasondorjeshort.dystopo.app.search.PlaceSearch.json(app), // T39, T41: every pack's search index (build progress)
            "routing" to io.github.jasondorjeshort.dystopo.app.routing.RoutePlanner.json(app), // T45: active pack trail graph (build progress)
        )
    }

    /**
     * Makes [name] the primary pack: stores the choice, reopens the packs and the style (the other packs stay
     * on the map), and (when the map is up and [moveCamera]) fits the camera to the pack's bounds.
     *
     * T144: never waits for the UI thread: [DystopoApp.reload] opens and closes off it and posts the style, and [jumpTo]
     * posts the camera move; the returned `camera` is the one asked for. The lock here orders pack changes among
     * workers; the UI thread never takes it.
     */
    @Synchronized
    fun activate(name: String, moveCamera: Boolean = true): Map<String, Any?> {
        val pack = find(name) ?: throw NoSuchElementException("no map '$name'")
        require(pack.info.usable) { "the map '$name' is not usable (no DEM, or an archive is incomplete): ${pack.errors}" }
        val previous = activeName()
        PackSet.storeActive(roots(), name)
        app.reload()
        // No contour cache clear (T33): the cache directory is keyed on the DEM pack identity (T26), so another
        // pack never sees these tiles, and clearing here deleted the tiles the new service's warm-up had just made.
        val camera = if (moveCamera) pack.info.bounds?.let { jumpTo(it, activated = name) } else null
        Log.i(TAG, "activated pack $name (was $previous)")
        return linkedMapOf("active" to activeName(), "previous" to previous, "camera" to camera, "pack" to pack.json(true))
    }

    /**
     * Moves the camera to show [b], if the map is up. Returns the camera asked for, or null. T144: the move is posted to
     * the UI thread (after a style swap posted before it), not awaited; the view's size is read from its fields.
     *
     * T162: with [activated] (the pack just made primary) this is the pack's view of the open view (`OpenView`): its
     * activation time is stored (`PackView`) and the camera's rest there is not saved as the user's view.
     */
    fun jumpTo(b: PackBounds, activated: String? = null): Map<String, Any?>? {
        val view = app.map.mapView ?: return null
        return try {
            val w = view.width
            val h = view.height
            val density = view.resources.displayMetrics.density
            val zoom = (if (w > 0 && h > 0) b.fitZoom(w / density.toDouble(), h / density.toDouble(), 512.0, 24.0) else 10.0).coerceIn(3.0, 16.0)
            if (activated != null) io.github.jasondorjeshort.dystopo.app.PackView.activated(activated) // T162
            main.post {
                runCatching {
                    app.map.setCamera(b.centerLat, b.centerLon, zoom, 0.0, 0.0)
                    if (activated != null) app.map.placedByApp(b.centerLat, b.centerLon, zoom) // T162
                }.onFailure { Log.w(TAG, "camera jump failed", it) }
            }
            linkedMapOf("lat" to b.centerLat, "lon" to b.centerLon, "zoom" to zoom, "bearing" to 0.0, "tilt" to 0.0, "posted" to true)
        } catch (e: Exception) {
            Log.w(TAG, "camera jump failed", e)
            null
        }
    }

    private val main by lazy { android.os.Handler(android.os.Looper.getMainLooper()) }

    /**
     * Deletes a pack's files (and cancels its download), its search index and its contour tiles. When it was
     * the primary pack, another one becomes primary. The map closes the pack before its files go.
     */
    @Synchronized
    fun delete(name: String): Map<String, Any?> {
        require(PackNames.isValidName(name)) { "invalid map name '$name'" }
        val cancelled = downloads.cancel(name)
        val pack = catalog().firstOrNull { it.name == name }
        if (pack == null && !cancelled) throw NoSuchElementException("no map '$name'")
        val wasActive = activeName() == name
        val wasInUse = name in inUse()
        val files = pack?.files.orEmpty()
        if (wasActive) {
            // Point the selection elsewhere first, so the reload below picks another primary pack.
            val next = list().map { it.info }.firstOrNull { it.name != name && it.usable }?.name
            if (next != null) PackSet.storeActive(roots(), next) else File(packsDir, PackSet.ACTIVE_FILE).delete()
        }
        // T573a: the areas beside it go by their blocks from now on. Before its files go: a mark too many says what is so.
        val ground = pack?.let { p -> list().firstOrNull { it.info.name == p.name }?.info?.let { listOfNotNull(it.dem?.bounds, it.vector?.bounds) } }.orEmpty()
        ground.forEach { io.github.jasondorjeshort.dystopo.app.areas.Areas.mapGoes(it) }
        // T41: close it first (the map keeps every other pack), then delete.
        if (wasInUse) app.reload(skip = setOf(name))
        // T41: the search index next to the vector archive goes too (T39 left it behind).
        val index = pack?.vector?.let { v -> File(v.absoluteFile.parentFile, SearchIndex.fileNameFor(v.name)) }
        val graphs = pack?.vector?.let(io.github.jasondorjeshort.dystopo.app.routing.RoutePlanner::graphFiles).orEmpty() // T49: its routing graph too
        val deleted = (files + listOfNotNull(index?.takeIf { it.isFile }) + graphs).distinct().filter { it.delete() }.map { it.name } // T189: graphs has the .part and .tmp
        PlaceSearch.forget(name)
        ShippedGraphs.forget(name) // T189
        catalogClient.forget(name) // T53: its recorded content hashes
        PackSet.storeOff(roots(), name, false) // T342: a map of that name downloaded again starts on
        io.github.jasondorjeshort.dystopo.app.routing.RoutePlanner.forget(name) // T49
        // T41: and its contour tiles (no DEM file on the device has that identity any more).
        app.collectContourGarbage()
        if (wasActive) app.tiles.packs.dem?.header?.let { h -> jumpTo(PackBounds.of(h), activated = activeName()) } // T162: the next primary's view
        files.forEach { archiveCache.remove(it.path) }
        return linkedMapOf(
            "deleted" to deleted, "downloadCancelled" to cancelled, "wasActive" to wasActive, "wasInUse" to wasInUse,
            "active" to activeName(), "inUse" to inUse(),
        )
    }

    /**
     * Called by the downloader when a pack's files are complete: the pack joins the map (T41: the primary
     * pack stays; the new one becomes primary only when there is none), and with [show] the camera moves to it.
     */
    internal fun onDownloaded(name: String, show: Boolean) {
        // T41: a downloaded pack comes with the label glyphs and marker sprites (from the server, when one is set).
        io.github.jasondorjeshort.dystopo.app.online.OnlineService.get(app).fetcher?.server?.let { s ->
            runCatching { io.github.jasondorjeshort.dystopo.app.online.OnlineService.get(app).installAssets(s) }
        }
        try {
            // T65: a vector-only pack cannot be primary (it has no terrain); it joins the map like any other pack.
            if (activeName() == null && find(name)?.info?.usable == true) {
                activate(name, moveCamera = show)
                return
            }
            app.reload()
            if (show) find(name)?.info?.bounds?.let { jumpTo(it) }
            Log.i(TAG, "downloaded pack $name is on the map (primary stays ${activeName()})")
        } catch (e: Exception) {
            Log.w(TAG, "opening downloaded pack $name failed", e)
        }
    }

    /**
     * T53: swaps verified update files in for pack [name]: closes the pack (the map keeps the others), renames
     * each `(part, target)` in [swaps], deletes the old copies they replace (another root, or a `-osm` name)
     * and the archives of [removed] roles, which the server's pack no longer has. [onUpdated] reopens it.
     * T592: the renames go over the old files and the deletes come last ([ReplaceFile]): stopped anywhere, each archive is the
     * old one or the new one, whole, and the job resumes at the next start; on a failure the pack is reopened as it stands.
     */
    @Synchronized
    internal fun installUpdate(name: String, swaps: List<Pair<File, File>>, removed: List<io.github.jasondorjeshort.dystopo.packs.PackRole>) {
        if (MapFiles.files.holdsPack(name)) throw java.io.IOException("the map '$name' is an area on this phone") // T587: it became one while this was fetched
        val old = catalog().firstOrNull { it.name == name }
        val open = name in inUse()
        if (open) app.reload(skip = setOf(name))
        try {
            ReplaceFile.replaceAll(swaps.map { (part, target) -> ReplaceFile.Swap(part, target) })
        } catch (e: java.io.IOException) {
            if (open) app.reload()
            throw e
        }
        swaps.forEach { (_, target) -> archiveCache.remove(target.path) }
        val targets = swaps.map { it.second.absolutePath }.toSet()
        val replaced = swaps.mapNotNull { (_, t) -> io.github.jasondorjeshort.dystopo.packs.PackNames.parse(t.name)?.role }.toSet() + removed
        for (role in replaced) {
            val f = (if (role == io.github.jasondorjeshort.dystopo.packs.PackRole.DEM) old?.dem else old?.vector) ?: continue
            if (f.absolutePath !in targets && f.delete()) {
                archiveCache.remove(f.path)
                Log.i(TAG, "update of $name replaced ${f.path}")
            }
        }
    }

    /** T53: an update of [name] is installed: reopen the packs (search and contours follow the new files). */
    internal fun onUpdated(name: String) {
        try {
            PlaceSearch.forget(name)
            app.reload()
            app.collectContourGarbage()
            Log.i(TAG, "updated pack $name is on the map")
        } catch (e: Exception) {
            Log.w(TAG, "reopening updated pack $name failed", e)
        }
    }

    // ---- T79: importing pack files picked on the phone ----

    /** One file to import: its display name (the role and pack name come from it when it follows [PackNames]), size and date if known, and its bytes. */
    class ImportSource(val displayName: String, val size: Long?, val modified: Long? = null, val open: () -> java.io.InputStream)

    /** The import running or last finished (`GET /packs/import`, the first-run card and the pack list show it). */
    @Volatile var importState: Map<String, Any?> = linkedMapOf("state" to "idle")
        private set
    private val importParts = ImportParts(packsDir).also { p -> Thread({ p.clearLeft() }, "import-leftovers").apply { isDaemon = true }.start() } // T593
    private val importing = java.util.concurrent.atomic.AtomicBoolean(false)
    val importRunning: Boolean get() = importing.get()

    /**
     * T79: imports a pack from files on the phone (the system file picker, or paths in debug builds): a
     * `<name>-dem.pmtiles` and optionally a `<name>-outdoors.pmtiles`. Each file is copied into the packs
     * directory as a part file and validated like a download (a PMTiles v3 archive whose header's sections
     * all fit in the file; T29's check), its role taken from the name and checked against the tile type
     * (raster = terrain, MVT = map); a file named otherwise gets its role from the tile type. Then the pack
     * joins the map like a finished download ([onDownloaded]: primary when there is none, camera moved to
     * it). A pack of the same name is replaced. Nothing is installed when any file fails its check. Blocks; returns
     * the result, also kept in [importState].
     *
     * T592: the terrain file is renamed over the old one, then the map file, and an archive they replace under another name is
     * deleted only after both ([ReplaceFile]). Stopped or failed before the first rename the old map is whole; between the two
     * it is the new terrain with the old map file; after them the new map (an old archive of another name may be left beside
     * it). Terrain alone keeps the map file the pack had: `vectorKept` in the result names it.
     *
     * T189 (ADR 0049's B): a third file, the pack's routing graph (`<name>-outdoors-graph.idx`, as `devtool route` or a
     * server writes it; recognised by its `DYSG` header), may come along: when it opens as a graph this build reads and
     * names the imported archives' fingerprints it is installed beside the vector archive and the planner opens it with
     * no build; otherwise it is left out with the reason (`graph` in the result) and the phone builds its own, never
     * refusing the pack.
     */
    fun importFiles(sources: List<ImportSource>, name: String? = null): Map<String, Any?> = receive(sources, name, ::installPack)

    /** The files of one import, copied beside the packs and checked. */
    private class Received(val packName: String, val dem: Picked, val vector: Picked?, val graphPart: File?, val graphName: String?, val bytes: Long) {
        val picked get() = listOfNotNull(dem, vector)
    }

    /** Copies [sources] to part files and checks them, then [install]; the parts it leaves are deleted. One at a time. */
    private fun receive(sources: List<ImportSource>, name: String?, install: (Received) -> Map<String, Any?>): Map<String, Any?> {
        if (!importing.compareAndSet(false, true)) throw IllegalStateException("an import is already running")
        val started = System.currentTimeMillis()
        val parts = ArrayList<File>()
        val progress = java.util.concurrent.atomic.AtomicLong()
        val total = sources.sumOf { it.size ?: 0L }
        fun state(s: String, extra: Map<String, Any?> = emptyMap()) {
            importState = linkedMapOf<String, Any?>("state" to s, "files" to sources.map { it.displayName }, "bytesDone" to progress.get(),
                "bytesTotal" to total.takeIf { it > 0 }, "elapsedMs" to System.currentTimeMillis() - started) + extra
        }
        try {
            require(sources.isNotEmpty()) { "no files chosen" }
            require(sources.size <= 3) { "choose one <name>-dem.pmtiles, at most one <name>-outdoors.pmtiles and its <name>-outdoors-graph.idx (got ${sources.size} files)" }
            state("copying")
            var graphPart: File? = null
            var graphName: String? = null
            val picked = sources.mapIndexedNotNull { i, src ->
                val part = importParts.next(i)
                parts += part
                src.open().use { input ->
                    java.io.FileOutputStream(part).use { out ->
                        val buf = ByteArray(256 * 1024)
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                            progress.addAndGet(n.toLong())
                            if (progress.get() % (4L shl 20) < n) state("copying")
                        }
                        out.fd.sync() // T592: here, before the old map is closed for the swap
                    }
                }
                state("verifying")
                // T189: the routing graph that may come with the archives (by its header, whatever its name).
                if (isGraphFile(part)) {
                    require(graphPart == null) { "two routing graphs: ${graphName}, ${src.displayName}" }
                    graphPart = part
                    graphName = src.displayName
                    return@mapIndexedNotNull null
                }
                val info = try {
                    FileRangeSource(part).use { s -> PackArchiveInfo.read(src.displayName, part.length(), PmtilesReader.open(s, mapOf(Compression.GZIP to gunzip))) }
                } catch (e: Exception) {
                    throw IllegalArgumentException("${src.displayName}: not a PMTiles archive (${e.message ?: e.javaClass.simpleName})")
                }
                require(info.complete) { "${src.displayName}: ${part.length()} bytes, but its header needs ${info.expectedBytes} (an incomplete copy?). Nothing was added; the file stays as it is" }
                val role = importRole(src.displayName, info.tileType)
                Picked(src.displayName, part, role, PackNames.parse(src.displayName)?.pack, info, src.modified)
            }
            val roles = picked.groupBy { it.role }
            roles.forEach { (role, files) -> require(files.size == 1) { "two ${role.label} archives: ${files.joinToString { it.displayName }}" } }
            val dem = roles[io.github.jasondorjeshort.dystopo.packs.PackRole.DEM]?.single()
                ?: throw IllegalArgumentException("no terrain file: choose the <name>-dem.pmtiles file (and optionally <name>-outdoors.pmtiles)")
            val vector = roles[io.github.jasondorjeshort.dystopo.packs.PackRole.VECTOR]?.single()
            val names = picked.mapNotNull { it.packName }.distinct()
            require(names.size <= 1) { "the files belong to different maps: ${names.joinToString()}" }
            val packName = name?.trim()?.ifEmpty { null } ?: names.firstOrNull() ?: importName(dem.displayName)
            require(PackNames.isValidName(packName)) { "invalid map name '$packName'" }
            val result = install(Received(packName, dem, vector, graphPart, graphName, progress.get()))
            state("done", result)
            Log.i(TAG, "imported $packName (${sources.size} files, ${progress.get()} bytes)")
            return result
        } catch (e: Exception) {
            Log.w(TAG, "pack import failed", e)
            state("failed", mapOf("error" to (e.message ?: e.javaClass.simpleName)))
            throw e
        } finally {
            parts.forEach { if (it.isFile) it.delete() }
            importing.set(false)
        }
    }

    /** The end of [importFiles]: the pack in place of the one of its name. */
    private fun installPack(r: Received): Map<String, Any?> {
        val packName = r.packName
        val dem = r.dem
        val vector = r.vector
        check(!MapFiles.files.holdsPack(packName)) { "the map '$packName' is an area on this phone; give this one another name" } // T587
        // Same name: close it, then the new files replace its archives (a vector archive it had stays unless replaced).
        var vectorKept: File? = null
        synchronized(this) {
            val open = packName in inUse()
            if (open) app.reload(skip = setOf(packName))
            val old = catalog().firstOrNull { it.name == packName }
            if (vector == null) vectorKept = old?.vector
            val swaps = listOfNotNull(dem to old?.dem, vector?.let { it to old?.vector }).map { (p, previous) ->
                ReplaceFile.Swap(p.part, File(packsDir, PackNames.fileName(packName, p.role)), previous)
            }
            val failure = try {
                ReplaceFile.replaceAll(swaps)
                null
            } catch (e: java.io.IOException) {
                e
            }
            val terrainIn = !dem.part.isFile // renamed first: only the map file can have failed after it
            if (terrainIn) {
                swaps.forEach { archiveCache.remove(it.target.path) }
                PlaceSearch.forget(packName)
                catalogClient.forget(packName) // hashed again in the background like any pack that arrived another way
            }
            if (failure != null) {
                if (open || terrainIn) app.reload() // the map closed above back on the screen, as its files now stand
                if (!terrainIn) throw failure
                val map = if (old?.vector != null) "the old map file is kept" else "there is no map file"
                throw java.io.IOException("${swaps.last().target.name} could not be saved; the new terrain file is in place and $map", failure)
            }
        }
        // T189: the graph, when it names these archives; beside the vector archive the import just installed.
        val graph = r.graphPart?.let { gp -> installImportedGraph(packName, gp, r.graphName!!) }
        onDownloaded(packName, show = true)
        val result = linkedMapOf<String, Any?>(
            "name" to packName, "dem" to dem.json(), "vector" to vector?.json(), "vectorKept" to vectorKept?.name, "graph" to graph,
            "active" to activeName(), "inUse" to inUse(), "bytes" to r.bytes,
            "labels" to (app.tiles.packs.glyphDir != null || io.github.jasondorjeshort.dystopo.app.AppSettings.server.isNotEmpty()), // glyphs on the device or from the server
        )
        return result
    }

    /**
     * T585: the files the user opened become an area of its own ([FileAreas]): copied and checked as [importFiles] does, recorded, on the map from the
     * copy at once, then unpacked by [MapFiles]. No map or area is replaced: the same files again are the same area, others of the same name get a number.
     */
    fun importArea(sources: List<ImportSource>, name: String? = null): Map<String, Any?> = receive(sources, name) { r ->
        val fingerprints = r.vector?.let { PackDownloader.fingerprint(it.part) to PackDownloader.fingerprint(r.dem.part) }
        val target = r.vector?.let { io.github.jasondorjeshort.dystopo.routing.RoutingGraph.fileNameFor(PackNames.fileName(r.packName, it.role)) }
        val why = r.graphPart?.let { if (fingerprints == null) "the map has no vector archive" else graphMismatch(it, r.graphName!!, fingerprints.first, fingerprints.second) }
        val added = MapFiles.files.add(
            r.picked.map { p ->
                val i = p.info
                FileAreas.Incoming(
                    p.part, if (p === r.dem) io.github.jasondorjeshort.dystopo.areas.BlockLayer.ELEVATION else io.github.jasondorjeshort.dystopo.areas.BlockLayer.MAP,
                    p.displayName, PackNames.fileName(r.packName, p.role), i.bounds, i.minZoom, i.maxZoom, i.attribution, p.modified,
                    if (p === r.dem) null else mapDateOf(p.part),
                )
            },
            r.packName, r.graphPart?.takeIf { why == null }?.let { it to target!! },
            taken = catalog().map { it.name }.toSet() + io.github.jasondorjeshort.dystopo.app.areas.Areas.all().mapNotNull { it.name },
        )
        val online = io.github.jasondorjeshort.dystopo.app.online.OnlineService.get(app)
        online.fetcher?.server?.let { s -> runCatching { online.installAssets(s) } } // the label fonts and marks, as [onDownloaded]
        jumpTo(added.area.box)
        MapFiles.wake()
        linkedMapOf(
            "name" to added.area.name, "area" to added.area.id, "again" to added.again, "map" to added.area.mount, "dem" to r.dem.json(), "vector" to r.vector?.json(),
            "graph" to r.graphPart?.let { linkedMapOf("installed" to (why == null), "file" to (if (why == null) target else r.graphName), "reason" to why) },
            "active" to activeName(), "inUse" to inUse(), "bytes" to r.bytes,
            "labels" to (app.tiles.packs.glyphDir != null || io.github.jasondorjeshort.dystopo.app.AppSettings.server.isNotEmpty()),
        )
    }

    /** When the map in [file] was made, where its metadata says it. */
    private fun mapDateOf(file: File): Long? = runCatching {
        FileRangeSource(file).use { s -> io.github.jasondorjeshort.dystopo.packs.PackPrecedence.dataMs(PmtilesReader.open(s, mapOf(Compression.GZIP to gunzip)).metadata()) }
    }.getOrNull()

    /** Why the routing graph [part] is not of the map file and the terrain file with these fingerprints; null: it is. */
    private fun graphMismatch(part: File, displayName: String, vector: String, dem: String): String? =
        try {
            val a = FileRangeSource(part).use { src -> io.github.jasondorjeshort.dystopo.routing.GraphTileFile.open { o, l -> src.read(o, l) } }
            val shown = io.github.jasondorjeshort.dystopo.packs.DerivedFile.graph(displayName, displayName, part.length(), "0".repeat(64), a.source.fingerprint, a.source.demFingerprint, tileZoom = a.tileZoom)
            io.github.jasondorjeshort.dystopo.packs.ShippedGraph.mismatch(shown, vector, dem)
        } catch (e: Exception) {
            e.message ?: e.javaClass.simpleName
        }

    /**
     * T189: installs an imported routing graph [part] for pack [packName] when it opens as a graph this build reads and its
     * fingerprints are the installed archives'; else deletes it. Returns what happened (`installed`, `file`, `reason`).
     */
    private fun installImportedGraph(packName: String, part: File, displayName: String): Map<String, Any?> {
        val pack = catalog().firstOrNull { it.name == packName }
        val vector = pack?.vector ?: return linkedMapOf<String, Any?>("installed" to false, "file" to displayName, "reason" to "the map has no vector archive").also { part.delete() }
        val why = graphMismatch(part, displayName, PackDownloader.fingerprint(vector), pack.dem?.let { PackDownloader.fingerprint(it) }.orEmpty())
        if (why != null) {
            part.delete()
            Log.i(TAG, "imported graph $displayName left out: $why")
            return linkedMapOf("installed" to false, "file" to displayName, "reason" to why)
        }
        val target = File(vector.absoluteFile.parentFile, io.github.jasondorjeshort.dystopo.routing.RoutingGraph.fileNameFor(vector.name))
        try {
            ReplaceFile.replace(part, target) // T592: a graph already there stays when this fails; the planner checks which archives it names
        } catch (e: java.io.IOException) {
            part.delete()
            return linkedMapOf("installed" to false, "file" to displayName, "reason" to e.message)
        }
        io.github.jasondorjeshort.dystopo.app.routing.RoutePlanner.forget(packName)
        return linkedMapOf("installed" to true, "file" to target.name, "bytes" to target.length())
    }

    private class Picked(val displayName: String, val part: File, val role: io.github.jasondorjeshort.dystopo.packs.PackRole, val packName: String?, val info: PackArchiveInfo, val modified: Long?) {
        fun json() = linkedMapOf("file" to displayName, "tileType" to info.tileType, "minZoom" to info.minZoom, "maxZoom" to info.maxZoom, "bytes" to info.bytes)
    }

    companion object {
        const val TAG = "DystopoPacks"

        /** T189: whether [f] starts like a routing graph file (`DYSG`), rather than a PMTiles archive. */
        fun isGraphFile(f: File): Boolean = runCatching {
            f.inputStream().use { val b = ByteArray(4); it.read(b) == 4 && b.contentEquals(byteArrayOf(0x44, 0x59, 0x53, 0x47)) }
        }.getOrDefault(false)

        /**
         * T79: an imported file's role: the name's (`-dem`, `-outdoors`, `-osm`) when it has one, which must agree
         * with the tile type; else the tile type's (raster = terrain, `mvt` = map).
         */
        fun importRole(displayName: String, tileType: String): io.github.jasondorjeshort.dystopo.packs.PackRole {
            val byType = when (tileType) {
                "mvt" -> io.github.jasondorjeshort.dystopo.packs.PackRole.VECTOR
                "png", "webp", "jpeg" -> io.github.jasondorjeshort.dystopo.packs.PackRole.DEM
                else -> null
            }
            val byName = PackNames.parse(displayName)?.role
            if (byName != null && byType != null && byName != byType) {
                throw IllegalArgumentException("$displayName: the name says ${byName.label} but it holds $tileType tiles")
            }
            return byName ?: byType ?: throw IllegalArgumentException("$displayName: unknown tile type '$tileType' (want terrain PNG tiles or map MVT tiles)")
        }

        /** T79: a pack name for a file whose name does not follow [PackNames]: its stem made file-name safe. */
        fun importName(displayName: String): String {
            val stem = displayName.substringAfterLast('/').removeSuffix(".pmtiles").removeSuffix("-dem").removeSuffix("-outdoors").removeSuffix("-osm")
            val safe = stem.replace(Regex("[^A-Za-z0-9._-]+"), "-").replace(Regex("\\.{2,}"), ".").trim('-', '.', '_').take(64)
            return safe.takeIf { PackNames.isValidName(it) } ?: "imported"
        }

        /**
         * T266 (ADR 0061): built once by the launch's `downloads` stage ([create], from `DystopoApp.onCreate`) and read here from
         * its slot, with the slot's rules (a failed check on the main thread before it is built, in debug builds).
         */
        fun get(@Suppress("UNUSED_PARAMETER") app: DystopoApp = DystopoApp.instance): PackManager =
            slot.value ?: slot.get(io.github.jasondorjeshort.dystopo.app.tracking.Tracking.WAIT_MS) { caller() }

        private val slot by lazy { io.github.jasondorjeshort.dystopo.app.launch.AppLaunch.slot<PackManager>(io.github.jasondorjeshort.dystopo.launch.Launch.DOWNLOADS) }

        /** The `downloads` stage's body: the one constructor (T266). */
        fun create(app: DystopoApp): PackManager = PackManager(app)

        private fun caller(): String = Throwable().stackTrace.firstOrNull {
            !it.className.startsWith(PackManager::class.java.name) && !it.className.startsWith("io.github.jasondorjeshort.dystopo.app.launch.")
        }?.let { "${it.className.substringAfterLast('.')}.${it.methodName}(${it.fileName}:${it.lineNumber})" } ?: "unknown"
    }
}
