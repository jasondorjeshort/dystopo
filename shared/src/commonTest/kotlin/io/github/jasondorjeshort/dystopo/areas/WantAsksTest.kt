package io.github.jasondorjeshort.dystopo.areas

import io.github.jasondorjeshort.dystopo.packs.PackBounds
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * T444 (the want's specification §2): one want per content id with a list of asks. Each case is one the critic found a
 * single-reason want would get wrong: two trips over one route, a user over a trip, packs with equal bounds, and the three
 * edit cases (into a user's content refused, into a view's merged, with others asking split), with a sole trip ask's edit
 * holding the old cells until it completes.
 */
class WantAsksTest {
    private val random = Random(44)
    private val now = 1_764_700_000_000L
    private val skyline = listOf(AreaPoint(46.7859, -121.7356), AreaPoint(46.8016, -121.7355), AreaPoint(46.8037, -121.7268))
    private val corridor = TripCorridor.area(skyline, "walk", 1000.0, "Skyline loop")
    private val boxA = AreaOfInterest(AreaShape.Box(-121.80, 46.76, -121.70, 46.82), 8, 14, "Paradise")
    private val boxB = AreaOfInterest(AreaShape.Box(-121.78, 46.78, -121.68, 46.84), 8, 14, "Paradise east")
    private val union = WantUnion("10.0.2.2_8765", demMinZoom = 6)

    @Test
    fun twoTripsOverOneRouteAreTwoAsksOnOneWant() {
        val first = WantSet(emptyList()).ask(corridor, Ask.trip("t1"), random, now)
        assertTrue(first.fetches)
        val second = first.set.ask(corridor, Ask.trip("t2"), random, now)
        assertFalse(second.fetches) // the same content: nothing to fetch
        val w = second.set.wants.single()
        assertEquals(listOf("t1", "t2"), w.asks.map { it.tripId })
        assertEquals(corridor.id, w.contentId)
        val released = second.set.releaseTrip("t1")
        assertEquals(emptyList(), released.removed)
        val left = released.set.wants.single()
        assertEquals(w.id, left.id)
        assertEquals(listOf(Ask.trip("t2")), left.asks)
        assertEquals(union.cellsOf(w), union.cellsOf(left)) // its cells stay
        val gone = released.set.releaseTrip("t2")
        assertEquals(listOf(left), gone.removed)
        assertTrue(gone.set.wants.isEmpty())
    }

    @Test
    fun aUsersAskOverATripsWantLeavesTheTripsAskWhenRemoved() {
        val trip = WantSet(emptyList()).ask(corridor, Ask.trip("t1"), random, now)
        val both = trip.set.ask(corridor, Ask.USER, random, now)
        assertFalse(both.fetches)
        val w = both.set.wants.single()
        assertEquals(WantHeading.YOUR_AREAS, w.heading)
        assertEquals(AskReason.USER, w.strongest?.reason)
        val removed = both.set.removeAsk(w.id, Ask.USER)
        val left = assertNotNull(removed.want)
        assertEquals(listOf(Ask.trip("t1")), left.asks)
        // TripCorridors.reconcile compares content ids and asks nothing more.
        val again = removed.set.ask(corridor, Ask.trip("t1"), random, now)
        assertFalse(again.fetches)
        assertSame(removed.set, again.set)
        assertEquals(corridor.id, again.set.ofTrip("t1").single().contentId)
    }

    @Test
    fun twoPacksWithEqualBoundsAreTwoWants() {
        val box = PackBounds(7.62, 45.95, 7.7, 46.0)
        val files = listOf(PackFile("matterhorn", box, WantDepths(13, 0, 14)), PackFile("matterhorn-2026", box, WantDepths(13, 0, 14)))
        val set = WantMigration.fold(WantSet(emptyList()), emptyMap(), files, emptySet(), WantMigration.Counters(), { WantIds.next(random) { false } })
        assertEquals(2, set.wants.size)
        assertNotEquals(set.wants[0].id, set.wants[1].id)
        assertEquals(listOf("matterhorn", "matterhorn-2026"), set.wants.map { it.pack })
        assertTrue(set.wants.all { it.contentId == null && it.bounds == box })
        assertNotNull(set.byPack("matterhorn-2026"))
        // A pack's own want asks no cells (spec §5).
        assertTrue(set.wants.all { union.cellsOf(it).isEmpty })
    }

    @Test
    fun anEditIntoAUsersContentIsRefused() {
        val a = WantSet(emptyList()).ask(boxA, Ask.USER, random, now)
        val b = a.set.ask(boxB, Ask.USER, random, now)
        val edit = b.set.edit(a.want!!.id, boxB, Ask.USER, random, now)
        assertEquals(WantSet.DETAIL_TAKEN, edit.refused)
        assertSame(b.set, edit.set)
    }

    @Test
    fun anEditIntoAViewsContentMerges() {
        val a = WantSet(emptyList()).ask(boxA, Ask.USER, random, now)
        val v = a.set.ask(boxB, Ask.view(Ask.VIEW_HORIZON), random, now)
        val edit = v.set.edit(a.want!!.id, boxB, Ask.USER, random, now)
        assertNull(edit.refused)
        val w = edit.set.wants.single()
        assertEquals(a.want!!.id, w.id) // the user's local id kept
        assertEquals(boxB.id, w.contentId)
        assertEquals(listOf(AskReason.USER, AskReason.VIEW), w.asks.map { it.reason })
        assertEquals(listOf(v.want), edit.removed)
        assertEquals(boxA.id, w.heldArea?.id) // its own ask was the only one: in place, holding the old
    }

    @Test
    fun anEditWithOthersAskingSplits() {
        val start = WantSet(emptyList()).ask(boxA, Ask.USER, random, now).set.ask(boxA, Ask.trip("t1"), random, now)
        val w = start.set.wants.single()
        // By the user: the others move to a new want holding the old content.
        val byUser = start.set.edit(w.id, boxB, Ask.USER, random, now)
        assertEquals(2, byUser.set.wants.size)
        val edited = byUser.set.byId(w.id)!!
        assertEquals(boxB.id, edited.contentId)
        assertEquals(listOf(Ask.USER), edited.asks)
        assertNull(edited.holding) // the old content stays wanted by the split
        val split = byUser.set.byContent(boxA.id)!! // the old manifest's id is still a want's
        assertNotEquals(w.id, split.id)
        assertEquals(listOf(Ask.trip("t1")), split.asks)
        assertEquals(w.progress, split.progress) // nothing fetched or released
        // By the app (the trip's corridor moved): that ask alone moves, to a new want of the new content.
        val byTrip = start.set.edit(w.id, boxB, Ask.trip("t1"), random, now)
        assertEquals(listOf(Ask.USER), byTrip.set.byId(w.id)!!.asks)
        assertEquals(boxA.id, byTrip.set.byId(w.id)!!.contentId)
        assertEquals(listOf(Ask.trip("t1")), byTrip.set.byContent(boxB.id)!!.asks)
        // ... or to the want that already has it.
        val withB = start.set.ask(boxB, Ask.USER, random, now)
        val joined = withB.set.edit(w.id, boxB, Ask.trip("t1"), random, now)
        assertNull(joined.refused)
        assertEquals(2, joined.set.wants.size)
        assertEquals(listOf(Ask.USER, Ask.trip("t1")), joined.set.byContent(boxB.id)!!.asks)
    }

    @Test
    fun aSoleTripAskEditedKeepsTheOldCellsUntilCompletion() {
        val moved = TripCorridor.area(skyline + AreaPoint(46.7905, -121.7175), "walk", 1000.0, "Skyline loop")
        val t = WantSet(emptyList()).ask(corridor, Ask.trip("t1"), random, now)
        val edit = t.set.edit(t.want!!.id, moved, Ask.trip("t1"), random, now)
        val w = edit.set.wants.single()
        assertEquals(t.want!!.id, w.id)
        assertEquals(moved.id, w.contentId)
        assertEquals(corridor.id, w.heldArea?.id)
        val old = union.cellsOf(corridor, elevation = true)
        val new = union.cellsOf(moved, elevation = true)
        assertEquals(Cells.union(old, new), union.cellsOf(w)) // both held while the new is fetched
        val done = edit.set.complete(w.id).set.wants.single()
        assertEquals(new, union.cellsOf(done))
        assertNull(done.holding)
        // A second edit before completion replaces the target only: the first original is still held.
        val third = TripCorridor.area(skyline, "walk", 2000.0, "Skyline loop")
        val again = edit.set.edit(w.id, third, Ask.trip("t1"), random, now).set.wants.single()
        assertEquals(corridor.id, again.heldArea?.id)
        assertEquals(third.id, again.contentId)
        // An edit back to what is held is a revert.
        assertNull(again.edited(corridor).holding)
        assertEquals(corridor.id, again.edited(corridor).contentId)
    }
}
