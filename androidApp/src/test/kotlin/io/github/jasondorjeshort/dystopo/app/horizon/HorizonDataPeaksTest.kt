package io.github.jasondorjeshort.dystopo.app.horizon

import io.github.jasondorjeshort.dystopo.app.HeldTiles
import io.github.jasondorjeshort.dystopo.areas.AreaDetail
import io.github.jasondorjeshort.dystopo.areas.AreaOfInterest
import io.github.jasondorjeshort.dystopo.areas.AreaShape
import io.github.jasondorjeshort.dystopo.areas.BlockCopy
import io.github.jasondorjeshort.dystopo.areas.BlockLayer
import io.github.jasondorjeshort.dystopo.areas.BlockPick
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
import kotlin.math.floor
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * T352: the Horizon view's peak read ([HorizonData.readPeaks]) asks the maps deepest first and steps past a map whose tile
 * holds no peak names, so a fine map without them does not hide a coarser map's; the line names the maps that answered.
 * T378: an area kept as tiles is one more source; T569: every source is asked in the order of the door the map draws from ([HorizonData.inDoorOrder]).
 */
class HorizonDataPeaksTest {
    private val lat = 46.80
    private val lon = -121.75
    private val extent = 4096

    /** Vector tiles at z9 to z12 around Paradise with [peaks] (name, lat, lon) in `mountain_peak`, or the layer empty; [eles] the heights that are not [ele]. */
    private fun tiles(peaks: List<Triple<String, Double, Double>>, ele: Long = 2500L, eles: Map<String, Long> = emptyMap()): Map<Triple<Int, Int, Int>, ByteArray> {
        val out = HashMap<Triple<Int, Int, Int>, MutableList<Feature>>()
        for (z in 9..12) {
            // Every tile the read may ask at z gets the layer (empty where no peak falls), so each map answers there.
            val n = 1 shl z
            val cx = WebMercator.lonToX(lon, z)
            val cy = WebMercator.latToY(lat, z)
            for (ty in floor(cy - 3).toInt()..floor(cy + 3).toInt()) for (tx in floor(cx - 3).toInt()..floor(cx + 3).toInt()) out.getOrPut(Triple(z, tx.mod(n), ty)) { ArrayList() }
            for ((name, plat, plon) in peaks) {
                val fx = WebMercator.lonToX(plon, z)
                val fy = WebMercator.latToY(plat, z)
                val x = floor(fx).toInt()
                val y = floor(fy).toInt()
                out.getOrPut(Triple(z, x, y)) { ArrayList() } += Feature(
                    null, mapOf("class" to Value.StringValue("peak"), "name" to Value.StringValue(name), "ele" to Value.IntValue(eles[name] ?: ele)),
                    Geometry.Points(listOf(TilePoint(((fx - x) * extent).toInt(), ((fy - y) * extent).toInt()))),
                )
            }
        }
        return out.mapValues { (_, fs) -> VectorTile(listOf(Layer("mountain_peak", fs, extent))).encode() }
    }

    private val withPeaks = listOf(Triple("Panorama Point", 46.8020, -121.7270), Triple("Mount Rainier", 46.8529, -121.7603))

    /** One holding and its vector tiles; [copy] the name of an area's copy, `<source>/osm`. */
    private class Source(val holding: Holdings.Holding, val copy: String = holding.id, val tile: (Int, Int, Int) -> ByteArray?)

    /** The door over [sources]: the maps and the areas, each read by its copy's name alone; the server set now is another than any area's. */
    private fun door(sources: List<Source>, schema: MapSchema = MapSchema.PUBLIC): (Int, Int, Int) -> List<HorizonData.PeakMap> {
        val (maps, areas) = sources.map { it.holding }.partition { it.kind == Holdings.Kind.MAP }
        fun of(copy: String, z: Int, x: Int, y: Int) = sources.firstOrNull { it.copy == copy }?.tile?.invoke(z, x, y)
        val held = HeldTiles(maps, { areas }, { null }, { _, _ -> null }, sourceSet = true, readCopy = { copy, z, x, y, _ -> of(copy, z, x, y) }, readMap = { copy, _, z, x, y -> of(copy, z, x, y) }, onlineReads = { _, _ -> "set.example_8765/osm" }, schemaOf = { _, _, _, _ -> schema })
        return HorizonData.inDoorOrder(held, maps)
    }

    /** T378: an offline map as the lookup sees it: a box around Paradise of [halfDeg] each way, its vector zooms 8 to [maxZoom]. */
    private fun mapSource(name: String, maxZoom: Int, t: Map<Triple<Int, Int, Int>, ByteArray>, halfDeg: Double = 1.0, dateMs: Long = 0, profile: VectorProfile = VectorProfile.OUTDOORS, peaks: Boolean = true) =
        Source(
            Holdings.Holding(name, Holdings.Kind.MAP, Holdings.Stored(8, maxZoom, PackBounds(lon - halfDeg, lat - halfDeg, lon + halfDeg, lat + halfDeg), peaks = peaks), null, profile, dateMs = dateMs),
        ) { z, x, y -> t[Triple(z, x, y)] }

    /** T378: an area kept as tiles at [detail] whose rows (its manifest's) are [rows]; it holds the tiles of [t] in its rows. */
    private fun areaSource(name: String, detail: AreaDetail, rows: Map<Int, TileSet>, t: Map<Triple<Int, Int, Int>, ByteArray>, asked: MutableList<Int>? = null, server: String = "$name.example_8765", dateMs: Long = 0): Source {
        val shape = AreaShape.Box(lon - 0.02, lat - 0.02, lon + 0.02, lat + 0.02)
        val held = AreaOfInterest(shape, AreaDetail.MIN_ZOOM, AreaDetail.MIN_ZOOM + 1).at(detail)
        val copy = "$server/osm"
        val holding = Holdings.Holding(
            name, Holdings.Kind.AREA, Holdings.Stored(held.minZoom, held.maxZoom, held.bounds), null, VectorProfile.OPENMAPTILES,
            cells = { role, z, x, y -> role == Holdings.Role.VECTOR && rows[z]?.contains(x, y) == true }, dateMs = dateMs,
            parts = { key ->
                var b = BlockTiles()
                if (key.layer == BlockLayer.MAP) BlockTiles.forEach(key, minOf(key.holds, held.maxZoom)) { z, x, y -> if (rows[z]?.contains(x, y) == true) b = b.plus(BlockTiles.index(key, z, x, y)) }
                listOf(HeldPart(BlockCopy(copy, server, b.depth(key), BlockPick.RANK_PUBLIC, fetchedAtMs = dateMs), b, setOf("area:$name")))
            },
        )
        return Source(holding, copy) { z, x, y ->
            asked?.add(z)
            if (rows[z]?.contains(x, y) == true) t[Triple(z, x, y)] else null
        }
    }

    /** The rows of the tiles holding [points] (lat, lon) at zooms 8 to [maxZoom]: a small area's manifest rows. */
    private fun rowsAround(points: List<Pair<Double, Double>>, maxZoom: Int): Map<Int, TileSet> = (8..maxZoom).associateWith { z ->
        TileSet(z).apply { for ((plat, plon) in points) add(floor(WebMercator.lonToX(plon, z)).toInt(), floor(WebMercator.latToY(plat, z)).toInt()) }
    }

    private fun read(sources: List<Source>, rangeM: Double = 10_000.0, zoom: Int? = 12) = HorizonData.readPeaks(door(sources), lat, lon, rangeM, zoom)

    private fun tileOf(plat: Double, plon: Double, z: Int) = Triple(z, floor(WebMercator.lonToX(plon, z)).toInt(), floor(WebMercator.latToY(plat, z)).toInt())

    @Test
    fun aFineMapWithoutPeaksStepsToTheCoarseOne() {
        val fine = mapSource("fine", 14, tiles(emptyList()), halfDeg = 0.5)
        val wide = mapSource("wide", 12, tiles(withPeaks), halfDeg = 2.0)
        // The fine map is asked first (deeper): its tiles hold no peak names, so the wide map's are read.
        val r = read(listOf(wide, fine))
        assertEquals(setOf("Panorama Point", "Mount Rainier"), r.found.map { it.name }.toSet())
        assertEquals(listOf("wide"), r.maps)
        assertTrue(r.tiles > 0)
    }

    @Test
    fun theFineMapWinsWhereItHasPeaks() {
        // The wide map has one more peak in Panorama Point's tile: the fine map answers that tile, so it is not read.
        val fine = mapSource("fine", 14, tiles(listOf(Triple("Panorama Point", 46.8020, -121.7270))), halfDeg = 0.5)
        val wide = mapSource("wide", 12, tiles(withPeaks + Triple("Wide Only", 46.8022, -121.7272)), halfDeg = 2.0)
        val r = read(listOf(wide, fine))
        val names = r.found.map { it.name }.toSet()
        assertTrue("Panorama Point" in names)
        assertTrue("Wide Only" !in names, "the deepest map is asked first: $names")
        // Rainier's tile in the fine map has no peak: that tile comes from the wide map.
        assertTrue("Mount Rainier" in names)
        assertEquals(setOf("fine", "wide"), r.maps.toSet())
    }

    @Test
    fun bothEmptyReadsTilesButNoPeaksAndTheLineSaysNone() {
        val r = read(listOf(mapSource("fine", 14, tiles(emptyList()), 0.5), mapSource("wide", 12, tiles(emptyList()), 2.0)))
        assertTrue(r.found.isEmpty())
        assertTrue(r.tiles > 0, "the maps answered: the line is none in view, not no offline map")
        assertEquals(emptyList(), r.maps)
        assertNull(HorizonData.namesFrom(r.maps))
    }

    @Test
    fun noMapReadsNoTile() {
        val r = HorizonData.readPeaks({ _, _, _ -> emptyList() }, lat, lon, 10_000.0, 12)
        assertEquals(0, r.tiles)
        assertTrue(r.found.isEmpty())
        assertEquals(0, read(emptyList()).tiles)
    }

    // ---- T378: an area kept as tiles, and the lookup's order ----

    private val paradise = listOf(46.8020 to -121.7270)

    @Test
    fun anAreaAloneNamesThePeaksInItsTiles() {
        // The pack off: only the area at Paradise answers, in its own rows; Rainier's tile is outside them.
        val r = read(listOf(areaSource("Paradise tiles", AreaDetail.MEDIUM, rowsAround(paradise, 14), tiles(withPeaks))))
        assertEquals(listOf("Panorama Point"), r.found.map { it.name })
        assertEquals(listOf("Paradise tiles"), r.maps)
        assertEquals(listOf("area"), r.kinds)
        assertTrue(r.areaTiles > 0)
        assertEquals("Names from the downloaded area Paradise tiles.", HorizonData.namesFrom(r.maps, r.kinds)) // T396
    }

    @Test
    fun aMapAndAnAreaHoldingOnePeakGiveItOnceFromThePick() {
        val t = tiles(withPeaks)
        val rows = rowsAround(paradise, 14)
        // T565b: the area to z14 round one peak never completes the block, so the map, complete to z12, answers there too (the
        // deeper area did before).
        val coarse = mapSource("coarse", 12, t, profile = VectorProfile.OPENMAPTILES)
        val r = read(listOf(coarse, areaSource("Paradise tiles", AreaDetail.MEDIUM, rows, t)))
        assertEquals(1, r.found.count { it.name == "Panorama Point" }, "${r.found}")
        assertEquals(listOf("coarse"), r.maps)
        // A map as deep as the area (z14), complete: still once.
        val deep = mapSource("deep", 14, t, profile = VectorProfile.OPENMAPTILES)
        val r2 = read(listOf(areaSource("Paradise tiles", AreaDetail.MEDIUM, rows, t), deep))
        assertEquals(1, r2.found.count { it.name == "Panorama Point" })
        assertEquals(listOf("deep"), r2.maps)
    }

    @Test
    fun theOutdoorsProfileStaysAheadOfADeeperArea() {
        // ADR 0066 decision 1: for vector tiles the outdoors profile ranks before depth, as the map's own tiles do.
        val t = tiles(withPeaks)
        val outdoors = mapSource("outdoors", 12, t, profile = VectorProfile.OUTDOORS)
        val order = door(listOf(areaSource("Paradise tiles", AreaDetail.MEDIUM, rowsAround(paradise, 14), t), outdoors))
        val (z, x, y) = tileOf(46.8020, -121.7270, 12)
        assertEquals(listOf("outdoors", "Paradise tiles"), order(z, x, y).map { it.name })
    }

    @Test
    fun theNewerMapIsTheTieBetweenTwoOfEqualDepth() {
        val t = emptyMap<Triple<Int, Int, Int>, ByteArray>()
        val (z, x, y) = tileOf(lat, lon, 12)
        val a = mapSource("a", 14, t, dateMs = 1)
        val b = mapSource("b", 14, t, halfDeg = 1.5, dateMs = 2)
        assertEquals(listOf("b", "a"), door(listOf(a, b))(z, x, y).map { it.name })
        val deeper = mapSource("deeper", 14, t, halfDeg = 1.5)
        val shallow = mapSource("shallow", 13, t, halfDeg = 1.5, dateMs = 3)
        assertEquals(listOf("deeper", "shallow"), door(listOf(shallow, deeper))(z, x, y).map { it.name })
    }

    @Test
    fun anAreaFromAnotherServerThanTheOneSetNamesItsPeaks() {
        // The server set now is `set.example`; the area's tiles lie under the server they came from. Before T569 the read asked
        // only the keys of the one set and named none of 24.
        val r = read(listOf(areaSource("Paradise tiles", AreaDetail.MEDIUM, rowsAround(withPeaks.map { it.second to it.third }, 14), tiles(withPeaks), server = "old.example_8765")))
        assertEquals(setOf("Panorama Point", "Mount Rainier"), r.found.map { it.name }.toSet())
        assertEquals(listOf("area"), r.kinds)
        assertTrue(r.unanswered.none { it == tileOf(46.8529, -121.7603, 12).let { (z, x, y) -> OnlinePeaks.Tile(z, x, y) } }, "nothing to read online there")
    }

    @Test
    fun aPeakOverAMapAndAnAreaHasTheNameAndHeightOfTheTileTheMapDraws() {
        val point = 46.8020 to -121.7270
        val (_, bx, by) = tileOf(point.first, point.second, 11)
        // The whole of the z11 block, so that both are complete to z14 and the date decides.
        val rows = (8..14).associateWith { z ->
            val d = z - 11
            TileSet(z).apply { if (d <= 0) add(bx shr -d, by shr -d) else for (y in 0 until (1 shl d)) addRow((by shl d) + y, bx shl d, ((bx + 1) shl d) - 1) }
        }
        val inMap = tiles(listOf(Triple("Panorama Pt.", point.first, point.second)), ele = 2070)
        val inArea = tiles(listOf(Triple("Panorama Point", point.first, point.second)), ele = 2074)
        for ((mapMs, areaMs) in listOf(1L to 2L, 2L to 1L)) {
            val map = mapSource("map", 14, inMap, profile = VectorProfile.OPENMAPTILES, dateMs = mapMs)
            val area = areaSource("area", AreaDetail.FULL, rows, inArea, dateMs = areaMs)
            val newer = areaMs > mapMs
            val (z, x, y) = tileOf(point.first, point.second, 12)
            assertEquals(if (newer) "area" else "map", door(listOf(map, area))(z, x, y).first().name)
            assertEquals(listOf(if (newer) "Panorama Point" to 2074.0 else "Panorama Pt." to 2070.0), read(listOf(map, area)).found.map { it.name to it.eleM })
        }
    }

    @Test
    fun aKeptOnlineReadIsAskedAfterTheMapsThatHoldTheTileWhole() {
        val (z, x, y) = tileOf(lat, lon, 12)
        val map = mapSource("map", 14, tiles(emptyList())).holding
        val kept = HorizonData.KeptPeaks("Seen from the Horizon view", { kz, kx, ky -> Triple(kz, kx, ky) == Triple(z, x, y) }) { _, _, _ -> byteArrayOf(1) }
        val order = HorizonData.inDoorOrder(HeldTiles(listOf(map), { emptyList() }, { null }, { _, _ -> null }, sourceSet = false), listOf(map), listOf(kept))
        assertEquals(listOf("map" to "map", "Seen from the Horizon view" to OnlinePeaks.KIND), order(z, x, y).map { it.name to it.word })
        assertEquals(listOf("map"), order(z, x + 1, y).map { it.name })
    }

    @Test
    fun anAreaAtLessIsReadAtTheSameZoomsAsAFullOneAndLosesNoPeak() {
        // The read asks z12 down to z9 (Viewshed.readPeaks: the layer is thinned below z13; never z13 or z14), all inside
        // Less's z8 to z13: a Less area names as many peaks as a Full one over the same tiles.
        val many = withPeaks + Triple("Alta Vista", 46.7990, -121.7310) + Triple("Pinnacle Peak", 46.7570, -121.7490)
        val t = tiles(many)
        val pts = many.map { it.second to it.third }
        val askedLess = ArrayList<Int>()
        val askedFull = ArrayList<Int>()
        // The round plot's default zoom for a 60 km range (Viewshed.peakZoom: z10), so z12, z11 and z10 are read.
        val less = read(listOf(areaSource("less", AreaDetail.LESS, rowsAround(pts, 13), t, askedLess)), 60_000.0, null)
        val full = read(listOf(areaSource("full", AreaDetail.FULL, rowsAround(pts, 14), t, askedFull)), 60_000.0, null)
        assertEquals(full.found.map { it.name }.toSet(), less.found.map { it.name }.toSet())
        assertEquals(many.size, less.found.size)
        assertEquals(setOf(10, 11, 12), askedLess.toSet())
        assertEquals(askedFull.toSet(), askedLess.toSet())
    }

    @Test
    fun theLineNamesTheMaps() {
        assertEquals("Names from the offline map wide.", HorizonData.namesFrom(listOf("wide")))
        assertEquals("Names from the offline maps fine and wide.", HorizonData.namesFrom(listOf("fine", "wide")))
        assertEquals("Names from 3 offline maps.", HorizonData.namesFrom(listOf("a", "b", "c")))
    }

    /** T569: the names over [sources] with the map viewed earlier holding [viewed] at z9 and z10 only (an area's tiles lie in that cache too). */
    private fun withViewed(sources: List<Source>, viewed: List<Triple<String, Double, Double>>, schema: MapSchema = MapSchema.PUBLIC): List<String> {
        val t = tiles(viewed)
        val cache = { z: Int, x: Int, y: Int -> if (z <= 10) t[Triple(z, x, y)] else null }
        val first = HorizonData.readPeaks(HorizonData.withCache(door(sources, schema), cache), lat, lon, 10_000.0, 12)
        return HorizonData.coarserFromCache(first, cache, lat, lon, 10_000.0, 12).found.map { it.name }.sorted()
    }

    @Test
    fun aSecondCopysSpellingAddsNoSecondName() {
        val map = mapSource("map", 14, tiles(withPeaks))
        assertEquals(listOf("Mount Rainier", "Panorama Point"), withViewed(listOf(map), listOf(Triple("Mt. Rainier", 46.8529, -121.7603), Triple("Panorama Pt", 46.8020, -121.7270))))
    }

    @Test
    fun aViewedPeakPastAClippedMapsBoxStillShows() {
        // The map's box ends at 46.84: its north edge cuts the summit's z12 tile, the summit outside it, Low Rock inside.
        val map = mapSource("map", 14, tiles(listOf(Triple("Low Rock", 46.8350, -121.7603))), halfDeg = 0.04)
        assertEquals(tileOf(46.8350, -121.7603, 12), tileOf(46.8529, -121.7603, 12))
        assertEquals(listOf("Low Rock", "Mount Rainier"), withViewed(listOf(map), listOf(Triple("Low Rk", 46.8350, -121.7603), Triple("Mount Rainier", 46.8529, -121.7603))))
    }

    @Test
    fun aViewedPeakShowsWhereNothingFinerIsHeldAndNotWhereAnEmptyTileIs() {
        // The area holds the summit's z12 tile, with nothing in it; Panorama Point lies in the tile beside it, which nobody holds.
        val summit = 46.8529 to -121.7603
        val area = areaSource("area", AreaDetail.FULL, rowsAround(listOf(summit), 12), tiles(emptyList()).mapValues { ByteArray(0) })
        assertEquals(listOf("Mount Rainier", "Panorama Point"), withViewed(emptyList(), withPeaks))
        assertEquals(listOf("Panorama Point"), withViewed(listOf(area), withPeaks))
    }

    @Test
    fun anAreasEmptyTileHidesAViewedPeakOnlyWhereItsLayersAreKnown() {
        // T572a: a tile of a server's own schema may lack the peak layer; nothing in it says that there are no peaks.
        val area = areaSource("area", AreaDetail.FULL, rowsAround(listOf(46.8529 to -121.7603), 12), tiles(emptyList()).mapValues { ByteArray(0) })
        for ((schema, names) in mapOf(
            MapSchema.PUBLIC to listOf("Panorama Point"), MapSchema.OUTDOORS to listOf("Panorama Point"),
            MapSchema.UNKNOWN to listOf("Mount Rainier", "Panorama Point"), MapSchema.MIXED to listOf("Mount Rainier", "Panorama Point"),
        )) assertEquals(names, withViewed(listOf(area), withPeaks, schema), "$schema")
    }

    @Test
    fun aMapWithoutThePeakLayerHidesNoViewedPeak() {
        // The same tiles without peaks: a map that has the layer says there are none, one without it (another schema) says nothing.
        val none = tiles(emptyList())
        assertEquals(emptyList(), withViewed(listOf(mapSource("map", 14, none)), withPeaks))
        assertEquals(listOf("Mount Rainier", "Panorama Point"), withViewed(listOf(mapSource("map", 14, none, profile = VectorProfile.UNKNOWN, peaks = false)), withPeaks))
    }

    @Test
    fun twoSummitsCloseTogetherBothStay() {
        val two = listOf(Triple("East Top", 46.8100, -121.7400), Triple("West Top", 46.8100, -121.7425))
        assertEquals(listOf("East Top", "West Top"), withViewed(listOf(mapSource("map", 14, tiles(two))), two))
        assertEquals(listOf("East Top", "West Top"), withViewed(emptyList(), two))
    }

    @Test
    fun aCoarserZoomsOtherPickAddsNoSecondName() {
        // The map holds z11 and z12 only, the area z9 to z12 with another spelling: a far read's z10 and z9 are the area's.
        val pts = withPeaks.map { it.second to it.third }
        val map = Source(Holdings.Holding("map", Holdings.Kind.MAP, Holdings.Stored(11, 12, PackBounds(lon - 1, lat - 1, lon + 1, lat + 1)), null, VectorProfile.OUTDOORS)) { z, x, y -> tiles(withPeaks)[Triple(z, x, y)] }
        val area = areaSource("area", AreaDetail.FULL, rowsAround(pts, 10), tiles(listOf(Triple("Mt. Rainier", 46.8529, -121.7603), Triple("Panorama Pt", 46.8020, -121.7270))))
        assertEquals(setOf("Panorama Point", "Mount Rainier"), read(listOf(map, area), 100_000.0, 9).found.map { it.name }.toSet())
    }

    @Test
    fun aPeakPastTheFinerZoomsReachComesFromTheCoarserOne() {
        // z12 is read to about 26.8 km: a peak in a z12 tile that starts nearer and ends farther is z11's to give.
        val reach = io.github.jasondorjeshort.dystopo.dem.Viewshed.peakBandM(lat, 12)
        val far = generateSequence(lon + 0.30) { it + 0.0005 }.first { io.github.jasondorjeshort.dystopo.gpx.TrackStats.distanceM(lat, lon, lat, it) > reach + 50 }
        val near = far - 0.002
        assertEquals(tileOf(lat, near, 12), tileOf(lat, far, 12), "one z12 tile on both sides of the reach")
        val map = mapSource("map", 14, tiles(listOf(Triple("Near Side", lat, near), Triple("Far Side", lat, far))))
        assertEquals(setOf("Near Side", "Far Side"), read(listOf(map), 60_000.0, 10).found.map { it.name }.toSet())
    }

    // ---- T624: a coarser tile's summit that the finer one leaves out ----

    private val success = Triple("Point Success", 46.8458, -121.7672)
    private val cap = Triple("Liberty Cap", 46.8631, -121.7740)
    private val heights = mapOf("Point Success" to 4302L, "Liberty Cap" to 4297L, "Libertycap" to 4297L)

    /** [fine]'s tiles at z12 and [coarse]'s below it: a copy whose layer is thinned otherwise at each zoom. */
    private fun thinned(fine: List<Triple<String, Double, Double>>, coarse: List<Triple<String, Double, Double>>, eles: Map<String, Long> = heights) =
        tiles(fine, eles = eles).filterKeys { it.first == 12 } + tiles(coarse, eles = eles).filterKeys { it.first < 12 }

    /** The names over a map with [fine] at z12 and [coarse] below it, z12 to z10 read: [HorizonData.readPeaks]' own place for the rule. */
    private fun inBands(fine: List<Triple<String, Double, Double>>, coarse: List<Triple<String, Double, Double>>, eles: Map<String, Long> = heights): List<String> =
        read(listOf(mapSource("map", 14, thinned(fine, coarse, eles))), 60_000.0, 10).found.map { it.name }.sorted()

    /** The same with [coarse] in the map viewed earlier, at z10 and z9: [HorizonData.coarserFromCache]'s place. */
    private fun inCache(fine: List<Triple<String, Double, Double>>, coarse: List<Triple<String, Double, Double>>, eles: Map<String, Long> = heights): List<String> {
        val t = tiles(coarse, eles = eles)
        val cache = { z: Int, x: Int, y: Int -> if (z <= 10) t[Triple(z, x, y)] else null }
        val first = HorizonData.readPeaks(HorizonData.withCache(door(listOf(mapSource("map", 14, tiles(fine, eles = eles)))), cache), lat, lon, 10_000.0, 12)
        return HorizonData.coarserFromCache(first, cache, lat, lon, 10_000.0, 12).found.map { it.name }.sorted()
    }

    /** The tile holding Point Success names Mount Rainier alone; Liberty Cap, 2 km from it and 5 m lower, is in the tile to the north. */
    private val fine = listOf(withPeaks[1], cap)

    @Test
    fun aSummitTheFinerTileLeavesOutComesFromTheCoarserZoom() {
        assertEquals(tileOf(success.second, success.third, 12), tileOf(fine[0].second, fine[0].third, 12))
        assertEquals(listOf("Liberty Cap", "Mount Rainier", "Point Success"), inBands(fine, fine + success))
        assertEquals(listOf("Liberty Cap", "Mount Rainier", "Point Success"), inBands(fine, listOf(fine[0].copy(first = "Mt. Rainier"), cap.copy(first = "Libertycap"), success)), "the other spelling once")
    }

    @Test
    fun aSummitTheFinerTileLeavesOutComesFromTheMapViewedEarlier() {
        assertEquals(listOf("Liberty Cap", "Mount Rainier", "Point Success"), inCache(fine, fine + success))
        assertEquals(listOf("Liberty Cap", "Mount Rainier", "Point Success"), inCache(fine, listOf(fine[0].copy(first = "Mt. Rainier"), cap.copy(first = "Libertycap"), success)), "the other spelling once")
    }

    @Test
    fun aFinerViewedTileHidesOnlyWhereItNamesNone() {
        // Nothing but viewed tiles: z10 names the one and z9 both; then a z10 with no peak over them, which says there is none.
        fun names(z10: List<Triple<String, Double, Double>>): List<String> {
            val t = tiles(z10, eles = heights).filterKeys { it.first == 10 } + tiles(listOf(cap, success), eles = heights).filterKeys { it.first == 9 }
            val cache = { z: Int, x: Int, y: Int -> t[Triple(z, x, y)] }
            return HorizonData.coarserFromCache(HorizonData.readPeaks({ _, _, _ -> emptyList() }, lat, lon, 10_000.0, 12), cache, lat, lon, 10_000.0, 12).found.map { it.name }.sorted()
        }
        assertEquals(listOf("Liberty Cap", "Point Success"), names(listOf(cap)))
        assertEquals(emptyList(), names(emptyList()))
    }

    @Test
    fun aFinerViewedTileWhoseOnlyPeakLiesPastTheRangeHidesNothing() {
        // The z10 tile of the summit names one peak, 1 km past the range: it does name peaks, so z9's summit still shows.
        val rangeM = 7_000.0
        val past = Triple("Past", 46.8720, -121.7400)
        assertEquals(tileOf(success.second, success.third, 10), tileOf(past.second, past.third, 10))
        assertTrue(io.github.jasondorjeshort.dystopo.gpx.TrackStats.distanceM(lat, lon, past.second, past.third) > rangeM)
        val t = tiles(listOf(past)).filterKeys { it.first == 10 } + tiles(listOf(success)).filterKeys { it.first == 9 }
        val cache = { z: Int, x: Int, y: Int -> t[Triple(z, x, y)] }
        assertEquals(listOf("Point Success"), HorizonData.coarserFromCache(HorizonData.readPeaks({ _, _, _ -> emptyList() }, lat, lon, rangeM, 12), cache, lat, lon, rangeM, 12).found.map { it.name })
    }

    @Test
    fun twoNamesOfOneHeightAreOneSummitALittleFartherApart() {
        // Columbia Crest and Mount Rainier are one top, 232 m apart in the tiles and both 4392 m: a copy with the one name and a
        // copy with the other give it once. A neighbour there of another height is its own.
        val rainier = Triple("Mount Rainier", 46.8529, -121.7603)
        val crest = Triple("Columbia Crest", 46.8529, -121.75725)
        for (names in listOf(::inBands, ::inCache)) {
            assertEquals(listOf("Mount Rainier"), names(listOf(rainier), listOf(crest), mapOf("Mount Rainier" to 4392, "Columbia Crest" to 4392)))
            assertEquals(listOf("Columbia Crest", "Mount Rainier"), names(listOf(rainier), listOf(crest), mapOf("Mount Rainier" to 4392, "Columbia Crest" to 4300)))
        }
    }

    @Test
    fun aSummitBesideAnotherStaysWhereTheCoarserTileNamesBoth() {
        // 190 m apart and of one height; z12 leaves the western one out. Another spelling of the eastern one alone is no second summit.
        val east = Triple("East Top", 46.8100, -121.7400)
        val west = Triple("West Top", 46.8100, -121.7425)
        for (names in listOf(::inBands, ::inCache)) {
            assertEquals(listOf("East Top", "West Top"), names(listOf(east), listOf(east, west), emptyMap()))
            assertEquals(listOf("East Top"), names(listOf(east), listOf(east.copy(first = "E. Top")), emptyMap()))
        }
    }
}
