package io.github.jasondorjeshort.dystopo.search

import io.github.jasondorjeshort.dystopo.pmtiles.ByteReader
import io.github.jasondorjeshort.dystopo.pmtiles.ByteWriter

/**
 * T580 (proposal 0081, "only shards that can answer are loaded"): what is kept in memory of every search shard, a few KB each, and
 * beside its index on the disk (`<shard>-search.sum`): enough to tell without the index whether it is current and whether it can
 * answer a query.
 *
 * [key] names what the index was built from (its [SearchSource.fingerprint]) and [stamp] what the phone held then, told without
 * reading a tile; [fileBytes] the index file's length, [entries] its places, [weight] the heap it takes when read
 * ([SearchIndex.heapBytes]), [fewerZooms] whether its deepest tiles were left out for want of memory. The filter holds the first
 * one to [PREFIX] letters of each token: a query none of whose words begins like a word of the shard is not asked there. It never
 * says no for a shard that has an answer; about one in a hundred times it says yes for one that has none.
 *
 * ```
 * "DYSS" u8 version(=1)
 * str key, str stamp, u64 fileBytes, varint entries, u64 weight, u8 fewerZooms, u8 zoomCount, u8 zooms..., varint words, u64 words...
 * u32 FNV-1a of every byte before it
 * ```
 */
class ShardSummary private constructor(
    val key: String, val stamp: String, val fileBytes: Long, val entries: Int, val weight: Long, val zooms: List<Int>, val fewerZooms: Boolean,
    private val filter: LongArray,
) {
    /** The filter's bytes in memory and on the disk. */
    val filterBytes: Int get() = filter.size * 8

    /**
     * Whether the shard may have a place for every one of [tokens] ([TextFold.tokens] of the query): each begins a token there.
     * [fuzzy]: or, from four letters, may be one letter off, which the filter cannot tell.
     */
    fun may(tokens: List<String>, fuzzy: Boolean = false): Boolean = entries > 0 && tokens.all { fuzzy && it.length >= FUZZY_LENGTH || has(it.take(PREFIX)) }

    private fun has(prefix: String): Boolean {
        val bits = filter.size * 64L
        if (bits == 0L) return false
        probe(prefix, bits) { if (filter[(it shr 6).toInt()] and (1L shl (it and 63).toInt()) == 0L) return false }
        return true
    }

    /** The same summary for the same index under another [stamp]. */
    fun stamped(stamp: String) = ShardSummary(key, stamp, fileBytes, entries, weight, zooms, fewerZooms, filter)

    fun encode(): ByteArray {
        val w = ByteWriter(64 + filter.size * 8)
        w.bytes(MAGIC)
        w.u8(VERSION)
        for (s in listOf(key, stamp)) s.encodeToByteArray().let { w.varint(it.size.toLong()); w.bytes(it) }
        w.u64(fileBytes)
        w.varint(entries.toLong())
        w.u64(weight)
        w.u8(if (fewerZooms) 1 else 0)
        w.u8(zooms.size)
        zooms.forEach(w::u8)
        w.varint(filter.size.toLong())
        filter.forEach(w::u64)
        w.u32(SearchIndex.fnv1a(w.toByteArray(), w.size).toLong() and 0xFFFFFFFFL)
        return w.toByteArray()
    }

    companion object {
        /** What a summary's file adds to its shard's name in place of [SearchIndex.SUFFIX]. */
        const val SUFFIX = "-search.sum"

        /** The letters of a word the filter knows. */
        const val PREFIX = 4

        /** From this length a word is also looked for one letter off ([SearchIndex.search]). */
        private const val FUZZY_LENGTH = 4

        private const val VERSION = 1
        private const val BITS_PER_PREFIX = 10
        private const val PROBES = 4
        private val MAGIC = byteArrayOf(0x44, 0x59, 0x53, 0x53) // "DYSS"

        /** The summary of [index], [fileBytes] long on the disk, under [stamp]. */
        fun of(index: SearchIndex, fileBytes: Long, stamp: String, fewerZooms: Boolean = false): ShardSummary {
            // The tokens are sorted, so a prefix not shared with the token before is a new one.
            fun each(f: (String) -> Unit) {
                var before = ""
                for (t in index.tokenList) {
                    for (n in 1..minOf(PREFIX, t.length)) if (!before.regionMatches(0, t, 0, n)) f(t.substring(0, n))
                    before = t
                }
            }
            var n = 0L
            each { n++ }
            val filter = LongArray(((n * BITS_PER_PREFIX + 63) / 64).toInt())
            each { p -> probe(p, filter.size * 64L) { filter[(it shr 6).toInt()] = filter[(it shr 6).toInt()] or (1L shl (it and 63).toInt()) } }
            return ShardSummary(index.source.fingerprint, stamp, fileBytes, index.entries.size, index.heapBytes, index.source.zooms, fewerZooms, filter)
        }

        /** Reads a summary written by [encode]; throws IllegalArgumentException on a bad, truncated or newer one. */
        fun decode(bytes: ByteArray): ShardSummary {
            require(bytes.size >= 9 && bytes.copyOfRange(0, 4).contentEquals(MAGIC)) { "not a shard summary" }
            require(ByteReader(bytes, bytes.size - 4).u32().toInt() == SearchIndex.fnv1a(bytes, bytes.size - 4)) { "shard summary checksum mismatch (truncated or corrupt)" }
            val r = ByteReader(bytes, 4)
            try {
                val version = r.u8()
                require(version == VERSION) { "shard summary version $version, expected $VERSION" }
                fun str() = r.bytes(r.varint().toInt()).decodeToString()
                return ShardSummary(str(), str(), r.u64(), r.varint().toInt(), r.u64(), fewerZooms = r.u8() != 0, zooms = List(r.u8()) { r.u8() }, filter = LongArray(r.varint().toInt()) { r.u64() })
            } catch (e: IllegalStateException) {
                throw IllegalArgumentException("corrupt shard summary: ${e.message}", e)
            }
        }

        /** Calls [f] with the [PROBES] bits of [prefix] in a filter of [bits]. */
        private inline fun probe(prefix: String, bits: Long, f: (Long) -> Unit) {
            var h = -0x340d631b7bdddcdbL // FNV-1a, 64 bits
            for (c in prefix) h = (h xor c.code.toLong()) * 0x100000001b3L
            h = h xor (h ushr 32)
            val step = (h ushr 17) or 1L
            for (i in 0 until PROBES) f(((h + i * step) and Long.MAX_VALUE) % bits)
        }
    }
}
