package io.github.jasondorjeshort.dystopo.app

import io.github.jasondorjeshort.dystopo.areas.BlockCopy
import io.github.jasondorjeshort.dystopo.areas.BlockKey
import io.github.jasondorjeshort.dystopo.areas.BlockOrigin
import io.github.jasondorjeshort.dystopo.areas.BlockTiles
import io.github.jasondorjeshort.dystopo.areas.BlockVersion
import io.github.jasondorjeshort.dystopo.packs.HeldBlock
import io.github.jasondorjeshort.dystopo.packs.HeldPart
import io.github.jasondorjeshort.dystopo.packs.Holdings
import io.github.jasondorjeshort.dystopo.packs.PackArchiveInfo
import io.github.jasondorjeshort.dystopo.packs.PackBounds
import io.github.jasondorjeshort.dystopo.packs.PackCoverage
import io.github.jasondorjeshort.dystopo.packs.PackFileSet
import io.github.jasondorjeshort.dystopo.packs.PackNames
import io.github.jasondorjeshort.dystopo.packs.PackPrecedence
import io.github.jasondorjeshort.dystopo.packs.PackRoleZooms
import io.github.jasondorjeshort.dystopo.packs.VectorProfile
import io.github.jasondorjeshort.dystopo.pmtiles.Compression
import io.github.jasondorjeshort.dystopo.pmtiles.PmtilesHeader
import io.github.jasondorjeshort.dystopo.pmtiles.PmtilesReader
import io.github.jasondorjeshort.dystopo.pmtiles.TileIds
import io.github.jasondorjeshort.dystopo.tiff.ByteRangeSource
import java.io.ByteArrayInputStream
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.util.zip.GZIPInputStream

/** Positional reads from a local file; thread-safe (FileChannel positional reads don't move a shared cursor). */
class FileRangeSource(val file: File) : ByteRangeSource, AutoCloseable {
    private val channel: FileChannel = RandomAccessFile(file, "r").channel
    val size: Long = channel.size()

    override fun read(offset: Long, length: Int): ByteArray {
        val n = minOf(length.toLong(), (size - offset).coerceAtLeast(0)).toInt()
        val buf = ByteBuffer.allocate(n)
        var pos = offset
        while (buf.hasRemaining()) {
            val r = channel.read(buf, pos)
            if (r < 0) break
            pos += r
        }
        return buf.array().copyOf(buf.position())
    }

    override fun close() = channel.close()
}

val gunzip: (ByteArray) -> ByteArray = { bytes -> GZIPInputStream(ByteArrayInputStream(bytes)).use { it.readBytes() } }

/** T585: where the tiles of a [Pack] are read: its archive's file, or the blocks it was unpacked into. Every call is made under the pack's lock. */
interface PackTiles : AutoCloseable {
    val header: PmtilesHeader

    /** Tile bytes with the archive's tile compression undone, or null when absent. */
    fun tile(z: Int, x: Int, y: Int): ByteArray?

    /** The tile's stored bytes, without reading it where that can be told; null when absent. */
    fun sizeOf(z: Int, x: Int, y: Int): Long?
    fun has(z: Int, x: Int, y: Int): Boolean
    fun metadata(): Map<String, Any?>

    /** The ids of the tiles of zoom [z]. */
    fun ids(z: Int): Sequence<Long>
}

/** The tiles of an archive's file. [PmtilesReader] caches leaf directories in a plain HashMap, hence the pack's lock. */
private class ArchiveTiles(file: File) : PackTiles {
    private val source = FileRangeSource(file)
    private val reader = try { PmtilesReader.open(source, mapOf(Compression.GZIP to gunzip)) } catch (e: Exception) { source.close(); throw e }
    override val header get() = reader.header
    override fun tile(z: Int, x: Int, y: Int) = reader.tile(z, x, y)
    override fun sizeOf(z: Int, x: Int, y: Int) = reader.findEntry(z, x, y)?.length?.toLong()
    override fun has(z: Int, x: Int, y: Int) = reader.findEntry(z, x, y) != null
    override fun metadata() = reader.metadata()
    override fun ids(z: Int): Sequence<Long> {
        val ids = TileIds.zoomStart(z) until TileIds.zoomStart(z + 1)
        return reader.tileEntries().flatMap { e -> (maxOf(e.tileId, ids.first)..minOf(e.tileId + e.runLength - 1, ids.last)).asSequence() }
    }
    override fun close() = source.close()
}

/**
 * One opened PMTiles archive; every read goes through [lock]. T585: [file] may be gone, its tiles then come from the blocks it was
 * unpacked into ([PackTiles]), and its size, date and [identity] are those the file had: whatever is keyed by them stays as it is.
 */
class Pack(val name: String, val file: File, private val tiles: PackTiles, val bytes: Long, val modifiedMs: Long, identity: String?) : AutoCloseable {
    /** [identity] where it is known, though the file was given another date since. */
    constructor(name: String, file: File, identity: String? = null) : this(name, file, ArchiveTiles(file), file.length(), file.lastModified(), identity)

    /** [packIdentity] of the file. */
    val identity: String by lazy { identity ?: packIdentity(file) }
    val header get() = tiles.header
    val lock = Any()

    fun tile(z: Int, x: Int, y: Int): ByteArray? = synchronized(lock) { tiles.tile(z, x, y) }

    /** T600: the tile's stored bytes, without reading it. */
    fun sizeOf(z: Int, x: Int, y: Int): Long? = synchronized(lock) { tiles.sizeOf(z, x, y) }

    /** T585: the ids of its tiles of zoom [z]. */
    fun ids(z: Int): List<Long> = synchronized(lock) { tiles.ids(z).toList() }

    /**
     * T565b: the tiles of block [key] the archive holds whole: those its directory lists, inside its box ([coverage]). Reads the
     * directory (at most 85 lookups, kept leaves after the first), no tile.
     */
    fun blockTiles(key: BlockKey, coverage: PackCoverage, role: PackRoleZooms): BlockTiles {
        val top = minOf(key.holds, header.maxZoom)
        if (top < key.z || !PackPrecedence.overlaps(coverage, maxOf(key.z, header.minZoom), key.x, key.y, role) && key.z >= header.minZoom) return BlockTiles()
        val all = PackPrecedence.contains(coverage, key.z, key.x, key.y, role) // the root inside the box: every tile under it is
        var tiles = BlockTiles()
        synchronized(lock) {
            BlockTiles.forEach(key, top) { z, x, y ->
                if (z >= header.minZoom && (all || PackPrecedence.contains(coverage, z, x, y, role)) && this.tiles.has(z, x, y)) tiles = tiles.plus(BlockTiles.index(key, z, x, y))
            }
        }
        return tiles
    }

    val metadata: Map<String, Any?> by lazy { synchronized(lock) { runCatching { tiles.metadata() }.getOrDefault(emptyMap()) } }

    /** T602: an elevation map whose tiles at its edge are whole ([PackPrecedence.wholeElevation]); its metadata is read once. */
    val wholeElevation: Boolean by lazy { runCatching { PackPrecedence.wholeElevation(metadata) }.getOrDefault(false) }

    /** The `attribution` metadata field with any HTML tags removed. */
    val attribution: String
        get() = (metadata["attribution"] as? String).orEmpty().replace(Regex("<[^>]*>"), "").trim()

    override fun close() = tiles.close()
}

/**
 * The region packs the app shows: every usable pack on the device at once (T41), each a Terrarium DEM
 * archive and an optional OSM vector archive, plus glyph PBFs in `files/glyphs/<fontstack>/<range>.pbf`.
 * Packs live in `packs/` under the app's files dir or the app-specific external files dir, named
 * `<name>-dem.pmtiles` and `<name>-outdoors.pmtiles` ([PackNames]); the unnamed pair `dem.pmtiles` +
 * `osm.pmtiles` that tools/android-push-pack.ps1 pushes is the pack `default`.
 *
 * [TileService] asks [demFor] / [osmFor] per tile: where several archives answer it, in the order of the pick over what each
 * holds of the tile's block ([blockOf]; T565b, ADR 0089 item 5), an archive that holds only part of the tile after every one
 * that holds it whole ([Holdings.ranked]). The lookup ([holdings], `GET /holdings`) ranks them the same way.
 * The primary pack ([name], stored in `files/packs/active`, set by
 * [io.github.jasondorjeshort.dystopo.app.packs.PackManager.activate]) is where the map starts, the units seeding and what the
 * contour warm-up prepares; it decides no tile. [dem] and [osm] are its archives.
 *
 * T342: a map switched off ("Use on this phone" off) is not opened, so nothing that reads maps through this set (the tile
 * server, the terrain reads, search, routing, peers' tiles) sees it; [off] names those on the phone. The state is a field
 * of the map's area records ([io.github.jasondorjeshort.dystopo.app.areas.Areas.Record.off]) and, for a map no record
 * names, a list beside the stored primary ([OFF_FILE]); a primary that is off leaves the stored choice alone.
 */
class PackSet(val regions: List<Region>, val glyphDir: File?, val name: String? = null, val world: Pack? = null, val notOpened: List<NotOpened> = emptyList(), val off: List<String> = emptyList()) {
    /**
     * T352: an archive [open] left closed: [pack] its pack, [archive] `dem` or `osm`, [file] its name, [reason] why (the
     * exception, or `short: <bytes> of <expected> bytes`), [dropped] whether the whole pack is left out (`GET /packs` `notOpened`).
     */
    class NotOpened(val pack: String, val archive: String, val file: String, val reason: String, val dropped: Boolean) {
        fun json(): Map<String, Any?> = linkedMapOf("pack" to pack, "archive" to archive, "file" to file, "reason" to reason, "dropped" to dropped)
        val line: String get() = "map $pack not opened: $archive $file: $reason" + if (dropped) " (the map is left out)" else " (the map opens without it)"
    }

    /** T585: the archives of a file's area ([io.github.jasondorjeshort.dystopo.app.packs.FileAreas]), opened beside the packs under a name no pack can have. */
    class Mount(val name: String, val dem: Archive?, val vector: Archive?, /** T587: the pack it was, whose place as the primary one it keeps. */ val pack: String? = null) {
        /** [open] gives the pack under its label; [file] names it, there or not. */
        class Archive(val file: File, val open: (String) -> Pack)
    }

    /** One pack's opened archives. */
    class Region(val name: String, val dem: Pack?, val osm: Pack?, val primary: Boolean) {
        val demCoverage: PackCoverage? = dem?.let { coverage(name, it, vector = false) }
        val osmCoverage: PackCoverage? = osm?.let { coverage(name, it, vector = true) }

        /**
         * T569: the one date of its elevation, for the pick (step 4), the terrain reads and the blend at its edge: when the file
         * came to the phone. An elevation archive names no date of its data, the map data beside it says nothing of the ground, and
         * a downloaded area's elevation is dated the same way (when it was fetched).
         */
        val dateMs: Long by lazy { dem?.modifiedMs ?: 0L }

        /** T565b: when its map data was made, else when its file came to the phone. */
        val osmDateMs: Long by lazy { osm?.let { PackPrecedence.dataMs(it.metadata) ?: it.modifiedMs } ?: 0L }
        internal val demId: String by lazy { "map:$name@" + (dem?.let { it.identity } ?: "none") }
        internal val osmId: String by lazy { "map:$name@" + (osm?.let { it.identity } ?: "none") }

        /** T565b: the map as the lookup's holding, its parts of a block by the tiles its archives hold. */
        val holding: Holdings.Holding by lazy {
            fun stored(c: PackCoverage?) = c?.let { Holdings.Stored(it.minZoom, it.maxZoom, it.bounds, it.wholeTiles, it.peaks) }
            lateinit var h: Holdings.Holding
            h = Holdings.Holding(
                name, Holdings.Kind.MAP, stored(osmCoverage), stored(demCoverage), osmCoverage?.profile ?: VectorProfile.UNKNOWN, chosen = primary, dateMs = if (osm != null) osmDateMs else dateMs,
                parts = { key ->
                    val role = Holdings.Role.of(key.layer)
                    val vector = role == Holdings.Role.VECTOR
                    val pack = if (vector) osm else dem
                    if (pack == null) emptyList() else {
                        val tiles = pack.blockTiles(key, if (vector) osmCoverage!! else demCoverage!!, role.zooms)
                        val data = if (vector) PackPrecedence.dataMs(pack.metadata) else null
                        listOf(HeldPart(BlockCopy(if (vector) osmId else demId, "map:$name", tiles.depth(key), h.rank(role), BlockVersion(dataMs = data), if (vector) pack.modifiedMs else dateMs, BlockOrigin.PACK), tiles, setOf(h.id)))
                    }
                },
                demDateMs = dateMs,
            )
            h
        }
    }

    /** The primary pack (or the first one when none is stored); T65: always one with a DEM (vector-only packs are never primary). */
    val primary: Region? = regions.firstOrNull { it.name == name && it.dem != null } ?: regions.firstOrNull { it.dem != null }

    /** The primary pack's DEM and vector archives. */
    val dem: Pack? get() = primary?.dem
    val osm: Pack? get() = primary?.osm

    private val demRegions = regions.filter { it.dem != null }.sortedWith(compareBy({ -it.demCoverage!!.maxZoom }, { -it.dateMs }, { it.name }))
    private val osmRegions = regions.filter { it.osm != null }.sortedWith(compareBy({ -it.osmCoverage!!.maxZoom }, { -it.osmDateMs }, { it.name }))
    private val demHoldings = demRegions.map { it.holding }
    private val osmHoldings = osmRegions.map { it.holding }
    private val demCoverage = demRegions.map { it.demCoverage!! }

    /** T264: the world overview's coverage, last: it answers a tile only where no pack ahead of it holds the whole tile. */
    private val worldCoverage: PackCoverage? = world?.let { coverage(WORLD_NAME, it, vector = true) }
    private val worldHolding: Holdings.Holding? = worldCoverage?.let { Holdings.Holding(WORLD_NAME, Holdings.Kind.OVERVIEW, Holdings.Stored(it.minZoom, it.maxZoom, it.bounds, it.wholeTiles), null, it.profile) }

    /** DEM and vector archives of every pack, the deeper first (which of two answers a tile is [demFor]'s and [osmFor]'s); T264: the built-in world overview last among the vector ones. */
    val demPacks: List<Pack> = demRegions.map { it.dem!! }
    val osmPacks: List<Pack> = osmRegions.map { it.osm!! } + listOfNotNull(world)

    /**
     * T565b: the pick of a block over everything the phone holds, kept by the tile service ([HeldPicks], which sets this); until
     * then, and in a test, the pick over the maps alone, worked out each time.
     */
    @Volatile var blockOf: (BlockKey) -> HeldBlock = { key -> Holdings.block(key, regions.map { it.holding }) }

    /** Every archive of [role] answering tile z/x/y by [zooms], best first ([Holdings.ranked]). */
    private fun candidates(role: Holdings.Role, z: Int, x: Int, y: Int, zooms: PackRoleZooms): List<Pack> {
        val from = if (role == Holdings.Role.DEM) demHoldings else osmHoldings + listOfNotNull(worldHolding)
        return Holdings.ranked(role, z, x, y, from, zooms, blockOf).first // T41: one holding all of it (the overview too) before one clipped there
            .map { m -> if (m.holding === worldHolding) world!! else regions.first { it.holding === m.holding }.let { r -> if (role == Holdings.Role.DEM) r.dem!! else r.osm!! } }
    }

    private val worldId: String by lazy { "map:$WORLD_NAME@" + (world?.let { it.identity } ?: "none") }

    /** T565b: the name of [h]'s archive of [role] as a copy, `map:<name>@<identity>` ([HeldBlock]); the overview's too, which is in no block. */
    fun copyOf(h: Holdings.Holding, role: Holdings.Role): String =
        regions.firstOrNull { it.holding === h }?.let { if (role == Holdings.Role.DEM) it.demId else it.osmId } ?: worldId

    /** T565b: tile z/x/y of the archive [copyOf] names [copy]; null when it lacks it or is not open. */
    fun read(copy: String, role: Holdings.Role, z: Int, x: Int, y: Int): ByteArray? =
        (if (role == Holdings.Role.DEM) regions.firstOrNull { it.demId == copy }?.dem else regions.firstOrNull { it.osmId == copy }?.osm ?: world?.takeIf { copy == worldId })?.tile(z, x, y)

    /** T568: [t], a map's elevation tile its box cuts, is whole all the same ([Pack.wholeElevation]). */
    fun holdsWhole(t: HeldTile): Boolean = t.ofMap && regions.firstOrNull { it.demId == t.copy }?.dem?.wholeElevation == true

    /** T600: the stored size of vector tile z/x/y of the archive [copyOf] names [copy], from its directory; null when it lacks it. */
    fun sizeOf(copy: String, z: Int, x: Int, y: Int): Long? = (regions.firstOrNull { it.osmId == copy }?.osm ?: world?.takeIf { copy == worldId })?.sizeOf(z, x, y)

    /** The pack name an archive belongs to (T264: [WORLD_NAME] for the world overview). */
    fun packOf(p: Pack): String? = if (p === world) WORLD_NAME else regions.firstOrNull { it.dem === p || it.osm === p }?.name

    /** T264: the archive answering vector tile z/x/y is the built-in world overview (the chip's "from the world overview"). */
    fun worldAnswers(z: Int, x: Int, y: Int): Boolean = world != null && osmFor(z, x, y) === world

    /** The DEM archive that answers tile z/x/y (role DEM, or CONTOUR for 512-px contour tiles); null outside every pack. */
    fun demFor(z: Int, x: Int, y: Int, role: PackRoleZooms = PackRoleZooms.DEM): Pack? = candidates(Holdings.Role.DEM, z, x, y, role).firstOrNull()

    /** Every DEM archive overlapping tile z/x/y, best first (the next ones are fallbacks when the first has nothing there). */
    fun demCandidates(z: Int, x: Int, y: Int, role: PackRoleZooms = PackRoleZooms.DEM): List<Pack> =
        candidates(Holdings.Role.DEM, z, x, y, role)

    /** True when contour tile z/x/y lies wholly inside one DEM archive. */
    fun demContains(z: Int, x: Int, y: Int, role: PackRoleZooms = PackRoleZooms.CONTOUR): Boolean =
        demCoverage.any { PackPrecedence.contains(it, z, x, y, role) }

    /** The vector archive that answers tile z/x/y, or null. */
    fun osmFor(z: Int, x: Int, y: Int): Pack? = osmCandidates(z, x, y).firstOrNull()

    fun osmCandidates(z: Int, x: Int, y: Int): List<Pack> = candidates(Holdings.Role.VECTOR, z, x, y, PackRoleZooms.VECTOR)

    /**
     * T354: the opened maps and the world overview as the lookup's holdings ([Holdings.tile]): each map's vector and elevation
     * archives' zooms and boxes, and T565b the tiles they hold of a block. The maps that are off are not opened:
     * `Areas.lookupHoldings` lists them.
     */
    fun holdings(): List<Holdings.Holding> = regions.map { it.holding } + listOfNotNull(worldHolding)

    /** Every opened archive of the downloaded packs (T264: the world overview is not one; [close] closes it too). */
    val archives: List<Pack> get() = regions.flatMap { listOfNotNull(it.dem, it.osm) }

    fun close() = (archives + listOfNotNull(world)).forEach { runCatching { it.close() } }

    /**
     * `/health`, `/stats`, `GET /packs`'s `inUse`: the packs in use, with their place by depth (`demRank`, `osmRank`). T264: the
     * built-in world overview last, `builtIn` true (no area row, Storage row or delete reaches it).
     */
    fun json(): List<Map<String, Any?>> = regions.map { r ->
        linkedMapOf(
            "name" to r.name, "primary" to (r === primary),
            "demRank" to demRegions.indexOf(r).takeIf { it >= 0 }, "osmRank" to osmRegions.indexOf(r).takeIf { it >= 0 },
            "osmProfile" to r.osmCoverage?.profile?.label,
            "dem" to r.dem?.file?.name, "osm" to r.osm?.file?.name,
        )
    } + listOfNotNull(
        world?.let { w ->
            linkedMapOf(
                "name" to WORLD_NAME, "primary" to false, "demRank" to null, "osmRank" to osmRegions.size,
                "osmProfile" to worldCoverage?.profile?.label, "dem" to null, "osm" to w.file.name, "builtIn" to true,
                "minZoom" to w.header.minZoom, "maxZoom" to w.header.maxZoom, "bytes" to w.bytes,
            )
        },
    )

    companion object {
        const val PACKS_DIR = "packs"
        const val ACTIVE_FILE = "active"

        /**
         * T264: the built-in world overview (Natural Earth, z0 to z5, `tilebuild --natural-earth-only`), copied from the APK into
         * the files dir by [io.github.jasondorjeshort.dystopo.app.firstrun.WorldOverview], outside [PACKS_DIR] so no pack list,
         * Storage row or delete sees it.
         */
        const val WORLD_FILE = "world-outdoors.pmtiles"
        const val WORLD_NAME = "world"

        private fun coverage(pack: String, p: Pack, vector: Boolean): PackCoverage {
            val h = p.header
            return PackCoverage(
                pack = pack, minZoom = h.minZoom, maxZoom = h.maxZoom,
                bounds = PackBounds(h.minLon, h.minLat, h.maxLon, h.maxLat),
                profile = if (vector) PackPrecedence.vectorProfile(p.metadata) else VectorProfile.UNKNOWN,
                wholeTiles = if (vector) PackPrecedence.wholeTiles(p.metadata) else p.wholeElevation, // T572d: elevation too
                peaks = vector && PackPrecedence.hasPeaks(p.metadata),
            )
        }

        /** T587: whether a file in a packs folder belongs to an area ([io.github.jasondorjeshort.dystopo.app.packs.FileAreas.claims]): then it is of no pack. */
        @Volatile var claimed: (File) -> Boolean = { false }

        /** Every pack in [roots] (`<root>/packs/`), the first root winning when a file name repeats. */
        fun catalog(roots: List<File>): List<PackFiles> {
            val files = LinkedHashMap<String, File>()
            for (root in roots) {
                File(root, PACKS_DIR).listFiles()?.filter { it.isFile && !claimed(it) }?.forEach { f -> if (f.name !in files) files[f.name] = f }
            }
            return PackNames.group(files.keys).map { set -> PackFiles(set.name, set.dem?.let(files::get), set.vector?.let(files::get)) }
        }

        fun storedActive(roots: List<File>): String? =
            roots.firstOrNull()?.let { File(it, "$PACKS_DIR/$ACTIVE_FILE") }?.takeIf { it.isFile }?.readText()?.trim()?.ifEmpty { null }

        fun storeActive(roots: List<File>, name: String) {
            val f = File(roots.first(), "$PACKS_DIR/$ACTIVE_FILE")
            f.parentFile?.mkdirs()
            f.writeText(name + "\n")
        }

        /**
         * T342: the list beside [ACTIVE_FILE] of the maps that are off, one name a line. T444c (spec §3): every off map (its want's
         * `off`, written by `PackManager.setOff` and at the import), so a build before the want store, which reads only this file
         * and the records it cannot see under the stubs, keeps it off too.
         */
        const val OFF_FILE = "off"

        /** T342: the names in [OFF_FILE]; empty when there is none. */
        fun storedOff(roots: List<File>): Set<String> =
            roots.firstOrNull()?.let { File(it, "$PACKS_DIR/$OFF_FILE") }?.takeIf { it.isFile }?.readLines()?.map { it.trim() }?.filter { it.isNotEmpty() }?.toSet().orEmpty()

        /** T342: [name] added to or taken from [OFF_FILE] (the file goes when it would be empty). */
        fun storeOff(roots: List<File>, name: String, off: Boolean) {
            val now = storedOff(roots)
            val next = if (off) now + name else now - name
            if (next == now) return
            val f = File(roots.first(), "$PACKS_DIR/$OFF_FILE")
            if (next.isEmpty()) { f.delete(); return }
            f.parentFile?.mkdirs()
            f.writeText(next.sorted().joinToString("\n", postfix = "\n"))
        }

        /** T342: every map that is off: those in [OFF_FILE] and those an area record marks off (T444c: a pack want in `wants.json`). */
        fun offNames(roots: List<File>): Set<String> =
            storedOff(roots) + roots.firstOrNull()?.let { io.github.jasondorjeshort.dystopo.app.areas.offPacksIn(File(it, io.github.jasondorjeshort.dystopo.app.areas.Areas.DIR)) }.orEmpty()

        /**
         * Opens every pack that has a DEM whose archives open and are complete (a truncated vector archive is
         * left out, the pack's DEM still shows), and (T65) every vector-only pack whose archive opens and is
         * complete. [skip] names packs to leave closed (being deleted); T342: [off] the maps that are off, left closed too.
         */
        fun open(roots: List<File>, skip: Set<String> = emptySet(), off: Set<String> = offNames(roots), mounts: List<Mount> = emptyList()): PackSet {
            val onPhone = catalog(roots).filter { it.name !in skip }
            val packs = onPhone.filter { it.name !in off } // T342
            val active = storedActive(roots)
            val was = mounts.firstOrNull { m -> m.pack != null && m.pack == active && m.dem != null && packs.none { it.name == active } } // T587: the primary pack is an area by now
            val stored = if (was != null) null else PackNames.chooseActive(packs.map { PackFileSet(it.name, it.dem?.name, it.vector?.name) }, active)
            val glyphs = roots.map { File(it, "glyphs") }.firstOrNull { it.isDirectory }
            val failed = HashMap<File, String>() // T352: why an archive stayed closed
            fun open(file: File?, label: String, by: (String, File) -> Pack = { l, f -> Pack(l, f) }): Pack? {
                val f = file ?: return null
                val p = try {
                    by(label, f)
                } catch (e: Exception) {
                    failed[f] = e.javaClass.simpleName + (e.message?.let { ": $it" } ?: "")
                    return null
                }
                val expected = PackArchiveInfo.expectedBytes(p.header)
                if (p.bytes < expected) {
                    p.close()
                    failed[f] = "short: ${p.bytes} of $expected bytes"
                    return null
                }
                return p
            }
            val notOpened = ArrayList<NotOpened>()
            // T65: a vector-only pack (a server's single-file pack) is opened too: its map data is drawn wherever it is
            // the best vector archive, over another pack's DEM or the online one; it is never primary.
            val regions = packs.mapNotNull { set ->
                val dem = open(set.dem, "dem")
                val osm = open(set.vector, "osm")
                val dropped = dem == null && (set.dem != null || osm == null)
                for ((f, label) in listOf(set.dem to "dem", set.vector to "osm")) if (f != null) failed[f]?.let { notOpened += NotOpened(set.name, label, f.name, it, dropped) }
                if (dropped) {
                    osm?.close()
                    return@mapNotNull null
                }
                Region(set.name, dem, osm, primary = dem != null && set.name == stored)
            }
            val filed = mounts.mapNotNull { m -> // T585
                val dem = m.dem?.let { a -> open(a.file, "dem") { l, _ -> a.open(l) } }
                val osm = m.vector?.let { a -> open(a.file, "osm") { l, _ -> a.open(l) } }
                val none = dem == null && osm == null
                for ((a, label) in listOf(m.dem to "dem", m.vector to "osm")) a?.let { failed[it.file]?.let { why -> notOpened += NotOpened(m.name, label, a.file.name, why, none) } }
                if (none) null else Region(m.name, dem, osm, primary = m === was && dem != null)
            }
            val primary = filed.firstOrNull { it.primary }?.name ?: stored?.takeIf { s -> regions.any { it.name == s && it.dem != null } } ?: (regions + filed).firstOrNull { it.dem != null }?.name
            // T264: the world overview, from the first root only (where the copy puts it); absent until the first start's copy lands.
            val world = roots.firstOrNull()?.let { File(it, WORLD_FILE) }?.takeIf { it.isFile }?.let { open(it, WORLD_NAME) }
            roots.firstOrNull()?.let { File(it, WORLD_FILE) }?.let { f -> failed[f]?.let { notOpened += NotOpened(WORLD_NAME, "osm", f.name, it, dropped = true) } }
            if (notOpened.isNotEmpty()) runCatching { android.util.Log.w("Dystopo", "PackSet.open: " + notOpened.joinToString("; ") { it.line }) } // T352: one logcat line (none in JVM tests)
            return PackSet(regions + filed, glyphs, primary, world, notOpened, onPhone.map { it.name }.filter { it in off }) // T342: off maps are filtered before opening, so never in notOpened
        }
    }
}

/** A pack's files on disk (either may be missing). */
class PackFiles(val name: String, val dem: File?, val vector: File?) {
    val files: List<File> get() = listOfNotNull(dem, vector)
}
