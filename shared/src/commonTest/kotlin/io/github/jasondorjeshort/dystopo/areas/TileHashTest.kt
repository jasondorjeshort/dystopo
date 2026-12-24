package io.github.jasondorjeshort.dystopo.areas

import io.github.jasondorjeshort.dystopo.mvt.Feature
import io.github.jasondorjeshort.dystopo.mvt.Geometry
import io.github.jasondorjeshort.dystopo.mvt.Layer
import io.github.jasondorjeshort.dystopo.mvt.TilePoint
import io.github.jasondorjeshort.dystopo.mvt.Value
import io.github.jasondorjeshort.dystopo.mvt.VectorTile
import io.github.jasondorjeshort.dystopo.packs.Sha256
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals
import kotlin.test.assertNull

/**
 * T577: the tile's content hash. The pinned values were computed by a Python program written from the definition in
 * [TileHash]'s KDoc, with a protobuf reader of its own: they are in files on phones, so a failure here is a new
 * [TileHash.VERSION], never a new value.
 */
class TileHashTest {
    private fun bytes(hex: String) = ByteArray(hex.length / 2) { hex.substring(2 * it, 2 * it + 2).toInt(16).toByte() }
    private fun hex(b: ByteArray) = Sha256.toHex(b)

    /** Two layers and an empty one: ids, every kind of value, a tag table with an unused entry, a line of two parts, a polygon with a hole. */
    private val tile = bytes(
        "1a590a0577617465721226080112080000010102020303180322160900001a1400001413000f09040f1a000a0a0000090f1a01661a01641a01691a01622205" +
            "15000020402209199a9999999999b9bf220320940a220238012880401a98010a0e7472616e73706f72746174696f6e121c084d120400000101180222100914" +
            "2812c8010900d804090d0e0a0202121508031204020300021802220909c03e7f0a8740d0411a05636c6173731a046e616d651a0472c3a96622060a047061746822" +
            "140a124368656d696e2064e28099656e206861757422090a077072696d61727922023017220c0a0a6e65766572207573656428802078021a070a05656d707479",
    )
    private val png = bytes(
        "89504e470d0a1a0a0000000d49484452000000030000000208020000001216f14d0000001c49444154789c636050f5ca9fb2f31eb306836fd1f43d0fd9b4034a01" +
            "4355071ea9de5f1f0000000049454e44ae426082",
    )

    /** The hash of [b] as bytes (kind 0), from the definition. */
    private fun asBytes(b: ByteArray) = byteArrayOf(1) + Sha256().update("DYTH".encodeToByteArray() + byteArrayOf(1, 0)).update(b).digest().copyOf(15)

    @Test
    fun theValuesAreTheDocumentedOnes() {
        assertEquals("01a98a54574d7972ffa85563bcf82414", hex(TileHash.map(tile)))
        assertEquals("013207dd5c5cf4925220ce72b4038d86", hex(TileHash.elevation(png)))
        assertEquals("0142bf9711144b66fc15b86448e8f542", hex(TileHash.map("not a tile".encodeToByteArray())))
        assertEquals("0142bf9711144b66fc15b86448e8f542", hex(TileHash.elevation("not a tile".encodeToByteArray())))
        assertEquals("01c3ebb3ee3addfe83f2cd358a371fe4", hex(TileHash.map(ByteArray(0))), "a tile without a feature")
        assertEquals(TileHash.BYTES, TileHash.map(tile).size)
        assertContentEquals(TileHash.map(tile), TileHash.of(BlockLayer.MAP, tile))
        assertContentEquals(TileHash.elevation(png), TileHash.of(BlockLayer.ELEVATION, png))
    }

    /** T581: over the two hashes above with a tile the source has none of between them; the value by a Python program too. */
    @Test
    fun aBlocksHashIsTheDocumentedOne() {
        val tiles = listOf(TileHash.map(tile), null, TileHash.elevation(png))
        assertEquals("010abdbea2d86ab11aa32eabae69a7d3", hex(TileHash.block(tiles)))
        val another = TileHash.map(tile).also { it[0] = 2 }
        assertFailsWith<IllegalArgumentException> { TileHash.block(listOf(another)) }
    }

    private fun line(vararg p: Pair<Int, Int>) = p.map { (x, y) -> TilePoint(x, y) }
    private fun s(v: String) = Value.StringValue(v)

    private val roads = listOf(
        Feature(1, linkedMapOf("class" to s("path"), "name" to s("Ridge Trail"), "layer" to Value.IntValue(-1)), Geometry.Lines(listOf(line(0 to 0, 50 to 60, 4096 to 70)))),
        Feature(2, linkedMapOf("class" to s("primary"), "oneway" to Value.IntValue(1)), Geometry.Lines(listOf(line(10 to 0, 11 to 4096), line(5 to 5, 6 to 6)))),
        Feature(3, linkedMapOf("class" to s("path")), Geometry.Lines(listOf(line(0 to 9, 9 to 0)))),
        Feature(4, linkedMapOf("class" to s("path")), Geometry.Lines(listOf(line(0 to 9, 9 to 0)))),
    )
    private val peaks = listOf(
        Feature(9, linkedMapOf("ele" to Value.DoubleValue(4392.5), "name" to s("Columbia Crest")), Geometry.Points(line(7 to 7))),
        Feature(8, linkedMapOf("ele" to Value.FloatValue(1f)), Geometry.Points(line(70 to 70, 71 to 71))),
    )

    private fun hash(roads: List<Feature>, peaks: List<Feature> = this.peaks, extent: Int = 4096) =
        hex(TileHash.map(VectorTile(listOf(Layer("transportation", roads, extent), Layer("mountain_peak", peaks))).encode()))

    @Test
    fun twoBuildsOfOneContentHaveOneHash() {
        val expected = hash(roads)
        val random = Random(577)
        val seen = HashSet<String>()
        repeat(50) {
            // Another order of layers, features and properties (so other key and value tables), and other ids or none.
            fun other(l: List<Feature>) = l.shuffled(random).map { f ->
                f.copy(id = if (random.nextBoolean()) random.nextLong() else null, properties = f.properties.entries.shuffled(random).associate { it.key to it.value })
            }
            val layers = listOf(Layer("transportation", other(roads)), Layer("mountain_peak", other(peaks)), Layer("empty", emptyList())).shuffled(random)
            val encoded = VectorTile(layers).encode()
            seen += hex(encoded)
            assertEquals(expected, hex(TileHash.map(encoded)))
        }
        assertEquals(50, seen.size, "no two of them the same bytes")
    }

    @Test
    fun anIntegerIsItsValueWhateverItsWireType() {
        fun one(v: Value) = hash(listOf(roads[2].copy(properties = mapOf("n" to v))))
        assertEquals(one(Value.IntValue(7)), one(Value.UintValue(7)))
        assertEquals(one(Value.IntValue(7)), one(Value.SintValue(7)))
        assertEquals(one(Value.IntValue(-7)), one(Value.SintValue(-7)))
        val all = listOf(Value.IntValue(7), Value.IntValue(-7), Value.IntValue(-1), Value.UintValue(-1), Value.FloatValue(7f), Value.DoubleValue(7.0), s("7"), Value.BoolValue(true), Value.IntValue(1))
        assertEquals(all.size, all.map { one(it) }.toSet().size)
    }

    @Test
    fun aRealChangeIsAnotherHash() {
        fun first(f: Feature) = hash(listOf(f) + roads.drop(1))
        val a = roads[0]
        val changed = mapOf(
            "as it was" to hash(roads),
            "a vertex by one unit" to first(a.copy(geometry = Geometry.Lines(listOf(line(0 to 0, 50 to 61, 4096 to 70))))),
            "the line the other way" to first(a.copy(geometry = Geometry.Lines(listOf(line(4096 to 70, 50 to 60, 0 to 0))))),
            "a value" to first(a.copy(properties = a.properties + ("name" to s("Ridge Trai1")))),
            "a key" to first(a.copy(properties = a.properties - "layer")),
            "a feature less" to hash(roads.dropLast(1)),
            "the extent" to hash(roads, extent = 8192),
            "a line made two" to first(a.copy(geometry = Geometry.Lines(listOf(line(0 to 0, 50 to 60), line(50 to 60, 4096 to 70))))),
            "points for a line" to first(a.copy(geometry = Geometry.Points(line(0 to 0, 50 to 60, 4096 to 70)))),
            "a value moved to another feature" to hash(listOf(a.copy(properties = roads[1].properties), roads[1].copy(properties = a.properties)) + roads.drop(2)),
        )
        assertEquals(changed.size, changed.values.toSet().size, "$changed")
    }

    @Test
    fun damagedAndHostileTilesHaveAHashOfTheirBytes() {
        // Cut short, any byte changed: a value every time, never an error.
        val random = Random(1)
        for (source in listOf(tile, png)) {
            for (n in 0 until source.size) { TileHash.map(source.copyOf(n)); TileHash.elevation(source.copyOf(n)) }
            repeat(5000) {
                val b = source.copyOf()
                repeat(1 + random.nextInt(4)) { b[random.nextInt(b.size)] = random.nextInt().toByte() }
                assertEquals(1, TileHash.map(b)[0]); assertEquals(1, TileHash.elevation(b)[0])
            }
        }
        // A tag past its table, a line before its start, a command that is none.
        fun oneFeature(vararg feature: Int) = byteArrayOf(0x1a, (feature.size + 2).toByte(), 0x12, feature.size.toByte()) + ByteArray(feature.size) { feature[it].toByte() }
        for (bad in listOf(oneFeature(0x12, 2, 0, 0), oneFeature(0x22, 3, 10, 2, 2), oneFeature(0x22, 1, 3), oneFeature(0x12, 1, 0))) assertContentEquals(asBytes(bad), TileHash.map(bad))
        // Sizes claimed and never allocated: a gzip of 4 GiB, an image of 100,000 pixels a side.
        val bomb = bytes("1f8b080000000000000300") + ByteArray(20) + bytes("00000000ffffffff")
        assertContentEquals(asBytes(bomb), TileHash.map(bomb))
        val wide = png.copyOf().also { bytes("000186a0000186a0").copyInto(it, 16) }
        assertContentEquals(asBytes(wide), TileHash.elevation(wide))
        // Past the caps on bytes and on items.
        val long = ByteArray(TileHash.MAX_BYTES + 1)
        assertContentEquals(asBytes(long), TileHash.map(long))
        assertNotEquals(hex(asBytes(manyFeatures(TileHash.MAX_ITEMS))), hex(TileHash.map(manyFeatures(TileHash.MAX_ITEMS))))
        val many = manyFeatures(TileHash.MAX_ITEMS + 1)
        assertContentEquals(asBytes(many), TileHash.map(many))
    }

    /** One layer of [n] features of nothing, two bytes each. */
    private fun manyFeatures(n: Int): ByteArray {
        val size = 2 * n
        val head = byteArrayOf(0x1a, ((size and 0x7F) or 0x80).toByte(), (((size shr 7) and 0x7F) or 0x80).toByte(), (size shr 14).toByte())
        return ByteArray(head.size + size).also { b -> head.copyInto(b); for (i in 0 until n) b[head.size + 2 * i] = 0x12 }
    }

    @Test
    fun hashesOfTwoVersionsDoNotCompare() {
        val a = TileHash.map(tile)
        assertEquals(true, TileHash.same(a, a.copyOf()))
        assertEquals(false, TileHash.same(a, TileHash.map(ByteArray(0))))
        assertNull(TileHash.same(a, a.copyOf().also { it[0] = 2 }))
        assertNull(TileHash.same(a, ByteArray(0)))
    }
}
