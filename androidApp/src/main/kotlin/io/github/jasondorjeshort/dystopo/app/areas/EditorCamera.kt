package io.github.jasondorjeshort.dystopo.app.areas

import io.github.jasondorjeshort.dystopo.areas.AreaPoint
import io.github.jasondorjeshort.dystopo.geo.WebMercator
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.log2
import kotlin.math.pow
import kotlin.math.sin

/** T574: the map view on the screen, px, as the editor's camera is worked out for it. */
internal class Pane(val w: Float, val h: Float, val density: Float)

/**
 * T574: a camera looking straight down (the editor's: no tilt), centred on the screen, and where it draws a point. The world is 512 dp
 * wide at z0, as MapLibre's. Pure, tested.
 */
internal class EditorCamera(val lat: Double, val lon: Double, val zoom: Double, val bearing: Double = 0.0) {
    private val b = bearing * PI / 180
    private fun worldPx(pane: Pane) = WORLD_DP * pane.density * 2.0.pow(zoom)

    fun toPx(p: AreaPoint, pane: Pane): Pair<Double, Double> {
        val (x, y) = turned(worldX(p) - (lon + 180) / 360, worldY(p.lat) - worldY(lat), b)
        return pane.w / 2 + x * worldPx(pane) to pane.h / 2 + y * worldPx(pane)
    }

    fun fromPx(x: Double, y: Double, pane: Pane): AreaPoint {
        val (dx, dy) = turned((x - pane.w / 2) / worldPx(pane), (y - pane.h / 2) / worldPx(pane), -b)
        return AreaPoint(WebMercator.yToLat(worldY(lat) + dy, 0), lon + dx * 360)
    }

    /** The corners of [band] (left, top, right, bottom, px) as this camera shows them: left top, left bottom, right bottom, right top. */
    fun corners(band: FloatArray, pane: Pane): List<AreaPoint> {
        val (l, t, r, b) = band.map { it.toDouble() }
        return listOf(l to t, l to b, r to b, r to t).map { (x, y) -> fromPx(x, y, pane) }
    }

    companion object {
        const val WORLD_DP = 512.0
        internal fun worldX(p: AreaPoint) = (p.lon + 180) / 360
        internal fun worldY(lat: Double) = WebMercator.latToY(lat, 0)
        /** World east and south as screen right and down, on a map with the compass direction [b] (radians) at the top. */
        internal fun turned(dx: Double, dy: Double, b: Double) = dx * cos(b) + dy * sin(b) to -dx * sin(b) + dy * cos(b)
    }
}

/**
 * T574: the camera that shows [points] inside [band] (left, top, right, bottom, px), as close as fits but no closer than [maxZoom],
 * the map turned as it is ([bearing]). No wider than the map goes ([minZoom], and the world no shorter than the screen, which MapLibre
 * holds to, as it keeps the world's edge off the screen): there the points may reach out of the band. Pure, tested.
 */
internal fun cameraFor(points: List<AreaPoint>, bearing: Double, pane: Pane, band: FloatArray, minZoom: Double, maxZoom: Double): EditorCamera {
    val b = bearing * PI / 180
    val at = points.map { EditorCamera.turned(EditorCamera.worldX(it), EditorCamera.worldY(it.lat), b) }
    val (x0, x1) = at.minOf { it.first } to at.maxOf { it.first }
    val (y0, y1) = at.minOf { it.second } to at.maxOf { it.second }
    val world = EditorCamera.WORLD_DP * pane.density
    val fits = log2(minOf((band[2] - band[0]) / (x1 - x0).coerceAtLeast(1e-12), (band[3] - band[1]) / (y1 - y0).coerceAtLeast(1e-12)) / world)
    val tall = (if (abs(sin(b)) > abs(cos(b))) pane.w else pane.h).toDouble() // the screen's side along the meridian
    val zoom = fits.coerceAtMost(maxZoom).coerceAtLeast(maxOf(minZoom, log2(tall / world)))
    val px = world * 2.0.pow(zoom)
    val (x, y) = EditorCamera.turned((x0 + x1) / 2 + (pane.w - band[0] - band[2]) / 2 / px, (y0 + y1) / 2 + (pane.h - band[1] - band[3]) / 2 / px, -b)
    val half = (tall / 2 / px).coerceAtMost(0.5)
    return EditorCamera(WebMercator.yToLat(y.coerceIn(half, 1 - half), 0), x * 360 - 180, zoom, bearing)
}

/** T574: what "Download this area" opens with: the polygon, and where the camera goes to show it with its handles (null: it stays). */
internal class Opening(val ring: List<AreaPoint>, val camera: EditorCamera?)

/**
 * T574: the editor's opening on a view: the shape and the camera ([Opening]) for what the user saw, [seen] (its corners: left top,
 * left bottom, right bottom, right top), [band] being where the handles are in reach. The shape is all of it and the camera goes out from
 * [zoom] until it lies in [band]. Where the map goes no further out ([minZoom]), the part of it that lies there; where that leaves next to
 * nothing (a wide view near the south edge), the part of the view in reach now ([inReach]) and the camera stays. Null across the 180th
 * meridian ([viewRing]). Pure, tested.
 */
internal fun opening(seen: List<AreaPoint>, zoom: Double, bearing: Double, pane: Pane, band: FloatArray, minZoom: Double, inReach: () -> List<AreaPoint>): Opening? =
    viewRing(seen)?.let { ring ->
        val c = cameraFor(ring, bearing, pane, band, minZoom, zoom)
        val at = ring.map { c.toPx(it, pane) }
        val held = at.map { (x, y) -> x.coerceIn(band[0].toDouble(), band[2].toDouble()) to y.coerceIn(band[1].toDouble(), band[3].toDouble()) }
        fun span(of: (Pair<Double, Double>) -> Double) = held.maxOf(of) - held.minOf(of)
        when {
            at.zip(held).all { (a, b) -> abs(a.first - b.first) < 1 && abs(a.second - b.second) < 1 } -> Opening(ring, c)
            minOf(span { it.first }, span { it.second }) >= LEAST_DP * pane.density -> viewRing(held.map { (x, y) -> c.fromPx(x, y, pane) })?.let { Opening(it, c) }
            else -> viewRing(inReach())?.let { Opening(it, null) }
        }
    }

/** The least width and height a cut shape is worth moving the camera for: two handles side by side. */
private const val LEAST_DP = 64f

/**
 * T574: the part of the map the user sees, as left, top, right, bottom, px: from edge to edge, between what floats at the top
 * ([topPx] from the top) and the bar at the bottom ([bottomPx] from the bottom); a card open at either end counts up to [TOP_MAX] and
 * [BOTTOM_MAX] of the height. Pure, tested.
 */
internal fun seenBand(pane: Pane, topPx: Float, bottomPx: Float): FloatArray =
    floatArrayOf(0f, topPx.coerceIn(0f, pane.h * TOP_MAX), pane.w, pane.h - bottomPx.coerceIn(0f, pane.h * BOTTOM_MAX))

private const val BOTTOM_MAX = 0.3f
