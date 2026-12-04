package io.github.jasondorjeshort.dystopo.areas

import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * T443: the codec driven over a real file, as the phone's writer (T443b) will drive it: append, a torn tail from a write
 * cut short, truncate to the whole records and append again, then compact into a temporary file renamed over the old.
 */
class CellLedgerFileTest {
    private val opened = ArrayList<java.io.InputStream>()

    /** A streamed source over [f]; closed by [closeAll] (Windows refuses to replace a file still open). */
    private fun source(f: File): CellLedgerSource {
        val input = FileInputStream(f).buffered().also { opened += it }
        return CellLedgerSource { into, off, len -> input.read(into, off, len) }
    }

    private fun closeAll() {
        opened.forEach { it.close() }
        opened.clear()
    }

    private fun sink(out: FileOutputStream) = CellLedgerSink { b, off, len -> out.write(b, off, len) }

    private fun readAll(f: File): Pair<CellLedgerFormat.ReadResult, List<CellRecord>> {
        val out = ArrayList<CellRecord>()
        val r = CellLedgerFormat.read(source(f)) { out += it }
        closeAll()
        return r to out
    }

    @Test
    fun appendTearTruncateAppendCompact() {
        val dir = Files.createTempDirectory("cells").toFile()
        try {
            val ledger = File(dir, "cells.bin")
            val records = (0 until 500).map { i -> CellRecord(CellKey("10.0.2.2_8765", if (i % 2 == 0) "dem" else "osm", 13, 1300 + i % 50, 2900 + i / 50), "v${i % 3}", 1_764_700_000_000L + i) }
            FileOutputStream(ledger).use { out ->
                CellLedgerFormat.writeHeader(sink(out))
                for (r in records) CellLedgerFormat.append(sink(out), r)
            }
            assertEquals(records, readAll(ledger).second)

            // A write cut short: half a frame at the end.
            val extra = CellLedgerFormat.frame(records[0])
            FileOutputStream(ledger, true).use { it.write(extra, 0, extra.size / 2) }
            val (torn, back) = readAll(ledger)
            assertEquals(CellLedgerFormat.Status.TORN_TAIL, torn.status)
            assertEquals(records, back)

            // The writer cuts the file at the whole records and appends.
            RandomAccessFile(ledger, "rw").use { it.setLength(torn.validBytes) }
            val later = CellRecord(records[7].key, records[7].version, 1_764_800_000_000L, failures = 1)
            FileOutputStream(ledger, true).use { CellLedgerFormat.append(sink(it), later) }
            val (res, after) = readAll(ledger)
            assertEquals(CellLedgerFormat.Status.OK, res.status)
            assertEquals(records + later, after)

            // Compaction into a fresh file, renamed over the old one.
            val tmp = File(dir, "cells.bin.tmp")
            val c = FileOutputStream(tmp).use { out -> CellLedgerFormat.compact({ source(ledger) }, sink(out)) }
            closeAll()
            Files.move(tmp.toPath(), ledger.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            val distinct = (records + later).groupBy { it.id }.mapValues { it.value.last() }
            assertEquals(distinct.size.toLong(), c.kept)
            assertEquals(records.size + 1L - distinct.size, c.superseded)
            val (cres, compacted) = readAll(ledger)
            assertEquals(CellLedgerFormat.Status.OK, cres.status)
            assertEquals(distinct.values.toSet(), compacted.toSet())
            assertEquals(ledger.length(), c.bytesWritten)
        } finally {
            closeAll()
            dir.deleteRecursively()
        }
    }
}
