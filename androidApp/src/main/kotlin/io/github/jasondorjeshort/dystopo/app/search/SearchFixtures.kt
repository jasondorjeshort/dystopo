package io.github.jasondorjeshort.dystopo.app.search

import io.github.jasondorjeshort.dystopo.app.DystopoApp
import io.github.jasondorjeshort.dystopo.app.FileRangeSource
import io.github.jasondorjeshort.dystopo.app.areas.Areas
import io.github.jasondorjeshort.dystopo.app.gunzip
import io.github.jasondorjeshort.dystopo.app.online.HeapGuard
import io.github.jasondorjeshort.dystopo.pmtiles.Compression
import io.github.jasondorjeshort.dystopo.pmtiles.PmtilesReader
import io.github.jasondorjeshort.dystopo.search.MultiPackSearch
import io.github.jasondorjeshort.dystopo.search.PlaceKind
import io.github.jasondorjeshort.dystopo.search.SearchEntry
import io.github.jasondorjeshort.dystopo.search.SearchIndex
import io.github.jasondorjeshort.dystopo.search.SearchIndexBuilder
import io.github.jasondorjeshort.dystopo.search.SearchSource
import io.github.jasondorjeshort.dystopo.search.ShardSummary
import java.io.File
import kotlin.random.Random

/** T580, debug: the phone as v0.1.60 left it ([oldIndex]) and what a thousand shards cost a query ([bench]). */
object SearchFixtures {
    /**
     * `POST /search/fixture/damage?shard=<z>/<x>/<y>`: a byte in the middle of that shard's index file is another, and no index is kept
     * in memory: the next query that reads it finds it damaged.
     */
    fun damage(shard: String): Map<String, Any?> = linkedMapOf("shard" to shard, "damaged" to PlaceSearch.damage(shard))

    /**
     * `POST /search/fixture/old-index?pack=<name>` or `?area=<id>`: the index file of one map or area as the app wrote it before the
     * shards, built from its own tiles; the shards and all that is known of them go, as at the first start after the update.
     */
    fun oldIndex(app: DystopoApp, pack: String?, area: String?): Map<String, Any?> {
        val t0 = System.currentTimeMillis()
        val (file, idx) = if (pack != null) {
            val f = app.tiles.packs.regions.firstOrNull { it.name == pack }?.osm?.file ?: throw NoSuchElementException("no open map '$pack' with a vector archive")
            File(f.absoluteFile.parentFile, SearchIndex.fileNameFor(f.name)) to FileRangeSource(f).use { src -> SearchIndexBuilder(PmtilesReader.open(src, mapOf(Compression.GZIP to gunzip)), f.name).build(t0) }
        } else {
            val r = AreaTiles.areas().firstOrNull { it.id == area } ?: throw NoSuchElementException("no area '$area' kept as tiles")
            val name = SearchIndex.fileNameForArea(r.id)
            File(File(app.filesDir, Areas.DIR), name) to SearchIndexBuilder((AreaTiles.source(r) ?: throw IllegalStateException("the area has no map tiles")).source, name).build(t0)
        }
        val bytes = idx.encode()
        file.writeBytes(bytes)
        PlaceSearch.restart()
        return linkedMapOf("file" to file.name, "bytes" to bytes.size, "entries" to idx.entries.size, "ms" to System.currentTimeMillis() - t0)
    }

    /**
     * `GET /search/bench?shards=1000`: [shards] made-up shards of [ENTRIES] places each, all in memory, asked as a query asks the
     * phone's: the median milliseconds of a name one shard has, of one letter that every shard has, and of a name none has (which looks
     * for near misses too); the summaries' bytes, and the heap the indexes take as counted ([SearchIndex.heapBytes]) and as measured.
     */
    fun bench(shards: Int): Map<String, Any?> {
        val rnd = Random(580)
        fun word() = buildString { repeat(3 + rnd.nextInt(6)) { append('a' + rnd.nextInt(26)) } }
        val before = HeapGuard.liveBytes()
        val indexes = List(shards) { i ->
            val lat = 44.0 + i % 32 * 0.1
            val lon = -123.0 + i / 32 * 0.1
            SearchIndex.of(List(ENTRIES) { k -> SearchEntry(if (k == 0) "Benchmark$i Lake" else "${word()} ${word()}", null, PlaceKind.LAKE, lon, lat, rnd.nextInt(100), 12, null) }, SearchSource("bench", "bench-$i", listOf(10, 12, 14), 0))
        }
        val sources = indexes.mapIndexed { i, idx -> ShardSummary.of(idx, 0, "").let { sum -> sum to MultiPackSearch.Source("$i", sum::may) { idx } } }
        val live = HeapGuard.liveBytes() - before
        fun median(q: String): Map<String, Any?> {
            var hits = 0
            val ms = List(21) { val t = System.nanoTime(); hits = MultiPackSearch.search(sources.map { it.second }, q, 46.0, -122.0, 20).hits.size; (System.nanoTime() - t) / 1e6 }.sorted()
            return linkedMapOf("query" to q, "medianMs" to Math.round(ms[10] * 100) / 100.0, "maxMs" to Math.round(ms.last() * 100) / 100.0, "hits" to hits)
        }
        return linkedMapOf(
            "shards" to shards, "entriesEach" to ENTRIES, "one" to median("benchmark${shards / 2} lake"), "every" to median("benchmark"), "none" to median("qzxjk vwpq"),
            "summaryBytes" to sources.sumOf { it.first.filterBytes }, "indexHeapBytes" to indexes.sumOf { it.heapBytes }, "liveHeapBytes" to live,
        )
    }

    private const val ENTRIES = 300
}
