package io.github.jasondorjeshort.dystopo.app.areas

import io.github.jasondorjeshort.dystopo.areas.AreaOfInterest
import io.github.jasondorjeshort.dystopo.areas.AreaPoint
import io.github.jasondorjeshort.dystopo.areas.AreaShape
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * T573b (ADR 0089): the row of an unfinished area: what of it is saved, how many taps are left on the public map source, and what
 * could not be fetched; and the record of an area that an older app saved in parts (T417), which is one area now.
 */
class AreaPartsRowTest {
    private val ring = listOf(AreaPoint(46.3, -122.3), AreaPoint(46.3, -120.8), AreaPoint(47.3, -120.8), AreaPoint(47.3, -122.3))
    private val area = AreaOfInterest(AreaShape.Polygon(listOf(ring)), 8, 14, "Rainier parts", 8)
    private val L = OfflineMapList

    private fun record(state: String) = Areas.Record(id = area.id, name = "Rainier parts", area = area, createdAt = 1L, state = state, source = "sources")

    private fun row(r: Areas.Record, i: OfflineMapList.Inputs = OfflineMapList.Inputs()) = L.rows(i.copy(records = listOf(r))).single()

    // T573b: what an older app saved in parts is one area.

    /** [r] as that app wrote it, read again: [saved] of three parts, the next one [started], or an Update of all [updating]. */
    private fun older(r: Areas.Record, saved: Int, started: Boolean = false, updating: Boolean = false): Areas.Record =
        Areas.Record.parse(r.json() + ("parts" to mapOf("count" to 3, "saved" to saved, "started" to started, "updating" to updating)))

    @Test
    fun whatAnOlderAppSavedInPartsReadsAsOneArea() {
        fun of(r: Areas.Record) = listOf(r.state, r.autoResume?.stopped, r.error, r.cancelled, r.heldInPart)
        val partial = record("partial")
        // Between two parts it waits for a tap; that app called it done then, too.
        for (state in listOf("partial", "done")) {
            assertEquals(listOf<Any?>("partial", AutoResume.STOP_CAP, null, false, true), of(older(record(state), 1)), state)
            assertEquals(listOf<Any?>("partial", AutoResume.STOP_CAP, null, false, false), of(older(record(state), 0)), "$state, none of it saved")
        }
        // A part under way, cut short or stopped at the 50 MB is as any download that was.
        assertEquals(listOf<Any?>("downloading", null, null, false, true), of(older(record("downloading"), 1, started = true)))
        assertEquals(listOf<Any?>("partial", null, RESUME_STALLED, false, true), of(older(partial.copy(error = RESUME_STALLED), 1, started = true)))
        val capped = older(partial.copy(error = capContinueLine("Continue part 2"), autoResume = AutoResume(stopped = AutoResume.STOP_CAP)), 1, started = true)
        assertTrue(L.capWaits(capped), "$capped")
        assertEquals(listOf<Any?>("cancelled", null, null, true, true), of(older(record("cancelled").copy(cancelled = true), 1, started = true)))
        // All of it is here once the last part is, and all through an Update.
        val versions = mapOf("sources" to mapOf("osm" to "v1"))
        for (r in listOf(older(partial.copy(versions = versions), 3), older(partial.copy(versions = versions, error = RESUME_STALLED), 1, started = true, updating = true))) {
            assertEquals(listOf<Any?>("done", null, null, false, false), of(r))
            assertEquals(versions, r.versions, "an Update that is not through is still to be had")
        }
        // It is written as one, and read again as it was; what is no parts at all is nothing.
        val one = older(partial, 1)
        assertFalse("parts" in one.json(), "${one.json()}")
        assertEquals(one, Areas.Record.parse(one.json()))
        assertEquals(partial, Areas.Record.parse(partial.json() + ("parts" to mapOf("count" to 0))))
        // Nothing begins it but a tap.
        val d = decide(listOf(one), null, 0L, 2048, userPresent = true)
        assertEquals(listOf<Any?>("cap", null), listOf(d.unfinished.single()["why"], d.start))
    }

    /** From the first look after the update on: its tiles are counted where they lie, and what is not counted yet is not 0%. */
    @Test
    fun itReadsItsShareBeforeAnyTileIsMoved() {
        for (saved in 0..2) for (public in listOf(false, true)) {
            val r = older(record("partial"), saved)
            val here = saved / 3.0
            val row = row(r, inputs(here, public = public))
            assertEquals("${(here * 100).toInt()}% saved" to OfflineMapList.Tone.PLAIN, row.state to row.tone)
            assertTrue(L.CONTINUE in row.actions && L.RETRY !in row.actions, "${row.actions}")
            assertTrue((row.detail + row.actions).none { "part " in it || " parts" in it }, "$row")
            val first = row(r, inputs(null, public = public).copy(indexing = true))
            assertEquals(L.PART_SAVED, first.state)
            assertTrue(first.detail.none { "0%" in it }, "${first.detail}")
        }
    }

    // T573b: an unfinished area reads what of it is saved.

    private val stop = AutoResume(stopped = AutoResume.STOP_CAP)
    private val waits = record("partial").copy(error = WAITS_FOR_TAP, autoResume = stop)

    private fun stands(share: Double, tiles: Long = 0L, bytes: Long = 0L, back: Int = 0) =
        AreaStanding(100, 0, 0, 0, back, 1000L, (1000 * share).toLong(), (1000 * share).toLong(), emptySet(), false, mapLeft = tiles, mapBytesLeft = bytes)

    private fun inputs(share: Double? = null, s: AreaStanding? = null, public: Boolean = true) =
        OfflineMapList.Inputs(coverage = mapOf(area.id to share), standings = listOfNotNull(s?.let { area.id to it }).toMap(), public = public)

    @Test
    fun theRowSaysTheShareSavedAndTheTapsLeft() {
        val row = row(waits, inputs(0.609, stands(0.609, 7_000, 90_000_000)))
        assertEquals("60% saved" to OfflineMapList.Tone.PLAIN, row.state to row.tone)
        assertTrue("Continue (about 3 more taps)" in row.detail && "The public map source allows 3,000 tiles or 50 MB per tap." in row.detail, "${row.detail}")
        assertTrue(WAITS_FOR_TAP !in row.detail && row.detail.none { it.startsWith("Continues") }, "${row.detail}")
        assertTrue(row.detail.any { it.endsWith(" 60% on this phone") }, "${row.detail}")
        assertTrue(L.CONTINUE in row.actions && L.RETRY !in row.actions, "${row.actions}")
        assertTrue("Continue (about 1 more tap)" in row(waits, inputs(0.9, stands(0.9, 10, 100_000))).detail)
        // Whatever stopped it: the 3,000 tiles, the 50 MB, or a build before this one.
        for (line in listOf(capTilesLine(L.CONTINUE), capContinueLine(L.CONTINUE), CAP_STOPPED)) {
            assertEquals(row, row(waits.copy(error = line), inputs(0.609, stands(0.609, 7_000, 90_000_000))), line)
        }
        // Nothing of the map is left, or nobody has counted it yet, or a server of one's own: no taps are named.
        for (i in listOf(inputs(0.6, stands(0.6)), inputs(0.6), inputs(0.6, stands(0.6, 7_000, 90_000_000), public = false))) {
            val r = row(waits, i)
            assertEquals("60% saved", r.state)
            assertTrue(WAITS_FOR_TAP in r.detail && r.detail.none { "tap)" in it || "taps)" in it || "per tap" in it }, "${r.detail}")
        }
    }

    /** The share is of the tiles on the phone, wherever they lie: the same before the older app's tiles are moved, meanwhile and after. */
    @Test
    fun theShareIsTheSameBeforeTheTilesAreMoved() {
        assertEquals("33% saved", row(waits, inputs(0.33)).state)
        assertEquals("33% saved", row(waits, inputs(0.33, stands(0.0, 4_000, 1_000))).state, "blocks of another version count too")
        // Not counted yet is not 0%, and no other count takes its place.
        for (s in listOf(null, stands(0.4, 4_000, 1_000))) {
            val unknown = row(waits, inputs(s = s).copy(indexing = true))
            assertEquals(L.PART_SAVED, unknown.state)
            assertTrue(unknown.detail.any { it.endsWith(L.INDEXING_LINE) } && unknown.detail.none { "%" in it }, "${unknown.detail}")
        }
        // Never 100% of what is not finished.
        val most = row(waits, inputs(0.9999))
        assertEquals("99% saved", most.state)
        assertTrue(most.detail.any { it.endsWith(" 99% on this phone") }, "${most.detail}")
    }

    /** While it runs the row goes on with the same count, so the number does not jump at its beginning nor at its end. */
    @Test
    fun aRunGoesOnFromTheShare() {
        fun word(percent: Double, isNew: Boolean = false, i: OfflineMapList.Inputs = inputs(0.6)) =
            row(record("downloading"), i.copy(areaJob = OfflineMapList.AreaJob(area.id, true, percent, isNew = isNew))).state
        assertEquals("Downloading 60%", word(0.0))
        assertEquals("Downloading 60%", word(71.4))
        assertEquals("Downloading 3%", word(5.0, isNew = true, i = inputs(0.031)))
        assertEquals("Downloading 5%", word(5.0, isNew = true, i = inputs(null, stands(0.6))), "nobody has counted it")
    }

    @Test
    fun whatFailedThreeTimesIsNamedWithRetry() {
        val left = record("partial").copy(error = RESUME_STOPPED, autoResume = AutoResume(stopped = AutoResume.STOP_FAILURES))
        for (line in listOf(RESUME_STOPPED, "4 tiles could not be fetched.")) for (public in listOf(false, true)) {
            val row = row(left.copy(error = line), inputs(0.97, stands(0.97, back = 3), public))
            assertEquals("97% saved" to OfflineMapList.Tone.BAD, row.state to row.tone)
            assertTrue("3 places could not be fetched" in row.detail && line !in row.detail, "${row.detail}")
            assertTrue(L.RETRY in row.actions && L.CONTINUE !in row.actions, "${row.actions}")
        }
        assertTrue("1 place could not be fetched" in row(left, inputs(0.97, stands(0.97, back = 1))).detail)
        // Another reason stays a stop, with its line beside.
        val refused = row(left.copy(error = "no space"), inputs(0.97, stands(0.97, back = 3)))
        assertTrue(refused.state == L.STOPPED && "no space" in refused.detail && "3 places could not be fetched" in refused.detail, "$refused")
        // One that waits for a tap names both; a tap asks for them again.
        val both = row(waits, inputs(0.6, stands(0.6, 7_000, 90_000_000, back = 2)))
        assertTrue("2 places could not be fetched" in both.detail && "Continue (about 3 more taps)" in both.detail && L.CONTINUE in both.actions, "$both")
        // While it waits for its turn or runs they are being asked for.
        assertTrue(row(left, inputs(0.97, stands(0.97, back = 3)).copy(areaQueued = setOf(area.id))).detail.none { "could not be fetched" in it })
        // A finished area has lost nothing: its update is still to be had.
        val done = record("done").copy(blocksOnly = true, error = UPDATE_STOPPED, autoResume = left.autoResume)
        val s = AreaStanding(100, 0, 0, 3, 3, 1000L, 1000L, 970L, setOf(io.github.jasondorjeshort.dystopo.areas.BlockLayer.MAP), true)
        val update = row(done, inputs(1.0, s).copy(older = mapOf(area.id to false)))
        assertEquals(L.UPDATE_AVAILABLE, update.state)
        assertTrue("3 places could not be fetched" in update.detail && UPDATE_STOPPED !in update.detail, "${update.detail}")
        assertTrue(L.RETRY in update.actions && L.UPDATE !in update.actions, "${update.actions}")
    }

    @Test
    fun anUnfinishedAreaOnAServerSaysItsShareToo() {
        val row = row(record("partial"), inputs(0.6, stands(0.6, 7_000, 90_000_000), public = false))
        assertEquals("60% saved" to OfflineMapList.Tone.BUSY, row.state to row.tone)
        assertTrue("Continues by itself" in row.detail && L.RETRY in row.actions, "$row")
        // What an older app saved in parts waits for a tap there too, without a word of the public source.
        val tap = row(record("partial").copy(autoResume = stop), inputs(0.6, public = false))
        assertEquals("60% saved" to OfflineMapList.Tone.PLAIN, tap.state to tap.tone)
        assertTrue(L.CONTINUE in tap.actions && tap.detail.none { "public" in it || it.startsWith("Continues") }, "$tap")
        // Every other stop reads as before.
        for (r in listOf(waits.copy(error = RESUME_STALLED, autoResume = null), waits.copy(state = "failed"), waits.copy(state = "cancelled"))) assertEquals(L.STOPPED, row(r, inputs(0.6)).state)
    }

    /** T443e: Android refused the start in the background, so the next opening of the app begins it; where that would not, no line says so. */
    @Test
    fun aRefusedStartContinuesWhenTheAppIsOpen() {
        val line = "Continues when Dystopo is open"
        val refused = AutoResume(foregroundRefusedAt = 5L)
        val r = record("partial").copy(autoResume = refused)
        val i = inputs(0.6, public = false).copy(byItself = false)
        assertTrue(line in row(r, i).detail, "${row(r, i).detail}")
        assertTrue("Continues while Dystopo is open" in row(r.copy(autoResume = null), i).detail)
        assertTrue("Continues by itself" in row(r, i.copy(byItself = true)).detail)
        for (x in listOf(r.copy(cancelled = true, state = "cancelled"), waits.copy(autoResume = refused.copy(stopped = AutoResume.STOP_CAP)), r.copy(autoResume = refused.copy(stopped = AutoResume.STOP_FAILURES)))) {
            assertTrue(row(x, i.copy(public = true)).detail.none { it.startsWith("Continues") }, "$x")
        }
        assertTrue(row(r, i.copy(stopped = true)).detail.none { it.startsWith("Continues") }, "the user stopped it")
        assertEquals("Continues in about 2 min while Dystopo is open", resumeLine(r.copy(autoResume = refused.copy(nextAt = 90_000L)), 0L, byItself = false))
        assertEquals(line, goesOnLine(0L, 0L, byItself = false, refused = true), "a finished area's Update that was cut short")
    }
}
