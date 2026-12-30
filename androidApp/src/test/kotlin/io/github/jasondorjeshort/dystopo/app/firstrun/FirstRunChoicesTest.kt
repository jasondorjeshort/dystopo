package io.github.jasondorjeshort.dystopo.app.firstrun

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

    @Test
    fun theCardFollowsThatArea() {
        assertEquals("Downloading Around here: 40%", aroundMeLine("Around here", "downloading", null, 40.7, underWay = true))
        assertEquals("Downloading Around here", aroundMeLine("Around here", "pending", null, null, underWay = false))
        assertEquals("Download failed: the connection dropped", aroundMeLine("Around here", "failed", "the connection dropped", null, underWay = false))
        assertEquals("Downloading Around here: 1%", aroundMeLine("Around here", "failed", "the connection dropped", 1.0, underWay = true))
        assertEquals(null, aroundMeLine("Around here", "done", null, 100.0, underWay = false))
        assertEquals(null, aroundMeLine("Around here", "cancelled", null, null, underWay = false))
    }
}
