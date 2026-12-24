package io.github.jasondorjeshort.dystopo.app.routing

import io.github.jasondorjeshort.dystopo.app.hash
import io.github.jasondorjeshort.dystopo.app.HeldTiles
import io.github.jasondorjeshort.dystopo.app.TileService
import io.github.jasondorjeshort.dystopo.areas.BlockCopy
import io.github.jasondorjeshort.dystopo.areas.BlockKey
import io.github.jasondorjeshort.dystopo.areas.BlockLayer
import io.github.jasondorjeshort.dystopo.areas.BlockTiles
import io.github.jasondorjeshort.dystopo.areas.MapSchema
import io.github.jasondorjeshort.dystopo.dem.Terrarium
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
import io.github.jasondorjeshort.dystopo.routing.GraphTileFile
import io.github.jasondorjeshort.dystopo.routing.PartitionedGraphBuild
import io.github.jasondorjeshort.dystopo.routing.PieceFile
import io.github.jasondorjeshort.dystopo.routing.PieceKey
import io.github.jasondorjeshort.dystopo.routing.RouteResult
import io.github.jasondorjeshort.dystopo.routing.RoutingGraphBuilder
import io.github.jasondorjeshort.dystopo.routing.TileRouter
import io.github.jasondorjeshort.dystopo.routing.TiledGraph
import io.github.jasondorjeshort.dystopo.routing.TravelMode
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.nio.file.Files
import java.util.zip.CRC32
import java.util.zip.Deflater
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNotSame
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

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

    private fun road(x: Int, y: Int, name: String = "Road"): ByteArray {
        fun line(cls: String, name: String, vararg p: Pair<Int, Int>) =
            Feature(null, mapOf("class" to Value.StringValue(cls), "name" to Value.StringValue(name)), Geometry.Lines(listOf(p.map { TilePoint(it.first, it.second) })))
        return VectorTile(listOf(Layer("transportation", listOf(
            line("minor", "$name $y", 0 to 2048, 2048 to 2048 + x % 7 * 40, 4096 to 2048),
            line("path", "Trail $x", 2048 to 0, 2048 to 2048 + x % 7 * 40, 2048 to 4096),
        )))).encode()
    }

    private fun height(x: Int, y: Int): ByteArray {
        val raw = ByteArray(256 * (1 + 256 * 3))
        var i = 0
        for (j in 0 until 256) { i++; for (k in 0 until 256) { val c = Terrarium.encode(1600f + (x % 8) * 20 + (y % 8) * 10 + k / 4f); raw[i++] = (c shr 16).toByte(); raw[i++] = (c shr 8).toByte(); raw[i++] = c.toByte() } }
        val d = Deflater().apply { setInput(raw); finish() }
        val z = ByteArrayOutputStream().also { o -> val b = ByteArray(8192); while (!d.finished()) o.write(b, 0, d.deflate(b)) }.toByteArray()
        val out = ByteArrayOutputStream()
        val w = DataOutputStream(out)
        fun chunk(type: String, body: ByteArray) {
            val t = type.toByteArray()
            w.writeInt(body.size); w.write(t); w.write(body)
            w.writeInt(CRC32().apply { update(t); update(body) }.value.toInt())
        }
        w.write(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A))
        chunk("IHDR", ByteArrayOutputStream().also { DataOutputStream(it).run { writeInt(256); writeInt(256); write(byteArrayOf(8, 2, 0, 0, 0)) } }.toByteArray())
        chunk("IDAT", z); chunk("IEND", ByteArray(0))
        return out.toByteArray()
    }

    /** A copy on the phone: its tiles by (z, x, y), which a test may change; a map when [map], else an area's. */
    private inner class Copy(val name: String, val map: Boolean, var version: String = "1", val schema: MapSchema = MapSchema.OUTDOORS) {
        val roads = HashMap<Triple<Int, Int, Int>, ByteArray>()
        val heights = HashMap<Triple<Int, Int, Int>, ByteArray>()
        fun id(role: Holdings.Role) = if (map) "map:$name@$version" else "$name/${role.layer.route}@$version"
        fun fill(vararg squares: Square, z: Int = 14) = apply {
            for (s in squares) {
                for (tz in 11..z) for ((x, y) in PieceKey.tiles(s.x, s.y, tz)) roads[Triple(tz, x, y)] = road(x, y)
                for ((x, y) in PieceKey.tiles(s.x, s.y, 13)) heights[Triple(13, x, y)] = height(x, y)
            }
        }
        val holding = Holdings.Holding(
            name, if (map) Holdings.Kind.MAP else Holdings.Kind.AREA, Holdings.Stored(0, 14, PackBounds(-180.0, -85.0, 180.0, 85.0)), Holdings.Stored(8, 13, PackBounds(-180.0, -85.0, 180.0, 85.0)),
            if (schema == MapSchema.OUTDOORS) VectorProfile.OUTDOORS else VectorProfile.OPENMAPTILES, id = (if (map) "map:" else "area:") + name,
            cells = if (map) null else { role, z, x, y -> Triple(z, x, y) in if (role == Holdings.Role.DEM) heights else roads },
            parts = { key ->
                val role = Holdings.Role.of(key.layer)
                val held = if (role == Holdings.Role.DEM) heights else roads
                var t = BlockTiles()
                BlockTiles.forEach(key, minOf(key.holds, 14)) { z, x, y -> if (Triple(z, x, y) in held) t = t.plus(BlockTiles.index(key, z, x, y)) }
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
    private fun crosses(store: PieceStore, phone: Phone): RouteResult {
        val g = TiledGraph(emptyList(), files = both.mapNotNull { s -> phone.picked.stamp(s)?.let { store.current(s, it) }?.graph })
        val lat = WebMercator.yToLat(py * 8 + 4.5, 14)
        return TileRouter(g).route(lat, WebMercator.xToLon(px * 8 + 2.25, 14), lat, WebMercator.xToLon(px * 8 + 13.75, 14), TravelMode.HIKE)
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
        assertTrue(RoutePieces.again("error", a, b, 1) && RoutePieces.again("ready", a, b, 0))
        assertFalse(RoutePieces.again("error", a, a, 1), "the same fault is not built at each use")
        assertTrue(RoutePieces.again("error", a, b, RoutePieces.RETRIES))
        assertFalse(RoutePieces.again("error", a, b, RoutePieces.RETRIES + 1), "a damaged map is not built at every change")
        assertFalse(RoutePieces.again("error", null, a, 1) || RoutePieces.again("building", a, b, 0) || RoutePieces.again(null, null, a, 0))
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
        // The block that failed is remembered, and the next build is not begun while it has the same tiles: nothing is used up then.
        val f = RoutePieces.failed(null, java.io.IOException("a damaged file"), a, more, west to "stamp")
        assertEquals(1 to (west to "stamp"), f.count to f.at)
        assertSame(f, RoutePieces.failed(f, RoutePieces.SameFault(f.words), more, more, null))
        assertNull(RoutePieces.failed(f, PieceRun.Changing(east), a, more, east to "stamp").at, "no fault of its tiles: asked again at the next change")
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

    private companion object {
        /** `PieceRoutesTest.theKeyOfTheSharedBlock`'s: change both or neither. */
        const val SERVERS_KEY = "p1-892fb9ab75559069844475cbc8f4cc28"
    }
}
