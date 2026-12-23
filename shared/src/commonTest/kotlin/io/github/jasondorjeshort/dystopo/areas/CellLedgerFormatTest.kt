package io.github.jasondorjeshort.dystopo.areas

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** T443: the ledger's journal: a round trip, a torn tail, a compaction, a version mismatch, two versions of one cell. */
class CellLedgerFormatTest {
    private val src = "10.0.2.2_8765"
    private fun key(i: Int, route: String = AreaManifest.ROUTE_OSM, z: Int = 14) = CellKey(src, route, z, 300 + i, 700 + i / 3)

    private fun journal(records: List<CellRecord>): ByteArray {
        val sink = ByteArrayLedgerSink()
        CellLedgerFormat.writeHeader(sink)
        for (r in records) CellLedgerFormat.append(sink, r)
        return sink.toByteArray()
    }

    private fun readAll(bytes: ByteArray): Pair<CellLedgerFormat.ReadResult, List<CellRecord>> {
        val out = ArrayList<CellRecord>()
        val res = CellLedgerFormat.read(ByteArrayLedgerSource(bytes)) { out += it }
        return res to out
    }

    private val sample = listOf(
        CellRecord(key(0), "20261122_124456_pt", 1_764_700_000_000L),
        CellRecord(key(1, AreaManifest.ROUTE_DEM, 13), "best-v2.3f9a", 1_764_700_000_500L, failures = 2),
        CellRecord(key(2, z = 9), "", 0L, failures = 0, removed = true),
        CellRecord(key(3), "v", 5L, listingId = ByteArray(16) { it.toByte() }, tileHashes = ByteArray(64 * 16) { (it * 7).toByte() }),
        CellRecord(CellKey("pässe-ünïcode", "osm", 30, Int.MAX_VALUE, Int.MAX_VALUE), "é", Long.MAX_VALUE, Int.MAX_VALUE),
    )

    @Test
    fun roundTrip() {
        val bytes = journal(sample)
        val (res, back) = readAll(bytes)
        assertEquals(CellLedgerFormat.Status.OK, res.status)
        assertEquals(sample, back)
        assertEquals(sample.size.toLong(), res.records)
        assertEquals(bytes.size.toLong(), res.validBytes)
        assertEquals(0L, res.droppedBytes)
        assertEquals(bytes.size, CellLedgerFormat.HEADER_BYTES + sample.sumOf { CellLedgerFormat.recordBytes(it) })
        assertNull(back[0].listingId) // none written, none read
        assertEquals(16, back[3].listingId!!.size)
    }

    @Test
    fun aTypicalRecordIsSmall() {
        val r = CellRecord(key(0), "20261122_124456_pt", 1_764_700_000_000L)
        // 8 frame + flags 1 + source 14 + route 4 + z 1 + cx 2 + cy 2 + version 19 + fetchedAt 6 + failures 1 + 2 reserved.
        assertEquals(60, CellLedgerFormat.recordBytes(r))
    }

    @Test
    fun aTornTailIsCutAtTheLastWholeRecord() {
        val bytes = journal(sample)
        val whole = CellLedgerFormat.HEADER_BYTES + sample.dropLast(1).sumOf { CellLedgerFormat.recordBytes(it) }
        // Every truncation inside the last record reads the records before it and no more.
        for (cut in whole until bytes.size) {
            val (res, back) = readAll(bytes.copyOf(cut))
            if (cut == whole) assertEquals(CellLedgerFormat.Status.OK, res.status) else assertEquals(CellLedgerFormat.Status.TORN_TAIL, res.status, "cut $cut")
            assertEquals(sample.dropLast(1), back, "cut $cut")
            assertEquals(whole.toLong(), res.validBytes)
            assertEquals((cut - whole).toLong(), res.droppedBytes)
            assertTrue(res.usable)
        }
        // A flipped byte in the last payload fails its CRC: dropped, never misread.
        val flipped = bytes.copyOf().also { it[it.size - 3] = (it[it.size - 3].toInt() xor 0x40).toByte() }
        val (res, back) = readAll(flipped)
        assertEquals(CellLedgerFormat.Status.TORN_TAIL, res.status)
        assertEquals(sample.dropLast(1), back)
        assertEquals(whole.toLong(), res.validBytes)
        // Garbage after the records (a length past the limit) is a torn tail too.
        val junk = bytes + byteArrayOf(0x7F, 0x7F, 0x7F, 0x7F, 1, 2, 3, 4, 5)
        val (res2, back2) = readAll(junk)
        assertEquals(CellLedgerFormat.Status.TORN_TAIL, res2.status)
        assertEquals(sample, back2)
        assertEquals(bytes.size.toLong(), res2.validBytes)
        assertEquals(9L, res2.droppedBytes)
        // Appending after cutting at validBytes reads whole again.
        val sink = ByteArrayLedgerSink()
        val kept = flipped.copyOf(res.validBytes.toInt())
        sink.write(kept, 0, kept.size)
        CellLedgerFormat.append(sink, sample.last())
        assertEquals(sample, readAll(sink.toByteArray()).second)
    }

    @Test
    fun aFrameThatChecksButDoesNotParseIsDropped() {
        // A valid CRC over a payload that ends inside a string: a writer bug, still never misread.
        val payload = byteArrayOf(0, 20, 'a'.code.toByte())
        val frame = ByteArray(8 + payload.size)
        frame[3] = payload.size.toByte()
        val crc = Crc32.of(payload, 0, payload.size)
        for (i in 0 until 4) frame[4 + i] = ((crc ushr (24 - 8 * i)) and 0xFF).toByte()
        payload.copyInto(frame, 8)
        val bytes = journal(sample.take(2)) + frame
        val (res, back) = readAll(bytes)
        assertEquals(CellLedgerFormat.Status.TORN_TAIL, res.status)
        assertEquals(sample.take(2), back)
    }

    @Test
    fun theCrcIsIeee() {
        val s = "123456789".encodeToByteArray()
        assertEquals(0xCBF43926L, Crc32.of(s, 0, s.size))
    }

    @Test
    fun aVersionMismatchOrAnotherFileIsRebuiltNotRead() {
        val bytes = journal(sample)
        val other = bytes.copyOf().also { it[7] = 2 } // the header's version: 2
        val (res, back) = readAll(other)
        assertEquals(CellLedgerFormat.Status.VERSION_MISMATCH, res.status)
        assertEquals(2, res.foundVersion)
        assertTrue(back.isEmpty())
        assertFalse(res.usable)
        assertEquals(0L, res.validBytes)
        val notOurs = bytes.copyOf().also { it[0] = 'X'.code.toByte() }
        assertEquals(CellLedgerFormat.Status.NOT_A_LEDGER, readAll(notOurs).first.status)
        assertEquals(CellLedgerFormat.Status.EMPTY, readAll(ByteArray(0)).first.status)
        assertEquals(CellLedgerFormat.Status.EMPTY, readAll(bytes.copyOf(5)).first.status) // a torn header
        assertTrue(readAll(ByteArray(0)).first.usable)
        // compact writes nothing for a ledger it must not read.
        val sink = ByteArrayLedgerSink()
        val c = CellLedgerFormat.compact({ ByteArrayLedgerSource(other) }, sink)
        assertEquals(CellLedgerFormat.Status.VERSION_MISMATCH, c.read.status)
        assertEquals(0, sink.size)
    }

    @Test
    fun twoRecordsForOneKeyAndACompaction() {
        val k = key(0)
        val j = key(1)
        val records = listOf(
            CellRecord(k, "v1", 100L),
            CellRecord(j, "v1", 110L),
            CellRecord(k, "v1", 120L, failures = 1), // replaces k@v1 whole
            CellRecord(k, "v2", 200L), // a second version of k: both stand
            CellRecord(j, "v1", 0L, removed = true), // j@v1 gone
            CellRecord(key(2), "v1", 300L),
            CellRecord(key(2), "v1", 310L),
        )
        val bytes = journal(records) + byteArrayOf(0, 0, 0) // and a torn tail
        var opened = 0
        val sink = ByteArrayLedgerSink()
        val c = CellLedgerFormat.compact({ opened++; ByteArrayLedgerSource(bytes) }, sink)
        assertEquals(2, opened) // two streamed passes, nothing held but one entry per (key, version)
        assertEquals(CellLedgerFormat.Status.TORN_TAIL, c.read.status)
        assertEquals(3L, c.kept)
        assertEquals(3L, c.superseded) // k@v1 at 100, j@v1 at 110, key(2)@v1 at 300
        assertEquals(1L, c.removed)
        val (res, back) = readAll(sink.toByteArray())
        assertEquals(CellLedgerFormat.Status.OK, res.status)
        assertEquals(listOf(records[2], records[3], records[6]), back) // in the order of their last write
        assertEquals(sink.size.toLong(), c.bytesWritten)
        // Compacting a compacted ledger changes nothing.
        val again = ByteArrayLedgerSink()
        CellLedgerFormat.compact({ ByteArrayLedgerSource(sink.toByteArray()) }, again)
        assertTrue(sink.toByteArray().contentEquals(again.toByteArray()))
    }

    // --- T564: the tiles' schemas ---

    @Test
    fun theSchemasOfACellAreTwoBitsATileInTheBlockFilesCodes() {
        val k = key(0) // tiles 2400..2407, 5600..5607
        val x0 = k.cx shl 3
        val y0 = k.cy shl 3
        assertEquals(16, CellSchemas.bytes(k))
        assertEquals(1, CellSchemas.bytes(key(0, z = 9)), "below z10 a tile is its own cell")
        var m: ByteArray? = null
        for ((i, s) in listOf(MapSchema.UNKNOWN, MapSchema.PUBLIC, MapSchema.MIXED, MapSchema.OUTDOORS).withIndex()) m = CellSchemas.with(m, k, x0 + i, y0, s)
        assertEquals(0b11_10_01_00, m!![0].toInt() and 0xFF, "0 unknown, 1 public, 2 mixed, 3 outdoors, the first tile lowest")
        m = CellSchemas.with(m, k, x0 + 7, y0 + 7, MapSchema.OUTDOORS)
        assertEquals(0b11_00_00_00, m!![15].toInt() and 0xFF)
        assertEquals(MapSchema.MIXED, CellSchemas.at(m, k, x0 + 2, y0))
        assertEquals(MapSchema.OUTDOORS, CellSchemas.at(m, k, x0 + 7, y0 + 7))
        assertEquals(MapSchema.UNKNOWN, CellSchemas.at(m, k, x0, y0 + 7))
        assertEquals(MapSchema.UNKNOWN, CellSchemas.at(null, k, x0, y0))
        // a mark that changes nothing gives the array back; another leaves the old array as it was; the last one gone is null
        assertSame(m, CellSchemas.with(m, k, x0 + 2, y0, MapSchema.MIXED))
        val other = CellSchemas.with(m, k, x0 + 2, y0, MapSchema.PUBLIC)
        assertEquals(MapSchema.PUBLIC, CellSchemas.at(other, k, x0 + 2, y0))
        assertEquals(MapSchema.MIXED, CellSchemas.at(m, k, x0 + 2, y0))
        val one = CellSchemas.with(null, k, x0, y0, MapSchema.PUBLIC)
        assertNull(CellSchemas.with(one, k, x0, y0, MapSchema.UNKNOWN))
        assertNull(CellSchemas.with(null, k, x0, y0, MapSchema.UNKNOWN))
        // the names of the header; a newer server's word is unknown
        for (s in MapSchema.entries) assertEquals(s, CellSchemas.ofKey(s.key))
        assertEquals(MapSchema.UNKNOWN, CellSchemas.ofKey("alpine"))
        assertEquals(MapSchema.UNKNOWN, CellSchemas.ofKey(null))
    }

    @Test
    fun theSchemasAreOneFieldAtTheRecordsEnd() {
        val bare = CellRecord(key(0), "v", 5L)
        val marks = CellSchemas.with(null, key(0), key(0).cx shl 3, key(0).cy shl 3, MapSchema.OUTDOORS)
        val marked = bare.withSchemas(marks)
        val a = CellLedgerFormat.frame(bare)
        val b = CellLedgerFormat.frame(marked)
        // the payload of the release before, then 17 bytes that a reader from before passes over
        assertEquals(a.size + 17, b.size)
        assertEquals(a.drop(CellLedgerFormat.FRAME_BYTES), b.drop(CellLedgerFormat.FRAME_BYTES).dropLast(17))
        assertEquals(1, CellLedgerFormat.VERSION)
        val dem = CellRecord(key(1, AreaManifest.ROUTE_DEM, 13), "v", 5L)
        val (res, back) = readAll(journal(listOf(bare, marked, dem)))
        assertEquals(CellLedgerFormat.Status.OK, res.status)
        assertEquals(listOf(bare, marked, dem), back)
        assertTrue(bare != marked, "the marks are part of the record")
        assertNull(back[0].schemas)
        // marks of another length than the cell's: the record stands without them
        val wrong = readAll(journal(listOf(bare.withSchemas(ByteArray(3) { 1 }), dem)))
        assertEquals(CellLedgerFormat.Status.OK, wrong.first.status)
        assertEquals(listOf(bare, dem), wrong.second)
    }

    /** The payload decoder of v0.1.60, frozen: it stops after the tiles' hashes and never asks whether bytes remain. */
    private fun decodeV060(p: ByteArray): CellRecord {
        var pos = 0
        fun u8() = p[pos++].toInt() and 0xFF
        fun varint(): Long {
            var v = 0L
            var shift = 0
            while (true) {
                val b = u8()
                v = v or ((b and 0x7F).toLong() shl shift)
                if (b and 0x80 == 0) return v
                shift += 7
            }
        }
        fun bytes(): ByteArray? { val n = varint().toInt(); return if (n == 0) null else p.copyOfRange(pos, pos + n).also { pos += n } }
        fun string() = bytes()?.decodeToString() ?: ""
        val flags = u8()
        val source = string()
        val route = string()
        val key = CellKey(source, route, varint().toInt(), varint().toInt(), varint().toInt())
        return CellRecord(key, string(), varint(), varint().toInt(), flags and 1 != 0, bytes(), bytes())
    }

    @Test
    fun theLastReleaseReadsAMarkedRecordWithoutItsMarksAndWritesItSo() {
        val k = key(0)
        val bare = CellRecord(k, "v", 5L, failures = 2)
        val marked = bare.withSchemas(CellSchemas.with(null, k, k.cx shl 3, k.cy shl 3, MapSchema.OUTDOORS))
        val f = CellLedgerFormat.frame(marked)
        val old = decodeV060(f.copyOfRange(CellLedgerFormat.FRAME_BYTES, f.size))
        assertEquals(bare, old)
        // its compaction writes what it read: every mark is gone, the record otherwise as it was
        assertEquals(CellLedgerFormat.frame(bare).toList(), CellLedgerFormat.frame(old).toList())
    }
}
