package io.github.jasondorjeshort.dystopo.areas

/** T572a: the tiles a download wants of one block or trunk tile. */
data class BlockWant(val key: BlockKey, val tiles: BlockTiles)

/**
 * T572a (ADR 0089 item 6): between the two grids while both are kept. A download plans and remembers by cell ([Cells], the
 * ledger) and writes by block ([BlockKey]); T573a, which plans by block, takes this away again.
 */
object CellBlocks {
    /**
     * [cells] as blocks, each once, with the tiles meant of it; a cell of a route that lies in no block is left out. The order of a
     * walk that writes whole blocks: the trunk first, shallow before deep, so the whole area is drawn coarsely at once; then the
     * squares of the map's grid, row by row, the map's block and then the elevation's under it, so what is there can be used.
     */
    fun of(cells: CellSet): List<BlockWant> {
        val out = HashMap<BlockKey, BlockTiles>()
        cells.forEach { c ->
            val layer = layerOf(c.key) ?: return@forEach
            c.forEachTile { x, y ->
                val key = BlockKey.of(layer, c.key.z, x, y) ?: return@forEachTile
                out[key] = (out[key] ?: BlockTiles()).plus(BlockTiles.index(key, c.key.z, x, y))
            }
        }
        return out.entries.map { BlockWant(it.key, it.value) }.sortedWith(ORDER)
    }

    /** The cells of [source] that [tiles] of [key] lie in, each with its share of them. */
    fun cellsOf(key: BlockKey, source: String, tiles: BlockTiles): List<CellMask> {
        val out = LinkedHashMap<CellKey, Long>()
        BlockTiles.forEach(key, key.holds) { z, x, y ->
            if (tiles.has(BlockTiles.index(key, z, x, y))) Cells.keyOf(source, key.layer.route, z, x, y).let { c -> out[c] = (out[c] ?: 0L) or Cells.bit(c, x, y) }
        }
        return out.map { (k, m) -> CellMask(k, m) }
    }

    /** The blocks and trunk tiles that hold tiles of [cell]. */
    fun blocksOf(cell: CellKey): List<BlockKey> {
        val layer = layerOf(cell) ?: return emptyList()
        // Tiles a side of one block at this zoom: a deep block has several in the cell, a trunk tile is one.
        val step = if (cell.z in layer.root..layer.holds) minOf(cell.side, 1 shl (cell.z - layer.root)) else 1
        val out = ArrayList<BlockKey>()
        for (dy in 0 until cell.side step step) for (dx in 0 until cell.side step step) {
            val x = (cell.cx shl cell.shift) + dx
            val y = (cell.cy shl cell.shift) + dy
            // A cell may reach past the edge of the world at a shallow zoom.
            if (x < 1 shl cell.z && y < 1 shl cell.z) BlockKey.of(layer, cell.z, x, y)?.let { out += it }
        }
        return out
    }

    /**
     * The rank ([BlockCopy.rank]) of an elevation block or trunk tile from a source that stores elevation to [sourceDeepest]: the
     * deepest zoom the block is complete to ([depth]), so one that was asked deeper and has less does not count for more. A trunk
     * tile cannot tell how good its source is, so there it is the source's own depth, whatever was asked when it was fetched.
     */
    fun elevationRank(key: BlockKey, depth: Int?, sourceDeepest: Int): Int = if (key.isTrunk) sourceDeepest else depth ?: key.z

    private fun layerOf(cell: CellKey): BlockLayer? = BlockLayer.entries.firstOrNull { it.route == cell.route }

    /** The map's square over [key]; its own place for a trunk tile. */
    private fun square(key: BlockKey): Pair<Int, Int> = maxOf(0, key.z - BlockLayer.MAP.root).let { key.x shr it to (key.y shr it) }

    private val ORDER: Comparator<BlockWant> = compareBy(
        { !it.key.isTrunk }, { if (it.key.isTrunk) it.key.z else 0 }, { if (it.key.isTrunk) it.key.layer.ordinal else 0 },
        { square(it.key).second }, { square(it.key).first }, { it.key.layer.ordinal }, { it.key.y }, { it.key.x },
    )
}
