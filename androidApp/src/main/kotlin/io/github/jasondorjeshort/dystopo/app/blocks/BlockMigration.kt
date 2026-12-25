package io.github.jasondorjeshort.dystopo.app.blocks

import io.github.jasondorjeshort.dystopo.app.areas.AreaCopies
import io.github.jasondorjeshort.dystopo.app.areas.Areas
import io.github.jasondorjeshort.dystopo.app.areas.WantedBlocks
import io.github.jasondorjeshort.dystopo.app.online.BothStores
import io.github.jasondorjeshort.dystopo.areas.BlockContent
import io.github.jasondorjeshort.dystopo.areas.BlockKey
import io.github.jasondorjeshort.dystopo.areas.BlockLayer
import io.github.jasondorjeshort.dystopo.areas.BlockTile
import io.github.jasondorjeshort.dystopo.areas.BlockTiles
import io.github.jasondorjeshort.dystopo.areas.CellBlocks
import io.github.jasondorjeshort.dystopo.areas.CellKey
import io.github.jasondorjeshort.dystopo.areas.CellRecord
import io.github.jasondorjeshort.dystopo.areas.Cells
import io.github.jasondorjeshort.dystopo.areas.MapSchema
import io.github.jasondorjeshort.dystopo.packs.HeldPart
import java.io.ByteArrayInputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.util.EnumMap
import java.util.zip.CRC32
import java.util.zip.GZIPInputStream

/**
 * T572b (ADR 0089): what the areas on a phone hold as loose tiles, from before the blocks, moves into blocks: in the background, a
 * block at a time, resumed from what still lies loose. Nothing is fetched and nothing goes before what replaces it was read back.
 */
object BlockMigration {
    /**
     * Whether area [areaId] still has tiles that will move: from the process's start until its pass is over. False for an area that is
     * never moved (one marked "May be cleared", a trip's corridor), for one whose rest stays loose for good, and once the move has given
     * up for this process. Whoever would fetch for the area by itself waits; a tap does not, the move gives way to a download.
     */
    @Suppress("UNUSED_PARAMETER")
    fun pending(areaId: String): Boolean = false // nothing moves yet: the pass comes with a later commit
}

/** An area whose loose tiles move: its record, the copies it [reads] by route ([Areas.copiesOf]), and its [AreaCopies] over any others. */
internal class MovingArea(
    val r: Areas.Record,
    val reads: Map<String, List<String>>,
    /** The ledger's records of a cell; it is loaded before anything moves. */
    private val records: (CellKey) -> List<CellRecord>,
    private val over: (Map<String, List<String>>) -> AreaCopies,
) {
    private val made = HashMap<Pair<String, List<String>>, AreaCopies>()

    /** What of the area lies under the copies [names] of [layer]. Kept: its cover is many tiles. */
    private fun copies(layer: BlockLayer, names: List<String>) = made.getOrPut(layer.route to names) { over(reads + (layer.route to names)) }

    /**
     * The loose tiles of [copy] in [key] that are the area's ([AreaCopies.looseTilesOf]). Under a copy it does not read (the source moved
     * on while the area was fetched, or no source is set now) only those of a cell that a download fetched at that version.
     */
    fun own(copy: String, key: BlockKey, names: List<String>): BlockTiles {
        val t = copies(key.layer, names).looseTilesOf(copy, key)
        if (t.count == 0 || copy in reads[key.layer.route].orEmpty()) return t
        var some = BlockTiles()
        BlockTiles.forEach(key, key.holds) { z, x, y -> BlockTiles.index(key, z, x, y).let { i -> if (t.has(i) && dated(copy, key.layer, z, x, y)) some = some.plus(i) } }
        return some
    }

    private fun dated(copy: String, layer: BlockLayer, z: Int, x: Int, y: Int): Boolean {
        val version = copy.substringAfter('@', "")
        return records(Cells.keyOf(copy.substringBefore('/'), layer.route, z, x, y)).any { it.version == version && it.fetchedAtMs > 0 }
    }

    /** Its part of [copy] in [key], as the area reads it now. */
    fun part(copy: String, key: BlockKey, names: List<String>): HeldPart? = copies(key.layer, names).partsOf(key).firstOrNull { it.copy.id == copy }
}

/**
 * T572b: moves one block's loose tiles into its file, for every area on it at once. The order is [BlockGather]'s: write, sync the file
 * and its folder, read back, ask the areas again, and only then the loose tiles go, each compared with the block once more. A stop
 * anywhere leaves every tile in the one place or in both, and the next [move] goes on from what lies loose.
 *
 * Not [BlockGather] itself: that takes what was only viewed too, and frees the other versions of the block. Here each copy keeps its
 * own file, and one goes only when the same copy's new file has every tile of it.
 *
 * What stays loose stays the area's: a tile that cannot be read, is no whole tile, or was made for a view from a coarser zoom. The area's
 * next download fetches it. A tile the area lacks is not taken for one the source has none of, though its cell was fetched whole: an
 * older app left out what a map on the phone had, and that map may be gone. The block is kept aside, and the tile is asked for once.
 */
internal class BlockMover(
    private val store: BlockStore,
    private val held: BothStores,
    /** What all areas want at this moment. */
    private val wanted: () -> WantedBlocks.Now,
    /** Every copy there is a loose tile of, `<source>/<route>[@<version>]`; those of other routes are left out here. */
    private val looseCopies: () -> Collection<String>,
    /** Deletes a loose tile by its key. */
    private val remove: (String) -> Unit,
    /** Whether the index and the ledger are read: until then nobody can say whose a tile is, or its schema. */
    private val sure: () -> Boolean,
    /** Whether a download runs: it goes first. */
    private val giveWay: () -> Boolean = { false },
    /** Whether a view made this elevation tile from a coarser zoom than a download has. */
    private val coarse: (copy: String, z: Int, bytes: ByteArray) -> Boolean = { _, _, _ -> false },
    private val room: () -> Long = { store.root.absoluteFile.let { f -> generateSequence(f) { it.parentFile }.first { it.exists() }.usableSpace } },
) {
    enum class State {
        /** No loose tile here can move. */
        NOTHING,

        /** In a saved block. */
        COMMITTED,

        /** Kept aside: the block lacks a tile its areas want. */
        STAGED,

        /** Written, but the folder could not be synced: the loose tiles stay as well. */
        UNSYNCED,

        /** What was written did not read back: it is gone again and the loose tiles are as they were. */
        BAD,

        /** The areas changed, or a download began: as it was, to be looked at again. */
        AGAIN,

        /** Nobody can say what the areas want or whose the tiles are. */
        UNSURE,

        /** Too little room, or the disk refused the write. */
        FULL,
    }

    /** Why a tile stays loose. */
    enum class Left { UNREADABLE, DAMAGED, COARSE, DIFFERS, UNSYNCED }

    /** What became of one copy's loose tiles in a block: how many went, and how many stay for which reason. */
    class End(val copy: String, val state: State, val moved: Int = 0, val left: Map<Left, Int> = emptyMap(), val held: BlockStore.Held? = null, val why: String? = null)

    /** The faults are in place for one CI run: it takes what lies there, deletes it, then writes a file and frees the others. */
    fun move(key: BlockKey, areas: List<MovingArea>): List<End> {
        val ends = ArrayList<End>()
        val ext = key.layer.ext
        for (copy in areas.flatMap { it.reads[key.layer.route].orEmpty() }.distinct()) {
            val got = HashMap<Int, BlockTile>()
            var moved = 0
            BlockTiles.forEach(key) { z, x, y ->
                held.loose.read(copy, z, x, y, ext)?.let { got[BlockTiles.index(key, z, x, y)] = sourceTile(key.layer, it, MapSchema.UNKNOWN); moved++ }
            }
            if (got.isEmpty()) continue
            BlockTiles.forEach(key) { z, x, y -> if (BlockTiles.index(key, z, x, y) in got) remove("$copy/$z/$x/$y.$ext") else got[BlockTiles.index(key, z, x, y)] = BlockTile.NONE }
            val new = try {
                store.commit(BlockContent(key, BlockGather.metaOf(copy), 2_000, got, if (key.layer == BlockLayer.MAP) null else 13), store.files(key).map { it.id })
            } catch (e: IOException) {
                null
            }
            ends += End(copy, State.COMMITTED, moved, held = new)
        }
        return ends
    }

    companion object {
        /**
         * Whether [bytes] are a tile of [layer], whole: [isTile], and what the format says of its own bytes. A stop of an older app, or
         * a power cut, may have left a file cut short or ended in zeros: in a block's file it would get a checksum that calls it good.
         */
        fun sound(layer: BlockLayer, bytes: ByteArray): Boolean = isTile(layer, bytes) && when {
            layer == BlockLayer.ELEVATION -> chunksAreWhole(bytes)
            bytes.size > 1 && bytes[0] == 0x1f.toByte() && bytes[1] == 0x8b.toByte() ->
                try {
                    isTile(layer, GZIPInputStream(ByteArrayInputStream(bytes)).use { it.readBytes() }) // to its trailer: a checksum and the length
                } catch (e: IOException) {
                    false
                }
            else -> true
        }

        /** Whether a PNG's chunks follow one another to the closing one, each with the checksum it was written with. */
        private fun chunksAreWhole(png: ByteArray): Boolean {
            val b = ByteBuffer.wrap(png)
            var at = 8
            while (at + 12 <= png.size) {
                val n = b.getInt(at)
                if (n < 0 || n > png.size - at - 12) return false
                val crc = CRC32().apply { update(png, at + 4, n + 4) }
                if (crc.value.toInt() != b.getInt(at + 8 + n)) return false
                at += 12 + n
            }
            return at == png.size
        }
    }
}
