package io.github.jasondorjeshort.dystopo.app.areas

import io.github.jasondorjeshort.dystopo.app.areas.OfflineMapList as L
import io.github.jasondorjeshort.dystopo.areas.AreaManifest
import io.github.jasondorjeshort.dystopo.areas.AreaOfInterest
import io.github.jasondorjeshort.dystopo.areas.AreaPoint
import io.github.jasondorjeshort.dystopo.areas.AreaShape
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * T413 (the owner, 2026-12-01, on v0.1.48-alpha: "I still can't update the large low resolution map"): a large Less-detail area that
 * an earlier run of the whole area left stopped (v0.1.47's cap refusal of its Update, a Retry of it, a run cut short) is brought
 * current by T407's elevation-only path once its vector tiles are held, and its row reads Update available, Update queued, Updating,
 * Saved, never the stopped run's cap sentence. A record whose vector tiles are not held still meets the cap and says so.
 */
class ElevationBehindTest {
    private val ring = listOf(AreaPoint(46.25, -122.6), AreaPoint(46.25, -120.85), AreaPoint(47.65, -120.85), AreaPoint(47.65, -122.6))
    private val area = AreaOfInterest(AreaShape.Polygon(listOf(ring)), 8, 13, "Large less detail")
    private val cap = capRefusalLine(254_600, lessHelps = false)!!
    private val src = File("src/main/kotlin/io/github/jasondorjeshort/dystopo/app/areas/AreaDownload.kt").readText()

    /** The owner's record as v0.1.47 left it: refused by the cap, not resumed by itself. */
    private fun left(state: String) = Areas.Record(
        id = "a0001", name = "Large less detail", area = area, createdAt = 1L, state = state, source = "direct://sources",
        bytes = 27_800_000_000, estimateBytes = 42_000_000_000, error = cap, autoResume = AutoResume(stopped = AutoResume.STOP_CAP),
    )

    private val other = Areas.Record(id = "a0002", name = "Paradise", area = area.withZooms(8, 14), createdAt = 2L, state = "done", source = "direct://sources")

    private fun row(i: L.Inputs) = L.rows(i).first { it.recordId == "a0001" }

    @Test
    fun anAreaWhoseVectorTilesAreHeldUpdatesItsElevationAloneWhateverStateARunLeft() {
        for (state in listOf("partial", "failed", "cancelled", "downloading", "refused")) {
            assertFalse(elevationOnlyUpdate(state, listOf("dem"), updating = false), "$state, vector tiles not known: the whole area")
            assertTrue(elevationOnlyUpdate(state, listOf("dem"), updating = false, vectorHeld = true), "$state, vector tiles held: the elevation alone")
        }
        assertFalse(elevationOnlyUpdate("partial", listOf("dem", "osm"), updating = false, vectorHeld = true), "older vector tiles: the whole area")
        assertFalse(elevationOnlyUpdate("partial", emptyList(), updating = false, vectorHeld = true), "current: a Retry is the whole area's")
        assertFalse(elevationOnlyUpdate("partial", null, updating = false, vectorHeld = true), "not known")
        assertTrue(elevationOnlyUpdate("done", listOf("dem"), updating = false), "T407's case unchanged")
    }

    @Test
    fun vectorTilesCountAsHeldFromNinetyNinePercent() {
        fun cov(have: Long, tiles: Long) = mapOf("routes" to mapOf(AreaManifest.ROUTE_DEM to mapOf("have" to 10L, "tiles" to 254_600L), AreaManifest.ROUTE_OSM to mapOf("have" to have, "tiles" to tiles)))
        assertEquals(true, vectorHeld(cov(254_600, 254_600)), "the owner's \"100% on this phone\"")
        assertEquals(true, vectorHeld(cov(252_054, 254_600)), "tiles the source has none of (at sea) are never cached")
        assertEquals(false, vectorHeld(cov(252_053, 254_600)))
        assertEquals(false, vectorHeld(cov(0, 254_600)), "a whole download that stopped early")
        assertNull(vectorHeld(mapOf("share" to null, "why" to "indexing")), "the cache's index being built: not known")
        assertNull(vectorHeld(cov(0, 0)), "no vector tile in the manifest")
        assertNull(vectorHeld(mapOf("routes" to mapOf(AreaManifest.ROUTE_DEM to mapOf("have" to 1L, "tiles" to 1L)))))
    }

    @Test
    fun startDecidesByTheSameRuleAndWaitsForTheIndexOffTheMainThread() {
        val start = src.substring(src.indexOf("fun start(area: AreaOfInterest"), src.indexOf("private class Refused"))
        assertTrue("old != null && elevationOnly(old, wait = true)" in start, "an Update, a Retry, a queued start and the resume check all take it")
        val rule = src.substring(src.indexOf("fun elevationOnly(r: Areas.Record"), src.indexOf("// end T413"))
        assertTrue("cache.awaitReady(" in rule && "!onMainThread()" in rule)
        assertTrue("r.raise != null" in rule, "a raise of detail keeps its own manifest")
        // the stopped run's cursor (over the whole area's manifest) is not taken over the elevation's
        assertTrue("val from = cursor?.takeIf { saved != null && planned === saved }" in start)
        // the list's set comes from the same rule, over the coverage the poll already counted
        val screen = File("src/main/kotlin/io/github/jasondorjeshort/dystopo/app/areas/AreasScreen.kt").readText()
        assertTrue("AreaDownload.elevationOnly(r, counted[r.id], older = older[r.id])" in screen)
    }

    @Test
    fun theOwnersRowReadsUpdateAvailableThenQueuedThenUpdatingThenSaved() {
        val older = mapOf("a0001" to false)
        val behind = setOf("a0001")
        // before (v0.1.48): "Download stopped" with the cap's sentence and Retry; a queued Retry read "Waiting" over the same sentence
        val stoppedBefore = row(L.Inputs(records = listOf(left("partial"), other), older = older))
        assertEquals(L.STOPPED, stoppedBefore.state)
        assertTrue(cap in stoppedBefore.detail)
        // now: Update available, the older note, Update; no stale cap sentence, no Dismiss
        val now = row(L.Inputs(records = listOf(left("partial"), other), older = older, elevationBehind = behind))
        assertEquals(L.UPDATE_AVAILABLE, now.state)
        assertTrue(cap !in now.detail, "the cap does not apply to the elevation alone")
        assertTrue(OLDER_NOTE in now.detail)
        assertTrue(L.UPDATE in now.actions && L.RETRY !in now.actions && L.DISMISS !in now.actions)
        // queued behind another download
        val queuedIn = L.Inputs(records = listOf(left("partial"), other), older = older, elevationBehind = behind, areaJob = L.AreaJob("a0002", true, 10.0, isNew = false), areaQueued = setOf("a0001"))
        val queued = row(queuedIn)
        assertEquals(L.UPDATE_QUEUED, queued.state)
        assertTrue(cap !in queued.detail)
        assertEquals(listOf(L.SHOW_ON_MAP, L.REMOVE), queued.actions)
        assertTrue(L.REMOVE_STOPS_ONLY in queued.detail)
        // running: start wrote the record anew (state downloading, no error)
        val running = row(L.Inputs(records = listOf(left("partial").copy(state = "downloading", error = null, autoResume = AutoResume()), other), older = older, elevationBehind = behind, areaJob = L.AreaJob("a0001", true, 3.2, isNew = false)))
        assertEquals("Updating 3%", running.state)
        // done: the versions recorded, so no longer older
        assertEquals(L.SAVED, row(L.Inputs(records = listOf(left("partial").copy(state = "done", error = null, autoResume = null), other))).state)
        // the same from a done record (v0.1.47's refused Update left it done with the sentence)
        val done = row(L.Inputs(records = listOf(left("done"), other), older = older, elevationBehind = behind))
        assertEquals(L.UPDATE_AVAILABLE, done.state)
        assertTrue(cap !in done.detail)
    }

    @Test
    fun anUpdateTappedNeverEndsUnseen() {
        // The owner on v0.1.49 (a small Full-detail area, done, older in dem, in the budget): Update did nothing. Its elevation
        // alone (z8-15) passed the pinned budget, start threw BudgetRefused, and the row's tap only logged it.
        val queue = src.substring(src.indexOf("fun startOrQueue(r: Areas.Record)"), src.indexOf("fun unqueue("))
        assertTrue("catch (e: IllegalStateException)" in queue, "a refusal at the tap is written on the row")
        assertTrue("refusedStart(r.id, e)" in queue)
        val refused = src.substring(src.indexOf("private fun refusedStart("), src.indexOf("fun unqueue("))
        assertTrue("if (e is BudgetRefused) Areas.update(id) { it.copy(error = e.message, autoResume = (it.autoResume ?: AutoResume()).copy(stopped = AutoResume.STOP_REFUSED" in refused, "a budget refusal replaces a stale cap stop")
        assertTrue("else if (e !is CapRefused) Areas.update(id) { it.copy(error = e.message" in refused)
        val start = src.substring(src.indexOf("fun start(area: AreaOfInterest"), src.indexOf("private class Refused"))
        assertTrue("if (demOnly) elevationBudgetLine(area, service.cache.pinnedBytes, m.bytes, replacedElevation(old!!)" in start, "start counts the net change")
        assertTrue("if (j.demOnly) elevationBudgetLine(j.area, OnlineService.get(app).cache.pinnedBytes, m.bytes, Areas.get(j.id)?.let(::replacedElevation)" in src, "and so does the run's own check")
    }

    @Test
    fun anElevationUpdateCountsTheNetChangeAgainstTheBudget() {
        // The owner's choice, 2026-12-01: what the area grows by (the new elevation less the elevation it replaces)
        val full = AreaOfInterest(AreaShape.Polygon(listOf(ring)), 8, 15, "x")
        val gb = 1L shl 30
        val mb = 1L shl 20
        assertEquals(600 * mb, elevationNetBytes(1900 * mb, 1300 * mb))
        assertEquals(0L, elevationNetBytes(1 * gb, 2 * gb), "never below 0")
        // gross 1.9 GB over a 2 GB budget with 1 GB in use is refused; net 600 MB fits
        assertNull(elevationBudgetLine(full, gb, 1900 * mb, 1300 * mb, 2048), "the net change fits: it starts")
        assertTrue(budgetError(gb, 1900 * mb, 0L, 2048) != null, "the gross figure would have been refused")
        assertNull(elevationBudgetLine(full, 3 * gb, gb, 2 * gb, 2048), "an area that does not grow is never refused")
        assertEquals(
            "Updating this area's elevation adds about 600 MB; 1.6 GB of your 2 GB offline budget is in use. Choose less detail, or raise the budget in Settings › Storage.",
            elevationBudgetLine(full, 1_717_986_918, 1900 * mb, 1300 * mb, 2048),
        )
        assertTrue(elevationBudgetLine(area, 2 * gb, 2 * gb, gb, 2048)!!.endsWith(" offline budget is in use. Raise the budget in Settings › Storage."), "a Less-detail area: less detail would not cut its elevation")
        // the row then reads Update available with the reason beside it (aRealRefusalStillSaysWhy's last case)
    }

    @Test
    fun aRealRefusalStillSaysWhy() {
        val older = mapOf("a0001" to false)
        // vector tiles not held: the whole area's download, which the cap refuses; its row keeps the sentence and Retry
        val notHeld = row(L.Inputs(records = listOf(left("partial"), other), older = older))
        assertEquals(L.STOPPED, notHeld.state)
        assertTrue(cap in notHeld.detail && L.RETRY in notHeld.actions)
        // queued: a past refusal is not repeated while the start waits (it says why again only if refused at its turn)
        val waiting = row(L.Inputs(records = listOf(left("partial"), other), older = older, areaJob = L.AreaJob("a0002", true, 10.0), areaQueued = setOf("a0001")))
        assertEquals(L.WAITING, waiting.state)
        assertTrue(cap !in waiting.detail)
        // a done area behind in its elevation whose elevation update the budget refused keeps that reason beside Update
        val budget = "The pinned budget is full."
        val refused = row(L.Inputs(records = listOf(left("done").copy(error = budget, autoResume = null), other), older = older, elevationBehind = setOf("a0001")))
        assertEquals(L.UPDATE_AVAILABLE, refused.state)
        assertTrue(budget in refused.detail)
        // the verifier's note: a partial or failed area behind in its elevation shows a refusal of its Update too
        for (state in listOf("partial", "failed")) {
            val r = left(state).copy(error = budget, autoResume = AutoResume(stopped = AutoResume.STOP_REFUSED, budgetMb = 2048))
            val row = row(L.Inputs(records = listOf(r, other), older = older, elevationBehind = setOf("a0001")))
            assertEquals(L.UPDATE_AVAILABLE, row.state)
            assertTrue(budget in row.detail, state)
            assertFalse(L.pastRunStop(r))
        }
        // while an earlier whole-area run's own stop stays hidden
        for (line in listOf(RESUME_INTERRUPTED, RESUME_STALLED, RESUME_PAUSED, RESUME_STOPPED, CAP_STOPPED, failedTilesLine(3), failedTilesLine(1))) {
            val r = left("partial").copy(error = line, autoResume = AutoResume())
            assertTrue(L.pastRunStop(r), line)
            assertTrue(line !in row(L.Inputs(records = listOf(r, other), older = older, elevationBehind = setOf("a0001"))).detail, line)
        }
        assertTrue(L.pastRunStop(left("partial")), "the cap's refusal")
    }
}
