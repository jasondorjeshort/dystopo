package io.github.jasondorjeshort.dystopo.app

import io.github.jasondorjeshort.dystopo.app.online.TileCache
import io.github.jasondorjeshort.dystopo.areas.MapSchema
import io.github.jasondorjeshort.dystopo.mvt.Feature
import io.github.jasondorjeshort.dystopo.mvt.Geometry
import io.github.jasondorjeshort.dystopo.mvt.Layer
import io.github.jasondorjeshort.dystopo.mvt.TilePoint
import io.github.jasondorjeshort.dystopo.mvt.Value
import io.github.jasondorjeshort.dystopo.mvt.VectorTile
import io.github.jasondorjeshort.dystopo.packs.Holdings
import io.github.jasondorjeshort.dystopo.tiles.ArgbImage
import io.github.jasondorjeshort.dystopo.tiles.CliffSides
import io.github.jasondorjeshort.dystopo.tiles.ContourTileOptions
import io.github.jasondorjeshort.dystopo.tiles.ContourTiles
import io.github.jasondorjeshort.dystopo.tiles.DemPyramid
import io.github.jasondorjeshort.dystopo.tiles.ElevationImageDecoder
import io.github.jasondorjeshort.dystopo.tiles.SunShadeOptions
import java.io.File
import java.nio.ByteBuffer
import java.nio.file.Files
import java.time.Instant
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** T568: what the looks at the held elevation cost and find ([ElevationLooks]), and what decides a vector tile's cliff sides ([CliffGrounds]). On Rainier, with made-up copies. */
class ElevationLooksTest {
    private val root: File = Files.createTempDirectory("looks").toFile()

    @AfterTest
    fun cleanup() {
        root.deleteRecursively()
    }

    private val x = 1325
    private val y = 2888

    // The phone: a map to z13 falling south, an area where [area] says falling north, counted by [moves].
    private var area = { _: Int, _: Int, _: Int -> false }
    private var map = true
    private var maps = { z: Int, _: Int, _: Int -> z in 8..13 }
    private var areas = true
    private var moves = 0L
    private var size = 100L
    private var browsed = { _: Int, _: Int, _: Int -> false }
    private var onDecode = {}

    private fun held(role: Holdings.Role, copy: String, z: Int, x: Int, y: Int, north: Int = 0, how: HeldTile.How = HeldTile.How.PICK) =
        HeldTile(role, how, 0, copy, z, x, y, setOf("h"), { MapSchema.UNKNOWN }, { ByteBuffer.allocate(12).putInt(z).putInt(y).putInt(north).array() }, { null })

    private fun find(z: Int, x: Int, y: Int): HeldTile? = when {
        area(z, x, y) -> held(Holdings.Role.DEM, "src/dem@2", z, x, y, north = 1)
        map && maps(z, x, y) -> held(Holdings.Role.DEM, "map:Rainier@dem22222", z, x, y)
        browsed(z, x, y) -> held(Holdings.Role.DEM, "src/dem@2", z, x, y, how = HeldTile.How.BROWSED)
        else -> null
    }

    private val looks = ElevationLooks({ 8 }, ::find, { size }, { null }, { moves }, { areas }) { _, _, _ -> ContourTileOptions() }

    private val decoder = object : ElevationImageDecoder {
        override fun decode(bytes: ByteArray): ArgbImage = error("elevations only")
        override fun elevations(bytes: ByteArray, width: Int, height: Int): FloatArray {
            onDecode()
            val b = ByteBuffer.wrap(bytes)
            val (z, y, north) = Triple(b.int, b.int, b.int)
            return FloatArray(width * height) { i -> (((y + (i / width + 0.5) / height) / (1 shl z) - 0.35) * (if (north == 1) 1 else -1) * 3_000_000 + 5000).toFloat() }
        }
    }

    /** The maps' own elevation, as the tile service has it. */
    private val mapPyramid = DemPyramid(8, 13, decoder) { z, _, y -> ByteBuffer.allocate(12).putInt(z).putInt(y).putInt(0).array() }
    private val grounds = CliffGrounds(looks, DecodedTiles(decoder), { 8 }, { 500L }) { copy, _, _, _ -> if (map) ContourCache.cliffDir(copy.substringAfterLast('@'), "dem22222") to { mapPyramid } else null }

    private val mapVector = held(Holdings.Role.VECTOR, "map:Rainier@osm11111", 13, x, y)
    private val areaVector = held(Holdings.Role.VECTOR, "src/osm@7", 13, x, y)

    /** A cliff running west: its low side is right on the map's elevation only when it is turned. */
    private val cliff = VectorTile(listOf(Layer(CliffSides.LAYER, listOf(Feature(3L, mapOf("class" to Value.StringValue("cliff")), Geometry.Lines(listOf(listOf(TilePoint(3000, 2048), TilePoint(1000, 2048))))))))).encode()

    @Test
    fun aHeldTileIsNamedByItsCopyAndItsStoredSizeAndAMapsByItsArchive() {
        val a = held(Holdings.Role.DEM, "src/dem@2", 14, x, y)
        assertEquals("src/dem@2~100", looks.storedName(a))
        size = 101
        assertEquals("src/dem@2~101", looks.storedName(a), "stored anew with other bytes")
        assertEquals("dem22222", looks.storedName(held(Holdings.Role.DEM, "map:Rainier@dem22222", 13, x, y)))
        assertEquals("dem22222", looks.storedName(held(Holdings.Role.DEM, "map:Renamed@dem22222", 13, x, y)))
    }

    /** As the tile service answers a vector tile: [TileAnswers] round [CliffTiles], the elevation looked at by both. */
    private inner class Service(cache: TileCache? = null) {
        val cliffs = CliffTiles(generation = { moves }) { cache }
        val served = ServedTiles()
        val answers: TileAnswers = TileAnswers(
            served, { moves }, { true }, { t -> if (cliffs.hasCliffs(t.z, t.x, t.y)) looks.cliffNow(t.z, t.x, t.y) else null },
            { _, e -> listOf(ServedTiles.Copy(mapVector.copy, ServedTiles.Of.MAP)) + e?.copies { h -> served.copyOf(h?.takeIf { PickedElevation.isArea(it) }) }.orEmpty().map { it.copy(ticks = true) } },
            { _, e -> ServedTiles.tag(mapVector.copy + if (e?.any == true) e.name else "", listOf(500)) }, {},
        )

        fun ask(): ByteArray = answers.answer("osm", 13, x, y, null) {
            TileResult(200, "application/x-protobuf", cliffs.orient(mapVector.copy, 13, x, y, cliff) { turning -> grounds.of(mapVector, 13, x, y, answers.asked("osm", 13, x, y), turning) })
        }.body
    }

    /** Contour tile [z]/[x]/[y] as the pick makes it over what is held, sampled as its look says ([low]: the shallowest zoom held); its lines, and the name it is kept under. */
    private fun lines(z: Int, x: Int, y: Int, low: Int, options: ContourTileOptions): Pair<Int, String?> {
        val l = ElevationLooks({ low }, ::find, { size }, { null }, { moves }, { areas }) { _, _, _ -> options }
        val pick = PickedTile(l.contour(z, x, y), false, low, DecodedTiles(decoder), l::storedName, { l.contour(z, x, y) }, { false }, { true })
        val tile = ContourTiles.generate(pick.surface().pyramid, z, x, y, pick.from.options ?: ContourTileOptions())
        return VectorTile.decode(tile.bytes).layers.sumOf { it.features.size } to pick.keepAs()
    }

    /** The phone reads the sources itself: a z11 tile's look is over z12, and stops there where an area holds all of it. */
    @Test
    fun linesOverAnAreaHaveTheZoomTheirLookRead() {
        map = false
        area = { z, _, _ -> z == 12 }
        val (n, kept) = lines(11, x shr 2, y shr 2, 8, ContourTileOptions(sampleAtDemZoom = 12))
        assertTrue(n > 0, "lines")
        assertNotNull(kept)
        area = { z, _, _ -> z == 13 }
        assertTrue(lines(12, x shr 1, y shr 1, 8, ContourTileOptions(sampleAtDemZoom = 13)).first > 0)
    }

    /** The same at a map's edge, with whole viewed tiles beside the map's, and over a map whose first zoom a server's tile reads (z8 for tiles of z7 and z8). */
    @Test
    fun linesAtAMapsEdgeHaveTheZoomTheirLookRead() {
        val (tx, ty) = (x shr 2) to (y shr 2)
        browsed = { z, a, _ -> z == 12 && a > 2 * tx }
        maps = { z, a, _ -> z == 12 && a <= 2 * tx }
        assertTrue(lines(11, tx, ty, 0, ContourTileOptions(sampleAtDemZoom = 12)).first > 0)
        browsed = { _, _, _ -> false }
        maps = { z, _, _ -> z in 8..13 }
        for (z in 7..8) assertTrue(lines(z, x shr (13 - z), y shr (13 - z), 0, ContourTileOptions(sampleAtDemZoom = 8)).first > 0, "z$z")
    }

    /** Whatever the cause: a tile made without a look at one tile the phone holds under it is not stored. */
    @Test
    fun aTileThatReadNothingOfWhatIsHeldIsNotKept() {
        map = false
        area = { z, _, _ -> z == 12 }
        val w = ContourTiles.plan(11, x shr 2, y shr 2, ContourTileOptions(sampleAtDemZoom = 12)).readWindow
        val look = { looks.of(listOf(PickedElevation.Window(w.sampleZoom, w.windowX, w.windowY, w.windowSize, halo = w.halo))) }
        fun pick() = PickedTile(look(), false, 8, DecodedTiles(decoder), looks::storedName, look, { false }, { true })
        val blank = pick().also { p -> assertTrue(p.surface().pyramid.window(11, (x shr 2) * 256, (y shr 2) * 256, 256, 256).values.all { it.isNaN() }) }
        assertNull(blank.keepAs())
        val good = pick().also { p -> p.surface().pyramid.window(12, (x shr 1) * 256, (y shr 1) * 256, 16, 16) }
        assertNotNull(good.keepAs())
        area = { _, _, _ -> false }
        assertNotNull(pick().also { p -> p.surface().pyramid.window(11, (x shr 2) * 256, (y shr 2) * 256, 16, 16) }.keepAs(), "nothing is held: an empty tile is right")
    }

    /** The kept looks hold elevation bytes: a trim drops them, and those of an older generation, which nobody uses again, go with the next look. */
    @Test
    fun keptCliffLooksAreGivenBack() {
        for (i in 0 until 5) looks.cliffNow(13, x + i, y)
        assertEquals(5, looks.kept)
        moves++
        looks.cliffNow(13, x, y)
        assertEquals(1, looks.kept)
        looks.trimMemory()
        assertEquals(0, looks.kept)
    }

    @Test
    fun aWarmCliffTileOverAMapCostsNoLook() {
        val s = Service()
        val turned = s.ask()
        assertFalse(turned.contentEquals(cliff), "turned downhill")
        assertEquals(1L, looks.count, "the first time: one, for the tag, the ticks and the notes")
        repeat(5) { assertContentEquals(turned, s.ask()) }
        assertEquals(1L, looks.count, "warm: none")
        moves++ // a tile landed somewhere
        repeat(5) { assertContentEquals(turned, s.ask()) }
        assertEquals(2L, looks.count)
        areas = false
        moves++
        repeat(5) { assertContentEquals(turned, s.ask()) }
        assertEquals(2L, looks.count, "no area on the phone: none at all")
        assertContentEquals(turned, Service().ask())
        assertEquals(2L, looks.count, "nor for a new one")
    }

    /** Beside an area with a source set: browsed elevation lands and moves no generation. The tile is turned by it once, not on every ask. */
    @Test
    fun aBrowsedTileThatLandsTurnsATileOnceAndNotOnEveryAsk() {
        area = { z, tx, ty -> z == 14 && tx == 2 * x && ty == 2 * y }
        val s = Service()
        fun turned() = s.cliffs.tilesWithCliffs.get()
        repeat(3) { s.ask() }
        assertEquals(1L, turned())
        browsed = { z, _, _ -> z == 14 }
        s.ask()
        assertEquals(1L, turned(), "in memory as it was turned: a browsed tile turns no ticks")
        s.cliffs.trimMemory()
        s.ask()
        assertEquals(2L, turned())
        val n = looks.count
        repeat(3) { s.ask() }
        assertEquals(2L, turned(), "kept")
        assertEquals(n, looks.count)
    }

    @Test
    fun aBrowsedTileThatLandsWhileATileIsTurnedTurnsItOnceMore() {
        area = { z, tx, ty -> z == 14 && tx == 2 * x && ty == 2 * y }
        val s = Service()
        onDecode = { browsed = { z, _, _ -> z == 14 } }
        s.ask()
        repeat(3) { s.ask() }
        assertEquals(2L, s.cliffs.tilesWithCliffs.get(), "the first is not kept, the second is")
    }

    @Test
    fun theMapsDecideTheSidesUntilAnAreaHoldsTheGround() {
        val cache = TileCache(root, 1 shl 20)
        val alone = grounds.of(mapVector, 13, x, y, looks.cliffNow(13, x, y))
        assertEquals("cliffs1-osm11111-dem22222/13/$x/$y.pbf", alone.diskKey, "kept where it always was")
        fun falls(g: CliffTiles.Ground) = g.pyramid!!().window(13, x * 256, y * 256, 1, 100).values.let { it[0] - it[99] }
        assertTrue(falls(alone) > 0, "south")
        assertTrue(alone.keep(null, cliff), "good without a cache too")

        area = { z, tx, ty -> z == 14 && tx shr 1 == x && ty shr 1 == y }
        moves++
        val over = grounds.of(mapVector, 13, x, y, looks.cliffNow(13, x, y))
        assertNotEquals(alone.name, over.name)
        assertTrue(over.diskKey.startsWith("cliffs1-pick-pick/13/$x/$y.pick-"), over.diskKey)
        assertTrue(over.pyramid!!().window(14, x * 512 + 200, y * 512 + 200, 1, 100).values.let { it[0] < it[99] }, "north, as the area has it")
        assertTrue(over.keep(cache, cliff))
        assertContentEquals(cliff, cache.get(over.diskKey))

        // Removed while the tile was turned: neither stored nor good.
        area = { _, _, _ -> false }
        val gone = grounds.of(areaVector, 13, x, y, looks.cliff(13, x, y))
        area = { z, tx, ty -> z == 14 && tx shr 1 == x && ty shr 1 == y }
        assertFalse(gone.keep(cache, cliff))
        assertNull(cache.get(gone.diskKey))
    }

    @Test
    fun anAreasOwnVectorTileIsTurnedByThePickAndNoneWithoutElevation() {
        val own = grounds.of(areaVector, 13, x, y, looks.cliffNow(13, x, y))
        assertTrue(own.diskKey.startsWith("cliffs1-pick-pick/"), own.diskKey)
        map = false
        moves++
        assertNull(grounds.of(areaVector, 13, x, y, looks.cliffNow(13, x, y)).pyramid)
        assertNull(grounds.of(mapVector, 13, x, y, looks.cliffNow(13, x, y)).pyramid)
    }

    /** The shade the sun throws reads the ground toward it: an area that holds only that names the tile. */
    @Test
    fun aSunTileIsNamedByTheGroundTowardTheSun() {
        // Tile 14/2650/5782: its own shade reads its ring; a z11 tile that begins two rows south of it is the area's.
        area = { z, tx, ty -> z == 11 && tx == 2650 shr 3 && ty == 5784 shr 3 }
        map = false
        fun sun(at: String) = looks.sun(14, 2650, 5782, SunShadeOptions(Instant.parse(at).toEpochMilli()), online = true)
        assertFalse(looks.shade(14, 2650, 5782).areas)
        val noon = sun("2026-12-21T20:00:00Z")
        assertTrue(noon.areas, "the sun stands low in the south")
        assertFalse(sun("2026-12-21T08:00:00Z").areas, "night: no ray is followed")
        area = { _, _, _ -> false }
        assertNotEquals(noon.name, sun("2026-12-21T20:00:00Z").name)
    }
}
