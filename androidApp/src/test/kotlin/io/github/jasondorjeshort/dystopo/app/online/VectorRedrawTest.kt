package io.github.jasondorjeshort.dystopo.app.online

import kotlin.test.Test
import kotlin.test.assertFalse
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
}
