package io.github.jasondorjeshort.dystopo.app

import io.github.jasondorjeshort.dystopo.app.online.TileCache
import io.github.jasondorjeshort.dystopo.dem.Terrarium
import io.github.jasondorjeshort.dystopo.mvt.Feature
import io.github.jasondorjeshort.dystopo.mvt.Geometry
import io.github.jasondorjeshort.dystopo.mvt.Layer
import io.github.jasondorjeshort.dystopo.mvt.TilePoint
import io.github.jasondorjeshort.dystopo.mvt.Value
import io.github.jasondorjeshort.dystopo.mvt.VectorTile
import io.github.jasondorjeshort.dystopo.tiles.ArgbImage
import io.github.jasondorjeshort.dystopo.tiles.CliffSides
import io.github.jasondorjeshort.dystopo.tiles.DemPyramid
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** T49: rewritten cliff tiles survive a restart in the contour cache's LRU. */
class CliffTilesTest {
    private val root: File = Files.createTempDirectory("cliffs").toFile()

    @AfterTest
    fun cleanup() {
        root.deleteRecursively()
    }

    /** Terrain falling toward the south everywhere: elevation = 5000 - global pixel row. */
    private fun pyramid(decodes: IntArray) = DemPyramid(10, 14, { bytes ->
        decodes[0]++
        val (_, _, y) = bytes.decodeToString().split('/').map { it.toInt() }
        ArgbImage(256, 256, IntArray(256 * 256) { i -> Terrarium.encode(5000f - (y * 256 + i / 256) * 0.5f) })
    }) { z, x, y -> "$z/$x/$y".toByteArray() }

    private fun cliffTile(vararg pts: Pair<Int, Int>): ByteArray {
        val f = Feature(3L, mapOf("class" to Value.StringValue("cliff")), Geometry.Lines(listOf(pts.map { TilePoint(it.first, it.second) })))
        return VectorTile(listOf(Layer(CliffSides.LAYER, listOf(f)))).encode()
    }

    @Test
    fun rewritesAreStoredOnDiskAndReadBackAfterARestart() {
        val cache = TileCache(root, 1 shl 20)
        val dir = ContourCache.cliffDir("osm11111", "dem22222")
        val decodes = intArrayOf(0)
        fun ground(z: Int, x: Int, y: Int, pyramid: () -> DemPyramid) = ContourCache.key(dir, z, x, y).let { k -> CliffTiles.Ground(dir, 0, k, pyramid) { c, b -> c?.put(k, b); true } }
        val unread: () -> DemPyramid = { error("the DEM must not be read for a cached tile") }
        val westward = cliffTile(3000 to 2048, 1000 to 2048) // low side (south) on its left: must be reversed
        val eastward = cliffTile(1000 to 1024, 3000 to 1024) // already right
        val first = CliffTiles { cache }
        val turned = first.orient("map:m@osm11111", 13, 1310, 2860, westward) { ground(13, 1310, 2860) { pyramid(decodes) } }
        assertFalse(turned.contentEquals(westward))
        val same = first.orient("map:m@osm11111", 13, 1310, 2861, eastward) { ground(13, 1310, 2861) { pyramid(decodes) } }
        assertTrue(same === eastward)
        assertEquals(2L, first.diskWrites.get())
        assertEquals(0, cache.get(ContourCache.key(dir, 13, 1310, 2861))!!.size, "unchanged tiles are an empty marker")

        // A new process (fresh memory cache, same disk): no DEM decode, same bytes.
        val decodedBefore = decodes[0]
        val second = CliffTiles { TileCache(root, 1 shl 20) }
        assertContentEquals(turned, second.orient("map:m@osm11111", 13, 1310, 2860, westward) { ground(13, 1310, 2860, unread) })
        assertTrue(second.orient("map:m@osm11111", 13, 1310, 2861, eastward) { ground(13, 1310, 2861, unread) } === eastward)
        assertEquals(2L, second.diskHits.get())
        assertEquals(decodedBefore, decodes[0])
        // Without elevation under the tile nothing is written.
        val third = CliffTiles { cache }
        assertTrue(third.orient("map:m@osm11111", 13, 1311, 2860, westward) { CliffTiles.Ground.none(0) } === westward, "no elevation there: as stored")
        assertEquals(0L, third.diskWrites.get())
    }

    /** T568: the same vector tile over other elevation (an area came, or went): turned by that, not answered from memory or disk. */
    @Test
    fun otherElevationUnderTheSameTileTurnsItAgain() {
        val cache = TileCache(root, 1 shl 20)
        val key = ContourCache.key(ContourCache.cliffDir(ContourCache.PICK, ContourCache.PICK), 13, 1310, 2860)
        val line = cliffTile(3000 to 2048, 1000 to 2048)
        var moves = 0L
        val cliffs = CliffTiles(generation = { moves }) { cache }
        fun ask(name: String, of: () -> DemPyramid) = cliffs.orient("map:m@osm11111", 13, 1310, 2860, line) { CliffTiles.Ground(name, moves, ContourCache.pickedKey(key, name), of) { c, b -> ContourCache.putPicked(c!!, key, name, b); true } }
        val south = { pyramid(intArrayOf(0)) }
        val north = {
            DemPyramid(10, 14, { bytes ->
                val (_, _, y) = bytes.decodeToString().split('/').map { it.toInt() }
                ArgbImage(256, 256, IntArray(256 * 256) { i -> Terrarium.encode((y % 16 * 256 + i / 256) * 0.5f) })
            }) { z, x, y -> "$z/$x/$y".toByteArray() }
        }
        val turned = ask("a", south)
        assertFalse(turned === line)
        moves++
        assertTrue(ask("b", north) === line, "falls the other way: as stored")
        moves++
        assertContentEquals(turned, ask("a", south))
        assertTrue(cliffs.hasCliffs(13, 1310, 2860))
        assertFalse(cliffs.hasCliffs(13, 1310, 2861))
    }

    /** T568: every pan over cliffs asks for its tiles again: while nothing the phone holds changed, that costs no look at the elevation. */
    @Test
    fun aTileTurnedAlreadyAsksForNoElevation() {
        var moves = 0L
        var asked = 0
        val cliffs = CliffTiles(generation = { moves }) { null }
        val line = cliffTile(3000 to 2048, 1000 to 2048)
        val flat = cliffTile(3000 to 1024, 1000 to 1024)
        fun ask(tile: ByteArray, y: Int = 2860, ground: () -> CliffTiles.Ground) = cliffs.orient("map:m@1", 13, 1310, y, tile) { asked++; ground() }
        val made = intArrayOf(0)
        val same = { CliffTiles.Ground("a", moves, "k", { made[0]++; pyramid(intArrayOf(0)) }) { _, _ -> true } }
        val turned = ask(line, ground = same)
        repeat(3) { assertTrue(ask(line, ground = same) === turned) }
        assertEquals(1, asked)
        moves++ // a tile landed somewhere: one look, and the same elevation makes no new tile
        repeat(3) { assertTrue(ask(line, ground = same) === turned) }
        assertEquals(2, asked)
        assertEquals(1, made[0])
        repeat(3) { assertTrue(ask(flat, 2861) { CliffTiles.Ground.none(moves) } === flat) }
        assertEquals(3, asked, "no elevation there is remembered too")
    }

    /** T568: turned by elevation that could not be read, or that changed meanwhile: given once, and made again on the next ask. */
    @Test
    fun aTileTurnedByUnsureElevationIsKeptNowhere() {
        val cache = TileCache(root, 1 shl 20)
        val cliffs = CliffTiles { cache }
        val line = cliffTile(3000 to 2048, 1000 to 2048)
        val gone = DemPyramid(10, 14, { error("nothing to decode") }) { _, _, _ -> null }
        fun ask(of: DemPyramid, good: Boolean) = cliffs.orient("map:m@1", 13, 1310, 2860, line) { CliffTiles.Ground("a", 0, "cliffs1-pick-pick/13/1310/2860.pbf", { of }) { c, b -> if (good) c!!.put("cliffs1-pick-pick/13/1310/2860.pbf", b); good } }
        assertTrue(ask(gone, good = false) === line)
        assertEquals(0L, cliffs.diskWrites.get())
        assertFalse(ask(pyramid(intArrayOf(0)), good = true).contentEquals(line), "the elevation is there again")
    }

    @Test
    fun cliffDirectoriesLiveAsLongAsBothArchives() {
        val dir = ContourCache.cliffDir("osm11111", "dem22222")
        assertEquals("cliffs1-osm11111-dem22222", dir)
        assertTrue(ContourCache.keeps(dir, setOf("osm11111", "dem22222")))
        assertFalse(ContourCache.keeps(dir, setOf("dem22222")), "vector archive gone")
        assertFalse(ContourCache.keeps(dir, setOf("osm11111")), "DEM archive gone")
        assertFalse(ContourCache.keeps("cliffs0-osm11111-dem22222", setOf("osm11111", "dem22222")), "older version")
    }
}
