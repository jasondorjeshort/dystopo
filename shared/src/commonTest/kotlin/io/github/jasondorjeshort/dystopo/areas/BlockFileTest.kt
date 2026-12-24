package io.github.jasondorjeshort.dystopo.areas

import io.github.jasondorjeshort.dystopo.pmtiles.Compression
import io.github.jasondorjeshort.dystopo.pmtiles.TileIds
import io.github.jasondorjeshort.dystopo.pmtiles.TileType
import io.github.jasondorjeshort.dystopo.tiff.ByteRangeSource
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** T570: the block file and the trunk file, byte by byte. */
class BlockFileTest {
    private val meta = BlockMeta.of(
        "server-1", BlockVersion("v7", 1_790_000_000_000), BlockOrigin.PEER, "area-1",
        mapOf("credits" to "© OpenStreetMap contributors", "licence" to "ODbL-1.0", "profile" to "outdoors"),
    )
    private val map = BlockKey(BlockLayer.MAP, 11, 331, 722)
    private val dem = BlockKey(BlockLayer.ELEVATION, 13, 1326, 2889)

    /** Reads an array and remembers the reads; a read past the end is short, as a file's is. */
    private class Bytes(val b: ByteArray) : ByteRangeSource {
        val reads = ArrayList<Pair<Long, Int>>()
        override fun read(offset: Long, length: Int): ByteArray {
            reads += offset to length
            val from = offset.coerceIn(0, b.size.toLong()).toInt()
            return b.copyOfRange(from, minOf(b.size.toLong(), from + length.toLong()).toInt())
        }
    }

    private fun open(b: ByteArray) = BlockFile.open(Bytes(b), b.size.toLong())
    private fun openTrunk(b: ByteArray) = TrunkFile.open(Bytes(b), b.size.toLong())

    private fun tile(r: Random, n: Int = r.nextInt(400)): BlockTile {
        val by = HashBy.entries[r.nextInt(3)]
        return BlockTile(
            r.nextBytes(n), MapSchema.entries[r.nextInt(4)], r.nextInt(8) == 0, TileType.entries[r.nextInt(6)], Compression.entries[r.nextInt(5)],
            if (by == HashBy.NONE) null else r.nextBytes(16), by,
        )
    }

    private fun whole(key: BlockKey, depth: Int = key.deepest, r: Random = Random(1)) =
        (0 until BlockTiles.whole(key, depth).count).associateWith { BlockTile(r.nextBytes(50), MapSchema.OUTDOORS) }

    private fun same(a: BlockTile?, b: BlockTile?) {
        assertEquals(a == null, b == null)
        if (a == null || b == null) return
        assertEquals(a.bytes?.toList(), b.bytes?.toList())
        assertEquals(a.hash?.toList(), b.hash?.toList())
        assertEquals(listOf(a.schema, a.clipped, a.type, a.compression, a.hashBy), listOf(b.schema, b.clipped, b.type, b.compression, b.hashBy))
    }

    @Test
    fun aBlockReadsBackAsItWasWritten() = RandomAreas.property(80) { r ->
        val key = listOf(map, dem, BlockKey(BlockLayer.MAP, 9, 82, 180), BlockKey(BlockLayer.ELEVATION, 8, 41, 90))[r.nextInt(4)]
        val n = BlockTiles.whole(key, key.holds).count
        val tiles = (0 until n).filter { r.nextInt(5) > 0 }.associateWith { if (r.nextInt(6) == 0) BlockTile.NONE else tile(r) }
        val c = BlockContent(key, meta, r.nextLong(2_000_000_000_000), tiles, if (key.layer == BlockLayer.ELEVATION) r.nextInt(500) else null)
        val b = open(BlockFile.encode(c))
        assertEquals(key, b.key)
        assertEquals(meta, b.meta)
        assertEquals(listOf(c.depth, c.rank, c.fetchedAtMs, c.held), listOf(b.depth, b.rank, b.fetchedAtMs, b.held))
        for (i in 0 until n) same(tiles[i], b.tile(i))
        assertContentEquals(BlockFile.encode(c), BlockFile.encode(b.content()))
    }

    @Test
    fun whatCountsTowardsTheDepth() {
        val tiles = whole(map).toMutableMap()
        fun depth() = BlockContent(map, meta, 1, tiles).depth
        assertEquals(14, depth())
        tiles[84] = BlockTile.NONE // the source has none: complete all the same
        assertEquals(14, depth())
        tiles[84] = BlockTile(ByteArray(3), clipped = true)
        assertEquals(13, depth())
        tiles.remove(0)
        assertNull(depth())
        assertNull(open(BlockFile.encode(BlockContent(map, meta, 1, tiles))).depth)
        // A file's z15 is a level of its block; without it whole the block is still complete to z14.
        assertEquals(15, BlockContent(map, meta, 1, whole(map, 15)).depth)
        assertEquals(14, BlockContent(map, meta, 1, whole(map, 15) - 340).depth)
        assertFailsWith<IllegalArgumentException> { BlockContent(dem, meta, 1, mapOf(21 to BlockTile.NONE)) }
    }

    @Test
    fun theMapsRankIsItsMarksAndACutKeepsTheRest() {
        val c = BlockContent(map, meta, 5, whole(map))
        assertEquals(BlockPick.RANK_OUTDOORS, c.rank)
        assertEquals(BlockPick.RANK_PUBLIC, BlockContent(map, meta, 5, c.tiles + (84 to BlockTile(ByteArray(1), MapSchema.PUBLIC))).rank)
        val cut = c.cut(12)
        assertEquals(listOf<Any?>(12, 5, 5L), listOf(cut.depth, cut.tiles.size, cut.fetchedAtMs))
        assertEquals(77, BlockContent(dem, meta, 5, whole(dem), 77).cut(14).rank)
    }

    @Test
    fun oneReadHasTheHeadAndEqualTilesAreStoredOnce() {
        val file = BlockFile.encode(BlockContent(map, meta, 1, whole(map)))
        val source = Bytes(file)
        val b = BlockFile.open(source, file.size.toLong())
        assertEquals(listOf(0L to minOf(file.size, BlockFile.HEAD_READ)), source.reads)
        b.tile(84)
        assertEquals(2, source.reads.size)
        // The 341 tiles of a block down to z15 take a second read.
        val deep = BlockFile.encode(BlockContent(map, meta, 1, whole(map, 15)))
        assertEquals(2, Bytes(deep).also { BlockFile.open(it, deep.size.toLong()) }.reads.size)
        val sea = BlockTile(ByteArray(1000) { 7 })
        val water = BlockFile.encode(BlockContent(map, meta, 1, (0 until 85).associateWith { sea }))
        assertEquals(BlockFile.HEADER_BYTES + 85 * BlockFile.ENTRY_BYTES + meta.raw.size + 1000, water.size)
        assertEquals(1000, open(water).tile(40)!!.bytes!!.size)
    }

    /** The layout of docs/reference/block-format.md, at its offsets: a change here is a new format version. */
    @Test
    fun theBytesAreTheDocumentedOnes() {
        val hash = ByteArray(16) { (it + 1).toByte() }
        val c = BlockContent(
            BlockKey(BlockLayer.MAP, 9, 82, 180), BlockMeta.of("d"), 0x0102030405060708,
            mapOf(0 to BlockTile("123456789".encodeToByteArray(), MapSchema.OUTDOORS, true, TileType.MVT, Compression.GZIP, hash, HashBy.PHONE)),
        )
        val metaHex = """{"dataset":"d","origin":"source"}""".encodeToByteArray().toHex()
        val hex = "4459424b" + "00000001" + "01" + "01" + "09" + "ff" + "00000052" + "000000b4" + "0002" + "0028" +
            "0102030405060708" + "0000000000000092" + "00000001" + "00000021" + "0000000000000040" + "00000000" + HEAD_CRC +
            "0000000000000089" + "00000009" + "e3069283" + "01" + "01" + "03" + "01" + "02" + "02" + "0000" + "0102030405060708090a0b0c0d0e0f10" +
            metaHex + "313233343536373839"
        assertEquals(hex, BlockFile.encode(c).toHex())
    }

    private fun ByteArray.toHex() = joinToString("") { (it.toInt() and 0xFF).toString(16).padStart(2, '0') }

    @Test
    fun noFlippedByteAndNoCutIsServed() {
        val c = BlockContent(BlockKey(BlockLayer.ELEVATION, 13, 1326, 2889), meta, 9, whole(dem, 14), 3)
        val file = BlockFile.encode(c)
        for (i in file.indices) {
            val bad = file.copyOf().also { it[i] = (it[i].toInt() xor 0x10).toByte() }
            assertFailsWith<Exception>("byte $i") { open(bad).content() }.let { assertTrue(it is DamagedBlockException || it is DamagedTileException || it is NewerBlockException, "byte $i: $it") }
        }
        for (n in file.indices) assertFailsWith<DamagedBlockException>("$n bytes") { open(file.copyOf(n)) }
        assertFailsWith<DamagedBlockException> { open(file + 0) }
        assertFailsWith<DamagedBlockException> { openTrunk(file) }
        // One damaged tile spoils only its own read.
        val b = open(file.copyOf().also { it[file.size - 1] = (it[file.size - 1] + 1).toByte() })
        assertNotNull(b.tile(0))
        assertFailsWith<DamagedTileException> { b.tile(4) }
        assertFailsWith<DamagedTileException> { b.content() }
        assertFailsWith<DamagedTileException> { b.forRewrite(14) }
        assertEquals(setOf(0, 1, 2, 3), b.content(skipDamaged = true).tiles.keys)
        assertEquals(1, b.forRewrite(13).tiles.size) // the damaged level is the one that goes
    }

    /** Lengths that would be huge are refused before anything is allocated for them, whatever the checksum says. */
    @Test
    fun aLengthReadFromAFileIsCappedFirst() {
        val file = BlockFile.encode(BlockContent(dem, meta, 9, whole(dem), 3))
        val trunk = trunk(listOf(Triple(3, 1, 2) to BlockTile(ByteArray(5)))).first
        for ((bytes, open) in listOf<Pair<ByteArray, (ByteRangeSource, Long) -> Any>>(file to { s, n -> BlockFile.open(s, n) }, trunk to { s, n -> TrunkFile.open(s, n) })) {
            for (at in listOf(40, 44, 48)) for (v in listOf(0x7F, 0xFF)) {
                val bad = bytes.copyOf().also { b -> for (i in 0 until 4) b[at + i] = v.toByte() }
                val source = Bytes(bad)
                assertFailsWith<DamagedBlockException>("$v at $at") { open(source, bad.size.toLong()) }
                assertTrue(source.reads.all { it.second <= bytes.size }, "$v at $at: ${source.reads}")
            }
        }
    }

    @Test
    fun aNewerFormatIsNamedNotDamaged() {
        val file = BlockFile.encode(BlockContent(dem, meta, 9, whole(dem), 3)).also { it[7] = 2 }
        assertEquals(2, assertFailsWith<NewerBlockException> { open(file) }.version)
    }

    @Test
    fun theRecordKeepsWhatALaterAppAdds() {
        val raw = """{"dataset":"d","origin":"file","later":{"a":1}}""".encodeToByteArray()
        val m = BlockMeta.parse(raw)
        assertEquals(BlockOrigin.FILE, m.origin)
        val back = open(BlockFile.encode(BlockContent(dem, m, 1, whole(dem)).cut(13))).meta
        assertContentEquals(raw, back.raw)
        assertEquals(m.id, back.id)
        assertEquals(16, m.id.length)
        assertNotEquals(m.id, BlockMeta.of("d", origin = BlockOrigin.FILE).id)
        assertEquals("© OpenStreetMap contributors", BlockMeta.parse(meta.raw).record["credits"])
        for (bad in listOf("", "[]", "{}", """{"dataset":"d"}""", """{"dataset":"d","origin":3}""", """{"dataset":3,"origin":"file"}""")) {
            assertFailsWith<DamagedBlockException>(bad) { BlockMeta.parse(bad.encodeToByteArray()) }
        }
        assertFailsWith<IllegalArgumentException> { BlockMeta.of("d", record = mapOf("credits" to "x".repeat(BlockMeta.MAX_BYTES))) }
    }

    private fun trunk(tiles: List<Pair<Triple<Int, Int, Int>, BlockTile>>, header: ByteArray? = null, metadata: ByteArray? = null): Pair<ByteArray, Int> {
        val sink = ByteArrayLedgerSink()
        val w = TrunkFile.Writer(sink, BlockLayer.ELEVATION, meta, 11, 4)
        for ((at, t) in tiles) w.add(at.first, at.second, at.third, t)
        val head = w.finish(header, metadata)
        return sink.toByteArray().also { head.copyInto(it) } to w.tiles
    }

    @Test
    fun aTrunkFileHoldsWhatTheBlocksDoNot() {
        val r = Random(570)
        // z0 to z6 whole and part of z16, over several pages of the index.
        val ids = (0L until TileIds.zoomStart(7)).toList() + (0 until 900).map { TileIds.zoomStart(16) + 5_000_000L + it * 3 }
        val tiles = ids.map { id -> TileIds.toZxy(id).let { Triple(it.z, it.x, it.y) } to if (r.nextInt(9) == 0) BlockTile.NONE else tile(r, 1 + r.nextInt(60)) }
        val header = r.nextBytes(127)
        val metadata = r.nextBytes(3000)
        val (file, _) = trunk(tiles, header, metadata)
        val t = openTrunk(file)
        assertEquals(listOf<Any>(BlockLayer.ELEVATION, 4, 11L, meta), listOf(t.layer, t.rank, t.fetchedAtMs, t.meta))
        for ((at, tile) in tiles) {
            same(tile, t.tile(at.first, at.second, at.third))
            assertEquals(tile.counts, t.counts(at.first, at.second, at.third))
        }
        assertNull(t.tile(7, 0, 0))
        assertNull(t.counts(16, 0, 0))
        assertNull(t.tile(20, 1, 1))
        val seen = ArrayList<Triple<Int, Int, Int>>()
        t.forEach { z, x, y -> seen += Triple(z, x, y) }
        assertEquals(tiles.map { it.first }, seen)
        assertContentEquals(header, t.archiveHeader)
        assertContentEquals(metadata, t.archiveMetadata)
        // Without its header, as a stopped write leaves it.
        assertFailsWith<DamagedBlockException> { openTrunk(file.copyOf().also { b -> b.fill(0, 0, 64) }) }
    }

    /**
     * Every byte and every length of a small trunk file that has each part: the head, the record, tiles, the archive's header
     * and metadata, an index of two pages and their table. T597: a flipped byte is looked for where it must show (opening the
     * file, or reading the one tile it belongs to), not by reading every tile again for each byte, which took minutes.
     */
    @Test
    fun noFlippedByteAndNoCutOfATrunkFileIsServed() {
        val r = Random(571)
        val tiles = (0 until 260).map { i -> TileIds.toZxy(TileIds.zoomStart(8) + i).let { Triple(it.z, it.x, it.y) } to if (i % 9 == 0) BlockTile.NONE else tile(r, 1 + r.nextInt(12)) }
        val file = trunk(tiles, r.nextBytes(20), r.nextBytes(30)).first
        val entries = BlockFile.getU32(file, 40).toInt()
        val index = BlockFile.getU64(file, 48).toInt()
        val table = index + entries * TrunkFile.ENTRY_BYTES
        assertEquals(262, entries)
        // The entry each byte belongs to, its own or its tile's; -1 for what opening the file checks.
        val owner = IntArray(file.size) { -1 }
        for (e in 0 until entries) {
            val at = index + e * TrunkFile.ENTRY_BYTES
            owner.fill(e, at, at + TrunkFile.ENTRY_BYTES)
            if (e < 260 && tiles[e].second.bytes == null) continue
            val from = BlockFile.getU64(file, at + 8).toInt()
            owner.fill(e, from, from + BlockFile.getU32(file, at + 16).toInt())
        }
        val head = 64 + meta.raw.size
        for (i in file.indices) assertEquals(i in head until table, owner[i] >= 0, "byte $i belongs to a tile")
        val bad = file.copyOf()
        for (i in file.indices) {
            bad[i] = (file[i].toInt() xor 0x40).toByte()
            val e = owner[i]
            if (e < 0) {
                assertFailsWith<Exception>("byte $i") { openTrunk(bad) }.let { assertTrue(it is DamagedBlockException || it is NewerBlockException, "byte $i: $it") }
            } else {
                val t = openTrunk(bad)
                assertFailsWith<DamagedTileException>("byte $i") {
                    when (e) {
                        260 -> t.archiveHeader
                        261 -> t.archiveMetadata
                        else -> tiles[e].first.let { (z, x, y) -> t.tile(z, x, y) }
                    }
                }
            }
            bad[i] = file[i]
        }
        for (n in file.indices) assertFailsWith<DamagedBlockException>("$n bytes") { openTrunk(file.copyOf(n)) }
    }

    @Test
    fun anEmptyTrunkFileARunAndTheOrder() {
        val none = openTrunk(trunk(emptyList()).first)
        assertNull(none.tile(0, 0, 0))
        assertNull(none.archiveHeader)
        val sea = BlockTile(ByteArray(500) { 1 })
        val run = (0 until 200).map { i -> TileIds.toZxy(TileIds.zoomStart(16) + i).let { Triple(it.z, it.x, it.y) } to sea }
        val file = trunk(run).first
        assertTrue(file.size < 64 + meta.raw.size + 500 + 200 * TrunkFile.ENTRY_BYTES + 100, "${file.size} bytes")
        assertEquals(500, openTrunk(file).tile(16, run[150].first.second, run[150].first.third)!!.bytes!!.size)
        assertFailsWith<IllegalArgumentException> { trunk(run.reversed()) }
    }

    @Test
    fun aNameSaysWhatThePickNeeds() {
        for (n in listOf(BlockName(11, 331, 722, 14, 2, 1_790_000_000_000), BlockName(13, 0, 0, null, 0, 0), BlockName.trunk(7, 12))) assertEquals(n, BlockName.parse(n.toString()))
        assertEquals("11-331-722_14_2_1790000000000.dyb1", BlockName(11, 331, 722, 14, 2, 1_790_000_000_000).toString())
        for (bad in listOf("", "x.dyb1", "11-331-722_14_2_1.dyb1.0.tmp", "11-331-722_14_2_1.dyb2", "11-331-722_014_2_1.dyb1", "11-331-722_14_2.dyb1", "11-331_14_2_1.dyb1", "-1-331-722_14_2_1.dyb1", "trunk_1.dyt1", "11-331-722_14_2_1.dyt1", "tiles.index")) {
            assertNull(BlockName.parse(bad), bad)
        }
        assertEquals(2, BlockName.version("anything.dyb2"))
        assertNull(BlockName.version("11-331-722_14_2_1.dyb1.0.tmp"))
    }

    @Test
    fun crc32cIsTheStandardOne() {
        assertEquals(0xE3069283, Crc32c.of("123456789".encodeToByteArray()))
        assertEquals(0x8A9136AA, Crc32c.of(ByteArray(32)))
        assertEquals(0x62A8AB43, Crc32c.of(ByteArray(32) { -1 }))
        assertEquals(0x46DD794E, Crc32c.of(ByteArray(32) { it.toByte() }))
        val b = Random(3).nextBytes(100)
        for (cut in 0..100) assertEquals(Crc32c.of(b), Crc32c.finish(Crc32c.update(Crc32c.update(Crc32c.START, b, 0, cut), b, cut, 100 - cut)))
    }

    // ---- What a later version may add, and wrong numbers under a right checksum ----

    /** [file], a block, with [change] made to its bytes and its head's checksum made right again. */
    private fun resealed(file: ByteArray, change: (ByteArray) -> Unit): ByteArray = file.copyOf().also { b ->
        change(b)
        val head = 64 + BlockFile.getU32(b, 40).toInt() * BlockFile.getU16(b, 22) + BlockFile.getU32(b, 44).toInt()
        val covered = b.copyOfRange(0, 60) + b.copyOfRange(64, minOf(head, b.size))
        BlockFile.putU32(b, 60, Crc32c.of(covered))
    }

    /** [file] with [more] bytes after each entry, as a later version might write it. */
    private fun widened(file: ByteArray, more: Int): ByteArray {
        val n = BlockFile.getU32(file, 40).toInt()
        val index = 64 + n * 40
        val entries = (0 until n).map { i -> file.copyOfRange(64 + i * 40, 104 + i * 40).also { BlockFile.putU64(it, 0, BlockFile.getU64(it, 0) + n * more) } + ByteArray(more) { 0x5A } }
        val wide = entries.fold(file.copyOf(64)) { a, e -> a + e } + file.copyOfRange(index, file.size)
        return resealed(wide) { BlockFile.putU16(it, 22, 40 + more); BlockFile.putU64(it, 32, it.size.toLong()) }
    }

    @Test
    fun aLaterVersionsLongerEntriesAreReadAndNotRewritten() {
        val c = BlockContent(map, meta, 9, whole(map))
        val file = BlockFile.encode(c)
        assertTrue(open(file).rewritable)
        for (more in listOf(1, 8, 216)) {
            val b = open(widened(file, more))
            assertEquals(14, b.depth)
            for (i in 0 until 85) same(c.tiles[i], b.tile(i))
            assertFalse(b.rewritable)
            assertFailsWith<NotRewritableException> { b.forRewrite(12) }
        }
        assertFailsWith<DamagedBlockException> { open(widened(file, 217)) } // past the cap
        assertFailsWith<DamagedBlockException> { open(resealed(file) { BlockFile.putU16(it, 22, 39) }) }
    }

    @Test
    fun whatALaterVersionMarksIsNotDamage() {
        val file = BlockFile.encode(BlockContent(dem, meta, 9, whole(dem), 3))
        val entry = 64 + 4 * 40 // the fifth tile, z14
        // A state without a meaning here: not here, whatever the rest of the entry says; its neighbours are read.
        val state = open(resealed(file) { it[entry + 16] = 9; BlockFile.putU64(it, entry, -1) })
        assertNull(state.tile(4))
        assertNotNull(state.tile(3))
        assertEquals(15, state.depth) // what its writer counted
        assertFalse(state.held.has(4))
        assertFalse(state.rewritable)
        // Flags, codes, a hash maker, the spare bytes: the tile is read, the block not rewritten.
        for ((at, v) in listOf(17 to 2, 18 to 77, 19 to 77, 20 to 77, 21 to 9, 22 to 1)) {
            val b = open(resealed(file) { it[entry + at] = v.toByte() })
            assertNotNull(b.tile(4)?.bytes, "byte $at")
            assertFalse(b.rewritable, "byte $at")
        }
        assertFalse(open(resealed(file) { it[56] = 1 }).rewritable)
        // An origin: kept as it is written, and protected (BlockPlanTest).
        val m = BlockMeta.parse("""{"dataset":"d","origin":"satellite"}""".encodeToByteArray())
        assertEquals(BlockOrigin.UNKNOWN, m.origin)
        assertEquals(BlockOrigin.UNKNOWN, BlockMeta.parse("""{"dataset":"d","origin":"unknown"}""".encodeToByteArray()).origin)
        assertContentEquals(m.raw, open(BlockFile.encode(open(BlockFile.encode(BlockContent(dem, m, 1, whole(dem)))).forRewrite(13).cut(13))).meta.raw)
        assertFailsWith<IllegalArgumentException> { BlockMeta.of("d", origin = BlockOrigin.UNKNOWN) }
    }

    @Test
    fun wrongOffsetsAndLengthsUnderARightChecksum() {
        val file = BlockFile.encode(BlockContent(dem, meta, 9, whole(dem), 3))
        val entry = 64 + 4 * 40
        val changes = listOf<(ByteArray) -> Unit>(
            { BlockFile.putU64(it, entry, 0) }, // into the head
            { BlockFile.putU64(it, entry, file.size.toLong()) }, // past the end
            { BlockFile.putU64(it, entry, Long.MAX_VALUE) },
            { BlockFile.putU64(it, entry, -1) },
            { BlockFile.putU32(it, entry + 8, 0xFFFFFFFF) },
            { BlockFile.putU32(it, entry + 8, file.size.toLong()) },
        )
        for ((i, change) in changes.withIndex()) assertFailsWith<DamagedBlockException>("change $i") { open(resealed(file, change)) }
        // Within the file, on another tile's bytes: that tile alone.
        val b = open(resealed(file) { BlockFile.putU64(it, entry, BlockFile.getU64(it, entry) + 1) })
        assertFailsWith<DamagedTileException> { b.tile(4) }
        assertNotNull(b.tile(5))
        assertFailsWith<DamagedBlockException> { open(resealed(file) { it[11] = 13 }) } // a depth its tiles do not have
    }

    @Test
    fun contentAllocatesNoMoreThanTheFileHolds() {
        // Every entry on one large range: read once.
        val sea = BlockTile(ByteArray(100_000) { 7 })
        val shared = BlockFile.encode(BlockContent(map, meta, 1, (0 until 85).associateWith { sea }))
        val source = Bytes(shared)
        val b = BlockFile.open(source, shared.size.toLong())
        source.reads.clear()
        assertEquals(85, b.content().tiles.size)
        assertEquals(listOf(100_000), source.reads.map { it.second })
        // Ranges that lie over each other, each a little apart, so none is the same.
        val over = resealed(shared) { f -> for (i in 0 until 85) BlockFile.putU64(f, 64 + i * 40, BlockFile.getU64(f, 64 + i * 40) + i).also { BlockFile.putU32(f, 64 + i * 40 + 8, 99_000) } }
        val o = Bytes(over)
        val crafted = BlockFile.open(o, over.size.toLong())
        o.reads.clear()
        assertFailsWith<DamagedBlockException> { crafted.content() }
        assertEquals(emptyList(), o.reads)
    }

    @Test
    fun theSameFactsGiveOneSetInAnyOrder() {
        val a = BlockMeta.of("d", record = linkedMapOf("name" to "n", "credits" to listOf("b", "a"), "more" to linkedMapOf("y" to 1, "x" to 2)))
        val b = BlockMeta.of("d", record = linkedMapOf("more" to linkedMapOf("x" to 2, "y" to 1), "credits" to listOf("b", "a"), "name" to "n"))
        assertEquals(a, b)
        assertEquals(a.id, b.id)
        assertNotEquals(a.id, BlockMeta.of("d", record = mapOf("name" to "n", "credits" to listOf("a", "b"), "more" to mapOf("x" to 2, "y" to 1))).id) // a list has an order
    }

    /** As [theBytesAreTheDocumentedOnes], for a trunk file; the bytes were made apart from this code. */
    @Test
    fun aTrunkFilesBytesAreTheDocumentedOnes() {
        val sink = ByteArrayLedgerSink()
        val w = TrunkFile.Writer(sink, BlockLayer.ELEVATION, BlockMeta.of("d", origin = BlockOrigin.FILE), 11, 4)
        w.add(1, 0, 0, BlockTile("123456789".encodeToByteArray(), type = TileType.PNG))
        w.add(1, 0, 1, BlockTile.NONE)
        val head = w.finish("HH".encodeToByteArray(), "{}".encodeToByteArray())
        assertEquals(TRUNK, sink.toByteArray().also { head.copyInto(it) }.toHex())
    }

    /** [file], a trunk file, with [change] made to its index and every checksum over it made right again. */
    private fun trunkResealed(file: ByteArray, change: (ByteArray, Int) -> Unit): ByteArray = file.copyOf().also { b ->
        val n = BlockFile.getU32(b, 40).toInt()
        val meta = BlockFile.getU32(b, 44).toInt()
        val index = BlockFile.getU64(b, 48).toInt()
        val table = index + n * 48
        change(b, index)
        for (p in 0 until (n + 255) / 256) BlockFile.putU32(b, table + p * 12 + 8, Crc32c.of(b, index + p * 256 * 48, minOf(256, n - p * 256) * 48))
        BlockFile.putU32(b, 60, Crc32c.of(b.copyOfRange(0, 60) + b.copyOfRange(64, 64 + meta) + b.copyOfRange(table, b.size)))
    }

    @Test
    fun aDamagedPageOfATrunkFileCostsItsTilesOnly() {
        val ids = (0 until 600).map { TileIds.toZxy(TileIds.zoomStart(8) + it) }
        val file = trunk(ids.map { Triple(it.z, it.x, it.y) to BlockTile(ByteArray(3) { 1 }) }, ByteArray(127)).first
        val index = BlockFile.getU64(file, 48).toInt()
        fun check(name: String, bad: ByteArray, lost: IntRange) {
            val t = openTrunk(bad)
            for ((i, id) in ids.withIndex()) {
                if (i in lost) assertFailsWith<DamagedTileException>("$name, tile $i") { t.tile(id.z, id.x, id.y) } else assertNotNull(t.tile(id.z, id.x, id.y), "$name, tile $i")
            }
            var seen = 0
            assertEquals(lost.count(), t.forEach { _, _, _ -> seen++ }, name)
            assertEquals(600 - lost.count(), seen, name)
        }
        check("a flipped byte", file.copyOf().also { it[index + 300 * 48 + 9]++ }, 256 until 512)
        // Ids that go back, are negative or are not the table's, under right checksums.
        check("an id twice", trunkResealed(file) { b, at -> BlockFile.putU64(b, at + 300 * 48, BlockFile.getU64(b, at + 299 * 48)) }, 256 until 512)
        check("a negative id", trunkResealed(file) { b, at -> BlockFile.putU64(b, at + 10 * 48, -5) }, 0 until 256)
        check("not the table's first", trunkResealed(file) { b, at -> BlockFile.putU64(b, at + 256 * 48, 1) }, 256 until 512)
        // An offset out of the file is that tile's own.
        val one = openTrunk(trunkResealed(file) { b, at -> BlockFile.putU64(b, at + 5 * 48 + 8, Long.MAX_VALUE) })
        assertFailsWith<DamagedTileException> { one.tile(ids[5].z, ids[5].x, ids[5].y) }
        assertNotNull(one.tile(ids[6].z, ids[6].x, ids[6].y))
        // An id past every tile's that this version does not know is passed over.
        val later = openTrunk(trunkResealed(file) { b, at -> BlockFile.putU64(b, at + 600 * 48, Long.MAX_VALUE - 7) })
        var seen = 0
        assertEquals(0, later.forEach { _, _, _ -> seen++ })
        assertEquals(600, seen)
        assertNull(later.archiveHeader)
    }

    @Test
    fun aTrunkFileWithLongerEntriesIsRead() {
        val ids = (0 until 300).map { TileIds.toZxy(TileIds.zoomStart(8) + it) }
        val file = trunk(ids.map { Triple(it.z, it.x, it.y) to BlockTile(ByteArray(3) { 1 }) }).first
        val index = BlockFile.getU64(file, 48).toInt()
        val wide = (0 until 300).fold(file.copyOf(index)) { a, i -> a + file.copyOfRange(index + i * 48, index + i * 48 + 48) + ByteArray(8) { 3 } }
        val table = ByteArray(24)
        for (p in 0..1) {
            BlockFile.putU64(table, p * 12, TileIds.zoomStart(8) + p * 256)
            BlockFile.putU32(table, p * 12 + 8, Crc32c.of(wide, index + p * 256 * 56, (if (p == 0) 256 else 44) * 56))
        }
        val out = wide + table
        BlockFile.putU16(out, 22, 56)
        BlockFile.putU64(out, 32, out.size.toLong())
        BlockFile.putU32(out, 60, Crc32c.of(out.copyOfRange(0, 60) + meta.raw + table))
        val t = openTrunk(out)
        for (id in ids) assertEquals(3, t.tile(id.z, id.x, id.y)!!.bytes!!.size)
    }

    private companion object {
        const val TRUNK = "4459424b00000001020200ff000000000000000000040030000000000000000b0000000000000138000000040000001f000000000000006c00000000785917c07b2264617461736574223a2264222c226f726967696e223a2266696c65227d31323334353637383948487b7d0000000000000001000000000000005f00000009e30692830100000201000000000000000000000000000000000000000000000000000002000000000000000000000000000000000200000001000000000000000000000000000000000000007ffffffffffffffe00000000000000680000000258c0371d0100000001000000000000000000000000000000000000007fffffffffffffff000000000000006a00000002297bd0aa0100000001000000000000000000000000000000000000000000000000000001d74e0c9a"
        const val HEAD_CRC = "a1b362fa" // computed apart from this code
    }
}
