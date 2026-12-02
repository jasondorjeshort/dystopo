package io.github.jasondorjeshort.dystopo.app.horizon

import io.github.jasondorjeshort.dystopo.app.terrain.TerrainRead
import io.github.jasondorjeshort.dystopo.app.terrain.TerrainText
import io.github.jasondorjeshort.dystopo.geo.WebMercator
import io.github.jasondorjeshort.dystopo.mvt.Feature
import io.github.jasondorjeshort.dystopo.mvt.Geometry
import io.github.jasondorjeshort.dystopo.mvt.Layer
import io.github.jasondorjeshort.dystopo.mvt.TilePoint
import io.github.jasondorjeshort.dystopo.mvt.Value
import io.github.jasondorjeshort.dystopo.mvt.VectorTile
import kotlin.math.floor
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * T425: offline, the sky views read the names of the online map's tiles viewed earlier (the tile cache) after every offline
 * source, at the zooms the map showed: [HorizonData.withCache] asks the cache last at the read's own zooms, and
 * [HorizonData.coarserFromCache] adds what coarser cached tiles hold (in flight the map is looked at from z6 to z10).
 */
class CachedPeaksTest {
    private val lat = 45.90
    private val lon = 6.80
    private val extent = 4096

    /** One vector tile per peak at each zoom of [zooms] (name, lat, lon), as the map's cache holds them. */
    private fun cache(zooms: IntRange, peaks: List<Triple<String, Double, Double>>): (Int, Int, Int) -> ByteArray? {
        val out = HashMap<Triple<Int, Int, Int>, MutableList<Feature>>()
        for (z in zooms) for ((name, plat, plon) in peaks) {
            val fx = WebMercator.lonToX(plon, z)
            val fy = WebMercator.latToY(plat, z)
            val x = floor(fx).toInt()
            val y = floor(fy).toInt()
            out.getOrPut(Triple(z, x, y)) { ArrayList() } += Feature(
                null, mapOf("class" to Value.StringValue("peak"), "name" to Value.StringValue(name), "ele" to Value.IntValue(4000L)),
                Geometry.Points(listOf(TilePoint(((fx - x) * extent).toInt(), ((fy - y) * extent).toInt()))),
            )
        }
        val bytes = out.mapValues { (_, fs) -> VectorTile(listOf(Layer("mountain_peak", fs, extent))).encode() }
        return { z, x, y -> bytes[Triple(z, x, y)] }
    }

    private val peaks = listOf(Triple("Mont Blanc", 45.8326, 6.8652), Triple("Aiguille Verte", 45.9347, 6.9703))

    @Test
    fun theCacheAnswersAtTheReadsZoomsAfterEveryOtherSource() {
        val c = cache(9..12, peaks)
        val r = HorizonData.readPeaks(HorizonData.withCache({ _, _, _ -> emptyList() }, c), lat, lon, 30_000.0, null)
        assertEquals(setOf("Mont Blanc", "Aiguille Verte"), r.found.map { it.name }.toSet())
        assertEquals(listOf(HorizonData.CACHE_NAME), r.maps)
        assertEquals(listOf(HorizonData.CACHE_KIND), r.kinds)
        assertTrue(r.unanswered.isEmpty() || r.tiles > 0)
    }

    @Test
    fun coarserCachedTilesNameWhatTheBandsMissed() {
        // The map was looked at from z6 to z9 only: the read's z12 band near the point finds nothing.
        val c = cache(6..9, peaks)
        val first = HorizonData.readPeaks(HorizonData.withCache({ _, _, _ -> emptyList() }, c), lat, lon, 30_000.0, 12)
        assertTrue(first.found.isEmpty())
        val r = HorizonData.coarserFromCache(first, c, lat, lon, 30_000.0, 12)
        assertEquals(setOf("Mont Blanc", "Aiguille Verte"), r.found.map { it.name }.toSet())
        assertTrue(r.tiles > 0)
        assertEquals(listOf(HorizonData.CACHE_NAME), r.maps)
        assertEquals(HorizonText.NAMES_CACHE, HorizonData.namesFrom(r.maps, r.kinds))
        // Each peak once though four zooms hold it.
        assertEquals(2, r.found.size)
    }

    @Test
    fun aPeakAnOfflineSourceGaveIsNotAddedAgain() {
        val c = cache(6..12, peaks)
        val first = HorizonData.readPeaks(HorizonData.withCache({ _, _, _ -> emptyList() }, c), lat, lon, 30_000.0, 12)
        val r = HorizonData.coarserFromCache(first, c, lat, lon, 30_000.0, 12)
        assertEquals(2, r.found.size)
    }

    @Test
    fun nothingCachedChangesNothing() {
        val first = HorizonData.readPeaks({ _, _, _ -> emptyList() }, lat, lon, 30_000.0, 12)
        val r = HorizonData.coarserFromCache(first, { _, _, _ -> null }, lat, lon, 30_000.0, 12)
        assertEquals(0, r.tiles)
        assertTrue(r.found.isEmpty())
        assertTrue(r.maps.isEmpty())
    }

    @Test
    fun theLinesNameTheMapViewedEarlier() {
        assertEquals("Names from the map viewed earlier.", HorizonData.namesFrom(listOf(HorizonData.CACHE_NAME), listOf(HorizonData.CACHE_KIND)))
        assertEquals(
            "Names from the offline map wide and the map viewed earlier.",
            HorizonData.namesFrom(listOf("wide", HorizonData.CACHE_NAME), listOf("map", HorizonData.CACHE_KIND)),
        )
        assertEquals("map viewed earlier", TerrainText.viewed(30.0))
        assertEquals("map viewed earlier, coarse", TerrainText.viewed(210.0))
        assertEquals("online source", TerrainText.from(0, true))
        assertEquals("map viewed earlier, coarse", TerrainText.from(0, true, 0, TerrainText.viewed(210.0)))
        assertEquals("offline map and the map viewed earlier", TerrainText.from(1, true, 0, TerrainText.viewed(null)))
        assertEquals(
            "map viewed earlier, coarse",
            TerrainRead.Answered(emptyList(), true, true, emptyMap(), viewedEarlier = true, viewedCellM = 200.0).text,
        )
        assertEquals("online source", TerrainRead.Answered(emptyList(), true, true, emptyMap()).text)
    }
}
