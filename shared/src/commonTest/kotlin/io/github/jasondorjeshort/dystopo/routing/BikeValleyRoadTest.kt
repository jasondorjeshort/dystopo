package io.github.jasondorjeshort.dystopo.routing

import kotlin.math.sqrt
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
 *
 * T525: [origin] moves the whole graph (A at the origin): placed inside a country whose trunk roads are closed to bikes
 * and walkers ([TrunkAccess], e.g. [FRANCE]) the valley's trunk is closed. Away from the equator the east-west lengths
 * shrink by the latitude's cosine, so only the closures, not the arithmetic, hold there.
 */
internal object BikeValley {
    /** Metres per degree on the equator, as the graph builder measures (about 111.2 km). */
    const val M_PER_DEG = 111_195.0

    /** The valley floor's height, metres. */
    const val BASE_M = 500.0

    /** T525: an origin in the middle of France, where a trunk road is closed to bikes and walkers. */
    val FRANCE = 46.0 to 3.0

    val minorPaved = WayAttrs(WayClass.MINOR, Surface.PAVED)
    val track = WayAttrs(WayClass.TRACK)
    private val source = GraphSource("bike-valley", "fp", "", 14, 0)

    /** B's longitude for a valley of [valleyKm]. */
    fun bLon(valleyKm: Double): Double = valleyKm * 1000 / M_PER_DEG

    /** The graph: the valley road and the two legs over the pass. [passKm] must exceed [valleyKm]. */
    fun graph(
        valleyKm: Double, valley: WayAttrs, passKm: Double, climbM: Double,
        up: WayAttrs = minorPaved, down: WayAttrs = track, origin: Pair<Double, Double> = 0.0 to 0.0,
    ): RoutingGraph {
        require(passKm > valleyKm) { "the pass road must be the longer one" }
        val half = valleyKm / 2
        val leg = passKm / 2
        val summitLat = sqrt(leg * leg - half * half) * 1000 / M_PER_DEG
        val summitLon = bLon(half)
        val b = bLon(valleyKm)
        val (lat0, lon0) = origin
        val ele = ElevationSampler { lat, _ -> BASE_M + climbM * ((lat - lat0) / summitLat).coerceIn(0.0, 1.0) }
        return RoutingGraphBuilder(ele).build(
            listOf(
                WayLine.of(valley, lat0 to lon0, lat0 to lon0 + b),
                WayLine.of(up, lat0 to lon0, lat0 + summitLat to lon0 + summitLon),
                WayLine.of(down, lat0 + summitLat to lon0 + summitLon, lat0 to lon0 + b),
            ),
            source,
        )
    }

    /** The route from A to B on [g] (a valley of [valleyKm]) by [mode]. */
    fun ride(g: RoutingGraph, valleyKm: Double, mode: TravelMode = TravelMode.BIKE, origin: Pair<Double, Double> = 0.0 to 0.0): PlannedRoute {
        val r = Router(g).route(origin.first, origin.second, origin.first, origin.second + bLon(valleyKm), mode)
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
    // 3,000 m of climb. T525: trunk is open to bikes at 1.15 (CostModel.classWeight), so the valley costs 46,000 against
    // the pass's 120,000 (below); before T525 trunk was closed to bikes by class and the pass was the only way.

    @Test
    fun aTrunkValleyHalfThePassLengthWins() {
        val g = BikeValley.graph(valleyKm = 40.0, valley = WayAttrs(WayClass.TRUNK, Surface.PAVED), passKm = 80.0, climbM = 3000.0)
        tookTheValley(BikeValley.ride(g, 40.0), WayClass.TRUNK)
    }

    @Test
    fun aTrunkValleyInAClosedCountryStillSendsTheBikeOverThePass() {
        // T525: the same graph in France, where a trunk road is closed to bikes by default (TrunkAccess).
        val g = BikeValley.graph(40.0, WayAttrs(WayClass.TRUNK, Surface.PAVED), 80.0, 3000.0, origin = BikeValley.FRANCE)
        tookThePass(BikeValley.ride(g, 40.0, origin = BikeValley.FRANCE))
    }

    @Test
    fun aMotorwayValleyIsClosedSoTheBikeClimbsThePass() {
        val g = BikeValley.graph(40.0, WayAttrs(WayClass.MOTORWAY, Surface.PAVED), 80.0, 3000.0)
        tookThePass(BikeValley.ride(g, 40.0))
    }

    // (b) A valley primary at a length where the weights before T525 took the pass. Costs in equivalent flat metres
    // (CostModel.partCost: length x weight + slopePenalty; bike climb 12 m per metre, Router.kt's slopePenalty, with
    // extra only above 8 % up and 12 % down):
    //   pass: up leg 40 km minor paved, 40,000 x 1.0 + 3,000 x 12 = 76,000; grade 3,000 / 40,000 = 7.5 %, no extra;
    //         down leg 40 km track (surface untagged), 40,000 x 1.1 = 44,000; 7.5 % down, no extra. Total 120,000.
    //   valley: 60 km primary paved, flat, at T525's 1.3: 60,000 x 1.3 = 78,000 (at the old 2.5: 150,000).
    // So the valley wins (78,000 < 120,000); it would lose only beyond about 92 km.

    @Test
    fun aPrimaryValleyThreeQuartersThePassLengthWins() {
        val g = BikeValley.graph(valleyKm = 60.0, valley = WayAttrs(WayClass.PRIMARY, Surface.PAVED), passKm = 80.0, climbM = 3000.0)
        tookTheValley(BikeValley.ride(g, 60.0), WayClass.PRIMARY)
    }

    @Test
    fun aQuietRoadOfSimilarLengthStillBeatsTheTrunk() {
        // T525: a flat minor road 5 % longer than a 20 km trunk: 21,000 x 1.0 against 20,000 x 1.15 = 23,000.
        val g = BikeValley.graph(20.0, WayAttrs(WayClass.TRUNK, Surface.PAVED), 21.0, 0.0, up = BikeValley.minorPaved, down = BikeValley.minorPaved)
        assertEquals(setOf(WayClass.MINOR), ridden(BikeValley.ride(g, 20.0)))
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
