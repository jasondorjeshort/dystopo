package io.github.jasondorjeshort.dystopo.app

import io.github.jasondorjeshort.dystopo.areas.BlockCopy
import io.github.jasondorjeshort.dystopo.areas.BlockKey
import io.github.jasondorjeshort.dystopo.areas.BlockLayer
import io.github.jasondorjeshort.dystopo.areas.BlockTiles
import io.github.jasondorjeshort.dystopo.areas.CellKey
import io.github.jasondorjeshort.dystopo.areas.Cells
import io.github.jasondorjeshort.dystopo.packs.HeldPart
import io.github.jasondorjeshort.dystopo.packs.Holdings
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** T565b: a pick is made once and again only when its block may have changed; the generations ([HeldPicks]). */
class HeldPicksTest {
    private val held = HashSet<String>()
    private var made = 0

    private fun area(id: String) = Holdings.Holding(id, Holdings.Kind.AREA, Holdings.Stored(8, 14), Holdings.Stored(8, 15), cells = { _, _, _, _ -> true }, parts = { key ->
        made++
        var t = BlockTiles()
        BlockTiles.forEach(key) { z, x, y -> if ("s/${key.layer.route}/$z/$x/$y" in held) t = t.plus(BlockTiles.index(key, z, x, y)) }
        listOf(HeldPart(BlockCopy("s/${key.layer.route}", "s", t.depth(key), 1), t, setOf("area:$id")))
    })

    private var areas = listOf(area("a"))
    private val picks = HeldPicks({ areas }) { !it.startsWith("browsed/") }
    private val block = BlockKey.of(BlockLayer.MAP, 11, 330, 720)!!

    private fun land(z: Int, x: Int, y: Int, source: String = "s") {
        held += "s/osm/$z/$x/$y"
        picks.indexChanged("$source/osm/$z/$x/$y.pbf", true)
    }

    @Test
    fun aPickIsKeptUntilATileOfItsBlockLands() {
        assertEquals(null, picks.block(block).pick)
        val first = made
        repeat(5) { picks.block(block) }
        land(11, 331, 720) // another block
        picks.block(block)
        assertEquals(first, made)
        land(11, 330, 720)
        assertEquals(first, made, "nothing is worked out where a tile lands")
        val b = picks.block(block)
        assertEquals(11, b.pick?.copy?.depth)
        assertSame(b, picks.block(block))
        assertEquals(first + 1, made)
    }

    @Test
    fun theGenerationsTellADownloadHereFromOneElsewhere() {
        picks.block(block)
        val at = picks.generationOf(block)
        land(11, 331, 720)
        assertTrue(picks.generation > at)
        assertEquals(at, picks.generationOf(block))
        land(12, 660, 1440)
        val changed = picks.generationOf(block)
        assertTrue(changed > at)
        // A browsed tile that no area holds, and a record that says nothing new, change nothing.
        val all = picks.generation
        picks.indexChanged("browsed/osm/13/1320/2880.pbf", true)
        picks.recordChanged(Cells.keyOf("s", "osm", 14, 330 shl 3, 720 shl 3))
        assertEquals(all, picks.generation)
        assertEquals(changed, picks.generationOf(block))
    }

    @Test
    fun aRecordTouchesTheBlocksItsCellLiesIn() {
        val key: CellKey = Cells.keyOf("s", "osm", 13, 330 shl 2, 720 shl 2) // 8 by 8 tiles at z13: four blocks
        val blocks = listOf(0 to 0, 1 to 0, 0 to 1, 1 to 1).map { (x, y) -> BlockKey.of(BlockLayer.MAP, 11, 330 + x, 720 + y)!! }
        val outside = BlockKey.of(BlockLayer.MAP, 11, 332, 720)!!
        (blocks + outside).forEach { picks.block(it) }
        val first = made
        picks.recordChanged(key)
        picks.block(outside)
        assertEquals(first, made)
        blocks.forEach { picks.block(it) }
        assertEquals(first + 4, made)
    }

    @Test
    fun anAreaAddedIsPickedFromAtOnceAndTheAnswerKeepsItsGenerationWhereItIsTheSame() {
        land(11, 330, 720)
        val before = picks.block(block)
        val at = picks.generationOf(block)
        areas = areas + area("b")
        assertEquals(setOf("area:a", "area:b"), picks.block(block).pick?.holders)
        assertEquals(before.id, picks.block(block).id)
        assertEquals(at, picks.generationOf(block))
        assertTrue(picks.generation > at)
    }
}
