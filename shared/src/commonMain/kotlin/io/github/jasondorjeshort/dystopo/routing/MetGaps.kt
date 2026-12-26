package io.github.jasondorjeshort.dystopo.routing

/**
 * T578b (ADR 0089 item 11): the tiles without a piece that the last search came to, where the ground is held and its piece is
 * only not built yet ([GraphPieces.lacks]). Pass one to a [TileRouter] and read [gaps] after a route.
 *
 * A road that crosses into such a tile is met when the search settles its node at the border, at a [Gap.bound]: the cost so far and
 * the least that the rest can cost, in a straight line to the other end. So:
 *
 * - after a route was found, the gaps are those under its cost. No other missing tile can better it, wherever it lies;
 * - after a search that found none, those that both ends' networks run into; none when the network that was searched to its end runs
 *   into none: then no piece still to be built joins the two;
 * - after a search that ended at its limit, all it met: each may join the two, or not;
 * - after any other failure, none: nothing is known.
 *
 * Not for two routes at once.
 */
class MetGaps {
    /** Tile ([x], [y]) at [GraphPieces.tileZoom]; [bound]: no route through it costs less, in the route's own cost. */
    data class Gap(val x: Int, val y: Int, val bound: Double)

    /** The last search's, the least [Gap.bound] first. */
    var gaps: List<Gap> = emptyList()
        private set

    /** By direction (0 from the start, 1 from the end): the least bound of each tile. */
    private val met = arrayOf(HashMap<Long, Gap>(), HashMap<Long, Gap>())

    internal fun begin() {
        met.forEach { it.clear() }
        gaps = emptyList()
    }

    internal fun note(d: Int, x: Int, y: Int, bound: Double) {
        val k = GraphTileArchive.key(x, y)
        val was = met[d][k]
        if (was == null || bound < was.bound) met[d][k] = Gap(x, y, bound)
    }

    /** A route of [cost] was found. */
    internal fun found(cost: Double) { gaps = all().filter { it.bound < cost } }

    /** None was, and the network around end [exhausted] (0 the start, 1 the end) was searched whole. */
    internal fun apart(exhausted: Int) { gaps = if (met[exhausted].isEmpty()) emptyList() else all() }

    /** The search ended at its limit with neither network searched whole. */
    internal fun limit() { gaps = all() }

    private fun all(): List<Gap> = (met[0].values + met[1].values).sortedBy { it.bound }.distinctBy { it.x to it.y }
}
