package io.github.jasondorjeshort.dystopo.areas

/**
 * T417 (ADR 0074): an area too large for one download from the public vector source (more than
 * [AreaLimit.DIRECT_MAX_TILES] vector tiles, or more than [AreaLimit.DIRECT_MAX_BYTES] by the plan's estimate) cut into
 * parts, each downloaded on its own tap. Pure and stable: the same manifest (made from the same bounds, zooms and detail)
 * always gives the same parts, so a part's state survives restarts and updates.
 *
 * **The cut.** The grid is the area's deepest vector zoom [zoom]; its tile range there ([x0]..[x1], [y0]..[y1]) is split
 * row-major into rectangles: bands of whole tile rows, top to bottom, each band split left to right into column runs.
 * Every tile of the manifest, of any route and any zoom, has an anchor cell at [zoom]: a shallower tile its top-left
 * descendant, a deeper tile (elevation past the vector tiles) its ancestor, clamped into the range. The tile belongs to the
 * part whose rectangle holds its anchor, so a shallower tile shared by two parts' rectangles goes to the first of them in
 * row-major order (the one holding its top-left corner), and parts never overlap: no tile is planned twice. The columns of a
 * band are filled greedily while the vector tiles anchored in them stay within [PART_TILES] and [PART_BYTES] (the cap's own
 * figures less a tenth: the margin); the band height is the one of up to [MAX_BAND_TRIES] candidates that gives the fewest
 * parts (ties: fewer bands). A rectangle with no vector tile joins the part before it (or the first part), so no part is
 * elevation alone and the count follows the vector tiles. The elevation tiles go with their rectangles: a part held is the
 * map and its terrain over its own ground, though elevation is not under the cap.
 *
 * Within the limits ([needed] false) the cut is one part holding everything.
 *
 * **The act** (T461; the want's specification §8). Whether a want is cut is asked of the act's fetch, the tiles wanted and not
 * held ([WantUnion.diff], [WantUnion.fetchOf]), not of the whole area ([neededFor]): under the cap the act is one download
 * ([ofAct] gives one part). Over it the parts are the area's own, the cut equal to [of]'s, each fetching what it lacks
 * ([lacks]); a part that lacks nothing ([lackingTiles] zero) is saved with no tap ([firstLacking] passes it). A part's edge may
 * cross a cell: its masks are cut. No part's fetch passes the cap, being a share of a part within it.
 */
class AreaParts private constructor(
    /** The zoom of the grid: the manifest's deepest vector zoom. */
    val zoom: Int,
    val x0: Int, val x1: Int, val y0: Int, val y1: Int,
    /** Each band's first row, ascending ([y0] first). */
    private val bandY0: IntArray,
    /** Per band, each rectangle's first column, ascending (the range's [x0] first). */
    private val rectX0: Array<IntArray>,
    /** Per band and rectangle, its part (0-based). */
    private val rectPart: Array<IntArray>,
    /** The parts. */
    val count: Int,
    /** Per part, its vector tiles. */
    private val partTiles: IntArray,
    /** Per part, its vector tiles' estimated bytes ([AreaManifest.estimate]). */
    private val partBytes: LongArray,
) {
    /** The vector tiles of part [k]. */
    fun tiles(k: Int): Int = partTiles[k]

    /** The estimated vector bytes of part [k]. */
    fun bytes(k: Int): Long = partBytes[k]

    /** The part of tile [z]/[x]/[y] (any route, any zoom): the part whose rectangle holds its anchor cell. */
    fun partOf(z: Int, x: Int, y: Int): Int {
        val ay = anchor(y, z).coerceIn(y0.toLong(), y1.toLong()).toInt()
        val ax = anchor(x, z).coerceIn(x0.toLong(), x1.toLong()).toInt()
        val b = lastAtOrBelow(bandY0, ay)
        return rectPart[b][lastAtOrBelow(rectX0[b], ax)]
    }

    /** [z]/[x]/[y] is in one of the first [held] parts (all of them when [held] is [count] or more). */
    fun held(z: Int, x: Int, y: Int, held: Int): Boolean = held >= count || (held > 0 && partOf(z, x, y) < held)

    /** The tiles of [set] (a zoom's tiles of some route) in part [k], as rows. */
    fun filter(set: TileSet, k: Int): TileSet {
        if (count == 1) return set
        val out = TileSet(set.z)
        val s = zoom - set.z
        set.forEachRow { y, xs, xe ->
            val b = lastAtOrBelow(bandY0, anchor(y, set.z).coerceIn(y0.toLong(), y1.toLong()).toInt())
            val starts = rectX0[b]
            for (r in starts.indices) {
                if (rectPart[b][r] != k) continue
                // The rectangle's columns at the grid, the first and last open-ended (anchors are clamped into the range).
                val lo = if (r == 0) Long.MIN_VALUE else starts[r].toLong()
                val hi = if (r == starts.size - 1) Long.MAX_VALUE else starts[r + 1] - 1L
                val (a, c) = columnsAt(lo, hi, s)
                val from = maxOf(a, xs.toLong())
                val to = minOf(c, xe.toLong())
                if (from <= to) out.addRow(y, from.toInt(), to.toInt())
            }
        }
        return out
    }

    /** [item] with its tiles in part [k] alone, its estimate made again for them. */
    fun filter(item: TilesItem, k: Int): TilesItem {
        if (count == 1) return item
        val t = item.tiles.mapValues { (_, set) -> filter(set, k) }.filterValues { it.size > 0 }
        return TilesItem(item.route, item.ext, item.url, t, t.entries.sumOf { (z, set) -> set.size * AreaManifest.estimate(item.route, z) })
    }

    /** [m] with its tile items cut to part [k] (the other items as they are): what one part's download walks. */
    fun manifest(m: AreaManifest, k: Int): AreaManifest {
        require(k in 0 until count) { "part $k of $count" }
        if (count == 1) return m
        return m.copy(items = m.items.map { if (it is TilesItem) filter(it, k) else it })
    }

    /** T461: the tiles of [fetch] (an act's fetch, any route and zoom) in part [k]: what part [k] lacks. */
    fun lacks(fetch: CellSet, k: Int): CellSet {
        require(k in 0 until count) { "part $k of $count" }
        if (count == 1) return fetch
        val b = CellSet.Builder()
        for ((source, route) in fetch.routes) for (z in fetch.zooms(source, route)) b.add(source, route, filter(fetch.tiles(source, route, z), k))
        return b.build()
    }

    /** T461: the vector tiles of [fetch] in part [k] ([vectorTiles]); zero when the part lacks none, so it is saved with no tap. */
    fun lackingTiles(fetch: CellSet, k: Int): Long = vectorTiles(lacks(fetch, k))

    /** T461: the first part from [from] on whose share of [fetch] has vector tiles; [count] when none has. */
    fun firstLacking(fetch: CellSet, from: Int = 0): Int {
        for (k in maxOf(from, 0) until count) if (lackingTiles(fetch, k) > 0) return k
        return count
    }

    /** The rectangles of part [k] at [zoom], as `[x0, y0, x1, y1]` (inclusive, within the range). */
    fun rectangles(k: Int): List<List<Int>> {
        val out = ArrayList<List<Int>>()
        for (b in bandY0.indices) {
            val ya = bandY0[b]
            val yb = if (b == bandY0.size - 1) y1 else bandY0[b + 1] - 1
            for (r in rectX0[b].indices) if (rectPart[b][r] == k) {
                val xb = if (r == rectX0[b].size - 1) x1 else rectX0[b][r + 1] - 1
                out += listOf(rectX0[b][r], ya, xb, yb)
            }
        }
        return out
    }

    /** For a debug route: the grid, and per part its vector tiles, estimated bytes and rectangles. */
    fun json(): Map<String, Any?> = linkedMapOf(
        "count" to count, "zoom" to zoom, "range" to listOf(x0, y0, x1, y1), "bands" to bandY0.size,
        "maxTiles" to PART_TILES, "maxBytes" to PART_BYTES,
        "parts" to (0 until count).map { k -> linkedMapOf("part" to k + 1, "vectorTiles" to partTiles[k], "vectorBytes" to partBytes[k], "rectangles" to rectangles(k)) },
    )

    /** The anchor of tile coordinate [v] at zoom [z] on the grid at [zoom]: the top-left descendant, or the ancestor. */
    private fun anchor(v: Int, z: Int): Long = if (z <= zoom) v.toLong() shl (zoom - z) else (v shr (z - zoom)).toLong()

    /** The columns at a zoom [s] levels above the grid (below it when negative) whose anchors fall in [lo]..[hi] (open ends kept). */
    private fun columnsAt(lo: Long, hi: Long, s: Int): Pair<Long, Long> = if (s >= 0) {
        val step = 1L shl s
        val a = if (lo == Long.MIN_VALUE) Long.MIN_VALUE else floorDiv(lo + step - 1, step)
        val c = if (hi == Long.MAX_VALUE) Long.MAX_VALUE else floorDiv(hi, step)
        a to c
    } else {
        val t = -s
        val a = if (lo == Long.MIN_VALUE) Long.MIN_VALUE else lo shl t
        val c = if (hi == Long.MAX_VALUE) Long.MAX_VALUE else ((hi + 1) shl t) - 1
        a to c
    }

    companion object {
        /** A part's vector tiles at most: the cap's 3,000 less a tenth. */
        const val PART_TILES = AreaLimit.DIRECT_MAX_TILES * 9 / 10

        /** A part's vector bytes at most, by the plan's estimate: the cap's 50 MB less a tenth. */
        const val PART_BYTES = AreaLimit.DIRECT_MAX_BYTES * 9 / 10

        /** Band heights tried (for one to this many bands). */
        const val MAX_BAND_TRIES = 64

        /** True when [m] needs parts in direct mode: over [AreaLimit.DIRECT_MAX_TILES] vector tiles or [AreaLimit.DIRECT_MAX_BYTES] by its estimate. */
        fun needed(m: AreaManifest): Boolean = AreaLimit.overDirectCap(m.vectorTileCount.toLong()) || m.vectorBytes > AreaLimit.DIRECT_MAX_BYTES

        /** The parts of [m]: one part when it is within the cap ([needed] false), else the cut at [PART_TILES] and [PART_BYTES]. */
        fun of(m: AreaManifest): AreaParts = if (!needed(m)) whole(m.tiles(AreaManifest.ROUTE_OSM)) else cut(m, PART_TILES, PART_BYTES)

        /**
         * T461: the vector tiles of an act's [fetch]: every route but the elevation's (a view's tiles, under `peaks` until
         * T444b, are the public vector source's too).
         */
        fun vectorTiles(fetch: CellSet): Long {
            var n = 0L
            fetch.forEach { c -> if (c.key.route != AreaManifest.ROUTE_DEM) n += c.tiles }
            return n
        }

        /** T461: the estimated bytes of [fetch]'s vector tiles ([AreaManifest.estimate] of the vector route per zoom). */
        fun vectorBytes(fetch: CellSet): Long {
            var n = 0L
            fetch.forEach { c -> if (c.key.route != AreaManifest.ROUTE_DEM) n += c.tiles * AreaManifest.estimate(AreaManifest.ROUTE_OSM, c.key.z) }
            return n
        }

        /** T461: true when the act whose fetch is [fetch] needs parts in direct mode: over the cap by its own vector tiles or bytes. */
        fun neededFor(fetch: CellSet): Boolean = AreaLimit.overDirectCap(vectorTiles(fetch)) || vectorBytes(fetch) > AreaLimit.DIRECT_MAX_BYTES

        /**
         * T461: the parts of the act over [m] (the whole area's manifest) whose fetch is [fetch]: one part when the fetch is
         * within the cap ([neededFor] false), whatever the whole; else the area's own cut, equal to [of]'s.
         */
        fun ofAct(m: AreaManifest, fetch: CellSet): AreaParts = if (!neededFor(fetch)) whole(m.tiles(AreaManifest.ROUTE_OSM)) else cut(m, PART_TILES, PART_BYTES)

        /** The cut of [m] at [maxTiles] and [maxBytes] a part, needed or not (tests pass smaller figures). */
        fun cut(m: AreaManifest, maxTiles: Long, maxBytes: Long): AreaParts {
            val osm = m.tiles(AreaManifest.ROUTE_OSM)
            if (osm == null || osm.tiles.isEmpty()) return whole(osm)
            return cut(osm, maxTiles, maxBytes)
        }

        private fun whole(osm: TilesItem?): AreaParts {
            val z = osm?.zooms?.last ?: 0
            return AreaParts(z, 0, 0, 0, 0, intArrayOf(0), arrayOf(intArrayOf(0)), arrayOf(intArrayOf(0)), 1, intArrayOf(osm?.count ?: 0), longArrayOf(osm?.bytes ?: 0L))
        }

        /** The greedy cut of [osm]'s tiles (see the class comment). */
        private fun cut(osm: TilesItem, maxTiles: Long, maxBytes: Long): AreaParts {
            val zoom = osm.tiles.keys.max()
            var x0 = Int.MAX_VALUE; var x1 = Int.MIN_VALUE; var y0 = Int.MAX_VALUE; var y1 = Int.MIN_VALUE
            osm.tiles.getValue(zoom).forEachRow { y, xs, xe -> x0 = minOf(x0, xs); x1 = maxOf(x1, xe); y0 = minOf(y0, y); y1 = maxOf(y1, y) }
            val h = y1 - y0 + 1
            val w = x1 - x0 + 1
            // The vector tiles by anchor row: the grid's own as spans, the shallower ones as points (clamped into the range).
            val spans = arrayOfNulls<ArrayList<Span>>(h)
            val points = arrayOfNulls<ArrayList<Pair<Int, Long>>>(h)
            for ((z, set) in osm.tiles) {
                val est = AreaManifest.estimate(AreaManifest.ROUTE_OSM, z)
                val s = zoom - z
                set.forEachRow { y, xs, xe ->
                    val ay = ((y.toLong() shl s).coerceIn(y0.toLong(), y1.toLong()) - y0).toInt()
                    if (s == 0) (spans[ay] ?: ArrayList<Span>().also { spans[ay] = it }) += Span(xs - x0, xe - x0, est)
                    else for (x in xs..xe) {
                        val ax = ((x.toLong() shl s).coerceIn(x0.toLong(), x1.toLong()) - x0).toInt()
                        (points[ay] ?: ArrayList<Pair<Int, Long>>().also { points[ay] = it }) += ax to est
                    }
                }
            }
            var best: Plan? = null
            val tried = HashSet<Int>()
            for (bands in 1..minOf(h, MAX_BAND_TRIES)) {
                val bh = (h + bands - 1) / bands
                if (!tried.add(bh)) continue
                val p = plan(bh, h, w, spans, points, maxTiles, maxBytes)
                if (best == null || p.over < best.over || (p.over == best.over && (p.rects < best.rects || (p.rects == best.rects && p.starts.size < best.starts.size)))) best = p
            }
            val b = best!!
            // Parts: each rectangle with vector tiles opens one; one with none joins the part before it (or the first).
            var parts = 0
            val rectPart = Array(b.starts.size) { i -> IntArray(b.colStarts[i].size) }
            val tiles = ArrayList<Int>()
            val bytes = ArrayList<Long>()
            for (i in b.starts.indices) for (r in b.colStarts[i].indices) {
                if (b.tiles[i][r] > 0) { tiles += b.tiles[i][r].toInt(); bytes += b.bytes[i][r]; parts++ }
                rectPart[i][r] = maxOf(parts - 1, 0)
            }
            if (parts == 0) return whole(osm)
            return AreaParts(
                zoom, x0, x1, y0, y1, IntArray(b.starts.size) { b.starts[it] + y0 }, Array(b.starts.size) { i -> IntArray(b.colStarts[i].size) { b.colStarts[i][it] + x0 } },
                rectPart, parts, tiles.toIntArray(), bytes.toLongArray(),
            )
        }

        /** Tiles of the grid's zoom on one anchor row: columns [xs]..[xe] (relative), each of [bytes]. */
        private class Span(val xs: Int, val xe: Int, val bytes: Long)

        /** One band height's rectangles: per band its first row, its rectangles' first columns, tiles and bytes (all relative). */
        private class Plan(val starts: IntArray, val colStarts: Array<IntArray>, val tiles: Array<LongArray>, val bytes: Array<LongArray>) {
            val rects: Int get() = tiles.sumOf { t -> t.count { it > 0 } }
            /** Rectangles over the limits (a single column too tall for them): a band height with any is a last resort. */
            var over = 0
        }

        private fun plan(bh: Int, h: Int, w: Int, spans: Array<out List<Span>?>, points: Array<out List<Pair<Int, Long>>?>, maxTiles: Long, maxBytes: Long): Plan {
            val starts = ArrayList<Int>()
            val cols = ArrayList<IntArray>()
            val tiles = ArrayList<LongArray>()
            val bytes = ArrayList<LongArray>()
            val n = LongArray(w + 1)
            val nb = LongArray(w + 1)
            var ya = 0
            while (ya < h) {
                val yb = minOf(h, ya + bh)
                n.fill(0); nb.fill(0)
                // Per column of the band, its anchored vector tiles and bytes (spans by difference, points one by one).
                val dn = LongArray(w + 1)
                val db = LongArray(w + 1)
                for (y in ya until yb) {
                    spans[y]?.forEach { sp ->
                        dn[sp.xs] += 1; dn[sp.xe + 1] -= 1
                        db[sp.xs] += sp.bytes; db[sp.xe + 1] -= sp.bytes
                    }
                    points[y]?.forEach { (x, e) -> n[x] += 1; nb[x] += e }
                }
                var cn = 0L; var cb = 0L
                for (x in 0 until w) { cn += dn[x]; cb += db[x]; n[x] += cn; nb[x] += cb }
                // Greedy columns: a run grows while it stays within the limits (a run of one column always stands).
                val cs = ArrayList<Int>()
                val ts = ArrayList<Long>()
                val bs = ArrayList<Long>()
                var t = 0L; var b = 0L; var from = 0
                for (x in 0 until w) {
                    if (x > from && (t + n[x] > maxTiles || b + nb[x] > maxBytes)) {
                        cs += from; ts += t; bs += b
                        from = x; t = 0; b = 0
                    }
                    t += n[x]; b += nb[x]
                }
                cs += from; ts += t; bs += b
                starts += ya
                cols += cs.toIntArray()
                tiles += ts.toLongArray()
                bytes += bs.toLongArray()
                ya = yb
            }
            return Plan(starts.toIntArray(), cols.toTypedArray(), tiles.toTypedArray(), bytes.toTypedArray()).also { p ->
                p.over = tiles.indices.sumOf { i -> tiles[i].indices.count { r -> tiles[i][r] > maxTiles || bytes[i][r] > maxBytes } }
            }
        }

        private fun floorDiv(a: Long, b: Long): Long = if (a >= 0) a / b else -((-a + b - 1) / b)

        /** The last index of [a] (ascending, [a] first at or below [v]) whose value is at most [v]. */
        private fun lastAtOrBelow(a: IntArray, v: Int): Int {
            var lo = 0
            var hi = a.size - 1
            while (lo < hi) {
                val m = (lo + hi + 1) ushr 1
                if (a[m] <= v) lo = m else hi = m - 1
            }
            return lo
        }
    }
}
