package io.github.jasondorjeshort.dystopo.app.areas

import io.github.jasondorjeshort.dystopo.areas.AreaAsk
import io.github.jasondorjeshort.dystopo.areas.AreaDetail
import io.github.jasondorjeshort.dystopo.areas.AreaManifest
import io.github.jasondorjeshort.dystopo.areas.AreaOfInterest
import io.github.jasondorjeshort.dystopo.areas.AreaPoint
import io.github.jasondorjeshort.dystopo.areas.AreaShape
import io.github.jasondorjeshort.dystopo.areas.Blocks
import io.github.jasondorjeshort.dystopo.areas.DetailChange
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
    fun theResumeCheckPassesOverARecordRefusedNowToTheNextReady() {
        val oldest = record("a0001", "partial", createdAt = 1L)
        val next = record("a0002", "partial", createdAt = 2L)
        assertEquals("a0001", decide(listOf(oldest, next), null, 0L, 2048, userPresent = true).start)
        val d = decide(listOf(oldest, next), null, 0L, 2048, userPresent = true, refusedNow = setOf("a0001"))
        assertEquals("a0002", d.start)
        assertEquals(listOf("refused now", "ready"), d.unfinished.map { it["why"] })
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

    /** T573a: while the blocks cannot be counted, what a lower frees is about what the raise back would bring. */
    @Test
    fun whatALowerFreesIsAboutWhatTheRaiseBrings() {
        val full = area.at(AreaDetail.FULL)
        for (to in listOf(AreaDetail.LESS, AreaDetail.MEDIUM)) {
            val dropped = DetailChange.droppedItems(AreaDownload.localManifest(full, "http://server.test"), DetailChange.of(full, full.at(to), demLo = 8))
            val est = droppedEstimate(dropped, Blocks.wanted(listOf(AreaAsk.of(full))))
            assertEquals(DetailChange.raiseManifest(DetailChange.of(full.at(to), full, demLo = 8)).bytes, est, to.key)
            assertTrue(est > 0)
        }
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
