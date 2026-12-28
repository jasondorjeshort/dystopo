package io.github.jasondorjeshort.dystopo.app.areas

import io.github.jasondorjeshort.dystopo.app.areas.OfflineMapList as L
import io.github.jasondorjeshort.dystopo.areas.AreaOfInterest
import io.github.jasondorjeshort.dystopo.areas.AreaPoint
import io.github.jasondorjeshort.dystopo.areas.AreaShape
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * T416 (the owner on v0.1.50-alpha, 2026-12-01: "Pressing update still does nothing however."): an Update tapped while the online
 * cache's index is built ("Counting the map tiles") waited for the index on the tap's thread, under [AreaDownload]'s lock, for the
 * whole count (60 s on a held emulator walk, the walk's length on a phone-sized cache) with nothing on the row; and once the wait
 * gave up, an area older in its elevation alone whose run had stopped was decided without its vector tiles counted, sent to a
 * whole-area run and refused by the public source's 3,000-tile cap though it held every tile. Now the row says while the tiles are
 * counted that the Update is queued and starts by itself (T573a: the tap is stored at once, and the loop waits for the count, [LoopGate]).
 */
class CountWaitTest {
    private val ring = listOf(AreaPoint(46.78, -121.75), AreaPoint(46.78, -121.72), AreaPoint(46.80, -121.72), AreaPoint(46.80, -121.75))
    private val full = AreaOfInterest(AreaShape.Polygon(listOf(ring)), 8, 15, "Rainier full")
    private val largeRing = listOf(AreaPoint(46.0, -123.0), AreaPoint(46.0, -120.5), AreaPoint(48.0, -120.5), AreaPoint(48.0, -123.0))
    private val less = AreaOfInterest(AreaShape.Polygon(listOf(largeRing)), 8, 13, "Rainier less")
    private val cap = capRefusalLine(5_900, lessHelps = false)!!

    /** The small Full area of the first report: finished by an older build, older in its elevation alone. */
    private val done = Areas.Record(
        id = "a0001", name = "Rainier full", area = full, createdAt = 1L, state = "done", source = "direct://sources",
        bytes = 875_000_000, estimateBytes = 1_600_000_000,
    )

    /** The large Less area of the second report: an earlier run of the whole area stopped by the cap, its vector tiles held. */
    private val stopped = Areas.Record(
        id = "a0002", name = "Rainier less", area = less, createdAt = 2L, state = "partial", source = "direct://sources",
        bytes = 1_600_000, estimateBytes = 999_000_000, error = cap, autoResume = AutoResume(stopped = AutoResume.STOP_CAP),
    )

    private fun row(i: L.Inputs, id: String) = L.rows(i).first { it.recordId == id }

    @Test
    fun theFullRowReadsUpdateQueuedWithWhyWhileCounting() {
        val older = mapOf("a0001" to false)
        val before = row(L.Inputs(records = listOf(done), older = older, indexing = true, elevationBehind = setOf("a0001")), "a0001")
        assertEquals(L.UPDATE_AVAILABLE, before.state)
        assertTrue(L.UPDATE in before.actions)
        assertTrue(before.detail.any { it.endsWith(L.INDEXING_LINE) })
        val after = row(L.Inputs(records = listOf(done), older = older, indexing = true, elevationBehind = setOf("a0001"), areaQueued = setOf("a0001")), "a0001")
        assertEquals(L.UPDATE_QUEUED, after.state)
        assertTrue(L.QUEUED_FOR_COUNT in after.detail)
        assertEquals(listOf(L.SHOW_ON_MAP, L.EDIT_SHAPE, L.REMOVE), after.actions)
        // queued behind another download, the index whole: no count line
        val behindJob = row(L.Inputs(records = listOf(done), older = older, elevationBehind = setOf("a0001"), areaQueued = setOf("a0001")), "a0001")
        assertEquals(L.UPDATE_QUEUED, behindJob.state)
        assertTrue(L.QUEUED_FOR_COUNT !in behindJob.detail)
    }

    @Test
    fun theLessRowDoesNotShowItsStaleCapStopWhileCounting() {
        assertTrue(behindWhileCounting(stopped, listOf("dem"), indexing = true))
        assertFalse(behindWhileCounting(stopped, listOf("dem"), indexing = false), "counted: the rule of T413 decides")
        assertFalse(behindWhileCounting(stopped, listOf("dem", "osm"), indexing = true), "older vector tiles: the cap applies")
        val refused = stopped.copy(error = "Updating this area's elevation adds about 600 MB; ...", autoResume = AutoResume(stopped = AutoResume.STOP_REFUSED))
        assertFalse(behindWhileCounting(refused, listOf("dem"), indexing = true), "a refusal of the Update itself stays shown")
        val older = mapOf("a0002" to false)
        // v0.1.50 while counting: Download stopped, the cap's sentence, Retry
        val was = row(L.Inputs(records = listOf(stopped), older = older, indexing = true), "a0002")
        assertEquals(L.STOPPED, was.state)
        assertTrue(cap in was.detail)
        // now: Update available, no stale sentence, Update; tapped: queued for the count
        val now = row(L.Inputs(records = listOf(stopped), older = older, indexing = true, elevationBehind = setOf("a0002")), "a0002")
        assertEquals(L.UPDATE_AVAILABLE, now.state)
        assertTrue(cap !in now.detail)
        assertTrue(L.UPDATE in now.actions)
        val tapped = row(L.Inputs(records = listOf(stopped), older = older, indexing = true, elevationBehind = setOf("a0002"), areaQueued = setOf("a0002")), "a0002")
        assertEquals(L.UPDATE_QUEUED, tapped.state)
        assertTrue(L.QUEUED_FOR_COUNT in tapped.detail)
        val screen = File("src/main/kotlin/io/github/jasondorjeshort/dystopo/app/areas/AreasScreen.kt").readText()
        assertTrue("behindWhileCounting(r, older[r.id], indexing)" in screen)
    }
}
