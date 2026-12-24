package io.github.jasondorjeshort.dystopo.app.online

import io.github.jasondorjeshort.dystopo.pmtiles.MiniJson
import org.maplibre.android.maps.Style
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.FillExtrusionLayer
import org.maplibre.android.style.layers.FillLayer
import org.maplibre.android.style.layers.HeatmapLayer
import org.maplibre.android.style.layers.HillshadeLayer
import org.maplibre.android.style.layers.Layer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.RasterLayer
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.TileSet
import org.maplibre.android.style.sources.VectorSource

/**
 * T138: replaces the map's vector source ([SOURCE_ID], the roads, water and labels) in place, so MapLibre asks for its
 * tiles again without a style reload (the hillshade, contours and overlays stay as they are; `GET /health`
 * `map.styleLoads` does not move). [StalledOsmTiles] asks for it once a tile that was answered empty after a failed fetch
 * has come back.
 *
 * MapLibre keeps a source's tiles while its tile set is unchanged, so the new source has a new tile URL (the style's,
 * whose version carries `OnlineService.osmSourceRefreshes`). A source cannot be removed while layers use it: those
 * layers are removed (the references stay usable), the source replaced and the layers put back at their indexes, all on
 * the main thread in one go.
 */
object OsmSourceRefresh {
    const val SOURCE_ID = "osm"
    /** T144: the `skipped` reason while the style loads; `OnlineService` asks again for such a refresh. */
    const val STYLE_LOADING = "style loading"

    /** The vector source's definition in [styleJson] (`tiles`, `minzoom`, `maxzoom`, `attribution`), or null. Pure, tested. */
    fun osmSource(styleJson: String): Map<String, Any?>? {
        @Suppress("UNCHECKED_CAST")
        val sources = MiniJson.parseObject(styleJson)["sources"] as? Map<String, Any?> ?: return null
        @Suppress("UNCHECKED_CAST")
        return sources[SOURCE_ID] as? Map<String, Any?>
    }

    private var made = 0

    /**
     * T565b: MapLibre keeps a source's tiles while its tile set is equal, so a source made again at the same address (its stored
     * tiles drawn at once, each asked for with its tag) differs in its attribution, which the app shows nowhere (its credits are its own): spaces at its end. Main thread.
     */
    internal fun another(set: TileSet) {
        set.attribution = set.attribution.orEmpty().trimEnd() + if (made++ % 2 == 0) " " else "  "
    }

    /** The source [layer] draws from, or null (background). T155: hillshade and raster layers too ([DemSourceRefresh]). */
    internal fun sourceOf(layer: Layer): String? = when (layer) {
        is LineLayer -> layer.sourceId
        is FillLayer -> layer.sourceId
        is SymbolLayer -> layer.sourceId
        is CircleLayer -> layer.sourceId
        is FillExtrusionLayer -> layer.sourceId
        is HeatmapLayer -> layer.sourceId
        is HillshadeLayer -> layer.sourceId
        is RasterLayer -> layer.sourceId
        else -> null
    }

    /**
     * Replaces the vector source of [style] with the one [styleJson] defines; main thread. Returns what was done for the
     * record (`layers` moved, the new `url` without its token), or a `skipped` reason.
     */
    fun refresh(style: Style, styleJson: String): Map<String, Any?> {
        if (!style.isFullyLoaded) return mapOf("skipped" to STYLE_LOADING)
        if (style.getSource(SOURCE_ID) == null) return mapOf("skipped" to "no vector source")
        val def = osmSource(styleJson) ?: return mapOf("skipped" to "no vector source in the style")
        val url = (def["tiles"] as? List<*>)?.firstOrNull() as? String ?: return mapOf("skipped" to "no tile URL")
        val users = style.layers.withIndex().filter { sourceOf(it.value) == SOURCE_ID }
        for ((_, layer) in users) style.removeLayer(layer)
        style.removeSource(SOURCE_ID)
        val set = TileSet("2.2.0", url).apply {
            (def["minzoom"] as? Number)?.let { setMinZoom(it.toFloat()) }
            (def["maxzoom"] as? Number)?.let { setMaxZoom(it.toFloat()) }
            (def["attribution"] as? String)?.takeIf { it.isNotEmpty() }?.let { attribution = it }
            another(this)
        }
        style.addSource(VectorSource(SOURCE_ID, set))
        for ((index, layer) in users) style.addLayerAt(layer, index)
        return mapOf("layers" to users.size, "url" to url.substringBefore("&t=").substringBefore("?t="))
    }
}

/**
 * T565b: [OsmSourceRefresh.refresh] with no blank map. MapLibre drops a source's tiles as it is replaced, and the roads, water and
 * labels were gone for one to several seconds until they were read again (seen on the emulator with a download running). So the
 * map's last frame lies over it meanwhile, until the map is idle again (at most [WAIT_MS]) or the camera starts to move. (The
 * elevation's way, hidden copies of its four layers, would be 62 layers here, their opacities expressions.) Main thread but [start].
 */
object CoveredOsmRefresh {
    private const val WAIT_MS = 10_000L
    private const val SNAPSHOT_MS = 2_000L
    private const val LOOK_MS = 100L
    private const val SETTLE_MS = 300L

    /** From [start] until the cover is gone; the elevation's refresh waits for it ([BehindRefresh]). */
    @Volatile var running = false
        private set

    private val main by lazy { android.os.Handler(android.os.Looper.getMainLooper()) }

    /** Replaces the vector source with the one [styleJson] defines, behind the last frame; [done] gets the record. */
    fun start(app: io.github.jasondorjeshort.dystopo.app.DystopoApp, styleJson: String, done: (Map<String, Any?>) -> Unit) {
        running = true
        main.post {
            val map = app.map.map
            val view = app.map.mapView
            val style = map?.style
            if (map == null || view == null || style == null || !style.isFullyLoaded) {
                running = false
                return@post done(mapOf("skipped" to if (style == null) "no map" else OsmSourceRefresh.STYLE_LOADING))
            }
            var begun = false
            fun go(frame: android.graphics.Bitmap?) { // null: the map gave no frame (in the background): nobody sees it
                if (begun) return
                begun = true
                val t0 = android.os.SystemClock.elapsedRealtime()
                val cover = frame?.let { android.widget.ImageView(view.context).apply { setImageBitmap(it); scaleType = android.widget.ImageView.ScaleType.FIT_XY } }
                cover?.let { view.addView(it, minOf(1, view.childCount)) } // above the map's surface, under all else
                val record = LinkedHashMap(runCatching { OsmSourceRefresh.refresh(style, styleJson) }.getOrElse { mapOf("skipped" to "error: ${it.message}") })
                var ended = false
                lateinit var moved: org.maplibre.android.maps.MapLibreMap.OnCameraMoveListener
                fun end(why: String) {
                    if (ended) return
                    ended = true
                    map.removeOnCameraMoveListener(moved)
                    cover?.let { view.removeView(it) }
                    running = false
                    done(record + mapOf("covered" to (cover != null), "ended" to why, "ms" to android.os.SystemClock.elapsedRealtime() - t0))
                }
                moved = org.maplibre.android.maps.MapLibreMap.OnCameraMoveListener { end("camera moved") }
                map.addOnCameraMoveListener(moved)
                val look = object : Runnable {
                    override fun run() {
                        if (ended) return
                        val waited = android.os.SystemClock.elapsedRealtime() - t0
                        when {
                            app.map.map?.style !== style -> end("style changed")
                            waited >= SETTLE_MS && app.map.mapLibreIdle -> end("idle")
                            waited >= WAIT_MS -> end("waited")
                            else -> main.postDelayed(this, LOOK_MS)
                        }
                    }
                }
                main.postDelayed(look, LOOK_MS)
            }
            runCatching { map.snapshot { go(it) } }.onFailure { go(null) }
            main.postDelayed({ go(null) }, SNAPSHOT_MS)
        }
    }
}
