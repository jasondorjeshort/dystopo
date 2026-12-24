package io.github.jasondorjeshort.dystopo.app.online

import io.github.jasondorjeshort.dystopo.app.HeldTiles
import io.github.jasondorjeshort.dystopo.app.PackSet
import io.github.jasondorjeshort.dystopo.app.about.AppCredits
import io.github.jasondorjeshort.dystopo.app.beenthere.BeenThereStore
import io.github.jasondorjeshort.dystopo.app.beenthere.BeenThereStore.Entry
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
import io.github.jasondorjeshort.dystopo.routing.WaterAlong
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

    private fun holding(name: String, kind: Holdings.Kind, copy: String, top: Int, dateMs: Long = 1, box: PackBounds = this.box, gone: (dem: Boolean, z: Int, x: Int, y: Int) -> Boolean = { _, _, _, _ -> false }): Holdings.Holding {
        val has = { dem: Boolean, z: Int, x: Int, y: Int -> !gone(dem, z, x, y) && z in 8..top && PackPrecedence.contains(PackCoverage(name, 0, 99, box), z, x, y, Holdings.Role.VECTOR.zooms) }
        val id = if (kind == Holdings.Kind.MAP) "map:$name" else "area:$name"
        return Holdings.Holding(
            name, kind, Holdings.Stored(8, top, box), Holdings.Stored(8, top, box), VectorProfile.OPENMAPTILES, dateMs = dateMs, id = id,
            cells = if (kind == Holdings.Kind.MAP) null else { role, z, x, y -> has(role == Holdings.Role.DEM, z, x, y) },
            parts = { key ->
                var t = BlockTiles()
                BlockTiles.forEach(key, minOf(top, key.holds)) { z, x, y -> if (has(key.layer == BlockLayer.ELEVATION, z, x, y)) t = t.plus(BlockTiles.index(key, z, x, y)) }
                val c = if (kind == Holdings.Kind.MAP) copy else "$copy/${key.layer.route}@v1"
                listOf(HeldPart(BlockCopy(c, name, t.depth(key), 1, fetchedAtMs = dateMs), t, setOf(id)))
            },
        )
    }

    private fun area(top: Int = 14, dateMs: Long = 1, box: PackBounds = this.box, gone: (Boolean, Int, Int, Int) -> Boolean = { _, _, _, _ -> false }) =
        holding("area", Holdings.Kind.AREA, "sources", top, dateMs, box, gone)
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

    /** The water along [along] over [d], [maps] the offline maps in it. */
    private fun water(d: HeldTiles, maps: List<Holdings.Holding> = emptyList(), along: List<RoutePoint> = route, copies: MutableSet<String> = LinkedHashSet()) = WaterAlong.findHeld(
        along,
        AreaReaders.water(d, { z, _, _ -> maps.mapNotNull { it.vector }.filter { z in it.minZoom..it.maxZoom }.mapNotNull { it.bounds } }, { t -> maps.first { "map:${it.name}" == t.copy.substringBeforeLast('@') }.vector!!.bounds }) { copies += it.copy },
        14,
    )

    // ---- the readers ----

    @Test
    fun waterNamesHeightsAndSummitsAreFoundInAnAreaWithNoMap() {
        for (top in listOf(14, 13)) { // Full and Medium detail, and Less, whose map stops at z13
            val d = door(areas = listOf(area(top)))
            val copies = LinkedHashSet<String>()
            val w = water(d, copies = copies)
            assertEquals(listOf("Test Creek"), w.items.map { it.name }, "z$top")
            assertEquals(top to emptyList(), w.stats.zoom to w.unread)
            assertEquals(setOf("sources/osm@v1"), copies)
            assertEquals("Test Camp", PlaceName.nearest(reader(d), lat, lon - 0.004)?.name, "z$top")
            assertEquals("Test Peak", PlaceName.nearest(reader(d), lat, lon + 0.004)?.name, "z$top")
            assertEquals(listOf("Test Peak" to 3000.0), KnownHeights.read(reader(d), lat, lon + 0.004, null).candidates.map { it.name to it.eleM }, "z$top")
            assertEquals(listOf("Test Peak"), BeenThere.peaksAlong(reader(d), listOf(route.map { BeenThere.Fix(it.lat, it.lon) })).map { it.name }, "z$top")
        }
    }

    @Test
    fun withAMapTheReadersGiveTheMaps() {
        val d = door(maps = listOf(map()))
        val copies = LinkedHashSet<String>()
        val w = water(d, listOf(map()), copies = copies)
        assertEquals(listOf("Test Creek"), w.items.map { it.name })
        assertEquals(14 to setOf("map:rainier@1"), w.stats.zoom to copies)
        assertEquals("Map Peak", PlaceName.nearest(reader(d), lat, lon + 0.004)?.name)
        assertEquals("Map Peak", PlaceName.nearest(reader(door(maps = listOf(map(2)), areas = listOf(area()))), lat, lon + 0.004)?.name, "the newer map is what the map draws")
        assertEquals("Test Peak", PlaceName.nearest(reader(door(maps = listOf(map()), areas = listOf(area(dateMs = 2)))), lat, lon + 0.004)?.name, "the newer area is")
        // A map that stops at a wider zoom is not cut: it is read at its own.
        val (z, x, y) = tile(14)
        assertNull(AreaReaders.vector(door(maps = listOf(holding("low", Holdings.Kind.MAP, "map:low@1", 12))), z, x, y, { _, _, _ -> error("cut") }))
    }

    @Test
    fun whereNothingIsHeldThereIsNoAnswerNotNoWater() {
        val w = water(door())
        assertTrue(w.items.isEmpty() && w.unread.size == 1 && w.unread[0].second - w.unread[0].first > 600, "${w.unread}")
        assertNull(reader(door())(14, tile(14).second, tile(14).third), "the world overview answers no reader")
        val (z, x, y) = tile(14)
        assertNotNull(reader(door(browsed = setOf(Triple(z, x, y)), sourceSet = true))(z, x, y), "a tile kept from browsing does")
    }

    /** A route from a map that stops at a wider zoom onto a finer area: the map's stretch is read at the map's zoom. */
    @Test
    fun aStretchOnlyAWiderMapHoldsKeepsItsWater() {
        val far = listOf(RoutePoint(lat, lon - 0.004), RoutePoint(lat, -121.62))
        val fine = area(box = PackBounds(-121.70, 46.6, -121.5, 47.0)) // the creek lies west of it
        for (top in listOf(13, 12)) {
            val low = holding("low", Holdings.Kind.MAP, "map:low@1", top)
            val copies = LinkedHashSet<String>()
            val w = water(door(maps = listOf(low), areas = listOf(fine)), listOf(low), far, copies)
            assertEquals(listOf("Test Creek"), w.items.map { it.name }, "z$top")
            assertEquals(setOf("map:low@1", "sources/osm@v1"), copies)
            assertEquals(top == 12, w.unread.isNotEmpty(), "z$top: ${w.unread}") // public z12 tiles have no streams
        }
        assertTrue(water(door(areas = listOf(fine)), along = far).let { it.items.isEmpty() && it.unread.single().first == 0.0 }, "with the area alone the rest is not dry but unknown")
    }

    @Test
    fun beyondAMapsEdgeNobodyKnows() {
        val cut = holding("cut", Holdings.Kind.MAP, "map:cut@1", 14, box = PackBounds(-122.0, 46.6, lon + 0.001, 47.0)) // the edge lies inside the route's tile
        val w = water(door(maps = listOf(cut)), listOf(cut))
        assertEquals(listOf("Test Creek"), w.items.map { it.name })
        val (a, b) = w.unread.single()
        assertTrue(b - a in 180.0..280.0, "$a to $b")
        // A map whose archive has no tile there has nothing there: held, and dry.
        val empty = water(door(), listOf(map()))
        assertTrue(empty.items.isEmpty() && empty.unread.isEmpty(), "${empty.unread}")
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

    /** [GroundMemo] with its worker's work run by hand, so that what is shown while it runs is seen. */
    private inner class Memo {
        var state = 0
        var ground = 0
        var now = 0L
        var made = 0
        val work = ArrayDeque<Runnable>()
        val memo = GroundMemo<String, Int>(2, { work += it }, { state }, { ground }, settleMs = 2_000, clock = { now }) { ++made }
        fun run() { while (work.isNotEmpty()) work.removeFirst().run() }
        fun shown() = memo.shown("a").let { if (it.isDone) it.get() else null }
    }

    @Test
    fun aResultIsMadeAgainOnlyWhenItsOwnGroundChanged() = with(Memo()) {
        assertNull(shown())
        run()
        assertEquals(1, shown())
        state++ // a tile landed elsewhere
        now += 5_000
        shown()
        run()
        assertEquals(1 to 1, shown() to made)
        state++ // and one under it
        ground++
        now += 5_000
        shown()
        run()
        assertEquals(2 to 2, shown() to made)
        assertSame(memo.shown("a"), memo.shown("a"))
        assertTrue(work.isEmpty())
    }

    /** A download moves the state with every tile: the card keeps its answer while the ground is looked at, and until another is made. */
    @Test
    fun theAnswerShownStandsUntilAnotherIsMade() = with(Memo()) {
        shown()
        run()
        repeat(20) {
            state++
            now += 700
            assertEquals(1, shown(), "never back to working")
            if (it % 3 == 0) run()
        }
        run()
        assertEquals(1, made)
        state++
        ground++
        now += 5_000
        assertEquals(1, shown())
        val fresh = memo.fresh("a")
        assertFalse(fresh.isDone, "who waits waits for the ground of now")
        run()
        assertEquals(2 to 2, fresh.get() to shown())
    }

    @Test
    fun anAnswerThatFailedIsMadeAgain() {
        var state = 0
        val memo = GroundMemo<String, Int>(2, { it.run() }, { state }, { 0 }, settleMs = 0) { check(state > 0); 7 }
        assertTrue(runCatching { memo.shown("a").get() }.isFailure)
        state++
        assertEquals(7, memo.fresh("a").get())
    }

    // ---- the credit ----

    private fun look(d: HeldTiles, zoom: Double = 14.0) = ViewCopies.of(d, PackBounds(lon - 0.01, lat - 0.01, lon + 0.01, lat + 0.01), zoom) { _, _, _ -> listOf("3dep") }

    /** What `OnlineService.credits` goes by: [v] the last look, the camera at rest on it unless [at] says otherwise. */
    private fun drawn(v: ViewCopies?, dem: Long = 0, osm: Long = 0, areas: Boolean = false, browsed: Boolean = false, server: String? = null, at: PackBounds? = v?.box) =
        OnlineService.Companion.Drawn(server, null, null, dem, osm, areas, browsed, v, at)

    /** The credit line of `OnlineService.credits` over [now]. */
    private fun line(now: OnlineService.Companion.Drawn, all: Boolean = false) = AppCredits.compose(PackSet(emptyList(), null), OnlineService.creditsOf(now, all)).compact
    private fun line(d: HeldTiles, zoom: Double = 14.0, demHits: Long = 0, osmHits: Long = 0) = line(drawn(look(d, zoom), demHits, osmHits, areas = true))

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

    /** T600 draws a tile a map's edge cuts from two copies, and ranks the map higher there: what it draws beside maps is in the credit. */
    @Test
    fun atAMapsEdgeTheCreditHasEveryCopyDrawn() {
        var joined = 0
        for (date in listOf(0L, 2L)) for (zoom in 8..14) {
            val d = door(maps = listOf(holding("small", Holdings.Kind.MAP, "map:small", 14, date, PackBounds(-122.0, 46.6, lon + 0.003, 47.0))), areas = listOf(area()))
            val v = look(d, zoom.toDouble())
            val drawn = ViewCopies.tilesIn(v.box, zoom).mapNotNull { (x, y) -> d.drawn(zoom, x, y) }
            joined += drawn.count { it.over != null }
            val beside = drawn.flatMap { listOfNotNull(it.tile, it.over) }.filter { !it.ofMap }.map { it.copy }.toSet()
            assertTrue(v.osm.containsAll(beside), "z$zoom, map of $date: $beside, credited ${v.osm}")
        }
        assertTrue(joined > 0, "no tile was joined at the edge")
    }

    @Test
    fun aTileOnlyTheNetworkGivesCountsOnceTheSessionDrewAny() {
        val nothing = look(door())
        assertTrue(nothing.osmMissing && nothing.demMissing && nothing.osm.isEmpty(), "$nothing")
        fun kinds(now: OnlineService.Companion.Drawn, all: Boolean = false) = OnlineService.creditsOf(now, all).map { it.role }
        val both = OnlineService.creditsOf(drawn(null, 1, 1)).map { it.role }
        assertEquals(2, both.size)
        assertEquals(both, kinds(drawn(nothing, 3, 5)))
        assertEquals(emptyList(), kinds(drawn(nothing, areas = true)), "an area elsewhere is not in the view's credit")
        assertEquals(both, kinds(drawn(null, areas = true)), "before the first look it is")
        assertEquals(both, kinds(drawn(null, browsed = true, server = "http://host")), "and so are browsed tiles")
        assertEquals(emptyList(), kinds(drawn(null)))
        assertEquals(both, kinds(drawn(look(door(maps = listOf(map()))), areas = true), all = true), "the About screen names every area's")
    }

    /** From a map onto an area: the box is the area's at once, the look at its copies comes later. */
    @Test
    fun theLineNamesOpenStreetMapWhileTheMapIsMovedOntoAnArea() {
        val map = look(door(maps = listOf(map())))
        val there = PackBounds(lon + 0.02, lat, lon + 0.04, lat + 0.01)
        assertEquals("Sources", line(drawn(map, areas = true)))
        for (at in listOf(null, there)) {
            for (now in listOf(drawn(map, areas = true, at = at), drawn(map, browsed = true, server = "http://host", at = at), drawn(map, 0, 4, at = at))) {
                val l = line(now)
                assertTrue("OpenStreetMap" in l, "$at: $l")
            }
            assertEquals("Sources", line(drawn(map, at = at)), "with nothing but maps on the phone")
        }
    }

    @Test
    fun theAboutScreenNamesBrowsedTilesAfterARestartOffline() {
        for (server in listOf("http://host", DirectSources.SERVER)) for (seen in listOf(null, look(door(maps = listOf(map()))))) {
            val l = line(drawn(seen, browsed = true, server = server), all = true)
            assertTrue("OpenStreetMap" in l, "$server: $l")
        }
        assertEquals("Sources", line(drawn(null, server = "http://host"), all = true), "nothing was ever drawn from it")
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
        fun match(held: Boolean, demM: Double) = reached(track, d, held, { _, _ -> demM })
        assertEquals(BeenThereStore.MATCHED to listOf("Test Peak"), match(true, 2990.0))
        assertEquals(BeenThereStore.PARTIAL to emptyList(), match(true, Double.NaN))
        assertEquals(BeenThereStore.OUTSIDE to emptyList(), match(false, 2990.0))
    }

    private fun reached(track: List<List<BeenThere.Fix>>, d: HeldTiles, held: Boolean = true, dem: ElevationSampler = ElevationSampler { _, _ -> 2990.0 }, unfinished: (Int, Int, Int) -> Boolean = { _, _, _ -> false }) =
        BeenThereStore.reachesOf(track, { _, _ -> held }, d, unfinished, reader(d), dem, { 0L }, 0L).let { (s, r) -> s to r.map { it.summit.name } }

    /** Each read decodes an elevation tile: a pass over many tracks on the same ground reads a point in each tile once, not once a track. */
    @Test
    fun aPassReadsTheElevationOfATileOnce() {
        val d = door(areas = listOf(area()))
        val walk = listOf((0..80).map { BeenThere.Fix(lat - 0.05, -121.70 + it * 0.001) }) // no summit near: only the look whether elevation is held
        val tiles = walk[0].map { tile(13, it.lat, it.lon) }.toSet().size
        var reads = 0
        var demM = Double.NaN
        val dem = ElevationSampler { _, _ -> reads++; demM }
        val high = BeenThereStore.ElevationSeen(dem)
        fun status() = BeenThereStore.reachesOf(walk, { _, _ -> true }, d, { _, _, _ -> false }, reader(d), dem, { 0L }, 0L, high).first
        assertEquals(List(2) { BeenThereStore.PARTIAL }, List(2) { status() })
        assertEquals(2, reads, "no elevation is no answer to keep")
        demM = 1_500.0
        assertEquals(List(20) { BeenThereStore.MATCHED }, List(20) { status() })
        assertTrue(tiles >= 2, "$tiles")
        assertEquals(2 + tiles, reads)
    }

    /** Marked `matched`, a track is not looked at again when its area is done: a summit missing now would stay missing. */
    @Test
    fun aTrackOverAHalfDownloadedAreaIsMatchedAgain() {
        // Two fixes 8 km apart: what is missing lies between them, under neither.
        val far = listOf(listOf(BeenThere.Fix(lat, lon + 0.004), BeenThere.Fix(lat, -121.62)))
        val (z, x, y) = tile(14, lo = -121.68)
        assertEquals(BeenThereStore.MATCHED, reached(far, door(areas = listOf(area()))).first)
        assertEquals(BeenThereStore.PARTIAL to listOf("Test Peak"), reached(far, door(areas = listOf(area()))) { az, ax, ay -> az == z && ax == x && ay == y }, "an unfinished area over a part")
        assertEquals(BeenThereStore.PARTIAL, reached(far, door(areas = listOf(area { dem, az, ax, ay -> !dem && az == z && ax == x && ay == y }))).first, "a map tile short")
        assertEquals(BeenThereStore.PARTIAL, reached(far, door(areas = listOf(area { dem, az, ax, ay -> dem && az == 13 && ax == x / 2 && ay == y / 2 }))).first, "an elevation tile short")
        assertEquals(BeenThereStore.PARTIAL, reached(far, door(areas = listOf(area(13)))).first, "peaks are read at z14")
        val apart = far[0].map { listOf(it) } // a pause between them: that ground was not walked
        assertEquals(BeenThereStore.MATCHED, reached(apart, door(areas = listOf(area())), unfinished = { az, ax, ay -> az == z && ax == x && ay == y }).first)
    }
}
