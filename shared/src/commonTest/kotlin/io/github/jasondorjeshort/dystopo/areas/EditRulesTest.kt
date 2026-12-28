package io.github.jasondorjeshort.dystopo.areas

import io.github.jasondorjeshort.dystopo.areas.EditRules.RefusalReason
import io.github.jasondorjeshort.dystopo.boundaries.Countries
import io.github.jasondorjeshort.dystopo.boundaries.Regions
import io.github.jasondorjeshort.dystopo.packs.PackBounds
import io.github.jasondorjeshort.dystopo.routing.RoadsLayer
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * T462: the editor's rules, pure: an edit's adds and frees over a grown and a shrunk shape at `rainier`, each refusal, and Washington's polygon and size from T447's mask. Public places only.
 */
class EditRulesTest {
    /** The `rainier` test area's box (areas.json). */
    private val rainier = PackBounds(-121.86, 46.78, -121.66, 46.93)

    private fun ring(s: Double, w: Double, n: Double, e: Double) = listOf(AreaPoint(s, w), AreaPoint(s, e), AreaPoint(n, e), AreaPoint(n, w))

    private fun full(shape: AreaShape) = AreaOfInterest(shape, 8, 15, "Rainier").at(AreaDetail.FULL)

    // --- Adds and frees ---

    private val src = "10.0.2.2_8765"
    private val u = WantUnion(src, demMinZoom = 6)
    private val west = AreaOfInterest(AreaShape.Polygon(listOf(ring(46.78, -121.86, 46.93, -121.74))), 8, 14, "Rainier west")

    private fun want(id: String, a: AreaOfInterest, ask: Ask = Ask.USER, progress: Map<String, Any?> = emptyMap()) =
        Want(id, a.name ?: id, 0L, listOf(ask), a.shape, ZoomTriple.of(a), progress = progress)

    private fun cellsAt(a: AreaOfInterest) = u.cellsOf(want("w00000000000000ff", a))

    @Test
    fun aGrownRainierShapeAddsOnlyTheNewCellsAndFreesNothing() {
        val a = want("w0000000000000001", west)
        val held = u.cellsOf(a)
        val grown = west.copy(shape = AreaShape.Polygon(listOf(ring(46.78, -121.86, 46.93, -121.66))))
        val e = EditRules.editSize(u, listOf(a), a.id, grown, held)
        val expected = Cells.minus(cellsAt(grown), held)
        assertEquals(expected, e.fetch)
        assertTrue(!e.fetch.isEmpty)
        assertEquals(u.bytes(expected), e.addsBytes)
        assertTrue(e.free.isEmpty)
        assertEquals(0L, e.freesBytes)
    }

    @Test
    fun aShrunkRainierShapeFreesOnlyTheDroppedCellsNoOtherWantHolds() {
        val a = want("w0000000000000001", west)
        val held = u.cellsOf(a)
        val shrunk = west.copy(shape = AreaShape.Polygon(listOf(ring(46.78, -121.86, 46.93, -121.80))))
        val e = EditRules.editSize(u, listOf(a), a.id, shrunk, held)
        assertTrue(e.fetch.isEmpty)
        assertEquals(0L, e.addsBytes)
        val dropped = Cells.minus(held, cellsAt(shrunk))
        assertEquals(dropped, e.free)
        assertTrue(e.freesBytes > 0 && e.freesBytes == u.bytes(dropped))
        // Another want over the east half keeps its cells: the edit frees only what neither asks.
        val east = want("w0000000000000002", AreaOfInterest(AreaShape.Polygon(listOf(ring(46.80, -121.78, 46.92, -121.66))), 8, 14, "Rainier east"))
        val both = Cells.union(held, u.cellsOf(east))
        val e2 = EditRules.editSize(u, listOf(a, east), a.id, shrunk, both)
        assertEquals(Cells.minus(dropped, u.cellsOf(east)), e2.free)
        assertTrue(e2.freesBytes < e.freesBytes)
        assertTrue(WantUnion.intersect(e2.free, u.cellsOf(east)).isEmpty)
    }

    @Test
    fun aPackBackedShapeGrownFetchesTilesForTheAddedCellsOutsideThePackOnly() {
        val box = full(AreaShape.Box(-121.86, 46.78, -121.74, 46.93))
        val user = want("w0000000000000001", box.withZooms(8, 14))
        // The pack behind it, wider than the want: its whole cells are never fetched as tiles.
        val packBox = PackBounds(-122.20, 46.60, -121.50, 47.10)
        val pack = Want("w0000000000000009", "rainier", 0L, listOf(Ask.USER), AreaShape.Box(packBox.minLon, packBox.minLat, packBox.maxLon, packBox.maxLat), storedDepths = WantDepths(14, 8, 14), pack = "rainier")
        val wants = listOf(user, pack)
        val held = u.fetchOf(user, wants, CellSet.EMPTY) // what the pack-backed want holds as tiles: none of the pack's whole cells
        val grown = box.withZooms(8, 14).copy(shape = AreaShape.Box(-121.86, 46.78, -121.30, 46.93))
        val withPack = EditRules.editSize(u, wants, user.id, grown, held)
        val noPack = EditRules.editSize(u, listOf(user), user.id, grown, u.cellsOf(user))
        assertTrue(!withPack.fetch.isEmpty, "the cells east of the pack are fetched")
        assertTrue(withPack.addsBytes < noPack.addsBytes, "${withPack.addsBytes} < ${noPack.addsBytes}")
        // No z14 cell wholly inside the pack is fetched; the added ones east of it are.
        withPack.fetch.forEach { c ->
            if (c.key.z == 14 && c.key.route == AreaManifest.ROUTE_OSM) {
                val west = (c.key.cx shl 3).toDouble() / (1 shl 14) * 360 - 180
                val east = ((c.key.cx + 1) shl 3).toDouble() / (1 shl 14) * 360 - 180
                assertTrue(east > packBox.maxLon || west < packBox.minLon, "z14 cell ${c.key} lies across or past the pack's edge")
            }
        }
        assertTrue(withPack.free.isEmpty)
    }

    // --- The refusals ---

    @Test
    fun eachRefusal() {
        val drawn = want("w0000000000000001", west)
        assertNull(EditRules.refusal(drawn))
        // A record this build keeps opaque: it needs a newer app.
        val opaque = Want.opaqueOf(linkedMapOf("id" to "w0000000000000002", "name" to "Rainier", "bounds" to rainier.toList(), "maxZoom" to 14L, "version" to 9L), "want version 9")
        assertEquals(RefusalReason.NEEDS_NEWER_APP, EditRules.refusal(opaque)?.reason)
        // A pack's own want.
        val pack = Want("w0000000000000003", "rainier", 0L, listOf(Ask.USER), AreaShape.Box(rainier.minLon, rainier.minLat, rainier.maxLon, rainier.maxLat), storedDepths = WantDepths(14, 8, 14), pack = "rainier")
        assertEquals(RefusalReason.PACK, EditRules.refusal(pack)?.reason)
        // A trip's corridor, with its trip for the sentence.
        val corridor = AreaOfInterest(AreaShape.Corridor(listOf(AreaPoint(46.78, -121.86), AreaPoint(46.93, -121.66)), 500.0), 8, 15, "Rainier loop")
        val trip = EditRules.refusal(want("w0000000000000004", corridor, Ask.trip("t4c1")))
        assertEquals(RefusalReason.TRIP_CORRIDOR, trip?.reason)
        assertEquals("t4c1", trip?.tripId)
        // A country, and a state, picked by name.
        val ch = Countries.byCode("CHE")!!
        val che = AreaOfInterest(AreaShape.Polygon(ch.rings.map { AreaOfInterest.openRing(it) }, ch.toleranceM), 8, 15, ch.name).at(AreaDetail.MEDIUM)
        val country = EditRules.refusal(want("w0000000000000005", che))
        assertEquals(RefusalReason.NAMED_REGION, country?.reason)
        assertEquals(EditRules.Named(EditRules.Named.Kind.COUNTRY, "CHE", ch.name), country?.named)
        val wa = EditRules.stateArea(Regions.byId("US-WA")!!, AreaDetail.MEDIUM, demMinZoom = 6)!!.area
        val state = EditRules.refusal(want("w0000000000000006", wa))
        assertEquals(RefusalReason.NAMED_REGION, state?.reason)
        assertEquals("US-WA", state?.named?.id)
        // A country's roads row: asked by the roads, or the country picked at the roads' detail (the same record).
        val row = RoadsLayer.roadsArea(ch)!!
        assertEquals(RefusalReason.ROADS_ROW, EditRules.refusal(want("w0000000000000007", row, Ask.roads()))?.reason)
        val picked = EditRules.refusal(want("w0000000000000008", row))
        assertEquals(RefusalReason.ROADS_ROW, picked?.reason)
        assertEquals("CHE", picked?.named?.id)
        // A "Main roads only" area of a drawn shape is the user's to edit.
        assertNull(EditRules.refusal(want("w0000000000000009", west.at(AreaDetail.ROADS))))
        // Downloading (by its progress, or as the app says) and being removed.
        val busy = want("w000000000000000a", west, progress = mapOf("state" to "downloading"))
        assertEquals(RefusalReason.DOWNLOADING, EditRules.refusal(busy)?.reason)
        assertEquals(RefusalReason.DOWNLOADING, EditRules.refusal(drawn, downloading = true)?.reason)
        assertEquals(RefusalReason.REMOVING, EditRules.refusal(drawn, removing = true)?.reason)
        // A lasting reason comes before a passing one: a country downloading is refused as a country.
        assertEquals(RefusalReason.NAMED_REGION, EditRules.refusal(want("w000000000000000b", che), downloading = true)?.reason)
    }

    // --- A state's polygon and size ---

    @Test
    fun washingtonsPolygonAndSize() {
        val region = Regions.byId("US-WA")!!
        val s = EditRules.stateArea(region, AreaDetail.MEDIUM, demMinZoom = 6)!!
        val poly = s.area.shape as AreaShape.Polygon
        // Written as a country is: the open rings, the outline's tolerance as the buffer, an `a` id, the region's name.
        assertEquals(region.rings.map { AreaOfInterest.openRing(it) }, poly.rings)
        assertEquals(Regions.toleranceM, poly.bufferM)
        assertTrue(s.area.id.startsWith("a"))
        assertEquals("Washington", s.area.name)
        assertEquals(AreaDetail.MEDIUM, AreaDetail.of(s.area))
        assertEquals(EditRules.Named(EditRules.Named.Kind.STATE, "US-WA", "Washington"), s.named)
        // Stored and read back (a want's shape is kept at 7 decimals), it is still found as Washington.
        val stored = Want.parse(want("w0000000000000001", s.area).json())
        assertEquals(s.named, EditRules.namedOf(stored.shape!!))
        // The size from the mask: its tiles at z11, their ancestors above, four under each per zoom below.
        val mask = region.mask.tiles
        assertEquals(11, mask.z)
        assertEquals(mask.size.toLong(), s.osmTiles[11])
        assertEquals(mask.ancestors(1).size.toLong(), s.osmTiles[10])
        assertEquals(mask.size.toLong() * 64, s.osmTiles[14])
        assertEquals((8..14).toList(), s.osmTiles.keys.sorted())
        assertEquals((6..13).toList(), s.demTiles.keys.sorted(), "medium detail: elevation from the source's lowest zoom to z13")
        assertEquals(mask.size.toLong() * 16, s.demTiles[13])
        // Near the polygon's own cover (the mask's buffer stands in for the manifest's margin; T447's overreach).
        val cover = TileCover.of(s.area, 11, 1).size.toLong()
        assertTrue(abs(s.osmTiles.getValue(11) - cover) < cover / 5, "mask ${s.osmTiles[11]} against cover $cover at z11")
        // Far past the direct-mode cap: Washington is saved in parts without a server (ADR 0074, T447b's line).
        assertTrue(AreaLimit.overDirectCap(s.vectorTiles))
        assertEquals(s.vectorBytes + s.demTiles.entries.sumOf { (z, n) -> n * AreaManifest.estimate(AreaManifest.ROUTE_DEM, z) }, s.bytes)
        // At full detail it is a version 2 manifest (no elevation cap), with elevation to z15.
        val f = EditRules.stateArea(region, AreaDetail.FULL, demMinZoom = 6)!!
        assertEquals(2, f.area.manifestVersion)
        assertEquals(mask.size.toLong() * 256, f.demTiles[15])
        assertNotNull(f.json()["bytes"])
    }
}
