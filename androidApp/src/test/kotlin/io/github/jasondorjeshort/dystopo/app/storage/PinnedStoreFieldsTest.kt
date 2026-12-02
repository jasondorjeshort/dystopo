package io.github.jasondorjeshort.dystopo.app.storage

import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * T421's fix round: the `pinned` store row of `GET /storage` ([Storage.json]) keeps its `budgetMb` (Settings › Storage's budget
 * figure, read by `StorageScreen`'s row) beside T421's `worldOverviewBytes`. A trailing comment once swallowed the `budgetMb`
 * entry with nothing failing; here the row's source is read with its line comments stripped, so an entry inside a comment is
 * missing. Source text, as `ElevationBehindTest` reads `AreaDownload.kt`: [Storage.json] needs the app's caches.
 */
class PinnedStoreFieldsTest {
    private val src = File("src/main/kotlin/io/github/jasondorjeshort/dystopo/app/storage/Storage.kt").readText()

    @Test
    fun thePinnedRowKeepsItsBudgetAndTheOverviewsBytes() {
        val start = src.indexOf("PINNED to linkedMapOf(")
        assertTrue(start >= 0, "the pinned store row is in Storage.json")
        val end = src.indexOf("DERIVED to linkedMapOf", start)
        val code = src.substring(start, end).lines().joinToString("\n") { it.substringBefore("//") }
        for (entry in listOf("\"budgetMb\" to AppSettings.pinnedCacheMb", "\"worldOverviewBytes\" to world", "\"bytes\" to pinned + world", "\"setting\" to \"pinnedCacheMb\"")) {
            assertTrue(entry in code, "the pinned row has $entry outside a comment")
        }
    }
}
