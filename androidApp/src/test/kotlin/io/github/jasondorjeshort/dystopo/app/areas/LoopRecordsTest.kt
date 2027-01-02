package io.github.jasondorjeshort.dystopo.app.areas

import io.github.jasondorjeshort.dystopo.app.blocks.BlockGather
import io.github.jasondorjeshort.dystopo.app.blocks.MoveCounts
import io.github.jasondorjeshort.dystopo.app.online.Fetch
import io.github.jasondorjeshort.dystopo.app.routing.AreaRouting
import io.github.jasondorjeshort.dystopo.app.routing.MarkLook
import io.github.jasondorjeshort.dystopo.areas.AreaAsk
import io.github.jasondorjeshort.dystopo.areas.AreaLimit
import io.github.jasondorjeshort.dystopo.areas.AreaOfInterest
import io.github.jasondorjeshort.dystopo.areas.AreaShape
import io.github.jasondorjeshort.dystopo.areas.Ask
import io.github.jasondorjeshort.dystopo.areas.BlockKey
import io.github.jasondorjeshort.dystopo.areas.BlockLayer
import io.github.jasondorjeshort.dystopo.areas.BlockSet
import io.github.jasondorjeshort.dystopo.areas.Want
import java.io.File
import java.io.IOException
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** T573a: what the loop reads of a record and writes into it ([LoopRecords]), with a list in memory. A box at Mount Rainier, public. */
internal class LoopRecordsTest {
    private val dir: File = Files.createTempDirectory("loop-records").toFile()
    private val mb = 1024L * 1024L

    @AfterTest
    fun cleanup() { dir.deleteRecursively() }

    internal class Book : AreaBook {
        override val lock = Any()
        var all: List<Areas.Record> = emptyList()
        var readable = true
        var disk = true
        override var count = 0L
        override var saved = true
        val writes = ArrayList<Areas.Record>()

        /** The areas whose mark was written. */
        val marks = ArrayList<String>()

        override fun records(): List<Areas.Record>? = all.takeIf { readable }

        override fun update(id: String, by: (Areas.Record) -> Areas.Record): Areas.Record? {
            val old = all.firstOrNull { it.id == id } ?: return null
            val new = synchronized(lock) { by(old) }
            if (new == old) return old
            all = all.map { if (it.id == id) new else it }
            saved = disk
            count++
            writes += new
            return new
        }

        override fun put(r: Areas.Record) {
            all = if (all.any { it.id == r.id }) all.map { if (it.id == r.id) r else it } else all + r
            saved = disk
            count++
            writes += r
        }

        override fun markMoved(id: String): Boolean {
            if (all.none { it.id == id && !it.moved }) return true
            if (!disk) return false
            all = all.map { if (it.id == id) it.copy(moved = true) else it }
            marks += id
            return true
        }

        override fun remove(id: String) { all = all.filterNot { it.id == id } }

        fun one() = all.single()
    }

    internal class App(val book: Book) : LoopApp {
        var gate = false
        override var budgetMb = 1024L
        /** What came of a pass that its record does not say yet. */
        var came = 0L
        override val pinnedBytes: Long get() = book.all.filter { it.pinned }.sumOf { it.bytes } + came
        var cost = LoopApp.Cost(0L)
        var held = LoopApp.Held(700L, 7, 7)
        override val server: String? = "home"
        override var public = false
        var version = "v1"
        var changes = 0L
        val began = ArrayList<Reconciler.Cause>()

        /** The marks on the disk when the last pass began. */
        var marks = emptyList<String>()
        val ended = ArrayList<Pair<Areas.Record?, Boolean>>()

        /** How often a large area was counted, and how often while nobody else got at the list. */
        var counted = 0
        var countedUnderLock = 0
        private fun count() { counted++; if (Thread.holdsLock(book.lock)) countedUnderLock++ }

        var asks = emptyList<Ask>()
        override fun want(r: Areas.Record) = Want(r.id, r.name, r.createdAt, asks)
        override fun pending(id: String) = gate
        override fun files(id: String): BlockSet? = null

        /** While what it takes is counted, and nobody holds the list. */
        var counting: () -> Unit = {}
        override fun cost(r: Areas.Record, update: Boolean?) = cost.also { counting() }
        override fun held(r: Areas.Record) = held.also { count() }
        override fun versions() = mapOf("home" to mapOf("osm" to version))
        override fun versionChanges() = changes
        override fun began(r: Areas.Record, cause: Reconciler.Cause) {
            began += cause
            marks = book.marks.toList()
        }
        override fun ended(id: String, r: Areas.Record?, end: Reconciler.Ended, auto: Boolean) { ended += r to auto }
    }

    /** One process over the list [book]. */
    private inner class Phone(val book: Book, name: String = "asks") {
        var clock = 1_000_000L
        val app = App(book)
        val asks = Asks(File(dir, name), now = { clock })
        val loop = LoopRecords(book, app, asks) { clock }

        fun area() = loop.list()!!.areas.single()
        fun tapped(id: String) { book.update(id) { it.tapped() } }

        /** One pass as the loop makes it; null when the record refuses it. */
        fun pass(reason: Reconciler.Reason, left: Int? = 0, tap: Boolean = false, back: Int = 0, fetched: Int = 0, failed: Int = 0, edges: Int = 0, silent: Boolean = false, why: String? = null): Areas.Record? {
            val t = if (!tap) null else { tapped(book.one().id); asks.tap(book.one().id) }
            val a = area()
            if (!loop.began(a, t)) return null
            clock += 5_000
            loop.ended(a, Reconciler.Ended(reason, t, left, back, fetched, failed, 0, false, why, silent, edges))
            return book.one()
        }
    }

    private fun box(depth: Int = 14) = AreaOfInterest(AreaShape.Box(-121.80, 46.83, -121.72, 46.88), 8, depth, demMaxZoom = 11)
    private fun rec(state: String = "done", bytes: Long = 0L) = Areas.Record("a", "Rainier", box(), 5L, state = state, bytes = bytes, versions = if (state == "pending") emptyMap() else mapOf("home" to mapOf("osm" to "v0")))
    private fun phone(vararg r: Areas.Record) = Phone(Book().also { it.all = r.toList() })
    private val raise = Areas.Record.Raise(8, 12, 11, deferred = false)

    /**
     * T617: an area moved into blocks by a phone that is online. Its pass fetches nothing and writes another size, in the middle of the move or between
     * its end and the count; then the count writes one more. After each the graph is looked at, and is current, though nothing was built.
     */
    @Test
    fun aPassThatFetchesNothingAndTheCountLeaveTheGraphCurrent() {
        for ((held, silent) in listOf(75L to true, 75L to false, 113L to true, 113L to false)) {
            val p = phone(rec(bytes = 56).copy(tiles = 7))
            val built = AreaRouting.BuildMark(AreaRouting.stampOf(p.book.one()), AreaRouting.BuildMark.BUILT, AreaRouting.GRAPH_FORMAT)
            var mark = built
            val looks = MarkLook({ p.book.all }, { mark }, { true }, { _, _, m -> mark = m }, { false }, { it.run() }, AreaRouting.GRAPH_FORMAT)
            fun owed() = AreaRouting.graphNeeded(p.book.all, mapOf("a" to AreaRouting.GraphFiles(true, mark))).map { it.why }
            p.app.held = LoopApp.Held(held, 7, 7)
            assertNotNull(p.pass(Reconciler.Reason.DONE, fetched = 0, silent = silent))
            assertEquals(held, p.book.one().bytes)
            looks.run {}
            assertEquals(emptyList(), owed(), "after the pass, $held, silent $silent")
            p.book.update("a") { now -> MoveCounts.sized(now, now, MoveCounts.Size(113, 200)) { true }!! }
            looks.run {}
            assertEquals(113, p.book.one().bytes)
            assertEquals(emptyList(), owed(), "after the count, $held, silent $silent")
            // Killed before any look: the next start has the mark of before both, and looks once.
            mark = built
            assertEquals(listOf("stale"), owed())
            MarkLook({ p.book.all }, { mark }, { true }, { _, _, m -> mark = m }, { false }, { it.run() }, AreaRouting.GRAPH_FORMAT).run {}
            assertEquals(emptyList(), owed())
        }
    }

    @Test
    fun aListThatCannotBeReadIsNoList() {
        val p = phone(rec())
        p.book.readable = false
        assertNull(p.loop.list())
    }

    @Test
    fun aRecordIsReadAsTheLoopNeedsIt() {
        fun of(r: Areas.Record) = phone(r).area()
        of(rec()).let {
            assertTrue(it.done && it.pinned && it.refreshes && !it.resumes && !it.cancelled && !it.settled)
            assertEquals(AreaAsk.of(box()), it.kept)
            assertEquals(it.kept, it.asked)
        }
        assertTrue(of(rec().copy(blocksOnly = true)).settled)
        for (s in listOf("pending", "downloading", "partial")) of(rec(s)).let { assertTrue(!it.done && it.resumes, s) }
        for (s in listOf("failed", "cancelled")) assertFalse(of(rec(s)).resumes, s)
        assertFalse(of(rec("partial").copy(cancelled = true)).resumes)
        for (stop in listOf(AutoResume.STOP_CAP, AutoResume.STOP_FAILURES)) assertFalse(of(rec("partial").copy(autoResume = AutoResume(stopped = stop))).resumes, stop)
        // A refusal waits for another budget.
        assertFalse(of(rec("partial").copy(autoResume = AutoResume(stopped = AutoResume.STOP_REFUSED, budgetMb = 1024))).resumes)
        assertTrue(of(rec("partial").copy(autoResume = AutoResume(stopped = AutoResume.STOP_REFUSED, budgetMb = 512))).resumes)
        // A map's row and peak names want no block.
        assertNull(of(rec().copy(pack = "x.pmtiles")).kept)
    }

    @Test
    fun whatARaiseHoldsIsAskedForWhileItWaits() {
        val later = phone(rec().copy(raise = raise.copy(deferred = true))).area()
        assertTrue(later.done)
        assertEquals(AreaAsk.of(box()), later.kept)
        assertEquals(12, later.asked!!.mapDepth)
        val started = phone(rec("partial").copy(raise = raise)).area()
        assertTrue(!started.done && started.resumes)
        assertEquals(14, started.asked!!.mapDepth)
    }

    @Test
    fun aRecordOfANewerAppIsKeptAndNeverAsked() {
        val a = phone(rec().copy(opaque = Areas.Record.Opaque(mapOf("id" to "a"), "newer"))).area()
        assertNotNull(a.kept)
        assertNull(a.asked)
        assertFalse(a.askable || a.resumes || a.refreshes)
    }

    /** T576: stopped, continued and finished, a new area stays one and is never said to hold what an older app fetched; an older one stays that. */
    @Test
    fun aNewAreaStaysNewThroughItsRuns() {
        for (made in listOf(true, false)) {
            val p = phone(rec("partial", bytes = 5).copy(madeInBlocks = made))
            assertEquals(made, p.pass(Reconciler.Reason.NETWORK, left = 3, fetched = 2, tap = true)!!.madeInBlocks)
            assertEquals(made, p.pass(Reconciler.Reason.CANCELLED, left = 3, tap = true)!!.madeInBlocks)
            val done = p.pass(Reconciler.Reason.DONE, tap = true)!!
            assertEquals("done" to made, done.state to done.madeInBlocks)
            assertEquals(made, p.pass(Reconciler.Reason.DONE, tap = true)!!.madeInBlocks, "an update")
            assertEquals(!made, "a" in p.book.marks)
        }
    }

    @Test
    fun aCancelIsOnTheDiskOrThrown() {
        val p = phone(rec("partial"))
        assertFalse(p.loop.setCancelled("a", true))
        assertEquals("cancelled" to true, p.book.one().let { it.state to it.cancelled })
        assertTrue(p.loop.setCancelled("a", false))
        assertEquals("partial" to false, p.book.one().let { it.state to it.cancelled })
        assertFalse(p.loop.setCancelled("gone", true))
        val before = p.book.one()
        p.book.disk = false
        assertFailsWith<IOException> { p.loop.setCancelled("a", true) }
        assertEquals(before, p.book.one())
    }

    @Test
    fun aCancelledUpdateLeavesTheAreaDoneAndARaiseWaits() {
        val p = phone(rec())
        p.loop.setCancelled("a", true)
        assertEquals("done" to true, p.book.one().let { it.state to it.cancelled })
        val q = phone(rec("downloading").copy(raise = raise))
        q.loop.setCancelled("a", true)
        q.book.one().let { assertEquals(listOf("done", false, true), listOf(it.state, it.cancelled, it.raise!!.deferred)) }
        assertTrue(q.area().done)
    }

    @Test
    fun aPassWithNothingLeftIsDone() {
        val p = phone(rec("pending"))
        p.app.held = LoopApp.Held(123_456L, 78, 78)
        val r = p.pass(Reconciler.Reason.DONE, tap = true, fetched = 78)!!
        assertEquals("done", r.state)
        assertEquals(listOf<Any?>(123_456L, 78, 123_456L, 5_000L), listOf(r.bytes, r.tiles, r.estimateBytes, r.downloadMs))
        assertTrue(r.error == null && r.autoResume == null && r.cursor == null && r.raise == null)
        assertTrue(p.area().settled, "its blocks say how it stands")
        assertEquals("v1", r.versions["home"]!!["osm"])
        assertEquals("downloading", p.book.writes[0].state)
    }

    /** T619: the ground beyond is steeper than the area's own: the pass ends once the budget is used up, says the budget's sentence, and keeps what came. */
    @Test
    fun aPassThatUsesTheBudgetUpEnds() {
        for (start in listOf(rec("pending"), rec("partial", 10 * mb), rec("done", 10 * mb).copy(raise = raise))) {
            val p = phone(start.tapped())
            p.app.budgetMb = 50
            p.app.cost = LoopApp.Cost(adds = 30 * mb)
            val tap = p.asks.tap("a")
            val a = p.area()
            assertTrue(p.loop.began(a, tap), "it fits as reckoned")
            p.app.came = 100 * mb
            assertFalse(p.loop.overBudget("a"), "not looked at for every tile")
            p.clock += 1_000
            assertTrue(p.loop.overBudget("a"))
            p.app.came = 30 * mb
            p.clock += 1_000
            assertFalse(p.loop.overBudget("a"), "it still fits")
            p.clock += 1_000
            p.app.held = LoopApp.Held(51 * mb, 7, 7, left = 20 * mb)
            p.app.came = 51 * mb - start.bytes
            assertTrue(p.loop.overBudget("a"))
            p.loop.ended(a, Reconciler.Ended(Reconciler.Reason.BUDGET, tap, 5, 0, 7, 0, 0, false, null, false, 0))
            val r = p.book.one()
            assertEquals(51 * mb, r.bytes)
            assertEquals(71 * mb, r.estimateBytes)
            assertTrue("budget" in r.error!!, r.error)
            assertNull(p.asks.of("a"), "nothing goes on by itself")
            if (start.raise != null) assertEquals("done" to true, r.state to r.raise!!.deferred)
            else assertEquals(listOf<Any?>("partial", AutoResume.STOP_REFUSED, 50L), listOf(r.state, r.autoResume!!.stopped, r.autoResume!!.budgetMb))
        }
    }

    /** T619: the budget was found used up at the last tiles, whose blocks were saved all the same: nothing is left, so the area is finished and says nothing of the budget. */
    @Test
    fun aWholeAreaIsFinishedThoughTheBudgetEndedItsPass() {
        for (start in listOf(rec("pending"), rec("partial", 10 * mb), rec("done", 10 * mb).copy(raise = raise))) {
            val p = phone(start)
            p.app.budgetMb = 50
            p.app.held = LoopApp.Held(52 * mb, 7, 7)
            val r = p.pass(Reconciler.Reason.BUDGET, left = 0, tap = true, fetched = 7)!!
            assertEquals(listOf<Any?>("done", null, null, null, 52 * mb, 52 * mb), listOf(r.state, r.error, r.autoResume, r.raise, r.bytes, r.estimateBytes))
            assertTrue(r.isWhole)
            assertNull(p.asks.of("a"))
        }
        assertEquals("partial", phone(rec("partial")).pass(Reconciler.Reason.BUDGET, left = 0, back = 1, tap = true)!!.state, "a block failed three times")
    }

    /** T619: each answer of the source is counted, then the size, then the budget: used up, the pass over that area is stopped, once a second at most. */
    @Test
    fun anAnswerOfTheSourceSetsTheBudgetOff() {
        val p = phone(rec("pending"))
        p.app.budgetMb = 50
        val stopped = ArrayList<String>()
        val progress = LoopProgress({ null }) { p.clock }
        val tile = BlockGather.Tile(BlockKey(BlockLayer.MAP, 11, 331, 721), "home/osm", 12, 662, 1442)
        assertTrue(p.loop.began(p.area(), p.asks.tap("a")))
        val j = progress.begin(p.book.one(), "home", auto = false, trigger = "user")
        fun answer(job: AreaDownload.Job? = j) = heard(job, tile, Fetch.Hit(ByteArray(100), cached = false), progress, p.loop, stopped::add)
        p.app.came = 40 * mb
        p.clock += 3_000
        answer()
        assertEquals(700L, p.book.one().bytes, "the row's size")
        p.app.came = 60 * mb
        answer()
        assertEquals(emptyList(), stopped, "looked at just now")
        p.clock += 1_000
        answer(null)
        assertEquals(emptyList(), stopped, "no pass is under way")
        answer()
        assertEquals(listOf("a"), stopped)
        assertEquals(3, j.fetched.get())
    }

    /** T619, T413: an Update holds the old and the new for a while; what the app fetches by itself was never let past the budget by a tap. */
    @Test
    fun anUpdateMayPassTheBudget() {
        val p = phone(rec("done", 40 * mb).tapped())
        p.app.budgetMb = 50
        p.app.cost = LoopApp.Cost(adds = 40 * mb, replaces = 40 * mb)
        assertTrue(p.loop.began(p.area(), p.asks.tap("a")))
        p.app.came = 30 * mb
        p.clock += 5_000
        assertFalse(p.loop.overBudget("a"))
        assertFalse(p.loop.overBudget("b"))
    }

    /** Edge blocks alone are no fault: the area is finished without them. */
    @Test
    fun edgesLeaveAnAreaDone() {
        assertEquals("done", phone(rec("partial")).pass(Reconciler.Reason.DONE, edges = 4, fetched = 1)!!.state)
    }

    @Test
    fun theVersionsOfASourceThatChangedMeanwhileAreNotClaimed() {
        val p = phone(rec())
        val a = p.area()
        val t = p.asks.tap("a")
        p.loop.began(a, t)
        p.app.changes++
        p.app.version = "v2"
        p.loop.ended(a, Reconciler.Ended(Reconciler.Reason.DONE, t, 0, 0, 9, 0, 9, false, null))
        assertEquals("v0", p.book.one().versions["home"]!!["osm"])
    }

    @Test
    fun anUpdateCutShortLeavesTheAreaDone() {
        for (end in Reconciler.Reason.entries) for (left in listOf(3, 0)) {
            if (left == 0 && (end == Reconciler.Reason.DONE || end == Reconciler.Reason.BUDGET)) continue // it is whole
            val r = phone(rec()).pass(end, left = left, tap = true, fetched = 2, why = "why")!!
            assertEquals("done", r.state, "$end")
            assertEquals("v0", r.versions["home"]!!["osm"], "$end")
        }
    }

    /**
     * T572b's rule: that tiles of an older app may go into blocks is on the disk before any does, whatever began the pass. Where the disk does not
     * take it nothing begins; the tap stays, as it was thrown and not refused, and the row says why.
     */
    @Test
    fun aPassWhoseMarkIsNotSavedDoesNotBegin() {
        for (state in listOf("done", "partial")) for (tap in listOf(true, false)) {
            val what = "$state, tap $tap"
            val p = phone(rec(state))
            val t = if (tap) p.asks.tap("a") else null
            p.book.disk = false
            assertEquals(START_NOT_SAVED, assertFailsWith<IllegalStateException>(what) { p.loop.began(p.area(), t) }.message)
            assertEquals(false to 0, p.book.one().moved to p.app.began.size, what)
            assertEquals(if (state == "done" && !tap) null else START_NOT_SAVED, p.book.one().error, what)
            p.book.disk = true
            assertTrue(p.loop.began(p.area(), t), what)
            assertEquals(listOf("a"), p.app.marks, "$what: before a tile of it changes")
            assertEquals(true to null, p.book.one().let { it.moved to it.error }, what)
        }
        // A new area, and one made in blocks, have no such tiles.
        for (r in listOf(rec("pending"), rec("done").copy(blocksOnly = true))) phone(r).let { p ->
            assertTrue(p.loop.began(p.area(), p.asks.tap("a")))
            assertEquals(false to 0, p.book.one().moved to p.book.marks.size)
        }
    }

    /** The automatic refresh writes nothing but its whole end. */
    @Test
    fun anAutomaticRefreshCutShortWritesNothing() {
        for (end in Reconciler.Reason.entries) {
            val p = phone(rec().copy(blocksOnly = true))
            val before = p.book.one()
            assertEquals(before, p.pass(end, left = 3, fetched = 2, failed = 1, why = "why"), "$end")
            assertEquals(0, p.book.writes.size, "$end")
            assertEquals(listOf(Reconciler.Cause.REFRESH), p.app.began)
            assertEquals(true, p.app.ended.single().second)
        }
        val p = phone(rec())
        assertEquals("v1", p.pass(Reconciler.Reason.DONE)!!.versions["home"]!!["osm"])
        assertNull(p.book.one().downloadMs, "no download of the user's")
    }

    @Test
    fun aPassThatLookedAtEveryBlockLetsTheBlocksSpeak() {
        val p = phone(rec())
        assertTrue(p.pass(Reconciler.Reason.DONE, left = 3)!!.byBlocks)
        assertFalse(phone(rec()).pass(Reconciler.Reason.NETWORK, left = 3)!!.byBlocks)
        assertFalse(phone(rec()).pass(Reconciler.Reason.DONE, left = 3, silent = true)!!.byBlocks, "it asked nobody")
    }

    /** A new area that does not fit when its turn comes stays on the list and says why; a tap tries again, and so does another budget. */
    @Test
    fun aNewAreaThatDoesNotFitStaysWithItsReason() {
        val p = phone(rec("pending"))
        p.app.cost = LoopApp.Cost(2048 * mb)
        repeat(2) {
            assertNull(p.pass(Reconciler.Reason.DONE, tap = true))
            val r = p.book.all.single()
            assertEquals(listOf<Any?>("partial", AutoResume.STOP_REFUSED, budgetRefusal(r.area, 0L, 2048 * mb, 0L, 1024)), listOf(r.state, r.autoResume?.stopped, r.error))
            assertNotNull(r.error)
            assertFalse(p.area().resumes)
        }
        assertEquals(emptyList(), p.app.began)
        p.app.budgetMb = 4096
        assertTrue(p.area().resumes)
        p.book.one().let { r ->
            assertTrue(LoopProgress({ null }).begin(r, "home", auto = false, trigger = "user").isNew, "its first run is a download, not an update")
            assertFalse(LoopProgress({ null }).begin(r.copy(downloadMs = 5L), "home", auto = false, trigger = "user").isNew, "it ran")
        }
        assertEquals("done", p.pass(Reconciler.Reason.DONE, tap = true)!!.state)
    }

    @Test
    fun aPassOverTheBudgetSaysSoAndWaitsForAnother() {
        val p = phone(rec("partial", bytes = 100 * mb))
        p.app.cost = LoopApp.Cost(1000 * mb)
        assertNull(p.pass(Reconciler.Reason.DONE))
        p.book.one().let { assertEquals("partial" to AutoResume.STOP_REFUSED, it.state to it.autoResume?.stopped); assertTrue("over its 1 GB" in it.error!!, it.error) }
        assertFalse(p.area().resumes)
        p.app.budgetMb = 4096
        assertTrue(p.area().resumes)
        assertEquals("done", p.pass(Reconciler.Reason.DONE)!!.state)
        // The automatic refresh leaves no word behind.
        val q = phone(rec(bytes = 1000 * mb))
        q.app.cost = LoopApp.Cost(500 * mb, replaces = 100 * mb)
        assertNull(q.pass(Reconciler.Reason.DONE))
        assertEquals(0, q.book.writes.size)
        // What it replaces goes, and so it fits.
        q.app.cost = LoopApp.Cost(500 * mb, replaces = 500 * mb)
        assertNotNull(q.pass(Reconciler.Reason.DONE))
    }

    /** Added detail that does not fit leaves the area finished at the detail it holds, and Start is there again. */
    @Test
    fun aRefusedRaiseIsLeftForLater() {
        val p = phone(rec("partial", bytes = 100 * mb).copy(raise = raise))
        p.app.cost = LoopApp.Cost(2048 * mb)
        assertNull(p.pass(Reconciler.Reason.DONE, tap = true))
        p.book.one().let { assertEquals(listOf<Any?>("done", true, null), listOf(it.state, it.raise!!.deferred, it.autoResume)); assertNotNull(it.error) }
        assertTrue(p.area().done)
    }

    @Test
    fun anUpdateOfTheElevationAloneSaysSoInItsRefusal() {
        val p = phone(rec(bytes = 1000 * mb))
        p.app.cost = LoopApp.Cost(500 * mb, elevationOnly = true)
        assertNull(p.pass(Reconciler.Reason.DONE, tap = true))
        assertTrue(p.book.one().error!!.startsWith("Updating this area's elevation adds about"), p.book.one().error)
        assertEquals("done", p.book.one().state)
    }

    @Test
    fun anUnpinnedAreaIsPinnedOnceItFits() {
        val p = phone(rec(bytes = 600 * mb).copy(pinned = false))
        p.app.budgetMb = 500
        assertNull(p.pass(Reconciler.Reason.DONE, tap = true), "its own tiles count anew")
        assertFalse(p.book.one().pinned)
        p.app.budgetMb = 700
        assertTrue(p.pass(Reconciler.Reason.NETWORK, left = 1, tap = true)!!.pinned)
    }

    @Test
    fun aTapForgetsWhatStoppedTheLastOne() {
        val p = phone(rec("partial").copy(error = "x", autoResume = AutoResume(failures = 5, stopped = AutoResume.STOP_FAILURES)))
        p.tapped("a")
        p.book.one().let { assertTrue(it.error == null && it.autoResume == null) }
        assertTrue(p.area().resumes)
    }

    @Test
    fun aSpentGrantSaysWhichLimitAndWaitsForATap() {
        for (update in listOf(true, false)) for (tiles in listOf(true, false)) {
            val p = phone(rec(if (update) "done" else "partial"))
            p.app.public = true
            p.tapped("a")
            val t = p.asks.tap("a")
            val a = p.area()
            assertTrue(p.loop.began(a, t))
            if (tiles) repeat(AreaLimit.DIRECT_MAX_TILES.toInt()) { p.asks.take("a", Reconciler.HOST) } else { p.asks.take("a", Reconciler.HOST); p.asks.got("a", Reconciler.HOST, AreaLimit.DIRECT_MAX_BYTES) }
            p.loop.ended(a, Reconciler.Ended(Reconciler.Reason.GRANT, t, 9, 0, 100, 0, 0, false, null))
            val r = p.book.one()
            assertEquals(if (update) "done" else "partial", r.state)
            assertEquals(AutoResume.STOP_CAP, r.autoResume?.stopped)
            val action = if (update) "Update" else "Continue"
            assertEquals(
                "Stopped at ${if (tiles) "3,000 map tiles" else "50 MB"}, the most the public map source allows a download; the tiles fetched so far are kept. $action fetches the rest as a new download.", r.error,
            )
            assertNull(p.asks.of("a"), "the tap is done with")
            assertFalse(p.area().resumes)
        }
    }

    /** T573b: a roads row spends the grant of the tap that brought it: with that spent it waits, and its own tap stays for the next one's. */
    @Test
    fun aRowWhoseTapIsSpentWaitsForTheNext() {
        fun Phone.spend() = repeat(AreaLimit.DIRECT_MAX_TILES.toInt()) { asks.take("a", Reconciler.HOST) }
        fun row() = phone(rec("pending")).also { it.app.public = true; it.asks.tap("area"); it.asks.tap("a", Asks.By.APP, with = "area") }
        // It never had its turn.
        val p = row()
        p.loop.waitForTaps()
        assertEquals("pending", p.book.one().state, "its turn may come")
        p.spend()
        p.loop.waitForTaps()
        assertEquals(listOf<Any?>("partial", WAITS_FOR_TAP, AutoResume.STOP_CAP), p.book.one().let { listOf(it.state, it.error, it.autoResume?.stopped) })
        // Or its pass ended with it.
        val q = row()
        val t = q.asks.of("a")!!
        val area = q.area()
        assertTrue(q.loop.began(area, t))
        q.spend()
        q.loop.ended(area, Reconciler.Ended(Reconciler.Reason.GRANT, t, 9, 0, 100, 0, 0, false, null))
        assertEquals(AutoResume.STOP_CAP, q.book.one().autoResume?.stopped)
        for (x in listOf(p, q)) {
            assertFalse(x.asks.left("a", Reconciler.HOST))
            x.asks.tap("area")
            assertTrue(x.asks.left("a", Reconciler.HOST), "it goes on with the next one")
            assertTrue(x.loop.began(x.area(), x.asks.of("a")))
            assertEquals("downloading" to null, x.book.one().let { it.state to it.autoResume?.stopped })
        }
    }

    /** T573b: Android's refusal of a start in the background is past once a run begins. */
    @Test
    fun aRunThatBeginsForgetsTheRefusedStart() {
        val p = phone(rec("partial").copy(autoResume = AutoResume(failures = 1, runFrom = LoopRecords.DONE + 7, foregroundRefusedAt = 5L)))
        assertTrue(p.loop.began(p.area(), null))
        assertEquals(null to 2, p.book.one().autoResume!!.let { it.foregroundRefusedAt to it.failures })
    }

    @Test
    fun aLostNetworkKeepsTheTapAndCountsNoFailure() {
        for (end in listOf(Reconciler.Reason.NETWORK, Reconciler.Reason.FULL, Reconciler.Reason.PAUSED)) {
            val p = phone(rec("partial"))
            var r = p.pass(end, left = 9, tap = true)!!
            repeat(8) { r = p.pass(end, left = 9)!! }
            assertEquals("partial", r.state)
            assertEquals(0 to null, r.autoResume!!.let { it.failures to it.stopped })
            assertEquals(mapOf(Reconciler.Reason.NETWORK to RESUME_STALLED, Reconciler.Reason.FULL to PHONE_FULL, Reconciler.Reason.PAUSED to RESUME_PAUSED)[end], r.error)
            assertNotNull(p.asks.of("a"))
            assertTrue(p.area().resumes)
        }
    }

    @Test
    fun aDownloadThatKeepsFailingStopsAfterFive() {
        for (update in listOf(false, true)) {
            val p = phone(rec(if (update) "done" else "partial"))
            p.tapped("a")
            val t = p.asks.tap("a")
            fun once(fetched: Int): Areas.Record {
                val a = p.area()
                assertTrue(p.loop.began(a, t))
                p.loop.ended(a, Reconciler.Ended(Reconciler.Reason.FAILING, t, 9, 0, fetched, 4, 0, false, null))
                return p.book.one()
            }
            repeat(4) { assertEquals("4 tiles could not be fetched.", once(0).error) }
            assertNotNull(p.asks.of("a"))
            once(1) // a tile that came begins the count anew
            repeat(4) { assertNull(once(0).autoResume!!.stopped) }
            val r = once(0)
            assertEquals(AutoResume.STOP_FAILURES, r.autoResume!!.stopped)
            assertEquals(if (update) "The update kept failing, so it stopped trying. Update tries again." else RESUME_STOPPED, r.error)
            assertNull(p.asks.of("a"))
            assertFalse(p.area().resumes)
        }
    }

    /** What failed three times is not asked for again by itself: the row says how many, and the area waits for a tap. */
    @Test
    fun anAreaOfWhichOnlyHeldBackBlocksAreLeftWaitsForATap() {
        val p = phone(rec("partial"))
        val r = p.pass(Reconciler.Reason.DONE, left = 0, back = 2, failed = 1, tap = true)!!
        assertEquals("partial" to "1 tile could not be fetched.", r.state to r.error)
        assertFalse(p.area().resumes)
        assertNull(p.asks.of("a"))
        assertEquals(RESUME_STOPPED, phone(rec("partial")).pass(Reconciler.Reason.DONE, left = 0, back = 2)!!.error, "none was asked for this time")
    }

    @Test
    fun aCrashAtTheSameBlockStopsAfterFive() {
        for (update in listOf(false, true)) {
            val book = Book().also { it.all = listOf(rec(if (update) "done" else "partial")) }
            fun start(tiles: Int): Boolean { // a new process, killed within its pass
                val p = Phone(book, "crash-$update")
                if (p.asks.of("a") == null) return false
                p.app.held = if (update) LoopApp.Held(1L, 50, tiles) else LoopApp.Held(1L, tiles, tiles)
                repairedAtStart(book.one(), null)?.let { r -> book.update("a") { r } }
                return p.loop.began(p.area(), p.asks.of("a"))
            }
            Phone(book, "crash-$update").asks.tap("a")
            repeat(4) { assertTrue(start(5)) }
            assertTrue(start(6), "it got further")
            repeat(4) { assertTrue(start(6), "$it") }
            assertFalse(start(6))
            assertEquals(if (update) "The update kept failing, so it stopped trying. Update tries again." else RESUME_STOPPED, book.one().error)
            assertEquals(if (update) "done" else "partial", book.one().state)
            assertEquals(AutoResume.STOP_FAILURES, book.one().autoResume!!.stopped)
        }
    }

    /** A pass that ended, though it wrote nothing of the area, was no crash. */
    @Test
    fun anEndThatIsSeenIsNoCrash() {
        for (end in listOf(Reconciler.Reason.GONE, Reconciler.Reason.UNREADABLE)) {
            val book = Book().also { it.all = listOf(rec("partial")) }
            repeat(2 * ResumeCheck.MAX_FAILURES) {
                val p = Phone(book, "end-$end")
                assertNotNull(p.pass(end, left = null, tap = it == 0), "$end $it")
                assertEquals(0 to null, book.one().autoResume!!.let { a -> a.failures to a.runFrom }, "$end $it")
            }
        }
    }

    /** Counting a large area takes a while; the rows, a tap and a new name do not wait for it. */
    @Test
    fun nothingIsCountedWhileOthersWaitForTheList() {
        for (state in listOf("done", "partial")) for (tap in listOf(true, false)) for (end in Reconciler.Reason.entries) for (left in listOf(0, 3)) {
            val p = phone(rec(state))
            p.pass(end, left = left, tap = tap, fetched = 1)
            assertEquals(0, p.app.countedUnderLock, "$state, tap $tap, $end, left $left")
            if (state == "done" && !tap && (left > 0 || end != Reconciler.Reason.DONE && end != Reconciler.Reason.BUDGET)) assertEquals(0, p.app.counted, "what is not written is not counted: $end")
        }
    }

    /** Two passes of one process at the same place are no crash. */
    @Test
    fun aSecondPassOfTheSameProcessIsNoCrash() {
        val p = phone(rec("partial"))
        repeat(9) { assertTrue(p.loop.began(p.area(), null)) }
        assertEquals(0, p.book.one().autoResume!!.failures)
    }

    @Test
    fun aCancelDuringThePassIsKeptByItsEnd() {
        for (state in listOf("partial", "done")) {
            val p = phone(rec(state))
            val t = p.asks.tap("a")
            val a = p.area()
            p.loop.began(a, t)
            p.loop.setCancelled("a", true)
            p.loop.ended(a, Reconciler.Ended(Reconciler.Reason.CANCELLED, t, 9, 0, 3, 0, 0, false, null))
            p.book.one().let { assertEquals(listOf(if (state == "done") "done" else "cancelled", true, null, null), listOf(it.state, it.cancelled, it.error, it.autoResume)) }
        }
    }

    /** The rest is there while a raise waits, so that Later is not lost at the next refresh. */
    @Test
    fun aRefreshKeepsARaiseLeftForLater() {
        val p = phone(rec().copy(raise = raise.copy(deferred = true)))
        assertEquals(true, p.pass(Reconciler.Reason.DONE, tap = true)!!.raise?.deferred)
        val q = phone(rec("partial").copy(raise = raise))
        assertNull(q.pass(Reconciler.Reason.DONE, tap = true)!!.raise)
    }

    @Test
    fun anUnfinishedAreaOnThePublicHostWaitsForATap() {
        val p = phone(rec("partial").copy(error = "x"))
        p.loop.waitForTaps()
        assertEquals("x", p.book.one().error, "a server is asked without one")
        p.app.public = true
        p.asks.tap("a")
        p.loop.waitForTaps()
        assertEquals("x", p.book.one().error, "it has one")
        p.asks.drop("a")
        p.loop.waitForTaps()
        p.book.one().let {
            assertEquals("Not finished. The public map source is asked only after a tap: Continue fetches the rest.", it.error)
            assertEquals("partial" to AutoResume.STOP_CAP, it.state to it.autoResume?.stopped)
        }
        val n = p.book.writes.size
        p.loop.waitForTaps()
        assertEquals(n, p.book.writes.size)
        // What says another reason keeps it, and so does a finished area.
        for (r in listOf(rec(), rec("partial").copy(cancelled = true, error = "y"), rec("partial").copy(error = "y", autoResume = AutoResume(stopped = AutoResume.STOP_FAILURES)))) {
            val q = phone(r)
            q.app.public = true
            q.loop.waitForTaps()
            assertEquals(r, q.book.one())
        }
    }

    /** The size and the tiles in the record are those of the blocks, during a pass too; an automatic refresh writes nothing before its end. */
    @Test
    fun theRecordsFiguresAreTheStores() {
        val p = phone(rec("pending"))
        p.tapped("a")
        p.asks.tap("a")
        val area = p.area()
        assertTrue(p.loop.began(area, p.asks.of("a"), Reconciler.Cause.TAP))
        fun figures() = p.book.one().let { it.bytes to it.tiles }
        p.app.held = LoopApp.Held(300L, 3, 3)
        p.loop.size("a")
        assertEquals(0L to 0, figures(), "not at every tile")
        p.clock += 2_000
        p.loop.size("a")
        assertEquals(300L to 3, figures())
        p.app.held = LoopApp.Held(900L, 9, 9)
        p.loop.size("a")
        assertEquals(300L to 3, figures())
        p.loop.ended(area, Reconciler.Ended(Reconciler.Reason.DONE, p.asks.of("a"), 0, 0, 6, 0, 0, false, null, false, 0))
        assertEquals(900L to 9, figures())
        p.clock += 60_000
        p.app.held = LoopApp.Held(1L, 1, 1)
        p.loop.size("a")
        assertEquals(900L to 9, figures(), "nothing is under way")
        assertTrue(p.loop.began(p.area(), null, Reconciler.Cause.REFRESH))
        p.clock += 60_000
        p.loop.size("a")
        assertEquals(900L to 9, figures())
    }

    /** T573b: the row of an area that waits for a tap says how many the rest takes, which its blocks know; a build before this one may have stopped it. */
    @Test
    fun whatWaitsForATapGoesByItsBlocks() {
        for (r in listOf(rec("partial"), rec("partial").copy(error = CAP_STOPPED, autoResume = AutoResume(stopped = AutoResume.STOP_CAP)))) {
            val p = phone(r)
            p.app.public = true
            p.loop.waitForTaps()
            assertTrue(p.book.one().byBlocks && !p.area().resumes, "$r")
        }
    }

    /** T573b: what an older app saved in parts: what is left of it waits for a tap as one area, on a server too. */
    @Test
    fun whatAnOlderAppSavedInPartsWaitsForATap() {
        fun older(r: Areas.Record, started: Boolean = false, updating: Boolean = false) =
            Areas.Record.parse(r.json() + ("parts" to mapOf("count" to 3, "saved" to 1, "started" to started, "updating" to updating)))
        for (public in listOf(false, true)) {
            fun after(r: Areas.Record): Pair<Areas.Record, Boolean> {
                val p = phone(r)
                p.app.public = public
                p.loop.waitForTaps()
                return p.book.one() to p.area().resumes
            }
            for (state in listOf("partial", "done")) after(older(rec(state))).let { (r, resumes) ->
                assertEquals(listOf(false, "partial", AutoResume.STOP_CAP, if (public) WAITS_FOR_TAP else null, true), listOf(resumes, r.state, r.autoResume?.stopped, r.error, r.heldInPart))
                assertTrue(r.byBlocks || !public, "the row says how many taps the rest takes")
            }
            assertEquals("Stopped at 50 MB", after(older(rec("partial").copy(error = "Stopped at 50 MB"))).first.error)
            assertEquals(!public, after(older(rec("downloading"), started = true)).second, "one that was under way goes on where it may")
            after(older(rec("partial"), started = true, updating = true)).let { (r, resumes) -> assertEquals(rec() to false, r to resumes) }
        }
        // It keeps its mark while its rest is fetched, and loses it with the last block.
        val p = phone(older(rec("partial")))
        assertEquals(listOf<Any?>("partial", true), p.pass(Reconciler.Reason.NETWORK, left = 3, tap = true, fetched = 5)!!.let { listOf(it.state, it.heldInPart) })
        assertEquals(listOf<Any?>("done", false), p.pass(Reconciler.Reason.DONE, tap = true, fetched = 5)!!.let { listOf(it.state, it.heldInPart) })
    }

    /** Added detail that no tap asks for is left for later: the area is whole at the detail it had. */
    @Test
    fun addedDetailWithoutATapIsLeftForLater() {
        val p = phone(rec("partial").copy(raise = raise))
        p.app.public = true
        p.loop.waitForTaps()
        p.book.one().let { assertEquals(listOf("done", true, null), listOf(it.state, it.raise?.deferred, it.error)) }
    }

    @Test
    fun aRemovedAreaIsOnlyToldOf() {
        val p = phone(rec("partial"))
        val a = p.area()
        p.loop.began(a, null)
        p.book.all = emptyList()
        p.loop.ended(a, Reconciler.Ended(Reconciler.Reason.GONE, null, null, 0, 3, 0, 0, false, null))
        assertEquals(listOf<Pair<Areas.Record?, Boolean>>(null to false), p.app.ended)
    }

    /** T583a: what goes with a pass ends with it, whatever throws while its end is written; as a rule after the record. */
    @Test
    fun whateverThrowsAtTheEndTheAppIsToldOnce() {
        for (where in listOf(null, "count", "write")) {
            val real = Book().also { it.all = listOf(rec("partial")) }
            var writes = true
            val book = object : AreaBook by real {
                override fun update(id: String, by: (Areas.Record) -> Areas.Record): Areas.Record? = if (writes) real.update(id, by) else throw IOException("no room")
            }
            val told = ArrayList<List<Any?>>()
            var counts = true
            val app = object : LoopApp by App(real) {
                override fun held(r: Areas.Record) = if (counts) LoopApp.Held(700L, 7, 7) else throw IOException("no room")
                override fun ended(id: String, r: Areas.Record?, end: Reconciler.Ended, auto: Boolean) { told.add(listOf(id, r?.state, real.one().state, end.reason, end.whole, auto)) }
            }
            val asks = Asks(File(dir, "asks-$where"), now = { 1_000_000L })
            val loop = LoopRecords(book, app, asks) { 1_000_000L }
            val a = loop.list()!!.areas.single()
            assertTrue(loop.began(a, null))
            counts = where != "count"
            writes = where != "write"
            val end = Reconciler.Ended(Reconciler.Reason.DONE, null, 0, 0, 3, 0, 0, false, null)
            if (where == null) {
                loop.ended(a, end)
                assertEquals(listOf(listOf<Any?>("a", "done", "done", Reconciler.Reason.DONE, true, false)), told, "the record, then the job")
            } else {
                assertEquals("no room", assertFailsWith<IOException> { loop.ended(a, end) }.message, where)
                assertEquals(listOf(listOf<Any?>("a", "downloading", "downloading", Reconciler.Reason.FAULT, false, false)), told, "$where: not said to be whole, as the record is not")
            }
        }
    }
}
