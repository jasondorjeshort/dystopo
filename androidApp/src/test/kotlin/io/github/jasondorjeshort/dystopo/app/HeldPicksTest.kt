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
    private var loading = false
    private var now = 5_000L
    private val picks = HeldPicks({ areas }, { loading }, { now }) { !it.startsWith("browsed/") }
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
        // A browsed tile that no area holds changes nothing; a record that leaves the order as it is, not the block's number.
        val all = picks.generation
        picks.indexChanged("browsed/osm/13/1320/2880.pbf", true)
        picks.stored("browsed/osm/13/1320/2880.pbf")
        assertEquals(all, picks.generation)
        picks.recordChanged(Cells.keyOf("s", "osm", 14, 330 shl 3, 720 shl 3))
        assertEquals(changed, picks.generationOf(block))
    }

    @Test
    fun aBlockThatIsWrittenOrGoesIsLookedAtAgain() {
        land(11, 330, 720)
        picks.block(block)
        val at = picks.generationOf(block)
        val all = picks.generation
        val worked = made
        // Its tiles moved into a file: looked at again, and the same answer keeps its number.
        picks.blockChanged(block, again = false)
        assertTrue(picks.generation > all)
        assertEquals(at, picks.generationOf(block))
        assertEquals(worked + 1, made)
        assertEquals(0L, picks.rewritten)
        // Other bytes under the same name.
        picks.blockChanged(block, again = true)
        assertTrue(picks.generationOf(block) != at)
        assertEquals(1L, picks.rewritten)
    }

    @Test
    fun aRecordThatTurnsTheOrderRoundGivesTheBlockANumberNeverGivenBefore() {
        val dates = hashMapOf("x/osm" to 1L, "y/osm" to 1L)
        val two = Holdings.Holding("two", Holdings.Kind.AREA, Holdings.Stored(8, 14), null, cells = { _, _, _, _ -> true }, parts = { key ->
            var t = BlockTiles()
            BlockTiles.forEach(key) { z, x, y -> if ("s/osm/$z/$x/$y" in held) t = t.plus(BlockTiles.index(key, z, x, y)) }
            dates.map { (copy, ms) -> HeldPart(BlockCopy(copy, copy.substringBefore('/'), t.depth(key), 1, fetchedAtMs = ms), t, setOf("area:two")) }
        })
        areas = listOf(two)
        val seen = ArrayList<Pair<String?, Long>>()
        fun ask() { seen += picks.block(block).pick?.copy?.id to picks.generationOf(block) }
        land(11, 330, 720)
        ask()
        // The cell's record comes a moment after the tile: its date puts the other copy first, then back.
        for (newer in listOf("y/osm", "x/osm", "y/osm")) {
            val all = picks.generation
            dates[newer] = dates.values.max() + 1
            picks.recordChanged(Cells.keyOf("s", "osm", 11, 330, 720))
            assertTrue(picks.generation > all, "who looks only when it moves looks again")
            ask()
        }
        assertEquals(listOf<String?>("x/osm", "y/osm", "x/osm", "y/osm"), seen.map { it.first })
        assertEquals(4, seen.map { it.second }.toSet().size, "$seen")
    }

    @Test
    fun aTileStoredAgainUnderItsNameGivesItsBlockAnotherNumber() {
        land(11, 330, 720)
        land(11, 331, 720)
        val beside = BlockKey.of(BlockLayer.MAP, 11, 331, 720)!!
        val before = picks.block(block)
        val at = picks.generationOf(block)
        val there = picks.generationOf(beside)
        val all = picks.generation
        picks.stored("s/osm/11/330/720.pbf")
        assertTrue(picks.generation > all)
        assertTrue(picks.generationOf(block) != at)
        assertEquals(before.id, picks.block(block).id, "the same copies hold the same tiles")
        assertEquals(there, picks.generationOf(beside))
    }

    @Test
    fun aBlockForgottenGetsANewNumber() {
        land(11, 330, 720)
        val at = picks.generationOf(block)
        for (i in 0 until 2048) picks.block(BlockKey.of(BlockLayer.MAP, 11, i % 64, i / 64)!!)
        assertTrue(picks.generationOf(block) != at)
    }

    @Test
    fun whileTheIndexLoadsTheGenerationMovesOnceASecondAndOnceAtItsEnd() {
        loading = true
        picks.block(block)
        val from = picks.generation
        val first = made
        for (ms in 0 until 3_000) { // a key a millisecond, and the map asking all the time
            now++
            land(14, (330 shl 3) + ms % 8, (720 shl 3) + ms / 8 % 8)
            picks.block(block)
        }
        assertTrue(picks.generation - from <= 4, "${picks.generation - from}")
        assertTrue(made - first <= 4, "${made - first}")
        // A tile that lands meanwhile is seen at once.
        held += "s/osm/11/330/720"
        picks.stored("s/osm/11/330/720.pbf")
        assertEquals(11, picks.block(block).pick?.copy?.depth)
        land(12, 660, 1440)
        loading = false
        val last = picks.generation
        picks.block(block)
        assertEquals(last, picks.generation)
        assertTrue(picks.block(block).holders(12, 660, 1440).isNotEmpty())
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

    @Test
    fun aTileOfAnAreaStoredAgainInPlaceIsCountedANewOneIsNot() {
        fun put(key: String, new: Boolean) { if (new) picks.indexChanged(key, true); picks.stored(key) } // as the tile cache tells it
        val at = picks.rewritten
        put("s/dem/13/1320/2880.png", new = true)
        assertEquals(at, picks.rewritten)
        put("s/dem/13/1320/2880.png", new = false)
        assertEquals(at + 1, picks.rewritten)
        put("browsed/dem/13/1321/2880.png", new = false)
        assertEquals(at + 1, picks.rewritten, "no area's")
        picks.indexChanged("s/dem/13/1320/2880.png", false)
        assertEquals(at + 2, picks.rewritten, "gone")
        areas = listOf(area("renamed"))
        picks.block(block)
        assertEquals(at + 2, picks.rewritten)
    }
}
