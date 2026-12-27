package io.github.jasondorjeshort.dystopo.packs

import io.github.jasondorjeshort.dystopo.areas.BlockCopy
import io.github.jasondorjeshort.dystopo.areas.BlockKey
import io.github.jasondorjeshort.dystopo.areas.BlockLayer
import io.github.jasondorjeshort.dystopo.areas.BlockOrigin
import io.github.jasondorjeshort.dystopo.areas.BlockPick
import io.github.jasondorjeshort.dystopo.areas.BlockTiles
import io.github.jasondorjeshort.dystopo.areas.PickStep

/** T565b: the part of one copy that lies in one block: the [tiles] it holds whole, and who on the phone holds them ([Holdings.Holding.id]). */
class HeldPart(val copy: BlockCopy, val tiles: BlockTiles, val holders: Set<String>)

/**
 * T565b (ADR 0089 item 5): what the phone holds of one block and layer, the copy every reader uses first. [parts] are in the
 * order of the pick ([BlockPick]); [step] is the step that put the first over the second, null when nothing is held.
 *
 * The first part is the pick. A tile it lacks at a zoom comes from the next part that holds it ([holders]); then a tile kept
 * from browsing, then online, then the pick's ancestor, then the world overview, which the caller asks in that order.
 */
class HeldBlock(val key: BlockKey, val parts: List<HeldPart>, val step: PickStep?) {
    val pick: HeldPart? get() = parts.firstOrNull()

    /** The parts that hold tile z/x/y of this block whole, the pick first. */
    fun holders(z: Int, x: Int, y: Int): List<HeldPart> =
        if (parts.isEmpty()) parts else BlockTiles.index(key, z, x, y).let { i -> parts.filter { it.tiles.has(i) } }

    /**
     * Names what is held here: the copies in their order and each one's tiles. Whatever is made from this block's tiles can be
     * kept under it, also over a restart: it changes when another copy is picked and when a tile comes or goes. A copy whose name
     * has no version may be fetched again under it, so the date it was fetched is named too. T572a: map tiles marked outdoors are
     * read another way than the same tiles before the mark came, or with no mark, so that is named; every other mark is read as none.
     */
    val id: String by lazy {
        parts.joinToString(";") { p ->
            val t = p.tiles
            val fetched = p.copy.origin != BlockOrigin.PACK
            val date = if (fetched && p.copy.version.name == null) "~${p.copy.fetchedAtMs}" else ""
            val schema = if (fetched && key.layer == BlockLayer.MAP && p.copy.rank == BlockPick.RANK_OUTDOORS) "^o" else ""
            (listOf(t.upper, t.deep) + t.fifth).joinToString(",", prefix = "${p.copy.id}$date$schema=") { it.toULong().toString(16) }
        }
    }

    companion object {
        /** The block that holds tile z/x/y of [layer]; for a tile deeper than any block holds, the one over it. */
        fun keyOver(layer: BlockLayer, z: Int, x: Int, y: Int): BlockKey {
            val d = maxOf(0, z - layer.holds)
            return BlockKey.of(layer, z - d, x shr d, y shr d)!!
        }

        /**
         * The pick over [parts], those of one copy joined first (two areas of one source share its tiles). [wantedDepth] only
         * names the step: a copy that reaches it is always deeper than one that does not, so it never changes the order.
         *
         * T572a: a joined copy whose name has no version has the date of its oldest part, so its name ([HeldBlock.id]) stays while
         * its tiles move from the loose store into a block's file.
         */
        fun of(key: BlockKey, parts: List<HeldPart>, wantedDepth: Int? = null): HeldBlock {
            val held = parts.filter { it.tiles.count > 0 }
            if (held.isEmpty()) return HeldBlock(key, emptyList(), null)
            val joined = held.groupBy { it.copy.id }.values.map { same ->
                if (same.size == 1) return@map same[0]
                val tiles = same.map { it.tiles }.reduce { a, b -> a + b }
                val first = (if (same[0].copy.version.name == null) same.minBy { it.copy.fetchedAtMs } else same.maxBy { it.copy.fetchedAtMs }).copy
                HeldPart(first.copy(depth = tiles.depth(key), rank = same.maxOf { it.copy.rank }), tiles, same.flatMap { it.holders }.toSet())
            }
            val picked = BlockPick.pick(joined.map { it.copy }, wantedDepth)!!
            val byId = joined.associateBy { it.copy.id }
            return HeldBlock(key, (listOf(picked.copy) + picked.others).map { byId.getValue(it.id) }, picked.step)
        }
    }
}
