package io.github.jasondorjeshort.dystopo.devtool

import io.github.jasondorjeshort.dystopo.mvt.Feature
import io.github.jasondorjeshort.dystopo.mvt.Geometry
import io.github.jasondorjeshort.dystopo.mvt.Layer
import io.github.jasondorjeshort.dystopo.mvt.TilePoint
import io.github.jasondorjeshort.dystopo.mvt.Value
import io.github.jasondorjeshort.dystopo.mvt.VectorTile
import io.github.jasondorjeshort.dystopo.pmtiles.TileIds
import kotlin.math.PI
import kotlin.math.atan
import kotlin.math.sinh
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * T436: the fitness survey's region (the Seattle to Yakima box is the z7 tiles x 20 to 21, y 44 to 45) and its figures on
 * two synthetic tiles: the classes present, B's classes in the graph, interior dead ends apart from those at the region's
 * edge, and the drive across the tile border (lost when one tile's motorway is dropped).
 */
class RoadsSurveyTest {
    private fun line(cls: String, vararg p: Pair<Int, Int>) =
        Feature(null, mapOf("class" to Value.StringValue(cls)), Geometry.Lines(listOf(p.map { TilePoint(it.first, it.second) })))

    private fun tile(vararg f: Feature) = VectorTile(listOf(Layer("transportation", f.toList()))).encode()

    private fun latLon(tx: Int, ty: Int, u: Int, v: Int): Pair<Double, Double> {
        val n = 128.0
        val x = (tx + u / 4096.0) / n
        val y = (ty + v / 4096.0) / n
        return atan(sinh(PI * (1 - 2 * y))) * 180 / PI to x * 360 - 180
    }

    @Test
    fun defaultRegionIsTheDrivesBox() {
        val r = CoarseRoute.REFERENCES.first()
        val region = RoadsSurvey.region(CoarseRoute.box(null, r.fromLat, r.fromLon, r.toLat, r.toLon))
        assertEquals(listOf(20, 21, 44, 45), listOf(region.x0, region.x1, region.y0, region.y1))
        assertEquals(4, region.ids.size)
    }

    @Test
    fun surveyCountsClassesDeadEndsAndTheDrive() {
        val region = RoadsSurvey.region(io.github.jasondorjeshort.dystopo.geo.BoundingBox(-122.5, 47.3, -119.6, 48.6))
        assertEquals(listOf(20, 21, 44, 44), listOf(region.x0, region.x1, region.y0, region.y1))
        val a = tile(line("motorway", 0 to 2048, 4096 to 2048), line("primary", 2048 to 500, 2048 to 3600), line("ferry", 100 to 100, 900 to 100))
        val b = tile(line("motorway", 0 to 2048, 3000 to 2048), line("primary", 1500 to 500, 1500 to 3600))
        val from = latLon(20, 44, 300, 2048)
        val to = latLon(21, 44, 2800, 2048)
        fun survey(bTile: ByteArray) = RoadsSurvey.survey(
            region, mapOf(TileIds.fromZxy(7, 20, 44) to a, TileIds.fromZxy(7, 21, 44) to bTile), "test", "test", from, to,
        )
        val s = survey(b)
        assertEquals(listOf("ferry", "motorway", "primary"), s["classes"])
        val g = s["graph"] as Map<*, *>
        assertEquals(listOf("motorway", "primary"), g["classes"])
        val de = s["deadEnds"] as Map<*, *>
        // The four primary ends and the motorway's end inside the second tile; its west end is on the region's edge.
        assertEquals(5, de["interior"])
        assertEquals(1, de["border"])
        assertEquals(true, (s["drive"] as Map<*, *>)["found"])
        val doctored = survey(tile(line("primary", 1500 to 500, 1500 to 3600)))
        assertEquals(false, (doctored["drive"] as Map<*, *>)["found"])
    }
}
