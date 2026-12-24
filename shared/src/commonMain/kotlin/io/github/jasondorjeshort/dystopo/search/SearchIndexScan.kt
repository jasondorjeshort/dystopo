package io.github.jasondorjeshort.dystopo.search

/** A file read from its start on: fills the array and returns how many bytes it gave, 0 or less at the end. */
fun interface ByteFeed {
    fun read(into: ByteArray): Int
}

/**
 * T580: a query over a search index file ([SearchIndex]'s format) that never holds the index, for one that the free memory has no
 * room for. The file is read twice, [CHUNK] bytes at a time: once for the words, which come after the places, and once for the
 * places those words name. In memory are a bit a place for each word asked, and the places found, thinned to the best at every
 * [BATCH]. So a hundred thousand places cost some tens of KB, where the index read whole costs about seven times its file.
 * A large file takes its time at every letter typed, so who asks may stop it: that is looked at before every chunk.
 */
object SearchIndexScan {
    private const val CHUNK = 64 * 1024
    private const val BATCH = 2_000

    /**
     * A small index of the best [limit] places or more that [query] names in the file [open] reads from its start: asked the same
     * query it gives the hits the whole index would. Once [stop] says so no more is read: null while the words were read, else the
     * places found by then. Throws IllegalArgumentException for a file that is damaged or of another version.
     */
    fun find(query: String, lat: Double?, lon: Double?, limit: Int, kinds: Set<PlaceKind>? = null, stop: () -> Boolean = { false }, open: () -> ByteFeed): SearchIndex? = try {
        val tokens = TextFold.tokens(query).distinct()
        val words = Reader(open(), stop)
        val head = Head(words)
        val wanted = matching(words, head, tokens)
        places(Reader(open(), stop), head, wanted) { some -> SearchIndex.of(some, head.source).search(query, lat, lon, limit, kinds).map { it.entry } }
    } catch (e: Stopped) {
        null
    } catch (e: IllegalStateException) {
        throw IllegalArgumentException("corrupt search index: ${e.message}", e)
    }

    /** Whoever asked wants no more of the file. */
    private class Stopped : RuntimeException()

    private class Head(r: Reader) {
        val version: Int
        val source: SearchSource
        val places: Int

        init {
            require(r.u8() == 0x44 && r.u8() == 0x59 && r.u8() == 0x53 && r.u8() == 0x49) { "not a search index" }
            version = r.u8()
            require(version in SearchIndex.MIN_VERSION..SearchIndex.VERSION) { "search index version $version" }
            source = SearchSource(r.str(), r.str(), List(r.u8()) { r.u8() }, r.u64())
            places = r.count()
        }
    }

    /** The places that have a word for each of [tokens], a bit each; the file's checksum is read with them. */
    private fun matching(r: Reader, head: Head, tokens: List<String>): LongArray {
        repeat(head.places) {
            r.skip(r.count()); r.skip(r.count()); r.skip(1 + 4 + 4 + 1 + 1); r.varint()
            if (head.version >= 2 && r.u8() != 0) repeat(4) { r.varint() }
        }
        val size = (head.places + 63) / 64
        val typed = tokens.map { LongArray(size) }
        val near = tokens.map { LongArray(size) }
        var word = ""
        repeat(r.count()) {
            val shared = r.count()
            require(shared <= word.length) { "bad token prefix" }
            word = word.substring(0, shared) + r.str()
            val into = tokens.indices.mapNotNull { t ->
                if (word.startsWith(tokens[t])) typed[t] else if (SearchIndex.oneOff(tokens[t], word)) near[t] else null
            }
            var id = 0
            repeat(r.count()) {
                id += r.count()
                require(id in 0 until head.places) { "posting out of range" }
                for (b in into) b[id shr 6] = b[id shr 6] or (1L shl (id and 63))
            }
        }
        val sum = r.hash
        require(r.u32() == sum) { "search index checksum mismatch (truncated or corrupt)" }
        val each = tokens.indices.map { t -> if (typed[t].any { it != 0L }) typed[t] else near[t] }
        return if (each.isEmpty()) LongArray(size) else each.reduce { a, b -> LongArray(size) { a[it] and b[it] } }
    }

    private fun places(r: Reader, head: Head, wanted: LongArray, best: (List<SearchEntry>) -> List<SearchEntry>): SearchIndex {
        var kept: MutableList<SearchEntry> = ArrayList()
        try {
            require(Head(r).places == head.places) { "the file changed" }
            repeat(head.places) { id ->
                if (wanted[id shr 6] and (1L shl (id and 63)) != 0L) {
                    kept.add(entry(r, head.version))
                    if (kept.size >= BATCH) kept = best(kept).toMutableList()
                } else {
                    r.skip(r.count()); r.skip(r.count()); r.skip(1 + 4 + 4 + 1 + 1); r.varint()
                    if (head.version >= 2 && r.u8() != 0) repeat(4) { r.varint() }
                }
            }
        } catch (e: Stopped) {
            // what was found by now is the answer
        }
        return SearchIndex.of(kept, head.source)
    }

    /** What the file [open] reads was built from. */
    fun source(open: () -> ByteFeed): SearchSource = try {
        Head(Reader(open())).source
    } catch (e: IllegalStateException) {
        throw IllegalArgumentException("corrupt search index: ${e.message}", e)
    }

    /** Gives [each] every place of the file [open] reads, one at a time; false from it ends the reading. */
    fun forEachPlace(open: () -> ByteFeed, each: (SearchEntry) -> Boolean) {
        try {
            val r = Reader(open())
            val head = Head(r)
            for (i in 0 until head.places) if (!each(entry(r, head.version))) return
        } catch (e: IllegalStateException) {
            throw IllegalArgumentException("corrupt search index: ${e.message}", e)
        }
    }

    private fun entry(r: Reader, version: Int): SearchEntry = SearchIndex.readEntry(version, r::str, r::u8, { r.u32() }, r::varint)

    /** Reads [feed] by the chunk, and throws [Stopped] in place of the next one once [stop] says so. */
    private class Reader(private val feed: ByteFeed, private val stop: () -> Boolean = { false }) {
        private val buf = ByteArray(CHUNK)
        private var at = 0
        private var end = 0

        /** FNV-1a of every byte read so far, as [SearchIndex.fnv1a]. */
        var hash = 0x811C9DC5.toInt()
            private set

        fun u8(): Int {
            if (at == end) {
                if (end == 0 && stop()) throw Stopped()
                end = feed.read(buf)
                at = 0
                check(end > 0) { "unexpected end of data" }
            }
            val b = buf[at++].toInt() and 0xFF
            hash = (hash xor b) * 0x01000193
            return b
        }

        fun u32(): Int { var v = 0; for (i in 0 until 4) v = v or (u8() shl (8 * i)); return v }
        fun u64(): Long { var v = 0L; for (i in 0 until 8) v = v or (u8().toLong() shl (8 * i)); return v }

        fun varint(): Long {
            var v = 0L
            var shift = 0
            while (true) {
                val b = u8()
                v = v or ((b and 0x7F).toLong() shl shift)
                if (b and 0x80 == 0) return v
                shift += 7
                check(shift < 64) { "varint too long" }
            }
        }

        fun count(): Int = varint().let { require(it in 0..Int.MAX_VALUE.toLong()) { "bad count $it" }; it.toInt() }
        fun skip(n: Int) { repeat(n) { u8() } }

        fun str(): String {
            val n = count()
            require(n <= MAX_TEXT) { "a text of $n bytes" }
            return ByteArray(n) { u8().toByte() }.decodeToString()
        }
    }

    /** No text of an index is as long: a damaged length takes no memory. */
    private const val MAX_TEXT = 1 shl 20
}
