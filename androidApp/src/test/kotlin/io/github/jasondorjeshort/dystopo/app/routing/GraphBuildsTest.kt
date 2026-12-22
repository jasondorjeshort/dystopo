package io.github.jasondorjeshort.dystopo.app.routing

import io.github.jasondorjeshort.dystopo.app.areas.Areas
import io.github.jasondorjeshort.dystopo.areas.AreaOfInterest
import io.github.jasondorjeshort.dystopo.areas.AreaPoint
import io.github.jasondorjeshort.dystopo.areas.AreaShape
import io.github.jasondorjeshort.dystopo.routing.RouteFailure
import io.github.jasondorjeshort.dystopo.routing.RouteResult
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * T559 (issue #39; ADR 0071): which pack graphs the notified build stage owes ([GraphBuilds.packOwes]), the routes waiting for a
 * network ([GraphBuilds.whenReady]), and a plan's own selection ([RoutePlanner.Planned]), never the last one made.
 */
class GraphBuildsTest {
    private fun owes(file: String?, status: String? = null, busy: Boolean = false, building: Boolean = false, held: Boolean = false) =
        GraphBuilds.packOwes(file, status, busy, building, held)

    @Test
    fun anOpeningOwesAPackGraphThatIsThereButNotCurrent() {
        assertEquals("format", owes("format"), "an upgrade changed the graph version")
        assertEquals("stale", owes("stale"), "the pack changed under its graph")
        assertNull(owes(null), "a current graph")
        assertNull(owes("missing"), "a pack never routed on builds on its first use, not at an opening (T149)")
    }

    @Test
    fun aCancelOrARefusalHoldsAPackGraph() {
        assertNull(owes("format", held = true))
        assertNull(owes("stale", held = true))
    }

    @Test
    fun aBuildAUseBeganIsOwedSoTheNotifiedStageAdoptsIt() {
        assertEquals("missing", owes("missing", "building", busy = true, building = true))
        assertEquals("format", owes("format", "paused", busy = true, building = true))
        assertEquals("missing", owes("missing", "queued", busy = true, held = true), "a route asked again after a Cancel")
        assertEquals("requested", owes(null, "building", busy = true, building = true), "a rebuild of a current graph")
        assertNull(owes(null, "loading", busy = true), "a current graph being opened is no build")
    }

    @Test
    fun aStateThisProcessEndedIsNotBuiltTwice() {
        for (s in listOf("ready", "refused", "error", "cancelled")) assertNull(owes("format", s), s)
    }

    @Test
    fun aPacksIdIsToldFromAnAreas() {
        assertEquals("pack:default", GraphBuilds.packId("default"))
        assertEquals("default", GraphBuilds.packOf(GraphBuilds.packId("default")))
        assertNull(GraphBuilds.packOf("a77d1067270fd6927"))
    }

    @Test
    fun aWaitingRouteRunsOnceWhenItsNetworkIsReady() {
        val ran = ArrayList<String>()
        GraphBuilds.whenReady("pack:t1", { false }) { ran += "first" }
        GraphBuilds.whenReady("pack:t1", { false }) { ran += "latest" }
        GraphBuilds.whenReady("t2", { false }) { ran += "other" }
        assertEquals(emptyList(), ran)
        GraphBuilds.fire("pack:t1")
        GraphBuilds.fire("pack:t1")
        assertEquals(listOf("latest"), ran, "the latest route's, once")
        GraphBuilds.whenReady("pack:t1", { true }) { ran += "at once" }
        assertEquals(listOf("latest", "at once"), ran, "a network that became ready before the wait was set")
        GraphBuilds.fire("t2")
        assertEquals("other", ran.last())
    }

    private val area = Areas.Record(
        id = "a0001", name = "Paradise", area = AreaOfInterest(AreaShape.Corridor(listOf(AreaPoint(46.7859, -121.7356)), 5000.0), 8, 14, "Paradise"),
        createdAt = 1L, state = "done", source = "sources", tiles = 100, bytes = 100_000L, downloadMs = 5_000L, versions = emptyMap(),
    )
    private val failed = RouteResult.Failed(RouteFailure.NOT_CONNECTED, "no path")
    private fun end(layer: String, why: String? = null) = AreaRouting.End(46.7864, -121.7366, layer, area.takeIf { layer != "pack" }, why = why)

    @Test
    fun aPlanSaysWhichNetworkStillBuildsFromItsOwnSelection() {
        val building = AreaRouting.Selection(listOf(end("disc", "building"), end("disc", "building")), emptyList())
        val later = AreaRouting.Selection(listOf(end("pack")), emptyList()) // a track's fit, the avoided-road check
        val plan = RoutePlanner.Planned(failed, building)
        assertNull(RoutePlanner.Planned(failed, later).areaBuilding)
        assertEquals("a0001", plan.areaBuilding?.id, "a selection made after this plan's changes nothing")
        assertNull(RoutePlanner.Planned(failed, AreaRouting.Selection(listOf(end("disc", "refused")), emptyList())).areaBuilding)
        assertNull(plan.packBuilding)
        val pack = RoutePlanner.State("default", File("a.pmtiles"), null, File("a-graph.idx"), 0L, 0L, doubleArrayOf(0.0, 0.0, 1.0, 1.0))
        assertEquals("pack:default", RoutePlanner.Planned(failed, null, pack).packBuilding)
    }

    @Test
    fun theCardNeverReadsTheLastSelectionMade() {
        val src = listOf("src/main/kotlin", "androidApp/src/main/kotlin").map { File(it, "io/github/jasondorjeshort/dystopo/app/routing/RouteSession.kt") }.first { it.isFile }.readLines()
        assertFalse(src.any { "AreaRouting.last" in it && "//" !in it }, "RouteSession reads its plan's own selection ([RoutePlanner.Planned])")
        assertTrue(src.any { "RoutePlanner.planned(" in it })
    }
}
