package io.github.jasondorjeshort.dystopo.app.terrain

import io.github.jasondorjeshort.dystopo.app.HeldPicks
import io.github.jasondorjeshort.dystopo.app.HeldTile
import io.github.jasondorjeshort.dystopo.app.HeldTiles
import io.github.jasondorjeshort.dystopo.app.PackSet
import io.github.jasondorjeshort.dystopo.app.firstrun.WorldOverview
import io.github.jasondorjeshort.dystopo.areas.BlockCopy
import io.github.jasondorjeshort.dystopo.areas.BlockKey
import io.github.jasondorjeshort.dystopo.areas.BlockLayer
import io.github.jasondorjeshort.dystopo.areas.BlockTiles
import io.github.jasondorjeshort.dystopo.dem.ElevationGrid
import io.github.jasondorjeshort.dystopo.dem.ElevationSource
import io.github.jasondorjeshort.dystopo.dem.Horizon
import io.github.jasondorjeshort.dystopo.dem.MergedTerrain
import io.github.jasondorjeshort.dystopo.geo.MercatorWindow
import io.github.jasondorjeshort.dystopo.geo.WebMercator
import io.github.jasondorjeshort.dystopo.packs.HeldBlock
import io.github.jasondorjeshort.dystopo.packs.HeldPart
import io.github.jasondorjeshort.dystopo.packs.Holdings
import io.github.jasondorjeshort.dystopo.packs.PackBounds
import io.github.jasondorjeshort.dystopo.packs.PackCoverage
import io.github.jasondorjeshort.dystopo.packs.PackPrecedence
import io.github.jasondorjeshort.dystopo.packs.PackRoleZooms
import io.github.jasondorjeshort.dystopo.packs.VectorProfile
import io.github.jasondorjeshort.dystopo.tiles.DemPyramid
import java.io.File
import java.nio.file.Files
import kotlin.math.floor
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * T569: the sky views' terrain read stands on the copy the map draws ([HeldFirst] over the one door), over ground held by a map and
 * a downloaded area at once. Boxes around Mount Rainier (a public place in `areas.json`); the maps and areas are made up here, each
 * with one height everywhere, so a cell's height says whose it is.
 */
class HeldFirstTest {
    private val box = PackBounds(-122.0, 46.6, -121.5, 47.0)
    private val small = PackBounds(-121.80, 46.80, -121.70, 46.88)
    private val lat = 46.85
    private val lon = -121.76

    private fun overlaps(b: PackBounds, z: Int, x: Int, y: Int) = PackPrecedence.overlaps(PackCoverage("a", 0, 99, b), z, x, y, PackRoleZooms.DEM)
    private fun tile(z: Int) = Triple(z, floor(WebMercator.lonToX(lon, z)).toInt(), floor(WebMercator.latToY(lat, z)).toInt())

    private fun flat(name: String, value: Float, maxZoom: Int, b: PackBounds?, whole: Boolean = false, dateMs: Long = 0) =
        ElevationSource(name, maxZoom, b, b?.let { MergedTerrain.wholeTileReach(it, 8) }, dateMs, whole) { w -> ElevationGrid(w.width, w.height, w.cellSizeMeters, FloatArray(w.width * w.height) { value }) }

    private inner class OneMap(val name: String, val value: Float, maxZoom: Int, b: PackBounds = box, dateMs: Long = 0) {
        val holding = Holdings.Holding(name, Holdings.Kind.MAP, Holdings.Stored(8, 14, b), Holdings.Stored(8, maxZoom, b), VectorProfile.OPENMAPTILES, dateMs = dateMs)
        val held = HeldMap(holding.id, 8, DemPyramid(8, maxZoom, { error("not read") }) { _, _, _ -> null }, flat(name, value, maxZoom, b, dateMs = dateMs))
    }

    /** An area over [b] wanted to [wanted], its elevation held to [to]: it holds every tile its box touches. */
    private inner class Area(val name: String, val value: Float, wanted: Int, to: Int = wanted, b: PackBounds = small, dateMs: Long = 0) {
        private val has = { z: Int, x: Int, y: Int -> z in 8..to && overlaps(b, z, x, y) }
        val holding = Holdings.Holding(
            name, Holdings.Kind.AREA, Holdings.Stored(8, 14, b), Holdings.Stored(8, wanted, b), VectorProfile.OPENMAPTILES, cells = { _, z, x, y -> has(z, x, y) },
            parts = { key ->
                var t = BlockTiles()
                BlockTiles.forEach(key, minOf(key.holds, to)) { z, x, y -> if (has(z, x, y)) t = t.plus(BlockTiles.index(key, z, x, y)) }
                listOf(HeldPart(BlockCopy("$name/dem", name, t.depth(key), wanted, fetchedAtMs = dateMs), t, setOf("area:$name")))
            },
        )
        val source = flat("area:$name", value, wanted, b, whole = true, dateMs = dateMs)
    }

    private val net = flat(MergedTerrain.ONLINE, 9f, 14, null)

    private inner class Phone(
        val maps: List<OneMap>, val areas: List<Area>, browsed: Set<Triple<Int, Int, Int>> = emptySet(), val online: ElevationSource? = null, val byDepth: Boolean = false,
        picks: ((BlockKey) -> HeldBlock)? = null,
    ) {
        private val all = maps.map { it.holding } + areas.map { it.holding }
        private val cache = Holdings.Holding("cache", Holdings.Kind.CACHE, Holdings.Stored(0, 14), Holdings.Stored(0, 14), cells = { _, z, x, y -> Triple(z, x, y) in browsed })
        val held = HeldTiles(
            maps.map { it.holding }, { areas.map { it.holding } }, { cache }, { _, _ -> byteArrayOf(1) }, sourceSet = true,
            picks = picks ?: { key -> Holdings.block(key, all) }, readMap = { _, _, _, _, _ -> byteArrayOf(1) },
        )
        val first = HeldFirst(held, maps.map { it.held }, areas.associate { it.holding.id to it.source }, online, byDepth)
        val sources = maps.map { it.held.source } + areas.map { it.source } + listOfNotNull(online)

        fun read(w: MercatorWindow) = MergedTerrain.read(w, sources, onlineByDepth = byDepth, first = first)

        /** The height the view reads in the middle of the point's tile of zoom [z]. */
        fun height(z: Int): Float = tile(z).let { (_, x, y) -> read(MercatorWindow(z, x * 256 + 128, y * 256 + 128, 1, 1)).values[0] }

        /** Whose height the map draws there: the door's first. */
        fun drawn(z: Int): Float? {
            val t = tile(z).let { (_, x, y) -> held.find(Holdings.Role.DEM, z, x, y) } ?: return null
            if (t.how == HeldTile.How.BROWSED) return online?.value()
            return maps.firstOrNull { it.holding.id in t.holders }?.value ?: areas.firstOrNull { it.holding.id in t.holders }?.value
        }

        private fun ElevationSource.value(): Float? = read(MercatorWindow(8, 0, 0, 1, 1))?.values?.get(0)
    }

    @Test
    fun ofAMapAndAnAreaOfOneDepthTheNewerIsTheGroundOfTheMapAndOfTheViews() {
        // A box over whole z13 blocks, so the area is as complete as the map and the date decides.
        for ((mapMs, areaMs) in listOf(1L to 2L, 2L to 1L)) {
            val p = Phone(listOf(OneMap("map", 1f, 14, dateMs = mapMs)), listOf(Area("area", 2f, 14, dateMs = areaMs)))
            for (z in 11..14) {
                assertEquals(if (areaMs > mapMs) 2f else 1f, p.drawn(z), "z$z")
                assertEquals(p.drawn(z), p.height(z), "z$z")
            }
        }
    }

    @Test
    fun anAreaHalfDownloadedAnswersWhereItIsFirstAndNoFurther() {
        // Wanted to z15, held to z12 so far: its zooms alone put it before the map everywhere.
        val half = Area("area", 2f, wanted = 15, to = 12, dateMs = 5)
        val p = Phone(listOf(OneMap("map", 1f, 14)), listOf(half))
        assertEquals(listOf(1f, 1f), listOf(13, 14).map(p::height))
        for (z in 10..14) assertEquals(p.drawn(z), p.height(z), "z$z")
        // No map, offline: its wider tiles, not nothing. With the network ahead by depth: the network.
        val (z, x, y) = tile(14)
        assertEquals(listOf("area:area"), Phone(emptyList(), listOf(half)).first(z, x, y).map { it.name })
        assertEquals(9f, Phone(emptyList(), listOf(half), online = net, byDepth = true).height(14))
    }

    @Test
    fun mapsMeetingAtAnEdgeStayBlendedAsTheMapComposesThem() {
        val edge = PackBounds(-122.0, 46.6, -121.76, 47.0) // its east side cuts the point's tiles
        val p = Phone(listOf(OneMap("wide", 0f, 12), OneMap("fine", 100f, 14, edge)), emptyList())
        val (z, x, y) = tile(12)
        assertEquals(listOf("fine", "wide"), p.first(z, x, y).map { it.name })
        val w = MercatorWindow(z, x * 256, y * 256, 256, 256)
        assertTrue(MergedTerrain.read(w, p.sources).values.contentEquals(p.read(w).values))
        assertTrue(p.read(w).values.any { it > 0f && it < 100f }, "the fade")
    }

    @Test
    fun aBrowsedTileDeeperThanTheMapIsReadAsTheMapDrawsIt() {
        val p = Phone(listOf(OneMap("map", 1f, 12)), emptyList(), browsed = setOf(tile(14)), online = net)
        assertEquals(9f, p.drawn(14))
        assertEquals(9f, p.height(14))
        assertEquals(1f, p.height(13), "none browsed there: the map")
    }

    /** What a view of 100 km costs: at most a question a tile, and each block's pick worked out once ([HeldPicks]); the second view none. */
    @Test
    fun aViewOf100KmAsksOnceATileAndWorksEachBlockOutOnce() {
        val map = OneMap("map", 1f, 14, PackBounds(-124.0, 45.5, -119.5, 48.2))
        val area = Area("area", 2f, 15, b = PackBounds(-122.2, 46.5, -121.3, 47.2), dateMs = 5)
        val areas = listOf(area.holding)
        val picks = HeldPicks({ areas }) { true }.also { it.maps = listOf(map.holding) }
        fun made() = picks.made.json()["count"] as Long
        val p = Phone(listOf(map), listOf(area), online = net, picks = picks::block)
        val windows = Horizon.windowsTo(lat, lon, 14, 100_000.0).map { it.first }
        val tiles = windows.sumOf { w -> ((w.x0 + w.width - 1).floorDiv(256) - w.x0.floorDiv(256) + 1) * ((w.y0 + w.height - 1).floorDiv(256) - w.y0.floorDiv(256) + 1) }
        fun ms(f: () -> Unit) = System.nanoTime().let { t -> f(); (System.nanoTime() - t) / 1_000_000 }
        val cold = ms { windows.forEach { p.read(it) } }
        val asked = p.first.asked
        val blocks = made()
        val again = ms { windows.forEach { p.read(it) } }
        val plain = ms { windows.forEach { MergedTerrain.read(it, p.sources) } }
        println("T569 100 km view: ${windows.size} windows, $tiles tiles, $asked asked, $blocks blocks; read $cold ms cold, $again ms again, $plain ms without the pick; picks ${picks.made.json() - "recent"}")
        assertTrue(asked in 1..tiles, "$asked asked of $tiles tiles")
        assertTrue(tiles <= 400, "$tiles tiles")
        assertTrue(blocks <= asked, "$blocks blocks for $asked tiles")
        assertEquals(blocks, made(), "the second view works out nothing")
    }

    @Test
    fun oneDateForAMapsElevationInThePickTheReadsAndTheEdge() {
        // Two maps of one depth. `a` has the newer map data, `b` the newer elevation: the ground is `b`'s for every reader.
        val asset = File(File(System.getProperty("dystopo.mapAssets") ?: "build/generated/mapAssets"), WorldOverview.ASSET) // any archive does: no tile is decoded
        val root = Files.createTempDirectory("dates").toFile().apply { deleteOnExit() }
        val dir = File(root, PackSet.PACKS_DIR).apply { mkdirs() }
        val day = 86_400_000L
        for ((name, days) in listOf("a-dem" to 100, "a-outdoors" to 900, "b-dem" to 200, "b-outdoors" to 300)) {
            File(dir, "$name.pmtiles").let { f -> asset.copyTo(f); f.setLastModified(days * day) }
        }
        val packs = PackSet.open(listOf(root))
        try {
            assertEquals(2, packs.regions.size)
            val key = HeldBlock.keyOver(BlockLayer.ELEVATION, 3, 1, 2)
            for (r in packs.regions) assertEquals(r.dateMs, r.holding.partsOf(key).single().copy.dateMs, r.name)
            assertEquals(listOf("b", "a"), packs.demPacks.map { packs.packOf(it) })
            assertEquals("map:b", Holdings.block(key, packs.holdings()).pick?.holders?.single())
            assertEquals("b", packs.packOf(packs.demFor(3, 1, 2)!!))
        } finally {
            packs.close()
        }
    }

    @Test
    fun aKeptViewIsReadAgainWhenAnAreaIsDoneOrGoneNotWhileItRuns() {
        fun mark(state: String, versions: String = "1") = TerrainRead.AreaMark("a", listOf(state, versions), state == "downloading")
        fun epoch(vararg m: TerrainRead.AreaMark) = TerrainRead.Epoch(1, network = false, areas = m.toList())
        fun stale(was: TerrainRead.Epoch, now: TerrainRead.Epoch) = was.stale(now, complete = true)
        assertTrue(stale(epoch(), epoch(mark("done"))), "a new area")
        assertTrue(stale(epoch(mark("done")), epoch()), "a removed one")
        assertTrue(stale(epoch(mark("done")), epoch(mark("done", "2"))), "another version")
        assertFalse(stale(epoch(), epoch(mark("downloading"))), "a running download")
        assertFalse(stale(epoch(mark("done")), epoch(mark("downloading"))))
        assertTrue(stale(epoch(mark("downloading")), epoch(mark("done"))), "finished since")
        assertFalse(stale(epoch(mark("done")), epoch(mark("done"))))
        assertFalse(stale(TerrainRead.Epoch(1, false), epoch(mark("done"))), "made before the areas were read: not known")
    }
}
