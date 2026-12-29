package io.github.jasondorjeshort.dystopo.areas

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** T619: the size of the tiles still to come. */
class TileSizesTest {
    private val dem = AreaManifest.estimate(AreaManifest.ROUTE_DEM, 15)

    private fun held(tiles: Int, bytesEach: Long, layer: BlockLayer = BlockLayer.ELEVATION, estimateEach: Long = dem) =
        TileSizes.Held().also { h -> repeat(tiles) { h.add(layer, 1, bytesEach, estimateEach) } }.sizes()

    @Test
    fun nothingHeldIsTheEstimate() {
        for (s in listOf(TileSizes.ESTIMATE, TileSizes.Held().sizes())) for (l in BlockLayer.entries) {
            assertEquals(1_234_567L, s.of(l, 1_234_567L))
            assertFalse(s.knows(l))
        }
    }

    @Test
    fun enoughTilesSayHowLargeTheOthersWillBe() {
        for (l in BlockLayer.entries) {
            val n = TileSizes.enough(l)
            assertEquals(200 * dem, held(n - 1, dem / 4, l).of(l, 200 * dem), "too few of $l")
            assertEquals(50 * dem, held(n, dem / 4, l).of(l, 200 * dem), "$l")
            assertTrue(held(n, dem / 4, l).knows(l))
        }
    }

    @Test
    fun oneLayerSaysNothingOfTheOther() = assertEquals(700L, held(1_000, 10L).of(BlockLayer.MAP, 700L))

    /** The map's tiles differ by zoom: they go against the estimate of their own zooms, not by their plain mean. */
    @Test
    fun theZoomsHeldNeedNotBeThoseToCome() {
        val h = TileSizes.Held()
        for (z in listOf(9, 14)) repeat(200) { h.add(BlockLayer.MAP, 1, AreaManifest.estimate(AreaManifest.ROUTE_OSM, z) / 2, AreaManifest.estimate(AreaManifest.ROUTE_OSM, z)) }
        assertEquals(50 * 5_000L, h.sizes().of(BlockLayer.MAP, 50 * AreaManifest.estimate(AreaManifest.ROUTE_OSM, 14)))
    }

    /** A mounted map has tiles whose bytes nobody counts here. */
    @Test
    fun tilesOfUnknownSizeSayNothing() {
        val h = TileSizes.Held()
        h.add(BlockLayer.ELEVATION, 5_000, 0L, 5_000 * dem)
        h.add(BlockLayer.ELEVATION, 100, 100 * dem / 2, 100 * dem)
        assertEquals(5 * dem, h.sizes().of(BlockLayer.ELEVATION, 10 * dem))
    }
}
