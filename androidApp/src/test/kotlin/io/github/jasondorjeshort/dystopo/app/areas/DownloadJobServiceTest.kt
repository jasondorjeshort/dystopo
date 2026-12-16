package io.github.jasondorjeshort.dystopo.app.areas

import android.app.job.JobScheduler
import io.github.jasondorjeshort.dystopo.areas.AreaOfInterest
import io.github.jasondorjeshort.dystopo.areas.AreaPoint
import io.github.jasondorjeshort.dystopo.areas.AreaShape
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * T508 (ADR 0046's amendment): the user-initiated job's pure pieces. The one-runner decision at a download's start (below API 34
 * the chain; a job running here takes it; on screen a new job; off the screen the chain), the fallback on `RESULT_FAILURE`, the
 * job's end, the ids against WorkManager's range, the row's words, and the build-only run that would only skip (the count dip).
 */
class DownloadJobServiceTest {
    private val disc = AreaOfInterest(AreaShape.Corridor(listOf(AreaPoint(46.7859, -121.7356)), 5000.0), 8, 15, "Paradise")
    private val now = 1_000_000_000L

    private fun partial(auto: AutoResume? = null) =
        Areas.Record(id = "a", name = "a", area = disc, createdAt = 1L, state = "partial", source = "sources", autoResume = auto)

    @Test
    fun oneRunnerAtAStart() {
        // below API 34 the chain, whatever else holds
        for (screen in listOf(true, false)) for (here in listOf(true, false)) assertEquals(HandOverWay.CHAIN, handOverWay(33, screen, here))
        // a job running in this process takes the start (its watch picks up the next download), on screen or off it
        assertEquals(HandOverWay.JOIN, handOverWay(34, onScreen = true, jobRunningHere = true))
        assertEquals(HandOverWay.JOIN, handOverWay(35, onScreen = false, jobRunningHere = true))
        // on screen a new job; off the screen the chain (the platform refuses a job scheduled from the background)
        assertEquals(HandOverWay.JOB, handOverWay(34, onScreen = true, jobRunningHere = false))
        assertEquals(HandOverWay.JOB, handOverWay(35, onScreen = true, jobRunningHere = false))
        assertEquals(HandOverWay.CHAIN, handOverWay(35, onScreen = false, jobRunningHere = false))
    }

    @Test
    fun aRefusedScheduleFallsBackToTheChain() {
        assertTrue(scheduled(JobScheduler.RESULT_SUCCESS))
        assertFalse(scheduled(JobScheduler.RESULT_FAILURE))
    }

    @Test
    fun theJobsEnd() {
        assertEquals(JobEnd.DONE, jobEnd(null, watched = 0))
        assertEquals(JobEnd.DONE, jobEnd(null, watched = 2))
        // a record left to resume after a run that watched a download: the system's retry, still under a notification
        assertEquals(JobEnd.RETRY, jobEnd(30_000L, watched = 1))
        // one the run could not start at all: the chain's step, not a notification posted again and again for nothing
        assertEquals(JobEnd.CHAIN, jobEnd(600_000L, watched = 0))
    }

    @Test
    fun theJobsIdIsOutsideWorkManagersRange() {
        assertTrue(DownloadJobService.JOB_ID > DownloadJobService.WORK_MANAGER_MAX_ID)
        // WorkManager's Configuration.Builder wants a range at least 1000 wide; it starts at 0 as its default does
        assertTrue(DownloadJobService.WORK_MANAGER_MAX_ID - 0 >= 1000)
        assertEquals(DownloadJobService.NOTIFICATION_ID, 156, "the download's notification id: the job and the chain's run share it")
    }

    @Test
    fun theRowSaysByItselfOnlyWhenItGoesOnWithTheAppClosed() {
        assertTrue(continuesByItself(35, jobHeld = true))
        assertFalse(continuesByItself(35, jobHeld = false))
        assertFalse(continuesByItself(31, jobHeld = false))
        assertTrue(continuesByItself(30, jobHeld = false), "below API 31 the chain's run is not refused the foreground")
        assertEquals("Continues by itself", resumeLine(partial(), now, byItself = true))
        assertEquals("Continues by itself in about 2 min", resumeLine(partial(AutoResume(nextAt = now + 90_000)), now, byItself = true))
        assertEquals(RESUME_WHILE_OPEN, resumeLine(partial(), now, byItself = false))
        assertEquals("Continues while Dystopo is open", RESUME_WHILE_OPEN)
        assertEquals("Continues in about 2 min while Dystopo is open", resumeLine(partial(AutoResume(nextAt = now + 90_000)), now, byItself = false))
        assertNull(resumeLine(partial(AutoResume(stopped = AutoResume.STOP_FAILURES)), now, byItself = false))
    }

    @Test
    fun theJobsTriggerSkipsTheBackoffsWait() {
        assertTrue(ResumeCheck.TRIGGER_JOB in ResumeCheck.SKIP_WAIT)
        assertFalse(graphTrigger(listOf(ResumeCheck.TRIGGER_JOB), appOnScreen = false), "a start without a screen asks no build")
    }

    @Test
    fun aBuildOnlyRunThatWouldOnlySkipPostsNothing() {
        assertTrue(builtElsewhere("a", buildingId = "a", busy = true))
        assertFalse(builtElsewhere("a", buildingId = "a", busy = false))
        assertFalse(builtElsewhere("a", buildingId = "b", busy = true))
        assertFalse(builtElsewhere("a", buildingId = null, busy = false))
    }
}
