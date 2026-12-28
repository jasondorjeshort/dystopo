package io.github.jasondorjeshort.dystopo.search

import io.github.jasondorjeshort.dystopo.areas.BlockKey
import io.github.jasondorjeshort.dystopo.areas.BlockLayer
import io.github.jasondorjeshort.dystopo.areas.BlockTiles
import io.github.jasondorjeshort.dystopo.geo.WebMercator
import io.github.jasondorjeshort.dystopo.pmtiles.TileIds

/**
 * T460: one search shard's key: a z8 tile, a z9 or z10 tile it split into ([SearchShards]), or the [OVERVIEW] shard of the
 * z6 and z7 tiles. A shard is keyed by its tile whatever depth the blocks in it hold (proposal 0081; ADR 0079 item 6 as
 * amended 2026-12-05).
 */
data class ShardKey(val z: Int, val x: Int, val y: Int) {
    val overview: Boolean get() = this == OVERVIEW

    /** The shard's index file: `<z>-<x>-<y>-search.idx`, or `overview-search.idx`. */
    val fileName: String get() = if (overview) OVERVIEW_NAME + SearchIndex.SUFFIX else "$z-$x-$y${SearchIndex.SUFFIX}"

    /** The latitude in the middle of the shard's tile (the overview's is its tiles', [SearchShard.midLat]). */
    val midLat: Double get() = WebMercator.yToLat(y + 0.5, z)

    /** This shard and [o] have ground in common (the overview only with itself). */
    fun meets(o: ShardKey): Boolean = this == o || !overview && !o.overview && (contains(o.z, o.x, o.y) || o.contains(z, x, y))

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
 * read at fewer zooms where the memory does not take it whole (it finds the larger places there).
 */
class SearchShard(val key: ShardKey, val bytes: Long, val tiles: Int, val zooms: List<Int>, val fewerZooms: Boolean, val midLat: Double) {
    fun json(): Map<String, Any?> = linkedMapOf(
        "key" to key.toString(), "file" to key.fileName, "bytes" to bytes, "tiles" to tiles, "zooms" to zooms, "fewerZooms" to fewerZooms,
    )

    override fun toString() = "SearchShard($key, $bytes bytes, $tiles tiles, zooms $zooms${if (fewerZooms) ", fewer zooms" else ""})"
}

/**
 * T580: what search reads of one map block (a z11 tile with its z12 to z14, `BlockLayer.MAP`): [scan] the tiles, a bit each, so
 * that a country costs its blocks and not its tiles, [leaves] those that say what is there ([SearchShards.scan]), and [bytes] the
 * stored bytes of [scan].
 */
class SearchBlock(val x: Int, val y: Int, val scan: BlockTiles, val leaves: BlockTiles, val bytes: Long) {
    val key: BlockKey get() = BlockKey(BlockLayer.MAP, BlockLayer.MAP.root, x, y)

    /** Calls [f] with every tile read, level by level. */
    fun forEach(f: (z: Int, x: Int, y: Int) -> Unit) = key.let { k ->
        BlockTiles.forEach(k, SearchShards.DEEPEST) { z, tx, ty -> if (scan.has(BlockTiles.index(k, z, tx, ty))) f(z, tx, ty) }
    }
}

/** T580: a tile above the blocks (z6 to z10) that search reads, with its stored [bytes]; [leaf]: the deepest of its holder's, no prominence tile. */
data class SearchTile(val z: Int, val x: Int, val y: Int, val bytes: Long, val leaf: Boolean = false)

/** T460: the shards of a [SearchShards.plan] in key order (the overview first, then z, rows, columns), and what each one reads. */
class SearchShardPlan internal constructor(
    val shards: List<SearchShard>,
    val budget: Long,
    blocks: Collection<SearchBlock>,
    private val trunk: Map<Int, Map<Long, SearchTile>>,
) {
    private val byKey: Map<ShardKey, SearchShard> = shards.associateBy { it.key }
    private val blocksByZ8: Map<Long, List<SearchBlock>> = blocks.groupBy { SearchShards.parent(SearchShards.pack(it.x, it.y), BlockLayer.MAP.root - SearchShards.SHARD_ZOOM) }

    val overview: SearchShard? get() = byKey[ShardKey.OVERVIEW]

    operator fun get(key: ShardKey): SearchShard? = byKey[key]

    val keys: Set<ShardKey> get() = byKey.keys

    /** The blocks shard [key] reads, by rows. */
    fun blocks(key: ShardKey): List<SearchBlock> = if (key !in byKey || key.overview) emptyList() else {
        blocksByZ8[SearchShards.parent(SearchShards.pack(key.x, key.y), key.z - SearchShards.SHARD_ZOOM)].orEmpty()
            .filter { key.contains(BlockLayer.MAP.root, it.x, it.y) }.sortedWith(compareBy({ it.y }, { it.x }))
    }

    /**
     * The tiles above the blocks that shard [key] reads: those inside it, and one coarser than the shard that holds it (every shard
     * under such a tile reads it).
     */
    fun trunk(key: ShardKey): List<SearchTile> = when {
        key !in byKey -> emptyList()
        key.overview -> SearchShards.OVERVIEW_ZOOMS.flatMap { trunk[it]?.values.orEmpty() }
        else -> (SearchShards.SHARD_ZOOM until BlockLayer.MAP.root).flatMap { z ->
            if (z < key.z) listOfNotNull(trunk[z]?.get(SearchShards.parent(SearchShards.pack(key.x, key.y), key.z - z)))
            else trunk[z]?.values.orEmpty().filter { key.contains(z, it.x, it.y) }
        }
    }.sortedWith(compareBy({ it.z }, { it.y }, { it.x }))

    /** The tiles shard [key]'s build reads, per zoom, as tile ids ([TileIds], ascending; what `TileListSource` takes). */
    fun tiles(key: ShardKey): Map<Int, List<Long>> {
        val out = HashMap<Int, MutableList<Long>>()
        for (t in trunk(key)) out.getOrPut(t.z) { ArrayList() } += TileIds.fromZxy(t.z, t.x, t.y)
        for (b in blocks(key)) b.forEach { z, x, y -> out.getOrPut(z) { ArrayList() } += TileIds.fromZxy(z, x, y) }
        return out.entries.sortedBy { it.key }.associate { (z, ids) -> z to ids.sorted() }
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
}

/**
 * T460 (ADR 0079 item 6 as amended 2026-12-05; proposal `0081-the-partition-is-the-cell.md`, its search part as adopted), T580
 * (ADR 0089 items 5 and 11): the search shard planner, pure. The phone's side is `app/search/PickedPlaces.kt` and `ShardRun.kt`.
 *
 * **What a shard reads.** The map blocks the phone holds, whoever holds them, each tile once ([scan]): in a block the *leaves*, the
 * tiles with ground no deeper held tile covers (T609: all of one depth inside an area, of several around its edge); and the held
 * tiles two and four zooms above a leaf, which say how prominent a place is ([SearchIndexBuilder.zoomsFor] of each depth: z10,
 * z12, z14; z9, z11, z13).
 * A held tile that is neither is not read. Of a map or an area that ends above the blocks its deepest zoom is read: z8 to z10 in
 * the shards, z6 and z7 in the one overview shard ([ShardKey.OVERVIEW]). Around an area lie wide tiles with nothing deeper under them
 * (a download takes a tile more on each side at every zoom): those four zooms above its deepest are read too.
 *
 * **The split rule, with hysteresis.** A shard is a z8 tile ([SHARD_ZOOM]) holding a tile that is read. Its bytes are its tiles'
 * stored bytes. A shard over the [plan]'s budget splits into its four z9 children, those into z10 ([FLOOR_ZOOM]), each child kept
 * only where it reads a tile. A shard the previous plan had split (the `previous` keys, read back from the shard files' names,
 * [ShardKey.parse]) merges its children back only when its bytes fall under half the budget, so one changed tile does not flap a
 * shard. A z10 shard still over the budget is marked [SearchShard.fewerZooms].
 */
object SearchShards {
    /** The zoom of a shard before any split. */
    const val SHARD_ZOOM = 8

    /** The deepest a shard splits to; above the blocks' root, so a block lies in one shard. */
    const val FLOOR_ZOOM = 10

    /** The zooms the overview shard holds. */
    val OVERVIEW_ZOOMS: IntRange = 6..7

    /** The deepest zoom read: z14 holds every named feature (a block's file may hold z15 too). */
    const val DEEPEST = 14

    /** The split budget's starting figure: 64 MB of tiles (proposal 0081). */
    const val DEFAULT_BUDGET: Long = 64L * 1024 * 1024

    /** What [scan] found of a block: the [tiles] read in it, the [leaves] among them, and the zooms above it whose tile over the block is wanted ([above]). */
    class Scan(val tiles: BlockTiles, val leaves: BlockTiles, val above: Set<Int>)

    /**
     * Which tiles of [block] (at the blocks' root) search reads, of those the [copies] on the phone have, a [BlockTiles] each (a
     * map's tiles cut at its box count here: where no other copy has the ground they are all there is).
     *
     * T609: what is there is told spot by spot, by the deepest tile held over it, whichever copy has it ([leaves]). So an area's
     * wide tile at its edge is read beside another area's deeper one, in one copy or in two, and is not read where deeper tiles
     * hold all its ground. A tile its source has nothing under looks the same, and is read too.
     */
    fun scan(block: BlockKey, copies: List<BlockTiles>): Scan {
        require(!block.isTrunk) { "$block is no block" }
        val held = BlockTiles(copies.fold(0L) { a, c -> a or c.upper }, copies.fold(0L) { a, c -> a or c.deep })
        var says = BlockTiles()
        leaves(block.z, block.x, block.y, DEEPEST, { z, x, y -> held.has(BlockTiles.index(block, z, x, y)) }) { z, x, y -> says = says.plus(BlockTiles.index(block, z, x, y)) }
        var tiles = says
        val above = LinkedHashSet<Int>()
        BlockTiles.forEach(block, DEEPEST) { z, x, y ->
            if (!says.has(BlockTiles.index(block, z, x, y))) return@forEach
            for (d in PROMINENCE) {
                if (z - d < block.z) { if (z - d >= SHARD_ZOOM) above += z - d; continue }
                BlockTiles.index(block, z - d, x shr d, y shr d).let { if (held.has(it)) tiles = tiles.plus(it) }
            }
        }
        return Scan(tiles, says, above)
    }

    /**
     * T609: calls [leaf] with each tile that says what is there, of tile z/x/y and those under it to zoom [deepest]: one that is
     * [held] and has ground no deeper held tile covers. Returns whether all the ground of z/x/y is held, at whatever depth.
     */
    fun leaves(z: Int, x: Int, y: Int, deepest: Int, held: (z: Int, x: Int, y: Int) -> Boolean, leaf: (z: Int, x: Int, y: Int) -> Unit): Boolean {
        var covered = z < deepest
        if (z < deepest) for (i in 0..3) if (!leaves(z + 1, 2 * x + i % 2, 2 * y + i / 2, deepest, held, leaf)) covered = false
        if (!held(z, x, y)) return covered
        if (!covered) leaf(z, x, y)
        return true
    }

    /** [tiles] of [block] down to zoom [z] alone. */
    fun upTo(block: BlockKey, tiles: BlockTiles, z: Int): BlockTiles =
        if (z < block.z) BlockTiles() else BlockTiles.whole(block, minOf(z, block.holds)).let { w -> BlockTiles(tiles.upper and w.upper, tiles.deep and w.deep, if (w.fifth.isEmpty()) emptyList() else tiles.fifth) }

    /**
     * The shards over [blocks] (each once) and [trunk], the tiles above them that are read. [previous] are the shard keys there are
     * now (for the hysteresis), [budget] the split budget in stored bytes.
     */
    fun plan(blocks: Collection<SearchBlock>, trunk: Collection<SearchTile>, previous: Collection<ShardKey> = emptyList(), budget: Long = DEFAULT_BUDGET): SearchShardPlan {
        require(budget > 0) { "budget $budget" }
        class Sum(var bytes: Long = 0, var tiles: Int = 0, var zooms: Int = 0) {
            fun add(b: Long, n: Int, z: Int) { bytes += b; tiles += n; zooms = zooms or z }
        }
        val over = HashMap<Int, HashMap<Long, SearchTile>>()
        for (t in trunk) if (t.z in OVERVIEW_ZOOMS.first until BlockLayer.MAP.root) over.getOrPut(t.z) { HashMap() }[pack(t.x, t.y)] = t

        // What lies inside each z8, z9 and z10 tile.
        val inside = Array(FLOOR_ZOOM + 1) { HashMap<Long, Sum>() }
        fun add(z: Int, k: Long, bytes: Long, tiles: Int, zooms: Int) {
            for (sz in SHARD_ZOOM..minOf(z, FLOOR_ZOOM)) inside[sz].getOrPut(parent(k, z - sz)) { Sum() }.add(bytes, tiles, zooms)
        }
        val read = blocks.filter { it.scan.count > 0 }
        for (b in read) add(BlockLayer.MAP.root, pack(b.x, b.y), b.bytes, b.scan.count, zoomsOf(b.scan))
        for ((z, m) in over) if (z >= SHARD_ZOOM) for ((k, t) in m) add(z, k, t.bytes, 1, 1 shl z)

        // A tile the previous plan split: a previous shard lies strictly inside it.
        val wasSplit = HashSet<Pair<Int, Long>>()
        for (p in previous) {
            if (p.overview || p.z !in SHARD_ZOOM + 1..FLOOR_ZOOM) continue
            for (az in SHARD_ZOOM until p.z) wasSplit += az to parent(pack(p.x, p.y), p.z - az)
        }

        val out = ArrayList<SearchShard>()
        fun place(sz: Int, k: Long) {
            val r = Sum().apply { inside[sz].getValue(k).let { add(it.bytes, it.tiles, it.zooms) } }
            for (az in SHARD_ZOOM until sz) over[az]?.get(parent(k, sz - az))?.let { r.add(it.bytes, 1, 1 shl az) }
            val key = ShardKey(sz, xOf(k), yOf(k))
            val split = sz < FLOOR_ZOOM && if ((sz to k) in wasSplit) r.bytes >= budget / 2.0 else r.bytes > budget
            if (!split) {
                out += SearchShard(key, r.bytes, r.tiles, zoomList(r.zooms), r.bytes > budget && sz == FLOOR_ZOOM, key.midLat)
                return
            }
            for (dy in 0..1) for (dx in 0..1) pack(2 * key.x + dx, 2 * key.y + dy).let { if (it in inside[sz + 1]) place(sz + 1, it) }
        }
        for (k in inside[SHARD_ZOOM].keys) place(SHARD_ZOOM, k)

        val wide = OVERVIEW_ZOOMS.flatMap { over[it]?.values.orEmpty() }
        if (wide.isNotEmpty()) {
            val south = wide.minOf { WebMercator.yToLat(it.y + 1.0, it.z) }
            val north = wide.maxOf { WebMercator.yToLat(it.y.toDouble(), it.z) }
            out += SearchShard(ShardKey.OVERVIEW, wide.sumOf { it.bytes }, wide.size, wide.map { it.z }.distinct().sorted(), false, (south + north) / 2)
        }
        out.sortWith(compareBy<SearchShard>({ !it.key.overview }, { it.key.z }, { it.key.y }, { it.key.x }))
        return SearchShardPlan(out, budget, read, over)
    }

    /** How far above a leaf a held tile is read, for how prominent a place is. */
    private val PROMINENCE = intArrayOf(2, 4)

    private fun zoomsOf(t: BlockTiles): Int {
        val block = BlockKey(BlockLayer.MAP, BlockLayer.MAP.root, 0, 0)
        var m = 0
        BlockTiles.forEach(block, DEEPEST) { z, x, y -> if (t.has(BlockTiles.index(block, z, x, y))) m = m or (1 shl z) }
        return m
    }

    internal fun pack(x: Int, y: Int): Long = (x.toLong() shl 32) or (y.toLong() and 0xFFFFFFFFL)
    internal fun xOf(k: Long): Int = (k ushr 32).toInt()
    internal fun yOf(k: Long): Int = (k and 0xFFFFFFFFL).toInt()

    /** The tile [d] zooms up from packed tile [k]. */
    internal fun parent(k: Long, d: Int): Long = if (d == 0) k else pack(xOf(k) shr d, yOf(k) shr d)

    private fun zoomList(mask: Int): List<Int> = (0..30).filter { mask and (1 shl it) != 0 }
}
