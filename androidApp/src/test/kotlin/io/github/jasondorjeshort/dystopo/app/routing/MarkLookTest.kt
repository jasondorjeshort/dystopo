package io.github.jasondorjeshort.dystopo.app.routing

import io.github.jasondorjeshort.dystopo.app.areas.Areas
import io.github.jasondorjeshort.dystopo.app.routing.AreaRouting.BuildMark
import io.github.jasondorjeshort.dystopo.areas.AreaOfInterest
import io.github.jasondorjeshort.dystopo.areas.AreaShape
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** T617: a graph left behind by a mere count of its area gets its mark by a look; one of other tiles stays owed, and nobody looks at it over and over. */
class MarkLookTest {
    private val area = Areas.Record("a", "Rainier", AreaOfInterest(AreaShape.Box(-121.80, 46.83, -121.72, 46.88), 8, 14), 5L, state = "done", tiles = 7, bytes = 113, versions = mapOf("home" to mapOf("osm" to "v1")))
    private val now = AreaRouting.stampOf(area)
    private val before = AreaRouting.stampOf(area.copy(bytes = 56))

    private var records = listOf(area)
    private var mark: BuildMark? = BuildMark(before, BuildMark.BUILT, AreaRouting.GRAPH_FORMAT)
    private var good = true
    private var busy = false
    private var disk = true
    private var looks = 0
    private val waiting = ArrayDeque<Runnable>()
    private val said = ArrayList<Boolean>()
    private val look = MarkLook(
        { records }, { mark }, { looks++; good }, { _, was, m -> if (disk && mark == was) mark = m }, { busy }, { waiting += it }, AreaRouting.GRAPH_FORMAT,
    )

    private fun run(): Boolean = look.run { said += it }.also { while (waiting.isNotEmpty()) waiting.removeFirst().run() }

    @Test
    fun aCurrentGraphGetsItsMarkAndNothingIsAsked() {
        assertTrue(run())
        assertEquals(BuildMark(now, BuildMark.BUILT, AreaRouting.GRAPH_FORMAT), mark)
        assertEquals(listOf(false), said)
        assertFalse(run(), "nothing is left to look at")
        assertEquals(1, looks)
    }

    @Test
    fun aGraphOfOtherTilesStaysOwedAndIsLookedAtOnce() {
        good = false
        assertTrue(run())
        assertEquals(before, mark!!.stamp)
        assertEquals(listOf(true), said)
        assertFalse(run())
        records = listOf(area.copy(bytes = 114))
        assertTrue(run(), "other bytes: once more")
        assertEquals(2, looks)
    }

    /** Whoever is told of a stale one asks for the build, which looks first: a full disk must not make that go round. */
    @Test
    fun aMarkTheDiskDoesNotTakeIsNotTriedOverAndOver() {
        disk = false
        assertTrue(run())
        assertEquals(listOf(true), said)
        assertFalse(run())
    }

    @Test
    fun onlyAGraphBuiltInThisFormatForAnotherStampIsLookedAt() {
        for (m in listOf(null, BuildMark(before, BuildMark.CANCELLED), BuildMark(before, BuildMark.REFUSED), BuildMark(before, BuildMark.BUILT, "8"), BuildMark(before, BuildMark.BUILT), BuildMark(now, BuildMark.BUILT, AreaRouting.GRAPH_FORMAT))) {
            mark = m
            assertFalse(run(), "$m")
        }
        mark = BuildMark(before, BuildMark.BUILT, AreaRouting.GRAPH_FORMAT)
        busy = true
        assertFalse(run(), "its build's end writes the mark")
        busy = false
        assertTrue(run())
    }

    /** The row goes by [MarkLook.looking] from the moment the look is asked to its end. */
    @Test
    fun theAreaIsSaidToBeLookedAtUntilTheLookEnds() {
        assertTrue(look.run {})
        assertEquals(setOf("a"), look.looking)
        waiting.removeFirst().run()
        assertEquals(emptySet(), look.looking)
    }

    /** Cancelled or dropped while it is looked at: what is there then stays. */
    @Test
    fun aMarkWrittenMeanwhileStays() {
        val cancelled = BuildMark(now, BuildMark.CANCELLED)
        MarkLook({ records }, { mark }, { mark = cancelled; true }, { _, was, m -> if (mark == was) mark = m }, { false }, { it.run() }, AreaRouting.GRAPH_FORMAT).run {}
        assertEquals(cancelled, mark)
        mark = BuildMark(before, BuildMark.BUILT, AreaRouting.GRAPH_FORMAT)
        MarkLook({ records }, { mark }, { mark = null; true }, { _, was, m -> if (mark == was) mark = m }, { false }, { it.run() }, AreaRouting.GRAPH_FORMAT).run {}
        assertEquals(null, mark)
    }
}
