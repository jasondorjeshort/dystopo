package io.github.jasondorjeshort.dystopo.app.routing

import android.os.Handler
import android.os.Looper
import io.github.jasondorjeshort.dystopo.model.RoutePoint
import io.github.jasondorjeshort.dystopo.routing.LayerSpan
import io.github.jasondorjeshort.dystopo.routing.RouteLayer
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point

/**
 * Draws the planned route in T31's track overlay style (a white casing under a 4 px line, round caps
 * and joins, green start and red end dots with white rings), in orange so a route and a recorded track
 * shown together stay apart; a start point picked before the end shows as the green dot alone.
 * Survives style reloads like [io.github.jasondorjeshort.dystopo.app.tracking.TrackOverlay], and
 * forwards long-presses on the map to [onLongPress]. [show] can be called from any thread. T187: the water along the
 * route ([RouteWater]) as markers above the line, one symbol per kind ([WaterMarkers]), once it is computed; none with
 * the `waterAlongRoute` setting off.
 *
 * T448 (ADR 0073, What the user sees): a route across the major-roads layer is drawn by layer ([RouteOverlay.styleOf]): its
 * detailed ends solid; the major roads (B) and the short connectors onto them **dashed** (the line is a coarse map's: the road
 * is there, its line approximate); a map-edge connector and the straight fallback **dotted** (no road is known there at all:
 * a straight line stands in for one), so the two kinds of approximate stretch read apart. The white casing runs under all.
 */
class RouteOverlay {
    private val main = Handler(Looper.getMainLooper())
    private var view: MapView? = null
    private var pressMap: MapLibreMap? = null
    private val styleListener = MapView.OnDidFinishLoadingStyleListener { install() }
    private val longPress = MapLibreMap.OnMapLongClickListener { p -> onLongPress?.invoke(p.latitude, p.longitude); true }

    /** Called on the main thread with a long-pressed point. */
    @Volatile var onLongPress: ((Double, Double) -> Unit)? = null

    @Volatile private var data: FeatureCollection = FeatureCollection.fromFeatures(emptyList())
    @Volatile var features = 0
        private set
    @Volatile var installedOnStyle = false
        private set

    /** T448: line features per style (`solid`, `dashed`, `dotted`) of the route shown (`GET /route` `ui.overlayStyles`). */
    @Volatile var styles: Map<String, Int> = emptyMap()
        private set

    /** T187: the water markers of the route shown, and that route's points (a late result for an older route is dropped). */
    val water = WaterMarkers("dystopo-route")
    @Volatile private var shownPoints: List<RoutePoint>? = null

    fun bind(mapView: MapView) {
        if (view === mapView) return
        unbind()
        view = mapView
        mapView.addOnDidFinishLoadingStyleListener(styleListener)
        mapView.getMapAsync { map ->
            if (view !== mapView) return@getMapAsync
            map.addOnMapLongClickListener(longPress)
            pressMap = map
        }
        install()
    }

    fun unbind() {
        view?.removeOnDidFinishLoadingStyleListener(styleListener)
        pressMap?.removeOnMapLongClickListener(longPress)
        pressMap = null
        view = null
        installedOnStyle = false
    }

    /**
     * Shows [points] (the route) with start and end dots, or only a start dot at [start] while the end is not chosen. T448:
     * [layers] (a joined route's, [io.github.jasondorjeshort.dystopo.routing.PlannedRoute.layers]) draw its stretches by layer.
     */
    fun show(points: List<RoutePoint>?, start: LatLng?, end: LatLng?, layers: List<LayerSpan> = emptyList()) {
        val fs = ArrayList<Feature>()
        val counts = HashMap<String, Int>()
        if (points != null && points.size >= 2) {
            for ((style, run) in runsOf(points, layers)) {
                // T256: one feature per piece, cut where the line crosses longitude 180, so it never spans the whole map.
                for (piece in io.github.jasondorjeshort.dystopo.geo.Geodesic.splitPieces(run) { it.lon }) {
                    fs += Feature.fromGeometry(LineString.fromLngLats(piece.map { Point.fromLngLat(it.lon, it.lat) })).apply {
                        addStringProperty("kind", "route"); addStringProperty("style", style)
                    }
                    counts[style] = (counts[style] ?: 0) + 1
                }
            }
        }
        styles = counts
        val s = points?.firstOrNull()?.let { LatLng(it.lat, it.lon) } ?: start
        val e = points?.lastOrNull()?.let { LatLng(it.lat, it.lon) } ?: end
        s?.let { fs += marker(it, "start") }
        if (points != null || end != null) e?.let { fs += marker(it, "end") }
        data = FeatureCollection.fromFeatures(fs)
        features = fs.size
        shownPoints = points?.takeIf { it.size >= 2 }
        refreshWater()
        main.post { apply() }
    }

    /** T187: the markers for the route shown, from [RouteWater] (none with the setting off); any thread. */
    fun refreshWater() {
        val pts = shownPoints
        water.set(null)
        main.post { apply() }
        if (pts == null) return
        RouteWater.async(pts) { r ->
            if (shownPoints !== pts || !io.github.jasondorjeshort.dystopo.app.AppSettings.waterAlongRoute) return@async
            water.set(r.items)
            main.post { apply() }
        }
    }

    private fun marker(p: LatLng, kind: String) =
        Feature.fromGeometry(Point.fromLngLat(p.longitude, p.latitude)).apply { addStringProperty("kind", kind) }

    private fun install() {
        val v = view ?: return
        v.getMapAsync { map -> map.getStyle { style -> addTo(style) } }
    }

    private fun addTo(style: Style) {
        if (style.getSource(SOURCE) == null) {
            style.addSource(GeoJsonSource(SOURCE, data))
            val isLine = Expression.eq(Expression.get("kind"), Expression.literal("route"))
            val isPoint = Expression.neq(Expression.get("kind"), Expression.literal("route"))
            style.addLayer(
                LineLayer(CASING, SOURCE).withFilter(isLine).withProperties(
                    PropertyFactory.lineColor("#ffffff"), PropertyFactory.lineWidth(7f), PropertyFactory.lineOpacity(0.9f),
                    PropertyFactory.lineCap(Property.LINE_CAP_ROUND), PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
                ),
            )
            // T448: the detailed stretches solid; B and its connectors dashed; edge connectors and the straight fallback dotted.
            fun styled(s: String) = Expression.all(isLine, Expression.eq(Expression.get("style"), Expression.literal(s)))
            style.addLayer(
                LineLayer(LINE, SOURCE).withFilter(Expression.all(isLine, Expression.neq(Expression.get("style"), Expression.literal(DASHED)), Expression.neq(Expression.get("style"), Expression.literal(DOTTED)))).withProperties(
                    PropertyFactory.lineColor(COLOR), PropertyFactory.lineWidth(4f),
                    PropertyFactory.lineCap(Property.LINE_CAP_ROUND), PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
                ),
            )
            style.addLayer(
                LineLayer(LINE_DASHED, SOURCE).withFilter(styled(DASHED)).withProperties(
                    PropertyFactory.lineColor(COLOR), PropertyFactory.lineWidth(4f), PropertyFactory.lineDasharray(arrayOf(2f, 1.5f)),
                    PropertyFactory.lineCap(Property.LINE_CAP_BUTT), PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
                ),
            )
            style.addLayer(
                LineLayer(LINE_DOTTED, SOURCE).withFilter(styled(DOTTED)).withProperties(
                    PropertyFactory.lineColor(COLOR), PropertyFactory.lineWidth(4f), PropertyFactory.lineDasharray(arrayOf(0.01f, 1.6f)),
                    PropertyFactory.lineCap(Property.LINE_CAP_ROUND), PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
                ),
            )
            style.addLayer(
                CircleLayer(POINTS, SOURCE).withFilter(isPoint).withProperties(
                    PropertyFactory.circleRadius(6f),
                    PropertyFactory.circleColor(
                        Expression.match(
                            Expression.get("kind"), Expression.color(android.graphics.Color.GRAY),
                            Expression.stop("start", Expression.color(0xFF1A9850.toInt())),
                            Expression.stop("end", Expression.color(0xFFD73027.toInt())),
                        ),
                    ),
                    PropertyFactory.circleStrokeColor("#ffffff"),
                    PropertyFactory.circleStrokeWidth(2f),
                ),
            )
        }
        water.addTo(style, view?.resources?.displayMetrics?.density ?: 2f) // T187: above the line and its dots
        installedOnStyle = true
        apply()
    }

    private fun apply() {
        val v = view ?: return
        v.getMapAsync { map ->
            val style = map.style ?: return@getMapAsync
            if (!style.isFullyLoaded) return@getMapAsync
            (style.getSource(SOURCE) as? GeoJsonSource)?.setGeoJson(data)
            water.apply(style) // T187
        }
    }

    companion object {
        const val SOURCE = "dystopo-route"
        const val CASING = "dystopo-route-casing"
        const val LINE = "dystopo-route-line"
        /** T448: B and its connectors. */
        const val LINE_DASHED = "dystopo-route-line-dashed"
        /** T448: edge connectors and the straight fallback. */
        const val LINE_DOTTED = "dystopo-route-line-dotted"
        const val SOLID = "solid"
        const val DASHED = "dashed"
        const val DOTTED = "dotted"

        /** T448: how a stretch on [layer] is drawn (see the class comment). */
        fun styleOf(layer: RouteLayer): String = when (layer) {
            RouteLayer.DETAIL -> SOLID
            RouteLayer.ROADS, RouteLayer.CONNECTOR -> DASHED
            RouteLayer.EDGE, RouteLayer.STRAIGHT -> DOTTED
        }

        /**
         * T448, pure: [points] cut into runs of one style by [layers] (in order, sharing boundary points), touching spans of one
         * style joined; one solid run when [layers] is empty.
         */
        fun runsOf(points: List<RoutePoint>, layers: List<LayerSpan>): List<Pair<String, List<RoutePoint>>> {
            if (layers.isEmpty()) return listOf(SOLID to points)
            val out = ArrayList<Pair<String, List<RoutePoint>>>()
            for (sp in layers) {
                val first = sp.first.coerceIn(0, points.size - 1)
                val last = sp.last.coerceIn(first, points.size - 1)
                val st = styleOf(sp.layer)
                val prev = out.lastOrNull()
                if (prev != null && prev.first == st) out[out.size - 1] = st to (prev.second + points.subList(first + 1, last + 1))
                else out += st to points.subList(first, last + 1)
            }
            return out.filter { it.second.size >= 2 }
        }
        const val POINTS = "dystopo-route-points"
        const val COLOR = "#e66101"
    }
}
