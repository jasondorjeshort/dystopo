package io.github.jasondorjeshort.dystopo.app.areas

import io.github.jasondorjeshort.dystopo.app.areas.AreaCounts.From
import io.github.jasondorjeshort.dystopo.app.areas.CountMemo.Due
import io.github.jasondorjeshort.dystopo.app.online.TileCache
import io.github.jasondorjeshort.dystopo.areas.AreaOfInterest
import io.github.jasondorjeshort.dystopo.areas.AreaShape
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** T618: how long a count of an area is remembered, and what the list says until there is one. Mount Rainier, public. */
class AreaCountsTest {
    private fun area(top: Int = 14, east: Double = -121.66) = AreaOfInterest(AreaShape.Box(-121.86, 46.78, east, 46.93), 8, top, "Rainier")

    private val r = Areas.Record("a0001", "Rainier", area(), 500, state = "partial", source = "s", madeInBlocks = true)
    private val from = From(copies = listOf(listOf("s/osm@v1")), held = listOf(listOf("s/osm@v1")), manifest = 5L to 100L)

    @Test
    fun whatMakesACountOld() {
        val memo = CountMemo<String>()
        val was = AreaCounts.of(r, from)
        assertEquals(null to Due.NOW, memo.known(r.id, was) to memo.due(r.id, was))
        memo.put(r.id, was, "60%")
        fun after(x: Areas.Record = r, f: From = from) = AreaCounts.of(x, f).let { memo.known(x.id, it) to memo.due(x.id, it) }
        assertEquals("60%" to Due.NO, after())
        assertEquals("60%" to Due.NO, after(r.copy(name = "Tahoma", bytes = 7, error = "x")), "what no count is made from")
        // Another area than was counted: nobody shows it.
        for ((why, now) in mapOf(
            "a smaller shape" to after(r.copy(area = area(east = -121.70))), "less detail" to after(r.copy(area = area(top = 12))),
            "a download begins" to after(r.copy(state = "downloading")), "a download ends" to after(r.copy(state = "done")),
            "Update from another source" to after(r.copy(source = "t")), "fetched at another version" to after(r.copy(versions = mapOf("s" to mapOf("osm" to "v2")))),
            "a raise of detail" to after(r.copy(raise = Areas.Record.Raise(8, 12, 12, deferred = true))), "its map is gone" to after(r.copy(byBlocks = true)), "moved into blocks" to after(r.copy(blocksOnly = true)),
            "the source has a newer version" to after(f = from.copy(copies = listOf(listOf("s/osm@v2")))), "another kind of source" to after(f = from.copy(public = true)),
            "another manifest" to after(f = from.copy(manifest = 6L to 100L)), "a map over it is switched off, imported or removed" to after(f = from.copy(maps = 1)),
        )) assertEquals(null to Due.NOW, now, why)
        // It may still be so: shown until the next round, which rests: a removal changes one of these for every area there is.
        for ((why, now) in mapOf(
            "kept or not" to after(r.copy(pinned = !r.pinned)), "versions that areas hold" to after(f = from.copy(held = listOf(listOf("s/osm@v1", "s/osm@v0")))), "a round of the loop" to after(f = from.copy(round = 2)),
        )) assertEquals("60%" to Due.CHANGED, now, why)
        // The tiles changed: a download, a refresh, an import, a clear, or blocks that went with another area.
        for (f in listOf(from.copy(blocks = 1), from.copy(loose = 1), from.copy(standing = 1))) assertEquals("60%" to Due.CHANGED, after(f = f), "$f")
        // Removed.
        memo.keep(setOf("a0002"))
        assertEquals(null to Due.NOW, after())
    }

    @Test
    fun looseTilesThatComeAndGoAreSeen() {
        val dir = Files.createTempDirectory("counts").toFile()
        try {
            val cache = TileCache(dir, 1L shl 20)
            val rows = Areas.rowsOf(cache)
            fun changed(what: () -> Unit): Boolean = rows.changes.let { was -> what(); Areas.rowsOf(cache).changes != was }
            val key = "s/osm@v1/14/2600/5700.pbf"
            assertFalse(changed { })
            assertTrue(changed { cache.put(key, byteArrayOf(1)) }, "fetched")
            assertTrue(changed { cache.clear() }, "cleared")
        } finally {
            dir.deleteRecursively()
        }
    }

    /** A long round is followed by a long rest: under a tenth of the time, however many areas there are. */
    @Test
    fun aRoundOfCountsRests() {
        var now = 0L
        val pace = CountPace { now }
        var spent = 0L
        while (now < 600_000) {
            if (pace.may()) { now += 3000; spent += 3000; pace.took(3000) } else now += 100
        }
        assertTrue(spent < now / 10 && spent > now / 30, "$spent of $now")
    }

    private fun row(i: OfflineMapList.Inputs) = OfflineMapList.rows(i).first { it.recordId == r.id }

    @Test
    fun anAreaThatIsBeingCountedSaysSo() {
        val counting = OfflineMapList.Inputs(records = listOf(r.copy(error = RESUME_INTERRUPTED)), counting = setOf(r.id))
        for (state in listOf("partial", "done", "failed", "cancelled")) {
            val row = row(counting.copy(records = listOf(r.copy(state = state)), older = mapOf(r.id to false)))
            assertEquals(OfflineMapList.COUNTING to OfflineMapList.INDEXING_LINE, row.state to row.stateLine, state)
            assertTrue(row.detail.any { it.endsWith(OfflineMapList.INDEXING_LINE) } && row.detail.none { "%" in it }, "${row.detail}")
            assertTrue(row.actions.none { it in listOf(OfflineMapList.UPDATE, OfflineMapList.DOWNLOAD_AGAIN, OfflineMapList.RETRY, OfflineMapList.CONTINUE, OfflineMapList.DISMISS) }, "${row.actions}")
            assertTrue(OfflineMapList.REMOVE in row.actions && OfflineMapList.SHOW_ON_MAP in row.actions)
        }
        assertEquals("Paused at 60%", row(counting.copy(counting = emptySet(), coverage = mapOf(r.id to 0.6))).stateLine)
        // What the record alone says stands, and a download names no percent.
        assertEquals(OfflineMapList.WAITING, row(counting.copy(records = listOf(r.copy(state = "pending")))).stateLine)
        val runs = counting.copy(records = listOf(r.copy(state = "downloading")), areaJob = OfflineMapList.AreaJob(r.id, true, 12.0, isNew = true))
        assertEquals(OfflineMapList.DOWNLOADING, row(runs).stateLine)
        assertEquals("Downloading: 60%", row(runs.copy(counting = emptySet(), coverage = mapOf(r.id to 0.6))).stateLine)
    }

    /** A first or a continued download while the area's last count is old: the row goes with the download, and a new count takes nothing back. */
    @Test
    fun aDownloadsPercentMovesBetweenTheCounts() {
        fun line(saved: Double?, counted: Double?, isNew: Boolean = false) = row(OfflineMapList.Inputs(
            records = listOf(r.copy(state = "downloading")), coverage = mapOf(r.id to counted), areaJob = OfflineMapList.AreaJob(r.id, true, 12.0, isNew = isNew, saved = saved),
        ))
        for (isNew in listOf(true, false)) {
            val seen = listOf(0.600 to 0.60, 0.625 to 0.60, 0.65 to 0.60, 0.65 to 0.66, 0.67 to 0.66, 0.70 to 0.66).map { (saved, counted) -> line(saved, counted, isNew).stateLine }
            assertEquals(listOf(60, 62, 65, 66, 67, 70).map { "Downloading: $it%" }, seen, "$isNew")
        }
        assertTrue(line(0.70, 0.60).detail.any { "70% on this phone" in it }, "the opened row says the same")
        assertEquals("Downloading: 60%", line(null, 0.6).stateLine, "the download has not counted yet")
        assertEquals("Downloading: 40%", line(0.4, null).stateLine, "the area could not be counted")
        val first = OfflineMapList.Inputs(records = listOf(r.copy(state = "downloading")), counting = setOf(r.id), areaJob = OfflineMapList.AreaJob(r.id, true, 12.0, saved = 0.4))
        assertEquals("Downloading: 40%", row(first).stateLine, "not counted yet")
        // Its record is written as done a moment before the download is over: neither an update nor being counted.
        val end = OfflineMapList.Inputs(records = listOf(r.copy(state = "done")), counting = setOf(r.id), areaJob = OfflineMapList.AreaJob(r.id, true, 100.0, isNew = false, saved = 1.0))
        assertEquals("Downloading: 99%", row(end).stateLine)
        // Over: the count alone.
        assertEquals("Paused at 60%", row(OfflineMapList.Inputs(records = listOf(r), coverage = mapOf(r.id to 0.6), areaJob = OfflineMapList.AreaJob(r.id, false, 12.0, saved = 0.7))).stateLine)
    }

    /** What a pass counted as it finished stands until the area is counted, and never in the place of a count. */
    @Test
    fun aFinishedPassIsShownUntilTheCount() {
        val memo = CountMemo<String>()
        val done = r.copy(state = "done")
        memo.put(r.id, AreaCounts.of(r, from), "60%")
        val now = AreaCounts.of(done, from)
        assertEquals(null, memo.known(r.id, now), "what was counted of the unfinished area is not said of the finished one")
        memo.until(r.id, now, "all")
        assertEquals("all" to Due.CHANGED, memo.known(r.id, now) to memo.due(r.id, now))
        memo.put(r.id, now, "counted")
        memo.until(r.id, now, "all")
        assertEquals("counted" to Due.NO, memo.known(r.id, now) to memo.due(r.id, now))
        assertEquals(null, memo.known(r.id, AreaCounts.of(done, from.copy(copies = listOf(listOf("other"))))), "the source has another version by now")
    }

    /** One that throws is not tried again until something changes, and the row neither says that it is being counted nor any figure. */
    @Test
    fun aCountThatFailsIsRemembered() {
        val memo = CountMemo<String>()
        val was = AreaCounts.of(r, from)
        var tries = 0
        fun count(of: CountMemo.Of, make: () -> String) { if (memo.due(r.id, of) != Due.NO) memo.count(r.id, of, failed = { "not known: ${it.message}" }) { tries++; make() } }
        repeat(5) { count(was) { throw IllegalStateException("a bad file") } }
        assertEquals(listOf<Any?>(1, "not known: a bad file", Due.NO), listOf(tries, memo.known(r.id, was), memo.due(r.id, was)))
        val changed = AreaCounts.of(r, from.copy(blocks = 1))
        assertEquals(Due.CHANGED, memo.due(r.id, changed), "in the paced round")
        count(changed) { "60%" }
        assertEquals("60%", memo.known(r.id, changed))

        fun failed(x: Areas.Record) = row(OfflineMapList.Inputs(records = listOf(x), coverage = mapOf(x.id to null), uncounted = setOf(x.id)))
        val whole = failed(r.copy(state = "done"))
        assertEquals(OfflineMapList.DETAILS_UNREAD, whole.stateLine)
        assertTrue(OfflineMapList.DOWNLOAD_AGAIN in whole.actions && OfflineMapList.REMOVE in whole.actions, "${whole.actions}")
        val part = failed(r.copy(error = RESUME_INTERRUPTED))
        assertEquals(OfflineMapList.NOT_FINISHED, part.stateLine)
        assertTrue(OfflineMapList.RETRY in part.actions && OfflineMapList.REMOVE in part.actions, "${part.actions}")
        for (x in listOf(whole, part)) assertTrue(x.detail.none { "%" in it || OfflineMapList.INDEXING_LINE in it }, "${x.detail}")
    }

    @Test
    fun theSheetOpensOnTheLastList() {
        val other = r.copy(id = "a0002", name = "Other")
        val last = OfflineMapList.Inputs(records = listOf(r, other), coverage = mapOf(r.id to 0.6, other.id to 0.3), areaQueued = setOf(other.id))
        assertEquals(last.coverage to emptySet(), OfflineMapList.reopened(last, listOf(r.copy(bytes = 9), other)).let { it.coverage to it.counting })
        val smaller = OfflineMapList.reopened(last, listOf(r, other.copy(area = area(east = -121.70)), r.copy(id = "a0003")))
        assertEquals(setOf("a0002", "a0003"), smaller.counting, "changed or new since then")
        assertEquals(mapOf<String, Double?>(r.id to 0.6), smaller.coverage)
        assertTrue(smaller.areaQueued.isEmpty())
        assertNull(OfflineMapList.rows(OfflineMapList.reopened(last, listOf(r))).firstOrNull { it.recordId == other.id }, "removed since then")
    }
}
