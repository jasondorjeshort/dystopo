package io.github.jasondorjeshort.dystopo.app.areas

import io.github.jasondorjeshort.dystopo.app.blocks.BlockGather
import io.github.jasondorjeshort.dystopo.app.online.ConnectFailed
import io.github.jasondorjeshort.dystopo.app.online.DirectSources
import io.github.jasondorjeshort.dystopo.app.online.Fetch
import io.github.jasondorjeshort.dystopo.app.online.HttpReply
import io.github.jasondorjeshort.dystopo.app.online.OnlineFetcher
import io.github.jasondorjeshort.dystopo.app.online.TileCache
import io.github.jasondorjeshort.dystopo.areas.AreaOfInterest
import io.github.jasondorjeshort.dystopo.areas.AreaShape
import io.github.jasondorjeshort.dystopo.areas.Ask
import io.github.jasondorjeshort.dystopo.areas.BlockKey
import io.github.jasondorjeshort.dystopo.areas.BlockLayer
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** T573a: what joins the loop to the app: when it may ask, what a tap does, what the source answers and what the notification reads. A box at Mount Rainier, public. */
internal class LoopPartsTest {
    private val dir: File = Files.createTempDirectory("loop-parts").toFile()
    private val mb = 1024L * 1024L
    private var clock = 10_000_000L

    @AfterTest
    fun cleanup() { dir.deleteRecursively() }

    // ---- When it may ask ----

    private inner class Gate {
        var building = false
        var may = true
        var counted = true
        var known = true
        var asked = 0
        val later = ArrayList<Long>()
        val gate = LoopGate({ building }, { may }, { counted }, { known }, { asked++ }, { later += it }) { clock }
        fun wait(): LoopGate.Wait? { val ok = gate.ready(); return gate.waitsFor.also { assertEquals(ok, it == null) } }
    }

    @Test
    fun theSourceIsAskedNothingBeforeItsTurn() {
        val g = Gate().apply { building = true; may = false; counted = false; known = false }
        assertEquals(LoopGate.Wait.BUILD, g.wait())
        g.building = false
        assertEquals(LoopGate.Wait.NETWORK, g.wait())
        g.may = true
        assertEquals(LoopGate.Wait.COUNT, g.wait())
        assertEquals(0, g.asked)
        assertEquals(emptyList(), g.later, "each of these wakes the loop itself")
        g.counted = true
        assertEquals(LoopGate.Wait.VERSIONS, g.wait())
        assertEquals(1, g.asked)
        g.known = true
        assertNull(g.wait())
    }

    @Test
    fun noPassWhileVersionsAreUnknown() {
        val g = Gate().apply { known = false }
        assertEquals(LoopGate.Wait.VERSIONS, g.wait())
        assertEquals(listOf(60_000L), g.later, "asked again in a minute")
        assertEquals(LoopGate.Wait.VERSIONS, g.wait())
        assertEquals(1, g.asked, "not twice in that minute")
        clock += 60_000
        g.known = true
        assertNull(g.wait())
        assertEquals(2, g.asked)
    }

    @Test
    fun aTapTriesTheNetworkNow() {
        val g = Gate()
        g.wait()
        g.wait()
        assertEquals(1, g.asked)
        g.gate.tapped()
        g.wait()
        assertEquals(2, g.asked)
        clock -= 3_600_000 // the clock put back is no hour's silence
        g.wait()
        assertEquals(3, g.asked)
    }

    @Test
    fun versionsAreKnownOfEachKindOfSource() {
        fun of(server: String, version: () -> HttpReply) = OnlineFetcher(server, TileCache(File(dir, "v${clock++}"), 1 shl 20) { clock }, { version() }, clock = { clock })
        val home = of("http://10.0.2.2:8765") { HttpReply(200, """{"osm": "v1", "dem": "d1"}""".toByteArray()) }
        assertFalse(versionsKnown(home))
        home.checkVersions()
        assertTrue(versionsKnown(home))
        val older = of("http://10.0.2.2:8765") { HttpReply(404, ByteArray(0)) }
        older.checkVersions()
        assertTrue(versionsKnown(older), "it has none to give")
        val away = of("http://10.0.2.2:8765") { throw ConnectFailed("offline") }
        away.checkVersions()
        assertFalse(versionsKnown(away))
        assertTrue(versionsKnown(of(DirectSources.SERVER) { throw ConnectFailed("offline") }), "the phone reads the sources itself")
    }

    // ---- What a tap does ----

    private fun box(maxZoom: Int = 14) = AreaOfInterest(AreaShape.Box(-121.80, 46.83, -121.72, 46.88), 8, maxZoom, demMaxZoom = 11)
    private fun rec(state: String = "done", bytes: Long = 0L) = Areas.Record("a", "Rainier", box(), 5L, state = state, bytes = bytes, versions = if (state == "pending") emptyMap() else mapOf("home" to mapOf("osm" to "v0")))
    private val raise = Areas.Record.Raise(8, 12, 11, deferred = false)

    private inner class Phone(vararg records: Areas.Record) {
        val book = LoopRecordsTest.Book().also { it.all = records.toList() }
        val app = LoopRecordsTest.App(book)
        val asks = Asks(File(dir, "asks-${clock++}.json"), now = { clock })
        var disk = true
        val order = ArrayList<String>()
        val updates = ArrayList<Boolean?>()
        var tapping: () -> Unit = {}
        val taps = LoopTaps(book, app, LoopRecords(book, app, asks) { clock }) { id, by, with, update ->
            tapping()
            updates += update
            order += "tap, the record is ${book.all.firstOrNull { it.id == id }?.state}"
            if (disk) asks.tap(id, by, with)
            disk
        }
    }

    @Test
    fun aNewAreaIsOnTheListBeforeItsTapIsStored() {
        val p = Phone()
        p.taps.start(rec("pending"))
        assertEquals(listOf("tap, the record is pending"), p.order)
        assertNotNull(p.asks.of("a"))
        // T625: a new area's tap is no Update's, whatever lies on its ground; of one that is there the tap is what it says.
        p.taps.start(p.book.one())
        p.taps.start(p.book.one(), update = true)
        assertEquals(listOf(false, null, true), p.updates)
    }

    @Test
    fun aTapIsStoredWhileTheTilesAreCounted() {
        val p = Phone(rec("partial"))
        p.app.cost = LoopApp.Cost(9999 * mb) // what it seems to need while they are
        p.taps.start(p.book.one(), counted = false)
        assertNotNull(p.asks.of("a"))
        assertNull(p.book.one().error)
    }

    @Test
    fun aTapOverTheBudgetIsRefusedBeforeAnythingIsWritten() {
        val new = Phone()
        new.app.cost = LoopApp.Cost(2048 * mb)
        assertFailsWith<AreaDownload.BudgetRefused> { new.taps.start(rec("pending")) }
        assertEquals(emptyList(), new.book.all)
        assertEquals(emptyList(), new.order)
        val old = Phone(rec("partial", bytes = 100 * mb).copy(cancelled = true))
        old.app.cost = LoopApp.Cost(2048 * mb)
        val e = assertFailsWith<AreaDownload.BudgetRefused> { old.taps.start(old.book.one().copy(name = "New")) }
        old.book.one().let { assertEquals(listOf<Any?>("Rainier", "partial", true, e.message, AutoResume.STOP_REFUSED, 1024L), listOf(it.name, it.state, it.cancelled, it.error, it.autoResume?.stopped, it.autoResume?.budgetMb)) }
        assertNull(old.asks.of("a"))
    }

    /** One tap is a grant and no promise: an area of any size begins. What is of use only whole is refused, as it always was. */
    @Test
    fun onlyWhatIsOfUseWholeIsRefusedOverThePublicCap() {
        val over = LoopApp.Cost(1 * mb, mapTiles = 3001)
        fun start(r: Areas.Record, public: Boolean = true) = Phone(r).also { it.app.cost = over; it.app.public = public }.let { p -> p.taps.start(p.book.one()); p }
        assertNotNull(start(rec("partial")).asks.of("a"))
        val roads = rec("pending").copy(area = AreaOfInterest(AreaShape.Box(-121.80, 46.83, -121.72, 46.88), 7, 7))
        for (r in listOf(rec("pending").copy(tripId = "t"), roads, rec().copy(raise = raise))) {
            assertNotNull(start(r, public = false).asks.of("a"))
            val p = Phone(r).also { it.app.cost = over; it.app.public = true }
            val e = assertFailsWith<AreaDownload.CapRefused> { p.taps.start(p.book.one()) }
            assertTrue("3,100 map tiles" in e.message!!, e.message)
            assertEquals(e.message to AutoResume.STOP_CAP, p.book.one().let { it.error to it.autoResume?.stopped })
            assertNull(p.asks.of("a"))
        }
        // T573c: the user's own area begins, also where a trip has joined it; a trip's corridor does not.
        val trips = rec("pending").copy(tripId = "t")
        fun asked(vararg asks: Ask) = Phone(trips).also { it.app.cost = over; it.app.public = true; it.app.asks = asks.toList() }
        assertNotNull(asked(Ask.USER, Ask.trip("t")).let { p -> p.taps.start(p.book.one()); p }.asks.of("a"))
        assertFailsWith<AreaDownload.CapRefused> { asked(Ask.trip("t"), Ask.trip("t2")).let { p -> p.taps.start(p.book.one()) } }
    }

    @Test
    fun aTapThatCannotBeWrittenChangesNothing() {
        for (what in listOf("list", "tap")) for (new in listOf(true, false)) {
            val p = if (new) Phone() else Phone(rec("partial"))
            val before = p.book.all
            if (what == "list") p.book.disk = false else p.disk = false
            assertEquals(PHONE_FULL, assertFailsWith<IllegalStateException> { p.taps.start(rec(if (new) "pending" else "partial").copy(name = "New")) }.message)
            assertEquals(before, p.book.all, what)
            assertNull(p.asks.of("a"))
        }
        val p = Phone(rec()).also { it.book.readable = false }
        assertFailsWith<IllegalStateException> { p.taps.start(rec()) }
        assertNull(p.asks.of("a"))
    }

    /** T575: Continue counts for seconds, and an edit or a Remove may be through by then: the area as it was does not come back beside the new one. */
    @Test
    fun aTapDoesNotBringBackAnAreaThatWasChangedMeanwhile() {
        val b = rec("done").copy(id = "b")
        for (left in listOf(listOf(b), emptyList())) {
            val counting = Phone(rec("partial"))
            counting.app.counting = { counting.book.all = left }
            assertFailsWith<IllegalStateException> { counting.taps.start(counting.book.one()) }
            assertEquals(left, counting.book.all, "while it is counted")
            assertEquals(emptyList(), counting.asks.all)
            val storing = Phone(rec("partial"))
            storing.disk = false
            storing.tapping = { storing.book.all = left }
            assertFailsWith<IllegalStateException> { storing.taps.start(storing.book.one()) }
            assertEquals(left, storing.book.all, "the tap could not be stored")
        }
        val gone = Phone() // removed before the tap read the list
        assertEquals(LoopTaps.CHANGED, assertFailsWith<IllegalStateException> { gone.taps.start(rec("partial"), there = true) }.message)
        assertEquals(listOf(0, 0), listOf(gone.book.all.size, gone.asks.all.size))
    }

    /** T576: another tap, or a trip, put the area there while this one was counted: it goes on with that record, which may hold tiles, and does not write over it as new. */
    @Test
    fun aTapGoesOnWithARecordThatCameMeanwhile() {
        fun made(all: List<Areas.Record>) = askedRecord(recordFor(all, box()), box(), "Rainier", "home", 7L)
        val came = askedRecord(null, box(), "Trip", "home", 5L, tripId = "t").copy(state = "partial", bytes = 9 * mb, madeInBlocks = false)
        for (other in listOf(came, came.copy(id = "an earlier release's"))) {
            val p = Phone()
            p.app.counting = { p.book.all = listOf(other) }
            val r = p.taps.start(made(emptyList()), made = ::made)
            assertEquals(listOf<Any?>(other.id, 5L, 9 * mb, "t", false), p.book.one().let { listOf(it.id, it.createdAt, it.bytes, it.tripId, it.madeInBlocks) })
            assertEquals(other.id, r.id)
            assertNotNull(p.asks.of(other.id))
            val full = Phone()
            full.disk = false
            full.app.counting = { full.book.all = listOf(other) }
            assertFailsWith<IllegalStateException> { full.taps.start(made(emptyList()), made = ::made) }
            assertEquals(listOf(other), full.book.all, "a tap that is not stored leaves it as it was")
        }
    }

    @Test
    fun whatIsAskedForKeepsWhatItHolds() {
        val new = askedRecord(null, box(), "Rainier", "home", 7L, tripId = "t", contours = true)
        assertEquals(listOf<Any?>("pending", 7L, "t", true, "home", true), listOf(new.state, new.createdAt, new.tripId, new.contours, new.source, AreaDownload.neverStarted(new)))
        val old = rec(bytes = 5).copy(area = box().withName("Rainier"), contours = true, tripId = "t", tiles = 9, blocksOnly = true, off = true)
        val update = askedRecord(old, box(), "Rainier", "work", 7L)
        assertEquals(old, update, "an update leaves the area as it is")
        assertFalse(askedRecord(old.copy(blocksOnly = false), box(), "Rainier", "home", 7L).moved, "that is on the disk first, when its pass begins")
        for ((from, to) in listOf("failed" to "partial", "partial" to "partial", "cancelled" to "cancelled")) assertEquals(to, askedRecord(rec(from), box(), "Rainier", "home", 7L).state, "a cancel is taken back by the loop")
        val later = askedRecord(rec().copy(raise = raise.copy(deferred = true)), box(), "Rainier", "home", 7L)
        assertEquals("partial" to false, later.state to later.raise!!.deferred)
    }

    @Test
    fun tapsWaitInTheirOrder() {
        val taps = listOf("a", "b", "c", "d").map { Asks.Tap(it, 1L) }
        assertEquals(listOf("a", "d"), waitingTaps(taps, "b") { it != "c" })
    }

    // ---- What the source answers ----

    private val png = byteArrayOf(0x89.toByte(), 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a, 1, 2, 3, 0, 0, 0, 0, 0x49, 0x45, 0x4e, 0x44, 0xae.toByte(), 0x42, 0x60, 0x82.toByte())
    private val map = byteArrayOf(0x1a, 2, 8, 1)
    private fun tile(layer: BlockLayer, copy: String, z: Int = 12) = BlockGather.Tile(BlockKey(layer, 11, 331, 721), copy, z, 662, 1442)

    private inner class Net(vararg servers: String, private val reply: (String) -> HttpReply) {
        val cache = TileCache(File(dir, "net-${clock++}"), 1 shl 20) { clock }
        val calls = ArrayList<String>()
        val fetcher = OnlineFetcher(servers.toList(), cache, { url -> calls += url; reply(url) }, clock = { clock })
        val told = ArrayList<Fetch>()
        val dropped = ArrayList<String>()
        val source = OnlineSource(fetcher, { true }, drop = { route, path -> dropped += "$route/$path"; cache.remove("${fetcher.sourceList.first().prefix(route)}/$path") }, told = { _, f -> told += f })
        fun get(layer: BlockLayer) = source.get(tile(layer, source.copyOf(layer)))
    }

    /** What the public map host says no with is an answer about the tile; what it says when it is busy or away is none. */
    @Test
    fun aRefusalOfThePublicHostIsKnownFromAnOutage() {
        for ((status, said) in listOf(400 to true, 401 to true, 403 to true, 500 to true, 408 to false, 429 to false, 502 to false, 503 to false, 504 to false)) {
            val n = Net(DirectSources.SERVER) { HttpReply(status, ByteArray(0)) }
            assertTrue(n.source.public)
            assertEquals(said, assertIs<Fetch.Unavailable>(n.get(BlockLayer.MAP)).reached, "HTTP $status")
        }
        // Its index could not be read, or the phone has no network: nobody was asked for the tile.
        for (e in listOf(java.io.IOException("the index of tiles: HTTP 403"), ConnectFailed("no network"))) {
            assertFalse(assertIs<Fetch.Unavailable>(Net(DirectSources.SERVER) { throw e }.get(BlockLayer.MAP)).reached)
        }
        assertIs<Fetch.Missing>(Net("http://10.0.2.2:8765") { HttpReply(404, ByteArray(0)) }.get(BlockLayer.MAP))
    }

    @Test
    fun aCachedAnswerThatIsNoTileIsFetchedAgain() {
        val n = Net("http://10.0.2.2:8765") { HttpReply(200, map) }
        n.cache.put("${n.source.copyOf(BlockLayer.MAP)}/12/662/1442.pbf", "<html>".toByteArray())
        assertContentEquals(map, assertIs<Fetch.Hit>(n.get(BlockLayer.MAP)).bytes)
        assertEquals(listOf("osm/12/662/1442.pbf"), n.dropped)
        assertEquals(1, n.told.size)
    }

    @Test
    fun anElevationTileOfACoarserViewIsRenderedAgain() {
        var coarse = true
        val n = Net(DirectSources.SERVER) { HttpReply(200, png) }
        val s = OnlineSource(n.fetcher, { true }, drop = { _, _ -> }, coarse = { _, _, _ -> coarse.also { coarse = false } }, deepest = 14)
        assertIs<Fetch.Hit>(s.get(tile(BlockLayer.ELEVATION, s.copyOf(BlockLayer.ELEVATION))))
        assertEquals(2, n.calls.count { "/dem/" in it })
        assertEquals(14, s.elevationDeepest)
    }

    @Test
    fun aPhoneNearbyIsAskedForABlockUntilItSaysNo() {
        val n = Net("http://10.0.2.2:8765", "peer://10.0.2.3:8765") { url -> if ("10.0.2.3" !in url || url.endsWith("/1442.pbf")) HttpReply(404, ByteArray(0)) else HttpReply(200, map) }
        val p = n.source.peers.single()
        val t = tile(BlockLayer.MAP, p.copyOf(BlockLayer.MAP))
        val got = ArrayList<Fetch>()
        p.fetch(listOf(t.copy(y = 1443), t, t.copy(y = 1441))) { _, f -> got.add(f) }
        assertEquals(2, got.size, "the third is not asked for")
        assertIs<Fetch.Hit>(got[0])
        assertFalse(assertIs<Fetch.Unavailable>(got[1]).reached)
        assertEquals(1, n.told.size, "what it does not have is no failure")
        assertTrue(n.calls.all { "10.0.2.3" in it })
    }

    /** T586: on a phone with no map source of its own the phone nearby is the first one asked: what it lacks is not on it, and may well exist. */
    @Test
    fun whatAPhoneNearbyLacksIsNeverSaidToBeNone() {
        val n = Net("peer://10.0.2.3:8765") { HttpReply(404, ByteArray(0)) }
        for (layer in BlockLayer.entries) assertFalse(assertIs<Fetch.Unavailable>(n.get(layer)).reached)
        assertEquals(emptyList(), n.source.peers)
    }

    // ---- What the notification reads ----

    private var stands: AreaStanding? = null
    private var asked = 0
    private var slow = 0L
    private fun standing(tiles: Long, done: Long) = AreaStanding(1, 1, 1, 0, 0, tiles, done, done, emptySet(), true, saved = done.toDouble() / tiles)
    private val progress = LoopProgress({ asked++; clock += slow; stands }) { clock }
    private val hit = Fetch.Hit(ByteArray(100), cached = false)
    private val a = tile(BlockLayer.MAP, "home/osm")

    @Test
    fun anUpdateBeginsWhereItsBlocksAre() {
        stands = standing(1000, 970)
        val j = progress.begin(rec(), "home", auto = false, trigger = "user")
        assertEquals(listOf<Any?>("tiles", 1000, 970, "done", false), listOf(j.state, j.planned.get(), j.done.get(), j.stateBefore, j.isNew))
        assertEquals(97.0, j.json()["percent"])
        assertEquals(0.97, j.standing?.saved, "T618")
        assertTrue(progress.begin(rec("pending"), "home", auto = false, trigger = "user").isNew)
    }

    @Test
    fun theTilesOfTheAreaAreCountedNowAndThen() {
        stands = standing(1000, 0)
        val j = progress.begin(rec(), DirectSources.SERVER, auto = true, trigger = "refresh")
        stands = standing(1000, 5)
        repeat(50) { progress.told(j, a, hit) }
        assertEquals(1, asked)
        assertEquals(listOf<Any>(50, 5000L, 5000L, 5000L), listOf(j.fetched.get(), j.bytes.get(), j.vectorBytes.get(), j.countedBytes.get()))
        clock += 1000
        slow = 400
        progress.told(j, a, hit)
        assertEquals(2 to 5, asked to j.done.get())
        assertEquals(0.005, j.standing?.saved, "T618: it goes on with them")
        clock += 7000
        progress.told(j, a, hit)
        assertEquals(2, asked, "a large area is counted in a twentieth of the time")
        clock += 1000
        progress.told(j, a, hit)
        assertEquals(3, asked)
    }

    @Test
    fun theEndOfAPassIsTheEndOfItsJob() {
        fun end(reason: Reconciler.Reason, left: Int, r: Areas.Record? = rec("partial").copy(error = "why")) =
            progress.begin(rec("partial"), "home", auto = false, trigger = "user").also { progress.end(it, r, Reconciler.Ended(reason, null, left, 0, 1, 0, 0, false, "x")) }
        stands = standing(1000, 1000)
        end(Reconciler.Reason.DONE, 0, rec()).let { assertEquals(listOf<Any?>("done", null, false), listOf(it.state, it.error, it.running)); assertEquals(1000L, it.standing?.tilesDone, "T618: its last count") }
        end(Reconciler.Reason.DONE, 3).let { assertEquals("partial" to "why", it.state to it.error) }
        end(Reconciler.Reason.PAUSED, 3).let { assertEquals("partial" to RESUME_PAUSED, it.state to it.pausedBy) }
        end(Reconciler.Reason.NETWORK, 3).let { assertTrue(it.stalledByNetwork && it.state == "partial") }
        end(Reconciler.Reason.GRANT, 3).let { assertTrue(it.capStopped) }
        end(Reconciler.Reason.FULL, 3).let { assertTrue(it.full) }
        end(Reconciler.Reason.BUDGET, 0).let { assertEquals("done", it.state, "T619") }
        end(Reconciler.Reason.BUDGET, 3).let { assertEquals("partial", it.state, "T619") }
        end(Reconciler.Reason.CANCELLED, 3).let { assertTrue(it.cancelled && it.state == "cancelled") }
        assertEquals("cancelled", end(Reconciler.Reason.DONE, 0, null).state, "its area went")
        assertFalse(end(Reconciler.Reason.DONE, 0).handedOn, "that is said once all is written")
    }
}
