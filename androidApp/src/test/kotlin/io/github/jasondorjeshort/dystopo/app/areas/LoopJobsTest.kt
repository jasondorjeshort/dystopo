package io.github.jasondorjeshort.dystopo.app.areas

import io.github.jasondorjeshort.dystopo.areas.AreaOfInterest
import io.github.jasondorjeshort.dystopo.areas.AreaShape
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** T573a: what goes with a pass of the loop beside its blocks ([LoopJobs]). A box at Mount Rainier, public. */
internal class LoopJobsTest {
    private val told = ArrayList<String>()
    private var goOn: (() -> Unit)? = null
    private var owed = false
    private var breaks = false
    private var atContours: (AreaDownload.Job) -> Unit = {}

    private val jobs: LoopJobs = LoopJobs(LoopProgress({ null }), object : LoopJobs.Around {
        override val source = "home"
        override fun begins(j: AreaDownload.Job) { told += "begins ${j.trigger}" }
        override fun renewed(r: Areas.Record, newElevation: Boolean, gone: Set<String>) { told += "renewed $newElevation $gone" }
        override fun contours(j: AreaDownload.Job) {
            told += "contours ${j.state} ${j.running}"
            if (breaks) error("no elevation")
            atContours(j)
        }
        override fun over(j: AreaDownload.Job, r: Areas.Record?, end: Reconciler.Ended) { told += "over ${j.state} ${j.handedOn}" }
        override fun follow(id: String, done: Boolean, next: () -> Unit) { told += "follow $done"; if (owed) goOn = next else next() }
        override fun wake() { told += "wake" }
    })

    private val old = mapOf("home" to mapOf("osm" to "v1", "dem" to "d1"))
    private fun rec(versions: Map<String, Map<String, String>> = old) =
        Areas.Record("a", "Rainier", AreaOfInterest(AreaShape.Box(-121.80, 46.83, -121.72, 46.88), 8, 14), 5L, state = "done", versions = versions)

    private fun end(reason: Reconciler.Reason = Reconciler.Reason.DONE, left: Int = 0) = Reconciler.Ended(reason, null, left, 0, 1, 0, 0, false, null)

    private fun pass(before: Areas.Record, after: Areas.Record?, cause: Reconciler.Cause = Reconciler.Cause.TAP, end: Reconciler.Ended = end()): List<String> {
        told.clear()
        jobs.began(before, cause)
        jobs.ended("a", after, end)
        return told.toList()
    }

    @Test
    fun aJobIsThereForThePassAndEndsAfterAllIsWritten() {
        assertEquals(listOf("begins ${AreaDownload.TRIGGER_USER}", "over done false", "follow true"), pass(rec(), rec()))
        assertEquals("begins ${AreaDownload.TRIGGER_REFRESH}", pass(rec(), rec(), Reconciler.Cause.REFRESH).first())
        jobs.began(rec(), Reconciler.Cause.REFRESH)
        val j = jobs.job!!
        assertTrue(j.running && j.auto != null)
        jobs.ended("a", rec(), end(Reconciler.Reason.NETWORK, left = 2))
        assertTrue(!j.running && j.handedOn)
        assertNull(jobs.job)
    }

    @Test
    fun aPassThatAsksNobodyShowsNothing() {
        assertEquals(emptyList(), pass(rec(), rec(), Reconciler.Cause.SILENT))
        assertNull(jobs.job)
    }

    /** Contour lines and shades made from the elevation before are not the new map's. */
    @Test
    fun aRefreshDropsWhatWasMadeFromTheOldElevation() {
        fun renewed(before: Map<String, Map<String, String>>, after: Map<String, Map<String, String>>, end: Reconciler.Ended = end()) = pass(rec(before), rec(after), end = end).filter { it.startsWith("renewed") }
        assertEquals(listOf("renewed true []"), renewed(old, mapOf("home" to mapOf("osm" to "v1", "dem" to "d2"))))
        assertEquals(listOf("renewed false []"), renewed(old, mapOf("home" to mapOf("osm" to "v2", "dem" to "d1"))))
        assertEquals(listOf("renewed false [home]"), renewed(old, mapOf("away" to mapOf("osm" to "v1", "dem" to "d1"))))
        assertEquals(emptyList(), renewed(old, old))
        assertEquals(emptyList(), renewed(emptyMap(), old), "a new area")
        assertEquals(emptyList(), renewed(old, mapOf("home" to mapOf("dem" to "d2")), end(left = 1)), "not whole yet")
    }

    @Test
    fun contoursAreMadeOnceAtTheEnd() {
        val r = rec().copy(contours = true)
        assertEquals(emptyList(), pass(r, r, end = end(Reconciler.Reason.PAUSED, left = 3)).filter { "contours" in it })
        assertEquals(listOf("contours contours true", "over done false"), pass(r, r).filter { "contours" in it || "over" in it })
        assertEquals(emptyList(), pass(rec(), rec()).filter { "contours" in it }, "nobody asked for them")
        breaks = true
        assertEquals(listOf("over done false", "follow true"), pass(r, r).takeLast(2), "the area is there without them")
    }

    @Test
    fun aCancelEndsTheMakingOfContours() {
        val r = rec().copy(contours = true)
        atContours = { j ->
            jobs.stop("b")
            assertFalse(j.cancelled, "another area's")
            jobs.stop("a")
            assertTrue(j.cancelled)
        }
        assertEquals("over done false", pass(r, r).first { it.startsWith("over") }, "its tiles are all there")
    }

    /** One work at a time: the routes of an area are built before the next one is fetched. */
    @Test
    fun theNextAreaWaitsForTheRoutes() {
        pass(rec(), rec())
        assertEquals(null to false, jobs.building to ("wake" in told), "nothing is owed: the loop goes on by itself")
        owed = true
        pass(rec(), rec())
        assertEquals("a" to false, jobs.building to ("wake" in told))
        goOn!!()
        assertEquals(null to true, jobs.building to ("wake" in told))
        told.clear()
        goOn!!()
        assertEquals(emptyList(), told, "said twice")
    }

    @Test
    fun anAreaThatWentEndsItsJob() {
        assertEquals("over cancelled false", pass(rec(), null, end = end(Reconciler.Reason.GONE, left = 3)).first { it.startsWith("over") })
        assertEquals("follow false", told.last())
    }
}
