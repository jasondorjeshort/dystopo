package io.github.jasondorjeshort.dystopo.app.areas

import io.github.jasondorjeshort.dystopo.app.online.Fetch
import io.github.jasondorjeshort.dystopo.areas.AreaAsk
import io.github.jasondorjeshort.dystopo.areas.AreaManifest
import io.github.jasondorjeshort.dystopo.areas.AreaOfInterest
import io.github.jasondorjeshort.dystopo.areas.AreaPoint
import io.github.jasondorjeshort.dystopo.areas.AreaShape
import io.github.jasondorjeshort.dystopo.areas.BlockLayer
import io.github.jasondorjeshort.dystopo.areas.BlockTiles
import io.github.jasondorjeshort.dystopo.areas.Blocks
import io.github.jasondorjeshort.dystopo.areas.Polyline
import io.github.jasondorjeshort.dystopo.areas.TripCorridor
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** T150: the ahead-on-the-route poll rests in the background unless a navigation runs ([AheadPrefetch.polls]). */
class AheadPrefetchTest {
    @Test
    fun pollsInTheForegroundAlways() {
        assertTrue(AheadPrefetch.polls(foreground = true, navigating = false, holdingPins = false))
        assertTrue(AheadPrefetch.polls(foreground = true, navigating = true, holdingPins = true))
    }

    @Test
    fun inTheBackgroundOnlyWhileNavigatingOrReleasing() {
        assertFalse(AheadPrefetch.polls(foreground = false, navigating = false, holdingPins = false))
        assertTrue(AheadPrefetch.polls(foreground = false, navigating = true, holdingPins = true))
        // Navigation ended while in the background: one more tick releases the last segments' pins.
        assertTrue(AheadPrefetch.polls(foreground = false, navigating = false, holdingPins = true))
    }

    // Three kilometres at Paradise (public), as the walker's stretches of one kilometre each.
    private val line = listOf(AreaPoint(46.786, -121.735), AreaPoint(46.813, -121.735))
    private val stretches = Polyline.cumulative(line).let { cum -> (0 until 3).map { k -> AreaOfInterest(AreaShape.Corridor(Polyline.slice(line, k * 1000.0, minOf(cum.last(), k * 1000.0 + 1000.0), cum), AheadPrefetch.BUFFER_M), AheadPrefetch.MIN_ZOOM, 15) } }

    /** The tiles asked of the source for the whole line, where [held] says what the phone has; one fetched is held from then on. */
    private fun asked(held: (AheadPrefetch.Tile) -> Boolean): List<AheadPrefetch.Tile> {
        val asked = ArrayList<AheadPrefetch.Tile>()
        for (s in stretches) for (t in AheadPrefetch.tilesOf(s)) AheadPrefetch.ask(t, { false }, { held(it) || it in asked }) { asked += it; Fetch.Hit(ByteArray(3), cached = false) }
        return asked
    }

    private fun blocksOf(a: AreaOfInterest): (AheadPrefetch.Tile) -> Boolean {
        val wanted = Blocks.wanted(listOf(AreaAsk.of(a)))
        val held = HashSet<AheadPrefetch.Tile>()
        for ((key, depth) in wanted.walk()) BlockTiles.forEach(key, depth) { z, x, y ->
            held += if (key.layer == BlockLayer.MAP) AheadPrefetch.Tile(AreaManifest.ROUTE_OSM, "pbf", z, x, y) else AheadPrefetch.Tile(AreaManifest.ROUTE_DEM, "png", z, x, y)
        }
        return { it in held }
    }

    /** T573c: along a line whose area is on the phone a navigation asks for nothing, however old its tiles are. */
    @Test
    fun nothingIsAskedAlongALineThatIsSaved() {
        val trip = TripCorridor.area(line, "hike", 1000.0, "Paradise")
        assertEquals(emptyList(), asked(blocksOf(trip)))
        val box = AreaOfInterest(AreaShape.Box(-121.80, 46.75, -121.67, 46.85), 8, 15)
        assertEquals(emptyList(), asked(blocksOf(box)))
    }

    /** T573c: with nothing on the phone it asks for the tiles beside the line, each once. */
    @Test
    fun withNothingSavedOnlyTheTilesBesideTheLineAreAsked() {
        val all = asked { false }
        assertEquals(stretches.flatMap(AheadPrefetch::tilesOf).toSet(), all.toSet())
        assertEquals(all.size, all.toSet().size)
        val whole = Blocks.wanted(stretches.map(AreaAsk::of)).walk().sumOf { (k, d) -> BlockTiles.whole(k, d).count }
        assertTrue(all.size in 60..260 && whole > 2 * all.size, "${all.size} tiles, the whole blocks there have $whole: why they are no blocks")
    }
}
