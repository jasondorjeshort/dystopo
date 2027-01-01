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

    /** T625: an Update that its tap did not get done is known until it is done, tapped for something else, or cancelled. */
    @Test
    fun anUpdateThatIsNotDoneIsRemembered() {
        fun after(vararg steps: (Asks) -> Unit): Boolean {
            file.delete()
            for (s in steps) s(asks()) // each in a new process
            return asks().isUpdating("a")
        }
        val update = { x: Asks -> x.tap("a", update = true); Unit }
        val spent = { x: Asks -> assertTrue(x.drop("a", x.of("a"), unfinished = true)) }
        assertFalse(after({ x -> x.tap("a") }))
        assertFalse(after({ x -> x.tap("a", update = false) }, spent))
        assertTrue(after(update))
        assertTrue(after(update, spent))
        assertTrue(after(update, { x -> x.drop("a", x.of("a")) }), "the area is whole, as it was all the time")
        assertTrue(after(update, spent, { x -> x.tap("a") }, spent), "Continue goes on with it, as often as it takes")
        assertFalse(after(update, spent, { x -> x.tap("a", update = false) }), "a Save")
        assertFalse(after(update, spent, { x -> x.tap("a", update = false) }, spent))
        assertFalse(after(update, { x -> x.drop("a", x.of("a"), done = true) }))
        assertFalse(after(update, spent, { x -> x.end("a") }))
        assertFalse(after(update, { x -> x.end("a") }))
        assertFalse(after(update, spent, { x -> x.rename("a", "b"); assertTrue(asks().isUpdating("b")) }))
    }

    /** T625: the taps of a build that renewed with every tap renew as they did. */
    @Test
    fun aTapOfABuildBeforeUpdatesIsAnUpdates() {
        file.writeText("""{"version":1,"taps":[{"area":"a","at":1,"by":"user","spent":{"$host":[5,10,10]}}],"ended":{"row":"b"}}""")
        val x = asks()
        assertTrue(x.of("a")!!.update)
        assertEquals(5, x.of("a")!!.spent.getValue(host).tiles)
        assertTrue(x.hasEnded("row"))
        assertFalse(x.isUpdating("other"))
        x.tap("other", update = false) // the file is written anew
        assertEquals(listOf(true, false), listOf("a", "other").map { asks().of(it)!!.update })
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

    // T573b: a roads row that a user's tap brought spends that tap's grant.

    /** Every request that [area]'s tap still allows, each answered with [bytes]. */
    private fun Asks.spend(area: String, bytes: Long = 1_000, most: Long = Long.MAX_VALUE): Long {
        var n = 0L
        while (n < most && take(area, host)) { n++; got(area, host, bytes) }
        return n
    }

    @Test
    fun whatATapBringsSpendsItsGrant() {
        val a = asks()
        a.tap("a")
        a.tap("row", Asks.By.APP, with = "a")
        assertEquals(1_000L, a.spend("a", most = 1_000))
        assertEquals(500L, a.spend("row", most = 500))
        // After a kill they still share it, and what was written ahead is lost to both.
        val b = asks()
        assertEquals("a", b.of("row")!!.with)
        val rest = b.spend("row", most = 700) + b.spend("a") + b.spend("row")
        assertTrue(rest in AreaLimit.DIRECT_MAX_TILES - 1_500 - Asks.TILES_AHEAD..AreaLimit.DIRECT_MAX_TILES - 1_500, "$rest")
        for (x in listOf(b, asks())) assertEquals(listOf(false, false, true, true), listOf(x.left("a", host), x.left("row", host), x.outOfTiles("a", host), x.outOfTiles("row", host)))
        // The area is done: that gives the row nothing. The next tap on it takes the row along, where it stood in the queue.
        val at = b.of("row")!!.atMs
        assertTrue(b.drop("a"))
        for (x in listOf(b, asks())) assertFalse(x.take("row", host))
        clock = 9_000
        b.tap("a")
        assertEquals(listOf("row" to at, "a" to 9_000L), b.all.map { it.area to it.atMs })
        assertEquals(AreaLimit.DIRECT_MAX_TILES, b.spend("a", most = 1) + b.spend("row"))
        assertFalse(b.take("a", host))
    }

    /** The countries are looked up while the area's download runs, which may be over by then; and an answer may come after a cancel. */
    @Test
    fun aRowThatComesLateFindsTheGrantAsItIs() {
        val a = asks()
        a.tap("a")
        assertEquals(2_000L, a.spend("a", most = 2_000))
        assertTrue(a.drop("a"))
        a.tap("row", Asks.By.APP, with = "a")
        assertEquals(AreaLimit.DIRECT_MAX_TILES - 2_000, a.spend("row"))
        a.tap("a")
        assertTrue(a.take("a", host))
        a.drop("a")
        a.got("a", host, AreaLimit.DIRECT_MAX_BYTES)
        assertFalse(a.left("row", host), "its bytes were of the same grant")
        assertFalse(asks().left("row", host))
    }

    /** A Get on the row itself is a tap of its own. */
    @Test
    fun aTapOnTheRowHasItsOwnGrant() {
        val a = asks()
        a.tap("a")
        a.tap("row", Asks.By.APP, with = "a")
        a.spend("a")
        assertFalse(a.left("row", host))
        assertEquals(null to Asks.By.USER, a.tap("row").let { it.with to it.by })
        assertEquals(AreaLimit.DIRECT_MAX_TILES, a.spend("row"))
        assertFalse(a.left("a", host))
        a.tap("a")
        assertFalse(a.left("row", host), "nor does it go on with the area's next one")
    }

    @Test
    fun aRenamedAreaKeepsWhatItBrought() {
        for (done in listOf(false, true)) {
            file.delete()
            val a = asks()
            a.tap("a")
            a.tap("row", Asks.By.APP, with = "a")
            a.spend("a", most = 2_900)
            if (done) a.drop("a")
            a.rename("a", "a2")
            for (x in listOf(a, asks())) assertEquals("a2", x.of("row")!!.with)
            assertEquals(100L, a.spend("row"))
            a.tap("a2")
            assertTrue(a.left("row", host) && asks().left("row", host))
        }
    }

    /** A cancel or a Remove of an area ends what its tap brought, in one write; the next tap on it asks for that again. */
    @Test
    fun whatATapBroughtEndsWithIt() {
        var writes = 0
        val a = asks { s, _ -> if (s == Asks.Step.RENAME) writes++ }
        a.tap("a")
        a.tap("row", Asks.By.APP, with = "a")
        a.tap("own", Asks.By.APP, with = "a")
        a.tap("own") // by Get
        a.tap("late", Asks.By.APP, with = "a")
        a.drop("late", unfinished = true) // three failures
        a.tap("done", Asks.By.APP, with = "a")
        a.drop("done")
        assertEquals(listOf("row"), a.brought("a"))
        writes = 0
        assertTrue(a.end("a"))
        assertEquals(1, writes)
        for (x in listOf(a, asks())) {
            assertEquals(listOf("own"), x.all.map { it.area })
            assertEquals(listOf(true, true, false, false), listOf("row", "late", "done", "own").map(x::hasEnded))
        }
        val b = asks()
        clock = 5_000
        b.tap("a")
        for (x in listOf(b, asks())) {
            assertEquals(setOf("own" to null, "row" to "a", "late" to "a", "a" to null), x.all.map { it.area to it.with }.toSet())
            assertEquals(emptyList(), x.endedBy("a"))
        }
        assertEquals(AreaLimit.DIRECT_MAX_TILES, b.spend("a", most = 1) + b.spend("row"))
        // A row that is cancelled itself is asked for by nothing but its own tap.
        b.end("a")
        b.end("row")
        b.tap("a")
        assertNull(b.of("row"))
    }

    /** T573c: a row is known to have come with an area, after a cancel of its own too, until it is asked for by itself or leaves the list. */
    @Test
    fun aRowCameWithAnAreaUntilItIsAskedForByItself() {
        val a = asks()
        a.tap("a")
        for (row in listOf("row", "late", "shut", "gone")) a.tap(row, Asks.By.APP, with = "a")
        a.tap("own")
        fun came(x: Asks) = listOf("row", "late", "shut", "gone", "own", "a", "never").filter(x::cameWith)
        assertEquals(listOf("row", "late", "shut", "gone"), came(a))
        a.drop("late", unfinished = true)
        a.end("shut")
        a.end("gone", left = true)
        for (x in listOf(a, asks())) assertEquals(listOf("row", "late", "shut"), came(x))
        assertFalse(a.hasEnded("shut"), "cancelled by itself: no area's tap begins it again")
        a.end("a")
        for (x in listOf(a, asks())) assertEquals(listOf("row", "late", "shut"), came(x))
        a.tap("a")
        assertEquals(setOf("own", "a", "row", "late"), a.all.map { it.area }.toSet())
        assertEquals(listOf("row", "late", "shut"), came(a))
        a.tap("shut")
        a.tap("row")
        for (x in listOf(a, asks())) assertEquals(listOf("late"), came(x))
    }

    /** Brought by two, it spends the grant of the one tapped last, and goes on with the other's when that one ends. */
    @Test
    fun aRowThatTwoBroughtGoesOnWithTheOther() {
        for (first in listOf(true, false)) {
            file.delete()
            val a = asks()
            a.tap("a")
            a.tap("row", Asks.By.APP, with = "a")
            assertEquals(2_000L, a.spend("row", most = 2_000))
            clock += 1_000
            a.tap("b")
            assertEquals(500L, a.spend("b", most = 500))
            a.tap("row", Asks.By.APP, with = "b")
            a.tap("row", Asks.By.APP, with = "b")
            for (x in listOf(a, asks())) assertEquals(listOf("b", "a"), x.of("row")!!.broughtBy)
            assertEquals(emptyList(), a.brought("a") + a.brought("b"))
            assertEquals(100L, a.spend("row", most = 100))
            val (goes, stays) = if (first) "a" to "b" else "b" to "a"
            assertTrue(a.end(goes))
            for (x in listOf(a, asks())) assertEquals(listOf(stays), x.of("row")!!.broughtBy)
            assertEquals(if (first) 2_400L else 1_000L, a.spend("row"), "what is left of $stays's grant")
            assertFalse(asks().left("row", host))
            assertEquals(listOf("row"), a.brought(stays))
        }
        // The next tap on either gives it a grant again.
        file.delete()
        val a = asks()
        a.tap("a")
        a.tap("b")
        a.tap("row", Asks.By.APP, with = "a")
        a.tap("row", Asks.By.APP, with = "b")
        a.spend("row")
        a.tap("a")
        assertEquals(listOf("a", "b"), a.of("row")!!.broughtBy)
        assertTrue(a.left("row", host))
    }

    /** One grant's figure is never laid over another's. */
    @Test
    fun aRenameOntoAnAreaWithATapLeavesItsFigure() {
        val a = asks()
        a.tap("b")
        assertEquals(100L, a.spend("b", most = 100))
        a.tap("a")
        assertEquals(2_900L, a.spend("a", most = 2_900))
        a.drop("a")
        a.rename("a", "b")
        assertTrue(a.spend("b") in AreaLimit.DIRECT_MAX_TILES - 100 - Asks.TILES_AHEAD..AreaLimit.DIRECT_MAX_TILES - 100, "it has its own")
        // And what was known of one that has none now goes, whether the other had a tap in this process or not.
        a.drop("b")
        a.rename("never", "b")
        a.tap("row", Asks.By.APP, with = "b")
        assertEquals(AreaLimit.DIRECT_MAX_TILES, a.spend("row"))
    }

    @Test
    fun aTapOfABuildBeforeThatHasItsOwn() {
        file.writeText("""{"version":1,"taps":[{"area":"row","at":1,"by":"app","spent":{"$host":[5,10,10]}}]}""")
        assertNull(asks().of("row")!!.with)
        assertTrue(asks().take("row", host))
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
