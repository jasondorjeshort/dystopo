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
 * T443h (ADR 0060, S1; T443c's pure part): the versions per cell ([CellVersions]), "N of M places current", the want's
 * summary ([CellVersionSummary]) and its round trip, a want without the key, and [AreaPins]' per-cell view with T434's
 * `shallow` kept. The v0.1.54 fixtures' records read without the key: `RecordViewTest` (JVM, the fixtures are resources).
 */
class CellVersionsTest {
    private val src = "10.0.2.2_8765"
    private val dem = AreaManifest.ROUTE_DEM
    private val osm = AreaManifest.ROUTE_OSM
    private val t1 = 1_762_000_000_000L
    private val t2 = 1_764_000_000_000L
    private val old = mapOf(dem to "d1", osm to "o1")
    private val new = mapOf(dem to "d2", osm to "o2")

    /** A box at Rainier (public), elevation and vector at 8..12. */
    private fun rainier(): AreaManifest {
        val area = AreaOfInterest(AreaShape.Box(-121.86, 46.78, -121.66, 46.93), 8, 12, "rainier")
        return AreaManifest(area.id, "rainier", area, AreaManifest.STATUS_READY, AreaManifest.tileItems(area, area.minZoom..area.maxZoom, area.minZoom..area.maxZoom))
    }

    /** Every cell of [cells] made whole at [old] at [t1], then every [every]-th one again at [new] at [t2] (a refresh cut off). */
    private fun refreshedPart(cells: CellSet, every: Int): List<CellRecord> {
        val out = ArrayList<CellRecord>()
        for (c in cells.walk()) out += CellProgress.completed(c.key, old.getValue(c.key.route), t1)
        for ((i, c) in cells.walk().withIndex()) if (i % every == 0) out += CellProgress.completed(c.key, new.getValue(c.key.route), t2)
        return out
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
        val ledger = CellLedgerView.of(
            listOf(
                CellRecord(key, "d1", t1),
                CellRecord(key, "d2", t2),
                CellRecord(key, "d3", 0L, failures = 2), // tried, never whole
                CellRecord(key, "d0", t1 - 1),
                CellRecord(key, "d0", 0L, removed = true), // released
                CellRecord(CellKey(src, dem, 12, 165, 357), "d9", t2), // another cell
            ),
        )
        val held = assertNotNull(CellVersionView.of(ledger).held(key))
        assertEquals(listOf("d1", "d2"), held.versions)
        assertEquals("d2", held.newest)
        assertEquals("d1", held.oldest)
        assertTrue("d1" in held)
        assertFalse("d3" in held)
        assertEquals("d2", CellVersions.newest(key, ledger))
        // A later record of d1 makes d1 the newest again; equal times order by name.
        assertEquals("d1", CellVersions.held(key, ledger.records(key) + CellRecord(key, "d1", t2 + 1))?.newest)
        assertEquals(listOf("a", "b"), CellVersions.held(key, listOf(CellRecord(key, "b", t1), CellRecord(key, "a", t1)))?.versions)
        // A cell with no record made whole is unknown to the view.
        assertNull(CellVersions.held(key, listOf(CellRecord(key, "d3", 0L, failures = 1))))
        assertNull(CellVersionView.of(ledger).held(CellKey(src, osm, 12, 20, 44)))
        assertNull(CellVersionView.NONE.held(key))
    }

    @Test
    fun nOfMPlacesCurrentDuringARefresh() {
        val cells = rainier().cells(src)
        val m = cells.size
        val records = refreshedPart(cells, 3)
        val ledger = CellLedgerView.of(records)
        val n = (m + 2) / 3
        assertEquals(CurrentCells(n, m), CellVersions.current(cells, ledger, new))
        assertFalse(CellVersions.current(cells, ledger, new).all)
        assertEquals(CurrentCells(m - n, m), CellVersions.current(cells, ledger, old))
        // A name the source gives no version for is not compared: every vector cell counts.
        val osmCells = cells.walk().count { it.key.route == osm }
        val demCurrent = cells.walk().withIndex().count { (i, c) -> c.key.route == dem && i % 3 == 0 }
        assertEquals(CurrentCells(demCurrent + osmCells, m), CellVersions.current(cells, ledger, mapOf(dem to "d2")))
        assertEquals(CurrentCells(m, m), CellVersions.current(cells, ledger, mapOf(dem to "", osm to "")))
        // A cell held at no version is not current.
        assertEquals(CurrentCells(0, m), CellVersions.current(cells, CellLedgerView.EMPTY, emptyMap()))
        // The summary gives the same answer without the ledger (it is what composition reads).
        val s = CellVersions.summary(cells, ledger)
        assertEquals(CellVersions.current(cells, ledger, new), s.current(src, new))
        assertEquals(CellVersions.current(cells, ledger, mapOf(dem to "d2")), s.current(src, mapOf(dem to "d2")))
        assertEquals(listOf(dem, osm), s.older(src, new))
        assertEquals(listOf(dem), s.older(src, mapOf(dem to "d2")))
        // The refresh done: every cell current, nothing older.
        val done = CellLedgerView.of(records + cells.walk().map { CellProgress.completed(it.key, new.getValue(it.key.route), t2 + 1) })
        assertEquals(CurrentCells(m, m), CellVersions.current(cells, done, new))
        assertTrue(CellVersions.summary(cells, done).current(src, new).all)
        assertEquals(emptyList(), CellVersions.summary(cells, done).older(src, new))
    }

    @Test
    fun theSummaryCountsEachCellOnceUnderItsNewestAndComesBackFromItsJson() {
        val cells = rainier().cells(src)
        val ledger = CellLedgerView.of(refreshedPart(cells, 4))
        val s = CellVersions.summary(cells, ledger)
        val demCells = cells.walk().count { it.key.route == dem }
        val demNew = cells.walk().withIndex().count { (i, c) -> c.key.route == dem && i % 4 == 0 }
        assertEquals(listOf("d1", "d2"), s.versions(src, dem), "oldest first")
        assertEquals(listOf(CellVersionSummary.Held("d1", demCells - demNew), CellVersionSummary.Held("d2", demNew)), s.sources.getValue(src).getValue(dem))
        assertEquals(cells.size, s.sources.getValue(src).values.sumOf { held -> held.sumOf { it.cells } }, "each cell once")
        // The record's versions are the oldest still held; the stubs' maps one per version.
        assertEquals(mapOf(src to old), s.oldest())
        assertEquals(listOf(mapOf(src to old), mapOf(src to new)), s.versionMaps())
        // The round trip, as the store writes `progress` (MiniJson).
        val json = MiniJson.encode(mapOf(CellVersionSummary.KEY to s.json()))
        assertEquals(s, CellVersionSummary.fromProgress(MiniJson.parseObject(json)))
        assertEquals(s, CellVersionSummary.parse(MiniJson.parse(MiniJson.encode(s.json()))))
        // A cell's end at the new version moves one count; the last cell at d1 gone takes d1 away.
        val one = s.moved(src, dem, "d1", "d2")
        assertEquals(listOf(CellVersionSummary.Held("d1", demCells - demNew - 1), CellVersionSummary.Held("d2", demNew + 1)), one.sources.getValue(src).getValue(dem))
        var all = s
        repeat(demCells - demNew) { all = all.moved(src, dem, "d1", "d2") }
        assertEquals(listOf(CellVersionSummary.Held("d2", demCells)), all.sources.getValue(src).getValue(dem))
        assertEquals(mapOf(dem to "d2", osm to "o1"), all.oldest().getValue(src))
        assertEquals(listOf(CellVersionSummary.Held("x", 1)), CellVersionSummary.EMPTY.moved(src, osm, null, "x").sources.getValue(src).getValue(osm))
        assertEquals(s, s.moved(src, dem, "d2", "d2"))
        // An entry it cannot read is skipped; a value that is not an object is no summary.
        assertNull(CellVersionSummary.parse(listOf(1)))
        assertEquals(CellVersionSummary(mapOf(src to mapOf(dem to listOf(CellVersionSummary.Held("d1", 3))))),
            CellVersionSummary.parse(mapOf(src to mapOf(dem to listOf(mapOf("version" to "d1", "cells" to 3), mapOf("cells" to 2), mapOf("version" to "d2", "cells" to -1))))))
    }

    @Test
    fun aWantWithoutTheKeyReadsAsOneVersionOverAllItsCells() {
        val cells = rainier().cells(src)
        val versions = mapOf(src to old)
        // A record as v0.1.54 writes it, made a want: no summary in its progress.
        val area = rainier().area
        val r = AreaRecord(area.id, "Rainier", area, t1, state = "done", source = "http://10.0.2.2:8765", versions = versions)
        var n = 0L
        val w = WantView.fromRecord(r, null) { "w" + (++n) }
        assertNull(w.progress[CellVersionSummary.KEY])
        val s = CellVersionSummary.fromProgress(w.progress, cells)
        assertEquals(CellVersionSummary.uniform(versions, cells), s)
        assertEquals(listOf("d1"), s.versions(src, dem))
        assertEquals(listOf("o1"), s.versions(src, osm))
        assertEquals(cells.walk().count { it.key.route == dem }, s.sources.getValue(src).getValue(dem).single().cells)
        assertEquals(CurrentCells(cells.size, cells.size), s.current(src, old))
        assertEquals(CurrentCells(0, cells.size), s.current(src, new))
        assertEquals(listOf(versions), s.versionMaps())
        assertEquals(versions, s.oldest())
        // Older reads as AreaPins.older did over the record's versions, for every current a source may give.
        for (current in listOf(old, new, mapOf(dem to "d2"), mapOf(osm to ""), emptyMap())) {
            assertEquals(AreaPins.older(old, current), s.older(src, current), "$current")
        }
        // Without the cells, the versions alone (counts 0); a want with no versions holds nothing.
        assertEquals(listOf("d1"), CellVersionSummary.fromProgress(w.progress).versions(src, dem))
        assertTrue(CellVersionSummary.fromProgress(emptyMap()).isEmpty)
        assertEquals(listOf(emptyMap<String, Map<String, String>>()), CellVersionSummary.fromProgress(emptyMap()).versionMaps())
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
