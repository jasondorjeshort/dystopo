package io.github.jasondorjeshort.dystopo.app.routing

import io.github.jasondorjeshort.dystopo.app.nav.NavSpeech
import io.github.jasondorjeshort.dystopo.model.RoutePath
import io.github.jasondorjeshort.dystopo.model.RoutePoint
import io.github.jasondorjeshort.dystopo.model.UuidGenerator
import io.github.jasondorjeshort.dystopo.render.ContourUnits
import io.github.jasondorjeshort.dystopo.render.UnitFormat
import io.github.jasondorjeshort.dystopo.routing.Crow
import io.github.jasondorjeshort.dystopo.routing.FallbackRouter
import io.github.jasondorjeshort.dystopo.routing.Instruction
import io.github.jasondorjeshort.dystopo.routing.JoinedRouter
import io.github.jasondorjeshort.dystopo.routing.LayerSpan
import io.github.jasondorjeshort.dystopo.routing.Maneuver
import io.github.jasondorjeshort.dystopo.routing.MetGaps
import io.github.jasondorjeshort.dystopo.routing.RoadsLayer
import io.github.jasondorjeshort.dystopo.routing.RouteFailure
import io.github.jasondorjeshort.dystopo.routing.RouteLayer
import io.github.jasondorjeshort.dystopo.routing.RouteResult
import io.github.jasondorjeshort.dystopo.routing.Router
import io.github.jasondorjeshort.dystopo.routing.TravelMode
import io.github.jasondorjeshort.dystopo.routing.WayClass
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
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

    // ---- T465: the owner's report on v0.1.54 (a route across the country, about 20 s, then the end-disc line) ----

    /** Grand Canyon Village, inside a large area kept as tiles (its box), and Paradise in a small one (public places). */
    private val canyon = 36.0544 to -112.1401
    private val paradise = 46.7864 to -121.7366
    private val canyonMap = "area:canyon"
    private val paradiseMap = "area:paradise"

    private fun footAcross(mode: TravelMode, ends: List<Pair<Double, Double>>, keys: List<String?>, units: ContourUnits, meet: Boolean = false) = LongRoutes.footAcross(mode, ends, keys, units) { meet }

    @Test
    fun aHikeBetweenMapsApartIsRefusedBeforeAnyBuildAndNamesTheDrive() {
        // v0.1.54 planned this hike (a new route opens on foot, T263): the large area's graph measured and refused, a disc built,
        // the small area's graph built, then NOT_CONNECTED and the end-disc line. Now the decision needs only the two maps.
        val ends = listOf(canyon, paradise)
        val f = assertNotNull(footAcross(TravelMode.HIKE, ends, listOf(canyonMap, paradiseMap), ContourUnits.METERS))
        assertEquals(RouteFailure.NOT_CONNECTED, f.reason)
        assertEquals(LongRoutes.DRIVE_ONLY_REASON, f.details["reason"])
        val km = UnitFormat.distance(io.github.jasondorjeshort.dystopo.gpx.TrackStats.distanceM(canyon.first, canyon.second, paradise.first, paradise.second), ContourUnits.METERS)
        assertEquals("Walks, hikes and bike routes stay on one downloaded map, and these ends are on two maps $km apart. Plan it as a drive to cross between them on the major roads.", f.message)
        assertNotNull(footAcross(TravelMode.BIKE, ends, listOf(canyonMap, paradiseMap), ContourUnits.METERS))
        // The end on no map (before the small area was downloaded).
        val none = assertNotNull(footAcross(TravelMode.HIKE, ends, listOf(canyonMap, null), ContourUnits.METERS))
        assertEquals("Walks, hikes and bike routes stay on one downloaded map, and the end is on none, $km from the start. Plan it as a drive to reach it on the major roads.", none.message)
        // A drive and a line are planned as before; so are two ends on one map, maps that touch, an end just past its map's edge.
        assertNull(footAcross(TravelMode.DRIVE, ends, listOf(canyonMap, paradiseMap), ContourUnits.METERS))
        assertNull(footAcross(TravelMode.CROW, ends, listOf(canyonMap, null), ContourUnits.METERS))
        assertNull(footAcross(TravelMode.HIKE, listOf(canyon, 36.10 to -112.0), listOf(canyonMap, canyonMap), ContourUnits.METERS))
        // T578b: whether the ground held leads from one to the other, over a third map too, not whether two boxes are near.
        assertNull(footAcross(TravelMode.HIKE, listOf(canyon, 36.10 to -111.80), listOf(canyonMap, "area:beside"), ContourUnits.METERS, meet = true))
        assertNull(footAcross(TravelMode.HIKE, listOf(canyon, 36.204 to -112.0), listOf(canyonMap, LongRoutes.BESIDE), ContourUnits.METERS, meet = true), "400 m past the edge")
        assertNotNull(footAcross(TravelMode.HIKE, ends, listOf(LongRoutes.BESIDE, LongRoutes.BESIDE), ContourUnits.METERS), "each beside another map")
        assertNull(footAcross(TravelMode.HIKE, listOf(canyon, paradise), listOf(null, null), ContourUnits.METERS), "no map at all: the planner says so")
    }

    @Test
    fun twoEndsAreJoinedByTheirPiecesNotByTheirMapsBoxes() {
        fun joins(a: String?, b: String?, of: String?, and: String?, connected: Boolean, near: Boolean = false) = LongRoutes.joins(listOf(a, b), listOf(of, and), connected) { near }
        val a = LongRoutes.PIECES_KEY + "11/1/1"; val b = LongRoutes.PIECES_KEY + "11/9/1"
        assertEquals(LongRoutes.Join.ONE, joins(a, b, "pack:one", "pack:one", connected = true))
        assertEquals(LongRoutes.Join.AREA, joins(a, b, "area:a1", "area:a1", connected = true))
        assertEquals(LongRoutes.Join.BESIDE, joins(a, b, "pack:one", "area:a3", connected = true), "over a third map between them, far apart as they are")
        assertEquals(LongRoutes.Join.APART, joins(a, b, "area:a1", "area:a1", connected = false), "a hole in one area")
        assertEquals(LongRoutes.Join.APART, joins(a, b, "pack:one", "pack:two", connected = false, near = true), "their boxes meet, their pieces do not")
        // What routes on no pieces goes by its box, as before.
        assertEquals(LongRoutes.Join.ONE, joins("disc:d", "disc:d", "area:a1", "area:a1", connected = false))
        assertEquals(LongRoutes.Join.AREA, joins("area:a1", "area:a1", "area:a1", "area:a1", connected = false))
        assertEquals(LongRoutes.Join.BESIDE, joins(a, "disc:d", "pack:one", "area:a1", connected = false, near = true))
        assertEquals(LongRoutes.Join.APART, joins("disc:c", "disc:d", "area:a1", "area:a2", connected = false))
        assertEquals(LongRoutes.Join.APART, joins(a, null, "pack:one", null, connected = true))
    }

    @Test
    fun aDriveBetweenMapsApartKeepsTheAccountOfWhatItsSearchMet() {
        val met = MetGaps()
        val maps = listOf("pieces:300/700", "pieces:310/700").map { LongRoutes.EndMap(it, doubleArrayOf(0.0, 0.0, 1.0, 1.0)) { null } }
        for (connected in listOf(false, true)) {
            val r = LongRoutes.of(JoinedRouter(emptyList(), null), listOf(0.5 to 0.5, 0.5 to 0.6), maps, listOf("area:a", "area:b"), connected, 0L, met)
            assertSame(met, assertIs<LongRoutes.Joined>(r).met)
        }
    }

    @Test
    fun theFailureCardOffersPlanAsADrive() {
        val f = footAcross(TravelMode.HIKE, listOf(canyon, paradise), listOf(canyonMap, paradiseMap), ContourUnits.METERS)
        assertTrue(LongRoutes.offersDrive(TravelMode.HIKE, f))
        val apart = RouteResult.Failed(RouteFailure.NOT_CONNECTED, DISCS_APART, mapOf("reason" to AreaRouting.DISCS_APART_REASON))
        assertTrue(LongRoutes.offersDrive(TravelMode.BIKE, apart))
        assertFalse(LongRoutes.offersDrive(TravelMode.DRIVE, apart))
        assertFalse(LongRoutes.offersDrive(TravelMode.HIKE, RouteResult.Failed(RouteFailure.NOT_CONNECTED, "x")))
        assertFalse(LongRoutes.offersDrive(TravelMode.HIKE, null))
        assertEquals(listOf("planAsDrive", "tryCrow", "cancel"), CardActions.of("failed", canTryCrow = true, asDrive = true).map { it.id })
        assertEquals("Plan as a drive", CardActions.PLAN_AS_DRIVE.label)
        assertEquals(listOf("tryCrow", "cancel"), CardActions.of("failed", canTryCrow = true).map { it.id })
    }

    /** T614: the card's line names the drive once the memory was refused, and its action is there with it. */
    @Test
    fun aRouteRefusedTheMemoryOffersTheDrive() {
        fun ended(how: GraphBuilds.End, why: RouteFailure = RouteFailure.NOT_CONNECTED) = LongRoutes.notBuilt(RouteResult.Failed(why, AREA_BUILDING, mapOf("reason" to "area-building")), "line", how)
        val refused = ended(GraphBuilds.End.REFUSED)
        assertEquals(listOf("line", "area-not-built", "refused"), listOf(refused.message, refused.details["reason"], refused.details["ended"]))
        for (mode in listOf(TravelMode.HIKE, TravelMode.BIKE)) assertTrue(LongRoutes.offersDrive(mode, refused), "$mode")
        assertFalse(LongRoutes.offersDrive(TravelMode.DRIVE, refused))
        assertFalse(LongRoutes.offersDrive(TravelMode.HIKE, ended(GraphBuilds.End.CANCELLED)), "planned again, it is built")
        assertFalse(LongRoutes.offersDrive(TravelMode.HIKE, ended(GraphBuilds.End.REFUSED, RouteFailure.START_OFF_NETWORK)), "the line names no drive")
    }

    @Test
    fun noRouteFailureAdvisesASmallerArea() {
        // The owner: "how would download a smaller area help with routing across the country?"
        val lines = listOf(
            DISCS_APART, GRAPH_TOO_LARGE, io.github.jasondorjeshort.dystopo.app.areas.OfflineMapList.HOLDS_TILES_NEAR_ENDS,
            LongRoutes.footAcrossSentence(null, 1_200_000.0, ContourUnits.METERS), LongRoutes.footAcrossSentence("end", 600_000.0, ContourUnits.FEET),
            LongRoutes.noMapSentence(false, 3_200.0, ContourUnits.METERS), DISC_TOO_DENSE, LongRoutes.ROADS_MISSING_SENTENCE, MEMORY_SHORT, MEMORY_KEPT,
        )
        for (l in lines) assertFalse("smaller area" in l, l)
        assertEquals("This area is too large to route across on this phone on foot or by bike; routes work near each end. Plan between closer points, or plan it as a drive on the major roads", DISCS_APART)
        assertEquals("This map's route network needs more memory than this phone has free; close other apps and try again in a minute", GRAPH_TOO_LARGE)
        assertEquals("With place search; routes plan in full detail near their ends, and drives cross it on the major roads", io.github.jasondorjeshort.dystopo.app.areas.OfflineMapList.HOLDS_TILES_NEAR_ENDS)
    }

    /** T578d: a plan that ran out of memory on the phone is the server's to make, where one is set; else it is a failed one. */
    @Test
    fun aServerIsAskedAfterAPlanThatRanOutOfMemory() {
        class Answers(private val asked: () -> RouteResult) : Router {
            var times = 0
            override fun route(fromLat: Double, fromLon: Double, toLat: Double, toLon: Double, mode: TravelMode, maxSnapM: Double, name: String, ids: UuidGenerator): RouteResult { times++; return asked() }
            override fun nearest(lat: Double, lon: Double, maxDistanceM: Double) = null
        }
        var freed = 0
        val phone = LongRoutes.Held(Answers { throw OutOfMemoryError("a test's") }) { freed++ }
        fun ask(r: Router) = r.route(46.8, -121.7, 48.7, -113.8, TravelMode.DRIVE, 500.0, "Route", UuidGenerator())
        val alone = ask(phone) as RouteResult.Failed
        assertTrue(LongRoutes.short(alone))
        assertEquals(MEMORY_SHORT, alone.message)
        val server = Answers { RouteResult.Failed(RouteFailure.NOT_CONNECTED, "none") }
        assertEquals(alone, ask(FallbackRouter(phone, server) { _, _ -> true }))
        assertEquals(1 to 2, server.times to freed)
    }

    @Test
    fun anAreaGraphThatCanNeverFitIsRefusedWithoutWaiting() {
        // The emulator's heap (576 MiB): 72 MiB reserve; an estimate over the rest can never be admitted, whatever is freed.
        val heap = 576L shl 20
        assertTrue(AreaRouting.cannotFit(505L shl 20, heap))
        assertFalse(AreaRouting.cannotFit(504L shl 20, heap))
        assertFalse(AreaRouting.cannotFit(95_239_422, heap), "the Grand Canyon area's graph fits a free heap")
        assertTrue(AreaRouting.cannotFit(100L shl 20, 96L shl 20), "a small heap's reserve is at least 24 MiB")
    }

    @Test
    fun anEndOnNoMapIsNamedOnTheCard() {
        // ADR 0073 as amended 2026-12-05 (T465): the end on no map joins B by a straight line, said so.
        val layers = listOf(span(RouteLayer.DETAIL, 0, 2), span(RouteLayer.CONNECTOR, 2, 3), span(RouteLayer.ROADS, 3, n - 3), span(RouteLayer.STRAIGHT, n - 3, n - 1))
        val join = io.github.jasondorjeshort.dystopo.routing.RouteJoin("Grand Canyon disc", io.github.jasondorjeshort.dystopo.routing.JoinedRouter.NO_MAP, emptyList(), 1, false, 1, 1, 1, false)
        val lines = LongRoutes.approximateLines(crow.copy(layers = layers, join = join), ContourUnits.METERS)
        assertEquals(2, lines.size)
        assertEquals("Detailed for the first ${km(layers[0].distanceM)}. In between, major roads from a coarse map: distance and time are approximate.", lines[0])
        assertEquals("No map is downloaded at the end; the ${km(layers[3].distanceM)} from it to the nearest major road is a straight line.", lines[1])
        // A restored route has no join report: the map's sentence, as before.
        assertTrue(LongRoutes.approximateLines(crow.copy(layers = layers), ContourUnits.METERS)[1].startsWith("The end is "))
    }

    companion object {
        /** The path value of `RoutePathLayersTest.V0153_DRIVE` (shared), generated on origin/main at 7ffe6b3f. */
        const val PATH_V2 = "AgVkcml2ZQKQxpe-A__2-ogJ9983oPnDAQEBCJDGl74D__b6iAmZjBSHzQTYwAWUKMe0CJD7Cvxcn78GyMIUjH7n2Qa40x6geaePCuiuJcxxn7wH2N4t4GzX-Qv4mS2MqwHTCQ"
        const val V0153_SESSION = """{"version":1,"savedAt":1764800000000,"id":"5b0f6e2a-0000-4000-8000-000000000448","name":"Paradise to Ohanapecosh","description":null,"mode":"drive","path":"$PATH_V2","distanceM":15400.0,"ascentM":20.0,"descentM":515.0,"timeS":1234.0,"via":[["Stevens Canyon Road",15400.0]],"instructions":[],"start":[46.78578,-121.73552],"end":[46.74011,-121.575],"metric":"time"}"""
    }
}
