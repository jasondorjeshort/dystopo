package io.github.jasondorjeshort.dystopo.app.online

import kotlin.test.Test
import kotlin.test.assertEquals

/** T602: the fetches behind a view start once its picture is whole ([BehindHold]). */
class BehindHoldTest {
    private fun view(whole: Boolean = false, idle: Boolean = false, moving: Boolean = false, onScreen: Boolean = true, pending: Int = 0, tile: Long = 0, camera: Long = 0) =
        BehindHold.View(whole, idle, moving, onScreen, pending, tile, camera)

    private val none = emptyList<String>()

    @Test
    fun theyWaitForTheWholePicture() {
        val h = BehindHold<String>()
        assertEquals(none, h.ask(1_000, view(pending = 4, tile = 900), "a"))
        assertEquals(none, h.ask(1_100, view(pending = 4, tile = 1_050), "b"))
        assertEquals(none, h.due(2_500, view(pending = 1, tile = 2_400)))
        assertEquals(listOf("a", "b"), h.due(2_800, view(whole = true, tile = 2_700)))
        assertEquals(0, h.size)
        assertEquals(none, h.due(2_900, view(whole = true)))
    }

    @Test
    fun behindAWholePictureNothingWaits() {
        assertEquals(listOf("a"), BehindHold<String>().ask(1_000, view(whole = true), "a"))
        // As the finger moves the map the last frame may still have been a whole one.
        assertEquals(none, BehindHold<String>().ask(1_000, view(whole = true, moving = true), "a"))
    }

    /** A tile that fails, no network: the picture is never whole. */
    @Test
    fun aViewThatNeverGetsWholeLetsThemGo() {
        val h = BehindHold<String>(quietMs = 3_000, mostMs = 20_000)
        h.ask(1_000, view(tile = 900), "a")
        assertEquals(none, h.due(4_900, view(tile = 2_000)))
        assertEquals(listOf("a"), h.due(5_000, view(tile = 2_000)))
        // A request that hangs counts as under way, but not for ever.
        h.ask(6_000, view(pending = 1, tile = 5_900), "b")
        assertEquals(none, h.due(25_900, view(pending = 1, tile = 5_900)))
        assertEquals(listOf("b"), h.due(26_000, view(pending = 1, tile = 5_900)))
    }

    @Test
    fun aMoveKeepsThemForTheNewPicture() {
        val h = BehindHold<String>(quietMs = 3_000, mostMs = 20_000)
        h.ask(1_000, view(pending = 2), "old")
        assertEquals(none, h.due(9_000, view(moving = true, whole = true, camera = 9_000)))
        h.ask(9_500, view(pending = 3, tile = 9_400, camera = 9_300), "new")
        assertEquals(none, h.due(12_000, view(tile = 9_400, camera = 9_300)))
        assertEquals(none, h.due(22_000, view(pending = 1, camera = 9_300)))
        assertEquals(listOf("old", "new"), h.due(22_100, view(whole = true, camera = 9_300)))
    }

    @Test
    fun restAndTheBackgroundEndTheWait() {
        val h = BehindHold<String>()
        h.ask(1_000, view(pending = 1), "a")
        assertEquals(listOf("a"), h.due(1_100, view(idle = true)))
        h.ask(2_000, view(pending = 1), "b")
        assertEquals(listOf("b"), h.due(2_100, view(onScreen = false, pending = 1, moving = true)))
    }

    @Test
    fun tooManyLetTheOldestGoAndLoseNone() {
        val h = BehindHold<Int>(keep = 2)
        val v = view(pending = 1)
        assertEquals(listOf(emptyList(), emptyList(), listOf(1), listOf(2)), listOf(1, 2, 3, 4).map { h.ask(1_000, v, it) })
        assertEquals(listOf(3, 4), h.due(1_100, view(whole = true)))
    }

    /** The map follows a moving position: a move a second, some while a picture is never whole. */
    @Test
    fun aMapThatMovesOnAndOnEndsTheWaitToo() {
        val h = BehindHold<String>(quietMs = 3_000, mostMs = 20_000, endMs = 60_000)
        h.ask(1_000, view(moving = true, camera = 900), "a")
        for (now in 1_250L until 61_000L step 250) assertEquals(none, h.due(now, view(moving = now % 1_000 < 400, pending = 1, camera = now - now % 1_000)), "at $now")
        assertEquals(listOf("a"), h.due(61_000, view(moving = true, camera = 61_000)))
    }

    /**
     * Without a network a view that misses a tile is never loaded: a tile that had landed waited for its refresh until the network came
     * back, and a refresh was said to be coming all that time.
     */
    @Test
    fun aLandedTileIsDrawnInAViewThatGetsNoFurther() {
        val b = BehindBatch(quietMs = 400, holdMs = 8_000)
        fun take(now: Long, v: BehindHold.View, loaded: Boolean = false) = b.take(now, !v.refreshDue(now, loaded, b.waited(now)))
        b.started()
        b.landed(1_000, 10)
        assertEquals(0, take(2_000, view(pending = 1, tile = 1_900, camera = 500)), "its own tiles still come")
        assertEquals(0, take(5_800, view(tile = 3_000, camera = 500)), "one came a moment ago")
        assertEquals(1, take(6_000, view(tile = 3_000, camera = 500)))
        assertEquals(false, b.pending, "none is said to be coming")
        assertEquals(0, take(60_000, view(tile = 3_000, camera = 500)), "once")
        // A request that hangs, or fails again and again, holds it back 20 s; a camera that moves, until it rests.
        b.started()
        b.landed(70_000, 10)
        assertEquals(0, take(89_900, view(pending = 1, tile = 89_800, camera = 500)))
        assertEquals(0, take(90_000, view(moving = true, tile = 89_800, camera = 500)))
        assertEquals(1, take(90_000, view(pending = 1, tile = 89_800, camera = 500)))
    }

    /** An area added, then removed, over a view that is never loaded: elevation as a landing of no bytes, vector tiles by the same rule. */
    @Test
    fun anAreaComesAndGoesInAViewThatGetsNoFurther() {
        val b = BehindBatch(quietMs = 400, holdMs = 8_000)
        for (at in listOf(10_000L, 40_000L)) {
            b.started()
            b.landed(at, 0)
            val v = view(tile = 5_000, camera = 4_000)
            assertEquals(false, v.refreshDue(at + 2_900, false, 2_900))
            assertEquals(0, b.take(at + 2_900, !v.refreshDue(at + 2_900, false, b.waited(at + 2_900))))
            assertEquals(true, v.refreshDue(at + 3_000, false, 3_000))
            assertEquals(1, b.take(at + 3_000, !v.refreshDue(at + 3_000, false, b.waited(at + 3_000))))
        }
        assertEquals(2L, b.refreshes)
    }

    /** Without a network the map follows a position, a move a second: neither of a resting view's limits is ever reached. */
    @Test
    fun anAreaChangedAsTheMapMovesOnAndOnIsDrawnInTheEnd() {
        val b = BehindBatch(quietMs = 400, holdMs = 8_000)
        b.started()
        b.landed(1_000, 0)
        fun follow(now: Long) = view(moving = now % 1_000 < 400, tile = 500, camera = now - now % 1_000)
        for (now in 1_250L until 61_000L step 250) {
            assertEquals(false, follow(now).refreshDue(now, false, now - 1_000), "at $now")
            assertEquals(0, b.take(now, !follow(now).refreshDue(now, false, b.waited(now))), "at $now")
        }
        assertEquals(true, follow(61_000).refreshDue(61_000, false, 60_000), "though the camera moves")
        assertEquals(1, b.take(61_000, !follow(61_000).refreshDue(61_000, false, b.waited(61_000))))
        assertEquals(false, b.pending)
        assertEquals(false, follow(61_000).refreshDue(61_000, true, 1_000), "a change of a moment ago waits for the camera")
    }

    /** A view that does get whole is drawn once more, as soon as it is, and not before. */
    @Test
    fun aViewThatGetsWholeIsDrawnOnceMoreAtOnce() {
        val b = BehindBatch(quietMs = 400, holdMs = 8_000)
        repeat(2) { b.started() }
        b.landed(1_000, 10)
        b.landed(1_200, 10)
        var drawn = 0
        for (now in 1_250L..8_000L step 250) {
            val whole = now >= 4_000
            val v = view(whole = whole, pending = if (whole) 0 else 1, tile = minOf(now - 50, 3_900), camera = 900)
            val n = b.take(now, !v.refreshDue(now, whole, b.waited(now)))
            if (n > 0) assertEquals(4_000L to 2, now to n)
            if (n > 0) drawn++
        }
        assertEquals(1, drawn)
        assertEquals(false, view(whole = true, moving = true).refreshDue(9_000, true, 100), "not while the camera moves")
    }

    /** One that cannot be started keeps no other from starting, and is forgotten, so that a later view asks for it again. */
    @Test
    fun oneThatThrowsStopsNoOther() {
        val asked = mutableSetOf<String>()
        val started = ArrayList<String>()
        val s = BehindStarts(BehindHold<String>(), start = { if (it == "bad") error("pool closed") else started += it }, dropped = { t, _ -> asked -= t })
        fun ask(t: String, v: BehindHold.View) { if (asked.add(t)) s.ask(1_000, t) { v } }
        for (t in listOf("a", "bad", "c")) ask(t, view(pending = 1))
        assertEquals(3, s.size)
        assertEquals(emptyList(), started)
        s.look(2_000) { view(whole = true) }
        assertEquals(listOf("a", "c"), started)
        assertEquals(setOf("a", "c"), asked, "asked for again by the next view")
        assertEquals(0, s.size)
        // At once behind a whole picture; and a map that cannot be asked loses none for ever.
        ask("d", view(whole = true))
        assertEquals(listOf("a", "c", "d"), started)
        asked += "e"
        s.ask(3_000, "e") { error("no map yet") }
        assertEquals(setOf("a", "c", "d"), asked)
        assertEquals(false, s.any { true })
    }

    /** A tile counts as waiting until it is started: a refresh "coming" has no gap ([BehindRefresh.holds]). */
    @Test
    fun aTileBeingStartedStillWaits() {
        val seen = ArrayList<Boolean>()
        lateinit var s: BehindStarts<String>
        s = BehindStarts(BehindHold(), start = { seen += s.any { t -> t == "a" } }, dropped = { _, e -> throw e })
        s.ask(1_000, "a") { view(pending = 1) }
        assertEquals(true, s.any { it == "a" })
        assertEquals(false, s.any { it == "b" })
        s.look(1_100) { view(whole = true) }
        assertEquals(listOf(true), seen)
        assertEquals(false, s.any { it == "a" })
    }
}
