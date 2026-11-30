package io.github.jasondorjeshort.dystopo.app.areas

import io.github.jasondorjeshort.dystopo.areas.AreaDetail
import io.github.jasondorjeshort.dystopo.areas.AreaLimit
import io.github.jasondorjeshort.dystopo.areas.AreaManifest
import io.github.jasondorjeshort.dystopo.areas.AreaOfInterest
import io.github.jasondorjeshort.dystopo.areas.AreaPoint
import io.github.jasondorjeshort.dystopo.areas.AreaShape
import io.github.jasondorjeshort.dystopo.areas.DetailChange
import io.github.jasondorjeshort.dystopo.areas.LocalItem
import io.github.jasondorjeshort.dystopo.areas.ManifestItem
import io.github.jasondorjeshort.dystopo.areas.TileSet
import io.github.jasondorjeshort.dystopo.areas.TilesItem
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * T407: a large area's Update (the owner's three choices for v0.1.48-alpha): a refused or stopped download never holds the queue (T406's),
 * an Update needed only for the elevation fetches the elevation alone (no vector tile against the public source's cap), and a lower
 * of detail frees what is on the phone with nothing fetched while a raise fetches only what it adds.
 */
class LargeAreaUpdateTest {
    private val ring = listOf(AreaPoint(46.76, -121.80), AreaPoint(46.76, -121.70), AreaPoint(46.82, -121.70), AreaPoint(46.82, -121.80))
    private val area = AreaOfInterest(AreaShape.Polygon(listOf(ring)), 8, 13, "Rainier less")
    private val src = File("src/main/kotlin/io/github/jasondorjeshort/dystopo/app/areas/AreaDownload.kt").readText()

    // (1) the queue

    @Test
    fun aQueuedStartRefusedAtItsTurnSaysWhyAndTheNextRuns() {
        // T406's queue (startOrQueue): its run's end tries the queued starts in turn until one runs; T407 writes a refusal's reason
        val queued = src.substring(src.indexOf("private fun startQueued()"), src.indexOf("// end T406", src.indexOf("private fun startQueued()")))
        assertTrue("while (job?.running != true)" in queued, "a refused one is passed over and the next tried")
        assertTrue("if (e !is CapRefused) Areas.update(id) { it.copy(error = e.message" in queued, "its row says why")
        assertTrue("startQueued() // T406" in src, "every run's end, whatever its state, starts the next")
    }

    @Test
    fun theResumeCheckPassesOverARecordRefusedNowToTheNextReady() {
        val oldest = record("a0001", "partial", createdAt = 1L)
        val next = record("a0002", "partial", createdAt = 2L)
        assertEquals("a0001", decide(listOf(oldest, next), null, 0L, 2048, userPresent = true).start)
        val d = decide(listOf(oldest, next), null, 0L, 2048, userPresent = true, refusedNow = setOf("a0001"))
        assertEquals("a0002", d.start)
        assertEquals(listOf("refused now", "ready"), d.unfinished.map { it["why"] })
        // the check loops over the ready ones in the same run (ResumeCheck.check)
        val check = File("src/main/kotlin/io/github/jasondorjeshort/dystopo/app/areas/ResumeCheck.kt").readText()
        assertTrue("refusedNow = triedNow" in check)
        assertTrue("AreaDownload.startOrQueue(record())" in File("src/main/kotlin/io/github/jasondorjeshort/dystopo/app/areas/AreasScreen.kt").readText(), "the rows' Update waits behind a running download")
    }

    // (2) the elevation alone

    @Test
    fun anUpdateOlderOnlyInItsElevationFetchesTheElevationAlone() {
        assertTrue(elevationOnlyUpdate("done", listOf("dem"), updating = false))
        assertFalse(elevationOnlyUpdate("done", listOf("dem", "osm"), updating = false), "older vector tiles: the whole area")
        assertFalse(elevationOnlyUpdate("done", listOf("osm"), updating = false))
        assertFalse(elevationOnlyUpdate("done", emptyList(), updating = false), "current: Download again is the whole area")
        assertFalse(elevationOnlyUpdate("done", null, updating = false), "not known")
        assertFalse(elevationOnlyUpdate("partial", listOf("dem"), updating = false), "a whole download cut short is not whole")
        assertTrue(elevationOnlyUpdate("partial", listOf("dem"), updating = true), "an elevation update cut short goes on as one")
        assertTrue(elevationOnlyUpdate("failed", listOf("dem"), updating = true))
    }

    @Test
    fun theElevationManifestHoldsNoVectorTileSoTheCapCountsNone() {
        // The owner's case in figures: a less-detail area of about 254,600 vector tiles (one long row stands for them).
        val vector = TileSet(13).apply { addRow(3000, 0, 254_599) }
        val dem = TileSet(13).apply { addRow(3000, 0, 254_599) }
        val whole = AreaManifest(
            area.id, "x", area, AreaManifest.STATUS_READY,
            listOf<ManifestItem>(
                TilesItem(AreaManifest.ROUTE_DEM, "png", "/dem/{z}/{x}/{y}.png", mapOf(13 to dem), 254_600L * 100_000),
                TilesItem(AreaManifest.ROUTE_OSM, "pbf", "/osm/{z}/{x}/{y}.pbf", mapOf(13 to vector), 254_600L * 20_000),
                LocalItem(ManifestItem.KIND_CONTOURS, "dem", true, "made on the phone"),
            ),
        )
        assertNotNull(capRefusalLine(whole.vectorTileCount.toLong(), lessHelps = false), "the whole area is refused, as on the owner's row")
        val m = demOnlyManifest(whole)
        assertEquals(0, m.vectorTileCount)
        assertNull(capRefusalLine(m.vectorTileCount.toLong(), lessHelps = false), "the elevation alone passes the cap")
        assertFalse(AreaLimit.overDirectCap(m.vectorTileCount.toLong()))
        assertEquals(254_600, m.tileCount)
        assertEquals(listOf(AreaManifest.ROUTE_DEM), m.items.filterIsInstance<TilesItem>().map { it.route })
        assertEquals(setOf(AreaManifest.ROUTE_DEM), m.walk().map { it.route }.toSet(), "the walk visits elevation rows alone")
        assertEquals(whole.id, m.id, "under the area's id, so its cursor and record are the area's")
    }

    @Test
    fun theElevationUpdateIsExemptAndResumableAsADownloadIs() {
        val start = src.substring(src.indexOf("fun start(area: AreaOfInterest"), src.indexOf("private class Refused"))
        // its manifest is kept for the cursor, and a resume takes the same manifest (the elevation alone again)
        assertTrue("if (demOnly && planned != null) saveUpdateManifest(planned)" in start)
        assertTrue("else if (demOnly) updateManifest(area.id)" in start)
        // the job runs inside the session cap's exemption as every download (run), and its end keeps the area's whole manifest
        assertTrue("OnlineService.get(app).direct.exempt { runJob(j, fetcher) }" in src)
        assertTrue("else if (j.demOnly) saveUpdateManifest(m) else Areas.saveManifest(m)" in src)
        assertTrue("else if (j.demOnly) elevationEnded(j)" in src)
        // the area stays whole for the map and search while the update runs or waits
        assertTrue("AreaDownload.updatingElevation(r.id)" in File("src/main/kotlin/io/github/jasondorjeshort/dystopo/app/areas/Areas.kt").readText())
    }

    // (3) a change of detail

    @Test
    fun aLowerFreesTheDeeperTilesAndFetchesNothing() {
        val medium = area.at(AreaDetail.MEDIUM)
        val c = DetailChange.of(medium, medium.at(AreaDetail.LESS), demLo = 8)
        assertFalse(c.raise, "nothing to download")
        assertTrue(c.lower)
        assertEquals(mapOf(AreaManifest.ROUTE_OSM to setOf(14)), c.dropped, "the vector z14 goes; the elevation to z13 stays")
        val m = AreaDownload.localManifest(medium, "http://server.test")
        val dropped = DetailChange.droppedItems(m, c)
        assertEquals(listOf(AreaManifest.ROUTE_OSM), dropped.map { it.route })
        assertEquals(setOf(14), dropped.single().tiles.keys)
        // the lower path asks for no source (nor the network) before it frees the tiles
        val change = src.substring(src.indexOf("fun changeDetail("), src.indexOf("fun startRaise("))
        assertTrue(change.indexOf("Areas.applyDetail(r, change, raise = null") < change.indexOf("service.fetcher ?: throw"), "a lower runs before a source is required")
    }

    @Test
    fun aRaiseFetchesOnlyTheAddedZoomsUnderTheCap() {
        val less = area.at(AreaDetail.LESS)
        val c = DetailChange.of(less, less.at(AreaDetail.MEDIUM), demLo = 8)
        assertTrue(c.raise)
        assertFalse(c.lower)
        assertEquals(mapOf(AreaManifest.ROUTE_OSM to setOf(14)), c.added)
        val m = DetailChange.raiseManifest(c)
        assertEquals(setOf(14), m.items.filterIsInstance<TilesItem>().single().tiles.keys)
        assertEquals(m.tileCount, m.vectorTileCount, "the added vector tiles alone, what the cap counts")
        assertNull(raiseCapRefusalLine(m.vectorTileCount.toLong()), "a small area's added tiles pass")
        assertNotNull(raiseCapRefusalLine(3_001))
    }

    private fun record(id: String, state: String, createdAt: Long = 1L) =
        Areas.Record(id = id, name = id, area = area, createdAt = createdAt, state = state, source = "sources")
}
