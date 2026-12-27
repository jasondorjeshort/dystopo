package io.github.jasondorjeshort.dystopo.app.routing

import io.github.jasondorjeshort.dystopo.app.HeldTiles
import io.github.jasondorjeshort.dystopo.app.TileService
import io.github.jasondorjeshort.dystopo.app.areas.AreaCopies
import io.github.jasondorjeshort.dystopo.app.areas.Areas
import io.github.jasondorjeshort.dystopo.app.areas.CachedRows
import io.github.jasondorjeshort.dystopo.app.areas.OnlineSource
import io.github.jasondorjeshort.dystopo.app.blocks.BlockGather
import io.github.jasondorjeshort.dystopo.app.blocks.BlockStore
import io.github.jasondorjeshort.dystopo.app.online.BothStores
import io.github.jasondorjeshort.dystopo.app.online.HttpReply
import io.github.jasondorjeshort.dystopo.app.online.LooseTiles
import io.github.jasondorjeshort.dystopo.app.online.OnlineFetcher
import io.github.jasondorjeshort.dystopo.app.online.PieceCall
import io.github.jasondorjeshort.dystopo.app.online.SchemaMarks
import io.github.jasondorjeshort.dystopo.app.online.TileCache
import io.github.jasondorjeshort.dystopo.app.online.UrlConnectionPieceGet
import io.github.jasondorjeshort.dystopo.areas.AreaAsk
import io.github.jasondorjeshort.dystopo.areas.AreaOfInterest
import io.github.jasondorjeshort.dystopo.areas.AreaShape
import io.github.jasondorjeshort.dystopo.areas.BlockLayer
import io.github.jasondorjeshort.dystopo.areas.BlockTiles
import io.github.jasondorjeshort.dystopo.areas.BlockWant
import io.github.jasondorjeshort.dystopo.areas.Blocks
import io.github.jasondorjeshort.dystopo.geo.WebMercator
import io.github.jasondorjeshort.dystopo.packs.Holdings
import io.github.jasondorjeshort.dystopo.pmtiles.ByteSink
import io.github.jasondorjeshort.dystopo.pmtiles.MiniJson
import io.github.jasondorjeshort.dystopo.pmtiles.PmtilesWriter
import io.github.jasondorjeshort.dystopo.pmtiles.TileType
import io.github.jasondorjeshort.dystopo.routing.PartitionedGraphBuild
import io.github.jasondorjeshort.dystopo.routing.RouteResult
import io.github.jasondorjeshort.dystopo.routing.TileRouter
import io.github.jasondorjeshort.dystopo.routing.TiledGraph
import io.github.jasondorjeshort.dystopo.routing.TravelMode
import io.github.jasondorjeshort.dystopo.server.LiveTiles
import io.github.jasondorjeshort.dystopo.server.PieceRoutes
import java.io.File
import java.net.InetSocketAddress
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * T583a: the phone's side of a ready piece and the server's own ([LiveTiles], `PieceRoutes`), joined over a socket: the tiles are
 * downloaded and saved as a download does it, so the names of their copies, the keys and the answers are the ones each side makes.
 *
 * The server's map has two z11 blocks: the west one (it holds Paradise, Mount Rainier) lies inside the map's box, the last column of
 * z14 tiles of the east one sticks out of it by a small part of a tile, as at the edge of a real map. For such a tile the server
 * gives the public tile with the map's own layers added, so the phone's block is not the map's and has another key.
 */
class ServerPiecesTest {
    private val dir: File = Files.createTempDirectory("t583a-join").toFile()
    private val px = WebMercator.lonToX(-121.735, 11).toInt()
    private val py = WebMercator.latToY(46.79, 11).toInt()
    private val west = Square(px, py)
    private val east = Square(px + 1, py)
    private var stop: () -> Unit = {}

    @AfterTest
    fun cleanUp() {
        stop()
        dir.deleteRecursively()
    }

    private fun write(name: String, type: TileType, z: Int, metadata: String, cut: Double, tile: (Int, Int) -> ByteArray) = File(dir, name).also { file ->
        val n = 1 shl (z - 11)
        val w = PmtilesWriter(type)
        for (y in py * n until (py + 1) * n) for (x in px * n until (px + 2) * n) w.addTile(z, x, y, tile(x, y))
        val (lon0, lon1) = WebMercator.xToLon(px.toDouble(), 11) to WebMercator.xToLon((px + 2) * n - cut, z)
        val (lat0, lat1) = WebMercator.yToLat(py + 1.0, 11) to WebMercator.yToLat(py.toDouble(), 11)
        file.outputStream().buffered().use { os ->
            w.finish(ByteSink { os.write(it) }, metadata, lon0, lat0, lon1, lat1, centerZoom = z, minZoom = z, maxZoom = z, centerLon = (lon0 + lon1) / 2, centerLat = (lat0 + lat1) / 2)
        }
    }

    /** serverlib's own server over the map; its address. The JDK's HTTP server is there when the tests run, but not where they are compiled. */
    private fun serve(live: LiveTiles): String {
        val http = Class.forName("com.sun.net.httpserver.HttpServer")
        val server = http.getMethod("create", InetSocketAddress::class.java, Int::class.javaPrimitiveType).invoke(null, InetSocketAddress("127.0.0.1", 0), 0)
        val base: (Any?) -> String = { "http://127.0.0.1" }
        val handler = LiveTiles::class.java.methods.single { it.name == "handler" }.invoke(live, File(dir, "glyphs"), File(dir, "index.html"), 1.0, base)
        http.getMethod("createContext", String::class.java, Class.forName("com.sun.net.httpserver.HttpHandler")).invoke(server, "/", handler)
        http.getMethod("start").invoke(server)
        stop = { http.getMethod("stop", Int::class.javaPrimitiveType).invoke(server, 0) }
        return "http://127.0.0.1:${(http.getMethod("getAddress").invoke(server) as InetSocketAddress).port}"
    }

    private class Told : PieceRun.Work {
        val built = ArrayList<Square>(); val fetched = ArrayList<Square>()
        override fun checkpoint() {}
        override fun admit(s: Square, size: Sizes) {}
        override fun built(s: Square, piece: PartitionedGraphBuild.Piece?, ms: Long) { built += s }
        override fun fetched(s: Square, ms: Long) { fetched += s }
    }

    @Test
    fun aDownloadedBlockInsideTheServersMapGetsItsPieceAndOneAtTheEdgeIsBuiltHere() {
        val vector = write("t-outdoors.pmtiles", TileType.MVT, 14, """{"dystopo:profile":"outdoors","dystopo:profile_version":"3"}""", cut = 0.03) { x, y -> PieceTiles.road(x, y) }
        val dem = write("t-dem.pmtiles", TileType.PNG, 13, "{}", cut = 0.0) { x, y -> PieceTiles.height(x, y) }
        val live = LiveTiles(
            listOf(dem), listOf(vector), cacheRoot = File(dir, "cache"), outDir = dir, threads = 1,
            generateDem = { LiveTiles.LiveDem(PieceTiles.height(0, 0), listOf("copernicus")) },
            fetchOfm = { url -> url.removeSuffix(".pbf").split('/').takeLast(2).map { it.toInt() }.let { (x, y) -> PieceTiles.road(x, y) } },
            ofmTileJson = { """{"tiles":["https://tiles.example/planet/build1/{z}/{x}/{y}.pbf"]}""" },
        )

        // The download, with the parts the app's own is made of.
        val cache = TileCache(File(dir, "tiles"), 1L shl 28)
        val fetcher = OnlineFetcher(serve(live), cache)
        BlockStore(File(dir, "blocks")).use { store ->
            val held = BothStores(store, LooseTiles(cache, { CachedRows() }) { SchemaMarks.None })
            fetcher.held = held
            fetcher.checkVersions()
            val from = fetcher.sourceList.first()
            assertTrue(from.versions["osm"] != null && from.versions["dem"] != null, "${from.versions}")
            val source = OnlineSource(fetcher, { true }, drop = { _, _ -> })
            val shape = AreaShape.Box(WebMercator.xToLon(px + 0.3, 11), WebMercator.yToLat(py + 0.7, 11), WebMercator.xToLon(px + 1.7, 11), WebMercator.yToLat(py + 0.3, 11))
            val area = AreaOfInterest(shape, 8, 14, "Paradise", 13)
            val wanted = Blocks.wanted(listOf(AreaAsk.of(area)))
            val gather = BlockGather(store, held, { BlockGather.Wanted(wanted) }, source::copyOf, fetch = { tiles, answer -> for (t in tiles) if (!answer(t, source.get(t))) break }, dropLoose = {})
            for ((key, depth) in wanted.walk()) gather.gather(BlockWant(key, BlockTiles.whole(key, depth))).let { assertEquals(BlockGather.State.COMMITTED, it.state, "$key: ${it.failed} failed, ${it.why}") }

            // What routes read of it.
            val r = Areas.Record("a1b2c3", "Paradise", area, 5L, state = "done", source = fetcher.server, versions = mapOf(from.key to from.versions.toMap()))
            val copies = BlockLayer.entries.associate { l -> l.route to Areas.copiesOf(r, l.route, listOf(source.copyOf(l))) }
            val holding = AreaCopies(r, copies, held, { Areas.pinCover(area) }, { emptyList() }, { null }, kept = true).holding()
            val picks = { key: io.github.jasondorjeshort.dystopo.areas.BlockKey -> Holdings.block(key, listOf(holding)) }
            val tiles = HeldTiles(emptyList(), { listOf(holding) }, { null }, { _, _ -> null }, sourceSet = true, picks = picks, readCopy = held::read, schemaOf = { copy, z, x, y -> held.schema(copy, z, x, y, "pbf") })
            val picked = PickedTiles(tiles, picks)
            for (s in listOf(west, east)) assertEquals(setOf(source.copyOf(BlockLayer.MAP), source.copyOf(BlockLayer.ELEVATION)), picked.tiles(s)!!.copies, "$s: every tile by the name the download gave it")

            // The first ask: the server builds it. Its body alone says when to come again.
            val real = UrlConnectionPieceGet()
            val clock = { System.nanoTime() / 1_000_000 }
            val replies = CopyOnWriteArrayList<HttpReply>()
            val bare = PieceAsks({ url, ms -> real.ask(url, ms).let { c -> PieceCall(c.reply.thenApply { replies += it; HttpReply(it.status, it.body) }, c.heard, c.close) } }, clock, { PieceAsks.server(from) })
            val later = assertIs<PieceAsks.Answer.Later>(bare.ask(west, picked.tiles(west)!!, PieceAsks.Patience.AREA) {}, "${bare.json()}")
            val said = MiniJson.parseObject(replies.single().body.decodeToString())
            assertEquals(202 to "building", replies.single().status to said["state"])
            assertEquals((said["retryAfterS"] as Number).toLong() * 1_000, later.ms)
            assertEquals("${later.ms / 1_000}", replies.single().headers[UrlConnectionPieceGet.RETRY_AFTER], "the header says the same")
            val end = System.nanoTime() + 60_000_000_000
            while (!PieceRoutes.pieces(live).idle()) { check(System.nanoTime() < end) { "the server is still building" }; Thread.sleep(10) }

            // The area's build: the inner block's piece comes from the server, the edge's is built here.
            val asks = PieceAsks(real, clock, { PieceAsks.server(from) })
            val pieces = PieceStore(File(dir, "phone"))
            val told = Told()
            assertEquals(emptyMap(), PieceRun(pieces, { picked }, { TileService.kotlinDecoder }, told, asks = asks).all(null, listOf(west, east)) {})
            assertEquals(listOf(west) to listOf(east), told.fetched to told.built, "${asks.json()}")
            assertEquals(mapOf("key" to 1L, "ready" to 1L), assertNotNull(asks.json())["asks"])
            val own = PieceStore(File(dir, "own"))
            PieceRun(own, { picked }, { TileService.kotlinDecoder }, Told()).bring(west)
            val key = picked.tiles(west)!!.key
            assertContentEquals(own.get(west, key)!!.path.readBytes(), pieces.get(west, key)!!.path.readBytes(), "the very piece the phone would have built")

            val g = TiledGraph(emptyList(), files = listOf(west, east).map { s -> pieces.current(s, picked.stamp(s)!!)!!.graph })
            val lat = WebMercator.yToLat(py * 8 + 4.5, 14)
            assertIs<RouteResult.Found>(TileRouter(g).route(lat, WebMercator.xToLon(px * 8 + 2.25, 14), lat, WebMercator.xToLon(px * 8 + 13.75, 14), TravelMode.HIKE), "from the server's piece into the phone's")
        }
    }
}
