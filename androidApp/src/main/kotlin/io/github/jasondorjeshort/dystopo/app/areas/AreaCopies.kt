package io.github.jasondorjeshort.dystopo.app.areas

import io.github.jasondorjeshort.dystopo.app.blocks.BlockStore
import io.github.jasondorjeshort.dystopo.app.online.BothStores
import io.github.jasondorjeshort.dystopo.app.online.settledYes
import io.github.jasondorjeshort.dystopo.app.online.steady
import io.github.jasondorjeshort.dystopo.areas.AreaOfInterest
import io.github.jasondorjeshort.dystopo.areas.BlockCopy
import io.github.jasondorjeshort.dystopo.areas.BlockKey
import io.github.jasondorjeshort.dystopo.areas.BlockLayer
import io.github.jasondorjeshort.dystopo.areas.BlockOrigin
import io.github.jasondorjeshort.dystopo.areas.BlockPick
import io.github.jasondorjeshort.dystopo.areas.BlockTiles
import io.github.jasondorjeshort.dystopo.areas.BlockVersion
import io.github.jasondorjeshort.dystopo.areas.CellBlocks
import io.github.jasondorjeshort.dystopo.areas.CellKey
import io.github.jasondorjeshort.dystopo.areas.CellRecord
import io.github.jasondorjeshort.dystopo.areas.Cells
import io.github.jasondorjeshort.dystopo.areas.OwnGround
import io.github.jasondorjeshort.dystopo.areas.TileSet
import io.github.jasondorjeshort.dystopo.packs.HeldHere
import io.github.jasondorjeshort.dystopo.packs.HeldPart
import io.github.jasondorjeshort.dystopo.packs.Holdings
import io.github.jasondorjeshort.dystopo.packs.PackPrecedence
import io.github.jasondorjeshort.dystopo.packs.VectorProfile
import java.util.concurrent.ConcurrentHashMap

/**
 * T572a (ADR 0089): which of the tiles on the phone are one area's, copy by copy, in either store; what its holding
 * ([Areas.areaHoldings]) answers and what T572b moves into blocks. Pure over what it is given.
 *
 * A tile in a block or a staged file is the area's where the area asks for it: only downloads write those. A loose tile there may
 * have been fetched for the area or only viewed, and nothing on it says which ([looseTilesOf]).
 */
internal class AreaCopies(
    private val r: Areas.Record,
    /** The copies its tiles of a route lie under ([Areas.copiesOf]). */
    private val copies: Map<String, List<String>>,
    private val held: BothStores,
    /** The tiles it asks for ([Areas.pinCover]). */
    cover: () -> Map<Int, TileSet>,
    /** The records of a cell, or null while the ledger cannot say ([io.github.jasondorjeshort.dystopo.app.online.CellLedger.ready]). */
    private val records: (CellKey) -> List<CellRecord>?,
    /** The tiles its download fetched, across its runs, where that is kept. */
    private val log: () -> FetchedLog?,
    /** Whether the area is held whole ([Areas.keptWhole]), or an older app saved a part of it ([Areas.Record.heldInPart]): every loose tile it asks for is its own. */
    private val kept: Boolean,
) {
    private val a: AreaOfInterest = r.area
    private val cover by lazy(cover)
    private val id = "area:${r.id}"

    // T403: an elevation cap below its first zoom (a kept peak names read, `OnlinePeaks.areaFor`) holds no elevation.
    private val dem = Holdings.Stored(a.minZoom, a.demMaxZoom ?: a.maxZoom, a.bounds).takeIf { a.demTop >= a.minZoom }

    fun holding(): Holdings.Holding = Holdings.Holding(
        r.name, Holdings.Kind.AREA, Holdings.Stored(a.minZoom, a.maxZoom, a.bounds), dem, VectorProfile.OPENMAPTILES,
        cells = { role, z, x, y -> holds(role.layer, z, x, y) }, dateMs = r.createdAt, id = id, parts = ::partsOf,
    )

    private fun asks(layer: BlockLayer, z: Int, x: Int, y: Int) = (layer == BlockLayer.MAP || z <= (a.demMaxZoom ?: a.maxZoom)) && cover[z]?.contains(x, y) == true

    private fun ext(layer: BlockLayer) = if (layer == BlockLayer.ELEVATION) "png" else "pbf"

    /** Whether a loose tile at z/x/y counts whoever fetched it: see [looseTilesOf]. */
    private fun whole(layer: BlockLayer, z: Int, x: Int, y: Int): Boolean {
        val top = r.heldArea.let { if (layer == BlockLayer.ELEVATION) it.demMaxZoom ?: it.maxZoom else it.maxZoom }
        return kept && z <= top
    }

    private fun recorded(cell: CellKey, version: String): Boolean? = records(cell)?.any { it.version == version && it.fetchedAtMs > 0 }

    /** The tiles this area asks for in [key]. */
    private fun wanted(key: BlockKey): BlockTiles {
        var t = BlockTiles()
        if (key.layer == BlockLayer.ELEVATION && dem == null) return t
        BlockTiles.forEach(key, minOf(key.holds, a.maxZoom)) { z, x, y -> if (asks(key.layer, z, x, y)) t = t.plus(BlockTiles.index(key, z, x, y)) }
        return t
    }

    /** What of [wanted] lies loose under [copy] and in no block; [inBlocks] is what blocks hold of it. */
    private fun loose(copy: String, key: BlockKey, wanted: BlockTiles, inBlocks: BlockTiles): BlockTiles {
        val ask = ArrayList<Triple<Int, Int, Int>>()
        val left = wanted - inBlocks
        if (left.count > 0) BlockTiles.forEach(key, key.holds) { z, x, y -> if (left.has(BlockTiles.index(key, z, x, y))) ask += Triple(z, x, y) }
        if (ask.isEmpty()) return BlockTiles()
        val has = held.loose.hasEach(copy, ask, ext(key.layer))
        return ask.foldIndexed(BlockTiles()) { i, t, (z, x, y) -> if (has[i]) t.plus(BlockTiles.index(key, z, x, y)) else t }
    }

    /**
     * The loose tiles of [copy] in block [key] that are this area's own and not only viewed inside it:
     * - none for an area whose tiles are all in blocks ([Areas.Record.blocksOnly]);
     * - every one it asks for where the area is held whole, as before T572a: what a finished area answers does not change; where an older app
     *   saved a part of it, which it may have done before there was a ledger; and while the ledger cannot say;
     * - else those in a cell the ledger has as fetched at the copy's version (a view leaves no date), those of a block that is there
     *   whole (a trunk tile is one), and those its download's log names.
     */
    fun looseTilesOf(copy: String, key: BlockKey): BlockTiles {
        val wanted = wanted(key)
        return held.steady {
            val inBlocks = wanted - (wanted - held.inBlocks(copy, key))
            own(copy, key, wanted, inBlocks, loose(copy, key, wanted, inBlocks))
        }
    }

    /**
     * Whether any tile that a download of this area takes ([takes]: [WantedBlocks.takesAtMost]) lies loose under a copy its tiles may be of,
     * whoever fetched it: until then it is not in blocks alone. It asks for a little more elevation than that, and what is loose there was
     * only viewed: T572b, that alone does not count. T576: of an area that this app made ([Areas.Record.madeInBlocks]) neither does one that a saved
     * block of any of these copies has: no download left it loose, so a view did (under another version, or before the source had said its own).
     */
    fun anyLoose(takes: (BlockLayer) -> Map<Int, TileSet>): Boolean {
        val spans = SpanList()
        for (layer in BlockLayer.entries) for (copy in copies[layer.route].orEmpty()) for ((z, tiles) in takes(layer)) {
            if (layer == BlockLayer.ELEVATION && (dem == null || z > dem.maxZoom)) continue
            if (r.madeInBlocks) {
                var own = false
                tiles.forEachRow { y, x0, x1 ->
                    if (own) return@forEachRow
                    spans.clear()
                    held.loose.spans(copy, ext(layer), z, y, x0, x1, spans)
                    spans.forEach { lo, hi -> for (x in lo..hi) own = own || copies.getValue(layer.route).none { held.isSaved(it, z, x, y, ext(layer)) } }
                }
                if (own) return true
                spans.clear()
                continue
            }
            tiles.forEachRow { y, x0, x1 -> held.loose.spans(copy, ext(layer), z, y, x0, x1, spans) }
            if (spans.unionLength() > 0) return true
        }
        return false
    }

    private fun own(copy: String, key: BlockKey, wanted: BlockTiles, inBlocks: BlockTiles, loose: BlockTiles): BlockTiles {
        if (r.blocksOnly) return BlockTiles()
        if (loose.count == 0 || (wanted - inBlocks - loose).count == 0) return loose
        val version = copy.substringAfter('@', "")
        val source = copy.substringBefore('/')
        val fetched = log()
        val cells = HashMap<CellKey, Boolean>()
        var t = BlockTiles()
        BlockTiles.forEach(key, key.holds) { z, x, y ->
            val i = BlockTiles.index(key, z, x, y)
            if (loose.has(i) && (whole(key.layer, z, x, y) || fetched?.has(key.layer.route, z, x, y) == true ||
                    Cells.keyOf(source, key.layer.route, z, x, y).let { c -> cells.getOrPut(c) { recorded(c, version) != false } })) t = t.plus(i)
        }
        return t
    }

    private fun holds(layer: BlockLayer, z: Int, x: Int, y: Int): Boolean {
        if (!asks(layer, z, x, y)) return false
        val key = BlockKey.of(layer, z, x, y) ?: return copies.getValue(layer.route).any { held.has(it, z, x, y, ext(layer)) }
        val i = BlockTiles.index(key, z, x, y)
        return held.settledYes {
            copies.getValue(layer.route).any { c ->
                held.inBlocks(c, key).has(i) || !r.blocksOnly && held.loose.has(c, z, x, y, ext(layer)) && (whole(layer, z, x, y) || looseTilesOf(c, key).has(i))
            }
        }
    }

    /** Its part of each copy in [key], by the tiles that are its. */
    fun partsOf(key: BlockKey): List<HeldPart> {
        val wanted = wanted(key)
        if (wanted.count == 0) return emptyList()
        return held.steady { partsOf(key, wanted) } // a part is all of it: with a tile between two places a pick would go to another copy
    }

    private fun partsOf(key: BlockKey, wanted: BlockTiles): List<HeldPart> {
        val names = copies.getValue(key.layer.route)
        return names.filterNot(BothStores::isAny).mapNotNull { partOf(it, key, wanted) }.let { own -> if (names.any(BothStores::isAny)) own + others(key, wanted, names, own) else own }
    }

    /**
     * T586: the parts of the saved copies of [key] that lie under none of [names], by their own: blocks another phone sent, or another area's of
     * another source or version. An opened file's only for what no other has: where it is in use it is read as a map of its own.
     */
    private fun others(key: BlockKey, wanted: BlockTiles, names: List<String>, own: List<HeldPart>): List<HeldPart> {
        val (files, rest) = held.files(BothStores.any(key.layer.route), key).filter { it.copyName !in names }.partition { it.meta.origin == BlockOrigin.FILE }
        fun parts(of: List<BlockStore.Held>) = of.groupBy { it.copyName }.mapNotNull { (copy, same) ->
            val tiles = wanted - (wanted - held.inBlocks(copy, key))
            if (tiles.count == 0) return@mapNotNull null
            val c = same.maxBy { it.copy.dateMs }.copy
            HeldPart(BlockCopy(copy, c.dataset, tiles.depth(key), rank(copy, key, tiles, BlockTiles(), same.map { it.copy.rank }), c.version, same.maxOf { it.copy.fetchedAtMs }), tiles, setOf(id))
        }
        val there = parts(rest)
        return if (lacking(own + there, wanted).count == 0) there else there + parts(files)
    }

    private fun partOf(copy: String, key: BlockKey, wanted: BlockTiles): HeldPart? {
        val files = held.files(copy, key)
        val inBlocks = if (files.isEmpty()) BlockTiles() else wanted - (wanted - held.inBlocks(copy, key))
        val own = own(copy, key, wanted, inBlocks, loose(copy, key, wanted, inBlocks))
        val tiles = inBlocks + own
        if (tiles.count == 0) return null
        val version = copy.substringAfter('@', "")
        val dates = ArrayList<Long>()
        if (inBlocks.count > 0) dates += files.maxOf { it.fetchedAtMs }
        if (own.count > 0) dates += looseDate(copy, key, own, version)
        return HeldPart(
            BlockCopy(
                copy, copy.substringBefore('@'), tiles.depth(key), rank(copy, key, inBlocks, own, files.map { it.copy.rank }),
                BlockVersion(version.ifEmpty { null }, PackPrecedence.versionMs(version)),
                // Under a name without a version the oldest: what the block is known by stays while its tiles move into a file.
                if (version.isEmpty()) dates.min() else dates.max(),
            ),
            tiles, setOf(id),
        )
    }

    /** When the deepest of its loose tiles were fetched, by their cell's record; else the area's own date. */
    private fun looseDate(copy: String, key: BlockKey, own: BlockTiles, version: String): Long {
        var last: Triple<Int, Int, Int>? = null
        BlockTiles.forEach(key, key.holds) { z, x, y -> if (own.has(BlockTiles.index(key, z, x, y))) last = Triple(z, x, y) }
        val (z, x, y) = last!!
        val cell = records(Cells.keyOf(copy.substringBefore('/'), key.layer.route, z, x, y)).orEmpty().firstOrNull { it.version == version }
        return cell?.fetchedAtMs?.takeIf { it > 0 } ?: r.createdAt
    }

    private fun rank(copy: String, key: BlockKey, inBlocks: BlockTiles, own: BlockTiles, files: List<Int>): Int {
        val old = !r.heldInPart && inBlocks.count == 0 && whole(key.layer, key.z, key.x, key.y)
        if (key.layer == BlockLayer.ELEVATION) return when {
            old -> dem!!.maxZoom // a finished area's loose tiles rank as before T572a: by the zoom it asked for
            key.isTrunk -> maxOf(files.maxOrNull() ?: 0, if (own.count > 0) dem!!.maxZoom else 0)
            else -> CellBlocks.elevationRank(key, (inBlocks + own).depth(key), dem!!.maxZoom)
        }
        if (own.count == 0 && files.size == 1) return files[0] // its name says it: nothing is opened for a pick
        return BlockPick.schemaRank(key) { z, x, y ->
            val i = BlockTiles.index(key, z, x, y)
            when {
                inBlocks.has(i) -> if (held.size(copy, z, x, y, ext(key.layer)) == null) null else held.schema(copy, z, x, y, ext(key.layer))
                old || own.has(i) -> held.loose.schema(copy, z, x, y, ext(key.layer))
                else -> null
            }
        }
    }

    companion object {
        /** T572b: which of [tiles] none of the [parts] of a block holds; for the chip ([byTiles]) and for the mark the mover gives. */
        fun lacking(parts: List<HeldPart>, tiles: BlockTiles): BlockTiles = parts.fold(tiles) { left, p -> left - p.tiles }

        /**
         * What of [h] counts as held for the chip and the Download button ([io.github.jasondorjeshort.dystopo.packs.HeldHere]), told by
         * its tiles: a square the area touches whose map tile and every deeper one down to the area's detail are there, the elevation's
         * likewise ([demTop] its deepest, null without any). Of the square only what lies on the area's own [ground] is asked for: at its
         * edge a square of a wide view is mostly ground it never had.
         *
         * A square above the blocks (z10 and coarser) is asked only of an area that is there whole ([wide]), by what lies under it: of an
         * unfinished one it says nothing, and there it would look through all of it for each question. The answers are kept: it is good
         * for as long as nothing changes on the phone ([TiledAreas]).
         */
        fun byTiles(h: Holdings.Holding, ground: OwnGround, demTop: Int?, wide: Boolean): (Int, Int, Int) -> Boolean {
            val a = ground.ask.area
            val lacking = ConcurrentHashMap<BlockKey, BlockTiles>()
            fun lacks(key: BlockKey, top: Int) = lacking.getOrPut(key) {
                var t = BlockTiles()
                BlockTiles.forEach(key, minOf(top, key.holds)) { z, x, y -> if (z >= a.minZoom) t = t.plus(BlockTiles.index(key, z, x, y)) }
                if (t.count == 0) t else lacking(h.partsOf(key), t)
            }
            fun down(layer: BlockLayer, z: Int, x: Int, y: Int, top: Int): Boolean {
                if (z > top) return down(layer, top, x shr (z - top), y shr (z - top), top)
                if (z >= BlockLayer.MAP.root || z == top) {
                    val key = BlockKey.of(layer, z, x, y) ?: return false
                    val left = lacks(key, top)
                    if (left.has(BlockTiles.index(key, z, x, y))) return false
                    if (z == top || !key.isTrunk && left.count == 0) return true
                }
                return (0..3).all { i -> (x * 2 + (i and 1)).let { cx -> (y * 2 + (i shr 1)).let { cy -> !ground.has(z + 1, cx, cy) || down(layer, z + 1, cx, cy, top) } } }
            }
            val mapTop = minOf(a.maxZoom, BlockLayer.MAP.deepest) // an area at full detail asks to z15, where no source has a map tile
            val said = ConcurrentHashMap<Triple<Int, Int, Int>, Boolean>()
            return { z, x, y ->
                (wide || z >= BlockLayer.MAP.root) && ground.has(z, x, y) &&
                    said.getOrPut(Triple(z, x, y)) { down(BlockLayer.MAP, z, x, y, mapTop) && (demTop == null || down(BlockLayer.ELEVATION, z, x, y, demTop)) }
            }
        }
    }
}

/**
 * T572b: the areas that count for the chip by their tiles ([AreaCopies.byTiles]). It asks once a second, over a wide view for all an area
 * has, so what was looked up of an area in blocks alone is kept until a block comes, goes or is found damaged ([BothStores.changes]).
 */
internal class TiledAreas {
    private class Kept(val of: Holdings.Holding, val changes: Long, val ground: OwnGround, val holding: HeldHere.Holding)

    private val kept = ConcurrentHashMap<String, Kept>()

    /** [h] on the ground of [a]; [whole]: it is held whole and none of its tiles is loose. [changes]: the store's now. */
    fun holding(h: Holdings.Holding, a: AreaOfInterest, whole: Boolean, changes: Long): HeldHere.Holding {
        val was = kept[h.id]?.takeIf { it.ground.ask.area == a }
        if (whole && was != null && was.of === h && was.changes == changes) return was.holding
        val ground = was?.ground ?: OwnGround(a)
        val demTop = a.demMaxZoom ?: a.maxZoom
        return HeldHere.Holding(h.name, HeldHere.Kind.AREA, a.bounds, a.maxZoom, demTop, routing = false, cells = AreaCopies.byTiles(h, ground, demTop.takeIf { h.dem != null }, whole))
            .also { kept[h.id] = Kept(h, changes, ground, it) }
    }

    /** The others are forgotten. */
    fun keep(ids: Set<String>) { kept.keys.retainAll(ids) }
}
