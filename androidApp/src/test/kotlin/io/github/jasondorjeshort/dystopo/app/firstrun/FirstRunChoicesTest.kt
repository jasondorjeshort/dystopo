package io.github.jasondorjeshort.dystopo.app.firstrun

import io.github.jasondorjeshort.dystopo.app.areas.Areas
import io.github.jasondorjeshort.dystopo.app.areas.AutoResume
import io.github.jasondorjeshort.dystopo.app.areas.RESUME_INTERRUPTED
import io.github.jasondorjeshort.dystopo.app.areas.RESUME_PAUSED
import io.github.jasondorjeshort.dystopo.app.areas.RESUME_STALLED
import io.github.jasondorjeshort.dystopo.app.areas.RESUME_STOPPED
import io.github.jasondorjeshort.dystopo.app.areas.tapped
import io.github.jasondorjeshort.dystopo.app.online.OnlineService
import io.github.jasondorjeshort.dystopo.app.online.OnlineUi
import io.github.jasondorjeshort.dystopo.app.online.OnlineView
import io.github.jasondorjeshort.dystopo.render.ContourUnits
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * T220 (the survey `first-run-and-share.md`, the critic's objection 16): the first-run card's choices, each with one
 * sentence and one of them primary; the four states' one sentence; the map's download button while the card is up.
 */
class FirstRunChoicesTest {
    private val mb = 40L * 1024 * 1024

    private fun ids(server: String, direct: Boolean) = firstRunChoices(server, direct, null, ContourUnits.METERS).map { it.id }

    @Test
    fun theChoicesFollowTheState() {
        assertEquals(listOf("download", "look", "import"), ids("", true))
        assertEquals(listOf("download", "look", "server", "import"), ids("http://10.0.0.2:9021", false))
        assertEquals(listOf("download", "import"), ids("", false))
    }

    @Test
    fun exactlyOneIsPrimaryAndEveryOneHasASentence() {
        for ((server, direct) in listOf("" to true, "http://10.0.0.2:9021" to false, "" to false)) {
            val choices = firstRunChoices(server, direct, mb, ContourUnits.METERS)
            assertEquals(listOf("download"), choices.filter { it.weight == ChoiceWeight.FILLED }.map { it.id })
            choices.forEach { c ->
                assertTrue(c.sentence.endsWith("."), c.label)
                assertEquals(c.weight == ChoiceWeight.FILLED, c.toMap()["primary"])
            }
        }
        val weights = firstRunChoices("http://10.0.0.2:9021", false, null, ContourUnits.METERS).associate { it.id to it.weight }
        assertEquals(ChoiceWeight.OUTLINED, weights["look"])
        assertEquals(ChoiceWeight.TEXT, weights["server"])
        assertEquals(ChoiceWeight.TEXT, weights["import"])
    }

    @Test
    fun theDownloadSaysItsSizeOnlyWhenKnownAndNeverANetworkType() {
        val download = { size: Long?, units: ContourUnits -> firstRunChoices("", true, size, units).first().sentence }
        assertEquals("Saves about 16 km around you on this phone so it works without signal.", download(null, ContourUnits.METERS))
        assertEquals("Saves about 10 mi around you on this phone so it works without signal.", download(null, ContourUnits.FEET))
        assertTrue(download(mb, ContourUnits.METERS).endsWith("without signal. Uses about 40 MB of data."), download(mb, ContourUnits.METERS))
        firstRunChoices("", true, mb, ContourUnits.METERS).forEach { c ->
            assertFalse("mobile" in c.sentence.lowercase() || "wi-fi" in c.sentence.lowercase(), c.sentence) // ADR 0023
        }
    }

    @Test
    fun theFourStatesAreOneSentenceEachAndNameNoProvider() {
        val notice = "Online data limit reached for this session"
        assertEquals("Server: http://10.0.0.2:9021", firstRunBody("http://10.0.0.2:9021", false, null))
        assertEquals(notice, firstRunBody("", true, notice)) // ADR 0023's notice keeps its place
        val direct = firstRunBody("", true, null)
        val none = firstRunBody("", false, null)
        for (body in listOf(direct, none)) {
            assertEquals(1, body.count { it == '.' }, body)
            for (provider in listOf("OpenStreetMap", "OpenFreeMap", "Copernicus", "USGS")) assertFalse(provider in body, body)
        }
        assertTrue("Settings › Sources" in direct)
        assertTrue(none.startsWith("No server set")) // tools/android-firstrun.py keys on it
        assertEquals("You can download later from Offline maps.", NOT_NOW_LINE)
    }

    @Test
    fun theMapsButtonIsNotOfferedWhileTheCardIsUp() {
        val view = OnlineView(46.85, -121.76, 12.0, io.github.jasondorjeshort.dystopo.packs.PackBounds(-121.9, 46.7, -121.5, 47.0), OnlineService.CACHED)
        assertTrue(OnlineUi("online", view).offerDownload)
        assertFalse(OnlineUi("online", view, firstRunCard = true).offerDownload)
    }

    /** T589: "Download the map around me" makes an area of tiles, at the detail the editor opens such a circle with. */
    @Test
    fun theMapAroundMeIsAnAreaOfTiles() {
        val a = aroundMeArea(FirstRun.boxAround(46.7864, -121.7366, FirstRun.HALF_SIDE_KM), "Around here")
        assertTrue(a.shape is io.github.jasondorjeshort.dystopo.areas.AreaShape.Polygon)
        assertEquals(io.github.jasondorjeshort.dystopo.areas.AreaDetail.MEDIUM, io.github.jasondorjeshort.dystopo.areas.AreaDetail.of(a))
        assertEquals("Around here", a.name)
        assertTrue(a.bounds.minLat < 46.7864 && a.bounds.maxLat > 46.7864)
        assertEquals(180.0, FirstRun.boxAround(-16.8, 179.99, FirstRun.HALF_SIDE_KM).maxLon) // Taveuni, Fiji: its side of the 180th meridian
    }

    private fun record(state: String, error: String? = null, bytes: Long = 0L) =
        Areas.Record(id = "a", name = "Around here", area = aroundMeArea(FirstRun.boxAround(46.7864, -121.7366, FirstRun.HALF_SIDE_KM), null), createdAt = 1L, state = state, error = error, bytes = bytes)

    private fun card(aroundMe: String = "started", r: Areas.Record? = null, percent: Double? = null, running: Boolean = false, tapped: Boolean = running) =
        firstRunView(null, aroundMe, r?.let { firstMapOf(it, percent, running, tapped) }, catalogue = false)

    private val idle = FirstRunView("No map on this phone yet", false, null)
    private fun downloading(line: String) = FirstRunView("Downloading your first map", true, line)

    /** The owner, 2026-12-30: idle, finding the location, downloading, failed, cancelled, done. */
    @Test
    fun theCardInEachState() {
        assertEquals(idle, card("idle"))
        assertEquals(idle.copy(line = "Finding your location..."), card("locating"))
        assertEquals(idle, card("failed")) // no location: the card's message says why
        assertEquals(downloading("Downloading a map..."), card("starting"))
        assertEquals(downloading("Around here: Waiting"), card(r = record("pending"), tapped = true)) // T590b: the word of its row, while no download is at work
        assertEquals(downloading("Downloading Around here: 40%"), card(r = record("downloading"), percent = 40.7, running = true))
        assertEquals(idle.copy(line = "Download failed: the network stopped answering."), card(r = record("partial", RESUME_STALLED), tapped = true))
        assertEquals(idle.copy(line = "Download failed"), card(r = record("partial", RESUME_STOPPED)))
        assertEquals(idle.copy(line = "Download failed: the connection dropped"), card(r = record("failed", "the connection dropped")))
        assertEquals(downloading("Downloading Around here: 1%"), card(r = record("failed", "the connection dropped"), percent = 1.0, running = true)) // tried again
        assertEquals(idle, card(r = record("cancelled")))
        assertEquals(idle, card(r = record("done", bytes = mb)))
    }

    /** After a restart the step is `idle` again and only the saved record speaks. */
    @Test
    fun aRestartInTheMiddleShowsTheSame() {
        assertEquals(downloading("Around here: Waiting"), card("idle", record("downloading"), tapped = true))
        assertEquals(downloading("Around here: Waiting"), card("idle", record("partial", RESUME_INTERRUPTED), tapped = true)) // repaired at the start, not yet at work
        assertEquals(idle.copy(line = "Download failed: the network stopped answering."), card("idle", record("partial", RESUME_STALLED), tapped = true))
    }

    @Test
    fun aMapFromTheServerOrAFile() {
        assertEquals(downloading("Downloading a map..."), firstRunView(null, "idle", null, catalogue = true))
        val importing = importLine(mapOf("bytesDone" to 1048576L, "bytesTotal" to 2097152L))
        assertEquals(FirstRunView("Importing your first map", true, "Importing: 1.0 MB of 2.0 MB"), firstRunView(importing, "idle", null, catalogue = false))
        assertEquals("Importing your first map", firstRunView(importing, "idle", FirstMap(true, "Downloading Around here"), catalogue = true).title) // the title is of the line below
        assertEquals(downloading("Downloading a map..."), firstRunView(null, "idle", FirstMap(false, "Download failed"), catalogue = true)) // an older failure is not the news
    }

    @Test
    fun noSecondDownloadIsOfferedMeanwhile() {
        val during = firstRunChoices("http://10.0.0.2:9021", false, mb, ContourUnits.METERS, downloading = true)
        assertEquals(listOf("look", "server", "import"), during.map { it.id })
        assertTrue(during.none { it.weight == ChoiceWeight.FILLED || "Saves about" in it.sentence })
    }

    /** What holds nothing keeps the card up; a map saved in part is a map, and so is one of which the record does not say. */
    @Test
    fun onlyAnAreaWithNothingSavedIsNoMap() {
        assertFalse(MapMessage.heldArea(record("partial", RESUME_STALLED)))
        assertTrue(MapMessage.heldArea(record("partial", RESUME_STALLED, bytes = 1L)))
        assertTrue(MapMessage.heldArea(record("partial").copy(heldInPart = true)))
        assertTrue(MapMessage.heldArea(record("partial").copy(cursor = io.github.jasondorjeshort.dystopo.app.areas.DownloadCursor(null))))
        assertTrue(MapMessage.heldArea(record("done")))
    }

    /** T590b (the owner, 2026-12-30): the title and the button come back after a failure, also with a part saved. */
    @Test
    fun aFailureWithAPartSavedKeepsTheCard() {
        fun shows(vararg r: Areas.Record, own: Set<String> = setOf("a")) = MapMessage.firstUnfinished(r.toList(), { false }) { own }
        val failed = record("partial", RESUME_STALLED, bytes = mb)
        assertTrue(shows(failed))
        assertEquals(idle.copy(line = "Download failed: the network stopped answering."), card("idle", failed, tapped = true)) // idle: also after a restart
        assertTrue(shows(record("partial", RESUME_STOPPED, bytes = mb)))
        assertTrue(shows(record("downloading", bytes = mb))) // tried again
        assertTrue(shows(record("pending", bytes = mb)))
        for (s in listOf("downloading", "pending")) assertTrue(MapMessage.open(record(s, bytes = mb)) { false }, "T637: the card's line speaks of it: $s")
        assertFalse(MapMessage.open(record("cancelled", bytes = mb).copy(cancelled = true)) { true })
        assertTrue(shows(failed, failed.copy(id = "b"))) // another part of a map is no whole one

        assertFalse(shows(failed, own = emptySet())) // not from the card
        assertFalse(shows(failed.copy(id = "b"), record("cancelled")))
        assertFalse(shows(record("done", bytes = mb)))
        assertFalse(shows(failed, record("done", bytes = mb).copy(id = "b"))) // one whole area
        assertFalse(shows(record("partial", RESUME_PAUSED, bytes = mb)))
        assertFalse(shows(record("partial", RESUME_INTERRUPTED, bytes = mb)))
        assertFalse(shows(record("partial", null, bytes = mb)))
        assertFalse(shows(failed.copy(cancelled = true)))
        assertFalse(shows(failed.copy(autoResume = AutoResume(stopped = AutoResume.STOP_CAP)))) // not failed: its tap goes on
    }

    /** T590b: a tap clears the error at once, and the download begins when its turn has come and there is a network. */
    @Test
    fun aRetryThatWaitsKeepsTheCard() {
        fun shows(r: Areas.Record, tapped: Boolean = true, own: Set<String> = setOf("a")) = MapMessage.firstUnfinished(listOf(r), { tapped && it == "a" }) { own }
        val again = record("partial", RESUME_STALLED, bytes = mb).copy(autoResume = AutoResume(failures = 3)).tapped()
        assertEquals("partial" to null, again.state to again.error)
        assertTrue(shows(again))
        assertTrue(MapMessage.unfinishedInPart(again) { true }) // among those that the card's line speaks of
        assertEquals(downloading("Around here: Waiting"), card("idle", again, tapped = true))

        assertFalse(shows(again, tapped = false))
        assertFalse(shows(again, own = emptySet()))
        assertFalse(shows(again.copy(cancelled = true)))
        assertFalse(shows(record("partial", RESUME_PAUSED, bytes = mb))) // their taps are stored still
        assertFalse(shows(record("partial", RESUME_INTERRUPTED, bytes = mb)))
    }

    @Test
    fun whoStartedItIsReadOnlyWhenItMatters() {
        var reads = 0
        val own = { reads++; setOf("a") }
        assertFalse(MapMessage.firstUnfinished(listOf(record("done", bytes = mb)), { true }, own))
        assertFalse(MapMessage.firstUnfinished(emptyList(), { true }, own))
        assertEquals(0, reads)
        assertTrue(MapMessage.firstUnfinished(listOf(record("partial", RESUME_STALLED, bytes = mb)), { false }, own))
        assertEquals(1, reads)
    }

    @Test
    fun aSecondTryAtTheSamePlaceIsTheSameArea() {
        val box = { lat: Double, lon: Double, km: Double -> FirstRun.boxAround(lat, lon, km) }
        assertTrue(sameSpot(box(46.7864, -121.7366, 8.0), box(46.7870, -121.7350, 8.0)))
        assertFalse(sameSpot(box(46.7864, -121.7366, 8.0), box(46.8530, -121.7600, 8.0)))
        assertFalse(sameSpot(box(46.7864, -121.7366, 3.0), box(46.7864, -121.7366, 8.0)))
    }
}
