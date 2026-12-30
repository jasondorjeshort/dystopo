package io.github.jasondorjeshort.dystopo.app.areas

import io.github.jasondorjeshort.dystopo.areas.AreaAsk
import io.github.jasondorjeshort.dystopo.areas.AreaDetail
import io.github.jasondorjeshort.dystopo.areas.AreaManifest
import io.github.jasondorjeshort.dystopo.areas.AreaShape
import io.github.jasondorjeshort.dystopo.areas.Blocks
import io.github.jasondorjeshort.dystopo.packs.PackBounds
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** T153, T574: "Download this area" on the view: the detail chosen for the view, and a box as the polygon the editor and the plans use. */
class RegionPickerTest {
    /** A z6 phone view over Washington: about 4.5 by 6.7 degrees. */
    private val stateView = PackBounds(-122.9, 44.0, -118.4, 50.7)

    @Test
    fun theViewsZoomChoosesTheDetail() {
        // The coordinator, 2026-12-25: at Full an area of tiles is several times the map it replaces, so only a view of a few km opens there.
        assertEquals(DETAIL_FULL, regionDetail(12.0), "a view of a few km opens at full detail")
        assertEquals(DETAIL_FULL, regionDetail(16.0))
        assertEquals(DETAIL_MEDIUM, regionDetail(11.9))
        assertEquals(DETAIL_MEDIUM, regionDetail(10.0))
        assertEquals(DETAIL_MEDIUM, regionDetail(8.0), "T170: a county view")
        assertEquals(DETAIL_LESS, regionDetail(7.9))
        assertEquals(DETAIL_LESS, regionDetail(6.0), "a state view opens at less detail")
    }

    /** What the button opens with on a 411 by 891 dp phone at Mount Rainier, 150 dp of controls at the top and 130 at the bottom: all the user saw between them. */
    @Test
    fun aViewOfRainierOpensAtADownloadOfTensOfMegabytes() {
        val pane = Pane(411f, 891f, 1f)
        fun line(zoom: Double, detail: String = regionDetail(zoom)): String {
            val now = EditorCamera(46.853, -121.76, zoom)
            val o = opening(now.corners(seenBand(pane, 150f, 130f), pane), zoom, 0.0, pane, viewBand(411f, 891f, 150f, 1f), 1.0) { now.corners(viewBand(411f, 891f, 150f, 1f), pane) }!!
            val a = regionArea(AreaDraw.area(o.ring).bounds, AreaDetail.byKey(detail)!!, null)
            return fetchLine(areaFetch(Blocks.wanted(listOf(AreaAsk.of(a)), Blocks.ELEVATION_TOP), null))
        }
        assertEquals(
            listOf("Downloads about 39 MB (970 tiles)", "Downloads about 26 MB (646 tiles)", "Downloads about 42 MB (354 tiles)", "Downloads about 308 MB (2,730 tiles)", "Downloads about 118 MB (1,246 tiles)"),
            listOf(line(10.0), line(11.0), line(12.0), line(10.0, DETAIL_FULL), line(11.0, DETAIL_FULL)),
        )
    }

    /** T589: a box asked for by a route is downloaded as its rectangle, its zooms and the cap of its elevation kept. */
    @Test
    fun aBoxIsDownloadedAsItsRectangle() {
        val box = io.github.jasondorjeshort.dystopo.areas.AreaOfInterest(AreaShape.Box(-121.8, 46.8, -121.7, 46.9), 9, 14, "Rainier").withZooms(9, 14, 13)
        val a = AreaDownload.tiled(box)
        assertTrue(a.shape is AreaShape.Polygon)
        assertEquals(listOf<Any?>(9, 14, 13, "Rainier"), listOf(a.minZoom, a.maxZoom, a.demMaxZoom, a.name))
        assertEquals(box.bounds.toList(), a.bounds.toList())
        assertEquals(a, AreaDownload.tiled(a))
    }

    @Test
    fun aBoxIsAPolygonWithNoSpanCap() {
        val full = regionArea(stateView, AreaPicker.FULL_MAX_ZOOM, "Washington")
        val less = regionArea(stateView, AreaPicker.LESS_MAX_ZOOM, null)
        assertTrue(full.shape is AreaShape.Polygon, "a polygon: AreaDownload plans it")
        assertEquals(8 to 15, full.minZoom to full.maxZoom)
        assertEquals(8 to 13, less.minZoom to less.maxZoom)
        assertEquals("Washington", full.name)
        val b = full.bounds
        assertEquals(stateView.minLon, b.minLon, 1e-9)
        assertEquals(stateView.maxLat, b.maxLat, 1e-9)
        // T152's rows: less detail is a small share of full detail over a state.
        val fullTiles = AreaManifest.tileItems(full, 6..15, 8..14).sumOf { it.count.toLong() }
        val lessTiles = AreaManifest.tileItems(less, 6..13, 8..13).sumOf { it.count.toLong() }
        assertTrue(lessTiles in 1 until fullTiles / 5, "$lessTiles less, $fullTiles full")
        assertFailsWith<IllegalArgumentException> { regionRing(PackBounds(170.0, 10.0, -170.0, 11.0)) }
    }
}
