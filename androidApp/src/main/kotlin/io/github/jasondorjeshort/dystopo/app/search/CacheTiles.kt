package io.github.jasondorjeshort.dystopo.app.search

import io.github.jasondorjeshort.dystopo.app.DystopoApp
import io.github.jasondorjeshort.dystopo.app.Foreground
import io.github.jasondorjeshort.dystopo.app.areas.Areas
import io.github.jasondorjeshort.dystopo.app.online.OnlineFetcher
import io.github.jasondorjeshort.dystopo.app.online.OnlineService
import io.github.jasondorjeshort.dystopo.app.online.settled
import io.github.jasondorjeshort.dystopo.areas.AreaManifest
import io.github.jasondorjeshort.dystopo.geo.WebMercator
import io.github.jasondorjeshort.dystopo.pmtiles.TileIds
import io.github.jasondorjeshort.dystopo.search.TileListSource

/**
 * T439 (ADR 0077; the owner, 2026-12-02: "Add tiles from browsing"): the map viewed earlier as one more set of tiles for search's
 * index ([PlaceSearch]): the online map's vector tiles the tile cache keeps (`<source>/osm[@version]/z/x/y.pbf`, the current
 * version of each source, then the older ones a pin holds: [Areas.keyPrefixes], as [OnlineFetcher.cachedOnly] reads them),
 * at the zooms the sky views' names read of the cache uses (T425: [MIN_ZOOM] to [MAX_ZOOM]). Nothing is fetched: the views'
 * rule less the network. A tile an area kept as tiles holds ([AreaTiles.vectorCover]) is left to that area's own index, so a
 * place is found from the area first. The fingerprint ([TileListSource.fingerprintOf]) counts the tiles present per zoom and
 * the sum of their ids, so a tile viewed since or evicted makes the index stale. Any thread but the UI one (the cache's index
 * is walked).
 */
object CacheTiles {
    /** The name a hit from the map viewed earlier carries (its `pack`) and its row reads where the source is shown. */
    const val NAME = "map viewed earlier"

    /** The coarsest zoom read: the sky views' cache names' (`HorizonData.CACHE_MIN_ZOOM`, T425). */
    const val MIN_ZOOM = 6

    /** The deepest: the online vector source's stored maximum (`HorizonData`'s cache member, z14). */
    const val MAX_ZOOM = 14

    /** The key part of the fingerprint: bump when what the set holds is read differently. */
    private const val KEY = "viewed-v1"

    private val TILE = Regex("^(\\d{1,2})/(\\d+)/(\\d+)\\.${AreaTiles.EXT}$")

    /**
     * Pure, tested: the tile ids per zoom ([MIN_ZOOM] to [MAX_ZOOM]) among [keys] that sit under one of [prefixes] as
     * `<prefix>/z/x/y.pbf`, less those [skip] answers true for (a tile an area holds). Two versions of one tile count once.
     */
    fun present(keys: Sequence<String>, prefixes: List<String>, skip: (z: Int, x: Int, y: Int) -> Boolean = { _, _, _ -> false }): Map<Int, Set<Long>> {
        val out = sortedMapOf<Int, MutableSet<Long>>()
        for (k in keys) {
            val p = prefixes.firstOrNull { k.length > it.length + 1 && k.startsWith(it) && k[it.length] == '/' } ?: continue
            val m = TILE.matchEntire(k.substring(p.length + 1)) ?: continue
            val z = m.groupValues[1].toInt()
            if (z < MIN_ZOOM || z > MAX_ZOOM) continue
            val x = m.groupValues[2].toIntOrNull() ?: continue
            val y = m.groupValues[3].toIntOrNull() ?: continue
            if (x !in 0 until (1 shl z) || y !in 0 until (1 shl z) || skip(z, x, y)) continue
            out.getOrPut(z) { HashSet() } += TileIds.fromZxy(z, x, y)
        }
        return out
    }

    /** Pure, tested: the fingerprint of [present] read under [prefixes] (the versions are in the prefixes). */
    fun fingerprint(prefixes: List<String>, present: Map<Int, Collection<Long>>): String =
        TileListSource.fingerprintOf("$KEY:${prefixes.joinToString(",")}", present)

    /** Pure: the latitude in the middle of [present]'s deepest zoom (the builder's merge distances), 0 when empty. */
    fun midLat(present: Map<Int, Collection<Long>>): Double {
        val z = present.keys.maxOrNull() ?: return 0.0
        val ids = present.getValue(z)
        if (ids.isEmpty()) return 0.0
        var lo = Int.MAX_VALUE
        var hi = Int.MIN_VALUE
        for (id in ids) TileIds.toZxy(id).y.let { lo = minOf(lo, it); hi = maxOf(hi, it) }
        return WebMercator.yToLat((lo + hi + 1) / 2.0, z)
    }

    /** The cache key prefixes of the online map's vector tiles, in the order a read tries them (empty with no source set). */
    fun prefixes(): List<String> = runCatching { Areas.keyPrefixes(AreaManifest.ROUTE_OSM, null) }.getOrDefault(emptyList())

    /** What a scan found: [scan] for the builder (null: the cache holds no vector tile at these zooms), [prefixes] read. */
    class Found(val scan: AreaTiles.Scan?, val prefixes: List<String>, val keysWalked: Int, val skippedForAreas: Int)

    /**
     * The tiles the cache holds now as an [AreaTiles.Scan] (planned = present, nothing missing) whose source reads them from
     * the cache, waiting while the app is off the screen (ADR 0071). [areas] are the areas whose own index holds their tiles.
     */
    fun scan(app: DystopoApp, areas: List<Areas.Record>): Found {
        val t0 = System.currentTimeMillis()
        val pre = prefixes()
        val held = OnlineService.get(app).heldReader
        val covers = areas.map { AreaTiles.vectorCover(it) }
        var skipped = 0
        val keys = ArrayList<String>()
        if (pre.isNotEmpty()) held.forEachKey(pre) { keys += it }
        val present = present(keys.asSequence(), pre) { z, x, y ->
            (covers.any { c -> c[z]?.contains(x, y) == true } || io.github.jasondorjeshort.dystopo.app.areas.RoadsRows.covers(z, x, y)).also { if (it) skipped++ } // T434: a roads row's tiles are no map viewed earlier
        }.filterValues { it.isNotEmpty() }
        if (present.isEmpty()) return Found(null, pre, keys.size, skipped)
        val lists = LinkedHashMap<Int, List<Long>>()
        val bytes = LinkedHashMap<Int, Long>()
        for ((z, ids) in present) {
            val l = ids.sorted()
            lists[z] = l
            bytes[z] = l.sumOf { id -> TileIds.toZxy(id).let { t -> AreaTiles.sizeOf(t.z, t.x, t.y, pre) ?: 0L } }
        }
        val zooms = lists.keys.sorted()
        val src = TileListSource("$KEY:${pre.joinToString(",")}", zooms.first(), zooms.last(), midLat(lists), lists, zooms) { z, x, y ->
            Foreground.block() // ADR 0071: off the screen the build waits
            held.settled { pre.firstNotNullOfOrNull { p -> held.read(p, z, x, y, AreaTiles.EXT)?.takeIf { it.isNotEmpty() } } }?.let(OnlineFetcher::gunzipIfNeeded)
        }
        val planned = lists.mapValues { it.value.size }
        return Found(AreaTiles.Scan(src, planned, planned.mapValues { 0 }, zooms, System.currentTimeMillis() - t0, bytes), pre, keys.size, skipped)
    }
}
