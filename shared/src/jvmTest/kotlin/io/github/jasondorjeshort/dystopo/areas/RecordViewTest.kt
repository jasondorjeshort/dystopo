package io.github.jasondorjeshort.dystopo.areas

import io.github.jasondorjeshort.dystopo.pmtiles.MiniJson
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * T444 (the want's specification §7): the two-way view. `toRecord(fromRecord(r)) == r` on parsed fields (the fixtures are
 * hand-written and the record writes computed keys and nulls, so not on bytes), also through the store's JSON; the folded
 * pack records listed once each; a want's asks survive a write of its record; a zoom holding shows as a raise and a shape
 * holding as the held shape with a download running.
 */
class RecordViewTest {
    private var n = 0L
    private val ids = { "w" + (++n).toString(16).padStart(16, '0') }

    @Test
    fun aRecordComesBackFromItsWant() {
        var seen = 0
        for ((release) in WantFixtures.releases) for (r in WantFixtures.records(release)) {
            val w = WantView.fromRecord(r, null, ids)
            // Every field as it was, the id included (stored, never recomputed: WantFixtures.idNotReproduced).
            val e = r
            assertEquals(e, WantView.toRecord(w), "${r.name} ($release)")
            assertEquals(e, WantView.toRecord(Want.parse(MiniJson.encode(w.json()))), "${r.name} ($release), through the store's JSON")
            assertEquals(MiniJson.encode(e.json()), MiniJson.encode(WantView.toRecord(w)!!.json()), "${r.name} ($release), as the record writes it")
            seen++
        }
        assertEquals(51, seen) // T444c: v0.1.55's four
    }

    @Test
    fun theViewOfTheMigratedStoreListsEachRecordOnceAndEachFoldedPackOnce() {
        for (release in WantFixtures.recent) theViewListsEachRecordOnce(release)
        // T444h: the roads row comes back a row by the app's rule (`RoadsRows.countryOf` calls RoadsRow), so it stays in the list.
        val view = WantView.recordView(WantFixtures.migrate("v0.1.54").store.wants)
        assertEquals(listOf("CHE"), view.mapNotNull { r -> WantView.roadsCountryOf(r)?.code })
    }

    private fun theViewListsEachRecordOnce(release: String) {
        val migrated = WantFixtures.migrate(release)
        val view = WantView.recordView(migrated.store.wants)
        val records = WantFixtures.records(release)
        // Every record not naming a pack, unchanged.
        for (r in records.filter { it.pack == null }) {
            assertEquals(r, view.single { it.id == r.id }, r.name)
        }
        // A pack's record once: the newest of mont-blanc's two (now off, as the older was), none for a pack with no record.
        val packs = view.filter { it.pack != null }
        assertEquals(listOf("rainier-z13", "mont-blanc", "bonneville"), packs.map { it.pack })
        val newest = records.filter { it.pack == "mont-blanc" }.maxBy { it.createdAt }
        assertEquals(newest.copy(off = true), packs.single { it.pack == "mont-blanc" })
        assertEquals(records.count { it.pack == null } + 3, view.size)
    }

    @Test
    fun theCellSummaryLivesInTheWantsProgressAndSurvivesTheRecordView() {
        // T443h (the critic's objection 6): v0.1.54's records carry no summary; each reads as one version over all its cells.
        for (r in WantFixtures.records("v0.1.54").filter { it.opaque == null }) {
            val w = WantView.fromRecord(r, null, ids)
            assertNull(w.progress[CellVersionSummary.KEY], r.name)
            val s = CellVersionSummary.fromProgress(w.progress)
            assertEquals(CellVersionSummary.uniform(r.versions), s, r.name)
            assertEquals(r.versions.filterValues { it.isNotEmpty() }, s.oldest(), r.name)
            assertEquals(1, s.versionMaps().size, r.name)
        }
        // A want held at two versions keeps its summary through toRecord and fromRecord (and the store's JSON); no record shows it.
        val r = WantFixtures.records("v0.1.54").single { it.name == "Rainier region" }
        val src = r.versions.keys.single()
        val oldDem = r.versions.getValue(src).getValue("dem")
        val summary = CellVersionSummary(mapOf(src to mapOf("dem" to listOf(CellVersionSummary.Held(oldDem, 40), CellVersionSummary.Held("best-v2.bbbb2222", 67)))))
        val w = WantView.fromRecord(r, null, ids).let { it.copy(progress = it.progress + (CellVersionSummary.KEY to summary.json())) }
        val shown = WantView.toRecord(w)!!
        assertEquals(r, shown)
        assertTrue(CellVersionSummary.KEY !in shown.extra && CellVersionSummary.KEY !in shown.json())
        assertEquals(oldDem, summary.oldest().getValue(src).getValue("dem")) // the record's `versions` holds the oldest still held
        for (back in listOf(WantView.fromRecord(shown.copy(state = "partial", bytes = 9L), w, ids), Want.parse(MiniJson.encode(WantView.fromRecord(shown, w, ids).json())))) {
            assertEquals(summary, CellVersionSummary.fromProgress(back.progress))
            assertEquals(r.versions, WantView.toRecord(back)!!.versions)
        }
        // A new want from the record has none (it reads as one version again); an edit keeps it (the held cells keep their versions).
        assertNull(WantView.fromRecord(shown, null, ids).progress[CellVersionSummary.KEY])
        val raised = r.area.withZooms(8, 16)
        val edited = WantView.fromRecord(shown.copy(id = raised.id, area = raised), w, ids)
        assertEquals(raised.id, edited.contentId)
        assertEquals(summary, CellVersionSummary.fromProgress(edited.progress))
    }

    @Test
    fun aWantsAsksSurviveAWriteOfItsRecord() {
        val r = WantFixtures.records("v0.1.53").single { it.name == "Skyline Trail loop" }
        val w = WantView.fromRecord(r, null, ids).withAsk(Ask.trip("t2")).withAsk(Ask.USER)
        val shown = WantView.toRecord(w)!!
        assertEquals("t5k1l1ne", shown.tripId) // the first trip ask's
        val written = WantView.fromRecord(shown.copy(state = "partial", bytes = 5L), w, ids)
        assertEquals(w.id, written.id)
        assertEquals(listOf(Ask.trip("t5k1l1ne"), Ask.trip("t2"), Ask.USER), written.asks)
        assertEquals("partial", written.progress["state"])
        assertEquals(5L, written.progress["bytes"])
        // A write with a new trip adds its ask; one without a trip removes none.
        assertEquals(4, WantView.fromRecord(shown.copy(tripId = "t3"), w, ids).asks.size)
        assertEquals(3, WantView.fromRecord(shown.copy(tripId = null), w, ids).asks.size)
    }

    @Test
    fun aZoomHoldingIsARaiseAndAShapeHoldingTheHeldShape() {
        val r = WantFixtures.records("v0.1.53").single { it.name == "Rainier region" }
        val w = WantView.fromRecord(r, null, ids)
        val raised = w.edited(r.area.withZooms(8, 16))
        val shown = WantView.toRecord(raised)!!
        assertEquals(AreaRecord.Raise(8, 15, null, false), shown.raise)
        assertEquals(r.area.withZooms(8, 16).id, shown.id)
        val moved = AreaOfInterest(AreaShape.Polygon(listOf(listOf(AreaPoint(46.80, -121.80), AreaPoint(46.80, -121.70), AreaPoint(46.90, -121.70), AreaPoint(46.90, -121.80)))), 8, 15)
        val reshaped = w.edited(moved)
        val held = WantView.toRecord(reshaped)!!
        assertNull(held.raise)
        assertEquals(r.id, held.id) // no lookup claims the unfetched ground
        assertEquals(r.area, held.area)
        assertEquals("downloading", held.state)
        // That record written back updates the state alone: the edit stays.
        val back = WantView.fromRecord(held.copy(bytes = 7L), reshaped, ids)
        assertEquals(moved.id, back.contentId)
        assertEquals(r.id, back.heldArea?.id)
        assertEquals(7L, back.progress["bytes"])
        // A record without its raise completes the raise.
        assertNull(WantView.fromRecord(shown.copy(raise = null), raised, ids).holding)
        assertNotNull(WantView.fromRecord(shown, raised, ids).holding)
        assertTrue(WantView.recordView(listOf(reshaped)).single().id == r.id)
    }
}
