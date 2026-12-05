package io.github.jasondorjeshort.dystopo.areas

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** T443i (ADR 0060's order as amended 2026-12-05): the store-wide download ranker ([RefreshPlan]), one test a rule. */
class RefreshPlanTest {
    private val src = "10.0.2.2_8765"
    private val dem = AreaManifest.ROUTE_DEM
    private val osm = AreaManifest.ROUTE_OSM
    private val day = 24L * 3600 * 1000
    private val now = 1_764_000_000_000L
    private val old = mapOf(dem to "d1", osm to "o1")
    private val current = mapOf(dem to "d2", osm to "o2")
    /** Elevation from z12, so wants a degree apart share no cell (a z10 vector cell is 2.8 degrees wide). */
    private val union = WantUnion(src, 12)

    /** A box in Washington by Rainier (public), [w] degrees west to east from [lon], at 12 to [maxZoom] (elevation and map). */
    private fun want(id: String, lon: Double, w: Double = 0.05, createdAt: Long = 0L, asks: List<Ask> = listOf(Ask.USER), lat: Double = 46.80, maxZoom: Int = 13): Want {
        val a = AreaOfInterest(AreaShape.Box(lon, lat, lon + w, lat + w), 12, maxZoom, id)
        return Want(id, id, createdAt, asks, a.shape, ZoomTriple.of(a))
    }

    private fun cells(w: Want) = union.cellsOf(w)

    /** Every cell of [set] made whole at [versions] at [at]. */
    private fun whole(set: CellSet, versions: Map<String, String>, at: Long) =
        set.walk().map { CellProgress.completed(it.key, versions.getValue(it.key.route), at) }.toList()

    private fun input(
        wants: List<Want>, records: List<CellRecord> = emptyList(), held: CellSet = CellSet.EMPTY, focus: Set<String> = emptySet(),
        trigger: RefreshTrigger = RefreshTrigger.Open, mode: RefreshMode = RefreshMode.SERVER, allowance: RefreshAllowance = RefreshAllowance(),
        taps: List<RefreshTrigger.Tap> = emptyList(), trips: Map<String, Long> = emptyMap(), packUpdates: List<PackUpdate> = emptyList(),
        parts: Map<String, DirectParts> = emptyMap(), versionSeenMs: Map<String, Long> = emptyMap(), heldBackTried: Set<CellKey> = emptySet(),
    ) = RefreshInput(
        wants, union, CellLedgerView.of(records), HeldTiles.of(held), CellFreshness(current), focus, trips, taps, trigger, mode, allowance, now,
        packUpdates, parts, versionSeenMs, heldBackTried,
    )

    /** The wants in the order their first step comes in [plan]. */
    private fun wantOrder(plan: RefreshPlan) = plan.steps.flatMap { it.wantIds.take(1) }.distinct()

    @Test
    fun aCellSharedByAFocusWantAndAnotherIsPlannedOnceAtTierOne() {
        val big = want("big", -121.80, 0.20, createdAt = 1)
        val small = want("small", -121.75, 0.05, createdAt = 2)
        val plan = RefreshPlan.plan(input(listOf(big, small), focus = setOf("small")))
        val keys = plan.steps.mapNotNull { it.cell?.key }
        assertEquals(keys.size, keys.toSet().size, "each cell once")
        assertEquals(Cells.union(cells(big), cells(small)), plan.cells(), "every wanted tile planned")
        val shared = WantUnion.intersect(cells(small), cells(big))
        assertTrue(shared.size > 0)
        shared.forEach { c ->
            val s = plan.steps.single { it.cell?.key == c.key }
            assertEquals(RefreshPlan.TIER_FOCUS, s.tier)
            assertEquals(listOf("small"), s.wantIds)
            assertEquals(c.mask or cells(big).mask(c.key), s.cell!!.mask, "with every want's tiles of the cell")
        }
        assertEquals(listOf("small", "big"), wantOrder(plan))
        assertTrue(plan.steps.filter { it.wantIds == listOf("big") }.all { it.tier == RefreshPlan.TIER_REST })
        // Within a want, Cells' order: shallow first, dem before osm.
        val smallKeys = plan.steps.filter { it.wantIds == listOf("small") }.map { it.cell!!.key }
        assertEquals(smallKeys.sortedWith(Cells.ORDER), smallKeys)
    }

    @Test
    fun aWantAlreadyPartRefreshedFinishesFirstThenTheOldestStaleCell() {
        val a = want("a", -121.90, createdAt = 1)
        val b = want("b", -120.90, createdAt = 2)
        val c = want("c", -119.90, createdAt = 3)
        // All three stale: a made whole 40 days ago, b and c 60 days ago (so b, then c, by the oldest cell and creation).
        val recs = whole(cells(a), old, now - 40 * day) + whole(cells(b), old, now - 60 * day) + whole(cells(c), old, now - 60 * day)
        assertEquals(listOf("b", "c", "a"), wantOrder(RefreshPlan.plan(input(listOf(a, b, c), recs))))
        // Half of a refreshed (held at the current version): a finishes first.
        val half = CellSet.Builder().apply { cells(a).walk().take(cells(a).size / 2).forEach { add(it) } }.build()
        val plan = RefreshPlan.plan(input(listOf(a, b, c), recs + whole(half, current, now - day), held = half))
        assertEquals(listOf("a", "b", "c"), wantOrder(plan))
        assertEquals(cells(a).size - half.size, plan.steps.count { it.wantIds == listOf("a") })
        assertTrue(plan.steps.all { it.state == CellState.STALE })
    }

    @Test
    fun aWantStaleOverFourteenDaysMovesUpToTierTwo() {
        val fresh = want("fresh", -121.90, createdAt = 1)
        val behind = want("behind", -120.90, createdAt = 2)
        val recs = whole(cells(fresh), old, now - 5 * day) + whole(cells(behind), old, now - 20 * day)
        val plan = RefreshPlan.plan(input(listOf(fresh, behind), recs))
        assertTrue(plan.steps.filter { it.wantIds == listOf("behind") }.all { it.tier == RefreshPlan.TIER_TRIPS })
        assertTrue(plan.steps.filter { it.wantIds == listOf("fresh") }.all { it.tier == RefreshPlan.TIER_REST })
        assertEquals(listOf("behind", "fresh"), wantOrder(plan))
        assertEquals(14 * day, RefreshPlan.PROMOTE_AFTER_MS)
        // The new versions seen only three days ago: behind is stale three days, not twenty, and stays in tier 3.
        val seen = RefreshPlan.plan(input(listOf(fresh, behind), recs, versionSeenMs = mapOf(dem to now - 3 * day, osm to now - 3 * day)))
        assertTrue(seen.automatic.all { it.tier == RefreshPlan.TIER_REST })
        // A focus want is never moved down.
        assertTrue(RefreshPlan.plan(input(listOf(behind), recs, focus = setOf("behind"))).automatic.all { it.tier == RefreshPlan.TIER_FOCUS })
    }

    @Test
    fun tripsComeSoonerFirstThenSavedRoutesInTierTwo() {
        val later = want("later", -121.90, asks = listOf(Ask.trip("t1")))
        val sooner = want("sooner", -120.90, asks = listOf(Ask.trip("t2")))
        val saved = want("saved", -119.90, asks = listOf(Ask.trip("t3")))
        val rest = want("rest", -118.90)
        val plan = RefreshPlan.plan(input(listOf(rest, saved, later, sooner), trips = mapOf("t1" to now + 9 * day, "t2" to now + 2 * day)))
        assertEquals(listOf("sooner", "later", "saved", "rest"), wantOrder(plan))
        assertEquals(setOf(RefreshPlan.TIER_TRIPS), plan.steps.filter { it.wantIds != listOf("rest") }.map { it.tier }.toSet())
    }

    @Test
    fun aHeldBackCellIsTriedOnceAnAutomaticRun() {
        val w = want("w", -121.80)
        val all = cells(w)
        val stuck = all.walk().last().key
        val rest = CellSet.Builder().apply { all.walk().filter { it.key != stuck }.forEach { add(it) } }.build()
        val recs = whole(rest, current, now - day) + CellRecord(stuck, current.getValue(stuck.route), 0L, CellProgress.HOLD_BACK_RUNS)
        // Opening and the daily check: tried once.
        for (t in listOf(RefreshTrigger.Open, RefreshTrigger.Daily)) {
            val plan = RefreshPlan.plan(input(listOf(w), recs, held = rest, trigger = t))
            assertEquals(CellState.HELD_BACK, plan.automatic.single().state, t.key)
            assertEquals(stuck, plan.automatic.single().cell!!.key)
        }
        // Already tried this run, a resume and a tap: not walked.
        assertTrue(RefreshPlan.plan(input(listOf(w), recs, held = rest, heldBackTried = setOf(stuck))).steps.isEmpty())
        assertTrue(RefreshPlan.plan(input(listOf(w), recs, held = rest, trigger = RefreshTrigger.Resume)).steps.isEmpty())
        assertTrue(RefreshPlan.plan(input(listOf(w), recs, held = rest, trigger = RefreshTrigger.Tap("w", now))).steps.isEmpty())
        // The walk's side (CellProgress.next): only in an automatic run, once.
        val p = CellProgress(all, HeldTiles.of(rest), CellLedgerView.of(recs), CellFreshness(current))
        assertNull(p.next())
        assertEquals(stuck, p.next(heldBackTried = emptySet())?.key)
        assertNull(p.next(heldBackTried = setOf(stuck)))
    }

    @Test
    fun directAndPublicRefuseClassOneAndTapsStillRun() {
        val a = want("a", -121.90)
        val b = want("b", -120.90)
        for ((mode, why) in listOf(RefreshMode.DIRECT to RefreshPlan.REFUSED_DIRECT, RefreshMode.PUBLIC to RefreshPlan.REFUSED_PUBLIC)) {
            val plan = RefreshPlan.plan(input(listOf(a, b), mode = mode))
            assertEquals(why, plan.refused)
            assertTrue(plan.steps.isEmpty(), mode.key)
            assertEquals(0, plan.daysLeft)
            val tapped = RefreshPlan.plan(input(listOf(a, b), mode = mode, trigger = RefreshTrigger.Tap("a", now)))
            assertEquals(cells(a), tapped.cells(), mode.key)
            assertTrue(tapped.steps.all { it.klass == 0 && it.wantIds == listOf("a") })
        }
        val off = RefreshPlan.plan(input(listOf(a, b), allowance = RefreshAllowance(automatic = false)))
        assertEquals(RefreshPlan.REFUSED_OFF, off.refused)
        assertTrue(off.steps.isEmpty())
        assertNull(RefreshPlan.plan(input(listOf(a, b))).refused)
    }

    @Test
    fun tapsComeFirstInTapOrderAndAreNeverCounted() {
        val a = want("a", -121.90)
        val b = want("b", -120.90)
        val c = want("c", -119.90)
        // The day's allowance already spent: the taps still run today, uncounted; automatic work waits for tomorrow.
        val spent = RefreshAllowance(limitBytes = 1_000_000L, usedTodayBytes = 2_000_000L)
        val plan = RefreshPlan.plan(input(listOf(a, b, c), allowance = spent, taps = listOf(RefreshTrigger.Tap("c", now - 10)), trigger = RefreshTrigger.Tap("a", now)))
        assertEquals(listOf("c", "a", "b"), wantOrder(plan))
        assertTrue(plan.tapped.all { !it.counted && it.firstDay == 0 && it.tier == 0 })
        assertEquals(cells(c).size + cells(a).size, plan.tapped.size)
        assertTrue(plan.automatic.all { it.counted && it.firstDay >= 1 && it.wantIds == listOf("b") })
        assertEquals(0L, plan.countedBytes(0))
        // Taps do not move class 1's days: the same automatic plan with and without them.
        val untapped = RefreshPlan.plan(input(listOf(b), allowance = spent))
        assertEquals(untapped.daysLeft, plan.daysLeft)
        assertEquals(untapped.automatic.map { it.days }, plan.automatic.map { it.days })
    }

    @Test
    fun overTheLimitClassOneCarriesOnTheNextLocalDay() {
        val w = want("w", -121.90, 0.30, maxZoom = 14)
        val unlimited = RefreshPlan.plan(input(listOf(w)))
        val total = unlimited.automatic.sumOf { it.bytes }
        assertEquals(1, unlimited.daysLeft)
        val limit = total / 3
        val used = limit / 2
        val plan = RefreshPlan.plan(input(listOf(w), allowance = RefreshAllowance(limitBytes = limit, usedTodayBytes = used, localDay = 20_000)))
        val biggest = plan.automatic.maxOf { it.bytes }
        assertTrue(plan.daysLeft >= 3, "daysLeft ${plan.daysLeft}")
        assertEquals(20_000L + plan.daysLeft - 1, plan.finishDay)
        for (d in 0 until plan.daysLeft) {
            val room = if (d == 0) limit - used else limit
            val steps = plan.automatic.filter { it.firstDay == d }
            assertTrue(steps.isNotEmpty(), "day $d")
            // A day stops after the cell in flight: under the room before its last cell, at most one cell past it.
            assertTrue(steps.dropLast(1).sumOf { it.bytes } < room, "day $d")
            assertTrue(plan.countedBytes(d) < room + biggest, "day $d")
            if (d < plan.daysLeft - 1) assertTrue(plan.countedBytes(d) >= room, "day $d is full")
        }
        assertEquals(total, (0 until plan.daysLeft).sumOf { plan.countedBytes(it) })
        // The same order as unlimited: the limit cuts the queue into days, it never reorders it.
        assertEquals(unlimited.steps.map { it.cell!!.key }, plan.steps.map { it.cell!!.key })
        assertEquals(plan.daysLeft, plan.json()["daysLeft"])
    }

    @Test
    fun aPackIsOneStepCarriedAcrossDays() {
        val box = AreaShape.Box(-121.86, 46.78, -121.66, 46.93) // rainier's box
        val pack = Want("p", "rainier-z13", 0L, listOf(Ask.USER), box, storedDepths = WantDepths(13, 0, 13), pack = "rainier-z13")
        val behind = Want("q", "rainier drawn", 1L, listOf(Ask.trip("t1")), box, storedDepths = WantDepths(13, 0, 13), pack = "rainier-z13")
        val other = want("other", -120.40)
        val mb = 1_000_000L
        val update = PackUpdate("rainier-z13", totalBytes = 250 * mb, doneBytes = 10 * mb, offeredAtMs = now - day)
        val plan = RefreshPlan.plan(
            input(listOf(other, pack, behind), packUpdates = listOf(update), trips = mapOf("t1" to now + day), allowance = RefreshAllowance(limitBytes = 100 * mb, usedTodayBytes = 30 * mb)),
        )
        val step = plan.steps.single { it.pack != null }
        assertEquals(listOf("p", "q"), step.wantIds)
        assertEquals(RefreshPlan.TIER_TRIPS, step.tier, "its wants' best tier (q's trip)")
        assertEquals(240 * mb, step.bytes)
        assertEquals(listOf(0 to 70 * mb, 1 to 100 * mb, 2 to 70 * mb), step.days)
        assertEquals(0, plan.steps.indexOf(step), "tier 2 before other's tier 3")
        assertTrue(plan.automatic.filter { it.cell != null }.all { it.firstDay == 2 && it.wantIds == listOf("other") })
        assertEquals(3, plan.daysLeft)
        // No newer pack offered: nothing for it; tapped: one uncounted step today.
        assertTrue(RefreshPlan.plan(input(listOf(pack, behind))).steps.isEmpty())
        val tapped = RefreshPlan.plan(input(listOf(pack, behind), packUpdates = listOf(update), trigger = RefreshTrigger.Tap("q", now), allowance = RefreshAllowance(limitBytes = mb)))
        val t = tapped.steps.single()
        assertEquals(0, t.klass)
        assertEquals(listOf(0 to 240 * mb), t.days)
        assertEquals(0, tapped.daysLeft)
    }

    @Test
    fun inDirectModeATapStartsOnePart() {
        val lat = 46.853
        val lon = -121.76
        val h = 0.3
        val area = AreaOfInterest(
            AreaShape.Polygon(listOf(listOf(AreaPoint(lat - h, lon - h), AreaPoint(lat - h, lon + h), AreaPoint(lat + h * 0.7, lon + h * 0.4), AreaPoint(lat + h, lon - h)))),
            10, 14, "ring", 12,
        )
        val m = AreaManifest(area.id, "ring", area, AreaManifest.STATUS_READY, AreaManifest.tileItems(area, 10..12, 10..14))
        val parts = AreaParts.cut(m, 600, 50_000_000)
        assertTrue(parts.count >= 3, "parts ${parts.count}")
        val w = Want("ring", "ring", 0L, listOf(Ask.USER), area.shape, ZoomTriple.of(area))
        val direct = mapOf("ring" to DirectParts(parts, next = 1))
        val one = RefreshPlan.plan(input(listOf(w), mode = RefreshMode.DIRECT, parts = direct, trigger = RefreshTrigger.Tap("ring", now)))
        assertEquals(setOf(1), one.steps.map { it.part }.toSet())
        for (s in one.steps) s.cell!!.forEachTile { x, y -> assertEquals(1, parts.partOf(s.cell!!.key.z, x, y)) }
        // A second tap: the next part, after the first.
        val two = RefreshPlan.plan(input(listOf(w), mode = RefreshMode.DIRECT, parts = direct, taps = listOf(RefreshTrigger.Tap("ring", now - 5)), trigger = RefreshTrigger.Tap("ring", now)))
        assertEquals(listOf(1, 2), two.steps.mapNotNull { it.part }.distinct())
        // A server takes the whole want on one tap, the parts ignored.
        val server = RefreshPlan.plan(input(listOf(w), parts = direct, trigger = RefreshTrigger.Tap("ring", now), allowance = RefreshAllowance(automatic = false)))
        assertEquals(cells(w), server.cells())
        assertTrue(server.steps.all { it.part == null })
    }

    @Test
    fun thePlansOrderDrivesTheWalk() {
        val a = want("a", -121.90, createdAt = 1)
        val b = want("b", -120.90, createdAt = 2)
        val plan = RefreshPlan.plan(input(listOf(a, b), focus = setOf("b")))
        val both = Cells.union(cells(a), cells(b))
        val p = CellProgress(both, HeldTiles.NONE, CellLedgerView.EMPTY, CellFreshness(current))
        val order = plan.order()
        val walked = generateSequence(p.next(order = order)) { p.next(it.key, order) }.map { it.key }.toList()
        assertEquals(plan.steps.map { it.cell!!.key }, walked)
        assertEquals("b", plan.steps.first().wantIds.single())
        // A key not planned sorts after every planned one.
        val far = CellKey(src, osm, 12, 1, 1)
        assertTrue(order.compare(plan.steps.last().cell!!.key, far) < 0)
        assertNotNull(plan.json()["first"])
    }
}
