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

    private fun record(state: String, cursor: DownloadCursor? = null, auto: AutoResume? = null, error: String? = null, parts: Areas.Record.Parts? = null) =
        Areas.Record(id = area.id, name = "Rainier parts", area = area, createdAt = 1L, state = state, source = "sources", cursor = cursor, autoResume = auto, error = error, parts = parts)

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
        val whole = record("partial", cursor.copy(vectorBytes = 49_100_000), AutoResume(stopped = AutoResume.STOP_CAP), capContinueLine(L.CONTINUE))
        val part = whole.copy(parts = Areas.Record.Parts(3, 1, started = true), error = capContinueLine(L.continuePart(2)))
        for (r in listOf(whole, part)) {
            val d = decide(listOf(r), null, 0L, 2048, userPresent = true, direct = true)
            assertEquals("cap", d.unfinished.single()["why"], "${r.parts}")
            assertNull(d.start)
            assertNull(resumeLine(r, 0L), "no \"Continues by itself\"")
        }
    }

    @Test
    fun theRowOffersToContinue() {
        val auto = AutoResume(stopped = AutoResume.STOP_CAP)
        // an area not cut into parts (dense, under the 3,000 tiles by the estimate)
        val whole = row(record("partial", cursor, auto, capContinueLine(L.CONTINUE)))
        assertEquals(L.PART_SAVED, whole.state)
        assertEquals(OfflineMapList.Tone.PLAIN, whole.tone, "not a failure: it waits for a tap")
        assertEquals(listOf(L.SHOW_ON_MAP, L.ALLOW_CLEARING, L.CONTINUE, L.DISMISS, L.RENAME, L.REMOVE), whole.actions)
        assertTrue(capContinueLine(L.CONTINUE) in whole.detail)
        // a part: its word, its button, no Retry nor Dismiss (the parts keep their state)
        val part = row(record("partial", cursor, auto, capContinueLine(L.continuePart(2)), Areas.Record.Parts(3, 1, started = true)))
        assertEquals("Part 2 of 3 stopped at 50 MB", part.state)
        assertTrue(L.PARTS_WORDS.any { part.state.startsWith(it) })
        assertEquals(listOf(L.SHOW_ON_MAP, L.ALLOW_CLEARING, "Continue part 2", L.RENAME, L.REMOVE), part.actions)
        assertTrue("Stopped at 50 MB, the most the public map source allows a download; the tiles fetched so far are kept. Continue part 2 fetches the rest as a new download." in part.detail)
        assertTrue(L.partsLine(3) in part.detail)
        // a record a build before T464 stopped (T369's line): the same offer, the line naming the button
        val before = row(record("partial", cursor, auto, CAP_STOPPED, Areas.Record.Parts(3, 0, started = true)))
        assertEquals("Part 1 of 3 stopped at 50 MB", before.state)
        assertTrue("Continue part 1" in before.actions && L.RETRY !in before.actions)
        assertFalse(CAP_STOPPED in before.detail)
        // the plan's refusal over 3,000 tiles is no stop at 50 MB: it stays a stop with Retry
        val refused = row(record("partial", null, auto, capRefusalLine(4_000, true)))
        assertEquals(L.STOPPED, refused.state)
        assertTrue(L.RETRY in refused.actions && L.CONTINUE !in refused.actions)
        // while the continued run goes, and while it waits behind another download
        val running = row(record("downloading", cursor, null, null, Areas.Record.Parts(3, 1, started = true)), OfflineMapList.Inputs(areaJob = OfflineMapList.AreaJob(area.id, true, 61.0, isNew = false)))
        assertEquals("Downloading part 2 of 3, 61%", running.state)
        val queued = row(record("partial", cursor, auto, capContinueLine(L.CONTINUE)), OfflineMapList.Inputs(areaQueued = setOf(area.id)))
        assertEquals(L.WAITING, queued.state)
        // the tap: the row's button starts the download as Download part k does (startOrQueue)
        val screen = File("src/main/kotlin/io/github/jasondorjeshort/dystopo/app/areas/AreasScreen.kt").readText()
        assertTrue("action.startsWith(OfflineMapList.CONTINUE)) AreaDownload.startOrQueue(record())" in screen)
    }

    @Test
    fun theStringsNoLongerPromiseOneTapAPartAndNameThe50Mb() {
        assertEquals(
            "This area needs about 6,100 map tiles, and the public map source allows 3,000 map tiles and 50 MB a download, so it downloads in 3 parts, " +
                "each started by a tap on its row in Offline maps; a part dense with detail, such as a city, may need more than one tap.",
            partsCardLine(6_042, 3),
        )
        assertEquals(
            "In 3 parts, each started by a tap: the public map source allows 3,000 map tiles and 50 MB a download, so a part dense with detail may need more than one tap.",
            L.partsLine(3),
        )
        assertEquals(
            "Stopped at 50 MB, the most the public map source allows a download; the tiles fetched so far are kept. Continue fetches the rest as a new download.",
            capContinueLine(L.CONTINUE),
        )
        for (s in listOf(partsCardLine(6_042, 3), L.partsLine(3), capContinueLine(L.CONTINUE), L.partCapped(2, 3), L.continuePart(2))) {
            assertFalse("exactly" in s || "OpenFreeMap" in s || "OpenStreetMap" in s, s)
        }
        assertTrue(CAP_STOPPED.startsWith(CAP_STOP_PREFIX) && capStoppedLine(false).startsWith(CAP_STOP_PREFIX))
    }
}
