package io.github.jasondorjeshort.dystopo.mvt

/**
 * T600 (ADR 0089 item 5, amended 2026-12-24): a map tile joined from two copies, where the box of a clipped one (an old
 * download, an imported file) cuts it: the whole tile of the next copy, plus what that one lacks. Nothing is cut at the box
 * line, so there is no seam; the clipped copy's lines end where its data ends, as they did when it was drawn alone.
 *
 * - [addLayers]: the layers of a name the whole tile has not. The server's join too (`LiveTiles.osm`), layers only.
 * - [make]: the phone's, for the map view: the layers, in [LINES] the features of a class the whole tile has none of
 *   there (trails to z12, streams to z12 in public tiles), and one name for a lake that lies across the edge.
 *
 * Tiles are uncompressed MVT bytes. A layer that gains nothing keeps its bytes. What does not parse adds nothing.
 */
object EdgeTile {
    /** The layers whose missing classes [make] adds. */
    val LINES = listOf("transportation", "waterway")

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
     * neighbour dx, dy tiles away is drawn from the clipped copy alone: there that copy names the lakes, here [whole] does.
     */
    fun make(whole: ByteArray, clipped: ByteArray, fromClipped: (dx: Int, dy: Int) -> Boolean = { _, _ -> false }): ByteArray = try {
        val base = layers(whole)
        val extra = layers(clipped).associateBy { it.name }
        val names = base.map { it.name }.toSet()
        val made = base.map { b ->
            val e = extra[b.name]
            when {
                e == null -> b.bytes
                b.name in LINES -> append(b, missing(b.layer, e.layer))
                b.name == LineLabels.LAYER -> lakes(b, e.layer, fromClipped)
                else -> b.bytes
            }
        }
        join(made + extra.values.filter { it.name !in names }.map { it.bytes })
    } catch (e: IllegalArgumentException) {
        whole
    }

    /** The features of [extra] of a class [base] has none of; none where the two count in different units. */
    private fun missing(base: Layer, extra: Layer): List<Feature> {
        if (base.extent != extra.extent) return emptyList()
        val have = base.features.mapTo(HashSet()) { it.properties["class"] }
        return extra.features.filter { it.properties["class"] !in have }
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
