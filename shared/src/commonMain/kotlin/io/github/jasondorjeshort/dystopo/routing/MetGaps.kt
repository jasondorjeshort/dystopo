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
 * T578d: a drive joined over the major roads ([JoinedRouter]) is searched for from the start alone. After a route was found, or a limit
 * met, the same holds of the tiles a way from the start came to; another one at the end may better the route and is not among them: such
 * a one [hope] may name (T578e). After a search that found no route, all it met, and those that the walk back from the end met ([EndRoads]):
 * whether any of them could join the two is not known. [left] is not to be asked for one: it takes both sides to be searched.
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

    /**
     * T578e: the best way of a joined drive if its roads led on over the missing tiles: a second search ([JoinedRouter]) crosses each at a
     * guessed cost a metre. [tiles]: those it runs over, and those the major roads it takes run over, from the two ends inwards; [cost]: null where it
     * found none that is better than the route found, or none at all; that says that no tile is worth its piece only as far as [none] does.
     * [ends]: the drive's start and end. A guess: the pieces may make the way dearer than that or show that there is none; the search after
     * them knows it.
     */
    class Hope(val cost: Double?, val tiles: List<Pair<Int, Int>>, val ends: List<Pair<Double, Double>>, val settled: Int) {
        /** Whether no piece still to be built is worth its while beside [r], the answer it was looked for with ([sure]). */
        fun none(r: RouteResult): Boolean = tiles.isEmpty() && sure(r)
    }

    /** T578e: of the last joined drive; null: not looked for, or not to its end. */
    var hope: Hope? = null
        internal set

    /** T578e: a search that found nothing met [tiles] too, on the way back from the end. */
    internal fun also(tiles: List<Pair<Int, Int>>) {
        val known = gaps.map { it.x to it.y }.toSet()
        gaps = tiles.filter { it !in known }.map { (x, y) -> Gap(x, y, 0.0) } + gaps
    }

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

    /** A route of [cost] was found. */
    internal fun found(cost: Double) {
        gaps = all().filter { it.bound < cost }
        places = places.filterTo(ArrayList()) { it.bound < cost }.apply { sortBy { it.bound } }
        this.cost = cost
    }

    /** None was, and the network around end [exhausted] (0 the start, 1 the end) was searched whole. */
    internal fun apart(exhausted: Int) { gaps = if (met[exhausted].isEmpty()) emptyList() else all() }

    /** The search ended at its limit with neither network searched whole. */
    internal fun limit() { gaps = all() }

    private fun all(): List<Gap> = (met[0].values + met[1].values).sortedBy { it.bound }.distinctBy { it.x to it.y }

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

        /**
         * T578e: whether a [Hope] that names no tile is an answer beside [r]: only where that was found and holds no straight line. The second
         * search draws no straight line, so where one end needs it ([EndRoads]) it comes to no end whatever the other end lacks; and a road in
         * a missing tile that joins a major road just outside it is a dead end to it.
         */
        fun sure(r: RouteResult): Boolean = r is RouteResult.Found && r.plan.join?.straight != true

        /** T578e: [way] from its two ends inwards, in turn: of a round that takes only the first of them, each hangs together with an end. */
        internal fun <T> fromBothEnds(way: List<T>): List<T> = way.indices.map { if (it % 2 == 0) way[it / 2] else way[way.size - 1 - it / 2] }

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
