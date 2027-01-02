package io.github.jasondorjeshort.dystopo.app.areas

import io.github.jasondorjeshort.dystopo.app.blocks.BlockGather
import io.github.jasondorjeshort.dystopo.app.blocks.BlockStore
import io.github.jasondorjeshort.dystopo.app.horizon.OnlinePeaks
import io.github.jasondorjeshort.dystopo.app.online.BothStores
import io.github.jasondorjeshort.dystopo.app.online.Fetch
import io.github.jasondorjeshort.dystopo.app.online.LooseTiles
import io.github.jasondorjeshort.dystopo.app.online.SchemaMarks
import io.github.jasondorjeshort.dystopo.app.online.TileCache
import io.github.jasondorjeshort.dystopo.app.storage.ReplaceFile
import io.github.jasondorjeshort.dystopo.areas.AreaDetail
import io.github.jasondorjeshort.dystopo.areas.AreaManifest
import io.github.jasondorjeshort.dystopo.areas.AreaOfInterest
import io.github.jasondorjeshort.dystopo.areas.AreaPins
import io.github.jasondorjeshort.dystopo.areas.AreaPoint
import io.github.jasondorjeshort.dystopo.areas.AreaShape
import io.github.jasondorjeshort.dystopo.areas.BlockContent
import io.github.jasondorjeshort.dystopo.areas.BlockKey
import io.github.jasondorjeshort.dystopo.areas.BlockLayer
import io.github.jasondorjeshort.dystopo.areas.BlockPlan
import io.github.jasondorjeshort.dystopo.areas.BlockRelease
import io.github.jasondorjeshort.dystopo.areas.BlockSet
import io.github.jasondorjeshort.dystopo.areas.BlockTile
import io.github.jasondorjeshort.dystopo.areas.BlockTiles
import io.github.jasondorjeshort.dystopo.areas.BlockWant
import io.github.jasondorjeshort.dystopo.areas.Blocks
import io.github.jasondorjeshort.dystopo.areas.DetailChange
import io.github.jasondorjeshort.dystopo.areas.MapSchema
import io.github.jasondorjeshort.dystopo.areas.TileCover
import io.github.jasondorjeshort.dystopo.areas.TileSet
import io.github.jasondorjeshort.dystopo.areas.TilesItem
import io.github.jasondorjeshort.dystopo.geo.WebMercator
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * T221: what removing an area deletes ([removalMatcher] over the real [TileCache], in chunks with a counter), the row it
 * leaves until the tiles are gone ([removingLine], [rowsInPlace]) and the lines around it.
 */
class AreaRemovalTest {
    private val dir: File = Files.createTempDirectory("area-removal").toFile()

    @AfterTest
    fun cleanup() {
        dir.deleteRecursively()
    }

    // Two boxes on Rainier (public) that overlap: A's eastern half is B's western half.
    private val a = AreaOfInterest(AreaShape.Box(-121.80, 46.80, -121.74, 46.86), 15, 15)
    private val b = AreaOfInterest(AreaShape.Box(-121.77, 46.80, -121.71, 46.86), 15, 15)
    private val src = "10.0.2.2_8770/dem@d1"

    private fun keys(area: AreaOfInterest) = TileCover.of(area, 15).tiles().map { (x, y) -> "$src/15/$x/$y.png" }.toSet()

    private fun byPrefix(area: AreaOfInterest) =
        mapOf(src to TilesItem(AreaManifest.ROUTE_DEM, "png", "", mapOf(15 to TileCover.of(area, 15)), 0))

    @Test
    fun removingOneAreaKeepsTheTilesAnotherPinnedAreaShares() {
        // Area A has left the pins, as it has when Areas.remove clears; B is still pinned.
        val pins = AreaPins(listOf(AreaPins.cover(b)))
        val shared = keys(a).filter { pins.isPinned(it) }.toSet()
        val onlyA = keys(a) - shared
        val onlyB = keys(b) - keys(a)
        assertTrue(onlyA.isNotEmpty() && shared.isNotEmpty() && onlyB.isNotEmpty(), "the boxes overlap")
        assertTrue(shared.any { it in keys(b) }, "they share tiles of B's own")
        val elsewhere = "$src/15/1/1.png"
        val cache = TileCache(dir, 100_000_000)
        cache.keep = { pins.isPinned(it) }
        (onlyA + shared + onlyB + elsewhere).forEach { cache.put(it, ByteArray(10)) }
        val heard = ArrayList<Pair<Int, Int>>()
        val gone = cache.clearWhere(chunk = 3, onChunk = { d, t -> heard += d to t }, matches = removalMatcher(byPrefix(a), pins::isPinned))
        assertEquals(onlyA.size, gone)
        onlyA.forEach { assertFalse(cache.contains(it), "$it was only A's") }
        (shared + onlyB + elsewhere).forEach { assertTrue(cache.contains(it), "$it stays") }
        shared.forEach { assertTrue(File(dir, it).isFile, "$it stays on disk") }
        assertEquals(0 to onlyA.size, heard.first())
        assertEquals(onlyA.size to onlyA.size, heard.last())
        assertEquals(heard.map { it.first }.sorted(), heard.map { it.first }, "the counter only rises")
        assertTrue(heard.size > 2, "in chunks: $heard")
    }

    /** T573c: the names that two sky views read lie apart from the blocks; a Remove of one takes what the other did not read, also where the other's disc or a saved area lies over it, and no map tile. */
    @Test
    fun aRemovedPeakReadLeavesWhatAnotherReadHolds() {
        fun disc(lon: Double) = OnlinePeaks.areaFor(46.853, lon, 30_000.0, 10)
        val (one, other) = disc(-121.76) to disc(-121.40)
        fun tiles(a: AreaOfInterest) = (10..12).flatMap { z -> TileCover.of(a, z).tiles().map { (x, y) -> OnlinePeaks.Tile(z, x, y) } }
        fun keys(a: AreaOfInterest) = tiles(a).map { "s/peaks/${it.path}" }.toSet()
        val map = tiles(one).map { "s/osm/${it.path}" }.toSet()
        val cache = TileCache(dir, 100_000_000)
        (keys(one) + keys(other) + map).forEach { cache.put(it, ByteArray(10)) }
        val saved = AreaPins(listOf(AreaPins.cover(AreaOfInterest.around(AreaPoint(46.853, -121.90), 5_000.0, 8, 15))))
        fun remove(a: AreaOfInterest, left: List<AreaOfInterest>) {
            val item = TilesItem(OnlinePeaks.ROUTE, "pbf", "", OnlinePeaks.setsOf(tiles(a)), 0)
            val pins = AreaPins(left.map { AreaPins.cover(it) })
            val reads = left.map { setOf("s/peaks") to OnlinePeaks.setsOf(tiles(it)) }
            clearLeft(cache, mapOf("s/peaks" to item), { reads }, { pinnedBy(it, saved, pins) })
        }
        remove(one, listOf(other))
        val still = keys(one).filterTo(HashSet()) { cache.contains(it) }
        assertTrue(still.size in 1 until keys(one).size, "${still.size} of ${keys(one).size}")
        assertEquals(keys(one) intersect keys(other), still)
        assertTrue(keys(other).all { cache.contains(it) } && map.all { cache.contains(it) })
        remove(other, emptyList())
        assertTrue((keys(one) + keys(other)).none { cache.contains(it) } && map.all { cache.contains(it) })
    }

    private val disc = OnlinePeaks.areaFor(46.853, -121.76, 30_000.0, 10)
    private val discTiles = (10..12).flatMap { z -> TileCover.of(disc, z).tiles().map { (x, y) -> OnlinePeaks.Tile(z, x, y) } }

    /** T573c: a sky view's manifest may be gone (a full phone, a kill in its write): its names go all the same, and no map tile. */
    @Test
    fun aPeakReadWithoutItsManifestTakesItsNamesAndNoMapTile() {
        val (names, map) = listOf("peaks", "osm").map { route -> discTiles.map { "s/$route/${it.path}" } }
        val cache = TileCache(dir, 100_000_000)
        (names + map).forEach { cache.put(it, ByteArray(10)) }
        val view = Areas.Record(id = disc.id, name = "view", area = disc, createdAt = 1)
        val items = itemsAtRemove(view, null) { AreaDownload.localManifest(it.area, "http://server.test") }!!
        clearLeft(cache, items.associateBy { "s/${it.route}" }, { emptyList() }, { false })
        assertEquals(emptyList(), names.filter { cache.contains(it) })
        assertEquals(emptyList(), map.filterNot { cache.contains(it) })
    }

    /** T573c: whatever a sky view's list names, a map tile that an area holds stays. */
    @Test
    fun aRemovedPeakReadAsksThePinsForAMapTile() {
        val saved = AreaPins(listOf(AreaPins.cover(AreaOfInterest.around(AreaPoint(46.853, -121.76), 5_000.0, 8, 15))))
        val stays = keptAtRemove(emptyList()) { pinnedBy(it, saved, AreaPins(listOf(AreaPins.cover(disc)))) }
        val (mine, rest) = discTiles.map { "s/osm/${it.path}" }.partition(saved::isPinned)
        assertTrue(mine.isNotEmpty() && rest.isNotEmpty())
        assertTrue(mine.all(stays) && rest.none(stays))
        assertTrue(discTiles.none { stays("s/peaks/${it.path}") }, "of the names the other reads decide alone")
    }

    /** T573c: another view that reads more while the first one goes finds names here and lists them: they stay from then on. */
    @Test
    fun aViewThatReadsMoreDuringTheRemovalKeepsWhatItTookOver() {
        val cache = TileCache(dir, 100_000_000)
        val keys = discTiles.map { "s/peaks/${it.path}" }
        keys.forEach { cache.put(it, ByteArray(10)) }
        var other = emptyList<Pair<Set<String>, Map<Int, TileSet>>>()
        val item = TilesItem(OnlinePeaks.ROUTE, "pbf", "", OnlinePeaks.setsOf(discTiles), 0)
        clearLeft(cache, mapOf("s/peaks" to item), { other }, { false }, chunk = 2) { done, _ -> if (done == 2) other = listOf(setOf("s/peaks") to OnlinePeaks.setsOf(discTiles)) }
        val gone = keys.count { !cache.contains(it) }
        assertTrue(gone in 2..4, "$gone of ${keys.size}")
    }

    /** T573c: the same sky view pressed again while its Remove goes on is a new row of the same id: its names and its list of tiles are its own. */
    @Test
    fun theSameViewMadeAgainDuringItsRemovalKeepsItsNames() {
        val cache = TileCache(dir, 100_000_000)
        val keys = discTiles.map { "s/peaks/${it.path}" }
        keys.forEach { cache.put(it, ByteArray(10)) }
        val gone = Areas.Record(id = disc.id, name = "view", area = disc, createdAt = 1)
        var now = emptyList<Areas.Record>()
        assertTrue(ownManifest(gone, now))
        val item = TilesItem(OnlinePeaks.ROUTE, "pbf", "", OnlinePeaks.setsOf(discTiles), 0)
        val reads = { viewsWithout(gone, now).map { setOf("s/peaks") to OnlinePeaks.setsOf(discTiles) } }
        clearLeft(cache, mapOf("s/peaks" to item), reads, { false }, chunk = 2) { done, _ -> if (done == 2) now = listOf(gone.copy(bytes = 1)) } // of the same time too: the read began before the Remove
        assertEquals(1, now.size)
        val left = keys.count { cache.contains(it) }
        assertTrue(left in keys.size - 4..keys.size - 2, "$left of ${keys.size}")
        assertFalse(ownManifest(gone, now), "the file under this id is the new row's")
    }

    @Test
    fun aTilePinnedDuringTheRemovalStays() {
        val cache = TileCache(dir, 100_000_000)
        val ks = (0 until 10).map { "$src/15/$it/1.png" }
        ks.forEach { cache.put(it, ByteArray(10)) }
        var pinned = emptySet<String>()
        val gone = cache.clearWhere(chunk = 2, onChunk = { d, _ -> if (d == 2) pinned = setOf(ks.last()) }) { it !in pinned }
        assertEquals(9, gone, "the first pass counted ten; one was pinned before its chunk came")
        assertTrue(cache.contains(ks.last()))
        assertEquals(1, cache.size)
    }

    @Test
    fun clearWhereAsksARefusedKeyOnce() { // OnlineFetcher's version change counts what it refuses in its predicate
        val cache = TileCache(dir, 100_000_000)
        cache.put("a/1/0/0.png", ByteArray(1))
        cache.put("b/1/0/0.png", ByteArray(1))
        var refused = 0
        val gone = cache.clearWhere { k -> if (k.startsWith("b")) { refused++; false } else true }
        assertEquals(1, gone)
        assertEquals(1, refused)
    }

    @Test
    fun theRowReadsRemovingWithItsCount() {
        assertEquals("Removing", removingLine(0, null))
        assertEquals("Removing", removingLine(0, 0))
        assertEquals("Removing: 0 of 1 tile", removingLine(0, 1))
        assertEquals("Removing: 1,200 of 4,000 tiles", removingLine(1200, 4000))
    }

    private fun rec(id: String, at: Long) = Areas.Record(id = id, name = id, area = a, createdAt = at)

    @Test
    fun aRemovingRowStaysWhereItWas() {
        val one = rec("one", 1)
        val three = rec("three", 3)
        val two = Areas.Removal(rec("two", 2), 10)
        val four = Areas.Removal(rec("four", 4), 11)
        assertEquals(listOf<Any>(one, two, three, four), rowsInPlace(listOf(one, three), listOf(four, two)))
        assertEquals(listOf<Any>(two), rowsInPlace(emptyList(), listOf(two)))
    }

    @Test
    fun theRoutesReadARemovalAsTheRowDoes() {
        val j = removalJson(Areas.Removal(rec("one", 1), 1000, 256, 512), now = 1500)
        assertEquals("removing", j["state"])
        assertEquals("one", j["id"])
        assertEquals(mapOf("done" to 256, "total" to 512, "line" to "Removing: 256 of 512 tiles", "ms" to 500L), j["removing"])
    }

    @Test
    fun oneFailedTileIsSingular() {
        assertEquals("1 tile could not be fetched.", failedTilesLine(1))
        assertEquals("3 tiles could not be fetched.", failedTilesLine(3))
    }

    @Test
    fun aRowOpensToItsZoomsAndBounds() {
        val medium = AreaOfInterest(AreaShape.Corridor(listOf(AreaPoint(46.7859, -121.7356)), 500.0), 8, 14, demMaxZoom = 13)
        val lines = areaDetailLines(medium)
        assertEquals("Zooms z8-14, elevation to z13", lines[0])
        assertTrue(lines[1].startsWith("Bounds 46.7"), lines[1])
        assertEquals(listOf("Zooms z15-15", "Bounds 46.80, -121.80 to 46.86, -121.74"), areaDetailLines(a))
    }

    // T572a: the same for the areas' blocks. Two boxes in the middle of neighbouring z11 squares on Rainier, a z11 square's cells each.

    private fun square(x: Int, top: Int = 14, id: String = "x$x") = Areas.Record(
        id, id, AreaOfInterest(AreaShape.Box(WebMercator.xToLon(x + 0.45, 11), WebMercator.yToLat(720.55, 11), WebMercator.xToLon(x + 0.55, 11), WebMercator.yToLat(720.45, 11)), 11, top), createdAt = 1, source = "s", state = "done",
    )

    private val map = BlockKey(BlockLayer.MAP, 11, 330, 720)

    /** One phone: its list of areas, its blocks and its loose tiles. */
    private inner class Phone(var list: List<Areas.Record>, onStep: (String) -> Unit = {}) {
        val store = BlockStore(File(dir, "blocks${list.hashCode()}-${System.nanoTime()}"), rename = { a, b -> ReplaceFile.atomicRename(a, b); onStep("RENAMED") }, syncFolder = {})
        val cache = TileCache(File(dir, "tiles${System.nanoTime()}"), 100_000_000)
        val held = BothStores(store, LooseTiles(cache, { CachedRows().also { r -> cache.forEachKey { r.add(it) } } }) { NoMarks })
        /** How the list was read. */
        var state: (List<Areas.Record>) -> ListState = { ListState(it, ready = true, partlyRead = false, unreadable = 0) }
        val wants = WantedBlocks { state(list).known }
        fun plan() = wants.now().let { BlockPlan(it.most.takeIf { state(list).mayRelease }, it.generation, System.currentTimeMillis(), copies = { emptyList() }, offer = { null }) }
        fun gather(fetch: (BlockGather.Tile) -> Fetch) = BlockGather(store, held, { wants.now().let { BlockGather.Wanted(it.commits, it.generation) } }, { "s/${it.route}@v1" },
            fetch = { tiles, answer -> for (t in tiles) if (!answer(t, fetch(t))) break }, dropLoose = { l -> l.forEach { cache.remove(it) } }, room = { 1L shl 40 }, now = { 5_000 })

        /** What a Remove or less detail does: [change] to the list, then the release. */
        fun release(only: (BlockStore.Held) -> Boolean = { true }, onChunk: (Int, Int) -> Unit = { _, _ -> }, change: (List<Areas.Record>) -> List<Areas.Record>): Int {
            val before = wants.now()
            list = change(list)
            val after = wants.now()
            return freeBlocks(store, BlockRelease.of(before.most!!, after.most!!, after.generation), ::plan, this, only, onChunk)
        }
        fun save(key: BlockKey, depth: Int = key.deepest, version: String = "v1") = store.commit(content(key, depth, version))
        fun depths(key: BlockKey) = store.copies(key).map { it.copy.depth }
    }

    private object NoMarks : SchemaMarks {
        override fun mark(tileKey: String, schema: MapSchema) {}
        override fun schemaOf(tileKey: String): MapSchema? = null
    }

    private fun content(key: BlockKey, depth: Int, version: String = "v1"): BlockContent {
        val t = HashMap<Int, BlockTile>()
        BlockTiles.forEach(key, depth) { z, x, y -> t[BlockTiles.index(key, z, x, y)] = BlockTile(byteArrayOf(z.toByte(), x.toByte(), y.toByte()), if (key.layer == BlockLayer.MAP) MapSchema.OUTDOORS else MapSchema.UNKNOWN) }
        val meta = BlockGather.metaOf("s/${key.layer.route}@$version")
        return if (key.layer == BlockLayer.MAP) BlockContent(key, meta, 10, t) else BlockContent(key, meta, 10, t, depth)
    }

    private fun hit(t: BlockGather.Tile) = Fetch.Hit(byteArrayOf(t.z.toByte(), t.x.toByte(), t.y.toByte()), cached = false, source = "s", copy = t.copy, schema = MapSchema.OUTDOORS)

    @Test
    fun aRemoveTakesTheBlocksNobodyWantsAndLeavesTheOthers() {
        // The two share the coarser cells: a z12 cell is as wide as four z11 squares.
        val phone = Phone(listOf(square(330), square(331)))
        val east = BlockKey(BlockLayer.MAP, 11, 331, 720)
        val dem = BlockKey(BlockLayer.ELEVATION, 13, 1322, 2882)
        val trunk = BlockKey(BlockLayer.ELEVATION, 12, 661, 1441)
        listOf(map, east, dem, trunk).forEach { phone.save(it) }
        val heard = ArrayList<Pair<Int, Int>>()
        val gone = phone.release(onChunk = { d, t -> heard += d to t }) { l -> l.filter { it.id != "x330" } }
        assertEquals(listOf<Int?>(13), phone.depths(map), "the other area's cells reach over it to z13")
        assertEquals(listOf<Int?>(14), phone.depths(east))
        assertEquals(emptyList(), phone.depths(dem))
        assertEquals(64 + BlockTiles.whole(dem, 15).count, gone, "the map's z14 and the elevation")
        assertEquals(gone to gone, heard.last())
        assertEquals(heard.map { it.first }.sorted(), heard.map { it.first })
        phone.release { emptyList() }
        assertEquals(emptyList(), phone.store.all().map { it.id }, "with the last area everything goes")
    }

    /** T573a: what a Remove writes down is all that any download of the area may have brought, the whole cells of older ones too: what is not named stays for good. */
    @Test
    fun aRemoveNamesTheOlderReachToo() {
        val (x, y) = square(330) to square(331)
        val wants = WantedBlocks { listOf(x, y) }
        fun rows(s: BlockSet) = s.walk().toMap()
        assertEquals(rows(wants.now().most!!), rows(wants.most(listOf(x, y))))
        assertEquals(rows(wants.of(x)), rows(wants.most(listOf(x))))
        assertFalse(wants.most(listOf(x)).minus(Blocks.wanted(listOfNotNull(keptAsk(x)), Blocks.ELEVATION_TOP)).isEmpty, "cells reach further than blocks")
        assertTrue(wants.most(listOf(x.copy(pack = "rainier"))).isEmpty)
        assertTrue(wants.most(emptyList()).isEmpty)
    }

    /** T573a: a Less area of an earlier build has squares beyond the margin of today. They stay while it stands, whatever else is removed, and go with it. */
    @Test
    fun whatAnOlderMarginBroughtStaysWithItsAreaAndGoesWithIt() {
        val less = square(330).copy(area = AreaOfInterest(AreaShape.Box(WebMercator.xToLon(330.15, 11), WebMercator.yToLat(720.55, 11), WebMercator.xToLon(330.25, 11), WebMercator.yToLat(720.45, 11)), 8, 13))
        val beyond = BlockKey(BlockLayer.MAP, 11, 329, 720)
        val dem = BlockKey(BlockLayer.ELEVATION, 13, 1319, 2882)
        assertTrue(TileCover.of(less.area, 13, margin = 1).contains(1319, 2882))
        Blocks.wanted(listOfNotNull(keptAsk(less)), Blocks.ELEVATION_TOP).let { w -> assertEquals(listOf(null, null, 13), listOf(beyond, dem, map).map(w::depth)) }
        val phone = Phone(listOf(less, square(329)))
        listOf(map, beyond, dem).forEach { phone.save(it, 13) }
        phone.release { l -> l.filter { it.id != "x329" } }
        assertEquals(listOf(listOf<Int?>(13), listOf<Int?>(13), listOf<Int?>(13)), listOf(map, beyond, dem).map(phone::depths))
        phone.release { emptyList() }
        assertEquals(emptyList(), phone.store.all().map { it.id })
    }

    /** T573a: an area leaves the list, or gets another id, through the log of releases alone; only a new one that did not fit goes without. */
    @Test
    fun onlyTheLogTakesAnAreaOffTheList() {
        fun text(name: String) = File("src/main/kotlin/io/github/jasondorjeshort/dystopo/app/areas/$name.kt").readText()
        fun String.times(of: String) = split(of).size - 1
        assertEquals(0, text("AreaRemoval").times("records.remove(") + text("AreaRemoval").times("changed()"))
        // T587: the second clear() is packBecomes's, which takes off nothing but a map file's own records (below).
        assertEquals(listOf(1, 2), text("Areas").let { listOf(it.times("records.remove("), it.times("records.clear()")) })
        assertEquals(1, text("Areas").substringAfter("fun packBecomes(").substringBefore("\n    }").times("records.clear()"))
        // Written down first, then the files.
        val remove = text("AreaRemoval").substringAfter("fun Areas.remove(").substringBefore("\n}")
        val order = listOf("letGo(", "AreaLoop.removed(", "manifestFile(r.id).delete()", "AreaLoop.free(", "clearLeft(").map { remove.indexOf(it) }
        assertEquals(order.sorted(), order)
        assertTrue(order.all { it >= 0 }, "$order")
    }

    /** T587: a map file that becomes an area needs no entry in the log: what leaves the list are records of that file, by which no block is wanted. */
    @Test
    fun aMapFileThatBecomesAnAreaLetsNoBlockGo() {
        val (own, other) = listOf(square(330), square(400))
        val file = square(330, id = "file").copy(pack = "rainier")
        val before = listOf(own, file, file.copy(id = "older"), other, square(500).copy(pack = "another"))
        val after = withPackAs(before, "rainier", square(330, id = "area").copy(pack = "mount"))
        assertEquals(listOf("file", "older"), before.map { it.id } - after.map { it.id }.toSet())
        assertTrue(listOf(own, other).all { it in after }, "every area drawn by hand is still there")
        val wants = WantedBlocks { emptyList() }
        assertFalse(wants.most(before).isEmpty)
        assertTrue(wants.most(before).minus(wants.most(after)).isEmpty)
    }

    /** T573a: whoever writes an entry down for himself gives it back at his end, however he ends, or nobody deletes before the next start. */
    @Test
    fun anEntryIsGivenBackHoweverItsCallerEnds() {
        for ((of, file) in listOf("fun Areas.remove(" to "AreaRemoval", "fun Areas.reshaped(" to "AreaEdit"))
            assertTrue("letGo?.let(AreaLoop::giveBack)" in File("src/main/kotlin/io/github/jasondorjeshort/dystopo/app/areas/$file.kt").readText().substringAfter(of).substringBefore("\n}").substringAfterLast("} finally {", ""), of)
    }

    /** T573a: added detail that waited, and then the detail between: some comes and some goes. What goes is let go, as with less detail alone. */
    @Test
    fun aChangeThatAddsAndDropsLetsGoWhatItDrops() {
        val shape = AreaOfInterest(AreaShape.Box(-121.80, 46.80, -121.70, 46.86), 8, 13)
        fun at(d: AreaDetail) = square(330).copy(id = d.key, area = shape.at(d))
        val wants = WantedBlocks { emptyList() }
        fun gone(from: AreaDetail, to: AreaDetail) = wants.most(listOf(at(from))).minus(wants.most(listOf(at(to))))
        val c = DetailChange.of(shape.at(AreaDetail.LESS), shape.at(AreaDetail.MEDIUM), demLo = 8, current = shape.at(AreaDetail.FULL))
        assertTrue(c.raise && c.lower, "it adds the map's z14 and drops the elevation's z14 and z15")
        assertFalse(gone(AreaDetail.FULL, AreaDetail.MEDIUM).isEmpty)
        assertTrue(gone(AreaDetail.LESS, AreaDetail.FULL).isEmpty, "more detail names nothing by itself")
        // So the act asks no more than that.
        val areas = File("src/main/kotlin/io/github/jasondorjeshort/dystopo/app/areas/Areas.kt").readText()
        assertTrue("letGo(kind, old.id, done = " in areas, "the sets alone say what goes")
    }

    /** T573a: the tiles of an area that an act took off the list stay until that is on the disk, and so do those of one it changed. */
    @Test
    fun bothListsPinWhileOneIsNotSaved() {
        val (x, y) = listOf(square(330), square(400))
        val less = square(330, top = 13, id = "less")
        assertEquals(listOf(x, y), pinning(listOf(y), listOf(x, y)))
        assertEquals(listOf(x, y, less), pinning(listOf(less, y), listOf(x, y)))
        assertEquals(listOf(x, y), pinning(listOf(x, y), listOf(x, y)))
        assertEquals(listOf(x, y), pinning(listOf(x, y), emptyList()))
    }

    /** T573a: how long an act holds the list, with the largest areas there are: it makes what the area wants at its new detail under the lock. */
    @Test
    fun anActOverACountryDoesNotHoldTheListLong() {
        fun of(code: String, d: AreaDetail) = square(330).copy(id = "$code-${d.key}", area = countryArea(io.github.jasondorjeshort.dystopo.boundaries.Countries.byCode(code)!!, d)!!)
        val said = ArrayList<String>()
        var longest = 0L
        for (code in listOf("FRA", "USA")) {
            var recs = listOf(of(code, AreaDetail.FULL), of("AND", AreaDetail.FULL), square(330))
            val wants = WantedBlocks { recs }
            val t = System.nanoTime()
            wants.most(recs)
            val first = (System.nanoTime() - t) / 1_000_000
            val at = File(dir, "act-$code")
            val list = object : ReleaseList<List<Areas.Record>> {
                override val lock = Any()
                override fun list() = recs
                override fun put(list: List<Areas.Record>, beside: List<Areas.Record>?) { recs = list }
                override fun has(list: List<Areas.Record>, record: String) = list.any { it.id == record }
                override val nextCount = 1L
                override fun save() = Unit
                override fun saved() = ReleaseList.Saved(emptySet(), 1)
                override val saveBytes = 100L
                override fun wanted(list: List<Areas.Record>) = wants.most(list)
                override fun wanted(list: List<Areas.Record>, record: String) = wants.most(list.filter { it.id == record })
            }
            val log = ReleaseLog(File(at, "releases"), list)
            fun timed(what: String, record: String, change: (List<Areas.Record>) -> List<Areas.Record>) {
                val t0 = System.nanoTime()
                val e = (log.act(ReleaseLog.Kind.DETAIL, record, change = change) as ReleaseLog.Outcome.Done).entry!!
                val ms = (System.nanoTime() - t0) / 1_000_000
                longest = maxOf(longest, ms)
                said += "$code $what $ms ms, entry ${File(at, "releases/${e.name}").length() / 1024} kB"
            }
            said += "$code its wants made first $first ms"
            val less = of(code, AreaDetail.MEDIUM)
            timed("less detail", "$code-full") { l -> l.map { if (it.id == "$code-full") less else it } }
            timed("Remove", less.id) { l -> l.filter { it.id != less.id } }
        }
        assertTrue(longest < 2_000, "$said") // loose: a change of the cost, not the pace of the machine
    }

    @Test
    fun stagedTilesAreFreedAndCutToo() {
        val phone = Phone(listOf(square(330)))
        phone.save(map, version = "v0")
        val c = content(map, 14)
        phone.store.stage(BlockContent(map, c.meta, 10, c.tiles.filterKeys { it != 0 }))
        phone.release { l -> l.map { square(330, top = 13, id = it.id) } } // less detail
        assertEquals(listOf<Int?>(13), phone.depths(map))
        assertEquals(20, phone.store.staged(map).single().let { phone.store.tilesOf(it).count }, "z12 and z13 stay")
        phone.release { emptyList() }
        assertTrue(phone.store.isEmpty)
    }

    @Test
    fun aNewAreaKeepsTheBlockItJustSkipped() {
        val phone = Phone(listOf(square(330)))
        val dems = (0 until 16).map { BlockKey(BlockLayer.ELEVATION, 13, 1320 + it % 4, 2880 + it / 4) }
        dems.forEach { phone.save(it, 14) }
        // While the removal runs, the user downloads the same ground: its walk finds what is there and skips it.
        var skipped = emptySet<BlockKey>()
        phone.release(onChunk = { d, _ -> if (d > 0 && skipped.isEmpty()) {
            phone.list = listOf(square(330, id = "again"))
            skipped = dems.filter { phone.depths(it) == listOf<Int?>(14) }.toSet()
        } }) { emptyList() }
        assertTrue(skipped.isNotEmpty() && skipped.size < dems.size, "the removal was in the middle: ${skipped.size}")
        assertEquals(skipped, dems.filter { phone.depths(it) == listOf<Int?>(14) }.toSet())
    }

    /** The same from another thread, at the worst moment: the removal has asked what is wanted and has not deleted yet. */
    @Test
    fun anAreaThatComesWhileAPartIsDeletedWaitsForIt() {
        val phone = Phone(listOf(square(330)))
        val dems = (0 until 16).map { BlockKey(BlockLayer.ELEVATION, 13, 1320 + it % 4, 2880 + it / 4) }
        dems.forEach { phone.save(it, 14) }
        fun there() = dems.filter { phone.depths(it) == listOf<Int?>(14) }.toSet()
        val before = phone.wants.now()
        phone.list = emptyList()
        val after = phone.wants.now()
        var seen = emptySet<BlockKey>()
        val comes = Thread { synchronized(phone) { phone.list = listOf(square(330, id = "again")); seen = there() } }
        var asks = 0
        freeBlocks(
            phone.store, BlockRelease.of(before.most!!, after.most!!, after.generation), { phone.plan().also { if (++asks == 2) { comes.start(); comes.join(300) } } }, phone,
            onChunk = { d, _ -> if (d > 0) comes.join(20_000) },
        )
        assertTrue(seen.isNotEmpty())
        assertEquals(seen, there(), "what the new area found is still there")
    }

    @Test
    fun aCutAnAreaCameForIsTakenBack() {
        lateinit var phone: Phone
        var came = false
        phone = Phone(listOf(square(330))) { if (came) phone.list = listOf(square(330, id = "again")) }
        phone.save(map)
        came = true
        phone.release { l -> l.map { square(330, top = 13, id = it.id) } }
        assertEquals(listOf<Int?>(14), phone.depths(map), "the whole file stays, the shorter one goes")
    }

    @Test
    fun aCancelledJobStagesNothingForNobody() {
        val phone = Phone(listOf(square(330)))
        val gather = phone.gather { t -> if (t.z == 13) { phone.release { emptyList() }; Fetch.Unavailable("cancelled") } else hit(t) }
        assertEquals(BlockGather.State.DROPPED, gather.gather(BlockWant(map, BlockTiles.whole(map, 14))).state)
        assertTrue(phone.store.isEmpty)
    }

    @Test
    fun aWriteThatLandsAfterTheRemovalGoes() {
        for (staged in listOf(false, true)) {
            lateinit var phone: Phone
            phone = Phone(listOf(square(330))) { if (phone.list.isNotEmpty()) phone.release { emptyList() } }
            val gather = phone.gather { t -> if (staged && t.z == 14) Fetch.Unavailable("no answer") else hit(t) }
            assertEquals(BlockGather.State.DROPPED, gather.gather(BlockWant(map, BlockTiles.whole(map, 14))).state, "staged $staged")
            assertTrue(phone.store.isEmpty, "staged $staged")
        }
    }

    /** An old area goes while a new one over the same ground is not finished: the loose tiles it will take stay. */
    @Test
    fun theUnfinishedAreaKeepsWhatItWillTake() {
        val r = square(330)
        val key = "s/osm@v1/14/2643/5763.pbf"
        val item = mapOf("s/osm@v1" to TilesItem(AreaManifest.ROUTE_OSM, "pbf", "", mapOf(14 to TileCover.of(r.area, 14, 1)), 0))
        val inBlocks = r.copy(blocksOnly = true)
        val rows = linkedMapOf(
            "in blocks alone" to (inBlocks to true), "with loose tiles" to (r to false), "asked for again" to (inBlocks.copy(state = "partial") to false),
            "a raise waits" to (inBlocks.copy(raise = Areas.Record.Raise(11, 13, null, false)) to false),
        )
        for ((what, row) in rows) {
            val pins = AreaPins(listOf(Areas.pinCover(r.area)), inBlocks = listOf(row.first.needsNoLoose)) // as [Areas] makes them
            assertEquals(row.second, removalMatcher(item, pins::isPinned)(key), what)
        }
    }

    @Test
    fun anUnreadableListLetsNothingGo() {
        val phone = Phone(listOf(square(330)))
        phone.save(map)
        val before = phone.wants.now()
        phone.list = emptyList()
        val after = phone.wants.now()
        val whole = phone.state
        fun free() = freeBlocks(phone.store, BlockRelease.of(before.most!!, after.most!!, after.generation), phone::plan, phone)
        val gone = ArrayList<String>()
        for ((what, state) in linkedMapOf<String, (List<Areas.Record>) -> ListState>(
            "not read yet" to { ListState(it, ready = false, partlyRead = false, unreadable = 0) },
            "read in part" to { ListState(it, ready = true, partlyRead = true, unreadable = 0) },
            "an entry nobody can read" to { ListState(it, ready = true, partlyRead = false, unreadable = 1) },
        )) {
            phone.state = state
            if (free() != 0 || phone.depths(map) != listOf<Int?>(14)) { gone += what; phone.save(map) }
        }
        assertEquals(emptyList(), gone.toList())
        phone.state = { ListState(it, ready = true, partlyRead = true, unreadable = 0) }
        assertNull(phone.wants.now().commits, "nor is a commit refused")
        phone.state = whole
        assertEquals(85, free())
    }

    /** What an area counts, by the tiles in the files. */
    @Test
    fun theBytesOfBlocksAreCountedByLevel() {
        val phone = Phone(listOf(square(330)))
        val whole = phone.save(map)
        assertEquals(whole.bytes, phone.store.totals.saved)
        val mine = phone.wants.of(square(330))
        val any = { _: BlockLayer, _: String -> true }
        assertEquals(whole.bytes, blockBytes(phone.store, mine, any))
        assertEquals(0L, blockBytes(phone.store, mine, { _, c -> c == "t/osm" }))
        val c = content(map, 12, "v2")
        val staged = phone.store.stage(c)
        assertEquals(staged.bytes, phone.store.totals.staged)
        phone.store.delete(whole.id)
        assertEquals(0L, phone.store.totals.saved)
        phone.store.reload()
        assertEquals(staged.bytes, phone.store.totals.staged)
    }

    /** T586: a tile seen from another phone in use is no part of an area whose tiles are all in blocks. */
    @Test
    fun whatWasSeenFromAnotherPhoneIsNotInTheSizeOfAnAreaInBlocks() {
        val item = byPrefix(a).values.first()
        val under = mapOf("srv_80/dem" to item, "srv_80/dem@v2" to item, "10.0.2.16_8841/dem" to item)
        val phones = setOf("10.0.2.16_8841")
        assertEquals(setOf("srv_80/dem", "srv_80/dem@v2"), countedPrefixes(under, phones, blocksOnly = true).keys)
        assertEquals(under, countedPrefixes(under, phones, blocksOnly = false), "an older area may have come through one")
        assertEquals(under, countedPrefixes(under, emptySet(), blocksOnly = true))
    }
}
