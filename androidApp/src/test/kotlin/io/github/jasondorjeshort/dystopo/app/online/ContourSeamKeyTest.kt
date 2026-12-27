package io.github.jasondorjeshort.dystopo.app.online

import io.github.jasondorjeshort.dystopo.app.ContourCache
import io.github.jasondorjeshort.dystopo.tiles.ContourTileOptions
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * T88: the cached view-edge seam. A contour tile at the view's edge is made with its out-of-view halo tiles left
 * out; it must not be cached under the key a whole tile uses, or the half-cell gap stays after a pan makes the
 * neighbour ([OnlineTiles.contourKey]).
 */
class ContourSeamKeyTest {
    private val key = "sources/contours-v9-ft-512@best-v2/12/662/1442.pbf"

    @Test
    fun aWholeTileKeepsThePlainKey() {
        assertEquals(key, OnlineTiles.contourKey(key, emptyList()))
    }

    @Test
    fun aTileMadeWithoutHaloTilesNamesThem() {
        val partial = OnlineTiles.contourKey(key, listOf(Triple(12, 661, 1442)))
        assertNotEquals(key, partial)
        assertTrue(partial.endsWith(".pbf") && "12-661-1442" in partial, partial)
        // Once a missing tile is made, the tile is looked up with fewer missing tiles: a different key, so it is made again.
        val two = OnlineTiles.contourKey(key, listOf(Triple(12, 661, 1442), Triple(12, 662, 1441)))
        assertNotEquals(partial, two)
        assertNotEquals(key, two)
    }

    @Test
    fun theKeyDoesNotDependOnOrderOrRepeats() {
        val a = OnlineTiles.contourKey(key, listOf(Triple(12, 662, 1441), Triple(12, 661, 1442)))
        val b = OnlineTiles.contourKey(key, listOf(Triple(12, 661, 1442), Triple(12, 662, 1441), Triple(12, 661, 1442)))
        assertEquals(a, b)
    }

    // ---- T568: tiles made from the pick ----

    @Test
    fun aTileOfThePickIsNamedByItsElevationAndOneIsKept() {
        val root = Files.createTempDirectory("picks").toFile()
        try {
            val cache = TileCache(root, 1 shl 20)
            val k = ContourCache.key(ContourCache.dirName("ft", 512, ContourCache.PICK), 13, 1310, 2860)
            assertEquals("v2-ft-512-pick/13/1310/2860.pick-00aa.pbf", ContourCache.pickedKey(k, "00aa").replace(ContourCache.VERSION, "v2"))
            ContourCache.putPicked(cache, k, "00aa", byteArrayOf(1))
            ContourCache.putPicked(cache, k.replace("/2860", "/28600"), "00aa", byteArrayOf(9))
            ContourCache.putPicked(cache, k, "00bbn", byteArrayOf(2))
            assertNull(cache.get(ContourCache.pickedKey(k, "00aa")), "the area went: the tile made with it goes")
            assertEquals(2, cache.get(ContourCache.pickedKey(k, "00bbn"))!!.single())
            assertEquals(9, cache.get(ContourCache.pickedKey(k.replace("/2860", "/28600"), "00aa"))!!.single(), "another tile's stays")
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun theDirectoriesOfThePickAreKeptWhicheverMapsAreThere() {
        val dirs = listOf(ContourCache.dirName("ft", 512, ContourCache.PICK), ContourCache.shadeDir("multi-1.0", ContourCache.PICK), ContourCache.cliffDir(ContourCache.PICK, ContourCache.PICK))
        for (d in dirs) assertTrue(ContourCache.keeps(d, emptySet()), d)
    }

    // ---- T572a: under a map's box ----

    /**
     * A map's box overlaps the tile and the map has no elevation there: the tile is the source's alone and kept under its plain key, which
     * the next start looks for. It was neither looked for nor kept, and made anew at every ask.
     */
    @Test
    fun aTileUnderAMapsBoxThatReadsNoMapIsFoundAfterARestart() {
        val options = ContourTileOptions()
        val read = ArrayList<Triple<Int, Int, Int>>()
        assertTrue(OnlineTiles.ofSourceAlone(true, 12, 662, 1442, options) { z, x, y -> read += Triple(z, x, y); false })
        assertTrue(read.size > 1, "its neighbours' cells are read too")
        for (t in read) assertEquals(false, OnlineTiles.ofSourceAlone(true, 12, 662, 1442, options) { z, x, y -> Triple(z, x, y) == t }, "$t is the map's")
        assertTrue(OnlineTiles.ofSourceAlone(false, 12, 662, 1442, options) { _, _, _ -> error("no map is near") })
    }
}
