package io.github.jasondorjeshort.dystopo.areas

import io.github.jasondorjeshort.dystopo.tiff.ByteRangeSource
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** T572a: cells as blocks and back, the order a download writes blocks in, and an elevation block's rank. */
class CellBlocksTest {
    private val rainier = AreaOfInterest(AreaShape.Box(-121.9, 46.75, -121.6, 46.95), 8, 14, "Rainier")

    private fun cells(area: AreaOfInterest = rainier): CellSet = CellSet.Builder().also { b ->
        for (route in listOf(AreaManifest.ROUTE_OSM, AreaManifest.ROUTE_DEM)) for (t in TileCover.byZoom(area, 8..14, 1).values) b.add("s", route, t)
    }.build()

    private fun tiles(cells: CellSet): Set<String> = HashSet<String>().also { out ->
        cells.forEach { c -> c.forEachTile { x, y -> out += "${c.key.route}/${c.key.z}/$x/$y" } }
    }

    @Test
    fun everyTileOfTheCellsIsInOneBlockAndNoOther() {
        val cells = cells()
        val blocks = CellBlocks.of(cells)
        assertEquals(blocks.size, blocks.map { it.key }.toSet().size)
        val seen = ArrayList<String>()
        for ((key, want) in blocks) BlockTiles.forEach(key, key.holds) { z, x, y -> if (want.has(BlockTiles.index(key, z, x, y))) seen += "${key.layer.route}/$z/$x/$y" }
        assertEquals(seen.size, seen.toSet().size)
        assertEquals(tiles(cells), seen.toSet())
        assertEquals(cells.tileCount, blocks.sumOf { it.tiles.count.toLong() })
        // And back, cell by cell.
        val back = CellSet.Builder()
        for ((key, want) in blocks) CellBlocks.cellsOf(key, "s", want).forEach { back.add(it) }
        assertEquals(cells, back.build())
    }

    @Test
    fun theTrunkComesFirstThenEachSquareWithItsElevation() {
        val keys = CellBlocks.of(cells()).map { it.key }
        val trunk = keys.takeWhile { it.isTrunk }
        assertTrue(keys.drop(trunk.size).none { it.isTrunk })
        assertEquals(trunk.map { it.z }.sorted(), trunk.map { it.z })
        assertEquals(8, trunk.first().z)
        assertEquals(12, trunk.last().z, "the elevation's trunk goes to z12")
        // A square's map block, then every elevation block under it, before the next square.
        val squares = keys.drop(trunk.size).map { k -> if (k.layer == BlockLayer.MAP) k.x to k.y else (k.x shr 2) to (k.y shr 2) }
        assertEquals(squares.distinct().size, squares.zipWithNext().count { (a, b) -> a != b } + 1)
        for ((_, group) in keys.drop(trunk.size).withIndex().groupBy { squares[it.index] }) {
            val layers = group.map { it.value.layer }
            assertEquals(layers.sorted(), layers)
        }
    }

    @Test
    fun aCellNamesTheBlocksItLiesIn() {
        for (route in listOf(AreaManifest.ROUTE_OSM, AreaManifest.ROUTE_DEM)) for (z in 6..15) {
            val cell = Cells.keyOf("s", route, z, 1321 shr (14 - minOf(z, 14)), 2887 shr (14 - minOf(z, 14)))
            val layer = BlockLayer.entries.single { it.route == route }
            val expected = HashSet<BlockKey>()
            Cells.forEachTile(cell, cell.wholeMask) { x, y -> expected += BlockKey.of(layer, z, x, y)!! }
            val got = CellBlocks.blocksOf(cell)
            assertEquals(expected, got.toSet(), "$cell")
            assertEquals(got.size, got.toSet().size, "$cell")
        }
        assertEquals(4, CellBlocks.blocksOf(Cells.keyOf("s", "dem", 14, 2642, 5774)).size, "four elevation blocks in a z14 cell")
        assertEquals(1, CellBlocks.blocksOf(Cells.keyOf("s", "osm", 14, 2642, 5774)).size)
        assertEquals(emptyList(), CellBlocks.blocksOf(Cells.keyOf("s", "peaks", 12, 660, 1443)))
        assertEquals(emptyList(), CellBlocks.of(CellSet.Builder().add(Cells.keyOf("s", "peaks", 9, 82, 180), 1L).build()))
    }

    @Test
    fun anElevationBlockRanksByWhatItHoldsAndATrunkTileByItsSource() {
        val block = BlockKey(BlockLayer.ELEVATION, 13, 1321, 2887)
        assertEquals(13, CellBlocks.elevationRank(block, 13, 15), "asked deeper, and has no more")
        assertEquals(15, CellBlocks.elevationRank(block, 15, 15))
        assertEquals(13, CellBlocks.elevationRank(block, null, 15), "its first level is not whole")
        assertEquals(15, CellBlocks.elevationRank(BlockKey(BlockLayer.ELEVATION, 12, 660, 1443), 12, 15))
    }

    @Test
    fun theIndexTellsOfATileWithoutItsBytes() {
        val key = BlockKey(BlockLayer.MAP, 11, 330, 721)
        val hash = ByteArray(16) { it.toByte() }
        val tiles = mapOf(
            0 to BlockTile(byteArrayOf(1, 2, 3), MapSchema.OUTDOORS, hash = hash), 1 to BlockTile.NONE,
            2 to BlockTile(byteArrayOf(1, 2, 4), MapSchema.PUBLIC), 3 to BlockTile(byteArrayOf(9), clipped = true),
        )
        val file = BlockFile.encode(BlockContent(key, BlockMeta.of("s/osm"), 5, tiles))
        var read = 0
        val source = ByteRangeSource { offset, length -> read++; file.copyOfRange(offset.toInt(), offset.toInt() + length) }
        val block = BlockFile.open(source, file.size.toLong())
        val opened = read
        val first = block.info(0)!!
        assertEquals(listOf<Any?>(3L, MapSchema.OUTDOORS, true), listOf(first.bytes, first.schema, first.counts))
        assertEquals(Crc32c.of(byteArrayOf(1, 2, 3)), first.crc)
        assertContentEquals(hash, first.hash)
        assertTrue(block.info(2)!!.crc != first.crc, "as long, and other bytes")
        assertEquals(null to true, block.info(1)!!.let { it.bytes to it.counts }, "known not to exist")
        assertEquals(false, block.info(3)!!.counts)
        assertNull(block.info(4))
        assertNull(block.info(400))
        assertEquals(opened, read, "no tile is read for it")
    }

    private fun ask(area: AreaOfInterest = rainier, demTop: Int? = 14, whole: Boolean = true) = CellBlocks.Ask(AreaPins.cover(area), demTop, whole)

    /** Every block a download writes is complete to what is wanted, at the area's edge too. */
    @Test
    fun whatIsWantedIsWhatTheDownloadWalks() {
        val wanted = CellBlocks.wanted(listOf(ask()))
        for ((key, tiles) in CellBlocks.of(WantUnion.wholeCells(cells()))) assertEquals(tiles.depth(key), wanted.depth(key), "$key")
        for ((key, tiles) in CellBlocks.of(WantUnion.wholeCells(cells()))) assertEquals(BlockTiles.whole(key, wanted.depth(key)!!), tiles, "$key")
        assertEquals(CellBlocks.of(WantUnion.wholeCells(cells())).count { !it.key.isTrunk }, BlockLayer.entries.sumOf { wanted.blocks(it) })
        // The deepest of several wins, block by block.
        val shallow = AreaOfInterest(AreaShape.Box(-122.4, 46.75, -121.6, 46.95), 8, 12)
        val both = CellBlocks.wanted(listOf(ask(), ask(shallow, 12)))
        val east = CellBlocks.wanted(listOf(ask(shallow, 12)))
        for (key in (wanted.walk() + east.walk()).map { it.first }) assertEquals(maxOf(wanted.depth(key) ?: -1, east.depth(key) ?: -1), both.depth(key), "$key")
        assertNull(CellBlocks.wanted(listOf(ask(demTop = null))).walk().firstOrNull { it.first.layer == BlockLayer.ELEVATION })
    }

    /**
     * T573a: what a download by whole cells took is all that is asked by block, so an upgrade fetches nothing: over random shapes at the
     * details the app offers (their first zoom is 8).
     */
    @Test
    fun aWholeCellAreaHoldsItsSquares() = RandomAreas.property { r ->
        val area = generateSequence { RandomAreas.area(r) }.first { it.minZoom == 8 }
        val cells = CellBlocks.wanted(listOf(ask(area, area.demTop.takeIf { it >= area.minZoom })))
        for ((key, depth) in Blocks.wanted(listOf(AreaAsk.of(area))).walk()) assertTrue((cells.depth(key) ?: -1) >= depth, "$key to $depth, held to ${cells.depth(key)}: $area")
    }

    /** The depth of every block and trunk tile that the rule before 26 December 2026 asked: a margin of a tile at each layer's own depth. */
    private fun byTheOlderRule(area: AreaOfInterest): Map<BlockKey, Int> {
        val out = HashMap<BlockKey, Int>()
        fun put(layer: BlockLayer, z: Int, tiles: List<Pair<Int, Int>>) {
            for ((x, y) in tiles) for (up in z downTo Blocks.TRUNK_TOP) {
                val key = BlockKey.of(layer, up, x shr (z - up), y shr (z - up))!!
                out[key] = maxOf(out[key] ?: -1, up)
            }
        }
        val ask = AreaAsk.of(area)
        ask.mapDepth?.let { put(BlockLayer.MAP, it, TileCover.of(area, it, 1).tiles()) }
        val dem = ask.elevationDepth ?: return out
        put(BlockLayer.ELEVATION, dem, TileCover.of(area, dem, 1).tiles())
        val z = minOf(dem, BlockLayer.ELEVATION.root)
        val n = z - BlockLayer.MAP.root
        for (k in out.keys.filter { it.layer == BlockLayer.MAP && !it.isTrunk }) {
            put(BlockLayer.ELEVATION, z, if (n < 0) listOf((k.x shr -n) to (k.y shr -n)) else List(1 shl 2 * n) { i -> (k.x shl n) + i % (1 shl n) to (k.y shl n) + (i shr n) })
        }
        return out
    }

    /**
     * T573a: an area saved by an earlier build lacks nothing that is asked now, and what it has beyond that lies in the older cells, by which an
     * update moves its tiles and a Remove names them: it stays while the area stands and goes with it.
     */
    @Test
    fun whatTheOlderMarginBroughtIsEnoughAndLiesInTheCells() {
        var beyond = 0
        RandomAreas.property { r ->
            val area = generateSequence { RandomAreas.area(r) }.first { it.minZoom == 8 }
            val old = byTheOlderRule(area)
            val now = Blocks.wanted(listOf(AreaAsk.of(area)))
            for ((key, depth) in now.walk()) assertTrue((old[key] ?: -1) >= depth, "$key to $depth is asked, saved to ${old[key]}: $area")
            val cells = CellBlocks.wanted(listOf(ask(area, area.demTop.takeIf { it >= area.minZoom })))
            for ((key, depth) in old) assertTrue((cells.depth(key) ?: -1) >= depth, "$key saved to $depth, the cells reach ${cells.depth(key)}: $area")
            beyond += old.count { (key, depth) -> (now.depth(key) ?: -1) < depth }
        }
        assertTrue(beyond > 0)
    }

    /** Near the public source's cap a download takes the tiles its shape reaches alone: a block at the edge is wanted to the levels it has whole. */
    @Test
    fun anExactCutIsWantedToItsWholeLevels() {
        val wanted = CellBlocks.wanted(listOf(ask(whole = false)))
        var shorter = 0
        for ((key, tiles) in CellBlocks.of(cells())) {
            assertEquals(tiles.depth(key), wanted.depth(key), "$key")
            if (!key.isTrunk && tiles.depth(key)!! < 14) shorter++
        }
        assertTrue(shorter > 0)
        assertEquals(CellBlocks.of(WantUnion.wholeCells(cells())).map { it.key }.toSet(), wanted.walk().map { it.first }.filter { it.z >= 8 }.toSet(), "no block a part in whole cells may bring is unwanted")
        assertEquals(WantUnion.wholeCells(cells()).let { WantUnion.vectorTiles(it) }, CellBlocks.mapTiles(AreaPins.cover(rainier), 8))
    }
}
