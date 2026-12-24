package io.github.jasondorjeshort.dystopo.routing

import io.github.jasondorjeshort.dystopo.geo.WebMercator
import io.github.jasondorjeshort.dystopo.model.RoutePoint
import io.github.jasondorjeshort.dystopo.mvt.Feature
import io.github.jasondorjeshort.dystopo.mvt.Geometry
import io.github.jasondorjeshort.dystopo.mvt.Layer
import io.github.jasondorjeshort.dystopo.mvt.Polygon
import io.github.jasondorjeshort.dystopo.mvt.TilePoint
import io.github.jasondorjeshort.dystopo.mvt.Value
import io.github.jasondorjeshort.dystopo.mvt.VectorTile
import kotlin.math.abs
import kotlin.math.floor
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * T179: water along a route over synthetic z14 tiles near Paradise (a public place). The route runs east along the
 * middle row of a tile; streams cross it north to south at known columns (a tile unit is about 0.41 m here).
 */
class WaterAlongTest {
    private val z = 14
    private val tx = floor(WebMercator.lonToX(-121.74, z)).toInt()
    private val ty = floor(WebMercator.latToY(46.79, z)).toInt()

    private fun lon(u: Double, dx: Int = 0) = WebMercator.xToLon(tx + dx + u / 4096, z)
    private fun lat(v: Double) = WebMercator.yToLat(ty + v / 4096, z)
    private fun route(from: Double = 100.0, to: Double = 4000.0, dxTo: Int = 0) =
        listOf(RoutePoint(lat(2048.0), lon(from)), RoutePoint(lat(2048.0), lon(to, dxTo)))

    private fun s(v: String) = Value.StringValue(v)
    private fun vline(x: Int, props: Map<String, Value>) = Feature(null, props, Geometry.Lines(listOf(listOf(TilePoint(x, 0), TilePoint(x, 4096)))))

    private fun tiles(vararg layers: Layer, dx: Int = 0): Map<Pair<Int, Int>, ByteArray> = mapOf((tx + dx to ty) to VectorTile(layers.toList()).encode())
    private fun source(map: Map<Pair<Int, Int>, ByteArray>) = WaterTiles { zz, x, y -> if (zz == z) map[x to y] else null }

    private val waterway = Layer(
        "waterway",
        listOf(
            vline(800, mapOf("class" to s("river"), "name" to s("Test River"))),
            vline(1600, mapOf("class" to s("stream"), "intermittent" to Value.IntValue(1))),
            vline(3000, mapOf("class" to s("stream"), "name" to s("Test Creek"))),
            vline(3600, mapOf("class" to s("stream"), "name" to s("Dry Fork"), "intermittent" to Value.IntValue(1))),
        ),
    )
    private val drainage = Layer(
        "drainage",
        listOf(
            vline(2300, mapOf("class" to s("likely_dry"), "catchment_km2" to Value.DoubleValue(0.3))), // a gully
            vline(2600, mapOf("class" to s("likely_dry"), "catchment_km2" to Value.DoubleValue(0.05))), // under channel size
            vline(3050, mapOf("class" to s("seasonal"), "catchment_km2" to Value.DoubleValue(1.2))), // 20 m from Test Creek
            vline(3640, mapOf("class" to s("likely_running"), "catchment_km2" to Value.DoubleValue(8.0))), // 16 m from Dry Fork
        ),
    )
    private val bridge = Layer(
        "transportation",
        listOf(Feature(null, mapOf("class" to s("path"), "brunnel" to s("bridge")), Geometry.Lines(listOf(listOf(TilePoint(780, 2048), TilePoint(820, 2048)))))),
    )
    private val poi = Layer(
        "outdoor_poi",
        listOf(
            Feature(null, mapOf("class" to s("spring"), "name" to s("Near Spring")), Geometry.Points(listOf(TilePoint(1200, 2048 + 120)))), // ~49 m off
            Feature(null, mapOf("class" to s("spring")), Geometry.Points(listOf(TilePoint(1300, 2048 + 800)))), // ~330 m off
            Feature(null, mapOf("class" to s("hut")), Geometry.Points(listOf(TilePoint(1400, 2048)))),
        ),
    )
    private val lake = Layer(
        "water",
        listOf(
            Feature(
                null, mapOf("class" to s("lake")),
                Geometry.Polygons(listOf(Polygon(listOf(TilePoint(1900, 2048 - 147), TilePoint(2100, 2048 - 147), TilePoint(2100, 2048 - 600), TilePoint(1900, 2048 - 600))))),
            ),
        ),
    )
    private val lakeName = Layer("water_name", listOf(Feature(null, mapOf("class" to s("lake"), "name" to s("Test Lake")), Geometry.Points(listOf(TilePoint(2000, 2048 - 400))))))

    @Test
    fun classesARiverAnIntermittentStreamAGullyAndMergedCrossings() {
        val r = WaterAlong.find(route(), source(tiles(waterway, drainage, bridge, poi, lake, lakeName)), z)
        val streams = r.items.filter { it.kind == WaterKind.STREAM }
        assertEquals(5, streams.size, r.items.joinToString("\n"))

        val river = streams[0]
        assertEquals("Test River", river.name)
        assertEquals(WaterClass.LIKELY_FLOWING, river.waterClass)
        assertEquals(WaterBasis.MAPPED, river.basis)
        assertTrue(river.bridge, "the path crosses the river on a mapped bridge")
        assertFalse(river.merged)
        assertNull(river.catchmentKm2)

        val seasonal = streams[1]
        assertEquals(WaterClass.MAY_RUN_DRY, seasonal.waterClass)
        assertEquals(WaterBasis.MAPPED, seasonal.basis)
        assertTrue(seasonal.intermittent)
        assertFalse(seasonal.bridge)

        val gully = streams[2]
        assertEquals(WaterClass.USUALLY_DRY, gully.waterClass)
        assertEquals("Gully, usually dry", gully.label)
        assertEquals(WaterBasis.TERRAIN, gully.basis)
        assertEquals(0.3, gully.catchmentKm2)
        assertNull(gully.name)

        // Mapped without the intermittent tag, 1.2 km² from the terrain: the terrain's class stands (the map does not raise it).
        val creek = streams[3]
        assertEquals("Test Creek", creek.name)
        assertTrue(creek.merged)
        assertEquals(1.2, creek.catchmentKm2)
        assertEquals(WaterClass.MAY_RUN_DRY, creek.waterClass)
        assertEquals(WaterBasis.TERRAIN, creek.basis)

        // Mapped intermittent over an 8 km² catchment: the tag caps it at "may run dry".
        val fork = streams[4]
        assertEquals("Dry Fork", fork.name)
        assertTrue(fork.merged)
        assertEquals(8.0, fork.catchmentKm2)
        assertEquals(WaterClass.MAY_RUN_DRY, fork.waterClass)
        assertEquals(WaterBasis.MAPPED, fork.basis)

        assertEquals(1, r.stats.droppedDrainage, "the 0.05 km² line is under channel size")
        assertEquals(2, r.stats.mergedDrainage)
        assertTrue(r.stats.drainageLayer)

        val spring = r.items.single { it.kind == WaterKind.SPRING }
        assertEquals("Near Spring", spring.name)
        assertEquals("Mapped spring", spring.label)
        assertTrue(abs(spring.offsetM - 49.0) < 3, "offset ${spring.offsetM}")
        val lakeItem = r.items.single { it.kind == WaterKind.LAKE }
        assertEquals("Test Lake", lakeItem.name)
        assertTrue(abs(lakeItem.offsetM - 60.0) < 3, "offset ${lakeItem.offsetM}")

        // Route order, and alongM matches the column (the route starts at column 100).
        assertEquals(r.items.sortedBy { it.alongM }, r.items)
        val m = river.alongM / (800 - 100)
        assertTrue(abs(gully.alongM - m * (2300 - 100)) < 1.0)
        assertTrue(r.items.none { it.label.contains("reliable", true) || it.label.contains("safe", true) })
    }

    /** T601: public tiles name a lake by a line; the lake takes the name at its middle. */
    @Test
    fun aLakeNamedByALineKeepsItsName() {
        val line = Layer(
            "water_name",
            listOf(Feature(null, mapOf("class" to s("lake"), "name" to s("Line Lake")), Geometry.Lines(listOf(listOf(TilePoint(1950, 2048 - 200), TilePoint(2050, 2048 - 550)))))),
        )
        val r = WaterAlong.find(route(), source(tiles(lake, line)), z)
        assertEquals("Line Lake", r.items.single { it.kind == WaterKind.LAKE }.name)
    }

    @Test
    fun withoutTheDrainageLayerOnlyMappedWaterIsListed() {
        val r = WaterAlong.find(route(), source(tiles(waterway, poi)), z)
        assertFalse(r.stats.drainageLayer)
        assertEquals(4, r.items.count { it.kind == WaterKind.STREAM })
        assertTrue(r.items.filter { it.kind == WaterKind.STREAM }.all { it.basis == WaterBasis.MAPPED && !it.merged })
        assertEquals(WaterClass.LIKELY_FLOWING, r.items.single { it.name == "Test Creek" }.waterClass)
    }

    @Test
    fun aSeparateDrainageSourceIsReadAndNoneMeansNone() {
        val water = source(tiles(waterway))
        val dem = source(tiles(drainage))
        val both = WaterAlong.find(route(), water, z, drainage = dem)
        assertEquals(2, both.stats.mergedDrainage)
        val none = WaterAlong.find(route(), source(tiles(waterway, drainage)), z, drainage = null)
        assertEquals(0, none.stats.drainageCrossings)
    }

    @Test
    fun aLineInTheBufferOfTheNextTileIsCountedOnce() {
        // A stream 40 units west of the next tile's left edge, drawn in both tiles (the right tile holds it as buffer).
        val inLeft = Layer("waterway", listOf(vline(4056, mapOf("class" to s("stream")))))
        val inRight = Layer("waterway", listOf(vline(-40, mapOf("class" to s("stream")))))
        val map = tiles(inLeft) + tiles(inRight, dx = 1)
        val r = WaterAlong.find(route(from = 3000.0, to = 1000.0, dxTo = 1), source(map), z)
        assertEquals(2, r.stats.tiles)
        assertEquals(1, r.items.size, r.items.joinToString())
    }

    @Test
    fun aStreamBesideTheTrailIsOneCrossing() {
        // A stream zigzagging across the route three times within 20 m.
        val zig = Layer(
            "waterway",
            listOf(Feature(null, mapOf("class" to s("stream"), "name" to s("Zig")), Geometry.Lines(listOf(listOf(
                TilePoint(1000, 1900), TilePoint(1010, 2200), TilePoint(1030, 1900), TilePoint(1050, 2200),
            ))))),
        )
        val r = WaterAlong.find(route(), source(tiles(zig)), z)
        assertEquals(1, r.items.size, r.items.joinToString())
    }

    @Test
    fun theThresholdsClassACatchment() {
        assertNull(WaterAlong.classOf(0.09))
        assertEquals(WaterClass.USUALLY_DRY, WaterAlong.classOf(0.1))
        assertEquals(WaterClass.MAY_RUN_DRY, WaterAlong.classOf(0.5))
        assertEquals(WaterClass.MAY_RUN_DRY, WaterAlong.classOf(1.99))
        assertEquals(WaterClass.LIKELY_FLOWING, WaterAlong.classOf(2.0))
        assertEquals(WaterClass.MAY_RUN_DRY, WaterAlong.mappedClassOf("ditch", false))
        assertEquals(WaterClass.LIKELY_FLOWING, WaterAlong.mappedClassOf("stream", false))
    }

    // ---- T567: over what a phone holds: tiles of several zooms, and ground nobody holds ----

    /** The z14 tile's features as the z12 or z13 tile over it has them. */
    private fun wider(up: Int, layer: Layer): Layer {
        val n = 1 shl up
        fun p(q: TilePoint) = TilePoint(((tx % n) * 4096 + q.x) / n, ((ty % n) * 4096 + q.y) / n)
        return Layer(layer.name, layer.features.map { f ->
            Feature(f.id, f.properties, when (val g = f.geometry) {
                is Geometry.Lines -> Geometry.Lines(g.lines.map { l -> l.map(::p) })
                is Geometry.Points -> Geometry.Points(g.points.map(::p))
                is Geometry.Polygons -> Geometry.Polygons(g.polygons.map { q -> Polygon(q.exterior.map(::p), q.interiors.map { r -> r.map(::p) }) })
                else -> g
            })
        })
    }

    private fun held(up: Int, vararg layers: Layer) = WaterTile(z - up, tx shr up, ty shr up, VectorTile(layers.map { if (up == 0) it else wider(up, it) }).encode())
    private fun names(r: WaterAlongResult) = r.items.mapNotNull { it.name }

    @Test
    fun eachStretchIsReadAtTheZoomItsCopyHas() {
        val whole = WaterAlong.find(route(), source(tiles(waterway, poi, lake)), z)
        for (up in 0..2) {
            val r = WaterAlong.findHeld(route(), { _, x, y -> if (x == tx && y == ty) held(up, waterway, poi, lake) else null }, z)
            assertEquals(whole.items.map { it.kind to it.name }, r.items.map { it.kind to it.name }, "z${z - up}")
            for ((a, b) in whole.items.zip(r.items)) assertTrue(abs(a.alongM - b.alongM) < 3, "z${z - up}: ${a.alongM} and ${b.alongM}")
            assertEquals(z - up, r.stats.zoom)
            assertEquals(if (up < 2) emptyList() else listOf(0.0 to lengthM(route())), r.unread.map { (a, b) -> a to b }, "z12 of public tiles has no streams: found there is found, nothing there is no answer")
        }
    }

    @Test
    fun aWiderTileAnswersOnlyWhereNoFinerOneDoes() {
        // The z13 tile over both halves has every stream; the finer copy of the first half has one, and that is what is there.
        val x0 = tx - tx % 2
        val from = RoutePoint(lat(2048.0), WebMercator.xToLon(x0 + 100 / 4096.0, z))
        val to = RoutePoint(lat(2048.0), WebMercator.xToLon(x0 + 1 + 4000 / 4096.0, z))
        fun at(x: Double, name: String) = Feature(null, mapOf("class" to s("stream"), "name" to s(name)), Geometry.Lines(listOf(listOf(TilePoint(x.toInt(), 0), TilePoint(x.toInt(), 4096)))))
        val coarse = VectorTile(listOf(Layer("waterway", listOf(at(500.0, "Old West Creek"), at(3000.0, "East Creek"))))).encode()
        val fine = VectorTile(listOf(Layer("waterway", listOf(at(2000.0, "West Creek"))))).encode()
        val r = WaterAlong.findHeld(listOf(from, to), { _, x, y -> if (x == x0) WaterTile(z, x, y, fine) else WaterTile(z - 1, x shr 1, y shr 1, coarse) }, z)
        assertEquals(listOf("West Creek", "East Creek"), names(r))
        assertEquals(emptyList(), r.unread)
    }

    @Test
    fun groundNobodyHoldsIsNotDry() {
        val far = route(to = 4000.0, dxTo = 1) // over two tiles
        val length = lengthM(far)
        val r = WaterAlong.findHeld(far, { _, x, y -> if (x == tx && y == ty) held(0, waterway) else null }, z)
        val (a, b) = r.unread.single()
        assertTrue(abs(a - length / 2) < 60 && abs(b - length) < 0.01, "$a to $b of $length")
        assertEquals(listOf(0.0 to length), WaterAlong.findHeld(far, { _, _, _ -> null }, z).unread)
        // Held and empty is an answer; a tile that cannot be read is none; a map's box cuts its tile.
        assertEquals(emptyList(), WaterAlong.findHeld(far, { zz, x, y -> WaterTile(zz, x, y, null) }, z).unread)
        assertEquals(listOf(0.0 to length), WaterAlong.findHeld(far, { zz, x, y -> WaterTile(zz, x, y, byteArrayOf(0x1a, 0x7f)) }, z).unread)
        val cut = lon(2048.0)
        val c = WaterAlong.findHeld(route(), { zz, x, y -> WaterTile(zz, x, y, null) { _, at -> at < cut } }, z).unread.single()
        assertTrue(abs(c.first - lengthM(route()) / 2) < 40, "$c")
    }

    /** The public tiles' drinking water is a tap (`poi`, z14); their other points are none. */
    @Test
    fun thePublicTilesTapsAreRead() {
        val public = Layer("poi", listOf(
            Feature(null, mapOf("class" to s("drinking_water"), "subclass" to s("drinking_water"), "name" to s("Test Tap")), Geometry.Points(listOf(TilePoint(1200, 2048 + 120)))),
            Feature(null, mapOf("class" to s("shelter"), "name" to s("Test Shelter")), Geometry.Points(listOf(TilePoint(1400, 2048)))),
        ))
        val item = WaterAlong.find(route(), source(tiles(public)), z).items.single()
        assertEquals(WaterKind.TAP to "Test Tap", item.kind to item.name)
        val bytes = tiles(public)
        fun near(x: Double) = PlaceName.nearest({ zz, x0, y0 -> if (zz == z) bytes[x0 to y0] else null }, lat(2048.0 + 120), lon(x))
        assertEquals("Test Tap", near(1200.0)?.name)
        assertNull(near(3000.0))
    }

    private fun lengthM(r: List<RoutePoint>) = io.github.jasondorjeshort.dystopo.gpx.TrackStats.distanceM(r[0].lat, r[0].lon, r[1].lat, r[1].lon)
}
