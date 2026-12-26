package io.github.jasondorjeshort.dystopo.routing

import io.github.jasondorjeshort.dystopo.geo.WebMercator
import io.github.jasondorjeshort.dystopo.gpx.TrackStats
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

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
 * T578d: of a drive joined over the major roads ([JoinedRouter]) the same holds. Its search runs from the start alone, so the tiles at the
 * end are noted by a second one, back from the end over the end's map, and only where a tile is missing there and [wanted] says so. After a search that found
 * no route [shut] tells which end had no way to the major roads.
 *
 * T578c: [left] names every missing tile a better route could run through, also those behind the ones met, which a search comes to
 * only once these are built.
 *
 * Not for two routes at once.
 */
class MetGaps {
    /** Tile ([x], [y]) at [GraphPieces.tileZoom]; [bound]: no route through it costs less, in the route's own cost. */
    data class Gap(val x: Int, val y: Int, val bound: Double)

    /** The last search's, the least [Gap.bound] first. */
    var gaps: List<Gap> = emptyList()
        private set

    /**
     * T578d: whether the gaps of a joined drive that was just found will be asked for. Where not, the search back from its end is not made,
     * which costs a third of the drive's own search and more where many pieces are there, and [gaps] is empty. Not asked after a failure.
     */
    var wanted: (PlannedRoute) -> Boolean = { true }

    /** By direction (0 from the start, 1 from the end): the least bound of each tile. */
    private val met = arrayOf(HashMap<Long, Gap>(), HashMap<Long, Gap>())

    /** T578c: a place where a road runs into a missing tile: its [cost] from its own end, and the other end, [least] at least for each metre there. */
    private class Place(val lat: Double, val lon: Double, val cost: Double, val least: Double, val toLat: Double, val toLon: Double) {
        val bound: Double = cost + least * TrackStats.distanceM(lat, lon, toLat, toLon)
    }

    /** T578c: every such place, in both directions; after a route was found, those whose bound is under its cost, the least first. */
    private var places = ArrayList<Place>()

    /** T578c: the cost of the route that was found, in the search's own measure. */
    private var cost: Double? = null

    internal fun begin() {
        met.forEach { it.clear() }
        gaps = emptyList()
        places.clear()
        cost = null
    }

    /** Tile ([x], [y]) is met in direction [d] at ([lat], [lon]), at cost [c]; the search goes to ([toLat], [toLon]), and no metre costs less than [least]. */
    internal fun note(d: Int, x: Int, y: Int, lat: Double, lon: Double, c: Double, least: Double, toLat: Double, toLon: Double) {
        val place = Place(lat, lon, c, least, toLat, toLon)
        places += place
        val bound = place.bound
        val k = GraphTileArchive.key(x, y)
        val was = met[d][k]
        if (was == null || bound < was.bound) met[d][k] = Gap(x, y, bound)
    }

    /** T578d: whether the search has met no missing tile so far. */
    internal val none: Boolean get() = places.isEmpty()

    /** A route of [cost] was found. */
    internal fun found(cost: Double) {
        gaps = all().filter { it.bound < cost }
        places = places.filterTo(ArrayList()) { it.bound < cost }.apply { sortBy { it.bound } }
        this.cost = cost
    }

    /** None was, and the network around end [exhausted] (0 the start, 1 the end) was searched whole. */
    internal fun apart(exhausted: Int) { gaps = if (met[exhausted].isEmpty()) emptyList() else all() }

    /**
     * T578d: a drive over the major roads found no way from end 0 to end 1. [shut]: whether that end's pieces have no way to the major roads.
     * A shut end is opened by a tile its own roads run into and by nothing else, so those alone are the gaps, and there are none where a
     * shut end runs into none. With both ends open, any that was met may give another way over.
     */
    internal fun unjoined(shut: (Int) -> Boolean) {
        val ends = listOf(0, 1).filter(shut)
        gaps = when {
            ends.isEmpty() -> all()
            ends.any { met[it].isEmpty() } -> emptyList()
            else -> of(ends)
        }
    }

    /** The search ended at its limit with neither network searched whole. */
    internal fun limit() { gaps = all() }

    private fun all(): List<Gap> = of(listOf(0, 1))

    private fun of(ends: List<Int>): List<Gap> = ends.flatMap { met[it].values }.sortedBy { it.bound }.distinctBy { it.x to it.y }

    /**
     * T578c: no route that is better than the one found and runs through tile ([x], [y]) costs less than this. Such a route comes to its
     * first missing tile from the start, and to its last one from the end, at a place the search has noted: one of the two searches
     * settles it, or the route costs as much as the one found. From there it goes on to the tile and from the tile to the other end, no
     * shorter than in straight lines, and no metre costs less than the search's own least (`CostModel.minWeight`): a climb, a turn, a
     * surface and a one-way road only add to it, and the least of a drive for fuel has the whole credit of a descent in it.
     */
    fun least(x: Int, y: Int): Double {
        var best = Double.POSITIVE_INFINITY
        for (p in places) {
            if (p.bound >= best) break // by any way it costs its bound at least
            best = minOf(best, maxOf(p.bound, p.cost + p.least * (toTile(p.lat, p.lon, x, y) + toTile(p.toLat, p.toLon, x, y))))
        }
        return best
    }

    /**
     * T578c: after a route was found, the missing tiles ([lacks]) that a better one could run through: those whose [least] is under its
     * cost, the least first, reached from the [gaps] over tiles a road may cross ([passes]). Once these are built, the route found is the
     * best there is, whatever else its search meets. A drive on slow roads has the most of them: its least metre is one at a motorway's
     * speed. Null where that is not known: after a search that found no route, as nothing bounds what could join the ends, and where
     * more than [most] tiles would have to be looked at. A list cut short would pass for all there is.
     */
    fun left(most: Int = MOST_LOOKED, passes: (Int, Int) -> Boolean, lacks: (Int, Int) -> Boolean): List<Gap>? {
        val under = cost ?: return null
        val n = 1 shl PartitionedGraphBuild.ZOOM
        val seen = HashSet<Long>()
        val open = ArrayDeque<Gap>()
        for (g in gaps) if (seen.add(GraphTileArchive.key(g.x, g.y))) open += Gap(g.x, g.y, least(g.x, g.y))
        val out = ArrayList<Gap>()
        while (open.isNotEmpty()) {
            val g = open.removeFirst()
            if (lacks(g.x, g.y)) out += g
            for ((x, y) in listOf((g.x + 1) % n to g.y, (g.x + n - 1) % n to g.y, g.x to g.y + 1, g.x to g.y - 1)) {
                if (y !in 0 until n || GraphTileArchive.key(x, y) in seen) continue
                if (seen.size >= most) return null
                seen += GraphTileArchive.key(x, y)
                if (!passes(x, y)) continue
                val b = least(x, y)
                if (b < under) open += Gap(x, y, b)
            }
        }
        return out.sortedBy { it.bound }
    }

    companion object {
        /** Tiles looked at, at most, for [left]: some 800 km by 800 km at 47 degrees north. */
        const val MOST_LOOKED = 4_000

        /** Metres from a point to the nearest one of tile ([x], [y]); 0 inside it. Never too much: over a quarter of the globe it is 0. */
        internal fun toTile(lat: Double, lon: Double, x: Int, y: Int): Double {
            val west = WebMercator.xToLon(x.toDouble(), PartitionedGraphBuild.ZOOM)
            val east = WebMercator.xToLon(x + 1.0, PartitionedGraphBuild.ZOOM)
            val south = WebMercator.yToLat(y + 1.0, PartitionedGraphBuild.ZOOM)
            val north = WebMercator.yToLat(y.toDouble(), PartitionedGraphBuild.ZOOM)
            fun apart(a: Double): Double = abs(a - lon).let { minOf(it, 360 - it) }
            if (lon in west..east) return TrackStats.distanceM(lat, lon, lat.coerceIn(south, north), lon)
            val side = if (apart(west) < apart(east)) west else east
            val d = apart(side) * PI / 180
            if (d >= PI / 2) return 0.0
            // The nearest point of a meridian lies towards the pole from the point, not on its parallel.
            val phi = lat * PI / 180
            val near = atan2(sin(phi), cos(phi) * cos(d)) * 180 / PI
            return TrackStats.distanceM(lat, lon, near.coerceIn(south, north), side)
        }
    }
}
