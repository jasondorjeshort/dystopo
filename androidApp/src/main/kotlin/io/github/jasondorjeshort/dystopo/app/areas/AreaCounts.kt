package io.github.jasondorjeshort.dystopo.app.areas

import android.util.Log
import io.github.jasondorjeshort.dystopo.app.DystopoApp
import io.github.jasondorjeshort.dystopo.app.online.DirectSources
import io.github.jasondorjeshort.dystopo.app.online.OnlineService
import io.github.jasondorjeshort.dystopo.areas.BlockLayer
import io.github.jasondorjeshort.dystopo.packs.PackBounds

/**
 * T618: what was counted of each area, kept until something it was made from differs. [known] never counts: the list draws what is known and says of the
 * others that they are being counted. Three kinds of things make a count old:
 * - [Of.its]: what the area and its source are. The count is no longer of this area as it is, and nobody may show it.
 * - [Of.near]: what may change it and mostly does not. It is shown until the new one is there.
 * - [Of.changes]: the tiles on the phone; shown until then as well.
 * The last two change again and again while something is fetched or removed, for every area at once, so whoever looks all the time makes those counts anew
 * only so often ([CountPace]).
 */
internal class CountMemo<V> {
    /** What a count is made from, read before it begins. */
    data class Of(val its: List<Any?>, val near: List<Any?>, val changes: List<Any?>)

    /** Whether to count: [NOW]: nobody knows a count of the area as it is; [CHANGED]: there is one to show, and it may be old. */
    enum class Due { NO, CHANGED, NOW }

    private val kept = HashMap<String, Pair<Of, V>>()

    /** The last count of [id], if it may be shown of what [of] says. */
    @Synchronized
    fun known(id: String, of: Of): V? = kept[id]?.takeIf { it.first.its == of.its }?.second

    @Synchronized
    fun due(id: String, of: Of): Due {
        val was = kept[id]?.first ?: return Due.NOW
        return if (was.its != of.its) Due.NOW else if (was != of) Due.CHANGED else Due.NO
    }

    @Synchronized
    fun put(id: String, of: Of, value: V) {
        kept[id] = of to value
    }

    /** [value] is shown of [id] as it is now until it is counted, where nobody has yet. */
    @Synchronized
    fun until(id: String, of: Of, value: V) {
        if (due(id, of) == Due.NOW) kept[id] = of.copy(changes = emptyList()) to value
    }

    /** [put]s what [count] makes; [failed] where it throws, which is then what is known until the area is due again: not tried at every look. */
    fun count(id: String, of: Of, failed: (Throwable) -> V, count: () -> V) = put(id, of, runCatching(count).getOrElse(failed))

    /** Nothing is kept of an area that is not among [ids]. */
    @Synchronized
    fun keep(ids: Set<String>) {
        kept.keys.retainAll(ids)
    }
}

/** T618: how often work that is asked for again and again is done: after a round of it [REST] times as long passes before the next one. Times in ms. */
internal class CountPace(private val now: () -> Long = { System.nanoTime() / 1_000_000 }) {
    private var until = Long.MIN_VALUE

    fun may(): Boolean = now() >= until

    fun took(ms: Long) {
        until = now() + REST * ms
    }

    companion object {
        const val REST = 20
    }
}

/** T618: the counts that the rows of the areas kept as tiles are made of, for [offlineMapInputs]: on any thread but the UI's. */
internal object AreaCounts {
    /** [coverage]: [Areas.coverage]; [saved]: [Areas.savedShare] of an unfinished area; [standing]: [Areas.standing]; [failed]: the first two could not be counted. */
    class Count(val coverage: Map<String, Any?>, val saved: Double?, val standing: AreaStanding?, val failed: Boolean)

    private class Tiles(val coverage: Map<String, Any?>, val saved: Double?, val failed: Boolean = false)

    private val tiles = CountMemo<Tiles>()

    /** The list as the sheet had it last, for its next opening ([OfflineMapList.reopened]). */
    @Volatile var last: OfflineMapList.Inputs? = null

    /** For a debug route: every count waits this long first, so that a frame can show the list meanwhile. */
    @Volatile var holdMs = 0L

    /**
     * What a count of an area goes by besides its record. [public]: the source is the public one; [copies] and [held]: the names its tiles have now, and
     * all that the area may hold them by ([Areas.keyPrefixes]); [manifest]: its file's time and length; [maps]: the maps switched on, if one lies over the
     * area; [blocks] and [loose]: how often the tiles on the phone changed; [standing]: which one its share was made with ([Areas.coverage]).
     */
    data class From(
        val public: Boolean = false, val copies: List<List<String>> = emptyList(), val held: List<List<String>> = emptyList(), val manifest: Pair<Long, Long> = 0L to 0L, val maps: Int = 0,
        val round: Any? = null, val blocks: Long = 0, val loose: Long = 0, val standing: Int = 0,
    )

    fun of(r: Areas.Record, f: From) = CountMemo.Of(
        its = OfflineMapList.countedAs(r) + listOf(f.public, f.copies, f.manifest, f.maps), near = listOf(r.pinned, f.held, f.round), changes = listOf(f.blocks, f.loose, f.standing),
    )

    /** Whether the row of [r] says anything that is counted. */
    fun counts(r: Areas.Record): Boolean = r.pack == null && r.opaque == null

    /** A look at many areas at one moment: what they have in common is read once. It counts nothing but by [count]. */
    class Look {
        private val service = OnlineService.get(DystopoApp.instance)
        /** T242: while the index of the loose tiles is built nothing is counted, and the rows say so. */
        private val ready = service.cache.ready
        private val public = service.fetcher?.server == DirectSources.SERVER
        private val round = AreaLoop.round
        private val blocks = service.blocks.changes
        private val loose = if (ready) Areas.rowsOf(service.cache).changes else 0L
        private val copies = HashMap<Pair<String?, Boolean>, List<List<String>>>()
        private val maps = runCatching { DystopoApp.instance.tiles }.getOrNull()
        private val over = maps?.packs?.regions.orEmpty().flatMap { listOfNotNull(it.osmCoverage?.bounds, it.demCoverage?.bounds) }

        /** What is known of [r]; null while its row needs a count that nobody has finished. */
        fun known(r: Areas.Record): Count? {
            val standing = Areas.standingKnown(r)
            if (!standing.known) return null
            val t = (if (ready) tiles.known(r.id, of(r)) else Tiles(Areas.coverage(r), Areas.savedShare(r))) ?: return null
            return Count(t.coverage, t.saved, standing.standing, t.failed)
        }

        /** Those of [records] to count now, the smallest first: one very large area holds up no other. [changed]: also where there is a count to show that may be old. */
        fun due(records: List<Areas.Record>, changed: Boolean = true): List<Areas.Record> {
            if (!service.blocks.listed) return emptyList() // after a start: a count would wait for the listing
            val from = if (changed) CountMemo.Due.CHANGED else CountMemo.Due.NOW
            return records.filter { r -> counts(r) && (Areas.standingKnown(r).due >= from || ready && tiles.due(r.id, of(r)) >= from) }.sortedBy { it.tiles }
        }

        /** All of [r] is here. */
        fun finished(r: Areas.Record) {
            if (ready) tiles.until(r.id, of(r), Tiles(mapOf("share" to 1.0), null))
        }

        /** What of [r] its [standing][Areas.standing] does not say, counted and kept. */
        fun count(r: Areas.Record) {
            if (!ready) return
            val of = of(r)
            if (tiles.due(r.id, of) == CountMemo.Due.NO) return
            tiles.count(r.id, of, failed = {
                Log.w(Areas.TAG, "what is here of ${r.id} could not be counted", it)
                Tiles(linkedMapOf("share" to null, "why" to "could not be counted"), null, failed = true)
            }) {
                Tiles(Areas.coverage(r), if (!r.isWhole && r.raise == null && !Areas.peakNames(r)) Areas.savedShare(r) else null) // T573b
            }
        }

        private fun copies(source: String?, held: Boolean) = copies.getOrPut(source to held) { BlockLayer.entries.map { Areas.keyPrefixes(it.route, source, held) } }

        private fun of(r: Areas.Record): CountMemo.Of {
            val file = Areas.manifestFile(r.id)
            val b = r.area.bounds
            val under = over.any { it.minLon < b.maxLon && b.minLon < it.maxLon && it.minLat < b.maxLat && b.minLat < it.maxLat }
            return of(r, From(
                public, copies(r.source, held = false), copies(r.source, held = true), file.lastModified() to file.length(), if (under) System.identityHashCode(maps) else 0,
                round, blocks, loose, System.identityHashCode(Areas.standingKnown(r).standing),
            ))
        }
    }

    private val one = Any()

    /** Counts what is due of [r]: one at a time, so that whoever asks for the same meanwhile finds it done (the list and the outlines, as the sheet opens). */
    fun count(r: Areas.Record) = synchronized(one) {
        val t0 = System.nanoTime()
        if (holdMs > 0) Thread.sleep(holdMs)
        val t1 = System.nanoTime()
        Areas.standing(r)
        Look().count(r) // as things are now: others were counted since they were looked at
        SheetTimes.counting(System.nanoTime() - t1, held = t1 - t0)
    }

    /**
     * A pass finished [r], as it is recorded now, and counted [standing] last: its row goes from "Downloading" to its end by that, for the seconds that the
     * count of a large area takes. The count is made all the same, in the paced round.
     */
    fun finished(r: Areas.Record, standing: AreaStanding) {
        if (!counts(r) || standing.lacking > 0 || standing.newer > 0) return
        runCatching {
            Areas.finished(r, standing)
            Look().finished(r)
        }.onFailure { Log.w(Areas.TAG, "the end of ${r.id} is not shown before its count", it) }
    }

    /** Everything due of [records], waited for. */
    fun countAll(records: List<Areas.Record>) {
        OnlineService.get(DystopoApp.instance).blocks.warm()
        Look().due(records).forEach(::count)
    }

    /** As after a start of the app: for a debug route. */
    fun forget() {
        tiles.keep(emptySet())
        squares = emptyMap()
        last = null
    }

    fun keep(records: List<Areas.Record>) = tiles.keep(records.mapTo(HashSet()) { it.id })

    @Volatile private var squares: Map<String, Pair<AreaStanding, List<PackBounds>>> = emptyMap()

    /** [heldOf], each area's kept as long as its standing: it walks the blocks of the area. */
    fun squaresOf(i: OfflineMapList.Inputs): Map<String, List<PackBounds>> {
        val was = squares
        val new = i.standings.filterValues { it.heldBack > 0 }.mapValues { (id, s) -> was[id]?.takeIf { it.first === s } ?: (s to heldOf(i.copy(standings = mapOf(id to s))).getValue(id)) }
        squares = new
        return new.mapValues { it.value.second }
    }
}
