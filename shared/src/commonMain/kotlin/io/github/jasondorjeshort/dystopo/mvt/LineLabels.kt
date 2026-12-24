package io.github.jasondorjeshort.dystopo.mvt

import io.github.jasondorjeshort.dystopo.search.LayerFilter
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * T601: where a horizontal label sits on a line feature. The public OpenMapTiles-schema tiles give most lakes' names as
 * a centre line in [LAYER] (`water_name`), at z14 too, where the outdoors profile writes a point; the label goes at the
 * middle of that line, once.
 *
 * Each tile carries the line cut to the tile and a buffer one whole tile wide on every side (256 px, planetiler's and
 * OpenMapTiles' `water_name`), so a lake's line sits in up to nine tiles and a long one is cut in each. The middle of a
 * cut piece is another place in every tile, and two tiles can each hold the middle of their own piece. So the point is
 * counted from the line's first vertex, which every tile sees alike:
 * - a line up to two tiles long: its middle. The tile that holds the middle sees the whole line.
 * - a longer line: one tile's width along it from its first vertex. The tile that holds that point sees the line from
 *   its first vertex to at least one tile's width past the point, so it knows the line is that long.
 *
 * Any tile sees either the same point or, where the cut hides it, none (null); the one tile whose square holds the point
 * ([inTile]) draws the label. A tile whose lines are cut at a narrower buffer (one the phone cut from a wider zoom) must
 * have its points made before the cut ([MvtOverzoom] does).
 */
object LineLabels {
    /** The layer whose lines carry a name for a horizontal label. */
    const val LAYER = "water_name"

    /** The label's point for [line], in tile units (it may lie in the buffer), or null where the tile's cut hides it. */
    fun point(line: List<TilePoint>, extent: Int): TilePoint? {
        if (line.size < 2 || isCut(line.first(), extent)) return null
        val length = length(line)
        val whole = 2.0 * extent
        if (length < whole && isCut(line.last(), extent)) return null
        return along(line, minOf(length, whole) / 2)
    }

    /** [point] of a feature's lines: the pieces a cut leaves have one first vertex among them; of several whole lines the longest. */
    fun point(lines: Geometry.Lines, extent: Int): TilePoint? =
        lines.lines.filter { point(it, extent) != null }.maxByOrNull { length(it) }?.let { point(it, extent) }

    /** Whether [p] lies in the tile's own square (half-open, so a point on a shared edge is one tile's). */
    fun inTile(p: TilePoint, extent: Int): Boolean = p.x in 0 until extent && p.y in 0 until extent

    /** [tile] with every line of [LAYER] replaced by its label point where the tile holds it, and dropped where not. */
    fun asPoints(tile: VectorTile): VectorTile {
        if (tile.layer(LAYER)?.features?.any { it.geometry is Geometry.Lines } != true) return tile
        return VectorTile(tile.layers.map { if (it.name == LAYER) asPoints(it) else it })
    }

    /**
     * [asPoints] on a tile's (uncompressed) bytes, for a renderer that cannot place such a label itself (MapLibre); only
     * [LAYER] is decoded. [tile] itself when there is no line to replace, or when its bytes are malformed.
     */
    fun asPoints(tile: ByteArray): ByteArray = try {
        val names = VectorTile.decode(LayerFilter.filter(tile, setOf(LAYER)))
        val made = asPoints(names)
        if (made === names) tile
        else LayerFilter.without(tile, setOf(LAYER)) + VectorTile(made.layers.filter { it.name == LAYER && it.features.isNotEmpty() }).encode()
    } catch (e: IllegalArgumentException) {
        tile
    }

    private fun asPoints(layer: Layer): Layer = Layer(
        layer.name,
        layer.features.mapNotNull { f ->
            val lines = f.geometry as? Geometry.Lines ?: return@mapNotNull f
            point(lines, layer.extent)?.takeIf { inTile(it, layer.extent) }?.let { Feature(f.id, f.properties, Geometry.Points(listOf(it))) }
        },
        layer.extent, layer.version,
    )

    /** Whether a line's end lies on the edge of the buffer: the line was cut there and goes on. */
    private fun isCut(p: TilePoint, extent: Int): Boolean = p.x <= -extent || p.y <= -extent || p.x >= 2 * extent || p.y >= 2 * extent

    private fun length(line: List<TilePoint>): Double {
        var s = 0.0
        for (i in 1 until line.size) s += segment(line, i)
        return s
    }

    private fun segment(line: List<TilePoint>, i: Int): Double =
        hypot((line[i].x - line[i - 1].x).toDouble(), (line[i].y - line[i - 1].y).toDouble())

    /** The point [distance] along [line] from its first vertex, on the tile's grid. */
    private fun along(line: List<TilePoint>, distance: Double): TilePoint {
        var s = 0.0
        for (i in 1 until line.size) {
            val d = segment(line, i)
            if (d > 0 && s + d >= distance) {
                val a = line[i - 1]
                val b = line[i]
                val t = (distance - s) / d
                return TilePoint(a.x + ((b.x - a.x) * t).roundToInt(), a.y + ((b.y - a.y) * t).roundToInt())
            }
            s += d
        }
        return line.last()
    }
}
