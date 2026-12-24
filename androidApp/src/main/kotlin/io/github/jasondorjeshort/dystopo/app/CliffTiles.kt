package io.github.jasondorjeshort.dystopo.app

import io.github.jasondorjeshort.dystopo.app.online.TileCache
import io.github.jasondorjeshort.dystopo.mvt.VectorTile
import io.github.jasondorjeshort.dystopo.style.LineTicks
import io.github.jasondorjeshort.dystopo.tiles.CliffSides
import io.github.jasondorjeshort.dystopo.tiles.DemPyramid
import java.util.concurrent.atomic.AtomicLong

/** T65: [CliffTiles]' `/stats` counters (`cliffs`), kept across tile service reopens like the T57 tile counters. */
class CliffCounters {
    val tilesScanned = AtomicLong()
    val tilesWithCliffs = AtomicLong()
    val tilesChanged = AtomicLong()
    val lines = AtomicLong()
    val piecesReversed = AtomicLong()
    val segmentsUndecided = AtomicLong()
    val noDem = AtomicLong()
    val diskHits = AtomicLong()
    val diskWrites = AtomicLong()
    val timing = Timing(keepRecent = 8)
}

/**
 * Cliff ticks on the downhill side on the phone (T41), like the devtool renderer: vector tiles holding
 * cliff lines are rewritten by [CliffSides] with the elevation of the DEM pack under the tile, so the
 * style's ticks (always on the line's right) sit on the low side. Tiles without cliffs pass through
 * untouched after a byte scan; rewritten tiles are kept in a small memory cache and (T49) on disk in
 * [disk] (the contour cache's LRU, a directory per vector and DEM archive, [ContourCache.cliffDir]), so a
 * restart does not pay the 100 to 400 ms rewrite again; a tile whose cliffs were already right is stored
 * as an empty file, meaning serve as stored.
 *
 * T568: which elevation decides is the caller's ([Ground]): a map's or, where an area holds the ground, the picked one's. Both the
 * memory and the disk go by its name, so a tile is turned again when the elevation under it changes.
 */
class CliffTiles(
    /** T65: the `/stats` counters, owned by the app ([TileCounters]) so they stay cumulative across tile service reopens. */
    val counters: CliffCounters = CliffCounters(),
    private val disk: () -> TileCache? = { null },
) {
    /**
     * T568: the elevation the sides of one tile are decided from: [name] names it and the vector tile, [diskKey] the file it is
     * kept in (null: none), [keep] stores it there, [pyramid] reads it.
     */
    class Ground(val name: String, val diskKey: String?, val pyramid: () -> DemPyramid, val keep: (TileCache, ByteArray) -> Unit = { c, b -> c.put(diskKey!!, b) })

    /** T568: the tiles with cliffs turned lately: only these change with the elevation. */
    private val withCliffs = object : LinkedHashMap<Triple<Int, Int, Int>, Unit>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Triple<Int, Int, Int>, Unit>?) = size > 400
    }

    /** T568: vector tile z/x/y, asked for lately, has cliffs. */
    fun hasCliffs(z: Int, x: Int, y: Int): Boolean = synchronized(withCliffs) { Triple(z, x, y) in withCliffs }

    val tilesScanned = counters.tilesScanned
    val tilesWithCliffs = counters.tilesWithCliffs
    val tilesChanged = counters.tilesChanged
    val lines = counters.lines
    val piecesReversed = counters.piecesReversed
    val segmentsUndecided = counters.segmentsUndecided
    val noDem = counters.noDem
    val diskHits = counters.diskHits
    val diskWrites = counters.diskWrites
    val timing = counters.timing

    private val memo = object : LinkedHashMap<String, ByteArray>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ByteArray>?) = size > 64
    }

    /**
     * [bytes] (an uncompressed vector tile z/x/y) with its cliff lines turned downhill-right by [ground], asked only for a tile
     * that may have some; null: no elevation there, the tile is served as stored.
     */
    fun orient(z: Int, x: Int, y: Int, bytes: ByteArray, ground: () -> Ground?): ByteArray {
        if (z < MIN_ZOOM) return bytes
        tilesScanned.incrementAndGet()
        if (!CliffSides.mayHaveCliffs(bytes)) return bytes
        synchronized(withCliffs) { withCliffs[Triple(z, x, y)] = Unit }
        val g = ground() ?: return bytes.also { noDem.incrementAndGet() }
        val key = "$z/$x/$y/${bytes.size}/${g.name}"
        synchronized(memo) { memo[key] }?.let { return it }
        val diskKey = g.diskKey
        val cache = if (diskKey != null) disk() else null
        if (cache != null) {
            cache.get(diskKey!!)?.let { stored ->
                diskHits.incrementAndGet()
                val out = if (stored.isEmpty()) bytes else stored
                synchronized(memo) { memo[key] = out }
                return out
            }
        }
        val started = System.nanoTime()
        var failed = false
        val out = try {
            rewrite(z, x, y, bytes, g.pyramid)
        } catch (e: Exception) {
            failed = true
            runCatching { android.util.Log.w(LocalServer.TAG, "cliff sides for $z/$x/$y failed", e) }
            bytes
        }
        timing.add((System.nanoTime() - started) / 1e6, mapOf("tile" to "$z/$x/$y", "changed" to (out !== bytes)))
        synchronized(memo) { memo[key] = out }
        if (cache != null && !failed) {
            g.keep(cache, if (out === bytes) ByteArray(0) else out)
            diskWrites.incrementAndGet()
        }
        return out
    }

    private fun rewrite(z: Int, x: Int, y: Int, bytes: ByteArray, pyramid: () -> DemPyramid): ByteArray {
        val tile = VectorTile.decode(bytes)
        val layer = tile.layer(CliffSides.LAYER) ?: return bytes
        if (layer.features.none(CliffSides::isCliff)) return bytes
        tilesWithCliffs.incrementAndGet()
        val p = pyramid()
        // Sample one DEM zoom deeper than the tile (about 10 m cells at z13), within the pack's zooms.
        val zd = (z + 1).coerceIn(p.minZoom, p.maxZoom)
        val scale = if (zd >= z) (1 shl (zd - z)).toDouble() else 1.0 / (1 shl (z - zd))
        val size = (p.tileSize * scale).toInt().coerceAtLeast(16)
        val margin = MARGIN_PX
        val w = size + 2 * margin
        val grid = p.window(zd, (x * size) - margin, (y * size) - margin, w, w)
        if (grid.values.all { it.isNaN() }) return bytes.also { noDem.incrementAndGet() }
        val extent = layer.extent.toDouble()
        val perUnit = size / extent // DEM pixels per tile unit
        val dem = LineTicks.bilinear(w, w) { i, j -> grid.values[j * w + i] }
        val r = CliffSides.orient(
            tile,
            { u, v -> dem(u * perUnit + margin, v * perUnit + margin) },
            offset = OFFSET_DEM_PX / perUnit,
            step = 1.0 / perUnit,
        )
        lines.addAndGet(r.lines.toLong())
        piecesReversed.addAndGet(r.reversedPieces.toLong())
        segmentsUndecided.addAndGet(r.segmentsUndecided.toLong())
        if (!r.changed) return bytes
        tilesChanged.incrementAndGet()
        return r.tile.encode()
    }

    /** T127: drops the memo of rewritten tiles (they are on disk too); the bytes dropped. */
    fun trimMemory(): Long = synchronized(memo) { memo.values.sumOf { it.size.toLong() }.also { memo.clear() } }

    fun json(): Map<String, Any?> = mapOf(
        "tilesScanned" to tilesScanned.get(), "tilesWithCliffs" to tilesWithCliffs.get(), "tilesChanged" to tilesChanged.get(),
        "lines" to lines.get(), "piecesReversed" to piecesReversed.get(), "segmentsUndecided" to segmentsUndecided.get(),
        "noDem" to noDem.get(), "diskHits" to diskHits.get(), "diskWrites" to diskWrites.get(), "timing" to timing.json(),
    )

    companion object {
        /** The style draws cliffs from z12; tiles above that are passed through. */
        const val MIN_ZOOM = 11
        const val MARGIN_PX = 8
        /** Sample distance to each side of a cliff, in DEM pixels (about 25 m at z14). */
        const val OFFSET_DEM_PX = 2.5
    }
}
