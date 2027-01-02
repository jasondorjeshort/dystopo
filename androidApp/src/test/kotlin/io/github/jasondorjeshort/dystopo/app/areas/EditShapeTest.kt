package io.github.jasondorjeshort.dystopo.app.areas

import io.github.jasondorjeshort.dystopo.app.areas.OfflineMapList as L
import io.github.jasondorjeshort.dystopo.app.blocks.BlockGather
import io.github.jasondorjeshort.dystopo.app.blocks.BlockStore
import io.github.jasondorjeshort.dystopo.app.blocks.ext
import io.github.jasondorjeshort.dystopo.app.online.BothStores
import io.github.jasondorjeshort.dystopo.app.online.Fetch
import io.github.jasondorjeshort.dystopo.app.online.LooseTiles
import io.github.jasondorjeshort.dystopo.app.online.SchemaMarks
import io.github.jasondorjeshort.dystopo.app.online.TileCache
import io.github.jasondorjeshort.dystopo.app.routing.Square
import io.github.jasondorjeshort.dystopo.app.search.WholeBlocks
import io.github.jasondorjeshort.dystopo.areas.AreaAsk
import io.github.jasondorjeshort.dystopo.areas.AreaDetail
import io.github.jasondorjeshort.dystopo.areas.AreaManifest
import io.github.jasondorjeshort.dystopo.areas.AreaOfInterest
import io.github.jasondorjeshort.dystopo.areas.AreaPins
import io.github.jasondorjeshort.dystopo.areas.AreaPoint
import io.github.jasondorjeshort.dystopo.areas.AreaShape
import io.github.jasondorjeshort.dystopo.areas.TileSizes
import io.github.jasondorjeshort.dystopo.areas.BlockClock
import io.github.jasondorjeshort.dystopo.areas.BlockKey
import io.github.jasondorjeshort.dystopo.areas.BlockLayer
import io.github.jasondorjeshort.dystopo.areas.BlockName
import io.github.jasondorjeshort.dystopo.areas.BlockSet
import io.github.jasondorjeshort.dystopo.areas.BlockTiles
import io.github.jasondorjeshort.dystopo.areas.Blocks
import io.github.jasondorjeshort.dystopo.areas.MapSchema
import io.github.jasondorjeshort.dystopo.areas.RefreshAllowance
import io.github.jasondorjeshort.dystopo.areas.TilesItem
import io.github.jasondorjeshort.dystopo.boundaries.Countries
import io.github.jasondorjeshort.dystopo.geo.WebMercator
import io.github.jasondorjeshort.dystopo.packs.HeldBlock
import io.github.jasondorjeshort.dystopo.render.ContourUnits
import java.io.File
import java.io.IOException
import java.nio.file.Files
import kotlin.math.abs
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * T575: "Edit shape" as the phone does it, by the real loop, block store, release log and list ([LoopRecords]) in a folder, with a source
 * in memory: what Save shows before is what is fetched and freed after, and nothing that anybody wants is deleted on the way. Mount Rainier, public.
 *
 * [Phone.edit] does by hand what `Areas.reshape` does with the app: `Areas` has no list without a phone. Left out by that: the manifest files (written before
 * the list is saved, deleted where that fails), the row's own words while it saves, the count of the bytes after it, the message of a download that is refused
 * by [LoopTaps] (its own tests), and routing. What of it is a rule is a function of its own, tested here: [rekeyedList], [looseGone].
 */
class EditShapeTest {
    private val dir: File = Files.createTempDirectory("edit-shape").toFile()
    private val phones = ArrayList<Phone>()

    @AfterTest
    fun cleanup() {
        phones.forEach { it.store.close() }
        dir.deleteRecursively()
    }

    private class Killed : Error("killed")

    /** Every map tile that lies loose is of the schema this app draws. */
    private object Marks : SchemaMarks {
        override fun mark(tileKey: String, schema: MapSchema) = Unit
        override fun schemaOf(tileKey: String) = MapSchema.OUTDOORS.takeIf { "/osm@" in tileKey }
    }

    /** What an edit said it would do, and what it did. */
    private class Did(val record: Areas.Record, val cost: EditCost, val fetches: Boolean, val requests: List<BlockGather.Tile>, val freed: Long)

    /** One process on the folder [at], which begins with the list [start] as it is on the disk, saved [count] times. */
    private inner class Phone(val at: File = File(dir, "p${phones.size}"), start: List<Areas.Record> = emptyList(), count: Long = 0L) {
        init { at.mkdirs() }
        var clock = BlockClock.WRITTEN_MS + 1_000_000_000L
        val book = LoopRecordsTest.Book()
        val app = LoopRecordsTest.App(book)
        val requests = ArrayList<BlockGather.Tile>()
        var label = ""

        /** What the source has now; empty: it names none, and its tiles are old by age alone (T625). */
        var version = "v1"

        /** The list as the disk has it. */
        var disk = start
        var diskCount = count

        /** Called before each step of an act: of the log, of the list's save, of a block's file. */
        var hook: (String) -> Unit = {}

        val store = BlockStore(File(at, "blocks"), step = { s, f -> hook("block ${s.name}"); if (s.name == "DELETE") watch(f) }, clock = { BlockClock(clock, BlockClock.WRITTEN_MS) })
        val cache = TileCache(File(at, "tiles"), 1L shl 30)
        val held = BothStores(store, LooseTiles(cache, { CachedRows().also { r -> cache.forEachKey { r.add(it) } } }) { Marks })
        private val asks = Asks(File(at, "asks.json"), now = { clock })
        private val records = LoopRecords(book, app, asks) { clock }
        private val wanted = WantedBlocks { book.all }
        private val list = object : ReleaseList<List<Areas.Record>> {
            override val lock get() = book.lock
            override fun list() = book.all
            override fun put(list: List<Areas.Record>, beside: List<Areas.Record>?) { book.all = list }
            override fun has(list: List<Areas.Record>, record: String) = list.any { it.id == record }
            override val nextCount get() = book.count + 1
            override fun save() { hook("list"); book.count++; onDisk(); hook("list saved") }
            override fun saved() = ReleaseList.Saved(disk.map { it.id }.toSet(), diskCount)
            override val saveBytes = 100L
            override fun wanted(list: List<Areas.Record>) = wanted.most(list)
            override fun outgrown(before: List<Areas.Record>, after: List<Areas.Record>, record: String) = wanted.outgrown(before, after, record)
            override fun wanted(list: List<Areas.Record>, record: String) = wanted.most(list.filter { it.id == record })
        }
        val releases = ReleaseLog(File(at, "releases"), list, now = { clock }, step = { s, _ -> hook("log ${s.name}") })
        private val src = object : LoopSource {
            override val public = false
            override fun copyOf(layer: BlockLayer) = "home/${layer.route}" + if (version.isEmpty()) "" else "@$version"
            override fun ready() = true
            override fun get(t: BlockGather.Tile): Fetch {
                clock += 10
                requests += t
                return Fetch.Hit(bytesOf(t.key.layer, t.path), cached = false, source = "home", copy = copyOf(t.key.layer), schema = MapSchema.OUTDOORS.takeIf { t.key.layer == BlockLayer.MAP })
            }
        }
        private var queued: Runnable? = null
        val loop = Reconciler(
            store, held, records, releases, asks, BlockLedger(File(at, "ledger")), { src }, dropLoose = { l -> l.forEach { cache.remove(it) } },
            day = object : LoopDay {
                override fun allowance() = RefreshAllowance(false, null, 0)
                override fun reached() = false
                override fun count(bytes: Long) = Unit
            },
            now = { clock }, parallel = 1, execute = { queued = it },
        )

        init {
            phones += this
            book.all = start
            book.count = count
        }

        private fun onDisk() { disk = book.all; diskCount = book.count }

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
            onDisk()
        }

        fun get(id: String) = book.all.single { it.id == id }

        fun add(area: AreaOfInterest, tripId: String? = null): Areas.Record {
            val r = Areas.Record(area.id, "Area ${book.all.size}", area, 500L + book.all.size, source = "home", tripId = tripId, blocksOnly = true, madeInBlocks = true)
            book.put(r)
            onDisk()
            assertTrue(loop.tap(r.id))
            rest()
            assertEquals("done", get(r.id).state, "$label: ${get(r.id).error}")
            return get(r.id)
        }

        /** An area of an app before the blocks: its tiles lie loose, and none is moved yet. */
        fun addLoose(area: AreaOfInterest): Areas.Record {
            val r = Areas.Record(area.id, "Area ${book.all.size}", area, 500L + book.all.size, state = "done", source = "home", versions = mapOf("home" to mapOf("osm" to "v1", "dem" to "v1")))
            for ((key, depth) in Blocks.wanted(listOf(AreaAsk.of(area)), Blocks.ELEVATION_TOP).walk()) BlockTiles.forEach(key, depth) { z, x, y -> cache.put(loose(key.layer, z, x, y), bytesOf(key.layer, "$z/$x/$y")) }
            book.put(r)
            onDisk()
            return r
        }

        fun loose(l: BlockLayer, z: Int, x: Int, y: Int) = "home/${l.route}@v1/$z/$x/$y.${l.ext}"

        fun bytes() = store.all().filter { !it.isTrunkFile }.sumOf { it.bytes } + cache.bytes

        /** `Areas.looseGone`, by this phone's list. */
        private fun looseGone(r: Areas.Record, e: AreaEdit): ((String) -> Boolean)? {
            if (r.blocksOnly) return null
            fun items(a: AreaOfInterest) = AreaDownload.localManifest(a, "home").items.filterIsInstance<TilesItem>().associateBy { "home/${it.route}@v1" }
            val pins = AreaPins(book.all.filter { it.id != r.id }.map { wholeCellCover(AreaPins.cover(it.area)) })
            return looseGone(items(r.area), items(e.area), e.wants) { pins.isPinned(it) }
        }

        /** The act itself; what it throws or answers is the caller's. */
        fun act(r: Areas.Record, area: AreaOfInterest): ReleaseLog.Outcome {
            val e = AreaEdit(r, area) { loop.lacks(AreaAsk.of(area)) }
            val out = releases.act(ReleaseLog.Kind.SHAPE, r.id, byCaller = true, done = { asks.rename(r.id, area.id) }) { l -> rekeyedList(l, r.id, area) { e.record(it, r.name, raise = false) }.first }
            loop.removed(r.id)
            (out as? ReleaseLog.Outcome.Done)?.entry?.let { loop.carry(it); releases.giveBack(it) }
            return out
        }

        /** As `Areas.reshape` does it, step by step, on this phone's list; [download] false: Save, and nothing has come yet. */
        fun edit(r: Areas.Record, area: AreaOfInterest, download: Boolean = true): Did {
            val e = AreaEdit(r, area) { loop.lacks(AreaAsk.of(area)) }
            val ask = AreaAsk.of(area)
            val down = if (e.fetches) areaFetch(loop.asked(ask), loop.cost(ask, instead = r.id)) else null
            val gone = list.letsGo(book.all, afterEdit(book.all, r.id, e.record(r, r.name, raise = false)), r.id, ReleaseLog.Kind.SHAPE)
            val loose = looseGone(r, e)
            val cost = EditCost(down, freedBytes(store, gone, afterEdit(book.all, r.id, e.record(r, r.name, raise = false))) + (loose?.let { cache.bytesWhere(pinned = null, matches = it) } ?: 0L), gone)
            val before = bytes()
            requests.clear()
            assertIs<ReleaseLog.Outcome.Done>(act(r, area), label)
            loose?.let { cache.clearWhere(matches = it) }
            val freed = before - bytes()
            assertTrue(requests.isEmpty(), "$label: nothing is fetched by the freeing")
            if (!download) return Did(get(area.id), cost, e.fetches, emptyList(), freed)
            if (e.fetches) assertTrue(loop.tap(area.id))
            rest()
            assertAllHere()
            return Did(get(area.id), cost, e.fetches, requests.toList(), freed)
        }

        /** Every block that the list wants is here as deep as it wants it, and no other, and none deeper. */
        fun assertHeldIsWanted() {
            val wanted = wants().walk().filter { !it.first.isTrunk }.toMap()
            val here = store.all().filter { !it.isTrunkFile && !it.key.isTrunk }.groupBy { it.key }.mapValues { (_, f) -> f.maxOf { it.copy.depth ?: -1 } }
            assertEquals(wanted.toSortedMap(ORDER), here.toSortedMap(ORDER), label)
        }

        /** Every tile that the list wants is on the phone, in a block or loose. */
        fun assertAllHere() {
            val lacks = wants().walk().flatMap { (k, depth) -> buildList { BlockTiles.forEach(k, depth) { z, x, y -> if (!held.has(src.copyOf(k.layer), z, x, y, k.layer.ext)) add("${k.layer.route}/$z/$x/$y") } } }.toList()
            assertTrue(lacks.isEmpty(), "$label: ${lacks.size} tiles that are wanted are gone: ${lacks.take(4)}")
        }

        fun assertAsShown(d: Did) {
            for (l in BlockLayer.entries) {
                val shown = d.cost.downloads?.let { if (l == BlockLayer.MAP) it.vectorBytes else it.bytes - it.vectorBytes } ?: 0L
                val came = d.requests.filter { it.key.layer == l }
                val estimate = came.sumOf { AreaManifest.estimate(l.route, it.z) }
                // T619: as the estimate has it, or as large as the area's own tiles are; no less than the floor, which these small ones lie under
                if (shown != estimate) assertEquals(1.0, shown / maxOf(came.sumOf { bytesOf(l, it.path).size }.toDouble(), TileSizes.least(l) * estimate), 0.1, "$label: downloads of $l")
            }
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

    /** T619: with enough tiles on the phone what comes is priced as they are; a smaller area says the estimate. */
    @Test
    fun whatComesIsPricedAsTheAreasOwnTiles() {
        val ph = Phone()
        val r = ph.add(poly(330.3, 720.3, 331.7, 721.7, AreaDetail.FULL))
        val d = ph.edit(r, poly(330.3, 720.3, 332.7, 721.7, AreaDetail.FULL))
        val (map, elevation) = d.requests.partition { it.key.layer == BlockLayer.MAP }
        assertEquals(1.0, d.cost.downloads!!.vectorBytes.toDouble() / map.sumOf { bytesOf(it.key.layer, it.path).size }, 0.1)
        assertEquals(elevation.size * 64_000L, d.cost.downloads.bytes - d.cost.downloads.vectorBytes, "tiles of 1 kB: the floor")
        assertNull(d.cost.renewsLine)
        ph.assertAsShown(d)
        val small = Phone().let { q -> q.edit(q.add(one()), poly(330.3, 720.3, 331.7, 720.7)) }
        assertEquals(small.cost.downloads!!.vectorBytes, small.requests.filter { it.key.layer == BlockLayer.MAP }.sumOf { AreaManifest.estimate(BlockLayer.MAP.route, it.z) })
    }

    /** T619: where the source has a newer version the tiles of the old ground come again, and the card says that they do. */
    @Test
    fun newerTilesOfTheOldGroundAreSaidToReplace() {
        val ph = Phone()
        val r = ph.add(one())
        val had = ph.store.all().filter { !it.isTrunkFile }.map { it.key }.toSet()
        ph.version = "v2"
        val d = ph.edit(r, poly(330.3, 720.3, 331.7, 720.7))
        val again = d.requests.count { it.key in had }
        assertTrue(again > 0)
        assertEquals(again.toLong(), d.cost.downloads!!.renews)
        assertEquals("Includes $again tiles that replace older ones on this phone.", d.cost.renewsLine)
        assertEquals(d.requests.size.toLong(), d.cost.downloads.tiles)
        fun line(n: Long) = EditCost(AreaFetch(5_000, 1, 5_000, 0, true, renews = n), 0L).renewsLine
        assertEquals(listOf(null, "Includes 1 tile that replaces an older one on this phone.", "Includes 1,240 tiles that replace older ones on this phone."), listOf(line(0), line(1), line(1_240)))
    }

    /** T625: what is only old by age stays as it is, and the card counts none of it. */
    @Test
    fun aWiderShapeLeavesTheTilesThatAreOnlyOld() {
        val ph = Phone()
        ph.version = ""
        val r = ph.add(one())
        val had = ph.store.all().filter { !it.isTrunkFile }.map { it.key }.toSet()
        ph.clock += 400L * 24 * 3600 * 1000 // the map's 30 days and the elevation's 365 are over
        val d = ph.edit(r, poly(330.3, 720.3, 331.7, 720.7))
        assertTrue(d.requests.isNotEmpty())
        assertEquals(emptyList(), d.requests.filter { it.key in had }.map { it.path })
        assertNull(d.cost.renewsLine)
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

    /** An older area beside it that may have loose tiles keeps what its download may have brought, whole cells. One in blocks alone keeps only its blocks: a block here only as the rest of a cell of its goes. */
    @Test
    fun whatAnOlderNeighbourMayHoldIsNotLetGo() {
        val wanted = WantedBlocks { emptyList() }
        fun rec(a: AreaOfInterest, blocks: Boolean) = Areas.Record(a.id, "Paradise", a, 1, state = "done", blocksOnly = blocks, madeInBlocks = blocks)
        val old = rec(poly(330.3, 720.3, 331.7, 720.7), true)
        val new = rec(one(), true)
        val beside = poly(332.3, 720.3, 332.7, 720.7)
        val k = BlockKey(BlockLayer.MAP, 11, 331, 720)
        fun gone(b: Areas.Record) = wanted.outgrown(listOf(old, b), listOf(new, b), old.id).shallowest(k)
        assertEquals(11, gone(rec(beside, true)))
        assertEquals(wanted.of(rec(beside, false)).depth(k)?.let { if (it >= 14) null else it + 1 } ?: 11, gone(rec(beside, false)))
        assertEquals(gone(rec(beside, false)), gone(rec(beside, true).copy(moved = true)), "its tiles were moved into blocks, whole cells of them")
        assertTrue(wanted.outgrown(listOf(old), listOf(old), old.id).isEmpty)
        // An older area that is edited stays: what its whole cells brought beyond its outline goes with its Remove, not with the edit.
        val older = old.copy(moved = true, madeInBlocks = false)
        val far = BlockKey(BlockLayer.MAP, 11, 333, 720)
        assertTrue(wanted.of(older).depth(far) != null)
        assertEquals(null, wanted.outgrown(listOf(older, rec(beside, true)), listOf(new.copy(moved = true, madeInBlocks = false), rec(beside, true)), older.id).shallowest(far))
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

    // ---- An area whose tiles are not in blocks yet ----

    /** What it has is not fetched again, wherever it lies: the line names the new ground alone. */
    @Test
    fun anAreaNotYetInBlocksThatGrowsFetchesOnlyTheNewGround() {
        val ph = Phone()
        val r = ph.addLoose(one())
        val had = Blocks.wanted(listOf(AreaAsk.of(r.area)), Blocks.ELEVATION_TOP).walk().map { it.first }.toSet()
        val d = ph.edit(r, poly(330.3, 720.3, 331.7, 720.7))
        assertTrue(d.fetches && d.requests.isNotEmpty())
        assertTrue(d.requests.none { it.key in had }, "${d.requests.count { it.key in had }} tiles that were there are asked for again")
        assertEquals(0L, d.cost.frees)
        assertEquals("done", d.record.state)
        ph.assertAsShown(d)
    }

    /** Smaller within a block it still wants that one whole, so no tile of it goes; across two of them the dropped one does. */
    @Test
    fun anAreaNotYetInBlocksThatShrinksKeepsTheBlocksItWants() {
        val within = Phone().also { it.label = "within" }
        val d = within.edit(within.addLoose(poly(330.1, 720.1, 330.9, 720.9)), poly(330.4, 720.4, 330.6, 720.6))
        assertTrue(d.requests.isEmpty())
        within.assertAsShown(d)
        val across = Phone().also { it.label = "across" }
        val e = across.edit(across.addLoose(poly(330.3, 720.3, 331.7, 720.7)), one())
        assertTrue(e.requests.isEmpty() && e.freed > 0, "${e.requests.size} asked for, ${e.freed} went")
        across.assertAsShown(e)
        assertFalse(across.held.has("home/osm@v1", 14, 331 * 8 + 4, 720 * 8 + 4, "pbf"), "the ground it dropped")
    }

    @Test
    fun anAreaNotYetInBlocksAtLessDetailLetsTheDeeperTilesGo() {
        val ph = Phone()
        val d = ph.edit(ph.addLoose(one(AreaDetail.FULL)), one(AreaDetail.LESS))
        assertTrue(d.requests.isEmpty() && d.freed > 0)
        ph.assertAsShown(d)
        assertFalse(ph.held.has("home/osm@v1", 14, 330 * 8 + 4, 720 * 8 + 4, "pbf"))
    }

    /** What another area beside it has loose too stays, and the figure does not count it. */
    @Test
    fun theLooseTilesOfAnotherAreaStay() {
        val ph = Phone()
        val r = ph.addLoose(poly(330.3, 720.3, 331.7, 720.7))
        ph.addLoose(poly(331.3, 720.3, 332.7, 720.7))
        ph.assertAsShown(ph.edit(r, one()))
    }

    // ---- An edit that does not come to its end ----

    /** Moved a square on: some of it goes and some comes. The names of the act's steps, in order, on a copy of [template]. */
    private fun steps(template: Phone, r: Areas.Record, to: AreaOfInterest): List<String> {
        val names = ArrayList<String>()
        val ph = copy(template)
        ph.hook = { names += it }
        ph.act(r, to)
        ph.hook = {}
        return names
    }

    private fun copy(of: Phone) = File(dir, "p${phones.size}").also { of.at.copyRecursively(it) }.let { started(it, of) }

    /** The next process on [at], from what [of] has on the disk; a start saves the list once ([ReleaseLog]). */
    private fun started(at: File, of: Phone) = Phone(at, of.disk, of.diskCount + 1).also { it.clock = of.clock }

    /** Killed at any step, the area is after the next start as it was or as it was to become, with exactly the blocks that it wants. */
    @Test
    fun aKillAtAnyStepLeavesTheOldAreaOrTheNewOne() {
        val template = Phone()
        val r = template.add(poly(330.3, 720.3, 331.7, 720.7))
        template.add(one(AreaDetail.LESS).copy(shape = AreaShape.Polygon(listOf(ring(331.6, 720.4, 331.8, 720.6)))))
        val to = poly(329.3, 720.3, 330.7, 720.7)
        val names = steps(template, r, to)
        assertTrue(names.containsAll(listOf("log ENTRY", "log ENTRY_RENAME", "list", "list saved", "block DELETE", "log DROP")), "$names")
        var old = 0
        for (k in names.indices) {
            val ph = copy(template)
            var n = 0
            ph.hook = { if (n++ == k) throw Killed() }
            assertIs<Killed>(runCatching { ph.act(r, to) }.exceptionOrNull(), names[k])
            ph.store.close()
            val again = started(ph.at, ph)
            again.label = "killed at $k, ${names[k]}"
            again.rest()
            val now = again.book.all.first()
            assertTrue(now.id == r.id || now.id == to.id, again.label)
            if (now.id == r.id) old++
            assertEquals(listOf("done", 2), listOf(now.state, again.book.all.size), again.label)
            assertTrue(again.releases.open.isEmpty(), again.label)
            again.assertHeldIsWanted()
            again.assertAllHere()
            assertEquals(now.id == r.id, again.requests.isEmpty(), "${again.label}: what is new is fetched, and nothing else")
        }
        assertEquals(names.indexOf("list saved"), old, "before the list is on the disk nothing has changed: $names")
    }

    /** No room for the note or for the list: the area is as it was, every block of it is here, and the next Save goes. */
    @Test
    fun aSaveThatFailsChangesNothing() {
        val template = Phone()
        val r = template.add(poly(330.3, 720.3, 331.7, 720.7))
        for (step in listOf("log ENTRY", "log ENTRY_RENAME", "list")) {
            val ph = copy(template)
            ph.label = "no room at $step"
            val before = ph.book.all
            val held = ph.bytes()
            ph.hook = { if (it == step || it == "log SPARE") throw IOException("ENOSPC") }
            assertIs<ReleaseLog.Outcome.Failed>(ph.act(r, one()), ph.label)
            ph.hook = {}
            assertEquals(listOf<Any>(before, before, held), listOf(ph.book.all, ph.disk, ph.bytes()), ph.label)
            ph.rest()
            ph.assertHeldIsWanted()
            assertTrue(ph.requests.isEmpty(), ph.label)
            ph.edit(ph.get(r.id), one())
            ph.assertHeldIsWanted()
        }
    }

    /** What the change of the list refuses is refused before anything of it is written. */
    @Test
    fun theListTakesTheEditedAreaInTheOldOnesPlace() {
        fun at(id: String) = (id[0] - 'a').let { poly(330.3 + it, 720.3, 330.7 + it, 720.7) }
        fun rec(id: String) = Areas.Record(id, id, at(id), 1, state = "done")
        val all = listOf(rec("a"), rec("b"), rec("c"))
        val (next, n) = rekeyedList(all, "b", at("d")) { it.copy(id = "d", name = "new") }
        assertEquals(listOf("a", "d", "c"), next.map { it.id })
        assertEquals("new", n.name)
        var made = 0
        fun why(from: String, to: String) = assertFailsWith<IllegalStateException> { rekeyedList(all, from, at(to)) { made++; it } }.message
        assertEquals(EDIT_GONE, why("x", "d"), "removed while the sizes were worked out")
        assertEquals(DETAIL_TAKEN, why("b", "c"))
        assertEquals(0, made)
        assertEquals(all, rekeyedList(all, "b", at("b")) { it }.first)
        // The want goes back with the list where that could not be saved.
        val book = WantBook(Random(9))
        book.sync(listOf(rec("b")))
        val local = book.localIdOf("b")
        val state = book.state()
        book.rekeyed("b", "d")
        assertEquals(listOf(null, local), listOf(book.localIdOf("b"), book.localIdOf("d")))
        book.back(state)
        assertEquals(listOf(local, null), listOf(book.localIdOf("b"), book.localIdOf("d")))
    }

    /** More detail alone is added detail: the area counts as whole at what it holds until the rest is here, and Start brings that. */
    @Test
    fun moreDetailAloneWaitsAsAddedDetail() {
        val ph = Phone()
        val r = ph.add(one(AreaDetail.LESS))
        val to = one(AreaDetail.MEDIUM)
        val e = AreaEdit(r, to) { true }
        assertTrue(e.raises)
        val n = e.record(r, r.name, raise = true)
        assertEquals(listOf<Any?>(to.id, "done", Areas.Record.Raise(r.area.minZoom, r.area.maxZoom, r.area.demMaxZoom, deferred = true)), listOf(n.id, n.state, n.raise))
        assertEquals(listOf(r.area.minZoom, r.area.maxZoom, r.area.demMaxZoom), n.heldArea.let { listOf(it.minZoom, it.maxZoom, it.demMaxZoom) })
        assertFalse(AreaEdit(r, poly(330.3, 720.3, 331.7, 720.7)) { true }.raises, "another shape")
        assertFalse(AreaEdit(r.copy(state = "partial"), to) { true }.raises, "not whole before")
        assertFalse(AreaEdit(r, to) { false }.raises, "all of it is here")
        val waits = AreaEdit(n, one(AreaDetail.FULL)) { true }
        assertEquals(r.area.maxZoom, waits.old.stored.maxZoom, "what waits is not here: an edit begins from what is held")
        // Start, as the row's.
        ph.book.all = ph.book.all.map { if (it.id == r.id) n else it }
        ph.book.put(askedRecord(ph.get(to.id), to, r.name, "home", 7L))
        assertTrue(ph.loop.tap(to.id))
        ph.rest()
        assertEquals(listOf<Any?>("done", null), ph.get(to.id).let { listOf(it.state, it.raise) })
        ph.assertHeldIsWanted()
        ph.assertAllHere()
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
        fun why(r: Areas.Record, trips: Boolean = false, roads: Boolean = false, going: Boolean = false, file: Boolean = false, replacing: Boolean = false, phone: Boolean = false) = editRefusal(r, trips, roads, going, file, replacing, phone)
        val a = one()
        val r = Areas.Record(a.id, "Paradise", a, 1, state = "done")
        assertNull(why(r))
        assertEquals("This kind of map cannot be edited. Download an area here instead.", why(r.copy(pack = "view-map")))
        assertEquals("This area is being changed. Try again when it is done.", why(r, going = true))
        assertEquals("This area is still replacing a map from your file. Change it once the download is done.", why(r, replacing = true))
        assertEquals("This row holds a country's roads and has no shape. Remove it, or download an area.", why(r, roads = true))
        assertEquals("This area follows a trip. Change the trip's route or its width instead.", why(r, trips = true))
        val line = a.copy(shape = AreaShape.Corridor(listOf(AreaPoint(46.78, -121.74), AreaPoint(46.80, -121.72)), 500.0))
        assertEquals(EDIT_TRIP, why(r.copy(area = line)))
        val c = Countries.all.first()
        assertEquals("This area is a whole country or state. Remove it, or download a drawn area beside it.", why(r.copy(area = a.copy(shape = AreaShape.Polygon(c.rings.map { AreaOfInterest.openRing(it) }, c.toleranceM)))))
        val two = a.copy(shape = AreaShape.Polygon(listOf(ring(330.1, 720.1, 330.3, 720.3), ring(330.6, 720.6, 330.8, 720.8))))
        assertEquals("This area has more than one outline and cannot be edited here. Remove it, or download a new one.", why(r.copy(area = two)))
        assertEquals("This area's map came as a file, and its shape cannot be changed yet. Download an area here instead.", why(r, file = true))
        assertEquals("This area came from another phone, and its shape cannot be changed yet. Download an area here instead.", why(r, phone = true))
        assertEquals(io.github.jasondorjeshort.dystopo.areas.NeedsNewerApp.USER_SENTENCE, why(r.copy(opaque = Areas.Record.Opaque(mapOf("id" to a.id), "a newer kind"))))
    }

    // T585: an area that takes a file's place keeps its id until it is whole. These need the app, so the source says that each path asks first.
    private fun body(file: String, of: String) = File("src/main/kotlin/io/github/jasondorjeshort/dystopo/app/areas/$file.kt").readText().substringAfter(of, "").substringBefore("\n}\n")

    private fun assertAsksFirst(body: String, before: String) = assertTrue(body.indexOf("editRefusal(r").let { it in 0 until body.indexOf(before) }, before)

    @Test
    fun theEditorAsksWhetherTheAreaMayChange() = assertAsksFirst(body("AreaPicker", "fun startEdit("), "editing = Editing(")

    @Test
    fun theEditRouteAsksWhetherTheAreaMayChange() = assertAsksFirst(body("AreaRoutes", "private fun editRoute("), "Areas.reshape(")

    /** Save, of a shape or of a detail alone: at its start, and again as the list is changed. */
    @Test
    fun saveAsksWhetherTheAreaMayChange() {
        assertTrue("AreaLoop.beforeTap(area.id) { reshaped(" in body("AreaEdit", "fun Areas.reshape("), "T625: the loop leaves the area to the tap")
        val save = body("AreaEdit", "fun Areas.reshaped(")
        assertAsksFirst(save, "val e = editOf(")
        val made = save.substringAfter("rekey(")
        assertTrue(made.indexOf("check(!isReplacing(r.id)) { EDIT_REPLACING }") in 0 until made.indexOf("e.record("))
    }

    /** No other way gives an area on the list another id. */
    @Test
    fun onlySaveGivesAnAreaAnotherId() {
        val calls = File("src/main/kotlin").walk().filter { it.extension == "kt" }.flatMap { f -> f.readLines().filter { Regex("(?<!fun )\\brekey\\(").containsMatchIn(it) }.map { f.name } }
        assertEquals(listOf("AreaEdit.kt"), calls.toList())
    }

    /** Point 3 of the plan's review: a refused download is the row's reason and Continue, no failure of the Save. */
    @Test
    fun aRefusedDownloadIsTheRowsReasonAndContinue() {
        for ((why, stop) in listOf(EDIT_NO_SOURCE to AutoResume.STOP_CAP, "$EDIT_SAVED The areas on this phone fill their budget." to AutoResume.STOP_REFUSED, "$EDIT_DETAIL_SAVED The areas on this phone fill their budget." to AutoResume.STOP_REFUSED)) {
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

    /** What the row says fits what was done: nothing is called saved that was not, a detail is no shape, and the button that is named is there. */
    @Test
    fun theWordsFitTheEdit() {
        assertEquals(EDIT_NO_SOURCE, startRefused(AreaDownload.NO_SOURCE, EDIT_SAVED, raise = false))
        assertEquals(
            "The new detail is saved. Nothing can be downloaded without a map source: choose one in Settings › Sources, then tap Start.",
            startRefused(AreaDownload.NO_SOURCE, EDIT_DETAIL_SAVED, raise = true),
        )
        assertEquals("The areas on this phone fill their budget.", startRefused("The areas on this phone fill their budget.", null, raise = true))
        val r = Areas.Record(one().id, "Paradise", one(), 1, state = "done")
        assertTrue(AreaEdit(r, one(AreaDetail.LESS)) { true }.detailOnly)
        assertFalse(AreaEdit(r, one()) { true }.detailOnly, "nothing is changed")
        assertFalse(AreaEdit(r, poly(330.3, 720.3, 331.7, 720.7, AreaDetail.LESS)) { true }.detailOnly)
        fun row(x: Areas.Lowering) = L.rows(L.Inputs(records = listOf(r), lowerings = listOf(x))).single()
        val detail = row(Areas.Lowering("new", "Paradise", 0, from = r.id, detailOnly = true)) // while it is counted, under its old id
        assertEquals("Changing detail", detail.state)
        assertTrue("Saving the new detail" in detail.detail, "${detail.detail}")
        assertTrue("Saving the new shape" in row(Areas.Lowering(r.id, "Paradise", 0, from = "old")).detail)
        assertNotEquals("Changing shape", row(Areas.Lowering("new", "Paradise", 0, from = "old")).state, "another area's")
    }

    /** TalkBack speaks a line that changes: the second step the same way says how far it is by then. */
    @Test
    fun aStepSaysHowFarThePointHasGone() {
        val m = ContourUnits.METERS
        assertEquals("200 m north", movedText(200.0, 0.0, m))
        assertEquals("400 m north", movedText(400.0, 0.0, m))
        assertEquals("1.05 km south, 50 m west", movedText(-1_050.0, -50.0, m))
        assertEquals("1 km east", movedText(0.0, 1_000.0, m))
        assertEquals("back where it was", movedText(0.0, 0.0, m))
        val edge = generateSequence(edgeText("Point 2 of 5", "Point 2 of 5, 200 m north")) { edgeText("Point 2 of 5", it) }.take(4).toList()
        assertEquals(listOf("Point 2 of 5, at the edge of the map", "Point 2 of 5, still at the edge of the map"), edge.take(2))
        assertTrue(edge.zipWithNext().all { (a, b) -> a != b }, "each is spoken")
        for (u in listOf(m to 50.0, ContourUnits.FEET to 200 * 0.3048)) {
            val said = (1..200).map { movedText(it * u.second, 0.0, u.first) }
            assertEquals(said.size, said.toSet().size, "the smallest step changes the line: $said")
        }
        assertEquals("1000 ft east", movedText(0.0, 1000 * 0.3048, ContourUnits.FEET))
        assertEquals("2.5 mi north", movedText(2.5 * 1609.344, 0.0, ContourUnits.FEET))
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
        // Its corners are read back with 7 decimals, so the id made from them may be another: the editor opens on it unchanged all the same.
        assertFalse(AreaEdit(back, back.stored) { true }.changed)
        val (is_, was) = listOf(back.area, area).map { (it.shape as AreaShape.Polygon).rings.single() }
        assertEquals(was.size, is_.size)
        for ((a, b) in is_.zip(was)) assertTrue(abs(a.lat - b.lat) < 1e-6 && abs(a.lon - b.lon) < 1e-6, "$a, $b: a want's shape has 7 decimals")
        assertEquals("partial", back.state)
    }

    /** The id of a record read from the disk need not be the one its area makes now ([AreaOfInterest.id]): the record goes by its own. */
    @Test
    fun aRecordWhoseIdIsNotItsAreasStaysTheOne() {
        val ph = Phone()
        val first = ph.add(poly(330.3, 720.3, 331.7, 720.7))
        fun renamed(r: Areas.Record) = r.copy(id = "a0123456789abcde").also { x -> ph.book.all = ph.book.all.map { if (it.id == r.id) x else it } }
        val r = renamed(first)
        val none = AreaEdit(r, r.area) { error("nothing is counted") }
        assertEquals(listOf<Any>(false, false, r.id), listOf(none.changed, none.fetches, none.id))
        val less = AreaEdit(r, r.area.at(AreaDetail.LESS)) { false }
        assertTrue(less.changed && less.detailOnly)
        assertEquals(r.area.at(AreaDetail.LESS).id, less.id)
        assertFalse(isTaken(ph.book.all, less), "the area itself is no other one")
        assertFalse(isTaken(ph.book.all, none))
        val twin = Areas.Record("a00", "Beside", r.area.at(AreaDetail.LESS), 1, state = "done")
        assertTrue(isTaken(ph.book.all + twin, less), "one of that shape is there under another id")
        assertTrue(isTaken(ph.book.all + twin.copy(id = less.id, pack = "a.pmtiles"), less), "a map file has the id, which the save would refuse")
        assertFalse(isTaken(ph.book.all + twin.copy(pack = "a.pmtiles"), less), "a map file of that shape is another thing")
        // The detail that waits is chosen again: the same record, which its Start then begins.
        val waits = r.copy(raise = Areas.Record.Raise.of(r.area.at(AreaDetail.LESS), deferred = true))
        val on = AreaEdit(waits, r.area) { true }
        assertEquals(listOf<Any>(true, r.id), listOf(on.changed, on.id))
        assertFalse(AreaEdit(waits, waits.stored) { true }.changed)
        assertEquals(r.id, askedRecord(waits, r.area, r.name, "home", 7L).id)
        // Saved with less detail, and with another shape: one record each time, and what it let go is gone.
        for (to in listOf(r.area.at(AreaDetail.LESS), one(AreaDetail.LESS))) {
            val was = if (ph.book.all.single().id == r.id) r else renamed(ph.book.all.single())
            val d = ph.edit(was, to)
            assertEquals(listOf(to.id), ph.book.all.map { it.id })
            assertTrue(d.freed > 0)
            ph.assertAsShown(d)
            ph.assertHeldIsWanted()
        }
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

        /** A tile that the block store takes for one. */
        fun bytesOf(l: BlockLayer, path: String): ByteArray {
            val text = path.padEnd(1_000, '.').toByteArray()
            return if (l == BlockLayer.ELEVATION) HEAD + text + END else byteArrayOf(0x1a, (text.size and 0x7f or 0x80).toByte(), (text.size ushr 7).toByte()) + text
        }
        val END = intArrayOf(0, 0, 0, 0, 0x49, 0x45, 0x4e, 0x44, 0xae, 0x42, 0x60, 0x82).map { it.toByte() }.toByteArray()
    }
}
