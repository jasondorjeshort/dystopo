package io.github.jasondorjeshort.dystopo.app.search

import io.github.jasondorjeshort.dystopo.app.HeldTiles
import io.github.jasondorjeshort.dystopo.app.areas.Areas
import io.github.jasondorjeshort.dystopo.app.online.OnlineFetcher
import io.github.jasondorjeshort.dystopo.areas.AreaManifest
import io.github.jasondorjeshort.dystopo.areas.AreaOfInterest
import io.github.jasondorjeshort.dystopo.areas.AreaShape
import io.github.jasondorjeshort.dystopo.areas.BlockCopy
import io.github.jasondorjeshort.dystopo.areas.BlockKey
import io.github.jasondorjeshort.dystopo.areas.BlockLayer
import io.github.jasondorjeshort.dystopo.areas.BlockTiles
import io.github.jasondorjeshort.dystopo.areas.MapSchema
import io.github.jasondorjeshort.dystopo.areas.TileSet
import io.github.jasondorjeshort.dystopo.geo.WebMercator
import io.github.jasondorjeshort.dystopo.mvt.Feature
import io.github.jasondorjeshort.dystopo.mvt.Geometry
import io.github.jasondorjeshort.dystopo.mvt.Layer
import io.github.jasondorjeshort.dystopo.mvt.TilePoint
import io.github.jasondorjeshort.dystopo.mvt.Value
import io.github.jasondorjeshort.dystopo.mvt.VectorTile
import io.github.jasondorjeshort.dystopo.packs.HeldPart
import io.github.jasondorjeshort.dystopo.packs.Holdings
import io.github.jasondorjeshort.dystopo.packs.PackBounds
import io.github.jasondorjeshort.dystopo.packs.VectorProfile
import io.github.jasondorjeshort.dystopo.search.ByteFeed
import io.github.jasondorjeshort.dystopo.search.MultiPackSearch
import io.github.jasondorjeshort.dystopo.search.PlaceKind
import io.github.jasondorjeshort.dystopo.search.SearchEntry
import io.github.jasondorjeshort.dystopo.search.SearchIndex
import io.github.jasondorjeshort.dystopo.search.SearchIndexBuilder
import io.github.jasondorjeshort.dystopo.search.SearchIndexScan
import io.github.jasondorjeshort.dystopo.search.SearchShard
import io.github.jasondorjeshort.dystopo.search.SearchSource
import io.github.jasondorjeshort.dystopo.search.ShardKey
import io.github.jasondorjeshort.dystopo.search.ShardSummary
import io.github.jasondorjeshort.dystopo.search.TileListSource
import java.io.File
import java.io.IOException
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * T580: search's shards on the phone ([PickedPlaces], [ShardRun], [ShardStore], [IndexCache]) over synthetic tiles at public places:
 * Paradise, Mount Rainier, and Chamonix, Mont Blanc.
 */
class SearchShardsAppTest {
    private val dir: File = Files.createTempDirectory("t580").toFile()

    @AfterTest
    fun cleanUp() { dir.deleteRecursively() }

    private class Place(val name: String, val lon: Double, val lat: Double) {
        fun tile(z: Int) = Triple(z, WebMercator.lonToX(lon, z).toInt(), WebMercator.latToY(lat, z).toInt())
    }

    private val paradise = Place("Paradise", -121.735, 46.786)
    private val longmire = Place("Longmire", -121.812, 46.750)
    private val chamonix = Place("Chamonix", 6.869, 45.924)

    /** A town's tile at zoom [z], as the public tiles have it. */
    private fun tile(p: Place, z: Int, name: String = p.name): ByteArray {
        val x = ((WebMercator.lonToX(p.lon, z) % 1) * 4096).toInt()
        val y = ((WebMercator.latToY(p.lat, z) % 1) * 4096).toInt()
        val f = Feature(null, mapOf("class" to Value.StringValue("village"), "name" to Value.StringValue(name)), Geometry.Points(listOf(TilePoint(x, y))))
        return VectorTile(listOf(Layer("place", listOf(f), 4096))).encode()
    }

    /** A copy on the phone: its tiles, which a test may change; a map when [map], else an area's down to zoom [to], fetched from [server]: areas with one [of] share a copy. */
    private class Copy(val name: String, val map: Boolean = false, val server: String = "srv", var version: String = "1", box: PackBounds = PackBounds(-122.2, 46.5, -121.3, 47.1), val to: Int = 14, val of: String = name) {
        val tiles = HashMap<Triple<Int, Int, Int>, ByteArray>()
        val holder = (if (map) "map:" else "area:") + name
        val copy get() = if (map) "map:$name@$version" else "$server-$of/osm@$version"
        val holding = Holdings.Holding(
            name, if (map) Holdings.Kind.MAP else Holdings.Kind.AREA, Holdings.Stored(0, to, box), null, VectorProfile.OPENMAPTILES, id = holder,
            cells = if (map) null else { _, z, x, y -> Triple(z, x, y) in tiles },
            parts = { key ->
                var t = BlockTiles()
                BlockTiles.forEach(key, minOf(key.holds, 14)) { z, x, y -> if (Triple(z, x, y) in tiles) t = t.plus(BlockTiles.index(key, z, x, y)) }
                if (t.count == 0) emptyList() else listOf(HeldPart(BlockCopy(copy, of, t.depth(key), 1), t, setOf(holder)))
            },
        )
    }

    private fun Copy.put(p: Place, name: String = p.name) = apply { for (z in 10..to) tiles[p.tile(z)] = tile(p, z, name) }

    /** The whole block around [p] and the tile above it, as in the middle of an area. */
    private fun Copy.whole(p: Place, name: String = p.name) = apply {
        val (z, x, y) = p.tile(11)
        BlockTiles.forEach(BlockKey(BlockLayer.MAP, z, x, y), to) { tz, tx, ty -> tiles[Triple(tz, tx, ty)] = VectorTile(listOf(Layer("place", emptyList(), 4096))).encode() }
        put(p, name)
    }

    /** An area around [chamonix]. */
    private fun abroad(name: String) = Copy(name, box = PackBounds(6.6, 45.7, 7.2, 46.1))

    private class Phone(val copies: List<Copy>, val browsed: Map<Triple<Int, Int, Int>, ByteArray> = emptyMap(), val whole: Map<String, Int> = emptyMap(), val sizes: LookSizes = LookSizes(null)) {
        val holdings = copies.map { it.holding }
        var asks = 0
        var onRead: () -> Unit = {}
        var reads = 0
        private fun of(copy: String, z: Int, x: Int, y: Int): ByteArray? { reads++; onRead(); return stored(copy, z, x, y) }
        private fun stored(copy: String, z: Int, x: Int, y: Int) = copies.firstNotNullOfOrNull { c -> c.tiles[Triple(z, x, y)].takeIf { c.copy == copy } }
        private val cache = if (browsed.isEmpty()) null else Holdings.Holding("cache", Holdings.Kind.CACHE, Holdings.Stored(0, 14), null, VectorProfile.OPENMAPTILES, cells = { _, z, x, y -> Triple(z, x, y) in browsed })
        private val held = HeldTiles(
            holdings.filter { it.kind == Holdings.Kind.MAP }, { holdings.filter { it.kind == Holdings.Kind.AREA } }, { cache },
            { _, path -> path.substringBefore('.').split('/').map { it.toInt() }.let { (z, x, y) -> browsed[Triple(z, x, y)] } }, sourceSet = true,
            readCopy = { copy, z, x, y, _ -> of(copy, z, x, y) }, readMap = { copy, _, z, x, y -> of(copy, z, x, y) }, mapCopy = { h, _ -> copies.first { it.holder == h.id }.copy }, schemaOf = { _, _, _, _ -> MapSchema.PUBLIC },
        )
        val picked get() = PickedPlaces(held, { Holdings.block(it, holdings) }, holdings, { h -> whole[h.id] ?: h.vector!!.maxZoom }, sizes) { t -> asks++; stored(t.copy, t.z, t.x, t.y)?.size?.toLong() }
    }

    private class Work(val admit: (SearchShard) -> List<Int>? = { it.zooms }) : ShardRun.Work {
        val built = ArrayList<String>()
        val read = ArrayList<ShardKey>()
        val refused = ArrayList<ShardKey>()
        val failed = ArrayList<Exception>()
        var onStep: () -> Unit = {}
        override fun checkpoint() = onStep()
        override fun admit(s: SearchShard, bytes: Map<Int, Long>) = admit.invoke(s)
        override fun built(s: SearchShard, index: SearchIndex, why: String, ms: Long) { built += "${s.key} $why" }
        override fun current(s: SearchShard, read: Boolean) { if (read) this.read += s.key }
        override fun refused(s: SearchShard) { refused += s.key }
        override fun failed(s: SearchShard, e: Exception) { failed += e }
    }

    private val store = ShardStore(File(dir, "shards"))
    private fun run(phone: () -> Phone, work: Work = Work(), store: ShardStore = this.store, budget: Long = 1L shl 20, moved: () -> Any? = { null }, asked: Map<String, Map<Int, TileSet>> = emptyMap(), rebuild: Boolean = false) =
        work to ShardRun(store, { phone().picked }, moved, { p, step -> p.look(store.all().keys, budget, asked, step) }, work).all(rebuild)

    private fun sources(store: ShardStore = this.store) = store.all().map { (k, sum) -> MultiPackSearch.Source("$k", sum::may, { false }) { store.read(k) } }
    private fun held(store: ShardStore = this.store) = store.all().map { (k, sum) -> PlaceFinder.Held("$k", "$k ${sum.key}", { sum }, sum.weight, { store.read(k) }) { store.scan(k, it) } }
    private fun find(q: String, store: ShardStore = this.store, last: List<MultiPackSearch.Source> = emptyList()) = MultiPackSearch.search(sources(store), q, 46.8, -121.7, 10, last = last).hits.map { it.hit.entry.name }

    // ---- one copy per place ----

    @Test
    fun groundAMapAndAnAreaHoldListsEachPlaceOnce() {
        val map = Copy("Rainier", map = true).put(paradise).put(longmire)
        // The area's tiles are of another day: the same place, 1.1 km off in the same tiles. Read from both copies it would be two.
        val area = Copy("Paradise tiles").put(Place("Paradise", -121.7495, 46.786))
        val phone = Phone(listOf(map, area))
        val (work, look) = run({ phone })
        val hit = MultiPackSearch.search(sources(), "paradise", 46.8, -121.7, 10).hits.single().hit.entry
        val (z, x, y) = paradise.tile(14)
        val first = Holdings.block(BlockKey.of(BlockLayer.MAP, z, x, y)!!, phone.holdings).parts.first().holders
        assertEquals(if (map.holder in first) -121.735 else -121.7495, hit.lon, 0.001, "from the copy the map draws")
        assertEquals(listOf("Longmire"), find("longmire"))
        assertEquals(1, look.plan.shards.size, "one shard for both: ${look.plan.shards}")
        assertEquals(1, work.built.size)
        assertEquals(setOf("map:Rainier", "area:Paradise tiles"), look.holders.keys)
        assertEquals(look.holders["map:Rainier"], look.holders["area:Paradise tiles"])
    }

    @Test
    fun aNameInEachOfTwoAreasIsFoundAndOneOnlyBrowsedLast() {
        val here = Copy("Paradise tiles").put(paradise, "Lost Creek")
        val far = abroad("Chamonix tiles").put(chamonix, "Lost Creek")
        val browsed = mapOf(longmire.tile(14) to tile(longmire, 14, "Lost Creek"))
        val phone = Phone(listOf(here, far), browsed)
        val (work, look) = run({ phone })
        assertEquals(2, look.plan.shards.size)
        assertEquals(2, work.built.size)
        // The map viewed earlier as the app indexes it and asks for it: its tiles alone, in the finder's second list.
        val present = CacheTiles.present(browsed.keys.asSequence().map { (z, x, y) -> "srv/osm/$z/$x/$y.pbf" }, listOf("srv/osm"))
        val viewed = SearchIndexBuilder(TileListSource("v", 14, 14, longmire.lat, present.mapValues { it.value.toList() }) { z, x, y -> browsed[Triple(z, x, y)] }, "v").build()
        val last = PlaceFinder.Held(CacheTiles.NAME, "v", { null }, 0, { viewed }) { null }
        val hits = finder().find("lost creek", longmire.lat, longmire.lon, 10, null, { false }) { held() to listOf(last) }.hits
        assertEquals(3, hits.size, "both areas' and the browsed one: $hits")
        assertEquals(CacheTiles.NAME, hits.last().pack, "last, though it is nearest")
        assertEquals(2, store.all().values.sumOf { it.entries }, "no shard has a browsed tile's place")
    }

    /** Two areas of one server have their tiles in one copy: beside the deeper one's ground the other's own deepest tiles are what there is. */
    @Test
    fun anAreaAtLessDetailKeepsItsNamesBesideOneAtMore() {
        val less = Copy("Around Rainier", of = "tiles", to = 13).put(longmire).put(paradise) // at z12 and above both are in one tile
        val more = Copy("Paradise tiles", of = "tiles").put(paradise)
        assertEquals(less.copy, more.copy)
        run({ Phone(listOf(less, more)) })
        assertEquals(listOf("Longmire"), find("longmire"))
        assertEquals(listOf("Paradise"), find("paradise"))
    }

    /** T386: while an area is raised to more detail, it has some of the new tiles, and its old ones whole. */
    @Test
    fun anAreaWhoseDetailIsRaisedKeepsItsNames() {
        val area = Copy("Around Rainier").put(longmire).put(paradise).apply { tiles -= longmire.tile(14) }
        run({ Phone(listOf(area), whole = mapOf(area.holder to 13)) })
        assertEquals(listOf("Longmire"), find("longmire"))
        assertEquals(listOf("Paradise"), find("paradise"))
    }

    /**
     * The same tiles, of which one more says what is there: another index, so another key and another stamp. T609: in a block that cannot be: what says
     * what is there follows from the tiles held, so a second area at less detail over them changes nothing. A wide tile is one
     * only where a map or an area ends at it.
     */
    @Test
    fun aShardIsNamedByItsLeavesToo() {
        val more = Copy("Paradise tiles", of = "tiles").put(paradise)
        class Named(val tiles: Map<Int, List<Long>>, val key: String, val stamp: String)
        fun named(p: PickedPlaces) = p.look(emptyList(), 1L shl 20).let { l -> l.plan.shards.single().let { s -> Named(l.plan.tiles(s.key), p.tiles(l.plan, s).key(), l.stamps.getValue(s.key)) } }
        val one = named(Phone(listOf(more)).picked)
        val less = named(Phone(listOf(more, Copy("Around Rainier", of = "tiles", to = 12).put(paradise))).picked)
        assertEquals(one.tiles, less.tiles)
        assertEquals(one.key, less.key)
        assertEquals(one.stamp, less.stamp, "no tile is read to find that out")
        val wide = named(Phone(listOf(more, Copy("Washington", of = "tiles", to = 10).put(paradise))).picked)
        assertEquals(one.tiles, wide.tiles)
        assertNotEquals(one.key, wide.key)
        assertNotEquals(one.stamp, wide.stamp)
    }

    /** T569: an area fetched from another server than the one set now is searched as any other. */
    @Test
    fun anAreaFromAnotherServerIsSearched() {
        val old = Copy("Paradise tiles", server = "another").put(paradise)
        val asked = mapOf(old.holder to mapOf(14 to TileSet(14).apply { paradise.tile(14).let { (_, x, y) -> add(x, y); add(x + 1, y) } }))
        val (_, look) = run({ Phone(listOf(old)) }, asked = asked)
        assertEquals(listOf("Paradise"), find("paradise"))
        assertEquals(mapOf(14 to 1), look.present[old.holder], "one of the two tiles it was to have")
    }

    // ---- what is built again ----

    @Test
    fun oneChangedBlockRebuildsItsShardOnly() {
        val here = Copy("Paradise tiles").put(paradise)
        val far = abroad("Chamonix tiles").put(chamonix)
        fun phone() = Phone(listOf(here, far))
        run({ phone() })
        assertEquals(emptyList(), run({ phone() }).first.built, "nothing changed")
        here.put(longmire)
        val (work, look) = run({ phone() })
        val changed = look.holders.getValue(here.holder).single()
        assertEquals(listOf("$changed its tiles changed"), work.built)
        assertEquals(listOf("Longmire"), find("longmire"))
        assertEquals(listOf("Chamonix"), find("chamonix"))
        // Also when a tile is stored anew under the same name: the version moved.
        paradise.tile(14).let { here.tiles[it] = tile(paradise, 14, "Paradise Inn") }
        here.version = "2"
        assertEquals(1, run({ phone() }).first.built.size)
        assertEquals(listOf("Paradise Inn"), find("paradise inn"))
    }

    /** What T572a does to every download: the same tiles under other names, in other files. Nothing is built, on a next start neither. */
    @Test
    fun theSameTilesInAnotherCopyRebuildNothing() {
        val loose = Copy("Paradise tiles").put(paradise).put(longmire)
        run({ Phone(listOf(loose)) })
        val before = store.all().mapValues { it.value.key }
        val block = Copy("Paradise tiles", server = "blocks", version = "7").also { it.tiles += loose.tiles }
        val work = run({ Phone(listOf(block)) }).first
        assertEquals(emptyList(), work.built)
        assertEquals(store.all().keys.toList(), work.read)
        assertEquals(before, store.all().mapValues { it.value.key })
        // The new names are remembered: the tiles are not read a second time.
        val again = Phone(listOf(block))
        run({ again }, store = ShardStore(store.dir))
        assertEquals(0, again.reads)
    }

    /** T609: a shard an app from before built, under the rules it had, is not taken for one of now: the same tiles are read anew. */
    @Test
    fun aShardOfTheOldRulesIsBuiltAnew() {
        val phone = { Phone(listOf(Copy("Paradise tiles").whole(paradise))) }
        val p = phone()
        val key = p.picked.look(emptyList(), 1L shl 20).plan.shards.single().key
        // The stamp as T580 wrote it: the rules' number, then the tile above the block and the block, each by what is held there.
        fun sha(s: String) = java.security.MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).take(16).joinToString("") { "%02x".format(it) }
        val units = listOf(10 to 1, 11 to 85).map { (z, n) -> paradise.tile(z).let { (_, x, y) -> BlockKey(BlockLayer.MAP, z, x, y) }.let { k -> k to sha(Holdings.block(k, p.holdings).id + "|$n") } }
        fun stamp(rules: Int) = sha("$rules|${SearchIndex.VERSION}|${io.github.jasondorjeshort.dystopo.areas.TileHash.VERSION}" + units.joinToString("") { (k, s) -> "|$k=$s" })
        store.put(key, index("of before", "Paradise Inn"), stamp(1), false)
        assertEquals(1, run(phone).first.built.size)
        assertEquals(listOf("Paradise"), find("paradise"))
        assertEquals(stamp(2), store[key]!!.stamp, "the recipe is the phone's own")
        // Nor are the bytes that were read of a block then.
        val sizes = LookSizes(null)
        units[1].let { (k, s) -> sizes.of(k.x, k.y, s) { 1L } }
        sizes.done()
        fun bytes(s: LookSizes) = Phone(phone().copies, sizes = s).picked.look(emptyList(), 1L shl 20).plan.shards.single().bytes
        assertEquals(bytes(LookSizes(null)), bytes(sizes))
    }

    /** T609: with z14 left out for want of memory the z13 tiles around an area are not all that says what is there: inside it is z12. */
    @Test
    fun aShardOfFewerZoomsKeepsThePlacesInsideAnArea() {
        val ring = Place("Ring", -121.475, 46.786) // 20 km east of Paradise
        val here = Copy("Paradise tiles").whole(paradise, "Lost Creek").apply { for (z in 10..13) tiles[ring.tile(z)] = tile(ring, z, "Lost Creek") }
        run({ Phone(listOf(here)) })
        assertEquals(listOf("Lost Creek", "Lost Creek"), find("lost creek"))
        val small = ShardStore(File(dir, "small"))
        val zooms = run({ Phone(listOf(here)) }, Work { it.zooms.dropLast(1) }, small).second.plan.shards.single().zooms
        assertEquals(listOf(13, 14), zooms.takeLast(2))
        assertEquals(listOf("Lost Creek", "Lost Creek"), find("lost creek", small))
    }

    @Test
    fun aRebuildBuildsEveryShardOnce() {
        val here = Copy("Paradise tiles").put(paradise)
        run({ Phone(listOf(here)) })
        assertEquals(listOf("requested"), run({ Phone(listOf(here)) }, rebuild = true).first.built.map { it.substringAfter(' ') })
    }

    /** The sizes of a block's tiles are asked once, and not again after a start, while the same tiles are there. */
    @Test
    fun aSecondLookAsksForNoTilesSize() {
        val file = File(dir, "shards/${LookSizes.NAME}")
        val here = Copy("Paradise tiles").put(paradise)
        val far = abroad("Chamonix tiles").put(chamonix)
        fun look(sizes: LookSizes = LookSizes(file)) = Phone(listOf(here, far), sizes = sizes).let { p -> p.picked.look(emptyList(), 1L shl 20) to p.asks }
        val (first, asks) = look()
        val again = LookSizes(file)
        val (second, fewer) = look(again)
        assertEquals(0, again.counted)
        assertTrue(fewer < asks, "$fewer of $asks: only the tiles above the blocks")
        assertEquals(first.plan.shards.map { it.key to it.bytes }, second.plan.shards.map { it.key to it.bytes })
        assertEquals(first.stamps, second.stamps)
        here.put(longmire)
        val third = LookSizes(file)
        assertTrue(look(third).first.plan.shards.sumOf { it.bytes } > first.plan.shards.sumOf { it.bytes })
        assertEquals(1, third.counted, "the block that changed")
        file.writeBytes(file.readBytes().also { it[20] = (it[20] + 1).toByte() })
        assertEquals(2, LookSizes(file).also { look(it) }.counted, "a damaged file is as none")
        assertTrue(ShardStore(file.parentFile).all().isEmpty() && file.isFile, "and it is no shard's")
    }

    // ---- the phone changes meanwhile ----

    @Test
    fun aRunIsBegunAnewFiveTimesAndNoMore() {
        val phone = Phone(listOf(Copy("Paradise tiles").put(paradise)))
        var begun = 0
        assertFailsWith<IOException> { run({ begun++; phone }, moved = { Any() }) }
        assertEquals(5, begun)
        assertEquals(emptyMap(), store.all())
        // Switched four times, it is done at the fifth.
        begun = 0
        val work = run({ begun++; phone }, moved = { if (begun < 4) Any() else null }).first
        assertEquals(5, begun)
        assertEquals(1, work.built.size)
    }

    @Test
    fun aMapOpenedAnewUnderABuildLeavesNoMapWithoutSearch() {
        val map = Copy("Rainier", map = true).put(paradise)
        var opened = Any()
        val closed = Phone(listOf(map))
        closed.onRead = { opened = Any(); throw IOException("the file is closed") } // switched while it was read
        val whole = Phone(listOf(map))
        var asked = 0
        val (work, _) = run({ if (asked++ == 0) closed else whole }, moved = { opened })
        assertEquals(emptyList(), work.failed)
        assertEquals(1, work.built.size)
        assertEquals(listOf("Paradise"), find("paradise"))
    }

    @Test
    fun aDamagedTileFailsItsShardAlone() {
        val here = Copy("Paradise tiles").put(paradise)
        val far = abroad("Chamonix tiles").put(chamonix)
        val phone = Phone(listOf(here, far))
        var reads = 0
        phone.onRead = { if (reads++ == 0) throw IOException("the disk") }
        val (work, _) = run({ phone })
        assertEquals(1, work.failed.size)
        assertEquals(1, work.built.size)
        assertEquals(1, run({ phone }).first.built.size, "and it is built at the next run")
    }

    @Test
    fun aTileThatArrivesUnderABuildIsFoundAtTheNextLook() {
        val here = Copy("Paradise tiles").put(paradise)
        val phone = Phone(listOf(here))
        phone.onRead = { phone.onRead = {}; here.tiles[longmire.tile(14)] = tile(longmire, 14) } // a tile of its own: at z10 both are in one
        run({ phone })
        assertEquals("", store.all().values.single().stamp, "built, but not known to be of what is held now")
        assertEquals(emptyList(), find("longmire"))
        assertEquals(1, run({ phone }).first.built.size)
        assertEquals(listOf("Longmire"), find("longmire"))
    }

    /** Tiles written anew under a build and put back after it: the index is of tiles that were there for a moment, and the phone holds what it held at the look. */
    @Test
    fun aTileRewrittenUnderABuildAndPutBackIsReadAgain() {
        val here = Copy("Paradise tiles").put(paradise)
        val phone = Phone(listOf(here))
        phone.onRead = { phone.onRead = {}; here.version = "2"; here.put(paradise, "Paradise Inn") }
        run({ phone })
        assertEquals(listOf("Paradise Inn"), find("paradise inn"), "built of what was read")
        here.version = "1"
        here.put(paradise)
        assertEquals(1, run({ phone }).first.built.size)
        assertEquals(emptyList(), find("paradise inn"))
        assertEquals(listOf("Paradise"), find("paradise"))
    }

    // ---- what answers meanwhile ----

    @Test
    fun theOldShardAnswersWhileItsNewOneIsBuiltAndWhenItIsRefused() {
        val here = Copy("Paradise tiles").put(paradise)
        run({ Phone(listOf(here)) })
        here.put(longmire)
        val during = Work().apply { onStep = { assertEquals(listOf("Paradise"), find("paradise")) } }
        val refused = run({ Phone(listOf(here)) }, Work { null }).first
        assertEquals(1, refused.refused.size)
        assertEquals(listOf("Paradise"), find("paradise"))
        assertEquals(1, run({ Phone(listOf(here)) }, during).first.built.size)
        assertEquals(listOf("Longmire"), find("longmire"))
    }

    @Test
    fun aShardTheMemoryDoesNotTakeWholeIsReadAtFewerZooms() {
        val here = Copy("Paradise tiles").whole(paradise)
        val phone = { Phone(listOf(here)) }
        run(phone, Work { it.zooms.dropLast(1) })
        val sum = store.all().values.single()
        assertTrue(sum.fewerZooms)
        assertEquals(listOf(10, 12), sum.zooms)
        assertEquals(listOf("Paradise"), find("paradise"))
        val still = run(phone, Work { it.zooms.dropLast(1) }).first
        assertEquals(emptyList(), still.built, "no more memory than before")
        assertEquals(emptyList(), run(phone, Work { null }).first.let { it.built + it.refused }, "nor when there is less: it stands for these tiles")
        assertEquals(1, run(phone).first.built.size, "and it is built when there is more")
        assertFalse(store.all().values.single().fewerZooms)
        assertEquals(listOf(10, 12, 14), store.all().values.single().zooms)
        assertEquals(emptyList(), run(phone).first.built)
    }

    @Test
    fun aShardThatSplitsAnswersUntilItsPartsAreThere() {
        val here = Copy("Paradise tiles").put(paradise).put(longmire)
        val whole = run({ Phone(listOf(here)) }).second.plan.shards.single()
        assertEquals(8, whole.key.z)
        val refused = run({ Phone(listOf(here)) }, Work { null }, budget = whole.bytes / 2).second
        assertTrue(refused.plan.shards.all { it.key.z > 8 })
        assertEquals(setOf(whole.key), store.all().keys)
        assertEquals(listOf("Paradise"), find("paradise"))
        val split = run({ Phone(listOf(here)) }, budget = whole.bytes / 2).second
        assertEquals(split.plan.keys, store.all().keys, "the whole one is gone")
        assertEquals(listOf("Paradise"), find("paradise"))
        assertEquals(listOf("Longmire"), find("longmire"))
    }

    @Test
    fun theShardsOfAMapSwitchedOffStay() {
        val map = Copy("Rainier", map = true).put(paradise)
        val far = abroad("Chamonix tiles").put(chamonix)
        run({ Phone(listOf(map, far)) })
        val (off, look) = run({ Phone(listOf(far)) })
        assertEquals(2, store.all().size)
        assertEquals(1, look.plan.shards.size)
        assertEquals(emptyList(), off.built)
        assertEquals(emptyList(), run({ Phone(listOf(map, far)) }).first.built, "on again: nothing to build")
    }

    // ---- storage ----

    private fun index(content: String, vararg names: String) =
        SearchIndex.of(names.map { SearchEntry(it, null, PlaceKind.VILLAGE, paradise.lon, paradise.lat, 60, 10, null) }, SearchSource("t", content, listOf(10, 12, 14), 0))

    private class Kill : Error("the app was killed")

    @Test
    fun killedAtAnyRenameEachShardIsTheOldOneOrTheNew() {
        val key = ShardKey(8, 41, 90)
        for (at in 1..2) {
            val d = File(dir, "kill$at")
            ShardStore(d).put(key, index("old", "Paradise"), "s1", false)
            var n = 0
            val dying = ShardStore(d, { from, to -> if (++n == at) throw Kill(); Files.move(from.toPath(), to.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING) })
            assertFailsWith<Kill> { dying.put(key, index("new", "Longmire"), "s2", false) }
            val after = ShardStore(d)
            val sum = assertNotNull(after[key])
            assertEquals(if (at == 1) "old" else "new", sum.key)
            assertEquals("", sum.stamp, "its tiles are read once to know")
            assertEquals(sum.key, after.read(key)!!.source.fingerprint)
            assertEquals(listOf(if (at == 1) "Paradise" else "Longmire"), find(if (at == 1) "paradise" else "longmire", after))
            assertTrue(d.list()!!.none { it.endsWith(".tmp") })
        }
    }

    @Test
    fun aDamagedFileIsNoShard() {
        val key = ShardKey(8, 41, 90)
        store.put(key, index("a", "Paradise"), "s", false)
        val f = File(store.dir, key.fileName)
        f.writeBytes(f.readBytes().also { it[it.size / 2] = (it[it.size / 2] + 1).toByte() })
        for (scan in listOf(false, true)) {
            val d = File(dir, "damaged$scan")
            store.dir.copyRecursively(d)
            val lost = ArrayList<ShardKey>()
            val after = ShardStore(d, lost = { lost += it })
            assertNotNull(after[key], "its summary is whole")
            assertNull(if (scan) after.scan(key) { SearchIndexScan.find("paradise", null, null, 5, open = it) } else after.read(key))
            assertNull(after[key])
            assertEquals(emptyList(), d.list()!!.toList())
            assertEquals(listOf(key), lost, "and it is asked for again")
        }
    }

    @Test
    fun aFullStorageLeavesWhatWasThere() {
        val here = Copy("Paradise tiles").put(paradise)
        val far = abroad("Chamonix tiles").put(chamonix)
        val phone = { Phone(listOf(here, far)) }
        run(phone)
        val before = store.all().mapValues { it.value.key }
        here.put(longmire)
        far.version = "2"
        far.put(chamonix, "Chamonix Sud")
        store.noSpace = true
        var admitted = 0
        val work = run(phone, Work { admitted++; it.zooms }).first
        assertEquals(2, work.failed.size)
        assertEquals(1, admitted, "after one that could not be saved none is built")
        assertEquals(before, store.all().mapValues { it.value.key })
        assertEquals(listOf("Paradise"), find("paradise"))
        assertTrue(store.dir.list()!!.none { it.endsWith(".tmp") })
        store.noSpace = false
        assertEquals(2, run(phone).first.built.size)
        assertEquals(listOf("Longmire"), find("longmire"))
    }

    // ---- the files from before, and those of nothing ----

    private fun old(vararg places: Place, from: Int = 12) = File(dir, "old-search.idx").apply {
        writeBytes(SearchIndex.of(places.map { SearchEntry(it.name, null, PlaceKind.VILLAGE, it.lon, it.lat, 60, from, null) }, SearchSource("t", "old", listOf(10, 12, 14), 0)).encode())
    }

    @Test
    fun anOldFileGoesOnlyWhenTheShardsHaveItsPlaces() {
        val here = Copy("Paradise tiles").put(paradise)
        val phone = { Phone(listOf(here)) }
        val file = old(paradise, longmire)
        val look = run(phone, Work { it.zooms.dropLast(1) }).second
        val keys = look.plan.keys
        var other = false // the holder's tiles are not those the file was built from
        val asked = ArrayList<String>()
        fun goes(id: String = here.holder, f: File = file, current: Set<ShardKey> = keys) = ShardRules.retires(id, f, look, current, store) { was -> asked += was; other }
        assertFalse(goes(), "a shard of fewer zooms has fewer places")
        run(phone)
        assertTrue(goes())
        assertFalse(goes(current = emptySet()), "not up to date")
        assertFalse(goes(id = "area:another"), "no shard at all")
        assertEquals(emptyList(), asked, "looked up only where a place is missing")
        assertFalse(goes(f = old(paradise, chamonix)), "a place where the shards read nothing")
        assertEquals(listOf("old"), asked)
        other = true
        assertTrue(goes(f = old(paradise, chamonix)), "the area was made smaller: the place is no longer held")
        assertFalse(goes(f = old(paradise, chamonix), current = emptySet()) || goes(id = "area:another", f = old(paradise, chamonix)), "its own shards first")
        other = false
        assertTrue(goes(f = old(paradise)))
        assertTrue(goes(f = File(dir, "bad.idx").apply { writeBytes(old(paradise).readBytes().copyOf(9)) }), "it answers nothing")
        File(store.dir, keys.single().fileName).let { it.writeBytes(it.readBytes().copyOf(20)) }
        assertFalse(goes(f = old(paradise)), "the shard's own file is not whole")
    }

    /** A download takes a tile more on each side at every zoom, so around an area lie wide tiles with nothing deeper under them; the last release found their places. */
    @Test
    fun theWideTilesAroundAnAreaAreSearched() {
        val edge = Place("Edge Town", -121.035, 46.786) // two z10 tiles east of Paradise
        val here = Copy("Paradise tiles").put(paradise).apply { tiles[edge.tile(10)] = tile(edge, 10) }
        val phone = { Phone(listOf(here)) }
        val look = run(phone).second
        assertEquals(listOf("Edge Town"), find("edge town"))
        assertEquals(listOf("Paradise"), find("paradise"))
        assertTrue(ShardRules.retires(here.holder, old(paradise, edge, from = 10), look, look.plan.keys, store) { false }, "nothing is left that only the old file has")
        assertEquals(emptyList(), run(phone).first.built, "and it is not built again")
        // An area at less detail ends a zoom higher, and so does the wide zoom that is read of it.
        val less = Copy("Less", to = 13).put(paradise).apply { tiles[edge.tile(9)] = tile(edge, 9) }
        val other = ShardStore(File(dir, "less"))
        run({ Phone(listOf(less)) }, store = other)
        assertEquals(listOf("Edge Town"), find("edge town", other))
    }

    @Test
    fun aShardOfNothingOnThePhoneGoes() {
        val (near, far) = ShardKey(8, 41, 90) to ShardKey(8, 132, 91)
        val there = setOf(near, far, ShardKey.OVERVIEW)
        val box = doubleArrayOf(-122.2, 46.5, -121.3, 47.1)
        assertEquals(listOf(far), ShardRules.orphans(there, emptySet()) { listOf(box) }, "a map switched off keeps its own")
        assertEquals(there, ShardRules.orphans(there, emptySet()) { emptyList() }.toSet())
        assertEquals(emptyList(), ShardRules.orphans(there, emptySet()) { null }, "on a doubt nothing goes")
        assertEquals(emptyList(), ShardRules.orphans(setOf(near), setOf(ShardKey(9, 82, 180))) { error("not asked") })
    }

    @Test
    fun aRunIsDueWhenSomethingMayHaveChanged() {
        fun due(asked: Boolean = false, other: Boolean = false, running: Boolean = false, known: Boolean = true, since: Long = 0, tookMs: Long = 0, missing: Boolean = false, lacking: Boolean = false, changed: Boolean = false) =
            ShardRules.due(asked, other, running, known, since, tookMs, missing, lacking, changed)
        assertTrue(due(known = false))
        assertFalse(due(known = false, running = true))
        assertFalse(due(since = Long.MAX_VALUE))
        assertTrue(due(asked = true, running = true))
        assertTrue(due(other = true, running = true), "a map switched under a run: one more after it")
        assertFalse(due(changed = true, since = 59_999) || due(changed = true, since = 60_000, tookMs = 6_001))
        assertTrue(due(changed = true, since = 60_000, tookMs = 6_000))
        assertFalse(due(missing = true, since = 29_999))
        assertTrue(due(missing = true, since = 30_000))
        assertFalse(due(lacking = true, since = 599_999))
        assertTrue(due(lacking = true, since = 600_000))
    }

    /** T569: routing, the sky views and search read an area's tiles by one list: from the server it came from first, whichever is set now. */
    @Test
    fun anAreasCopiesAreItsOwnServersFirst() {
        val own = OnlineFetcher.keyFor("https://maps.example.org")
        val name = OnlineFetcher.VERSION_OF.getValue(AreaManifest.ROUTE_OSM)
        val r = Areas.Record("a1", "Paradise", AreaOfInterest(AreaShape.Box(-121.8, 46.7, -121.7, 46.8), 8, 14), 0, source = "https://maps.example.org", versions = mapOf(own to mapOf(name to "7"), "other" to mapOf(name to "9")))
        val route = AreaManifest.ROUTE_OSM
        val any = io.github.jasondorjeshort.dystopo.app.online.BothStores.any(route) // T586: then whatever else is saved there
        assertEquals(listOf("$own/$route@7", "$own/$route", "other/$route@9") + any, Areas.copiesOf(r, route, listOf("other/$route@9", "$own/$route")))
        assertEquals(listOf("other/$route") + any, Areas.copiesOf(r.copy(source = null), route, listOf("other/$route")))
        assertEquals(listOf("$own/$route") + any, Areas.copiesOf(r.copy(versions = emptyMap()), route, emptyList()))
    }

    // ---- a query over the files ----

    private var clock = 0L
    private fun finder(cache: IndexCache = IndexCache(1L shl 20), spare: Long = Long.MAX_VALUE) = PlaceFinder(cache, { spare }, { clock }, 1_500)

    private fun fileOf(name: String, vararg places: String) = File(dir, name).apply { writeBytes(index(name, *places).encode()) }
    private fun held(f: File, summary: ShardSummary? = null, weight: Long = 1, onRead: () -> Unit = {}) =
        PlaceFinder.Held(f.name, f.name, { summary }, weight, { onRead(); SearchIndex.decode(f.readBytes()) }) { onRead(); PlaceFinder.lend(f, it) }

    @Test
    fun anIndexTheMemoryHasNoRoomForAnswersAllTheSame() {
        val files = listOf(fileOf("a", "Paradise", "Paradise Inn"), fileOf("b", "Longmire"))
        val roomy = IndexCache(1L shl 20)
        val tight = IndexCache(1L shl 20)
        fun ask(cache: IndexCache, spare: Long, q: String) = finder(cache, spare).find(q, 46.8, -121.7, 10, null, { false }) { files.map { held(it, weight = 1_000) } to emptyList() }
        for (q in listOf("paradise", "longmire", "longmira", "nowhere")) {
            val part = ask(tight, 999, q)
            assertFalse(part.cutShort)
            assertEquals(ask(roomy, 1_000, q).hits.map { it.pack to it.hit.entry.name }, part.hits.map { it.pack to it.hit.entry.name }, q)
        }
        assertEquals(2, ask(tight, 999, "paradise").hits.size)
        assertEquals(0, tight.count)
        assertEquals(2, roomy.count)
        // One larger than all that may be held is read through too, when that is known.
        val small = IndexCache(10)
        val sum = ShardSummary.of(index("a", "Paradise"), 1, "")
        assertEquals(1, finder(small).find("paradise", null, null, 1, null, { false }) { listOf(held(files[0], sum)) to emptyList() }.hits.size)
        assertEquals(0L, small.reads)
    }

    @Test
    fun theTimeOfAQueryBeginsWhenTheSummariesAreRead() {
        val files = listOf(fileOf("a", "Paradise"), fileOf("b", "Paradise Inn"))
        val slow = finder().find("paradise", null, null, 10, null, { false }) { clock += 60_000; files.map { held(it) } to emptyList() }
        assertEquals(2, slow.hits.size, "a start's first query")
        assertFalse(slow.cutShort)
        val late = finder().find("paradise", null, null, 10, null, { false }) { files.map { f -> held(f) { clock += 1_501 } } to emptyList() }
        assertEquals(listOf("Paradise"), late.hits.map { it.hit.entry.name })
        assertTrue(late.cutShort)
        assertTrue(finder(spare = 0).find("paradise", null, null, 10, null, { true }) { files.map { held(it) } to emptyList() }.let { it.hits.isEmpty() && it.cutShort }, "nobody waits for it")
    }

    @Test
    fun aFileReadThroughIsLeftWhenTheTimeIsUpOrOtherWordsCome() {
        val f = File(dir, "large").apply { writeBytes(index("large", *Array(400) { "Paradise $it" }).encode()) }
        var reads = 0
        var tick = 0L
        fun ask(stop: () -> Boolean = { false }): MultiPackSearch.Found {
            reads = 0
            val slow = PlaceFinder.Held("large", "large", { null }, 1, { error("no room") }) { give ->
                PlaceFinder.lend(f) { open -> give { open().let { feed -> ByteFeed { into -> clock += tick; reads++; ByteArray(500).let { b -> feed.read(b).also { n -> if (n > 0) b.copyInto(into, 0, 0, n) } } } } } }
            }
            return finder(spare = 0).find("paradise", null, null, 10, null, stop) { listOf(slow) to emptyList() }
        }
        assertTrue(ask().let { it.hits.size == 10 && !it.cutShort })
        val all = reads
        assertTrue(all > 20, "$all reads")
        tick = 1_500L / (all / 4) // up in the middle of the words
        assertTrue(ask().let { it.hits.isEmpty() && it.cutShort })
        assertTrue(reads < all / 2, "$reads of $all")
        tick = 1_500L / (all * 7 / 8) // up while the places are read: those read by then are listed
        assertTrue(ask().let { it.hits.isNotEmpty() && it.cutShort })
        assertTrue(reads < all, "$reads of $all")
        tick = 0
        assertTrue(ask { reads >= 3 }.cutShort)
        assertEquals(3, reads, "other words were typed")
    }

    // ---- the box ----

    @Test
    fun theBoxAsksOnce() {
        val box = BoxAsk()
        fun due(text: String = "paradise", lat: Double = 46.786, state: Any = 1, visible: Boolean = true) = box.due(text, lat, -121.735, state, visible)
        assertTrue(due())
        assertFalse(due(visible = false) || due(text = ""))
        val q = box.asked("paradise", 46.786, -121.735, 1)
        assertFalse(due() || due(state = 2) || due(lat = 46.9), "under way: a build that goes on or a map that moves does not stop it")
        assertTrue(due(text = "paradis"), "other words do")
        assertTrue(box.over(q, true))
        assertFalse(due() || due(lat = 46.7862), "answered")
        assertTrue(due(state = 2) && due(lat = 46.79) && due(text = "paradis"))
        assertFalse(due(state = 2, visible = false))
        // Stopped, the app having gone off the screen: asked again.
        val r = box.asked("paradise", 46.786, -121.735, 2)
        assertFalse(box.over(q, true), "an older question's answer")
        assertTrue(box.over(r, false))
        assertTrue(due(state = 2))
        box.forget()
        assertTrue(due(state = 2))
    }

    @Test
    fun aListCutShortIsAskedForAFewTimesMore() {
        val box = BoxAsk()
        var n = 0
        while (box.due("paradise", null, null, 1, true) && n < 50) { n++; box.over(box.asked("paradise", null, null, 1), true, cutShort = true) }
        assertEquals(1 + BoxAsk.MORE, n)
        assertTrue(box.due("paradise", null, null, 2, true))
        n = 0
        while (box.due("longmire", null, null, 1, true) && n < 50) { n++; box.over(box.asked("longmire", null, null, 1), true, cutShort = n < 2) }
        assertEquals(2, n, "till it is whole")
    }

    @Test
    fun anIndexThatCannotBeSavedLeavesTheOldFile() {
        val key = ShardKey(8, 41, 90)
        store.put(key, index("old", "Paradise"), "s", false)
        val full = ShardStore(store.dir, { _, _ -> throw IOException("no space") })
        assertNotNull(full[key])
        assertFailsWith<IOException> { full.put(key, index("new", "Longmire"), "s2", false) }
        assertEquals("old", full[key]!!.key, "what is known is what is on the storage")
        assertEquals("s", full[key]!!.stamp)
        assertTrue(full.saved(key))
        assertEquals("old", full.read(key)!!.source.fingerprint)
        val next = ShardStore(store.dir)
        assertEquals("old", next[key]!!.key)
        assertEquals(listOf("Paradise"), find("paradise", next))
        assertTrue(store.dir.list()!!.none { it.endsWith(".tmp") })
    }

    // ---- memory ----

    @Test
    fun noMoreThanTheLimitIsHeldAndNothingAQueryUsesLeaves() {
        val some = (0 until 6).map { i -> index("i$i", *Array(50) { "Place $i $it" }) }
        val cache = IndexCache(some[0].heapBytes * 5 / 2) // two fit
        fun get(i: Int, query: Long) = cache.get("i$i", query) { some[i] }
        for (i in 0..2) assertNotNull(get(i, 1))
        assertEquals(2, cache.count)
        assertTrue(cache.has("i0") && cache.has("i1"), "the first two stay for this query, the third was only asked")
        for (i in 3..4) get(i, 2)
        assertTrue(cache.has("i3") && cache.has("i4"))
        assertTrue(cache.bytes <= cache.limit)
        val reads = cache.reads
        get(3, 3)
        assertEquals(reads, cache.reads)
        // One larger than all of it is asked and let go, and the others stay.
        val big = index("big", *Array(400) { "Large $it" })
        assertNotNull(cache.get("big", 4) { big })
        assertFalse(cache.has("big"))
        assertTrue(cache.has("i3"))
        cache.clear()
        assertEquals(0, cache.bytes)
        assertNull(cache.get("none", 5) { null })
    }
}
