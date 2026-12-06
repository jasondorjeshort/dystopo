package io.github.jasondorjeshort.dystopo.search

import io.github.jasondorjeshort.dystopo.areas.AreaManifest
import io.github.jasondorjeshort.dystopo.areas.CellKey
import io.github.jasondorjeshort.dystopo.areas.CellSet
import io.github.jasondorjeshort.dystopo.areas.Cells
import io.github.jasondorjeshort.dystopo.areas.Want
import io.github.jasondorjeshort.dystopo.areas.WantUnion
import io.github.jasondorjeshort.dystopo.geo.WebMercator
import io.github.jasondorjeshort.dystopo.pmtiles.TileIds
import kotlin.math.roundToLong

/**
 * T460: one search shard's key: a z8 tile, a z9 or z10 tile it split into ([SearchShards]), or the [OVERVIEW] shard of the
 * z6 and z7 tiles. A shard is keyed by its tile whatever depth the cells in it hold (proposal 0081; ADR 0079 item 6 as
 * amended 2026-12-05).
 */
data class ShardKey(val z: Int, val x: Int, val y: Int) {
    val overview: Boolean get() = this == OVERVIEW

    /** The shard's index file: `<z>-<x>-<y>-search.idx`, or `overview-search.idx`. */
    val fileName: String get() = if (overview) OVERVIEW_NAME + SearchIndex.SUFFIX else "$z-$x-$y${SearchIndex.SUFFIX}"

    /** The latitude in the middle of the shard's tile (the overview's is its tiles', [SearchShard.midLat]). */
    val midLat: Double get() = WebMercator.yToLat(y + 0.5, z)

    /** True when tile [tz]/[tx]/[ty] (at [tz] at or past [z]) lies inside this shard's tile. */
    fun contains(tz: Int, tx: Int, ty: Int): Boolean = !overview && tz >= z && tx shr (tz - z) == x && ty shr (tz - z) == y

    override fun toString() = if (overview) OVERVIEW_NAME else "$z/$x/$y"

    companion object {
        private const val OVERVIEW_NAME = "overview"

        /** The overview shard (keyed as the world tile; it holds the z6 and z7 tiles, [SearchShards.OVERVIEW_ZOOMS]). */
        val OVERVIEW = ShardKey(0, 0, 0)

        /** The key of a shard's index file ([fileName]), or null for any other name (a `.tmp`, a stray file). */
        fun parse(fileName: String): ShardKey? {
            if (!fileName.endsWith(SearchIndex.SUFFIX)) return null
            val stem = fileName.removeSuffix(SearchIndex.SUFFIX)
            if (stem == OVERVIEW_NAME) return OVERVIEW
            val p = stem.split('-')
            if (p.size != 3) return null
            val z = p[0].toIntOrNull() ?: return null
            val x = p[1].toIntOrNull() ?: return null
            val y = p[2].toIntOrNull() ?: return null
            if (z !in SearchShards.SHARD_ZOOM..SearchShards.FLOOR_ZOOM || x !in 0 until (1 shl z) || y !in 0 until (1 shl z)) return null
            return ShardKey(z, x, y)
        }
    }
}

/**
 * T460: one shard of a plan: its [key], the [bytes] of the tiles its build reads ([SearchShards.plan]'s input, summed), the
 * tile count, the [zooms] it scans (the builder's `scanZooms`), and [fewerZooms]: a floor shard (z10) still over the budget,
 * which keeps T405's fewer-zooms path (it finds the larger places there; nothing is refused outright).
 */
class SearchShard(val key: ShardKey, val bytes: Long, val tiles: Int, val zooms: List<Int>, val fewerZooms: Boolean, val midLat: Double) {
    fun json(): Map<String, Any?> = linkedMapOf(
        "key" to key.toString(), "file" to key.fileName, "bytes" to bytes, "tiles" to tiles, "zooms" to zooms, "fewerZooms" to fewerZooms,
    )

    override fun toString() = "SearchShard($key, $bytes bytes, $tiles tiles, zooms $zooms${if (fewerZooms) ", fewer zooms" else ""})"
}

/**
 * T460: what search reads of a holding ([SearchShards.searchCells]): [held], the held cells of every want with search, and
 * [depths], each such want's cells at its depth (the deepest map zoom it asks: z14 for Full and Medium, z13 for Less, z7 for
 * the roads form), within [held]. A shard's leaves are depth tiles; its other zooms are held ancestors of them.
 */
class SearchCells(val held: CellSet, val depths: CellSet)

/**
 * T460: the shard set of a holding ([SearchShards.plan]): the shards in key order (z, then rows, then columns; the overview
 * first), the tiles each one reads ([tiles]), and the shards a changed cell dirties ([dirtied]).
 */
class SearchShardPlan internal constructor(
    val shards: List<SearchShard>,
    val budget: Long,
    /** Scanned tiles per zoom: packed x/y to bytes. */
    private val scan: Map<Int, Map<Long, Double>>,
) {
    private val byKey: Map<ShardKey, SearchShard> = shards.associateBy { it.key }

    /** The shards under each z8 tile (itself, or the z9 and z10 shards it split into). */
    private val byZ8: Map<ShardKey, List<SearchShard>> = shards.filter { !it.key.overview }
        .groupBy { s -> ShardKey(SearchShards.SHARD_ZOOM, s.key.x shr (s.key.z - SearchShards.SHARD_ZOOM), s.key.y shr (s.key.z - SearchShards.SHARD_ZOOM)) }

    /** The scanned tiles at z8 and deeper, grouped by their z8 tile (made on the first [tiles] call). */
    private val tilesByZ8: Map<Long, List<Pair<Int, Long>>> by lazy {
        val m = HashMap<Long, MutableList<Pair<Int, Long>>>()
        for ((z, tiles) in scan) {
            if (z < SearchShards.SHARD_ZOOM) continue
            for (k in tiles.keys) m.getOrPut(SearchShards.parent(k, z - SearchShards.SHARD_ZOOM)) { ArrayList() } += z to k
        }
        m
    }

    val overview: SearchShard? get() = byKey[ShardKey.OVERVIEW]

    operator fun get(key: ShardKey): SearchShard? = byKey[key]

    val keys: Set<ShardKey> get() = byKey.keys

    /**
     * The tiles shard [key]'s build reads, per zoom, as tile ids ([TileIds], ascending; what `TileListSource` takes): the
     * scanned tiles inside it, and a scanned tile coarser than the shard that holds it (a z9 tile a Less part's z10 shard
     * reads for prominence; every shard under it reads it). Empty for a key not in the plan.
     */
    fun tiles(key: ShardKey): Map<Int, List<Long>> {
        if (key !in byKey) return emptyMap()
        val out = HashMap<Int, MutableList<Long>>()
        if (key.overview) {
            for (z in SearchShards.OVERVIEW_ZOOMS) scan[z]?.keys?.forEach { k -> out.getOrPut(z) { ArrayList() } += id(z, k) }
        } else {
            val z8 = SearchShards.parent(SearchShards.pack(key.x, key.y), key.z - SearchShards.SHARD_ZOOM)
            for ((z, k) in tilesByZ8[z8].orEmpty()) if (key.contains(z, SearchShards.xOf(k), SearchShards.yOf(k))) out.getOrPut(z) { ArrayList() } += id(z, k)
            for (az in SearchShards.SHARD_ZOOM until key.z) {
                val ak = SearchShards.parent(SearchShards.pack(key.x, key.y), key.z - az)
                if (scan[az]?.containsKey(ak) == true) out.getOrPut(az) { ArrayList() } += id(az, ak)
            }
        }
        return out.toSortedMap().mapValues { (_, ids) -> ids.sorted() }
    }

    /**
     * The shards [changed] dirties (the cells whose content version moved: a refresh, an update): each shard that reads a tile
     * of a changed cell's mask ([tiles]). A z14 cell is one z11 tile, so it dirties one shard; a z13 cell where a z14 cell is
     * held under it dirties none (that shard does not scan z13); a z6 or z7 tile dirties the overview. Cells of other routes
     * than the plan's are ignored. A cell added or released changes the plan itself: plan again.
     */
    fun dirtied(changed: CellSet, route: String = AreaManifest.ROUTE_OSM): Set<ShardKey> {
        val out = LinkedHashSet<ShardKey>()
        changed.forEach { c ->
            if (c.key.route != route) return@forEach
            val z = c.key.z
            val tiles = scan[z] ?: return@forEach
            c.forEachTile { x, y ->
                if (!tiles.containsKey(SearchShards.pack(x, y))) return@forEachTile
                if (z < SearchShards.SHARD_ZOOM) {
                    out += ShardKey.OVERVIEW
                    return@forEachTile
                }
                for (sz in SearchShards.SHARD_ZOOM..minOf(z, SearchShards.FLOOR_ZOOM)) byKey[ShardKey(sz, x shr (z - sz), y shr (z - sz))]?.let { out += it.key }
                if (z < SearchShards.FLOOR_ZOOM) {
                    // A tile coarser than the shards it holds: every shard under it reads it.
                    byZ8[ShardKey(SearchShards.SHARD_ZOOM, x shr (z - SearchShards.SHARD_ZOOM), y shr (z - SearchShards.SHARD_ZOOM))]?.forEach { s ->
                        if (s.key.z > z && s.key.x shr (s.key.z - z) == x && s.key.y shr (s.key.z - z) == y) out += s.key
                    }
                }
            }
        }
        return out
    }

    fun json(): Map<String, Any?> = linkedMapOf(
        "shards" to shards.size,
        "overview" to (overview != null),
        "split" to shards.count { it.key.z > SearchShards.SHARD_ZOOM },
        "fewerZooms" to shards.count { it.fewerZooms },
        "bytes" to shards.sumOf { it.bytes },
        "tiles" to shards.sumOf { it.tiles },
        "budget" to budget,
        "list" to shards.map { it.json() },
    )

    private fun id(z: Int, k: Long) = TileIds.fromZxy(z, SearchShards.xOf(k), SearchShards.yOf(k))
}

/**
 * T460 (ADR 0079 item 6 as amended 2026-12-05; proposal `0081-the-partition-is-the-cell.md`, its search part as adopted):
 * the search shard planner, pure. T458 builds and reads the shards on the phone.
 *
 * **What a shard reads.** The held vector cells of every want with search, and each want's cells at its depth
 * ([searchCells], [SearchCells]). A depth tile at z8 or deeper is a *leaf* unless a deeper depth tile lies inside it (the
 * deeper wins: a z13 tile of a Less want where a Full want holds z14 is not scanned; whole cells, T466, make a z11 tile all
 * one or the other); a shard scans each leaf at its depth d and the held tiles two and four zooms up that hold it
 * ([SearchIndexBuilder.zoomsFor] for each depth held in it: z10, z12, z14; z9, z11, z13 where only a Less want holds). A
 * held tile that is neither (the shallower zooms' whole cells beyond a want's depth cells, T466) is not scanned. The held
 * z6 and z7 tiles ([OVERVIEW_ZOOMS]) go to the one overview shard ([ShardKey.OVERVIEW]), which carries the roads rows' z7
 * names.
 *
 * **The split rule, with hysteresis.** A shard is a z8 tile ([SHARD_ZOOM]) holding a scanned tile. Its bytes are the sum of
 * its tiles' bytes: an input ([plan]'s `bytes`, the store's tile file sizes per cell; the ledger holds none and
 * [WantUnion.bytes] is an estimate), spread evenly over the held tiles of a cell (exact for z14 and z13 cells, one z11 or z10
 * tile each; z10 to z12 cells span more than one floor shard and are only prominence zooms). A shard over the [budget]
 * splits into its four z9 children, those into z10 ([FLOOR_ZOOM]), each child kept only where it holds a scanned tile. A
 * shard the previous plan had split (the `previous` keys, read back from the shard files' names, [ShardKey.parse]) merges its
 * children back only when its bytes fall under half the budget, so one refreshed tile does not flap a shard. A z10 shard
 * still over the budget is marked [SearchShard.fewerZooms].
 *
 * **What a change dirties.** [SearchShardPlan.dirtied]: the shards that read a tile of a changed cell.
 */
object SearchShards {
    /** The zoom of a shard before any split. */
    const val SHARD_ZOOM = 8

    /** The deepest a shard splits to. */
    const val FLOOR_ZOOM = 10

    /** The zooms the overview shard holds. */
    val OVERVIEW_ZOOMS: IntRange = 6..7

    /** The split budget's starting figure: 64 MB of tiles (proposal 0081; T458 sets it after re-measuring the estimate's weight). */
    const val DEFAULT_BUDGET: Long = 64L * 1024 * 1024

    /**
     * What search reads of [held]: the cells of every want with search among [wants] ([WantUnion.cellsOf]: a pack's want asks
     * none, its own index answers there; `keep` false asks none), of [route] only, and each want's cells at its deepest zoom
     * of that route (its depth), both within [held].
     */
    fun searchCells(union: WantUnion, wants: List<Want>, held: CellSet, route: String = AreaManifest.ROUTE_OSM): SearchCells {
        val asked = ArrayList<CellSet>()
        val depths = ArrayList<CellSet>()
        for (w in wants) {
            if (!w.flags.search) continue
            val b = CellSet.Builder()
            union.cellsOf(w).forEach { c -> if (c.key.route == route) b.add(c) }
            val cells = b.build()
            if (cells.isEmpty) continue
            asked += cells
            val d = cells.routes.maxOf { (s, r) -> cells.zooms(s, r).max() }
            val db = CellSet.Builder()
            cells.forEach { c -> if (c.key.z == d) db.add(c) }
            depths += db.build()
        }
        return SearchCells(WantUnion.intersect(held, Cells.union(asked)), WantUnion.intersect(held, Cells.union(depths)))
    }

    /**
     * The shard set of [search] ([searchCells]; cells of other routes than [route] are ignored). [bytes] gives the bytes of a
     * cell's held tiles (its mask's), [previous] the shard keys of the last plan (for the hysteresis), [budget] the split
     * budget in the same unit as [bytes].
     */
    fun plan(
        search: SearchCells,
        bytes: (CellKey) -> Long,
        previous: Collection<ShardKey> = emptyList(),
        budget: Long = DEFAULT_BUDGET,
        route: String = AreaManifest.ROUTE_OSM,
    ): SearchShardPlan {
        require(budget > 0) { "budget $budget" }
        // Held tiles per zoom, each with its share of its cell's bytes.
        val held = HashMap<Int, HashMap<Long, Double>>()
        search.held.forEach { c ->
            if (c.key.route != route || c.tiles == 0) return@forEach
            val per = bytes(c.key).toDouble() / c.tiles
            val m = held.getOrPut(c.key.z) { HashMap() }
            c.forEachTile { x, y ->
                val k = pack(x, y)
                m[k] = (m[k] ?: 0.0) + per
            }
        }
        // Depth tiles at z8 or deeper, and at each depth zoom the tiles a deeper depth tile lies in (the deeper wins).
        val depth = HashMap<Int, HashSet<Long>>()
        search.depths.forEach { c ->
            if (c.key.route != route || c.key.z < SHARD_ZOOM) return@forEach
            val set = depth.getOrPut(c.key.z) { HashSet() }
            c.forEachTile { x, y -> set += pack(x, y) }
        }
        val deeper = HashMap<Int, HashSet<Long>>()
        for ((dz, set) in depth) for (z in depth.keys) if (z < dz) {
            val into = deeper.getOrPut(z) { HashSet() }
            for (k in set) into += parent(k, dz - z)
        }
        // The scanned tiles: each leaf and its held ancestors two and four zooms up; the overview's zooms whole.
        val scan = HashMap<Int, HashMap<Long, Double>>()
        for ((z, set) in depth) {
            val m = held[z] ?: continue
            val covered = deeper[z]
            for (k in set) {
                if (covered != null && k in covered) continue
                val b = m[k] ?: continue
                scan.getOrPut(z) { HashMap() }[k] = b
                for (d in intArrayOf(2, 4)) {
                    val az = z - d
                    if (az < SHARD_ZOOM) break
                    val ak = parent(k, d)
                    held[az]?.get(ak)?.let { scan.getOrPut(az) { HashMap() }[ak] = it }
                }
            }
        }
        for (z in OVERVIEW_ZOOMS) held[z]?.let { scan[z] = HashMap(it) }

        // Bytes, tile counts and zooms inside each z8, z9 and z10 tile.
        val inBytes = Array(FLOOR_ZOOM + 1) { HashMap<Long, Double>() }
        val inTiles = Array(FLOOR_ZOOM + 1) { HashMap<Long, Int>() }
        val inZooms = Array(FLOOR_ZOOM + 1) { HashMap<Long, Int>() }
        for ((z, m) in scan) {
            if (z < SHARD_ZOOM) continue
            for ((k, b) in m) for (sz in SHARD_ZOOM..minOf(z, FLOOR_ZOOM)) {
                val a = parent(k, z - sz)
                inBytes[sz][a] = (inBytes[sz][a] ?: 0.0) + b
                inTiles[sz][a] = (inTiles[sz][a] ?: 0) + 1
                inZooms[sz][a] = (inZooms[sz][a] ?: 0) or (1 shl z)
            }
        }
        // What a shard reads: its tiles and the scanned tiles coarser than it that hold it.
        class Reads(val bytes: Double, val tiles: Int, val zooms: Int)
        fun reads(sz: Int, k: Long): Reads {
            var b = inBytes[sz][k] ?: 0.0
            var t = inTiles[sz][k] ?: 0
            var zs = inZooms[sz][k] ?: 0
            for (az in SHARD_ZOOM until sz) scan[az]?.get(parent(k, sz - az))?.let { b += it; t++; zs = zs or (1 shl az) }
            return Reads(b, t, zs)
        }
        // A tile the previous plan split: a previous shard lies strictly inside it.
        val wasSplit = HashSet<Pair<Int, Long>>()
        for (p in previous) {
            if (p.overview || p.z !in SHARD_ZOOM + 1..FLOOR_ZOOM) continue
            for (az in SHARD_ZOOM until p.z) wasSplit += az to parent(pack(p.x, p.y), p.z - az)
        }

        val out = ArrayList<SearchShard>()
        fun place(sz: Int, k: Long) {
            val r = reads(sz, k)
            val key = ShardKey(sz, xOf(k), yOf(k))
            val over = r.bytes > budget
            if (sz == FLOOR_ZOOM) {
                out += SearchShard(key, r.bytes.roundToLong(), r.tiles, zoomList(r.zooms), over, key.midLat)
                return
            }
            val split = if ((sz to k) in wasSplit) r.bytes >= budget / 2.0 else over
            if (!split) {
                out += SearchShard(key, r.bytes.roundToLong(), r.tiles, zoomList(r.zooms), false, key.midLat)
                return
            }
            val x = xOf(k)
            val y = yOf(k)
            for (dy in 0..1) for (dx in 0..1) {
                val c = pack(2 * x + dx, 2 * y + dy)
                if ((inTiles[sz + 1][c] ?: 0) > 0) place(sz + 1, c)
            }
        }
        for (k in inTiles[SHARD_ZOOM].keys) place(SHARD_ZOOM, k)

        val ov = OVERVIEW_ZOOMS.mapNotNull { z -> scan[z]?.let { z to it } }.filter { it.second.isNotEmpty() }
        if (ov.isNotEmpty()) {
            var minLat = 90.0
            var maxLat = -90.0
            for ((z, m) in ov) for (k in m.keys) {
                minLat = minOf(minLat, WebMercator.yToLat(yOf(k) + 1.0, z))
                maxLat = maxOf(maxLat, WebMercator.yToLat(yOf(k).toDouble(), z))
            }
            out += SearchShard(
                ShardKey.OVERVIEW, ov.sumOf { (_, m) -> m.values.sum() }.roundToLong(), ov.sumOf { it.second.size },
                ov.map { it.first }, false, (minLat + maxLat) / 2,
            )
        }
        out.sortWith(compareBy<SearchShard>({ !it.key.overview }, { it.key.z }, { it.key.y }, { it.key.x }))
        return SearchShardPlan(out, budget, scan)
    }

    internal fun pack(x: Int, y: Int): Long = (x.toLong() shl 32) or (y.toLong() and 0xFFFFFFFFL)
    internal fun xOf(k: Long): Int = (k ushr 32).toInt()
    internal fun yOf(k: Long): Int = (k and 0xFFFFFFFFL).toInt()

    /** The tile [d] zooms up from packed tile [k]. */
    internal fun parent(k: Long, d: Int): Long = if (d == 0) k else pack(xOf(k) shr d, yOf(k) shr d)

    private fun zoomList(mask: Int): List<Int> = (0..30).filter { mask and (1 shl it) != 0 }
}
