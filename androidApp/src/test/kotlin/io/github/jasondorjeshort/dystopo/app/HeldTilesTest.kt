package io.github.jasondorjeshort.dystopo.app

import io.github.jasondorjeshort.dystopo.geo.WebMercator
import io.github.jasondorjeshort.dystopo.packs.Holdings
import io.github.jasondorjeshort.dystopo.packs.PackBounds
import io.github.jasondorjeshort.dystopo.areas.BlockCopy
import io.github.jasondorjeshort.dystopo.areas.BlockLayer
import io.github.jasondorjeshort.dystopo.areas.BlockTiles
import io.github.jasondorjeshort.dystopo.areas.MapSchema
import io.github.jasondorjeshort.dystopo.packs.HeldPart
import io.github.jasondorjeshort.dystopo.packs.PackCoverage
import io.github.jasondorjeshort.dystopo.packs.PackPrecedence
import io.github.jasondorjeshort.dystopo.packs.PackRoleZooms
import io.github.jasondorjeshort.dystopo.packs.VectorProfile
import java.io.File
import kotlin.math.floor
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * T356 (ADR 0066 decision 1): what the phone holds, ranked by stored depth, in the tile paths ([HeldTiles]) and in the
 * downloads' skip. A box around Rainier (a public place in `areas.json`); the maps and the area are made up here.
 */
class HeldTilesTest {
    private val box = PackBounds(-122.0, 46.6, -121.5, 47.0)
    private val small = PackBounds(-121.80, 46.80, -121.70, 46.88)
    private val lat = 46.85
    private val lon = -121.76

    private fun tile(z: Int): Triple<Int, Int, Int> =
        Triple(z, floor(WebMercator.lonToX(lon, z)).toInt(), floor(WebMercator.latToY(lat, z)).toInt())

    private fun map(name: String, demMax: Int, b: PackBounds = box, dateMs: Long = 0) = Holdings.Holding(
        name, Holdings.Kind.MAP, Holdings.Stored(0, 14, b), Holdings.Stored(8, demMax, b), VectorProfile.OPENMAPTILES, dateMs = dateMs,
    )

    /** A downloaded area over [b], z10 to [demMax] for elevation (vector to 14): it holds every cell its box touches. */
    private fun area(demMax: Int = 15, b: PackBounds = small, dateMs: Long = 0, name: String = "area"): Holdings.Holding {
        val has = { z: Int, x: Int, y: Int -> z >= 10 && PackPrecedence.overlaps(PackCoverage("a", 0, 99, b), z, x, y, PackRoleZooms.DEM) }
        return Holdings.Holding(
            name, Holdings.Kind.AREA, Holdings.Stored(10, 14, b), Holdings.Stored(10, demMax, b), VectorProfile.OPENMAPTILES, cells = { _, z, x, y -> has(z, x, y) },
            parts = { key ->
                val role = Holdings.Role.of(key.layer)
                var t = BlockTiles()
                BlockTiles.forEach(key, if (role == Holdings.Role.DEM) demMax else 14) { z, x, y -> if (has(z, x, y)) t = t.plus(BlockTiles.index(key, z, x, y)) }
                listOf(HeldPart(BlockCopy("src/${role.layer.route}", "src", t.depth(key), if (role == Holdings.Role.DEM) demMax else 1, fetchedAtMs = dateMs), t, setOf("area:$name")))
            },
        )
    }

    private fun cache(depth: Int, held: Set<Triple<Int, Int, Int>>) = Holdings.Holding(
        "cache", Holdings.Kind.CACHE, Holdings.Stored(0, 14), Holdings.Stored(0, depth), VectorProfile.OPENMAPTILES,
        cells = { _, z, x, y -> Triple(z, x, y) in held },
    )

    private val bytes = byteArrayOf(1, 2, 3)

    private fun held(maps: List<Holdings.Holding>, areas: List<Holdings.Holding>, sourceSet: Boolean, cache: Holdings.Holding? = null, read: (String, String) -> ByteArray? = { _, _ -> bytes }) =
        HeldTiles(maps, { areas }, { cache }, read, sourceSet, readMap = { _, _, _, _, _ -> mapBytes }, schemaOf = { _, _, _, _ -> MapSchema.MIXED })

    private val mapBytes = byteArrayOf(7)

    /** Who answers ahead of the maps. */
    private fun HeldTiles.name(role: Holdings.Role, z: Int, x: Int, y: Int): String? = ahead(role, z, x, y)?.let(::nameOf)

    /** A map 14 deep but for the [holes] in its archive. */
    private fun holedMap(name: String, dateMs: Long, holes: (Int, Int, Int) -> Boolean, b: PackBounds = box) = Holdings.Holding(
        name, Holdings.Kind.MAP, Holdings.Stored(0, 14, b), Holdings.Stored(8, 14, b), VectorProfile.OUTDOORS, dateMs = dateMs,
        parts = { key ->
            var t = BlockTiles()
            BlockTiles.forEach(key, 14) { z, x, y -> if (!holes(z, x, y) && PackPrecedence.contains(PackCoverage(name, 0, 14, b), z, x, y, Holdings.Role.of(key.layer).zooms)) t = t.plus(BlockTiles.index(key, z, x, y)) }
            listOf(HeldPart(BlockCopy("map:$name", name, t.depth(key), if (key.layer == BlockLayer.MAP) 2 else 14, fetchedAtMs = dateMs), t, setOf("map:$name")))
        },
    )

    // ---- the door ----

    private fun HeldTiles.order(role: Holdings.Role, z: Int, x: Int, y: Int) = at(role, z, x, y).map { "${it.how.word} ${it.copy}" }.toList()

    @Test
    fun theDoorGivesThePickThenTheOtherHoldersThenTheBrowsedThenAnAncestor() {
        val (z, x, y) = tile(14)
        val browsed = cache(14, setOf(Triple(z, x, y)))
        // Two maps with an area ranked between them: newer, area, older, all as deep and of one schema for elevation.
        val newer = holedMap("newer", 3, { _, _, _ -> false })
        val older = holedMap("older", 1, { _, _, _ -> false })
        val h = held(listOf(newer, older), listOf(area(demMax = 14, dateMs = 2)), sourceSet = true, cache = browsed)
        assertEquals(listOf("pick map:newer", "holder src/dem", "holder map:older", "browsed cache"), h.order(Holdings.Role.DEM, z, x, y))
        assertContentEquals(mapBytes, h.read(Holdings.Role.DEM, z, x, y)?.bytes)
        // The newer map lacks the tile: the area ranked between the two maps answers, not the older map nor the newer one's ancestor.
        val lacks = held(listOf(holedMap("newer", 3, { tz, _, _ -> tz == 14 }), older), listOf(area(demMax = 14, dateMs = 2)), sourceSet = true, cache = browsed)
        assertEquals(0, lacks.find(Holdings.Role.DEM, z, x, y)?.up)
        assertEquals("src/dem" to 0, lacks.read(Holdings.Role.DEM, z, x, y)?.let { it.copy to it.up })
        // Only the browsed tile here, then only the pick's ancestor.
        val holed = holedMap("newer", 3, { tz, tx, ty -> Triple(tz, tx, ty) == Triple(z, x, y) })
        val b = held(listOf(holed), emptyList(), sourceSet = true, cache = browsed).read(Holdings.Role.VECTOR, z, x, y)
        assertEquals(HeldTile.How.BROWSED to 0, b?.let { it.how to it.up })
        val a = held(listOf(holed), emptyList(), sourceSet = true).read(Holdings.Role.VECTOR, z, x, y)!!
        assertEquals(listOf(HeldTile.How.PICK, 1, z - 1, x shr 1, y shr 1), listOf(a.how, a.up, a.z, a.x, a.y))
        assertNull(held(listOf(holed), emptyList(), sourceSet = true).read(Holdings.Role.VECTOR, z, x, y, HeldTiles.HERE), "the caller goes online before it cuts")
    }

    /** Two areas of one source hold the same copy: `GET /holdings` names the same one of them as serving and as the tile path's. */
    @Test
    fun ofTwoAreasSharingACopyTheLookupsFirstIsNamed() {
        val (z, x, y) = tile(12)
        for (names in listOf(listOf("Lake", "Paradise"), listOf("Paradise", "Lake"))) {
            val areas = names.map { area(name = it) }
            val held = held(emptyList(), areas, sourceSet = false)
            val t = checkNotNull(held.find(Holdings.Role.VECTOR, z, x, y))
            assertEquals(setOf("area:Lake", "area:Paradise"), t.holders)
            assertEquals(Holdings.tile(Holdings.Role.VECTOR, z, x, y, areas, null).serving?.holding?.name, held.nameOf(t))
        }
    }

    @Test
    fun aCopyThatGivesNoBytesIsPassedOver() {
        val (z, x, y) = tile(14)
        val h = held(listOf(holedMap("older", 1, { _, _, _ -> false })), listOf(area(demMax = 14, dateMs = 2)), sourceSet = false) { _, _ -> null }
        assertEquals("src/dem", h.find(Holdings.Role.DEM, z, x, y)?.copy)
        assertEquals("map:older", h.read(Holdings.Role.DEM, z, x, y)?.copy)
    }

    @Test
    fun aClippedTileSaysSoWithItsSchemaAndNamesTheNextWholeOne() {
        val edge = PackBounds(lon - 0.0001, 46.6, -121.5, 47.0)
        val (z, x, y) = tile(12)
        val clipped = holedMap("edge", 9, { _, _, _ -> false }, edge)
        val alone = held(listOf(clipped), emptyList(), sourceSet = true).read(Holdings.Role.VECTOR, z, x, y)!!
        assertEquals(listOf(HeldTile.How.CLIPPED, true, MapSchema.OUTDOORS, 0), listOf(alone.how, alone.clipped, alone.schema, alone.up))
        assertNull(alone.nextWhole)
        // Under an area and a browsed tile: the whole ones first, the clipped one still there for who draws it over them.
        val h = held(listOf(clipped), listOf(area()), sourceSet = true, cache = cache(14, setOf(Triple(z, x, y))))
        val all = h.at(Holdings.Role.VECTOR, z, x, y).toList()
        assertEquals(listOf(HeldTile.How.PICK, HeldTile.How.BROWSED, HeldTile.How.CLIPPED), all.map { it.how })
        assertEquals(listOf(false, false, true), all.map { it.clipped })
        assertEquals(listOf<MapSchema?>(MapSchema.MIXED, MapSchema.MIXED, MapSchema.OUTDOORS), all.map { it.schema })
        assertEquals("cache", all[0].nextWhole?.copy)
        assertNull(all[1].nextWhole)
        assertNull(h.find(Holdings.Role.DEM, z, x, y)?.schema, "elevation has no schema")
    }

    @Test
    fun theOverviewComesAfterEveryWholeTileAndBeforeAMapsClippedOne() {
        val world = Holdings.Holding("world", Holdings.Kind.OVERVIEW, Holdings.Stored(0, 5, PackBounds(-180.0, -85.0, 180.0, 85.0), true), null)
        val (z, x, y) = tile(5)
        val h = held(listOf(world), emptyList(), sourceSet = true, cache = cache(14, setOf(Triple(z, x, y))))
        assertEquals(listOf("browsed cache", "overview overview:world"), h.order(Holdings.Role.VECTOR, z, x, y))
        assertNull(h.find(Holdings.Role.VECTOR, z, x, y)?.nextWhole)
        // At z3 a map holds the part inside its box: the world is drawn; a map that holds the tile whole is ahead of it.
        val (z3, x3, y3) = tile(3)
        assertEquals(listOf("overview overview:world", "clipped map:part"), held(listOf(map("part", 14), world), emptyList(), sourceSet = false).order(Holdings.Role.VECTOR, z3, x3, y3))
        val whole = holedMap("whole", 1, { _, _, _ -> false }, PackBounds(-180.0, -85.06, 180.0, 85.06))
        assertEquals(listOf("pick map:whole", "overview overview:world"), held(listOf(whole, world), emptyList(), sourceSet = false).order(Holdings.Role.VECTOR, z3, x3, y3))
        val (z7, x7, y7) = tile(7)
        assertEquals(HeldTile.How.OVERVIEW to 2, held(listOf(world), emptyList(), sourceSet = true).read(Holdings.Role.VECTOR, z7, x7, y7)?.let { it.how to it.up })
    }

    @Test
    fun theKeyNamesTheBytes() {
        val (z, x, y) = tile(14)
        fun key(b: Byte) = held(emptyList(), listOf(area()), sourceSet = false) { _, _ -> byteArrayOf(b) }.read(Holdings.Role.VECTOR, z, x, y)!!.key
        assertTrue(key(1).startsWith("src/osm/$z/$x/$y~"), key(1))
        assertTrue(key(1) != key(2), "fetched again under a name with no version")
        assertEquals("map:fine/$z/$x/$y", held(listOf(map("fine", 14)), emptyList(), sourceSet = false).read(Holdings.Role.VECTOR, z, x, y)!!.key)
    }

    // ---- the downloads' skip ----

    @Test
    fun theOldSkipTookAMapsOverzoomForAStoredTile() {
        // What AreaDownload.fetchTile and AheadPrefetch.present asked before T356: does any map answer the tile? A map storing
        // elevation to z11 answers z15 by overzoom, so a z15 area inside it skipped its elevation.
        val (z, x, y) = tile(15)
        assertTrue(PackPrecedence.overlaps(PackCoverage("coarse", 8, 11, box), z, x, y, PackRoleZooms.DEM))
    }

    @Test
    fun aZ15AreaInsideAZ11MapFetchesItsElevation() {
        val h = held(listOf(map("coarse", 11)), emptyList(), sourceSet = true)
        val (z, x, y) = tile(15)
        assertFalse(h.mapStores(Holdings.Role.DEM, z, x, y), "a z11 map does not store z15: the download fetches it")
        val (z11, x11, y11) = tile(11)
        assertTrue(h.mapStores(Holdings.Role.DEM, z11, x11, y11), "it stores z11: skipped")
    }

    @Test
    fun aZ15AreaInsideAZ15MapDoesNot() {
        val h = held(listOf(map("fine", 15)), emptyList(), sourceSet = true)
        val (z, x, y) = tile(15)
        assertTrue(h.mapStores(Holdings.Role.DEM, z, x, y))
    }

    @Test
    fun aMapsEdgeTileIsFetched() {
        // A map whose box covers part of the tile only holds part of it: the download fetches the tile.
        val edge = PackBounds(lon - 0.0001, 46.6, -121.5, 47.0)
        val (z, x, y) = tile(12)
        assertFalse(held(listOf(map("edge", 14, edge)), emptyList(), sourceSet = true).mapStores(Holdings.Role.DEM, z, x, y))
    }

    // ---- the tile paths ----

    @Test
    fun aHeldCellAnswersWithNoSourceSet() {
        val reads = ArrayList<String>()
        val h = held(listOf(map("coarse", 11)), listOf(area()), sourceSet = false) { route, path -> reads += "$route/$path"; bytes }
        val (z, x, y) = tile(15)
        assertEquals("area", h.name(Holdings.Role.DEM, z, x, y), "the area stores z15, deeper than the map's z11")
        assertContentEquals(bytes, h.read(Holdings.Role.DEM, z, x, y)?.bytes)
        assertEquals(listOf("dem/$z/$x/$y.png"), reads)
    }

    @Test
    fun anAreaOnlyPhoneDrawsItsCellsWithNoSourceSet() {
        val h = held(emptyList(), listOf(area()), sourceSet = false)
        val (z, x, y) = tile(14)
        assertEquals("area", h.name(Holdings.Role.VECTOR, z, x, y))
        assertEquals("area", h.name(Holdings.Role.DEM, z, x, y))
        assertNotNull(h.read(Holdings.Role.VECTOR, z, x, y))
    }

    @Test
    fun ofAMapAndAnAreaAsDeepTheNewerAnswersBothWaysRound() {
        val (z, x, y) = tile(15)
        val newerMap = held(listOf(map("fine", 15, dateMs = 2)), listOf(area(dateMs = 1)), sourceSet = false)
        assertNull(newerMap.ahead(Holdings.Role.DEM, z, x, y))
        assertEquals("map:fine", newerMap.read(Holdings.Role.DEM, z, x, y)?.copy)
        val newerArea = held(listOf(map("fine", 15, dateMs = 1)), listOf(area(dateMs = 2)), sourceSet = true)
        assertEquals("area", newerArea.name(Holdings.Role.DEM, z, x, y))
        assertEquals("src/dem", newerArea.read(Holdings.Role.DEM, z, x, y)?.copy)
    }

    @Test
    fun pastTheZoomAnAreaHoldsItsWiderTileMakesTheLines() {
        val (z, x, y) = tile(14)
        val h = held(emptyList(), listOf(area(demMax = 12)), sourceSet = false)
        assertNull(h.deeperOver(z, x, y))
        assertTrue(h.makesOver(z, x, y))
        assertFalse(h.makesOver(z, x + 400, y), "nothing held there")
        assertFalse(held(listOf(map("fine", 14)), listOf(area(demMax = 12)), sourceSet = false).makesOver(z, x, y), "the map makes it")
    }

    @Test
    fun anAreaInsideAMapFetchesNoneOfTheWideTilesTheMapClips() {
        val box = PackBounds(lon - 0.1, lat - 0.1, lon + 0.1, lat + 0.1)
        val h = held(listOf(map("fine", 14, box)), emptyList(), sourceSet = true)
        val (z, x, y) = tile(9)
        val inside = PackBounds(lon - 0.02, lat - 0.02, lon + 0.02, lat + 0.02)
        val over = PackBounds(lon - 0.02, lat - 0.02, lon + 0.2, lat + 0.02)
        for (role in Holdings.Role.entries) {
            assertFalse(h.mapStores(role, z, x, y))
            assertTrue(h.mapStores(role, z, x, y, listOf(inside)))
            assertFalse(h.mapStores(role, z, x, y, listOf(over)), "the area leaves the map in the tile")
            assertFalse(h.mapStores(role, z, x, y, listOf(inside, over)), "another area does")
        }
    }

    @Test
    fun anAreasWholeTileAnswersAtAMapsEdge() {
        val edge = PackBounds(lon - 0.0001, 46.6, -121.5, 47.0)
        val (z, x, y) = tile(12)
        val h = held(listOf(map("edge", 14, edge)), listOf(area(dateMs = 0)), sourceSet = true)
        for (role in Holdings.Role.entries) assertEquals("area", h.name(role, z, x, y), "$role")
        assertFalse(h.mapStores(Holdings.Role.VECTOR, z, x, y), "a clipped tile is fetched, map or elevation")
    }

    @Test
    fun outsideTheMapsAnotherCopyThanTheOnlinePathReadsAnswersItself() {
        val (z, x, y) = tile(14)
        fun h(reads: String?) = HeldTiles(emptyList(), { listOf(area()) }, { null }, { _, _ -> bytes }, true, onlineReads = { _, _ -> reads })
        assertNull(h("src/osm").ahead(Holdings.Role.VECTOR, z, x, y), "the same copy: the online path reads and counts it")
        assertEquals("area", h("other/osm").name(Holdings.Role.VECTOR, z, x, y))
        assertEquals("area", h(null).name(Holdings.Role.VECTOR, z, x, y))
    }

    @Test
    fun theMapAnswersAboveTheAreasZooms() {
        val h = held(listOf(map("coarse", 11)), listOf(area()), sourceSet = false)
        val (z, x, y) = tile(9)
        assertNull(h.ahead(Holdings.Role.DEM, z, x, y), "the area holds z10 and deeper only")
    }

    @Test
    fun aCachedTileRanksByItsSourcesStoredDepth() {
        val (z, x, y) = tile(12)
        val c = cache(12, setOf(Triple(z, x, y)))
        assertEquals("cache", held(listOf(map("coarse", 11)), emptyList(), sourceSet = true, cache = c).name(Holdings.Role.DEM, z, x, y))
        assertNull(held(listOf(map("fine", 14)), emptyList(), sourceSet = true, cache = c).ahead(Holdings.Role.DEM, z, x, y))
    }

    @Test
    fun aContourOrShadeTileOverAnAreaIsMadeFromIt() {
        val h = held(listOf(map("coarse", 11)), listOf(area()), sourceSet = true)
        val (z, x, y) = tile(14)
        assertNotNull(h.deeperOver(z, x, y), "contour tile z14 reads DEM z15, which the area holds")
        val (z8, x8, y8) = tile(8)
        assertNull(h.deeperOver(z8, x8, y8))
    }

    @Test
    fun aMissingHeldCellFallsBackToTheMap() {
        val h = held(listOf(map("coarse", 11)), listOf(area()), sourceSet = false) { _, _ -> null }
        val (z, x, y) = tile(15)
        assertEquals("map:coarse" to 4, h.read(Holdings.Role.DEM, z, x, y)?.let { it.copy to it.up })
    }

    // ---- the callers ----

    private val main = File("..", "androidApp/src/main/kotlin/io/github/jasondorjeshort/dystopo/app")

    @Test
    fun bothDownloadsSkipOnlyWhatAMapStores() {
        val download = File(main, "areas/AreaDownload.kt").readText()
        val fetch = download.substring(download.indexOf("private fun fetchTile("), download.indexOf("private fun valid("))
        val inPack = download.substring(download.indexOf("private fun inPack("), download.indexOf("private fun heldTiles(")) // T443b: fetchTile and the walk by cell share it
        assertTrue("inPack(" in fetch && "mapStores(" in inPack && "demFor(" !in fetch + inPack, "AreaDownload.fetchTile skips by what a map stores")
        val ahead = File(main, "areas/AheadPrefetch.kt").readText()
        assertFalse("demFor(" in ahead, "AheadPrefetch skips by what a map stores")
        assertTrue("mapStores(" in ahead)
    }
}
