package io.github.jasondorjeshort.dystopo.app

import io.github.jasondorjeshort.dystopo.mvt.Feature
import io.github.jasondorjeshort.dystopo.mvt.Geometry
import io.github.jasondorjeshort.dystopo.mvt.Layer
import io.github.jasondorjeshort.dystopo.mvt.TilePoint
import io.github.jasondorjeshort.dystopo.mvt.Value
import io.github.jasondorjeshort.dystopo.mvt.VectorTile
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** T565b: only a tile in view that another copy answers now is drawn again, and only once ([ServedTiles]). */
class ServedTilesTest {
    private val a = ServedTiles.Tile("osm", 12, 1, 1)
    private val b = ServedTiles.Tile("osm", 12, 2, 1)
    private val lines = ServedTiles.Tile("contours", 9, 1, 1)

    private fun copy(id: String?, of: ServedTiles.Of) = listOf(ServedTiles.Copy(id, of))
    private val none = copy(null, ServedTiles.Of.NOTHING)
    private val map = copy("map:x", ServedTiles.Of.MAP)
    private val area = copy("s/osm", ServedTiles.Of.AREA)
    private val browsed = copy("t/osm", ServedTiles.Of.BROWSED)

    @Test
    fun aTileWhoseCopyChangedIsToldOnce() {
        val s = ServedTiles()
        s.note(a, map)
        s.note(b, map)
        assertEquals(emptyList(), s.stale({ true }) { map })
        val now = { t: ServedTiles.Tile -> if (t == a) area else map }
        assertEquals(emptyList(), s.stale({ it != a }, now = now), "out of view")
        assertEquals(listOf(a), s.stale({ true }, now = now))
        assertEquals(emptyList(), s.stale({ true }, now = now), "told once; the map asks for it again and it is noted anew")
    }

    @Test
    fun aTileNoLongerHeldStaysDrawn() {
        val s = ServedTiles()
        s.note(b, area)
        assertEquals(emptyList(), s.stale({ true }) { none })
    }

    @Test
    fun aTileOnlineMadeOrCutIsStaleOnceACopyHoldsIt() {
        val s = ServedTiles(keep = 1)
        s.note(b, none)
        s.note(a, none)
        assertEquals(listOf(a), s.stale({ true }) { area }, "the older one is forgotten")
    }

    @Test
    fun anEdgeTilesTagNamesBothCopiesAndBothSizes() {
        val now = ServedTiles.tag("edge:map:m@1+s/osm@7", listOf(500, 90))
        assertEquals(now, ServedTiles.tag("edge:map:m@1+s/osm@7", listOf(500, 90)), "a second ask is answered 304")
        val others = listOf(
            ServedTiles.tag("edge:map:m@2+s/osm@7", listOf(500, 90)), ServedTiles.tag("edge:map:m@1+s/osm@8", listOf(500, 90)),
            ServedTiles.tag("edge:map:m@1+s/osm@7", listOf(501, 90)), ServedTiles.tag("edge:map:m@1+s/osm@7", listOf(500, 91)),
            ServedTiles.tag("edge:map:m@1+s/osm@7", listOf(499, 91)), // one grew as the other shrank
        )
        assertEquals(6, (others + now).toSet().size)
        val s = ServedTiles()
        s.note(a, copy("edge:map:m@1+s/osm@7", ServedTiles.Of.AREA))
        assertEquals(listOf(a), s.stale({ true }) { copy("edge:map:m@1+s/osm@8", ServedTiles.Of.AREA) }, "the area's tile changed under the map's edge")
    }

    /** T601: MapLibre cannot place a level name on a line, so the phone's answer has the lake's point; a map's own point stays. */
    @Test
    fun aVectorTilesAnswerNamesALakeAtAPoint() {
        fun tile(g: Geometry) = VectorTile(listOf(Layer("water_name", listOf(Feature(3, mapOf("name" to Value.StringValue("Test Lake")), g))))).encode()
        val line = tile(Geometry.Lines(listOf(listOf(TilePoint(1000, 1000), TilePoint(3000, 1000)))))
        val served = VectorTile.decode(ServedTiles.body("osm", 200, line)).layers.single().features.single()
        assertEquals(Geometry.Points(listOf(TilePoint(2000, 1000))), served.geometry)
        assertEquals("Test Lake", served.properties.getValue("name").asText())
        val point = tile(Geometry.Points(listOf(TilePoint(5, 5))))
        assertSame(point, ServedTiles.body("osm", 200, point))
        assertSame(line, ServedTiles.body("contours", 200, line))
        assertSame(line, ServedTiles.body("osm", 404, line))
        val routes = File("..", "androidApp/src/main/kotlin/io/github/jasondorjeshort/dystopo/app/Routes.kt").readText()
        assertTrue("ServedTiles.body(kind, res.status, res.body)" in routes, "the tile route answers with it")
    }

    /** T568: beside a contour tile's own ground an area that comes or goes changes its lines; a browsed tile, or an area's of the same copy, does not. */
    @Test
    fun besideATileOnlyAnAreaThatComesOrGoesRedrawsIt() {
        fun beside(c: List<ServedTiles.Copy>) = map + c.map { it.copy(beside = true) }
        val sameCopy = copy("t/osm", ServedTiles.Of.AREA)
        for ((was, now, redrawn) in listOf(Triple(none, area, true), Triple(area, none, true), Triple(area, browsed, true), Triple(none, browsed, false), Triple(browsed, none, false), Triple(browsed, sameCopy, false), Triple(sameCopy, browsed, false))) {
            val s = ServedTiles()
            s.note(lines, beside(was))
            assertEquals(if (redrawn) listOf(lines) else emptyList(), s.stale({ true }) { beside(now) }, "$was to $now")
        }
    }

    /** T568: a download's elevation tiles land one by one under a tile with cliffs: its ticks are drawn once, at the end. */
    @Test
    fun ticksAloneWaitForTheDownloadsEnd() {
        fun over(tiles: Int, vector: String = "map:x") = copy(vector, ServedTiles.Of.MAP) + List(4) { ServedTiles.Copy(if (it < tiles) "s/dem" else null, if (it < tiles) ServedTiles.Of.AREA else ServedTiles.Of.NOTHING, ticks = true) }
        val s = ServedTiles()
        s.note(a, over(0))
        for (n in 1..4) {
            assertEquals(emptyList(), s.stale({ true }, downloading = true) { over(n) }, "$n landed")
            assertTrue(s.waiting, "looked at again though nothing more changes")
        }
        assertEquals(listOf(a), s.stale({ true }) { over(4) }, "the download ended")
        assertFalse(s.waiting)
        s.note(a, over(4))
        assertEquals(emptyList(), s.stale({ true }) { over(4) })
        assertEquals(listOf(a), s.stale({ true }, downloading = true) { over(4, "s/osm") }, "its own copy changed: at once")
        s.note(a, over(4))
        assertEquals(listOf(a), s.stale({ true }) { over(0) }, "the area removed: at once")
        s.note(a, over(0))
        s.stale({ true }, downloading = true) { over(1) }
        s.stale({ false }, downloading = true) { over(1) }
        assertTrue(s.leftView, "looked for when the view comes back")
    }

    /** T568: a download that lands nothing more (no network, or it fetches elsewhere) holds no ticks back for good; then all are drawn at once. */
    @Test
    fun ticksWaitOnlyWhileElevationLands() {
        fun over(tiles: Int) = map + List(4) { ServedTiles.Copy(if (it < tiles) "s/dem" else null, if (it < tiles) ServedTiles.Of.AREA else ServedTiles.Of.NOTHING, ticks = true) }
        val s = ServedTiles()
        s.note(a, over(0), at = 10)
        s.note(b, over(0), at = 10)
        fun look(at: Long, onA: Int, onB: Int, view: (ServedTiles.Tile) -> Boolean = { true }) = s.stale(view, at = at, downloading = true) { t -> over(if (t == a) onA else onB) }
        val wait = ServedTiles.WAIT_MS
        assertEquals(emptyList(), look(1_000, 1, 0))
        assertEquals(emptyList(), look(wait, 1, 1), "one landed under the other tile")
        assertEquals(emptyList(), look(wait + 5_000, 1, 1))
        assertEquals(emptyList(), look(2 * wait - 1, 1, 1) { it == a }, "one out of view and back is no landing")
        assertTrue(s.waiting)
        assertEquals(setOf(a, b), look(2 * wait, 1, 1).toSet())
        assertFalse(s.waiting)
    }

    /** T568 beside T602's hold: ticks wait for the download, and not again for fetches held back behind the view ([ServedTiles.stale]'s `coming`). */
    @Test
    fun ticksDoNotWaitASecondTimeForWhatIsFetchedBehind() {
        fun over(tiles: Int) = map + List(4) { ServedTiles.Copy(if (it < tiles) "s/dem" else null, if (it < tiles) ServedTiles.Of.AREA else ServedTiles.Of.NOTHING, ticks = true) }
        val s = ServedTiles()
        s.note(a, over(0), at = 10)
        assertEquals(emptyList(), s.stale({ true }, { true }, at = 1_000, downloading = true) { over(4) })
        assertEquals(listOf(a), s.stale({ true }, { true }, at = 1_000 + ServedTiles.WAIT_MS, downloading = true) { over(4) }, "nothing more landed")
        s.note(a, over(0), at = 40_000)
        assertEquals(emptyList(), s.stale({ true }, { true }, at = 41_000, downloading = true) { over(4) })
        assertEquals(listOf(a), s.stale({ true }, { true }, at = 42_000) { over(4) }, "the download ended")
    }

    /** T602's end of the wait, joined: a view that never gets whole (offline) draws the ticks at the very look that lets them go, and once. */
    @Test
    fun ticksLetGoAreDrawnAtOnceInAViewThatGetsNoFurther() {
        fun over(tiles: Int) = map + List(4) { ServedTiles.Copy(if (it < tiles) "s/dem" else null, if (it < tiles) ServedTiles.Of.AREA else ServedTiles.Of.NOTHING, ticks = true) }
        val s = ServedTiles()
        val stuck = io.github.jasondorjeshort.dystopo.app.online.BehindHold.View(whole = false, idle = false, moving = false, onScreen = true, pending = 0, lastTileAt = 900, lastCameraAt = 500)
        s.note(a, over(0), at = 10)
        s.note(b, map, at = 10)
        assertEquals(emptyList(), s.stale({ true }, at = 1_000, downloading = true) { t -> if (t == a) over(4) else map })
        assertEquals(0L, s.vectorsWaited)
        val at = 1_000 + ServedTiles.WAIT_MS
        // Another copy answers the tile beside it just then: one redraw for both, and no second wait.
        assertEquals(setOf(a, b), s.stale({ true }, at = at, downloading = true) { t -> if (t == a) over(4) else area }.toSet())
        assertEquals(ServedTiles.WAIT_MS, s.vectorsWaited)
        assertTrue(stuck.refreshDue(at, loaded = false, waited = s.vectorsWaited))
        assertFalse(stuck.refreshDue(at, loaded = false, waited = 0L), "counted from this look they would wait once more")
        s.note(a, over(4), at = at)
        s.note(b, area, at = at)
        assertEquals(emptyList(), s.stale({ true }, at = at + 2_000, downloading = true) { t -> if (t == a) over(4) else area }, "once")
        // One that did not wait here waits for its view as any other.
        assertEquals(listOf(b), s.stale({ true }, at = at + 4_000) { t -> if (t == a) over(4) else map })
        assertEquals(0L, s.vectorsWaited)
    }

    /** A pan away and back during a download: the time away is no wait for the view, which is loading its own tiles again. */
    @Test
    fun aTileThatWaitedOutOfViewDoesNotDrawAViewThatIsLoading() {
        fun over(tiles: Int) = map + List(4) { ServedTiles.Copy(if (it < tiles) "s/dem" else null, if (it < tiles) ServedTiles.Of.AREA else ServedTiles.Of.NOTHING, ticks = true) }
        val s = ServedTiles()
        s.note(a, over(0), at = 10)
        assertEquals(emptyList(), s.stale({ true }, at = 1_000, downloading = true) { over(4) })
        assertEquals(emptyList(), s.stale({ false }, at = 5_000, downloading = true) { over(4) })
        assertTrue(s.leftView)
        val back = 600_000L
        assertEquals(listOf(a), s.stale({ true }, at = back, downloading = true) { over(4) })
        assertEquals(ServedTiles.WAIT_MS, s.vectorsWaited)
        val loading = io.github.jasondorjeshort.dystopo.app.online.BehindHold.View(whole = false, idle = false, moving = false, onScreen = true, pending = 3, lastTileAt = back - 100, lastCameraAt = back - 2_000)
        assertFalse(loading.refreshDue(back, loaded = false, waited = s.vectorsWaited))
        assertTrue(loading.refreshDue(back, loaded = true, waited = s.vectorsWaited), "and at once when it is whole")
    }

    /** The bytes are compared for the tile's own ground alone: a neighbour's change redraws nothing, so nothing is read for it. */
    @Test
    fun aNeighboursBrowsedCopyIsNotCompared() {
        val s = ServedTiles()
        s.note(lines, map + map.map { it.copy(beside = true) })
        val at = Triple(9, 1, 1)
        val landed = listOf(browsed.single().copy(at = at), browsed.single().copy(at = Triple(9, 2, 1), beside = true))
        val compared = ArrayList<Triple<Int, Int, Int>?>()
        assertEquals(emptyList(), s.stale({ true }, mapsOwn = { compared += it.at; true }) { landed })
        assertEquals(listOf<Triple<Int, Int, Int>?>(at), compared)
    }

    // ---- T602: a browsed tile that lands is drawn once ----

    /** The refresh that comes for a landed tile draws it; nothing is asked for a second time, and nothing is left undrawn if it did not. */
    @Test
    fun aBrowsedTileIsLeftToTheRefreshComingForIt() {
        for (before in listOf(map, none, copy("t/osm@1", ServedTiles.Of.BROWSED))) {
            val s = ServedTiles()
            s.note(a, before, at = 10)
            assertEquals(emptyList(), s.stale({ true }, { it == "osm" }) { browsed }, "$before: its own refresh is coming")
            assertTrue(s.waiting, "looked at again")
            assertEquals(listOf(a), s.stale({ true }) { browsed }, "$before: no refresh came, so it is drawn by this one")
            assertFalse(s.waiting)
        }
    }

    /** Skipped, failed, or never at rest because the camera moves on: the wait has an end. */
    @Test
    fun aRefreshThatNeverComesIsNotWaitedForForGood() {
        val s = ServedTiles()
        s.note(a, map, at = 10)
        fun look(at: Long) = s.stale({ true }, { true }, at) { browsed }
        assertEquals(emptyList(), look(1_000))
        assertEquals(emptyList(), look(1_000 + ServedTiles.WAIT_MS - 1))
        assertTrue(s.waiting)
        assertEquals(listOf(a), look(1_000 + ServedTiles.WAIT_MS), "still said to be coming, and drawn all the same")
        assertFalse(s.waiting)
        s.note(a, map, at = 50_000)
        assertEquals(emptyList(), look(51_000), "a new answer waits anew")
    }

    /** The network's copy of a map's edge tile often is the map's own, and whoever fetched it, a contour being made too, nothing is drawn again. */
    @Test
    fun aBrowsedCopyWithTheMapsOwnBytesIsNoChange() {
        val s = ServedTiles()
        val m = map.single()
        val w = browsed.single()
        s.note(lines, listOf(m, m))
        assertEquals(emptyList(), s.stale({ true }, mapsOwn = { true }) { listOf(m, w) })
        assertEquals(listOf(lines), s.stale({ true }, mapsOwn = { it.at != null }) { listOf(w, w.copy(at = Triple(9, 1, 1))) }, "the other one has other bytes")
        s.note(lines, none + none)
        assertEquals(listOf(lines), s.stale({ true }, mapsOwn = { error("no map's was drawn") }) { listOf(w, w) })
        var compared = 0
        for (id in listOf("map:x", null)) repeat(3) { assertEquals(id, s.mapOf("t/dem", 11, 1, if (id == null) 1 else 2) { compared++; id }) }
        assertEquals(2, compared, "each tile is read once")
    }

    /** Its refresh was skipped while it was out of view: it is found as it comes back, with no other change to look for. */
    @Test
    fun aTileThatWaitedIsFoundWhenItsViewComesBack() {
        val s = ServedTiles()
        s.note(a, map, at = 10)
        s.stale({ true }, { true }) { browsed }
        assertEquals(emptyList(), s.stale({ false }) { browsed }, "the map moved away")
        assertFalse(s.waiting)
        assertTrue(s.leftView, "still to be looked for")
        assertEquals(listOf(a), s.stale({ true }) { browsed })
        assertFalse(s.leftView)
        s.note(a, map, at = 15)
        s.stale({ true }, { true }) { browsed }
        s.stale({ true }) { map }
        s.stale({ false }) { browsed }
        assertFalse(s.leftView, "seen again as it was drawn: it waits no more")
        s.note(b, map, at = 20)
        s.stale({ false }) { browsed }
        assertFalse(s.leftView, "one that never waited is asked for with its new copy")
    }

    /** A copy that landed while the tile was being made may not be in it. */
    @Test
    fun aTileIsNotedWithTheCopyItWasSurelyMadeFrom() {
        val m = map.single()
        val w = browsed.single()
        val n = none.single()
        assertEquals(listOf(m), ServedTiles.sure(map, browsed), "asked for from the map: found by the next look")
        assertEquals(listOf(w), ServedTiles.sure(none, browsed), "fetched by the ask itself")
        assertEquals(none, ServedTiles.sure(none, area), "a download's: a wider zoom may have been given in its place")
        val ticks = area.map { it.copy(ticks = true) }
        assertEquals(ticks, ServedTiles.sure(none.map { it.copy(ticks = true) }, ticks), "what the ticks were turned by is known")
        assertEquals(listOf(m, w, n), ServedTiles.sure(listOf(m, n, n), listOf(w, w, n)))
        assertEquals(area, ServedTiles.sure(area, browsed))
        val s = ServedTiles()
        s.note(a, ServedTiles.sure(map, browsed))
        assertEquals(listOf(a), s.stale({ true }) { browsed })
    }

    /** Marking the older notes and making the source again belong together, in both sources' files (MapLibre's own classes: no unit test reaches them). */
    @Test
    fun bothSourcesMarkTheirNotesAsTheyAreMadeAgain() {
        for ((file, kinds) in listOf("DemSourceRefresh.kt" to "SOURCE_IDS", "OsmSourceRefresh.kt" to "listOf(SOURCE_ID)")) {
            val text = File("..", "androidApp/src/main/kotlin/io/github/jasondorjeshort/dystopo/app/online/$file").readText()
            val body = text.substringAfter("    fun refresh(style: Style, styleJson: String): Map<String, Any?> {").substringBefore("\n    }")
            val at = body.indexOf("val at = ServedTiles.clock()")
            val removed = body.indexOf("style.removeSource(")
            val added = body.lastIndexOf("style.addLayerAt(")
            assertTrue(at in 0 until removed && removed < added && added < body.indexOf("servedTiles.madeAgain($kinds, at)"), file)
        }
    }

    @Test
    fun aSourceMadeAgainLeavesAViewedTileToItsOwnRefresh() {
        val s = ServedTiles()
        s.note(a, map, at = 10)
        s.note(lines, map, at = 10)
        s.note(b, map, at = 30)
        s.madeAgain(listOf("osm"), 20)
        assertEquals(setOf(lines, b), s.stale({ true }) { browsed }.toSet(), "the vector tile drawn before may be gone from the map, the later one and the other source's are not")
    }

    /**
     * T568: the vector source's tiles are loaded ahead of its change, and MapLibre took them from its store as the source was replaced:
     * none was asked for again and their notes were dropped, so a vector tile that changed with an area's removal was not seen (on the emulator).
     */
    @Test
    fun aTileLoadedAheadStaysNotedOverTheChange() {
        val s = ServedTiles()
        s.note(a, map, at = 10)
        s.note(b, map, at = 10)
        s.note(lines, map, at = 10)
        s.loadingAhead("osm", 100)
        s.note(a, area, at = 110)
        s.madeAgain(listOf("osm"), 200)
        assertEquals(listOf(b), s.stale({ it != lines }) { area }, "drawn as it is held; the tile that was not asked for again is not")
        assertEquals(listOf(a), s.stale({ it != lines }) { map }, "the area is removed: the tile is asked for again")
        s.aheadOver("osm")
        s.note(a, map, at = 210)
        s.madeAgain(listOf("osm"), 300)
        assertEquals(emptyList(), s.stale({ it != lines }) { browsed }, "a source made again with nothing loaded ahead: a viewed tile there has its own refresh")
        assertEquals(setOf(lines, a), s.stale({ true }) { area }.toSet(), "an area's counts, and another source's are not touched")
    }

    @Test
    fun aChangeWhileTheTilesAreLoadedAheadIsNotLost() {
        val s = ServedTiles()
        s.loadingAhead("osm", 100)
        s.note(a, area, at = 110)
        val now = { _: ServedTiles.Tile -> map } // the area is removed before the source is replaced
        s.madeAgain(listOf("osm"), 200)
        s.aheadOver("osm")
        assertEquals(listOf(a), s.stale({ true }, now = now))
    }

    @Test
    fun aChangeGivenUpDropsNothing() {
        val s = ServedTiles()
        s.note(a, map, at = 10)
        s.loadingAhead("osm", 100)
        s.note(b, map, at = 110)
        s.aheadOver("osm") // skipped: the source was not replaced
        assertEquals(setOf(a, b), s.stale({ true }) { area }.toSet())
        s.note(b, map, at = 120)
        s.madeAgain(listOf("osm"), 300)
        assertEquals(emptyList(), s.stale({ true }) { browsed }, "and the loading ahead that was given up counts for no later change")
    }

    /**
     * Whether MapLibre asks for a tile again as its source is replaced is its own affair: one it was given shortly before may come from its
     * store. So the note of a tile that was not asked for again stays, for what an area brings or takes away. A viewed tile that lands
     * does not count there: it has its own refresh, and the tile may not be drawn any more (T602).
     */
    @Test
    fun aTileNotAskedForAgainIsStillFoundWhenAnAreaComesOrGoes() {
        for (ahead in listOf(true, false)) {
            val s = ServedTiles()
            s.note(a, area, at = 90) // a pan, or the refresh before
            s.note(b, map, at = 90)
            if (ahead) s.loadingAhead("osm", 100)
            s.madeAgain(listOf("osm"), 200)
            s.aheadOver("osm")
            assertEquals(emptyList(), s.stale({ true }) { if (it == a) area else browsed })
            assertEquals(listOf(a), s.stale({ true }) { map }, "ahead $ahead: the area is removed")
            assertEquals(emptyList(), s.stale({ true }) { map }, "told once")
            assertEquals(listOf(b), s.stale({ true }) { area }, "ahead $ahead: an area comes")
            s.note(b, map, at = 210)
            assertEquals(listOf(b), s.stale({ true }) { browsed }, "asked for again: noted as any other")
        }
    }

    /** The two calls stand where [CoveredOsmRefresh] loads ahead and ends, however it ends (MapLibre's own classes: no unit test reaches them). */
    @Test
    fun theVectorSourceSaysWhenItIsLoadedAhead() {
        val text = File("..", "androidApp/src/main/kotlin/io/github/jasondorjeshort/dystopo/app/online/OsmSourceRefresh.kt").readText()
        val begin = text.substringAfter("    private fun begin(").substringBefore("\n    }")
        val said = begin.indexOf("servedTiles.loadingAhead(OsmSourceRefresh.SOURCE_ID)")
        assertTrue(said >= 0 && said < begin.indexOf("loadAhead(style, styleJson)"))
        val steps = text.substringAfter("val steps = Steps {").substringBefore("\n        }")
        assertTrue("servedTiles.aheadOver(OsmSourceRefresh.SOURCE_ID)" in steps, steps)
    }

    /** With the last area gone nothing is looked up for the ticks any more: a vector tile noted with an area's elevation is then noted with less, not with other. */
    @Test
    fun ticksOfTheLastAreaAreTurnedBack() {
        val dem = ServedTiles.Copy("s/dem", ServedTiles.Of.AREA, ticks = true)
        val without = ServedTiles.Copy(null, ServedTiles.Of.NOTHING, ticks = true)
        val s = ServedTiles()
        s.note(a, map + dem)
        s.note(b, map + without)
        assertEquals(listOf(a), s.stale({ true }, { true }) { map }, "whatever refresh is coming; the tile whose ticks no area turned stays")
        assertFalse(s.waiting)
        assertEquals(emptyList(), s.stale({ true }) { map }, "told once")
        s.note(a, map)
        assertEquals(emptyList(), s.stale({ true }) { map }, "drawn again and noted with the short list")
        s.note(a, map + dem)
        assertEquals(emptyList(), s.stale({ true }, downloading = true) { map }, "during a download the ticks wait")
        assertTrue(s.waiting)
    }

    /** Only ticks count so: any other tile whose list got shorter holds less than it was drawn from, and stays drawn. */
    @Test
    fun aShorterListOfAnotherKindIsNoChange() {
        val s = ServedTiles()
        val shade = ServedTiles.Tile("shade", 9, 1, 1)
        s.note(lines, map + area)
        s.note(shade, map + browsed)
        s.note(a, map + area)
        assertEquals(emptyList(), s.stale({ true }) { map })
    }

    /** Lines loaded ahead over half a download are drawn again once the rest of it landed; a source replaced with nothing loaded ahead forgets them. */
    @Test
    fun linesLoadedAheadAreDrawnAgainOverWhatLandsLater() {
        val kinds = listOf("dem", "contours", "shade")
        val half = area + none
        val s = ServedTiles()
        for (k in kinds) s.loadingAhead(k, 100)
        s.note(lines, half, at = 110)
        s.madeAgain(kinds, 200)
        for (k in kinds) s.aheadOver(k)
        assertEquals(listOf(lines), s.stale({ true }) { area + area })
        s.note(lines, half, at = 310)
        s.madeAgain(kinds, 400)
        assertEquals(emptyList(), s.stale({ true }) { area + browsed }, "replaced directly: a viewed tile has its own refresh")
        assertEquals(listOf(lines), s.stale({ true }) { area + area }, "and an area's counts all the same")
    }

    /**
     * The elevation's sources are loaded ahead too, under hidden layers. With a download of 38 s on the emulator the first refresh drew lines
     * over half the elevation, their notes were dropped as the sources were replaced, and the rest of it was never drawn.
     */
    @Test
    fun theElevationSourcesSayWhenTheyAreLoadedAhead() {
        val text = File("..", "androidApp/src/main/kotlin/io/github/jasondorjeshort/dystopo/app/online/DemSourceRefresh.kt").readText()
        val start = text.substringAfter("object SeamlessDemRefresh {").substringAfter("    fun start(").substringBefore("\n    }")
        val at = start.indexOf("val at = ServedTiles.clock()")
        assertTrue(at >= 0 && at < start.indexOf("style.addSource(s)"), "the time is taken before the first new source is there")
        val said = start.indexOf("for (id in DemSourceRefresh.SOURCE_IDS) servedTiles.loadingAhead(id, at)")
        assertTrue(said >= 0 && said < start.indexOf("whenIdle(app, style)"))
        val end = start.substringAfter("        fun end(").substringBefore("\n        }")
        assertTrue("for (id in DemSourceRefresh.SOURCE_IDS) servedTiles.aheadOver(id)" in end, end)
        assertEquals(1, Regex("running = false").findAll(start).count(), "however it ends, it ends there")
    }

    /** What an area brings or takes away is drawn at once, whatever refresh is coming. */
    @Test
    fun anAreaNeverWaits() {
        val s = ServedTiles()
        s.note(a, browsed)
        assertEquals(listOf(a), s.stale({ true }, { true }) { area }, "a new area over the browsed tile")
        s.note(a, area)
        assertEquals(listOf(a), s.stale({ true }, { true }) { browsed }, "the area removed, back to the browsed tile")
        s.note(a, area)
        assertEquals(listOf(a), s.stale({ true }, { true }) { map }, "the area removed, back to the map")
        assertFalse(s.waiting)
    }

    /** Condition of the above: the note follows the landing, by the answer to the refresh's own ask. */
    @Test
    fun afterALandingAnAreaStillCountsBothWays() {
        val s = ServedTiles()
        s.note(a, map, at = 10)
        s.stale({ true }, { true }) { browsed }
        s.madeAgain(listOf("osm"), 20)
        s.note(a, browsed, at = 21)
        assertEquals(emptyList(), s.stale({ true }) { browsed }, "drawn already")
        assertEquals(listOf(a), s.stale({ true }) { area })
        s.note(a, area, at = 30)
        assertEquals(listOf(a), s.stale({ true }) { browsed })
    }

    /** The trace of a view: `contours/9/82/180` had the browsed tiles it read, then two it does not read landed for another zoom. */
    @Test
    fun linesThatFetchedTheirOwnElevationDoNotChangeByATileTheyDoNotRead() {
        val m = map.single()
        val n = none.single()
        val w = browsed.single()
        val s = ServedTiles()
        s.note(lines, listOf(m, n, w, n, w), fetched = true)
        assertEquals(emptyList(), s.stale({ true }) { listOf(m, w, w, w, w) })
        assertEquals(listOf(lines), s.stale({ true }) { listOf(w, w, w, w, w) }, "but by one the map had only a part of")
        s.note(lines, listOf(m, n, w, n, w), fetched = true)
        assertEquals(listOf(lines), s.stale({ true }) { listOf(m, area.single(), w, n, w) }, "and by an area's")
        s.note(lines, listOf(n, n), fetched = false)
        assertEquals(listOf(lines), s.stale({ true }) { listOf(n, w) }, "lines a map made are finer over the browsed tile, and lines made without a tile that was not there yet are whole")
    }
}
