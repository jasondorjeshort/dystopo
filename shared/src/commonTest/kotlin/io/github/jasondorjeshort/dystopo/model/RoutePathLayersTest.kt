package io.github.jasondorjeshort.dystopo.model

import io.github.jasondorjeshort.dystopo.routing.LayerSpan
import io.github.jasondorjeshort.dystopo.routing.RouteLayer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * T448 (ADR 0073, Navigation on B; ADR 0033): a trip keeps its layer per stretch as path version 3, written only when a leg
 * has layers; a value stored by v0.1.53 (version 2, a drive with the router's time) reads after the change unchanged.
 */
class RoutePathLayersTest {
    /** Eight points east from Paradise toward Ohanapecosh (a public place), as a joined drive's line. */
    private val pts = listOf(
        RoutePoint(46.78578, -121.73552, 1646.2), RoutePoint(46.78201, -121.73101, 1620.5), RoutePoint(46.77512, -121.72203, 1561.0),
        RoutePoint(46.76980, -121.70522, 1480.3), RoutePoint(46.76431, -121.68011, 1402.7), RoutePoint(46.75602, -121.64950, 1330.0),
        RoutePoint(46.74990, -121.61203, 1260.4), RoutePoint(46.74011, -121.57500, 1150.9),
    )

    /** A's two points, a 150 m connector, B over four points, the edge connector and A again. */
    private val spans = listOf(
        LayerSpan(RouteLayer.DETAIL, 0, 1, 0.0), LayerSpan(RouteLayer.CONNECTOR, 1, 2, 0.0), LayerSpan(RouteLayer.ROADS, 2, 5, 0.0),
        LayerSpan(RouteLayer.EDGE, 5, 6, 0.0), LayerSpan(RouteLayer.DETAIL, 6, 7, 0.0),
    )

    @Test
    fun aV0153TripReadsAfterTheChange() {
        // The `path` value v0.1.53 wrote for this drive kept with the router's time 1234 s (RoutePath.planned, version 2).
        val stored = V0153_DRIVE
        assertEquals(RoutePath.VERSION_TIMES, Base64Url.decode(stored)[0].toInt())
        val p = RoutePath.decode(stored)
        assertEquals("drive", p.mode)
        assertEquals(1, p.legs.size)
        assertEquals(1234.0, p.legs[0].timeS)
        assertEquals(pts, p.points)
        assertTrue(p.legs[0].layers.isEmpty(), "no layers: every point detailed")
        assertEquals(RouteLayer.DETAIL, p.legs[0].layerAt(4))
        assertTrue(p.approximateAlongM.isEmpty())
        // Written again by this build it is the same value, byte for byte (an older replica still reads it).
        assertEquals(stored, p.encode())
        assertEquals(stored, RoutePath.planned(pts, "drive", 1234.0).encode())
    }

    @Test
    fun aJoinedDriveKeepsItsLayersAsVersion3() {
        val p = RoutePath.planned(pts, "drive", 1234.0, spans)
        val text = p.encode()
        assertEquals(RoutePath.VERSION_LAYERS, Base64Url.decode(text)[0].toInt())
        val back = RoutePath.decode(text)
        assertEquals(p, back)
        assertEquals(text, back.encode())
        assertEquals(listOf(RouteLayer.DETAIL, RouteLayer.CONNECTOR, RouteLayer.ROADS, RouteLayer.EDGE, RouteLayer.DETAIL), back.legs[0].layers.map { it.layer })
        assertEquals(RouteLayer.ROADS, back.legs[0].layerAt(3))
        assertEquals(RouteLayer.EDGE, back.legs[0].layerAt(5), "a shared point reads as the later span's")
        assertEquals(1234.0, back.legs[0].timeS)
        // One approximate stretch from point 1 to point 6 (connector, roads and edge touch).
        val along = back.approximateAlongM.single()
        val cum = DoubleArray(pts.size).also { c -> for (i in 1 until pts.size) c[i] = c[i - 1] + io.github.jasondorjeshort.dystopo.gpx.TrackStats.distanceM(pts[i - 1].lat, pts[i - 1].lon, pts[i].lat, pts[i].lon) }
        assertEquals(cum[1], along.first, 0.5)
        assertEquals(cum[6], along.second, 0.5)
        // A hike or a route on one map has none, and keeps its old version.
        assertEquals(RoutePath.VERSION, Base64Url.decode(RoutePath.planned(pts, "hike", 0.0).encode())[0].toInt())
    }

    @Test
    fun aStraightLegAndAFixedLegKeepNoLayersAndMultiLegOffsetsAdd() {
        val a = RouteLeg(LegKind.TRAIL, pts.subList(0, 4), 300.0, listOf(PathSpan(RouteLayer.DETAIL, 0, 1), PathSpan(RouteLayer.ROADS, 1, 3)))
        val b = RouteLeg(LegKind.FIXED, pts.subList(3, 8))
        val p = RoutePath("drive", listOf(ViaPoint(pts[0].lat, pts[0].lon), ViaPoint(pts[3].lat, pts[3].lon), ViaPoint(pts[7].lat, pts[7].lon)), listOf(a, b)).quantized()
        val back = RoutePath.decode(p.encode())
        assertEquals(p, back)
        assertTrue(back.legs[1].layers.isEmpty())
        assertEquals(1, back.approximateAlongM.size)
    }

    @Test
    fun anUnknownLayerOrASpanPastTheLegIsRefused() {
        val good = RoutePath.planned(pts, "drive", 1234.0, spans).encode()
        val bytes = Base64Url.decode(good)
        // The first span's key "a" (length 1, then 'a') turned into "z": a newer build's layer.
        val k = (bytes.indices).first { bytes[it].toInt() == 1 && bytes.getOrNull(it + 1)?.toInt() == 'a'.code && it > bytes.size - 40 }
        val bad = bytes.copyOf().also { it[k + 1] = 'z'.code.toByte() }
        assertFailsWith<IllegalArgumentException> { RoutePath.decode(Base64Url.encode(bad)) }
        assertFailsWith<IllegalArgumentException> { PathSpan(RouteLayer.ROADS, 3, 2) }
        val past = RoutePath("drive", listOf(ViaPoint(pts[0].lat, pts[0].lon), ViaPoint(pts[1].lat, pts[1].lon)), listOf(RouteLeg(LegKind.TRAIL, pts.subList(0, 2), null, listOf(PathSpan(RouteLayer.ROADS, 0, 5)))))
        assertFailsWith<IllegalArgumentException> { RoutePath.decode(past.encode()) }
    }

    companion object {
        /** Generated on origin/main at 7ffe6b3f (the v0.1.53 path codec, unchanged since T89) from [pts] as a kept drive. */
        const val V0153_DRIVE = "AgVkcml2ZQKQxpe-A__2-ogJ9983oPnDAQEBCJDGl74D__b6iAmZjBSHzQTYwAWUKMe0CJD7Cvxcn78GyMIUjH7n2Qa40x6geaePCuiuJcxxn7wH2N4t4GzX-Qv4mS2MqwHTCQ"
    }
}
