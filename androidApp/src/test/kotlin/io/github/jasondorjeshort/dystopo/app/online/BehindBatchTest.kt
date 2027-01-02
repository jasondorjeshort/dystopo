package io.github.jasondorjeshort.dystopo.app.online

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** T368: landed fetches behind are announced once per settled batch, and only while the camera rests (proposal 0066's fallback). */
class BehindBatchTest {
    @Test
    fun oneRefreshPerSettledBatchNotOnePerTile() {
        val b = BehindBatch(quietMs = 400, holdMs = 8_000)
        repeat(5) { b.started() }
        for (t in listOf(100L, 150L, 200L, 260L)) b.landed(t, 1000)
        assertEquals(0, b.take(700, moving = false), "one still in flight")
        b.landed(800, 1000)
        assertEquals(0, b.take(1000, false), "not quiet yet")
        assertEquals(5, b.take(1200, false))
        assertEquals(0, b.take(1300, false), "nothing new")
        assertEquals(1L, b.json()["refreshes"])
        assertFalse(b.pending)
    }

    @Test
    fun heldWhileTheCameraMovesThenOnceAtRest() {
        val b = BehindBatch(quietMs = 400, holdMs = 8_000)
        b.started(); b.started()
        b.landed(0, 10); b.landed(100, 10)
        assertEquals(0, b.take(1_000, moving = true))
        assertEquals(0, b.take(1_250, moving = true))
        b.started(); b.landed(1_400, 10) // the pan asked for more and they landed
        assertEquals(0, b.take(2_000, moving = true))
        assertEquals(3, b.take(2_250, moving = false), "all three in one refresh at the rest")
        assertEquals(1L, b.heldForRest, "one batch held, counted once")
    }

    /**
     * T602: tiles landed for the view before, the camera moved on, and their refresh came as soon as the new view was whole, just as
     * that view's own fetches started: it was drawn once for nothing new and again for its own.
     */
    @Test
    fun whatLandedForTheViewBeforeJoinsTheNewViewsOwnRefresh() {
        val b = BehindBatch(quietMs = 400, holdMs = 8_000)
        repeat(2) { b.started() }
        b.landed(1_000, 10); b.landed(1_100, 10)
        for (now in 1_600L..12_000L step 250) assertEquals(0, b.take(now, moving = true), "the new view is not whole")
        repeat(3) { b.started() } // it is whole: its own fetches start, then the batch is looked at
        assertEquals(0, b.take(12_100, moving = false))
        repeat(3) { b.landed(13_000L + it * 200, 10) }
        assertEquals(0, b.take(13_600, false), "not quiet yet")
        assertEquals(5, b.take(13_900, false), "one refresh for both")
        assertEquals(1L, b.refreshes)
        // A slow one of its own holds them back holdMs from then, not for ever; with none of its own they are drawn at once.
        b.started(); b.landed(20_000, 10)
        assertEquals(0, b.take(29_000, true))
        b.started()
        assertEquals(0, b.take(30_000, false))
        assertEquals(0, b.take(37_900, false))
        assertEquals(1, b.take(38_000, false))
        b.failed()
        b.started(); b.landed(50_000, 10)
        assertEquals(0, b.take(59_000, true))
        assertEquals(1, b.take(60_000, false))
        // The map follows a position, a short rest a second, and something is always in flight: counted from the first rest.
        b.started(); b.landed(70_000, 10); b.started()
        assertEquals(0, b.take(79_000, true))
        for (now in 80_000L until 88_000L step 250) assertEquals(0, b.take(now, moving = now % 1_000 < 500), "at $now")
        assertEquals(1, (88_000L..89_000L step 250).sumOf { b.take(it, moving = it % 1_000 < 500) })
    }

    @Test
    fun aSlowFetchHoldsTheRestBackAtMostHoldMs() {
        val b = BehindBatch(quietMs = 400, holdMs = 8_000)
        b.started(); b.started()
        b.landed(0, 10)
        assertEquals(0, b.take(5_000, false))
        assertEquals(1, b.take(8_000, false))
        assertTrue(b.pending, "the slow one still in flight")
        b.failed()
        assertFalse(b.pending)
    }

    /** T602: each launch a map's edge "fetched" the tiles the phone had, and the whole view was drawn again for them. */
    @Test
    fun aTileThePhoneHadIsNoLanding() {
        val b = BehindBatch(quietMs = 400, holdMs = 8_000)
        b.started(); b.started()
        b.held()
        assertTrue(b.pending, "the other is in flight")
        b.held()
        assertFalse(b.pending)
        assertEquals(0, b.take(9_000, false), "nothing to draw")
        assertEquals(2L, b.landedTotal, "a terrain read looks again")
        assertEquals(2L, b.json()["nothingNew"])
        b.started(); b.held(); b.started(); b.landed(10_000, 10)
        assertEquals(1, b.take(10_500, false))
    }

    /** T602: a tile fetched behind a drawn one: a refresh only where it draws something else. */
    @Test
    fun onlyWhatDrawsSomethingElseAsksForARefresh() {
        val one = byteArrayOf(1, 2)
        val other = byteArrayOf(1, 3)
        assertEquals(Landing.NEW, Landing.of(one, held = false, drawn = null))
        assertEquals(Landing.NEW, Landing.of(one, held = false, drawn = other))
        assertEquals(Landing.HELD, Landing.of(one, held = true, drawn = other))
        assertEquals(Landing.SAME, Landing.of(one, held = false, drawn = one.copyOf()), "a map's edge tile stored whole: the network's is the same")
        assertEquals(Landing.SAME, Landing.of(one, held = true, drawn = one.copyOf()))
        for (dem in listOf(true, false)) for (how in Landing.entries) {
            val b = BehindBatch(quietMs = 400, holdMs = 8_000)
            val osm = OsmRefreshCoalescer()
            var looks = 0
            if (dem) b.started()
            how.tell(b.takeIf { dem }, osm, 0, 10) { looks++ }
            assertEquals(if (dem && how == Landing.NEW) 1 else 0, b.take(1_000, false), "$how")
            assertFalse(b.pending)
            assertEquals(!dem && how == Landing.NEW, osm.pending, "$how")
            assertEquals(if (how == Landing.HELD) 1 else 0, looks, "$how: a tile drawn without it is looked for")
        }
    }

    /** T602: one that throws, as it is fetched or as it is compared with the map's (a reader that throws), ends all the same. */
    @Test
    fun aFetchBehindEndsWhateverThrows() {
        val hit = Fetch.Hit(byteArrayOf(1), cached = false)
        for ((name, get, land) in listOf<Triple<String, () -> Fetch, (Fetch.Hit) -> Landing>>(
            Triple("the fetch", { error("read") }, { Landing.NEW }),
            Triple("the reader", { hit }, { error("read") }),
            Triple("neither", { hit }, { Landing.HELD }),
            Triple("missing", { Fetch.Missing }, { Landing.NEW }),
        )) {
            val b = BehindBatch(quietMs = 400, holdMs = 8_000)
            val ends = ArrayList<String>()
            b.started()
            behindToItsEnd(get, land, { how, size -> ends += "$how"; how.tell(b, OsmRefreshCoalescer(), 0, size) {} }, { ends += "failed ${it is Fetch.Missing}"; b.failed() }, { ends += "done" })
            assertEquals(listOf(mapOf("the fetch" to "failed false", "the reader" to "NEW", "neither" to "HELD", "missing" to "failed true").getValue(name), "done"), ends, name)
            assertEquals(if (name == "the reader") 1 else 0, b.take(1_000, false), "$name: drawn once too often rather than not at all")
            assertFalse(b.pending, "$name: nothing is left counted")
        }
    }

    /** T602: the vector source's refresh behind the last frame: a step that throws ends it, once. */
    @Test
    fun aRefreshWhoseStepThrowsHasEnded() {
        val records = ArrayList<Map<String, Any?>>()
        val s = Steps { records += it }
        assertFalse(s.step { false })
        assertEquals(emptyList(), records)
        assertTrue(s.step { error("no style") }, "no more looks")
        assertEquals("error: IllegalStateException: no style", records.single()["skipped"])
        s.end(mapOf("ended" to "idle"))
        assertTrue(s.step { error("later") })
        assertEquals(1, records.size)
    }

    @Test
    fun aSkippedRefreshIsAnnouncedAgain() {
        val b = BehindBatch(quietMs = 400, holdMs = 8_000)
        b.started(); b.landed(0, 10)
        assertEquals(1, b.take(500, false))
        b.again(600, 1)
        assertEquals(1, b.take(1_000, false))
        assertEquals(1L, b.json()["refreshes"])
    }

    /**
     * T391 (the closing sweep of wave 49, `two-maps` T368:upgraded): between the take and the map's swap nothing waits and
     * nothing flies, yet the refresh has not run; `announcing` says so until its record is kept.
     */
    @Test
    fun aTakenRefreshIsAnnouncingUntilItEnds() {
        val b = BehindBatch(quietMs = 400, holdMs = 8_000)
        b.started(); b.landed(0, 10)
        assertEquals(0, b.announcing)
        assertEquals(1, b.take(500, false))
        assertFalse(b.pending, "nothing waits or flies")
        assertEquals(1, b.announcing, "but the refresh is under way")
        assertEquals(1, b.json()["announcing"])
        b.announced()
        assertEquals(0, b.announcing)
        b.announced()
        assertEquals(0, b.announcing, "never below 0")
    }

    @Test
    fun aSkippedRefreshEndsItsAnnouncingOnceAndTheNextTakeStartsAnother() {
        val b = BehindBatch(quietMs = 400, holdMs = 8_000)
        b.started(); b.landed(0, 10)
        assertEquals(1, b.take(500, false))
        b.again(600, 1) // the style was loading: announced again
        b.announced() // its record (the skip) is kept
        assertEquals(0, b.announcing)
        assertEquals(1, b.take(1_100, false))
        assertEquals(1, b.announcing)
    }
}
