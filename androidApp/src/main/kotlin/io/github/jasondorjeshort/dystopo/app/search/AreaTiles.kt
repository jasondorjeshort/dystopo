package io.github.jasondorjeshort.dystopo.app.search

import io.github.jasondorjeshort.dystopo.app.Foreground
import io.github.jasondorjeshort.dystopo.app.areas.AreaDownload
import io.github.jasondorjeshort.dystopo.app.areas.Areas
import io.github.jasondorjeshort.dystopo.app.online.OnlineFetcher
import io.github.jasondorjeshort.dystopo.app.online.OnlineService
import io.github.jasondorjeshort.dystopo.app.online.settled
import io.github.jasondorjeshort.dystopo.app.online.settledYes
import io.github.jasondorjeshort.dystopo.areas.AreaManifest
import io.github.jasondorjeshort.dystopo.areas.TileSet
import io.github.jasondorjeshort.dystopo.areas.TilesItem
import io.github.jasondorjeshort.dystopo.pmtiles.TileIds
import io.github.jasondorjeshort.dystopo.search.SearchIndexBuilder
import io.github.jasondorjeshort.dystopo.search.TileListSource

/**
 * T377: the read of an area kept as tiles: its vector tiles in the online cache, for the sky views' peak names (T378,
 * `HorizonData`) and the routes of an area above the pieces' zoom; search has only the areas and what each was to hold from here
 * and reads the tiles through the one door (T580, [PickedPlaces]). An area is "kept as tiles" when it is finished, has no pack and is
 * readable: the set [Areas.lookupHoldings] gives as `Kind.AREA` holdings (the vector profile OpenMapTiles, the online
 * source's), here with their records (id, versions, source), which the holdings do not carry. Its vector tiles are the
 * `osm` item of its manifest (the rows its download walked, margin included), under the cache keys a download writes
 * ([Areas.keyPrefixes]: the current version of each source, then an older one a pin holds), gzipped or not
 * ([OnlineFetcher.gunzipIfNeeded]). A download skips a vector tile that an open map answers, so an area drawn over an open
 * pack holds fewer tiles than its shape: [present] and [source] say which are there. Any thread but the UI one (the
 * cache's files and the manifest are read).
 */
object AreaTiles {
    /** The areas kept as tiles (finished, no pack, readable): [Areas.lookupHoldings]' `Kind.AREA` set, as records. T573b: and those not finished that have a block whole ([whole]). */
    fun areas(): List<Areas.Record> = Areas.all().filter { isMap(it) && (keptAsTiles(it) || it.pack == null && it.opaque == null && whole.of(it).squares.isNotEmpty()) }

    /**
     * T620: [areas] for who cannot wait for a count: an unfinished one by its last count, and one that was never counted when [uncounted] (what a place in
     * it has is told by [holds]).
     */
    fun counted(uncounted: Boolean = true): List<Areas.Record> = tiled().filter { keptAsTiles(it) || (whole.known(it)?.squares?.isNotEmpty() ?: uncounted) }

    /** T620: every area of tiles, finished or not: for who asks of a place in it next ([holds]). */
    fun tiled(): List<Areas.Record> = Areas.all().filter { isMap(it) && (keptAsTiles(it) || isUnfinished(it)) }

    /** T618: the finished ones of [areas] alone, whose blocks nobody looks at for it ([WholeBlocks.of] took a minute over an unfinished area of 28,000 blocks). */
    fun finished(): List<Areas.Record> = Areas.all().filter { isMap(it) && keptAsTiles(it) }

    private fun isMap(r: Areas.Record) = !Areas.peakNames(r) && !io.github.jasondorjeshort.dystopo.app.areas.RoadsRows.routingOnly(r) // T403: a peak names row is no map; T434: nor a roads row (layer B's, never A's)

    @Volatile private var parts: Pair<List<Areas.Record>, List<Areas.Record>>? = null

    /** T573b: whether [r] is an area of tiles that is not finished. */
    fun isUnfinished(r: Areas.Record): Boolean = r.pack == null && r.opaque == null && !keptAsTiles(r) && isMap(r)

    /** The areas of tiles that are not finished; the same list while [Areas.list] is. */
    private fun unfinished(): List<Areas.Record> {
        Areas.all() // read from the disk by now
        val all = Areas.list
        return parts?.takeIf { it.first === all }?.second ?: all.filter(::isUnfinished).also { parts = all to it }
    }

    /** T573b: the blocks that an unfinished area has whole: there it counts as a finished one does. */
    val whole: WholeBlocks by lazy {
        val app = io.github.jasondorjeshort.dystopo.app.DystopoApp.instance
        WholeBlocks({ app.tiles.picks.block(it) }, { app.tiles.picks.generation }, ::unfinished, behind = { Thread(it, "dystopo-whole-blocks").apply { isDaemon = true }.start() }, ground = { app.tiles.picks.groundOf(it.x, it.y) },
            failed = { android.util.Log.w("dystopo-search", "a look at the blocks of an unfinished area failed", it) })
    }

    /** Whether area [r] has all it asks of the map block [s]: a finished one does. T620: looks at that block alone; null on the UI's thread while it is not known. */
    fun holds(r: Areas.Record, s: io.github.jasondorjeshort.dystopo.app.routing.Square): Boolean? = if (keptAsTiles(r)) true else whole.has(r, s)

    /** What of [r]'s tiles is held, for the names of what is made from them: another when they are others. Of an unfinished one its whole blocks. */
    fun heldKey(r: Areas.Record): String = if (keptAsTiles(r)) "${r.tiles}:${r.bytes}:${r.downloadMs}" else "${whole.of(r).name}::"

    /**
     * What the search was built from of [r]: another when a run is due at once. Of an unfinished one no more than that it is one: the blocks
     * that a download brings are changes to what the phone holds, for which the runs rest ([ShardRules.due]).
     */
    fun searchKey(r: Areas.Record): String = "${r.id}|${versionsKey(r)}|${if (keptAsTiles(r)) heldKey(r) else "part"}"

    /**
     * Pure: [r] is an area kept as tiles (the filter [Areas.lookupHoldings] applies, [Areas.keptWhole]). T386: also while a raise
     * of detail downloads, waits (Later) or was cut short, since the area holds its old detail whole meanwhile; the index's
     * fingerprint counts the tiles present, so tiles the raise brings rebuild it on a later use. A first download not finished
     * (no raise) stays out.
     */
    fun keptAsTiles(r: Areas.Record): Boolean = Areas.keptWhole(r)

    /**
     * [r]'s vector tile item: its saved manifest's, else the one the phone makes for its shape; null when it has none. T573b: of an unfinished area what lies
     * in the blocks it has whole, null without one; with [all] its whole item.
     */
    fun vectorItem(r: Areas.Record, all: Boolean = false): TilesItem? {
        val m = Areas.manifest(r.id) ?: runCatching { AreaDownload.localManifest(r.area, r.source) }.getOrNull() ?: return null
        val item = m.items.filterIsInstance<TilesItem>().firstOrNull { it.route == AreaManifest.ROUTE_OSM }
        if (item == null || all || keptAsTiles(r)) return item
        return WholeBlocks.cut(item.tiles, whole.of(r).squares).takeIf { it.isNotEmpty() }?.let { item.copy(tiles = it) }
    }

    /** [r]'s vector tile rows per zoom (empty when it has no vector item). */
    fun vectorCover(r: Areas.Record): Map<Int, TileSet> = vectorItem(r)?.tiles.orEmpty()

    /** The copies [r]'s vector tiles may lie under, in the order a lookup tries them: from the source it was fetched from first, whichever is set now. */
    fun prefixes(r: Areas.Record): List<String> = Areas.copiesOf(r, AreaManifest.ROUTE_OSM)

    /**
     * The shared read (T378 calls it): the MVT bytes of [r]'s vector tile [z]/[x]/[y] from the online cache, unpacked, or
     * null when the cache does not hold it. [prefixes] may be passed when many tiles are read ([prefixes] of [r]).
     */
    fun vectorTile(r: Areas.Record, z: Int, x: Int, y: Int, prefixes: List<String> = prefixes(r), ext: String = EXT): ByteArray? {
        val held = OnlineService.get(io.github.jasondorjeshort.dystopo.app.DystopoApp.instance).heldReader
        return held.settled { prefixes.firstNotNullOfOrNull { held.read(it, z, x, y, ext) } }?.let(OnlineFetcher::gunzipIfNeeded)
    }

    /** T405: the stored size of the vector tile [z]/[x]/[y] under the first of [prefixes] that holds it, or null when none does. */
    fun sizeOf(z: Int, x: Int, y: Int, prefixes: List<String>, ext: String = EXT): Long? {
        val held = OnlineService.get(io.github.jasondorjeshort.dystopo.app.DystopoApp.instance).heldReader
        return held.settled { prefixes.firstNotNullOfOrNull { held.size(it, z, x, y, ext) } }
    }

    /** Whether the cache holds [r]'s vector tile [z]/[x]/[y] under one of [prefixes]. */
    fun present(z: Int, x: Int, y: Int, prefixes: List<String>, ext: String = EXT): Boolean {
        val held = OnlineService.get(io.github.jasondorjeshort.dystopo.app.DystopoApp.instance).heldReader
        return held.settledYes { prefixes.any { held.has(it, z, x, y, ext) } }
    }

    /**
     * [r]'s versions of its vector tiles (per source, sorted). T405: their content version alone ([VECTOR_NAMES]), so an
     * elevation-only change (T398's `z12d14`, an Update that fetched new elevation, a DEM migration) is none.
     */
    fun versionsKey(r: Areas.Record): String = versionsKeyOf(r.versions, VECTOR_NAMES)

    /** Pure: [versions] (source to name to version) as one string, keeping the names in [names] (null: all). */
    fun versionsKeyOf(versions: Map<String, Map<String, String>>, names: Set<String>?): String =
        versions.toSortedMap().entries.joinToString(";") { (s, v) ->
            s + "=" + v.filterKeys { names == null || it in names }.toSortedMap().entries.joinToString(",") { (k, x) -> "$k@$x" }
        }

    /** T405: the content names a place index reads: the vector tiles' (`OnlineFetcher.VERSION_OF` of the `osm` route). */
    val VECTOR_NAMES: Set<String> = setOfNotNull(OnlineFetcher.VERSION_OF[AreaManifest.ROUTE_OSM])

    /**
     * T405: an index fingerprint ([TileListSource.fingerprintOf]) with the elevation's version taken out of its key: an index built
     * before T405 named every content version (`sources=dem@,osm@`), though a place index reads no elevation. Pure.
     */
    private fun withoutElevation(fingerprint: String): String = DEM_IN_KEY.replace(fingerprint, "")

    private val DEM_IN_KEY = Regex("(?<=[=,])dem@[^,;:]*,?")

    /** T405, T580: whether an area's index from before the shards, by its [indexFingerprint], was built from the tiles [scanFingerprint] counts (elevation versions aside). Pure. */
    fun sameTiles(indexFingerprint: String, scanFingerprint: String): Boolean = withoutElevation(indexFingerprint) == withoutElevation(scanFingerprint)

    /**
     * What [source] found: the tile source and, per scanned zoom, the tiles the area's shape asks for and those missing. T405:
     * [bytes] the stored bytes of the tiles present per zoom (what the index's heap grows with).
     */
    class Scan(
        val source: TileListSource, val planned: Map<Int, Int>, val missing: Map<Int, Int>, val zooms: List<Int>, val ms: Long,
        val bytes: Map<Int, Long> = emptyMap(),
    ) {
        val tilesMissing: Int get() = missing.values.sum()
        val tilesPlanned: Int get() = planned.values.sum()
        val deepestZoom: Int? get() = zooms.lastOrNull()

        /** T405: the stored bytes of the tiles present at [at] (all scanned zooms by default). */
        fun bytesAt(at: List<Int> = zooms): Long = at.sumOf { bytes[it] ?: 0L }
    }

    /**
     * [r]'s vector tiles as a [TileListSource] for the index, at the zooms the builder scans
     * ([SearchIndexBuilder.zoomsFor] of the item's zooms): each tile of the item's rows at those zooms that the cache holds
     * now. The source's key is the area's id and versions, so its fingerprint changes with either and with the tiles
     * present. The reads wait while the app is off the screen (ADR 0071: the work pauses at Home and goes on at the return).
     */
    fun source(r: Areas.Record): Scan? {
        val t0 = System.currentTimeMillis()
        val item = vectorItem(r) ?: return null
        val zooms = item.tiles.keys.takeIf { it.isNotEmpty() }?.let { SearchIndexBuilder.zoomsFor(it.min(), it.max()) }.orEmpty()
        val pre = prefixes(r)
        val present = LinkedHashMap<Int, List<Long>>()
        val planned = LinkedHashMap<Int, Int>()
        val missing = LinkedHashMap<Int, Int>()
        val bytes = LinkedHashMap<Int, Long>()
        for (z in zooms) {
            val set = item.tiles[z] ?: continue
            val ids = ArrayList<Long>()
            var miss = 0
            var sum = 0L
            set.forEachRow { y, x0, x1 ->
                for (x in x0..x1) {
                    val size = sizeOf(z, x, y, pre, item.ext) // T405: present, and its weight for the estimate
                    if (size != null) { ids += TileIds.fromZxy(z, x, y); sum += size } else miss++
                }
            }
            present[z] = ids
            planned[z] = set.size
            missing[z] = miss
            bytes[z] = sum
        }
        val b = r.area.bounds
        val src = TileListSource(
            "${r.id}:${versionsKey(r)}", item.tiles.keys.min(), item.tiles.keys.max(), (b.minLat + b.maxLat) / 2, present,
        ) { z, x, y ->
            Foreground.block() // ADR 0071: off the screen the build waits
            vectorTile(r, z, x, y, pre, item.ext)
        }
        return Scan(src, planned, missing, zooms, System.currentTimeMillis() - t0, bytes)
    }

    /** The vector tiles' extension a download writes (`AreaManifest.tileItems`' `osm` item). */
    const val EXT = "pbf"
}
