package io.github.jasondorjeshort.dystopo.app.blocks

/**
 * T572b (ADR 0089): what the areas on a phone hold as loose tiles, from before the blocks, moves into blocks: in the background, a
 * block at a time, resumed from what still lies loose. Nothing is fetched and nothing goes before what replaces it was read back.
 */
object BlockMigration {
    /**
     * Whether area [areaId] still has tiles that will move: from the process's start until its pass is over. False for an area that is
     * never moved (one marked "May be cleared", a trip's corridor), for one whose rest stays loose for good, and once the move has given
     * up for this process. Whoever would fetch for the area by itself waits; a tap does not, the move gives way to a download.
     */
    @Suppress("UNUSED_PARAMETER")
    fun pending(areaId: String): Boolean = false // nothing moves yet: the pass comes with a later commit
}
