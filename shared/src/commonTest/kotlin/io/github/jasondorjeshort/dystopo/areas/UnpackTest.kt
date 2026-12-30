package io.github.jasondorjeshort.dystopo.areas

import io.github.jasondorjeshort.dystopo.packs.PackPrecedence
import io.github.jasondorjeshort.dystopo.pmtiles.ByteSink
import io.github.jasondorjeshort.dystopo.pmtiles.Compression
import io.github.jasondorjeshort.dystopo.pmtiles.Directory
import io.github.jasondorjeshort.dystopo.pmtiles.Entry
import io.github.jasondorjeshort.dystopo.pmtiles.PmtilesHeader
import io.github.jasondorjeshort.dystopo.pmtiles.PmtilesReader
import io.github.jasondorjeshort.dystopo.pmtiles.PmtilesWriter
import io.github.jasondorjeshort.dystopo.pmtiles.TileIds
import io.github.jasondorjeshort.dystopo.pmtiles.TileType
import io.github.jasondorjeshort.dystopo.tiff.ByteRangeSource
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** T584: an archive into blocks and a trunk file, the account of it, and what the area of a file wants. */
class UnpackTest {
    private class Bytes(val b: ByteArray) : ByteRangeSource {
        override fun read(offset: Long, length: Int): ByteArray {
            val from = offset.coerceIn(0, b.size.toLong()).toInt()
            return b.copyOfRange(from, minOf(b.size.toLong(), from + length.toLong()).toInt())
        }
    }

    // A stand-in for gzip that common code can write: a mark, then the bytes.
    private val pack: (ByteArray) -> ByteArray = { byteArrayOf(7) + it }
    private val unpack: (ByteArray) -> ByteArray = { require(it.isNotEmpty() && it[0] == 7.toByte()) { "not packed" }; it.copyOfRange(1, it.size) }
    private fun open(b: ByteArray) = UnpackArchive.open(Bytes(b), mapOf(Compression.GZIP to unpack))

    /** The square of the tests: Rainier's z11 tile and what lies under it. */
    private val square = BlockKey(BlockLayer.MAP, 11, 331, 722)
    private val world = listOf(-180.0, -85.051129, 180.0, 85.051129)

    private fun archive(
        tiles: Map<Long, ByteArray>, type: TileType = TileType.MVT, box: List<Double> = world, compressed: Boolean = true,
        metadata: String = """{"name":"Rainier","dystopo:profile":"outdoors","attribution":"<b>&copy; OpenStreetMap contributors</b>","planetiler:osm:osmosisreplicationtime":"2026-10-24T20:20:51Z"}""",
    ): ByteArray {
        val c = if (compressed) Compression.GZIP else Compression.NONE
        val w = PmtilesWriter(type, c, c, pack.takeIf { compressed }, initialLeafSize = 8, maxHeadBytes = 400)
        for ((id, b) in tiles) w.addTile(id, if (compressed) pack(b) else b)
        val out = ByteArrayLedgerSink()
        w.finish(ByteSink { b -> out.write(b, 0, b.size) }, metadata, box[0], box[1], box[2], box[3])
        return out.toByteArray()
    }

    /** Every tile at [zooms] under or over z/x/y, each of its own content. */
    private fun tiles(r: Random, zooms: IntRange, z: Int = 11, x: Int = 331, y: Int = 722): Map<Long, ByteArray> {
        val out = HashMap<Long, ByteArray>()
        for (t in zooms) {
            if (t <= z) out[TileIds.fromZxy(t, x shr z - t, y shr z - t)] = r.nextBytes(5 + r.nextInt(60))
            else for (dy in 0 until (1 shl t - z)) for (dx in 0 until (1 shl t - z)) out[TileIds.fromZxy(t, (x shl t - z) + dx, (y shl t - z) + dy)] = r.nextBytes(5 + r.nextInt(60))
        }
        return out
    }

    /** What the unpacker writes, kept as the files' bytes and read back from them alone. */
    private class Store(a: UnpackArchive, val meta: BlockMeta = a.meta("hash", "area")) : UnpackedTiles {
        val blocks = LinkedHashMap<BlockKey, ByteArray>()
        var trunk: ByteArray
        private val layer = a.layer

        init {
            val sink = ByteArrayLedgerSink()
            val w = TrunkFile.Writer(sink, layer, meta, 5, a.mapRank)
            a.fillTrunk(w)
            val head = w.finish(a.archiveHeader, a.archiveMetadata)
            trunk = sink.toByteArray().also { head.copyInto(it) }
            for (b in a.blocks()) a.content(b, meta, 5)?.let { assertNull(blocks.put(it.key, BlockFile.encode(it)), "a block twice") }
        }

        fun block(key: BlockKey) = blocks[key]?.let { BlockFile.open(Bytes(it), it.size.toLong()) }
        private fun trunk() = TrunkFile.open(Bytes(trunk), trunk.size.toLong())
        override fun tile(z: Int, x: Int, y: Int): BlockTile? {
            val key = BlockKey.of(layer, z, x, y)
            return if (key == null || key.isTrunk) trunk().tile(z, x, y) else block(key)?.tile(BlockTiles.index(key, z, x, y))
        }

        override val archiveHeader get() = trunk().archiveHeader
        override val archiveMetadata get() = trunk().archiveMetadata
    }

    private fun complete(b: ByteArray, store: (UnpackArchive) -> Store = { Store(it) }): Pair<Store, UnpackAccount> {
        val a = open(b)
        val s = store(a)
        val got = a.account(s)
        assertTrue(got.complete, "${got.missing} ${got.named} ${got.stored} of ${got.addressed}, header ${got.headerTiles}")
        return s to got
    }

    @Test
    fun everyTileGoesToItsBlockOrTheTrunkFileWithTheMapsZ15ALevelOfItsBlock() {
        val r = Random(584)
        val all = tiles(r, 0..15) + tiles(r, 11..14, 11, 332, 722) + tiles(r, 16..16, 14, 331 shl 3, 722 shl 3)
        val b = archive(all)
        val (s, got) = complete(b)
        assertEquals(all.size.toLong(), got.stored)
        assertEquals(0, got.clipped)
        assertEquals(setOf(square, square.copy(x = 332)), s.blocks.keys)
        assertEquals(listOf<Int?>(15, 14), s.blocks.keys.sortedBy { it.x }.map { s.block(it)!!.depth })
        assertEquals(BlockPick.RANK_OUTDOORS, s.block(square)!!.rank)
        // What the store then answers is the archive's tile, with its marks and a hash.
        val t = s.tile(15, 331 shl 4, 722 shl 4)!!
        assertEquals(listOf(MapSchema.OUTDOORS, TileType.MVT, Compression.GZIP, HashBy.PHONE), listOf(t.schema, t.type, t.compression, t.hashBy))
        assertContentEquals(pack(all.getValue(TileIds.fromZxy(15, 331 shl 4, 722 shl 4))), t.bytes)
        assertContentEquals(TileHash.map(unpack(t.bytes!!)), t.hash)
        // The header and the metadata as they were.
        assertContentEquals(b.copyOf(PmtilesHeader.SIZE), s.archiveHeader)
        assertEquals("Rainier", PmtilesReader.open(Bytes(b), mapOf(Compression.GZIP to unpack)).metadata()["name"])
        assertEquals("© OpenStreetMap contributors", s.meta.record["credits"])
        assertEquals(1_792_873_251_000, s.meta.version.dataMs)
        assertEquals(BlockOrigin.FILE, s.meta.origin)
    }

    @Test
    fun aFileThatStopsAtZ13() {
        val (map, _) = complete(archive(tiles(Random(1), 8..13)))
        assertEquals(13, map.block(square)!!.depth)
        val dem = tiles(Random(2), 8..13)
        val (s, got) = complete(archive(dem, TileType.PNG, compressed = false, metadata = "{}"))
        assertEquals(dem.size.toLong(), got.stored)
        assertEquals(16, s.blocks.size) // z13 is the elevation's root
        assertTrue(s.blocks.keys.all { s.block(it)!!.depth == 13 })
    }

    /** One entry, many tiles: over the end of a zoom, over blocks, and from the trunk into the blocks. */
    @Test
    fun aRunIsAsManyTilesAsItSpans() {
        val sea = byteArrayOf(1, 2, 3)
        val run = listOf(TileIds.zoomStart(13) - 5 until TileIds.zoomStart(13) + 7, TileIds.zoomStart(14) - 10 until TileIds.zoomStart(14) + 41, TileIds.zoomStart(16) - 3 until TileIds.zoomStart(16) + 9)
        val b = archive(run.flatten().associateWith { sea }, TileType.PNG, compressed = false, metadata = "{}")
        val (s, got) = complete(b)
        assertEquals(3L to 75L, got.entries to got.addressed)
        for (id in run.flatten()) TileIds.toZxy(id).let { t -> assertContentEquals(sea, s.tile(t.z, t.x, t.y)!!.bytes, "$t") }
        // One block of the runs lost: its root and the four tiles under it are named, not the entries.
        val lost = BlockKey.of(BlockLayer.ELEVATION, 14, 0, 0)!!
        s.blocks.remove(lost)
        val after = open(b).account(s)
        assertFalse(after.complete)
        assertEquals(mapOf(UnpackGap.NOT_STORED to 5L), after.missing)
        assertEquals(listOf(13 to 1L, 14 to 4L).map { (z, n) -> UnpackMissing(TileIds.toZxy(TileIds.zoomStart(z)), n, UnpackGap.NOT_STORED) }, after.named)
    }

    @Test
    fun whatTheBoxCutsOrLeavesOutIsKeptAndNeverCounts() {
        val all = tiles(Random(3), 8..14)
        // A box over the west half of the square: its middle is a tile edge.
        val west = PackPrecedence.tileBounds(12, 331 * 2, 722 * 2)
        val south = PackPrecedence.tileBounds(12, 331 * 2, 722 * 2 + 1)
        val half = listOf(west.minLon, south.minLat, west.maxLon - 5e-7, west.maxLat) // its east edge just short of the next tiles
        val (s, got) = complete(archive(all, box = half))
        // z8 to z11 cross it; of z12, z13, z14 the east half lies outside.
        assertEquals(4L + 2 + 8 + 32, got.clipped)
        assertNull(s.block(square)!!.depth)
        assertFalse(s.tile(14, 331 shl 3, 722 shl 3)!!.clipped)
        assertTrue(s.tile(14, (331 shl 3) + 7, 722 shl 3)!!.clipped)
        // A box somewhere else, or none: everything is there, nothing counts.
        for (box in listOf(listOf(10.0, 50.0, 11.0, 51.0), listOf(0.0, 0.0, 0.0, 0.0), listOf(5.0, 5.0, -5.0, -5.0))) {
            val (o, all2) = complete(archive(all, box = box))
            assertEquals(all.size.toLong(), all2.clipped)
            assertNull(o.block(square)!!.depth)
        }
        // An archive of whole upstream tiles has them whole where its box crosses them.
        val (w, whole) = complete(archive(all, box = half, metadata = """{"provenance":["openfreemap"]}"""))
        assertEquals(2L + 8 + 32, whole.clipped)
        assertEquals(11, w.block(square)!!.depth)
        assertEquals(BlockPick.RANK_PUBLIC, w.block(square)!!.rank)
    }

    /** T587: an elevation file that keeps its edge tiles whole counts them as a map of whole tiles does; any other, a metadata of a vector map too, does not. */
    @Test
    fun anElevationFileWhoseEdgeTilesAreWholeHasThemWhole() {
        val all = tiles(Random(31), 12..14)
        val t = PackPrecedence.tileBounds(13, 331 * 4 + 1, 722 * 4 + 1)
        val cut = listOf(t.minLon - 0.001, t.minLat - 0.001, t.maxLon + 0.001, t.maxLat + 0.001) // one tile, and a little of its neighbours
        val inside = BlockKey(BlockLayer.ELEVATION, 13, 331 * 4 + 1, 722 * 4 + 1)
        fun of(metadata: String) = complete(archive(all, TileType.PNG, cut, compressed = false, metadata = metadata)).first
        for (whole in listOf("""{"source":"best","noDataMeters":0.0}""", """{"wholeTiles":true}""")) of(whole).let { s ->
            assertEquals(14, s.block(inside)!!.depth)
            assertEquals(13, s.block(inside.copy(x = inside.x + 1))!!.depth, whole) // what lies wholly past the box is of nobody
            assertFalse(s.tile(13, inside.x + 1, inside.y)!!.clipped)
            assertTrue(s.tile(13, inside.x + 2, inside.y)!!.clipped)
        }
        for (other in listOf("{}", """{"wholeTiles":false,"source":"best","noDataMeters":0.0}""", """{"provenance":["openfreemap"]}""")) of(other).let { s ->
            assertEquals(14, s.block(inside)!!.depth)
            assertNull(s.block(inside.copy(x = inside.x + 1))!!.depth, other)
        }
    }

    @Test
    fun aTileThatDoesNotDecodeCostsItselfAndIsNamed() {
        val all = tiles(Random(4), 8..14)
        val b = archive(all)
        val at = TileIds.fromZxy(13, 331 * 4 + 1, 722 * 4 + 2)
        val e = PmtilesReader.open(Bytes(b), mapOf(Compression.GZIP to unpack)).findEntry(at)!!
        val h = PmtilesHeader.decode(b)
        val bad = b.copyOf().also { it[(h.tileDataOffset + e.offset).toInt()] = 9 }
        val a = open(bad)
        val s = Store(a)
        val got = a.account(s)
        assertFalse(got.complete)
        assertFalse(got.worthRetrying)
        assertEquals(all.size - 1L, got.stored)
        assertEquals(listOf(UnpackMissing(TileIds.toZxy(at), 1, UnpackGap.UNDECODABLE)), got.named)
        assertEquals(12, s.block(square)!!.depth) // complete to above it
        assertNull(s.tile(13, 331 * 4 + 1, 722 * 4 + 2))
        // Cut short: what is there is taken, the rest named.
        val short = open(b.copyOf(b.size - 200))
        val left = short.account(Store(short))
        assertEquals(setOf(UnpackGap.UNREADABLE), left.missing.keys)
        assertEquals(all.size.toLong(), left.stored + left.missing.values.sum())
    }

    @Test
    fun theAccountIsOfTheStoreAndOfTheHeadersCount() {
        val b = archive(tiles(Random(5), 0..14))
        val a = open(b)
        fun gaps(change: (Store) -> Unit) = Store(a).also(change).let { a.account(it) }.also { assertFalse(it.complete) }.missing.keys
        assertEquals(setOf(UnpackGap.DAMAGED), gaps { s -> s.blocks.getValue(square).let { it[it.size - 1]++ } })
        assertEquals(setOf(UnpackGap.DAMAGED), gaps { s -> s.trunk.let { it[64 + s.meta.raw.size + 2]++ } })
        assertEquals(setOf(UnpackGap.DIFFERENT), gaps { s ->
            val c = s.block(square)!!.content()
            s.blocks[square] = BlockFile.encode(BlockContent(square, s.meta, 5, c.tiles + (3 to BlockTile(pack(byteArrayOf(1)), compression = Compression.GZIP))))
        })
        // The same content in another compression is equal; none at the source is not.
        val s = Store(a)
        val c = s.block(square)!!.content()
        s.blocks[square] = BlockFile.encode(BlockContent(square, s.meta, 5, c.tiles + (3 to BlockTile(unpack(c.tiles[3]!!.bytes!!)))))
        assertTrue(a.account(s).complete)
        s.blocks[square] = BlockFile.encode(BlockContent(square, s.meta, 5, c.tiles + (3 to BlockTile.NONE)))
        assertEquals(mapOf(UnpackGap.DIFFERENT to 1L), a.account(s).missing)
        // A header that claims a continent, or one less: not complete. One that does not say: the directory's count stands.
        for ((claims, ok) in listOf(130_000_000L to false, a.header.addressedTiles - 1 to false, 0L to true)) {
            val other = open(a.header.copy(addressedTiles = claims).encode() + b.copyOfRange(PmtilesHeader.SIZE, b.size))
            val got = other.account(Store(other))
            assertEquals(emptyMap(), got.missing)
            assertEquals(ok, got.complete, "$claims")
        }
        // The file's own header and metadata are part of it.
        assertFalse(a.account(object : UnpackedTiles by Store(a) { override val archiveMetadata: ByteArray? = null }).complete)
    }

    /** What the directory addresses is what the reader finds, whatever a hostile or careless writer put into it. */
    @Test
    fun theWalkFindsWhatTheReaderFinds() = RandomAreas.property(300) { r ->
        val base = TileIds.zoomStart(10 + r.nextInt(6)) - 100
        val data = ByteArray(64) { it.toByte() }
        fun entries(from: Long, n: Int): List<Entry> {
            var id = from
            return List(n) { Entry(id, r.nextInt(8) * 8L, 8, 1 + r.nextInt(12)).also { id += r.nextInt(14) } }
        }
        val leaves = ArrayList<ByteArray>()
        val root = ArrayList<Entry>()
        var id = base
        repeat(1 + r.nextInt(5)) {
            if (r.nextBoolean()) entries(id, 1 + r.nextInt(5)).let { root += it; id = it.last().tileId + r.nextInt(20) }
            else {
                // A leaf may begin before its own id or run past the next one's.
                val leaf = Directory.encode(entries(maxOf(0, id - r.nextInt(10)), 1 + r.nextInt(8)))
                root += Entry(id, leaves.sumOf { it.size }.toLong(), leaf.size, 0)
                leaves += leaf
                id += r.nextInt(40)
            }
        }
        val dir = Directory.encode(root)
        val leaf = leaves.fold(ByteArray(0)) { a, b -> a + b }
        val at = PmtilesHeader.SIZE.toLong()
        val h = PmtilesHeader(
            at, dir.size.toLong(), at + dir.size, 0, at + dir.size, leaf.size.toLong(), at + dir.size + leaf.size, 64, 0, 0, 0, true,
            Compression.NONE, Compression.NONE, TileType.PNG, 0, 16, -180.0, -85.051129, 180.0, 85.051129, 0, 0.0, 0.0,
        )
        val b = h.encode() + dir + leaf + data
        val reader = PmtilesReader.open(Bytes(b))
        val found = (base - 20 until base + 1000).filter { reader.findEntry(it) != null }
        val a = open(b)
        val s = Store(a)
        val got = a.account(s)
        assertTrue(got.complete, "${got.named}")
        assertEquals(found.size.toLong(), got.addressed)
        for (i in found) TileIds.toZxy(i).let { t -> assertContentEquals(reader.tileStored(t.z, t.x, t.y), s.tile(t.z, t.x, t.y)!!.bytes, "$t") }
        // A leaf that cannot be read is named, and never passes for complete.
        if (leaf.isNotEmpty()) {
            val torn = b.copyOf().also { it.fill(-1, h.leafDirectoriesOffset.toInt(), h.leafDirectoriesOffset.toInt() + leaf.size) }
            val lost = open(torn).let { it.account(Store(it)) }
            if (root.withIndex().any { (i, e) -> e.isLeaf && (i == root.size - 1 || root[i + 1].tileId > e.tileId) }) {
                assertTrue(UnpackGap.NO_DIRECTORY in lost.missing)
                assertFalse(lost.complete)
            }
        }
    }

    @Test
    fun theSpaceToldIsTheSpaceUsed() {
        for ((b, type) in listOf(archive(tiles(Random(6), 0..15)) to "map", archive(tiles(Random(7), 0..16), TileType.PNG, compressed = false) to "elevation")) {
            val a = open(b)
            val s = Store(a)
            val plan = a.plan(s.meta)
            assertEquals(s.blocks.values.sumOf { it.size.toLong() } + s.trunk.size, plan.bytes, type)
            assertEquals(s.blocks.size + 1, plan.files, type)
            assertEquals(a.header.addressedTiles, plan.tiles, type)
            assertTrue(plan.needBytes >= plan.diskBytes && plan.diskBytes >= plan.bytes, type)
            val rest = a.plan(s.meta, { it != s.blocks.keys.first() }, trunkHeld = true)
            assertEquals(s.blocks.values.first().size.toLong(), rest.bytes, type)
        }
    }

    @Test
    fun whatIsNoArchiveOfTilesIsRefused() {
        val b = archive(tiles(Random(8), 8..12))
        assertFailsWith<UnpackRefusedException> { open(b.copyOf(100)) }
        assertFailsWith<UnpackRefusedException> { open(ByteArray(5000)) }
        assertFailsWith<UnpackRefusedException> { open(archive(tiles(Random(8), 8..9), TileType.JPEG)) }
        assertFailsWith<UnpackRefusedException> { open(b.copyOf().also { it[98] = Compression.ZSTD.code.toByte() }) }
    }

    /** The trunk file is byte for byte the one the writer made when it held its index in one array. */
    @Test
    fun theWritersIndexInPagesChangesNoByte() {
        val r = Random(9)
        val meta = BlockMeta.of("d", origin = BlockOrigin.FILE)
        for (n in listOf(0, 1, 253, 254, 255, 256, 257, 511, 2000)) {
            var id = 0L
            var bytes = ByteArray(3)
            val tiles = List(n) {
                id += 1 + r.nextInt(5)
                if (r.nextInt(3) > 0) bytes = r.nextBytes(r.nextInt(40))
                id to if (r.nextInt(9) == 0) BlockTile.NONE else BlockTile(bytes, MapSchema.entries[r.nextInt(4)], r.nextBoolean(), TileType.PNG, hash = r.nextBytes(16))
            }
            val sink = ByteArrayLedgerSink()
            val spilled = ByteArrayLedgerSink()
            val w = TrunkFile.Writer(sink, BlockLayer.ELEVATION, meta, 11, 4, object : TrunkFile.IndexSpill {
                override fun write(bytes: ByteArray, offset: Int, length: Int) = spilled.write(bytes, offset, length)
                override fun read(at: Long, length: Int) = spilled.toByteArray().copyOfRange(at.toInt(), at.toInt() + length)
            })
            for ((i, t) in tiles) TileIds.toZxy(i).let { w.add(it.z, it.x, it.y, t) }
            val head = w.finish(ByteArray(127) { 1 }, ByteArray(300) { 2 })
            val now = sink.toByteArray().also { head.copyInto(it) }
            assertContentEquals(inOneArray(meta, tiles + listOf(Long.MAX_VALUE - 1 to BlockTile(ByteArray(127) { 1 }), Long.MAX_VALUE to BlockTile(ByteArray(300) { 2 }))), now, "$n tiles")
        }
    }

    /** T570's writer, as it was. */
    private fun inOneArray(meta: BlockMeta, tiles: List<Pair<Long, BlockTile>>): ByteArray {
        val out = ByteArrayLedgerSink()
        fun put(b: ByteArray) = out.write(b, 0, b.size)
        put(ByteArray(BlockFile.HEADER_BYTES))
        put(meta.raw)
        val index = ByteArray(tiles.size * 48)
        var last: ByteArray? = null
        var lastAt = 0L
        for ((i, t) in tiles.withIndex()) {
            t.second.bytes?.let {
                if (last?.contentEquals(it) != true) {
                    lastAt = out.size.toLong()
                    last = it
                    put(it)
                }
            }
            BlockFile.putU64(index, i * 48, t.first)
            BlockFile.putEntry(index, i * 48 + 8, t.second, lastAt)
        }
        val at = out.size.toLong()
        val pages = (tiles.size + 255) / 256
        val table = ByteArray(pages * 12)
        for (p in 0 until pages) {
            index.copyInto(table, p * 12, p * 256 * 48, p * 256 * 48 + 8)
            BlockFile.putU32(table, p * 12 + 8, Crc32c.of(index, p * 256 * 48, minOf(256, tiles.size - p * 256) * 48))
        }
        put(index)
        put(table)
        val head = BlockFile.Header(BlockFile.KIND_TRUNK, BlockLayer.ELEVATION, 0, 0, 0, null, 4, 11, out.size.toLong(), tiles.size, meta.raw.size, at).encode(meta.raw, table)
        return out.toByteArray().also { head.copyInto(it) }
    }

    // ---- The area of a file ----

    private val day = 24L * 3600 * 1000

    /** What a file might hold on and around the ground of the areas: blocks whole, clipped (complete to nothing) or shallow, and trunk tiles. */
    private fun file(r: Random): Map<BlockKey, BlockCopy> = RandomAreas.wanted(RandomAreas.areas(r, 3)).walk().filter { r.nextInt(4) > 0 }.associate { (key, _) ->
        val depth = listOf(null, key.z, (key.z..key.holds).random(r), key.holds)[r.nextInt(4)]
        key to BlockCopy("file/$key", "hash", depth, listOf(BlockPick.RANK_UNKNOWN, BlockPick.RANK_OUTDOORS)[r.nextInt(2)], BlockVersion(), r.nextLong(900) * day, BlockOrigin.FILE, "file")
    }

    @Test
    fun noReleaseOfAnotherAreaTakesOrCutsWhatAFileBrought() = RandomAreas.property { r ->
        val held = file(r)
        val own = FileArea.wanted(held.keys)
        // Exactly what it holds: every unit to its deepest level, and none besides.
        for (key in held.keys) assertEquals(key.deepest, own.depth(key))
        assertEquals(held.keys, own.walk().map { it.first }.toSet())

        val areas = RandomAreas.areas(r, 3)
        val before = RandomAreas.wanted(areas)
        val after = RandomAreas.wanted(areas.drop(1).map { if (r.nextBoolean()) it.withZooms(8, 12) else it })
        val release = BlockRelease.of(before, after, 2)
        fun plan(wanted: BlockSet, file: Boolean = true) =
            BlockPlan(wanted, 3, 1_000 * day, { listOfNotNull(held[it]) }, { SourceOffer("public", BlockVersion("v2", 999 * day), BlockPick.RANK_PUBLIC) }, ownWanted = { id -> own.takeIf { file && id == "file" } })
        for ((key, copy) in held) {
            assertEquals(ReleaseAct.Keep, plan(after).act(release, key, copy), "$key complete to ${copy.depth}")
            assertTrue(plan(after).isProtected(key, copy))
            // One that names no area: nothing says it is free, whichever area goes.
            val nobodys = copy.copy(owner = null)
            for (rel in listOf(release, BlockRelease(3, own))) assertEquals(ReleaseAct.Keep, plan(after, file = false).act(rel, key, nobodys))
            assertTrue(plan(after, file = false).isProtected(key, nobodys))
            // The source's copy of the same ground is another matter: the file wants its own.
            val theirs = copy.copy(id = "s", dataset = "public", depth = key.deepest, origin = BlockOrigin.SOURCE, owner = null)
            if (release.blocks.has(key, key.z) && after.depth(key) == null) assertEquals(ReleaseAct.Delete, plan(after).act(release, key, theirs))
        }
        // The file's own area removed: all of it goes but what another area wants.
        val removed = BlockRelease(3, own)
        for ((key, copy) in held) {
            val left = after.depth(key)
            val act = plan(after, file = false).act(removed, key, copy)
            if (left == null) assertEquals(ReleaseAct.Delete, act) else assertTrue(act == ReleaseAct.Keep || act == ReleaseAct.Cut(left), "$key: $act")
        }
    }

    /**
     * What an area wants may have been asked before the last block was written: two files on the same ground, one of no area,
     * and a set that is short of some or all of the first's blocks. No commit and no release but the first's own takes from it.
     */
    @Test
    fun aFilesBlocksStayWhateverTheSetOfItsAreaSaysYet() = RandomAreas.property { r ->
        val one = file(r)
        val two = file(r).mapValues { (key, c) -> c.copy(id = "two/$key", dataset = "hash2", owner = "two") } +
            one.keys.filter { r.nextInt(3) == 0 }.associateWith { one.getValue(it).copy(id = "two/$it", dataset = "hash2", owner = "two") }
        val nobodys = one.filterKeys { r.nextInt(3) == 0 }.mapValues { (key, c) -> c.copy(id = "none/$key", dataset = "hash3", owner = null) }
        val copies = { key: BlockKey -> listOfNotNull(one[key], two[key], nobodys[key]) }
        val stale = FileArea.wanted(one.keys.filter { r.nextInt(3) == 0 })
        val others = RandomAreas.wanted(RandomAreas.areas(r, 2))
        fun plan(owners: Map<String, BlockSet>) =
            BlockPlan(others, 3, 1_000 * day, copies, { SourceOffer("public", BlockVersion("v2", 999 * day), BlockPick.RANK_OUTDOORS) }, ownWanted = { owners[it] })
        val both = plan(mapOf("file" to stale, "two" to FileArea.wanted(two.keys)))
        // The second file's area removed, or one that wanted all the ground: only what the second brought goes.
        val twoGone = plan(mapOf("file" to stale))
        val everything = BlockSet.of(one.keys + two.keys)
        for (key in one.keys + two.keys) {
            for (c in copies(key)) {
                assertTrue(both.isProtected(key, c), "$c")
                assertEquals(ReleaseAct.Keep, both.act(BlockRelease(3, everything), key, c), "$c")
                val act = twoGone.act(BlockRelease(3, everything), key, c)
                if (c.owner != "two") assertEquals(ReleaseAct.Keep, act, "$c") else if (others.depth(key) == null) assertEquals(ReleaseAct.Delete, act, "$c")
            }
            // A better block of the source, and another file, free nothing of a file; what the user names goes, and no more.
            val source = BlockCopy("new", "public", key.deepest, BlockPick.RANK_OUTDOORS, BlockVersion("v2", 999 * day), 1_000 * day)
            for (arrived in listOf(source, source.copy(dataset = "hash4", origin = BlockOrigin.FILE, owner = "four"))) {
                (both.commit(key, arrived) as? CommitAct.Commit)?.let { assertEquals(emptyList(), it.frees) }
                for (named in copies(key)) (both.commit(key, arrived, setOf(named.id)) as? CommitAct.Commit)?.let { assertEquals(listOf(named), it.frees) }
            }
        }
    }

    @Test
    fun nothingIsEverFetchedForAFile() = RandomAreas.property { r ->
        val held = file(r)
        val own = FileArea.wanted(held.keys)
        val offers = listOf(
            SourceOffer("public", BlockVersion("v2", 999 * day), BlockPick.RANK_PUBLIC), SourceOffer("public", BlockVersion(), BlockPick.RANK_OUTDOORS),
            SourceOffer("server", BlockVersion("v9", 999 * day), BlockPick.RANK_OUTDOORS, listed = true), SourceOffer("server"),
        )
        for (offer in offers) {
            fun plan(wanted: BlockSet) = BlockPlan(wanted, 1, 1_000 * day, { listOfNotNull(held[it]) }, { offer }, ownWanted = { id -> own.takeIf { id == "file" } })
            // Alone on the phone: nothing, though the state of its blocks may be BETTER or MISSING.
            val alone = plan(Blocks.wanted(emptyList()))
            assertEquals(0, alone.toFetch().count() + alone.toRefresh().count())
            // Beside other areas: only what those want, to the depth they want.
            val others = RandomAreas.wanted(RandomAreas.areas(r, 2))
            for (need in plan(others).let { it.toFetch() + it.toRefresh() }) assertEquals(others.depth(need.key), need.depth)
            // And none of that replaces the file's copy.
            for ((key, _) in others.walk()) held[key]?.let { copy ->
                val act = plan(others).commit(key, BlockCopy("new", offer.dataset, key.deepest, BlockPick.RANK_OUTDOORS, offer.version, 1_000 * day))
                if (act is CommitAct.Commit) assertFalse(copy in act.frees)
            }
        }
    }
}
