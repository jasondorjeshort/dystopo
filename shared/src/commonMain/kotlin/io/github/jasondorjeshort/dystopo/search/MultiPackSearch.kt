package io.github.jasondorjeshort.dystopo.search

/** A hit and the pack whose index found it. */
data class PackHit(val pack: String, val hit: SearchHit) {
    fun json(): Map<String, Any?> = hit.json() + ("pack" to pack)
}

/**
 * Search across several packs' indexes at once (T41): each index is queried with the same centre, the
 * hits are merged by score, and a place two overlapping packs both hold (same folded name and kind,
 * within [DUPLICATE_KM]) is listed once, from the pack that scored it higher.
 *
 * T460 (proposal 0081's merge, as adopted): the indexes may be a holding's search shards ([SearchShards]), a thousand of
 * them, so the search runs in two passes. The first asks every index for exact and prefix matches only
 * ([SearchIndex.search] with `fuzzy` false: one binary search a query token an index); the one-typo pass runs only when no
 * index matched as typed, so an index that does not hold the name never walks its tokens on every keystroke. A pack where
 * the query matches nothing still never floods the list with near misses when another matches as typed.
 *
 * T460 (border exactness): a line or a polygon a shard border cuts is one entry in each shard, each placed at its own
 * part's middle. Two entries from different indexes with the same folded name and merge family ([SearchIndex.family]),
 * both with a box ([SearchEntry.box], index version 2), are one place when their boxes lie within the builder's link
 * distance of line pieces ([SearchIndexBuilder.spreadLinkKm] at the coarser of the two indexes' deepest zooms). This also
 * lists once a river two adjacent areas both hold. T580: a lake named by a line has the box of what was seen of the line, and is
 * one place only where the boxes touch: a tile sees the line one tile past its edge, so two parts of one lake do.
 */
object MultiPackSearch {
    const val DUPLICATE_KM = 1.0

    /**
     * T580: an index that may not be in memory: [may] tells cheaply whether it can have a place for the query's words
     * ([ShardSummary.may]), [index] reads it (null when it cannot be read), [inMemory] whether that costs nothing.
     */
    class Source(
        val pack: String, val may: (tokens: List<String>, fuzzy: Boolean) -> Boolean = { _, _ -> true }, val inMemory: () -> Boolean = { true }, val index: () -> SearchIndex?,
    )

    /** What was found, best first; [cutShort]: an index that may have more was not read, the time being up. */
    class Found(val hits: List<PackHit>, val cutShort: Boolean)

    fun search(
        indexes: List<Pair<String, SearchIndex>>,
        query: String,
        lat: Double? = null,
        lon: Double? = null,
        limit: Int = 20,
        kinds: Set<PlaceKind>? = null,
    ): List<PackHit> = search(indexes.map { (pack, idx) -> Source(pack) { idx } }, query, lat, lon, limit, kinds).hits

    /**
     * T580: [sources] in their order (the nearest first, so that a list cut short has the nearest places), one at a time, so that no
     * more than one need be in memory. [last] (the map viewed earlier) come after every hit of [sources], but a place matched as
     * typed there before one a letter off here. Once [stop] says so only what is in memory is asked.
     */
    fun search(
        sources: List<Source>, query: String, lat: Double?, lon: Double?, limit: Int, kinds: Set<PlaceKind>? = null, last: List<Source> = emptyList(), stop: () -> Boolean = { false },
    ): Found {
        val words = SearchIndex.Words(query)
        val tokens = words.tokens
        if (limit <= 0 || tokens.isEmpty()) return Found(emptyList(), false)
        val deepest = HashMap<String, Int>()
        var cutShort = false
        fun pass(from: List<Source>, fuzzy: Boolean): List<PackHit> {
            val hits = ArrayList<PackHit>()
            for (s in from) {
                if (!s.may(tokens, fuzzy)) continue
                if (!s.inMemory() && stop()) { cutShort = true; continue }
                val idx = s.index() ?: continue
                deepest[s.pack] = minOf(deepest[s.pack] ?: Int.MAX_VALUE, idx.source.zooms.maxOrNull() ?: DEFAULT_ZOOM)
                // Ask each index for the full limit: duplicates may thin the merged list.
                idx.search(words, lat, lon, limit, kinds, fuzzy).mapTo(hits) { PackHit(s.pack, it) }
            }
            return hits.apply { sortWith(compareByDescending<PackHit> { it.hit.score }.thenBy { it.hit.entry.name }.thenBy { it.pack }) }
        }
        val ranked = (pass(sources, fuzzy = false) + pass(last, fuzzy = false)).ifEmpty { pass(sources, fuzzy = true) + pass(last, fuzzy = true) }
        return Found(once(ranked, deepest, limit), cutShort)
    }

    /**
     * The first [limit] of [ranked], each place once. T580: a hit that is left out for its box still joins others to its place: the
     * two ends of a line may touch only its middle, which another index has and which may rank below either.
     */
    private fun once(ranked: List<PackHit>, deepest: Map<String, Int>, limit: Int): List<PackHit> {
        class Kept(val key: String, val parts: MutableList<PackHit>) { val first get() = parts[0] }
        val kept = ArrayList<Kept>()
        for (h in ranked) {
            val e = h.hit.entry
            val key = TextFold.normalized(e.name)
            fun near(k: PackHit) = k.hit.entry.let { o ->
                // T377: two maps of two schemas (a pack's outdoors tiles, an area's OpenMapTiles tiles) may class one place
                // differently: across maps, the same name this close is one place when both are points or both lines.
                (o.kind == e.kind || k.pack != h.pack && o.kind.line == e.kind.line) && SearchIndex.distanceKm(o.lat, o.lon, e.lat, e.lon) <= DUPLICATE_KM
            }
            fun joins(k: PackHit) = k.pack != h.pack && sameSpread(k.hit.entry, e, minOf(deepest[k.pack] ?: DEFAULT_ZOOM, deepest[h.pack] ?: DEFAULT_ZOOM))
            val same = kept.filter { k -> k.key == key && (near(k.first) || k.parts.any(::joins)) }
            if (same.isEmpty()) kept += Kept(key, arrayListOf(h)) else {
                same[0].parts += h
                val joined = same.drop(1).filter { k -> k.parts.any(::joins) && same[0].parts.any { it !== h && joins(it) } }
                for (k in joined) { same[0].parts += k.parts; kept.remove(k) }
            }
            if (kept.size >= limit) break
        }
        return kept.map { it.first }
    }

    /** The deepest zoom assumed for an index that names none (the builder's cap). */
    private const val DEFAULT_ZOOM = 14

    /** T460: [a] and [b] are pieces of one line or polygon: both boxed, one family, boxes within the link distance at [zoom]. */
    private fun sameSpread(a: SearchEntry, b: SearchEntry, zoom: Int): Boolean {
        val ba = a.box ?: return false
        val bb = b.box ?: return false
        if (SearchIndex.family(a.kind) != SearchIndex.family(b.kind)) return false
        return ba.gapKm(bb) <= if (a.kind == PlaceKind.LAKE) 0.0 else SearchIndexBuilder.spreadLinkKm(zoom, (a.lat + b.lat) / 2)
    }
}
