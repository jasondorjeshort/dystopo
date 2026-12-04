package io.github.jasondorjeshort.dystopo.areas

/**
 * T443 (ADR 0060's cell, C2; ADR 0079 item 2): one cell of the tile grid, `(source, route, z, x >> k, y >> k)`.
 *
 * [source] is the tile source's cache key (the phone's `OnlineFetcher.keyFor`, `10.0.2.2_8765`), [route] the route
 * (`dem`, `osm`), [cx] and [cy] the tile's x and y shifted right by [Cells.shift]: 2 for the DEM (4 by 4 tiles), 3 for
 * every other route (vector, 8 by 8), and 0 below [Cells.MIN_CELL_ZOOM] (a tile there is its own cell). The key is fixed
 * by the tile grid alone, so every area, phone and instance names the same cell. The content version is never part of
 * the key: it is a field of the ledger's record ([CellRecord.version]).
 */
data class CellKey(val source: String, val route: String, val z: Int, val cx: Int, val cy: Int) {
    init {
        require(z in 0..Cells.MAX_ZOOM) { "cell zoom $z" }
        require(cx >= 0 && cy >= 0) { "cell $cx,$cy" }
    }

    /** The shift from tile to cell coordinates at this cell's route and zoom. */
    val shift: Int get() = Cells.shift(route, z)

    /** Tiles on a side of this cell (1, 4 or 8). */
    val side: Int get() = 1 shl shift

    /** The mask of every tile of this cell. */
    val wholeMask: Long get() = Cells.wholeMask(shift)

    override fun toString() = "$source/$route/$z/$cx/$cy"
}

/** T443: one cell and the tiles of it a set holds, as a mask ([Cells.bit]). */
data class CellMask(val key: CellKey, val mask: Long) {
    val tiles: Int get() = mask.countOneBits()
    val whole: Boolean get() = mask == key.wholeMask

    /** Calls [f] with every tile of the mask as (x, y), row by row. */
    fun forEachTile(f: (x: Int, y: Int) -> Unit) = Cells.forEachTile(key, mask, f)
}

/**
 * T443: cells with masks, in the walk's order ([Cells.ORDER]). Built by [Builder] (masks of one key OR together), then
 * read only. Held per group `(source, route, z)` as two sorted arrays, a packed position ([Cells.position]) and a mask per
 * cell: 16 bytes a cell whatever its tiles, so a country's cells (tens of thousands) cost under a few MB. A key absent and
 * a key with a zero mask are the same; no zero mask is kept.
 *
 * This is the type the want's union and differences ([Cells.union], [Cells.minus]) work over; it knows nothing of areas
 * or wants. Not safe for writes from several threads (the builder); safe to read from many once built.
 */
class CellSet private constructor(private val groups: List<Group>) {
    /** One `(source, route, z)` group: [positions] sorted ascending, [masks] beside them, none zero. */
    internal class Group(val source: String, val route: String, val z: Int, val positions: LongArray, val masks: LongArray) {
        fun key(i: Int) = CellKey(source, route, z, Cells.cxOf(positions[i]), Cells.cyOf(positions[i]))
        fun index(position: Long): Int = positions.binarySearchLong(position)
    }

    /** Cells held. */
    val size: Int get() = groups.sumOf { it.positions.size }

    /** Tiles held (the masks' bits). */
    val tileCount: Long get() = groups.sumOf { g -> g.masks.sumOf { it.countOneBits().toLong() } }

    val isEmpty: Boolean get() = groups.isEmpty()

    /** The `(source, route)` pairs held, sorted. */
    val routes: List<Pair<String, String>> get() = groups.map { it.source to it.route }.distinct().sortedWith(compareBy({ it.second }, { it.first }))

    /** The zooms held for [source] and [route], ascending. */
    fun zooms(source: String, route: String): List<Int> = groups.filter { it.source == source && it.route == route }.map { it.z }

    /** The mask held for [key]; 0 when none. */
    fun mask(key: CellKey): Long {
        val g = group(key.source, key.route, key.z) ?: return 0L
        val i = g.index(Cells.position(key.cx, key.cy))
        return if (i >= 0) g.masks[i] else 0L
    }

    /** True when the tile z/x/y of [route] from [source] is in a mask. */
    fun containsTile(source: String, route: String, z: Int, x: Int, y: Int): Boolean {
        val key = Cells.keyOf(source, route, z, x, y)
        return mask(key) and Cells.bit(key, x, y) != 0L
    }

    /** Calls [f] with every cell in the walk's order ([Cells.ORDER]). */
    fun forEach(f: (CellMask) -> Unit) {
        for (g in groups) for (i in g.positions.indices) f(CellMask(g.key(i), g.masks[i]))
    }

    /** The cells in the walk's order, made as they are walked. */
    fun walk(): Sequence<CellMask> = sequence { for (g in groups) for (i in g.positions.indices) yield(CellMask(g.key(i), g.masks[i])) }

    /** The cells of one route and zoom as tiles again (the inverse of [Cells.of] for that zoom). */
    fun tiles(source: String, route: String, z: Int): TileSet {
        val out = TileSet(z)
        val g = group(source, route, z) ?: return out
        for (i in g.positions.indices) Cells.forEachTile(g.key(i), g.masks[i]) { x, y -> out.add(x, y) }
        return out
    }

    internal fun groupList(): List<Group> = groups

    private fun group(source: String, route: String, z: Int): Group? = groups.firstOrNull { it.z == z && it.route == route && it.source == source }

    override fun equals(other: Any?): Boolean {
        if (other !is CellSet || other.groups.size != groups.size) return false
        for (i in groups.indices) {
            val a = groups[i]
            val b = other.groups[i]
            if (a.source != b.source || a.route != b.route || a.z != b.z || !a.positions.contentEquals(b.positions) || !a.masks.contentEquals(b.masks)) return false
        }
        return true
    }

    override fun hashCode(): Int = groups.fold(1) { h, g -> 31 * h + g.positions.contentHashCode() * 7 + g.masks.contentHashCode() }

    override fun toString() = "CellSet(${size} cells, $tileCount tiles)"

    /** Collects masks; a key added twice keeps the OR of its masks. */
    class Builder {
        private val byGroup = HashMap<Triple<String, String, Int>, HashMap<Long, Long>>()

        fun add(key: CellKey, mask: Long): Builder {
            require(mask and key.wholeMask.inv() == 0L) { "mask $mask has bits outside cell $key" }
            if (mask == 0L) return this
            val m = byGroup.getOrPut(Triple(key.source, key.route, key.z)) { HashMap() }
            val p = Cells.position(key.cx, key.cy)
            m[p] = (m[p] ?: 0L) or mask
            return this
        }

        fun add(cell: CellMask): Builder = add(cell.key, cell.mask)

        /** Every tile of [tiles] (one zoom) of [route] from [source], row by row (never tile by tile). */
        fun add(source: String, route: String, tiles: TileSet): Builder {
            val z = tiles.z
            val s = Cells.shift(route, z)
            val side = 1 shl s
            tiles.forEachRow { y, x0, x1 ->
                val cy = y shr s
                val r = y and (side - 1)
                for (cx in (x0 shr s)..(x1 shr s)) {
                    val lo = maxOf(x0, cx shl s) - (cx shl s)
                    val hi = minOf(x1, (cx shl s) + side - 1) - (cx shl s)
                    val run = (1L shl (hi - lo + 1)) - 1 // at most 8 tiles: one row of a cell
                    add(CellKey(source, route, z, cx, cy), run shl (r * side + lo))
                }
            }
            return this
        }

        fun addAll(set: CellSet): Builder {
            set.forEach { add(it) }
            return this
        }

        fun build(): CellSet = CellSet(
            byGroup.entries.filter { it.value.isNotEmpty() }
                .sortedWith(compareBy({ it.key.third }, { it.key.second }, { it.key.first }))
                .map { (k, m) ->
                    val positions = m.keys.toLongArray().also { it.sort() }
                    Group(k.first, k.second, k.third, positions, LongArray(positions.size) { m.getValue(positions[it]) })
                },
        )
    }

    companion object {
        val EMPTY = CellSet(emptyList())
        internal fun of(groups: List<Group>) = CellSet(groups.filter { it.positions.isNotEmpty() })
    }
}

/**
 * T443: the cell rules (ADR 0060, C2) and the set algebra the want builds on (ADR 0079 item 2: "recompute the union,
 * fetch wanted minus held, release held minus wanted"). [union] and [minus] are plain functions over [CellSet]s; which
 * set is wanted and which is held is the caller's.
 *
 * **The walk's order** ([ORDER], the wave's survey of 2026-12-03 found no source with an order, so a design judgement):
 * shallow zooms first across the whole set, then deeper; within a zoom, route by name (`dem` before `osm`), then source,
 * then one stable spatial order, the cell rows top to bottom and each row left to right (the order [TileRow] walks
 * tiles). The spatial position is a single number ([position]: `cy * 2^31 + cx`), so `(z, route, source, position)`
 * names a cell and every cell before it, whatever set it is walked in. The alternative left open is a space-filling
 * order (Morton or Hilbert) inside each zoom, kinder to a server's directory cache; it would change [position] alone.
 */
object Cells {
    /** Below this zoom a tile is its own cell (ADR 0060: "no cell below z10"). */
    const val MIN_CELL_ZOOM = 10

    /** The DEM's shift: 4 by 4 tiles, a 16-bit mask. */
    const val DEM_SHIFT = 2

    /** Every other route's shift (vector): 8 by 8 tiles, a 64-bit mask. */
    const val VECTOR_SHIFT = 3

    /** The deepest zoom a cell may name (cell coordinates stay below 2^31). */
    const val MAX_ZOOM = 30

    /** The shift from tile to cell coordinates for [route] at [z]: 0 below [MIN_CELL_ZOOM], else [DEM_SHIFT] or [VECTOR_SHIFT]. */
    fun shift(route: String, z: Int): Int = when {
        z < MIN_CELL_ZOOM -> 0
        route == AreaManifest.ROUTE_DEM -> DEM_SHIFT
        else -> VECTOR_SHIFT
    }

    /** The mask of every tile of a cell with shift [s]. */
    fun wholeMask(s: Int): Long = when (s) {
        0 -> 1L
        DEM_SHIFT -> 0xFFFFL
        VECTOR_SHIFT -> -1L
        else -> throw IllegalArgumentException("shift $s")
    }

    /** The cell holding tile z/x/y of [route] from [source]. */
    fun keyOf(source: String, route: String, z: Int, x: Int, y: Int): CellKey {
        val s = shift(route, z)
        return CellKey(source, route, z, x shr s, y shr s)
    }

    /** The bit of tile x/y in its cell's mask: row-major inside the cell, bit `(y mod side) * side + (x mod side)`. */
    fun bit(key: CellKey, x: Int, y: Int): Long {
        val s = key.shift
        val side = 1 shl s
        return 1L shl ((y and (side - 1)) * side + (x and (side - 1)))
    }

    /** Calls [f] with every tile of [mask] in [key] as (x, y), row by row. */
    fun forEachTile(key: CellKey, mask: Long, f: (x: Int, y: Int) -> Unit) {
        val s = key.shift
        val side = 1 shl s
        var m = mask
        while (m != 0L) {
            val b = m.countTrailingZeroBits()
            f((key.cx shl s) + (b and (side - 1)), (key.cy shl s) + (b shr s))
            m = m and (m - 1)
        }
    }

    /** The walk's spatial position of cell [cx], [cy] within its zoom (see the object's comment). */
    fun position(cx: Int, cy: Int): Long = (cy.toLong() shl 31) or cx.toLong()
    fun cxOf(position: Long): Int = (position and 0x7FFFFFFFL).toInt()
    fun cyOf(position: Long): Int = (position ushr 31).toInt()

    /** The walk's order over keys: zoom, route, source, then [position]. */
    val ORDER: Comparator<CellKey> = compareBy<CellKey>({ it.z }, { it.route }, { it.source }, { position(it.cx, it.cy) })

    /** The cells of [tiles] (one zoom) of [route] from [source]. */
    fun of(source: String, route: String, tiles: TileSet): CellSet = CellSet.Builder().add(source, route, tiles).build()

    /** The cells of a cover by zoom (an area's `TileCover.byZoom`, a manifest item's `tiles`). */
    fun of(source: String, route: String, cover: Map<Int, TileSet>): CellSet {
        val b = CellSet.Builder()
        for (t in cover.values) b.add(source, route, t)
        return b.build()
    }

    /** The cells of a manifest's tile items from one [source]. */
    fun ofItems(source: String, items: List<TilesItem>): CellSet {
        val b = CellSet.Builder()
        for (i in items) for (t in i.tiles.values) b.add(source, i.route, t)
        return b.build()
    }

    /** The union: every cell of any set, masks ORed (what the store wants over all its wants). */
    fun union(sets: List<CellSet>): CellSet = combine(sets) { a, b -> a or b }

    fun union(vararg sets: CellSet): CellSet = union(sets.toList())

    /**
     * [a] minus [b]: per cell the tiles of [a] not in [b] (`a and not b`), cells left empty dropped. Wanted minus held is
     * `minus(wanted, held)` (what to fetch); held minus wanted is `minus(held, wanted)` (what to release).
     */
    fun minus(a: CellSet, b: CellSet): CellSet {
        val out = ArrayList<CellSet.Group>()
        val bg = b.groupList()
        for (g in a.groupList()) {
            val other = bg.firstOrNull { it.z == g.z && it.route == g.route && it.source == g.source }
            if (other == null) { out += g; continue }
            val pos = LongArray(g.positions.size)
            val masks = LongArray(g.positions.size)
            var n = 0
            var j = 0
            for (i in g.positions.indices) {
                val p = g.positions[i]
                while (j < other.positions.size && other.positions[j] < p) j++
                val m = if (j < other.positions.size && other.positions[j] == p) g.masks[i] and other.masks[j].inv() else g.masks[i]
                if (m != 0L) { pos[n] = p; masks[n] = m; n++ }
            }
            out += CellSet.Group(g.source, g.route, g.z, pos.copyOf(n), masks.copyOf(n))
        }
        return CellSet.of(out)
    }

    /** Merges every group of [sets] by sorted positions, combining the masks of a cell held twice with [op]. */
    private fun combine(sets: List<CellSet>, op: (Long, Long) -> Long): CellSet {
        if (sets.isEmpty()) return CellSet.EMPTY
        if (sets.size == 1) return sets[0]
        var acc = sets[0].groupList()
        for (k in 1 until sets.size) acc = merge(acc, sets[k].groupList(), op)
        return CellSet.of(acc)
    }

    private fun merge(a: List<CellSet.Group>, b: List<CellSet.Group>, op: (Long, Long) -> Long): List<CellSet.Group> {
        val order = compareBy<CellSet.Group>({ it.z }, { it.route }, { it.source })
        val out = ArrayList<CellSet.Group>()
        var i = 0
        var j = 0
        while (i < a.size || j < b.size) {
            val c = when {
                i == a.size -> 1
                j == b.size -> -1
                else -> order.compare(a[i], b[j])
            }
            when {
                c < 0 -> out += a[i++]
                c > 0 -> out += b[j++]
                else -> { out += mergeGroup(a[i], b[j], op); i++; j++ }
            }
        }
        return out
    }

    private fun mergeGroup(a: CellSet.Group, b: CellSet.Group, op: (Long, Long) -> Long): CellSet.Group {
        val pos = LongArray(a.positions.size + b.positions.size)
        val masks = LongArray(pos.size)
        var n = 0
        var i = 0
        var j = 0
        while (i < a.positions.size || j < b.positions.size) {
            val pa = if (i < a.positions.size) a.positions[i] else Long.MAX_VALUE
            val pb = if (j < b.positions.size) b.positions[j] else Long.MAX_VALUE
            val m: Long
            val p: Long
            when {
                pa < pb -> { p = pa; m = a.masks[i++] }
                pb < pa -> { p = pb; m = b.masks[j++] }
                else -> { p = pa; m = op(a.masks[i++], b.masks[j++]) }
            }
            if (m != 0L) { pos[n] = p; masks[n] = m; n++ }
        }
        return CellSet.Group(a.source, a.route, a.z, pos.copyOf(n), masks.copyOf(n))
    }
}

/** Binary search over a sorted [LongArray] (common Kotlin has none): the index of [v], or `-(insertion point) - 1`. */
private fun LongArray.binarySearchLong(v: Long): Int {
    var lo = 0
    var hi = size - 1
    while (lo <= hi) {
        val mid = (lo + hi) ushr 1
        val m = this[mid]
        when {
            m < v -> lo = mid + 1
            m > v -> hi = mid - 1
            else -> return mid
        }
    }
    return -(lo + 1)
}
