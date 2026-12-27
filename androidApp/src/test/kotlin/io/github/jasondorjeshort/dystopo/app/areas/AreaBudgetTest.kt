package io.github.jasondorjeshort.dystopo.app.areas

import io.github.jasondorjeshort.dystopo.areas.AreaOfInterest
import io.github.jasondorjeshort.dystopo.areas.AreaShape
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** T91: the pinned budget check of an area download, and a trip corridor's default zooms by mode. */
class AreaBudgetTest {
    private val mb = 1024L * 1024L

    @Test
    fun aDownloadThatFitsTheBudgetStarts() {
        assertNull(budgetError(pinnedBytes = 500 * mb, estimateBytes = 400 * mb, alreadyBytes = 0, budgetMb = 1024))
    }

    @Test
    fun aDownloadOverTheBudgetIsRefusedWithTheNumbers() {
        val e = assertNotNull(budgetError(pinnedBytes = 900 * mb, estimateBytes = 200 * mb, alreadyBytes = 0, budgetMb = 1024))
        assertTrue("1100 MB" in e && "over its 1 GB" in e && "Settings › Storage" in e, e) // T115: the budget as the Storage screen's chips say it
    }

    @Test
    fun thePinnedBudgetGoesUpToTheCacheBudgetsTop() { // T115 (T112's follow-up): it stopped at 8 GB, below the Large preset
        val ok = io.github.jasondorjeshort.dystopo.app.SettingsRoutes.parse(mapOf("pinnedCacheMb" to "131072"))
        assertEquals(131072L, (ok as io.github.jasondorjeshort.dystopo.app.SettingsRoutes.Parsed.Ok).pinnedCacheMb)
        assertEquals(1024L * 1024, io.github.jasondorjeshort.dystopo.app.AppSettings.PINNED_CACHE_MB_RANGE.last)
        assertTrue(io.github.jasondorjeshort.dystopo.app.SettingsRoutes.parse(mapOf("pinnedCacheMb" to "2000000")) is io.github.jasondorjeshort.dystopo.app.SettingsRoutes.Parsed.Error)
        // The two caps stay where they were (the cache budget sets them; on their own they stop at 8 GB).
        assertTrue(io.github.jasondorjeshort.dystopo.app.SettingsRoutes.parse(mapOf("onlineCacheMb" to "131072")) is io.github.jasondorjeshort.dystopo.app.SettingsRoutes.Parsed.Error)
        // The screen offers the large sizes, and a 128 GB budget reads as one.
        assertTrue(131072L in io.github.jasondorjeshort.dystopo.app.storage.Storage.BUDGET_CHOICES_MB)
        val e = assertNotNull(budgetError(pinnedBytes = 0, estimateBytes = 200L * 1024 * mb, alreadyBytes = 0, budgetMb = 131072))
        assertTrue("over its 128 GB" in e, e)
        assertEquals("1.5 GB", io.github.jasondorjeshort.dystopo.app.storage.Storage.sizeLabel(1536))
        assertEquals("512 MB", io.github.jasondorjeshort.dystopo.app.storage.Storage.sizeLabel(512))
    }

    @Test
    fun downloadingAnAreaAgainDoesNotCountItsOwnTilesTwice() {
        assertNull(budgetError(pinnedBytes = 900 * mb, estimateBytes = 200 * mb, alreadyBytes = 200 * mb, budgetMb = 1024))
    }

    /** T573a: an area that the budget refused goes on by itself once the user allows more, and is not asked again at the old one. */
    @Test
    fun aRaisedBudgetStartsWhatItRefused() {
        val refused = Areas.Record(
            "a", "Rainier", AreaOfInterest(AreaShape.Box(-121.80, 46.80, -121.70, 46.86), 8, 13), createdAt = 1L, state = "pending",
            error = "over the budget", autoResume = AutoResume(stopped = AutoResume.STOP_REFUSED, budgetMb = 500),
        )
        assertFalse(goesOn(refused, 500))
        assertTrue(goesOn(refused, 600))
        // The one place that sets the budget wakes the loop, which else would look at the next opening.
        val set = File("src/main/kotlin/io/github/jasondorjeshort/dystopo/app/SettingsRoutes.kt").readText().substringAfter("AppSettings.setPinnedCacheMb(").substringBefore("// T130, T136")
        assertTrue("AreaLoop.budgetRaised(" in set)
    }

    /** T573a: the words of a change that was not saved fit the two lines of a toast, the last of them with it. */
    @Test
    fun aChangeThatWasNotSavedIsSaidInTwoLines() {
        assertEquals("The phone could not save this change. Check its free space, then try again.", NOTHING_CHANGED)
    }

    @Test
    fun aDriveCorridorStopsAtZ13AndAWalkAtZ15() {
        assertEquals(13, corridorMaxZoom("drive"))
        assertEquals(15, corridorMaxZoom("hike"))
        assertEquals(15, corridorMaxZoom("bike"))
        assertEquals(15, corridorMaxZoom(null))
    }
}
