package io.github.jasondorjeshort.dystopo.app.blocks

import io.github.jasondorjeshort.dystopo.app.FileRangeSource
import io.github.jasondorjeshort.dystopo.areas.BlockKey
import io.github.jasondorjeshort.dystopo.areas.BlockLayer
import io.github.jasondorjeshort.dystopo.areas.BlockMeta
import io.github.jasondorjeshort.dystopo.areas.BlockOrigin
import io.github.jasondorjeshort.dystopo.areas.BlockSet
import io.github.jasondorjeshort.dystopo.areas.BlockTile
import io.github.jasondorjeshort.dystopo.areas.DamagedTileException
import io.github.jasondorjeshort.dystopo.areas.FileArea
import io.github.jasondorjeshort.dystopo.areas.TrunkFile
import io.github.jasondorjeshort.dystopo.areas.UnpackAccount
import io.github.jasondorjeshort.dystopo.areas.UnpackArchive
import io.github.jasondorjeshort.dystopo.areas.UnpackPlan
import io.github.jasondorjeshort.dystopo.areas.UnpackedTiles
import io.github.jasondorjeshort.dystopo.packs.Sha256
import io.github.jasondorjeshort.dystopo.pmtiles.Compression
import io.github.jasondorjeshort.dystopo.tiff.ByteRangeSource
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.channels.ClosedChannelException
import java.security.MessageDigest
import java.util.zip.GZIPInputStream

/** T584: [needBytes] must be free, [Unpacker.RESERVE] with them, and [freeBytes] are. T587: thrown while it writes too, by what is still to come. */
class NotEnoughSpaceException(val needBytes: Long, val freeBytes: Long) : IOException("needs $needBytes bytes, $freeBytes are free")

/** T584: another [Unpacker.unpack] is at work on the same folder; nothing was read or written. */
class UnpackBusyException : IOException("one is under way")

/**
 * T584 (ADR 0089 items 4 and 8): one archive (an imported file, a pack) turned into the store's files: its blocks and one trunk
 * file, all of one [BlockMeta] whose dataset is the archive's SHA-256. The archive is only read, and **nothing here deletes**:
 * neither the archive, nor what else is held of the ground, nor an earlier copy of its own that was damaged.
 *
 * **Stopped anywhere** (a kill, a full disk, [step] throwing) the store holds whole files, and the next [unpack] of the same
 * archive and owner goes on: each block whose newest file has the same tiles is left as it is. Every file's fetched-at is the
 * archive's own date, so an old file does not pass for new data, and a resumed unpacking ends in the same files as one that ran through.
 *
 * **The account** ([account], and the end of [unpack]) is made by a second [BlockStore] on the folder: it lists the folder anew
 * and opens every file again, and is asked tile by tile, as a reader would. Only [UnpackAccount.complete] says that the archive
 * holds nothing the store does not. The caller deletes it, at a later start, after another [account] and once [secured]
 * says that the files' names are on the disk (ADR 0089 item 8).
 *
 * **The owner** is the area the file was saved as, recorded before the first block is written: a copy that names none could
 * never be let go ([io.github.jasondorjeshort.dystopo.areas.BlockPlan.isProtected]).
 *
 * `dataset` is [dataset]'s answer for this very file where the caller has it, so that the file is hashed once; else it is hashed
 * at each call. `step(done, of)` is called often and may throw to stop: [plan]'s blocks looked at so far, those there already
 * included; `of` is 0 until they are counted, and in [plan] and [account] alone.
 *
 * T587: [RESERVE] stays free, whatever is unpacked: with the disk really full the app itself cannot start. [free] is what the app may still use, not what
 * the file system has left for root, and is asked before the first byte, again and again while the trunk file is written, and before each block.
 *
 * One [unpack] at a time for one folder in the process, whichever store it is asked through: another ends at once with
 * [UnpackBusyException]. Any thread but the UI's. An interrupted thread stops it with an [IOException].
 */
class Unpacker(private val store: BlockStore, private val free: () -> Long = { freeAt(store.root) }) {
    /** [writtenBlocks] and [keptBlocks] (there already), whether the trunk file was written, and what the store then holds. */
    class Result(val meta: BlockMeta, val plan: UnpackPlan, val writtenBlocks: Int, val keptBlocks: Int, val wroteTrunk: Boolean, val account: UnpackAccount)

    /** The key of [file]'s tiles: the SHA-256 of its bytes. */
    fun dataset(file: File, step: (Int, Int) -> Unit = NO_STEP): String = FileRangeSource(file).use { hash(it) { step(0, 0) } }

    /**
     * What unpacking [file] still has to write, and so the space it needs, without the parts already there. A trunk file that is
     * there is read through, since a damaged one is written again; a block counts as there by its name.
     */
    fun plan(file: File, owner: String, dataset: String? = null, step: (Int, Int) -> Unit = NO_STEP): UnpackPlan = open(file) { a, source ->
        val tick = { step(0, 0) }
        val f = Files(store, a.layer, metaOf(a, source, owner, dataset, tick))
        a.plan(f.meta, { it in f.blocks }, f.trunk != null && a.trunkHeld(f, tick), tick)
    }

    /**
     * Writes what is missing, the trunk file first, and gives the account. [rank] is the elevation's (ADR 0079 item 9). Throws
     * [NotEnoughSpaceException] before anything is written, or where the space went meanwhile: what is whole stays, and a later call goes on; an [IOException] when a write fails, `UnpackRefusedException` for an
     * archive it can take nothing from.
     */
    fun unpack(file: File, owner: String, rank: Int = 0, dataset: String? = null, step: (Int, Int) -> Unit = NO_STEP): Result = alone {
        open(file) { a, source ->
            var done = 0
            var of = 0
            val tick = { step(done, of) }
            val before = Files(store, a.layer, metaOf(a, source, owner, dataset, tick))
            val meta = before.meta
            val writeTrunk = before.trunk == null || !a.trunkHeld(before, tick)
            val plan = a.plan(meta, { it in before.blocks }, !writeTrunk, tick)
            if (plan.needBytes > 0) free().let { if (it < plan.needBytes + RESERVE) throw NotEnoughSpaceException(plan.needBytes + RESERVE, it) }
            var trunkThere = !writeTrunk
            fun roomFor(bytes: Long) {
                val left = free()
                if (left >= bytes + RESERVE) return
                val now = Files(store, a.layer, meta)
                throw NotEnoughSpaceException(a.plan(meta, { it in now.blocks }, trunkThere, tick).needBytes + RESERVE, left)
            }
            of = plan.blocks
            val at = file.lastModified().coerceIn(0L, System.currentTimeMillis())
            if (writeTrunk) {
                store.writeTrunk(a.layer, meta, at, if (a.layer == BlockLayer.MAP) a.mapRank else rank, a.archiveHeader, a.archiveMetadata) {
                    val index = plan.trunkTiles * TrunkFile.ENTRY_BYTES // it lies beside the file, and goes into it at the end
                    var n = 0
                    a.fillTrunk(it) {
                        tick()
                        if (n++ % ROOM_EVERY == 0) roomFor(index)
                    }
                }
                trunkThere = true
            }
            var written = 0
            var kept = 0
            for (b in a.blocks()) {
                tick()
                a.content(b, meta, at, rank)?.let { content ->
                    // The newest alone, as the account asks: an older file with the same tiles may be cleared.
                    val newest = store.copies(b.key).filter { it.meta == meta && !it.inTrunkFile }.maxByOrNull { it.fetchedAtMs }
                    if (newest?.let { store.content(it) }?.let { a.same(content, it) } == true) kept++ else {
                        roomFor(0)
                        store.commit(content)
                        written++
                    }
                }
                done++
            }
            Result(meta, plan, written, kept, writeTrunk, account(a, meta, tick))
        }
    }

    private fun <T> alone(f: () -> T): T {
        val root = store.root.canonicalPath
        if (!synchronized(UNDER_WAY) { UNDER_WAY.add(root) }) throw UnpackBusyException()
        try {
            return f()
        } finally {
            synchronized(UNDER_WAY) { UNDER_WAY.remove(root) }
        }
    }

    /** What the store holds of [file] now, by reading both whole. */
    fun account(file: File, owner: String, dataset: String? = null, step: (Int, Int) -> Unit = NO_STEP): UnpackAccount = open(file) { a, source ->
        val tick = { step(0, 0) }
        account(a, metaOf(a, source, owner, dataset, tick), tick)
    }

    private fun account(a: UnpackArchive, meta: BlockMeta, step: () -> Unit): UnpackAccount =
        BlockStore(store.root).use { again -> a.account(Files(again, a.layer, meta), step) }

    /**
     * What the area that owns [dataset] of [layer] wants ([FileArea]), by the files held: empty when there are none. Of a trunk
     * file, the tiles a block or trunk tile can name; the file goes only as a whole, with its area.
     */
    fun wanted(layer: BlockLayer, dataset: String, owner: String): BlockSet {
        val files = filesOf(layer, dataset, owner)
        val keys = ArrayList<BlockKey>()
        for (h in files) {
            if (!h.isTrunkFile) keys += h.key
            else store.trunkFile(h) { t -> t.forEach { z, x, y -> if (z <= layer.root) keys += BlockKey(layer, z, x, y) } }
        }
        return FileArea.wanted(keys)
    }

    /** T585: how many blocks [owner] has of [dataset], its trunk file as one more. Two files of a block count once. */
    fun pieces(layer: BlockLayer, dataset: String, owner: String): Long =
        filesOf(layer, dataset, owner)
            .mapTo(HashSet()) { if (it.isTrunkFile) null else it.key }.size.toLong()

    /**
     * T587: whether the names of all that [owner] has of [dataset], its trunk file too, are on the disk now, so that a power cut takes none back. The
     * folders are synced again at each call: a sync that failed when a file came, in this process or an earlier one, is made up for here or answers false.
     */
    fun secured(layer: BlockLayer, dataset: String, owner: String): Boolean = store.secured(filesOf(layer, dataset, owner))

    private fun filesOf(layer: BlockLayer, dataset: String, owner: String): List<BlockStore.Held> =
        store.all().filter { it.layer == layer && !it.staged && it.meta.origin == BlockOrigin.FILE && it.meta.dataset == dataset && it.meta.owner == owner }

    /** The record of the files this archive already has here, so that a later app that words it otherwise still goes on with them. */
    private fun metaOf(a: UnpackArchive, source: FileRangeSource, owner: String, dataset: String?, step: () -> Unit): BlockMeta {
        require(owner.isNotBlank()) { "no owner" }
        val meta = a.meta(dataset ?: hash(source, step), owner)
        return store.all().firstOrNull { it.layer == a.layer && !it.staged && it.meta.origin == BlockOrigin.FILE && it.meta.dataset == meta.dataset && it.meta.owner == owner }?.meta ?: meta
    }

    /** The newest file of each block and the newest trunk file of one dataset in [store], as they are now. */
    private class Files(private val store: BlockStore, private val layer: BlockLayer, val meta: BlockMeta) : UnpackedTiles {
        private val files = store.all().filter { it.layer == layer && !it.staged && it.meta == meta }.sortedBy { it.fetchedAtMs }
        val trunk = files.lastOrNull { it.isTrunkFile }
        val blocks: Map<BlockKey, BlockStore.Held> = files.filter { !it.isTrunkFile }.associateBy { it.key } // the last of a key stays

        override fun tile(z: Int, x: Int, y: Int): BlockTile? {
            val key = BlockKey.of(layer, z, x, y)
            val held = (if (key == null || key.isTrunk) trunk else blocks[key]) ?: return null
            return when (val t = store.tile(held, z, x, y)) {
                is TileAnswer.Here -> t.tile
                TileAnswer.Unreadable -> throw DamagedTileException("$z/$x/$y")
                TileAnswer.NotHere -> null
            }
        }

        override val archiveHeader: ByteArray? get() = trunk?.let { h -> store.trunkFile(h) { it.archiveHeader } }
        override val archiveMetadata: ByteArray? get() = trunk?.let { h -> store.trunkFile(h) { it.archiveMetadata } }
    }

    companion object {
        /** T587: what stays free on the phone, as with a download. */
        const val RESERVE = BlockGather.MIN_ROOM

        /** The tiles of a trunk file between two looks at the space. */
        private const val ROOM_EVERY = 32

        /** A tile or a directory that unpacks to more is not one: it stops there, whatever the archive claims. */
        private const val MAX_PLAIN = 64 * 1024 * 1024
        private const val HASH_READ = 1 shl 20
        private val NO_STEP: (Int, Int) -> Unit = { _, _ -> }

        /** The folders an [unpack] is at work on. */
        private val UNDER_WAY = HashSet<String>()

        /** Of the file that is open, not of what its name stands for by now. */
        private fun hash(source: FileRangeSource, step: () -> Unit): String {
            val md = MessageDigest.getInstance("SHA-256")
            var at = 0L
            while (at < source.size) {
                step()
                val b = source.read(at, HASH_READ)
                if (b.isEmpty()) throw IOException("ends at $at of ${source.size} bytes")
                md.update(b)
                at += b.size
            }
            return Sha256.toHex(md.digest())
        }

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

        private fun <T> open(file: File, f: (UnpackArchive, FileRangeSource) -> T): T =
            FileRangeSource(file).use { f(UnpackArchive.open(Archive(it), mapOf(Compression.GZIP to ::gunzipBounded)), it) }

        private fun freeAt(root: File): Long = generateSequence(root) { it.parentFile }.first { it.exists() }.usableSpace
    }
}
