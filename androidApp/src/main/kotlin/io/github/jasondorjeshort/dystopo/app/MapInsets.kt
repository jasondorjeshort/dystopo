package io.github.jasondorjeshort.dystopo.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * T57: where Compose overlays cover the top of the map, so camera fits that frame something above a sheet
 * (the catalog outlines, [io.github.jasondorjeshort.dystopo.app.packs.fitAbove]) keep it clear of them and
 * `/packs/catalog` can count catalog labels under them. Pixels in the map view's coordinates (both fill the
 * activity's content area). Written on the main thread.
 */
object MapInsets {
    /** The online indicator column at the top left (status chip, Download this region, credit line); null when hidden. */
    @Volatile var onlineChips: FloatArray? = null
        private set

    fun onlineChipsAt(c: LayoutCoordinates) {
        val b = c.boundsInRoot()
        onlineChips = floatArrayOf(b.left, b.top, b.right, b.bottom)
        if (TopChips.onlineRightPx != b.right) TopChips.onlineRightPx = b.right // T91: the track chips wrap before it
        if (TopChips.onlineBottomPx != b.bottom) TopChips.onlineBottomPx = b.bottom // T115: the scale bar stays below it
    }

    fun onlineChipsHidden() {
        onlineChips = null
        if (TopChips.onlineRightPx != 0f) TopChips.onlineRightPx = 0f
        if (TopChips.onlineBottomPx != 0f) TopChips.onlineBottomPx = 0f
    }

    /** True when ([x], [y]) lies in [r] (`left, top, right, bottom`) grown by [marginPx]. */
    fun inside(r: FloatArray?, x: Float, y: Float, marginPx: Float = 0f): Boolean =
        r != null && x >= r[0] - marginPx && x <= r[2] + marginPx && y >= r[1] - marginPx && y <= r[3] + marginPx

    /**
     * T106 (T93's follow-ups): the top edges, in dp from the window's bottom, of the bottom cards that span the map's
     * width: the trip card (`trips/TripControls.kt`) and the update offer (`update/UpdateOverlay.kt`); 0 while hidden.
     * The recentre button rides above them ([bottomCardsTop]) as it does above the route card and the track panels;
     * it hid under the trip card and shared its corner with the update offer in release builds. Compose state.
     */
    var tripCardTop by mutableStateOf(0.dp)
    var updateCardTop by mutableStateOf(0.dp)
    /** T311: the flight card's top edge (`aircraft/AircraftCard.kt`), 0 while no aircraft is tapped. */
    var aircraftCardTop by mutableStateOf(0.dp)

    /** T106: the highest of those edges (0 when none shows). */
    val bottomCardsTop: Dp get() = maxOf(tripCardTop, updateCardTop, aircraftCardTop)

    /** T106: the distance of [c]'s top edge from the bottom of the window. */
    fun topFromWindowBottom(c: LayoutCoordinates, density: Density): Dp {
        var r = c
        while (true) r = r.parentLayoutCoordinates ?: break
        return with(density) { (r.size.height - c.positionInRoot().y).toDp() }
    }

    /**
     * T122: the lowest bottom edge, in px from the window top, of what floats across the top of the map: the search
     * column, the online indicator, and at the right the track controls, the Routes chip and the navigation card
     * ([TopChips.topRightBottom]); 0 before any of them was measured. Main thread (Compose state).
     */
    fun topChromeBottomPx(density: Float): Int =
        maxOf(TopChips.topRightBottom.value * density, TopChips.searchBottom.value * density, TopChips.onlineBottomPx).toInt()

    fun json(): Map<String, Any?> = linkedMapOf("tripCardTopDp" to tripCardTop.value, "updateCardTopDp" to updateCardTop.value)
}

/**
 * T122: the padding of a camera fit that frames a route or a trip between the chrome at the top of the map and a card at
 * the bottom (pure, `FitPaddingTest`). Px, in MapLibre's order: left, top, right, bottom. The top clears [chromeBottomPx]
 * (the fixed 96 dp of T49 sat under the Routes chip and the open tracks list) and the bottom clears [cardTopPx] (from the
 * bottom of the map), each by [MARGIN_DP]; with no chrome measured yet the top is [TOP_FALLBACK_DP]. When the two leave
 * less than [MIN_FRAME_DP] between them (font scale 2.0, a tall list open) the top gives way first, down to the status
 * bar's [MIN_TOP_DP], then the bottom, so the route is never fitted into a sliver or past the map.
 */
object FitPadding {
    const val SIDE_DP = 40
    const val MARGIN_DP = 16
    const val TOP_FALLBACK_DP = 96
    const val MIN_TOP_DP = 40
    const val MIN_FRAME_DP = 160

    fun of(chromeBottomPx: Int, cardTopPx: Int, mapHeightPx: Int, density: Float): IntArray {
        fun px(dp: Int) = (dp * density).toInt()
        val side = px(SIDE_DP)
        var top = if (chromeBottomPx > 0) chromeBottomPx + px(MARGIN_DP) else px(TOP_FALLBACK_DP)
        var bottom = cardTopPx + px(MARGIN_DP)
        if (mapHeightPx > 0) {
            val frame = px(MIN_FRAME_DP)
            if (mapHeightPx - top - bottom < frame) top = maxOf(px(MIN_TOP_DP), mapHeightPx - bottom - frame)
            if (mapHeightPx - top - bottom < frame) bottom = maxOf(0, mapHeightPx - top - frame)
        }
        return intArrayOf(side, top, side, bottom)
    }
}

/**
 * T265: the one camera fit of the route card, the trip editor and the track card: the whole line between the chrome at the
 * top and a card at the bottom ([FitPadding]), the short way round in longitude ([io.github.jasondorjeshort.dystopo.gpx.TrackDrawing.shortWayBox]),
 * so a line across the antimeridian is framed over the ocean it crosses rather than over the continents it left (T256's
 * follow-up: the view sat over another continent). MapLibre takes a box whose east edge is past 180. The fit's padding
 * is dropped from the camera when it lands (T114), so later moves centre on the screen. Main thread.
 */
object CameraFit {
    /**
     * Fits [points] (lat, lon) above a card whose top is [cardTopDp] from the window's bottom, over [ms]; [onPaddingDropped]
     * runs when the padding is dropped. T422: a line shorter than [MIN_SPAN_M] (one point, a few steps) is framed as a box
     * that long ([minSpanBox]), a street-level view rather than the map's deepest zoom or the zoom it had; [onLanded] runs
     * when the camera lands with what it shows ([landed]). The fit's report (`bounds` west, south, east, north with east
     * past 180 the short way across the seam, `shortWay`, `framed` the box framed, `widened` when it is [MIN_SPAN_M]'s,
     * `paddingPx`, `chromeBottomPx`, `cardTopPx`, `mapHeightPx`, `clearOfChrome`), or null with no map or no point.
     */
    fun fit(
        points: List<Pair<Double, Double>>, cardTopDp: Float, ms: Int, onPaddingDropped: () -> Unit = {},
        onLanded: (Map<String, Any?>) -> Unit = {},
    ): Map<String, Any?>? {
        val app = DystopoApp.instance
        val m = app.map.map ?: return null
        val box = io.github.jasondorjeshort.dystopo.gpx.TrackDrawing.shortWayBox(points) ?: return null
        val (w, s, e, n) = box.toList()
        val framed = minSpanBox(w, s, e, n, MIN_SPAN_M)
        val (fw, fs, fe, fn) = framed
        val d = app.resources.displayMetrics.density
        val chrome = MapInsets.topChromeBottomPx(d)
        val cardPx = (cardTopDp * d).toInt()
        val mapH = app.map.mapView?.height ?: 0
        val pad = FitPadding.of(chrome, cardPx, mapH, d)
        val update = org.maplibre.android.camera.CameraUpdateFactory.newLatLngBounds(org.maplibre.android.geometry.LatLngBounds.from(fn, fe, fs, fw), pad[0], pad[1], pad[2], pad[3])
        m.animateCamera(update, ms, object : org.maplibre.android.maps.MapLibreMap.CancelableCallback {
            override fun onCancel() = done(false)
            override fun onFinish() = done(true)
            private fun done(finished: Boolean) {
                if (dropPadding(m)) onPaddingDropped()
                onLanded(landed(m, w, s, e, n, chrome, cardPx) + ("finished" to finished))
            }
        })
        return linkedMapOf(
            "bounds" to listOf(w, s, e, n), "shortWay" to (e > 180.0), "framed" to framed, "widened" to (framed != listOf(w, s, e, n)),
            "paddingPx" to pad.toList(), "chromeBottomPx" to chrome, "cardTopPx" to cardPx, "mapHeightPx" to mapH, "clearOfChrome" to (pad[1] >= chrome),
        )
    }

    /**
     * T422: where the camera landed after a fit: its `zoom`, the line's box on the screen (`boxPx` left, top, right, bottom),
     * and `inView`: the box lies inside the map, below the chrome at the top and above the card ([chromePx] and [cardPx],
     * within 2 px). Main thread.
     */
    private fun landed(m: org.maplibre.android.maps.MapLibreMap, w: Double, s: Double, e: Double, n: Double, chromePx: Int, cardPx: Int): Map<String, Any?> {
        val v = DystopoApp.instance.map.mapView
        val a = m.projection.toScreenLocation(org.maplibre.android.geometry.LatLng(n, w))
        val b = m.projection.toScreenLocation(org.maplibre.android.geometry.LatLng(s, e))
        val box = listOf(minOf(a.x, b.x), minOf(a.y, b.y), maxOf(a.x, b.x), maxOf(a.y, b.y)).map { Math.round(it).toInt() }
        val width = v?.width ?: 0
        val height = v?.height ?: 0
        val inView = v != null && box[0] >= -2 && box[2] <= width + 2 && box[1] >= chromePx - 2 && box[3] <= height - cardPx + 2
        return linkedMapOf("zoom" to Math.round(m.cameraPosition.zoom * 100) / 100.0, "boxPx" to box, "frameBottomPx" to height - cardPx, "inView" to inView)
    }

    /** T422: the shortest line a fit frames, in metres: one point or a few steps show the street around them. */
    const val MIN_SPAN_M = 400.0

    /** The same view without a fit's padding (MapLibre keeps it on the camera otherwise); true when there was one. */
    fun dropPadding(m: org.maplibre.android.maps.MapLibreMap): Boolean {
        val c = m.cameraPosition
        if (c.padding?.any { it != 0.0 } != true) return false
        val v = DystopoApp.instance.map.mapView ?: return false
        val centre = m.projection.fromScreenLocation(android.graphics.PointF(v.width / 2f, v.height / 2f))
        m.moveCamera(org.maplibre.android.camera.CameraUpdateFactory.newCameraPosition(org.maplibre.android.camera.CameraPosition.Builder(c).target(centre).padding(0.0, 0.0, 0.0, 0.0).build()))
        return true
    }

}

/**
 * T422: the box west, south, east, north (east past 180 the short way round) widened about its centre to at least [minM]
 * metres north to south and east to west, so a fit of one point or a very short line shows a street-level view. Latitudes
 * stay within the map's (85.05). Pure, tested.
 */
internal fun minSpanBox(w: Double, s: Double, e: Double, n: Double, minM: Double): List<Double> {
    val mPerDegLat = 111_320.0
    val midLat = (s + n) / 2
    val minLat = minM / mPerDegLat
    val minLon = minM / (mPerDegLat * maxOf(Math.cos(Math.toRadians(midLat)), 0.01))
    var (s2, n2) = s to n
    if (n - s < minLat) { s2 = midLat - minLat / 2; n2 = midLat + minLat / 2 }
    var (w2, e2) = w to e
    if (e - w < minLon) { val mid = (w + e) / 2; w2 = mid - minLon / 2; e2 = mid + minLon / 2 }
    if (w2 < -180.0) { w2 += 360.0; e2 += 360.0 } // west of the seam: the same box with its east edge past 180
    return listOf(w2, maxOf(s2, -85.05), e2, minOf(n2, 85.05))
}
