package io.github.jasondorjeshort.dystopo.app.areas

import io.github.jasondorjeshort.dystopo.areas.AreaOfInterest
import io.github.jasondorjeshort.dystopo.areas.AreaPoint
import io.github.jasondorjeshort.dystopo.areas.AreaShape
import io.github.jasondorjeshort.dystopo.areas.WantStore
import io.github.jasondorjeshort.dystopo.packs.Sha256
import java.io.File
import kotlin.math.round
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * T573c: releases to v0.1.60 gave an area an id that its shape no longer has once it is read back, so a tap on its row made a second area of the
 * same ground and the row stayed unfinished. A row goes by its own id, and who asks for the ground anew finds it. Public places only.
 */
class RecordIdTest {
    private val drawn = AreaOfInterest.around(AreaPoint(46.853, -121.76), 25_000.0, name = "Rainier")
    private val area = AreaOfInterest.parse(drawn.json())
    private fun rec(id: String, a: AreaOfInterest = area, state: String = "partial", createdAt: Long = 1L) =
        Areas.Record(id = id, name = "Rainier", area = a, createdAt = createdAt, pinned = true, state = state, source = "home", blocksOnly = true)

    /** The id that v0.1.60 gave the circle [a] when it was drawn. */
    private fun idOfV060(a: AreaOfInterest): String {
        fun s(d: Double) = (round(d * 1e6) / 1e6).toString()
        val g = a.shape as AreaShape.Polygon
        val text = "polygon:${s(g.bufferM)}:" + g.rings.joinToString("|") { r -> r.joinToString(";") { s(it.lat) + "," + s(it.lon) } } + ":${a.minZoom}-${a.maxZoom}"
        return "a" + Sha256.hex(text.encodeToByteArray()).take(16)
    }

    /** As an earlier release wrote it, and as the tap on it made another. */
    private val stuck = rec(idOfV060(drawn))
    private val twin = rec(area.id, state = "done", createdAt = 2L)

    /** Continue, Retry and Update, as the rows and the routes make them: each on a row as v0.1.60 left it. */
    private fun act(row: Areas.Record) {
        val book = LoopRecordsTest.Book().also { it.all = listOf(row) }
        val tapped = ArrayList<String>()
        val asks = Asks(File.createTempFile("asks", ".json").also { it.delete(); it.deleteOnExit() }, now = { 9L })
        val taps = LoopTaps(book, LoopRecordsTest.App(book), LoopRecords(book, LoopRecordsTest.App(book), asks) { 9L }) { id, _, _, _ -> tapped.add(id) }
        taps.start(askedRecord(recordFor(book.all, row.area, row.id), row.area, row.name, "home", 9L))
        assertEquals(listOf(row.id), book.all.map { it.id }, "one row, the one that was there")
        assertEquals(listOf(row.id), tapped)
    }

    @Test
    fun continueGoesOnWithTheRowItIsOn() = act(stuck.copy(blocksOnly = false, bytes = 5, versions = mapOf("home" to mapOf("osm" to "v1"))))

    @Test
    fun retryTriesTheRowItIsOn() = act(stuck.copy(blocksOnly = false, state = "failed", error = "no answer"))

    @Test
    fun updateRenewsTheRowItIsOn() = act(stuck.copy(blocksOnly = false, state = "done", bytes = 5, versions = mapOf("home" to mapOf("osm" to "v0"))))

    @Test
    fun aRowIsAskedForUnderItsOwnId() {
        assertNotEquals(stuck.id, stuck.area.id)
        for (list in listOf(listOf(stuck), listOf(stuck, twin), listOf(twin, stuck))) {
            val r = askedRecord(recordFor(list, stuck.area, stuck.id), stuck.area, stuck.name, "home", 9L)
            assertEquals(listOf<Any>(stuck.id, 1L), listOf(r.id, r.createdAt), "${list.map { it.id }}")
            assertEquals(twin.id, recordFor(listOf(stuck, twin), twin.area, twin.id)?.id)
        }
    }

    @Test
    fun theSameGroundAskedForAnewFindsTheRowThatStands() {
        assertEquals(stuck.id, recordFor(listOf(stuck), area)?.id)
        assertEquals(stuck.id, askedRecord(recordFor(listOf(stuck), area), area, "New name", "home", 9L).id)
        assertEquals(twin.id, recordFor(listOf(stuck, twin), area)?.id, "with both there the one of that id")
        // Another detail, another place, a map in a file and an area only a newer app reads are none of it.
        assertNull(recordFor(listOf(stuck), area.withZooms(8, 13)))
        assertNull(recordFor(listOf(stuck), area.withZooms(8, 15, 13)))
        assertNull(recordFor(listOf(stuck), AreaOfInterest.around(AreaPoint(46.853, -121.75), 25_000.0)))
        assertNull(recordFor(listOf(stuck.copy(pack = "rainier")), area))
        assertNull(recordFor(emptyList(), area))
    }

    /** T575: a tap on a row that has left the list starts nothing, be there another of the same ground or not ([LoopTaps.CHANGED]). */
    @Test
    fun aRowThatIsGoneIsNotAskedForAgain() {
        assertNull(recordFor(listOf(twin), stuck.area, stuck.id))
        assertNull(recordFor(emptyList(), stuck.area, stuck.id))
    }

    /** T575: the editor opened on such a row and saved as it is: the row stays, with its id, so its manifest does too. */
    @Test
    fun anEditThatChangesNothingLeavesTheRowItsId() {
        val form = EditForm.of(stuck.stored.shape)!!
        for (list in listOf(listOf(stuck), listOf(stuck, twin))) for (row in list) {
            val e = AreaEdit(row, editedArea(row.stored, form, form, null)) { error("nothing is counted") }
            assertEquals(listOf<Any>(false, false, row.id), listOf(e.changed, e.fetches, e.id))
            assertFalse(isTaken(list, e))
        }
        // Added detail that waits, chosen again: that row's own Start, although the other has the detail too.
        val waits = stuck.copy(state = "done", raise = Areas.Record.Raise(8, 12, null, deferred = true))
        val start = AreaEdit(waits, area) { true }
        assertEquals(listOf<Any>(true, stuck.id), listOf(start.changed, start.id))
        assertFalse(isTaken(listOf(waits, twin), start))
    }

    /** T575: an edit of the row or of its twin is that one's alone, and no edit makes a second row of one ground. */
    @Test
    fun anEditOfEitherOfTheTwoLeavesTheOther() {
        val less = area.withZooms(8, 12)
        for ((row, other) in listOf(stuck to twin, twin to stuck)) {
            val e = AreaEdit(row, less) { false }
            assertFalse(isTaken(listOf(stuck, twin), e))
            val (next, n) = rekeyedList(listOf(stuck, twin), row.id, less) { e.record(it, it.name, raise = false) }
            assertEquals(less.id, n.id)
            assertEquals(setOf(less.id, other.id), next.map { it.id }.toSet())
            // Then the other to the same: refused in the editor and at Save.
            val second = AreaEdit(other, less) { false }
            assertTrue(isTaken(next, second))
            assertEquals(DETAIL_TAKEN, assertFailsWith<IllegalStateException> { rekeyedList(next, other.id, less) { second.record(it, it.name, raise = false) } }.message)
        }
        // A third area made the same as a row whose id is not its ground's.
        val third = rec("third", less)
        assertTrue(isTaken(listOf(stuck, third), AreaEdit(third, area) { false }))
        assertEquals(DETAIL_TAKEN, assertFailsWith<IllegalStateException> { rekeyedList(listOf(stuck, third), third.id, area) { it } }.message)
    }

    /** Both stay as they are, also over a start; and each has a want of its own. */
    @Test
    fun aRowAndItsTwinBothStay() {
        val book = WantBook(Random(3))
        assertTrue(book.sync(listOf(stuck, twin)))
        assertNotEquals(book.localIdOf(stuck.id), book.localIdOf(twin.id))
        val again = WantBook(Random(4))
        val read = again.adopt(WantStore.decode(book.store.encode()))
        assertEquals(setOf(stuck.id to "partial", twin.id to "done"), read.map { it.id to it.state }.toSet())
        assertFalse(again.sync(read), "nothing changed: nothing to save")
        // Each can go, and the other stays.
        for ((gone, left) in listOf(stuck to twin, twin to stuck)) {
            val b = WantBook(Random(5))
            val rows = b.adopt(WantStore.decode(book.store.encode()))
            assertTrue(b.sync(rows.filter { it.id != gone.id }))
            assertEquals(listOf(left.id), WantBook(Random(6)).adopt(WantStore.decode(b.store.encode())).map { it.id })
        }
    }

    @Test
    fun neitherOfTheTwoTakesATileThatTheOtherWants() {
        val wants = WantedBlocks { listOf(stuck, twin) }
        for ((gone, left) in listOf(stuck to twin, twin to stuck)) {
            assertFalse(wants.most(listOf(left)).isEmpty)
            assertTrue(wants.most(listOf(gone, left)).minus(wants.most(listOf(left))).isEmpty, "${gone.id} lets go what ${left.id} wants")
        }
        assertFalse(wants.most(listOf(twin)).minus(wants.most(emptyList())).isEmpty, "the last of them takes all")
    }
}
