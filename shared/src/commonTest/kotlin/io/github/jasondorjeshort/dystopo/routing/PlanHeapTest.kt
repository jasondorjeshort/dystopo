package io.github.jasondorjeshort.dystopo.routing

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** T578d: what a plan is told of a heap that also holds garbage and what others drop when asked to. */
class PlanHeapTest {
    private val mb = 1L shl 20

    private inner class Heap(var free: Long, var garbage: Long = 0, var caches: Long = 0) {
        val collected = ArrayList<Boolean>()
        val plan = PlanHeap({ free }, { first ->
            collected += first
            free += garbage; garbage = 0
            if (first) { free += caches; caches = 0 }
        })
        fun ask(n: Long): Boolean = plan.fits(n).also { if (it) take(n) }

        /** As the runtime does by itself, when nothing is free any more. */
        private fun take(n: Long) {
            if (free < n) { free += garbage; garbage = 0 }
            check(free >= n) { "out of memory" }
            free -= n
        }
        fun waste(n: Long) { take(n); garbage += n }
    }

    @Test
    fun aHeapWithRoomIsNotCollected() {
        val h = Heap(400 * mb, garbage = 100 * mb)
        repeat(300) { assertTrue(h.ask(mb)) }
        assertEquals(emptyList(), h.collected)
    }

    @Test
    fun garbageAndCachesEndNoPlan() {
        val h = Heap(30 * mb, garbage = 100 * mb, caches = 60 * mb)
        assertTrue(h.ask(160 * mb))
        assertEquals(listOf(true), h.collected)
        assertFalse(h.ask(8 * mb), "it would take of the ${PlanHeap.KEEP_FREE_BYTES} bytes the others need")
        assertEquals(listOf(true, false), h.collected, "the caches are dropped once a plan")
        assertEquals(8 * mb, h.plan.json()["refusedBytes"])
    }

    /** A search near the end of the heap that makes garbage all the while: what is known to be left is not asked of the collector again. */
    @Test
    fun garbageMadeSinceCallsForNoCollectionAtEachQuestion() {
        val h = Heap(10 * mb, garbage = 164 * mb)
        repeat(150) {
            assertTrue(h.ask(mb), "$it")
            h.waste(mb)
        }
        assertTrue(h.collected.size <= 2, "${h.collected}")
        assertFalse(h.ask(mb))
    }

    /** A plan of 13 searches, each where the one before, or the app, left garbage. */
    @Test
    fun eachSearchOfAPlanMayCollectOnce() {
        val all = 200 * mb
        var free = 10 * mb; var times = 0
        val h = PlanHeap({ free }, { times++; free = all })
        repeat(13) { n ->
            assertTrue(h.fits(150 * mb), "search ${n + 1}")
            free = 10 * mb
        }
        assertEquals(13, times)
    }

    /** Others take what each collection frees: the plan ends, and does not collect before each piece. */
    @Test
    fun aPlanCollectsAFewTimesAtMost() {
        var free = 0L; var times = 0
        val h = PlanHeap({ free }, { times++; free = PlanHeap.KEEP_FREE_BYTES + mb })
        var granted = 0
        while (h.fits(mb)) { granted++; free = 0; check(granted < 1000) }
        assertEquals(PlanHeap.MOST_COLLECTIONS to PlanHeap.MOST_COLLECTIONS, times to granted)
        assertEquals(times, h.json()["collections"])
    }

    @Test
    fun aTestsNumberIsHeldAgainstEachQuestion() {
        val h = PlanHeap({ error("not read") }, { error("not collected") }) { 100L }
        assertEquals(listOf(true, true, false), listOf(100L, 100L, 101L).map(h::fits))
    }

    /** The arrays of the join, copied one after the other: the most they take beside what they had. */
    @Test
    fun whatAGrowthTakesIsKnownBeforeIt() {
        val widths = listOf(8, 4, 4, 1, 8, 4, 4, 8)
        for ((old, new) in listOf(0 to 64, 1000 to 2000, 1000 to 9000)) {
            var now = widths.sumOf { it.toLong() * old }
            val was = now
            var most = 0L
            for (w in widths) { now += w.toLong() * new; most = maxOf(most, now); now -= w.toLong() * old }
            assertEquals(most - was, JoinedRouter.growthBytes(old, new))
        }
    }
}
