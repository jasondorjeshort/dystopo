package io.github.jasondorjeshort.dystopo.routing

import io.github.jasondorjeshort.dystopo.mvt.Feature
import io.github.jasondorjeshort.dystopo.mvt.Geometry
import io.github.jasondorjeshort.dystopo.mvt.Layer
import io.github.jasondorjeshort.dystopo.mvt.TilePoint
import io.github.jasondorjeshort.dystopo.mvt.Value
import io.github.jasondorjeshort.dystopo.mvt.VectorTile
import io.github.jasondorjeshort.dystopo.pmtiles.TileIds
import kotlin.math.PI
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.sinh
import kotlin.math.tan
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * T433 (ADR 0073, layer B): the builder's coarse mode on synthetic z7 lines and tiles: only motorway, trunk and primary,
 * undirected and timed by class speeds; the 2-unit snap (pieces a generalisation moved apart join, wider gaps do not);
 * the interchange heal (a dangling end joined to a line ahead of it within 60 degrees and 1 km, nothing beside it or
 * farther); the coarse estimate.
 */
class CoarseGraphTest {
    private val z = RoutingGraphBuilder.COARSE_ZOOM
    private val world = 4096.0 * (1 shl z)
    private val source = GraphSource("roads-z7-graph.idx", "fp", "", z, 0, drive = true)

    // A frame of z7 tile units (about 52 m at this latitude), from a point in central Washington.
    private val u0 = floor((-120.5 + 180) / 360 * world)
    private val v0 = floor(RoutingGraphBuilder.mercY(46.8) * world)
    private fun lon(u: Double) = u / world * 360 - 180
    private fun lat(v: Double) = atan(sinh(PI * (1 - 2 * v / world))) * 180 / PI
    private val metersPerUnit = 40_075_016.686 * cos(46.8 * PI / 180) / world

    /** A line through points given in units from (u0, v0), (du, dv) with v southward. */
    private fun line(a: WayAttrs, vararg p: Pair<Double, Double>) =
        WayLine(DoubleArray(p.size) { lon(u0 + p[it].first) }, DoubleArray(p.size) { lat(v0 + p[it].second) }, a)

    private fun coarse(vararg lines: WayLine): Pair<RoutingGraph, GraphBuildStats> {
        val b = RoutingGraphBuilder(coarse = true)
        return b.build(lines.toList(), source) to b.stats!!
    }

    private fun drive(g: RoutingGraph, from: Pair<Double, Double>, to: Pair<Double, Double>): RouteResult =
        Router(g).route(lat(v0 + from.second), lon(u0 + from.first), lat(v0 + to.second), lon(u0 + to.first), TravelMode.DRIVE, 50.0)

    private val motorway = WayAttrs(WayClass.MOTORWAY, Surface.PAVED)
    private val primary = WayAttrs(WayClass.PRIMARY, Surface.PAVED)

    @Test
    fun coarseKeepsMajorClassesUndirectedAtClassSpeeds() {
        val (g, _) = coarse(
            line(motorway.copy(flags = WayAttrs.ONEWAY, maxspeedKmh = 110), 0.0 to 0.0, 100.0 to 0.0),
            line(primary, 50.0 to -50.0, 50.0 to 50.0), // crosses the motorway with no shared vertex
            line(WayAttrs(WayClass.SECONDARY), 20.0 to 0.0, 20.0 to 80.0),
            line(WayAttrs(WayClass.MINOR), 80.0 to 0.0, 80.0 to 80.0),
            line(WayAttrs(WayClass.TRUNK), 100.0 to 0.0, 150.0 to 0.0),
        )
        val classes = (0 until g.edgeCount).map { g.wayClass(it) }.toSet()
        assertEquals(setOf(WayClass.MOTORWAY, WayClass.PRIMARY, WayClass.TRUNK), classes)
        for (e in 0 until g.edgeCount) {
            assertEquals(0, g.edgeFlags[e].toInt() and (WayAttrs.ONEWAY or WayAttrs.ONEWAY_REVERSE), "undirected")
            assertEquals(0, g.edgeSpeed[e].toInt(), "class speeds")
        }
        // Against the motorway's one-way, and from it onto the primary it crosses (the crossing is a junction).
        assertIs<RouteResult.Found>(drive(g, 140.0 to 0.0, 10.0 to 0.0))
        assertIs<RouteResult.Found>(drive(g, 10.0 to 0.0, 50.0 to 45.0))
        // The fine mode at the same zoom keeps every class and the one-way.
        val fine = RoutingGraphBuilder().build(listOf(line(motorway.copy(flags = WayAttrs.ONEWAY), 0.0 to 0.0, 100.0 to 0.0), line(WayAttrs(WayClass.MINOR), 80.0 to 0.0, 80.0 to 80.0)), source)
        assertTrue((0 until fine.edgeCount).any { g2 -> fine.wayClass(g2) == WayClass.MINOR })
    }

    @Test
    fun snapJoinsPiecesWithinTwoUnits() {
        // A road whose second piece a generalisation moved 1.5 units sideways: joined by the snap, not by the heal.
        val (near, ns) = coarse(line(primary, 0.0 to 0.0, 100.0 to 0.0), line(primary, 100.0 to 1.5, 200.0 to 1.5))
        assertIs<RouteResult.Found>(drive(near, 5.0 to 0.0, 195.0 to 1.5))
        assertEquals(0, ns.healed)
        assertEquals(3, near.nodeCount)
        // Three units apart they stay apart (and the heal finds nothing ahead of either end: the other piece is beside it).
        val (far, fs) = coarse(line(primary, 0.0 to 0.0, 100.0 to 0.0), line(primary, 100.0 to 3.0, 200.0 to 3.0))
        assertIs<RouteResult.Failed>(drive(far, 5.0 to 0.0, 195.0 to 3.0))
        assertEquals(0, fs.healed)
        // The fine mode's 1 m snap leaves even the 1.5-unit gap open.
        val fine = RoutingGraphBuilder().build(listOf(line(primary, 0.0 to 0.0, 100.0 to 0.0), line(primary, 100.0 to 1.5, 200.0 to 1.5)), source)
        assertEquals(4, fine.nodeCount)
    }

    @Test
    fun healJoinsAnInterchangeGapAheadWithinOneKm() {
        val reach = RoutingGraphBuilder.COARSE_HEAL_M / metersPerUnit // about 19 units
        val gap = 12.0 // about 630 m: I-82's north end stops 593 to 891 m short of I-90 at z7 (T412)
        assertTrue(gap < reach)
        val cross = line(motorway, 200.0 to -100.0, 200.0 to 100.0)
        val (g, st) = coarse(line(motorway, 0.0 to 0.0, (200.0 - gap) to 0.0), cross)
        assertEquals(1, st.healed)
        val r = drive(g, 0.0 to 0.0, 200.0 to -100.0)
        assertIs<RouteResult.Found>(r)
        val expected = (200.0 + 100.0) * metersPerUnit
        assertEquals(expected, r.plan.distanceM, expected * 0.01)
        // Past the reach: not joined.
        val (g2, st2) = coarse(line(motorway, 0.0 to 0.0, 200.0 - 1.3 * reach to 0.0), cross)
        assertEquals(0, st2.healed)
        assertIs<RouteResult.Failed>(drive(g2, 0.0 to 0.0, 200.0 to -100.0))
        // Beside the end (82 degrees off its heading), and the other line's end sees this one beside it too: not joined.
        val (g3, st3) = coarse(line(motorway, 0.0 to 0.0, 188.0 to 0.0), line(motorway, 190.0 to 15.0, 400.0 to 15.0))
        assertEquals(0, st3.healed)
        assertIs<RouteResult.Failed>(drive(g3, 0.0 to 0.0, 400.0 to 15.0))
    }

    @Test
    fun coarseTilesJoinAcrossABorderTheGeneralisationMoved() {
        // Two z7 tiles side by side; the motorway's piece in the east tile meets the border 1 unit south of the west one's (52 m; the fine snap is 1 m).
        val tx = (u0 / 4096).toInt()
        val ty = (v0 / 4096).toInt()
        val row = 2000
        fun tile(vararg pts: Pair<Int, Int>): ByteArray {
            val f = Feature(null, mapOf("class" to Value.StringValue("motorway")), Geometry.Lines(listOf(pts.map { TilePoint(it.first, it.second) })))
            return VectorTile(listOf(Layer("transportation", listOf(f), 4096))).encode()
        }
        val held = mapOf(
            TileIds.fromZxy(z, tx, ty) to tile(500 to row, 4096 + 300 to row),
            TileIds.fromZxy(z, tx + 1, ty) to tile(-300 to row + 1, 3000 to row + 1),
        )
        val read = { tz: Int, x: Int, y: Int -> held[TileIds.fromZxy(tz, x, y)] }
        val b = RoutingGraphBuilder(coarse = true)
        val g = b.build(z, held.keys, 46.8, "roads-z7-graph.idx", "fp", read = read)
        val fine = RoutingGraphBuilder().build(z, held.keys, 46.8, "fine", "fp", read = read)
        fun comps(gr: RoutingGraph) = (0 until gr.nodeCount).map { gr.driveComponent!![it] / 2 }.toSet().size
        assertEquals(1, comps(g), "joined at the border")
        assertEquals(2, comps(fine), "the fine snap leaves it open")
        assertEquals(0, b.stats!!.healed)
    }

    @Test
    fun coarseEstimateAndMeasure() {
        val v = 150_000L
        assertEquals(RoutingGraphBuilder.COARSE_ESTIMATE_BASE_BYTES + RoutingGraphBuilder.COARSE_ESTIMATE_BYTES_PER_VERTEX * v, RoutingGraphBuilder.coarseFittedPeakBytes(v))
        assertEquals((RoutingGraphBuilder.coarseFittedPeakBytes(v) * RoutingGraphBuilder.COARSE_ESTIMATE_MARGIN).toLong(), RoutingGraphBuilder.coarseEstimatePeakBytes(v))
        // A tile with a primary of 3 vertices and a minor of 2: the coarse measure counts the primary only.
        fun f(cls: String, vararg pts: Pair<Int, Int>) = Feature(null, mapOf("class" to Value.StringValue(cls)), Geometry.Lines(listOf(pts.map { TilePoint(it.first, it.second) })))
        val bytes = VectorTile(listOf(Layer("transportation", listOf(f("primary", 0 to 0, 100 to 100, 200 to 100), f("minor", 0 to 50, 90 to 50)), 4096))).encode()
        val id = TileIds.fromZxy(z, 20, 44)
        val read = { _: Int, _: Int, _: Int -> bytes }
        val c = RoutingGraphBuilder.measureTiles(z, listOf(id), coarse = true, read = read)
        val fine = RoutingGraphBuilder.measureTiles(z, listOf(id), read = read)
        assertEquals(3, c.vertices)
        assertEquals(5, fine.vertices)
        assertTrue(c.coarse)
        assertEquals(RoutingGraphBuilder.coarseEstimatePeakBytes(3), c.estimateBytes)
        assertEquals(RoutingGraphBuilder.estimatePeakBytes(5), fine.estimateBytes)
    }
}
