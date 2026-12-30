package io.github.jasondorjeshort.dystopo.app.areas

import io.github.jasondorjeshort.dystopo.app.BuildConfig
import io.github.jasondorjeshort.dystopo.app.DystopoApp
import io.github.jasondorjeshort.dystopo.app.blocks.BlockGather
import io.github.jasondorjeshort.dystopo.app.blocks.BlockRoutes
import io.github.jasondorjeshort.dystopo.app.online.OnlineService
import io.github.jasondorjeshort.dystopo.app.routing.Square
import io.github.jasondorjeshort.dystopo.app.search.AreaTiles
import io.github.jasondorjeshort.dystopo.app.search.WholeBlocks
import io.github.jasondorjeshort.dystopo.areas.AreaAsk
import io.github.jasondorjeshort.dystopo.areas.AreaDetail
import io.github.jasondorjeshort.dystopo.areas.AreaOfInterest
import io.github.jasondorjeshort.dystopo.areas.BlockContent
import io.github.jasondorjeshort.dystopo.areas.BlockKey
import io.github.jasondorjeshort.dystopo.areas.BlockLayer
import io.github.jasondorjeshort.dystopo.areas.BlockTile
import io.github.jasondorjeshort.dystopo.areas.BlockTiles
import io.github.jasondorjeshort.dystopo.areas.MapSchema
import io.github.jasondorjeshort.dystopo.geo.WebMercator
import io.github.jasondorjeshort.dystopo.pmtiles.TileType
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * T618: `POST /areas/fixture/large` ([AreaRoutes]' comment), for a debug build: a phone with a very large area whose download stopped on the way
 * and [small] finished ones, of made-up tiles over open ground from the Bonneville Salt Flats on. Nothing is fetched, and nothing goes on by itself.
 */
internal object ManyBlocks {
    /** The z11 square it begins at, and how many threads write it. */
    private const val X = 376
    private const val Y = 767
    private const val WRITERS = 4

    fun make(blocks: Int, part: Int, small: Int): Map<String, Any?> {
        check(BuildConfig.DEBUG) { "debug builds only" }
        val t0 = System.nanoTime()
        val side = maxOf(1, Math.ceil(Math.sqrt(blocks / 17.0)).toInt()) // a square is a map block and 16 of elevation
        val large = area("Made-up large", X, Y, side, whole = false, part = part)
        val across = maxOf(1, side / 2)
        val others = (0 until small).map { i -> area("Made-up ${i + 1}", X + 2 * (i % across), Y - 2 - 2 * (i / across), 1, whole = true, part = 100) }
        return linkedMapOf(
            "large" to large, "small" to others.map { it["id"] }, "blocks" to (others + large).sumOf { it["blocks"] as Int }, "ms" to (System.nanoTime() - t0) / 1_000_000,
        )
    }

    /** An area over [side] by [side] squares, its record first so that its blocks are wanted, and the first [part] percent of what it asks for. */
    private fun area(name: String, x: Int, y: Int, side: Int, whole: Boolean, part: Int): Map<String, Any?> {
        val service = OnlineService.get(DystopoApp.instance)
        val source = service.fetcher?.sourceList?.firstOrNull() ?: throw IllegalStateException("no online source in use (an area's tiles are kept under its keys)")
        fun lat(v: Double) = WebMercator.yToLat(v, 11)
        fun lon(v: Double) = WebMercator.xToLon(v, 11)
        val (w, e) = lon(x + 0.05) to lon(x + side - 0.05)
        val (n, s) = lat(y + 0.05) to lat(y + side - 0.05)
        val a = AreaOfInterest.fromQuery(mapOf("ring" to "$n,$w;$n,$e;$s,$e;$s,$w")).at(AreaDetail.FULL).withName(name)
        val m = AreaDownload.localManifest(a, source.url)
        Areas.saveManifest(m)
        val r = Areas.Record(
            id = a.id, name = name, area = a, createdAt = System.currentTimeMillis(), pinned = true, state = if (whole) "done" else "partial", source = source.url,
            estimateBytes = m.bytes, tiles = m.tileCount, versions = mapOf(source.key to source.versions.toMap()), madeInBlocks = true,
            error = if (whole) null else RESUME_INTERRUPTED, autoResume = if (whole) null else AutoResume(failures = 3, stopped = AutoResume.STOP_FAILURES),
        )
        Areas.put(r)
        val asked = AreaLoop.asked(AreaAsk.of(a)).walk().toList()
        val put = asked.take(asked.size * part / 100)
        val (bytes, count) = write(put, x, y)
        Areas.update(a.id) { it.copy(bytes = bytes, tiles = count) }
        if (whole) Areas.markBlocks(a.id, looseLeft = false)
        return linkedMapOf("id" to a.id, "asked" to asked.size, "blocks" to put.size, "tiles" to count, "bytes" to bytes, "blocksOnly" to (Areas.get(a.id)?.blocksOnly == true))
    }

    /** The blocks [put] with their depths, every tile the made-up one of [x]/[y]: their bytes and tiles. */
    private fun write(put: List<Pair<BlockKey, Int>>, x: Int, y: Int): Pair<Long, Int> {
        val service = OnlineService.get(DystopoApp.instance)
        val source = service.fetcher?.sourceList?.firstOrNull() ?: throw IllegalStateException("no online source in use")
        val metas = BlockLayer.entries.associateWith { BlockGather.metaOf(source.prefix(it.route)) }
        val tiles = BlockLayer.entries.associateWith { l -> BlockTile(BlockRoutes.loose(l, 14, x, y, 64), if (l == BlockLayer.MAP) MapSchema.OUTDOORS else MapSchema.UNKNOWN, type = if (l == BlockLayer.MAP) TileType.MVT else TileType.PNG) }
        val bytes = AtomicLong()
        val count = AtomicInteger()
        val pool = Executors.newFixedThreadPool(WRITERS)
        try {
            pool.invokeAll(put.map { (key, depth) ->
                Callable {
                    val content = HashMap<Int, BlockTile>()
                    BlockTiles.forEach(key, depth) { z, tx, ty -> content[BlockTiles.index(key, z, tx, ty)] = tiles.getValue(key.layer) }
                    bytes.addAndGet(service.blocks.commit(BlockContent(key, metas.getValue(key.layer), System.currentTimeMillis(), content)).bytes)
                    count.addAndGet(content.size)
                }
            }).forEach { it.get() }
        } finally {
            pool.shutdown()
        }
        return bytes.get() to count.get()
    }

    /**
     * T620: what is missing of the next [squares] map blocks of area [id] lands, its record left alone as a download at work leaves it. The area is counted
     * and each block of it asked for before and after: how many are whole, and the looks that took (`WholeBlocks.looks`).
     */
    fun more(id: String, squares: Int): Map<String, Any?> {
        check(BuildConfig.DEBUG) { "debug builds only" }
        val r = Areas.get(id) ?: throw NoSuchElementException("no area '$id'")
        check(AreaTiles.isUnfinished(r)) { "not an unfinished area of tiles" }
        val whole = AreaTiles.whole
        val all = whole.all(r)
        fun now() = all.filterTo(HashSet()) { whole.has(r, it, wait = true) == true }
        whole.of(r, wait = true)
        val before = now()
        val looks = whole.looks.get()
        val store = OnlineService.get(DystopoApp.instance).blocks
        val put = if (squares == 0) emptyList() else AreaLoop.asked(AreaAsk.of(r.area)).walk().filter { (k, _) -> k.z == k.layer.root && store.files(k).isEmpty() }
            .groupBy { (k, _) -> Square(k.x shr (k.z - WholeBlocks.ROOT), k.y shr (k.z - WholeBlocks.ROOT)) }.filterKeys { it in all && it !in before }.values.take(squares)
        write(put.flatten(), X, Y)
        val after = now()
        return linkedMapOf(
            "squares" to put.size, "blocks" to put.sumOf { it.size }, "of" to all.size,
            "whole" to listOf(before.size, after.size), "looks" to listOf(looks, whole.looks.get()),
        )
    }
}
