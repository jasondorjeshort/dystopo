package io.github.jasondorjeshort.dystopo.areas

/**
 * T563 (ADR 0089 item 6): what the phone knows of the source for one block. [dataset] is the current source's; [version] what
 * it announces. [rank] is the rank its tiles would have where that is known: the public host's is always
 * [BlockPick.RANK_PUBLIC]; a server's is null until it lists its blocks, and then [listed] is set. [nearby] (T586): a phone nearby, the
 * only source there is. It is asked for what is missing; nothing tells how old what it has is, so it is never newer than what is here.
 */
data class SourceOffer(val dataset: String, val version: BlockVersion = BlockVersion(), val rank: Int? = null, val listed: Boolean = false, val nearby: Boolean = false)

/**
 * T563: "worse at version V": the block [dataset] gave at [version] was refused at [atMs], so it is not asked again before V
 * changes (from a source that announces no version, before the layer's age has passed).
 */
data class WorseNote(val dataset: String, val version: BlockVersion, val atMs: Long)

/** T563: where one wanted unit stands. */
enum class BlockState {
    /** Nothing held is complete to the wanted depth. */
    MISSING,

    /** Complete, but the source is known to give a better one. */
    BETTER,

    /** Met, and the source's data is newer. */
    STALE,

    /** Nothing to do. */
    MET,
}

/** T563: one block to ask of the source, to [depth], and why. T625: [byAge]: it is [BlockState.STALE] by its age alone; nothing says that the source has other data. */
data class BlockNeed(val key: BlockKey, val depth: Int, val state: BlockState, val byAge: Boolean = false)

/**
 * T563 (ADR 0089 item 7): what an act lets go: [blocks] (whole ones, or only lower levels), written down with the
 * [generation] of the area list after the act, before anything is deleted.
 */
class BlockRelease(val generation: Long, val blocks: BlockSet) {
    companion object {
        /** What was wanted before the act and is not after it: Remove, a smaller shape, less detail, the app's own ends. */
        fun of(before: BlockSet, after: BlockSet, generation: Long) = BlockRelease(generation, before.minus(after))
    }
}

/** T563: what a release does to one held copy. */
sealed class ReleaseAct {
    data object Keep : ReleaseAct()
    data object Delete : ReleaseAct()

    /** Rewritten without the levels under [depth]. */
    data class Cut(val depth: Int) : ReleaseAct()
}

/** T563: whether a block that has arrived is written. */
sealed class CommitAct {
    /**
     * Written down to [depth] (what is wanted now, never more), or whole as it came when null (what a file brings); after it,
     * never before, the copies [frees] go.
     */
    data class Commit(val depth: Int?, val frees: List<BlockCopy>) : CommitAct()

    /** The area list cannot be read: nothing is written or deleted, the tiles wait in staging. */
    data object Wait : CommitAct()

    /** No area wants it at this moment: dropped. */
    data object Unwanted : CommitAct()

    /** Not complete to the wanted depth (a failure, or the want grew deeper): its tiles are staged. */
    data object Incomplete : CommitAct()

    /** What is held is better: dropped; [note] (null when it did not come from the current source) is kept so it is not asked again. */
    data class Worse(val note: WorseNote?) : CommitAct()
}

/**
 * T584 (ADR 0089 item 8): what the area of an unpacked file wants: exactly what its dataset holds, [held] being the units of
 * its files and the trunk tiles of its trunk file, each to its deepest level, clipped or incomplete ones too. A shape would ask
 * for whole squares ([Blocks.wanted]) that the file does not have.
 *
 * It goes into a [BlockPlan] by `ownWanted` alone and **never into its `wanted`**: nothing is fetched for a file, although an
 * unmarked one is [BlockState.BETTER]'s case against the public host. What the file brought is kept for as long as its owner is
 * there, whatever this set says ([BlockPlan.isProtected], [BlockPlan.act]): a set made before the last block was written does not
 * name it. When the area is removed, the set is the release, and must then be made anew from the files.
 */
object FileArea {
    fun wanted(held: Iterable<BlockKey>): BlockSet = BlockSet.of(held)
}

/**
 * T563 (ADR 0089 items 6 and 7): wanted against held, one block at a time and pure: no list of jobs, no I/O, no clock. The
 * caller makes one from what is true now, acts, and makes the next; blocks held back after failures are its own to skip.
 *
 * [wanted] is null when the area list is missing or unreadable, which stops every fetch, commit and delete; [generation] is
 * that list's. [copies], [offer] (null: no source) and [worse] answer per block; [ownWanted] gives what one area alone wants,
 * null when that area is gone. The area of an unpacked file is in [ownWanted] only ([FileArea]), and only whether it is there
 * counts: answer from the list as it is at the call, since to a list from before the import that area is gone too.
 *
 * T573a: **two sets.** [wanted] is what is kept: every area on the list to its target depth, whatever became of its download. [asked]
 * is what may be fetched now, inside [wanted]: less of an area whose added detail waits for "Later", nothing of one that is not to be
 * looked at yet. A need, [met] and whether a block is complete enough to commit go by [asked]; what a commit keeps and what a release
 * deletes by [wanted]. A block that the source already gave deeper than [asked] says is asked to that depth, never past [wanted], so
 * that a refresh loses no level.
 *
 * [builtMs] is the app's build ([BlockClock]). What was fetched at [sinceMs] or later (a tap's time, an opening's) is not fetched
 * again for a newer version: a source that changes in the middle of a run costs each block one fetch. [givenUp] says of a copy whether the
 * user gave it up ("Update from ..."), by its owner where a file brought it: two areas may share a file, and only one of them is
 * updated. Such copies are not looked at, so the block reads as missing, and go in the commit of the one that takes their place; what the source cannot give keeps them.
 */
class BlockPlan(
    val wanted: BlockSet?,
    val generation: Long,
    val nowMs: Long,
    val copies: (BlockKey) -> List<BlockCopy>,
    val offer: (BlockKey) -> SourceOffer?,
    val worse: (BlockKey) -> WorseNote? = { null },
    val ownWanted: (areaId: String) -> BlockSet? = { null },
    val asked: BlockSet? = wanted,
    val builtMs: Long = 0L,
    val sinceMs: Long? = null,
    val givenUp: (BlockCopy) -> Boolean = { false },
) {
    private val clock = BlockClock(nowMs, builtMs)

    /**
     * The blocks to ask for because they are missing or the source is known to have better, the trunk first; nothing without a
     * source. Made as it is walked, against [copies] as they are then.
     */
    fun toFetch(): Sequence<BlockNeed> = needs().filter { it.state == BlockState.MISSING || it.state == BlockState.BETTER }

    /** The met blocks whose source has newer data. */
    fun toRefresh(): Sequence<BlockNeed> = needs().filter { it.state == BlockState.STALE }

    private fun needs(): Sequence<BlockNeed> = if (wanted == null) emptySequence() else asked?.walk().orEmpty().mapNotNull { (key, _) -> need(key) }

    /** [key] as [standings] has it; null where it is not asked for or has no source. */
    fun need(key: BlockKey): BlockNeed? {
        if (offer(key) == null) return null
        return judged(key, minOf(asked?.depth(key) ?: return null, wanted?.depth(key) ?: return null))
    }

    /** Every block asked for, with what it needs or [BlockState.MET]; nothing without a source. As [toFetch], made as it is walked. */
    fun standings(): Sequence<BlockNeed> = needs()

    /** Whether nothing of [key] is missing; false as well where it is not asked for. */
    fun met(key: BlockKey): Boolean = wanted != null && asked?.depth(key)?.let { state(key, it) in setOf(BlockState.MET, BlockState.STALE) } ?: false

    /** How deep [key], asked to [depth], is asked of [dataset]: as deep as it gave it already ([all] being here), where that is still wanted. */
    private fun depthOf(key: BlockKey, depth: Int, dataset: String, all: List<BlockCopy>): Int {
        val had = all.filter { it.dataset == dataset && it.origin == BlockOrigin.SOURCE }.maxOfOrNull { it.depth ?: -1 } ?: return depth
        return maxOf(depth, minOf(had, wanted?.depth(key) ?: depth))
    }

    /** What [key] needs for somebody who asks for it to [depth], whatever others ask; a source that gave it deeper is asked that deep. */
    fun needTo(key: BlockKey, depth: Int): BlockNeed = judged(key, depth)

    /** Where [key], asked to [depth], stands. */
    fun state(key: BlockKey, depth: Int): BlockState = judged(key, depth).state

    private fun judged(key: BlockKey, depth: Int): BlockNeed {
        val offer = offer(key)
        val all = copies(key)
        val to = if (offer == null) depth else depthOf(key, depth, offer.dataset, all)
        val (state, by) = stateOf(key, to, offer, all.filterNot { goes(it, offer?.dataset) }.map(clock::of))
        return BlockNeed(key, to, state, byAge = by == Newer.AGE)
    }

    /** Whether [copy] was given up for one of [dataset], which is never given up for itself. */
    private fun goes(copy: BlockCopy, dataset: String?) = copy.dataset != dataset && givenUp(copy)

    private fun stateOf(key: BlockKey, to: Int, offer: SourceOffer?, held: List<BlockCopy>): Pair<BlockState, Newer?> {
        // A mounted map is the user's own choice for its ground, whatever it is worth and whether its tiles are marked or not.
        if (held.any { it.origin == BlockOrigin.PACK && it.completeTo(to) }) return BlockState.MET to null
        val pick = BlockPick.pick(held, to)?.copy?.takeIf { it.completeTo(to) } ?: return BlockState.MISSING to null
        if (offer == null || worse(key)?.let { stands(it, offer, key) } == true) return BlockState.MET to null
        // With the clock behind the app's build every date is later than the cause's: only what has one up to now was fetched since.
        val since = sinceMs != null && pick.fetchedAtMs >= sinceMs && (!clock.behind || pick.fetchedAtMs <= nowMs)
        if (since && pick.dataset == offer.dataset) return BlockState.MET to null
        // Asked only for what a commit would keep: a block to this depth, at the source's rank, or at the pick's where that is not known.
        val gives = sourceRank(key, held, offer, to)
        val coming = BlockCopy("", offer.dataset, to, gives ?: pick.rank, clock.of(offer.version), nowMs)
        if (!wins(key, coming, held, to)) return BlockState.MET to null
        if (gives != null && gives > pick.rank) return BlockState.BETTER to null
        val by = if (since || offer.nearby || isProtected(key, pick)) null else newer(offer, pick, key)
        return (if (by == null) BlockState.MET else BlockState.STALE) to by
    }

    /**
     * Whether [arrived] takes the place of [rivals]: the pick's steps, all of them, against other datasets; against older copies of
     * its own only what the tiles are worth ([BlockPick.compareWorth]), and of two worth the same the one that arrived. T586: what another phone
     * sends is no newer for arriving now, so against its own dataset too it is all the steps, the dates among them.
     */
    private fun wins(key: BlockKey, arrived: BlockCopy, rivals: List<BlockCopy>, depth: Int?): Boolean = rivals.all {
        if (it.dataset == arrived.dataset && arrived.origin != BlockOrigin.PEER) BlockPick.compareWorth(arrived, counted(key, it, depth), depth) >= 0
        else beats(arrived, if (it.dataset == arrived.dataset) counted(key, it, depth) else it, depth)
    }

    /** By the pick's steps; the last, by the names, says something only between two datasets: within one it would write the same again. */
    private fun beats(a: BlockCopy, b: BlockCopy, depth: Int?): Boolean =
        BlockPick.compare(a, b, depth)?.let { (step, by) -> by > 0 && (step != PickStep.KEY || a.dataset != b.dataset) } == true

    /**
     * [copy] of the source's as far as it counts against a newer one of its own dataset: by the levels wanted, [depth]. Deeper ones that
     * no area wants any more, and the rank an elevation block had for them and kept when it was cut, would else keep it for good.
     */
    private fun counted(key: BlockKey, copy: BlockCopy, depth: Int?): BlockCopy {
        if (depth == null || copy.origin != BlockOrigin.SOURCE) return copy
        val rank = if (key.layer == BlockLayer.ELEVATION && !key.isTrunk) minOf(copy.rank, depth) else copy.rank
        return copy.copy(depth = copy.depth?.let { minOf(it, depth) }, rank = rank)
    }

    /**
     * The rank the source would give: what a block already here from it has, marked or not, until a listing says otherwise for
     * another version; without one, what is known of the source.
     */
    private fun sourceRank(key: BlockKey, held: List<BlockCopy>, offer: SourceOffer, depth: Int): Int? {
        val own = BlockPick.pick(held.filter { it.dataset == offer.dataset && it.completeTo(depth) }, depth)?.copy ?: return offer.rank
        return if (offer.listed && clock.of(offer.version) != own.version) offer.rank else counted(key, own, depth).rank
    }

    private fun stands(note: WorseNote, offer: SourceOffer, key: BlockKey): Boolean =
        note.dataset == offer.dataset && note.version == offer.version && (offer.version != BlockVersion() || !clock.isOld(note.atMs, key.layer.maxAgeMs))

    /** T625: what says that the source's data is newer: its version, or only the age of what is here. */
    private enum class Newer { VERSION, AGE }

    /**
     * Within one dataset the version it announces is never newer than itself; else a later data date is, or, where one has none,
     * another name; without names the age decides. Names say nothing between two datasets: there it is the dates, else the age. Null: it is not newer.
     */
    private fun newer(offer: SourceOffer, copy: BlockCopy, key: BlockKey): Newer? {
        val name = offer.version.name?.takeIf { copy.dataset == offer.dataset && copy.version.name != null }
        val theirs = offer.version.dataMs?.takeUnless(clock::isAhead)
        val ours = copy.version.dataMs
        return when {
            name != null && name == copy.version.name -> null
            theirs != null && ours != null -> Newer.VERSION.takeIf { theirs > ours }
            name != null -> Newer.VERSION
            else -> Newer.AGE.takeIf { clock.isOld(copy.fetchedAtMs, key.layer.maxAgeMs) }
        }
    }

    /**
     * A copy nobody can fetch again: from an imported file as long as its own area exists (T584: and one that names no area,
     * since nothing says it is free), or from a peer where the source is another dataset, as long as its own area wants the
     * ground; a mounted pack's always, and (T570) one whose origin this app does not know: a release and "Update from ..."
     * still let that one go. It is never refreshed over and never deleted for losing the pick.
     */
    fun isProtected(key: BlockKey, copy: BlockCopy): Boolean = when (copy.origin) {
        BlockOrigin.SOURCE -> false
        BlockOrigin.PACK, BlockOrigin.UNKNOWN -> true
        BlockOrigin.PEER -> copy.dataset != offer(key)?.dataset && ownerWants(key, copy)
        BlockOrigin.FILE -> wanted == null || fileStays(copy)
    }

    /** Asks only whether the area is there, never what it wants: that set may be older than the block. */
    private fun fileStays(copy: BlockCopy) = copy.owner == null || ownWanted(copy.owner) != null

    // An unreadable list says nothing of the owner: protected, the side that deletes nothing.
    private fun ownerWants(key: BlockKey, copy: BlockCopy) = wanted == null || copy.owner?.let(ownWanted)?.depth(key) != null

    /**
     * What to do with [arrived], just fetched, unpacked or received (not among [copies] yet). It is written when it would be
     * the pick, or when it is itself protected; then the copies that lose to it and are not protected go. What a file brings is
     * always written, wanted or not, whole or not (ADR 0089 items 7 and 8: no commit drops it). [replacing] are the ids of copies the
     * user agreed to lose, as those [givenUp] are: they do not compete and go once this is written.
     *
     * T573a: complete enough is what is [asked]; what it has beyond that is kept as far as it is [wanted].
     *
     * T586: of two that other phones sent of one dataset only the better is kept, whichever area each came for: no source here brings either anew, so
     * protection would keep both. What goes in any commit is never deeper than what takes its place, and an area reads every saved copy of its
     * ground, so no area loses a tile by it.
     */
    fun commit(key: BlockKey, arrived: BlockCopy, replacing: Set<String> = emptySet()): CommitAct {
        if (wanted == null) return CommitAct.Wait
        val depth = wanted.depth(key)
        val file = arrived.origin == BlockOrigin.FILE
        val all = copies(key)
        if (!file && depth == null) return CommitAct.Unwanted
        val had = arrived.depth
        if (!file && depth != null && (had == null || had < depthOf(key, minOf(asked?.depth(key) ?: depth, depth), arrived.dataset, all))) return CommitAct.Incomplete
        val kept = clock.of(if (file || had == null || depth == null) arrived else arrived.copy(depth = minOf(had, depth)))
        val (replaced, rivals) = all.map(clock::of).partition { it.id in replacing || goes(it, arrived.dataset) }
        val wins = wins(key, kept, rivals, depth)
        val (worse, better) = rivals.filter { kept.origin == BlockOrigin.PEER && it.origin == BlockOrigin.PEER && it.dataset == kept.dataset }.partition { beats(kept, it, depth) }
        if (better.isNotEmpty()) return CommitAct.Worse(null)
        if (!wins && !file && !isProtected(key, kept)) {
            return CommitAct.Worse(offer(key)?.takeIf { it.dataset == arrived.dataset }?.let { WorseNote(it.dataset, it.version, nowMs) })
        }
        val lost = if (wins && depth != null && (kept.completeTo(depth) || !file)) rivals.filterNot { isProtected(key, it) } else emptyList()
        // No block can be deleted from a mounted pack, and a file written over under its own name is not deleted after.
        return CommitAct.Commit(if (file) null else kept.depth, (replaced + (lost + worse).distinct()).filter { it.origin != BlockOrigin.PACK && it.id != arrived.id })
    }

    /**
     * What [release] does to [copy], asked just before the delete: the levels from the shallowest it names on, whether it names the
     * deeper ones or not, as far as no area wants them now, and none that the copy's own area wants. What a file brought goes only
     * once its own area is gone (T584): it is never deleted or cut for another area's sake, and one that names no area stays.
     * Nothing goes when the list is unreadable or older than the release (a restored one), nor from a mounted pack.
     */
    fun act(release: BlockRelease, key: BlockKey, copy: BlockCopy): ReleaseAct {
        if (wanted == null || generation < release.generation || copy.origin == BlockOrigin.PACK) return ReleaseAct.Keep
        if (copy.origin == BlockOrigin.FILE && fileStays(copy)) return ReleaseAct.Keep
        val released = release.blocks.shallowest(key) ?: return ReleaseAct.Keep
        val keepTo = maxOf(released - 1, wanted.depth(key) ?: -1, copy.owner?.let(ownWanted)?.depth(key) ?: -1)
        return when {
            keepTo < key.z -> ReleaseAct.Delete
            keepTo >= key.deepest || copy.depth != null && keepTo >= copy.depth -> ReleaseAct.Keep
            else -> ReleaseAct.Cut(keepTo)
        }
    }
}
