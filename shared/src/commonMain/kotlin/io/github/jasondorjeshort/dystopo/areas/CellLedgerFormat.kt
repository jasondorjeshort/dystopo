package io.github.jasondorjeshort.dystopo.areas

import io.github.jasondorjeshort.dystopo.packs.VectorProfile

/**
 * T443: one fact about a cell in the ledger (ADR 0060, One catalogue: the ledger holds only what `TileIndex` cannot).
 *
 * [version] is the content version the cell's tiles were fetched at ("" for a source without versions); it is a field,
 * never part of [key], so the ledger can hold two versions of one cell at once (T443c serves the newest present while an
 * area refreshes). [fetchedAtMs] is when the cell's mask was last made whole (epoch ms), [failures] the runs in which the
 * cell failed (three hold it back, ADR 0060's Failures). [removed] marks the `(key, version)` as gone (its tiles released
 * or evicted). [listingId] (an instance's cell listing hash, S2) and [tileHashes] (16 bytes a tile, S2) are reserved:
 * written and read now, filled by nothing until listings exist; null and empty are the same.
 *
 * T564 (ADR 0089 item 2): [schemas] is the schema of each map tile of the cell ([CellSchemas]), null when none is marked. A
 * record with [fetchedAtMs] 0 and no failures says only that: the cell was never made whole, and its tiles have marks.
 *
 * How records resolve is [CellLedgerFormat]'s comment.
 */
class CellRecord(
    val key: CellKey,
    val version: String,
    val fetchedAtMs: Long,
    val failures: Int = 0,
    val removed: Boolean = false,
    val listingId: ByteArray? = null,
    val tileHashes: ByteArray? = null,
    val schemas: ByteArray? = null,
) {
    init {
        require(fetchedAtMs >= 0) { "fetchedAtMs $fetchedAtMs" }
        require(failures >= 0) { "failures $failures" }
    }

    /** What a later record must match to replace this one: the key and the version. */
    val id: Pair<CellKey, String> get() = key to version

    /** T564: this record with [marks] as its [schemas]. */
    fun withSchemas(marks: ByteArray?) = CellRecord(key, version, fetchedAtMs, failures, removed, listingId, tileHashes, marks)

    override fun equals(other: Any?): Boolean = other is CellRecord && key == other.key && version == other.version &&
        fetchedAtMs == other.fetchedAtMs && failures == other.failures && removed == other.removed &&
        (listingId ?: EMPTY).contentEquals(other.listingId ?: EMPTY) && (tileHashes ?: EMPTY).contentEquals(other.tileHashes ?: EMPTY) &&
        (schemas ?: EMPTY).contentEquals(other.schemas ?: EMPTY)

    override fun hashCode(): Int = ((key.hashCode() * 31 + version.hashCode()) * 31 + fetchedAtMs.hashCode()) * 31 + failures

    override fun toString() = "CellRecord($key @$version, fetchedAt $fetchedAtMs, failures $failures${if (removed) ", removed" else ""})"

    private companion object {
        val EMPTY = ByteArray(0)
    }
}

/**
 * T564 (ADR 0089 item 2): the schemas of one cell's map tiles as [CellRecord.schemas] keeps them: two bits a tile, in the order of
 * [Cells.bit] (row by row), the first tile in the low bits of the first byte. The codes are the block file's
 * (`docs/reference/block-format.md`): 0 unknown, 1 public, 2 mixed, 3 outdoors. Null and all zeros are the same. An array is
 * never changed once a record has it.
 */
object CellSchemas {
    private val BY_CODE = arrayOf(MapSchema.UNKNOWN, MapSchema.PUBLIC, MapSchema.MIXED, MapSchema.OUTDOORS)

    /** The bytes the marks of [key] take: 16 for a cell of 8 by 8 tiles, 1 for a tile that is its own cell. */
    fun bytes(key: CellKey): Int = (key.side * key.side * 2 + 7) / 8

    /** The mark of tile [x], [y] (of the cell's zoom, inside [key]) in [marks]. */
    fun at(marks: ByteArray?, key: CellKey, x: Int, y: Int): MapSchema {
        if (marks == null) return MapSchema.UNKNOWN
        val i = Cells.bit(key, x, y).countTrailingZeroBits()
        return BY_CODE[(marks[i shr 2].toInt() ushr (2 * (i and 3))) and 3]
    }

    /** [marks] with tile [x], [y] marked [schema]: [marks] itself when that changes nothing, null when no mark is left. */
    fun with(marks: ByteArray?, key: CellKey, x: Int, y: Int, schema: MapSchema): ByteArray? {
        if (at(marks, key, x, y) == schema) return marks
        val i = Cells.bit(key, x, y).countTrailingZeroBits()
        val shift = 2 * (i and 3)
        val out = marks?.copyOf() ?: ByteArray(bytes(key))
        out[i shr 2] = ((out[i shr 2].toInt() and (3 shl shift).inv()) or (BY_CODE.indexOf(schema) shl shift)).toByte()
        return out.takeIf { b -> b.any { it != 0.toByte() } }
    }

    /** The schema [key] names ([MapSchema.key], the `X-Dystopo-Schema` header); unknown for none or one a newer server made up. */
    fun ofKey(key: String?): MapSchema = MapSchema.entries.firstOrNull { it.key == key?.trim()?.lowercase() } ?: MapSchema.UNKNOWN

    /** The schema of a whole tile from an archive of [profile]: the public host's own schema is OpenMapTiles. */
    fun ofProfile(profile: VectorProfile?): MapSchema = when (profile) {
        VectorProfile.OUTDOORS -> MapSchema.OUTDOORS
        VectorProfile.OPENMAPTILES -> MapSchema.PUBLIC
        VectorProfile.UNKNOWN, null -> MapSchema.UNKNOWN
    }
}

/** T443: where the ledger codec reads from (a file on the phone, an array in a test). Streamed: nothing is read twice. */
fun interface CellLedgerSource {
    /** Reads up to [length] bytes into [into] at [offset]; the count read, or -1 at the end. */
    fun read(into: ByteArray, offset: Int, length: Int): Int
}

/** T443: where the ledger codec writes (an appending file on the phone, an array in a test). */
fun interface CellLedgerSink {
    fun write(bytes: ByteArray, offset: Int, length: Int)
}

/** T443: a [CellLedgerSource] over an array (tests; a ledger copied into memory). */
class ByteArrayLedgerSource(private val bytes: ByteArray) : CellLedgerSource {
    private var pos = 0
    override fun read(into: ByteArray, offset: Int, length: Int): Int {
        if (pos >= bytes.size) return -1
        val n = minOf(length, bytes.size - pos)
        bytes.copyInto(into, offset, pos, pos + n)
        pos += n
        return n
    }
}

/** T443: a [CellLedgerSink] into a growing array. */
class ByteArrayLedgerSink : CellLedgerSink {
    private var buf = ByteArray(256)
    var size = 0
        private set

    override fun write(bytes: ByteArray, offset: Int, length: Int) {
        if (size + length > buf.size) buf = buf.copyOf(maxOf(buf.size * 2, size + length))
        bytes.copyInto(buf, size, offset, offset + length)
        size += length
    }

    fun toByteArray(): ByteArray = buf.copyOf(size)
}

/**
 * T443: the ledger's file format (ADR 0060 as amended 2026-12-03): an append-only journal of framed records, versioned,
 * read as a stream and never loaded whole, compacted into a fresh file. Derived data (ADR 0033 §2): a file of another
 * version, or none, is discarded and rebuilt from the tiles, never migrated.
 *
 * **Layout.** A header of 8 bytes: the magic `DYCL` and the format version ([VERSION]) as a big-endian u32. Then records,
 * each framed as a big-endian u32 payload length (1 to [MAX_PAYLOAD]), a big-endian u32 CRC-32 (IEEE) of the payload,
 * and the payload. The payload (version 1): a flags byte (bit 0: removed), the key's source and route as strings, the
 * key's z, cx and cy as unsigned varints, the version as a string, fetched-at (epoch ms) and failures as unsigned
 * varints, then the reserved listing id and tile hashes as byte strings (a string or a byte string is an unsigned varint
 * length and its bytes, UTF-8 for a string; length 0 for none). Bytes after the known fields are ignored, so a field
 * added at the end keeps the version; a change to any field before it moves [VERSION].
 *
 * T564: one field was added so: the tiles' schemas ([CellSchemas]) as a byte string, left out when there are none, so such a
 * record has the bytes it had before. An app from before it reads the record without them and drops them when it writes the
 * record again; marks of another length than the cell's are read as none.
 *
 * **A torn tail.** Reading stops at the first frame that does not check: a length out of range, the file ending inside
 * the frame, a CRC that differs, or a payload that does not parse. Everything from there on is dropped, never misread;
 * [ReadResult.validBytes] is where the whole records end, and the writer truncates the file there before it appends.
 * (A bad frame in the middle drops the records after it too: the journal cannot tell a torn tail from a damaged middle,
 * and the ledger is derived, so a loss costs a rebuild of what was dropped, not data.)
 *
 * **Two records for one key.** A record is a fact about `(key, version)` ([CellRecord.id]). Read in journal order, a
 * later record with the same key and version replaces the earlier one whole (no field is merged); a record with
 * `removed` set deletes that key and version. Records of one key with different versions stand together: a cell may hold
 * two versions while it refreshes, and which one is served is the reader's rule (T443c: the newest present), not the
 * format's. [compact] applies exactly this rule.
 */
object CellLedgerFormat {
    /** The format version in the header; any other is a mismatch and the ledger is rebuilt. */
    const val VERSION = 1

    /** The header's length in bytes. */
    const val HEADER_BYTES = 8

    /** A frame's length and CRC in bytes. */
    const val FRAME_BYTES = 8

    /** The largest payload accepted: a vector cell's 64 tile hashes (1 kB) and room to spare; a longer length is a torn frame. */
    const val MAX_PAYLOAD = 64 * 1024

    private val MAGIC = byteArrayOf('D'.code.toByte(), 'Y'.code.toByte(), 'C'.code.toByte(), 'L'.code.toByte())

    enum class Status {
        /** Every byte read was a whole record. */
        OK,

        /** Whole records, then a frame that did not check: the tail from [ReadResult.validBytes] on is to be cut. */
        TORN_TAIL,

        /** No bytes at all, or fewer than a header: a fresh ledger (write the header). */
        EMPTY,

        /** The first bytes are not the magic: discard and rebuild. */
        NOT_A_LEDGER,

        /** The magic and another format version ([ReadResult.foundVersion]): discard and rebuild. */
        VERSION_MISMATCH,
    }

    /** What [read] saw: [records] whole records, the bytes they end at ([validBytes]) and the bytes after them ([droppedBytes]). */
    data class ReadResult(val status: Status, val records: Long, val validBytes: Long, val droppedBytes: Long, val foundVersion: Int?) {
        /** True when the file can be appended to (after truncating it to [validBytes]). */
        val usable: Boolean get() = status == Status.OK || status == Status.TORN_TAIL || status == Status.EMPTY
    }

    /** What [compact] wrote: [kept] records out of [read], [superseded] replaced by a later record, [removed] deleted ones. */
    data class CompactResult(val read: ReadResult, val kept: Long, val superseded: Long, val removed: Long, val bytesWritten: Long)

    /** The header of a fresh ledger. */
    fun header(): ByteArray = ByteArray(HEADER_BYTES).also { h ->
        MAGIC.copyInto(h)
        putU32(h, 4, VERSION.toLong())
    }

    fun writeHeader(sink: CellLedgerSink) {
        val h = header()
        sink.write(h, 0, h.size)
    }

    /** [record] as one framed record (length, CRC, payload). */
    fun frame(record: CellRecord): ByteArray {
        val p = payload(record)
        require(p.size in 1..MAX_PAYLOAD) { "record of ${p.size} bytes" }
        val out = ByteArray(FRAME_BYTES + p.size)
        putU32(out, 0, p.size.toLong())
        putU32(out, 4, Crc32.of(p, 0, p.size))
        p.copyInto(out, FRAME_BYTES)
        return out
    }

    /** Appends [record] to [sink] as one frame (the writer flushes and syncs on its own schedule). */
    fun append(sink: CellLedgerSink, record: CellRecord) {
        val f = frame(record)
        sink.write(f, 0, f.size)
    }

    /** The bytes [record] takes in the journal, its frame included. */
    fun recordBytes(record: CellRecord): Int = FRAME_BYTES + payload(record).size

    /** Streams every whole record of [source] to [onRecord] in journal order; see the object's comment for a torn tail. */
    fun read(source: CellLedgerSource, onRecord: (CellRecord) -> Unit): ReadResult {
        val r = Reader(source)
        val head = ByteArray(HEADER_BYTES)
        val got = r.readUpTo(head, HEADER_BYTES)
        if (got < HEADER_BYTES) {
            if (got > 0 && !MAGIC.indices.all { it >= got || head[it] == MAGIC[it] }) return ReadResult(Status.NOT_A_LEDGER, 0, 0, got.toLong(), null)
            return ReadResult(Status.EMPTY, 0, 0, got.toLong(), null)
        }
        if (!MAGIC.indices.all { head[it] == MAGIC[it] }) return ReadResult(Status.NOT_A_LEDGER, 0, 0, HEADER_BYTES + r.skipRest(), null)
        val version = getU32(head, 4).toInt()
        if (version != VERSION) return ReadResult(Status.VERSION_MISMATCH, 0, 0, HEADER_BYTES + r.skipRest(), version)
        var valid = HEADER_BYTES.toLong()
        var records = 0L
        val frame = ByteArray(FRAME_BYTES)
        var buf = ByteArray(256)
        while (true) {
            val f = r.readUpTo(frame, FRAME_BYTES)
            if (f == 0) return ReadResult(Status.OK, records, valid, 0, version)
            if (f < FRAME_BYTES) return ReadResult(Status.TORN_TAIL, records, valid, f.toLong(), version)
            val len = getU32(frame, 0)
            if (len < 1 || len > MAX_PAYLOAD) return ReadResult(Status.TORN_TAIL, records, valid, FRAME_BYTES + r.skipRest(), version)
            val n = len.toInt()
            if (buf.size < n) buf = ByteArray(maxOf(n, buf.size * 2))
            val p = r.readUpTo(buf, n)
            if (p < n) return ReadResult(Status.TORN_TAIL, records, valid, (FRAME_BYTES + p).toLong(), version)
            val record = if (Crc32.of(buf, 0, n) == getU32(frame, 4)) decode(buf, n) else null
            if (record == null) return ReadResult(Status.TORN_TAIL, records, valid, FRAME_BYTES + n + r.skipRest(), version)
            onRecord(record)
            records++
            valid += FRAME_BYTES + n
        }
    }

    /**
     * Writes the live records of the ledger [open] reads into [sink], a fresh file (the phone writes a temporary file and
     * renames it over the old one): one record per `(key, version)`, the last written, none removed, in the order of their
     * last write. Two passes over the source, so [open] is called twice; between them it holds one entry per distinct
     * `(key, version)` (its last record's ordinal), never the records. A ledger that is not usable ([ReadResult.usable])
     * writes nothing, not even a header: the caller rebuilds it. A torn tail is left out.
     */
    fun compact(open: () -> CellLedgerSource, sink: CellLedgerSink): CompactResult {
        val last = HashMap<Pair<CellKey, String>, Long>()
        var ordinal = 0L
        val first = read(open()) { last[it.id] = ordinal++ }
        if (!first.usable) return CompactResult(first, 0, 0, 0, 0)
        writeHeader(sink)
        var written = HEADER_BYTES.toLong()
        var kept = 0L
        var superseded = 0L
        var removed = 0L
        ordinal = 0L
        read(open()) { rec ->
            val i = ordinal++
            when {
                last[rec.id] != i -> superseded++
                rec.removed -> removed++
                else -> {
                    val f = frame(rec)
                    sink.write(f, 0, f.size)
                    written += f.size
                    kept++
                }
            }
        }
        return CompactResult(first, kept, superseded, removed, written)
    }

    // ---- the payload ----

    private fun payload(r: CellRecord): ByteArray {
        val w = Writer()
        w.u8(if (r.removed) 1 else 0)
        w.string(r.key.source)
        w.string(r.key.route)
        w.varint(r.key.z.toLong())
        w.varint(r.key.cx.toLong())
        w.varint(r.key.cy.toLong())
        w.string(r.version)
        w.varint(r.fetchedAtMs)
        w.varint(r.failures.toLong())
        w.bytes(r.listingId)
        w.bytes(r.tileHashes)
        if (r.schemas != null) w.bytes(r.schemas) // T564
        return w.toByteArray()
    }

    /** The record in [buf]'s first [n] bytes, or null when they do not parse (a frame that checks but is malformed). */
    private fun decode(buf: ByteArray, n: Int): CellRecord? = try {
        val p = Parser(buf, n)
        val flags = p.u8()
        val source = p.string()
        val route = p.string()
        val z = p.varint().toInt()
        val cx = p.varint()
        val cy = p.varint()
        val version = p.string()
        val fetchedAt = p.varint()
        val failures = p.varint()
        val listing = p.bytes()
        val hashes = p.bytes()
        val schemas = if (p.atEnd) null else p.bytes() // T564
        if (cx > Int.MAX_VALUE || cy > Int.MAX_VALUE || failures > Int.MAX_VALUE) null
        else CellKey(source, route, z, cx.toInt(), cy.toInt()).let { key ->
            CellRecord(key, version, fetchedAt, failures.toInt(), flags and 1 != 0, listing, hashes, schemas?.takeIf { it.size == CellSchemas.bytes(key) })
        }
    } catch (_: Exception) { // out of bounds, a bad varint, invalid UTF-8, a key out of range: never misread
        null
    }

    private class Writer {
        private var buf = ByteArray(64)
        private var size = 0

        private fun ensure(extra: Int) {
            if (size + extra > buf.size) buf = buf.copyOf(maxOf(buf.size * 2, size + extra))
        }

        fun u8(v: Int) {
            ensure(1)
            buf[size++] = v.toByte()
        }

        fun varint(v: Long) {
            require(v >= 0) { "varint $v" }
            var x = v
            while (x >= 0x80) {
                u8(((x and 0x7F) or 0x80).toInt())
                x = x ushr 7
            }
            u8(x.toInt())
        }

        fun bytes(b: ByteArray?) {
            val n = b?.size ?: 0
            varint(n.toLong())
            if (n > 0) {
                ensure(n)
                b!!.copyInto(buf, size)
                size += n
            }
        }

        fun string(s: String) = bytes(s.encodeToByteArray())

        fun toByteArray() = buf.copyOf(size)
    }

    private class Parser(private val buf: ByteArray, private val n: Int) {
        private var pos = 0

        val atEnd: Boolean get() = pos >= n

        fun u8(): Int {
            if (pos >= n) throw IndexOutOfBoundsException("payload ends")
            return buf[pos++].toInt() and 0xFF
        }

        fun varint(): Long {
            var v = 0L
            var shift = 0
            while (true) {
                val b = u8()
                if (shift > 56) throw IllegalArgumentException("varint too long")
                v = v or ((b and 0x7F).toLong() shl shift)
                if (b and 0x80 == 0) return v.also { require(it >= 0) { "varint overflows" } }
                shift += 7
            }
        }

        fun bytes(): ByteArray? {
            val len = varint()
            if (len > n - pos) throw IndexOutOfBoundsException("byte string past the payload")
            if (len == 0L) return null
            return buf.copyOfRange(pos, pos + len.toInt()).also { pos += len.toInt() }
        }

        fun string(): String = bytes()?.decodeToString(throwOnInvalidSequence = true) ?: ""
    }

    /** Reads exactly as asked unless the source ends; counts what it skips. */
    private class Reader(private val source: CellLedgerSource) {
        fun readUpTo(into: ByteArray, n: Int): Int {
            var got = 0
            while (got < n) {
                val k = source.read(into, got, n - got)
                if (k < 0) break
                got += k
            }
            return got
        }

        /** Reads to the end, returning the bytes passed over (for [ReadResult.droppedBytes]). */
        fun skipRest(): Long {
            val scratch = ByteArray(4096)
            var total = 0L
            while (true) {
                val k = source.read(scratch, 0, scratch.size)
                if (k < 0) return total
                total += k
            }
        }
    }

    private fun putU32(b: ByteArray, at: Int, v: Long) {
        for (i in 0 until 4) b[at + i] = ((v ushr (24 - 8 * i)) and 0xFF).toByte()
    }

    private fun getU32(b: ByteArray, at: Int): Long {
        var v = 0L
        for (i in 0 until 4) v = (v shl 8) or (b[at + i].toLong() and 0xFF)
        return v
    }
}

/** CRC-32 (IEEE 802.3, the zip and PNG polynomial), table-driven; pure Kotlin for `commonMain`. */
internal object Crc32 {
    private val TABLE = LongArray(256) { n ->
        var c = n.toLong()
        repeat(8) { c = if (c and 1L != 0L) 0xEDB88320L xor (c ushr 1) else c ushr 1 }
        c
    }

    fun of(b: ByteArray, offset: Int, length: Int): Long {
        var c = 0xFFFFFFFFL
        for (i in offset until offset + length) c = TABLE[((c xor b[i].toLong()) and 0xFF).toInt()] xor (c ushr 8)
        return c xor 0xFFFFFFFFL
    }
}
