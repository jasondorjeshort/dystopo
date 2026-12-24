package io.github.jasondorjeshort.dystopo.areas

import io.github.jasondorjeshort.dystopo.packs.Sha256
import io.github.jasondorjeshort.dystopo.png.Inflate
import io.github.jasondorjeshort.dystopo.png.PngDecoder

/**
 * T577 (ADR 0089 items 10 and 11): the content hash of a tile, [BYTES] bytes. The phone and the server call this one function
 * and keep its values in files for years (the block file's index, the server's listing, [the routing piece's key]
 * [io.github.jasondorjeshort.dystopo.routing.PieceKey]), so its definition is fixed here and in
 * `docs/reference/devtool-commands.md` › The tile's content hash. **Any change of a value is a new [VERSION].** `TileHashTest`
 * pins values computed by another program.
 *
 * Two tiles of the same content have the same hash, whatever their compression, the order of their layers, of the features in
 * a layer, of a feature's properties and of the key and value tables, and whatever ids the builder gave the features
 * (measured: of 684 tiles that differed between two weekly builds, 605 did so in ids alone). A vertex moved by one unit, a
 * changed tag, another order of a line's points or of a feature's parts is another content.
 *
 * The hash is byte 0 = [VERSION], then the first 15 bytes of SHA-256 over `"DYTH"`, the version, a kind and a body:
 *
 * - **kind 1, a vector tile** ([map]), decompressed first when it is gzip. Integers are unsigned LEB128 varints, a string is its
 *   length and its bytes as stored; "sorted" is by unsigned bytes, a prefix first. The body: the number of layers that have a
 *   feature, then those layers' encodings sorted. A layer: name, extent (4096 when absent), the keys its features use, sorted,
 *   each once (count, then strings), the values its features use, encoded, sorted, each once (count, then encodings), the
 *   number of features, the features' encodings sorted. A value: 1 and a string; 2 and a float's 4 bytes, 3 and a double's 8
 *   bytes (most significant first); 4 and an integer of 0 or more, 5 and `-1 - n` for a negative one (int, uint and sint
 *   alike); 6 and 0 or 1 for a boolean. A feature: one byte of geometry type (0 for an unknown one), the number of properties,
 *   per property the key's and the value's index in the sorted lists, by key (of a key given twice the last counts), the
 *   number of paths, and per path its number of points and their x and y as the tile stores them (zigzag differences to the
 *   point before, running on from path to path). Left out: ids, the spec version, ClosePath, how a path's commands are cut.
 * - **kind 2, an elevation tile** ([elevation]), an 8-bit RGB or RGBA PNG: width, height, then R, G and B of each pixel, row by
 *   row. Alpha is left out.
 * - **kind 0, anything else**: the bytes as given. So every input has a hash: a tile that does not decode, another image
 *   format, and one past the caps ([MAX_BYTES], [MAX_ITEMS], [MAX_SIDE]; the tiles may come from a hostile file, and nothing
 *   is allocated for one before its size is checked) still compare by their bytes.
 *
 * [block] (T581) is a block's hash, kind 3, over its tiles' hashes.
 *
 * The version is part of the hash, so a kept hash says which definition made it: [same] answers null, not "changed", for two
 * versions. A tile the source has none of has no hash (the callers keep a mark for it).
 */
object TileHash {
    /** Also in the mark of a finished pass over a pack's routing pieces (the server's `PieceStore`): a change makes every pack be done again. */
    const val VERSION = 1
    const val BYTES = 16

    /** A tile longer than this, decompressed, is hashed as bytes. The largest z14 tiles met are under 2 MiB. */
    const val MAX_BYTES = 8 shl 20

    /** A vector tile with more keys, values and features together than this is hashed as bytes. */
    const val MAX_ITEMS = 1 shl 19

    /** An elevation tile wider or higher than this is hashed as bytes. */
    const val MAX_SIDE = 1024

    /** The hash of a vector tile, plain or gzip. */
    fun map(tile: ByteArray): ByteArray {
        val body = try {
            val plain = if (isGzip(tile)) gunzip(tile) else tile
            require(plain.size <= MAX_BYTES) { "a tile of ${plain.size} bytes" }
            Canonical(plain).tile()
        } catch (_: IllegalArgumentException) {
            return digest(KIND_BYTES, tile)
        }
        return digest(KIND_MAP, body)
    }

    /** The hash of a Terrarium elevation tile. Always this project's own PNG and zlib code, so every platform sees the same pixels. */
    fun elevation(tile: ByteArray): ByteArray {
        val body = try {
            val h = PngDecoder.header(tile)
            require(h.width in 1..MAX_SIDE && h.height in 1..MAX_SIDE) { "an image of ${h.width} x ${h.height}" }
            val p = PngDecoder(Inflate.zlib).decode(tile)
            val out = Out(p.width * p.height * 3 + 8)
            out.varint(p.width.toLong()); out.varint(p.height.toLong())
            for (y in 0 until p.height) {
                var i = p.offset + y * p.rowStride
                for (x in 0 until p.width) { out.range(p.data, i, i + 3); i += p.channels }
            }
            out
        } catch (_: IllegalArgumentException) {
            return digest(KIND_BYTES, tile)
        }
        return digest(KIND_ELEVATION, body)
    }

    /** The hash of a tile of [layer]. */
    fun of(layer: BlockLayer, tile: ByteArray): ByteArray = when (layer) {
        BlockLayer.MAP -> map(tile)
        BlockLayer.ELEVATION -> elevation(tile)
    }

    /**
     * T581: the hash of a block from its [tiles]' hashes, every tile from the root to one depth in [BlockTiles.index]'s order;
     * null for one the source has none of, which counts as 16 zero bytes (no hash begins with 0). Another depth is another hash.
     */
    fun block(tiles: List<ByteArray?>): ByteArray {
        val body = ByteArray(tiles.size * BYTES)
        tiles.forEachIndexed { i, h -> h?.also { require(it.size == BYTES && it[0] == VERSION.toByte()) { "not a tile's hash" } }?.copyInto(body, i * BYTES) }
        return digest(KIND_BLOCK, body)
    }

    /** Whether two hashes stand for one content; null when they cannot tell (another [VERSION], or no hash of this kind). */
    fun same(a: ByteArray, b: ByteArray): Boolean? =
        if (a.size != BYTES || b.size != BYTES || a[0] != b[0]) null else a.contentEquals(b)

    private const val KIND_BYTES = 0
    private const val KIND_MAP = 1
    private const val KIND_ELEVATION = 2
    private const val KIND_BLOCK = 3

    private fun digest(kind: Int, body: Out) = digest(kind, body.data, body.size)
    private fun digest(kind: Int, body: ByteArray, size: Int = body.size): ByteArray {
        val sha = Sha256().update("DYTH".encodeToByteArray() + byteArrayOf(VERSION.toByte(), kind.toByte())).update(body, 0, size).digest()
        return ByteArray(BYTES) { if (it == 0) VERSION.toByte() else sha[it - 1] }
    }

    /** No vector tile begins so: 0x1f would be a field of wire type 7. */
    private fun isGzip(b: ByteArray) = b.size >= 18 && b[0] == 0x1f.toByte() && b[1] == 0x8b.toByte()

    /** One gzip member (RFC 1952), its size taken from its trailer and checked against the cap first. */
    private fun gunzip(b: ByteArray): ByteArray {
        fun u8(i: Int): Int { require(i < b.size) { "gzip: short" }; return b[i].toInt() and 0xFF }
        require(u8(2) == 8) { "gzip: method ${u8(2)}" }
        val flags = u8(3)
        var at = 10
        if (flags and 4 != 0) at += 2 + (u8(at) or (u8(at + 1) shl 8))
        if (flags and 8 != 0) { while (u8(at) != 0) at++; at++ }
        if (flags and 16 != 0) { while (u8(at) != 0) at++; at++ }
        if (flags and 2 != 0) at += 2
        var size = 0L
        for (i in 0 until 4) size = size or (u8(b.size - 4 + i).toLong() shl (8 * i))
        require(at < b.size - 8 && size <= MAX_BYTES) { "gzip: $size bytes" }
        return Inflate.raw(b, at, size.toInt())
    }

    /** The canonical body of one vector tile. Reads the wire format itself: the hash must not move with the decoder. */
    private class Canonical(private val buf: ByteArray) {
        private var items = 0

        fun tile(): Out {
            val r = In(buf, 0, buf.size)
            val layers = ArrayList<Out>()
            while (r.more) r.field { f, wire -> if (f == 3 && wire == 2) { layer(r.message())?.let { layers += it }; true } else false }
            layers.sortWith { a, b -> compare(a.data, 0, a.size, b.data, 0, b.size) }
            val out = Out(layers.sumOf { it.size.toLong() }.toInt() + 5)
            out.varint(layers.size.toLong())
            for (l in layers) out.range(l.data, 0, l.size)
            return out
        }

        private fun item() = require(++items <= MAX_ITEMS) { "more than $MAX_ITEMS items" }

        /** One layer's encoding; null when it has no feature. */
        private fun layer(r: In): Out? {
            var name = 0 to 0
            var extent = 4096
            val keys = Slices(buf); val values = Slices(Out(256)); val features = Slices(buf)
            while (r.more) r.field { f, wire ->
                when {
                    f == 1 && wire == 2 -> r.message().let { name = it.pos to it.end }
                    f == 2 && wire == 2 -> { item(); r.message().let { features.add(it.pos, it.end) } }
                    f == 3 && wire == 2 -> { item(); r.message().let { keys.add(it.pos, it.end) } }
                    f == 4 && wire == 2 -> { item(); val from = values.out!!.size; value(r.message(), values.out); values.add(from, values.out.size) }
                    f == 5 && wire == 0 -> extent = r.varint().toInt()
                    else -> return@field false
                }
                true
            }
            if (features.size == 0) return null
            // The tables may come after the features, so the properties are read now: which entries are used, then their order.
            val tags = Ints(); val commands = Ints()
            val keyUsed = BooleanArray(keys.size); val valueUsed = BooleanArray(values.size)
            for (i in 0 until features.size) {
                feature(features, i, tags, null)
                require(tags.size % 2 == 0) { "an odd number of tag integers" }
                for (k in 0 until tags.size step 2) {
                    require(tags[k] in 0 until keys.size && tags[k + 1] in 0 until values.size) { "a tag out of range" }
                    keyUsed[tags[k]] = true; valueUsed[tags[k + 1]] = true
                }
            }
            val out = Out(r.end - r.pos + 64)
            out.string(buf, name.first, name.second)
            out.varint(extent.toLong() and 0xFFFFFFFFL)
            val keyRank = keys.ranks(keyUsed) { n, order ->
                out.varint(n.toLong()); for (i in order) out.string(buf, keys.from[i], keys.to[i])
            }
            val valueRank = values.ranks(valueUsed) { n, order ->
                out.varint(n.toLong()); for (i in order) out.range(values.data, values.from[i], values.to[i])
            }
            val enc = Slices(Out(1024))
            val e = enc.out!!
            for (i in 0 until features.size) {
                val from = e.size
                e.u8(feature(features, i, tags, commands))
                // By key, then by place in the feature, so the last of a repeated key is the one that stays.
                val order = LongArray(tags.size / 2) { (keyRank[tags[2 * it]].toLong() shl 32) or it.toLong() }.also { it.sort() }
                fun lastOfItsKey(k: Int) = k == order.size - 1 || order[k + 1] shr 32 != order[k] shr 32
                e.varint(order.indices.count(::lastOfItsKey).toLong())
                for (k in order.indices) if (lastOfItsKey(k)) {
                    e.varint(order[k] shr 32); e.varint(valueRank[tags[2 * (order[k] and 0xFFFFFFFFL).toInt() + 1]].toLong())
                }
                geometry(commands, e)
                enc.add(from, e.size)
            }
            out.varint(features.size.toLong())
            for (i in enc.sorted(null)) out.range(enc.data, enc.from[i], enc.to[i])
            return out
        }

        /** Reads feature [i]'s tags and, when asked, its geometry commands; returns its geometry type. */
        private fun feature(features: Slices, i: Int, tags: Ints, commands: Ints?): Int {
            tags.clear(); commands?.clear()
            var type = 0
            val r = In(buf, features.from[i], features.to[i])
            while (r.more) r.field { f, wire ->
                when {
                    f == 2 && (wire == 0 || wire == 2) -> r.uint32s(wire, tags)
                    f == 3 && wire == 0 -> type = r.varint().toInt()
                    f == 4 && commands != null && (wire == 0 || wire == 2) -> r.uint32s(wire, commands)
                    else -> return@field false
                }
                true
            }
            return if (type in 1..3) type else 0
        }

        private fun value(r: In, out: Out) {
            var tag = 0
            var bits = 0L
            var text = 0 to 0
            while (r.more) r.field { f, wire ->
                when {
                    f == 1 && wire == 2 -> { tag = 1; r.message().let { text = it.pos to it.end } }
                    f == 2 && wire == 5 -> { tag = 2; bits = r.fixed(4) }
                    f == 3 && wire == 1 -> { tag = 3; bits = r.fixed(8) }
                    f == 4 && wire == 0 -> { bits = r.varint(); tag = if (bits < 0) 5 else 4 }
                    f == 5 && wire == 0 -> { bits = r.varint(); tag = 4 }
                    f == 6 && wire == 0 -> { bits = r.varint().let { (it ushr 1) xor -(it and 1L) }; tag = if (bits < 0) 5 else 4 }
                    f == 7 && wire == 0 -> { bits = if (r.varint() != 0L) 1L else 0L; tag = 6 }
                    else -> return@field false
                }
                true
            }
            require(tag != 0) { "a value with no field set" }
            out.u8(tag)
            when (tag) {
                1 -> out.string(buf, text.first, text.second)
                2 -> for (k in 3 downTo 0) out.u8((bits ushr (8 * k)).toInt())
                3 -> for (k in 7 downTo 0) out.u8((bits ushr (8 * k)).toInt())
                4 -> out.varint(bits)
                5 -> out.varint(-1 - bits)
                else -> out.u8(bits.toInt())
            }
        }

        private val pathPoints = Ints()

        /** The command stream as paths: how many points each has, then every point's two parameters as they stand. */
        private fun geometry(commands: Ints, out: Out) {
            pathPoints.clear()
            fun walk(each: (id: Int, at: Int, count: Int) -> Unit) {
                var i = 0
                while (i < commands.size) {
                    val c = commands[i++]
                    val count = c ushr 3
                    when (c and 7) {
                        1, 2 -> { require(i + 2L * count <= commands.size) { "geometry cut short" }; each(c and 7, i, count); i += 2 * count }
                        7 -> require(pathPoints.size > 0) { "ClosePath before any MoveTo" }
                        else -> throw IllegalArgumentException("geometry command ${c and 7}")
                    }
                }
            }
            walk { id, _, count ->
                if (id == 1) repeat(count) { pathPoints.add(1) }
                else if (count > 0) { require(pathPoints.size > 0) { "LineTo before any MoveTo" }; pathPoints[pathPoints.size - 1] += count }
            }
            out.varint(pathPoints.size.toLong())
            var path = 0
            var left = 0
            walk { _, at, count ->
                for (k in 0 until count) {
                    if (left == 0) { left = pathPoints[path++]; out.varint(left.toLong()) }
                    out.varint(commands[at + 2 * k].toLong() and 0xFFFFFFFFL)
                    out.varint(commands[at + 2 * k + 1].toLong() and 0xFFFFFFFFL)
                    left--
                }
            }
        }
    }

    private fun compare(a: ByteArray, a0: Int, a1: Int, b: ByteArray, b0: Int, b1: Int): Int {
        val n = minOf(a1 - a0, b1 - b0)
        for (i in 0 until n) {
            val d = (a[a0 + i].toInt() and 0xFF) - (b[b0 + i].toInt() and 0xFF)
            if (d != 0) return d
        }
        return (a1 - a0) - (b1 - b0)
    }

    /** Ranges of one buffer (the tile's own, or a growing [out]). */
    private class Slices private constructor(private val fixed: ByteArray?, val out: Out?) {
        constructor(buf: ByteArray) : this(buf, null)
        constructor(out: Out) : this(null, out)

        val from = Ints(); val to = Ints()
        val size: Int get() = from.size
        val data: ByteArray get() = fixed ?: out!!.data
        fun add(a: Int, b: Int) { from.add(a); to.add(b) }

        private fun compareAt(i: Int, j: Int) = compare(data, from[i], to[i], data, from[j], to[j])

        fun sorted(used: BooleanArray?): List<Int> = (0 until size).filter { used == null || used[it] }.sortedWith { i, j -> compareAt(i, j) }

        /** Each [used] range's place among the distinct ones, sorted; [write] gets their number and one range of each. */
        fun ranks(used: BooleanArray, write: (Int, List<Int>) -> Unit): IntArray {
            val rank = IntArray(size)
            val distinct = ArrayList<Int>()
            for (i in sorted(used)) {
                if (distinct.isEmpty() || compareAt(distinct.last(), i) != 0) distinct += i
                rank[i] = distinct.size - 1
            }
            write(distinct.size, distinct)
            return rank
        }
    }

    /** The protobuf wire format over a range of [buf]. */
    private class In(private val buf: ByteArray, var pos: Int, val end: Int) {
        val more: Boolean get() = pos < end

        private fun byte(): Int { require(pos < end) { "cut short" }; return buf[pos++].toInt() and 0xFF }

        fun varint(): Long {
            var v = 0L
            var shift = 0
            while (true) {
                val b = byte()
                v = v or ((b and 0x7F).toLong() shl shift)
                if (b and 0x80 == 0) return v
                shift += 7
                require(shift < 64) { "a varint over 10 bytes" }
            }
        }

        /** Least significant byte first. */
        fun fixed(n: Int): Long { var v = 0L; for (i in 0 until n) v = v or (byte().toLong() shl (8 * i)); return v }

        fun message(): In {
            val n = varint()
            require(n in 0..(end - pos).toLong()) { "a length past the end" }
            return In(buf, pos, pos + n.toInt()).also { pos += n.toInt() }
        }

        /** Reads one field's key and gives it to [take]; skips the field when that returns false. */
        inline fun field(take: (field: Int, wire: Int) -> Boolean) {
            val key = varint()
            require(key in 8..Int.MAX_VALUE.toLong()) { "field key $key" }
            val wire = (key and 7).toInt()
            if (take((key ushr 3).toInt(), wire)) return
            when (wire) {
                0 -> varint()
                1 -> fixed(8)
                2 -> message()
                5 -> fixed(4)
                else -> throw IllegalArgumentException("wire type $wire")
            }
        }

        /** One occurrence of a repeated uint32, packed or not. */
        fun uint32s(wire: Int, into: Ints) {
            if (wire == 0) { into.add(varint().toInt()); return }
            val m = message()
            while (m.more) into.add(m.varint().toInt())
        }
    }

    private class Ints {
        private var a = IntArray(16)
        var size = 0
            private set

        fun add(v: Int) { if (size == a.size) a = a.copyOf(size * 2); a[size++] = v }
        operator fun get(i: Int): Int = a[i]
        operator fun set(i: Int, v: Int) { a[i] = v }
        fun clear() { size = 0 }
    }

    private class Out(capacity: Int) {
        var data = ByteArray(capacity)
            private set
        var size = 0
            private set

        private fun room(n: Int) { if (size + n > data.size) data = data.copyOf(maxOf(data.size * 2, size + n)) }
        fun u8(v: Int) { room(1); data[size++] = v.toByte() }
        fun range(src: ByteArray, from: Int, to: Int) { room(to - from); src.copyInto(data, size, from, to); size += to - from }
        fun string(src: ByteArray, from: Int, to: Int) { varint((to - from).toLong()); range(src, from, to) }
        fun varint(value: Long) {
            var v = value
            while (v and 0x7FL.inv() != 0L) { u8((v.toInt() and 0x7F) or 0x80); v = v ushr 7 }
            u8(v.toInt())
        }
    }
}
