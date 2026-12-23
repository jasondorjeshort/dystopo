package io.github.jasondorjeshort.dystopo.routing

import io.github.jasondorjeshort.dystopo.areas.TileHash
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/** T577: the routing piece's key. The pinned values come from a Python program written from [PieceKey]'s KDoc. */
class PieceKeyTest {
    private fun h(i: Int) = ByteArray(TileHash.BYTES) { if (it == 0) 1 else i.toByte() }
    private val px = 331
    private val py = 722

    private fun key(
        map: (Int) -> ByteArray? = { if (it == 5) null else h(it) }, heights: (Int) -> ByteArray? = { h(100 + it) }, z: Int = 14, heightZoom: Int = 13,
        px: Int = this.px, py: Int = this.py, openMapTiles: Boolean = true, drive: Boolean = true, builder: Int = 8,
    ): String {
        val m = PieceKey.tiles(px, py, z); val e = PieceKey.tiles(px, py, heightZoom)
        return PieceKey.of(px, py, z, { x, y -> map(m.indexOf(x to y)) }, heightZoom, { x, y -> heights(e.indexOf(x to y)) }, openMapTiles, drive, builder)
    }

    @Test
    fun theValuesAreTheDocumentedOnes() {
        assertEquals("p1-e798100926c7c5f52531a443ea65a1f0", key())
        assertEquals("p1-840987462799c29cd8ae4073f4882bde", key(heights = { null }))
    }

    @Test
    fun everyInputTurnsTheKeyAndNothingElseDoes() {
        val map: (Int) -> ByteArray? = { if (it == 5) null else h(it) }
        val keys = linkedMapOf(
            "as it was" to key(),
            "a map tile" to key(map = { if (it == 63) h(99) else map(it) }),
            "two map tiles swapped" to key(map = { map(if (it == 1) 2 else if (it == 2) 1 else it) }),
            "a map tile gone" to key(map = { if (it == 63) null else map(it) }),
            "a map tile the source has none of" to key(map = { if (it == 5) PieceKey.NONE else map(it) }),
            "a height tile" to key(heights = { h(if (it == 0) 99 else 100 + it) }),
            "a height tile gone" to key(heights = { if (it == 15) null else h(100 + it) }),
            "no heights" to key(heights = { null }),
            "shallower heights" to key(heightZoom = 12),
            "shallower map" to key(z = 13),
            "the block east" to key(px = px + 1),
            "the block south" to key(py = py + 1),
            "another schema" to key(openMapTiles = false),
            "no cars" to key(drive = false),
            "another builder" to key(builder = 9),
        )
        assertEquals(keys.size, keys.values.toSet().size, "$keys")
        assertEquals(key(heights = { null }), key(heights = { null }, heightZoom = 12), "no height is no height at any zoom")
        assertEquals(key(builder = GraphTileFile.VERSION), PieceKey.of(px, py, 14, { x, y -> map(PieceKey.tiles(px, py, 14).indexOf(x to y)) }, 13, { x, y -> h(100 + PieceKey.tiles(px, py, 13).indexOf(x to y)) }))
    }

    @Test
    fun onlyTheBlocksOwnTilesAreAsked() {
        val asked = ArrayList<Pair<Int, Int>>()
        PieceKey.of(px, py, 14, { x, y -> asked += x to y; null }, 13, { _, _ -> null })
        assertEquals((py * 8 until py * 8 + 8).flatMap { y -> (px * 8 until px * 8 + 8).map { x -> x to y } }, asked)
        assertEquals(listOf((px shr 1) to (py shr 1)), PieceKey.tiles(px, py, 10), "heights that stop above the block")
        assertFailsWith<IllegalArgumentException> { PieceKey.of(px, py, 10, { _, _ -> null }, 13, { _, _ -> null }) }
        assertFailsWith<IllegalArgumentException> { PieceKey.of(px, py, 14, { _, _ -> ByteArray(8) }, 13, { _, _ -> null }) }
    }
}
