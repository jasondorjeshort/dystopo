package io.github.jasondorjeshort.dystopo.app.areas

import io.github.jasondorjeshort.dystopo.areas.AreaLimit
import java.io.File
import java.io.IOException
import java.nio.file.Files
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** T573a (ADR 0089, invariant 10): [Asks]: the taps outlive the process, and one tap never allows more than its grant. */
class AsksTest {
    private val dir: File = Files.createTempDirectory("asks").toFile()
    private val file = File(dir, "asks.json")
    private var clock = 1_000L
    private val host = "tiles.example"

    @AfterTest
    fun cleanup() {
        dir.deleteRecursively()
    }

    private class Killed : Error("killed")

    private fun asks(step: (Asks.Step, File) -> Unit = { _, _ -> }) = Asks(file, now = { clock }, step = step)

    @Test
    fun tapsOutliveTheProcessInTheirOrder() {
        asks().tap("b")
        clock = 2_000
        asks().tap("a", Asks.By.APP)
        clock = 3_000
        val a = asks()
        assertEquals(listOf("b", "a"), a.all.map { it.area })
        assertEquals(Asks.By.APP, a.of("a")!!.by)
        a.tap("b") // once more: it waits behind the other now
        assertEquals(listOf("a", "b"), asks().all.map { it.area })
        a.rename("a", "a2")
        assertEquals(listOf("a2", "b"), asks().all.map { it.area })
        assertTrue(a.drop("a2"))
        assertTrue(a.drop("never"))
        assertEquals(listOf("b"), asks().all.map { it.area })
        // Made while the clock was ahead: it counts as made now, and later ones wait behind it.
        clock = 9_000_000
        a.tap("ahead")
        clock = 4_000
        assertEquals(listOf(3_000L, 4_000L), asks().all.map { it.atMs })
    }

    @Test
    fun aFileThatCannotBeReadIsNoTap() {
        asks().tap("a")
        val good = file.readText()
        for (bad in listOf("", "[]", "{", good.dropLast(4), good.replace("\"version\":1", "\"version\":2"), good.replace("user", "someone"), good.replace("\"at\"", "\"when\""))) {
            file.writeText(bad)
            assertEquals(emptyList(), asks().all, bad)
            assertFalse(asks().take("a", host), bad)
        }
        file.writeText(good)
        assertEquals("a", asks().all.single().area)
    }

    /** Requests answered out of order, a process killed now and then at any step or request: over all of it one tap keeps to its grant. */
    @Test
    fun aTapOverManyKillsKeepsToItsGrant() {
        for (seed in 1..12) {
            val r = Random(seed)
            val most = if (seed % 2 == 0) 200_000 else 6_000 // the bytes end it, or the tiles
            var requests = 0L
            var bytes = 0L
            file.delete()
            asks().tap("a")
            var kills = 0
            var over = false
            while (!over) {
                var steps = 0
                val killAt = 1 + r.nextInt(40)
                val a = asks { _, _ -> if (++steps == killAt) throw Killed() }
                val underWay = ArrayDeque<Long>()
                try {
                    while (true) {
                        if (underWay.size < Asks.IN_FLIGHT && a.take("a", host)) {
                            requests++
                            underWay += (most / 2 + r.nextInt(most / 2)).toLong()
                            if (r.nextInt(900) == 0) throw Killed()
                        } else if (underWay.isEmpty()) { over = true; break }
                        if (underWay.size == Asks.IN_FLIGHT || r.nextBoolean() || !a.left("a", host)) underWay.removeFirstOrNull()?.let { bytes += it; a.got("a", host, it) }
                    }
                } catch (e: Killed) {
                    kills++
                    bytes += underWay.sum() // what was under way did arrive, and nobody counted it
                }
            }
            assertTrue(kills > 0, "seed $seed")
            assertTrue(requests <= AreaLimit.DIRECT_MAX_TILES, "seed $seed: $requests requests")
            assertTrue(bytes <= AreaLimit.DIRECT_MAX_BYTES, "seed $seed: $bytes bytes")
            assertFalse(asks().take("a", host), "seed $seed: spent for good")
            asks().tap("a")
            assertTrue(asks().take("a", host), "seed $seed: the next tap has a grant of its own")
        }
    }

    /** The app asks for an area that the user tapped: the tap stays the user's, with what it has spent. */
    @Test
    fun aTapByTheAppTakesNoOthersPlace() {
        val a = asks()
        a.tap("a")
        while (a.take("a", host)) Unit
        clock = 5_000
        assertEquals(Asks.By.USER, a.tap("a", Asks.By.APP).by)
        for (b in listOf(a, asks())) {
            assertEquals(1_000L to Asks.By.USER, b.all.single().let { it.atMs to it.by })
            assertFalse(b.take("a", host), "no grant of its own")
        }
        // Nor does it renew one of its own; the user's tap takes the place of either.
        a.tap("roads", Asks.By.APP)
        while (a.take("roads", host)) Unit
        a.tap("roads", Asks.By.APP)
        assertFalse(a.take("roads", host))
        assertEquals(Asks.By.USER, a.tap("roads").by)
        assertTrue(a.take("roads", host))
    }

    /** Undisturbed the whole grant is there to be used. */
    @Test
    fun aTapGetsAllOfItsGrant() {
        val a = asks()
        a.tap("a")
        a.tap("roads", Asks.By.APP)
        var n = 0L
        while (a.take("a", host)) { n++; a.got("a", host, 1_000); a.counted("a", "heights.example", 90_000) }
        assertEquals(AreaLimit.DIRECT_MAX_TILES, n)
        assertFalse(a.left("a", host))
        assertTrue(a.left("a", "other.example"), "each host by itself")
        assertTrue(a.take("roads", host), "and each tap")
        assertEquals(AreaLimit.DIRECT_MAX_TILES, asks().of("a")!!.spent.getValue(host).tiles)
        assertFalse(a.take("nobody", host), "no tap, no request")
        // By bytes: it stops with room for what is under way.
        a.tap("b")
        var bytes = 0L
        while (a.take("b", host)) { bytes += 250_000; a.got("b", host, 250_000) }
        assertTrue(bytes in AreaLimit.DIRECT_MAX_BYTES - 2_000_000 until AreaLimit.DIRECT_MAX_BYTES, "$bytes")
    }

    @Test
    fun nothingIsAskedWhileTheCountCannotBeWritten() {
        var refused = false
        val a = asks { _, _ -> if (refused) throw IOException("ENOSPC") }
        a.tap("a")
        assertTrue(a.take("a", host))
        refused = true
        val covered = a.of("a")!!.spent.getValue(host).tiles
        var n = 1L
        while (a.take("a", host)) n++
        assertEquals(covered, n, "what the file covers, and no more")
        assertFailsWith<IOException> { a.tap("b") }
        assertNull(a.of("b"), "a tap that is not stored is none")
        assertFailsWith<IOException> { a.rename("a", "c") }
        assertEquals("a", a.all.single().area)
        assertFalse(a.drop("a"), "said, so that the next start's look at it surprises nobody")
        refused = false
        a.tap("a")
        assertTrue(a.take("a", host))
    }
}
