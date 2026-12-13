package io.github.jasondorjeshort.dystopo.routing

import io.github.jasondorjeshort.dystopo.mvt.Feature
import io.github.jasondorjeshort.dystopo.mvt.Geometry
import io.github.jasondorjeshort.dystopo.mvt.Layer
import io.github.jasondorjeshort.dystopo.mvt.TilePoint
import io.github.jasondorjeshort.dystopo.mvt.Value
import io.github.jasondorjeshort.dystopo.mvt.VectorTile
import io.github.jasondorjeshort.dystopo.pmtiles.TileIds
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.round
import kotlin.math.tan
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * T476: road names from the map's label layer ([RoadNames]) on a fixture tile in the OpenMapTiles schema, near the
 * equator (about 111 m per 0.001 degree), in z14 tile (8192, 8191): the `transportation` lines carry no names (as an
 * OpenFreeMap tile's do not), the `transportation_name` lines beside them (5 m off) do. The lookup by point and bearing,
 * the group and tolerance, the numbers as signs read them, the read bound, a lower zoom where z14 is not held, and the
 * directions a drive on the fixture's graph says with and without the lookup.
 */
class RoadNamesTest {
    private val extent = 4096
    private val tx = 8192
    private val ty = 8191

    private fun tileXy(lon: Double, lat: Double, z: Int): Pair<Double, Double> {
        val n = (1 shl z).toDouble()
        val r = lat * PI / 180
        return (lon + 180) / 360 * n to (1 - ln(tan(r) + 1 / cos(r)) / PI) / 2 * n
    }

    private fun s(vararg kv: Pair<String, String>): Map<String, Value> = kv.associate { (k, v) -> k to Value.StringValue(v) }

    private fun layer(name: String, z: Int, x: Int, y: Int, lines: List<Pair<Map<String, Value>, List<Pair<Double, Double>>>>) =
        Layer(name, lines.map { (props, pts) ->
            Feature(null, props, Geometry.Lines(listOf(pts.map { (la, lo) ->
                val (fx, fy) = tileXy(lo, la, z)
                TilePoint(round((fx - x) * extent).toInt(), round((fy - y) * extent).toInt())
            })))
        }, extent)

    /** 5 m in degrees. */
    private val off = 0.000045

    /** Main road west to east along 0.01 N; Cross road south to north along 0.01 E; Loop road splitting off Main road. */
    private val roads = listOf(
        s("class" to "minor") to listOf(0.01 to 0.002, 0.01 to 0.01, 0.01 to 0.018),
        s("class" to "primary") to listOf(0.002 to 0.01, 0.01 to 0.01, 0.018 to 0.01),
    )
    private val labels = listOf(
        s("class" to "minor", "name" to "Stevens Canyon Road") to listOf(0.01 + off to 0.002, 0.01 + off to 0.018),
        s("class" to "primary", "ref" to "12", "network" to "us-highway") to listOf(0.002 to 0.01 + off, 0.018 to 0.01 + off),
        s("class" to "path", "name" to "Wonderland Trail") to listOf(0.0101 to 0.002, 0.0101 to 0.018),
    )

    private fun tile(z: Int = 14, x: Int = tx, y: Int = ty, roadLines: List<Pair<Map<String, Value>, List<Pair<Double, Double>>>> = roads, labelLines: List<Pair<Map<String, Value>, List<Pair<Double, Double>>>> = labels) =
        VectorTile(listOf(layer("transportation", z, x, y, roadLines), layer(RoadNames.LAYER, z, x, y, labelLines))).encode()

    @Test
    fun aNamedLineBesideTheWayNamesItAlongItsBearing() {
        val held = mapOf(TileIds.fromZxy(14, tx, ty) to tile())
        val names = RoadNames({ z, x, y -> held[TileIds.fromZxy(z, x, y)] })
        // On Main road heading east (and west: a line has no direction), at the junction and away from it.
        assertEquals(RoadName("Stevens Canyon Road", null), names.at(0.01, 0.005, 90.0, WayClass.MINOR))
        assertEquals("Stevens Canyon Road", names.at(0.01, 0.01, 270.0, WayClass.MINOR)?.label)
        // Heading north from the junction: Cross road, known by its number only.
        assertEquals(RoadName(null, "US 12"), names.at(0.01, 0.01, 0.0, WayClass.PRIMARY))
        // A path's name is no road's, and a road's no path's: the trail 11 m north of Main road names only a path.
        assertEquals("Wonderland Trail", names.at(0.0101, 0.005, 90.0, WayClass.PATH)?.label)
        // Too far (60 m north of Main road, no line there) or across every line's direction: nothing.
        assertNull(names.at(0.0105, 0.005, 90.0, WayClass.MINOR))
        assertNull(names.at(0.01, 0.005, 45.0, WayClass.MINOR))
        // One tile read for all of them, held.
        assertEquals(1, names.reads)
        assertEquals(1, names.held)
        assertEquals(6, names.lookups)
        assertEquals(4, names.named)
    }

    @Test
    fun numbersReadAsSignsDo() {
        assertEquals("I 90", RoadNames.refOf("90", "us-interstate"))
        assertEquals("US 12", RoadNames.refOf("12", "us-highway"))
        assertEquals("SR 706", RoadNames.refOf("706", "us-state"))
        assertEquals("NF 52", RoadNames.refOf("NF 52", "road"))
        assertEquals("A 40", RoadNames.refOf("A 40", "road"))
        assertEquals("Route 7", RoadNames.refOf("7", null))
        assertEquals(RoadName("Mowich Lake Road", "SR 165"), RoadNames.nameOf(s("name" to "Mowich Lake Road", "ref" to "SR 165;SR 410")))
        assertNull(RoadNames.nameOf(s("class" to "minor")))
        assertEquals(WayClass.MOTORWAY, RoadNames.classOf(s("class" to "motorway_link")))
    }

    @Test
    fun aLowerZoomAnswersWhereZ14IsNotHeldAndReadsAreBounded() {
        // Only z10 is held (the coarse middle of a long drive): its tile names the road, with a wider tolerance.
        val (fx, fy) = tileXy(0.005, 0.01, 10)
        val z10 = TileIds.fromZxy(10, fx.toInt(), fy.toInt())
        val held = mapOf(z10 to tile(10, fx.toInt(), fy.toInt()))
        val names = RoadNames({ z, x, y -> held[TileIds.fromZxy(z, x, y)] })
        assertEquals("Stevens Canyon Road", names.at(0.01, 0.005, 90.0, WayClass.MINOR)?.label)
        assertEquals(5, names.reads) // z14 to z10: four misses, then z10
        // A second lookup in the same tiles reads nothing more.
        assertEquals("Stevens Canyon Road", names.at(0.01, 0.006, 90.0, WayClass.MINOR)?.label)
        assertEquals(5, names.reads)
        // With a bound of two reads the lookup gives up before z10 and says so; the next one reads nothing more.
        val bounded = RoadNames({ z, x, y -> held[TileIds.fromZxy(z, x, y)] }, maxReads = 2)
        assertNull(bounded.at(0.01, 0.005, 90.0, WayClass.MINOR))
        assertEquals(2, bounded.reads)
        assertEquals(1, bounded.overBudget)
        assertNull(bounded.at(0.01, 0.005, 90.0, WayClass.MINOR))
        assertEquals(2, bounded.reads)
        // A tile that is not a vector tile is no answer, not a crash.
        val broken = RoadNames({ _, _, _ -> byteArrayOf(1, 2, 3) }, minZoom = 14)
        assertNull(broken.at(0.01, 0.005, 90.0, WayClass.MINOR))
    }

    private fun drive(
        withNames: Boolean, roadLines: List<Pair<Map<String, Value>, List<Pair<Double, Double>>>> = roads,
        labelLines: List<Pair<Map<String, Value>, List<Pair<Double, Double>>>> = labels, to: Pair<Double, Double> = 0.017 to 0.01,
    ): PlannedRoute {
        val bytes = tile(roadLines = roadLines, labelLines = labelLines)
        val id = TileIds.fromZxy(14, tx, ty)
        val g = RoutingGraphBuilder().build(14, listOf(id), 0.01, "fixture", "fixture-v1") { z, x, y -> if (TileIds.fromZxy(z, x, y) == id) bytes else null }
        // The graph has no names of its own: the OpenMapTiles `transportation` layer carries none.
        assertTrue((0 until g.edgeCount).all { g.name(it) == null })
        val names = if (withNames) RoadNames({ z, x, y -> if (TileIds.fromZxy(z, x, y) == id) bytes else null }) else null
        val r = TileRouter(WholeGraph(g), roadNames = names?.let { n -> { n } }).route(0.01, 0.003, to.first, to.second, TravelMode.DRIVE)
        assertIs<RouteResult.Found>(r, "expected a route, got $r")
        return r.plan
    }

    @Test
    fun aDriveOnTheFixtureSaysTheNames() {
        fun texts(p: PlannedRoute) = p.instructions.map { DirectionsText.of(it, p.mode) }
        assertEquals(listOf("Head east on the road", "Turn left onto the road", "Arrive at the end of the route"), texts(drive(false)))
        val named = drive(true)
        assertEquals(listOf("Head east on Stevens Canyon Road", "Turn left onto US 12", "Arrive at the end of the route"), texts(named))
        assertEquals("US 12", named.instructions[1].name)
    }

    @Test
    fun theSameNameOnBothWaysOfASplitSaysNothing() {
        // Main road splits at 0.01 E: the way ahead and a branch 15 degrees left, both "Stevens Canyon Road" on the label
        // layer (a divided stretch). Unnamed, the split is a fork ("Keep right to stay on the road"); named, nothing.
        val split = listOf(
            s("class" to "minor") to listOf(0.01 to 0.002, 0.01 to 0.01, 0.01 to 0.018),
            s("class" to "minor") to listOf(0.01 to 0.01, 0.0115 to 0.0156, 0.0115 to 0.018),
        )
        val plain = drive(false, split, to = 0.01 to 0.017)
        assertTrue(plain.instructions.any { it.type == Maneuver.KEEP_RIGHT }, plain.instructions.map { DirectionsText.of(it, plain.mode) }.toString())
        val branch = s("class" to "minor", "name" to "Stevens Canyon Road") to listOf(0.01 to 0.01, 0.0115 to 0.0156, 0.0115 to 0.018)
        val named = drive(true, split, labels + branch, 0.01 to 0.017)
        assertEquals(listOf(Maneuver.DEPART, Maneuver.ARRIVE), named.instructions.map { it.type }, named.instructions.map { DirectionsText.of(it, named.mode) }.toString())
    }
}
