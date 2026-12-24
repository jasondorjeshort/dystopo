package io.github.jasondorjeshort.dystopo.app.search

import io.github.jasondorjeshort.dystopo.app.storage.ReplaceFile
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.util.zip.CRC32

/**
 * T580: the stored bytes of what search reads of each map block, kept over a restart under what names the block's tiles
 * ([PickedPlaces.Look.stamps]' parts). They are the slow half of a look: a size and the choice of a copy for each of a block's
 * tiles (85 at most), some hundred thousand for a country, where naming the block is one question. [file] is derived: 24 bytes a block, and one
 * that does not read is as none. One look at a time.
 */
class LookSizes(private val file: File?) {
    private class Size(val stamp: Long, val bytes: Long)

    private var known: Map<Long, Size>? = null
    private var now = HashMap<Long, Size>()
    private var changed = false

    /** Blocks counted, not remembered, since the start. */
    @Volatile var counted = 0L
        private set

    /** The bytes of block [x]/[y] whose tiles are named [stamp]: as remembered, else by [count]. */
    fun of(x: Int, y: Int, stamp: String, count: () -> Long): Long {
        val k = (x.toLong() shl 32) or y.toLong()
        val s = stamp.take(16).toULong(16).toLong()
        val old = (known ?: load().also { known = it })[k] ?: now[k]
        val size = old?.takeIf { it.stamp == s } ?: Size(s, count()).also { counted++; changed = true }
        now[k] = size
        return size.bytes
    }

    /** The look is over: its blocks are remembered, those of before are not. */
    fun done() {
        val m = now
        val save = changed || m.size != known?.size
        known = m
        now = HashMap()
        changed = false
        if (save) try { save(m) } catch (e: IOException) { return } // counted again after a start
    }

    /** Debug: nothing is remembered, as at a first start. */
    fun forget() { known = emptyMap(); file?.delete() }

    private fun load(): Map<Long, Size> = try {
        val b = file?.takeIf { it.isFile }?.readBytes() ?: ByteArray(0)
        if (b.isNotEmpty() || b.size < 16 || (b.size - 16) % 24 != 0) emptyMap() else DataInputStream(b.inputStream()).use { r ->
            val crc = CRC32().apply { update(b, 8, b.size - 8) }.value
            val n = (b.size - 16) / 24
            if (r.readLong() != (MAGIC xor crc) || r.readLong() != n.toLong()) emptyMap()
            else HashMap<Long, Size>().also { m -> repeat(n) { m[r.readLong()] = Size(r.readLong(), r.readLong()) } }
        }
    } catch (e: IOException) {
        emptyMap()
    }

    private fun save(m: Map<Long, Size>) {
        val f = file ?: return
        val body = ByteArrayOutputStream()
        DataOutputStream(body).use { w ->
            w.writeLong(m.size.toLong())
            for ((k, s) in m) { w.writeLong(k); w.writeLong(s.stamp); w.writeLong(s.bytes) }
        }
        val b = body.toByteArray()
        f.parentFile?.mkdirs()
        val tmp = File(f.path + ReplaceFile.TMP_SUFFIX)
        try {
            DataOutputStream(tmp.outputStream().buffered()).use { w -> w.writeLong(MAGIC xor CRC32().apply { update(b) }.value); w.write(b) }
            ReplaceFile.replace(tmp, f)
        } catch (e: IOException) {
            tmp.delete()
            throw e
        }
    }

    companion object {
        /** Beside the shards, in [ShardStore.DIR]. */
        const val NAME = "blocks.sizes"
        private const val MAGIC = 0x4459535a00000000L // "DYSZ", the checksum in its lower half
    }
}
