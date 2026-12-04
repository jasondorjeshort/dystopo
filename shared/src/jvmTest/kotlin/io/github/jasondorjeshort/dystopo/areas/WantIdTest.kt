package io.github.jasondorjeshort.dystopo.areas

import io.github.jasondorjeshort.dystopo.pmtiles.MiniJson
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * T444 (the want's specification §2): the content id is computed from the stored shape and triple and is today's id bit for
 * bit, so every record's id comes back unchanged through the want, through the store's JSON, and out of the record view;
 * the local id is L1's, redrawn on a collision.
 */
class WantIdTest {
    private val computed = Regex("a[0-9a-f]{16}")
    private var n = 0L
    private val ids = { "w" + (++n).toString(16).padStart(16, '0') }

    @Test
    fun everyFixtureRecordsIdComesBackThroughTheWant() {
        val handWritten = ArrayList<String>()
        val notReproduced = ArrayList<String>()
        var checked = 0
        for ((release) in WantFixtures.releases) for (r in WantFixtures.records(release)) {
            val w = WantView.fromRecord(r, null, ids)
            val stored = Want.parse(MiniJson.encode(w.json()))
            if (r.opaque == null && !computed.matches(r.id)) { // a fixture id no build computes
                handWritten += r.id
                assertEquals(r.area.id, w.contentId)
                continue
            }
            if (r.name in WantFixtures.idNotReproduced) { // the specification's premise fails here: see WantFixtures.idNotReproduced
                notReproduced += r.name
                assertEquals(r.area.id, w.contentId)
                assertNotEquals(r.id, w.contentId)
                continue
            }
            assertEquals(r.id, w.contentId, "${r.name} ($release)")
            assertEquals(r.id, stored.contentId, "${r.name} ($release), through the store's JSON")
            assertEquals(r.id, WantView.toRecord(stored)!!.id, "${r.name} ($release), out of the record view")
            checked++
        }
        assertEquals(21, checked) // 18 of v0.1.53 (the opaque one by its own id), 4 of v0.1.13 and 2 of v0.1.10, less the hand-written and the three below
        assertEquals(WantFixtures.idNotReproduced, notReproduced.toSet())
        // Those three keep their old id in migratedFrom.
        val migrated = WantFixtures.migrate("v0.1.53").store.wants
        for (r in WantFixtures.records("v0.1.53").filter { it.name in WantFixtures.idNotReproduced }) assertEquals(listOf(r.id), migrated.single { it.name == r.name }.migratedFrom)
        // The pack box of the copied v0.1.10 and v0.1.13 fixtures was written by hand, not by a build; its want keeps it in migratedFrom.
        assertEquals(listOf("abox0000000000001", "abox0000000000001"), handWritten)
        val v10 = WantFixtures.migrate("v0.1.10").store.wants.single { it.pack == "rainier-z13" }
        assertEquals(listOf("abox0000000000001"), v10.migratedFrom)
    }

    @Test
    fun theNamedCasesKeepTheirIds() {
        val recs = WantFixtures.records("v0.1.53").associateBy { it.name }
        val peak = recs.getValue("What can I see from here, 10 km around Panorama Point") // a kept peak read (a disc, one point)
        val coarse = recs.getValue("Everest overview")
        val r15 = recs.getValue("Rainier region")
        val r16 = recs.getValue("Rainier region, finest")
        assertEquals(AreaShape.KIND_CORRIDOR, peak.area.kind)
        assertEquals(0, peak.area.demMaxZoom)
        assertEquals(0, coarse.area.demMaxZoom)
        assertEquals(7, coarse.area.maxZoom)
        assertEquals(r15.area.shape, r16.area.shape)
        assertNotEquals(r15.id, r16.id) // triples to 15 and 16 over one shape are two contents
        for (r in listOf(peak, coarse, r15, r16)) assertEquals(r.id, WantView.fromRecord(r, null, ids).contentId, r.name)
        // A raise keeps the record's own (new) triple's id; the held triple is not the id.
        val raise = recs.getValue("Paradise meadows")
        val w = WantView.fromRecord(raise, null, ids)
        assertEquals(raise.id, w.contentId)
        assertNotEquals(raise.id, w.heldArea!!.id)
    }

    @Test
    fun theLocalIdIsRandomAndRedrawnOnACollision() {
        val a = WantIds.next(Random(9)) { false }
        assertTrue(Regex("w[0-9a-f]{16}").matches(a), a)
        // The same random source draws the same id first; taken, the next draw is used.
        val b = WantIds.next(Random(9)) { it == a }
        assertNotEquals(a, b)
        assertTrue(Regex("w[0-9a-f]{16}").matches(b), b)
        // A set never hands out an id it holds.
        val set = WantSet(listOf(Want(a, "x", 0L, listOf(Ask.USER), AreaShape.Box(1.0, 1.0, 2.0, 2.0), ZoomTriple(8, 13))))
        assertEquals(b, set.newId(Random(9)))
        // Local ids, content ids and `c` ids cannot collide: their first letters differ.
        assertEquals(setOf('w', 'a', 'c'), setOf(a.first(), set.wants.single().contentId!!.first(), Want.CONTENT_PREFIX.first()))
    }
}
