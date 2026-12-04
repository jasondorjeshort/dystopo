package io.github.jasondorjeshort.dystopo.app.routing

import io.github.jasondorjeshort.dystopo.app.nav.NavSpeech
import io.github.jasondorjeshort.dystopo.model.RoutePath
import io.github.jasondorjeshort.dystopo.model.RoutePoint
import io.github.jasondorjeshort.dystopo.render.ContourUnits
import io.github.jasondorjeshort.dystopo.render.UnitFormat
import io.github.jasondorjeshort.dystopo.routing.Crow
import io.github.jasondorjeshort.dystopo.routing.Instruction
import io.github.jasondorjeshort.dystopo.routing.LayerSpan
import io.github.jasondorjeshort.dystopo.routing.Maneuver
import io.github.jasondorjeshort.dystopo.routing.RoadsLayer
import io.github.jasondorjeshort.dystopo.routing.RouteFailure
import io.github.jasondorjeshort.dystopo.routing.RouteLayer
import io.github.jasondorjeshort.dystopo.routing.RouteResult
import io.github.jasondorjeshort.dystopo.routing.WayClass
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** T448 (ADR 0073, What the user sees, Navigation on B, Refusals): the card's words, the dashes, speech on B, the session file. */
class LongRoutesTest {
    /** Paradise toward Yakima as a crow line of 21 points (public places); its layers are set by each test. */
    private val crow = Crow.plan(46.7864, -121.7366, 46.6021, -120.5059, null, "Paradise to Yakima")
    private val n = crow.route.points.size

    private fun span(l: RouteLayer, a: Int, b: Int) = LayerSpan(l, a, b, (a until b).sumOf { k ->
        val p = crow.route.points
        io.github.jasondorjeshort.dystopo.gpx.TrackStats.distanceM(p[k].lat, p[k].lon, p[k + 1].lat, p[k + 1].lon)
    })

    private fun km(m: Double) = UnitFormat.distance(m, ContourUnits.METERS)

    @Test
    fun theCardSaysWhereTheRouteIsDetailedAndApproximate() {
        val layers = listOf(span(RouteLayer.DETAIL, 0, 2), span(RouteLayer.CONNECTOR, 2, 3), span(RouteLayer.ROADS, 3, n - 3), span(RouteLayer.CONNECTOR, n - 3, n - 2), span(RouteLayer.DETAIL, n - 2, n - 1))
        val p = crow.copy(layers = layers)
        val lines = LongRoutes.approximateLines(p, ContourUnits.METERS)
        assertEquals(
            "Detailed for the first ${km(layers[0].distanceM)} and the last ${km(layers[4].distanceM)}. In between, major roads from a coarse map: distance and time are approximate.",
            lines.single(),
        )
        assertTrue(LongRoutes.approximateLines(crow, ContourUnits.METERS).isEmpty(), "a route on one map has no such line")
        // In feet and miles.
        assertTrue(LongRoutes.approximateLines(p, ContourUnits.FEET).single().contains(" mi "))
    }

    @Test
    fun aStraightFallbackAndAnEdgeConnectorAreNamed() {
        val p = crow.copy(layers = listOf(span(RouteLayer.DETAIL, 0, 1), span(RouteLayer.STRAIGHT, 1, 4), span(RouteLayer.ROADS, 4, n - 4), span(RouteLayer.EDGE, n - 4, n - 2), span(RouteLayer.DETAIL, n - 2, n - 1)))
        val lines = LongRoutes.approximateLines(p, ContourUnits.METERS)
        assertEquals(3, lines.size)
        assertEquals("The start is ${km(p.layers[1].distanceM)} from the nearest major road on this map; that stretch is a straight line.", lines[1])
        assertEquals("Past the edge of the downloaded map at the end the road is not on this phone; that ${km(p.layers[3].distanceM)} to the nearest major road is a straight line.", lines[2])
        assertEquals("The start is 11.7 km from the nearest major road on this map; that stretch is a straight line.", LongRoutes.straightSentence(true, 11_700.0, ContourUnits.METERS))
    }

    @Test
    fun refusalMissingAndTheGetOffer() {
        assertEquals("Long routes need about 182 MB of memory the phone does not have free now. Close other apps and try again.", LongRoutes.refusedSentence(190_353_429))
        assertEquals("Long routes need the major roads between here and there. Get them in Offline maps.", LongRoutes.ROADS_MISSING_SENTENCE)
        assertEquals("Roads for long routes: Get (about 28 MB)", LongRoutes.offerLine(28L shl 20))
        val offered = RoadsLayer.Status(RoadsLayer.MISSING, offers = listOf(RoadsLayer.Offer("USA", "United States of America", 331, 33_100_000)))
        val missing = RouteResult.Failed(RouteFailure.ROADS_MISSING, "x")
        assertTrue(LongRoutes.offersGet(offered, missing))
        assertTrue(LongRoutes.offersGet(offered, RouteResult.Failed(RouteFailure.END_OFF_NETWORK, "x")), "a route that leaves the areas")
        assertFalse(LongRoutes.offersGet(offered, RouteResult.Failed(RouteFailure.NOT_CONNECTED, "x")))
        assertFalse(LongRoutes.offersGet(RoadsLayer.Status(RoadsLayer.HELD), missing), "nothing to get")
        assertFalse(LongRoutes.offersGet(offered, null))
    }

    @Test
    fun theCardOffersTryAgainFirst() {
        assertEquals(listOf("tryAgain", "cancel"), CardActions.of("failed", canTryCrow = false, tryAgain = true).map { it.id })
        assertEquals(listOf("cancel"), CardActions.of("failed", canTryCrow = false).map { it.id })
    }

    @Test
    fun theOverlayDashesBAndDotsTheStraightStretches() {
        val pts = (0..9).map { RoutePoint(46.0 + it * 0.01, -121.0) }
        val runs = RouteOverlay.runsOf(pts, listOf(
            LayerSpan(RouteLayer.DETAIL, 0, 2, 0.0), LayerSpan(RouteLayer.CONNECTOR, 2, 3, 0.0), LayerSpan(RouteLayer.ROADS, 3, 6, 0.0),
            LayerSpan(RouteLayer.EDGE, 6, 8, 0.0), LayerSpan(RouteLayer.DETAIL, 8, 9, 0.0),
        ))
        assertEquals(listOf("solid", "dashed", "dotted", "solid"), runs.map { it.first })
        assertEquals(listOf(3, 5, 3, 2), runs.map { it.second.size }, "the connector joins B's dashes; runs share their boundary points")
        assertEquals(pts, runs.flatMapIndexed { i, (_, r) -> if (i == 0) r else r.drop(1) })
        assertEquals(listOf("solid" to pts), RouteOverlay.runsOf(pts, emptyList()))
    }

    @Test
    fun onBOnlyAClassChangeAndTheArrivalAreSpoken() {
        fun ins(t: Maneuver, c: WayClass?) = Instruction(t, 1, 1000.0, 46.0, -121.0, wayClass = c)
        val motorway = ins(Maneuver.RIGHT, WayClass.MOTORWAY)
        val primary = ins(Maneuver.LEFT, WayClass.PRIMARY)
        assertFalse(NavSpeech.speaksOnRoads(ins(Maneuver.LEFT, WayClass.MOTORWAY), motorway, approximate = true), "a turn at a B junction")
        assertTrue(NavSpeech.speaksOnRoads(primary, motorway, approximate = true), "motorway to primary is announced")
        assertTrue(NavSpeech.speaksOnRoads(ins(Maneuver.ARRIVE, null), motorway, approximate = true))
        assertTrue(NavSpeech.speaksOnRoads(ins(Maneuver.LEFT, WayClass.MOTORWAY), motorway, approximate = false), "off B every direction")
    }

    @Test
    fun aJoinedRouteOutlivesTheProcessWithItsLayers() {
        val layers = listOf(span(RouteLayer.DETAIL, 0, 2), span(RouteLayer.ROADS, 2, n - 2), span(RouteLayer.DETAIL, n - 2, n - 1))
        val p = crow.copy(layers = layers)
        val r = assertNotNull(SessionRoute.decode(SessionRoute.encode(p, 46.7864 to -121.7366, 46.6021 to -120.5059, 1L)))
        assertEquals(layers.map { Triple(it.layer, it.first, it.last) }, r.plan.layers.map { Triple(it.layer, it.first, it.last) })
        for ((a, b) in layers.zip(r.plan.layers)) assertEquals(a.distanceM, b.distanceM, 1.0)
    }

    @Test
    fun aV0153SessionFileReadsAfterTheChange() {
        // `files/route-session.json` as v0.1.53 wrote it for a kept drive (version 1, its path version 2); every point detailed.
        val r = assertNotNull(SessionRoute.decode(V0153_SESSION))
        assertEquals(8, r.plan.route.points.size)
        assertTrue(r.plan.layers.isEmpty())
        assertEquals(io.github.jasondorjeshort.dystopo.routing.TravelMode.DRIVE, r.plan.mode)
        assertEquals(1234.0, r.plan.timeS)
        assertEquals(RoutePath.VERSION_TIMES, io.github.jasondorjeshort.dystopo.model.Base64Url.decode(PATH_V2)[0].toInt())
    }

    companion object {
        /** The path value of `RoutePathLayersTest.V0153_DRIVE` (shared), generated on origin/main at 7ffe6b3f. */
        const val PATH_V2 = "AgVkcml2ZQKQxpe-A__2-ogJ9983oPnDAQEBCJDGl74D__b6iAmZjBSHzQTYwAWUKMe0CJD7Cvxcn78GyMIUjH7n2Qa40x6geaePCuiuJcxxn7wH2N4t4GzX-Qv4mS2MqwHTCQ"
        const val V0153_SESSION = """{"version":1,"savedAt":1764800000000,"id":"5b0f6e2a-0000-4000-8000-000000000448","name":"Paradise to Ohanapecosh","description":null,"mode":"drive","path":"$PATH_V2","distanceM":15400.0,"ascentM":20.0,"descentM":515.0,"timeS":1234.0,"via":[["Stevens Canyon Road",15400.0]],"instructions":[],"start":[46.78578,-121.73552],"end":[46.74011,-121.575],"metric":"time"}"""
    }
}
