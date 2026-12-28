package io.github.jasondorjeshort.dystopo.app.areas

import io.github.jasondorjeshort.dystopo.areas.AreaOfInterest
import io.github.jasondorjeshort.dystopo.areas.AreaShape
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** T573a: what goes with a pass of the loop beside its blocks ([LoopJobs]). A box at Mount Rainier, public. */
internal class LoopJobsTest {
    private val told = ArrayList<String>()
    private var goOn: (() -> Unit)? = null
    private var owed = false
    private var breaks = false
    private var throwsAt: String? = null
    private fun throwing(where: String) { if (where == throwsAt) throw IllegalStateException("a fault at the $where") }

    /** Whether a job was at work each time the readout was told to look again. */
    private val looked = ArrayList<Boolean>()
    private var last: AreaDownload.Job? = null
    private var atContours: (AreaDownload.Job) -> Unit = {}

    private val jobs: LoopJobs = LoopJobs(LoopProgress({ throwing("count"); null }), object : LoopJobs.Around {
        override val source = "home"
        override fun begins(j: AreaDownload.Job) { last = j; told += "begins ${j.trigger}" }
        override fun renewed(r: Areas.Record, newElevation: Boolean, gone: Set<String>) { told += "renewed $newElevation $gone"; throwing("renewed") }
        override fun contours(j: AreaDownload.Job) {
            told += "contours ${j.state} ${j.running}"
            if (breaks) error("no elevation")
            atContours(j)
        }
        override fun over(j: AreaDownload.Job, r: Areas.Record?, end: Reconciler.Ended) { told += "over ${j.state} ${j.handedOn}"; throwing("over") }
        override fun lookAgain() { looked += last!!.running }
        override fun follow(id: String, done: Boolean, next: () -> Unit) { told += "follow $done"; if (owed) goOn = next else next() }
        override fun wake() { told += "wake" }
        override fun counted() { told += "counted" }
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
        assertTrue(j.running && j.auto)
        jobs.ended("a", rec(), end(Reconciler.Reason.NETWORK, left = 2))
        assertTrue(!j.running && j.handedOn)
        assertNull(jobs.job)
    }

    @Test
    fun aPassThatAsksNobodyShowsNothing() {
        val silent = Reconciler.Ended(Reconciler.Reason.DONE, null, 0, 0, 0, 0, 0, false, null, silent = true)
        assertEquals(listOf("counted"), pass(rec(), rec(), Reconciler.Cause.SILENT, silent), "but its area may have another size now")
        assertEquals(emptyList(), pass(rec(), null, Reconciler.Cause.SILENT, silent), "the area went")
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

    /** T583a: the map's tiles and the views go by the job at work ([AreaDownload.at]): one that never ends keeps them waiting until the next pass. */
    @Test
    fun whateverThrowsAtTheEndTheJobIsOver() {
        for (where in listOf("count", "renewed", "over")) {
            looked.clear()
            jobs.began(rec(), Reconciler.Cause.TAP)
            val j = jobs.job!!
            throwsAt = where
            assertEquals("a fault at the $where", assertFailsWith<IllegalStateException> { jobs.ended("a", rec(mapOf("home" to mapOf("osm" to "v2", "dem" to "d1"))), end()) }.message)
            throwsAt = null
            assertFalse(j.running, where)
            assertTrue(j.handedOn, where)
            assertNull(jobs.job, where)
            assertEquals(listOf(false), looked, where)
            assertEquals("follow true", pass(rec(), rec()).last(), "$where: the next pass is as any")
        }
    }

    /** T583a: the readout keeps what it found at a point for a while; a pass that is over may have brought it finer ground. */
    @Test
    fun theReadoutLooksAgainOnceAPassIsOver() {
        for (reason in listOf(Reconciler.Reason.DONE, Reconciler.Reason.PAUSED, Reconciler.Reason.CANCELLED)) {
            looked.clear()
            jobs.began(rec(), Reconciler.Cause.TAP)
            assertEquals(emptyList(), looked, "$reason: not while it runs")
            jobs.ended("a", rec(), end(reason, left = if (reason == Reconciler.Reason.DONE) 0 else 3))
            assertEquals(listOf(false), looked, "$reason: once, after the job")
        }
    }
}
