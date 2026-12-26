package io.github.jasondorjeshort.dystopo.routing

import io.github.jasondorjeshort.dystopo.mvt.Value
import io.github.jasondorjeshort.dystopo.pmtiles.TileIds
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * T578b (T577's review): a long drive passes far blocks through their overlay cells, and two cells meet at a border by the same
 * rule as the pieces they were made from: a road's two cut ends up to 3 m apart are one road, and a road's end beside a way it
 * never meets is not. The fixture is [BorderJoinFixture]'s two z14 tiles, in two blocks side by side.
 */
class OverlayBorderJoinTest {
    private val f = BorderJoinFixture()
    private val main = f.props("primary", "Main Road")

    /** The two blocks of [tiles], west first, each built apart; [key] begins each fingerprint (a routing piece's "p1-", or a pack's). */
    private fun apart(tiles: Map<Long, ByteArray>, key: String): List<GraphTileArchive> =
        PartitionedGraphBuild.partitions(14, tiles.keys).sortedBy { it.x }.map { p ->
            GraphTileFile.open(PartitionedGraphBuild().partition(14, p.x, p.y, p.ids, "file-${p.x}", "$key${p.x}-${p.y}") { z, x, y -> tiles[TileIds.fromZxy(z, x, y)] }.file)
        }.also { assertEquals(2, it.size) }

    /** Each block as its own tile's piece and as its overlay cell's; [stored]: the cell through a cell file, as the server and devtool keep it. */
    private fun both(archives: List<GraphTileArchive>, stored: Boolean): List<Pair<GraphPiece, GraphPiece>> {
        val net = TiledGraph(archives)
        val made = DriveOverlay()
        val overlay = if (!stored) made else DriveOverlay().also { o ->
            for ((i, a) in archives.withIndex()) o.register(OverlayCellFile.open(assertNotNull(made.warm(a) { x, y -> net.piece(i, x, y) }.file)))
        }
        val x0 = f.x0 shr 3
        val y = f.y0 shr 3
        return listOf(x0, x0 + 1).map { x ->
            val (i, source) = net.sources(x, y).single()
            val base = net.piece(i, x, y)!!
            base to assertNotNull(overlay.piece(x, y, i, source) { base }, "a cell at $x")
        }
    }

    /** The joins a step from one of the two to the other finds, each way: every node of one with a twin in the other. */
    private fun joins(a: GraphPiece, b: GraphPiece): Pair<Int, Int> =
        (0 until a.graph.nodeCount).count { b.twinOf(a, it) >= 0 } to (0 until b.graph.nodeCount).count { a.twinOf(b, it) >= 0 }

    /** [want] joins between the blocks, whichever of the two is a cell; [why] in the message. */
    private fun check(why: String, want: Int, blocks: List<Pair<GraphPiece, GraphPiece>>) {
        val (west, east) = blocks
        assertEquals(want to want, joins(west.first, east.first), "$why: piece to piece")
        assertEquals(want to want, joins(west.second, east.second), "$why: cell to cell")
        assertEquals(want to want, joins(west.first, east.second), "$why: piece to cell")
        assertEquals(want to want, joins(west.second, east.first), "$why: cell to piece")
    }

    private val far = f.rightY + 3

    /** A road of [cls] in the eastern block that ends 0.4 m short of the border, 1.8 m from the western road's cut, and never meets it. */
    private fun deadEnd(west: Map<String, Value>, cls: String) =
        f.pair(west, f.props("primary", "Far Road"), rightY = 3000, extraRight = listOf(f.props(cls, "Side Road") to listOf(1 to 2101, 2900 to 2201)))

    @Test
    fun aRoadsTwoCutEndsTwoToThreeMetresApartJoinBetweenCells() {
        assertTrue(f.gapM(far) in 2.1..2.9, "${f.gapM(far)} m")
        check("one road", 1, both(apart(f.pair(main, main, rightY = far), "p1-"), stored = false))
        check("two roads", 0, both(apart(f.pair(main, f.props("primary", "Other Road"), rightY = far), "p1-"), stored = false))
    }

    @Test
    fun aRoadsEndBesideAWayItNeverMeetsDoesNotJoinBetweenCells() {
        check("a road's end beside a road", 0, both(apart(deadEnd(main, "tertiary"), "p1-"), stored = false))
        // The western way a footway: it is in no cell, so its own piece against the road's cell.
        val tiles = f.pair(f.props("path"), f.props("primary", "Far Road"), rightY = 3000, extraRight = listOf(f.props("tertiary", "Side Road") to listOf(1 to 2101, 2900 to 2201)))
        val net = TiledGraph(apart(tiles, "p1-"))
        val x = f.x0 shr 3
        val y = f.y0 shr 3
        val (i, source) = net.sources(x + 1, y).single()
        val cell = assertNotNull(DriveOverlay().piece(x + 1, y, i, source) { net.piece(i, x + 1, y) })
        assertEquals(0 to 0, joins(net.pieces(x, y).single(), cell), "a road's end beside a footway")
    }

    @Test
    fun cellsStoredForOneMapsGraphMeetAsItsTilesDo() {
        // The server and devtool: one build over both blocks makes the join itself, so the two cells hold one and the same node.
        for ((why, want, tiles) in listOf(
            Triple("one road", 1, f.pair(main, main, rightY = far)),
            Triple("a road's end beside a road", 0, deadEnd(main, "tertiary")),
        )) {
            val file = GraphTileFile.open(GraphTileFile.encode(f.build(RoutingGraphBuilder(), tiles)))
            check("one map, $why", want, both(listOf(file), stored = true))
        }
    }

    @Test
    fun cellsStoredForTwoMapsSideBySideMeetAsTheirTilesDo() {
        // Two maps, clipped each its own way: any two ends within 2 m, and past that a road's own two ends alone.
        check("one road", 1, both(apart(f.pair(main, main, rightY = far), "map-"), stored = true))
        check("two roads", 0, both(apart(f.pair(main, f.props("primary", "Other Road"), rightY = far), "map-"), stored = true))
        check("within 2 m", 1, both(apart(deadEnd(main, "tertiary"), "map-"), stored = true))
    }

    @Test
    fun aCellHoldsNoTileOfItsBlock() {
        // A long drive passes hundreds of blocks: each cell once made, its tile is the tile cache's to keep or drop.
        val net = TiledGraph(apart(f.pair(main, main, extraLeft = listOf(main to listOf(1096 to 2600, 4196 to 2600, 1096 to 2000))), "p1-"))
        val x = f.x0 shr 3
        val y = f.y0 shr 3
        val (i, source) = net.sources(x, y).single()
        var loads = 0
        val cell = assertNotNull(DriveOverlay().piece(x, y, i, source) { loads++; net.piece(i, x, y) })
        assertEquals(1, loads, "to make the cell")
        assertEquals(net.piece(i, x, y)!!.graph.nodeCount, cell.overlay!!.base.graph.nodeCount)
        assertEquals(2, loads, "asked for again when a route goes through the cell")
    }
}
