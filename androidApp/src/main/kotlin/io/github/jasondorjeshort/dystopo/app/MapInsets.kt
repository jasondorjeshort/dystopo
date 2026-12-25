package io.github.jasondorjeshort.dystopo.app

import androidx.compose.runtime.getValue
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
    var tripCardTop by objectStateOf(0.dp)
    var updateCardTop by objectStateOf(0.dp)
    /** T311: the flight card's top edge (`aircraft/AircraftCard.kt`), 0 while no aircraft is tapped. */
    var aircraftCardTop by objectStateOf(0.dp)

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

    /**
     * T574: how far up from the bottom of a map [mapH] px high the bar at its bottom reaches, px: the readout strip and the scale bar as
     * the layout last placed them, a card across the bottom ([bottomCardsTop]), and at least the system's navigation bar. Main thread.
     */
    fun bottomBarPx(mapH: Int): Int {
        val v = DystopoApp.instance.map.mapView ?: return 0
        val ids = io.github.jasondorjeshort.dystopo.ui.OverlayIds
        val bars = listOf(ids.STRIP, ids.SCALE_BAR).mapNotNull { MapLayout.controls.lastRectOf(ids.NAMES[it] ?: it) }
            .filter { it[3] > it[1] && it[1] > mapH / 2f }.maxOfOrNull { mapH - it[1] } ?: 0f
        val system = androidx.core.view.ViewCompat.getRootWindowInsets(v)?.getInsets(androidx.core.view.WindowInsetsCompat.Type.navigationBars())?.bottom ?: 0
        return maxOf(bars.toInt(), (bottomCardsTop.value * v.resources.displayMetrics.density).toInt(), system)
    }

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

    /**
     * T485: the map area the overlays leave free between the chrome at the top ([chromeBottomPx], px from the window's top)
     * and a card ([cardTopPx], px from the bottom), each cleared by [MARGIN_DP]: its height in px, negative when they meet.
     */
    fun freeBandPx(chromeBottomPx: Int, cardTopPx: Int, mapHeightPx: Int, density: Float): Int =
        mapHeightPx - cardTopPx - maxOf(chromeBottomPx, 0) - 2 * (MARGIN_DP * density).toInt()

    /**
     * T485 (the idea of 2026-12-10, item 4): the route card's Fit folds an expanded card to its compact form first when the
     * band the expanded card leaves free ([freeBandPx]) is under [MIN_FRAME_DP]: [of] would otherwise let the top give way and
     * frame the route under the chips (font scale 2.0, the expanded card at about 70 % of the height, an end under the search
     * box). A compact card, or a band tall enough, is fitted as it is. Pure, `FitPaddingTest`.
     */
    fun foldCardFirst(cardCompact: Boolean, chromeBottomPx: Int, cardTopPx: Int, mapHeightPx: Int, density: Float): Boolean =
        !cardCompact && mapHeightPx > 0 && freeBandPx(chromeBottomPx, cardTopPx, mapHeightPx, density) < (MIN_FRAME_DP * density).toInt()

    /**
     * T422: [pad] (left, top, right, bottom) widened on the left past the [controls] (rectangles, px) in the left half that
     * reach into its frame, and on the right past those in the right half, each by [MARGIN_DP]: both sides when the frame
     * stays [MIN_FRAME_DP] wide, else the side whose controls reach further in, else neither. Pure, tested.
     */
    fun clearSides(pad: IntArray, controls: List<FloatArray>, mapWidthPx: Int, mapHeightPx: Int, density: Float): IntArray {
        if (mapWidthPx <= 0) return pad
        fun px(dp: Int) = (dp * density).toInt()
        val top = pad[1].toFloat()
        val bottom = (mapHeightPx - pad[3]).toFloat()
        val inFrame = controls.filter { it[3] > top && it[1] < bottom && it[2] > it[0] }
        val mid = mapWidthPx / 2f
        val left = inFrame.filter { (it[0] + it[2]) / 2 < mid }.maxOfOrNull { it[2] }?.let { maxOf(pad[0], it.toInt() + px(MARGIN_DP)) }
        val right = inFrame.filter { (it[0] + it[2]) / 2 >= mid }.minOfOrNull { it[0] }?.let { maxOf(pad[2], mapWidthPx - it.toInt() + px(MARGIN_DP)) }
        fun wide(l: Int, r: Int) = mapWidthPx - l - r >= px(MIN_FRAME_DP)
        val l = left ?: pad[0]
        val r = right ?: pad[2]
        return when {
            wide(l, r) -> intArrayOf(l, pad[1], r, pad[3])
            left != null && right != null && (left - pad[0] >= right - pad[2]) && wide(l, pad[2]) -> intArrayOf(l, pad[1], pad[2], pad[3])
            right != null && wide(pad[0], r) -> intArrayOf(pad[0], pad[1], r, pad[3])
            left != null && wide(l, pad[2]) -> intArrayOf(l, pad[1], pad[2], pad[3])
            else -> pad
        }
    }

    /**
     * T422: the padding that frames a line beside the chrome rather than under it, for a window wider than tall where the
     * band between the chrome and the card is too short: from [statusBarPx] down to the card ([cardTopPx] from the bottom),
     * between the right edge of the chrome on the left half ([chromePx], rectangles left, top, right, bottom) and the left
     * edge of the chrome on the right half, each cleared by [MARGIN_DP]. Null when the window is taller than wide or the
     * frame left would be under [MIN_FRAME_DP] wide or under [MIN_TOP_DP] tall. Pure, tested.
     */
    fun beside(chromePx: List<FloatArray>, mapWidthPx: Int, mapHeightPx: Int, statusBarPx: Int, cardTopPx: Int, density: Float): IntArray? {
        if (mapWidthPx <= mapHeightPx || mapWidthPx <= 0) return null
        fun px(dp: Int) = (dp * density).toInt()
        val real = chromePx.filter { it[2] > it[0] && it[3] > it[1] }
        val mid = mapWidthPx / 2f
        val left = real.filter { (it[0] + it[2]) / 2 < mid }.maxOfOrNull { it[2] }?.toInt() ?: 0
        val right = real.filter { (it[0] + it[2]) / 2 >= mid }.minOfOrNull { it[0] }?.toInt() ?: mapWidthPx
        val pad = intArrayOf(maxOf(left + px(MARGIN_DP), px(SIDE_DP)), statusBarPx + px(MARGIN_DP), maxOf(mapWidthPx - right + px(MARGIN_DP), px(SIDE_DP)), cardTopPx + px(MARGIN_DP))
        if (mapWidthPx - pad[0] - pad[2] < px(MIN_FRAME_DP) || mapHeightPx - pad[1] - pad[3] < px(MIN_TOP_DP)) return null
        return pad
    }

    /**
     * T541: [pad] (left, top, right, bottom) clear of the navigation or free-tracking card ([cardPx], a rectangle, px),
     * which in a window wider than tall stands at one side rather than across the top (`nav/NavCardSide.kt`), so the top's
     * chrome does not count it: where the card reaches into the frame, the side it stands at is padded past it by
     * [MARGIN_DP]. The other side is padded past the [chromePx] (rectangles, px) that reaches into the frame there, as far as
     * [MIN_FRAME_DP] of width allows: the chips give way before the card. With no room even at [SIDE_DP] there, [pad] as it
     * is. Upright (the card is in the top's chrome) or with no card, [pad] as it is. Pure, `FitPaddingTest`.
     */
    fun clearCard(pad: IntArray, cardPx: FloatArray?, chromePx: List<FloatArray>, mapWidthPx: Int, mapHeightPx: Int, density: Float): IntArray {
        val c = cardPx?.takeIf { it[2] > it[0] && it[3] > it[1] } ?: return pad
        if (mapWidthPx <= mapHeightPx || mapWidthPx <= 0) return pad
        fun px(dp: Int) = (dp * density).toInt()
        fun inBand(r: FloatArray) = r[1] < mapHeightPx - pad[3] && r[3] > pad[1]
        if (c[0] >= mapWidthPx - pad[2] || c[2] <= pad[0] || !inBand(c)) return pad
        val mid = mapWidthPx / 2f
        val atLeft = (c[0] + c[2]) / 2 < mid
        val cardSide = if (atLeft) maxOf(pad[0], c[2].toInt() + px(MARGIN_DP)) else maxOf(pad[2], mapWidthPx - c[0].toInt() + px(MARGIN_DP))
        val room = mapWidthPx - cardSide - px(MIN_FRAME_DP)
        if (room < px(SIDE_DP)) return pad
        val across = chromePx.filter { it[2] > it[0] && inBand(it) && ((it[0] + it[2]) / 2 >= mid) == atLeft }
            .maxOfOrNull { (if (atLeft) mapWidthPx - it[0] else it[2]).toInt() + px(MARGIN_DP) } ?: 0
        val other = minOf(maxOf(if (atLeft) pad[2] else pad[0], across), room)
        return if (atLeft) intArrayOf(cardSide, pad[1], other, pad[3]) else intArrayOf(other, pad[1], cardSide, pad[3])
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
     * `paddingPx`, `chromeBottomPx`, `cardTopPx`, `mapHeightPx`, `clearOfChrome`; T541: `navCardPx`, the navigation or
     * free-tracking card, null while hidden), or null with no map or no point.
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
        val mapH = app.map.mapView?.height ?: 0
        // T422: the controls riding above the card (the readout strip, the scale bar, the position buttons) are cleared too,
        // unless that leaves less than FitPadding's smallest frame below the chrome (a tall card: the trip editor's); the line
        // then passes behind them rather than under the chrome at the top.
        val controls = bottomControlsPx(mapH, chrome)
        val controlsTopPx = controls.minOfOrNull { it[1] }?.toInt()
        val cardOnlyPx = (cardTopDp * d).toInt()
        val withControlsPx = maxOf(cardOnlyPx, if (controlsTopPx != null) mapH - controlsTopPx else 0)
        val roomPx = mapH - withControlsPx - chrome - 2 * (FitPadding.MARGIN_DP * d).toInt()
        val cardPx = if (roomPx >= (FitPadding.MIN_FRAME_DP * d).toInt()) withControlsPx else cardOnlyPx
        val mapW = app.map.mapView?.width ?: 0
        // T422: when the line must pass the controls rather than sit above them, it is kept beside them where the frame
        // stays wide enough (a tall readout strip at font scale 2.0 on the left, the position buttons on the right).
        val vertical = FitPadding.of(chrome, cardPx, mapH, d).let { v -> if (cardPx == withControlsPx) v else FitPadding.clearSides(v, controls, mapW, mapH, d) }
        // T422: a phone on its side, where the band between the chrome and the card is too short: the line framed between
        // the chrome's left and right columns instead, from under the status bar ([FitPadding.beside]).
        val beside = if (roomPx < (FitPadding.MIN_FRAME_DP * d).toInt()) FitPadding.beside(chromeRectsPx(), mapW, mapH, statusBarPx(), cardPx, d) else null
        val navCard = navCardPx()
        val pad = FitPadding.clearCard(beside ?: vertical, navCard, chromeRectsPx(), mapW, mapH, d) // T541: beside the card, on its side
        val update = org.maplibre.android.camera.CameraUpdateFactory.newLatLngBounds(org.maplibre.android.geometry.LatLngBounds.from(fn, fe, fs, fw), pad[0], pad[1], pad[2], pad[3])
        m.animateCamera(update, ms, object : org.maplibre.android.maps.MapLibreMap.CancelableCallback {
            override fun onCancel() = done(false)
            override fun onFinish() = done(true)
            private fun done(finished: Boolean) {
                if (dropPadding(m)) onPaddingDropped()
                onLanded(landed(m, w, s, e, n, pad, (FitPadding.MARGIN_DP * d).toInt(), listOf(points.first(), points.last())) + ("finished" to finished))
            }
        })
        return linkedMapOf(
            "bounds" to listOf(w, s, e, n), "shortWay" to (e > 180.0), "framed" to framed, "widened" to (framed != listOf(w, s, e, n)),
            "paddingPx" to pad.toList(), "beside" to (beside != null), "chromeBottomPx" to chrome, "cardTopPx" to cardPx, "controlsTopPx" to controlsTopPx,
            "mapHeightPx" to mapH, "clearOfChrome" to (beside != null || pad[1] >= chrome),
            "navCardPx" to navCard?.map { Math.round(it) }, // T541
        )
    }

    /**
     * T422: where the camera landed after a fit: its `zoom`, the line's box on the screen (`boxPx` left, top, right, bottom),
     * `framePx` (the fit's frame: the map inside its padding [pad], widened by the [marginPx] the padding adds) and `inView`:
     * the box lies inside that frame (within 2 px), so clear of the chrome and the card. T485: `endsPx`, the line's first
     * and last points ([ends]) on the screen as landed (x, y each), which `route-fit` reads against the drawn elements. Main thread.
     */
    private fun landed(m: org.maplibre.android.maps.MapLibreMap, w: Double, s: Double, e: Double, n: Double, pad: IntArray, marginPx: Int, ends: List<Pair<Double, Double>> = emptyList()): Map<String, Any?> {
        val v = DystopoApp.instance.map.mapView
        val a = m.projection.toScreenLocation(org.maplibre.android.geometry.LatLng(n, w))
        val b = m.projection.toScreenLocation(org.maplibre.android.geometry.LatLng(s, e))
        val box = listOf(minOf(a.x, b.x), minOf(a.y, b.y), maxOf(a.x, b.x), maxOf(a.y, b.y)).map { Math.round(it).toInt() }
        val width = v?.width ?: 0
        val height = v?.height ?: 0
        val frame = listOf(pad[0] - marginPx, pad[1] - marginPx, width - pad[2] + marginPx, height - pad[3] + marginPx)
        val inView = v != null && box[0] >= frame[0] - 2 && box[1] >= frame[1] - 2 && box[2] <= frame[2] + 2 && box[3] <= frame[3] + 2
        val endsPx = ends.map { (lat, lon) -> m.projection.toScreenLocation(org.maplibre.android.geometry.LatLng(lat, lon)).let { listOf(Math.round(it.x), Math.round(it.y)) } }
        return linkedMapOf("zoom" to Math.round(m.cameraPosition.zoom * 100) / 100.0, "boxPx" to box, "framePx" to frame, "inView" to inView, "endsPx" to endsPx)
    }

    /** T422: the status bar's height over the map, px (0 before the window's insets are known). */
    private fun statusBarPx(): Int {
        val v = DystopoApp.instance.map.mapView ?: return 0
        return androidx.core.view.ViewCompat.getRootWindowInsets(v)?.getInsets(androidx.core.view.WindowInsetsCompat.Type.statusBars())?.top ?: 0
    }

    /** T541: the navigation or free-tracking card as the layout last placed it, px; null while hidden. */
    private fun navCardPx(): FloatArray? {
        val ids = io.github.jasondorjeshort.dystopo.ui.OverlayIds
        return MapLayout.controls.lastRectOf(ids.NAMES[ids.NAV_CARD] ?: ids.NAV_CARD)
    }

    /** T422: the chrome at the top as the layout last placed it (Search, the settings row, the online and track columns, the Routes chip), px. */
    private fun chromeRectsPx(): List<FloatArray> {
        val ids = io.github.jasondorjeshort.dystopo.ui.OverlayIds
        return listOf(ids.SEARCH, ids.SETTINGS_ROW, ids.ONLINE, ids.TRACK_BAR, ids.ROUTES, ids.ACTIVITY, ids.FLIGHTS, ids.NAV_CARD)
            .mapNotNull { MapLayout.controls.lastRectOf(ids.NAMES[it] ?: it) }
    }

    /**
     * T422: the controls that ride above the bottom cards (the readout strip, the scale bar, the position, orientation and
     * lock buttons) as the layout last placed them, px from the map's top left, among those below the chrome at the top
     * ([chromePx]) and the map's top quarter.
     */
    private fun bottomControlsPx(mapH: Int, chromePx: Int): List<FloatArray> {
        if (mapH <= 0) return emptyList()
        val o = io.github.jasondorjeshort.dystopo.ui.OverlayIds
        return listOf(o.STRIP, o.SCALE_BAR, o.POSITION, o.ORIENTATION, o.LOCK)
            .mapNotNull { MapLayout.controls.lastRectOf(o.NAMES[it] ?: it) }
            .filter { r -> r[2] > r[0] && r[3] > r[1] && r[1] >= chromePx && r[1] > mapH / 4f }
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
