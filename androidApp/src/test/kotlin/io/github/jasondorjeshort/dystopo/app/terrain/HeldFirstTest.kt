package io.github.jasondorjeshort.dystopo.app.terrain

import io.github.jasondorjeshort.dystopo.app.HeldPicks
import io.github.jasondorjeshort.dystopo.app.HeldTile
import io.github.jasondorjeshort.dystopo.app.HeldTiles
import io.github.jasondorjeshort.dystopo.app.PackSet
import io.github.jasondorjeshort.dystopo.app.PickRule
import io.github.jasondorjeshort.dystopo.app.PickedElevation
import io.github.jasondorjeshort.dystopo.app.firstrun.WorldOverview
import io.github.jasondorjeshort.dystopo.areas.BlockCopy
import io.github.jasondorjeshort.dystopo.areas.BlockKey
import io.github.jasondorjeshort.dystopo.areas.BlockLayer
import io.github.jasondorjeshort.dystopo.areas.BlockTiles
import io.github.jasondorjeshort.dystopo.dem.ElevationGrid
import io.github.jasondorjeshort.dystopo.dem.ElevationSource
import io.github.jasondorjeshort.dystopo.dem.Horizon
import io.github.jasondorjeshort.dystopo.dem.MergedTerrain
import io.github.jasondorjeshort.dystopo.dem.RawElevations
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
import io.github.jasondorjeshort.dystopo.pmtiles.ByteSink
import io.github.jasondorjeshort.dystopo.pmtiles.PmtilesWriter
import io.github.jasondorjeshort.dystopo.pmtiles.TileType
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
    private fun tile(z: Int, lon: Double = this.lon) = Triple(z, floor(WebMercator.lonToX(lon, z)).toInt(), floor(WebMercator.latToY(lat, z)).toInt())

    private fun flat(name: String, value: Float, maxZoom: Int, b: PackBounds?, whole: Boolean = false, dateMs: Long = 0, from: Int = 8) =
        ElevationSource(name, maxZoom, b, b?.let { MergedTerrain.wholeTileReach(it, from) }, dateMs, whole) { w -> ElevationGrid(w.width, w.height, w.cellSizeMeters, FloatArray(w.width * w.height) { value }) }

    private inner class OneMap(val name: String, val value: Float, maxZoom: Int, b: PackBounds = box, dateMs: Long = 0, wholeTiles: Boolean = false, from: Int = 8) {
        val holding = Holdings.Holding(name, Holdings.Kind.MAP, Holdings.Stored(8, 14, b), Holdings.Stored(from, maxZoom, b, wholeTiles), VectorProfile.OPENMAPTILES, dateMs = dateMs)
        val held = HeldMap(holding.id, from, DemPyramid(from, maxZoom, { error("not read") }) { _, _, _ -> null }, flat(name, value, maxZoom, b, dateMs = dateMs, from = from), wholeTiles)
    }

    /** An area over [b] wanted to [wanted], its elevation held to [to]: it holds every tile [cells] touches, its box's own or, as on the phone, whole cells past it. */
    private inner class Area(val name: String, val value: Float, wanted: Int, to: Int = wanted, b: PackBounds = small, dateMs: Long = 0, cells: PackBounds = b) {
        private val has = { z: Int, x: Int, y: Int -> z in 8..to && overlaps(cells, z, x, y) }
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
        picks: ((BlockKey) -> HeldBlock)? = null, viewed: ElevationSource? = online, notes: String? = null,
    ) {
        private val all = maps.map { it.holding } + areas.map { it.holding }
        private val cache = Holdings.Holding("cache", Holdings.Kind.CACHE, Holdings.Stored(0, 14), Holdings.Stored(0, 14), cells = { _, z, x, y -> Triple(z, x, y) in browsed })
        val held = HeldTiles(
            maps.map { it.holding }, { areas.map { it.holding } }, { cache }, { _, _ -> byteArrayOf(1) }, sourceSet = true,
            readCopy = { copy, _, _, _, _ -> if (copy == "$notes/dem") null else byteArrayOf(1) }, stampOf = { copy, _, _, _, _ -> if (copy == "$notes/dem") null else "1" },
            picks = picks ?: { key -> Holdings.block(key, all) }, readMap = { _, _, _, _, _ -> byteArrayOf(1) },
        )
        val first = HeldFirst(held, maps.map { it.held }, areas.associate { it.holding.id to it.source }, viewed, byDepth, areasFrom = 8)
        val sources = maps.map { it.held.source } + areas.map { it.source } + listOfNotNull(online)

        fun read(w: MercatorWindow) = MergedTerrain.read(w, sources, onlineByDepth = byDepth, first = first)

        /** The height the view reads in the middle of the point's tile of zoom [z]. */
        fun height(z: Int, atLon: Double = lon): Float = tile(z, atLon).let { (_, x, y) -> read(MercatorWindow(z, x * 256 + 128, y * 256 + 128, 1, 1)).values[0] }

        /** Whose height the map draws there: the door's first. */
        fun drawn(z: Int, atLon: Double = lon): Float? {
            val t = tile(z, atLon).let { (_, x, y) -> held.find(Holdings.Role.DEM, z, x, y) } ?: return null
            if (t.how == HeldTile.How.BROWSED) return net.value()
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

    /** T638: a kept trip whose source had no elevation lies over an area's or a map's ground. */
    @Test
    fun aTripsNotesHideNeitherAnAreasNorAMapsHeight() {
        val trip = Area("trip", Float.NaN, 14, dateMs = 9)
        val area = Phone(emptyList(), listOf(trip, Area("area", 2f, 14, dateMs = 1)), notes = "trip")
        val map = Phone(listOf(OneMap("map", 1f, 14)), listOf(trip), notes = "trip")
        fun point(p: Phone) = heldPoint(FoundTiles(p.held), p.first, p.maps.map { it.held }, lat, lon)
        val want = (11..14).associate { z -> "z$z" to "door 2.0 1.0, views 2.0 1.0" } + ("point" to "z14 held 14, map:map")
        assertEquals(want, (11..14).associate { z -> "z$z" to "door ${area.drawn(z)} ${map.drawn(z)}, views ${area.height(z)} ${map.height(z)}" } + ("point" to "z${point(area).zoom} held ${point(area).held}, ${point(map).map?.id}"))
        // Only the note: nothing is held at the point, as before.
        assertEquals(null, point(Phone(emptyList(), listOf(trip), notes = "trip")).zoom)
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
            // The lookup's own tie, past what both store.
            val deep = packs.regions.first().demCoverage!!.maxZoom + 3
            assertEquals("b", Holdings.point(Holdings.Role.DEM, 10.0, 10.0, deep, packs.holdings().filter { it.kind == Holdings.Kind.MAP }, null).serving?.holding?.name)
        } finally {
            packs.close()
        }
    }

    @Test
    fun aKeptViewIsReadAgainWhenAnAreaIsDoneOrGoneNotWhileItRuns() {
        fun stale(was: TerrainRead.Epoch, now: TerrainRead.Epoch) = was.stale(now, complete = true)
        fun mark(state: String, versions: String = "1") = TerrainRead.AreaMark("a", listOf(state, versions), state == "downloading")
        fun epoch(vararg m: TerrainRead.AreaMark) = TerrainRead.Epoch(1, network = false, areas = m.toList())
        assertTrue(stale(epoch(), epoch(mark("done"))), "a new area")
        assertTrue(stale(epoch(mark("done")), epoch()), "a removed one")
        assertTrue(stale(epoch(mark("done")), epoch(mark("done", "2"))), "another version")
        assertFalse(stale(epoch(), epoch(mark("downloading"))), "a running download")
        assertFalse(stale(epoch(mark("done")), epoch(mark("downloading"))))
        assertTrue(stale(epoch(mark("downloading")), epoch(mark("done"))), "finished since")
        assertFalse(stale(epoch(mark("done")), epoch(mark("done"))))
        assertFalse(stale(TerrainRead.Epoch(1, false), epoch(mark("done"))), "made before the areas were read: not known")
    }

    @Test
    fun anAreasCellsPastItsOutlineAreTheGroundOfTheViewsToo() {
        // The outline ends west of the point; the cells it holds whole go on for kilometres (Areas.pinCover).
        val outline = PackBounds(-121.95, 46.80, -121.90, 46.88)
        val cells = PackBounds(-121.95, 46.70, -121.70, 46.95)
        val p = Phone(listOf(OneMap("map", 1f, 14, dateMs = 1)), listOf(Area("area", 2f, 14, b = outline, dateMs = 5, cells = cells)))
        for (z in 10..14) {
            assertEquals(2f, p.drawn(z), "z$z")
            assertEquals(2f, p.height(z), "z$z")
        }
        // Past the cells: the map, for both.
        val east = -121.55
        assertEquals(listOf<Float?>(1f, 1f), listOf(p.drawn(14, east), p.height(14, east)))
        // A coarser map under it: the view there reads at the area's depth, as the map draws it.
        val coarse = Phone(listOf(OneMap("map", 1f, 12)), listOf(Area("area", 2f, 14, b = outline, cells = cells)))
        assertEquals(12, MergedTerrain.pointZoom(coarse.sources, lat, lon, 14))
        assertEquals(14, coarse.first.viewZoom(coarse.sources, lat, lon, 14))
        assertEquals(12, coarse.first.viewZoom(coarse.sources, lat, east, 14))
    }

    @Test
    fun whereAMapsBoxCutsTheTileItsOwnCellsCountAndTheBrowsedOneFillsTheRest() {
        for (z in listOf(11, 14)) { // a far ring's zoom, and the map's deepest
            val (_, x, y) = tile(z)
            val edge = WebMercator.xToLon(x + 0.75, z)
            val map = listOf(OneMap("map", 1f, 14, PackBounds(-122.5, 46.0, edge, 47.5)))
            fun row(p: Phone) = listOf(32, 128, 250).map { i -> p.read(MercatorWindow(z, x * 256 + i, y * 256 + 128, 1, 1)).values[0] }
            val p = Phone(map, emptyList(), browsed = setOf(tile(z)), online = net)
            assertEquals(HeldTile.How.BROWSED, p.held.find(Holdings.Role.DEM, z, x, y)?.how, "z$z")
            assertEquals(listOf(1f, 1f, 9f), row(p), "z$z: the map's inside its box, the browsed tile's past it")
            // The network no member of the read: the tile viewed earlier fills it all the same.
            assertEquals(listOf(1f, 1f, 9f), row(Phone(map, emptyList(), browsed = setOf(tile(z)), online = null, viewed = net)), "z$z offline")
            assertEquals(listOf(1f, 1f, 9f), row(Phone(map, emptyList(), online = net)), "z$z, none browsed")
            // T572d: an online source that stores deeper than the map has no more in a tile of a zoom the map stores: the map's cells still count.
            val deeper = flat(MergedTerrain.ONLINE, 9f, 15, null)
            assertEquals(listOf(1f, 1f, 9f), row(Phone(map, emptyList(), browsed = setOf(tile(z)), online = deeper, byDepth = true)), "z$z, online deeper")
        }
    }

    @Test
    fun aMapThatHoldsItsEdgeTilesWholeAnswersInTheWholeTileWithNoFade() {
        for (z in listOf(11, 14)) {
            val (_, x, y) = tile(z)
            val b = PackBounds(-122.5, 46.0, WebMercator.xToLon(x + 0.75, z), 47.5)
            fun row(p: Phone) = p.read(MercatorWindow(z, x * 256, y * 256 + 128, 256, 1)).values.toSet()
            fun map(max: Int = 14, whole: Boolean = true) = listOf(OneMap("map", 1f, max, b, wholeTiles = whole))
            assertEquals(setOf(1f), row(Phone(map(), emptyList(), browsed = setOf(tile(z)), online = net)), "z$z, one browsed")
            assertEquals(setOf(1f), row(Phone(map(), emptyList(), online = net)), "z$z, none browsed")
            // The tile beside it is none of the map's.
            assertEquals(9f, Phone(map(), emptyList(), online = net).read(MercatorWindow(z, x * 256 + 300, y * 256 + 128, 1, 1)).values[0], "z$z, the next tile")
            // One that may be cut fades into the other over the last 300 m of its box.
            assertTrue(row(Phone(map(whole = false), emptyList(), browsed = setOf(tile(z)), online = net)).any { it > 1f && it < 9f }, "z$z, cut")
            assertEquals(setOf(1f), row(Phone(map(), emptyList(), browsed = setOf(tile(z)), online = flat(MergedTerrain.ONLINE, 9f, 15, null), byDepth = true)), "z$z, online deeper")
        }
        // Past the zoom the map stores the browsed tile is the deeper.
        val p = Phone(listOf(OneMap("map", 1f, 12, PackBounds(-122.5, 46.0, WebMercator.xToLon(tile(14).second + 0.75, 14), 47.5), wholeTiles = true)), emptyList(), browsed = setOf(tile(14)), online = net)
        assertEquals(9f, p.height(14))
    }

    /**
     * Two maps whose boxes both cut one tile fade into each other and into what lies past them, whether their edge tiles are whole
     * or not and whether the tile was viewed online or not (T572d: of whole ones the deeper answered alone once it was).
     */
    @Test
    fun twoMapsCuttingOneTileAreJoinedOnceItWasViewedToo() {
        val (z, x, y) = tile(13)
        fun box(part: Double) = PackBounds(-122.5, 46.0, WebMercator.xToLon(x + part, z), 47.5)
        fun row(whole: Boolean, viewed: Boolean): List<Float> {
            val maps = listOf(OneMap("fine", 1f, 14, box(0.5), wholeTiles = whole), OneMap("wide", 2f, 13, box(0.85), wholeTiles = whole))
            val p = Phone(maps, emptyList(), browsed = if (viewed) setOf(tile(z)) else emptySet(), online = net)
            return p.read(MercatorWindow(z, x * 256, y * 256 + 128, 256, 1)).values.toList()
        }
        fun joined(r: List<Float>, what: String) {
            assertEquals(listOf(1f, 2f, 9f), listOf(r[32], r[170], r[250]), what)
            assertTrue(r[120] > 1f && r[120] < 2f && r[212] > 2f && r[212] < 9f, "$what: a fade at each box")
        }
        joined(row(whole = false, viewed = true), "cut, viewed")
        joined(row(whole = false, viewed = false), "cut, not viewed")
        joined(row(whole = true, viewed = false), "whole, not viewed")
        joined(row(whole = true, viewed = true), "whole, viewed")
    }

    /** What a map of whole edge tiles east of its box: its z9 tile reaches the point, its z10 one does not (`sky-agree`'s place in flight). */
    private fun pastTheBox(maxZoom: Int = 14, wholeTiles: Boolean = true) =
        OneMap("map", 1f, maxZoom, PackBounds(-122.5, 46.0, WebMercator.xToLon(tile(9).second + 0.3, 9), 47.5), wholeTiles = wholeTiles)

    private fun point(p: Phone): HeldPoint = heldPoint(FoundTiles(p.held), p.first, p.maps.map { it.held }, lat, lon)

    @Test
    fun pastAMapsBoxThePointIsReadAtTheZoomOfTheTileThatReachesIt() {
        assertTrue(lon > pastTheBox().held.source.bounds!!.maxLon)
        val flown = Phone(listOf(pastTheBox()), emptyList(), browsed = setOf(tile(13)), online = net)
        assertEquals(13, point(flown).zoom, "a tile viewed there is the deeper")
        assertEquals(13, point(flown).held)
        assertEquals(9, point(Phone(listOf(pastTheBox()), emptyList())).zoom, "none viewed: the map's own, by its zoom")
        // Cut at the box, the tile may hold nothing there: any other comes first.
        assertEquals(8, point(Phone(listOf(pastTheBox(wholeTiles = false)), emptyList(), browsed = setOf(tile(8)), online = net)).zoom)
        assertEquals(9, point(Phone(listOf(pastTheBox(wholeTiles = false)), emptyList())).zoom)
        assertEquals(null, point(Phone(emptyList(), emptyList())).zoom)
        // Inside a coarser map the two are joined at the finer's box, so past it the coarser is the ground.
        val both = Phone(listOf(pastTheBox(), OneMap("wide", 2f, 8, PackBounds(-122.6, 45.9, -121.0, 47.6))), emptyList())
        assertEquals(8, point(both).zoom)
        assertEquals(2f, both.height(9))
    }

    @Test
    fun insideACoarseMapTheViewsReadTheDeeperTilesViewedThereAsThePointDoes() {
        val p = Phone(listOf(OneMap("map", 1f, 11)), emptyList(), browsed = setOf(tile(13)), viewed = net)
        assertEquals(13, point(p).zoom)
        assertEquals(13, p.first.viewZoom(p.sources, lat, lon, 14))
        assertEquals(9f, p.height(13))
        assertEquals(11, p.first.viewZoom(p.sources, lat, -121.6, 14), "none viewed there")
        // While tiles may be fetched, one deeper than the source stores is not a depth to read 30 km round it at.
        assertEquals(12, Phone(listOf(OneMap("map", 1f, 11)), emptyList(), browsed = setOf(tile(12), tile(13)), online = net).let { it.first.viewZoom(it.sources, lat, lon, 14, viewedTo = 12) })
    }

    /** The tiles viewed earlier as a source: [value] in those of [tiles] and what lies under them, none shallower than `from`. */
    private fun viewedTiles(value: Float, vararg tiles: Triple<Int, Int, Int>): (Int) -> ElevationSource {
        val p = DemPyramid(4, 15, RawElevations) { z, x, y -> if (Triple(z, x, y) in tiles) RawElevations.encode(FloatArray(256 * 256) { value }) else null }
        val from = HashMap<Int, ElevationSource>()
        return { z -> from.getOrPut(z) { ElevationSource(MergedTerrain.ONLINE, 15, null) { w -> p.window(w.zoom, w.x0, w.y0, w.width, w.height, z) } } }
    }

    @Test
    fun theViewsStandOnTheGroundThePointHasPastAMapsBoxToo() {
        val map = pastTheBox()
        val nothing: (Int) -> ElevationSource? = { null }
        for ((viewedAt, whose) in listOf(8 to 1f, 13 to 9f)) { // coarser than the map's z9 tile there, and deeper
            val viewed = viewedTiles(9f, tile(viewedAt))
            val p = Phone(listOf(map), emptyList(), browsed = setOf(tile(viewedAt)), online = viewed(0))
            assertEquals(maxOf(9, viewedAt), point(p).zoom)
            for (offline in listOf(false, true)) {
                val first = HeldFirst(p.held, listOf(map.held), emptyMap(), viewed(0), false, if (offline) nothing else viewed, viewed)
                val sources = if (offline) listOf(map.held.source) else p.sources
                val zoom = first.viewZoom(sources, lat, lon, 14)!!
                assertEquals(14, zoom, "the windows reach into the map")
                val got = tile(zoom).let { (z, x, y) -> MergedTerrain.read(MercatorWindow(z, x * 256 + 128, y * 256 + 128, 1, 1), sources, first = first).values[0] }
                assertEquals(whose, got, "z$viewedAt viewed, ${if (offline) "the network no member" else "the network a member"}")
            }
        }
    }

    @Test
    fun aDeeperTileViewedGoesBeforeACoarserMapUnderAWindowDeeperStill() {
        val viewed = viewedTiles(9f, tile(13))
        val p = Phone(listOf(OneMap("map", 1f, 11)), emptyList(), browsed = setOf(tile(13)), viewed = viewed(0))
        val first = HeldFirst(p.held, p.maps.map { it.held }, emptyMap(), viewed(0), false, { null }, viewed)
        fun at(z: Int, atLon: Double = lon) = tile(z, atLon).let { (_, x, y) -> MergedTerrain.read(MercatorWindow(z, x * 256 + 128, y * 256 + 128, 1, 1), p.sources, first = first).values[0] }
        assertEquals(listOf(1f, 9f, 9f), listOf(12, 13, 14).map { at(it) })
        assertEquals(1f, at(14, -121.6), "none viewed there")
    }

    /** A map beside the point: its tile of zoom [from] reaches the point, its tiles of the next one do not. */
    private fun reachingOnlyBy(from: Int) = OneMap(
        "map", 1f, 14, tile(from + 1).let { (z, x, _) -> (x xor 1).let { beside -> PackBounds(WebMercator.xToLon(beside + 0.2, z), 46.0, WebMercator.xToLon(beside + 0.8, z), 47.5) } }, wholeTiles = true, from = from,
    )

    @Test
    fun aMapThatReachesByATileManyZoomsUpIsTheGroundOfTheViewsToo() {
        for ((from, viewedAt, whose) in listOf(Triple(8, 8, 1f), Triple(8, 7, 1f), Triple(8, 10, 9f), Triple(4, 4, 1f), Triple(4, 7, 9f))) {
            val what = "the map from z$from, z$viewedAt viewed"
            val map = reachingOnlyBy(from)
            val viewed = viewedTiles(9f, tile(viewedAt))
            val p = Phone(listOf(map), emptyList(), browsed = setOf(tile(viewedAt)), online = viewed(0))
            assertEquals(maxOf(from, viewedAt), point(p).zoom, what)
            for (byDepth in listOf(false, true)) {
                val first = HeldFirst(p.held, listOf(map.held), emptyMap(), viewed(0), byDepth, viewed, viewed)
                assertEquals(14, first.viewZoom(p.sources, lat, lon, 14), "$what: 6 zooms or more above it")
                for (z in from + 1..14) { // the Horizon's window, the plan zoom of the Panorama and the viewshed, and the rings
                    val got = tile(z).let { (_, x, y) -> MergedTerrain.read(MercatorWindow(z, x * 256 + 128, y * 256 + 128, 1, 1), p.sources, onlineByDepth = byDepth, first = first).values[0] }
                    if (z >= viewedAt) assertEquals(whose, got, "$what, a window of z$z")
                }
            }
        }
    }

    @Test
    fun overAMapManyZoomsUpADeeperViewedTileIsTheGroundOfTheViewsToo() {
        val viewed = viewedTiles(9f, tile(13))
        val p = Phone(listOf(OneMap("map", 1f, 8)), emptyList(), browsed = setOf(tile(13)), viewed = viewed(0))
        val first = HeldFirst(p.held, p.maps.map { it.held }, emptyMap(), viewed(0), false, { null }, viewed)
        assertEquals(listOf(1f, 9f, 9f), listOf(12, 13, 14).map { z -> tile(z).let { (_, x, y) -> MergedTerrain.read(MercatorWindow(z, x * 256 + 128, y * 256 + 128, 1, 1), p.sources, first = first).values[0] } })
    }

    /** Up from the window's zoom to the first tile of a map or an area, and no further than any of them reaches. */
    @Test
    fun aTileOfAViewTakesNoMoreLookupsThanItsAnswerIsZoomsUp() {
        fun lookups(p: Phone): Int = tile(14).let { (z, x, y) -> p.first(z, x, y); p.first.looked }
        val far = PackBounds(-110.0, 46.0, -109.0, 47.0)
        assertEquals(1, lookups(Phone(listOf(OneMap("map", 1f, 14)), emptyList(), online = net)), "a z14 map's own tile")
        assertEquals(1, lookups(Phone(listOf(OneMap("map", 1f, 8)), emptyList(), browsed = setOf(tile(14)), online = net)), "the tile itself viewed, a z8 map under it")
        assertEquals(4, lookups(Phone(listOf(OneMap("map", 1f, 11)), emptyList(), online = net)), "a z11 map's")
        assertEquals(6, lookups(Phone(listOf(pastTheBox()), emptyList(), online = net)), "a map's z9 tile that reaches")
        assertEquals(7, lookups(Phone(listOf(reachingOnlyBy(8)), emptyList(), online = net)), "a map's z8 tile that reaches")
        assertEquals(3, lookups(Phone(emptyList(), listOf(Area("area", 2f, 14, to = 12)), online = net)), "an area held to z12")
        // The map's zoom is needed behind a viewed one too: it says from where on the network may answer before the map.
        assertEquals(4, lookups(Phone(listOf(OneMap("map", 1f, 11)), emptyList(), browsed = setOf(tile(13)), online = net)), "z13 viewed over a z11 map")
        assertEquals(1, lookups(Phone(listOf(OneMap("map", 1f, 14, far)), emptyList(), online = net)), "nothing of a map or an area reaches")
        assertEquals(7, lookups(Phone(emptyList(), listOf(Area("area", 2f, 14, b = far)), online = net)), "an area elsewhere, from z8")
    }

    /** What the app opens from a map's file (`PackSet`) says that its elevation is whole at the edge, so the door has it before a viewed tile. */
    @Test
    fun aMapsFileThatHoldsItsEdgeTilesWholeIsDrawnThereWhateverWasViewed() {
        val (z, x, y) = tile(9)
        val root = Files.createTempDirectory("whole").toFile()
        try {
            for ((says, how) in listOf(true to HeldTile.How.PICK, false to HeldTile.How.BROWSED)) {
                val dir = File(root, "$says/${PackSet.PACKS_DIR}").apply { mkdirs() }
                val w = PmtilesWriter(TileType.PNG)
                w.addTile(z, x, y, byteArrayOf(1))
                File(dir, "edge-dem.pmtiles").outputStream().use { o ->
                    w.finish(ByteSink { o.write(it) }, """{"format":"png","encoding":"terrarium","wholeTiles":$says}""", minLon = -122.5, minLat = 46.0, maxLon = WebMercator.xToLon(x + 0.3, z), maxLat = 47.5)
                }
                val packs = PackSet.open(listOf(File(root, "$says")))
                try {
                    val maps = packs.holdings()
                    val cache = Holdings.Holding("cache", Holdings.Kind.CACHE, Holdings.Stored(0, 14), Holdings.Stored(0, 14), cells = { _, tz, tx, ty -> Triple(tz, tx, ty) == Triple(z, x, y) })
                    val held = HeldTiles(maps, { emptyList() }, { cache }, { _, _ -> byteArrayOf(9) }, sourceSet = true, picks = { key -> Holdings.block(key, maps) }, readMap = { copy, role, tz, tx, ty -> packs.read(copy, role, tz, tx, ty) })
                    val t = held.read(Holdings.Role.DEM, z, x, y, HeldTiles.HERE)!!
                    assertEquals(how, t.how, "wholeTiles $says")
                    assertEquals(says, t.ofMap)
                    assertEquals(if (says) null else "cache", held.ahead(Holdings.Role.DEM, z, x, y)?.let(held::nameOf), "what goes before the map in the drawing")
                    // T568: lines, shade and cliff ticks are made from what the same door finds.
                    val look = PickedElevation.of(listOf(PickedElevation.Window(z, x * 256, y * 256, 256)), z, { it.copy }) { tz, tx, ty -> held.find(Holdings.Role.DEM, tz, tx, ty) }
                    assertEquals(how, look.at(z, x, y)?.how)
                    assertEquals(says, PickRule(true, { true }, { _, _, _ -> true }).onlyMaps(look, inside = true), "the maps make the shade there by themselves")
                } finally {
                    packs.close()
                }
            }
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun theDepthAtAPointTakesFewLookups() {
        fun lookups(p: Phone): Int = FoundTiles(p.held).let { f -> heldPoint(f, p.first, p.maps.map { it.held }, lat, lon); f.asked }
        assertEquals(2, lookups(Phone(listOf(OneMap("map", 1f, 14)), emptyList())), "inside a z14 map: z15 and its own")
        assertEquals(1, lookups(Phone(listOf(OneMap("map", 1f, 11)), emptyList(), browsed = setOf(tile(15)), viewed = net)), "a z15 tile viewed")
        assertEquals(3, lookups(Phone(listOf(pastTheBox()), emptyList(), browsed = setOf(tile(13)), viewed = net)), "in flight, z13 viewed")
        assertEquals(7, lookups(Phone(listOf(pastTheBox()), emptyList())), "past a box, z9 the first that reaches")
        assertEquals(16, lookups(Phone(emptyList(), emptyList())), "nothing held")
        // Points beside each other share them.
        val p = Phone(listOf(pastTheBox()), emptyList())
        val f = FoundTiles(p.held)
        for (i in 0 until 10) heldPoint(f, p.first, p.maps.map { it.held }, lat, lon + i * 0.0005)
        assertTrue(f.asked <= 9, "${f.asked} for ten points over 400 m")
    }

    @Test
    fun aWholeElevationTileAtAMapsEdgeIsDownloadedAllTheSame() {
        val (z, x, y) = tile(9)
        val held = Phone(listOf(pastTheBox()), emptyList()).held
        assertEquals(HeldTile.How.PICK, held.find(Holdings.Role.DEM, z, x, y)?.how)
        assertFalse(held.mapStores(Holdings.Role.DEM, z, x, y))
        assertTrue(held.mapStores(Holdings.Role.DEM, z + 2, (x shl 2), (y shl 2) + 1), "one inside its box is not")
    }

    @Test
    fun thePointAndTheComposedReadTakeAMapsCellsInATileItsBoxCuts() {
        val (z, x, y) = tile(14)
        val map = OneMap("map", 1f, 14, PackBounds(-122.5, 46.0, WebMercator.xToLon(x + 0.75, z), 47.5))
        val p = Phone(listOf(map), emptyList(), browsed = setOf(tile(14)), online = net)
        fun nine(w: MercatorWindow) = ElevationGrid(w.width, w.height, w.cellSizeMeters, FloatArray(w.width * w.height) { 9f })
        val byMap = HeldFirst(p.held, listOf(map.held), emptyMap(), heldCells(PointRule.MAX_ZOOM, 0, ::nine), onlineByDepth = false)
        val composed = ComposedCells(listOf(map.held.source), 14..15, FoundTiles(p.held), byMap) { d, w -> if (d == 14) nine(w) else null }
        for ((i, whose) in listOf(128 to 1f, 250 to 9f)) {
            val w = MercatorWindow(z, x * 256 + i, y * 256 + 128, 2, 2)
            assertEquals(whose, composed.read(w).values[0], "composed, column $i")
            assertEquals(whose, MergedTerrain.read(w, listOf(map.held.source) + heldCells(14, 14, ::nine), onlineByDepth = true, first = byMap).values[0], "point, column $i")
        }
    }

    /** A slope of 0.2 with 60 m waves of 1.3 km, stored to [maxZoom] as a tile's cells sample it. */
    private fun ground(maxZoom: Int, has: (Int, Int, Int) -> Boolean) = DemPyramid(8, maxZoom, RawElevations, cacheTiles = 32) { z, x, y ->
        if (!has(z, x, y)) null else RawElevations.encode(FloatArray(256 * 256) { i ->
            val gx = (x + (i % 256 + 0.5) / 256) / (1 shl z) * 27_400_000 // metres at this latitude
            val gy = (y + (i / 256 + 0.5) / 256) / (1 shl z) * 27_400_000
            (1000 + 0.2 * (gx % 100_000) + 60 * kotlin.math.sin(gx / 210) * kotlin.math.cos(gy / 210)).toFloat()
        })
    }

    @Test
    fun anAreasTileBesideAMapsOfAnotherDepthMeetsItWithNoHoleAndASmallStep() {
        for ((mapZoom, areaZoom) in listOf(12 to 14, 14 to 12)) {
            val (z, x, y) = tile(14)
            // The area holds the point's z12 tile and all under it; the window crosses its east side.
            val ax = x shr 2
            val ay = y shr 2
            val has = { tz: Int, tx: Int, ty: Int -> tz in 12..areaZoom && tx shr (tz - 12) == ax && ty shr (tz - 12) == ay }
            fun src(name: String, p: DemPyramid, max: Int, b: PackBounds, whole: Boolean) =
                ElevationSource(name, max, b, MergedTerrain.wholeTileReach(b, 8), whole = whole) { w -> p.window(w.zoom, w.x0, w.y0, w.width, w.height) }
            val map = src("map", ground(mapZoom) { _, _, _ -> true }, mapZoom, box, false)
            val area = src("area:a", ground(areaZoom, has), areaZoom, small, true)
            val edge = (ax + 1) * 4 * 256
            val w = MercatorWindow(z, edge - 128, ay * 4 * 256 + 300, 256, 256)
            val g = MergedTerrain.read(w, listOf(map, area)) { _, tx, _ -> if (tx shr 2 == ax) listOf(area) else listOf(map) }.values
            assertEquals(0, g.count { it.isNaN() }, "no hole")
            // The cells either side of the shared side, against the steps between neighbours elsewhere in the window.
            fun step(i: Int) = (0 until 256).maxOf { j -> kotlin.math.abs(g[j * 256 + i + 1] - g[j * 256 + i]) }
            val across = step(127)
            val elsewhere = (0 until 255).filter { it !in 124..130 }.maxOf(::step)
            println("T569 shared side, map z$mapZoom beside area z$areaZoom: the largest step across it $across m, elsewhere $elsewhere m")
            assertTrue(across < elsewhere + 3f, "$across m across the side, $elsewhere m elsewhere")
        }
    }

    @Test
    fun aKeptViewIsReadAgainWhenAnAreasTileWasStoredAgainInPlace() {
        fun epoch(rewritten: Long, running: Boolean = false) = TerrainRead.Epoch(1, network = false, areas = listOf(TerrainRead.AreaMark("a", "same", running)), rewritten = rewritten)
        assertTrue(epoch(3).stale(epoch(4), complete = true))
        assertFalse(epoch(4).stale(epoch(4), complete = true))
        assertFalse(epoch(3).stale(epoch(9, running = true), complete = true), "by a download still running")
    }

    @Test
    fun aRenamedAreaIsTheSameGround() {
        val shape = io.github.jasondorjeshort.dystopo.areas.AreaOfInterest(io.github.jasondorjeshort.dystopo.areas.AreaShape.Box(-121.80, 46.80, -121.70, 46.88), 8, 14, "Paradise")
        val r = io.github.jasondorjeshort.dystopo.app.areas.Areas.Record("a", "Paradise", shape, 1, state = "done")
        assertEquals(TerrainRead.AreaMark.of(r), TerrainRead.AreaMark.of(r.copy(name = "Rainier", area = shape.withName("Rainier"))))
        assertFalse(TerrainRead.AreaMark.of(r) == TerrainRead.AreaMark.of(r.copy(area = shape.withZooms(8, 15))), "more detail is another")
    }

    @Test
    fun aTileAskedAgainIsNotLookedUpAgain() {
        var picked = 0
        val map = OneMap("map", 1f, 14)
        val area = Area("area", 2f, 14, dateMs = 5)
        val p = Phone(listOf(map), listOf(area), picks = { key -> picked++; Holdings.block(key, listOf(map.holding, area.holding)) })
        val found = FoundTiles(p.held)
        val (z, x, y) = tile(14)
        repeat(3) { p.height(14); assertEquals(true, found[z, x, y]?.readable); assertEquals(null, found[z, 0, 0]) }
        assertEquals(1, p.first.asked)
        assertEquals(2, found.asked)
        val once = picked
        p.height(14)
        assertEquals(once, picked)
    }

    @Test
    fun thePointAndTheComposedReadTakeTheNewerAreaOverAMapOfItsDepth() {
        // One map over the whole tile, as deep as the area: nothing but the pick says whose the ground is.
        for ((mapMs, areaMs) in listOf(1L to 2L, 2L to 1L)) {
            val p = Phone(listOf(OneMap("map", 1f, 14, dateMs = mapMs)), listOf(Area("area", 2f, 14, dateMs = areaMs)))
            fun two(w: MercatorWindow) = ElevationGrid(w.width, w.height, w.cellSizeMeters, FloatArray(w.width * w.height) { 2f })
            val maps = p.maps.map { it.held.source }
            val byMap = HeldFirst(p.held, p.maps.map { it.held }, emptyMap(), heldCells(PointRule.MAX_ZOOM, 0, ::two), onlineByDepth = false)
            // The held cells of z15 are none: only z14's answer.
            val composed = ComposedCells(maps, 14..15, FoundTiles(p.held), byMap) { d, w -> if (d == 14) two(w) else null }
            for (z in 12..14) {
                val w = tile(z).let { (_, x, y) -> MercatorWindow(z, x * 256 + 128, y * 256 + 128, 2, 2) }
                assertEquals(p.drawn(z), composed.read(w).values[0], "composed z$z, area ${if (areaMs > mapMs) "newer" else "older"}")
            }
            val w = tile(14).let { (z, x, y) -> MercatorWindow(z, x * 256 + 128, y * 256 + 128, 2, 2) }
            assertEquals(p.drawn(14), MergedTerrain.read(w, maps + heldCells(14, 14, ::two), onlineByDepth = true, first = byMap).values[0], "point")
        }
    }

    @Test
    fun offlineAnAreasWiderTileGoesBeforeACoarserOneViewedEarlier() {
        // No map. The area holds to z12; of the online source the phone has one z8 tile, viewed earlier.
        val at8 = tile(8)
        val online = DemPyramid(8, 15, RawElevations) { z, x, y -> if (Triple(z, x, y) == at8) RawElevations.encode(FloatArray(256 * 256) { 9f }) else null }
        fun from(z: Int) = ElevationSource(MergedTerrain.ONLINE, 14, null) { w -> online.window(w.zoom, w.x0, w.y0, w.width, w.height, z) }
        val p = Phone(emptyList(), listOf(Area("area", 2f, wanted = 14, to = 12)), online = from(0))
        for (byDepth in listOf(false, true)) {
            val first = HeldFirst(p.held, emptyList(), p.areas.associate { it.holding.id to it.source }, p.online, byDepth, ::from)
            fun height(z: Int) = tile(z).let { (_, x, y) -> MergedTerrain.read(MercatorWindow(z, x * 256 + 128, y * 256 + 128, 1, 1), p.sources, onlineByDepth = byDepth, first = first).values[0] }
            assertEquals(listOf(2f, 2f, 2f), listOf(12, 13, 14).map(::height), "byDepth $byDepth")
        }
    }
}
