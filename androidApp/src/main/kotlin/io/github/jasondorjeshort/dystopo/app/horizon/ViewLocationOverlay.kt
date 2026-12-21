package io.github.jasondorjeshort.dystopo.app.horizon

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.os.Handler
import android.os.Looper
import io.github.jasondorjeshort.dystopo.app.DystopoApp
import io.github.jasondorjeshort.dystopo.app.Foreground
import io.github.jasondorjeshort.dystopo.app.LocationPuck
import io.github.jasondorjeshort.dystopo.app.gnss.Gnss
import io.github.jasondorjeshort.dystopo.horizon.ViewLocationRule
import io.github.jasondorjeshort.dystopo.horizon.ViewLocationSource
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.Point

/**
 * T510: the current view marked on the map (the owner, 2026-12-13: "if I do 'sky from here' it shows nothing at the
 * location"): a locator, not a heading. A screen-aligned pointer standing above the place, apex down, its tip on the
 * point; about 27 dp tall and 2:1, near-black [FILL] with a white halo of [HALO_DP] and a dark hairline outside it, so it
 * holds on relief, on a red trail, on the night map (where the halo carries it) and beside a peak's dark-brown triangle
 * (apex up, 8 dp) or an aircraft (a silhouette turned to its course). It never rotates: no facing in this pass (a wedge
 * later, when a source has a heading of its own). Achromatic by construction: no colour carries the difference.
 *
 * Shown whenever a fix or a kept place exists, whether or not a sky view is open ([ViewLocationHolder]):
 * - **At the fix** (`ViewLocationSource.Here`) in layer [AT_FIX], drawn on the position puck's own source
 *   ([LocationPuck.SOURCE]), so it stands wherever the puck stands (Flying's moved position and the grey stale puck
 *   included) with the puck's files untouched; its tip rests on the top of the puck's white ring ([RING_TOP_DP]). A press
 *   there names the position ([fixPointerUnder]): the card stays the position's.
 * - **Away from it** (`ViewLocationSource.At`) in layer [PLACE] on its own source, the blue dot plain; a press names it "Current
 *   view" (`MapMarks`) with "Back to here".
 *
 * Its layers sit above the search result's and the track's marks ([raise], re-asserted on every change, after a search
 * result is shown and every [CHECK_MS] while the app is in front); only the puck may stand over them. `GET /horizon`
 * `marker` reports it ([json]). Main thread.
 */
object ViewLocationOverlay {
    const val SOURCE = "dystopo-view-place"
    const val PLACE = "dystopo-view-place-mark"
    const val AT_FIX = "dystopo-view-place-fix"
    const val IMAGE = "dystopo-view-place-pointer"

    /** The pointer's fill, its halo and its hairline outside the halo. */
    const val FILL = "#1a1a1a"
    const val FILL_W_DP = 10f
    const val FILL_H_DP = 20f
    const val HALO_DP = 2.5f
    const val HAIRLINE_DP = 1f

    /** The bitmap's margin around the fill (the halo, the hairline and half a dp), so the fill's tip is this far above the bitmap's bottom. */
    const val PAD_DP = HALO_DP + HAIRLINE_DP + 0.5f

    /** The puck's white ring (11 dp) and its edge (1.5 dp outside it), `LocationPuck.install`: the tip rests here at the fix. */
    const val RING_TOP_DP = 12f

    /** How often the layer order is checked while the app is in front (ms). */
    const val CHECK_MS = 2000L

    private val main by lazy { Handler(Looper.getMainLooper()) }
    private var view: MapView? = null
    private val styleListener = MapView.OnDidFinishLoadingStyleListener { install() }
    private var placeLayer: SymbolLayer? = null
    private var fixLayer: SymbolLayer? = null
    private var styleRef: Style? = null

    @Volatile var installedOnStyle = false
        private set

    /** Times the layers were moved back on top of a layer added after them. */
    @Volatile var raised = 0L
        private set

    private val check = object : Runnable {
        override fun run() {
            if (view == null) return
            if (Foreground.started) runCatching { tick() }
            main.postDelayed(this, CHECK_MS)
        }
    }

    /** Draws on [mapView] from now on, on every style load (main thread; `MapController.attach`'s first frame). */
    fun bind(mapView: MapView) {
        if (view === mapView) return
        view?.removeOnDidFinishLoadingStyleListener(styleListener)
        view = mapView
        installedOnStyle = false
        styleRef = null
        mapView.addOnDidFinishLoadingStyleListener(styleListener)
        install()
        main.removeCallbacks(check)
        main.postDelayed(check, CHECK_MS)
    }

    private fun install() {
        val v = view ?: return
        v.getMapAsync { m -> m.getStyle { style -> addTo(style) } }
    }

    private fun addTo(style: Style) {
        if (view == null || !style.isFullyLoaded) return
        if (styleRef !== style) {
            styleRef = style
            placeLayer = null
            fixLayer = null
        }
        if (style.getImage(IMAGE) == null) style.addImage(IMAGE, pointer(DystopoApp.instance.resources.displayMetrics.density))
        if (style.getSource(SOURCE) == null) style.addSource(GeoJsonSource(SOURCE, FeatureCollection.fromFeatures(emptyList())))
        if (style.getLayer(PLACE) == null) placeLayer = symbol(PLACE, SOURCE, PAD_DP).also { style.addLayer(it) }
        // On the puck's own source, so the pointer stands where the puck does; added once the puck has installed it.
        if (style.getLayer(AT_FIX) == null && style.getSource(LocationPuck.SOURCE) != null) fixLayer = symbol(AT_FIX, LocationPuck.SOURCE, PAD_DP - RING_TOP_DP).also { style.addLayer(it) }
        installedOnStyle = style.getLayer(PLACE) != null && style.getLayer(AT_FIX) != null
        refresh()
    }

    private fun symbol(id: String, source: String, dyDp: Float): SymbolLayer = SymbolLayer(id, source).withProperties(
        PropertyFactory.iconImage(IMAGE),
        PropertyFactory.iconAnchor(Property.ICON_ANCHOR_BOTTOM),
        PropertyFactory.iconOffset(arrayOf(0f, dyDp)),
        PropertyFactory.iconAllowOverlap(true),
        PropertyFactory.iconIgnorePlacement(true),
        PropertyFactory.iconRotationAlignment(Property.ICON_ROTATION_ALIGNMENT_VIEWPORT),
        PropertyFactory.iconPitchAlignment(Property.ICON_PITCH_ALIGNMENT_VIEWPORT),
    )

    /** The check each [CHECK_MS]: installs what a late puck source allows, and keeps the layers on top. */
    private fun tick() {
        val style = DystopoApp.instance.map.map?.style ?: return
        if (!style.isFullyLoaded) return
        if (style.getLayer(PLACE) == null || style.getLayer(AT_FIX) == null) addTo(style) else raise(style)
    }

    /** Draws [ViewLocationHolder]'s source now: at the fix on the puck, else at the place (main thread). */
    fun refresh() {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            main.post { refresh() }
            return
        }
        val style = DystopoApp.instance.map.map?.style ?: return
        if (!style.isFullyLoaded) return
        val at = ViewLocationHolder.source as? ViewLocationSource.At
        style.getSourceAs<GeoJsonSource>(SOURCE)?.setGeoJson(
            if (at == null) FeatureCollection.fromFeatures(emptyList())
            else FeatureCollection.fromFeature(Feature.fromGeometry(Point.fromLngLat(at.point.lon, at.point.lat)).apply {
                addStringProperty("kind", "place")
                addStringProperty("via", at.via.key)
            }),
        )
        style.getLayer(AT_FIX)?.setProperties(PropertyFactory.visibility(if (at == null) Property.VISIBLE else Property.NONE))
        raise(style)
    }

    /**
     * Moves the pointer's layers back on top when a layer other than the puck's was added after them (a search result's
     * marker, a track's marks); only the puck may stand over them. Main thread.
     */
    fun raise(style: Style) {
        if (Looper.myLooper() != Looper.getMainLooper()) return
        val mine = listOfNotNull(placeLayer, fixLayer).filter { style.getLayer(it.id) != null }
        if (mine.isEmpty()) return
        runCatching {
            val ids = style.layers.map { it.id }
            val top = mine.maxOf { ids.indexOf(it.id) }
            val over = ids.drop(top + 1).filter { it !in LocationPuck.LAYERS && it != PLACE && it != AT_FIX }
            if (over.isEmpty()) return
            for (l in mine) style.removeLayer(l)
            for (l in mine) style.addLayer(l)
            raised++
        }
    }

    /**
     * The position the at-fix pointer stands on when a press at [lat], [lon] within [radiusPx] lands on it (the puck's point,
     * for its card line), else null: at the fix the card stays the position's. Main thread.
     */
    fun fixPointerUnder(lat: Double, lon: Double, radiusPx: Float): Pair<Double, Double>? {
        if (ViewLocationHolder.source != ViewLocationSource.Here) return null
        val map = DystopoApp.instance.map.map ?: return null
        if (map.style?.getLayer(AT_FIX) == null) return null
        val p = map.projection.toScreenLocation(org.maplibre.android.geometry.LatLng(lat, lon))
        val box = android.graphics.RectF(p.x - radiusPx, p.y - radiusPx, p.x + radiusPx, p.y + radiusPx)
        val g = runCatching { map.queryRenderedFeatures(box, AT_FIX) }.getOrNull()?.firstOrNull()?.geometry() as? Point ?: return null
        return g.latitude() to g.longitude()
    }

    /**
     * `GET /horizon` `marker` (main thread): null with no mark (the source `here` and no fix); else `lat`, `lon` (the place, or
     * the fix the views stand on), `source` (`here|at`), `atFix`, `via`, `installedOnStyle`, `layer` (the one drawing it),
     * `layerIndex` (`mark`, the puck's `puckDot` and `puckRing`, `searchDot`, and `above`: the layers other than the puck's
     * drawn over it, empty when it is on top), `drawn` (the feature the map rendered in that layer: `lat`, `lon`; null when
     * nothing is drawn), `screenPx` (the tip's point in the map view, from `drawn` else from `lat`, `lon`), `tipOffsetDp` (how
     * far above the point the tip stands: 0 at a place, the puck's ring at the fix), `sizeDp`, `raised`, `lastChange`.
     */
    fun json(): Map<String, Any?>? {
        val fix = Gnss.position()
        val src = ViewLocationHolder.source
        val m = ViewLocationRule.mark(src, fix?.latitude, fix?.longitude) ?: return null
        val map = DystopoApp.instance.map.map
        val style = map?.style
        val layer = if (m.atFix) AT_FIX else PLACE
        val ids = runCatching { style?.layers?.map { it.id } }.getOrNull().orEmpty()
        val idx = ids.indexOf(layer)
        val drawn = runCatching {
            map?.let { mm ->
                val w = view?.width?.toFloat() ?: 0f
                val h = view?.height?.toFloat() ?: 0f
                mm.queryRenderedFeatures(android.graphics.RectF(0f, 0f, w, h), layer).firstOrNull()?.geometry() as? Point
            }
        }.getOrNull()
        val px = map?.projection?.toScreenLocation(org.maplibre.android.geometry.LatLng(drawn?.latitude() ?: m.lat, drawn?.longitude() ?: m.lon))
        return linkedMapOf(
            "lat" to m.lat, "lon" to m.lon, "source" to m.source, "atFix" to m.atFix, "via" to m.via,
            "name" to (src as? ViewLocationSource.At)?.point?.name,
            "installedOnStyle" to installedOnStyle, "layer" to layer,
            "layerIndex" to linkedMapOf(
                "mark" to idx, "puckDot" to ids.indexOf(LocationPuck.DOT), "puckRing" to ids.indexOf(LocationPuck.RING),
                "searchDot" to ids.indexOf(io.github.jasondorjeshort.dystopo.app.search.SearchMarker.DOT),
                "above" to if (idx < 0) null else ids.drop(idx + 1).filter { it !in LocationPuck.LAYERS && it != PLACE && it != AT_FIX },
            ),
            "drawn" to drawn?.let { linkedMapOf("lat" to it.latitude(), "lon" to it.longitude()) },
            "screenPx" to px?.let { listOf(Math.round(it.x), Math.round(it.y)) },
            "tipOffsetDp" to if (m.atFix) RING_TOP_DP else 0f,
            "sizeDp" to listOf(FILL_W_DP + 2 * PAD_DP, FILL_H_DP + 2 * PAD_DP),
            "raised" to raised, "lastChange" to ViewLocationHolder.lastChange,
        )
    }

    /**
     * The pointer at [density]: an isosceles fill [FILL_W_DP] by [FILL_H_DP], apex down, with a white eye near its top, a white
     * halo and a dark hairline outside it; the fill's tip [PAD_DP] above the bitmap's bottom.
     */
    private fun pointer(density: Float): Bitmap {
        val pad = PAD_DP * density
        val w = FILL_W_DP * density
        val h = FILL_H_DP * density
        val bw = Math.ceil((w + 2 * pad).toDouble()).toInt()
        val bh = Math.ceil((h + 2 * pad).toDouble()).toInt()
        val b = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        val cx = bw / 2f
        val top = pad
        val path = Path().apply {
            moveTo(cx - w / 2, top)
            lineTo(cx + w / 2, top)
            lineTo(cx, top + h)
            close()
        }
        val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeJoin = Paint.Join.ROUND
        }
        c.drawPath(path, stroke.apply { color = 0x99000000.toInt(); strokeWidth = 2 * (HALO_DP + HAIRLINE_DP) * density })
        c.drawPath(path, stroke.apply { color = 0xFFFFFFFF.toInt(); strokeWidth = 2 * HALO_DP * density })
        val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL; color = android.graphics.Color.parseColor(FILL) }
        c.drawPath(path, fill)
        c.drawCircle(cx, top + 5.5f * density, 1.8f * density, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt() })
        return b
    }
}
