package io.github.jasondorjeshort.dystopo.app.search

import io.github.jasondorjeshort.dystopo.app.storage.ReplaceFile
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
 * index, with no stamp, so its tiles are read once and nothing is built. All of it is derived data: a file that does not read is
 * deleted, and built again. Thread-safe; never on the UI's thread.
 */
class ShardStore(val dir: File, private val rename: (File, File) -> Unit = ReplaceFile::atomicRename) {
    /** The summaries read so far, replaced whole at each change: the UI's thread may look, and waits for nothing. */
    @Volatile var shards: Map<ShardKey, ShardSummary> = emptyMap()
        private set
    private var loaded = false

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
        val idx = decode(key) ?: return null
        return ShardSummary.of(idx, index(key).length(), "").also { runCatching { save(key, it) } }
    }

    private fun decode(key: ShardKey): SearchIndex? = try {
        SearchIndex.decode(index(key).readBytes())
    } catch (e: IllegalArgumentException) {
        remove(key)
        null
    } catch (e: IOException) {
        null
    }

    private fun save(key: ShardKey, sum: ShardSummary) {
        val f = summary(key)
        val tmp = File(dir, f.name + ReplaceFile.TMP_SUFFIX)
        tmp.writeBytes(sum.encode())
        ReplaceFile.replace(tmp, f, rename)
    }

    /** Every shard there is. */
    @Synchronized
    fun all(): Map<ShardKey, ShardSummary> { load(); return shards }

    @Synchronized
    operator fun get(key: ShardKey): ShardSummary? { load(); return shards[key] }

    /** Reads [key]'s index; null when it is not there or does not read (the shard is then gone, and built again). */
    fun read(key: ShardKey): SearchIndex? {
        val sum = get(key) ?: return null
        val idx = decode(key)
        synchronized(this) {
            if (shards[key] !== sum) return idx // another was put there meanwhile
            if (idx == null) shards = shards - key
            else if (idx.source.fingerprint != sum.key) shards = shards + (key to ShardSummary.of(idx, index(key).length(), "")) // the one named could not be saved
        }
        return idx
    }

    /** Puts [idx] in place as [key]'s index, built under [stamp]. Its places are known from here on also when an [IOException] says that it could not be saved. */
    @Synchronized
    fun put(key: ShardKey, idx: SearchIndex, stamp: String, fewerZooms: Boolean): ShardSummary {
        load()
        val bytes = idx.encode()
        val sum = ShardSummary.of(idx, bytes.size.toLong(), stamp, fewerZooms)
        shards = shards + (key to sum)
        dir.mkdirs()
        val f = index(key)
        val tmp = File(dir, f.name + ReplaceFile.TMP_SUFFIX)
        tmp.writeBytes(bytes)
        summary(key).delete()
        ReplaceFile.replace(tmp, f, rename)
        save(key, sum)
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

    /** The index [name], from here or by [load]; [query] numbers who asks. [alone]: kept also when it is over the [limit] by itself, and then nothing beside it. */
    fun get(name: String, query: Long, alone: Boolean = false, load: () -> SearchIndex?): SearchIndex? {
        synchronized(this) { held[name]?.let { it.query = query; return it.index } }
        val idx = load() ?: return null
        reads++
        put(name, idx, query, alone)
        return idx
    }

    @Synchronized
    fun put(name: String, index: SearchIndex, query: Long = 0, alone: Boolean = false) {
        drop(name)
        val weight = index.heapBytes
        if (alone && weight > limit) clear()
        var free = limit - bytes
        val out = ArrayList<String>()
        for ((n, h) in held) { if (free >= weight) break; if (h.weight <= limit && (query == 0L || h.query != query)) { out += n; free += h.weight } }
        if (free < weight && !(alone && held.isEmpty())) return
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
