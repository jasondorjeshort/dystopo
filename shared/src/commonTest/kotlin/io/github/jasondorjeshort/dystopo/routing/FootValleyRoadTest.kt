package io.github.jasondorjeshort.dystopo.routing

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * T525 (idea 2026-12-10, its Plan item 4): the foot weights on T484's valley against a pass ([BikeValley]), and two
 * networks that only a trunk road joins (the component labels, B1).
 *
 * The owner, 2026-12-14: on foot the planner sent a walk about five times the highway's length over about 10,000 ft of
 * climb; "weighting side roads or dirt roads has value" but not at that cost. Costs in equivalent flat metres
 * (CostModel.partCost: length x weight + slopePenalty; hike climb 8 m per metre, extra only above 25 % up and 15 % down).
 */
class FootValleyRoadTest {
    private val trunk = WayAttrs(WayClass.TRUNK, Surface.PAVED)
    private val path = WayAttrs(WayClass.PATH)

    private fun walked(p: PlannedRoute): Set<WayClass> = p.metersByClass.filterValues { it > 1.0 }.keys

    @Test
    fun aValleyHighwayBeatsAWalkFiveTimesItsLengthWithMuchMoreClimb() {
        // 20 km of trunk, flat: 20,000 x 1.8 = 36,000. Against 100 km of path and track with 2,500 m of climb (5 % each
        // way): 50,000 x 1.0 + 2,500 x 8 + 50,000 x 1.1 = 125,000.
        val g = BikeValley.graph(20.0, trunk, 100.0, 2500.0, up = path, down = BikeValley.track)
        val p = BikeValley.ride(g, 20.0, TravelMode.HIKE)
        assertEquals(setOf(WayClass.TRUNK), walked(p), "along the valley: ${p.metersByClass}, cost ${p.cost}")
        assertEquals(0.0, p.ascentM!!, 1.0)
    }

    @Test
    fun aValleyPrimaryBeatsThePassToo() {
        // 20 km of primary at 1.6: 32,000 against the same 125,000 (before T525, primary 6: 120,000, near a tie).
        val g = BikeValley.graph(20.0, WayAttrs(WayClass.PRIMARY, Surface.PAVED), 100.0, 2500.0, up = path, down = BikeValley.track)
        assertEquals(setOf(WayClass.PRIMARY), walked(BikeValley.ride(g, 20.0, TravelMode.HIKE)))
    }

    @Test
    fun aSideRoadOfSimilarLengthStillBeatsTheHighway() {
        // A flat minor road 10 % longer: 22,000 x 1.2 = 26,400 against the trunk's 36,000; a track: 22,000 x 1.1.
        val minor = BikeValley.graph(20.0, trunk, 22.0, 0.0, up = BikeValley.minorPaved, down = BikeValley.minorPaved)
        assertEquals(setOf(WayClass.MINOR), walked(BikeValley.ride(minor, 20.0, TravelMode.HIKE)))
        val track = BikeValley.graph(20.0, trunk, 22.0, 0.0, up = BikeValley.track, down = BikeValley.track)
        assertEquals(setOf(WayClass.TRACK), walked(BikeValley.ride(track, 20.0, TravelMode.HIKE)))
    }

    @Test
    fun inAClosedCountryTheWalkerTakesThePass() {
        val g = BikeValley.graph(20.0, trunk, 100.0, 2500.0, up = path, down = BikeValley.track, origin = BikeValley.FRANCE)
        val p = BikeValley.ride(g, 20.0, TravelMode.HIKE, origin = BikeValley.FRANCE)
        assertEquals(setOf(WayClass.PATH, WayClass.TRACK), walked(p))
        assertEquals(2500.0, p.ascentM!!, 30.0)
    }

    @Test
    fun hikeAndBikeCloseExactlyTheSameEdges() {
        // B1: both read the foot labels, so a class or a country either mode closes the other closes too.
        for (origin in listOf(0.0 to 0.0, BikeValley.FRANCE)) for (cls in WayClass.entries) {
            val g = BikeValley.graph(20.0, WayAttrs(cls, Surface.PAVED), 22.0, 0.0, origin = origin)
            for (e in 0 until g.edgeCount) {
                assertEquals(CostModel(TravelMode.HIKE).usable(g, e), CostModel(TravelMode.BIKE).usable(g, e), "$cls at $origin")
            }
        }
    }

    /**
     * Two path networks joined only by [link] (2 km): west of the origin, the link, east of it. Lines share their end
     * vertices, so the graph builder joins them there.
     */
    private fun twoNetworks(link: WayAttrs, origin: Pair<Double, Double>): RoutingGraph {
        val (lat, lon) = origin
        val d = 0.01 // about 1.1 km on the equator
        return RoutingGraphBuilder().build(
            listOf(
                WayLine.of(path, lat to lon - 2 * d, lat to lon),
                WayLine.of(path, lat - d to lon - d, lat + d to lon - d),
                WayLine.of(link, lat to lon, lat to lon + 2 * d),
                WayLine.of(path, lat to lon + 2 * d, lat to lon + 4 * d),
                WayLine.of(path, lat - d to lon + 3 * d, lat + d to lon + 3 * d),
            ),
            GraphSource("two-networks", "fp", "", 14, 0),
        )
    }

    private fun across(g: RoutingGraph, origin: Pair<Double, Double>, mode: TravelMode): RouteResult =
        Router(g).route(origin.first + 0.005, origin.second - 0.01, origin.first + 0.005, origin.second + 0.03, mode)

    @Test
    fun twoNetworksJoinedOnlyByATrunkRouteOnFootAndByBike() {
        val o = 0.0 to 0.0
        val g = twoNetworks(trunk, o)
        val labels = g.footComponent!!
        assertTrue((0 until g.edgeCount).all { labels[g.edgeFrom[it]] shr 1 == labels[g.edgeFrom[0]] shr 1 }, "one foot network")
        for (mode in listOf(TravelMode.HIKE, TravelMode.BIKE)) {
            val r = across(g, o, mode)
            assertIs<RouteResult.Found>(r, "$mode: $r")
            assertTrue((r.plan.metersByClass[WayClass.TRUNK] ?: 0.0) > 2000.0, "$mode over the trunk: ${r.plan.metersByClass}")
        }
    }

    @Test
    fun twoNetworksJoinedOnlyByATrunkStayApartInAClosedCountry() {
        val o = BikeValley.FRANCE
        val g = twoNetworks(trunk, o)
        val labels = g.footComponent!!
        val west = (0 until g.nodeCount).first { g.nodeLon[it] < (o.second - 0.005) * 1e6 }
        val east = (0 until g.nodeCount).first { g.nodeLon[it] > (o.second + 0.025) * 1e6 }
        assertNotEquals(labels[west] shr 1, labels[east] shr 1, "the labels split at the closed trunk")
        for (mode in listOf(TravelMode.HIKE, TravelMode.BIKE)) {
            val r = across(g, o, mode)
            assertIs<RouteResult.Failed>(r, "$mode: $r")
            assertEquals(RouteFailure.NOT_CONNECTED, r.reason, r.message)
            assertEquals(true, r.details["componentSummary"], "refused by the labels before any search: $r")
        }
        // A motorway link is closed everywhere; the same networks on the equator stay apart too.
        val m = twoNetworks(WayAttrs(WayClass.MOTORWAY, Surface.PAVED), 0.0 to 0.0)
        assertIs<RouteResult.Failed>(across(m, 0.0 to 0.0, TravelMode.BIKE))
    }
}
