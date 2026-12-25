package io.github.jasondorjeshort.dystopo.app

import io.github.jasondorjeshort.dystopo.app.RepaintWatch.Look
import kotlin.test.Test
import kotlin.test.assertEquals

/** T602: a map that stops drawing before its picture is whole gets its frame without anyone asking ([RepaintWatch]). */
class RepaintWatchTest {
    private fun state(whole: Boolean = false, pending: Int = 0, moving: Boolean = false, frame: Long = 0, tile: Long = 0, camera: Long = 0) =
        RepaintWatch.State(whole, pending, moving, frame, tile, camera)

    /** The launch of v0.1.60's sixth tour: the last frame, the last two tiles 1.3 s after it, then nothing for 37 s. */
    @Test
    fun aLaunchThatStoppedDrawingIsAskedForAFrame() {
        val w = RepaintWatch(2_000)
        val hung = state(frame = 10_200, tile = 11_510, camera = 1_000)
        assertEquals(Look.LATER, w.look(11_600, hung))
        assertEquals(Look.DRAW, w.look(12_300, hung))
        assertEquals(Look.DONE, w.look(12_400, state(whole = true, frame = 12_390, tile = 11_510, camera = 1_000)))
    }

    @Test
    fun nothingIsAskedWhileTilesOrTheCameraAreUnderWay() {
        val w = RepaintWatch(2_000)
        assertEquals(Look.LATER, w.look(60_000, state(pending = 1, frame = 10_000)))
        assertEquals(Look.LATER, w.look(60_000, state(moving = true, frame = 10_000)))
        assertEquals(Look.DRAW, w.look(60_000, state(frame = 10_000)))
    }

    /** A tile that failed never counts as loaded: the frames asked for grow rarer and end. */
    @Test
    fun aPictureThatCannotBeWholeIsLeftAlone() {
        val w = RepaintWatch(2_000, most = 3)
        val asked = ArrayList<Long>()
        var frame = 10_000L
        var now = 10_000L
        var last = Look.LATER
        while (now < 200_000 && last != Look.DONE) {
            now += 500
            last = w.look(now, state(frame = frame, tile = 9_000))
            if (last == Look.DRAW) { asked += now; frame = now }
        }
        assertEquals(listOf(12_000L, 16_000L, 24_000L), asked)
        assertEquals(Look.DONE, last)
        // Something new to draw, or a view moved to, and it is asked for again.
        assertEquals(Look.DRAW, w.look(300_000, state(frame = frame, tile = 290_000)))
        val moved = RepaintWatch(2_000, most = 1)
        assertEquals(Look.DRAW, moved.look(20_000, state(frame = 10_000)))
        assertEquals(Look.DONE, moved.look(40_000, state(frame = 20_010)))
        assertEquals(Look.DRAW, moved.look(60_000, state(frame = 50_010, camera = 50_000)))
    }
}
