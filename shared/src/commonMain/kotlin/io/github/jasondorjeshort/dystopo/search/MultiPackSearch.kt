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
 * distance of line pieces ([SearchIndexBuilder.spreadLinkKm] at the coarser of the two boxes' zooms, [EntryBox.zoom], or where a
 * file does not say of the index's deepest). This also lists once a river two adjacent areas both hold. T580: an entry that only a
 * wide tile has ([SearchIndexBuilder.isWide]: the edge of what is held) goes, as in the builder, to the nearest place in its reach
 * and makes no two places one; with none in reach it is a place of its own. A lake named by a line has the box of what was seen of the line, and is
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

    /** T580: a hit, and the zoom of the tiles it is from ([EntryBox.zoom]); a point's and a lake's reach does not depend on it. */
    private class Part(val hit: PackHit, val zoom: Int)

    /** T580: the hits that are one place. */
    private class Place(val key: String, part: Part) {
        val parts = arrayListOf(part)
        var zoom = part.zoom
            private set

        /** The hit the place is listed by: the best of those that no wide tile alone has. */
        val listed: PackHit get() = parts.first { !SearchIndexBuilder.isWide(it.zoom, zoom) }.hit

        fun add(more: List<Part>) {
            parts += more
            zoom = maxOf(zoom, more.maxOf { it.zoom })
        }

        /** How far [p] is from the place by the boxes, null when out of reach. What a wide tile adds to a place says nothing to a deeper hit. */
        fun gapKm(p: Part): Double? = parts.filter { !(SearchIndexBuilder.isWide(it.zoom, zoom) && SearchIndexBuilder.isWide(it.zoom, p.zoom)) && it.hit.pack != p.hit.pack }
            .mapNotNull { spreadGapKm(it.hit.hit.entry, p.hit.hit.entry, minOf(it.zoom, p.zoom)) }.minOrNull()
    }

    /**
     * The first [limit] of [ranked], each place once. T580: a hit that is left out for its box still joins others to its place: the
     * two ends of a line may touch only its middle, which another index has and which may rank below either. One from a wide tile
     * joins no two places that a deeper tile has.
     */
    private fun once(ranked: List<PackHit>, deepest: Map<String, Int>, limit: Int): List<PackHit> {
        val kept = ArrayList<Place>()
        for (h in ranked) {
            val e = h.hit.entry
            val key = TextFold.normalized(e.name)
            fun near(k: PackHit) = k.hit.entry.let { o ->
                // T377: two maps of two schemas (a pack's outdoors tiles, an area's OpenMapTiles tiles) may class one place
                // differently: across maps, the same name this close is one place when both are points or both lines.
                (o.kind == e.kind || k.pack != h.pack && o.kind.line == e.kind.line) && SearchIndex.distanceKm(o.lat, o.lon, e.lat, e.lon) <= DUPLICATE_KM
            }
            val part = Part(h, if (e.box == null || e.kind == PlaceKind.LAKE) DEFAULT_ZOOM else e.box.zoom.takeIf { it > 0 } ?: deepest[h.pack] ?: DEFAULT_ZOOM)
            val named = kept.filter { it.key == key }
            val inReach = named.mapNotNull { k -> k.gapKm(part)?.let { k to it } }
            val nearest = inReach.filter { (k, _) -> SearchIndexBuilder.isWide(part.zoom, k.zoom) }.minByOrNull { it.second }?.first
            val joined = inReach.map { it.first }.filter { it === nearest || !SearchIndexBuilder.isWide(part.zoom, it.zoom) }
            val into = joined.firstOrNull() ?: named.firstOrNull { near(it.listed) }
            if (into == null) kept += Place(key, part) else {
                into.add(listOf(part))
                for (k in joined.drop(1)) { into.add(k.parts); kept.remove(k) }
            }
            if (kept.size >= limit) break
        }
        return kept.map { it.listed }
    }

    /** The deepest zoom assumed for an index that names none (the builder's cap). */
    private const val DEFAULT_ZOOM = 14

    /** T460: the gap of two pieces of one line or polygon: both boxed, one family, boxes within the link distance at [zoom]; else null. */
    private fun spreadGapKm(a: SearchEntry, b: SearchEntry, zoom: Int): Double? {
        val ba = a.box ?: return null
        val bb = b.box ?: return null
        if (SearchIndex.family(a.kind) != SearchIndex.family(b.kind)) return null
        return ba.gapKm(bb).takeIf { it <= if (a.kind == PlaceKind.LAKE) 0.0 else SearchIndexBuilder.spreadLinkKm(zoom, (a.lat + b.lat) / 2) }
    }
}
