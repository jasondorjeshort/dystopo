package io.github.jasondorjeshort.dystopo.packs

import io.github.jasondorjeshort.dystopo.geo.WebMercator
import kotlin.math.floor
import io.github.jasondorjeshort.dystopo.dem.TileWindows
import kotlin.test.Test
import kotlin.test.assertEquals

class PackPrecedenceTest {
    private val rainier = PackBounds(-122.05, 46.6, -121.4, 47.1)
    private val paradise = PackBounds(-121.80, 46.75, -121.65, 46.83)

    private fun tile(lat: Double, lon: Double, z: Int) =
        Triple(z, floor(WebMercator.lonToX(lon, z)).toInt(), floor(WebMercator.latToY(lat, z)).toInt())

    @Test
    fun profileFromMetadata() {
        assertEquals(VectorProfile.OUTDOORS, PackPrecedence.vectorProfile(mapOf("dystopo:profile" to "outdoors")))
        assertEquals(VectorProfile.OPENMAPTILES, PackPrecedence.vectorProfile(mapOf("dystopo:profile" to "openmaptiles")))
        // tilebuild's outdoors schema names OpenMapTiles too; the outdoors prefix decides.
        assertEquals(VectorProfile.OUTDOORS, PackPrecedence.vectorProfile(mapOf("dystopo:schema" to "Dystopo outdoors 1 (OpenMapTiles 3.16 layer names)")))
        assertEquals(VectorProfile.OPENMAPTILES, PackPrecedence.vectorProfile(mapOf("dystopo:schema" to "OpenMapTiles 3.16")))
        assertEquals(VectorProfile.OPENMAPTILES, PackPrecedence.vectorProfile(mapOf("dystopo:provenance" to "osm,openfreemap")))
        assertEquals(VectorProfile.UNKNOWN, PackPrecedence.vectorProfile(emptyMap()))
        assertEquals(true, PackPrecedence.wholeTiles(mapOf("dystopo:provenance" to "osm,openfreemap,openmaptiles")))
    }

    @Test
    fun whetherAMapHasThePeakLayer() {
        fun layers(vararg ids: String) = mapOf("vector_layers" to ids.map { mapOf("id" to it) })
        assertEquals(true, PackPrecedence.hasPeaks(layers("water", "mountain_peak")))
        // Another schema, and our own map of ground without a peak: the list decides over the profile.
        assertEquals(false, PackPrecedence.hasPeaks(layers("water", "roads")))
        assertEquals(false, PackPrecedence.hasPeaks(layers("water") + ("dystopo:profile" to "outdoors")))
        // No list: the profile, when it is one we know.
        assertEquals(true, PackPrecedence.hasPeaks(mapOf("dystopo:profile" to "outdoors")))
        assertEquals(false, PackPrecedence.hasPeaks(emptyMap()))
    }

    @Test
    fun aTileAcrossTheEdgeIsNotHeldWhole() {
        val small = PackCoverage("small", 0, 14, paradise, VectorProfile.OUTDOORS)
        val (z, x, y) = tile(46.83, -121.725, 13) // straddles the small pack's north edge
        assertEquals(true, PackPrecedence.overlaps(small, z, x, y, PackRoleZooms.VECTOR))
        assertEquals(false, PackPrecedence.contains(small, z, x, y, PackRoleZooms.VECTOR))
        assertEquals(true, PackPrecedence.contains(PackCoverage("large", 0, 14, rainier), z, x, y, PackRoleZooms.VECTOR))
        // An archive of a source's own tiles holds them whole past its box.
        assertEquals(true, PackPrecedence.contains(PackCoverage("copied", 0, 14, paradise, wholeTiles = true), z, x, y, PackRoleZooms.VECTOR))
        // T572d: an elevation map whose edge tiles are whole holds them so too; the lines made over them end at its box all the same.
        val ours = PackCoverage("ours", 0, 14, paradise, wholeTiles = true)
        assertEquals(true, PackPrecedence.contains(ours, z, x, y, PackRoleZooms.DEM))
        assertEquals(false, PackPrecedence.contains(ours, z, x, y, PackRoleZooms.CONTOUR))
        assertEquals(false, PackPrecedence.contains(small, z, x, y, PackRoleZooms.DEM))
        assertEquals(false, PackPrecedence.contains(ours, z, x, y - 1, PackRoleZooms.DEM), "the next tile is none of its")
    }

    @Test
    fun zoomRulesPerRole() {
        val dem = PackCoverage("rainier", 8, 14, rainier)
        val (_, x16, y16) = tile(46.85, -121.76, 16)
        // DEM tiles past the pack's max are synthesized from ancestors; vector tiles past it are not the pack's.
        assertEquals(true, PackPrecedence.overlaps(dem, 16, x16, y16, PackRoleZooms.DEM))
        assertEquals(false, PackPrecedence.overlaps(dem, 16, x16, y16, PackRoleZooms.VECTOR))
        val (_, x7, y7) = tile(46.85, -121.76, 7)
        assertEquals(false, PackPrecedence.overlaps(dem, 7, x7, y7, PackRoleZooms.DEM))
        assertEquals(true, PackPrecedence.overlaps(dem, 7, x7, y7, PackRoleZooms.CONTOUR))
    }

    @Test
    fun theDatesOfTheData() {
        val day = 20_442L * 24 * 3600 * 1000 // 2025-12-20
        assertEquals(day + 8 * 3600_000 + 1000, PackPrecedence.dataMs(mapOf("planetiler:osm:osmosisreplicationtime" to "2025-12-20T08:00:01Z")))
        assertEquals(day + 8 * 3600_000 + 1000, PackPrecedence.versionMs("20251220_080001_pt"))
        for (name in listOf("", "abc", "20251320_080001_pt", "2025")) assertEquals(null, PackPrecedence.versionMs(name), name)
        assertEquals(null, PackPrecedence.dataMs(emptyMap()))
    }

    /** T602: an elevation tile at a map's edge is whole where the file says so, or one of our writers made it. */
    @Test
    fun theFileSaysWhetherItsElevationIsWholeAtTheEdge() {
        val ours = mapOf("format" to "png", "encoding" to "terrarium", "tileSize" to 256.0, "source" to "best", "noDataMeters" to 0.0, "verticalDatum" to "EGM2008")
        assertEquals(true, PackPrecedence.wholeElevation(ours))
        assertEquals(true, PackPrecedence.wholeElevation(ours + mapOf("source" to "lidar", "wholeTiles" to true)))
        // The file's own word goes before what its writer is known for.
        assertEquals(false, PackPrecedence.wholeElevation(ours + mapOf("wholeTiles" to false)))
        assertEquals(false, PackPrecedence.wholeElevation(ours + mapOf("source" to "lidar")))
        assertEquals(false, PackPrecedence.wholeElevation(ours - "noDataMeters"))
        assertEquals(false, PackPrecedence.wholeElevation(mapOf("format" to "png", "encoding" to "terrarium")))
        assertEquals(false, PackPrecedence.wholeElevation(emptyMap()))
    }

    /** T602: a phone's own map from before the key was rendered whole too; which tiles a box cuts. */
    @Test
    fun aMapBuiltOnThePhoneIsWholeAtItsEdge() {
        val phone = mapOf("source" to "best (built on the phone)", "noDataMeters" to 0.0)
        assertEquals(true, PackPrecedence.wholeElevation(phone))
        assertEquals(false, PackPrecedence.wholeElevation(phone + mapOf("wholeTiles" to false)))
        assertEquals(false, PackPrecedence.wholeElevation(phone - "noDataMeters"))
        val t = PackPrecedence.tileBounds(12, 663, 1442)
        assertEquals(false, PackPrecedence.atEdge(t, 12, 663, 1442))
        assertEquals(false, PackPrecedence.atEdge(t, 13, 1326, 2884))
        assertEquals(true, PackPrecedence.atEdge(t, 11, 331, 721))
        // A cell without data is written as the sea is: neither is claimed.
        assertEquals(false, TileWindows.mayLackData(floatArrayOf(1f, -0.5f, 2_000f)))
        assertEquals(true, TileWindows.mayLackData(floatArrayOf(1f, 0f)))
    }
}
