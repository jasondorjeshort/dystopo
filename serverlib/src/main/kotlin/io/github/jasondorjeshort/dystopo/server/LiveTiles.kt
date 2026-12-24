package io.github.jasondorjeshort.dystopo.server

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpHandler
import com.sun.net.httpserver.HttpServer
import io.github.jasondorjeshort.dystopo.areas.BlockLayer
import io.github.jasondorjeshort.dystopo.areas.CellSchemas
import io.github.jasondorjeshort.dystopo.areas.MapSchema
import io.github.jasondorjeshort.dystopo.attribution.PackAttribution
import io.github.jasondorjeshort.dystopo.dem.TileWindow
import io.github.jasondorjeshort.dystopo.dem.TileWindows
import io.github.jasondorjeshort.dystopo.geo.BoundingBox
import io.github.jasondorjeshort.dystopo.geo.TileId
import io.github.jasondorjeshort.dystopo.geo.WebMercator
import io.github.jasondorjeshort.dystopo.controls.ControlsDocument
import io.github.jasondorjeshort.dystopo.maplibre.JsonWriter
import io.github.jasondorjeshort.dystopo.maplibre.MapLibreSources
import io.github.jasondorjeshort.dystopo.maplibre.MapLibreStyle
import io.github.jasondorjeshort.dystopo.maplibre.MapOptions
import io.github.jasondorjeshort.dystopo.mvt.Value
import io.github.jasondorjeshort.dystopo.mvt.VectorTile
import io.github.jasondorjeshort.dystopo.packs.PackPrecedence
import io.github.jasondorjeshort.dystopo.pmtiles.MiniJson
import io.github.jasondorjeshort.dystopo.pmtiles.PmtilesReader
import io.github.jasondorjeshort.dystopo.pmtiles.TileType
import io.github.jasondorjeshort.dystopo.render.ContourUnits
import io.github.jasondorjeshort.dystopo.render.UnitRegions
import io.github.jasondorjeshort.dystopo.sources.SourceRegistry
import io.github.jasondorjeshort.dystopo.style.AssetManifest
import io.github.jasondorjeshort.dystopo.style.Sprites
import io.github.jasondorjeshort.dystopo.tiles.ContourTileOptions
import io.github.jasondorjeshort.dystopo.tiles.ContourTiles
import io.github.jasondorjeshort.dystopo.tiles.DemPyramid
import io.github.jasondorjeshort.dystopo.tiles.ShadeTileStats
import io.github.jasondorjeshort.dystopo.tiles.ShadeTiles
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.Semaphore
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.zip.GZIPInputStream
import javax.imageio.ImageIO
import kotlin.math.max
import kotlin.math.min

/**
 * `devtool serve --live`: the viewer stops being pack-only. Every tile is answered from the first
 * thing that has it:
 * - `/dem/{z}/{x}/{y}.png`: a region pack in `out/` (or `--dem`) that holds that exact tile; else the
 *   `best` source (3DEP where covered, Copernicus elsewhere, EGM2008) rendered on request through the
 *   `tiles` command's per-tile path (a [TileWindow] with a feather halo, cropped back), cached on disk
 *   under `<cache>/live/<CACHE_VERSION>/` so the second view anywhere is warm.
 * - `/contours/{z}/{x}/{y}.pbf`: [ContourTiles] over that same pack-then-live DEM (the DEM tiles a
 *   contour tile needs are produced in parallel first).
 * - `/osm/{z}/{x}/{y}.pbf`: a vector pack that holds the tile; else OpenFreeMap's public planet tiles
 *   (OpenMapTiles schema, `sources.json` id `openfreemap`), fetched once per tile and cached on disk
 *   under `<cache>/openfreemap/<build>/`. Outdoors-only layers simply have no data there. Below z10
 *   OpenFreeMap tiles go out without their glacier polygons ([GLACIER_MIN_ZOOM], T66).
 *
 * `/` serves the browser demo (`tools/demo/index.html`) in live mode (T208: with the controls document inlined;
 * `/controls.json` answers it on its own, ADR 0053), `/phone` the phone style
 * ([MapLibreStyle] over these routes), `/live/sources` which source each tile in a box came from (the
 * demo's status box), `/stats` per-route, per-source counts and timings (T202: `graphs`, the catalog's graph pass,
 * [PackCatalog.graphState]).
 *
 * T74: `/version` names each route's content version (also the `X-Dystopo-Version` header of `/dem` and `/osm`
 * tiles), which phones key their caches on; `/assets/manifest.json` lists glyphs and sprites with their hashes
 * ([AssetManifest]). Every tile store is byte-capped with LRU eviction ([BoundedCache]: `live/`, `openfreemap/`,
 * and `derived/` for contour and shade tiles, which the server now keeps).
 *
 * T564 (ADR 0089 item 2): an `/osm` tile says its schema in `X-Dystopo-Schema` ([Tile.schema]), and `/version` names this
 * server itself (`server`, [serverId]), so a phone knows it again at another address.
 *
 * T581 (ADR 0089 item 10): `/blocks` lists content hashes of the tiles held here, by block, and what their data is dated
 * ([BlockHashes]); it fetches and renders nothing.
 */
class LiveTiles(
    demPacks: List<File>,
    osmPacks: List<File>,
    private val cacheRoot: File = Caches.root,
    /** Where `/build` writes packs and `/out/` serves files from. */
    val outDir: File = File("out"),
    threads: Int = Runtime.getRuntime().availableProcessors().coerceIn(4, 16),
    /** Renders one live DEM tile; the default runs the `best` source. Tests swap in a fake. */
    private val generateDem: (TileId) -> LiveDem = ::generateBest,
    /** GETs one OpenFreeMap tile URL: bytes (maybe gzipped), or null when the server has no such tile. */
    private val fetchOfm: (String) -> ByteArray? = ::httpGet,
    /** The OpenFreeMap TileJSON text (names the current planet build); asked when needed, at most once a day ([planet]). */
    private val ofmTileJson: () -> String = { httpGet(OFM_TILEJSON)?.let { gunzipIfNeeded(it).decodeToString() } ?: error("no TileJSON at $OFM_TILEJSON") },
    /** Makes the `/build` routes; the standalone server passes its configured limits and Overpass endpoint (T52). */
    private val makeBuilds: (LiveTiles) -> BuildRoutes = {
        // T64: extracts in <cache>/extracts; T66: Geofabrik regions to download on demand from DYSTOPO_EXTRACT_DOWNLOADS (comma-separated URLs).
        val dir = File(cacheRoot, Extracts.DIR_NAME)
        val urls = System.getenv("DYSTOPO_EXTRACT_DOWNLOADS")?.split(',')?.map { u -> u.trim() }?.filter { u -> u.isNotEmpty() }.orEmpty()
        BuildRoutes(it, it.outDir, extracts = Extracts(dir = dir), downloads = urls.takeIf { u -> u.isNotEmpty() }?.let { u -> ExtractDownloads(u, dir) })
    },
    /**
     * T74: where rendered and fetched tiles are kept (`live/`, `openfreemap/`, `derived/`), apart from the source
     * downloads under [cacheRoot]; `DYSTOPO_TILE_CACHE` or the server's `cache.tileDir`, default [cacheRoot].
     */
    tileCacheRoot: File = cacheRoot,
    /** T74: the byte caps of those three stores (`devtool serve` reads [CacheCaps.fromEnv]: `DYSTOPO_CACHE_CAPS=live=4096,openfreemap=2048,derived=1024`). */
    caps: CacheCaps = CacheCaps(),
    /** Renders the live DEM tiles. T599: a parameter, as [ofmPool] is, so that a test decides when the work is done. */
    private val demPool: Executor = Executors.newFixedThreadPool(threads) { r -> Thread(r, "live-dem").apply { isDaemon = true } },
    /** Fetches the public tiles, and the TileJSON when it is read again. */
    private val ofmPool: Executor = Executors.newCachedThreadPool { r -> Thread(r, "live-ofm").apply { isDaemon = true } },
    /** T598: wall clock (ms), on which the TileJSON's age is counted; tests move it. */
    private val clock: () -> Long = System::currentTimeMillis,
) {
    /** T74: byte caps in MB of the live DEM tiles, the OpenFreeMap tiles and the derived (contour, shade) tiles. */
    data class CacheCaps(val liveMb: Long = 4096, val openfreemapMb: Long = 2048, val derivedMb: Long = 1024) {
        companion object {
            /** From `DYSTOPO_CACHE_CAPS` (`live=200,openfreemap=100,derived=50`, any subset), else the defaults. */
            fun fromEnv(env: String? = System.getenv("DYSTOPO_CACHE_CAPS")): CacheCaps = parse(env.orEmpty())

            fun parse(text: String): CacheCaps {
                var c = CacheCaps()
                for (part in text.split(',').map { it.trim() }.filter { it.isNotEmpty() }) {
                    val k = part.substringBefore('=').trim()
                    val v = part.substringAfter('=', "").trim().toLongOrNull()
                    require(v != null && v > 0) { "cache cap '$part' must be <store>=<MB>" }
                    c = when (k) {
                        "live" -> c.copy(liveMb = v)
                        "openfreemap" -> c.copy(openfreemapMb = v)
                        "derived" -> c.copy(derivedMb = v)
                        else -> throw IllegalArgumentException("unknown cache '$k' (live, openfreemap, derived)")
                    }
                }
                return c
            }
        }
    }

    private val tileRoot: File = tileCacheRoot

    /** T74: the live DEM tiles of this [CACHE_VERSION] (older versions are pruned whole, [pruneStaleDemCaches]). */
    val liveCache = BoundedCache("live", File(tileRoot, "live"), caps.liveMb * MB, exclude = { !it.startsWith("$CACHE_VERSION/") || it.endsWith(".part") })

    /** T74: OpenFreeMap tiles of every planet build (old builds are never read again, so they go first); not the TileJSON. */
    val ofmCache = BoundedCache("openfreemap", File(tileRoot, "openfreemap"), caps.openfreemapMb * MB, exclude = { '/' !in it || it.endsWith(".part") })

    /** T74: contour and shade tiles, keyed like the phone's (`contours-<version>-<unit>-<options>-<dem version>/`, `shade1-<options>-<dem version>/`). */
    val derivedCache = BoundedCache("derived", File(tileRoot, "derived"), caps.derivedMb * MB)
    private val derivedHits = AtomicLong()
    private val derivedMade = AtomicLong()

    /** One rendered live DEM tile: Terrarium PNG bytes plus the registry ids that contributed. */
    class LiveDem(val png: ByteArray, val provenance: List<String>)

    /**
     * A tile as served: bytes, where they came from (`pack`, `live-3dep`, `live-swissalti`, `live-copernicus`,
     * `live-nodata`, `openfreemap`, `pack+openfreemap`), whether a cache answered, and the registry ids
     * of the data in it ([provenance], what the view's attribution credits).
     * T564: [schema] is a map tile's (null for any other tile): a whole tile of a pack has the pack's ([Pack.schema]), the public
     * tile is public, a pack's edge merged with it mixed; a tile cut at a pack's edge with nothing under it is unknown.
     * T598: [build] is the planet build of the public tile in it, which may have been replaced by the time the tile is answered.
     */
    class Tile(
        val bytes: ByteArray, val source: String, val cached: Boolean, val provenance: List<String> = emptyList(), val schema: MapSchema? = null,
        val build: String? = null,
    )

    /** A PMTiles pack; tile lookups skip the archive when the tile is outside its header zooms and bounds. */
    class Pack(val file: File, private val fallbackIds: List<String> = emptyList()) {
        /** T581: the file as it was opened, by name, length and time (as [packsHash]); taken before anything is read from it. */
        val identity: String = identityOf(file)

        /** T581: the file on disk is still the one opened: not replaced under this pack, nor deleted. */
        fun unchanged(): Boolean = identityOf(file) == identity

        val reader: PmtilesReader = PmtilesReader.open(FileRangeSource(file), Gzip.decompressors)
        private val h = reader.header

        /** Registry ids the pack's metadata names (its provenance), else [fallbackIds]. */
        val registryIds: List<String> by lazy {
            val named = runCatching { PackAttribution.registryIds(synchronized(this) { reader.metadata() }) }.getOrDefault(emptyList())
                .filter { it in SourceRegistry.builtIn }
            named.ifEmpty { fallbackIds }
        }

        /**
         * Edge tiles are complete anyway: a pack built from OpenFreeMap tiles (`/build`, provenance
         * `openfreemap`) stores whole upstream tiles, unlike a `tilebuild` extract clipped to its box.
         */
        val wholeTiles: Boolean get() = "openfreemap" in registryIds

        /** T564: the schema of its whole tiles, from the profile its metadata names, as a phone reads the same file; unknown when it names none. */
        val schema: MapSchema by lazy {
            CellSchemas.ofProfile(runCatching { PackPrecedence.vectorProfile(synchronized(this) { reader.metadata() }) }.getOrNull())
        }

        /**
         * T581: the date of its data (ms): the replication time Planetiler read from the OSM extract, the key a phone reads when
         * it unpacks the same file, else the planet build a `/build` pack was cut from. Null when its metadata names neither
         * (every elevation pack, and one built from an Overpass answer).
         */
        val dataMs: Long? by lazy {
            val meta = runCatching { synchronized(this) { reader.metadata() } }.getOrDefault(emptyMap())
            (meta["planetiler:osm:osmosisreplicationtime"] as? String)?.let { runCatching { java.time.Instant.parse(it).toEpochMilli() }.getOrNull() }
                ?: (meta["dystopo:source_build"] as? String)?.let(::buildDateMs)
        }

        /** This pack's copy of tile z/x/y is complete: inside its bounds, or [wholeTiles]. */
        fun complete(z: Int, x: Int, y: Int): Boolean = wholeTiles || contains(z, x, y)

        private fun edges(z: Int, x: Int, y: Int) = doubleArrayOf(
            WebMercator.xToLon(x.toDouble(), z), WebMercator.yToLat(y + 1.0, z),
            WebMercator.xToLon(x + 1.0, z), WebMercator.yToLat(y.toDouble(), z),
        )

        /** The tile overlaps the pack's bounds at a zoom the pack has. */
        fun covers(z: Int, x: Int, y: Int): Boolean {
            if (z < h.minZoom || z > h.maxZoom) return false
            return touches(z, x, y)
        }

        /** The tile overlaps the pack's bounds, whatever its zoom (T581: so can any tile under it). */
        fun touches(z: Int, x: Int, y: Int): Boolean {
            val (west, south, east, north) = edges(z, x, y).toList()
            return east > h.minLon && west < h.maxLon && north > h.minLat && south < h.maxLat
        }

        /**
         * The tile lies wholly inside the pack's bounds, so the pack's copy of it is complete. The
         * header stores bounds in 1e-7 degrees, so edges within [EDGE_EPS_DEG] count as inside.
         */
        fun contains(z: Int, x: Int, y: Int): Boolean {
            if (z < h.minZoom || z > h.maxZoom) return false
            val (west, south, east, north) = edges(z, x, y).toList()
            val e = EDGE_EPS_DEG
            return west >= h.minLon - e && east <= h.maxLon + e && south >= h.minLat - e && north <= h.maxLat + e
        }

        private val data = FileRangeSource(file)

        /** T581: only the directory is read under the lock, so the hashing behind `/blocks` never holds up a tile's request. */
        fun tile(z: Int, x: Int, y: Int): ByteArray? {
            if (!covers(z, x, y)) return null
            val e = synchronized(this) { reader.findEntry(z, x, y) } ?: return null
            val stored = data.read(h.tileDataOffset + e.offset, e.length)
            check(stored.size == e.length) { "$file: tile $z/$x/$y has ${stored.size} of ${e.length} bytes" }
            return reader.decompress(h.tileCompression, stored)
        }

        fun has(z: Int, x: Int, y: Int): Boolean = covers(z, x, y) && synchronized(this) { reader.findEntry(z, x, y) != null }

        fun describe(): Map<String, Any?> = mapOf(
            "file" to file.path, "minZoom" to h.minZoom, "maxZoom" to h.maxZoom,
            "bounds" to listOf(h.minLon, h.minLat, h.maxLon, h.maxLat),
        )
    }

    // Copy-on-write: a pack built by `/build` (BuildRoutes) joins while tiles are being served.
    private val dems = CopyOnWriteArrayList(demPacks.map { Pack(it, BestSource().registryIds) })
    private val osms = CopyOnWriteArrayList(osmPacks.map { Pack(it, OSM_PACK_REGISTRY_IDS) })

    // ---- T74: content versions ----

    private fun packsHash(list: List<Pack>): String = hash8(list.joinToString("|") { "${it.file.name}:${it.file.length()}:${it.file.lastModified()}" })

    /**
     * What a DEM tile from this server depends on: the live rendering version and the DEM packs in front of it.
     * Phones key their cached tiles on it (`/version`, the `X-Dystopo-Version` header), so a server whose DEM
     * changed invalidates their copies at the next check; the server's own contour and shade tiles are keyed on
     * it too. A pack added by `/build` changes it.
     */
    @Volatile var demVersion: String = "$CACHE_VERSION.${packsHash(dems)}"
        private set

    @Volatile private var osmPacksHash: String = packsHash(osms)

    private fun packsChanged() {
        demVersion = "$CACHE_VERSION.${packsHash(dems)}"
        osmPacksHash = packsHash(osms)
    }

    /** What a vector tile depends on: the OpenFreeMap planet build (once known) and the vector packs; null before the build is known. */
    fun osmVersion(resolve: Boolean = false): String? {
        val p = if (resolve) runCatching { planet() }.getOrNull() else planetNow
        return p?.let { osmVersionOf(it.build) }
    }

    private fun osmVersionOf(build: String) = "$build.$osmPacksHash"

    /** `GET /version`: the content version per route a phone keys its cache on (T74); a route left out is unknown for now. */
    fun versions(glyphDir: File?): Map<String, Any?> = linkedMapOf<String, Any?>("dem" to demVersion).also { m ->
        osmVersion(resolve = true)?.let { m["osm"] = it }
        glyphDir?.let { m["assets"] = assetManifest(it).version }
    }

    /** T581: the packs of [layer] as they are now, in the order the tile routes ask them. */
    internal fun packs(layer: BlockLayer): List<Pack> = (if (layer == BlockLayer.MAP) osms else dems).toList()

    /**
     * T581: the planet build `/osm` serves: the one in use, else the one the TileJSON kept on disk names, whatever its age. Null
     * when neither is there: asking never waits for the public host, and a server that never used it does not begin to. T598: one
     * that did reads an old TileJSON again in the background ([planet]), for the asks after this one.
     */
    internal fun heldBuild(): String? = (planetNow ?: keptPlanet())?.also(::rereadWhenDue)?.build

    /**
     * T581: the latest data date (ms) of what [layer]'s tiles come from: its packs' ([Pack.dataMs]) and, for the map, the planet
     * build's. Null when none is known, as for elevation. One place's own date is in [BlockHashes.listing].
     */
    fun dataMs(layer: BlockLayer): Long? =
        (packs(layer).map { it.dataMs } + if (layer == BlockLayer.MAP) heldBuild()?.let(::buildDateMs) else null).filterNotNull().maxOrNull()

    private val blockHashesLazy = lazy { BlockHashes(this, File(tileRoot, "hashes")) }

    /** T581: `/blocks`. */
    val blockHashes: BlockHashes by blockHashesLazy

    @Volatile private var serverIdRead: String? = null

    /**
     * T564 (ADR 0089 item 2): this server's identity, [SERVER_ID_FILE] in [outDir] (beside the offline maps and the sync replica;
     * the caches may be emptied): 32 random hex digits, made at the first `/version` and kept. It names no place, person or
     * machine. A server moved with its folder stays the same server; one started over a copy of the folder has the same identity
     * until the file is deleted there. Null when it can be neither read nor written: a phone then knows the server by its address.
     */
    fun serverId(): String? = serverIdRead ?: synchronized(this) { serverIdRead ?: readServerId(File(outDir, SERVER_ID_FILE)).also { serverIdRead = it } }

    @Volatile private var manifestCache: Pair<Long, AssetManifest.Manifest>? = null

    /**
     * T74: the style assets this server offers with their hashes ([AssetManifest]): every glyph range of the style's
     * fonts present in [glyphDir] (a missing or empty file is left out) and the four sprite files (written into
     * [outDir] first when missing or stale, as `/sprite*` does). Recomputed at most every 30 s.
     */
    fun assetManifest(glyphDir: File): AssetManifest.Manifest {
        val now = System.currentTimeMillis()
        manifestCache?.takeIf { now - it.first < 30_000 }?.let { return it.second }
        val files = ArrayList<AssetManifest.Entry>()
        for (font in MapLibreStyle.FONTS) for (range in MapLibreStyle.GLYPH_RANGES) {
            val f = File(glyphDir, "$font/$range.pbf")
            if (!f.isFile || f.length() == 0L) continue
            val bytes = runCatching { f.readBytes() }.getOrNull() ?: continue
            val url = "/glyphs/" + java.net.URLEncoder.encode(font, StandardCharsets.UTF_8).replace("+", "%20") + "/$range.pbf"
            files += AssetManifest.Entry(AssetManifest.glyphPath(font, range), url, sha256(bytes), bytes.size.toLong())
        }
        for (name in Sprites.FILES) {
            val bytes = runCatching { SpriteSheets.route("/$name", outDir)?.first }.getOrNull() ?: continue
            files += AssetManifest.Entry(AssetManifest.spritePath(name), "/$name", sha256(bytes), bytes.size.toLong())
        }
        val m = AssetManifest.of(files)
        manifestCache = now to m
        return m
    }

    /** Serves [file] (a DEM or vector PMTiles) from now on, replacing a pack already open from the same path. */
    fun addPack(file: File) {
        val probe = Pack(file)
        val mvt = probe.reader.header.tileType == TileType.MVT
        val pack = Pack(file, if (mvt) OSM_PACK_REGISTRY_IDS else BestSource().registryIds)
        val list = if (mvt) osms else dems
        val path = file.canonicalPath
        val at = list.indexOfFirst { it.file.canonicalPath == path }
        if (at >= 0) list[at] = pack else list += pack
        packsChanged() // T74: a new pack changes the content version the phones key their caches on
        // Tiles remembered from the live path would keep reporting their live source over the new pack.
        synchronized(memory) { memory.clear() }
        sourceOf.clear()
        provenanceOf.clear()
    }
    private val demCacheDir = File(tileRoot, "live/$CACHE_VERSION")
    /** Stale live DEM cache directories deleted (or being deleted) by [pruneStaleDemCaches]: name to files and bytes removed. */
    private val pruned = LinkedHashMap<String, Map<String, Any?>>()

    /**
     * Deletes the live DEM caches of earlier [CACHE_VERSION]s (`live/best-v1`, ...) on a background
     * thread: nothing reads them any more, and they hold gigabytes after a while. Returns the
     * directories found; progress and totals appear under `staleCachePrune` in `/stats`.
     */
    fun pruneStaleDemCaches(): List<File> {
        val stale = staleDemCaches(File(tileRoot, "live"))
        if (stale.isEmpty()) return stale
        Thread({
            for (dir in stale) {
                synchronized(pruned) { pruned[dir.name] = mapOf("status" to "deleting") }
                var files = 0L
                var bytes = 0L
                dir.walkBottomUp().forEach { f ->
                    val isFile = f.isFile
                    val n = if (isFile) f.length() else 0L
                    if (f.delete() && isFile) { files++; bytes += n }
                }
                synchronized(pruned) { pruned[dir.name] = mapOf("status" to if (dir.exists()) "partial" else "deleted", "files" to files, "bytes" to bytes) }
            }
        }, "live-cache-prune").apply { isDaemon = true }.start()
        return stale
    }

    /**
     * T92: T66 changed how a Kartverket (Norway) block's zero cells are read (sea level held at 0 inside a block
     * with land, Sweden, Finland and Russia masked) without bumping [CACHE_VERSION], which would have wiped every
     * server's whole live cache. Tiles rendered before that keep the old coast and border. This deletes, once per
     * cache, the live DEM tiles whose provenance names `kartverket-dtm` and the derived contour and shade tiles over
     * Norway's coverage box, so they are rendered again; the marker [NORWAY_PRUNE_MARKER] under `live/` records it.
     * On a background thread, after the live index is built; the outcome is under `staleCachePrune` in `/stats`.
     */
    fun pruneNorwayTiles(wait: Boolean = false): Thread? {
        val marker = File(File(tileRoot, "live"), NORWAY_PRUNE_MARKER)
        if (marker.isFile) return null
        val t = Thread({
            synchronized(pruned) { pruned[NORWAY_PRUNE] = mapOf("status" to "running") }
            while (!liveCache.indexed || !derivedCache.indexed) Thread.sleep(200)
            var files = 0L
            var bytes = 0L
            val dem = ArrayList<String>()
            demCacheDir.takeIf { it.isDirectory }?.walkTopDown()?.filter { it.isFile && it.name.endsWith(".src") }?.forEach { side ->
                val text = try { side.readText() } catch (_: java.io.IOException) { "" }
                if ("kartverket-dtm" in text.split(',').map { it.trim() }) {
                    val rel = side.relativeTo(liveCache.dir).invariantSeparatorsPath
                    dem += rel
                    dem += rel.removeSuffix(".src") + ".png"
                }
            }
            liveCache.remove(dem).let { (n, b) -> files += n; bytes += b }
            val (w, s, e, n) = NORWAY_BOX.toList()
            val derived = ArrayList<String>()
            derivedCache.dir.takeIf { it.isDirectory }?.walkTopDown()?.filter { it.isFile }?.forEach { f ->
                val parts = f.relativeTo(derivedCache.dir).invariantSeparatorsPath.split('/')
                if (parts.size != 4) return@forEach
                val z = parts[1].toIntOrNull() ?: return@forEach
                val x = parts[2].toIntOrNull() ?: return@forEach
                val y = parts[3].substringBefore('.').toIntOrNull() ?: return@forEach
                val tw = WebMercator.xToLon(x.toDouble(), z); val te = WebMercator.xToLon(x + 1.0, z)
                val tn = WebMercator.yToLat(y.toDouble(), z); val ts = WebMercator.yToLat(y + 1.0, z)
                if (te > w && tw < e && tn > s && ts < n) derived += parts.joinToString("/")
            }
            derivedCache.remove(derived).let { (k, b) -> files += k; bytes += b }
            marker.parentFile.mkdirs()
            marker.writeText("T92: live DEM tiles with kartverket-dtm provenance and derived tiles over Norway deleted after the T66 zero-cell rule\n")
            synchronized(pruned) { pruned[NORWAY_PRUNE] = mapOf("status" to "deleted", "demTiles" to dem.size / 2, "derivedTiles" to derived.size, "files" to files, "bytes" to bytes) }
        }, "live-cache-prune-norway").apply { isDaemon = true }
        t.start()
        if (wait) t.join()
        return t
    }

    private val demInflight = ConcurrentHashMap<TileId, CompletableFuture<Tile>>()
    /** By the file it goes to, so an ask never joins the fetch of another build's tile. */
    private val osmInflight = ConcurrentHashMap<File, CompletableFuture<Tile>>()
    /** Politeness: at most this many OpenFreeMap requests at once. */
    private val ofmPermits = Semaphore(4)
    private val options = ContourTileOptions()
    private val decoder = demDecoder

    /** Recently used DEM tiles (pack or live), so a contour tile and its neighbours don't re-read the disk. */
    private val memory = object : LinkedHashMap<TileId, Tile>(256, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<TileId, Tile>?) = size > 384
    }

    /** Where each tile came from, per route (`dem/z/x/y` etc.), for `/live/sources`. */
    private val sourceOf = ConcurrentHashMap<String, String>()

    /** The registry ids in each tile served, per route, for the view's attribution. */
    private val provenanceOf = ConcurrentHashMap<String, List<String>>()

    // ---- stats ----

    private class Timing {
        var count = 0L
        var cached = 0L
        var min = Double.MAX_VALUE
        var max = 0.0
        var sum = 0.0

        fun add(ms: Double, hit: Boolean) {
            count++
            if (hit) cached++
            min = min(min, ms)
            max = max(max, ms)
            sum += ms
        }

        fun json(): Map<String, Any?> = mapOf(
            "tiles" to count, "cached" to cached,
            "minMs" to round1(min), "avgMs" to round1(sum / count), "maxMs" to round1(max),
        )
    }

    private val timings = LinkedHashMap<String, LinkedHashMap<String, Timing>>()
    private val recent = ArrayDeque<Map<String, Any?>>()
    private val liveGenerated = AtomicLong()
    private val liveGenerateMs = AtomicLong()
    private val ofmFetches = AtomicLong()
    private val ofmMissing = AtomicLong()
    private val glaciersDropped = AtomicLong()
    internal val errors = AtomicLong()

    private fun record(kind: String, t: TileId, tile: Tile?, startedNs: Long) {
        val ms = (System.nanoTime() - startedNs) / 1e6
        val source = tile?.source ?: "none"
        sourceOf["$kind/$t"] = source
        if (tile != null && kind != "contours") provenanceOf["$kind/$t"] = tile.provenance
        synchronized(timings) {
            timings.getOrPut(kind) { LinkedHashMap() }.getOrPut(source) { Timing() }.add(ms, tile?.cached == true)
            recent.addLast(mapOf("kind" to kind, "tile" to t.toString(), "source" to source, "ms" to round1(ms), "cached" to (tile?.cached == true)))
            while (recent.size > 60) recent.removeFirst()
        }
    }

    // ---- DEM ----

    private fun valid(z: Int, x: Int, y: Int) = z in 0..22 && x >= 0 && y >= 0 && x < (1 shl z) && y < (1 shl z)

    /** The DEM tile z/x/y from the first pack that has it, else live (null below [LIVE_MIN_ZOOM] or past [LIVE_MAX_ZOOM]). */
    fun demAsync(z: Int, x: Int, y: Int): CompletableFuture<Tile?> {
        if (!valid(z, x, y)) return CompletableFuture.completedFuture(null)
        val id = TileId(z, x, y)
        synchronized(memory) { memory[id] }?.let { return CompletableFuture.completedFuture(Tile(it.bytes, it.source, true, it.provenance)) }
        for (p in dems) p.tile(z, x, y)?.let { bytes ->
            val t = Tile(bytes, "pack", false, p.registryIds)
            remember(id, t)
            return CompletableFuture.completedFuture(t)
        }
        if (z < LIVE_MIN_ZOOM || z > LIVE_MAX_ZOOM) return CompletableFuture.completedFuture(null)
        readDemCache(id)?.let { t ->
            remember(id, t)
            return CompletableFuture.completedFuture(t)
        }
        return renderOnce(id).thenApply<Tile?> { it }
    }

    /** One render per tile however many requests (viewer or pack build) want it at once. */
    private fun renderOnce(id: TileId): CompletableFuture<Tile> = once(demInflight, id, demPool) { renderLive(id) }

    /**
     * T599: the [work] under way for [key], begun on [pool] when there is none, so many askers cause one. Its entry in [inflight] is
     * there before the work begins and gone before its result is given out, however soon it ends: an entry left behind would answer
     * for good, a failure too. Whoever asks after that finds the tile the work kept.
     */
    private fun <K : Any> once(inflight: ConcurrentHashMap<K, CompletableFuture<Tile>>, key: K, pool: Executor, work: () -> Tile): CompletableFuture<Tile> {
        val mine = CompletableFuture<Tile>()
        inflight.putIfAbsent(key, mine)?.let { return it }
        try {
            pool.execute {
                val made = runCatching(work)
                inflight.remove(key, mine)
                made.fold(mine::complete, mine::completeExceptionally)
            }
        } catch (e: Throwable) { // not taken by the pool: nobody would ever complete it
            inflight.remove(key, mine)
            mine.completeExceptionally(e)
            throw e
        }
        return mine
    }

    /** A live DEM tile for a pack build: Terrarium PNG, the registry ids that made it (empty: no data there), whether the disk cache had it. */
    class BuildDem(val png: ByteArray, val provenance: List<String>, val cached: Boolean)

    /**
     * DEM tile z/x/y from the live path only (never a pack: a build makes packs from the live sources),
     * through the same disk cache and in-flight dedup as `/dem`. Used by [BuildRoutes].
     */
    fun liveDemAsync(z: Int, x: Int, y: Int): CompletableFuture<BuildDem> {
        require(valid(z, x, y) && z in LIVE_MIN_ZOOM..LIVE_MAX_ZOOM) { "no live DEM tile $z/$x/$y" }
        val id = TileId(z, x, y)
        readDemCache(id)?.let { return CompletableFuture.completedFuture(BuildDem(it.bytes, readProvenance(id), true)) }
        // The sidecar is published before the PNG, so it is there once the render completes.
        return renderOnce(id).thenApply { BuildDem(it.bytes, readProvenance(id), false) }
    }

    fun dem(z: Int, x: Int, y: Int): Tile? = join(demAsync(z, x, y))

    private fun remember(id: TileId, t: Tile) {
        synchronized(memory) { memory[id] = t }
        sourceOf.putIfAbsent("dem/$id", t.source)
        provenanceOf.putIfAbsent("dem/$id", t.provenance)
    }

    internal fun demFile(id: TileId) = File(demCacheDir, "${id.z}/${id.x}/${id.y}.png")

    private fun readDemCache(id: TileId): Tile? {
        val png = demFile(id)
        if (!png.isFile) return null
        // T74: the cap may evict the tile between the check and the read: a miss then.
        val bytes = try { png.readBytes() } catch (_: java.io.IOException) { return null }
        liveCache.touch(png)
        val side = File(png.path.removeSuffix(".png") + ".src")
        val provenance = readProvenance(id)
        return Tile(bytes, if (side.isFile) labelFor(provenance) else "live", true, provenance.filter { it in SourceRegistry.builtIn })
    }

    private fun readProvenance(id: TileId): List<String> {
        val side = File(demFile(id).path.removeSuffix(".png") + ".src")
        val text = try { if (side.isFile) side.readText() else "" } catch (_: java.io.IOException) { "" }
        return text.split(',').map { it.trim() }.filter { it.isNotEmpty() }
    }

    private fun renderLive(id: TileId): Tile {
        val started = System.nanoTime()
        val dem = generateDem(id)
        liveGenerated.incrementAndGet()
        liveGenerateMs.addAndGet((System.nanoTime() - started) / 1_000_000)
        val png = demFile(id)
        png.parentFile.mkdirs()
        // Provenance first, then the PNG: a reader that sees the PNG always finds its sidecar.
        val side = File(png.path.removeSuffix(".png") + ".src")
        Http.partFile(side).also { it.writeText(dem.provenance.joinToString(",")) }.let { Http.publish(it, side) }
        Http.partFile(png).also { it.writeBytes(dem.png) }.let { Http.publish(it, png) }
        liveCache.added(side)
        liveCache.added(png)
        if (blockHashesLazy.isInitialized()) blockHashes.rendered(id) // T581: a tile evicted and made again may differ
        val t = Tile(dem.png, labelFor(dem.provenance), false, dem.provenance)
        remember(id, t)
        return t
    }

    // ---- contours ----

    /**
     * Contour tile z/x/y ([ContourTiles.plan]) over the pack-then-live DEM; the DEM tiles it samples are
     * produced in parallel first. Intervals and `ele` are in [units] (the viewer's setting); null takes
     * the default for the tile's centre ([UnitRegions]: feet in the US, metres elsewhere).
     */
    fun contours(z: Int, x: Int, y: Int, units: ContourUnits? = null, query: Map<String, String> = emptyMap()): Tile? {
        if (!valid(z, x, y)) return null
        val u = units ?: UnitRegions.contourUnitsAt(WebMercator.yToLat(y + 0.5, z), WebMercator.xToLon(x + 0.5, z))
        val options = ServeMapOptions.contourOptions(if (u == this.options.units) this.options else this.options.copy(units = u), query) // T50: ?interval=
        // T74: kept in the derived cache under every input: generation version, options (units, interval, ...), DEM content.
        val cached = derivedCache.file("contours-$CONTOUR_CACHE_VERSION-${u.symbol}-${hash8(options.toString())}-${demVersion}/$z/$x/$y.pbf")
        readDerived(cached)?.let { return it }
        val plan = ContourTiles.plan(z, x, y, options)
        val window = intArrayOf(plan.windowX, plan.windowY, plan.windowSize, plan.windowSize)
        val needed = demTilesFor(plan.sampleZoom, window, LIVE_MAX_ZOOM)
        val fetched = needed.map { demAsync(it.z, it.x, it.y) }.map { join(it) }
        val tile = ContourTiles.build(ContourTiles.sample(pyramid, plan), plan, options)
        val sources = fetched.filterNotNull().groupingBy { it.source }.eachCount()
        val source = sources.maxByOrNull { it.value }?.key ?: "none"
        writeDerived(cached, tile.bytes)
        return Tile(tile.bytes, source, fetched.all { it?.cached != false })
    }

    /** T74: a derived tile from the disk cache (null: not there, or evicted while reading). */
    private fun readDerived(file: File): Tile? {
        if (!file.isFile) return null
        val bytes = try { file.readBytes() } catch (_: java.io.IOException) { return null }
        derivedCache.touch(file)
        derivedHits.incrementAndGet()
        return Tile(bytes, DERIVED_CACHE, true)
    }

    private fun writeDerived(file: File, bytes: ByteArray) {
        derivedMade.incrementAndGet()
        try {
            file.parentFile.mkdirs()
            Http.partFile(file).also { it.writeBytes(bytes) }.let { Http.publish(it, file) }
            derivedCache.added(file)
        } catch (e: java.io.IOException) {
            errors.incrementAndGet() // a full disk: the tile is still served
        }
    }

    private val shadeStats = ShadeTileStats()

    /**
     * T50: the phone's hillshade/slope raster tile z/x/y ([ServeMapOptions.shadePng]) over the pack-then-live DEM,
     * for the map options in [query]; its DEM tiles are produced in parallel first, as for [contours].
     */
    fun shade(z: Int, x: Int, y: Int, query: Map<String, String>): Tile? {
        if (!valid(z, x, y)) return null
        val options = ServeMapOptions.shadeOptions(query)
        val cached = derivedCache.file("$SHADE_CACHE_VERSION-${options.key.replace(Regex("[^A-Za-z0-9]"), "_")}-${demVersion}/$z/$x/$y.png")
        readDerived(cached)?.let { return it }
        val plan = ShadeTiles.plan(z, x, y, LIVE_MAX_ZOOM)
        val needed = if (plan.sampleZoom < LIVE_MIN_ZOOM) emptyList() else demTilesFor(plan.sampleZoom, intArrayOf(plan.windowX, plan.windowY, plan.windowSize, plan.windowSize), LIVE_MAX_ZOOM)
        val fetched = needed.map { demAsync(it.z, it.x, it.y) }.map { join(it) }
        val png = ServeMapOptions.shadePng(pyramid, z, x, y, options, shadeStats)
        val source = fetched.filterNotNull().groupingBy { it.source }.eachCount().maxByOrNull { it.value }?.key ?: "none"
        writeDerived(cached, png)
        return Tile(png, source, fetched.all { it?.cached != false })
    }

    /** Decoded DEM tiles shared by all contour tiles (thread-safe; fetches run outside its lock). */
    private val pyramid = DemPyramid(LIVE_MIN_ZOOM, LIVE_MAX_ZOOM, decoder, cacheTiles = 256) { tz, tx, ty -> dem(tz, tx, ty)?.bytes }

    // ---- OSM ----

    /**
     * T598: one planet build of the public host as its TileJSON named it at [readAt] (wall clock, ms): the tile URL [template], the
     * [build] id and the [text] itself. It is replaced as one value, so whoever holds one asks, keeps and answers tiles of one build.
     */
    class Planet internal constructor(val template: String, val build: String, internal val text: String, internal val readAt: Long) {
        /** `vector_layers` and the rest. */
        val tileJson: Map<String, Any?> by lazy { MiniJson.parseObject(text) }
    }

    /** The build in use; null until something needed one. Written under [planetLock]. */
    @Volatile private var planetNow: Planet? = null
    private val planetLock = Any()
    private val planetFile = File(tileRoot, "openfreemap/planet.json")

    /** Its time is the last request for the TileJSON, so that restarts in a row do not repeat a failed one. */
    private val planetTried = File(tileRoot, "openfreemap/planet.tried")
    @Volatile private var triedAt: Long = planetTried.lastModified()
    private val rereading = AtomicBoolean()
    private val planetRequests = AtomicLong()

    /** Failed requests in a row, and the last one's reason. */
    @Volatile private var planetFailures = 0
    @Volatile private var planetProblem: String? = null

    private fun planetOf(text: String, readAt: Long): Planet = parseOfmTileJson(text).let { (template, build) -> Planet(template, build, text, readAt) }

    /** The TileJSON kept on disk, whatever its age; null when there is none or it is damaged. */
    private fun keptPlanet(): Planet? = runCatching { planetOf(planetFile.readText(), planetFile.lastModified()) }.getOrNull()

    /** A time ahead of the clock (it was set back) does not count, so it cannot put the next request off for good. */
    private fun within(since: Long, ms: Long): Boolean = clock() - since in 0 until ms

    private fun due(p: Planet) = !within(p.readAt, PLANET_REREAD_MS) && !within(triedAt, PLANET_RETRY_MS)

    /**
     * T598: the planet build to answer a request from: the one in use, at once. When its TileJSON is over a day old it is read
     * again in the background, and the requests after that get the new build; an idle server asks nothing.
     */
    fun planet(): Planet = planetInUse().also(::rereadWhenDue)

    /** As [planet], without reading it again: a devtool command's tiles are all of the build it began with. */
    private fun planetInUse(): Planet = planetNow ?: synchronized(planetLock) { planetNow ?: readPlanet() }

    private fun rereadWhenDue(held: Planet) {
        if (!due(held) || !rereading.compareAndSet(false, true)) return
        ofmPool.execute {
            try { synchronized(planetLock) { readPlanet() } } catch (_: Exception) { /* told in /stats */ } finally { rereading.set(false) }
        }
    }

    /**
     * The planet build from the copy on disk when that is recent (another program on the same cache may have read it), else one
     * request to the public host, at most once in [PLANET_REREAD_MS]. A failed, cut or unreadable answer leaves what is held in
     * use, and on disk, for [PLANET_RETRY_MS] more. With nothing held it is thrown, and thrown again without a request for a wait
     * that starts at [PLANET_FIRST_WAIT_MS] and doubles. Call it under [planetLock].
     */
    private fun readPlanet(): Planet {
        val held = listOfNotNull(planetNow, keptPlanet()).maxByOrNull { it.readAt }
        if (held != null && !due(held)) return held.also { planetNow = it }
        if (held == null && planetFailures > 0 && within(triedAt, minOf(PLANET_RETRY_MS, PLANET_FIRST_WAIT_MS shl minOf(planetFailures - 1, 10)))) {
            throw java.io.IOException("the public map's build is not known: $planetProblem")
        }
        val now = clock()
        triedAt = now
        runCatching { planetTried.parentFile.mkdirs(); planetTried.writeBytes(ByteArray(0)); planetTried.setLastModified(now) }
        planetRequests.incrementAndGet()
        val read = try { planetOf(ofmTileJson(), now) } catch (e: Exception) {
            planetFailures++
            planetProblem = e.toString()
            return held?.also { planetNow = it } ?: throw e
        }
        planetFailures = 0
        planetProblem = null
        planetNow = read
        val part = Http.partFile(planetFile)
        try {
            // Not Http.publish, which keeps a file that is there.
            part.writeText(read.text)
            part.setLastModified(now)
            Files.move(part.toPath(), planetFile.toPath(), StandardCopyOption.REPLACE_EXISTING)
        } catch (_: java.io.IOException) {
            part.delete()
            errors.incrementAndGet() // a full disk: in use all the same, and asked for again after a restart
        }
        return read
    }

    /**
     * OSM tile z/x/y: from a pack whose bounds hold the whole tile; else OpenFreeMap (below
     * [GLACIER_MIN_ZOOM] without its glacier polygons, see [withoutGlaciers]). A pack that covers
     * only part of the tile (its edge) would draw base layers that stop at the pack boundary, so there
     * the OpenFreeMap tile is used and the pack's outdoors-only layers (those OpenFreeMap lacks, such as
     * `outdoor_poi` and `natural_line`) are appended to it ([mergeMvtLayers]); the source is then
     * `pack+openfreemap`.
     */
    fun osm(z: Int, x: Int, y: Int): Tile? {
        if (!valid(z, x, y)) return null
        for (p in osms) if (p.complete(z, x, y)) p.tile(z, x, y)?.let { return Tile(it, "pack", false, p.registryIds, p.schema) }
        val partial = osms.mapNotNull { p -> p.tile(z, x, y)?.let { it to p.registryIds } }
        if (z > OSM_MAX_ZOOM) return partial.firstOrNull()?.let { (bytes, ids) -> Tile(bytes, "pack", false, ids, MapSchema.UNKNOWN) }
        val base = openFreeMap(z, x, y, planet()).let { t ->
            if (z >= GLACIER_MIN_ZOOM) t else withoutGlaciers(t.bytes).let { (bytes, dropped) ->
                if (dropped > 0) glaciersDropped.addAndGet(dropped.toLong())
                Tile(bytes, t.source, t.cached, t.provenance, t.schema, t.build)
            }
        }
        if (partial.isEmpty()) return base
        val merged = partial.fold(base.bytes) { acc, (bytes, _) -> mergeMvtLayers(acc, bytes) }
        val ids = SourceRegistry.builtIn.ordered(base.provenance + partial.flatMap { it.second })
        return Tile(merged, "pack+openfreemap", base.cached, ids, MapSchema.MIXED, base.build)
    }

    /** Where tile [id] of the planet build [build] is kept; an empty file says the host has none. */
    internal fun ofmFile(build: String, id: TileId): File = File(tileRoot, "openfreemap/$build/${id.z}/${id.x}/${id.y}.pbf")

    /** The OpenFreeMap build id and its TileJSON (`vector_layers` etc.), as cached for the live route. */
    fun openFreeMapTileJson(): Pair<String, Map<String, Any?>> = planetInUse().let { it.build to it.tileJson }

    /**
     * OpenFreeMap tile z/x/y (no pack lookup): from the disk cache, else fetched once (concurrent
     * requests share one fetch) with at most 4 requests in flight. Empty bytes: no tile there.
     * Shared by `/osm` and pack builds ([BuildRoutes]). T598: the tile is [from]'s; a caller that needs many of one build passes
     * the one it began with.
     */
    fun openFreeMap(z: Int, x: Int, y: Int, from: Planet = planetInUse()): Tile {
        require(valid(z, x, y) && z <= OSM_MAX_ZOOM) { "no OpenFreeMap tile $z/$x/$y" }
        val file = ofmFile(from.build, TileId(z, x, y))
        fun kept(): Tile? {
            if (!file.isFile) return null
            // T74: evicted between the check and the read: fetched again below.
            val bytes = try { file.readBytes() } catch (_: java.io.IOException) { return null }
            ofmCache.touch(file)
            return Tile(bytes, "openfreemap", true, OSM_REGISTRY_IDS, MapSchema.PUBLIC, from.build)
        }
        kept()?.let { return it }
        return join(once(osmInflight, file, ofmPool) {
            // T599: looked for again, as another asker's fetch may have ended since: the public host is asked once.
            kept() ?: run {
                val url = from.template.replace("{z}", "$z").replace("{x}", "$x").replace("{y}", "$y")
                ofmPermits.acquire()
                val raw = try { fetchOfm(url) } finally { ofmPermits.release() }
                ofmFetches.incrementAndGet()
                if (raw == null) ofmMissing.incrementAndGet()
                // No tile there (open ocean at high zoom): cache an empty tile, which MapLibre draws as nothing.
                val bytes = raw?.let { gunzipIfNeeded(it) } ?: ByteArray(0)
                file.parentFile.mkdirs()
                Http.partFile(file).also { it.writeBytes(bytes) }.let { Http.publish(it, file) }
                ofmCache.added(file)
                Tile(bytes, "openfreemap", false, OSM_REGISTRY_IDS, MapSchema.PUBLIC, from.build)
            }
        })
    }

    // ---- what the status box asks ----

    /**
     * Counts of tile sources for the DEM tiles at [demZoom] and OSM tiles at [osmZoom] covering [box],
     * and the attribution for exactly the data those tiles hold (`attribution`, HTML; `registryIds`):
     * a view of the Alps credits Copernicus and EGM2008, not 3DEP.
     */
    fun sourcesIn(box: BoundingBox?, demZoom: Int, osmZoom: Int): Map<String, Any?> {
        val ids = LinkedHashSet<String>()
        fun count(kind: String, z: Int, lookup: (TileId) -> Pair<String, List<String>>): Map<String, Int> {
            if (box == null) return emptyMap()
            val tiles = WebMercator.tilesCovering(box, z).take(MAX_STATUS_TILES)
            return tiles.map { t ->
                val key = "$kind/$t"
                val known = sourceOf[key]
                val (source, provenance) = if (known != null) known to (provenanceOf[key] ?: emptyList()) else lookup(t)
                ids += provenance
                source
            }.groupingBy { it }.eachCount().toSortedMap()
        }
        val dz = demZoom.coerceIn(0, LIVE_MAX_ZOOM)
        val oz = osmZoom.coerceIn(0, OSM_MAX_ZOOM)
        val dem = count("dem", dz) { t ->
            val pack = dems.firstOrNull { it.has(t.z, t.x, t.y) }
            when {
                pack != null -> "pack" to pack.registryIds
                t.z < LIVE_MIN_ZOOM -> "none" to emptyList()
                else -> readDemCache(t)?.let { it.source to it.provenance } ?: ("pending" to emptyList())
            }
        }
        val osm = count("osm", oz) { t ->
            val whole = osms.firstOrNull { it.complete(t.z, t.x, t.y) && it.has(t.z, t.x, t.y) }
            val part = osms.filter { it.has(t.z, t.x, t.y) }
            val ofmCached = planetNow?.let { ofmFile(it.build, t).isFile } == true
            when {
                whole != null -> "pack" to whole.registryIds
                ofmCached && part.isNotEmpty() -> "pack+openfreemap" to OSM_REGISTRY_IDS + part.flatMap { it.registryIds }
                ofmCached -> "openfreemap" to OSM_REGISTRY_IDS
                else -> "pending" to emptyList()
            }
        }
        val credited = SourceRegistry.builtIn.ordered(ids.filter { it in SourceRegistry.builtIn })
        return linkedMapOf(
            "demZoom" to dz,
            "osmZoom" to oz,
            "dem" to dem,
            "osm" to osm,
            "registryIds" to credited,
            "attribution" to SourceRegistry.builtIn.attributionHtml(credited),
        )
    }

    // ---- HTTP ----

    private val tileRe = Regex("^/(dem|osm|contours|shade)/(\\d+)/(\\d+)/(\\d+)\\.(png|pbf)$")
    private val glyphRe = Regex("^/glyphs/([^/]+)/(\\d+-\\d+)\\.pbf$")

    /** The phone style ([MapLibreStyle]) over these routes at [base], per contour unit; a few bases are cached. */
    private val styles = ConcurrentHashMap<Pair<String, ContourUnits>, String>()

    /**
     * The phone style for contour unit [u] and the map options in the query [q] (T50, [ServeMapOptions]): options
     * needing shade tiles point them at `/shade/` with the same options, a fixed interval rides on the contour URL.
     * Only the default options are cached.
     */
    private fun style(base: String, u: ContourUnits, textScale: Double, q: Map<String, String> = emptyMap()): String {
        val mapOptions = ServeMapOptions.parse(q, u)
        val default = mapOptions == MapOptions()
        if (default) styles[base to u]?.let { return it }
        val json = MapLibreStyle(
            MapLibreSources(
                demTiles = "$base/dem/{z}/{x}/{y}.png", demMinZoom = LIVE_MIN_ZOOM, demMaxZoom = LIVE_MAX_ZOOM,
                contourTiles = "$base/contours/{z}/{x}/{y}.pbf?units=${u.symbol}${ServeMapOptions.contourQuery(mapOptions)}",
                contourMinZoom = CONTOUR_MIN_ZOOM, contourMaxZoom = LIVE_MAX_ZOOM,
                osmTiles = "$base/osm/{z}/{x}/{y}.pbf", osmMinZoom = 0, osmMaxZoom = OSM_MAX_ZOOM,
                glyphs = "$base/glyphs/{fontstack}/{range}.pbf",
                attribution = osmAttributionHtml + " " + demAttributionHtml,
                sprite = "$base/sprite",
                shadeTiles = ServeMapOptions.shadeTiles(base, mapOptions), shadeMinZoom = LIVE_MIN_ZOOM, shadeMaxZoom = LIVE_MAX_ZOOM + 2,
            ),
            units = u,
            textScale = textScale,
            options = mapOptions,
        ).json()
        // Bases come from request headers on the standalone server: keep the cache small whatever they say.
        if (default && styles.size < 16) styles[base to u] = json
        return json
    }

    /**
     * The live routes as one handler. [base] gives the absolute URL prefix the phone style's tile URLs
     * use for a request: fixed for `devtool serve` (`http://127.0.0.1:<port>`), from the configured public
     * URL or the request's `Host` / `X-Forwarded-*` headers on the standalone server ([requestBase]).
     */
    fun handler(glyphDir: File, demoPage: File = File("tools/demo/index.html"), textScale: Double = 1.0, base: (HttpExchange) -> String): HttpHandler = HttpHandler { ex ->
        try {
            handle(ex, { u, q -> style(base(ex), u, textScale, q) }, glyphDir, demoPage)
        } catch (e: IllegalArgumentException) {
            reply(ex, ((e.message ?: e.toString()) + "\n").toByteArray(), "text/plain", status = 400) // T50: a bad map option
        } catch (e: Throwable) {
            errors.incrementAndGet()
            val cause = (e as? CompletionException)?.cause ?: e
            reply(ex, (cause.toString() + "\n").toByteArray(), "text/plain", status = 500)
        }
    }

    /**
     * Starts the live server on 127.0.0.1:[port] and prints one JSON line describing it. [extra] adds routes by path
     * prefix that need more than serverlib has (T167: devtool's `/print`, which renders through devtool's MapRenderer).
     */
    fun serve(port: Int, glyphDir: File, demoPage: File = File("tools/demo/index.html"), textScale: Double = 1.0, extra: Map<String, HttpHandler> = emptyMap()) {
        val base = "http://127.0.0.1:$port"
        val server = HttpServer.create(InetSocketAddress(InetAddress.getByName("127.0.0.1"), port), 128)
        server.executor = Executors.newFixedThreadPool(32)
        server.createContext("/", handler(glyphDir, demoPage, textScale) { base })
        for ((path, h) in extra) server.createContext(path, h)
        server.start()
        val stale = pruneStaleDemCaches() // only once the port is ours: a second server that fails to bind touches nothing
        pruneNorwayTiles() // T92: once per cache
        println(
            JsonWriter.write(
                mapOf(
                    "url" to "$base/", "live" to true, "phone" to "$base/phone", "stats" to "$base/stats",
                    "demPacks" to dems.map { it.file.path }, "osmPacks" to osms.map { it.file.path },
                    "cache" to cacheRoot.path, "glyphs" to glyphDir.path,
                    "staleCachesDeleting" to stale.map { it.name },
                ),
            ),
        )
    }

    /** `/build` jobs: region packs made from these live sources into [outDir], served under `/out/`. */
    private val buildsLazy = lazy { makeBuilds(this) }
    val builds: BuildRoutes by buildsLazy

    /**
     * For a graceful shutdown: cancels queued and running builds (their partial files are deleted) and
     * waits up to [waitMs] for them to stop. Returns the number of jobs cancelled.
     */
    fun cancelBuilds(waitMs: Long): Int = if (buildsLazy.isInitialized()) builds.cancelAll(waitMs) else 0

    /**
     * `GET /catalog` (T52): the packs in [outDir] with sizes and content hashes ([PackCatalog]). T202: its graph pass
     * builds through the routes' own planner ([RouteRoutes.planner]), so a route and the pass share one lock per pack.
     */
    val catalog: PackCatalog by lazy { PackCatalog(outDir, planner = { RouteRoutes.planner(this) }, afterGraphs = { PieceRoutes.pieces(this).fill() }) }

    private fun handle(ex: HttpExchange, style: (ContourUnits, Map<String, String>) -> String, glyphDir: File, demoPage: File) {
        val path = ex.requestURI.path
        if (RelayRoutes.handle(ex)) return // T72: /sync/relay (encrypted relay; before the sync peer)
        if (SyncRoutes.handle(ex)) return // T44: /sync/* (the always-on sync peer)
        if (path == "/trip-sync.js" || path == "/tools/demo/trip-sync.js") { // T92: the trip replica's pull side and waypoint editing
            val f = listOf(File(demoPage.absoluteFile.parentFile, "trip-sync.js"), File("tools/demo/trip-sync.js")).firstOrNull { it.isFile }
            return if (f == null) reply(ex, null, "text/plain") else reply(ex, f.readBytes(), "text/javascript; charset=utf-8")
        }
        if (path == "/controls.json" || path == "/tools/demo/controls.json") { // T208: the controls document (ADR 0053), from the registry
            return reply(ex, ControlsDocument.text().toByteArray(), "application/json; charset=utf-8")
        }
        if (RouteRoutes.handle(ex, this, demoPage)) return // T68: /route* (route planning in the browser), /trips.js
        if (path == "/build" || path.startsWith("/build/") || path == "/area") return builds.handle(ex, path) // T75: /area
        catalog.route(path, ex.requestMethod)?.let { (status, body) -> return reply(ex, JsonWriter.write(body).toByteArray(), "application/json", status) }
        if (path == BlockHashes.ROUTE || path.startsWith("${BlockHashes.ROUTE}/")) return blockHashes.handle(ex, path) // T581
        if (path.startsWith("/out/")) return ServeStatic.serve(ex, outDir, path.removePrefix("/out/"))
        SpriteSheets.route(path, outDir)?.let { (bytes, type) -> return reply(ex, bytes, type) }
        if (path == "/version") { // T74; T564: `server`
            val body = versions(glyphDir) + listOfNotNull(serverId()?.let { "server" to it })
            return reply(ex, JsonWriter.write(body).toByteArray(), "application/json")
        }
        if (path == AssetManifest.ROUTE) return reply(ex, assetManifest(glyphDir).json().toByteArray(), "application/json") // T74
        tileRe.matchEntire(path)?.let { m ->
            val (kind, zs, xs, ys) = m.destructured
            val z = zs.toInt(); val x = xs.toInt(); val y = ys.toInt()
            val started = System.nanoTime()
            val tile = when (kind) {
                "dem" -> dem(z, x, y)
                "osm" -> osm(z, x, y)
                "shade" -> shade(z, x, y, query(ex))
                else -> query(ex).let { q -> contours(z, x, y, unitsParam(q), q) }
            }
            record(kind, TileId(z, x, y), tile, started)
            val type = if (kind == "dem" || kind == "shade") "image/png" else "application/x-protobuf"
            ex.responseHeaders.add("X-Dystopo-Source", tile?.source ?: "none")
            // T74: the content version the phone keys this route's cache on (it re-checks `/version` when it changes).
            when (kind) {
                "dem" -> demVersion
                "osm" -> tile?.build?.let(::osmVersionOf) ?: osmVersion() // T598: the build the tile is of
                else -> null
            }?.let { ex.responseHeaders.add(VERSION_HEADER, it) }
            tile?.schema?.let { ex.responseHeaders.add(SCHEMA_HEADER, it.key) } // T564
            reply(ex, tile?.bytes, type)
            return
        }
        glyphRe.matchEntire(path)?.let { m ->
            // T74: a real range file or a 404, never an empty 200 (MapLibre counts zero bytes as a failed glyph load and the
            // map never reports loaded; a 404 is an empty range to it).
            // A range our fonts lack (no file for one of the style's fonts) is a valid PBF without glyphs, as the phone bundles them.
            val stack = URLDecoder.decode(m.groupValues[1], StandardCharsets.UTF_8).split(",").map { it.trim() }
            val range = m.groupValues[2]
            val file = stack.map { File(glyphDir, "$it/$range.pbf") }.firstOrNull { it.isFile && it.length() > 0 }
            val bytes = file?.let { runCatching { it.readBytes() }.getOrNull() }?.takeIf { it.isNotEmpty() }
                ?: stack.firstOrNull { it in MapLibreStyle.FONTS }?.takeIf { validGlyphRange(range) }?.let { emptyGlyphRange(it, range) }
            reply(ex, bytes, "application/x-protobuf")
            return
        }
        when (path) {
            "/", "/tools/demo/", "/tools/demo/index.html" -> {
                val html = if (demoPage.isFile) injectLive(demoPage.readText()) else null
                reply(ex, html?.toByteArray(), "text/html; charset=utf-8")
            }
            "/phone" -> reply(ex, PHONE_PAGE.toByteArray(), "text/html; charset=utf-8")
            "/style.json" -> query(ex).let { q -> reply(ex, style(unitsFor(q), q).toByteArray(), "application/json") }
            "/live/units" -> {
                val u = unitsFor(query(ex))
                reply(ex, JsonWriter.write(mapOf("units" to u.symbol, "name" to u.name.lowercase())).toByteArray(), "application/json")
            }
            "/live/info" -> reply(ex, JsonWriter.write(info()).toByteArray(), "application/json")
            "/live/sources" -> {
                val q = query(ex)
                val box = q["bbox"]?.split(',')?.mapNotNull { it.toDoubleOrNull() }?.takeIf { it.size == 4 }?.let { clampBox(it) }
                val dz = q["dz"]?.toIntOrNull() ?: 12
                val oz = q["oz"]?.toIntOrNull() ?: dz
                reply(ex, JsonWriter.write(sourcesIn(box, dz, oz)).toByteArray(), "application/json")
            }
            "/stats" -> reply(ex, JsonWriter.write(stats()).toByteArray(), "application/json")
            else -> reply(ex, null, "text/plain")
        }
    }

    /** `units=ft|m` when given, else the default at `lat`/`lon` ([UnitRegions]), else feet (the default view is Rainier). */
    private fun unitsFor(q: Map<String, String>): ContourUnits {
        unitsParam(q)?.let { return it }
        val lat = q["lat"]?.toDoubleOrNull()
        val lon = q["lon"]?.toDoubleOrNull()
        return if (lat != null && lon != null && lat.isFinite() && lon.isFinite()) UnitRegions.contourUnitsAt(lat, lon) else ContourUnits.FEET
    }

    /** T74: `units=` when given (an unknown value is a 400, not the default), else null. */
    private fun unitsParam(q: Map<String, String>): ContourUnits? {
        val raw = q["units"] ?: return null
        return parseUnits(raw.trim()) ?: throw IllegalArgumentException("units must be ft or m (got '$raw')")
    }

    private val demAttributionHtml: String get() = SourceRegistry.builtIn.attributionHtml(BestSource().registryIds)
    private val osmAttributionHtml: String get() = SourceRegistry.builtIn.attributionHtml(OSM_REGISTRY_IDS)

    fun info(): Map<String, Any?> = linkedMapOf(
        "live" to true,
        "demMinZoom" to LIVE_MIN_ZOOM, "demMaxZoom" to LIVE_MAX_ZOOM,
        "contourMinZoom" to CONTOUR_MIN_ZOOM, "contourMaxZoom" to LIVE_MAX_ZOOM,
        "osmMaxZoom" to OSM_MAX_ZOOM,
        "demAttribution" to demAttributionHtml,
        "osmAttribution" to osmAttributionHtml,
        "demPacks" to dems.map { it.describe() },
        "osmPacks" to osms.map { it.describe() },
        "versions" to linkedMapOf<String, Any?>("dem" to demVersion).also { v -> osmVersion()?.let { v["osm"] = it } }, // T74
    )

    /**
     * The demo page with the live settings injected ahead of its module script, so it needs no extra request to know it
     * is live; T208: with the controls document (ADR 0053, [ControlsDocument]) as `window.DYSTOPO_CONTROLS`, the same
     * document `tools/demo/controls.json` holds and `/controls.json` answers.
     */
    fun injectLive(html: String): String {
        val tag = "<script type=\"module\">"
        val at = html.indexOf(tag)
        val script = "<script>window.DYSTOPO_LIVE = ${JsonWriter.write(info())};\nwindow.DYSTOPO_CONTROLS = ${ControlsDocument.compact()};</script>\n"
        return if (at < 0) html else html.substring(0, at) + script + html.substring(at)
    }

    fun stats(): Map<String, Any?> = synchronized(timings) {
        linkedMapOf(
            "live" to true,
            "tiles" to timings.mapValues { (_, bySource) -> bySource.mapValues { it.value.json() } },
            "liveDemRendered" to liveGenerated.get(),
            "liveDemRenderMsAvg" to liveGenerated.get().takeIf { it > 0 }?.let { round1(liveGenerateMs.get().toDouble() / it) },
            "openfreemap" to mapOf(
                "fetches" to ofmFetches.get(), "missing" to ofmMissing.get(),
                "build" to planetNow?.build,
                // T598: requests for the TileJSON, when the one in use was read, and why the last request failed.
                "tileJson" to linkedMapOf("requests" to planetRequests.get(), "readAtMs" to planetNow?.readAt, "problem" to planetProblem),
                "glacierFeaturesDropped" to glaciersDropped.get(),
            ),
            "errors" to errors.get(),
            "shadeGeneration" to shadeStats.json(),
            "staleCachePrune" to synchronized(pruned) { pruned.toMap() },
            "graphs" to catalog.graphState(), // T202: the catalog's graph pass (built, failed, skipped, pending, ms, per pack)
            // T74: each tile store with its cap; `peakBytes` is the most it held after a trim.
            "caches" to linkedMapOf(
                "live" to liveCache.json(), "openfreemap" to ofmCache.json(),
                "derived" to derivedCache.json() + mapOf("hits" to derivedHits.get(), "made" to derivedMade.get()),
            ),
            "blockHashes" to if (blockHashesLazy.isInitialized()) blockHashes.json() else null, // T581
            // T92: the byte budget on the elevation readers' own downloads (SourceBudget), when one is installed.
            "sourceDownloads" to SourceBudget.current?.json(),
            "versions" to linkedMapOf<String, Any?>("dem" to demVersion, "osm" to osmVersion()),
            "inflight" to mapOf("dem" to demInflight.size, "osm" to osmInflight.size),
            "recent" to recent.toList(),
            "demPacks" to dems.map { it.describe() },
            "osmPacks" to osms.map { it.describe() },
            "cache" to cacheRoot.path,
            "tileCache" to tileRoot.path,
        )
    }

    private fun query(ex: HttpExchange): Map<String, String> =
        (ex.requestURI.rawQuery ?: "").split('&').filter { '=' in it }.associate {
            val (k, v) = it.split('=', limit = 2)
            URLDecoder.decode(k, StandardCharsets.UTF_8) to URLDecoder.decode(v, StandardCharsets.UTF_8)
        }

    private fun reply(ex: HttpExchange, body: ByteArray?, type: String, status: Int = 200) {
        val code = if (body == null) 404 else status
        val bytes = body ?: "not found\n".toByteArray()
        ex.responseHeaders.add("Content-Type", type)
        ex.responseHeaders.add("Access-Control-Allow-Origin", "*")
        ex.sendResponseHeaders(code, if (bytes.isEmpty()) -1 else bytes.size.toLong())
        if (bytes.isNotEmpty()) ex.responseBody.use { it.write(bytes) } else ex.close()
    }

    companion object {
        /** Live DEM tiles are rendered from this zoom (a z6 tile already spans ~30 Copernicus cells). */
        const val LIVE_MIN_ZOOM = 6
        /** Deepest live DEM zoom; contour tiles deeper than this overzoom it. */
        const val LIVE_MAX_ZOOM = 15
        const val CONTOUR_MIN_ZOOM = 8
        /** OpenFreeMap (like our packs) stops at z14; MapLibre overzooms beyond. */
        const val OSM_MAX_ZOOM = 14
        /** Bump when the live DEM rendering changes, so old cached tiles are not served. v2: one overview level and blend band per zoom. */
        const val CACHE_VERSION = "best-v2"

        /** T92: [pruneNorwayTiles]'s marker file under `live/` and its `staleCachePrune` key. */
        const val NORWAY_PRUNE_MARKER = "norway-zero-rule-pruned.txt"
        const val NORWAY_PRUNE = "norway-zero-rule"

        /** Kartverket's coverage box: west, south, east, north. */
        val NORWAY_BOX: DoubleArray get() = io.github.jasondorjeshort.dystopo.sources.elevation.NorwaySource.COVERAGE

        /** T74: bump when contour generation changes what it writes (the server's derived contour tiles; the phone's is `ContourCache.VERSION`). */
        const val CONTOUR_CACHE_VERSION = "v2"
        /** T74: bump when shade rendering changes (the phone's is `ContourCache.SHADE_VERSION`). */
        const val SHADE_CACHE_VERSION = "shade1"
        /** T74: the source label of a contour or shade tile answered from the derived cache. */
        const val DERIVED_CACHE = "derived-cache"
        /** T74: the response header carrying a tile route's content version ([versions]). */
        const val VERSION_HEADER = "X-Dystopo-Version"
        /** T564: the response header with an `/osm` tile's schema ([MapSchema.key]: `outdoors`, `public`, `mixed` or `unknown`). */
        const val SCHEMA_HEADER = "X-Dystopo-Schema"
        /** T564: the file in [outDir] holding [serverId]. */
        const val SERVER_ID_FILE = "server-id.txt"
        private val SERVER_ID = Regex("[0-9a-f]{32}")

        /**
         * T564: the identity [file] holds; made and written there when there is no file, or one that was read and holds something
         * else. Null when the file cannot be kept, or is there and cannot be read: it is left as it is and asked again next time.
         */
        internal fun readServerId(file: File): String? {
            fun read() = file.readText().trim().takeIf { SERVER_ID.matches(it) }
            return runCatching {
                file.absoluteFile.parentFile.mkdirs()
                if (file.exists()) {
                    read()?.let { return it }
                    file.delete() // read, and cut short or edited: not an identity
                }
                val id = ByteArray(16).also { java.security.SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it.toInt() and 0xff) }
                val part = Http.partFile(file).also { it.writeText("$id\n") }
                Http.publish(part, file)
                read() // another process's, when it was there first
            }.getOrNull()
        }
        const val MB = 1024L * 1024

        /** T74: `DYSTOPO_TILE_CACHE` (where `devtool serve` keeps rendered and fetched tiles), else [Caches.root]. */
        fun tileCacheFromEnv(): File = System.getenv("DYSTOPO_TILE_CACHE")?.takeIf { it.isNotBlank() }?.let { File(it) } ?: Caches.root

        /** T74: `<start>-<end>` of one 256-codepoint glyph block of the BMP (`0-255` ... `65280-65535`). */
        fun validGlyphRange(range: String): Boolean {
            val a = range.substringBefore('-').toIntOrNull() ?: return false
            val b = range.substringAfter('-').toIntOrNull() ?: return false
            return a >= 0 && a % 256 == 0 && b == a + 255 && b <= 65535
        }

        /** T74: a glyph range with no glyphs as a valid PBF (`glyphs { stacks { name, range } }`), as the phone's `EmptyGlyphs`. */
        fun emptyGlyphRange(font: String, range: String): ByteArray {
            fun field(tag: Int, bytes: ByteArray): ByteArray {
                val out = ByteArrayOutputStream()
                out.write(tag)
                var x = bytes.size
                while (x >= 0x80) { out.write((x and 0x7F) or 0x80); x = x ushr 7 }
                out.write(x)
                out.write(bytes)
                return out.toByteArray()
            }
            return field(0x0A, field(0x0A, font.toByteArray()) + field(0x12, range.toByteArray()))
        }

        /** 8 hex digits of SHA-256 over [text] (cache directory names). */
        fun hash8(text: String): String = sha256(text.toByteArray()).take(8)

        fun sha256(bytes: ByteArray): String =
            java.security.MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it.toInt() and 0xff) }

        /** Live DEM cache directories under [liveDir] from other versions than [CACHE_VERSION] (`best-v<n>`). */
        fun staleDemCaches(liveDir: File): List<File> =
            liveDir.listFiles { f -> f.isDirectory && f.name != CACHE_VERSION && STALE_CACHE_NAME.matches(f.name) }?.sortedBy { it.name } ?: emptyList()

        private val STALE_CACHE_NAME = Regex("best-v[0-9]+")
        const val OFM_TILEJSON = "https://tiles.openfreemap.org/planet"

        /** T598: fair use of the public host: its TileJSON is read at most once a day, and after a failure again in an hour. */
        const val PLANET_REREAD_MS = 24 * 3600_000L
        const val PLANET_RETRY_MS = 3600_000L

        /** With no build held there is no public map at all: tried again after this, doubled after each failure up to [PLANET_RETRY_MS]. */
        const val PLANET_FIRST_WAIT_MS = 10_000L

        /** Registry ids credited for OpenFreeMap tiles: the host, the schema and the data. */
        val OSM_REGISTRY_IDS = listOf("osm", "openmaptiles", "openfreemap")
        /** Credited for an OSM pack whose metadata names no provenance (our `tilebuild` packs: OSM data, OpenMapTiles-based schema). */
        val OSM_PACK_REGISTRY_IDS = listOf("osm", "openmaptiles")
        private const val MAX_STATUS_TILES = 400
        /** Tolerance for pack bounds against tile edges (PMTiles headers round to 1e-7 degrees). */
        const val EDGE_EPS_DEG = 1e-6

        /**
         * The latitude whose ground cell size every live DEM tile of a zoom uses to pick its GeoTIFF
         * overview level, halo and blend band. A per-tile choice (each tile's own latitude) can put two
         * neighbouring rows on different overview levels: a resampling seam. One value per zoom, as the
         * `tiles` export does for its area, removes that; 45° keeps the level within one step of each
         * tile's own between the equator and 60°.
         */
        const val LIVE_REFERENCE_LAT = 45.0

        /** Ground metres per pixel shared by every live DEM tile at [zoom] (see [LIVE_REFERENCE_LAT]). */
        fun referenceCellMeters(zoom: Int): Double = WebMercator.metersPerPixel(LIVE_REFERENCE_LAT, zoom, 256)

        /**
         * The URL prefix a client used to reach this server: `X-Forwarded-Proto` and `X-Forwarded-Host`
         * (set by a reverse proxy), else `Host`, else [fallback]. Header values that are not a plain
         * host[:port] are ignored, so a forged header cannot inject markup or paths into the style.
         */
        fun requestBase(ex: HttpExchange, fallback: String): String {
            val h = ex.requestHeaders
            val host = (h.getFirst("X-Forwarded-Host")?.substringBefore(',')?.trim() ?: h.getFirst("Host")?.trim())
                ?.takeIf { HOST_PORT.matches(it) } ?: return fallback
            val proto = h.getFirst("X-Forwarded-Proto")?.substringBefore(',')?.trim()?.lowercase()?.takeIf { it == "http" || it == "https" } ?: "http"
            return "$proto://$host"
        }

        private val HOST_PORT = Regex("[A-Za-z0-9.-]{1,253}(:[0-9]{1,5})?|\\[[0-9A-Fa-f:.]{2,45}](:[0-9]{1,5})?")

        /** `ft` / `m` (or `feet` / `meters` / `metres`) to a unit; null for anything else. */
        fun parseUnits(s: String?): ContourUnits? = when (s?.lowercase()) {
            "ft", "feet" -> ContourUnits.FEET
            "m", "meters", "metres" -> ContourUnits.METERS
            else -> null
        }

        /**
         * OpenFreeMap tiles below this zoom are served without glacier polygons (T66). OpenMapTiles drops the
         * small pieces of a glacier that a tile edge cuts off, per tile, so at z7 to z9 one tile shows a glacier
         * up to its edge and the next does not: a straight white edge on the hillshade (Everest at z9, the
         * Mont Blanc massif). Measured over 3x3 tiles at Everest and Mont Blanc, 15 to 40 % of the glacier
         * samples along tile seams had glacier on one side only at z7 to z9, 5 % at z10, 2 to 3 % at z11 and
         * z12 (where real glacier edges crossing the sample line account for most of it). Packs and the
         * outdoors profile are unaffected; z10 and deeper keep the fill.
         */
        const val GLACIER_MIN_ZOOM = 10

        /**
         * [tile] without the `landcover` features of class `ice` (glaciers), and how many were dropped. Other
         * layers keep their bytes; a tile that does not parse, or has no glacier, comes back unchanged.
         * T581: a change of what comes back here (or of [GLACIER_MIN_ZOOM]) raises `RULE` in [BlockHashes], or phones are told
         * that tiles hashed before it have not changed.
         */
        fun withoutGlaciers(tile: ByteArray): Pair<ByteArray, Int> {
            if (tile.isEmpty()) return tile to 0
            val layers = runCatching { mvtLayers(tile) }.getOrNull() ?: return tile to 0
            val index = layers.indexOfFirst { it.name == "landcover" }
            if (index < 0) return tile to 0
            val decoded = runCatching { VectorTile.decode(layers[index].bytes).layers.single() }.getOrNull() ?: return tile to 0
            val kept = decoded.features.filter { (it.properties["class"] as? Value.StringValue)?.value != "ice" }
            val dropped = decoded.features.size - kept.size
            if (dropped == 0) return tile to 0
            val out = ByteArrayOutputStream(tile.size)
            for ((i, l) in layers.withIndex()) {
                if (i != index) out.write(l.bytes) else if (kept.isNotEmpty()) out.write(VectorTile(listOf(decoded.copy(features = kept))).encode())
            }
            return out.toByteArray() to dropped
        }

        /** One top-level MVT layer: its name and its encoded bytes (field 3: tag, length, message). */
        class MvtLayerBytes(val name: String, val bytes: ByteArray)

        /**
         * Splits an MVT tile into its layers without decoding features. A tile is a protobuf message
         * whose only field is the repeated `layers` (3, length-delimited); each layer's `name` is its
         * field 1. Unknown top-level fields are skipped.
         */
        fun mvtLayers(tile: ByteArray): List<MvtLayerBytes> {
            val out = ArrayList<MvtLayerBytes>()
            var i = 0
            fun varint(): Long {
                var shift = 0
                var r = 0L
                while (true) {
                    val b = tile[i++].toInt() and 0xff
                    r = r or ((b and 0x7f).toLong() shl shift)
                    if (b < 0x80) return r
                    shift += 7
                }
            }
            while (i < tile.size) {
                val start = i
                val key = varint()
                when ((key and 7).toInt()) {
                    0 -> varint()
                    1 -> i += 8
                    5 -> i += 4
                    2 -> {
                        val len = varint().toInt()
                        val bodyStart = i
                        i += len
                        if ((key ushr 3) == 3L) {
                            out += MvtLayerBytes(layerName(tile, bodyStart, i), tile.copyOfRange(start, i))
                        }
                    }
                    else -> error("bad wire type in MVT at $start")
                }
            }
            return out
        }

        private fun layerName(tile: ByteArray, from: Int, to: Int): String {
            var i = from
            fun varint(): Long {
                var shift = 0
                var r = 0L
                while (true) {
                    val b = tile[i++].toInt() and 0xff
                    r = r or ((b and 0x7f).toLong() shl shift)
                    if (b < 0x80) return r
                    shift += 7
                }
            }
            while (i < to) {
                val key = varint()
                when ((key and 7).toInt()) {
                    0 -> varint()
                    1 -> i += 8
                    5 -> i += 4
                    2 -> {
                        val len = varint().toInt()
                        if ((key ushr 3) == 1L) return tile.decodeToString(i, i + len)
                        i += len
                    }
                    else -> return ""
                }
            }
            return ""
        }

        /**
         * [base] with the layers of [extra] whose names [base] does not have appended. Protobuf
         * repeated fields concatenate, so the result is a valid tile; a layer present in both keeps
         * only [base]'s copy (never two layers with one name).
         */
        fun mergeMvtLayers(base: ByteArray, extra: ByteArray): ByteArray {
            // Something that does not parse as a tile (truncated, not MVT) adds nothing: [base] as it is.
            val have = runCatching { mvtLayers(base).map { it.name }.toSet() }.getOrNull() ?: return base
            val add = (runCatching { mvtLayers(extra) }.getOrNull() ?: return base).filter { it.name !in have }
            if (add.isEmpty()) return base
            val out = ByteArrayOutputStream(base.size + add.sumOf { it.bytes.size })
            out.write(base)
            for (l in add) out.write(l.bytes)
            return out.toByteArray()
        }

        /** The status-box label for a live tile's provenance. */
        fun labelFor(provenance: List<String>): String = when {
            provenance.any { it == "3dep" || it == "3dep-1m" } -> "live-3dep"
            "swissalti3d" in provenance -> "live-swissalti" // T50: swissALTI3D inside `best` (T56)
            "kartverket-dtm" in provenance -> "live-kartverket" // T59
            "bev-als-dtm" in provenance -> "live-bev" // T59
            "hrdem" in provenance -> "live-hrdem" // T69
            "linz-dem" in provenance -> "live-linz" // T69
            "copernicus" in provenance -> "live-copernicus"
            else -> "live-nodata"
        }

        /**
         * The DEM tiles at min([demZoom], [maxZoom]) a pixel window at [demZoom] ([window] = x0, y0,
         * width, height in global pixels, as [ContourTiles.windowFor]) reads, clipped to the world.
         */
        fun demTilesFor(demZoom: Int, window: IntArray, maxZoom: Int, tileSize: Int = 256): List<TileId> {
            val az = min(demZoom, maxZoom)
            val shift = demZoom - az
            val n = 1 shl az
            fun tileOf(px: Int) = Math.floorDiv(px, tileSize) shr shift
            val x0 = tileOf(window[0]).coerceIn(0, n - 1)
            val x1 = tileOf(window[0] + window[2] - 1).coerceIn(0, n - 1)
            val y0 = tileOf(window[1]).coerceIn(0, n - 1)
            val y1 = tileOf(window[1] + window[3] - 1).coerceIn(0, n - 1)
            return (y0..y1).flatMap { y -> (x0..x1).map { x -> TileId(az, x, y) } }
        }

        private fun identityOf(file: File) = "${file.name}:${file.length()}:${file.lastModified()}"

        /** T581: the date a planet build's name begins with (`20260101_080001_pt`), ms; null when it begins otherwise. */
        fun buildDateMs(build: String): Long? = Regex("^(\\d{4})(\\d\\d)(\\d\\d)_(\\d\\d)(\\d\\d)(\\d\\d)(?!\\d)").find(build)?.destructured?.let { (y, mo, d, h, mi, s) ->
            runCatching { java.time.Instant.parse("$y-$mo-${d}T$h:$mi:${s}Z").toEpochMilli() }.getOrNull()
        }

        /** The tile URL template and build id (the path segment naming the planet build) from OpenFreeMap's TileJSON. */
        fun parseOfmTileJson(text: String): Pair<String, String> {
            val tiles = MiniJson.parseObject(text)["tiles"] as? List<*> ?: error("TileJSON without tiles")
            val template = tiles.firstOrNull() as? String ?: error("TileJSON without a tile URL")
            require("{z}" in template && "{x}" in template && "{y}" in template) { "unexpected tile URL $template" }
            val build = template.substringBefore("/{z}").substringAfterLast('/').filter { it.isLetterOrDigit() || it == '_' || it == '-' }
            require(build.isNotEmpty()) { "no build id in $template" }
            return template to build
        }

        fun gunzipIfNeeded(bytes: ByteArray): ByteArray =
            if (bytes.size >= 2 && bytes[0] == 0x1f.toByte() && bytes[1] == 0x8b.toByte()) GZIPInputStream(bytes.inputStream()).use { it.readAllBytes() }
            else bytes

        /** Clamps a page's [west, south, east, north] (which can run past ±180 on a wrapped map) to one world. */
        fun clampBox(b: List<Double>): BoundingBox? {
            val w = b[0].coerceIn(-180.0, 180.0)
            val e = b[2].coerceIn(-180.0, 180.0)
            val s = b[1].coerceIn(-WebMercator.MAX_LAT, WebMercator.MAX_LAT)
            val n = b[3].coerceIn(-WebMercator.MAX_LAT, WebMercator.MAX_LAT)
            return if (w < e && s < n) BoundingBox(w, s, e, n) else null
        }

        /** Every PMTiles pack to consult, in precedence order: the explicit ones, then the rest of [dir] by name. */
        fun findPacks(explicit: List<File>, dir: File = File("out")): Pair<List<File>, List<File>> {
            val all = (explicit.filter { it.isFile } + (dir.listFiles { f -> f.isFile && f.name.endsWith(".pmtiles") }?.sortedBy { it.name } ?: emptyList()))
                .distinctBy { it.canonicalPath }
            val dem = ArrayList<File>()
            val osm = ArrayList<File>()
            for (f in all) {
                val type = runCatching { PmtilesReader.open(FileRangeSource(f), Gzip.decompressors).header.tileType }.getOrNull() ?: continue
                when (type) {
                    TileType.PNG, TileType.WEBP -> dem += f
                    TileType.MVT -> osm += f
                    else -> {}
                }
            }
            // The outdoors profile carries more than the OpenMapTiles one: let it win where both cover.
            return dem to osm.sortedBy { if (it.name.contains("outdoors")) 0 else 1 }
        }

        /**
         * Renders one DEM tile from the `best` source the way `tiles` does: haloed window, cropped,
         * Terrarium PNG. The overview level, halo and blend band come from [referenceCellMeters] for
         * the zoom, never from the tile's own latitude, so all tiles of a zoom read the same level.
         */
        fun generateBest(t: TileId): LiveDem {
            val cell = referenceCellMeters(t.z)
            val tw = TileWindow(t, TileWindows.haloCells(BestSource.GLOBAL_FEATHER_METERS, cell))
            val result = OverviewLevels.withTarget(cell) { BestSource().fetch(tw.window, cell) }
            val grid = tw.interior(result.grid)
            val img = BufferedImage(grid.width, grid.height, BufferedImage.TYPE_INT_RGB)
            img.setRGB(0, 0, grid.width, grid.height, TileWindows.encodeTerrarium(grid), 0, grid.width)
            val png = ByteArrayOutputStream(grid.width * grid.height).also { check(ImageIO.write(img, "png", it)) { "no PNG writer" } }.toByteArray()
            return LiveDem(png, result.provenance)
        }

        /** GET [url]: the body on 200, null on 204/404, an exception otherwise. */
        fun httpGet(url: String): ByteArray? {
            val response = Http.get(url, mapOf("User-Agent" to "dystopo-devtool/0.1 (+https://github.com/jasondorjeshort/dystopo)", "Accept-Encoding" to "gzip"))
            return when (response.statusCode()) {
                200 -> response.body()
                204, 404 -> null
                else -> throw HttpStatusException(response.statusCode(), url)
            }
        }

        private fun <T> join(f: CompletableFuture<T>): T = try {
            f.join()
        } catch (e: CompletionException) {
            throw e.cause ?: e
        }

        private fun round1(x: Double) = if (x.isFinite()) Math.round(x * 10) / 10.0 else null

        private val PHONE_PAGE = """<!doctype html>
<html><head><meta charset="utf-8"><meta name="viewport" content="width=device-width, initial-scale=1">
<title>Dystopo phone style, live</title>
<script src="https://unpkg.com/maplibre-gl@5.24.0/dist/maplibre-gl.js"></script>
<link href="https://unpkg.com/maplibre-gl@5.24.0/dist/maplibre-gl.css" rel="stylesheet">
<style>html,body{margin:0;height:100%;background:#f6f1e4}#map{position:absolute;inset:0}</style></head>
<body><div id="map"></div><script>
// Contour and peak units: ?units=ft|m, else the default for where the view opens (feet in the US, metres elsewhere).
// Map options pass through to the style (T50): /phone?slope=on&night=on&contourInterval=100.
const h = location.hash.slice(1).split("/").map(Number), q = new URLSearchParams(location.search);
if (!q.get("units")) { q.set("lat", h.length >= 3 && h.every(isFinite) ? h[1] : 46.85); q.set("lon", h.length >= 3 && h.every(isFinite) ? h[2] : -121.76); }
window.map = new maplibregl.Map({container: "map", style: "/style.json?" + q, center: [-121.76, 46.85], zoom: 11, hash: true});
</script></body></html>
"""
    }
}
