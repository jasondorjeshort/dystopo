package io.github.jasondorjeshort.dystopo.app.blocks

import io.github.jasondorjeshort.dystopo.app.PackTiles
import io.github.jasondorjeshort.dystopo.app.gunzip
import io.github.jasondorjeshort.dystopo.areas.BlockKey
import io.github.jasondorjeshort.dystopo.areas.BlockLayer
import io.github.jasondorjeshort.dystopo.areas.BlockOrigin
import io.github.jasondorjeshort.dystopo.areas.BlockTiles
import io.github.jasondorjeshort.dystopo.pmtiles.Compression
import io.github.jasondorjeshort.dystopo.pmtiles.MiniJson
import io.github.jasondorjeshort.dystopo.pmtiles.PmtilesHeader
import io.github.jasondorjeshort.dystopo.pmtiles.TileIds

/**
 * T585: the tiles of an archive that [Unpacker] put into [store], read as the archive gave them: those of [dataset] and [owner] alone. [header] is
 * the archive's, given by the caller, as is its metadata ([known]; null: read from the trunk file), so that a pack is opened without listing the store. Never closes the store, which is the app's.
 */
internal class StoredArchive(private val store: BlockStore, private val layer: BlockLayer, private val dataset: String, private val owner: String, override val header: PmtilesHeader, private val known: (() -> Map<String, Any?>)? = null) : PackTiles {
    /** The trunk file, with the store's [BlockStore.changes] it was found at. */
    private var trunk: Pair<Long, BlockStore.Held?>? = null

    private fun isOurs(h: BlockStore.Held) = h.layer == layer && !h.staged && h.meta.origin == BlockOrigin.FILE && h.meta.dataset == dataset && h.meta.owner == owner

    private fun trunk(): BlockStore.Held? {
        val at = store.changes
        trunk?.takeIf { it.first == at }?.let { return it.second }
        return store.all().filter { it.isTrunkFile && isOurs(it) }.maxByOrNull { it.fetchedAtMs }.also { trunk = at to it }
    }

    private fun block(key: BlockKey): BlockStore.Held? = store.files(key).filter { !it.isTrunkFile && !it.inTrunkFile && isOurs(it) }.maxByOrNull { it.fetchedAtMs }

    private fun held(z: Int, x: Int, y: Int): BlockStore.Held? = BlockKey.of(layer, z, x, y).let { if (it == null || it.isTrunk) trunk() else block(it) }

    private fun stored(z: Int, x: Int, y: Int): ByteArray? = held(z, x, y)?.let { store.tile(it, z, x, y) as? TileAnswer.Here }?.tile?.bytes

    override fun tile(z: Int, x: Int, y: Int): ByteArray? = stored(z, x, y)?.let { if (header.tileCompression == Compression.GZIP) gunzip(it) else it }

    override fun sizeOf(z: Int, x: Int, y: Int): Long? {
        val h = held(z, x, y) ?: return null
        return (if (h.isTrunkFile) null else store.info(h, z, x, y)?.bytes) ?: stored(z, x, y)?.size?.toLong()
    }

    override fun has(z: Int, x: Int, y: Int): Boolean {
        val h = held(z, x, y) ?: return false
        if (h.isTrunkFile) return store.trunkFile(h) { it.counts(z, x, y) } != null
        val i = BlockTiles.index(h.key, z, x, y)
        return store.tilesOf(h).has(i) || store.wholeIn(h).has(i) // T587: a block's name tells only the depth down to which it has all
    }

    override fun metadata(): Map<String, Any?> {
        known?.let { return it() }
        val b = trunk()?.let { h -> store.trunkFile(h) { it.archiveMetadata } } ?: return emptyMap()
        return MiniJson.parseObject((if (header.internalCompression == Compression.GZIP) gunzip(b) else b).decodeToString())
    }

    override fun ids(z: Int): Sequence<Long> {
        val ids = java.util.TreeSet<Long>() // the order of the archive's directory
        trunk()?.let { h -> store.trunkFile(h) { t -> t.forEach { tz, x, y -> if (tz == z) ids += TileIds.fromZxy(tz, x, y) } } }
        for (key in store.all().filter { !it.isTrunkFile && isOurs(it) && z in it.key.z..it.key.holds }.mapTo(HashSet()) { it.key }) {
            val h = block(key) ?: continue
            val at = ArrayList<Pair<Int, Long>>()
            BlockTiles.forEach(key, z) { tz, x, y -> if (tz == z) at += BlockTiles.index(key, tz, x, y) to TileIds.fromZxy(tz, x, y) }
            val tiles = store.tilesOf(h).let { t -> if (at.all { (i, _) -> t.has(i) }) t else store.thereIn(h) } // T587: a directory lists what its box cuts too
            for ((i, id) in at) if (tiles.has(i)) ids += id
        }
        return ids.asSequence()
    }

    override fun close() = Unit
}
