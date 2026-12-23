package io.github.jasondorjeshort.dystopo.areas

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** T563: the plan driven by a store in memory, as T573a's reconciler will drive it. */
class BlockPlanTest {
    private val day = 24L * 3600 * 1000

    /** A phone and its source, both in memory: what the plan says is done at once. */
    private class Phone(var now: Long = 1_000L * 24 * 3600 * 1000) {
        val held = HashMap<BlockKey, List<BlockCopy>>()
        val notes = HashMap<BlockKey, WorseNote>()
        var areas = mapOf<String, AreaOfInterest>()
        var generation = 1L
        var readable = true
        var source = "server"
        var version = BlockVersion("v1")
        var knownRank: Int? = null
        var gives: (BlockKey) -> Int = { BlockPick.RANK_PUBLIC }
        var fails: (BlockKey) -> Boolean = { false }
        val asked = ArrayList<BlockKey>()
        private var n = 0

        fun wantedNow() = RandomAreas.wanted(areas.values.toList())
        fun plan(wanted: BlockSet? = if (readable) wantedNow() else null) = BlockPlan(
            wanted, generation, now, { held[it].orEmpty() }, { SourceOffer(source, version, knownRank) }, { notes[it] },
            { id -> areas[id]?.let { RandomAreas.wanted(listOf(it)) } },
        )

        fun arrived(key: BlockKey, depth: Int) = BlockCopy("b${n++}", source, depth, gives(key), version, now)

        /** One run: every fetch, then every refresh; a copy that goes must have lost to the block just written. */
        fun run(): Int {
            asked.clear()
            val plan = plan()
            for (need in plan.toFetch().toList() + plan.toRefresh().toList()) {
                asked += need.key
                if (!fails(need.key)) commit(plan, need.key, arrived(need.key, need.depth))
            }
            return asked.size
        }

        fun commit(plan: BlockPlan, key: BlockKey, copy: BlockCopy, replacing: Set<String> = emptySet()): CommitAct {
            val act = plan.commit(key, copy, replacing)
            when (act) {
                is CommitAct.Commit -> {
                    val freed = act.frees.map { it.id }.toSet()
                    for (c in act.frees) assertTrue(c.id in replacing || !plan.isProtected(key, c), "$c is protected")
                    held[key] = held[key].orEmpty().filter { it.id !in freed } + copy.copy(depth = act.depth ?: copy.depth)
                }
                is CommitAct.Worse -> act.note?.let { notes[key] = it }
                else -> Unit
            }
            return act
        }

        /** The user's act: the list saved, then what it lets go written down. */
        fun change(to: Map<String, AreaOfInterest>): BlockRelease {
            val before = wantedNow()
            areas = to
            return BlockRelease.of(before, wantedNow(), ++generation)
        }

        fun carryOut(release: BlockRelease, plan: BlockPlan = plan()) {
            for (key in held.keys.toList()) held[key] = held.getValue(key).mapNotNull { c ->
                when (val act = plan.act(release, key, c)) {
                    ReleaseAct.Keep -> c
                    ReleaseAct.Delete -> null
                    is ReleaseAct.Cut -> c.copy(depth = act.depth)
                }
            }
        }

        fun snapshot() = held.filterValues { it.isNotEmpty() }.toMap()
    }

    private fun named(r: Random) = RandomAreas.areas(r, 3).withIndex().associate { "a${it.index}" to it.value }

    /** Invariant 3: a run with no failure meets every want, whatever was held and whatever the source gives; the next does nothing. */
    @Test
    fun aRunMeetsEveryWantAndASecondDoesNothing() = RandomAreas.property { r ->
        val p = Phone()
        p.areas = named(r)
        p.gives = { k -> (k.x * 31 + k.y) % 3 }
        for ((key, depth) in p.wantedNow().walk()) if (r.nextInt(3) > 0) {
            p.held[key] = List(1 + r.nextInt(2)) {
                BlockCopy(
                    "old$it", listOf("server", "other", "file")[r.nextInt(3)], listOf(null, key.z, depth, key.deepest)[r.nextInt(4)], r.nextInt(3),
                    BlockVersion(listOf(null, "v0", "v1")[r.nextInt(3)], listOf(null, 990 * day)[r.nextInt(2)]), p.now - r.nextLong(500) * day,
                    BlockOrigin.entries[r.nextInt(4)], listOf(null, "a0", "gone")[r.nextInt(3)],
                )
            }
        }
        p.version = BlockVersion("v1", listOf(null, 980 * day, 995 * day)[r.nextInt(3)])
        p.knownRank = listOf(null, BlockPick.RANK_PUBLIC)[r.nextInt(2)]
        // Some blocks fail in the first run: they, and only they, are asked again.
        val failing = p.wantedNow().walk().map { it.first }.filter { r.nextInt(5) == 0 }.toSet()
        p.fails = { it in failing }
        p.run()
        val left = p.asked.filter { it in failing }.toSet()
        p.fails = { false }
        p.run()
        assertEquals(left, p.asked.toSet(), "the second run asks for what failed")
        val plan = p.plan()
        for ((key, _) in p.wantedNow().walk()) assertTrue(plan.met(key), "$key is not met: ${p.held[key]}")
        assertEquals(0, p.run(), "a third run asks for nothing")
        // And the same once more at a newer version, refused blocks included.
        p.version = BlockVersion("v2", 999 * day)
        p.now += 40 * day
        p.run()
        assertEquals(0, p.run(), "after a refresh nothing is asked: ${p.asked.take(3)}")
    }

    /** Invariant 5: a block goes only by a release that names it and only where no area wants it, down to the depth still wanted. */
    @Test
    fun onlyAReleaseDeletesAndOnlyWhatNoAreaWants() = RandomAreas.property { r ->
        val p = Phone()
        p.areas = named(r)
        p.run()
        // Ground held that no area wants and nothing released: a leftover.
        val stray = RandomAreas.wanted(listOf(RandomAreas.area(r))).walk().filter { p.wantedNow().depth(it.first) == null }.toList()
        for ((key, depth) in stray) p.held[key] = listOf(BlockCopy("stray", "server", depth, 1, BlockVersion("v1"), p.now))
        val full = p.snapshot()

        // Faults: none deletes anything, with an earlier release at hand.
        val nothing = BlockRelease(p.generation, BlockSet.EMPTY)
        p.carryOut(nothing, p.plan(BlockSet.EMPTY)) // "wanted" computed wrong
        p.source = "elsewhere"
        p.version = BlockVersion("v9")
        p.carryOut(nothing)
        p.readable = false
        p.carryOut(BlockRelease(p.generation, p.wantedNow()))
        assertEquals(0, p.run())
        assertEquals(CommitAct.Wait, p.plan().commit(full.keys.first(), full.values.first()[0].copy(id = "new")))
        p.readable = true
        assertEquals(full, p.snapshot())

        // An area removed or changed; then, before the deletes, perhaps another added.
        val before = p.wantedNow()
        val gone = p.areas.keys.random(r)
        val release = p.change(if (r.nextBoolean()) p.areas - gone else p.areas + (gone to p.areas.getValue(gone).withZooms(8, 12)))
        if (r.nextBoolean()) p.change(p.areas + ("late" to RandomAreas.area(r)))
        val after = p.wantedNow()
        val older = p.generation
        p.generation = release.generation - 1
        p.carryOut(release)
        assertEquals(full, p.snapshot(), "a list older than the release")
        p.generation = older
        p.carryOut(release)
        for ((key, copies) in full) for (c in copies) {
            val left = p.held.getValue(key).singleOrNull()?.depth
            val want = after.depth(key)
            val expected = when {
                c.id == "stray" -> c.depth // never wanted by the area that went
                before.depth(key) == null -> c.depth
                want == null && release.blocks.has(key, key.z) -> null
                else -> minOf(c.depth!!, maxOf(want ?: -1, (release.blocks.shallowest(key) ?: 99) - 1))
            }
            assertEquals(expected, left, "$key: wanted ${before.depth(key)}, then $want")
        }
        // Doing it again changes nothing.
        val done = p.snapshot()
        p.carryOut(release)
        assertEquals(done, p.snapshot())
    }

    /** Invariant 5's other half: a copy that lost the pick goes, a protected one never. */
    @Test
    fun aCommitFreesTheLosersThatAreNotProtected() = RandomAreas.property(200) { r ->
        val key = BlockKey(BlockLayer.MAP, 11, 331, 722)
        val area = AreaOfInterest(AreaShape.Box(-121.8, 46.8, -121.7, 46.9), 8, 15)
        val p = Phone()
        p.areas = mapOf("a" to area)
        val k = p.wantedNow().walk().map { it.first }.first { it.layer == key.layer && !it.isTrunk }
        val old = List(r.nextInt(4)) {
            BlockCopy("o$it", listOf("server", "x", "y")[r.nextInt(3)], listOf(null, 13, 14)[r.nextInt(3)], r.nextInt(3), BlockVersion("v0"), p.now - 1 - r.nextLong(9), BlockOrigin.entries[r.nextInt(4)], listOf("a", "gone")[r.nextInt(2)])
        }
        p.held[k] = old
        val plan = p.plan()
        val best = BlockPick.pick(old, 14)
        val act = p.commit(plan, k, p.arrived(k, 14).copy(rank = r.nextInt(3)))
        val now = p.held.getValue(k)
        for (o in old) if (o.origin == BlockOrigin.PACK || (o.origin == BlockOrigin.FILE && o.owner == "a")) assertTrue(o in now, "$o went")
        if (act is CommitAct.Commit) {
            assertEquals(now, now.filter { it.dataset == "server" && it.fetchedAtMs == p.now || plan.isProtected(k, it) })
            assertEquals(p.now, BlockPick.pick(now, 14)!!.copy.fetchedAtMs)
        } else {
            assertIs<CommitAct.Worse>(act)
            assertEquals(old, now)
            assertTrue(best!!.copy.completeTo(14))
        }
    }

    // The rest: one block at a time.
    private val area = AreaOfInterest(AreaShape.Box(-121.8, 46.8, -121.7, 46.9), 8, 15)
    private fun phone() = Phone().also { it.areas = mapOf("a" to area) }
    private fun Phone.block() = wantedNow().walk().map { it.first }.first { it.layer == BlockLayer.MAP && !it.isTrunk }
    private fun Phone.state(k: BlockKey) = plan().state(k, 14)
    private fun Phone.hold(k: BlockKey, vararg c: BlockCopy) { held[k] = c.toList() }

    @Test
    fun unmarkedHoldingsOfTheCurrentSourceConvergeWithNoFetch() = RandomAreas.property(20) { r ->
        val p = Phone()
        p.areas = named(r)
        for ((key, depth) in p.wantedNow().walk()) p.hold(key, BlockCopy("u", "server", depth, BlockPick.RANK_UNKNOWN, BlockVersion("v1"), p.now))
        assertEquals(0, p.run())
        // The public host's rank is known, and still nothing of its own is asked again.
        p.knownRank = BlockPick.RANK_PUBLIC
        assertEquals(0, p.run())
        // A changed address: what the old one gave is met too, as nothing is known of the new one's schema.
        p.knownRank = null
        p.source = "moved"
        assertEquals(0, p.run())
    }

    @Test
    fun aRefreshThatWouldLowerTheRankIsNeitherCommittedNorAskedTwice() {
        val p = phone()
        p.gives = { BlockPick.RANK_OUTDOORS }
        p.version = BlockVersion("v1", 900 * day)
        p.run()
        val k = p.block()
        val before = p.held[k]
        p.gives = { BlockPick.RANK_PUBLIC }
        p.version = BlockVersion("v2", 990 * day)
        assertEquals(BlockState.STALE, p.state(k))
        assertTrue(p.run() > 0)
        assertEquals(before, p.held[k])
        assertEquals(0, p.run(), "asked twice at one version")
        p.now += 400 * day
        assertEquals(0, p.run(), "a version does not age")
        p.version = BlockVersion("v3", 995 * day)
        p.gives = { BlockPick.RANK_OUTDOORS }
        assertTrue(p.run() > 0)
        assertEquals("v3", p.held[k]!!.single().version.name)
    }

    @Test
    fun aSourceWithNoVersionIsAskedAgainOnlyAfterTheAge() {
        val p = phone()
        val k = p.block()
        p.version = BlockVersion()
        p.hold(k, BlockCopy("o", "other", 14, BlockPick.RANK_OUTDOORS, fetchedAtMs = p.now - 31 * day))
        val act = p.commit(p.plan(), k, p.arrived(k, 14))
        assertIs<CommitAct.Worse>(act)
        assertEquals(BlockState.MET, p.state(k))
        p.now += 29 * day
        assertEquals(BlockState.MET, p.state(k))
        p.now += day
        assertEquals(BlockState.STALE, p.state(k))
    }

    @Test
    fun metIsJudgedByDepthAndRankNeverByAge() {
        val p = phone()
        val k = p.block()
        assertEquals(BlockState.MISSING, p.state(k))
        p.hold(k, BlockCopy("o", "old", 13, BlockPick.RANK_OUTDOORS))
        assertEquals(BlockState.MISSING, p.state(k))
        // An unmarked file against the public host's known schema.
        p.knownRank = BlockPick.RANK_PUBLIC
        p.hold(k, BlockCopy("f", "hash", 14, BlockPick.RANK_UNKNOWN, BlockVersion(), p.now, BlockOrigin.FILE, "a"))
        assertEquals(BlockState.BETTER, p.state(k))
        // An outdoors file, old, is met and protected; with its own area gone it is ordinary, and still not refreshed for the worse.
        p.version = BlockVersion("v1", 999 * day)
        p.hold(k, BlockCopy("f", "hash", 14, BlockPick.RANK_OUTDOORS, BlockVersion(null, day), day, BlockOrigin.FILE, "a"))
        assertEquals(BlockState.MET, p.state(k))
        p.knownRank = BlockPick.RANK_OUTDOORS
        assertEquals(BlockState.MET, p.state(k))
        p.hold(k, p.held[k]!!.single().copy(owner = "gone"))
        assertEquals(BlockState.STALE, p.state(k))
        p.knownRank = BlockPick.RANK_PUBLIC
        assertEquals(BlockState.MET, p.state(k))
    }

    @Test
    fun aListingSaysTheSourceHasBetter() {
        val p = phone()
        val k = p.block()
        p.hold(k, BlockCopy("u", "server", 14, BlockPick.RANK_PUBLIC, BlockVersion("v1"), p.now))
        fun with(o: SourceOffer) = BlockPlan(p.wantedNow(), 1, p.now, { p.held[it].orEmpty() }, { o }).state(k, 14)
        assertEquals(BlockState.MET, with(SourceOffer("server", BlockVersion("v2"), BlockPick.RANK_OUTDOORS)))
        assertEquals(BlockState.BETTER, with(SourceOffer("server", BlockVersion("v2"), BlockPick.RANK_OUTDOORS, listed = true)))
        assertEquals(BlockState.MET, with(SourceOffer("server", BlockVersion("v1"), BlockPick.RANK_OUTDOORS, listed = true)))
    }

    @Test
    fun aCommitIsCheckedAgainstWhatIsWantedNow() {
        val p = phone()
        val k = p.block()
        assertEquals(CommitAct.Incomplete, p.plan().commit(k, p.arrived(k, 13)))
        p.areas = mapOf("a" to area.withZooms(8, 13))
        assertEquals(CommitAct.Commit(13, emptyList()), p.plan().commit(k, p.arrived(k, 14)))
        p.areas = emptyMap()
        assertEquals(CommitAct.Unwanted, p.plan().commit(k, p.arrived(k, 14)))
    }

    @Test
    fun filesAndPacksAreKeptAndUpdateFromReplacesWhatItNames() {
        val p = phone()
        val k = p.block()
        // A file's block is written beside a better one, and nothing goes.
        p.hold(k, BlockCopy("s", "server", 14, BlockPick.RANK_OUTDOORS, BlockVersion("v1"), p.now))
        val file = BlockCopy("f", "hash", 14, BlockPick.RANK_UNKNOWN, BlockVersion(), 1, BlockOrigin.FILE, "a")
        assertEquals(CommitAct.Commit(null, emptyList()), p.commit(p.plan(), k, file))
        assertNull((p.plan().commit(k, file.copy(id = "g", origin = BlockOrigin.PEER, owner = null)) as CommitAct.Worse).note, "not the source's")
        // "Update from the source" over an outdoors file: the public block replaces it though it ranks lower.
        val pack = BlockCopy("p", "pack", 14, BlockPick.RANK_UNKNOWN, origin = BlockOrigin.PACK)
        p.hold(k, file.copy(rank = BlockPick.RANK_OUTDOORS), pack)
        assertIs<CommitAct.Worse>(p.plan().commit(k, p.arrived(k, 14)))
        p.commit(p.plan(), k, p.arrived(k, 14), replacing = setOf("f", "p"))
        assertEquals(setOf("server", "pack"), p.held[k]!!.map { it.dataset }.toSet())
        // A peer's block is protected only where the source is another dataset.
        val peer = BlockCopy("q", "server", 14, origin = BlockOrigin.PEER, owner = "a")
        assertFalse(p.plan().isProtected(k, peer))
        assertTrue(p.plan().isProtected(k, peer.copy(dataset = "friend")))
        // T570: an origin only a later app knows: no commit frees it, whoever its owner; the user's own acts do.
        val unknown = BlockCopy("u", "later", 14, BlockPick.RANK_UNKNOWN, origin = BlockOrigin.UNKNOWN)
        assertTrue(p.plan().isProtected(k, unknown))
        val beside = phone()
        beside.hold(k, unknown)
        assertEquals(CommitAct.Commit(14, emptyList()), beside.plan().commit(k, beside.arrived(k, 14)))
        assertEquals(listOf("u"), (beside.plan().commit(k, beside.arrived(k, 14), setOf("u")) as CommitAct.Commit).frees.map { it.id })
        val removed = beside.change(emptyMap())
        assertEquals(ReleaseAct.Delete, beside.plan().act(removed, k, unknown))
        // A pack's part of a block is not the store's to delete.
        val release = p.change(emptyMap())
        assertEquals(ReleaseAct.Keep, p.plan().act(release, k, pack))
        assertEquals(ReleaseAct.Delete, p.plan().act(release, k, file))
    }

    /** ADR 0089 items 7 and 8: no commit drops what a file brings, and a part of a block frees nothing. */
    @Test
    fun whatAFileBringsIsAlwaysWritten() {
        val p = phone()
        val k = p.block()
        val file = BlockCopy("f", "hash", 14, BlockPick.RANK_UNKNOWN, BlockVersion(), 1, BlockOrigin.FILE)
        val source = BlockCopy("s", "server", 13, BlockPick.RANK_PUBLIC, BlockVersion("v1"), p.now)
        p.hold(k, source)
        assertEquals(CommitAct.Commit(null, listOf(source)), p.plan().commit(k, file))
        for (depth in listOf(null, 11, 13)) assertEquals(CommitAct.Commit(null, emptyList()), p.plan().commit(k, file.copy(depth = depth)))
        p.areas = mapOf("a" to area.withZooms(8, 12)) // deeper than wanted: not cut
        assertEquals(CommitAct.Commit(null, listOf(source)), p.plan().commit(k, file))
        p.areas = emptyMap()
        assertEquals(CommitAct.Commit(null, emptyList()), p.plan().commit(k, file))
        p.readable = false
        assertEquals(CommitAct.Wait, p.plan().commit(k, file))
    }

    @Test
    fun aMountedPackCoversItsGround() {
        val p = phone()
        for ((key, depth) in p.wantedNow().walk()) p.hold(key, BlockCopy("p", "pack", depth, BlockPick.RANK_PUBLIC, origin = BlockOrigin.PACK))
        assertEquals(0, p.run())
    }
}
