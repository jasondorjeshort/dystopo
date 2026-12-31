package io.github.jasondorjeshort.dystopo.app.routing

import io.github.jasondorjeshort.dystopo.app.hash
import io.github.jasondorjeshort.dystopo.app.HeldTiles
import io.github.jasondorjeshort.dystopo.app.TileService
import io.github.jasondorjeshort.dystopo.app.areas.Areas
import io.github.jasondorjeshort.dystopo.app.online.ConnectFailed
import io.github.jasondorjeshort.dystopo.app.online.HttpReply
import io.github.jasondorjeshort.dystopo.app.online.OnlineFetcher
import io.github.jasondorjeshort.dystopo.app.online.PieceCall
import io.github.jasondorjeshort.dystopo.app.online.TileCache
import io.github.jasondorjeshort.dystopo.areas.AreaOfInterest
import io.github.jasondorjeshort.dystopo.areas.AreaShape
import io.github.jasondorjeshort.dystopo.areas.BlockCopy
import io.github.jasondorjeshort.dystopo.areas.BlockKey
import io.github.jasondorjeshort.dystopo.areas.BlockLayer
import io.github.jasondorjeshort.dystopo.areas.BlockTiles
import io.github.jasondorjeshort.dystopo.areas.MapSchema
import io.github.jasondorjeshort.dystopo.geo.WebMercator
import io.github.jasondorjeshort.dystopo.mvt.Feature
import io.github.jasondorjeshort.dystopo.mvt.Geometry
import io.github.jasondorjeshort.dystopo.mvt.Layer
import io.github.jasondorjeshort.dystopo.mvt.TilePoint
import io.github.jasondorjeshort.dystopo.mvt.Value
import io.github.jasondorjeshort.dystopo.mvt.VectorTile
import io.github.jasondorjeshort.dystopo.packs.HeldBlock
import io.github.jasondorjeshort.dystopo.packs.HeldPart
import io.github.jasondorjeshort.dystopo.packs.Holdings
import io.github.jasondorjeshort.dystopo.packs.PackBounds
import io.github.jasondorjeshort.dystopo.packs.VectorProfile
import io.github.jasondorjeshort.dystopo.pmtiles.TileIds
import io.github.jasondorjeshort.dystopo.routing.ElevationSampler
import io.github.jasondorjeshort.dystopo.routing.GraphTileCache
import io.github.jasondorjeshort.dystopo.routing.GraphTileFile
import io.github.jasondorjeshort.dystopo.routing.PartitionedGraphBuild
import io.github.jasondorjeshort.dystopo.routing.PieceFile
import io.github.jasondorjeshort.dystopo.routing.PieceKey
import io.github.jasondorjeshort.dystopo.routing.RouteResult
import io.github.jasondorjeshort.dystopo.routing.RoutingGraphBuilder
import io.github.jasondorjeshort.dystopo.routing.TileRouter
import io.github.jasondorjeshort.dystopo.routing.TiledGraph
import io.github.jasondorjeshort.dystopo.routing.TravelMode
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNotSame
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

private typealias Record = io.github.jasondorjeshort.dystopo.app.areas.Areas.Record
private typealias Whole = io.github.jasondorjeshort.dystopo.app.search.WholeBlocks

/**
 * T578a: the routing pieces on the phone ([PieceStore], [PickedTiles], [PieceRun], [OldGraph]) over the server test's synthetic
 * pack (`PieceRoutesTest`): the map block that holds Paradise, Mount Rainier (public), and the one east of it.
 */
class RoutePiecesTest {
    private val dir: File = Files.createTempDirectory("t578a").toFile()

    @AfterTest
    fun cleanUp() { dir.deleteRecursively() }

    private val px = WebMercator.lonToX(-121.735, 11).toInt()
    private val py = WebMercator.latToY(46.79, 11).toInt()
    private val west = Square(px, py)
    private val east = Square(px + 1, py)
    private val both = listOf(west, east)

    // ---- the tiles: `PieceRoutesTest.pack`'s ----

    private fun road(x: Int, y: Int, name: String = "Road") = PieceTiles.road(x, y, name)
    private fun height(x: Int, y: Int) = PieceTiles.height(x, y)

    /** A copy on the phone: its tiles by (z, x, y), which a test may change; a map when [map], else an area's. */
    private inner class Copy(val name: String, val map: Boolean, var version: String = "1", val schema: MapSchema = MapSchema.OUTDOORS, val box: PackBounds = PackBounds(-180.0, -85.0, 180.0, 85.0)) {
        val roads = HashMap<Triple<Int, Int, Int>, ByteArray>()
        val heights = HashMap<Triple<Int, Int, Int>, ByteArray>()
        fun id(role: Holdings.Role) = if (map) "map:$name@$version" else "$name/${role.layer.route}@$version"
        fun fill(vararg squares: Square, z: Int = 14) = apply {
            for (s in squares) {
                for (tz in 11..z) for ((x, y) in PieceKey.tiles(s.x, s.y, tz)) roads[Triple(tz, x, y)] = road(x, y)
                for ((x, y) in PieceKey.tiles(s.x, s.y, 13)) heights[Triple(13, x, y)] = height(x, y)
            }
        }
        private fun whole(z: Int, x: Int, y: Int) = io.github.jasondorjeshort.dystopo.packs.PackPrecedence.tileBounds(z, x, y).let { it.minLon >= box.minLon && it.maxLon <= box.maxLon }
        val holding = Holdings.Holding(
            name, if (map) Holdings.Kind.MAP else Holdings.Kind.AREA, Holdings.Stored(0, 14, box), Holdings.Stored(8, 13, PackBounds(-180.0, -85.0, 180.0, 85.0)),
            if (schema == MapSchema.OUTDOORS) VectorProfile.OUTDOORS else VectorProfile.OPENMAPTILES, id = (if (map) "map:" else "area:") + name,
            cells = if (map) null else { role, z, x, y -> Triple(z, x, y) in if (role == Holdings.Role.DEM) heights else roads },
            parts = { key ->
                val role = Holdings.Role.of(key.layer)
                val held = if (role == Holdings.Role.DEM) heights else roads
                var t = BlockTiles()
                BlockTiles.forEach(key, minOf(key.holds, 14)) { z, x, y -> if (Triple(z, x, y) in held && whole(z, x, y)) t = t.plus(BlockTiles.index(key, z, x, y)) }
                listOf(HeldPart(BlockCopy(id(role), name, t.depth(key), 1), t, setOf((if (map) "map:" else "area:") + name)))
            },
        )
    }

    private inner class Phone(vararg val copies: Copy, val browsed: Map<Triple<Int, Int, Int>, ByteArray> = emptyMap()) {
        val asked = HashSet<Pair<Holdings.Role, Triple<Int, Int, Int>>>()
        var onRead: () -> Unit = {}
        private fun of(copy: String, role: Holdings.Role, z: Int, x: Int, y: Int): ByteArray? {
            asked += role to Triple(z, x, y)
            onRead()
            return copies.firstOrNull { it.id(role) == copy }?.let { if (role == Holdings.Role.DEM) it.heights else it.roads }?.get(Triple(z, x, y))
        }
        private fun role(ext: String) = if (ext == "png") Holdings.Role.DEM else Holdings.Role.VECTOR
        private val maps = copies.filter { it.map }
        private val cache = if (browsed.isEmpty()) null else Holdings.Holding("cache", Holdings.Kind.CACHE, Holdings.Stored(0, 14), Holdings.Stored(0, 13), VectorProfile.OPENMAPTILES, cells = { _, z, x, y -> Triple(z, x, y) in browsed })
        val held = HeldTiles(
            maps.map { it.holding }, { copies.filter { !it.map }.map { it.holding } }, { cache }, { _, path -> path.substringBefore('.').split('/').map { it.toInt() }.let { (z, x, y) -> browsed[Triple(z, x, y)] } }, sourceSet = true,
            readCopy = { copy, z, x, y, ext -> of(copy, role(ext), z, x, y) }, readMap = { copy, role, z, x, y -> of(copy, role, z, x, y) },
            mapCopy = { h, role -> maps.first { it.holding === h }.id(role) }, schemaOf = { copy, _, _, _ -> copies.first { copy.startsWith(it.name) }.schema },
        )
        fun block(key: BlockKey): HeldBlock = Holdings.block(key, copies.map { it.holding })
        val picked = PickedTiles(held, ::block)
    }

    private class Kill : Error("the app was killed")

    private inner class Work(val stopAfter: Int = Int.MAX_VALUE) : PieceRun.Work {
        val built = ArrayList<Square>(); val adopted = ArrayList<Square>()
        override fun checkpoint() { if (built.size + adopted.size >= stopAfter) throw Kill() }
        override fun admit(s: Square, size: Sizes) { assertTrue(size.densestEstimateBytes > 0) }
        override fun built(s: Square, piece: PartitionedGraphBuild.Piece?, ms: Long) { built += s }
        override fun adopted(s: Square, ms: Long) { adopted += s }
        val again = ArrayList<Square>()
        override fun again(s: Square, why: java.io.IOException) { again += s }
    }

    private val pieces get() = File(dir, "pieces")
    private fun run(store: PieceStore, phone: Phone, work: Work) = PieceRun(store, { phone.picked }, { TileService.kotlinDecoder }, work)
    private fun files() = pieces.list().orEmpty().filter { it.endsWith(".idx") }.sorted()

    /** The route along the row's road, from the west block into the east one. */
    private fun crosses(store: PieceStore, phone: Phone, picked: PickedTiles = phone.picked, to: Double = 13.75): RouteResult {
        val g = TiledGraph(emptyList(), files = both.mapNotNull { s -> picked.stamp(s)?.let { store.current(s, it) }?.graph })
        val lat = WebMercator.yToLat(py * 8 + 4.5, 14)
        return TileRouter(g).route(lat, WebMercator.xToLon(px * 8 + 2.25, 14), lat, WebMercator.xToLon(px * 8 + to, 14), TravelMode.HIKE)
    }

    // ---- T573b: areas that are not finished ----

    /** An area not finished whose tiles are the copy "src"'s: from [from] to [to] in blocks from the west one's edge, over the whole height of the row. */
    private fun unfinished(from: Double, to: Double): Record {
        val shape = io.github.jasondorjeshort.dystopo.areas.AreaShape.Box(WebMercator.xToLon(px + from, 11), WebMercator.yToLat(py + 0.99, 11), WebMercator.xToLon(px + to, 11), WebMercator.yToLat(py + 0.01, 11))
        return Record("src", "Rainier", io.github.jasondorjeshort.dystopo.areas.AreaOfInterest(shape, 8, 14, "Rainier", 13), 5L, state = "partial", source = "src")
    }

    /** What routes read while [r] is not finished. */
    private inner class Paused(phone: Phone, val r: Record) {
        private val list = listOf(r)
        private var generation = 1L
        private var clock = 0L
        val whole = Whole(phone::block, { generation }, { list }, { clock })
        val picked = PickedTiles(phone.held, phone::block, without = whole::missing)
        val squares get() = whole.of(r, wait = true).squares
        fun changed() { generation++; clock += 60_000 }
    }

    /** An area in parts gives routes inside the part that is saved, and the next part adds its ground without a restart. */
    @Test
    fun aPausedAreaGivesRoutesWhereItsBlockIsWhole() {
        val src = Copy("src", map = false).fill(west)
        for ((x, y) in PieceKey.tiles(east.x, east.y, 14).take(40)) src.roads[Triple(14, x, y)] = road(x, y)
        for ((x, y) in PieceKey.tiles(east.x, east.y, 13)) src.heights[Triple(13, x, y)] = height(x, y)
        val phone = Phone(src)
        val p = Paused(phone, unfinished(0.01, 1.99))
        assertEquals(setOf(west), p.squares)
        assertEquals(listOf(true, false), both.map(p.picked::holds))
        assertEquals(emptyList(), p.picked.ground(east))
        assertNotNull(p.picked.stamp(west))
        assertNull(p.picked.stamp(east))
        assertTrue(phone.asked.isEmpty(), "told without reading a tile")
        assertEquals(SERVERS_KEY, p.picked.tiles(west)!!.key)
        assertNull(p.picked.tiles(east), "nothing is built from a block that is not whole")
        val store = PieceStore(pieces)
        val work = Work()
        fun run() = PieceRun(store, { p.picked }, { TileService.kotlinDecoder }, work)
        both.forEach { run().bring(it) }
        assertEquals(listOf(west), work.built)
        assertIs<RouteResult.Found>(crosses(store, phone, p.picked, to = 5.75))
        assertFalse(crosses(store, phone, p.picked) is RouteResult.Found)
        // The next tap.
        src.fill(east)
        p.changed()
        assertEquals(both.toSet(), p.squares)
        both.forEach { run().bring(it) }
        assertEquals(both, work.built)
        assertIs<RouteResult.Found>(crosses(store, phone, p.picked))
    }

    /** A block is whole by what the area asks of it: one that its edge cuts, by the tiles inside; one that a map file's edge cuts, by those of both. */
    @Test
    fun aBlockCutByAnEdgeIsWholeByWhatIsAskedOfIt() {
        val cut = Copy("src", map = false).fill(west).apply { for (m in listOf(roads, heights)) m.keys.removeAll { (z, x, _) -> z > 11 && (x shr (z - 12)) == px * 2 + 1 } }
        val byArea = Phone(cut)
        assertEquals(setOf(west), Paused(byArea, unfinished(0.01, 0.49)).squares)
        assertEquals(32, Paused(byArea, unfinished(0.01, 0.49)).picked.tiles(west)!!.map.size)
        val half = PackBounds(-180.0, -85.0, WebMercator.xToLon(px + 0.5, 11) + 1e-9, 85.0)
        val beside = Copy("src", map = false).fill(west).apply { roads.keys.removeAll { (z, x, _) -> z > 11 && (x shr (z - 12)) == px * 2 } }
        val byMap = Paused(Phone(Copy("m", map = true, box = half).fill(west), beside), unfinished(0.01, 0.99))
        assertEquals(setOf(west), byMap.squares)
        assertEquals(64, byMap.picked.tiles(west)!!.map.size)
        // One tile that is asked for is missing, a road's or a height.
        cut.roads.remove(Triple(14, px * 8 + 2, py * 8 + 3))
        assertEquals(emptySet(), Paused(byArea, unfinished(0.01, 0.49)).squares)
        val flat = Phone(Copy("src", map = false).fill(west).apply { heights.remove(Triple(13, px * 4 + 1, py * 4 + 1)) })
        val p = Paused(flat, unfinished(0.01, 0.99))
        assertEquals(emptySet(), p.squares)
        assertFalse(p.picked.holds(west))
    }

    /** What a map or a finished area holds in a block that the unfinished one has not whole counts as if that one were not there. */
    @Test
    fun anotherHoldersTilesCountWhereTheBlockIsNotWhole() {
        val hole = Triple(14, px * 8 + 3, py * 8 + 3)
        for (map in listOf(true, false)) {
            val other = Copy("other", map).fill(west).apply { roads.remove(hole); heights.remove(Triple(13, px * 4, py * 4)) }
            val src = Copy("src", map = false).apply { roads[hole] = road(5, 5, "Else") }
            val alone = Phone(other).picked.tiles(west)!!
            val phone = Phone(other, src)
            assertNotEquals(alone.key, phone.picked.tiles(west)!!.key)
            val p = Paused(phone, unfinished(0.01, 0.99))
            assertTrue(p.picked.holds(west))
            assertEquals(alone.key, p.picked.tiles(west)!!.key, "map $map")
            assertEquals(phone.picked.of(14) { it.copy.startsWith("other") || it.copy.startsWith("map:other") }.tiles(west)!!.key, p.picked.of(14) { true }.tiles(west)!!.key)
        }
    }

    /** Every block an unfinished area asks for is its own, whole or not: a route waits for the download there, and what a refresh held back there is freed. */
    @Test
    fun anUnfinishedAreasBlocksAreAllItAsksFor() {
        val p = Paused(Phone(Copy("src", map = false).fill(west)), unfinished(0.01, 1.99))
        assertEquals(setOf(west), p.squares)
        assertTrue(p.whole.all(p.r).containsAll(both), "${p.whole.all(p.r)}")
    }

    /** While an area downloads, a block more is no reason to bring the search up to date at once; the area's end is. */
    @Test
    fun aDownloadAtWorkIsNoNewAreaToTheSearch() {
        val r = unfinished(0.01, 1.99)
        val key = io.github.jasondorjeshort.dystopo.app.search.AreaTiles::searchKey
        assertEquals(key(r), key(r.copy(tiles = r.tiles + 40, bytes = r.bytes + 4_000)))
        assertNotEquals(key(r), key(r.copy(state = "done")))
        assertNotEquals(key(r.copy(state = "done")), key(r.copy(state = "done", tiles = r.tiles + 40)))
    }

    /** One look over an unfinished area of 2,900 blocks, the heights with it. */
    @Test
    fun aLookOverALargeAreaIsShort() {
        val n = 54
        val shape = AreaShape.Box(WebMercator.xToLon(px + 0.01, 11), WebMercator.yToLat(py + n - 0.01, 11), WebMercator.xToLon(px + n - 0.01, 11), WebMercator.yToLat(py + 0.01, 11))
        val r = Record("src", "Large", AreaOfInterest(shape, 8, 14, "Large", 13), 5L, state = "partial", source = "src")
        val list = listOf(r)
        var generation = 0L
        var asks = 0
        val held = HashMap<BlockKey, HeldBlock>()
        val w = Whole({ k -> asks++; held.getOrPut(k) { HeldBlock.of(k, listOf(HeldPart(BlockCopy("src", "src", k.holds, 1), BlockTiles.whole(k, k.holds), setOf("area:src")))) } }, { generation }, { list }, { generation * 1_000_000 })
        val ms = List(4) {
            generation++
            asks = 0
            val t = System.nanoTime()
            val whole = w.of(r, wait = true).squares.size
            assertTrue(whole >= n * n, "$whole")
            (System.nanoTime() - t) / 1_000_000
        }
        println("a look over ${n * n} blocks: $ms ms, $asks blocks asked for")
        assertTrue(ms.last() < 5_000, "$ms ms")
    }

    /** The UI thread gets what was last known, and while tiles come the blocks are not looked through again each time. */
    @Test
    fun theUiThreadWaitsForNoLook() {
        val src = Copy("src", map = false).fill(west)
        val phone = Phone(src)
        val r = unfinished(0.01, 1.99)
        val list = listOf(r)
        var generation = 1L
        var clock = 0L
        val later = ArrayList<() -> Unit>()
        val w = Whole(phone::block, { generation }, { list }, { clock }, { later += it })
        repeat(2) { assertEquals(emptySet(), w.of(r, wait = false).squares) }
        later.single()()
        val first = w.of(r, wait = false)
        assertEquals(setOf(west), first.squares)
        src.fill(east)
        generation++
        clock += 1_000
        assertEquals(setOf(west), w.of(r, wait = true).squares)
        clock += Whole.EVERY_MS
        assertEquals(both.toSet(), w.of(r, wait = true).squares)
        assertNotEquals(first.name, w.of(r, wait = false).name)
        assertEquals(1, later.size)
    }

    /** What the index and the graph read of an unfinished area: its rows, cut to the blocks it has whole. */
    @Test
    fun theTilesOfTheWholeBlocksAreCutOut() {
        fun set(z: Int, y: Int, x: IntRange) = io.github.jasondorjeshort.dystopo.areas.TileSet(z).also { it.addRow(y, x.first, x.last) }
        val all = mapOf(8 to set(8, py shr 3, (px shr 3) - 1..(px shr 3) + 1), 11 to set(11, py, px - 1..px + 1), 14 to set(14, py * 8 + 7, px * 8 - 3..px * 8 + 20))
        val cut = Whole.cut(all, setOf(west))
        assertEquals(listOf(1, 1, 8), listOf(8, 11, 14).map { cut.getValue(it).size })
        assertTrue(cut.getValue(14).contains(px * 8, py * 8 + 7) && cut.getValue(14).contains(px * 8 + 7, py * 8 + 7))
        assertEquals(emptyMap(), Whole.cut(all, emptySet()))
    }

    // ---- the key ----

    @Test
    fun thePhonesKeyIsTheServersForTheSameTiles() {
        // `PieceRoutesTest.theKeyOfTheSharedBlock` has the server read these very tiles from a pack: one literal for both.
        val pack = Phone(Copy("t", map = true).fill(west))
        assertEquals(SERVERS_KEY, pack.picked.tiles(west)!!.key)
        // The same tiles in an area say the same: neither the copy's name nor who holds it is in the key.
        assertEquals(SERVERS_KEY, Phone(Copy("src", map = false).fill(west)).picked.tiles(west)!!.key)
    }

    @Test
    fun anEmptyTileIsAsNoneAndNoWiderOneNorABrowsedOneStandsIn() {
        val hole = Triple(14, px * 8 + 3, py * 8 + 3)
        val whole = Copy("t", map = true).fill(west)
        val key = Phone(whole).picked.tiles(west)!!.key
        val without = Phone(Copy("t", map = true).fill(west).apply { roads.remove(hole) })
        val lacking = without.picked.tiles(west)!!
        assertNotEquals(key, lacking.key)
        assertEquals(63, lacking.map.size)
        assertEquals(14, lacking.z, "the archive lists no tile where its source has none: the block is still read at z14")
        val empty = Phone(Copy("t", map = true).fill(west).apply { roads[hole] = ByteArray(0) })
        assertEquals(lacking.key, empty.picked.tiles(west)!!.key)
        val browsed = Phone(Copy("t", map = true).fill(west).apply { roads.remove(hole) }, browsed = mapOf(hole to road(1, 1, "Seen")))
        assertNotNull(browsed.held.read(Holdings.Role.VECTOR, hole.first, hole.second, hole.third), "the map draws it")
        assertEquals(lacking.key, browsed.picked.tiles(west)!!.key)
        for (p in listOf(empty, without)) assertTrue(p.asked.none { (role, t) -> role == Holdings.Role.VECTOR && t.first < 14 }, "no wider road tile is read for it")
    }

    @Test
    fun aBlockMissingAHeightTakesThemAllOneZoomUp() {
        val c = Copy("t", map = true).fill(west)
        for ((x, y) in PieceKey.tiles(west.x, west.y, 12)) c.heights[Triple(12, x, y)] = height(x, y)
        assertEquals(13, Phone(c).picked.tiles(west)!!.heightZoom)
        c.heights.remove(Triple(13, px * 4, py * 4))
        val t = Phone(c).picked.tiles(west)!!
        assertEquals(12, t.heightZoom)
        assertEquals(4, t.heights.size)
    }

    @Test
    fun theDeepestZoomThatLosesNoGroundIsRead() {
        val key = BlockKey(BlockLayer.MAP, 11, px, py)
        val deep = Copy("deep", map = true).fill(west)
        val wide = Copy("wide", map = true).fill(west, z = 13)
        fun zoom(vararg c: Copy) = PickedTiles.mapZoom(Phone(*c).block(key)) { false }
        assertEquals(14, zoom(deep))
        assertEquals(13, zoom(wide))
        assertEquals(14, zoom(wide, deep), "the finding's two maps")
        // One z14 tile beside a whole z13 copy: at z14 the rest of the block would have no road.
        val one = Copy("one", map = false).apply { roads[Triple(14, px * 8, py * 8)] = road(0, 0) }
        assertEquals(13, zoom(wide, one))
        assertEquals(14, zoom(one))
        // The deep map holds only what its box holds whole of the block; the wide one no more ground than it.
        val half = Copy("half", map = true).fill(west).apply { roads.keys.removeAll { (z, x, _) -> x shr (z - 12) == px * 2 + 1 || z == 11 } }
        val halfWide = Copy("halfWide", map = true).fill(west, z = 13).apply { roads.keys.removeAll { (z, x, _) -> z == 11 || x shr (z - 12) == px * 2 + 1 } }
        assertEquals(14, zoom(half, halfWide))
        assertNull(zoom(Copy("none", map = true)))
    }

    // ---- one piece a block ----

    @Test
    fun aMapAndAnAreaShareOnePieceABlockAndARouteCrossesBetweenThem() {
        val phone = Phone(Copy("t", map = true).fill(west), Copy("src", map = false).fill(east))
        val store = PieceStore(pieces)
        val work = Work()
        both.forEach { run(store, phone, work).bring(it) }
        assertEquals(both, work.built)
        assertEquals(2, files().size)
        assertTrue(assertIs<RouteResult.Found>(crosses(store, phone)).plan.distanceM > 15_000)
        // Asked again, by whoever: by the stamp alone, no tile read; after a restart too.
        phone.asked.clear()
        val again = Work()
        for (st in listOf(store, PieceStore(pieces))) both.forEach { assertNotNull(run(st, phone, again).current(it)) }
        assertTrue(phone.asked.isEmpty() && again.built.isEmpty())
    }

    @Test
    fun oneChangedBlockRebuildsOnePiece() {
        val area = Copy("src", map = false).fill(west, east)
        val store = PieceStore(pieces)
        both.forEach { run(store, Phone(area), Work()).bring(it) }
        // The area is fetched again at a newer version: every block's copy has another name, one tile another content.
        area.version = "2"
        area.roads[Triple(14, px * 8 + 9, py * 8 + 1)] = road(3, 3, "New road")
        val phone = Phone(area)
        val work = Work()
        assertNull(run(store, phone, work).current(west))
        both.forEach { run(store, phone, work).bring(it) }
        assertEquals(listOf(east), work.built)
        assertEquals(3, files().size, "the piece before it is kept")
    }

    @Test
    fun theStoreCountsWhatChangesARoute() {
        val phone = Phone(Copy("t", map = true).fill(west))
        val store = PieceStore(pieces)
        assertEquals(0L, store.changes)
        run(store, phone, Work()).bring(west)
        val built = store.changes
        assertTrue(built > 0, "a piece came")
        run(store, phone, Work()).bring(west)
        assertNotNull(run(store, phone, Work()).current(west))
        assertEquals(built, store.changes, "looked at and asked for again: the same pieces")
        store.remove(west)
        assertTrue(store.changes > built, "it went")
    }

    @Test
    fun aMapSwitchedOffAndOnAgainBuildsNothing() {
        val a = Copy("a", map = true).fill(west)
        val b = Copy("b", map = false).fill(west).apply { roads[Triple(14, px * 8, py * 8)] = road(5, 5, "Else") }
        val store = PieceStore(pieces)
        val work = Work()
        for (p in listOf(Phone(a), Phone(b), Phone(a), Phone(b))) run(store, p, work).bring(west)
        assertEquals(2, work.built.size)
        assertEquals(PieceStore.KEEP, files().size)
    }

    // ---- a stop at any moment ----

    @Test
    fun aKillMidBuildLosesThePieceInWorkAlone() {
        val phone = Phone(Copy("src", map = false).fill(west, east))
        val first = Work(stopAfter = 1)
        val store = PieceStore(pieces)
        val r = run(store, phone, first)
        r.bring(west)
        try { r.bring(east); error("not killed") } catch (_: Kill) {}
        // What a kill while writing leaves: a part of a file, a line cut off.
        File(pieces, "${east.x}-${east.y}-p1-${"0".repeat(32)}.idx.part").writeBytes(ByteArray(10))
        File(pieces, PieceStore.STAMPS).appendText("${east.x} ${east.y} abc")
        val work = Work()
        val next = PieceStore(pieces)
        both.forEach { run(next, phone, work).bring(it) }
        assertEquals(listOf(east), work.built)
        assertTrue(pieces.list()!!.none { it.endsWith(".part") })
        assertIs<RouteResult.Found>(crosses(next, phone))
    }

    /** Tiles whose files are closed from the [left]th map tile read on, as a map switched on or off leaves them; [reopen] is told. */
    private fun closing(p: Phone, left: Int, reopen: () -> Unit): PickedTiles {
        var n = left
        return PickedTiles(p.held, p::block, hash = { _, t -> if (--n == 0) reopen(); if (n <= 0) throw java.nio.channels.ClosedChannelException(); t.hash() })
    }

    @Test
    fun aMapSwitchedMidBuildClosesTheFilesAndTheBuildGoesOn() {
        val store = PieceStore(pieces)
        val phone = Phone(Copy("t", map = true).fill(west, east))
        var opened = 0
        val work = Work()
        val closed = closing(phone, 5) { opened++ }
        val run = PieceRun(store, { if (opened == 0) closed else phone.picked }, { TileService.kotlinDecoder }, work, moved = { opened })
        both.forEach { assertNotNull(run.bring(it)) }
        assertEquals(both, work.built)
        assertEquals(listOf(west), work.again, "told once")
        assertIs<RouteResult.Found>(crosses(store, phone))
        // The same failure with nothing opened anew is a fault of the file, and is told at once.
        val broken = closing(phone, 5) {}
        val fault = PieceRun(PieceStore(File(dir, "other")), { broken }, { TileService.kotlinDecoder }, Work())
        kotlin.test.assertFailsWith<java.nio.channels.ClosedChannelException> { fault.bring(west) }
    }

    /** The maps are closed under the build's own reads: at a road's tile, and at a height's. */
    @Test
    fun aMapSwitchedUnderTheBuildsOwnReadsIsReadAgainFromTheNewOnes() {
        for (left in listOf(5, 66)) {
            val phone = Phone(Copy("t", map = true).fill(west, east))
            var opened = 0
            var building = false
            var n = left
            fun closed(reopen: () -> Unit) = Phone(*phone.copies).apply { onRead = { if (building && --n < 0) { reopen(); throw java.nio.channels.ClosedChannelException() } } }.picked
            val store = PieceStore(File(dir, "at $left"))
            val work = Work()
            val turns = object : PieceRun.Work by work { override fun turn(block: () -> Unit) { building = true; try { block() } finally { building = false } } }
            val first = closed { opened++ }
            val run = PieceRun(store, { if (opened == 0) first else phone.picked }, { TileService.kotlinDecoder }, turns, moved = { opened })
            both.forEach { assertNotNull(run.bring(it)) }
            assertEquals(1, opened, "closed at read $left")
            assertEquals(both, work.built)
            assertEquals(listOf(west), work.again)
            val whole = PieceStore(File(dir, "whole $left"))
            assertEquals(run(whole, phone, Work()).bring(west)!!.path.readBytes().toList(), store.last(west)!!.path.readBytes().toList(), "the piece of an undisturbed build")
            n = left
            val broken = closed {}
            kotlin.test.assertFailsWith<java.nio.channels.ClosedChannelException> { PieceRun(PieceStore(File(dir, "broken $left")), { broken }, { TileService.kotlinDecoder }, turns).bring(west) }
        }
    }

    /** One look at a large area asks for more blocks than the picks keep: every block's number is another then, no tile is. */
    @Test
    fun aPieceIsKeptThoughThePicksForgotItsBlockMeanwhile() {
        val area = Copy("src", map = false).fill(west, east)
        val phone = Phone(area)
        val areas = listOf(area.holding)
        val picks = io.github.jasondorjeshort.dystopo.app.HeldPicks({ areas }) { true }
        val picked = PickedTiles(phone.held, picks::block)
        fun numbers(s: Square) = listOf(picks.generationOf(BlockKey(BlockLayer.MAP, 11, s.x, s.y))) + PieceKey.tiles(s.x, s.y, 13).map { (x, y) -> picks.generationOf(BlockKey(BlockLayer.ELEVATION, 13, x, y)) }
        val before = numbers(west)
        fun look() { for (i in 0 until 2100) picks.block(BlockKey(BlockLayer.MAP, 11, i % 50, i / 50)) }
        val work = Work()
        val busy = object : PieceRun.Work by work { override fun turn(block: () -> Unit) { block(); look() } override fun checkpoint() {} override fun admit(s: Square, size: Sizes) { look() } }
        val store = PieceStore(pieces)
        assertNotNull(PieceRun(store, { picked }, { TileService.kotlinDecoder }, busy, moved = ::numbers).bring(west))
        assertNotEquals(before, numbers(west), "the picks forgot the block")
        assertEquals(listOf(west), work.built)
    }

    @Test
    fun aPieceOfATileStoredAnewMeanwhileIsBuiltAgain() {
        val area = Copy("src", map = false).fill(west)
        val phone = Phone(area)
        val stamp = phone.picked.stamp(west)
        var fresh = false
        val work = Work()
        val late = object : PieceRun.Work by work { override fun checkpoint() { if (!fresh) { fresh = true; area.roads[Triple(14, px * 8, py * 8)] = road(3, 3, "New") } } } // at the build's first tile
        val store = PieceStore(pieces)
        val p = assertNotNull(PieceRun(store, { phone.picked }, { TileService.kotlinDecoder }, late).bring(west))
        assertEquals(stamp, phone.picked.stamp(west), "the copy and its tiles are named as before")
        assertEquals(phone.picked.tiles(west)!!.key, p.key)
        assertEquals(listOf(p.key), store.keys(west), "nothing is kept under the key of the tiles before")
    }

    @Test
    fun aMapSwitchedMidTakeoverIsNoFailure() {
        val area = Copy("src", map = false).fill(west, east)
        val phone = Phone(area)
        var opened = 0
        val closed = closing(phone, 5) { opened++ }.of(14) { "area:src" in it.holders }
        val old = OldGraph(oldGraph(area).file, oldGraph(area).archive, RoutePieces.Now { if (opened == 0) closed else phone.picked.of(14) { "area:src" in it.holders } })
        val work = Work()
        val run = PieceRun(PieceStore(pieces), { phone.picked }, { TileService.kotlinDecoder }, work, moved = { opened })
        run.adopt(old)
        assertEquals(1, opened)
        assertEquals(both.toSet(), work.adopted.toSet())
        both.forEach { assertNotNull(run.bring(it)) }
        assertEquals(emptyList(), work.built)
        assertTrue(run.retire(old, both))
    }

    @Test
    fun aFailedBuildIsAskedAgainOnceSomethingChanged() {
        val a = RoutePieces.Seen("maps", 1, 0)
        val b = RoutePieces.Seen("maps opened again", 1, 0)
        fun stopped(count: Int) = RoutePieces.Failure(count, emptyMap(), "a full disk", 1_000, stopped = true)
        fun again(status: String?, seen: RoutePieces.Seen?, now: RoutePieces.Seen, f: RoutePieces.Failure?, after: Long = 1) = RoutePieces.again(status, seen, now, f, 1_000 + after)
        assertTrue(again("error", a, b, stopped(1)) && again("ready", a, b, null))
        assertFalse(again("error", a, a, stopped(1)), "the same fault is not built at each use")
        assertTrue(again("error", a, a, stopped(1), RoutePieces.FAILED_MS), "but after a while: a read may fail once")
        assertTrue(again("error", a, b, stopped(RoutePieces.RETRIES)))
        assertFalse(again("error", a, b, stopped(RoutePieces.RETRIES + 1), RoutePieces.FAILED_MS), "a damaged map is not built at every change")
        assertFalse(again("error", null, a, stopped(1)) || again("building", a, b, null) || again(null, null, a, null))
    }

    /** [phone]'s tiles with those of [west] failing while [bad] says so. */
    private fun failing(phone: Phone, bad: () -> Boolean) = PickedTiles(phone.held, phone::block, hash = { _, t -> if (bad() && t.x shr (t.z - 11) == west.x) throw java.io.IOException("a bad read"); t.hash() })

    @Test
    fun aBlockThatFailsHoldsNoOtherUpAndIsTriedAgainAfterAWhile() {
        val area = Copy("src", map = false).fill(west, east)
        val phone = Phone(area)
        val old = oldGraph(area)
        var bad = true
        val picked = failing(phone) { bad }
        val store = PieceStore(pieces)
        val work = Work()
        val passed = ArrayList<Square>()
        val run = PieceRun(store, { picked }, { TileService.kotlinDecoder }, work, clock = { 5_000 })
        val faults = run.all(old, both) { passed += it }
        assertEquals(setOf(west), faults.keys)
        assertEquals(listOf(east), passed)
        assertTrue(old.file.exists(), "it answers in the block left out")
        // Left out while its tiles are the same, for a while: nothing is read or used up.
        val fault = faults.getValue(west)
        val stamp = picked.stamp(west)!!
        assertTrue(fault.holds(stamp, 5_001))
        assertFalse(fault.holds("others", 5_001) || fault.holds(stamp, 5_000 + RoutePieces.FAILED_MS) || fault.holds(null, 5_001))
        val a = RoutePieces.Seen("maps", 1, 0)
        val first = RoutePieces.failed(null, RoutePieces.Broken(faults, faults.keys, 2), a, a, 5_000)
        assertEquals(1 to setOf(west), first.count to first.blocks.keys)
        assertEquals(emptyMap(), run.all(null, both, skip = setOf(west)) { passed += it })
        val second = RoutePieces.failed(first, RoutePieces.Broken(first.blocks, emptySet(), 2), a, a, 6_000)
        assertEquals(1, second.count, "it was not tried")
        assertFalse(RoutePieces.again("error", a, a, second, 6_001))
        assertTrue(RoutePieces.again("error", a, a, second, 5_000 + RoutePieces.FAILED_MS))
        // One that fails always is left out again each time; the one bad read is over.
        assertEquals(setOf(west), run.all(null, both) { passed += it }.keys)
        bad = false
        assertEquals(emptyMap(), run.all(old, both) { passed += it })
        assertEquals(listOf(east, west), passed)
        assertFalse(old.file.exists())
        // A route that waited for the build is planned on what there is.
        val net = PieceNet(emptyMap())
        assertEquals("ready", GraphBuilds.ending("error", second, net))
        assertEquals("error", GraphBuilds.ending("error", RoutePieces.Failure(1, emptyMap(), "", 0, stopped = true), net))
        assertEquals("error", GraphBuilds.ending("error", second, null))
    }

    // ---- T578b: on use ----

    /** The route [crosses] takes, over what a route finds on [phone] ([PieceFinder]). */
    private fun onUse(finder: PieceFinder): RouteResult {
        val lat = WebMercator.yToLat(py * 8 + 4.5, 14)
        return TileRouter(TiledGraph(emptyList(), find = finder)).route(lat, WebMercator.xToLon(px * 8 + 2.25, 14), lat, WebMercator.xToLon(px * 8 + 13.75, 14), TravelMode.HIKE)
    }

    @Test
    fun aPieceWhoseMapWasRemovedAnswersNoRoute() {
        val area = Copy("src", map = false).fill(west, east)
        val store = PieceStore(pieces)
        both.forEach { run(store, Phone(area), Work()).bring(it) }
        assertIs<RouteResult.Found>(onUse(PieceFinder(store, Phone(area).picked, both.toSet())))
        // The area is deleted: its pieces are on the disk still, and nothing holds their ground; nor does what was browsed there.
        val browsed = Phone(browsed = mapOf(Triple(14, px * 8 + 2, py * 8 + 4) to road(1, 1)))
        for (none in listOf(Phone(), browsed)) for (checked in listOf(both.toSet(), emptySet())) {
            val finder = PieceFinder(store, none.picked, checked)
            assertIs<RouteResult.Failed>(onUse(finder))
            both.forEach { assertFalse(finder.at(it).held || finder.has(it) || finder.at(it).missing) }
        }
        assertEquals(2, files().size, "kept for when the area comes back")
        // One of two holders goes: the other's ground is held, and the piece of both answers until its own is built.
        val map = Copy("t", map = true).fill(west)
        val finder = PieceFinder(store, Phone(map).picked, both.toSet())
        assertTrue(finder.has(west) && finder.at(west).current == false)
        assertFalse(finder.has(east))
    }

    @Test
    fun aChangedPieceAnswersUntilItIsBuiltAndTheRouteIsTold() {
        val area = Copy("src", map = false).fill(west, east)
        val store = PieceStore(pieces)
        both.forEach { run(store, Phone(area), Work()).bring(it) }
        area.version = "2"
        area.roads[Triple(14, px * 8 + 9, py * 8 + 1)] = road(3, 3, "New road")
        val phone = Phone(area)
        run(store, phone, Work()).bring(west) // the same tiles under another name
        val finder = PieceFinder(store, phone.picked, setOf(west))
        assertIs<RouteResult.Found>(onUse(finder))
        val c = finder.check(both)
        assertFalse(c.newer)
        assertEquals(listOf(east) to listOf(east), c.changed to c.due)
        assertEquals(emptyList(), PieceFinder(store, phone.picked, emptySet(), waits = { _, _ -> true }).also { onUse(it) }.check(both).due, "an automatic refresh's waits")
        // A download goes on there: each tile that comes would have the block built, and the route planned, once more.
        val coming = PieceFinder(store, phone.picked, emptySet(), loading = { "a0001" }).also { onUse(it) }.check(both)
        assertEquals(listOf(east), coming.changed)
        assertEquals(emptyList<Square>() to mapOf(east to "a0001"), coming.due to coming.loading)
        assertEquals(emptyMap(), PieceFinder(store, phone.picked, emptySet(), waits = { _, _ -> true }, loading = { "a0001" }).also { onUse(it) }.check(both).loading, "what waits a day waits for no download")
        // Built meanwhile: the route is planned again on the newer piece.
        run(store, phone, Work()).bring(east)
        assertTrue(finder.check(both).newer)
        assertEquals(emptyList(), PieceFinder(store, phone.picked, both.toSet()).check(both).changed)
    }

    @Test
    fun aRouteFindsNoPieceWhereNoneIsBuiltAndNoHoleWhereNoRoadIs() {
        val nothing = Square(px + 2, py)
        val area = Copy("src", map = false).fill(west, east).apply { for ((x, y) in PieceKey.tiles(nothing.x, nothing.y, 14)) roads[Triple(14, x, y)] = ByteArray(0) }
        val phone = Phone(area)
        val store = PieceStore(pieces)
        run(store, phone, Work()).bring(west)
        run(store, phone, Work()).bring(nothing)
        for (checked in listOf(emptySet(), setOf(west, east, nothing))) {
            val finder = PieceFinder(store, phone.picked, checked)
            assertTrue(finder.at(east).missing)
            assertFalse(finder.at(west).missing || finder.at(nothing).missing)
        }
        assertEquals(64, PieceFinder(store, phone.picked, emptySet()).ground(west).toSet().size)
    }

    @Test
    fun anAutomaticRefreshWaitsForThePieceToBeADayOldAndAnythingElseIsDue() {
        val area = Copy("src", map = false).fill(west, east)
        val store = PieceStore(pieces)
        both.forEach { run(store, Phone(area), Work()).bring(it) }
        area.version = "2"
        for (s in both) area.roads[Triple(14, s.x * 8 + 1, s.y * 8 + 1)] = road(3, 3, "New road")
        val phone = Phone(area)
        val built = store.last(west)!!.path.lastModified()
        fun lacks(now: Long, of: PieceStore = store) = both.filter(PieceRun(of, { phone.picked }, { TileService.kotlinDecoder }, Work(), waits = { s, stamp -> of.waits(s, stamp, now) })::lacks)
        assertEquals(both, lacks(built + 1_000), "the user's own Update is due at once")
        store.hold(west, phone.picked.stamp(west)!!)
        assertEquals(listOf(east), lacks(built + 1_000))
        assertEquals(listOf(east), lacks(built + 1_000, PieceStore(pieces)), "after a restart too")
        assertEquals(both, lacks(built + PieceStore.WAIT_MS), "a day later")
        assertEquals(both, lacks(built - 1_000), "a piece dated in the future waits for nothing")
        assertTrue(store.waits(east, phone.picked.stamp(east)!!, built + 1_000, changing = true), "while the refresh goes on")
        store.hold(east, phone.picked.stamp(east)!!)
        assertEquals(emptyList(), lacks(built + 1_000))
        assertEquals(both.toSet(), store.waiting())
        val before = store.rewrites
        store.release(both)
        assertEquals(before + 1, store.rewrites, "however many blocks")
        store.release(both)
        assertEquals(before + 1, store.rewrites, "nothing waits: nothing is written")
        assertEquals(both, lacks(built + 1_000), "a tapped Update")
        // A block with no piece never waits: a route there would have none.
        val none = Square(px, py + 1)
        store.hold(none, "stamp")
        assertNull(store.keyAt(none, "stamp"))
        // Held back, it is built when its day is over, once.
        store.hold(west, phone.picked.stamp(west)!!)
        val work = Work()
        fun all(now: Long) = PieceRun(store, { phone.picked }, { TileService.kotlinDecoder }, work, waits = { s, stamp -> store.waits(s, stamp, now) }).all(null, both) {}
        all(built + 1_000)
        assertEquals(listOf(east), work.built)
        all(built + PieceStore.WAIT_MS)
        all(built + 3 * PieceStore.WAIT_MS)
        assertEquals(listOf(east, west), work.built)
    }

    /** The marks of refreshes over [area]'s two blocks, each block's stamp another when a tile of it goes ([Marked.change]). */
    private inner class Marked {
        val area = Copy("src", map = false).fill(west, east)
        val store = PieceStore(pieces)
        val phone = Phone(area)
        val order: java.util.concurrent.ExecutorService = java.util.concurrent.Executors.newSingleThreadExecutor()
        /** Called before each stamp the marks read, on their thread. */
        @Volatile var reads: () -> Unit = {}
        val marks = RefreshMarks(store, order, { val p = phone.picked; { s: Square -> reads(); p.stamp(s) } }, { both })
        private var n = 0
        init { both.forEach(::build) }
        fun build(s: Square) = run(store, phone, Work()).bring(s)
        fun change(s: Square) { area.roads.remove(Triple(14, s.x * 8 + n % 8, s.y * 8 + n++ / 8)) }
        fun waiting() = both.filter { s -> store.waits(s, phone.picked.stamp(s)!!, System.currentTimeMillis() + 1_000, marks.changing(s)) }
        /** The refresh at work changes a tile of [s]. */
        fun come(s: Square) { marks.reached(s); change(s) }
        fun refresh(during: () -> Unit) { marks.began("a", auto = true); during(); marks.ended("a", auto = true)!!.get() }
    }

    @Test
    fun onlyWhatARefreshAloneChangedWaits() {
        val m = Marked()
        m.refresh { m.come(west); assertEquals(listOf(west), m.waiting(), "while it goes on") }
        assertEquals(listOf(west), m.waiting(), "and what it left alone has its piece")
        m.refresh { m.come(west) }
        assertEquals(listOf(west), m.waiting(), "another the same day")
        m.marks.began("a", auto = false)!!.get()
        assertEquals(emptyList(), m.waiting(), "the user's own Update begins")
        m.change(east)
        m.marks.ended("a", auto = false)!!.get()
        assertEquals(emptyList(), m.waiting())
        m.refresh { m.come(east); m.come(west) }
        assertEquals(emptyList(), m.waiting(), "changed by the user before the refresh, and not built yet")
        both.forEach(m::build)
        m.refresh { m.come(east) }
        assertEquals(listOf(east), m.waiting())
        m.order.shutdown()
    }

    @Test
    fun aRefreshReadsABlocksStampAsItComesToItAndNoOthers() {
        val m = Marked()
        val read = java.util.concurrent.atomic.AtomicInteger()
        m.reads = { read.incrementAndGet() }
        m.marks.began("a", auto = true)
        assertEquals(0, read.get(), "a large area's first tile waits for no stamp")
        m.marks.reached(west)
        m.marks.reached(west)
        m.marks.reached(Square(px, py + 1)) // no block of the area
        assertEquals(1, read.get())
        m.change(west)
        m.marks.ended("a", auto = true)!!.get()
        assertEquals(2, read.get(), "nor does its end look at a block it never came to")
        m.marks.reached(east)
        assertEquals(2, read.get(), "no refresh is at work")
        assertEquals(listOf(west), m.waiting())
        m.order.shutdown()
    }

    /** A refresh cut short marks what it changed; the run that ends it drops the old version's tiles there, and comes to none of them. */
    @Test
    fun aMarkStaysWhenALaterRunChangesItsBlockAtItsEnd() {
        val m = Marked()
        m.refresh { m.come(west) }
        m.refresh { m.change(west); assertEquals(listOf(west), m.waiting(), "before it is marked anew") }
        assertEquals(listOf(west), m.waiting())
        m.build(west)
        m.refresh { m.change(west) }
        assertEquals(emptyList(), m.waiting(), "built since: it waits for nothing")
        m.order.shutdown()
    }

    @Test
    fun aTileChangesTheBlocksThatReadIt() {
        fun under(layer: BlockLayer, z: Int, x: Int, y: Int) = RefreshMarks.under(layer, z, x, y)
        for (z in 11..14) assertEquals(listOf(west), under(BlockLayer.MAP, z, px shl (z - 11), py shl (z - 11)), "z$z")
        assertEquals(listOf(west), under(BlockLayer.ELEVATION, 15, px * 16 + 15, py * 16 + 15))
        assertEquals(setOf(Square(px / 2 * 2, py / 2 * 2), Square(px / 2 * 2 + 1, py / 2 * 2), Square(px / 2 * 2, py / 2 * 2 + 1), Square(px / 2 * 2 + 1, py / 2 * 2 + 1)), under(BlockLayer.ELEVATION, 10, px / 2, py / 2).toSet())
        assertEquals(emptyList(), under(BlockLayer.ELEVATION, 9, px / 4, py / 4))
        assertEquals(emptyList(), under(BlockLayer.MAP, 10, px / 2, py / 2))
    }

    @Test
    fun aMapSwitchedDuringOrAfterARefreshIsDueAtOnce() {
        val m = Marked()
        val over = io.github.jasondorjeshort.dystopo.packs.PackPrecedence.tileBounds(13, west.x * 4 + 1, west.y * 4 + 1).let { doubleArrayOf(it.minLon, it.minLat, it.maxLon, it.maxLat) }
        m.refresh { m.marks.reopened(listOf(over))!!.get(); both.forEach(m::come) } // the refresh comes to the block after the switch
        assertEquals(listOf(east), m.waiting())
        both.forEach(m::build)
        m.refresh { both.forEach(m::come); m.marks.reopened(listOf(over))!!.get() }
        assertEquals(listOf(east), m.waiting(), "nobody asked for what changed beside the map")
        both.forEach(m::build)
        m.refresh { both.forEach(m::come) }
        assertEquals(both, m.waiting())
        assertNull(m.marks.reopened(emptyList()), "opened anew with the same maps")
        m.marks.reopened(listOf(over))!!.get()
        assertEquals(listOf(east), m.waiting())
        m.order.shutdown()
        val a = "map:a@1" to doubleArrayOf(0.0, 0.0, 1.0, 1.0); val b = "map:b@1" to doubleArrayOf(2.0, 0.0, 3.0, 1.0); val b2 = "map:b@2" to b.second
        assertEquals(emptyList(), RefreshMarks.changed(listOf(a, b), listOf(b, a)))
        assertEquals(listOf(b.second), RefreshMarks.changed(listOf(a), listOf(a, b)))
        assertEquals(2, RefreshMarks.changed(listOf(a, b), listOf(a, b2)).size, "replaced")
    }

    @Test
    fun theUsersActsAndTheRefreshesAreTakenInTheirOrder() {
        val m = Marked()
        m.marks.began("a", auto = true)
        m.come(west)
        m.come(east)
        val marking = java.util.concurrent.CountDownLatch(1)
        val gate = java.util.concurrent.CountDownLatch(1)
        m.reads = { marking.countDown(); gate.await() }
        m.marks.ended("a", auto = true)
        marking.await()
        m.marks.began("a", auto = false) // tapped while the refresh's marks are being written
        gate.countDown()
        m.order.submit(Runnable {}).get()
        assertEquals(emptyList(), m.waiting(), "the tap came last")
        m.order.shutdown()
    }

    /** A map's box cuts the block: which of its tiles there are is told without reading any ([LongRoutes.pieceMap] asks up to 1,500 blocks an end). */
    @Test
    fun theGroundOfABlockIsToldWithoutReadingATile() {
        val cut = WebMercator.xToLon(px * 8 + 3.5, 14)
        val phone = Phone(Copy("t", map = true, box = PackBounds(-180.0, -85.0, cut, 85.0)).fill(west))
        phone.asked.clear()
        assertTrue(phone.picked.holds(west))
        val ground = phone.picked.ground(west)
        assertEquals(emptySet(), phone.asked)
        assertEquals(32, ground.toSet().size, "the fourth column is cut, and held")
    }

    @Test
    fun aMapThatEndsAboveTheBlocksAnswersOnlyWithItsOwnGraph() {
        val deep = Phone(Copy("src", map = false).fill(west))
        val store = PieceStore(pieces)
        val piece = run(store, deep, Work()).bring(west)!!.graph
        val z10 = Copy("wide", map = true).apply { roads[Triple(10, px shr 1, py shr 1)] = road(1, 1) }
        for (checked in listOf(emptySet(), setOf(west))) {
            val at = PieceFinder(store, Phone(z10).picked, checked).at(west)
            assertFalse(at.held || at.missing, "held only shallower than z11: nothing to build")
            assertNull(at.file, "nor does the piece of the tiles that are gone answer")
            assertSame(piece, PieceFinder(store, Phone(z10).picked, checked, wide = { piece }).at(west).file)
        }
    }

    @Test
    fun noDateOfAPieceBuildsAnythingAgain() {
        val area = Copy("src", map = false).fill(west, east)
        val phone = Phone(area)
        val old = oldGraph(area) // as v0.1.60 left it
        run(PieceStore(pieces), phone, Work()).all(old, both) {}
        val now = System.currentTimeMillis()
        for (at in listOf(now, now - 400 * PieceStore.WAIT_MS, now + 400 * PieceStore.WAIT_MS)) {
            for (f in pieces.listFiles()!!) if (f.name.endsWith(".idx")) assertTrue(f.setLastModified(at))
            for (stamps in listOf(true, false)) { // a restore may bring the pieces without what was known of them
                if (!stamps) File(pieces, PieceStore.STAMPS).delete()
                val store = PieceStore(pieces)
                val work = Work()
                val r = PieceRun(store, { phone.picked }, { TileService.kotlinDecoder }, work, waits = { s, stamp -> store.waits(s, stamp, now) })
                assertEquals(emptyMap(), r.all(null, both) {})
                assertEquals(emptyList(), work.built)
                assertIs<RouteResult.Found>(crosses(store, phone))
            }
        }
    }

    @Test
    fun aBlockThatAlwaysFailsIsTriedLessAndLessOften() {
        val area = Copy("src", map = false).fill(west, east)
        val phone = Phone(area)
        val old = oldGraph(area) // so each run fails twice there, taking the block over and building it: once for the pause
        var now = 0L
        var bad = true
        val picked = failing(phone) { bad }
        val had = HashMap<Square, PieceRun.Fault>()
        val store = PieceStore(pieces)
        fun all() = PieceRun(store, { picked }, { TileService.kotlinDecoder }, Work(), clock = { now }, had = had).all(old, both) {}
        val pauses = (1..12).map { all().getValue(west).pauseMs.also { now += it } }
        assertEquals(listOf(1L, 2L, 4L, 8L).map { it * RoutePieces.FAILED_MS }, pauses.take(4))
        assertEquals(PieceStore.WAIT_MS, pauses.last(), "at most a day")
        assertEquals(pauses.sorted(), pauses)
        assertTrue(had.getValue(west).let { it.holds(it.stamp, now - 1) && !it.holds("other tiles", now - 1) }, "other tiles are tried at once")
        bad = false
        assertEquals(emptyMap(), all())
        assertEquals(emptyMap(), had, "and it is forgotten once it is built")
    }

    /** T578b: a route's step failed at a block two areas were already building: one failure of the same tiles, not three. */
    @Test
    fun aFailureOfABlockHeldOutAlreadyIsTheSameFailure() {
        val phone = Phone(Copy("t", map = true).fill(west, east))
        val had = HashMap<Square, PieceRun.Fault>()
        var now = 0L
        fun build() = PieceRun(PieceStore(pieces), { failing(phone) { true } }, { TileService.kotlinDecoder }, Work(), clock = { now }, had = had).all(null, listOf(west)) {}.getValue(west)
        val first = build()
        now = RoutePieces.FAILED_MS - 1
        assertSame(first, build(), "named by the second build as well, and its pause ends when it would have")
        assertEquals(1, had.getValue(west).times)
        now++
        assertEquals(2, build().times, "tried after the pause: a failure of its own")
    }

    /** T578b: what another build found of a block holds for an area's or a map's too. */
    @Test
    fun aBuildSkipsWhatAnyOtherFailedAt() {
        fun fault(at: Long) = PieceRun.Fault("tiles", java.io.IOException("a damaged file"), at)
        val far = Square(west.x + 9, west.y)
        val shared = mapOf(west to fault(5), far to fault(5))
        fun skips(own: Map<Square, PieceRun.Fault> = emptyMap(), stamp: String? = "tiles", now: Long = 6) = RoutePieces.skips(both, own, shared, { stamp }, now).keys
        assertEquals(setOf(west), skips(), "a route's failure, before this one ever failed; of its own blocks only")
        assertEquals(setOf(west, east), skips(own = mapOf(east to fault(5))))
        assertEquals(emptySet(), skips(stamp = "other tiles"))
        assertEquals(emptySet(), skips(now = 5 + RoutePieces.FAILED_MS), "after the pause")
        assertEquals(emptySet(), RoutePieces.skips(both, emptyMap(), mapOf(west to PieceRun.Fault("", PieceRun.Changing(west), 5)), { "tiles" }, 6).keys, "it only changed under the other: the download may be over")
    }

    @Test
    fun aBlockWhoseReadFailedAsTheMapsWereReopenedIsTriedAgainAtOnce() {
        val phone = Phone(Copy("t", map = true).fill(west, east))
        var opened = 0
        var failed = 0
        val picked = PickedTiles(phone.held, phone::block, hash = { _, t ->
            if (t.x shr (t.z - 11) == west.x && failed < 2) { if (failed++ == 0) opened++; throw java.nio.channels.ClosedChannelException() } // once as they close, once more before they are open
            t.hash()
        })
        val had = HashMap<Square, PieceRun.Fault>()
        val work = Work()
        val faults = PieceRun(PieceStore(pieces), { picked }, { TileService.kotlinDecoder }, work, moved = { opened }, had = had).all(null, both) {}
        assertEquals(emptyMap(), faults)
        assertEquals(listOf(east, west), work.built, "after the others, not ten minutes later")
        assertTrue(had.isEmpty())
        assertTrue(PieceRun.Fault("s", java.io.IOException("closed"), 5, reopened = true).over(5))
    }

    /** T578b: a route's step and an area's own build at the same block; and a block that is left out. */
    @Test
    fun aRoutesStepCountsThePiecesThatAreThereWhoeverMadeThem() {
        val phone = Phone(Copy("src", map = false).fill(west, east))
        val picked = failing(phone) { true }
        val store = PieceStore(pieces)
        val areas = Work()
        val mine = Work()
        val beside = object : PieceRun.Work by mine {
            override fun turn(block: () -> Unit) { PieceRun(store, { picked }, { TileService.kotlinDecoder }, areas).all(null, listOf(east)) {}; block() }
        }
        fun step(vararg s: Square) = RouteAsk.State(s.toList(), RouteAsk.Plan(user = true))
        val run = PieceRun(store, { picked }, { TileService.kotlinDecoder }, beside)
        val before = PieceFinder(store, picked, setOf(east))
        assertTrue(before.at(east).missing)

        val out = step(west)
        assertEquals(setOf(west), out.bring(run).keys)
        assertEquals(Triple(0, "error", false), Triple(out.done, out.status, out.brought), "left out, and none made")

        val some = step(west, east)
        assertEquals(setOf(west), some.bring(run).keys)
        assertEquals(listOf(east) to emptyList<Square>(), areas.built to mine.built)
        assertEquals(Triple(1, "ready", true), Triple(some.done, some.status, some.brought), "the area's build made it")
        assertTrue(before.at(east).missing, "one plan sees one state")
        assertTrue(PieceFinder(store, picked, setOf(east)).has(east), "the next plan's network has it")
        assertTrue(step(east).also { it.bring(run) }.brought, "made before the step began")
    }

    @Test
    fun aFaultThatIsNoBlocksStopsTheBuild() {
        val nothing = Square(px + 2, py)
        val area = Copy("src", map = false).fill(east).apply { for ((x, y) in PieceKey.tiles(nothing.x, nothing.y, 14)) roads[Triple(14, x, y)] = ByteArray(0) }
        val phone = Phone(area)
        val full = object : PieceRun.Work by Work() { override fun begin(s: Square) { if (s == east) throw IllegalStateException("a full disk") } }
        val run = PieceRun(PieceStore(pieces), { phone.picked }, { TileService.kotlinDecoder }, full)
        kotlin.test.assertFailsWith<IllegalStateException>("not pinned on the block before") { run.all(null, listOf(nothing, east)) {} }
    }

    @Test
    fun aBlockUnderADownloadIsLeftOutForAPause() {
        val area = Copy("src", map = false).fill(west, east)
        val phone = Phone(area)
        var n = 0
        val work = Work()
        val busy = object : PieceRun.Work by work { override fun checkpoint() { val k = Triple(14, px * 8, py * 8); area.roads[k] = road(3, 3, "New ${n++}") } } // stored anew at each read
        val faults = PieceRun(PieceStore(pieces), { phone.picked }, { TileService.kotlinDecoder }, busy, clock = { 5_000 }).all(null, both) {}
        assertEquals(setOf(west), faults.keys)
        assertEquals(listOf(east), work.built)
        val f = faults.getValue(west)
        assertIs<PieceRun.Changing>(f.why)
        assertTrue(f.holds("whatever came since", 5_001))
        assertFalse(f.holds("whatever came since", 5_000 + RoutePieces.CHANGING_MS))
        val a = RoutePieces.Seen("maps", 1, 0)
        assertEquals(0, RoutePieces.failed(null, RoutePieces.Broken(faults, faults.keys, 2), a, a, 5_000).count, "no retry used up")
    }

    /** The old graph of a map ending above the blocks' zoom, beside a map or area with roads of its own, built or not. */
    @Test
    fun aCoarseGraphDoesNotAnswerWhereADetailedOneIsStillBuilt() {
        val phone = Phone(Copy("t", map = true).fill(west))
        val piece = run(PieceStore(pieces), phone, Work()).bring(west)!!.graph
        val s = RoutePlanner.State("wide", File(dir, "w.pmtiles"), null, File(dir, "w.idx"), 0, 0, doubleArrayOf(-180.0, -85.0, 180.0, 85.0))
        s.net = PieceNet(both.associateWith { PieceNet.Held(piece, 9) }, wide = true)
        val open = RoutePlanner.open(listOf(s)) { { it == west } }.single()
        assertEquals(setOf(east), open.net.files.keys)
        assertFalse(open.holds(46.79, -121.735))
        assertTrue(RoutePlanner.open(listOf(s)) { { true } }.isEmpty())
        assertTrue(RoutePlanner.open(listOf(s)) { { false } }.single().holds(46.79, -121.735))
    }

    @Test
    fun onlyARealFailureUsesARetryUp() {
        val a = RoutePieces.Seen("maps", 1, 0)
        val b = RoutePieces.Seen("maps opened again", 2, 0)
        val more = RoutePieces.Seen("maps", 2, 0)
        assertEquals(2, RoutePieces.failures(1, java.io.IOException("a damaged file"), a, more))
        assertEquals(1, RoutePieces.failures(1, PieceRun.Changing(west), a, more), "a download at work in the block")
        assertEquals(1, RoutePieces.failures(1, java.nio.channels.ClosedChannelException(), a, b), "the maps were opened anew")
        assertEquals(2, RoutePieces.failures(1, IllegalStateException("no tiles"), a, b))
        // Of the blocks left out only one that was tried now and failed counts.
        val left = mapOf(west to PieceRun.Fault("stamp", java.io.IOException("a damaged file"), 5), east to PieceRun.Fault("", PieceRun.Changing(east), 5))
        fun count(vararg fresh: Square) = RoutePieces.failures(1, RoutePieces.Broken(left, fresh.toSet(), 9), a, more)
        assertEquals(listOf(2, 1, 1), listOf(count(west), count(east), count()))
    }

    @Test
    fun aRouteKeepsTheNetworkItBeganWith() {
        val s = RoutePlanner.State("t", File(dir, "t.pmtiles"), null, File(dir, "t.idx"), 0, 0, doubleArrayOf(-180.0, -85.0, 180.0, 85.0))
        val phone = Phone(Copy("t", map = true).fill(west))
        s.net = PieceNet(mapOf(west to PieceNet.Held(run(PieceStore(pieces), phone, Work()).bring(west)!!.graph, PieceNet.CURRENT)))
        val open = RoutePlanner.open(listOf(s)).single()
        s.net = null // the map is looked up again while the route waits for an area
        assertTrue(open.holds(46.79, -121.735))
        assertEquals(1, PieceNet.merge(listOfNotNull(open.net)).size)
    }

    @Test
    fun aPieceDeletedReplacedOrDamagedIsAHoleThenBuiltAgain() {
        val phone = Phone(Copy("src", map = false).fill(west))
        val store = PieceStore(pieces)
        val work = Work()
        val p = run(store, phone, work).bring(west)!!
        assertSame(p.graph, run(store, phone, work).bring(west)!!.graph, "one object as long as the file stands")
        val g = TiledGraph(emptyList(), files = listOf(p.graph))
        assertNotNull(p.graph.archive, "opened: its header is in memory")
        p.path.delete()
        assertTrue(g.pieces(west.x, west.y).isEmpty(), "gone under a live graph: a hole")
        assertEquals("piece-${west.x}-${west.y}", g.cache.corrupt().single()["file"], "named")
        val q = run(store, phone, work).bring(west)!!
        assertNotSame(p.graph, q.graph)
        assertEquals(1, TiledGraph(emptyList(), files = listOf(q.graph)).pieces(west.x, west.y).size)
        // Damaged in place, its length and time as they were: found by the route, dropped when read again.
        val bytes = q.path.readBytes(); val at = q.path.lastModified()
        q.path.writeBytes(bytes.also { it[it.size / 2] = (it[it.size / 2] + 1).toByte() })
        q.path.setLastModified(at)
        store.distrust(west, q.key)
        assertNull(store.get(west, q.key))
        run(store, phone, work).bring(west)
        assertEquals(3, work.built.size)
    }

    /** T578e: a built piece behind a missing one hangs with no end yet: the map has nothing of it, and a drive takes it for ground still to be joined, not for the edge of the map. */
    @Test
    fun aPieceThatStandsApartIsStillToBeJoined() {
        val far = Square(east.x + 1, east.y)
        val phone = Phone(Copy("src", map = false).fill(west, east, far))
        val cache = GraphTileCache()
        val store = PieceStore(pieces, cache::forget)
        fun map() = LongRoutes.pieceMap("Area", doubleArrayOf(0.0, 0.0, 1.0, 1.0), PieceFinder(store, phone.picked, setOf(west, east, far), broken = cache::isCorrupt), listOf(west), { cache }).layer()!!.pieces
        for (s in listOf(west, far)) run(store, phone, Work()).bring(s)
        map().let { assertTrue(it.lacks(far.x, far.y) && it.pieces(far.x, far.y).isEmpty()) }
        run(store, phone, Work()).bring(east)
        map().let { assertTrue(!it.lacks(far.x, far.y) && it.pieces(far.x, far.y).size == 1) }
    }

    /** T578d: the map at an end of a drive knows the blocks beside its pieces that are to be built, a damaged piece's among them. */
    @Test
    fun theMapAtAnEndKnowsWhatIsStillToBeBuilt() {
        val phone = Phone(Copy("src", map = false).fill(west, east))
        val cache = GraphTileCache()
        val store = PieceStore(pieces, cache::forget)
        val work = Work()
        fun finder() = PieceFinder(store, phone.picked, both.toSet(), broken = cache::isCorrupt)
        fun map(f: PieceFinder) = LongRoutes.pieceMap("Area", doubleArrayOf(0.0, 0.0, 1.0, 1.0), f, listOf(west), { cache }).layer()!!.pieces
        run(store, phone, work).bring(west)
        map(finder()).let { assertTrue(it.lacks(east.x, east.y) && !it.lacks(west.x, west.y)) }
        val p = run(store, phone, work).bring(east)!!
        map(finder()).let { m ->
            assertEquals(1, m.pieces(east.x, east.y).size)
            assertFalse(m.lacks(east.x, east.y))
        }
        // Damaged in place, its length and time as they were: known once a search comes there, to this plan and to the next.
        val whole = p.path.readBytes(); val at = p.path.lastModified()
        fun write(bytes: ByteArray) { p.path.writeBytes(bytes); p.path.setLastModified(at) }
        write(whole.copyOf().also { it[it.size / 2] = (it[it.size / 2] + 1).toByte() })
        cache.clear()
        val f = finder()
        val m = map(f)
        assertFalse(f.at(east).missing, "nobody read it yet")
        assertTrue(m.pieces(east.x, east.y).isEmpty())
        for (g in listOf(f, finder())) assertTrue(g.at(east).missing && !g.has(east) && g(east.x, east.y) == null)
        assertTrue(m.lacks(east.x, east.y))
        // Whole after all when it is read again: it answers again, and nothing is built.
        write(whole)
        store.distrust(east, p.key)
        assertFalse(finder().at(east).missing)
        assertEquals(1, map(finder()).pieces(east.x, east.y).size)
        assertEquals(2, work.built.size)
        // Its header damaged: read by a store that opens it anew, as after a start, which gives it to no route.
        write(whole.copyOf().also { it[0] = (it[0] + 1).toByte() })
        assertTrue(PieceFinder(PieceStore(pieces), phone.picked, both.toSet(), broken = cache::isCorrupt).at(east).missing)
        // A piece that cannot be cut from the graph from before there were pieces: no store looks after that one.
        val old = PieceFile(east.x, east.y) { _, _ -> ByteArray(0) }
        fun olds() = PieceFinder(PieceStore(File(dir, "none")), phone.picked, both.toSet(), olds = { s -> old.takeIf { s == east } }, broken = cache::isCorrupt)
        val o = olds()
        assertFalse(o.at(east).missing, "nobody read it yet")
        assertTrue(LongRoutes.pieceMap("Area", doubleArrayOf(0.0, 0.0, 1.0, 1.0), o, listOf(east), { cache }).layer()?.pieces?.pieces(east.x, east.y).isNullOrEmpty())
        for (g in listOf(o, olds())) assertTrue(g.at(east).missing, "to be built, and not a hole that no route knows of")
    }

    /** An outdoors tile's `access` is about walking, the public schema's closes a road to all: each tile of a mixed block is read as its own. */
    @Test
    fun aMixedBlocksTilesAreReadEachUnderItsSchema() {
        fun track(name: String) = VectorTile(listOf(Layer("transportation", listOf(
            Feature(null, mapOf("class" to Value.StringValue("track"), "access" to Value.StringValue("no"), "name" to Value.StringValue(name)), Geometry.Lines(listOf(listOf(TilePoint(500, 500), TilePoint(3500, 3000))))),
        )))).encode()
        val a = Triple(14, px * 8 + 1, py * 8 + 1)
        val b = Triple(14, px * 8 + 5, py * 8 + 5)
        val map = Copy("t", map = true).fill(west).apply { roads[a] = track("Outdoors"); roads.remove(b) }
        val area = Copy("src", map = false, schema = MapSchema.PUBLIC).apply { roads[b] = track("Public") }
        val phone = Phone(map, area)
        val tile = run(PieceStore(pieces), phone, Work()).bring(west)!!.graph.archive!!.tile(west.x, west.y)!!
        fun flags(name: String) = (0 until tile.edgeCount).filter { tile.name(it) == name }.map { tile.edgeFlags[it].toInt() and io.github.jasondorjeshort.dystopo.routing.WayAttrs.MOTOR_NO }.toSet()
        assertEquals(setOf(io.github.jasondorjeshort.dystopo.routing.WayAttrs.MOTOR_NO), flags("Public"))
        assertEquals(setOf(0), flags("Outdoors"), "closed to walkers, not to cars")
        // and the key tells which tile was read as which
        val swapped = Phone(Copy("t", map = true, schema = MapSchema.PUBLIC).apply { roads += map.roads; heights += map.heights }, Copy("src", map = false).apply { roads[b] = track("Public") })
        assertNotEquals(phone.picked.tiles(west)!!.key, swapped.picked.tiles(west)!!.key)
    }

    // ---- the graphs from before ----

    /** The graph file an app before the pieces built for [area], one pass over its tiles; [version] is written into it. */
    private fun oldGraph(area: Copy, version: Int = 8, heights: Boolean = true): OldGraph {
        val ids = area.roads.keys.filter { it.first == 14 }.map { (z, x, y) -> TileIds.fromZxy(z, x, y) }.sorted()
        val g = RoutingGraphBuilder(if (heights) ElevationSampler { _, _ -> 500.0 } else null, "").build(14, ids, 46.79, "a-graph.idx", "a:1", 7L) { z, x, y -> area.roads[Triple(z, x, y)] }
        val bytes = GraphTileFile.encode(g)
        val end = 9 + (0..3).sumOf { (bytes[5 + it].toInt() and 0xFF) shl (8 * it) } - 4
        bytes[4] = version.toByte()
        var h = 0x811C9DC5.toInt() // the header's own checksum, FNV-1a
        for (i in 0 until end) h = (h xor (bytes[i].toInt() and 0xFF)) * 0x01000193
        for (i in 0..3) bytes[end + i] = (h ushr (8 * i)).toByte()
        val file = File(dir, "a-graph.idx").apply { writeBytes(bytes) }
        return assertNotNull(OldGraph.open(file, Phone(area).picked.of(14) { "area:src" in it.holders }) { it.source.fingerprint == "a:1" })
    }

    @Test
    fun anOldGraphAnswersAtOnceAndIsTakenOverWithNoPieceBuilt() {
        val area = Copy("src", map = false).fill(west, east)
        val phone = Phone(area)
        val old = oldGraph(area)
        val lat = WebMercator.yToLat(py * 8 + 4.5, 14)
        fun route(g: TiledGraph) = assertIs<RouteResult.Found>(TileRouter(g).route(lat, WebMercator.xToLon(px * 8 + 2.25, 14), lat, WebMercator.xToLon(px * 8 + 13.75, 14), TravelMode.HIKE)).plan.distanceM
        val before = route(TiledGraph(emptyList(), files = both.map(old::piece)))
        val store = PieceStore(pieces)
        val work = Work()
        val r = run(store, phone, work)
        r.adopt(old)
        assertEquals(both.toSet(), work.adopted.toSet())
        assertFalse(r.retire(old, both), "it stays, and answers, until every block's tiles were looked at")
        both.forEach { assertNotNull(r.bring(it)) }
        assertTrue(r.retire(old, both))
        assertFalse(old.file.exists(), "the old file goes once every piece is there")
        assertTrue(work.built.isEmpty(), "their key is the picked tiles'")
        assertEquals(before, assertIs<RouteResult.Found>(crosses(store, phone)).plan.distanceM, 1.0)
    }

    @Test
    fun eachBlockCountsAsItIsTakenOver() {
        val area = Copy("src", map = false).fill(west, east)
        val phone = Phone(area)
        val old = oldGraph(area)
        val passed = ArrayList<Square>()
        val seen = ArrayList<Int>()
        val work = object : PieceRun.Work by Work() { override fun begin(s: Square) { seen += passed.size } }
        PieceRun(PieceStore(pieces), { phone.picked }, { TileService.kotlinDecoder }, work).all(old, both) { passed += it }
        assertEquals(both.toSet(), passed.toSet())
        assertEquals(2, passed.size)
        assertEquals(listOf(0, 1), seen.take(2), "one is counted when the second begins")
        assertFalse(old.file.exists())
    }

    /** A map whose tiles end at z10: v0.1.60 made one graph of them, no block has a key at that zoom. */
    @Test
    fun aMapEndingAboveTheBlocksZoomIsNoFailureAndLeavesTheOthersAlone() {
        val wide = Copy("wide", map = true).apply { for (x in px / 2..px / 2 + 1) roads[Triple(10, x, py / 2)] = road(x, py / 2) }
        val area = Copy("src", map = false).fill(west)
        val phone = Phone(wide, area)
        val g = RoutingGraphBuilder(null, "").build(10, wide.roads.keys.map { (z, x, y) -> TileIds.fromZxy(z, x, y) }.sorted(), 46.79, "wide-graph.idx", "w:1", 7L) { z, x, y -> wide.roads[Triple(z, x, y)] }
        val file = File(dir, "wide-graph.idx").apply { writeBytes(RoutePieces.oldFile(g)) }
        val old = assertNotNull(OldGraph.open(file, phone.picked.of(10) { it.copy == "map:wide@1" }) { true })
        val work = Work()
        val r = PieceRun(PieceStore(pieces), { phone.picked }, { TileService.kotlinDecoder }, work, olds = { s -> listOf(old).filter { it.has(s) } })
        r.adopt(old)
        assertEquals(emptyList(), work.adopted)
        assertNotNull(r.bring(west), "the area over the same ground")
        assertEquals(listOf(west), work.built)
        assertNotNull(old.piece(west).archive, "and the old graph still answers")
        // where nothing else does: a block another holder has a piece of, also one from before, is that one's
        val net = PieceNet.wide(old)
        assertTrue(net.wide && net.has(46.79, -121.735) && net.files.size == old.blocks.size)
        val other = PieceNet(mapOf(west to PieceNet.Held(old.piece(east), 9)))
        val merged = PieceNet.merge(listOf(net, other))
        assertEquals(old.blocks.size, merged.size)
        assertTrue(merged.none { it === old.piece(west) })
    }

    @Test
    fun anOldGraphWithNoHeightsIsNotTakenOverWhereElevationIsHeld() {
        val area = Copy("src", map = false).fill(west, east)
        val file = oldGraph(area, heights = false)
        area.heights.keys.removeAll { it.second / 4 == east.x } // the elevation came for one block
        val old = assertNotNull(OldGraph.open(file.file, Phone(area).picked.of(14) { "area:src" in it.holders }) { true })
        val work = Work()
        val r = run(PieceStore(pieces), Phone(area), work)
        r.adopt(old)
        assertEquals(listOf(east), work.adopted)
        assertFalse(r.retire(old, both))
        both.forEach { r.bring(it) }
        assertEquals(listOf(west), work.built)
        assertTrue(r.retire(old, both), "every block is there: taken over, or built with its heights")
    }

    @Test
    fun aDamagedTileOfAnOldGraphIsBuiltAndTheRestTakenOver() {
        val area = Copy("src", map = false).fill(west, east).apply { heights.clear() }
        val good = oldGraph(area)
        val e = good.archive.entries.first { it.x == west.x && it.y == west.y }
        good.file.writeBytes(good.file.readBytes().also { b -> b[(e.offset + e.length / 2).toInt()] = (b[(e.offset + e.length / 2).toInt()] + 1).toByte() })
        val old = assertNotNull(OldGraph.open(good.file, Phone(area).picked.of(14) { "area:src" in it.holders }) { true })
        val work = Work()
        val r = run(PieceStore(pieces), Phone(area), work)
        r.adopt(old)
        assertEquals(listOf(east), work.adopted)
        both.forEach { r.bring(it) }
        assertEquals(listOf(west), work.built)
        assertTrue(r.retire(old, both))
    }

    @Test
    fun aBlockAnotherHoldersOldGraphHasIsCutFromItNotBuilt() {
        val area = Copy("src", map = false).fill(west, east)
        val phone = Phone(area)
        val old = oldGraph(area)
        val store = PieceStore(pieces)
        val work = Work()
        fun map(o: OldGraph) = PieceRun(store, { phone.picked }, { TileService.kotlinDecoder }, work, olds = { s -> listOf(o).filter { it.has(s) } }) // the map's own run, before the area's
        assertNotNull(map(old).bring(west))
        assertEquals(listOf(west), work.adopted)
        old.file.delete() // gone before the next is cut: built then
        assertNotNull(map(old).bring(east))
        assertEquals(listOf(east), work.built)
        assertEquals(2, files().size)
        // of other tiles: never taken for these
        val changed = Phone(Copy("src", map = false, version = "2").fill(west, east).apply { roads[roads.keys.first { it.first == 14 && it.second / 8 == west.x }] = road(0, 0, "Another") })
        val again = Work()
        assertNotNull(PieceRun(store, { changed.picked }, { TileService.kotlinDecoder }, again, olds = { listOf(oldGraph(area)) }).bring(west))
        assertEquals(listOf(west), again.built)
    }

    @Test
    fun aKillMidAdoptionKeepsTheOldFileAndGoesOnAfterTheLastPiece() {
        val area = Copy("src", map = false).fill(west, east)
        val old = oldGraph(area)
        try { run(PieceStore(pieces), Phone(area), Work(stopAfter = 1)).adopt(old); error("not killed") } catch (_: Kill) {}
        assertTrue(old.file.isFile)
        assertEquals(1, files().size)
        val work = Work()
        val r = run(PieceStore(pieces), Phone(area), work)
        r.adopt(old)
        assertEquals(1, work.adopted.size)
        assertEquals(2, files().size)
        both.forEach { r.bring(it) }
        assertTrue(work.built.isEmpty() && r.retire(old, both))
    }

    @Test
    fun aGraphOlderThanTheLastReleasesIsNotTakenOver() {
        val area = Copy("src", map = false).fill(west)
        oldGraph(area, version = 8)
        val file = File(dir, "a-graph.idx")
        file.writeBytes(file.readBytes().also { it[4] = 7 })
        assertNull(OldGraph.open(file, Phone(area).picked) { true })
    }

    @Test
    fun aBlockWithNothingInItIsAskedOnce() {
        val phone = Phone(Copy("src", map = false).apply { for ((x, y) in PieceKey.tiles(west.x, west.y, 14)) roads[Triple(14, x, y)] = ByteArray(0) })
        val r = run(PieceStore(pieces), phone, Work())
        assertTrue(r.lacks(west))
        assertNull(r.bring(west))
        assertFalse(r.lacks(west))
    }

    // ---- the network of several holders ----

    @Test
    fun aBlockTwoNetworksHaveRunsOnce() {
        val area = Copy("src", map = false).fill(west)
        val current = run(PieceStore(pieces), Phone(area), Work()).bring(west)!!.graph
        val old = oldGraph(area).piece(west)
        val nets = listOf(PieceNet(mapOf(west to PieceNet.Held(old, PieceNet.CURRENT + 1))), PieceNet(mapOf(west to PieceNet.Held(current, PieceNet.CURRENT))))
        assertSame(current, PieceNet.merge(nets).single())
        assertSame(current, PieceNet.merge(nets.reversed()).single())
    }

    @Test
    fun underAnAreaTheFinerOfTwoMapsAnswersWhicheverIsAskedFirst() {
        val fine = Copy("fine", map = true).fill(west)
        val coarse = Copy("coarse", map = true).fill(west, z = 13)
        val b = Phone(Copy("a", map = false).fill(west), coarse, fine).block(BlockKey(BlockLayer.MAP, 11, west.x, west.y))
        fun rank(id: String) = PieceNet.rank(b) { id in it.holders }
        assertEquals(PieceNet.CURRENT + 1, rank("area:a"))
        assertTrue(rank("map:fine") < rank("map:coarse"), "${b.parts.map { it.copy.id }}")
        assertTrue(rank("map:coarse") < rank("map:gone"))
        val old = oldGraph(Copy("src", map = false).fill(west))
        val f = old.piece(west)
        val c = PieceFile(west.x, west.y) { _, _ -> ByteArray(0) }
        val nets = listOf(PieceNet(mapOf(west to PieceNet.Held(c, rank("map:coarse")))), PieceNet(mapOf(west to PieceNet.Held(f, rank("map:fine")))))
        assertSame(f, PieceNet.merge(nets).single())
        assertSame(f, PieceNet.merge(nets.reversed()).single())
    }

    @Test
    fun aTilesHashIsKeptOnlyWhileNothingChanged() {
        val area = Copy("src", map = false).fill(west)
        val phone = Phone(area)
        val hashes = RoutePieces.Hashes()
        var generation = 1L
        var worked = 0
        fun picked() = PickedTiles(phone.held, phone::block, generation = { generation }, hash = { at, t -> hashes.of(phone, at, t) { worked++; it.hash() } })
        val key = picked().tiles(west)!!.key
        val all = worked
        assertEquals(key, picked().tiles(west)!!.key)
        assertEquals(all, worked, "nothing changed: no tile is hashed again")
        area.roads[Triple(14, px * 8 + 1, py * 8 + 1)] = road(5, 5, "New road")
        generation++
        assertNotEquals(key, picked().tiles(west)!!.key)
        assertEquals(2 * all, worked)
    }

    @Test
    fun aMapsBlocksAreThoseItsTilesLieIn() {
        val ids = both.flatMap { PieceKey.tiles(it.x, it.y, 14) }.map { (x, y) -> TileIds.fromZxy(14, x, y) }
        assertEquals(both.toSet(), RoutePieces.squares(14, ids.asSequence()).toSet())
        assertEquals(listOf(west), RoutePieces.squares(11, sequenceOf(TileIds.fromZxy(11, px, py))))
    }

    @Test
    fun onlyABlockNothingLiesOverIsSwept() {
        val box = doubleArrayOf(-121.76, 46.78, -121.74, 46.80)
        assertEquals(listOf(Square(5, 5)), RoutePieces.orphans(setOf(west, Square(5, 5)), listOf(box)))
        assertContentEquals(emptyList<Square>().toTypedArray(), RoutePieces.orphans(emptySet(), emptyList()).toTypedArray())
        // T578b: the area's tiles reach past its box, into the block east of it.
        val phone = Phone(Copy("src", map = false).fill(west, east))
        assertEquals(listOf(east), RoutePieces.orphans(setOf(west, east), listOf(box)))
        assertEquals(listOf(Square(5, 5)), RoutePieces.orphans(setOf(west, east, Square(5, 5)), listOf(box), phone.picked::holds))
        assertEquals(emptySet(), phone.asked, "no tile is read for it")
        // Once the area is removed its pieces go, though a tile of the block viewed online is kept still.
        val viewed = Phone(browsed = mapOf(Triple(14, east.x * 8, east.y * 8) to road(3, 3)))
        assertEquals(setOf(west, east), RoutePieces.orphans(setOf(west, east), emptyList(), viewed.picked::holds).toSet())
    }

    /** T578c: a country's roads row (z7 alone) lies over every block of the country: under it the pieces of a removed area stayed for ever. */
    @Test
    fun anAreaThatEndsAboveTheBlocksKeepsNoPiece() {
        fun row(id: String, maxZoom: Int, minZoom: Int = 0, state: String = "done") = Areas.Record(
            id = id, name = id, area = AreaOfInterest(AreaShape.Box(-122.5, 46.0, -121.0, 47.5), minZoom, maxZoom, id), createdAt = 1L, state = state)
        assertFalse(RoutePieces.mayRoute(row("roads", 7, 7)))
        assertFalse(RoutePieces.mayRoute(row("low", 10)))
        assertTrue(RoutePieces.mayRoute(row("light", 11)))
        // One that is not whole yet keeps the pieces there are: its download runs, waits or was stopped, the first or one that raises it.
        for (state in listOf("pending", "downloading", "partial", "cancelled", "failed")) assertTrue(RoutePieces.mayRoute(row("new", 14, state = state)), state)
        assertTrue(RoutePieces.mayRoute(row("raised", 14, state = "downloading").copy(raise = Areas.Record.Raise(0, 7, null, false))))
        val all = listOf(row("roads", 7, 7))
        fun swept(areas: List<Areas.Record>) = RoutePieces.orphans(setOf(west, east), areas.filter(RoutePieces::mayRoute).map { r -> r.area.bounds.let { doubleArrayOf(it.minLon, it.minLat, it.maxLon, it.maxLat) } }).toSet()
        assertEquals(setOf(west, east), swept(all), "the area under it was removed")
        assertEquals(emptySet(), swept(all + row("there", 14)), "and one still there keeps its own")
    }

    @Test
    fun mapsOnAStorageThatIsAwayKeepTheirPieces() {
        val outer = File(dir, "sd")
        assertTrue(RoutePieces.sweeps(outer) { true })
        assertFalse(RoutePieces.sweeps(outer) { false }, "there, but not mounted")
        assertFalse(RoutePieces.sweeps(null) { true }, "the system names none")
    }

    @Test
    fun anAreaWhoseRecordWasNotReadKeepsEveryPiece() {
        assertFalse(RoutePieces.missing(listOf("a1b2c3.json", "a1b2c3-graph.mark", "areas.json", "a1b2c3.raise.json"), setOf("a1b2c3")))
        assertTrue(RoutePieces.missing(listOf("a1b2c3.json", "a9f8e7.json"), setOf("a1b2c3")))
    }

    // ---- T583a: the server's ready pieces ----

    /** What a server does with an ask: a reply, or null for silence. */
    private class Reply(val status: Int, val body: ByteArray = ByteArray(0), val after: Int? = null) {
        constructor(status: Int, state: String, why: String? = null, after: Int? = null) :
            this(status, ("{\"state\": \"$state\"" + (why?.let { ", \"why\": \"$it\"" } ?: "") + "}").toByteArray(), after)
    }

    /** A server whose copies are named [name], its clock the asks' and the build's: it goes on only while something waits. */
    private inner class Server(val name: String = "src", var versions: String = "v1", val answer: Server.(Square, String) -> Reply?) {
        var now = 1_000_000L
        val asked = ArrayList<Square>()
        val urls = ArrayList<String>()
        val open = ArrayList<java.util.concurrent.CompletableFuture<HttpReply>>()
        var closed = 0

        /** A request given up ends only when the test says so. */
        var lingers = false

        /** How long an answer is on its way. */
        var slowMs = 0L
        private val coming = ArrayList<Pair<Long, () -> Unit>>()
        var set: PieceAsks.Server? = PieceAsks.Server(name, "http://10.0.2.2:8765/", versions)
        val asks = PieceAsks({ url, _ ->
            urls += url
            val (x, y, key) = Regex("""^http://[^/]+/route/piece\?x=(\d+)&y=(\d+)&key=(p1-[0-9a-f]{32})$""").matchEntire(url)!!.destructured
            val s = Square(x.toInt(), y.toInt())
            asked += s
            val f = java.util.concurrent.CompletableFuture<HttpReply>()
            val r = answer(s, key)
            fun arrive() { f.complete(HttpReply(r!!.status, r.body, r.after?.let { mapOf("retry-after" to "$it") }.orEmpty())) }
            if (r == null) open.add(f) else if (slowMs > 0) coming += now + slowMs to ::arrive else arrive()
            PieceCall(f) { closed++; if (!lingers) f.completeExceptionally(java.io.IOException("given up")) }
        }, { now }, { set }, { f, ms ->
            if (!f.isDone) now += ms
            coming.filter { it.first <= now }.forEach { coming.remove(it); it.second() }
        })
    }

    /** The build's side: what it was told, and how long it waited for pieces being built. */
    private inner class Bears(val server: Server, override val patience: PieceAsks.Patience = PieceAsks.Patience.AREA, val stop: () -> Boolean = { false }) : PieceRun.Work {
        val built = ArrayList<Square>(); val fetched = ArrayList<Square>(); val holds = ArrayList<Long>()
        override fun checkpoint() { if (stop()) throw Kill() }
        override fun admit(s: Square, size: Sizes) {}
        override fun built(s: Square, piece: PartitionedGraphBuild.Piece?, ms: Long) { built += s }
        override fun fetched(s: Square, ms: Long) { fetched += s }
        override fun hold(ms: Long) { holds += ms; server.now += ms; checkpoint() }
    }

    private fun run(store: PieceStore, phone: Phone, work: Bears) = PieceRun(store, { phone.picked }, { TileService.kotlinDecoder }, work, clock = { work.server.now }, asks = work.server.asks)

    /** The pieces of [phone]'s blocks as a server with the same tiles has them. */
    private fun ready(phone: Phone, vararg squares: Square): Map<String, ByteArray> {
        val at = PieceStore(File(dir, "server"))
        val r = run(at, phone, Work())
        return squares.associate { s -> r.bring(s)!!.let { it.key to it.path.readBytes() } }
    }

    private fun phone(name: String = "src") = Phone(Copy(name, map = false).fill(west, east))

    @Test
    fun aPieceTheServerHasReadyIsNotBuilt() {
        val phone = phone()
        val has = ready(phone, west, east)
        val server = Server { _, key -> Reply(200, has.getValue(key)) }
        val work = Bears(server)
        val passed = ArrayList<Square>()
        assertEquals(emptyMap(), run(PieceStore(pieces), phone, work).all(null, both) { passed += it })
        assertEquals(Triple(both, emptyList<Square>(), both), Triple(work.fetched, work.built, passed), "each counts as one that was built does")
        assertEquals("http://10.0.2.2:8765/route/piece?x=${west.x}&y=${west.y}&key=$SERVERS_KEY", server.urls.first(), "the block and its key, nothing else")
        val again = PieceStore(pieces) // as after a restart
        for ((key, bytes) in has) assertContentEquals(bytes, both.firstNotNullOf { again.get(it, key) }.path.readBytes())
        assertIs<RouteResult.Found>(crosses(again, phone))
        assertFalse(run(again, phone, work).lacks(west))
    }

    /** Two pieces are joined at their border by the zoom each was made from, which a fetched one must therefore say as a built one does. */
    @Test
    fun aPieceFromTheServerSaysTheZoomItWasMadeFrom() {
        for (z in listOf(14, 13)) {
            pieces.deleteRecursively()
            File(dir, "server").deleteRecursively()
            val phone = Phone(Copy("src", map = false).fill(west, z = z))
            val has = ready(phone, west)
            val work = Bears(Server { _, key -> Reply(200, has.getValue(key)) })
            run(PieceStore(pieces), phone, work).bring(west)
            assertEquals(listOf(west), work.fetched, "z$z")
            val again = PieceStore(pieces).get(west, has.keys.single())!! // as after a restart
            assertEquals(z, again.graph.archive!!.source.zoom)
        }
    }

    @Test
    fun whatIsNotTheWholePieceIsNotStoredAndTheServerIsLeftAloneForAnHour() {
        val phone = phone()
        val has = ready(phone, west, east)
        val whole = has.getValue(SERVERS_KEY)
        val other = has.entries.first { it.key != SERVERS_KEY }.value
        val bad = mapOf(
            "another block's" to other, "cut" to whole.copyOf(whole.size - 9), "longer" to whole + ByteArray(5), "empty" to ByteArray(0),
            "a byte of its roads" to whole.copyOf().also { it[it.size - 40] = (it[it.size - 40] + 1).toByte() }, "a page" to "<html>sign in</html>".toByteArray(),
        )
        for ((what, bytes) in bad) {
            pieces.deleteRecursively()
            val server = Server { s, _ -> if (s == west) Reply(200, bytes) else Reply(500) }
            val work = Bears(server)
            val store = PieceStore(pieces)
            assertEquals(emptyMap(), run(store, phone, work).all(null, both) {}, what)
            assertEquals(both to emptyList<Square>(), work.built to work.fetched, what)
            assertEquals(listOf(west), server.asked, what)
            assertContentEquals(whole, store.get(west, SERVERS_KEY)!!.path.readBytes(), what)
        }
    }

    /** How often each block is asked for when the server gives [reply] to the first ask, in builds of [phone]'s two blocks, one after another [gapMs] apart. */
    private fun asksAfter(reply: Reply?, gapMs: Long = 0, versions: String? = null): List<Square> {
        val phone = phone()
        val server = Server { _, _ -> if (asked.size == 1) reply else Reply(404, "none", "key") }
        for ((i, s) in listOf(west, east, west).withIndex()) {
            pieces.deleteRecursively()
            val work = Bears(server)
            run(PieceStore(pieces), phone, work).all(null, listOf(s)) {}
            assertEquals(listOf(s), work.built, "the phone builds it")
            if (i == 0) { server.now += gapMs; versions?.let { server.set = PieceAsks.Server("src", "http://10.0.2.2:8765", it) } }
        }
        return server.asked
    }

    @Test
    fun eachAnswerSaysHowLongTheServerIsLeftAlone() {
        val once = listOf(west)
        val hour = 3_600_000L
        for (r in listOf(Reply(500), Reply(503, "building"), Reply(400), Reply(401), Reply(302), Reply(202, "resting"), Reply(202), Reply(404, "moved"), Reply(404, "none", "tired"), Reply(429, "building"))) {
            assertEquals(once, asksAfter(r, hour - 1), "${r.status} ${r.body.decodeToString()}")
            assertEquals(listOf(west, east, west), asksAfter(r, hour), "${r.status} ${r.body.decodeToString()}, an hour later")
        }
        for (r in listOf(Reply(404, "{\"error\": \"no such route: /route/piece\"}".toByteArray()), Reply(404, "Not found".toByteArray()), Reply(404, "none", "off"))) {
            assertEquals(once, asksAfter(r, 30 * hour), "a server without pieces")
            assertEquals(listOf(west, east, west), asksAfter(r, versions = "v2"), "until its versions change")
        }
        for (r in listOf(Reply(404, "none", "key"), Reply(404, "none", "outside"), Reply(404, "failed"))) {
            assertEquals(listOf(west, east), asksAfter(r, 30 * hour), "this piece is not asked for again, others are")
            assertEquals(listOf(west, east, west), asksAfter(r, versions = "v2"))
        }
        for (r in listOf(Reply(202, "building", after = 10), Reply(202, "building"), Reply(429, "busy", after = 60))) assertEquals(listOf(west, east, west), asksAfter(r), "built at once, and nothing held against the server")
    }

    @Test
    fun aSilentServerIsLeftAloneTwiceAsLongEachTime() {
        val phone = phone()
        val has = ready(phone, west)
        var there = false
        val server = Server { _, key -> if (there) Reply(200, has.getValue(key)) else null }
        fun build(): Pair<Boolean, Long> {
            pieces.deleteRecursively()
            val before = server.asked.size to server.now
            run(PieceStore(pieces), phone, Bears(server)).bring(west)
            return (server.asked.size > before.first) to server.now - before.second
        }
        var pause = 60_000L
        repeat(8) {
            val (asked, waited) = build()
            assertTrue(asked && waited in 5_000L..15_100L, "$waited ms")
            assertEquals(false to 0L, build())
            server.now += pause - 1
            assertFalse(build().first, "$pause")
            server.now += 1
            pause = minOf(pause * 2, 3_600_000L)
        }
        assertEquals(server.asked.size, server.closed, "each was given up")
        there = true
        assertTrue(build().first)
        there = false
        assertTrue(build().first, "it had answered")
        server.now += 60_000
        assertTrue(build().first, "so a minute again")
    }

    @Test
    fun aBlockTheServerIsBuildingComesAgainBehindTheOthers() {
        val phone = phone()
        val has = ready(phone, west, east)
        var askedWest = 0
        val soon = Server { s, key -> if (s == west && ++askedWest < 3) Reply(202, "building", after = 2) else Reply(200, has.getValue(key)) }
        val work = Bears(soon)
        val passed = ArrayList<Square>()
        assertEquals(emptyMap(), run(PieceStore(pieces), phone, work).all(null, both) { passed += it })
        assertEquals(listOf(west, east, west, west), soon.asked)
        assertEquals(listOf(east, west) to emptyList<Square>(), passed to work.built)
        assertTrue(work.holds.all { it in 1..2_000L } && work.holds.size == 2, "${work.holds}")

        pieces.deleteRecursively()
        val never = Server { _, _ -> Reply(429, "busy", after = 9) }
        val all = Bears(never)
        passed.clear()
        assertEquals(emptyMap(), run(PieceStore(pieces), phone, all).all(null, both) { passed += it })
        assertEquals(both + both + both, never.asked, "three asks a block, then the phone builds it")
        assertEquals(both to both, all.built to passed)
        assertTrue(all.holds.sum() <= 18_000L, "${all.holds}")
    }

    /** Over the rounds of one route: the app's own plans go on with the patience of the user's. Without [user] the first is the app's own too. */
    private fun rounds(server: Server, phone: Phone, steps: List<List<Square>>, gapMs: Long = 0, user: Boolean = true): Pair<Long, List<Square>> {
        val t0 = server.now
        val built = ArrayList<Square>()
        val asks = RouteAsk.Asks({ emptySet() }) { }
        val store = PieceStore(pieces)
        steps.forEachIndexed { i, blocks ->
            val s = asks.ask(blocks, RouteAsk.Plan(user = user && i == 0))!!
            val work = Bears(server, s.plan.patience)
            assertEquals(emptyMap(), s.bring(run(store, phone, work)))
            assertEquals("ready" to blocks.size, s.status to s.done)
            built += work.built
            server.now += gapMs
        }
        return server.now - t0 - gapMs * steps.size to built
    }

    private val row = (0 until 6).map { Square(px + it, py) }

    @Test
    fun aRouteWaitsOnceForAServerThatIsBuildingEverything() {
        val phone = Phone(Copy("src", map = false).fill(*row.toTypedArray()))
        val steps = row.chunked(2)
        val (waited, built) = rounds(Server { _, _ -> Reply(202, "building", after = 2) }, phone, steps)
        assertEquals(2_000L to row, waited to built, "over three blocks and three rounds")
        pieces.deleteRecursively()
        assertEquals(0L to row, rounds(Server { _, _ -> Reply(202, "building", after = 4) }, phone, steps), "longer than a route waits")
        // The next route the user plans waits once again.
        pieces.deleteRecursively()
        val server = Server { _, _ -> Reply(202, "building", after = 3) }
        assertEquals(3_000L, rounds(server, phone, listOf(row.take(1))).first)
        assertEquals(3_000L, rounds(server, phone, listOf(row.drop(1))).first)
    }

    @Test
    fun aRouteWaitsOnceForAServerThatFallsSilent() {
        val phone = Phone(Copy("src", map = false).fill(*row.toTypedArray()))
        val has = ready(phone, *row.toTypedArray())
        val server = Server { _, key -> if (asked.size == 1) Reply(200, has.getValue(key)) else null }
        val (waited, built) = rounds(server, phone, row.chunked(2))
        assertTrue(waited in 5_000L..5_100L, "$waited ms over three rounds")
        assertEquals(row.drop(1), built)
        assertEquals(row.take(2), server.asked)
        // Building first and silent then: the two waits do not add up.
        pieces.deleteRecursively()
        val slow = Server { _, _ -> if (asked.size == 1) Reply(202, "building", after = 3) else null }
        assertTrue(rounds(slow, phone, row.chunked(2)).first in 5_000L..5_100L)
        // Nor does a later round of the same route wait again, when others might ask the server.
        pieces.deleteRecursively()
        val later = Server { _, _ -> null }
        assertTrue(rounds(later, phone, row.chunked(2), gapMs = 600_000).first in 5_000L..5_100L)
        assertEquals(1, later.asked.size)
    }

    /** After a restart the app plans the restored route by itself, again each time a download ends. */
    @Test
    fun theAppsOwnPlansWaitOnceTooBeforeTheUserPlansAny() {
        val phone = Phone(Copy("src", map = false).fill(*row.toTypedArray()))
        val server = Server { _, _ -> null }
        val (waited, built) = rounds(server, phone, row.chunked(2), gapMs = 600_000, user = false)
        assertTrue(waited in 5_000L..5_100L, "$waited ms over three plans")
        assertEquals(row to 1, built to server.asked.size)
    }

    /** A piece that comes is not counted against the 5 s, so it must never take longer than its build would. */
    @Test
    fun aRouteWaitsNoLongerForItsPiecesThanTheirBuildsTake() {
        assertTrue(PieceAsks.SILENCE_MS <= RouteBlocks.PIECE_MS)
        val phone = Phone(Copy("src", map = false).fill(*row.toTypedArray()))
        val has = ready(phone, *row.toTypedArray())
        val slow = Server { _, key -> Reply(200, has.getValue(key)) }.also { it.slowMs = 4_900 }
        val (waited, built) = rounds(slow, phone, row.chunked(2))
        assertEquals(emptyList(), built)
        assertTrue(waited <= row.size * RouteBlocks.PIECE_MS, "$waited ms")
        pieces.deleteRecursively()
        val slower = Server { _, key -> Reply(200, has.getValue(key)) }.also { it.slowMs = 5_200 }
        assertTrue(rounds(slower, phone, row.chunked(2), gapMs = 600_000).let { (ms, all) -> ms in 5_000L..5_100L && all == row }, "one that takes longer is given up, and no other is asked for")
    }

    /** The tile fetcher has just found the server away, as the home one is on a walk: no ask runs into its 3 s to connect. */
    @Test
    fun aServerKnownToBeAwayIsNotAsked() {
        var away = false
        val fetcher = OnlineFetcher("http://10.0.2.2:8765", TileCache(File(dir, "tiles"), 1L shl 20), { if (away) throw ConnectFailed("no route to host") else HttpReply(200, """{"osm": "1", "dem": "1"}""".toByteArray()) })
        val from = fetcher.sourceList.first()
        val phone = phone(from.key)
        val has = ready(phone, west)
        val asked = ArrayList<String>()
        val asks = PieceAsks({ url, _ -> asked += url; PieceCall(java.util.concurrent.CompletableFuture.completedFuture(HttpReply(200, has.values.single()))) }, { 0 }, { PieceAsks.server(from) })
        fun ask() = asks.ask(west, phone.picked.tiles(west)!!, PieceAsks.Patience.route()) {}
        assertIs<PieceAsks.Answer.Ready>(ask(), "nothing known of it yet")
        away = true
        fetcher.checkVersions()
        assertSame(PieceAsks.Answer.No, ask())
        assertEquals(true to 1, asks.json()!!["down"] to asked.size)
        fetcher.retryNow()
        assertSame(PieceAsks.Answer.No, ask(), "nobody has reached it since")
        away = false
        fetcher.checkVersions()
        assertIs<PieceAsks.Answer.Ready>(ask(), "there again")
        assertEquals(2, asked.size)
    }

    @Test
    fun aCancelEndsTheWaitAtOnce() {
        val phone = phone()
        val server = Server { _, _ -> null }
        val t0 = server.now
        val store = PieceStore(pieces)
        val silent = Bears(server, PieceAsks.Patience.route()) { server.now - t0 >= 200 }
        assertFailsWith<Kill> { run(store, phone, silent).all(null, both) {} }
        assertTrue(server.now - t0 <= 300, "${server.now - t0} ms")
        assertEquals(1, server.closed, "the request is given up")
        assertEquals(emptyList(), silent.built)
        assertEquals(0, store.count())
        // While it waits for a piece being built: the real wait, which looks between two short sleeps.
        val began = System.nanoTime()
        fun ms() = (System.nanoTime() - began) / 1_000_000
        val holding = object : PieceRun.Work { override fun checkpoint() { if (ms() >= 200) throw Kill() }; override fun admit(s: Square, size: Sizes) {} }
        assertFailsWith<Kill> { holding.hold(30_000) }
        assertTrue(ms() < 5_000, "${ms()} ms")
    }

    @Test
    fun anotherServerStartsAfreshAndTheOldOneIsNotAsked() {
        val phone = Phone(Copy("src", map = false).fill(west), Copy("new", map = false).fill(east))
        val server = Server { _, _ -> Reply(500) }
        fun build(s: Square): Int { pieces.deleteRecursively(); val n = server.asked.size; run(PieceStore(pieces), phone, Bears(server)).bring(s); return server.asked.size - n }
        assertEquals(1, build(west))
        assertEquals(0, build(west), "an hour")
        server.set = PieceAsks.Server("new", "http://10.0.2.2:9999", "v1")
        assertEquals(1, build(east), "the hour was the other server's")
        assertTrue(server.urls.last().startsWith("http://10.0.2.2:9999/"))
        assertEquals(0, build(west), "a block of the server before: neither is asked")
        server.set = PieceAsks.Server("src", "http://10.0.2.2:8765", "v1")
        assertEquals(0, build(west), "its hour goes on")
        server.now += 3_600_000
        assertEquals(1, build(west))
        server.set = null
        server.now += 3_600_000
        assertEquals(0, build(west), "no server is set")
    }

    @Test
    fun onlyBlocksOfTheServersOwnTilesAreAskedFor() {
        val none = Server { _, _ -> Reply(500) }
        fun built(phone: Phone) { pieces.deleteRecursively(); val w = Bears(none); run(PieceStore(pieces), phone, w).bring(west); assertEquals(listOf(west) to 0, w.built to none.asked.size) }
        built(Phone(Copy("src", map = true).fill(west))) // an offline map's
        built(phone("10.0.2.9_8765"))
        val mine = Copy("src", map = false).fill(west)
        val hole = mine.roads.keys.first { it.first == 14 }
        val other = Copy("other", map = false).apply { roads[hole] = mine.roads.remove(hole)!! }
        val mixed = Phone(mine, other)
        assertEquals(setOf("src/osm@1", "src/dem@1", "other/osm@1"), mixed.picked.tiles(west)!!.copies)
        built(mixed) // one road tile of another source
        val low = Copy("src", map = false).fill(west).apply { heights.clear() }
        val high = Copy("other", map = false).fill(west).apply { roads.clear() }
        assertEquals(setOf("src/osm@1", "other/dem@1"), Phone(low, high).picked.tiles(west)!!.copies)
        built(Phone(low, high)) // its heights are another's
        assertNull(PieceAsks.server("direct://sources", "direct", emptyMap()), "the public sources")
        assertNull(PieceAsks.server("peer://192.168.1.4:9000", "p", emptyMap()), "a phone nearby")
        assertNotNull(PieceAsks.server("https://maps.example.org", "maps.example.org", emptyMap()))
    }

    @Test
    fun tilesThatChangeDuringAnAskAreNotGivenTheOldPiece() {
        val src = Copy("src", map = false).fill(west)
        val phone = Phone(src)
        val old = ready(phone, west)
        val server = Server { _, key ->
            if (asked.size == 1) { src.version = "2"; src.roads.keys.filter { it.first == 14 }.forEach { src.roads[it] = road(it.second, it.third, "New") } }
            old[key]?.let { Reply(200, it) } ?: Reply(404, "none", "key")
        }
        val store = PieceStore(pieces)
        val work = Bears(server)
        val p = run(store, phone, work).bring(west)!!
        assertNotEquals(SERVERS_KEY, p.key)
        assertEquals(listOf(west) to emptyList<Square>(), work.built to work.fetched)
        assertEquals(listOf(p.key), store.keys(west))
    }

    @Test
    fun atMostTwoAsksAreUnderWay() {
        val phone = phone()
        val server = Server { _, _ -> null }.also { it.lingers = true }
        fun ask() = server.asks.ask(west, phone.picked.tiles(west)!!, PieceAsks.Patience.AREA) { throw Kill() }
        repeat(2) { assertFailsWith<Kill> { ask() } }
        assertSame(PieceAsks.Answer.No, ask(), "a third does not wait: the phone builds")
        assertEquals(2, server.asked.size)
        server.open.first().completeExceptionally(java.io.IOException("given up"))
        assertFailsWith<Kill> { ask() }
        assertEquals(3, server.asked.size)
    }

    private companion object {
        /** `PieceRoutesTest.theKeyOfTheSharedBlock`'s: change both or neither. */
        const val SERVERS_KEY = "p1-892fb9ab75559069844475cbc8f4cc28"
    }
}
