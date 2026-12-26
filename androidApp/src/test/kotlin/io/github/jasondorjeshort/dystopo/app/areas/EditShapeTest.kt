package io.github.jasondorjeshort.dystopo.app.areas

import io.github.jasondorjeshort.dystopo.app.areas.OfflineMapList as L
import io.github.jasondorjeshort.dystopo.app.blocks.BlockGather
import io.github.jasondorjeshort.dystopo.app.blocks.BlockStore
import io.github.jasondorjeshort.dystopo.app.online.BothStores
import io.github.jasondorjeshort.dystopo.app.online.Fetch
import io.github.jasondorjeshort.dystopo.app.online.HeldReader
import io.github.jasondorjeshort.dystopo.app.routing.Square
import io.github.jasondorjeshort.dystopo.app.search.WholeBlocks
import io.github.jasondorjeshort.dystopo.areas.AreaAsk
import io.github.jasondorjeshort.dystopo.areas.AreaDetail
import io.github.jasondorjeshort.dystopo.areas.AreaManifest
import io.github.jasondorjeshort.dystopo.areas.AreaOfInterest
import io.github.jasondorjeshort.dystopo.areas.AreaPins
import io.github.jasondorjeshort.dystopo.areas.AreaPoint
import io.github.jasondorjeshort.dystopo.areas.AreaShape
import io.github.jasondorjeshort.dystopo.areas.BlockClock
import io.github.jasondorjeshort.dystopo.areas.BlockKey
import io.github.jasondorjeshort.dystopo.areas.BlockLayer
import io.github.jasondorjeshort.dystopo.areas.BlockName
import io.github.jasondorjeshort.dystopo.areas.BlockSet
import io.github.jasondorjeshort.dystopo.areas.Blocks
import io.github.jasondorjeshort.dystopo.areas.CellKey
import io.github.jasondorjeshort.dystopo.areas.MapSchema
import io.github.jasondorjeshort.dystopo.areas.RefreshAllowance
import io.github.jasondorjeshort.dystopo.boundaries.Countries
import io.github.jasondorjeshort.dystopo.geo.WebMercator
import io.github.jasondorjeshort.dystopo.packs.HeldBlock
import io.github.jasondorjeshort.dystopo.render.ContourUnits
import java.io.File
import java.nio.file.Files
import kotlin.math.abs
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * T575: "Edit shape" as the phone does it, by the real loop, block store, release log and list ([LoopRecords]) in a folder, with a source
 * in memory: what Save shows before is what is fetched and freed after, and nothing that anybody wants is deleted on the way. Mount Rainier, public.
 */
class EditShapeTest {
    private val dir: File = Files.createTempDirectory("edit-shape").toFile()
    private val phones = ArrayList<Phone>()

    @AfterTest
    fun cleanup() {
        phones.forEach { it.store.close() }
        dir.deleteRecursively()
    }

    private object Nothing : HeldReader {
        override fun read(copy: String, z: Int, x: Int, y: Int, ext: String): ByteArray? = null
        override fun has(copy: String, z: Int, x: Int, y: Int, ext: String) = false
        override fun size(copy: String, z: Int, x: Int, y: Int, ext: String): Long? = null
        override fun schema(copy: String, z: Int, x: Int, y: Int, ext: String): MapSchema? = null
        override fun hash(copy: String, z: Int, x: Int, y: Int, ext: String): ByteArray? = null
        override fun mask(copy: String, ext: String, key: CellKey) = 0L
        override fun spans(copy: String, ext: String, z: Int, y: Int, x0: Int, x1: Int, out: SpanList) = Unit
        override fun forEachKey(copies: List<String>, f: (String) -> Unit) = Unit
    }

    /** What an edit said it would do, and what it did. */
    private class Did(val record: Areas.Record, val cost: EditCost, val fetches: Boolean, val requests: List<BlockGather.Tile>, val freed: Long)

    private inner class Phone {
        val at = File(dir, "p${phones.size}").also { it.mkdirs() }
        var clock = BlockClock.WRITTEN_MS + 1_000_000_000L
        val book = LoopRecordsTest.Book()
        val app = LoopRecordsTest.App(book)
        val requests = ArrayList<BlockGather.Tile>()
        var label = ""
        private var savedIds = emptySet<String>()

        val store = BlockStore(File(at, "blocks"), step = { s, f -> if (s.name == "DELETE") watch(f) }, clock = { BlockClock(clock, BlockClock.WRITTEN_MS) })
        val held = BothStores(store, Nothing)
        private val asks = Asks(File(at, "asks.json"), now = { clock })
        private val records = LoopRecords(book, app, asks) { clock }
        private val wanted = WantedBlocks { book.all }
        private val list = object : ReleaseList<List<Areas.Record>> {
            override val lock get() = book.lock
            override fun list() = book.all
            override fun put(list: List<Areas.Record>, beside: List<Areas.Record>?) { book.all = list }
            override fun has(list: List<Areas.Record>, record: String) = list.any { it.id == record }
            override val nextCount get() = book.count + 1
            override fun save() { book.count++; savedIds = book.all.map { it.id }.toSet() }
            override fun saved() = ReleaseList.Saved(savedIds, book.count)
            override val saveBytes = 100L
            override fun wanted(list: List<Areas.Record>) = wanted.most(list)
            override fun outgrown(before: List<Areas.Record>, after: List<Areas.Record>, record: String) = wanted.outgrown(before, after, record)
            override fun wanted(list: List<Areas.Record>, record: String) = wanted.most(list.filter { it.id == record })
        }
        val releases = ReleaseLog(File(at, "releases"), list, now = { clock })
        private val src = object : LoopSource {
            override val public = false
            override fun copyOf(layer: BlockLayer) = "home/${layer.route}@v1"
            override fun ready() = true
            override fun get(t: BlockGather.Tile): Fetch {
                clock += 10
                requests += t
                val text = t.path.padEnd(1_000, '.').toByteArray()
                val b = if (t.key.layer == BlockLayer.ELEVATION) HEAD + text + END else byteArrayOf(0x1a, (text.size and 0x7f or 0x80).toByte(), (text.size ushr 7).toByte()) + text
                return Fetch.Hit(b, cached = false, source = "home", copy = copyOf(t.key.layer), schema = MapSchema.OUTDOORS.takeIf { t.key.layer == BlockLayer.MAP })
            }
        }
        private var queued: Runnable? = null
        val loop = Reconciler(
            store, held, records, releases, asks, BlockLedger(File(at, "ledger")), { src }, dropLoose = {},
            day = object : LoopDay {
                override fun allowance() = RefreshAllowance(false, null, 0)
                override fun reached() = false
                override fun count(bytes: Long) = Unit
            },
            now = { clock }, parallel = 1, execute = { queued = it },
        )

        init { phones += this }

        fun wants(): BlockSet = Blocks.wanted(book.all.mapNotNull(::keptAsk), Blocks.ELEVATION_TOP)

        /** Nothing goes that anybody on the list wants, unless another file of the block has it. */
        private fun watch(f: File) {
            val name = BlockName.parse(f.name)?.takeIf { !it.trunkFile } ?: return
            val key = BlockKey(BlockLayer.entries.first { it.route == f.parentFile!!.parentFile!!.name }, name.z, name.x, name.y)
            val to = wants().depth(key) ?: return
            val best = store.files(key).filter { File(store.root, it.id) != f }.maxOfOrNull { it.copy.depth ?: -1 } ?: -1
            assertTrue(best >= minOf(to, name.depth ?: -1), "$label: $key to z${name.depth} goes, wanted to z$to, and only z$best is left")
        }

        fun rest() {
            loop.wake("test", Reconciler.Waker.JOB)
            while (queued != null) queued!!.also { queued = null }.run()
            clock += 1_000
        }

        fun get(id: String) = book.all.single { it.id == id }

        fun add(area: AreaOfInterest, tripId: String? = null): Areas.Record {
            val r = Areas.Record(area.id, "Area ${book.all.size}", area, 500L + book.all.size, source = "home", tripId = tripId, blocksOnly = true)
            book.put(r)
            savedIds = savedIds + r.id
            assertTrue(loop.tap(r.id))
            rest()
            assertEquals("done", get(r.id).state, "$label: ${get(r.id).error}")
            return get(r.id)
        }

        fun bytes() = store.all().filter { !it.isTrunkFile }.sumOf { it.bytes }

        /** As `Areas.reshape` does it, step by step, on this phone's list; [download] false: Save, and nothing has come yet. */
        fun edit(r: Areas.Record, area: AreaOfInterest, download: Boolean = true): Did {
            val e = AreaEdit(r, area) { loop.lacks(AreaAsk.of(area)) }
            val ask = AreaAsk.of(area)
            val down = if (e.fetches) areaFetch(loop.asked(ask), loop.cost(ask, instead = r.id)) else null
            val gone = list.letsGo(book.all, afterEdit(book.all, r.id, e.record(r, r.name, raise = false)), r.id, ReleaseLog.Kind.SHAPE)
            val cost = EditCost(down, freedBytes(store, gone, afterEdit(book.all, r.id, e.record(r, r.name, raise = false))), gone)
            val before = bytes()
            requests.clear()
            val out = releases.act(ReleaseLog.Kind.SHAPE, r.id, byCaller = true, done = { asks.rename(r.id, area.id) }) { l -> afterEdit(l, r.id, e.record(l.single { it.id == r.id }, r.name, raise = false)) }
            loop.removed(r.id)
            (out as ReleaseLog.Outcome.Done).entry?.let { loop.carry(it) }
            val freed = before - bytes()
            assertTrue(requests.isEmpty(), "$label: nothing is fetched by the freeing")
            if (!download) return Did(get(area.id), cost, e.fetches, emptyList(), freed)
            if (e.fetches) assertTrue(loop.tap(area.id))
            rest()
            return Did(get(area.id), cost, e.fetches, requests.toList(), freed)
        }

        /** Every block that the list wants is here as deep as it wants it, and no other, and none deeper. */
        fun assertHeldIsWanted() {
            val wanted = wants().walk().filter { !it.first.isTrunk }.toMap()
            val here = store.all().filter { !it.isTrunkFile && !it.key.isTrunk }.groupBy { it.key }.mapValues { (_, f) -> f.maxOf { it.copy.depth ?: -1 } }
            assertEquals(wanted.toSortedMap(ORDER), here.toSortedMap(ORDER), label)
        }

        fun assertAsShown(d: Did) {
            assertEquals(d.cost.downloads?.bytes ?: 0L, d.requests.sumOf { AreaManifest.estimate(it.key.layer.route, it.z) }, "$label: downloads")
            assertEquals(d.cost.downloads?.tiles ?: 0L, d.requests.size.toLong(), "$label: tiles")
            assertTrue(abs(d.cost.frees - d.freed) <= maxOf(d.cost.frees, d.freed) / 10, "$label: frees ${d.cost.frees}, and ${d.freed} went")
            assertEquals(d.cost.frees == 0L, d.freed == 0L, "$label: frees")
        }
    }

    private fun ring(x0: Double, y0: Double, x1: Double, y1: Double, cut: Double = 0.0) = listOf(
        p(x0 + cut, y0), p(x1, y0), p(x1, y1 - cut), p(x0, y1),
    )

    private fun p(x: Double, y: Double) = AreaPoint(WebMercator.yToLat(y, 11), WebMercator.xToLon(x, 11))

    private fun poly(x0: Double, y0: Double, x1: Double, y1: Double, d: AreaDetail = AreaDetail.MEDIUM, cut: Double = 0.0) =
        AreaOfInterest(AreaShape.Polygon(listOf(ring(x0, y0, x1, y1, cut))), d.minZoom, d.maxZoom, "Paradise", d.demMaxZoom)

    /** One z11 square, a little inside its edges, so that the margin takes no neighbour. */
    private fun one(d: AreaDetail = AreaDetail.MEDIUM) = poly(330.3, 720.3, 330.7, 720.7, d)

    @Test
    fun anAreaGrownOnOneSideFetchesOnlyTheNewBlocks() {
        val ph = Phone()
        val r = ph.add(one())
        val had = ph.store.all().filter { !it.isTrunkFile }.map { it.key }.toSet()
        val d = ph.edit(r, poly(330.3, 720.3, 331.7, 720.7))
        assertTrue(d.fetches && d.requests.isNotEmpty())
        assertTrue(d.requests.none { it.key in had }, "no block that was there is asked for again")
        assertEquals(0L, d.cost.frees)
        assertTrue(d.cost.line.startsWith("Downloads ") && "frees" !in d.cost.line, d.cost.line)
        assertEquals("done", d.record.state)
        ph.assertAsShown(d)
        ph.assertHeldIsWanted()
    }

    @Test
    fun anAreaShrunkFreesOnlyTheDroppedBlocksAndAsksNobody() {
        val ph = Phone()
        val r = ph.add(poly(330.3, 720.3, 331.7, 720.7))
        val d = ph.edit(r, one())
        assertFalse(d.fetches)
        assertTrue(d.requests.isEmpty() && d.freed > 0)
        assertTrue(d.cost.line.startsWith("Frees "), d.cost.line)
        assertEquals("done", d.record.state, "it lacks nothing")
        ph.assertAsShown(d)
        ph.assertHeldIsWanted()
        assertTrue(BlockKey(BlockLayer.MAP, 11, 331, 720).let { k -> ph.store.files(k).isEmpty() })
    }

    /** An older area beside it that may have loose tiles keeps what its download may have brought, whole cells; one in blocks alone only its blocks. */
    @Test
    fun whatAnOlderNeighbourMayHoldIsNotLetGo() {
        val wanted = WantedBlocks { emptyList() }
        fun rec(a: AreaOfInterest, blocks: Boolean) = Areas.Record(a.id, "Paradise", a, 1, state = "done", blocksOnly = blocks)
        val old = rec(poly(330.3, 720.3, 331.7, 720.7), true)
        val new = rec(one(), true)
        val beside = poly(332.3, 720.3, 332.7, 720.7)
        val k = BlockKey(BlockLayer.MAP, 11, 331, 720)
        fun gone(b: Areas.Record) = wanted.outgrown(listOf(old, b), listOf(new, b), old.id).shallowest(k)
        assertEquals(11, gone(rec(beside, true)))
        assertEquals(wanted.of(rec(beside, false)).depth(k)?.let { if (it >= 14) null else it + 1 } ?: 11, gone(rec(beside, false)))
        assertEquals(gone(rec(beside, false)), gone(rec(beside, true).copy(moved = true)), "its tiles were moved into blocks, whole cells of them")
        assertTrue(wanted.outgrown(listOf(old), listOf(old), old.id).isEmpty)
    }

    /** T576: an edit beside an older area whose tiles were moved into blocks takes none of what that one's whole cells brought. */
    @Test
    fun anEditLeavesWhatAMovedAreaBrought() {
        val ph = Phone()
        val r = ph.add(poly(330.3, 720.3, 331.7, 720.7))
        val b = ph.add(poly(332.3, 720.3, 332.7, 720.7))
        ph.book.update(b.id) { it.copy(moved = true) }
        val k = BlockKey(BlockLayer.MAP, 11, 331, 720)
        val its = WantedBlocks { emptyList() }.of(ph.get(b.id)).depth(k)!!
        fun here() = ph.store.files(k).maxOfOrNull { it.copy.depth ?: -1 } ?: -1
        val had = here()
        ph.assertAsShown(ph.edit(r, one()))
        assertTrue(here() >= minOf(its, had), "it was here to z$had, is to z${here()}, and the moved area may have brought it to z$its")
    }

    @Test
    fun anAreaMovedSaysBothHalves() {
        val ph = Phone()
        val r = ph.add(poly(330.3, 720.3, 331.7, 720.7))
        val d = ph.edit(r, poly(331.3, 720.3, 332.7, 720.7))
        assertTrue(Regex("Downloads .+, frees .+").matches(d.cost.line), d.cost.line)
        ph.assertAsShown(d)
        ph.assertHeldIsWanted()
    }

    @Test
    fun lessDetailFreesTheDeeperLevels() {
        val ph = Phone()
        val r = ph.add(one(AreaDetail.FULL))
        val d = ph.edit(r, one(AreaDetail.LESS))
        assertFalse(d.fetches)
        assertTrue(d.freed > 0)
        assertEquals("done", d.record.state)
        ph.assertAsShown(d)
        ph.assertHeldIsWanted()
        assertEquals(13, ph.store.files(BlockKey(BlockLayer.MAP, 11, 330, 720)).single().copy.depth)
    }

    /** Point 5 of the plan's review: whatever is edited, with a second area and a trip about. */
    @Test
    fun whateverIsEditedWhatIsHeldIsWhatIsWantedAndTheFiguresAreTrue() {
        val rnd = Random(575)
        val details = listOf(AreaDetail.FULL, AreaDetail.MEDIUM, AreaDetail.LESS)
        fun any(): AreaOfInterest {
            val x = 330 + rnd.nextDouble()
            val y = 720 + rnd.nextDouble()
            return poly(x, y, x + 0.1 + rnd.nextDouble(), y + 0.1 + 0.6 * rnd.nextDouble(), details.random(rnd), cut = 0.05 * rnd.nextInt(3) / 3.0)
        }
        repeat(14) { n ->
            val ph = Phone()
            ph.label = "round $n"
            var r = ph.add(any())
            val second = if (n % 2 == 0) ph.add(any()) else null
            val trip = if (n % 3 == 0) ph.add(AreaOfInterest(AreaShape.Corridor(listOf(p(330.2, 720.4), p(330.9, 720.6), p(331.3, 720.5)), 500.0), 8, 14, "Skyline Trail", 13), tripId = "t1") else null
            repeat(2) { m ->
                ph.label = "round $n, edit $m"
                val d = ph.edit(r, any())
                ph.assertAsShown(d)
                ph.assertHeldIsWanted()
                assertEquals("done", d.record.state, ph.label)
                r = d.record
            }
            second?.let { assertEquals(it.area, ph.get(it.id).area) }
            trip?.let { assertEquals("t1", ph.get(it.id).tripId) }
        }
    }

    /** Point 1 of the plan's review: a finished area grown by one block still routes across its old ground before the new block has come. */
    @Test
    fun aGrownAreaRoutesOverItsOldGroundBeforeTheNewBlockIsHere() {
        val ph = Phone()
        val r = ph.add(one())
        fun whole(x: Areas.Record): Set<Square> {
            val c = AreaCopies(x, mapOf("osm" to listOf("home/osm@v1"), "dem" to listOf("home/dem@v1")), ph.held, { AreaPins.cover(x.area) }, { null }, { null }, x.state == "done" || x.heldInPart)
            return WholeBlocks({ k -> HeldBlock.of(k, c.partsOf(k)) }, { 0L }, { listOf(x) }).of(x, wait = true).squares
        }
        val before = whole(r)
        assertTrue(Square(330, 720) in before)
        val d = ph.edit(r, poly(330.3, 720.3, 331.7, 720.7), download = false)
        assertEquals("partial", d.record.state)
        assertTrue(Square(330, 720) in whole(d.record), "the old ground")
        assertFalse(Square(331, 720) in whole(d.record), "the new block has not come")
        assertTrue(whole(ph.edit(d.record, poly(330.3, 720.3, 331.8, 720.7)).record).containsAll(listOf(Square(330, 720), Square(331, 720))))
    }

    @Test
    fun anEditUndoneIsTheAreaItself() {
        val stored = poly(330.3, 720.3, 330.7, 720.7).copy(minZoom = 9, maxZoom = 13, demMaxZoom = 12) // no choice's zooms
        val was = EditForm.of(stored.shape)!!
        assertEquals(stored, editedArea(stored, was, was, null))
        val moved = editedArea(stored, was, EditForm.Ring(ring(330.3, 720.3, 330.8, 720.7)), null)
        assertNotEquals(stored.id, moved.id)
        assertEquals(listOf(9, 13, 12), listOf(moved.minZoom, moved.maxZoom, moved.demMaxZoom), "a detail that was not touched stays")
        val r = Areas.Record(stored.id, "Paradise", stored, 1, state = "done", blocksOnly = true)
        assertFalse(AreaEdit(r, stored) { error("nothing is counted") }.fetches)
        assertFalse(AreaEdit(r, stored) { true }.changed)
        // A box opens as its corners, a circle as itself.
        val box = AreaOfInterest(AreaShape.Box(-121.8, 46.7, -121.7, 46.8), 8, 14, null, 13)
        val corners = EditForm.of(box.shape) as EditForm.Ring
        assertEquals(4, corners.points.size)
        assertEquals(box, editedArea(box, corners, corners, null))
        val circle = AreaOfInterest.around(AreaPoint(46.785, -121.735), 3_000.0, 8, 14)
        val c = EditForm.of(circle.shape) as EditForm.Circle
        assertEquals(3_000.0, c.radiusM)
        assertEquals(circle, editedArea(circle, c, c, null))
        assertNotEquals(circle.id, editedArea(circle, c, c.copy(radiusM = 4_000.0), null).id)
    }

    @Test
    fun anUnfinishedAreaThatOnlyShrinksStaysAsItIs() {
        val r = Areas.Record("a", "Paradise", poly(330.3, 720.3, 331.7, 720.7), 1, state = "partial", cancelled = true, blocksOnly = true)
        val e = AreaEdit(r, one()) { true }
        assertFalse(e.fetches, "Save is no tap")
        assertTrue(e.record(r, r.name, false).let { it.cancelled && it.state == "partial" }, "paused stays paused")
        val more = AreaEdit(r, poly(330.3, 720.3, 332.7, 720.7)) { true }
        assertTrue(more.fetches)
        assertFalse(more.record(r, r.name, false).cancelled, "a Save with something to download is a tap")
    }

    @Test
    fun whatCannotBeEditedSaysWhatToDo() {
        fun why(r: Areas.Record, trips: Boolean = false, roads: Boolean = false, going: Boolean = false, file: Boolean = false) = editRefusal(r, trips, roads, going, file)
        val a = one()
        val r = Areas.Record(a.id, "Paradise", a, 1, state = "done")
        assertNull(why(r))
        assertEquals("This kind of map cannot be edited. Download an area here instead.", why(r.copy(pack = "view-map")))
        assertEquals("This area is being removed. Try again when it is done.", why(r, going = true))
        assertEquals("This row holds a country's roads and has no shape. Remove it, or download an area.", why(r, roads = true))
        assertEquals("This area follows a trip. Change the trip's route or its width instead.", why(r, trips = true))
        val line = a.copy(shape = AreaShape.Corridor(listOf(AreaPoint(46.78, -121.74), AreaPoint(46.80, -121.72)), 500.0))
        assertEquals(EDIT_TRIP, why(r.copy(area = line)))
        val c = Countries.all.first()
        assertEquals("This area is a whole country or state. Remove it, or download a drawn area beside it.", why(r.copy(area = a.copy(shape = AreaShape.Polygon(c.rings.map { AreaOfInterest.openRing(it) }, c.toleranceM)))))
        val two = a.copy(shape = AreaShape.Polygon(listOf(ring(330.1, 720.1, 330.3, 720.3), ring(330.6, 720.6, 330.8, 720.8))))
        assertEquals("This area has more than one outline and cannot be edited here. Remove it, or download a new one.", why(r.copy(area = two)))
        assertEquals("This area's map came as a file, and its shape cannot be changed yet. Download an area here instead.", why(r, file = true))
        assertEquals(io.github.jasondorjeshort.dystopo.areas.NeedsNewerApp.USER_SENTENCE, why(r.copy(opaque = Areas.Record.Opaque(mapOf("id" to a.id), "a newer kind"))))
    }

    /** Point 3 of the plan's review: a refused download is the row's reason and Continue, no failure of the Save. */
    @Test
    fun aRefusedDownloadIsTheRowsReasonAndContinue() {
        for ((why, stop) in listOf(EDIT_NO_SOURCE to AutoResume.STOP_CAP, "$EDIT_SAVED The areas on this phone fill their budget." to AutoResume.STOP_REFUSED)) {
            val r = Areas.Record("a0001", "Paradise", one(), 1, state = "partial", error = why, autoResume = AutoResume(stopped = stop), blocksOnly = true, bytes = 5_000_000)
            val row = L.rows(L.Inputs(records = listOf(r))).single()
            assertEquals(L.PART_SAVED, row.state)
            assertEquals(L.Tone.PLAIN, row.tone)
            assertTrue(L.CONTINUE in row.actions && L.EDIT_SHAPE in row.actions && L.RETRY !in row.actions, "${row.actions}")
            assertTrue(why in row.detail, "${row.detail}")
        }
        val saving = L.rows(L.Inputs(records = listOf(Areas.Record("a0001", "Paradise", one(), 1, state = "done")), lowerings = listOf(Areas.Lowering("a0001", "Paradise", 0)))).single()
        assertEquals("Changing shape", saving.state)
    }

    /** The want of an edited area is the same want, with its new id and shape, after the list is written and read. */
    @Test
    fun theWantTakesTheNewShape() {
        val book = WantBook(Random(9))
        val r = Areas.Record(one().id, "Paradise", one(), 1, state = "done", blocksOnly = true)
        assertTrue(book.sync(listOf(r)))
        val local = book.localIdOf(r.id)
        val area = poly(330.3, 720.3, 331.7, 720.7)
        val n = AreaEdit(r, area) { true }.record(r, "Paradise", false)
        book.rekeyed(r.id, n.id)
        assertTrue(book.sync(listOf(n)))
        val w = book.store.wants.single()
        assertEquals(local, w.id)
        assertNull(w.holding, "what it holds of the new shape its blocks say")
        val back = WantBook().adopt(book.store).single()
        assertEquals(n.id, back.id)
        val (is_, was) = listOf(back.area, area).map { (it.shape as AreaShape.Polygon).rings.single() }
        assertEquals(was.size, is_.size)
        for ((a, b) in is_.zip(was)) assertTrue(abs(a.lat - b.lat) < 1e-6 && abs(a.lon - b.lon) < 1e-6, "$a, $b: a want's shape has 7 decimals")
        assertEquals("partial", back.state)
    }

    @Test
    fun aPointMovesByNeatSteps() {
        val r = ring(330.3, 720.3, 330.7, 720.7)
        assertEquals(200.0, stepM(r, ContourUnits.METERS))
        assertEquals("200 m", stepText(stepM(r, ContourUnits.METERS), ContourUnits.METERS))
        assertEquals("1000 ft", stepText(1000 * 0.3048, ContourUnits.FEET))
        val p = AreaPoint(46.785, -121.735)
        val n = stepPoint(p, PointStep.NORTH, 500.0)!!
        assertTrue(n.lat > p.lat && n.lon == p.lon)
        assertEquals(500.0, io.github.jasondorjeshort.dystopo.geo.Geodesic.distanceM(p.lat, p.lon, n.lat, n.lon), 5.0)
        val e = stepPoint(p, PointStep.EAST, 500.0)!!
        assertEquals(500.0, io.github.jasondorjeshort.dystopo.geo.Geodesic.distanceM(p.lat, p.lon, e.lat, e.lon), 5.0)
        assertNull(stepPoint(AreaPoint(0.0, 179.999), PointStep.EAST, 500.0), "the map ends there")
        assertNull(stepPoint(AreaPoint(85.049, 0.0), PointStep.NORTH, 500.0))
        assertNotNull(stepPoint(AreaPoint(0.0, 179.999), PointStep.WEST, 500.0))
        assertEquals("Point 2 of 5", pointText(1, 5))
    }

    @Test
    fun theHeldSquaresAreRows() {
        fun k(x: Int, y: Int, z: Int = 11) = BlockKey(BlockLayer.MAP, z, x, y)
        val rows = heldRows(listOf(k(331, 720), k(330, 720), k(333, 720), k(330, 721), k(82, 180, 9), BlockKey(BlockLayer.ELEVATION, 13, 1320, 2880)))
        assertEquals(listOf(listOf(11, 720, 330, 331), listOf(11, 720, 333, 333), listOf(11, 721, 330, 330)), rows.map { it.toList() })
        assertTrue(heldRows(emptyList()).isEmpty())
    }

    private companion object {
        val ORDER = compareBy<BlockKey>({ it.layer }, { it.z }, { it.x }, { it.y })
        val HEAD = intArrayOf(0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a).map { it.toByte() }.toByteArray()
        val END = intArrayOf(0, 0, 0, 0, 0x49, 0x45, 0x4e, 0x44, 0xae, 0x42, 0x60, 0x82).map { it.toByte() }.toByteArray()
    }
}
