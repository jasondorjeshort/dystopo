package io.github.jasondorjeshort.dystopo.areas

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** T573a: [RefreshPlanTest]'s rules once more, by block ([BlockRefreshPlan]); the names are the same where the rule is. */
class BlockRefreshPlanTest {
    private val src = "10.0.2.2_8765"
    private val day = 24L * 3600 * 1000
    private val now = 1_764_000_000_000L
    private val old = mapOf(BlockLayer.ELEVATION to BlockVersion("d1"), BlockLayer.MAP to BlockVersion("o1"))
    private val current = mapOf(BlockLayer.ELEVATION to BlockVersion("d2"), BlockLayer.MAP to BlockVersion("o2"))

    /** A box in Washington by Rainier (public), [w] degrees west to east from [lon]. */
    private fun want(id: String, lon: Double, w: Double = 0.05, createdAt: Long = 0L, asks: List<Ask> = listOf(Ask.USER)): Want {
        val a = AreaOfInterest(AreaShape.Box(lon, 46.80, lon + w, 46.80 + w), 8, 15, id)
        return Want(id, id, createdAt, asks, a.shape, ZoomTriple.of(a))
    }

    /** What [w] asks without its trunk, which areas a degree apart would share. */
    private fun blocks(w: Want): BlockSet = BlockSet.of(Blocks.wanted(listOf(AreaAsk.of(w)!!)).walk().map { it.first }.filter { !it.isTrunk }.asIterable())
    private fun keys(w: Want): Set<BlockKey> = blocks(w).walk().map { it.first }.toSet()

    private fun copies(keys: Iterable<BlockKey>, versions: Map<BlockLayer, BlockVersion>, at: Long) =
        keys.associateWith { BlockCopy("h", src, it.deepest, 1, versions.getValue(it.layer), at) }

    private fun input(
        wants: List<Want>, held: Map<BlockKey, BlockCopy> = emptyMap(), focus: Set<String> = emptySet(), trigger: RefreshTrigger = RefreshTrigger.Open,
        mode: RefreshMode = RefreshMode.SERVER, allowance: RefreshAllowance = RefreshAllowance(), taps: List<RefreshTrigger.Tap> = emptyList(),
        trips: Map<String, Long> = emptyMap(), versionSeenMs: Map<BlockLayer, Long> = emptyMap(), heldBack: Set<BlockKey> = emptySet(),
        heldBackTried: Set<BlockKey> = emptySet(), sets: (Want) -> BlockSet = ::blocks, versions: Map<BlockLayer, BlockVersion> = current, checkedMs: (BlockKey) -> Long = { 0L },
    ) = BlockRefreshInput(
        wants, sets, BlockPlan(BlockSet.of(wants.flatMap { w -> sets(w).walk().map { it.first } }), 1, now, { listOfNotNull(held[it]) }, { SourceOffer(src, versions.getValue(it.layer)) }),
        checkedMs, { it in heldBack }, focus = focus, trips = trips, taps = taps, trigger = trigger, mode = mode, allowance = allowance, nowMs = now, versionSeenMs = versionSeenMs, heldBackTried = heldBackTried,
    )

    private fun wantOrder(plan: BlockRefreshPlan) = plan.steps.map { it.wantId }.distinct()
    private fun planned(plan: BlockRefreshPlan) = plan.steps.map { it.need.key }

    @Test
    fun aBlockSharedByAFocusWantAndAnotherIsPlannedOnceAtTierOne() {
        val big = want("big", -121.80, 0.20, createdAt = 1)
        val small = want("small", -121.75, 0.05, createdAt = 2)
        val plan = BlockRefreshPlan.plan(input(listOf(big, small), focus = setOf("small")))
        val all = planned(plan)
        assertEquals(all.size, all.toSet().size, "each block once")
        assertEquals(keys(big) + keys(small), all.toSet(), "every block planned")
        val shared = keys(big).intersect(keys(small))
        assertTrue(shared.isNotEmpty())
        for (s in plan.steps.filter { it.need.key in shared }) assertEquals(RefreshPlan.TIER_FOCUS to "small", s.tier to s.wantId)
        assertEquals(listOf("small", "big"), wantOrder(plan))
        assertTrue(plan.steps.filter { it.wantId == "big" }.all { it.tier == RefreshPlan.TIER_REST })
    }

    @Test
    fun aWantAlreadyPartRefreshedFinishesFirstThenTheOldestStaleBlock() {
        val a = want("a", -121.90, createdAt = 1)
        val b = want("b", -120.90, createdAt = 2)
        val c = want("c", -119.90, createdAt = 3)
        val held = copies(keys(a), old, now - 40 * day) + copies(keys(b), old, now - 60 * day) + copies(keys(c), old, now - 60 * day)
        assertEquals(listOf("b", "c", "a"), wantOrder(BlockRefreshPlan.plan(input(listOf(a, b, c), held))))
        val half = keys(a).take(keys(a).size / 2)
        val plan = BlockRefreshPlan.plan(input(listOf(a, b, c), held + copies(half, current, now - day)))
        assertEquals(listOf("a", "b", "c"), wantOrder(plan))
        assertEquals(keys(a) - half.toSet(), plan.steps.filter { it.wantId == "a" }.map { it.need.key }.toSet())
        assertTrue(plan.steps.all { it.need.state == BlockState.STALE })
    }

    @Test
    fun aWantStaleOverFourteenDaysMovesUpToTierTwo() {
        val fresh = want("fresh", -121.90, createdAt = 1)
        val behind = want("behind", -120.90, createdAt = 2)
        val held = copies(keys(fresh), old, now - 5 * day) + copies(keys(behind), old, now - 20 * day)
        val plan = BlockRefreshPlan.plan(input(listOf(fresh, behind), held))
        assertTrue(plan.steps.filter { it.wantId == "behind" }.all { it.tier == RefreshPlan.TIER_TRIPS })
        assertTrue(plan.steps.filter { it.wantId == "fresh" }.all { it.tier == RefreshPlan.TIER_REST })
        assertEquals(listOf("behind", "fresh"), wantOrder(plan))
        val seen = BlockRefreshPlan.plan(input(listOf(fresh, behind), held, versionSeenMs = BlockLayer.entries.associateWith { now - 3 * day }))
        assertTrue(seen.automatic.isNotEmpty() && seen.automatic.all { it.tier == RefreshPlan.TIER_REST })
        assertTrue(BlockRefreshPlan.plan(input(listOf(behind), held, focus = setOf("behind"))).automatic.all { it.tier == RefreshPlan.TIER_FOCUS })
        // Without versions: since the day it passed the age.
        val none = BlockLayer.entries.associateWith { BlockVersion() }
        for ((past, tier) in listOf(13L to RefreshPlan.TIER_REST, 15L to RefreshPlan.TIER_TRIPS)) {
            val aged = keys(behind).associateWith { BlockCopy("h", src, it.deepest, 1, fetchedAtMs = now - it.layer.maxAgeMs - past * day) }
            assertEquals(setOf(tier), BlockRefreshPlan.plan(input(listOf(behind), aged, versions = none)).automatic.map { it.tier }.toSet(), "$past days")
        }
    }

    @Test
    fun tripsComeSoonerFirstThenSavedRoutesInTierTwo() {
        val later = want("later", -121.90, asks = listOf(Ask.trip("t1")))
        val sooner = want("sooner", -120.90, asks = listOf(Ask.trip("t2")))
        val saved = want("saved", -119.90, asks = listOf(Ask.trip("t3")))
        val rest = want("rest", -118.90)
        val plan = BlockRefreshPlan.plan(input(listOf(rest, saved, later, sooner), trips = mapOf("t1" to now + 9 * day, "t2" to now + 2 * day)))
        assertEquals(listOf("sooner", "later", "saved", "rest"), wantOrder(plan))
        assertEquals(setOf(RefreshPlan.TIER_TRIPS), plan.steps.filter { it.wantId != "rest" }.map { it.tier }.toSet())
    }

    @Test
    fun aHeldBackBlockIsTriedOnceAnAutomaticRun() {
        val w = want("w", -121.80)
        val stuck = keys(w).last()
        val held = copies(keys(w) - stuck, current, now - day)
        for (t in listOf(RefreshTrigger.Open, RefreshTrigger.Daily)) {
            val s = BlockRefreshPlan.plan(input(listOf(w), held, trigger = t, heldBack = setOf(stuck))).automatic.single()
            assertEquals(stuck to true, s.need.key to s.heldBack, t.key)
        }
        assertTrue(BlockRefreshPlan.plan(input(listOf(w), held, heldBack = setOf(stuck), heldBackTried = setOf(stuck))).steps.isEmpty())
        assertTrue(BlockRefreshPlan.plan(input(listOf(w), held, heldBack = setOf(stuck), trigger = RefreshTrigger.Resume)).steps.isEmpty())
        // A tap first clears the block's failures; one that still counts is not asked by it.
        assertTrue(BlockRefreshPlan.plan(input(listOf(w), held, heldBack = setOf(stuck), trigger = RefreshTrigger.Tap("w", now))).steps.isEmpty())
    }

    @Test
    fun directAndPublicRefuseClassOneAndTapsStillRun() {
        val a = want("a", -121.90)
        val b = want("b", -120.90)
        for ((mode, why) in listOf(RefreshMode.DIRECT to RefreshPlan.REFUSED_DIRECT, RefreshMode.PUBLIC to RefreshPlan.REFUSED_PUBLIC)) {
            val plan = BlockRefreshPlan.plan(input(listOf(a, b), mode = mode))
            assertEquals(why, plan.refused)
            assertTrue(plan.steps.isEmpty(), mode.key)
            assertEquals(0, plan.daysLeft)
            // The whole area, whatever its size, and a second tap of it is the same.
            val tapped = BlockRefreshPlan.plan(input(listOf(a, b), mode = mode, taps = listOf(RefreshTrigger.Tap("a", now - 5)), trigger = RefreshTrigger.Tap("a", now)))
            assertEquals(keys(a), planned(tapped).toSet(), mode.key)
            assertEquals(keys(a).size, tapped.steps.size)
            assertTrue(tapped.steps.all { it.klass == 0 && it.wantId == "a" })
        }
        val off = BlockRefreshPlan.plan(input(listOf(a, b), allowance = RefreshAllowance(automatic = false)))
        assertEquals(RefreshPlan.REFUSED_OFF, off.refused)
        assertTrue(off.steps.isEmpty())
        assertNull(BlockRefreshPlan.plan(input(listOf(a, b))).refused)
    }

    @Test
    fun tapsComeFirstInTapOrderAndAreNeverCounted() {
        val a = want("a", -121.90)
        val b = want("b", -120.90)
        val c = want("c", -119.90)
        val spent = RefreshAllowance(limitBytes = 1_000_000L, usedTodayBytes = 2_000_000L)
        val plan = BlockRefreshPlan.plan(input(listOf(a, b, c), allowance = spent, taps = listOf(RefreshTrigger.Tap("c", now - 10)), trigger = RefreshTrigger.Tap("a", now)))
        assertEquals(listOf("c", "a", "b"), wantOrder(plan))
        assertTrue(plan.tapped.all { !it.counted && it.day == 0 && it.tier == 0 })
        assertEquals(keys(c).size + keys(a).size, plan.tapped.size)
        assertTrue(plan.automatic.all { it.counted && it.day >= 1 && it.wantId == "b" })
        assertEquals(0L, plan.countedBytes(0))
        assertEquals(plan.tapped, plan.today())
        val untapped = BlockRefreshPlan.plan(input(listOf(b), allowance = spent))
        assertEquals(untapped.daysLeft, plan.daysLeft)
        assertEquals(untapped.automatic.map { it.day }, plan.automatic.map { it.day })
    }

    @Test
    fun overTheLimitClassOneCarriesOnTheNextLocalDay() {
        val w = want("w", -121.90, 0.30)
        val unlimited = BlockRefreshPlan.plan(input(listOf(w)))
        val total = unlimited.automatic.sumOf { it.bytes }
        assertEquals(1, unlimited.daysLeft)
        val limit = total / 3
        val used = limit / 2
        val plan = BlockRefreshPlan.plan(input(listOf(w), allowance = RefreshAllowance(limitBytes = limit, usedTodayBytes = used, localDay = 20_000)))
        val biggest = plan.automatic.maxOf { it.bytes }
        assertTrue(plan.daysLeft >= 3, "daysLeft ${plan.daysLeft}")
        assertEquals(20_000L + plan.daysLeft - 1, plan.finishDay)
        for (d in 0 until plan.daysLeft) {
            val room = if (d == 0) limit - used else limit
            val steps = plan.automatic.filter { it.day == d }
            assertTrue(steps.isNotEmpty(), "day $d")
            assertTrue(steps.dropLast(1).sumOf { it.bytes } < room, "day $d: it stops after the block in hand")
            assertTrue(plan.countedBytes(d) < room + biggest, "day $d")
            if (d < plan.daysLeft - 1) assertTrue(plan.countedBytes(d) >= room, "day $d is full")
        }
        assertEquals(total, (0 until plan.daysLeft).sumOf { plan.countedBytes(it) })
        assertEquals(planned(unlimited), planned(plan), "the limit cuts the queue into days and never reorders it")
        assertEquals(plan.daysLeft, plan.json()["daysLeft"])
    }

    @Test
    fun thePlansOrderDrivesTheWalk() {
        val a = want("a", -121.90, createdAt = 1)
        val b = want("b", -120.90, createdAt = 2)
        val plan = BlockRefreshPlan.plan(input(listOf(a, b), focus = setOf("b")))
        assertEquals(planned(plan), (keys(a) + keys(b)).sortedWith(plan.order()))
        assertEquals("b", plan.steps.first().wantId)
        val far = BlockKey(BlockLayer.MAP, 8, 1, 1)
        assertTrue(plan.order().compare(plan.steps.last().need.key, far) < 0)
        assertNotNull(plan.json()["first"])
    }

    /** One area by itself: its trunk, then what is missing, then what is stale, the one longest unchecked first. */
    @Test
    fun withinAWantWhatIsMissingComesBeforeWhatIsStale() {
        val w = want("w", -121.80)
        val all = { x: Want -> Blocks.wanted(listOf(AreaAsk.of(x)!!)) }
        val (trunk, rest) = all(w).walk().map { it.first }.toList().partition { it.isTrunk }
        val missing = rest.filterIndexed { i, _ -> i % 3 == 0 }.toSet()
        val held = (trunk + rest).filter { it !in missing }.withIndex().associate { (i, k) -> k to BlockCopy("h", src, k.deepest, 1, old.getValue(k.layer), now - (1 + i * 7 % 11) * day) }
        val looked = rest.first { it !in missing }
        val plan = BlockRefreshPlan.plan(input(listOf(w), held, sets = all, checkedMs = { if (it == looked) now else 0L }))
        val order = planned(plan)
        assertEquals(trunk.toSet() + rest, order.toSet())
        assertEquals(trunk.toSet(), order.take(trunk.size).toSet())
        assertEquals(missing, order.drop(trunk.size).take(missing.size).toSet())
        val stale = order.drop(trunk.size + missing.size)
        assertEquals(looked, stale.last(), "looked at last, whenever it was fetched")
        val dates = stale.dropLast(1).map { held.getValue(it).fetchedAtMs }
        assertEquals(dates.sorted(), dates)
        // An unpinned want and one behind a pack are not refreshed by themselves.
        assertTrue(BlockRefreshPlan.plan(input(listOf(w.copy(flags = w.flags.copy(keep = false))), sets = { all(w) })).steps.isEmpty())
        assertTrue(BlockRefreshPlan.plan(input(listOf(w.copy(pack = "p")), sets = { all(w) })).steps.isEmpty())
    }

    /** A block whose tiles lie on the phone already costs nothing: it waits for no day and uses none up. */
    @Test
    fun whatLiesOnThePhoneWaitsForNoDay() {
        val a = want("a", -121.90)
        val i = input(listOf(a), allowance = RefreshAllowance(limitBytes = 10, usedTodayBytes = 10))
        val free = keys(a).filter { it.layer == BlockLayer.MAP }.toSet()
        val plan = BlockRefreshPlan.plan(BlockRefreshInput(i.wants, i.sets, i.plan, bytes = { if (it.key in free) 0L else 10L }, allowance = i.allowance, nowMs = now))
        assertEquals(free, plan.today().map { it.need.key }.toSet())
        assertEquals(keys(a).size - free.size + 1, plan.daysLeft)
    }
}
