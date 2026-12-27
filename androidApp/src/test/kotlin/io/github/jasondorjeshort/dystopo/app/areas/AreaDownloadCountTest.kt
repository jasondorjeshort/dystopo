package io.github.jasondorjeshort.dystopo.app.areas

import io.github.jasondorjeshort.dystopo.areas.AreaLimit
import io.github.jasondorjeshort.dystopo.areas.AreaOfInterest
import io.github.jasondorjeshort.dystopo.areas.AreaPoint
import io.github.jasondorjeshort.dystopo.areas.AreaShape
import io.github.jasondorjeshort.dystopo.areas.TileRow
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * T464 (ADR 0074's amendment of 2026-12-05): a download's count against the public map source's 50 MB is the tap's, not the run's. An area stopped
 * there waits for its tap, which goes on as a new download; the strings no longer promise one tap a part. T573a: the count is kept with the taps
 * ([Asks], AsksTest), ahead of use; the cursor that carried it is still read from the record of an earlier version, and written back as it was.
 */
class AreaDownloadCountTest {
    private val ring = listOf(AreaPoint(46.3, -122.3), AreaPoint(46.3, -120.8), AreaPoint(47.3, -120.8), AreaPoint(47.3, -122.3))
    private val area = AreaOfInterest(AreaShape.Polygon(listOf(ring)), 8, 14, "Rainier parts", 8)
    private val L = OfflineMapList

    private fun record(state: String, cursor: DownloadCursor? = null, auto: AutoResume? = null, error: String? = null) =
        Areas.Record(id = area.id, name = "Rainier parts", area = area, createdAt = 1L, state = state, source = "sources", cursor = cursor, autoResume = auto, error = error)

    private fun row(r: Areas.Record, i: OfflineMapList.Inputs = OfflineMapList.Inputs()) = L.rows(i.copy(records = listOf(r))).single()

    private val cursor = DownloadCursor(TileRow(14, "osm", 5000, 10, 40), 12, savedAt = 5L, vectorBytes = 31_400_000, largestTile = 210_000)

    @Test
    fun theCountIsKeptWithTheCursorAndReadBackAfterARestartFromTheRecordsFile() {
        val r = record("partial", cursor)
        @Suppress("UNCHECKED_CAST") val written = r.json()["cursor"] as Map<String, Any?>
        assertEquals(31_400_000L, written["vectorBytes"])
        assertEquals(210_000L, written["largestTile"])
        // the records file read back (a process stopped and started again): the cursor carries the count
        val read = Areas.Record.parse(r.json())
        assertEquals(cursor, read.cursor)
        // a cursor with no count is written as before T464 (a v0.1.54 reader sees nothing new), and reads back as none
        @Suppress("UNCHECKED_CAST") val plain = record("partial", cursor.copy(vectorBytes = 0, largestTile = 0)).json()["cursor"] as Map<String, Any?>
        assertFalse("vectorBytes" in plain || "largestTile" in plain)
        assertEquals(0L to 0L, DownloadCursor.parse(plain)!!.let { it.vectorBytes to it.largestTile })
        // A kill left the record downloading: the repair at start keeps its cursor.
        val repaired = assertNotNull(repairedAtStart(record("downloading", cursor, AutoResume(runFrom = "")), live = null))
        assertEquals("partial" to cursor, repaired.state to Areas.Record.parse(repaired.json()).cursor)
    }

    @Test
    fun theCountWrittenAheadIsNeverBelowTheBytesFetched() {
        // 200 kB tiles (T369's stub) and a few larger ones, six fetching threads; a kill may come after any tile
        val sizes = List(300) { if (it % 37 == 5) 260_000L else 200_000L }
        var count = 0L
        var largest = 0L
        var saved = 0L
        var writes = 0
        var stoppedAt = -1
        for ((k, n) in sizes.withIndex()) {
            count += n
            largest = maxOf(largest, n)
            if (AreaLimit.directBytesReached(count, largest, 6) && stoppedAt < 0) stoppedAt = k
            if (countSaveDue(count, largest, 6, saved)) { saved = countAhead(count, largest, 6); writes++ }
            assertTrue(saved >= count + 6 * largest, "after tile $k the record holds $saved for $count fetched")
            if (stoppedAt >= 0) break
        }
        assertTrue(stoppedAt in 200..260, "$stoppedAt")
        assertTrue(writes <= 60, "$writes writes")
        // the run stopped at the cap, killed before its end was written: the restart carries a count already at the cap
        assertTrue(AreaLimit.directBytesReached(saved, largest, 6), "a go-on after the kill fetches nothing")
        // written ahead by at most a step and the room: a kill counts a little more than was fetched, never less
        assertTrue(saved - count <= COUNT_SAVE_STEP + 6 * largest)
        assertFalse(countSaveDue(0, 0, 6, countAhead(0, 0, 6)))
        assertEquals(1_000_000L + 6 * 200_000L + 3, countAhead(3, 200_000, 6))
    }

    @Test
    fun aDownloadStoppedAtTheCapDoesNotResumeByItself() {
        val r = record("partial", cursor.copy(vectorBytes = 49_100_000), AutoResume(stopped = AutoResume.STOP_CAP), capContinueLine(L.CONTINUE))
        val d = decide(listOf(r), null, 0L, 2048, userPresent = true, direct = true)
        assertEquals("cap", d.unfinished.single()["why"])
        assertNull(d.start)
        assertNull(resumeLine(r, 0L), "no \"Continues by itself\"")
    }

    @Test
    fun theRowOffersToContinue() {
        val auto = AutoResume(stopped = AutoResume.STOP_CAP)
        val whole = row(record("partial", cursor, auto, capContinueLine(L.CONTINUE)))
        assertEquals(L.PART_SAVED, whole.state)
        assertEquals(OfflineMapList.Tone.PLAIN, whole.tone, "not a failure: it waits for a tap")
        assertEquals(listOf(L.SHOW_ON_MAP, L.ALLOW_CLEARING, L.CONTINUE, L.DISMISS, L.RENAME, L.EDIT_SHAPE, L.REMOVE), whole.actions)
        assertTrue(capContinueLine(L.CONTINUE) in whole.detail)
        // a record that an older build stopped, whole or in parts: the same offer, the line naming the button
        for (line in listOf(CAP_STOPPED, capContinueLine("Continue part 2"))) assertEquals(whole, row(record("partial", cursor, auto, line)), line)
        // the plan's refusal over 3,000 tiles is no stop at 50 MB: it stays a stop with Retry
        val refused = row(record("partial", null, auto, capRefusalLine(4_000, true)))
        assertEquals(L.STOPPED, refused.state)
        assertTrue(L.RETRY in refused.actions && L.CONTINUE !in refused.actions)
        // while the continued run goes, and while it waits behind another download
        val running = row(record("downloading", cursor), OfflineMapList.Inputs(areaJob = OfflineMapList.AreaJob(area.id, true, 61.0, isNew = false)))
        assertEquals("Downloading 61%", running.state)
        val queued = row(record("partial", cursor, auto, capContinueLine(L.CONTINUE)), OfflineMapList.Inputs(areaQueued = setOf(area.id)))
        assertEquals(L.WAITING, queued.state)
        // the tap: the row's button starts the download (startOrQueue)
        val screen = File("src/main/kotlin/io/github/jasondorjeshort/dystopo/app/areas/AreasScreen.kt").readText()
        assertTrue("action.startsWith(OfflineMapList.CONTINUE)) AreaDownload.startOrQueue(record())" in screen)
    }

    @Test
    fun theStringsNameThe50Mb() {
        assertEquals(
            "Stopped at 50 MB, the most the public map source allows a download; the tiles fetched so far are kept. Continue fetches the rest as a new download.",
            capContinueLine(L.CONTINUE),
        )
        for (s in listOf(tapsCardLine(6_042, 60_000_000)!!, capContinueLine(L.CONTINUE), capTilesLine(L.CONTINUE))) {
            assertFalse("exactly" in s || "OpenFreeMap" in s || "OpenStreetMap" in s, s)
        }
        assertTrue(CAP_STOPPED.startsWith(CAP_STOP_PREFIX) && capStoppedLine(false).startsWith(CAP_STOP_PREFIX))
    }
}
