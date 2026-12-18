package io.github.jasondorjeshort.dystopo.routing

import io.github.jasondorjeshort.dystopo.gpx.TrackStats
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** T504: loops on synthetic networks (about 111 m per 0.001 degree at the equator). */
class LoopPlannerTest {
    private val path = WayAttrs(WayClass.PATH)
    private val source = GraphSource("test", "fp", "", 14, 0)

    /** An [n] by [n] grid of paths [stepDeg] apart from (0, 0), every crossing a shared vertex. */
    private fun grid(n: Int = 11, stepDeg: Double = 0.002): RoutingGraph {
        val lines = ArrayList<WayLine>()
        for (i in 0 until n) {
            lines += WayLine.of(path, *(0 until n).map { j -> i * stepDeg to j * stepDeg }.toTypedArray())
            lines += WayLine.of(path, *(0 until n).map { j -> j * stepDeg to i * stepDeg }.toTypedArray())
        }
        return RoutingGraphBuilder(null).build(lines, source)
    }

    private fun router(g: RoutingGraph) = TileRouter(WholeGraph(g))

    @Test
    fun threeDistinctLoopsOnAGrid() {
        val planner = LoopPlanner(router(grid()))
        val r = planner.plan(0.01, 0.01, TravelMode.HIKE, LoopPlanner.Target.Distance(3000.0))
        assertNull(r.failure)
        assertEquals(3, r.loops.size, "three loops: ${r.tried.map { it.json() }}")
        for (c in r.loops) {
            val p = c.plan!!
            val pts = p.route.points
            assertTrue(TrackStats.distanceM(pts.first().lat, pts.first().lon, 0.01, 0.01) < 1.0, "starts at the start")
            assertTrue(TrackStats.distanceM(pts.last().lat, pts.last().lon, 0.01, 0.01) < 1.0, "ends at the start")
            assertTrue(abs(p.distanceM / 3000.0 - 1) <= LoopPlanner.TOLERANCE, "within 20 %: ${p.distanceM}")
            assertTrue(c.reusedShare!! < LoopPlanner.MAX_REUSED, "under a third reused: ${c.reusedShare}")
            assertEquals(3, (p.memory["legSettled"] as List<*>).size)
        }
        assertEquals(listOf(1, 2, 3), r.loops.map { it.rank })
        for (i in r.loops.indices) for (j in i + 1 until r.loops.size) {
            val o = planner.overlap(r.loops[i], r.loops[j])
            assertTrue(o <= LoopPlanner.MAX_OVERLAP, "loops ${i + 1} and ${j + 1} share $o")
            assertNotEquals(r.loops[i].plan!!.route.points, r.loops[j].plan!!.route.points)
        }
        assertTrue(r.peakLegSettled > 0 && r.settledTotal >= r.peakLegSettled)
        assertTrue(r.peakSearchBytes > 0)
    }

    @Test
    fun aTimeTargetIsJudgedOnTime() {
        val r = LoopPlanner(router(grid())).plan(0.01, 0.01, TravelMode.HIKE, LoopPlanner.Target.Time(45 * 60.0))
        assertTrue(r.loops.isNotEmpty())
        for (c in r.loops) assertTrue(abs(c.plan!!.timeS / 2700.0 - 1) <= LoopPlanner.TOLERANCE, "within 20 % of 45 min: ${c.plan!!.timeS}")
    }

    @Test
    fun coverageCountsEachSecondPassOnce() {
        val c = LoopPlanner.Coverage()
        c.add(1L, 0.0, 1.0, 100.0)
        assertEquals(0.0, c.reusedM, 1e-9)
        c.add(1L, 1.0, 0.5, 100.0) // back over its second half
        assertEquals(50.0, c.reusedM, 1e-9)
        c.add(1L, 0.0, 0.75, 100.0) // a third pass: all of it over ground covered
        assertEquals(125.0, c.reusedM, 1e-9)
        c.add(2L, 0.2, 0.4, 100.0) // another edge
        c.add(2L, 0.3, 0.6, 100.0) // half over the first pass
        assertEquals(135.0, c.reusedM, 1e-9)
        assertTrue(c.has(2L) && !c.has(3L))
        assertEquals(225.0, c.metres.getValue(1L), 1e-9)
    }

    @Test
    fun anOutAndBackIsHalfReusedAndNotKept() {
        // One straight path: any loop on it goes out and comes back the same way, so half of it is travelled twice.
        val g = RoutingGraphBuilder(null).build(listOf(WayLine.of(path, 0.0 to 0.0, 0.0 to 0.01, 0.0 to 0.02, 0.0 to 0.03)), source)
        val r = LoopPlanner(router(g)).plan(0.0, 0.015, TravelMode.HIKE, LoopPlanner.Target.Distance(1000.0))
        assertTrue(r.loops.isEmpty())
        val planned = r.tried.filter { it.plan != null && it.plan!!.distanceM > 20 }
        assertTrue(planned.isNotEmpty())
        for (c in planned) {
            assertEquals(0.5, c.reusedShare!!, 0.01, "half reused: ${c.json()}")
            assertTrue(!c.kept && c.why in setOf("reused", "long", "short"))
        }
    }

    @Test
    fun aToBIsUnchangedWithNoHook() {
        val router = router(grid())
        val a = assertIs<RouteResult.Found>(router.route(0.0005, 0.0, 0.0175, 0.0193, TravelMode.HIKE)).plan
        val leg = router.leg(0.0005, 0.0, 0.0175, 0.0193, TravelMode.HIKE, Router.DEFAULT_SNAP_M, null, "Route", io.github.jasondorjeshort.dystopo.model.UuidGenerator())
        val b = leg.plan!!
        assertEquals(a.route.points, b.route.points)
        assertEquals(a.cost, b.cost)
        assertEquals(a.expanded, b.expanded)
        assertEquals(a.distanceM, b.distanceM)
        // A factor of one everywhere prices as no hook does.
        val one = router.leg(0.0005, 0.0, 0.0175, 0.0193, TravelMode.HIKE, Router.DEFAULT_SNAP_M, EdgeFactor { _, _ -> 1.0 }, "Route", io.github.jasondorjeshort.dystopo.model.UuidGenerator()).plan!!
        assertEquals(a.route.points, one.route.points)
        assertEquals(a.cost, one.cost)
    }

    @Test
    fun theHookSteersAroundUsedEdges() {
        // Two parallel ways between the same ends, the north one longer: with the south one's edges at five times, the north is taken.
        val g = RoutingGraphBuilder(null).build(
            listOf(
                WayLine.of(path, 0.0 to 0.0, 0.0 to 0.01),
                WayLine.of(path, 0.0 to 0.0, 0.002 to 0.0, 0.002 to 0.01, 0.0 to 0.01),
            ),
            source,
        )
        val router = router(g)
        val plain = router.leg(0.0, 0.0, 0.0, 0.01, TravelMode.HIKE, 5.0, null, "a", io.github.jasondorjeshort.dystopo.model.UuidGenerator())
        assertEquals(1112.0, plain.plan!!.distanceM, 5.0)
        val south = plain.steps.map { EdgeKey.of(it.piece.graph, it.e) }.toSet()
        val steered = router.leg(0.0, 0.0, 0.0, 0.01, TravelMode.HIKE, 5.0, EdgeFactor { gr, e -> if (EdgeKey.of(gr, e) in south) 5.0 else 1.0 }, "b", io.github.jasondorjeshort.dystopo.model.UuidGenerator())
        assertEquals(1112.0 + 2 * 222.6, steered.plan!!.distanceM, 5.0)
    }
}
