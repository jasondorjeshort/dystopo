package io.github.jasondorjeshort.dystopo.app

import io.github.jasondorjeshort.dystopo.geo.WebMercator
import io.github.jasondorjeshort.dystopo.packs.Holdings
import io.github.jasondorjeshort.dystopo.packs.PackBounds
import io.github.jasondorjeshort.dystopo.areas.BlockCopy
import io.github.jasondorjeshort.dystopo.areas.BlockLayer
import io.github.jasondorjeshort.dystopo.areas.BlockTiles
import io.github.jasondorjeshort.dystopo.areas.MapSchema
import io.github.jasondorjeshort.dystopo.mvt.Feature
import io.github.jasondorjeshort.dystopo.mvt.Geometry
import io.github.jasondorjeshort.dystopo.mvt.Layer
import io.github.jasondorjeshort.dystopo.mvt.TilePoint
import io.github.jasondorjeshort.dystopo.mvt.Value
import io.github.jasondorjeshort.dystopo.mvt.VectorTile
import io.github.jasondorjeshort.dystopo.packs.HeldBlock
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

    // ---- T638: a copy that only notes "the source has none" ----

    /** The phone with a map, and over it a newer area `src` whose tiles are notes where [noted]; another area `other` of [others] is older. */
    private fun noting(maps: List<Holdings.Holding>, others: List<Holdings.Holding> = emptyList(), cache: Holdings.Holding? = null, browsed: String = "cache", mapHas: Boolean = true, noted: (Int) -> Boolean = { true }): Pair<HeldTiles, () -> Int> {
        var read = 0
        val give = { copy: String, z: Int -> if (copy == "src/dem" && noted(z)) null else bytes }
        return HeldTiles(
            maps, { listOf(area(demMax = 14, dateMs = 9, name = "trip")) + others }, { cache }, { _, _ -> read++; bytes }, sourceSet = true,
            readCopy = { copy, z, _, _, _ -> read++; give(copy, z) }, readMap = { _, _, _, _, _ -> read++; mapBytes.takeIf { mapHas } },
            onlineReads = { _, _ -> browsed.takeIf { cache != null } }, stampOf = { copy, z, _, _, _ -> give(copy, z)?.size?.toString() },
        ) to { read }
    }

    private fun other(name: String) = Holdings.Holding(
        name, Holdings.Kind.AREA, Holdings.Stored(10, 14, small), Holdings.Stored(10, 14, small), VectorProfile.OPENMAPTILES, cells = { _, z, _, _ -> z in 10..14 },
        parts = { key -> BlockTiles.whole(key, 14).let { t -> listOf(HeldPart(BlockCopy("other/dem", "other", t.depth(key), 14, fetchedAtMs = 1), t, setOf("area:$name"))) } },
    )

    @Test
    fun aNoteStandsBeforeNoCopyThatHasTheTile() {
        val (z, x, y) = tile(14)
        fun found(p: Pair<HeldTiles, () -> Int>) = p.first.find(Holdings.Role.DEM, z, x, y).also { assertEquals(0, p.second(), "nothing is read for it") }
        val overMap = noting(listOf(holedMap("map", 1, { _, _, _ -> false })))
        assertEquals("src/dem", overMap.first.at(Holdings.Role.DEM, z, x, y).first().copy, "the trip's copy is the block's pick")
        val t = found(overMap)!!
        assertEquals("map:map" to "src/dem", t.copy to t.insteadOf?.copy)
        assertEquals(t.copy, overMap.first.read(Holdings.Role.DEM, z, x, y)?.copy, "what is looked up is what is read")
        assertEquals("other/dem", found(noting(emptyList(), listOf(other("older"))))?.copy, "another area's tile")
        assertEquals(HeldTile.How.BROWSED, found(noting(emptyList(), cache = cache(14, setOf(Triple(z, x, y))), browsed = "home/dem"))?.how)
        val real = found(noting(listOf(holedMap("map", 1, { _, _, _ -> false })), noted = { it != z }))!!
        assertEquals("src/dem" to null, real.copy to real.insteadOf, "a real tile of the trip's is the pick's, as before")
    }

    @Test
    fun whereThereIsOnlyTheNoteItAnswersAndCountsAsHeldAsBefore() {
        val (z, x, y) = tile(14)
        val holed = holedMap("map", 1, { tz, _, _ -> tz == z })
        for (h in listOf(noting(emptyList()).first, noting(listOf(holed)).first)) {
            val t = h.find(Holdings.Role.DEM, z, x, y)!!
            assertEquals(listOf<Any?>("src/dem", true, null, null), listOf(t.copy, t.noted, t.bytes, t.insteadOf))
            assertNull(h.heldBehind(z, x, y), "a fetch behind a map is asked or not as before: there is nothing to give it")
        }
        // A map's part of the tile with nothing in it is no better than the note.
        val edge = holedMap("edge", 1, { _, _, _ -> false }, PackBounds(lon - 0.0001, 46.6, -121.5, 47.0))
        assertEquals("src/dem", noting(listOf(edge), mapHas = false).first.find(Holdings.Role.DEM, z, x, y)?.copy)
        assertEquals("map:edge", noting(listOf(edge)).first.find(Holdings.Role.DEM, z, x, y)?.copy)
    }

    /** T568: where a map's clipped tile is cut, for the elevation read from it. */
    @Test
    fun aClippedTilesBoxIsItsMapsAndAWholeOneHasNone() {
        val edge = PackBounds(lon - 0.0001, 46.6, -121.5, 47.0)
        val (z, x, y) = tile(12)
        val h = held(listOf(map("other", 14, PackBounds(6.0, 45.0, 7.0, 46.0)), holedMap("edge", 9, { _, _, _ -> false }, edge)), emptyList(), sourceSet = true)
        assertEquals(edge, h.boxOf(h.find(Holdings.Role.DEM, z, x, y)!!))
        assertNull(h.boxOf(h.find(Holdings.Role.DEM, z, x + 1, y)!!))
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

    // ---- T600: what the map view draws at a map's edge ----

    private fun path(cls: String) = Feature(null, mapOf("class" to Value.StringValue(cls)), Geometry.Lines(listOf(listOf(TilePoint(0, 0), TilePoint(9, 9)))))
    private fun roads(vararg cls: String) = VectorTile(listOf(Layer("transportation", cls.map(::path)))).encode()
    private fun classes(tile: ByteArray?) = VectorTile.decode(tile!!).layers.single().features.map { it.properties.getValue("class").asText() }
    private fun HeldTiles.drawnAs(z: Int, x: Int, y: Int) = drawn(z, x, y)?.let { d -> "${d.tile.how.word} ${d.copy}" }

    /** The box's west side cuts the tiles over the point. */
    private val edgeBox = PackBounds(lon - 0.0001, 46.6, -121.5, 47.0)

    @Test
    fun aMapsEdgeTileIsTheNextCopysWithWhatItLacksFromTheMap() {
        val map = holedMap("edge", 1, { _, _, _ -> false }, edgeBox)
        fun h(areas: List<Holdings.Holding>, cache: Holdings.Holding?) =
            HeldTiles(listOf(map), { areas }, { cache }, { _, _ -> roads("primary") }, true, readMap = { _, _, _, _, _ -> roads("primary", "path") }, schemaOf = { _, _, _, _ -> MapSchema.PUBLIC })
        for (z in HeldTiles.EDGE_ZOOMS) {
            val (_, x, y) = tile(z)
            val browsed = cache(14, setOf(Triple(z, x, y)))
            // Nothing else holds it: the map's part, as before. A browsed tile, then an area's (from z10): that one, with the map's trail.
            assertEquals("clipped map:edge", h(emptyList(), null).drawnAs(z, x, y))
            val b = h(emptyList(), browsed)
            assertEquals("browsed edge:map:edge+cache", b.drawnAs(z, x, y))
            assertEquals(listOf("primary", "path"), classes(b.bytesOf(b.drawn(z, x, y, bytes = true)!!, z, x, y)))
            assertEquals("edge:edge+cache", b.logName("osm", z, x, y))
            if (z < 10) continue
            val a = h(listOf(area(dateMs = 9, b = box)), browsed)
            assertEquals("pick edge:map:edge+src/osm", a.drawnAs(z, x, y), "z$z")
            assertEquals("edge:edge+area:area", a.logName("osm", z, x, y))
            // Every other reader has the whole tile alone, under its own copy's name.
            val read = a.read(Holdings.Role.VECTOR, z, x, y)!!
            assertEquals(listOf("src/osm", "pick", "false"), listOf(read.copy, read.how.word, "${read.clipped}"))
            assertEquals(listOf("primary"), classes(read.bytes))
            assertEquals("src/osm", a.at(Holdings.Role.VECTOR, z, x, y).toList().last().let { assertTrue(it.clipped); it.nextWhole?.copy })
        }
    }

    /** T602: at a map's edge every launch fetched the tiles behind the map's own again, from the phone, and drew the view again for them. */
    @Test
    fun aTileThePhoneHoldsIsKnownBeforeAFetchBehind() {
        val (z, x, y) = tile(12)
        val cut = map("cut", 12, small) // its box cuts the tile
        val whole = map("whole", 12)
        val kept = cache(14, setOf(Triple(z, x, y)))
        assertNull(held(listOf(cut), emptyList(), true).heldBehind(z, x, y), "the map's part alone: the whole tile is fetched")
        assertEquals(HeldTile.How.BROWSED, held(listOf(cut), emptyList(), true, kept).heldBehind(z, x, y)?.how)
        assertEquals("src/dem", held(listOf(cut), listOf(area()), true).heldBehind(z, x, y)?.copy, "an area's, of whatever source")
        val (dz, dx, dy) = tile(13)
        assertNull(held(listOf(whole), emptyList(), true, kept).heldBehind(dz, dx, dy), "deeper than the map, and only its parent browsed")
        assertNotNull(held(listOf(whole), emptyList(), true, cache(14, setOf(Triple(dz, dx, dy)))).heldBehind(dz, dx, dy))
        assertNull(held(listOf(cut), emptyList(), true, kept) { _, _ -> null }.heldBehind(z, x, y), "named by the index, its file gone: fetched")
        assertContentEquals(mapBytes, held(listOf(cut), emptyList(), true, kept).mapElevation(z, x, y)?.bytes, "what the map draws there")
        assertNull(held(listOf(whole), emptyList(), true).mapElevation(dz, dx, dy))
    }

    /** T602: what a note says of each copy ([ServedTiles.copyOf]). */
    @Test
    fun aCopyIsNotedAsWhatItIs() {
        val (z, x, y) = tile(12)
        val cut = map("cut", 12, small)
        val kept = cache(14, setOf(Triple(z, x, y)))
        val s = ServedTiles()
        fun of(h: HeldTiles) = s.copyOf(h.find(Holdings.Role.DEM, z, x, y))
        assertEquals(ServedTiles.Copy(null, ServedTiles.Of.NOTHING), of(held(emptyList(), emptyList(), true)))
        assertEquals(ServedTiles.Of.MAP, of(held(listOf(cut), emptyList(), true)).of, "a map's part")
        assertEquals(ServedTiles.Of.MAP, of(held(listOf(map("whole", 12)), emptyList(), true)).of)
        assertEquals(ServedTiles.Copy("src/dem", ServedTiles.Of.AREA), of(held(listOf(cut), listOf(area()), true, kept)))
        val b = of(held(listOf(cut), emptyList(), true, kept))
        assertEquals(ServedTiles.Of.BROWSED, b.of)
        // Drawn from it already, then compared with the map's as the fetch behind lands: the same tile, no change.
        val tile = ServedTiles.Tile("dem", z, x, y)
        s.note(tile, listOf(b))
        s.sameAsMap(b.id!!, z, x, y, "map:cut")
        assertEquals("map:cut", s.mapOf(b.id!!, z, x, y) { error("known already") })
        assertEquals(emptyList(), s.stale({ true }) { listOf(of(held(listOf(cut), emptyList(), true, kept))) })
    }

    /** T602: the debug build's log line read and unpacked every vector tile again. */
    @Test
    fun theLogsNameReadsNoTile() {
        val none: (String, String) -> ByteArray? = { route, path -> error("$route/$path was read") }
        for (areas in listOf(emptyList(), listOf(area(b = box)))) for (z in 10..14) {
            val (_, x, y) = tile(z)
            val h = HeldTiles(
                listOf(holedMap("edge", 1, { _, _, _ -> false }, edgeBox)), { areas }, { cache(14, setOf(Triple(z, x, y))) }, none, true,
                readCopy = { c, _, _, _, _ -> error("$c was read") }, readMap = { c, _, _, _, _ -> error("$c was read") }, schemaOf = { _, _, _, _ -> MapSchema.PUBLIC },
            )
            assertEquals(if (areas.isEmpty()) "edge:edge+cache" else "edge:edge+area:area", h.logName("osm", z, x, y))
            h.logName("contours", z, x, y)
        }
    }

    @Test
    fun aMapSmallerThanABlockDrawsItsOwnTilesUnderAnArea() {
        // A box around one z13 tile: every z11 block is cut by it, so the block's pick is the area everywhere.
        val t = tile(13).let { (z, x, y) -> PackPrecedence.tileBounds(z, x, y) }
        val b = PackBounds(t.minLon - 0.001, t.minLat - 0.001, t.maxLon + 0.001, t.maxLat + 0.001)
        val under = area(dateMs = 9, b = box)
        val h = held(listOf(holedMap("small", 1, { _, _, _ -> false }, b)), listOf(under), sourceSet = false)
        for (z in 13..14) {
            val (_, x, y) = tile(z)
            assertEquals("holder map:small", h.drawnAs(z, x, y), "z$z")
            assertNull(h.logName("osm", z, x, y), "the map's own")
            assertEquals("src/osm", h.read(Holdings.Role.VECTOR, z, x, y)?.copy, "z$z: every other reader keeps the block's pick")
            assertEquals("src/osm", h.find(Holdings.Role.VECTOR, z, x, y)?.copy)
        }
        assertEquals("pick edge:map:small+src/osm", tile(12).let { (z, x, y) -> h.drawnAs(z, x, y) })
        assertEquals("pick src/osm", tile(13).let { (z, x, y) -> h.drawnAs(z, x + 3, y) }, "outside the map's box")
        // The date decides between two of one schema, and a map that is not as deep is not drawn over the area.
        fun two(dateMs: Long, depth: Int) = Holdings.Holding("small", Holdings.Kind.MAP, Holdings.Stored(0, depth, b), null, VectorProfile.OPENMAPTILES, dateMs = dateMs)
        val (z, x, y) = tile(13)
        assertEquals("holder map:small", held(listOf(two(10, 14)), listOf(under), sourceSet = false).drawnAs(z, x, y))
        assertEquals("pick src/osm", held(listOf(two(8, 14)), listOf(under), sourceSet = false).drawnAs(z, x, y))
        assertEquals("pick src/osm", held(listOf(two(10, 13)), listOf(under), sourceSet = false).drawnAs(z, x, y))
        val (z12, x12, y12) = tile(12)
        assertEquals("pick src/osm", held(listOf(two(8, 14)), listOf(under), sourceSet = false).drawnAs(z12, x12, y12), "nothing of the worse copy is added")
    }

    @Test
    fun awayFromAMapsEdgeAndAboveZ8TheMapViewDrawsWhatTheDoorGives() {
        val world = Holdings.Holding("world", Holdings.Kind.OVERVIEW, Holdings.Stored(0, 7, PackBounds(-180.0, -85.0, 180.0, 85.0), true), null)
        val maps = listOf(holedMap("a", 1, { z, _, _ -> z == 12 }), map("b", 14, dateMs = 2), world)
        for (areas in listOf(emptyList(), listOf(area(dateMs = 3)))) {
            val h = held(maps, areas, sourceSet = true, cache = cache(14, setOf(tile(6))))
            for (z in 0..14) {
                val (_, x, y) = tile(z)
                val inside = maps.take(2).all { m -> HeldBlock.keyOver(BlockLayer.MAP, z, x, y).let { k -> PackPrecedence.contains(m.coverage(Holdings.Role.VECTOR)!!, k.z, k.x, k.y, PackRoleZooms.VECTOR) } }
                if (z >= 8 && !inside) continue
                val d = h.drawn(z, x, y, bytes = true)
                val r = h.read(Holdings.Role.VECTOR, z, x, y, HeldTiles.HERE)
                assertEquals(r?.let { it.how to it.copy }, d?.let { it.tile.how to it.tile.copy }, "z$z")
                assertNull(d?.over)
            }
        }
    }

    @Test
    fun aLakeAcrossTheEdgeIsNamedOnceOverTheTwoTiles() {
        // The box's west side lies just inside the tile over the point: the tile to its east is the map's own.
        val (z, x, y) = tile(14)
        val t = PackPrecedence.tileBounds(z, x, y)
        val map = holedMap("edge", 1, { _, _, _ -> false }, PackBounds(t.minLon + 0.001, 46.6, -121.5, 47.0))
        fun lake(g: Geometry) = VectorTile(listOf(Layer("water_name", listOf(Feature(4, mapOf("name" to Value.StringValue("Long Lake")), g))))).encode()
        // The public line's middle lies here, the map's point in the tile to the east; each tile has the lake at its own place.
        fun publicLine(tx: Int) = lake(Geometry.Lines(listOf(listOf(TilePoint(3000 - 4096 * (tx - x), 500), TilePoint(4700 - 4096 * (tx - x), 500)))))
        fun mapPoint(tx: Int) = lake(Geometry.Points(listOf(TilePoint(4300 - 4096 * (tx - x), 500))))
        val h = HeldTiles(
            listOf(map), { listOf(area(b = box)) }, { null }, { _, _ -> null }, false,
            readCopy = { _, _, tx, _, _ -> publicLine(tx) }, readMap = { _, _, _, tx, _ -> mapPoint(tx) }, schemaOf = { _, _, _, _ -> MapSchema.PUBLIC },
        )
        fun names(tx: Int): Int {
            val bytes = ServedTiles.body("osm", 200, h.bytesOf(h.drawn(z, tx, y, bytes = true)!!, z, tx, y)!!)
            return VectorTile.decode(bytes).layers.flatMap { it.features }.flatMap { (it.geometry as Geometry.Points).points }.count { it.x in 0 until 4096 }
        }
        assertEquals(listOf("pick edge:map:edge+src/osm", "holder map:edge"), listOf(x, x + 1).map { h.drawnAs(z, it, y) })
        assertEquals(listOf(0, 1), listOf(names(x), names(x + 1)))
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

    /** What a contour tile whose window is tile z/x/y's reads (T568; before it `makesOver`). */
    private fun HeldTiles.over(z: Int, x: Int, y: Int) =
        PickedElevation.of(listOf(PickedElevation.Window(z, x * 256, y * 256, 256)), 8, { it.copy }) { tz, tx, ty -> find(Holdings.Role.DEM, tz, tx, ty) }

    @Test
    fun pastTheZoomAnAreaHoldsItsWiderTileMakesTheLines() {
        val (z, x, y) = tile(14)
        val h = held(emptyList(), listOf(area(demMax = 12)), sourceSet = false)
        assertNull(h.deeperOver(z, x, y))
        assertTrue(h.over(z, x, y).areas)
        assertFalse(h.over(z, x + 400, y).any, "nothing held there")
        assertFalse(held(listOf(map("fine", 14)), listOf(area(demMax = 12)), sourceSet = false).over(z, x, y).areas, "the map makes it")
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

    /** The copy that was picked is freed for a newer one before it is read (T572a): the tile is picked and read again, not left to the network. */
    @Test
    fun aTileThatMovesOnBeforeItIsReadIsPickedAnew() {
        val (z, x, y) = tile(14)
        var moved = 0L
        var reads = 0
        val h = HeldTiles(emptyList(), { listOf(area()) }, { null }, { _, _ -> if (reads++ == 0) { moved++; null } else bytes }, true, moves = { moved })
        assertContentEquals(bytes, h.read(Holdings.Role.VECTOR, z, x, y, 0..0)?.bytes)
        reads = 0
        assertNotNull(h.drawn(z, x, y, bytes = true))
        assertTrue(reads >= 2)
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
    fun theTripsPrefetchSkipsOnlyWhatAMapStores() {
        val ahead = File(main, "areas/AheadPrefetch.kt").readText()
        assertFalse("demFor(" in ahead, "AheadPrefetch skips by what a map stores")
        assertTrue("mapStores(" in ahead)
    }

    /** T602: a browsed tile with the very bytes of the map's own is no change, known by its own tile, whatever it stands among. */
    @Test
    fun aBrowsedTileWithTheMapsBytesIsTheMapsOwn() {
        val (z, x, y) = tile(12)
        val cut = map("cut", 12, small)
        val kept = cache(14, setOf(Triple(z, x, y)))
        val same = held(listOf(cut), emptyList(), true, kept) { _, _ -> mapBytes }
        val other = held(listOf(cut), emptyList(), true, kept)
        val s = ServedTiles()
        val c = s.copyOf(same.find(Holdings.Role.DEM, z, x, y))
        assertEquals(Triple(z, x, y), c.at)
        assertTrue(s.mapsOwn(c, same))
        assertFalse(ServedTiles().mapsOwn(c, other), "other bytes")
        assertFalse(s.mapsOwn(c.copy(id = "another"), same), "another copy answers there now")
        assertFalse(s.mapsOwn(c.copy(at = null), same))
        assertFalse(s.mapsOwn(s.copyOf(held(listOf(cut), emptyList(), true).find(Holdings.Role.DEM, z, x, y)), same), "a map's is not a browsed one")
    }

    /** T568: a tile being asked for hears only what is known; the comparison is made after it, once. */
    @Test
    fun whetherABrowsedTileIsTheMapsOwnIsReadBesideTheAsk() {
        val (z, x, y) = tile(12)
        val cut = map("cut", 12, small)
        var reads = 0
        val same = held(listOf(cut), emptyList(), true, cache(14, setOf(Triple(z, x, y)))) { _, _ -> reads++; mapBytes }
        val h = same.find(Holdings.Role.DEM, z, x, y)!!
        val before = reads
        val s = ServedTiles()
        assertFalse(s.knownMapsOwn(h), "not compared yet")
        assertFalse(s.knownMapsOwn(h))
        assertEquals(before, reads, "nothing read for an ask")
        s.compareAsked(same)
        val once = reads
        assertTrue(once > before)
        assertTrue(s.knownMapsOwn(h))
        s.compareAsked(same)
        assertEquals(once, reads, "once")
        assertEquals(1L, s.json()["compared"])
        val other = held(listOf(cut), emptyList(), true, cache(14, setOf(Triple(z, x, y))))
        val o = ServedTiles()
        o.knownMapsOwn(other.find(Holdings.Role.DEM, z, x, y)!!)
        o.compareAsked(other)
        assertFalse(o.knownMapsOwn(other.find(Holdings.Role.DEM, z, x, y)!!), "other bytes")
        assertFalse(s.knownMapsOwn(held(listOf(cut), emptyList(), true).find(Holdings.Role.DEM, z, x, y)!!), "a map's is not a browsed one")
    }

    /** T568: a view's tile sharpened behind is written again under its copy's name: what was known of the one before is not said of it. */
    @Test
    fun aBrowsedTileWrittenAgainIsComparedAgain() {
        val (z, x, y) = tile(12)
        var stored = byteArrayOf(1, 2, 3)
        val phone = held(listOf(map("cut", 12, small)), emptyList(), true, cache(14, setOf(Triple(z, x, y)))) { _, _ -> stored }
        val s = ServedTiles(sizeOf = { _, _, _, _ -> stored.size.toLong() })
        fun known() = s.knownMapsOwn(phone.find(Holdings.Role.DEM, z, x, y)!!)
        fun mapsOwn() = s.mapsOwn(s.copyOf(phone.find(Holdings.Role.DEM, z, x, y)), phone)
        known()
        s.compareAsked(phone)
        assertFalse(known(), "other bytes")
        assertFalse(mapsOwn())
        stored = mapBytes
        assertFalse(known(), "not compared yet")
        s.compareAsked(phone)
        assertTrue(known())
        assertTrue(mapsOwn())
        stored = byteArrayOf(1, 2, 3)
        assertFalse(known(), "and back")
        // The fetch behind tells it of the bytes as they are stored now.
        stored = byteArrayOf(4, 5)
        s.sameAsMap(phone.find(Holdings.Role.DEM, z, x, y)!!.copy, z, x, y, "map:cut")
        assertTrue(known())
    }
}
