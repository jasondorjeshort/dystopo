package io.github.jasondorjeshort.dystopo.dem

import io.github.jasondorjeshort.dystopo.geo.MercatorWindow
import io.github.jasondorjeshort.dystopo.geo.WebMercator
import io.github.jasondorjeshort.dystopo.packs.PackBounds
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** T340: [MergedTerrain], the terrain read cell by cell: the finest map, a coarser one where it ends, then the online source. */
class MergedTerrainTest {
    private val z = 12

    /** A window of [size] cells whose middle is ([lat], [lon]). */
    private fun window(lat: Double, lon: Double, size: Int = 64): MercatorWindow {
        val gx = (WebMercator.lonToX(lon, z) * 256).toInt()
        val gy = (WebMercator.latToY(lat, z) * 256).toInt()
        return MercatorWindow(z, gx - size / 2, gy - size / 2, size, size)
    }

    /** The coarse map's box (a public Rainier-sized box), the fine one inside it. */
    private val wideBox = PackBounds(-121.95, 46.68, -121.45, 46.98)
    private val fineBox = PackBounds(-121.82, 46.80, -121.68, 46.90)

    /**
     * A source answering [value] in every cell for which [has] is true (by the cell's centre), NaN elsewhere; [asked] records
     * each window it was asked for.
     */
    private fun source(name: String, maxZoom: Int, box: PackBounds?, value: Float, reach: PackBounds? = box, asked: MutableList<MercatorWindow> = ArrayList(), has: (Double, Double) -> Boolean = { _, _ -> true }) =
        ElevationSource(name, maxZoom, box, reach) { w ->
            asked += w
            ElevationGrid(w.width, w.height, w.cellSizeMeters, FloatArray(w.width * w.height) { k -> if (has(w.latAt(k / w.width), w.lonAt(k % w.width))) value else Float.NaN })
        }

    private fun cellAt(w: MercatorWindow, g: ElevationGrid, lat: Double, lon: Double): Float {
        val i = (WebMercator.lonToX(lon, z) * 256).toInt() - w.x0
        val j = (WebMercator.latToY(lat, z) * 256).toInt() - w.y0
        return g.values[j * w.width + i]
    }

    @Test
    fun theFineMapWinsInsideItAndTheCoarseOneWhereItEnds() {
        // A window over the fine map's south edge: north of it the fine map, south of it the wide one.
        val w = window(46.80, -121.75)
        val t = MergedTerrain.Tally()
        val g = MergedTerrain.read(w, listOf(source("wide", 11, wideBox, 1f), source("fine", 14, fineBox, 2f)), t)
        assertEquals(2f, cellAt(w, g, 46.805, -121.75))
        assertEquals(1f, cellAt(w, g, 46.795, -121.75))
        assertEquals(listOf("fine", "wide"), t.cells.keys.toList())
        assertTrue(t.complete)
    }

    @Test
    fun aCellMissingInTheFineMapIsFilledByTheCoarseOne() {
        val w = window(46.85, -121.76)
        val hole = { lat: Double, lon: Double -> !(lat in 46.849..46.851 && lon in -121.762..-121.758) }
        val t = MergedTerrain.Tally()
        val g = MergedTerrain.read(w, listOf(source("fine", 14, fineBox, 2f, has = hole), source("wide", 11, wideBox, 1f)), t)
        assertEquals(1f, cellAt(w, g, 46.85, -121.76), "the fine map's hole read from the wide map")
        assertEquals(2f, cellAt(w, g, 46.855, -121.75))
        assertTrue((t.cells["wide"] ?: 0) > 0 && (t.cells["fine"] ?: 0) > 0)
    }

    @Test
    fun aCellMissingInBothIsFilledOnlineWhenAllowedAndNoDataWhenNot() {
        val w = window(46.85, -121.76)
        val hole = { lat: Double, lon: Double -> !(lat in 46.849..46.851 && lon in -121.762..-121.758) }
        val maps = listOf(source("fine", 14, fineBox, 2f, has = hole), source("wide", 11, wideBox, 1f, has = hole))
        val online = MergedTerrain.Tally()
        val g = MergedTerrain.read(w, maps + source("net", 14, null, 3f), online)
        assertEquals(3f, cellAt(w, g, 46.85, -121.76))
        assertTrue(online.online && online.complete)
        val offline = MergedTerrain.Tally()
        val g2 = MergedTerrain.read(w, maps, offline)
        assertTrue(cellAt(w, g2, 46.85, -121.76).isNaN())
        assertFalse(offline.online)
        assertTrue(offline.missing > 0 && !offline.complete)
    }

    @Test
    fun aCoarsePrimaryMapListedFirstDoesNotWinInsideTheFineOne() {
        // The caller's list puts the wide map first (the map chosen last); the read orders by depth.
        val w = window(46.85, -121.76)
        val g = MergedTerrain.read(w, listOf(source("wide-primary", 11, wideBox, 1f), source("fine", 14, fineBox, 2f)))
        assertTrue(g.values.all { it == 2f })
        assertEquals(listOf("fine", "wide-primary"), MergedTerrain.order(listOf(source("wide-primary", 11, wideBox, 1f), source("fine", 14, fineBox, 2f), source("net", 15, null, 3f))).map { it.name }.take(2))
        assertEquals("net", MergedTerrain.order(listOf(source("net", 15, null, 3f), source("wide", 11, wideBox, 1f))).last().name, "the online source is last whatever its depth")
    }

    @Test
    fun aWindowInsideTheFineMapNeverAsksTheCoarseMapOrTheNetwork() {
        val w = window(46.85, -121.76, size = 32)
        val wideAsked = ArrayList<MercatorWindow>()
        val netAsked = ArrayList<MercatorWindow>()
        MergedTerrain.read(w, listOf(source("fine", 14, fineBox, 2f), source("wide", 11, wideBox, 1f, asked = wideAsked), source("net", 14, null, 3f, asked = netAsked)))
        assertTrue(wideAsked.isEmpty() && netAsked.isEmpty())
    }

    @Test
    fun insideTheBandTheCoarseMapIsReadAndBlended() {
        // T357: a small window 100 m inside the fine map's south edge, inside the band: the wide map is asked too, and each
        // cell is the fine map's value at EdgeBlend.weight and the wide map's for the rest.
        val w = window(46.80 + 100 / EdgeBlend.M_PER_DEG, -121.75, size = 4)
        val wideAsked = ArrayList<MercatorWindow>()
        val t = MergedTerrain.Tally()
        val g = MergedTerrain.read(w, listOf(source("fine", 14, fineBox, 2f), source("wide", 11, wideBox, 1f, asked = wideAsked)), t)
        assertEquals(1, wideAsked.size)
        for (k in g.values.indices) {
            val a = EdgeBlend.weight(fineBox, w.lonAt(k % w.width), w.latAt(k / w.width)).toFloat()
            assertTrue(a > 0f && a < 1f)
            assertEquals(1f + a, g.values[k], 1e-5f)
        }
        assertEquals(16L, t.cells.values.sum(), "each cell counted once, for its larger share")
        // With no band the read is the one before T357: the fine map whole inside its box, the wide map never asked.
        val before = ArrayList<MercatorWindow>()
        assertTrue(MergedTerrain.read(w, listOf(source("fine", 14, fineBox, 2f), source("wide", 11, wideBox, 1f, asked = before)), bandM = 0.0).values.all { it == 2f })
        assertTrue(before.isEmpty())
    }

    @Test
    fun theNetworkIsAskedOnlyForTheRectangleStillMissing() {
        // Over the wide map's south edge: the network is asked for the rows south of it only.
        val w = window(46.68, -121.70)
        val netAsked = ArrayList<MercatorWindow>()
        val t = MergedTerrain.Tally()
        val g = MergedTerrain.read(w, listOf(source("wide", 11, wideBox, 1f), source("net", 14, null, 3f, asked = netAsked)), t)
        assertEquals(1, netAsked.size)
        assertTrue(netAsked[0].height < w.height && netAsked[0].width == w.width)
        assertEquals(3f, cellAt(w, g, 46.675, -121.70))
        assertEquals(1f, cellAt(w, g, 46.685, -121.70))
        assertEquals(listOf("wide", MergedTerrain.ONLINE), t.cells.keys.toList())
    }

    @Test
    fun aMapsWholeTilesPastItsBoxAnswerOfflineButAfterTheNetworkAndAfterABoxThatHoldsTheCell() {
        val reach = MergedTerrain.wholeTileReach(fineBox, 8)
        assertTrue(reach.minLat < 46.2 && reach.maxLat > 47.0, "the fine map's z8 tile reaches past its box: $reach")
        // Just south of the fine map, inside the wide one: the wide map's box wins over the fine map's margin.
        val w = window(46.79, -121.75)
        val g = MergedTerrain.read(w, listOf(source("fine", 14, fineBox, 2f, reach = reach), source("wide", 11, wideBox, 1f)))
        assertEquals(1f, cellAt(w, g, 46.785, -121.75))
        // Outside both boxes: the network first, then the margin when there is no network.
        val far = window(46.5, -121.75)
        assertTrue(MergedTerrain.read(far, listOf(source("fine", 14, fineBox, 2f, reach = reach), source("net", 14, null, 3f))).values.all { it == 3f })
        assertTrue(MergedTerrain.read(far, listOf(source("fine", 14, fineBox, 2f, reach = reach))).values.all { it == 2f })
    }

    @Test
    fun thePointsZoomIsTheDeepestMapHoldingIt() {
        val sources = listOf(source("wide", 11, wideBox, 1f), source("fine", 14, fineBox, 2f, reach = MergedTerrain.wholeTileReach(fineBox, 8)), source("net", 15, null, 3f))
        assertEquals(14, MergedTerrain.pointZoom(sources, 46.85, -121.76, 14))
        assertEquals(11, MergedTerrain.pointZoom(sources, 46.73, -121.56, 14), "inside the wide map only")
        assertEquals(14, MergedTerrain.pointZoom(sources, 46.0, -121.7, 14), "outside both: the online source's, capped")
        assertEquals(14, MergedTerrain.pointZoom(sources.take(2), 46.5, -121.75, 14), "past the boxes, inside the fine map's tiles")
        assertNull(MergedTerrain.pointZoom(sources.take(2), 40.0, -100.0, 14))
        // T354: the online source waits behind its input; on, its deeper stored maximum counts beside the maps'.
        val stored12 = listOf(source("wide", 11, wideBox, 1f), source("net", 12, null, 3f))
        assertEquals(11, MergedTerrain.pointZoom(stored12, 46.73, -121.56, 14))
        assertEquals(12, MergedTerrain.pointZoom(stored12, 46.73, -121.56, 14, onlineByDepth = true))
    }

    @Test
    fun theOrderIsDepthThenTheNewerData() {
        // T565b: two maps of equal depth: the newer first, whatever the box or the name (T354 had the one chosen last).
        val newer = ElevationSource("z-newer", 14, wideBox, dateMs = 2) { null }
        val older = ElevationSource("a-older", 14, fineBox, dateMs = 1) { null }
        assertEquals(listOf("z-newer", "a-older"), MergedTerrain.order(listOf(older, newer)).map { it.name })
        // A deeper map still goes first.
        val deeper = ElevationSource("deeper", 15, wideBox) { null }
        assertEquals(listOf("deeper", "z-newer", "a-older"), MergedTerrain.order(listOf(older, newer, deeper)).map { it.name })
    }

    @Test
    fun theOnlineSourceStaysLastUntilItsInputIsOn() {
        val maps = listOf(source("wide", 11, wideBox, 1f), source("fine", 14, fineBox, 2f))
        val net = source("net", 12, null, 3f)
        assertEquals(listOf("fine", "wide", "net"), MergedTerrain.order(maps + net).map { it.name })
        // On (T368): by depth, after a map of equal depth.
        assertEquals(listOf("fine", "net", "wide"), MergedTerrain.order(maps + net, onlineByDepth = true).map { it.name })
        assertEquals(listOf("fine", "net"), MergedTerrain.order(listOf(source("net", 14, null, 3f), maps[1]), onlineByDepth = true).map { it.name })
        // Inside the wide map only: off, the wide map's cells; on, the online source's (it stores deeper).
        val w = window(46.73, -121.56, size = 16)
        assertTrue(MergedTerrain.read(w, maps + net).values.all { it == 1f })
        val t = MergedTerrain.Tally()
        assertTrue(MergedTerrain.read(w, maps + net, t, onlineByDepth = true).values.all { it == 3f })
        assertEquals(listOf(MergedTerrain.ONLINE), t.cells.keys.toList())
        // Inside the fine map the fine map's cells either way.
        val wf = window(46.85, -121.76, size = 16)
        assertTrue(MergedTerrain.read(wf, maps + net, onlineByDepth = true).values.all { it == 2f })
    }

    // ---- T569: the pick's order, a tile at a time ----

    private fun tileAt(lat: Double, lon: Double) = WebMercator.lonToX(lon, z).toInt() to WebMercator.latToY(lat, z).toInt()

    @Test
    fun theSourceThePickHasFirstGivesItsWholeTileAndNoOther() {
        val (x, y) = tileAt(46.85, -121.76)
        val map = source("map", 14, wideBox, 1f)
        // An area by its outline (a corner of the tile), deeper by its zooms, whose tile is drawn whole.
        val box = PackBounds(-121.765, 46.845, -121.755, 46.855)
        val area = ElevationSource("area:a", 15, box, whole = true) { w -> ElevationGrid(w.width, w.height, w.cellSizeMeters, FloatArray(w.width * w.height) { 2f }) }
        val w = MercatorWindow(z, x * 256 - 40, y * 256 - 40, 336, 336)
        fun at(g: ElevationGrid, i: Int, j: Int) = g.values[(y * 256 + j - w.y0) * w.width + (x * 256 + i - w.x0)]
        val t = MergedTerrain.Tally()
        val areaFirst = MergedTerrain.read(w, listOf(map, area), t) { _, tx, ty -> if (tx == x && ty == y) listOf(area) else listOf(map) }
        for ((i, j) in listOf(0 to 0, 255 to 0, 128 to 128, 255 to 255)) assertEquals(2f, at(areaFirst, i, j), "$i,$j")
        for ((i, j) in listOf(-1 to 0, 256 to 0, 128 to -1, 128 to 256)) assertEquals(1f, at(areaFirst, i, j), "$i,$j")
        assertEquals(1, t.windows)
        assertEquals(256L * 256, t.cells["area:a"])
        // The other way round: the map, though the area says it stores deeper.
        assertTrue(MergedTerrain.read(w, listOf(map, area)) { _, _, _ -> listOf(map) }.values.all { it == 1f })
    }

    @Test
    fun onlyTilesWhoseAnswerCanMatterAreAskedAbout() {
        val asked = ArrayList<Pair<Int, Int>>()
        val ask = { _: Int, x: Int, y: Int -> asked += x to y; emptyList<ElevationSource>() }
        val w = window(46.83, -121.75, size = 256)
        // One map as deep as the window, with the network after it: nothing to choose.
        MergedTerrain.read(w, listOf(source("map", 14, wideBox, 1f), source("net", 14, null, 3f)), first = ask)
        assertTrue(asked.isEmpty(), "$asked")
        // A second map over it: each tile once.
        MergedTerrain.read(w, listOf(source("map", 14, wideBox, 1f), source("two", 14, wideBox, 2f)), first = ask)
        assertEquals(asked.toSet().size, asked.size)
        assertTrue(asked.size in 1..4, "$asked")
    }

    @Test
    fun theOnlineSourceKeepsItsPlaceByDepthBesideThePick() {
        val map = source("map", 11, wideBox, 1f)
        val fine = source("fine", 14, wideBox, 2f)
        val net = source("net", 12, null, 3f)
        val ordered = MergedTerrain.order(listOf(map, fine, net), onlineByDepth = true)
        assertEquals(listOf("net", "map", "fine"), MergedTerrain.putFirst(ordered, listOf(map), onlineByDepth = true).map { it.name })
        assertEquals(listOf("fine", "net", "map"), MergedTerrain.putFirst(ordered, listOf(fine, map), onlineByDepth = true).map { it.name })
        assertEquals(listOf("map", "fine", "net"), MergedTerrain.putFirst(MergedTerrain.order(listOf(map, fine, net)), listOf(map), onlineByDepth = false).map { it.name })
        assertEquals(ordered, MergedTerrain.putFirst(ordered, emptyList(), onlineByDepth = true))
    }

    /** T572d: at a zoom the map stores a source that stores deeper has no more in the tile; past the map's depth it does. */
    @Test
    fun theOnlineSourceCountsNoDeeperThanTheWindow() {
        val map = source("map", 12, wideBox, 1f)
        val net = source("net", 15, null, 3f)
        val held = ElevationSource(MergedTerrain.ONLINE, 15, null, whole = true) { null }
        for ((zoom, names) in listOf(11 to listOf("map", "net"), 12 to listOf("map", "net"), 13 to listOf("net", "map"))) {
            assertEquals(names, MergedTerrain.order(listOf(map, net), onlineByDepth = true, zoom = zoom).map { it.name }, "z$zoom")
            assertEquals(names, MergedTerrain.putFirst(listOf(map, net), listOf(map), onlineByDepth = true, zoom = zoom).map { it.name }, "z$zoom, the map first")
            // Held cells answer a shallower window as the mean of their own, at their own depth.
            assertEquals(held, MergedTerrain.order(listOf(map, held), onlineByDepth = true, zoom = zoom).first(), "z$zoom, held")
        }
        fun cell(z: Int) = MercatorWindow(z, (WebMercator.lonToX(-121.76, z) * 256).toInt(), (WebMercator.latToY(46.85, z) * 256).toInt(), 1, 1)
        assertEquals(listOf(1f, 3f), listOf(12, 13).map { MergedTerrain.read(cell(it), listOf(map, net), onlineByDepth = true).values[0] })
    }

    /** T572d: a tile past every box is asked about where a map's wide tiles reach it, and no further. */
    @Test
    fun aTilePastTheBoxesThatAMapReachesIsAskedAbout() {
        val asked = ArrayList<Pair<Int, Int>>()
        val ask = { _: Int, x: Int, y: Int -> asked += x to y; emptyList<ElevationSource>() }
        val fine = source("fine", 14, fineBox, 2f, reach = MergedTerrain.wholeTileReach(fineBox, 8))
        MergedTerrain.read(window(46.5, -121.75, size = 16), listOf(fine, source("net", 14, null, 3f)), first = ask)
        assertTrue(asked.isNotEmpty())
        asked.clear()
        MergedTerrain.read(window(40.0, -100.0, size = 16), listOf(fine, source("net", 14, null, 3f)), first = ask)
        assertTrue(asked.isEmpty(), "$asked")
    }

    @Test
    fun aWindowCutByTheOrderReadsAsItDoesWhole() {
        // The same order in every tile, said with lists that differ: the values and the 300 m fade are the same.
        val (x, y) = tileAt(46.86, -121.80)
        val w = MercatorWindow(z, x * 256 - 30, y * 256 - 30, 600, 500)
        val fine = ElevationSource("fine", 14, fineBox) { v -> ElevationGrid(v.width, v.height, v.cellSizeMeters, FloatArray(v.width * v.height) { k -> (v.x0 + k % v.width).toFloat() }) }
        val wide = ElevationSource("wide", 14, wideBox, dateMs = -1) { v -> ElevationGrid(v.width, v.height, v.cellSizeMeters, FloatArray(v.width * v.height) { k -> (v.y0 + k / v.width).toFloat() }) }
        val whole = MergedTerrain.read(w, listOf(fine, wide))
        val cut = MergedTerrain.read(w, listOf(fine, wide)) { _, tx, ty -> if ((tx + ty) % 2 == 0) listOf(fine, wide) else listOf(fine) }
        assertTrue(whole.values.contentEquals(cut.values))
    }

    @Test
    fun onceThereIsAnAreaEveryTileIsAskedAboutPastItsBoxToo() {
        // The area's box lies far from the window; its cells may reach it all the same.
        val area = ElevationSource("area:a", 14, PackBounds(-120.9, 46.2, -120.8, 46.3), whole = true) { w -> ElevationGrid(w.width, w.height, w.cellSizeMeters, FloatArray(w.width * w.height) { 2f }) }
        val g = MergedTerrain.read(window(46.83, -121.75, size = 64), listOf(source("map", 14, wideBox, 1f), area)) { _, _, _ -> listOf(area) }
        assertTrue(g.values.all { it == 2f })
    }

    @Test
    fun aTileTheMapsBoxCutsIsAskedAbout() {
        val (x, y) = tileAt(46.85, -121.76)
        val edge = WebMercator.xToLon(x + 0.5, z) // the box ends in the middle of the tile
        val map = source("map", 14, PackBounds(-122.5, 46.0, edge, 47.5), 1f)
        val net = source("net", 14, null, 3f)
        val g = MergedTerrain.read(MercatorWindow(z, x * 256, y * 256, 256, 256), listOf(map, net)) { _, _, _ -> listOf(net) }
        assertTrue(g.values.all { it == 3f })
    }

    /** T572d: past its box, a map whose whole tiles go first is read once: what is missing after that it does not have. */
    @Test
    fun aMapAskedFirstPastItsBoxIsNotReadTwiceForTheSameCells() {
        val (x, y) = tileAt(46.60, -121.70)
        val w = MercatorWindow(z, x * 256, y * 256, 64, 64) // one tile, past the box, within the map's reach
        val asked = ArrayList<MercatorWindow>()
        val split = w.lonAt(32) // the map's file has the west half alone
        val fine = source("fine", 14, fineBox, 2f, reach = MergedTerrain.wholeTileReach(fineBox, 8), asked = asked) { _, lon -> lon < split }
        val wide = ElevationSource("fine", 10, fineBox, fine.reach, whole = true, read = fine.read)
        val g = MergedTerrain.read(w, listOf(fine)) { _, _, _ -> listOf(wide) }
        assertEquals(List(64 * 64) { k -> if (k % 64 < 32) 2f else Float.NaN }, g.values.toList())
        assertEquals(64 * 64, asked.sumOf { it.width * it.height }, "each cell asked of the map once: ${asked.map { "${it.width}x${it.height}" }}")
    }

    /** T572d: and a map that did not go first still fills from its reach what the first one lacks. */
    @Test
    fun aMapNotAskedFirstStillFillsFromItsReach() {
        val (x, y) = tileAt(46.60, -121.70)
        val w = MercatorWindow(z, x * 256, y * 256, 64, 64)
        val split = w.lonAt(32)
        val reach = MergedTerrain.wholeTileReach(fineBox, 8)
        val fine = source("fine", 14, fineBox, 2f, reach = reach)
        val other = source("other", 14, fineBox, 5f, reach = reach) { _, lon -> lon < split }
        val wide = ElevationSource("other", 10, fineBox, reach, whole = true, read = other.read)
        val g = MergedTerrain.read(w, listOf(fine, other)) { _, _, _ -> listOf(wide) }
        assertEquals(List(64 * 64) { k -> if (k % 64 < 32) 5f else 2f }, g.values.toList())
        assertTrue(MergedTerrain.read(w, listOf(fine)) { _, _, _ -> emptyList() }.values.all { it == 2f }, "nothing named first")
    }
}
