package io.github.jasondorjeshort.dystopo.app.areas

import io.github.jasondorjeshort.dystopo.app.routing.AreaRouting
import io.github.jasondorjeshort.dystopo.app.routing.AreaRouting.BuildMark
import io.github.jasondorjeshort.dystopo.app.routing.AreaRouting.GraphFiles
import io.github.jasondorjeshort.dystopo.app.routing.buildingRoutesLine
import io.github.jasondorjeshort.dystopo.app.routing.stillBuildingLine
import io.github.jasondorjeshort.dystopo.areas.AreaOfInterest
import io.github.jasondorjeshort.dystopo.areas.AreaPoint
import io.github.jasondorjeshort.dystopo.areas.AreaShape
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * T473 (ADR 0071; the owner, 2026-12-10): which held areas owe their route network ([AreaRouting.graphNeeded]: absent, stale,
 * fresh, cancelled, refused at this stamp, the mark cleared by a new stamp), the mark's text, the opening's trigger, the log's
 * 5 % steps and the lines the user reads (the notification's, the row's, the card's).
 */
class GraphNeededTest {
    private val disc = AreaOfInterest(AreaShape.Corridor(listOf(AreaPoint(46.7859, -121.7356)), 5000.0), 8, 14, "Paradise")

    private fun record(id: String, tiles: Int = 100, version: String = "20261201") = Areas.Record(
        id = id, name = id, area = disc, createdAt = 1L, state = "done", source = "sources", tiles = tiles, bytes = tiles * 1000L,
        downloadMs = 5_000L, versions = mapOf("server" to mapOf("osm" to version)),
    )

    private fun stamp(r: Areas.Record) = AreaRouting.stampOf(r)

    @Test
    fun anAreaWithNoGraphFileOwesItsGraph() {
        val a = record("a0001")
        assertEquals(listOf(AreaRouting.Owed("a0001", "missing")), AreaRouting.graphNeeded(listOf(a), emptyMap()))
        assertEquals(listOf(AreaRouting.Owed("a0001", "missing")), AreaRouting.graphNeeded(listOf(a), mapOf("a0001" to GraphFiles(false, null))))
        // A file gone with its mark still saying built: owed all the same.
        assertEquals(listOf(AreaRouting.Owed("a0001", "missing")), AreaRouting.graphNeeded(listOf(a), mapOf("a0001" to GraphFiles(false, BuildMark(stamp(a), BuildMark.BUILT)))))
    }

    /** T573b: the pieces of an area that is not finished are built as routes use them; the notified stage has it once, when it is. */
    @Test
    fun anAreaThatIsNotFinishedOwesNothing() {
        val part = record("a0001").copy(state = "partial")
        assertEquals(emptyList(), AreaRouting.graphNeeded(listOf(part), emptyMap()))
        assertEquals(listOf(AreaRouting.Owed("a0001", "missing")), AreaRouting.graphNeeded(listOf(part.copy(state = "done")), emptyMap()))
    }

    @Test
    fun aGraphBuiltAtAnotherStampIsStale() {
        val a = record("a0001")
        val older = record("a0001", tiles = 90, version = "20261101")
        assertTrue(stamp(a) != stamp(older))
        assertEquals(listOf(AreaRouting.Owed("a0001", "stale")), AreaRouting.graphNeeded(listOf(a), mapOf("a0001" to GraphFiles(true, BuildMark(stamp(older), BuildMark.BUILT)))))
        // A file from before T473 (no mark): checked once by a load, which marks it built.
        assertEquals(listOf(AreaRouting.Owed("a0001", "stale")), AreaRouting.graphNeeded(listOf(a), mapOf("a0001" to GraphFiles(true, null))))
    }

    @Test
    fun aGraphBuiltAtThisStampIsFresh() {
        val a = record("a0001")
        assertEquals(emptyList(), AreaRouting.graphNeeded(listOf(a), mapOf("a0001" to GraphFiles(true, BuildMark(stamp(a), BuildMark.BUILT, AreaRouting.GRAPH_FORMAT)))))
    }

    @Test
    fun aGraphBuiltInAnotherFormatIsOwed() {
        // T559: v0.1.59's graph version 6 to 8 left every held area's mark built at its stamp: the opening asked nothing and a
        // route rebuilt the graph in the app's process with no notification. A mark of another format, or of none, is owed.
        val a = record("a0001")
        assertEquals(listOf(AreaRouting.Owed("a0001", "format")), AreaRouting.graphNeeded(listOf(a), mapOf("a0001" to GraphFiles(true, BuildMark(stamp(a), BuildMark.BUILT)))), "a mark from before T559")
        assertEquals(listOf(AreaRouting.Owed("a0001", "format")), AreaRouting.graphNeeded(listOf(a), mapOf("a0001" to GraphFiles(true, BuildMark(stamp(a), BuildMark.BUILT, "dysg6-z11")))), "an older version")
        assertEquals(emptyList(), AreaRouting.graphNeeded(listOf(a), mapOf("a0001" to GraphFiles(true, BuildMark(stamp(a), BuildMark.BUILT, "dysg6-z11"))), "dysg6-z11"))
        assertEquals("pieces-dysg9-z11", AreaRouting.GRAPH_FORMAT)
        // the user's Cancel and the guard's refusal hold across a format change (their content is the area's)
        assertEquals(emptyList(), AreaRouting.graphNeeded(listOf(a), mapOf("a0001" to GraphFiles(true, BuildMark(stamp(a), BuildMark.CANCELLED, "dysg6-z11")))))
        val m = BuildMark(stamp(a), BuildMark.BUILT, AreaRouting.GRAPH_FORMAT)
        assertEquals(m, BuildMark.parse(m.text()))
        assertEquals(BuildMark(stamp(a), BuildMark.BUILT), BuildMark.parse("${stamp(a)}\nbuilt\n"), "a mark from before T559 reads with no format")
    }

    @Test
    fun aCancelledBuildIsNotRestartedAtThisStamp() {
        val a = record("a0001")
        val cancelled = BuildMark(stamp(a), BuildMark.CANCELLED)
        assertEquals(emptyList(), AreaRouting.graphNeeded(listOf(a), mapOf("a0001" to GraphFiles(false, cancelled))))
        assertEquals(emptyList(), AreaRouting.graphNeeded(listOf(a), mapOf("a0001" to GraphFiles(true, cancelled))), "an old file kept, its rebuild cancelled")
    }

    @Test
    fun aBuildTheHeapGuardRefusedIsNotRunAgainAtThisStamp() {
        val a = record("a0001")
        assertEquals(emptyList(), AreaRouting.graphNeeded(listOf(a), mapOf("a0001" to GraphFiles(false, BuildMark(stamp(a), BuildMark.REFUSED)))))
    }

    @Test
    fun aNewStampClearsTheMark() {
        val before = record("a0001", tiles = 90, version = "20261101")
        val now = record("a0001")
        for (word in listOf(BuildMark.CANCELLED, BuildMark.REFUSED)) {
            assertEquals(listOf(AreaRouting.Owed("a0001", "missing")), AreaRouting.graphNeeded(listOf(now), mapOf("a0001" to GraphFiles(false, BuildMark(stamp(before), word)))), word)
            assertEquals(listOf(AreaRouting.Owed("a0001", "stale")), AreaRouting.graphNeeded(listOf(now), mapOf("a0001" to GraphFiles(true, BuildMark(stamp(before), word)))), word)
        }
    }

    @Test
    fun aRefreshThatOnlyRetimesTheAreaKeepsTheCancel() {
        // The opening's automatic refresh re-runs a whole area: its time and bytes change, its versions and tiles do not.
        val before = record("a0001")
        val refreshed = before.copy(bytes = before.bytes + 4096, downloadMs = 7_500L)
        for (word in listOf(BuildMark.CANCELLED, BuildMark.REFUSED)) {
            assertEquals(emptyList(), AreaRouting.graphNeeded(listOf(refreshed), mapOf("a0001" to GraphFiles(false, BuildMark(stamp(before), word)))), word)
        }
        // A graph marked built at the old time is still checked again (its header's fingerprint decides, cheaply).
        assertEquals(listOf(AreaRouting.Owed("a0001", "stale")), AreaRouting.graphNeeded(listOf(refreshed), mapOf("a0001" to GraphFiles(true, BuildMark(stamp(before), BuildMark.BUILT)))))
        assertEquals("a0001|" + AreaRouting.contentOf(stamp(before)).substringAfter('|'), AreaRouting.contentOf(stamp(refreshed)))
    }

    @Test
    fun eachAreaIsJudgedOnItsOwnInOrder() {
        val a = record("a0001")
        val b = record("a0002")
        val c = record("a0003")
        val files = mapOf(
            "a0001" to GraphFiles(true, BuildMark(stamp(a), BuildMark.BUILT, AreaRouting.GRAPH_FORMAT)),
            "a0002" to GraphFiles(false, BuildMark(stamp(b), BuildMark.CANCELLED)),
        )
        assertEquals(listOf(AreaRouting.Owed("a0003", "missing")), AreaRouting.graphNeeded(listOf(a, b, c), files))
        assertEquals(listOf("a0003", "a0004"), AreaRouting.graphNeeded(listOf(c, record("a0004")), emptyMap()).map { it.id })
    }

    @Test
    fun theMarkReadsBackAndAnythingElseIsNone() {
        val m = BuildMark("a0001|server=osm@1|100:100000:5000", BuildMark.CANCELLED)
        assertEquals(m, BuildMark.parse(m.text()))
        assertNull(BuildMark.parse(""))
        assertNull(BuildMark.parse("a0001|x\n"))
        assertNull(BuildMark.parse("a0001|x\nmaybe\n"))
        assertNull(BuildMark.parse("\ncancelled\n"))
    }

    @Test
    fun onlyAnOpeningAsksForTheGraphsNeverAStartWithoutAScreen() {
        assertTrue(graphTrigger(listOf(ResumeCheck.TRIGGER_FOREGROUND), appOnScreen = true))
        assertTrue(graphTrigger(listOf(ResumeCheck.TRIGGER_DEBUG), appOnScreen = false))
        assertTrue(graphTrigger(listOf(ResumeCheck.TRIGGER_START), appOnScreen = true))
        assertFalse(graphTrigger(listOf(ResumeCheck.TRIGGER_START), appOnScreen = false), "ADR 0071 rule 2: a start without a screen")
        for (t in listOf(ResumeCheck.TRIGGER_WORKER, ResumeCheck.TRIGGER_DOWNLOAD_OVER, ResumeCheck.TRIGGER_BACKOFF)) assertFalse(graphTrigger(listOf(t), appOnScreen = true), t)
    }

    @Test
    fun theLogSpeaksEveryFivePercent() {
        assertEquals(0, AreaRouting.stepOf(0, 0))
        assertEquals(0, AreaRouting.stepOf(4, 100))
        assertEquals(1, AreaRouting.stepOf(5, 100))
        assertEquals(20, AreaRouting.stepOf(100, 100))
        assertEquals((0..140).map { AreaRouting.stepOf(it, 140) }.distinct(), (0..20).toList(), "every step reached once on the way")
        assertEquals(listOf(0, 6, 13, 20), (0..3).map { AreaRouting.stepOf(it, 3) }, "fewer than 20 partitions: a line each")
    }

    @Test
    fun theLinesTheUserReads() {
        assertEquals("Building routes: 3 of 12 pieces", buildText(3, 12))
        assertEquals("Building routes: 1,204 of 1,204 pieces", buildText(1300, 1204))
        assertEquals("Building routes", buildText(0, 0))
        // T478: the row's status line replaces the build line (BackgroundWorkTest holds the rest)
        assertEquals("Routes: building 25 %", OfflineMapList.routeBuildLine(OfflineMapList.RouteBuild("running", 3, 12)))
        assertEquals("Routes: building 25 %, paused until Dystopo is open", OfflineMapList.routeBuildLine(OfflineMapList.RouteBuild("paused", 3, 12)))
        assertEquals("Routes: cancelled", OfflineMapList.routeBuildLine(OfflineMapList.RouteBuild("cancelled")))
        assertEquals("Building routes for Rainier: 3 of 12", buildingRoutesLine("Rainier", 3, 12))
        assertEquals("Building routes for Rainier", buildingRoutesLine("Rainier", 0, 0))
        assertEquals("Routes in Rainier are still being built; this route uses the roads near each end", stillBuildingLine("Rainier"))
    }
}
