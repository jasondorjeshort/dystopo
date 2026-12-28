package io.github.jasondorjeshort.dystopo.areas

import io.github.jasondorjeshort.dystopo.routing.RoadsLayer

/**
 * T563 (ADR 0089 item 3): a layer of the block grid. Its block is a tile at [root] with every tile under it to [deepest]: the
 * map a z11 tile with its z12 to z14 (85 tiles), the elevation a z13 tile with its z14 and z15 (21). Shallower tiles are the
 * trunk. [route] is the tile route; [maxAgeMs] ADR 0060's age, which counts where a source gives no data date.
 *
 * T570: [holds] is the deepest zoom a block's file may hold. For the map that is one past [deepest]: a file's z15, which no
 * area asks for ([Blocks.wanted] stops at [deepest]) and no block needs to be complete.
 */
enum class BlockLayer(val route: String, val root: Int, val deepest: Int, val maxAgeMs: Long, val holds: Int = deepest) {
    MAP(AreaManifest.ROUTE_OSM, 11, 14, 30L * 24 * 3600 * 1000, holds = 15),
    ELEVATION(AreaManifest.ROUTE_DEM, 13, 15, 365L * 24 * 3600 * 1000),
}

/**
 * T563: one unit of the store: a block, named by its root tile ([z] is the layer's root zoom), or one trunk tile ([z]
 * shallower), which every rule treats as a block of one tile. The dataset and the version are never part of it.
 */
data class BlockKey(val layer: BlockLayer, val z: Int, val x: Int, val y: Int) {
    init {
        require(z in 0..layer.root) { "a $layer block or trunk tile lies at z0 to z${layer.root} (got z$z)" }
        require(x in 0 until (1 shl z) && y in 0 until (1 shl z)) { "tile $z/$x/$y" }
    }

    val isTrunk: Boolean get() = z < layer.root

    /** The deepest zoom this unit can be wanted to: its own for a trunk tile. */
    val deepest: Int get() = if (isTrunk) z else layer.deepest

    /** T570: the deepest zoom its file may hold ([BlockLayer.holds]). */
    val holds: Int get() = if (isTrunk) z else layer.holds

    override fun toString() = "${layer.route}/$z/$x/$y"

    companion object {
        /** The unit that holds tile z/x/y of [layer]; null when the tile is deeper than any block holds. */
        fun of(layer: BlockLayer, z: Int, x: Int, y: Int): BlockKey? = when {
            z > layer.holds -> null
            z <= layer.root -> BlockKey(layer, z, x, y)
            else -> (z - layer.root).let { BlockKey(layer, layer.root, x shr it, y shr it) }
        }
    }
}

/**
 * T563: which tiles of one [BlockKey] a copy holds, or knows its source has none of (ADR 0089 item 4): a bit a tile, the root
 * first, then each level row by row. [upper] is the first three levels (21 tiles), [deep] the fourth (64), [fifth] a map's z15
 * where a file has it (T570: 256 bits, four words; empty when it has none). A tile an archive's edge clipped is never set.
 */
data class BlockTiles(val upper: Long = 0L, val deep: Long = 0L, val fifth: List<Long> = emptyList()) {
    val count: Int get() = upper.countOneBits() + deep.countOneBits() + fifth.sumOf { it.countOneBits() }

    fun has(index: Int): Boolean = when {
        index < DEEP -> (upper ushr index) and 1L != 0L
        index < FIFTH -> (deep ushr (index - DEEP)) and 1L != 0L
        else -> fifth.isNotEmpty() && (fifth[(index - FIFTH) shr 6] ushr ((index - FIFTH) and 63)) and 1L != 0L
    }

    fun plus(index: Int): BlockTiles = when {
        index < DEEP -> copy(upper = upper or (1L shl index))
        index < FIFTH -> copy(deep = deep or (1L shl (index - DEEP)))
        else -> copy(fifth = List(4) { w -> (fifth.getOrNull(w) ?: 0L) or if (w == (index - FIFTH) shr 6) 1L shl ((index - FIFTH) and 63) else 0L })
    }

    /** The tiles of either. */
    operator fun plus(o: BlockTiles) = BlockTiles(
        upper or o.upper, deep or o.deep,
        if (fifth.isEmpty()) o.fifth else if (o.fifth.isEmpty()) fifth else fifth.zip(o.fifth) { a, b -> a or b },
    )

    /** T572a: these without the ones of [o]. */
    operator fun minus(o: BlockTiles) = BlockTiles(
        upper and o.upper.inv(), deep and o.deep.inv(),
        (if (fifth.isEmpty() || o.fifth.isEmpty()) fifth else fifth.zip(o.fifth) { a, b -> a and b.inv() }).takeIf { w -> w.any { it != 0L } }.orEmpty(),
    )

    /** The deepest zoom of [key] this is complete to, every level from the root down whole; null when the root is missing. */
    fun depth(key: BlockKey): Int? {
        var d: Int? = null
        for (z in key.z..key.holds) {
            val level = level(z - key.z)
            if (upper and level.upper != level.upper || deep and level.deep != level.deep || level.fifth.isNotEmpty() && level.fifth != fifth) break
            d = z
        }
        return d
    }

    companion object {
        private const val DEEP = 21
        private const val FIFTH = 85

        private fun level(n: Int): BlockTiles = when (n) {
            0 -> BlockTiles(upper = 1L)
            1 -> BlockTiles(upper = 0xFL shl 1)
            2 -> BlockTiles(upper = 0xFFFFL shl 5)
            3 -> BlockTiles(deep = -1L)
            4 -> BlockTiles(fifth = List(4) { -1L })
            else -> throw IllegalArgumentException("level $n")
        }

        /** The bit of tile z/x/y in [key], which must hold it; the order a block's index can use. */
        fun index(key: BlockKey, z: Int, x: Int, y: Int): Int {
            val n = z - key.z
            require(z in key.z..key.holds && x shr n == key.x && y shr n == key.y) { "tile $z/$x/$y is not in $key" }
            val side = 1 shl n
            return ((1 shl 2 * n) - 1) / 3 + (y and (side - 1)) * side + (x and (side - 1))
        }

        /** Every tile of [key] down to [depth]. */
        fun whole(key: BlockKey, depth: Int): BlockTiles {
            require(depth in key.z..key.holds) { "$key has no depth $depth" }
            return (0..depth - key.z).map { level(it) }.reduce { a, b -> BlockTiles(a.upper or b.upper, a.deep or b.deep, b.fifth) }
        }

        /** Calls [f] with every tile of [key] down to [depth], level by level: the order of [index]. */
        fun forEach(key: BlockKey, depth: Int = key.deepest, f: (z: Int, x: Int, y: Int) -> Unit) {
            for (z in key.z..minOf(depth, key.holds)) {
                val n = z - key.z
                for (dy in 0 until (1 shl n)) for (dx in 0 until (1 shl n)) f(z, (key.x shl n) + dx, (key.y shl n) + dy)
            }
        }
    }
}

/** T563: what one saved area asks of the grid: its shape and a depth per layer (null: none of that layer). */
data class AreaAsk(val area: AreaOfInterest, val mapDepth: Int?, val elevationDepth: Int?) {
    companion object {
        /** [area] at the depths its zooms mean ([WantDepths]: no elevation for the peak and the roads forms). */
        fun of(area: AreaOfInterest): AreaAsk = WantDepths.of(ZoomTriple.of(area)).let { AreaAsk(area, it.mapMax, it.elevationMax) }

        /**
         * What [w] asks: its area; the box of one this app cannot read, so nothing under it is ever taken for unwanted; null for
         * one not kept and for a mounted pack's own row. The shape before an edit ([Want.holding]) is not asked: what it held
         * stays until a release names it.
         */
        fun of(w: Want): AreaAsk? = if (!w.flags.keep || w.pack != null) null else (w.pinBox() ?: w.area)?.let { of(it) }
    }
}

/**
 * T563: squares of the grid by layer and zoom, as rows ([TileSet]), so a country costs its rows and not its blocks. At a zoom
 * down to the layer's root the set holds tiles; deeper it holds the **roots** of the blocks whose tiles of that zoom are
 * meant. As a [wanted][Blocks.wanted] set each deeper set lies inside the one above, and [depth] is the deepest that has the
 * block. As a difference ([minus]) it is what a release names: whole blocks, or only the lower levels of some.
 */
class BlockSet internal constructor(private val sets: Map<Pair<BlockLayer, Int>, TileSet>) {
    val isEmpty: Boolean get() = sets.values.all { it.size == 0 }

    /** Whether the tiles of [key] at [zoom] are meant. */
    fun has(key: BlockKey, zoom: Int): Boolean = sets[key.layer to zoom]?.contains(key.x, key.y) ?: false

    /** The deepest zoom of [key] that is meant; null for none. */
    fun depth(key: BlockKey): Int? = (key.deepest downTo key.z).firstOrNull { has(key, it) }

    /** The shallowest zoom of [key] that is meant; null for none. */
    fun shallowest(key: BlockKey): Int? = (key.z..key.deepest).firstOrNull { has(key, it) }

    /** Every unit with its [depth], the trunk first, shallow before deep, then the blocks; made as it is walked. */
    fun walk(): Sequence<Pair<BlockKey, Int>> = sequence {
        val zooms = BlockLayer.entries.flatMap { l -> (0..l.root).map { l to it } }.sortedWith(compareBy({ (l, z) -> z == l.root }, { it.second }))
        for ((layer, z) in zooms) for ((x, y) in sets[layer to z]?.tiles().orEmpty()) {
            val key = BlockKey(layer, z, x, y)
            depth(key)?.let { yield(key to it) }
        }
    }

    fun blocks(layer: BlockLayer): Int = sets[layer to layer.root]?.size ?: 0
    fun trunkTiles(layer: BlockLayer): Int = (0 until layer.root).sumOf { sets[layer to it]?.size ?: 0 }

    /** The tiles of [layer] by zoom. */
    fun tilesByZoom(layer: BlockLayer): Map<Int, Long> = (0..layer.deepest).mapNotNull { z ->
        sets[layer to z]?.takeIf { it.size > 0 }?.let { z to (it.size.toLong() shl 2 * maxOf(0, z - layer.root)) }
    }.toMap()

    fun tiles(layer: BlockLayer): Long = tilesByZoom(layer).values.sum()

    /** T573b: the tiles of [layer] in rows, zoom by zoom. */
    fun forEachRow(layer: BlockLayer, f: (z: Int, y: Int, x0: Int, x1: Int) -> Unit) {
        for (z in 0..layer.deepest) {
            val n = maxOf(0, z - layer.root)
            sets[layer to z]?.forEachRow { y, x0, x1 -> for (i in 0 until (1 shl n)) f(z, (y shl n) + i, x0 shl n, ((x1 + 1) shl n) - 1) }
        }
    }

    /** T573a: the tiles of [layer] at [zooms], each zoom's own: those of the deeper levels are written out. */
    fun tileSets(layer: BlockLayer, zooms: Set<Int>): Map<Int, TileSet> = zooms.sorted().mapNotNull { z ->
        sets[layer to z]?.takeIf { it.size > 0 }?.let { z to Blocks.descendants(it, maxOf(0, z - layer.root)) }
    }.toMap()

    /** The estimated bytes of [layer], by [AreaManifest.estimate] a tile. */
    fun bytes(layer: BlockLayer): Long = tilesByZoom(layer).entries.sumOf { (z, n) -> n * AreaManifest.estimate(layer.route, z) }

    /** What is meant here and not in [other], zoom by zoom. */
    fun minus(other: BlockSet): BlockSet = BlockSet(
        sets.mapValues { (k, a) -> other.sets[k]?.let { minus(a, it) } ?: a }.filterValues { it.size > 0 },
    )

    /** T573a: what both mean. */
    fun intersect(other: BlockSet): BlockSet = minus(minus(other))

    /** What either holds. */
    fun plus(other: BlockSet): BlockSet = BlockSet(
        (sets.keys + other.sets.keys).associateWith { at ->
            val both = listOfNotNull(sets[at], other.sets[at])
            TileSet(both.first().z).also { into -> both.forEach { s -> s.forEachRow { y, x0, x1 -> into.addRow(y, x0, x1) } } }
        },
    )

    /** T573a: the rows, for a file ([parse]): under `<route>/<zoom>` three numbers a row, y, the first x and the last. */
    fun json(): Map<String, List<Int>> = sets.filterValues { it.size > 0 }.entries.sortedWith(compareBy({ it.key.first }, { it.key.second }))
        .associate { (k, set) -> "${k.first.route}/${k.second}" to ArrayList<Int>().also { out -> set.forEachRow { y, x0, x1 -> out += y; out += x0; out += x1 } } }

    override fun equals(other: Any?): Boolean = other is BlockSet && rows() == other.rows()
    override fun hashCode(): Int = rows().hashCode()
    override fun toString() = BlockLayer.entries.joinToString(prefix = "BlockSet(", postfix = ")") { "${it.route}: ${blocks(it)} blocks, ${trunkTiles(it)} trunk tiles" }

    private fun rows() = sets.filterValues { it.size > 0 }.mapValues { it.value.rows() }

    companion object {
        val EMPTY = BlockSet(emptyMap())

        /** Whole units, by key: what "Remove" on Storage releases, exactly the blocks its confirmation counted. */
        fun of(keys: Iterable<BlockKey>): BlockSet {
            val out = HashMap<Pair<BlockLayer, Int>, TileSet>()
            for (k in keys) for (z in k.z..k.deepest) out.getOrPut(k.layer to z) { TileSet(k.z) }.add(k.x, k.y)
            return BlockSet(out)
        }

        /** T573a: the set that [json] wrote; null when any of it is not one: a set read in part would be another set. */
        fun parse(json: Map<*, *>): BlockSet? {
            val out = HashMap<Pair<BlockLayer, Int>, TileSet>()
            for ((name, value) in json) {
                val at = (name as? String)?.split('/')?.takeIf { it.size == 2 } ?: return null
                val layer = BlockLayer.entries.firstOrNull { it.route == at[0] } ?: return null
                val zoom = at[1].toIntOrNull()?.takeIf { it in 0..layer.deepest } ?: return null
                val rows = (value as? List<*>)?.map { n -> (n as? Number)?.toLong()?.takeIf { it in 0L until (1L shl minOf(zoom, layer.root)) }?.toInt() ?: return null } ?: return null
                if (rows.size % 3 != 0) return null
                val set = TileSet(minOf(zoom, layer.root))
                for (i in rows.indices step 3) if (rows[i + 1] > rows[i + 2]) return null else set.addRow(rows[i], rows[i + 1], rows[i + 2])
                out[layer to zoom] = set
            }
            return BlockSet(out)
        }

        private fun minus(a: TileSet, b: TileSet): TileSet {
            val cut = HashMap<Int, ArrayList<IntArray>>()
            b.forEachRow { y, x0, x1 -> cut.getOrPut(y) { ArrayList() } += intArrayOf(x0, x1) }
            val out = TileSet(a.z)
            a.forEachRow { y, x0, x1 ->
                var from = x0
                for ((c0, c1) in cut[y].orEmpty()) {
                    if (c1 < from) continue
                    if (c0 > x1) break
                    out.addRow(y, from, c0 - 1)
                    from = c1 + 1
                }
                out.addRow(y, from, x1)
            }
            return out
        }
    }
}

/**
 * T573a: the tiles that [ask] reaches with its own shape: without the planner's margin, the rest of each block and the elevation that only
 * fills the map's squares. What a row says of an area goes by them: what lacks beyond them is wanted and fetched, and nobody who looks at the
 * area lacks it. Each zoom's cover is made when first asked for, once, whichever thread asks.
 */
class OwnGround(val ask: AreaAsk) {
    constructor(area: AreaOfInterest) : this(AreaAsk.of(area))

    private val deepest = maxOf(ask.mapDepth ?: 0, ask.elevationDepth ?: 0)
    private val fill by lazy { TileCover.of(ask.area, deepest) }
    private val at = List(AreaOfInterest.MAX_ZOOM + 1) { z -> lazy { if (z <= deepest) fill.ancestors(deepest - z) else TileCover.of(ask.area, z) } }

    /** Beyond the deepest zoom of an area a tile is told by the one above it. */
    fun has(z: Int, x: Int, y: Int): Boolean = minOf(z, AreaOfInterest.MAX_ZOOM).let { at[it].value.contains(x shr (z - it), y shr (z - it)) }

    /** T611: all of zoom [z]. */
    fun tiles(z: Int): TileSet = at[z].value

    /** Those of [key] down to [depth]. */
    fun tiles(key: BlockKey, depth: Int): BlockTiles {
        var t = BlockTiles()
        BlockTiles.forEach(key, depth) { z, x, y ->
            if (has(z, x, y)) t = t.plus(BlockTiles.index(key, z, x, y))
        }
        return t
    }
}

/** T563 (ADR 0089 item 3): what the saved areas want, computed and never stored. */
object Blocks {
    /** The trunk's shallowest zoom. An area shallower still (the roads form, z7) wants its own zoom alone. */
    const val TRUNK_TOP = 8

    /** T573a: the lowest zoom a server gives elevation from; elevation held there is wanted whatever the source is now (ADR 0089 item 3). */
    const val ELEVATION_TOP = 6

    /**
     * T573a: the margin around an area is one tile of this zoom, one distance on the ground for every depth and both layers, so less detail
     * is always a part of more. A margin of a tile at each depth reached four times as far at z13 as at z15, and "Less" could be the larger
     * download. One such tile is enough: contours, shade and cliff ticks look no further past the ground they draw.
     */
    private const val MARGIN_ZOOM = 15

    /** The tiles of zoom [z] that [area] is saved with, its margin of one z15 tile among them; the roads form has none ([RoadsLayer.MARGIN]). */
    fun reach(area: AreaOfInterest, z: Int = MARGIN_ZOOM): TileSet =
        if (RoadsLayer.roadsOnly(area)) TileCover.of(area, z, RoadsLayer.MARGIN) else TileCover.of(area, MARGIN_ZOOM, 1).ancestors(MARGIN_ZOOM - z)

    /**
     * What [asks] want together. Per area and layer, from the area's cover with its margin ([reach]):
     * - the map from z11: every z11 square the cover reaches, to that depth;
     * - the elevation from z13: every z13 square the cover reaches, to that depth, and all sixteen z13 tiles of each z11 square
     *   the same area has the map of, so a routing piece never has heights for part of its roads. Elevation that stops
     *   shallower is trunk, and there too the whole of each of those squares (its four z12 tiles at z12);
     * - an area shallower than the root: the cover's tiles at its depth;
     * - every ancestor of these up to [TRUNK_TOP], of the elevation up to [elevationTop]: [ELEVATION_TOP] for what is kept, the
     *   source's own lowest zoom for what is asked of it (T573a). [mapTop] and [elevationTop] 0: also the overview above, which no area
     *   wants but older apps kept.
     *
     * Several areas: the deepest wins per square, whatever their order.
     */
    fun wanted(asks: List<AreaAsk>, elevationTop: Int = TRUNK_TOP, mapTop: Int = TRUNK_TOP): BlockSet {
        val sets = HashMap<Pair<BlockLayer, Int>, TileSet>()
        fun add(layer: BlockLayer, zoom: Int, squares: TileSet) {
            val into = sets.getOrPut(layer to zoom) { TileSet(squares.z) }
            squares.forEachRow { y, x0, x1 -> into.addRow(y, x0, x1) }
        }
        for (ask in asks) {
            val mapDepth = ask.mapDepth?.coerceAtMost(BlockLayer.MAP.deepest)
            val demDepth = ask.elevationDepth?.coerceAtMost(BlockLayer.ELEVATION.deepest)
            // One fill for every depth: a tile touches the area when a tile under it does.
            val own = maxOf(mapDepth ?: demDepth ?: continue, demDepth ?: 0)
            val reach = reach(ask.area, if (RoadsLayer.roadsOnly(ask.area)) own else MARGIN_ZOOM)
            fun cover(z: Int) = reach.ancestors(reach.z - z)

            /** The squares of [layer] at depth [d], added to every level they have and to the trunk; the squares added. */
            fun put(layer: BlockLayer, d: Int, squares: TileSet): TileSet {
                val roots = if (d > layer.root) squares.ancestors(d - layer.root) else squares
                for (z in roots.z..d) add(layer, z, roots)
                for (z in roots.z - 1 downTo if (layer == BlockLayer.ELEVATION) elevationTop else mapTop) add(layer, z, roots.ancestors(roots.z - z))
                return roots
            }

            val mapRoots = mapDepth?.let { put(BlockLayer.MAP, it, cover(it)) }?.takeIf { mapDepth >= BlockLayer.MAP.root }
            if (demDepth == null) continue
            put(BlockLayer.ELEVATION, demDepth, cover(demDepth))
            if (mapRoots != null) {
                val z = minOf(demDepth, BlockLayer.ELEVATION.root)
                put(BlockLayer.ELEVATION, z, if (z >= mapRoots.z) descendants(mapRoots, z - mapRoots.z) else mapRoots.ancestors(mapRoots.z - z))
            }
        }
        return BlockSet(sets)
    }

    /** Every tile [levels] zooms under [squares]. */
    internal fun descendants(squares: TileSet, levels: Int): TileSet {
        val out = TileSet(squares.z + levels)
        squares.forEachRow { y, x0, x1 ->
            for (i in 0 until (1 shl levels)) out.addRow((y shl levels) + i, x0 shl levels, ((x1 + 1) shl levels) - 1)
        }
        return out
    }
}
