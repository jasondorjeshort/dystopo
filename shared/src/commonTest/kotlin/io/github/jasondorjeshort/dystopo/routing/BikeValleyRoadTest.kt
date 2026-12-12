package io.github.jasondorjeshort.dystopo.routing

import kotlin.math.sqrt
import kotlin.test.Ignore
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

/**
 * T484: a valley road against a pass, the graph behind the bike weights (idea
 * `docs/ideas/2026-12-10-bike-routes-shut-out-of-trunk-roads.md`; T480 may reuse it). Synthetic, on the equator.
 *
 * A is at (0, 0) and B due east, [valleyKm] along the equator; the valley road ([valley]) joins them, flat at
 * [BASE_M]. The pass road leaves A on [up], climbs [climbM] at a steady grade to a summit north of the valley's middle,
 * and comes down to B on [down]; each leg is [passKm] / 2 long. Heights depend on latitude only, so the valley is
 * flat and each leg's grade is [climbM] over its length.
 */
internal object BikeValley {
    /** Metres per degree on the equator, as the graph builder measures (about 111.2 km). */
    const val M_PER_DEG = 111_195.0

    /** The valley floor's height, metres. */
    const val BASE_M = 500.0

    val minorPaved = WayAttrs(WayClass.MINOR, Surface.PAVED)
    val track = WayAttrs(WayClass.TRACK)
    private val source = GraphSource("bike-valley", "fp", "", 14, 0)

    /** B's longitude for a valley of [valleyKm]. */
    fun bLon(valleyKm: Double): Double = valleyKm * 1000 / M_PER_DEG

    /** The graph: the valley road and the two legs over the pass. [passKm] must exceed [valleyKm]. */
    fun graph(
        valleyKm: Double, valley: WayAttrs, passKm: Double, climbM: Double,
        up: WayAttrs = minorPaved, down: WayAttrs = track,
    ): RoutingGraph {
        require(passKm > valleyKm) { "the pass road must be the longer one" }
        val half = valleyKm / 2
        val leg = passKm / 2
        val summitLat = sqrt(leg * leg - half * half) * 1000 / M_PER_DEG
        val summitLon = bLon(half)
        val b = bLon(valleyKm)
        val ele = ElevationSampler { lat, _ -> BASE_M + climbM * (lat / summitLat).coerceIn(0.0, 1.0) }
        return RoutingGraphBuilder(ele).build(
            listOf(
                WayLine.of(valley, 0.0 to 0.0, 0.0 to b),
                WayLine.of(up, 0.0 to 0.0, summitLat to summitLon),
                WayLine.of(down, summitLat to summitLon, 0.0 to b),
            ),
            source,
        )
    }

    /** The bike route from A to B on [g] (a valley of [valleyKm]). */
    fun ride(g: RoutingGraph, valleyKm: Double): PlannedRoute {
        val r = Router(g).route(0.0, 0.0, 0.0, bLon(valleyKm), TravelMode.BIKE)
        assertIs<RouteResult.Found>(r, "expected a route, got $r")
        return r.plan
    }
}

class BikeValleyRoadTest {
    /** The classes ridden, leaving out the sliver (centimetres) an end can snap onto at a junction. */
    private fun ridden(p: PlannedRoute): Set<WayClass> = p.metersByClass.filterValues { it > 1.0 }.keys

    private fun tookThePass(p: PlannedRoute) {
        assertEquals(setOf(WayClass.MINOR, WayClass.TRACK), ridden(p), "over the pass: ${p.metersByClass}, cost ${p.cost}")
        assertEquals(3000.0, p.ascentM!!, 30.0)
    }

    private fun tookTheValley(p: PlannedRoute, cls: WayClass) =
        assertEquals(setOf(cls), ridden(p), "along the valley: ${p.metersByClass}, cost ${p.cost}")

    // (a) The owner's case, 2026-12-10: a 40 km valley trunk road against an 80 km pass on minor road and track with
    // 3,000 m of climb. Trunk is closed to bikes by class today (CostModel.classWeight), so the pass is the only way.

    @Test
    fun aTrunkValleyIsClosedSoTodayTheBikeClimbsThePass() {
        val g = BikeValley.graph(valleyKm = 40.0, valley = WayAttrs(WayClass.TRUNK, Surface.PAVED), passKm = 80.0, climbM = 3000.0)
        tookThePass(BikeValley.ride(g, 40.0))
    }

    @Ignore("bike weights wait for the survey: docs/findings/2026-12-11-bike-weights-survey.md")
    @Test
    fun aTrunkValleyHalfThePassLengthWins() {
        val g = BikeValley.graph(valleyKm = 40.0, valley = WayAttrs(WayClass.TRUNK, Surface.PAVED), passKm = 80.0, climbM = 3000.0)
        tookTheValley(BikeValley.ride(g, 40.0), WayClass.TRUNK)
    }

    // (b) A valley primary at a length where today's weights take the pass. Costs in equivalent flat metres
    // (CostModel.partCost: length x weight + slopePenalty; bike climb 12 m per metre, Router.kt's slopePenalty, with
    // extra only above 8 % up and 12 % down):
    //   pass: up leg 40 km minor paved, 40,000 x 1.0 + 3,000 x 12 = 76,000; grade 3,000 / 40,000 = 7.5 %, no extra;
    //         down leg 40 km track (surface untagged), 40,000 x 1.1 = 44,000; 7.5 % down, no extra. Total 120,000.
    //   valley: 60 km primary paved, flat, 60,000 x 2.5 = 150,000.
    // So today the pass wins (120,000 < 150,000); the valley would win only below 48 km. At the survey's primary 1.25
    // the valley costs 75,000 and wins.

    @Ignore("bike weights wait for the survey: docs/findings/2026-12-11-bike-weights-survey.md")
    @Test
    fun aPrimaryValleyThreeQuartersThePassLengthWins() {
        val g = BikeValley.graph(valleyKm = 60.0, valley = WayAttrs(WayClass.PRIMARY, Surface.PAVED), passKm = 80.0, climbM = 3000.0)
        tookTheValley(BikeValley.ride(g, 60.0), WayClass.PRIMARY)
    }

    @Test
    fun theGraphIsWhatTheArithmeticSays() {
        val g = BikeValley.graph(valleyKm = 60.0, valley = WayAttrs(WayClass.PRIMARY, Surface.PAVED), passKm = 80.0, climbM = 3000.0)
        assertEquals(3, g.edgeCount)
        for (e in 0 until g.edgeCount) {
            val km = g.edgeLength[e] / 1000.0
            val cls = g.wayClass(e)
            if (cls == WayClass.PRIMARY) {
                assertEquals(60.0, km, 0.1)
                assertEquals(0.0, g.edgeAscent[e] + g.edgeDescent[e].toDouble(), 0.5)
            } else {
                assertEquals(40.0, km, 0.1, "leg $cls")
                assertEquals(3000.0, g.edgeAscent[e] + g.edgeDescent[e].toDouble(), 1.0, "leg $cls")
            }
        }
    }
}
