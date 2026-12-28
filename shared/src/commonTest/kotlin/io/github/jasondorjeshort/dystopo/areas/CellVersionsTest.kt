package io.github.jasondorjeshort.dystopo.areas

import io.github.jasondorjeshort.dystopo.boundaries.Countries
import io.github.jasondorjeshort.dystopo.pmtiles.MiniJson
import io.github.jasondorjeshort.dystopo.routing.RoadsLayer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * T443h (ADR 0060, S1; T443c's pure part): the versions per cell ([CellVersions]), the summary an older app left with a want
 * ([CellVersionSummary]), and [AreaPins]' per-cell view with T434's `shallow` kept.
 */
class CellVersionsTest {
    private val src = "10.0.2.2_8765"
    private val dem = AreaManifest.ROUTE_DEM
    private val osm = AreaManifest.ROUTE_OSM
    private val t1 = 1_762_000_000_000L
    private val t2 = 1_764_000_000_000L

    /** A box at Rainier (public), elevation and vector at 8..12. */
    private fun rainier(): AreaManifest {
        val area = AreaOfInterest(AreaShape.Box(-121.86, 46.78, -121.66, 46.93), 8, 12, "rainier")
        return AreaManifest(area.id, "rainier", area, AreaManifest.STATUS_READY, AreaManifest.tileItems(area, area.minZoom..area.maxZoom, area.minZoom..area.maxZoom))
    }

    /** Every tile of [set], row by row. */
    private fun tilesOf(set: TileSet): List<Pair<Int, Int>> {
        val out = ArrayList<Pair<Int, Int>>()
        set.forEachRow { y, x0, x1 -> for (x in x0..x1) out += x to y }
        return out
    }

    @Test
    fun aCellsNewestVersionIsTheLastMadeWhole() {
        val key = CellKey(src, dem, 12, 164, 357)
        val records = listOf(
            CellRecord(key, "d2", t2),
            CellRecord(key, "d1", t1),
            CellRecord(key, "d3", 0L, failures = 2), // tried, never whole
            CellRecord(key, "d0", t1 - 1, removed = true), // released
            CellRecord(CellKey(src, dem, 12, 165, 357), "d9", t2), // another cell
        )
        val held = assertNotNull(CellVersions.held(key, records))
        assertEquals(listOf("d1", "d2"), held.versions)
        assertEquals("d2", held.newest)
        assertEquals("d1", held.oldest)
        assertTrue("d1" in held)
        assertFalse("d3" in held)
        // A later record of d1 makes d1 the newest again; equal times order by name.
        assertEquals("d1", CellVersions.held(key, records + CellRecord(key, "d1", t2 + 1))?.newest)
        assertEquals(listOf("a", "b"), CellVersions.held(key, listOf(CellRecord(key, "b", t1), CellRecord(key, "a", t1)))?.versions)
        // A cell with no record made whole is held at none.
        assertNull(CellVersions.held(key, listOf(CellRecord(key, "d3", 0L, failures = 1))))
        assertNull(CellVersionView.NONE.held(key))
    }

    @Test
    fun theSummaryAnOlderAppLeftGivesOneMapAVersionAndComesBackFromItsJson() {
        val s = CellVersionSummary(mapOf(src to mapOf(dem to listOf(CellVersionSummary.Held("d1", 9), CellVersionSummary.Held("d2", 3)), osm to listOf(CellVersionSummary.Held("o1", 4)))))
        // The first map takes each name's oldest version, the next its newer one, or the only one it has.
        assertEquals(listOf(mapOf(src to mapOf(dem to "d1", osm to "o1")), mapOf(src to mapOf(dem to "d2", osm to "o1"))), s.versionMaps())
        assertEquals(listOf(emptyMap<String, Map<String, String>>()), CellVersionSummary(emptyMap()).versionMaps())
        // The round trip, as the store writes `progress` (MiniJson).
        val json = MiniJson.encode(mapOf(CellVersionSummary.KEY to s.json()))
        assertEquals(s, CellVersionSummary.parse(MiniJson.parseObject(json)[CellVersionSummary.KEY]))
        // An entry it cannot read is skipped; a value that is not an object is no summary.
        assertNull(CellVersionSummary.parse(null))
        assertNull(CellVersionSummary.parse(listOf(1)))
        assertEquals(CellVersionSummary(mapOf(src to mapOf(dem to listOf(CellVersionSummary.Held("d1", 3))))),
            CellVersionSummary.parse(mapOf(src to mapOf(dem to listOf(mapOf("version" to "d1", "cells" to 3), mapOf("cells" to 2), mapOf("version" to "d2", "cells" to -1))))))
    }

    @Test
    fun thePerCellViewDecidesTheVersionsAndKeepsShallowAndTheCap() {
        val area = rainier().area
        val z12 = tilesOf(AreaPins.cover(area).getValue(12))
        val (kx, ky) = z12.first()
        val key = Cells.keyOf(src, osm, 12, kx, ky)
        val (ox, oy) = z12.first { (x, y) -> Cells.keyOf(src, osm, 12, x, y) != key } // a tile of another cell
        val view = CellVersionView { k -> if (k == key) CellVersionsHeld(k, listOf("o1", "o2")) else null }
        val pins = AreaPins(listOf(AreaPins.cover(area)), listOf(mapOf(src to mapOf(osm to "o1", dem to "d1"))), cells = view)
        val legacy = AreaPins(listOf(AreaPins.cover(area)), listOf(mapOf(src to mapOf(osm to "o1", dem to "d1"))))
        // A cell the view knows: its versions, newest last; the cover's alone say o1.
        assertTrue(pins.holds(src, osm, "o2", 12, kx, ky))
        assertTrue(pins.holds(src, osm, "o1", 12, kx, ky))
        assertEquals(listOf("o1", "o2"), pins.versionsAt(src, osm, 12, kx, ky))
        assertFalse(legacy.holds(src, osm, "o2", 12, kx, ky))
        assertEquals(listOf("o1"), legacy.versionsAt(src, osm, 12, kx, ky))
        // A cell it does not know keeps the cover's versions; a tile no cover holds is held at none.
        assertTrue(pins.holds(src, osm, "o1", 12, ox, oy))
        assertFalse(pins.holds(src, osm, "o2", 12, ox, oy))
        assertEquals(emptyList(), pins.versionsAt(src, osm, 12, 0, 0))
        assertFalse(pins.holds(src, osm, "o1", 12, 0, 0))
        // A view that has the cell at o2 only: o1 is no longer held there (the per-cell version is the truth).
        val moved = AreaPins(listOf(AreaPins.cover(area)), listOf(mapOf(src to mapOf(osm to "o1"))), cells = CellVersionView { k -> if (k == key) CellVersionsHeld(k, listOf("o2")) else null })
        assertFalse(moved.holds(src, osm, "o1", 12, kx, ky))
        assertTrue(moved.holds(src, osm, "o2", 12, kx, ky))

        // T434's shallow: a roads row's z7 tile is its own cell; the view gives its version, never a tile under or over it.
        val row = assertNotNull(RoadsLayer.roadsArea(assertNotNull(Countries.byCode("CHE"))))
        val cover = TileCover.byZoom(row, 7..7, RoadsLayer.MARGIN)
        val (x, y) = tilesOf(cover.getValue(7)).first()
        val all = CellVersionView { k -> CellVersionsHeld(k, listOf("o9")) }
        val roads = AreaPins(listOf(cover), listOf(mapOf(src to mapOf(osm to "o1"))), shallow = listOf(true), cells = all)
        assertEquals(listOf("o9"), roads.versionsAt(src, osm, 7, x, y))
        assertTrue(roads.holds(src, osm, "o9", 7, x, y))
        assertEquals(emptyList(), roads.versionsAt(src, osm, 8, 2 * x, 2 * y), "nothing deeper")
        assertFalse(roads.holds(src, osm, "o9", 8, 2 * x, 2 * y))
        assertEquals(emptyList(), roads.versionsAt(src, osm, 6, x / 2, y / 2), "nothing coarser")
        val deep = AreaPins(listOf(cover), listOf(mapOf(src to mapOf(osm to "o1"))), cells = all)
        assertTrue(deep.holds(src, osm, "o9", 8, 2 * x, 2 * y), "not shallow: the tile under it is held")

        // T170's cap: an elevation tile past a cover's cap is held at no version, whatever the view says.
        val capped = AreaPins(listOf(AreaPins.cover(area)), listOf(mapOf(src to mapOf(dem to "d1"))), demTops = listOf(10), cells = all)
        val (dx, dy) = z12.first()
        assertEquals(emptyList(), capped.versionsAt(src, dem, 12, dx, dy))
        assertFalse(capped.holds(src, dem, "o9", 12, dx, dy))
        assertTrue(capped.holds(src, osm, "o9", 12, dx, dy))
    }
}
