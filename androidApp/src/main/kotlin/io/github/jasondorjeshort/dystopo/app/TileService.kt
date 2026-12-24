package io.github.jasondorjeshort.dystopo.app

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Process
import io.github.jasondorjeshort.dystopo.app.online.OnlineFetcher
import io.github.jasondorjeshort.dystopo.app.online.OnlineService
import io.github.jasondorjeshort.dystopo.app.online.DirectSources
import io.github.jasondorjeshort.dystopo.app.online.DirectTrace
import io.github.jasondorjeshort.dystopo.app.options.ShadeService
import io.github.jasondorjeshort.dystopo.app.online.OnlineTiles
import io.github.jasondorjeshort.dystopo.areas.BlockKey
import io.github.jasondorjeshort.dystopo.areas.BlockPick
import io.github.jasondorjeshort.dystopo.areas.MapSchema
import io.github.jasondorjeshort.dystopo.dem.MergedTile
import io.github.jasondorjeshort.dystopo.dem.Terrarium
import io.github.jasondorjeshort.dystopo.dem.TileWindows
import io.github.jasondorjeshort.dystopo.geo.BoundingBox
import io.github.jasondorjeshort.dystopo.geo.WebMercator
import io.github.jasondorjeshort.dystopo.maplibre.MapLibreSources
import io.github.jasondorjeshort.dystopo.maplibre.MapLibreStyle
import io.github.jasondorjeshort.dystopo.maplibre.MapOptions
import io.github.jasondorjeshort.dystopo.mvt.EdgeTile
import io.github.jasondorjeshort.dystopo.packs.HeldBlock
import io.github.jasondorjeshort.dystopo.packs.Holdings
import io.github.jasondorjeshort.dystopo.packs.PackPrecedence
import io.github.jasondorjeshort.dystopo.packs.PackRoleZooms
import io.github.jasondorjeshort.dystopo.png.Inflate
import io.github.jasondorjeshort.dystopo.png.TerrariumPngDecoder
import io.github.jasondorjeshort.dystopo.tiff.Decompressor
import io.github.jasondorjeshort.dystopo.tiles.BitmapImageDecoder
import io.github.jasondorjeshort.dystopo.tiles.ContourBuildCancelled
import io.github.jasondorjeshort.dystopo.tiles.ContourTileOptions
import io.github.jasondorjeshort.dystopo.tiles.ContourTileStats
import io.github.jasondorjeshort.dystopo.tiles.ShadeTiles
import io.github.jasondorjeshort.dystopo.tiles.ContourTiles
import io.github.jasondorjeshort.dystopo.tiles.ContourWarmupProgress
import io.github.jasondorjeshort.dystopo.tiles.DemPyramid
import io.github.jasondorjeshort.dystopo.tiles.ImageDecoder
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.RandomAccessFile
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutionException
import java.util.concurrent.Semaphore
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.zip.CRC32
import java.util.zip.Inflater

/**
 * T57: the tile counters `/stats` reports, kept by [DystopoApp] across tile service reopens (a pack install,
 * a sync that changes settings, `/reload`), so they count since the app started, not since the last reopen.
 * T65: the shade (`shadeGeneration`) and cliff (`cliffs`) counters too.
 */
class TileCounters {
    val dem = SourceCounters()
    val demSynthesized = AtomicLong()
    val osm = SourceCounters()
    val contours = SourceCounters()
    val glyphs = SourceCounters()
    val contourGen = ContourTileStats(keepRecent = 48)
    val contourCacheHits = AtomicLong()
    val contourWaits = AtomicLong()
    val demSynthesis = Timing()

    /** Tile services opened with these counters (1 + reloads). */
    val serviceOpens = AtomicLong()

    /** T144: tile services whose packs are closed (the last reader released them after a reload); `open` is the difference. */
    val serviceCloses = AtomicLong()

    /** T144: old services whose close waited for a reader still in them (the deferred close). */
    val deferredCloses = AtomicLong()

    /** T65: hillshade and slope tiles (`shadeGeneration`) and cliff rewrites (`cliffs`), cumulative like the rest. */
    val shade = io.github.jasondorjeshort.dystopo.app.options.ShadeCounters()
    val cliffs = CliffCounters()

    /**
     * T98: contour tiles whose sampled DEM was all NaN although a DEM pack's bounds overlap them
     * (`contourGeneration.noDemOverPack`). The pack has elevations there, so such a tile is a bug: the z8 tiles over the
     * Rainier pack with the server unreachable were exactly that, served as empty tiles the map then kept. T106: only
     * when the pack itself has an elevation in the tile's window ([noDemWherePackHasData]); a tile inside a pack's box
     * where the pack has none either (the sea off a coast) is no defect and is not counted.
     */
    val contourNoDemOverPack = TileTally()
}

/**
 * T106 (a T98 follow-up): whether a contour tile sampled with no elevation at all ([grid] all NaN) over the DEM packs whose
 * bounds overlap it is the T98 defect: true when one of [packWindows] (each such pack's own elevations in the tile's
 * window, read from its first zoom up) has a value. A pack's box is a box: off a coast the pack has no data either, and
 * an empty contour tile there is right. [packWindows] is read only when the grid is all NaN. Pure, tested.
 */
internal fun noDemWherePackHasData(grid: FloatArray, packWindows: Sequence<FloatArray>): Boolean =
    grid.all { it.isNaN() } && packWindows.any { w -> w.any { !it.isNaN() } }

/**
 * T565b: one copy's tile [z]/[x]/[y] of [role] on the phone, as [HeldTiles.read] and [HeldTiles.at] give it. [how] it holds it,
 * [up] how many zooms over the tile asked for it is (0: that tile; else its ancestor, to cut from), [copy] the copy's name (a
 * map's archive `map:<name>@<identity>`, any other the held reader's `<source>/<route>[@<version>]`), [holders] who holds it
 * ([Holdings.Holding.id]), [schema] a map tile's schema (null for elevation).
 */
class HeldTile internal constructor(
    val role: Holdings.Role, val how: How, val up: Int, val copy: String, val z: Int, val x: Int, val y: Int, val holders: Set<String>,
    schema: () -> MapSchema?, load: () -> ByteArray?, next: () -> HeldTile?,
) {
    enum class How(val word: String) {
        /** The copy picked for the block ([HeldBlock.pick]) holds it whole. */
        PICK("pick"),
        /** The pick lacks it here; the next copy that holds it whole. */
        HOLDER("holder"),
        /** A tile kept from looking at the map online: in no block, not in [HeldPicks.generation]. */
        BROWSED("browsed"),
        /** The built-in world overview's. */
        OVERVIEW("overview"),
        /** A map's, cut at its box: a part of the tile is missing from it. */
        CLIPPED("clipped"),
    }

    /** The bytes, a map tile's gunzipped; null when the copy did not give them after all. Read once, on the first ask; any thread but the UI's. */
    val bytes: ByteArray? by lazy { load()?.takeIf { it.isNotEmpty() }?.let { if (role == Holdings.Role.VECTOR) OnlineFetcher.gunzipIfNeeded(it) else it } }
    val schema: MapSchema? by lazy(schema)

    /** The copy's box cuts the tile. */
    val clipped: Boolean get() = how == How.CLIPPED

    /** The next copy that holds the same tile whole (a browsed one too, the overview not), or null; of a [clipped] one the first that does (T600). */
    val nextWhole: HeldTile? by lazy(next)

    /** An offline map's (or the overview's) tile, not an area's or a browsed one. */
    val ofMap: Boolean get() = copy.startsWith(HeldTiles.MAP_COPY)

    /**
     * Names these very bytes, for what is made from this tile alone, also over a restart: the copy and the tile, and, where the
     * copy's name has no version and its tiles may be fetched again under it, the bytes' checksum (which reads them).
     */
    val key: String by lazy { "$copy/$z/$x/$y" + if (ofMap || '@' in copy) "" else "~%08x".format(CRC32().apply { update(bytes ?: ByteArray(0)) }.value) }
}

/**
 * T356, T565b (ADR 0089 item 5): the one door to the tiles the phone holds, whatever any setting says, for the map's own tile
 * paths, every other reader and the downloads' skip. [read] gives the tile a reader should have, [at] every copy of it in order.
 *
 * [maps] the opened maps and the world overview (`PackSet.holdings`), [areas] the downloaded areas by the tiles they hold,
 * [cache] the online tile cache (null with no source set), [picks] the pick of a block ([HeldPicks.block]), [readCopy] a tile's
 * bytes in an area's copy and [readMap] in a map's ([mapCopy] its name), [schemaOf] an area's or a browsed tile's schema,
 * [onlineReads] the copy the online path would read the tile from (null: none), [browsed] a browsed tile's bytes (`dem` or `osm`,
 * `z/x/y.png|pbf`), none of them the network; [sourceSet] a server is set or the phone reads the sources itself.
 *
 * [ahead] is the area or browsed tile that answers in place of the maps. Outside the maps with a source set it is null where the
 * online path would read that very copy (it reads the phone first, and counts it). [mapStores] is the downloads' skip: a map
 * stores the tile at its own depth, whole (not by overzoom, not clipped at its edge). Pure, tested (`HeldTilesTest`).
 */
class HeldTiles(
    private val maps: List<Holdings.Holding>,
    private val areas: () -> List<Holdings.Holding>,
    private val cache: () -> Holdings.Holding?,
    private val browsed: (route: String, path: String) -> ByteArray?,
    val sourceSet: Boolean,
    private val picks: (BlockKey) -> HeldBlock = { key -> Holdings.block(key, maps + areas()) },
    private val readCopy: (copy: String, z: Int, x: Int, y: Int, ext: String) -> ByteArray? = { copy, z, x, y, ext -> browsed(copy.substringAfter('/').substringBefore('@'), "$z/$x/$y.$ext") },
    private val readMap: (copy: String, role: Holdings.Role, z: Int, x: Int, y: Int) -> ByteArray? = { _, _, _, _, _ -> null },
    private val mapCopy: (Holdings.Holding, Holdings.Role) -> String = { h, _ -> h.id },
    private val schemaOf: (copy: String, z: Int, x: Int, y: Int) -> MapSchema? = { _, _, _, _ -> null },
    private val onlineReads: (route: String, path: String) -> String? = { _, _ -> null },
) {
    private val onlyMaps = maps.filter { it.kind == Holdings.Kind.MAP }

    /**
     * A map stores tile z/x/y of [role] whole at a zoom it stores (the downloads skip only that), or, with [grounds] (the boxes of
     * the areas wanted), all of the tile that lies in them: the wide tiles over an area inside a map, which its box clips, would
     * bring the area nothing.
     */
    fun mapStores(role: Holdings.Role, z: Int, x: Int, y: Int, grounds: List<io.github.jasondorjeshort.dystopo.packs.PackBounds> = emptyList()): Boolean =
        onlyMaps.any { m ->
            when (Holdings.tile(role, z, x, y, listOf(m), null).members.firstOrNull()?.how) {
                Holdings.How.STORES -> true
                Holdings.How.EDGE -> {
                    val s = m.stored(role)
                    val box = s?.bounds
                    val t = io.github.jasondorjeshort.dystopo.packs.PackPrecedence.tileBounds(z, x, y)
                    val over = grounds.filter { it.minLon < t.maxLon && t.minLon < it.maxLon && it.minLat < t.maxLat && t.minLat < it.maxLat }
                    box != null && z in s.minZoom..s.maxZoom && over.isNotEmpty() && over.all {
                        maxOf(it.minLon, t.minLon) >= box.minLon && minOf(it.maxLon, t.maxLon) <= box.maxLon && maxOf(it.minLat, t.minLat) >= box.minLat && minOf(it.maxLat, t.maxLat) <= box.maxLat
                    }
                }
                else -> false
            }
        }

    /**
     * Every copy that has something of tile z/x/y of [role] at this very zoom, best first, nothing read: those that hold it whole
     * in the order of the pick, the browsed tile, the world overview's, a map's clipped at its box ([Holdings.ranked]). [up] is only told on.
     */
    fun at(role: Holdings.Role, z: Int, x: Int, y: Int, up: Int = 0): Sequence<HeldTile> = sequence {
        fun tile(how: HeldTile.How, copy: String, holders: Set<String>, schema: () -> MapSchema?, load: () -> ByteArray?) = HeldTile(role, how, up, copy, z, x, y, holders, { if (role == Holdings.Role.VECTOR) schema() else null }, load) {
            at(role, z, x, y, up).let { all -> if (how == HeldTile.How.CLIPPED) all else all.dropWhile { it.copy != copy || it.how != how }.drop(1) }.firstOrNull { !it.clipped && it.how != HeldTile.How.OVERVIEW }
        }
        fun ofMap(how: HeldTile.How, copy: String, h: Holdings.Holding?) = tile(how, copy, setOfNotNull(h?.id), { h?.let { MAP_SCHEMAS[it.profile] } ?: MapSchema.UNKNOWN }) { readMap(copy, role, z, x, y) }
        val b = picks(HeldBlock.keyOver(role.layer, z, x, y))
        val whole = if (z <= b.key.holds) b.holders(z, x, y) else emptyList()
        for (p in whole) {
            val how = if (p === b.pick) HeldTile.How.PICK else HeldTile.How.HOLDER
            val copy = p.copy.id
            yield(if (copy.startsWith(MAP_COPY)) ofMap(how, copy, maps.firstOrNull { it.id in p.holders }) else tile(how, copy, p.holders, { schemaOf(copy, z, x, y) }) { readCopy(copy, z, x, y, ext(role)) })
        }
        val c = cache()
        if (c?.cells?.invoke(role, z, x, y) == true) {
            val path = path(role, z, x, y)
            val copy = onlineReads(route(role), path) ?: c.name
            // One deeper than its source stores has no more in it than a map's ancestor as deep as that source.
            val made = c.stored(role)?.maxZoom?.let { d -> z > d && maps.any { m -> Holdings.tile(role, z, x, y, listOf(m), null).serving?.let { it.how == Holdings.How.SYNTHESISES && it.depth >= d } == true } } == true
            if (!made && whole.none { it.copy.id == copy }) yield(tile(HeldTile.How.BROWSED, copy, setOf(c.id), { schemaOf(copy, z, x, y) }) { browsed(route(role), path) })
        }
        for (m in Holdings.ranked(role, z, x, y, maps, blockOf = picks).first) when {
            m.holding.kind == Holdings.Kind.OVERVIEW -> yield(ofMap(HeldTile.How.OVERVIEW, mapCopy(m.holding, role), m.holding))
            m.how == Holdings.How.EDGE && z <= m.depth -> yield(ofMap(HeldTile.How.CLIPPED, mapCopy(m.holding, role), m.holding))
            else -> Unit
        }
    }

    /**
     * The tile a reader should have at z/x/y of [role]: the first of [at] that gives its bytes, else the same one zoom up, and so
     * on ([ups], the zooms up looked at: an ancestor says so in [HeldTile.up], and is cut by the caller). A reader that may go
     * online asks for `0..0`, then the network, then `1..MAX_UP`. Null when the phone holds nothing. Any thread but the UI's.
     */
    fun read(role: Holdings.Role, z: Int, x: Int, y: Int, ups: IntRange = 0..MAX_UP): HeldTile? {
        for (d in ups) if (z - d >= 0) at(role, z - d, x shr d, y shr d, d).firstOrNull { it.bytes != null }?.let { return it }
        return null
    }

    /**
     * T602: elevation tile z/x/y whole from an area or the online cache where that answers there, or null: a fetch behind the map would
     * bring nothing new. Read, not only looked up: a tile the index names whose file is gone is fetched. (The network renews
     * no tile in place: another version has another name, and the map is loaded again for it.)
     */
    fun heldBehind(z: Int, x: Int, y: Int): HeldTile? = read(Holdings.Role.DEM, z, x, y, HERE)?.takeUnless { it.ofMap || it.clipped || it.how == HeldTile.How.OVERVIEW }

    /** T602: a map's own elevation tile z/x/y as stored, the one its box cuts too; null when no map stores one. */
    fun mapElevation(z: Int, x: Int, y: Int): HeldTile? = at(Holdings.Role.DEM, z, x, y).firstOrNull { it.ofMap && it.how != HeldTile.How.OVERVIEW && it.bytes != null }

    /** [read] at this zoom without reading: the copy that should answer. */
    fun find(role: Holdings.Role, z: Int, x: Int, y: Int): HeldTile? = at(role, z, x, y).firstOrNull()

    /**
     * T600: what the map view draws at a vector tile: [tile], and over it (null: nothing) the [over] whose box cuts it, from which
     * comes what [tile] lacks ([EdgeTile]). Such a tile is made here: it is under no copy's name ([copy] names both) and no
     * reader but the map gets it.
     */
    class Drawn internal constructor(val tile: HeldTile, val over: HeldTile? = null) {
        val copy: String get() = if (over == null) tile.copy else "edge:${over.copy}+${tile.copy}"
    }

    /**
     * T600 (ADR 0089 item 5, amended 2026-12-24): the vector tile the map view draws at z/x/y, for that view alone: every other
     * reader, search, routing, the water, the downloads and the deletes, has [read]'s, whole tiles in the order of the block's pick. The two
     * differ where a map's box cuts the block, at [EDGE_ZOOMS]: there that map ranks as if it held the block to its own depth.
     * So a tile it holds whole is drawn from it where it is the better by depth, schema and date (a map smaller than a z11 tile
     * is seen), and at a tile its box cuts, the next copy's whole tile is drawn with what it lacks added from the map; with no
     * other copy the map's part alone. [bytes]: only tiles that give their bytes, as [read]; else nothing is read, as [find].
     */
    fun drawn(z: Int, x: Int, y: Int, bytes: Boolean = false): Drawn? {
        val role = Holdings.Role.VECTOR
        val key = HeldBlock.keyOver(role.layer, z, x, y)
        val cut = if (z !in EDGE_ZOOMS) emptyList() else onlyMaps.filter { m ->
            val c = m.coverage(role)
            !m.off && c != null && PackPrecedence.overlaps(c, z, x, y, role.zooms) && !PackPrecedence.contains(c, key.z, key.x, key.y, role.zooms)
        }
        if (cut.isEmpty()) return at(role, z, x, y).firstOrNull { !bytes || it.bytes != null }?.let(::Drawn)
        val all = at(role, z, x, y).toList()
        val block = picks(key)
        val ranked = all.mapNotNull { t ->
            val m = cut.firstOrNull { it.id in t.holders }
            when {
                // T602: the block's part, already worked out; asked of the map only where it holds no whole tile of the block, so has none there.
                m != null -> (block.parts.firstOrNull { it.copy.id == t.copy } ?: m.partsOf(key).firstOrNull { it.copy.id == t.copy })?.copy?.copy(depth = minOf(m.vector!!.maxZoom, key.holds))
                t.how == HeldTile.How.PICK || t.how == HeldTile.How.HOLDER -> block.parts.firstOrNull { it.copy.id == t.copy }?.copy
                else -> null // browsed, the overview: after every copy
            }?.let { it to t }
        }
        val order = BlockPick.pick(ranked.map { it.first }, null)?.let { p -> (listOf(p.copy) + p.others).map { c -> ranked.first { it.first === c }.second } }.orEmpty()
        val usable = (order + all.filter { it !in order }).asSequence().filter { !bytes || it.bytes != null }
        val first = usable.firstOrNull() ?: return null
        val next = if (first.clipped) usable.firstOrNull { !it.clipped && it.how != HeldTile.How.OVERVIEW } else null
        return if (next == null) Drawn(first) else Drawn(next, first)
    }

    /** T600: the bytes of [d] at tile z/x/y; [read] gives a copy's (the tile service turns a map's cliffs first). */
    fun bytesOf(d: Drawn, z: Int, x: Int, y: Int, read: (HeldTile) -> ByteArray? = HeldTile::bytes): ByteArray? {
        val whole = read(d.tile) ?: return d.over?.let(read)
        val over = d.over?.let(read) ?: return whole
        return EdgeTile.make(whole, over, z) { dx, dy -> // the neighbours the map draws by itself name their lakes themselves
            y + dy in 0 until (1 shl z) && drawn(z, Math.floorMod(x + dx, 1 shl z), y + dy)?.let { it.over == null && !it.tile.clipped && it.tile.copy == d.over.copy } == true
        }
    }

    /** The copy the online path would read tile z/x/y from, or null: where that is what [read] found, the online path answers and counts it. */
    fun online(role: Holdings.Role, z: Int, x: Int, y: Int): String? = onlineReads(route(role), path(role, z, x, y))

    /** The area or browsed tile that answers tile z/x/y of [role] ahead of the maps (see the class), or null; nothing read. */
    fun ahead(role: Holdings.Role, z: Int, x: Int, y: Int): HeldTile? {
        val t = find(role, z, x, y)?.takeUnless { it.ofMap || it.clipped || it.how == HeldTile.How.OVERVIEW } ?: return null
        val theirs = sourceSet && (t.how == HeldTile.How.BROWSED || t.copy == online(role, z, x, y))
        return t.takeUnless { theirs && Holdings.ranked(role, z, x, y, onlyMaps, blockOf = picks).first.isEmpty() }
    }

    /** T600: [ahead] for the map view's vector tile: null too where [drawn] has a map's own. */
    fun aheadDrawn(z: Int, x: Int, y: Int): HeldTile? = ahead(Holdings.Role.VECTOR, z, x, y)?.takeUnless { drawn(z, x, y)?.tile?.ofMap == true }

    /** The holding's name of a tile [ahead] gave: an area's, or `cache`. Of several areas sharing the copy, the one [Holdings.ranked] has first. */
    fun nameOf(t: HeldTile): String = if (t.how == HeldTile.How.BROWSED) "cache" else {
        Holdings.ranked(t.role, t.z, t.x, t.y, areas().filter { it.id in t.holders }, blockOf = picks).first.firstOrNull()?.holding?.name ?: t.copy
    }

    private fun ext(role: Holdings.Role) = if (role == Holdings.Role.DEM) "png" else "pbf"
    private fun path(role: Holdings.Role, z: Int, x: Int, y: Int) = "$z/$x/$y.${ext(role)}"

    /**
     * What [ahead] names for a contour or shade tile z/x/y (512 px, reading elevation about one zoom deeper): the
     * elevation tile of its own extent, else one of its four children; null when the maps make it.
     */
    fun deeperOver(z: Int, x: Int, y: Int): HeldTile? = overTiles(z, x, y).firstNotNullOfOrNull { (tz, tx, ty) -> ahead(Holdings.Role.DEM, tz, tx, ty) }

    /** The elevation tiles [deeperOver] asks for contour or shade tile z/x/y: its own extent (at most z15), then its four children. */
    internal fun overTiles(z: Int, x: Int, y: Int): List<Triple<Int, Int, Int>> {
        if (z > MAX_DEM) return listOf(Triple(MAX_DEM, x shr (z - MAX_DEM), y shr (z - MAX_DEM)))
        if (z + 1 > MAX_DEM) return listOf(Triple(z, x, y))
        return listOf(Triple(z, x, y)) + (0..3).map { Triple(z + 1, 2 * x + it % 2, 2 * y + it / 2) }
    }

    /**
     * `area:<name>` or `cache` for the request log: the holding whose tile answers ahead of the maps, for tile z/x/y of [kind]
     * (`dem`, `shade`, `contours` read the elevation under them, `osm` the vector tile); null otherwise. T602: no tile is read
     * for it (each was read and unpacked again, which bent every timing), so a tile stored empty names its copy too.
     * T600: `edge:<map>+area:<name>` (or `+cache`, `+<map>`) for a vector tile joined at a map's edge.
     */
    fun logName(kind: String, z: Int, x: Int, y: Int): String? {
        if (kind == "osm") drawn(z, x, y)?.let { d ->
            fun map(t: HeldTile) = t.copy.removePrefix(MAP_COPY).substringBeforeLast('@')
            if (d.over != null) return "edge:${map(d.over)}+" + if (d.tile.how == HeldTile.How.BROWSED) "cache" else if (d.tile.ofMap) map(d.tile) else "area:${nameOf(d.tile)}"
            if (d.tile.ofMap) return null
        }
        val role = if (kind == "osm") Holdings.Role.VECTOR else Holdings.Role.DEM
        val tiles = if (kind == "contours" || kind == "shade") overTiles(z, x, y) else listOf(Triple(z, x, y))
        val t = tiles.firstNotNullOfOrNull { (tz, tx, ty) -> ahead(role, tz, tx, ty) } ?: return null
        return if (t.how == HeldTile.How.BROWSED) "cache" else "area:${nameOf(t)}"
    }

    companion object {
        /** How a map's copy is named in a [HeldBlock]; any other is a copy of the held reader's. */
        const val MAP_COPY = "map:"

        /** T600: the zooms a map's edge tile is joined at ([drawn]); above them its part of a tile is a speck. */
        val EDGE_ZOOMS = 8..14

        /** The deepest elevation zoom any holding stores (`OnlineTiles.DEM_MAX_ZOOM`). */
        const val MAX_DEM = 15

        /** For [read]: the tile itself, and the zooms up an ancestor is looked for. */
        val HERE = 0..0
        const val MAX_UP = io.github.jasondorjeshort.dystopo.app.online.WiderZoom.MAX_DEPTH

        private val MAP_SCHEMAS = mapOf(
            io.github.jasondorjeshort.dystopo.packs.VectorProfile.OUTDOORS to MapSchema.OUTDOORS, io.github.jasondorjeshort.dystopo.packs.VectorProfile.OPENMAPTILES to MapSchema.PUBLIC,
        )

        fun route(role: Holdings.Role): String = if (role == Holdings.Role.DEM) "dem" else "osm"
    }
}
// end T356

/**
 * T368 (ADR 0066 decision 2, B2): whether the network goes ahead of what the phone holds at a tile of zoom [z]: the setting
 * `onlineDetail` ([detail]) is on, a fetch may run now ([allowed]: not offline, not paused by Mobile data or the session
 * limit), the phone holds the tile ([phoneDepth], the stored maximum of the map answering it; null: nothing on the phone
 * does, and the online path asks the network as before), the source's stored maximum for the role ([networkStored]) is
 * deeper than that, and the tile is past the phone's depth (the map would synthesise or overzoom it; at its own zooms a map
 * has all the detail there is). The tile answers from the phone at once and is fetched behind. Pure, tested (`NetworkAheadTest`).
 */
object NetworkAhead {
    fun fetches(z: Int, phoneDepth: Int?, networkStored: Int?, detail: Boolean, allowed: Boolean): Boolean =
        detail && allowed && phoneDepth != null && networkStored != null && networkStored > phoneDepth && z > phoneDepth

    /** The top zoom of the style's elevation source over [heldTop] (the phone's): the source's stored maximum when the setting is on and it is deeper, at most [cap]. */
    fun styleTop(heldTop: Int, networkStored: Int?, detail: Boolean, cap: Int): Int =
        (if (detail && networkStored != null) maxOf(heldTop, networkStored) else heldTop).coerceAtMost(cap)
}
// end T368

/** T98: how often something that should not happen happened, and the last few tiles it happened to (`/stats`). */
class TileTally(private val keep: Int = 8) {
    private val count = AtomicLong()
    private val recent = ArrayDeque<String>()

    fun add(tile: String) {
        count.incrementAndGet()
        synchronized(recent) {
            recent.addLast(tile)
            while (recent.size > keep) recent.removeFirst()
        }
    }

    fun json(): Map<String, Any?> = mapOf("count" to count.get(), "recent" to synchronized(recent) { recent.toList() })
}

/** Counters for one tile source, reported by `/stats`. */
class SourceCounters {
    val served = AtomicLong()
    val bytes = AtomicLong()
    val notFound = AtomicLong()
    val errors = AtomicLong()

    fun json() = mapOf("served" to served.get(), "bytes" to bytes.get(), "notFound" to notFound.get(), "errors" to errors.get())
}

/** Min/avg/max of a series of millisecond timings, plus the most recent samples. */
class Timing(private val keepRecent: Int = 20) {
    private var count = 0L
    private var total = 0.0
    private var min = Double.POSITIVE_INFINITY
    private var max = 0.0
    private val recent = ArrayDeque<Map<String, Any?>>()

    @Synchronized
    fun add(ms: Double, detail: Map<String, Any?>) {
        count++
        total += ms
        if (ms < min) min = ms
        if (ms > max) max = ms
        recent.addLast(detail + ("ms" to round1(ms)))
        while (recent.size > keepRecent) recent.removeFirst()
    }

    @Synchronized
    fun json(): Map<String, Any?> = mapOf(
        "count" to count,
        "minMs" to if (count == 0L) null else round1(min),
        "avgMs" to if (count == 0L) null else round1(total / count),
        "maxMs" to if (count == 0L) null else round1(max),
        "totalMs" to round1(total),
        "recent" to recent.toList(),
    )
}

fun round1(d: Double) = Math.round(d * 10) / 10.0

/**
 * HTTP-ish result of a tile request. T254: [widerZoom] is set on a tile the phone lacked and answered with the tile cut
 * from its nearest ancestor ([io.github.jasondorjeshort.dystopo.app.online.WiderZoom]): the ancestor's zoom, sent as the
 * [WIDER_HEADER] header and logged in `GET /stats/requests` (`widerZoom`). T602: [partial], lines made without elevation tiles
 * that were not there yet and that they did not wait for ([DirectSources.staleContour]).
 */
class TileResult(val status: Int, val contentType: String, val body: ByteArray, val widerZoom: Int? = null, private val more: Map<String, String> = emptyMap(), val partial: Boolean = false) {
    /** The response headers beyond the content type: [WIDER_HEADER] on a tile cut from a wider zoom. */
    val headers: Map<String, String> get() = widerZoom?.let { mapOf(WIDER_HEADER to it.toString()) }.orEmpty() + more

    companion object {
        fun notFound() = TileResult(404, "text/plain", "not found\n".toByteArray())

        /** T254: names the zoom of the ancestor a tile was cut from (absent on a tile the phone holds itself). */
        const val WIDER_HEADER = "X-Dystopo-Wider-Zoom"
    }
}

/**
 * Identity of a DEM pack file for cache keys: size, mtime and a CRC32 of the 127-byte PMTiles header
 * (which holds the directory offsets and tile counts), so a replaced pack never matches the old one.
 */
fun packIdentity(file: File): String {
    val crc = CRC32()
    crc.update(file.length().toString().toByteArray())
    crc.update(file.lastModified().toString().toByteArray())
    runCatching {
        RandomAccessFile(file, "r").use { raf ->
            val header = ByteArray(minOf(127L, raf.length()).toInt())
            raf.readFully(header)
            crc.update(header)
        }
    }
    return "%08x".format(crc.value)
}

/**
 * T144: a reference count with a deferred close, the pattern of Android's `SQLiteClosable`: the count starts at 1 (the
 * owner's reference); [acquire] adds a reader and fails once the count has reached 0; [release] drops one, and the
 * release that brings it to 0 runs [onClosed] once, on that thread. [releaseOwner] drops the owner's reference (at most
 * once), so whoever leaves last closes; nobody waits. Pure, tested (`TileServiceRefCountTest`).
 */
class RefCounted(private val onClosed: () -> Unit) {
    private val count = AtomicInteger(1)
    private val ownerReleased = java.util.concurrent.atomic.AtomicBoolean()

    /** References held now: the owner's (until [releaseOwner]) plus the readers'. 0 once closed. */
    val refs: Int get() = count.get()
    val isOpen: Boolean get() = count.get() > 0

    /** Adds a reader; false when already closed (the caller takes the newer one). */
    fun acquire(): Boolean {
        while (true) {
            val c = count.get()
            if (c <= 0) return false
            if (count.compareAndSet(c, c + 1)) return true
        }
    }

    /** Drops a reference; the last one closes. */
    fun release() {
        val c = count.decrementAndGet()
        check(c >= 0) { "released more often than acquired" }
        if (c == 0) onClosed()
    }

    /** Drops the owner's reference (a second call does nothing). True when readers were still in it (the close waits for them). */
    fun releaseOwner(): Boolean {
        if (!ownerReleased.compareAndSet(false, true)) return false
        val readers = count.get() > 1
        release()
        return readers
    }
}

/**
 * T144: per-thread holds on the current one of a replaceable resource ([DystopoApp]'s tile service): [lease] acquires the
 * one [current] returns (taking it again when that one closed in between, which happens only after a newer one was
 * published), remembers it for the thread ([held]) and returns the handle that releases it. A nested lease shares the
 * outer hold. [swap] moves the thread's hold to a newly published one (a request that reloads reads the new service
 * after). Pure, tested.
 */
class Leases<T : Any>(private val current: () -> T, private val acquire: (T) -> Boolean, private val release: (T) -> Unit) {
    private val holds = ThreadLocal<T?>()

    /** What this thread holds, or null outside a lease. */
    fun held(): T? = holds.get()

    fun lease(): AutoCloseable {
        if (holds.get() != null) return AutoCloseable {}
        while (true) {
            val t = current()
            if (acquire(t)) {
                holds.set(t)
                return AutoCloseable {
                    holds.get()?.let(release)
                    holds.remove()
                }
            }
        }
    }

    /** Moves this thread's hold (if any) to [next]. */
    fun swap(next: T) {
        val held = holds.get() ?: return
        if (held === next || !acquire(next)) return
        holds.set(next)
        release(held)
    }
}

/**
 * Serves the region pack to MapLibre: DEM tiles (stored PNGs, or synthesized from an ancestor where
 * the pack has none, like the browser demo's fallback), OSM vector tiles (decompressed), contour
 * tiles generated on the device from the DEM ([ContourTiles], cached on disk), glyphs and the style.
 *
 * Contour tiles generate concurrently: the [DemPyramid] is thread-safe, at most [contourPermits]
 * tiles trace at once (one core is left to the map renderer), and a second request for a tile that
 * is being generated waits for the first instead of generating it again. The disk cache directory
 * is keyed on the DEM pack identity ([packIdentity]), so a pushed pack gets fresh contours without
 * `/cache/clear`.
 *
 * T41: every usable pack is served at once. Each tile goes to the archive [PackSet.demFor] /
 * [PackSet.osmFor] picks ([io.github.jasondorjeshort.dystopo.packs.PackPrecedence]); contour tiles are
 * generated from the chosen pack's own [DemPyramid] (the last few used are kept) into that pack's
 * directory of the shared [ContourCache] (kept across switches, one LRU cap). Cliff lines in vector tiles
 * are turned so the ground falls to their right ([CliffSides]), the side the style draws ticks on.
 *
 * T144: reference counted ([RefCounted]). [DystopoApp] owns one reference while the service is the published one; each
 * loopback request holds another while it runs ([DystopoApp.leaseTiles], acquired in [LocalServer]), and the contour
 * warm-up one while it runs. [dispose] (a reload replaced it) stops the warm-up and drops the owner's reference; the
 * packs close when the last reader leaves, never under a read.
 */
class TileService(
    val packs: PackSet, private val cacheDir: File, private val port: Int, private val token: LoopbackToken,
    /** T57: the `/stats` counters, owned by the app so they stay cumulative when a reload replaces the service. */
    val counters: TileCounters = TileCounters(),
) {
    val dem = counters.dem
    val demSynthesized = counters.demSynthesized
    val osm = counters.osm
    val contours = counters.contours
    val glyphs = counters.glyphs
    val contourGen = counters.contourGen
    val contourCacheHits = counters.contourCacheHits
    val contourWaits = counters.contourWaits
    val demSynthesis = counters.demSynthesis

    private val contourOptions = ContourTileOptions(
        units = AppSettings.units, // T33: the units preference
        interval = AppSettings.mapOptions.contourInterval, intervalFromZoom = MapOptions.FIXED_INTERVAL_FROM_ZOOM, // T47: fixed interval
    )
    private val intervalTag = contourOptions.interval?.let { "-i" + MapOptions.fmt(it) } ?: "" // T47

    /** T41: each DEM pack's identity, part of its contour cache directory. */
    private val identities: Map<Pack, String> = packs.demPacks.associateWith { packIdentity(it.file) }

    /** All DEM packs' identities together, in the style's tile URLs (MapLibre's own cache never serves a replaced pack's tiles). */
    val demIdentity: String = when (identities.size) {
        0 -> "none"
        1 -> identities.values.first()
        else -> "%08x".format(CRC32().apply { update(identities.values.sorted().joinToString(",").toByteArray()) }.value)
    }

    /** The contour cache directory of [p]'s tiles in the current unit (see [ContourCache]). */
    fun contourDir(p: Pack): String = contourDir(identities[p] ?: packIdentity(p.file))

    /** T357: the contour cache directory of tiles made from the maps of [identity] (one map's, or an edge tile's [MergedTile.key]). */
    fun contourDir(identity: String): String = ContourCache.dirName(contourOptions.units.symbol, contourOptions.tileSize, identity, intervalTag) // end T357

    /** The primary pack's contour cache directory (reported in `/stats`). */
    val contourCacheVersion: String = packs.dem?.let(::contourDir) ?: ContourCache.dirName(contourOptions.units.symbol, contourOptions.tileSize, "none", intervalTag)
    private val contourCache get() = ContourCache.get()

    /** T38: tiles no pack covers come from the configured server ([OnlineTiles]); null when none is set. */
    val online: OnlineTiles? = run {
        // T266: the "OnlineService.get" mark is the online stage's now (DystopoApp.onCreate builds the service before this); here it is a slot read
        val service = OnlineService.get()
        StartupTrace.mark("OnlineService.tilesFor")
        service.tilesFor(packs, "${ContourCache.VERSION}-${contourOptions.units.symbol}-${contourOptions.tileSize}$intervalTag").also { StartupTrace.mark("TileService's rest") }
    }

    // ---- T356: what the phone holds, ranked by depth (ADR 0066 decision 1) ----

    /** T565b: the pick of each block over everything the phone holds, for this service's maps ([HeldPicks]); one for the app, so its generation outlives a reload. */
    val picks: HeldPicks = OnlineService.get().picks.also { p ->
        p.maps = packs.holdings()
        packs.blockOf = p::block
    }

    /** The downloaded areas by the tiles they hold; none while the app is not up (a unit test). */
    private fun areasNow(): List<Holdings.Holding> = runCatching { io.github.jasondorjeshort.dystopo.app.areas.Areas.areaHoldings() }.getOrDefault(emptyList())

    /** T356, T565b: the one door to the tiles the phone holds, for the tile paths, every other reader and the downloads' skip ([HeldTiles.read]). */
    val held: HeldTiles = HeldTiles(
        packs.holdings(), ::areasNow, { online?.cacheHolding() }, { route, path -> online?.fetcher?.cachedOnly(route, path) }, sourceSet = online != null, picks = picks::block,
        readCopy = { copy, z, x, y, ext -> OnlineService.get().heldReader.read(copy, z, x, y, ext) },
        readMap = packs::read, mapCopy = packs::copyOf, schemaOf = { copy, z, x, y -> OnlineService.get().heldReader.schema(copy, z, x, y, "pbf") },
        onlineReads = { route, path -> online?.fetcher?.servedAt(route, path)?.get("key")?.toString()?.removeSuffix("/$path") },
    ).also { h -> online?.held = h }

    /**
     * T356: with no source set, a pyramid over what the phone holds (the held cells where they are deeper, else the maps'
     * stored tiles; deeper levels overzoom), for the elevation tiles made from an area's wider ones.
     */
    private val heldPyramid: DemPyramid get() {
        val gen = picks.generation // T565b: made again when what is held changed (it keeps decoded tiles, and which are missing)
        heldPyramidAt?.takeIf { it.first == gen }?.let { return it.second }
        val lows = packs.demPacks.map { it.header.minZoom } + areasNow().mapNotNull { it.dem?.minZoom }
        return DemPyramid((lows.minOrNull() ?: 8).coerceIn(0, HeldTiles.MAX_DEM), HeldTiles.MAX_DEM, demDecoder(), cacheTiles = 96) { z, x, y ->
            held.read(Holdings.Role.DEM, z, x, y, HeldTiles.HERE)?.bytes
        }.also { heldPyramidAt = gen to it }
    }
    @Volatile private var heldPyramidAt: Pair<Long, DemPyramid>? = null

    /**
     * T356: the downloaded areas' elevation and vector zooms (min, max; T565b: an unfinished one's too, its deeper tiles are drawn as they come), for the style's zoom ranges; read from the areas'
     * records alone (the style is asked on the UI thread, where [areasNow] may not wait for the maps' headers).
     */
    private fun areaZooms(): Pair<List<Holdings.Stored>, List<Holdings.Stored>> {
        val records = runCatching { io.github.jasondorjeshort.dystopo.app.areas.Areas.list }.getOrDefault(emptyList())
            .filter { it.pack == null && it.opaque == null && !io.github.jasondorjeshort.dystopo.app.areas.Areas.peakNames(it) && !io.github.jasondorjeshort.dystopo.app.areas.RoadsRows.routingOnly(it) } // T403; T434: no map
        return records.map { Holdings.Stored(it.area.minZoom, it.area.demMaxZoom ?: it.area.maxZoom) } to records.map { Holdings.Stored(it.area.minZoom, minOf(it.area.maxZoom, OnlineTiles.OSM_MAX_ZOOM)) } // vector tiles stop at z14 (MapLibre overzooms)
    }

    // ---- T568: the elevation a tile made here is made from ([PickedElevation]) ----

    /** The elevation tiles decoded lately, for the tiles made from the pick. */
    private val decoded = DecodedTiles(demDecoder())

    /** The shallowest zoom elevation is held at or asked for. */
    private fun lowZoom(): Int {
        var low = minOf(packsLow, online?.demMinZoom ?: HeldTiles.MAX_DEM)
        for (a in areasNow()) a.dem?.let { low = minOf(low, it.minZoom) }
        return low.coerceIn(0, HeldTiles.MAX_DEM)
    }
    private val packsLow = packs.demPacks.minOfOrNull { it.header.minZoom } ?: HeldTiles.MAX_DEM

    /** A held elevation tile's name for what is made from it: a map's by its archive, any other by its copy and stored size (the index has it: nothing is read). */
    private fun storedName(h: HeldTile): String =
        if (h.ofMap) h.copy.substringAfterLast('@') else "${h.copy}~${OnlineService.get().heldReader.size(h.copy, h.z, h.x, h.y, "png") ?: 0L}"

    private fun elevation(windows: List<PickedElevation.Window>): PickedElevation {
        val started = System.nanoTime()
        return PickedElevation.of(windows, lowZoom(), ::storedName) { z, x, y -> held.find(Holdings.Role.DEM, z, x, y) }.also { e -> (System.nanoTime() - started).let { ns -> lookTiming.add(ns / 1e6, mapOf("us" to ns / 1000, "named" to e.any)) } }
    }

    /** What the looks at the elevation cost (`GET /holdings` `picks.looks`): one for a stored tile, two for one made, one for each tile in view after a change. */
    private val lookTiming = Timing(keepRecent = 40)

    /** The elevation contour tile z/x/y reads. */
    private fun contourElevation(z: Int, x: Int, y: Int): PickedElevation {
        val w = ContourTiles.plan(z, x, y, DirectSources.contourOptions(contourOptions, online, z, x, y)).readWindow
        return elevation(listOf(PickedElevation.Window(w.sampleZoom, w.windowX, w.windowY, w.windowSize, halo = w.halo)))
    }

    private fun shadeWindow(z: Int, x: Int, y: Int) = ShadeTiles.plan(z, x, y, HeldTiles.MAX_DEM).let { PickedElevation.Window(it.sampleZoom, it.windowX, it.windowY, it.windowSize, halo = it.halo) }

    /** The elevation shade tile z/x/y reads. */
    private fun shadeElevation(z: Int, x: Int, y: Int): PickedElevation = elevation(listOf(shadeWindow(z, x, y)))

    /** The elevation the cliff sides of vector tile z/x/y are decided from. */
    private fun cliffElevation(z: Int, x: Int, y: Int): PickedElevation {
        val size = 2 * 256
        return elevation(listOf(PickedElevation.Window(z + 1, x * size - CliffTiles.MARGIN_PX, y * size - CliffTiles.MARGIN_PX, size + 2 * CliffTiles.MARGIN_PX, halo = CliffTiles.MARGIN_PX)))
    }

    /** The maps answer the ground of the tile made from [e] by themselves; [inside]: their paths take the tile. */
    private fun onlyMaps(e: PickedElevation, inside: Boolean): Boolean = inside && e.core { _, h -> h == null || h.ofMap }

    /**
     * The tile made from what [look] finds, where the pick makes it: an area holds some of what it reads (beside its ground too, or
     * the lines and the shade would not meet at its border), or online tiles lie beside a map's. Null where the maps make it alone or the
     * online source does: kept by their names as before. [near]: a map lies under it. The network is asked for what nobody holds outside the maps while it may be.
     */
    private fun picked(e: PickedElevation, inside: Boolean, near: Boolean, look: () -> PickedElevation): PickedTile? {
        val o = online
        fun ours(p: PickedElevation) = p.areas || o != null && (near || p.maps) && !onlyMaps(p, inside)
        if (!ours(e)) return null
        fun lacks(p: PickedElevation) = o != null && p.lacking.any { packs.demFor(it.z, it.x, it.y) == null } && o.onlineMember().allowed
        return PickedTile(e, lacks(e), lowZoom(), decoded, ::storedName, look, ::lacks, ::ours) { h, b -> o?.settled(h, b) ?: true }
    }

    /** A contour or shade tile being answered on this thread: what it was asked over ([from]) and what the making found. */
    private class Asked(val tile: ServedTiles.Tile, val from: PickedElevation) {
        var pick: PickedTile? = null
        /** It went the online path, which asks for the elevation it needs itself. */
        var online = false
    }
    private val asking = ThreadLocal<Asked?>()

    private fun elevationOf(t: ServedTiles.Tile): PickedElevation? = when (t.kind) {
        "contours" -> contourElevation(t.z, t.x, t.y)
        "shade" -> shadeElevation(t.z, t.x, t.y)
        else -> null
    }

    /** [elevationOf] as [answer] found it for the tile it asks for on this thread, else now. */
    private fun askedOver(kind: String, z: Int, x: Int, y: Int): PickedElevation = ServedTiles.Tile(kind, z, x, y).let { t -> asking.get()?.takeIf { it.tile == t }?.from ?: elevationOf(t)!! }
    // end T568

    // ---- T565b: a tile whose copy changed is drawn again, and no other ([ServedTiles]) ----

    private val servedTiles = OnlineService.get().servedTiles

    /** The copy that answers tile z/x/y of [role] now ([HeldTiles.find]); null when none does. */
    private fun copyNow(role: Holdings.Role, z: Int, x: Int, y: Int): String? = held.find(role, z, x, y)?.copy

    /** What answers the map's tile [t] now: [copyNow]; T568: for a vector tile with cliffs the elevation of their sides too. */
    private fun copyNow(t: ServedTiles.Tile): String? = when (t.kind) {
        "dem" -> copyNow(Holdings.Role.DEM, t.z, t.x, t.y)
        "osm" -> held.drawn(t.z, t.x, t.y)?.copy?.let { c -> if (cliffs.hasCliffs(t.z, t.x, t.y)) "$c ${cliffElevation(t.z, t.x, t.y).name}" else c } // T600: both copies of a tile joined at a map's edge
        else -> null // T568: named by its elevation ([answer])
    }

    /** T602: [copyNow]'s copies one by one, with what each is, for [servedTiles]. */
    private fun copiesNow(t: ServedTiles.Tile): List<ServedTiles.Copy> {
        if (t.kind == "osm") return held.drawn(t.z, t.x, t.y).let { listOf(ServedTiles.Copy(it?.copy, servedTiles.copyOf(it?.tile).of)) } +
            // T568: the ticks of its cliffs follow an area's elevation.
            if (cliffs.hasCliffs(t.z, t.x, t.y)) cliffElevation(t.z, t.x, t.y).copies { servedTiles.copyOf(it?.takeIf { h -> PickedElevation.isArea(h) }) } else emptyList()
        return elevationOf(t)?.copies(servedTiles::copyOf) ?: listOf(servedTiles.copyOf(held.find(Holdings.Role.DEM, t.z, t.x, t.y)))
    }

    /** An elevation tile (or one made over such tiles) no copy holds that the maps make from an ancestor: their name, else null. */
    private fun madeFrom(t: ServedTiles.Tile): String? {
        if (t.kind == "osm") return null
        val under = if (t.kind == "dem") listOf(Triple(t.z, t.x, t.y)) else held.overTiles(t.z, t.x, t.y)
        return under.map { (z, x, y) -> packs.demFor(z, x, y)?.let { identities[it] } ?: return null }.joinToString(",", "made:")
    }

    /** The areas being downloaded now: what answers a tile may change. */
    private fun running() = runCatching { io.github.jasondorjeshort.dystopo.app.areas.Areas.list }.getOrDefault(emptyList()).filter { it.state == "downloading" && it.pack == null && it.opaque == null }

    /**
     * Tile z/x/y of [kind] as [make] answers it, or 304 where [asked] (the map's `If-None-Match`) names the copy that still
     * answers it. A tag is only given while an area is being downloaded, so at other times every ask is answered as before.
     */
    fun answer(kind: String, z: Int, x: Int, y: Int, asked: String?, make: () -> TileResult): TileResult {
        val t = ServedTiles.Tile(kind, z, x, y)
        // T568: looked at once before the making and once after, for the tag, the notes and the name it is kept under.
        val over = elevationOf(t)
        fun tag(e: PickedElevation?) = ((if (e != null) e.name.takeIf { e.any } else copyNow(t)) ?: madeFrom(t))?.let { ServedTiles.tag(it, bytesHeld(t)) }
        fun copies(e: PickedElevation?) = e?.copies(servedTiles::copyOf) ?: copiesNow(t)
        if (asked != null && asked == tag(over)) {
            servedTiles.note(t, copies(over))
            servedTiles.same()
            return TileResult(304, "text/plain", ByteArray(0), more = mapOf("ETag" to asked))
        }
        val before = if (running().isNotEmpty()) tag(over) else null
        // T602: lines and shade made on the online path ask the network themselves for the elevation they read ([ServedTiles.note]).
        val a = over?.let { Asked(t, it) }
        val was = copies(over)
        asking.set(a)
        val r = try { make() } finally { asking.remove() }
        val fetched = a?.online == true
        val then = over?.let { a?.pick?.let { p -> if (p.found) p.from else p.after } ?: elevationOf(t) }
        if (r.status == 200 || r.status == 404) {
            // A copy that took another's place while the tile was made may not be in it: noted as before, and looked at again.
            val now = copies(then)
            val sure = ServedTiles.sure(was, now)
            servedTiles.note(t, sure, fetched && !r.partial)
            if (sure != now) lookAgain()
        }
        val etag = before?.takeIf { r.status == 200 && r.widerZoom == null && it == tag(then) } ?: return r // the same copy before and after the bytes were read
        return TileResult(r.status, r.contentType, r.body, r.widerZoom, mapOf("ETag" to etag))
    }

    /**
     * The stored sizes of the tiles the copies of [t] gave, which tell a tile fetched again under the same name from the one before
     * it (0: a map's elevation, whose name has the archive's identity). T600: at a map's edge the whole tile's and the map's.
     */
    private fun bytesHeld(t: ServedTiles.Tile): List<Long> {
        if (t.kind == "osm") return held.drawn(t.z, t.x, t.y)?.let { d -> listOfNotNull(d.tile, d.over) }.orEmpty().map { h ->
            (if (h.ofMap) packs.sizeOf(h.copy, t.z, t.x, t.y) else OnlineService.get().heldReader.size(h.copy, t.z, t.x, t.y, "pbf")) ?: 0L
        }
        if (t.kind != "dem") return emptyList() // T568: in its elevation's name
        return listOf(Triple(t.z, t.x, t.y)).map { (z, x, y) -> copyNow(Holdings.Role.DEM, z, x, y)?.takeIf { !it.startsWith(HeldTiles.MAP_COPY) }?.let { OnlineService.get().heldReader.size(it, z, x, y, "png") } ?: 0L }
    }

    /** An area is being downloaded over the view. */
    fun downloadingInView(): Boolean = running().any { r -> val a = r.area.bounds; MapViewport.current?.let { v -> a.minLon < v.maxLon && v.minLon < a.maxLon && a.minLat < v.maxLat && v.minLat < a.maxLat } ?: true }

    @Volatile private var lookedAt = -1L // a new service looks at what is drawn already: its maps may be others
    @Volatile private var redrawnAt = 0L
    @Volatile private var again = false
    @Volatile private var lookedIn: io.github.jasondorjeshort.dystopo.packs.PackBounds? = null

    /** T602: the next look is made though nothing the areas hold changed: a tile was found on the phone that a drawn one may be without. */
    fun lookAgain() {
        again = true
    }

    /** T602: a refresh of the source of [kind] is coming or under way that draws the browsed tiles landed for it: no second one for them. */
    private fun refreshComing(kind: String): Boolean = OnlineService.get().let { if (kind == "osm") it.osmRefreshComing else it.demRefreshComing }

    /** Every 2 s ([OnlineService]): once what is held changed, the tiles in view that another copy answers now; true for elevation, for vector. */
    fun changedInView(): Pair<Boolean, Boolean> {
        val gen = picks.generation
        val view = MapViewport.current
        if (gen == lookedAt && !again && !(servedTiles.leftView && view != lookedIn)) return false to false
        val now = System.currentTimeMillis()
        if (now - redrawnAt in 0 until ServedTiles.REDRAW_MS && downloadingInView()) return false to false
        lookedAt = gen
        lookedIn = view
        again = false // before the look: what lands during it asks for the next
        val found = servedTiles.stale({ t ->
            val v = MapViewport.current
            val b = io.github.jasondorjeshort.dystopo.packs.PackPrecedence.tileBounds(t.z, t.x, t.y)
            v == null || b.maxLon > v.minLon && b.minLon < v.maxLon && b.maxLat > v.minLat && b.minLat < v.maxLat
        }, ::refreshComing, now = ::copiesNow)
        if (servedTiles.waiting) again = true
        if (found.isNotEmpty()) redrawnAt = now
        return found.any { it.kind != "osm" } to found.any { it.kind == "osm" }
    }

    /** `GET /holdings` `picks`: the picks' figures and the tiles drawn again. */
    fun picksJson(): Map<String, Any?> = picks.json() + ("served" to servedTiles.json()) + ("edges" to edgeTiming.json()) + ("looks" to lookTiming.json())

    /** T600: each vector tile joined at a map's edge ([HeldTiles.drawn]), the two copies' reads apart. */
    private val edgeTiming = Timing(keepRecent = 40)
    // end T565b

    /** T356: the request log's name of the holding that answered tile z/x/y of [kind] in place of the maps, or null. */
    fun heldLogName(kind: String, z: Int, x: Int, y: Int): String? = held.logName(kind, z, x, y)
    // end T356

    // ---- T368: the network where it is finer, behind what the phone holds (ADR 0066 decision 2) ----

    /** T368: the online source's stored maximum for [role] (the cache holding's depth, as `GET /holdings` lists it); null with no source set. */
    private fun networkStored(role: Holdings.Role): Int? = online?.cacheHolding()?.stored(role)?.maxZoom

    /**
     * T368: starts the fetch behind elevation tile z/x/y where the network stores deeper than the map answering it
     * ([NetworkAhead]); the map's tile (stored or synthesised) answers now. Once the fetched tile is in the cache [held] ranks it
     * ahead of the map, and the batched refresh ([io.github.jasondorjeshort.dystopo.app.online.BehindRefresh]) has MapLibre ask again.
     */
    private fun demBehind(z: Int, x: Int, y: Int) {
        val o = online ?: return
        if (!io.github.jasondorjeshort.dystopo.app.online.OnlineDetail.on || z !in o.demMinZoom..OnlineTiles.DEM_MAX_ZOOM) return
        val pack = packs.demFor(z, x, y) ?: return
        // T565b: a map holding only part of the tile (clipped at its edge) holds nothing to compare depth with.
        val depth = if (clipped(Holdings.Role.DEM, z, x, y)) -1 else pack.header.maxZoom
        if (!NetworkAhead.fetches(z, depth, networkStored(Holdings.Role.DEM), detail = true, allowed = true)) return // cheap first
        val m = o.onlineMember()
        if (!NetworkAhead.fetches(z, depth, m.demMaxZoom, m.detail, m.allowed)) return
        val refresh = io.github.jasondorjeshort.dystopo.app.online.BehindRefresh
        if (!refresh.launchLoaded && !DystopoApp.instance.map.fullyLoaded) return refresh.defer(z, x, y) // after the launch's first view
        refresh.launchLoaded = true
        o.fetchBehind(z, x, y, Holdings.Role.DEM)
    }

    /** T565b: the maps answer tile z/x/y of [role] only with one clipped at their edge. */
    private fun clipped(role: Holdings.Role, z: Int, x: Int, y: Int): Boolean =
        Holdings.ranked(role, z, x, y, packs.holdings().filter { it.kind == Holdings.Kind.MAP }, blockOf = picks::block).first.firstOrNull()?.how == Holdings.How.EDGE

    /** T368: the elevation tiles noted during the launch ([demBehind]), fetched behind now that its first view is loaded. */
    fun startDeferredBehind(tiles: List<Triple<Int, Int, Int>>) {
        val o = online ?: return
        for ((z, x, y) in tiles) o.fetchBehind(z, x, y, Holdings.Role.DEM)
    }

    /** T368: [demBehind] for the elevation tiles contour tile z/x/y reads (512 px: one zoom deeper, at most z15). */
    private fun demBehindUnder(z: Int, x: Int, y: Int) {
        if (online == null) return
        if (z + 1 > HeldTiles.MAX_DEM) return demBehind(HeldTiles.MAX_DEM, x shr (z + 1 - HeldTiles.MAX_DEM), y shr (z + 1 - HeldTiles.MAX_DEM))
        for (i in 0..3) demBehind(z + 1, 2 * x + i % 2, 2 * y + i / 2)
    }

    /** T368: the finished tile areas as the lookup's holdings (their held cells), for the sky views' terrain read (`TerrainRead`). */
    fun heldAreas(): List<Holdings.Holding> = areasNow()

    /** T368: a held elevation tile's bytes (the cache at the fetcher's keys, else the areas' own keys); never the network. */
    fun heldDem(z: Int, x: Int, y: Int): ByteArray? = held.at(Holdings.Role.DEM, z, x, y).firstNotNullOfOrNull { if (it.ofMap) null else it.bytes } // T565b: in the pick's order; the read has the maps itself

    /** T368: the online source's stored elevation maximum, or null with no source set (the terrain read ranks the network by it). */
    val networkDemStored: Int? get() = networkStored(Holdings.Role.DEM)
    // end T368

    // ---- T357: the join at a map's edge, cell by cell (ADR 0066 decision 4) ----

    /** T357: each set of maps meeting at an edge, composed ([MergedTile]), by the maps' identities; dropped by [trimMemory]. */
    private val edgeTiles = HashMap<String, MergedTile>()

    /** T357: a DEM map's box. */
    private fun boxOf(pk: Pack): io.github.jasondorjeshort.dystopo.packs.PackBounds = pk.header.let { io.github.jasondorjeshort.dystopo.packs.PackBounds(it.minLon, it.minLat, it.maxLon, it.maxLat) }

    /**
     * T357: the maps tile z/x/y is composed from where it lies across a finer map's edge (what its readers sample reaches into
     * that map's band and another map lies under it: [MergedTile.joins]), or null where one map makes it whole, as before. The
     * maps are the DEM maps overlapping the tile's [MergedTile.extent] in [PackSet.demFor]'s order, which is the terrain read's
     * (the lookup's depth first rule); the held paths (an area's cell or a cached tile deeper than the maps) are asked before
     * this one in every tile path, so where the cache or the network holds a tile deeper than both maps that tile answers whole.
     */
    fun edgeFor(z: Int, x: Int, y: Int): MergedTile? {
        val dems = packs.demPacks
        if (dems.size < 2) return null
        val ext = MergedTile.extent(z, x, y)
        val over = dems.filter { z >= it.header.minZoom - 1 && io.github.jasondorjeshort.dystopo.dem.EdgeBlend.overlaps(boxOf(it), ext) }
        if (over.size < 2 || !MergedTile.joins(over.map(::boxOf), ext)) return null
        val pyramids = over.map(::pyramid) // the maps' own pyramids, made again when the LRU dropped one
        val id = over.joinToString(MergedTile.KEY_JOIN) { identities[it] ?: packIdentity(it.file) }
        return synchronized(edgeTiles) {
            edgeTiles[id]?.takeIf { m -> m.sources.all { s -> pyramids.any { it === s.pyramid } } } ?: MergedTile(
                over.mapIndexed { i, pk -> MergedTile.Source(packs.packOf(pk) ?: pk.name, identities[pk] ?: packIdentity(pk.file), boxOf(pk), pk.header.minZoom, pk.header.maxZoom, pyramids[i], dateMs = packs.regions.firstOrNull { it.dem === pk }?.dateMs ?: 0L) },
                cacheTiles = EDGE_CACHE_TILES,
            ).also { edgeTiles[id] = it }
        }
    }

    /** T357: the request log's `edge:<maps>` for a tile composed across an edge, the maps in the read's order; null otherwise. */
    fun edgeLogName(kind: String, z: Int, x: Int, y: Int): String? = if (kind == "osm") null else edgeFor(z, x, y)?.let { "edge:" + it.names.joinToString("+") }

    /** T357: the DEM edge path: tile z/x/y composed from the maps meeting there, as Terrarium; null where one map makes it. */
    private fun edgeDem(z: Int, x: Int, y: Int): ByteArray? {
        val m = edgeFor(z, x, y) ?: return null
        val started = System.nanoTime()
        val g = m.pyramid.window(z, x * MergedTile.TILE, y * MergedTile.TILE, MergedTile.TILE, MergedTile.TILE)
        if (g.values.all { it.isNaN() }) return null
        return terrariumPng(g).also { demSynthesis.add((System.nanoTime() - started) / 1e6, mapOf("tile" to "$z/$x/$y", "edge" to m.key)) }
    }


    /** T357: drops the composed tiles (the maps' own pyramids are [trimMemory]'s); the bytes estimated. */
    private fun trimEdges(): Long = synchronized(edgeTiles) {
        edgeTiles.values.sumOf { it.pyramid.cachedTiles.toLong() * MergedTile.TILE * MergedTile.TILE * 4 }.also { edgeTiles.clear() }
    }
    // end T357

    /** Tiles generating at once (T63: also the server's generation pool size, [GEN_THREADS]). */
    val contourPermits = GEN_THREADS
    private val contourSlots = Semaphore(contourPermits)
    private val contourInFlight = ConcurrentHashMap<String, CompletableFuture<ByteArray?>>()

    /**
     * Decoded DEM tiles per DEM pack, shared by contour generation, DEM synthesis and cliff sides; thread-safe.
     * 96 tiles (24 MB) hold a screenful of contour tiles with their halo neighbours: a 512-px tile plus halo
     * touches up to 16 DEM tiles. T41: one pyramid per pack, made on first use; only the [MAX_PYRAMIDS] most
     * recently used are kept (a view rarely spans more packs than that).
     */
    private val pyramids = object : LinkedHashMap<Pack, DemPyramid>(4, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Pack, DemPyramid>?) = size > MAX_PYRAMIDS
    }
    private val pyramidsMade = AtomicInteger()

    private fun pyramid(pack: Pack): DemPyramid = synchronized(pyramids) {
        pyramids.getOrPut(pack) {
            pyramidsMade.incrementAndGet()
            DemPyramid(pack.header.minZoom, pack.header.maxZoom, demDecoder(), cacheTiles = 96) { z, x, y -> pack.tile(z, x, y) }
        }
    }

    /** The primary pack's pyramid (warm-up); null without a DEM pack. */
    private val pyramid: DemPyramid? get() = packs.dem?.let(::pyramid)

    /** T47: hillshade and slope raster tiles from the DEM for the map options ([ShadeService]). */
    val shade = ShadeService(cacheDir, demIdentity, { z, x, y -> packs.demFor(z, x, y)?.let { pyramid(it) to (identities[it] ?: packIdentity(it.file)) } }, online, contourPermits, counters = counters.shade, edgeFor = ::edgeFor) // T41: the pack under each tile; T49: its identity; T65: cumulative counters; T357: edge tiles

    /** Contour requests from the map currently in [contourTile]; the warm-up pauses while any are. */
    private val foregroundContours = AtomicInteger()

    /** T63: when the map's last contour request finished (System.nanoTime); the warm-up stays paused a little after it. */
    @Volatile
    private var lastForegroundDone = 0L

    @Volatile
    private var closed = false

    /** T144: the owner's and the readers' references; the last release closes the packs. */
    private val refs = RefCounted {
        runCatching { packs.close() }
        counters.serviceCloses.incrementAndGet()
    }

    /** Generation timings of the background warm-up, kept apart from the map's own [contourGen]. */
    val warmupGen = ContourTileStats(keepRecent = 8)

    /** Progress of the background warm-up started with this service; null without a DEM pack. */
    val warmup: ContourWarmupProgress? = startWarmup()

    /** T41: the zooms over every DEM pack (the style's DEM and contour sources span them all). */
    val demMinZoom get() = packs.demPacks.minOfOrNull { it.header.minZoom } ?: 8
    val demMaxZoom get() = packs.demPacks.maxOfOrNull { it.header.maxZoom } ?: 14

    /**
     * T127: drops the decoded DEM tiles of every pack's pyramid (made again on first use, from the packs), the online
     * pyramid's ([OnlineTiles.trimMemory]) and the cliff memo; [HeapGuard] calls it on the application's trim and when the heap is short before a direct render. The bytes dropped.
     */
    fun trimMemory(): Long {
        val dropped = synchronized(pyramids) {
            pyramids.values.sumOf { p -> p.cachedTiles.toLong() * p.tileSize * p.tileSize * 4 }.also { pyramids.clear() }
        }
        runCatching { packWider.trimMemory() } // T254 (registered with the heap guard before it is made)
        return dropped + decoded.trimMemory() + cliffs.trimMemory() + (online?.trimMemory() ?: 0L) + trimEdges() // T357
    }

    init {
        io.github.jasondorjeshort.dystopo.app.online.HeapGuard.register("tileService", ::trimMemory) // T127: the newest service's caches
    }

    /** T144: holds the service open for a read; false when it is closed already (take the published one again). */
    fun acquire(): Boolean = refs.acquire()

    /** T144: ends a read begun with [acquire]. */
    fun release() = refs.release()

    /** T144: references held now (the owner's plus the readers'); 0 once closed. */
    val references: Int get() = refs.refs

    fun pyramidJson(): Map<String, Any?> {
        val ps = synchronized(pyramids) { pyramids.entries.map { it.key to it.value } }
        if (ps.isEmpty()) return mapOf("loaded" to false, "pyramidsMade" to pyramidsMade.get())
        return mapOf(
            "loaded" to true,
            "pyramids" to ps.size,
            "pyramidsMade" to pyramidsMade.get(),
            "cachedTiles" to ps.sumOf { it.second.cachedTiles },
            "cachedTileBytes" to ps.sumOf { (_, p) -> p.cachedTiles.toLong() * p.tileSize * p.tileSize * 4 },
            "tilesDecoded" to ps.sumOf { it.second.tilesDecoded },
            "duplicateDecodes" to ps.sumOf { it.second.duplicateDecodes },
            "inFlightWaits" to ps.sumOf { it.second.inFlightWaits }, // T63: a thread waited for another's decode of the same tile
            "cacheHits" to ps.sumOf { it.second.cacheHits },
            // T42: which decoder, and what decoding costs (fetch is the pack read).
            "decoder" to decoderName,
            "decodeMs" to round1(ps.sumOf { it.second.decodeMs }),
            "avgDecodeMs" to ps.sumOf { it.second.tilesDecoded }.let { n -> if (n == 0L) null else Math.round(ps.sumOf { it.second.decodeMs } / n * 100) / 100.0 },
            "maxDecodeMs" to round1(ps.maxOf { it.second.maxDecodeMs }),
            "fetchMs" to round1(ps.sumOf { it.second.fetchMs }),
            "decoderFallbacks" to kotlinDecoder.fallbacks + kotlinZipDecoder.fallbacks,
            "packs" to ps.map { (k, p) -> mapOf("pack" to packs.packOf(k), "cachedTiles" to p.cachedTiles, "tilesDecoded" to p.tilesDecoded) },
            "kotlinPhases" to (if (decoderName == "kotlin-zip") kotlinZipDecoder else kotlinDecoder).phases(),
        )
    }

    /**
     * `GET /dem/decode-bench?tiles=16&runs=5&threads=1&zoom=` (T42): decodes [tiles] pack DEM tiles around the
     * pack centre at [zoom] (default the pack's max) to elevations with every decoder, after one untimed pass
     * each, on `threads` threads at once (more than one imitates concurrent contour tiles): per decoder the
     * average, median and max ms per tile, plus the inflate step alone (pure Kotlin and java.util.zip) and
     * BitmapFactory alone; and whether the decoders agree bit for bit.
     */
    fun decodeBench(query: Map<String, String>): Map<String, Any?> {
        val pack = packs.dem ?: return mapOf("error" to "no DEM pack")
        val h = pack.header
        val n = (query["tiles"]?.toIntOrNull() ?: 16).coerceIn(1, 64)
        val runs = (query["runs"]?.toIntOrNull() ?: 5).coerceIn(1, 50)
        val threads = (query["threads"]?.toIntOrNull() ?: 1).coerceIn(1, 8)
        val z = (query["zoom"]?.toIntOrNull() ?: h.maxZoom).coerceIn(h.minZoom, h.maxZoom)
        val cx = WebMercator.lonToX((h.minLon + h.maxLon) / 2, z).toInt()
        val cy = WebMercator.latToY((h.minLat + h.maxLat) / 2, z).toInt()
        val side = Math.ceil(Math.sqrt(n.toDouble())).toInt()
        val tiles = ArrayList<ByteArray>()
        for (dy in 0 until side) for (dx in 0 until side) if (tiles.size < n) pack.tile(z, cx + dx - side / 2, cy + dy - side / 2)?.let { tiles += it }
        if (tiles.isEmpty()) return mapOf("error" to "no tiles at z$z")
        val ts = 256
        val rawSize = ts * (ts * 3 + 1)
        val bitmapOptions = BitmapFactory.Options().apply {
            inPreferredConfig = Bitmap.Config.ARGB_8888
            inPremultiplied = false
            inScaled = false
        }
        val variants = linkedMapOf<String, (ByteArray) -> Any>(
            "bitmap" to { b -> BitmapImageDecoder.decode(b).argb.let { a -> FloatArray(a.size) { Terrarium.elevation(a[it]) } } },
            "kotlin" to { b -> kotlinDecoder.elevations(b, ts, ts) },
            "kotlin-zip" to { b -> kotlinZipDecoder.elevations(b, ts, ts) },
            "inflateKotlinOnly" to { b -> Inflate.zlib(idatOf(b), rawSize) },
            "inflateZipOnly" to { b -> zipInflate(idatOf(b), rawSize) },
            "bitmapFactoryOnly" to { b -> BitmapFactory.decodeByteArray(b, 0, b.size, bitmapOptions).also { it.recycle() } },
        )
        val report = linkedMapOf<String, Any?>(
            "zoom" to z, "tiles" to tiles.size, "runs" to runs, "threads" to threads, "avgPngBytes" to tiles.sumOf { it.size } / tiles.size,
        )
        val outputs = HashMap<String, List<Any>>()
        for ((name, f) in variants) {
            outputs[name] = tiles.map(f) // untimed pass (JIT, caches)
            val per = java.util.Collections.synchronizedList(ArrayList<Double>())
            val workers = (0 until threads).map {
                Thread {
                    repeat(runs) {
                        for (b in tiles) {
                            val t0 = System.nanoTime()
                            f(b)
                            per += (System.nanoTime() - t0) / 1e6
                        }
                    }
                }
            }
            workers.forEach { it.start() }
            workers.forEach { it.join() }
            val sorted = per.sorted()
            report[name] = mapOf(
                "avgMs" to Math.round(sorted.average() * 100) / 100.0,
                "medianMs" to Math.round(sorted[sorted.size / 2] * 100) / 100.0,
                "maxMs" to round1(sorted.last()),
            )
        }
        val ref = outputs.getValue("bitmap")
        report["mismatchedTiles"] = listOf("kotlin", "kotlin-zip").associateWith { d ->
            val o = outputs.getValue(d)
            ref.indices.count { !(ref[it] as FloatArray).contentEquals(o[it] as FloatArray) }
        }
        return report
    }

    /** The concatenated IDAT data of a PNG (for [decodeBench]'s inflate-only timings). */
    private fun idatOf(png: ByteArray): ByteArray {
        val out = ByteArrayOutputStream(png.size)
        var pos = 8
        while (pos + 8 <= png.size) {
            val len = java.nio.ByteBuffer.wrap(png, pos, 4).int
            val type = String(png, pos + 4, 4, Charsets.US_ASCII)
            if (type == "IDAT") out.write(png, pos + 8, len)
            if (type == "IEND") break
            pos += 12 + len
        }
        return out.toByteArray()
    }

    /** `/stats` contourGeneration: per-zoom timings, concurrency and the cache identity. */
    fun contourJson(): Map<String, Any?> = contourGen.json() + mapOf(
        "permits" to contourPermits,
        "waitedForSameTile" to contourWaits.get(),
        "cacheVersion" to contourCacheVersion,
        "demPack" to packs.dem?.let { p -> mapOf("bytes" to p.file.length(), "mtime" to p.file.lastModified(), "identity" to identities[p]) },
        "demPacks" to packs.demPacks.map { mapOf("pack" to packs.packOf(it), "identity" to identities[it], "cacheDir" to contourDir(it)) }, // T41
        "staleCacheFilesDeleted" to ContourCache.staleFilesDeleted.get(),
        "noDemOverPack" to counters.contourNoDemOverPack.json(), // T98: should stay 0
        "warmup" to (warmup?.json()?.plus("generation" to warmupGen.json()) ?: mapOf("state" to "off", "enabled" to AppSettings.warmup)),
    )

    fun style(options: MapOptions = AppSettings.mapOptions): String { // T183: the printed sheet passes the day style
        val base = "http://127.0.0.1:$port"
        // T41: every pack's archives (vector credits first, as before); the zooms span all of them.
        val osmPacks = packs.osmPacks
        val attribution = (osmPacks + packs.demPacks).map { it.attribution }.filter { it.isNotEmpty() }.distinct().joinToString(" | ")
        // T38: with a server the sources also span the server's zooms (the pack's own range is kept inside it).
        val o = online
        // T356 (ADR 0066 build task 2): the top zooms from the real stored ranges of what the phone holds, the maps' and the
        // areas' held cells' (an area to z15 inside a map to z11 is drawn at z15); with a source set and no map, the URL range.
        val (areaDem, areaOsm) = areaZooms()
        val heldDemLo = (packs.demPacks.map { it.header.minZoom } + areaDem.map { it.minZoom }).minOrNull() ?: 8
        val heldDemHi = (packs.demPacks.map { it.header.maxZoom } + areaDem.map { it.maxZoom }).maxOrNull() ?: 14
        val demLo = if (o == null) heldDemLo else minOf(heldDemLo, o.demMinZoom) // T265: 8 in direct mode (DirectSources.DEM_MIN_ZOOM)
        val demHi = if (o == null || packs.demPacks.isNotEmpty()) heldDemHi.coerceAtMost(OnlineTiles.DEM_MAX_ZOOM) else OnlineTiles.DEM_MAX_ZOOM
        // T368: with a source set and More detail from online on, up to the source's stored maximum where it is deeper.
        val demTop = if (o == null || packs.demPacks.isEmpty()) demHi else NetworkAhead.styleTop(demHi, networkStored(Holdings.Role.DEM), io.github.jasondorjeshort.dystopo.app.online.OnlineDetail.on, OnlineTiles.DEM_MAX_ZOOM)
        // end T368
        val osmLo = (osmPacks.map { it.header.minZoom } + areaOsm.map { it.minZoom }).minOrNull() ?: 0
        val osmHi = (osmPacks.map { it.header.maxZoom } + areaOsm.map { it.maxZoom }).maxOrNull()
        // The online generation in the URLs makes MapLibre ask again for tiles it got blank while offline.
        val v = demIdentity + (o?.let { "-${it.fetcher.serverKey}-${it.fetcher.generation}" + it.fetcher.contentTag.let { c -> if (c.isEmpty()) "" else "-$c" } + OnlineService.get().renderRefreshes.get().let { r -> if (r > 0) "-r$r" else "" } } ?: "") // T74: and its content versions; T85: and the reloads after rendering (MapLibre keeps a tile it got a 503 for when the style is the same)
        // T155: the elevation source refreshes for recovered DEM tiles (DemSourceRefresh), in the DEM, contour and shade URLs only.
        val dv = if (o != null) OnlineService.get().demSourceRefreshes.get().let { n -> if (n > 0) "-d$n" else "" } else ""
        return MapLibreStyle(
            MapLibreSources(
                // The pack identity in the URL keeps MapLibre's own tile cache from serving a replaced pack's tiles.
                demTiles = token.url("$base/dem/{z}/{x}/{y}.png?v=$v$dv"), // T49: every URL carries the loopback token
                demMinZoom = demLo,
                demMaxZoom = demTop, // T368
                contourTiles = token.url("$base/contours/{z}/{x}/{y}.pbf?v=$v$dv-${contourOptions.units.symbol}$intervalTag"), // T33: unit in the URL
                // Contour tile z has the levels of DEM zoom z+1 (512-px vector tiles), and overzoomed DEM is fine
                // two levels past the pack: 20 ft contours at z15 from a z14 pack are smooth bilinear lines.
                contourMinZoom = (heldDemLo - 1).coerceAtLeast(0).let { if (o == null) it else minOf(it, OnlineTiles.CONTOUR_MIN_ZOOM) }, // T356: the held zooms
                contourMaxZoom = demTop + 1, // T368
                // `c2`: cliff lines turned downhill-right (T41), T568: by the picked elevation, so tiles cached before that are not reused.
                osmTiles = if (osmPacks.isNotEmpty() || o != null || areaOsm.isNotEmpty()) token.url("$base/osm/{z}/{x}/{y}.pbf?v=$v-c2" + (if (o != null) OnlineService.get().osmSourceRefreshes.get().let { n -> if (n > 0) "-o$n" else "" } else "")) else null, // T138: and the vector source refreshes (OsmSourceRefresh)
                osmMinZoom = if (o == null) osmLo else 0,
                osmMaxZoom = if (o == null) osmHi ?: 14 else maxOf(osmHi ?: 0, OnlineTiles.OSM_MAX_ZOOM),
                glyphs = Glyphs.styleUrl(packs.glyphDir, base).let { if (o != null && it.startsWith("http")) "$it?v=$v" else it }.let { if (it.startsWith("http")) token.url(it) else it }, // T38: refetch after offline
                attribution = attribution,
                sprite = SpriteFiles.styleUrl(packs.glyphDir?.parentFile),
                shadeTiles = token.url("$base/shade/{z}/{x}/{y}.png?v=${shade.urlVersion()}$dv"), // T47; T155: dv
                shadeMinZoom = demLo,
                shadeMaxZoom = demTop + 2, // T368
            ),
            units = contourOptions.units, // T33: labels and peak elevations in the contour unit
            textScale = AppSettings.textScale,
            options = options, // T47
        ).json()
    }

    fun demTile(z: Int, x: Int, y: Int): TileResult {
        // T356 (ADR 0066): an area's cell or a cached tile deeper than the maps answers ahead of them, with no source set too.
        // T565b: the door says which copy, a map's too; outside the maps the online path reads (and counts) what it would itself, so nothing is read twice.
        val covered = online?.packCoversDem(z, x, y) ?: true
        val theirs = !covered && held.find(Holdings.Role.DEM, z, x, y).let { it == null || it.copy == held.online(Holdings.Role.DEM, z, x, y) }
        val t = if (theirs) null else held.read(Holdings.Role.DEM, z, x, y, HeldTiles.HERE)
        if (t != null && !t.ofMap) return ok(dem, "image/png", t.bytes!!)
        demBehind(z, x, y) // T368: the network's deeper tile fetched behind the map's, which answers below at once
        if (!covered) return online!!.demTile(z, x, y) // T38: online fallback
        // T357: across a finer map's edge, composed cell by cell from the maps meeting there (after the held tile above).
        edgeDem(z, x, y)?.let { return ok(dem, "image/png", it) }
        // end T357
        if (t != null) return ok(dem, "image/png", t.bytes!!)
        // T41: the packs that overlap the tile, best first.
        val candidates = packs.demCandidates(z, x, y)
        if (candidates.isEmpty()) return TileResult.notFound().also { dem.notFound.incrementAndGet() } // the map keeps drawing the wider tile
        // Not stored: synthesize from the nearest ancestor so hillshade continues past a deep level's edge (T565b: an area's where it is the nearest).
        val started = System.nanoTime()
        val over = if (held.read(Holdings.Role.DEM, z, x, y, 1..HeldTiles.MAX_UP)?.ofMap == false) sequenceOf(heldPyramid) else emptySequence()
        val grid = (over + candidates.asSequence().map(::pyramid)).firstNotNullOfOrNull { p ->
            val ts = p.tileSize
            if (!p.covers(z, x * ts, y * ts, ts, ts)) null else p.window(z, x * ts, y * ts, ts, ts).takeUnless { g -> g.values.all { it.isNaN() } }
        }
        if (grid == null) {
            dem.notFound.incrementAndGet()
            return TileResult.notFound()
        }
        val png = terrariumPng(grid)
        demSynthesized.incrementAndGet()
        demSynthesis.add((System.nanoTime() - started) / 1e6, mapOf("tile" to "$z/$x/$y"))
        return ok(dem, "image/png", png)
    }

    /** T47: a hillshade/slope tile; the pack's where its DEM covers the tile, else the online DEM's. */
    fun shadeTile(z: Int, x: Int, y: Int): TileResult {
        val inside = packs.demFor(z, x, y) != null
        val e = askedOver("shade", z, x, y)
        val fromMaps = onlyMaps(e, inside)
        val pick = picked(e, inside, inside) { shadeElevation(z, x, y) } // T356, T568: over and beside an area's cells
        asking.get()?.let { it.pick = pick; it.online = online != null && (pick?.asks ?: !fromMaps) }
        return shade.tile(z, x, y, packCovers = fromMaps, pick = pick)
    }

    /** T188: the sun-and-shade tile of the epoch minute [minute]; T568: from the pick where an area holds some of the ground toward the sun. */
    fun sunTile(z: Int, x: Int, y: Int, minute: Long): TileResult {
        val inside = packs.demFor(z, x, y) != null
        val o = shade.sunOptions(minute)
        fun look(): PickedElevation {
            val own = shadeWindow(z, x, y)
            // The windows toward the sun for each depth the tile may be drawn for.
            val here = elevation(listOf(own))
            val top = minOf(z, HeldTiles.MAX_DEM)
            val depths = (top downTo lowZoom()).filter { k -> k == top && online != null || here.at(k, x shr (z - k), y shr (z - k)) != null }.take(SUN_DEPTHS)
            return elevation(listOf(own) + depths.flatMap { d -> ShadeTiles.sunPlan(z, x, y, d, o).windows.map { (w, _) -> PickedElevation.Window(w.zoom, w.x0, w.y0, w.width, w.height) } })
        }
        val e = look()
        return shade.sunTile(z, x, y, minute, packCovers = onlyMaps(e, inside), pick = picked(e, inside, inside, ::look))
    }

    fun osmTile(z: Int, x: Int, y: Int): TileResult {
        // T38: the online fallback where no map answers. T341 (ADR 0066): at the world overview's zooms the online tile kept on
        // the phone answers in its place, or the overview answers at once and the network's tile is fetched behind it, under the
        // setting "More detail from online" (Holdings.vectorTile).
        // T565b: the door says which copy, a map's too.
        // T600: at a map's edge its whole tiles, or another copy's tile with what it lacks from the map (HeldTiles.drawn).
        val now = held.drawn(z, x, y)
        val first = now?.tile
        val o = online
        val a by lazy { o?.vectorAnswer(z, x, y) }
        fun online(): TileResult? = when (a?.serves) {
            Holdings.Source.NETWORK -> o!!.osmTile(z, x, y)
            Holdings.Source.CACHE -> o!!.keptOsm(z, x, y)
            else -> null
        }?.let { r ->
            val body = if (r.status == 200 && first != null && PickedElevation.isArea(first)) turned(first, z, x, y, r.body) else r.body
            if (body === r.body) r else TileResult(r.status, r.contentType, body, r.widerZoom)
        }
        fun drawn(c: HeldTile): ByteArray = if (c.ofMap || PickedElevation.isArea(c)) turned(c, z, x, y, c.bytes!!) else c.bytes!!
        // What the online path would read itself, or nothing here: it answers, and counts it (nothing is read twice).
        if (first == null || now.over == null && first.copy == held.online(Holdings.Role.VECTOR, z, x, y)) online()?.let { return it }
        val d = first?.let { held.drawn(z, x, y, bytes = true) }
        val t = d?.tile
        if (first != null && t == null) online()?.let { return it }
        if (o != null && (t == null || t.clipped || t.how == HeldTile.How.OVERVIEW)) {
            if (a!!.fetchBehind) o.fetchBehind(z, x, y)
            // T565b: a tile clipped at the map's edge is drawn now, the whole one fetched behind it under the same setting.
            else if (io.github.jasondorjeshort.dystopo.app.online.OnlineDetail.on && z <= OnlineTiles.OSM_MAX_ZOOM && clipped(Holdings.Role.VECTOR, z, x, y) && o.onlineMember().let { it.allowed && z <= it.storedMaxZoom }) o.fetchBehind(z, x, y)
        }
        if (d?.over != null) {
            val parts = listOf(d.tile, d.over).associateWith(::drawn)
            val started = System.nanoTime()
            val made = held.bytesOf(d, z, x, y, parts::getValue)!!
            edgeTiming.add((System.nanoTime() - started) / 1e6, mapOf("tile" to "$z/$x/$y", "bytes" to made.size, "copies" to d.copy))
            return ok(osm, "application/x-protobuf", made)
        }
        if (t != null) return ok(osm, "application/x-protobuf", drawn(t))
        // T254: no pack stores it (no server set, or a pack's level missing the tile): cut from the nearest ancestor a pack holds.
        packWider.vector(z, x, y)?.let { c -> return TileResult(200, "application/x-protobuf", c.bytes, widerZoom = c.fromZoom).also { osm.served.incrementAndGet(); osm.bytes.addAndGet(c.bytes.size.toLong()) } }
        return TileResult.notFound().also { osm.notFound.incrementAndGet() }
    }

    /** T254: vector tiles cut from the nearest ancestor on the phone, for a tile nothing holds ([osmTile]); T565b: an area's too, as the pick has them. */
    val packWider = io.github.jasondorjeshort.dystopo.app.online.WiderZoom(version = { picks.generation }) { az, ax, ay -> held.drawn(az, ax, ay, bytes = true)?.let { held.bytesOf(it, az, ax, ay) } }

    /**
     * T63: runs [block] at the generation pool's niceness ([GEN_NICE]) and restores the thread's own after: cliff
     * rewriting decodes DEM tiles inside an OSM request on the tile pool, and is generation like the contours.
     */
    private inline fun <T> atGenerationPriority(block: () -> T): T {
        val tid = Process.myTid()
        val before = runCatching { Process.getThreadPriority(tid) }.getOrNull()
        if (before == null || before >= GEN_NICE) return block()
        runCatching { Process.setThreadPriority(GEN_NICE) }
        try {
            return block()
        } finally {
            runCatching { Process.setThreadPriority(before) }
        }
    }

    /** T41: cliff ticks on the downhill side, from the DEM pack under the tile; T49: cached on disk with the contours. */
    val cliffs = CliffTiles(counters.cliffs) { contourCache } // T65: cumulative counters

    /** T568: [bytes], vector tile z/x/y of [c], with its cliffs' ticks downhill. */
    private fun turned(c: HeldTile, z: Int, x: Int, y: Int, bytes: ByteArray): ByteArray = atGenerationPriority { cliffs.orient(z, x, y, bytes) { cliffGround(c, z, x, y) } }

    /** T568: the elevation that decides the cliff sides of [c]: the pick's over an area's ground and for an area's own tile, else the maps' as before; null: none there. */
    private fun cliffGround(c: HeldTile, z: Int, x: Int, y: Int): CliffTiles.Ground? {
        val e = cliffElevation(z, x, y)
        if (!e.areas && c.ofMap) return cliffDir(c.copy, z, x, y)?.let { dir -> CliffTiles.Ground(dir, ContourCache.key(dir, z, x, y), { cliffPyramid(z, x, y)!! }) }
        if (!e.any) return null
        val p = PickedTile(e, false, lowZoom(), decoded, ::storedName, { cliffElevation(z, x, y) }, { false }, { true })
        val from = if (c.ofMap) c.copy.substringAfterLast('@') else "${c.copy}~${bytes(c)}"
        val name = "%08x".format(CRC32().apply { update(from.toByteArray()) }.value) + p.name
        val key = ContourCache.key(ContourCache.cliffDir(ContourCache.PICK, ContourCache.PICK), z, x, y)
        return CliffTiles.Ground(name, ContourCache.pickedKey(key, name), { p.surface().pyramid }, { cache, b -> if (p.keepAs() != null) ContourCache.putPicked(cache, key, name, b) })
    }

    private fun bytes(c: HeldTile): Long = OnlineService.get().heldReader.size(c.copy, c.z, c.x, c.y, "pbf") ?: 0L

    /** The cliff cache directory of vector tile z/x/y from the map's archive [copy], named by its identity (T49); null without a DEM pack there. */
    private fun cliffDir(copy: String, z: Int, x: Int, y: Int): String? {
        val osmIdentity = copy.substringAfterLast('@')
        // T357: an edge tile's sides are decided from the maps meeting there, kept under both identities.
        edgeFor(z, x, y)?.let { m -> return ContourCache.cliffDir(osmIdentity, m.key) }
        // end T357
        val demPack = packs.demFor(z, x, y) ?: return null
        return ContourCache.cliffDir(osmIdentity, identities[demPack] ?: return null)
    }

    /** The pyramid of the DEM pack that answers DEM tile z/x/y, for [cliffs]; null outside every pack. */
    private fun cliffPyramid(z: Int, x: Int, y: Int): DemPyramid? = edgeFor(z, x, y)?.pyramid ?: packs.demFor(z, x, y)?.let(::pyramid) // T357: an edge tile's composed pyramid

    fun contourTile(z: Int, x: Int, y: Int): TileResult {
        foregroundContours.incrementAndGet()
        try {
            demBehindUnder(z, x, y) // T368: the deeper elevation under it fetched behind the map's
            // T38: outside the pack, contours come from the online DEM through the same generation path (not the pack's cache).
            // T568: over or beside an area's ground, and where online tiles lie beside a map's: made from the pick and kept under its name.
            val inside = packs.demContains(z, x, y)
            val e = askedOver("contours", z, x, y)
            val pick = picked(e, inside, packs.demFor(z, x, y, PackRoleZooms.CONTOUR) != null) { contourElevation(z, x, y) }
            asking.get()?.let { it.pick = pick; it.online = online != null && (pick?.asks ?: !onlyMaps(e, inside)) }
            val pickKey = ContourCache.key(contourDir(ContourCache.PICK), z, x, y)
            val keep = { name: String, b: ByteArray -> ContourCache.putPicked(contourCache, pickKey, name, b) }
            if (pick != null) {
                val key = ContourCache.pickedKey(pickKey, pick.name)
                if (!pick.asks) return ok(contours, "application/x-protobuf", contourBytes(key, { pick.surface().pyramid }, z, x, y, contourGen, onCacheHit = { pick.found = true; contourCacheHits.incrementAndGet() }, keep = { b -> pick.keepAs()?.let { keep(it, b) } }))
                contourCache.get(key)?.let { pick.found = true; contourCacheHits.incrementAndGet(); return ok(contours, "application/x-protobuf", it) }
            }
            // end T568
            online?.takeIf { pick != null || !onlyMaps(e, inside) }?.let { o ->
                if (o.fetcher.server == DirectSources.SERVER) DirectTrace.mark("c? $z/$x/$y") // T88
                DirectSources.staleContour(o, contourOptions, z, x, y, pick) { p, d -> generateContourTile(p, z, x, y, null, contourGen, options = d) }?.let { DirectTrace.mark("c200p $z/$x/$y ${it.size}"); return ok(contours, "application/x-protobuf", it, partial = true) } // T85: not kept
                val made = o.contourTile(z, x, y, pick, keep) { p -> DirectSources.contourOptions(contourOptions, o, z, x, y).let { d -> generateContourTile(DirectSources.contourPyramid(o, d, z, x, y, pick = pick) ?: p, z, x, y, null, contourGen, options = d) } } // T85: direct sources read the hillshade zoom; T98: a server's tile over a pack at least the pack's first zoom
                if (o.fetcher.server == DirectSources.SERVER) DirectTrace.mark("c200 $z/$x/$y ${made.size}") // T88
                return ok(contours, "application/x-protobuf", made)
            }
            // T357: across a finer map's edge, made from the maps meeting there cell by cell, kept under both maps' identities.
            edgeFor(z, x, y)?.let { m -> return ok(contours, "application/x-protobuf", contourBytes(ContourCache.key(contourDir(m.key), z, x, y), { m.pyramid }, z, x, y, contourGen)) }
            // end T357
            // T41: the DEM pack that holds the tile (else the best one overlapping it) makes it, into its own cache directory.
            val pack = packs.demFor(z, x, y, PackRoleZooms.CONTOUR) ?: return TileResult.notFound().also { contours.notFound.incrementAndGet() }
            val bytes = contourBytes(pack, z, x, y, contourGen)
            return ok(contours, "application/x-protobuf", bytes)
        } catch (e: io.github.jasondorjeshort.dystopo.app.online.OnlineTiles.NotReady) {
            DirectTrace.mark("c503 $z/$x/$y") // T88
            return TileResult(503, "text/plain", "${e.message}\n".toByteArray()) // T80; T527: MapLibre does not ask for a 503 again by itself (T88's traces): the reload after rendering does (OnlineService.refreshWhenRendered)
        } catch (e: Throwable) {
            contours.errors.incrementAndGet()
            throw e
        } finally {
            foregroundContours.decrementAndGet()
            lastForegroundDone = System.nanoTime()
        }
    }

    /**
     * Contour tile bytes of [pack] from the disk cache or generated (timed into [stats]).
     * One generation per tile: a second request for the same tile, from the map or the warm-up, waits
     * for the first.
     */
    private fun contourBytes(
        pack: Pack,
        z: Int,
        x: Int,
        y: Int,
        stats: ContourTileStats,
        cancel: (() -> Boolean)? = null,
        onCacheHit: () -> Unit = { contourCacheHits.incrementAndGet() },
    ): ByteArray = contourBytes(ContourCache.key(contourDir(pack), z, x, y), { pyramid(pack) }, z, x, y, stats, cancel, onCacheHit) // T357: one map's tiles

    // ---- T357: contour tile bytes kept as [key] from the pyramid [pyramidOf] gives (one map's, or an edge tile's; T568: the pick's, put by [keep]) ----
    private fun contourBytes(
        key: String,
        pyramidOf: () -> DemPyramid,
        z: Int,
        x: Int,
        y: Int,
        stats: ContourTileStats,
        cancel: (() -> Boolean)? = null,
        onCacheHit: () -> Unit = { contourCacheHits.incrementAndGet() },
        keep: ((ByteArray) -> Unit)? = null,
    ): ByteArray {
        contourCache.get(key)?.let {
            onCacheHit()
            return it
        }
        val p = pyramidOf()
        // end T357
        val mine = CompletableFuture<ByteArray?>()
        val running = contourInFlight.putIfAbsent(key, mine)
        if (running != null) {
            contourWaits.incrementAndGet()
            return try {
                running.get() ?: ByteArray(0)
            } catch (e: ExecutionException) {
                // T42: the warm-up gave this tile up for a map request (maybe this one): generate it here.
                if (e.cause is ContourBuildCancelled) return contourBytes(key, pyramidOf, z, x, y, stats, cancel, onCacheHit, keep) // T357
                throw e.cause ?: e
            }
        }
        try {
            val bytes = generateContourTile(p, z, x, y, key.takeIf { keep == null }, stats, cancel)
            keep?.invoke(bytes)
            mine.complete(bytes)
            return bytes
        } catch (e: Throwable) {
            mine.completeExceptionally(e)
            throw e
        } finally {
            contourInFlight.remove(key, mine)
        }
    }

    /**
     * T106: [pack]'s own elevations in contour tile z/x/y's window, read at least at the pack's first zoom
     * ([io.github.jasondorjeshort.dystopo.app.online.OnlineTiles.readFrom]) from the pack alone; empty when that fails.
     */
    private fun packWindow(pack: Pack, z: Int, x: Int, y: Int, options: ContourTileOptions, tileSize: Int): FloatArray = runCatching {
        val o = io.github.jasondorjeshort.dystopo.app.online.OnlineTiles.readFrom(options, pack.header.minZoom, z, x, y)
        ContourTiles.sample(pyramid(pack), ContourTiles.plan(z, x, y, o, tileSize)).values
    }.getOrDefault(FloatArray(0))

    /** [cancel] (T42, the warm-up's): polled between steps; true abandons the tile with [ContourBuildCancelled]. */
    private fun generateContourTile(p: DemPyramid, z: Int, x: Int, y: Int, cacheKey: String?, stats: ContourTileStats, cancel: (() -> Boolean)? = null, options: ContourTileOptions = contourOptions): ByteArray {
        val requested = System.nanoTime()
        contourSlots.acquire()
        val concurrent = stats.begin()
        try {
            val started = System.nanoTime()
            val plan = ContourTiles.plan(z, x, y, options, p.tileSize) // T85: direct sources read the hillshade's zoom
            if (cancel != null && cancel()) throw ContourBuildCancelled("contour tile $z/$x/$y cancelled before sampling")
            val grid = ContourTiles.sample(p, plan)
            val sampled = System.nanoTime()
            // T98: a pack's bounds overlap the tile but the window has no elevation at all: an empty tile where the pack has data
            // (T106: the pack's own window has some; a coast inside the pack's box has none and is not counted).
            if (grid.values.all { it.isNaN() }) {
                val overlapping = packs.demCandidates(z, x, y, PackRoleZooms.CONTOUR)
                if (overlapping.isNotEmpty() && noDemWherePackHasData(grid.values, overlapping.asSequence().map { packWindow(it, z, x, y, options, p.tileSize) })) {
                    counters.contourNoDemOverPack.add("$z/$x/$y")
                }
            }
            val tile = ContourTiles.build(grid, plan, contourOptions, cancel)
            val done = System.nanoTime()
            if (cacheKey != null) contourCache.put(cacheKey, tile.bytes) // T41: the shared LRU cache (atomic rename inside)
            // Generation time excludes waiting for a slot (reported separately as waitMs).
            stats.end(plan, tile, (done - started) / 1e6, (sampled - started) / 1e6, concurrent, (started - requested) / 1e6)
            return tile.bytes
        } catch (e: Throwable) {
            stats.abort()
            throw e
        } finally {
            contourSlots.release()
        }
    }

    /**
     * Background warm-up ([ContourTiles.warmupPlan]): one low-priority thread generates the contour tiles of
     * the pack's two lowest zooms, plus the centre tile of each higher zoom, into the disk cache, pausing
     * whenever the map's own contour requests are generating, so the first views after an install, a pack
     * switch or `/reload` are cached and the JIT and DEM caches are warm. A map request that arrives while a
     * warm-up tile is generating pre-empts it (T42): the tile's cancel check sees the request between steps
     * and level groups, the tile is dropped (`preempted` in `/stats`) and retried after the pause. Stops when
     * this service is [close]d. Timings go to [warmupGen], not [contourGen].
     *
     * T63: the map's visible tiles come first: the warm-up also stays paused until [WARMUP_QUIET_MS] after the
     * map's last contour tile, so it does not take a generation slot between two of MapLibre's request bursts.
     * It does start at once with the service, though: holding it back until the first view had settled made
     * that view slower (on a cold start it warms the JIT and the DEM decoder while the activity launches).
     */
    private fun startWarmup(): ContourWarmupProgress? {
        if (!AppSettings.warmup) return null // T33: settings switch
        val warmPack = packs.dem ?: return null // T41: the primary pack
        val header = warmPack.header
        if (pyramid == null || header.minLon >= header.maxLon || header.minLat >= header.maxLat) return null
        val bounds = BoundingBox(header.minLon, header.minLat, header.maxLon, header.maxLat)
        // The style's highest contour zoom is the pack's max + 1 (see style()).
        val plan = ContourTiles.warmupPlan(bounds, header.minZoom, zoomCount = WARMUP_ZOOMS, maxTiles = WARMUP_MAX_TILES, centreUpTo = header.maxZoom + 1)
        val progress = ContourWarmupProgress(plan.map { it.z }.distinct(), plan.size)
        if (!acquire()) return null // T144: the warm-up holds the packs open while it runs
        Thread({
            try {
                warmUp(plan, warmPack, progress)
            } finally {
                release()
            }
        }, "contour-warmup").apply { isDaemon = true; priority = Thread.MIN_PRIORITY }.start()
        return progress
    }

    private fun warmUp(plan: List<io.github.jasondorjeshort.dystopo.geo.TileId>, warmPack: Pack, progress: ContourWarmupProgress) {
        Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
        val yieldToMap = { foregroundContours.get() > 0 || closed }
        var i = 0
        while (i < plan.size) {
            val t = plan[i]
            // Yield to the map: wait while any of its contour tiles is generating.
            val pauseStart = System.nanoTime()
            // T387 (ADR 0071): no warm-up unseen; off screen it waits (a reload's close still ends it within a poll).
            while (!Foreground.started && !closed) Foreground.block(WARMUP_GATE_POLL_MS)
            while ((foregroundContours.get() > 0 || System.nanoTime() - lastForegroundDone < WARMUP_QUIET_MS * 1_000_000L) && !closed) Thread.sleep(WARMUP_POLL_MS)
            if (closed) break
            val paused = System.nanoTime() - pauseStart
            if (paused > WARMUP_POLL_MS * 500_000L) progress.paused(paused / 1e6)
            try {
                var hit = false
                contourBytes(packs.demFor(t.z, t.x, t.y, PackRoleZooms.CONTOUR) ?: warmPack, t.z, t.x, t.y, warmupGen, yieldToMap) { hit = true }
                if (hit) progress.cached() else progress.generated()
            } catch (e: ContourBuildCancelled) {
                if (closed) break
                progress.preempted()
                continue // the same tile again, after the map's requests
            } catch (e: Throwable) {
                if (closed) break
                progress.failed(e)
            }
            i++
        }
        progress.finish(stopped = closed)
    }

    /** Stops the warm-up; call when this service is replaced (its packs are about to close). */
    fun close() {
        closed = true
    }

    /**
     * T144: this service was replaced: stops the warm-up and drops the owner's reference. The packs close now when no
     * request is reading them, else when the last one releases (counted in [TileCounters.deferredCloses]).
     */
    fun dispose() {
        close()
        if (refs.releaseOwner()) counters.deferredCloses.incrementAndGet()
    }

    fun glyph(fontstack: String, range: String): TileResult {
        val dir = packs.glyphDir
        // MapLibre asks for comma-separated font stacks; serve the first font we have.
        val file = fontstack.split(",").map { it.trim() }.firstNotNullOfOrNull { font ->
            dir?.let { File(it, "$font/$range.pbf") }?.takeIf { f -> f.isFile && f.length() > 0 && f.canonicalPath.startsWith(dir.canonicalPath) } // T80: an empty file is a miss
        }
        if (file == null) {
            online?.glyph(fontstack, range)?.let { return if (it.status == 200) ok(glyphs, it.contentType, it.body) else it } // T38: from the server
            // An empty glyph set: the labels in this range draw without these characters instead of erroring.
            // T80: a valid PBF with no glyphs, not zero bytes (MapLibre fails an empty 200 and never reports loaded).
            glyphs.notFound.incrementAndGet()
            val font = fontstack.split(",").first().trim()
            return TileResult(200, "application/x-protobuf", io.github.jasondorjeshort.dystopo.app.firstrun.EmptyGlyphs.pbf(font, range))
        }
        return ok(glyphs, "application/x-protobuf", file.readBytes())
    }

    /** Deletes the cached contour tiles of every pack; returns how many files went. */
    fun clearContourCache(): Int = ContourCache.clear() // T41: every pack's directory

    private fun ok(c: SourceCounters, type: String, bytes: ByteArray, partial: Boolean = false): TileResult {
        c.served.incrementAndGet()
        c.bytes.addAndGet(bytes.size.toLong())
        return TileResult(200, type, bytes, partial = partial)
    }

    companion object {
        /** T568: the depths whose windows toward the sun are looked at: the tile's own and the two next to it. */
        private const val SUN_DEPTHS = 3

        /** A Terrarium PNG of [grid] (the pack path's synthesis; T254: the online cache's too). */
        fun terrariumPng(grid: io.github.jasondorjeshort.dystopo.dem.ElevationGrid): ByteArray {
            val argb = TileWindows.encodeTerrarium(grid)
            val bitmap = Bitmap.createBitmap(argb, grid.width, grid.height, Bitmap.Config.ARGB_8888)
            val png = ByteArrayOutputStream(64 * 1024).also { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
            bitmap.recycle()
            return png
        }

        /**
         * DEM tile decoder (T42): `kotlin` (default), the shared pure-Kotlin [TerrariumPngDecoder] with the
         * pure-Kotlin [Inflate], straight to elevations, no Bitmap; `kotlin-zip`, the same decoder with zlib
         * from java.util.zip (slower on the emulator, see [Inflate]); or `bitmap`, the old
         * [BitmapImageDecoder] through BitmapFactory, kept for comparison. Not persisted:
         * `POST /settings?decoder=kotlin|kotlin-zip|bitmap` switches it for this process and reopens the tiles.
         */
        @Volatile
        var decoderName: String = "kotlin"
            private set

        val DECODERS = listOf("kotlin", "kotlin-zip", "bitmap")

        /** One [Inflater] per thread, reset between tiles (one per tile would churn native memory). */
        private val inflaters = ThreadLocal.withInitial { Inflater() }

        private val zipInflate: Decompressor = { input, size ->
            val inflater = inflaters.get()!!
            inflater.reset()
            inflater.setInput(input)
            val out = ByteArray(size)
            var n = 0
            while (n < size && !inflater.finished()) {
                val k = inflater.inflate(out, n, size - n)
                if (k == 0 && (inflater.needsInput() || inflater.needsDictionary())) break
                n += k
            }
            require(n == size) { "zlib stream ended after $n of $size bytes" }
            out
        }

        /** The shared decoder; BitmapFactory takes the PNGs it does not read (palette, grey, 16-bit). */
        val kotlinDecoder = TerrariumPngDecoder(Inflate.zlib, BitmapImageDecoder)

        /** [kotlinDecoder] with java.util.zip's inflate, for comparison. */
        val kotlinZipDecoder = TerrariumPngDecoder(zipInflate, BitmapImageDecoder)

        /** The DEM decoder [decoderName] selects, for every [DemPyramid] of the app (pack and online). */
        fun demDecoder(): ImageDecoder = when (decoderName) {
            "bitmap" -> BitmapImageDecoder
            "kotlin-zip" -> kotlinZipDecoder
            else -> kotlinDecoder
        }

        /** Sets the decoder from a `/settings` value and reopens the tiles; returns an error message for a bad value. */
        fun setDecoder(app: DystopoApp, raw: String): String? {
            val name = raw.trim().lowercase()
            if (name !in DECODERS) return "decoder must be one of $DECODERS (got $raw)"
            if (name != decoderName) {
                decoderName = name
                app.reload()
            }
            return null
        }

        /** T63: generation requests (contours, shade) run on the server's generation pool, below the tile pool. */
        fun isGenerationRequest(path: String): Boolean = path.startsWith("/contours/") || path.startsWith("/shade/")

        /**
         * T88: requests that may wait seconds on the network: DEM, contour and shade tiles while the phone reads the
         * sources itself (no server; [OnlineService.isDirect]). They run on the server's wait pool ([LocalServer]), so
         * the tile and generation workers stay free for OpenFreeMap tiles and for tiles whose DEM is there.
         */
        fun isWaitingRequest(path: String): Boolean =
            (path.startsWith("/dem/") || path.startsWith("/contours/") || path.startsWith("/shade/")) &&
                runCatching { OnlineService.get().isDirect }.getOrDefault(false)

        /** T88: the wait pool's most workers: MapLibre asks for a few dozen tiles of a view at once. */
        const val WAIT_THREADS = 48

        /** T63: tiles generating at once and the server's generation pool size; one core is left to the map renderer. */
        val GEN_THREADS = (Runtime.getRuntime().availableProcessors() - 1).coerceIn(2, 8)

        /**
         * T63: niceness of the generation pool's threads: the default, below the pack reads ([TILE_NICE]) and
         * above the warm-up (background, 10). Nice 4 was tried: on the loaded emulator (MapLibre plus the release
         * script's `screencap`) contour tiles then took about three times as long.
         */
        const val GEN_NICE = 0

        /** T63: niceness of the server's tile pool (pack reads, glyphs, the style): slightly ahead of generation. */
        const val TILE_NICE = -2

        /** T63: the warm-up resumes this long after the map's last contour tile. */
        const val WARMUP_QUIET_MS = 1_000L

        /** Lowest pack zooms warmed up: the fitted whole-pack view and the first zoom-in. */
        const val WARMUP_ZOOMS = 2
        const val WARMUP_MAX_TILES = 256
        const val WARMUP_POLL_MS = 50L
        /** T387: how often a warm-up held for the screen looks at its close. */
        const val WARMUP_GATE_POLL_MS = 5_000L
        /** DEM pyramids kept at once (T41): 96 decoded tiles, 24 MB, each. */
        const val MAX_PYRAMIDS = 2

        /** T357: decoded tiles kept per set of maps meeting at an edge (256 KB each). */
        const val EDGE_CACHE_TILES = 64 // end T357

    }
}
