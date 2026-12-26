package io.github.jasondorjeshort.dystopo.app.areas

import io.github.jasondorjeshort.dystopo.app.blocks.BlockStore
import io.github.jasondorjeshort.dystopo.app.storage.ReplaceFile
import io.github.jasondorjeshort.dystopo.areas.AreaOfInterest
import io.github.jasondorjeshort.dystopo.areas.AreaPoint
import io.github.jasondorjeshort.dystopo.areas.AreaShape
import io.github.jasondorjeshort.dystopo.areas.Ask
import io.github.jasondorjeshort.dystopo.areas.BlockContent
import io.github.jasondorjeshort.dystopo.areas.BlockKey
import io.github.jasondorjeshort.dystopo.areas.BlockMeta
import io.github.jasondorjeshort.dystopo.areas.BlockPlan
import io.github.jasondorjeshort.dystopo.areas.BlockTile
import io.github.jasondorjeshort.dystopo.areas.BlockTiles
import io.github.jasondorjeshort.dystopo.areas.BlockVersion
import io.github.jasondorjeshort.dystopo.areas.Blocks
import io.github.jasondorjeshort.dystopo.areas.MapSchema
import io.github.jasondorjeshort.dystopo.areas.TripCorridor
import io.github.jasondorjeshort.dystopo.areas.Want
import java.io.File
import java.nio.file.Files
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * T573c: two trips on one line share one corridor, each with its own ask. A trip that ends takes its ask, and what no other ask wants goes with the
 * last one: over the real want files, the log of releases and the block store, killed at each step.
 */
class TripAsksTest {
    private val dir: File = Files.createTempDirectory("trip-asks").toFile()
    private val stores = ArrayList<BlockStore>()

    @AfterTest
    fun cleanup() {
        stores.forEach { it.close() }
        dir.deleteRecursively()
    }

    private class Killed : Error("killed")

    // A line at Paradise and a box at Mont Blanc (both public).
    private val line = TripCorridor.area(listOf(AreaPoint(46.786, -121.735), AreaPoint(46.789, -121.732)), "drive", 250.0, "Paradise")
    private val box = AreaOfInterest(AreaShape.Box(6.86, 45.83, 6.87, 45.84), 8, 13, "Mont Blanc")

    private fun record(a: AreaOfInterest, trip: String? = null) =
        Areas.Record(id = a.id, name = a.name!!, area = a, createdAt = 10, state = "done", source = "s", tripId = trip, bytes = 5)

    /** The corridor asked for by [trips], and the box by the user. */
    private fun book(vararg trips: String): Pair<WantBook, List<Areas.Record>> {
        val b = WantBook(Random(4))
        var all = listOf(record(line, trips.firstOrNull()), record(box))
        b.sync(all)
        for (t in trips.drop(1)) {
            all = all.map { if (it.id == line.id) it.copy(tripId = t) else it }
            b.sync(all)
        }
        return b to all
    }

    private fun WantBook.want(id: String): Want = store.wants.single { it.id == localIdOf(id) }

    @Test
    fun aTripThatEndsTakesItsAskAlone() {
        val (b, all) = book("t1", "t2")
        assertEquals(listOf(Ask.trip("t1"), Ask.trip("t2")), b.want(line.id).asks)
        assertEquals(setOf("t1", "t2"), tripsOf(all.first(), b.want(line.id)))
        assertTrue(!onlyTrip(all.first(), b.want(line.id), "t2"))
        assertTrue(othersAsk(all.first(), b.want(line.id), "t2"))
        assertTrue(tripsAlone(all.first(), b.want(line.id)))
        val (local, count) = b.localIdOf(line.id) to b.store.saveCount
        val left = assertNotNull(b.endTrips(all, line.id, setOf("t2")))
        assertEquals(listOf(Ask.trip("t1")), b.want(line.id).asks)
        assertEquals("t1", left.first().tripId, "the record names the trip that is left")
        assertEquals(all.map { it.id }, left.map { it.id })
        assertSame(all.last(), left.last())
        assertEquals(local to count + 1, b.localIdOf(line.id) to b.store.saveCount)
        assertTrue(!b.sync(left), "nothing more to save")
        assertTrue(onlyTrip(left.first(), b.want(line.id), "t1"))
        assertTrue(!othersAsk(left.first(), b.want(line.id), "t1"))
    }

    @Test
    fun theLastTripsEndIsTheAreasAndAUserKeepsHis() {
        val (b, all) = book("t1", "t2")
        val before = b.store
        assertNull(b.endTrips(all, line.id, setOf("t1", "t2")))
        assertSame(before, b.store, "nothing changed yet")
        assertEquals(listOf(box.id), tripsEnded(all, line.id, setOf("t1", "t2"), b).map { it.id })
        // An area that the user asked for as well, and a trip after him: it stays his.
        val u = WantBook(Random(5))
        val his = listOf(record(line))
        u.sync(his)
        val both = listOf(his.first().copy(tripId = "t1"))
        u.sync(both)
        assertEquals(setOf("t1"), tripsOf(both.first(), u.want(line.id)))
        assertTrue(!onlyTrip(both.first(), u.want(line.id), "t1"))
        assertTrue(othersAsk(both.first(), u.want(line.id), "t1"))
        assertTrue(!tripsAlone(both.first(), u.want(line.id)), "the user's own, whoever joined it")
        val left = assertNotNull(u.endTrips(both, line.id, setOf("t1")))
        assertNull(left.single().tripId)
        assertEquals(listOf(Ask.USER), u.want(line.id).asks)
    }

    @Test
    fun anAskThatIsNotThereChangesNothing() {
        val (b, all) = book("t1", "t2")
        val before = b.store
        assertSame(all, b.endTrips(all, line.id, setOf("t3")))
        assertSame(before, b.store)
        // Without a want (the files were read as they were) the trip the record names is all there is.
        assertEquals(setOf("t2"), tripsOf(all.first(), null))
        assertEquals(emptySet(), tripsOf(all.last(), null))
        // Who else asks is not known then: it is not taken for that trip's alone, and nothing says that another asks.
        assertTrue(!onlyTrip(all.first(), null, "t2"))
        assertTrue(!othersAsk(all.first(), null, "t2"))
        assertTrue(othersAsk(all.first(), null, "t1"))
        assertTrue(tripsAlone(all.first(), null))
        assertTrue(!tripsAlone(all.last(), null))
        assertEquals(listOf(Ask.trip("t2"), Ask.USER), all.map(::askByRecord))
        assertNull(WantBook().endTrips(all, line.id, setOf("t2")))
    }

    /** One process on the folder [at], as the app starts and works on it. [hook] is called at every step of the files, the log and the blocks. */
    private inner class Phone(val at: File, var hook: (String) -> Unit = {}) {
        private val listLock = Any()
        val book = WantBook(Random(7))
        private val files = WantFiles(File(at, "areas"), { 1_800_000_000_000L }) { hook("wants $it") }
        private val saves = WantSaves(book) { files.save(it) }
        var records: List<Areas.Record> = book.adopt(files.load(emptyList(), emptySet(), Random(8)).store)
        private var onDisk = ReleaseList.Saved(records.mapTo(HashSet()) { it.id }, book.store.saveCount)
        val store = BlockStore(File(at, "blocks"), rename = { a, b -> hook("block renamed"); ReplaceFile.atomicRename(a, b) }, syncFolder = {}, step = { s, _ -> hook("block $s") }).also { stores += it }
        private val list = object : ReleaseList<List<Areas.Record>> {
            private var given: Pair<List<Areas.Record>, WantBook.State>? = null
            override val lock = listLock
            override fun list() = records.also { given = it to book.state() }
            override fun put(list: List<Areas.Record>, beside: List<Areas.Record>?) {
                given?.takeIf { it.first === list }?.let { saves.back(it.second) }
                records = list
            }
            override fun has(list: List<Areas.Record>, record: String) = list.any { it.id == record }
            override val nextCount get() = book.store.saveCount + 1
            override fun save() {
                saves.write(records)
                onDisk = ReleaseList.Saved(records.mapTo(HashSet()) { it.id }, book.store.saveCount)
            }
            override fun saved() = onDisk
            override val saveBytes = 100L
            override fun wanted(list: List<Areas.Record>) = wantedBy(list)
            override fun wanted(list: List<Areas.Record>, record: String) = wantedBy(list.filter { it.id == record })
        }
        val log = ReleaseLog(File(at, "releases"), list, step = { s, _ -> hook("log $s") })

        init { saves.isSaved() }

        fun trips() = records.firstOrNull { it.id == line.id }?.let { tripsOf(it, book.want(it.id)) }

        /** What a start does and a trip's end: the trips that are not [alive] ask for nothing any more. */
        fun reconcile(alive: Set<String>) {
            for (r in records) {
                val ended = tripsOf(r, book.want(r.id)) - alive
                if (ended.isNotEmpty()) assertIs<ReleaseLog.Outcome.Done>(log.act(ReleaseLog.Kind.TRIP, r.id) { tripsEnded(it, r.id, ended, book) })
            }
            assertTrue(log.work { e -> freeNamed(store, e, { BlockPlan(wantedBy(records), onDisk.count, 1, { emptyList() }, { null }) }, listLock) })
        }

        fun held() = store.all().map { it.key to it.copy.depth }.toSet()
    }

    private fun wantedBy(all: List<Areas.Record>) = Blocks.wanted(all.mapNotNull(::keptAsk), Blocks.ELEVATION_TOP)
    private fun blocksOf(vararg a: AreaOfInterest) = wantedBy(a.map { record(it) }).walk().map { (key, depth) -> key to depth }.toSet()

    private fun content(key: BlockKey, depth: Int): BlockContent {
        val t = HashMap<Int, BlockTile>()
        BlockTiles.forEach(key, depth) { z, x, y -> t[BlockTiles.index(key, z, x, y)] = BlockTile(byteArrayOf(z.toByte(), x.toByte(), y.toByte()), MapSchema.OUTDOORS) }
        return BlockContent(key, BlockMeta.of("s", BlockVersion("v1")), 10, t)
    }

    private fun template(): File {
        val at = File(dir, "template")
        File(at, "areas").mkdirs()
        WantFiles(File(at, "areas"), { 1_800_000_000_000L }).save(book("t1", "t2").first.store)
        val s = BlockStore(File(at, "blocks"), syncFolder = {})
        for ((key, depth) in blocksOf(line, box)) s.commit(content(key, depth))
        s.close()
        return at
    }

    private fun copy(of: File, name: String) = File(dir, name).also { of.copyRecursively(it) }

    /** One trip ends and then the other, or both at once; killed at each step. Whatever is left is what the trips still there want. */
    @Test
    fun aKillAtAnyStepLeavesTheOtherTripItsCorridor() {
        val template = template()
        for (ends in listOf(listOf(setOf("t2"), emptySet()), listOf(setOf("t1"), emptySet()), listOf(emptySet()))) {
            val steps = ArrayList<String>()
            Phone(copy(template, "steps-$ends")).let { p ->
                assertEquals(setOf("t1", "t2"), p.trips(), "both asks are in the file")
                p.hook = { steps += it }
                for (alive in ends) {
                    p.reconcile(alive)
                    assertEquals(alive.takeIf { it.isNotEmpty() }, p.trips())
                    assertEquals(if (alive.isEmpty()) blocksOf(box) else blocksOf(line, box), p.held(), "$alive")
                }
                p.store.close()
            }
            assertTrue(steps.size > 6, "$steps")
            for (k in steps.indices) {
                val what = "$ends killed at $k, ${steps[k]}"
                val at = copy(template, "k$k-$ends")
                val first = Phone(at)
                var n = 0
                first.hook = { if (n++ == k) throw Killed() }
                var alive = ends.first()
                assertIs<Killed>(runCatching { for (a in ends) { alive = a; first.reconcile(a) } }.exceptionOrNull(), what)
                first.store.close()
                val again = Phone(at)
                val left = again.trips()
                if (alive.isNotEmpty()) {
                    assertEquals(true, left?.containsAll(alive), what)
                    assertEquals(blocksOf(line, box), again.held(), what)
                }
                if (left != null && again.log.open.isEmpty()) assertEquals(blocksOf(line, box), again.held(), "$what: an area on the list has its blocks")
                again.reconcile(alive)
                assertEquals(alive.takeIf { it.isNotEmpty() }, again.trips(), what)
                assertEquals(if (alive.isEmpty()) blocksOf(box) else blocksOf(line, box), again.held(), what)
                assertEquals(emptyList(), again.log.open, what)
                again.store.close()
            }
        }
    }

    /** Nobody finds a trip's area by the one trip its record names: a corridor that two trips share would be missed, or go with the first. */
    @Test
    fun everyReaderAsksForAllOfAnAreasTrips() {
        val main = File("src/main/kotlin/io/github/jasondorjeshort/dystopo/app")
        val byOne = Regex("""\btripId == (tripId|p\.id)\b|\btripId !in ids""")
        assertEquals(emptyList(), main.walk().filter { it.extension == "kt" }.flatMap { f -> f.readLines().filter { "Areas." in it && byOne.containsMatchIn(it) }.map { f.name to it.trim() } }.toList())
    }
}
