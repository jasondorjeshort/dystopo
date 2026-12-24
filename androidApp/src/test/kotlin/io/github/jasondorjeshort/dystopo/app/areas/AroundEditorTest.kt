package io.github.jasondorjeshort.dystopo.app.areas

import io.github.jasondorjeshort.dystopo.areas.AreaManifest
import io.github.jasondorjeshort.dystopo.areas.AreaOfInterest
import io.github.jasondorjeshort.dystopo.areas.AreaPoint
import kotlin.test.Test
import kotlin.test.assertEquals

/** T574 (ADR 0089 item 12): the one editor's circle and its live line of what is downloaded. */
class AroundEditorTest {
    private val rainier = AreaPoint(46.853, -121.76)

    @Test
    fun theCardCountsTheTilesTheDownloadFetches() {
        // T571 on an emulator (finding 2026-12-23-the-offline-areas-before-blocks): a 5 km circle at Full stored 1,414 tiles, the card said 554.
        val items = AreaManifest.tileItems(AreaOfInterest.around(rainier, 5_000.0, 8, 15), 6..15, 8..14)
        assertEquals(1_414L, walkCellsOf(items, "s", direct = false).first.tileCount, "what the walk takes")
        assertEquals(1_414L, items.sumOf { it.count }.toLong(), "what the card says")
    }
}
