package io.github.jasondorjeshort.dystopo.app.areas

import io.github.jasondorjeshort.dystopo.areas.AreaManifest
import io.github.jasondorjeshort.dystopo.areas.AreaShape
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
        assertEquals(DETAIL_FULL, regionDetail(12.0), "a city view opens at full detail")
        assertEquals(DETAIL_FULL, regionDetail(REGION_FULL_FROM_ZOOM))
        assertEquals(DETAIL_MEDIUM, regionDetail(9.9), "T170: a z8 to z10 view opens at medium detail")
        assertEquals(DETAIL_MEDIUM, regionDetail(REGION_MEDIUM_FROM_ZOOM))
        assertEquals(DETAIL_LESS, regionDetail(7.9))
        assertEquals(DETAIL_LESS, regionDetail(6.0), "a state view opens at less detail")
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
