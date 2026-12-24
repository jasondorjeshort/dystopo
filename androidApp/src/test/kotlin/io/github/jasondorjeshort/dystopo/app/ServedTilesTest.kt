package io.github.jasondorjeshort.dystopo.app

import io.github.jasondorjeshort.dystopo.mvt.Feature
import io.github.jasondorjeshort.dystopo.mvt.Geometry
import io.github.jasondorjeshort.dystopo.mvt.Layer
import io.github.jasondorjeshort.dystopo.mvt.TilePoint
import io.github.jasondorjeshort.dystopo.mvt.Value
import io.github.jasondorjeshort.dystopo.mvt.VectorTile
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** T565b: only a tile in view that another copy answers now is drawn again, and only once ([ServedTiles]). */
class ServedTilesTest {
    private val a = ServedTiles.Tile("osm", 12, 1, 1)
    private val b = ServedTiles.Tile("osm", 12, 2, 1)

    @Test
    fun aTileWhoseCopyChangedIsToldOnce() {
        val s = ServedTiles()
        s.note(a, "map:x")
        s.note(b, "map:x")
        assertEquals(emptyList(), s.stale({ true }) { "map:x" })
        val now = { t: ServedTiles.Tile -> if (t == a) "s/osm" else "map:x" }
        assertEquals(emptyList(), s.stale({ it != a }, now), "out of view")
        assertEquals(listOf(a), s.stale({ true }, now))
        assertEquals(emptyList(), s.stale({ true }, now), "told once; the map asks for it again and it is noted anew")
    }

    @Test
    fun aTileNoLongerHeldStaysDrawn() {
        val s = ServedTiles()
        s.note(b, "s/osm")
        assertEquals(emptyList(), s.stale({ true }) { null })
    }

    @Test
    fun aTileOnlineMadeOrCutIsStaleOnceACopyHoldsIt() {
        val s = ServedTiles(keep = 1)
        s.note(b, null)
        s.note(a, null)
        assertEquals(listOf(a), s.stale({ true }) { "s/osm" }, "the older one is forgotten")
    }

    @Test
    fun anEdgeTilesTagNamesBothCopiesAndBothSizes() {
        val now = ServedTiles.tag("edge:map:m@1+s/osm@7", listOf(500, 90))
        assertEquals(now, ServedTiles.tag("edge:map:m@1+s/osm@7", listOf(500, 90)), "a second ask is answered 304")
        val others = listOf(
            ServedTiles.tag("edge:map:m@2+s/osm@7", listOf(500, 90)), ServedTiles.tag("edge:map:m@1+s/osm@8", listOf(500, 90)),
            ServedTiles.tag("edge:map:m@1+s/osm@7", listOf(501, 90)), ServedTiles.tag("edge:map:m@1+s/osm@7", listOf(500, 91)),
            ServedTiles.tag("edge:map:m@1+s/osm@7", listOf(499, 91)), // one grew as the other shrank
        )
        assertEquals(6, (others + now).toSet().size)
        val s = ServedTiles()
        s.note(a, "edge:map:m@1+s/osm@7")
        assertEquals(listOf(a), s.stale({ true }) { "edge:map:m@1+s/osm@8" }, "the area's tile changed under the map's edge")
    }

    /** T601: MapLibre cannot place a level name on a line, so the phone's answer has the lake's point; a map's own point stays. */
    @Test
    fun aVectorTilesAnswerNamesALakeAtAPoint() {
        fun tile(g: Geometry) = VectorTile(listOf(Layer("water_name", listOf(Feature(3, mapOf("name" to Value.StringValue("Test Lake")), g))))).encode()
        val line = tile(Geometry.Lines(listOf(listOf(TilePoint(1000, 1000), TilePoint(3000, 1000)))))
        val served = VectorTile.decode(ServedTiles.body("osm", 200, line)).layers.single().features.single()
        assertEquals(Geometry.Points(listOf(TilePoint(2000, 1000))), served.geometry)
        assertEquals("Test Lake", served.properties.getValue("name").asText())
        val point = tile(Geometry.Points(listOf(TilePoint(5, 5))))
        assertSame(point, ServedTiles.body("osm", 200, point))
        assertSame(line, ServedTiles.body("contours", 200, line))
        assertSame(line, ServedTiles.body("osm", 404, line))
        val routes = File("..", "androidApp/src/main/kotlin/io/github/jasondorjeshort/dystopo/app/Routes.kt").readText()
        assertTrue("ServedTiles.body(kind, res.status, res.body)" in routes, "the tile route answers with it")
    }
}
