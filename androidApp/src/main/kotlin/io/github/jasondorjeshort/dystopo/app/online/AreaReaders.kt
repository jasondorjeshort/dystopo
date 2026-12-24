package io.github.jasondorjeshort.dystopo.app.online

import io.github.jasondorjeshort.dystopo.app.HeldPicks
import io.github.jasondorjeshort.dystopo.app.HeldTile
import io.github.jasondorjeshort.dystopo.app.HeldTiles
import io.github.jasondorjeshort.dystopo.app.MapViewport
import io.github.jasondorjeshort.dystopo.app.TileService
import io.github.jasondorjeshort.dystopo.areas.BlockKey
import io.github.jasondorjeshort.dystopo.areas.BlockLayer
import io.github.jasondorjeshort.dystopo.geo.WebMercator
import io.github.jasondorjeshort.dystopo.packs.HeldBlock
import io.github.jasondorjeshort.dystopo.packs.Holdings
import io.github.jasondorjeshort.dystopo.packs.PackBounds
import io.github.jasondorjeshort.dystopo.packs.PackPrecedence
import io.github.jasondorjeshort.dystopo.routing.WaterAlong
import io.github.jasondorjeshort.dystopo.routing.WaterGround
import io.github.jasondorjeshort.dystopo.routing.WaterTile
import java.util.concurrent.CompletableFuture
import java.util.concurrent.Executor
import java.util.concurrent.Future
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max

/**
 * T567: how the features that look something up in the map's tiles read them (water along a route, a route's end names, a known
 * height, the summits a track reached): through the one door ([HeldTiles]), so over a downloaded area with no offline map as over
 * one, and from the copy the map draws. Not on the UI thread.
 */
object AreaReaders {
    /** An area kept to a wider zoom (Less detail stops at z13) is cut from at most this many zooms up: past it the lines are too coarse to look anything up in. */
    const val CUT_UP = 2

    /**
     * Map tile z/x/y for a reader: the first copy that gives it at this zoom ([HeldTiles.at]), else, where the nearest tile over
     * it is a downloaded area's, that one [cut] to this. The world overview never answers: it has no stream, place or summit. An
     * offline map's own wider tile is not cut either: where the map has no tile there is nothing there.
     */
    fun vector(held: HeldTiles, z: Int, x: Int, y: Int, cut: (Int, Int, Int) -> ByteArray?): ByteArray? {
        held.at(Holdings.Role.VECTOR, z, x, y).firstOrNull { it.how != HeldTile.How.OVERVIEW && it.bytes != null }?.let { return it.bytes }
        held.read(Holdings.Role.VECTOR, z, x, y, 1..CUT_UP)?.takeIf { !it.ofMap && it.how != HeldTile.How.BROWSED } ?: return null
        return cut(z, x, y)
    }

    /** [vector] over what the phone holds now. */
    fun vector(tiles: TileService): (Int, Int, Int) -> ByteArray? =
        { z, x, y -> vector(tiles.held, z, x, y, { cz, cx, cy -> tiles.packWider.vector(cz, cx, cy)?.bytes }) }

    /**
     * The ground water along a route is looked for on ([WaterAlong.findHeld]): each tile from the copy that has it, else from the
     * nearest wider one, an offline map's read at its own depth and an area's to [CUT_UP] zooms up. [maps] gives the boxes of the offline
     * maps whose box and zooms reach a tile: one with no such tile has nothing there, which is an answer. [boxOf] is a clipped map's box.
     * Where neither is, nobody knows: null. [used] is told each copy read.
     */
    fun water(held: HeldTiles, maps: (z: Int, x: Int, y: Int) -> List<PackBounds>, boxOf: (HeldTile) -> PackBounds?, used: (HeldTile) -> Unit = {}): WaterGround {
        val wider = object : LinkedHashMap<String, ByteArray>(8, 0.75f, true) { // one wider tile answers for up to 16
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ByteArray>?) = size > 8
        }
        fun has(b: PackBounds, lat: Double, lon: Double) = lat >= b.minLat && lat <= b.maxLat && lon >= b.minLon && lon <= b.maxLon
        return WaterGround { z, x, y ->
            val cell = PackPrecedence.tileBounds(z, x, y)
            for (d in 0..z) {
                val tz = z - d
                val tx = x shr d
                val ty = y shr d
                for (t in held.at(Holdings.Role.VECTOR, tz, tx, ty, d)) {
                    if (t.how == HeldTile.How.OVERVIEW || !t.ofMap && d > CUT_UP) continue
                    val box = if (t.clipped) boxOf(t) else null
                    if (box != null && !MapViewport.overlaps(box, cell)) continue
                    val name = "${t.copy}/$tz/$tx/$ty"
                    val bytes = wider[name] ?: t.bytes?.also { if (d > 0) wider[name] = it } ?: continue
                    used(t)
                    return@WaterGround WaterTile(tz, tx, ty, bytes, t.copy) { lat, lon -> box == null || has(box, lat, lon) }
                }
                val boxes = maps(tz, tx, ty).filter { MapViewport.overlaps(it, cell) }
                if (boxes.isNotEmpty()) return@WaterGround WaterTile(tz, tx, ty, null) { lat, lon -> boxes.any { has(it, lat, lon) } }
            }
            null
        }
    }

    /** [water] over what the phone holds now. */
    fun water(tiles: TileService, used: (HeldTile) -> Unit = {}): WaterGround {
        val packs = tiles.packs
        fun box(p: io.github.jasondorjeshort.dystopo.app.Pack) = p.header.let { h -> PackBounds(h.minLon, h.minLat, h.maxLon, h.maxLat) }
        return water(tiles.held, { z, x, y -> packs.osmCandidates(z, x, y).filter { it !== packs.world }.map(::box) }, { t ->
            packs.regions.firstOrNull { "${HeldTiles.MAP_COPY}${it.name}" == t.copy.substringBeforeLast('@') }?.osm?.let(::box)
        }, used)
    }

    /** The blocks of [layer] under the line [points] (lat, lon) and within [PAD_M] of it, in its order. */
    fun under(points: List<Pair<Double, Double>>, layer: BlockLayer): Set<BlockKey> =
        tilesUnder(points, layer.root).mapTo(LinkedHashSet()) { (x, y) -> BlockKey(layer, layer.root, x, y) }

    /** The tiles (x, y) of zoom [z] under the line [points] (lat, lon) and within [PAD_M] of it, in its order. */
    fun tilesUnder(points: List<Pair<Double, Double>>, z: Int): Set<Pair<Int, Int>> {
        val n = 1 shl z
        val out = LinkedHashSet<Pair<Int, Int>>()
        fun near(px: Double, py: Double, pad: Double) {
            for (ty in floor(py - pad).toInt()..floor(py + pad).toInt()) for (tx in floor(px - pad).toInt()..floor(px + pad).toInt()) {
                if (ty in 0 until n) out += tx.mod(n) to ty
            }
        }
        var ax = 0.0
        var ay = 0.0
        for ((i, p) in points.withIndex()) {
            val bx = WebMercator.lonToX(p.second, z)
            val by = WebMercator.latToY(p.first, z)
            val pad = PAD_M / WebMercator.metersPerPixel(p.first, z, 1)
            val steps = if (i == 0) 1 else max(1, ceil(max(abs(bx - ax), abs(by - ay)) / pad).toInt())
            for (k in 1..steps) near(if (i == 0) bx else ax + (bx - ax) * k / steps, if (i == 0) by else ay + (by - ay) * k / steps, pad)
            ax = bx
            ay = by
        }
        return out
    }

    /**
     * What a result over [points] was worked out from, for [GroundMemo]: the opened maps and the number of each block under them
     * ([HeldPicks.generationOf]), which a download elsewhere leaves alone. Numbers, not the blocks' ids: these results live in
     * memory only, and the numbers start again with the app as they do.
     */
    fun ground(tiles: TileService, layer: BlockLayer, points: List<Pair<Double, Double>>): Any =
        System.identityHashCode(tiles.packs) to under(points, layer).map(tiles.picks::generationOf)

    /** What [ground] can only have changed with, for the UI thread too: the opened maps and the one number over all blocks. */
    fun state(tiles: TileService): Any = System.identityHashCode(tiles.packs) to tiles.picks.generation

    /** Past what any of the readers looks beside its line or point ([io.github.jasondorjeshort.dystopo.routing.WaterParams.nearM], 100 m). */
    private const val PAD_M = 150.0
}

/**
 * T567: the last [keep] results worked out from the ground under a key (a route's line, a point), kept while that ground holds the
 * same. [state] is cheap and asked on any thread, the UI's too; only when it moved is [ground] looked at, on [worker] (a pick may
 * have to be made), and the result made again only when that is another. [worker] has one thread.
 *
 * [shown] is for a card: the last result stands until another is made, so while a download moves [state] with every tile nothing
 * goes back to "working", and it looks again at most every [settleMs]. [fresh] is for who waits: the result for the ground of now.
 */
class GroundMemo<K, R>(
    private val keep: Int, private val worker: Executor, private val state: () -> Any, private val ground: (K) -> Any,
    private val settleMs: Long = 2_000, private val clock: () -> Long = System::currentTimeMillis, private val make: (K) -> R,
) {
    /** One key's last answer, [next] the look under way after it, [at] the state it was asked in. Under [kept]'s lock but [under], the worker's own. */
    private inner class Entry(var at: Any) {
        var last = CompletableFuture<R>()
        var next: CompletableFuture<R>? = null
        var askedAt = 0L
        var under: Any? = null
    }

    private val kept = object : LinkedHashMap<K, Entry>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<K, Entry>?) = size > keep
    }

    /** The answer to show for [key]: the last one, or the first still under way. Never waits. */
    fun shown(key: K): Future<R> {
        val now = state()
        return synchronized(kept) {
            val e = kept[key] ?: return@synchronized first(key, now).last
            if (e.at != now && e.next == null && e.last.isDone && clock() - e.askedAt !in 0 until settleMs) again(key, e, now)
            e.last
        }
    }

    /** The answer for what the phone holds under [key] now. Never waits. */
    fun fresh(key: K): Future<R> {
        val now = state()
        return synchronized(kept) {
            val e = kept[key] ?: return@synchronized first(key, now).last
            if (e.at != now) again(key, e, now)
            e.next ?: e.last
        }
    }

    private fun first(key: K, now: Any): Entry {
        val e = Entry(now)
        kept[key] = e
        look(key, e, e.last)
        return e
    }

    private fun again(key: K, e: Entry, now: Any) {
        e.at = now
        e.next = CompletableFuture<R>().also { look(key, e, it) }
    }

    private fun look(key: K, e: Entry, answer: CompletableFuture<R>) {
        e.askedAt = clock()
        worker.execute {
            try {
                val g = ground(key)
                val last = synchronized(kept) { e.last }
                if (last !== answer && g == e.under) answer.complete(last.get()) else {
                    answer.complete(make(key))
                    e.under = g
                }
            } catch (t: Throwable) {
                e.under = null
                answer.completeExceptionally(t)
            }
            synchronized(kept) {
                if (!answer.isCompletedExceptionally || e.last.isCompletedExceptionally) e.last = answer
                if (e.next === answer) e.next = null
            }
        }
    }
}

/**
 * T567: the copies that answer the tiles of one view, as the door names them ([HeldTile.copy]), what the map's credit follows: the
 * vector tiles at the view's zoom ([osm]) and the elevation under its shading and contours ([dem]). An area's copy is named whatever
 * its download's state, so a new version still coming in is too. The world overview is left out: its credit is its own and always
 * shown. [box] is the view they were looked up for. [osmMissing], [demMissing]: a tile of the view nothing on the phone answers. [demIds]: the registry ids noted beside the
 * elevation tiles that are no map's.
 */
data class ViewCopies(val box: PackBounds, val osm: Set<String>, val dem: Set<String>, val osmMissing: Boolean, val demMissing: Boolean, val demIds: List<String> = emptyList()) {
    /** Map tiles that are no offline map's are drawn: an area's, or ones kept from looking at the map online. */
    val osmBesideMaps: Boolean get() = osm.any { !it.startsWith(HeldTiles.MAP_COPY) }
    val demBesideMaps: Boolean get() = dem.any { !it.startsWith(HeldTiles.MAP_COPY) }

    fun json(): Map<String, Any?> = linkedMapOf("osm" to osm.sorted(), "dem" to dem.sorted(), "osmMissing" to osmMissing, "demMissing" to demMissing, "demIds" to demIds)

    companion object {
        /** More tiles than any screen shows (a printed sheet's, at its own zoom); the first of them are looked at. */
        private const val MAX_TILES = 1024

        /** The copies [held] answers the tiles of [box] at [zoom] from. [provenance]: an elevation tile's registry ids, if noted. Not on the UI thread. */
        fun of(held: HeldTiles, box: PackBounds, zoom: Double, provenance: (Int, Int, Int) -> List<String>? = { _, _, _ -> null }): ViewCopies {
            val z = floor(zoom).toInt()
            val ids = LinkedHashSet<String>()
            fun copies(role: Holdings.Role, at: Int, each: (HeldTile) -> Unit = {}): Pair<Set<String>, Boolean> {
                val out = LinkedHashSet<String>()
                var missing = false
                for ((x, y) in tilesIn(box, at)) {
                    val t = answering(held, role, at, x, y)
                    if (t == null) missing = true else if (out.add(t.copy) || !t.ofMap) each(t)
                }
                return out to missing
            }
            val (osm, osmMissing) = copies(Holdings.Role.VECTOR, z.coerceIn(0, OnlineTiles.OSM_MAX_ZOOM))
            val (dem, demMissing) = copies(Holdings.Role.DEM, (z + 1).coerceIn(0, OnlineTiles.DEM_MAX_ZOOM)) { t -> if (!t.ofMap) provenance(t.z, t.x, t.y)?.let { ids += it } }
            return ViewCopies(box, osm, dem, osmMissing, demMissing, ids.toList())
        }

        /** What answers tile z/x/y as the tile paths have it: a copy of it, else the nearest wider tile it is cut from. */
        private fun answering(held: HeldTiles, role: Holdings.Role, z: Int, x: Int, y: Int): HeldTile? {
            for (d in 0..HeldTiles.MAX_UP) if (z - d >= 0) held.at(role, z - d, x shr d, y shr d, d).firstOrNull { it.how != HeldTile.How.OVERVIEW }?.let { return it }
            return null
        }

        internal fun tilesIn(box: PackBounds, z: Int): List<Pair<Int, Int>> {
            val n = 1 shl z
            val x0 = floor(WebMercator.lonToX(box.minLon, z)).toInt()
            val x1 = floor(WebMercator.lonToX(box.maxLon, z)).toInt().coerceAtMost(x0 + n - 1) // a view over the date line runs past 180
            val y0 = floor(WebMercator.latToY(box.maxLat, z)).toInt().coerceIn(0, n - 1)
            val y1 = floor(WebMercator.latToY(box.minLat, z)).toInt().coerceIn(0, n - 1)
            return (y0..y1).asSequence().flatMap { y -> (x0..x1).asSequence().map { x -> x.mod(n) to y } }.take(MAX_TILES).toList()
        }
    }
}
