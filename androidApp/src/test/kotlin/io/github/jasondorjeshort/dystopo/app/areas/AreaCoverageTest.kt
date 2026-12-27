package io.github.jasondorjeshort.dystopo.app.areas

import io.github.jasondorjeshort.dystopo.areas.AreaAsk
import io.github.jasondorjeshort.dystopo.areas.AreaManifest
import io.github.jasondorjeshort.dystopo.areas.AreaOfInterest
import io.github.jasondorjeshort.dystopo.areas.AreaPoint
import io.github.jasondorjeshort.dystopo.areas.AreaShape
import io.github.jasondorjeshort.dystopo.areas.BlockLayer
import io.github.jasondorjeshort.dystopo.areas.BlockTiles
import io.github.jasondorjeshort.dystopo.areas.Blocks
import io.github.jasondorjeshort.dystopo.areas.OwnGround
import io.github.jasondorjeshort.dystopo.areas.TileSet
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** T611: the share that [Areas.coverage] says of an area, and what Dismiss and an Update make of it. Mount Rainier, public. */
class AreaCoverageTest {
    private val areas = listOf(
        AreaShape.Corridor(listOf(AreaPoint(46.853, -121.76)), 5000.0),
        AreaShape.Box(-121.80, 46.80, -121.70, 46.88),
        AreaShape.Corridor(listOf(AreaPoint(46.78, -121.80), AreaPoint(46.84, -121.76), AreaPoint(46.90, -121.73)), 800.0),
    ).flatMap { s -> listOf(13 to 13, 14 to 15).map { (map, elevation) -> AreaOfInterest(s, 8, maxOf(map, elevation), "T611", demMaxZoom = elevation.takeIf { it < map }) } }

    private fun manifest(a: AreaOfInterest) = AreaManifest(a.id, "T611", a, AreaManifest.STATUS_READY, AreaManifest.tileItems(a, 6..a.demTop, 8..minOf(a.maxZoom, 14)))
    private fun record(a: AreaOfInterest, made: Boolean) = Areas.Record(a.id, "T611", a, 500, state = "failed", source = "s", bytes = 9, madeInBlocks = made)
    private fun counted(a: AreaOfInterest, made: Boolean) = countedTiles(record(a, made), manifest(a)) { Blocks.wanted(listOf(it), Blocks.ELEVATION_TOP) }

    private fun names(of: Map<BlockLayer, Map<Int, TileSet>>) = of.flatMap { (l, byZoom) -> byZoom.flatMap { (z, set) -> set.tiles().map { (x, y) -> "${l.route}/$z/$x/$y" } } }.toSet()
    private fun old(a: AreaOfInterest) = manifest(a).let { m -> names(BlockLayer.entries.associateWith { m.tiles(it.route)!!.tiles }) }
    private fun asked(a: AreaOfInterest): Set<String> = Blocks.wanted(listOf(AreaAsk.of(a)), Blocks.ELEVATION_TOP).walk().flatMap { (k, depth) ->
        ArrayList<String>().also { BlockTiles.forEach(k, depth) { z, x, y -> it += "${k.layer.route}/$z/$x/$y" } }
    }.toSet()

    /** What the area reaches with its own shape, of what an older app fetched. */
    private fun own(a: AreaOfInterest) = OwnGround(a).let { g -> old(a).filter { n -> n.split('/').drop(1).map { it.toInt() }.let { (z, x, y) -> g.has(z, x, y) } }.toSet() }

    private fun share(of: Set<String>, held: Set<String>, lacks: Boolean = false) = coverageShare(of.count { it in held }.toLong(), of.size.toLong()) { lacks }!!
    private fun dismissed(share: Double) = dismissedState(isPack = false, share, bytes = 9, state = "failed")

    @Test
    fun anAreaOfThisAppIsWholeWithTheTilesItAsksFor() {
        for (a in areas) {
            val of = names(counted(a, made = true))
            assertEquals(asked(a), of)
            assertEquals(1.0 to "done", share(of, asked(a)).let { it to dismissed(it) })
            for (gone in listOf(of.first(), of.last())) assertEquals("partial", dismissed(share(of, asked(a) - gone)), "without $gone")
        }
    }

    /** An older app fetched a margin of a tile at every zoom, or, near the public source's cap, less of its squares than the loop asks for. */
    @Test
    fun anAreaOfAnOlderAppStaysWhole() {
        for (a in areas) {
            val of = names(counted(a, made = false))
            assertTrue(old(a).containsAll(of) && asked(a) != of)
            for (held in listOf(old(a), own(a))) assertEquals(1.0 to "done", share(of, held).let { it to dismissed(it) })
            for (gone in listOf(own(a).first(), own(a).last())) assertEquals("partial", dismissed(share(of, old(a) - gone)), "without $gone")
        }
    }

    @Test
    fun oneTileOfManyIsNotRoundedAway() {
        assertEquals(listOf(0.999, 0.999, 1.0, 0.735), listOf(coverageShare(9_999, 10_000) { false }, coverageShare(100, 100) { true }, coverageShare(100, 100) { false }, coverageShare(735, 1000) { false }))
        assertEquals("partial", dismissed(coverageShare(9_999, 10_000) { false }!!))
        assertEquals(null, coverageShare(0, 0) { false })
    }

    /** T413: its map is held, so an Update takes the elevation alone. By the manifest a whole map of this app read as not held. */
    @Test
    fun anUpdateTakesTheElevationAloneWhereTheMapIsHeld() {
        fun alone(of: Set<String>, held: Set<String>) = of.filter { it.startsWith("osm/") }.let { map ->
            elevationOnlyUpdate("partial", listOf("dem"), updating = false, vectorHeld = vectorHeld(mapOf("routes" to mapOf("osm" to mapOf("have" to map.count { it in held }, "tiles" to map.size)))) == true)
        }
        for (a in areas) {
            val made = names(counted(a, made = true))
            val older = names(counted(a, made = false))
            val half = { of: Set<String> -> of.filterIndexed { i, _ -> i % 2 == 0 }.toSet() }
            assertEquals(listOf(true, false), listOf(asked(a), half(asked(a))).map { alone(made, it) }, "made by this app")
            assertEquals(listOf(true, true, false), listOf(old(a), own(a), half(old(a))).map { alone(older, it) }, "by an older one")
            assertEquals(listOf(true, false), listOf(old(a), own(a)).map { alone(old(a), it) }, "as it was counted before")
        }
    }
}
