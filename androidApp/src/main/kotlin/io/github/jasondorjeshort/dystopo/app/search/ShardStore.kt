package io.github.jasondorjeshort.dystopo.app.search

import io.github.jasondorjeshort.dystopo.app.storage.ReplaceFile
import io.github.jasondorjeshort.dystopo.search.ByteFeed
import io.github.jasondorjeshort.dystopo.search.SearchIndex
import io.github.jasondorjeshort.dystopo.search.ShardKey
import io.github.jasondorjeshort.dystopo.search.ShardSummary
import java.io.File
import java.io.IOException

/**
 * T580 (ADR 0089 item 11): the search shards on storage, `files/search/shards/`: a shard's index `<z>-<x>-<y>-search.idx`
 * ([ShardKey.fileName], what it was built from as its fingerprint) and its summary beside it (`.sum`, [ShardSummary]). All
 * summaries are read at the first use and stay in memory, a few KB each; an index is read when a query needs it ([IndexCache]).
 *
 * A new index: the old summary is deleted, the index put in place by [ReplaceFile], then its summary. Killed at any moment, each
 * shard has the old index or the new one, whole, and a summary only of the one that is there; a missing one is made again from the
 * index, with no stamp, so its tiles are read once and nothing is built. What is known here is what is on the storage: a write that
 * failed (no space) leaves the old index and its summary, in memory too. All of it is derived data: a file that is damaged is
 * deleted, and [lost] is told, to have it built again. Thread-safe; never on the UI's thread.
 */
class ShardStore(val dir: File, private val rename: (File, File) -> Unit = ReplaceFile::atomicRename, private val lost: (ShardKey) -> Unit = {}) {
    /** The summaries read so far, replaced whole at each change: the UI's thread may look, and waits for nothing. */
    @Volatile var shards: Map<ShardKey, ShardSummary> = emptyMap()
        private set
    private var loaded = false

    /** Debug, tests: every write fails as on a full storage. */
    @Volatile var noSpace = false

    private fun index(k: ShardKey) = File(dir, k.fileName)
    private fun summary(k: ShardKey) = File(dir, k.fileName.removeSuffix(SearchIndex.SUFFIX) + ShardSummary.SUFFIX)

    private fun load() {
        if (loaded) return
        val names = dir.list().orEmpty().toSet()
        val sums = HashMap<ShardKey, ShardSummary>()
        for (n in names) {
            if (n.endsWith(ReplaceFile.TMP_SUFFIX)) { File(dir, n).delete(); continue }
            if (n.endsWith(ShardSummary.SUFFIX) && n.removeSuffix(ShardSummary.SUFFIX) + SearchIndex.SUFFIX !in names) { File(dir, n).delete(); continue }
            val key = ShardKey.parse(n) ?: continue
            val sum = runCatching { ShardSummary.decode(summary(key).readBytes()) }.getOrNull()?.takeIf { it.fileBytes == index(key).length() } ?: again(key) ?: continue
            sums[key] = sum
        }
        shards = sums
        loaded = true
    }

    /** [key]'s summary made from its index, which is deleted when it does not read. */
    private fun again(key: ShardKey): ShardSummary? {
        val idx = try { decode(key) } catch (e: IllegalArgumentException) { null.also { remove(key) } } ?: return null
        return ShardSummary.of(idx, index(key).length(), "").also { runCatching { save(key, it) } }
    }

    /** Null when the file does not open; throws IllegalArgumentException when it is damaged. */
    private fun decode(key: ShardKey): SearchIndex? = try { SearchIndex.decode(index(key).readBytes()) } catch (e: IOException) { null }

    private fun save(key: ShardKey, sum: ShardSummary) = write(summary(key), sum.encode())

    /** Puts [bytes] in place as [f]; [before] runs when they are written and not yet in place. */
    private fun write(f: File, bytes: ByteArray, before: () -> Unit = {}) {
        val tmp = File(dir, f.name + ReplaceFile.TMP_SUFFIX)
        try {
            if (noSpace) { tmp.writeBytes(bytes.copyOf(bytes.size / 2)); throw IOException("no space left (debug)") }
            tmp.writeBytes(bytes)
            before()
            ReplaceFile.replace(tmp, f, rename)
        } catch (e: IOException) {
            tmp.delete() // a part of it would keep the storage full
            throw e
        }
    }

    /** [key]'s index is on the storage as its summary says. */
    fun saved(key: ShardKey): Boolean = get(key)?.let { index(key).length() == it.fileBytes } == true

    /** Every shard there is. */
    @Synchronized
    fun all(): Map<ShardKey, ShardSummary> { load(); return shards }

    @Synchronized
    operator fun get(key: ShardKey): ShardSummary? { load(); return shards[key] }

    /** Reads [key]'s index; null when it does not open, or is damaged (the shard is then gone, and [lost]). */
    fun read(key: ShardKey): SearchIndex? {
        val sum = get(key) ?: return null
        return try { decode(key) } catch (e: IllegalArgumentException) { null.also { gone(key, sum) } }
    }

    /**
     * Lends [key]'s file to [ask] ([PlaceFinder.lend]); one that is damaged is gone, and [lost]. A new index put in its place between
     * the two times it is read through gives fewer hits, or none, to that one query; the next has them.
     */
    fun scan(key: ShardKey, ask: (open: () -> ByteFeed) -> SearchIndex?): SearchIndex? {
        val sum = get(key) ?: return null
        return try { PlaceFinder.lend(index(key), ask) } catch (e: IllegalArgumentException) { null.also { gone(key, sum) } }
    }

    private fun gone(key: ShardKey, sum: ShardSummary) {
        synchronized(this) {
            if (shards[key] !== sum) return // another was put there meanwhile
            remove(key)
        }
        lost(key)
    }

    /** Puts [idx] in place as [key]'s index, built under [stamp]. An [IOException]: it could not be saved, and what was there is still there. */
    @Synchronized
    fun put(key: ShardKey, idx: SearchIndex, stamp: String, fewerZooms: Boolean): ShardSummary {
        load()
        val bytes = idx.encode()
        val sum = ShardSummary.of(idx, bytes.size.toLong(), stamp, fewerZooms)
        dir.mkdirs()
        write(index(key), bytes) { summary(key).delete() }
        shards = shards + (key to sum)
        try { save(key, sum) } catch (e: IOException) { return sum } // made again at the next start, and its tiles read once
        return sum
    }

    /** [key]'s index is what [stamp] names too: nothing is built. */
    @Synchronized
    fun stamp(key: ShardKey, stamp: String) {
        val sum = get(key)?.stamped(stamp) ?: return
        shards = shards + (key to sum)
        runCatching { save(key, sum) } // else its tiles are read once more
    }

    @Synchronized
    fun remove(key: ShardKey) {
        shards = shards - key
        summary(key).delete()
        index(key).delete()
    }

    /** The files' bytes, for the storage row. */
    fun bytes(): Long = dir.listFiles().orEmpty().sumOf { it.length() }

    companion object {
        /** In the app's files folder. */
        const val DIR = "search/shards"
    }
}

/**
 * T580: the search indexes in memory, at most [limit] bytes together ([SearchIndex.heapBytes]), the one used longest ago leaving
 * first. One a query has used stays until the query is over, or a query over more than fits would read each of them again at every
 * letter: what does not fit then is read, asked and let go. Thread-safe.
 */
class IndexCache(val limit: Long) {
    private class Held(val index: SearchIndex, val weight: Long, var query: Long)

    private val held = LinkedHashMap<String, Held>(16, 0.75f, true)

    /** The bytes held. */
    @get:Synchronized
    var bytes = 0L
        private set

    @get:Synchronized
    val count: Int get() = held.size

    /** Indexes read from the storage since the start. */
    @Volatile var reads = 0L
        private set

    @Synchronized
    fun has(name: String): Boolean = name in held

    /** The index [name], from here or by [load]; [query] numbers who asks. */
    fun get(name: String, query: Long, load: () -> SearchIndex?): SearchIndex? {
        synchronized(this) { held[name]?.let { it.query = query; return it.index } }
        val idx = load() ?: return null
        reads++
        put(name, idx, query)
        return idx
    }

    @Synchronized
    fun put(name: String, index: SearchIndex, query: Long = 0) {
        drop(name)
        val weight = index.heapBytes
        var free = limit - bytes
        val out = ArrayList<String>()
        for ((n, h) in held) { if (free >= weight) break; if (query == 0L || h.query != query) { out += n; free += h.weight } }
        if (free < weight) return
        out.forEach(::drop)
        held[name] = Held(index, weight, query)
        bytes += weight
    }

    @Synchronized
    fun drop(name: String) { held.remove(name)?.let { bytes -= it.weight } }

    /** Lets every index go; returns their bytes. */
    @Synchronized
    fun clear(): Long = bytes.also { held.clear(); bytes = 0 }
}
