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
