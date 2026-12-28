package io.github.jasondorjeshort.dystopo.areas

import io.github.jasondorjeshort.dystopo.pmtiles.MiniJson
import io.github.jasondorjeshort.dystopo.routing.RoadsLayer
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** T563: random areas around Mount Rainier and the property loop shared by the three block tests. */
internal object RandomAreas {
    const val SEED = 563

    /** Runs [f] for [n] seeds from [SEED]; a failure names its seed. */
    fun property(n: Int = 60, f: (Random) -> Unit) {
        for (seed in SEED until SEED + n) try {
            f(Random(seed))
        } catch (e: Throwable) {
            throw AssertionError("seed $seed: ${e.message}", e)
        }
    }

    fun point(r: Random) = AreaPoint(46.6 + r.nextDouble() * 0.5, -122.0 + r.nextDouble() * 0.6)

    fun area(r: Random): AreaOfInterest {
        val p = point(r)
        val shape = when (r.nextInt(4)) {
            0 -> AreaShape.Box(p.lon, p.lat, p.lon + 0.01 + r.nextDouble() * 0.15, p.lat + 0.01 + r.nextDouble() * 0.1)
            1 -> AreaShape.Corridor(List(1 + r.nextInt(4)) { AreaPoint(p.lat + r.nextDouble() * 0.1, p.lon + r.nextDouble() * 0.1) }, 500.0 + r.nextDouble() * 4000)
            2 -> AreaShape.Polygon(listOf(listOf(p, AreaPoint(p.lat + 0.1, p.lon + 0.02), AreaPoint(p.lat + 0.03, p.lon + 0.15))))
            else -> AreaOfInterest.around(p, 1000.0 + r.nextDouble() * 9000).shape
        }
        // The four details, the peak form, and any depths at all.
        val (lo, hi, dem) = listOf(Triple(8, 15, null), Triple(8, 14, 13), Triple(8, 13, null), Triple(7, 7, null), Triple(9, 12, 0), Triple(8, 9 + r.nextInt(7), 8 + r.nextInt(8)))[r.nextInt(6)]
        return AreaOfInterest(shape, lo, hi, null, dem?.takeIf { it < hi })
    }

    fun areas(r: Random, max: Int = 5): List<AreaOfInterest> = List(1 + r.nextInt(max)) { area(r) }

    fun wanted(areas: List<AreaOfInterest>): BlockSet = Blocks.wanted(areas.map { AreaAsk.of(it) })
}

class BlocksTest {
    private val wanted = RandomAreas::wanted

    /** Invariant 1: wanted depends on the set of areas alone, and one more area never lowers a depth. */
    @Test
    fun wantedIsASetAndOnlyGrows() = RandomAreas.property { r ->
        val areas = RandomAreas.areas(r)
        val all = wanted(areas)
        assertEquals(all, wanted(areas.shuffled(r)), "order")
        assertEquals(all, wanted(areas + areas[0]), "an area twice")
        val more = wanted(areas + RandomAreas.area(r))
        for ((key, depth) in all.walk()) assertTrue((more.depth(key) ?: -1) >= depth, "$key fell from $depth to ${more.depth(key)}")
        for ((key, depth) in all.walk()) assertEquals(depth, areas.mapNotNull { wanted(listOf(it)).depth(key) }.max(), "$key: the deepest area")
    }

    /** T573a: the tiles an area reaches itself are its cover without a margin, each in a unit that is wanted, and some units have none. */
    @Test
    fun theOwnGroundIsTheCoverWithoutItsMargin() {
        var edges = 0
        RandomAreas.property(15) { r ->
            val area = RandomAreas.area(r)
            val ask = AreaAsk.of(area)
            val deepest = maxOf(ask.mapDepth ?: 0, ask.elevationDepth ?: 0)
            val layer = if (ask.mapDepth == deepest) BlockLayer.MAP else BlockLayer.ELEVATION
            val own = OwnGround(ask)
            val cover = TileCover.of(area, deepest)
            var n = 0
            for ((key, depth) in wanted(listOf(area)).walk()) if (key.layer == layer) {
                val tiles = own.tiles(key, depth)
                if (tiles.count == 0) edges++
                BlockTiles.forEach(key, depth) { z, x, y -> if (z == deepest) { assertEquals(cover.contains(x, y), tiles.has(BlockTiles.index(key, z, x, y)), "$z/$x/$y"); if (cover.contains(x, y)) n++ } }
                assertEquals(tiles.count > 0, tiles.has(0), "$key: its root is the area's where any tile is")
            }
            assertEquals(cover.size, n)
            // Tile by tile it is the same ground, at every zoom and past the area's own depth.
            for (z in listOf(5, 7, 11, deepest, minOf(deepest + 1, AreaOfInterest.MAX_ZOOM))) TileCover.of(area, z).let { c ->
                c.forEachRow { y, x0, x1 -> for (x in listOf(x0 - 1, x0, x1, x1 + 1)) assertEquals(c.contains(x, y), own.has(z, x, y), "$z/$x/$y") }
            }
        }
        assertTrue(edges > 0)
    }

    /** Any shape the app makes, anywhere: a view, a circle, a line with next to nothing beside it, and those that end at the date line, one that goes on beyond it too. */
    private fun shape(r: Random): AreaShape {
        val at = RandomAreas.point(r)
        val size = 0.002 + r.nextDouble() * r.nextDouble() * 0.6
        return when (r.nextInt(7)) {
            0 -> RandomAreas.area(r).shape
            1 -> AreaShape.Box(at.lon, at.lat, at.lon + size, at.lat + size * 1.4)
            2 -> AreaOfInterest.around(at, 300.0 + r.nextDouble() * 25_000).shape
            3 -> AreaShape.Corridor(List(2 + r.nextInt(3)) { AreaPoint(at.lat + r.nextDouble() * size, at.lon + r.nextDouble() * size) }, 100.0)
            4 -> AreaShape.Box(180 - size, at.lat, 180.0, at.lat + size)
            5 -> AreaShape.Polygon(listOf(
                listOf(AreaPoint(at.lat, 180 - size), AreaPoint(at.lat + size, 180.0), AreaPoint(at.lat, 180.0)),
                listOf(AreaPoint(at.lat, -180.0), AreaPoint(at.lat + size, -180.0), AreaPoint(at.lat, size - 180)),
            ))
            else -> AreaOfInterest.around(AreaPoint(at.lat, 180 - size), 300.0 + r.nextDouble() * 5_000).shape
        }
    }

    /** T573a: Less is part of Medium, and Medium of Full: a tap on less detail asks for nothing new and is never the larger download. */
    @Test
    fun lessDetailAsksForNothingNew() = RandomAreas.property(200) { r ->
        val area = AreaOfInterest(shape(r), 8, 15)
        for (top in listOf(Blocks.TRUNK_TOP, Blocks.ELEVATION_TOP)) {
            val sets = AreaDetail.MAPS.map { d -> d to Blocks.wanted(listOf(AreaAsk.of(area.at(d))), top) }
            for ((large, small) in sets.zipWithNext()) {
                val more = small.second.minus(large.second)
                assertTrue(more.isEmpty, "${small.first} asks for ${BlockLayer.entries.map { more.tiles(it) }} tiles that ${large.first} does not: $area")
                assertTrue(BlockLayer.entries.sumOf { small.second.bytes(it) } <= BlockLayer.entries.sumOf { large.second.bytes(it) }, "$area")
            }
        }
    }

    /** T573a: the margin is one distance on the ground, a z15 tile, whatever the depth and the layer; the roads form has none. */
    @Test
    fun theMarginIsOneTileOfTheDeepestZoom() = RandomAreas.property { r ->
        val area = RandomAreas.area(r)
        val ask = AreaAsk.of(area)
        val w = wanted(listOf(area))
        val reach = if (RoadsLayer.roadsOnly(area)) TileCover.of(area, RoadsLayer.ZOOM) else TileCover.of(area, 15, margin = 1)
        for ((layer, depth) in listOf(BlockLayer.MAP to ask.mapDepth, BlockLayer.ELEVATION to ask.elevationDepth)) {
            if (depth == null) continue
            val z = minOf(depth, layer.root)
            val squares = reach.ancestors(reach.z - z)
            for ((x, y) in squares.tiles()) assertEquals(depth, w.depth(BlockKey(layer, z, x, y)), "$layer $z/$x/$y of $area")
            // And no more: but for the heights under the map's squares, which stop at z13.
            if (layer == BlockLayer.MAP || depth > layer.root) assertEquals(squares.size, w.walk().count { (key, d) -> key.layer == layer && key.z == z && d == depth }, "$layer of $area")
        }
    }

    /** Invariant 2: the blocks cover the shape, and every wanted unit's trunk is wanted. */
    @Test
    fun blocksCoverTheShapeAndTheirTrunkIsWanted() = RandomAreas.property { r ->
        val area = RandomAreas.area(r)
        val ask = AreaAsk.of(area)
        val w = wanted(listOf(area))
        for ((layer, depth) in listOf(BlockLayer.MAP to ask.mapDepth, BlockLayer.ELEVATION to ask.elevationDepth)) {
            if (depth == null) { assertEquals(0L, w.tiles(layer)); continue }
            for (z in Blocks.TRUNK_TOP..depth) for ((x, y) in TileCover.of(area, z).tiles()) assertTrue(w.has(BlockKey.of(layer, z, x, y)!!, z), "$layer $z/$x/$y")
        }
        for ((key, _) in w.walk()) for (z in Blocks.TRUNK_TOP until key.z) {
            val up = BlockKey(key.layer, z, key.x shr (key.z - z), key.y shr (key.z - z))
            assertEquals(z, w.depth(up), "$up over $key")
        }
        // Whole heights under each map block, where the area has heights at all.
        val dem = ask.elevationDepth ?: return@property
        for ((key, _) in w.walk().filter { it.first.layer == BlockLayer.MAP && !it.first.isTrunk }) {
            val z = minOf(dem, 13)
            val n = z - 11
            if (n >= 0) for (dx in 0 until (1 shl n)) for (dy in 0 until (1 shl n)) {
                assertTrue(w.has(BlockKey(BlockLayer.ELEVATION, z, (key.x shl n) + dx, (key.y shl n) + dy), z), "heights of $key")
            }
        }
    }

    /** What lets [Blocks.wanted] fill an area once: the cover's parents are the cover a zoom up. */
    @Test
    fun aCoversParentsAreTheCoverAboveIt() = RandomAreas.property { r ->
        val area = RandomAreas.area(r)
        val fill = TileCover.of(area, 15)
        for (z in 7..14) assertEquals(TileCover.of(area, z).rows(), fill.ancestors(15 - z).rows(), "z$z")
    }

    @Test
    fun aDifferenceIsExactlyWhatOneSideHas() = RandomAreas.property(30) { r ->
        val a = wanted(RandomAreas.areas(r))
        val b = wanted(RandomAreas.areas(r))
        val d = a.minus(b)
        for ((key, _) in (a.walk() + b.walk())) for (z in key.z..key.deepest) assertEquals(a.has(key, z) && !b.has(key, z), d.has(key, z), "$key z$z")
        assertTrue(a.minus(a).isEmpty)
        assertEquals(a, a.minus(BlockSet.EMPTY))
        // T573a: what both have, and what a file gives back.
        for ((key, _) in (a.walk() + b.walk())) for (z in key.z..key.deepest) assertEquals(a.has(key, z) && b.has(key, z), a.intersect(b).has(key, z), "$key z$z")
        for (s in listOf(a, d, BlockSet.EMPTY)) assertEquals(s, BlockSet.parse(MiniJson.parseObject(MiniJson.encode(s.json()))))
    }

    /** T573b: the rows of its tiles, down to the deepest, are its units' tiles, each once. */
    @Test
    fun theRowsOfASetAreItsTiles() = RandomAreas.property(20) { r ->
        val a = wanted(RandomAreas.areas(r, 2))
        val rows = HashMap<Pair<BlockLayer, Int>, HashSet<Pair<Int, Int>>>()
        for (layer in BlockLayer.entries) a.forEachRow(layer) { z, y, x0, x1 -> for (x in x0..x1) assertTrue(rows.getOrPut(layer to z) { HashSet() }.add(x to y), "$layer $z/$x/$y twice") }
        val walked = HashMap<Pair<BlockLayer, Int>, HashSet<Pair<Int, Int>>>()
        for ((key, depth) in a.walk()) BlockTiles.forEach(key, depth) { z, x, y -> walked.getOrPut(key.layer to z) { HashSet() } += x to y }
        assertEquals(walked, rows)
        for (layer in BlockLayer.entries) assertEquals(a.tiles(layer), rows.filterKeys { it.first == layer }.values.sumOf { it.size.toLong() })
    }

    /** T573a: what a release's file says is taken whole or not at all. */
    @Test
    fun aSetThatIsNoneIsRefused() {
        assertEquals(BlockSet.of(listOf(BlockKey(BlockLayer.MAP, 9, 82, 180))), BlockSet.parse(mapOf("osm/9" to listOf(180, 82, 82))))
        for (bad in listOf<Map<*, *>>(
            mapOf("osm/9" to listOf(180, 82)), mapOf("osm/9" to listOf(180, 83, 82)), mapOf("osm/9" to listOf(180, 82, 512)), mapOf("osm/9" to listOf(-1, 82, 82)),
            mapOf("osm/9" to listOf(180, "82", 82)), mapOf("osm/15" to listOf(180, 82, 82)), mapOf("peaks/9" to listOf(180, 82, 82)), mapOf("osm" to listOf(180, 82, 82)),
            mapOf("osm/9" to 7), mapOf("osm/8" to listOf(90, 41, 41), "osm/x" to emptyList<Int>()),
        )) assertNull(BlockSet.parse(bad), "$bad")
    }

    /** T573a (ADR 0089 item 3): elevation held from a server at z6 and z7 stays wanted; the map's trunk and the blocks are the same. */
    @Test
    fun coarseElevationIsWantedToTheSourcesLowestZoom() = RandomAreas.property(30) { r ->
        val asks = RandomAreas.areas(r).map { AreaAsk.of(it) }
        val asked = Blocks.wanted(asks)
        val kept = Blocks.wanted(asks, Blocks.ELEVATION_TOP)
        assertTrue(asked.minus(kept).isEmpty, "what is asked is kept")
        for ((key, _) in kept.minus(asked).walk()) assertTrue(key.layer == BlockLayer.ELEVATION && key.z in 6..7, "$key")
        for ((key, _) in kept.walk().filter { it.first.layer == BlockLayer.ELEVATION }) for (z in Blocks.ELEVATION_TOP until key.z) {
            val up = BlockKey(key.layer, z, key.x shr (key.z - z), key.y shr (key.z - z))
            assertEquals(z, kept.depth(up), "$up over $key")
        }
        // Held there after the phone gave its server up: kept, met, and never asked of the public source.
        val held = kept.walk().toList().associate { (key, depth) -> key to listOf(BlockCopy("h", "server", depth, 1, fetchedAtMs = 1)) }
        val plan = BlockPlan(kept, 1, 1, { held[it].orEmpty() }, { SourceOffer("public") }, asked = asked)
        assertEquals(0, plan.toFetch().count() + plan.toRefresh().count())
        val empty = BlockPlan(kept, 1, 1, { emptyList() }, { SourceOffer("public") }, asked = asked)
        assertEquals(asked.walk().map { it.first }.toList(), empty.toFetch().map { it.key }.toList())
        for ((key, copies) in held) assertEquals(ReleaseAct.Keep, plan.act(BlockRelease(1, kept), key, copies.single()))
    }

    @Test
    fun theTableOfTheProposal() {
        // Proposal 0089, Question 2: blocks, 5 km and 20 km around Rainier. It had 832 and 4,803, with a margin of a tile at each layer's own depth.
        fun tiles(km: Int) = wanted(listOf(AreaOfInterest.around(AreaPoint(46.85, -121.76), km * 1000.0))).let { w -> BlockLayer.entries.sumOf { w.tiles(it) } }
        assertEquals(726L, tiles(5))
        assertTrue(tiles(20) in 4_340L..4_796L, "${tiles(20)}")
    }

    @Test
    fun shallowAreasAreTrunkOnly() {
        val box = AreaOfInterest(AreaShape.Box(-121.8, 46.8, -121.7, 46.9), 7, 7)
        val roads = wanted(listOf(box))
        assertEquals(listOf(7), roads.walk().map { it.first.z }.distinct().toList())
        assertEquals(TileCover.of(box, 7).size, roads.trunkTiles(BlockLayer.MAP))
        val capped = wanted(listOf(box.withZooms(8, 14, 12)))
        assertEquals(0, capped.blocks(BlockLayer.ELEVATION))
        assertTrue(capped.tilesByZoom(BlockLayer.ELEVATION)[12]!! >= 4L * capped.blocks(BlockLayer.MAP))
    }

    @Test
    fun wantsAskTheirAreaOrTheirBox() {
        val a = AreaOfInterest(AreaShape.Box(-121.8, 46.8, -121.7, 46.9), 8, 15, "a")
        val w = Want("w1", "a", 0L, listOf(Ask.USER), a.shape, ZoomTriple.of(a))
        assertEquals(AreaAsk(a, 14, 15), AreaAsk.of(w))
        assertNull(AreaAsk.of(w.copy(pack = "p")))
        assertNull(AreaAsk.of(w.copy(flags = w.flags.copy(keep = false))))
        val opaque = Want("w2", "b", 0L, emptyList(), opaque = Want.Opaque(mapOf("bounds" to listOf(-121.8, 46.8, -121.7, 46.9), "maxZoom" to 14), "newer"))
        assertEquals(14, AreaAsk.of(opaque)!!.mapDepth)
    }

    @Test
    fun aBlocksTilesAndDepths() {
        for (key in listOf(BlockKey(BlockLayer.MAP, 11, 331, 722), BlockKey(BlockLayer.ELEVATION, 13, 1325, 2890), BlockKey(BlockLayer.MAP, 9, 82, 180))) {
            var all = BlockTiles()
            var next = 0
            assertNull(all.depth(key))
            BlockTiles.forEach(key) { z, x, y ->
                assertEquals(next++, BlockTiles.index(key, z, x, y))
                assertEquals(key, BlockKey.of(key.layer, z, x, y))
                assertFalse(all.has(next - 1))
                all = all.plus(next - 1)
                // Complete to a zoom only once its last tile is in.
                assertEquals((key.z..key.deepest).lastOrNull { d -> next >= BlockTiles.whole(key, d).count }, all.depth(key))
            }
            assertEquals(BlockTiles.whole(key, key.deepest), all)
        }
        assertEquals(85, BlockTiles.whole(BlockKey(BlockLayer.MAP, 11, 0, 0), 14).count)
        assertEquals(21, BlockTiles.whole(BlockKey(BlockLayer.ELEVATION, 13, 0, 0), 15).count)
        // T570: a file's z15 is a level of its map block, never wanted and not needed for its depth; nothing deeper is.
        val map = BlockKey(BlockLayer.MAP, 11, 331, 722)
        assertEquals(map, BlockKey.of(BlockLayer.MAP, 15, (331 shl 4) + 15, (722 shl 4) + 15))
        assertNull(BlockKey.of(BlockLayer.MAP, 16, 0, 0))
        assertNull(BlockKey.of(BlockLayer.ELEVATION, 16, 0, 0))
        assertEquals(14, map.deepest)
        var tiles = BlockTiles.whole(map, 14)
        for (i in 85 until 341) {
            assertEquals(14, tiles.depth(map))
            assertFalse(tiles.has(i))
            tiles = tiles.plus(i)
            assertTrue(tiles.has(i))
        }
        assertEquals(15, tiles.depth(map))
        assertEquals(BlockTiles.whole(map, 15), tiles)
        assertEquals(341, tiles.count)
        // One z14 tile missing: complete to z13.
        val key = BlockKey(BlockLayer.MAP, 11, 0, 0)
        assertEquals(13, BlockTiles.whole(key, 14).let { it.copy(deep = it.deep and 1L.inv()) }.depth(key))
    }
}
