package io.github.jasondorjeshort.dystopo.app.online

import io.github.jasondorjeshort.dystopo.areas.CellKey
import io.github.jasondorjeshort.dystopo.areas.CellLedgerFormat
import io.github.jasondorjeshort.dystopo.areas.CellProgress
import io.github.jasondorjeshort.dystopo.areas.CellRecord
import io.github.jasondorjeshort.dystopo.areas.AreaPins
import io.github.jasondorjeshort.dystopo.areas.CellFreshness
import io.github.jasondorjeshort.dystopo.areas.CellMask
import io.github.jasondorjeshort.dystopo.areas.CellState
import io.github.jasondorjeshort.dystopo.areas.CellVersions
import io.github.jasondorjeshort.dystopo.areas.CellSet
import io.github.jasondorjeshort.dystopo.areas.HeldTiles
import io.github.jasondorjeshort.dystopo.areas.MapSchema
import io.github.jasondorjeshort.dystopo.areas.TileSet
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
 * between the header's two writes keeps it, a snapshot another build wrote does not); a tile removed from the index and Clear.
 * T443j: the build from the index's keys whatever the store's size: dated by the area records (never 0), in the build's order; paused
 * while the gate is shut and going on from its position; a kill midway resumed from the journalled position; a Clear starting it over;
 * a tile added meanwhile recorded at its end. Synthetic keys only.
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
    private fun loaded(d: File, gen: Long, keys: List<String> = emptyList(), slack: Long = CellLedger.COMPACT_SLACK): CellLedger {
        open.remove(d)?.close()
        return CellLedger(File(d, "tiles.cells"), clock = { 1_000_000L }, compactSlack = slack).also { l ->
            l.load({ gen }, keys.size, scanOf(keys))
            open[d] = l
        }
    }

    /**
     * T443j: [keys] as `TileCache.forEachTile` gives them: a key of the packed shape as its group's prefix and z/x/y (the group
     * numbered by prefix and extension, as the index does), any other (or one marked `!`) as its string; [between] after every
     * [chunk] keys. The list is read when the scan runs, so a test may change it between runs.
     */
    private fun scanOf(keys: List<String>, chunk: Int = 2): CellLedger.Scan = CellLedger.Scan { between, tile, other ->
        val groups = HashMap<String, Int>()
        keys.chunked(chunk).forEachIndexed { i, c ->
            if (i > 0) between()
            for (k in c) {
                val m = PACKED.find(k)
                if (m == null) other(k.removePrefix("!")) else { // a key marked `!` goes as a string
                    val (prefix, z, x, y, ext) = m.destructured
                    tile.tile(groups.getOrPut("$prefix $ext") { groups.size }, prefix, z.toInt(), x.toInt(), y.toInt())
                }
            }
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
        // T443j: a store that does not follow is built whatever its size (T443b left a large one building)
        val c = loaded(d, 11, keys)
        assertEquals(CellLedger.STATE_READY, c.state, "${c.json()}")
        assertEquals(3, c.cells)
        assertEquals(11L to 11L, c.readHead())
        // a header that does not follow is left alone by the hooks
        File(d, "tiles.cells.head").writeText("DYCH 1 4 4")
        c.before(11, 12)
        assertEquals(4L to 4L, c.readHead())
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

    // --- T443j: the build ---

    /** T443j: a gate the test opens and shuts (ADR 0071's, as `Foreground.walkGate` is on the phone). */
    private class TestGate(@Volatile var isOpen: Boolean = true) : WalkGate {
        private val o = Object()
        override val open: Boolean get() = isOpen
        override fun awaitOpen() = synchronized(o) { if (!isOpen) o.wait(20) }
        override fun why() = if (isOpen) "open" else "shut"
        fun set(v: Boolean) {
            isOpen = v
            synchronized(o) { o.notifyAll() }
        }
    }

    /** T443j: a ledger over [d] with the build's knobs; the one open over [d] before is closed first. */
    private fun ledger(d: File, gate: WalkGate = WalkGate.OPEN, batch: Int = 2, dater: CellLedger.Dater = CellLedger.Dater.NONE): CellLedger {
        open.remove(d)?.close()
        return CellLedger(File(d, "tiles.cells"), clock = { 1_000_000L }, gate = gate, dater = { dater }, batchCells = batch).also { open[d] = it }
    }

    /** T443j: [n] osm cells at v1, one z14 tile each: cell (i, i % 3). */
    private fun osmKeys(n: Int) = (0 until n).map { "$src/osm@v1/14/${it * 8 + 1}/${(it % 3) * 8 + 2}.pbf" }

    /** T443j: the keys of the ledger's records in the file's order. */
    private fun fileOrder(d: File): List<String> {
        val out = ArrayList<String>()
        File(d, "tiles.cells").inputStream().use { input ->
            CellLedgerFormat.read(io.github.jasondorjeshort.dystopo.areas.CellLedgerSource { b, o, n -> input.read(b, o, n) }) { out += "${it.key.route} z${it.key.z} ${it.key.cx},${it.key.cy}@${it.version}" }
        }
        return out
    }

    private fun waitFor(what: String, ms: Long = 5_000, ok: () -> Boolean) {
        val until = System.currentTimeMillis() + ms
        while (!ok()) {
            check(System.currentTimeMillis() < until) { "timed out waiting for $what" }
            Thread.sleep(5)
        }
    }

    @Test
    fun theBuildDatesEachCellByItsOldestAreaAndWritesTheBuildsOrder() {
        val d = dir()
        // two covers at z14: tiles 0..15 x 0..7 downloaded at 5,000, tiles 8..15 x 0..7 at 3,000 (the older of the two)
        val wide = AreaPins(listOf(mapOf(14 to TileSet(14).apply { addRow(0, 0, 15); addRow(7, 0, 15) })))
        val narrow = AreaPins(listOf(mapOf(14 to TileSet(14).apply { addRow(0, 8, 15) })))
        val dater = CellLedger.areaDater(listOf(wide to 5_000L, narrow to 3_000L, AreaPins(emptyList()) to 1L))
        val keys = listOf(
            "$src/osm@v1/14/1/2.pbf", "$src/osm@v1/14/9/3.pbf", "$src/osm@v1/14/17/2.pbf", "$src/osm@v1/14/18/4.pbf",
            "!$src/osm@v2/14/2/1.pbf", "$src/dem/13/400/400.png", "$src/osm/7/20/44.pbf", "$src/contours-10m/14/1/1.pbf", "!glyphs/x",
        )
        val l = ledger(d, dater = dater)
        l.load({ 6 }, keys.size, scanOf(keys))
        assertEquals(CellLedger.STATE_READY, l.state, "${l.json()}")
        assertEquals(5, l.cells, "osm z14 cells 0,0 (v1 and v2), 1,0 and 2,0; dem 100,100; osm z7 20,44")
        assertEquals(5_000L, l.records(key(0, 0)).first { it.version == "v1" }.fetchedAtMs, "the wide cover's time")
        assertEquals(3_000L, l.records(key(1, 0)).single().fetchedAtMs, "the oldest of the covers holding it")
        assertEquals(1_000_000L, l.records(key(2, 0)).single().fetchedAtMs, "no area holds it: the build's time, never 0")
        assertEquals(setOf("v1", "v2"), l.records(key(0, 0)).map { it.version }.toSet(), "a string key read by its own path")
        assertEquals(
            listOf("osm z7 20,44@", "dem z13 100,100@", "osm z14 0,0@v1", "osm z14 1,0@v1", "osm z14 2,0@v1", "osm z14 0,0@v2"),
            fileOrder(d), "zoom, route, source, version, then cell row and column",
        )
        assertEquals(6L to 6L, l.readHead())
        assertFalse(l.buildFile.exists(), "the journal goes with the build's end")
        val b = assertNotNull(l.lastRebuild)
        assertEquals("done", b.phase)
        assertEquals(6L, b.written)
        assertEquals(9L, b.keysScanned)
        assertEquals(2L, b.keysNotKept, "contours and a glyph range")
        assertEquals(3L, b.fromAreas)
        assertTrue(b.heapBytes > 0)
        assertEquals("no ledger", b.why)
        assertEquals(b.buildMs, l.json()["buildMs"])
        val again = loaded(d, 6)
        assertNull(again.lastRebuild, "it follows now")
        assertEquals(5, again.cells)
    }

    @Test
    fun aShutGatePausesTheBuildAndItGoesOnFromItsPosition() {
        val d = dir()
        val gate = TestGate(isOpen = false)
        val l = ledger(d, gate = gate, batch = 2)
        val keys = osmKeys(7)
        val t = Thread { l.load({ 3 }, keys.size, scanOf(keys)) }.apply { start() }
        waitFor("the first pause") { l.lastRebuild?.phase == "paused" }
        assertEquals(CellLedger.STATE_BUILDING, l.state)
        assertEquals(0L, l.lastRebuild!!.written, "nothing done without a screen")
        l.append(CellProgress.completed(key(1, 1), "v1", 10))
        assertEquals(1L, l.droppedAppends.get(), "appends drop while it builds")
        assertEquals(0, l.view().records(key(0, 0)).size)
        // on screen: it runs; Home after its first batch: it pauses there, synced and journalled
        l.afterBatch = { n -> if (n == 1) gate.set(false) }
        gate.set(true)
        waitFor("the pause after a batch") { l.lastRebuild?.phase == "paused" && l.lastRebuild?.batches == 1 }
        val b = l.lastRebuild!!
        assertEquals(2L, b.written)
        assertEquals("$src/osm@v1 z14 cell 3,0", b.position, "rows first: cells 0,0 and 3,0")
        assertEquals(b.position, CellLedger.Journal.parse(l.buildFile.readText())!!.pos.toString())
        val ms = b.buildMs
        Thread.sleep(60)
        assertTrue(b.buildMs - ms < 30, "a pause is not counted in buildMs (${b.buildMs - ms} ms)")
        assertEquals(CellLedger.STATE_BUILDING, l.state)
        l.afterBatch = null
        gate.set(true)
        t.join(5_000)
        assertEquals(CellLedger.STATE_READY, l.state, "${l.json()}")
        assertEquals(7, l.cells)
        assertEquals(2, b.pauses)
        assertEquals(7L, b.written)
        assertEquals(3L to 3L, l.readHead())
    }

    @Test
    fun aKillMidwayResumesFromTheJournalledPosition() {
        val d = dir()
        val keys = osmKeys(7)
        val a = ledger(d, batch = 2)
        a.afterBatch = { n -> if (n == 2) throw IllegalStateException("killed") }
        a.load({ 4 }, keys.size, scanOf(keys))
        assertEquals(CellLedger.STATE_FAILED, a.state, "the test's kill")
        assertNull(a.readHead(), "no header until the build ends")
        val j = assertNotNull(CellLedger.Journal.parse(a.buildFile.readText()))
        assertEquals(4L, j.written)
        assertEquals(4, fileOrder(d).size, "two batches synced")
        // the next start: the header does not follow, the journal names where it got to
        val b = ledger(d, batch = 2)
        b.load({ 4 }, keys.size, scanOf(keys))
        assertEquals(CellLedger.STATE_READY, b.state, "${b.json()}")
        val r = b.lastRebuild!!
        assertEquals(j.pos.toString(), r.resumedFrom)
        assertEquals(4L, r.skippedAsWritten, "the cells up to the journal's position are not written again")
        assertEquals(7L, r.written)
        assertEquals(1, r.resumes)
        assertTrue(r.why.startsWith("a build cut short at"), r.why)
        assertEquals(7, b.cells)
        assertEquals(7, fileOrder(d).size, "each cell once")
        assertEquals(4L to 4L, b.readHead())
        assertFalse(b.buildFile.exists())
        assertNull(loaded(d, 4).lastRebuild, "it follows from here on")
    }

    @Test
    fun aClearStartsTheBuildOverAndATileAddedMeanwhileGetsARecord() {
        val d = dir()
        val keys = osmKeys(5).toMutableList()
        val l = ledger(d, batch = 1)
        val late = "$src/osm@v1/14/801/802.pbf"
        l.afterBatch = { n ->
            when (n) {
                1 -> { keys.clear(); keys += "$src/osm@v1/14/400/400.pbf"; l.cleared(8) }
                2 -> { l.indexChanged(late, present = true); l.before(8, 9) } // a snapshot's write in flight at the end
            }
        }
        l.load({ 8 }, keys.size, scanOf(keys))
        assertEquals(CellLedger.STATE_READY, l.state, "${l.json()}")
        val b = l.lastRebuild!!
        assertEquals(1, b.restarts)
        assertEquals(1, b.lateCells)
        assertEquals(2, l.cells, "the cell after the Clear and the tile added meanwhile")
        assertEquals(1_000_000L, l.records(CellKey(src, "osm", 14, 100, 100)).single().fetchedAtMs)
        assertEquals(8L to 9L, l.readHead(), "it follows the snapshot in flight")
        l.after(9)
        assertEquals(9L to 9L, l.readHead())
    }

    @Test
    fun theJournalTheDatesAndAStorePastTheOldBound() {
        val p = CellLedger.Pos(14, "osm", src, "v1", 3, 2)
        val j = CellLedger.Journal(12, 345, 678, 2, p)
        assertEquals(j, CellLedger.Journal.parse(j.text()))
        assertEquals(j.copy(pos = null), CellLedger.Journal.parse(j.copy(pos = null).text()))
        assertNull(CellLedger.Journal.parse("DYCB\t2\t0\t0\t0\t0\n\n"))
        assertTrue(CellLedger.Pos(14, "osm", src, "v1", 2, 9) < p, "a row before")
        assertTrue(CellLedger.Pos(13, "osm", src, "v1", 9, 9) < p, "a zoom before")
        assertTrue(CellLedger.Pos(14, "dem", src, "", 9, 9) < p, "dem before osm")
        assertEquals(1_500L, CellLedger.lastDownloadAt(1_000, 500, null))
        assertEquals(9_000L, CellLedger.lastDownloadAt(1_000, 500, 9_000))
        assertEquals(0L, CellLedger.lastDownloadAt(0, null, null))
        assertEquals(CellLedger.Pace(10, 20), CellLedger.Pace.read(dir().resolve("p").apply { CellLedger.Pace.write(this, CellLedger.Pace(10, 20)) }))
        // T443b's bound (200,000 keys) is gone: a store past it is built at once
        val d = dir()
        val keys = (0 until 250_000).map { i -> "$src/osm@v1/16/${i % 1000}/${i / 1000}.pbf" }
        val l = ledger(d, batch = CellLedger.BUILD_BATCH)
        l.load({ 1 }, keys.size, scanOf(keys, chunk = 4096))
        assertEquals(CellLedger.STATE_READY, l.state, "${l.json()}")
        assertEquals(125 * 32, l.cells, "1000 by 250 tiles in cells of 8 by 8")
    }

    // --- T564: the tiles' schemas ---

    /** Tile [i] (row by row) of the cell [key] (1, 2) at z14. */
    private fun tileKey(i: Int, v: String = "v1", source: String = src) = "$source/osm@$v/14/${8 + i % 8}/${16 + i / 8}.pbf"

    /**
     * The ledger of the last release (v0.1.59's writer: written here byte by byte from the format's description, not by this code):
     * a cell of the public host and three of a server (whole, failed twice, elevation).
     */
    private val lastRelease = "4459434c000000010000001ce01efabc0007736f7572636573036f736d0ecb02d10500809ec482ae330000000000002649ccdb12000d31302e302e322e325f38373330036f736d0ecb02d1050462312e30809ec482ae33000000000000210861c583000d31302e302e322e325f38373330036f736d0ecc02d1050462312e30000200000000002efd1560e9000d31302e302e322e325f383733300364656d0dcb02d1050c626573742d76322e33663961809ec482ae33000000"

    @Test
    fun aLedgerOfTheLastReleaseReadsPublicByItsSourceAndUnknownOtherwiseAndFetchesNothing() {
        val d = dir()
        File(d, "tiles.cells").writeBytes(lastRelease.chunked(2).map { it.toInt(16).toByte() }.toByteArray())
        File(d, "tiles.cells.head").writeText("DYCH 1 4 4\n")
        val a = loaded(d, 4)
        assertEquals("ok", a.lastLoad!!["status"])
        assertNull(a.lastRebuild, "it follows: nothing rebuilt")
        assertEquals(4, a.cells, "nothing dropped")
        assertEquals(MapSchema.PUBLIC, a.schemaOf("sources/osm/14/2648/5768.pbf"), "the public host's, whenever stored")
        assertEquals(MapSchema.UNKNOWN, a.schemaOf("10.0.2.2_8730/osm@b1.0/14/2648/5768.pbf"))
        assertNull(a.schemaOf("10.0.2.2_8730/dem@best-v2.3f9a/13/1324/2884.png"), "only map tiles have a schema")
        // a walk over them: the whole cells are present, so nothing is fetched to learn a mark
        val at = 1_764_700_000_000L
        val cells = listOf(CellKey("sources", "osm", 14, 331, 721) to "", CellKey("10.0.2.2_8730", "osm", 14, 331, 721) to "b1.0")
        for ((k, v) in cells) {
            val set = CellSet.Builder().add(CellMask(k, k.wholeMask)).build()
            val p = CellProgress(set, HeldTiles.of(set), a.view(), CellFreshness(if (v.isEmpty()) emptyMap() else mapOf("osm" to v), at + 1))
            assertEquals(CellState.PRESENT, p.statuses().single().state, "$k")
            assertEquals(0, p.toFetch().count())
        }
        assertEquals(mapOf("tiles" to mapOf("public" to 64), "byZoom" to mapOf("14" to mapOf("public" to 64))), a.schemaCounts(cells.take(1).asSequence()) { it.wholeMask })
        assertEquals(mapOf("tiles" to mapOf("unknown" to 64), "byZoom" to mapOf("14" to mapOf("unknown" to 64))), a.schemaCounts(cells.drop(1).asSequence()) { it.wholeMask })
        // and nothing was written into it
        a.flush(sync = true)
        assertEquals(lastRelease.length / 2L, File(d, "tiles.cells").length())
    }

    @Test
    fun aTilesMarkLivesInItsCellsRecordAcrossTheWalksRecordsARestartAndACompaction() {
        val d = dir()
        val a = loaded(d, 1, slack = 0)
        a.mark(tileKey(0), MapSchema.OUTDOORS)
        a.mark(tileKey(1), MapSchema.MIXED)
        a.mark(tileKey(63), MapSchema.PUBLIC)
        a.mark("$src/dem@v1/13/8/16.png", MapSchema.PUBLIC) // an elevation tile has none
        a.mark("sources/osm/14/8/16.pbf", MapSchema.OUTDOORS) // the public host's are public by their source
        assertEquals(1, a.cells)
        assertEquals(MapSchema.PUBLIC, a.schemaOf("sources/osm/14/8/16.pbf"))
        // the record a mark alone makes says the cell was never whole: no version is held, nothing is held back
        val only = a.records(key(1, 2)).single()
        assertEquals(0L, only.fetchedAtMs)
        assertEquals(0, only.failures)
        assertNull(CellVersions.held(key(1, 2), a.records(key(1, 2))))
        // the walk's records say nothing of schemas and keep them
        a.append(CellProgress.failed(a.view().record(key(1, 2), "v1"), key(1, 2), "v1"))
        a.append(CellProgress.completed(key(1, 2), "v1", 500))
        fun check(l: CellLedger, what: String) {
            assertEquals(listOf(MapSchema.OUTDOORS, MapSchema.MIXED, MapSchema.UNKNOWN, MapSchema.PUBLIC), listOf(0, 1, 2, 63).map { l.schemaOf(tileKey(it)) }, what)
            assertEquals(500L, l.records(key(1, 2)).single().fetchedAtMs, what)
        }
        check(a, "live")
        assertEquals(MapSchema.UNKNOWN, a.schemaOf(tileKey(0, "v2")), "a mark is of one version")
        a.flush(sync = true)
        val b = loaded(d, 1, slack = 0)
        check(b, "after a restart")
        repeat(50) { b.append(CellProgress.completed(key(9, 9), "v1", 600L + it)) }
        val deadline = System.currentTimeMillis() + 5_000
        while (b.compactions.get() == 0L && System.currentTimeMillis() < deadline) Thread.sleep(10)
        assertTrue(b.compactions.get() > 0, "${b.json()}")
        b.flush(sync = true)
        check(loaded(d, 1), "after a compaction")
    }

    /** T572a: the ledger behind the two stores ([BothStores.follow]). */
    @Test
    fun aBlockThatWentTakesItsRecord() {
        val d = dir()
        val l = loaded(d, 0)
        io.github.jasondorjeshort.dystopo.app.blocks.BlockStore(File(d, "blocks")).use { store ->
            val both = BothStores(store, LooseTiles(TileCache(File(d, "tiles"), 1 shl 20), { io.github.jasondorjeshort.dystopo.app.areas.CachedRows() }) { l })
            both.follow(l::indexChanged) { _, _ -> }
            // The four elevation blocks of one z14 cell.
            val cell = CellKey(src, "dem", 14, 660, 1443)
            val keys = io.github.jasondorjeshort.dystopo.areas.CellBlocks.blocksOf(cell)
            fun commit(k: io.github.jasondorjeshort.dystopo.areas.BlockKey, version: String) = store.commit(
                io.github.jasondorjeshort.dystopo.areas.BlockContent(
                    k, io.github.jasondorjeshort.dystopo.areas.BlockMeta.of("$src/dem", io.github.jasondorjeshort.dystopo.areas.BlockVersion(version)), 5,
                    (0 until 5).associateWith { io.github.jasondorjeshort.dystopo.areas.BlockTile(byteArrayOf(it.toByte())) }, rank = 14,
                ),
            )
            val old = keys.map { commit(it, "v1") }
            keys.forEach { commit(it, "v2") }
            for (v in listOf("v1", "v2")) l.append(CellProgress.completed(cell, v, 500))
            assertEquals(4, keys.size)
            assertEquals(2, l.records(cell).size)
            store.delete(old[1].id)
            assertEquals(listOf("v2"), l.records(cell).map { it.version }, "one of the four went, and the cell is not whole any more")
        }
    }

    @Test
    fun marksReachTheFileOnceACellNotOnceATile() {
        val d = dir()
        val a = loaded(d, 1)
        for (i in 0 until 64) a.mark(tileKey(i), MapSchema.OUTDOORS)
        assertEquals(0L, a.appends.get(), "they wait for the cell's record, a flush or the writer's next look")
        assertEquals(1, a.json()["marksWaiting"])
        assertTrue(a.flush(sync = true))
        assertEquals(1L, a.appends.get())
        assertEquals(0, a.json()["marksWaiting"])
        a.mark(tileKey(3), MapSchema.OUTDOORS)
        a.flush()
        assertEquals(1L, a.appends.get(), "a mark that changes nothing writes nothing")
        a.mark(tileKey(3), MapSchema.UNKNOWN) // fetched again from a server that does not say
        a.flush()
        val b = loaded(d, 1)
        assertEquals(MapSchema.UNKNOWN, b.schemaOf(tileKey(3)))
        assertEquals(MapSchema.OUTDOORS, b.schemaOf(tileKey(4)))
        // with no flush at all the writer writes them itself, SYNC_MS after the first
        b.mark(tileKey(3), MapSchema.PUBLIC)
        val deadline = System.currentTimeMillis() + 2 * CellLedger.SYNC_MS
        while (b.json()["marksWaiting"] != 0 && System.currentTimeMillis() < deadline) Thread.sleep(50)
        assertEquals(0, b.json()["marksWaiting"])
        assertEquals(1L, b.appends.get())
    }

    @Test
    fun aTileRemovedTakesOnlyItsOwnMarkAndTheLastOneTheRecord() {
        val d = dir()
        val a = loaded(d, 2)
        for (i in 0 until 3) a.mark(tileKey(i), MapSchema.OUTDOORS)
        a.append(CellProgress.completed(key(1, 2), "v1", 10))
        a.indexChanged(tileKey(0), present = false)
        val left = a.records(key(1, 2)).single()
        assertEquals(0L, left.fetchedAtMs, "the cell is no longer whole at v1")
        assertEquals(listOf(MapSchema.UNKNOWN, MapSchema.OUTDOORS, MapSchema.OUTDOORS), (0..2).map { a.schemaOf(tileKey(it)) })
        a.indexChanged(tileKey(1), present = false)
        a.indexChanged(tileKey(40), present = false) // it had none
        a.indexChanged(tileKey(2), present = false)
        assertEquals(0, a.cells)
        a.flush(sync = true)
        assertEquals(0, loaded(d, 2).cells, "nor in the file")
        // failures stay without the marks
        val b = open.getValue(d)
        b.mark(tileKey(5), MapSchema.MIXED)
        b.append(CellProgress.failed(null, key(1, 2), "v1"))
        b.indexChanged(tileKey(5), present = false)
        assertEquals(1, b.records(key(1, 2)).single().failures)
        assertNull(b.records(key(1, 2)).single().schemas)
    }

    @Test
    fun marksMadeBeforeTheLedgerIsReadyArePutInAndABuiltLedgerHasNone() {
        val d = dir()
        val a = loaded(d, 1)
        a.mark(tileKey(0), MapSchema.OUTDOORS)
        a.append(CellProgress.completed(key(1, 2), "v1", 10))
        a.flush(sync = true)
        // the index moved past the ledger (another build ran): built anew from the tiles, the marks lost, the cells whole
        val l = ledger(d)
        l.mark(tileKey(1), MapSchema.MIXED) // a tile fetched while it loads
        assertEquals(MapSchema.UNKNOWN, l.schemaOf(tileKey(1)))
        val keys = listOf(tileKey(0), tileKey(1))
        l.load({ 9 }, keys.size, scanOf(keys))
        assertNotNull(l.lastRebuild)
        assertEquals(MapSchema.UNKNOWN, l.schemaOf(tileKey(0)))
        assertEquals(MapSchema.MIXED, l.schemaOf(tileKey(1)))
        assertEquals(1_000_000L, l.records(key(1, 2)).single().fetchedAtMs, "still whole: a lost mark fetches nothing")
        assertEquals(0, l.json()["marksEarly"])
        l.cleared(10)
        assertEquals(MapSchema.UNKNOWN, l.schemaOf(tileKey(1)))
        assertEquals(0, l.json()["marksWaiting"])
    }


    companion object {
        /** A key of the index's packed shape: prefix, z/x/y, extension. */
        private val PACKED = Regex("""^([^/!]+/[^/]+)/(\d+)/(\d+)/(\d+)\.([a-z]+)$""")
    }
}
