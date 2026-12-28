package io.github.jasondorjeshort.dystopo.routing

import io.github.jasondorjeshort.dystopo.geo.WebMercator
import io.github.jasondorjeshort.dystopo.gpx.TrackStats
import io.github.jasondorjeshort.dystopo.mvt.Feature
import io.github.jasondorjeshort.dystopo.mvt.Geometry
import io.github.jasondorjeshort.dystopo.mvt.Layer
import io.github.jasondorjeshort.dystopo.mvt.TilePoint
import io.github.jasondorjeshort.dystopo.mvt.Value
import io.github.jasondorjeshort.dystopo.mvt.VectorTile
import io.github.jasondorjeshort.dystopo.pmtiles.TileIds
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * T578d: two routing pieces side by side read at different zooms. The first case has the numbers of the border that lost a drive on the
 * phone: the one primary road between block 329/722, read at z12, and 330/722, read at z14, by Longmire. Its two ends lie 3.0 m
 * apart, and the z12 tile has no name for it.
 */
class DepthJoinTest {
    private val y = 722
    private val x = 330
    private val road = 46.757169

    /** A way of [cls] that crosses the border, or ends on it from its side, at [lat]; [out]: one-way, east (true) or west. */
    private class Way(val lat: Double, val cls: String = "primary", val name: String? = null, val out: Boolean? = null, val brunnel: String? = null)

    /** The piece of block [bx] read at [zoom], its ways drawn from the border at x 330 to 1 km into it. */
    private fun piece(bx: Int, zoom: Int, ways: List<Way>, key: String = "p1-"): GraphTileArchive {
        val n = 1 shl (zoom - 11)
        val inward = if (bx < x) -1 else 1
        val tx = if (bx < x) x * n - 1 else x * n
        val byTile = ways.groupBy { WebMercator.latToY(it.lat, zoom).toInt() }.map { (ty, here) ->
            TileIds.fromZxy(zoom, tx, ty) to VectorTile(listOf(Layer("transportation", here.map { w ->
                val v = ((WebMercator.latToY(w.lat, zoom) - ty) * 4096).roundToInt()
                val props = linkedMapOf<String, Value>("class" to Value.StringValue(w.cls))
                w.name?.let { props["name"] = Value.StringValue(it) }
                w.brunnel?.let { props["brunnel"] = Value.StringValue(it) }
                w.out?.let { props["oneway"] = Value.IntValue(1) }
                val edge = if (inward < 0) 4096 else 0
                val line = listOf(TilePoint(edge - inward * 64, v), TilePoint(edge + inward * 1500, v)) // from past the border inward
                val east = if (inward < 0) line.reversed() else line
                Feature(null, props, Geometry.Lines(listOf(if (w.out == false) east.reversed() else east)))
            }, 4096))).encode()
        }.toMap()
        return GraphTileFile.open(PartitionedGraphBuild().partition(zoom, bx, y, byTile.keys.toList(), "file-$bx", "$key$bx-$zoom") { z, a, b -> byTile[TileIds.fromZxy(z, a, b)] }.file)
    }

    private fun pieces(vararg a: GraphTileArchive): List<GraphPiece> = TiledGraph(a.toList()).let { net -> listOf(net.pieces(x - 1, y).single(), net.pieces(x, y).single()) }

    /** The joins over the border, as latitudes west and east; each must be found from both sides. */
    private fun joins(west: GraphTileArchive, east: GraphTileArchive): List<Pair<Double, Double>> {
        val (w, e) = pieces(west, east)
        val there = (0 until w.graph.nodeCount).mapNotNull { n -> e.twinOf(w, n).takeIf { it >= 0 }?.let { n to it } }
        val back = (0 until e.graph.nodeCount).mapNotNull { n -> w.twinOf(e, n).takeIf { it >= 0 }?.let { it to n } }
        assertEquals(there.toSet(), back.toSet(), "a step goes both ways or not at all")
        return there.map { (n, m) -> w.graph.nodeLat[n] / 1e6 to e.graph.nodeLat[m] / 1e6 }.sortedBy { it.first }
    }

    private fun north(m: Double) = m / 111_195.0

    @Test
    fun aRoadGoesOnFromAShallowPieceIntoADeepOne() {
        val west = piece(329, 12, listOf(Way(46.757142)))
        val east = piece(330, 14, listOf(Way(road, name = "National Park Highway")))
        assertEquals(1, joins(west, east).size)
        val lon = { d: Double -> WebMercator.xToLon(x + d, 11) }
        val r = TileRouter(TiledGraph(listOf(west, east))).route(46.757142, lon(-0.05), road, lon(0.02), TravelMode.DRIVE, 30.0)
        assertIs<RouteResult.Found>(r, "$r")
    }

    @Test
    fun endsUpToFifteenMetresApartAreOneRoadAndNoFarther() {
        for ((m, want) in listOf(6.0 to 1, 12.0 to 1, 19.0 to 0)) for (z in listOf(11, 12, 13)) {
            assertEquals(want, joins(piece(329, z, listOf(Way(road))), piece(330, 14, listOf(Way(road + north(m), name = "A Road")))).size, "$m m, z$z")
        }
    }

    @Test
    fun piecesOfOneZoomJoinAsBefore() {
        for (z in listOf(12, 14)) assertEquals(0, joins(piece(329, z, listOf(Way(road, name = "A Road"))), piece(330, z, listOf(Way(road + north(8.0), name = "A Road")))).size, "z$z")
        val packs = joins(piece(329, 12, listOf(Way(road)), "map-"), piece(330, 14, listOf(Way(road + north(8.0))), "map-"))
        assertEquals(0, packs.size, "maps' own graphs, clipped each its own way")
    }

    @Test
    fun aRoadBesideATrackOrOfAnotherNameOrLevelStaysApart() {
        val west = piece(329, 12, listOf(Way(road, name = "A Road")))
        for ((why, w) in listOf("track" to Way(road + north(6.0), "track"), "name" to Way(road + north(6.0), name = "Other Road"), "bridge" to Way(road + north(6.0), brunnel = "bridge"))) {
            assertEquals(0, joins(west, piece(330, 14, listOf(w))).size, why)
        }
    }

    /** The shallow tiles name a trail by the hiking route that it is part of, the deep ones by its own name. A road's two names are two roads. */
    @Test
    fun aTrailOfAnotherNameGoesOnOnlyWhereTheEndsNearlyMeet() {
        fun at(m: Double, cls: String) = joins(piece(329, 12, listOf(Way(road, cls, "Wonderland Trail"))), piece(330, 14, listOf(Way(road + north(m), cls, "Carbon Glacier Trail")))).size
        for (cls in listOf("path", "track")) assertEquals(listOf(1, 0), listOf(at(4.0, cls), at(7.0, cls)), cls)
        for (cls in listOf("minor", "primary")) assertEquals(0, at(4.0, cls), cls)
    }

    @Test
    fun twoCarriagewaysJoinEachItsOwn() {
        // West: eastbound at 0, westbound 14 m north. East, 6 m farther north: eastbound at 6, westbound at 20; the western westbound end is 8 m from the eastbound one.
        val west = piece(329, 12, listOf(Way(road, out = true), Way(road + north(14.0), out = false)))
        val east = piece(330, 14, listOf(Way(road + north(6.0), out = true), Way(road + north(20.0), out = false)))
        val j = joins(west, east)
        assertEquals(2, j.size)
        for ((a, b) in j) assertTrue(b - a in north(4.0)..north(8.0), "$a to $b")
    }

    @Test
    fun whereTwoRoadsMayGoOnNeitherDoes() {
        val west = piece(329, 12, listOf(Way(road)))
        assertEquals(0, joins(west, piece(330, 14, listOf(Way(road + north(6.0)), Way(road - north(6.5))))).size, "one each side of it")
        assertEquals(1, joins(west, piece(330, 14, listOf(Way(road + north(5.0)), Way(road - north(13.0))))).size, "one plainly nearer")
        // One of the two is joined already, on the spot: it is no candidate for the other.
        val two = piece(329, 12, listOf(Way(road), Way(road + north(9.0))))
        val j = joins(two, piece(330, 14, listOf(Way(road + north(0.5)), Way(road + north(16.0)))))
        assertEquals(2, j.size)
    }

    @Test
    fun aShallowPiecesCellJoinsAsItsTileDoes() {
        val archives = listOf(piece(329, 12, listOf(Way(46.757142))), piece(330, 14, listOf(Way(road, name = "National Park Highway"))))
        val net = TiledGraph(archives)
        val overlay = DriveOverlay()
        val cells = listOf(x - 1, x).map { bx -> val (i, source) = net.sources(bx, y).single(); overlay.piece(bx, y, i, source) { net.piece(i, bx, y) }!! }
        assertEquals(1, (0 until cells[0].graph.nodeCount).count { cells[1].twinOf(cells[0], it) >= 0 })
        assertEquals(1, (0 until cells[1].graph.nodeCount).count { cells[0].twinOf(cells[1], it) >= 0 })
    }

    /** A road through ([x], [y]) in z11 tiles, one point after the other, all in one tile of its block but for ends past a border. */
    private fun ground(bx: Int, by: Int, zoom: Int, road: List<Pair<Double, Double>>, elevation: ElevationSampler? = null): GraphTileArchive {
        val n = 1 shl (zoom - 11)
        val (tx, ty) = road[road.size / 2].let { (a, b) -> floor(a * n).toInt() to floor(b * n).toInt() }
        val line = road.map { (a, b) -> TilePoint(((a * n - tx) * 4096).roundToInt(), ((b * n - ty) * 4096).roundToInt()) }
        val tile = VectorTile(listOf(Layer("transportation", listOf(Feature(null, linkedMapOf("class" to Value.StringValue("primary")), Geometry.Lines(listOf(line)))), 4096))).encode()
        val id = TileIds.fromZxy(zoom, tx, ty)
        return GraphTileFile.open(PartitionedGraphBuild(elevation, if (elevation == null) "" else "slope").partition(zoom, bx, by, listOf(id), "file-$bx-$by", "p1-$bx-$by-$zoom") { z, a, b -> tile.takeIf { TileIds.fromZxy(z, a, b) == id } }.file)
    }

    /** How many ends of the piece at [a] go on in the piece at [b]; each must be found from both sides. */
    private fun steps(net: TiledGraph, a: Pair<Int, Int>, b: Pair<Int, Int>): Int {
        val (p, q) = listOf(a, b).map { net.pieces(it.first, it.second).single() }
        val there = (0 until p.graph.nodeCount).count { q.twinOf(p, it) >= 0 }
        assertEquals(there, (0 until q.graph.nodeCount).count { p.twinOf(q, it) >= 0 })
        return there
    }

    /** Metres as a part of a z11 tile here. */
    private fun part(m: Double) = m / (WebMercator.EARTH_CIRCUMFERENCE_M * cos(road * PI / 180) / 2048)
    private fun lat(b: Double) = WebMercator.yToLat(b, 11)
    private fun lon(a: Double) = WebMercator.xToLon(a, 11)

    @Test
    fun aRoadGoesOnOverABorderToTheSouthToo() {
        for ((m, want) in listOf(0.0 to 1, 10.0 to 1, 19.0 to 0)) for ((north, south) in listOf(12 to 14, 14 to 12)) {
            val a = x + 0.05
            val net = TiledGraph(listOf(
                ground(x, y - 1, north, listOf(a to y + 0.002, a to y - 0.02, a to y - 0.05)),
                ground(x, y, south, listOf(a + part(m) to y - 0.002, a + part(m) to y + 0.02, a + part(m) to y + 0.05)),
            ))
            assertEquals(want, steps(net, x to y - 1, x to y), "$m m, z$north to z$south")
            val r = TileRouter(net).route(lat(y - 0.04), lon(a), lat(y + 0.04), lon(a + part(m)), TravelMode.DRIVE, 30.0)
            assertEquals(want == 1, r is RouteResult.Found, "$r")
        }
    }

    /** The road from the west leaves the block in the middle by its south border, 8 m from the corner on both: three pieces, three zooms. */
    @Test
    fun atACornerOfThreeZoomsEachEndGoesOnOverItsOwnBorder() {
        val c = y + 1.0
        val e = part(8.0)
        val net = TiledGraph(listOf(
            ground(x - 1, y, 12, listOf(x + 0.002 to c - part(3.0), x - 0.02 to c - part(3.0), x - 0.05 to c - part(3.0))),
            ground(x, y, 14, listOf(x - 0.002 to c - e, x + 0.03 to c - e, x + 0.03 to c - 0.03, x + e to c - 0.03, x + e to c + 0.002)),
            ground(x, y + 1, 13, listOf(x + part(13.0) to c - 0.002, x + part(13.0) to c + 0.02, x + part(13.0) to c + 0.05)),
        ))
        assertEquals(1, steps(net, x - 1 to y, x to y), "over the west border")
        assertEquals(1, steps(net, x to y, x to y + 1), "over the south border")
        assertEquals(0, steps(net, x - 1 to y, x to y + 1), "they meet at the corner alone")
        assertIs<RouteResult.Found>(TileRouter(net).route(lat(c - part(3.0)), lon(x - 0.04), lat(c + 0.04), lon(x + part(13.0)), TravelMode.DRIVE, 30.0))
    }

    /** The step over the join is a jog of 10 m in the line. Its length counts once, and it has no climb. */
    @Test
    fun aRouteOverATenMetreJoinHasTheLengthLineAndClimbOfItsGround() {
        val hill = ElevationSampler { _, lon -> 1000.0 + (WebMercator.lonToX(lon, 11) - (x - 0.05)) * 1000 } // up to the east, 100 m in the tenth of a tile
        val b = y + 0.4
        val net = TiledGraph(listOf(
            ground(x - 1, y, 12, listOf(x + 0.002 to b, x - 0.02 to b, x - 0.05 to b), hill),
            ground(x, y, 14, listOf(x - 0.002 to b + part(10.0), x + 0.02 to b + part(10.0), x + 0.05 to b + part(10.0)), hill),
        ))
        val r = TileRouter(net).route(lat(b), lon(x - 0.04), lat(b + part(10.0)), lon(x + 0.04), TravelMode.HIKE, 30.0)
        val p = assertIs<RouteResult.Found>(r, "$r").plan
        val far = TrackStats.distanceM(lat(b), lon(x - 0.04), lat(b), lon(x + 0.04))
        assertEquals(far + 10, p.distanceM, 2.0)
        assertEquals(80.0, p.ascentM ?: 0.0, 3.0)
        assertEquals(0.0, p.descentM ?: 0.0, 1.0)
        val line = p.route.points
        assertTrue(line.zipWithNext().all { (s, t) -> t.lon >= s.lon - 1e-6 }, "it never turns back")
        val jog = line.zipWithNext().filter { (s, t) -> abs(t.lat - s.lat) > 5.0 / 111_195 }
        assertEquals(1, jog.size, "one step over the border")
        assertEquals(10.0, jog.single().let { (s, t) -> TrackStats.distanceM(s.lat, s.lon, t.lat, t.lon) }, 2.0)
    }
}
