package io.github.jasondorjeshort.dystopo.areas

import io.github.jasondorjeshort.dystopo.packs.Sha256
import io.github.jasondorjeshort.dystopo.pmtiles.Compression
import io.github.jasondorjeshort.dystopo.pmtiles.MiniJson
import io.github.jasondorjeshort.dystopo.pmtiles.TileIds
import io.github.jasondorjeshort.dystopo.pmtiles.TileType
import io.github.jasondorjeshort.dystopo.tiff.ByteRangeSource

/*
 * T570 (ADR 0089 item 4): the store's two files, written once and kept for years. A block file holds one [BlockKey] of one
 * dataset; a trunk file everything else an unpacked archive holds. The exact bytes, the caps and the reasons:
 * docs/reference/block-format.md, which changes with this file. Any change of the layout raises [BlockFile.VERSION].
 */

/** T570: the head or a block's index is not what was written (short, torn, a flipped bit): the file is set aside, never served. */
class DamagedBlockException(message: String) : Exception(message)

/** T570: one tile, or one page of a trunk file's index, is not what was written: only what it covers cannot be read. */
class DamagedTileException(message: String) : Exception(message)

/** T570: written by a newer app ([version]): left alone and reported. */
class NewerBlockException(val version: Long) : Exception("block format $version is newer than ${BlockFile.VERSION}")

/** T570: a file that holds what this version has no word for cannot be rewritten without losing it ([OpenBlock.rewritable]). */
class NotRewritableException(message: String) : Exception(message)

/** T570: who computed a tile's content hash. One function for both (T577's), so the two compare. */
enum class HashBy(val code: Int) { NONE(0), SERVER(1), PHONE(2) }

/**
 * T570: one tile of a block or a trunk file, or the fact that the source has none there ([bytes] null). The bytes are kept as
 * given, in [compression]. [clipped] marks a tile cut at an archive's edge: kept and drawn, never counted as held. [hash] is
 * the 16-byte content hash.
 */
class BlockTile(
    val bytes: ByteArray?,
    val schema: MapSchema = MapSchema.UNKNOWN,
    val clipped: Boolean = false,
    val type: TileType = TileType.UNKNOWN,
    val compression: Compression = Compression.NONE,
    val hash: ByteArray? = null,
    val hashBy: HashBy = if (hash == null) HashBy.NONE else HashBy.SERVER,
) {
    init {
        require(hash == null || hash.size == BlockFile.HASH_BYTES) { "a tile hash of ${hash?.size} bytes" }
        require((hash == null) == (hashBy == HashBy.NONE)) { "a hash and who made it go together" }
        require(bytes == null || bytes.size <= BlockFile.MAX_TILE) { "a tile of ${bytes?.size} bytes" }
    }

    /** Whether it counts towards the block's depth: whole, or known not to exist. */
    val counts: Boolean get() = !clipped

    companion object {
        /** Asked, and the source has none. */
        val NONE = BlockTile(null)
    }
}

/**
 * T570: what every file of one delivery shares: the [dataset] and [version] of [BlockCopy], where it came from, the [owner]
 * (the area a file or a peer's delivery was saved as) and the dataset's own [record] (`credits`, `licence`, `profile`, `name`,
 * whatever the caller keeps). Written as JSON, and carried byte for byte when a block is rewritten, so what a later app adds
 * is not lost. The keys of [record] are sorted, so the same facts are the same bytes. [id] is the hash of those bytes: the name of the folder that holds the files.
 */
class BlockMeta private constructor(
    val raw: ByteArray,
    val dataset: String,
    val version: BlockVersion,
    val origin: BlockOrigin,
    val owner: String?,
    val record: Map<String, Any?>,
) {
    val id: String = Sha256().update(raw).digest().take(ID_BYTES).joinToString("") { (it.toInt() and 0xFF).toString(16).padStart(2, '0') }

    override fun equals(other: Any?): Boolean = other is BlockMeta && raw.contentEquals(other.raw)
    override fun hashCode(): Int = raw.contentHashCode()
    override fun toString() = raw.decodeToString()

    companion object {
        private const val ID_BYTES = 8
        private val WRITTEN = listOf(BlockOrigin.SOURCE, BlockOrigin.FILE, BlockOrigin.PEER)

        /** The longest accepted: credits and a licence are a few hundred bytes. */
        const val MAX_BYTES = 64 * 1024

        fun of(
            dataset: String,
            version: BlockVersion = BlockVersion(),
            origin: BlockOrigin = BlockOrigin.SOURCE,
            owner: String? = null,
            record: Map<String, Any?> = emptyMap(),
        ): BlockMeta {
            require(dataset.isNotEmpty()) { "a dataset needs a key" }
            require(origin != BlockOrigin.PACK && origin != BlockOrigin.UNKNOWN) { "nothing of origin $origin is written" }
            val json = linkedMapOf<String, Any?>("dataset" to dataset, "origin" to origin.name.lowercase())
            version.name?.let { json["version"] = it }
            version.dataMs?.let { json["dataMs"] = it }
            owner?.let { json["owner"] = it }
            if (record.isNotEmpty()) json["record"] = sorted(record)
            val raw = MiniJson.encode(json).encodeToByteArray()
            require(raw.size <= MAX_BYTES) { "a dataset record of ${raw.size} bytes" }
            return BlockMeta(raw, dataset, version, origin, owner, record)
        }

        private fun sorted(v: Any?): Any? = when (v) {
            is Map<*, *> -> v.entries.sortedBy { it.key.toString() }.associate { it.key.toString() to sorted(it.value) }
            is Iterable<*> -> v.map { sorted(it) }
            else -> v
        }

        /** Keys it does not know are kept in [raw], an origin it does not know is [BlockOrigin.UNKNOWN]; throws [DamagedBlockException] on anything it cannot use. */
        fun parse(raw: ByteArray): BlockMeta = try {
            val m = MiniJson.parseObject(raw.decodeToString())
            @Suppress("UNCHECKED_CAST")
            BlockMeta(
                raw, (m["dataset"] as String).also { require(it.isNotEmpty()) }, BlockVersion(m["version"] as String?, (m["dataMs"] as Number?)?.toLong()),
                (m["origin"] as String).let { o -> WRITTEN.firstOrNull { it.name.lowercase() == o } ?: BlockOrigin.UNKNOWN },
                m["owner"] as String?, (m["record"] as Map<String, Any?>?).orEmpty(),
            )
        } catch (e: DamagedBlockException) {
            throw e
        } catch (e: Exception) {
            throw DamagedBlockException("the dataset record: ${e.message}")
        }
    }
}

/**
 * T570: one block (or one trunk tile, a block of one) before it is written. [tiles] is by [BlockTiles.index]; an index that is
 * missing is not held. [rank] is [BlockCopy.rank], the map's computed from the tiles' marks, the elevation's the caller's.
 */
class BlockContent(val key: BlockKey, val meta: BlockMeta, val fetchedAtMs: Long, val tiles: Map<Int, BlockTile>, rank: Int? = null) {
    val held: BlockTiles = tiles.entries.fold(BlockTiles()) { a, (i, t) -> if (t.counts) a.plus(i) else a }

    /** [BlockCopy.depth]: complete to this zoom by the tiles held. */
    val depth: Int? = held.depth(key)

    val rank: Int = rank ?: if (key.layer != BlockLayer.MAP) 0 else BlockPick.schemaRank(key) { z, x, y ->
        tiles[BlockTiles.index(key, z, x, y)]?.takeIf { it.bytes != null }?.schema
    }

    init {
        require(fetchedAtMs >= 0) { "fetchedAtMs $fetchedAtMs" }
        require(this.rank in 0..BlockFile.MAX_RANK) { "rank ${this.rank}" }
        require(tiles.keys.all { it in 0 until BlockTiles.whole(key, key.holds).count }) { "a tile outside $key" }
    }

    /** The same block without its levels under [depth] (less detail). */
    fun cut(depth: Int): BlockContent {
        val n = BlockTiles.whole(key, depth).count
        // The map's rank follows the tiles left; the elevation's is the dataset's.
        return BlockContent(key, meta, fetchedAtMs, tiles.filterKeys { it < n }, rank.takeIf { key.layer != BlockLayer.MAP })
    }

    /** The same block, fetched at [ms]. */
    fun at(ms: Long): BlockContent = if (ms == fetchedAtMs) this else BlockContent(key, meta, ms, tiles, rank)
}

/** T570: the block file ([encode], [open]) and what it shares with [TrunkFile]. */
object BlockFile {
    const val VERSION = 1L
    const val HEADER_BYTES = 64
    const val ENTRY_BYTES = 40
    const val HASH_BYTES = 16

    /** The largest index entry read: a later version may lengthen it, its first bytes staying as they are. */
    const val MAX_ENTRY_BYTES = 256
    const val MAX_RANK = 0xFFFF

    /** The largest tile: a 512 px elevation tile is under 1 MB. */
    const val MAX_TILE = 16 * 1024 * 1024

    /** What [open] reads at once: the head of a block of 85 tiles is about 4 kB, so one read has it. */
    const val HEAD_READ = 8 * 1024

    internal const val KIND_BLOCK = 1
    internal const val KIND_TRUNK = 2
    private const val NO_DEPTH = 0xFF
    private const val CRC_AT = 60
    private val MAGIC = "DYBK".encodeToByteArray()

    // The codes in the file; never the enums' order.
    private val LAYERS = mapOf(1 to BlockLayer.MAP, 2 to BlockLayer.ELEVATION)
    private val SCHEMAS = mapOf(0 to MapSchema.UNKNOWN, 1 to MapSchema.PUBLIC, 2 to MapSchema.MIXED, 3 to MapSchema.OUTDOORS)
    private const val ABSENT = 0
    private const val HELD = 1
    private const val NONE_AT_SOURCE = 2

    private fun <V> Map<Int, V>.code(v: V): Int = entries.first { it.value == v }.key

    /** The fixed header, which both files begin with. */
    internal class Header(
        val kind: Int, val layer: BlockLayer, val z: Int, val x: Int, val y: Int, val depth: Int?, val rank: Int,
        val fetchedAtMs: Long, val fileLength: Long, val entries: Int, val metaLength: Int, val indexOffset: Long,
        val entryBytes: Int = known(kind), val spare: Long = 0L,
    ) {
        /** With the checksum of itself and of [covered], what the head holds besides. */
        fun encode(vararg covered: ByteArray): ByteArray = ByteArray(HEADER_BYTES).also { b ->
            MAGIC.copyInto(b)
            putU32(b, 4, VERSION)
            b[8] = kind.toByte()
            b[9] = LAYERS.code(layer).toByte()
            b[10] = z.toByte()
            b[11] = (depth ?: NO_DEPTH).toByte()
            putU32(b, 12, x.toLong())
            putU32(b, 16, y.toLong())
            putU16(b, 20, rank)
            putU16(b, 22, entryBytes)
            putU64(b, 24, fetchedAtMs)
            putU64(b, 32, fileLength)
            putU32(b, 40, entries.toLong())
            putU32(b, 44, metaLength.toLong())
            putU64(b, 48, indexOffset)
            putU32(b, CRC_AT, headCrc(b, *covered))
        }

        companion object {
            fun known(kind: Int) = if (kind == KIND_BLOCK) ENTRY_BYTES else TrunkFile.ENTRY_BYTES

            /** [b]'s first bytes; the checksum is [checkHead]'s, once the rest of the head is read. */
            fun decode(b: ByteArray, size: Long, kind: Int): Header {
                if (b.size < HEADER_BYTES) throw DamagedBlockException("${b.size} bytes, no header")
                if (!MAGIC.indices.all { b[it] == MAGIC[it] }) throw DamagedBlockException("not a block file")
                val version = getU32(b, 4)
                if (version > VERSION) throw NewerBlockException(version)
                damagedUnless(version == VERSION) { "format $version" }
                damagedUnless(u8(b, 8) == kind) { "kind ${u8(b, 8)}" }
                val layer = LAYERS[u8(b, 9)] ?: throw DamagedBlockException("layer ${u8(b, 9)}")
                val length = getU64(b, 32)
                damagedUnless(length == size) { "$size bytes of $length" }
                val entryBytes = getU16(b, 22)
                damagedUnless(entryBytes in known(kind)..MAX_ENTRY_BYTES) { "entries of $entryBytes bytes" }
                val entries = getU32(b, 40)
                val meta = getU32(b, 44)
                damagedUnless(entries <= if (kind == KIND_BLOCK) MAX_ENTRIES else TrunkFile.MAX_ENTRIES) { "$entries entries" }
                damagedUnless(meta <= BlockMeta.MAX_BYTES) { "a dataset record of $meta bytes" }
                val x = getU32(b, 12)
                val y = getU32(b, 16)
                damagedUnless(x <= Int.MAX_VALUE && y <= Int.MAX_VALUE) { "tile $x/$y" }
                val at = getU64(b, 24)
                damagedUnless(at >= 0) { "fetched at $at" }
                return Header(kind, layer, u8(b, 10), x.toInt(), y.toInt(), u8(b, 11).takeIf { it != NO_DEPTH }, getU16(b, 20), at, length, entries.toInt(), meta.toInt(), getU64(b, 48), entryBytes, getU32(b, 56))
            }
        }
    }

    /** The tiles of the largest block (a map's down to z15). */
    private const val MAX_ENTRIES = 341L

    private fun headCrc(header: ByteArray, vararg covered: ByteArray): Long =
        covered.fold(Crc32c.update(Crc32c.START, header, 0, CRC_AT)) { c, b -> Crc32c.update(c, b, 0, b.size) }.let { Crc32c.finish(it) }

    internal fun checkHead(header: ByteArray, vararg covered: ByteArray) =
        damagedUnless(headCrc(header, *covered) == getU32(header, CRC_AT)) { "the head's checksum" }

    internal fun putEntry(b: ByteArray, at: Int, tile: BlockTile, offset: Long) {
        val bytes = tile.bytes
        if (bytes != null) {
            putU64(b, at, offset)
            putU32(b, at + 8, bytes.size.toLong())
            putU32(b, at + 12, Crc32c.of(bytes))
        }
        b[at + 16] = (if (bytes == null) NONE_AT_SOURCE else HELD).toByte()
        b[at + 17] = if (tile.clipped) 1 else 0
        b[at + 18] = SCHEMAS.code(tile.schema).toByte()
        b[at + 19] = tile.type.code.toByte()
        b[at + 20] = tile.compression.code.toByte()
        b[at + 21] = tile.hashBy.code.toByte()
        tile.hash?.copyInto(b, at + 24)
    }

    /** One index entry as read, whatever follows its known bytes left out; the tile stays in the file until [read]. */
    internal class Entry(b: ByteArray, at: Int, dataFrom: Long, dataTo: Long) {
        val offset = getU64(b, at)
        val length = getU32(b, at + 8)
        val crc = getU32(b, at + 12)
        private val state = u8(b, at + 16)
        private val clipped = u8(b, at + 17) and 1 != 0
        val schema = SCHEMAS[u8(b, at + 18)] ?: MapSchema.UNKNOWN
        private val type = TileType.of(u8(b, at + 19))
        private val compression = Compression.of(u8(b, at + 20))
        private val hashBy = HashBy.entries.firstOrNull { it.code == u8(b, at + 21) } ?: HashBy.NONE
        val hash = if (hashBy == HashBy.NONE) null else b.copyOfRange(at + 24, at + 24 + HASH_BYTES)

        /** Not here, or in a state only a later version knows. */
        val absent: Boolean = state != HELD && state != NONE_AT_SOURCE
        val counts: Boolean get() = !absent && !clipped
        val held: Boolean get() = state == HELD

        /** Whether its bytes lie among the file's tiles. */
        val inBounds: Boolean = !held || length <= MAX_TILE && offset in dataFrom..dataTo && length <= dataTo - offset

        val unknownState: Boolean get() = state > NONE_AT_SOURCE

        /** Whether [read] tells all the entry says, so that writing it again loses nothing. */
        val understood: Boolean = !unknownState && u8(b, at + 17) <= 1 && u8(b, at + 18) in SCHEMAS && TileType.of(u8(b, at + 19)).code == u8(b, at + 19) &&
            Compression.of(u8(b, at + 20)).code == u8(b, at + 20) && hashBy.code == u8(b, at + 21) && getU16(b, at + 22) == 0

        /** The tile; [bytes] when the caller has them already. Throws [DamagedTileException]. */
        fun read(source: ByteRangeSource, bytes: ByteArray? = null): BlockTile? {
            if (absent) return null
            if (!inBounds) throw DamagedTileException("a tile at $offset, $length bytes")
            val b = if (!held) null else bytes ?: source.read(offset, length.toInt())
            if (b != null && (b.size.toLong() != length || Crc32c.of(b) != crc)) throw DamagedTileException("a tile's checksum")
            return BlockTile(b, schema, clipped, type, compression, hash, hashBy)
        }
    }

    /** The whole file of [c]. Two tiles of the same bytes (open water) are stored once. */
    fun encode(c: BlockContent): ByteArray {
        // Every level down to the deepest that has a tile, so an entry's place is its index.
        val last = c.tiles.keys.maxOrNull() ?: 0
        val n = (c.key.z..c.key.holds).map { BlockTiles.whole(c.key, it).count }.first { it > last }
        val dataFrom = HEADER_BYTES + n * ENTRY_BYTES + c.meta.raw.size
        val index = ByteArray(n * ENTRY_BYTES)
        val data = ArrayList<ByteArray>()
        val seen = HashMap<Int, ArrayList<Pair<ByteArray, Long>>>()
        var end = dataFrom.toLong()
        for (i in 0 until n) {
            val tile = c.tiles[i] ?: continue
            var at = 0L
            tile.bytes?.let { bytes ->
                val alike = seen.getOrPut(bytes.contentHashCode()) { ArrayList(1) }
                at = alike.firstOrNull { it.first.contentEquals(bytes) }?.second ?: end.also {
                    alike += bytes to it
                    data += bytes
                    end += bytes.size
                }
            }
            putEntry(index, i * ENTRY_BYTES, tile, at)
        }
        require(end <= Int.MAX_VALUE) { "a block of $end bytes" }
        val key = c.key
        val header = Header(KIND_BLOCK, key.layer, key.z, key.x, key.y, c.depth, c.rank, c.fetchedAtMs, end, n, c.meta.raw.size, HEADER_BYTES.toLong())
        val out = ByteArray(end.toInt())
        header.encode(index, c.meta.raw).copyInto(out)
        index.copyInto(out, HEADER_BYTES)
        c.meta.raw.copyInto(out, HEADER_BYTES + index.size)
        var pos = dataFrom
        for (b in data) {
            b.copyInto(out, pos)
            pos += b.size
        }
        return out
    }

    /** Reads and checks the head of the [size] bytes of [source]; throws [DamagedBlockException] or [NewerBlockException]. */
    fun open(source: ByteRangeSource, size: Long): OpenBlock {
        var head = readFully(source, 0, minOf(size, HEAD_READ.toLong()).toInt())
        val h = Header.decode(head, size, KIND_BLOCK)
        val key = try {
            BlockKey(h.layer, h.z, h.x, h.y)
        } catch (e: IllegalArgumentException) {
            throw DamagedBlockException("the block: ${e.message}")
        }
        damagedUnless(h.indexOffset == HEADER_BYTES.toLong()) { "an index at ${h.indexOffset}" }
        damagedUnless((key.z..key.holds).any { BlockTiles.whole(key, it).count == h.entries }) { "${h.entries} entries in $key" }
        val metaAt = HEADER_BYTES + h.entries * h.entryBytes
        val dataFrom = metaAt + h.metaLength
        damagedUnless(dataFrom <= size) { "a head of $dataFrom bytes" }
        if (dataFrom > head.size) head += readFully(source, head.size.toLong(), dataFrom - head.size)
        val index = head.copyOfRange(HEADER_BYTES, metaAt)
        val meta = head.copyOfRange(metaAt, dataFrom)
        checkHead(head, index, meta)
        val entries = List(h.entries) { Entry(index, it * h.entryBytes, dataFrom.toLong(), size) }
        damagedUnless(entries.all { it.inBounds }) { "a tile outside the file" }
        val rewritable = h.entryBytes == ENTRY_BYTES && h.spare == 0L && entries.all { it.understood }
        val block = OpenBlock(source, size, key, BlockMeta.parse(meta), h.depth, h.rank, h.fetchedAtMs, entries, rewritable)
        // A state only a later version knows may count for its writer and not here.
        damagedUnless(block.held.depth(key) == h.depth || entries.any { it.unknownState }) { "a depth of ${h.depth}" }
        return block
    }

    internal fun readFully(source: ByteRangeSource, offset: Long, n: Int): ByteArray =
        source.read(offset, n).also { damagedUnless(it.size == n) { "${it.size} bytes of $n at $offset" } }

    internal inline fun damagedUnless(ok: Boolean, why: () -> String) {
        if (!ok) throw DamagedBlockException(why())
    }

    // Big-endian, as the cell ledger's.
    internal fun putU16(b: ByteArray, at: Int, v: Int) {
        b[at] = (v ushr 8).toByte()
        b[at + 1] = v.toByte()
    }

    internal fun putU32(b: ByteArray, at: Int, v: Long) {
        for (i in 0 until 4) b[at + i] = (v ushr (24 - 8 * i)).toByte()
    }

    internal fun putU64(b: ByteArray, at: Int, v: Long) {
        for (i in 0 until 8) b[at + i] = (v ushr (56 - 8 * i)).toByte()
    }

    internal fun u8(b: ByteArray, at: Int): Int = b[at].toInt() and 0xFF
    internal fun getU16(b: ByteArray, at: Int): Int = (u8(b, at) shl 8) or u8(b, at + 1)
    internal fun getU32(b: ByteArray, at: Int): Long = (0 until 4).fold(0L) { v, i -> (v shl 8) or u8(b, at + i).toLong() }
    internal fun getU64(b: ByteArray, at: Int): Long = (0 until 8).fold(0L) { v, i -> (v shl 8) or u8(b, at + i).toLong() }
}

/**
 * T572a: a block's index entry: the stored size (null: the source has none there), the checksum of the stored bytes, the
 * schema, whether it [counts] as held (not clipped) and the content hash if one is kept.
 */
class BlockTileInfo(val bytes: Long?, val crc: Long, val schema: MapSchema, val counts: Boolean, val hash: ByteArray?)

/** T570: a block file whose head has been read and checked; a tile's bytes are read and checked one at a time. */
class OpenBlock internal constructor(
    private val source: ByteRangeSource,
    private val size: Long,
    val key: BlockKey,
    val meta: BlockMeta,
    val depth: Int?,
    val rank: Int,
    val fetchedAtMs: Long,
    private val entries: List<BlockFile.Entry>,
    /**
     * Whether this version knows everything the file says. One it does not (longer entries, a state, a flag, a code) is read
     * but never rewritten: a field without a meaning here may hold an offset or depend on another tile, so a copy of its
     * bytes in a new file could be false.
     */
    val rewritable: Boolean,
) {
    val held: BlockTiles = entries.foldIndexed(BlockTiles()) { i, a, e -> if (e.counts) a.plus(i) else a }

    /** T587: [held] and the tiles an archive's edge clipped: all that [tile] can answer. */
    val there: BlockTiles get() = entries.foldIndexed(BlockTiles()) { i, a, e -> if (!e.absent) a.plus(i) else a }

    /**
     * The tile at [BlockTiles.index] [index]: null when the block has nothing there, [BlockTile.bytes] null when the source has
     * none. Throws [DamagedTileException] when that tile cannot be read; the others can.
     */
    fun tile(index: Int): BlockTile? = entries.getOrNull(index)?.read(source)

    /** T572a: what the index says of the tile at [index], its bytes neither read nor checked; null when the block has nothing there. */
    fun info(index: Int): BlockTileInfo? = entries.getOrNull(index)?.takeIf { !it.absent }?.let { BlockTileInfo(if (it.held) it.length else null, it.crc, it.schema, it.counts, it.hash) }

    /**
     * Every tile down to [depth], read and checked: to compare the block with what it was made from. A tile that cannot be read
     * throws [DamagedTileException], or is left out with [skipDamaged]. No more is allocated than the file holds.
     */
    fun content(depth: Int = key.holds, skipDamaged: Boolean = false): BlockContent {
        val n = minOf(entries.size, BlockTiles.whole(key, depth).count)
        val ranges = entries.subList(0, n).filter { it.held }.map { it.offset to it.length }.toSet()
        BlockFile.damagedUnless(ranges.sumOf { it.second } <= size) { "tiles that lie over each other" }
        val read = HashMap<Pair<Long, Long>, ByteArray>()
        val tiles = HashMap<Int, BlockTile>()
        for (i in 0 until n) {
            val e = entries[i]
            try {
                val bytes = if (e.held) read.getOrPut(e.offset to e.length) { source.read(e.offset, e.length.toInt()) } else null
                e.read(source, bytes)?.let { tiles[i] = it }
            } catch (x: DamagedTileException) {
                if (!skipDamaged) throw x
            }
        }
        return BlockContent(key, meta, fetchedAtMs, tiles, rank)
    }

    /** [content] to write again, the block's own or without the levels under [depth]; throws [NotRewritableException]. */
    fun forRewrite(depth: Int = key.holds, skipDamaged: Boolean = false): BlockContent {
        if (!rewritable) throw NotRewritableException("$key was written by a later version")
        return content(depth, skipDamaged)
    }
}

/**
 * T570: the one trunk file of an unpacked archive: every tile the archive holds outside the blocks (z0 to the root, heights
 * under z15, a map's under z15 too), its header and its metadata as they were. It can hold millions of tiles, so it is
 * written as a stream and its index is read a page at a time: a damaged page costs the tiles it lists and no others.
 */
object TrunkFile {
    const val ENTRY_BYTES = 8 + BlockFile.ENTRY_BYTES
    const val PAGE_ENTRIES = 256

    /** The planet's elevation to z12 is 22 million tiles, a continent's at z16 about 130 million; their page table 12 MB. */
    const val MAX_ENTRIES = 1L shl 28

    private const val PAGE_ROW = 12
    private const val PAGE_BYTES = PAGE_ENTRIES * ENTRY_BYTES

    // Past every tile's id (TileIds.MAX_ZOOM): the archive's own header and metadata.
    private const val HEADER_ID = Long.MAX_VALUE - 1
    private const val METADATA_ID = Long.MAX_VALUE

    /** Ids from here on name no tile: the two above, and what a later version may add, which is passed over. */
    private val TILE_IDS = TileIds.zoomStart(TileIds.MAX_ZOOM) + (1L shl (2 * TileIds.MAX_ZOOM))

    /**
     * Writes a trunk file to [sink], first byte to last but for the header: [finish] gives those [BlockFile.HEADER_BYTES],
     * which the caller writes over the zeros at the start (a file without them is damaged). Tiles come in the order of their
     * [TileIds] id, the order an archive's directory has them in; a run of equal tiles is stored once. The index (48 bytes a
     * tile) waits in [spill] until then, by default in memory; of it the writer itself holds one page and 12 bytes a page.
     */
    class Writer(
        private val sink: CellLedgerSink, private val layer: BlockLayer, private val meta: BlockMeta, private val fetchedAtMs: Long,
        private val rank: Int = 0, private val spill: IndexSpill = MemorySpill(),
    ) {
        private val page = ByteArray(PAGE_BYTES)
        private var table = ByteArray(16 * PAGE_ROW)
        private var pages = 0
        private var n = 0
        private var lastId = -1L
        private var lastBytes: ByteArray? = null
        private var lastAt = 0L
        private var end = 0L

        /** The tiles added. */
        val tiles: Int get() = n

        init {
            require(rank in 0..BlockFile.MAX_RANK) { "rank $rank" }
            require(fetchedAtMs >= 0) { "fetchedAtMs $fetchedAtMs" }
            put(ByteArray(BlockFile.HEADER_BYTES))
            put(meta.raw)
        }

        private fun put(b: ByteArray) {
            sink.write(b, 0, b.size)
            end += b.size
        }

        fun add(z: Int, x: Int, y: Int, tile: BlockTile) = add(TileIds.fromZxy(z, x, y), tile)

        private fun add(id: Long, tile: BlockTile) {
            require(id > lastId) { "tile $id after $lastId" }
            check(n < MAX_ENTRIES) { "more than $MAX_ENTRIES tiles" }
            tile.bytes?.let {
                if (lastBytes?.contentEquals(it) != true) {
                    lastAt = end
                    lastBytes = it
                    put(it)
                }
            }
            val at = n % PAGE_ENTRIES * ENTRY_BYTES
            BlockFile.putU64(page, at, id)
            BlockFile.putEntry(page, at + 8, tile, lastAt)
            lastId = id
            n++
            if (n % PAGE_ENTRIES == 0) endPage(PAGE_BYTES)
        }

        /** The page's row in the table; its [length] bytes go to [spill]. */
        private fun endPage(length: Int) {
            if ((pages + 1) * PAGE_ROW > table.size) table = table.copyOf(table.size * 2)
            page.copyInto(table, pages * PAGE_ROW, 0, 8)
            BlockFile.putU32(table, pages * PAGE_ROW + 8, Crc32c.of(page, 0, length))
            pages++
            spill.write(page, 0, length)
            page.fill(0)
        }

        /** Writes the index; the header's bytes. [archiveHeader] and [archiveMetadata] are the file's own, untouched. */
        fun finish(archiveHeader: ByteArray? = null, archiveMetadata: ByteArray? = null): ByteArray {
            archiveHeader?.let { add(HEADER_ID, BlockTile(it)) }
            archiveMetadata?.let { add(METADATA_ID, BlockTile(it)) }
            (n % PAGE_ENTRIES * ENTRY_BYTES).let { if (it > 0) endPage(it) }
            val indexAt = end
            val length = n.toLong() * ENTRY_BYTES
            for (p in 0 until pages) {
                val from = p.toLong() * PAGE_BYTES
                val size = minOf(PAGE_BYTES.toLong(), length - from).toInt()
                put(spill.read(from, size).also { check(it.size == size) { "${it.size} bytes of $size of the index at $from" } })
            }
            val rows = table.copyOf(pages * PAGE_ROW)
            put(rows)
            return BlockFile.Header(BlockFile.KIND_TRUNK, layer, 0, 0, 0, null, rank, fetchedAtMs, end, n, meta.raw.size, indexAt).encode(meta.raw, rows)
        }
    }

    /**
     * T584: where a [Writer]'s index waits until the tiles are written: [write] appends a page (the last one shorter), and
     * after the last [write] each is asked back by [read], in order. A file for an archive of millions of tiles.
     */
    interface IndexSpill {
        fun write(bytes: ByteArray, offset: Int, length: Int)
        fun read(at: Long, length: Int): ByteArray
    }

    private class MemorySpill : IndexSpill {
        private val pages = ArrayList<ByteArray>()
        override fun write(bytes: ByteArray, offset: Int, length: Int) { pages += bytes.copyOfRange(offset, offset + length) }
        override fun read(at: Long, length: Int): ByteArray = pages[(at / PAGE_BYTES).toInt()]
    }

    /** Reads and checks the head and the page table; throws as [BlockFile.open]. */
    fun open(source: ByteRangeSource, size: Long): OpenTrunk {
        val head = BlockFile.readFully(source, 0, minOf(size, BlockFile.HEADER_BYTES.toLong()).toInt())
        val h = BlockFile.Header.decode(head, size, BlockFile.KIND_TRUNK)
        val pages = (h.entries + PAGE_ENTRIES - 1) / PAGE_ENTRIES
        val tableAt = h.indexOffset + h.entries.toLong() * h.entryBytes
        BlockFile.damagedUnless(h.indexOffset >= BlockFile.HEADER_BYTES + h.metaLength && h.indexOffset <= size && tableAt + pages.toLong() * PAGE_ROW == size) { "an index at ${h.indexOffset}" }
        val meta = BlockFile.readFully(source, BlockFile.HEADER_BYTES.toLong(), h.metaLength)
        val table = BlockFile.readFully(source, tableAt, pages * PAGE_ROW)
        BlockFile.checkHead(head, meta, table)
        return OpenTrunk(source, h.layer, BlockMeta.parse(meta), h.rank, h.fetchedAtMs, h.entries, h.entryBytes, h.indexOffset, BlockFile.HEADER_BYTES.toLong() + h.metaLength, table)
    }

    /** T570: a trunk file whose head has been read; the table of its index pages is in memory, the pages are not. */
    class OpenTrunk internal constructor(
        private val source: ByteRangeSource,
        val layer: BlockLayer,
        val meta: BlockMeta,
        val rank: Int,
        val fetchedAtMs: Long,
        private val entries: Int,
        private val stride: Int,
        private val indexAt: Long,
        private val dataFrom: Long,
        private val table: ByteArray,
    ) {
        private val pages get() = table.size / PAGE_ROW

        /** The page read last: tiles are asked for in stretches, and a page is 12 kB to read and check for each. */
        private var last: Pair<Int, ByteArray>? = null

        private fun page(p: Int): ByteArray {
            last?.let { if (it.first == p) return it.second }
            val n = rows(p)
            val b = source.read(indexAt + p.toLong() * PAGE_ENTRIES * stride, n * stride)
            if (b.size != n * stride || Crc32c.of(b) != BlockFile.getU32(table, p * PAGE_ROW + 8)) throw DamagedTileException("an index page's checksum")
            var before = BlockFile.getU64(table, p * PAGE_ROW)
            for (i in 0 until n) BlockFile.getU64(b, i * stride).let { id ->
                if (id < 0 || if (i == 0) id != before else id <= before) throw DamagedTileException("an index page's order")
                before = id
            }
            last = p to b
            return b
        }

        private fun rows(p: Int) = minOf(PAGE_ENTRIES, entries - p * PAGE_ENTRIES)

        /** The last row of [n] at or before [id] by the ids [at] gives; -1 when all are past it. */
        private inline fun find(n: Int, id: Long, at: (Int) -> Long): Int {
            var lo = 0
            var hi = n - 1
            while (lo <= hi) {
                val mid = (lo + hi) ushr 1
                if (at(mid) <= id) lo = mid + 1 else hi = mid - 1
            }
            return hi
        }

        private fun entry(id: Long): BlockFile.Entry? {
            val p = find(pages, id) { BlockFile.getU64(table, it * PAGE_ROW) }
            if (p < 0) return null
            val b = page(p)
            val i = find(b.size / stride, id) { BlockFile.getU64(b, it * stride) }
            return if (i < 0 || BlockFile.getU64(b, i * stride) != id) null else BlockFile.Entry(b, i * stride + 8, dataFrom, indexAt)
        }

        /** As [OpenBlock.tile]. */
        fun tile(z: Int, x: Int, y: Int): BlockTile? = entry(TileIds.fromZxy(z, x, y))?.read(source)

        /**
         * Whether tile z/x/y is here (or known not to exist) and counts as held, without reading it; null when nothing is known
         * of it. Throws [DamagedTileException] when its page of the index cannot be read.
         */
        fun counts(z: Int, x: Int, y: Int): Boolean? = entry(TileIds.fromZxy(z, x, y))?.takeUnless { it.absent }?.counts

        val archiveHeader: ByteArray? get() = entry(HEADER_ID)?.read(source)?.bytes
        val archiveMetadata: ByteArray? get() = entry(METADATA_ID)?.read(source)?.bytes

        /**
         * Calls [f] with every tile, a page of the index at a time, in the order of their ids; the entries it could not name
         * because their page is damaged.
         */
        fun forEach(f: (z: Int, x: Int, y: Int) -> Unit): Int {
            var unread = 0
            for (p in 0 until pages) {
                val b = try {
                    page(p)
                } catch (e: DamagedTileException) {
                    unread += rows(p)
                    continue
                }
                for (i in 0 until b.size / stride) {
                    val id = BlockFile.getU64(b, i * stride)
                    if (id < TILE_IDS && !BlockFile.Entry(b, i * stride + 8, dataFrom, indexAt).absent) TileIds.toZxy(id).let { f(it.z, it.x, it.y) }
                }
            }
            return unread
        }
    }
}

/**
 * T570: a file's name says what the pick needs ([BlockCopy]) but for what its folder shares ([BlockMeta]), so what is held is
 * read from a listing and no file is opened for it: `<z>-<x>-<y>_<depth>_<rank>_<fetched at>.dyb1`, `trunk_<rank>_<fetched
 * at>.dyt1`; the depth `n` when complete to none. The digit ending it is the format version, the same as the header's.
 */
data class BlockName(val z: Int, val x: Int, val y: Int, val depth: Int?, val rank: Int, val fetchedAtMs: Long, val trunkFile: Boolean = false) {
    override fun toString() =
        if (trunkFile) "trunk_${rank}_$fetchedAtMs.$TRUNK${BlockFile.VERSION}" else "$z-$x-${y}_${depth ?: "n"}_${rank}_$fetchedAtMs.$BLOCK${BlockFile.VERSION}"

    companion object {
        private const val BLOCK = "dyb"
        private const val TRUNK = "dyt"

        fun trunk(rank: Int, fetchedAtMs: Long) = BlockName(0, 0, 0, null, rank, fetchedAtMs, trunkFile = true)

        /** The format version [name] ends with; null when it is no file of the store. */
        fun version(name: String): Long? = name.substringAfterLast('.', "").let { ext ->
            if (ext.startsWith(BLOCK) || ext.startsWith(TRUNK)) ext.drop(BLOCK.length).toLongOrNull() else null
        }

        /** [name] of this version read back; null when it is anything else. */
        fun parse(name: String): BlockName? {
            if (version(name) != BlockFile.VERSION) return null
            val trunk = name.substringAfterLast('.').startsWith(TRUNK)
            val parts = name.substringBeforeLast('.').split('_')
            val n = if (trunk) {
                if (parts.size != 3 || parts[0] != "trunk") return null
                trunk(parts[1].toIntOrNull() ?: return null, parts[2].toLongOrNull() ?: return null)
            } else {
                val at = parts[0].split('-').map { it.toIntOrNull() ?: return null }
                if (parts.size != 4 || at.size != 3) return null
                val depth = if (parts[1] == "n") null else parts[1].toIntOrNull() ?: return null
                BlockName(at[0], at[1], at[2], depth, parts[2].toIntOrNull() ?: return null, parts[3].toLongOrNull() ?: return null)
            }
            return n.takeIf { it.toString() == name } // one spelling: no signs, no leading zeros
        }
    }
}

/**
 * T570: CRC-32C (Castagnoli), eight bytes a step: a block's 85 tiles are checksummed as it is written, and Android's own
 * class needs API 34. State and results are the unsigned 32 bits of a Long at the edges, Ints within.
 */
internal object Crc32c {
    const val START = -1

    private val T: Array<IntArray> = Array(8) { IntArray(256) }.also { t ->
        for (n in 0 until 256) {
            var c = n
            repeat(8) { c = if (c and 1 != 0) 0x82F63B78.toInt() xor (c ushr 1) else c ushr 1 }
            t[0][n] = c
        }
        for (k in 1 until 8) for (n in 0 until 256) t[k][n] = (t[k - 1][n] ushr 8) xor t[0][t[k - 1][n] and 0xFF]
    }

    fun update(state: Int, b: ByteArray, offset: Int, length: Int): Int {
        val (t0, t1, t2, t3) = T
        val t4 = T[4]
        val t5 = T[5]
        val t6 = T[6]
        val t7 = T[7]
        var c = state
        var i = offset
        val end = offset + length
        while (end - i >= 8) {
            c = c xor ((b[i].toInt() and 0xFF) or ((b[i + 1].toInt() and 0xFF) shl 8) or ((b[i + 2].toInt() and 0xFF) shl 16) or (b[i + 3].toInt() shl 24))
            c = t7[c and 0xFF] xor t6[(c ushr 8) and 0xFF] xor t5[(c ushr 16) and 0xFF] xor t4[c ushr 24] xor
                t3[b[i + 4].toInt() and 0xFF] xor t2[b[i + 5].toInt() and 0xFF] xor t1[b[i + 6].toInt() and 0xFF] xor t0[b[i + 7].toInt() and 0xFF]
            i += 8
        }
        while (i < end) c = t0[(c xor b[i++].toInt()) and 0xFF] xor (c ushr 8)
        return c
    }

    fun finish(state: Int): Long = state.inv().toLong() and 0xFFFFFFFFL

    fun of(b: ByteArray, offset: Int = 0, length: Int = b.size): Long = finish(update(START, b, offset, length))
}
