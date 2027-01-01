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

        // T573a
        var askedNow: (() -> BlockSet?)? = null
        var built = 0L
        var since: Long? = null
        var givenUp = emptySet<String>()
        var updating: String? = null
        fun gaveUp(c: BlockCopy) = c.dataset in givenUp || c.owner != null && c.owner == updating
        private var n = 0

        fun wantedNow() = RandomAreas.wanted(areas.values.toList())
        fun plan(wanted: BlockSet? = if (readable) wantedNow() else null) = BlockPlan(
            wanted, generation, now, { held[it].orEmpty() }, { SourceOffer(source, version, knownRank) }, { notes[it] },
            { id -> areas[id]?.let { RandomAreas.wanted(listOf(it)) } },
            asked = askedNow.let { if (it == null) wanted else it() }, builtMs = built, sinceMs = since, givenUp = ::gaveUp,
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
                    for (c in act.frees) assertTrue(c.id in replacing || gaveUp(c) || !plan.isProtected(key, c), "$c is protected")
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

    /** T625: a block that only its age makes stale says so; one of which the source names a newer version, or a later date, does not. */
    @Test
    fun whatIsOldByItsAgeAloneSaysSo() {
        val p = phone()
        val k = p.block()
        fun need(here: BlockVersion, offers: BlockVersion, days: Long, depth: Int = 14): Pair<BlockState, Boolean> {
            p.hold(k, BlockCopy("b", "s", depth, 1, here, p.now - days * day))
            return BlockPlan(p.wantedNow(), 1, p.now, { p.held[it].orEmpty() }, { SourceOffer("s", offers, 1) }).needTo(k, 14).let { it.state to it.byAge }
        }
        val none = BlockVersion()
        assertEquals(BlockState.STALE to true, need(none, none, 31))
        assertEquals(BlockState.MET to false, need(none, none, 29))
        assertEquals(BlockState.STALE to false, need(BlockVersion("v1"), BlockVersion("v2"), 31))
        assertEquals(BlockState.STALE to true, need(none, BlockVersion("v2"), 31), "from before the source named any: whether that is older nobody knows")
        assertEquals(BlockState.STALE to false, need(BlockVersion("v1", 900 * day), BlockVersion("v2", 940 * day), 1))
        assertEquals(BlockState.MET to false, need(BlockVersion("v1"), BlockVersion("v1"), 400))
        assertEquals(BlockState.MISSING to false, need(none, none, 31, depth = 12))
    }

    /** T586. */
    @Test
    fun aPhoneNearbyIsAskedForWhatIsMissingAlone() {
        val p = phone()
        val k = p.block()
        fun state() = BlockPlan(p.wantedNow(), 1, p.now, { p.held[it].orEmpty() }, { SourceOffer("phone", nearby = true) }).state(k, 14)
        assertEquals(BlockState.MISSING, state())
        for (dataset in listOf("server", "phone")) {
            p.hold(k, BlockCopy("o", dataset, 13, BlockPick.RANK_PUBLIC, fetchedAtMs = p.now - 900 * day))
            assertEquals(BlockState.MISSING, state(), dataset)
            p.hold(k, BlockCopy("o", dataset, 14, BlockPick.RANK_PUBLIC, fetchedAtMs = p.now - 900 * day))
            assertEquals(BlockState.MET, state(), dataset)
        }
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
        assertEquals(BlockState.STALE, with(SourceOffer("server", BlockVersion("v2"), BlockPick.RANK_OUTDOORS))) // T573a: another version is newer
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

    /** T586: what another phone sends is no newer for arriving now, and of two of one dataset the better alone stays, whichever area each came for. */
    @Test
    fun whatAPhoneSendsTakesNoBetterOnesPlace() {
        val p = phone()
        p.areas = mapOf("a" to area, "b" to area)
        val k = p.block()
        fun sent(id: String, dataset: String, owner: String, version: String?, date: Long, rank: Int = BlockPick.RANK_PUBLIC, at: Long = p.now) =
            BlockCopy(id, dataset, 14, rank, BlockVersion(version, date), at, BlockOrigin.PEER, owner)
        // The source's own dataset: the older loses, the newer wins, and the same again is not written twice.
        val own = BlockCopy("s", "server", 14, BlockPick.RANK_PUBLIC, BlockVersion("v1", 900 * day), 950 * day)
        p.hold(k, own)
        assertIs<CommitAct.Worse>(p.plan().commit(k, sent("q", "server", "b", "v0", 800 * day)))
        assertIs<CommitAct.Worse>(p.plan().commit(k, sent("q", "server", "b", "v1", 900 * day, at = 950 * day)))
        assertEquals(CommitAct.Commit(14, listOf(own)), p.plan().commit(k, sent("q", "server", "b", "v2", 960 * day)))
        // Another's: kept beside a better one of the source's, as nobody here can fetch it; but not two of one dataset.
        val best = own.copy(rank = BlockPick.RANK_OUTDOORS)
        val first = sent("f", "friend", "a", null, 900 * day)
        p.hold(k, best)
        assertEquals(CommitAct.Commit(14, emptyList()), p.commit(p.plan(), k, first))
        assertIs<CommitAct.Worse>(p.plan().commit(k, sent("q", "friend", "b", null, 800 * day)))
        assertEquals(CommitAct.Commit(14, listOf(first)), p.plan().commit(k, sent("q", "friend", "b", null, 960 * day)))
        assertEquals(CommitAct.Commit(14, emptyList()), p.plan().commit(k, sent("q", "stranger", "b", null, 960 * day)))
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

    // T573a

    @Test
    fun anUnmarkedMapMeetsItsGround() {
        val p = phone()
        p.knownRank = BlockPick.RANK_PUBLIC
        p.version = BlockVersion("v9", 999 * day)
        for ((key, depth) in p.wantedNow().walk()) p.hold(key, BlockCopy("p", "pack", depth, BlockPick.RANK_UNKNOWN, origin = BlockOrigin.PACK))
        assertEquals(0, p.run(), "a mounted map's ground is not fetched again")
        // Beside a block of the source's that is older, too; and a map that lacks a level is no answer.
        val k = p.block()
        val map = p.held.getValue(k).single()
        p.hold(k, BlockCopy("s", "server", 14, BlockPick.RANK_PUBLIC, BlockVersion("v1", day), day), map)
        assertEquals(BlockState.MET, p.state(k))
        p.hold(k, map.copy(depth = 13))
        assertEquals(BlockState.MISSING, p.state(k))
    }

    /** What is asked for is kept, and then it is not asked for again: whatever is held and whatever the source says of itself. */
    @Test
    fun aStaleBlockIsOneWhoseRefreshWouldBeKept() {
        val seen = HashMap<BlockState, Int>()
        RandomAreas.property(400) { r ->
            val p = phone()
            val k = p.block()
            fun date() = listOf(null, 940 * day, 960 * day, 990 * day, 2_000 * day)[r.nextInt(5)]
            fun name() = listOf(null, "v1", "v2")[r.nextInt(3)]
            p.held[k] = List(1 + r.nextInt(3)) {
                BlockCopy("o$it", listOf("server", "x", "y")[r.nextInt(3)], listOf(13, 14, 14)[r.nextInt(3)], r.nextInt(3), BlockVersion(name(), date()), listOf(930 * day, 975 * day, p.now, 2_000 * day)[r.nextInt(4)], listOf(BlockOrigin.SOURCE, BlockOrigin.SOURCE, BlockOrigin.FILE, BlockOrigin.PEER)[r.nextInt(4)], "a")
            }
            p.version = BlockVersion(name(), date())
            p.knownRank = listOf(null, 1, 2)[r.nextInt(3)]
            val plan = p.plan()
            val before = plan.state(k, 14)
            seen[before] = (seen[before] ?: 0) + 1
            if (before == BlockState.MET) return@property
            // The source gives what was expected of it: its own rank as known, else the rank of what is held.
            val own = BlockPick.pick(p.held.getValue(k).filter { it.dataset == "server" && it.completeTo(14) }, 14)?.copy?.rank
            val rank = own ?: p.knownRank ?: BlockPick.pick(p.held.getValue(k), 14)!!.copy.rank
            val act = p.commit(plan, k, p.arrived(k, 14).copy(rank = rank))
            assertIs<CommitAct.Commit>(act, "$before, and then refused: ${p.held[k]} against ${p.version}")
            assertEquals(BlockState.MET, p.state(k), "$before, fetched and asked again: ${p.held[k]} against ${p.version}")
        }
        assertEquals(BlockState.entries.toSet(), seen.keys, "$seen")
    }

    @Test
    fun aDateAheadIsNoDate() {
        val p = phone()
        val k = p.block()
        val year = 365 * day
        // Another dataset's data dated a year ahead neither wins for good nor stays fresh for good.
        p.version = BlockVersion("v1", 999 * day)
        p.hold(k, BlockCopy("o", "other", 14, 1, BlockVersion("w", p.now + year), p.now - day))
        assertEquals(BlockState.STALE, p.state(k))
        assertIs<CommitAct.Commit>(p.commit(p.plan(), k, p.arrived(k, 14)))
        assertEquals(BlockState.MET, p.state(k))
        // Fetched while the clock was ahead, from a source without versions: stale once, then with an honest date.
        p.version = BlockVersion()
        p.hold(k, BlockCopy("s", "server", 14, 1, fetchedAtMs = p.now + year))
        assertEquals(BlockState.STALE, p.state(k))
        p.commit(p.plan(), k, p.arrived(k, 14))
        assertEquals(BlockState.MET, p.state(k))
        // A server whose own clock is ahead: its next version is still newer, and it is not asked for the same one twice.
        p.version = BlockVersion("v2", p.now + year)
        p.commit(p.plan(), k, p.arrived(k, 14))
        assertEquals(BlockState.MET, p.state(k))
        p.version = BlockVersion("v3", p.now + 2 * year)
        assertEquals(BlockState.STALE, p.state(k))
        // An hour is no date ahead: a clock may be a little off.
        p.version = BlockVersion()
        p.hold(k, BlockCopy("s", "server", 14, 1, fetchedAtMs = p.now + day / 24))
        assertEquals(BlockState.MET, p.state(k))
    }

    /** A dead battery's clock: nothing is old by it, and what is missing is still fetched. */
    @Test
    fun whileTheClockIsBehindTheAppNothingIsOld() {
        val p = phone()
        val k = p.block()
        p.built = 900 * day
        p.version = BlockVersion()
        p.hold(k, BlockCopy("s", "server", 14, 1, fetchedAtMs = 950 * day))
        for (at in listOf(day, 800 * day)) {
            p.now = at
            assertEquals(BlockState.MET, p.state(k), "a clock at $at")
        }
        p.notes[k] = WorseNote("server", BlockVersion(), 950 * day)
        assertEquals(BlockState.MET, p.state(k))
        p.held.remove(k)
        assertEquals(BlockState.MISSING, p.state(k))
        p.notes.clear()
        p.hold(k, BlockCopy("s", "server", 14, 1, fetchedAtMs = 950 * day))
        p.now = 981 * day
        assertEquals(BlockState.STALE, p.state(k), "the clock is right again")
        // A new version is still fetched once a tap, though every date is later than the tap's.
        val q = phone()
        q.built = 900 * day
        q.hold(k, BlockCopy("s", "server", 14, 1, BlockVersion("v1"), 950 * day))
        q.version = BlockVersion("v2")
        q.now = 5 * day
        q.since = q.now
        assertEquals(BlockState.STALE, q.state(k))
        q.commit(q.plan(), k, q.arrived(k, 14))
        q.version = BlockVersion("v3")
        q.now += 1000
        assertEquals(BlockState.MET, q.state(k), "fetched since the tap")
    }

    @Test
    fun aRaiseLeftForLaterIsNeitherFetchedNorMissing() {
        val p = phone()
        val held = area.withZooms(8, 13)
        val k = p.block()
        p.askedNow = { RandomAreas.wanted(listOf(held)) } // the target is z15, the raise waits
        for ((key, depth) in p.askedNow!!()!!.walk()) p.hold(key, BlockCopy("h", "server", depth, 1, BlockVersion("v1"), p.now))
        assertTrue(p.wantedNow().walk().any { (key, depth) -> (p.held[key]?.single()?.depth ?: -1) < depth }, "the raise wants more than is held")
        assertEquals(0, p.run())
        assertEquals(BlockState.MET, p.plan().state(k, 13))
        // An Update meanwhile renews what is held, to the depth it has, and that is enough to commit.
        p.version = BlockVersion("v2")
        assertEquals(13, p.plan().toRefresh().first { it.key == k }.depth)
        assertEquals(CommitAct.Commit(13, listOf(p.held.getValue(k).single())), p.plan().commit(k, p.arrived(k, 13)))
        assertTrue(p.run() > 0)
        assertEquals("v2" to 13, p.held.getValue(k).single().let { it.version.name to it.depth })
        // More than was asked, and wanted: kept.
        assertEquals(14, (p.plan().commit(k, p.arrived(k, 14)) as CommitAct.Commit).depth)
        // A block an area since removed took deeper keeps its depth in a refresh, and none is asked past what is wanted.
        p.hold(k, BlockCopy("h", "server", 14, 1, BlockVersion("v1"), p.now))
        assertEquals(14, p.plan().toRefresh().first { it.key == k }.depth)
        assertEquals(CommitAct.Incomplete, p.plan().commit(k, p.arrived(k, 13)))
        p.areas = mapOf("a" to held)
        assertEquals(CommitAct.Commit(13, emptyList()), p.plan().let { p.held.remove(k); it.commit(k, p.arrived(k, 14)) })
        // Nothing of an area that is not to be looked at yet, and nothing of it is unwanted either.
        p.areas = mapOf("a" to area)
        p.askedNow = { BlockSet.EMPTY }
        assertEquals(0, p.run())
        assertIs<CommitAct.Commit>(p.plan().commit(k, p.arrived(k, 14)))
        val release = BlockRelease(p.generation, p.wantedNow())
        for ((key, copies) in p.held) for (c in copies) assertEquals(ReleaseAct.Keep, p.plan().act(release, key, c))
    }

    @Test
    fun anUnknownBlockAtTheSameVersionIsNotStale() {
        val p = phone()
        val k = p.block()
        val ago = p.now - 900 * day
        // The same version's name: never newer, whatever the dates say.
        p.version = BlockVersion("v1", 999 * day)
        p.hold(k, BlockCopy("u", "server", 14, BlockPick.RANK_UNKNOWN, BlockVersion("v1"), ago))
        assertEquals(BlockState.MET, p.state(k))
        p.hold(k, BlockCopy("u", "server", 14, BlockPick.RANK_UNKNOWN, BlockVersion("v1", 5 * day), ago))
        assertEquals(BlockState.MET, p.state(k))
        // Another name without a date: newer at once. Of an unnamed one only the age speaks.
        p.version = BlockVersion("v2")
        p.hold(k, BlockCopy("u", "server", 14, BlockPick.RANK_UNKNOWN, BlockVersion("v1"), p.now))
        assertEquals(BlockState.STALE, p.state(k))
        p.hold(k, BlockCopy("u", "server", 14, BlockPick.RANK_UNKNOWN, BlockVersion(), p.now - 29 * day))
        assertEquals(BlockState.MET, p.state(k))
        p.hold(k, BlockCopy("u", "server", 14, BlockPick.RANK_UNKNOWN, BlockVersion(), p.now - 30 * day))
        assertEquals(BlockState.STALE, p.state(k))
        // Two sources' names say nothing of each other.
        p.hold(k, BlockCopy("u", "other", 14, 1, BlockVersion("v1"), p.now - day))
        assertEquals(BlockState.MET, p.state(k))
    }

    @Test
    fun aWorseBlockIsAskedOnceAVersion() {
        val p = phone()
        p.gives = { BlockPick.RANK_OUTDOORS }
        p.run()
        val k = p.block()
        // One dataset turns poorer, version by version: each is asked for once.
        p.gives = { BlockPick.RANK_PUBLIC }
        for (v in listOf("v2", "v3")) {
            p.version = BlockVersion(v)
            assertTrue(p.run() > 0, v)
            assertTrue(k in p.asked, v)
            assertEquals(WorseNote("server", BlockVersion(v), p.now), p.notes[k])
            assertEquals(0, p.run(), "$v asked for twice")
            assertEquals("v1", p.held.getValue(k).single().version.name)
        }
    }

    /** A server that went back to older data: its new version is another, and takes the place of the one before. */
    @Test
    fun aNewVersionWithAnEarlierDateIsKept() {
        val p = phone()
        val k = p.block()
        p.hold(k, BlockCopy("s", "server", 14, 1, BlockVersion("v1", 990 * day), p.now - day))
        p.version = BlockVersion("v2", 980 * day)
        assertEquals(BlockState.MET, p.state(k), "older data is not asked for")
        assertIs<CommitAct.Commit>(p.commit(p.plan(), k, p.arrived(k, 14)), "and is no worse once it is here")
        assertEquals("v2", p.held.getValue(k).single().version.name)
    }

    /** Two versions in turn, as behind two servers of one name: a tap fetches each block once. */
    @Test
    fun whatWasFetchedSinceTheTapIsNotFetchedAgain() {
        val p = phone()
        p.run()
        p.now += day
        p.since = p.now
        p.version = BlockVersion("v2")
        val all = p.run()
        assertTrue(all > 0)
        for (v in listOf("v1", "v2", "v3")) {
            p.version = BlockVersion(v)
            p.now += 1000
            assertEquals(0, p.run(), v)
        }
        p.since = p.now // the next tap
        assertEquals(all, p.run())
    }

    @Test
    fun aDatasetGivenUpIsMissingAndGoesInTheCommit() {
        val p = phone()
        val k = p.block()
        val file = BlockCopy("f", "hash", 14, BlockPick.RANK_OUTDOORS, BlockVersion(), p.now, BlockOrigin.FILE, "a")
        p.hold(k, file)
        assertEquals(BlockState.MET, p.state(k))
        p.givenUp = setOf("hash")
        assertEquals(BlockState.MISSING, p.state(k))
        // What does not come leaves the old one.
        assertEquals(CommitAct.Incomplete, p.commit(p.plan(), k, p.arrived(k, 13)))
        assertEquals(listOf(file), p.held[k])
        assertEquals(listOf(file), (p.commit(p.plan(), k, p.arrived(k, 14)) as CommitAct.Commit).frees)
        assertEquals(listOf("server"), p.held.getValue(k).map { it.dataset })
        assertEquals(BlockState.MET, p.state(k))
        // The source's own blocks are never given up for itself.
        p.givenUp = setOf("server")
        assertEquals(BlockState.MET, p.state(k))
    }

    /** T585: two areas of one file: what one of them gave up is not the other's, though both name the same dataset. */
    @Test
    fun aFileThatTwoAreasShareGoesFromTheOneAlone() {
        for (updated in listOf("x", "y")) {
            val p = phone()
            val k = p.block()
            p.areas = p.areas + ("x" to p.areas.getValue("a")) + ("y" to p.areas.getValue("a")) - updated
            val both = listOf("x", "y").map { BlockCopy(it, "hash", 13, BlockPick.RANK_OUTDOORS, BlockVersion(), p.now, BlockOrigin.FILE, it) }
            p.hold(k, both[0], both[1])
            p.updating = updated
            assertEquals(BlockState.MISSING, p.state(k))
            assertEquals(listOf(updated), (p.commit(p.plan(), k, p.arrived(k, 14)) as CommitAct.Commit).frees.map { it.id })
            assertEquals(setOf("server", "hash"), p.held.getValue(k).map { it.dataset }.toSet())
        }
    }

    /** Invariant 5 again, for the copies that a release must treat apart: protected, deeper than it names, written since it was. */
    @Test
    fun aReleaseLeavesWhatIsProtectedAndTakesWhatLiesDeeper() = RandomAreas.property(40) { r ->
        val p = Phone()
        p.areas = named(r) + ("file" to RandomAreas.area(r))
        val own = p.wantedNow()
        val gone = (p.areas.keys - "file").random(r)
        for ((key, depth) in own.walk()) p.held[key] = listOf(
            BlockCopy("s", "server", depth, 1, BlockVersion("v1"), p.now),
            BlockCopy("deep", "server", key.holds, 1, BlockVersion("v0"), p.now),
            BlockCopy("f", "hash", depth, 1, origin = BlockOrigin.FILE, owner = "file"),
            BlockCopy("p", "pack", depth, 1, origin = BlockOrigin.PACK),
        )
        val release = p.change(p.areas - gone)
        // One block is replaced between the act and the deletes: the new file is judged as the old one would have been.
        val written = p.held.keys.random(r)
        p.held[written] = p.held.getValue(written).map { if (it.id == "s") it.copy(id = "new", version = BlockVersion("v2")) else it }
        val before = p.snapshot()
        p.carryOut(release)
        val after = p.wantedNow()
        for ((key, copies) in before) {
            val left = p.held.getValue(key).associateBy { it.id }
            assertTrue("f" in left && "p" in left, "$key")
            val named = release.blocks.shallowest(key)
            for (c in copies.filter { it.origin == BlockOrigin.SOURCE }) {
                val to = if (named == null) c.depth!! else maxOf(after.depth(key) ?: -1, named - 1)
                assertEquals(if (to < key.z) null else if (to >= key.deepest) c.depth else minOf(to, c.depth!!), left[c.id]?.depth, "$key ${c.id}: named from $named, wanted to ${after.depth(key)}")
            }
        }
    }

    /** Levels that no area wants any more, or the rank they gave, do not keep an old block for good. */
    @Test
    fun levelsNobodyWantsDoNotKeepAnOldBlock() {
        val p = Phone()
        p.areas = mapOf("a" to AreaOfInterest(AreaShape.Box(-121.80, 46.80, -121.78, 46.82), 8, 14, null, 13))
        for (layer in BlockLayer.entries) {
            val k = p.wantedNow().walk().map { it.first }.first { it.layer == layer && !it.isTrunk }
            val depth = p.wantedNow().depth(k)!!
            // Cut from its deepest level, whose rank it kept; or not even cut.
            for (old in listOf(depth, k.deepest)) {
                val rank = if (layer == BlockLayer.ELEVATION) 15 else 1
                p.held[k] = listOf(BlockCopy("old", "server", old, rank, BlockVersion("v0"), 1))
                assertEquals(BlockState.STALE, p.plan().state(k, depth), "$k held to z$old")
                val act = p.plan().commit(k, BlockCopy("new", "server", depth, if (layer == BlockLayer.ELEVATION) depth else 1, p.version, 2))
                assertEquals(listOf("old"), assertIs<CommitAct.Commit>(act).frees.map { it.id }, "$k held to z$old")
            }
        }
    }
}
