package io.github.jasondorjeshort.dystopo.app.online

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** T565b: how often the vector source is replaced while a download changes the tiles in view ([VectorRedraw]). */
class VectorRedrawTest {
    @Test
    fun whileThePositionMovesADownloadIsDrawnOnceAMinuteAndAtItsEnd() {
        assertFalse(VectorRedraw.due(now = 8_000, last = 0, moving = true, downloading = true))
        assertTrue(VectorRedraw.due(now = 60_000, last = 0, moving = true, downloading = true))
        assertTrue(VectorRedraw.due(now = 8_000, last = 0, moving = true, downloading = false), "the download ended")
        assertTrue(VectorRedraw.due(now = 8_000, last = 0, moving = false, downloading = true), "nobody moves")
    }

    /** The changed tiles are told of once: whatever a redraw was skipped for, it is asked for again, ever more slowly. */
    @Test
    fun aSkippedRedrawIsAskedForAgainWhateverTheReasonAndNeverFast() {
        val r = RedrawRetry()
        assertTrue(r.due(0))
        var now = 1_000L
        val waits = listOf("no map", "no vector source", "error: x", "style loading", "style changed", "no map", "no map").map { why ->
            assertTrue(r.ended(why, now), why)
            val from = now
            while (!r.due(now)) now += 500
            now - from
        }
        assertEquals(listOf(2_000L, 4_000, 8_000, 16_000, 32_000, 60_000, 60_000), waits)
        assertFalse(r.ended(null, now), "drawn")
        assertTrue(r.due(now))
        assertTrue(r.ended("no map", now))
        assertTrue(r.due(now + 2_000), "from the start again")
    }

    @Test
    fun everyStepOfTheCoversEndRunsAndTheFirstFailureIsTold() {
        val ran = ArrayList<Int>()
        assertEquals("a", eachOf({ ran += 1; error("a") }, { ran += 2 }, { ran += 3; error("b") })?.message)
        assertEquals(listOf(1, 2, 3), ran)
        assertNull(eachOf({ }, { }))
    }
}
