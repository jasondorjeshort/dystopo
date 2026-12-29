package io.github.jasondorjeshort.dystopo.app.areas

import io.github.jasondorjeshort.dystopo.app.areas.BlockLedger.Facts
import io.github.jasondorjeshort.dystopo.areas.BlockKey
import io.github.jasondorjeshort.dystopo.areas.BlockLayer
import io.github.jasondorjeshort.dystopo.areas.BlockVersion
import io.github.jasondorjeshort.dystopo.areas.WorseNote
import java.io.File
import java.io.IOException
import java.nio.file.Files
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** T573a: [BlockLedger] written, read again, torn, killed at each step and refused by the disk. */
class BlockLedgerTest {
    private val dir: File = Files.createTempDirectory("ledger").toFile()
    private val file = File(dir, "blocks.ledger")
    private val map = BlockKey(BlockLayer.MAP, 11, 331, 722)
    private val dem = BlockKey(BlockLayer.ELEVATION, 13, 1325, 2890)
    private val v1 = BlockVersion("v1", 5)
    private val v2 = BlockVersion("v\t2\n\"", null)

    @AfterTest
    fun cleanup() {
        dir.deleteRecursively()
    }

    private class Killed : Error("killed")

    private fun BlockLedger.noted(key: BlockKey, dataset: String, atMs: Long) = refused(key, WorseNote(dataset, v1, atMs))

    @Test
    fun whatIsWrittenIsReadAgain() {
        val l = BlockLedger(file)
        l.failed(map, "10.0.2.2_8765", v1)
        l.failed(map, "10.0.2.2_8765", v1)
        l.refused(dem, WorseNote("s", v2, 77))
        l.failed(dem, "other", BlockVersion())
        l.kept(dem, "s", v1)
        l.kept(map, "kept", v2)
        fun check(l: BlockLedger) {
            assertEquals(Facts(2, v1), l.of(map, "10.0.2.2_8765"))
            assertEquals(Facts(), l.of(map, "s"), "each dataset by itself")
            assertEquals(Facts(0, null, v2 to 77L, v1), l.of(dem, "s"))
            assertEquals(Facts(kept = v2), l.of(map, "kept"))
            assertEquals(listOf(true, false, false), listOf(l.isKept(map, "kept", v2), l.isKept(map, "kept", v1), l.isKept(map, "s", v2)))
            assertEquals(WorseNote("s", v2, 77), l.worse(dem, "s"))
            assertNull(l.worse(map, "10.0.2.2_8765"))
            assertEquals(Facts(1, BlockVersion()), l.of(dem, "other"))
        }
        check(l)
        check(BlockLedger(file))
        l.kept(map, "kept", null)
        assertEquals(Facts(), BlockLedger(file).of(map, "kept"))
        l.committed(map, "10.0.2.2_8765")
        assertEquals(Facts(), BlockLedger(file).of(map, "10.0.2.2_8765"))
        l.retain { it == map }
        assertEquals(Facts(), BlockLedger(file).of(dem, "s"))
    }

    @Test
    fun threeFailedRunsHoldABlockBackUntilATapOrAnotherVersion() {
        val l = BlockLedger(file)
        repeat(3) {
            assertFalse(l.isHeldBack(map, "s", v1))
            l.failed(map, "s", v1)
        }
        l.refused(dem, WorseNote("s", v1, 1))
        assertTrue(BlockLedger(file).isHeldBack(map, "s", v1))
        assertFalse(l.isHeldBack(map, "s", v2))
        l.failed(map, "s", v2)
        assertEquals(1, l.of(map, "s").failedRuns, "another version begins anew")
        repeat(2) { l.failed(map, "s", v2) }
        assertTrue(l.isHeldBack(map, "s", v2))
        l.clear { it == dem }
        assertTrue(l.isHeldBack(map, "s", v2), "another area's tap")
        l.clear { true }
        assertFalse(BlockLedger(file).isHeldBack(map, "s", v2))
        assertNotNull(l.worse(dem, "s"), "a tap does not ask again for what was worse")
    }

    /** Three runs in which a source refused all that was asked for an area hold back all of it that is still due. */
    @Test
    fun aRefusedAreaIsCountedByItself() {
        val l = BlockLedger(file)
        assertEquals(1, l.refusedAll("a", "s", v1))
        assertEquals(2, BlockLedger(file).refusedAll("a", "s", v1), "over a restart")
        val m = BlockLedger(file)
        assertEquals(listOf(1, 1, 1), listOf(m.refusedAll("b", "s", v1), m.refusedAll("a", "t", v1), m.refusedAll("a", "s", v2)), "another area, another source, another version")
        assertEquals(2, m.refusedAll("a", "s", v2))
        m.gave("a", "s")
        assertEquals(1, BlockLedger(file).refusedAll("a", "s", v2), "something came")
        BlockLedger(file).let { it.clear("b") { false }; assertEquals(1, it.refusedAll("b", "s", v1), "a tap") }
        BlockLedger(file).let { n -> n.retain({ it != "a" }) { true }; assertEquals(1, n.refusedAll("a", "t", v1), "the area went") }
        m.holdBack(listOf(map, dem), "s", v2)
        BlockLedger(file).let { n ->
            assertTrue(n.isHeldBack(map, "s", v2) && n.isHeldBack(dem, "s", v2) && !n.isHeldBack(dem, "s", v1))
            n.clear("a") { it == dem }
            assertTrue(n.isHeldBack(map, "s", v2) && !n.isHeldBack(dem, "s", v2))
        }
    }

    /** Lines torn at every length, and lines that are none: the others stand, and what is written next is read. */
    @Test
    fun aTornLineCostsItselfAlone() {
        val l = BlockLedger(file)
        l.failed(map, "s", v1)
        val one = file.length().toInt()
        l.noted(dem, "s", 5)
        val all = file.readBytes()
        for (n in 0..all.size) {
            file.writeBytes(all.copyOf(n))
            val torn = BlockLedger(file)
            assertEquals(if (n < one) Facts() else Facts(1, v1), torn.of(map, "s"), "$n bytes")
            assertEquals(if (n < all.size) Facts() else Facts(worse = v1 to 5L), torn.of(dem, "s"), "$n bytes")
            torn.noted(dem, "t", 6)
            val again = BlockLedger(file)
            assertEquals(Facts(worse = v1 to 6L), again.of(dem, "t"), "$n bytes, and written after")
            assertEquals(torn.of(map, "s"), again.of(map, "s"), "$n bytes")
        }
        file.writeText("no line\n[]\n[\"osm\",11,9999,1,\"s\",1,null,null]\n[\"peaks\",1,0,0,\"s\",1,null,null]\n" + String(all))
        assertEquals(Facts(1, v1), BlockLedger(file).of(map, "s"))
    }

    @Test
    fun theFileIsWrittenAnewOnceHalfOfItIsOutOfDate() {
        val r = Random(573)
        val l = BlockLedger(file)
        val facts = HashMap<BlockKey, Facts>()
        repeat(2_000) { n ->
            val key = BlockKey(BlockLayer.MAP, 11, 300 + r.nextInt(5), 700 + r.nextInt(5))
            if (r.nextInt(4) == 0) { l.committed(key, "s"); facts[key] = Facts() } else { l.noted(key, "s", n + 1L); facts[key] = Facts(worse = v1 to n + 1L) }
        }
        assertTrue(file.readLines().size <= BlockLedger.LEAST_LINES, "${file.readLines().size} lines for 25 blocks")
        val again = BlockLedger(file)
        for ((key, f) in facts) assertEquals(f, again.of(key, "s"), "$key")
        // Many blocks, one line each, are not written over and over.
        var anew = 0
        val large = BlockLedger(File(dir, "large")) { s, _ -> if (s == BlockLedger.Step.REWRITE) anew++ }
        for (x in 0 until 1_000) large.noted(BlockKey(BlockLayer.MAP, 11, x, 1), "s", 1)
        assertEquals(0, anew)
    }

    @Test
    fun aKillLosesNoMoreThanTheLineInHand() {
        // A ledger whose next change writes it anew.
        fun full(at: File, step: (BlockLedger.Step, File) -> Unit) = BlockLedger(at, step).also { l -> repeat(BlockLedger.LEAST_LINES) { l.noted(map, "s", it + 1L) } }
        for (stop in BlockLedger.Step.entries) {
            val at = File(dir, "killed-$stop")
            var armed = false
            val l = full(at) { s, _ -> if (armed && s == stop) throw Killed() }
            armed = true
            val killed = runCatching { l.failed(dem, "s", v1); l.failed(dem, "s", v1) }.exceptionOrNull()
            assertTrue(killed is Killed, "$stop")
            val again = BlockLedger(at)
            assertEquals(BlockLedger.LEAST_LINES.toLong(), again.of(map, "s").worse?.second, "$stop")
            assertTrue(again.of(dem, "s").failedRuns <= 1, "$stop")
            assertEquals(listOf(at.name), dir.listFiles()!!.map { it.name }.filter { it.startsWith(at.name) }, "$stop")
        }
    }

    @Test
    fun whileItCannotBeWrittenTheFactsHoldInMemory() {
        var refused = false
        val l = BlockLedger(file) { _, _ -> if (refused) throw IOException("ENOSPC") }
        l.failed(map, "s", v1)
        refused = true
        l.failed(map, "s", v1)
        l.noted(dem, "s", 3)
        assertEquals(2, l.of(map, "s").failedRuns)
        assertEquals("ENOSPC", l.trouble)
        assertEquals(1, BlockLedger(file).of(map, "s").failedRuns)
        // The next write that succeeds has all of it.
        refused = false
        l.noted(dem, "s", 4)
        assertNull(l.trouble)
        val again = BlockLedger(file)
        assertEquals(2 to 4L, again.of(map, "s").failedRuns to again.of(dem, "s").worse?.second)
    }
}
