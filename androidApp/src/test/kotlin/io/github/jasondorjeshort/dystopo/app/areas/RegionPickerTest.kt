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
        assertEquals("Downloads about 98 MB (1,788 tiles)", line(10.0))
        assertEquals("Downloads about 71 MB (1,206 tiles)", line(11.0))
        assertEquals("Downloads about 100 MB (1,110 tiles)", line(12.0))
        assertEquals("Downloads about 386 MB (3,676 tiles)", line(10.0, DETAIL_FULL))
        assertEquals("Downloads about 174 MB (1,878 tiles)", line(11.0, DETAIL_FULL))
    }

    @Test
    fun theFirstRunsMapCountsItsTrailGraph() {
        // T192: the Rainier pack's ratio, 312,356 graph bytes against 2,630,059 of vector tiles.
        assertEquals(312_000L, graphEstimateBytes(2_600_000L))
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
