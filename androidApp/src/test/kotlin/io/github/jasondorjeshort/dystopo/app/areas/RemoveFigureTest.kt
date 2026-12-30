package io.github.jasondorjeshort.dystopo.app.areas

import io.github.jasondorjeshort.dystopo.app.blocks.BlockStore
import io.github.jasondorjeshort.dystopo.areas.AreaDetail
import io.github.jasondorjeshort.dystopo.areas.AreaOfInterest
import io.github.jasondorjeshort.dystopo.areas.AreaPoint
import io.github.jasondorjeshort.dystopo.areas.AreaShape
import io.github.jasondorjeshort.dystopo.areas.BlockContent
import io.github.jasondorjeshort.dystopo.areas.BlockKey
import io.github.jasondorjeshort.dystopo.areas.BlockLayer
import io.github.jasondorjeshort.dystopo.areas.BlockMeta
import io.github.jasondorjeshort.dystopo.areas.BlockOrigin
import io.github.jasondorjeshort.dystopo.areas.BlockPlan
import io.github.jasondorjeshort.dystopo.areas.BlockSet
import io.github.jasondorjeshort.dystopo.areas.BlockTile
import io.github.jasondorjeshort.dystopo.areas.BlockTiles
import io.github.jasondorjeshort.dystopo.areas.Blocks
import io.github.jasondorjeshort.dystopo.areas.MapSchema
import io.github.jasondorjeshort.dystopo.areas.TripCorridor
import io.github.jasondorjeshort.dystopo.geo.WebMercator
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import kotlin.math.abs
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** T576: a phone's block store, list and release log in a folder, as the app wires them; tiles of about a kilobyte. Mount Rainier, public. */
internal class BlockPhone(dir: File) {
    var all: List<Areas.Record> = emptyList()

    /** How the list was read. */
    var state: (List<Areas.Record>) -> ListState = { ListState(it, ready = true, partlyRead = false, unreadable = 0) }
    val store = BlockStore(File(dir, "blocks"))
    val wants = WantedBlocks { state(all).known }
    private var count = 1L
    private var savedIds = emptySet<String>()
    val list = object : ReleaseList<List<Areas.Record>> {
        override val lock = Any()
        override fun list() = state(all).let { s -> s.known?.takeIf { s.mayRelease } }
        override fun put(list: List<Areas.Record>, beside: List<Areas.Record>?) { all = list }
        override fun has(list: List<Areas.Record>, record: String) = list.any { it.id == record }
        override val nextCount get() = count + 1
        override fun save() { count++; savedIds = all.map { it.id }.toSet() }
        override fun saved() = ReleaseList.Saved(savedIds, count).takeIf { state(all).mayRelease }
        override val saveBytes = 100L
        override fun wanted(list: List<Areas.Record>) = wants.most(list)
        override fun wanted(list: List<Areas.Record>, record: String) = wants.most(list.filter { it.id == record })
        override fun outgrown(before: List<Areas.Record>, after: List<Areas.Record>, record: String) = wants.outgrown(before, after, record)
    }
    val releases = ReleaseLog(File(dir, "releases"), list)

    private fun plan(): BlockPlan {
        val asks = all.associate { it.id to keptAsk(it) }
        return BlockPlan(
            Blocks.wanted(asks.values.filterNotNull(), Blocks.ELEVATION_TOP).takeIf { state(all).mayRelease }, count, System.currentTimeMillis(), copies = { emptyList() }, offer = { null },
            ownWanted = { id -> if (id in asks) Blocks.wanted(listOfNotNull(asks[id]), Blocks.ELEVATION_TOP) else null },
        )
    }

    fun asked(vararg r: Areas.Record): BlockSet = Blocks.wanted(r.mapNotNull(::keptAsk), Blocks.ELEVATION_TOP)

    fun save(key: BlockKey, depth: Int, origin: BlockOrigin = BlockOrigin.SOURCE, owner: String? = null) {
        val t = HashMap<Int, BlockTile>()
        BlockTiles.forEach(key, depth) { z, x, y -> t[BlockTiles.index(key, z, x, y)] = BlockTile("$z/$x/$y".padEnd(1_000, '.').toByteArray(), if (key.layer == BlockLayer.MAP) MapSchema.OUTDOORS else MapSchema.UNKNOWN) }
        val meta = BlockMeta.of("s/${key.layer.route}", origin = origin, owner = owner)
        store.commit(BlockContent(key, meta, 10, t))
    }

    /** [r] on the list with every block of [of]. */
    fun add(r: Areas.Record, of: BlockSet = asked(r)): Areas.Record {
        all = all + r
        savedIds = savedIds + r.id
        for ((k, d) in of.walk()) if (!k.isTrunk && store.files(k).none { (it.copy.depth ?: -1) >= d }) {
            val shallower = store.files(k).map { it.id }
            save(k, d)
            store.delete(shallower)
        }
        return r
    }

    fun bytes() = store.all().filter { !it.isTrunkFile }.sumOf { it.bytes }
    fun depths(): Map<BlockKey, Int?> = store.all().filter { !it.isTrunkFile }.associate { it.key to it.copy.depth }

    fun carry(e: ReleaseLog.Entry) = releases.finish(e) { freeNamed(store, it, ::plan, list.lock) }

    /** The bytes that the Remove of [r] freed. */
    fun remove(r: Areas.Record, kind: ReleaseLog.Kind = ReleaseLog.Kind.REMOVE): Long {
        val before = bytes()
        val out = releases.act(kind, r.id, byCaller = true) { l -> l.filter { it.id != r.id } }
        (out as ReleaseLog.Outcome.Done).entry?.let(::carry)
        return before - bytes()
    }

    /** What the list asks for is here, as deep as it asks. */
    fun assertNothingLost(what: String) {
        val here = depths()
        for ((k, d) in asked(*all.toTypedArray()).walk()) if (!k.isTrunk) assertTrue((here[k] ?: -1) >= d, "$what: $k is here to z${here[k]}, asked for to z$d")
    }

    companion object {
        /** An outline from [x0], [y0] to [x1], [y1], in squares of zoom 11. */
        fun rec(id: String, x0: Double, y0: Double, x1: Double, y1: Double, d: AreaDetail = AreaDetail.MEDIUM, blocksOnly: Boolean = true, tripId: String? = null): Areas.Record {
            fun p(x: Double, y: Double) = AreaPoint(WebMercator.yToLat(y, 11), WebMercator.xToLon(x, 11))
            val a = AreaOfInterest(AreaShape.Polygon(listOf(listOf(p(x0, y0), p(x1, y0), p(x1, y1), p(x0, y1)))), d.minZoom, d.maxZoom, "Paradise", d.demMaxZoom)
            return Areas.Record(id, "Paradise", a, 1, state = "done", source = "s", tripId = tripId, blocksOnly = blocksOnly, madeInBlocks = blocksOnly)
        }
    }
}

/** T576: the figure that Remove shows before it is what goes, and what it says stays is what is left of the area. */
class RemoveFigureTest {
    private val dir: File = Files.createTempDirectory("remove-figure").toFile()
    private val phones = ArrayList<BlockPhone>()

    @AfterTest
    fun cleanup() {
        phones.forEach { it.store.close() }
        dir.deleteRecursively()
    }

    private fun phone() = BlockPhone(File(dir, "p${phones.size}").also { it.mkdirs() }).also { phones += it }
    private fun rec(id: String, x0: Double, y0: Double, x1: Double, y1: Double, d: AreaDetail = AreaDetail.MEDIUM, blocksOnly: Boolean = true, tripId: String? = null) = BlockPhone.rec(id, x0, y0, x1, y1, d, blocksOnly, tripId)

    private fun BlockPhone.figure(r: Areas.Record) = blocksAtRemove(store, list, r)

    /** What [r] is on the phone for: the blocks that it asks for; of an older one all that its whole cells may have brought. */
    private fun BlockPhone.its(r: Areas.Record) = if (r.madeInBlocks && r.blocksOnly && !r.moved) asked(r) else wants.most(listOf(r))

    /** The bytes of the blocks of [r] ([its]), as deep as it has them. */
    private fun BlockPhone.bytesOf(r: Areas.Record) = its(r).let { w -> store.all().filter { !it.isTrunkFile }.sumOf { h -> w.depth(h.key)?.let { store.bytesOf(h, to = it) } ?: 0L } }

    /** The figure, then the act: they are the same but for the few bytes of index of a file written anew. */
    private fun BlockPhone.removed(r: Areas.Record, what: String, kind: ReleaseLog.Kind = ReleaseLog.Kind.REMOVE): RemoveFigure {
        val f = figure(r)
        val freed = remove(r, kind)
        assertTrue(abs(f.frees - freed) <= freed / 50, "$what: it says ${f.frees}, and $freed went")
        assertEquals(f.frees == 0L, freed == 0L, what)
        assertNothingLost(what)
        val left = bytesOf(r)
        val stays = f.shared + f.beside + f.ofFile
        assertTrue(abs(stays - left) <= left / 50, "$what: it says that $stays stay, and $left are left")
        val others = asked(*all.toTypedArray())
        val used = its(r).let { w -> store.all().filter { !it.isTrunkFile }.sumOf { h -> val d = w.depth(h.key); val o = others.depth(h.key); if (d == null || o == null) 0L else store.bytesOf(h, to = minOf(d, o)) } }
        assertTrue(abs(f.shared - used) <= left / 50, "$what: it says that others use ${f.shared}, and they ask for $used")
        return f
    }

    @Test
    fun anAreaAloneFreesAllOfIt() {
        val ph = phone()
        val r = ph.add(rec("a", 330.3, 720.3, 331.7, 720.7))
        val f = ph.removed(r, "alone")
        assertTrue(f.frees > 0L)
        assertEquals(0L, f.shared)
        assertEquals(0L, ph.bytes())
    }

    @Test
    fun whatAnotherAreaUsesStays() {
        val ph = phone()
        val r = ph.add(rec("a", 330.3, 720.3, 331.7, 720.7))
        ph.add(rec("b", 331.3, 720.3, 332.7, 720.7))
        val f = ph.removed(r, "beside another")
        assertTrue(f.frees > 0L && f.shared > 0L, f.line)
    }

    /** Detail deeper than the other area asks for goes by its levels. */
    @Test
    fun theLevelsThatOnlyItHasGo() {
        val ph = phone()
        val r = ph.add(rec("a", 330.3, 720.3, 331.7, 720.7, AreaDetail.FULL))
        ph.add(rec("b", 330.3, 720.3, 331.7, 720.7, AreaDetail.LESS))
        val f = ph.removed(r, "deeper than the other")
        assertTrue(f.frees > f.shared && f.shared > 0L, f.line)
    }

    @Test
    fun anAreaInsideAnotherFreesNothing() {
        val ph = phone()
        ph.add(rec("b", 329.3, 719.3, 332.7, 721.7))
        val f = ph.removed(ph.add(rec("a", 330.4, 720.4, 330.6, 720.6)), "inside")
        assertEquals(0L, f.frees)
        assertTrue(f.shared > 0L)
        assertTrue(f.line.startsWith("Frees nothing. ") && f.line.endsWith(" stays: other saved areas use it."), f.line)
    }

    /** What an older download brought beyond what the area asks for now goes with it, and is in its figure. */
    @Test
    fun anOlderAreasWholeCellsAreInItsFigure() {
        val ph = phone()
        val old = rec("a", 330.3, 720.3, 330.7, 720.7, blocksOnly = false)
        ph.add(old, ph.wants.most(listOf(old)))
        assertTrue(ph.depths().keys.any { ph.asked(old).depth(it) == null }, "it holds more than it asks for")
        val f = ph.removed(old, "an older area")
        assertEquals(0L, ph.bytes())
        assertEquals(0L, f.shared)
    }

    @Test
    fun aTripsCorridorKeepsWhatItUses() {
        val ph = phone()
        val r = ph.add(rec("a", 330.3, 720.3, 331.7, 720.7))
        ph.add(rec("t", 331.3, 720.45, 331.6, 720.55, tripId = "t1"))
        val f = ph.removed(r, "with a trip's corridor")
        assertTrue(f.frees > 0L && f.shared > 0L, f.line)
    }

    /** What stays only because an older area beside it may have brought it is not said to be used by that one; it goes with it. */
    @Test
    fun whatAnOlderNeighbourMayHaveBroughtIsSaidApart() {
        for (old in listOf(rec("b", 332.3, 720.3, 332.7, 720.7, blocksOnly = false), rec("b", 332.3, 720.3, 332.7, 720.7).copy(moved = true))) {
            val ph = phone()
            val r = ph.add(rec("a", 330.3, 720.3, 331.7, 720.7))
            ph.add(old)
            val f = ph.removed(r, "beside an older one, moved ${old.moved}")
            assertTrue(f.beside > 0L, f.line)
            ph.remove(old)
            assertEquals(0L, ph.bytes(), "it goes with the older one")
        }
    }

    /** An older area, its tiles moved into blocks or not, beside a new one: what only its whole cells brought goes with it and is in its figure, for the new one asks for none of it. */
    @Test
    fun anOlderAreaLeavesNothingBesideANewOne() {
        for (moved in listOf(true, false)) for (kind in listOf(ReleaseLog.Kind.REMOVE, ReleaseLog.Kind.TRIP)) {
            val what = "moved $moved, ${kind.key}"
            val ph = phone()
            val old = rec("a", 330.3, 720.3, 330.7, 720.7, AreaDetail.FULL, blocksOnly = moved).copy(moved = moved, madeInBlocks = false)
            ph.add(old, ph.wants.most(listOf(old)))
            val b = ph.add(rec("b", 332.3, 720.3, 332.7, 720.7))
            val asked = ph.asked(b)
            val whole = ph.wants.most(listOf(b))
            assertTrue(ph.depths().keys.any { ph.asked(old).depth(it) == null && asked.depth(it) == null && whole.depth(it) != null }, "$what: some lies in the whole cells of both")
            val f = ph.removed(old, what, kind)
            assertEquals(0L, f.beside, "$what: ${f.line}")
            for ((k, d) in ph.depths()) assertTrue(d != null && d <= (asked.depth(k) ?: -1), "$what: $k is here to z$d, and the new one asks for z${asked.depth(k)}")
        }
    }

    /** Beside one that may have brought them itself (an older one, a new one not whole yet, one of a newer app) the same blocks stay, and the line says so. */
    @Test
    fun whatAnOlderAreaMayShareWithOneThatHoldsWholeCellsStaysAndIsSaid() {
        val b = rec("b", 332.3, 720.3, 332.7, 720.7)
        val beside = listOf(
            "older" to b.copy(blocksOnly = false, madeInBlocks = false), "older, moved" to b.copy(moved = true, madeInBlocks = false),
            "new, not whole" to b.copy(blocksOnly = false, state = "partial"), "a newer app's" to b.copy(blocksOnly = false, madeInBlocks = false, opaque = Areas.Record.Opaque(mapOf("id" to "b"), "newer")),
        )
        for ((who, n) in beside) for (moved in listOf(true, false)) {
            val what = "beside $who, moved $moved"
            val ph = phone()
            val old = rec("a", 330.3, 720.3, 330.7, 720.7, AreaDetail.FULL, blocksOnly = moved).copy(moved = moved, madeInBlocks = false)
            ph.add(old, ph.wants.most(listOf(old)))
            ph.add(n)
            val had = ph.depths()
            val whole = ph.wants.most(listOf(n))
            val f = ph.removed(old, what)
            assertTrue(f.beside > 0L && f.line.endsWith(" stays: it goes when a saved area beside it is removed."), "$what: ${f.line}")
            for ((k, d) in had) whole.depth(k)?.let { assertTrue((ph.depths()[k] ?: -1) >= minOf(it, d!!), "$what: $k was here to z$d, is to z${ph.depths()[k]}, held to z$it") }
        }
    }

    /** An area in blocks alone that does not say who made it may hold whole cells: no other area's Remove takes them. */
    @Test
    fun anAreaThatDoesNotSayWhoMadeItKeepsItsWholeCells() {
        for (kind in listOf(ReleaseLog.Kind.REMOVE, ReleaseLog.Kind.TRIP)) {
            val ph = phone()
            val b = rec("b", 332.3, 720.3, 332.7, 720.7).copy(madeInBlocks = false)
            ph.add(b, ph.wants.most(listOf(b)))
            val had = ph.depths()
            ph.removed(ph.add(rec("a", 330.3, 720.3, 331.7, 720.7, AreaDetail.FULL)), kind.key, kind)
            for ((k, d) in had) assertTrue((ph.depths()[k] ?: -1) >= d!!, "${kind.key}: $k was here to z$d, is to z${ph.depths()[k]}")
        }
    }

    /** While the question is open its figure follows the blocks on the phone, looked at every five seconds and not in between; once it is closed nothing is worked out. */
    @Test
    fun theFigureFollowsTheBlocksWhileTheQuestionIsOpen() = runBlocking {
        var changes = 1L
        var worked = 0
        var looks = 0
        val shown = ArrayList<String>()
        lateinit var open: kotlinx.coroutines.Job
        open = launch {
            followFigure({ changes }, { if (++worked == 2) changes = 3L; "at $changes" }, pause = {
                when (++looks) { 3 -> changes = 2L; 8 -> { changes = 4L; open.cancel() } }
                yield()
            }) { shown += it }
        }
        open.join()
        assertEquals(listOf("at 1", "at 3", "at 3"), shown, "once for a store that rests, again after a change, and again for one that came while it was worked out")
        assertEquals(3, worked)
        assertEquals(8, looks)
        assertEquals(5_000L, FIGURE_PAUSE_MS)
    }

    /** Whose size on the row is counted again after a Remove: every area in blocks alone that may count some of what went, one whose raise waits too. */
    @Test
    fun theNeighboursAreCountedAnew() {
        val ph = phone()
        val a = rec("a", 330.3, 720.3, 331.7, 720.7)
        val b = rec("b", 332.3, 720.3, 332.7, 720.7)
        val waits = b.copy(id = "w", raise = Areas.Record.Raise(8, 14, 13, deferred = true))
        val far = rec("f", 400.3, 720.3, 401.7, 720.7)
        val old = b.copy(id = "o", blocksOnly = false)
        val left = listOf(b, waits, far)
        val gone = ph.list.letsGo(left + a, left, a.id, ReleaseLog.Kind.REMOVE) // as the act writes it down: the overview that the far one asks for too is not in it
        assertEquals(listOf("b", "w"), countedAnew(listOf(b, waits, far, old), gone, ph.wants).map { it.id })
    }

    /** The figure is worked out again when the list changed in what it is made from, and not while a download only counts on. */
    @Test
    fun theFigureIsWorkedOutOnceForAList() {
        val a = rec("a", 330.3, 720.3, 331.7, 720.7)
        val b = rec("b", 331.3, 720.3, 332.7, 720.7).copy(state = "partial", blocksOnly = false)
        val was = figureFrom(listOf(a, b), "a")
        assertEquals(was, figureFrom(listOf(a.copy(), b.copy(bytes = 9, tiles = 7)), "a"))
        val others = listOf(
            listOf(a), listOf(a, b, b.copy(id = "c")), listOf(a, b.copy(state = "done")), listOf(a, b.copy(blocksOnly = true)), listOf(a, b.copy(moved = true)),
            listOf(a, b.copy(area = a.area)), listOf(a, b.copy(raise = Areas.Record.Raise(8, 14, 13, deferred = true))),
        )
        for (l in others) assertTrue(was != figureFrom(l, "a"), "$l")
    }

    /** Beside an area that wants none of it, every block goes that the other does not ask for, at any detail of the two: whole cells keep nothing. */
    @Test
    fun nothingThatOnlyItAskedForStaysBesideAnother() {
        for (mine in DETAILS) for (its in DETAILS) for (kind in listOf(ReleaseLog.Kind.REMOVE, ReleaseLog.Kind.TRIP)) {
            val what = "${mine.key} beside ${its.key}, ${kind.key}"
            val ph = phone()
            val r = ph.add(rec("a", 330.3, 720.3, 331.7, 720.7, mine))
            val b = ph.add(rec("b", 332.3, 720.3, 332.7, 720.7, its))
            val f = ph.removed(r, what, kind)
            assertTrue(f.frees > 0L, what)
            val asked = ph.asked(b)
            for ((k, d) in ph.depths()) assertTrue(d != null && d <= (asked.depth(k) ?: -1), "$what: $k is here to z$d, and the other asks for z${asked.depth(k)}")
        }
    }

    /** A trip deleted while its corridor comes leaves none of the half that came, beside an area whose whole cells reach over it. */
    @Test
    fun aTripCutWhileItCameLeavesNothingOfItsOwn() {
        for (its in DETAILS) for (half in 0..1) {
            val what = "beside ${its.key}, half $half"
            val ph = phone()
            val b = ph.add(rec("b", 330.3, 720.3, 330.7, 720.7, its))
            val t = ph.add(rec("t", 330.5, 720.45, 332.6, 720.55, AreaDetail.FULL, tripId = "t1").copy(state = "partial"), BlockSet.EMPTY)
            for ((k, d) in ph.asked(t).walk().filter { !it.first.isTrunk }.filterIndexed { i, _ -> i % 2 == half }) {
                val here = ph.store.files(k)
                if (here.any { (it.copy.depth ?: -1) >= d }) continue
                val ids = here.map { it.id }
                ph.save(k, d)
                ph.store.delete(ids)
            }
            assertTrue(ph.remove(t, ReleaseLog.Kind.TRIP) > 0L, what)
            ph.assertNothingLost(what)
            val asked = ph.asked(b)
            for ((k, d) in ph.depths()) assertTrue(d != null && d <= (asked.depth(k) ?: -1), "$what: $k is here to z$d, and the area asks for z${asked.depth(k)}")
        }
    }

    /**
     * As it was seen on a phone (T573c): the five kilometre circle, made by this app with the camera over it, so that a view left tiles loose in its whole
     * cells, and a trip across it. Its end leaves what the circle asks for and nothing else, once the corridor was whole and while it came.
     */
    @Test
    fun theTripAcrossTheCircle() {
        val circle = AreaOfInterest.around(AreaPoint(46.853, -121.76), 5_000.0, 8, 15, "Circle")
        val line = TripCorridor.area(listOf(AreaPoint(46.853, -121.80), AreaPoint(46.853, -121.90)), "crow", 1_000.0, "Trip")
        for (share in listOf(1.0, 0.7, 0.4)) {
            val ph = phone()
            val made = askedRecord(null, circle, "Circle", "s", 1L).copy(state = "done", byBlocks = true)
            val asked = ph.asked(made)
            val viewed = BlockLayer.entries.associateWith { l -> ph.wants.takesAtMost(made, l).mapNotNull { (z, all) ->
                val own = asked.tileSets(l, setOf(z))[z]
                var at: Pair<Int, Int>? = null
                all.forEachRow { y, x0, x1 -> for (x in x0..x1) if (own?.contains(x, y) != true) at = x to y }
                at?.let { z to it }
            } }
            assertTrue(viewed.values.all { it.isNotEmpty() }, "$viewed")
            val only = blocksOnlyAfter(made, looseLeft = false) { viewed.any { (l, at) -> val t = ph.wants.mayLieLoose(made, l); at.any { (z, xy) -> t[z]?.contains(xy.first, xy.second) == true } } }
            val a = ph.add(made.copy(blocksOnly = only), asked)
            val alone = ph.depths()
            val t = ph.add(Areas.Record("t", "Trip", line, 1, state = if (share == 1.0) "done" else "partial", source = "s", tripId = "t1", blocksOnly = share == 1.0), BlockSet.EMPTY)
            val its = ph.asked(t).walk().filter { !it.first.isTrunk }.toList()
            for ((k, d) in its.take((its.size * share).toInt())) {
                val here = ph.store.files(k)
                if (here.any { (it.copy.depth ?: -1) >= d }) continue
                val ids = here.map { it.id }
                ph.save(k, d)
                ph.store.delete(ids)
            }
            assertTrue(ph.depths() != alone, "the trip brought something")
            ph.remove(t, ReleaseLog.Kind.TRIP)
            assertEquals(listOf(a), ph.all)
            assertEquals(alone, ph.depths(), "$share of the corridor")
        }
    }

    /** A record's id may differ from its area's, and even be another record's area's: the figure, the act, the row and the unused maps go by the record's. */
    @Test
    fun aRecordGoesByItsOwnId() {
        val ph = phone()
        val r = rec("a", 330.3, 720.3, 331.7, 720.7)
        assertTrue(r.id != r.area.id)
        ph.add(r)
        val b = ph.add(rec(r.area.id, 340.3, 720.3, 341.7, 720.7))
        assertEquals(listOf(b.id, r.id).sorted(), OfflineMapList.rows(OfflineMapList.Inputs(records = ph.all)).mapNotNull { it.recordId }.sorted())
        fun unused() = unusedMaps(ph.store, ph.state(ph.all), ph.wants, open = false)
        assertNull(unused())
        val f = ph.removed(r, "an id of its own")
        assertTrue(f.frees > 0L && f.shared == 0L, f.line)
        assertEquals(listOf(b), ph.all)
        assertNull(unused())
        assertTrue(ph.depths().isNotEmpty())
    }

    /** Whoever stays keeps all that he had and may use: one in blocks, an older one its whole cells, a trip's corridor, a country's roads. */
    @Test
    fun whoeverStaysKeepsWhatHeUses() {
        val roads = rec("r", 330.1, 720.1, 331.9, 720.9).let { it.copy(area = it.area.copy(minZoom = 7, maxZoom = 7, demMaxZoom = null)) }
        val beside = listOf(
            "in blocks" to rec("b", 331.6, 720.3, 332.7, 720.7),
            "older" to rec("b", 332.3, 720.3, 332.7, 720.7, blocksOnly = false),
            "older, moved into blocks" to rec("b", 332.3, 720.3, 332.7, 720.7).copy(moved = true),
            "less detail" to rec("b", 330.2, 720.2, 332.7, 720.8, AreaDetail.LESS),
            "a trip" to rec("b", 331.2, 720.45, 332.6, 720.55, tripId = "t1"),
            "roads" to roads,
        )
        for ((who, b) in beside) for (kind in listOf(ReleaseLog.Kind.REMOVE, ReleaseLog.Kind.TRIP)) {
            val what = "$who, ${kind.key}"
            val ph = phone()
            val uses = if (b.blocksOnly && !b.moved) ph.asked(b) else ph.wants.most(listOf(b))
            ph.add(b, uses)
            for ((k, d) in uses.walk()) if (k.isTrunk) ph.save(k, d) // the overview above the blocks
            val r = ph.add(rec("a", 330.3, 720.3, 331.7, 720.7, AreaDetail.FULL))
            val had = ph.depths()
            ph.removed(r, what, kind)
            val left = ph.depths()
            for ((k, d) in uses.walk()) if (had[k] != null) assertTrue((left[k] ?: -1) >= minOf(d, had[k]!!), "$what: $k was here to z${had[k]}, is to z${left[k]}, used to z$d")
        }
    }

    /**
     * A trip's corridor over a block that an older area beside it brought and that was moved into blocks: the corridor made the file deeper, and its end
     * takes back no more than that. What the older one had may be the only copy there is.
     */
    @Test
    fun aTripsEndLeavesWhatAMovedAreaBrought() {
        val ph = phone()
        val old = rec("b", 332.3, 720.3, 332.7, 720.7, AreaDetail.LESS).copy(moved = true)
        ph.add(old, ph.wants.most(listOf(old)))
        val had = ph.depths()
        val beyond = had.filterKeys { ph.asked(old).depth(it) == null }
        assertTrue(beyond.isNotEmpty(), "it holds more than its outline asks for")
        val t = ph.add(rec("t", 330.5, 720.45, 332.6, 720.55, AreaDetail.FULL, tripId = "t1"))
        assertTrue(beyond.any { (k, d) -> ph.depths().getValue(k)!! > d!! }, "the corridor goes deeper over some of it")
        ph.remove(t, ReleaseLog.Kind.TRIP)
        for ((k, d) in had) assertTrue((ph.depths()[k] ?: -1) >= d!!, "$k was here to z$d, is to z${ph.depths()[k]}")
        ph.remove(old)
        assertTrue(ph.depths().isEmpty(), "and with its own Remove all of it goes")
    }

    /** Where another trip or the user still asks for the corridor, nothing of it goes. */
    @Test
    fun aRecordThatStaysLetsNothingGo() {
        val ph = phone()
        val t = ph.add(rec("t", 330.5, 720.45, 332.6, 720.55, tripId = "t1"))
        ph.add(rec("b", 332.3, 720.3, 332.7, 720.7))
        val had = ph.depths()
        for (kind in listOf(ReleaseLog.Kind.REMOVE, ReleaseLog.Kind.TRIP)) {
            assertTrue(ph.wants.outgrown(ph.all, ph.all, t.id).isEmpty)
            (ph.releases.act(kind, t.id, byCaller = true) { it } as? ReleaseLog.Outcome.Done)?.entry?.let(ph::carry)
            assertEquals(had, ph.depths(), kind.key)
        }
    }

    /** With a list that cannot be read whole no act deletes a block, whichever it is. */
    @Test
    fun aListNotReadLosesNothing() {
        for (kind in listOf(ReleaseLog.Kind.REMOVE, ReleaseLog.Kind.TRIP)) {
            val ph = phone()
            val r = ph.add(rec("a", 330.3, 720.3, 331.7, 720.7))
            ph.add(rec("b", 332.3, 720.3, 332.7, 720.7))
            val had = ph.depths()
            ph.state = { ListState(it, ready = true, partlyRead = false, unreadable = 1) }
            (ph.releases.act(kind, r.id, byCaller = true) { l -> l.filter { it.id != r.id } } as? ReleaseLog.Outcome.Done)?.entry?.let(ph::carry)
            assertEquals(had, ph.depths(), kind.key)
        }
    }

    /** A map file's blocks are the file's: they stay whoever else asks for their ground. */
    @Test
    fun whatAFileBroughtStays() {
        val ph = phone()
        val r = rec("a", 330.3, 720.3, 330.7, 720.7)
        ph.asked(r).walk().filter { !it.first.isTrunk }.forEach { (k, d) -> ph.save(k, d, BlockOrigin.FILE, "file") }
        ph.all = listOf(r, rec("file", 330.3, 720.3, 330.7, 720.7))
        val f = ph.figure(r)
        assertEquals(0L, f.frees)
        assertEquals(ph.bytesOf(r), f.shared + f.ofFile)
        assertTrue(f.ofFile > 0L)
        assertTrue(f.line.endsWith(" stays: it belongs to a map file."), f.line)
    }

    /** Remove still takes the area off the list; its map stays, and the user is told. */
    @Test
    fun aListNotReadFreesNothing() {
        val ph = phone()
        val r = ph.add(rec("a", 330.3, 720.3, 330.7, 720.7))
        for (s in listOf(ListState(ph.all, ready = false, partlyRead = false, unreadable = 0), ListState(ph.all, true, partlyRead = true, unreadable = 0), ListState(ph.all, true, false, unreadable = 1))) {
            ph.state = { s }
            val f = ph.figure(r)
            assertEquals(0L, f.frees)
            assertEquals("The list of saved areas could not be read, so the map stays on the phone.", f.line)
        }
    }

    @Test
    fun theSentences() {
        val mb = 1L shl 20
        assertEquals("Frees 40 MB.", RemoveFigure(40 * mb, 0L, 0L).line)
        assertEquals("Frees 40 MB. 120 MB stays: other saved areas use it.", RemoveFigure(40 * mb, 120 * mb, 0L).line)
        assertEquals("Frees nothing. 120 MB stays: other saved areas use it.", RemoveFigure(0L, 120 * mb, 0L).line)
        assertEquals("Frees nothing. 120 MB stays: it belongs to a map file.", RemoveFigure(0L, 0L, 120 * mb).line)
        assertEquals("Frees 40 MB. 120 MB stays: other saved areas use it. 1.2 GB stays: it belongs to a map file.", RemoveFigure(40 * mb, 120 * mb, 1229 * mb).line)
        assertEquals("Frees 40 MB. 120 MB stays: it goes when a saved area beside it is removed.", RemoveFigure(40 * mb, 0L, 0L, beside = 120 * mb).line)
        assertEquals("Frees nothing. 12 MB stays: it goes when a saved area beside it is removed.", RemoveFigure(0L, 0L, 0L, beside = 12 * mb).line)
        assertEquals("Frees nothing: none of it is on this phone.", RemoveFigure(0L, 0L, 0L).line)
    }
}

private val DETAILS = listOf(AreaDetail.LESS, AreaDetail.MEDIUM, AreaDetail.FULL)

/** T576: Storage's "Maps no saved area uses": counted only when it is sure, and exactly what is counted goes. */
class UnusedMapsTest {
    private val dir: File = Files.createTempDirectory("unused-maps").toFile()
    private val ph = BlockPhone(dir)

    @AfterTest
    fun cleanup() {
        ph.store.close()
        dir.deleteRecursively()
    }

    private fun unused(open: Boolean = false) = unusedMaps(ph.store, ph.state(ph.all), ph.wants, open)
    private val a = BlockPhone.rec("a", 330.3, 720.3, 331.7, 720.7)
    private val b = BlockPhone.rec("b", 331.3, 720.3, 332.7, 720.7)

    /** An older app removed the area and knew nothing of its blocks. */
    private fun dropped(vararg gone: Areas.Record) { ph.all = ph.all.filter { r -> gone.none { it.id == r.id } } }

    private fun free(u: UnusedMaps) = free(u.blocks)
    private fun free(u: BlockSet) = (ph.releases.release(ReleaseLog.Kind.STORAGE, u, byCaller = true) as ReleaseLog.Outcome.Done).entry?.let(ph::carry)

    @Test
    fun whatNoAreaUsesIsCountedAndExactlyThatGoes() {
        ph.add(a)
        ph.add(b)
        assertNull(unused(), "every block is asked for")
        dropped(a)
        val u = unused()!!
        val before = ph.bytes()
        val rest = ph.depths().filterKeys { u.blocks.shallowest(it) == null }
        free(u)
        assertTrue(u.bytes > 0L && abs(before - ph.bytes() - u.bytes) <= u.bytes / 50, "${u.bytes} counted, ${before - ph.bytes()} went")
        ph.assertNothingLost("unused maps removed")
        rest.forEach { (k, d) -> assertEquals(d, ph.depths()[k], "$k was not counted") }
        assertNull(unused(), "nothing is left to remove")
        dropped(b)
        free(unused()!!)
        assertEquals(0L, ph.bytes())
    }

    /** An area saved between the count and the tap keeps all that it asks for. */
    @Test
    fun anAreaSavedMeanwhileKeepsItsBlocks() {
        ph.add(a)
        dropped(a)
        val u = unused()!!
        ph.all = listOf(b)
        val both = ph.asked(b).walk().filter { (k, _) -> !k.isTrunk && ph.store.files(k).isNotEmpty() }.toList()
        assertTrue(both.isNotEmpty())
        free(u)
        for ((k, d) in both) assertTrue((ph.depths()[k] ?: -1) >= minOf(d, a.area.maxZoom), "$k")
        assertTrue(ph.bytes() > 0L)
    }

    /** An older area may use what it holds beyond its blocks: that goes with its own Remove, and is not offered here. */
    @Test
    fun anOlderAreasWholeCellsAreNotOffered() {
        val old = a.copy(blocksOnly = false)
        ph.add(old, ph.wants.most(listOf(old)))
        assertTrue(ph.store.all().any { ph.asked(old).depth(it.key) == null }, "it holds more than it asks for")
        assertNull(unused())
    }

    @Test
    fun whatIsNoDownloadIsNeverCounted() {
        val k = BlockKey(BlockLayer.MAP, 11, 340, 720)
        ph.save(k, 14, BlockOrigin.FILE, "file")
        assertNull(unused())
    }

    /** T586: what another phone sent goes with the area it came for, as a download does. */
    @Test
    fun whatAnotherPhoneSentIsCountedOnceNoAreaUsesIt() {
        val k = BlockKey(BlockLayer.MAP, 11, 341, 720)
        ph.save(k, 14, BlockOrigin.PEER)
        assertEquals(listOf(k), unused()!!.blocks.walk().map { it.first }.toList())
    }

    @Test
    fun nothingIsOfferedWhileNobodyCanSay() {
        ph.add(a)
        dropped(a)
        assertNull(unused(open = true), "a Remove is still freeing")
        for (s in listOf(ListState(emptyList(), ready = false, partlyRead = false, unreadable = 0), ListState(emptyList(), true, partlyRead = true, unreadable = 0), ListState(emptyList(), true, false, unreadable = 1))) {
            ph.state = { s }
            assertNull(unused())
        }
        ph.state = { ListState(it, true, false, 0) }
        assertTrue(unused() != null)
    }

    /** Storage asks every two seconds: it is counted again only when the areas, the blocks or an act under way changed. */
    @Test
    fun itIsCountedAgainOnlyAfterAChange() {
        ph.add(a)
        dropped(a)
        val count = UnusedCount()
        fun now(open: Boolean = false) = count.of(ph.store, ph.state(ph.all), ph.wants, open)
        val u = now()!!
        assertSame(u, now())
        assertNull(now(open = true))
        ph.add(b)
        val less = now()!!
        assertTrue(less.bytes < u.bytes, "${less.bytes} of ${u.bytes}")
        assertSame(less, now())
        free(less)
        assertNull(now())
        ph.state = { ListState(it, true, partlyRead = true, 0) }
        dropped(b)
        assertNull(now())
        ph.state = { ListState(it, true, false, 0) }
        assertTrue(now() != null)
    }

    /** What is told as removed is what went of the maps that were counted: an area saved meanwhile keeps its own, and nobody else's change is in it. */
    @Test
    fun whatIsToldAsRemovedIsWhatWent() {
        ph.add(a)
        dropped(a)
        val u = unused()!!
        ph.all = listOf(b)
        val before = ph.bytes()
        val told = freedOf(ph.store, u) { free(it) }
        assertTrue(told in 1 until u.bytes, "$told of ${u.bytes}")
        assertEquals(before - ph.bytes(), told)
        assertEquals(0L, freedOf(ph.store, u) { ph.save(BlockKey(BlockLayer.MAP, 11, 345, 720), 14) })
    }

    @Test
    fun theWords() {
        val u = UnusedMaps(BlockSet.EMPTY, 1229L shl 20)
        assertEquals("Maps no saved area uses: 1.2 GB", u.line)
        assertEquals("Remove 1.2 GB of maps no saved area uses?", u.question)
    }
}
