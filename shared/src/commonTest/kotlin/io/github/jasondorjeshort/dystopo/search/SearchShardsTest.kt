package io.github.jasondorjeshort.dystopo.search

import io.github.jasondorjeshort.dystopo.areas.AreaAsk
import io.github.jasondorjeshort.dystopo.areas.AreaManifest
import io.github.jasondorjeshort.dystopo.areas.AreaOfInterest
import io.github.jasondorjeshort.dystopo.areas.AreaPoint
import io.github.jasondorjeshort.dystopo.areas.AreaShape
import io.github.jasondorjeshort.dystopo.areas.BlockKey
import io.github.jasondorjeshort.dystopo.areas.BlockLayer
import io.github.jasondorjeshort.dystopo.areas.BlockTiles
import io.github.jasondorjeshort.dystopo.areas.Blocks
import io.github.jasondorjeshort.dystopo.mvt.Feature
import io.github.jasondorjeshort.dystopo.mvt.Geometry
import io.github.jasondorjeshort.dystopo.mvt.Layer
import io.github.jasondorjeshort.dystopo.mvt.TilePoint
import io.github.jasondorjeshort.dystopo.mvt.Value
import io.github.jasondorjeshort.dystopo.mvt.VectorTile
import io.github.jasondorjeshort.dystopo.pmtiles.TileIds
import kotlin.math.PI
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.tan
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.TimeSource

/**
 * T460, T580 (proposal 0081's search part, as adopted; ADR 0089 items 5 and 11): the search shard planner over the map blocks, and
 * the two-pass merge. Public places only: Rainier, Mont Blanc, Bonneville (Wendover), and synthetic shards for the timing.
 */
class SearchShardsTest {
    private val rainier = xy(11, -121.75, 46.84)
    private val montBlanc = xy(11, 7.05, 45.84)

    private fun key(x: Int, y: Int) = BlockKey(BlockLayer.MAP, 11, x, y)
    private fun whole(at: IntArray, depth: Int = 14) = BlockTiles.whole(key(at[0], at[1]), depth)

    /** Stored bytes of a tile by its zoom. */
    private fun perTile(z: Int): Long = if (z >= 14) 20_000 else if (z == 13) 30_000 else 40_000

    /** [side] x [side] blocks from [at] as the planner takes them, held whole to [depth], and the tiles above them that are read. */
    private fun held(at: IntArray, side: Int = 2, depth: Int = 14, scale: Double = 1.0): Pair<List<SearchBlock>, Set<SearchTile>> {
        val trunk = LinkedHashSet<SearchTile>()
        val blocks = (0 until side * side).map { i ->
            val k = key(at[0] + i % side, at[1] + i / side)
            val s = SearchShards.scan(k, listOf(BlockTiles.whole(k, depth)))
            for (z in s.above) trunk += SearchTile(z, k.x shr (11 - z), k.y shr (11 - z), (perTile(z) * scale).toLong())
            var bytes = 0L
            BlockTiles.forEach(k, 14) { z, x, y -> if (s.tiles.has(BlockTiles.index(k, z, x, y))) bytes += perTile(z) }
            SearchBlock(k.x, k.y, s.tiles, s.leaves, (bytes * scale).toLong())
        }
        return blocks to trunk
    }

    private fun plan(vararg held: Pair<List<SearchBlock>, Set<SearchTile>>, budget: Long = SearchShards.DEFAULT_BUDGET, previous: Collection<ShardKey> = emptyList()) =
        SearchShards.plan(held.flatMap { it.first }, held.flatMap { it.second }.distinct(), previous, budget)

    private fun zooms(k: BlockKey, t: BlockTiles) = ArrayList<Int>().also { out -> BlockTiles.forEach(k, 14) { z, x, y -> if (t.has(BlockTiles.index(k, z, x, y))) out += z } }.groupingBy { it }.eachCount()

    // ---- what of a block is read ----

    @Test
    fun aBlockIsReadAtItsDepthAndTheZoomsAboveIt() {
        val k = key(rainier[0], rainier[1])
        val full = SearchShards.scan(k, listOf(BlockTiles.whole(k, 14)))
        assertEquals(mapOf(12 to 4, 14 to 64), zooms(k, full.tiles))
        assertEquals(mapOf(14 to 64), zooms(k, full.leaves))
        assertEquals(setOf(10), full.above)
        val less = SearchShards.scan(k, listOf(BlockTiles.whole(k, 13)))
        assertEquals(mapOf(11 to 1, 13 to 16), zooms(k, less.tiles))
        assertEquals(setOf(9), less.above)
        // A block's file may hold z15: search reads to z14.
        assertEquals(full.tiles, SearchShards.scan(k, listOf(BlockTiles.whole(k, 15))).tiles)
        assertEquals(0, SearchShards.scan(k, emptyList()).tiles.count)
    }

    @Test
    fun theDeeperCopyIsReadAndNoGroundIsLost() {
        val k = key(rainier[0], rainier[1])
        val less = BlockTiles.whole(k, 13)
        // The deep copy holds the west half: the z13 tiles there are not read, those of the east half are.
        var west = BlockTiles()
        BlockTiles.forEach(k, 14) { z, x, y -> if (z > 11 && x shr (z - 12) == 2 * k.x) west = west.plus(BlockTiles.index(k, z, x, y)) }
        val both = SearchShards.scan(k, listOf(west, less))
        assertEquals(mapOf(13 to 8, 14 to 32), zooms(k, both.leaves))
        BlockTiles.forEach(k, 13) { z, x, y -> if (z == 13) assertEquals(x shr 1 != 2 * k.x, both.leaves.has(BlockTiles.index(k, z, x, y))) }
        assertEquals(setOf(9, 10), both.above)
        // One deep tile takes away none of the z13 tiles but those it and its neighbours cover whole.
        var one = BlockTiles()
        BlockTiles.forEach(k, 14) { z, x, y -> if (z == 14 && x == 8 * k.x && y == 8 * k.y) one = one.plus(BlockTiles.index(k, z, x, y)) }
        assertEquals(mapOf(13 to 16, 14 to 1), zooms(k, SearchShards.scan(k, listOf(one, less)).leaves))
        // T609: nor is the ground lost under which the same copy, deeper beside it, has nothing.
        var hole = BlockTiles()
        BlockTiles.forEach(k, 14) { z, x, y -> if (z < 14 || x shr 1 != 4 * k.x) hole = hole.plus(BlockTiles.index(k, z, x, y)) }
        assertEquals(mapOf(13 to 4, 14 to 48), zooms(k, SearchShards.scan(k, listOf(hole)).leaves))
    }

    // ---- ground held to several depths (T609) ----

    /** The tiles of [k] that [f] takes, down to z14. */
    private fun some(k: BlockKey, f: (z: Int, x: Int, y: Int) -> Boolean): BlockTiles {
        var t = BlockTiles()
        BlockTiles.forEach(k, 14) { z, x, y -> if (f(z, x, y)) t = t.plus(BlockTiles.index(k, z, x, y)) }
        return t
    }

    /** Whether z/x/y is the north-west z12 tile of [k] or lies in it. */
    private fun northWest(k: BlockKey, z: Int, x: Int, y: Int) = z > 11 && x shr (z - 12) == 2 * k.x && y shr (z - 12) == 2 * k.y

    /** T609: an area's z11 tile at its edge says what is there beside the next area's deeper tiles, in one copy with them or in its own. */
    @Test
    fun aWideTileIsReadWhereNothingDeeperCoversItsGround() {
        val k = key(rainier[0], rainier[1])
        val edge = some(k) { z, _, _ -> z == 11 }
        val next = some(k) { z, x, y -> z == 12 && northWest(k, z, x, y) }
        for (copies in listOf(listOf(edge, next), listOf(some(k) { z, x, y -> z == 11 || z == 12 && northWest(k, z, x, y) }))) {
            val s = SearchShards.scan(k, copies)
            assertEquals(mapOf(11 to 1, 12 to 1), zooms(k, s.leaves), "in ${copies.size} copies")
            assertEquals(setOf(8, 9, 10), s.above)
        }
        // Each leaf brings the tiles two and four zooms above it, whatever the others' depth.
        val deep = SearchShards.scan(k, listOf(some(k) { z, x, y -> z == 11 || northWest(k, z, x, y) }))
        assertEquals(mapOf(11 to 1, 14 to 16), zooms(k, deep.leaves))
        assertEquals(mapOf(11 to 1, 12 to 1, 14 to 16), zooms(k, deep.tiles))
        assertEquals(setOf(9, 10), deep.above)
        // Ground that deeper tiles hold whole, of two depths here, is not read from the wide one: it says how prominent a place is.
        val covered = SearchShards.scan(k, listOf(some(k) { z, x, y -> z == 11 || z == 12 && !northWest(k, z, x, y) || z == 13 && northWest(k, z, x, y) }))
        assertEquals(mapOf(12 to 3, 13 to 4), zooms(k, covered.leaves))
        assertEquals(mapOf(11 to 1, 12 to 3, 13 to 4), zooms(k, covered.tiles))
    }

    /** T609: whatever tiles there are, in however many copies: every spot is read from the deepest tile over it, and a tile that is that nowhere is no leaf. */
    @Test
    fun everySpotIsReadFromItsDeepestTile() {
        val rnd = Random(609)
        val k = key(montBlanc[0], montBlanc[1])
        repeat(200) { n ->
            val share = listOf(0.1, 0.5, 0.9, 0.98)[n % 4]
            val copies = List(1 + n % 3) { some(k) { _, _, _ -> rnd.nextDouble() < share } }
            var leaves = BlockTiles()
            var above = BlockTiles()
            BlockTiles.forEach(k, 14) { z, x, y ->
                if (z < 14) return@forEach
                val over = (14 downTo 11).map { BlockTiles.index(k, it, x shr (14 - it), y shr (14 - it)) }
                val at = over.indexOfFirst { i -> copies.any { it.has(i) } }
                if (at < 0) return@forEach
                leaves = leaves.plus(over[at])
                for (d in listOf(2, 4)) over.getOrNull(at + d)?.let { i -> if (copies.any { it.has(i) }) above = above.plus(i) }
            }
            val s = SearchShards.scan(k, copies)
            assertEquals(leaves, s.leaves, "case $n")
            assertEquals(BlockTiles(leaves.upper or above.upper, leaves.deep), s.tiles, "case $n")
        }
    }

    /** What is read of some tiles: the blocks, and the tiles above them that they ask for. */
    private class Read(val blocks: List<SearchBlock>, val trunk: Set<Triple<Int, Int, Int>>)

    /** What is read of [tiles], in one copy; those of zoom [apart] in one of their own. */
    private fun read(tiles: Set<Triple<Int, Int, Int>>, apart: Int? = null, bytes: (z: Int) -> Long = { 1L }): Read {
        val trunk = HashSet<Triple<Int, Int, Int>>()
        val roots = tiles.filter { it.first >= 11 }.mapTo(LinkedHashSet()) { (z, x, y) -> key(x shr (z - 11), y shr (z - 11)) }
        val blocks = roots.map { k ->
            val copies = if (apart == null) listOf(some(k) { z, x, y -> Triple(z, x, y) in tiles }) else listOf(true, false).map { a -> some(k) { z, x, y -> Triple(z, x, y) in tiles && (z == apart) == a } }
            val s = SearchShards.scan(k, copies)
            for (z in s.above) Triple(z, k.x shr (11 - z), k.y shr (11 - z)).let { if (it in tiles) trunk += it }
            SearchBlock(k.x, k.y, s.tiles, s.leaves, zooms(k, s.tiles).entries.sumOf { (z, n) -> n * bytes(z) })
        }
        return Read(blocks, trunk)
    }

    /** The index of the shard over [tiles], what the scan takes for leaves as such. */
    private fun searched(tiles: Map<Triple<Int, Int, Int>, ByteArray>, apart: Int? = null): SearchIndex {
        val r = read(tiles.keys, apart)
        val there = ArrayList(r.trunk)
        val leaves = HashSet<Triple<Int, Int, Int>>()
        for (b in r.blocks) b.forEach { z, x, y -> Triple(z, x, y).let { there += it; if (b.leaves.has(BlockTiles.index(b.key, z, x, y))) leaves += it } }
        val zooms = there.map { it.first }.distinct().sorted()
        val list = TileListSource("t", zooms.first(), zooms.last(), 46.8, there.groupBy({ it.first }, { (z, x, y) -> TileIds.fromZxy(z, x, y) }), zooms) { z, x, y -> tiles[Triple(z, x, y)] }
        return SearchIndexBuilder(object : TileSetSource by list { override fun leaf(z: Int, x: Int, y: Int) = Triple(z, x, y) in leaves }, "t").build()
    }

    /** Tile z/x/y with the villages of [places] (name to the position, in z11 tiles) that lie in it. */
    private fun villages(z: Int, x: Int, y: Int, places: Map<String, Pair<Double, Double>>): ByteArray {
        val scale = (1 shl z) / 2048.0
        val points = places.mapNotNull { (name, at) ->
            val px = floor((at.first * scale - x) * EXTENT).toInt()
            val py = floor((at.second * scale - y) * EXTENT).toInt()
            if (px !in 0 until EXTENT || py !in 0 until EXTENT) null
            else Feature(null, mapOf("class" to Value.StringValue("village"), "name" to Value.StringValue(name)), Geometry.Points(listOf(TilePoint(px, py))))
        }
        return VectorTile(listOf(Layer("place", points, EXTENT))).encode()
    }

    /** T609: the names of an area's edge tile are found beside a deeper area, each once, and a place is as prominent there as inside. */
    @Test
    fun aPlaceAtAnAreasEdgeIsFoundOnceBesideADeeperArea() {
        val k = key(rainier[0], rainier[1])
        val places = mapOf("Paradise" to Pair(k.x + 0.2, k.y + 0.3), "Longmire" to Pair(k.x + 0.8, k.y + 0.7))
        fun held(f: (z: Int, x: Int, y: Int) -> Boolean): Map<Triple<Int, Int, Int>, ByteArray> {
            val out = HashMap<Triple<Int, Int, Int>, ByteArray>()
            for (z in 8..10) (11 - z).let { d -> out[Triple(z, k.x shr d, k.y shr d)] = villages(z, k.x shr d, k.y shr d, places - "Longmire") }
            BlockTiles.forEach(k, 14) { z, x, y -> if (f(z, x, y)) out[Triple(z, x, y)] = villages(z, x, y, places) }
            return out
        }
        // The tiles above the blocks do not name Longmire: nothing but the z11 tile has it where a quarter is held deeper.
        val both = listOf("Longmire", "Paradise")
        for (apart in listOf(null, 11)) {
            // The deeper tiles hold a quarter of the block, to z12 and to z14; then all of it.
            for (deepest in listOf(12, 14)) {
                assertEquals(both, searched(held { z, x, y -> z == 11 || z <= deepest && northWest(k, z, x, y) }, apart).entries.map { it.name }.sorted(), "a quarter to z$deepest, z$apart apart")
                assertEquals(both, searched(held { z, _, _ -> z <= deepest }, apart).entries.map { it.name }.sorted(), "whole to z$deepest, z$apart apart")
            }
        }
        val inside = searched(held { _, _, _ -> true }).entries.single { it.name == "Paradise" }
        val edge = searched(held { z, x, y -> z == 11 || northWest(k, z, x, y) }).entries.single { it.name == "Paradise" }
        assertEquals(inside.rank, edge.rank)
        assertEquals(inside.lon, edge.lon, 1e-9, "where the deep tile has it")
    }

    /** T609: a river that runs along the edge through blocks some of which have a deeper tile beside it, and into a deeper area, is one. */
    @Test
    fun aRiverOverGroundOfSeveralDepthsIsListedOnce() {
        val k = key(rainier[0], rainier[1])
        val at = k.y + 0.2
        fun river(z: Int, y: Int): ByteArray {
            val py = floor((at * (1 shl (z - 11)) - y) * EXTENT).toInt()
            val pieces = if (py !in 0 until EXTENT) emptyList() else listOf(
                Feature(null, mapOf("class" to Value.StringValue("river"), "name" to Value.StringValue("Nisqually River")), Geometry.Lines(listOf(listOf(TilePoint(0, py), TilePoint(EXTENT / 2, py), TilePoint(EXTENT, py))))),
            )
            return VectorTile(listOf(Layer("waterway", pieces, EXTENT))).encode()
        }
        val tiles = HashMap<Triple<Int, Int, Int>, ByteArray>()
        fun hold(z: Int, x: Int, y: Int) { tiles[Triple(z, x, y)] = river(z, y) }
        for (dx in 0..3) hold(11, k.x + dx, k.y)
        // The two in the middle have one z12 tile each, south of the river: their z11 tiles alone have it.
        for (dx in 1..2) hold(12, 2 * (k.x + dx), 2 * k.y + 1)
        assertEquals(1, searched(tiles).entries.size, "along the edge")
        BlockTiles.forEach(k, 14) { z, x, y -> if (northWest(k, z, x, y)) hold(z, x, y) }
        val into = searched(tiles).entries.single()
        val x = (into.lon + 180) / 360 * 2048 - k.x
        assertTrue(x > 0 && x < 0.5, "it is placed where the deepest tiles have it, at $x of the block")
    }

    /** The map tiles of a download of [shape] at Full detail: tile by tile with one more on each side at every zoom, or ([whole]) in whole blocks. */
    private fun download(shape: AreaShape, whole: Boolean): Set<Triple<Int, Int, Int>> {
        val area = AreaOfInterest(shape, 8, 14)
        val out = HashSet<Triple<Int, Int, Int>>()
        if (whole) for ((k, depth) in Blocks.wanted(listOf(AreaAsk(area, 14, null))).walk()) BlockTiles.forEach(k, depth) { z, x, y -> out += Triple(z, x, y) }
        else for ((z, set) in AreaManifest.tileItems(area, null, 8..14).single().tiles) set.forEachRow { y, x0, x1 -> for (x in x0..x1) out += Triple(z, x, y) }
        return out
    }

    private val circle = AreaShape.Corridor(listOf(AreaPoint(46.852, -121.760), AreaPoint(46.853, -121.760)), 20_000.0)

    /** T609: the tiles around an area, one more on each side at every zoom, list every place on held ground once, inside and outside. */
    @Test
    fun theRingAroundAnAreaListsNoPlaceTwice() {
        val box = AreaShape.Box(-121.80, 46.76, -121.66, 46.86)
        for (whole in listOf(false, true)) {
            val held = download(box, whole)
            val x0 = held.filter { it.first == 11 }.minOf { it.second }
            val x1 = held.filter { it.first == 11 }.maxOf { it.second } + 1
            val y0 = held.filter { it.first == 11 }.minOf { it.third }
            val y1 = held.filter { it.first == 11 }.maxOf { it.third } + 1
            // A place every 2 km or so, over all the z11 tiles, named from z11 on.
            val places = LinkedHashMap<String, Pair<Double, Double>>()
            for (i in 0 until (x1 - x0) * 7) for (j in 0 until (y1 - y0) * 7) places["Camp ${'a' + i / 26}${'a' + i % 26}${'a' + j / 26}${'a' + j % 26}"] = Pair(x0 + (i + 0.43) / 7, y0 + (j + 0.43) / 7)
            val found = searched(held.associateWith { (z, x, y) -> villages(z, x, y, if (z < 11) emptyMap() else places) }).entries.filter { it.name in places }.groupingBy { it.name }.eachCount()
            val here = places.filterValues { (x, y) -> Triple(11, floor(x).toInt(), floor(y).toInt()) in held }.keys
            assertEquals(here, found.filterKeys { it in here }.keys, "whole blocks: $whole")
            assertEquals(emptyMap(), found.filterValues { it > 1 }, "whole blocks: $whole")
        }
    }

    /** T609: what the tiles around an area cost, printed for the report: tiles and bytes read in each shard, and the shards over the budget. */
    @Test
    fun whatIsReadOfAnAreaIsPrinted() {
        val large = AreaShape.Box(-128.0, 42.6, -115.7, 50.95)
        for ((name, shape) in listOf("circle" to circle, "large" to large)) for (whole in listOf(false, true)) {
            val held = download(shape, whole)
            for (dense in listOf(1L, 6L)) {
                fun bytes(z: Int) = AreaManifest.estimate(AreaManifest.ROUTE_OSM, z) * dense
                val r = read(held, bytes = ::bytes)
                // The wide tiles around it too, as the phone has them.
                val trunk = (r.trunk + held.filter { it.first == 10 }).map { (z, x, y) -> SearchTile(z, x, y, bytes(z)) }
                val p = SearchShards.plan(r.blocks, trunk)
                assertTrue(p.shards.isNotEmpty())
                println(
                    "T609-cost $name whole=$whole dense=$dense blocks=${r.blocks.size} tiles=${p.shards.sumOf { it.tiles }} bytes=${p.shards.sumOf { it.bytes }} shards=${p.shards.size} split=${p.shards.count { it.key.z > 8 }}" +
                        " fewerZooms=${p.shards.count { it.fewerZooms }} largest=${p.shards.maxOf { it.bytes }} z8over=${p.shards.map { it.key.x shr (it.key.z - 8) to (it.key.y shr (it.key.z - 8)) }.distinct().size - p.shards.count { it.key.z == 8 }}" +
                        if (p.shards.size < 12) " each=${p.shards.map { "${it.key}:${it.tiles}:${it.bytes}" }}" else "",
                )
            }
        }
    }

    /** T609: the time a look spends in the scan, printed for the report and not asserted: 5,000 blocks, one in five at an edge or in two copies. */
    @Test
    fun theTimeOfAScanOverAStateIsPrinted() {
        val work = List(5_000) { i ->
            val k = key(300 + i % 100, 700 + i / 100)
            k to when (i % 10) {
                0 -> listOf(some(k) { z, x, y -> z == 11 || northWest(k, z, x, y) })
                1 -> listOf(BlockTiles.whole(k, 13), BlockTiles.whole(k, 14))
                else -> listOf(BlockTiles.whole(k, 14))
            }
        }
        val ms = List(9) {
            val t0 = TimeSource.Monotonic.markNow()
            var n = 0
            for ((k, copies) in work) n += SearchShards.scan(k, copies).leaves.count
            assertTrue(n > 4_000 * 64)
            t0.elapsedNow().inWholeMicroseconds / 1000.0
        }
        println("T609-timing blocks=${work.size} firstMs=${ms[0]} medianMs=${ms.sorted()[4]}")
    }

    // ---- the shards ----

    @Test
    fun twoSeparatePlacesHaveTheirOwnShards() {
        val a = plan(held(rainier))
        val b = plan(held(montBlanc))
        assertEquals(1, a.shards.size, "Rainier fits one z8 shard: ${a.shards}")
        assertEquals(1, b.shards.size, "Mont Blanc too: ${b.shards}")
        val both = plan(held(rainier), held(montBlanc))
        assertEquals(a.keys + b.keys, both.keys)
        assertNull(both.overview, "nothing is held at z6 or z7 alone")
        val s = both[a.keys.single()]!!
        assertEquals(8, s.key.z)
        assertEquals(listOf(10, 12, 14), s.zooms)
        assertFalse(s.fewerZooms)
        assertEquals("8/${s.key.x}/${s.key.y}", s.key.toString())
        assertEquals(s.key, ShardKey.parse(s.key.fileName))
        assertTrue(s.key.fileName.endsWith("-search.idx"))
        val tiles = both.tiles(s.key)
        assertEquals(setOf(10, 12, 14), tiles.keys)
        assertEquals(4 * 64, tiles.getValue(14).size)
        assertEquals(4 * 4, tiles.getValue(12).size)
        assertEquals(s.tiles, tiles.values.sumOf { it.size })
        assertEquals(s.bytes, tiles.entries.sumOf { (z, ids) -> ids.size * perTile(z) })
        assertTrue(tiles.values.all { ids -> ids == ids.sorted() && ids.toSet().size == ids.size })
        assertEquals(4, both.blocks(s.key).size)
    }

    @Test
    fun aBlockLiesInOneShardAndATileAboveTheShardsInEachUnderIt() {
        val less = held(rainier, side = 4, depth = 13) // z13, z11 and z9 are read
        val p = plan(less, budget = 500_000L)
        assertTrue(p.shards.size > 1 && p.shards.all { it.key.z == SearchShards.FLOOR_ZOOM }, "${p.shards}")
        for (b in less.first) assertEquals(1, p.shards.count { s -> p.blocks(s.key).any { it.x == b.x && it.y == b.y } })
        for (s in p.shards) assertEquals(listOf(9), p.trunk(s.key).map { it.z })
        assertEquals(listOf(9, 11, 13), p.shards.first().zooms)
    }

    @Test
    fun theOverviewShardHoldsWhatIsHeldAtZ7Alone() {
        val wendover = xy(7, -114.0372, 40.7369)
        val p = plan(held(rainier), emptyList<SearchBlock>() to setOf(SearchTile(7, wendover[0], wendover[1], 50_000, leaf = true)))
        val ov = assertNotNull(p.overview)
        assertEquals(ShardKey.OVERVIEW, ov.key)
        assertEquals("overview-search.idx", ov.key.fileName)
        assertEquals(ShardKey.OVERVIEW, ShardKey.parse("overview-search.idx"))
        assertNull(ShardKey.parse("overview-search.idx.tmp"))
        assertEquals(listOf(7), ov.zooms)
        assertEquals(2, p.shards.size, "Rainier's shard and the overview: ${p.shards}")
        val present = p.tiles(ov.key)
        assertEquals(mapOf(7 to listOf(TileIds.fromZxy(7, wendover[0], wendover[1]))), present)
        // A z7 tile holding a town's name, read through the overview's tiles: the name is found.
        val tile = VectorTile(
            listOf(Layer("place", listOf(Feature(null, mapOf("class" to Value.StringValue("town"), "name" to Value.StringValue("Wendover")), Geometry.Points(listOf(TilePoint(wendover[2], wendover[3]))))), EXTENT)),
        ).encode()
        val source = TileListSource("overview", ov.zooms.min(), ov.zooms.max(), ov.midLat, present, ov.zooms) { z, x, y ->
            if (z == 7 && x == wendover[0] && y == wendover[1]) tile else null
        }
        val idx = SearchIndexBuilder(source, ov.key.fileName).build()
        assertEquals(listOf("Wendover"), idx.search("wendover").map { it.entry.name })
    }

    @Test
    fun aDenseShardSplits() {
        val at = held(rainier, side = 5)
        val whole = plan(at).shards.single()
        // Over the budget: the z8 shard splits towards z10, each child kept only where it reads tiles; the bytes are kept.
        val p = plan(at, budget = whole.bytes / 2)
        assertTrue(p.shards.size > 1)
        assertTrue(p.shards.all { it.key.z > 8 && whole.key.contains(it.key.z, it.key.x, it.key.y) && it.key.meets(whole.key) && whole.key.meets(it.key) }, "${p.shards}")
        assertEquals(whole.bytes, p.shards.sumOf { it.bytes })
        assertEquals(whole.tiles, p.shards.sumOf { it.tiles })
        assertTrue(p.shards.none { it.bytes > whole.bytes / 2 && it.key.z < SearchShards.FLOOR_ZOOM })
        assertEquals(p.shards.sumOf { it.bytes }, p.json()["bytes"])
        val (a, b) = p.shards.map { it.key }
        assertFalse(a.meets(b) || a.meets(ShardKey.OVERVIEW))
    }

    @Test
    fun aRefreshedShardDoesNotFlap() {
        val whole = plan(held(rainier)).shards.single()
        val budget = (whole.bytes / 1.1).toLong() // the shard is 10% over: it splits
        val split = plan(held(rainier), budget = budget)
        assertTrue(split.shards.all { it.key.z > 8 })
        // Refreshed to 80% of the budget: under it, but over half, so it stays split, with the same keys.
        val refreshed = plan(held(rainier, scale = 0.8 / 1.1), budget = budget, previous = split.keys)
        assertEquals(split.keys, refreshed.keys)
        // Under half the budget: the children merge back into the z8 shard.
        val small = plan(held(rainier, scale = 0.45 / 1.1), budget = budget, previous = split.keys)
        assertEquals(setOf(whole.key), small.keys)
        // And the other way: a shard never split stays whole up to the budget, whatever the previous plan.
        assertEquals(setOf(whole.key), plan(held(rainier, scale = 0.99 / 1.1), budget = budget, previous = small.keys).keys)
        assertEquals(setOf(whole.key), plan(held(rainier, scale = 0.99 / 1.1), budget = budget).keys)
    }

    @Test
    fun aFloorShardOverTheBudgetIsMarkedFewerZooms() {
        val p = plan(held(rainier, side = 3), budget = 2_000_000L)
        assertTrue(p.shards.all { it.key.z == SearchShards.FLOOR_ZOOM })
        val over = p.shards.filter { it.bytes > 2_000_000L }
        assertTrue(over.isNotEmpty() && over.size < p.shards.size, "${p.shards}")
        assertTrue(over.all { it.fewerZooms })
        assertTrue(p.shards.filter { it.bytes <= 2_000_000L }.none { it.fewerZooms })
        assertEquals(over.size, p.json()["fewerZooms"])
        // Its file name reads back as its key.
        assertEquals(over.first().key, ShardKey.parse(over.first().key.fileName))
    }

    /** T580: a lake known at Less detail only is not taken for the far one of its name that Full detail beside it has. */
    @Test
    fun aNameInTwoPartsOfTwoDepthsIsTwoPlaces() {
        fun lake(p: IntArray) = VectorTile(listOf(Layer("water_name", listOf(Feature(null, mapOf("class" to Value.StringValue("lake"), "name" to Value.StringValue("Lost Lake")), Geometry.Points(listOf(TilePoint(p[2], p[3]))))), EXTENT))).encode()
        val deep = xy(14, -121.75, 46.84)
        val less = xy(13, -121.50, 46.84) // 19 km east
        val tiles = mapOf(Triple(14, deep[0], deep[1]) to lake(deep), Triple(13, less[0], less[1]) to lake(less))
        val source = object : TileSetSource {
            override val minZoom = 13
            override val maxZoom = 14
            override val midLat = 46.84
            override val fingerprint = "f"
            override val scanZooms = listOf(13, 14)
            override fun tileIds(z: Int) = tiles.keys.filter { it.first == z }.map { (tz, x, y) -> TileIds.fromZxy(tz, x, y) }
            override fun tile(z: Int, x: Int, y: Int) = tiles[Triple(z, x, y)]
            override fun leaf(z: Int, x: Int, y: Int) = true
        }
        assertEquals(2, SearchIndexBuilder(source, "t").build().entries.size)
    }

    /** T580: a road's piece at [lon], [lat], named by a tile of zoom [z] with nothing deeper under it. */
    private class Piece(val z: Int, val lon: Double, val lat: Double)

    /** T580: the index of a shard that reads [pieces] of roads, all of one name. */
    private fun roads(vararg pieces: Piece): SearchIndex {
        val tiles = pieces.associate { p ->
            val (x, y, px, py) = xy(p.z, p.lon, p.lat).toList()
            val road = Feature(null, mapOf("class" to Value.StringValue("secondary"), "name" to Value.StringValue("Park Road")), Geometry.Lines(listOf(listOf(TilePoint(px - 9, py), TilePoint(px, py), TilePoint(px + 9, py)))))
            Triple(p.z, x, y) to VectorTile(listOf(Layer("transportation_name", listOf(road), EXTENT))).encode()
        }
        return shard(tiles) { _, _ -> true }
    }

    private fun shard(tiles: Map<Triple<Int, Int, Int>, ByteArray>, says: (z: Int, x: Int) -> Boolean): SearchIndex {
        val zooms = tiles.keys.map { it.first }.distinct().sorted()
        val present = tiles.keys.groupBy({ it.first }, { (z, x, y) -> TileIds.fromZxy(z, x, y) })
        val list = TileListSource("t", zooms.first(), zooms.last(), 46.77, present, zooms) { z, x, y -> tiles[Triple(z, x, y)] }
        return SearchIndexBuilder(object : TileSetSource by list { override fun leaf(z: Int, x: Int, y: Int) = says(z, x) }, "t").build()
    }

    private val west = Piece(14, -121.80, 46.77)
    private val east = Piece(14, -121.54, 46.77) // 20 km from it: another road of that name
    private val wide = Piece(10, -121.56, 46.52) // 28 km south of the east one, 33 km from the west one
    private val far = Piece(10, -120.20, 46.77) // over 100 km from both

    /** T580: a wide tile at the edge of an area names a road: it is the nearest one, and makes no two roads one. */
    @Test
    fun twoRoadsOfOneNameStayTwoWhereAWideTileNamesIt() {
        fun lons(vararg p: Piece) = roads(*p).entries.map { it.lon }.sorted()
        for (order in listOf(listOf(west, east, wide), listOf(wide, east, west))) {
            val found = lons(*order.toTypedArray())
            assertEquals(2, found.size, "$found")
            assertEquals(west.lon, found[0], 1e-3)
            assertEquals(east.lon, found[1], 1e-3, "where the deep tile has it")
        }
        assertEquals(1, lons(west, wide).size)
        // What only a wide tile names, with no other of its name in reach, is a place.
        val all = lons(west, east, wide, far)
        assertEquals(3, all.size, "$all")
        assertEquals(far.lon, all[2], 1e-3)
        assertEquals(listOf(far.lon), lons(far).map { kotlin.math.round(it * 100) / 100 })
    }

    /** T580: the same where shards hold the two roads and the wide tile, in whatever order they come. */
    @Test
    fun twoRoadsOfOneNameStayTwoAcrossShards() {
        fun found(vararg shards: SearchIndex): List<List<Double>> {
            val orders = shards.indices.flatMap { a -> shards.indices.flatMap { b -> shards.indices.map { c -> listOf(a, b, c).distinct() } } }.filter { it.size == shards.size }.distinct()
            // The scores are equal, so the shard's name decides which hit comes first.
            return orders.map { o -> MultiPackSearch.search(o.mapIndexed { i, n -> "$i" to shards[n] }, "park road").map { it.hit.entry.lon }.sorted() }
        }
        fun two(what: String, found: List<List<Double>>) = found.forEach { f ->
            assertEquals(2, f.size, "$what: $f")
            assertEquals(west.lon, f[0], 1e-3, what)
            assertEquals(east.lon, f[1], 1e-3, what)
        }
        two("no wide tile", found(roads(west), roads(east)))
        two("a shard of the wide tile alone", found(roads(west), roads(east), roads(wide)))
        two("the wide tile beside the west road", found(roads(west, wide), roads(east)))
        two("both in one shard", found(roads(west, east), roads(wide)))
        for (f in found(roads(west), roads(east), roads(far))) assertEquals(3, f.size, "$f")
        // A road that runs on through the wide tiles of one shard after another is one, listed where the deep tile has it.
        for (f in found(roads(west), roads(Piece(10, -122.40, 46.77)), roads(Piece(10, -123.00, 46.77)))) {
            assertEquals(1, f.size, "$f")
            assertEquals(west.lon, f[0], 1e-3)
        }
    }

    /** T580: a long lake with its label in one shard, and its far end in a wide tile at the edge of the next. */
    @Test
    fun aLakeWhoseFarEndAnotherShardsWideTileSeesIsListedOnce() {
        fun lake(from: Int, to: Int, y: Int) = VectorTile(
            listOf(Layer("water_name", listOf(Feature(null, mapOf("class" to Value.StringValue("lake"), "name" to Value.StringValue("Long Lake")), Geometry.Lines(listOf(listOf(TilePoint(from, y), TilePoint(to, y)))))), EXTENT)),
        ).encode()
        val (c, d) = xy(12, -121.70, 46.77).toList()
        // As in SearchIndexBuilderTest.aLakesFarEndSeenByAWideTileAloneIsNoLakeOfItsOwn, but the last tile is the next shard's.
        val label = shard(mapOf(Triple(14, 4 * c + 1, 4 * d) to lake(-2458, 2 * EXTENT, 2000), Triple(12, c, d) to lake(410, 4506, 500))) { z, _ -> z == 14 }
        val end = shard(mapOf(Triple(12, c + 2, d) to lake(-EXTENT, -3686, 500))) { _, _ -> true }
        assertEquals(listOf(1, 1), listOf(label.entries.size, end.entries.size))
        assertEquals(1, MultiPackSearch.search(listOf("a" to label, "b" to end), "long lake").size)
        assertEquals(1, MultiPackSearch.search(listOf("b" to label, "a" to end), "long lake").size)
    }

    // ---- the merge ----

    @Test
    fun onlyWhatMayAnswerIsReadNearestFirstAndTheMapViewedEarlierComesLast() {
        fun place(name: String, rank: Int, kind: PlaceKind = PlaceKind.TOWN) = SearchEntry(name, null, kind, 6.87, 45.92, rank, 10, null)
        val read = ArrayList<String>()
        fun source(name: String, vararg e: SearchEntry): MultiPackSearch.Source {
            val idx = index(*e)
            val sum = ShardSummary.of(idx, 0, "")
            return MultiPackSearch.Source(name, sum::may, { false }) { read += name; idx }
        }
        val near = source("near", place("Chamonix", 60))
        val other = source("other", place("Wendover", 60))
        val browsed = source("browsed", place("Chamonix Sud", 255), place("Chamonix", 60), place("Vallorcine", 40))
        val found = MultiPackSearch.search(listOf(near, other), "chamonix", null, null, 5, last = listOf(browsed))
        assertEquals(listOf("Chamonix" to "near", "Chamonix Sud" to "browsed"), found.hits.map { it.hit.entry.name to it.pack }, "whatever its score, and a place once")
        assertEquals(listOf("near", "browsed"), read)
        assertFalse(found.cutShort)
        // A place only browsed, typed right, is found before a near miss elsewhere is tried.
        assertEquals(listOf("Vallorcine"), MultiPackSearch.search(listOf(source("x", place("Vallorcin", 60))), "vallorcine", null, null, 5, last = listOf(browsed)).hits.map { it.hit.entry.name })
        // Out of time: what was read is listed, and the list says it may lack some.
        read.clear()
        var left = 1
        val cut = MultiPackSearch.search(listOf(near, source("far", place("Chamonix Nord", 60))), "chamonix", null, null, 5, stop = { left-- <= 0 })
        assertEquals(listOf("Chamonix"), cut.hits.map { it.hit.entry.name })
        assertTrue(cut.cutShort)
        assertEquals(listOf("near"), read)
    }

    @Test
    fun aSummaryNeverMissesAPlaceAndKeepsMostShardsOut() {
        val rnd = Random(580)
        fun word() = (0 until 3 + rnd.nextInt(6)).map { 'a' + rnd.nextInt(26) }.joinToString("")
        val idx = index(*(0 until 2_000).map { SearchEntry("${word()} ${word()}", null, PlaceKind.LAKE, 6.9, 45.9, 50, 12, null) }.toTypedArray(), SearchEntry("Aiguille d'\u00c9tala", null, PlaceKind.PEAK, 6.9, 45.9, 60, 12, 3000))
        val made = ShardSummary.of(idx, 1234, "now", fewerZooms = true)
        val sum = ShardSummary.decode(made.encode())
        for (q in idx.entries.flatMap { e -> listOf(e.name, e.name.take(1), e.name.take(3), e.name.dropLast(1)) } + listOf("etala", "aig")) {
            if (idx.search(q, fuzzy = false).isNotEmpty()) assertTrue(sum.may(TextFold.tokens(q)), q)
        }
        val absent = (0 until 5_000).map { "${'a' + rnd.nextInt(26)}${rnd.nextInt(10)}${word()}" }
        assertTrue(absent.count { sum.may(listOf(it)) } < 250, "of 5,000 words not there ${absent.count { sum.may(listOf(it)) }} pass")
        assertTrue(sum.may(listOf("q9xyz"), fuzzy = true) && !sum.may(listOf("q9x"), fuzzy = true), "a near miss is looked for from four letters")
        assertEquals(listOf<Any>("f", "now", 1234L, idx.entries.size, idx.heapBytes, listOf(10, 12, 14), true), listOf(sum.key, sum.stamp, sum.fileBytes, sum.entries, sum.weight, sum.zooms, sum.fewerZooms))
        assertEquals("then" to "f", sum.stamped("then").let { it.stamp to it.key })
        assertTrue(sum.filterBytes < 12_000, "${sum.filterBytes} bytes for ${idx.tokenCount} words")
        assertFalse(ShardSummary.of(index(), 0, "").may(listOf("a")))
        val bytes = made.encode()
        for (n in listOf(0, 8, bytes.size - 1)) assertFailsWith<IllegalArgumentException> { ShardSummary.decode(bytes.copyOf(n)) }
        assertFailsWith<IllegalArgumentException> { ShardSummary.decode(bytes.copyOf().also { it[20] = (it[20] + 1).toByte() }) }
    }

    @Test
    fun theMergesTwoPasses() {
        val chamonix = SearchEntry("Chamonix", null, PlaceKind.TOWN, 6.8696, 45.9237, 90, 10, null)
        val near = SearchEntry("Chamonia", null, PlaceKind.HAMLET, 6.9, 45.9, 40, 12, null)
        val a = "8/133/89" to index(chamonix)
        val b = "8/133/90" to index(near)
        // The first pass: exact and prefix only; an index that does not hold the name answers nothing.
        assertTrue(b.second.search("chamonix", fuzzy = false).isEmpty())
        assertEquals("fuzzy", b.second.search("chamonix").single().match)
        assertEquals(listOf("Chamonix"), MultiPackSearch.search(listOf(b, a), "chamonix").map { it.hit.entry.name })
        // The second pass runs only when no shard matched as typed.
        val typo = MultiPackSearch.search(listOf(b, a), "chamonixx")
        assertEquals(setOf("Chamonix"), typo.map { it.hit.entry.name }.toSet())
        assertTrue(typo.all { it.hit.match == "fuzzy" })
        assertTrue(MultiPackSearch.search(listOf(a, b), "xyzzy").isEmpty())
    }

    @Test
    fun aLineTwoShardsCutIsListedOnce() {
        // A river across two adjacent z14 tiles, each tile in its own shard: one entry each, at each part's middle.
        val left = xy(14, -121.80, 46.80)
        val parts = (0..1).map { dx ->
            val x = left[0] + dx
            val tile = VectorTile(
                listOf(Layer("waterway", listOf(Feature(null, mapOf("class" to Value.StringValue("river"), "name" to Value.StringValue("Nisqually River")),
                    Geometry.Lines(listOf(listOf(TilePoint(0, 2000), TilePoint(EXTENT / 2, 2048), TilePoint(EXTENT, 2100)))))), EXTENT)),
            ).encode()
            val present = mapOf(14 to listOf(TileIds.fromZxy(14, x, left[1])))
            val source = TileListSource("part$dx", 14, 14, 46.8, present) { z, tx, ty -> if (z == 14 && tx == x && ty == left[1]) tile else null }
            "14/$x/${left[1]}" to SearchIndexBuilder(source, "part$dx").build()
        }
        val e0 = parts[0].second.entries.single()
        val e1 = parts[1].second.entries.single()
        assertNotNull(e0.box)
        assertTrue(SearchIndex.distanceKm(e0.lat, e0.lon, e1.lat, e1.lon) > MultiPackSearch.DUPLICATE_KM)
        assertEquals(1, MultiPackSearch.search(parts, "nisqually").size)
        // Read back from version 2 files: the boxes survive, and the line is still listed once.
        val v2 = parts.map { (k, idx) -> k to SearchIndex.decode(idx.encode()) }
        assertEquals(1, MultiPackSearch.search(v2, "nisqually").size)
        // Version 1 files have no boxes: points 1.7 km apart, listed twice (as two areas listed it before).
        val v1 = parts.map { (k, idx) -> k to SearchIndex.decode(idx.encode(1)) }
        assertNull(v1[0].second.entries.single().box)
        assertEquals(2, MultiPackSearch.search(v1, "nisqually").size)
        // A river of the same name far away is another place.
        val far = SearchEntry("Nisqually River", null, PlaceKind.RIVER, -122.40, 47.05, 42, 12, null, EntryBox(-122.45, 47.0, -122.35, 47.1))
        assertEquals(2, MultiPackSearch.search(parts + ("8/40/90" to index(far)), "nisqually").size)
    }

    /** T580: a lake two shards see is one where what they saw touches, and two lakes of one name near each other stay two. */
    @Test
    fun aLakeTwoShardsSeeIsListedOnceAndItsNamesakeNot() {
        fun lake(lon: Double, w: Double, e: Double) = index(SearchEntry("Lost Lake", null, PlaceKind.LAKE, lon, 46.77, 50, 14, null, EntryBox(w, 46.769, e, 46.771)))
        val one = "a" to lake(-121.70, -121.72, -121.69)
        assertEquals(1, MultiPackSearch.search(listOf(one, "b" to lake(-121.67, -121.69, -121.66)), "lost lake").size)
        assertEquals(2, MultiPackSearch.search(listOf(one, "b" to lake(-121.67, -121.68, -121.66)), "lost lake").size, "800 m of land between them")
    }

    /** T580: two parts of one line that do not touch are one place where a third part, wherever it ranks, touches both. */
    @Test
    fun partsThatAThirdOneJoinsAreListedOnce() {
        fun road(rank: Int, lon: Double, w: Double, e: Double) = SearchEntry("Longmire-to-Paradise Road", null, PlaceKind.ROAD, lon, 46.77, rank, 12, null, EntryBox(w, 46.769, e, 46.771))
        val west = road(60, -121.81, -121.82, -121.80)
        val east = road(50, -121.70, -121.71, -121.69)
        for (rank in listOf(70, 55, 40)) {
            val whole = road(rank, -121.75, -121.81, -121.70)
            assertEquals(1, MultiPackSearch.search(listOf("a" to index(west), "b" to index(east), "c" to index(whole)), "longmire-to-paradise road").size, "ranked $rank")
            assertEquals(1, MultiPackSearch.search(listOf("a" to index(west, east), "c" to index(whole)), "longmire-to-paradise road").size, "two in one index, ranked $rank")
        }
        assertEquals(2, MultiPackSearch.search(listOf("a" to index(west), "b" to index(east)), "longmire-to-paradise road").size)
    }

    // ---- an index read through, not held ----

    @Test
    fun aFileReadThroughGivesWhatTheIndexGives() {
        val rnd = Random(581)
        val words = List(400) { (0 until 3 + rnd.nextInt(6)).map { 'a' + rnd.nextInt(26) }.joinToString("") }
        val entries = List(9_000) { i ->
            val lon = -122.0 + rnd.nextDouble()
            SearchEntry("${words.random(rnd)} ${if (i % 3 == 0) "Creek" else words.random(rnd)}", if (i % 7 == 0) "\u00c9tala $i" else null, if (i % 3 == 0) PlaceKind.STREAM else PlaceKind.LAKE, lon, 46.0 + rnd.nextDouble(), rnd.nextInt(100), 12, if (i % 5 == 0) i else null, if (i % 3 == 0) EntryBox(lon, 46.2, lon + 0.1, 46.3) else null)
        }
        val idx = index(*entries.toTypedArray())
        for (bytes in listOf(idx.encode(), idx.encode(1))) {
            val whole = SearchIndex.decode(bytes)
            val feed = { var at = 0; ByteFeed { into -> minOf(into.size, 1_000 + at % 77, bytes.size - at).also { n -> bytes.copyInto(into, 0, at, at + n); at += n } } }
            fun hits(i: SearchIndex, q: String, kinds: Set<PlaceKind>?) = i.search(q, 46.5, -121.5, 20, kinds).map { listOf(it.entry.name, it.entry.lon, it.entry.lat, it.entry.ele, it.entry.box, it.match) }
            // "creek" names 3,000 of them, more than are held at a time; the last is a letter off, "zzzzzzz" none.
            for (q in listOf("creek", "c", words[5], "${words[7]} cre", "etala 77", "${words[9].take(2)} ${words[10].take(1)}", "creec", "zzzzzzz", "")) for (kinds in listOf(null, setOf(PlaceKind.LAKE))) {
                val part = assertNotNull(SearchIndexScan.find(q, 46.5, -121.5, 20, kinds, open = feed))
                assertEquals(hits(whole, q, kinds), hits(part, q, kinds), "'$q' $kinds")
                assertTrue(part.entries.size < 2_000)
            }
            var n = 0
            assertEquals(whole.source, SearchIndexScan.source(feed))
            SearchIndexScan.forEachPlace(feed) { assertEquals(whole.entries[n++], it); n < 500 }
            assertEquals(500, n)
            assertNull(SearchIndexScan.find("creek", null, null, 20, stop = { true }, open = feed))
        }
    }

    @Test
    fun aFileReadThroughStopsWhereItIsToldTo() {
        val bytes = index(*Array(4_000) { SearchEntry("Lake $it", null, PlaceKind.LAKE, 6.9, 45.9, 50, 12, null) }).encode()
        var read = 0
        val feed = { var at = 0; ByteFeed { into -> minOf(into.size, 1_000, bytes.size - at).also { n -> bytes.copyInto(into, 0, at, at + n); at += n; read += n } } }
        fun until(n: Int): SearchIndex? { read = 0; return SearchIndexScan.find("lake", null, null, 20, stop = { read >= n }, open = feed) }
        assertNotNull(until(Int.MAX_VALUE))
        assertTrue(read in bytes.size + bytes.size / 2..2 * bytes.size, "$read bytes read for a file of ${bytes.size}")
        assertNull(until(bytes.size / 2), "no word is known yet")
        assertTrue(read < bytes.size / 2 + 1_000, "$read of ${bytes.size} bytes")
        val part = assertNotNull(until(bytes.size + bytes.size / 4))
        assertEquals(20, part.search("lake", limit = 20).size)
        assertTrue(read < bytes.size + bytes.size / 4 + 1_000, "$read of ${bytes.size} bytes")
    }

    @Test
    fun aDamagedFileReadThroughIsRefused() {
        val bytes = index(*Array(300) { SearchEntry("Lake $it", null, PlaceKind.LAKE, 6.9, 45.9, 50, 12, null) }).encode()
        fun find(b: ByteArray) = SearchIndexScan.find("lake", null, null, 5) { var at = 0; ByteFeed { into -> minOf(into.size, b.size - at).also { n -> b.copyInto(into, 0, at, at + n); at += n } } }
        assertEquals(5, find(bytes)!!.search("lake", limit = 5).size)
        for (n in listOf(0, 3, 40, bytes.size / 2, bytes.size - 1)) assertFailsWith<IllegalArgumentException>("cut at $n") { find(bytes.copyOf(n)) }
        for (at in listOf(4, bytes.size / 3, bytes.size - 2)) assertFailsWith<IllegalArgumentException>("changed at $at") { find(bytes.copyOf().also { it[at] = (it[at] + 1).toByte() }) }
    }

    @Test
    fun versionTwoReadsVersionOne() {
        val box = EntryBox(-121.80, 46.76, -121.70, 46.78)
        val river = SearchEntry("Paradise River", null, PlaceKind.RIVER, -121.74, 46.77, 42, 10, null, box)
        val peak = SearchEntry("Panorama Point", null, PlaceKind.PEAK, -121.727, 46.802, 80, 12, 2097)
        val idx = index(river, peak)
        assertEquals(2, idx.encode()[4].toInt())
        val v2 = SearchIndex.decode(idx.encode()).entries.first { it.name == "Paradise River" }
        val b = assertNotNull(v2.box)
        assertTrue(b.minLon <= box.minLon && b.minLon > box.minLon - 2e-5 && b.maxLat >= box.maxLat && b.maxLat < box.maxLat + 2e-5, "$b")
        assertNull(SearchIndex.decode(idx.encode()).entries.first { it.name == "Panorama Point" }.box)
        assertEquals(0, b.zoom, "as in a file from before T580, which does not say")
        val road = index(river.copy(box = box.copy(zoom = 13)))
        assertEquals(13, SearchIndex.decode(road.encode()).entries.single().box?.zoom)
        val v1bytes = idx.encode(1)
        assertEquals(1, v1bytes[4].toInt())
        val v1 = SearchIndex.decode(v1bytes)
        assertEquals(idx.entries.map { it.copy(box = null).name }, v1.entries.map { it.name })
        assertTrue(v1.entries.all { it.box == null })
        assertEquals(idx.search("pa").map { it.entry.name }, v1.search("pa").map { it.entry.name })
        assertTrue(v1bytes.size < idx.encode().size)
    }

    /**
     * Proposal 0081's trigger: the merge over N = 1,000 shards with the query present in one of them, under 50 ms a query on the
     * JVM (the median of 21 queries after a warm-up). The other figures are printed for the report, not asserted.
     */
    @Test
    fun aMergeOverAThousandShardsTakesUnder50Ms() {
        val rnd = Random(460)
        val syllables = listOf("ka", "lo", "mi", "ra", "te", "no", "su", "vi", "da", "pe", "ri", "go", "ha", "ze", "bu", "ty")
        val suffixes = listOf("Creek", "Lake", "Peak", "Ridge", "Trail", "Road", "Falls", "Camp", "Butte", "Spring")
        val kinds = listOf(PlaceKind.STREAM, PlaceKind.LAKE, PlaceKind.PEAK, PlaceKind.RIDGE, PlaceKind.TRAIL, PlaceKind.ROAD, PlaceKind.WATERFALL, PlaceKind.HUT, PlaceKind.PEAK, PlaceKind.SPRING)
        val n = 1_000
        val perShard = 300
        val target = 617
        val shards = (0 until n).map { i ->
            val x = 40 + i % 40
            val y = 80 + i / 40
            val lon0 = x / 256.0 * 360 - 180
            val entries = (0 until perShard).map {
                val word = (0 until 2 + rnd.nextInt(3)).joinToString("") { syllables[rnd.nextInt(syllables.size)] }.replaceFirstChar { c -> c.uppercaseChar() }
                val s = rnd.nextInt(suffixes.size)
                SearchEntry("$word ${suffixes[s]}", null, kinds[s], lon0 + rnd.nextDouble() * 1.4, 47.0 - (y - 80) * 0.9 - rnd.nextDouble() * 0.9, 20 + rnd.nextInt(60), 12, null)
            } + if (i == target) listOf(SearchEntry("Tipsoo Lake", null, PlaceKind.LAKE, lon0 + 0.7, 46.87, 60, 12, null)) else emptyList()
            "8/$x/$y" to SearchIndex.of(entries, SearchSource("8-$x-$y-search.idx", "f$i", listOf(10, 12, 14), 0L))
        }
        fun median(query: String, check: (List<PackHit>) -> Unit): Double {
            repeat(5) { check(MultiPackSearch.search(shards, query, 46.87, -121.5)) }
            val ms = (0 until 21).map {
                val t0 = TimeSource.Monotonic.markNow()
                val hits = MultiPackSearch.search(shards, query, 46.87, -121.5)
                val e = t0.elapsedNow().inWholeMicroseconds / 1000.0
                check(hits)
                e
            }.sorted()
            return ms[ms.size / 2]
        }
        val present = median("tipsoo lake") { assertEquals("Tipsoo Lake", it.first().hit.entry.name) }
        val prefix = median("ka") { assertEquals(20, it.size) }
        val typo = median("tipsoe lake") { assertEquals("Tipsoo Lake", it.first().hit.entry.name) }
        println("T460-timing shards=$n entriesPerShard=$perShard presentMs=$present commonPrefixMs=$prefix typoPassMs=$typo")
        assertTrue(present < 50.0, "the merge over $n shards took $present ms")
    }

    private fun index(vararg e: SearchEntry) = SearchIndex.of(e.toList(), SearchSource("t-search.idx", "f", listOf(10, 12, 14), 0L))

    private fun xy(z: Int, lon: Double, lat: Double): IntArray {
        val n = 1 shl z
        val fx = (lon + 180) / 360 * n
        val r = lat * PI / 180
        val fy = (1 - ln(tan(r) + 1 / kotlin.math.cos(r)) / PI) / 2 * n
        val x = floor(fx).toInt()
        val y = floor(fy).toInt()
        return intArrayOf(x, y, ((fx - x) * EXTENT).toInt(), ((fy - y) * EXTENT).toInt())
    }

    private companion object {
        const val EXTENT = 4096
    }
}
