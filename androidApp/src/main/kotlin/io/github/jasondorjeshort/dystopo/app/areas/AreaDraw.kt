package io.github.jasondorjeshort.dystopo.app.areas

import android.graphics.PointF
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.ViewConfiguration
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import io.github.jasondorjeshort.dystopo.app.DystopoApp
import io.github.jasondorjeshort.dystopo.areas.AreaOfInterest
import io.github.jasondorjeshort.dystopo.areas.AreaPoint
import io.github.jasondorjeshort.dystopo.areas.AreaShape
import io.github.jasondorjeshort.dystopo.areas.PolygonRings
import io.github.jasondorjeshort.dystopo.geo.WebMercator
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.FillLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point
import org.maplibre.geojson.Polygon
import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import io.github.jasondorjeshort.dystopo.app.objectStateOf

/**
 * T142 (ADR 0041 §5, "Draw an area"): the drawing editor. It starts from what the user sees as a four-vertex polygon
 * ([fromView]); a tap on the map adds a vertex (into the edge it lengthens least), a vertex drags, a midpoint handle adds
 * one (tapped or dragged), a long press on a vertex removes it (three stay), and [undo] steps back. The ring is drawn by
 * [PickerLayer] with a handle on every vertex and midpoint, and every change asks [AreaPicker] for the size line again
 * (the phone's own manifest; the server is asked once, at Download).
 *
 * Touches reach [touch] through the map view's one touch listener (`TripOverlay`'s, which asks here first): a touch that
 * starts on a handle is ours (the map does not pan); any other touch goes on to the map, and when it was a single tap
 * (not the first half of a double tap, which zooms) it adds a vertex. Main thread, except [json].
 *
 * T574: the circle of "Download around here" is edited here too ([beginCircle]): one handle on its edge, dragged as a vertex is
 * ([AreaPicker.dragEdge]); a tap elsewhere does nothing and the map pans as ever.
 */
object AreaDraw {
    private val main by lazy { Handler(Looper.getMainLooper()) }

    /** The ring being drawn (open: the first point not repeated); main thread writes. */
    var ring by objectStateOf<List<AreaPoint>>(emptyList())
        private set
    var canUndo by objectStateOf(false)
        private set
    private val history = ArrayList<List<AreaPoint>>()

    /** True while the editor takes touches (the picker is in its Draw mode). */
    @Volatile var active = false
        private set

    @Volatile var taps = 0
        private set
    @Volatile var drags = 0
        private set
    @Volatile var inserts = 0
        private set
    @Volatile var removes = 0
        private set
    @Volatile var undos = 0
        private set
    /** What the last gesture did: `tap`, `drag`, `midpoint`, `remove`, `removeRefused` (three vertices stay), `undo`. */
    @Volatile var lastGesture: String? = null
        private set

    // T575
    /** T575: the corner that the point controls move, an index of [ring]; null: none is chosen. */
    var chosen by objectStateOf<Int?>(null)
        private set
    /** T575: the chosen corner and how far it was stepped so far, "Point 2 of 5, 400 m north"; null: none is chosen. */
    var pointLine by objectStateOf<String?>(null)
        private set

    /** T575: metres north and east that the chosen corner was stepped since it was chosen: each step is another sentence, which TalkBack then speaks. */
    private var moved = 0.0 to 0.0

    /** T575: the corner after the chosen one ([by] 1) or before it (-1), the first at the start. Main thread. */
    fun choose(by: Int) {
        if (ring.isEmpty()) return
        val i = chosen?.let { Math.floorMod(it + by, ring.size) } ?: if (by > 0) 0 else ring.size - 1
        chosen = i
        moved = 0.0 to 0.0
        pointLine = pointText(i, ring.size)
        PickerLayer.drawing(ring, i)
    }

    /** T575: the chosen corner one step to [side], which Undo takes back; false where the map ends there or none is chosen. Main thread. */
    internal fun step(side: PointStep, units: io.github.jasondorjeshort.dystopo.render.ContourUnits): Boolean {
        val i = chosen ?: return false
        val m = stepM(ring, units)
        val next = stepPoint(ring[i], side, m)
        val to = moved.let { (n, e) -> n + side.north * m to e + side.east * m }
        if (next != null) {
            set(ring.toMutableList().also { it[i] = next })
            moved = to
        }
        pointLine = if (next == null) edgeText(pointText(i, ring.size), pointLine) else pointText(i, ring.size) + ", " + movedText(to.first, to.second, units)
        return next != null
    }
    // end T575

    /** Starts drawing [initial] (main thread). */
    fun begin(initial: List<AreaPoint>) {
        require(initial.size >= 3) { "a drawing needs at least three vertices" }
        history.clear()
        canUndo = false
        chosen = null
        pointLine = null
        corners = initial.size
        ring = initial
        active = true
        taps = 0; drags = 0; inserts = 0; removes = 0; undos = 0
        lastGesture = null
        changed()
    }

    /** T574: takes the touches on the circle's handle ([AreaPicker.Mode.Around] holds the circle; main thread). */
    fun beginCircle() {
        end()
        active = true
        taps = 0; drags = 0; inserts = 0; removes = 0; undos = 0
        lastGesture = null
    }

    /** Ends drawing (main thread). */
    fun end() {
        active = false
        main.removeCallbacks(hold)
        pendingTap?.let { main.removeCallbacks(it) }
        pendingTap = null
        grab = null
        history.clear()
        canUndo = false
        chosen = null
        pointLine = null
        ring = emptyList()
    }

    /** Replaces the ring as one step Undo takes back (main thread). */
    fun set(next: List<AreaPoint>) {
        require(next.size >= 3) { "a drawing needs at least three vertices" }
        remember()
        ring = next
        changed()
    }

    fun undo(): Boolean {
        if (history.isEmpty()) return false
        ring = history.removeAt(history.size - 1)
        canUndo = history.isNotEmpty()
        undos++
        lastGesture = "undo"
        changed()
        return true
    }

    private fun remember() {
        history += ring
        if (history.size > MAX_UNDO) history.removeAt(0)
        canUndo = true
    }

    private fun changed() {
        if (ring.size != corners) chosen = null // T575: a corner came or went, and the numbers are others
        corners = ring.size
        moved = 0.0 to 0.0
        pointLine = chosen?.let { pointText(it, ring.size) }
        AreaPicker.drawingChanged()
    }
    private var corners = 0

    /** The drawn area: the ring counter-clockwise (RFC 7946), no buffer, z8 to z15 ([AreaPicker]'s full detail). */
    fun area(ring: List<AreaPoint> = this.ring, name: String? = null): AreaOfInterest =
        AreaOfInterest(AreaShape.Polygon(listOf(counterClockwise(ring))), AreaPicker.MIN_ZOOM, AreaPicker.FULL_MAX_ZOOM, name)

    /**
     * The editor's opening on the view: the polygon is what the user sees between the top controls and the bottom bar ([seenBand]), and
     * the camera goes out until its corners are in reach ([opening]); null when the map is not laid out or the view crosses the 180th
     * meridian ([viewRing]). The map's button asks what the phone holds over the same shape
     * ([io.github.jasondorjeshort.dystopo.app.online.OnlineView.start]). Main thread.
     */
    internal fun fromView(): Opening? {
        val m = DystopoApp.instance.map.map ?: return null
        val pane = pane() ?: return null
        val insets = io.github.jasondorjeshort.dystopo.app.MapInsets
        fun corners(band: FloatArray): List<AreaPoint> {
            val (l, t, r, b) = band
            return listOf(l to t, l to b, r to b, r to t).map { (x, y) -> m.projection.fromScreenLocation(PointF(x, y)).let { AreaPoint(it.latitude, it.longitude) } }
        }
        val seen = seenBand(pane, insets.topChromeBottomPx(pane.density).toFloat(), insets.bottomBarPx(pane.h.toInt()).toFloat())
        val band = reach(pane)
        val c = m.cameraPosition
        return opening(corners(seen), c.zoom, c.bearing, pane, band, io.github.jasondorjeshort.dystopo.app.MapController.MIN_ZOOM) { corners(band) }
    }

    /** The map view's size; null before it is laid out. Main thread. */
    internal fun pane(): Pane? {
        val v = DystopoApp.instance.map.mapView ?: return null
        return if (v.width <= 0 || v.height <= 0) null else Pane(v.width.toFloat(), v.height.toFloat(), v.resources.displayMetrics.density)
    }

    /** Where a handle is in reach on [pane] while the card is up ([viewBand]). Main thread. */
    internal fun reach(pane: Pane): FloatArray =
        viewBand(pane.w, pane.h, io.github.jasondorjeshort.dystopo.app.MapInsets.topChromeBottomPx(pane.density).toFloat(), pane.density)

    /** Every handle of the shape being edited (a polygon's corners, a circle's one) lies in [reach]; null with no handle or no map. Main thread. */
    fun handlesInReach(): Boolean? {
        val m = DystopoApp.instance.map.map ?: return null
        val band = reach(pane() ?: return null)
        val at = (AreaPicker.mode as? AreaPicker.Mode.Around)?.let { listOf(AreaPicker.edgeOf(it)) } ?: ring
        if (at.isEmpty()) return null
        return at.all { p -> m.projection.toScreenLocation(LatLng(p.lat, p.lon)).let { it.x >= band[0] - 2 && it.x <= band[2] + 2 && it.y >= band[1] - 2 && it.y <= band[3] + 2 } }
    }

    // ---- touches ----

    private sealed class Grab {
        data class Vertex(val i: Int) : Grab()
        data class Mid(val i: Int) : Grab()
        /** T574: the circle's handle. */
        object Edge : Grab()
    }

    private var grab: Grab? = null
    /** A handle is being dragged (Compose state: the card keeps the last figure meanwhile, [AreaPicker.fetchLineOf]). */
    var dragging by objectStateOf(false)
        private set
    private var held = false
    private var downX = 0f
    private var downY = 0f
    private var tapCandidate = false
    private var pendingTap: Runnable? = null
    private val hold = Runnable { onHold() }

    /** The map view's touch, asked before the trip editor's; true when the editor took it (the map does not see it). */
    fun touch(ev: MotionEvent): Boolean {
        if (!active) return false
        val app = DystopoApp.instance
        val m = app.map.map ?: return false
        val v = app.map.mapView ?: return false
        val density = v.resources.displayMetrics.density
        val slop = ViewConfiguration.get(v.context).scaledTouchSlop.toFloat()
        val moved = hypot(ev.x - downX, ev.y - downY)
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = ev.x
                downY = ev.y
                dragging = false
                held = false
                pendingTap?.let { // the second tap of a double tap: the map zooms, no vertex
                    main.removeCallbacks(it)
                    pendingTap = null
                    tapCandidate = false
                    return false
                }
                grab = hit(m, ev.x, ev.y, density)
                if (grab != null) {
                    if (grab is Grab.Vertex) main.postDelayed(hold, ViewConfiguration.getLongPressTimeout().toLong())
                    return true
                }
                tapCandidate = ring.isNotEmpty() // T574: a tap beside the circle adds nothing
                return false
            }
            MotionEvent.ACTION_MOVE -> {
                val g = grab ?: run { if (moved > slop) tapCandidate = false; return false }
                if (held) return true
                if (!dragging && moved > slop) {
                    dragging = true
                    main.removeCallbacks(hold)
                    if (g != Grab.Edge) remember()
                    if (g is Grab.Mid) { // a midpoint dragged is a new vertex there
                        ring = insert(ring, g.i + 1, midpoint(ring[g.i], ring[(g.i + 1) % ring.size]))
                        grab = Grab.Vertex(g.i + 1)
                        inserts++
                    }
                }
                if (dragging) {
                    val at = m.projection.fromScreenLocation(PointF(ev.x, ev.y))
                    when (val now = grab) {
                        is Grab.Vertex -> {
                            ring = ring.toMutableList().also { it[now.i] = AreaPoint(at.latitude, at.longitude) }
                            changed()
                        }
                        else -> AreaPicker.dragEdge(AreaPoint(at.latitude, at.longitude)) // T574
                    }
                }
                return true
            }
            MotionEvent.ACTION_UP -> {
                main.removeCallbacks(hold)
                val g = grab
                grab = null
                if (g != null) {
                    when {
                        held -> Unit
                        dragging -> { drags++; lastGesture = "drag"; if (g == Grab.Edge) AreaPicker.edgeDropped() else changed() }
                        g is Grab.Mid -> { // a tap on a midpoint adds the vertex there
                            set(insert(ring, g.i + 1, midpoint(ring[g.i], ring[(g.i + 1) % ring.size])))
                            inserts++
                            lastGesture = "midpoint"
                        }
                    }
                    dragging = false
                    return true
                }
                if (tapCandidate && moved <= slop && ev.eventTime - ev.downTime < ViewConfiguration.getLongPressTimeout()) {
                    val at = m.projection.fromScreenLocation(PointF(ev.x, ev.y))
                    val r = Runnable { pendingTap = null; addVertex(AreaPoint(at.latitude, at.longitude)) }
                    pendingTap = r
                    main.postDelayed(r, ViewConfiguration.getDoubleTapTimeout().toLong())
                }
                tapCandidate = false
                return false
            }
            MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_CANCEL -> {
                main.removeCallbacks(hold)
                tapCandidate = false
                val g = grab
                grab = null
                if (g != null && dragging) { dragging = false; if (g == Grab.Edge) AreaPicker.edgeDropped() else changed() }
                return g != null
            }
        }
        return grab != null
    }

    /** A long press on a vertex: removed, unless three are left. */
    private fun onHold() {
        val g = grab as? Grab.Vertex ?: return
        if (dragging) return
        held = true
        if (ring.size <= 3) { lastGesture = "removeRefused"; return }
        set(ring.filterIndexed { k, _ -> k != g.i })
        removes++
        lastGesture = "remove"
    }

    /** A tap on the map away from the handles: a vertex there, in the edge it lengthens least (in screen pixels). */
    private fun addVertex(p: AreaPoint) {
        if (!active || ring.size < 3) return
        val m = DystopoApp.instance.map.map ?: return
        val s = ring.map { m.projection.toScreenLocation(LatLng(it.lat, it.lon)).let { q -> q.x.toDouble() to q.y.toDouble() } }
        val q = m.projection.toScreenLocation(LatLng(p.lat, p.lon)).let { it.x.toDouble() to it.y.toDouble() }
        set(insert(ring, bestEdge(s, q) + 1, p))
        taps++
        lastGesture = "tap"
    }

    /** The vertex handle (first) or the midpoint handle under ([x], [y]) in screen pixels, within the handles' touch radius. */
    private fun hit(m: MapLibreMap, x: Float, y: Float, density: Float): Grab? {
        val r = ring
        val circle = AreaPicker.mode as? AreaPicker.Mode.Around
        if (r.size < 3 && circle == null) return null
        fun d(p: AreaPoint): Double = m.projection.toScreenLocation(LatLng(p.lat, p.lon)).let { hypot((it.x - x).toDouble(), (it.y - y).toDouble()) }
        if (circle != null) return Grab.Edge.takeIf { d(AreaPicker.edgeOf(circle)) <= VERTEX_TOUCH_DP * density } // T574
        val vertex = r.indices.minByOrNull { d(r[it]) }!!
        if (d(r[vertex]) <= VERTEX_TOUCH_DP * density) return Grab.Vertex(vertex)
        val mids = r.indices.map { midpoint(r[it], r[(it + 1) % r.size]) }
        val mid = mids.indices.minByOrNull { d(mids[it]) }!!
        if (d(mids[mid]) <= MID_TOUCH_DP * density) return Grab.Mid(mid)
        return null
    }

    // ---- scripted gestures (debug routes), through the map view's own touch dispatch ----

    private fun send(v: MapView, t0: Long, action: Int, x: Float, y: Float, t: Long) {
        val e = MotionEvent.obtain(t0, t, action, x, y, 0)
        v.dispatchTouchEvent(e)
        e.recycle()
    }

    private fun screenOf(p: AreaPoint): PointF? {
        val v = DystopoApp.instance.map.mapView ?: return null
        val m = DystopoApp.instance.map.map ?: return null
        val s = m.projection.toScreenLocation(LatLng(p.lat, p.lon))
        return s.takeIf { it.x >= 0 && it.y >= 0 && it.x <= v.width && it.y <= v.height }
    }

    /**
     * Drags vertex [index] (or, with [mid], the midpoint after it) to ([lat], [lon]) as a finger would: down on the
     * handle, [steps] moves, up. False when the handle or the target is off screen. Main thread.
     */
    fun simulateDrag(index: Int, mid: Boolean, lat: Double, lon: Double, steps: Int = 8): Boolean {
        val r = ring
        if (index !in r.indices) return false
        return drag(if (mid) midpoint(r[index], r[(index + 1) % r.size]) else r[index], AreaPoint(lat, lon), steps)
    }

    /** T574: drags the circle's handle to ([lat], [lon]) as [simulateDrag] does a vertex. False when either is off screen or no circle is up. */
    fun simulateEdgeDrag(lat: Double, lon: Double, steps: Int = 8): Boolean {
        val a = AreaPicker.mode as? AreaPicker.Mode.Around ?: return false
        return drag(AreaPicker.edgeOf(a), AreaPoint(lat, lon), steps)
    }

    private fun drag(from: AreaPoint, to: AreaPoint, steps: Int): Boolean {
        val v = DystopoApp.instance.map.mapView ?: return false
        val a = screenOf(from) ?: return false
        val b = screenOf(to) ?: return false
        val t0 = SystemClock.uptimeMillis()
        send(v, t0, MotionEvent.ACTION_DOWN, a.x, a.y, t0)
        for (s in 1..steps) {
            val f = s.toFloat() / steps
            send(v, t0, MotionEvent.ACTION_MOVE, a.x + (b.x - a.x) * f, a.y + (b.y - a.y) * f, t0 + s * 16L)
        }
        send(v, t0, MotionEvent.ACTION_UP, b.x, b.y, t0 + (steps + 1) * 16L)
        return true
    }

    /** A quick tap at ([lat], [lon]) (the vertex lands after the double-tap timeout). False when off screen. Main thread. */
    fun simulateTap(lat: Double, lon: Double): Boolean {
        val v = DystopoApp.instance.map.mapView ?: return false
        val a = screenOf(AreaPoint(lat, lon)) ?: return false
        val t0 = SystemClock.uptimeMillis()
        send(v, t0, MotionEvent.ACTION_DOWN, a.x, a.y, t0)
        send(v, t0, MotionEvent.ACTION_UP, a.x, a.y, t0 + 40)
        return true
    }

    /** The first half of a long press on vertex [index] (the route waits, then calls [simulateRelease]). Main thread. */
    fun simulatePress(index: Int): Long? {
        val v = DystopoApp.instance.map.mapView ?: return null
        val p = ring.getOrNull(index)?.let { screenOf(it) } ?: return null
        val t0 = SystemClock.uptimeMillis()
        send(v, t0, MotionEvent.ACTION_DOWN, p.x, p.y, t0)
        pressAt = p
        return t0
    }

    private var pressAt: PointF? = null

    fun simulateRelease(t0: Long) {
        val v = DystopoApp.instance.map.mapView ?: return
        val p = pressAt ?: return
        send(v, t0, MotionEvent.ACTION_UP, p.x, p.y, SystemClock.uptimeMillis())
        pressAt = null
    }

    fun json(): Map<String, Any?> = linkedMapOf(
        "active" to active, "vertices" to ring.size, "ring" to ring.map { listOf(it.lat, it.lon) }, "canUndo" to canUndo,
        "areaKm2" to ring.takeIf { it.size >= 3 }?.let { Math.round(PolygonRings.areaM2(listOf(it)) / 1e4) / 100.0 },
        "taps" to taps, "drags" to drags, "inserts" to inserts, "removes" to removes, "undos" to undos, "lastGesture" to lastGesture,
        "point" to chosen?.let { it + 1 }, "pointLine" to pointLine, // T575
    )

    /** Touch radius of a vertex handle and of a midpoint handle, in dp. */
    const val VERTEX_TOUCH_DP = 28f
    const val MID_TOUCH_DP = 22f
    private const val MAX_UNDO = 100
}

/**
 * T574: the view's corners [ring] as a polygon that can be downloaded: moved back to the world's own copy when the map was panned
 * around it, cut at the latitudes web tiles reach; null when it still crosses the 180th meridian. [ring] runs counter-clockwise (the
 * screen's left top, left bottom, right bottom, right top): where the projection gave the longitudes past the meridian wrapped
 * (179, -179), the ring would go round the rest of the world, and runs the other way. Pure, tested.
 */
internal fun viewRing(ring: List<AreaPoint>): List<AreaPoint>? {
    val shift = kotlin.math.floor((ring.sumOf { it.lon } / ring.size + 180) / 360) * 360
    return ring.map { AreaPoint(it.lat.coerceIn(-AreaOfInterest.MAX_LAT, AreaOfInterest.MAX_LAT), it.lon - shift) }
        .takeIf { r -> r.all { it.lon >= -180 && it.lon <= 180 } && r.indices.sumOf { i -> r[i].lon * r[(i + 1) % r.size].lat - r[(i + 1) % r.size].lon * r[i].lat } > 0 }
}

/**
 * T574: where the editor's handles are in reach on a map of [w] by [h] px, as left, top, right, bottom: [SIDE_DP] from the side edges
 * (inside them a drag is the system's back gesture), [HANDLE_DP] under what floats at the top ([chromePx], counted to [TOP_MAX] of the
 * height: an open card there gives way) and as far above the picker card at its tallest ([AreaPicker.CARD_SHARE]); at least
 * [BAND_MIN_DP] high, for a window on its side. Pure, tested.
 */
internal fun viewBand(w: Float, h: Float, chromePx: Float, density: Float): FloatArray {
    val side = minOf(SIDE_DP * density, w / 4)
    val bottom = h * (1 - AreaPicker.CARD_SHARE).toFloat() - HANDLE_DP * density
    val top = minOf(chromePx.coerceIn(h * TOP_MIN, h * TOP_MAX) + HANDLE_DP * density, bottom - BAND_MIN_DP * density)
    return floatArrayOf(side, top.coerceAtLeast(0f), w - side, bottom)
}

private const val SIDE_DP = 40f
private const val HANDLE_DP = 16f
private const val BAND_MIN_DP = 96f
private const val TOP_MIN = 0.08f
internal const val TOP_MAX = 0.26f

/** T574: the circle's handle on the sphere [PolygonRings.circle] draws it on: where it is for a radius and a bearing, and back. Pure, tested. */
internal object CircleEdge {
    private const val R = 6371008.8
    private fun rad(d: Double) = d * PI / 180
    private fun deg(r: Double) = r * 180 / PI

    fun point(center: AreaPoint, radiusM: Double, bearingDeg: Double): AreaPoint {
        val d = radiusM / R
        val p1 = rad(center.lat)
        val b = rad(bearingDeg)
        val p2 = asin(sin(p1) * cos(d) + cos(p1) * sin(d) * cos(b))
        val l2 = rad(center.lon) + atan2(sin(b) * sin(d) * cos(p1), cos(d) - sin(p1) * sin(p2))
        return AreaPoint(deg(p2), (deg(l2) + 540) % 360 - 180)
    }

    fun distanceM(center: AreaPoint, p: AreaPoint): Double {
        val dp = sin(rad(p.lat - center.lat) / 2)
        val dl = sin(rad(p.lon - center.lon) / 2)
        return 2 * R * asin(kotlin.math.sqrt(dp * dp + cos(rad(center.lat)) * cos(rad(p.lat)) * dl * dl).coerceAtMost(1.0))
    }

    fun bearingDeg(center: AreaPoint, p: AreaPoint): Double {
        val dl = rad(p.lon - center.lon)
        val p1 = rad(center.lat)
        val p2 = rad(p.lat)
        return (deg(atan2(sin(dl) * cos(p2), cos(p1) * sin(p2) - sin(p1) * cos(p2) * cos(dl))) + 360) % 360
    }
}

// T575
/** T575 (ADR 0031): the four steps of the point controls. */
internal enum class PointStep(val key: String, val label: String, val north: Int, val east: Int) { NORTH("north", "North", 1, 0), SOUTH("south", "South", -1, 0), EAST("east", "East", 0, 1), WEST("west", "West", 0, -1) }

internal const val POINT_PREVIOUS = "Previous point"
internal const val POINT_NEXT = "Next point"
internal const val POINT_STEP = "Step"
internal const val POINT_EDGE = "at the edge of the map"
internal const val POINT_STILL_EDGE = "still at the edge of the map"

/** T575: the line of the corner [point] after a step that the map's edge stopped; never what was [said] last, or TalkBack would be silent. Pure, tested. */
internal fun edgeText(point: String, said: String?): String = "$point, $POINT_EDGE".takeIf { it != said } ?: "$point, $POINT_STILL_EDGE"

internal const val POINT_BACK = "back where it was"

internal fun pointsLine(n: Int): String = "$n points"
internal fun pointText(i: Int, n: Int): String = "Point ${i + 1} of $n"

/** T575: how far one step moves a corner of [ring]: a neat length near a twentieth of its longer side, never under 50 m or 200 ft. Pure, tested. */
internal fun stepM(ring: List<AreaPoint>, units: io.github.jasondorjeshort.dystopo.render.ContourUnits): Double {
    val lat = (ring.maxOf { it.lat } + ring.minOf { it.lat }) / 2
    val h = (ring.maxOf { it.lat } - ring.minOf { it.lat }) * DEGREE_M
    val w = (ring.maxOf { it.lon } - ring.minOf { it.lon }) * DEGREE_M * cos(lat * PI / 180)
    val about = maxOf(w, h, 1.0) / 20
    val steps = if (units == io.github.jasondorjeshort.dystopo.render.ContourUnits.FEET) STEPS_FT.map { it * 0.3048 } + STEPS_MI.map { it * 1609.344 } else STEPS_M
    return steps.minByOrNull { kotlin.math.abs(kotlin.math.ln(it / about)) }!!
}

/** T575: a step in words: "200 m", "2 km", "500 ft", "2 mi". Pure, tested. */
internal fun stepText(m: Double, units: io.github.jasondorjeshort.dystopo.render.ContourUnits): String {
    if (units == io.github.jasondorjeshort.dystopo.render.ContourUnits.FEET) return if (m < 0.5 * 1609.344) "${Math.round(m / 0.3048)} ft" else radiusText(m, units)
    return if (m < 1000) "${Math.round(m)} m" else radiusText(m, units)
}

/**
 * T575: how far a corner was stepped: "400 m north", "1.05 km north, 200 m east", [POINT_BACK]. Two decimals of a kilometre or a mile, so that the
 * smallest step changes it. Pure, tested.
 */
internal fun movedText(northM: Double, eastM: Double, units: io.github.jasondorjeshort.dystopo.render.ContourUnits): String {
    fun far(m: Double): String {
        val feet = units == io.github.jasondorjeshort.dystopo.render.ContourUnits.FEET
        if (if (feet) m < 0.5 * 1609.344 else m < 999.5) return stepText(m, units)
        return String.format(java.util.Locale.US, "%.2f", if (feet) m / 1609.344 else m / 1000).trimEnd('0').trimEnd('.') + if (feet) " mi" else " km"
    }
    fun part(m: Double, plus: PointStep, minus: PointStep) = if (kotlin.math.abs(m) < 0.5) null else "${far(kotlin.math.abs(m))} ${(if (m > 0) plus else minus).label.lowercase()}"
    return listOfNotNull(part(northM, PointStep.NORTH, PointStep.SOUTH), part(eastM, PointStep.EAST, PointStep.WEST)).joinToString(", ").ifEmpty { POINT_BACK }
}

/** T575: [p] moved [m] metres to [side]; null where the map ends before that (its top and bottom, the 180th meridian). Pure, tested. */
internal fun stepPoint(p: AreaPoint, side: PointStep, m: Double): AreaPoint? {
    val lat = p.lat + side.north * m / DEGREE_M
    val lon = p.lon + side.east * m / (DEGREE_M * cos(p.lat * PI / 180))
    return AreaPoint(lat, lon).takeIf { lat in -AreaOfInterest.MAX_LAT..AreaOfInterest.MAX_LAT && lon in -180.0..180.0 }
}

private const val DEGREE_M = 111_195.0
private val STEPS_M = listOf(50.0, 100.0, 200.0, 500.0, 1_000.0, 2_000.0, 5_000.0, 10_000.0, 20_000.0, 50_000.0, 100_000.0, 200_000.0)
private val STEPS_FT = listOf(200.0, 500.0, 1_000.0)
private val STEPS_MI = listOf(0.5, 1.0, 2.0, 5.0, 10.0, 20.0, 50.0, 100.0)
// end T575

/** T142: [ring] with [p] inserted at [index]. Pure, tested. */
internal fun insert(ring: List<AreaPoint>, index: Int, p: AreaPoint): List<AreaPoint> = ring.toMutableList().also { it.add(index.coerceIn(0, ring.size), p) }

/**
 * T142: the edge (from vertex i to i + 1, the last closing the ring) that a new point [q] lengthens least, by
 * |a q| + |q b| - |a b| over the ring's screen positions [s]. Pure, tested.
 */
internal fun bestEdge(s: List<Pair<Double, Double>>, q: Pair<Double, Double>): Int {
    fun d(a: Pair<Double, Double>, b: Pair<Double, Double>) = hypot(a.first - b.first, a.second - b.second)
    return s.indices.minByOrNull { i -> val a = s[i]; val b = s[(i + 1) % s.size]; d(a, q) + d(q, b) - d(a, b) } ?: 0
}

/** T142: the middle of the edge [a]-[b] as the map draws it (straight in Web Mercator). Pure, tested. */
internal fun midpoint(a: AreaPoint, b: AreaPoint): AreaPoint {
    val y = (WebMercator.latToY(a.lat, 0) + WebMercator.latToY(b.lat, 0)) / 2
    return AreaPoint(WebMercator.yToLat(y, 0), (a.lon + b.lon) / 2)
}

/** T142: [ring] counter-clockwise with longitude as x (RFC 7946's outer ring), reversed when it is not. Pure, tested. */
internal fun counterClockwise(ring: List<AreaPoint>): List<AreaPoint> {
    var s = 0.0
    for (i in ring.indices) {
        val a = ring[i]
        val b = ring[(i + 1) % ring.size]
        s += a.lon * b.lat - b.lon * a.lat
    }
    return if (s < 0) ring.reversed() else ring
}

/**
 * T142: what the picker shows on the map: the shape being chosen (the drawing with its vertex and midpoint handles, the
 * circle around a point, a country's parts), filled and outlined, over the areas' own outlines. Survives style reloads.
 */
object PickerLayer {
    private const val SOURCE = "dystopo-picker"
    private const val FILL = "dystopo-picker-fill"
    private const val LINE = "dystopo-picker-line"
    private const val MID = "dystopo-picker-mid"
    private const val VERTEX = "dystopo-picker-vertex"
    private const val HELD = "dystopo-picker-held" // T575
    private const val CHOSEN = "dystopo-picker-chosen"
    private val main by lazy { Handler(Looper.getMainLooper()) }
    private var view: MapView? = null
    private val styleListener = MapView.OnDidFinishLoadingStyleListener { install() }
    @Volatile private var data: FeatureCollection = FeatureCollection.fromFeatures(emptyList())
    @Volatile var features = 0
        private set

    fun bind(mapView: MapView) {
        if (view === mapView) return
        view?.removeOnDidFinishLoadingStyleListener(styleListener)
        view = mapView
        mapView.addOnDidFinishLoadingStyleListener(styleListener)
        install()
    }

    fun clear() = set(emptyList())

    /** T575: the squares under the shape that the area being edited holds and keeps ([heldRows]). They stay while the shape is drawn anew. */
    fun held(rows: List<IntArray>) {
        squares = rows.map { (z, y, x0, x1) ->
            val (w, e) = WebMercator.xToLon(x0.toDouble(), z) to WebMercator.xToLon(x1 + 1.0, z)
            val (n, s) = WebMercator.yToLat(y.toDouble(), z) to WebMercator.yToLat(y + 1.0, z)
            Feature.fromGeometry(Polygon.fromLngLats(listOf(listOf(w to s, e to s, e to n, w to n, w to s).map { (lon, lat) -> Point.fromLngLat(lon, lat) }))).apply { addStringProperty("kind", "held") }
        }
        set(shape)
    }

    private var squares: List<Feature> = emptyList()
    private var shape: List<Feature> = emptyList()

    /** The drawing: its ring filled and outlined, a handle on every vertex and a smaller one on every edge's middle. T575: [chosen]: the corner the point controls move, filled. */
    fun drawing(ring: List<AreaPoint>, chosen: Int? = null) {
        if (ring.size < 3) return clear()
        val closed = (ring + ring.first()).map { Point.fromLngLat(it.lon, it.lat) }
        val fs = arrayListOf(
            Feature.fromGeometry(Polygon.fromLngLats(listOf(closed))).apply { addStringProperty("kind", "shape") },
            Feature.fromGeometry(LineString.fromLngLats(closed)).apply { addStringProperty("kind", "edge") },
        )
        for (i in ring.indices) {
            val m = midpoint(ring[i], ring[(i + 1) % ring.size])
            fs += Feature.fromGeometry(Point.fromLngLat(m.lon, m.lat)).apply { addStringProperty("kind", "mid"); addNumberProperty("index", i) }
        }
        for ((i, p) in ring.withIndex()) fs += Feature.fromGeometry(Point.fromLngLat(p.lon, p.lat)).apply { addStringProperty("kind", "vertex"); addNumberProperty("index", i) }
        chosen?.let { ring.getOrNull(it) }?.let { p -> fs += Feature.fromGeometry(Point.fromLngLat(p.lon, p.lat)).apply { addStringProperty("kind", "chosen") } }
        set(fs)
    }

    /** An area's shape: a polygon's parts with their holes, a disc as a circle with its centre. */
    fun area(area: AreaOfInterest) = set(shapeOf(area))

    /** T574: the circle [area] with its one handle at [edge], drawn as a polygon's corner is. */
    fun circle(area: AreaOfInterest, edge: AreaPoint) =
        set(shapeOf(area) + Feature.fromGeometry(Point.fromLngLat(edge.lon, edge.lat)).apply { addStringProperty("kind", "vertex"); addNumberProperty("index", 0) })

    private fun shapeOf(area: AreaOfInterest): List<Feature> {
        val fs = ArrayList<Feature>()
        val rings: List<List<AreaPoint>> = when (val s = area.shape) {
            is AreaShape.Polygon -> s.rings
            is AreaShape.Corridor -> if (s.points.size == 1) listOf(PolygonRings.circle(s.points[0], s.bufferM, 72)) else emptyList()
            is AreaShape.Box -> listOf(listOf(AreaPoint(s.south, s.west), AreaPoint(s.south, s.east), AreaPoint(s.north, s.east), AreaPoint(s.north, s.west)))
        }
        for ((outer, holes) in polygonParts(rings)) {
            val pts = (listOf(outer) + holes).map { r -> (r + r.first()).map { Point.fromLngLat(it.lon, it.lat) } }
            fs += Feature.fromGeometry(Polygon.fromLngLats(pts)).apply { addStringProperty("kind", "shape") }
            for (p in pts) fs += Feature.fromGeometry(LineString.fromLngLats(p)).apply { addStringProperty("kind", "edge") }
        }
        (area.shape as? AreaShape.Corridor)?.points?.singleOrNull()?.let { c ->
            fs += Feature.fromGeometry(Point.fromLngLat(c.lon, c.lat)).apply { addStringProperty("kind", "mid") }
        }
        return fs
    }

    private fun set(fs: List<Feature>) {
        shape = fs
        data = FeatureCollection.fromFeatures(squares + fs)
        features = fs.size
        main.post { apply() }
    }

    private fun install() {
        val v = view ?: return
        v.getMapAsync { map -> map.getStyle { style -> addTo(style) } }
    }

    private fun addTo(style: Style) {
        if (style.getSource(SOURCE) == null) {
            style.addSource(GeoJsonSource(SOURCE, data))
            val kind = Expression.get("kind")
            fun isKind(k: String) = Expression.eq(kind, Expression.literal(k))
            val look = DetailOutline.look(DetailOutline.Level.DRAFT, io.github.jasondorjeshort.dystopo.app.AppSettings.mapOptions.night) // T366: the key's "Area being drawn"
            val COLOR = look.colour
            val held = DetailOutline.held(io.github.jasondorjeshort.dystopo.app.AppSettings.mapOptions.night) // T575
            style.addLayer(FillLayer(HELD, SOURCE).withFilter(isKind("held")).withProperties(PropertyFactory.fillColor(held.colour), PropertyFactory.fillOpacity(held.fill), PropertyFactory.fillAntialias(false)))
            style.addLayer(FillLayer(FILL, SOURCE).withFilter(isKind("shape")).withProperties(PropertyFactory.fillColor(COLOR), PropertyFactory.fillOpacity(look.fill)))
            style.addLayer(LineLayer(LINE, SOURCE).withFilter(isKind("edge")).withProperties(PropertyFactory.lineColor(COLOR), PropertyFactory.lineWidth(look.width)))
            style.addLayer(
                CircleLayer(MID, SOURCE).withFilter(isKind("mid")).withProperties(
                    PropertyFactory.circleRadius(6f), PropertyFactory.circleColor(COLOR), PropertyFactory.circleOpacity(0.7f),
                    PropertyFactory.circleStrokeColor("#ffffff"), PropertyFactory.circleStrokeWidth(1.5f),
                ),
            )
            style.addLayer(
                CircleLayer(VERTEX, SOURCE).withFilter(isKind("vertex")).withProperties(
                    PropertyFactory.circleRadius(9f), PropertyFactory.circleColor("#ffffff"),
                    PropertyFactory.circleStrokeColor(COLOR), PropertyFactory.circleStrokeWidth(3f),
                ),
            )
            style.addLayer( // T575
                CircleLayer(CHOSEN, SOURCE).withFilter(isKind("chosen")).withProperties(
                    PropertyFactory.circleRadius(10f), PropertyFactory.circleColor(COLOR),
                    PropertyFactory.circleStrokeColor("#ffffff"), PropertyFactory.circleStrokeWidth(3f),
                ),
            )
        }
        apply()
    }

    private fun apply() {
        val v = view ?: return
        v.getMapAsync { map ->
            val style = map.style ?: return@getMapAsync
            if (!style.isFullyLoaded) return@getMapAsync
            (style.getSource(SOURCE) as? GeoJsonSource)?.setGeoJson(data)
        }
    }
}
