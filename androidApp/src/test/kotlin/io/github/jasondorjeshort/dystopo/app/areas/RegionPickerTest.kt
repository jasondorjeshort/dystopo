package io.github.jasondorjeshort.dystopo.app.areas

import io.github.jasondorjeshort.dystopo.areas.AreaDetail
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
        // The coordinator, 2026-12-25: at Full an area of tiles is several times the map it replaces, so only a view of a few km opens there.
        assertEquals(DETAIL_FULL, regionDetail(12.0), "a view of a few km opens at full detail")
        assertEquals(DETAIL_FULL, regionDetail(16.0))
        assertEquals(DETAIL_MEDIUM, regionDetail(11.9))
        assertEquals(DETAIL_MEDIUM, regionDetail(10.0))
        assertEquals(DETAIL_MEDIUM, regionDetail(8.0), "T170: a county view")
        assertEquals(DETAIL_LESS, regionDetail(7.9))
        assertEquals(DETAIL_LESS, regionDetail(6.0), "a state view opens at less detail")
    }

    /** What the button opens with on a 411 by 891 dp phone at Mount Rainier: the polygon of a z10, a z11 and a z12 view. */
    @Test
    fun aViewOfRainierOpensAtADownloadOfTensOfMegabytes() {
        fun line(zoom: Double, box: PackBounds): String {
            val a = regionArea(box, AreaDetail.byKey(regionDetail(zoom))!!, null)
            return fetchLine(areaFetch(AreaManifest.tileItems(a, a.demZooms(6, 15), a.osmZooms(14)), "s", direct = false, held = null))
        }
        assertEquals("Downloads about 80 MB (1,382 tiles)", line(10.0, PackBounds(-121.8447, 46.8111, -121.6753, 46.9617)), "at Full 2,054 tiles, 183 MB")
        assertEquals("Downloads about 56 MB (886 tiles)", line(11.0, PackBounds(-121.8023, 46.8321, -121.7177, 46.9074)), "at Full 1,222 tiles, 107 MB")
        assertEquals("Downloads about 67 MB (726 tiles)", line(12.0, PackBounds(-121.7812, 46.8425, -121.7388, 46.8802)))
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
