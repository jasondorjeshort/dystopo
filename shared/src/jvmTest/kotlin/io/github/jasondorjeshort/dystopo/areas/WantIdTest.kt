package io.github.jasondorjeshort.dystopo.areas

import io.github.jasondorjeshort.dystopo.pmtiles.MiniJson
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * T444 (the want's specification §2 as corrected by T444): the content id is stored, never recomputed, so every record's id
 * comes back unchanged through the want, the store's JSON, the import and the record view, hand-written fixture ids
 * included; an edit of the shape or the triple gives [AreaOfInterest.id] of the new form, and a revert the stored one again.
 * [whyTheIdIsStored] measures the premise that failed, with the ids of the releases that made such records. The local id is L1's, redrawn on a collision.
 */
class WantIdTest {
    private var n = 0L
    private val ids = { "w" + (++n).toString(16).padStart(16, '0') }

    @Test
    fun everyFixtureRecordsIdComesBackUnchanged() {
        var checked = 0
        for ((release) in WantFixtures.releases) {
            val records = WantFixtures.records(release)
            for (r in records) {
                val w = WantView.fromRecord(r, null, ids)
                val stored = Want.parse(MiniJson.encode(w.json()))
                assertEquals(r.id, w.contentId, "${r.name} ($release)")
                assertEquals(r.id, stored.contentId, "${r.name} ($release), through the store's JSON")
                assertEquals(r.id, WantView.toRecord(stored)!!.id, "${r.name} ($release), out of the record view")
                checked++
            }
            // The whole import, its store written and read back, and the record view: each record's id (of a pack's records, the newest's).
            val migrated = WantFixtures.migrate(release)
            assertEquals(0, migrated.counters.idMismatches, release)
            val reread = WantStore.decode(migrated.store.encode())
            val view = WantView.recordView(reread.wants).map { it.id }.toSet()
            val folded = records.filter { it.opaque == null && it.pack != null }.groupBy { it.pack }.values.map { g -> g.maxBy { it.createdAt } }
            for (r in records.filter { it.opaque != null || it.pack == null } + folded) assertTrue(r.id in view, "${r.name} ($release), import")
        }
        assertEquals(51, checked) // 4 of v0.1.55 (T444c), 21 of v0.1.54 and 18 of v0.1.53 (the opaque one by its own id), 5 of v0.1.13 and 3 of v0.1.10
        // Kept although their stored shape computes another id: the three wide peak reads and the hand-written pack id.
        assertEquals(WantFixtures.idNotReproduced.size, WantFixtures.migrate("v0.1.53").counters.idsNotRecomputable)
        assertEquals(WantFixtures.idNotReproduced.size, WantFixtures.migrate("v0.1.54").counters.idsNotRecomputable) // wave 54's three recompute
        assertEquals(1, WantFixtures.migrate("v0.1.10").counters.idsNotRecomputable) // abox0000000000001
    }

    @Test
    fun anEditGivesTheNewFormsIdAndARevertTheStoredOne() {
        val r = WantFixtures.records("v0.1.53").single { it.name == "Seen from the Horizon view, 30 km around Liberty Cap" }
        assertNotEquals(r.id, r.area.id) // one whose stored shape computes another id
        val w = WantView.fromRecord(r, null, ids)
        val set = WantSet(listOf(w))
        // The triple edited by the sole ask: the new form's id, the old one held.
        val deeper = r.area.withZooms(9, 13, 0)
        val e1 = set.edit(w.id, deeper, w.asks.single(), Random(1), 0L)
        assertEquals(deeper.id, e1.want!!.contentId)
        assertEquals(r.id, e1.want!!.holding!!.id)
        val saved = Want.parse(MiniJson.encode(e1.want!!.json()))
        assertEquals(deeper.id, saved.contentId)
        assertEquals(r.id, saved.holding!!.id)
        assertEquals(deeper.id, WantView.toRecord(saved)!!.id) // a zoom edit shows the new triple with a raise
        // The shape edited: that form's id.
        val box = AreaOfInterest(AreaShape.Box(-121.9, 46.7, -121.6, 46.9), 9, 13, r.name, 0)
        val e2 = e1.set.edit(w.id, box, w.asks.single(), Random(1), 0L)
        assertEquals(box.id, e2.want!!.contentId)
        assertEquals(r.id, WantView.toRecord(e2.want!!)!!.id) // a shape edit shows the held content, under its stored id
        // Reverted: the stored id again, not the one its shape computes.
        assertEquals(r.id, e2.set.revert(w.id).want!!.contentId)
        // Completed: the new id stays.
        assertEquals(box.id, e2.set.complete(w.id).want!!.contentId)
    }

    /**
     * Why the id is stored: to v0.1.60, of 1,000 random circles past 20 km (a 48-vertex ring), 978 got another id once their
     * area was written (7 decimals) and read back (the id rounds to 6); 741 of 1,000 corridors; no box. Phones hold such
     * records. An id made now is the one read back (T573c, [AreaIdTest]): `devtool wants --synthetic` reports that as `idAfterSave`.
     */
    @Test
    fun whyTheIdIsStored() {
        val rnd = Random(1)
        fun point() = AreaPoint(46.7 + rnd.nextDouble() * 0.3, -121.9 + rnd.nextDouble() * 0.4)
        val changed = linkedMapOf("corridor" to 0, "circle" to 0, "box" to 0)
        fun check(kind: String, a: AreaOfInterest) {
            val back = AreaOfInterest.parse(MiniJson.encode(a.json())).id
            if (back != idToV0160(a)) changed[kind] = changed.getValue(kind) + 1
            assertEquals(back, a.id, kind)
        }
        repeat(1000) {
            check("corridor", AreaOfInterest(AreaShape.Corridor(List(2 + rnd.nextInt(30)) { point() }, 1100.0), 8, 15))
            check("circle", AreaOfInterest.around(point(), 20_001.0 + rnd.nextDouble() * 80_000.0, 9, 12).withZooms(9, 12, 0))
            check("box", AreaOfInterest(AreaShape.Box(-121.9 + rnd.nextDouble() * 0.1, 46.7 + rnd.nextDouble() * 0.1, -121.6 + rnd.nextDouble() * 0.1, 46.9 + rnd.nextDouble() * 0.1), 8, 14))
        }
        assertEquals(mapOf("corridor" to 741, "circle" to 978, "box" to 0), changed)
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
        assertNotEquals(raise.id, w.holding!!.id)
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
