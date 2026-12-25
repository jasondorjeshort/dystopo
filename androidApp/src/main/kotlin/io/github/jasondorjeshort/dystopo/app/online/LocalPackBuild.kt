package io.github.jasondorjeshort.dystopo.app.online

import io.github.jasondorjeshort.dystopo.app.TileService
import io.github.jasondorjeshort.dystopo.areas.AreaLimit
import io.github.jasondorjeshort.dystopo.dem.TileWindows
import io.github.jasondorjeshort.dystopo.geo.WebMercator
import io.github.jasondorjeshort.dystopo.packs.OsmPackMetadata
import io.github.jasondorjeshort.dystopo.packs.OsmPackWriter
import io.github.jasondorjeshort.dystopo.packs.PackBounds
import io.github.jasondorjeshort.dystopo.packs.PackNames
import io.github.jasondorjeshort.dystopo.packs.PackPrecedence
import io.github.jasondorjeshort.dystopo.packs.PackRole
import io.github.jasondorjeshort.dystopo.pmtiles.ByteSink
import io.github.jasondorjeshort.dystopo.pmtiles.MiniJson
import io.github.jasondorjeshort.dystopo.pmtiles.PmtilesWriter
import io.github.jasondorjeshort.dystopo.pmtiles.TileType
import io.github.jasondorjeshort.dystopo.sources.SourceRegistry
import io.github.jasondorjeshort.dystopo.app.storage.FileTrees
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.GZIPOutputStream
import kotlin.math.floor

/**
 * T80: "Download the map around me" with no server. The phone makes the region pack itself: DEM tiles from
 * [DEM_MIN_ZOOM] to [DirectSources.maxZoom] (deeper ones are synthesized from the pack, as for any pack) rendered by
 * [DirectSources] from `best`, and OpenMapTiles vector tiles from OpenFreeMap up to z14, both read through
 * [fetcher] so tiles already on screen come from the online cache. The result is `<name>-dem.pmtiles` and
 * `<name>-outdoors.pmtiles` (OpenMapTiles profile, said so in the metadata, as server-built OpenFreeMap packs)
 * with the provenance and attribution of what went in; [RegionDownload] installs them like imported files, so
 * the area is pinned (packs are never evicted) and works offline. This is the box case of an area of
 * interest (design principle 4) until T75's manifests land.
 *
 * T369: the vector tiles it fetches from the public source (not those found in the cache) are counted; at the source's 50 MB a
 * download ([AreaLimit.DIRECT_MAX_BYTES]) it fetches no more and the build fails with the cap's sentence ([CapReached]): the
 * tiles fetched stay in the online cache, no archive of part of the box is written. The 3,000 tiles are [RegionDownload.start]'s.
 *
 * T404 (the owner, 2026-11-29: "a map in seconds, then sharpening"): [run] renders the elevation only to the view's first
 * level ([DirectSources.viewFirstZoom]), so the pack is written and installed in seconds; then [sharpenInstalled], on a
 * thread of its own, renders the box's elevation to the download's depth ([DirectSources.downloadMaxZoom], z14), writes the
 * DEM archive again with every level and puts it in place of the coarse one, and the maps are opened again once (one style
 * load). A sharpening cancelled, killed or short of a tile keeps the coarse archive (nothing half-made is installed); it is
 * exempt from the session's data limit like an area download ([DirectSources.exempt], T152).
 */
class LocalPackBuild(
    private val direct: DirectSources,
    private val fetcher: OnlineFetcher,
    cacheDir: File,
    val name: String,
    private val box: PackBounds,
    zooms: IntRange,
    private val cancelled: () -> Boolean,
) {
    private val dir = File(cacheDir, "local-build/$name").apply { FileTrees.deleteTree(this); mkdirs() } // T328: FileTrees
    /** T398: a download's elevation zooms (to z14). */
    private val fullDemZooms = maxOf(zooms.first, DEM_MIN_ZOOM)..minOf(zooms.last, maxOf(direct.maxZoom, direct.downloadMaxZoom))
    /** T404: the elevation zooms [run] writes first: to the view's first level, the rest by [sharpenInstalled]. */
    private val demZooms = fullDemZooms.first..maxOf(fullDemZooms.first, minOf(fullDemZooms.last, direct.viewFirstZoom))
    /** The vector zooms of a download (to the source's z14). */
    private val fullOsmZooms = zooms.first..minOf(zooms.last, OnlineTiles.OSM_MAX_ZOOM)
    /**
     * T404: the vector zooms [run] writes first: to [FIRST_VECTOR_MAX_ZOOM] when the elevation is sharpened behind too (z14
     * is three quarters of a box's vector tiles; the map overzooms z13 until [sharpenInstalled] adds it), else all of them.
     */
    private val osmZooms = if (demZooms.last < fullDemZooms.last) fullOsmZooms.first..maxOf(fullOsmZooms.first, minOf(fullOsmZooms.last, FIRST_VECTOR_MAX_ZOOM)) else fullOsmZooms
    /** T404: whether the pack [run] writes is coarser than a download's and [sharpenInstalled] has work to do. */
    val sharpens: Boolean get() = demZooms.last < fullDemZooms.last || osmZooms.last < fullOsmZooms.last
    private val demTiles = demZooms.flatMap { tiles(it) }
    private val osmTiles = osmZooms.flatMap { tiles(it) }
    private val demDone = AtomicInteger()
    private val osmDone = AtomicInteger()
    private val failed = AtomicInteger()
    @Volatile private var phase = "dem"
    private val started = System.currentTimeMillis()
    @Volatile private var demWritten = 0
    /** T404: ms from the start of the last [buildArchives] to its elevation archive, and to its vector archive. */
    @Volatile private var demMs: Long? = null
    @Volatile private var osmMs: Long? = null
    @Volatile private var osmWritten = 0
    private val bytesAtStart = direct.http.bytes.get()
    // T369
    /** T369: the vector bytes this build fetched from the public source, against its 50 MB a download ([AreaLimit.DIRECT_MAX_BYTES]). */
    private val vectorBytes = java.util.concurrent.atomic.AtomicLong()
    private val largestTile = java.util.concurrent.atomic.AtomicLong()
    @Volatile private var capReached = false

    /** T369: the build stopped at the public vector source's 50 MB a download; its message is the cap's sentence. */
    class CapReached(message: String) : IOException(message)
    // end T369

    private fun tiles(z: Int): List<Triple<Int, Int, Int>> {
        val n = 1 shl z
        val x0 = floor(WebMercator.lonToX(box.minLon, z)).toInt().coerceIn(0, n - 1)
        val x1 = floor(WebMercator.lonToX(box.maxLon, z)).toInt().coerceIn(0, n - 1)
        val y0 = floor(WebMercator.latToY(box.maxLat, z)).toInt().coerceIn(0, n - 1)
        val y1 = floor(WebMercator.latToY(box.minLat, z)).toInt().coerceIn(0, n - 1)
        return (y0..y1).flatMap { y -> (x0..x1).map { x -> Triple(z, x, y) } }
    }

    fun outputs(): List<File> = listOf(PackRole.DEM, PackRole.VECTOR).map { File(dir, PackNames.fileName(name, it)) }.filter { it.isFile }

    fun cleanUp() {
        FileTrees.deleteTree(dir) // T328
    }

    /** What [buildArchives] wrote: the tiles added to each archive. */
    private class Built(val dem: Int, val osm: Int)

    /**
     * Writes the DEM archive of [dem] to [demFile] and the vector archive of [osm] (zooms [osmRange]) to [osmFile]. T404: the
     * vector tiles are fetched beside the elevation's renders (a thread and pool of their own; the vector source's four download
     * permits bound them), not after them, so a build takes the longer of the two rather than their sum.
     */
    private fun buildArchives(
        dem: List<Triple<Int, Int, Int>>, osm: List<Triple<Int, Int, Int>>, osmRange: IntRange, demFile: File, osmFile: File,
        progress: (Map<String, Any?>) -> Unit,
    ): Built {
        val demPool = Executors.newFixedThreadPool(DirectSources.MAX_TILES_IN_FLIGHT) { r -> Thread(r, "local-build").apply { isDaemon = true } }
        val osmPool = Executors.newFixedThreadPool(OSM_THREADS) { r -> Thread(r, "local-build-osm").apply { isDaemon = true } }
        val osmSide = Executors.newSingleThreadExecutor { r -> Thread(r, "local-build-osm-writer").apply { isDaemon = true } }
        val t0 = System.currentTimeMillis()
        try {
            // Vector: OpenFreeMap tiles as they come (OpenMapTiles schema, not the outdoors profile).
            val vector = osmSide.submit(Callable {
                val osmWriter = OsmPackWriter(::gzip)
                var n = 0
                fetchAll(osmPool, osm, "osm", ".pbf", osmDone, progress) { (z, x, y), bytes -> if (osmWriter.add(z, x, y, bytes)) n++ }
                if (!cancelled() && !capReached && osmWriter.tiles > 0) {
                    val registry = SourceRegistry.builtIn
                    val osmIds = registry.ordered(DirectSources.OSM_IDS)
                    val meta = OsmPackMetadata(
                        name = "$name-outdoors", bounds = listOf(box.minLon, box.minLat, box.maxLon, box.maxLat),
                        minZoom = osmRange.first, maxZoom = osmRange.last, vectorLayers = runCatching { direct.openFreeMapLayers() }.getOrDefault(emptyList()),
                        attribution = registry.attribution(osmIds), attributionHtml = registry.attributionHtml(osmIds),
                        provenance = osmIds, license = registry.getValue("osm").license, sourceBuild = runCatching { direct.openFreeMap().second }.getOrNull(),
                    )
                    writeArchive(osmFile) { sink -> osmWriter.finish(sink, meta) }
                }
                osmMs = System.currentTimeMillis() - t0
                n
            })
            // DEM: rendered on the phone (or from the online cache).
            val demWriter = PmtilesWriter(TileType.PNG)
            val provenance = LinkedHashSet<String>()
            val written = java.util.TreeSet<Int>()
            var n = 0
            var whole = true // T602: no edge tile has a cell that may be without data
            fetchAll(demPool, dem, "dem", ".png", demDone, progress) { (z, x, y), bytes ->
                demWriter.addTile(z, x, y, bytes)
                if (whole && PackPrecedence.atEdge(box, z, x, y)) whole = !TileWindows.mayLackData(TileService.kotlinDecoder.elevations(bytes, 256, 256))
                direct.provenanceOf(z, x, y)?.let { provenance += it }
                written += z
                n++
            }
            if (n > 0 && !cancelled()) {
                val ids = SourceRegistry.builtIn.ordered(provenance.toList().ifEmpty { listOf("copernicus") })
                writeArchive(demFile) { sink ->
                    demWriter.finish(
                        sink, demMetadata(ids, written.first(), written.last(), whole), box.minLon, box.minLat, box.maxLon, box.maxLat,
                        centerZoom = (written.first() + written.last() + 1) / 2, minZoom = written.first(), maxZoom = written.last(),
                    )
                }
            }
            demMs = System.currentTimeMillis() - t0
            val osmN = try {
                vector.get()
            } catch (e: java.util.concurrent.ExecutionException) {
                throw e.cause ?: e
            }
            return Built(n, osmN)
        } finally {
            demPool.shutdownNow()
            osmPool.shutdownNow()
            osmSide.shutdownNow()
        }
    }

    /** Builds both archives; [progress] gets [json] as it goes. Throws when nothing could be fetched. */
    fun run(progress: (Map<String, Any?>) -> Unit): Map<String, Any?> {
        val built = buildArchives(demTiles, osmTiles, osmZooms, File(dir, PackNames.fileName(name, PackRole.DEM)), File(dir, PackNames.fileName(name, PackRole.VECTOR)), progress)
        demWritten = built.dem
        osmWritten = built.osm
        if (cancelled()) return json()
        if (demWritten == 0) throw IOException("no elevation tiles could be fetched for the box (offline?)")
        if (capReached) throw CapReached(io.github.jasondorjeshort.dystopo.app.areas.CAP_STOPPED) // T369: no pack of part of the box
        phase = "written"
        return json().also(progress)
    }

    private fun fetchAll(
        pool: java.util.concurrent.ExecutorService, tiles: List<Triple<Int, Int, Int>>, route: String, ext: String, done: AtomicInteger,
        progress: (Map<String, Any?>) -> Unit, add: (Triple<Int, Int, Int>, ByteArray) -> Unit,
    ) {
        val futures = tiles.map { t ->
            pool.submit(Callable {
                if (cancelled() || (route == "osm" && capReached)) null else { // T369: nothing past the cap's 50 MB
                    val f0 = DirectSources.download { fetcher.get(route, "${t.first}/${t.second}/${t.third}$ext", if (route == "osm") OnlineFetcher::gunzipIfNeeded else { b -> b }) } // T355: a download
                    // T398: a map view's coarse copy of an elevation tile is rendered again to the download's depth.
                    val f = if (direct.dropCoarseCopy(fetcher, route, "${t.first}/${t.second}/${t.third}$ext", f0)) DirectSources.download { fetcher.get(route, "${t.first}/${t.second}/${t.third}$ext") } else f0
                    done.incrementAndGet()
                    when (f) {
                        is Fetch.Hit -> f.bytes.also {
                            // T369: the vector bytes fetched from the public source (not those found cached), against its 50 MB.
                            if (route == "osm" && !f.cached && AreaLimit.directBytesReached(vectorBytes.addAndGet(it.size.toLong()), largestTile.accumulateAndGet(it.size.toLong(), ::maxOf), DirectSources.MAX_TILES_IN_FLIGHT)) capReached = true
                        }
                        Fetch.Missing -> null
                        is Fetch.Unavailable -> {
                            failed.incrementAndGet()
                            null
                        }
                    }
                }
            })
        }
        // Writers are not thread-safe: tiles are added on this thread, in order.
        for ((i, fut) in futures.withIndex()) {
            val bytes = fut.get() ?: continue
            if (route == "dem" || bytes.isNotEmpty()) add(tiles[i], bytes)
            if (i % 8 == 0) progress(json())
        }
    }

    // ---- T404: the pack sharpened behind, once installed ----

    private val sharpDemTiles by lazy { fullDemZooms.flatMap { tiles(it) } }
    private val sharpOsmTiles by lazy { fullOsmZooms.flatMap { tiles(it) } }
    @Volatile private var sharpenRecord: Map<String, Any?>? = null

    /**
     * T404: after [run]'s archives are installed as pack [name] in [packs]: renders the elevation to the download's depth and
     * fetches the vector tiles [run] left for later (z14), writes both archives with every level and puts them in place of the
     * installed ones, then opens the maps again (`PackManager.onUpdated`: one style load). Exempt from the session's data limit
     * like an area download ([DirectSources.exempt]). Cancelled, short of a tile or stopped by the vector source's cap, it keeps
     * the installed archives. [progress] gets [json] as it goes. Cleans up the build folder however it ends. Returns [json].
     */
    fun sharpenInstalled(packs: io.github.jasondorjeshort.dystopo.app.packs.PackManager, progress: (Map<String, Any?>) -> Unit): Map<String, Any?> {
        val t0 = System.currentTimeMillis()
        val bytes0 = direct.http.bytes.get()
        fun record(state: String, extra: Map<String, Any?> = emptyMap()) {
            sharpenRecord = linkedMapOf<String, Any?>(
                "state" to state, "zooms" to listOf(fullDemZooms.first, fullDemZooms.last), "vectorZooms" to listOf(fullOsmZooms.first, fullOsmZooms.last),
                "tiles" to sharpDemTiles.size + sharpOsmTiles.size, "done" to demDone.get() + osmDone.get(), "failedTiles" to failed.get(),
                "elapsedMs" to System.currentTimeMillis() - t0, "sourceBytes" to direct.http.bytes.get() - bytes0,
            ) + extra
        }
        try {
            phase = "sharpen"
            demDone.set(0)
            osmDone.set(0)
            failed.set(0)
            record("running")
            val demPart = File(dir, "sharp-" + PackNames.fileName(name, PackRole.DEM))
            val osmPart = File(dir, "sharp-" + PackNames.fileName(name, PackRole.VECTOR))
            val built = direct.exempt {
                buildArchives(sharpDemTiles, sharpOsmTiles, fullOsmZooms, demPart, osmPart, { record("running"); progress(json()) })
            }
            val installed = packs.catalog().firstOrNull { it.name == name }
            val why = when {
                cancelled() -> "cancelled"
                capReached -> io.github.jasondorjeshort.dystopo.app.areas.CAP_STOPPED
                failed.get() > 0 || built.dem < sharpDemTiles.size -> "${failed.get()} tiles could not be fetched; the map keeps its coarser levels"
                installed?.dem == null -> "the map was removed"
                else -> null
            }
            if (why != null) {
                phase = "sharpenStopped"
                record("stopped", mapOf("reason" to why))
                return json().also(progress)
            }
            // In place: an open archive keeps reading the file it opened until the maps are opened again.
            val swaps = listOfNotNull(demPart to installed!!.dem!!, installed.vector?.let { v -> if (osmPart.isFile) osmPart to v else null })
            for ((part, target) in swaps) {
                val next = File(target.parentFile, target.name + ".sharpen.part")
                part.copyTo(next, overwrite = true)
                if (!next.renameTo(target)) {
                    next.delete()
                    throw IOException("rename ${next.name} -> ${target.name} failed")
                }
            }
            packs.onUpdated(name)
            phase = "sharpened"
            record("installed", mapOf("archiveBytes" to swaps.sumOf { it.second.length() }, "archives" to swaps.size))
            return json().also(progress)
        } catch (e: Exception) {
            phase = "sharpenStopped"
            record("failed", mapOf("reason" to (e.message ?: e.javaClass.simpleName)))
            return json().also(progress)
        } finally {
            cleanUp()
        }
    }

    private fun writeArchive(file: File, write: (ByteSink) -> Unit) {
        val part = File(file.parentFile, file.name + ".part")
        BufferedOutputStream(part.outputStream(), 1 shl 16).use { os -> write(ByteSink { os.write(it) }) }
        if (!part.renameTo(file)) throw IOException("rename ${part.name} failed")
    }

    /** The DEM archive's metadata, with the keys server-built packs carry (`TileSetMetadata`). */
    private fun demMetadata(ids: List<String>, minZoom: Int, maxZoom: Int, whole: Boolean): String {
        val registry = SourceRegistry.builtIn
        val licences = ids.mapNotNull { registry[it]?.license }.distinct()
        return MiniJson.encode(
            linkedMapOf(
                "name" to "$name-dem", "format" to "png", "encoding" to "terrarium", "scheme" to "xyz", "tileSize" to 256,
                "bounds" to listOf(box.minLon, box.minLat, box.maxLon, box.maxLat), "minzoom" to minZoom, "maxzoom" to maxZoom,
                "verticalDatum" to "EGM2008", "noDataMeters" to 0.0, "source" to PackPrecedence.PHONE_SOURCE, "wholeTiles" to whole,
                "attribution" to registry.attribution(ids), "attributionHtml" to registry.attributionHtml(ids),
                "provenance" to ids, "license" to licences.joinToString(" AND ").ifEmpty { null },
            ),
        )
    }

    fun json(): Map<String, Any?> {
        // T404: the elevation and the vector tiles are fetched together; each tile counts the same.
        val total = if (phase == "sharpen") sharpDemTiles.size + sharpOsmTiles.size else demTiles.size + osmTiles.size
        val share = if (total == 0) 1.0 else (demDone.get() + osmDone.get()).toDouble() / total
        val percent = when (phase) {
            "dem", "sharpen" -> share * 100
            else -> 100.0
        }
        return linkedMapOf(
            "id" to "local", "status" to if (phase == "written" || phase == "sharpened" || phase == "sharpenStopped") "done" else "running", "phase" to phase, "percent" to percent,
            "local" to true, "elapsedMs" to System.currentTimeMillis() - started,
            "dem" to mapOf("zooms" to listOf(demZooms.first, demZooms.last), "tiles" to demTiles.size, "written" to demWritten, "ms" to demMs, "sharpen" to sharpenRecord), // T404: ms, sharpen
            "osm" to mapOf("zooms" to listOf(osmZooms.first, osmZooms.last), "tiles" to osmTiles.size, "written" to osmWritten, "ms" to osmMs),
            "failedTiles" to failed.get(), "sourceBytes" to direct.http.bytes.get() - bytesAtStart,
            "cap" to linkedMapOf("vectorBytes" to vectorBytes.get(), "maxBytes" to AreaLimit.DIRECT_MAX_BYTES, "stopped" to capReached), // T369
            "osmProfile" to OsmPackWriter.PROFILE_OPENMAPTILES, "osmSource" to "openfreemap",
        )
    }

    companion object {
        const val DEM_MIN_ZOOM = DirectSources.DEM_MIN_ZOOM

        /** T404: the first build's deepest vector zoom when the pack is sharpened behind (z14 follows with the elevation). */
        const val FIRST_VECTOR_MAX_ZOOM = 13

        /** T404: threads fetching vector tiles beside the elevation's renders (the source's download permits bound the requests). */
        const val OSM_THREADS = 6


        fun gzip(input: ByteArray): ByteArray =
            ByteArrayOutputStream(input.size / 2 + 64).also { out -> GZIPOutputStream(out).use { it.write(input) } }.toByteArray()
    }
}
