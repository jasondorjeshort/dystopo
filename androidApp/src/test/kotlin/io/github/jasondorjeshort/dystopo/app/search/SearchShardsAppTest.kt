package io.github.jasondorjeshort.dystopo.app.search

import io.github.jasondorjeshort.dystopo.app.HeldTiles
import io.github.jasondorjeshort.dystopo.areas.BlockCopy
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
import io.github.jasondorjeshort.dystopo.search.MultiPackSearch
import io.github.jasondorjeshort.dystopo.search.PlaceKind
import io.github.jasondorjeshort.dystopo.search.SearchEntry
import io.github.jasondorjeshort.dystopo.search.SearchIndex
import io.github.jasondorjeshort.dystopo.search.SearchShard
import io.github.jasondorjeshort.dystopo.search.SearchSource
import io.github.jasondorjeshort.dystopo.search.ShardKey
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

    /** A copy on the phone: its tiles, which a test may change; a map when [map], else an area's, fetched from [server]. */
    private class Copy(val name: String, val map: Boolean = false, val server: String = "srv", var version: String = "1", box: PackBounds = PackBounds(-122.2, 46.5, -121.3, 47.1)) {
        val tiles = HashMap<Triple<Int, Int, Int>, ByteArray>()
        val holder = (if (map) "map:" else "area:") + name
        val copy get() = if (map) "map:$name@$version" else "$server-$name/osm@$version"
        val holding = Holdings.Holding(
            name, if (map) Holdings.Kind.MAP else Holdings.Kind.AREA, Holdings.Stored(0, 14, box), null, VectorProfile.OPENMAPTILES, id = holder,
            cells = if (map) null else { _, z, x, y -> Triple(z, x, y) in tiles },
            parts = { key ->
                var t = BlockTiles()
                BlockTiles.forEach(key, minOf(key.holds, 14)) { z, x, y -> if (Triple(z, x, y) in tiles) t = t.plus(BlockTiles.index(key, z, x, y)) }
                if (t.count == 0) emptyList() else listOf(HeldPart(BlockCopy(copy, name, t.depth(key), 1), t, setOf(holder)))
            },
        )
    }

    private fun Copy.put(p: Place, name: String = p.name) = apply { for (z in listOf(10, 11, 12, 13, 14)) tiles[p.tile(z)] = tile(p, z, name) }

    /** An area around [chamonix]. */
    private fun abroad(name: String) = Copy(name, box = PackBounds(6.6, 45.7, 7.2, 46.1))

    private class Phone(val copies: List<Copy>, val browsed: Map<Triple<Int, Int, Int>, ByteArray> = emptyMap()) {
        private val holdings = copies.map { it.holding }
        var onRead: () -> Unit = {}
        var reads = 0
        private fun of(copy: String, z: Int, x: Int, y: Int): ByteArray? { reads++; onRead(); return copies.firstOrNull { it.copy == copy }?.tiles?.get(Triple(z, x, y)) }
        private val cache = if (browsed.isEmpty()) null else Holdings.Holding("cache", Holdings.Kind.CACHE, Holdings.Stored(0, 14), null, VectorProfile.OPENMAPTILES, cells = { _, z, x, y -> Triple(z, x, y) in browsed })
        private val held = HeldTiles(
            holdings.filter { it.kind == Holdings.Kind.MAP }, { holdings.filter { it.kind == Holdings.Kind.AREA } }, { cache },
            { _, path -> path.substringBefore('.').split('/').map { it.toInt() }.let { (z, x, y) -> browsed[Triple(z, x, y)] } }, sourceSet = true,
            readCopy = { copy, z, x, y, _ -> of(copy, z, x, y) }, readMap = { copy, _, z, x, y -> of(copy, z, x, y) }, mapCopy = { h, _ -> copies.first { it.holder == h.id }.copy }, schemaOf = { _, _, _, _ -> MapSchema.PUBLIC },
        )
        val picked get() = PickedPlaces(held, { Holdings.block(it, holdings) }, holdings) { t -> copies.firstOrNull { it.copy == t.copy }?.tiles?.get(Triple(t.z, t.x, t.y))?.size?.toLong() }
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
    private fun find(q: String, store: ShardStore = this.store, last: List<MultiPackSearch.Source> = emptyList()) = MultiPackSearch.search(sources(store), q, 46.8, -121.7, 10, last = last).hits.map { it.hit.entry.name }

    // ---- one copy per place ----

    @Test
    fun groundAMapAndAnAreaHoldListsEachPlaceOnce() {
        val map = Copy("Rainier", map = true).put(paradise).put(longmire)
        val area = Copy("Paradise tiles").put(paradise)
        val (work, look) = run({ Phone(listOf(map, area)) })
        assertEquals(listOf("Paradise"), find("paradise"))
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
        val viewed = SearchIndex.of(listOf(SearchEntry("Lost Creek", null, PlaceKind.VILLAGE, longmire.lon, longmire.lat, 255, 10, null)), SearchSource("viewed", "v", listOf(14), 0))
        val hits = MultiPackSearch.search(sources(), "lost creek", longmire.lat, longmire.lon, 10, last = listOf(MultiPackSearch.Source(CacheTiles.NAME) { viewed })).hits
        assertEquals(3, hits.size, "both areas' and the browsed one: $hits")
        assertEquals(CacheTiles.NAME, hits.last().pack, "last, though it is nearest and ranks highest")
        assertEquals(2, store.all().values.sumOf { it.entries }, "no shard has a browsed tile's place")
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

    @Test
    fun aRebuildBuildsEveryShardOnce() {
        val here = Copy("Paradise tiles").put(paradise)
        run({ Phone(listOf(here)) })
        assertEquals(listOf("requested"), run({ Phone(listOf(here)) }, rebuild = true).first.built.map { it.substringAfter(' ') })
    }

    // ---- the phone changes meanwhile ----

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
        val here = Copy("Paradise tiles").put(paradise)
        val phone = { Phone(listOf(here)) }
        run(phone, Work { it.zooms.dropLast(1) })
        val sum = store.all().values.single()
        assertTrue(sum.fewerZooms)
        assertEquals(listOf(10, 12), sum.zooms)
        assertEquals(listOf("Paradise"), find("paradise"))
        assertEquals(emptyList(), run(phone).first.built, "it stands for these tiles")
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
            val dying = ShardStore(d) { from, to -> if (++n == at) throw Kill(); Files.move(from.toPath(), to.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING) }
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
        val after = ShardStore(store.dir)
        assertNotNull(after[key], "its summary is whole")
        assertNull(after.read(key))
        assertNull(after[key])
        assertEquals(emptyList(), store.dir.list()!!.toList())
    }

    @Test
    fun anIndexThatCannotBeSavedLeavesTheOldFile() {
        val key = ShardKey(8, 41, 90)
        store.put(key, index("old", "Paradise"), "s", false)
        val full = ShardStore(store.dir) { _, _ -> throw IOException("no space") }
        assertFailsWith<IOException> { full.put(key, index("new", "Longmire"), "s2", false) }
        assertEquals("new", full[key]!!.key, "the caller has the new one in memory")
        assertEquals("old", full.read(key)!!.source.fingerprint)
        assertEquals("old", full[key]!!.key)
        assertNotEquals("s2", full[key]!!.stamp)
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
        // An old file larger than all of it is held by itself, or each letter typed would read it again.
        val big = index("big", *Array(400) { "Large $it" })
        assertNotNull(cache.get("big", 4, alone = true) { big })
        assertEquals(1, cache.count)
        get(0, 4)
        assertFalse(cache.has("i0"))
        assertEquals(big.heapBytes, cache.clear())
        assertEquals(0, cache.bytes)
        assertNull(cache.get("none", 5) { null })
    }
}
