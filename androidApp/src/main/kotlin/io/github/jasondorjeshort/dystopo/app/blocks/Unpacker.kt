package io.github.jasondorjeshort.dystopo.app.blocks

import io.github.jasondorjeshort.dystopo.app.FileRangeSource
import io.github.jasondorjeshort.dystopo.app.packs.PackDownloader
import io.github.jasondorjeshort.dystopo.areas.BlockKey
import io.github.jasondorjeshort.dystopo.areas.BlockLayer
import io.github.jasondorjeshort.dystopo.areas.BlockMeta
import io.github.jasondorjeshort.dystopo.areas.BlockOrigin
import io.github.jasondorjeshort.dystopo.areas.BlockSet
import io.github.jasondorjeshort.dystopo.areas.BlockTile
import io.github.jasondorjeshort.dystopo.areas.FileArea
import io.github.jasondorjeshort.dystopo.areas.UnpackAccount
import io.github.jasondorjeshort.dystopo.areas.UnpackArchive
import io.github.jasondorjeshort.dystopo.areas.UnpackPlan
import io.github.jasondorjeshort.dystopo.areas.UnpackedTiles
import io.github.jasondorjeshort.dystopo.pmtiles.Compression
import io.github.jasondorjeshort.dystopo.tiff.ByteRangeSource
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.channels.ClosedChannelException
import java.util.zip.GZIPInputStream

/** T584: [needBytes] must be free and [freeBytes] are; nothing was written. */
class NotEnoughSpaceException(val needBytes: Long, val freeBytes: Long) : IOException("needs $needBytes bytes, $freeBytes are free")

/**
 * T584 (ADR 0089 items 4 and 8): one archive (an imported file, a pack) turned into the store's files: its blocks and one trunk
 * file, all of one [BlockMeta] whose dataset is the archive's SHA-256. The archive is only read, and **nothing here deletes**:
 * neither the archive, nor what else is held of the ground, nor an earlier copy of its own that was damaged.
 *
 * **Stopped anywhere** (a kill, a full disk, [step] throwing) the store holds whole files, and the next [unpack] of the same
 * archive and owner goes on: each block that is there with the same tiles is left as it is. Every file's fetched-at is the
 * archive's own date, so an old file does not pass for new data, and a resumed unpacking ends in the same files as one that ran through.
 *
 * **The account** ([account], and the end of [unpack]) is made by a second [BlockStore] on the folder: it lists the folder anew
 * and opens every file again, and is asked tile by tile, as a reader would. Only [UnpackAccount.complete] says that the archive
 * holds nothing the store does not. The caller deletes it, at a later start and after another [account] (ADR 0089 item 8).
 *
 * One at a time for one archive; any thread but the UI's. An interrupted thread stops it with an [IOException].
 */
class Unpacker(private val store: BlockStore, private val free: () -> Long = { freeAt(store.root) }) {
    /** [writtenBlocks] and [keptBlocks] (there already), whether the trunk file was written, and what the store then holds. */
    class Result(val meta: BlockMeta, val plan: UnpackPlan, val writtenBlocks: Int, val keptBlocks: Int, val wroteTrunk: Boolean, val account: UnpackAccount)

    /** What unpacking [file] still has to write, and so the space it needs, without the parts already there. */
    fun plan(file: File, owner: String? = null, step: () -> Unit = {}): UnpackPlan = open(file) { a -> plan(a, metaOf(a, file, owner), step) }

    private fun plan(a: UnpackArchive, meta: BlockMeta, step: () -> Unit): UnpackPlan = Files(store, a.layer, meta).let { f -> a.plan(meta, { it in f.blocks }, f.trunk.isNotEmpty(), step) }

    /**
     * Writes what is missing, the trunk file first, and gives the account. [rank] is the elevation's (ADR 0079 item 9). [step] is
     * called before each block and often between; it may throw to stop. Throws [NotEnoughSpaceException] before anything is
     * written, an [IOException] when a write fails, `UnpackRefusedException` for an archive it can take nothing from.
     */
    fun unpack(file: File, owner: String? = null, rank: Int = 0, step: () -> Unit = {}): Result = open(file) { a ->
        val meta = metaOf(a, file, owner)
        val plan = plan(a, meta, step)
        free().let { if (it < plan.needBytes) throw NotEnoughSpaceException(plan.needBytes, it) }
        val at = file.lastModified().coerceIn(0L, System.currentTimeMillis())
        val before = Files(store, a.layer, meta)
        val writeTrunk = before.trunk.isEmpty() || !a.trunkHeld(before, step)
        if (writeTrunk) {
            store.writeTrunk(a.layer, meta, at, if (a.layer == BlockLayer.MAP) a.mapRank else rank, a.archiveHeader, a.archiveMetadata) { a.fillTrunk(it, step) }
        }
        var written = 0
        var kept = 0
        for (b in a.blocks()) {
            step()
            val content = a.content(b, meta, at, rank) ?: continue
            val copies = store.copies(b.key).filter { it.meta == meta && !it.inTrunkFile }
            if (copies.any { h -> store.content(h)?.let { a.same(content, it) } == true }) kept++ else {
                store.commit(content)
                written++
            }
        }
        Result(meta, plan, written, kept, writeTrunk, account(a, meta, step))
    }

    /** What the store holds of [file] now, by reading both whole. */
    fun account(file: File, owner: String? = null, step: () -> Unit = {}): UnpackAccount = open(file) { a -> account(a, metaOf(a, file, owner), step) }

    private fun account(a: UnpackArchive, meta: BlockMeta, step: () -> Unit): UnpackAccount =
        BlockStore(store.root).use { again -> a.account(Files(again, a.layer, meta), step) }

    /**
     * What the area that owns [dataset] of [layer] wants ([FileArea]), by the files held: empty when there are none. Of a trunk
     * file, the tiles a block or trunk tile can name; the file goes only as a whole, with its area.
     */
    fun wanted(layer: BlockLayer, dataset: String, owner: String?): BlockSet {
        val files = store.all().filter { it.layer == layer && !it.staged && it.meta.origin == BlockOrigin.FILE && it.meta.dataset == dataset && it.meta.owner == owner }
        val keys = ArrayList<BlockKey>()
        for (h in files) {
            if (!h.isTrunkFile) keys += h.key
            else store.trunkFile(h) { t -> t.forEach { z, x, y -> if (z <= layer.root) keys += BlockKey(layer, z, x, y) } }
        }
        return FileArea.wanted(keys)
    }

    /** The record of the files this archive already has here, so that a later app that words it otherwise still goes on with them. */
    private fun metaOf(a: UnpackArchive, file: File, owner: String?): BlockMeta {
        val meta = a.meta(PackDownloader.sha256(file), owner)
        return store.all().firstOrNull { it.layer == a.layer && !it.staged && it.meta.origin == BlockOrigin.FILE && it.meta.dataset == meta.dataset && it.meta.owner == owner }?.meta ?: meta
    }

    /** The files of one dataset in [store], as they are now. */
    private class Files(private val store: BlockStore, private val layer: BlockLayer, meta: BlockMeta) : UnpackedTiles {
        private val files = store.all().filter { it.layer == layer && !it.staged && it.meta == meta }.sortedByDescending { it.fetchedAtMs }
        val trunk = files.filter { it.isTrunkFile }
        val blocks: Map<BlockKey, List<BlockStore.Held>> = files.filter { !it.isTrunkFile }.groupBy { it.key }

        override fun copies(z: Int, x: Int, y: Int): List<BlockTile?> = buildList {
            for (h in BlockKey.of(layer, z, x, y)?.let { blocks[it] }.orEmpty() + trunk) when (val t = store.tile(h, z, x, y)) {
                is TileAnswer.Here -> add(t.tile)
                TileAnswer.Unreadable -> add(null)
                TileAnswer.NotHere -> Unit
            }
        }

        override val archiveHeader: ByteArray? get() = trunk.firstNotNullOfOrNull { h -> store.trunkFile(h) { it.archiveHeader } }
        override val archiveMetadata: ByteArray? get() = trunk.firstNotNullOfOrNull { h -> store.trunkFile(h) { it.archiveMetadata } }
    }

    companion object {
        /** A tile or a directory that unpacks to more is not one: it stops there, whatever the archive claims. */
        private const val MAX_PLAIN = 64 * 1024 * 1024

        private fun gunzipBounded(b: ByteArray): ByteArray = GZIPInputStream(ByteArrayInputStream(b), 8192).use { z ->
            val out = ByteArrayOutputStream(b.size * 3)
            val buf = ByteArray(8192)
            while (true) {
                val n = z.read(buf)
                if (n < 0) break
                out.write(buf, 0, n)
                if (out.size() > MAX_PLAIN) throw IOException("more than $MAX_PLAIN bytes")
            }
            out.toByteArray()
        }

        /** A bad sector costs the tile it lies in; a file that was closed (an interrupted thread) or is gone ends the work. */
        private class Archive(private val file: FileRangeSource) : ByteRangeSource {
            override fun read(offset: Long, length: Int): ByteArray = try {
                file.read(offset, length)
            } catch (e: ClosedChannelException) {
                throw e
            } catch (e: IOException) {
                if (!file.file.exists()) throw e
                ByteArray(0)
            }
        }

        private fun <T> open(file: File, f: (UnpackArchive) -> T): T =
            FileRangeSource(file).use { f(UnpackArchive.open(Archive(it), mapOf(Compression.GZIP to ::gunzipBounded))) }

        private fun freeAt(root: File): Long = generateSequence(root) { it.parentFile }.first { it.exists() }.usableSpace
    }
}
