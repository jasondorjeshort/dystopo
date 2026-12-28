package io.github.jasondorjeshort.dystopo.app.routing

import io.github.jasondorjeshort.dystopo.app.areas.Areas
import io.github.jasondorjeshort.dystopo.areas.AreaOfInterest
import io.github.jasondorjeshort.dystopo.areas.AreaPoint
import io.github.jasondorjeshort.dystopo.areas.AreaShape
import io.github.jasondorjeshort.dystopo.routing.Crow
import io.github.jasondorjeshort.dystopo.routing.RouteFailure
import io.github.jasondorjeshort.dystopo.routing.RouteResult
import io.github.jasondorjeshort.dystopo.routing.TravelMode
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * T559 (issue #39; ADR 0071): which pack graphs the notified build stage owes ([GraphBuilds.packOwes]), the routes waiting for a
 * network ([GraphBuilds.whenEnded]) and what the card does with it ([ReplanWait]), and a plan's own selection ([RoutePlanner.Planned]), never the last one made.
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
    fun aWaitingRouteHearsTheEndOnceHoweverItComes() {
        val ran = ArrayList<String>()
        GraphBuilds.whenEnded("pack:t1", { null }) { ran += "first $it" }
        GraphBuilds.whenEnded("pack:t1", { null }) { ran += "latest $it" }
        GraphBuilds.whenEnded("t2", { null }) { ran += "other $it" }
        assertEquals(emptyList(), ran)
        GraphBuilds.ended("pack:t1", GraphBuilds.End.READY)
        GraphBuilds.ended("pack:t1", GraphBuilds.End.READY)
        assertEquals(listOf("latest READY"), ran, "the latest route's, once")
        GraphBuilds.whenEnded("pack:t1", { GraphBuilds.End.READY }) { ran += "at once" }
        assertEquals(listOf("latest READY", "at once"), ran, "a build that ended before the wait was set")
        GraphBuilds.ended("t2", GraphBuilds.End.REFUSED)
        assertEquals("other REFUSED", ran.last(), "an end without a graph is heard too")
    }

    @Test
    fun aRouteWaitsForTheDownloadUnderIt() {
        val id = GraphBuilds.downloadId("a0001")
        assertTrue(GraphBuilds.isDownload(id))
        assertFalse(GraphBuilds.isDownload("a0001") || GraphBuilds.isDownload(RouteAsk.ID))
        assertNull(GraphBuilds.downloadEnd(id, running = "a0001"))
        assertEquals(GraphBuilds.End.READY, GraphBuilds.downloadEnd(id, running = null), "it ended before the wait was set")
        assertEquals(GraphBuilds.End.READY, GraphBuilds.downloadEnd(id, running = "a0002"), "another's turn")
        val then = ReplanWait(id, "Your route", a1, b1, TravelMode.HIKE, "Route", "r1", "line", blocks = setOf(Square(1, 2))).on(RouteAsk.ID, "Your route")
        assertEquals(RouteAsk.ID to "r1", then.id to then.planId)
        assertEquals(ReplanStep.RUN, then.step(card()))
        assertTrue(then.ownsLine("line"))
    }

    @Test
    fun aBuildsEndIsReadFromItsStatus() {
        for (s in listOf("queued", "loading", "measuring", "downloading", "waiting", "building", "paused")) assertNull(GraphBuilds.endOf(s), s)
        assertEquals(
            listOf(GraphBuilds.End.READY, GraphBuilds.End.REFUSED, GraphBuilds.End.CANCELLED, GraphBuilds.End.FAILED, GraphBuilds.End.GONE),
            listOf("ready", "refused", "cancelled", "error", null).map { GraphBuilds.endOf(it) },
        )
    }

    // ---- What the card does with a build that ended ----

    private val a1 = RouteOrigin.End(46.7864, -121.7366)
    private val b1 = RouteOrigin.End(46.8021, -121.7290)
    private val shown = ReplanWait("a0001", "Rainier", a1, b1, TravelMode.HIKE, "Route", "r1", "line")
    private val failedCard = ReplanWait("a0001", "Rainier", a1, b1, TravelMode.HIKE, "Route", null, "line")
    private fun card(phase: String = "route", from: RouteOrigin.End? = a1, to: RouteOrigin.End? = b1, mode: TravelMode = TravelMode.HIKE, plan: String? = "r1", taken: String? = null, busy: Boolean = false) =
        CardNow(phase, from, to, mode, plan, taken, busy)

    @Test
    fun aReplanChangesNothingWhileNavigatingAndRunsOnceThatIsOver() {
        assertEquals(ReplanStep.RUN, shown.step(card()))
        assertEquals(ReplanStep.HOLD, shown.step(card(busy = true)))
        assertEquals(ReplanStep.HOLD, failedCard.step(card(phase = "failed", plan = null, busy = true)), "a track is followed beside a failed card")
        assertEquals(ReplanStep.RUN, failedCard.step(card(phase = "failed", plan = null)))
    }

    @Test
    fun aRouteTheUserChangedSavedOrClearedIsLeftAlone() {
        val gone = linkedMapOf(
            "cleared" to card(phase = "idle", from = null, to = null, plan = null),
            "reversed" to card(from = b1, to = a1, plan = "r2"),
            "another end, equal coordinates" to card(to = b1.copy()),
            "another mode" to card(mode = TravelMode.BIKE, plan = "r3"),
            "planned again" to card(plan = "r4"),
            "planning" to card(phase = "planning", plan = null),
            "picking a start" to card(phase = "pickStart", from = null, plan = null),
            "saved or exported" to card(taken = "r1"),
        )
        for ((what, c) in gone) assertEquals(ReplanStep.DROP, shown.step(c), what)
        assertEquals(ReplanStep.DROP, shown.step(card(taken = "r1", busy = true)), "saved, then navigated")
        assertEquals(ReplanStep.RUN, shown.step(card(taken = "r0")), "another route was saved before")
        assertEquals(ReplanStep.DROP, failedCard.step(card()), "a route is shown now")
    }

    /** T578b: a better route comes while its blocks are built: not under a user who has changed the ends or the mode since, nor one who follows it. */
    @Test
    fun aBetterRouteIsNotPutUnderTheUser() {
        val w = ReplanWait(RouteAsk.ID, ROUTE_ASK_NAME, a1, b1, TravelMode.DRIVE, "Route", "r1", WAY_PREPARING, standing = 1, course = RouteSteps.Course(3))
        assertTrue(w.plansAgain(GraphBuilds.End.READY, 2))
        assertEquals(ReplanStep.RUN, w.step(card(mode = TravelMode.DRIVE)))
        for (c in listOf(card(to = b1.copy(), mode = TravelMode.DRIVE), card(from = null, mode = TravelMode.DRIVE), card(plan = "r2"))) assertEquals(ReplanStep.DROP, w.step(c))
        assertEquals(ReplanStep.HOLD, w.step(card(mode = TravelMode.DRIVE, busy = true)), "the one followed stays, and is planned again once that is over")
        assertEquals(3, w.on("a0001", "Rainier").course.rounds, "the rounds are the route's, whatever it waits for")
        assertEquals(WAY_UNBUILT, foundLine(changed = false, preparing = false, pack = null, area = null, unbuilt = true), "after the last round")
    }

    @Test
    fun theCardsLinesSayWhatBecameOfABuild() {
        val end = GraphBuilds.End.entries.filter { it != GraphBuilds.End.READY && it != GraphBuilds.End.GONE }
        for (e in end) {
            assertEquals("Routes in Rainier were not built; this route does without them", buildEndedLine("Rainier", e, found = true))
            assertFalse("still" in buildEndedLine("Rainier", e, found = false), "$e")
        }
        assertEquals(end.size, end.map { buildEndedLine("Rainier", it, found = false) }.toSet().size, "each end its own line")
        assertEquals("Routes in Rainier are still being built; this route is planned again once they are", packBuildingLine("Rainier"))
    }

    /** T578c: the pieces that came between two plans change nothing of what is known of the route; other tiles and settings do. */
    @Test
    fun whatWasFoundOutOfARouteHoldsOnItsOwnGround() {
        val tiles = Any()
        fun stands(tiles: Any, generation: Long = 1, pieces: Long = 0, snapM: Int = 300) = listOf(RoutePieces.Seen(tiles, generation, pieces), pieces, emptyMap<Square, Any>(), null, null, emptyMap<String, Any>(), "", snapM, "time", "normal", "metric", null)
        val course = RouteSteps.Course(3, 1_000.0, RouteSteps.Last(emptySet(), true))
        val w = ReplanWait(RouteAsk.ID, ROUTE_ASK_NAME, a1, b1, TravelMode.BIKE, "Route", "r1", WAY_PREPARING, standing = stands(tiles), course = course)
        assertSame(course, w.courseOn(stands(tiles, pieces = 9)))
        assertSame(course, w.on("a0001", "Rainier").course)
        for ((what, now) in listOf("a map more" to stands(Any()), "tiles that came" to stands(tiles, generation = 2), "a setting" to stands(tiles, snapM = 500), "not known" to null))
            assertEquals(Triple(3, null, null), w.courseOn(now).let { Triple(it.rounds, it.cost, it.last) }, what)
    }

    /** T578c: each state of the card has its own words: preparing, planning, planning again, right. */
    @Test
    fun theCardTellsPreparingFromPlanning() {
        fun says(phase: String, message: String?, asked: Pair<Int, Int>? = null, building: String? = null, again: Boolean = false, awaits: Boolean = false) = cardSays(phase, message, asked, building, again, awaits).let { it.heading to it.line }
        assertEquals("Route: planning" to "Planning the route...", says("planning", PLANNING_ROUTE))
        assertEquals("Route: preparing" to "Preparing routes: 3 of 14 pieces", says("planning", PLANNING_ROUTE, 3 to 14))
        assertEquals("Route: preparing" to "Building routes for Rainier: 1 of 4", says("planning", PLANNING_ROUTE, building = "Building routes for Rainier: 1 of 4"))
        // The drive that said "0 of 14 pieces" for 76 s with all of them there, under "No route".
        val waits = stillPreparingLine(0, 14)
        assertEquals("Route: preparing" to stillPreparingLine(5, 14), says("failed", waits, 5 to 14, awaits = true), "the count goes on")
        assertEquals("Route: planning" to "Planning the route...", says("failed", waits, again = true, awaits = true))
        assertEquals("Route: preparing" to waits, says("failed", waits, awaits = true), "between the two")
        assertEquals("Route: preparing" to AREA_BUILDING, says("failed", AREA_BUILDING, awaits = true))
        // What the card waits for heads it, not the words of its line.
        assertEquals("Route: preparing" to "Other words", says("failed", "Other words", awaits = true))
        assertEquals("No route" to AREA_BUILDING, says("failed", AREA_BUILDING), "nothing waits for it any more")
        assertEquals("No route" to askEndedLine(GraphBuilds.End.CANCELLED, found = false), says("failed", askEndedLine(GraphBuilds.End.CANCELLED, found = false)))
        assertEquals("No route" to "No trail near the start", says("failed", "No trail near the start", 1 to 2), "another reason, and another route's pieces")
        assertEquals("Route not planned" to MEMORY_SHORT, says("failed", MEMORY_SHORT), "T578d: there may well be a route")
        // A route stands: its own name heads the card.
        assertEquals(null to WAY_PREPARING, says("route", WAY_PREPARING, 1 to 2))
        assertEquals(null to "Planning again...", says("route", WAY_PREPARING, again = true))
        assertEquals(null to WAY_PREPARING, says("route", WAY_PREPARING, 1 to 2, again = true))
        assertEquals(null to null, says("route", null))
    }

    @Test
    fun aRoutesOwnPiecesHaveTheirLines() {
        assertEquals("Preparing routes: 3 of 12 pieces", preparingLine(3, 12))
        assertEquals("Preparing routes: 12 of 12 pieces", preparingLine(13, 12))
        assertEquals("Preparing routes: 0 of 2 pieces; this route is planned once they are ready", stillPreparingLine(0, 2))
        val end = GraphBuilds.End.entries.filter { it != GraphBuilds.End.READY && it != GraphBuilds.End.GONE }
        assertEquals(1, end.map { askEndedLine(it, found = true) }.toSet().size)
        assertEquals(end.size, end.map { askEndedLine(it, found = false) }.toSet().size, "each end its own line")
        assertEquals("Map updated since this was built", MAP_UPDATED)
    }

    @Test
    fun onlyAMapsFirstBuildIsItsFirstUse() {
        assertEquals("Building the trail network 25% (first use of this map)", trailNetworkLine(1, 4, first = true))
        assertEquals("Building the trail network 25%", trailNetworkLine(1, 4, first = false))
        assertEquals("Building the trail network", trailNetworkLine(0, 0, first = false))
    }

    @Test
    fun aBuildsEndReplacesOnlyTheLineThatNamedIt() {
        assertTrue(shown.ownsLine("line"))
        assertFalse(shown.ownsLine("Saved to routes"), "the card says something else now")
        val other = ReplanWait("a0001", "Rainier", a1, b1, TravelMode.HIKE, "Route", null, "No trail near the start", blamed = false)
        assertFalse(other.ownsLine("No trail near the start"), "a true reason stays when a build elsewhere is cancelled")
    }

    @Test
    fun onlyAFailureForWantOfTheNetworkIsBlamedOnItsBuild() {
        fun cause(r: RouteFailure, vararg ends: Int) = RoutePlanner.buildIsCause(r, ends.toSet())
        assertTrue(cause(RouteFailure.START_OFF_NETWORK, 0))
        assertFalse(cause(RouteFailure.START_OFF_NETWORK, 1), "the start is on a whole network, and off it")
        assertTrue(cause(RouteFailure.END_OFF_NETWORK, 1))
        assertTrue(cause(RouteFailure.NOT_CONNECTED, 1))
        assertFalse(cause(RouteFailure.NOT_CONNECTED), "both ends on ready networks")
        for (r in listOf(RouteFailure.DRIVE_UNSUPPORTED, RouteFailure.SEARCH_LIMIT, RouteFailure.ROADS_MISSING)) assertFalse(cause(r, 0, 1), r.name)
    }

    @Test
    fun aBuildOfAPackThatLeftKeepsNoFile() {
        assertTrue(RoutePlanner.keepsBuild(cancelled = false, inUse = true, archiveThere = true))
        assertFalse(RoutePlanner.keepsBuild(cancelled = true, inUse = true, archiveThere = true))
        assertFalse(RoutePlanner.keepsBuild(cancelled = false, inUse = false, archiveThere = true), "switched off")
        assertFalse(RoutePlanner.keepsBuild(cancelled = false, inUse = true, archiveThere = false), "deleted")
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

    /** An end in an area whose build is over ("ready"), its block without a piece: the user cancelled it, its tiles cannot be read, or the heap guard refused it. */
    private fun onDiscs(result: RouteResult = failed): RoutePlanner.Planned {
        val (layer, why) = AreaRouting.endLayer(ready = false, status = "ready")
        return RoutePlanner.Planned(result, AreaRouting.Selection(listOf(end(layer, why), end(layer, why)), emptyList()))
    }

    @Test
    fun anEndWithoutAPieceInAReadyAreaWaitsForNoBuild() {
        val p = onDiscs()
        assertEquals("disc", p.selection!!.ends[0].layer, "it still routes near the end")
        assertNull(p.areaBuilding, "nothing is being built there")
        assertFalse(p.selection!!.building)
        val line = foundLine(p.changed, p.ask != null, p.packName, p.areaBuilding?.name, p.unbuilt)
        assertEquals(WAY_UNBUILT, line, "not that its routes are still being built")
    }

    /** The server's own network has every road: a block the phone has no piece of, on the way, beside an end or under one, takes nothing from its route. */
    @Test
    fun aRouteTheServerPlannedDoesWithoutNothing() {
        val route = RouteResult.Found(Crow.plan(46.7864, -121.7366, 46.8021, -121.7290, null))
        fun line(remote: Boolean, holes: Boolean = false, beside: Boolean = false, selection: AreaRouting.Selection? = null) =
            RoutePlanner.Planned(route, selection, unbuilt = holes, beside = beside, remote = remote).let { foundLine(it.changed, it.ask != null, it.packName, it.areaBuilding?.name, it.unbuilt) }
        val discs = onDiscs().selection
        for (remote in listOf(false, true)) {
            val want = if (remote) null else WAY_UNBUILT
            assertEquals(want, line(remote, holes = true), "a hole on the way, by the server: $remote")
            assertEquals(want, line(remote, beside = true), "a block beside an end, by the server: $remote")
            assertEquals(want, line(remote, selection = discs), "an end on a disc, by the server: $remote")
        }
    }

    @Test
    fun aRouteWithoutAPieceAtItsEndIsPlannedOnce() {
        var plans = 0
        fun plan() { // as RouteSession: the plan, then the wait for the build its answer names, over already
            plans++
            onDiscs().areaBuilding?.let { a -> GraphBuilds.whenEnded(a.id, { GraphBuilds.End.READY }) { if (plans < 50) plan() } }
        }
        plan()
        assertEquals(1, plans, "planned again and again while nothing changed")
    }

    @Test
    fun aBuildThatBroughtNothingPlansNoRouteAgain() {
        fun wait(standing: Any?) = ReplanWait("a0001", "Rainier", a1, b1, TravelMode.HIKE, "Route", "r1", "line", standing = standing)
        val had = listOf("tiles 7", 3L, mapOf(Square(1, 2) to "unread"))
        for (how in listOf(GraphBuilds.End.READY, GraphBuilds.End.GONE)) {
            assertFalse(wait(had).plansAgain(how, had.toList()), "$how: the same tiles, pieces and faults")
            assertTrue(wait(had).plansAgain(how, listOf("tiles 7", 4L, had[2])), "$how: a piece came")
            assertTrue(wait(had).plansAgain(how, listOf("tiles 8", 3L, had[2])), "$how: a tile changed, or a map went")
            assertTrue(wait(had + "metres").plansAgain(how, had + "miles"), "$how: a setting changed")
            assertTrue(wait(null).plansAgain(how, had), "$how: not known what it was planned on")
            assertFalse(wait(null).plansAgain(how, null), "$how: not known then nor now: nothing says that a piece came")
        }
        for (how in listOf(GraphBuilds.End.CANCELLED, GraphBuilds.End.REFUSED, GraphBuilds.End.FAILED)) assertFalse(wait(null).plansAgain(how, had), "$how: said, not planned")
        assertEquals(had, wait(had).on(RouteAsk.ID, "Your route").standing, "the pieces a download changed are measured against the route's own plan")
    }

    /** The card and the app's clock: [now] is the card, [pieces] what a plan is made on; a plan may find that navigation began while it ran. */
    private inner class Phone(var now: CardNow, var pieces: Any?, val whilePlanning: Phone.() -> Unit = {}) : Settling.On {
        val settling = Settling(this)
        val did = ArrayList<String>()
        val said = ArrayList<String?>()
        var again: (() -> Unit)? = null
        override fun step(w: ReplanWait) = w.step(now)
        override fun standing() = pieces
        override fun later(again: () -> Unit) { this.again = again }
        override fun replan(w: ReplanWait, how: GraphBuilds.End) {
            did += "plan"
            whilePlanning()
            if (w.step(now) == ReplanStep.RUN) did += "shown" else settling.settle(w, how)
        }
        override fun downloaded(w: ReplanWait, how: GraphBuilds.End) { did += "downloaded" }
        override fun say(w: ReplanWait, how: GraphBuilds.End, text: String?) { said += text }
        override fun did(w: ReplanWait, how: GraphBuilds.End, what: String) { did += what }
        fun tick() { val a = again; again = null; a?.invoke() }
    }

    private fun waiting(planId: String? = "r1", line: String = WAY_PREPARING, standing: Any? = 1, course: RouteSteps.Course = RouteSteps.Course(1)) = ReplanWait(RouteAsk.ID, ROUTE_ASK_NAME, a1, b1, TravelMode.HIKE, "Route", planId, line, standing = standing, course = course)

    /** T573b: a route that a running download's ground was missing for is planned again when that ends, once, and not where nothing came. */
    @Test
    fun aRouteIsPlannedAgainWhenTheDownloadOnItsWayEnds() {
        fun wait(brings: Boolean) = ReplanWait(GraphBuilds.downloadId("a0001"), ROUTE_ASK_NAME, a1, b1, TravelMode.HIKE, "Route", null, "No route", blamed = false, standing = 1, brings = brings)
        fun did(brings: Boolean, now: Any?) = Phone(card(phase = "failed", plan = null), pieces = now).also { it.settling.settle(wait(brings), GraphBuilds.End.READY) }.did
        assertEquals(listOf("plan", "shown"), did(brings = true, now = 2))
        assertEquals(listOf("downloaded"), did(brings = true, now = 1))
        assertEquals(listOf("downloaded"), did(brings = false, now = 2))
    }

    @Test
    fun aRouteIsNotReplacedUntilNavigationHasEnded() {
        val p = Phone(card(busy = true), pieces = 2)
        p.settling.settle(waiting(), GraphBuilds.End.READY)
        repeat(3) { p.tick() }
        assertEquals(List(4) { "held" }, p.did, "looked at again and again, and nothing planned")
        assertEquals(emptyList(), p.said, "nor the line changed")
        p.now = card()
        p.tick()
        assertEquals(listOf("plan", "shown"), p.did.drop(4))
        assertNull(p.again)
        // It began while the route was planned: that plan is not shown, and made anew afterwards.
        val q = Phone(card(), pieces = 2) { if (did.count { it == "plan" } == 1) now = card(busy = true) }
        q.settling.settle(waiting(), GraphBuilds.End.READY)
        assertEquals(listOf("plan", "held"), q.did)
        q.now = card()
        q.tick()
        assertEquals(listOf("plan", "held", "plan", "shown"), q.did)
        // Another route by the time it ends.
        val r = Phone(card(busy = true), pieces = 2)
        r.settling.settle(waiting(), GraphBuilds.End.READY)
        r.now = card(plan = "r2")
        r.tick()
        assertEquals(listOf("held", "dropped"), r.did)
        assertNull(r.again)
    }

    @Test
    fun aBuildThatBroughtNothingIsSaidOnce() {
        for (known in listOf<Any?>(1, null)) for (how in listOf(GraphBuilds.End.READY, GraphBuilds.End.GONE)) {
            val p = Phone(card(), pieces = known)
            p.settling.settle(waiting(standing = known), how)
            assertEquals(listOf("same") to listOf<String?>(WAY_UNBUILT), p.did to p.said, "$how, planned on $known")
            assertNull(p.again)
            val f = Phone(card(phase = "failed", plan = null), pieces = known)
            f.settling.settle(waiting(planId = null, line = stillPreparingLine(0, 2), standing = known), how)
            assertEquals(listOf("same") to listOf<String?>("Routes here could not be prepared"), f.did to f.said)
        }
        val updated = Phone(card(), pieces = 1)
        updated.settling.settle(waiting(line = MAP_UPDATED), GraphBuilds.End.READY)
        assertEquals(listOf("same") to emptyList<String?>(), updated.did to updated.said, "what has changed still has")
        val cancelled = Phone(card(), pieces = 2)
        cancelled.settling.settle(waiting(), GraphBuilds.End.CANCELLED)
        assertEquals(listOf("said") to listOf<String?>(WAY_UNBUILT), cancelled.did to cancelled.said)
    }

    /** T614: a build refused the memory is said, not planned again, and the line says what to do: the drive only where a drive is an answer. */
    @Test
    fun aRouteRefusedTheMemorySaysWhatToDo() {
        val foot = "Plan between closer points, or plan it as a drive on the major roads"
        val area = "Routes in Rainier need more memory than this phone has free"
        val ask = "Preparing routes needs more memory than this phone has free"
        fun said(id: String, name: String, mode: TravelMode, failed: RouteFailure?): String? {
            val p = Phone(card(phase = "failed", plan = null, mode = mode), pieces = 1)
            p.settling.settle(ReplanWait(id, name, a1, b1, mode, "Route", null, AREA_BUILDING, standing = 1, failed = failed), GraphBuilds.End.REFUSED)
            assertEquals(listOf("said"), p.did, "said, not planned")
            return p.said.single()
        }
        for (mode in listOf(TravelMode.HIKE, TravelMode.BIKE)) {
            assertEquals("$area. $foot", said("a0001", "Rainier", mode, RouteFailure.NOT_CONNECTED), "$mode")
            assertEquals("$ask. $foot", said(RouteAsk.ID, ROUTE_ASK_NAME, mode, RouteFailure.NOT_CONNECTED), "$mode")
        }
        assertEquals("$area. Plan between closer points", said("a0001", "Rainier", TravelMode.DRIVE, RouteFailure.NOT_CONNECTED), "it is a drive")
        assertEquals("$ask. Plan between closer points", said(RouteAsk.ID, ROUTE_ASK_NAME, TravelMode.DRIVE, RouteFailure.NOT_CONNECTED))
        // No network at an end: a drive from there has none either, and closer points do not help.
        for (mode in listOf(TravelMode.HIKE, TravelMode.BIKE, TravelMode.DRIVE)) for (failed in listOf(null, RouteFailure.START_OFF_NETWORK)) {
            assertEquals("$area; try again in a minute", said(GraphBuilds.packId("Rainier"), "Rainier", mode, failed), "$mode, $failed")
            assertEquals("$ask; try again in a minute", said(RouteAsk.ID, ROUTE_ASK_NAME, mode, failed), "$mode, $failed")
        }
        assertEquals("$ask; try again in a minute", noPiecesLine(null, GraphBuilds.End.REFUSED))
        assertEquals(RouteFailure.NOT_CONNECTED, ReplanWait("a0001", "Rainier", a1, b1, TravelMode.HIKE, "Route", null, "line", failed = RouteFailure.NOT_CONNECTED).on(RouteAsk.ID, ROUTE_ASK_NAME).failed)
        // A route that stands does without them, whatever the reason.
        val stands = Phone(card(), pieces = 1)
        stands.settling.settle(waiting(), GraphBuilds.End.REFUSED)
        assertEquals(listOf<String?>(WAY_UNBUILT), stands.said)
    }

    /** T578c: Cancel in a last round of more pieces than a plan waits for, 90 of 120 of them there: the route stands, the next plan of the user's has them. */
    @Test
    fun aCancelBehindTheRoutePlansNothing() {
        val round = RouteSteps.Last(List(120) { Square(400 + it, 700) }.toSet(), whole = true)
        val was = card()
        val p = Phone(was, pieces = 91)
        p.settling.settle(waiting(course = RouteSteps.Course(3, null, round)), GraphBuilds.End.CANCELLED)
        assertEquals(listOf("said"), p.did, "no plan, so nothing is asked for either")
        assertEquals(listOf<String?>("Part of the map was not prepared; this route does without it"), p.said)
        assertNull(p.again)
        assertSame(was, p.now)
    }

    @Test
    fun aRouteWhoseNextPlanFailsKeepsItsLine() {
        assertEquals(WAY_UNBUILT, keptLine(WAY_PREPARING))
        assertEquals(WAY_UNBUILT, keptLine(packBuildingLine("Rainier")))
        assertEquals(MAP_UPDATED, keptLine(MAP_UPDATED))
        assertNull(keptLine(null))
        for (line in listOf(WAY_PREPARING, MAP_UPDATED, null)) assertEquals("Not enough free memory to look for a better route", keptLine(line, short = true), "T578d: it was prepared, and the memory was short")
    }

    @Test
    fun whatARouteWasPlannedOnIsReadBeforeThePlan() { // a piece that comes while the plan runs is then a change, and the route is planned again
        val src = listOf("src/main/kotlin", "androidApp/src/main/kotlin").map { File(it, "io/github/jasondorjeshort/dystopo/app/routing/RouteSession.kt") }.first { it.isFile }.readText()
        val read = src.indexOf("val standing = runCatching { RoutePlanner.standing() }")
        assertTrue(read in 0 until src.indexOf("val a = worded("), "read at $read")
    }

    @Test
    fun aMissingPieceAtAnEndSaysWhy() {
        assertEquals(GraphBuilds.End.CANCELLED, RoutePlanner.endedWithout(cancelled = true, status = "cancelled", refused = false))
        assertEquals(GraphBuilds.End.CANCELLED, RoutePlanner.endedWithout(cancelled = true, status = null, refused = false), "looked at again in the same plan, which asks for nothing more")
        assertEquals(GraphBuilds.End.REFUSED, RoutePlanner.endedWithout(cancelled = false, status = null, refused = true))
        assertEquals(GraphBuilds.End.FAILED, RoutePlanner.endedWithout(cancelled = false, status = "ready", refused = false), "ready but for a block that cannot be read")
        assertEquals(GraphBuilds.End.FAILED, RoutePlanner.endedWithout(cancelled = false, status = null, refused = false), "left out: it failed a while ago")
    }

    @Test
    fun theCardNeverReadsTheLastSelectionMade() {
        val src = listOf("src/main/kotlin", "androidApp/src/main/kotlin").map { File(it, "io/github/jasondorjeshort/dystopo/app/routing/RouteSession.kt") }.first { it.isFile }.readLines()
        assertFalse(src.any { "AreaRouting.last" in it && "//" !in it }, "RouteSession reads its plan's own selection ([RoutePlanner.Planned])")
        assertTrue(src.any { "RoutePlanner.planned(" in it })
    }
}
