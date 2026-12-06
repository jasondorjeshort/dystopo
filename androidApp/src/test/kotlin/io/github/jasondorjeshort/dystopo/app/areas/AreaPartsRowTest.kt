package io.github.jasondorjeshort.dystopo.app.areas

import io.github.jasondorjeshort.dystopo.areas.WantUnion
import io.github.jasondorjeshort.dystopo.areas.Cells
import io.github.jasondorjeshort.dystopo.areas.TilesItem
import io.github.jasondorjeshort.dystopo.areas.AreaLimit
import io.github.jasondorjeshort.dystopo.areas.AreaParts
import io.github.jasondorjeshort.dystopo.areas.AreaManifest
import io.github.jasondorjeshort.dystopo.areas.AreaOfInterest
import io.github.jasondorjeshort.dystopo.areas.AreaPoint
import io.github.jasondorjeshort.dystopo.areas.AreaShape
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * T417 (ADR 0074): an area too large for one download from the public map source, in direct mode, downloaded in parts, each
 * started by a tap: its record's parts (and the migration of a record from before them), its row, and the resume check, which
 * never starts a part.
 */
class AreaPartsRowTest {
    private val ring = listOf(AreaPoint(46.3, -122.3), AreaPoint(46.3, -120.8), AreaPoint(47.3, -120.8), AreaPoint(47.3, -122.3))
    private val area = AreaOfInterest(AreaShape.Polygon(listOf(ring)), 8, 14, "Rainier parts", 8)
    private val L = OfflineMapList

    private fun record(state: String, parts: Areas.Record.Parts?, createdAt: Long = 1L, id: String = area.id) =
        Areas.Record(id = id, name = "Rainier parts", area = area, createdAt = createdAt, state = state, source = "sources", parts = parts)

    private fun row(r: Areas.Record, i: OfflineMapList.Inputs = OfflineMapList.Inputs()) = L.rows(i.copy(records = listOf(r))).single()

    @Test
    fun aRecordFromBeforeIsOnePartAndWritesNoParts() {
        val before = record("done", null)
        val json = before.json()
        assertFalse("parts" in json, "a record in one part is written as before")
        val read = Areas.Record.parse(json)
        assertNull(read.parts, "a record from before reads as one part")
        assertFalse(Areas.partsHeld(read))
        // and a record in parts reads back as written
        val p = Areas.Record.Parts(3, 1, started = true, updating = false, passVersions = mapOf("sources" to mapOf("osm" to "v1")))
        assertEquals(p, Areas.Record.parse(record("downloading", p).json()).parts)
        assertEquals(mapOf("count" to 3, "saved" to 1, "started" to true, "updating" to false, "passVersions" to mapOf("sources" to mapOf("osm" to "v1"))), p.json())
        assertNull(Areas.Record.Parts.parse(mapOf("count" to 0)), "no parts: one part")
        assertEquals(3, Areas.Record.Parts.parse(mapOf("count" to 3, "saved" to 9))!!.saved, "saved within the count")
    }

    @Test
    fun theRowSaysThePartsSavedAndOffersTheNextPart() {
        val zero = row(record("partial", Areas.Record.Parts(3)))
        assertEquals("Part 0 of 3 saved", zero.state)
        assertTrue("Download part 1" in zero.actions, "${zero.actions}")
        assertFalse(L.RETRY in zero.actions || L.DISMISS in zero.actions || L.DOWNLOAD_AGAIN in zero.actions)
        assertTrue(L.partsLine(3) in zero.detail)
        val one = row(record("partial", Areas.Record.Parts(3, 1)))
        assertEquals("Part 1 of 3 saved", one.state)
        assertEquals(listOf(L.SHOW_ON_MAP, L.ALLOW_CLEARING, "Download part 2", L.RENAME, L.REMOVE), one.actions)
        // a part running
        val running = row(record("downloading", Areas.Record.Parts(3, 1, started = true)), OfflineMapList.Inputs(areaJob = OfflineMapList.AreaJob(area.id, true, 42.5, isNew = false)))
        assertEquals("Downloading part 2 of 3, 42%", running.state)
        assertFalse(running.actions.any { it.startsWith(L.DOWNLOAD_PART) }, "no second part while one runs")
        // a part cut short: Retry goes on with it, no Dismiss (the parts keep their state)
        val cut = row(record("partial", Areas.Record.Parts(3, 1, started = true)).copy(error = RESUME_STALLED))
        assertTrue(L.RETRY in cut.actions)
        assertFalse(L.DISMISS in cut.actions)
        // all saved: an area like any other
        val whole = row(record("done", Areas.Record.Parts(3, 3)))
        assertEquals(L.SAVED, whole.state)
        // an Update part by part
        val upd = row(record("done", Areas.Record.Parts(3, 1, updating = true)), OfflineMapList.Inputs(older = mapOf(area.id to false)))
        assertEquals("Part 1 of 3 updated", upd.state)
        assertTrue("Update part 2" in upd.actions)
        val upd0 = row(record("done", Areas.Record.Parts(3, 0, updating = true)), OfflineMapList.Inputs(older = mapOf(area.id to false)))
        assertEquals(L.UPDATE_AVAILABLE, upd0.state, "an Update stopped at its first part reads as before")
        assertTrue(L.UPDATE in upd0.actions)
        // queued behind another download
        val queued = row(record("partial", Areas.Record.Parts(3, 1)), OfflineMapList.Inputs(areaQueued = setOf(area.id)))
        assertEquals(L.WAITING, queued.state)
    }

    @Test
    fun theResumeCheckNeverStartsAPart() {
        val waits = record("partial", Areas.Record.Parts(3, 1), createdAt = 1L)
        val cutShort = record("partial", Areas.Record.Parts(3, 1, started = true), createdAt = 2L, id = "a0002")
        val d = decide(listOf(waits, cutShort), null, 0L, 2048, userPresent = true)
        assertEquals(listOf("tap", "ready"), d.unfinished.map { it["why"] })
        assertEquals("a0002", d.start, "a part a tap began and that was cut short goes on, as any download")
        assertNull(decide(listOf(waits), null, 0L, 2048, userPresent = true).start)
        // the start refuses a part no tap began (AreaDownload.startPart)
        val src = File("src/main/kotlin/io/github/jasondorjeshort/dystopo/app/areas/AreaDownload.kt").readText()
        val start = src.substring(src.indexOf("private fun startPart("), src.indexOf("fun saveInParts("))
        assertTrue("check(user) { PART_WAITS }" in start)
        assertTrue("if (old.parts == null && !user) return null" in start, "a record over the cap with no parts is the cap's to refuse, as before")
        // and a part's end starts nothing (partEnded writes the record; the next part waits for its tap)
        val ended = src.substring(src.indexOf("private fun partEnded("), src.indexOf("fun partManifestFile("))
        assertFalse("start(" in ended || "startPart(" in ended)
    }

    @Test
    fun theHeldPartsAreWhatTheMapAndSearchRead() {
        assertFalse(Areas.partsHeld(record("partial", Areas.Record.Parts(3))))
        assertTrue(Areas.partsHeld(record("downloading", Areas.Record.Parts(3, 1, started = true))), "a saved part is read while the next downloads")
        assertEquals(3, Areas.Record.Parts(3, 1, updating = true).held, "an Update leaves the area whole")
        assertEquals(listOf("saved", "downloading", "waiting"), Areas.Record.Parts(3, 1, started = true).states("downloading"))
        assertEquals(listOf("saved", "waiting", "waiting"), Areas.Record.Parts(3, 1).states("partial"))
    }

    @Test
    fun theCardSaysTheParts() {
        assertEquals(
            "This area needs about 6,100 map tiles, and the public map source allows 3,000 map tiles and 50 MB a download, so it downloads in 3 parts, " +
                "each started by a tap on its row in Offline maps; a part dense with detail, such as a city, may need more than one tap.", // T464
            partsCardLine(6_042, 3),
        )
        assertEquals("Save in 3 parts", savePartsLabel(3))
    }

    // T443b
    @Test
    fun anAreaInPartsWalksItsPartsCellsAndTheCapCountsTilesAsBefore() {
        val items = AreaManifest.tileItems(area, area.demZooms(8, 14), area.osmZooms(14))
        val whole = AreaManifest(area.id, "Rainier parts", area, AreaManifest.STATUS_READY, items)
        val cut = AreaParts.of(whole)
        assertTrue(cut.count > 1, "over the cap: in parts (${cut.count})")
        for (k in 0 until cut.count) {
            val part = cut.manifest(whole, k).items.filterIsInstance<TilesItem>()
            val vector = part.filter { it.route == AreaManifest.ROUTE_OSM }.sumOf { it.count }
            assertTrue(vector <= AreaLimit.DIRECT_MAX_TILES, "part ${k + 1} within the cap ($vector)")
            val (cells, wholeCells) = walkCellsOf(part, "direct", direct = true)
            // direct mode: whole cells while they stay within the cap, else the part's own cut, whose vector tiles are the part's
            if (wholeCells) assertTrue(AreaParts.vectorTiles(cells) <= AreaLimit.DIRECT_MAX_TILES)
            else assertEquals(vector.toLong(), AreaParts.vectorTiles(cells), "part ${k + 1}: the cap counts the tiles it planned")
            assertEquals(Cells.ofItems("direct", part).tileCount, Cells.ofItems("direct", part).walk().sumOf { it.tiles.toLong() })
        }
        // with a server set the walk takes whole cells always
        val (serverCells, serverWhole) = walkCellsOf(items, "srv", direct = false)
        assertTrue(serverWhole)
        assertEquals(WantUnion.wholeCells(Cells.ofItems("srv", items)), serverCells)
        assertTrue(serverCells.tileCount >= Cells.ofItems("srv", items).tileCount)
    }

    @Test
    fun aWholeAreasWalkIsWantUnionsCells() {
        val small = AreaOfInterest(AreaShape.Polygon(listOf(listOf(AreaPoint(46.78, -121.76), AreaPoint(46.78, -121.72), AreaPoint(46.80, -121.72), AreaPoint(46.80, -121.76)))), 8, 14, "Paradise", 8)
        val items = AreaManifest.tileItems(small, small.demZooms(8, 14), small.osmZooms(14))
        val (cells, whole) = walkCellsOf(items, "direct", direct = true)
        assertTrue(whole, "a small area within the cap walks whole cells (${AreaParts.vectorTiles(cells)} vector tiles)")
        assertEquals(WantUnion("direct", 8).cellsOf(small, elevation = true), cells, "T466: the walk covers WantUnion.cellsOf")
    }
    // end T443b
}
