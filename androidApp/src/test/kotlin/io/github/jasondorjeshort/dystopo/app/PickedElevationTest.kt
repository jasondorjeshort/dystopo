package io.github.jasondorjeshort.dystopo.app

import io.github.jasondorjeshort.dystopo.areas.MapSchema
import io.github.jasondorjeshort.dystopo.dem.DepthBlend
import io.github.jasondorjeshort.dystopo.dem.EdgeBlend
import io.github.jasondorjeshort.dystopo.geo.TileId
import io.github.jasondorjeshort.dystopo.geo.WebMercator
import io.github.jasondorjeshort.dystopo.packs.Holdings
import io.github.jasondorjeshort.dystopo.packs.PackBounds
import io.github.jasondorjeshort.dystopo.tiles.ArgbImage
import io.github.jasondorjeshort.dystopo.tiles.ContourTileOptions
import io.github.jasondorjeshort.dystopo.tiles.ContourTiles
import io.github.jasondorjeshort.dystopo.tiles.ElevationImageDecoder
import io.github.jasondorjeshort.dystopo.tiles.HillshadeMode
import io.github.jasondorjeshort.dystopo.tiles.ShadeOptions
import io.github.jasondorjeshort.dystopo.tiles.ShadeTiles
import java.nio.ByteBuffer
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * T568: what a contour, shade or cliff tile is made from and kept under ([PickedElevation], [PickedTile]): its name moves with
 * each elevation tile's copy and bytes and with nothing else, and the tiles on both sides of an area's border meet. On Rainier (a public
 * place in `areas.json`), with made-up copies: a map to z13, an area's block of 2 x 2 tiles at z14.
 */
class PickedElevationTest {
    private val z = 14
    private val x = 2650
    private val y = 5776
    private fun inArea(tz: Int, tx: Int, ty: Int, size: Int = 2) = tz == 14 && tx in x until x + size && ty in y until y + size

    /** A phone: the [copies] in order, each with the tiles it has; [sizes] of the stored tiles. */
    private inner class Phone(var area: (Int, Int, Int) -> Boolean = { _, _, _ -> false }, var browsed: (Int, Int, Int) -> Boolean = { _, _, _ -> false }, var map: String? = "map:Rainier@0000000f") {
        var size = { _: Int, _: Int, _: Int -> 100L }
        var gone = false
        var reads = 0

        /** The map's box ends here: its tiles that reach past it are clipped. */
        var box: PackBounds? = null

        /** Its tiles are whole there all the same (`wholeTiles`). */
        var whole = false

        /** Kept from looking at the map, and answering ahead of the map's own clipped tile there. */
        var viewed: (Int, Int, Int) -> Boolean = { _, _, _ -> false }

        /** What is known of a browsed tile: it has the map's own bytes. */
        var mapsOwn: (HeldTile) -> Boolean = { false }
        private fun cutAt(h: HeldTile): PackBounds? = box
        private fun past(z: Int, x: Int): Boolean = box?.let { WebMercator.xToLon(x + 1.0, z) > it.maxLon } == true

        private fun tile(how: HeldTile.How, copy: String, z: Int, x: Int, y: Int) =
            HeldTile(Holdings.Role.DEM, how, 0, copy, z, x, y, setOf("h"), { MapSchema.UNKNOWN }, { reads++; if (gone) null else encode(z, x, y) }, { null })

        fun find(z: Int, x: Int, y: Int): HeldTile? = when {
            area(z, x, y) -> tile(HeldTile.How.PICK, "src/dem@2", z, x, y)
            viewed(z, x, y) -> tile(HeldTile.How.BROWSED, "src/dem@2", z, x, y)
            map != null && z in 8..13 && WebMercator.xToLon(x.toDouble(), z) < (box?.maxLon ?: 180.0) -> tile(if (past(z, x)) HeldTile.How.CLIPPED else HeldTile.How.PICK, map!!, z, x, y)
            browsed(z, x, y) -> tile(HeldTile.How.BROWSED, "src/dem@2", z, x, y)
            else -> null
        }

        fun stored(h: HeldTile) = if (h.ofMap) h.copy.substringAfterLast('@') else "${h.copy}~${size(h.z, h.x, h.y)}"
        fun look(w: PickedElevation.Window) = PickedElevation.of(listOf(w), 8, ::stored, ::cutAt, whole = { whole }, find = ::find)
        fun look(tz: Int, tx: Int, ty: Int) = ContourTiles.plan(tz, tx, ty, options).readWindow.let { look(PickedElevation.Window(it.sampleZoom, it.windowX, it.windowY, it.windowSize, halo = it.halo)) }
        val decoded = DecodedTiles(decoder)
        fun tileOf(w: () -> PickedElevation, asks: Boolean = false, lacks: (PickedElevation) -> Boolean = { false }, settled: (HeldTile, ByteArray) -> Boolean = { _, _ -> true }) =
            PickedTile(w(), asks, 8, decoded, ::stored, w, lacks, { it.areas || it.maps }, settled)

        /** The tile over [w] as the tile service makes it, with a source that may be asked or not ([allowed]). */
        fun ruled(allowed: Boolean, inside: Boolean = true, w: () -> PickedElevation): PickedTile {
            return w().let { e ->
                val rule = rule(allowed).over(e, inside)
                PickedTile(e, rule.asks(e, inside), 8, decoded, ::stored, w, { rule.asks(it, inside) }, { rule.ours(it, inside, true) }, open = rule.open(e, inside))
            }
        }

        fun rule(allowed: Boolean) = PickRule(true, { allowed }, { z, x, _ -> z in 8..15 && WebMercator.xToLon(x.toDouble(), z) < (box?.maxLon ?: 180.0) }) { mapsOwn(it) }
    }

    private val options = ContourTileOptions()

    private fun encode(z: Int, x: Int, y: Int): ByteArray = ByteBuffer.allocate(12).putInt(z).putInt(x).putInt(y).array()

    /** Each zoom another survey: a slope with bumps, 12 m apart from zoom to zoom. */
    private val decoder = object : ElevationImageDecoder {
        override fun decode(bytes: ByteArray): ArgbImage = error("elevations only")
        override fun elevations(bytes: ByteArray, width: Int, height: Int): FloatArray {
            val b = ByteBuffer.wrap(bytes)
            val (z, x, y) = Triple(b.int, b.int, b.int)
            return FloatArray(width * height) { i -> ground((x + (i % width + 0.5) / width) / (1 shl z), (y + (i / width + 0.5) / height) / (1 shl z), z) }
        }
    }

    /** At the world's fractions [u], [v]; a z14 tile is 1/16384 of it. */
    private fun ground(u: Double, v: Double, z: Int): Float = (1500 + 250 * sin(u * 16384 * 3) + 180 * sin(v * 16384 * 2.3) + 12 * (z - 13)).toFloat()

    @Test
    fun theNameMovesWithTheElevationAndNothingElse() {
        val none = Phone().look(z - 1, x / 2, y / 2).name
        val phone = Phone(area = { a, b, c -> inArea(a, b, c) })
        val with = phone.look(z - 1, x / 2, y / 2)
        assertTrue(with.areas && with.maps)
        assertNotEquals(none, with.name, "an area came")
        assertEquals(with.name, Phone(area = { a, b, c -> inArea(a, b, c) }).look(z - 1, x / 2, y / 2).name, "another phone, day and block with the same tiles")
        phone.map = "map:Renamed@0000000f"
        assertEquals(with.name, phone.look(z - 1, x / 2, y / 2).name, "the map's file renamed")
        phone.map = "map:Renamed@0000000a"
        assertNotEquals(with.name, phone.look(z - 1, x / 2, y / 2).name, "the map updated")
        phone.map = "map:Rainier@0000000f"
        phone.size = { _, b, c -> if (b == x + 1 && c == y) 101L else 100L }
        assertNotEquals(with.name, phone.look(z - 1, x / 2, y / 2).name, "one tile stored anew with other bytes")
        phone.area = { _, _, _ -> false }
        assertEquals(none, phone.look(z - 1, x / 2, y / 2).name, "the area went: what was made before it is found again")
        assertEquals(0, phone.reads, "nothing is read for a name")
    }

    @Test
    fun anAreaNextDoorCountsAndABrowsedTileThereRedrawsNothing() {
        // The z13 contour tile west of the area reads four cells of it, and fades 300 m beside it.
        val phone = Phone()
        val west = { phone.look(z - 1, x / 2 - 1, y / 2) }
        val before = west()
        phone.area = { a, b, c -> inArea(a, b, c) }
        val after = west()
        assertFalse(before.areas)
        assertTrue(after.areas)
        assertNotEquals(before.name, after.name)
        fun copies(e: PickedElevation) = e.copies { h -> if (h == null) ServedTiles.Copy(null, ServedTiles.Of.NOTHING) else ServedTiles.Copy(h.copy, if (h.ofMap) ServedTiles.Of.MAP else if (h.how == HeldTile.How.BROWSED) ServedTiles.Of.BROWSED else ServedTiles.Of.AREA) }
        val t = ServedTiles.Tile("contours", z - 1, x / 2 - 1, y / 2)
        fun redrawn(was: PickedElevation, now: PickedElevation) = ServedTiles().run { note(t, copies(was)); stale({ true }) { copies(now) } }.isNotEmpty()
        assertTrue(redrawn(before, after), "the area came")
        assertTrue(redrawn(after, before), "the area went")
        phone.area = { _, _, _ -> false }
        phone.browsed = { a, b, c -> inArea(a, b, c) }
        assertFalse(redrawn(before, west()), "a browsed neighbour landed")
        // Two tiles off, nothing of it is read.
        phone.browsed = { _, _, _ -> false }
        val far = phone.look(z - 1, x / 2 - 2, y / 2).name
        phone.area = { a, b, c -> inArea(a, b, c) }
        assertEquals(far, phone.look(z - 1, x / 2 - 2, y / 2).name)
    }

    @Test
    fun aZoomThatIsHeldWholeEndsTheLook() {
        val phone = Phone(area = { a, b, c -> a == 14 && b in x - 4..x + 5 && c in y - 4..y + 5 })
        val e = phone.look(z - 1, x / 2, y / 2)
        assertFalse(e.maps, "the wider zooms are not read, so not in the name")
        assertTrue(e.lacking.isEmpty())
        val outside = Phone().look(z - 1, x / 2, y / 2)
        assertEquals(16, outside.lacking.size, "z14 is on no map: the four tiles and the ring")
        assertTrue(outside.core { t, h -> t.z == 14 && h == null })
        assertFalse(Phone(map = null).look(3, 1, 2).any, "a tile no view asks for looks nothing up")
    }

    @Test
    fun aTileIsKeptOnlyAsWhatItWasMadeFrom() {
        val phone = Phone(area = { a, b, c -> inArea(a, b, c) })
        val look = { phone.look(z - 1, x / 2, y / 2) }
        val made = phone.tileOf(look)
        made.surface().pyramid.window(14, x * 256, y * 256, 64, 64)
        assertEquals(made.name, made.keepAs())
        assertNotNull(made.after)

        val changed = phone.tileOf(look)
        changed.surface().pyramid.window(14, x * 256, y * 256, 64, 64)
        phone.area = { _, _, _ -> false }
        assertNull(changed.keepAs(), "the area was removed while the tile was made")

        phone.area = { a, b, c -> inArea(a, b, c) }
        val provisional = phone.tileOf(look, settled = { h, _ -> h.ofMap })
        phone.decoded.trimMemory()
        provisional.surface().pyramid.window(14, x * 256, y * 256, 64, 64)
        assertNull(provisional.keepAs(), "a tile it read is to be sharpened")

        phone.decoded.trimMemory()
        phone.gone = true
        val closed = phone.tileOf(look)
        assertTrue(closed.surface().pyramid.window(14, x * 256, y * 256, 4, 4).values.all { it.isNaN() })
        assertNull(closed.keepAs(), "the files gave nothing")
    }

    @Test
    fun aTileThatAsksTheNetworkIsAnotherUntilNothingIsLacking() {
        val phone = Phone(area = { a, b, c -> inArea(a, b, c, 1) })
        val look = { phone.look(z - 1, x / 2, y / 2) }
        val lacks = { e: PickedElevation -> e.lacking.isNotEmpty() }
        val t = phone.tileOf(look, asks = true, lacks = lacks)
        assertEquals(look().name + "n", t.name)
        val asked = ArrayList<Triple<Int, Int, Int>>()
        t.surface({ _, _, _ -> true }) { a, b, c -> asked += Triple(a, b, c); PickedTile.Read("src/dem@2~100", decoder.elevations(encode(a, b, c), 256, 256)) }.pyramid.window(14, x * 256, y * 256, 512, 512)
        assertEquals(setOf(Triple(14, x + 1, y), Triple(14, x, y + 1), Triple(14, x + 1, y + 1)), asked.toSet(), "only what the phone lacks")
        phone.browsed = { a, _, _ -> a == 14 } // they landed, the ring too
        assertEquals(look().name, t.keepAs(), "nothing is lacking now: found by the same name offline")
        assertFalse(t.alone)
    }

    /** A tile that was missing is fetched, or nobody has it; before the look after the making an area lands another there. */
    @Test
    fun aTileFetchedAndThenHeldFromElsewhereIsKeptUnderNoName() {
        fun made(got: PickedTile.Read?, lands: (Phone) -> Unit): Pair<PickedTile, Phone> {
            val phone = Phone(area = { a, b, c -> inArea(a, b, c, 1) })
            val t = phone.tileOf({ phone.look(z - 1, x / 2, y / 2) }, asks = true, lacks = { e -> e.lacking.isNotEmpty() })
            t.surface({ _, _, _ -> true }) { _, _, _ -> got }.pyramid.window(14, x * 256, y * 256, 512, 512)
            lands(phone)
            return t to phone
        }
        val fetched = PickedTile.Read("src/dem@2~100", FloatArray(256 * 256) { 900f })
        val same = made(fetched) { it.browsed = { a, _, _ -> a == 14 } }
        assertEquals(same.second.look(z - 1, x / 2, y / 2).name, same.first.keepAs(), "what was fetched is what is held")
        assertNull(made(fetched) { it.browsed = { a, _, _ -> a == 14 }; it.size = { _, b, _ -> if (b == x + 1) 77L else 100L } }.first.keepAs(), "other bytes lie there now")
        assertNull(made(null) { it.browsed = { a, b, c -> a == 14 && b == x + 1 && c == y } }.first.keepAs(), "read as missing, held now")
        assertNotNull(made(null) { }.first.keepAs(), "nobody has it, before and after")
        assertNull(made(fetched) { }.first.keepAs(), "fetched and not stored: the name would say it is missing")
        // One of the ring, never read: taken for held, and held now.
        assertNotNull(made(null) { it.browsed = { a, b, _ -> a == 14 && b == x - 1 } }.first.keepAs())
    }

    // ---- the border at z13 and z14 ----

    /** Contour lines' heights where they cross the edge between tile tx - 1 and tx: (y on the edge, elevation) of each side's grid. */
    private fun edge(phone: Phone, tz: Int, tx: Int, ty: Int, surface: (Int, Int, Int) -> DepthBlend): Float {
        val own = ContourTiles.plan(tz, tx, ty, options).readWindow
        val west = ContourTiles.plan(tz, tx - 1, ty, options).readWindow
        val a = ContourTiles.sample(surface(tz, tx, ty).pyramid, ContourTiles.plan(tz, tx, ty, options))
        val b = ContourTiles.sample(surface(tz, tx - 1, ty).pyramid, ContourTiles.plan(tz, tx - 1, ty, options))
        // The same global cells in both windows: the halos overlap.
        var worst = 0f
        val shift = own.windowX - west.windowX
        for (j in 0 until own.windowSize) for (i in 0 until own.windowSize - shift) worst = max(worst, abs(a.values[j * own.windowSize + i] - b.values[j * own.windowSize + i + shift]))
        check(phone.reads > 0)
        return worst
    }

    @Test
    fun theLinesMeetAtAnAreasBorderAtZ13AndZ14() {
        for ((tz, tx, ty) in listOf(Triple(13, x / 2, y / 2), Triple(14, x, y))) {
            val phone = Phone(area = { a, b, c -> inArea(a, b, c) })
            val blended = edge(phone, tz, tx, ty) { a, b, c -> phone.tileOf({ phone.look(a, b, c) }).surface() }
            assertEquals(0f, blended, "z$tz: both tiles read the same ground at the border")
            // As it was: the tile inside from the area, the one beside it from the map alone.
            val alone = Phone()
            val before = edge(phone, tz, tx, ty) { a, b, c -> (if (b < tx) alone else phone).let { p -> DepthBlend(8, 15, 0.0, { k, i, j -> p.find(k, i, j) != null }) { k, i, j -> decoder.elevations(encode(k, i, j), 256, 256) } } }
            assertTrue(before > 5f, "z$tz: a step of $before m before")
        }
    }

    @Test
    fun theShadeHasNoLineAtTheBorder() {
        // A shade tile's depth sets its sampling and exaggeration: drawn once for each depth and mixed, both sides end alike.
        val phone = Phone(area = { a, b, c -> inArea(a, b, c) })
        fun draw(tx: Int): IntArray {
            val w = ShadeTiles.plan(14, tx, y, 15).let { PickedElevation.Window(it.sampleZoom, it.windowX, it.windowY, it.windowSize, halo = it.halo) }
            val s = phone.tileOf({ phone.look(w) }).surface()
            val depths = s.depths(14, tx, y, ShadeTiles.TILE_SIZE)
            val layers = depths.map { d -> ShadeTiles.plan(14, tx, y, d.zoom).let { p -> ShadeTiles.render(ShadeTiles.sample(s.pyramid, p), p, ShadeOptions(HillshadeMode.MULTI)).argb } }
            return if (layers.size == 1) layers[0] else io.github.jasondorjeshort.dystopo.dem.MergedTile.mix(layers, depths.map { it.share!! })
        }
        val n = ShadeTiles.TILE_SIZE
        val inside = draw(x)
        val outside = draw(x - 1)
        fun alpha(p: Int) = p ushr 24
        var across = 0.0
        var within = 0.0
        for (j in 0 until n) {
            across += abs(alpha(inside[j * n]) - alpha(outside[j * n + n - 1]))
            within += abs(alpha(outside[j * n + n - 1]) - alpha(outside[j * n + n - 2]))
        }
        assertTrue(across / n < within / n + 2.5, "mean step across ${across / n}, within the tile ${within / n}")
    }

    /** A map to z13 whose box ends inside its tiles, and an area to z12 beside and under it: past the box the area's ground is what is held. */
    @Test
    fun aMapsTileFadesAtTheMapsBoxIntoTheAreaBesideIt() {
        val at = x / 2 + 0.5 // the middle of z13 tile x/2
        val phone = Phone(area = { a, _, _ -> a in 8..12 })
        phone.box = PackBounds(-123.0, 46.0, WebMercator.xToLon(at, 13), 48.0)
        val e = phone.look(PickedElevation.Window(13, x / 2 * 256, y / 2 * 256, 256))
        assertTrue(e.areas && e.maps)
        assertNotNull(e.cut(13, x / 2, y / 2))
        assertNull(e.cut(13, x / 2 - 1, y / 2), "whole")
        val row = phone.tileOf({ e }).surface().tile(13, x / 2, y / 2)!!.copyOfRange(128 * 256, 129 * 256)
        fun of(zoom: Int, i: Int) = ground((x / 2 + (i + 0.5) / 256) / 8192, (y / 2 + 128.5 / 256) / 8192, zoom)
        assertEquals(of(13, 20), row[20], 0.01f, "well inside the box the map's own")
        for (i in listOf(128, 160, 255)) assertTrue(abs(row[i] - of(12, i)) < 4f, "cell $i past the box: ${row[i]}, the area has ${of(12, i)}, the map ${of(13, i)}")
        // The key tells it from the same tile read whole.
        val whole = PickedElevation.of(listOf(PickedElevation.Window(13, x / 2 * 256, y / 2 * 256, 256)), 8, phone::stored, find = phone::find)
        assertNull(whole.cut(13, x / 2, y / 2))
        assertNotEquals(whole.name, e.name)
    }

    /** T602: the map's file says that its edge tiles are whole: there is no box in them to fade at, and nothing lacking. */
    @Test
    fun aMapThatHoldsItsEdgeTilesWholeHasNoBoxAndNoFadeThere() {
        val phone = Phone(area = { a, _, _ -> a in 8..12 })
        phone.box = PackBounds(-123.0, 46.0, WebMercator.xToLon(x / 2 + 0.5, 13), 48.0) // through the middle of z13 tile x/2
        val w = PickedElevation.Window(13, x / 2 * 256, y / 2 * 256, 256)
        val cut = phone.look(w)
        phone.whole = true
        val e = phone.look(w)
        assertNull(e.cut(13, x / 2, y / 2))
        assertFalse(e.hasCuts)
        assertEquals(cut.lacking.toSet() - (y / 2 - 1..y / 2 + 1).map { TileId(13, x / 2, it) }.toSet(), e.lacking.toSet(), "only the tiles past it are lacking")
        assertNotEquals(cut.name, e.name)
        val row = phone.tileOf({ e }).surface().tile(13, x / 2, y / 2)!!.copyOfRange(128 * 256, 129 * 256)
        for (i in listOf(20, 100, 128, 160, 200)) assertEquals(ground((x / 2 + (i + 0.5) / 256) / 8192, (y / 2 + 128.5 / 256) / 8192, 13), row[i], 0.01f, "cell $i is the map's own")
        // While the network may be asked no box is given at all: the same tile, found by the same name.
        assertEquals(e.name, PickedElevation.of(listOf(w), 8, phone::stored, whole = { true }, find = phone::find).name)
    }

    // ---- T638: a kept trip over the map whose source had no elevation ----

    /** A map to z13 (of z14 too with [deep]) under a trip's area that noted "the source has none" at every tile to z15; [trip] false: the map alone. */
    private inner class Noted(private val trip: Boolean, private val deep: Boolean = false, private val map: Boolean = true) {
        private val everywhere = PackBounds(-122.5, 46.0, -121.0, 47.5)
        private fun part(copy: String, holder: String, key: io.github.jasondorjeshort.dystopo.areas.BlockKey, to: Int, ms: Long) = if (key.z > to) emptyList() else io.github.jasondorjeshort.dystopo.areas.BlockTiles.whole(key, minOf(to, key.holds)).let { t ->
            listOf(io.github.jasondorjeshort.dystopo.packs.HeldPart(io.github.jasondorjeshort.dystopo.areas.BlockCopy(copy, copy, t.depth(key), to, fetchedAtMs = ms), t, setOf(holder)))
        }
        private val top = if (deep) 14 else 13
        private val maps = if (!map) emptyList() else listOf(Holdings.Holding("m", Holdings.Kind.MAP, null, Holdings.Stored(8, top, everywhere), id = "map:m", parts = { part("map:m@0000000f", "map:m", it, top, 1) }))
        private val areas = if (!trip) emptyList() else listOf(Holdings.Holding("trip", Holdings.Kind.AREA, null, Holdings.Stored(8, 15, everywhere), cells = { _, z, _, _ -> z in 8..15 }, parts = { part("src/dem@2", "area:trip", it, 15, 2) }))
        val held = HeldTiles(
            maps, { areas }, { null }, { _, _ -> null }, sourceSet = true, readCopy = { _, _, _, _, _ -> null }, readMap = { _, _, z, x, y -> encode(z, x, y) },
            stampOf = { _, _, _, _, _ -> null },
        )
        private val decoded = DecodedTiles(decoder)
        private fun stored(h: HeldTile) = if (h.ofMap) "0000000f" else "${h.copy}~${h.stamp ?: 0}"
        fun look(w: PickedElevation.Window) = PickedElevation.of(listOf(w), 8, ::stored) { z, x, y -> held.find(Holdings.Role.DEM, z, x, y) }
        fun contour(tz: Int, tx: Int, ty: Int) = ContourTiles.plan(tz, tx, ty, options).readWindow.let { look(PickedElevation.Window(it.sampleZoom, it.windowX, it.windowY, it.windowSize, halo = it.halo)) }
        fun shade(tz: Int, tx: Int, ty: Int) = look(ShadeTiles.plan(tz, tx, ty, 15).let { PickedElevation.Window(it.sampleZoom, it.windowX, it.windowY, it.windowSize, halo = it.halo) })
        fun made(look: () -> PickedElevation) = PickedTile(look(), false, 8, decoded, ::stored, look, { false }, { it.areas || it.maps })
    }

    @Test
    fun aTripsNotesTakeNeitherTheLinesNorTheShadeOfTheMapUnderIt() {
        for (deep in listOf(true, false)) for ((tz, tx, ty) in listOf(Triple(12, x / 4, y / 4), Triple(13, x / 2, y / 2), Triple(14, x, y))) {
            val at = "z$tz, the map to z${if (deep) 14 else 13}"
            val alone = Noted(trip = false, deep)
            val trip = Noted(trip = true, deep)
            fun lines(n: Noted): FloatArray = n.made { n.contour(tz, tx, ty) }.let { p -> ContourTiles.sample(p.surface().pyramid, ContourTiles.plan(tz, tx, ty, options)).values.also { assertNotNull(p.keepAs(), "$at: kept, not made again on every ask") } }
            val want = lines(alone)
            assertTrue(want.none { it.isNaN() })
            assertTrue(want.contentEquals(lines(trip)), "$at: the contour tile's ground")
            fun shade(n: Noted): IntArray = n.made { n.shade(tz, tx, ty) }.surface().let { s ->
                s.depths(tz, tx, ty, ShadeTiles.TILE_SIZE).single().let { d -> ShadeTiles.plan(tz, tx, ty, d.zoom).let { p -> ShadeTiles.render(ShadeTiles.sample(s.pyramid, p), p, ShadeOptions(HillshadeMode.MULTI)).argb } }
            }
            assertTrue(shade(alone).contentEquals(shade(trip)), "$at: the shade tile")
        }
    }

    /** What is asked of the network is what it was: a tile noted is one the phone has, whatever answers in its place. */
    @Test
    fun aNotedTileIsNotAskedOfTheNetwork() {
        for (map in listOf(true, false)) {
            val trip = Noted(trip = true, map = map)
            val e = trip.contour(13, x / 2, y / 2)
            assertTrue(e.lacking.isEmpty(), "map $map: no note is taken for a tile nobody holds")
            assertFalse(PickRule(true, { true }, { _, _, _ -> false }).asks(e, inside = false), "map $map")
            val asked = ArrayList<TileId>()
            trip.made { e }.surfaceOnline(trip.held, { _, _, _ -> false }) { a, b, c -> asked += TileId(a, b, c); null }.pyramid.window(14, x * 256, y * 256, 64, 64)
            assertTrue(asked.none { it.z == 14 }, "map $map: $asked")
        }
        val before = Noted(trip = false).contour(13, x / 2, y / 2)
        assertTrue(PickRule(true, { true }, { _, _, _ -> false }).asks(before, inside = false), "with no note it is asked for")
    }

    // ---- inside a map, beside an area and at the map's rim: the picture first ----

    /** A map whose box ends with a tile that reads z13 tiles x / 4 * 2 and the next; an area's lie west of them, nothing east. */
    private fun rim(): Phone = Phone(area = { a, b, _ -> a == 13 && b == x / 4 * 2 - 1 }).apply { box = PackBounds(-123.0, 46.0, WebMercator.xToLon(x / 4 * 2 + 2.0, 13), 48.0); whole = true }
    private val atRim = PickedElevation.Window(13, x / 4 * 512 - 2, y / 4 * 512 - 2, 516, halo = 2)

    @Test
    fun insideAMapATileBesideAnAreaDoesNotWaitForWhatLiesPastTheMap() {
        val phone = rim()
        val look = { phone.look(atRim) }
        val e = look()
        assertTrue(e.areas && e.lacking.any { it.x == x / 4 * 2 + 2 }, "an area beside it, and nobody holds what is past the map")
        val t = phone.ruled(allowed = true, w = look)
        assertFalse(t.asks, "made at once")
        // No fade toward what is only not here yet: the tile beside it, which asks, reads this ground as it is held too.
        val own = t.surface().tile(13, x / 4 * 2 + 1, y / 4 * 2)!!
        for (i in listOf(0, 128, 230, 250, 255)) assertEquals(ground((x / 4 * 2 + 1 + (i + 0.5) / 256) / 8192, (y / 4 * 2 + 128.5 / 256) / 8192, 13), own[128 * 256 + i], 0.01f, "cell $i")
        assertEquals(t.name, t.keepAs())
        // Once the tile past the map is held the made one goes by another name: its last cells are that tile's.
        phone.browsed = { a, b, _ -> a == 13 && b == x / 4 * 2 + 2 }
        assertNull(t.keepAs(), "it came meanwhile")
        val then = phone.ruled(allowed = true, w = look)
        assertFalse(then.asks)
        assertEquals(look().name, then.name)
    }

    @Test
    fun withoutTheNetworkTheSameTileFadesAsWhatIsDrawnPastTheMapDoes() {
        val phone = rim()
        val look = { phone.look(atRim) }
        val t = phone.ruled(allowed = false, w = look)
        assertFalse(t.asks)
        val own = t.surface().tile(13, x / 4 * 2 + 1, y / 4 * 2)!!
        assertTrue(abs(own[128 * 256 + 255] - ground((x / 4 * 2 + 1 + 255.5 / 256) / 8192, (y / 4 * 2 + 128.5 / 256) / 8192, 13)) > 5f, "into the wider zoom")
        assertNotEquals(t.name, phone.ruled(allowed = true, w = look).name, "two tiles, two names")
    }

    /** A shade tile across the map's box, whose edge tiles were looked at online too: the viewed copies answer there, and nobody holds what lies past them. */
    private fun viewedRim(): Phone = rim().apply {
        box = PackBounds(-123.0, 46.0, WebMercator.xToLon(x / 4 * 2 + 1.5, 13), 48.0) // through the middle of the tile's east half
        viewed = { a, b, _ -> a == 13 && b == x / 4 * 2 + 1 }
    }

    @Test
    fun aViewedCopyWithTheMapsOwnBytesIsTheMaps() {
        val phone = viewedRim()
        val asked = ArrayList<TileId>()
        phone.mapsOwn = { h -> asked += TileId(h.z, h.x, h.y); h.how == HeldTile.How.BROWSED }
        val look = { phone.look(atRim) }
        val e = look()
        assertTrue(e.areas && e.lacking.any { it.x == x / 4 * 2 + 2 }, "an area beside it, and nobody holds what is past the map")
        val t = phone.ruled(allowed = true, w = look)
        assertFalse(t.asks, "made at once")
        assertEquals(t.name, t.keepAs())
        assertTrue(asked.containsAll((0..1).map { TileId(13, x / 4 * 2 + 1, y / 4 * 2 + it) }), "asked of each, so that each is compared: $asked")
        // With no area near, the maps make it alone, as before anyone looked at their edge online.
        phone.area = { _, _, _ -> false }
        val rule = phone.rule(true).over(look(), inside = true)
        assertTrue(rule.onlyMaps(look(), true))
        assertFalse(rule.ours(look(), inside = true, near = true))
    }

    /** Where no map takes the tile the answer changes nothing: nothing is looked up or compared for it, however much is looked at. */
    @Test
    fun farFromAnyMapNoViewedCopyIsAskedAbout() {
        val phone = Phone(browsed = { a, _, _ -> a == 13 }, map = null)
        val asked = ArrayList<TileId>()
        phone.mapsOwn = { h -> asked += TileId(h.z, h.x, h.y); true }
        val look = { phone.look(atRim) }
        val t = phone.ruled(allowed = true, inside = false, w = look)
        assertFalse(t.asks, "all is held")
        assertEquals(t.name, t.keepAs())
        assertEquals(emptyList<TileId>(), asked)
        phone.ruled(allowed = true, inside = true, w = look)
        assertTrue(asked.isNotEmpty())
    }

    @Test
    fun aViewedCopyWithOtherBytesStillAsks() {
        val phone = viewedRim()
        val look = { phone.look(atRim) }
        assertTrue(phone.ruled(allowed = true, w = look).asks)
        assertFalse(phone.ruled(allowed = false, w = look).asks)
        // One of the two with the map's bytes is not enough.
        phone.mapsOwn = { h -> h.how == HeldTile.How.BROWSED && h.y == y / 4 * 2 }
        assertTrue(phone.ruled(allowed = true, w = look).asks)
        // Compared while the tile is being made: its own answer stays.
        phone.mapsOwn = { false }
        val rule = phone.rule(true).over(look(), inside = true)
        phone.mapsOwn = { h -> h.how == HeldTile.How.BROWSED }
        assertTrue(rule.asks(look(), true))
    }

    @Test
    fun aTileThatTheMapsDoNotMakeAsksAsBefore() {
        val phone = rim()
        val look = { phone.look(atRim) }
        assertTrue(phone.ruled(allowed = true, inside = false, w = look).asks, "partly past the map")
        phone.area = { a, b, _ -> a == 13 && b == x / 4 * 2 }
        assertTrue(phone.ruled(allowed = true, w = look).asks, "over an area's ground")
        assertFalse(phone.ruled(allowed = false, w = look).asks)
        assertFalse(PickRule(false, { true }, { _, _, _ -> false }).asks(look(), true), "no source set")
        // Inside the map with nothing of an area's near, the map makes it alone.
        phone.area = { _, _, _ -> false }
        assertFalse(PickRule(true, { true }, { _, _, _ -> false }).ours(look(), inside = true, near = true))
    }

    // ---- the decoded tiles ----

    @Test
    fun aDecodedTileIsReadOnceAndAMissingOneIsAskedForAgain() {
        val d = DecodedTiles(decoder, keep = 2)
        var reads = 0
        fun get(key: String, bytes: ByteArray? = encode(14, x, y), stays: Boolean = true) = d.get(key) { reads++; bytes?.let { it to stays } }
        val a = get("a")
        assertSame(a, get("a"))
        assertEquals(1, reads)
        assertNull(get("b", null))
        assertNotNull(get("b"), "it came")
        get("c", stays = false)
        get("c", stays = false)
        assertEquals(5, reads, "one that will be sharpened is not remembered")
        assertTrue(d.trimMemory() > 0)
        get("a")
        assertEquals(6, reads)
    }

    @Test
    fun theBandIsTheMapsOwn() {
        // The ground looked at round a tile covers the band the fading reads.
        val w = PickedElevation.Window(14, x * 256, y * 256, 256)
        val m = EdgeBlend.BAND_M / WebMercator.metersPerPixel(46.85, 14)
        assertTrue(m in 40.0..60.0, "$m cells")
        assertEquals(9, Phone(map = null).look(w).lacking.size, "the tile and the eight round it")
    }
}
