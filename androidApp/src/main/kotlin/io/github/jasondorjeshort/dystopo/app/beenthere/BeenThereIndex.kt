package io.github.jasondorjeshort.dystopo.app.beenthere

import io.github.jasondorjeshort.dystopo.app.beenthere.BeenThereStore.Entry
import io.github.jasondorjeshort.dystopo.app.storage.ReplaceFile
import io.github.jasondorjeshort.dystopo.pmtiles.MiniJson
import io.github.jasondorjeshort.dystopo.routing.BeenThere
import io.github.jasondorjeshort.dystopo.store.TrackSummary
import java.io.File

/**
 * T567: the summit index's entries and their [file], and the pass over them, without the app around it ([BeenThereStore] has
 * that): one pass or [load] at a time (the store's lock), [entries] read on any thread. [warn] is told what went wrong.
 */
internal class BeenThereIndex(
    val file: File, private val copy: (from: File, to: File) -> Unit = { from, to -> from.copyTo(to, overwrite = true) },
    private val warn: (String, Throwable?) -> Unit = { _, _ -> },
) {
    @Volatile var entries: Map<String, Entry> = emptyMap()
        private set
    /** The offline maps of the last pass, by name and size. */
    @Volatile var packsSig: String? = null
        private set

    /** Where [load] puts a file it cannot keep whole, once: a later one does not replace it. */
    val aside: File = File(file.absoluteFile.parentFile, file.name + ".bad")

    /**
     * Reads the file. What can be read of it is kept, an entry of another version ([BeenThere.VERSION]) or with a summit that cannot
     * be read to be matched once more; the summits of maps gone from the phone are nowhere else, so a file with anything
     * lost, or of another version, is first copied [aside].
     */
    fun load() {
        if (!file.isFile) return
        var whole = false
        try {
            whole = read(MiniJson.parseObject(file.readText(Charsets.UTF_8)))
        } catch (e: Exception) {
            warn("load failed", e)
        }
        owed = !whole && !aside.exists()
        if (owed) keepAside()
    }

    /** The file read is still to be copied [aside], and is not written over before. */
    private var owed = false

    /** Copies the file under another name first, so that a copy cut short is never taken for one. */
    private fun keepAside() {
        try {
            val part = File(aside.path + ReplaceFile.TMP_SUFFIX)
            copy(file, part)
            ReplaceFile.replace(part, aside)
            owed = false
            warn("the file is kept as ${aside.name}", null)
        } catch (e: Exception) {
            warn("the file could not be kept as ${aside.name}", e)
        }
    }

    /** Whether all of [m] was understood. */
    @Suppress("UNCHECKED_CAST")
    private fun read(m: Map<String, Any?>): Boolean {
        val same = (m["v"] as? Number)?.toInt() == BeenThere.VERSION
        var whole = same
        packsSig = m["packs"] as? String
        entries = (m["tracks"] as Map<String, Any?>? ?: emptyMap()).mapNotNull { (id, raw) ->
            runCatching {
                val e = Entry.fromJson(raw as Map<String, Any?>)
                val all = e.reaches.size == (raw["reaches"] as List<*>).size
                if (!all) whole = false
                id to if (same && all) e else Entry(e.sig, e.status, e.startMs, e.reaches)
            }.getOrElse { whole = false; null }
        }.toMap()
        return whole
    }

    fun save() {
        if (owed) keepAside()
        if (owed) return
        runCatching {
            val body = linkedMapOf(
                "v" to BeenThere.VERSION, "packs" to packsSig, "savedAt" to System.currentTimeMillis(),
                "tracks" to entries.mapValues { it.value.json() },
            )
            ReplaceFile.write(file, MiniJson.encode(body))
        }.onFailure { warn("save failed", it) }
    }

    class Pass(val todo: Int, val done: Int, val failed: Int, val stopped: Boolean)

    /**
     * One pass over [tracks], the phone's: the entry of one no longer there goes, and each out of date with [maps] and [areas]
     * ([BeenThereStore.outOfDate]; with [force] all, as if none had been) is made by [match], the newest first (null: the track went
     * meanwhile). Before each, [go] says whether to go on. Saved every [SAVE_EVERY] tracks and at the end, so a pass cut off, the app
     * killed too, goes on from there. [progress]: tracks done, of how many.
     */
    fun pass(
        tracks: List<TrackSummary>, packs: String, maps: String, areas: String, force: Boolean, go: () -> Boolean,
        progress: (done: Int, total: Int) -> Unit = { _, _ -> }, match: (TrackSummary) -> Entry?,
    ): Pass {
        val ids = tracks.map { it.id }.toSet()
        val next = LinkedHashMap((if (force) emptyMap() else entries).filterKeys { it in ids })
        val todo = tracks.filter { BeenThereStore.outOfDate(next[it.id], BeenThereStore.sigOf(it), maps, areas) }.sortedByDescending { it.createdAt }
        packsSig = packs
        var done = 0
        var failed = 0
        var stopped = false
        progress(0, todo.size)
        for (s in todo) {
            if (!go()) { stopped = true; break }
            try {
                val found = match(s) ?: continue
                next[s.id] = BeenThereStore.alignKeys(BeenThereStore.keepReached(found, next[s.id]), next.filterKeys { it != s.id }.values)
            } catch (e: Exception) { // one track that cannot be read keeps its entry and does not hold up the others
                failed++
                warn("a track was not matched", e)
                continue
            }
            done++
            entries = LinkedHashMap(next)
            progress(done, todo.size)
            if (done % SAVE_EVERY == 0) save()
        }
        entries = LinkedHashMap(next)
        save()
        return Pass(todo.size, done, failed, stopped)
    }

    companion object {
        /** Matched tracks between two saves of the file during a pass. */
        const val SAVE_EVERY = 10
    }
}
