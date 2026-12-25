package io.github.jasondorjeshort.dystopo.app.areas

import io.github.jasondorjeshort.dystopo.app.AppSettings
import io.github.jasondorjeshort.dystopo.areas.AreaOfInterest
import io.github.jasondorjeshort.dystopo.areas.AreaShape
import java.io.File
import java.time.LocalDate
import java.time.ZoneId
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * T443d (ADR 0060's refresh settings, as amended 2026-12-03 and 2026-12-05): the day's counter of automatic work ([RefreshCount]):
 * by local calendar day, kept in its file across a restart, a new day from 0; the settings' limit; the lines as the Storage screen,
 * the notification and the row say them; and the rules around it a tap never crosses (a tap is never counted, the opening never
 * resumes an area stopped at the public source's cap, an automatic run cut short leaves the area whole). Public places only.
 */
class RefreshCountTest {
    private val denver = ZoneId.of("America/Denver")
    private val tmp = File(System.getProperty("java.io.tmpdir"), "refresh-count-test-${System.nanoTime()}").apply { mkdirs() }

    @AfterTest
    fun cleanUp() {
        RefreshCount.attachDir(null)
        RefreshCount.limitOverride = null
        tmp.deleteRecursively()
    }

    private fun at(day: LocalDate, hour: Int, minute: Int = 0) = day.atTime(hour, minute).atZone(denver).toInstant().toEpochMilli()

    @Test
    fun theDayIsTheLocalCalendarDayAndEndsAtLocalMidnight() {
        val d = LocalDate.of(2026, 12, 9)
        val late = at(d, 23, 59)
        val early = at(d.plusDays(1), 0, 1)
        assertEquals(d.toEpochDay(), RefreshCount.localDay(late, denver))
        assertEquals(d.toEpochDay() + 1, RefreshCount.localDay(early, denver))
        assertEquals(at(d.plusDays(1), 0), RefreshCount.nextMidnight(late, denver))
        assertEquals(at(d.plusDays(1), 0), RefreshCount.nextMidnight(at(d, 0), denver), "midnight itself: the next one")
        // The same instant is another day in another zone: the counter follows the phone's own.
        assertEquals(d.toEpochDay() + 1, RefreshCount.localDay(late, ZoneId.of("UTC")))
    }

    @Test
    fun aDaysCountStartsFromZeroOnANewDayAndIsKeptAcrossARestart() {
        RefreshCount.attachDir(tmp)
        val d = LocalDate.now()
        val noon = d.atTime(12, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        assertEquals(0L, RefreshCount.usedToday(noon), "no file: nothing counted")
        RefreshCount.add(3_000_000, noon)
        RefreshCount.add(2_000_000, noon + 1_000)
        RefreshCount.add(0, noon + 2_000)
        RefreshCount.add(-5, noon + 2_000)
        assertEquals(5_000_000L, RefreshCount.usedToday(noon + 3_000))
        RefreshCount.flush()
        assertTrue(File(tmp, RefreshCount.FILE).isFile)
        // A restart reads the file back (the same day), a new local day starts from 0.
        RefreshCount.attachDir(tmp)
        assertEquals(5_000_000L, RefreshCount.usedToday(noon + 4_000))
        val tomorrow = d.plusDays(1).atTime(0, 30).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        assertEquals(0L, RefreshCount.usedToday(tomorrow))
        RefreshCount.add(1_000, tomorrow)
        assertEquals(1_000L, RefreshCount.usedToday(tomorrow))
        // An unreadable file is a day with nothing counted.
        File(tmp, RefreshCount.FILE).writeText("{not json")
        RefreshCount.attachDir(tmp)
        assertEquals(0L, RefreshCount.usedToday(noon))
        assertEquals(RefreshCount.Day(20_000, 7), RefreshCount.Day.parse(RefreshCount.Day(20_000, 7).encode()))
    }

    @Test
    fun theLimitIsTheSettingsOrTheDebugOverride() {
        RefreshCount.attachDir(tmp)
        assertEquals(1024, AppSettings.BACKGROUND_UPDATES_MB.default, "the owner's default of 2026-11-11: 1 GB")
        assertEquals("auto", AppSettings.KEEP_MAPS_UP_TO_DATE.default, "the owner's default: Automatically")
        assertEquals(listOf(250, 500, 1024, 2048, 5120, 0), AppSettings.BACKGROUND_UPDATE_CHOICES_MB)
        assertEquals(1024L * 1024 * 1024, RefreshCount.limitOfSetting(1024))
        assertNull(RefreshCount.limitOfSetting(0), "Unlimited")
        val now = System.currentTimeMillis()
        RefreshCount.limitOverride = 2_000_000
        assertFalse(RefreshCount.reached(now))
        RefreshCount.add(2_000_000, now)
        assertTrue(RefreshCount.reached(now))
        assertTrue(RefreshCount.json(now)["reached"] == true)
    }

    @Test
    fun theLinesAsDrawn() {
        val gb = 1024L * 1024 * 1024
        assertEquals("0 MB used today of 1 GB, resets at midnight", RefreshCount.usedLine(0, gb))
        assertEquals("412 MB used today of 1 GB, resets at midnight", RefreshCount.usedLine(412L * 1024 * 1024, gb))
        assertEquals("3.2 MB used today of 250 MB, resets at midnight", RefreshCount.usedLine(3_355_443, 250L * 1024 * 1024))
        assertEquals("1.2 GB used today, resets at midnight", RefreshCount.usedLine(1_288_490_189, null))
        assertEquals("57 MB of today's 1 GB", RefreshCount.notificationLine(57L * 1024 * 1024, gb))
        assertEquals("57 MB today", RefreshCount.notificationLine(57L * 1024 * 1024, null))
        assertEquals("1.9 MB", RefreshCount.limitText(2_000_000), "a debug limit below the smallest setting")
        assertEquals("Updating over about 3 days", RefreshCount.daysLine(3))
        assertEquals("Updating Paradise", refreshTitle("Paradise"))
        assertEquals("Downloading Paradise", notificationTitle("Paradise"))
    }

    private val area = AreaOfInterest(AreaShape.Box(-121.80, 46.76, -121.70, 46.82), 8, 14, "Paradise")
    private fun record(state: String, auto: AutoResume? = null) = Areas.Record(id = area.id, name = "Paradise", area = area, createdAt = 1, state = state, source = "http://10.0.2.2:8765", autoResume = auto)

    @Test
    fun theOpeningPlansAreasHeldWholeAndNeverOneStoppedAtTheCap() {
        assertTrue(AutoRefresh.refreshable(record("done")))
        assertFalse(AutoRefresh.refreshable(record("partial")), "an unfinished download is a tap's and the resume check's")
        assertFalse(AutoRefresh.refreshable(record("done", AutoResume(stopped = AutoResume.STOP_CAP))), "T464's follow-up")
        assertFalse(AutoRefresh.refreshable(record("done").copy(pack = "rainier")))
        // The resume check: a record stopped at the cap waits for its tap with a server set too (a phone moved off direct mode).
        val capped = record("partial", AutoResume(stopped = AutoResume.STOP_CAP))
        val d = decide(listOf(capped), null, 0L, 2048, userPresent = true, direct = false)
        assertEquals("cap", d.unfinished.single()["why"])
        assertNull(d.start)
    }

    @Test
    fun aTapIsNeverCountedAndAnAutomaticRunCutShortLeavesTheAreaWhole() {
        val src = File("src/main/kotlin/io/github/jasondorjeshort/dystopo/app/areas/AreaDownload.kt").readText()
        // Only a refresh's job carries the walk that counts; fetchTile counts for it alone.
        assertTrue("if (trigger == TRIGGER_REFRESH) j.auto = " in src)
        assertTrue("if (j.auto != null) { RefreshCount.add(" in src)
        assertEquals(1, Regex("""RefreshCount\.add\(""").findAll(src).count(), "one place counts")
        // The walk stops before a new block at the limit (the open ones finish), and the area stays whole.
        assertTrue("if (j.auto != null && RefreshCount.reached()) { j.limitStopped = true; return true }" in src)
        assertTrue("|| j.autoCutShort" in src)
        // A refresh cut by the process's end is repaired to done, not to a partial download the resume check would go on with uncounted.
        val cut = record("downloading", AutoResume(trigger = AreaDownload.TRIGGER_REFRESH))
        val repaired = repairedAtStart(cut, live = null)!!
        assertEquals("done", repaired.state)
        assertNull(repaired.error)
        assertNull(repaired.autoResume)
        assertEquals("partial", repairedAtStart(record("downloading", AutoResume(trigger = AreaDownload.TRIGGER_USER)), live = null)!!.state)
        // On screen the refresh's start replaces the chain so its notification shows at once; in the background it keeps the chain.
        assertEquals(androidx.work.ExistingWorkPolicy.REPLACE, handOverPolicy(AreaDownload.TRIGGER_REFRESH, appOnScreen = true))
        assertEquals(androidx.work.ExistingWorkPolicy.KEEP, handOverPolicy(AreaDownload.TRIGGER_REFRESH, appOnScreen = false))
    }
}
