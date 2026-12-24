package io.github.jasondorjeshort.dystopo.app.online

import io.github.jasondorjeshort.dystopo.app.HeldTiles
import io.github.jasondorjeshort.dystopo.app.PackSet
import io.github.jasondorjeshort.dystopo.app.about.AppCredits
import io.github.jasondorjeshort.dystopo.app.beenthere.BeenThereStore
import io.github.jasondorjeshort.dystopo.app.beenthere.BeenThereStore.Entry
import io.github.jasondorjeshort.dystopo.app.routing.RouteWater
import io.github.jasondorjeshort.dystopo.areas.BlockCopy
import io.github.jasondorjeshort.dystopo.areas.BlockLayer
import io.github.jasondorjeshort.dystopo.areas.BlockTiles
import io.github.jasondorjeshort.dystopo.areas.MapSchema
import io.github.jasondorjeshort.dystopo.geo.WebMercator
import io.github.jasondorjeshort.dystopo.model.RoutePoint
import io.github.jasondorjeshort.dystopo.mvt.Feature
import io.github.jasondorjeshort.dystopo.mvt.Geometry
import io.github.jasondorjeshort.dystopo.mvt.Layer
import io.github.jasondorjeshort.dystopo.mvt.TilePoint
import io.github.jasondorjeshort.dystopo.mvt.Value
import io.github.jasondorjeshort.dystopo.mvt.VectorTile
import io.github.jasondorjeshort.dystopo.packs.HeldPart
import io.github.jasondorjeshort.dystopo.packs.Holdings
import io.github.jasondorjeshort.dystopo.packs.PackBounds
import io.github.jasondorjeshort.dystopo.packs.PackCoverage
import io.github.jasondorjeshort.dystopo.packs.PackPrecedence
import io.github.jasondorjeshort.dystopo.packs.VectorProfile
import io.github.jasondorjeshort.dystopo.pmtiles.MiniJson
import io.github.jasondorjeshort.dystopo.readout.KnownHeights
import io.github.jasondorjeshort.dystopo.routing.BeenThere
import io.github.jasondorjeshort.dystopo.routing.ElevationSampler
import io.github.jasondorjeshort.dystopo.routing.PlaceName
import java.util.concurrent.Executors
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * T567: the features that look something up in the map's tiles read a downloaded area with no offline map, and the credit names
 * whom the tiles drawn are from. Rainier's ground (a public place in `areas.json`); the tiles' features are made up here.
 */
class AreaReadersTest {
    private val box = PackBounds(-122.0, 46.6, -121.5, 47.0)
    private val lat = 46.85
    private val lon = -121.76
    private val route = listOf(RoutePoint(lat, lon - 0.004), RoutePoint(lat, lon + 0.004))

    /** The tile z/x/y with a stream across [route] at [lon], a named place at its west end and a summit with a height at its east end. */
    private fun made(z: Int, x: Int, y: Int, peak: String = "Test Peak"): ByteArray {
        fun at(la: Double, lo: Double) = TilePoint(((WebMercator.lonToX(lo, z) - x) * 4096).roundToInt(), ((WebMercator.latToY(la, z) - y) * 4096).roundToInt())
        fun text(vararg p: Pair<String, String>) = p.associate { (k, v) -> k to Value.StringValue(v) as Value }
        return VectorTile(listOf(
            Layer("waterway", listOf(Feature(1, text("class" to "stream", "name" to "Test Creek"), Geometry.Lines(listOf(listOf(at(lat - 0.002, lon), at(lat + 0.002, lon))))))),
            Layer("place", listOf(Feature(2, text("class" to "hamlet", "name" to "Test Camp"), Geometry.Points(listOf(at(lat, lon - 0.004)))))),
            Layer("mountain_peak", listOf(Feature(3, text("class" to "peak", "name" to peak) + ("ele" to Value.IntValue(3000)), Geometry.Points(listOf(at(lat, lon + 0.004)))))),
        )).encode()
    }

    private fun holding(name: String, kind: Holdings.Kind, copy: String, top: Int, dateMs: Long = 1): Holdings.Holding {
        val has = { z: Int, x: Int, y: Int -> z in 8..top && PackPrecedence.contains(PackCoverage(name, 0, 99, box), z, x, y, Holdings.Role.VECTOR.zooms) }
        val id = if (kind == Holdings.Kind.MAP) "map:$name" else "area:$name"
        return Holdings.Holding(
            name, kind, Holdings.Stored(8, top, box), Holdings.Stored(8, top, box), VectorProfile.OPENMAPTILES, dateMs = dateMs, id = id,
            cells = if (kind == Holdings.Kind.MAP) null else { _, z, x, y -> has(z, x, y) },
            parts = { key ->
                var t = BlockTiles()
                BlockTiles.forEach(key, minOf(top, key.holds)) { z, x, y -> if (has(z, x, y)) t = t.plus(BlockTiles.index(key, z, x, y)) }
                val c = if (kind == Holdings.Kind.MAP) copy else "$copy/${key.layer.route}@v1"
                listOf(HeldPart(BlockCopy(c, name, t.depth(key), 1, fetchedAtMs = dateMs), t, setOf(id)))
            },
        )
    }

    private fun area(top: Int = 14, dateMs: Long = 1) = holding("area", Holdings.Kind.AREA, "sources", top, dateMs)
    private fun map(dateMs: Long = 1) = holding("rainier", Holdings.Kind.MAP, "map:rainier@1", 14, dateMs)
    private val overview = Holdings.Holding("world", Holdings.Kind.OVERVIEW, Holdings.Stored(0, 5, PackBounds(-180.0, -85.0, 180.0, 85.0)), null, VectorProfile.OUTDOORS, id = "map:world")

    private fun door(maps: List<Holdings.Holding> = emptyList(), areas: List<Holdings.Holding> = emptyList(), browsed: Set<Triple<Int, Int, Int>> = emptySet(), sourceSet: Boolean = false) = HeldTiles(
        maps + overview, { areas },
        { Holdings.Holding("cache", Holdings.Kind.CACHE, Holdings.Stored(0, 14), Holdings.Stored(0, 14), VectorProfile.OPENMAPTILES, cells = { _, z, x, y -> Triple(z, x, y) in browsed }).takeIf { browsed.isNotEmpty() } },
        { _, p -> p.substringBefore('.').split('/').map { it.toInt() }.let { (z, x, y) -> made(z, x, y) } }, sourceSet,
        readCopy = { _, z, x, y, _ -> made(z, x, y) },
        readMap = { copy, _, z, x, y -> if (copy == "map:world") null else made(z, x, y, "Map Peak") }, schemaOf = { _, _, _, _ -> MapSchema.PUBLIC },
    )

    private fun tile(z: Int, la: Double = lat, lo: Double = lon) = Triple(z, floor(WebMercator.lonToX(lo, z)).toInt(), floor(WebMercator.latToY(la, z)).toInt())

    private fun reader(d: HeldTiles) = { z: Int, x: Int, y: Int ->
        AreaReaders.vector(d, z, x, y, { cz, cx, cy -> WiderZoom { az, ax, ay -> d.read(Holdings.Role.VECTOR, az, ax, ay, HeldTiles.HERE)?.bytes }.vector(cz, cx, cy)?.bytes })
    }

    private fun water(d: HeldTiles, mapZoom: Int?, area: Boolean) = RouteWater.find(route, mapZoom, area) { z, x, y, used ->
        AreaReaders.vector(d, z, x, y, { cz, cx, cy -> WiderZoom { az, ax, ay -> d.read(Holdings.Role.VECTOR, az, ax, ay, HeldTiles.HERE)?.bytes }.vector(cz, cx, cy)?.bytes }, used)
    }

    // ---- the readers ----

    @Test
    fun waterNamesHeightsAndSummitsAreFoundInAnAreaWithNoMap() {
        for (top in listOf(14, 13)) { // Full and Medium detail, and Less, whose map stops at z13
            val d = door(areas = listOf(area(top)))
            val w = water(d, null, area = true)
            assertEquals(listOf("Test Creek"), w.water!!.items.map { it.name }, "z$top")
            assertEquals(14, w.zoom)
            assertEquals(listOf("sources/osm@v1"), w.copies)
            assertEquals("Test Camp", PlaceName.nearest(reader(d), lat, lon - 0.004)?.name, "z$top")
            assertEquals("Test Peak", PlaceName.nearest(reader(d), lat, lon + 0.004)?.name, "z$top")
            assertEquals(listOf("Test Peak" to 3000.0), KnownHeights.read(reader(d), lat, lon + 0.004, null).candidates.map { it.name to it.eleM }, "z$top")
            assertEquals(listOf("Test Peak"), BeenThere.peaksAlong(reader(d), listOf(route.map { BeenThere.Fix(it.lat, it.lon) })).map { it.name }, "z$top")
        }
    }

    @Test
    fun withAMapTheReadersGiveTheMaps() {
        val d = door(maps = listOf(map()))
        val w = water(d, 14, area = false)
        assertEquals(listOf("Test Creek"), w.water!!.items.map { it.name })
        assertEquals(14 to listOf("map:rainier@1"), w.zoom to w.copies)
        assertEquals("Map Peak", PlaceName.nearest(reader(d), lat, lon + 0.004)?.name)
        assertEquals("Map Peak", PlaceName.nearest(reader(door(maps = listOf(map(2)), areas = listOf(area()))), lat, lon + 0.004)?.name, "the newer map is what the map draws")
        assertEquals("Test Peak", PlaceName.nearest(reader(door(maps = listOf(map()), areas = listOf(area(dateMs = 2)))), lat, lon + 0.004)?.name, "the newer area is")
        // A map that stops at a wider zoom is not cut: it is read at its own.
        val (z, x, y) = tile(14)
        assertNull(AreaReaders.vector(door(maps = listOf(holding("low", Holdings.Kind.MAP, "map:low@1", 12))), z, x, y, { _, _, _ -> error("cut") }))
    }

    @Test
    fun whereNothingIsHeldThereIsNoAnswerNotNoWater() {
        val w = water(door(), null, area = false)
        assertNull(w.water)
        assertNull(w.zoom)
        assertNull(reader(door())(14, tile(14).second, tile(14).third), "the world overview answers no reader")
        val (z, x, y) = tile(14)
        assertNotNull(reader(door(browsed = setOf(Triple(z, x, y)), sourceSet = true))(z, x, y), "a tile kept from browsing does")
    }

    // ---- what a result is kept under ----

    @Test
    fun theBlocksUnderALineLeaveNoGap() {
        val long = listOf(46.7 to -121.9, 46.95 to -121.55) // one straight leg over many tiles
        val keys = AreaReaders.under(long, BlockLayer.ELEVATION)
        for (k in 0..1000) {
            val la = 46.7 + 0.25 * k / 1000
            val x = WebMercator.lonToX(-121.9, 13) + (WebMercator.lonToX(-121.55, 13) - WebMercator.lonToX(-121.9, 13)) * k / 1000
            val y = WebMercator.latToY(46.7, 13) + (WebMercator.latToY(46.95, 13) - WebMercator.latToY(46.7, 13)) * k / 1000
            assertTrue(keys.any { it.x == floor(x).toInt() && it.y == floor(y).toInt() }, "$la")
        }
        assertTrue(keys.all { it.z == 13 })
        assertEquals(1, AreaReaders.under(listOf(lat to lon), BlockLayer.MAP).size)
    }

    @Test
    fun aResultIsMadeAgainOnlyWhenItsOwnGroundChanged() {
        val worker = Executors.newSingleThreadExecutor()
        try {
            var state = 0
            var ground = 0
            var now = 0L
            var made = 0
            val memo = GroundMemo<String, Int>(2, worker, { state }, { ground }, settleMs = 2_000, clock = { now }) { ++made }
            assertEquals(1, memo.start("a").get())
            state++ // a tile landed elsewhere
            now += 5_000
            assertEquals(1, memo.start("a").get())
            state++ // and one under it
            ground++
            val settled = memo.start("a")
            assertEquals(1, settled.get(), "asked again at once the answer stands: a running download would leave no card settled")
            now += 5_000
            assertEquals(2, memo.start("a").get())
            assertSame(memo.start("a"), memo.start("a"))
            assertEquals(2, made)
        } finally {
            worker.shutdownNow()
        }
    }

    // ---- the credit ----

    private fun look(d: HeldTiles, zoom: Double = 14.0) = ViewCopies.of(d, PackBounds(lon - 0.01, lat - 0.01, lon + 0.01, lat + 0.01), zoom) { _, _, _ -> listOf("3dep") }

    /** The credit line over [d], as `OnlineService.credits` and the line compose it. */
    private fun line(d: HeldTiles, zoom: Double = 14.0, demHits: Long = 0, osmHits: Long = 0): String {
        val v = look(d, zoom)
        val (dem, osm) = OnlineService.drawnBesideMaps(v, demHits, osmHits, areas = true, all = false, onlyMaps = false)
        return AppCredits.compose(PackSet(emptyList(), null), OnlineService.creditsFor("this phone", v.demIds, dem, osm, null)).compact
    }

    @Test
    fun theLineNamesOpenStreetMapOverADownloadedAreaWithNoSourceSet() {
        val v = look(door(areas = listOf(area())))
        assertEquals(setOf("sources/osm@v1") to setOf("sources/dem@v1"), v.osm to v.dem)
        val l = line(door(areas = listOf(area())))
        assertTrue("OpenStreetMap" in l, l)
        assertTrue("Elevation: USGS" in l, l)
        val past = line(door(areas = listOf(area(13))), zoom = 16.0) // cut from the area's wider tiles
        assertTrue("OpenStreetMap" in past, past)
    }

    @Test
    fun theLineNamesOpenStreetMapOverBrowsedTilesOfflineAndNotWhereMapsDrawAll() {
        val seen = (0..14).flatMap { z -> listOf(-1, 0, 1).flatMap { dx -> listOf(-1, 0, 1).map { dy -> tile(z).let { (tz, x, y) -> Triple(tz, x + dx, y + dy) } } } }.toSet()
        val browsed = line(door(browsed = seen, sourceSet = true)) // no hit counted: the process started offline
        assertTrue("OpenStreetMap" in browsed, browsed)
        assertEquals("Sources", line(door(maps = listOf(map())), osmHits = 9, demHits = 9), "a map's own credit names it")
        val beside = look(door(maps = listOf(map()), areas = listOf(area(dateMs = 2))))
        assertTrue(beside.osmBesideMaps, "$beside")
    }

    @Test
    fun aTileOnlyTheNetworkGivesCountsOnceTheSessionDrewAny() {
        val nothing = look(door())
        assertTrue(nothing.osmMissing && nothing.demMissing && nothing.osm.isEmpty(), "$nothing")
        fun drawn(v: ViewCopies?, dem: Long, osm: Long, areas: Boolean = false, all: Boolean = false, onlyMaps: Boolean = false) = OnlineService.drawnBesideMaps(v, dem, osm, areas, all, onlyMaps)
        assertEquals(3L to 5L, drawn(nothing, 3, 5))
        assertEquals(0L to 0L, drawn(nothing, 0, 0, areas = true), "an area elsewhere is not in the view's credit")
        assertEquals(1L to 1L, drawn(null, 0, 0, areas = true), "before the first look it is")
        assertEquals(0L to 0L, drawn(null, 3, 5, onlyMaps = true))
        assertEquals(1L to 1L, drawn(look(door(maps = listOf(map()))), 0, 0, areas = true, all = true), "the About screen names every area's")
    }

    // ---- the summits reached ----

    private fun reach(name: String, la: Double = lat, lo: Double = lon, distanceM: Double = 10.0) =
        BeenThere.Reach(BeenThere.Summit(BeenThere.key(name, la, lo), name, "peak", la, lo, 3000.0, "tag"), 1_000L, "2026-07-14", distanceM, 2995.0)

    private fun entry(status: String, vararg r: BeenThere.Reach, sig: String = "t:1:9", maps: String? = "m", areas: String? = "a") = Entry(sig, status, 0L, r.toList(), maps, areas)

    @Test
    fun everyTrackIsMatchedOnceMoreAndThenOnlyWhereSomethingChanged() {
        // An entry as the release before wrote it: no word of what it was matched against.
        val old = Entry.fromJson(entry(BeenThereStore.MATCHED, reach("A"), maps = null, areas = null).json() - "maps" - "areas")
        assertEquals(listOf("A"), old.reaches.map { it.summit.name })
        fun out(e: Entry?, sig: String = "t:1:9", maps: String = "m", areas: String = "a") = BeenThereStore.outOfDate(e, sig, maps, areas)
        assertTrue(out(old))
        val again = Entry.fromJson(MiniJson.parseObject(MiniJson.encode(entry(BeenThereStore.MATCHED, reach("A")).json()))) // as a killed app finds it
        assertFalse(out(again))
        assertTrue(out(null))
        assertTrue(out(again, sig = "t:2:9"))
        assertTrue(out(again, maps = "m2"))
        assertFalse(out(again, areas = "a2"), "a new area changes nothing for a track wholly inside")
        for (s in listOf(BeenThereStore.OUTSIDE, BeenThereStore.PARTIAL)) assertTrue(out(entry(s), areas = "a2"), s)
        assertFalse(out(entry(BeenThereStore.FLIGHT), areas = "a2"))
    }

    @Test
    fun aSummitReachedStaysReachedWhenTheMapThatShowedItIsGone() {
        val had = entry(BeenThereStore.MATCHED, reach("A"), reach("B", lat + 0.01))
        fun kept(now: Entry) = BeenThereStore.keepReached(now, had).reaches.map { it.summit.name }.sorted()
        assertEquals(listOf("A", "B"), kept(entry(BeenThereStore.OUTSIDE)))
        assertEquals(BeenThereStore.OUTSIDE, BeenThereStore.keepReached(entry(BeenThereStore.OUTSIDE), had).status, "and is matched again when the ground comes back")
        assertEquals(listOf("A", "B"), kept(entry(BeenThereStore.MATCHED, reach("A", lat + 0.0002))), "A is a few metres off in the other copy: not twice")
        assertEquals(listOf("A renamed", "B"), kept(entry(BeenThereStore.MATCHED, reach("A renamed"))))
        assertEquals(listOf("A"), kept(entry(BeenThereStore.MATCHED, reach("A"), sig = "t:2:7")), "a track cut or edited is matched as it is now")
        assertEquals(listOf("A", "B"), kept(entry(BeenThereStore.OUTSIDE, sig = "t:2:9")), "a new name on a track takes nothing back")
        assertEquals(emptyList(), kept(entry(BeenThereStore.FLIGHT, sig = "t:2:9")))
    }

    @Test
    fun twoCopiesOfOneSummitCountAsOne() {
        val first = entry(BeenThereStore.MATCHED, reach("A"))
        val other = entry(BeenThereStore.MATCHED, reach("A", lat + 0.0002), reach("C", lat + 0.02), sig = "u:1:9")
        assertNotEquals(first.reaches[0].summit.key, other.reaches[0].summit.key)
        val aligned = BeenThereStore.alignKeys(other, listOf(first))
        val log = BeenThere.log(mapOf("t" to first.reaches, "u" to aligned.reaches))
        assertEquals(mapOf("A" to 2, "C" to 1), log.associate { it.summit.name to it.count })
        assertEquals("u:1:9" to "a", aligned.sig to aligned.areas)
    }

    /** The elevation of a half-downloaded area: the matcher finds nothing yet, so the entry must not call the track done. */
    @Test
    fun aTrackIsDoneOnlyWithItsMapAndItsElevation() {
        val d = door(areas = listOf(area()))
        val track = listOf(route.map { BeenThere.Fix(it.lat, it.lon) })
        fun match(held: Boolean, demM: Double) = BeenThereStore.reachesOf(track, { _, _ -> held }, reader(d), ElevationSampler { _, _ -> demM }, { 0L }, 0L).let { (s, r) -> s to r.map { it.summit.name } }
        assertEquals(BeenThereStore.MATCHED to listOf("Test Peak"), match(true, 2990.0))
        assertEquals(BeenThereStore.PARTIAL to emptyList(), match(true, Double.NaN))
        assertEquals(BeenThereStore.OUTSIDE to emptyList(), match(false, 2990.0))
    }
}
