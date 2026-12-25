package io.github.jasondorjeshort.dystopo.areas

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BlockPickTest {
    private fun copy(id: String, depth: Int?, rank: Int = 1, dataMs: Long? = null, fetched: Long = 0L, dataset: String = id) =
        BlockCopy(id, dataset, depth, rank, BlockVersion(null, dataMs), fetched)

    private fun pick(wanted: Int?, vararg c: BlockCopy) = BlockPick.pick(c.toList(), wanted)!!.let { it.copy.id to it.step }

    @Test
    fun theFiveStepsInTurn() {
        assertEquals("a" to PickStep.ONLY, pick(14, copy("a", null)))
        assertEquals("a" to PickStep.COMPLETE, pick(13, copy("a", 13, rank = 0), copy("b", 12, rank = 2)))
        assertEquals("b" to PickStep.DEEPER, pick(13, copy("a", 13, rank = 2), copy("b", 14, rank = 0)))
        assertEquals("a" to PickStep.RANK, pick(14, copy("a", 14, rank = 2, dataMs = 1), copy("b", 14, rank = 1, dataMs = 9)))
        assertEquals("b" to PickStep.NEWER, pick(14, copy("a", 14, dataMs = 1), copy("b", 14, dataMs = 9)))
        assertEquals("a" to PickStep.KEY, pick(14, copy("b", 14), copy("a", 14)))
        // One dataset twice at one date: the one fetched last.
        assertEquals("new" to PickStep.KEY, pick(14, copy("new", 14, dataMs = 5, fetched = 9, dataset = "s"), copy("a", 14, dataMs = 5, fetched = 7, dataset = "s")))
        assertNull(BlockPick.pick(emptyList(), 14))
    }

    /** T573a: a clock's word on dates, and what two copies of one dataset are compared by. */
    @Test
    fun aDateAheadCountsForNothingUnlessTheClockIsBehind() {
        val day = BlockClock.AHEAD_MS
        val clock = BlockClock(100 * day, builtMs = 90 * day)
        assertEquals(listOf(101 * day, 0L, 5L), listOf(101 * day, 101 * day + 1, 5L).map(clock::date))
        val ahead = copy("a", 14, dataMs = 400 * day, fetched = 99 * day)
        assertEquals(0L, clock.of(ahead).dateMs)
        assertEquals(99 * day, clock.of(ahead).fetchedAtMs)
        val honest = copy("b", 14, dataMs = 98 * day, fetched = 99 * day)
        assertEquals(honest, clock.of(honest))
        assertEquals("b" to PickStep.NEWER, pick(14, clock.of(ahead), clock.of(honest)))
        assertTrue(clock.isOld(400 * day, 30 * day), "no date is older than any")
        val behind = BlockClock(day, builtMs = 90 * day)
        assertEquals(ahead, behind.of(ahead))
        assertEquals(false, behind.isOld(0L, day))
        // The first three steps alone.
        assertEquals(0, BlockPick.compareWorth(copy("a", 14, dataMs = 1), copy("b", 14, dataMs = 9), 14))
        assertTrue(BlockPick.compareWorth(copy("a", 14, rank = 2, dataMs = 1), copy("b", 14, rank = 1, dataMs = 9), 14) > 0)
        assertTrue(BlockPick.compareWorth(copy("a", 13, rank = 2), copy("b", 14, rank = 0), 14) < 0)
    }

    @Test
    fun groundNoAreaWantsIsJudgedToItsOwnDepth() {
        assertEquals("b" to PickStep.DEEPER, pick(null, copy("a", 12, rank = 2), copy("b", 13, rank = 0)))
        assertEquals("a" to PickStep.COMPLETE, pick(null, copy("a", 11), copy("b", null, rank = 2)))
    }

    /** Invariant 7: the pick is one of the copies, the same in any order; without it the best of the others is. */
    @Test
    fun thePickExistsInAnyOrderAndRemovingItRevealsTheNext() = RandomAreas.property(300) { r ->
        // Few values, so that ties reach every step.
        fun any(i: Int) = BlockCopy(
            "c$i", "d${r.nextInt(3)}", listOf(null, 11, 12, 13, 14)[r.nextInt(5)], r.nextInt(3),
            BlockVersion(null, if (r.nextBoolean()) r.nextLong(3) else null), r.nextLong(3),
        )
        val copies = List(1 + r.nextInt(6)) { any(it) }
        val wanted = listOf(null, 11, 13, 14)[r.nextInt(4)]
        val best = BlockPick.pick(copies, wanted)!!
        assertTrue(best.copy in copies)
        assertEquals(copies.toSet(), (best.others + best.copy).toSet())
        repeat(5) { assertEquals(best, BlockPick.pick(copies.shuffled(r), wanted)) }
        assertEquals(best.others.firstOrNull(), BlockPick.pick(copies - best.copy, wanted)?.copy)
        if (copies.any { it.completeTo(wanted) }) assertTrue(best.copy.completeTo(wanted), "an incomplete copy over a complete one")
    }

    @Test
    fun aMapBlocksRankIsItsDeepestLevels() {
        val key = BlockKey(BlockLayer.MAP, 11, 331, 722)
        fun rank(f: (z: Int, i: Int) -> MapSchema?) = BlockPick.schemaRank(key) { z, x, y -> f(z, BlockTiles.index(key, z, x, y)) }
        assertEquals(BlockPick.RANK_OUTDOORS, rank { z, _ -> if (z == 14) MapSchema.OUTDOORS else MapSchema.PUBLIC })
        assertEquals(BlockPick.RANK_PUBLIC, rank { _, i -> if (i == 84) MapSchema.PUBLIC else MapSchema.OUTDOORS })
        assertEquals(BlockPick.RANK_PUBLIC, rank { _, i -> if (i == 84) MapSchema.UNKNOWN else MapSchema.OUTDOORS })
        assertEquals(BlockPick.RANK_PUBLIC, rank { _, _ -> MapSchema.MIXED })
        assertEquals(BlockPick.RANK_UNKNOWN, rank { _, _ -> MapSchema.UNKNOWN })
        // Held to z13; a tile the source has none of says nothing; none at all.
        assertEquals(BlockPick.RANK_OUTDOORS, rank { z, i -> if (z == 14 || i == 20) null else MapSchema.OUTDOORS })
        assertEquals(BlockPick.RANK_UNKNOWN, rank { _, _ -> null })
    }
}
