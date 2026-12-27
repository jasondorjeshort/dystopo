package io.github.jasondorjeshort.dystopo.app.search

import io.github.jasondorjeshort.dystopo.app.HeldTile
import io.github.jasondorjeshort.dystopo.app.HeldTiles
import io.github.jasondorjeshort.dystopo.app.filled
import io.github.jasondorjeshort.dystopo.app.hash
import io.github.jasondorjeshort.dystopo.areas.BlockKey
import io.github.jasondorjeshort.dystopo.areas.BlockLayer
import io.github.jasondorjeshort.dystopo.areas.BlockTiles
import io.github.jasondorjeshort.dystopo.areas.TileHash
import io.github.jasondorjeshort.dystopo.areas.TileSet
import io.github.jasondorjeshort.dystopo.geo.WebMercator
import io.github.jasondorjeshort.dystopo.packs.HeldBlock
import io.github.jasondorjeshort.dystopo.packs.Holdings
import io.github.jasondorjeshort.dystopo.packs.PackBounds
import io.github.jasondorjeshort.dystopo.packs.PackPrecedence
import io.github.jasondorjeshort.dystopo.packs.PackRoleZooms
import io.github.jasondorjeshort.dystopo.pmtiles.TileIds
import io.github.jasondorjeshort.dystopo.search.SearchBlock
import io.github.jasondorjeshort.dystopo.search.SearchIndex
import io.github.jasondorjeshort.dystopo.search.SearchIndexBuilder
import io.github.jasondorjeshort.dystopo.search.SearchShard
import io.github.jasondorjeshort.dystopo.search.SearchShardPlan
import io.github.jasondorjeshort.dystopo.search.SearchShards
import io.github.jasondorjeshort.dystopo.search.SearchTile
import io.github.jasondorjeshort.dystopo.search.ShardKey
import io.github.jasondorjeshort.dystopo.search.TileSetSource
import java.security.MessageDigest

/**
 * T580 (ADR 0089 items 5 and 11): the map tiles search reads, through the phone's one door ([HeldTiles]) and in the order of the
 * pick: each place's ground from one copy, whoever holds it and whichever server it came from; never a tile kept from browsing (the
 * map viewed earlier has an index of its own, asked last), never the world overview; a map's tile cut at its box where nothing else
 * has the ground. An empty tile is as none.
 *
 * [holdings] are the open maps and the areas, [size] the stored bytes of a tile the door names (null: its copy has none after all).
 * [wholeTo] is the zoom a holding has its ground whole to: less than its deepest while a raise of its detail is not finished.
 * [sizes] remembers the blocks' bytes. Pure over them (`SearchShardsAppTest`). Any thread but the UI's.
 */
class PickedPlaces(
    private val held: HeldTiles, private val pick: (BlockKey) -> HeldBlock, holdings: List<Holdings.Holding>, private val wholeTo: (Holdings.Holding) -> Int = { it.vector!!.maxZoom },
    private val sizes: LookSizes = LookSizes(null), private val size: (HeldTile) -> Long?,
) {
    private val holdings = holdings.filter { it.vector != null && !it.off && (it.kind == Holdings.Kind.MAP || it.kind == Holdings.Kind.AREA) }
    private val ends = this.holdings.associate { it.id to wholeTo(it) }

    /**
     * What there is to index now: [plan] the shards, [stamps] what each one's tiles are told by without reading them, [holders] the
     * shards over each holding ([Holdings.Holding.id]), [names] the holdings' names, [present] the tiles each asked holding has itself, by zoom.
     */
    class Look(
        val plan: SearchShardPlan, val stamps: Map<ShardKey, String>, val holders: Map<String, Set<ShardKey>>, val names: Map<String, String>,
        val present: Map<String, Map<Int, Int>>, val blocks: Int, val ms: Long, private val ground: Map<String, Set<BlockKey>>,
    ) {
        /**
         * Whether the shards read [holder]'s tiles where a place at [lat], [lon] is named that shows from [minZoom] on: a block there
         * or two beside it (a name on a line may stand outside the tile), or a wide tile that names it.
         */
        fun covers(holder: String, lat: Double, lon: Double, minZoom: Int): Boolean {
            val mine = ground[holder] ?: return false
            return (BlockLayer.MAP.root downTo minOf(minZoom, SearchShards.OVERVIEW_ZOOMS.first).coerceAtLeast(0)).any { z ->
                if (z < BlockLayer.MAP.root && minZoom > z) return@any false
                val x = WebMercator.lonToX(lon, z).toInt()
                val y = WebMercator.latToY(lat, z).toInt()
                val m = if (z == BlockLayer.MAP.root) 2 else 1
                (-m..m).any { dy -> (-m..m).any { dx -> x + dx in 0 until (1 shl z) && y + dy in 0 until (1 shl z) && BlockKey(BlockLayer.MAP, z, x + dx, y + dy) in mine } }
            }
        }
    }

    /**
     * Looks at every block and wide tile the holdings lie over: the tiles' lists and sizes, no tile. [previous] are the shards there
     * are now, [budget] the bytes of tiles a shard splits at, [asked] the tiles a holding was meant to have, by zoom (for
     * [Look.present]); [step] is called at each block.
     */
    fun look(previous: Collection<ShardKey>, budget: Long, asked: Map<String, Map<Int, TileSet>> = emptyMap(), step: () -> Unit = {}): Look {
        val t0 = System.nanoTime()
        val blocks = ArrayList<SearchBlock>()
        val stamps = HashMap<BlockKey, String>()
        val over = HashMap<BlockKey, Set<String>>()
        val ground = HashMap<String, MutableSet<BlockKey>>()
        val present = HashMap<String, HashMap<Int, Int>>()
        val wide = LinkedHashMap<BlockKey, Boolean>() // the tiles above the blocks, and whether they say what is there

        for (key in roots()) {
            step()
            val b = At(key)
            if (b.copies.isEmpty()) continue
            for ((holder, zooms) in asked) for ((_, tiles, holders) in b.copies) if (holder in holders) BlockTiles.forEach(key, SearchShards.DEEPEST) { z, x, y ->
                if (zooms[z]?.contains(x, y) == true && tiles.has(BlockTiles.index(key, z, x, y))) present.getOrPut(holder) { HashMap() }.merge(z, 1, Int::plus)
            }
            val scan = SearchShards.scan(key, b.copies.map { it.tiles } + b.lesser)
            val bytes = sizes.of(key.x, key.y, hex(sha((RULES + b.stamp).toByteArray()))) { // of what the rules read of it
                var sum = 0L
                BlockTiles.forEach(key, SearchShards.DEEPEST) { z, x, y -> if (scan.tiles.has(BlockTiles.index(key, z, x, y))) sum += tile(z, x, y)?.let(size) ?: 0L }
                sum
            }
            blocks += SearchBlock(key.x, key.y, scan.tiles, scan.leaves, bytes)
            stamps[key] = b.stamp
            over[key] = b.copies.flatMap { it.holders }.toSet().onEach { ground.getOrPut(it) { HashSet() } += key }
            for (z in scan.above) (key.z - z).let { d -> wide.putIfAbsent(BlockKey(BlockLayer.MAP, z, key.x shr d, key.y shr d), false) }
        }
        for (h in holdings) {
            val z = h.vector!!.maxZoom
            if (z !in SearchShards.OVERVIEW_ZOOMS.first until BlockLayer.MAP.root) continue
            for ((x, y) in tilesOver(h.vector!!.bounds, z, 0)) wide[BlockKey(BlockLayer.MAP, z, x, y)] = true
        }
        // An area has a tile more on each side at every zoom: around it lie wide tiles with nothing deeper under them.
        for (h in holdings) if (h.kind == Holdings.Kind.AREA && h.vector!!.maxZoom >= BlockLayer.MAP.root) {
            val z = SearchIndexBuilder.zoomsFor(h.vector!!.minZoom, minOf(h.vector!!.maxZoom, SearchShards.DEEPEST)).firstOrNull() ?: continue
            if (z !in SearchShards.OVERVIEW_ZOOMS.first until BlockLayer.MAP.root) continue
            for ((x, y) in tilesOver(h.vector!!.bounds, z, 1)) BlockKey(BlockLayer.MAP, z, x, y).let { k ->
                if (k !in wide && pick(k).holders(z, x, y).any { h.id in it.holders }) wide[k] = true
            }
        }
        val trunk = wide.mapNotNull { (key, leaf) ->
            step()
            val t = tile(key.z, key.x, key.y) ?: return@mapNotNull null
            val b = At(key)
            stamps[key] = b.stamp
            val who = b.copies.flatMap { it.holders }.toSet().onEach { ground.getOrPut(it) { HashSet() } += key }
            over[key] = if (leaf) who else emptySet()
            SearchTile(key.z, key.x, key.y, size(t) ?: 0L, leaf)
        }
        for ((holder, zooms) in asked) for ((z, set) in zooms) if (z < BlockLayer.MAP.root) set.forEachRow { y, x0, x1 ->
            for (x in x0..x1) if (pick(BlockKey(BlockLayer.MAP, z, x, y)).holders(z, x, y).any { holder in it.holders }) present.getOrPut(holder) { HashMap() }.merge(z, 1, Int::plus)
        }
        sizes.done()
        val plan = SearchShards.plan(blocks, trunk, previous, budget)
        val holders = HashMap<String, MutableSet<ShardKey>>()
        for (s in plan.shards) for (key in plan.units(s.key)) for (h in over[key].orEmpty()) holders.getOrPut(h) { LinkedHashSet() } += s.key
        return Look(plan, plan.shards.associate { s -> s.key to stamp(plan, s.key) { stamps[it] } }, holders, holdings.associate { it.id to it.name }, present, blocks.size, (System.nanoTime() - t0) / 1_000_000, ground)
    }

    /** What shard [key]'s tiles are told by now: as [Look.stamps] had it while the same copies hold the same tiles there. */
    fun stamp(plan: SearchShardPlan, key: ShardKey): String = stamp(plan, key) { At(it).stamp }

    /** T609: a wide tile that says what is there is marked: it may begin or cease to while the same tiles are held. */
    private fun stamp(plan: SearchShardPlan, key: ShardKey, of: (BlockKey) -> String?): String = hex(MessageDigest.getInstance("SHA-256").apply {
        update(RULES.toByteArray())
        val says = plan.trunk(key).filter { it.leaf }.mapTo(HashSet()) { BlockKey(BlockLayer.MAP, it.z, it.x, it.y) }
        for (k in plan.units(key)) update("|$k${if (k in says) "*" else ""}=${of(k)}".toByteArray())
    })

    /** [shard]'s tiles as the index builder reads them: at [zooms], and named by what was read ([Tiles.fingerprint]). [step] is called at each tile. */
    fun tiles(plan: SearchShardPlan, shard: SearchShard, zooms: List<Int> = shard.zooms, step: () -> Unit = {}): Tiles = Tiles(plan, shard, zooms, step)

    /** The stored bytes of [shard]'s tiles by zoom. */
    fun bytesByZoom(plan: SearchShardPlan, shard: SearchShard): Map<Int, Long> =
        plan.tiles(shard.key).mapValues { (_, ids) -> ids.sumOf { id -> TileIds.toZxy(id).let { t -> tile(t.z, t.x, t.y)?.let(size) } ?: 0L } }

    /**
     * T580: a shard's tiles. [fingerprint] is made of the content ([TileHash]) of each tile as it was read, so it always names what
     * the index was built from, whatever changed meanwhile; it is there when all were ([key] reads them for it alone).
     */
    inner class Tiles internal constructor(plan: SearchShardPlan, shard: SearchShard, override val scanZooms: List<Int>, private val step: () -> Unit) : TileSetSource {
        private val ids = plan.tiles(shard.key).filterKeys { it in scanZooms }
        private val leaves: Set<Long> = HashSet<Long>().also { out ->
            for (b in plan.blocks(shard.key)) b.key.let { k -> BlockTiles.forEach(k, SearchShards.DEEPEST) { z, x, y -> if (b.leaves.has(BlockTiles.index(k, z, x, y))) out += TileIds.fromZxy(z, x, y) } }
            for (t in plan.trunk(shard.key)) if (t.leaf) out += TileIds.fromZxy(t.z, t.x, t.y)
            // T609: with the deepest zooms left out for want of memory, what says what is there is told anew by the tiles still read.
            if (scanZooms != shard.zooms && !shard.key.overview) ids.values.flatMapTo(HashSet()) { it }.let { read ->
                SearchShards.leaves(shard.key.z, shard.key.x, shard.key.y, scanZooms.last(), { z, x, y -> TileIds.fromZxy(z, x, y) in read }) { z, x, y -> out += TileIds.fromZxy(z, x, y) }
            }
        }
        private val hashes = HashMap<Long, ByteArray>()

        override val minZoom: Int get() = scanZooms.min()
        override val maxZoom: Int get() = scanZooms.max()
        override val midLat: Double = shard.midLat
        override fun tileIds(z: Int): List<Long> = ids[z].orEmpty()

        /** The deepest zoom that is read always says what is there, also in a tile wider than the shard. */
        override fun leaf(z: Int, x: Int, y: Int): Boolean = TileIds.fromZxy(z, x, y) in leaves || z == scanZooms.last()

        override fun tile(z: Int, x: Int, y: Int): ByteArray? {
            step()
            val t = held.filled(Holdings.Role.VECTOR, z, x, y, NOT_READ) ?: return null
            val bytes = t.bytes ?: return null
            hashes[TileIds.fromZxy(z, x, y)] = try { t.hash() } catch (e: IllegalArgumentException) { null } ?: sha(bytes) // no map tile: the index passes over it
            return bytes
        }

        // Which tiles say what is there is named too: the same bytes give other places without those of a lesser area among them.
        override val fingerprint: String get() = KEY + hex(MessageDigest.getInstance("SHA-256").apply {
            update("$RULES|${scanZooms.joinToString(",")}".toByteArray())
            for ((id, h) in hashes.entries.sortedBy { it.key }) { update("|$id${if (id in leaves) "*" else ""}=".toByteArray()); update(h) }
        })

        /** The fingerprint an index built now would have: every tile read, none kept. */
        fun key(): String {
            for (list in ids.values) for (id in list) TileIds.toZxy(id).let { tile(it.z, it.x, it.y) }
            return fingerprint
        }
    }

    private data class Copy(val id: String, val tiles: BlockTiles, val holders: Set<String>)

    /**
     * What is held at [key]: each copy's tiles, those a map's box cuts among them, and the [stamp] that names them. [lesser]: the
     * tiles of a copy again, down to where one of its holders ends or is whole to, when the copy goes deeper: two areas of one
     * source share a copy. T609: [SearchShards.scan] tells the same without them, so they are not in the [stamp].
     */
    private inner class At(key: BlockKey) {
        val copies: List<Copy>
        val lesser: List<BlockTiles>
        val stamp: String

        init {
            val b = pick(key)
            val cut = LinkedHashMap<String, Copy>()
            if (holdings.any { h -> h.kind == Holdings.Kind.MAP && h.coverage(Holdings.Role.VECTOR)?.let { cuts(it, key) } == true }) BlockTiles.forEach(key, if (key.isTrunk) key.z else SearchShards.DEEPEST) { z, x, y ->
                for (t in held.at(Holdings.Role.VECTOR, z, x, y)) if (t.clipped && size(t) != null) {
                    cut[t.copy] = Copy(t.copy, (cut[t.copy]?.tiles ?: BlockTiles()).plus(BlockTiles.index(key, z, x, y)), t.holders)
                }
            }
            copies = b.parts.map { p -> cut.remove(p.copy.id).let { c -> Copy(p.copy.id, if (c == null) p.tiles else p.tiles.with(c.tiles), p.holders) } } + cut.values
            val less = if (key.isTrunk) emptyList() else copies.map { c -> c.holders.mapNotNull { ends[it] }.distinct().sorted().filter { it < SearchShards.DEEPEST && SearchShards.upTo(key, c.tiles, it) != SearchShards.upTo(key, c.tiles, SearchShards.DEEPEST) } }
            lesser = copies.zip(less).flatMap { (c, zs) -> zs.map { SearchShards.upTo(key, c.tiles, it) } }
            stamp = hex(sha((b.id + cut.values.joinToString("") { "|cut ${it.id}=${it.tiles}" } + "|" + copies.joinToString { "${it.tiles.count}" }).toByteArray()))
        }
    }

    /** [key]'s square is not all inside the map's box: some of its tiles are cut there. */
    private fun cuts(c: io.github.jasondorjeshort.dystopo.packs.PackCoverage, key: BlockKey): Boolean {
        val t = PackPrecedence.tileBounds(key.z, key.x, key.y)
        val b = c.bounds
        if (t.maxLon <= b.minLon || t.minLon >= b.maxLon || t.maxLat <= b.minLat || t.minLat >= b.maxLat) return false
        return (key.z..minOf(c.maxZoom, SearchShards.DEEPEST)).none { it >= c.minZoom } || key.z < c.minZoom || !PackPrecedence.contains(c, key.z, key.x, key.y, PackRoleZooms.VECTOR)
    }

    private fun BlockTiles.with(o: BlockTiles) = BlockTiles(upper or o.upper, deep or o.deep, fifth.ifEmpty { o.fifth })

    /** The copy tile z/x/y is read from, told without reading; null when none is held. */
    private fun tile(z: Int, x: Int, y: Int): HeldTile? = held.at(Holdings.Role.VECTOR, z, x, y).firstOrNull { it.how !in NOT_READ && (!it.clipped || size(it) != null) }

    /** The blocks the holdings that go that deep lie over, row by row; an area's one further out, for the tiles around its edge. */
    private fun roots(): List<BlockKey> {
        val z = BlockLayer.MAP.root
        val out = TileSet(z)
        for (h in holdings) h.vector!!.takeIf { it.maxZoom >= z }?.let { v -> tilesOver(v.bounds, z, if (h.kind == Holdings.Kind.AREA) 1 else 0) { y, x0, x1 -> out.addRow(y, x0, x1) } }
        val keys = ArrayList<BlockKey>()
        out.forEachRow { y, x0, x1 -> for (x in x0..x1) keys += BlockKey(BlockLayer.MAP, z, x, y) }
        return keys
    }

    private fun tilesOver(b: PackBounds?, z: Int, margin: Int): List<Pair<Int, Int>> = ArrayList<Pair<Int, Int>>().also { out -> tilesOver(b, z, margin) { y, x0, x1 -> for (x in x0..x1) out += x to y } }

    private fun tilesOver(b: PackBounds?, z: Int, margin: Int, row: (y: Int, x0: Int, x1: Int) -> Unit) {
        val n = (1 shl z) - 1
        val box = b ?: PackBounds(-180.0, -MAX_LAT, 180.0, MAX_LAT)
        val x0 = (WebMercator.lonToX(box.minLon, z).toInt() - margin).coerceIn(0, n)
        val x1 = (WebMercator.lonToX(box.maxLon, z).toInt() + margin).coerceIn(0, n)
        for (y in (WebMercator.latToY(box.maxLat.coerceIn(-MAX_LAT, MAX_LAT), z).toInt() - margin).coerceIn(0, n)..(WebMercator.latToY(box.minLat.coerceIn(-MAX_LAT, MAX_LAT), z).toInt() + margin).coerceIn(0, n)) row(y, x0, x1)
    }

    companion object {
        /** Tiles search's shards are never made of. */
        val NOT_READ = setOf(HeldTile.How.BROWSED, HeldTile.How.OVERVIEW)

        /** What a shard's key begins with. */
        const val KEY = "s1-"

        private const val MAX_LAT = 85.05

        /** Everything a shard is made by besides its tiles. The first number: raise it when what is read or how it is indexed changes. */
        private val RULES = "2|${SearchIndex.VERSION}|${TileHash.VERSION}"

        private fun sha(b: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(b)
        private fun sha(d: MessageDigest): ByteArray = d.digest()
        private fun hex(b: ByteArray): String = b.take(16).joinToString("") { "%02x".format(it) }
        private fun hex(d: MessageDigest): String = hex(sha(d))

        /** The blocks and wide tiles [key] reads, in one order. */
        private fun SearchShardPlan.units(key: ShardKey): List<BlockKey> = trunk(key).map { BlockKey(BlockLayer.MAP, it.z, it.x, it.y) } + blocks(key).map { it.key }
    }
}
