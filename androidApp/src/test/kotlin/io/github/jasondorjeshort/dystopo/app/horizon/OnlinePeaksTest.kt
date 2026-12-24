package io.github.jasondorjeshort.dystopo.app.horizon

import io.github.jasondorjeshort.dystopo.app.viewshed.ViewshedText
import io.github.jasondorjeshort.dystopo.areas.AreaOfInterest
import io.github.jasondorjeshort.dystopo.areas.AreaShape
import io.github.jasondorjeshort.dystopo.areas.TileSet
import io.github.jasondorjeshort.dystopo.dem.Viewshed
import io.github.jasondorjeshort.dystopo.packs.Holdings
import io.github.jasondorjeshort.dystopo.packs.PackBounds
import io.github.jasondorjeshort.dystopo.packs.VectorProfile
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * T403: the peak names read from the online map as an offline download the press starts ([OnlinePeaks]): what it asks for
 * (the tiles no offline source answered), when it is refused before any request, the area that keeps its tiles, and the
 * sentences the two views show.
 */
class OnlinePeaksTest {
    private val lat = 46.86302 // Liberty Cap (a public summit)
    private val lon = -121.77489

    private fun door(maps: List<Holdings.Holding>, tile: () -> ByteArray?) =
        io.github.jasondorjeshort.dystopo.app.HeldTiles(maps, { emptyList() }, { null }, { _, _ -> null }, sourceSet = false, readMap = { _, _, _, _, _ -> tile() })

    @Test
    fun withNoSourceEveryTileOfTheBandsIsUnansweredAndWithinTheTerms() {
        for ((rangeM, most) in listOf(30_000.0 to 200, 100_000.0 to 400)) {
            val r = HorizonData.readPeaks({ _, _, _ -> emptyList() }, lat, lon, rangeM, null)
            assertEquals(0, r.tiles)
            val zooms = r.unanswered.map { it.z }.toSet()
            assertEquals(12, zooms.max(), "the near band is z12")
            assertEquals(Viewshed.peakZoom(lat, rangeM), zooms.min(), "the far band is the range's zoom")
            assertTrue(r.unanswered.size in 50..most, "${r.unanswered.size} tiles at ${rangeM / 1000} km")
            assertEquals(r.unanswered.size, r.unanswered.toSet().size, "each tile asked once")
            assertTrue(r.unanswered.size <= 3_000, "within the public map source's cap per download")
        }
    }

    @Test
    fun aMapThatAnswersLeavesNothingToReadOnline() {
        val empty = io.github.jasondorjeshort.dystopo.mvt.VectorTile(listOf(io.github.jasondorjeshort.dystopo.mvt.Layer("mountain_peak", emptyList(), 4096))).encode()
        val map = Holdings.Holding("wide", Holdings.Kind.MAP, Holdings.Stored(8, 14, PackBounds(lon - 3, lat - 3, lon + 3, lat + 3)), null, VectorProfile.OUTDOORS)
        val r = HorizonData.readPeaks(HorizonData.inDoorOrder(door(listOf(map)) { empty }, listOf(map)), lat, lon, 30_000.0, null)
        assertTrue(r.tiles > 0)
        assertTrue(r.unanswered.isEmpty(), "every tile answered (no names in them): nothing to fetch")
    }

    @Test
    fun refusedBeforeAnyRequestInOrder() {
        fun of(fetcher: Boolean = true, direct: Boolean = true, mobileOff: Boolean = false, used: Long = 0, cap: Long = 300L shl 20, net: Boolean = true, tiles: Int = 110, budget: Boolean = false) =
            OnlinePeaks.refusalOf(fetcher, direct, mobileOff, used, cap, net, tiles, budget)
        assertNull(of())
        assertEquals(OnlinePeaks.Refusal.NO_SOURCE, of(fetcher = false, net = false))
        assertEquals(OnlinePeaks.Refusal.MOBILE_OFF, of(mobileOff = true, used = 400L shl 20))
        assertEquals(OnlinePeaks.Refusal.LIMIT, of(used = 300L shl 20, net = false))
        assertEquals(OnlinePeaks.Refusal.OFFLINE, of(net = false))
        assertEquals(OnlinePeaks.Refusal.CAP, of(tiles = 3_001))
        assertNull(of(tiles = 3_000))
        assertEquals(OnlinePeaks.Refusal.BUDGET, of(budget = true))
        // With a server set the public source's limits do not apply; the network and the budget still do.
        assertNull(of(direct = false, mobileOff = true, used = 400L shl 20, tiles = 5_000))
        assertEquals(OnlinePeaks.Refusal.OFFLINE, of(direct = false, net = false))
    }

    @Test
    fun theSentencesSayWhatToDo() {
        assertEquals(
            "No peak names: the online data limit for this session (300 MB) is reached. Raise it in Settings › Sources, or download an area here.",
            HorizonText.noPeakNames(OnlinePeaks.Refusal.LIMIT.clause(300)),
        )
        assertEquals(
            "No named peaks: the phone is offline. Connect once and the names are kept on this phone for offline use, or download an area here.",
            ViewshedText.noPeaks(0, 0, OnlinePeaks.Refusal.OFFLINE.clause()),
        )
        assertEquals(HorizonText.PEAKS_NO_MAP, HorizonText.noPeakNames(null))
        assertEquals(ViewshedText.NO_PEAK_NAMES, ViewshedText.noPeaks(0, 0, null))
        // A source answered: the online read's refusal is not the reason.
        assertEquals(ViewshedText.NO_PEAKS_LAYER, ViewshedText.noPeaks(12, 0, OnlinePeaks.Refusal.OFFLINE.clause()))
        for (r in OnlinePeaks.Refusal.entries) assertTrue(r.clause(300).endsWith("."), r.key)
    }

    @Test
    fun theKeptAreaIsTheDiscToZ12WithNoElevation() {
        val near = OnlinePeaks.areaFor(lat, lon, 15_000.0, 12)
        assertTrue(near.shape is AreaShape.Corridor)
        val far = OnlinePeaks.areaFor(lat, lon, 100_000.0, 10)
        assertTrue(far.shape is AreaShape.Polygon, "past 20 km a disc is a polygon circle")
        for (a in listOf(near, far)) {
            assertEquals(12, a.maxZoom)
            assertEquals(0, a.demMaxZoom, "no elevation tile is the area's")
            assertTrue(OnlinePeaks.isPeakArea(a))
            assertEquals(a.id, AreaOfInterest.parse(a.json()).id, "it reads back as the same area")
            assertEquals(0, AreaOfInterest.parse(a.json()).demMaxZoom)
        }
        assertEquals(10, far.minZoom)
        assertEquals(OnlinePeaks.areaFor(lat, lon, 30_000.0, 11).id, OnlinePeaks.areaFor(lat, lon, 30_000.0, 11).id, "the same press, the same area")
        assertFalse(OnlinePeaks.isPeakArea(AreaOfInterest.around(io.github.jasondorjeshort.dystopo.areas.AreaPoint(lat, lon), 30_000.0, 8, 15)))
        assertFalse(OnlinePeaks.isPeakArea(AreaOfInterest.around(io.github.jasondorjeshort.dystopo.areas.AreaPoint(lat, lon), 30_000.0, 8, 14).withZooms(8, 14, 13)))
    }

    @Test
    fun theKeptAreaIsNamedForThePoint() {
        // T421 (ADR 0075): named by the view whose press kept it
        assertEquals("Seen from the Horizon view, 30 km around Liberty Cap", OnlinePeaks.nameFor(OnlinePeaks.View.HORIZON, "Liberty Cap", "30 km", lat, lon))
        assertEquals("What can I see from here, 30 km around Liberty Cap", OnlinePeaks.nameFor(OnlinePeaks.View.VIEWSHED, "Liberty Cap", "30 km", lat, lon))
        assertEquals("Seen from the Panorama, 100 km around Liberty Cap", OnlinePeaks.nameFor(OnlinePeaks.View.PANORAMA, "Liberty Cap", "100 km", lat, lon)) // T430
        assertEquals("Seen from the Horizon view, 19 mi around 46.8630, -121.7749", OnlinePeaks.nameFor(OnlinePeaks.View.HORIZON, null, "19 mi", lat, lon))
    }

    @Test
    fun aReadNamedBeforeT421IsShownInTheNewWordsAndItsLineNamesWhatItHolds() {
        assertEquals("Seen from the sky views, 30 km around Liberty Cap", OnlinePeaks.titleOf("Peak names, 30 km around Liberty Cap"))
        assertEquals("Seen from the Horizon view, 30 km around Liberty Cap", OnlinePeaks.titleOf("Seen from the Horizon view, 30 km around Liberty Cap"))
        assertEquals("My peaks", OnlinePeaks.titleOf("My peaks"), "a renamed read keeps its name")
        val line = OnlinePeaks.holdsLine(10)
        assertEquals("Peak names and heights, and town names, zooms 10 to 12; no terrain", line)
        assertFalse("z0" in line || "elevation to" in line)
    }

    @Test
    fun aSecondReadAddsItsTilesToTheFirst() {
        val first = OnlinePeaks.setsOf(listOf(OnlinePeaks.Tile(12, 10, 20), OnlinePeaks.Tile(12, 11, 20), OnlinePeaks.Tile(11, 5, 10)))
        val both = OnlinePeaks.setsOf(listOf(OnlinePeaks.Tile(12, 11, 20), OnlinePeaks.Tile(12, 12, 21)), first)
        assertEquals(4, both.values.sumOf { it.size })
        assertTrue(both.getValue(12).contains(12, 21) && both.getValue(12).contains(10, 20) && both.getValue(11).contains(5, 10))
        assertEquals(3, first.values.sumOf(TileSet::size), "the first is not changed")
    }

    @Test
    fun theNamesLineSaysTheOnlineMapWithoutTheAreasName() {
        assertEquals(HorizonText.NAMES_ONLINE, HorizonData.namesFrom(listOf("Peak names, 30 km around Liberty Cap"), listOf(OnlinePeaks.KIND)))
        assertEquals("Names from the online map, kept on this phone.", HorizonData.namesFrom(listOf("a", "b"), listOf(OnlinePeaks.KIND, OnlinePeaks.KIND)))
        assertEquals(
            "Names from the offline map wide and the online map, kept on this phone.",
            HorizonData.namesFrom(listOf("Peak names, 30 km around Liberty Cap", "wide"), listOf(OnlinePeaks.KIND, "map")),
        )
        assertEquals(
            "Names from the downloaded area Summit tiles and the online map, kept on this phone.",
            HorizonData.namesFrom(listOf("Summit tiles", "p"), listOf("area", OnlinePeaks.KIND)),
        )
        // T396's sentences stand without an online read.
        assertEquals("Names from the downloaded area Summit tiles.", HorizonData.namesFrom(listOf("Summit tiles"), listOf("area")))
    }

    @Test
    fun aKeptReadReadsAsTheOnlineMap() {
        val bytes = io.github.jasondorjeshort.dystopo.mvt.VectorTile(
            listOf(
                io.github.jasondorjeshort.dystopo.mvt.Layer(
                    "mountain_peak",
                    listOf(
                        io.github.jasondorjeshort.dystopo.mvt.Feature(
                            null, mapOf("class" to io.github.jasondorjeshort.dystopo.mvt.Value.StringValue("peak"), "name" to io.github.jasondorjeshort.dystopo.mvt.Value.StringValue("Columbia Crest")),
                            io.github.jasondorjeshort.dystopo.mvt.Geometry.Points(listOf(io.github.jasondorjeshort.dystopo.mvt.TilePoint(2048, 2048))),
                        ),
                    ),
                    4096,
                ),
            ),
        ).encode()
        val rows = OnlinePeaks.setsOf(HorizonData.readPeaks({ _, _, _ -> emptyList() }, lat, lon, 30_000.0, null).unanswered)
        val kept = HorizonData.KeptPeaks("Peak names, 30 km around Liberty Cap", { z, x, y -> rows[z]?.contains(x, y) == true }) { _, _, _ -> bytes }
        val r = HorizonData.readPeaks(HorizonData.inDoorOrder(door(emptyList()) { null }, emptyList(), listOf(kept)), lat, lon, 30_000.0, null)
        assertTrue(r.unanswered.isEmpty(), "the kept tiles answer every tile asked: a second press reads nothing")
        assertEquals(listOf(OnlinePeaks.KIND), r.kinds)
        assertEquals(HorizonText.NAMES_ONLINE, HorizonData.namesFrom(r.maps, r.kinds))
    }

    @Test
    fun namesKeptUnderTheServerBeforeComeAlongAndAreNotKeptTwice() {
        val a = OnlinePeaks.Tile(12, 10, 20)
        val b = OnlinePeaks.Tile(12, 11, 20)
        val c = OnlinePeaks.Tile(12, 12, 20) // read under the new server by this press
        val store = hashMapOf("old/peaks/${a.path}" to "a", "old/peaks/${b.path}" to "b", "old/peaks/12/99/99.pbf" to "another's", "new/peaks/${c.path}" to "c")
        val left = OnlinePeaks.bringAlong(
            OnlinePeaks.setsOf(listOf(a, b, c)), listOf("old/peaks", "new/peaks"), "new/peaks",
            { copy, t -> store["$copy/${t.path}"]?.toByteArray() }, store::containsKey, { k, v -> store[k] = String(v) },
        )
        assertEquals(listOf("a", "b", "c"), listOf(a, b, c).map { store["new/peaks/${it.path}"] })
        assertEquals("a", store["old/peaks/${a.path}"], "nothing goes before the row names the new server")
        // Another kept read still reads b under the old server; one of the new server does not count.
        val others = listOf(setOf("old/peaks") to OnlinePeaks.setsOf(listOf(b)), setOf("new/peaks") to OnlinePeaks.setsOf(listOf(a)))
        assertEquals(emptyList(), OnlinePeaks.unread(left, others, saved = false), "the row not saved: the old one still reads them")
        for (k in OnlinePeaks.unread(left, others)) store.remove(k)
        assertEquals(setOf("new/peaks/${a.path}", "new/peaks/${b.path}", "new/peaks/${c.path}", "old/peaks/${b.path}", "old/peaks/12/99/99.pbf"), store.keys)
        // The same server: nothing to do.
        assertTrue(OnlinePeaks.bringAlong(OnlinePeaks.setsOf(listOf(a)), listOf("new/peaks"), "new/peaks", { _, _ -> null }, { true }, { _, _ -> error("put") }).isEmpty())
    }
}
