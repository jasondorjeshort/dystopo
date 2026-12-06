package io.github.jasondorjeshort.dystopo.app.online

import io.github.jasondorjeshort.dystopo.areas.CellKey
import io.github.jasondorjeshort.dystopo.areas.CellLedgerFormat
import io.github.jasondorjeshort.dystopo.areas.CellProgress
import io.github.jasondorjeshort.dystopo.areas.CellRecord
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * T443b (ADR 0060 as amended 2026-12-03): the cell ledger on the phone beside the tile index: appended, flushed and read back; a
 * torn tail cut before the next append; compacted by a temporary file and a rename; the rule by which it follows the index (a kill
 * between the header's two writes keeps it, a snapshot another build wrote does not); the rebuild of a small store from the index's
 * keys and a large store left building; a tile removed from the index and Clear. Synthetic keys only.
 */
class CellLedgerTest {
    private val src = "10.0.2.2_8730"
    private fun key(cx: Int, cy: Int, z: Int = 14, route: String = "osm") = CellKey(src, route, z, cx, cy)

    private fun dir(): File = Files.createTempDirectory("cells").toFile()

    private val open = HashMap<File, CellLedger>()

    /**
     * A ledger loaded over an index at [gen] holding [keys] (its keys walked by the rebuild); the one open over [d] before is closed
     * first, as a process's end closes its files (Windows refuses a rename over a file another stream holds open).
     */
    private fun loaded(d: File, gen: Long, keys: List<String> = emptyList(), small: Int = 1000, slack: Long = CellLedger.COMPACT_SLACK): CellLedger {
        open.remove(d)?.close()
        return CellLedger(File(d, "tiles.cells"), clock = { 1_000_000L }, smallStoreKeys = small, compactSlack = slack).also { l ->
            l.load({ gen }, keys.size) { f -> keys.forEach(f) }
            open[d] = l
        }
    }

    @Test
    fun appendedRecordsAreReadBackAfterARestart() {
        val d = dir()
        val a = loaded(d, 0)
        assertEquals(CellLedger.STATE_READY, a.state, "no ledger and an empty index: rebuilt, nothing in it (${a.json()})")
        a.append(CellProgress.completed(key(1, 2), "v1", 500))
        a.append(CellProgress.failed(null, key(3, 4), "v1"))
        a.append(CellProgress.completed(key(1, 2, z = 13, route = "dem"), "", 600))
        assertTrue(a.flush(sync = true))
        assertEquals(1, a.records(key(1, 2)).size)
        val b = loaded(d, 0)
        assertEquals(CellLedger.STATE_READY, b.state, "${b.json()}")
        assertEquals(3, b.cells)
        assertEquals(500L, b.records(key(1, 2)).single().fetchedAtMs)
        assertEquals(1, b.view().record(key(3, 4), "v1")!!.failures)
        assertEquals("ok", (b.lastLoad!!["status"]))
        assertNull(b.lastRebuild, "it followed the index: no rebuild")
    }

    @Test
    fun aTornTailIsCutBeforeTheNextAppend() {
        val d = dir()
        val a = loaded(d, 7)
        a.append(CellProgress.completed(key(1, 1), "v1", 10))
        a.append(CellProgress.completed(key(2, 1), "v1", 11))
        a.flush(sync = true)
        val f = File(d, "tiles.cells")
        val whole = f.length()
        f.appendBytes(byteArrayOf(0, 0, 0, 40, 1, 2, 3)) // a frame cut by a kill
        val b = loaded(d, 7)
        assertEquals("torn_tail", b.lastLoad!!["status"])
        assertEquals(whole, f.length(), "truncated to the last whole record")
        b.append(CellProgress.completed(key(3, 1), "v1", 12))
        b.flush(sync = true)
        val c = loaded(d, 7)
        assertEquals("ok", c.lastLoad!!["status"])
        assertEquals(3, c.cells)
    }

    @Test
    fun compactionKeepsTheLiveRecordsInAFreshFile() {
        val d = dir()
        val a = loaded(d, 1, slack = 1_000)
        repeat(400) { i -> a.append(CellRecord(key(i % 4, 0), "v1", 100L + i, failures = i % 3)) }
        a.append(CellRecord(key(3, 0), "v1", 1, removed = true))
        a.flush(sync = true)
        // the writer compacts once its queue runs dry; wait for it
        val f = File(d, "tiles.cells")
        val deadline = System.currentTimeMillis() + 5_000
        while (f.length() > 2_000 && System.currentTimeMillis() < deadline) Thread.sleep(20)
        a.flush(sync = true)
        assertTrue(a.compactions.get() > 0, "${a.json()}")
        assertTrue(f.length() < 400 * 30, "compacted: ${f.length()} bytes")
        assertFalse(File(d, "tiles.cells.tmp").exists())
        val b = loaded(d, 1)
        assertEquals(3, b.cells, "keys 0 to 2; key 3 removed")
        assertEquals(100L + 398, b.records(key(2, 0)).single().fetchedAtMs, "the last record of each key")
    }

    @Test
    fun aKillBetweenTheTwoWritesKeepsTheLedgerAndAnotherBuildsSnapshotDoesNot() {
        val d = dir()
        val a = loaded(d, 5)
        a.append(CellProgress.completed(key(1, 1), "v1", 10))
        a.flush(sync = true)
        assertEquals(5L to 5L, a.readHead())
        // our build's write of snapshot 6: the header first, then the snapshot; a kill between them
        a.before(5, 6)
        assertEquals(5L to 6L, a.readHead())
        assertEquals(CellLedger.STATE_READY, loaded(d, 5).state, "killed before the snapshot's rename: the index loads at 5")
        assertEquals(CellLedger.STATE_READY, loaded(d, 6).state, "killed after it: the index loads at 6")
        a.after(6)
        assertEquals(6L to 6L, a.readHead())
        // a kill after the journal turned over and before the rename: the index loads at 6, its next write is 8
        a.before(6, 8)
        assertEquals(6L to 8L, a.readHead())
        a.after(8)
        assertEquals(1, loaded(d, 8).cells, "the ledger kept")
        // a v0.1.54 build ran on the store and wrote its snapshot (9): the ledger does not follow, and a small store is rebuilt
        val keys = listOf("$src/osm@v1/14/8/16.pbf", "$src/osm@v1/14/9/17.pbf", "$src/osm@v1/14/20/16.pbf", "$src/dem/12/4/4.png", "$src/contours-x/14/1/1.pbf")
        val b = loaded(d, 9, keys)
        assertEquals(CellLedger.STATE_READY, b.state)
        assertNotNull(b.lastRebuild, "${b.json()}")
        assertEquals(3, b.cells, "two osm cells (8,16 and 9,17 share cell 1,2) and a dem cell; contours are not kept")
        assertEquals(1_000_000L, b.records(CellKey(src, "osm", 14, 1, 2)).single().fetchedAtMs, "the rebuild's time, never 0")
        assertEquals("", b.records(CellKey(src, "dem", 12, 1, 1)).single().version)
        assertEquals(9L to 9L, b.readHead())
        // a large store that does not follow is left building: nothing appended, no records read
        val c = loaded(d, 11, keys, small = 2)
        assertEquals(CellLedger.STATE_BUILDING, c.state, "${c.json()}")
        c.append(CellProgress.completed(key(1, 1), "v1", 10))
        assertEquals(1L, c.droppedAppends.get())
        assertEquals(0, c.view().records(key(1, 2)).size)
        // a header that does not follow is left alone by the hooks
        c.before(11, 12)
        assertEquals(9L to 9L, c.readHead())
    }

    @Test
    fun theRuleAndTheKeys() {
        assertTrue(CellLedger.follows(3L to 4L, 3, CellLedgerFormat.Status.OK))
        assertTrue(CellLedger.follows(3L to 4L, 4, CellLedgerFormat.Status.TORN_TAIL))
        assertTrue(CellLedger.follows(3L to 3L, 3, CellLedgerFormat.Status.EMPTY))
        assertFalse(CellLedger.follows(3L to 4L, 5, CellLedgerFormat.Status.OK))
        assertFalse(CellLedger.follows(null, 0, CellLedgerFormat.Status.EMPTY))
        assertFalse(CellLedger.follows(3L to 3L, 3, CellLedgerFormat.Status.VERSION_MISMATCH))
        assertEquals(CellKey(src, "osm", 14, 1, 2) to "v9", CellLedger.cellOf("$src/osm@v9/14/8/17.pbf"))
        assertEquals(CellKey(src, "dem", 13, 2, 3) to "", CellLedger.cellOf("$src/dem/13/9/12.png"))
        assertEquals(CellKey(src, "osm", 7, 20, 44) to "", CellLedger.cellOf("$src/osm/7/20/44.pbf"), "below z10 a tile is its own cell")
        assertNull(CellLedger.cellOf("$src/glyphs/Noto/0-255.pbf"))
        assertNull(CellLedger.cellOf("$src/contours-10m/14/1/1.pbf"))
    }

    @Test
    fun aTileRemovedTakesItsCellsRecordOffAndClearEmptiesIt() {
        val d = dir()
        val a = loaded(d, 2)
        a.append(CellProgress.completed(key(1, 2), "v1", 10))
        a.append(CellProgress.failed(null, key(5, 5), "v1"))
        a.indexChanged("$src/osm@v1/14/8/16.pbf", present = true)
        assertEquals(1, a.records(key(1, 2)).size, "an add changes nothing")
        a.indexChanged("$src/osm@v1/14/8/16.pbf", present = false)
        assertEquals(0, a.records(key(1, 2)).size, "the cell is no longer whole at v1")
        a.indexChanged("$src/osm@v1/14/40/40.pbf", present = false)
        assertEquals(1, a.records(key(5, 5)).size, "a record never made whole stays (its failures count)")
        a.cleared(3)
        assertEquals(0, a.cells)
        assertEquals(3L to 3L, a.readHead())
        a.append(CellProgress.completed(key(1, 1), "v1", 20))
        a.flush(sync = true)
        assertEquals(1, loaded(d, 3).cells)
    }
}
