package io.github.jasondorjeshort.dystopo.devtool

import com.github.ajalt.clikt.core.UsageError
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** T140: `devtool area-plan`'s radius forms. */
class AreaPlanCommandTest {
    @Test
    fun radiusTakesMetresKilometresAndMiles() {
        assertEquals(5000.0, AreaPlanCommand.radiusM("5km"))
        assertEquals(5000.0, AreaPlanCommand.radiusM("5000"))
        assertEquals(800.0, AreaPlanCommand.radiusM("800m"))
        assertEquals(3 * 1609.344, AreaPlanCommand.radiusM("3mi"), 1e-9)
        assertFailsWith<UsageError> { AreaPlanCommand.radiusM("far") }
    }

    /** T443: proposal 0060's size lines, judged on whole cells extrapolated from measured tiles, from z10 on. */
    @Test
    fun cellSizesFailOnABigDemCellOrASmallVectorCell() {
        fun zc(side: Int, tileBytes: Long, tiles: Int = 3) = AreaPlanCommand.ZoomCells(side).apply { add(tiles, false, tileBytes * tiles, tiles, tileBytes * tiles) }
        val ok = mapOf("dem" to mapOf(13 to zc(4, 160_000)), "osm" to mapOf(14 to zc(8, 5_000)))
        assertTrue(AreaPlanCommand.sizeFailures(ok).isEmpty())
        assertEquals(2_560_000L, ok.getValue("dem").getValue(13).wholeCellBytes)
        val bigDem = mapOf("dem" to mapOf(14 to zc(4, 600_000)))
        assertEquals(1, AreaPlanCommand.sizeFailures(bigDem).size)
        val smallVector = mapOf("osm" to mapOf(14 to zc(8, 700)))
        assertEquals(1, AreaPlanCommand.sizeFailures(smallVector).size)
        // Below z10 a tile is its own cell: not judged; nor a zoom with nothing measured.
        assertTrue(AreaPlanCommand.sizeFailures(mapOf("osm" to mapOf(9 to zc(1, 10)), "dem" to mapOf(12 to AreaPlanCommand.ZoomCells(4)))).isEmpty())
    }
}
