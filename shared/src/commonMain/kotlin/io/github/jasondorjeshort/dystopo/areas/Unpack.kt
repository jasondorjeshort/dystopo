package io.github.jasondorjeshort.dystopo.areas

import io.github.jasondorjeshort.dystopo.attribution.PackAttribution
import io.github.jasondorjeshort.dystopo.geo.TileId
import io.github.jasondorjeshort.dystopo.nav.Sun
import io.github.jasondorjeshort.dystopo.packs.PackArchiveInfo
import io.github.jasondorjeshort.dystopo.packs.PackBounds
import io.github.jasondorjeshort.dystopo.packs.PackCoverage
import io.github.jasondorjeshort.dystopo.packs.PackPrecedence
import io.github.jasondorjeshort.dystopo.packs.PackRoleZooms
import io.github.jasondorjeshort.dystopo.packs.VectorProfile
import io.github.jasondorjeshort.dystopo.pmtiles.Compression
import io.github.jasondorjeshort.dystopo.pmtiles.Decompress
import io.github.jasondorjeshort.dystopo.pmtiles.Directory
import io.github.jasondorjeshort.dystopo.pmtiles.Entry
import io.github.jasondorjeshort.dystopo.pmtiles.PmtilesHeader
import io.github.jasondorjeshort.dystopo.pmtiles.PmtilesReader
import io.github.jasondorjeshort.dystopo.pmtiles.TileIds
import io.github.jasondorjeshort.dystopo.pmtiles.TileType
import io.github.jasondorjeshort.dystopo.tiff.ByteRangeSource

/** T584: the archive cannot be unpacked at all (its head does not read, its tiles are of a kind the store has no layer for). */
class UnpackRefusedException(message: String) : Exception(message)

/** T584: why a tile the archive addresses is not accounted for. [ofArchive]: the archive itself does not give it, so unpacking again changes nothing. */
enum class UnpackGap(val key: String, val ofArchive: Boolean) {
    /** A directory of the archive cannot be read, so its tiles are not even known by number. */
    NO_DIRECTORY("directory unreadable", true),

    /** An id past the deepest zoom there is. */
    NO_SUCH_TILE("no such tile", true),

    /** Its bytes end early or the disk does not give them. */
    UNREADABLE("unreadable in the archive", true),

    /** Its compression cannot be undone. */
    UNDECODABLE("does not decode in the archive", true),

    /** Longer than a tile of the store may be ([BlockFile.MAX_TILE]). */
    TOO_LARGE("too large", true),

    /** The store has no copy. */
    NOT_STORED("not in the store", false),

    /** The store has a copy and it cannot be read. */
    DAMAGED("unreadable in the store", false),

    /** The store's copy is of other content. */
    DIFFERENT("different in the store", false),
}

/** T584: [tiles] tiles in the order of their ids from [first] on (null when it has no place on the map), missing for one reason; [tiles] is null when unknown. */
data class UnpackMissing(val first: TileId?, val tiles: Long?, val why: UnpackGap)

/**
 * T584 (ADR 0089 items 4 and 8): what the store holds of an archive, by reading both ([UnpackArchive.account]).
 *
 * [addressed] counts tiles, not directory [entries]: a run is as many tiles as it spans, each looked up on its own.
 * [headerTiles] is what the archive's header claims, 0 when it does not say. [stored] tiles were read back equal in decoded
 * bytes; of those [clipped] are marked so by the store. The rest is in [missing]: every reason with its count, and the
 * first [UnpackArchive.MAX_NAMED] stretches by name.
 */
class UnpackAccount(
    val headerTiles: Long, val addressed: Long, val entries: Long, val stored: Long, val clipped: Long,
    val missing: Map<UnpackGap, Long>, val named: List<UnpackMissing>, val headerKept: Boolean, val metadataKept: Boolean,
) {
    val countMatches: Boolean get() = headerTiles == 0L || headerTiles == addressed

    /** Nothing of the archive is anywhere but in the store: the one answer after which it may go. */
    val complete: Boolean get() = missing.isEmpty() && stored == addressed && countMatches && headerKept && metadataKept

    /** Whether unpacking again could bring more. */
    val worthRetrying: Boolean get() = missing.keys.any { !it.ofArchive }
}

/**
 * T584: a store as the account reads it: the files of one dataset and nothing the unpacker remembers. Of a block written twice,
 * and of the trunk file, only **the newest file** answers: tiles gathered from two files would be lost with the older one.
 */
interface UnpackedTiles {
    /** The tile in the newest file of its block, or in the newest trunk file; null when it is not there. Throws [DamagedTileException] when it cannot be read. */
    fun tile(z: Int, x: Int, y: Int): BlockTile?
    val archiveHeader: ByteArray?
    val archiveMetadata: ByteArray?
}

/**
 * T584: what an unpacking will write, told before it starts. [bytes] is the length of the files, [diskBytes] what they take
 * with whole clusters and an inode each, [needBytes] what must be free: the trunk file is written first, with its index
 * beside it for a while. [tiles] are those addressed.
 */
data class UnpackPlan(
    val tiles: Long, val blocks: Int, val trunkTiles: Long, val files: Int, val bytes: Long, val diskBytes: Long, val needBytes: Long,
)

/** T584: tiles [from] until [to] by id, all of one content: a directory entry, cut to the ids it answers. */
internal class TileRun(val from: Long, val to: Long, val offset: Long, val length: Int, val broken: Boolean = false) {
    val tiles: Long get() = to - from
}

/** T584: the tiles of one block an archive has, by [BlockTiles.index]. */
class UnpackBlock internal constructor(val key: BlockKey, internal val tiles: Map<Int, TileRun>)

/**
 * T584 (ADR 0089 items 4 and 8): a PMTiles archive as the block store takes it, read only. The map's z11 to z15 and the
 * elevation's z13 to z15 are [blocks]; every other tile, the header and the metadata go into the dataset's one trunk file
 * ([fillTrunk]). `app/blocks/Unpacker.kt` writes them; [account] then compares the archive with what the store reads back.
 *
 * What the archive says is taken as the reader takes it ([PmtilesReader.findEntry]): of two entries for one id the last
 * counts, an entry ends where the next begins, and a leaf answers only for its own range.
 *
 * Memory: one directory leaf a level and one block at a time, whatever the archive claims.
 */
class UnpackArchive private constructor(
    private val source: ByteRangeSource,
    private val reader: PmtilesReader,
    val layer: BlockLayer,
    val archiveHeader: ByteArray,
    /** As stored, still compressed; null when it cannot be read or is past [BlockFile.MAX_TILE]. */
    val archiveMetadata: ByteArray?,
    private val metadata: Map<String, Any?>,
) {
    val header: PmtilesHeader get() = reader.header
    private val profile = if (layer == BlockLayer.MAP) PackPrecedence.vectorProfile(metadata) else VectorProfile.UNKNOWN
    private val schema = when (profile) {
        VectorProfile.OUTDOORS -> MapSchema.OUTDOORS
        VectorProfile.OPENMAPTILES -> MapSchema.PUBLIC
        VectorProfile.UNKNOWN -> MapSchema.UNKNOWN
    }
    private val role = if (layer == BlockLayer.MAP) PackRoleZooms.VECTOR else PackRoleZooms.DEM

    /** The box alone decides, not the header's zooms. */
    private val coverage = PackCoverage("", 0, TileIds.MAX_ZOOM, PackBounds.of(header), wholeTiles = layer == BlockLayer.MAP && PackPrecedence.wholeTiles(metadata))

    /** The rank of a map's trunk file; a block's comes from its tiles' marks. */
    val mapRank: Int get() = when (schema) {
        MapSchema.OUTDOORS -> BlockPick.RANK_OUTDOORS
        MapSchema.UNKNOWN -> BlockPick.RANK_UNKNOWN
        else -> BlockPick.RANK_PUBLIC
    }

    /** What every file of the archive says of it. The same archive and [owner] give the same record, so a second run finds the first's files. */
    fun meta(dataset: String, owner: String): BlockMeta {
        fun text(vararg keys: String) = keys.firstNotNullOfOrNull { metadata[it] as? String }?.let { PackArchiveInfo.plainText(it).take(MAX_TEXT) }?.ifEmpty { null }
        val record = LinkedHashMap<String, Any?>()
        text("attribution", "dystopo:attribution")?.let { record["credits"] = it }
        text("dystopo:license", "license")?.let { record["licence"] = it }
        text("name")?.let { record["name"] = it }
        if (profile != VectorProfile.UNKNOWN) record["profile"] = profile.label
        PackAttribution.registryIds(metadata).map { it.take(MAX_ID) }.take(MAX_IDS).let { if (it.isNotEmpty()) record["provenance"] = it }
        return BlockMeta.of(dataset, BlockVersion(dataMs = dataMs(metadata["planetiler:osm:osmosisreplicationtime"] as? String)), BlockOrigin.FILE, owner, record)
    }

    // ---- The directory ----

    /** Every run with an id in [lo] until [hi], cut to that, in the order of the ids. */
    private fun runs(lo: Long, hi: Long): Sequence<TileRun> = sequence { walk(reader.rootDirectory, lo, hi, 0) }

    private suspend fun SequenceScope<TileRun>.walk(entries: List<Entry>, lo: Long, hi: Long, depth: Int) {
        var a = 0
        var b = entries.size
        while (a < b) ((a + b) ushr 1).let { if (entries[it].tileId <= lo) a = it + 1 else b = it }
        for (i in maxOf(0, a - 1) until entries.size) {
            val e = entries[i]
            if (e.tileId >= hi) break
            val from = maxOf(lo, e.tileId)
            val next = minOf(hi, if (i + 1 < entries.size) entries[i + 1].tileId else Long.MAX_VALUE)
            if (e.isLeaf) {
                if (from >= next) continue
                val leaf = if (depth < MAX_LEAF_DEPTH) leaf(e) else null
                if (leaf == null) yield(TileRun(from, next, 0, 0, broken = true)) else walk(leaf, from, next, depth + 1)
            } else {
                val to = if (e.tileId > Long.MAX_VALUE - e.runLength) next else minOf(next, e.tileId + e.runLength)
                if (from < to) yield(TileRun(from, to, e.offset, e.length))
            }
        }
    }

    /** Not the reader's own, which keeps every leaf it ever read. */
    private fun leaf(e: Entry): List<Entry>? {
        val at = header.leafDirectoriesOffset + e.offset
        if (at < 0 || e.length > MAX_LEAF) return null
        val b = source.read(at, e.length)
        return if (b.size != e.length) null else quietly { Directory.decode(reader.decompress(header.internalCompression, b)) }
    }

    /** The runs outside the blocks. */
    private fun trunkRuns() = runs(0, TileIds.zoomStart(layer.root)) + runs(TileIds.zoomStart(layer.holds + 1), ID_LIMIT)

    /** One level of the blocks, walked along the ids: all the tiles under one root are a stretch of each level. */
    private inner class Level(private val n: Int) {
        private val start = TileIds.zoomStart(layer.root + n)
        private val runs = runs(start, TileIds.zoomStart(layer.root + n + 1)).filter { !it.broken }.iterator()
        private var run: TileRun? = null
        private var at = 0L

        init { next() }

        private fun next() {
            run = if (runs.hasNext()) runs.next() else null
            run?.let { at = it.from }
        }

        /** The root over the next tile, by its place in its zoom; null at the end. */
        val root: Long? get() = run?.let { (at - start) shr 2 * n }

        fun take(root: Long, f: (Long, TileRun) -> Unit) {
            while (this.root == root) {
                val r = run!!
                val end = minOf(r.to, start + ((root + 1) shl 2 * n))
                while (at < end) f(at++, r)
                if (at == r.to) next()
            }
        }
    }

    /** The blocks the archive has a tile of, along the curve of its ids; made as they are walked. */
    fun blocks(): Sequence<UnpackBlock> = sequence {
        val levels = (0..layer.holds - layer.root).map { Level(it) }
        while (true) {
            val root = levels.mapNotNull { it.root }.minOrNull() ?: break
            val key = TileIds.toZxy(TileIds.zoomStart(layer.root) + root).let { BlockKey(layer, it.z, it.x, it.y) }
            val tiles = LinkedHashMap<Int, TileRun>()
            for (l in levels) l.take(root) { id, run -> TileIds.toZxy(id).let { tiles[BlockTiles.index(key, it.z, it.x, it.y)] = run } }
            yield(UnpackBlock(key, tiles))
        }
    }

    /**
     * What writing it takes, from the directory alone: tiles that turn out unreadable make it less. A block [held] already and
     * a trunk file ([trunkHeld]) are not counted. [step] is called now and then and may throw to stop.
     */
    fun plan(meta: BlockMeta, held: (BlockKey) -> Boolean = { false }, trunkHeld: Boolean = false, step: () -> Unit = {}): UnpackPlan {
        var tiles = 0L
        var blocks = 0
        var files = 0
        var bytes = 0L
        var disk = 0L
        fun file(length: Long) {
            files++
            bytes += length
            disk += (length + CLUSTER - 1) / CLUSTER * CLUSTER + CLUSTER
        }
        var trunkTiles = 0L
        var trunk = 0L
        var last = -1L to 0
        for (r in trunkRuns()) {
            if (r.broken) continue
            trunkTiles += r.tiles
            if (r.length <= BlockFile.MAX_TILE && last != r.offset to r.length) trunk += r.length
            last = r.offset to r.length
            step()
        }
        if (trunkTiles > TrunkFile.MAX_ENTRIES - 2) throw UnpackRefusedException("$trunkTiles tiles outside the blocks")
        val rows = trunkTiles + if (archiveMetadata == null) 1 else 2
        val index = rows * TrunkFile.ENTRY_BYTES
        if (!trunkHeld) {
            file(BlockFile.HEADER_BYTES + meta.raw.size + trunk + archiveHeader.size + (archiveMetadata?.size ?: 0) + index + (rows + TrunkFile.PAGE_ENTRIES - 1) / TrunkFile.PAGE_ENTRIES * 12)
        }
        val first = if (trunkHeld) 0L else disk + index
        for (b in blocks()) {
            step()
            tiles += b.tiles.size
            if (++blocks > MAX_BLOCKS) throw UnpackRefusedException("more than $MAX_BLOCKS blocks")
            if (held(b.key)) continue
            val n = (b.key.z..b.key.holds).map { BlockTiles.whole(b.key, it).count }.first { it > b.tiles.keys.max() }
            file(BlockFile.HEADER_BYTES + n * BlockFile.ENTRY_BYTES + meta.raw.size + b.tiles.values.filter { it.length <= BlockFile.MAX_TILE }.map { it.offset to it.length }.toSet().sumOf { it.second.toLong() })
        }
        return UnpackPlan(tiles + trunkTiles, blocks, trunkTiles, files, bytes, disk, maxOf(disk, first))
    }

    // ---- The tiles ----

    /** A run's bytes as stored and [decoded], or why there are none. */
    private class Blob(val stored: ByteArray?, val decoded: ByteArray?, val gap: UnpackGap?)

    private fun blob(r: TileRun): Blob {
        if (r.length > BlockFile.MAX_TILE) return Blob(null, null, UnpackGap.TOO_LARGE)
        val at = header.tileDataOffset + r.offset
        val b = if (at < 0) null else source.read(at, r.length).takeIf { it.size == r.length }
        b ?: return Blob(null, null, UnpackGap.UNREADABLE)
        val decoded = decode(header.tileCompression, b) ?: return Blob(null, null, UnpackGap.UNDECODABLE)
        return Blob(b, decoded, null)
    }

    private fun decode(c: Compression, b: ByteArray): ByteArray? = quietly { reader.decompress(c, b) }

    private fun clipped(z: Int, x: Int, y: Int) = !PackPrecedence.contains(coverage, z, x, y, role)

    private fun tile(at: TileId, blob: Blob, hash: ByteArray) =
        BlockTile(blob.stored, schema, clipped(at.z, at.x, at.y), header.tileType, header.tileCompression, hash, HashBy.PHONE)

    /**
     * The tiles of [b] that can be read and decoded, with the phone's content hash and the clipped mark; null when none can.
     * One that cannot is left out: the block then counts as complete only to above it, and another copy is drawn there.
     */
    fun content(b: UnpackBlock, meta: BlockMeta, fetchedAtMs: Long, rank: Int = 0): BlockContent? {
        val seen = HashMap<Pair<Long, Int>, Pair<Blob, ByteArray?>>()
        val tiles = HashMap<Int, BlockTile>()
        var size = 0L
        BlockTiles.forEach(b.key, b.key.holds) { z, x, y ->
            val i = BlockTiles.index(b.key, z, x, y)
            val r = b.tiles[i] ?: return@forEach
            val (blob, hash) = seen.getOrPut(r.offset to r.length) {
                // A block is made in memory: one whose tiles would not fit (no real one) keeps the first that do.
                if (size + r.length > MAX_BLOCK_BYTES) return@forEach
                size += r.length
                blob(r).let { Blob(it.stored, null, it.gap) to it.decoded?.let { d -> TileHash.of(layer, d) } }
            }
            if (blob.gap == null) tiles[i] = tile(TileId(z, x, y), blob, hash!!)
        }
        return if (tiles.isEmpty()) null else BlockContent(b.key, meta, fetchedAtMs, tiles, rank.takeIf { layer != BlockLayer.MAP })
    }

    /** Adds every readable tile outside the blocks, in the order of the ids; [step] as in [plan]. */
    fun fillTrunk(w: TrunkFile.Writer, step: () -> Unit = {}) {
        for (r in trunkRuns()) {
            step()
            if (r.broken) continue
            val blob = blob(r)
            if (blob.gap != null) continue
            val hash = TileHash.of(layer, blob.decoded!!)
            for (id in r.from until r.to) {
                TileIds.toZxy(id).let { w.add(it.z, it.x, it.y, tile(it, blob, hash)) }
                if (id and 0xFFFF == 0L) step()
            }
        }
    }

    // ---- The account ----

    /**
     * Every tile the archive addresses against [store]: the directory is walked again from its start and each tile of each run
     * asked of the store by its place on the map, so nothing depends on how the unpacker cut the archive. Equal means equal
     * decoded bytes. A tile the header's box leaves out counts as any other (the store keeps it, marked clipped); one the
     * archive cannot give is missing even where the store has it, since there is nothing left to compare with.
     */
    fun account(store: UnpackedTiles, step: () -> Unit = {}): UnpackAccount = tally(runs(0, Long.MAX_VALUE), store, step)

    /** Whether [store]'s trunk file already has all that [fillTrunk] would add. */
    fun trunkHeld(store: UnpackedTiles, step: () -> Unit = {}): Boolean = tally(trunkRuns(), store, step).let { a ->
        !a.worthRetrying && a.headerKept && (a.metadataKept || archiveMetadata == null)
    }

    /** Whether [held] has every tile of [wanted], with the same bytes and the same mark. */
    fun same(wanted: BlockContent, held: BlockContent): Boolean = wanted.tiles.all { (i, t) ->
        held.tiles[i]?.let { it.clipped == t.clipped && it.bytes != null && it.bytes.contentEquals(t.bytes) } == true
    }

    private fun tally(runs: Sequence<TileRun>, store: UnpackedTiles, step: () -> Unit): UnpackAccount {
        var addressed = 0L
        var entries = 0L
        var stored = 0L
        var clipped = 0L
        val missing = LinkedHashMap<UnpackGap, Long>()
        val named = ArrayList<UnpackMissing>()
        var nameEnd = -1L // the id after the last named stretch
        fun miss(id: Long, n: Long?, why: UnpackGap) {
            missing[why] = (missing[why] ?: 0L) + (n ?: 0L)
            val last = named.lastOrNull()
            if (last != null && last.why == why && nameEnd == id && n != null && last.tiles != null) named[named.size - 1] = last.copy(tiles = last.tiles + n)
            else if (named.size < MAX_NAMED) named += UnpackMissing(if (id < ID_LIMIT) TileIds.toZxy(id) else null, n, why)
            else return
            nameEnd = if (n == null) -1L else id + n
        }
        for (r in runs) {
            step()
            if (r.broken) {
                miss(r.from, null, UnpackGap.NO_DIRECTORY)
                continue
            }
            entries++
            addressed += r.tiles
            val to = minOf(r.to, ID_LIMIT)
            if (r.from < to) {
                val blob = blob(r)
                if (blob.gap != null) miss(r.from, to - r.from, blob.gap)
                else for (id in r.from until to) {
                    if (id and 0xFFFF == 0L) step()
                    val at = TileIds.toZxy(id)
                    val t = try {
                        store.tile(at.z, at.x, at.y)
                    } catch (_: DamagedTileException) {
                        miss(id, 1, UnpackGap.DAMAGED)
                        continue
                    }
                    if (t == null) miss(id, 1, UnpackGap.NOT_STORED)
                    else if (!equal(t, blob)) miss(id, 1, UnpackGap.DIFFERENT)
                    else {
                        stored++
                        if (t.clipped) clipped++
                    }
                }
            }
            if (r.to > to) miss(maxOf(r.from, ID_LIMIT), r.to - maxOf(r.from, ID_LIMIT), UnpackGap.NO_SUCH_TILE)
        }
        return UnpackAccount(
            header.addressedTiles, addressed, entries, stored, clipped, missing, named,
            store.archiveHeader.contentEquals(archiveHeader), archiveMetadata != null && store.archiveMetadata.contentEquals(archiveMetadata),
        )
    }

    private fun equal(t: BlockTile, blob: Blob): Boolean {
        val b = t.bytes ?: return false
        return t.compression == header.tileCompression && b.contentEquals(blob.stored) || decode(t.compression, b)?.contentEquals(blob.decoded) == true
    }

    companion object {
        /** The stretches an account names; past them only the counts go on. */
        const val MAX_NAMED = 200

        /** More than the z11 squares of the world. */
        private const val MAX_BLOCKS = 1 shl 22
        private const val MAX_BLOCK_BYTES = 96L * 1024 * 1024
        private const val MAX_LEAF = 32 * 1024 * 1024
        private const val MAX_LEAF_DEPTH = 4
        private const val MAX_TEXT = 4000
        private const val MAX_ID = 60
        private const val MAX_IDS = 40

        /** What a phone's file system gives out at once; a file takes one more for its inode. */
        const val CLUSTER = 4096L

        /** The first id that is no tile. */
        private val ID_LIMIT = TileIds.zoomStart(TileIds.MAX_ZOOM) + (1L shl 2 * TileIds.MAX_ZOOM)

        private val DATE = Regex("(\\d{4})-(\\d\\d)-(\\d\\d)T(\\d\\d):(\\d\\d):(\\d\\d)Z")

        private fun dataMs(text: String?): Long? {
            val t = text?.let { DATE.matchEntire(it) }?.groupValues?.drop(1)?.map { it.toInt() } ?: return null
            if (t[0] < 1970 || t[1] !in 1..12 || t[2] !in 1..31) return null
            return (((Sun.epochDay(t[0], t[1], t[2]) * 24 + t[3]) * 60 + t[4]) * 60 + t[5]) * 1000
        }

        /** A damaged archive fails in the decompressor's or the decoder's own way; none of them says more than "no". */
        private inline fun <T> quietly(f: () -> T): T? = try {
            f()
        } catch (_: Exception) {
            null
        }

        /**
         * Reads the head of the archive [source] reads. [source] answers short where it has no bytes; what it throws ends the
         * work. [decompressors] must bound what they put out. Throws [UnpackRefusedException] when nothing can be taken from it.
         */
        fun open(source: ByteRangeSource, decompressors: Map<Compression, Decompress>): UnpackArchive {
            val reader = try {
                PmtilesReader.open(source, decompressors)
            } catch (e: Exception) {
                throw UnpackRefusedException("its head cannot be read: ${e.message}")
            }
            val h = reader.header
            val layer = when (h.tileType) {
                TileType.MVT -> BlockLayer.MAP
                TileType.PNG -> BlockLayer.ELEVATION
                else -> throw UnpackRefusedException("tiles of type ${h.tileType.label}")
            }
            if (h.tileCompression != Compression.NONE && h.tileCompression !in decompressors) throw UnpackRefusedException("tiles compressed as ${h.tileCompression.label}")
            val raw = if (h.metadataLength > BlockFile.MAX_TILE) null else source.read(h.metadataOffset, h.metadataLength.toInt()).takeIf { it.size.toLong() == h.metadataLength }
            val metadata = quietly { reader.metadata() }.orEmpty()
            return UnpackArchive(source, reader, layer, source.read(0, PmtilesHeader.SIZE), raw, metadata)
        }
    }
}
