package io.github.jasondorjeshort.dystopo.app.search

import io.github.jasondorjeshort.dystopo.packs.PackPrecedence
import io.github.jasondorjeshort.dystopo.search.ByteFeed
import io.github.jasondorjeshort.dystopo.search.MultiPackSearch
import io.github.jasondorjeshort.dystopo.search.PlaceKind
import io.github.jasondorjeshort.dystopo.search.SearchIndex
import io.github.jasondorjeshort.dystopo.search.SearchIndexScan
import io.github.jasondorjeshort.dystopo.search.ShardKey
import io.github.jasondorjeshort.dystopo.search.ShardSummary
import java.io.File
import java.io.IOException
import java.io.InputStream

/**
 * T580: one query over the index files of the phone, whatever each is of. One that its summary lets answer is taken from [cache], or
 * read into it when the heap has room for it ([spare], bytes); with no room, or for one over the cache's limit, its file is read
 * through for the query and nothing of it is kept ([SearchIndexScan]). So the memory never keeps an index from answering, only the
 * time does: after [limitMs] no further file is begun, one being read through is left where it is, with what it gave by then, and the
 * list is said to be cut short. [clock] in ms. Any thread but the UI's.
 */
class PlaceFinder(private val cache: IndexCache, private val spare: () -> Long, private val clock: () -> Long, private val limitMs: Long) {
    /**
     * An index file: [pack] names its hits, [name] it in the cache, [summary] tells what may be in it (null: not known), [weight] is
     * about the heap that reading it takes, [read] reads it whole and [scan] lends its file; both null when it cannot be read.
     */
    class Held(
        val pack: String, val name: String, val summary: () -> ShardSummary?, val weight: Long, val read: () -> SearchIndex?, val scan: (ask: (open: () -> ByteFeed) -> SearchIndex?) -> SearchIndex?,
    )

    private var number = 0L

    /**
     * What [query] names in the indexes [held] gives, the nearest first, and in the second list, asked and listed last. The time
     * counts from when [held] has given them: a start reads every shard's summary first. [stop]: nobody waits for the answer any more.
     */
    fun find(
        query: String, lat: Double?, lon: Double?, limit: Int, kinds: Set<PlaceKind>?, stop: () -> Boolean, held: () -> Pair<List<Held>, List<Held>>,
    ): MultiPackSearch.Found {
        val (first, last) = held()
        val t0 = clock()
        val mine = synchronized(this) { ++number }
        val scanned = HashMap<String, SearchIndex>()
        var left = false
        fun over() = stop() || clock() - t0 > limitMs
        fun source(h: Held) = MultiPackSearch.Source(h.pack, { t, fuzzy -> h.summary()?.may(t, fuzzy) ?: true }, { cache.has(h.name) || h.name in scanned }) {
            scanned[h.name]
                ?: cache.get(h.name, mine) { if ((h.summary()?.weight ?: 0L) <= cache.limit && h.weight <= spare()) h.read() else null }
                ?: h.scan { open -> SearchIndexScan.find(query, lat, lon, limit, kinds, { stop().also { if (it) left = true } }, open) }?.also { scanned[h.name] = it }
        }
        val found = MultiPackSearch.search(first.map(::source), query, lat, lon, limit, kinds, last.map(::source), ::over)
        return MultiPackSearch.Found(found.hits, found.cutShort || left)
    }

    companion object {
        /** Lends [file] to [ask], which may read it from its start as often as it asks; null when it cannot be read. Throws IllegalArgumentException for a damaged one. */
        fun <T> lend(file: File, ask: (open: () -> ByteFeed) -> T?): T? {
            val opened = ArrayList<InputStream>()
            return try {
                ask { file.inputStream().also { opened += it }.let { s -> ByteFeed { s.read(it) } } }
            } catch (e: IOException) {
                null
            } finally {
                opened.forEach { runCatching { it.close() } }
            }
        }
    }
}

/**
 * T580: what the search box has asked, so that it asks once: its text again only when the last answer is another text's, was given
 * from another place ([MOVED_KM]) or before the indexes changed ([asked]'s `state`), and [MORE] times when it was cut short: each
 * time finds more of the indexes in memory. A question under way is left to its end unless
 * the text changes: a build changes the indexes every few seconds, and a map that follows the phone moves all the time. Nothing is
 * asked while the app is off the screen (ADR 0071). The UI's thread. Pure.
 */
class BoxAsk {
    class Question(val text: String, val lat: Double?, val lon: Double?, val state: Any?)

    private var pending: Question? = null
    private var last: Question? = null
    private var more = 0

    fun due(text: String, lat: Double?, lon: Double?, state: Any?, visible: Boolean): Boolean {
        if (!visible || text.isEmpty()) return false
        pending?.let { return it.text != text }
        val l = last ?: return true
        if (l.text != text || l.state != state || more > 0) return true
        if (l.lat == null || l.lon == null || lat == null || lon == null) return l.lat != lat || l.lon != lon
        return SearchIndex.distanceKm(l.lat, l.lon, lat, lon) > MOVED_KM
    }

    fun asked(text: String, lat: Double?, lon: Double?, state: Any?): Question = Question(text, lat, lon, state).also { pending = it }

    /** [q] is over, [answered] or not (then it is asked again), [cutShort] when more may match; true when it is the one the box waits for. */
    fun over(q: Question, answered: Boolean, cutShort: Boolean = false): Boolean {
        if (pending !== q) return false
        pending = null
        val again = last.let { it != null && it.text == q.text && it.state == q.state }
        more = if (!answered || !cutShort) 0 else if (again) maxOf(0, more - 1) else MORE
        last = q.takeIf { answered }
        return true
    }

    /** The box was cleared. */
    fun forget() { pending = null; last = null; more = 0 }

    companion object {
        const val MOVED_KM = 0.1
        const val MORE = 3
    }
}

/** T580: the rules of when search's shards are looked at again, and which files go. Pure over their arguments. */
object ShardRules {
    /**
     * Whether a use begins a run. [asked]: somebody asked for one (a map deleted, a damaged shard, a debug route). [other]: the open
     * maps or the areas are not those of the last run, [running] or over: one more then. [known]: there was a run. [since] ms ago the
     * last one ended, which took [tookMs]. [missing]: it failed, or a shard with no index at all was refused. [lacking]: a shard was
     * refused or failed, or has fewer zooms than its tiles for want of memory: a run every ten minutes of use for as long as it does,
     * which looks and asks for the memory, and builds only with more of it. [changed]: what the phone holds changed since.
     */
    fun due(asked: Boolean, other: Boolean, running: Boolean, known: Boolean, since: Long, tookMs: Long, missing: Boolean, lacking: Boolean, changed: Boolean): Boolean = when {
        asked -> true
        known && other -> true
        running -> false
        !known -> true
        missing && since >= PlaceSearch.REFUSED_RETRY_MS -> true
        lacking && since >= PlaceSearch.REFUSED_RECHECK_MS -> true
        else -> changed && since >= maxOf(PlaceSearch.RECHECK_MS, 10 * tookMs)
    }

    /**
     * Whether the index file [file] that holder [id] had before the shards may go: there are shards over its ground, each up to date
     * ([current]), read at all its zooms, and on the storage; and each place in the file lies where the holder has tiles now, or the
     * holder has other tiles than those the file was built from: an area made smaller, say, whose places outside it are no longer held.
     * [changed] tells that by the file's fingerprint, and is asked only then. A file that is damaged goes too. One whose holder has no
     * tile at all stays: tiles that cannot be read for the moment look the same.
     */
    fun retires(id: String, file: File, look: PickedPlaces.Look, current: Set<ShardKey>, store: ShardStore, changed: (was: String) -> Boolean): Boolean {
        val keys = look.holders[id].orEmpty()
        if (keys.isEmpty() || !keys.all { it in current && store[it]?.fewerZooms == false && store.saved(it) }) return false
        val was = try {
            PlaceFinder.lend(file) { open ->
                var all = true
                SearchIndexScan.forEachPlace(open) { look.covers(id, it.lat, it.lon, it.minZoom).also { ok -> all = ok } }
                if (all) COVERED else SearchIndexScan.source(open).fingerprint
            } ?: return false
        } catch (e: IllegalArgumentException) {
            return true
        }
        return was == COVERED || changed(was) && was == COVERED
    }

    private const val COVERED = ""

    /** Those of the shards [there] that nothing planned lies over and no box of [boxes] (west, south, east, north) touches; none while the boxes are not known. */
    fun orphans(there: Set<ShardKey>, planned: Set<ShardKey>, boxes: () -> List<DoubleArray>?): List<ShardKey> {
        val left = there.filter { k -> planned.none { it.meets(k) } }
        if (left.isEmpty()) return left
        val b = boxes() ?: return emptyList()
        return left.filter { k -> if (k.overview) b.isEmpty() else PackPrecedence.tileBounds(k.z, k.x, k.y).let { t -> b.none { it[0] <= t.maxLon && t.minLon <= it[2] && it[1] <= t.maxLat && t.minLat <= it[3] } } }
    }
}
