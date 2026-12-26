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
 * T417 (ADR 0074): an area too large for one download from the public map source, in direct mode, downloaded in parts, each
 * started by a tap: its record's parts (and the migration of a record from before them), its row, and the resume check, which
 * never starts a part.
 */
class AreaPartsRowTest {
    private val ring = listOf(AreaPoint(46.3, -122.3), AreaPoint(46.3, -120.8), AreaPoint(47.3, -120.8), AreaPoint(47.3, -122.3))
    private val area = AreaOfInterest(AreaShape.Polygon(listOf(ring)), 8, 14, "Rainier parts", 8)
    private val L = OfflineMapList

    private fun record(state: String, parts: Areas.Record.Parts?, createdAt: Long = 1L, id: String = area.id) =
        Areas.Record(id = id, name = "Rainier parts", area = area, createdAt = createdAt, state = state, source = "sources", parts = parts)

    private fun row(r: Areas.Record, i: OfflineMapList.Inputs = OfflineMapList.Inputs()) = L.rows(i.copy(records = listOf(r))).single()

    @Test
    fun aRecordFromBeforeIsOnePartAndWritesNoParts() {
        val before = record("done", null)
        val json = before.json()
        assertFalse("parts" in json, "a record in one part is written as before")
        val read = Areas.Record.parse(json)
        assertNull(read.parts, "a record from before reads as one part")
        assertFalse(Areas.partsHeld(read))
        // and a record in parts reads back as written
        val p = Areas.Record.Parts(3, 1, started = true, updating = false, passVersions = mapOf("sources" to mapOf("osm" to "v1")))
        assertEquals(p, Areas.Record.parse(record("downloading", p).json()).parts)
        assertEquals(mapOf("count" to 3, "saved" to 1, "started" to true, "updating" to false, "passVersions" to mapOf("sources" to mapOf("osm" to "v1"))), p.json())
        assertNull(Areas.Record.Parts.parse(mapOf("count" to 0)), "no parts: one part")
        assertEquals(3, Areas.Record.Parts.parse(mapOf("count" to 3, "saved" to 9))!!.saved, "saved within the count")
    }

    @Test
    fun theRowSaysThePartsSavedAndOffersTheNextPart() {
        val zero = row(record("partial", Areas.Record.Parts(3)))
        assertEquals("Part 0 of 3 saved", zero.state)
        assertTrue("Download part 1" in zero.actions, "${zero.actions}")
        assertFalse(L.RETRY in zero.actions || L.DISMISS in zero.actions || L.DOWNLOAD_AGAIN in zero.actions)
        assertTrue(L.partsLine(3) in zero.detail)
        val one = row(record("partial", Areas.Record.Parts(3, 1)))
        assertEquals("Part 1 of 3 saved", one.state)
        assertEquals(listOf(L.SHOW_ON_MAP, L.ALLOW_CLEARING, "Download part 2", L.RENAME, L.REMOVE), one.actions)
        // a part running
        val running = row(record("downloading", Areas.Record.Parts(3, 1, started = true)), OfflineMapList.Inputs(areaJob = OfflineMapList.AreaJob(area.id, true, 42.5, isNew = false)))
        assertEquals("Downloading part 2 of 3, 42%", running.state)
        assertFalse(running.actions.any { it.startsWith(L.DOWNLOAD_PART) }, "no second part while one runs")
        // a part cut short: Retry goes on with it, no Dismiss (the parts keep their state)
        val cut = row(record("partial", Areas.Record.Parts(3, 1, started = true)).copy(error = RESUME_STALLED))
        assertTrue(L.RETRY in cut.actions)
        assertFalse(L.DISMISS in cut.actions)
        // all saved: an area like any other
        val whole = row(record("done", Areas.Record.Parts(3, 3)))
        assertEquals(L.SAVED, whole.state)
        // an Update part by part
        val upd = row(record("done", Areas.Record.Parts(3, 1, updating = true)), OfflineMapList.Inputs(older = mapOf(area.id to false)))
        assertEquals("Part 1 of 3 updated", upd.state)
        assertTrue("Update part 2" in upd.actions)
        val upd0 = row(record("done", Areas.Record.Parts(3, 0, updating = true)), OfflineMapList.Inputs(older = mapOf(area.id to false)))
        assertEquals(L.UPDATE_AVAILABLE, upd0.state, "an Update stopped at its first part reads as before")
        assertTrue(L.UPDATE in upd0.actions)
        // queued behind another download
        val queued = row(record("partial", Areas.Record.Parts(3, 1)), OfflineMapList.Inputs(areaQueued = setOf(area.id)))
        assertEquals(L.WAITING, queued.state)
    }

    @Test
    fun theResumeCheckNeverStartsAPart() {
        val waits = record("partial", Areas.Record.Parts(3, 1), createdAt = 1L)
        val cutShort = record("partial", Areas.Record.Parts(3, 1, started = true), createdAt = 2L, id = "a0002")
        val d = decide(listOf(waits, cutShort), null, 0L, 2048, userPresent = true)
        assertEquals(listOf("tap", "ready"), d.unfinished.map { it["why"] })
        assertEquals("a0002", d.start, "a part a tap began and that was cut short goes on, as any download")
        assertNull(decide(listOf(waits), null, 0L, 2048, userPresent = true).start)
    }

    @Test
    fun theHeldPartsAreWhatTheMapAndSearchRead() {
        assertFalse(Areas.partsHeld(record("partial", Areas.Record.Parts(3))))
        assertTrue(Areas.partsHeld(record("downloading", Areas.Record.Parts(3, 1, started = true))), "a saved part is read while the next downloads")
        assertEquals(3, Areas.Record.Parts(3, 1, updating = true).held, "an Update leaves the area whole")
        assertEquals(listOf("saved", "downloading", "waiting"), Areas.Record.Parts(3, 1, started = true).states("downloading"))
        assertEquals(listOf("saved", "waiting", "waiting"), Areas.Record.Parts(3, 1).states("partial"))
    }

    // T573b: what an older app saved in parts is one area.

    /** [r] as that app wrote it, read again: [saved] of three parts, the next one [started], or an Update of all [updating]. */
    private fun older(r: Areas.Record, saved: Int, started: Boolean = false, updating: Boolean = false): Areas.Record =
        Areas.Record.parse(r.json() + ("parts" to mapOf("count" to 3, "saved" to saved, "started" to started, "updating" to updating)))

    @Test
    fun whatAnOlderAppSavedInPartsReadsAsOneArea() {
        fun of(r: Areas.Record) = listOf(r.state, r.autoResume?.stopped, r.error, r.cancelled, r.heldInPart)
        val partial = record("partial", null)
        // Between two parts it waits for a tap; that app called it done then, too.
        for (state in listOf("partial", "done")) {
            assertEquals(listOf<Any?>("partial", AutoResume.STOP_CAP, null, false, true), of(older(record(state, null), 1)), state)
            assertEquals(listOf<Any?>("partial", AutoResume.STOP_CAP, null, false, false), of(older(record(state, null), 0)), "$state, none of it saved")
        }
        // A part under way, cut short or stopped at the 50 MB is as any download that was.
        assertEquals(listOf<Any?>("downloading", null, null, false, true), of(older(record("downloading", null), 1, started = true)))
        assertEquals(listOf<Any?>("partial", null, RESUME_STALLED, false, true), of(older(partial.copy(error = RESUME_STALLED), 1, started = true)))
        val capped = older(partial.copy(error = capContinueLine("Continue part 2"), autoResume = AutoResume(stopped = AutoResume.STOP_CAP)), 1, started = true)
        assertTrue(L.capWaits(capped), "$capped")
        assertEquals(listOf<Any?>("cancelled", null, null, true, true), of(older(record("cancelled", null).copy(cancelled = true), 1, started = true)))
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
            val r = older(record("partial", null), saved)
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
    private val waits = record("partial", null).copy(error = WAITS_FOR_TAP, autoResume = stop)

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
        assertEquals("33% saved", row(waits, inputs(null, stands(0.33))).state)
        // Not counted yet is not 0%.
        val unknown = row(waits, inputs().copy(indexing = true))
        assertEquals(L.PART_SAVED, unknown.state)
        assertTrue(unknown.detail.any { it.endsWith(L.INDEXING_LINE) }, "${unknown.detail}")
        // Never 100% of what is not finished.
        val most = row(waits, inputs(0.9999))
        assertEquals("99% saved", most.state)
        assertTrue(most.detail.any { it.endsWith(" 99% on this phone") }, "${most.detail}")
    }

    /** Continue begins where the row stood; the pass's own percent counts from its beginning. */
    @Test
    fun aRunGoesOnFromTheShare() {
        fun word(percent: Double, isNew: Boolean = false, i: OfflineMapList.Inputs = inputs(0.6)) =
            row(record("downloading", null), i.copy(areaJob = OfflineMapList.AreaJob(area.id, true, percent, isNew = isNew))).state
        assertEquals("Downloading 60%", word(0.0))
        assertEquals("Downloading 60%", word(0.0, i = inputs(null, stands(0.6))))
        assertEquals("Downloading 71%", word(71.4))
        assertEquals("Downloading 0%", word(0.0, isNew = true, i = inputs(0.0)))
    }

    @Test
    fun whatFailedThreeTimesIsNamedWithRetry() {
        val left = record("partial", null).copy(error = RESUME_STOPPED, autoResume = AutoResume(stopped = AutoResume.STOP_FAILURES))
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
        val done = record("done", null).copy(blocksOnly = true, error = UPDATE_STOPPED, autoResume = left.autoResume)
        val s = AreaStanding(100, 0, 0, 3, 3, 1000L, 1000L, 970L, setOf(io.github.jasondorjeshort.dystopo.areas.BlockLayer.MAP), true)
        val update = row(done, inputs(1.0, s).copy(older = mapOf(area.id to false)))
        assertEquals(L.UPDATE_AVAILABLE, update.state)
        assertTrue("3 places could not be fetched" in update.detail && UPDATE_STOPPED !in update.detail, "${update.detail}")
        assertTrue(L.RETRY in update.actions && L.UPDATE !in update.actions, "${update.actions}")
    }

    @Test
    fun anUnfinishedAreaOnAServerSaysItsShareToo() {
        val row = row(record("partial", null), inputs(0.6, stands(0.6, 7_000, 90_000_000), public = false))
        assertEquals("60% saved" to OfflineMapList.Tone.BUSY, row.state to row.tone)
        assertTrue("Continues by itself" in row.detail && L.RETRY in row.actions, "$row")
        // What an older app saved in parts waits for a tap there too, without a word of the public source.
        val tap = row(record("partial", null).copy(autoResume = stop), inputs(0.6, public = false))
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
        val r = record("partial", null).copy(autoResume = refused)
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
