package io.github.jasondorjeshort.dystopo.mvt

import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * T600 (ADR 0089 item 5, amended 2026-12-24): a map tile joined from two copies, where the box of a clipped one (an old
 * download, an imported file) cuts it: the whole tile of the next copy, plus what that one lacks. Nothing is cut at the box
 * line, so there is no seam; the clipped copy's lines end where its data ends, as they did when it was drawn alone.
 *
 * - [addLayers]: the layers of a name the whole tile has not. The server's join too (`LiveTiles.osm`), layers only.
 * - [make]: the phone's, for the map view: the layers, in [LINES] the features of a class the whole tile has none of
 *   there (trails to z12, streams to z12 in public tiles), and one name for a lake that lies across the edge. At
 *   [STRETCH_ZOOMS] a public tile has some trails and not others: there the stretches of trail it has no line for come too, with their names.
 *
 * Tiles are uncompressed MVT bytes. A layer that gains nothing keeps its bytes. What does not parse adds nothing.
 */
object EdgeTile {
    /** The layers whose missing classes [make] adds. */
    val LINES = listOf("transportation", "waterway")

    /** The zooms where a public tile holds a part of the trails: a few long routes at z12, most at z13 (measured over a Rainier map's edge: half and 94%). */
    val STRETCH_ZOOMS = 12..13

    /** The classes [make] adds in stretches: a trail or track, which may be the one class in one copy and the other in the other. */
    private val TRAILS = setOf<Value>(Value.StringValue("path"), Value.StringValue("track"))

    /** The layer with the trails' and roads' names. */
    private const val NAMES = "transportation_name"

    /** One top-level layer of a tile: its name and its encoded bytes (field 3: tag, length, message), a tile by themselves. */
    class LayerBytes(val name: String, val bytes: ByteArray) {
        internal val layer: Layer by lazy { VectorTile.decode(bytes).layers.single() }
    }

    /**
     * Splits a tile into its layers without decoding features. Unknown top-level fields are skipped; a layer with no name is
     * `""`. Throws [IllegalArgumentException] on malformed input.
     */
    fun layers(tile: ByteArray): List<LayerBytes> {
        val out = ArrayList<LayerBytes>()
        val r = ProtoReader(tile)
        while (r.hasMore) {
            val start = r.position
            val key = r.readKey()
            if (ProtoReader.fieldNumber(key) == 3 && ProtoReader.wireType(key) == 2) {
                val name = nameOf(r.readMessage())
                out += LayerBytes(name, tile.copyOfRange(start, r.position))
            } else r.skip(ProtoReader.wireType(key))
        }
        return out
    }

    private fun nameOf(layer: ProtoReader): String {
        while (layer.hasMore) {
            val key = layer.readKey()
            if (ProtoReader.fieldNumber(key) == 1 && ProtoReader.wireType(key) == 2) return layer.readString()
            layer.skip(ProtoReader.wireType(key))
        }
        return ""
    }

    /**
     * [base] with the layers of [extra] whose names [base] does not have appended. Protobuf repeated fields concatenate, so the
     * result is a valid tile; a layer in both keeps only [base]'s copy (never two layers with one name). [base] itself when
     * nothing is added.
     */
    fun addLayers(base: ByteArray, extra: ByteArray): ByteArray {
        val add = try {
            val have = layers(base).map { it.name }.toSet()
            layers(extra).filter { it.name !in have }
        } catch (e: IllegalArgumentException) {
            return base
        }
        return if (add.isEmpty()) base else join(listOf(base) + add.map { it.bytes })
    }

    /**
     * The edge tile of the map view: [whole] and what it lacks of [clipped] (the class). [fromClipped] says whether the
     * neighbour dx, dy tiles away is drawn from the clipped copy alone: there that copy names the lakes, here [whole] does. [z] is the tiles' zoom.
     */
    fun make(whole: ByteArray, clipped: ByteArray, z: Int, fromClipped: (dx: Int, dy: Int) -> Boolean = { _, _ -> false }): ByteArray = try {
        val base = layers(whole)
        val extra = layers(clipped).associateBy { it.name }
        val names = base.map { it.name }.toSet()
        val made = base.map { b ->
            val e = extra[b.name]
            when {
                e == null -> b.bytes
                b.name in LINES -> append(b, missing(b.layer, e.layer, z in STRETCH_ZOOMS && b.name == "transportation"))
                b.name == NAMES && z in STRETCH_ZOOMS -> append(b, names(b.layer, e.layer))
                b.name == LineLabels.LAYER -> lakes(b, e.layer, fromClipped)
                else -> b.bytes
            }
        }
        join(made + extra.values.filter { it.name !in names }.map { it.bytes })
    } catch (e: IllegalArgumentException) {
        whole
    }

    /**
     * The features of [extra] of a class [base] has none of; none where the two count in different units. With [stretches] a trail
     * or track comes as far as [base] draws neither along it.
     */
    private fun missing(base: Layer, extra: Layer, stretches: Boolean): List<Feature> {
        if (base.extent != extra.extent) return emptyList()
        val have = base.features.mapTo(HashSet()) { it.properties["class"] }
        if (!stretches) return extra.features.filter { it.properties["class"] !in have }
        val drawn = Beside(base.features.filter { it.properties["class"] in TRAILS })
        return extra.features.mapNotNull { f -> if (f.properties["class"] in TRAILS) drawn.rest(f) else f.takeIf { it.properties["class"] !in have } }
    }

    /** The names of trails and tracks [base] has not, along no line it names. */
    private fun names(base: Layer, extra: Layer): List<Feature> {
        if (base.extent != extra.extent) return emptyList()
        val have = base.features.mapTo(HashSet()) { it.properties["name"] }
        val named = Beside(base.features)
        return extra.features.filter { it.properties["class"] in TRAILS && it.properties["name"] !in have }.mapNotNull(named::rest)
    }

    /**
     * The stretches of a line that no line of [features] runs along. Along is within [NEAR] of 4096 units: over a Rainier map's
     * edge tiles the same trail lies 0.7 units from itself in the two copies in the median at z12, 3.6 at 95% and 5 at worst,
     * and no other trail runs for [SEEN] units within 20.
     */
    private class Beside(features: List<Feature>) {
        private val cells = HashMap<Long, ArrayList<IntArray>>()

        init {
            for (f in features) for (l in (f.geometry as? Geometry.Lines)?.lines.orEmpty()) for (i in 1 until l.size) {
                val s = intArrayOf(l[i - 1].x, l[i - 1].y, l[i].x, l[i].y)
                anyCell(l[i - 1], l[i], NEAR) { cells.getOrPut(it) { ArrayList() } += s; false }
            }
        }

        /** Whether [f] is true of a cell the box round a to b touches, [margin] wider on every side. */
        private inline fun anyCell(a: TilePoint, b: TilePoint, margin: Int, f: (Long) -> Boolean): Boolean {
            for (cx in cell(minOf(a.x, b.x) - margin)..cell(maxOf(a.x, b.x) + margin)) for (cy in cell(minOf(a.y, b.y) - margin)..cell(maxOf(a.y, b.y) + margin)) if (f(key(cx, cy))) return true
            return false
        }

        private fun cell(v: Int) = v shr 7
        private fun key(cx: Int, cy: Int) = (cx.toLong() shl 32) or (cy.toLong() and 0xffffffffL)

        private fun near(x: Double, y: Double): Boolean = cells[key(floor(x).toInt() shr 7, floor(y).toInt() shr 7)]?.any { s ->
            val dx = (s[2] - s[0]).toDouble()
            val dy = (s[3] - s[1]).toDouble()
            val l = dx * dx + dy * dy
            val t = if (l == 0.0) 0.0 else (((x - s[0]) * dx + (y - s[1]) * dy) / l).coerceIn(0.0, 1.0)
            val ex = x - s[0] - t * dx
            val ey = y - s[1] - t * dy
            ex * ex + ey * ey <= NEAR * NEAR
        } == true

        /** [f] with what of its lines no line here runs along: [f] itself when that is all, null when nothing. Not a line: [f]. */
        fun rest(f: Feature): Feature? {
            val lines = (f.geometry as? Geometry.Lines)?.lines ?: return f
            if (cells.isEmpty()) return f
            val left = lines.flatMap(::rest)
            return if (left.isEmpty()) null else if (left == lines) f else f.copy(geometry = Geometry.Lines(left))
        }

        private fun rest(line: List<TilePoint>): List<List<TilePoint>> {
            // Most lines come near none here: told by the cells alone, which a cold start's first tiles need (a z12 tile's lines are long).
            if ((1 until line.size).none { i -> anyCell(line[i - 1], line[i], 0) { it in cells } }) return listOf(line)
            // The line's points, with one at least every STEP between them, each beside a line here or not.
            val points = ArrayList<TilePoint>()
            val own = ArrayList<Boolean>() // the line's own point, not one put between
            val at = ArrayList<Double>() // its distance along the line
            var along = 0.0
            for (i in line.indices) {
                if (i > 0) {
                    val a = line[i - 1]
                    val b = line[i]
                    val d = hypot((b.x - a.x).toDouble(), (b.y - a.y).toDouble())
                    val n = ceil(d / STEP).toInt()
                    for (k in 1 until n) { points += TilePoint(a.x + ((b.x - a.x) * k.toDouble() / n).roundToInt(), a.y + ((b.y - a.y) * k.toDouble() / n).roundToInt()); own += false; at += along + d * k / n }
                    along += d
                }
                points += line[i]; own += true; at += along
            }
            val free = BooleanArray(points.size) { !near(points[it].x.toDouble(), points[it].y.toDouble()) }
            if (free.all { it }) return listOf(line)
            // A trail that only crosses a line here stays whole there.
            runs(free, false) { a, b -> if (a > 0 && b < free.lastIndex && at[b] - at[a] < SEEN) for (i in a..b) free[i] = true }
            val out = ArrayList<List<TilePoint>>()
            runs(free, true) { a, b ->
                if (at[b] - at[a] >= SEEN) {
                    // One point further at either end, so it begins at the line it leaves.
                    val from = maxOf(0, a - 1)
                    val to = minOf(points.lastIndex, b + 1)
                    out += (from..to).filter { it == from || it == to || own[it] }.map { points[it] }
                }
            }
            return out
        }

        private inline fun runs(of: BooleanArray, value: Boolean, f: (Int, Int) -> Unit) {
            var i = 0
            while (i < of.size) {
                if (of[i] != value) { i++; continue }
                val a = i
                while (i < of.size && of[i] == value) i++
                f(a, i - 1)
            }
        }
    }

    /**
     * One name for a lake across the edge (T601: a public tile names it at the middle of its line, a map at its own point). The
     * tile that holds a label's point draws it, so of [base]'s labels those here are left out whose lake [extra] names in a
     * neighbour drawn [fromClipped], and of [extra]'s those here are added that [base] would draw in such a neighbour, or not at
     * all. [extra] shows the labels up to its buffer outside the tile, a quarter of a tile in the outdoors profile.
     */
    private fun lakes(base: LayerBytes, extra: Layer, fromClipped: (dx: Int, dy: Int) -> Boolean): ByteArray {
        val size = base.layer.extent
        if (extra.extent != size) return base.bytes
        fun label(f: Feature): TilePoint? = when (val g = f.geometry) {
            is Geometry.Points -> g.points.firstOrNull()
            is Geometry.Lines -> LineLabels.point(g, size)
            else -> null
        }
        fun same(a: Feature, b: Feature) = if (a.id != null && a.id == b.id) true else a.properties["name"].let { it != null && it == b.properties["name"] }
        fun here(p: TilePoint?) = p != null && LineLabels.inTile(p, size)
        fun there(p: TilePoint?) = p != null && !LineLabels.inTile(p, size) && fromClipped(p.x.floorDiv(size), p.y.floorDiv(size))
        val kept = base.layer.features.filterNot { b -> here(label(b)) && extra.features.any { same(it, b) && there(label(it)) } }
        val added = extra.features.filter { e -> here(label(e)) && base.layer.features.filter { same(it, e) }.let { l -> l.none { here(label(it)) } && (l.isEmpty() || l.any { there(label(it)) }) } }
        if (kept.size == base.layer.features.size && added.isEmpty()) return base.bytes
        return VectorTile(listOf(base.layer.copy(features = kept + added))).encode()
    }

    /**
     * [base] with [add] appended: its features' bytes stay as they are, and the keys, values and features that are new follow
     * them (repeated fields may come in any order). A feature that cannot be written (a ring with no area) is left out.
     */
    private fun append(base: LayerBytes, add: List<Feature>): ByteArray {
        if (add.isEmpty()) return base.bytes
        val body = ProtoReader(base.bytes).run { readKey(); readMessage() }
        val from = body.position
        val keys = HashMap<String, Int>()
        var keyCount = 0
        var valueCount = 0
        while (body.hasMore) {
            val key = body.readKey()
            when (ProtoReader.fieldNumber(key)) {
                3 -> keys.getOrPut(body.readString()) { keyCount }.also { keyCount++ }
                4 -> { valueCount++; body.skip(ProtoReader.wireType(key)) }
                else -> body.skip(ProtoReader.wireType(key))
            }
        }
        val out = ProtoWriter(base.bytes.size * 2)
        out.bytes(base.bytes, from, base.bytes.size)
        val values = HashMap<Value, Int>()
        for (f in add) {
            val geometry = try { MvtEncoder.encodeGeometry(f.geometry) } catch (e: IllegalArgumentException) { continue }
            val tags = IntArray(f.properties.size * 2)
            var i = 0
            for ((k, v) in f.properties) {
                tags[i++] = keys.getOrPut(k) { out.stringField(3, k); keyCount++ }
                tags[i++] = values.getOrPut(v) { out.messageField(4, MvtEncoder.encodeValue(v)); valueCount++ }
            }
            out.messageField(2, MvtEncoder.encodeFeature(f.id, tags, f.geometry.type, geometry))
        }
        return ProtoWriter(out.size + 8).apply { messageField(3, out) }.toByteArray()
    }

    /** The furthest two copies' lines of one trail lie apart, in units of a 4096 tile ([Beside]). */
    private const val NEAR = 6

    /** The shortest stretch that is added: three pixels of a tile drawn at 256. */
    private const val SEEN = 48

    /** How closely a line is looked at. */
    private const val STEP = 8

    private fun join(parts: List<ByteArray>): ByteArray {
        val out = ByteArray(parts.sumOf { it.size })
        var at = 0
        for (p in parts) {
            p.copyInto(out, at)
            at += p.size
        }
        return out
    }
}
