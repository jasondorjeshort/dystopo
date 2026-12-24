package io.github.jasondorjeshort.dystopo.areas

/**
 * T563 (ADR 0089 item 6): what the phone knows of the source for one block. [dataset] is the current source's; [version] what
 * it announces. [rank] is the rank its tiles would have where that is known: the public host's is always
 * [BlockPick.RANK_PUBLIC]; a server's is null until it lists its blocks, and then [listed] is set.
 */
data class SourceOffer(val dataset: String, val version: BlockVersion = BlockVersion(), val rank: Int? = null, val listed: Boolean = false)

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

/** T563: one block to ask of the source, to [depth], and why. */
data class BlockNeed(val key: BlockKey, val depth: Int, val state: BlockState)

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
 */
class BlockPlan(
    val wanted: BlockSet?,
    val generation: Long,
    val nowMs: Long,
    val copies: (BlockKey) -> List<BlockCopy>,
    val offer: (BlockKey) -> SourceOffer?,
    val worse: (BlockKey) -> WorseNote? = { null },
    val ownWanted: (areaId: String) -> BlockSet? = { null },
) {
    /**
     * The blocks to ask for because they are missing or the source is known to have better, the trunk first; nothing without a
     * source. Made as it is walked, against [copies] as they are then.
     */
    fun toFetch(): Sequence<BlockNeed> = needs().filter { it.state == BlockState.MISSING || it.state == BlockState.BETTER }

    /** The met blocks whose source has newer data. */
    fun toRefresh(): Sequence<BlockNeed> = needs().filter { it.state == BlockState.STALE }

    private fun needs() = wanted?.walk().orEmpty().filter { (key, _) -> offer(key) != null }.map { (key, depth) -> BlockNeed(key, depth, state(key, depth)) }

    fun met(key: BlockKey): Boolean = wanted?.depth(key)?.let { state(key, it) in setOf(BlockState.MET, BlockState.STALE) } ?: false

    /** Where [key], wanted to [depth], stands. */
    fun state(key: BlockKey, depth: Int): BlockState {
        val held = copies(key)
        val pick = BlockPick.pick(held, depth)?.copy?.takeIf { it.completeTo(depth) } ?: return BlockState.MISSING
        val offer = offer(key) ?: return BlockState.MET
        if (worse(key)?.let { stands(it, offer, key) } == true) return BlockState.MET
        // Steps 2 and 3 of the pick against a block fetched to the wanted depth; an unknown rank is not known to be better or worse.
        val gives = sourceRank(held, offer, depth)
        val against = if (pick.depth!! > depth) 1 else if (gives == null) 0 else pick.rank.compareTo(gives)
        return when {
            against < 0 -> BlockState.BETTER
            against == 0 && !isProtected(key, pick) && newer(offer, pick, key) -> BlockState.STALE
            else -> BlockState.MET
        }
    }

    /**
     * The rank the source would give: what a block already here from it has, marked or not, until a listing says otherwise for
     * another version; without one, what is known of the source.
     */
    private fun sourceRank(held: List<BlockCopy>, offer: SourceOffer, depth: Int): Int? {
        val own = BlockPick.pick(held.filter { it.dataset == offer.dataset && it.completeTo(depth) }, depth)?.copy ?: return offer.rank
        return if (offer.listed && offer.version != own.version) offer.rank else own.rank
    }

    private fun stands(note: WorseNote, offer: SourceOffer, key: BlockKey): Boolean =
        note.dataset == offer.dataset && note.version == offer.version && (offer.version != BlockVersion() || nowMs - note.atMs < key.layer.maxAgeMs)

    /** A later data date; without both dates the age of the copy, unless it is known to be the source's version. */
    private fun newer(offer: SourceOffer, copy: BlockCopy, key: BlockKey): Boolean {
        val theirs = offer.version.dataMs
        val ours = copy.version.dataMs
        return when {
            copy.dataset == offer.dataset && offer.version.name != null && offer.version.name == copy.version.name -> false
            theirs != null && ours != null -> theirs > ours
            else -> nowMs - copy.fetchedAtMs >= key.layer.maxAgeMs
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
     * always written, wanted or not, whole or not (ADR 0089 items 7 and 8: no commit drops it). [replacing] are the ids of copies the user agreed to lose ("Update from ..."): they do not compete and go once this is written.
     */
    fun commit(key: BlockKey, arrived: BlockCopy, replacing: Set<String> = emptySet()): CommitAct {
        if (wanted == null) return CommitAct.Wait
        val depth = wanted.depth(key)
        val file = arrived.origin == BlockOrigin.FILE
        if (!file && depth == null) return CommitAct.Unwanted
        if (!file && !arrived.completeTo(depth)) return CommitAct.Incomplete
        val kept = if (file) arrived else arrived.copy(depth = depth)
        val (replaced, rivals) = copies(key).partition { it.id in replacing }
        val wins = BlockPick.pick(rivals + kept, depth)!!.copy == kept
        if (!wins && !file && !isProtected(key, kept)) {
            return CommitAct.Worse(offer(key)?.takeIf { it.dataset == arrived.dataset }?.let { WorseNote(it.dataset, it.version, nowMs) })
        }
        val lost = if (wins && depth != null && kept.completeTo(depth)) rivals.filterNot { isProtected(key, it) } else emptyList()
        // No block can be deleted from a mounted pack, and a file written over under its own name is not deleted after.
        return CommitAct.Commit(if (file) null else depth, (replaced + lost).filter { it.origin != BlockOrigin.PACK && it.id != arrived.id })
    }

    /**
     * What [release] does to [copy], asked just before the delete: only the levels it names and no area wants now go, and none
     * that the copy's own area wants. What a file brought goes only once its own area is gone (T584): it is never deleted or cut
     * for another area's sake, and one that names no area stays. Nothing goes when the list is unreadable or older than the
     * release (a restored one), nor from a mounted pack.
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
