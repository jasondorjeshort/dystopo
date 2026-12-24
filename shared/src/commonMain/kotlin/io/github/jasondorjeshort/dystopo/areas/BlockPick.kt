package io.github.jasondorjeshort.dystopo.areas

/** T563 (ADR 0089 item 2): the schema of one stored map tile. */
enum class MapSchema(val key: String) { UNKNOWN("unknown"), PUBLIC("public"), MIXED("mixed"), OUTDOORS("outdoors") }

/**
 * T563: where a copy came from, which decides whether it can be protected ([BlockPlan.isProtected]): [FILE] is any archive
 * unpacked on the phone, [PACK] one still mounted. T570: [UNKNOWN] is one a later version of the app wrote and this one has no
 * word for: nothing says it can be fetched again, so it is kept as a file's is.
 */
enum class BlockOrigin { SOURCE, FILE, PEER, PACK, UNKNOWN }

/** T563: a source's version: its [name] and the date of its data ([dataMs]), either of them null when not known. */
data class BlockVersion(val name: String? = null, val dataMs: Long? = null)

/**
 * T563: one copy of a [BlockKey], as the pick sees it: a stored block, a trunk tile, or the part of a mounted pack or of an
 * area's loose tiles that lies in it.
 *
 * [id] names the copy (a file, a pack, an area). [dataset] is its key: a server's identity or address, the public host, a
 * file's content hash. [depth] is the deepest zoom it is complete to **by the tiles it holds** ([BlockTiles.depth]), never by
 * an outline; null when even the root is missing. [rank] is step 3's, higher is better: [BlockPick.schemaRank] for the map,
 * ADR 0079 item 9's rank for elevation. [owner] is the area an imported file or a peer's delivery was saved as.
 */
data class BlockCopy(
    val id: String,
    val dataset: String,
    val depth: Int?,
    val rank: Int = 0,
    val version: BlockVersion = BlockVersion(),
    val fetchedAtMs: Long = 0L,
    val origin: BlockOrigin = BlockOrigin.SOURCE,
    val owner: String? = null,
) {
    /** Step 4's date: the data's own, else when it was fetched. */
    val dateMs: Long get() = version.dataMs ?: fetchedAtMs

    fun completeTo(wantedDepth: Int?): Boolean = depth != null && depth >= (wantedDepth ?: depth)
}

/** T563: which step of the pick chose the copy over the next best; [ONLY] when there was no other. */
enum class PickStep(val key: String) { ONLY("only"), COMPLETE("complete"), DEEPER("deeper"), RANK("rank"), NEWER("newer"), KEY("key") }

/** T563: the copy every reader uses, the [step] that chose it, and the [others], best first: what the pick lacks is drawn from them. */
data class Picked(val copy: BlockCopy, val step: PickStep, val others: List<BlockCopy>)

/** T563 (ADR 0089 item 5): one copy per block and layer, read by the map, water, names, routing and search alike. */
object BlockPick {
    /** [order]'s steps in turn; each gives a positive number when `a` is the better. */
    private val STEPS: List<Pair<PickStep, (BlockCopy, BlockCopy, Int?) -> Int>> = listOf(
        PickStep.COMPLETE to { a, b, d -> a.completeTo(d).compareTo(b.completeTo(d)) },
        PickStep.DEEPER to { a, b, _ -> (a.depth ?: -1).compareTo(b.depth ?: -1) },
        PickStep.RANK to { a, b, _ -> a.rank.compareTo(b.rank) },
        PickStep.NEWER to { a, b, _ -> a.dateMs.compareTo(b.dateMs) },
        // Two copies of one dataset: the one fetched last, then the id, so the answer never depends on the order given.
        PickStep.KEY to { a, b, _ -> -compareValuesBy(a, b, { it.dataset }, { -it.fetchedAtMs }, { it.id }) },
    )

    /** The step at which [a] and [b] part, and which wins (positive: [a]); null when they are the same copy. */
    fun compare(a: BlockCopy, b: BlockCopy, wantedDepth: Int?): Pair<PickStep, Int>? {
        for ((step, by) in STEPS) by(a, b, wantedDepth).let { if (it != 0) return step to it }
        return null
    }

    /**
     * The pick among [copies]; null when there are none. On ground no area wants ([wantedDepth] null) each copy is judged
     * complete to its own depth, so the deeper wins. A copy complete to nothing still answers when nothing better does.
     */
    fun pick(copies: Collection<BlockCopy>, wantedDepth: Int?): Picked? {
        if (copies.isEmpty()) return null
        val sorted = copies.sortedWith { a, b -> -(compare(a, b, wantedDepth)?.second ?: 0) }
        val step = if (sorted.size == 1) PickStep.ONLY else compare(sorted[0], sorted[1], wantedDepth)?.first ?: PickStep.KEY
        return Picked(sorted[0], step, sorted.drop(1))
    }

    const val RANK_UNKNOWN = 0
    const val RANK_PUBLIC = 1
    const val RANK_OUTDOORS = 2

    /**
     * Step 3 for a map block: [schemaAt] gives each tile's mark, null for a tile not held or one the source has none of. The
     * deepest level with a tile decides: outdoors when every tile there is marked so, unknown when none is marked at all,
     * else public (a mixed tile, or a mixture). A block with no tile anywhere (the source has none) is unknown.
     */
    fun schemaRank(key: BlockKey, schemaAt: (z: Int, x: Int, y: Int) -> MapSchema?): Int {
        for (z in key.deepest downTo key.z) {
            val marks = HashSet<MapSchema>()
            // One mark that is neither settles it (T565b: a public block asks for one tile, not 64).
            BlockTiles.forEach(key) { tz, x, y -> if (tz == z && marks.none { it != MapSchema.OUTDOORS && it != MapSchema.UNKNOWN }) schemaAt(tz, x, y)?.let { marks += it } }
            if (marks.isEmpty()) continue
            return when (marks.singleOrNull()) {
                MapSchema.OUTDOORS -> RANK_OUTDOORS
                MapSchema.UNKNOWN -> RANK_UNKNOWN
                else -> RANK_PUBLIC
            }
        }
        return RANK_UNKNOWN
    }
}
