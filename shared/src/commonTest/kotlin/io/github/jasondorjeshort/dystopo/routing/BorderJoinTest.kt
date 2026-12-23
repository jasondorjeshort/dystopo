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
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * T524 (finding 2026-12-14): a road running almost along a z14 tile border is simplified differently by the two tiles, so its
 * two cut ends land more than the snap's metre apart; the border join puts them back together, and only them.
 *
 * The fixture is two OpenMapTiles-schema z14 tiles side by side, each carrying its own copy of the lines in its own units (as
 * real tiles do, buffer included), so each test sets exactly where each tile's copy crosses the shared border.
 */
class BorderJoinTest {
    private val f = BorderJoinFixture()

    @Test
    fun aRoadCutOneAndAHalfMetresApartAlongAShallowBorderRoutesThrough() {
        val tiles = f.pair(f.props("tertiary"), f.props("tertiary"))
        val gap = f.gapM()
        assertTrue(gap > RoutingGraphBuilder.SNAP_M && gap < RoutingGraphBuilder.BORDER_JOIN_M, "the cut ends lie $gap m apart")
        val builder = RoutingGraphBuilder()
        val g = f.build(builder, tiles)
        val ends = builder.stats!!.borderEnds!!
        assertEquals(1, ends["joins"], "$ends")
        assertEquals(2, ends["endsJoined"], "$ends")
        assertEquals(2, (ends["nearestSameRoad"] as Map<*, *>)["upTo2m"], "$ends")
        for (mode in listOf(TravelMode.DRIVE, TravelMode.HIKE)) {
            val r = f.across(g, mode)
            assertIs<RouteResult.Found>(r, "$mode across the border: $r")
            assertTrue(r.plan.distanceM < 1.02 * f.straightM(), "${r.plan.distanceM} m against ${f.straightM()} m")
        }
        val border = EndDiscs.borderDeadEnds(g, 14, f.present())
        assertEquals(0, border["deadEnds"], "$border")
    }

    @Test
    fun roadsThatDifferInClassOrNameOrLieFartherApartStayApart() {
        val cases = listOf(
            "class" to f.pair(f.props("tertiary"), f.props("minor")),
            "name" to f.pair(f.props("tertiary", "A Road"), f.props("tertiary", "B Road")),
            "4 m apart" to f.pair(f.props("tertiary"), f.props("tertiary"), rightY = f.rightY + 6),
        )
        assertTrue(f.gapM(f.rightY + 6) in 3.5..4.5, "${f.gapM(f.rightY + 6)} m")
        for ((why, tiles) in cases) {
            val builder = RoutingGraphBuilder()
            val g = f.build(builder, tiles)
            assertEquals(0, builder.stats!!.borderEnds!!["joins"], why)
            val r = f.across(g, TravelMode.HIKE, toY = f.rightAt(2000.0, if (why == "4 m apart") f.rightY + 6 else f.rightY))
            assertIs<RouteResult.Failed>(r, "$why: $r")
            assertEquals(RouteFailure.NOT_CONNECTED, r.reason, why)
        }
    }

    @Test
    fun aCarriagewayAlreadyJoinedToItsTwinIsNoPartnerForTheOther() {
        // Two carriageways of one road: the northern one's copies are one straight line, cut at the same point, so they snap;
        // it passes 1.2 m north of the southern one's western cut, nearer than the southern one's own eastern cut (1.5 m).
        // The southern pieces join each other: the northern road, already joined, is no candidate.
        val main = f.props("primary", "Main Road")
        val north = listOf(1096 to 1997, 7296 to 2197)
        val tiles = f.pair(main, main, extraLeft = listOf(main to north), extraRight = listOf(main to north.map { (x, y) -> x - 4096 to y }))
        val northCut = 1997 + 200.0 * 3000 / 6200
        val a = f.latLon(f.x0 + 1.0, f.y0 + f.leftCut() / 4096)
        val b = f.latLon(f.x0 + 1.0, f.y0 + northCut / 4096)
        assertTrue(TrackStats.distanceM(a.first, a.second, b.first, b.second) in RoutingGraphBuilder.SNAP_M..f.gapM(), "the northern road passes nearer")
        val builder = RoutingGraphBuilder()
        val g = f.build(builder, tiles)
        val ends = builder.stats!!.borderEnds!!
        assertEquals(1, ends["joins"], "$ends")
        assertIs<RouteResult.Found>(f.across(g, TravelMode.HIKE), "the southern carriageway joined")
        val r = f.across(g, TravelMode.HIKE, toY = 1997 + 200.0 * 5000 / 6200)
        assertIs<RouteResult.Failed>(r, "south to north: $r")
        assertEquals(RouteFailure.NOT_CONNECTED, r.reason)
    }

    @Test
    fun aBridgeCutAtABorderJoinsItsOwnPieceAndKeepsItsLevel() {
        // The bridge's pieces are cut 1.5 m apart; a road on the ground ends at the border a few centimetres from the bridge's
        // western cut, under it: the bridge joins its own piece at bridge level and never the road below.
        val bridge = linkedMapOf<String, Value>("class" to Value.StringValue("tertiary"), "brunnel" to Value.StringValue("bridge"))
        val groundY = f.leftCut().toInt() + 1
        val tiles = f.pair(bridge, bridge, extraRight = listOf(f.props("tertiary") to listOf(-100 to groundY, 2900 to groundY)))
        val builder = RoutingGraphBuilder()
        val g = f.build(builder, tiles)
        assertEquals(1, builder.stats!!.borderEnds!!["joins"])
        assertIs<RouteResult.Found>(f.across(g, TravelMode.HIKE), "along the bridge")
        // Only the bridge's cut point is a node of bridge level (its line ends are not cut points), and there is one.
        assertEquals(1, (0 until g.nodeCount).count { g.nodeLevel[it].toInt() == WayAttrs.BRIDGE })
        val r = f.across(g, TravelMode.HIKE, toY = groundY.toDouble())
        assertIs<RouteResult.Failed>(r, "the bridge never meets the road below: $r")
    }
}

/**
 * T524: two z14 tiles side by side ([x0] and [x0] + 1, row [y0]; [x0] + 1 is a z11 partition's first column, so the border is a
 * partition edge too), each with its own copy of a road crossing their shared border at a shallow angle. The western tile's
 * copy runs from (1096, 2000) to (4196, 2100) in its units and is cut at y = [leftCut]; the eastern tile's from (-100, [rightY])
 * to (2900, [rightY] + 100), cut at [rightCut]: 3.6 units, about 1.5 m, south of the western cut.
 */
internal class BorderJoinFixture {
    val x0 = 331 * 8 + 7
    val y0 = 722 * 8 + 3
    val midLat = WebMercator.yToLat(y0 + 0.5, 14)
    val rightY = 2097
    private val leftLine = listOf(1096 to 2000, 4196 to 2100)
    private fun rightLine(y: Int) = listOf(-100 to y, 2900 to y + 100)

    fun props(cls: String, name: String? = null): Map<String, Value> =
        linkedMapOf<String, Value>("class" to Value.StringValue(cls)).also { m -> name?.let { m["name"] = Value.StringValue(it) } }

    /** The road with [left]'s tags in the western tile and [right]'s in the eastern one, and [extraLeft] and [extraRight] (tile units). */
    fun pair(
        left: Map<String, Value>, right: Map<String, Value>, rightY: Int = this.rightY,
        extraLeft: List<Pair<Map<String, Value>, List<Pair<Int, Int>>>> = emptyList(),
        extraRight: List<Pair<Map<String, Value>, List<Pair<Int, Int>>>> = emptyList(),
    ): Map<Long, ByteArray> {
        fun tile(lines: List<Pair<Map<String, Value>, List<Pair<Int, Int>>>>) = VectorTile(listOf(Layer("transportation", lines.map { (p, pts) ->
            Feature(null, p, Geometry.Lines(listOf(pts.map { (x, y) -> TilePoint(x, y) })))
        }, 4096))).encode()
        return mapOf(
            TileIds.fromZxy(14, x0, y0) to tile(listOf(left to leftLine) + extraLeft),
            TileIds.fromZxy(14, x0 + 1, y0) to tile(listOf(right to rightLine(rightY)) + extraRight),
        )
    }

    fun build(builder: RoutingGraphBuilder, tiles: Map<Long, ByteArray>): RoutingGraph =
        builder.build(14, tiles.keys, midLat, "border-join", "fixture") { z, x, y -> tiles[TileIds.fromZxy(z, x, y)] }

    fun present(): Set<Long> = setOf(EndDiscs.key(x0, y0), EndDiscs.key(x0 + 1, y0))

    /** The western copy's y at x (its tile's units). */
    fun leftY(x: Double) = 2000 + 100 * (x - 1096) / 3100
    fun leftCut() = leftY(4096.0)
    /** The eastern copy's y at x (its tile's units). */
    fun rightAt(x: Double, y: Int = rightY) = y + 100 * (x + 100) / 3000
    fun rightCut(y: Int = rightY) = rightAt(0.0, y)

    fun latLon(fx: Double, fy: Double) = WebMercator.yToLat(fy, 14) to WebMercator.xToLon(fx, 14)

    /** How far apart the two cut ends lie (metres). */
    fun gapM(y: Int = rightY): Double {
        val a = latLon(x0 + 1.0, y0 + leftCut() / 4096)
        val b = latLon(x0 + 1.0, y0 + rightCut(y) / 4096)
        return TrackStats.distanceM(a.first, a.second, b.first, b.second)
    }

    private val from get() = latLon(x0 + 2000.0 / 4096, y0 + leftY(2000.0) / 4096)
    private fun to(y: Double) = latLon(x0 + 1 + 2000.0 / 4096, y0 + y / 4096)

    fun straightM(): Double { val a = from; val b = to(rightAt(2000.0)); return TrackStats.distanceM(a.first, a.second, b.first, b.second) }

    /** From the western copy at x = 2000 to the eastern tile's point (2000, [toY]) (its units; default on the road's eastern copy). */
    fun across(g: RoutingGraph, mode: TravelMode, toY: Double = rightAt(2000.0)): RouteResult =
        across(TiledGraph(listOf(GraphTileFile.open(GraphTileFile.encode(g)))), mode, toY)

    fun across(pieces: GraphPieces, mode: TravelMode, toY: Double = rightAt(2000.0)): RouteResult {
        val a = from; val b = to(toY)
        return TileRouter(pieces).route(a.first, a.second, b.first, b.second, mode, 5.0)
    }
}
