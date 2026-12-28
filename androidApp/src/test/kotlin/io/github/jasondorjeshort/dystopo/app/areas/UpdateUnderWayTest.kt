package io.github.jasondorjeshort.dystopo.app.areas

import io.github.jasondorjeshort.dystopo.app.ServedTiles
import io.github.jasondorjeshort.dystopo.app.TileAnswers
import io.github.jasondorjeshort.dystopo.app.TileResult
import io.github.jasondorjeshort.dystopo.app.terrain.TerrainRead
import io.github.jasondorjeshort.dystopo.areas.AreaOfInterest
import io.github.jasondorjeshort.dystopo.areas.AreaShape
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** T574: an Update of a finished area leaves its record "done"; what draws from its tiles knows of the pass all the same ([changing]). A box at Mount Rainier, public. */
internal class UpdateUnderWayTest {
    private val dir: File = Files.createTempDirectory("update-under-way").toFile()

    @AfterTest
    fun cleanup() { dir.deleteRecursively() }

    private var job: AreaDownload.Job? = null
    private val jobs = LoopJobs(LoopProgress({ null }), object : LoopJobs.Around {
        override val source = "home"
        override fun begins(j: AreaDownload.Job) { job = j }
        override fun renewed(r: Areas.Record, newElevation: Boolean, gone: Set<String>) = Unit
        override fun contours(j: AreaDownload.Job) = Unit
        override fun over(j: AreaDownload.Job, r: Areas.Record?, end: Reconciler.Ended) = Unit
        override fun lookAgain() = Unit
        override fun follow(id: String, done: Boolean, next: () -> Unit) = next()
        override fun wake() = Unit
        override fun counted() = Unit
    })
    private val versions = mapOf("home" to mapOf("osm" to "v1"))
    private val book = LoopRecordsTest.Book().also {
        it.all = listOf(Areas.Record("a", "Rainier", AreaOfInterest(AreaShape.Box(-121.80, 46.83, -121.72, 46.88), 8, 14, demMaxZoom = 11), 5L, state = "done", versions = versions))
    }
    private val asks = Asks(File(dir, "asks"), now = { 1_000_000L })
    private val loop = LoopRecordsTest.App(book).let { app ->
        LoopRecords(book, object : LoopApp by app {
            override fun began(r: Areas.Record, cause: Reconciler.Cause) = jobs.began(r, cause)
            override fun ended(id: String, r: Areas.Record?, end: Reconciler.Ended, auto: Boolean) = jobs.ended(id, r, end)
        }, asks) { 1_000_000L }
    }

    /** As [AreaDownload.at]. */
    private val at: String? get() = job?.takeIf { it.running }?.id

    /** A pass over the area, for a tap or by itself; [during] while it runs. */
    private fun pass(tap: Boolean, during: () -> Unit) {
        val t = if (tap) asks.tap("a") else null
        val a = loop.list()!!.areas.single()
        assertTrue(loop.began(a, t))
        assertEquals("done", book.one().state, "nothing of it is missing")
        during()
        loop.ended(a, Reconciler.Ended(Reconciler.Reason.DONE, t, 0, 0, 9, 0, 9, false, null))
        assertEquals("done", book.one().state)
    }

    @Test
    fun theMapsTilesHaveTagsWhileAnUpdateRunsAndNoneAfterIt() {
        var stored = 1L
        val answers = TileAnswers(
            ServedTiles(), { stored }, { book.all.any { changing(it, at) } }, { null }, { _, _ -> listOf(ServedTiles.Copy("home/osm@v1", ServedTiles.Of.AREA)) },
            { _, _ -> ServedTiles.tag("home/osm@v1", listOf(stored)) }, {},
        )
        fun ask(has: String? = null) = answers.answer("osm", 14, 2650, 5776, has) { TileResult(200, "application/x-protobuf", byteArrayOf(1)) }
        for (tap in listOf(true, false)) {
            assertNull(ask().headers["ETag"], "before it")
            pass(tap) {
                val tag = assertNotNull(ask().headers["ETag"], "tap $tap")
                assertEquals(304, ask(tag).status)
                stored++ // the block it lies in is replaced
                assertEquals(200, ask(tag).status)
            }
            assertNull(ask().headers["ETag"], "after it")
        }
    }

    @Test
    fun aKeptViewIsReadAgainOnceAfterAnUpdateNotForEveryBlockItReplaces() {
        var rewritten = 3L
        fun now() = TerrainRead.Epoch(1, network = false, areas = book.all.map { TerrainRead.AreaMark.of(it, at) }, rewritten = rewritten)
        for (tap in listOf(true, false)) {
            val before = now()
            assertFalse(before.stale(now(), complete = true))
            pass(tap) {
                repeat(3) {
                    rewritten++
                    assertFalse(before.stale(now(), complete = true), "tap $tap, block $it")
                }
            }
            assertTrue(before.stale(now(), complete = true), "it is over")
            assertFalse(now().stale(now(), complete = true), "once")
        }
        val before = now()
        pass(tap = false) {}
        assertFalse(before.stale(now(), complete = true), "a refresh that replaced nothing")
    }
}
